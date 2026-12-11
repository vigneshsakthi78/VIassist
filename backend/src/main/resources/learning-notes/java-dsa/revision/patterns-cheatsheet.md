# Patterns Cheat Sheet: which pattern for which problem

**How to use it:** read the problem statement and underline the **signal words**. Find them in the left column, try the pattern in the middle, and revisit the day on the right if you've forgotten how. The constraint table at the bottom tells you which Big-O is fast enough before you write a line.

## 1. Signals → pattern → day
> **In one line:** words in a problem that point to a pattern, and the day that teaches it.
>
> **Picture:** clues in a detective story that point to the culprit.


| Signal in the problem statement | Try this pattern | Day |
|---|---|---|
| "sorted array", "find a pair / triple with sum X", "reverse in place", "palindrome" | **Two pointers** from both ends | 14 |
| "remove duplicates in place", "move zeros", "partition" | **Two pointers**, slow writer + fast reader | 13, 14 |
| "contiguous subarray / substring", "longest / shortest window with …", "at most k distinct" | **Sliding window** (grow right, shrink left) | 15 |
| "sum of a range", "subarray sum equals k", "many range-sum queries, no updates" | **Prefix sums** (+ `HashMap` of prefix counts for "equals k") | 13, 16 |
| "seen before?", "count frequencies", "first unique", "group anagrams", "two sum unsorted" | **HashMap / HashSet** | 16 |
| "valid brackets", "undo", "evaluate expression", "nearest smaller / greater", "next warmer day" | **Stack** / **monotonic stack** | 17 |
| "sliding window maximum", "process in arrival order" | **Deque** (monotonic) / **queue** | 15, 17 |
| "all ways", "every combination / permutation / subset", "place N queens", n ≤ 20 | **Backtracking** (choose, explore, unchoose) | 18, 31 |
| "sorted" + "find / first / last / insert position", "minimum X such that it works", "maximise the minimum" | **Binary search** (on the index or on the answer) | 20 |
| "rotated sorted array", "peak element" | **Binary search** on which half is sorted / rising | 20 |
| "merge intervals", "meeting rooms", "sort by end time", "at most one per …" | **Sort + greedy** (prove with an exchange argument) | 19, 30 |
| "middle of list", "cycle in list", "k-th from end", "reverse a list" | **Linked list: fast/slow pointers**, dummy head | 21 |
| "tree depth / height / diameter / path sum", "level by level" | **Tree DFS** (recursion) / **BFS with a queue** | 22 |
| "BST", "k-th smallest", "floor / ceiling", "keep it sorted while inserting" | **BST inorder** / `TreeMap` / `TreeSet` | 23 |
| "top k", "k-th largest", "merge k sorted lists", "running median", "schedule by priority" | **Heap** (`PriorityQueue`) of size k, or two heaps | 24 |
| "grid", "islands", "connected", "spread / infection", "fewest steps (unweighted)" | **BFS / DFS** on a graph or grid; multi-source BFS | 25 |
| "dependencies", "prerequisites", "build order", "is there a cycle in tasks" | **Topological sort** (Kahn's algorithm) | 26 |
| "cheapest / fastest route", "weighted edges", "network delay" | **Dijkstra**; 0/1 weights → **0-1 BFS**; negative → **Bellman–Ford** | 27 |
| "number of ways", "minimum cost to reach", "can you make X", choices that repeat | **1D DP** (state, transition, base, order, answer) | 28 |
| "two strings" (LCS, edit distance), "grid paths", "knapsack / capacity" | **2D DP** | 29 |
| "dictionary of words", "prefix", "autocomplete", "starts with" | **Trie** | 32 |
| "maximum XOR of two numbers" | **Binary trie** | 32, 35 |
| "are a and b connected?" with edges only **added**, "number of groups", "redundant connection", "minimum spanning tree" | **Union-Find (DSU)**, Kruskal | 33 |
| "range sum / min **with updates**", "count smaller numbers after self", "rank in a leaderboard" | **Fenwick tree** (sums) / **segment tree** (min, max, anything) | 34 |
| "single number", "subsets of n ≤ 20 items", "flags / permissions", "power of two" | **Bit manipulation**, bitmask DP | 35 |
| "find a pattern in text", "repeated substring", "longest prefix that is also a suffix" | **KMP / Z-function / rolling hash** | 36 |
| "shortest distance between **every** pair", n ≤ ~400, "transitive closure", "negative cycle anywhere" | **Floyd–Warshall** (k outermost) | 37 |
| "single link / router whose failure disconnects", "critical connections" | **Bridges / articulation points** (`tin`, `low`) | 37 |
| "groups that can all reach each other" (one-way), "circular dependency groups", "make it strongly connected", "2-SAT / OR rules" | **SCC** (Kosaraju) + condensation DAG | 37 |
| "next greater / smaller", "days until", "stock span", "largest rectangle", "sum of subarray minimums" | **Monotonic stack** (store indexes) | 38 |
| "max / min of every window of size k", "longest window with max − min ≤ limit" | **Monotonic deque** | 38 |
| "merge / insert intervals", "total covered time", "free time", "overlaps" | **Sort by start + sweep**; decide closed vs half-open | 39 |
| "how many at once", "rooms", "peak concurrency" | **Sweep** sorted starts/ends (ends first on ties) or min-heap of ends | 39 |
| "add v to every element in [l, r]" many times, read at the end | **Difference array** (`TreeMap` or compression for big coordinates) | 39 |
| "longest increasing / chain / nested", n up to 10⁵+ | **LIS with binary search** (O(n log n)) | 40 |
| "merge / burst / cut / multiply a sequence; cost depends on neighbours" | **Interval DP** by length (choose the **last** step) | 40 |
| "assign n ≤ 20", "visit all", "fewest groups / rides" | **Bitmask DP** over sets | 35, 40 |
| tree + "choose nodes, rule between parent and child"; "answer for **every** node" | **Tree DP** (take/skip); **rerooting** | 40 |
| "simplify the ratio", "when do they all line up", "every k-th and every m-th" | **GCD / LCM** with Euclid (`a / g * b`) | 41 |
| "primes up to n", "count primes", "factorise many numbers" | **Sieve of Eratosthenes** / **SPF sieve** | 41 |
| "primes between L and R", R up to 10¹², R − L ≤ 10⁶ | **Segmented sieve** | 41 |
| "aᵇ", b up to 10¹⁸, "modulo" | **Fast power** (square and multiply) | 41 |
| "divide under a modulus", "nCr mod 10⁹+7", "number of paths in a grid" | **Fermat inverse** + factorial tables | 41 |
| "divisible by at least one of", "not divisible by any of" | **Inclusion–exclusion** over subsets (overflow check) | 35, 41 |
| "sum / pair divisible by k", negative values | **Residues** with `Math.floorMod` + `HashMap` | 16, 41 |
| "trailing zeros of n!", "power of p dividing n!" | **Legendre's formula** (divide n by p repeatedly) | 41 |
| "n-th number divisible by a or b" | **Binary search on the answer** + inclusion–exclusion count | 20, 41 |
| "close the file / connection / stream whatever happens" | **try-with-resources** (reverse close, suppressed exceptions) | 42 |
| "the caller passed something wrong" | throw **unchecked** (`IllegalArgumentException`, `IllegalStateException`) with the bad value | 42 |
| "recoverable failure outside the program" (I/O, network) | **checked** or a named domain exception; keep the cause when translating | 42 |
| "many inputs are invalid" (parsing millions of lines) | **validate first**, don't throw per bad input (creating exceptions is O(stack depth)) | 42 |
| "method should accept a list of any subtype" (read only) | `? extends T` parameter (**P**roducer **E**xtends) | 43 |
| "method writes Ts into a caller's list", "comparator for T" | `? super T` (**C**onsumer **S**uper), e.g. `Comparator<? super T>` | 43 |
| "one method for any comparable type" | `<T extends Comparable<? super T>>` | 43 |
| "in the order they first appeared", "LRU" | **LinkedHashMap / LinkedHashSet** (access order for LRU) | 44 |
| "largest ≤ x", "next event after t", "sorted keys with updates" | **TreeMap/TreeSet** `floorKey`/`ceilingKey` | 23, 44 |
| "remove while iterating" | `removeIf` or `Iterator.remove()` (never `list.remove` in for-each) | 44 |
| "sort by several fields, some descending" | `Comparator.comparing(..).thenComparing(.., reverseOrder())` | 44 |
| "behaviour chosen by a name/type", "pluggable operator" | `Map<String, LongBinaryOperator>` of lambdas (Strategy pattern) | 45 |
| "configurable rules", "collect all validation errors" | `List<Function<T, Optional<String>>>`, loop and `ifPresent(errs::add)` | 45 |
| "undo / redo" | command = pair of lambdas (do, undo); two `ArrayDeque` stacks; new action clears redo | 44, 45 |
| "default value is expensive" | `orElseGet(supplier)` / `computeIfAbsent`, never `orElse(call())` | 45 |
| "count/sum/list per category", "GROUP BY" | `groupingBy(key, [TreeMap::new], counting()/summingLong/mapping)` | 46 |
| "split into two groups" | `partitioningBy` (both keys always present) | 46 |
| "id → value, keys may repeat" | `toMap(k, v, merge, LinkedHashMap::new)` | 46 |
| "for each order, for each line" | `flatMap` (the stream form of a nested loop) | 46 |
| "first match in a huge list" | `filter(p).findFirst()` (lazy, short-circuits); `min(cmp)` instead of `sorted().findFirst()` | 46 |
| "may not exist", "find by id" (return type) | `Optional<T>` + `map`/`flatMap`/`orElseThrow` | 47 |
| "try A, else B, else C" (lazy fallbacks) | `Optional.or(() -> ...)` chain | 47 |
| "value object", "composite map key", "return several values" | a `record` (validate/normalise in the compact constructor) | 47 |
| "old versions must stay readable", "undo history cheaply" | persistent (immutable, shared) nodes | 47 |
| "closed set of variants" | `sealed interface` + records + pattern-matching `switch` | 47 |
| "shared counter", "many threads increment" | `AtomicLong` / `LongAdder` (never `volatile int` ++) | 48 |
| "per-key counts from many threads", "cache shared by requests" | `ConcurrentHashMap.merge` / `computeIfAbsent` | 48 |
| "producer / consumer", "hand off work between threads" | bounded `BlockingQueue` + poison pills | 48 |
| "run N tasks, collect results in order" | `ExecutorService.invokeAll` / list of Futures | 48 |
| "two locks", "transfer between accounts" | lock in a global order (smaller id first) | 48 |
| "threads must take turns" | shared turn variable + `wait` in a loop + `notifyAll` (or `Semaphore`) | 48 |
| "rule given as text", "AND / OR / NOT of conditions" | parse to postfix, a stack of `Predicate`s combined with `and`/`or`/`negate` | 45, 17 |
| "sort version numbers", "order by several fields" | `record` implementing `Comparable` (or `comparingInt(...).thenComparing(...)`) | 44, 47 |
| "core / max threads", "bounded queue", "what happens under overload" | `ThreadPoolExecutor`: core → queue → extra threads (only when the queue is full) → reject policy | 48 |
| "server slower every day", "OOM after a week" | leak: heap floor rising in the GC log → heap dump → MAT dominator tree → path to GC roots | 49 |
| "OutOfMemoryError: …" | read the message after the colon: heap / Metaspace / native thread / direct buffer / array size | 49 |
| "app hangs", "requests stuck" | 3 thread dumps 5–10 s apart; match `locked` and `waiting to lock` addresses | 49, 48 |
| "deep input-controlled recursion" (10⁵+ levels) | explicit stack/queue on the heap (default stack ≈ 22,000 small frames) | 49, 18 |
| "huge file", "10 GB log", "count matching lines" | stream: `Files.newBufferedReader` / `Files.lines` in try-with-resources; never `readAllLines` | 50 |
| "last N lines", "tail" | seek near the end and read blocks backwards (`RandomAccessFile`/`FileChannel`) | 50 |
| "garbled characters", "Ã©" | name the charset at every bytes ↔ chars boundary; strict vs lenient decoding | 50 |
| "readers must never see a partial file" | write a temp file, close, `Files.move(…, ATOMIC_MOVE)` | 50 |
| "parallel scan of one big file" | byte ranges aligned to the next line start | 50, 48 |
| "one instance", "lazy, thread-safe singleton" | holder idiom or `enum`; DCL only with `volatile` | 51 |
| "new type every month", "switch on type code" | Strategy / registry map (`Map<String, Strategy>`), open/closed | 51 |
| "many optional parameters", "validate before creating" | Builder with checks in `build()`, immutable record result | 51 |
| "notify listeners", "listener removes itself" | Observer with `CopyOnWriteArrayList`, unsubscribe handles | 51 |
| "add logging/caching/retry without touching the class" | Decorator (order matters), or a proxy | 51 |
| "a value is one of these shapes", "handle every case" | sealed interface + records + pattern `switch` without `default` | 52 |
| "thousands of blocking calls", "one thread per request" | virtual threads (`newVirtualThreadPerTaskExecutor`) + a `Semaphore` for scarce resources | 52 |
| "throughput dropped after moving to virtual threads" | look for pinning (`synchronized` around I/O): `-Djdk.tracePinnedThreads=short`, use `ReentrantLock` | 52 |
| "multi-line SQL/JSON in code" | text block (`\s` for trailing spaces), parameters never `formatted()` from user input | 52 |
| "is my fast solution right?", "tests pass but I don't trust them" | differential test vs a brute force, seeded, smallest sizes first; print the seed and the failing input | 53 |
| "green locally, red on the build server", "flaky test" | look for static state and order dependence, time, unseeded randomness, sleeps, races; run alone and paired | 53 |
| "code calls a payment API / mailer / clock" | inject the dependency; stub queries, mock important side effects, `Clock.fixed` for time | 53 |
| "100% coverage but bugs still slip through" | branch coverage + mutation testing (PIT); boundary tests kill the survivors | 53 |
| "alert when the minimum of the last w readings exceeds…" (GC floor, latency floor) | sliding-window minimum with a monotonic deque, O(n) | 15, 49 |
| "compare output with the expected file", "show what changed" | line LCS table, walk it printing `-`/`+`/unchanged lines (a golden-file diff) | 29, 53 |
| "same commit, different result", "which commit broke the test?" | group results per test and per commit: both outcomes on one commit = flaky; P→F pattern = broken by that commit | 53 |
| "overflow", "very large answer", "modulo 10⁹+7" | `long`, `% MOD` after every step, `Math.addExact` | 2, 3, 28 |

## 2. Constraint → the Big-O that fits (about 10⁸ simple steps per second in Java)
> **In one line:** the input size tells you how fast the solution must be.
>
> **Picture:** choosing a bicycle, a car or a plane from the distance.


| n up to | Fast enough | Typical patterns |
|---|---|---|
| 10–12 | O(n!) | permutations (backtracking) |
| 20–25 | O(2ⁿ · n) | subsets, bitmask DP |
| 100–500 | O(n³) | Floyd–Warshall, interval DP |
| 5,000 | O(n²) | 2D DP, pair checks |
| 10⁵–10⁶ | O(n log n) | sorting, heaps, binary search, Dijkstra, Fenwick |
| 10⁷–10⁸ | O(n) | two pointers, sliding window, prefix sums, KMP |
| 10⁹ and more | O(log n) or O(1) | binary search on the answer, maths |

## 3. When you're stuck (the 60-second checklist)
> **In one line:** a short list of questions to ask yourself when no idea comes.
>
> **Picture:** a pilot's checklist when a warning light comes on.


1. **Brute force first:** say it and its Big-O. Then ask "what work is repeated?"
2. **Repeated lookups?** → hash it (Day 16). **Repeated sub-answers?** → DP (Day 28).
3. **Sorted, or could I sort it?** → two pointers, binary search, greedy (Days 14, 19, 20, 30).
4. **"Contiguous"?** → sliding window or prefix sums (Days 13, 15).
5. **Relationships between things?** → it's a graph: BFS, DFS, topo sort, DSU, Dijkstra (Days 25 to 27, 33).
6. **Need the best / smallest repeatedly?** → heap (Day 24). **Need order plus fast insert?** → `TreeMap` (Day 23).
7. **Small n (≤ 20)?** → try everything: backtracking or bitmasks (Days 31, 35).

## 4. Traps that cost interviews (see [weak-spots.md](weak-spots.md))
> **In one line:** the most common mistakes, each with a link to the full weak spot.
>
> **Picture:** warning signs on a hiking trail.

- `int` overflow in sums, products, midpoints and comparators (`a - b`): use `long`, `>>> 1`, `Integer.compare`.
- `Integer` objects compared with `==` above 127.
- Marking BFS cells visited when **polling** instead of when **pushing**.
- Greedy without proof (coin change with 1, 3, 4 fails).
- Dijkstra with negative weights.
- Recursion depth over ~10,000 on Java's default stack: go iterative.
- Interval problems: mixing closed and half-open, and processing starts before ends at equal times.
- Monotonic stacks: storing values instead of indexes; counting ties on both sides.
- Printing LIS `tails` as if it were the subsequence.
- Number maths: `%` of a negative number is negative (use `Math.floorMod`); `/` is not modular division (use the inverse); Fermat needs a **prime** modulus; check `prod > n / p` **before** multiplying.
- Exceptions: `return`/`throw` in `finally`; empty catch blocks; wrapping without the cause; swallowing `InterruptedException`.
- Generics: `List<Integer>` is not a `List<Number>`; raw types cause heap pollution; no `new T[]`; `list.remove(1)` removes an index.
- Collections: equals without hashCode; mutable keys; `remove(int)` vs `remove(Object)`; `Arrays.asList` is fixed-size; TreeSet dedupes by comparator. Fail-fast is best-effort (removing the second-to-last element throws nothing).
- Lambdas: captured locals must be effectively final; `x % 2 == 1` misses negative odds; `orElse(call())` always calls; thousands of chained `andThen` links overflow the stack; recursive `computeIfAbsent` throws CME. A bound method reference `s::length` on a null `s` throws at once.
- Streams: no terminal operation = nothing runs; streams are single-use; `toMap` duplicate keys throw; `IntStream.sum()` overflows; `toList()` is unmodifiable; `count()` may skip `peek`; parallel `reduce` needs a real identity and associativity; never share mutable state in parallel.
- Optional/records: never return a null Optional; `orElse(call())` always calls; `final` ≠ immutable; `unmodifiableList` is a view; records with List/array components need copies (and arrays break equals); `Integer` `==` fails above 127.
- Concurrency: `count++` isn't atomic (even volatile); non-volatile stop flags; locks taken in different orders deadlock; `submit` hides exceptions until `get()`; unbounded pool queues; check-then-act on maps; `wait()` outside a loop; forgetting `shutdown()`. A pool grows past core only when its queue is full.
- JVM memory: local primitives on the stack but fields on the heap; Java GC is reachability, not reference counting; `Integer` is 16 bytes; `System.gc()` = a full GC; `-Xmx` = container limit → OOMKilled (137); ThreadLocal without `remove()` in pools; match OOM messages on stable phrases.
- I/O: unbuffered `read()` = a system call each; forgetting close/flush loses data; `Files.lines/list/walk` must be closed; `Files.*` decode strictly; count log entries, not lines; forgetting `flip()`; `String.startsWith` for paths.
- Design patterns: DCL without `volatile`; private constructor ≠ unbreakable (reflection, serialization, classloaders); removing listeners from an `ArrayList` mid-loop (CME or a silent skip); decorator order; `this.call()` bypasses Spring proxies; Square extends Rectangle; patterns without a current need.
- Modern Java: `var` + diamond = `ArrayList<Object>`; `default` hiding new enum constants; no `case null` → NPE; nested record patterns skip null components; text blocks strip trailing spaces; `_` is preview in 21; pinning in `synchronized`; pooling virtual threads or using them for CPU work; `Stream.toList()` is unmodifiable.
- Unit testing: no assertion; only the happy path; `assertEquals(actual, expected)` swapped; doubles without a delta; `assertThrows(Exception.class)` too broad; static state leaking between tests; `now()`/unseeded `Random`/`sleep` in tests; over-mocking; Surefire skipping classes not named `*Test`.
- Mock 6 traps: static initialisers run in source order (a singleton's counter reset to 0); `Map.of` duplicate keys fail at run time; a fixed `Clock` still has a zone; `WeakHashMap` keys that stay reachable (literals, cached Integers) are never dropped; rotating a log before checking the file isn't empty.
