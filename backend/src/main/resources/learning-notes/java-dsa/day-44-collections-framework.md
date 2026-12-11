# Day 44: The Collections Framework, the Full Map (List, Set, Map, Queue, internals, equals/hashCode, Comparable vs Comparator)

## 1. Simple explanation
> **In one line:** the Collections Framework is Java's set of ready-made containers. **List** keeps order and allows duplicates, **Set** keeps one of each, **Map** looks things up by key, and **Queue/Deque** serves things from the ends. Each comes in a few implementations with different speed trade-offs.
>
> **Picture:** the storage at home. A **List** is a numbered shelf (item 0, item 1, ...; the same mug can appear twice). A **Set** is a coin collection (one of each coin). A **Map** is a set of labelled drawers (label → contents). A **Queue** is the line at a ticket counter, and a **Deque** is a line where people can also join or leave at the back.

You've used most of these in Days 16, 17, 23 and 24. Today puts them on **one map**, explains how each works inside, and covers the rules that make or break them: `equals`/`hashCode`, `Comparable`/`Comparator`, and fail-fast iteration.

| You need... | Pick | Why |
|---|---|---|
| A resizable array, fast `get(i)` | `ArrayList` | O(1) index access, cache-friendly |
| Fast "have I seen it?" | `HashSet` | O(1) average `contains` |
| Key → value lookup | `HashMap` | O(1) average `get`/`put` |
| Keys in sorted order, floor/ceiling | `TreeMap` / `TreeSet` | O(log n), a red-black tree |
| Insertion (or access) order kept | `LinkedHashMap` / `LinkedHashSet` | a hash table plus a linked list |
| A stack or a queue | `ArrayDeque` | faster than `Stack` and `LinkedList` |
| Always take the smallest/largest | `PriorityQueue` | a binary heap, O(log n) |
| Enum keys | `EnumMap` / `EnumSet` | an array / bit vector, very fast |
| Many threads | `ConcurrentHashMap`, `CopyOnWriteArrayList`, `BlockingQueue` | Day 48 |

## 2. Key definitions
> **In one line:** the vocabulary of the framework, so interview answers sound precise.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Collection** | The root interface for groups of elements (not maps) | `Collection<String> c = new ArrayList<>();` |
| **Interface vs implementation** | What it can do vs how it does it | `List` (interface), `ArrayList` (implementation) |
| **Ordered** | Iteration follows a predictable order (insertion, index) | `ArrayList`, `LinkedHashSet` |
| **Sorted** | Elements kept in comparison order | `TreeSet`, `TreeMap` |
| **Bucket** | One slot of a hash table's array, holding the entries whose hash lands there | `table[5]` |
| **Load factor** | How full the table may get before it grows | 0.75 by default |
| **Capacity** | The current size of the internal array (not the element count) | 16 → 32 → 64 |
| **Collision** | Two keys landing in the same bucket | `"Aa"` and `"BB"` have the same hashCode |
| **Treeify** | A HashMap bucket turning from a linked list into a small red-black tree | when a 9th entry joins a bucket that already holds 8, if capacity ≥ 64 |
| **Fail-fast iterator** | Throws `ConcurrentModificationException` if the collection changes structurally during iteration | `ArrayList`'s iterator |
| **Weakly consistent iterator** | Never throws CME; may or may not show concurrent changes | `ConcurrentHashMap`'s iterator |
| **modCount** | A counter of structural changes, used to detect CME | incremented by `add`/`remove`, not by `set` |
| **View** | A live window onto another collection, not a copy | `subList`, `keySet()`, `Collections.unmodifiableList` |
| **Unmodifiable / immutable** | Can't be changed through this reference / can't be changed at all | `List.of(...)` is immutable |
| **Natural order** | The order from `Comparable.compareTo` | numbers ascending, strings by UTF-16 code |
| **Comparator** | An external ordering object | `Comparator.comparing(Person::age)` |
| **Amortised O(1)** | Usually O(1), occasionally O(n), averaging O(1) | `ArrayList.add` (Day 12) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Element** | One thing stored in a collection | `"pear"` in a list of fruit |
| **Index** | The position number of an element, starting at 0 | `list.get(0)` is the first |
| **Hash code** | A number made from an object, used to pick a bucket | `"Aa".hashCode()` is 2112 |
| **Spread (hash mixing)** | Mixing the high bits of a hash into the low bits | `h ^ (h >>> 16)` |
| **Mask** | Keeping only some bits with `&` | `hash & 15` keeps the last 4 bits |
| **Power of two** | 1, 2, 4, 8, 16, 32, … | HashMap capacities are always one |
| **Resize / rehash** | Moving everything into a bigger table | 16 → 32 buckets |
| **Red-black tree** | A self-balancing search tree that stays about log n deep | inside `TreeMap` |
| **Heap** | A tree stored in an array where every parent is ≤ its children | inside `PriorityQueue` |
| **Circular array** | An array whose end wraps around to its start | inside `ArrayDeque` |
| **Stable sort** | Equal elements keep their original order | `List.sort` (TimSort) |
| **TimSort** | Java's sort for objects: merges already-sorted runs | `Collections.sort` |
| **Structural change** | A change in the number of elements | `add`, `remove`, `clear` |
| **Write-through** | Changing a view changes the original too | `keySet().remove(k)` removes the entry |
| **Snapshot** | A copy frozen at one moment | `List.copyOf(list)` |
| **Synchronized** | Only one thread at a time may use it | `Vector`, `Hashtable` |
| **Legacy** | Old, kept only so old code still works | `Stack`, `Hashtable` |
| **Hash flooding** | An attack that sends many keys with the same hash | strings made of `Aa`/`BB` pieces |
| **Tie-breaker** | A second rule used when the first says "equal" | `thenComparingLong(Job::seq)` |
| **Cache-friendly** | Data next to each other in memory, so the CPU reads it fast | an `ArrayList`'s array |

## 3. The map of the framework
> **In one line:** `Iterable` → `Collection` → `List`, `Set`, `Queue` (→ `Deque`); `Map` is a separate tree; each interface has 2–4 everyday implementations.
>
> **Picture:** a city map: a few main roads (interfaces) and the buildings along each road (implementations). Learn the roads first, and you'll always know where a building is.

```
Iterable<E>
└── Collection<E>
    ├── List<E>            ordered, indexed, duplicates OK
    │   ├── ArrayList      resizable array (default choice)
    │   ├── LinkedList     doubly linked list (also a Deque)
    │   └── Vector → Stack legacy, synchronized: avoid
    ├── Set<E>             no duplicates
    │   ├── HashSet        hash table (backed by a HashMap)
    │   ├── LinkedHashSet  hash table + insertion-order list
    │   ├── TreeSet        red-black tree (SortedSet → NavigableSet)
    │   └── EnumSet        bit vector for enums
    └── Queue<E>           take from the head
        ├── PriorityQueue  binary heap (smallest first)
        └── Deque<E>       both ends
            ├── ArrayDeque circular array (default stack AND queue)
            └── LinkedList

Map<K,V>                   keys → values (NOT a Collection)
├── HashMap                hash table, null key allowed
│   └── LinkedHashMap      + insertion or access order (LRU caches)
├── TreeMap                red-black tree (SortedMap → NavigableMap)
├── EnumMap                array indexed by ordinal
├── IdentityHashMap        compares keys with ==
├── WeakHashMap            entries vanish when keys are no longer used
└── Hashtable              legacy, synchronized, no nulls: avoid
```
Java 21 added **sequenced collections**: `SequencedCollection` (`getFirst()`, `getLast()`, `addFirst`, `addLast`, `reversed()`) is implemented by `List`, `Deque`, `LinkedHashSet` and `SortedSet`, and `SequencedMap` (`firstEntry()`, `pollLastEntry()`, ...) by `LinkedHashMap` and `SortedMap`. So `list.getLast()` now works instead of `list.get(list.size() - 1)`.

**The comparison table (memorise the shape, not every cell):**

| Implementation | Order | Duplicates | null | Thread-safe | Backed by |
|---|---|---|---|---|---|
| `ArrayList` | index | yes | yes | no | `Object[]` |
| `LinkedList` | index | yes | yes | no | doubly linked nodes |
| `HashSet` | none (bucket order) | no | one `null` | no | `HashMap` |
| `LinkedHashSet` | insertion | no | one `null` | no | `LinkedHashMap` |
| `TreeSet` | sorted | no (by `compareTo`!) | no (natural order) | no | `TreeMap` |
| `HashMap` | none | keys unique | one null key, null values | no | array of buckets |
| `LinkedHashMap` | insertion or access | keys unique | yes | no | hash table + linked list |
| `TreeMap` | sorted keys | keys unique | no null key (natural order), null values OK | no | red-black tree |
| `ArrayDeque` | ends | yes | **no** | no | circular array |
| `PriorityQueue` | heap (only the head is "in order") | yes | **no** | no | array heap |
| `ConcurrentHashMap` | none | keys unique | **no** | yes | buckets + CAS (Day 48) |
| `Hashtable` / `Vector` | none / index | — | no / yes | yes (one lock) | legacy |
| `List.of`, `Set.of`, `Map.of` | fixed (Set/Map: deliberately random per run) | Set/Map: no (throws on duplicates) | **no** | immutable, so safe to share | compact arrays |

## 4. Lists: ArrayList vs LinkedList, and the list traps
> **In one line:** `ArrayList` is a growable array: fast to read by index and to add at the end, slow to insert in the middle. `LinkedList` is almost never faster in practice.
>
> **Picture:** `ArrayList` is a row of numbered lockers: you walk straight to locker 500, but inserting a new locker in the middle means shifting everyone after it. `LinkedList` is a treasure hunt: each clue tells you where the next one is, so finding clue 500 means following 500 clues.

**How `ArrayList` grows** (`ArrayList.grow` in the JDK): `new ArrayList<>()` starts with a shared **empty** array, so it costs nothing until used. The first `add` allocates 10 slots. When full, the new capacity is `old + old / 2` (1.5×), and `Arrays.copyOf` copies everything over.

**Dry run: adding 50 elements to `new ArrayList<>()`**

| Add number | Capacity before | Action | Capacity after | Elements copied |
|---|---|---|---|---|
| 1 | 0 | allocate the default 10 | 10 | 0 |
| 11 | 10 | 10 + 5 | 15 | 10 |
| 16 | 15 | 15 + 7 | 22 | 15 |
| 23 | 22 | 22 + 11 | 33 | 22 |
| 34 | 33 | 33 + 16 | 49 | 33 |
| 50 | 49 | 49 + 24 | 73 | 49 |

Total copies: 129 for 50 adds, about 2.6 per element, which is why `add` is **amortised O(1)** (Day 12). If you know the size, `new ArrayList<>(n)` avoids all copying. `trimToSize()` gives back unused slots.

| Operation | `ArrayList` | `LinkedList` |
|---|---|---|
| `get(i)` / `set(i, x)` | **O(1)** | O(n): walks from the nearer end |
| `add(x)` at the end | amortised O(1) | O(1) |
| `add(0, x)` / `remove(0)` | O(n): shifts with `System.arraycopy` | **O(1)** |
| `add(i, x)` in the middle | O(n) shift | O(n) to walk there, then O(1) |
| `contains` / `indexOf` | O(n) | O(n), and slower (pointer chasing) |
| Memory per element | 4–8 bytes (a reference) | about 24 bytes extra (a node with two links) |
| Iterator `remove` | O(n) shift | O(1) |

In practice `ArrayList` wins even many "insert in the middle" benchmarks, because `System.arraycopy` on contiguous memory is very fast and linked nodes miss the CPU cache. Need a queue or a stack? Use `ArrayDeque`, not `LinkedList`.

**List traps that interviews love:**
- **`remove(int)` vs `remove(Object)`:** on a `List<Integer>`, `list.remove(1)` removes **index 1**. Use `list.remove(Integer.valueOf(1))` to remove the value.
- **`Arrays.asList(arr)`** is a **fixed-size view** of the array: `set` works (and writes through to the array), but `add`/`remove` throw `UnsupportedOperationException`. And `Arrays.asList(intArray)` gives a `List<int[]>` with **one** element.
- **`List.of(...)`** is immutable and rejects `null` elements; even `List.of(1).contains(null)` throws `NullPointerException`.
- **`subList(a, b)`** is a **view**: changing it changes the parent, and a structural change to the parent makes the sublist throw `ConcurrentModificationException` on its next use. `list.subList(a, b).clear()` is the idiom for removing a range.
- **`Collections.unmodifiableList(list)`** is a read-only **view**: changes to the original still show through. `List.copyOf(list)` makes a real immutable copy.
- **`Vector` and `Stack`** synchronize every call (slow) and `Stack` extends `Vector`, so you can `insert` into the middle of a "stack". They're legacy; use `ArrayList` and `ArrayDeque`.

## 5. HashMap inside: buckets, hash spreading, resizing, treeification
> **In one line:** a HashMap is an array of buckets. A key's `hashCode()` is mixed (`h ^ (h >>> 16)`), masked to a bucket index (`hash & (capacity − 1)`), and the table doubles when it is 75 % full.
>
> **Picture:** a cloakroom with numbered hooks. The attendant turns your name into a hook number with a quick formula and hangs your coat there. If two coats get the same hook, they hang one behind the other. When 3 hooks in 4 are taken, the attendant moves everything to a room with twice as many hooks.

**`put(key, value)`, step by step (JDK 8+):**
1. `h = key.hashCode()`, then **spread**: `hash = h ^ (h >>> 16)`. This mixes the high bits into the low bits, because only the low bits pick the bucket. A `null` key gets hash 0, so bucket 0.
2. Index: `i = hash & (n − 1)`, where n, the capacity, is always a **power of two**, so this mask equals `hash mod n` but is faster.
3. Empty bucket: store a new node. Otherwise walk the bucket: if a node has the same hash **and** (`==` or `equals`) key, replace its value. Otherwise append a new node.
4. If adding a node makes a bucket's list longer than **8** (the 9th node) and the table has at least **64** buckets, it becomes a red-black tree ("treeify"), so a terrible hash function costs O(log n) instead of O(n). With fewer than 64 buckets, the table resizes instead. A tree shrinks back to a list at **6**.
5. `++size > threshold` (capacity × 0.75) → **resize**: double the table and split every bucket into "stays at i" and "moves to i + oldCap", decided by one bit of the hash, so nothing is rehashed from scratch.

**Dry run: thresholds as a HashMap grows (default settings)**

| Entries after put | Capacity | Threshold (×0.75) | Resize? |
|---|---|---|---|
| 1 | 16 (the table is created lazily on the first put) | 12 | no |
| 12 | 16 | 12 | no (12 is not > 12) |
| 13 | 16 → **32** | 24 | yes |
| 25 | 32 → **64** | 48 | yes |
| 49 | 64 → **128** | 96 | yes |

So `new HashMap<>(n)` doesn't make room for n entries: it makes capacity n (rounded up to a power of two), which holds only 0.75n before resizing. For n expected entries use `HashMap.newHashMap(n)` (Java 19+) or `new HashMap<>((int) (n / 0.75f) + 1)`.

**Dry run: where do these keys go in a 16-bucket table?**

| Key | `hashCode()` | `h ^ (h >>> 16)` | `& 15` → bucket |
|---|---|---|---|
| `"Aa"` | 2112 | 2112 | 0 |
| `"BB"` | 2112 | 2112 | 0 (a collision: same hashCode) |
| `"cat"` | 98262 | 98263 | 7 |
| `null` | — | 0 | 0 |

(`"Aa"` = 65·31 + 97 = 2112 and `"BB"` = 66·31 + 66 = 2112. Strings built from such pairs collide in bulk, which is the classic hash-flooding attack, and why treeification exists.)

**The rest of the hash family:**
- **`HashSet<E>`** is a `HashMap<E, Object>` whose values are one shared dummy object. Everything above applies.
- **`LinkedHashMap`** adds `before`/`after` links to every entry, keeping insertion order, or **access order** with `new LinkedHashMap<>(16, 0.75f, true)`; with `removeEldestEntry` that's an LRU cache (Day 43 practice).
- **`TreeMap`** is a red-black tree (a self-balancing BST, Day 23): `get`/`put`/`remove` in O(log n), plus `floorKey`, `ceilingKey`, `headMap`, `tailMap`, `subMap`, `firstEntry`, `pollFirstEntry`. It uses **only** `compareTo`/the comparator, never `equals` or `hashCode`.
- **`EnumMap`** is an array indexed by `ordinal()`: no hashing, iteration in declaration order. **`EnumSet`** is a bit mask (one `long` for up to 64 constants).
- **`IdentityHashMap`** compares keys with `==` (used for graph copying and serialization). **`WeakHashMap`** drops entries whose keys are no longer strongly referenced (simple caches; values must not refer back to their keys).

## 6. Queues and deques: ArrayDeque and PriorityQueue
> **In one line:** `ArrayDeque` is the default stack **and** queue (a circular array); `PriorityQueue` always hands out the smallest element (a binary heap), but its iteration order is **not** sorted.
>
> **Picture:** `ArrayDeque` is a round table where the "head" seat moves around, so seating someone at either end never means everyone stands up. `PriorityQueue` is a hospital emergency room: the most urgent patient goes next, whatever order people arrived in.

| Method family | Throws on failure | Returns a special value |
|---|---|---|
| Insert | `add(e)`, `addFirst`, `push` | `offer(e)` → false (only for bounded queues) |
| Remove the head | `remove()`, `pop()` → `NoSuchElementException` | `poll()` → `null` |
| Look at the head | `element()`, `getFirst()` | `peek()` → `null` |

- **`ArrayDeque`** as a stack: `push`/`pop`/`peek`, all at the **front**. As a queue: `offer` at the back, `poll` from the front. It refuses `null` (because `poll()` uses `null` to mean "empty"), it isn't thread-safe, and when full it grows: it doubles (plus 2) while it has fewer than 64 slots, then grows by 50 % (17 → 36 → 74 → 111 → 166 for the default).
- **`PriorityQueue`**: `offer`/`poll` in O(log n), `peek` in O(1), `remove(Object)` and `contains` in O(n). `new PriorityQueue<>(Comparator.reverseOrder())` gives a max-heap. Printing it or iterating shows the **heap array order**: `[1, 3, 2, 7, 4]` is a valid heap, not a sorted list. To get sorted output, `poll` repeatedly. Equal priorities come out in **no guaranteed order** (a heap isn't stable), so add an arrival counter as a tie-breaker when order matters.
- **Blocking queues** (`ArrayBlockingQueue`, `LinkedBlockingQueue`) add `put`/`take`, which wait. They're the backbone of producer–consumer code (Day 48).

## 7. The equals/hashCode contract
> **In one line:** if two objects are `equals`, they **must** have the same `hashCode`. Break that rule and HashMap/HashSet silently lose or duplicate your objects.
>
> **Picture:** a library that shelves books by the first letter of the title (hashCode) and then checks the full title (equals). If two copies of the same book were filed under different letters, the librarian would look on the wrong shelf and say "we don't have it".

**The contract** (from `Object`'s Javadoc):
1. **Reflexive:** `x.equals(x)` is true. **Symmetric:** `x.equals(y)` ⇔ `y.equals(x)`. **Transitive.** **Consistent** (the same answer while nothing changes). `x.equals(null)` is false.
2. **equal objects ⇒ equal hashCodes.** The reverse isn't required: different objects may share a hashCode (a collision), which costs speed, not correctness.
3. `hashCode` must stay the same while the fields used by `equals` don't change.

**What breaks, and how:**

| Mistake | What you see |
|---|---|
| Override `equals` but not `hashCode` | Two "equal" objects land in different buckets: `set.add(a); set.contains(copyOfA)` is **false**, and the set holds duplicates |
| Override `hashCode` but not `equals` | Same bucket, but `Object.equals` (identity) says different: duplicates again |
| `equals(MyType o)` instead of `equals(Object o)` | It's an **overload**, not an override; collections call `equals(Object)` and never see it. Use `@Override` to catch this |
| Mutate a field used in `hashCode` while the object is a key | The entry sits in the bucket for the **old** hash: `get` and `contains` can't find it, and `remove` fails too. It's "lost" in the map |
| `equals` using `instanceof` in a class hierarchy | Can break symmetry (`point.equals(colorPoint)` true, but the reverse false). Use `getClass() != o.getClass()` or make the classes final |
| `hashCode` returning a constant | Correct, but every entry shares one bucket: O(n), or O(log n) after treeification |

**The textbook implementation:**
```java
public final class Point {                                     // final: no subclass can break symmetry
    private final int x, y;                                    // immutable fields: safe as map keys
    public Point(int x, int y) { this.x = x; this.y = y; }     // constructor
    @Override public boolean equals(Object o) {                // must take Object
        if (this == o) return true;                            // same reference: fast path
        if (!(o instanceof Point p)) return false;             // null or another type (pattern matching, Java 16)
        return x == p.x && y == p.y;                           // compare the significant fields
    }
    @Override public int hashCode() { return 31 * x + y; }     // the same fields as equals (or Objects.hash(x, y))
}
```
A **record** (`record Point(int x, int y) {}`, Day 47) generates exactly these methods for you. `Objects.hash(a, b, c)` is convenient but allocates an array per call, which matters in hot loops.

**Dry run: a key mutated after insertion**

| Step | Code | Bucket used | Result |
|---|---|---|---|
| 1 | `p = new MutablePoint(1, 2); map.put(p, "A")` | hash(1, 2) → bucket 3 (say) | stored in bucket 3 |
| 2 | `p.x = 5` | the entry stays in bucket 3 | the map isn't told |
| 3 | `map.get(p)` | hash(5, 2) → bucket 9 | looks in bucket 9: **null** |
| 4 | `map.get(new MutablePoint(1, 2))` | bucket 3; hashes match, but `equals` compares (1, 2) with (5, 2) | **null** |
| 5 | `map.size()` | — | still 1: the entry is unreachable, a memory leak |

Rule: **map keys and set elements should be immutable**, or at least never change the fields used by `equals`/`hashCode` while they're inside.

## 8. Comparable vs Comparator
> **In one line:** `Comparable` is the one "natural" order a class defines for itself (`compareTo`); a `Comparator` is any number of external orders you build when needed.
>
> **Picture:** a student's own roll number (natural order) vs the many ways a teacher might line the class up: by height, by birthday, by surname (comparators).

| | `Comparable<T>` | `Comparator<T>` |
|---|---|---|
| Package | `java.lang` | `java.util` |
| Method | `int compareTo(T o)` | `int compare(T a, T b)` |
| Where it lives | inside the class | outside: a lambda, method reference or class |
| How many orders | one | as many as you like |
| Used by | `Collections.sort(list)`, `TreeSet<>()`, `Arrays.sort(objs)` | `list.sort(cmp)`, `new TreeSet<>(cmp)`, `PriorityQueue<>(cmp)` |
| Example | `String`, `Integer`, `LocalDate`, `BigDecimal` | `Comparator.comparing(Person::age).thenComparing(Person::name)` |

**The result contract:** negative if a < b, zero if equal, positive if a > b. It must be **antisymmetric** and **transitive**, or `TimSort` may throw "Comparison method violates its general contract!".

**Building comparators (Java 8+):**
```java
Comparator<Person> cmp = Comparator  // a chain of keys, read top to bottom
    .comparing(Person::dept)                                   // first key: natural order of String
    .thenComparing(Person::salary, Comparator.reverseOrder())  // second key: salary, high first
    .thenComparingInt(Person::id);                             // third key: a primitive, no boxing
list.sort(cmp);                                                // stable: equal elements keep their order
list.sort(cmp.reversed());                                     // the whole order reversed
Comparator<String> nullSafe = Comparator.nullsFirst(Comparator.naturalOrder()); // nulls before everything
```
- **Never subtract to compare:** `(a, b) -> a - b` overflows for large values of opposite sign (`Integer.MIN_VALUE - 1` is positive), so the sort gets the order wrong. Use `Integer.compare(a, b)` or `Comparator.comparingInt`.
- **Consistent with equals:** sorted collections use **only** `compareTo`/`compare` to decide duplicates. `new BigDecimal("1.0").equals(new BigDecimal("1.00"))` is **false**, but `compareTo` gives 0. So a `HashSet` holds both and a `TreeSet` holds one. The same goes for `new TreeSet<>(String.CASE_INSENSITIVE_ORDER)`, which keeps `"Apple"` and silently drops `"apple"`.

## 9. Fail-fast iterators and ConcurrentModificationException
> **In one line:** most collections count structural changes (`modCount`); their iterators check the count on every `next()` and throw `ConcurrentModificationException` if the collection changed behind their back, even in a single thread.
>
> **Picture:** a tour guide counting the group at every stop. If the head count changed and nobody told the guide, the guide stops the tour (CME) instead of leading the wrong group.

```java
List<Integer> list = new ArrayList<>(List.of(1, 2, 3, 4));   // a modifiable list
for (Integer x : list)                                       // the for-each loop uses an Iterator
    if (x == 2) list.remove(x);                              // structural change through the LIST: next() will throw CME
```
The fixes:
```java
list.removeIf(x -> x == 2);                                  // best: one pass, O(n)
for (Iterator<Integer> it = list.iterator(); it.hasNext(); ) // or the iterator's own remove
    if (it.next() == 2) it.remove();                         // tells the iterator, so no CME
```

**How it works:** `ArrayList.Itr` stores `expectedModCount = modCount` when created. `next()` first checks `modCount != expectedModCount` and throws. `hasNext()` is just `cursor != size`, and it does **not** check.

**Dry run: the famous quirk.** Removing the **second-to-last** element inside a for-each does **not** throw:

| Step | List | cursor | size | What happens |
|---|---|---|---|---|
| 1 | [1, 2, 3] | 0 → 1 | 3 | `next()` returns 1 |
| 2 | [1, 2, 3] | 1 → 2 | 3 | `next()` returns 2, and the loop removes 2 |
| 3 | [1, 3] | 2 | 2 | `hasNext()`: cursor (2) == size (2), so false: the loop **ends quietly** |
| — | [1, 3] | — | — | element 3 was **never visited**, and no exception was thrown |

Removing 1 instead (the first element) leaves cursor 1 and size 2, so `hasNext()` is true, `next()` sees the changed modCount, and throws. That's why "fail-fast" is a **best-effort bug detector**, not a guarantee: never rely on CME for correctness.

- **What counts as structural:** add, remove, clear, and resizing a map. `list.set(i, x)` and `map.put(existingKey, v)` don't change modCount, so they're safe while iterating.
- **Weakly consistent iterators** (`ConcurrentHashMap`, `ConcurrentSkipListMap`) never throw CME and may or may not reflect updates made during iteration. **Snapshot iterators** (`CopyOnWriteArrayList`) iterate over the array as it was when the iterator was created. Both are for concurrent code (Day 48).

## 10. Utility classes: Collections and Arrays
> **In one line:** `Collections` and `Arrays` hold the static helpers (sort, search, wrap, fill, copy) so you never write them by hand.
>
> **Picture:** the kitchen drawer of gadgets: peeler, can opener, measuring spoons. Small tools, used every day.

| Helper | What it does | Watch out |
|---|---|---|
| `Collections.sort(list)` / `list.sort(cmp)` | stable TimSort, O(n log n) | sorts **in place** |
| `Arrays.sort(int[])` | dual-pivot quicksort (not stable, which doesn't matter for primitives) | since JDK 14 it switches to heapsort when partitioning goes badly, so even the worst case is O(n log n) |
| `Arrays.sort(Object[])` | TimSort, stable | needs Comparable or a comparator |
| `Collections.binarySearch(list, key)` | O(log n) on a sorted `RandomAccess` list | the list must be sorted by the same order; returns `-(insertion point) − 1` if missing |
| `Collections.unmodifiableList(l)` | read-only **view** | the original can still change |
| `List.copyOf(c)`, `Set.copyOf`, `Map.copyOf` | immutable **copy** | rejects nulls |
| `Collections.synchronizedList(l)` | one lock around every call | you must still lock manually while iterating |
| `Collections.frequency(c, x)`, `max`, `min`, `reverse`, `shuffle`, `swap`, `nCopies`, `emptyList` | small helpers | `nCopies` is immutable |
| `Arrays.asList(a)` | fixed-size view of an array | no add/remove; primitives become one element |
| `Arrays.fill`, `copyOf`, `copyOfRange`, `equals`, `deepEquals`, `hashCode`, `toString`, `deepToString` | array helpers | arrays use identity `equals`: use `Arrays.equals` |

## 11. How it works inside: watch the framework behave
> **In one line:** you can observe bucket order, fail-fast checks, lost keys, comparator-based duplicates and the real speed differences with a short program, without reading any JDK source.
>
> **Picture:** watching a machine through its glass panel: you don't open it, but you can see every gear turn.

```java
import java.math.BigDecimal;                                           // for the equals vs compareTo demo
import java.util.*;                                                     // all the collections

public class CollectionsInside {  // the whole program: CollectionsInside
    static int bucket(Object key, int capacity) {                       // HashMap's index formula
        int h = key == null ? 0 : key.hashCode();                       // null key -> hash 0
        return (h ^ (h >>> 16)) & (capacity - 1);                       // spread high bits, then mask
    }
    static final class MutablePoint {                                   // a BAD key: mutable fields in hashCode
        int x, y;                                                       // public mutable state
        MutablePoint(int x, int y) { this.x = x; this.y = y; }          // constructor
        @Override public boolean equals(Object o) { return o instanceof MutablePoint p && p.x == x && p.y == y; } // value equality
        @Override public int hashCode() { return 31 * x + y; }          // depends on mutable fields
    }

    public static void main(String[] args) {  // the program starts here
        for (Object k : new Object[]{"Aa", "BB", "cat", null})          // the note's dry-run keys
            System.out.print(k + "->" + bucket(k, 16) + " ");           // bucket in a 16-slot table
        System.out.println();                                           // end the line

        Map<Integer, String> m = new HashMap<>();                       // Integer.hashCode() is the value itself
        for (int k : new int[]{20, 3, 17, 1}) m.put(k, "v");            // buckets 4, 3, 1, 1
        System.out.println("HashMap order: " + m.keySet());             // bucket order, then insertion order inside a bucket

        List<Integer> a = new ArrayList<>(List.of(1, 2, 3));            // remove the second-to-last element...
        for (Integer x : a) if (x == 2) a.remove(x);                    // ...hasNext() is false afterwards: no CME
        System.out.println("removed 2 quietly, 3 never visited: " + a); // [1, 3]
        try {  // the guarded block starts
            List<Integer> b = new ArrayList<>(List.of(1, 2, 3));        // remove the first element instead...
            for (Integer x : b) if (x == 1) b.remove(x);                // ...next() detects the modCount change
        } catch (ConcurrentModificationException e) { System.out.println("removing 1: ConcurrentModificationException"); } // fail-fast

        Map<MutablePoint, String> pm = new HashMap<>();                 // a map with mutable keys
        MutablePoint p = new MutablePoint(1, 2);                        // the key
        pm.put(p, "A");                                                 // stored under hash(1, 2)
        p.x = 5;                                                        // mutate the key while it is inside
        System.out.println("lost key: get=" + pm.get(p) + " get(copy of old)=" + pm.get(new MutablePoint(1, 2)) + " size=" + pm.size()); // null null 1

        Set<BigDecimal> hs = new HashSet<>(List.of(new BigDecimal("1.0"), new BigDecimal("1.00"))); // equals: different scale
        Set<BigDecimal> ts = new TreeSet<>(List.of(new BigDecimal("1.0"), new BigDecimal("1.00"))); // compareTo: equal
        System.out.println("BigDecimal 1.0 vs 1.00: HashSet " + hs.size() + ", TreeSet " + ts.size()); // 2 vs 1
        Set<String> ci = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);  // a comparator that ignores case
        ci.addAll(List.of("Apple", "apple", "APPLE", "banana"));        // the first spelling wins
        System.out.println("case-insensitive TreeSet: " + ci);          // [Apple, banana]

        PriorityQueue<Integer> pq = new PriorityQueue<>(List.of(7, 3, 1, 4, 2)); // heapify
        System.out.print("PriorityQueue prints " + pq + ", polls ");    // heap array order, NOT sorted
        while (!pq.isEmpty()) System.out.print(pq.poll() + " ");        // polling gives sorted order
        System.out.println();                                           // end the line

        Integer[] arr = {1, 2, 3};                                      // a boxed array
        List<Integer> view = Arrays.asList(arr);                        // a fixed-size view
        view.set(0, 99);                                                // writes through to the array
        System.out.print("asList writes through: arr[0]=" + arr[0]);    // 99
        try { view.add(4); } catch (UnsupportedOperationException e) { System.out.print(", add -> UnsupportedOperationException"); } // fixed size
        System.out.println(", Arrays.asList(new int[3]).size()=" + Arrays.asList(new int[3]).size()); // 1: a List<int[]>

        List<Integer> parent = new ArrayList<>(List.of(1, 2, 3, 4));    // a list
        List<Integer> sub = parent.subList(1, 3);                       // a view of [2, 3]
        parent.add(5);                                                  // structural change to the parent
        try { sub.size(); } catch (ConcurrentModificationException e) { System.out.println("subList after parent.add: ConcurrentModificationException"); } // the view is invalid

        int n = 100_000;                                                // timing: contains on a list vs a set
        List<Integer> list = new ArrayList<>();                         // linear search
        Set<Integer> set = new HashSet<>();                             // hashing
        for (int i = 0; i < n; i++) { list.add(i); set.add(i); }        // same contents
        List<Integer> linked = new LinkedList<>(list);                  // for the get(i) comparison
        long sink = 0;                                                  // keeps results alive
        for (int round = 0; round < 2; round++) {                       // round 0 warms up, round 1 is printed
            long t0 = System.nanoTime();                                // list.contains x 2000
            for (int i = 0; i < 2000; i++) if (list.contains(n - 1 - i)) sink++; // each scans most of the list
            long t1 = System.nanoTime();                                // set.contains x 2000
            for (int i = 0; i < 2000; i++) if (set.contains(n - 1 - i)) sink++; // each is one bucket lookup
            long t2 = System.nanoTime();                                // get(middle) x 2000
            for (int i = 0; i < 2000; i++) sink += list.get(n / 2);     // array index
            long t3 = System.nanoTime();                                // LinkedList get(middle) x 2000
            for (int i = 0; i < 2000; i++) sink += linked.get(n / 2);   // walks 50,000 nodes each time
            long t4 = System.nanoTime();                                // end
            if (round == 1) System.out.printf("2000 x contains: ArrayList %d ms, HashSet %.2f ms | 2000 x get(n/2): ArrayList %.2f ms, LinkedList %d ms%n", // print the timings
                (t1 - t0) / 1_000_000, (t2 - t1) / 1e6, (t3 - t2) / 1e6, (t4 - t3) / 1_000_000); // results
        }
        if (sink == 42) System.out.println();                           // never true; uses sink
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
Aa->0 BB->0 cat->7 null->0 
HashMap order: [17, 1, 3, 20]
removed 2 quietly, 3 never visited: [1, 3]
removing 1: ConcurrentModificationException
lost key: get=null get(copy of old)=null size=1
BigDecimal 1.0 vs 1.00: HashSet 2, TreeSet 1
case-insensitive TreeSet: [Apple, banana]
PriorityQueue prints [1, 2, 7, 4, 3], polls 1 2 3 4 7 
asList writes through: arr[0]=99, add -> UnsupportedOperationException, Arrays.asList(new int[3]).size()=1
subList after parent.add: ConcurrentModificationException
2000 x contains: ArrayList 430 ms, HashSet 0.15 ms | 2000 x get(n/2): ArrayList 0.10 ms, LinkedList 137 ms
```

What the output shows:
- The bucket formula predicts the dry-run table, and HashMap iteration is simply bucket order: 17 and 1 share bucket 1, in insertion order.
- Fail-fast detection is best effort: the same mistake throws or stays silent depending on which element you remove.
- A mutated key is unreachable, even with an equal copy of its old value, yet it still counts in `size()`.
- Sorted sets decide duplicates by `compareTo`, not `equals`.
- `PriorityQueue`'s `toString` shows the heap array.
- `Arrays.asList` is a fixed-size view, and a `subList` dies when its parent changes structurally.
- The measured gap between O(n) and O(1) lookups is several orders of magnitude at only 10⁵ elements.

## 12. Complexity table (the one to memorise)
> **In one line:** the Big-O of every common operation on every common collection, in one table.
>
> **Picture:** a bus timetable on one sheet: glance at it, and you know which line gets you there fastest.

| Collection | add / offer | remove | get / contains | Iterate (n items) | Notes |
|---|---|---|---|---|---|
| `ArrayList` | O(1)* at end, O(n) at index | O(n) (O(1) at the end) | `get(i)` O(1), `contains` O(n) | O(n) | *amortised |
| `LinkedList` | O(1) at either end | O(1) at the ends / via iterator, O(n) by index or value | O(n) | O(n) | cache-unfriendly |
| `ArrayDeque` | O(1)* at either end | O(1) at the ends | `contains` O(n) | O(n) | no nulls |
| `HashSet` / `HashMap` | O(1) average | O(1) average | O(1) average | O(capacity + n) | worst O(log n) per bucket after treeify |
| `LinkedHashSet` / `LinkedHashMap` | O(1) average | O(1) average | O(1) average | O(n) | keeps order |
| `TreeSet` / `TreeMap` | O(log n) | O(log n) | O(log n); `floor`/`ceiling` O(log n) | O(n) in sorted order | `first`/`last` O(log n) |
| `PriorityQueue` | O(log n) | `poll` O(log n), `remove(x)` O(n) | `peek` O(1), `contains` O(n) | O(n), unordered | building from a collection is O(n) |
| `EnumMap` / `EnumSet` | O(1) | O(1) | O(1) | O(size of the enum) | fastest maps and sets |
| `CopyOnWriteArrayList` | **O(n)** (copies the array) | O(n) | `get` O(1) | O(n) snapshot | read-mostly data |
| `ConcurrentHashMap` | O(1) average | O(1) average | O(1) average | weakly consistent | Day 48 |

Space: `ArrayList` is about 4 bytes per reference (with compressed pointers) plus spare capacity; `HashMap` is about 32–48 bytes per entry (node + table slot); `TreeMap` about 40 bytes per entry; `LinkedList` about 24 bytes per node, on top of the elements themselves.

## 13. Common mistakes
> **In one line:** the collection bugs seen most often in code reviews, each with its fix.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Overriding `equals` without `hashCode`** (or the reverse). Fix: both, from the same fields, or use a record.
2. **Mutable map keys.** Fix: immutable keys; never change a key's fields while it's in a map or set.
3. **Removing inside a for-each.** Fix: `removeIf`, or `Iterator.remove()`.
4. **`list.remove(1)` on a `List<Integer>`** removes index 1. Fix: `remove(Integer.valueOf(1))`.
5. **Expecting `HashMap`/`HashSet` order.** Iteration order is bucket order and can change after a resize or between Java versions. Fix: `LinkedHashMap`, or `TreeMap` for sorted.
6. **Using `LinkedList` for random access** (`get(i)` in a loop is O(n²)). Fix: `ArrayList`.
7. **`Stack`, `Vector`, `Hashtable` in new code.** Fix: `ArrayDeque`, `ArrayList`, `HashMap` / `ConcurrentHashMap`.
8. **Comparator by subtraction** (`a - b`): overflow. Fix: `Integer.compare`, `comparingInt`.
9. **Inconsistent comparator and equals** in a `TreeSet`/`TreeMap` (case-insensitive, BigDecimal scale): silent "duplicates" dropped. Fix: decide deliberately and document it.
10. **Iterating a `PriorityQueue` and expecting sorted order.** Fix: poll in a loop, or sort a copy.
11. **`Arrays.asList` then `add`**, giving `UnsupportedOperationException`. Fix: `new ArrayList<>(Arrays.asList(...))`.
12. **`Collections.unmodifiableList` treated as a snapshot.** It's a view. Fix: `List.copyOf`.
13. **`map.get(k) == null` to test presence** when null values are allowed. Fix: `containsKey`, or `getOrDefault`.
14. **`contains` on a `List` inside a loop** (O(n²)). Fix: put the items in a `HashSet` first.

## 14. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever a collection is involved.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Empty collection** | `getFirst()`, `iterator().next()`, `Collections.max` throw `NoSuchElementException`; `poll`/`peek` return null | `new ArrayDeque<>().pop()` throws |
| **null elements and keys** | `ArrayDeque`, `PriorityQueue`, `List.of`, `ConcurrentHashMap`, `TreeMap` (natural order) reject null | `Map.of("a", null)` throws NPE |
| **Duplicates** | Set/Map keys: by `equals` (hash family) or `compareTo` (tree family) | `TreeSet` with a case-insensitive order |
| **Ordering** | Hash order is not insertion order; `Set.of`/`Map.of` order changes between runs | use `LinkedHashMap` for stable output |
| **Modification during iteration** | CME, or a quietly skipped element | `removeIf` |
| **Views** | `subList`, `keySet`, `values`, `entrySet`, `asList`, unmodifiable wrappers write through or break | copy when you need independence |
| **Immutability** | `List.of` throws on any change; `unmodifiableList` is only a read-only window | `List.copyOf` |
| **Capacity** | `new HashMap<>(n)` resizes after 0.75n entries | `HashMap.newHashMap(n)` |
| **Large sizes** | `size()` is an `int`; boxing costs memory | `int[]`, `BitSet`, primitive collections |
| **Mutable keys** | a key changed while inside is lost | immutable keys / records |
| **Comparator contract** | must be transitive and consistent; no subtraction | `Comparator.comparingInt` |
| **Thread safety** | none of the plain collections are thread-safe | `ConcurrentHashMap` (Day 48) |
| **equals across types** | `List.equals` compares elements in order (an `ArrayList` can equal a `LinkedList`); `Set.equals` ignores order; arrays use identity | `Arrays.equals` for arrays |
| **Removing in a map loop** | `map.keySet().removeIf(...)`, `entrySet().removeIf(...)`, or the iterator | `map.entrySet().removeIf(e -> e.getValue() == 0)` |

### More corners (checked in the runnable sections below)
- **Resize points:** a default `HashMap` grows at entries 13, 25, 49 and 97; `new HashMap<>(100)` still resizes once, `HashMap.newHashMap(100)` never does (16b, trace 1).
- **Treeify really happens at the 9th entry** of a bucket; with a small table the map resizes first, so the tree appears at entry 11 (16b, trace 3).
- **Removing the last element** in a for-each throws too; only the second-to-last is silent (16b, trace 4).
- **An `equals(MyType)` overload** behaves exactly like having no `equals` at all (16b, trace 5).
- **`a - b` comparators** put `Integer.MIN_VALUE` last (16b, trace 6).
- **Equal priorities** come out of a `PriorityQueue` in a jumbled order (`afedcb`), not arrival order (16b, trace 7).
- **HashMap iteration order** is exactly "bucket by bucket, insertion order inside", rebuilt and checked on 500 random maps (16c).

## 15. Interview questions with answers
> **In one line:** the most-asked collections questions, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **How does HashMap work internally?** An array of buckets. The key's hashCode is spread (`h ^ (h >>> 16)`) and masked by `capacity − 1`. A collision appends to the bucket's list, which becomes a red-black tree once it holds more than 8 entries (when capacity ≥ 64). The table doubles when size exceeds capacity × 0.75. Lookups check the hash first, then `==`/`equals`.
2. **Why must equal objects have equal hashCodes?** HashMap first picks a bucket by hash. Equal objects with different hashes would be looked for in different buckets and never found, causing duplicates and failed lookups.
3. **ArrayList vs LinkedList?** ArrayList: O(1) get, amortised O(1) append, O(n) middle insert, compact and cache-friendly. LinkedList: O(1) at the ends, O(n) get, 24+ bytes per node. ArrayList is the default; use ArrayDeque for queues.
4. **HashMap vs TreeMap vs LinkedHashMap?** O(1) and no order; O(log n) and sorted with navigation methods; O(1) with insertion or access order (LRU).
5. **HashMap vs Hashtable vs ConcurrentHashMap?** HashMap is unsynchronized and allows a null key and null values. Hashtable is legacy, has one lock for everything and no nulls. ConcurrentHashMap is thread-safe with fine-grained locking/CAS, no nulls, and weakly consistent iterators (Day 48).
6. **What is a fail-fast iterator?** It checks the collection's modCount on each `next()` and throws `ConcurrentModificationException` if the collection was structurally modified other than through the iterator. It's best effort, not guaranteed.
7. **Comparable vs Comparator?** Comparable is the class's own natural order (`compareTo`, one per class). Comparator is an external, composable order (`compare`), as many as you need.
8. **Why does `TreeSet` drop elements that aren't equal?** It decides duplicates only by `compareTo`/`compare`. If the comparator says 0 (case-insensitive, BigDecimal scale), the second element is treated as a duplicate.
9. **How is HashSet implemented?** As a HashMap whose keys are the set's elements and whose values are a shared dummy object.
10. **What happens when you put a key with a constant hashCode into a HashMap 10⁵ times?** Everything goes into one bucket. Java 8+ treeifies it, so operations are O(log n) instead of O(n), and only if the keys are Comparable does the tree order them efficiently.
11. **How do you make a collection read-only?** `List.copyOf` / `List.of` (an immutable copy) or `Collections.unmodifiableList` (a read-only view that still reflects the source).
12. **Why can't `ArrayDeque` hold null?** `poll()` and `peek()` return null to mean "empty", so a stored null would be ambiguous.
13. **What's the initial capacity and growth of ArrayList and HashMap?** ArrayList: empty until the first add, then 10, growing ×1.5. HashMap: 16 buckets, created on the first put, doubling when size > 0.75 × capacity.

14. **Does `new HashMap<>(100)` hold 100 entries without resizing?** No. It makes capacity 128, which resizes after 96 entries. `HashMap.newHashMap(100)` (Java 19+) sizes for 100 (16b, trace 1).
15. **Exactly when does a HashMap bucket become a tree?** When a 9th entry joins a bucket of 8, if the table has at least 64 buckets; otherwise the table doubles instead (16b, trace 3).
16. **In a for-each over [1, 2, 3, 4, 5], which `remove` calls do not throw?** Only removing 4, the second-to-last: after it `hasNext()` is false, so 5 is never visited (16b, trace 4).
17. **Why is a `PriorityQueue` not fair to equal priorities?** A heap only promises the smallest comes first; equals can come out in any order. Add an arrival number as a tie-breaker (16b, trace 7).
18. **How does `ArrayDeque` grow?** It doubles (plus 2) while under 64 slots, then grows by 50 %, copying the elements so the head starts at 0 again.

## 16. Scenario-based questions
> **In one line:** real work situations where the right collection or rule fixes a bug or a slowdown.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **An order-deduplication job is O(n²) and takes 20 minutes for 300k orders.** It calls `list.contains(order)` for every incoming order. Put the order ids in a `HashSet<Long>`: O(n) total, about a second. Make sure `Order` (if used as the element) has a correct `equals`/`hashCode`, or key by id.
2. **A cache keyed by a `User` object stops returning entries after users update their email.** `email` is used in `hashCode`, and the key was mutated while inside the map. Key by the immutable `userId` instead (or a record of immutable fields).
3. **A report must list customers in the order they first appeared, without duplicates.** `LinkedHashSet` (or `LinkedHashMap` for counts): O(1) operations with insertion order kept.
4. **A pricing service needs "the highest price tier ≤ the cart total" thousands of times per second.** `TreeMap<Integer, Tier>` with `floorEntry(total)`: O(log n) per query.
5. **A nightly job removes inactive users while iterating, and either crashes with CME or skips some users.** Use `users.removeIf(u -> !u.isActive())`, or `Iterator.remove()`. Explain the skipped users with the second-to-last quirk.
6. **A `TreeSet<Product>` sorted by price "loses" products.** The comparator compares only price, so equal prices count as duplicates. Add a tie-breaker: `comparing(Product::price).thenComparing(Product::id)`.
7. **The service's memory grows when building a `HashMap` of 10 million entries, and profiling shows repeated resizing.** Pre-size it with `HashMap.newHashMap(10_000_000)`. Also consider whether boxed `Long` keys could be a primitive map (fastutil) to save about 3× the memory.
8. **A job queue must run high-priority jobs first, and equal-priority jobs in arrival order.** `PriorityQueue` with `comparing(Job::priority).reversed().thenComparingLong(Job::seq)`, using a sequence number from an `AtomicLong`, because a heap alone isn't stable. Across threads: `PriorityBlockingQueue`.

9. **"A report's row order changed after we added a few more customers, although we never sorted anything."**
   It iterates a `HashMap`. More entries caused a resize, and the bucket order changed. Use `LinkedHashMap` for insertion order, or `TreeMap` for sorted (16b, trace 1, and 16c).
10. **"Support tickets with the same priority are handled in a random order, and customers complain."**
    A `PriorityQueue` is not stable. Add a sequence number from an `AtomicLong` and compare by priority, then sequence (16b, trace 7).
11. **"A `HashSet<Order>` keeps duplicates although `Order.equals` looks right."**
    Check the signature: `equals(Order o)` is an overload, so the set still uses identity. Use `@Override public boolean equals(Object o)`, plus `hashCode`, or a record (16b, trace 5).
12. **"A leaderboard sorted with `(a, b) -> b.score - a.score` shows a player with a huge negative bonus at the top."**
    The subtraction overflowed. Use `Comparator.comparingInt(Player::score).reversed()` (16b, trace 6).

## 16b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small programs that watch resizing, hash spreading, treeification, fail-fast iteration, equals/hashCode, comparators, heap ties and views, without reflection.
>
> **Picture:** a test drive: the rules in the note are the manual, and these runs take the car out on the road to prove them.

Eight small runs that watch the framework from the outside, with no reflection: a HashMap's capacity is read from its iteration order (keys 16, 32, 64, … sit in bucket 0 only while they are multiples of the capacity), and treeification is seen by counting `compareTo` calls, because only tree bins call it.

```java
import java.util.*;                                            // all the collections

public class Day44Trace {                                      // eight small runs that check the collection rules without reflection
    static int capacity(Map<Integer, ?> m) {                   // read a HashMap's capacity from its iteration order
        List<Integer> order = new ArrayList<>(m.keySet()); int one = order.indexOf(1), cap = Integer.MAX_VALUE; // key 1 sits in bucket 1
        for (int p : new int[]{16, 32, 64, 128, 256, 512}) if (order.indexOf(p) < one) cap = Math.min(cap, p); // probes before key 1 are in bucket 0, so cap divides them
        return cap;                                            // the smallest such probe
    }
    static Map<Integer, Integer> probed(Map<Integer, Integer> m) { for (int p : new int[]{16, 32, 64, 128, 256, 512}) m.put(p, 0); m.put(1, 0); return m; } // 7 marker keys
    static int compares = 0;                                   // counts compareTo calls for trace 3
    record K(int id) implements Comparable<K> {                // every K has the same hashCode
        @Override public int hashCode() { return 7; }         // all in one bucket
        @Override public int compareTo(K o) { compares++; return Integer.compare(id, o.id); } } // only tree bins call this
    static final class EqOnly { final int v; EqOnly(int v) { this.v = v; } @Override public boolean equals(Object o) { return o instanceof EqOnly e && e.v == v; } } // equals without hashCode
    static final class HashOnly { final int v; HashOnly(int v) { this.v = v; } @Override public int hashCode() { return v; } } // hashCode without equals
    static final class Overload { final int v; Overload(int v) { this.v = v; } public boolean equals(Overload o) { return o != null && o.v == v; } @Override public int hashCode() { return v; } } // equals(Overload) is NOT an override
    record Rec(int v) {}                                       // the correct version, for free

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: when does a default HashMap resize?"); // header
        Map<Integer, Integer> m = probed(new HashMap<>()); int last = capacity(m); StringBuilder sb = new StringBuilder(); // 7 entries so far
        for (int n = 8, k = 1000; n <= 100; n++, k += 3) { m.put(k, 0); int c = capacity(m); if (c != last) sb.append(" entry ").append(n).append(": ").append(last).append(" -> ").append(c).append(';'); last = c; } // add one key at a time
        System.out.println(" " + sb);                          // the resize points
        for (boolean helper : new boolean[]{false, true}) { Map<Integer, Integer> h = probed(helper ? HashMap.newHashMap(100) : new HashMap<>(100)); int resizes = 0, c0 = capacity(h); for (int k = 0; h.size() < 100; k += 3) { h.put(2000 + k, 0); int c = capacity(h); if (c != c0) resizes++; c0 = c; } System.out.println("  " + (helper ? "HashMap.newHashMap(100)" : "new HashMap<>(100)") + ": 100 entries, capacity " + c0 + ", resizes " + resizes); } // pre-sizing

        System.out.println("Trace 2: why HashMap spreads the hash"); // header
        Set<Integer> spread = new TreeSet<>(), plain = new TreeSet<>(); for (int i = 0; i < 16; i++) { int h = i * 65536; spread.add((h ^ (h >>> 16)) & 15); plain.add(h & 15); } // keys that differ only in high bits
        System.out.println("  16 keys 0, 65536, 131072, ...: buckets used with spreading " + spread.size() + ", without " + plain.size()); // 16 vs 1
        for (Object key : new Object[]{"Aa", "BB", "cat", null}) { int h = key == null ? 0 : key.hashCode(); System.out.print("  " + key + ": hashCode " + h + " -> bucket " + ((h ^ (h >>> 16)) & 15)); } System.out.println(); // the section 5 table

        System.out.println("Trace 3: when does a bucket become a tree? (compareTo is only called by tree bins)"); // header
        for (int initial : new int[]{64, 16}) { Map<K, Integer> t = new HashMap<>(initial); StringBuilder tr = new StringBuilder(); for (int i = 1; i <= 12; i++) { int before = compares; t.put(new K(i), i); if (compares > before && tr.indexOf("first") < 0) tr.append("first compareTo at entry ").append(i); } System.out.println("  initial capacity " + initial + ": " + tr); } // 9 with room, 11 when it must resize twice first

        System.out.println("Trace 4: removing inside a for-each over [1, 2, 3, 4, 5]"); // header
        for (int victim = 1; victim <= 5; victim++) { List<Integer> l = new ArrayList<>(List.of(1, 2, 3, 4, 5)); List<Integer> seen = new ArrayList<>(); String res; try { for (Integer x : l) { seen.add(x); if (x == victim) l.remove(x); } res = "no exception"; } catch (ConcurrentModificationException e) { res = "ConcurrentModificationException"; } System.out.println("  remove " + victim + ": " + res + ", visited " + seen + ", list now " + l); } // only the second-to-last is silent

        System.out.println("Trace 5: two equal objects in a HashSet");   // header
        Object[][] pairs = {{new EqOnly(1), new EqOnly(1)}, {new HashOnly(1), new HashOnly(1)}, {new Overload(1), new Overload(1)}, {new Rec(1), new Rec(1)}}; String[] names = {"equals only", "hashCode only", "equals(MyType) overload", "record"}; // four ways
        for (int i = 0; i < 4; i++) { Set<Object> s = new HashSet<>(); s.add(pairs[i][0]); boolean found = s.contains(pairs[i][1]); s.add(pairs[i][1]); System.out.println("  " + names[i] + ": contains(copy) = " + found + ", size after adding both = " + s.size()); } // only the record works

        System.out.println("Trace 6: sorting with a - b");     // header
        List<Integer> v = new ArrayList<>(List.of(Integer.MIN_VALUE, 1, Integer.MAX_VALUE, -1, 0)), w2 = new ArrayList<>(v); v.sort((a, b) -> a - b); w2.sort(Integer::compare); // overflow vs safe
        System.out.println("  (a, b) -> a - b: " + v); System.out.println("  Integer::compare: " + w2); // results

        System.out.println("Trace 7: equal priorities in a PriorityQueue"); // header
        record Job(String name, int prio, long seq) {}         // a job with an arrival number
        String[] jn = {"a", "b", "c", "d", "e", "f"}; PriorityQueue<Job> plainQ = new PriorityQueue<>(Comparator.comparingInt(Job::prio)), fairQ = new PriorityQueue<>(Comparator.comparingInt(Job::prio).thenComparingLong(Job::seq)); // without and with a tie-breaker
        for (int i = 0; i < 6; i++) { Job j = new Job(jn[i], i == 0 ? 0 : 1, i); plainQ.add(j); fairQ.add(j); } StringBuilder p1 = new StringBuilder(), p2 = new StringBuilder(); while (!plainQ.isEmpty()) p1.append(plainQ.poll().name()); while (!fairQ.isEmpty()) p2.append(fairQ.poll().name()); // a first, then five ties
        System.out.println("  arrival order abcdef, priorities 0,1,1,1,1,1: no tie-breaker polls " + p1 + ", with seq polls " + p2); // the heap is not stable

        System.out.println("Trace 8: views write through, copies do not"); // header
        Map<String, Integer> mm = new HashMap<>(Map.of("a", 1, "b", 0, "c", 2)); mm.keySet().remove("a"); mm.values().removeIf(x -> x == 0); System.out.println("  keySet().remove(\"a\") and values().removeIf(0) leave " + mm); // views of the map
        List<Integer> src = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6)); List<Integer> ro = Collections.unmodifiableList(src), copy = List.copyOf(src); src.subList(1, 4).clear(); System.out.println("  after subList(1, 4).clear(): source " + src + ", unmodifiable view " + ro + ", List.copyOf " + copy); // view vs copy
        try { Collections.nCopies(3, "x").set(0, "y"); } catch (UnsupportedOperationException e) { System.out.println("  Collections.nCopies(3, \"x\").set(...) -> UnsupportedOperationException"); } // immutable helper
    }
}
```
```text
Trace 1: when does a default HashMap resize?
  entry 13: 16 -> 32; entry 25: 32 -> 64; entry 49: 64 -> 128; entry 97: 128 -> 256;
  new HashMap<>(100): 100 entries, capacity 256, resizes 1
  HashMap.newHashMap(100): 100 entries, capacity 256, resizes 0
Trace 2: why HashMap spreads the hash
  16 keys 0, 65536, 131072, ...: buckets used with spreading 16, without 1
  Aa: hashCode 2112 -> bucket 0  BB: hashCode 2112 -> bucket 0  cat: hashCode 98262 -> bucket 7  null: hashCode 0 -> bucket 0
Trace 3: when does a bucket become a tree? (compareTo is only called by tree bins)
  initial capacity 64: first compareTo at entry 9
  initial capacity 16: first compareTo at entry 11
Trace 4: removing inside a for-each over [1, 2, 3, 4, 5]
  remove 1: ConcurrentModificationException, visited [1], list now [2, 3, 4, 5]
  remove 2: ConcurrentModificationException, visited [1, 2], list now [1, 3, 4, 5]
  remove 3: ConcurrentModificationException, visited [1, 2, 3], list now [1, 2, 4, 5]
  remove 4: no exception, visited [1, 2, 3, 4], list now [1, 2, 3, 5]
  remove 5: ConcurrentModificationException, visited [1, 2, 3, 4, 5], list now [1, 2, 3, 4]
Trace 5: two equal objects in a HashSet
  equals only: contains(copy) = false, size after adding both = 2
  hashCode only: contains(copy) = false, size after adding both = 2
  equals(MyType) overload: contains(copy) = false, size after adding both = 2
  record: contains(copy) = true, size after adding both = 1
Trace 6: sorting with a - b
  (a, b) -> a - b: [-1, 0, 1, 2147483647, -2147483648]
  Integer::compare: [-2147483648, -1, 0, 1, 2147483647]
Trace 7: equal priorities in a PriorityQueue
  arrival order abcdef, priorities 0,1,1,1,1,1: no tie-breaker polls afedcb, with seq polls abcdef
Trace 8: views write through, copies do not
  keySet().remove("a") and values().removeIf(0) leave {c=2}
  after subList(1, 4).clear(): source [1, 5, 6], unmodifiable view [1, 5, 6], List.copyOf [1, 2, 3, 4, 5, 6]
  Collections.nCopies(3, "x").set(...) -> UnsupportedOperationException
```
**What to notice:**
- Trace 1: the resize points match the section 5 table (13, 25, 49) and continue at 97. Pre-sizing with `newHashMap` avoids the one resize that `new HashMap<>(100)` still does.
- Trace 2: keys that differ only above bit 16 would all land in bucket 0 without the spreading step; with it they use all 16 buckets.
- Trace 3: with 64 buckets the first `compareTo` call comes with the 9th colliding key. With 16 buckets, entries 9 and 10 trigger resizes (16 → 32 → 64) and the tree appears at entry 11.
- Trace 4: four of the five removals throw; removing 4 ends the loop quietly and 5 is never visited.
- Trace 5: equals without hashCode, hashCode without equals, and an `equals(MyType)` overload all give a set of size 2. The record gives 1.
- Trace 6: `MIN_VALUE - x` overflows to a positive number, so the smallest value is sorted last.
- Trace 7: the five equal jobs come out as `fedcb`; with a sequence tie-breaker they come out in arrival order.
- Trace 8: `keySet()`, `values()`, `subList()` and the unmodifiable view all follow the original; `List.copyOf` does not.

## 16c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** HashMap's iteration order and five library methods, each written in simple code and compared with the JDK on 500 random cases.
>
> **Picture:** taking a toy apart and building your own copy: if yours behaves the same every time, you understand how it works.

Section 11 watched the framework behave. Here are six more pieces rebuilt in simple code and compared with the JDK on 500 random inputs each: HashMap's iteration order predicted from the bucket formula, and five library methods.

```java
import java.util.*;                                            // collections

public class Day44Builtins {                                   // collection built-ins rebuilt in simple code and checked on 500 random cases each
    static Random rnd = new Random(4444);                      // fixed seed
    static List<Integer> myHashOrder(List<Integer> keys) {     // predict HashMap's iteration order: buckets by spread hash, insertion order inside
        int cap = 16; LinkedHashSet<Integer> distinct = new LinkedHashSet<>(keys); // insertion order of first appearance
        while (distinct.size() > cap * 3 / 4) cap *= 2;        // double while size > 0.75 * capacity
        List<List<Integer>> b = new ArrayList<>(); for (int i = 0; i < cap; i++) b.add(new ArrayList<>()); // empty buckets
        for (int k : distinct) { int h = Integer.hashCode(k); b.get((h ^ (h >>> 16)) & (cap - 1)).add(k); } // place each key
        List<Integer> out = new ArrayList<>(); for (List<Integer> x : b) out.addAll(x); return out; } // bucket 0 first
    static int myBinarySearch(List<Integer> a, int key) { int lo = 0, hi = a.size() - 1; while (lo <= hi) { int mid = (lo + hi) >>> 1; int c = Integer.compare(a.get(mid), key); if (c < 0) lo = mid + 1; else if (c > 0) hi = mid - 1; else return mid; } return -(lo + 1); } // the JDK's indexedBinarySearch
    static void myReverse(List<Integer> a) { for (int i = 0, j = a.size() - 1; i < j; i++, j--) a.set(i, a.set(j, a.get(i))); } // swap from both ends
    static List<Integer> myHeapPolls(List<Integer> in) {       // a binary heap in an array, like PriorityQueue
        int[] h = new int[in.size()]; int n = 0; List<Integer> out = new ArrayList<>(); // heap storage
        for (int x : in) { int i = n++; h[i] = x; while (i > 0 && h[(i - 1) / 2] > h[i]) { int p = (i - 1) / 2, t = h[p]; h[p] = h[i]; h[i] = t; i = p; } } // sift up
        while (n > 0) { out.add(h[0]); h[0] = h[--n]; for (int i = 0; ; ) { int l = 2 * i + 1, r = l + 1, m = i; if (l < n && h[l] < h[m]) m = l; if (r < n && h[r] < h[m]) m = r; if (m == i) break; int t = h[m]; h[m] = h[i]; h[i] = t; i = m; } } // poll and sift down
        return out; }                                          // the polled order
    static Integer myFloor(List<Integer> keys, int x) { Integer best = null; for (int k : keys) if (k <= x && (best == null || k > best)) best = k; return best; } // linear scan
    static Integer myCeiling(List<Integer> keys, int x) { Integer best = null; for (int k : keys) if (k >= x && (best == null || k < best)) best = k; return best; } // linear scan

    public static void main(String[] args) {                   // 500 random cases per built-in
        int ho = 0, bs = 0, rv = 0, sc = 0, pq = 0, fc = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            List<Integer> keys = new ArrayList<>(); for (int i = 0, n = rnd.nextInt(80); i < n; i++) keys.add(rnd.nextInt(rnd.nextBoolean() ? 100 : 1 << 20)); // small and spread keys
            Map<Integer, Integer> hm = new HashMap<>(); for (int k : keys) hm.put(k, 0); if (new ArrayList<>(hm.keySet()).equals(myHashOrder(keys))) ho++; // HashMap order
            List<Integer> sorted = new ArrayList<>(keys); Collections.sort(sorted); int key = rnd.nextInt(120); int r1 = Collections.binarySearch(sorted, key), r2 = myBinarySearch(sorted, key); if (r1 == r2) bs++; // binarySearch (same index, even with duplicates)
            List<Integer> a = new ArrayList<>(keys), b = new ArrayList<>(keys); Collections.reverse(a); myReverse(b); if (a.equals(b)) rv++; // reverse
            int from = keys.isEmpty() ? 0 : rnd.nextInt(keys.size() + 1), to = from + (keys.size() == from ? 0 : rnd.nextInt(keys.size() - from + 1)); List<Integer> c = new ArrayList<>(keys), d = new ArrayList<>(); c.subList(from, to).clear(); for (int i = 0; i < keys.size(); i++) if (i < from || i >= to) d.add(keys.get(i)); if (c.equals(d)) sc++; // subList(from, to).clear()
            PriorityQueue<Integer> q = new PriorityQueue<>(); List<Integer> polls = new ArrayList<>(); for (int k : keys) q.add(k); while (!q.isEmpty()) polls.add(q.poll()); if (polls.equals(myHeapPolls(keys))) pq++; // PriorityQueue
            TreeMap<Integer, Integer> tm = new TreeMap<>(); for (int k : keys) tm.put(k, 0); int x = rnd.nextInt(1 << 20); if (Objects.equals(tm.floorKey(x), myFloor(keys, x)) && Objects.equals(tm.ceilingKey(x), myCeiling(keys, x))) fc++; // floor and ceiling
        }
        System.out.println("HashMap iteration order = bucket order: " + ho + "/" + T); // results
        System.out.println("Collections.binarySearch: " + bs + "/" + T); // results
        System.out.println("Collections.reverse: " + rv + "/" + T); // results
        System.out.println("subList(from, to).clear(): " + sc + "/" + T); // results
        System.out.println("PriorityQueue poll order: " + pq + "/" + T); // results
        System.out.println("TreeMap floorKey / ceilingKey: " + fc + "/" + T); // results
    }
}
```
```text
HashMap iteration order = bucket order: 500/500
Collections.binarySearch: 500/500
Collections.reverse: 500/500
subList(from, to).clear(): 500/500
PriorityQueue poll order: 500/500
TreeMap floorKey / ceilingKey: 500/500
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `HashMap` iteration | walks the table from bucket 0 up; inside a bucket, insertion order (a resize keeps it) | O(capacity + n) | O(1) |
| `Collections.binarySearch(list, key)` | the classic loop on `list.get(mid)`; returns `-(insertion point) − 1` when missing | O(log n) on `RandomAccess` lists | O(1) |
| `Collections.reverse(list)` | swaps from both ends towards the middle | O(n) | O(1) |
| `subList(a, b).clear()` | one `removeRange`: a single `System.arraycopy` shift | O(n) | O(1) |
| `PriorityQueue` add/poll | sift up after add; move the last element to the root and sift down after poll | O(log n) each | O(n) array |
| `TreeMap.floorKey` / `ceilingKey` | walks down the red-black tree, remembering the best candidate | O(log n) | O(1) |

**Worth remembering:** `HashMap`'s order is fully determined by the keys' hashes, the capacity and the insertion order. It looks random, but it is not; it just isn't a promise, and it changes when the table resizes.

## 17. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make choosing and using the right collection automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Design HashMap (706) and Design HashSet (705) with your own buckets and resizing.
2. LRU Cache (146) with `LinkedHashMap`, then again by hand with a HashMap + doubly linked list.
3. Insert Delete GetRandom O(1) (380): ArrayList + HashMap of indexes.
4. Top K Frequent Elements (347) and Sort Characters By Frequency (451), with a comparator chain.
5. My Calendar I (729) with `TreeMap.floorEntry`/`ceilingEntry`.
6. Write a `Point` class with a wrong `equals` (no `hashCode`) and show `HashSet` duplicates; then fix it with a record.
7. The [Day 44 practice set](day-44-practice-problems.md): 10 problems, each needing a specific collection or rule.

## 18. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Map:** `Collection` → `List` (ArrayList), `Set` (HashSet, LinkedHashSet, TreeSet), `Queue`/`Deque` (ArrayDeque, PriorityQueue); `Map` separate (HashMap, LinkedHashMap, TreeMap, EnumMap).
- **ArrayList:** 10, then ×1.5; O(1) get; O(n) middle insert. **HashMap:** 16 buckets, ×2 when size > 0.75 × capacity; hash `h ^ (h >>> 16)`, index `& (n − 1)`; treeify when a bucket passes 8 (capacity ≥ 64), back to a list at 6.
- **equals ⇒ same hashCode**; keys immutable; `equals(Object)` with `@Override`; records do it for you.
- **Comparable** (natural, inside) vs **Comparator** (external, chainable); never subtract; tree collections dedupe by `compareTo`.
- **Fail-fast:** modCount checked in `next()`; use `removeIf`/`Iterator.remove`; removing the second-to-last element skips silently.
- **Traps:** `remove(int)` vs `remove(Object)`, `Arrays.asList` is fixed-size, `List.of` has no nulls, `subList`/unmodifiable are views, `PriorityQueue` iterates unsorted, `ArrayDeque` has no nulls.

---

**Next:** [Day 44 practice problems](day-44-practice-problems.md), then [Day 45: lambdas and functional interfaces](day-45-lambdas-functional-interfaces.md).
