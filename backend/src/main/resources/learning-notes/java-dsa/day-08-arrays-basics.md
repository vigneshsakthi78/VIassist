# Day 8: Arrays (Basics)

## 1. Simple explanation
> **In one line:** an array is a fixed-size row of boxes of the same type, numbered from 0.
>
> **Picture:** a row of numbered lockers at a gym: all the same size, numbered 0, 1, 2, ..., and the row can't grow.

An **array** is a row of boxes, all the same type, sitting side by side in memory, under one name. Each box has a number called its **index**, starting at **0**.

**Child-level picture:** an egg tray. It has a fixed number of slots (you can't add a 13th slot to a 12-egg tray), every slot holds the same kind of thing (eggs), and you can point straight at "slot number 5" without counting from the start.

```java
int[] marks = {70, 85, 90, 65};   // 4 boxes in a row
System.out.println(marks[0]);      // 70 -> first box is index 0
System.out.println(marks[3]);      // 65 -> last box is index length-1
System.out.println(marks.length);  // 4  -> length is a field, no ()
```
```
index:   0    1    2    3
value: [70] [85] [90] [65]
```

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Array** | Fixed-size, ordered collection of same-type elements stored contiguously |
| **Element** | One value inside the array |
| **Index** | Position number, from 0 to `length - 1` |
| **Length** | Number of slots, fixed at creation (`arr.length`) |
| **Contiguous** | Stored next to each other in memory, with no gaps |
| **Random access** | Jumping directly to any index in O(1) time |
| **2D array** | An array of arrays (rows and columns), like a table |
| **Jagged array** | 2D array whose rows have different lengths |
| **Default value** | What a new array box holds before you write to it (example: `0` for numbers, `false` for boolean, `null` for objects) |
| **Shallow copy** | A copy of the outer array only; inner arrays or objects are still shared (example: `grid.clone()` on a 2D array) |
| **In place** | Changing the array itself without making a second array (O(1) extra space) (example: reversing by swapping ends) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Alias** | A second name for the same array (no copy is made) | `int[] alias = original;` |
| **Two pointers** | Two index variables that move toward each other (or together) through the array | `left` and `right` in `reverse` |
| **Swap** | Exchange two values using a temporary box | `t = a[i]; a[i] = a[j]; a[j] = t;` |
| **Sentinel** | A special value that means "nothing found" | `-1` from `linearSearch` |
| **Insertion point** | The index where a missing value would go to keep the array sorted | 3 for key 6 in `[1, 3, 5, 9]` (it would sit between 5 and 9) |
| **Comparator** | A rule that says which of two objects comes first | `(p, q) -> Integer.compare(q, p)` |
| **Stable sort** | A sort that keeps equal items in their original order | TimSort for objects |
| **Heap** | The memory area where objects (including arrays) live | `new int[5]` goes there |
| **Row-major** | Walking a table row by row, left to right inside each row | `grid[r][c]` with `c` in the inner loop |
| **Bounds check** | The JVM's test that an index is between 0 and length − 1 | `nums[5]` on length 5 fails it |

## 3. Creating arrays
> **In one line:** `new int[n]` makes n boxes filled with defaults, and `{1, 2, 3}` makes them with values.
>
> **Picture:** buying an egg tray: either an empty tray of 12 slots, or one that already has eggs in it.

```java
import java.util.Arrays;  // brings in Arrays.toString for printing arrays

public class CreateArrays {  // a class to show the ways to create an array
    public static void main(String[] args) {  // the program starts here
        int[] a = new int[5];                 // 5 slots, all start at default 0
        int[] b = {10, 20, 30};               // create and fill (array initializer)
        int[] c = new int[]{1, 2, 3};         // same, form needed when not declaring (e.g. passing to a method)
        String[] names = new String[3];       // object arrays default to null
        boolean[] flags = new boolean[2];     // false, false
        double[] prices = new double[2];      // 0.0, 0.0
        int d[] = {4, 5};                     // C-style also legal, but int[] d is preferred
        System.out.println(Arrays.toString(a));      // [0, 0, 0, 0, 0]
        System.out.println(Arrays.toString(names));  // [null, null, null]
        System.out.println(Arrays.toString(flags) + Arrays.toString(prices) + b.length + c[2] + d[1]);  // prints [false, false][0.0, 0.0]335 (length 3, c[2] = 3, d[1] = 5)
        int[] empty = new int[0];             // legal: an empty array (length 0)
        System.out.println(empty.length);     // 0
    }
}
```
Under the hood: an array is an **object** living on the heap. The variable `a` holds a reference to it. Each `int` element takes 4 bytes, so `new int[1_000_000]` needs about 4 MB.

## 4. Reading, writing and looping
> **In one line:** `arr[i]` reads or writes box i in O(1); valid indexes are 0 to `length − 1`.
>
> **Picture:** going straight to locker number 7 without opening lockers 0 to 6 first.

```java
int[] nums = {4, 9, 2, 7, 5};  // five values; indexes 0 to 4
nums[2] = 20;                                   // write: replace the value at index 2
for (int i = 0; i < nums.length; i++) {         // index loop: when you need i
    System.out.print("nums[" + i + "]=" + nums[i] + " ");  // show each index and its value
}
System.out.println();  // end the line
for (int n : nums) System.out.print(n + " ");   // for-each: when you only need values
System.out.println();  // end the line
for (int i = nums.length - 1; i >= 0; i--) {    // backwards
    System.out.print(nums[i] + " ");  // print from the last index down to 0
}
System.out.println();  // end the line
try {  // code that might throw
    System.out.println(nums[5]);                // index 5 doesn't exist (0..4)
} catch (ArrayIndexOutOfBoundsException e) {  // expected exception: the index is outside 0..length-1
    System.out.println("Oops: " + e.getMessage()); // expected exception: Index 5 out of bounds for length 5
}
```

## 5. Basic array algorithms (write these from memory)
> **In one line:** sum, max, reverse, search and shift are one loop each; learn them so well you can write them blindfold.
>
> **Picture:** the basic chords on a guitar: every song is built from them.

```java
import java.util.Arrays;  // brings in Arrays.toString

public class ArrayBasics {  // the basic array jobs, one method each
    static int sum(int[] a) {                     // O(n)
        int total = 0;  // running total starts at 0
        for (int x : a) total += x;  // add every element
        return total;  // the sum
    }
    static int max(int[] a) {                     // O(n): assume first is biggest, then challenge it
        int best = a[0];  // the first element is the champion so far
        for (int i = 1; i < a.length; i++) if (a[i] > best) best = a[i];  // anyone bigger takes the title
        return best;  // the biggest value
    }
    static int linearSearch(int[] a, int target) { // O(n): check each box until found
        for (int i = 0; i < a.length; i++) if (a[i] == target) return i;  // found it: return where
        return -1;                                 // convention: -1 means "not found"
    }
    static void reverse(int[] a) {                // O(n) time, O(1) space: two pointers swap toward the middle
        int left = 0, right = a.length - 1;  // one pointer at each end
        while (left < right) {  // until they meet in the middle
            int temp = a[left];                   // classic three-step swap
            a[left] = a[right];  // the right value moves left
            a[right] = temp;  // the saved left value moves right
            left++;  // left pointer steps right
            right--;  // right pointer steps left
        }
    }
    static int countGreater(int[] a, int limit) { // O(n)
        int count = 0;  // how many so far
        for (int x : a) if (x > limit) count++;  // count values above the limit
        return count;  // the count
    }
    public static void main(String[] args) {  // the program starts here
        int[] ms = {120, 1500, 87, 3020, 450};    // response times in ms
        System.out.println("sum=" + sum(ms) + " max=" + max(ms));          // sum=5177 max=3020
        System.out.println("index of 87: " + linearSearch(ms, 87));        // 2
        System.out.println("slow (>1000): " + countGreater(ms, 1000));     // 2
        reverse(ms);  // reverses ms in place (the caller sees it)
        System.out.println(Arrays.toString(ms));                           // [450, 3020, 87, 1500, 120]
    }
}
```

**Dry run: reversing `{1, 2, 3, 4, 5}` in place with two pointers**

| Step | `i` | `j` | Swap | Array afterwards |
|---|---|---|---|---|
| 1 | 0 | 4 | 1 ↔ 5 | `{5, 2, 3, 4, 1}` |
| 2 | 1 | 3 | 2 ↔ 4 | `{5, 4, 3, 2, 1}` |
| 3 | 2 | 2 | stop (`i < j` is false) | the middle 3 stays where it is |

There are n / 2 swaps: O(n) time and O(1) extra space. With an even length (4 items) the pointers cross (i = 2, j = 1), and the loop stops just the same.

## 6. The `Arrays` utility class (java.util.Arrays)
> **In one line:** `java.util.Arrays` gives you ready-made `sort`, `binarySearch`, `fill`, `copyOf`, `equals` and `toString`.
>
> **Picture:** a Swiss army knife for arrays.

```java
import java.util.Arrays;  // brings in the Arrays helper class

public class ArraysUtil {  // a tour of the most used Arrays methods
    public static void main(String[] args) {  // the program starts here
        int[] a = {5, 3, 9, 1};  // an unsorted array
        Arrays.sort(a);                                   // [1, 3, 5, 9], O(n log n) (dual-pivot quicksort for primitives)
        System.out.println(Arrays.toString(a));  // [1, 3, 5, 9]
        System.out.println(Arrays.binarySearch(a, 5));    // 2 (array MUST be sorted first), O(log n)
        int[] filled = new int[4];  // four slots of 0
        Arrays.fill(filled, -1);                          // [-1, -1, -1, -1]
        int[] copy = Arrays.copyOf(a, 6);                 // [1, 3, 5, 9, 0, 0] bigger copy padded with 0
        int[] part = Arrays.copyOfRange(a, 1, 3);         // [3, 5] from index 1 up to (not incl.) 3
        System.out.println(Arrays.toString(filled) + Arrays.toString(copy) + Arrays.toString(part));  // [-1, -1, -1, -1][1, 3, 5, 9, 0, 0][3, 5]
        int[] x = {1, 2}, y = {1, 2};  // two separate arrays with equal contents
        System.out.println(x == y);                       // false: two different array objects
        System.out.println(Arrays.equals(x, y));          // true: same contents
        System.out.println(Arrays.stream(a).sum());       // 18, stream helpers (sum, max, average)
        Integer[] boxed = {5, 3, 9};  // an object array (Integer), so a comparator can be used
        Arrays.sort(boxed, (p, q) -> q - p);              // custom order (descending) needs object array
        System.out.println(Arrays.toString(boxed));       // [9, 5, 3]
    }
}
```
Printing an array directly (`System.out.println(a)`) prints something like `[I@1b6d3586` (type code + hash), not the values. Use `Arrays.toString`.

**Dry run: `Arrays.binarySearch({1, 3, 5, 7}, 4)`** (the array must already be sorted)

| Step | low | high | mid | `arr[mid]` | Decision |
|---|---|---|---|---|---|
| 1 | 0 | 3 | 1 | 3 | 3 < 4, so low = 2 |
| 2 | 2 | 3 | 2 | 5 | 5 > 4, so high = 1 |
| 3 | 2 | 1 | | | low > high: not found |

The result is `-(low) - 1` = **−3**. So "not found, but it would go at index 2". The insertion point is `-(result) - 1`.

## 7. Copying arrays: reference copy vs real copy
> **In one line:** `b = a` copies only the address (one array, two names); `a.clone()` or `Arrays.copyOf` makes a real second array.
>
> **Picture:** giving someone your house address (they visit the same house) versus building them an identical house.

```java
import java.util.Arrays;  // brings in Arrays.toString and copyOf

public class CopyDemo {  // shows reference copy versus real copy
    public static void main(String[] args) {  // the program starts here
        int[] original = {1, 2, 3};  // the original array
        int[] alias = original;                 // NOT a copy: both names point to the same array
        alias[0] = 100;  // writes into the original, through the other name
        System.out.println(original[0]);        // 100, changed through the alias!
        int[] clone = original.clone();         // real (shallow) copy
        int[] copy2 = Arrays.copyOf(original, original.length);  // a real copy, same length
        int[] copy3 = new int[3];  // an empty array to copy into
        System.arraycopy(original, 0, copy3, 0, 3); // fastest manual copy: (src, srcPos, dest, destPos, length)
        clone[1] = 200;  // changes only the clone
        System.out.println(Arrays.toString(original) + Arrays.toString(clone) + Arrays.toString(copy2) + Arrays.toString(copy3));  // [100, 2, 3][100, 200, 3][100, 2, 3][100, 2, 3]
    }
}
```
**Shallow copy:** for arrays of objects, `clone()` copies the references, not the objects themselves. Both arrays then share the same objects.

## 8. 2D arrays (tables)
> **In one line:** a 2D array is an array of rows, and each row is its own array, so rows can even have different lengths.
>
> **Picture:** a cinema: rows of seats, where each row is a separate line of numbered seats.

```java
import java.util.Arrays;  // brings in Arrays.deepToString

public class TwoD {  // a class to show 2D arrays
    public static void main(String[] args) {  // the program starts here
        int[][] grid = {                           // 3 rows, 4 columns
            {1, 2, 3, 4},  // row 0
            {5, 6, 7, 8},  // row 1
            {9, 10, 11, 12}  // row 2
        };
        System.out.println(grid[1][2]);            // 7 -> row 1, column 2
        System.out.println(grid.length);           // 3 rows
        System.out.println(grid[0].length);        // 4 columns in row 0
        int total = 0;  // running total
        for (int r = 0; r < grid.length; r++) {        // each row
            for (int c = 0; c < grid[r].length; c++) { // each column in that row
                total += grid[r][c];  // add the cell at row r, column c
            }
        }
        System.out.println("total=" + total);      // 78
        int[][] jagged = new int[3][];             // rows created later, each with its own length
        jagged[0] = new int[]{1};  // row 0 has 1 element
        jagged[1] = new int[]{1, 2};  // row 1 has 2 elements
        jagged[2] = new int[]{1, 2, 3};  // row 2 has 3 elements
        System.out.println(Arrays.deepToString(jagged)); // [[1], [1, 2], [1, 2, 3]]
        int[][] matrix = new int[2][3];            // 2 rows x 3 cols of zeros
        System.out.println(Arrays.deepToString(matrix));  // [[0, 0, 0], [0, 0, 0]]
    }
}
```
A 2D array in Java is really an **array of references to row arrays**, which is why rows can have different lengths.

## 9. Arrays vs ArrayList (preview)
> **In one line:** arrays are fixed-size and can hold primitives; `ArrayList` grows by itself but holds only objects.
>
> **Picture:** a fixed egg tray versus a stretchy bag.

| | Array | `ArrayList` |
|---|---|---|
| Size | fixed at creation | grows automatically |
| Types | primitives or objects | objects only (`ArrayList<Integer>`) |
| Length | `arr.length` (field) | `list.size()` (method) |
| Syntax | `arr[i]` | `list.get(i)`, `list.add(x)` |
| Speed | slightly faster, less memory | small overhead, boxing for numbers |

Inside, `ArrayList` is just an array that gets replaced by a ~1.5× bigger one when full, copying all elements. That copy is O(n), but it happens rarely, so `add` is **amortized O(1)**.

## 10. Time and space complexity (memorize)
> **In one line:** how much time and memory each arrays operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time | Why |
|---|---|---|
| Access `a[i]` | **O(1)** | address = start + i × elementSize, one calculation |
| Update `a[i] = x` | **O(1)** | same |
| Linear search | **O(n)** | may check every element |
| Binary search (sorted) | **O(log n)** | halves the range each step |
| Insert/delete at end (if space) | O(1) | |
| Insert/delete in the middle | **O(n)** | must shift later elements |
| Sort (`Arrays.sort`) | **O(n log n)** | |
| Copy / clone | O(n) | |
Space: an array of n elements is **O(n)**.

**Why index starts at 0:** the index is an *offset* from the start. Element 0 is at "start + 0 steps", so access is a single multiplication and addition.

## 11. Common mistakes
> **In one line:** the bugs people really make with arrays, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Off-by-one: `i <= a.length` → `ArrayIndexOutOfBoundsException`.
- `a.length()` (wrong) vs `a.length` (array) vs `s.length()` (String) vs `list.size()` (list).
- Thinking `b = a` copies the array (it copies the reference).
- Comparing arrays with `==` or `a.equals(b)` (both compare references; use `Arrays.equals`).
- Printing the array object instead of `Arrays.toString`.
- Calling `binarySearch` on an unsorted array (result is meaningless).
- Using an object array element that is still `null` → `NullPointerException`.
- Starting `max` at `0` instead of `a[0]` (wrong when all values are negative).

### Every-corner checklist (run through it before you say "done")
- **Empty arrays:** `new int[0]` is legal and has `length` 0. Max/min of an empty array has no answer, so decide (throw, return a sentinel, or `OptionalInt`: `Arrays.stream(e).max().isPresent()` is `false`). Any `arr[0]` on it throws.
- **Null vs empty:** a `null` array has no `length`: `arr.length` throws an NPE. Methods that return "no results" should return an empty array, not `null`.
- **Negative size:** `new int[-1]` throws `NegativeArraySizeException`. Sizes over about 2³¹ − 1 can't exist; very large ones give `OutOfMemoryError`.
- **Sum overflow:** summing two `Integer.MAX_VALUE`s in an `int` gives −2. Use a `long` accumulator.
- **Comparator overflow:** `(u, v) -> v - u` mis-sorts when the values are far apart (`Integer.MIN_VALUE` stays first). Use `Integer.compare(v, u)` or `Collections.reverseOrder()`. Primitive `int[]` can't take a comparator: sort an `Integer[]` or sort and reverse.
- **`Arrays.asList` traps:** `Arrays.asList(intArray)` is a list with **one** element (the whole `int[]`). On an `Integer[]` it is a fixed-size **view**: `add` throws `UnsupportedOperationException`, and `set` writes through to the array (and the other way round).
- **2D copies:** `grid.clone()` copies only the outer array, so the rows are shared. `Arrays.fill(rows, row)` puts the **same** row object in every slot. Copy each row (`grid[i].clone()`).
- **Jagged arrays:** `new int[3][]` has `null` rows until you create them. Use `grid[r].length` for each row, not `grid[0].length`.
- **Equality and printing:** `arr.equals(other)` and `==` compare references. Use `Arrays.equals` / `Arrays.deepEquals` and `Arrays.toString` / `deepToString`. `System.out.println(charArray)` prints the characters, but `"x" + charArray` prints `[C@...`.
- **Declaration trap:** in `int a[], b;`, only `a` is an array (`b` is a plain int). In `int[] a, b;`, both are arrays.
- **`binarySearch` on an unsorted array** returns a meaningless number. With duplicates, it may return any one of the equal positions, not necessarily the first.
- **Covariance:** `Object[] objs = new String[1]; objs[0] = 1;` compiles but throws `ArrayStoreException`.

- **Odd and even lengths in two-pointer loops:** `while (left < right)` handles both. With 5 elements the middle one is never touched (it is already in place); with 4, the pointers cross after 2 swaps.
- **`binarySearch` miss:** a negative result is `-(insertion point) - 1`. For key 6 in `[1, 3, 5, 9]` it returns −4, so the insertion point is `-(-4) - 1 = 3`.
- **`copyOfRange(a, from, to)`:** `to` is not included, and `to` may be bigger than `a.length` (the extra slots are 0). `from > to` throws `IllegalArgumentException`.
- **for-each cannot write back:** `for (int x : a) x = 0;` changes only the copy `x`. Use an index loop to change slots.
- **Max with one element:** the loop from index 1 does not run, and `a[0]` is the answer. With zero elements, `a[0]` throws.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about arrays, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why is array access O(1)?** Elements are contiguous and equal-sized, so the address of element i is computed directly: `base + i × size`.
2. **Can an array's size change?** No. Create a new bigger array and copy (that's what `ArrayList` does).
3. **Default values in a new array?** 0 for numbers, `false` for boolean, `'\u0000'` for char, `null` for objects.
4. **`length` vs `length()` vs `size()`?** Array field, String method, Collection method.
5. **Is an array an object in Java?** Yes, it lives on the heap, has a `length` field, and inherits from `Object`.
6. **How to compare two arrays?** `Arrays.equals(a, b)` (1D) or `Arrays.deepEquals` (nested).
7. **What's the difference between `clone()` and assignment?** Assignment copies the reference; `clone()` creates a new array with copied elements (shallow).
8. **What is a jagged array?** A 2D array whose rows have different lengths, possible because each row is a separate array.
9. **What exception for invalid index? Negative size?** `ArrayIndexOutOfBoundsException`; `NegativeArraySizeException` for `new int[-1]`.
10. **Complexity of inserting at index 0?** O(n): every element shifts one place right.
11. **Can you store different types in one array?** Not in a typed array. `Object[]` can hold any objects, but you lose type safety. Storing a wrong subtype in an array can throw `ArrayStoreException`.
12. **How does `Arrays.sort` work?** Primitives: dual-pivot quicksort, O(n log n) average. Objects: TimSort (stable merge-sort hybrid), O(n log n) worst case.

13. **How do you insert a value at index k in a full array?** Make a new array one bigger, copy `0..k-1`, put the value at k, then copy `k..end` one place right (`System.arraycopy` twice). O(n) time and O(n) extra space.
14. **What does `Arrays.binarySearch` return when the key is missing?** `-(insertion point) - 1`, always negative, so you can tell "not found" apart from index 0.
15. **Why is a 2D loop usually `r` outside and `c` inside?** Each row is one array stored together in memory, so walking along a row uses the CPU cache well. Walking down columns jumps between row arrays.
16. **How do you return two results (min and max) from one pass?** Return a small array `{min, max}` or a record. One loop, two variables, O(n) time and O(1) extra space.

## 13. Scenario-based questions
> **In one line:** real work situations where arrays decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **You hold the last 60 response times (one per second) for a dashboard and want the newest value to overwrite the oldest. Which structure?**
   A fixed array of 60 used as a **circular buffer**: write at `index = count % 60`, increment `count`. O(1) per insert, constant memory.
2. **A batch reads all document IDs from a WildFly log into an `int[]` sized 10,000, and crashes with `ArrayIndexOutOfBoundsException` on a busy day. Fix?**
   Arrays can't grow. Use an `ArrayList<Integer>` (or count lines first, or grow with `Arrays.copyOf(arr, arr.length * 2)` when full).
3. **Code does `int[] backup = settings;` before modifying `settings`, then "restores" the backup, but the values are still modified. Why?**
   `backup` is the same array, not a copy. Use `settings.clone()` or `Arrays.copyOf`.
4. **You need to find whether a document ID exists among 5 million IDs, thousands of times per minute. Linear search is slow. Options?**
   Sort once (O(n log n)) then `Arrays.binarySearch` each query (O(log n), ~23 steps), or load into a `HashSet` for O(1) average lookups.
5. **An interviewer asks: remove all zeros from an array and keep the order, without a new array.**
   Use a write pointer: copy each non-zero to `a[write++]`, then fill the rest with zeros (or track the new length). O(n) time, O(1) space.
6. **A unit test asserts `assertEquals(expectedArray, actualArray)` and fails even though the printed values match. Why?**
   It compares references. Use `assertArrayEquals` (JUnit) or `Arrays.equals`.

## 14. Practice tasks
> **In one line:** problems to solve on your own so that arrays becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Find the second largest element in one pass.
2. Count even and odd numbers in an array.
3. Rotate an array left by one position, then by k positions.
4. Check if an array is sorted.
5. Merge two sorted arrays into one sorted array.
6. Given a 3×3 matrix, print its transpose and the sum of its diagonal.
7. Move all zeros to the end, keeping the order of the other elements.

## 14b. How it works inside (built-ins used in this note)
> **In one line:** `Arrays.toString`, `binarySearch`, `copyOf` and `fill` are short loops inside the JDK, rewritten and tested here.
>
> **Picture:** seeing the recipe behind a ready-made sauce.

_Added 2 Dec 2026. "Inside" code is simplified, but the idea matches the real JDK and JVM._

### `new int[n]`: creating an array
**Picture:** ordering an egg tray from a factory. The factory finds an empty space on the shelf (the heap), writes a label on the tray ("int tray, 5 slots"), and makes sure every slot is empty (zero) before handing it to you.
1. The JVM checks `n >= 0`, otherwise `NegativeArraySizeException`.
2. It reserves one block of memory: a small **header** (about 16 bytes: the object's class pointer, some flags, and the **length**) plus `n × 4` bytes for the ints.
3. It fills the whole block with zeros. That's why every new array starts as `0` / `false` / `null`.
4. It gives you back a **reference** to the block.
- **Time:** O(n), because of the zero-filling. **Space:** O(n).
- That stored length is why `arr.length` is a **field** (O(1)) and never changes.

### `a[i]`: reading a slot, and the bounds check
```java
// what the JVM does for  int x = a[i];
if (a == null) throw new NullPointerException();               // no tray at all
if (i < 0 || i >= a.length) throw new ArrayIndexOutOfBoundsException(  // the message you see in the stack trace
        "Index " + i + " out of bounds for length " + a.length); // slot doesn't exist
x = memoryAt(addressOf(a) + 16 + i * 4);                       // start + header + i steps of 4 bytes
```
- O(1): one multiply, one add, one read. That's the "random access" superpower of arrays.
- Java **always** checks the bounds (C does not). In hot loops the JIT can prove `i` is always safe and removes the check.

### `Arrays.toString(int[] a)`
```java
public static String toString(int[] a) {         // simplified JDK code
    if (a == null) return "null";                // a null array prints as the word null
    if (a.length == 0) return "[]";              // empty array
    StringBuilder b = new StringBuilder();       // one growing text buffer
    b.append('[');                               // opening bracket
    for (int i = 0; ; i++) {                     // walk every element
        b.append(a[i]);                          // the value as text
        if (i == a.length - 1)                   // was that the last one?
            return b.append(']').toString();     // close the bracket and finish
        b.append(", ");                          // otherwise a comma and a space
    }
}
```
- Time O(n) (times the digits per number), space O(n) for the text.
- `System.out.println(arr)` instead calls `Object.toString()`, which gives `getClass().getName() + "@" + Integer.toHexString(hashCode())`. For an `int[]`, the class name is `[I` (the `[` means "array of", `I` means int), so you see `[I@1b6d3586`. `String[]` shows `[Ljava.lang.String;@...`.

### `Arrays.sort(int[])`: Dual-Pivot Quicksort (primitives)
**Picture:** sorting a pile of exam papers by marks. Pick two "fence" papers (say 40 and 75). Make three piles: below 40, between 40 and 75, above 75. Then sort each pile the same way. That's **dual-pivot quicksort**. Ordinary quicksort uses one fence and two piles; two fences turn out to be faster on modern CPUs.
```java
// the core idea (simplified; the real code is about 1,000 lines)
void sort(int[] a, int lo, int hi) {  // sort the part of a from lo to hi
    if (hi - lo < 44) { insertionSort(a, lo, hi); return; } // tiny range: insertion sort is fastest
    int p1 = a[lo], p2 = a[hi];                  // two pivots (really chosen from 5 sample points)
    if (p1 > p2) { swap(a, lo, hi); p1 = a[lo]; p2 = a[hi]; } // make sure p1 <= p2
    // partition into:  [ < p1 | p1..p2 | > p2 ]
    // ...move each element into the right part with a few pointers...
    sort(a, lo, lt - 1);                         // sort the "small" part
    sort(a, lt + 1, gt - 1);                     // sort the "middle" part
    sort(a, gt + 1, hi);                         // sort the "big" part
}
```
What the real JDK (14 and later) adds:
- Arrays shorter than about 44 to 65 elements use **insertion sort** (simple, and fast on tiny inputs).
- If the array looks almost sorted (a few long sorted "runs"), it **merges the runs** instead.
- If the recursion gets suspiciously deep (bad pivots), it switches to **heap sort**, so the worst case stays **O(n log n)**.
- Very large arrays can be sorted in parallel with `Arrays.parallelSort`.
- **Time:** O(n log n). **Space:** O(log n) for the recursion. **Not stable**, but for plain numbers that doesn't matter: two 5s look identical.

### `Arrays.sort(Object[])` and `Collections.sort`: TimSort (objects)
**Picture:** a librarian who notices that some shelves are already in order. Instead of re-sorting everything, she finds those already-sorted stretches ("runs"), makes short runs longer with insertion sort, and then **merges** neighbouring runs like zipping two sorted queues together.
1. Walk the array and find **runs** (already ascending, or strictly descending, which get reversed).
2. Runs shorter than **minRun** (between 16 and 32 elements in Java) are extended with **binary insertion sort**.
3. Runs are pushed on a stack and merged when their sizes break a balance rule, so merges stay even.
4. While merging, if one side keeps winning, it **gallops** (jumps ahead with a binary search) instead of comparing one by one.
- **Time:** O(n log n) worst case, but **O(n)** if the data is already sorted. **Space:** up to O(n) temporary buffer.
- **Stable:** equal items keep their original order. That's why objects use TimSort: sort orders by date, then by customer, and the date order survives inside each customer.
- Arrays with fewer than 32 elements are sorted with binary insertion sort alone.
- If your comparator breaks the rules (for example `a < b` and `b < a` both true), TimSort can throw `IllegalArgumentException: Comparison method violates its general contract!`

### `Arrays.binarySearch(int[] a, int key)`
```java
static int binarySearch(int[] a, int key) {  // returns the index, or -(insertion point) - 1
    int low = 0, high = a.length - 1;            // the search window: the whole array
    while (low <= high) {                        // while the window isn't empty
        int mid = (low + high) >>> 1;            // middle; >>> 1 avoids overflow (Day 3)
        if (a[mid] < key) low = mid + 1;         // key is to the right: drop the left half
        else if (a[mid] > key) high = mid - 1;   // key is to the left: drop the right half
        else return mid;                         // found it
    }
    return -(low + 1);                           // not found: encode where it WOULD go
}
```
- O(log n) time, O(1) space.
- When the key is missing, the answer is `-(insertionPoint) - 1`. For `[1, 3, 5, 9]`, searching `4` returns `-3` (4 would go at index 2). The `- 1` makes sure "not found at index 0" (−1) is different from "found at index 0" (0).
- If there are duplicates, it returns **any** matching index, not necessarily the first.

### `Arrays.fill(a, value)`
A plain loop: `for (int i = 0; i < a.length; i++) a[i] = value;`. O(n). For object arrays, every slot gets the **same** reference: `Arrays.fill(rows, new int[3])` makes all rows the same array. A classic bug.

### `System.arraycopy`, `Arrays.copyOf`, `Arrays.copyOfRange`, `clone()`
```java
static int[] copyOf(int[] original, int newLength) {  // a new array of the new length with the old values copied in
    int[] copy = new int[newLength];             // new zero-filled array of the new size
    System.arraycopy(original, 0, copy, 0,       // copy from the start...
            Math.min(original.length, newLength)); // ...as many elements as fit
    return copy;                                 // extra slots stay 0
}
```
- `System.arraycopy` is a **native** method: the JVM copies the whole memory block at once (like `memmove` in C), which is much faster than a Java loop. It also works when source and destination overlap.
- `copyOfRange(a, from, to)` makes a new array of length `to - from` and arraycopies that slice. `clone()` does the same for the whole array.
- All are O(n) time and O(n) space, and all are **shallow**: for `Object[]`, the references are copied, not the objects.

### `Arrays.equals(a, b)` and `Arrays.deepToString`
- `equals`: if same reference, `true`; if either is `null` or the lengths differ, `false`; otherwise compare element by element. O(n), stops at the first difference. (The real code compares big blocks at once with a vectorized intrinsic.)
- `deepToString`: like `toString`, but when an element is itself an array it calls itself recursively. It also detects an array that contains itself and prints `[...]` instead of recursing forever.

### `Arrays.stream(a).sum()`
Creates an `IntStream` that walks the array, then adds everything up. O(n), O(1) extra. It's neat, but a plain for loop is just as fast and easier to debug. Streams get their own lesson after OOP.

### `ArrayList` growth (from section 9)
```java
private void grow() {                            // called when the internal array is full
    int oldCapacity = elementData.length;        // current size of the hidden array
    int newCapacity = oldCapacity + (oldCapacity >> 1); // old + old/2 = 1.5 × old
    elementData = Arrays.copyOf(elementData, newCapacity); // new bigger array, copy everything
}
```
Default capacity is 10 (allocated on the first `add`). Growth goes 10 → 15 → 22 → 33 → 49 → ... One copy is O(n), but because the array grows by 50% each time, the copies add up to only O(n) over n adds, so each `add` is **amortized O(1)**.

### Run it yourself: `Day8Inside.java`
Simple versions of `Arrays.toString`, `binarySearch`, `copyOf` and `equals`, checked against the JDK on 20,000 random arrays, plus the array traps an interviewer likes.

**New words:** the **default value** is what a new array slot holds before you write anything: `0` for numbers, `false` for boolean, `'\u0000'` for char, `null` for objects. A **bounds check** is the JVM testing `0 ≤ i < length` on every `a[i]`. The **insertion point** is where a missing key would have to go to keep the array sorted.
```java
import java.util.*;                                         // Arrays, Random

public class Day8Inside {                                   // simple versions of the Arrays helpers, checked against the JDK
    static String myToString(int[] a) {                     // Arrays.toString
        if (a == null) return "null";                       // the JDK prints "null" too
        StringBuilder sb = new StringBuilder("[");          // opening bracket
        for (int i = 0; i < a.length; i++) {                // each element
            if (i > 0) sb.append(", ");                     // comma + space between elements
            sb.append(a[i]);                                // the number
        }
        return sb.append(']').toString();                   // closing bracket
    }

    static int myBinarySearch(int[] a, int key) {           // Arrays.binarySearch on a sorted array
        int lo = 0, hi = a.length - 1;                      // the part still possible
        while (lo <= hi) {                                  // while that part is not empty
            int mid = (lo + hi) >>> 1;                      // middle, without int overflow
            if (a[mid] < key) lo = mid + 1;                 // key is to the right
            else if (a[mid] > key) hi = mid - 1;            // key is to the left
            else return mid;                                // found it
        }
        return -(lo + 1);                                   // not found: encode where it WOULD go
    }

    static int[] myCopyOf(int[] a, int newLen) {            // Arrays.copyOf
        int[] b = new int[newLen];                          // new array, already full of zeros
        for (int i = 0; i < Math.min(a.length, newLen); i++) b[i] = a[i]; // copy what fits
        return b;                                           // longer: zero padded; shorter: cut
    }

    static boolean myEquals(int[] a, int[] b) {             // Arrays.equals
        if (a == b) return true;                            // same array (or both null)
        if (a == null || b == null || a.length != b.length) return false; // quick no
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false; // first difference
        return true;                                        // all equal
    }

    public static void main(String[] args) {  // the program starts here
        int[] fresh = new int[3];                           // new arrays start full of default values
        String[] names = new String[2];                     // objects default to null
        System.out.println(myToString(fresh) + " " + Arrays.toString(names)); // [0, 0, 0] [null, null]
        try { fresh[3] = 1; } catch (ArrayIndexOutOfBoundsException e) { System.out.println(e.getMessage()); } // the bounds check

        Random rnd = new Random(8);                         // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 20_000; t++) {                  // random arrays
            int[] a = new int[rnd.nextInt(8)];              // length 0..7
            for (int i = 0; i < a.length; i++) a[i] = rnd.nextInt(20); // small values, so repeats happen
            if (!myToString(a).equals(Arrays.toString(a))) bad++; // toString must match
            int len = rnd.nextInt(10);                      // a new length
            if (!Arrays.equals(myCopyOf(a, len), Arrays.copyOf(a, len))) bad++; // copyOf must match
            int[] s = a.clone(); Arrays.sort(s);            // a sorted copy
            int key = rnd.nextInt(22) - 1;                  // a key, maybe missing
            int mine = myBinarySearch(s, key), jdk = Arrays.binarySearch(s, key); // both answers
            boolean distinct = Arrays.stream(s).distinct().count() == s.length; // with repeats, ANY matching index is allowed
            if (distinct ? mine != jdk : (mine >= 0) != (jdk >= 0)) bad++; // compare fairly
            if (myEquals(a, s) != Arrays.equals(a, s)) bad++; // equals must match
        }
        System.out.println("mismatches: " + bad);           // expect 0

        int[] x = {1, 2}, y = {1, 2};                       // two arrays with the same contents
        System.out.println((x == y) + " " + x.equals(y) + " " + Arrays.equals(x, y)); // false false true
        int[][] grid = {{1, 2}, {3}};                       // a jagged 2D array
        System.out.println(Arrays.toString(grid).startsWith("[[I@") + " " + Arrays.deepToString(grid)); // need deepToString
        int[] sorted = {10, 20, 30};                        // sorted, distinct
        System.out.println(Arrays.binarySearch(sorted, 25) + " -> insert at " + (-Arrays.binarySearch(sorted, 25) - 1)); // -3 -> 2

        int cap = 10;                                       // ArrayList's first real capacity
        StringBuilder growth = new StringBuilder("ArrayList capacity: 10"); // the growth story
        for (int i = 0; i < 5; i++) { cap = cap + (cap >> 1); growth.append(" -> ").append(cap); } // grows by half each time
        System.out.println(growth);                         // 10 -> 15 -> 22 -> 33 -> 49 -> 73
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
[0, 0, 0] [null, null]
Index 3 out of bounds for length 3
mismatches: 0
false false true
true [[1, 2], [3]]
-3 -> insert at 2
ArrayList capacity: 10 -> 15 -> 22 -> 33 -> 49 -> 73
```
**What the output teaches:**
- New arrays are never "garbage": they are filled with default values. A String array holds `null`s, so calling `names[0].length()` would throw `NullPointerException`.
- The bounds check message says exactly what went wrong: `Index 3 out of bounds for length 3`. Valid indexes are 0 to length − 1.
- `x == y` and `x.equals(y)` are both **false** for two arrays with the same contents: arrays don't override `equals`. Use `Arrays.equals` (or `Arrays.deepEquals` for 2D arrays).
- `Arrays.toString` on a 2D array prints addresses like `[[I@...`; use `Arrays.deepToString`.
- `binarySearch` returns `-(insertionPoint) - 1` for a missing key, so `-3` means "would go at index 2". With duplicates, it may return **any** of the matching indexes. The array **must** be sorted first; on unsorted data the answer is meaningless.
- `ArrayList` grows by half each time (10 → 15 → 22 → 33 → 49 → 73). Every growth copies the array, but adds are still O(1) on average.

## 14c. Corrections and precision notes
> **In one line:** corrections and exact facts about arrays.
>
> **Picture:** a red-pen correction in the margin.

- **Section 6, descending sort:** `Arrays.sort(boxed, (p, q) -> q - p)` works for small numbers but is a real bug for large ones: `q - p` can overflow. For `p = -2,000,000,000` and `q = 2,000,000,000`, `q - p` wraps to a negative number and the order is wrong. Use one of these instead:
```java
Arrays.sort(boxed, (p, q) -> Integer.compare(q, p));   // safe: compares without subtracting
Arrays.sort(boxed, java.util.Collections.reverseOrder()); // built-in descending order
```
- **Section 6, `binarySearch`:** when the value is missing, the result is `-(insertionPoint) - 1`, not just "some negative number". See 14b.
- **Section 12, answer 12:** since JDK 14, `Arrays.sort(int[])` is **O(n log n) in the worst case** too, because it falls back to heap sort when partitions go bad. "O(n log n) average" was the older behaviour.

## 14d. More scenario-based questions
> **In one line:** real work situations where arrays decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A leaderboard sorts `Integer[] scores` with `(a, b) -> b - a`. It works for months, then one day the order is scrambled after someone logged a score of −2,000,000,000 as a test. Why?**
   `b - a` overflowed and flipped the sign of the comparison. Use `Integer.compare(b, a)` or `Comparator.reverseOrder()`. Never subtract in a comparator.
8. **Code does `int[][] grid = new int[3][]; Arrays.fill(grid, new int[4]); grid[0][0] = 9;` and every row now starts with 9. Why?**
   `fill` put the **same** row array into every slot. Create each row separately: `for (int r = 0; r < 3; r++) grid[r] = new int[4];`.
9. **A service keeps the last 1 million request IDs in an `ArrayList<Integer>` and checks `list.contains(id)` for every new request. CPU is at 100%. What's the cost and the fix?**
   `contains` is O(n), so 1 million checks per second × 1 million elements is far too much. Use a `HashSet<Integer>` (O(1) average), or keep a sorted `int[]` and `Arrays.binarySearch` (O(log n)).
10. **You sort a list of `Document` objects by status. The UI team complains that documents with the same status jump around between refreshes, even though they were already ordered by upload time. Does Java's sort cause this?**
   No. `Collections.sort` / `List.sort` use **TimSort, which is stable**, so equal statuses keep their previous order. The jumping means the list arrived in a different order each time (for example from a database query with no `ORDER BY`). Sort by both keys: `comparing(Document::status).thenComparing(Document::uploadedAt)`.

**Practice:** solve [day-08-practice-problems.md](day-08-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small array jobs that print every step, so you can watch the indexes move.
>
> **Picture:** a slow-motion replay of a cricket shot: you see every movement that was too fast to notice live.

Each trace prints the values after every step, so you can follow along with a pencil.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Finding the max | `best` starts at `a[0]`, and only a strictly bigger value replaces it |
| 2 | Reversing in place | 5 elements need only 2 swaps; the middle never moves |
| 3 | Binary search, hit and miss | The window halves each time; on a miss, `lo` is the insertion point |
| 4 | Alias versus clone | Changing through the alias changes the original; the clone is separate |
| 5 | Inserting into a full array | A new array, then two copies around the new slot: O(n) |
| 6 | Walking a 2D grid | Row by row; the inner loop moves along one row |

```java
import java.util.Arrays;                                        // toString and binarySearch

public class Day8Trace {                                        // prints each step of the basic array jobs
    public static void main(String[] args) {                    // run every trace
        System.out.println("Trace 1: max of {120, 1500, 87, 3020, 450}"); // heading
        int[] ms = {120, 1500, 87, 3020, 450};                  // response times
        int best = ms[0];                                       // the first one is the champion so far
        System.out.println("  start best = " + best);           // show the start
        for (int i = 1; i < ms.length; i++) {                   // challenge with every other element
            boolean wins = ms[i] > best;                        // does it beat the champion?
            if (wins) best = ms[i];                             // new champion
            System.out.println("  i=" + i + " a[i]=" + ms[i] + (wins ? " beats it" : " does not") + ", best = " + best); // one step
        }
        System.out.println("Trace 2: reverse in place with two pointers"); // heading
        int[] a = {1, 2, 3, 4, 5};                              // odd length
        int left = 0, right = a.length - 1;                     // one pointer at each end
        while (left < right) {                                  // until they meet
            int t = a[left]; a[left] = a[right]; a[right] = t;  // swap the two ends
            System.out.println("  swap index " + left + " and " + right + " -> " + Arrays.toString(a)); // one step
            left++; right--;                                    // move both inward
        }
        System.out.println("  left=" + left + " right=" + right + ": they met, the middle stays"); // stop reason
        System.out.println("Trace 3: binary search for 9, then for 6, in {1, 3, 5, 9, 12}"); // heading
        int[] s = {1, 3, 5, 9, 12};                             // sorted array
        for (int key : new int[]{9, 6}) {                       // one found, one missing
            int lo = 0, hi = s.length - 1, found = -1;          // the window is the whole array
            while (lo <= hi) {                                  // window not empty
                int mid = (lo + hi) >>> 1;                      // middle, without overflow
                System.out.println("  key " + key + ": lo=" + lo + " hi=" + hi + " mid=" + mid + " a[mid]=" + s[mid]); // look
                if (s[mid] < key) lo = mid + 1;                 // key is to the right
                else if (s[mid] > key) hi = mid - 1;            // key is to the left
                else { found = mid; break; }                    // hit
            }
            System.out.println("  key " + key + ": " + (found >= 0 ? "found at " + found : "missing, insertion point " + lo + ", JDK returns " + Arrays.binarySearch(s, key))); // result
        }
        System.out.println("Trace 4: alias versus clone");      // heading
        int[] original = {1, 2, 3};                             // the real array
        int[] alias = original;                                 // same array, second name
        int[] copy = original.clone();                          // a new array with the same values
        alias[0] = 100;                                         // change through the alias
        copy[1] = 200;                                          // change only the copy
        System.out.println("  original=" + Arrays.toString(original) + " alias=" + Arrays.toString(alias) + " copy=" + Arrays.toString(copy)); // compare
        System.out.println("  original == alias: " + (original == alias) + ", original == copy: " + (original == copy)); // same object?
        System.out.println("Trace 5: insert 99 at index 1 of {4, 9, 2}"); // heading
        int[] small = {4, 9, 2};                                // full array
        int[] big = new int[small.length + 1];                  // one more slot
        System.arraycopy(small, 0, big, 0, 1);                  // copy the part before index 1
        System.out.println("  after copying the front: " + Arrays.toString(big)); // step
        big[1] = 99;                                            // put the new value
        System.out.println("  after placing 99:        " + Arrays.toString(big)); // step
        System.arraycopy(small, 1, big, 2, small.length - 1);   // copy the rest one place right
        System.out.println("  after copying the rest:  " + Arrays.toString(big)); // done
        System.out.println("Trace 6: row-by-row walk of a 2 x 3 grid"); // heading
        int[][] g = {{1, 2, 3}, {4, 5, 6}};                     // 2 rows, 3 columns
        int total = 0;                                          // running total
        for (int r = 0; r < g.length; r++) {                    // each row
            for (int c = 0; c < g[r].length; c++) {             // each column in that row
                total += g[r][c];                               // add the cell
                System.out.println("  g[" + r + "][" + c + "]=" + g[r][c] + " total=" + total); // one cell
            }
        }
    }
}
```
```text
Trace 1: max of {120, 1500, 87, 3020, 450}
  start best = 120
  i=1 a[i]=1500 beats it, best = 1500
  i=2 a[i]=87 does not, best = 1500
  i=3 a[i]=3020 beats it, best = 3020
  i=4 a[i]=450 does not, best = 3020
Trace 2: reverse in place with two pointers
  swap index 0 and 4 -> [5, 2, 3, 4, 1]
  swap index 1 and 3 -> [5, 4, 3, 2, 1]
  left=2 right=2: they met, the middle stays
Trace 3: binary search for 9, then for 6, in {1, 3, 5, 9, 12}
  key 9: lo=0 hi=4 mid=2 a[mid]=5
  key 9: lo=3 hi=4 mid=3 a[mid]=9
  key 9: found at 3
  key 6: lo=0 hi=4 mid=2 a[mid]=5
  key 6: lo=3 hi=4 mid=3 a[mid]=9
  key 6: missing, insertion point 3, JDK returns -4
Trace 4: alias versus clone
  original=[100, 2, 3] alias=[100, 2, 3] copy=[1, 200, 3]
  original == alias: true, original == copy: false
Trace 5: insert 99 at index 1 of {4, 9, 2}
  after copying the front: [4, 0, 0, 0]
  after placing 99:        [4, 99, 0, 0]
  after copying the rest:  [4, 99, 9, 2]
Trace 6: row-by-row walk of a 2 x 3 grid
  g[0][0]=1 total=1
  g[0][1]=2 total=3
  g[0][2]=3 total=6
  g[1][0]=4 total=10
  g[1][1]=5 total=15
  g[1][2]=6 total=21
```
**What to notice:**
- Trace 1 makes n − 1 comparisons: O(n) time, O(1) extra space.
- Trace 3 looked at only 2 elements out of 5. For a million sorted elements, binary search needs about 20 looks.
- In Trace 5, the array could not grow, so a new one was made. `ArrayList` does exactly this when it is full (and grows by half each time to make it rare).

## 14f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each Arrays method from this note as a few lines of plain Java, with its cost, checked against the real one.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Arrays.sort(int[])` | sorts numbers ascending | insertion sort for tiny ranges (below); dual-pivot quicksort for big ones | O(n log n) average | O(log n) stack |
| `Arrays.sort(Object[], cmp)` | sorts objects by a rule, keeping ties in order | TimSort: find sorted runs, merge them | O(n log n) | O(n) |
| `Arrays.binarySearch(a, key)` | index of key in a sorted array, or `-(insertion point) - 1` | halve the window until found or empty | O(log n) | O(1) |
| `Arrays.fill(a, v)` | v in every slot | `for` loop | O(n) | O(1) |
| `Arrays.copyOf(a, len)` | a new array of length len with the old values | new array + `System.arraycopy` | O(len) | O(len) |
| `Arrays.copyOfRange(a, from, to)` | slots from..to−1 in a new array (padded with 0 past the end) | loop from `from` to `min(to, length)` | O(to − from) | O(to − from) |
| `a.clone()` | a shallow copy | new array + copy every slot | O(n) | O(n) |
| `System.arraycopy(src, sp, dst, dp, n)` | copy n slots fast (handles overlap) | a `for` loop, done in native code | O(n) | O(1) |
| `Arrays.equals(a, b)` | same length and same values? | null checks, length check, then compare slot by slot | O(n) | O(1) |
| `Arrays.toString` / `deepToString` | `[1, 2]` / `[[1], [2, 3]]` | `StringBuilder` with brackets and `", "` | O(total elements) | O(output length) |
| `Arrays.stream(a).sum()` | the sum as an `int` | a loop with an `int` total (so it can overflow) | O(n) | O(1) |

The program writes the simple versions by hand and compares them with the JDK on 20,000 random arrays.

```java
import java.util.*;                                             // Arrays, Random

public class Day8Builtins {                                     // hand-made versions of the Arrays methods in this note, checked against the JDK
    static void mySort(int[] a) {                               // insertion sort: the simple idea the JDK also uses for tiny ranges
        for (int i = 1; i < a.length; i++) {                    // grow the sorted part one element at a time
            int x = a[i], j = i - 1;                            // the new element, and where to compare
            while (j >= 0 && a[j] > x) { a[j + 1] = a[j]; j--; } // shift bigger ones right
            a[j + 1] = x;                                       // drop the new element into the gap
        }
    }
    static int myBinarySearch(int[] a, int key) {               // same contract as Arrays.binarySearch (distinct values)
        int lo = 0, hi = a.length - 1;                          // the search window
        while (lo <= hi) {                                      // window not empty
            int mid = (lo + hi) >>> 1;                          // middle without overflow
            if (a[mid] < key) lo = mid + 1;                     // go right
            else if (a[mid] > key) hi = mid - 1;                // go left
            else return mid;                                    // found
        }
        return -(lo + 1);                                       // missing: -(insertion point) - 1
    }
    static int[] myCopyOfRange(int[] a, int from, int to) {     // Arrays.copyOfRange
        if (from > to) throw new IllegalArgumentException(from + " > " + to); // same check as the JDK
        int[] out = new int[to - from];                         // the new length
        for (int i = from; i < Math.min(to, a.length); i++) out[i - from] = a[i]; // copy what exists; the rest stays 0
        return out;                                             // the copy
    }
    static boolean myEquals(int[] a, int[] b) {                 // Arrays.equals
        if (a == b) return true;                                // same object (or both null)
        if (a == null || b == null || a.length != b.length) return false; // cannot be equal
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false; // first difference decides
        return true;                                            // every slot matched
    }
    static long mySum(int[] a) { long s = 0; for (int x : a) s += x; return s; } // Arrays.stream(a).asLongStream().sum()
    static String myDeep(int[][] g) {                           // Arrays.deepToString for an int[][]
        StringBuilder sb = new StringBuilder("[");              // outer bracket
        for (int r = 0; r < g.length; r++) {                    // each row
            if (r > 0) sb.append(", ");                         // separator between rows
            sb.append(Arrays.toString(g[r]));                   // the row itself
        }
        return sb.append(']').toString();                       // close
    }
    public static void main(String[] args) {                    // compare each hand version with the JDK one
        Random r = new Random(8);                               // fixed seed
        int bad = 0;                                            // mismatches
        for (int t = 0; t < 20000; t++) {                       // many random arrays
            int n = r.nextInt(30);                              // length 0..29
            int[] a = new int[n];                               // the array
            for (int i = 0; i < n; i++) a[i] = r.nextInt(201) - 100; // values -100..100
            int[] x = a.clone(), y = a.clone();                 // two copies to sort
            Arrays.sort(x); mySort(y);                          // JDK and hand sort
            if (!Arrays.equals(x, y)) bad++;                    // compare
            int[] d = Arrays.stream(x).distinct().toArray();    // distinct sorted values (binarySearch is exact then)
            int key = r.nextInt(221) - 110;                     // a key that may or may not be present
            if (Arrays.binarySearch(d, key) != myBinarySearch(d, key)) bad++; // compare
            int from = r.nextInt(n + 1), to = from + r.nextInt(10); // a range that may run past the end
            if (!Arrays.equals(Arrays.copyOfRange(a, from, to), myCopyOfRange(a, from, to))) bad++; // compare
            if (Arrays.equals(a, y) != myEquals(a, y)) bad++;   // compare (usually false: y is sorted)
            if (Arrays.stream(a).asLongStream().sum() != mySum(a)) bad++; // compare
        }
        int[][] g = {{1}, {2, 3}, {}};                          // a jagged grid with an empty row
        if (!Arrays.deepToString(g).equals(myDeep(g))) bad++;   // compare
        System.out.println("random checks: 20000 arrays, mismatches = " + bad); // expect 0
        System.out.println("binarySearch({1,3,5,9}, 6) = " + Arrays.binarySearch(new int[]{1, 3, 5, 9}, 6)); // -4
        System.out.println("copyOfRange({1,2,3}, 1, 6) = " + Arrays.toString(Arrays.copyOfRange(new int[]{1, 2, 3}, 1, 6))); // padded with 0
        int[] big = {Integer.MAX_VALUE, Integer.MAX_VALUE};     // two huge values
        System.out.println("int stream sum = " + Arrays.stream(big).sum() + ", long sum = " + mySum(big)); // overflow vs correct
        System.out.println("deepToString = " + Arrays.deepToString(g)); // nested printing
    }
}
```
```text
random checks: 20000 arrays, mismatches = 0
binarySearch({1,3,5,9}, 6) = -4
copyOfRange({1,2,3}, 1, 6) = [2, 3, 0, 0, 0]
int stream sum = -2, long sum = 4294967294
deepToString = [[1], [2, 3], []]
```
**What to notice:**
- Zero mismatches: the simple versions give the same answers as the JDK.
- Insertion sort is O(n²), so it is only good for small arrays. The JDK switches to it for ranges of fewer than about 44 elements, because it is fastest there.
- `Arrays.stream(big).sum()` gave −2: the `int` total wrapped around. Use a `long` total (or `asLongStream().sum()`) when values can be large.
- `copyOfRange` past the end pads with 0 instead of throwing. `deepToString` prints an empty row as `[]`.

## 14g. Bridge from Day 7: varargs is secretly an array (taught 2026-12-08)
> **In one line:** `int... nums` in a method is just an `int[]` that Java builds for you from the values you pass.
>
> **Picture:** a shopping bag at the counter: you hand over 3 loose apples, the cashier puts them in one bag (the array), and the method gets the bag.

**New words**
- **varargs** ("variable arguments"): a parameter written `type... name` that accepts zero or more values.
- **array parameter**: a method slot of type `int[]`; the method receives a reference to the caller's array, not a copy.

```java
import java.util.Arrays;                           // for Arrays.toString

public class VarargsIsArray {                      // shows that varargs and arrays are the same thing
    static int sum(int... nums) {                  // nums is really an int[]
        int total = 0;                             // running total
        for (int i = 0; i < nums.length; i++) total += nums[i]; // .length and [i] work: it IS an array
        return total;                              // hand back the total
    }
    static int max(int[] a) {                      // a plain array parameter
        int best = a[0];                           // first box is champion so far
        for (int i = 1; i < a.length; i++) if (a[i] > best) best = a[i]; // challengers take the title
        return best;                               // biggest value
    }
    static void reset(int[] a) { a[0] = 0; }       // writes into the CALLER's array (same object)
    public static void main(String[] args) {       // program starts here
        System.out.println(sum(4, 9, 2));          // 15 -> Java builds new int[]{4, 9, 2}
        System.out.println(sum());                 // 0  -> Java builds new int[0] (never null)
        System.out.println(sum(new int[]{1, 2, 3})); // 6 -> you may pass an array directly
        int[] marks = {70, 85, 90, 65};            // four marks
        System.out.println(max(marks));            // 90
        reset(marks);                              // method changes box 0
        System.out.println(Arrays.toString(marks)); // [0, 85, 90, 65] -> caller sees the change
        int[] backup = marks;                      // NOT a copy: second name for the same array
        backup[1] = 99;                            // writes through the alias
        System.out.println(marks[1]);              // 99
        int[] copy = marks.clone();                // a real (shallow) copy
        copy[2] = 1;                               // change only the copy
        System.out.println(marks[2]);              // 90 -> original untouched
    }
}
```
Verified output on JDK 21.0.13: `15`, `0`, `6`, `90`, `[0, 85, 90, 65]`, `99`, `90`.

**How it works inside:** the compiler rewrites `sum(4, 9, 2)` into `sum(new int[]{4, 9, 2})` and marks the method with a varargs flag in the `.class` file. So each varargs call costs one small array allocation: O(k) time and O(k) space for k values. That's why `List.of` and `EnumSet.of` have fixed-count overloads (1, 2, 3... values) before falling back to varargs.

**Rules and gotchas**
- Only one varargs parameter, and it must be the last: `f(String label, int... nums)` is fine, `f(int... nums, String label)` won't compile.
- No values means an empty array (`length 0`), not `null`. But `sum((int[]) null)` really passes `null`, and `nums.length` then throws `NullPointerException`.
- `main(String[] args)` can also be written `main(String... args)`; both are the same to the JVM.
- Passing an array to a method is pass-by-value of the **reference**: the method can change the boxes (`reset` above), but `a = new int[3];` inside the method does not change the caller's variable.

**Interview Q:** "What is the difference between `int[] a` and `int... a` as a parameter?" **A:** Inside the method there is none; both are `int[]`. Only the caller differs: varargs lets you pass loose values (or nothing), and the compiler builds the array.

## 14h. Scenario answers from the lessons (taught 2026-12-08)
1. **Day 7 scenario (discount rule copy-pasted into 5 screens, one missed when 10% became 12%).** The rule was duplicated, so one change needed five edits and one was forgotten. Put it in one method, for example `static double discountedPrice(double amount)`, and have all five screens call it. Then the change is one edit, one test, and every screen agrees. This is the DRY rule ("Don't Repeat Yourself").
2. **Today's scenario: a report method sorts the caller's array.** A helper `static int median(int[] times) { Arrays.sort(times); return times[times.length / 2]; }` is called from a screen that later prints the response times "in arrival order", and they come out sorted. Why? The method received a reference to the same array and sorted it in place, so the caller's data changed. Fix: sort a copy inside the method (`int[] sorted = times.clone(); Arrays.sort(sorted);`), costing O(n) extra space, and document whether a method changes its input.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Array = fixed-size row of same-type boxes, index 0..length-1, `arr.length`.
- Defaults: 0 / false / '\u0000' / null.
- Access/update O(1); search O(n) (O(log n) if sorted + binary search); middle insert/delete O(n).
- `b = a` shares; `clone()` / `Arrays.copyOf` copies (shallow).
- `Arrays.toString / sort / binarySearch / fill / equals / copyOfRange / deepToString`.
- 2D = array of arrays; rows may differ (jagged).
- Arrays are objects on the heap.
- `int... nums` = `int[]` built by the compiler; zero values gives `length 0`, not null.
- A method that gets an array can change the caller's boxes; copy first if it must not.

**Next:** Strings in depth: immutability, the String pool and StringBuilder.
