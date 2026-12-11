# Day 24: Heaps and `PriorityQueue` (array heap, siftUp/siftDown, heapify, top-K, merge K, running median)

## 1. Simple explanation
> **In one line:** a heap always gives you the smallest (or largest) item in O(1), and adds or removes items in O(log n).
>
> **Picture:** a hospital emergency room: the most urgent patient is always seen next, whatever order people arrived in.

A **heap** answers one question very fast: **"what is the smallest (or biggest) thing right now?"**, even while things keep being added and removed.

**Child-level picture: a hospital emergency room.** Patients don't get seen in the order they arrive (that would be a queue, Day 17). The **most urgent** patient is always seen next. A new patient with a heart attack jumps ahead of someone with a sprained ankle. The nurse doesn't keep everyone sorted in a perfect line; she only needs to know **who is the most urgent right now**. That is a **priority queue**, and a heap is the clever way to build one.

The trick: a heap is a **binary tree with only two rules**:
1. **Shape rule:** it is a **complete** binary tree: every level is full except maybe the last, which fills from the left (Day 22's definitions).
2. **Order rule (min-heap):** every parent is **≤** its children. So the smallest element is always at the **root**.

That's all. Siblings are in no particular order, and the left subtree is not "smaller" than the right one (that's a BST, Day 23). A heap is **less** sorted than a BST, and that's why it's cheaper to maintain.

Because the shape is complete, there are **no gaps**, so the tree fits perfectly in a plain **array**, with no `left`/`right` pointers at all.

Where heaps show up at work:
- Job schedulers: run the highest-priority (or earliest-deadline) job next.
- "Top 10 slowest endpoints" from a huge log, without sorting the whole log.
- Merging sorted log files from many servers into one timeline.
- Dijkstra's shortest path and timers (`ScheduledThreadPoolExecutor` keeps its tasks in a heap ordered by run time).

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Priority queue** | The idea: "add things, always remove the best one". A heap is the usual way to build it |
| **Binary heap** | A complete binary tree stored in an array, with the heap order rule |
| **Min-heap / max-heap** | Root is the smallest / the biggest; every parent ≤ / ≥ its children |
| **Index rules (0-based)** | For index i: parent `(i − 1) / 2`, left child `2i + 1`, right child `2i + 2` |
| **siftUp (bubble up, swim)** | Move an element up while it is smaller than its parent (after an add) |
| **siftDown (bubble down, sink)** | Move an element down, swapping with the **smaller** child, while it is bigger than that child (after removing the root) |
| **Heapify** | Turn an arbitrary array into a heap in place, in **O(n)**, by sifting down every parent from the last one to the root |
| **Heapsort** | Heapify, then repeatedly swap the root to the end and sift down: O(n log n), O(1) extra space, not stable |
| **Top-K** | Keep only the k best items seen so far in a heap of size k |
| **Comparator** | The rule that decides "better" for objects (Day 19) |
| **Complete binary tree** | Every level is full except possibly the last, which is filled from the left (example: the shape every heap has) |
| **Sift up / sift down** | Swap a node with its parent / its smaller child until the heap rule holds (example: after `offer` / after `poll`) |
| **Heap property** | Each parent ≤ its children (min-heap) or ≥ them (max-heap) (example: the root is the minimum) |

## 3. The array picture
> **In one line:** a heap is a complete binary tree stored in an array: the children of i are 2i + 1 and 2i + 2.
>
> **Picture:** seats in a cinema filled row by row, left to right, with no gaps.

```
            1                 index:  0  1  2  3  4  5
          /   \               value: [1, 3, 2, 5, 9, 8]
         3     2
        / \   /               children of index 1 (value 3): 2*1+1 = 3 (5) and 2*1+2 = 4 (9)
       5   9 8                parent of index 5 (value 8):   (5-1)/2 = 2 (value 2)
```
Read the array level by level, left to right, and you get the tree. Because the tree is complete, its height is ⌊log₂ n⌋: about **20 levels for a million** elements. Every operation walks at most one path from the root to a leaf, so it costs O(log n).

## 3a. More new words, in plain language
> **In one line:** the remaining new words in this note, each explained as if to a child.
>
> **Picture:** labels on the buttons of a new machine before you press any of them.

| Word | Plain meaning |
|---|---|
| Priority | how important something is; the heap always hands out the most important first |
| Min-heap / max-heap | the smallest / the biggest value always sits at the top (index 0) |
| Complete tree | every level is full except the last, which fills from the left, so an array holds it with no gaps |
| Sift up | a new value swaps with its parent while it beats the parent ("bubbling up") |
| Sift down | the value at the top swaps with its better child until both children are no better ("sinking") |
| Heapify | turning a whole unordered array into a heap at once, by sifting down every parent from the last one up |
| Heapsort | heapify, then move the top to the end of the array again and again |
| Top-k | the k biggest (or smallest) values of a big input |
| K-way merge | joining k sorted lists into one by always taking the smallest front value |
| Running median | the middle value of all numbers seen so far, updated after every new number |
| Lazy deletion | instead of searching for an item to delete, mark it and throw it away when it reaches the top |
| Stable | equal items come out in the order they went in; heaps are not stable |
| Tie-breaker | a second rule (such as an arrival number) that decides between items with equal priority |
| Amortized | the average cost per operation over many operations, counting rare expensive ones (like growing the array) |

## 4. Build your own min-heap (full code)
> **In one line:** add at the end and sift up; remove the root, move the last item to the top, and sift down.
>
> **Picture:** a new employee starts at the bottom and gets promoted past every boss who is less important; when the CEO leaves, the newest hire is put in charge and demoted until they fit.

```java
import java.util.Arrays;                         // copyOf to grow, toString to print

public class MinHeap {  // a min-heap of ints stored in an array
    private int[] a = new int[4];                // the heap lives in a plain array
    private int size = 0;                        // how many slots are used

    // For the node at index i: parent (i - 1) / 2, children 2i + 1 and 2i + 2.
    private static int parent(int i) { return (i - 1) / 2; } // one level up
    private static int left(int i) { return 2 * i + 1; }     // left child
    private static int right(int i) { return 2 * i + 2; }    // right child

    public void add(int x) {                     // O(log n)
        if (size == a.length) a = Arrays.copyOf(a, size * 2); // full: double the array (amortized O(1))
        a[size] = x;                             // 1. put it in the first free slot (keeps the shape complete)
        siftUp(size);                            // 2. bubble it up until its parent is not bigger
        size++;                                  // one more element
    }

    private void siftUp(int i) {  // move a[i] up while its parent is bigger: O(log n)
        int x = a[i];                            // the element moving up
        while (i > 0 && a[parent(i)] > x) {      // parent is bigger: wrong order
            a[i] = a[parent(i)];                 // pull the parent down one level
            i = parent(i);                       // move up
        }
        a[i] = x;                                // drop x into its final place
    }

    public int peek() { return a[0]; }           // the smallest is always at the root: O(1)

    public int poll() {                          // remove the smallest: O(log n)
        int min = a[0];                          // the answer
        size--;                                  // one fewer element
        a[0] = a[size];                          // 1. move the LAST element to the root
        siftDown(0);                             // 2. push it down until both children are bigger
        return min;  // the smallest element
    }

    private void siftDown(int i) {  // move a[i] down while a child is smaller: O(log n)
        int x = a[i];                            // the element moving down
        while (left(i) < size) {                 // while i has at least a left child
            int c = left(i);                     // assume the left child is the smaller one
            if (right(i) < size && a[right(i)] < a[c]) c = right(i); // the right one is smaller
            if (x <= a[c]) break;                // x is not bigger than its smallest child: done
            a[i] = a[c];                         // pull the smaller child up
            i = c;                               // move down
        }
        a[i] = x;                                // drop x into its final place
    }

    public int size() { return size; }           // number of elements
    public String toString() { return Arrays.toString(Arrays.copyOf(a, size)); } // the raw array (NOT sorted)

    public static void main(String[] args) {  // program starts here
        MinHeap h = new MinHeap();               // empty heap
        for (int x : new int[]{5, 3, 8, 1, 9, 2}) h.add(x); // add six numbers
        System.out.println(h);                   // [1, 3, 2, 5, 9, 8]  the array is only "heap-ordered"
        System.out.println(h.peek());            // 1
        StringBuilder sb = new StringBuilder();  // poll everything
        while (h.size() > 0) sb.append(h.poll()).append(' '); // smallest first, every time
        System.out.println(sb.toString().trim()); // 1 2 3 5 8 9
    }
}
```

**Add 1 to the heap [3, 5, 8] step by step** (siftUp):
1. Put 1 in the first free slot: `[3, 5, 8, 1]`. Index 3's parent is index 1 (value 5).
2. 5 > 1, so pull 5 down: `[3, _, 8, 5]`, now at index 1. Its parent is index 0 (value 3).
3. 3 > 1, so pull 3 down: `[_, 3, 8, 5]`, now at index 0, the root. Stop.
4. Drop 1 in: `[1, 3, 8, 5]`.

**Poll from [1, 3, 2, 5, 9, 8]** (siftDown):
1. The answer is the root, 1. Move the **last** element (8) to the root: `[8, 3, 2, 5, 9]`.
2. 8's children are 3 and 2; the smaller is 2. 8 > 2, so pull 2 up: `[2, 3, _, 5, 9]`, now at index 2.
3. Index 2 has no children (2·2+1 = 5 ≥ size 5). Drop 8 in: `[2, 3, 8, 5, 9]`.

Why move the **last** element to the root? Removing the root directly would leave a hole in the middle and break the shape rule. Taking the last slot keeps the tree complete; siftDown then fixes the order.

**Why compare with the smaller child in siftDown?** The smaller child is the only one that can become the parent of the other: it is ≤ its sibling.

The code above "pulls elements down" instead of swapping at every step: one write per level instead of three. The JDK does the same.

**Dry run: min-heap `[1, 3, 5, 7, 9]`: offer 2, then poll**

| Step | Action | Index of the moving item | Compare | Array |
|---|---|---|---|---|
| 1 | add 2 at the end | 5 | | [1, 3, 5, 7, 9, **2**] |
| 2 | sift up | parent (5 − 1) / 2 = 2 holds 5 | 2 < 5 → swap | [1, 3, **2**, 7, 9, 5] |
| 3 | sift up | parent (2 − 1) / 2 = 0 holds 1 | 2 > 1 → stop | |
| 4 | poll: take the root 1, move the last item (5) to the top | 0 | | [**5**, 3, 2, 7, 9] |
| 5 | sift down | children 3 and 2; the smaller is 2 (index 2) | 5 > 2 → swap | [2, 3, **5**, 7, 9] |
| 6 | sift down | index 2 has no children (5, 6 ≥ size) | stop | **[2, 3, 5, 7, 9]** |

## 5. Heapify in O(n), and heapsort
> **In one line:** sift down from the last parent to the root to build a heap in O(n); heapsort then pops n times.
>
> **Picture:** tidying a messy office from the bottom of the chart up: most people are near the bottom, and they hardly move.

```java
import java.util.Arrays;                         // printing

public class Heapify {  // heapify in O(n) and heapsort in O(n log n)
    static void siftDown(int[] a, int i, int n) { // max-heap version: push a[i] down inside a[0..n-1]
        int x = a[i];                            // element moving down
        while (2 * i + 1 < n) {                  // has a left child
            int c = 2 * i + 1;                   // left child
            if (c + 1 < n && a[c + 1] > a[c]) c++; // right child is bigger
            if (x >= a[c]) break;                // heap order holds
            a[i] = a[c];                         // pull the bigger child up
            i = c;                               // go down
        }
        a[i] = x;                                // final place
    }

    static void heapify(int[] a) {               // O(n): fix the parents from the LAST parent up to the root
        for (int i = a.length / 2 - 1; i >= 0; i--) siftDown(a, i, a.length); // leaves are already heaps
    }

    static void heapSort(int[] a) {              // O(n log n), O(1) extra space, NOT stable
        heapify(a);                              // biggest at a[0]
        for (int end = a.length - 1; end > 0; end--) {  // shrink the heap by one each round
            int t = a[0]; a[0] = a[end]; a[end] = t; // move the biggest to the end
            siftDown(a, 0, end);                 // re-heap the rest
        }
    }

    public static void main(String[] args) {  // program starts here
        int[] a = {4, 10, 3, 5, 1, 8};           // random order
        heapify(a);                              // build a max-heap in place
        System.out.println(Arrays.toString(a));  // [10, 5, 8, 4, 1, 3]
        heapSort(a);                             // sort it
        System.out.println(Arrays.toString(a));  // [1, 3, 4, 5, 8, 10]
    }
}
```

**Why heapify is O(n), not O(n log n):** half of the nodes are leaves and need **no** work. A quarter are one level above the leaves and sink at most 1 level. An eighth sink at most 2 levels, and so on:
```
n/4 × 1 + n/8 × 2 + n/16 × 3 + ...  =  n × (1/4 + 2/8 + 3/16 + ...)  =  n × 1  =  O(n)
```
Most nodes are near the bottom, and those are exactly the ones that move a short distance. Adding n elements one by one with siftUp is the other way around: the many nodes near the bottom may climb a long way.

**Measured on the box (JDK 21):** building a heap from **1,000,000 numbers in descending order** (the worst case for a min-heap):
| Method | Comparisons | Per element |
|--------|-------------|-------------|
| `offer` one by one (siftUp) | 17,951,445 | about 18 (≈ log₂ n) |
| heapify (siftDown from the last parent) | 1,999,974 | about 2 |

On **random** data, 2,000,000 `Integer`s took about 40 ms with `new PriorityQueue<>(collection)` (heapify) against about 65 to 70 ms with an `offer` loop. On random input an `offer` usually stops after one or two levels, so the gap is smaller than in the worst case.

## 6. Using `PriorityQueue`
> **In one line:** `PriorityQueue` is a min-heap by default; pass a comparator for a max-heap or a custom order.
>
> **Picture:** a ticket machine that always calls the lowest number, unless you tell it otherwise.

```java
import java.util.ArrayList;                      // to sort a copy
import java.util.Collections;                    // reverseOrder
import java.util.Comparator;                     // custom orders
import java.util.List;                           // List.of
import java.util.PriorityQueue;                  // the binary heap

public class PqDemo {  // PriorityQueue as a min-heap, a max-heap and with a comparator
    record Job(String name, int priority, long createdAt) {} // a small immutable job

    public static void main(String[] args) {  // program starts here
        PriorityQueue<Integer> min = new PriorityQueue<>();  // natural order: smallest first
        PriorityQueue<Integer> max = new PriorityQueue<>(Collections.reverseOrder()); // biggest first
        for (int x : new int[]{5, 3, 8, 1}) { min.offer(x); max.offer(x); } // same numbers in both
        System.out.println(min.peek() + " " + max.peek()); // 1 8
        System.out.println(min);                 // [1, 3, 8, 5]  toString shows the ARRAY, not sorted order
        System.out.println(min.contains(8) + " " + min.remove((Integer) 8) + " " + min); // true true [1, 3, 5]

        PriorityQueue<Job> jobs = new PriorityQueue<>(  // a heap ordered by the comparator below
            Comparator.comparingInt(Job::priority).reversed()   // higher priority first
                      .thenComparingLong(Job::createdAt));      // same priority: older first (FIFO)
        jobs.offer(new Job("email", 1, 100));  // priority 1, created at 100
        jobs.offer(new Job("payment", 5, 300));  // priority 5, created at 300
        jobs.offer(new Job("refund", 5, 200));  // priority 5, created at 200 (older than payment)
        jobs.offer(new Job("report", 3, 50));  // priority 3, created at 50
        StringBuilder sb = new StringBuilder();  // the order jobs come out in
        while (!jobs.isEmpty()) sb.append(jobs.poll().name()).append(' '); // poll = remove the best
        System.out.println(sb.toString().trim()); // refund payment report email

        List<Integer> data = List.of(7, 2, 9, 4);  // an immutable list of four numbers
        PriorityQueue<Integer> built = new PriorityQueue<>(data); // from a collection: heapify, O(n)
        List<Integer> sorted = new ArrayList<>(built); // copying keeps the ARRAY order
        Collections.sort(sorted);                // to see sorted order, sort a copy (or poll repeatedly)
        System.out.println(built.peek() + " " + sorted); // 2 [2, 4, 7, 9]
        try { min.offer(null); } catch (NullPointerException e) { System.out.println("no nulls"); } // no nulls
    }
}
```

- `offer` / `add`: insert, O(log n). `poll`: remove the best, O(log n). `peek`: look at the best, O(1). `poll()` and `peek()` return `null` on an empty queue; `remove()` and `element()` throw `NoSuchElementException`.
- **Max-heap:** `new PriorityQueue<>(Collections.reverseOrder())` or `(a, b) -> Integer.compare(b, a)`. Never `(a, b) -> b - a`: subtraction overflows for big or negative values (weak spot 23).
- **Printing or iterating a `PriorityQueue` is NOT sorted.** It shows the internal array. To get sorted order, `poll` repeatedly or sort a copy.
- **Equal priorities come out in no guaranteed order**: the heap is not stable. Add a tie-breaker (a timestamp or sequence number) when order matters, as the job example does.

## 7. The four classic heap patterns
> **In one line:** top-k with a size-k heap, merge k sorted lists, two-heap median, and scheduling by the earliest end.
>
> **Picture:** four recipes that use the same oven.

```java
import java.util.ArrayList;                      // results
import java.util.Collections;                    // reverseOrder
import java.util.List;                           // result type
import java.util.PriorityQueue;                  // heaps

public class HeapPatterns {  // top-k, merge k sorted, running median
    // TOP-K LARGEST: keep a MIN-heap of size k. Its root is the smallest of the best k = the k-th largest.
    static List<Integer> topK(int[] a, int k) {  // the k largest values, biggest first
        PriorityQueue<Integer> h = new PriorityQueue<>(); // min-heap
        for (int x : a) {  // one pass over the input
            h.offer(x);                          // try the new value
            if (h.size() > k) h.poll();          // too many: throw away the smallest
        }
        List<Integer> res = new ArrayList<>(h);  // the k largest, in heap order
        res.sort(Collections.reverseOrder());    // biggest first for printing
        return res;  // the k largest
    }

    // MERGE K SORTED ARRAYS: the heap holds one "front" element per array.
    static List<Integer> mergeK(int[][] lists) {  // merge k sorted arrays into one sorted list
        PriorityQueue<int[]> h = new PriorityQueue<>((p, q) -> Integer.compare(p[0], q[0])); // {value, list, index}
        for (int i = 0; i < lists.length; i++)  // one entry per list
            if (lists[i].length > 0) h.offer(new int[]{lists[i][0], i, 0}); // the first element of each list
        List<Integer> out = new ArrayList<>();   // merged result
        while (!h.isEmpty()) {  // until every list is used up
            int[] top = h.poll();                // the smallest front
            out.add(top[0]);                     // it is the next value overall
            int li = top[1], next = top[2] + 1;  // which list, which position next
            if (next < lists[li].length) h.offer(new int[]{lists[li][next], li, next}); // refill from the same list
        }
        return out;  // the merged list
    }

    // RUNNING MEDIAN: lower half in a max-heap, upper half in a min-heap, sizes differ by at most 1.
    static PriorityQueue<Integer> low = new PriorityQueue<>(Collections.reverseOrder()); // smaller half, biggest on top
    static PriorityQueue<Integer> high = new PriorityQueue<>();                          // bigger half, smallest on top

    static void addNum(int x) {  // O(log n) per number
        low.offer(x);                            // 1. always go into the lower half first
        high.offer(low.poll());                  // 2. move the biggest of the lower half up (keeps low <= high)
        if (high.size() > low.size()) low.offer(high.poll()); // 3. rebalance: low may have one extra
    }

    static double median() {  // O(1)
        return low.size() > high.size() ? low.peek() : (low.peek() + (long) high.peek()) / 2.0; // odd: top of low
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(topK(new int[]{3, 1, 5, 12, 2, 11}, 3)); // [12, 11, 5]
        System.out.println(mergeK(new int[][]{{1, 4, 7}, {2, 5}, {0, 8, 9}, {}})); // [0, 1, 2, 4, 5, 7, 8, 9]
        StringBuilder sb = new StringBuilder();  // medians after each number
        for (int x : new int[]{5, 15, 1, 3}) { addNum(x); sb.append(median()).append(' '); }  // print the median after each number
        System.out.println(sb.toString().trim()); // 5.0 10.0 5.0 4.0
    }
}
```

**Top-K largest with a MIN-heap of size k** (it sounds backwards, but it's right): the heap holds the best k seen so far, and its root is the **weakest** of them, the one to kick out when something better arrives. At the end, the root **is** the k-th largest. Time O(n log k), space O(k). For a log with 100 million lines and k = 10, the heap never holds more than 11 items.
- K-th largest: the same heap; answer `h.peek()`.
- Top-K **smallest**: a **max**-heap of size k.
- Alternatives: sort everything (O(n log n), O(n) memory) or quickselect (O(n) average, needs all data in memory, Day 19).

**Merge K sorted lists:** the heap holds one front element per list (k items). Poll the smallest, output it, and push the next element from **the same list**. Time O(N log k) for N total elements, space O(k). This is how you merge sorted log files from 50 servers, and how external sorting (sorting data bigger than RAM) merges its sorted chunks.

**Running median with two heaps:** keep the smaller half in a **max-heap** (`low`) and the bigger half in a **min-heap** (`high`), with `low` allowed one extra element. The median is `low.peek()` (odd count) or the average of both tops (even count). Each `addNum` is O(log n), each `median()` O(1). Notice the `(long)` cast: adding two big `int`s can overflow before the division.

**Lazy deletion:** `PriorityQueue.remove(x)` is O(n) (it must **search** the array first). When you need to cancel many elements, keep a "cancelled" `HashSet` and skip those elements when they reach the top. Each skip costs one O(log n) `poll`.

## 8. How it works inside: `java.util.PriorityQueue`
> **In one line:** `PriorityQueue` is a resizable array with `siftUp` and `siftDown`, exactly like the hand-made one.
>
> **Picture:** looking inside the ticket machine: just an array and two shuffling rules.

Simplified from the JDK 21 source:
```java
transient Object[] queue;              // the heap array; queue[0] is the best element
int size;                              // used slots
private final Comparator<? super E> comparator; // null = natural order (compareTo)
transient int modCount;                // for fail-fast iterators

public boolean offer(E e) {  // O(log n)
    if (e == null) throw new NullPointerException(); // nulls can't be compared
    modCount++;  // the queue changed: iterators must notice
    int i = size;  // the first free slot
    if (i >= queue.length) grow(i + 1);              // make room
    siftUp(i, e);                                    // put e at slot i and bubble it up
    size = i + 1;  // one more element
    return true;  // always true for an unbounded queue
}

public E poll() {  // O(log n); null when empty
    final Object[] es = queue;  // the heap array
    final E result = (E) es[0];                      // the best element (null if empty)
    if (result != null) {  // the queue was not empty
        modCount++;  // the queue changed
        final int n = --size;  // one fewer element; n is the last slot
        final E x = (E) es[n];                       // the last element
        es[n] = null;                                // clear the slot so the GC can free it
        if (n > 0) siftDown(0, x);                   // put x at the root and sink it
    }
    return result;  // the old root (or null)
}

private static <T> void siftUpComparable(int k, T x, Object[] es) {  // natural-order siftUp
    Comparable<? super T> key = (Comparable<? super T>) x;  // elements must be Comparable
    while (k > 0) {  // until x reaches the root
        int parent = (k - 1) >>> 1;                  // (k - 1) / 2 using an unsigned shift
        Object e = es[parent];  // the parent element
        if (key.compareTo((T) e) >= 0) break;        // parent is not bigger: stop
        es[k] = e;                                   // pull the parent down
        k = parent;  // move up one level
    }
    es[k] = key;  // drop x into its final place
}

private static <T> void siftDownComparable(int k, T x, Object[] es, int n) {  // natural-order siftDown
    Comparable<? super T> key = (Comparable<? super T>) x;  // elements must be Comparable
    int half = n >>> 1;                              // nodes at index >= half are leaves
    while (k < half) {  // while k still has a child
        int child = (k << 1) + 1;                    // left child: 2k + 1
        Object c = es[child];  // the left child element
        int right = child + 1;  // the right child's index
        if (right < n && ((Comparable<? super T>) c).compareTo((T) es[right]) > 0)  // compare the two children
            c = es[child = right];                   // the right child is smaller
        if (key.compareTo((T) c) <= 0) break;        // heap order holds
        es[k] = c;                                   // pull the smaller child up
        k = child;  // move down one level
    }
    es[k] = key;  // drop x into its final place
}

private void heapify() {                             // used by new PriorityQueue<>(collection)
    final Object[] es = queue;  // the heap array
    int n = size, i = (n >>> 1) - 1;                 // the last parent
    for (; i >= 0; i--) siftDown(i, (E) es[i]);      // O(n) in total
}
```
- **Capacity:** the default initial capacity is **11**. `grow` roughly **doubles** while the array is small (under 64 slots: `+ old + 2`) and then grows by **50%**. Each grow copies the array (O(n)), but growing is rare, so `offer` is amortized O(log n). If you know the size, pass it: `new PriorityQueue<>(expectedSize, comparator)`.
- **`k >>> 1` and `k << 1`:** shifts are the same as `/ 2` and `* 2` for non-negative ints (Day 3).
- **`new PriorityQueue<>(collection)`** copies the elements into the array and calls `heapify()`: **O(n)**. But `pq.addAll(collection)` just calls `offer` once per element: O(n log n) worst case.
- **`remove(Object o)`** does `indexOf(o)` (a **linear scan** with `equals`, O(n)), then `removeAt(i)`: moves the last element into slot i and sifts it down, or up if it turned out smaller than its new parent. **`contains`** is also a linear scan: O(n).
- **Iterator / `toString`:** walk the array from index 0 to size − 1. That is heap order, not sorted order. The iterator is fail-fast (`modCount`).
- **Not thread-safe.** Use `PriorityBlockingQueue` for producer/consumer threads; `DelayQueue` and `ScheduledThreadPoolExecutor` are heaps ordered by time.
- **Memory:** one array slot (4 bytes with compressed references) per element, plus the element objects. No node objects, unlike `TreeMap` (about 40 bytes per entry).
- **Changing an element's priority while it is inside the heap breaks the heap.** The heap only re-checks positions on `offer`/`poll`/`remove`. Remove it, change it, and re-add it (or use lazy deletion).

## 9. Heap vs sorted array vs BST
> **In one line:** heap: fast min and insert; sorted array: fast search but slow insert; BST: everything in O(log n), plus order.
>
> **Picture:** an emergency room, an alphabetical register, and a filing cabinet with dividers.

| Operation | Binary heap | Sorted array | Balanced BST (`TreeMap`) |
|-----------|-------------|--------------|--------------------------|
| find min (or max) | **O(1)** (only one of them) | O(1) both | O(log n) both |
| insert | O(log n) | O(n) (shifting) | O(log n) |
| remove min | O(log n) | O(1) from the end of a descending array, O(n) otherwise | O(log n) |
| search / remove any element | O(n) | O(log n) search, O(n) remove | O(log n) |
| build from n items | **O(n)** | O(n log n) | O(n log n) |
| sorted iteration | O(n log n) (poll all) | O(n) | O(n) |
| memory | compact array | compact array | about 40 bytes per entry |

Use a heap when you only ever need **the best** element. Use a `TreeMap` when you also need the worst, a floor/ceiling, or to find and remove arbitrary keys quickly.

## 10. Complexity summary
> **In one line:** how much time and memory each heaps operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time | Space |
|-----------|------|-------|
| `offer` / `add` | O(log n) (amortized, counting growth) | O(1) extra |
| `poll` / `remove()` | O(log n) | O(1) |
| `peek` / `element` | O(1) | O(1) |
| `remove(Object)`, `contains` | O(n) | O(1) |
| `new PriorityQueue<>(collection)` | O(n) (heapify) | O(n) |
| `addAll(collection)` | O(m log(n + m)) | O(m) |
| heapsort | O(n log n) | O(1) |
| top-K of n items | O(n log k) | O(k) |
| merge k sorted lists, N items total | O(N log k) | O(k) |
| running median, per number | O(log n) add, O(1) median | O(n) |

## 11. Common mistakes
> **In one line:** the bugs people really make with heaps, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Thinking a `PriorityQueue` is sorted.** `System.out.println(pq)` and for-each show the internal array. Only `poll` gives sorted order.
2. **Max-heap with `(a, b) -> b - a`.** Overflows for large or negative values. Use `Collections.reverseOrder()` or `Integer.compare(b, a)`.
3. **Top-K largest with a max-heap of all n elements.** It works, but costs O(n) memory and O(n log n) time. Use a **min**-heap of size k.
4. **Calling `remove(x)` or `contains(x)` in a loop.** Each one is O(n). Use lazy deletion or a `TreeMap`/`TreeSet` if you must remove arbitrary elements.
5. **Changing an object's priority field while it sits in the heap.** The heap is now silently wrong. Remove, update, re-insert.
6. **Expecting FIFO for equal priorities.** A heap isn't stable. Add a sequence number as a tie-breaker.
7. **Wrong index formulas.** With 0-based arrays: children `2i + 1`, `2i + 2`, parent `(i − 1) / 2`. The 1-based version (children `2i`, `2i + 1`, parent `i / 2`) is common in books; don't mix them.
8. **siftDown comparing with the left child only.** You must pick the **smaller** child (min-heap), or the bigger sibling ends up as a parent of the smaller one.
9. **`int` overflow in the median average.** `(a + b) / 2.0` with two big `int`s overflows before the division. Cast to `long` first.
10. **`pq.peek()` / `poll()` on an empty queue returns `null`**, and unboxing that `null` into an `int` throws `NullPointerException`.

### Every-corner checklist (run through it before you say "done")
- **The empty heap:** `peek`/`poll` return `null` and `remove`/`element` throw. Then `int x = pq.poll();` throws an NPE.
- **k edge cases:** top-k with k = 0 returns nothing, and k ≥ n returns everything. Don't let a size-k heap with k = 0 do `pq.peek()` comparisons on an empty queue.
- **Duplicates and ties:** heaps happily hold duplicates, but equal priorities come out in no guaranteed order. Add a tie-breaker (an insertion counter, or the value itself) when the output order is specified.
- **Negative numbers:** a max-heap made with `-x` breaks for `Integer.MIN_VALUE` (−MIN_VALUE is still MIN_VALUE). Use `Collections.reverseOrder()`.
- **Non-comparable elements:** `new PriorityQueue<>()` of a class without `Comparable` throws `ClassCastException` on the **first** `add`. Give it a comparator.
- **Two-heap median:** keep the sizes balanced (the left side may hold one more). With an even count, average in `long` or `double`: `((long) a + b) / 2.0`.
- **Lazy deletion:** to "remove" arbitrary items, record them in a map and skip them when they reach the top. Remember to clean the top before every `peek`.
- **Heapify cost:** `new PriorityQueue<>(collection)` builds in O(n), while n separate `offer` calls cost O(n log n).
- **Stability:** heapsort is not stable.

### More corners (checked in the runnable sections below)
- **A failed add does not exist:** `offer` on an unbounded `PriorityQueue` always returns `true`; the failures are `null` (NPE) and non-`Comparable` elements without a comparator (`ClassCastException` on the very first add, 13c).
- **A poll can sink the moved value more than one level** (13b, trace 2: 9 sinks twice), but never more than log₂ n levels.
- **Heapify skips the leaves:** only indexes `n/2 − 1` down to 0 are sifted (13b, trace 3).
- **Top-k memory is k + 1,** not k: offer first, then poll when the size passes k (13b, trace 5). Checking `x > peek()` before offering keeps it at k.
- **`remove(Object)` returns `false`** when the element is missing; it does not throw (13c).

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about heaps, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a binary heap?** A complete binary tree in which every parent is ≤ (min-heap) or ≥ (max-heap) its children, stored in an array.
2. **Why store it in an array?** The complete shape has no gaps, so the index formulas `2i + 1`, `2i + 2`, `(i − 1) / 2` replace pointers: less memory and better cache behaviour.
3. **Cost of insert, delete-min and peek?** O(log n), O(log n), O(1).
4. **Why is building a heap O(n)?** Heapify sifts down from the last parent; most nodes are near the bottom and move only a few levels: the sum n/4·1 + n/8·2 + ... is O(n).
5. **How does `PriorityQueue` decide order?** Natural order (`compareTo`) or the `Comparator` given to the constructor. `null` elements are not allowed.
6. **Is iteration over a `PriorityQueue` sorted?** No, it walks the internal array (heap order).
7. **Find the k largest elements of a stream.** Min-heap of size k; push each element, pop when the size exceeds k. O(n log k) time, O(k) space.
8. **Merge k sorted lists.** Heap of the k current heads; poll the smallest, push its successor. O(N log k).
9. **Median of a stream.** Two heaps: a max-heap for the lower half and a min-heap for the upper half, balanced to within one element. O(log n) per insert, O(1) per median.
10. **Heap vs BST?** A heap only gives fast access to one end; a BST gives sorted order, both ends, floor/ceiling and O(log n) search for any key. A heap builds in O(n) and uses less memory.
11. **Is heapsort stable? Why use it?** Not stable. O(n log n) worst case with O(1) extra memory; in practice slower than quicksort/merge sort because of poor cache locality.
12. **What is `remove(Object)`'s cost in `PriorityQueue`?** O(n) to find the element, then O(log n) to fix the heap.
13. **How do you make a thread-safe priority queue?** `PriorityBlockingQueue` (or `DelayQueue` for time-based release).

14. **Where is the second-smallest element in a min-heap?** At index 1 or 2: it must be a child of the root, because everything else has a smaller ancestor besides the root. O(1) to find.
15. **Where can the largest element of a min-heap be?** In any leaf, the last ⌈n/2⌉ slots. Finding it takes O(n).
16. **Why does `poll` move the *last* element to the root instead of promoting a child?** Taking the last slot keeps the tree complete (no gaps in the array); then one sift-down restores the order in O(log n).
17. **Can you decrease a key inside `PriorityQueue`?** Not directly: `remove(x)` (O(n)), change it, and `offer` it again; or offer the new version and skip stale ones when they reach the top (lazy deletion, the usual trick in Dijkstra, Day 27).

## 13. Scenario-based questions
> **In one line:** real work situations where heaps decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **An ops dashboard needs "the 10 slowest requests today" from a 50 GB access log that can't fit in memory.**
   Stream the log line by line (`BufferedReader`, Day 4) and keep a **min-heap of size 10** keyed on latency: if a request is slower than the heap's root, poll the root and offer the request. Memory O(10), time O(n log 10), effectively one pass over the file.
2. **50 servers each produce a log file already sorted by timestamp. Build one merged timeline.**
   K-way merge: a heap holding the current line of each file (keyed on timestamp, with the file index as a tie-breaker). Poll, write the line, read the next line from that same file. O(N log 50) time, only 50 lines in memory. This is the merge step of external sorting.
3. **A job scheduler must always run the highest-priority job, and among equal priorities, the oldest one. Testers report that equal-priority jobs run in random order.**
   `PriorityQueue` isn't stable. Use `Comparator.comparingInt(Job::priority).reversed().thenComparingLong(Job::createdAt)` (or a global sequence number).
4. **A latency monitor must show the median response time of the last hour, updated after every request.**
   For "since start", two heaps give O(log n) per request. For a **sliding** hour, old requests must leave: use two heaps with **lazy deletion** (a map of "to be removed" counts, cleaned when they reach a top), or two `TreeMap<latency, count>` multisets, O(log n) per change.
5. **A teammate cancels scheduled reminders with `pq.remove(reminder)`, and with 1 million queued reminders, cancellations became slow.**
   `remove(Object)` is a linear scan. Mark the reminder as cancelled (a `cancelled` flag or a `HashSet` of ids) and skip it when it reaches the top. `ScheduledThreadPoolExecutor` actually does something smarter: each task remembers its own heap index, so removal is O(log n).
6. **Ride-sharing: for a customer, find the 5 nearest drivers out of 20,000.**
   Max-heap of size 5 on distance: if a driver is nearer than the heap's root (the farthest of the 5), replace it. O(n log 5). For repeated queries over a whole city, a spatial index (geohash or quadtree) avoids scanning every driver.
7. **A notification service must send each of 5 million future reminders at its scheduled time, and new reminders keep arriving.**
   A min-heap keyed by send time (`PriorityQueue`, or `DelayQueue` for a ready-made blocking version): the worker peeks the root, waits until its time, then polls. O(log n) per insert and per send. With coarse time precision and huge volumes, a **timing wheel** (one bucket per second) gives O(1) inserts; Kafka and Netty use this for timeouts.
8. **A batch job builds a `PriorityQueue` from 10 million existing items with `offer` in a loop. Can it be faster?**
   Yes: `new PriorityQueue<>(collection)` heapifies in O(n) by sifting down from the middle, versus O(n log n) for n separate offers. If you only need the top k once, a size-k heap (O(n log k)) or quickselect (average O(n), Day 19) is cheaper still.

9. **A game server keeps a `PriorityQueue<Player>` ordered by score and updates `player.score` when they win. The leaderboard soon shows the wrong leader. Why?**
   The heap only places an element when it is offered. Changing the score afterwards leaves it in the wrong slot. Remove the player, change the score, offer again; or keep a `TreeMap`/`TreeSet` with (score, id) and do the same remove-change-add.
10. **A hospital triage system must call the most urgent patient first, and among equal urgency the one who arrived first. Which comparator?**
   `Comparator.comparingInt(Patient::urgency).reversed().thenComparingLong(Patient::arrivalSeq)`, with `arrivalSeq` from a counter. Without the tie-breaker, equal-urgency patients come out in no fixed order (13c shows the same chain with jobs).
11. **A dashboard prints a `PriorityQueue` of alerts to show them "in order", and support says the order looks random. Fix?**
   Printing walks the internal array, which is only heap-ordered. Copy into a list and sort it (or poll a copy) before showing it (13c compares `toString` and polling).
12. **A teammate makes a max-heap of temperature readings with `(a, b) -> b - a`. Readings can be very large negative sentinel values like `Integer.MIN_VALUE`. What breaks?**
   The subtraction overflows and puts the sentinel on top (13c). Use `Collections.reverseOrder()` or `(a, b) -> Integer.compare(b, a)`.

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** seven small traces that print every swap of add, poll, heapify and heapsort, and every step of top-k, median and merge.
>
> **Picture:** watching people in a line swap places until the shortest one stands at the front.

The program prints every swap the heap makes, then runs the three classic patterns from section 7 one step at a time.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Six adds to a min-heap | a new value climbs only while its parent is bigger |
| 2 | Three polls | the last value jumps to the root and sinks below its smaller child |
| 3 | Heapify into a max-heap | only indexes 2, 1, 0 (the parents) are sifted, from the last parent up |
| 4 | Heapsort | each round moves the current biggest to the sorted tail |
| 5 | Top 3 with a min-heap of size 3 | the root is always the weakest of the best three |
| 6 | Running median | `low` holds the smaller half and may have one extra |
| 7 | Merge three sorted lists | the heap never holds more than one value per list |

```java
import java.util.*;                                            // Arrays, PriorityQueue, Collections

public class Day24Trace {                                      // prints heap operations step by step
    static int[] a = new int[16]; static int n = 0;            // a min-heap of ints
    static String show() { return Arrays.toString(Arrays.copyOf(a, n)); } // the used part
    static void add(int x) {                                   // siftUp, printing each move
        int i = n++; a[i] = x; StringBuilder moves = new StringBuilder(); // put at the end
        while (i > 0 && a[(i - 1) / 2] > a[i]) { int p = (i - 1) / 2; moves.append(" swap with parent ").append(a[p]).append(";"); int t = a[p]; a[p] = a[i]; a[i] = t; i = p; } // climb
        System.out.println("  add " + x + ":" + (moves.length() == 0 ? " stays" : moves) + " -> " + show()); // result
    }
    static int poll() {                                        // siftDown, printing each move
        int min = a[0]; a[0] = a[--n]; int i = 0; StringBuilder moves = new StringBuilder(" last " + a[0] + " to the root;"); // move the last to the top
        while (2 * i + 1 < n) { int c = 2 * i + 1; if (c + 1 < n && a[c + 1] < a[c]) c++; if (a[i] <= a[c]) break; moves.append(" swap with smaller child ").append(a[c]).append(";"); int t = a[c]; a[c] = a[i]; a[i] = t; i = c; } // sink
        System.out.println("  poll " + min + ":" + moves + " -> " + show()); return min; // result
    }
    static void siftDownMax(int[] b, int i, int len) { int x = b[i]; while (2 * i + 1 < len) { int c = 2 * i + 1; if (c + 1 < len && b[c + 1] > b[c]) c++; if (x >= b[c]) break; b[i] = b[c]; i = c; } b[i] = x; } // max-heap siftDown
    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: add 5 3 8 1 9 2 to a min-heap"); // header
        for (int x : new int[]{5, 3, 8, 1, 9, 2}) add(x);      // six adds
        System.out.println("Trace 2: poll three times");       // header
        for (int k = 0; k < 3; k++) poll();                    // three polls
        System.out.println("Trace 3: heapify [4, 10, 3, 5, 1, 8] into a max-heap"); // header
        int[] b = {4, 10, 3, 5, 1, 8};                         // the section 5 array
        for (int i = b.length / 2 - 1; i >= 0; i--) { int v = b[i]; siftDownMax(b, i, b.length); System.out.println("  sift down index " + i + " (value " + v + ") -> " + Arrays.toString(b)); } // last parent to root
        System.out.println("Trace 4: heapsort from that max-heap"); // header
        for (int end = b.length - 1; end > 0; end--) { int t = b[0]; b[0] = b[end]; b[end] = t; siftDownMax(b, 0, end); System.out.println("  move " + t + " to index " + end + " -> heap " + Arrays.toString(Arrays.copyOf(b, end)) + " sorted tail " + Arrays.toString(Arrays.copyOfRange(b, end, b.length))); } // one max per round
        System.out.println("Trace 5: top 3 of 3 1 5 12 2 11 with a min-heap of size 3"); // header
        PriorityQueue<Integer> h = new PriorityQueue<>();      // min-heap
        for (int x : new int[]{3, 1, 5, 12, 2, 11}) { h.offer(x); Integer out = h.size() > 3 ? h.poll() : null; List<Integer> s = new ArrayList<>(h); Collections.sort(s); System.out.println("  offer " + x + (out == null ? "" : ", too many: poll " + out) + " -> heap holds " + s + ", root " + h.peek()); } // keep the best 3
        System.out.println("Trace 6: running median of 5 15 1 3"); // header
        PriorityQueue<Integer> low = new PriorityQueue<>(Collections.reverseOrder()), high = new PriorityQueue<>(); // two halves
        for (int x : new int[]{5, 15, 1, 3}) { low.offer(x); high.offer(low.poll()); if (high.size() > low.size()) low.offer(high.poll()); double med = low.size() > high.size() ? low.peek() : (low.peek() + (long) high.peek()) / 2.0; List<Integer> l = new ArrayList<>(low), r = new ArrayList<>(high); Collections.sort(l); Collections.sort(r); System.out.println("  add " + x + ": low " + l + " high " + r + " median " + med); } // the section 7 steps
        System.out.println("Trace 7: merge {1,4,7} {2,5} {0,8,9}"); // header
        int[][] lists = {{1, 4, 7}, {2, 5}, {0, 8, 9}}; PriorityQueue<int[]> m = new PriorityQueue<>((p, q) -> Integer.compare(p[0], q[0])); // {value, list, index}
        for (int i = 0; i < lists.length; i++) m.offer(new int[]{lists[i][0], i, 0}); // the three fronts
        while (!m.isEmpty()) { int[] t = m.poll(); int nx = t[2] + 1; String refill = nx < lists[t[1]].length ? "refill " + lists[t[1]][nx] + " from list " + t[1] : "list " + t[1] + " is empty"; if (nx < lists[t[1]].length) m.offer(new int[]{lists[t[1]][nx], t[1], nx}); System.out.println("  output " + t[0] + ", " + refill + ", heap size " + m.size()); } // one output per round
    }
}
```
```text
Trace 1: add 5 3 8 1 9 2 to a min-heap
  add 5: stays -> [5]
  add 3: swap with parent 5; -> [3, 5]
  add 8: stays -> [3, 5, 8]
  add 1: swap with parent 5; swap with parent 3; -> [1, 3, 8, 5]
  add 9: stays -> [1, 3, 8, 5, 9]
  add 2: swap with parent 8; -> [1, 3, 2, 5, 9, 8]
Trace 2: poll three times
  poll 1: last 8 to the root; swap with smaller child 2; -> [2, 3, 8, 5, 9]
  poll 2: last 9 to the root; swap with smaller child 3; swap with smaller child 5; -> [3, 5, 8, 9]
  poll 3: last 9 to the root; swap with smaller child 5; -> [5, 9, 8]
Trace 3: heapify [4, 10, 3, 5, 1, 8] into a max-heap
  sift down index 2 (value 3) -> [4, 10, 8, 5, 1, 3]
  sift down index 1 (value 10) -> [4, 10, 8, 5, 1, 3]
  sift down index 0 (value 4) -> [10, 5, 8, 4, 1, 3]
Trace 4: heapsort from that max-heap
  move 10 to index 5 -> heap [8, 5, 3, 4, 1] sorted tail [10]
  move 8 to index 4 -> heap [5, 4, 3, 1] sorted tail [8, 10]
  move 5 to index 3 -> heap [4, 1, 3] sorted tail [5, 8, 10]
  move 4 to index 2 -> heap [3, 1] sorted tail [4, 5, 8, 10]
  move 3 to index 1 -> heap [1] sorted tail [3, 4, 5, 8, 10]
Trace 5: top 3 of 3 1 5 12 2 11 with a min-heap of size 3
  offer 3 -> heap holds [3], root 3
  offer 1 -> heap holds [1, 3], root 1
  offer 5 -> heap holds [1, 3, 5], root 1
  offer 12, too many: poll 1 -> heap holds [3, 5, 12], root 3
  offer 2, too many: poll 2 -> heap holds [3, 5, 12], root 3
  offer 11, too many: poll 3 -> heap holds [5, 11, 12], root 5
Trace 6: running median of 5 15 1 3
  add 5: low [5] high [] median 5.0
  add 15: low [5] high [15] median 10.0
  add 1: low [1, 5] high [15] median 5.0
  add 3: low [1, 3] high [5, 15] median 4.0
Trace 7: merge {1,4,7} {2,5} {0,8,9}
  output 0, refill 8 from list 2, heap size 3
  output 1, refill 4 from list 0, heap size 3
  output 2, refill 5 from list 1, heap size 3
  output 4, refill 7 from list 0, heap size 3
  output 5, list 1 is empty, heap size 2
  output 7, list 0 is empty, heap size 1
  output 8, refill 9 from list 2, heap size 1
  output 9, list 2 is empty, heap size 0
```
**What to notice:**
- Trace 1: adding 1 climbs two levels to the root; adding 9 does not move at all. Each add is at most log₂ n swaps.
- Trace 2: the array after each poll is heap-ordered, not sorted, but the polled values (1, 2, 3) come out in order.
- Trace 3: the result `[10, 5, 8, 4, 1, 3]` matches the program in section 5; leaves (indexes 3, 4, 5) were never touched.
- Trace 5: once the heap holds 3 values, each new value is offered and the smallest of the 4 is polled. 2 is polled straight away because it is weaker than all three kept values. Memory stays at k + 1 items however long the input is.
- Trace 6: after 4 numbers both halves hold 2, so the median is the average of the two tops, (3 + 5) / 2 = 4.0.
- Trace 7: the heap size goes down only when a list runs out.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** PriorityQueue rebuilt in a few lines, checked against the real class, plus every trap from this note.
>
> **Picture:** opening the ticket machine to see the array and the two shuffling rules inside.

`MiniPQ` below copies `PriorityQueue`'s design (an `Object[]` of capacity 11, a comparator, `siftUp` and `siftDown`) and is checked against the real class on 20,000 random operations. Then each trap from this note is run.

| Method | What it does inside | Time | Extra space |
|---|---|---|---|
| `offer(x)` / `add(x)` | reject `null`, grow if full, put x in the first free slot, sift up | O(log n) | O(1) (amortized grow) |
| `poll()` | take the root, move the last element to the root, sift down; `null` if empty | O(log n) | O(1) |
| `peek()` | read slot 0; `null` if empty | O(1) | O(1) |
| `remove()` / `element()` | like `poll` / `peek` but throw `NoSuchElementException` when empty | O(log n) / O(1) | O(1) |
| `contains(x)` / `remove(x)` | scan the array with `equals`; `remove` then fixes the hole | O(n) | O(1) |
| `new PriorityQueue<>(collection)` | copy the array, heapify from the last parent | O(n) | O(n) |
| `toString()` / iterator | walk the array in index order (heap order, not sorted) | O(n) | O(n) for the text |
| `Collections.reverseOrder()` | a comparator returning `b.compareTo(a)` | O(1) per compare | O(1) |
| `Comparator.comparingInt(f).reversed().thenComparingLong(g)` | compare by f (reversed), then by g on ties | O(1) per compare | O(1) |

```java
import java.util.*;                                            // PriorityQueue, Comparator, Collections, Random

public class Day24Builtins {                                   // a simple PriorityQueue next to the real one
    static class MiniPQ<E> {                                   // the JDK's design in a few lines
        Object[] q = new Object[11]; int size; final Comparator<? super E> cmp; // default capacity 11, like the JDK
        MiniPQ(Comparator<? super E> c) { cmp = c; }           // the order to use
        @SuppressWarnings("unchecked") E at(int i) { return (E) q[i]; } // typed read
        boolean offer(E e) { if (e == null) throw new NullPointerException(); if (size == q.length) q = Arrays.copyOf(q, size * 2); int k = size++; while (k > 0) { int p = (k - 1) >>> 1; if (cmp.compare(e, at(p)) >= 0) break; q[k] = q[p]; k = p; } q[k] = e; return true; } // siftUp
        E peek() { return size == 0 ? null : at(0); }          // O(1)
        E poll() { if (size == 0) return null; E r = at(0); E x = at(--size); q[size] = null; int k = 0, half = size >>> 1; while (k < half) { int c = 2 * k + 1; if (c + 1 < size && cmp.compare(at(c + 1), at(c)) < 0) c++; if (cmp.compare(x, at(c)) <= 0) break; q[k] = q[c]; k = c; } if (size > 0) q[k] = x; return r; } // siftDown
        boolean contains(E e) { for (int i = 0; i < size; i++) if (q[i].equals(e)) return true; return false; } // linear scan, O(n)
    }
    record Job(String name, int priority, long createdAt) {}   // for the comparator chain
    public static void main(String[] args) {                   // compares MiniPQ with PriorityQueue
        Random r = new Random(24); MiniPQ<Integer> mine = new MiniPQ<>(Comparator.naturalOrder()); PriorityQueue<Integer> jdk = new PriorityQueue<>(); int ops = 0, same = 0; // two heaps
        for (int t = 0; t < 20000; t++) {                      // random operations
            int op = r.nextInt(4); Object x = null, y = null; int v = r.nextInt(1000) - 500; // pick one
            if (op <= 1) { mine.offer(v); jdk.offer(v); } else if (op == 2) { x = mine.poll(); y = jdk.poll(); } else { x = mine.contains(v); y = jdk.contains(v); } // same call on both
            ops++; if (Objects.equals(x, y) && Objects.equals(mine.peek(), jdk.peek())) same++; // compare results and tops
        }
        System.out.println("MiniPQ vs PriorityQueue on 20000 random offer/poll/contains: " + same + "/" + ops + " same"); // all
        MiniPQ<Integer> mx = new MiniPQ<>(Collections.reverseOrder()); PriorityQueue<Integer> jmx = new PriorityQueue<>(Collections.reverseOrder()); for (int v : new int[]{5, 3, 8, 1}) { mx.offer(v); jmx.offer(v); } // max-heaps
        System.out.println("max-heap with reverseOrder: mine peek " + mx.peek() + ", jdk peek " + jmx.peek()); // 8 8
        PriorityQueue<Integer> p = new PriorityQueue<>(List.of(5, 3, 8, 1)); List<Integer> polled = new ArrayList<>(); String asPrinted = p.toString(); while (!p.isEmpty()) polled.add(p.poll()); // print vs poll
        System.out.println("toString shows the array " + asPrinted + ", polling gives " + polled); // not sorted vs sorted
        PriorityQueue<Integer> e = new PriorityQueue<>(); System.out.println("empty: poll " + e.poll() + ", peek " + e.peek()); // null
        try { e.remove(); } catch (NoSuchElementException ex) { System.out.println("empty remove(): NoSuchElementException"); } // throws
        try { int bad = e.poll(); System.out.println(bad); } catch (NullPointerException ex) { System.out.println("int x = empty.poll(): NullPointerException on unboxing"); } // trap
        PriorityQueue<Integer> sub = new PriorityQueue<>((a, b) -> b - a); sub.offer(Integer.MIN_VALUE); sub.offer(1); // max-heap by subtraction
        System.out.println("max-heap by (a, b) -> b - a with MIN_VALUE and 1: peek " + sub.peek() + " (wrong: 1 is bigger)"); // overflow
        System.out.println("-Integer.MIN_VALUE == Integer.MIN_VALUE: " + (-Integer.MIN_VALUE == Integer.MIN_VALUE) + " (so the \"store -x\" trick breaks)"); // another trap
        try { PriorityQueue<Object> o = new PriorityQueue<>(); o.add(new Object()); o.add(new Object()); System.out.println("added"); } catch (ClassCastException ex) { System.out.println("PriorityQueue of non-Comparable objects: ClassCastException on add"); } // needs a comparator
        PriorityQueue<Job> jobs = new PriorityQueue<>(Comparator.comparingInt(Job::priority).reversed().thenComparingLong(Job::createdAt)); // section 6's order
        jobs.add(new Job("email", 1, 100)); jobs.add(new Job("payment", 5, 300)); jobs.add(new Job("refund", 5, 200)); jobs.add(new Job("report", 3, 50)); // four jobs
        StringBuilder sb = new StringBuilder(); while (!jobs.isEmpty()) sb.append(jobs.poll().name()).append(' '); System.out.println("comparingInt(priority).reversed().thenComparingLong(createdAt): " + sb.toString().trim()); // refund first
        PriorityQueue<Integer> rm = new PriorityQueue<>(List.of(1, 3, 2, 5, 9, 8)); System.out.println("remove((Integer) 3) " + rm.remove((Integer) 3) + " -> " + rm + ", remove(42) " + rm.remove((Integer) 42)); // linear search, then fix
    }
}
```
```text
MiniPQ vs PriorityQueue on 20000 random offer/poll/contains: 20000/20000 same
max-heap with reverseOrder: mine peek 8, jdk peek 8
toString shows the array [1, 3, 8, 5], polling gives [1, 3, 5, 8]
empty: poll null, peek null
empty remove(): NoSuchElementException
int x = empty.poll(): NullPointerException on unboxing
max-heap by (a, b) -> b - a with MIN_VALUE and 1: peek -2147483648 (wrong: 1 is bigger)
-Integer.MIN_VALUE == Integer.MIN_VALUE: true (so the "store -x" trick breaks)
PriorityQueue of non-Comparable objects: ClassCastException on add
comparingInt(priority).reversed().thenComparingLong(createdAt): refund payment report email
remove((Integer) 3) true -> [1, 5, 2, 8, 9], remove(42) false
```
**What to notice:**
- `toString` printed the heap array, while polling gave sorted order.
- The subtraction comparator put `Integer.MIN_VALUE` on top of a max-heap: `1 − MIN_VALUE` overflows to a negative number. `Collections.reverseOrder()` has no such problem.
- `-Integer.MIN_VALUE` is still `Integer.MIN_VALUE`, which is why "store −x in a min-heap" is not a safe max-heap.
- A `PriorityQueue` of objects that are not `Comparable` fails with `ClassCastException` already on the **first** `add` (also checked with a one-element run on JDK 21): `siftUp` casts the element to `Comparable` before comparing.
- `remove((Integer) 3)` found 3 by scanning, moved the last element into its slot and fixed the order; `remove(42)` returned `false`.

**Try it:** add `remove(E e)` to `MiniPQ`: scan for e, move the last element into its slot, then sift it down, and up if it did not move.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that heaps becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Kth Largest Element in an Array (215), Kth Largest Element in a Stream (703), Last Stone Weight (1046).
2. Top K Frequent Elements (347), K Closest Points to Origin (973), Sort Characters by Frequency (451).
3. Merge k Sorted Lists (23), Kth Smallest Element in a Sorted Matrix (378), Find K Pairs with Smallest Sums (373).
4. Find Median from Data Stream (295), Sliding Window Median (480) (hard).
5. Task Scheduler (621), Reorganize String (767), Meeting Rooms II (253), IPO (502).

**Practice:** solve [day-24-practice-problems.md](day-24-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Heap = complete binary tree + parent ≤ children (min-heap). Stored in an array: children `2i + 1`, `2i + 2`; parent `(i − 1) / 2`.
- Add: put at the end, siftUp. Poll: move the last to the root, siftDown (swap with the smaller child). Both O(log n). Peek O(1).
- Heapify (sift down from the last parent to the root) is O(n); measured about 2 comparisons per element against about 18 for one-by-one offers on 10⁶ worst-case items.
- `PriorityQueue`: min-heap by default, `Collections.reverseOrder()` for max, no nulls, not sorted when printed, `remove(Object)`/`contains` O(n), `new PriorityQueue<>(collection)` heapifies in O(n), default capacity 11, not thread-safe.
- Patterns: top-K largest → min-heap of size k (O(n log k)); merge K sorted → heap of heads (O(N log k)); running median → max-heap low + min-heap high.

**Next:** Day 25, graphs (adjacency list and matrix, BFS, DFS, connected components, grid BFS, cycle detection).
