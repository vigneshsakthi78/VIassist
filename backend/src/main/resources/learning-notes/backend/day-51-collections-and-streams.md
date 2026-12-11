# Backend Day 51: Java Collections and Streams in Production Code (a HashMap that lost an entry when its key changed, a HashSet with two "equal" objects because hashCode was forgotten, 2,000 keys with one hash code costing 1,001 comparisons per lookup unless the keys were Comparable (21), the for-each removal that throws and the one that silently skips an element, four lists that look alike and behave differently, ArrayList and HashMap growth checked by reflection, stream laziness traced call by call, collectors and their exceptions, and timings: LinkedList.get(i) about 443–485 ms against 0.31–0.38 ms for ArrayList, boxed reduce about 45.24–175 ms against 1.15–1.63 ms for a loop, and a parallel subtraction that gave a different answer)

**Goal:**
- Use `List`, `Set`, `Map`, `Deque` and streams the way they actually behave, not the way they look: hashing contracts, fail-fast iterators, views versus copies, unmodifiable versus immutable, laziness, and boxing costs.
- Know the internals interviewers ask about: how `HashMap` finds a key, when it resizes, what treeification does, how `ArrayList` grows, why `LinkedList` is rarely the answer.
- Ready for: "What happens if you don't override hashCode?", "How does HashMap work?", "Why did I get ConcurrentModificationException?", "ArrayList or LinkedList?", "Are streams faster than loops?", "When should I use parallel streams?", "What's the difference between List.of and Arrays.asList?".

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs.
- `CollectionsPitfalls` and `StreamsBehaviour` print the same output every run; each gave the same md5 on 3 runs.
- `CollectionsTimed` is timed; its ranges come from 7 runs (6 before the build plus the one pasted).
- The growth of `ArrayList` and `HashMap` was read with reflection, which needs `--add-opens java.base/java.util=ALL-UNNAMED`; that program and its real output are shown in section 4 as a separate block, because the build that pastes outputs runs plain `java`.
- Internals beyond what the programs show (bucket layout, treeify thresholds) are described as I know them from the OpenJDK source, not run.
- **Three things a run showed me:**
  - **A key you change after `put` is lost, but still there.** After mutating the key, `get` with the same object and with a fresh equal key both returned `null`, while `size()` was 1 and `containsValue` was true: the entry sits in the bucket of the old hash.
  - **Bad hash codes hurt far more when keys aren't `Comparable`.** With all 2,000 keys in one bucket, `HashMap` turned it into a tree, but without `compareTo` it still searched it like a list: 1,001 comparisons per lookup on average, against 21 for `Comparable` keys.
  - **Removing the second-to-last element inside a for-each doesn't throw.** Removing `"c"` from `[a, b, c, d]` finished with `[a, b, d]` and no exception, and `d` was never visited, because `hasNext()` only compares the cursor with the new size. Removing `"b"` threw `ConcurrentModificationException`. Fail-fast is best-effort.
- Builds on backend [Day 34](day-34-java-memory-model-concurrency.md) (concurrent collections), [Day 50](day-50-generics-reflection-annotations.md) (generics), [Day 26](day-26-performance-pools-virtual-threads.md) (thread pools); the java-dsa track covers the algorithms behind them.

---

## 1. Simple explanation
> **In one line:** pick the collection by how you access it, keep the hashing contract, never change what a collection depends on behind its back, and treat streams as lazy pipelines, not faster loops.
>
> **Picture:** a library. An `ArrayList` is a numbered shelf (jump to slot 500 instantly); a `LinkedList` is a treasure hunt where each book says where the next one is; a `HashMap` is a wall of pigeonholes labelled by a code computed from the book's title, so if you change the title after filing it, nobody can find it again.

| You need | Use | Avoid |
|---|---|---|
| a list you read by index or iterate | `ArrayList` | `LinkedList` (slow by index, more memory) |
| add or remove at both ends | `ArrayDeque` | `Stack`, `LinkedList` |
| lookup by key | `HashMap` (presize if you know the count) | a list scanned with `equals` |
| keys in order, ranges, floor/ceiling | `TreeMap` | sorting a `HashMap` every time |
| insertion order or LRU | `LinkedHashMap` | — |
| a fixed list nobody may change | `List.of` / `List.copyOf` | `Collections.unmodifiableList` over a list others still change |
| many threads | `ConcurrentHashMap`, `CopyOnWriteArrayList` (read-mostly) | `Collections.synchronizedMap` plus compound checks |

## 2. Key definitions
> **In one line:** the words you need for this topic.
>
> **Picture:** the label on each drawer.

| Term | Meaning |
|---|---|
| `equals`/`hashCode` contract | equal objects must have equal hash codes; hash codes should spread unequal objects |
| Bucket | a slot of `HashMap`'s table, chosen by `(h ^ h >>> 16) & (capacity − 1)` (as I know it) |
| Load factor | 0.75 by default: the table doubles when size exceeds capacity × 0.75 |
| Treeification | a bucket with 8 or more entries (and a table of at least 64) becomes a red-black tree, as I know it |
| Fail-fast iterator | throws `ConcurrentModificationException` when the collection was structurally changed other than through the iterator; best-effort, not guaranteed |
| `modCount` | the counter of structural changes that fail-fast iterators compare against |
| View | a collection backed by another (`subList`, `keySet`, `unmodifiableList`, `Arrays.asList`): changes show through |
| Unmodifiable vs immutable | unmodifiable: you can't change it through this reference; immutable: nobody can |
| Lazy stream | intermediate operations do nothing until a terminal operation pulls elements through |
| Stateful operation | `sorted`, `distinct`: must see many or all elements before passing any on |
| Short-circuiting | `limit`, `findFirst`, `anyMatch`, `takeWhile`: stop early |
| Boxing | wrapping `int` in `Integer`; costs allocation and indirection |
| Associative | `(a op b) op c == a op (b op c)`; required for parallel `reduce` |

## 3. HashMap and the hashing contract
> **In one line:** `HashMap` finds a bucket by hash code and confirms with `equals`; break either and entries vanish or duplicate.
>
> **Picture:** pigeonholes labelled by a code from the title; inside a pigeonhole you read titles to find the right book.

```java
import java.util.*;

public class CollectionsPitfalls {
    static class MutableKey { String id; MutableKey(String id) { this.id = id; }
        public boolean equals(Object o) { return o instanceof MutableKey k && k.id.equals(id); } public int hashCode() { return id.hashCode(); } }
    static class NoHash { final String id; NoHash(String id) { this.id = id; } public boolean equals(Object o) { return o instanceof NoHash k && k.id.equals(id); } }   // hashCode forgotten
    static long compares = 0;
    static class Bad { final int v; Bad(int v) { this.v = v; } public int hashCode() { return 42; } public boolean equals(Object o) { compares++; return o instanceof Bad b && b.v == v; } }
    static class BadComparable extends Bad implements Comparable<BadComparable> { BadComparable(int v) { super(v); } public int compareTo(BadComparable o) { compares++; return Integer.compare(v, o.v); } }

    public static void main(String[] a) {
        System.out.println("1) a key changed after it was put in a HashMap");
        Map<MutableKey, String> m = new HashMap<>(); MutableKey k = new MutableKey("order-1"); m.put(k, "paid");
        k.id = "order-2";
        System.out.println("  get(same object): " + m.get(k) + ", get(new key order-1): " + m.get(new MutableKey("order-1")) + ", size: " + m.size() + ", containsValue(paid): " + m.containsValue("paid"));
        System.out.println("2) equals without hashCode");
        Set<NoHash> s = new HashSet<>(); s.add(new NoHash("x")); s.add(new NoHash("x"));
        System.out.println("  two equal objects in a HashSet: size " + s.size() + ", contains(new x): " + s.contains(new NoHash("x")) + ", equals: " + new NoHash("x").equals(new NoHash("x")));
        System.out.println("3) every key with the same hash code (2,000 keys, then look each one up)");
        for (boolean cmp : new boolean[]{false, true}) {
            Map<Bad, Integer> bm = new HashMap<>(); for (int i = 0; i < 2000; i++) bm.put(cmp ? new BadComparable(i) : new Bad(i), i);
            compares = 0; for (int i = 0; i < 2000; i++) bm.get(cmp ? new BadComparable(i) : new Bad(i));
            System.out.printf("  %-30s %,10d equals/compareTo calls for 2,000 lookups (%,.0f per lookup)%n", cmp ? "keys are Comparable:" : "keys are not Comparable:", compares, compares / 2000.0);
        }
        System.out.println("4) removing while iterating");
        List<String> l = new ArrayList<>(List.of("a", "b", "c", "d"));
        try { for (String x : l) if (x.equals("b")) l.remove(x); } catch (ConcurrentModificationException e) { System.out.println("  remove 'b' in for-each: ConcurrentModificationException, list now " + l); }
        l = new ArrayList<>(List.of("a", "b", "c", "d"));
        for (String x : l) if (x.equals("c")) l.remove(x);
        System.out.println("  remove 'c' (second to last) in for-each: no exception, list " + l + ", and 'd' was never visited");
        l = new ArrayList<>(List.of("a", "b", "c", "d")); for (Iterator<String> it = l.iterator(); it.hasNext(); ) if (it.next().equals("b")) it.remove();
        System.out.println("  Iterator.remove: " + l);
        l = new ArrayList<>(List.of("a", "b", "c", "d")); l.removeIf(x -> x.compareTo("b") <= 0);
        System.out.println("  removeIf(<= b): " + l);
        System.out.println("5) lists that look alike");
        String[] arr = {"x", "y"}; List<String> asList = Arrays.asList(arr);
        System.out.println("  Arrays.asList: set ok -> " + tryOp(() -> asList.set(0, "X")) + ", array now " + Arrays.toString(arr) + "; add -> " + tryOp(() -> asList.add("z")));
        System.out.println("  List.of: set -> " + tryOp(() -> List.of("x").set(0, "X")) + "; contains(null) -> " + tryOp(() -> List.of("x").contains(null)));
        List<String> backing = new ArrayList<>(List.of("x")); List<String> view = Collections.unmodifiableList(backing); List<String> copy = List.copyOf(backing);
        backing.add("y");
        System.out.println("  unmodifiableList is a view: after backing.add, view " + view + ", List.copyOf " + copy + "; view.add -> " + tryOp(() -> view.add("z")));
        List<Integer> big = new ArrayList<>(List.of(1, 2, 3, 4, 5)); List<Integer> sub = big.subList(1, 3); sub.set(0, 20);
        System.out.println("  subList(1,3).set(0, 20) changes the parent: " + big + "; after parent.add, sub.size() -> " + tryOp(() -> { big.add(6); return sub.size(); }));
        System.out.println("6) boxed numbers");
        Integer a1 = 127, a2 = 127, b1 = 128, b2 = 128;
        System.out.println("  Integer 127 == 127: " + (a1 == a2) + ", 128 == 128: " + (b1 == b2) + ", 128 equals 128: " + b1.equals(b2) + ", Integer 1 equals Long 1: " + Integer.valueOf(1).equals(Long.valueOf(1)));
        List<Integer> nums = new ArrayList<>(List.of(10, 20, 30)); nums.remove(Integer.valueOf(10)); nums.remove(1);
        System.out.println("  list [10,20,30]: remove(Integer.valueOf(10)) then remove(1) -> " + nums + " (remove(int) is by index)");
    }
    interface Op { Object run(); }
    static String tryOp(Op o) { try { Object r = o.run(); return "ok" + (r instanceof Boolean || r instanceof Integer ? " (" + r + ")" : ""); } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }
}
```

Real output (JDK 21):

```text
1) a key changed after it was put in a HashMap
  get(same object): null, get(new key order-1): null, size: 1, containsValue(paid): true
2) equals without hashCode
  two equal objects in a HashSet: size 2, contains(new x): false, equals: true
3) every key with the same hash code (2,000 keys, then look each one up)
  keys are not Comparable:        2,002,999 equals/compareTo calls for 2,000 lookups (1,001 per lookup)
  keys are Comparable:               41,598 equals/compareTo calls for 2,000 lookups (21 per lookup)
4) removing while iterating
  remove 'b' in for-each: ConcurrentModificationException, list now [a, c, d]
  remove 'c' (second to last) in for-each: no exception, list [a, b, d], and 'd' was never visited
  Iterator.remove: [a, c, d]
  removeIf(<= b): [c, d]
5) lists that look alike
  Arrays.asList: set ok -> ok, array now [X, y]; add -> UnsupportedOperationException
  List.of: set -> UnsupportedOperationException; contains(null) -> NullPointerException
  unmodifiableList is a view: after backing.add, view [x, y], List.copyOf [x]; view.add -> UnsupportedOperationException
  subList(1,3).set(0, 20) changes the parent: [1, 20, 3, 4, 5]; after parent.add, sub.size() -> ConcurrentModificationException
6) boxed numbers
  Integer 127 == 127: true, 128 == 128: false, 128 equals 128: true, Integer 1 equals Long 1: false
  list [10,20,30]: remove(Integer.valueOf(10)) then remove(1) -> [20] (remove(int) is by index)
```

- **Mutable keys (part 1):** the entry was stored in the bucket for `"order-1".hashCode()`. After the change, `get(k)` looks in the bucket for `"order-2"` and finds nothing; a new `"order-1"` key goes to the right bucket but `equals` now fails. The entry stays forever (size 1). Use immutable keys: records, `String`, or fields that never change.
- **Forgotten `hashCode` (part 2):** two equal objects got different identity hash codes, landed in different buckets, and the set kept both; `contains` with a third equal object returned `false`. Records, Lombok's `@EqualsAndHashCode` or IDE generation keep the two in sync.
- **One hash code for everything (part 3):** every key landed in one bucket. As I know it, `HashMap` turns a bucket of 8+ entries into a red-black tree ordered by hash, then by `compareTo` if the keys are `Comparable`. With `Comparable` keys a lookup took about 21 comparisons (log₂ 2,000 ≈ 11, plus `equals` checks); without, the tree can't decide left or right and searches both sides: 1,001 per lookup, the same as a list. Attackers who can choose keys (HTTP parameters, JSON field names) use this; `String` keys are `Comparable`, which is part of the defence.

## 4. How ArrayList and HashMap grow
> **In one line:** both grow by copying into a bigger array; presizing skips the copies.
>
> **Picture:** moving house to a bigger flat every time the shelves are full.

This program reads the private arrays by reflection; it was run separately with `java --add-opens java.base/java.util=ALL-UNNAMED Grow.java` on the same JDK:

```java
import java.lang.reflect.*; import java.util.*;
public class Grow { public static void main(String[] a) throws Exception {
    Field f = ArrayList.class.getDeclaredField("elementData"); f.setAccessible(true);
    ArrayList<Integer> l = new ArrayList<>(); int prev = -1; StringBuilder sb = new StringBuilder("caps:");
    sb.append(" ").append(((Object[]) f.get(l)).length);
    for (int i = 0; i < 2000; i++) { l.add(i); int c = ((Object[]) f.get(l)).length; if (c != prev) { sb.append(" ").append(c); prev = c; } }
    System.out.println(sb);
    Field t = HashMap.class.getDeclaredField("table"); t.setAccessible(true);
    HashMap<Integer,Integer> m = new HashMap<>(); prev = -1; sb = new StringBuilder("hashmap table:");
    for (int i = 0; i < 200; i++) { m.put(i, i); int c = ((Object[]) t.get(m)).length; if (c != prev) { sb.append(" ").append(c).append("@").append(i + 1); prev = c; } }
    System.out.println(sb + " | new HashMap<>(100) table after 1 put: " + len(t, 100) + ", (13): " + len(t, 13));
}
static int len(Field t, int cap) throws Exception { HashMap<Integer,Integer> m = new HashMap<>(cap); m.put(1,1); return ((Object[]) t.get(m)).length; } }
```

Real output (JDK 21):

```text
caps: 0 10 15 22 33 49 73 109 163 244 366 549 823 1234 1851 2776
hashmap table: 16@1 32@13 64@25 128@49 256@97 512@193 | new HashMap<>(100) table after 1 put: 128, (13): 16
```

- **ArrayList:** an empty `new ArrayList<>()` has no array (capacity 0); the first `add` makes 10; then each growth is old + old/2 (15, 22, 33, ...). Adding n elements copies fewer than about 3n elements in total (2,000 adds copied 10 + 15 + ... + 1,851 = 5,541), so `add` is amortised O(1).
- **HashMap:** the table is created on the first `put` with 16 buckets and doubles when the size passes 75%: at the 13th, 25th, 49th entry. `new HashMap<>(100)` got 128 buckets, the next power of two, which still resizes at 97 entries (128 × 0.75 = 96). To hold 100 entries without resizing, `HashMap.newHashMap(100)` (Java 19+) computes the capacity for you; `new HashMap<>(13)` gave 16 buckets, which resize at the 13th.
- **What a resize costs:** every entry is moved to the new table. The timed run in section 7 measured presizing for 1,000,000 entries.

## 5. Iterators, views and "immutable" lists
> **In one line:** change a collection only through the iterator you're using, and know whether you hold a view or a copy.
>
> **Picture:** reading a guest list while someone else crosses names out.

Parts 4 to 6 of the run above:

- **For-each removal, dry run of the quirk:** `[a, b, c, d]`, the iterator's cursor after returning `c` is 3. `l.remove("c")` makes the size 3. `hasNext()` checks `cursor != size`: 3 != 3 is false, so the loop ends without calling `next()`, which is where the modification check lives. No exception, and `d` was never visited. Removing `b` (cursor 2, size 3) calls `next()`, which sees the changed `modCount` and throws.
- **The fixes:** `Iterator.remove()`, `removeIf` (one pass, the right choice for lists), or collect what to remove and remove it afterwards.
- **Four lists:**

| | `set` | `add`/`remove` | Sees later changes to its source | `null` elements |
|---|---|---|---|---|
| `Arrays.asList(array)` | yes, writes through to the array | `UnsupportedOperationException` | it *is* the array | allowed |
| `List.of(...)` | no | no | no source | `NullPointerException`, even for `contains(null)` |
| `Collections.unmodifiableList(list)` | no | no | **yes** (a view) | as the source |
| `List.copyOf(list)` | no | no | no (a copy) | `NullPointerException` |

- **`subList` is a view:** `set` on it changed the parent; after the parent was changed structurally, using the sublist threw `ConcurrentModificationException`.
- **Boxed equality:** `==` on `Integer` compares references; values from −128 to 127 are cached, so 127 == 127 was true and 128 == 128 false. `Integer.valueOf(1).equals(Long.valueOf(1))` is false: different types. And `list.remove(1)` removes index 1, while `remove(Integer.valueOf(10))` removes the value.

## 6. Streams: lazy pipelines
> **In one line:** a stream pulls one element at a time through all the steps, does nothing until a terminal operation, and can be used only once.
>
> **Picture:** an assembly line that only starts when someone at the end asks for a finished item.

```java
import java.util.*;
import java.util.stream.*;

public class StreamsBehaviour {
    public static void main(String[] a) {
        System.out.println("1) streams are lazy and go element by element");
        List<String> trace = new ArrayList<>();
        List<Integer> r = Stream.of(1, 2, 3, 4, 5, 6).filter(x -> { trace.add("f" + x); return x % 2 == 0; }).map(x -> { trace.add("m" + x); return x * 10; }).limit(2).toList();
        System.out.println("  filter even, map x10, limit 2 -> " + r + ", calls: " + String.join(" ", trace) + " (5 and 6 never looked at)");
        trace.clear();
        r = Stream.of(3, 1, 2).peek(x -> trace.add("p" + x)).sorted().map(x -> { trace.add("m" + x); return x; }).toList();
        System.out.println("  peek, sorted, map -> calls: " + String.join(" ", trace) + " (sorted waits for every element)");
        trace.clear();
        Stream<Integer> lazy = Stream.of(1, 2, 3).map(x -> { trace.add("m" + x); return x; });
        System.out.println("  a stream without a terminal operation ran " + trace.size() + " map calls");
        lazy.count();
        System.out.println("  count() on a sized stream ran " + trace.size() + " map calls (allowed since Java 9 when the count is known)");
        System.out.println("  reusing a consumed stream -> " + tryOp(() -> lazy.count()));
        System.out.println("2) collectors");
        List<String> words = List.of("kafka", "redis", "java", "jvm", "sql", "spring", "rest", "jpa");
        System.out.println("  groupingBy(length, TreeMap, counting): " + words.stream().collect(Collectors.groupingBy(String::length, TreeMap::new, Collectors.counting())));
        System.out.println("  partitioningBy(starts with j): " + words.stream().collect(Collectors.partitioningBy(w -> w.startsWith("j"))));
        System.out.println("  toMap(first letter -> word) -> " + tryOp(() -> words.stream().collect(Collectors.toMap(w -> w.charAt(0), w -> w))));
        System.out.println("  toMap with a merge function (keep both): " + words.stream().collect(Collectors.toMap(w -> w.charAt(0), w -> w, (x, y) -> x + "+" + y, TreeMap::new)));
        System.out.println("  joining: " + words.stream().filter(w -> w.length() == 4).collect(Collectors.joining(", ", "[", "]")));
        System.out.println("3) results you can or can't change");
        List<String> t1 = words.stream().toList(); List<String> t2 = words.stream().collect(Collectors.toList());
        System.out.println("  Stream.toList().add -> " + tryOp(() -> t1.add("x")) + "; collect(Collectors.toList()).add -> " + tryOp(() -> t2.add("x")) + " (" + t2.getClass().getSimpleName() + " here; not promised by the docs)");
        System.out.println("  Stream.of(\"a\", null).toList() -> " + tryOp(() -> Stream.of("a", null).toList()) + "; Collectors.toUnmodifiableList with null -> " + tryOp(() -> Stream.of("a", null).collect(Collectors.toUnmodifiableList())));
        System.out.println("4) other everyday pieces");
        System.out.println("  flatMap of lists: " + Stream.of(List.of(1, 2), List.of(3), List.<Integer>of()).flatMap(List::stream).toList());
        System.out.println("  iterate + takeWhile: " + Stream.iterate(1, x -> x * 3).takeWhile(x -> x < 100).toList());
        record Emp(String name, String dept, int salary) {}
        List<Emp> emps = List.of(new Emp("asha", "eng", 120), new Emp("ravi", "eng", 100), new Emp("li", "ops", 90), new Emp("sam", "ops", 95));
        System.out.println("  highest paid per dept: " + emps.stream().collect(Collectors.groupingBy(Emp::dept, TreeMap::new, Collectors.collectingAndThen(Collectors.maxBy(Comparator.comparingInt(Emp::salary)), o -> o.get().name()))));
        System.out.println("  average salary: " + emps.stream().mapToInt(Emp::salary).average().orElse(0) + ", summary: " + emps.stream().mapToInt(Emp::salary).summaryStatistics());
        System.out.println("  sorted by dept, then salary descending: " + emps.stream().sorted(Comparator.comparing(Emp::dept).thenComparing(Emp::salary, Comparator.reverseOrder())).map(Emp::name).toList());
        System.out.println("  Optional chain: " + emps.stream().filter(e -> e.salary() > 200).findFirst().map(Emp::name).orElse("nobody above 200"));
    }
    interface Op { Object run(); }
    static String tryOp(Op o) { try { Object r = o.run(); return "ok" + (r instanceof Map || r instanceof Long ? " " + r : ""); } catch (RuntimeException e) { return e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : ""); } }
}
```

Real output (JDK 21):

```text
1) streams are lazy and go element by element
  filter even, map x10, limit 2 -> [20, 40], calls: f1 f2 m2 f3 f4 m4 (5 and 6 never looked at)
  peek, sorted, map -> calls: p3 p1 p2 m1 m2 m3 (sorted waits for every element)
  a stream without a terminal operation ran 0 map calls
  count() on a sized stream ran 0 map calls (allowed since Java 9 when the count is known)
  reusing a consumed stream -> IllegalStateException: stream has already been operated upon or closed
2) collectors
  groupingBy(length, TreeMap, counting): {3=3, 4=2, 5=2, 6=1}
  partitioningBy(starts with j): {false=[kafka, redis, sql, spring, rest], true=[java, jvm, jpa]}
  toMap(first letter -> word) -> IllegalStateException: Duplicate key j (attempted merging values java and jvm)
  toMap with a merge function (keep both): {j=java+jvm+jpa, k=kafka, r=redis+rest, s=sql+spring}
  joining: [java, rest]
3) results you can or can't change
  Stream.toList().add -> UnsupportedOperationException; collect(Collectors.toList()).add -> ok (ArrayList here; not promised by the docs)
  Stream.of("a", null).toList() -> ok; Collectors.toUnmodifiableList with null -> NullPointerException
4) other everyday pieces
  flatMap of lists: [1, 2, 3]
  iterate + takeWhile: [1, 3, 9, 27, 81]
  highest paid per dept: {eng=asha, ops=sam}
  average salary: 101.25, summary: IntSummaryStatistics{count=4, sum=405, min=90, average=101.250000, max=120}
  sorted by dept, then salary descending: [asha, ravi, sam, li]
  Optional chain: nobody above 200
```

- **Dry run of part 1:** `limit(2)` asks for an element; 1 goes through `filter` (f1) and fails; 2 passes (f2), is mapped (m2) and taken; 3 fails (f3); 4 passes (f4, m4) and the limit is reached. 5 and 6 are never touched. Operations run per element, not stage by stage.
- **`sorted` is a barrier:** all three `peek` calls came before any `map`.
- **Nothing runs without a terminal operation,** and `count()` on a stream whose size is known skipped `map` entirely (Java 9+ may skip work that can't change the count). Don't put side effects in `map` or `peek` that you rely on.
- **Collectors:** `toMap` without a merge function throws on a duplicate key, naming both values; pass a merge function and a map factory. `groupingBy` with `TreeMap::new` gives sorted keys; `counting()` gives `Long`.
- **Mutable or not:** `Stream.toList()` (Java 16+) returned an unmodifiable list that allowed `null`; `Collectors.toList()` returned an `ArrayList` here, but the docs don't promise mutability; `toUnmodifiableList` rejected `null`.
- **`groupingBy` + `maxBy` returns `Optional`** inside the map; `collectingAndThen` unwraps it.

## 7. What costs what (timed)
> **In one line:** data layout and boxing dominate; the stream API itself costs little on primitives.
>
> **Picture:** the same trip by car, by bus with many stops, and on foot.

```java
import java.util.*;
import java.util.stream.*;

// Common collection and stream choices, timed. Best of 3 rounds after 2 warm-ups; checksums printed so nothing is optimised away.
public class CollectionsTimed {
    interface Body { long run(); }
    static void time(String name, Body b) {
        long best = Long.MAX_VALUE, sum = 0;
        for (int r = 0; r < 5; r++) { long t0 = System.nanoTime(); sum = b.run(); long t = System.nanoTime() - t0; if (r >= 2) best = Math.min(best, t); }
        System.out.printf("  %-52s %9.2f ms  (checksum %d)%n", name, best / 1e6, sum);
    }
    public static void main(String[] a) {
        int n = 100_000; List<Integer> al = new ArrayList<>(), ll = new LinkedList<>();
        for (int i = 0; i < n; i++) { al.add(i); ll.add(i); }
        System.out.println("lists of 100,000 Integers:");
        time("ArrayList: 10,000 get(i) at random places", () -> { long s = 0; Random r = new Random(1); for (int i = 0; i < 10_000; i++) s += al.get(r.nextInt(n)); return s; });
        time("LinkedList: 10,000 get(i) at random places", () -> { long s = 0; Random r = new Random(1); for (int i = 0; i < 10_000; i++) s += ll.get(r.nextInt(n)); return s; });
        time("ArrayList: iterate and sum", () -> { long s = 0; for (int x : al) s += x; return s; });
        time("LinkedList: iterate and sum", () -> { long s = 0; for (int x : ll) s += x; return s; });
        time("ArrayList: 20,000 add(0, x) (insert at the front)", () -> { List<Integer> l = new ArrayList<>(); for (int i = 0; i < 20_000; i++) l.add(0, i); return l.size(); });
        time("LinkedList: 20,000 add(0, x)", () -> { List<Integer> l = new LinkedList<>(); for (int i = 0; i < 20_000; i++) l.add(0, i); return l.size(); });
        time("ArrayDeque: 20,000 addFirst(x)", () -> { ArrayDeque<Integer> d = new ArrayDeque<>(); for (int i = 0; i < 20_000; i++) d.addFirst(i); return d.size(); });
        System.out.println("maps with 1,000,000 entries:");
        time("HashMap default capacity: 1,000,000 puts", () -> { Map<Integer, Integer> m = new HashMap<>(); for (int i = 0; i < 1_000_000; i++) m.put(i, i); return m.size(); });
        time("HashMap presized (HashMap.newHashMap(1,000,000))", () -> { Map<Integer, Integer> m = HashMap.newHashMap(1_000_000); for (int i = 0; i < 1_000_000; i++) m.put(i, i); return m.size(); });
        time("TreeMap: 1,000,000 puts", () -> { Map<Integer, Integer> m = new TreeMap<>(); for (int i = 0; i < 1_000_000; i++) m.put(i, i); return m.size(); });
        int[] arr = new int[10_000_000]; for (int i = 0; i < arr.length; i++) arr[i] = i % 1000;
        List<Integer> boxed = new ArrayList<>(arr.length); for (int x : arr) boxed.add(x);
        System.out.println("summing 10,000,000 numbers:");
        time("for loop over int[]", () -> { long s = 0; for (int x : arr) s += x; return s; });
        time("IntStream.of(int[]).asLongStream().sum()", () -> IntStream.of(arr).asLongStream().sum());
        time("List<Integer>.stream().mapToLong(x -> x).sum()", () -> boxed.stream().mapToLong(x -> x).sum());
        time("List<Integer>.stream().reduce(0L, ...) (boxed Long)", () -> boxed.stream().reduce(0L, (s, x) -> s + x, Long::sum));
        time("IntStream...parallel().sum() (common pool)", () -> IntStream.of(arr).parallel().asLongStream().sum());
        System.out.println("a non-associative reduce (subtraction) on 1..1,000:");
        int seq = IntStream.rangeClosed(1, 1000).reduce(0, (x, y) -> x - y), par = IntStream.rangeClosed(1, 1000).parallel().reduce(0, (x, y) -> x - y);
        System.out.println("  sequential " + seq + ", parallel " + par + " -> " + (seq == par ? "same" : "DIFFERENT") + "; common pool parallelism " + java.util.concurrent.ForkJoinPool.commonPool().getParallelism());
    }
}
```

Real output (JDK 21):

```text
lists of 100,000 Integers:
  ArrayList: 10,000 get(i) at random places                 0.33 ms  (checksum 500987739)
  LinkedList: 10,000 get(i) at random places              454.45 ms  (checksum 500987739)
  ArrayList: iterate and sum                                0.38 ms  (checksum 4999950000)
  LinkedList: iterate and sum                               0.67 ms  (checksum 4999950000)
  ArrayList: 20,000 add(0, x) (insert at the front)         9.79 ms  (checksum 20000)
  LinkedList: 20,000 add(0, x)                              0.76 ms  (checksum 20000)
  ArrayDeque: 20,000 addFirst(x)                            0.44 ms  (checksum 20000)
maps with 1,000,000 entries:
  HashMap default capacity: 1,000,000 puts                 50.62 ms  (checksum 1000000)
  HashMap presized (HashMap.newHashMap(1,000,000))         27.92 ms  (checksum 1000000)
  TreeMap: 1,000,000 puts                                  81.75 ms  (checksum 1000000)
summing 10,000,000 numbers:
  for loop over int[]                                       1.15 ms  (checksum 4995000000)
  IntStream.of(int[]).asLongStream().sum()                  1.16 ms  (checksum 4995000000)
  List<Integer>.stream().mapToLong(x -> x).sum()           12.47 ms  (checksum 4995000000)
  List<Integer>.stream().reduce(0L, ...) (boxed Long)     174.84 ms  (checksum 4995000000)
  IntStream...parallel().sum() (common pool)                0.47 ms  (checksum 4995000000)
a non-associative reduce (subtraction) on 1..1,000:
  sequential -500500, parallel 0 -> DIFFERENT; common pool parallelism 7
```

Ranges over 7 runs (6 before the build plus the one above):

| Operation | Time |
|---|---|
| ArrayList: 10,000 random `get(i)` (100,000 elements) | 0.31–0.38 ms |
| LinkedList: the same | 443–485 ms |
| ArrayList: iterate and sum 100,000 | 0.27–0.38 ms |
| LinkedList: iterate and sum | 0.39–0.80 ms |
| ArrayList: 20,000 `add(0, x)` | 9.74–10.62 ms |
| LinkedList: 20,000 `add(0, x)` | 0.55–1.16 ms |
| ArrayDeque: 20,000 `addFirst` | 0.44–0.67 ms |
| HashMap default: 1,000,000 puts | 37.22–58.98 ms |
| HashMap presized: 1,000,000 puts | 12.80–35.27 ms |
| TreeMap: 1,000,000 puts | 80.45–94.90 ms |
| for loop over `int[]`, 10,000,000 | 1.15–1.63 ms |
| `IntStream` sum | 1.16–1.47 ms |
| `List<Integer>` stream, `mapToLong`, sum | 9.31–18.82 ms |
| `List<Integer>` stream, `reduce` with boxed `Long` | 45.24–175 ms |
| `IntStream` parallel sum (common pool, 7 threads) | 0.41–0.69 ms |

- **`LinkedList.get(i)` walks the list:** about 443–485 ms for 10,000 random reads against 0.31–0.38 ms; iterating a `LinkedList` was somewhat slower (0.39–0.80 against 0.27–0.38 ms). The one thing it wins, inserting at the front, `ArrayDeque` did as fast or faster.
- **Presizing a `HashMap`** was faster in every run (12.80–35.27 against 37.22–58.98 ms): no resizes, no entries moved; both still pay for boxing 1,000,000 `Integer` keys and values. `TreeMap` was slower (80.45–94.90 ms) because each put walks a tree.
- **Streams over primitives cost the same as a loop** (1.16–1.47 against 1.15–1.63 ms). The expensive part is boxing: summing a `List<Integer>` was about 6 to 16 times slower than an `int[]`, and `reduce` into a boxed `Long` allocated a new object per element: 45.24–175 ms.
- **Parallel helped this sum** (0.41–0.69 ms) because the work splits evenly and an array splits cheaply. As I know it, parallel streams use the shared common pool, so a blocking task in one request slows every other parallel stream in the JVM; keep them for CPU-only work on big arrays.
- **A non-associative `reduce` gave a different answer in parallel:** subtraction over 1..1,000 was −500,500 sequentially and 0 in parallel in these runs. `reduce` needs an associative operation and a real identity.

## 8. Where this bites in a backend
> **In one line:** the same rules, in the code you write every day.
>
> **Picture:** the bugs that reach production.

- **JPA entities in a `HashSet`:** an id-based `hashCode` changes when the entity is saved and gets its id, so the entity is "lost" in the set (part 1 again). As I know it, the common advice is a constant or business-key-based `hashCode` for entities.
- **Request parameters as map keys:** attacker-chosen keys with colliding hash codes; `String` keys are protected by `Comparable` trees (part 3).
- **Caching a list returned by a repository** and later modifying it: share `List.copyOf`, not the original or an unmodifiable view.
- **DTO mapping with streams:** `toMap` on a field that isn't unique throws in production with real data; decide the merge rule.
- **Parallel streams inside request handlers:** they share one pool with every other request.

## 9. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `HashMap`, `HashSet` | hash table; set is a map with dummy values | parts 1–3 |
| `HashMap.newHashMap(n)` | a map sized to hold n entries without resizing (Java 19+) | presized timing |
| `TreeMap` | red-black tree, sorted keys | sorted collectors, timing |
| `ArrayList`, `LinkedList`, `ArrayDeque` | array list; doubly linked list; circular array deque | timings |
| `Iterator.remove()`, `removeIf` | safe removal while iterating | part 4 |
| `Arrays.asList`, `List.of`, `List.copyOf`, `Collections.unmodifiableList`, `subList` | the four lists and a view | part 5 |
| `Stream.filter/map/limit/sorted/peek/flatMap/takeWhile/iterate` | intermediate operations | laziness trace |
| `toList()`, `Collectors.toList/toMap/groupingBy/partitioningBy/counting/joining/maxBy/collectingAndThen/toUnmodifiableList` | terminal collection | collectors |
| `IntStream`, `mapToInt`, `summaryStatistics`, `asLongStream` | primitive streams | sums, statistics |
| `Comparator.comparing(...).thenComparing(..., reverseOrder())` | multi-key sorting | sorting employees |
| `parallel()`, `ForkJoinPool.commonPool()` | parallel streams and their shared pool | parallel sum, subtraction |
| `Field.setAccessible` (with `--add-opens`) | read private arrays | growth check |

## 10. Common mistakes
> **In one line:** each of these came up in a run above.
>
> **Picture:** the incident board.

1. Mutating a field used in `hashCode` while the object is a key or in a set.
2. Overriding `equals` without `hashCode` (or the reverse).
3. A constant or weak `hashCode`, worse with non-`Comparable` keys.
4. Removing from a list inside a for-each; "it didn't throw" isn't "it worked" (an element was skipped).
5. Calling `add` on `Arrays.asList` or `List.of`.
6. Handing out `Collections.unmodifiableList` of a list you keep changing, expecting a snapshot.
7. Using `subList` after changing the parent.
8. Comparing boxed numbers with `==`.
9. `list.remove(1)` meaning the value 1.
10. `toMap` without a merge function on non-unique keys.
11. Relying on side effects in `map`/`peek`, or reusing a stream.
12. `reduce` with a non-associative operation or a wrong identity, especially in parallel.
13. `LinkedList` "because we insert a lot" while also reading by index.
14. Boxed streams in hot paths; parallel streams with blocking work.

## 11. Every-corner checklist
> **In one line:** go through this in a code review.
>
> **Picture:** the reviewer's card.

- [ ] Map keys and set elements are immutable in the fields `equals`/`hashCode` use.
- [ ] `equals` and `hashCode` use the same fields (records do this for you).
- [ ] Removal during iteration uses `Iterator.remove` or `removeIf`.
- [ ] Lists returned or cached are copies (`List.copyOf`) when the source may change.
- [ ] No `add` on fixed-size or unmodifiable lists; no `null` in `List.of`.
- [ ] Boxed values compared with `equals`; `remove(Object)` vs `remove(int)` intended.
- [ ] `toMap` has a merge function, or uniqueness is guaranteed and tested.
- [ ] Streams have no side effects in intermediate steps; a stream is consumed once.
- [ ] Primitive streams for numbers in hot paths; presized maps for known large sizes.
- [ ] Parallel streams only for CPU-bound work on large, splittable data; associative operations.

## 12. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **How does `HashMap.get` work?** Compute the key's `hashCode`, spread it (`h ^ h >>> 16`), pick the bucket with `& (n − 1)`, then walk the bucket comparing hash and `equals`; a large bucket is a tree.
2. **What if `hashCode` isn't overridden but `equals` is?** Equal objects land in different buckets: duplicates in sets, failed lookups (part 2).
3. **When does `HashMap` resize?** When the size passes capacity × 0.75: at 13 entries for the default 16 buckets; it doubles and moves every entry.
4. **What is treeification?** A bucket of 8+ entries (in a table of 64+) becomes a red-black tree, so lookups are O(log n) even with collisions, best when keys are `Comparable`.
5. **Why `ConcurrentModificationException` in a single thread?** The list was structurally modified outside its iterator; the iterator detected the changed `modCount` on `next()`.
6. **ArrayList vs LinkedList?** ArrayList almost always: O(1) index, compact memory, cache-friendly; LinkedList's O(1) insert needs you to already be at the node, and `ArrayDeque` covers both ends.
7. **`List.of` vs `Arrays.asList` vs `unmodifiableList`?** See the table in section 5: fixed-size and write-through; immutable and null-hostile; a read-only view.
8. **Are streams lazy?** Yes: nothing runs until a terminal operation, elements go one by one through the pipeline, and short-circuiting stops early.
9. **Streams or loops for speed?** On primitives about the same; boxing is what costs (6–16× here); write what's clearer, then measure hot paths.
10. **When are parallel streams a good idea?** Large, CPU-bound, easily split data (arrays, ranges) with associative operations and no blocking; they share the common pool.
11. **Why can `reduce` give different results in parallel?** Each chunk starts from the identity and partial results are combined; that's only equal to the sequential result if the operation is associative and the identity is neutral.
12. **`Collectors.toList()` vs `Stream.toList()`?** `Stream.toList()` is unmodifiable (and allows nulls); `Collectors.toList()` makes no promise about mutability (an `ArrayList` in practice).

## 13. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **A cache grows without bound although keys repeat.** Keys without proper `equals`/`hashCode`, or mutated keys; check the key class.
2. **An entity added to a `Set` can't be removed after `save()`.** Its `hashCode` depends on the generated id.
3. **A batch job sometimes skips records when it removes processed ones.** Removal inside a for-each; the skip is silent when the removed item is second to last.
4. **`UnsupportedOperationException` on `add` in production only.** The list came from `List.of`, `Arrays.asList`, `Stream.toList()` or a framework's unmodifiable list.
5. **`IllegalStateException: Duplicate key` in a mapping step.** `toMap` on a non-unique field; decide the merge rule.
6. **CPU high in `HashMap.get` with one endpoint.** Many colliding keys (weak `hashCode` or crafted input); check bucket distribution; make keys `Comparable`.
7. **A report total differs between runs after "making it parallel".** A non-associative reduce, or shared mutable state in a lambda.
8. **Latency spikes in all endpoints when one report runs.** A parallel stream doing blocking I/O in the common pool.

## 14. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 51 practice problems](day-51-practice-problems.md): 12 problems that rebuild these rules by hand, several checked against the real JDK classes.

**Quick revision:**
- Hash contract: same fields in `equals` and `hashCode`; immutable keys; `Comparable` keys help collisions.
- `HashMap`: bucket = spread hash & (n − 1); doubles past 75%; trees for big buckets; presize with `newHashMap(n)`.
- `ArrayList` grows 0 → 10 → ×1.5; prefer it and `ArrayDeque` over `LinkedList`.
- Removal while iterating: `Iterator.remove` / `removeIf`; second-to-last removal skips silently.
- `Arrays.asList` fixed-size write-through; `List.of`/`copyOf` immutable, no nulls; `unmodifiableList` is a view.
- Streams: lazy, per element, once; `sorted` is a barrier; `toMap` needs a merge rule.
- Cost: boxing, not streams; parallel only for CPU-bound, associative, big data.
