# Day 16: Hashing (HashMap, HashSet, and how they work inside)

## 1. Simple explanation
> **In one line:** a hash map turns a key into a bucket number, so finding, adding and removing take O(1) on average.
>
> **Picture:** a coat check: your ticket number tells the attendant exactly which hook to go to, without searching every hook.

**Hashing** turns a key (a name, an ID, a string) into a number, and uses that number to jump **straight** to the place where the value is stored. No searching through everything. That's why `HashMap.get` and `HashSet.contains` are **O(1) on average**, while `ArrayList.contains` is O(n).

**Child-level picture:** a school has 16 coat hooks numbered 0 to 15. The rule is "add up the letters of your name, divide by 16, and use the remainder as your hook number". To find your coat you don't check every hook: you do the sum and walk straight to your hook. Sometimes two kids get the same hook (a **collision**), so the hook holds a short chain of coats and you check just those few. When the school gets crowded, it buys 32 hooks and everyone moves (a **resize**).

- **HashMap<K, V>:** key → value ("document ID → status", "word → count").
- **HashSet<E>:** just keys, no values ("have I seen this ID before?"). Inside, it's literally a HashMap whose values are all the same dummy object.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Hash function** | A recipe that turns a key into an `int` (in Java: the key's `hashCode()` method) |
| **Hash code** | The `int` that `hashCode()` returns. Equal objects must have equal hash codes |
| **Bucket (bin)** | One slot of the internal array; it holds every entry whose hash lands there |
| **Collision** | Two different keys landing in the same bucket |
| **Chaining** | Handling collisions by keeping a small linked list (or tree) in each bucket. Java does this |
| **Load factor** | How full the table may get before it grows. Java's default is 0.75 |
| **Capacity** | Number of buckets. In `HashMap` always a power of two: 16, 32, 64... |
| **Threshold** | capacity × load factor. Passing it triggers a resize (16 × 0.75 = 12) |
| **Resize / rehash** | Making a table twice as big and moving every entry to its new bucket |
| **Treeification** | Turning a very long bucket chain into a red-black tree, so a bad bucket costs O(log n), not O(n) |
| **Amortized O(1)** | Most `put`s are O(1); the rare resize is O(n), but averaged over all puts it's still O(1) |
| **Bucket** | One slot of the map's internal array, holding the entries whose hashes land there (example: index `hash & (capacity − 1)`) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Key / value** | The label you look up, and what is stored under it | `"pen"` → `12` |
| **Entry (node)** | One key-value pair inside the map, plus its hash and a link to the next node | `pen=12` |
| **Bit mask `&`** | Keeps only the bits that are 1 in both numbers; `h & 15` keeps the low 4 bits | `37 & 15 = 5` |
| **Shift `>>>`** | Moves bits to the right, filling with zeros | `0xFF00 >>> 8 = 0xFF` |
| **XOR `^`** | Bit by bit: 1 where the bits differ | `6 ^ 3 = 5` |
| **Immutable** | Cannot change after it is made | `String`, `Integer`, a `record` |
| **Mutable key** | A key object whose fields can change after it is stored (dangerous) | an `ArrayList` used as a key |
| **Boxing** | Wrapping an `int` in an `Integer` object so it can live in a collection | `map.put(5, 1)` boxes 5 |
| **Frequency map** | A map from an item to how many times it appeared | `{ERROR=3, WARN=2}` |
| **Canonical key** | One standard form shared by all items of a group | sorted letters `"aet"` for eat, tea, ate |
| **Hash flooding** | An attack that sends many keys with the same hash to slow a server down | `"Aa"`, `"BB"`, `"AaBB"`, … |

## 3. Using HashMap and HashSet (the everyday API)
> **In one line:** `put`, `get`, `getOrDefault`, `merge`, `containsKey` and `entrySet` cover 95% of everyday use.
>
> **Picture:** the everyday buttons on a TV remote.

```java
import java.util.HashMap;  // the hash map
import java.util.HashSet;  // the hash set
import java.util.Map;  // the map interface
import java.util.Set;  // the set interface

public class HashBasics {  // everyday map and set calls
    public static void main(String[] args) {  // program starts here
        Map<String, Integer> stock = new HashMap<>(); // key = product, value = quantity
        stock.put("pen", 10);                    // add a new key
        stock.put("pen", 12);                    // same key: REPLACES the value (returns the old 10)
        stock.put("ink", 3);                     // another key
        System.out.println(stock.get("pen"));    // 12
        System.out.println(stock.get("cap"));    // null: missing key (careful with int unboxing!)
        System.out.println(stock.getOrDefault("cap", 0)); // 0: safe default
        System.out.println(stock.containsKey("ink"));     // true, O(1) average
        stock.merge("ink", 5, Integer::sum);     // ink = 3 + 5 = 8, in one lookup
        stock.putIfAbsent("cap", 1);             // only adds if "cap" is missing
        stock.remove("pen");                     // delete a key
        for (Map.Entry<String, Integer> e : stock.entrySet()) { // walk keys and values together
            System.out.println(e.getKey() + " -> " + e.getValue()); // order is NOT guaranteed
        }

        Set<Integer> seen = new HashSet<>();     // a set of ints
        System.out.println(seen.add(42));        // true: newly added
        System.out.println(seen.add(42));        // false: already there (no duplicates)
        System.out.println(seen.contains(42));   // true
        System.out.println(seen.size());         // 1
    }
}
```
**Watch out:** `int q = stock.get("cap");` throws a `NullPointerException` when the key is missing, because `null` can't unbox into an `int`. Use `getOrDefault`.

## 4. How HashMap works inside (Java 8 to 21)
> **In one line:** hashCode → spread the bits → bucket index → a chain (or a tree) of nodes; resize when 75% full.
>
> **Picture:** a post office: the PIN code picks the sorting box, and inside the box the clerk reads each address.

### Step 1: the key's `hashCode()`
Every object has `hashCode()`. Some built-in ones:
| Key type | `hashCode()` |
|---|---|
| `Integer` | the value itself (17 → 17) |
| `Long` | `(int)(v ^ (v >>> 32))`, folding the two 32-bit halves together |
| `Boolean` | 1231 for true, 1237 for false |
| `String` | `s[0]·31^(n−1) + s[1]·31^(n−2) + ... + s[n−1]`, cached inside the String after the first call (Day 9) |
| `record` / `List` | combined from the fields/elements (e.g. `31 * h + next`) |
| your class without an override | an "identity" number tied to that object (Day 10) |

### Step 2: spread the bits
```java
static final int hash(Object key) {            // this is the real JDK code (HashMap.hash)
    int h;  // holds the key's hash code while we mix it
    return (key == null) ? 0 : (h = key.hashCode()) ^ (h >>> 16); // mix the top 16 bits into the bottom 16
}
```
Why? The bucket index uses only the **lowest** bits (see step 3). Without mixing, keys that differ only in their high bits (like `Float`s or IDs that are multiples of 65,536) would all crash into the same bucket. A `null` key always gets hash 0, so it lives in bucket 0. `HashMap` allows one `null` key; `Hashtable` and `ConcurrentHashMap` don't.

### Step 3: pick the bucket
```java
int index = (table.length - 1) & hash;         // same as hash % table.length, but faster, and never negative
```
Because the capacity is a power of two (16 = `10000` in binary), `length − 1` is all ones (`01111`), so `&` keeps just the last 4 bits. This is quicker than `%` and can't give a negative index (no `Math.abs` trap from Day 7). It is also why `new HashMap<>(100)` actually makes 128 buckets: the size is rounded up to the next power of two.

### Step 4: the bucket holds a chain of nodes
```java
static class Node<K, V> {                      // simplified from the JDK
    final int hash;                            // the spread hash, kept so it's never recomputed
    final K key;                               // the key
    V value;                                   // the value (can change on put)
    Node<K, V> next;                           // next node in the same bucket (the chain)
}
```
**`put(key, value)`:**
1. If the table doesn't exist yet, create it. It's **lazy**: `new HashMap<>()` allocates no array until the first `put`; then it creates 16 buckets.
2. Compute `hash` and `index`.
3. Empty bucket? Put a new node there. Done.
4. Otherwise walk the chain: for each node, if `node.hash == hash && (node.key == key || key.equals(node.key))`, **replace** the value and return the old one.
5. Not found: add a new node at the **tail** of the chain (Java 8+; Java 7 added at the head).
6. If the chain is now longer than 8, **treeify** it (see below).
7. `size++`; if `size > threshold`, **resize**.

**`get(key)`:** compute `hash` and `index`, then check the nodes in that one bucket with the same `hash` + `equals` test. Comparing the stored `int hash` first is cheap and skips most `equals` calls.

### Step 5: collisions
```java
System.out.println("Aa".hashCode());           // 2112
System.out.println("BB".hashCode());           // 2112: a real collision ('A'·31 + 'a' = 'B'·31 + 'B')
```
Both land in the same bucket (index 0 of 16), so the bucket's chain has 2 nodes and `get("BB")` checks both with `equals`. A few collisions are normal and cheap. Lots of them in one bucket is what kills performance.

### Step 6: treeification (Java 8+)
If one bucket's chain grows past **8** nodes (`TREEIFY_THRESHOLD = 8`), the chain becomes a small **red-black tree** (`TreeNode`), so a lookup in that bucket is O(log n) instead of O(n). Two details:
- If the whole table has fewer than **64** buckets (`MIN_TREEIFY_CAPACITY`), HashMap **resizes** instead, since a small crowded table is better fixed by growing.
- When a resize shrinks a tree bucket to **6** or fewer nodes (`UNTREEIFY_THRESHOLD`), it turns back into a plain list.
Tree nodes are sorted by hash, then by `compareTo` if the keys are `Comparable`, then by a tie-breaking rule. This protects servers from **hash-flooding attacks**, where an attacker sends thousands of keys built to share one hash code (easy for Strings, as "Aa"/"BB" shows). The worst case of a single lookup becomes O(log n), not O(n).

### Step 7: resizing
When `size` passes `threshold` (12 for 16 buckets), HashMap makes a table **twice** as big and moves every node. The trick: with a power-of-two size, each node either **stays** at index `i` or moves to `i + oldCapacity`. Which one is decided by a single bit, `hash & oldCapacity`, so no hash is recomputed and each chain splits into a "low" and a "high" list in order. A resize is O(n), but it happens after 12, 24, 48, 96... puts, so the total work is about 2n: **amortized O(1)** per put (same argument as ArrayList growth in Day 8).

**Pre-size when you know the count:** `new HashMap<>(n)` means "n buckets", not "n entries", so it still resizes once you pass 0.75 × n. For n expected entries, use `HashMap.newHashMap(n)` (Java 19+) or `new HashMap<>((int) (n / 0.75f) + 1)`.

### Load factor 0.75: why that number?
It balances memory and speed. Lower (0.5) means fewer collisions but more empty buckets; higher (1.0) saves memory but makes chains longer. With 0.75 and a decent hash, the average chain is under 1 node and very few buckets ever hold more than 2 or 3 entries.

## 5. The `equals` / `hashCode` contract (the rule that breaks real systems)
> **In one line:** equal keys must have equal hash codes, or the map looks in the wrong bucket.
>
> **Picture:** two keys cut the same way must be filed under the same hook number, or you'll never find the second one.

1. If `a.equals(b)`, then `a.hashCode() == b.hashCode()`. **Must.**
2. Equal hash codes do **not** mean equal objects (collisions are allowed).
3. Both must use the **same fields**, and those fields shouldn't change while the object is a key.

**Bug 1: `equals` without `hashCode`.** Two "equal" `Point(1,2)` objects get different identity hash codes, land in different buckets, and `set.contains(new Point(1,2))` returns `false`. Fix: override both (or use a `record`, which generates both).

**Bug 2: changing a key after inserting it.**
```java
import java.util.ArrayList;  // a changeable list
import java.util.HashSet;  // the hash set
import java.util.List;  // the list interface
import java.util.Set;  // the set interface

public class MutableKeyBug {  // shows why a key must not change
    public static void main(String[] args) {  // program starts here
        List<Integer> key = new ArrayList<>(List.of(1, 2)); // a list used as a key
        Set<List<Integer>> set = new HashSet<>(); // a set of lists
        set.add(key);                            // stored in the bucket for hash([1, 2])
        key.add(3);                              // the key changes, so its hashCode changes
        System.out.println(set.contains(key));   // false: looks in the bucket for hash([1, 2, 3])
        System.out.println(set.contains(List.of(1, 2))); // false: right bucket, but equals fails now
        System.out.println(set.size());          // 1: the entry is still there, but unreachable
    }
}
```
That's a memory leak plus a lookup bug. Use immutable keys: `String`, `Integer`, records with final fields, `List.of(...)`.

## 6. Pattern 1: Frequency counting
> **In one line:** count how often each thing appears with `merge(key, 1, Integer::sum)`.
>
> **Picture:** a tally sheet for votes.

```java
import java.util.HashMap;  // the hash map
import java.util.Map;  // the map interface

public class WordCount {  // frequency-count demo
    public static void main(String[] args) {  // program starts here
        String log = "ERROR WARN ERROR INFO ERROR WARN"; // sample log levels
        Map<String, Integer> freq = new HashMap<>(); // level → count
        for (String w : log.split(" ")) {        // each word
            freq.merge(w, 1, Integer::sum);      // absent → 1, present → old + 1
        }
        System.out.println(freq.get("ERROR"));   // 3
        System.out.println(freq.get("WARN"));    // 2
    }
}
```
If the keys are small integers (0..999) or letters, an `int[]` is faster (Day 15).

## 7. Pattern 2: "Seen before?": Two Sum on an unsorted array
> **In one line:** for each element, ask "have I already seen the partner I need?", then remember the element.
>
> **Picture:** at a party, asking "is my dance partner here yet?" before writing your own name on the list.

```java
import java.util.HashMap;  // the hash map
import java.util.Map;  // the map interface

public class TwoSumHash {  // Two Sum on an unsorted array
    static int[] twoSum(int[] a, int target) {  // positions of two values that add up to target
        Map<Integer, Integer> indexOf = new HashMap<>(); // value → index where we saw it
        for (int j = 0; j < a.length; j++) {     // each element once
            int need = target - a[j];            // the partner we'd need
            Integer i = indexOf.get(need);       // seen it earlier?
            if (i != null) return new int[]{i, j}; // yes: done
            indexOf.putIfAbsent(a[j], j);        // remember this value (first index wins)
        }
        return new int[]{-1, -1};                // no pair
    }

    public static void main(String[] args) {  // program starts here
        int[] r = twoSum(new int[]{3, 9, 2, 7, 11}, 9); // 2 + 7 = 9
        System.out.println(r[0] + " " + r[1]);   // 2 3
    }
}
```
O(n) time, O(n) space, and the original indexes survive (unlike sort + two pointers, Day 14). Checking **before** inserting stops an element pairing with itself.

**Dry run: Two Sum on `[2, 7, 11, 15]` with target 9**

| i | a[i] | Need (9 − a[i]) | In the map? | Map afterwards |
|---|---|---|---|---|
| 0 | 2 | 7 | no | {2: 0} |
| 1 | 7 | 2 | **yes, at index 0** | answer `[0, 1]` |

Check **before** inserting. Then `[3, 3]` with target 6 works, and an element is never paired with itself.

## 8. Pattern 3: Prefix sum + HashMap (subarray sum = K, even with negatives)
> **In one line:** store how many times each prefix sum has occurred; a subarray sums to K when `prefix − K` was seen earlier.
>
> **Picture:** odometer readings again: two readings that differ by exactly K km mark a stretch of exactly K km.

If `prefix[j] − prefix[i] = K`, the slice between them sums to K. So for each running sum `p`, count how many earlier prefixes equal `p − K`.
```java
import java.util.HashMap;  // the hash map
import java.util.Map;  // the map interface

public class SubarraySumK {  // subarray-sum-equals-k demo
    static long count(int[] a, long k) {  // how many slices add up to exactly k (negatives allowed)
        Map<Long, Integer> seen = new HashMap<>(); // prefix sum → how many times seen
        seen.put(0L, 1);                         // the empty prefix (lets a slice start at index 0)
        long prefix = 0, total = 0;              // running sum, answer
        for (int x : a) {                        // each element
            prefix += x;                         // sum of a[0..j]
            total += seen.getOrDefault(prefix - k, 0); // earlier prefixes that make a slice summing to k
            seen.merge(prefix, 1, Integer::sum); // record this prefix
        }
        return total;  // the number of matching slices
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(count(new int[]{1, -1, 2, 1, -2, 3}, 2)); // prints 4: [1,-1,2] [2] [-1,2,1] [1,-2,3]
    }
}
```
This is what the sliding window (Day 15) **can't** do when numbers are negative. O(n) time, O(n) space.

**Dry run: count the subarrays with sum K = 3 in `[1, 2, 3]`**

| i | a[i] | prefix | prefix − K | Times seen | count | Map afterwards |
|---|---|---|---|---|---|---|
| start | | 0 | | | 0 | {0: 1} |
| 0 | 1 | 1 | −2 | 0 | 0 | {0: 1, 1: 1} |
| 1 | 2 | 3 | 0 | 1 | 1 (`[1, 2]`) | {0: 1, 1: 1, 3: 1} |
| 2 | 3 | 6 | 3 | 1 | **2** (`[3]`) | {…, 6: 1} |

The starting entry `{0: 1}` counts the subarrays that begin at index 0.

## 9. Pattern 4: Grouping by a computed key
> **In one line:** compute a key that is the same for everything in a group (a sorted word, a count signature) and group by it.
>
> **Picture:** sorting laundry by colour: the colour is the key, and each pile is a group.

```java
import java.util.ArrayList;  // list of words in a group
import java.util.Arrays;  // Arrays.sort on the letters
import java.util.LinkedHashMap;  // a map that remembers insertion order
import java.util.List;  // the list interface
import java.util.Map;  // the map interface

public class GroupAnagrams {  // group-by-key demo
    public static void main(String[] args) {  // program starts here
        String[] words = {"eat", "tea", "tan", "ate", "nat", "bat"}; // input
        Map<String, List<String>> groups = new LinkedHashMap<>(); // keeps groups in first-seen order
        for (String w : words) {                 // each word
            char[] c = w.toCharArray();          // its letters
            Arrays.sort(c);                      // sorted letters = the same for all anagrams
            String key = new String(c);          // "aet" for eat/tea/ate
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(w); // create the list on first use, then add
        }
        System.out.println(groups.values());     // [[eat, tea, ate], [tan, nat], [bat]]
    }
}
```

## 10. Which map or set? (HashMap family cheat sheet)
> **In one line:** HashMap for speed, LinkedHashMap for insertion order or LRU, TreeMap for sorted keys, ConcurrentHashMap for threads.
>
> **Picture:** choosing a container: a bin, a queue, a sorted shelf, or a locker with a lock.

| Class | Order | get/put | Nulls | Use when |
|---|---|---|---|---|
| `HashMap` / `HashSet` | none (can change after a resize) | O(1) avg | 1 null key, null values | default choice |
| `LinkedHashMap` / `LinkedHashSet` | insertion order (or access order) | O(1) avg | like HashMap | predictable output, **LRU cache** |
| `TreeMap` / `TreeSet` | sorted by key | O(log n) | no null keys | need sorted keys, floor/ceiling, ranges |
| `ConcurrentHashMap` | none | O(1) avg, thread-safe | **no** nulls | shared between threads |
| `Hashtable` | none | O(1) avg, every method synchronized | no nulls | legacy only: don't use |
| `EnumMap` | enum order | O(1), an array inside | no null keys | keys are an enum |
| `int[]` counts | index order | O(1), no hashing | n/a | keys are small integers or letters |

## 11. How it works inside: the rest of the family
> **In one line:** HashSet is a HashMap with dummy values; LinkedHashMap adds a linked list; TreeMap is a red-black tree; CHM locks per bucket.
>
> **Picture:** four buildings on the same foundation, each with a different floor plan.

### `HashSet`
```java
private transient HashMap<E, Object> map;      // the real storage
private static final Object PRESENT = new Object(); // one shared dummy value
public boolean add(E e) { return map.put(e, PRESENT) == null; } // true if the key was new
```
So everything about HashMap (buckets, resizing, treeification, the `hashCode` contract) applies to HashSet too.

### `LinkedHashMap`
A HashMap whose nodes are **also** linked in a doubly linked list (`before`, `after`), in insertion order. Iteration walks that list, so it's predictable and O(size), not O(capacity). With `new LinkedHashMap<>(16, 0.75f, true)` the list is in **access order** (every `get` moves the entry to the end), and overriding `removeEldestEntry` gives an LRU cache in about 5 lines (Practice Problem 12).

### `TreeMap`
A **red-black tree**: a binary search tree that stays roughly balanced by recolouring and rotating nodes. Height ≤ 2·log₂(n + 1), so `get/put/remove` are O(log n). It needs `compareTo` (or a `Comparator`), and it uses that instead of `equals`: if `compareTo` returns 0, the keys count as the same. Extras: `firstKey`, `floorKey(x)` (largest ≤ x), `ceilingKey(x)`, `headMap`, `tailMap`, `subMap`.

### `ConcurrentHashMap` (Java 8+)
Same buckets-and-chains idea, but safe for many threads. An empty bucket is filled with a lock-free **CAS** (compare-and-swap) operation; a busy bucket is locked by `synchronized` on its **first node only**, so threads working on different buckets never block each other. `get` takes no lock at all. Resizing is shared among the threads that happen to be writing. It forbids `null` keys and values, because `get` returning `null` must clearly mean "absent" when other threads may be changing the map.

### Iterating while changing: `ConcurrentModificationException`
HashMap counts structural changes in a `modCount` field. An iterator remembers the value it started with; if the map is changed (other than through `iterator.remove()`) during the loop, the next step throws `ConcurrentModificationException`. That's "fail-fast" behaviour. Use `map.entrySet().removeIf(e -> ...)` or an explicit iterator to delete safely while looping.

### Why HashMap iteration order looks random and changes
Iteration goes bucket 0, 1, 2, ..., so the order depends on hash codes and on capacity. After a resize, entries move to new buckets and the order can change. Never rely on it: tests that pass on one JDK can fail on another. Use LinkedHashMap or TreeMap for a stable order.

### Memory cost
Each entry is a `Node` object: a 12-byte header, plus hash, key, value and next fields, about **32 bytes** with compressed references. Add the boxed `Integer` key or value (16 bytes each, outside the −128..127 cache) and the table slot (4 bytes). So a `HashMap<Integer,Integer>` with 1 million entries uses roughly 60 to 80 MB, while two `int[]` arrays of 1 million use 8 MB. That's why CP solutions often swap HashMaps for arrays when keys are small.

## 12. Time and space complexity summary
> **In one line:** how much time and memory each hashing operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | HashMap / HashSet | TreeMap | ArrayList |
|---|---|---|---|
| get / contains | O(1) avg, O(log n) worst (treeified bucket) | O(log n) | O(n) (contains) |
| put / add | O(1) amortized | O(log n) | O(1) amortized (add at end) |
| remove | O(1) avg | O(log n) | O(n) |
| iterate all | O(capacity + n) | O(n), sorted | O(n) |
| memory per entry | ~32 to 48 bytes + boxed key/value | ~40 bytes + key/value | 4 bytes ref + object |

## 13. Common mistakes
> **In one line:** the bugs people really make with hashing, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Overriding `equals` without `hashCode` (or using different fields in each).
- Using a **mutable** object as a key and changing it afterwards.
- Unboxing `map.get(k)` straight into an `int` when the key may be missing (NPE).
- Comparing `Integer` values from a map with `==` (Day 2's cache trap: true up to 127, false for 128+).
- Assuming HashMap keeps insertion order.
- Removing entries inside a for-each over `keySet()` (ConcurrentModificationException).
- `new HashMap<>(n)` thinking it holds n entries without resizing (it holds 0.75 × n).
- Writing a weak `hashCode` such as `return 1;` or `return id % 10;`: everything collides, and lookups become O(n) or O(log n).
- Reaching for HashMap when the keys are 0..10⁶: an array is simpler and 5 to 10 times faster.
- Sharing a plain HashMap between threads: lost updates and, in Java 7, infinite loops during concurrent resizing. Use ConcurrentHashMap.

### Every-corner checklist (run through it before you say "done")
- **Null keys and values:** `HashMap` allows one `null` key and `null` values. `TreeMap`, `ConcurrentHashMap`, `Map.of` and `Set.of` throw an NPE on `null`. `Map.of("a", 1, "a", 2)` throws `IllegalArgumentException` (a duplicate key).
- **`getOrDefault` with a null value:** if the key is present with value `null`, you get `null`, not the default. Use `containsKey` to tell "absent" from "null".
- **Return values carry information:** `put` returns the old value (or `null`), and `Set.add` returns `false` for a duplicate. That gives a free duplicate check.
- **Array keys don't work:** `int[]` uses identity `equals`/`hashCode`, so `set.contains(new int[]{1, 2})` is `false`. Use `List.of(...)`, a record, or an encoded `String`/`long` key.
- **Unboxing a missing key:** `int y = map.get(k)` throws an NPE when `k` is absent.
- **Negative numbers and zeros** are fine as keys. In prefix-sum counting they are the reason a HashMap is needed instead of a sliding window.
- **Overflow in prefix sums:** use `long` keys (`Map<Long, Integer>`) when the sums can pass 2³¹.
- **Iteration order:** HashMap order is unspecified and can change after a resize or a JDK upgrade. Use `LinkedHashMap` (insertion order) or `TreeMap` (sorted) when the output order matters.
- **Collisions:** `"Aa"` and `"BB"` share a hash code. A crafted input full of colliding keys degrades the map (to O(log n) per operation with Java 8 trees). Never let user input pick both a key and its hash.
- **LRU in 3 lines:** `new LinkedHashMap<>(16, 0.75f, true)` (access order) plus `removeEldestEntry` returning `size() > cap`.

- **`Math.abs(hashCode()) % n` can be negative:** `"polygenelubricants".hashCode()` is `Integer.MIN_VALUE`, and its absolute value is still negative. Use `Math.floorMod(h, n)` or `(h & 0x7fffffff) % n`, as the JDK uses `h & (n − 1)`.
- **`Map.of` and `Set.of` have no fixed order either:** their iteration order is deliberately shuffled between JVM runs. Do not rely on it in tests.
- **`remove` while looping:** use `iterator.remove()`, `map.entrySet().removeIf(...)`, or collect the keys first. A for-each plus `map.remove` throws `ConcurrentModificationException`.
- **`computeIfAbsent` for grouping:** `groups.computeIfAbsent(key, k -> new ArrayList<>()).add(word)` avoids the "get, check null, put" dance and its typos.

## 14. Interview questions with answers
> **In one line:** short questions an interviewer asks about hashing, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **How does HashMap work internally?** An array of buckets. `put` computes `hashCode()`, spreads it (`h ^ (h >>> 16)`), picks bucket `(n − 1) & hash`, then walks that bucket's chain comparing hash and `equals`: replace on match, else append. When size passes capacity × 0.75 the table doubles. Chains longer than 8 become red-black trees (if capacity ≥ 64).
2. **What happens when two keys have the same hashCode?** They go to the same bucket and are told apart with `equals`. Lookups in that bucket get slower, but stay correct.
3. **Why must the capacity be a power of two?** So the bucket index is a cheap bit-mask `(n − 1) & hash` instead of `%`, and so a resize can split each bucket with a single bit test (`hash & oldCap`).
4. **What is the load factor and the default?** The fill level that triggers a resize: 0.75. Default capacity 16, so the first resize happens when the 13th entry is added.
5. **What changed in Java 8?** Long chains are treeified (O(log n) worst case per bucket), new nodes go at the tail instead of the head, and resizing keeps the order within buckets (Java 7's head insertion could create a cycle under concurrent resizing).
6. **Why are String and Integer good keys?** They're immutable, their `equals` and `hashCode` are consistent, and String caches its hash.
7. **HashMap vs Hashtable vs ConcurrentHashMap?** HashMap: not thread-safe, allows null. Hashtable: every method synchronized (slow), no nulls, legacy. ConcurrentHashMap: thread-safe with per-bucket locking and lock-free reads, no nulls.
8. **HashMap vs TreeMap?** O(1) average and no order, vs O(log n) and sorted keys with range queries (`floorKey`, `subMap`).
9. **How does HashSet ensure uniqueness?** It's a HashMap where the set elements are the keys, and a map's keys are unique by `hashCode` + `equals`.
10. **How do you find a subarray with sum K when numbers can be negative?** Prefix sums with a HashMap counting earlier prefix values; for each prefix `p` add `count[p − K]`. O(n).
11. **Can a HashMap's `get` be O(n)?** Before Java 8, yes, if every key collided. Since Java 8, a heavily collided bucket becomes a tree: O(log n). It can still be O(n) if keys aren't `Comparable` and collide on the full hash, because then the tree can't order them and may have to search both sides of each node.

12. **What does `h ^ (h >>> 16)` achieve?** It mixes the high 16 bits into the low 16. Small tables only look at the low bits, so without mixing, keys that differ only in their high bits would all land in the same bucket.
13. **Why does `put` return the old value?** So you can tell "new key" (`null`) from "replaced" without a second lookup, for example to count duplicates.
14. **When would you use a `TreeMap` even though it is slower?** When you need keys in sorted order or range questions: the next bigger key (`ceilingKey`), everything between two keys (`subMap`), or the smallest key (`firstKey`).
15. **How do you make a class a safe HashMap key in modern Java?** Make it a `record` (immutable fields, value-based `equals` and `hashCode` generated for you), or make the fields `final` and override both methods with the same fields.

## 15. Scenario-based questions
> **In one line:** real work situations where hashing decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A deduplication job keeps processed document IDs in an `ArrayList` and calls `contains` before each insert. With 2 million documents it runs for hours. Fix?**
   `ArrayList.contains` is O(n), so the whole job is O(n²) ≈ 4 × 10¹² comparisons. Switch to a `HashSet<Long>` (O(1) average per check), pre-sized with `HashSet.newHashSet(2_000_000)` on Java 19+. If IDs are dense small numbers, a `BitSet` uses even less memory.
2. **After a deploy, a cache keyed by a `CustomerKey` class always misses, though the same customers are requested again and again. What do you check first?**
   Whether `CustomerKey` overrides **both** `equals` and `hashCode` with the same fields, and whether any of those fields is mutable and changed after insertion. Turning it into a `record` fixes both problems.
3. **A REST endpoint builds a `HashMap` from user-supplied JSON field names. A security review warns about hash flooding. What's the risk, and what protects you?**
   An attacker can send thousands of names with the same String hash ("Aa"/"BB" combinations), making all of them land in one bucket. Before Java 8 that made each request O(n²) and could freeze the server. Java 8+ treeifies such buckets (Strings are `Comparable`), so lookups degrade only to O(log n). Also limit request size and field count.
4. **A report prints customer totals from a HashMap. QA says the order changed between environments and the diff tool flags every run. What's going on?**
   HashMap order depends on hash codes and capacity, and isn't part of its contract. Use `LinkedHashMap` for insertion order or `TreeMap` for sorted output, or sort the entries before printing.
5. **Two threads update a shared `HashMap<String,Integer>` of request counts with `map.put(k, map.get(k) + 1)`. Totals come out too low. Why, and how do you fix it?**
   HashMap isn't thread-safe, and "get then put" isn't atomic even on a thread-safe map: two threads read 5 and both write 6. Use `ConcurrentHashMap` with `map.merge(k, 1, Integer::sum)` (atomic per key), or `ConcurrentHashMap<String, LongAdder>` for very high contention.
6. **A service holds 50 million `HashMap<Long, Long>` entries and runs out of memory. Options?**
   Each entry costs about 70 to 80 bytes with two boxed `Long`s (a 32-byte node, two 16-byte Longs, and table slots). Options: primitive-key maps from a library (fastutil, Eclipse Collections, HPPC) that store `long[]` arrays directly (about 16 to 24 bytes per entry), a sorted `long[]` with binary search when the data rarely changes, or moving the data to an off-heap store or a database.
7. **A login service counts failed attempts per username in a `HashMap<String, Integer>` to lock accounts, and the map grows by millions of entries from bots trying random usernames. What do you change?**
   Unbounded keys from users is a memory leak. Count only for usernames that exist, expire entries (for example a `LinkedHashMap` with `removeEldestEntry`, or a cache library with time-based expiry), and cap the size. For very large scale, an approximate counter (a Count-Min Sketch) keeps memory fixed.
8. **A teammate uses a `HashSet<int[]>` to remember visited grid cells (`new int[]{r, c}`), but the BFS never ends. Why?**
   Arrays don't override `equals` and `hashCode`: two different `int[]{2, 3}` objects are "different" keys, so `contains` is always false and cells are revisited forever. Use a `boolean[][] visited`, encode the cell as one number (`r * cols + c`, or `(long) r << 32 | c`), or use a `record Cell(int r, int c)`, which gets value-based `equals` and `hashCode` automatically.

## 15b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small traces that show hash codes, buckets, resizing and the two hash-map patterns with real numbers.
>
> **Picture:** watching a post office sort letters: each letter's pin code decides which pigeonhole it goes into.

The program shows the inside of hashing with real numbers: how a String's hash is built, where keys land in a 16-bucket table, when the table grows, and how the two classic patterns move step by step.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | `"cat".hashCode()` built letter by letter | h = 31 × h + letter, giving 98262 |
| 2 | The bucket of five keys in a 16-slot table | spread = h ^ (h >>> 16), bucket = spread & 15 |
| 3 | `"Aa"` and `"BB"` | two different strings, the same hash 2112, the same bucket |
| 4 | Adding 1..13 to a toy table with load factor 0.75 | the 13th entry passes the threshold 12, and the capacity doubles to 32 |
| 5 | Two Sum on `3 9 2 7 11`, target 9 | the map before each step and the moment the partner is found |
| 6 | Subarray sum = 2 on `1 -1 2 1 -2 3` | the prefix, the partner prefix looked up, and the running count |

```java
import java.util.*;                                            // HashMap, Map, List

public class Day16Trace {                                      // prints the inside of hashing step by step
    public static void main(String[] args) {                   // runs the six traces
        System.out.println("Trace 1: \"cat\".hashCode()");     // header
        int h = 0;                                             // start at 0
        for (char c : "cat".toCharArray()) { int old = h; h = 31 * h + c; System.out.println("  31 * " + old + " + '" + c + "'(" + (int) c + ") = " + h); } // the String formula
        System.out.println("  JDK says " + "cat".hashCode());  // the same number
        System.out.println("Trace 2: buckets in a 16-slot table"); // header
        for (String k : List.of("pen", "ink", "cat", "Aa", "polygenelubricants")) { // five keys
            int hc = k.hashCode(), spread = hc ^ (hc >>> 16);  // the JDK's mixing step
            System.out.println("  " + k + ": hash " + hc + ", spread " + spread + ", bucket " + (spread & 15)); // low 4 bits
        }
        System.out.println("Trace 3: a collision");            // header
        System.out.println("  \"Aa\".hashCode() = " + "Aa".hashCode() + ", \"BB\".hashCode() = " + "BB".hashCode() + ", equals: " + "Aa".equals("BB")); // same hash, different strings
        Map<String, Integer> m = new HashMap<>(); m.put("Aa", 1); m.put("BB", 2); // both in one bucket
        System.out.println("  map finds Aa=" + m.get("Aa") + " and BB=" + m.get("BB")); // equals tells them apart
        System.out.println("Trace 4: when the table grows");   // header
        int cap = 16, size = 0;                                // the default start
        for (int i = 1; i <= 13; i++) {                        // add 13 keys
            size++;                                            // one more entry
            if (size > cap * 3 / 4) { System.out.println("  entry " + i + ": size " + size + " > threshold " + (cap * 3 / 4) + " -> capacity " + cap + " becomes " + (cap * 2)); cap *= 2; } // resize rule
        }
        System.out.println("  final capacity " + cap + ", next resize after " + (cap * 3 / 4) + " entries"); // 32 and 24
        System.out.println("Trace 5: Two Sum, target 9");      // header
        int[] a = {3, 9, 2, 7, 11}; Map<Integer, Integer> seen = new HashMap<>(); // data and value -> index
        for (int j = 0; j < a.length; j++) {                   // each element once
            int need = 9 - a[j];                               // the partner
            Integer i = seen.get(need);                        // seen before?
            System.out.println("  j=" + j + " value " + a[j] + " needs " + need + " -> " + (i == null ? "not seen, store " + a[j] + "->" + j : "found at index " + i)); // the step
            if (i != null) break;                              // done
            seen.putIfAbsent(a[j], j);                         // remember it
        }
        System.out.println("Trace 6: subarray sum = 2");       // header
        int[] b = {1, -1, 2, 1, -2, 3}; Map<Long, Integer> pref = new HashMap<>(); pref.put(0L, 1); long p = 0, total = 0; // prefix counts start with the empty prefix
        for (int x : b) {                                      // each element
            p += x; int add = pref.getOrDefault(p - 2, 0); total += add; pref.merge(p, 1, Integer::sum); // look up the partner prefix, then record this one
            System.out.println("  value " + x + " prefix " + p + " looks for " + (p - 2) + " found " + add + " total " + total); // the step
        }
    }
}
```
```text
Trace 1: "cat".hashCode()
  31 * 0 + 'c'(99) = 99
  31 * 99 + 'a'(97) = 3166
  31 * 3166 + 't'(116) = 98262
  JDK says 98262
Trace 2: buckets in a 16-slot table
  pen: hash 110873, spread 110872, bucket 8
  ink: hash 104422, spread 104423, bucket 7
  cat: hash 98262, spread 98263, bucket 7
  Aa: hash 2112, spread 2112, bucket 0
  polygenelubricants: hash -2147483648, spread -2147450880, bucket 0
Trace 3: a collision
  "Aa".hashCode() = 2112, "BB".hashCode() = 2112, equals: false
  map finds Aa=1 and BB=2
Trace 4: when the table grows
  entry 13: size 13 > threshold 12 -> capacity 16 becomes 32
  final capacity 32, next resize after 24 entries
Trace 5: Two Sum, target 9
  j=0 value 3 needs 6 -> not seen, store 3->0
  j=1 value 9 needs 0 -> not seen, store 9->1
  j=2 value 2 needs 7 -> not seen, store 2->2
  j=3 value 7 needs 2 -> found at index 2
Trace 6: subarray sum = 2
  value 1 prefix 1 looks for -1 found 0 total 0
  value -1 prefix 0 looks for -2 found 0 total 0
  value 2 prefix 2 looks for 0 found 2 total 2
  value 1 prefix 3 looks for 1 found 1 total 3
  value -2 prefix 1 looks for -1 found 0 total 3
  value 3 prefix 4 looks for 2 found 1 total 4
```
**What to notice:**
- Trace 1: a String's hash depends on every character and on their order, so `"tac"` gets a different hash.
- Trace 2: the bucket is just the low 4 bits of the spread hash; nothing else is needed for 16 buckets.
- Trace 3: collisions are normal. The map still finds both keys, by comparing with `equals` inside the bucket.
- Trace 4: `new HashMap<>(16)` holds only 12 entries before its first resize.
- Trace 5: the map stores what we have seen, so the partner of 7 (which is 2) is found in one lookup.
- Trace 6: the empty prefix 0 (stored before the loop) is what lets the slice `[1, -1, 2]` starting at index 0 be counted.

## 15c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the hash functions and map helpers used in this note, as plain Java with their cost.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

Sections 4 and 11 explain the map's insides in words. Here every hash function and map helper used in this note is written as plain Java and checked against the JDK.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `String.hashCode()` | s[0]·31ⁿ⁻¹ + … + s[n−1], wrapping in `int` | `h = 31 * h + c` for each char | O(n) the first time, then cached | O(1) |
| `Integer.hashCode(x)` | the value itself | `x` | O(1) | O(1) |
| `Long.hashCode(x)` | folds 64 bits into 32 | `(int) (x ^ (x >>> 32))` | O(1) | O(1) |
| `Boolean.hashCode(b)` | two fixed primes | `b ? 1231 : 1237` | O(1) | O(1) |
| `Objects.hash(a, b, …)` / `List.hashCode()` | combine element hashes | `h = 31 * h + (e == null ? 0 : e.hashCode())`, starting at 1 | O(n) | O(1) (plus a varargs array for `Objects.hash`) |
| `map.merge(k, 1, Integer::sum)` | add 1, or start at 1 | `Integer v = map.get(k); map.put(k, v == null ? 1 : v + 1);` | O(1) average | O(1) |
| `map.putIfAbsent(k, v)` | store only if missing (or mapped to `null`) | `if (map.get(k) == null) map.put(k, v);` | O(1) average | O(1) |
| `map.computeIfAbsent(k, f)` | get, or create and store | `if (!map.containsKey(k)) map.put(k, f.apply(k)); return map.get(k);` | O(1) average + f | O(1) |

The program checks every plain version against the JDK on random data, then shows three traps.

```java
import java.util.*;                                            // HashMap, HashSet, List, Objects, Random

public class Day16Builtins {                                   // plain versions of the hash functions and map helpers
    static int myStringHash(String s) { int h = 0; for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i); return h; } // String.hashCode
    static int myLongHash(long x) { return (int) (x ^ (x >>> 32)); } // Long.hashCode
    static int myListHash(List<?> l) { int h = 1; for (Object e : l) h = 31 * h + (e == null ? 0 : e.hashCode()); return h; } // List.hashCode and Objects.hash
    static <K> void myMergeAdd(Map<K, Integer> m, K k) { Integer v = m.get(k); m.put(k, v == null ? 1 : v + 1); } // merge(k, 1, Integer::sum)
    static <K, V> V myComputeIfAbsent(Map<K, V> m, K k, java.util.function.Function<K, V> f) { if (!m.containsKey(k)) m.put(k, f.apply(k)); return m.get(k); } // computeIfAbsent (no null values)
    public static void main(String[] args) {                   // compare each plain version with the JDK
        Random r = new Random(1616);                           // fixed seed
        int bad = 0;                                           // mismatches
        for (int t = 0; t < 50000; t++) {                      // random values
            StringBuilder sb = new StringBuilder(); for (int i = r.nextInt(12); i > 0; i--) sb.append((char) (32 + r.nextInt(95))); String s = sb.toString(); // random text
            if (s.hashCode() != myStringHash(s)) bad++;        // String
            int x = r.nextInt(); if (Integer.hashCode(x) != x) bad++; // Integer
            long y = r.nextLong(); if (Long.hashCode(y) != myLongHash(y)) bad++; // Long
            boolean b = r.nextBoolean(); if (Boolean.hashCode(b) != (b ? 1231 : 1237)) bad++; // Boolean
            Integer p = r.nextInt(4) == 0 ? null : r.nextInt(100); String q = r.nextBoolean() ? null : s; // values that may be null
            if (Objects.hash(p, q, y) != myListHash(Arrays.asList(p, q, y))) bad++; // Objects.hash
            if (List.of(x, s).hashCode() != myListHash(List.of(x, s))) bad++; // List.hashCode
        }
        Map<Integer, Integer> m1 = new HashMap<>(), m2 = new HashMap<>(); // merge two ways
        Map<Integer, List<Integer>> g1 = new HashMap<>(), g2 = new HashMap<>(); // group two ways
        for (int t = 0; t < 100000; t++) {                     // random keys
            int k = r.nextInt(500); m1.merge(k, 1, Integer::sum); myMergeAdd(m2, k); // counts
            g1.computeIfAbsent(k % 17, z -> new ArrayList<>()).add(k); myComputeIfAbsent(g2, k % 17, z -> new ArrayList<>()).add(k); // groups
        }
        if (!m1.equals(m2) || !g1.equals(g2)) bad++;           // same results
        Map<String, Integer> pa = new HashMap<>(), pb = new HashMap<>(); // putIfAbsent two ways
        for (int t = 0; t < 10000; t++) { String k = "k" + r.nextInt(50); int v = r.nextInt(); pa.putIfAbsent(k, v); if (pb.get(k) == null) pb.put(k, v); } // first value wins
        if (!pa.equals(pb)) bad++;                             // same contents
        System.out.println("mismatches: " + bad);              // expect 0
        int h = "polygenelubricants".hashCode();               // a famous hash
        System.out.println("hash " + h + ", Math.abs = " + Math.abs(h) + ", Math.abs % 10 = " + Math.abs(h) % 10 + ", floorMod(h, 10) = " + Math.floorMod(h, 10)); // trap 1
        Integer a1 = 127, a2 = 127, b1 = 128, b2 = 128;        // boxed values
        System.out.println("127 == 127: " + (a1 == a2) + ", 128 == 128: " + (b1 == b2) + ", 128 equals 128: " + b1.equals(b2)); // trap 2
        Set<int[]> cells = new HashSet<>(); cells.add(new int[]{1, 2}); // an array as a key
        System.out.println("set contains a new {1, 2}: " + cells.contains(new int[]{1, 2}) + "; with List.of: " + new HashSet<>(List.of(List.of(1, 2))).contains(List.of(1, 2))); // trap 3
    }
}
```
```text
mismatches: 0
hash -2147483648, Math.abs = -2147483648, Math.abs % 10 = -8, floorMod(h, 10) = 2
127 == 127: true, 128 == 128: false, 128 equals 128: true
set contains a new {1, 2}: false; with List.of: true
```
**What to notice:**
- Zero mismatches. The JDK's hash functions really are these one-line formulas.
- `Math.abs("polygenelubricants".hashCode())` is still negative, so `Math.abs(h) % 10` is −8: a bucket number that does not exist. `Math.floorMod(h, 10)` gives 2, and the JDK's `h & (n − 1)` never goes negative either.
- `Integer` objects 127 and 127 are the same cached object, but 128 and 128 are two objects: `==` says false. Compare map values with `equals` (or unbox first).
- `new int[]{1, 2}` used as a set element is found only by the very same array object, because arrays use identity hash codes.

## 16. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that hashing becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Contains Duplicate (217), Contains Duplicate II (219).
2. Two Sum (1).
3. Valid Anagram (242), Group Anagrams (49).
4. Intersection of Two Arrays (349, 350).
5. Subarray Sum Equals K (560), Contiguous Array (525).
6. Longest Consecutive Sequence (128).
7. Isomorphic Strings (205), Word Pattern (290).
8. Top K Frequent Elements (347).
9. LRU Cache (146).
10. Design HashMap (706): build one yourself with an array of chains.

**Practice:** solve [day-16-practice-problems.md](day-16-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 17. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Hashing = key → `hashCode()` → spread → bucket `(n − 1) & hash` → chain → `equals`.
- Default 16 buckets, load factor 0.75, resize (double) when size > 12, 24, 48...
- Collisions are chained; chains over 8 become red-black trees (when capacity ≥ 64).
- O(1) average, amortized for `put`; worst O(log n) since Java 8.
- `equals` ⇒ same `hashCode`; override both; keep keys immutable.
- HashSet = HashMap with a dummy value.
- Order: none (HashMap), insertion/access (LinkedHashMap), sorted (TreeMap).
- Threads: ConcurrentHashMap + `merge`, never a plain HashMap.
- Patterns: frequency count, seen-before (Two Sum), prefix sum + map (sum = K), group by key.

**Next:** Day 17, stacks and queues.
