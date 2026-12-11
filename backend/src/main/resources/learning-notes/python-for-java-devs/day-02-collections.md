# Python Day 2: Collections (list, dict, set, tuple) with Internals and Big-O

**Goal:** use Python's four core collections the way you use ArrayList, HashMap, HashSet and records in Java, know what each one looks like in memory, know the cost of every common operation, and meet the helpers (deque, heapq, Counter, defaultdict, bisect) that replace ArrayDeque, PriorityQueue, merge counting, computeIfAbsent and TreeMap lookups.

**Facts used today (from official docs, read without saving):**
- **Python docs, Built-in Types:** list is a mutable sequence; tuple is an immutable sequence; dict is a mapping whose keys must be hashable, and since Python 3.7 a dict keeps insertion order; set and frozenset hold distinct hashable objects; `list.sort()` is stable and sorts in place, `sorted()` returns a new list.
- **Python docs, collections, heapq and bisect modules:** `deque` gives O(1) appends and pops at both ends (`list.pop(0)` and `list.insert(0, x)` move every element); `heapq` is a min-heap on a plain list where `heap[0]` is the smallest; `bisect` keeps a sorted list searchable in O(log n) but `insort` still costs O(n) for the insert.
- **Python wiki, TimeComplexity page (CPython):** list append, pop at the end and index are O(1); insert and pop at other positions are O(n); `x in list` is O(n); dict and set get, set and `in` are O(1) on average, O(n) in the worst case.

**How this note was verified:** every Python block was run with python3 (standard library only) and its real output is shown. Every Java equivalent was compiled with JDK 21. The memory numbers come from `sys.getsizeof` on the CPython 3.13 build on this box (64-bit); other builds can differ.

**Read this with:** [Java Day 16](../java-dsa/day-16-hashing-hashmap-hashset.md) (Java HashMap and HashSet), [Java Day 17](../java-dsa/day-17-stacks-and-queues.md) (stacks and queues), [Java Day 12](../java-dsa/day-12-big-o-notation.md) (Big-O).

## 1. The map from Java collections to Python
> **In one line:** four built-ins cover most needs, and the collections, heapq and bisect modules cover the rest.
>
> **Picture:** moving house: each Java box has a Python shelf with a shorter label.

| Java | Python | Notes |
|---|---|---|
| ArrayList | list | dynamic array of references |
| List.of(...) or a record | tuple | immutable; hashable if its items are |
| LinkedHashMap | dict | hash table that keeps insertion order |
| HashMap | dict | Python has no unordered map; dict is ordered |
| HashSet | set | unordered; frozenset is the immutable one |
| ArrayDeque | collections.deque | O(1) at both ends |
| PriorityQueue | heapq on a list | min-heap functions, not a class |
| map.merge(k, 1, Integer::sum) | collections.Counter | counting in one line |
| map.computeIfAbsent(k, x -> new ArrayList<>()) | collections.defaultdict(list) | auto-creates missing values |
| TreeMap, TreeSet | no built-in; sorted list plus bisect | third-party sortedcontainers exists |
| int[] | list, or array.array for compact numbers | numpy for maths (Day 10) |

## 2. list: a growable array of references
> **In one line:** a Python list is Java ArrayList<Object>: a contiguous array of pointers that over-allocates so append is O(1) on average.
>
> **Picture:** a row of numbered lockers, each holding a ticket that says where the real item is stored.

The list stores pointers, not values, so one list can hold mixed types. When it is full, CPython allocates a bigger block with some spare room (about 1/8 extra plus a little), copies the pointers and keeps going. That makes `append` amortised O(1), exactly like ArrayList growing by 1.5 times. The block below watches the size in bytes jump: each jump is a reallocation; each pointer is 8 bytes.

**Python:**

```python
import sys
items, last = [], None
for i in range(40):
    size = sys.getsizeof(items)
    if size != last:
        print(f"len={len(items):2d} bytes={size} capacity={(size - 56) // 8}")
        last = size
    items.append(i)
```

**Output:**

```text
len= 0 bytes=56 capacity=0
len= 1 bytes=88 capacity=4
len= 5 bytes=120 capacity=8
len= 9 bytes=184 capacity=16
len=17 bytes=248 capacity=24
len=25 bytes=312 capacity=32
len=33 bytes=376 capacity=40
```

**Java equivalent:**

```java
List<Object> items = new ArrayList<>(); // default capacity 10 after the first add
for (int i = 0; i < 40; i++) items.add(i); // grows by about 1.5 times when full
items.add("mixed"); // List<Object> can hold mixed types, like a Python list
System.out.println(items.size()); // 41
```

## 3. list operations and their cost
> **In one line:** the end of a list is cheap, the front and the middle are expensive, and in is a linear scan.
>
> **Picture:** a stack of plates: adding or taking the top plate is instant; pulling one from the bottom moves all the others.

`append` and `pop()` are O(1); `insert(0, x)` and `pop(0)` shift every element, O(n). `x in items` and `items.index(x)` scan, O(n). Slicing copies, O(k). `sort` is Timsort, O(n log n), stable, and O(n) on already sorted data. Negative indexes and slices work on lists as on strings.

**Python:**

```python
a = [5, 3, 8]
a.append(1); a.insert(0, 9)
print(a)
print(a.pop(), a.pop(0), a)   # pop() takes 1, pop(0) takes 9
print(8 in a, a.index(8), a[-1], a[1:])
a.extend([7, 7]); print(a, a.count(7))
a.sort(); print(a)
a.sort(reverse=True); print(a)
del a[0]; print(a, len(a))
```

**Output:**

```text
[9, 5, 3, 8, 1]
1 9 [5, 3, 8]
True 2 8 [3, 8]
[5, 3, 8, 7, 7] 2
[3, 5, 7, 7, 8]
[8, 7, 7, 5, 3]
[7, 7, 5, 3] 4
```

**Java equivalent:**

```java
List<Integer> a = new ArrayList<>(List.of(5, 3, 8)); // mutable list
a.add(1); a.add(0, 9); // append and insert at the front, O(n)
int last = a.remove(a.size() - 1); // pop(), O(1)
int first = a.remove(0); // pop(0), O(n)
System.out.println(a.contains(8) + " " + a.indexOf(8)); // linear scans
Collections.sort(a); // stable merge sort (TimSort for objects)
a.sort(Comparator.reverseOrder()); // reverse=True
System.out.println(a + " " + last + " " + first); // [8, 5, 3] 1 9
```

## 4. Copying and the shared-row trap
> **In one line:** b = a shares the list, a[:] makes a shallow copy, and [[0] * 3] * 3 builds three names for one row.
>
> **Picture:** photocopying a page of addresses copies the addresses, not the houses.

Assignment never copies. `a[:]`, `list(a)` and `a.copy()` make a shallow copy: a new outer list whose slots point to the same inner objects. `copy.deepcopy` copies all the way down. The classic grid bug: `[[0] * 3] * 3` repeats one inner list three times, so changing one cell changes a whole column. Build grids with a comprehension.

**Python:**

```python
import copy
a = [[1, 2], [3, 4]]
shallow = a[:]
deep = copy.deepcopy(a)
a[0].append(99)
print(shallow[0], deep[0])
bad = [[0] * 3] * 3
bad[0][0] = 1
print(bad)
good = [[0] * 3 for _ in range(3)]
good[0][0] = 1
print(good)
```

**Output:**

```text
[1, 2, 99] [1, 2]
[[1, 0, 0], [1, 0, 0], [1, 0, 0]]
[[1, 0, 0], [0, 0, 0], [0, 0, 0]]
```

**Java equivalent:**

```java
int[][] good = new int[3][3]; // Java allocates separate rows
good[0][0] = 1; // only one cell changes
int[] row = new int[3]; // one row object
int[][] bad = {row, row, row}; // three references to the same row, like [[0] * 3] * 3
bad[0][0] = 1; // changes "every" row
System.out.println(Arrays.deepToString(good) + " " + Arrays.deepToString(bad)); // shows the difference
```

## 5. tuple: an immutable record you can use as a key
> **In one line:** a tuple is a fixed, read-only sequence; because it can be hashed, it is the natural composite dict key.
>
> **Picture:** a sealed envelope with several cards inside: you can read them and file the envelope, but not swap the cards.

Use tuples for fixed groups like a point `(x, y)` or a return pair. A tuple of hashable items is hashable, so `(row, col)` works as a dict or set key; in Java you would write `record Cell(int r, int c)` to get equals and hashCode. A one-item tuple needs a comma: `(5,)`. Tuples compare item by item, which makes them great sort keys.

**Python:**

```python
p = (3, 4)
x, y = p
print(x, y, p[0], len(p))
seen = {(0, 0), (0, 1)}
print((0, 1) in seen)
print(type((5)).__name__, type((5,)).__name__)
print((1, "b") < (1, "c") < (2, "a"))
try:
    p[0] = 9
except TypeError as e:
    print("TypeError:", e)
try:
    {[1, 2]: "x"}
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
3 4 3 2
True
int tuple
True
TypeError: 'tuple' object does not support item assignment
TypeError: unhashable type: 'list'
```

**Java equivalent:**

```java
record Cell(int r, int c) {} // equals and hashCode for free, like a tuple key
Set<Cell> seen = new HashSet<>(Set.of(new Cell(0, 0), new Cell(0, 1))); // set of composite keys
System.out.println(seen.contains(new Cell(0, 1))); // true: value equality
List<Integer> fixed = List.of(3, 4); // immutable list, close to a tuple
try { fixed.set(0, 9); } // not allowed
catch (UnsupportedOperationException e) { System.out.println("immutable"); } // like TypeError
```

## 6. dict: an ordered hash table
> **In one line:** dict maps hashable keys to values with O(1) average get and put, and remembers insertion order.
>
> **Picture:** a coat check: hand over a coat, get a numbered ticket, and the attendant walks straight to that hook.

`d[k]` raises `KeyError` for a missing key (Java `get` returns null); use `d.get(k, default)` for the Java-like behaviour. `in` checks keys. Iterating gives keys in insertion order; `items()` gives pairs. Deleting and re-adding a key moves it to the end. Changing the size of a dict while looping over it raises `RuntimeError` (Java: `ConcurrentModificationException`).

**Python:**

```python
ages = {"ravi": 30, "anu": 25}
ages["meena"] = 41
print(ages["ravi"], ages.get("zoe"), ages.get("zoe", 0))
print("anu" in ages, len(ages))
for name, age in ages.items():
    print(name, age)
del ages["ravi"]; ages["ravi"] = 31
print(list(ages))
try:
    ages["zoe"]
except KeyError as e:
    print("KeyError:", e)
try:
    for k in ages:
        ages[k + "!"] = 0
except RuntimeError as e:
    print("RuntimeError:", e)
```

**Output:**

```text
30 None 0
True 3
ravi 30
anu 25
meena 41
['anu', 'meena', 'ravi']
KeyError: 'zoe'
RuntimeError: dictionary changed size during iteration
```

**Java equivalent:**

```java
Map<String, Integer> ages = new LinkedHashMap<>(); // keeps insertion order, like dict
ages.put("ravi", 30); ages.put("anu", 25); ages.put("meena", 41); // three entries
System.out.println(ages.get("ravi") + " " + ages.get("zoe") + " " + ages.getOrDefault("zoe", 0)); // 30 null 0
for (Map.Entry<String, Integer> e : ages.entrySet()) System.out.println(e.getKey() + " " + e.getValue()); // items()
ages.remove("ravi"); ages.put("ravi", 31); // moves ravi to the end
System.out.println(ages.keySet()); // [anu, meena, ravi]
```

## 7. How a dict works inside
> **In one line:** CPython keeps a compact array of entries in insertion order plus a separate sparse index table that maps hash slots to entry positions.
>
> **Picture:** a library with books shelved in arrival order and a card catalogue that tells you which shelf position to go to.

Each key is hashed with `hash()`. The low bits of the hash pick a slot in the index table; if it is taken, CPython probes other slots (open addressing, not Java's linked lists or trees). The slot holds the position of the entry in the dense entries array, which is why order is kept for free. The table grows when it is about two-thirds full. Strings hash differently in each run (hash randomisation), so never print `hash("text")` and expect the same value next time; small ints hash to themselves.

**Python:**

```python
print(hash(1), hash(2), hash(-1), hash(-2))
print(hash((1, 2)) == hash((1, 2)))
class Key:
    def __init__(self, v): self.v = v
    def __hash__(self): return 7            # every key collides
    def __eq__(self, o): return self.v == o.v
d = {Key(i): i for i in range(5)}
print(d[Key(3)], len(d))                    # still correct, just slower
```

**Output:**

```text
1 2 -2 -2
True
3 5
```

**Java equivalent:**

```java
System.out.println(Integer.valueOf(1).hashCode() + " " + Integer.valueOf(-2).hashCode()); // ints hash to themselves in Java too
record Pair(int a, int b) {} // a record gets a value-based hashCode
System.out.println(new Pair(1, 2).hashCode() == new Pair(1, 2).hashCode()); // true
Map<Object, Integer> d = new HashMap<>(); // Java chains colliding keys in a bucket
for (int i = 0; i < 5; i++) d.put("k" + i, i); // five entries
System.out.println(d.get("k3") + " " + d.size()); // 3 5
```

Note: `hash(-1)` is `-2` in CPython because `-1` is reserved internally as an error signal; a fun trap, harmless in practice.

## 8. set: unique items with maths operators
> **In one line:** a set is a dict with keys only: O(1) average membership, plus union, intersection and difference as operators.
>
> **Picture:** a guest list at the door: each name is on it once, and checking a name is instant.

`{}` is an empty dict, not a set; write `set()`. Set operators: `|` union, `&` intersection, `-` difference, `^` symmetric difference. `frozenset` is immutable and hashable, so it can be a dict key. Sets of strings print in a different order on every run (hash randomisation), so sort them before printing.

**Python:**

```python
a = {1, 2, 3, 4}
b = {3, 4, 5}
print(a | b, a & b, a - b, a ^ b)
a.add(9); a.discard(42); a.remove(1)
print(sorted(a), 3 in a)
print(type({}).__name__, type(set()).__name__)
words = ["kiwi", "fig", "kiwi", "apple"]
print(sorted(set(words)), len(set(words)))
print({frozenset({1, 2}): "pair"}[frozenset({2, 1})])
```

**Output:**

```text
{1, 2, 3, 4, 5} {3, 4} {1, 2} {1, 2, 5}
[2, 3, 4, 9] True
dict set
['apple', 'fig', 'kiwi'] 3
pair
```

**Java equivalent:**

```java
Set<Integer> a = new HashSet<>(Set.of(1, 2, 3, 4)); // mutable set
Set<Integer> b = Set.of(3, 4, 5); // immutable set
Set<Integer> union = new HashSet<>(a); union.addAll(b); // a | b
Set<Integer> inter = new HashSet<>(a); inter.retainAll(b); // a & b
Set<Integer> diff = new HashSet<>(a); diff.removeAll(b); // a - b
System.out.println(union + " " + inter + " " + diff); // Java needs a copy for each
```

## 9. Counter and defaultdict: counting and grouping in one line
> **In one line:** Counter counts hashable items; defaultdict creates a missing value on first access.
>
> **Picture:** a tally sheet that adds a new row the first time it sees a name.

`Counter(iterable)` builds counts; `most_common(k)` returns the top k with ties kept in first-seen order; missing keys read as 0. `defaultdict(list)` gives grouping without `if key not in d`. Both are dict subclasses.

**Python:**

```python
from collections import Counter, defaultdict
c = Counter("mississippi")
print(c.most_common(2), c["s"], c["z"])
groups = defaultdict(list)
for w in ["eat", "tea", "tan", "ate", "nat"]:
    groups["".join(sorted(w))].append(w)
print(dict(groups))
c.update("sss"); print(c["s"])
```

**Output:**

```text
[('i', 4), ('s', 4)] 4 0
{'aet': ['eat', 'tea', 'ate'], 'ant': ['tan', 'nat']}
7
```

**Java equivalent:**

```java
Map<Character, Integer> c = new HashMap<>(); // counting by hand
for (char ch : "mississippi".toCharArray()) c.merge(ch, 1, Integer::sum); // merge adds 1
Map<String, List<String>> groups = new LinkedHashMap<>(); // grouping
for (String w : List.of("eat", "tea", "tan", "ate", "nat")) { // each word
    char[] k = w.toCharArray(); Arrays.sort(k); // the sorted letters are the key
    groups.computeIfAbsent(new String(k), x -> new ArrayList<>()).add(w); // like defaultdict(list)
} // end loop
System.out.println(c.get('s') + " " + groups); // 4 {aet=[eat, tea, ate], ant=[tan, nat]}
```

## 10. deque: the ArrayDeque of Python
> **In one line:** collections.deque is a double-ended queue with O(1) appends and pops at both ends; use it for BFS and sliding windows.
>
> **Picture:** a train with doors at both ends: people get on or off at either end without anyone shuffling.

CPython builds a deque from linked blocks of 64 slots, so both ends are cheap. Indexing the middle is O(n). `maxlen` keeps only the last n items: a ready-made ring buffer. Never use `list.pop(0)` as a queue in a loop; that is O(n) per pop and O(n^2) overall.

**Python:**

```python
from collections import deque
q = deque([1, 2, 3])
q.append(4); q.appendleft(0)
print(q)
print(q.popleft(), q.pop(), q)
last3 = deque(maxlen=3)
for x in range(6):
    last3.append(x)
print(list(last3))
q.rotate(1); print(q)
```

**Output:**

```text
deque([0, 1, 2, 3, 4])
0 4 deque([1, 2, 3])
[3, 4, 5]
deque([3, 1, 2])
```

**Java equivalent:**

```java
Deque<Integer> q = new ArrayDeque<>(List.of(1, 2, 3)); // array-backed double-ended queue
q.addLast(4); q.addFirst(0); // both ends O(1)
System.out.println(q.pollFirst() + " " + q.pollLast() + " " + q); // 0 4 [1, 2, 3]
```

## 11. heapq: PriorityQueue as functions on a list
> **In one line:** heapq keeps a plain list in min-heap order; heap[0] is always the smallest.
>
> **Picture:** a tournament ladder where the champion always sits on top and a new arrival climbs only a few rungs.

`heappush` and `heappop` are O(log n); `heapify` is O(n). For a max-heap push negated numbers (Java: `Comparator.reverseOrder()`). Push tuples `(priority, tie_breaker, item)` to order by several fields. `nlargest` and `nsmallest` give the top k in O(n log k).

**Python:**

```python
import heapq
h = []
for x in [5, 1, 8, 3]:
    heapq.heappush(h, x)
print(h[0], [heapq.heappop(h) for _ in range(len(h))])
mx = [-x for x in [5, 1, 8, 3]]; heapq.heapify(mx)
print(-heapq.heappop(mx))
tasks = [(2, "write"), (1, "plan"), (2, "test")]
heapq.heapify(tasks)
print([heapq.heappop(tasks)[1] for _ in range(3)])
print(heapq.nlargest(2, [5, 1, 8, 3]))
```

**Output:**

```text
1 [1, 3, 5, 8]
8
['plan', 'test', 'write']
[8, 5]
```

**Java equivalent:**

```java
PriorityQueue<Integer> h = new PriorityQueue<>(List.of(5, 1, 8, 3)); // min-heap
System.out.println(h.peek()); // 1, like h[0]
PriorityQueue<Integer> mx = new PriorityQueue<>(Comparator.reverseOrder()); // a real max-heap
mx.addAll(List.of(5, 1, 8, 3)); // add all
System.out.println(mx.poll()); // 8, no negation needed in Java
```

## 12. bisect: binary search on a sorted list (the TreeMap gap)
> **In one line:** bisect finds insert positions in O(log n); insort keeps the list sorted but pays O(n) to insert.
>
> **Picture:** a dictionary on a shelf: open it in the middle, then halve again, to find where a word belongs.

`bisect_left(a, x)` is the first index with `a[i] >= x`; `bisect_right(a, x)` is the first with `a[i] > x`. Their difference counts copies of x, and `bisect_right(a, hi) - bisect_left(a, lo)` counts values in `[lo, hi]`. Python has no built-in balanced tree, so for many inserts plus ordered queries, think about another design or the third-party `sortedcontainers` package.

**Python:**

```python
import bisect
a = [1, 3, 3, 3, 7, 9]
print(bisect.bisect_left(a, 3), bisect.bisect_right(a, 3))
print(bisect.bisect_right(a, 7) - bisect.bisect_left(a, 2))
bisect.insort(a, 4); print(a)
i = bisect.bisect_left(a, 8)
print(a[i] if i < len(a) else None)        # ceiling of 8
```

**Output:**

```text
1 4
4
[1, 3, 3, 3, 4, 7, 9]
9
```

**Java equivalent:**

```java
int[] a = {1, 3, 3, 3, 7, 9}; // sorted array
System.out.println(Arrays.binarySearch(a, 7)); // 4, but any matching index for duplicates
TreeMap<Integer, Integer> tm = new TreeMap<>(); // the tree Python lacks
for (int x : a) tm.merge(x, 1, Integer::sum); // counts per value
System.out.println(tm.ceilingKey(8) + " " + tm.floorKey(8)); // 9 7, each O(log n)
```

## 13. Sorting with keys
> **In one line:** sorted() and list.sort() take a key function and reverse flag; tuples in the key give multi-level ordering.
>
> **Picture:** lining up a class by height, and within the same height, by name.

The key is computed once per element (decorate, sort, undecorate). Sorting is stable, so you can sort by the secondary field first, then by the primary. Negate a number in the key to sort it descending while another field stays ascending. Java uses `Comparator.comparing(...).thenComparing(...)`.

**Python:**

```python
people = [("anu", 25), ("ravi", 30), ("bala", 25), ("cara", 30)]
print(sorted(people, key=lambda p: p[1]))
print(sorted(people, key=lambda p: (-p[1], p[0])))
words = ["Banana", "apple", "cherry"]
print(sorted(words), sorted(words, key=str.lower))
print(sorted([3, 1, 2], reverse=True))
```

**Output:**

```text
[('anu', 25), ('bala', 25), ('ravi', 30), ('cara', 30)]
[('cara', 30), ('ravi', 30), ('anu', 25), ('bala', 25)]
['Banana', 'apple', 'cherry'] ['apple', 'Banana', 'cherry']
[3, 2, 1]
```

**Java equivalent:**

```java
record P(String name, int age) {} // a person
List<P> people = new ArrayList<>(List.of(new P("anu", 25), new P("ravi", 30), new P("bala", 25), new P("cara", 30))); // data
people.sort(Comparator.comparingInt(P::age).reversed().thenComparing(P::name)); // age desc, then name
System.out.println(people); // cara 30, ravi 30, anu 25, bala 25 (as records)
List<String> words = new ArrayList<>(List.of("Banana", "apple", "cherry")); // mixed case
words.sort(String.CASE_INSENSITIVE_ORDER); // key=str.lower
System.out.println(words); // [apple, Banana, cherry]
```

## 14. The Big-O cheat table
> **In one line:** learn this table and most Python performance questions answer themselves.
>
> **Picture:** a price list taped to the fridge: check it before you buy.

| Operation | list | dict | set | deque | Java equivalent |
|---|---|---|---|---|---|
| add at end | O(1) amortised | O(1) average | O(1) average | O(1) | ArrayList.add, HashMap.put |
| add at front | O(n) | not applicable | not applicable | O(1) | ArrayDeque.addFirst |
| remove at end | O(1) | popitem O(1) | pop O(1) | O(1) | remove(size - 1) |
| remove at front | O(n) | not applicable | not applicable | O(1) | ArrayDeque.pollFirst |
| get by index | O(1) | not applicable | not applicable | O(n) in the middle | ArrayList.get |
| get by key | not applicable | O(1) average | not applicable | not applicable | HashMap.get |
| x in c | O(n) | O(1) average | O(1) average | O(n) | contains |
| len(c) | O(1) | O(1) | O(1) | O(1) | size() |
| iterate | O(n) | O(n) | O(n) | O(n) | for-each |
| sort | O(n log n) | sorted(d) O(n log n) | sorted(s) O(n log n) | not applicable | Collections.sort |
| copy | O(n) | O(n) | O(n) | O(n) | new ArrayList<>(x) |
| min or max | O(n) | O(n) | O(n) | O(n) | Collections.min |

Heaps: push and pop O(log n), peek O(1), heapify O(n). Bisect: search O(log n), insort O(n). Worst case for dict and set is O(n) when every key collides, as section 7 showed.

## 15. Inside CPython: list is a dynamic array with over-allocation
> **In one line:** a list stores pointers in one contiguous block with spare capacity; append is O(1) on average because the block grows by about 12.5% plus a little each time it fills up.
>
> **Picture:** a bus that is replaced by a slightly bigger bus only when every seat is taken.

CPython's `list_resize` keeps `allocated` (capacity) and `size`. When an append needs more room it computes `new_allocated = (newsize + (newsize >> 3) + 6) & ~3`, a growth of about 1/8 plus a constant (Java's `ArrayList` grows by 1/2). Copying everything on a resize is O(n), but resizes are rare enough that a long run of appends averages O(1) each (amortised). The block below simulates the rule and compares it with the real capacity, which can be read from `sys.getsizeof` (8 bytes per slot on a 64-bit build).

| Operation | Cost | Why (from the layout) |
|---|---|---|
| `xs[i]`, `xs[i] = v`, `len(xs)` | O(1) | direct slot address; size is stored |
| `xs.append(v)`, `xs.pop()` | O(1) amortised | spare capacity at the end |
| `xs.insert(0, v)`, `xs.pop(0)` | O(n) | every pointer shifts one slot |
| `v in xs`, `xs.index(v)`, `xs.remove(v)` | O(n) | linear scan with `==` |
| `xs[a:b]` | O(b - a) | copies the pointers into a new list |
| `xs.sort()` | O(n log n) | Timsort, stable |

**Python:**

```python
import sys
EMPTY, PTR = sys.getsizeof([]), 8
def real_capacity(xs):
    return (sys.getsizeof(xs) - EMPTY) // PTR
def simulate(n_appends):
    size, allocated, caps = 0, 0, []
    for _ in range(n_appends):
        newsize = size + 1
        if not (allocated >= newsize and newsize >= (allocated >> 1)):
            new_allocated = (newsize + (newsize >> 3) + 6) & ~3
            if newsize - size > new_allocated - newsize:
                new_allocated = (newsize + 3) & ~3
            allocated = new_allocated
        size = newsize
        caps.append(allocated)
    return caps
xs, real = [], []
for i in range(40):
    xs.append(i)
    real.append(real_capacity(xs))
print(sorted(set(real)))
print(real == simulate(40))
```

**Output:**

```text
[4, 8, 16, 24, 32, 40]
True
```

**Java equivalent:**

```java
List<Integer> xs = new ArrayList<>(); // backed by Object[] elementData
for (int i = 0; i < 40; i++) xs.add(i); // grows by oldCapacity >> 1 (50%) when full
System.out.println(xs.size()); // 40; capacity is hidden, but the growth rule is newCapacity = old + old / 2
```

The capacity jumps (4, 8, 16, 24, 32, 40 for the first forty appends) are where a resize copies the whole array. The total copying stays proportional to the number of appends, which is what "amortised O(1)" means.

## 16. Inside CPython: probing, deletion and resizing in a dict
> **In one line:** a dict finds a key by jumping through a pseudo-random sequence of slots driven by the hash, marks deleted slots with a dummy so later lookups keep probing, and resizes when two-thirds full.
>
> **Picture:** looking for a parking space by following a fixed route through the car park that depends on your number plate.

Section 7 showed the two arrays (sparse indices plus dense entries). The probe order is `j = (5 * j + 1 + perturb) % size`, with `perturb` starting as the hash and shifted right by 5 bits each step, so all hash bits eventually matter. Deleting a key cannot simply empty its slot, or keys inserted after a collision would become unreachable, so the slot becomes a DUMMY marker. The simulation below follows that design with int keys (whose hash is the int itself, so the run repeats exactly).

| Operation | Average | Worst case | Note |
|---|---|---|---|
| `d[k]`, `k in d`, `d[k] = v` | O(1) | O(n) | worst case only with many colliding hashes |
| `del d[k]` | O(1) | O(n) | leaves a dummy slot |
| iteration | O(n) | O(n) | walks the dense entries array, so it follows insertion order |
| resize | O(n) | O(n) | rare; amortised into inserts |

**Python:**

```python
DUMMY = object()
class TinyDict:
    def __init__(self, size=8):
        self.size, self.slots, self.entries = size, [None] * size, []
    def _probe(self, key):
        h = hash(key)
        perturb, j = h, h % self.size
        while True:
            yield j
            perturb >>= 5
            j = (5 * j + 1 + perturb) % self.size
    def put(self, key, value):
        if (len(self.entries) + 1) * 3 > self.size * 2:
            self._resize()
        free = None
        for j in self._probe(key):
            s = self.slots[j]
            if s is None:
                j = free if free is not None else j
                self.slots[j] = len(self.entries)
                self.entries.append([key, value])
                return
            if s is DUMMY:
                free = j if free is None else free
            elif self.entries[s][0] == key:
                self.entries[s][1] = value
                return
    def get(self, key):
        for j in self._probe(key):
            s = self.slots[j]
            if s is None:
                raise KeyError(key)
            if s is not DUMMY and self.entries[s][0] == key:
                return self.entries[s][1]
    def delete(self, key):
        for j in self._probe(key):
            s = self.slots[j]
            if s is None:
                raise KeyError(key)
            if s is not DUMMY and self.entries[s][0] == key:
                self.slots[j], self.entries[s][0] = DUMMY, DUMMY
                return
    def _resize(self):
        live = [e for e in self.entries if e[0] is not DUMMY]
        self.__init__(self.size * 2)
        for k, v in live:
            self.put(k, v)
d = TinyDict()
for k in (8, 16, 3, 24):
    d.put(k, str(k))
d.delete(16)
print(d.get(24), d.size, [k for k, _ in d.entries if k is not DUMMY])
for k in range(100, 110):
    d.put(k, k)
print(d.size, d.get(105), d.get(8))
```

**Output:**

```text
24 8 [8, 3, 24]
32 105 8
```

**Java equivalent:**

```java
Map<Integer, String> d = new HashMap<>(); // buckets of linked nodes, treeified after 8 collisions
for (int k : new int[] {8, 16, 3, 24}) d.put(k, String.valueOf(k)); // resize at 0.75 load factor
d.remove(16); // a node is unlinked; no dummy needed with chaining
System.out.println(d.get(24) + " " + d.keySet()); // 24 [3, 24, 8] (HashMap order is not insertion order)
```

## 17. Dry runs: list growth, dict probing and a heap
> **In one line:** three traces generated by running the real code, so every number is what CPython actually does or what the simulation computes.
>
> **Picture:** watching a time-lapse of a building going up.

**Dry run 1: capacity while appending to an empty list**

Read `sys.getsizeof` after each append and convert bytes to slots.

| size after append | capacity | what happened |
|---|---|---|
| 1 | 4 | resize: copy 0 pointers |
| 2 | 4 | free slot used |
| 3 | 4 | free slot used |
| 4 | 4 | free slot used |
| 5 | 8 | resize: copy 4 pointers |
| 6 | 8 | free slot used |
| 7 | 8 | free slot used |
| 8 | 8 | free slot used |
| 9 | 16 | resize: copy 8 pointers |
| 10 | 16 | free slot used |
| 11 | 16 | free slot used |
| 12 | 16 | free slot used |
| 13 | 16 | free slot used |
| 14 | 16 | free slot used |
| 15 | 16 | free slot used |
| 16 | 16 | free slot used |
| 17 | 24 | resize: copy 16 pointers |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import sys
EMPTY = sys.getsizeof([])
xs, prev = [], 0
for i in range(1, 18):
    xs.append(i)
    cap = (sys.getsizeof(xs) - EMPTY) // 8
    print(f"{i} ; {cap} ; {'resize: copy ' + str(i - 1) + ' pointers' if cap != prev else 'free slot used'}")
    prev = cap
```

**Output:**

```text
1 ; 4 ; resize: copy 0 pointers
2 ; 4 ; free slot used
3 ; 4 ; free slot used
4 ; 4 ; free slot used
5 ; 8 ; resize: copy 4 pointers
6 ; 8 ; free slot used
7 ; 8 ; free slot used
8 ; 8 ; free slot used
9 ; 16 ; resize: copy 8 pointers
10 ; 16 ; free slot used
11 ; 16 ; free slot used
12 ; 16 ; free slot used
13 ; 16 ; free slot used
14 ; 16 ; free slot used
15 ; 16 ; free slot used
16 ; 16 ; free slot used
17 ; 24 ; resize: copy 16 pointers
```

**Dry run 2: probe sequence for colliding int keys in 8 slots**

Keys 8, 16 and 24 all start at slot 0 (they are multiples of 8). For hashes this small the perturbation is already 0 after one shift, so they follow the same route (0, 1, 6, 7) and each takes the first free slot on it. For large hashes the perturbation mixes in the high bits, so colliding keys follow different routes.

| key | first slot | probe order | slot used |
|---|---|---|---|
| 8 | 0 | [0, 1, 6, 7] | 0 |
| 16 | 0 | [0, 1, 6, 7] | 1 |
| 3 | 3 | [3, 0, 1, 6] | 3 |
| 24 | 0 | [0, 1, 6, 7] | 6 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
def probe(h, size=8, steps=4):
    perturb, j, out = h, h % size, []
    for _ in range(steps):
        out.append(j)
        perturb >>= 5
        j = (5 * j + 1 + perturb) % size
    return out
taken = set()
for key in (8, 16, 3, 24):
    seq = probe(key)
    slot = next(s for s in seq if s not in taken)
    taken.add(slot)
    print(f"{key} ; {key % 8} ; {seq} ; {slot}")
```

**Output:**

```text
8 ; 0 ; [0, 1, 6, 7] ; 0
16 ; 0 ; [0, 1, 6, 7] ; 1
3 ; 3 ; [3, 0, 1, 6] ; 3
24 ; 0 ; [0, 1, 6, 7] ; 6
```

**Dry run 3: heapq.heappush keeps the smallest item at index 0**

A heap is a list where `h[i] <= h[2i+1]` and `h[i] <= h[2i+2]`; a push appends and sifts up.

| step | heap list | smallest (h[0]) or popped |
|---|---|---|
| push 5 | [5] | 5 |
| push 3 | [3, 5] | 3 |
| push 8 | [3, 5, 8] | 3 |
| push 1 | [1, 3, 8, 5] | 1 |
| push 4 | [1, 3, 8, 5, 4] | 1 |
| pop | [3, 4, 8, 5] | 1 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import heapq
h = []
for x in (5, 3, 8, 1, 4):
    heapq.heappush(h, x)
    print(f"push {x} ; {h} ; {h[0]}")
smallest = heapq.heappop(h)
print(f"pop ; {h} ; {smallest}")
```

**Output:**

```text
push 5 ; [5] ; 5
push 3 ; [3, 5] ; 3
push 8 ; [3, 5, 8] ; 3
push 1 ; [1, 3, 8, 5] ; 1
push 4 ; [1, 3, 8, 5, 4] ; 1
pop ; [3, 4, 8, 5] ; 1
```

```java
PriorityQueue<Integer> pq = new PriorityQueue<>(List.of(5, 3, 8, 1, 4)); // a binary heap in an array, like heapq
System.out.println(pq.peek() + " " + pq.poll() + " " + pq.peek()); // 1 1 3
```

## 18. More corners of the collections
> **In one line:** nine behaviours that differ from java.util.
>
> **Picture:** the fine print on the box of a new appliance.

**1, 1.0 and True are the same dict key**

Equal values must have equal hashes, and `1 == 1.0 == True`, so they collide on purpose. The first key object is kept, the last value wins.

```python
d = {1: "int", 1.0: "float", True: "bool"}
print(d, len({1, 1.0, True}))
```

**Output:**

```text
{1: 'bool'} 1
```

**a += [x] changes the list in place; a = a + [x] makes a new one**

It matters when another name points at the same list.

```python
a = [1]; alias = a
a += [2]
print(alias)
a = a + [3]
print(alias, a)
```

**Output:**

```text
[1, 2]
[1, 2] [1, 2, 3]
```

**Changing a dict while iterating it raises an error**

Like Java's `ConcurrentModificationException`; iterate over a copy of the keys.

```python
d = {"a": 1, "b": 2}
try:
    for k in d:
        d[k + "!"] = 0
except RuntimeError as e:
    print("RuntimeError:", e)
for k in list(d):
    if k.endswith("!"):
        del d[k]
print(d)
```

**Output:**

```text
RuntimeError: dictionary changed size during iteration
{'a': 1, 'b': 2}
```

**Dict views are live**

`d.keys()` reflects later changes, like Java's `keySet()` view.

```python
d = {"a": 1}
ks = d.keys()
d["b"] = 2
print(ks, "b" in ks)
```

**Output:**

```text
dict_keys(['a', 'b']) True
```

**A tuple containing a list is not hashable**

Immutability is shallow; the hash needs every element to be hashable.

```python
try:
    {(1, [2]): "x"}
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
TypeError: unhashable type: 'list'
```

**sort is stable, so you can sort twice**

Sort by the secondary key first, then by the primary key.

```python
people = [("asha", 30), ("ravi", 25), ("bea", 30)]
people.sort(key=lambda p: p[0])
people.sort(key=lambda p: p[1], reverse=True)
print(people)
```

**Output:**

```text
[('asha', 30), ('bea', 30), ('ravi', 25)]
```

**Membership in a list is a scan; in a set it is a hash lookup**

Convert once if you test membership many times.

```python
import timeit
xs = list(range(10000)); s = set(xs)
t_list = timeit.timeit(lambda: 9999 in xs, number=200)
t_set = timeit.timeit(lambda: 9999 in s, number=200)
print("set is faster:", t_set < t_list)
```

**Output:**

```text
set is faster: True
```

**Negative indexes and slices never raise IndexError**

Out-of-range slices are just shorter.

```python
xs = [10, 20, 30]
print(xs[-1], xs[-2:], xs[5:], xs[::-1], xs[::2])
```

**Output:**

```text
30 [20, 30] [] [30, 20, 10] [10, 30]
```

**dict.get, setdefault and pop with defaults**

Each one replaces a Java `Map` method.

```python
d = {}
print(d.get("x", 0), d.setdefault("x", []), d, d.pop("y", "none"))
```

**Output:**

```text
0 [] {'x': []} none
```

**Java equivalent of the live view:**

```java
Map<String, Integer> d = new HashMap<>(Map.of("a", 1)); // a mutable map
Set<String> ks = d.keySet(); d.put("b", 2); // the view sees the new key
System.out.println(ks.contains("b")); // true
```

## 19. Java habits that bite in Python collections
> **In one line:** the collections look alike but the edges are different.
>
> **Picture:** two remote controls with the same buttons in different places.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| map.get(k) returns null | d[k] raises KeyError | d.get(k) or d.get(k, default) |
| new HashSet<>() as {} | {} is an empty dict | set() |
| queue.poll() on an ArrayList-like list | list.pop(0) is O(n) | collections.deque.popleft() |
| new int[3][3] | [[0] * 3] * 3 shares one row | [[0] * 3 for _ in range(3)] |
| TreeMap for ordered keys | no built-in tree | sorted list plus bisect, or sort at the end |
| PriorityQueue with a comparator | heapq has no comparator | push tuples or negate numbers |
| list as a map key with equals | TypeError: unhashable type list | convert to a tuple |
| HashMap order is random | dict keeps insertion order | rely on it, it is guaranteed |
| modify map while iterating with an iterator | RuntimeError for dicts | loop over list(d) or build a new dict |
| Arrays.asList(...).contains in a loop | x in list in a loop is O(n^2) | turn the list into a set first |
| b = a copies a reference | same in Python | a.copy(), a[:] or copy.deepcopy(a) |
| sort returns nothing | list.sort() returns None too | use sorted(a) when you need a value |

## 20. Scenarios: which collection?
> **In one line:** twenty-one situations, each with the right Python container and the Java reflex.
>
> **Picture:** choosing the right bag for each trip.

| # | Situation | Python choice | Java equivalent |
|---|---|---|---|
| 1 | BFS over a grid | deque of (r, c) tuples plus a set of seen cells | ArrayDeque of int arrays plus boolean[][] |
| 2 | Count word frequency and print top 3 | Counter(words).most_common(3) | HashMap.merge then sort entries |
| 3 | Group orders by customer | defaultdict(list) | computeIfAbsent |
| 4 | Check if any of 100,000 ids was seen | set | HashSet |
| 5 | Keep the last 100 log lines | deque(maxlen=100) | a ring buffer or ArrayDeque with manual removal |
| 6 | Process tasks by priority | heapq with (priority, seq, task) | PriorityQueue with a comparator |
| 7 | Use a grid cell as a dict key | tuple (r, c) | record Cell(int r, int c) |
| 8 | Count values in a range many times on fixed data | sort once, then bisect | sort plus binary search, or TreeMap |
| 9 | Return several values from a function | tuple | record |
| 10 | Keep a cache in least-recently-used order | dict (move to end by delete and re-insert) or OrderedDict.move_to_end | LinkedHashMap with accessOrder true |
| 11 | Remove duplicates but keep the first-seen order | list(dict.fromkeys(items)) | new ArrayList<>(new LinkedHashSet<>(items)) |
| 12 | A dict key made of a set of tags | frozenset | Set.copyOf as an immutable key |
| 13 | Many inserts at the front of a sequence | deque.appendleft | ArrayDeque.addFirst |
| 14 | Appending a million items one by one feels slow | append is amortised O(1); profile elsewhere first | preallocating an array |
| 15 | Removing items from the front of a list in a loop | collections.deque.popleft | ArrayList.remove(0) |
| 16 | Keys 1 and True overwrite each other | they are equal keys; use strings or tuples | expecting separate entries |
| 17 | Deleting matching keys while looping a dict | loop over list(d) or build a new dict | iterator.remove() |
| 18 | Need a sorted map with range queries | a sorted list with bisect, or the sortedcontainers package | TreeMap |
| 19 | Need the 10 largest scores from a million | heapq.nlargest(10, scores) | PriorityQueue of size 10 |
| 20 | Two names show the same list changing | copy with list(xs) or xs.copy() | assuming assignment copies |
| 21 | A tuple key with a list inside fails | convert the inner list to a tuple | any object works as a HashMap key |

## 21. Interview questions on today
> **In one line:** questions that check you know the costs, not just the syntax.
>
> **Picture:** a quiz at the end of a tour of the engine room.

**Q1. Why is list.append O(1) when the list sometimes has to grow?**

<details><summary>Answer</summary>

It over-allocates spare capacity, so copying happens rarely; spread over all appends the cost is constant (amortised O(1)), as with ArrayList.

</details>

**Q2. Why does a dict keep insertion order?**

<details><summary>Answer</summary>

Since 3.6 CPython stores entries in a dense array in insertion order plus a sparse index table; 3.7 made the order a language guarantee.

</details>

**Q3. Why can a list not be a dict key?**

<details><summary>Answer</summary>

Keys must be hashable and their hash must not change; a list is mutable, so it has no __hash__. Use a tuple.

</details>

**Q4. How do you build a max-heap with heapq?**

<details><summary>Answer</summary>

Push negated numbers and negate again when popping, or push (-priority, item) tuples.

</details>

**Q5. What is the cost of x in list versus x in set?**

<details><summary>Answer</summary>

O(n) for a list (scan); O(1) on average for a set (hash lookup).

</details>

**Q6. How would you replace TreeMap.floorKey?**

<details><summary>Answer</summary>

Keep a sorted list and use bisect_right(a, x) - 1; the insert is O(n), so it suits read-heavy data.

</details>

**Q7. What does [[0] * 3] * 3 create?**

<details><summary>Answer</summary>

A list with three references to the same inner list; changing one row changes all three.

</details>

**Q8. Why does sorted() accept a key and not a comparator?**

<details><summary>Answer</summary>

Keys are computed once per item and compared with normal ordering; functools.cmp_to_key exists for old-style comparators.

</details>

## 22. What to practise next
> **In one line:** solve the Day 2 set, then move to functions.
>
> **Picture:** put the new tools in the toolbox and use each once.

Practice set: [Day 2 practice problems](day-02-practice-problems.md). Previous: [Day 1](day-01-syntax-and-types.md). Next: [Day 3: functions](day-03-functions-and-comprehensions.md). Track index: [INDEX](INDEX.md).
