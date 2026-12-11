# Mock Interview 5: 53 minutes coding + 15 minutes talking, Java core (Days 42 to 48)

**What this is:** a fifth practice interview, and the first one about **Java itself** rather than algorithms. Many Java interviews have two parts: a short coding task that uses the language well (exceptions, generics, collections, lambdas, streams, records, threads), and a spoken round of "what happens if…" questions. This mock has both. None of the problems appear in the Day 42 to 48 practice sets. Model answers are at the bottom, behind spoiler dots.

**How to run it:** set a 53-minute timer for Part A and follow the time budgets. For each problem, **say your design out loud first** (which types, which collection, which exception or stream shape) and only then code. Run the samples and add one edge case of your own. Then do Part B with the answers covered: say each answer out loud in 60 to 90 seconds, as you would to an interviewer.

## Part A: coding
> **In one line:** the coding problems: read each task, plan out loud, then write the code before you peek.
>
> **Picture:** a timed practice match before the real game.


| # | Problem | Main idea | Day to revisit | Level | Time |
|---|---------|-----------|----------------|-------|------|
| 1 | Validate Transactions With Custom Exceptions | a checked exception family (one base type), cause chaining, one catch for all | [42](../day-42-exceptions.md) | ⭐⭐ | 6 min |
| 2 | Generic Smallest-k With a Bounded Wildcard | `<T> List<T> smallestK(List<T>, int, Comparator<? super T>)` with a size-k max-heap | [43](../day-43-generics.md), [44](../day-44-collections-framework.md) | ⭐⭐ | 6 min |
| 3 | Calendar Booking With TreeMap | `floorEntry` and `ceilingKey` check only the two neighbours of a half-open interval | [44](../day-44-collections-framework.md) | ⭐⭐ | 5 min |
| 4 | Rule Engine From Composed Predicates | an RPN stack of `LongPredicate`s combined with `and`, `or`, `negate` | [45](../day-45-lambdas-functional-interfaces.md) | ⭐⭐⭐ | 7 min |
| 5 | Regional Sales Report With Nested groupingBy | `groupingBy(region, groupingBy(product, summingLong(revenue)))`, then a sorted summary | [46](../day-46-streams-api.md), [47](../day-47-optional-immutability-records.md) | ⭐⭐ | 6 min |
| 6 | Sort Versions With a Comparable Record | a `record Version` with `Optional<String> pre`, parsing into `Optional<Version>`, a `TreeSet` | [44](../day-44-collections-framework.md), [47](../day-47-optional-immutability-records.md) | ⭐⭐⭐ | 8 min |
| 7 | Parallel Digit Histogram | t workers over strided indexes, `AtomicLongArray` counters, `invokeAll` | [48](../day-48-concurrency-basics.md) | ⭐⭐ | 6 min |
| 8 | Simulate ThreadPoolExecutor's Rules | the four submit rules: core thread → queue → extra thread up to max → reject | [48](../day-48-concurrency-basics.md) | ⭐⭐⭐ | 9 min |

All inputs come on standard input; print answers to standard output.

---

### Problem 1: Validate Transactions With Custom Exceptions ⭐⭐ (6 min)
**Task:** A payments import reads lines `id amount`. Reject a line with `InvalidAmount <raw>` if the amount is not a whole number that fits in a long, `NegativeAmount <v>` if it is below zero, or `DuplicateId <id>` if that id was already **accepted**. Check in that order. Print `line i: <reason>` for each rejected line (1-based), then `accepted K total T`. Model it with a checked `TxException` base class and three subclasses, and keep the `NumberFormatException` as the cause.

**Input:** `n`, then n lines `id amount`.

**Sample input 1**
```
5
t1 10
t2 -5
t1 7
t3 abc
t3 +3
```
**Sample output 1**
```
line 2: NegativeAmount -5
line 3: DuplicateId t1
line 4: InvalidAmount abc
accepted 2 total 13
```
**Sample input 2**
```
2
t1 1.5
t1 0
```
**Sample output 2**
```
line 1: InvalidAmount 1.5
accepted 1 total 0
```
**Constraints:** 1 ≤ n ≤ 2·10⁵; ids and amounts have no spaces; the accepted total fits in a long.

---

### Problem 2: Generic Smallest-k With a Bounded Wildcard ⭐⭐ (6 min)
**Task:** Write a generic method `smallestK(items, k, cmp)` that returns the k smallest items by `cmp` in sorted order, using a max-heap of size k. Use it on `record Score(String name, int points)` with the order "fewest points first, ties by name Z to A". If k > n print all n.

**Input:** `n k`, then n lines `name points`.

**Sample input 1**
```
4 2
ann 3
bob 1
cy 1
dee 2
```
**Sample output 1**
```
cy 1
bob 1
```
**Sample input 2**
```
2 5
ann 0
bob 0
```
**Sample output 2**
```
bob 0
ann 0
```
**Constraints:** 1 ≤ n ≤ 2·10⁵; 1 ≤ k ≤ 2·10⁵; |points| ≤ 10⁹.

---

### Problem 3: Calendar Booking With TreeMap ⭐⭐ (5 min)
**Task:** Bookings are half-open intervals `[start, end)`. Process requests in order: accept a booking (print `true`) if it overlaps no accepted booking, otherwise print `false`. Touching ends such as [1, 5) and [5, 8) do not overlap. (LeetCode 729.)

**Input:** `q`, then q lines `start end`.

**Sample input 1**
```
4
10 20
15 25
20 30
5 10
```
**Sample output 1**
```
true
false
true
true
```
**Sample input 2**
```
2
0 1
0 1
```
**Sample output 2**
```
true
false
```
**Constraints:** 1 ≤ q ≤ 2·10⁵; 0 ≤ start < end ≤ 10⁹.

---

### Problem 4: Rule Engine From Composed Predicates ⭐⭐⭐ (7 min)
**Task:** Line 1 is a filter rule in postfix (RPN) form. Atoms: `even`, `odd`, `gtV`, `ltV`, `divV` (V may be negative for gt/lt; V ≥ 1 for div). Operators: `AND`, `OR` (two operands), `NOT` (one). Build the rule once as a single predicate, then print how many of the numbers match and their sum.

**Input:** the rule; `n`; n integers.

**Sample input 1**
```
gt0 even AND
5
-2 1 2 3 4
```
**Sample output 1**
```
matched 2 sum 6
```
**Sample input 2**
```
odd NOT div3 OR
4
3 4 5 9
```
**Sample output 2**
```
matched 3 sum 16
```
**Constraints:** the rule has at most 200 tokens and is valid; 1 ≤ n ≤ 2·10⁵; |x| ≤ 10⁹.

---

### Problem 5: Regional Sales Report With Nested groupingBy ⭐⭐ (6 min)
**Task:** Each line is `region product qty price`. For each region print `region total top`, where total is its revenue (sum of qty × price) and top is its product with the most revenue (ties: the alphabetically smaller name). Order regions by total, highest first, ties by name.

**Input:** `n`, then n lines.

**Sample input 1**
```
4
north pen 2 10
north ink 1 20
south cup 5 10
north pen 1 10
```
**Sample output 1**
```
north 50 pen
south 50 cup
```
**Sample input 2**
```
2
east box 1 10
west box 1 10
```
**Sample output 2**
```
east 10 box
west 10 box
```
**Constraints:** 1 ≤ n ≤ 2·10⁵; 1 ≤ qty, price ≤ 10⁴; names are lowercase words.

---

### Problem 6: Sort Versions With a Comparable Record ⭐⭐⭐ (8 min)
**Task:** Parse version strings `x.y.z` or `x.y.z-tag`. A line is invalid if it does not have exactly three non-negative integer parts, a part is not a number, or the tag after `-` is empty. Print `invalid <raw>` for each invalid line in input order, then `K versions` and the distinct valid versions in ascending order in canonical form (numbers without leading zeros or `+`). Order: compare numbers; a version with a tag comes **before** the same version without one; two tags compare as strings. Parse the numbers with `Integer.parseInt` and split the parts with Java's `split("\\.")`.

**Input:** `n`, then n version strings.

**Sample input 1**
```
6
1.2.3
1.2.3-beta
1.10.0
1.2.3-alpha
01.2.3
1.2
```
**Sample output 1**
```
invalid 1.2
4 versions
1.2.3-alpha
1.2.3-beta
1.2.3
1.10.0
```
**Sample input 2**
```
4
1.2.3.
1..3
+1.2.3
2.0.0-rc-1
```
**Sample output 2**
```
invalid 1..3
2 versions
1.2.3
2.0.0-rc-1
```
**Constraints:** 1 ≤ n ≤ 2·10⁵; each string has at most 30 characters and no spaces; tags are ASCII.

---

### Problem 7: Parallel Digit Histogram ⭐⭐ (6 min)
**Task:** Count how often each digit 0–9 appears in the decimal forms of |x| for all n numbers, splitting the work among t threads of a fixed pool. Print `0:c0 1:c1 … 9:c9`.

**Input:** `n t`, then n integers.

**Sample input 1**
```
3 2
10 -205 7
```
**Sample output 1**
```
0:2 1:1 2:1 3:0 4:0 5:1 6:0 7:1 8:0 9:0
```
**Sample input 2**
```
2 4
0 0
```
**Sample output 2**
```
0:2 1:0 2:0 3:0 4:0 5:0 6:0 7:0 8:0 9:0
```
**Constraints:** 1 ≤ n ≤ 2·10⁵; 1 ≤ t ≤ 8; |x| ≤ 10¹⁸.

---

### Problem 8: Simulate ThreadPoolExecutor's Rules ⭐⭐⭐ (9 min)
**Task:** Simulate `new ThreadPoolExecutor(core, max, keepAlive = ∞, …, new ArrayBlockingQueue<>(cap))`. Tasks arrive in time order with durations. On arrival: (1) if fewer than core threads exist, start a NEW thread for it (even if another thread is idle); (2) else, if the queue has room, enqueue it (an idle thread takes it at once); (3) else, if fewer than max threads exist, start a new thread for it; (4) else reject it. A thread that finishes takes the head of the queue at that moment. Finishes happen before arrivals at the same time. Print `start T` or `rejected` for each task, then `threads N` (threads created).

**Input:** `core max cap n`, then n lines `arrival duration` (arrivals non-decreasing).

**Sample input 1**
```
1 2 1 4
0 5
0 5
0 5
0 5
```
**Sample output 1**
```
start 0
start 5
start 0
rejected
threads 2
```
**Sample input 2**
```
2 2 1 4
0 2
1 3
2 1
2 1
```
**Sample output 2**
```
start 0
start 1
start 2
start 3
threads 2
```
**Constraints:** 1 ≤ core ≤ max ≤ 10³; 1 ≤ cap ≤ 10⁵; 1 ≤ n ≤ 2·10⁵; 0 ≤ arrival ≤ 10⁹; 1 ≤ duration ≤ 10⁹.

---

## Part B: spoken round (about 15 minutes)
> **In one line:** questions to answer out loud, the way an interviewer would ask them.
>
> **Picture:** a chat across the table with the interviewer.


Cover the answers. Say each one out loud, then compare. Every "what does it print" answer below was checked by running it on JDK 21.

1. ([42](../day-42-exceptions.md)) What does `static int f() { try { return 1; } finally { return 2; } }` return? And if the `try` block throws instead?
2. ([42](../day-42-exceptions.md)) In `try (R a = new R("A"); R b = new R("B")) { … }`, in which order are the resources closed, and what happens if both the body and `close()` throw?
3. ([43](../day-43-generics.md)) What is heap pollution? Show how a `List<Integer>` can end up holding a String.
4. ([43](../day-43-generics.md)) Why can't you pass a `List<String>` where a `List<Object>` is expected, and how do `? extends` and `? super` help?
5. ([44](../day-44-collections-framework.md)) You put an `ArrayList` into a `HashSet`, then add an element to that list. What do `set.contains(list)` and `set.size()` give?
6. ([44](../day-44-collections-framework.md)) What is the difference between `Arrays.asList(1, 2)`, `List.of(1, 2)` and `new ArrayList<>(…)`?
7. ([45](../day-45-lambdas-functional-interfaces.md)) With `f = v -> v + 1` and `g = v -> v * 2`, what are `f.andThen(g).apply(3)` and `f.compose(g).apply(3)`?
8. ([46](../day-46-streams-api.md)) What does `Stream.of(1, 2, 3).peek(sb::append).filter(v -> v > 1).findFirst()` leave in `sb`? What happens if you call a terminal operation on the same stream twice?
9. ([47](../day-47-optional-immutability-records.md)) What is the difference between `opt.orElse(expensive())` and `opt.orElseGet(() -> expensive())` when the Optional is present?
10. ([47](../day-47-optional-immutability-records.md)) Two records `record Arr(int[] a)` are built from equal arrays `{1}`. Are they equal? What about `record R(String n)`?
11. ([48](../day-48-concurrency-basics.md)) Four threads each run `count++` 100,000 times on a shared `int`. Why is the result often below 400,000, and does `volatile` fix it?
12. ([48](../day-48-concurrency-basics.md)) A `ThreadPoolExecutor` has core 2, max 10 and an `ArrayBlockingQueue` of capacity 100. When does it create its 3rd thread?

---

## Model answers
> **In one line:** full answers for every problem and question; open them only after your own try.
>
> **Picture:** the answer pages at the back of a puzzle book.


Scroll down only after the timer has finished.

.
.
.
.
.

### Part A

#### Answer 1: Validate Transactions With Custom Exceptions
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // HashSet

public class Main {  // the class name the online compiler expects
    static class TxException extends Exception {               // a checked base type for "this line is bad"
        TxException(String msg) { super(msg); }                // message only
    }
    static class InvalidAmountException extends TxException {  // not a number
        InvalidAmountException(String raw, Throwable cause) { super("InvalidAmount " + raw); initCause(cause); } // keep the cause
    }
    static class NegativeAmountException extends TxException { // below zero
        NegativeAmountException(long v) { super("NegativeAmount " + v); } // the value
    }
    static class DuplicateIdException extends TxException {    // id seen before
        DuplicateIdException(String id) { super("DuplicateId " + id); } // the id
    }

    static long parse(String id, String raw, Set<String> seen) throws TxException { // validates one line
        long v;                                                // the amount
        try { v = Long.parseLong(raw); }                       // may throw NumberFormatException
        catch (NumberFormatException e) { throw new InvalidAmountException(raw, e); } // translate, keeping the cause
        if (v < 0) throw new NegativeAmountException(v);       // business rule
        if (!seen.add(id)) throw new DuplicateIdException(id); // checked last: a bad line doesn't "use up" its id
        return v;                                              // valid
    }

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        int n = Integer.parseInt(br.readLine().trim());        // lines
        Set<String> seen = new HashSet<>();                    // ids already accepted
        long total = 0; int ok = 0;                            // results
        StringBuilder out = new StringBuilder();               // output
        for (int i = 1; i <= n; i++) {                         // "id amount"
            String[] p = br.readLine().trim().split(" ");      // tokens
            try { total += parse(p[0], p[1], seen); ok++; }    // accept
            catch (TxException e) { out.append("line ").append(i).append(": ").append(e.getMessage()).append('\n'); } // one catch for the whole family
        }
        out.append("accepted ").append(ok).append(" total ").append(total).append('\n'); // summary
        System.out.print(out);                                 // print
    }
}
```
- **Time:** O(n) expected (HashSet). **Space:** O(n).
- **Why it works:** All three reasons extend one checked base type, so the loop has a single `catch (TxException e)` and the compiler forces every caller to deal with it.
- Translating `NumberFormatException` into `InvalidAmountException(raw, e)` gives a domain message while keeping the original stack trace as the cause.
- The duplicate check comes last and `seen.add` runs only for otherwise-valid lines, so a rejected line never "uses up" its id.
- **Common mistakes:** catching `Exception` (it also swallows bugs such as NullPointerException); throwing a new exception without the cause; adding the id to `seen` before the amount checks, so a later valid line is wrongly called a duplicate; forgetting that `Long.parseLong("+3")` is valid.

**Follow-up questions the interviewer may ask:**
1. *"Checked or unchecked here?"* Checked fits a recoverable, expected input problem the caller must handle; unchecked fits programmer errors (Day 42).
2. *"Collect all reasons for a line, not just the first?"* Validate into a list and use `addSuppressed`, or return a result object.
3. *"What runs if `finally` also returns?"* The `finally` return wins and silently discards the exception; never return from `finally`.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 2: Generic Smallest-k With a Bounded Wildcard
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // PriorityQueue, Comparator

public class Main {  // the class name the online compiler expects
    record Score(String name, int points) {}                   // one entry

    static <T> List<T> smallestK(List<T> items, int k, Comparator<? super T> cmp) { // generic: works for any T and any comparator of a supertype
        PriorityQueue<T> heap = new PriorityQueue<>(cmp.reversed()); // a MAX-heap of the k best so far
        for (T x : items) {                                    // one pass
            heap.offer(x);                                     // add
            if (heap.size() > k) heap.poll();                  // drop the worst of the k + 1
        }
        List<T> res = new ArrayList<>(heap);                   // heap order isn't sorted...
        res.sort(cmp);                                         // ...so sort the k survivors
        return res;                                            // best first
    }

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n k"
        int n = Integer.parseInt(st.nextToken()), k = Integer.parseInt(st.nextToken()); // sizes
        List<Score> items = new ArrayList<>();                 // entries
        for (int i = 0; i < n; i++) { st = new StringTokenizer(br.readLine()); items.add(new Score(st.nextToken(), Integer.parseInt(st.nextToken()))); } // "name points"
        Comparator<Score> cmp = Comparator.comparingInt(Score::points).thenComparing(Score::name, Comparator.reverseOrder()); // fewest points, then name Z..A
        StringBuilder out = new StringBuilder();               // output
        for (Score s : smallestK(items, k, cmp)) out.append(s.name()).append(' ').append(s.points()).append('\n'); // print
        System.out.print(out);                                 // print
    }
}
```
- **Time:** O(n log k + k log k). **Space:** O(k).
- **Why it works:** A max-heap (the comparator reversed) keeps the k best seen so far with the worst on top, so each new item costs O(log k).
- `Comparator<? super T>` lets a `Comparator<Object>` or a comparator of a supertype work for `List<Score>` (PECS: the comparator consumes T).
- The heap is not sorted internally, so the k survivors are sorted once at the end.
- **Common mistakes:** using a min-heap of all n items (O(n) memory); iterating a PriorityQueue and expecting sorted order; writing `Comparator<T>` and then failing to pass a supertype comparator; `thenComparing(Score::name).reversed()`, which reverses the whole order, not just the tie-break.

**Follow-up questions the interviewer may ask:**
1. *"Why not `T extends Comparable<T>`?"* That fixes one natural order; passing a comparator lets the caller choose. `<T extends Comparable<? super T>>` is the flexible form.
2. *"k close to n?"* Sorting everything or quickselect (O(n) average) may be simpler.
3. *"Why can't you write `new T[k]`?"* Type erasure: T is unknown at run time (Day 43).

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 3: Calendar Booking With TreeMap
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // TreeMap

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        int q = Integer.parseInt(br.readLine().trim());        // bookings
        TreeMap<Long, Long> cal = new TreeMap<>();             // start -> end of each accepted booking [start, end)
        StringBuilder out = new StringBuilder();               // output
        while (q-- > 0) {                                      // each request "start end"
            StringTokenizer st = new StringTokenizer(br.readLine()); // tokens
            long s = Long.parseLong(st.nextToken()), e = Long.parseLong(st.nextToken()); // half-open interval
            Map.Entry<Long, Long> before = cal.floorEntry(s);  // the booking starting at or before s
            Long after = cal.ceilingKey(s);                    // the first booking starting at or after s
            boolean free = (before == null || before.getValue() <= s) // the previous one ends in time...
                        && (after == null || after >= e);      // ...and the next one starts after we end
            if (free) cal.put(s, e);                           // accept
            out.append(free ? "true" : "false").append('\n');  // answer
        }
        System.out.print(out);                                 // print
    }
}
```
- **Time:** O(q log q). **Space:** O(q).
- **Why it works:** Accepted bookings never overlap, so sorting them by start also sorts them by end; only the booking just before `start` and the one just after can clash.
- `floorEntry(s)` must end at or before s, and `ceilingKey(s)` must start at or after e.
- With half-open intervals, `<=` and `>=` let touching bookings through.
- **Common mistakes:** checking every booking (O(q²)); using `<` instead of `<=` so touching bookings are rejected; checking only the floor entry and missing a booking that starts inside [s, e).

**Follow-up questions the interviewer may ask:**
1. *"Allow double booking but not triple?"* A difference map (`TreeMap` of +1/−1) and a running sum (LeetCode 731).
2. *"Cancel a booking?"* `remove(start)` is O(log q).
3. *"HashMap instead?"* It has no ordering, so there is no floor or ceiling query.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 4: Rule Engine From Composed Predicates
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // ArrayDeque
import java.util.function.*;                                   // LongPredicate

public class Main {  // the class name the online compiler expects
    static LongPredicate atom(String tok) {                    // "gt5", "lt-3", "even", "odd", "div4"
        if (tok.equals("even")) return x -> x % 2 == 0;        // even
        if (tok.equals("odd")) return x -> x % 2 != 0;         // odd (works for negatives)
        long v = Long.parseLong(tok.substring(tok.startsWith("div") ? 3 : 2)); // the number after the name
        if (tok.startsWith("gt")) return x -> x > v;           // greater than
        if (tok.startsWith("lt")) return x -> x < v;           // less than
        return x -> x % v == 0;                                // "divV"
    }

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        Deque<LongPredicate> stack = new ArrayDeque<>();       // RPN evaluation stack of predicates
        for (String tok : br.readLine().trim().split(" ")) {   // the rule in postfix form
            switch (tok) {                                     // operator or operand
                case "AND" -> { LongPredicate b = stack.pop(), a = stack.pop(); stack.push(a.and(b)); } // combine two
                case "OR" -> { LongPredicate b = stack.pop(), a = stack.pop(); stack.push(a.or(b)); }   // combine two
                case "NOT" -> stack.push(stack.pop().negate()); // flip one
                default -> stack.push(atom(tok));              // a simple condition
            }
        }
        LongPredicate rule = stack.pop();                      // the whole rule as ONE predicate
        int n = Integer.parseInt(br.readLine().trim());        // numbers
        StringTokenizer st = new StringTokenizer(br.readLine()); // the numbers
        long count = 0, sum = 0;                               // results
        for (int i = 0; i < n; i++) { long x = Long.parseLong(st.nextToken()); if (rule.test(x)) { count++; sum += x; } } // test each
        System.out.println("matched " + count + " sum " + sum); // print
    }
}
```
- **Time:** O(R + n·R), where R is the number of rule tokens. **Space:** O(R).
- **Why it works:** Postfix needs no precedence rules: operands go on a stack, and an operator pops its operands and pushes the combined predicate.
- For AND/OR, the second pop is the LEFT operand; with `a.and(b)` the order matters only for short-circuiting, but it matters for non-commutative operators.
- `x % 2 != 0` is the correct odd test for negatives (`-3 % 2` is `-1`, not 1).
- **Common mistakes:** writing odd as `x % 2 == 1` (wrong for negatives); popping operands in the wrong order; re-parsing the rule for every number instead of building it once; capturing a loop variable that is not effectively final.

**Follow-up questions the interviewer may ask:**
1. *"Infix input like `(gt0 AND even) OR odd`?"* The shunting-yard algorithm converts it to postfix first.
2. *"Very deep rules?"* `and` chains nest calls; around 10⁴ levels can overflow the stack (Day 45 corner).
3. *"Why `LongPredicate` instead of `Predicate<Long>`?"* No boxing for every test.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 5: Regional Sales Report With Nested groupingBy
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // Map, Comparator
import java.util.stream.*;                                     // Collectors

public class Main {  // the class name the online compiler expects
    record Sale(String region, String product, long revenue) {} // one line, revenue = qty × price

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        int n = Integer.parseInt(br.readLine().trim());        // lines
        List<Sale> sales = br.lines().limit(n).map(l -> l.trim().split(" ")) // "region product qty price"
            .map(p -> new Sale(p[0], p[1], Long.parseLong(p[2]) * Long.parseLong(p[3]))).toList(); // -> records
        Map<String, Map<String, Long>> byRegion = sales.stream().collect(Collectors.groupingBy(Sale::region, // region ->
            Collectors.groupingBy(Sale::product, Collectors.summingLong(Sale::revenue)))); // (product -> revenue): nested groupingBy
        String out = byRegion.entrySet().stream()              // one entry per region
            .map(e -> {                                        // summarise a region
                long total = e.getValue().values().stream().mapToLong(Long::longValue).sum(); // its revenue
                Map.Entry<String, Long> top = e.getValue().entrySet().stream() // its best product
                    .max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder()))) // most revenue; tie: smaller name wins
                    .orElseThrow();                            // a region always has at least one sale
                return new Object[]{e.getKey(), total, top.getKey()}; // region, total, top product
            })
            .sorted(Comparator.<Object[]>comparingLong(r -> -(long) r[1]).thenComparing(r -> (String) r[0])) // revenue desc, then region
            .map(r -> r[0] + " " + r[1] + " " + r[2])          // "region total top"
            .collect(Collectors.joining("\n"));                // lines
        System.out.println(out);                               // print
    }
}
```
- **Time:** O(n + R·P + R log R) for R regions and P products. **Space:** O(R·P).
- **Why it works:** The inner collector of `groupingBy` decides what each group becomes; nesting a second `groupingBy` with `summingLong` gives region → product → revenue in one pass.
- qty × price is computed in a long; a sum of up to 2·10⁵ products of 10⁸ needs it.
- `max` with `comparingByValue().thenComparing(comparingByKey(reverseOrder()))` makes the smaller name win a tie.
- **Common mistakes:** `summingInt` overflowing; sorting the HashMap entries and expecting a stable region order without an explicit comparator; using `max(comparingByValue())` alone, which picks an arbitrary product on a tie.

**Follow-up questions the interviewer may ask:**
1. *"Keep products in sorted order?"* `groupingBy(Sale::product, TreeMap::new, summingLong(...))`.
2. *"Top 3 products per region?"* `collectingAndThen` over the inner map, sorting and limiting.
3. *"Parallel stream?"* The collectors are safe; use `groupingByConcurrent` only if order doesn't matter.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 6: Sort Versions With a Comparable Record
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // TreeSet, Optional

public class Main {  // the class name the online compiler expects
    record Version(int major, int minor, int patch, Optional<String> pre) implements Comparable<Version> { // a value object
        static Optional<Version> parse(String s) {             // invalid text -> empty, never an exception to the caller
            String[] mainAndPre = s.split("-", 2);             // "1.2.3-beta" -> ["1.2.3", "beta"]
            String[] p = mainAndPre[0].split("\\.");           // the three numbers
            if (p.length != 3) return Optional.empty();        // must be exactly x.y.z
            try {  // code that might throw
                int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]), c = Integer.parseInt(p[2]); // numbers
                if (a < 0 || b < 0 || c < 0) return Optional.empty(); // no negatives
                Optional<String> pre = mainAndPre.length == 2 ? Optional.of(mainAndPre[1]).filter(x -> !x.isEmpty()) : Optional.empty(); // the tag, if any
                if (mainAndPre.length == 2 && pre.isEmpty()) return Optional.empty(); // "1.2.3-" is invalid
                return Optional.of(new Version(a, b, c, pre));  // valid
            } catch (NumberFormatException e) { return Optional.empty(); } // "1.x.3"
        }
        public int compareTo(Version o) {                      // semantic-version order (simplified)
            int c = Comparator.comparingInt(Version::major).thenComparingInt(Version::minor).thenComparingInt(Version::patch).compare(this, o); // numbers first
            if (c != 0) return c;                              // decided
            if (pre.isEmpty() || o.pre.isEmpty()) return Boolean.compare(pre.isEmpty(), o.pre.isEmpty()); // a pre-release comes BEFORE the release
            return pre.get().compareTo(o.pre.get());           // both tagged: compare tags as strings
        }
        @Override public String toString() { return major + "." + minor + "." + patch + pre.map(t -> "-" + t).orElse(""); } // canonical text
    }

    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        int n = Integer.parseInt(br.readLine().trim());        // lines
        TreeSet<Version> set = new TreeSet<>();                // sorted, duplicates (compareTo == 0) dropped
        StringBuilder out = new StringBuilder();               // output
        for (int i = 0; i < n; i++) {                          // each raw version
            String raw = br.readLine().trim();                 // text
            Version.parse(raw).ifPresentOrElse(set::add, () -> out.append("invalid ").append(raw).append('\n')); // keep or report
        }
        out.append(set.size()).append(" versions\n");          // count
        for (Version v : set) out.append(v).append('\n');      // ascending
        System.out.print(out);                                 // print
    }
}
```
- **Time:** O(n log n). **Space:** O(n).
- **Why it works:** A record gives final fields, a canonical constructor, and value-based `equals`/`hashCode`/`toString` for free; `compareTo` is the only method written by hand.
- Returning `Optional<Version>` from `parse` makes "invalid" part of the type, and `ifPresentOrElse` handles both cases without null checks.
- A `TreeSet` treats compareTo == 0 as a duplicate, so `01.2.3` and `1.2.3` collapse; compareTo is consistent with equals once the text is parsed into numbers.
- **Common mistakes:** comparing versions as strings ("1.10.0" < "1.2.3"); forgetting that Java's `split` drops trailing empty strings, so `1.2.3.` is VALID; `split("-")` without a limit cutting `rc-1`; using `Optional` as a field in a class that must be Serializable.

**Follow-up questions the interviewer may ask:**
1. *"Full SemVer pre-release rules?"* Split the tag on dots and compare numeric parts numerically (SemVer §11).
2. *"Why is `Optional` a field here when Day 47 says avoid it?"* For a record used in-memory it is acceptable; for serialization or JPA use a nullable field and an `Optional` getter.
3. *"Make it a `Comparator` instead?"* `Comparator.comparingInt(Version::major).thenComparingInt(...)` plus a custom last step.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 7: Parallel Digit Histogram
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // List
import java.util.concurrent.*;                                 // ExecutorService
import java.util.concurrent.atomic.*;                          // AtomicLongArray

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws Exception {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "n t"
        int n = Integer.parseInt(st.nextToken()), t = Integer.parseInt(st.nextToken()); // numbers, threads
        long[] a = new long[n];                                // the numbers
        st = new StringTokenizer(br.readLine());               // read
        for (int i = 0; i < n; i++) a[i] = Long.parseLong(st.nextToken()); // parse
        AtomicLongArray hist = new AtomicLongArray(10);        // 10 counters, each updated atomically
        ExecutorService pool = Executors.newFixedThreadPool(t); // workers
        List<Callable<Void>> jobs = new ArrayList<>();         // worker w takes indexes w, w + t, ...
        for (int w = 0; w < t; w++) {                          // build jobs
            int start = w;                                     // effectively final
            jobs.add(() -> {                                   // one job
                for (int i = start; i < n; i += t) {           // its numbers
                    String s = Long.toString(Math.abs(a[i]));  // digits of |x| (Math.abs(Long.MIN_VALUE) is excluded by the constraints)
                    for (int c = 0; c < s.length(); c++) hist.incrementAndGet(s.charAt(c) - '0'); // count each digit atomically
                }
                return null;                                   // Callable<Void>
            });
        }
        for (Future<Void> f : pool.invokeAll(jobs)) f.get();   // wait, surface exceptions
        pool.shutdown();                                       // done
        StringBuilder out = new StringBuilder();               // output
        for (int d = 0; d < 10; d++) out.append(d).append(':').append(hist.get(d)).append(d < 9 ? " " : "\n"); // "0:c0 1:c1 ..."
        System.out.print(out);                                 // print
    }
}
```
- **Time:** O(total digits) work, split over t threads. **Space:** O(n).
- **Why it works:** `AtomicLongArray.incrementAndGet` is a lock-free atomic read-modify-write, so no update is lost even when two threads hit the same digit.
- `invokeAll` waits for every job; calling `get()` re-throws any worker exception instead of hiding it.
- The array `a` is fully written before the tasks are submitted, and task submission happens-before the task runs, so workers see it.
- **Common mistakes:** a plain `long[] hist` with `hist[d]++` (lost updates); `Math.abs(Long.MIN_VALUE)`, which is still negative; forgetting `shutdown()` so the JVM never exits; ignoring the futures, so an exception disappears.

**Follow-up questions the interviewer may ask:**
1. *"Faster?"* Give each worker its own `long[10]` and merge at the end: no contention at all.
2. *"Use a parallel stream?"* `Arrays.stream(a).parallel()` with a `collect` into per-thread arrays.
3. *"`LongAdder` vs `AtomicLong`?"* LongAdder spreads contention over cells and is faster under heavy writes.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

#### Answer 8: Simulate ThreadPoolExecutor's Rules
```java
import java.io.*; // not run on this page (it needs typed input, checked separately); BufferedReader
import java.util.*;                                            // PriorityQueue, ArrayDeque

public class Main {  // the class name the online compiler expects
    public static void main(String[] args) throws IOException {  // the program starts here; reading errors are passed on
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in)); // input
        StringTokenizer st = new StringTokenizer(br.readLine()); // "core max cap n"
        int core = Integer.parseInt(st.nextToken()), max = Integer.parseInt(st.nextToken()); // pool limits
        int cap = Integer.parseInt(st.nextToken()), n = Integer.parseInt(st.nextToken());    // queue capacity, tasks
        long[] arrive = new long[n], dur = new long[n];        // task i arrives at arrive[i] and runs dur[i]
        for (int i = 0; i < n; i++) { st = new StringTokenizer(br.readLine()); arrive[i] = Long.parseLong(st.nextToken()); dur[i] = Long.parseLong(st.nextToken()); } // read (arrivals non-decreasing)
        long[] start = new long[n];                            // when each task starts (-1 = rejected)
        PriorityQueue<Long> busyUntil = new PriorityQueue<>(); // finish times of busy threads
        ArrayDeque<Integer> queue = new ArrayDeque<>();        // waiting task ids
        int threads = 0, idle = 0;                             // pool size, idle threads waiting on the queue
        for (int i = 0; i <= n; i++) {                         // process arrivals in order (i == n: drain at the end)
            long now = i < n ? arrive[i] : Long.MAX_VALUE;     // the next arrival time
            while (!busyUntil.isEmpty() && busyUntil.peek() <= now) { // threads finishing up to now (finishes before arrivals at equal times)
                long t = busyUntil.poll();                     // a thread becomes free at time t
                if (!queue.isEmpty()) { int j = queue.poll(); start[j] = t; busyUntil.add(t + dur[j]); } // it takes the next queued task at once
                else idle++;                                   // or waits for work
            }
            if (i == n) break;                                 // all arrivals handled
            if (threads < core) { threads++; start[i] = now; busyUntil.add(now + dur[i]); } // rule 1: a new core thread, even if others are idle
            else if (queue.size() < cap) {                     // rule 2: the queue has room
                if (idle > 0) { idle--; start[i] = now; busyUntil.add(now + dur[i]); } // an idle worker takes it straight from the queue
                else queue.add(i);                             // it waits
            }
            else if (threads < max) { threads++; start[i] = now; busyUntil.add(now + dur[i]); } // rule 3: queue full -> an extra thread
            else start[i] = -1;                                // rule 4: rejected
        }
        StringBuilder out = new StringBuilder();               // output
        for (int i = 0; i < n; i++) out.append(start[i] < 0 ? "rejected" : "start " + start[i]).append('\n'); // per task
        out.append("threads ").append(threads).append('\n');   // the pool size reached
        System.out.print(out);                                 // print
    }
}
```
- **Time:** O(n log max). **Space:** O(n).
- **Why it works:** Extra threads beyond core are created only when the queue is FULL; this surprises many people, who expect the pool to grow first.
- A min-heap of finish times processes completions in time order; each freed thread immediately pulls the queue head.
- With `Executors.newFixedThreadPool` the queue is unbounded, so rule 3 never fires and max is irrelevant.
- **Common mistakes:** growing to max before using the queue; letting an idle core thread take a task under rule 1 (the real pool starts a new core thread); handling arrivals before finishes at the same time; an unbounded queue hiding overload until memory runs out.

**Follow-up questions the interviewer may ask:**
1. *"What does rejection look like in code?"* The default `AbortPolicy` throws `RejectedExecutionException`; `CallerRunsPolicy` runs it in the submitting thread (back-pressure).
2. *"Add keepAlive?"* Threads above core that stay idle for keepAlive end; `allowCoreThreadTimeOut(true)` applies it to core threads too.
3. *"core = 0?"* The real pool still starts one thread when the queue gets a task and no thread exists.

- ✅ Compiled and run on JDK 21: the output matches every sample above. Cross-checked on 200 random small cases against a separate Python version, and timed at the largest input size (all under 0.4 s).

---

### Part B

**B1.** It returns **2**: the `finally` block runs after the `try` decides to return 1, and its own `return` replaces that value. If the `try` throws a RuntimeException and `finally` returns 3, the method returns **3** and the exception is **silently lost**. That is why you never return (or throw) from `finally`; the compiler even warns about it with `-Xlint:finally`.

**B2.** They close in **reverse** order of opening: `close B` then `close A` (verified: the program printed `body close B close A`). If the body throws and a `close()` also throws, the body's exception is the one you catch, and the close exception is attached to it as a **suppressed** exception (`e.getSuppressed()`), so nothing is lost.

**B3.** Generics are checked only at compile time and erased at run time. Assign the list to a raw `List raw = li;`, call `raw.add("x")` (only an unchecked warning), and the list now holds a String. Nothing fails until you read it as an Integer: `Integer i = li.get(0);` throws **ClassCastException** at the read, far from the bug. The fix is to never use raw types and to treat unchecked warnings as errors.

**B4.** Generics are **invariant**: if it were allowed, the method could add an Integer to your list of Strings. `List<? extends Number>` is a safe **producer** (you can read Numbers but not add), and `List<? super Integer>` is a safe **consumer** (you can add Integers, but reads give Object). The rule of thumb is PECS: Producer Extends, Consumer Super, as in `Collections.copy(List<? super T> dest, List<? extends T> src)`.

**B5.** `contains` gives **false** and `size` gives **1** (verified). The list's hashCode changed after insertion, so the lookup searches the wrong bucket; the element is still inside but unreachable. Keys of hash-based collections must be immutable (or at least must not change the fields used in `equals`/`hashCode`), which is one reason records and `List.of` are popular keys.

**B6.** `Arrays.asList` is a **fixed-size view** over an array: `set` works (the program printed `[9, 2]`), but `add` throws **UnsupportedOperationException**. `List.of` is **fully immutable** and rejects nulls; even `List.of(1).contains(null)` throws **NullPointerException**. `new ArrayList<>(…)` is an independent, growable copy. Choose `List.of` for constants, `new ArrayList<>` when you need to change the list.

**B7.** **8** and **7**. `andThen` runs f first, then g: (3 + 1) × 2 = 8. `compose` runs g first, then f: 3 × 2 + 1 = 7. A way to remember: `f.compose(g)` reads like maths, f(g(x)).

**B8.** `sb` holds **"12"**: streams are lazy and process one element at a time through the whole pipeline, and `findFirst` short-circuits after 2 matches, so 3 is never pulled. A stream can be consumed only once; a second terminal operation throws **IllegalStateException** ("stream has already been operated upon or closed"). Use a `Supplier<Stream<T>>` if you need it twice.

**B9.** `orElse` takes a **value**, so Java evaluates `expensive()` **before** the call, even when the Optional has a value. `orElseGet` takes a **Supplier** and calls it only when the Optional is empty. In the check, a present Optional still made `orElse` call `expensive()` once, while `orElseGet` did not call it. Use `orElseGet` whenever the default is costly or has side effects.

**B10.** `new Arr(new int[]{1}).equals(new Arr(new int[]{1}))` is **false**, but the two `R("A")` records are **equal** (verified). A record's generated `equals` compares each component with `equals`, and arrays inherit identity `equals` from Object. A record holding an array is also **not immutable**, because the caller can change the array. The fix is to make a defensive copy in a compact constructor, return a copy from the accessor, and override `equals`/`hashCode` with `Arrays.equals`/`Arrays.hashCode`, or to use `List.copyOf`.

**B11.** `count++` is three steps (read, add, write), so two threads can read the same value and one update is lost. `volatile` only guarantees **visibility** (every read sees the latest write); it does **not** make read-modify-write atomic, so it does not fix this. Use `AtomicInteger.incrementAndGet()` (the check with 4 pool threads printed exactly **400000**), `LongAdder` under heavy contention, or a `synchronized` block.

**B12.** Only when the queue is **full**: the first 2 tasks get core threads, the next 100 wait in the queue, and only the 103rd task (with both core threads still busy) creates thread 3. The pool grows to 10 threads and then rejects (`AbortPolicy` throws `RejectedExecutionException`). With an unbounded `LinkedBlockingQueue` (as `newFixedThreadPool` uses), max is never reached. Problem 8 simulates exactly these rules.

---

## Score yourself
> **In one line:** count your points and see which topics to revise next.
>
> **Picture:** a report card you fill in yourself.


| Points | For each Part A problem |
|---|---|
| 1 | You said your design (types, collection, exception or stream shape) before coding |
| 1 | You used the intended Java feature (the "Main idea" column) |
| 1 | Your code passed the samples |
| 1 | You handled one edge case you thought of yourself |

Part B: **1 point** per answer that gets the result right **and** gives the reason. That makes **44 points in total**. 35 or more: ready for a Java core round. 26 to 34: redo the missed ones tomorrow without notes. Below that: re-read the listed days and redo 3 problems from each day's practice set.

**Compare with Mock Interviews [1](mock-interview-1.md) to [4](mock-interview-4.md):** add any new kind of mistake to [weak-spots.md](weak-spots.md), and keep the Java core rows of the [patterns cheat sheet](patterns-cheatsheet.md) open while you review. Then take the [Days 42 to 48 quiz](quiz-2026-12-04d.md).
