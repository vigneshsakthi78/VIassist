# Day 46: The Streams API (lazy pipelines, map/filter/reduce/collect/groupingBy, the loop behind each operation, parallel traps)

## 1. Simple explanation
> **In one line:** a stream is a pipeline that takes elements from a source (a list, an array, a range), passes each one through steps like "keep only…" and "turn into…", and finishes with one result, without you writing the loop.
>
> **Picture:** a factory conveyor belt. Boxes come off a truck (the source), pass stations that throw out bad boxes (`filter`) or repaint them (`map`), and at the end one worker packs them into a crate (`collect`) or just counts them (`count`). The belt **doesn't move until the packer at the end is ready** (laziness), and each box travels the whole belt before the next one starts.

A loop says **how** to do it; a stream says **what** you want:
```java
List<String> result = new ArrayList<>();                 // the loop version
for (Order o : orders)                                   // walk every order
    if (o.amount() > 100)                                // keep the big ones
        result.add(o.customer().toUpperCase());          // transform and collect

List<String> result2 = orders.stream()                   // the stream version: a source...
    .filter(o -> o.amount() > 100)                       // ...a "keep" station...
    .map(o -> o.customer().toUpperCase())                // ...a "transform" station...
    .toList();                                           // ...and the packer that makes the belt move
```

| Idea | What it is | Example |
|---|---|---|
| **Source** | Where elements come from | `list.stream()`, `Arrays.stream(arr)`, `IntStream.range(0, n)` |
| **Intermediate operation** | A station on the belt; returns a new stream; **lazy** | `filter`, `map`, `sorted`, `distinct`, `limit` |
| **Terminal operation** | The packer at the end; produces a result and **starts** the work | `toList`, `collect`, `count`, `reduce`, `forEach`, `findFirst` |
| **Collector** | A recipe telling `collect` how to pack the result | `Collectors.groupingBy(...)`, `joining(", ")` |
| **Parallel stream** | The same belt split across several worker threads | `list.parallelStream()` |

Where you meet it at work: turning DB rows into DTOs (`map`), building lookup maps (`toMap`, `groupingBy`), report totals (`sum`, `averagingDouble`, `summarizingInt`), validation (`allMatch`), and the CSV/log processing scripts everyone writes. Interviews love streams because one line hides a lot: laziness, ordering, collectors, and the parallel traps.

## 2. Key definitions
> **In one line:** the words used when talking about streams, each with a plain meaning and an example.
>
> **Picture:** the labels on the factory floor plan: learn them once and every diagram makes sense.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Stream** | A one-time sequence of elements flowing through operations; **not** a data structure (it stores nothing) | `list.stream()` |
| **Pipeline** | Source + zero or more intermediate operations + one terminal operation | `src.filter(..).map(..).toList()` |
| **Lazy** | Nothing runs until a terminal operation is called | `list.stream().peek(System.out::println);` prints nothing |
| **Vertical (one-element-at-a-time) execution** | Each element goes through all stations before the next element starts | dry run in section 8 |
| **Short-circuiting** | The operation may stop before seeing all elements | `findFirst`, `anyMatch`, `limit` |
| **Stateless operation** | Handles each element on its own | `map`, `filter` |
| **Stateful operation** | Needs to remember other elements (a barrier or a set) | `sorted`, `distinct`, `limit`, `skip` |
| **Encounter order** | The order elements come from the source | a `List` has it; a `HashSet` doesn't |
| **Reduction** | Combining all elements into one value | `reduce(0, Integer::sum)`, `count()` |
| **Mutable reduction** | Combining into a container that is filled as it goes | `collect(Collectors.toList())` |
| **Downstream collector** | A collector applied to each group of `groupingBy` | `groupingBy(f, counting())` |
| **Spliterator** | The source's "splittable iterator": walks elements and can split itself in half for parallelism | `list.spliterator()` |
| **Sink** | Internally, each stage is a `Sink` that receives one element and pushes it to the next stage | section 8 |
| **Common pool** | The shared `ForkJoinPool` that parallel streams use (cores − 1 threads plus the caller) | `ForkJoinPool.commonPool()` |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Element** | One item flowing down the stream | `"bb"` in `Stream.of("a", "bb")` |
| **Predicate** | A yes/no question about an element | `s -> s.length() > 1` |
| **Classifier** | The function that picks a group key | `Emp::dept` in `groupingBy` |
| **Identity (of an operation)** | A starting value that changes nothing | 0 for `+`, 1 for `×`, `""` for joining |
| **Associative** | Grouping does not matter: (a + b) + c = a + (b + c) | `+` yes, `-` no |
| **Accumulator / combiner** | The accumulator adds one element to a partial result; the combiner merges two partial results | `(acc, w) -> acc + w.length()` and `Integer::sum` |
| **Vacuous truth** | "Every element passes" is true when there are no elements | `Stream.empty().allMatch(x -> false)` is `true` |
| **Barrier** | A stage that must see everything before passing anything on | `sorted()` |
| **Flag (SIZED, SORTED, DISTINCT)** | A little note the pipeline carries about what it already knows | a `List` source is SIZED |
| **Unmodifiable** | You can read it but not change it | `stream.toList()` |
| **Encounter order** | The order elements come from the source | a `List` keeps it, a `HashSet` has none |
| **Fork/join pool** | A team of worker threads that split work and join the results | `ForkJoinPool.commonPool()` |
| **Chunk** | One piece of the input given to one worker in a parallel stream | half of an array, then a quarter, … |
| **Overhead** | Extra work that is not the real job | splitting and joining in parallel streams |
| **Short-circuit** | Stop as soon as the answer is known | `anyMatch` stops at the first `true` |
| **DTO** | A plain data object passed between layers | `record OrderDto(String id, int total)` |
| **Infinite stream** | A stream that never runs out of elements | `Stream.iterate(1, x -> x + 1)` |
| **Guard** | A check that stops a run before it goes too far | trace 3 stops after a million elements |

## 3. Creating streams
> **In one line:** almost anything with elements can become a stream: collections, arrays, ranges, files, strings, or a generator function.
>
> **Picture:** different trucks unloading onto the same belt: once the boxes are on it, the stations don't care which truck they came from.

```java
List.of(3, 1, 2).stream();                         // from any Collection (ordered for a List)
Arrays.stream(new int[]{3, 1, 2});                  // from an int[]: gives an IntStream (no boxing)
Stream.of("a", "b", "c");                           // from values directly
IntStream.range(0, 5);                              // 0, 1, 2, 3, 4 (end excluded)
IntStream.rangeClosed(1, 5);                        // 1 … 5 (end included)
Stream.iterate(1, x -> x * 2).limit(5);             // 1, 2, 4, 8, 16 (infinite without the limit!)
Stream.iterate(1, x -> x < 100, x -> x * 3);        // Java 9: a "for loop" stream: 1, 3, 9, 27, 81
Stream.generate(Math::random).limit(3);             // three random numbers
"hello".chars();                                    // an IntStream of char codes
map.entrySet().stream();                            // a Map is not a Collection: stream its entry set
Files.lines(Path.of("app.log"));                    // lines of a file (lazy; close it with try-with-resources)
Stream.empty();                                     // no elements
Stream.ofNullable(maybeNull);                       // Java 9: 0 or 1 element
```

**Corners:**
- A stream can be used **once**. A second terminal operation throws `IllegalStateException: stream has already been operated upon or closed` (shown in section 8).
- `Stream.of(intArray)` gives a `Stream<int[]>` with **one** element (the array). Use `Arrays.stream(intArray)` or `IntStream.of(...)`.
- A stream over a `HashSet` or `HashMap` has no defined order; over a `List`, `TreeSet` or array it has encounter order.
- Changing the source collection while the stream runs (adding to the list inside `forEach`) throws `ConcurrentModificationException`, just like a for-each loop.

## 4. Intermediate operations, each with the loop it replaces
> **In one line:** every intermediate operation is a small piece of loop body: `filter` is an `if`, `map` is an assignment, `flatMap` is a nested loop, `distinct` is a HashSet check, `sorted` is "collect everything, sort, continue".
>
> **Picture:** each station on the belt is one line of the loop you would have written by hand. Knowing the line tells you its cost.

Let `n` be the number of elements entering the station.

| Operation | What it does | The loop body it replaces | Time | Extra memory | Kind |
|---|---|---|---|---|---|
| `filter(p)` | keep elements where p is true | `if (!p(x)) continue;` | O(n) | O(1) | stateless |
| `map(f)` | replace x by f(x) | `y = f(x);` | O(n) | O(1) | stateless |
| `mapToInt(f)` / `boxed()` | switch to / from a primitive stream | `int y = f(x);` / `Integer y = x;` | O(n) | O(1) | stateless |
| `flatMap(f)` | replace x by **all** elements of the stream f(x) | `for (y : f(x)) ...` (a nested loop) | O(total output) | O(1) | stateless |
| `mapMulti(fn)` (Java 16) | push 0..many outputs per x without building a stream | `if (...) out(a); out(b);` | O(total output) | O(1) | stateless |
| `peek(c)` | look at x (debugging only) | `c(x);` | O(n) | O(1) | stateless |
| `distinct()` | drop repeats (by `equals`/`hashCode`) | `if (!seen.add(x)) continue;` | O(n) expected | O(distinct) | stateful |
| `sorted()` / `sorted(cmp)` | sort | collect all into a list, `sort`, then continue | O(n log n) | O(n) | stateful **barrier** |
| `limit(k)` | only the first k | `if (count++ == k) break;` | O(k) (short-circuits) | O(1) | stateful, short-circuit |
| `skip(k)` | drop the first k | `if (count++ < k) continue;` | O(n) | O(1) | stateful |
| `takeWhile(p)` (Java 9) | take while p holds, then stop | `if (!p(x)) break;` | stops at the first failure | O(1) | short-circuit |
| `dropWhile(p)` (Java 9) | drop while p holds, then keep **everything** | `if (dropping && p(x)) continue; dropping = false;` | O(n) | O(1) | stateful |

The loops behind the trickier ones:
```java
// flatMap: a nested loop. lines.stream().flatMap(l -> Arrays.stream(l.split(" ")))
List<String> words = new ArrayList<>();             // the output
for (String line : lines)                           // outer loop: each element
    for (String w : line.split(" "))                // inner loop: each element of f(x)
        words.add(w);                               // all of them flow on

// distinct: a "seen" set. Keeps the FIRST occurrence and the encounter order
Set<Integer> seen = new HashSet<>();                // remembers what passed
List<Integer> unique = new ArrayList<>();           // the output
for (int x : nums)                                  // each element
    if (seen.add(x)) unique.add(x);                 // add() returns false for a repeat

// takeWhile vs filter on [1, 2, 5, 1]: takeWhile(x -> x < 3) gives [1, 2]; filter gives [1, 2, 1]
List<Integer> taken = new ArrayList<>();            // the output
for (int x : List.of(1, 2, 5, 1)) {                 // each element
    if (!(x < 3)) break;                            // the first failure ends the stream
    taken.add(x);                                   // otherwise keep it
}
```

**Dry run: `dropWhile` vs `filter` on [1, 2, 3, 1] with the condition `x < 3`**

| Element | `filter(x -> x >= 3)` | `dropWhile(x -> x < 3)` | Why |
|---|---|---|---|
| 1 | dropped | dropped | 1 < 3, still dropping |
| 2 | dropped | dropped | 2 < 3, still dropping |
| 3 | **kept** | **kept**, and dropping stops forever | first element where the condition fails |
| 1 | dropped | **kept** | dropWhile no longer tests anything |
| Result | [3] | [3, 1] | (checked: `Stream.of(1, 2, 3, 1).dropWhile(x -> x < 3).toList()` is `[3, 1]`) |

## 5. Terminal operations, each with its loop
> **In one line:** the terminal operation is what you want back (a list, a number, a yes/no, one element, or nothing but side effects), and calling it is what makes the whole pipeline run.
>
> **Picture:** the packer at the end of the belt. Until a packer stands there, the belt doesn't move at all.

| Operation | Returns | The loop it replaces | Time | Stops early? |
|---|---|---|---|---|
| `forEach(c)` | nothing | `for (x : s) c(x);` | O(n) | no |
| `toList()` (Java 16) | an **unmodifiable** List (nulls allowed) | `list.add(x)` then wrap | O(n) | no |
| `collect(Collectors.toList())` | a List (today an `ArrayList`, but not promised) | `list.add(x)` | O(n) | no |
| `count()` | long | `c++` (may skip the pipeline entirely, section 8) | O(n) or O(1) | no |
| `sum()` / `average()` (primitive streams) | int/long/double / `OptionalDouble` | `s += x` | O(n) | no |
| `min(cmp)` / `max(cmp)` | `Optional<T>` | `if (best == null \|\| cmp(x, best) < 0) best = x;` | O(n) | no |
| `reduce(identity, op)` | T | `acc = identity; acc = op(acc, x);` | O(n) | no |
| `reduce(op)` | `Optional<T>` | the same, starting from the first element | O(n) | no |
| `anyMatch(p)` | boolean | `if (p(x)) return true;` … `return false;` | O(n) worst | **yes** |
| `allMatch(p)` | boolean | `if (!p(x)) return false;` … `return true;` | O(n) worst | **yes** |
| `noneMatch(p)` | boolean | `if (p(x)) return false;` … `return true;` | O(n) worst | **yes** |
| `findFirst()` | `Optional<T>` | `return first element;` | O(1) after the stations | **yes** |
| `findAny()` | `Optional<T>` | any element (in parallel, whichever thread is first) | O(1) after the stations | **yes** |
| `toArray()` | `Object[]` or `T[]` with `toArray(String[]::new)` | fill an array | O(n) | no |

**Empty-stream corners** (all checked on JDK 21): `allMatch` on an empty stream is **true** and `noneMatch` is true ("vacuous truth"); `anyMatch` is false. `IntStream.of().sum()` is `0`, `.max()` is `OptionalInt.empty`, `.average()` is `OptionalDouble.empty`. `reduce(op)` with no identity returns `Optional.empty()`.

**The three forms of `reduce`:**
```java
int total = nums.stream().reduce(0, Integer::sum);                  // identity + accumulator: T
Optional<Integer> max = nums.stream().reduce(Integer::max);          // no identity: Optional (empty stream -> empty)
int totalLen = words.stream().reduce(0,                              // identity of the RESULT type (int)
                                     (acc, w) -> acc + w.length(),   // accumulator: (int, String) -> int
                                     Integer::sum);                  // combiner: merges two partial ints (used in parallel)
```
The **identity** must really be neutral: `op(identity, x) == x` for every x (0 for +, 1 for ×, `""` for concatenation). The operator must be **associative**: `(a op b) op c == a op (b op c)`. Sequentially a wrong identity gives a slightly wrong answer once; in parallel it is added once **per chunk** (section 9).

## 6. Collectors: toMap, groupingBy, partitioningBy, joining, and friends
> **In one line:** `collect` packs the stream into a container, and `Collectors` is the shelf of ready-made packing recipes; `groupingBy` is the SQL `GROUP BY` of Java.
>
> **Picture:** sorting post into pigeonholes. `groupingBy(city)` puts each letter in its city's hole; a downstream collector then does something per hole: count the letters (`counting()`), list only the names (`mapping(...)`), or find the heaviest (`maxBy(...)`).

```java
record Emp(String name, String dept, int salary) {}                             // sample data type
List<Emp> emps = List.of(new Emp("Ana", "IT", 500), new Emp("Bo", "HR", 300),  // four employees, continued on the next line
                         new Emp("Cy", "IT", 700), new Emp("Di", "HR", 300));  // four employees

Map<String, List<Emp>> byDept = emps.stream().collect(Collectors.groupingBy(Emp::dept));      // dept -> its employees (a HashMap)
Map<String, Long> countByDept = emps.stream().collect(Collectors.groupingBy(Emp::dept, Collectors.counting()));  // {HR=2, IT=2}
Map<String, Integer> payroll = emps.stream().collect(Collectors.groupingBy(Emp::dept, Collectors.summingInt(Emp::salary))); // {HR=600, IT=1200}
Map<String, List<String>> names = emps.stream().collect(Collectors.groupingBy(Emp::dept,  // dept -> names, continued below
        TreeMap::new, Collectors.mapping(Emp::name, Collectors.toList())));    // sorted keys: {HR=[Bo, Di], IT=[Ana, Cy]}
Map<Boolean, List<Emp>> rich = emps.stream().collect(Collectors.partitioningBy(e -> e.salary() > 400)); // ALWAYS has both keys false and true
Map<String, Integer> salaryByName = emps.stream().collect(Collectors.toMap(Emp::name, Emp::salary));   // name -> salary (keys must be unique!)
Map<String, Integer> maxByDept = emps.stream().collect(Collectors.toMap(Emp::dept, Emp::salary, Integer::max)); // merge function handles duplicate keys
String csv = emps.stream().map(Emp::name).collect(Collectors.joining(", ", "[", "]")); // "[Ana, Bo, Cy, Di]"
IntSummaryStatistics st = emps.stream().collect(Collectors.summarizingInt(Emp::salary)); // count, sum, min, average, max in one pass
double avg = emps.stream().collect(Collectors.teeing(                         // Java 12: two collectors at once...
        Collectors.summingInt(Emp::salary), Collectors.counting(), (sum, n) -> (double) sum / n)); // ...then merge them: 450.0
```

**The loop behind `groupingBy(Emp::dept, counting())`:**
```java
Map<String, Long> counts = new HashMap<>();                 // the result map (groupingBy's default)
for (Emp e : emps)                                          // one pass over the elements
    counts.merge(e.dept(), 1L, Long::sum);                  // classifier picks the key; the downstream collector updates its group
```
Time O(n) expected (one hash lookup per element), memory O(number of groups) plus whatever the downstream keeps (`toList()` keeps all n elements).

**Dry run: `groupingBy(Emp::dept, summingInt(Emp::salary))` element by element**

| Element | Key (classifier) | Group's running sum after it | Map after it |
|---|---|---|---|
| Ana, IT, 500 | IT | IT: 500 | {IT=500} |
| Bo, HR, 300 | HR | HR: 300 | {HR=300, IT=500} |
| Cy, IT, 700 | IT | IT: 1200 | {HR=300, IT=1200} |
| Di, HR, 300 | HR | HR: 600 | {HR=600, IT=1200} |

**Collector corners (checked on JDK 21):**
- `toMap` with a **duplicate key** and no merge function throws `IllegalStateException: Duplicate key 2 (attempted merging values bb and cc)`. Always ask "can two elements produce the same key?"
- `toMap` with a **null value** throws `NullPointerException` (without a merge function it checks each value with `Objects.requireNonNull`; with one it calls `Map.merge`, which also forbids null values; section 14b, trace 4). `groupingBy` with a null **key** also throws NPE.
- `groupingBy` returns a `HashMap` (no order promised). Pass `TreeMap::new` for sorted keys or `LinkedHashMap::new` for first-seen order.
- `partitioningBy` always returns both `false` and `true` keys, even if one list is empty; `groupingBy(x -> cond)` only has the keys that occurred.
- `stream.toList()` is unmodifiable (`add` throws `UnsupportedOperationException`) but allows nulls; `Collectors.toList()` is modifiable today, but the docs don't promise it; use `Collectors.toCollection(ArrayList::new)` when you need to modify it.
- Passing a collector result straight into `System.out.println(...)` can fail to compile ("reference to println is ambiguous … char[] … String"), because inference sees several `println` overloads. Store the result in a typed variable first.

## 7. Primitive streams: IntStream, LongStream, DoubleStream
> **In one line:** `IntStream`, `LongStream` and `DoubleStream` work on raw numbers with no boxing, and add number-only operations like `sum()`, `average()`, `range()` and `summaryStatistics()`.
>
> **Picture:** a belt built for coins instead of boxes: no packaging around each coin, so it's faster and the counting machine is built in.

```java
int total = IntStream.rangeClosed(1, 100).sum();                     // 5050, no Integer objects at all
OptionalDouble avg = IntStream.of(4, 8).average();                   // OptionalDouble[6.0] (empty for no elements)
int sumLen = words.stream().mapToInt(String::length).sum();          // object stream -> IntStream
List<Integer> boxed = IntStream.range(0, 3).boxed().toList();        // IntStream -> Stream<Integer> when you need a List
Stream<String> labels = IntStream.range(0, 3).mapToObj(i -> "row" + i); // IntStream -> any objects
long big = IntStream.of(Integer.MAX_VALUE, 1).asLongStream().sum();  // widen first: IntStream.sum() would overflow
```

**Corners:**
- `IntStream.sum()` returns an `int` and **overflows silently**. Use `asLongStream().sum()` or `mapToLong(...)` for big totals.
- `Stream<Integer>` has no `sum()`. Use `mapToInt(Integer::intValue).sum()` or `reduce(0, Integer::sum)`.
- `max()` on an `IntStream` takes no comparator and returns `OptionalInt`; `max(cmp)` on a `Stream<T>` needs a comparator and returns `Optional<T>`.
- Boxing matters: section 8's program measures the same sum as a plain loop, an `IntStream`, and a `Stream<Integer>`.

## 8. How it works inside: a linked list of stages, sinks, and one loop
> **In one line:** each intermediate call just adds a node to a linked list of stages (nothing runs); the terminal operation turns that list into a chain of `Sink`s and pushes elements through it **one at a time**, so a stream is really one loop with your lambdas inside.
>
> **Picture:** before the shift, the manager writes the list of stations on a whiteboard (building the pipeline). When the packer arrives (terminal operation), the stations are set up in a row and each box walks the whole row before the next box starts. If the packer shouts "got one!" (`findFirst`), the truck stops unloading.

**Step by step, for `list.stream().filter(p).map(f).findFirst()`:**
1. `list.stream()` creates the **head** stage (`ReferencePipeline$Head`) holding the source's `Spliterator`. Nothing is read.
2. `.filter(p)` creates a new stage object that points back to the head and remembers `p`. Nothing runs.
3. `.map(f)` adds another stage pointing to the filter stage. Still nothing runs.
4. `.findFirst()` (terminal) walks the stages **backwards** and wraps a sink around a sink: `filterSink(mapSink(findFirstSink))`. Each sink's `accept(x)` does its own work, then calls the next sink's `accept`.
5. The source's spliterator feeds elements into the first sink. Short-circuit terminals (`findFirst`, `anyMatch`, `limit`) make the loop check `cancellationRequested()` before each element, so it stops as soon as the answer is known.
6. Flags travel with the pipeline: SIZED (the size is known), SORTED, DISTINCT, ORDERED. A natural-order `sorted()` on a stream already flagged SORTED in natural order (a `TreeSet` built **without** a comparator, or an earlier natural `sorted()` with only `filter`/`distinct`/`limit`/`skip` in between) is skipped entirely; a `TreeSet` with its own comparator, or an earlier `sorted(cmp)`, still gets sorted again. `map` clears the flag, and `count()` on a SIZED pipeline with no filter just returns the size **without running `map` or `peek`** (Java 9+). `Stream.iterate(...).limit(3)` is not SIZED, so there the lambdas do run (section 14b, traces 1 and 2).

**Dry run: who prints what, for `Stream.of("a", "bb", "ccc", "dd").filter(s -> s.length() > 1).map(String::toUpperCase).findFirst()`**

| Step | Element | filter prints | map prints | findFirst | Why |
|---|---|---|---|---|---|
| 1 | "a" | filter a (fails) | – | – | length 1: dropped, the next element starts |
| 2 | "bb" | filter bb (passes) | map bb | gets "BB", **cancels** | first match found |
| 3 | "ccc" | never | never | – | the loop stopped: "ccc" and "dd" are never read |

A loop-at-a-time ("horizontal") model would filter all four first; streams don't. That is why `filter(...).findFirst()` on a huge list is cheap, and why `peek` output interleaves.

**Stateful barrier: `sorted()`** can't pass anything on until it has seen **every** element (the smallest might be last). So `Stream.of(3, 1, 2).peek(before).sorted().peek(after).findFirst()` prints `before 3`, `before 1`, `before 2`, then only `after 1`: everything is buffered, then the downstream short-circuit stops after one. On an infinite stream, `sorted()` never finishes.

The runnable program below shows all of this on the real JDK, including the stage classes and a measured comparison of a loop vs streams.

```java
import java.util.*;                                                    // List, ArrayList
import java.util.stream.*;                                             // Stream, IntStream, Collectors

public class StreamsInside {  // shows what a stream really does
    public static void main(String[] args) {  // the program starts here
        List<String> trace = new ArrayList<>();                        // records what ran, in order

        // 1. Laziness: building the pipeline runs nothing
        Stream<String> pipeline = Stream.of("a", "bb", "ccc", "dd")     // a source...
            .filter(s -> { trace.add("filter " + s); return s.length() > 1; }) // ...a filter that logs...
            .map(s -> { trace.add("map " + s); return s.toUpperCase(); });     // ...and a map that logs
        System.out.println("1. after building: " + trace);             // empty: no terminal operation yet

        // 2. Vertical execution + short-circuit
        Optional<String> first = pipeline.findFirst();                 // the terminal operation starts the belt
        System.out.println("2. findFirst = " + first.get() + ", trace = " + trace); // "ccc" and "dd" never touched

        // 3. A stream is single-use
        try { pipeline.count(); }                                      // a second terminal operation...
        catch (IllegalStateException e) { System.out.println("3. reuse: " + e.getMessage()); } // ...is refused

        // 4. sorted() is a barrier: it buffers everything before passing anything on
        trace.clear();                                                 // reuse the log
        Stream.of(3, 1, 2).peek(x -> trace.add("before " + x))         // log on the way in
              .sorted().peek(x -> trace.add("after " + x)).findFirst(); // log on the way out, stop after one
        System.out.println("4. sorted: " + trace);                     // all "before"s, then one "after"

        // 5. count() may skip the pipeline when the size is known (Java 9+)
        trace.clear();                                                 // reuse the log
        long c1 = List.of(1, 2, 3).stream().map(x -> { trace.add("map " + x); return x; }).count(); // map can't change the size
        long c2 = List.of(1, 2, 3).stream().filter(x -> { trace.add("filter " + x); return true; }).count(); // filter can
        System.out.println("5. count = " + c1 + " and " + c2 + ", trace = " + trace); // only the filter ran

        // 6. The pipeline is a linked list of stage objects
        Stream<Integer> head = List.of(1, 2, 3).stream();              // the head stage
        Stream<Integer> afterFilter = head.filter(x -> x > 1);         // a new stage pointing back to head
        Stream<Integer> afterMap = afterFilter.map(x -> x * 10);       // another stage pointing back to the filter
        for (Stream<?> st : List.of(head, afterFilter, afterMap))      // print each stage's class
            System.out.println("6. stage: " + st.getClass().getName()); // nested classes of ReferencePipeline
        System.out.println("   result: " + afterMap.toList());          // one terminal call runs the whole chain

        // 7. Cost: a plain loop vs IntStream vs Stream<Integer> (boxing), 10 million elements
        int n = 10_000_000;                                            // problem size
        for (int round = 1; round <= 3; round++) {                     // rounds 1-2 warm up the JIT; round 3 is reported
            long t0 = System.nanoTime();                               // start
            long loop = 0;                                             // loop sum
            for (int i = 0; i < n; i++) if (i % 3 == 0) loop += i;     // the hand-written loop
            long t1 = System.nanoTime();                               // loop done
            long prim = IntStream.range(0, n).filter(i -> i % 3 == 0).asLongStream().sum(); // primitive stream
            long t2 = System.nanoTime();                               // IntStream done
            long boxed = Stream.iterate(0, i -> i < n, i -> i + 1)     // a boxed Stream<Integer> (an Integer per element)
                               .filter(i -> i % 3 == 0).mapToLong(Integer::longValue).sum(); // same work, boxed
            long t3 = System.nanoTime();                               // boxed done
            if (round == 3) System.out.printf("7. loop %d ms, IntStream %d ms, Stream<Integer> %d ms (same sum: %b)%n", // report
                (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000, loop == prim && prim == boxed); // times in ms
        }
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. after building: []
2. findFirst = BB, trace = [filter a, filter bb, map bb]
3. reuse: stream has already been operated upon or closed
4. sorted: [before 3, before 1, before 2, after 1]
5. count = 3 and 3, trace = [filter 1, filter 2, filter 3]
6. stage: java.util.stream.ReferencePipeline$Head
6. stage: java.util.stream.ReferencePipeline$2
6. stage: java.util.stream.ReferencePipeline$3
   result: [20, 30]
7. loop 8 ms, IntStream 7 ms, Stream<Integer> 31 ms (same sum: true)
```

What the output shows:
- **1 and 2:** nothing ran until `findFirst`; then "a" was filtered out, "bb" passed and was mapped, and the loop stopped. "ccc" and "dd" were never read.
- **3:** a stream object is consumed by its terminal operation.
- **4:** `sorted` saw all three elements before passing one on.
- **5:** with a `List` source (SIZED) and only `map`, `count()` returned 3 without calling the lambda; a `filter` might change the size, so it had to run.
- **6:** `ReferencePipeline$Head`, then one stage object per operation. These are the "nodes" from step 1-3 above.
- **7:** the loop and the `IntStream` are in the same league after JIT warm-up; the boxed stream is clearly slower because it allocates an `Integer` per element (exact numbers vary per run and machine).

## 9. Parallel streams and their traps
> **In one line:** `.parallel()` splits the source into chunks, processes them on the shared ForkJoin common pool, and combines the partial results, which is only faster and only correct when the work is big, CPU-bound, free of shared state, and the combining operation is associative with a true identity.
>
> **Picture:** splitting a pile of exam papers among 8 teachers. It's faster for 10,000 papers, slower for 10 (handing out takes longer than marking), and a disaster if all 8 write totals on the **same** sheet at once.

How it works: the source's `Spliterator` is split in halves recursively (`trySplit`) until the chunks are small; each chunk runs the same sink chain on a worker of `ForkJoinPool.commonPool()` (size = CPU cores − 1, plus the calling thread); partial results are merged with the combiner. Arrays, `ArrayList` and `IntStream.range` split perfectly; `LinkedList`, `Stream.iterate` and I/O sources split badly.

**The traps, each shown by the program below:**
1. **Shared mutable state** (`parallel().forEach(list::add)` on an `ArrayList`): elements are lost or `ArrayIndexOutOfBoundsException` is thrown. Fix: let the stream build the result (`toList()`, `collect`).
2. **A fake identity:** `reduce(10, Integer::sum)` adds 10 once per chunk in parallel.
3. **A non-associative operator** (subtraction, averaging averages): the grouping of operations changes the answer.
4. **Order:** `forEach` in parallel runs in any order; `forEachOrdered`, `toList()` and `findFirst` keep encounter order (at some cost). `findAny` may return any element.
5. **Small or cheap work:** splitting and thread hand-off cost more than they save.
6. **Blocking work in the common pool** (HTTP calls, JDBC): it starves every other parallel stream in the JVM, because they all share one pool.

**Dry run: `Stream.of(1, 2, 3, 4).parallel().reduce(10, Integer::sum)` with 4 chunks**

| Chunk | Elements | Partial result = 10 + elements | Combined |
|---|---|---|---|
| 1 | [1] | 11 | |
| 2 | [2] | 12 | 11 + 12 = 23 |
| 3 | [3] | 13 | |
| 4 | [4] | 14 | 13 + 14 = 27 |
| Final | | | 23 + 27 = **50** (sequential: 10 + 1 + 2 + 3 + 4 = **20**) |

The identity was used 4 times instead of once. With a true identity (0), every split gives the same 10.

```java
import java.util.*;                                                    // List, ArrayList, Set
import java.util.concurrent.*;                                         // ForkJoinPool, ConcurrentHashMap
import java.util.stream.*;                                             // IntStream, Stream, Collectors

public class ParallelTraps {  // shows the parallel-stream traps
    public static void main(String[] args) {  // the program starts here
        System.out.println("cores " + Runtime.getRuntime().availableProcessors()    // CPUs the JVM sees
            + ", common pool parallelism " + ForkJoinPool.commonPool().getParallelism()); // cores - 1

        // Trap 1: shared mutable state
        List<Integer> unsafe = new ArrayList<>();                       // not thread-safe
        String result;                                                  // what happened
        try {  // the guarded block starts
            IntStream.range(0, 100_000).parallel().forEach(unsafe::add); // many threads call add() at once
            result = "size " + unsafe.size() + " (expected 100000)";     // usually fewer: lost updates
        } catch (RuntimeException e) {                                  // or the backing array breaks
            result = e.getClass().getSimpleName();                      // e.g. ArrayIndexOutOfBoundsException
        }
        System.out.println("1. forEach(list::add): " + result);         // varies run to run
        List<Integer> safe = IntStream.range(0, 100_000).parallel().boxed().toList(); // the stream builds the list
        System.out.println("   toList(): size " + safe.size() + ", in order: " + safe.equals(IntStream.range(0, 100_000).boxed().toList())); // correct and ordered

        // Trap 2: an identity that isn't neutral
        System.out.println("2. reduce(10, sum): sequential " + Stream.of(1, 2, 3, 4).reduce(10, Integer::sum) // 20
            + ", parallel " + Stream.of(1, 2, 3, 4).parallel().reduce(10, Integer::sum));                    // 10 added per chunk

        // Trap 3: an operator that isn't associative
        System.out.println("3. reduce(0, a - b) over 1..8: sequential " + IntStream.rangeClosed(1, 8).reduce(0, (a, b) -> a - b) // -36
            + ", parallel " + IntStream.rangeClosed(1, 8).parallel().reduce(0, (a, b) -> a - b));                                 // something else

        // Trap 4: order
        StringBuilder any = new StringBuilder(), ordered = new StringBuilder(); // two outputs
        IntStream.range(0, 10).parallel().forEach(i -> { synchronized (any) { any.append(i); } }); // any order (synchronized only to keep the builder intact)
        IntStream.range(0, 10).parallel().forEachOrdered(ordered::append); // encounter order, one at a time
        System.out.println("4. forEach " + any + " vs forEachOrdered " + ordered); // the first varies per run

        // Trap 5: which threads ran it?
        Set<String> threads = ConcurrentHashMap.newKeySet();            // a thread-safe set
        IntStream.range(0, 1_000_000).parallel().forEach(i -> threads.add(Thread.currentThread().getName())); // record each worker
        System.out.println("5. threads used: " + threads.size() + ", includes main: " + threads.contains("main")); // pool workers + the caller

        // Trap 6: small work vs big work
        for (int n : new int[]{1_000, 50_000_000}) {                    // tiny and large inputs
            long seq = 0, par = 0;                                      // best times in ns
            for (int round = 0; round < 5; round++) {                   // repeat; keep the last (warmed-up) round
                long t0 = System.nanoTime();                            // start
                long a = LongStream.range(0, n).map(x -> x * x % 7).sum(); // sequential
                long t1 = System.nanoTime();                            // middle
                long b = LongStream.range(0, n).parallel().map(x -> x * x % 7).sum(); // parallel
                long t2 = System.nanoTime();                            // end
                if (a != b) throw new AssertionError();                 // same answer
                seq = t1 - t0; par = t2 - t1;                           // last round's times
            }
            System.out.printf("6. n=%,d: sequential %.3f ms, parallel %.3f ms%n", n, seq / 1e6, par / 1e6); // compare
        }
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
cores 8, common pool parallelism 7
1. forEach(list::add): size 19751 (expected 100000)
   toList(): size 100000, in order: true
2. reduce(10, sum): sequential 20, parallel 50
3. reduce(0, a - b) over 1..8: sequential -36, parallel 0
4. forEach 2430165879 vs forEachOrdered 0123456789
5. threads used: 8, includes main: true
6. n=1,000: sequential 0.034 ms, parallel 0.228 ms
6. n=50,000,000: sequential 43.450 ms, parallel 6.455 ms
```

What the output shows (numbers vary by run and machine):
- **1:** sharing an `ArrayList` between threads loses elements or crashes; `toList()` gives all 100,000 in order.
- **2 and 3:** exactly the dry run above: a fake identity and a non-associative operator give different answers once the work is split.
- **4:** parallel `forEach` order is unpredictable; `forEachOrdered` restores it.
- **5:** the work ran on several common-pool workers **and** on `main`, the calling thread.
- **6:** for 1,000 elements, parallel is no faster (often slower): the overhead dominates. For 50 million cheap operations, it wins clearly on this machine.

**When parallel is worth trying:** N × (cost per element) is large (a common rule of thumb: over 10,000 "operations"), the source splits well (array, `ArrayList`, range), operations are stateless and independent, there is no I/O, and you **measured** a gain. In a web server, requests are already parallel, so a parallel stream mostly steals CPU from other requests.

## 10. Cost summary
> **In one line:** a stream costs about what its loop costs, plus a small fixed setup; the big differences come from boxing, stateful operations, and parallel overhead.
>
> **Picture:** the conveyor belt costs a little to switch on, but once running, it moves boxes as fast as carrying them by hand.

| What | Time | Extra memory | Note |
|---|---|---|---|
| `filter`/`map`/`peek`/`mapToInt` | O(n) | O(1) | one call per element |
| `flatMap` | O(total output) | O(1) per inner stream | like a nested loop |
| `distinct` | O(n) expected | O(distinct elements) | a `HashSet` inside |
| `sorted` | O(n log n) | O(n) | buffers everything (barrier) |
| `limit(k)` / `findFirst` / `anyMatch` | stops early | O(1) | short-circuit |
| `collect(toList())` / `toList()` | O(n) | O(n) | |
| `groupingBy` / `toMap` | O(n) expected | O(groups) + downstream | a `HashMap` inside |
| `count()` on a SIZED pipeline without filter | O(1) | O(1) | Java 9+ may skip the lambdas |
| Pipeline setup | O(number of stages) | a few objects | negligible except in very hot tiny loops |
| Boxed `Stream<Integer>` vs `IntStream` | same Big-O | an object per element | several times slower in section 8 |
| `.parallel()` | ≈ O(n / cores) + split/merge | per-chunk partial results | only for big CPU-bound work |

## 11. Common mistakes
> **In one line:** the stream bugs that show up in code reviews again and again.
>
> **Picture:** the "wet floor" signs of the factory: each marks a spot where someone already slipped.

1. **No terminal operation:** `list.stream().map(this::save);` does nothing at all.
2. **Reusing a stream:** storing a `Stream` in a field or variable and consuming it twice: `IllegalStateException`.
3. **Side effects in `map`/`filter`/`peek`:** counting with an outside variable, adding to an outside list. It breaks in parallel, and `count()` may even skip `peek`/`map` entirely (section 8).
4. **`toMap` without a merge function** when keys can repeat: `IllegalStateException: Duplicate key`. And **null values** in `toMap`: NPE.
5. **Expecting order from `groupingBy`** (a `HashMap`): pass `TreeMap::new` or `LinkedHashMap::new`.
6. **Modifying the result of `toList()`**: it's unmodifiable.
7. **`IntStream.sum()` overflow:** use `asLongStream().sum()`.
8. **`Stream.of(intArray)`** gives one element (the array): use `Arrays.stream`.
9. **`sorted()` on an infinite stream:** it never ends, because it waits for the last element. Put `limit` **before** `sorted` if you mean "the first n, sorted". `distinct()` is lazy (`Stream.iterate(1, x -> x + 1).distinct().limit(5)` works), but it never ends when too few different values arrive: `Stream.generate(() -> 1).distinct().limit(2)` waits forever for a second value (section 14b, trace 3).
10. **`Optional.get()` after `findFirst()` without checking:** `NoSuchElementException` on an empty stream. Use `orElse`, `orElseThrow` with a message, or `ifPresent`.
11. **`parallel()` as a speed-up button:** with shared state, a fake identity, small inputs, `LinkedList` sources or blocking I/O, it's wrong or slower.
12. **Streams for everything:** a loop with `break`, several outputs, index arithmetic or checked exceptions is often clearer as a loop. Readability wins.
13. **`forEach` to build a collection:** `list.stream().forEach(x -> other.add(f(x)))` instead of `map(f).toList()`.
14. **Closing:** `Files.lines(...)` holds a file handle until the stream is closed: use try-with-resources.

## 12. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review a stream pipeline.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Terminal operation** | Is there one? Is the stream used only once? | `list.stream().peek(log)` alone does nothing |
| **Empty stream** | `Optional` results, `allMatch` = true, `average()` empty, `sum()` = 0 | `findFirst().orElse(default)` |
| **Duplicate keys** | Can two elements map to the same `toMap` key? | add a merge function, or use `groupingBy` |
| **null** | null elements in `map`, null keys in `groupingBy`, null values in `toMap` | filter `Objects::nonNull` first |
| **Order** | Does the source have encounter order? Does the result map need order? | `LinkedHashMap::new`, `TreeMap::new` |
| **Overflow** | `IntStream.sum()`, `summingInt`, `count` as `int` | `mapToLong`, `asLongStream` |
| **Infinite source** | `iterate`/`generate` need `limit` or `takeWhile` before stateful operations | `Stream.iterate(1, x -> x * 2).limit(10)` |
| **Stateful operations** | `sorted` is a barrier (buffers everything); `distinct` keeps a set of every value seen | sort after filtering, not before |
| **Side effects** | lambdas pure; no outside counters or lists | use `count()`, `collect` |
| **Mutability of the result** | `toList()` unmodifiable; `Collectors.toList()` not promised | `toCollection(ArrayList::new)` |
| **Parallel** | big CPU-bound work? good splitting? associative op and real identity? no I/O? measured? | default to sequential |
| **Boxing** | hot numeric pipelines on `Stream<Integer>` | `mapToInt`, `IntStream.range` |
| **Checked exceptions** | lambdas can't throw them (Day 45, section 8) | wrap, or use a loop |
| **Readability** | would a 5-line loop be clearer? | multiple outputs, early exits with state |

### More corners (checked in the runnable sections below)
- **`sorted()` is only skipped for natural order:** a `TreeSet` with its own comparator, or an earlier `sorted(cmp)`, is sorted again (14b, trace 1).
- **`count()` skips `map`/`peek`/`skip` on SIZED sources** (a `List`, a `HashSet`), but not after `filter`/`flatMap`, and not on `iterate(...).limit(n)` (14b, trace 2).
- **`distinct()` is lazy, `sorted()` is a barrier:** on an infinite stream `distinct().limit(5)` finishes, `sorted().limit(5)` never does (14b, trace 3).
- **`groupingBy` with a null key** throws `NullPointerException: element cannot be mapped to a null key` (14b, trace 4).
- **Adding to the source list inside `forEach`** throws `ConcurrentModificationException` only after the walk; the element was already added (14b, trace 7).
- **`flatMap` plus `limit`** stops inside the inner stream too: `e` and `f` are never read (14b, trace 8).

## 13. Interview questions with answers
> **In one line:** the stream questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a stream, and how is it different from a collection?** A collection stores elements; a stream stores nothing and describes a computation over a source. A stream is lazy, single-use, and can be infinite; a collection is eager, reusable and finite.
2. **Intermediate vs terminal operations?** Intermediate operations (`filter`, `map`, `sorted`) return a new stream and are lazy. A terminal operation (`collect`, `count`, `forEach`, `reduce`) produces a result and triggers the whole pipeline. Without one, nothing runs.
3. **What does "lazy" mean here, and why is it useful?** Nothing runs until the terminal operation, and then elements flow one at a time through all stages. This allows short-circuiting (`findFirst` stops after the first match), fusing stages into one pass, and infinite sources with `limit`.
4. **`map` vs `flatMap`?** `map` turns each element into exactly one element. `flatMap` turns each element into a stream and concatenates them all (one-to-many, like a nested loop): `lines.flatMap(l -> Arrays.stream(l.split(" ")))`.
5. **How does `groupingBy` work?** It classifies each element with a function to get a key, and accumulates the elements with that key using a downstream collector (default `toList()`) into a `HashMap`. Overloads take a map factory (`TreeMap::new`) and any downstream (`counting()`, `summingInt`, `mapping`).
6. **What happens with duplicate keys in `toMap`?** `IllegalStateException: Duplicate key …`. Pass a merge function, e.g. `toMap(k, v, Integer::sum)`, or use `groupingBy`.
7. **`reduce` vs `collect`?** `reduce` combines immutable values into a new value at each step (sum, max). `collect` is a mutable reduction: it fills a container (list, map, StringBuilder). Building a list with `reduce` copies the list at every step.
8. **What are the requirements for `reduce` in parallel?** The accumulator must be associative and stateless, the identity a true identity (`op(identity, x) == x`), and the combiner compatible with the accumulator. A fake identity like 10 for `+` is added once per chunk.
9. **When should you use parallel streams?** Rarely: for large, CPU-bound, independent work on a source that splits well (arrays, `ArrayList`, ranges), with no shared mutable state or I/O, and only after measuring. They all share `ForkJoinPool.commonPool()`.
10. **`findFirst` vs `findAny`?** `findFirst` returns the first element in encounter order; `findAny` may return any element, which is cheaper in parallel. On a sequential stream they usually give the same result, but only `findFirst` promises it.
11. **Is `peek` safe for logic?** No. It's for debugging. It may not run at all (`count()` can skip the pipeline when the size is known), and its order in parallel is undefined.
12. **`Stream.toList()` vs `Collectors.toList()`?** `toList()` (Java 16) returns an unmodifiable list and allows nulls. `Collectors.toList()` returns a list with no promised type or mutability (an `ArrayList` today). Use `toCollection(ArrayList::new)` if you'll modify it.
13. **What does `sorted()` do inside the lazy pipeline?** It's a stateful barrier: it must buffer every element before passing the first one on (O(n) memory, O(n log n) time), so it never finishes on an infinite stream.

14. **When does `sorted()` do no work at all?** When the stream already carries the SORTED flag for natural order: a `TreeSet` with no comparator, or an earlier natural `sorted()` with only `filter`/`distinct`/`limit`/`skip` in between. Our counter saw 0 `compareTo` calls (14b, trace 1).
15. **Why did `count()` run the lambdas for `Stream.iterate(1, x -> x + 1).limit(3).map(...)`?** That source is not SIZED: the stream cannot know the size without walking it (14b, trace 2).
16. **Where does the NPE for a null value in `toMap` come from?** Without a merge function, from `Objects.requireNonNull` inside the collector; with one, from `HashMap.merge` (14b, trace 4).
17. **Does `Collectors.toList()` in a parallel stream keep the order?** Yes. Each chunk fills its own list and the lists are joined in encounter order. Only `forEach` loses the order (14b, trace 6).
18. **Is `distinct()` a barrier?** Not in a sequential stream: it passes each new value on at once and remembers it in a set. It can still run forever if new values stop arriving (14b, trace 3).

## 14. Scenario-based questions
> **In one line:** real work situations where streams make code cleaner, faster or safer, or cause a bug.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A report builds `Map<String, Integer>` of customer → total with `toMap(Order::customer, Order::amount)` and crashes in production with "Duplicate key".** Customers have several orders. Use `toMap(Order::customer, Order::amount, Integer::sum)` or `groupingBy(Order::customer, summingInt(Order::amount))`.
2. **A dashboard's "orders per day" list shows the days in a random order.** `groupingBy` returns a `HashMap`. Use `groupingBy(Order::day, TreeMap::new, counting())`.
3. **Someone changed `stream()` to `parallelStream()` in a REST endpoint "for speed", and p99 latency got worse under load.** The requests already use all cores, the lists are small, and every request now competes for the one shared common pool. Revert, and measure before parallelising.
4. **An audit log written with `peek(auditLog::write)` stopped recording after a refactor to `.count()`.** Since Java 9, `count()` on a sized source skips the pipeline when nothing can change the count. Never put required work in `peek`; do it in a real terminal operation (`forEach`) or a loop.
5. **A parallel total uses `reduce(BigDecimal.ONE, BigDecimal::add)` and the totals are off by a few units, differently on each server.** `ONE` is not the identity of addition and is added once per chunk; the chunk count depends on the cores. Use `BigDecimal.ZERO`.
6. **A job reads a 5 GB log with `Files.readAllLines` and then streams it, and runs out of memory.** Use `try (Stream<String> lines = Files.lines(path)) { ... }`: it's lazy, reads line by line, and closes the file.
7. **A service finds the first matching record with `list.stream().sorted(cmp).filter(p).findFirst()` and it's slow on 10⁶ records.** `sorted` sorts everything first (O(n log n) and O(n) memory). If you need the smallest match, use `filter(p).min(cmp)`: O(n), O(1) memory.
8. **A teammate counts errors with `int[] errors = {0}; lines.forEach(l -> { if (l.contains("ERROR")) errors[0]++; });`.** It works sequentially but is a hidden side effect that breaks in parallel. Write `long errors = lines.filter(l -> l.contains("ERROR")).count();`.

9. **"After switching a `TreeSet` to a custom comparator, a `.sorted()` call became visible in the profiler."**
   `sorted()` used to be skipped because the set was in natural order. With a comparator the stream must sort again. Drop the extra `sorted()` if the set's order is what you want (14b, trace 1).
10. **"A job that reads unique IDs with `Stream.generate(source::next).distinct().limit(1000)` hangs some nights."**
    On those nights fewer than 1000 different IDs exist, so `distinct` waits forever. Add a bound on the source (`limit` on the raw stream, or `takeWhile`) before `distinct` (14b, trace 3).
11. **"An import builds `toMap(Row::id, Row::email)` and fails with an NPE on some files."**
    Some rows have no e-mail. Filter them out, use `Optional`, or collect with `groupingBy` / a loop (14b, trace 4).
12. **"A batch total uses `IntStream.sum()` and became negative once volumes grew."**
    `int` overflowed past 2,147,483,647. Use `mapToLong(...).sum()` or `asLongStream().sum()` (14b, trace 7).

## 14b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small programs that check sorted-skipping, count-skipping, infinite streams, collector corners, empty streams, parallel reduce, small corners and vertical execution.
>
> **Picture:** a test drive: the rules in the note are the manual, and these runs take the car out on the road to prove them.

Eight small runs that check this note's claims on the real JDK. Trace 1 counts `compareTo` calls to see whether `sorted()` really ran; trace 3 uses a guard that stops an infinite source after a million elements, and a 1-second time limit for the one pipeline that never ends.

```java
import java.util.*;                                            // collections
import java.util.function.*;                                   // functional interfaces
import java.util.stream.*;                                     // streams and collectors

public class Day46Trace {                                      // eight small runs that check the note's claims
    static int cmp = 0;                                        // counts compareTo calls
    record Num(int v) implements Comparable<Num> { public int compareTo(Num o) { cmp++; return Integer.compare(v, o.v); } } // a number that counts its comparisons
    static List<Num> nums(int... v) { List<Num> r = new ArrayList<>(); for (int x : v) r.add(new Num(x)); return r; } // helper
    static String top(Throwable e) { StackTraceElement s = e.getStackTrace()[0]; return s.getClassName().replace("java.util.", "") + "." + s.getMethodName(); } // where it was thrown

    public static void main(String[] args) throws Exception {  // runs the traces in order
        System.out.println("== 1. when is sorted() skipped? (compareTo calls)"); // section 8, step 6
        TreeSet<Num> natural = new TreeSet<>(nums(5, 3, 8, 1, 9, 2)); cmp = 0; // a naturally sorted source
        List<Num> r1 = natural.stream().sorted().toList(); System.out.println("  TreeSet (natural) .sorted(): " + cmp + " calls, " + r1); // skipped
        TreeSet<Num> reversed = new TreeSet<>(Comparator.reverseOrder()); reversed.addAll(nums(5, 3, 8, 1, 9, 2)); cmp = 0; // sorted, but by a comparator
        List<Num> r2 = reversed.stream().sorted().toList(); System.out.println("  TreeSet (reverse comparator) .sorted(): " + cmp + " calls, " + r2); // must sort
        List<Num> list = nums(5, 3, 8, 1, 9, 2); cmp = 0; list.stream().sorted().toList(); int once = cmp; // one sort
        cmp = 0; list.stream().sorted().filter(n -> n.v() > 1).sorted().toList(); System.out.println("  list .sorted(): " + once + " calls; .sorted().filter().sorted(): " + cmp + " calls"); // the second is skipped
        cmp = 0; list.stream().sorted(Comparator.reverseOrder()).sorted().toList(); System.out.println("  .sorted(reverse).sorted(): " + cmp + " calls (both run)"); // not skipped
        cmp = 0; list.stream().sorted().map(n -> n).sorted().toList(); System.out.println("  .sorted().map(x -> x).sorted(): " + cmp + " calls (map clears SORTED)"); // not skipped

        System.out.println("== 2. when does count() skip the lambdas?"); // section 8 output 5
        String[] what = {"List .map", "List .peek", "List .filter", "List .flatMap", "HashSet .map", "iterate().limit(3) .map", "List .skip(1).map"}; // pipelines
        List<Supplier<Long>> runs = List.of(() -> List.of(1, 2, 3).stream().map(x -> { cmp++; return x; }).count(), () -> List.of(1, 2, 3).stream().peek(x -> cmp++).count(), // map, peek
            () -> List.of(1, 2, 3).stream().filter(x -> { cmp++; return true; }).count(), () -> List.of(1, 2, 3).stream().flatMap(x -> { cmp++; return Stream.of(x); }).count(), // filter, flatMap
            () -> new HashSet<>(List.of(1, 2, 3)).stream().map(x -> { cmp++; return x; }).count(), () -> Stream.iterate(1, x -> x + 1).limit(3).map(x -> { cmp++; return x; }).count(), // HashSet, iterate
            () -> List.of(1, 2, 3).stream().skip(1).map(x -> { cmp++; return x; }).count()); // skip
        for (int i = 0; i < what.length; i++) { cmp = 0; long c = runs.get(i).get(); System.out.printf("  %-26s count %d, lambda calls %d%n", what[i], c, cmp); } // run each

        System.out.println("== 3. infinite streams: distinct is lazy, sorted is a barrier"); // mistake 9
        System.out.println("  iterate(1, x+1).distinct().limit(5): " + Stream.iterate(1, x -> x + 1).distinct().limit(5).toList()); // works
        int[] pulled = {0}; try { Stream.iterate(1, x -> x + 1).peek(x -> { if (++pulled[0] == 1_000_000) throw new IllegalStateException(); }).sorted().limit(5).toList(); } catch (IllegalStateException e) { System.out.println("  .sorted().limit(5): pulled " + pulled[0] + " elements and gave nothing yet (stopped by a guard)"); } // barrier
        pulled[0] = 0; List<Integer> l5 = Stream.iterate(9, x -> x - 1).peek(x -> pulled[0]++).limit(5).sorted().toList(); System.out.println("  .limit(5).sorted(): " + l5 + ", pulled " + pulled[0]); // limit first
        Thread th = new Thread(() -> System.out.println("  generate(() -> 1).distinct().limit(2): " + Stream.generate(() -> 1).distinct().limit(2).toList())); th.setDaemon(true); th.start(); th.join(1000); // never finds a 2nd value
        System.out.println("  generate(() -> 1).distinct().limit(2): " + (th.isAlive() ? "still running after 1 s (it never ends)" : "finished")); // report

        System.out.println("== 4. collector corners");          // section 6
        try { Stream.of("a", "bb", "cc").collect(Collectors.toMap(String::length, s -> s)); } catch (IllegalStateException e) { System.out.println("  toMap duplicate: " + e.getMessage()); } // the message
        try { Stream.of("a").collect(Collectors.toMap(s -> s, s -> (String) null)); } catch (NullPointerException e) { System.out.println("  toMap null value, no merge: NPE from " + top(e)); } // requireNonNull
        try { Stream.of("a").collect(Collectors.toMap(s -> s, s -> (String) null, (x, y) -> x)); } catch (NullPointerException e) { System.out.println("  toMap null value, with merge: NPE from " + top(e)); } // HashMap.merge
        try { Stream.of("a").collect(Collectors.groupingBy(s -> (String) null)); } catch (NullPointerException e) { System.out.println("  groupingBy null key: NPE, message: " + e.getMessage()); } // classifier null
        System.out.println("  partitioningBy(x > 9) on [1, 2]: " + Stream.of(1, 2).collect(Collectors.partitioningBy(x -> x > 9)) + "; groupingBy(x > 9): " + Stream.of(1, 2).collect(Collectors.groupingBy(x -> x > 9))); // both keys vs one
        Map<String, List<String>> byLen = Stream.of("bb", "a", "cc", "d").collect(Collectors.groupingBy(s -> "len" + s.length(), TreeMap::new, Collectors.toList())); System.out.println("  groupingBy with TreeMap::new: " + byLen.getClass().getSimpleName() + " " + byLen); // sorted keys

        System.out.println("== 5. empty streams and result lists"); // section 5 corners
        System.out.println("  empty: allMatch " + Stream.empty().allMatch(x -> false) + ", noneMatch " + Stream.empty().noneMatch(x -> true) + ", anyMatch " + Stream.empty().anyMatch(x -> true)); // vacuous truth
        System.out.println("  IntStream.of(): sum " + IntStream.of().sum() + ", max " + IntStream.of().max() + ", average " + IntStream.of().average() + ", reduce(op) " + Stream.<Integer>empty().reduce(Integer::sum)); // empties
        List<String> tl = Stream.of("x", null).toList(); String add; try { tl.add("y"); add = "added"; } catch (UnsupportedOperationException e) { add = "UnsupportedOperationException"; } // toList()
        System.out.println("  toList() with a null: " + tl + ", add -> " + add + "; Collectors.toList() class: " + Stream.of(1).collect(Collectors.toList()).getClass().getSimpleName()); // ArrayList today

        System.out.println("== 6. parallel reduce with a fake identity and a non-associative operator"); // section 9
        System.out.println("  reduce(10, sum) on 1..4: sequential " + Stream.of(1, 2, 3, 4).reduce(10, Integer::sum) + ", parallel " + Stream.of(1, 2, 3, 4).parallel().reduce(10, Integer::sum)); // 20 vs 50 here
        System.out.println("  reduce(0, sum): sequential " + Stream.of(1, 2, 3, 4).reduce(0, Integer::sum) + ", parallel " + Stream.of(1, 2, 3, 4).parallel().reduce(0, Integer::sum)); // a true identity
        System.out.println("  reduce(0, a - b) on 1..8: sequential " + IntStream.rangeClosed(1, 8).reduce(0, (a, b) -> a - b) + ", parallel " + IntStream.rangeClosed(1, 8).parallel().reduce(0, (a, b) -> a - b)); // not associative
        System.out.println("  collect(toList()) in parallel keeps order: " + IntStream.range(0, 20).parallel().boxed().collect(Collectors.toList())); // ordered result

        System.out.println("== 7. small corners from sections 3, 4 and 7"); // creating and primitive streams
        int[] arr = {3, 1, 2}; System.out.println("  Stream.of(int[]).count() = " + Stream.of(arr).count() + ", Arrays.stream(int[]).count() = " + Arrays.stream(arr).count()); // 1 vs 3
        System.out.println("  dropWhile(x < 3) on [1, 2, 3, 1]: " + Stream.of(1, 2, 3, 1).dropWhile(x -> x < 3).toList() + ", takeWhile: " + Stream.of(1, 2, 5, 1).takeWhile(x -> x < 3).toList()); // [3, 1] and [1, 2]
        System.out.println("  iterate(1, x < 100, x * 3): " + Stream.iterate(1, x -> x < 100, x -> x * 3).toList()); // [1, 3, 9, 27, 81]
        System.out.println("  IntStream.of(MAX, 1).sum() = " + IntStream.of(Integer.MAX_VALUE, 1).sum() + ", asLongStream().sum() = " + IntStream.of(Integer.MAX_VALUE, 1).asLongStream().sum()); // overflow
        List<Integer> src = new ArrayList<>(List.of(1, 2, 3)); try { src.stream().forEach(x -> { if (x == 1) src.add(9); }); System.out.println("  no exception"); } catch (ConcurrentModificationException e) { System.out.println("  adding to the source inside forEach: ConcurrentModificationException, list now " + src); } // after the walk

        System.out.println("== 8. vertical execution through flatMap and limit"); // section 8
        List<String> trace = new ArrayList<>(); List<String> got = Stream.of("a b", "c d e", "f").peek(l -> trace.add("line[" + l + "]")).flatMap(l -> Arrays.stream(l.split(" ")).peek(w -> trace.add(w))).limit(3).toList(); // limit 3 words
        System.out.println("  result " + got + ", trace " + trace); // the inner stream stops too (Java 10+)
    }
}
```
```text
== 1. when is sorted() skipped? (compareTo calls)
  TreeSet (natural) .sorted(): 0 calls, [Num[v=1], Num[v=2], Num[v=3], Num[v=5], Num[v=8], Num[v=9]]
  TreeSet (reverse comparator) .sorted(): 5 calls, [Num[v=1], Num[v=2], Num[v=3], Num[v=5], Num[v=8], Num[v=9]]
  list .sorted(): 10 calls; .sorted().filter().sorted(): 10 calls
  .sorted(reverse).sorted(): 17 calls (both run)
  .sorted().map(x -> x).sorted(): 15 calls (map clears SORTED)
== 2. when does count() skip the lambdas?
  List .map                  count 3, lambda calls 0
  List .peek                 count 3, lambda calls 0
  List .filter               count 3, lambda calls 3
  List .flatMap              count 3, lambda calls 3
  HashSet .map               count 3, lambda calls 0
  iterate().limit(3) .map    count 3, lambda calls 3
  List .skip(1).map          count 2, lambda calls 0
== 3. infinite streams: distinct is lazy, sorted is a barrier
  iterate(1, x+1).distinct().limit(5): [1, 2, 3, 4, 5]
  .sorted().limit(5): pulled 1000000 elements and gave nothing yet (stopped by a guard)
  .limit(5).sorted(): [5, 6, 7, 8, 9], pulled 5
  generate(() -> 1).distinct().limit(2): still running after 1 s (it never ends)
== 4. collector corners
  toMap duplicate: Duplicate key 2 (attempted merging values bb and cc)
  toMap null value, no merge: NPE from Objects.requireNonNull
  toMap null value, with merge: NPE from HashMap.merge
  groupingBy null key: NPE, message: element cannot be mapped to a null key
  partitioningBy(x > 9) on [1, 2]: {false=[1, 2], true=[]}; groupingBy(x > 9): {false=[1, 2]}
  groupingBy with TreeMap::new: TreeMap {len1=[a, d], len2=[bb, cc]}
== 5. empty streams and result lists
  empty: allMatch true, noneMatch true, anyMatch false
  IntStream.of(): sum 0, max OptionalInt.empty, average OptionalDouble.empty, reduce(op) Optional.empty
  toList() with a null: [x, null], add -> UnsupportedOperationException; Collectors.toList() class: ArrayList
== 6. parallel reduce with a fake identity and a non-associative operator
  reduce(10, sum) on 1..4: sequential 20, parallel 50
  reduce(0, sum): sequential 10, parallel 10
  reduce(0, a - b) on 1..8: sequential -36, parallel 0
  collect(toList()) in parallel keeps order: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19]
== 7. small corners from sections 3, 4 and 7
  Stream.of(int[]).count() = 1, Arrays.stream(int[]).count() = 3
  dropWhile(x < 3) on [1, 2, 3, 1]: [3, 1], takeWhile: [1, 2]
  iterate(1, x < 100, x * 3): [1, 3, 9, 27, 81]
  IntStream.of(MAX, 1).sum() = -2147483648, asLongStream().sum() = 2147483648
  adding to the source inside forEach: ConcurrentModificationException, list now [1, 2, 3, 9]
== 8. vertical execution through flatMap and limit
  result [a, b, c], trace [line[a b], a, b, line[c d e], c]
```
**What to notice:**
- Trace 1: 0 calls for the natural `TreeSet`; the reverse-comparator set was sorted again; `sorted().filter().sorted()` costs exactly one sort.
- Trace 2: only `filter` and `flatMap` forced the lambdas to run on a `List`; `iterate().limit(3)` always runs them.
- Trace 3: `sorted()` pulled a million elements without giving one back; `limit` before `sorted` pulled 5.
- Trace 4: the exact duplicate-key message, and the two different places a null value is rejected.
- Trace 5: the empty-stream answers from section 5, and `toList()` holding a null but refusing `add`.
- Trace 6: on this 8-core box the fake identity 10 was added 4 times (50); a true identity gives 10 both ways.
- Trace 7: `Stream.of(int[])` has one element; `IntStream.sum()` wrapped to −2,147,483,648.
- Trace 8: the third word ends the whole pipeline, even in the middle of the second line.

## 14c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** six stream built-ins written as plain loops and compared with the JDK on 500 random cases.
>
> **Picture:** taking a toy apart and building your own copy: if yours behaves the same every time, you understand how it works.

Section 4 listed the loop behind each operation. Here are six stream built-ins written as those plain loops and compared with the JDK on 500 random inputs each (including negative numbers and empty lines).

```java
import java.util.*;                                            // collections
import java.util.stream.*;                                     // streams and collectors

public class Day46Builtins {                                   // stream built-ins rebuilt as plain loops and checked on 500 random cases each
    static Random rnd = new Random(4646);                      // fixed seed
    static Map<Integer, Long> myCounting(List<Integer> xs) { Map<Integer, Long> m = new HashMap<>(); for (int x : xs) m.merge(x % 5, 1L, Long::sum); return m; } // groupingBy(x % 5, counting())
    static List<Integer> myDistinct(List<Integer> xs) { Set<Integer> seen = new HashSet<>(); List<Integer> out = new ArrayList<>(); for (int x : xs) if (seen.add(x)) out.add(x); return out; } // first occurrence, encounter order
    static List<String> myFlatMap(List<String> lines) { List<String> out = new ArrayList<>(); for (String l : lines) for (String w : l.split(" ")) if (!w.isEmpty()) out.add(w); return out; } // a nested loop
    static String myJoining(List<Integer> xs) { StringBuilder b = new StringBuilder("["); for (int i = 0; i < xs.size(); i++) { if (i > 0) b.append(", "); b.append(xs.get(i)); } return b.append("]").toString(); } // prefix, separators, suffix
    static Map<Boolean, List<Integer>> myPartition(List<Integer> xs) { Map<Boolean, List<Integer>> m = new HashMap<>(); m.put(false, new ArrayList<>()); m.put(true, new ArrayList<>()); for (int x : xs) m.get(x % 2 == 0).add(x); return m; } // both keys always
    static String myStats(List<Integer> xs) { long c = 0, s = 0; int mn = Integer.MAX_VALUE, mx = Integer.MIN_VALUE; for (int x : xs) { c++; s += x; mn = Math.min(mn, x); mx = Math.max(mx, x); } return c + " " + s + " " + mn + " " + mx + " " + (c == 0 ? 0.0 : (double) s / c); } // count, sum, min, max, average

    public static void main(String[] args) {                   // 500 random cases per built-in
        int gc = 0, di = 0, fm = 0, jo = 0, pa = 0, st = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            List<Integer> xs = new ArrayList<>(); for (int i = 0, n = rnd.nextInt(30); i < n; i++) xs.add(rnd.nextBoolean() ? rnd.nextInt(10) : rnd.nextInt()); // small and huge values (some negative)
            if (xs.stream().collect(Collectors.groupingBy(x -> x % 5, Collectors.counting())).equals(myCounting(xs))) gc++; // groupingBy + counting
            if (xs.stream().distinct().toList().equals(myDistinct(xs))) di++; // distinct
            List<String> lines = new ArrayList<>(); for (int i = 0, n = rnd.nextInt(5); i < n; i++) { StringBuilder b = new StringBuilder(); for (int j = 0, m = 1 + rnd.nextInt(4); j < m; j++) b.append(rnd.nextInt(3) == 0 ? "" : "w" + rnd.nextInt(9)).append(' '); lines.add(b.toString().strip()); } // lines with words (and some empty lines)
            if (lines.stream().flatMap(l -> Arrays.stream(l.split(" ")).filter(w -> !w.isEmpty())).toList().equals(myFlatMap(lines))) fm++; // flatMap
            if (xs.stream().map(String::valueOf).collect(Collectors.joining(", ", "[", "]")).equals(myJoining(xs))) jo++; // joining
            if (xs.stream().collect(Collectors.partitioningBy(x -> x % 2 == 0)).equals(myPartition(xs))) pa++; // partitioningBy
            IntSummaryStatistics s = xs.stream().mapToInt(Integer::intValue).summaryStatistics(); String jdk = s.getCount() + " " + s.getSum() + " " + s.getMin() + " " + s.getMax() + " " + s.getAverage(); if (jdk.equals(myStats(xs))) st++; // summaryStatistics (sum is a long)
        }
        System.out.println("groupingBy(f, counting()): " + gc + "/" + T); // results
        System.out.println("distinct(): " + di + "/" + T);      // results
        System.out.println("flatMap: " + fm + "/" + T);         // results
        System.out.println("joining(\", \", \"[\", \"]\"): " + jo + "/" + T); // results
        System.out.println("partitioningBy: " + pa + "/" + T);  // results
        System.out.println("summaryStatistics: " + st + "/" + T); // results
    }
}
```
```text
groupingBy(f, counting()): 500/500
distinct(): 500/500
flatMap: 500/500
joining(", ", "[", "]"): 500/500
partitioningBy: 500/500
summaryStatistics: 500/500
```
| Built-in | The loop inside | Time | Extra space |
|---|---|---|---|
| `groupingBy(f, counting())` | `map.merge(f(x), 1L, Long::sum)` | O(n) expected | O(groups) |
| `distinct()` | `if (seen.add(x)) out.add(x)` | O(n) expected | O(distinct) |
| `flatMap(f)` | a nested loop over `f(x)` | O(total output) | O(1) |
| `joining(sep, pre, suf)` | a `StringBuilder` (inside: a `StringJoiner`) | O(total length) | O(total length) |
| `partitioningBy(p)` | two lists, picked by `p(x)`; both keys always present | O(n) | O(n) |
| `summaryStatistics()` | count, `long` sum, min, max in one pass; average = sum / count (0.0 when empty) | O(n) | O(1) |

**Worth remembering:** `summaryStatistics()` keeps the sum in a `long`, so it does not overflow where `IntStream.sum()` does. `min` and `max` of an empty one are `Integer.MAX_VALUE` and `Integer.MIN_VALUE`.

## 15. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make stream pipelines second nature, and teach you when a loop is better.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Rewrite five loops from your own code as streams, then decide honestly which ones were clearer before.
2. Word frequency: read a text, print the top 10 words with `groupingBy(w -> w, counting())`, then sort the entries by count descending and word ascending.
3. LeetCode 1. Two Sum, 49. Group Anagrams and 347. Top K Frequent Elements, each with a stream-based solution (and note where a loop is simpler).
4. Write the loop equivalent of `groupingBy(f, TreeMap::new, mapping(g, toSet()))` by hand.
5. Measure `IntStream.range(0, n).sum()` vs a loop vs `Stream<Integer>` for n = 10³, 10⁶, 10⁸, sequential and parallel.
6. The [Day 46 practice set](day-46-practice-problems.md): 10 problems where you write the pipeline and the loop behind it.

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Stream** = source + lazy intermediate operations + **one** terminal operation that starts everything; single-use; stores nothing.
- **Inside:** a linked list of stages turned into a chain of sinks; elements go through **one at a time** (vertical); short-circuit terminals stop the source loop.
- **Loops:** filter = `if`, map = assignment, flatMap = nested loop, distinct = `seen.add`, sorted = buffer + sort (barrier), limit = `break`, reduce = accumulator, groupingBy = `map.merge`.
- **Collectors:** `toList`, `toMap` (merge for duplicates; no null values), `groupingBy` (+ downstream, + map factory), `partitioningBy` (both keys always), `joining`, `summarizingInt`, `teeing`.
- **Corners:** empty → `Optional`; `allMatch` on empty is true; `IntStream.sum()` overflows; `toList()` is unmodifiable; `count()` may skip `peek`/`map`.
- **Parallel:** common pool (cores − 1); needs associativity, a real identity, no shared state, big CPU-bound work, a good splitter; measure first.

---

**Next:** [Day 46 practice problems](day-46-practice-problems.md), then [Day 47: Optional, immutability and records](day-47-optional-immutability-records.md).
