# Day 39: Intervals and Sweep Line (merge, insert, meeting rooms, difference arrays)

## 1. Simple explanation
> **In one line:** intervals are [start, end] pairs; sort them, or sweep through their start and end events in time order.
>
> **Picture:** a shared calendar: meetings are bars on a timeline, and you slide a ruler from left to right.

An **interval** is a stretch of time (or of anything on a line) with a start and an end: a meeting from 9 to 10, a booking from day 3 to day 7, an IP range from 10.0.0.0 to 10.0.0.255.

Interval problems ask things like:
- "Which meetings overlap? Glue overlapping ones together." → **merge intervals**
- "How many rooms do we need so no two overlapping meetings share one?" → **meeting rooms**
- "Add 5 seats to every day from day 3 to day 7, a thousand times, then tell me each day's total." → **difference array**

**Child-level picture: a sweep line is a ruler you slide across a timeline.** Put every meeting on a long strip of paper as a bar. Now slide a ruler from left to right. Each time the ruler touches the **start** of a bar, say "+1 room"; each time it passes the **end** of a bar, say "−1 room". The biggest number you ever said is the number of rooms you need. You only stop at starts and ends, never at the empty minutes in between.

Almost every interval problem starts the same way: **sort** (by start, by end, or all the start/end points together), then walk once from left to right.

Where you meet it at work:
- **Calendars:** free/busy views, "find a slot for 5 people", conflict detection when booking a room (Google Calendar, Outlook).
- **Capacity planning:** the peak number of concurrent sessions, VMs, or database connections from start/stop logs.
- **Billing:** merge a customer's overlapping subscription periods before charging, so a day isn't billed twice.
- **Networking and security:** merge overlapping IP ranges in a firewall allow-list; find which range an address falls in.
- **Monitoring:** combine overlapping outage windows into total downtime for an SLA report.
- **Genomics and video editing:** overlapping regions on a sequence or a timeline.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Interval [s, e]** | Everything from s to e, including both ends (closed) |
| **Half-open [s, e)** | Includes s but not e. A meeting 9–10 and one 10–11 **don't** overlap. Most calendar problems use this |
| **Overlap** | Two intervals share at least one point. Half-open: `a.s < b.e && b.s < a.e` |
| **Merge** | Replace overlapping intervals by one interval covering all of them |
| **Event** | A single moment on the line: "something starts" (+1) or "something ends" (−1) |
| **Sweep line** | Process events in time order, keeping a running state (count, set of active items) |
| **Difference array** | `diff[l] += v; diff[r + 1] -= v;` then a prefix sum gives every cell's total |
| **Coordinate compression** | Replace huge coordinates (up to 10⁹) by their rank among the values that actually appear |
| **Concurrency / depth** | The maximum number of intervals covering one point |
| **Closed / half-open interval** | [a, b] includes both ends / [a, b) excludes the end (example: [9, 10) and [10, 11) don't overlap) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Start / end** | Where an interval begins and stops | a meeting 9 to 10 |
| **Touching** | One interval ends exactly where the next begins | [1, 3] and [3, 5] |
| **Nested** | One interval sits completely inside another | [2, 3] inside [1, 10] |
| **Block** | A merged group of overlapping intervals | [1, 6] from [1, 3] and [2, 6] |
| **Gap** | Free space between two blocks | 6 to 8 between [1, 6] and [8, 10] |
| **Peak** | The highest number reached during a sweep | 2 rooms |
| **Tie** | Two events at the same moment | an end and a start at 10 |
| **Prefix sum** | A running total from the left | 1, 3, 2, 2, 0 |
| **Offline** | All updates first, all reads after | a difference array |
| **Online** | Answer each request as it arrives | booking a room live |
| **Comparator** | A rule that says which of two items comes first | `Integer.compare(x[0], y[0])` |
| **Stable sort** | Equal items keep their original order | two meetings at 5 stay in input order |
| **Greedy** | Take the best-looking choice now and never undo it | keep the meeting that ends first |
| **Packing** | Squeezing two facts into one number | time × 2 + type |

## 3. Do two intervals overlap?
> **In one line:** [a, b] and [c, d] overlap exactly when `a <= d && c <= b` (use `<` for half-open intervals).
>
> **Picture:** two people's shifts overlap if each one starts before the other one leaves.

The easy way to remember: two intervals **don't** overlap exactly when one ends before the other starts (`a.e <= b.s` or `b.e <= a.s` for half-open). Flip it and you get the overlap test.

```java
import java.util.ArrayList;                        // growing result list
import java.util.Arrays;                           // sort and printing
import java.util.List;                             // list type

public class Intervals {  // the whole program: Intervals
    // Half-open [s, e): a meeting 9–10 and one 10–11 do NOT overlap
    static boolean overlap(int[] a, int[] b) {  // helper overlap(int[] a, int[] b)
        return a[0] < b[1] && b[0] < a[1];         // each starts before the other ends
    }

    // Merge: sort by start, then glue each interval onto the last one if they touch or overlap
    static int[][] merge(int[][] iv) {  // returns new merged blocks
        int[][] a = iv.clone();                    // don't reorder the caller's array (rows are shared, that's fine here)
        Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); // by start time
        List<int[]> out = new ArrayList<>();       // merged blocks
        for (int[] cur : a) {                      // left to right
            if (!out.isEmpty() && cur[0] <= out.get(out.size() - 1)[1]) { // starts before (or as) the last block ends
                int[] last = out.get(out.size() - 1); // the block to extend
                last[1] = Math.max(last[1], cur[1]); // stretch its end (max: cur may sit inside it)
            } else out.add(new int[]{cur[0], cur[1]}); // a gap: start a new block (a copy, so the input isn't changed)
        }
        return out.toArray(new int[0][]);          // list → array
    }

    // Insert one new interval into a sorted, non-overlapping list in O(n)
    static int[][] insert(int[][] sorted, int[] nw) {  // sorted, non-overlapping list plus one new interval
        List<int[]> out = new ArrayList<>();       // result
        int i = 0, n = sorted.length;              // pointer, size
        while (i < n && sorted[i][1] < nw[0]) out.add(sorted[i++]); // 1) ends before the new one starts: keep
        int s = nw[0], e = nw[1];                  // the growing merged block
        while (i < n && sorted[i][0] <= e) {       // 2) overlaps (or touches) the new one: absorb it
            s = Math.min(s, sorted[i][0]);         // earliest start
            e = Math.max(e, sorted[i][1]);         // latest end
            i++;                                   // next
        }
        out.add(new int[]{s, e});                  // the merged block
        while (i < n) out.add(sorted[i++]);        // 3) everything after: keep
        return out.toArray(new int[0][]);          // done
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(overlap(new int[]{9, 10}, new int[]{10, 11})); // false: touching only
        System.out.println(overlap(new int[]{9, 11}, new int[]{10, 12})); // true
        int[][] iv = {{8, 10}, {1, 3}, {2, 6}, {15, 18}}; // unsorted input
        System.out.println(Arrays.deepToString(merge(iv))); // [[1, 6], [8, 10], [15, 18]]
        int[][] sorted = {{1, 2}, {3, 5}, {6, 7}, {8, 10}, {12, 16}}; // LeetCode 57 example
        System.out.println(Arrays.deepToString(insert(sorted, new int[]{4, 8}))); // [[1, 2], [3, 10], [12, 16]]
    }
}
```
**Output:**
```
false
true
[[1, 6], [8, 10], [15, 18]]
[[1, 2], [3, 10], [12, 16]]
```

### Merge intervals (LeetCode 56)
- **Why sort by start?** After sorting, anything that overlaps the current block must come **right after** it, so one pass with "compare to the last block" is enough.
- **`Math.max` for the end:** `[1, 10]` followed by `[2, 3]`: the second sits inside the first, and the end must stay 10.
- `<=` merges intervals that only touch (`[1, 3]` and `[3, 5]` become `[1, 5]`). If touching shouldn't merge, use `<`. **Read the problem.**
- **Time:** O(n log n) for the sort + O(n) for the pass. **Space:** O(n) for the output (plus the sort's own space).

### Insert interval (LeetCode 57)
The list is already sorted and non-overlapping, so no sort is needed: three phases, O(n).
1. Copy intervals that end **before** the new one starts.
2. Absorb every interval that overlaps the new one (grow its start and end).
3. Copy the rest.

## 4. Meeting rooms: how many at once?
> **In one line:** sort the start and end events; +1 at each start, −1 at each end; the running peak is the number of rooms needed.
>
> **Picture:** counting people in a room with a clicker at the door: the highest number shown is the room size you need.

**Can one person attend all meetings? (LeetCode 252):** sort by start; if any meeting starts before the previous one ends, no. O(n log n).

**Minimum rooms (LeetCode 253):** the answer is the maximum number of meetings running at the same moment. Two classic ways:

```java
import java.util.Arrays;                           // sorting
import java.util.PriorityQueue;                    // min-heap of end times

public class MeetingRooms {  // the whole program: MeetingRooms
    // Way 1: sort by start; a min-heap holds the end time of every room in use
    static int roomsHeap(int[][] m) {  // helper roomsHeap(int[][] m)
        int[][] a = m.clone();                     // copy the row references
        Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); // by start
        PriorityQueue<Integer> ends = new PriorityQueue<>(); // the earliest-finishing room on top
        for (int[] mt : a) {                       // meetings in start order
            if (!ends.isEmpty() && ends.peek() <= mt[0]) ends.poll(); // a room freed up in time: reuse it
            ends.offer(mt[1]);                     // this meeting occupies a room until mt[1]
        }
        return ends.size();                        // rooms ever needed at once = rooms still in the heap
    }

    // Way 2: sweep line. Sort all starts and all ends separately and walk through time.
    static int roomsSweep(int[][] m) {  // helper roomsSweep(int[][] m)
        int n = m.length;                          // meetings
        int[] s = new int[n], e = new int[n];      // start times, end times
        for (int i = 0; i < n; i++) { s[i] = m[i][0]; e[i] = m[i][1]; } // split
        Arrays.sort(s); Arrays.sort(e);            // primitive sorts: fast, no objects
        int rooms = 0, best = 0, j = 0;            // rooms in use, maximum, pointer into ends
        for (int i = 0; i < n; i++) {              // each start, in time order
            while (j < n && e[j] <= s[i]) { rooms--; j++; } // meetings that ended by now free their rooms (end before start on ties)
            rooms++;                               // this meeting takes a room
            best = Math.max(best, rooms);          // record the peak
        }
        return best;                               // the answer
    }

    public static void main(String[] args) {  // the program starts here
        int[][] m = {{0, 30}, {5, 10}, {15, 20}};  // LeetCode 253 example
        System.out.println(roomsHeap(m) + " " + roomsSweep(m)); // 2 2
        int[][] touch = {{9, 10}, {10, 11}};       // back-to-back meetings share one room
        System.out.println(roomsHeap(touch) + " " + roomsSweep(touch)); // 1 1
        java.util.Random rnd = new java.util.Random(7); // timing on a big calendar
        int n = 1_000_000;                         // one million meetings
        int[][] big = new int[n][];                // random meetings
        for (int i = 0; i < n; i++) { int st = rnd.nextInt(10_000_000); big[i] = new int[]{st, st + 1 + rnd.nextInt(5000)}; }  // random start, length 1..5000
        long t0 = System.nanoTime(); int r1 = roomsHeap(big); long t1 = System.nanoTime(); // heap way
        int r2 = roomsSweep(big); long t2 = System.nanoTime(); // sweep way
        System.out.println((r1 == r2) + " heap ms: " + (t1 - t0) / 1_000_000 + ", sweep ms: " + (t2 - t1) / 1_000_000);  // same answer, different speed
    }
}
```
**Output (measured on the box, JDK 21):**
```
2 2
1 1
true heap ms: 517, sweep ms: 204
```
- **Heap way:** sort by start; the heap holds each busy room's end time. If the earliest-ending room is free by the time the next meeting starts, reuse it. O(n log n) time, O(n) space.
- **Sweep way:** sort starts and ends separately, then walk through the starts and release every room whose meeting ended by then. O(n log n) for the two sorts, then O(n). It was about **2.5 times faster** on a million meetings because sorting `int[]` creates no objects, while the heap boxes every end time into an `Integer`.
- **Ties matter:** with half-open meetings, an end at time 10 must be processed **before** a start at time 10 (that's the `<=` in `e[j] <= s[i]` and in `ends.peek() <= mt[0]`). Get it wrong and back-to-back meetings need two rooms.

**Dry run: meetings `[0, 30] [5, 10] [15, 20]` (half-open: an end frees the room before a start at the same time)**

| Event (time, type) | Change | Rooms in use | Peak |
|---|---|---|---|
| (0, start) | +1 | 1 | 1 |
| (5, start) | +1 | 2 | **2** |
| (10, end) | −1 | 1 | 2 |
| (15, start) | +1 | 2 | 2 |
| (20, end) | −1 | 1 | 2 |
| (30, end) | −1 | 0 | 2 |

## 5. Difference arrays: many range updates, one read at the end
> **In one line:** for "add v to [l, r]", do `diff[l] += v; diff[r + 1] -= v`, then one prefix sum gives the final array.
>
> **Picture:** marking a ruler with "+5 starts here" and "−5 ends here", then walking along once to add it all up.

**Problem:** start with zeros, apply Q updates "add v to every cell from l to r", then report all cells. Doing each update cell by cell is O(Q·n).

**Trick:** record only where each change **starts** and where it **stops**: `diff[l] += v` and `diff[r + 1] -= v`. A running total (prefix sum, Day 13) over `diff` then rebuilds every cell. Each update becomes O(1).

```java
public class DiffArray {  // the whole program: DiffArray
    public static void main(String[] args) {  // the program starts here
        int n = 8;                                 // days 0..7
        int[][] bookings = {{1, 3, 10}, {2, 5, 20}, {4, 7, 5}}; // {first day, last day (inclusive), seats}
        long[] diff = new long[n + 1];             // one extra slot so last + 1 never goes out of bounds
        for (int[] b : bookings) {                 // O(1) per booking, however long it is
            diff[b[0]] += b[2];                    // the seats start counting on the first day...
            diff[b[1] + 1] -= b[2];                // ...and stop counting the day after the last
        }
        long[] seats = new long[n];                // the real totals
        long running = 0;                          // prefix sum of diff
        for (int d = 0; d < n; d++) {              // one sweep over the days
            running += diff[d];                    // add whatever starts or stops today
            seats[d] = running;                    // total seats booked on day d
        }
        System.out.println(java.util.Arrays.toString(seats)); // [0, 10, 30, 30, 25, 25, 5, 5]

        // Timing: 5,000 range updates, each covering about half of a 10⁶ array
        int N = 1_000_000, Q = 5_000;              // array size, updates
        java.util.Random rnd = new java.util.Random(1); // reproducible
        int[][] up = new int[Q][];                 // random updates
        for (int i = 0; i < Q; i++) { int l = rnd.nextInt(N / 2); up[i] = new int[]{l, l + N / 2 - 1, 1 + rnd.nextInt(9)}; }  // each covers half the array
        long t0 = System.nanoTime();               // naive: touch every cell of every range
        long[] a = new long[N];  // a: one long per item, all 0 at first
        for (int[] u : up) for (int i = u[0]; i <= u[1]; i++) a[i] += u[2]; // 5,000 × 5·10⁵ = 2.5 × 10⁹ steps
        long t1 = System.nanoTime();               // difference array
        long[] df = new long[N + 1];  // difference array, one spare slot
        for (int[] u : up) { df[u[0]] += u[2]; df[u[1] + 1] -= u[2]; } // O(1) each
        long[] b = new long[N]; long run = 0;  // result and running total
        for (int i = 0; i < N; i++) { run += df[i]; b[i] = run; } // one prefix sum
        long t2 = System.nanoTime();  // end timer
        System.out.println(java.util.Arrays.equals(a, b) + " naive ms: " + (t1 - t0) / 1_000_000 + ", diff ms: " + (t2 - t1) / 1_000_000);  // same arrays, very different times
    }
}
```
**Output (measured on the box):**
```
[0, 10, 30, 30, 25, 25, 5, 5]
true naive ms: 1867, diff ms: 8
```
With 100,000 updates instead of 5,000, the naive loop took **34 seconds**; the difference array still took 16 ms.

- **Time:** O(n + Q). **Space:** O(n).
- **Size n + 1** so `diff[r + 1]` is safe when r is the last cell.
- **It's offline:** you can't read a cell in the middle of the updates without a prefix sum. If reads and updates are mixed, use a Fenwick tree (Day 34).
- **Same idea in 2D:** `diff[r1][c1] += v; diff[r1][c2+1] -= v; diff[r2+1][c1] -= v; diff[r2+1][c2+1] += v;` then a 2D prefix sum.
- **Inclusive vs half-open:** for an inclusive day range [l, r] subtract at r + 1; for a half-open trip [pickup, drop) subtract at drop.

**Dry run: n = 5, updates "add 2 to [1, 3]" and "add 1 to [0, 1]"** (diff has n + 1 slots)

| Step | diff[0..5] | Note |
|---|---|---|
| start | 0 0 0 0 0 0 | |
| +2 on [1, 3] | 0 **2** 0 0 **−2** 0 | diff[1] += 2, diff[4] −= 2 |
| +1 on [0, 1] | **1** 2 **−1** 0 −2 0 | diff[0] += 1, diff[2] −= 1 |
| prefix sums | **1 3 2 2 0** | the final array a[0..4] |

## 6. Sweep line with a `TreeMap`: huge coordinates and online booking
> **In one line:** store +1/−1 at each coordinate in a TreeMap, so huge coordinates and online bookings both work.
>
> **Picture:** a sorted list of only the interesting moments, instead of a tick for every second of the day.

When times go up to 10⁹, a difference **array** is impossible (4 GB). Put the +1/−1 events in a `TreeMap<time, change>` instead: it keeps times sorted, and equal times add up automatically. And when bookings arrive one at a time (online), a `TreeMap<start, end>` answers "does this overlap anything?" by looking only at the two neighbours.

```java
import java.util.Map;                              // entry type
import java.util.TreeMap;                          // sorted map (red-black tree)

public class Calendar {  // the whole program: Calendar
    // Online booking: accept [s, e) only if it doesn't overlap any accepted booking
    static TreeMap<Integer, Integer> booked = new TreeMap<>(); // start → end, sorted by start

    static boolean book(int s, int e) {  // helper book(int s, int e)
        Map.Entry<Integer, Integer> before = booked.floorEntry(s); // the booking starting at or before s
        if (before != null && before.getValue() > s) return false; // it is still running at s
        Map.Entry<Integer, Integer> after = booked.ceilingEntry(s); // the booking starting at or after s
        if (after != null && after.getKey() < e) return false; // it starts before we finish
        booked.put(s, e);                          // free: accept it
        return true;                               // O(log n) per call
    }

    // Sweep with a TreeMap of +1/-1 events: how many bookings overlap at the busiest moment?
    static int peak(int[][] iv) {  // helper peak(int[][] iv)
        TreeMap<Integer, Integer> delta = new TreeMap<>(); // time → change in "meetings running"
        for (int[] x : iv) {                       // each interval [s, e)
            delta.merge(x[0], 1, Integer::sum);    // +1 at its start
            delta.merge(x[1], -1, Integer::sum);   // -1 at its end (same time: they add up, so end and start cancel)
        }
        int running = 0, best = 0;                 // current count, peak
        for (int change : delta.values()) {        // values come out in increasing time order
            running += change;                     // apply all events at this moment together
            best = Math.max(best, running);        // record the peak
        }
        return best;                               // works for huge times (10⁹) without a giant array
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(book(10, 20) + " " + book(15, 25) + " " + book(20, 30)); // true false true
        System.out.println(booked);                // {10=20, 20=30}
        System.out.println(peak(new int[][]{{1, 5}, {2, 6}, {5, 9}, {1_000_000_000 - 3, 1_000_000_000}})); // 2
    }
}
```
**Output:**
```
true false true
{10=20, 20=30}
2
```
- **`book`:** only the booking just before s (`floorEntry`) and the booking just after s (`ceilingEntry`) can overlap [s, e), because accepted bookings never overlap each other. O(log n) per booking (LeetCode 729, My Calendar I).
- **`peak`:** O(n log n) for n intervals, any coordinate size. Merging the +1 and −1 at the same time into one value is what makes "end before start" automatic.
- **Coordinate compression** is the array alternative: sort the distinct times, map each to its index, and use a normal difference array of that size.

## 7. Interval scheduling (a quick link to Day 30)
> **In one line:** the most non-overlapping intervals: sort by end and take greedily (Day 30).
>
> **Picture:** booking the most meetings into one room.

"Keep as many non-overlapping meetings as possible" is greedy: **sort by end time**, keep a meeting if it starts at or after the last kept end. "Remove the fewest intervals to make the rest non-overlapping" (LeetCode 435) is n minus that number. "Fewest arrows to burst balloons" (LeetCode 452) is the same greedy with closed intervals. Sorting by **start** for these is the classic wrong answer: one long early meeting blocks many short ones.

## 8. How it works inside: sorting rows, comparators, `merge`, `floorKey`
> **In one line:** sorting `int[][]` rows with comparators, `merge` and `floorKey` in a TreeMap.
>
> **Picture:** the gears behind the calendar.

**`Arrays.sort(int[][] a, comparator)`** sorts an array of **objects** (each row is an `int[]` object), so Java uses **TimSort**: a merge sort that finds already-sorted runs. It is O(n log n), O(n) extra space, and **stable** (equal rows keep their order). `Arrays.sort(int[])` on primitives uses Dual-Pivot Quicksort: no comparator, no objects, faster, but not stable (stability doesn't matter for plain numbers).

**`(x, y) -> Integer.compare(x[0], y[0])`** vs **`(x, y) -> x[0] - y[0]`:** the subtraction overflows when the values are far apart (2 × 10⁹ − (−2 × 10⁹) wraps to a negative number) and the sort silently gives wrong orders, or throws "Comparison method violates its general contract!". Always use `Integer.compare` or **`Comparator.comparingInt(x -> x[0])`**, which builds a comparator calling `Integer.compare` on the keys. Chain a tie-breaker with `.thenComparingInt(x -> x[1])`.

**`TreeMap`** is a red-black tree (Day 23): `put`, `get`, `merge`, `floorKey`/`floorEntry` (largest key ≤ x), `ceilingKey` (smallest key ≥ x), `higherKey` (> x) and `lowerKey` (< x) all take O(log n). Iterating `values()` or `entrySet()` goes in increasing key order, O(n) total.

**`map.merge(k, v, fn)`** = "if k is absent, put v; otherwise put fn(old, v); if the result is null, remove k". With `Integer::sum` it's a one-line counter.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
import java.util.Comparator;                       // comparison rules
import java.util.HashMap;                          // for the merge demo
import java.util.Map;                              // map type
import java.util.function.BinaryOperator;          // a function (a, b) -> c
import java.util.function.ToIntFunction;           // a function object -> int

public class Day39Inside {  // the whole program: Day39Inside
    // What Comparator.comparingInt(key) builds: "compare the keys with Integer.compare"
    static <T> Comparator<T> myComparingInt(ToIntFunction<T> key) {  // builds a comparator from a key
        return (a, b) -> myCompare(key.applyAsInt(a), key.applyAsInt(b)); // a tiny object holding the key function
    }

    // What Integer.compare does: no subtraction, so no overflow
    static int myCompare(int x, int y) {  // helper myCompare(int x, int y)
        return x < y ? -1 : (x == y ? 0 : 1);      // O(1)
    }

    // What Arrays.sort(objects, cmp) guarantees: O(n log n) and STABLE (equal items keep their order).
    // The JDK uses TimSort; a plain merge sort has the same guarantees.
    static <T> void mySort(T[] a, Comparator<T> c) {  // stable merge sort
        if (a.length < 2) return;                  // 0 or 1 item: already sorted
        T[] left = java.util.Arrays.copyOfRange(a, 0, a.length / 2); // first half
        T[] right = java.util.Arrays.copyOfRange(a, a.length / 2, a.length); // second half
        mySort(left, c); mySort(right, c);         // sort each half
        int i = 0, j = 0, k = 0;                   // merge pointers
        while (i < left.length && j < right.length) // both halves have items
            a[k++] = c.compare(right[j], left[i]) < 0 ? right[j++] : left[i++]; // take right only if STRICTLY smaller: stable
        while (i < left.length) a[k++] = left[i++]; // leftovers
        while (j < right.length) a[k++] = right[j++];  // leftovers from the right half
    }

    // What map.merge(key, value, fn) does
    static <K, V> V myMerge(Map<K, V> m, K key, V value, BinaryOperator<V> fn) {  // put, combine or remove
        V old = m.get(key);                        // current value (null if absent)
        V nw = (old == null) ? value : fn.apply(old, value); // absent: just value; present: combine
        if (nw == null) m.remove(key); else m.put(key, nw); // a null result removes the key
        return nw;                                 // O(1) for HashMap, O(log n) for TreeMap
    }

    // What TreeMap.floorKey(x) answers ("largest key <= x"), shown on a sorted array with binary search
    static Integer myFloor(int[] sortedKeys, int x) {  // largest key <= x, or null
        int lo = 0, hi = sortedKeys.length - 1, ans = -1; // search range, best index so far
        while (lo <= hi) {                         // Day 20 binary search
            int mid = (lo + hi) >>> 1;             // middle without overflow
            if (sortedKeys[mid] <= x) { ans = mid; lo = mid + 1; } // candidate; look for a bigger one
            else hi = mid - 1;                     // too big: go left
        }
        return ans < 0 ? null : sortedKeys[ans];   // null when every key is bigger, like TreeMap
    }

    public static void main(String[] args) {  // the program starts here
        int[][] iv = {{5, 1}, {1, 2}, {5, 0}, {3, 9}}; // two intervals start at 5
        mySort(iv, myComparingInt((int[] x) -> x[0])); // sort by start, stable
        System.out.println(java.util.Arrays.deepToString(iv)); // [[1, 2], [3, 9], [5, 1], [5, 0]]: the two 5s kept their order
        int big = 2_000_000_000, small = -2_000_000_000; // values far apart
        System.out.println((big - small) + " vs " + myCompare(big, small)); // -294967296 vs 1: subtraction overflowed
        Map<Integer, Integer> m = new HashMap<>(); // counting with merge
        myMerge(m, 10, 1, Integer::sum); myMerge(m, 10, -1, Integer::sum); myMerge(m, 7, 1, Integer::sum); // +1, -1, +1
        System.out.println(m);                     // {7=1, 10=0}
        int[] keys = {10, 20, 30};                 // sorted start times
        System.out.println(myFloor(keys, 25) + " " + myFloor(keys, 5) + " " + myFloor(keys, 30)); // 20 null 30
    }
}
```
**Output:**
```
[[1, 2], [3, 9], [5, 1], [5, 0]]
-294967296 vs 1
{7=1, 10=0}
20 null 30
```

| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `Arrays.sort(T[], cmp)` (TimSort, stable) | `mySort` (merge sort, stable) | O(n log n) | O(n) |
| `Arrays.sort(int[])` (Dual-Pivot Quicksort) | (not stable, no comparator) | O(n log n) average | O(log n) |
| `Comparator.comparingInt(key)` | `myComparingInt` | O(1) per compare | O(1) |
| `Integer.compare(x, y)` | `myCompare` | O(1) | O(1) |
| `map.merge(k, v, fn)` | `myMerge` | O(1) HashMap, O(log n) TreeMap | O(1) |
| `TreeMap.floorKey(x)` | `myFloor` (binary search on sorted keys) | O(log n) | O(1) |

## 9. Which tool should I use?
> **In one line:** merge → sort by start; rooms → events; many updates → difference array; huge coordinates → TreeMap.
>
> **Picture:** choosing the right ruler.

| The problem says… | Use |
|---|---|
| "merge", "union", "total covered length" | sort by start + one pass |
| "insert one interval into a sorted list" | three-phase O(n) pass |
| "how many at the same time", "rooms", "peak load" | sweep (sorted starts and ends) or a min-heap of ends |
| "many range additions, then read everything" | difference array (+ coordinate compression for big values) |
| "range additions mixed with reads" | Fenwick or segment tree (Day 34) |
| "accept a booking only if it fits", arriving one by one | `TreeMap` floor/ceiling |
| "keep the most non-overlapping", "remove the fewest" | greedy by end time (Day 30) |
| "free time common to everyone" | merge all busy intervals, then report the gaps |

## 10. Complexity summary
> **In one line:** how much time and memory each intervals and sweep line operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Task | Time | Space |
|------|------|-------|
| Overlap test | O(1) | O(1) |
| Merge n intervals | O(n log n) | O(n) |
| Insert into a sorted list | O(n) | O(n) |
| Minimum rooms (heap or sweep) | O(n log n) | O(n) |
| Difference array, Q updates on n cells | O(n + Q) | O(n) |
| Sweep with `TreeMap` | O(n log n) | O(n) |
| Online booking check | O(log n) per booking | O(n) |
| Max non-overlapping (greedy) | O(n log n) | O(1) extra |

## 11. Common mistakes
> **In one line:** the bugs people really make with intervals and sweep line, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Mixing closed and half-open intervals.** Decide whether `[1, 3]` and `[3, 5]` overlap **before** coding, then use `<` or `<=` consistently.
2. **Forgetting to sort**, or sorting by end when the algorithm needs start (merge), or by start when it needs end (greedy scheduling).
3. **Merging with `last[1] = cur[1]`** instead of `Math.max(last[1], cur[1])`: breaks when one interval contains the next.
4. **Comparator by subtraction** (`a[0] - b[0]`): overflows for big or negative values.
5. **Ties in a sweep:** with half-open intervals, process ends before starts at the same time; otherwise you over-count by one.
6. **Difference array of size n** and writing `diff[r + 1]` when r = n − 1 → `ArrayIndexOutOfBoundsException`.
7. **Modifying the input** while merging (`last[1] = ...` on a row of the caller's array) when the caller still needs it.
8. **A difference array over coordinates up to 10⁹**: 4 GB. Compress coordinates or use a `TreeMap`.
9. **`int` totals:** 10⁵ bookings × 10⁹ seats overflows; use `long`.

### Every-corner checklist (run through it before you say "done")
- **Empty list and one interval:** merging gives `[]` and the interval itself, and the rooms needed are 0 and 1.
- **Zero-length intervals** (`[5, 5]`): decide whether they count as a meeting. For half-open intervals they cover no time at all.
- **Touching ends:** `[1, 3]` and `[3, 5]` overlap if the intervals are closed, and don't if they are half-open. Event order at equal times must match (ends before starts for half-open).
- **Unsorted and nested input:** always sort, and merge with `max(end)` so that `[1, 10]` swallows `[2, 3]`.
- **Negative and huge coordinates:** compare with `Integer.compare` / `Long.compare`. For coordinates up to 10⁹ use a TreeMap or compression instead of an array.
- **Difference array bounds:** size it n + 1 so `diff[r + 1]` exists for r = n − 1.
- **Overflow:** totals of many bookings need `long`. `end − start` lengths summed over 10⁵ intervals can pass 2³¹.
- **Duplicates:** identical intervals are fine for merging (they collapse) but count twice for rooms.

### More corners (checked in the runnable sections below)
- **Nested intervals:** merge with `Math.max`, or a big interval shrinks (13b, trace 2).
- **Unsorted input:** sort first, or the merged start is wrong (13b, trace 3).
- **Ties in a sweep:** ends before starts for half-open intervals (13b, trace 4).
- **Comparators:** never subtract; `Integer.compare` (13b, trace 5).
- **Difference array size:** n + 1, or the last cell's update crashes (13b, trace 7).
- **Zero counts in a `TreeMap`:** `merge` with `Integer::sum` leaves `key=0` behind (13c).

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about intervals and sweep line, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **How do you check whether two intervals overlap?** Half-open: `a.start < b.end && b.start < a.end`. Closed: the same with `<=`. It's the negation of "one ends before the other starts".
2. **Why does merge intervals sort by start?** Then every interval that can join the current block comes right after it, so comparing with the last merged block is enough. O(n log n).
3. **Two ways to find the minimum number of meeting rooms?** A min-heap of end times (reuse the room that frees up first), or a sweep over sorted starts and ends counting running meetings. Both O(n log n); the sweep avoids objects.
4. **What is a difference array and when does it fail?** Range add in O(1) (`diff[l] += v, diff[r+1] -= v`) and a prefix sum to read everything. It only works offline (all updates, then reads) and needs memory proportional to the coordinate range.
5. **How do you handle coordinates up to 10⁹?** Coordinate compression (sort distinct values, use ranks) or a `TreeMap` of events.
6. **Why sort by end time for "maximum non-overlapping intervals"?** Picking the meeting that finishes first leaves the most room for the rest (exchange argument, Day 30).
7. **How would you implement "book a room if it's free" with many bookings arriving live?** A `TreeMap<start, end>`: check `floorEntry(s)` (still running at s?) and `ceilingEntry(s)` (starts before e?). O(log n) per booking.
8. **What's stable sorting and does `Arrays.sort` provide it?** Equal elements keep their input order. Yes for objects (TimSort); for primitives it doesn't matter.
9. **How do you find free time common to several people (LeetCode 759)?** Put all busy intervals together, sort by start, merge, and report the gaps between merged blocks.

10. **What goes wrong if you merge with `last[1] = cur[1]`?** A nested interval shrinks the block: `[1, 10]` then `[2, 3]` gives `[1, 3]` (13b, trace 2).
11. **Why does the comparator `x[0] − y[0]` fail?** With values like 2·10⁹ and −2·10⁹ the subtraction overflows and gives the wrong sign (13b, trace 5).
12. **How do you make ends come before starts at equal times with a plain `long[]` sort?** Pack `time × 2 + type`, with type 0 for an end and 1 for a start (13c).
13. **Why must the difference array have n + 1 slots?** An update ending at the last cell writes to `diff[n]` (13b, trace 7).
14. **Sorting by start or by end for "keep the most meetings"?** By end. By start keeps a long early meeting and loses short ones (13b, trace 8).
15. **Why does the heap of end times give the number of rooms?** Each meeting either reuses the room that frees up first or adds one, so the heap size is the most rooms ever busy at once (13c).

## 13. Scenario-based questions
> **In one line:** real work situations where intervals and sweep line decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"Customers are charged twice for days where two subscriptions overlap."**
   Merge each customer's subscription periods (sort by start, merge overlapping, decide whether touching periods merge) and bill the merged days. O(k log k) per customer with k periods. Add a test with one period fully inside another.
2. **"We need the peak number of concurrent video calls per day from 50 million start/end log lines."**
   Sweep: +1 at each start, −1 at each end, sorted by time with ends before starts on ties; the running maximum is the peak. Sort two `long[]` arrays (or bucket by second: 86,400 buckets per day as a difference array) instead of creating 50 million objects.
3. **"The room-booking service sometimes double-books a room."**
   The overlap check was probably `s > existing.start && s < existing.end`, which misses a new booking that **covers** an existing one. Use the full rule `s < e2 && s2 < e`, or a `TreeMap` floor/ceiling check, and do the check-and-insert inside one transaction or lock so two requests can't both pass.
4. **"A firewall allow-list has 200,000 overlapping CIDR ranges and lookups are slow."**
   Convert each range to [start, end] as `long` (IPv4 fits; IPv6 needs two longs or `BigInteger`), merge overlapping ranges once, then answer each lookup with a binary search (or `TreeMap.floorEntry`) on the merged starts: O(log n) per packet.
5. **"An SLA report adds up outage minutes, but overlapping alerts from different monitors are counted twice."**
   Merge the outage windows first, then sum the merged lengths. Use half-open windows so an outage ending at 10:00 and another starting at 10:00 neither double-count nor leave a fake gap.
6. **"A car-pooling app must check that no trip ever exceeds the car's capacity (pickups and drop-offs on a route of 1,000 km)."**
   Difference array over kilometres: `+passengers` at pickup, `−passengers` at drop-off (half-open, people leave before new ones get in), then a prefix sum and check every value ≤ capacity. O(trips + 1000) (LeetCode 1094).
7. **"Five people need a common free 30-minute slot this week."**
   Collect everyone's busy intervals, merge them, and scan the gaps between merged blocks (and within working hours) for one of at least 30 minutes. O(n log n) for n meetings.
8. **"Airline seat bookings: 10⁵ booking requests each covering a range of flights; report seats per flight."**
   Difference array over flights: `diff[first] += seats; diff[last + 1] -= seats`, one prefix sum at the end. O(n + bookings) instead of O(n · bookings) (LeetCode 1109).

9. **"After merging, some customers lose most of their subscription days."**
   The merge sets the end to the current interval's end, so a short period inside a long one shrinks the block (13b, trace 2). Use `Math.max`.
10. **"The meeting-room planner books two rooms for back-to-back meetings."**
    Starts were processed before ends at the same time (13b, trace 4). For half-open meetings, release first.
11. **"Our interval sort gives a strange order when timestamps are negative or very large."**
    The comparator subtracts (13b, trace 5). Use `Integer.compare` or `Comparator.comparingInt`.
12. **"The seat-booking job crashes only when a booking includes the very last flight."**
    The difference array has n slots, so `diff[last + 1]` is out of bounds (13b, trace 7). Give it one spare slot.

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print merging, sweeping and difference arrays step by step, with their traps.
>
> **Picture:** a slow-motion replay of the ruler sliding along the timeline.

Eight small runs that print merging, sweeping and difference arrays step by step, and show the section 11 mistakes going wrong on purpose.

```java
import java.util.*;                                            // arrays, lists, random

public class Day39Trace {                                      // eight small runs that show interval tricks and their traps
    static List<int[]> merge(int[][] in, boolean sort, boolean useMax) { // closed merge with optional mistakes
        int[][] a = new int[in.length][]; for (int i = 0; i < in.length; i++) a[i] = in[i].clone(); // copy rows
        if (sort) Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); // by start
        List<int[]> out = new ArrayList<>();                   // blocks
        for (int[] c : a) { if (!out.isEmpty() && c[0] <= out.get(out.size() - 1)[1]) { int[] l = out.get(out.size() - 1); l[1] = useMax ? Math.max(l[1], c[1]) : c[1]; } else out.add(c); } // glue or start
        return out;                                            // merged
    }
    static String show(List<int[]> l) { StringBuilder sb = new StringBuilder(); for (int[] x : l) sb.append(Arrays.toString(x)); return sb.toString(); } // blocks as text
    static int rooms(int[][] m, boolean endsFirst) {           // sweep over sorted starts and ends
        int n = m.length; int[] s = new int[n], e = new int[n]; for (int i = 0; i < n; i++) { s[i] = m[i][0]; e[i] = m[i][1]; } Arrays.sort(s); Arrays.sort(e); // split and sort
        int r = 0, best = 0, j = 0; for (int i = 0; i < n; i++) { while (j < n && (endsFirst ? e[j] <= s[i] : e[j] < s[i])) { r--; j++; } r++; best = Math.max(best, r); } // release, take
        return best;                                           // peak
    }
    static int keep(int[][] in, boolean byEnd) {               // greedy count of non-overlapping half-open requests
        int[][] a = in.clone(); Arrays.sort(a, (x, y) -> byEnd ? Integer.compare(x[1], y[1]) : Integer.compare(x[0], y[0])); // sort
        int c = 0; long last = Long.MIN_VALUE; for (int[] x : a) if (x[0] >= last) { c++; last = x[1]; } return c; // take if it fits
    }
    static int best(int[][] a) {                               // slow: try every subset
        int b = 0; for (int mask = 0; mask < (1 << a.length); mask++) { boolean ok = true; for (int i = 0; i < a.length; i++) for (int j = i + 1; j < a.length; j++) if ((mask >> i & 1) == 1 && (mask >> j & 1) == 1 && a[i][0] < a[j][1] && a[j][0] < a[i][1]) ok = false; if (ok) b = Math.max(b, Integer.bitCount(mask)); } return b; // largest clash-free subset
    }

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: merging [8,10] [1,3] [2,6] [15,18] step by step"); // header
        int[][] iv = {{8, 10}, {1, 3}, {2, 6}, {15, 18}}; int[][] a = iv.clone(); Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); List<int[]> out = new ArrayList<>(); // sort first
        for (int[] c : a) { String act; if (!out.isEmpty() && c[0] <= out.get(out.size() - 1)[1]) { out.get(out.size() - 1)[1] = Math.max(out.get(out.size() - 1)[1], c[1]); act = "glue"; } else { out.add(c.clone()); act = "new block"; } System.out.println("  " + Arrays.toString(c) + ": " + act + " -> " + show(out)); } // one step

        System.out.println("Trace 2: nested [1,10] [2,3]: end = max(...) vs end = cur end"); // header
        int[][] nest = {{1, 10}, {2, 3}}; System.out.println("  with max: " + show(merge(nest, true, true)) + ", without: " + show(merge(nest, true, false))); // [1,10] vs [1,3]

        System.out.println("Trace 3: forgetting to sort [5,6] [1,2] [2,5]"); // header
        int[][] uns = {{5, 6}, {1, 2}, {2, 5}}; System.out.println("  sorted: " + show(merge(uns, true, true)) + ", unsorted: " + show(merge(uns, false, true))); // one block vs two

        System.out.println("Trace 4: back-to-back meetings [9,10) [10,11): ends first vs starts first on ties"); // header
        int[][] bb = {{9, 10}, {10, 11}}; System.out.println("  ends first: " + rooms(bb, true) + " room, starts first: " + rooms(bb, false) + " rooms"); // 1 vs 2

        System.out.println("Trace 5: comparator by subtraction on starts 2000000000 and -2000000000"); // header
        int[][] far = {{2_000_000_000, 1}, {-2_000_000_000, 2}, {0, 3}}; int[][] f1 = far.clone(), f2 = far.clone(); // two copies
        Arrays.sort(f1, (x, y) -> Integer.compare(x[0], y[0])); Arrays.sort(f2, (x, y) -> x[0] - y[0]); // right and wrong
        System.out.println("  Integer.compare: " + Arrays.deepToString(f1)); // sorted
        System.out.println("  x[0] - y[0]:     " + Arrays.deepToString(f2) + "  (2e9 - (-2e9) overflowed)"); // wrong

        System.out.println("Trace 6: difference array, n = 5, add 2 to [1,3] then 1 to [0,1]"); // header
        long[] diff = new long[6]; diff[1] += 2; diff[4] -= 2; System.out.println("  after +2 on [1,3]: diff = " + Arrays.toString(diff)); diff[0] += 1; diff[2] -= 1; System.out.println("  after +1 on [0,1]: diff = " + Arrays.toString(diff)); // updates
        long run = 0; long[] cell = new long[5]; for (int i = 0; i < 5; i++) { run += diff[i]; cell[i] = run; } System.out.println("  prefix sums: " + Arrays.toString(cell)); // read

        System.out.println("Trace 7: a difference array of size n instead of n + 1"); // header
        try { long[] small = new long[5]; small[2] += 7; small[4 + 1] -= 7; System.out.println("  no error"); } catch (ArrayIndexOutOfBoundsException ex) { System.out.println("  update [2,4] crashes: " + ex.getMessage()); } // r = n - 1

        System.out.println("Trace 8: keep the most requests: sort by end vs sort by start"); // header
        int[][] req = {{1, 10}, {2, 3}, {4, 5}}; System.out.println("  [1,10) [2,3) [4,5): by end keeps " + keep(req, true) + ", by start keeps " + keep(req, false)); // 2 vs 1
        Random rnd = new Random(39); int okEnd = 0, badStart = 0;  // random check against every subset
        for (int t = 0; t < 1000; t++) { int[][] r = new int[1 + rnd.nextInt(7)][]; for (int i = 0; i < r.length; i++) { int s = rnd.nextInt(10); r[i] = new int[]{s, s + 1 + rnd.nextInt(5)}; } int b = best(r); if (keep(r, true) == b) okEnd++; if (keep(r, false) != b) badStart++; } // compare
        System.out.println("  1000 random sets: by end optimal " + okEnd + "/1000, by start wrong " + badStart + "/1000"); // counts
    }
}
```
```text
Trace 1: merging [8,10] [1,3] [2,6] [15,18] step by step
  [1, 3]: new block -> [1, 3]
  [2, 6]: glue -> [1, 6]
  [8, 10]: new block -> [1, 6][8, 10]
  [15, 18]: new block -> [1, 6][8, 10][15, 18]
Trace 2: nested [1,10] [2,3]: end = max(...) vs end = cur end
  with max: [1, 10], without: [1, 3]
Trace 3: forgetting to sort [5,6] [1,2] [2,5]
  sorted: [1, 6], unsorted: [5, 6]
Trace 4: back-to-back meetings [9,10) [10,11): ends first vs starts first on ties
  ends first: 1 room, starts first: 2 rooms
Trace 5: comparator by subtraction on starts 2000000000 and -2000000000
  Integer.compare: [[-2000000000, 2], [0, 3], [2000000000, 1]]
  x[0] - y[0]:     [[2000000000, 1], [-2000000000, 2], [0, 3]]  (2e9 - (-2e9) overflowed)
Trace 6: difference array, n = 5, add 2 to [1,3] then 1 to [0,1]
  after +2 on [1,3]: diff = [0, 2, 0, 0, -2, 0]
  after +1 on [0,1]: diff = [1, 2, -1, 0, -2, 0]
  prefix sums: [1, 3, 2, 2, 0]
Trace 7: a difference array of size n instead of n + 1
  update [2,4] crashes: Index 5 out of bounds for length 5
Trace 8: keep the most requests: sort by end vs sort by start
  [1,10) [2,3) [4,5): by end keeps 2, by start keeps 1
  1000 random sets: by end optimal 1000/1000, by start wrong 116/1000
```
**What to notice:**
- Trace 1: after sorting, each interval is compared only with the last block. `[2, 6]` glues onto `[1, 3]`; the others start new blocks.
- Trace 2: `[2, 3]` sits inside `[1, 10]`. Without `Math.max`, the block shrinks to `[1, 3]` and the rest of `[1, 10]` is lost.
- Trace 3: without sorting, `[5, 6]` comes first, the later intervals glue onto it, and the result `[5, 6]` loses the start at 1.
- Trace 4: for half-open meetings the end at 10 must be handled before the start at 10. The other order asks for 2 rooms instead of 1.
- Trace 5: `x[0] − y[0]` overflows for 2·10⁹ and −2·10⁹, so 2·10⁹ is sorted first. `Integer.compare` never overflows.
- Trace 6: two updates touch only four slots of `diff`; one prefix sum then gives `1 3 2 2 0`, the dry run of section 5.
- Trace 7: with size n, an update that ends at the last cell writes to `diff[n]` and crashes.
- Trace 8: sorting by start keeps the long `[1, 10)` and loses two short ones; sorting by end was optimal in all 1000 random sets, by start wrong in 116.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other built-ins the interval code uses, rebuilt or checked against a slow method.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 8 rebuilt `Comparator.comparingInt`, `Integer.compare`, the stable object sort, `merge` and `floorKey`. Here are the other built-ins the note and its practice set use, checked against the JDK (or against a slow method) on 500 random cases each.

```java
import java.util.*;                                            // collections, random

public class Day39Builtins {                                   // other built-ins Day 39 relies on, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(3939);                      // fixed seed
    static Integer myFloorKey(int[] keys, int x) { Integer b = null; for (int k : keys) if (k <= x && (b == null || k > b)) b = k; return b; } // largest key <= x, by scanning
    static Integer myCeilingKey(int[] keys, int x) { Integer b = null; for (int k : keys) if (k >= x && (b == null || k < b)) b = k; return b; } // smallest key >= x, by scanning
    static int[][] myToArray(List<int[]> l) { int[][] a = new int[l.size()][]; for (int i = 0; i < a.length; i++) a[i] = l.get(i); return a; } // List.toArray(new int[0][]): same row objects, new outer array
    static int heapRooms(int[][] m) {                          // the PriorityQueue way from section 4
        int[][] a = m.clone(); Arrays.sort(a, (x, y) -> Integer.compare(x[0], y[0])); PriorityQueue<Integer> ends = new PriorityQueue<>(); // by start; ends heap
        for (int[] x : a) { if (!ends.isEmpty() && ends.peek() <= x[0]) ends.poll(); ends.offer(x[1]); } return ends.size(); // reuse or add a room
    }
    static int slowRooms(int[][] m) { int best = 0; for (int[] x : m) { int c = 0; for (int[] y : m) if (y[0] <= x[0] && x[0] < y[1]) c++; best = Math.max(best, c); } return best; } // the peak happens at some start

    public static void main(String[] args) {                   // 500 random cases per built-in
        int packed = 0, floor = 0, ceil = 0, stable = 0, toArr = 0, heap = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            int n = 1 + rnd.nextInt(8); long[] ev = new long[2 * n]; long[][] obj = new long[2 * n][]; // events two ways
            for (int i = 0; i < n; i++) { long s = rnd.nextInt(10), e = s + 1 + rnd.nextInt(5); ev[2 * i] = s * 2 + 1; ev[2 * i + 1] = e * 2; obj[2 * i] = new long[]{s, 1}; obj[2 * i + 1] = new long[]{e, 0}; } // start type 1, end type 0
            Arrays.sort(ev); Arrays.sort(obj, (x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); // packed sort vs (time, type) sort
            boolean same = true; for (int i = 0; i < 2 * n; i++) if ((ev[i] >> 1) != obj[i][0] || (ev[i] & 1) != obj[i][1]) same = false; if (same) packed++; // Arrays.sort(long[]) on packed events
            TreeMap<Integer, Integer> tm = new TreeMap<>(); int[] keys = new int[1 + rnd.nextInt(6)]; for (int i = 0; i < keys.length; i++) { keys[i] = rnd.nextInt(30); tm.put(keys[i], i); } int x = rnd.nextInt(34) - 2; // keys and a probe
            if (Objects.equals(tm.floorKey(x), myFloorKey(keys, x))) floor++; if (Objects.equals(tm.ceilingKey(x), myCeilingKey(keys, x))) ceil++; // floorKey, ceilingKey
            int[][] rows = new int[2 + rnd.nextInt(8)][]; for (int i = 0; i < rows.length; i++) rows[i] = new int[]{rnd.nextInt(3), i}; int[][] sorted = rows.clone(); Arrays.sort(sorted, Comparator.comparingInt(r -> r[0])); // key 0..2, original position kept in r[1]
            boolean st = true; for (int i = 1; i < sorted.length; i++) if (sorted[i - 1][0] == sorted[i][0] && sorted[i - 1][1] > sorted[i][1]) st = false; if (st) stable++; // equal keys keep their order
            List<int[]> l = new ArrayList<>(Arrays.asList(rows)); int[][] j1 = l.toArray(new int[0][]), j2 = myToArray(l); boolean ta = j1.length == j2.length; for (int i = 0; i < j1.length && ta; i++) if (j1[i] != j2[i]) ta = false; if (ta) toArr++; // toArray: same row objects
            int[][] m = new int[1 + rnd.nextInt(8)][]; for (int i = 0; i < m.length; i++) { int s = rnd.nextInt(10); m[i] = new int[]{s, s + 1 + rnd.nextInt(5)}; } if (heapRooms(m) == slowRooms(m)) heap++; // PriorityQueue rooms
        }
        System.out.println("Arrays.sort(long[]) on time*2+type = sort by (time, type): " + packed + "/" + T); // results
        System.out.println("TreeMap.floorKey: " + floor + "/" + T); // results
        System.out.println("TreeMap.ceilingKey: " + ceil + "/" + T); // results
        System.out.println("Arrays.sort(objects) is stable: " + stable + "/" + T); // results
        System.out.println("List.toArray(new int[0][]): " + toArr + "/" + T); // results
        System.out.println("PriorityQueue rooms = slow peak count: " + heap + "/" + T); // results
        TreeMap<Integer, Integer> d = new TreeMap<>(); d.merge(5, 1, Integer::sum); d.merge(5, -1, Integer::sum); // +1 and -1 at the same time
        System.out.println("TreeMap after +1 and -1 at time 5 with Integer::sum: " + d + " (the key stays with 0; it is only removed if the function returns null)"); // demo
    }
}
```
```text
Arrays.sort(long[]) on time*2+type = sort by (time, type): 500/500
TreeMap.floorKey: 500/500
TreeMap.ceilingKey: 500/500
Arrays.sort(objects) is stable: 500/500
List.toArray(new int[0][]): 500/500
PriorityQueue rooms = slow peak count: 500/500
TreeMap after +1 and -1 at time 5 with Integer::sum: {5=0} (the key stays with 0; it is only removed if the function returns null)
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.sort(long[])` on `time × 2 + type` | Dual-Pivot Quicksort on plain numbers; the low bit puts ends (0) before starts (1) at equal times | O(n log n) | O(log n) |
| `TreeMap.floorKey(x)` / `ceilingKey(x)` | walks down the red-black tree remembering the best candidate | O(log n) | O(1) |
| `Arrays.sort(T[], cmp)` | TimSort: stable, equal keys keep their input order | O(n log n) | O(n) |
| `list.toArray(new int[0][])` | a new outer array holding the same row objects | O(n) | O(n) |
| `PriorityQueue` of end times | binary heap: `peek` O(1), `offer`/`poll` O(log n) | O(n log n) total | O(n) |
| `TreeMap.merge(k, v, Integer::sum)` | adds into the existing value; a result of 0 stays as a key | O(log n) | O(1) |

**Worth remembering:** after `+1` and `−1` at the same time, the `TreeMap` still holds `5=0`. That is harmless for a sweep (it adds 0), but if you count keys, remove zeros yourself.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that intervals and sweep line becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Merge Intervals (56), Insert Interval (57), Meeting Rooms I and II (252, 253).
- Non-overlapping Intervals (435), Minimum Number of Arrows to Burst Balloons (452), Interval List Intersections (986).
- Car Pooling (1094), Corporate Flight Bookings (1109), Range Addition (370).
- My Calendar I and II (729, 731), Employee Free Time (759), The Skyline Problem (218).

**Practice:** solve [day-39-practice-problems.md](day-39-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Overlap (half-open): `a.s < b.e && b.s < a.e`. Decide closed vs half-open first.
- Merge: sort by start, extend the last block with `max` of ends.
- Insert: copy before, absorb overlaps, copy after. O(n), no sort.
- Rooms: sweep sorted starts/ends (ends first on ties) or a min-heap of ends. Peak running count = answer.
- Difference array: `diff[l] += v; diff[r + 1] -= v;` prefix sum at the end. Size n + 1. Offline only.
- Huge coordinates: `TreeMap` events or coordinate compression.
- Max non-overlapping: greedy by **end**.
- Comparators: `Integer.compare` / `Comparator.comparingInt`, never subtraction.

---

**Next:** [Day 40, advanced DP patterns](day-40-advanced-dp.md): LIS in O(n log n), interval DP, bitmask DP and DP on trees.
