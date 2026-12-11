# Master Revision: Days 1 to 53 (Java, DSA and Core Java) in One Place

**Goal:** one easy page per day for the last week before an interview. For each of the 53 days you get a 3-line summary, the one code template you must be able to write from memory, the traps interviewers love, the top 3 questions with short answers, and links to the full note and its practice set. Every template below compiles on JDK 21, and the algorithm templates were also run against small tests before this guide was written.

---

## How to use this guide
> **In one line:** read one block, cover it, write the template from memory, say the 3 answers out loud, and open the full note only for what you got wrong.
>
> **Picture:** a pilot's quick-reference card: not the whole manual, just what you must never get wrong.

1. **Day 7 to day 1 before the interview:** follow the [30-day plan](30-day-revision-plan.md) if you have a month; with one week, do about 8 days of this guide per evening.
2. **For each day:** read the summary (1 minute), write the template on paper without looking (3 minutes), compare, then answer the 3 questions out loud (2 minutes).
3. **Anything you miss** goes to [weak-spots.md](weak-spots.md); open the full note's "Every-corner checklist" for that day.
4. **The night before:** only the [patterns cheat sheet](patterns-cheatsheet.md), the "Top traps" lines below, and sleep.

| Block | Days | What it covers |
|---|---|---|
| Java basics | 1–12 | programs, types, operators, I/O, control flow, methods, arrays, strings, classes, OOP, Big-O |
| Core DSA patterns | 13–24 | arrays, two pointers, sliding window, hashing, stacks/queues, recursion, sorting, binary search, linked lists, trees, BSTs, heaps |
| Graphs and DP | 25–31 | BFS/DFS, topological sort, shortest paths, 1D/2D DP, greedy, backtracking |
| Advanced DSA | 32–41 | tries, union-find, segment/Fenwick trees, bits, string algorithms, advanced graphs, monotonic stack, intervals, advanced DP, math |
| Core Java | 42–53 | exceptions, generics, collections, lambdas, streams, records, concurrency, JVM/GC, I/O, design patterns, modern Java, testing |

---

## Day 1: What is a Program? (Java basics)
> **In one line:** you write `.java` source, `javac` turns it into platform-independent bytecode (`.class`), and the JVM on each machine runs it.
>
> **Picture:** a recipe written once in a universal language, and a local cook (the JVM) in every kitchen who can follow it.

**Summary**
- `.java` → `javac` → `.class` bytecode → JVM runs it: "write once, run anywhere". Bytecode is portable; the JVM itself is platform-specific.
- JDK (tools + JRE) ⊃ JRE (JVM + libraries) ⊃ JVM. Since Java 11 you install a JDK.
- `public static void main(String[] args)` is the entry point; Java is case-sensitive; statements end with `;`.

**Must-know template**
```java
public static void main(String[] args) {                         // the JVM calls exactly this signature
    System.out.println("Hello, " + (args.length > 0 ? args[0] : "world")); // standard output; args come from the command line
    System.err.println("this goes to standard error");          // a separate stream, often used for logs and errors
}
```

**Top traps**
- File name must match the `public` class name (`Main.java` for `public class Main`).
- Compile-time errors stop `.class` creation; runtime errors (exceptions) crash a running program.
- `String[] args` can be named anything, but `main` must be `public static void` to be the entry point.

**Top 3 interview questions**
1. **Is Java platform independent?** The bytecode is; each OS needs its own JVM, which is platform-dependent.
2. **JDK vs JRE vs JVM?** JVM runs bytecode; JRE = JVM + standard libraries; JDK = JRE + compiler and tools (`javac`, `jar`, `jshell`).
3. **Why is `main` static?** The JVM calls it before any object exists, so it must belong to the class, not an instance.

📖 Full note: [Day 1](../day-01-what-is-a-program.md) · Practice: [Day 1 practice](../day-01-practice-problems.md)

## Day 2: Variables and Data Types
> **In one line:** a variable is a named, typed box; Java has 8 primitive types with fixed sizes, and everything else is a reference to an object.
>
> **Picture:** labelled jars of fixed sizes on a shelf: a `byte` jar is tiny, a `long` jar is big, and pouring a big jar into a small one spills.

**Summary**
- 8 primitives: `byte`(1) `short`(2) `int`(4) `long`(8) `float`(4) `double`(8) `char`(2, UTF-16) `boolean`. Fields get defaults; locals don't.
- Widening is automatic; narrowing needs a cast and can truncate or overflow. `int / int` is integer division.
- Wrappers (`Integer`, `Character`, …): autoboxing, a cache for −128..127, compare with `equals`; unboxing `null` throws NPE. Money → `BigDecimal`.

**Must-know template**
```java
static void types() {                                            // the conversions you must know
    long big = Integer.MAX_VALUE + 1L;                           // 2147483648: the L makes it long arithmetic
    int overflow = Integer.MAX_VALUE + 1;                        // -2147483648: int arithmetic wraps silently
    double avg = 7 / 2.0;                                        // 3.5: one double operand makes it decimal division
    int truncated = (int) 3.99;                                  // 3: casting cuts off the fraction
    Integer a = 127, b = 127, c = 128, d = 128;                  // autoboxing uses Integer.valueOf
    boolean cached = a == b, notCached = c == d;                 // true, false: only -128..127 are cached
    boolean right = c.equals(d);                                 // true: always compare wrappers with equals
    BigDecimal money = new BigDecimal("0.10").add(new BigDecimal("0.20")); // exactly 0.30 (0.1 + 0.2 as double is not)
}
```

**Top traps**
- `Integer == Integer` works for small numbers and fails for 128+: use `equals`.
- `0.1 + 0.2 != 0.3` with `double`; never use `double` for money.
- `long x = 1000 * 1000 * 1000 * 10;` overflows before the assignment: write `10L`.

**Top 3 interview questions**
1. **How many primitive types are there?** Eight: byte, short, int, long, float, double, char, boolean.
2. **`int` vs `Integer`?** A primitive value vs an object wrapper; `Integer` can be `null`, works in collections, and has a cache for −128..127.
3. **What is autoboxing?** The compiler converts between primitives and wrappers automatically (`Integer.valueOf` / `intValue()`); unboxing `null` throws NullPointerException.

📖 Full note: [Day 2](../day-02-variables-and-data-types.md) · Practice: [Day 2 practice](../day-02-practice-problems.md)

## Day 3: Operators
> **In one line:** arithmetic, comparison, logical and bitwise operators, with integer division, `%` signs, `++` order and short-circuiting as the classic traps.
>
> **Picture:** the buttons on a calculator, where a few buttons behave differently from what the label suggests.

**Summary**
- `int / int` truncates toward zero; `%` takes the sign of the left operand (`-7 % 3 == -1`).
- `x++` uses then adds, `++x` adds then uses; `&&`/`||` short-circuit, `&`/`|` don't.
- Bits: `&`, `|`, `^` (XOR, not power), `~`, `<<`, `>>` (keeps sign), `>>>` (zero fill).

**Must-know template**
```java
static int[] operators(int x) {                                  // the operator facts in one place
    int q = -7 / 2, r = -7 % 2;                                  // -3 and -1: truncation toward zero, sign of the left side
    int pos = Math.floorMod(-7, 3);                              // 2: a non-negative remainder for negative numbers
    int i = 5; i = i++;                                          // i stays 5: the old value is assigned back
    boolean safe = x != 0 && 10 / x > 1;                         // short-circuit: no division when x == 0
    int mid = (0 + Integer.MAX_VALUE) >>> 1;                     // unsigned shift avoids overflow in midpoints
    int even = x & 1;                                            // 0 for even, 1 for odd (works for negatives too)
    return new int[] {q, r, pos, i, mid, even, safe ? 1 : 0};    // return them so nothing is optimised away
}
```

**Top traps**
- `i = i++` leaves `i` unchanged.
- `x % 2 == 1` is false for negative odd numbers: use `x % 2 != 0` or `(x & 1) == 1`.
- `2 ^ 3` is 1 (XOR), not 8: use `Math.pow` or a shift.

**Top 3 interview questions**
1. **`i++` vs `++i`?** Post-increment yields the old value, pre-increment the new one; alone on a line they're the same.
2. **`&` vs `&&`?** `&&` skips the right side when the left is false (short-circuit); `&` always evaluates both and also works bitwise on integers.
3. **`>>` vs `>>>`?** `>>` fills with the sign bit (arithmetic shift); `>>>` fills with zeros, so negative numbers become large positive ones.

📖 Full note: [Day 3](../day-03-operators.md) · Practice: [Day 3 practice](../day-03-practice-problems.md)

## Day 4: Input and Output (Scanner, BufferedReader, printf)
> **In one line:** `Scanner` is easy but slow; `BufferedReader` + `StringTokenizer` is the fast way to read big input, and `printf`/`String.format` format output.
>
> **Picture:** Scanner is a friendly waiter who brings one item at a time; BufferedReader is a trolley that brings the whole order at once.

**Summary**
- `Scanner`: `nextInt()` reads a token and leaves the newline, so call `nextLine()` once before reading a full line.
- Big input: `BufferedReader.readLine()` (returns `null` at end of input) + `StringTokenizer`; print once with a `StringBuilder`.
- Format: `%d %s %.2f %n %-10s %,d %05d`; `String.format` returns the text instead of printing.

**Must-know template**
```java
static String fastIO(Reader input) throws IOException {         // the competitive/online-judge reading pattern
    BufferedReader in = new BufferedReader(input);               // buffered: few system calls
    int n = Integer.parseInt(in.readLine().trim());              // first line: how many numbers
    StringTokenizer st = new StringTokenizer(in.readLine());     // second line: the numbers
    long sum = 0;                                                // long: the sum of many ints can overflow int
    for (int i = 0; i < n; i++) sum += Long.parseLong(st.nextToken()); // parse each token
    StringBuilder out = new StringBuilder();                     // build output, print once
    out.append(String.format("n=%d sum=%,d avg=%.2f%n", n, sum, n == 0 ? 0.0 : (double) sum / n)); // formatted line
    return out.toString();                                       // the caller prints it
}
```

**Top traps**
- `nextInt()` then `nextLine()` returns an empty string (the leftover newline).
- `Scanner` on 10⁶ numbers is often too slow; use `BufferedReader`.
- Closing a `Scanner(System.in)` closes `System.in` for the rest of the program.

**Top 3 interview questions**
1. **`next()` vs `nextLine()`?** `next()` reads one token up to whitespace; `nextLine()` reads the rest of the current line.
2. **Scanner vs BufferedReader?** Scanner parses with regexes (convenient, slow); BufferedReader reads lines in big chunks (fast) and you parse yourself.
3. **What does `readLine()` return at the end of input?** `null`, so loop with `while ((line = in.readLine()) != null)`.

📖 Full note: [Day 4](../day-04-input-and-output.md) · Practice: [Day 4 practice](../day-04-practice-problems.md)

## Day 5: Making Decisions (if, else, switch)
> **In one line:** `if/else if/else` picks the first true branch; `switch` matches a value, falling through with `:` labels unless you `break`, and never with `->` labels.
>
> **Picture:** a railway junction: the first open track takes the train, and the other tracks are never visited.

**Summary**
- Order conditions from strictest to loosest; always use braces; `else` binds to the nearest `if`.
- `switch` works on int-like types, `char`, `String`, enums (and any type with Java 21 patterns), not `long`, `float`, `double` or `boolean`.
- Arrow switch: no fall-through; a switch expression returns a value, must be exhaustive, and uses `yield` inside blocks.

**Must-know template**
```java
static String grade(int score) {                                 // if / else if: strictest first
    if (score < 0 || score > 100) return "invalid";              // guard clause first
    if (score >= 90) return "A";                                 // the first true branch wins
    else if (score >= 75) return "B";                            // only checked when score < 90
    else return "C";                                             // everything else
}
static int daysIn(String month) {                                // a switch expression with arrows
    return switch (month) {                                      // a String switch (uses hashCode + equals inside)
        case "feb" -> 28;                                        // no break needed
        case "apr", "jun", "sep", "nov" -> 30;                   // several labels in one case
        default -> { int d = 31; yield d; }                      // a block yields its value
    };
}
```

**Top traps**
- A classic `case` without `break` falls through into the next case.
- `if (x > 5);` with a semicolon runs the block always.
- Switching on a `null` String throws NullPointerException (unless Java 21 `case null` is present).

**Top 3 interview questions**
1. **Can `switch` work on `String`? On `long`?** String yes (since Java 7); `long` no.
2. **What is fall-through?** With `:` labels, execution continues into the next case until a `break`; arrow labels never fall through.
3. **What is `yield`?** It returns a value from a block inside a switch expression.

📖 Full note: [Day 5](../day-05-if-else-and-switch.md) · Practice: [Day 5 practice](../day-05-practice-problems.md)

## Day 6: Loops (for, while, do-while, for-each, break, continue)
> **In one line:** `for` when the count is known, `while` when a condition decides, `do-while` when the body must run at least once, for-each to visit every element.
>
> **Picture:** laps around a track: you need a lap counter or a finish condition, or you run forever.

**Summary**
- `while` may run 0 times; `do-while` runs at least once and ends with `;`; for-each gives elements, not indexes.
- `break` leaves the loop, `continue` skips to the next round; labelled `break outer;` leaves nested loops.
- Arrays run `0..length-1`, so `i < length`; one loop is O(n), nested O(n²), halving O(log n).

**Must-know template**
```java
static int[] findPair(int[][] grid, int target) {                // nested loops with a labelled break
    int[] found = {-1, -1};                                      // "not found" by default
    outer:                                                       // a label for the outer loop
    for (int r = 0; r < grid.length; r++) {                      // rows: 0 .. length - 1
        for (int c = 0; c < grid[r].length; c++) {               // columns of this row (rows may differ)
            if (grid[r][c] < 0) continue;                        // skip negatives, go to the next column
            if (grid[r][c] == target) { found[0] = r; found[1] = c; break outer; } // leave BOTH loops
        }
    }
    return found;                                                // the first match in row-major order
}
```

**Top traps**
- Off-by-one: `i <= arr.length` throws `ArrayIndexOutOfBoundsException`.
- Changing the loop variable of a for-each doesn't change the array element.
- Removing from a list inside a for-each throws `ConcurrentModificationException` (use an iterator's `remove` or `removeIf`).

**Top 3 interview questions**
1. **`while` vs `do-while`?** `do-while` checks after the body, so it always runs at least once.
2. **How do you exit nested loops at once?** A labelled `break label;`, or move the loops into a method and `return`.
3. **Complexity of two nested loops over n?** O(n²); if the inner loop starts at `i`, still O(n²) (n(n+1)/2 steps).

📖 Full note: [Day 6](../day-06-loops.md) · Practice: [Day 6 practice](../day-06-practice-problems.md)

## Day 7: Methods (Functions)
> **In one line:** a method is a named, reusable block with parameters and a return type; Java always passes a copy of the value (for objects, a copy of the reference).
>
> **Picture:** a vending machine: you put specific coins in (parameters) and get one item back (the return value).

**Summary**
- `static` methods belong to the class; instance methods need an object. A static method can't use `this`.
- Pass-by-value always: reassigning a parameter never affects the caller, but mutating the object it points to does.
- Overloading = same name, different parameter lists (exact → widening → boxing → varargs); return type alone doesn't count.

**Must-know template**
```java
static void reassign(int[] arr) { arr = new int[] {99}; }        // changes only the local copy of the reference
static void mutate(int[] arr) { arr[0] = 99; }                   // changes the shared array the reference points to
static int sum(int... xs) { int s = 0; for (int x : xs) s += x; return s; } // varargs: an int[] inside, must be last
static long sum(long a, long b) { return a + b; }                // an overload: different parameter types
static int factorial(int n) { return n <= 1 ? 1 : n * factorial(n - 1); } // recursion: base case first
```

**Top traps**
- "Java passes objects by reference" is wrong: it passes references by value (a swap method can't swap the caller's variables).
- Overloads are chosen at compile time: `sum(1, 2)` calls `sum(long, long)`, not `sum(int...)`, because widening beats varargs.
- Deep recursion without a base case ends in `StackOverflowError`.

**Top 3 interview questions**
1. **Pass-by-value or by reference?** Always by value; for objects the value is the reference, so the object can be changed but the caller's variable can't be rebound.
2. **Can you overload by return type only?** No, the parameter lists must differ.
3. **Can a static method call an instance method?** Only through an object reference (`new Foo().bar()`), because there's no `this`.

📖 Full note: [Day 7](../day-07-methods.md) · Practice: [Day 7 practice](../day-07-practice-problems.md)

## Day 8: Arrays (Basics)
> **In one line:** an array is a fixed-size row of same-type slots with O(1) access by index; it's an object on the heap, and assignment copies the reference, not the contents.
>
> **Picture:** a row of numbered lockers bolted to the floor: you can open any locker instantly, but you can't add lockers.

**Summary**
- Index `0..length-1`; defaults are 0, `false`, `'\u0000'` or `null`; `arr.length` (field), `s.length()` (method), `list.size()`.
- `b = a` shares the array; `clone()` / `Arrays.copyOf` make (shallow) copies.
- `Arrays.toString / sort / binarySearch / fill / equals / copyOfRange / deepToString`; 2D arrays are arrays of arrays (rows may differ).

**Must-know template**
```java
static int[][] arrayBasics(int[] a) {                            // copying, sorting and 2D arrays
    int[] alias = a;                                             // same array: a change through alias shows in a
    int[] copy = Arrays.copyOf(a, a.length);                     // an independent copy (shallow for objects)
    Arrays.sort(copy);                                           // dual-pivot quicksort for primitives, O(n log n)
    int idx = Arrays.binarySearch(copy, 5);                      // only valid on sorted data; negative if absent
    int[][] grid = new int[3][];                                 // a jagged 2D array: rows created separately
    for (int r = 0; r < grid.length; r++) grid[r] = new int[r + 1]; // row r has r + 1 columns
    grid[2][0] = idx;                                            // store something so the result is used
    alias[0] = alias.length;                                     // writes into a as well
    return grid;                                                 // print with Arrays.deepToString(grid)
}
```

**Top traps**
- `System.out.println(arr)` prints `[I@1b6d3586`: use `Arrays.toString`.
- `a == b` and `a.equals(b)` compare references for arrays: use `Arrays.equals` (`deepEquals` for 2D).
- `Arrays.asList(intArray)` gives a `List<int[]>` of one element, not a list of numbers.

**Top 3 interview questions**
1. **Why is array access O(1)?** The address is computed directly: start + index × element size.
2. **Can an array's size change?** No; create a bigger one and copy (that's what `ArrayList` does inside).
3. **Is an array an object?** Yes: it lives on the heap, has `length`, and inherits from `Object`.

📖 Full note: [Day 8](../day-08-arrays-basics.md) · Practice: [Day 8 practice](../day-08-practice-problems.md)

## Day 9: Strings in Depth (immutability, String pool, StringBuilder)
> **In one line:** a `String` never changes (every "change" returns a new one), literals are shared in the String pool, and `StringBuilder` is the tool for building text in loops.
>
> **Picture:** a printed page: you can't edit it, only print a new page; StringBuilder is the whiteboard you can erase.

**Summary**
- Compare with `equals` (constant first for null safety: `"yes".equals(s)`), never `==`.
- Immutable because of the pool, security, thread safety, cached hash codes and class loading.
- `+=` in a loop is O(n²); use `StringBuilder` (not synchronized) or `StringBuffer` (synchronized). `split` takes a regex.

**Must-know template**
```java
static String strings(String s) {                                // the String facts you use daily
    String p = "abc", q = "abc", r = new String("abc");          // p and q share the pooled literal; r is a new object
    boolean same = p == q, diff = p == r, eq = p.equals(r);      // true, false, true
    s.toUpperCase();                                             // result thrown away: s is unchanged
    String up = s.toUpperCase();                                 // store the result
    String[] parts = "a.b.c".split("\\.");                       // escape the dot: split takes a regex
    int[] freq = new int[26];                                    // letter counts for lowercase a..z
    for (char c : "banana".toCharArray()) freq[c - 'a']++;       // index by offset from 'a'
    StringBuilder sb = new StringBuilder();                      // O(n) total instead of O(n^2) with +=
    for (String part : parts) sb.append(part).append('-');       // append in a loop
    sb.setLength(sb.length() - 1);                               // drop the last '-'
    return up + sb.reverse() + same + diff + eq + freq[0];       // "…c-b-a…" plus the flags
}
```

**Top traps**
- `s.trim();` alone does nothing: Strings are immutable, store the result.
- `"a.b".split(".")` returns an empty array (`.` matches everything); `split("|")` splits between every character.
- `substring(begin, end)` excludes `end`.

**Top 3 interview questions**
1. **Why is String immutable?** So literals can be shared safely in the pool, hash codes can be cached, Strings are thread-safe, and security-sensitive values (paths, class names) can't change after checks.
2. **How many objects does `new String("abc")` create?** Up to two: the pooled literal (if not already there) and the new heap object.
3. **String vs StringBuilder vs StringBuffer?** Immutable; mutable and fast; mutable and synchronized (rarely needed).

📖 Full note: [Day 9](../day-09-strings-in-depth.md) · Practice: [Day 9 practice](../day-09-practice-problems.md)

## Day 10: Classes and Objects
> **In one line:** a class is a blueprint, `new` builds an object on the heap, and a reference variable holds its address; constructors set it up, `this` means "the current object".
>
> **Picture:** a house plan (class) and the actual houses built from it (objects), each with its own address (reference).

**Summary**
- A default no-argument constructor exists only if you write no constructor; `this(...)` chains constructors and must be first.
- `static` members are shared by the class (no `this`); access levels: `private` < package < `protected` < `public`.
- Override `toString`, and `equals` together with `hashCode`; objects become garbage when unreachable.

**Must-know template**
```java
static final class Point {                                       // final: no subclass can break equals
    private final int x, y;                                      // private final fields: immutable
    private static int created = 0;                              // shared by all Points
    Point(int x, int y) { this.x = x; this.y = y; created++; }   // this.x = the field, x = the parameter
    Point() { this(0, 0); }                                      // constructor chaining, must be the first statement
    @Override public boolean equals(Object o) {                  // value equality
        if (this == o) return true;                              // same object
        if (!(o instanceof Point p)) return false;               // null or another type
        return x == p.x && y == p.y;                             // compare the fields
    }
    @Override public int hashCode() { return Objects.hash(x, y); } // equal objects must have equal hash codes
    @Override public String toString() { return "(" + x + ", " + y + ")"; } // readable printing
    static int created() { return created; }                     // a static accessor
}
```

**Top traps**
- Overriding `equals` without `hashCode` breaks `HashSet`/`HashMap` lookups.
- `equals(Point p)` overloads instead of overriding `equals(Object)`; `@Override` catches it.
- Writing a parameterised constructor removes the free default constructor (`new Point()` stops compiling).

**Top 3 interview questions**
1. **Class vs object?** A class is the type/blueprint; an object is one instance created with `new` and stored on the heap.
2. **Does a constructor return anything?** No return type (not even `void`); it initialises the new object `new` created.
3. **Why override `equals` and `hashCode` together?** Hash-based collections find the bucket by `hashCode` and then compare with `equals`; equal objects with different hash codes are never found.

📖 Full note: [Day 10](../day-10-classes-and-objects.md) · Practice: [Day 10 practice](../day-10-practice-problems.md)

## Day 11: The Four Pillars of OOP
> **In one line:** Abstraction, Polymorphism, Inheritance and Encapsulation ("A PIE"): hide data, expose behaviour, reuse through `extends`, and let one call do different things.
>
> **Picture:** a TV remote: you press "power" (abstraction) on any brand (polymorphism), the remote family shares buttons (inheritance), and the circuits are sealed inside (encapsulation).

**Summary**
- One parent class, many interfaces; overloading is compile-time, overriding is run-time (same signature, `@Override`; not for static, private or final methods).
- Fields and static methods use the reference's declared type; instance methods use the object's real type (dynamic dispatch).
- Abstract class: state, constructors, partial code. Interface: a contract with default/static/private methods. Prefer composition.

**Must-know template**
```java
interface Shape { double area(); default String describe() { return getClass().getSimpleName() + " " + area(); } } // contract + default method
static abstract class Base implements Shape {                    // shared state and code
    protected final String name;                                 // visible to subclasses
    Base(String name) { this.name = name; }                      // subclasses must call super(name)
}
static final class Circle extends Base {                         // IS-A Base, IS-A Shape
    private final double r;                                      // encapsulated
    Circle(double r) { super("circle"); this.r = r; }            // super(...) must be first
    @Override public double area() { return Math.PI * r * r; }   // run-time polymorphism
}
static final class Square extends Base {                         // another implementation
    private final double side;                                   // encapsulated
    Square(double side) { super("square"); this.side = side; }   // constructor chaining to the parent
    @Override public double area() { return side * side; }       // overrides the abstract method
}
static double total(List<? extends Shape> shapes) {              // works for any Shape: depends on the abstraction
    double t = 0; for (Shape s : shapes) t += s.area(); return t; // the right area() is chosen at run time
}
```

**Top traps**
- Static methods are hidden, not overridden: `Parent p = new Child(); p.staticM()` calls Parent's.
- Calling an overridable method from a constructor runs the subclass version before its fields are set.
- Two interfaces with the same default method: the class must override it (`A.super.m()` to pick one).

**Top 3 interview questions**
1. **Encapsulation vs abstraction?** Encapsulation hides data behind methods (private fields); abstraction hides complexity behind a simple interface (what, not how).
2. **Why no multiple inheritance of classes?** The diamond problem (ambiguous state and methods); interfaces allow multiple types, and conflicts in default methods must be resolved explicitly.
3. **Overloading vs overriding?** Same name with different parameters, chosen at compile time; same signature in a subclass, chosen at run time by the object's type.

📖 Full note: [Day 11](../day-11-oop-pillars.md) · Practice: [Day 11 practice](../day-11-practice-problems.md)

## Day 12: Big-O Notation (Time and Space Complexity)
> **In one line:** Big-O describes how work grows with input size, ignoring constants: 1 < log n < n < n log n < n² < 2ⁿ < n!.
>
> **Picture:** comparing vehicles by how their travel time grows with distance, not by the colour of the car.

**Summary**
- Drop constants and smaller terms; sequential steps add, nested steps multiply; different inputs get different letters (O(n + m)).
- Halving gives log n (about 30 steps for a billion); recursion costs calls × work per call, and space = maximum depth.
- Hidden costs: `list.contains` in a loop, String `+=`, `ArrayList.remove(0)`. Always state time and space.

**Must-know template**
```java
static int complexityExamples(int[] a, int target) {             // label each loop's cost
    int n = a.length, count = 0;                                 // O(1)
    for (int i = 0; i < n; i++) count += a[i];                   // O(n)
    for (int i = 0; i < n; i++)                                  // O(n^2) in total:
        for (int j = i + 1; j < n; j++) if (a[i] + a[j] == target) count++; // n(n-1)/2 pairs
    for (int k = n; k > 1; k /= 2) count++;                      // O(log n): halving
    Set<Integer> seen = new HashSet<>();                         // O(n) extra space
    for (int x : a) { if (seen.contains(target - x)) count++; seen.add(x); } // O(n) average with hashing
    return count;                                                // overall O(n^2) time, O(n) space
}
```

**Top traps**
- `for (i...) list.contains(x)` is O(n²) on an `ArrayList`.
- O(n + m) is not O(n) when m can be much bigger.
- Recursive Fibonacci is O(2ⁿ) time but only O(n) space (the depth).

**Top 3 interview questions**
1. **What is Big-O?** An upper bound on growth rate as n grows, ignoring constants and lower-order terms.
2. **Why is binary search O(log n)?** Each step halves the remaining range; after log₂ n halvings one element is left.
3. **Big-O vs Big-Θ vs Big-Ω?** Upper bound, tight bound, lower bound; interviews usually mean the tight worst case when they say Big-O.

📖 Full note: [Day 12](../day-12-big-o-notation.md) · Practice: [Day 12 practice](../day-12-practice-problems.md)

## Day 13: Array Problem Patterns (prefix sum, Kadane, in-place tricks, rotation)
> **In one line:** prefix sums answer range sums in O(1), Kadane finds the best subarray in O(n), a write pointer compacts in place, and three reversals rotate an array.
>
> **Picture:** a running total on a till receipt: any range total is just "total at the end minus total before the start".

**Summary**
- Prefix array of size n + 1: `sum(l..r) = p[r + 1] − p[l]`; use `long`.
- Kadane: `cur = max(a[i], cur + a[i]); best = max(best, cur)`, starting from `a[0]` (handles all-negative arrays).
- Rotate right by k: `k %= n`, reverse all, reverse the first k, reverse the rest. Small value ranges → counting arrays.

**Must-know template**
```java
static long[] prefix(int[] a) {                                  // p[i] = sum of a[0..i-1]
    long[] p = new long[a.length + 1];                           // one extra slot: p[0] = 0
    for (int i = 0; i < a.length; i++) p[i + 1] = p[i] + a[i];   // running total in long
    return p;                                                    // sum(l..r) = p[r + 1] - p[l]
}
static long kadane(int[] a) {                                    // maximum subarray sum, non-empty
    long cur = a[0], best = a[0];                                // start from the first element
    for (int i = 1; i < a.length; i++) {                         // extend or restart at i
        cur = Math.max(a[i], cur + a[i]);                        // best sum ending exactly at i
        best = Math.max(best, cur);                              // best seen anywhere
    }
    return best;                                                 // correct for all-negative arrays too
}
static void rotateRight(int[] a, int k) {                        // O(n) time, O(1) space
    int n = a.length; if (n == 0) return; k %= n;                // k can be bigger than n
    reverse(a, 0, n - 1); reverse(a, 0, k - 1); reverse(a, k, n - 1); // three reversals
}
static void reverse(int[] a, int i, int j) { while (i < j) { int t = a[i]; a[i++] = a[j]; a[j--] = t; } } // swap inwards
```

**Top traps**
- Kadane starting with `best = 0` returns 0 for an all-negative array.
- Prefix sums in `int` overflow for 10⁵ values of 10⁹.
- Forgetting `k %= n` (and `n == 0`) in rotation.

**Top 3 interview questions**
1. **When do you use a prefix sum?** Many range-sum queries on a static array, or "subarray sum equals K" (with a HashMap of prefix counts).
2. **Explain Kadane.** At each index the best subarray ending there either extends the previous one or starts fresh; keep the maximum. O(n), O(1).
3. **Subarray vs subsequence?** A subarray is contiguous; a subsequence keeps order but may skip elements.

📖 Full note: [Day 13](../day-13-array-problem-patterns.md) · Practice: [Day 13 practice](../day-13-practice-problems.md)

## Day 14: Two Pointers (opposite ends, same direction, two arrays)
> **In one line:** two indexes moving through the data in one pass turn many O(n²) pair searches into O(n), as long as the data is sorted or the task is symmetric.
>
> **Picture:** two people walking towards each other along a sorted shelf, each stepping in only when it helps.

**Summary**
- Opposite ends on sorted data: sum too small → `left++`, too big → `right--`, `while (left < right)`.
- Same direction: `fast` reads, `slow` writes; `a[0..slow-1]` is the kept part.
- 3Sum = sort + two pointers per element, skipping duplicates: O(n²). Container with most water: move the shorter wall.

**Must-know template**
```java
static int[] pairSum(int[] sorted, long target) {                // opposite ends on a sorted array
    int l = 0, r = sorted.length - 1;                            // both ends
    while (l < r) {                                              // stop when they meet
        long s = (long) sorted[l] + sorted[r];                   // long: no overflow
        if (s == target) return new int[] {l, r};                // found
        if (s < target) l++; else r--;                           // too small: bigger left; too big: smaller right
    }
    return new int[] {-1, -1};                                   // no pair
}
static int dedupSorted(int[] a) {                                // same direction: keep one copy of each value
    if (a.length == 0) return 0;                                 // nothing to keep
    int slow = 1;                                                // a[0..slow-1] is the answer so far
    for (int fast = 1; fast < a.length; fast++)                  // fast reads every element
        if (a[fast] != a[slow - 1]) a[slow++] = a[fast];         // a new value: write it
    return slow;                                                 // the new length
}
```

**Top traps**
- Using opposite-end pointers on unsorted data (sort first, or use a HashMap).
- Not skipping duplicates in 3Sum gives repeated triplets.
- `while (l <= r)` uses the same element twice in pair problems.

**Top 3 interview questions**
1. **Why must the array be sorted for pair sum?** Sorting makes the sum monotonic in each pointer, so moving a pointer safely discards all pairs it can't be part of.
2. **Two pointers vs hashing for Two Sum?** Two pointers: O(n log n) with sorting, O(1) space, loses original indexes; HashMap: O(n) time, O(n) space, keeps indexes.
3. **Why move the shorter wall in "container with most water"?** The area is limited by the shorter wall; moving the taller one can never increase it.

📖 Full note: [Day 14](../day-14-two-pointers.md) · Practice: [Day 14 practice](../day-14-practice-problems.md)

## Day 15: Sliding Window (fixed size, variable size, monotonic deque)
> **In one line:** keep a window `[left..right]` and a running summary; add on the right, remove on the left, so each element enters and leaves once: O(n).
>
> **Picture:** a train window: as the train moves, one new tree appears on one side and one disappears on the other.

**Summary**
- Fixed k: `sum += a[r]; sum -= a[r − k]`. Variable: grow every step, `while (invalid) shrink`, then measure.
- Longest → measure after shrinking; shortest → measure inside the shrink loop; exactly K = atMost(K) − atMost(K − 1).
- Window max/min → monotonic deque of indexes; negative numbers break "shrink while too big" (use prefix sums + HashMap).

**Must-know template**
```java
static int longestWithoutRepeat(String s) {                      // variable window, small alphabet
    int[] count = new int[128];                                  // ASCII counts inside the window
    int best = 0, left = 0;                                      // window = s[left..right]
    for (int right = 0; right < s.length(); right++) {           // grow by one each step
        count[s.charAt(right)]++;                                // add the new character
        while (count[s.charAt(right)] > 1) count[s.charAt(left++)]--; // shrink until valid again
        best = Math.max(best, right - left + 1);                 // longest: measure after shrinking
    }
    return best;                                                 // O(n): each index enters and leaves once
}
static int[] windowMax(int[] a, int k) {                         // monotonic deque of indexes
    int[] res = new int[Math.max(0, a.length - k + 1)];          // one maximum per full window
    Deque<Integer> dq = new ArrayDeque<>();                      // values decrease from front to back
    for (int i = 0; i < a.length; i++) {                         // each index once
        while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); // smaller values can never be a max again
        dq.addLast(i);                                           // the new index
        if (dq.peekFirst() <= i - k) dq.pollFirst();             // drop the index that left the window
        if (i >= k - 1) res[i - k + 1] = a[dq.peekFirst()];      // the front is the maximum
    }
    return res;                                                  // O(n) total
}
```

**Top traps**
- Measuring "longest" inside the shrink loop, or "shortest" outside it.
- Sliding window on arrays with negative numbers for "sum ≥ target" (the window isn't monotonic).
- Storing values instead of indexes in the deque (you can't tell when they leave).

**Top 3 interview questions**
1. **Why is the variable window O(n) with a while inside a for?** `left` only moves forward, so the inner loop runs at most n times in total.
2. **When does the sliding window not work?** When extending the window doesn't move the condition in one direction (e.g. sums with negatives); use prefix sums + HashMap.
3. **Subarrays with exactly K distinct values?** atMost(K) − atMost(K − 1), each counted with a window adding `right − left + 1`.

📖 Full note: [Day 15](../day-15-sliding-window.md) · Practice: [Day 15 practice](../day-15-practice-problems.md)

## Day 16: Hashing (HashMap, HashSet, and how they work inside)
> **In one line:** a HashMap turns a key into a bucket index with `hashCode`, finds the entry with `equals`, and gives O(1) average lookups; HashSet is a HashMap with dummy values.
>
> **Picture:** a cloakroom: your ticket number (hash) sends the attendant to one hook, and the name tag (equals) confirms it's your coat.

**Summary**
- key → `hashCode()` → spread (`h ^ h >>> 16`) → bucket `(n − 1) & hash` → chain → `equals`. Default 16 buckets, load factor 0.75, doubles when size > 12.
- Chains longer than 8 become red-black trees (if capacity ≥ 64): worst case O(log n) since Java 8.
- Equal objects must have equal hash codes; keys should be immutable. Patterns: frequency count, seen-before, prefix sum + map, group by key.

**Must-know template**
```java
static int[] twoSum(int[] a, int target) {                       // seen-before pattern
    Map<Integer, Integer> seen = new HashMap<>();                // value -> index
    for (int i = 0; i < a.length; i++) {                         // one pass
        Integer j = seen.get(target - a[i]);                     // did we see the complement?
        if (j != null) return new int[] {j, i};                  // yes: earlier index first
        seen.put(a[i], i);                                       // remember this value
    }
    return new int[] {-1, -1};                                   // no pair
}
static int subarraysWithSum(int[] a, int k) {                    // prefix sum + map (works with negatives)
    Map<Long, Integer> count = new HashMap<>(); count.put(0L, 1); // the empty prefix
    long sum = 0; int res = 0;                                   // running prefix sum
    for (int x : a) {                                            // each element
        sum += x;                                                // prefix up to here
        res += count.getOrDefault(sum - k, 0);                   // earlier prefixes that leave exactly k
        count.merge(sum, 1, Integer::sum);                       // count this prefix
    }
    return res;                                                  // number of subarrays summing to k
}
```

**Top traps**
- Mutating a key after insertion: its bucket no longer matches, so `get` fails.
- `map.get(k) == 0` with `Integer` values can throw NPE when the key is absent (unboxing null).
- Iteration order of `HashMap` is not insertion order (use `LinkedHashMap`).

**Top 3 interview questions**
1. **How does HashMap work internally?** An array of buckets; the spread hash picks a bucket; collisions chain in a linked list (tree when long); `equals` finds the exact key; the table doubles at 75% load.
2. **Why is the capacity a power of two?** So `(n − 1) & hash` replaces a slow modulo, and resizing splits each bucket into two predictable ones.
3. **What changed in Java 8?** Long chains turn into red-black trees (worst case O(log n) instead of O(n)), and the hash spreading was simplified.

📖 Full note: [Day 16](../day-16-hashing-hashmap-hashset.md) · Practice: [Day 16 practice](../day-16-practice-problems.md)

## Day 17: Stacks and Queues (Stack, Queue, Deque, ArrayDeque)
> **In one line:** a stack is last-in-first-out, a queue first-in-first-out, and `ArrayDeque` does both in O(1) at either end.
>
> **Picture:** a stack of plates (take from the top) and a ticket line (serve the front).

**Summary**
- Use `Deque<T> d = new ArrayDeque<>()`: stack `push/pop/peek`, queue `offer/poll/peek`; `poll/peek` return `null` when empty, `pop/remove` throw.
- `ArrayDeque` is a circular array, grows when full, rejects `null`, isn't thread-safe; legacy `Stack` extends synchronized `Vector`.
- Patterns: brackets, monotonic stack, min stack, queue from two stacks, BFS. `PriorityQueue` is a heap, not FIFO.

**Must-know template**
```java
static boolean balanced(String s) {                              // bracket matching with a stack
    Deque<Character> st = new ArrayDeque<>();                    // never java.util.Stack
    for (char c : s.toCharArray()) {                             // scan left to right
        if (c == '(' || c == '[' || c == '{') st.push(c);        // remember openers
        else if (c == ')' || c == ']' || c == '}') {             // a closer must match the latest opener
            if (st.isEmpty()) return false;                      // nothing to close
            char o = st.pop();                                   // the most recent opener
            if ((c == ')' && o != '(') || (c == ']' && o != '[') || (c == '}' && o != '{')) return false; // wrong type
        }
    }
    return st.isEmpty();                                         // leftovers mean unclosed brackets
}
static final class MyQueue {                                     // a queue from two stacks, amortized O(1)
    private final Deque<Integer> in = new ArrayDeque<>(), out = new ArrayDeque<>(); // input and output stacks
    void offer(int x) { in.push(x); }                            // always push onto "in"
    int poll() { if (out.isEmpty()) while (!in.isEmpty()) out.push(in.pop()); return out.pop(); } // refill only when empty
}
```

**Top traps**
- `ArrayDeque.push` adds at the front, `offer` at the back: mixing them changes the order.
- Iterating a `Deque` used as a stack goes top to bottom, but iterating `java.util.Stack` goes bottom to top.
- `pop()` on an empty deque throws `NoSuchElementException`; `poll()` returns `null`.

**Top 3 interview questions**
1. **Why not `java.util.Stack`?** It extends `Vector` (synchronized, slower) and exposes index methods that break LIFO; `ArrayDeque` is the recommended replacement.
2. **How does ArrayDeque get O(1) at both ends?** A circular array with head and tail indexes that wrap around; it doubles when full.
3. **Queue from two stacks: complexity?** Each element moves from `in` to `out` once, so `poll` is amortized O(1) (worst case O(n) for one call).

📖 Full note: [Day 17](../day-17-stacks-and-queues.md) · Practice: [Day 17 practice](../day-17-practice-problems.md)

## Day 18: Recursion (base case, call stack, recursion trees, StackOverflowError)
> **In one line:** a recursive method solves a problem by calling itself on a smaller input until it reaches a base case; every call is a stack frame, so depth costs memory.
>
> **Picture:** Russian dolls: open one, find a smaller one inside, until the tiny solid doll (the base case).

**Summary**
- Base case + smaller recursive case; trust that the smaller call works. Space = O(max depth).
- Work = number of calls × work per call: two calls on n − 1 → O(2ⁿ); memoise repeated sub-problems.
- Default stack ≈ 1 MB → roughly 10⁴ frames; `StackOverflowError` is an `Error`; Java has no tail-call optimisation.

**Must-know template**
```java
static long fibMemo(int n, long[] memo) {                        // memoised recursion: O(n) instead of O(2^n)
    if (n <= 1) return n;                                        // base cases: fib(0) = 0, fib(1) = 1
    if (memo[n] != 0) return memo[n];                            // already computed
    return memo[n] = fibMemo(n - 1, memo) + fibMemo(n - 2, memo); // compute once, store
}
static double power(double x, long n) {                          // halving: O(log n) depth; long so -Integer.MIN_VALUE fits
    if (n == 0) return 1;                                        // base case
    if (n < 0) return 1 / power(x, -n);                          // negative exponent: invert
    double half = power(x, n / 2);                               // ONE recursive call, reused
    return n % 2 == 0 ? half * half : half * half * x;           // combine
}
static boolean isPalindrome(String s, int i, int j) {            // pass indexes, not substrings
    return i >= j || (s.charAt(i) == s.charAt(j) && isPalindrome(s, i + 1, j - 1)); // base case: crossed or met
}
```

**Top traps**
- Missing or unreachable base case → `StackOverflowError`.
- Calling `power(x, n / 2)` twice makes halving O(n) again.
- Building substrings in each call adds O(n) per call; pass indexes.

**Top 3 interview questions**
1. **What are the two parts of a recursive function?** A base case that stops, and a recursive case that moves towards it.
2. **What causes StackOverflowError and how do you fix it?** Too-deep recursion (or no base case); fix with a base case, iteration, an explicit stack, or less depth (halving).
3. **Complexity of naive Fibonacci?** O(2ⁿ) time (more precisely about 1.6ⁿ), O(n) space; memoisation or a loop gives O(n) time, and a loop O(1) space.

📖 Full note: [Day 18](../day-18-recursion.md) · Practice: [Day 18 practice](../day-18-practice-problems.md)

## Day 19: Sorting (bubble, selection, insertion, merge, quick, counting, and what Java really uses)
> **In one line:** simple sorts are O(n²); merge sort is always O(n log n) and stable; quicksort is O(n log n) on average; Java uses dual-pivot quicksort for primitives and TimSort for objects.
>
> **Picture:** sorting a deck of cards: insertion sort is how you sort a hand; merge sort is two friends sorting halves and merging.

**Summary**
- Insertion sort is great for small or nearly sorted data (stable); selection makes the fewest swaps (unstable).
- Merge sort: O(n log n) always, stable, O(n) extra. Quicksort: O(n²) worst case, avoided by random pivots; not stable.
- Comparison sorts can't beat O(n log n); counting/radix sort can for small keys. Comparators: `Integer.compare`, never subtraction.

**Must-know template**
```java
static void mergeSort(int[] a, int[] tmp, int lo, int hi) {      // sorts a[lo..hi), stable, O(n log n)
    if (hi - lo < 2) return;                                     // 0 or 1 element: already sorted
    int mid = (lo + hi) >>> 1;                                   // split point
    mergeSort(a, tmp, lo, mid); mergeSort(a, tmp, mid, hi);      // sort both halves
    int i = lo, j = mid, k = lo;                                 // merge pointers
    while (i < mid && j < hi) tmp[k++] = a[i] <= a[j] ? a[i++] : a[j++]; // <= keeps equal elements in order (stable)
    while (i < mid) tmp[k++] = a[i++];                           // leftovers of the left half
    while (j < hi) tmp[k++] = a[j++];                            // leftovers of the right half
    System.arraycopy(tmp, lo, a, lo, hi - lo);                   // copy back
}
record Person(String name, int age) { }                          // for comparator examples
static void sortPeople(List<Person> people) {                    // TimSort: stable for objects
    people.sort(Comparator.comparingInt(Person::age).thenComparing(Person::name)); // by age, then name
}
```

**Top traps**
- `(a, b) -> a - b` overflows for large or negative values: use `Integer.compare`.
- `Arrays.sort(int[])` isn't stable (irrelevant for primitives) but `Arrays.sort(Object[])` is.
- Quicksort with the first element as pivot on sorted input is O(n²).

**Top 3 interview questions**
1. **Which sort does Java use?** Dual-pivot quicksort for primitive arrays; TimSort (merge + insertion, adaptive, stable) for objects and `List.sort`.
2. **What is a stable sort?** Equal elements keep their original relative order; it matters when you sort by one key after another.
3. **Merge sort vs quicksort?** Merge: guaranteed O(n log n), stable, O(n) memory. Quick: faster in practice, in place, O(n²) worst case, not stable.

📖 Full note: [Day 19](../day-19-sorting.md) · Practice: [Day 19 practice](../day-19-practice-problems.md)

## Day 20: Binary Search (on arrays, bounds, and "on the answer")
> **In one line:** halve a sorted (or monotonic) search space each step for O(log n); lower and upper bounds are the safest forms, and "binary search on the answer" finds the first value that works.
>
> **Picture:** guessing a number between 1 and 100 with "higher/lower" hints: never more than 7 guesses.

**Summary**
- `mid = lo + (hi − lo) / 2` or `(lo + hi) >>> 1` avoids overflow. Exact match: `while (lo <= hi)`, `mid ± 1`.
- Lower bound (first ≥ x) and upper bound (first > x): `[lo, hi)`, `while (lo < hi)`, `hi = mid` / `lo = mid + 1`; count of x = upper − lower.
- On the answer: a monotonic `ok(t)`; find the smallest t with `ok(t)` true. `Arrays.binarySearch` returns `−(insertion point) − 1` when missing.

**Must-know template**
```java
static int lowerBound(int[] a, int x) {                          // first index with a[i] >= x (a.length if none)
    int lo = 0, hi = a.length;                                   // half-open range [lo, hi)
    while (lo < hi) {                                            // until the range is empty
        int mid = (lo + hi) >>> 1;                               // no overflow
        if (a[mid] < x) lo = mid + 1; else hi = mid;             // keep the half that can contain the answer
    }
    return lo;                                                   // upper bound: same with a[mid] <= x
}
static int minCapacity(int[] weights, int days) {                // binary search on the answer (ship within d days)
    int lo = 0, hi = 0;                                          // answer range
    for (int w : weights) { lo = Math.max(lo, w); hi += w; }     // at least the heaviest, at most the total
    while (lo < hi) {                                            // smallest capacity that works
        int mid = lo + (hi - lo) / 2;                            // candidate
        int need = 1, load = 0;                                  // greedy check: how many days at this capacity?
        for (int w : weights) { if (load + w > mid) { need++; load = 0; } load += w; } // start a new day when full
        if (need <= days) hi = mid; else lo = mid + 1;           // works: try smaller; fails: go bigger
    }
    return lo;                                                   // the first capacity that works
}
```

**Top traps**
- `(lo + hi) / 2` overflows for indexes near 2³¹.
- Mixing `[lo, hi]` and `[lo, hi)` styles causes infinite loops or skipped elements.
- `Arrays.binarySearch` on unsorted data, or expecting the first of several duplicates.

**Top 3 interview questions**
1. **What does binary search need?** Sorted or monotonic data with O(1) random access.
2. **How do you find the first and last occurrence of x?** Lower bound gives the first; upper bound − 1 gives the last (check that `a[first] == x`).
3. **What is binary search on the answer?** Search over possible answers when you can test "does t work?" and the answer is monotonic (if t works, every bigger t works).

📖 Full note: [Day 20](../day-20-binary-search.md) · Practice: [Day 20 practice](../day-20-practice-problems.md)

## Day 21: Linked Lists (singly, doubly, the classic tricks, and java.util.LinkedList inside)
> **In one line:** nodes linked by `next` (and `prev`) give O(1) insertion and removal at a known node but O(n) indexing; reversal, slow/fast pointers and dummy nodes solve most interview questions.
>
> **Picture:** a treasure hunt: each clue tells you where the next one is, so you can't jump straight to clue 50.

**Summary**
- Always save `next` before changing links; return the new head or use a dummy node in front.
- Reverse with `prev`, `cur`, `next` in O(1) space; slow/fast pointers find the middle and detect cycles (Floyd).
- `java.util.LinkedList` is doubly linked; `get(i)` walks from the nearer end. Default to `ArrayList` or `ArrayDeque`.

**Must-know template**
```java
static final class ListNode { int val; ListNode next; ListNode(int v, ListNode n) { val = v; next = n; } } // a node
static ListNode reverse(ListNode head) {                         // iterative reversal, O(n) time, O(1) space
    ListNode prev = null, cur = head;                            // prev = already reversed part
    while (cur != null) {                                        // one node at a time
        ListNode next = cur.next;                                // save before breaking the link
        cur.next = prev;                                         // point backwards
        prev = cur; cur = next;                                  // advance both
    }
    return prev;                                                 // the new head
}
static boolean hasCycle(ListNode head) {                         // Floyd's tortoise and hare
    ListNode slow = head, fast = head;                           // both start at the head
    while (fast != null && fast.next != null) {                  // fast can move two steps
        slow = slow.next; fast = fast.next.next;                 // 1 step and 2 steps
        if (slow == fast) return true;                           // they meet only inside a cycle
    }
    return false;                                                // fast reached the end
}
static ListNode mergeSorted(ListNode a, ListNode b) {            // dummy node avoids head special cases
    ListNode dummy = new ListNode(0, null), tail = dummy;        // tail = last node of the result
    while (a != null && b != null) {                             // take the smaller head
        if (a.val <= b.val) { tail.next = a; a = a.next; } else { tail.next = b; b = b.next; } // <= keeps it stable
        tail = tail.next;                                        // advance
    }
    tail.next = a != null ? a : b;                               // attach the leftover in one step
    return dummy.next;                                           // skip the dummy
}
```

**Top traps**
- Losing the rest of the list by overwriting `cur.next` before saving it.
- `fast.next.next` without checking `fast.next != null` → NPE.
- `list.get(i)` in a loop over a `LinkedList` is O(n²).

**Top 3 interview questions**
1. **Array vs linked list?** Array: O(1) index, cache-friendly, costly middle inserts. Linked list: O(1) insert/remove at a held node, O(n) index, extra memory per node.
2. **How do you detect a cycle?** Slow and fast pointers: they meet iff there's a cycle; to find its start, restart one at the head and move both one step.
3. **What is a dummy node?** A fake node before the head so inserting or deleting at the head needs no special case; return `dummy.next`.

📖 Full note: [Day 21](../day-21-linked-lists.md) · Practice: [Day 21 practice](../day-21-practice-problems.md)

## Day 22: Binary Trees (nodes, traversals, BFS, height, size, diameter)
> **In one line:** a binary tree is nodes with at most two children; preorder, inorder and postorder visit node-left-right in different orders, and BFS goes level by level with a queue.
>
> **Picture:** a family tree printed on a wall: you can read it top-down (preorder), left-to-right (inorder), or bottom-up (postorder).

**Summary**
- Pre N-L-R, in L-N-R, post L-R-N; recursive traversal is O(n) time and O(h) stack.
- BFS: an `ArrayDeque` queue and a `size` snapshot per level; never offer `null`.
- Height = 1 + max(left, right); diameter = max over nodes of left + right heights, computed while returning heights.

**Must-know template**
```java
static final class TreeNode { int val; TreeNode left, right; TreeNode(int v, TreeNode l, TreeNode r) { val = v; left = l; right = r; } } // a node
static int height(TreeNode n) { return n == null ? 0 : 1 + Math.max(height(n.left), height(n.right)); } // nodes on the longest path
static List<List<Integer>> levels(TreeNode root) {               // BFS level by level
    List<List<Integer>> res = new ArrayList<>();                 // one list per level
    if (root == null) return res;                                // empty tree
    Deque<TreeNode> q = new ArrayDeque<>(); q.offer(root);       // queue of nodes to visit
    while (!q.isEmpty()) {                                       // one level per iteration
        int size = q.size(); List<Integer> level = new ArrayList<>(); // snapshot of this level's size
        for (int i = 0; i < size; i++) {                         // exactly this level's nodes
            TreeNode n = q.poll(); level.add(n.val);             // visit
            if (n.left != null) q.offer(n.left);                 // never offer null to ArrayDeque
            if (n.right != null) q.offer(n.right);               // next level
        }
        res.add(level);                                          // finished level
    }
    return res;                                                  // O(n) time, O(width) memory
}
static int[] best = new int[1];                                  // diameter accumulator (edges)
static int depth(TreeNode n) {                                   // returns height, updates the diameter on the way up
    if (n == null) return 0;                                     // empty subtree
    int l = depth(n.left), r = depth(n.right);                   // heights of both sides
    best[0] = Math.max(best[0], l + r);                          // longest path through n
    return 1 + Math.max(l, r);                                   // height of n
}
```

**Top traps**
- Computing the diameter by calling `height` inside every node: O(n²).
- `ArrayDeque.offer(null)` throws NPE; check children first.
- Recursion on a skewed tree of 10⁵ nodes can overflow the stack.

**Top 3 interview questions**
1. **Pre-, in- and postorder: one use each?** Preorder copies or serialises a tree; inorder gives sorted order in a BST; postorder deletes or computes sizes bottom-up.
2. **Time and space of a recursive traversal?** O(n) time, O(h) space (h = n for a skewed tree, log n balanced).
3. **How do you print a tree level by level?** BFS with a queue, reading `size()` at the start of each level.

📖 Full note: [Day 22](../day-22-trees-basics.md) · Practice: [Day 22 practice](../day-22-practice-problems.md)

## Day 23: Binary Search Trees and TreeMap / TreeSet
> **In one line:** in a BST every left subtree is smaller and every right subtree bigger, so search, insert and delete take O(height); `TreeMap`/`TreeSet` are self-balancing red-black trees with O(log n) operations and floor/ceiling queries.
>
> **Picture:** a "higher or lower" game built into the structure: each node tells you which way to go.

**Summary**
- Inorder of a BST is sorted; a plain BST fed sorted input becomes a linked list (O(n) per operation).
- Delete: leaf → remove; one child → replace by the child; two children → copy the successor, delete the successor.
- Validate with a `(lo, hi)` window in `long`; `TreeMap` uses `compareTo` (never `equals`/`hashCode`), allows no null keys, and `floorKey`/`ceilingKey` return `null` when absent.

**Must-know template**
```java
static final class Node { int val; Node left, right; Node(int v) { val = v; } } // a BST node
static Node insert(Node root, int v) {                           // returns the (possibly new) subtree root
    if (root == null) return new Node(v);                        // empty spot found
    if (v < root.val) root.left = insert(root.left, v);          // re-link the left child
    else if (v > root.val) root.right = insert(root.right, v);   // re-link the right child
    return root;                                                 // duplicates ignored
}
static boolean isBst(Node n, long lo, long hi) {                 // call with Long.MIN_VALUE, Long.MAX_VALUE
    if (n == null) return true;                                  // empty is valid
    if (n.val <= lo || n.val >= hi) return false;                // outside the allowed window
    return isBst(n.left, lo, n.val) && isBst(n.right, n.val, hi); // tighten the window on each side
}
static String treeMapDemo() {                                    // the TreeMap API you need
    TreeMap<Integer, String> m = new TreeMap<>(Map.of(10, "a", 20, "b", 30, "c")); // sorted by key
    Integer f = m.floorKey(25), c = m.ceilingKey(25), none = m.floorKey(5); // 20, 30, null
    return f + " " + c + " " + none + " " + m.headMap(20) + " " + m.firstKey(); // "20 30 null {10=a} 10"
}
```

**Top traps**
- Validating by comparing a node only with its children (a deeper node can break the rule).
- `int` bounds fail when values equal `Integer.MIN_VALUE`/`MAX_VALUE`; use `long`.
- `int x = map.floorKey(k);` throws NPE when there is no floor.

**Top 3 interview questions**
1. **Why is the inorder traversal of a BST sorted?** Inorder visits the left subtree (all smaller), the node, then the right subtree (all bigger), recursively.
2. **Three cases of deletion?** No child: remove. One child: splice it up. Two children: replace the value with the inorder successor's (or predecessor's) and delete that node.
3. **TreeMap vs HashMap?** TreeMap: sorted, O(log n), navigation methods, needs `Comparable` or a `Comparator`. HashMap: unordered, O(1) average, needs `hashCode`/`equals`.

📖 Full note: [Day 23](../day-23-binary-search-tree.md) · Practice: [Day 23 practice](../day-23-practice-problems.md)

## Day 24: Heaps and PriorityQueue (array heap, top-K, merge K, running median)
> **In one line:** a binary heap is a complete tree stored in an array where each parent is smaller than its children (min-heap); `PriorityQueue` gives O(log n) add/poll and O(1) peek.
>
> **Picture:** a company org chart where every boss is "more urgent" than their reports, so the most urgent person is always at the top.

**Summary**
- Children of `i` are `2i + 1` and `2i + 2`, parent `(i − 1) / 2`; add = append + sift up, poll = last to root + sift down.
- Heapify is O(n); `new PriorityQueue<>(collection)` uses it. `PriorityQueue` is not sorted when printed; `remove(Object)`/`contains` are O(n).
- Top-K largest → min-heap of size k (O(n log k)); merge K sorted → heap of heads; running median → max-heap low + min-heap high.

**Must-know template**
```java
static List<Integer> topK(int[] a, int k) {                      // k largest, O(n log k)
    PriorityQueue<Integer> pq = new PriorityQueue<>();           // MIN-heap holding the k best so far
    for (int x : a) { pq.offer(x); if (pq.size() > k) pq.poll(); } // evict the smallest
    List<Integer> res = new ArrayList<>(pq); Collections.sort(res, Collections.reverseOrder()); // largest first
    return res;                                                  // the heap itself is not sorted
}
static final class MedianFinder {                                // running median with two heaps
    private final PriorityQueue<Integer> low = new PriorityQueue<>(Collections.reverseOrder()); // max-heap: smaller half
    private final PriorityQueue<Integer> high = new PriorityQueue<>(); // min-heap: larger half
    void add(int x) {                                            // O(log n)
        low.offer(x); high.offer(low.poll());                    // pass the largest of low to high
        if (high.size() > low.size()) low.offer(high.poll());    // keep low the same size or one bigger
    }
    double median() { return low.size() > high.size() ? low.peek() : (low.peek() + (long) high.peek()) / 2.0; } // O(1)
}
```

**Top traps**
- Max-heap with `(a, b) -> b - a` overflows; use `Collections.reverseOrder()` or `Integer.compare(b, a)`.
- Printing or iterating a `PriorityQueue` doesn't give sorted order; only repeated `poll()` does.
- Changing an element's priority while it is inside the heap corrupts the order (remove, change, re-add).

**Top 3 interview questions**
1. **Why store a heap in an array?** A complete tree has no gaps, so index arithmetic replaces pointers: compact and cache-friendly.
2. **Why is building a heap O(n)?** Sifting down from the last parent: most nodes are near the bottom and move only a little; the sum is about 2n.
3. **How do you find the k largest elements?** A min-heap of size k: O(n log k) time, O(k) space (or quickselect, O(n) average).

📖 Full note: [Day 24](../day-24-heaps-priority-queue.md) · Practice: [Day 24 practice](../day-24-practice-problems.md)

## Day 25: Graphs (representations, BFS, DFS, components, grid BFS, cycle detection)
> **In one line:** store a graph as adjacency lists; BFS (queue, visited on enqueue) gives shortest paths in unweighted graphs, and DFS explores deep for components and cycles; both are O(V + E).
>
> **Picture:** a city map: BFS spreads like ripples from a stone in a pond; DFS follows one street to the end before backtracking.

**Summary**
- Adjacency list O(V + E) memory; a matrix only for small dense graphs. Undirected edges go both ways.
- BFS: mark visited when enqueuing; `dist[]` and `parent[]` rebuild paths. Grids: direction arrays and bounds checks; multi-source BFS for "nearest of many".
- Cycle: undirected → a visited neighbour that isn't the parent; directed → an edge to a vertex still on the current path (grey).

**Must-know template**
```java
static int[] bfs(List<List<Integer>> adj, int src) {             // shortest edge counts from src
    int[] dist = new int[adj.size()]; Arrays.fill(dist, -1);     // -1 = unreached
    Deque<Integer> q = new ArrayDeque<>(); q.offer(src); dist[src] = 0; // mark on enqueue
    while (!q.isEmpty()) {                                       // FIFO order = distance order
        int u = q.poll();                                        // closest unprocessed vertex
        for (int v : adj.get(u)) if (dist[v] == -1) { dist[v] = dist[u] + 1; q.offer(v); } // first visit is the shortest
    }
    return dist;                                                 // O(V + E)
}
static int countIslands(char[][] g) {                            // grid components with an explicit stack (no recursion depth issue)
    int rows = g.length, cols = rows == 0 ? 0 : g[0].length, islands = 0; // sizes
    int[] dr = {1, -1, 0, 0}, dc = {0, 0, 1, -1};                // 4 directions
    for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) { // every cell
        if (g[r][c] != '1') continue;                            // water or already visited
        islands++; Deque<int[]> st = new ArrayDeque<>(); st.push(new int[] {r, c}); g[r][c] = '0'; // a fresh start = a new component
        while (!st.isEmpty()) {                                  // flood fill
            int[] p = st.pop();                                  // current cell
            for (int d = 0; d < 4; d++) {                        // neighbours
                int nr = p[0] + dr[d], nc = p[1] + dc[d];        // neighbour coordinates
                if (nr >= 0 && nr < rows && nc >= 0 && nc < cols && g[nr][nc] == '1') { g[nr][nc] = '0'; st.push(new int[] {nr, nc}); } // bounds first
            }
        }
    }
    return islands;                                              // number of components
}
```

**Top traps**
- Marking visited when dequeuing instead of enqueuing: vertices enter the queue many times.
- Adding an undirected edge in one direction only; 1-based input into 0-based arrays.
- Using "visited" alone to detect cycles in a directed graph (needs the on-path/grey state).

**Top 3 interview questions**
1. **Adjacency list vs matrix?** List: O(V + E) memory, fast neighbour iteration, good for sparse graphs. Matrix: O(V²) memory, O(1) edge check, for small dense graphs.
2. **Why does BFS give shortest paths in unweighted graphs?** It visits vertices in increasing order of distance; the first time a vertex is reached is via a shortest path.
3. **How do you count connected components?** Loop over all vertices; each unvisited one starts a BFS/DFS (or use union-find); the number of starts is the answer.

📖 Full note: [Day 25](../day-25-graphs-basics.md) · Practice: [Day 25 practice](../day-25-practice-problems.md)

## Day 26: Topological Sort (Kahn's algorithm, DFS order, cycles, DAG DP)
> **In one line:** order the vertices of a directed acyclic graph so every edge points forward; Kahn's algorithm repeatedly removes vertices with in-degree 0 and detects cycles when it gets stuck.
>
> **Picture:** getting dressed: socks before shoes, shirt before tie; any order that respects the arrows works.

**Summary**
- Edge a → b means "a before b"; an order exists only for a DAG. Kahn: queue all in-degree-0 vertices, pop, output, decrement neighbours.
- Output shorter than V → there's a cycle. DFS version: reverse of the finish order; a grey (on-path) vertex means a cycle.
- Smallest lexicographic order: a `PriorityQueue` instead of the queue. DAG DP in topological order gives earliest start times and path counts.

**Must-know template**
```java
static List<Integer> topoOrder(int n, int[][] edges) {           // Kahn's algorithm; empty list if there's a cycle
    List<List<Integer>> adj = new ArrayList<>(); int[] indeg = new int[n]; // graph and in-degrees
    for (int i = 0; i < n; i++) adj.add(new ArrayList<>());      // empty lists
    for (int[] e : edges) { adj.get(e[0]).add(e[1]); indeg[e[1]]++; } // e[0] must come before e[1]
    Deque<Integer> q = new ArrayDeque<>();                       // vertices ready to go
    for (int i = 0; i < n; i++) if (indeg[i] == 0) q.offer(i);   // no prerequisites
    List<Integer> order = new ArrayList<>();                     // the result
    while (!q.isEmpty()) {                                       // take any ready vertex
        int u = q.poll(); order.add(u);                          // output it
        for (int v : adj.get(u)) if (--indeg[v] == 0) q.offer(v); // its dependants lose one prerequisite
    }
    return order.size() == n ? order : List.of();                // stuck early = cycle
}
```

**Top traps**
- Reversing the edge direction ("a depends on b" means b → a).
- Forgetting the cycle check (`order.size() < n`).
- Using plain DFS "visited" without the grey/black states for cycle detection.

**Top 3 interview questions**
1. **When does a topological order exist?** Exactly when the directed graph has no cycle (a DAG).
2. **How does Kahn's algorithm detect a cycle?** Vertices on a cycle never reach in-degree 0, so fewer than V vertices are output.
3. **Complexity?** O(V + E) time and space (O((V + E) log V) with a priority queue for the smallest order).

📖 Full note: [Day 26](../day-26-topological-sort.md) · Practice: [Day 26 practice](../day-26-practice-problems.md)

## Day 27: Shortest Paths with Weights (Dijkstra, 0-1 BFS, Bellman–Ford, DAG)
> **In one line:** Dijkstra (a priority queue, non-negative weights) is the default; 0-1 BFS for weights 0/1, Bellman–Ford for negative edges and cycle detection, and DAG relaxation in topological order.
>
> **Picture:** water flowing through pipes of different lengths: it reaches the nearest junctions first, and each junction's arrival time is final once reached.

**Summary**
- Dijkstra: `dist[src] = 0`, PQ of (dist, vertex); skip stale entries (`d > dist[u]`); relax `dist[u] + w < dist[v]`. O((V + E) log V).
- Negative edges break Dijkstra; Bellman–Ford relaxes all edges V − 1 times (O(VE)), and a V-th improvement means a negative cycle.
- Use `long` distances and an "infinity" that can't overflow when added to.

**Must-know template**
```java
static long[] dijkstra(List<List<int[]>> adj, int src) {         // adj.get(u) = list of {v, w}, w >= 0
    long[] dist = new long[adj.size()]; Arrays.fill(dist, Long.MAX_VALUE); // unreached
    PriorityQueue<long[]> pq = new PriorityQueue<>(Comparator.comparingLong(x -> x[0])); // {distance, vertex}
    dist[src] = 0; pq.offer(new long[] {0, src});                // start
    while (!pq.isEmpty()) {                                      // closest vertex first
        long[] top = pq.poll(); int u = (int) top[1];            // current best candidate
        if (top[0] > dist[u]) continue;                          // stale entry: a shorter path was found already
        for (int[] e : adj.get(u)) {                             // relax every outgoing edge
            long nd = dist[u] + e[1];                            // dist[u] is finite here, so no overflow
            if (nd < dist[e[0]]) { dist[e[0]] = nd; pq.offer(new long[] {nd, e[0]}); } // better path found
        }
    }
    return dist;                                                 // Long.MAX_VALUE = unreachable
}
```

**Top traps**
- Dijkstra with negative edge weights gives wrong answers silently.
- Not skipping stale queue entries (correct but slow, O(E log E) blow-ups on dense updates).
- `int` distances overflow; `Integer.MAX_VALUE + w` wraps negative.

**Top 3 interview questions**
1. **Why doesn't Dijkstra work with negative edges?** It finalises the closest vertex assuming no later path can be shorter; a negative edge can make a later path shorter.
2. **Dijkstra's complexity with a binary heap?** O((V + E) log V).
3. **How do you detect a negative cycle?** Bellman–Ford: if any edge still relaxes after V − 1 rounds, a negative cycle is reachable.

📖 Full note: [Day 27](../day-27-shortest-paths.md) · Practice: [Day 27 practice](../day-27-practice-problems.md)

## Day 28: Dynamic Programming from Zero (memoisation, tabulation, 1D DP)
> **In one line:** DP = recursion with overlapping sub-problems + remembering answers: define the state, the recurrence, the base cases and the order, then often shrink memory to a few variables.
>
> **Picture:** climbing stairs while writing on each step how many ways there are to reach it, so you never recount.

**Summary**
- Signs: "number of ways", "minimum/maximum", choices at each step with repeated sub-problems.
- Top-down (memoised recursion) or bottom-up (a table filled in dependency order); 1D DP often needs only the last one or two values.
- Classic: climbing stairs, house robber (`dp[i] = max(dp[i−1], dp[i−2] + a[i])`), coin change (min coins and number of ways).

**Must-know template**
```java
static int minCoins(int[] coins, int amount) {                   // unbounded coin change, -1 if impossible
    int[] dp = new int[amount + 1];                              // dp[s] = fewest coins for sum s
    Arrays.fill(dp, Integer.MAX_VALUE); dp[0] = 0;               // base: 0 coins for sum 0
    for (int s = 1; s <= amount; s++)                            // every sum in increasing order
        for (int c : coins)                                      // last coin used
            if (c <= s && dp[s - c] != Integer.MAX_VALUE) dp[s] = Math.min(dp[s], dp[s - c] + 1); // guard against MAX_VALUE + 1
    return dp[amount] == Integer.MAX_VALUE ? -1 : dp[amount];    // unreachable sum
}
static long houseRobber(int[] a) {                               // dp with two rolling variables
    long prev2 = 0, prev1 = 0;                                   // best up to i-2 and i-1
    for (int x : a) { long cur = Math.max(prev1, prev2 + x); prev2 = prev1; prev1 = cur; } // skip or take
    return prev1;                                                // O(n) time, O(1) space
}
static long countWays(int[] coins, int amount) {                 // number of combinations (order doesn't matter)
    long[] ways = new long[amount + 1]; ways[0] = 1;             // one way to make 0
    for (int c : coins) for (int s = c; s <= amount; s++) ways[s] += ways[s - c]; // coins OUTER: combinations, not permutations
    return ways[amount];                                         // swap the loops to count orderings
}
```

**Top traps**
- `dp[s - c] + 1` with `Integer.MAX_VALUE` overflows to a negative "minimum".
- Loop order in coin counting: coins outer = combinations, sums outer = permutations.
- Recursion without memoisation looks right but is exponential.

**Top 3 interview questions**
1. **When is a problem DP?** Optimal substructure (the answer builds from answers to smaller sub-problems) and overlapping sub-problems.
2. **Memoisation vs tabulation?** Top-down computes only needed states but uses the call stack; bottom-up has no recursion and allows memory compression, but needs a valid order.
3. **How do you reduce DP memory?** Keep only the rows or values the recurrence reads (e.g. two variables for Fibonacci-like recurrences).

📖 Full note: [Day 28](../day-28-dp-intro.md) · Practice: [Day 28 practice](../day-28-practice-problems.md)

## Day 29: 2D Dynamic Programming (grids, 0/1 knapsack, LCS, edit distance)
> **In one line:** when the state needs two numbers (row and column, item and capacity, prefix of each string) the table is 2D; fill it in an order where every cell's dependencies are ready.
>
> **Picture:** a spreadsheet where each cell's formula refers only to the cells above and to the left.

**Summary**
- Grid paths: `dp[r][c] = dp[r−1][c] + dp[r][c−1]`; 0/1 knapsack: take or skip each item, 1D array iterated **backwards** over capacity.
- LCS: equal characters → `1 + dp[i−1][j−1]`, else `max(dp[i−1][j], dp[i][j−1])`.
- Edit distance: equal → diagonal, else `1 + min(insert, delete, replace)`; first row/column are the base cases.

**Must-know template**
```java
static int lcs(String a, String b) {                             // longest common subsequence
    int[][] dp = new int[a.length() + 1][b.length() + 1];        // dp[i][j] = LCS of a[0..i) and b[0..j); row/col 0 = empty
    for (int i = 1; i <= a.length(); i++)                        // prefixes of a
        for (int j = 1; j <= b.length(); j++)                    // prefixes of b
            dp[i][j] = a.charAt(i - 1) == b.charAt(j - 1) ? dp[i - 1][j - 1] + 1 : Math.max(dp[i - 1][j], dp[i][j - 1]); // match or skip one
    return dp[a.length()][b.length()];                           // O(nm) time and space
}
static int knapsack(int[] w, int[] v, int cap) {                 // 0/1 knapsack in one dimension
    int[] dp = new int[cap + 1];                                 // dp[c] = best value with capacity c
    for (int i = 0; i < w.length; i++)                           // each item once
        for (int c = cap; c >= w[i]; c--)                        // BACKWARDS so item i is used at most once
            dp[c] = Math.max(dp[c], dp[c - w[i]] + v[i]);        // skip or take
    return dp[cap];                                              // forwards would allow unlimited copies
}
static int editDistance(String a, String b) {                    // Levenshtein distance
    int n = a.length(), m = b.length(); int[][] dp = new int[n + 1][m + 1]; // table
    for (int i = 0; i <= n; i++) dp[i][0] = i;                   // delete all of a's prefix
    for (int j = 0; j <= m; j++) dp[0][j] = j;                   // insert all of b's prefix
    for (int i = 1; i <= n; i++) for (int j = 1; j <= m; j++)    // fill row by row
        dp[i][j] = a.charAt(i - 1) == b.charAt(j - 1) ? dp[i - 1][j - 1] : 1 + Math.min(dp[i - 1][j - 1], Math.min(dp[i - 1][j], dp[i][j - 1])); // replace, delete, insert
    return dp[n][m];                                             // O(nm)
}
```

**Top traps**
- Iterating capacity forwards in 0/1 knapsack turns it into unbounded knapsack.
- Off-by-one between string indexes (`i − 1`) and table indexes (`i`).
- Forgetting the base row and column (empty prefixes) in edit distance.

**Top 3 interview questions**
1. **0/1 vs unbounded knapsack?** Each item at most once (iterate capacity backwards) vs unlimited copies (forwards).
2. **LCS vs longest common substring?** Subsequence may skip characters (max of neighbours on mismatch); substring must be contiguous (reset to 0 on mismatch).
3. **How do you reconstruct the answer, not just its value?** Walk back from `dp[n][m]` following which choice produced each cell.

📖 Full note: [Day 29](../day-29-dp-2d.md) · Practice: [Day 29 practice](../day-29-practice-problems.md)

## Day 30: Greedy Algorithms (when the best-looking choice is safe)
> **In one line:** greedy makes the locally best choice and never looks back; it's correct only when an exchange argument shows a best choice can always be part of an optimal answer.
>
> **Picture:** picking the meeting that ends earliest leaves the most room for the rest of your day.

**Summary**
- Interval scheduling (max non-overlapping): sort by **end**, take every interval that starts after the last taken end.
- Classics: jump game (farthest reach), gas station (reset start when the tank goes negative), Huffman/merging with a heap, assign cookies (sort both).
- When a greedy choice fails on a small counterexample (coin change with {1, 3, 4} for 6), it's DP.

**Must-know template**
```java
static int maxNonOverlapping(int[][] intervals) {                // activity selection
    int[][] iv = intervals.clone();                              // don't reorder the caller's array
    Arrays.sort(iv, Comparator.comparingInt(x -> x[1]));         // earliest END first
    int count = 0; long lastEnd = Long.MIN_VALUE;                // nothing taken yet
    for (int[] x : iv) if (x[0] >= lastEnd) { count++; lastEnd = x[1]; } // compatible: take it (touching counts as no overlap)
    return count;                                                // removals needed = n - count
}
static boolean canJump(int[] a) {                                // jump game: track the farthest reachable index
    int far = 0;                                                 // farthest index reachable so far
    for (int i = 0; i < a.length; i++) {                         // walk while reachable
        if (i > far) return false;                               // a gap we can't cross
        far = Math.max(far, i + a[i]);                           // extend the reach
    }
    return true;                                                 // reached the end
}
```

**Top traps**
- Sorting intervals by start for "max non-overlapping" (sort by end).
- Assuming greedy coin change works for any coin system.
- Not proving it: always try a small counterexample.

**Top 3 interview questions**
1. **Greedy vs DP?** Greedy commits to one choice per step (fast, needs a proof); DP tries all choices of sub-problems and keeps the best.
2. **How do you prove a greedy algorithm?** Exchange argument: take an optimal solution and swap in the greedy choice without making it worse; or "greedy stays ahead".
3. **Why sort by end time in interval scheduling?** The interval that ends first leaves the most room for the rest, so some optimal answer contains it.

📖 Full note: [Day 30](../day-30-greedy.md) · Practice: [Day 30 practice](../day-30-practice-problems.md)

## Day 31: Backtracking (subsets, permutations, combinations, N-Queens, pruning)
> **In one line:** build a solution step by step, explore each choice recursively, undo it, and prune branches that can't succeed: choose → explore → un-choose.
>
> **Picture:** exploring a maze with chalk: mark a path, walk it, and erase the mark when you back out of a dead end.

**Summary**
- Subsets 2ⁿ, permutations n!, combinations C(n, k): the output size dominates the cost.
- Add a **copy** of the current path to the results; undo every change after the recursive call.
- Duplicates: sort and skip `nums[i] == nums[i−1]` at the same depth; prune early (sum already too big, queen attacked).

**Must-know template**
```java
static List<List<Integer>> subsetsNoDup(int[] nums) {            // subsets of a multiset, no duplicate subsets
    int[] a = nums.clone(); Arrays.sort(a);                      // sort so equal values are adjacent
    List<List<Integer>> res = new ArrayList<>();                 // all subsets
    backtrack(a, 0, new ArrayList<>(), res);                     // start with the empty path
    return res;                                                  // 2^n at most
}
static void backtrack(int[] a, int start, List<Integer> path, List<List<Integer>> res) { // choose from a[start..]
    res.add(new ArrayList<>(path));                              // record a COPY of the current subset
    for (int i = start; i < a.length; i++) {                     // next element to include
        if (i > start && a[i] == a[i - 1]) continue;             // same value at the same depth: skip duplicates
        path.add(a[i]);                                          // choose
        backtrack(a, i + 1, path, res);                          // explore
        path.remove(path.size() - 1);                            // un-choose
    }
}
```

**Top traps**
- `res.add(path)` instead of a copy: every result ends up as the same (empty) list.
- `path.remove(Integer.valueOf(x))` vs `remove(index)` confusion on `List<Integer>`.
- Skipping duplicates with `i > 0` instead of `i > start` loses valid subsets.

**Top 3 interview questions**
1. **Complexity of generating all subsets and permutations?** O(2ⁿ · n) and O(n! · n), including copying each result.
2. **How do you avoid duplicate results with repeated numbers?** Sort, then skip a value equal to the previous one at the same recursion depth.
3. **Backtracking vs DFS?** Backtracking is DFS over a tree of partial solutions, with undoing state and pruning.

📖 Full note: [Day 31](../day-31-backtracking.md) · Practice: [Day 31 practice](../day-31-practice-problems.md)

## Day 32: Tries (prefix trees) for autocomplete, prefix counts and XOR
> **In one line:** a trie stores strings character by character along paths from the root, so insert, search and prefix queries cost O(length of the word), independent of how many words are stored.
>
> **Picture:** a phone's predictive keyboard: every letter you type narrows down the branch of possible words.

**Summary**
- Node = children (array of 26 or a map) + an end-of-word flag (+ counters for prefix counts).
- Insert/search/startsWith are O(L); memory can be large (26 references per node).
- Binary trie of bits answers "maximum XOR with x" by going the opposite bit whenever possible.

**Must-know template**
```java
static final class Trie {                                        // lowercase a..z
    private final Trie[] next = new Trie[26];                    // children
    private boolean end;                                         // a word ends here
    private int pass;                                            // words passing through (prefix count)
    void insert(String w) {                                      // O(length)
        Trie t = this;                                           // start at the root
        for (char c : w.toCharArray()) {                         // walk/create the path
            if (t.next[c - 'a'] == null) t.next[c - 'a'] = new Trie(); // create a missing child
            t = t.next[c - 'a']; t.pass++;                       // move down and count
        }
        t.end = true;                                            // mark the word's end
    }
    private Trie walk(String s) { Trie t = this; for (char c : s.toCharArray()) { t = t.next[c - 'a']; if (t == null) return null; } return t; } // follow a path
    boolean search(String w) { Trie t = walk(w); return t != null && t.end; } // whole word only
    int countPrefix(String p) { Trie t = walk(p); return t == null ? 0 : (p.isEmpty() ? -1 : t.pass); } // -1: root count not tracked
}
```

**Top traps**
- Forgetting the end flag: "app" is found just because "apple" was inserted.
- `c - 'a'` on uppercase or non-letters → `ArrayIndexOutOfBoundsException`.
- Using a trie where a `HashSet` would do (only whole-word lookups).

**Top 3 interview questions**
1. **Trie vs HashSet?** A trie supports prefix queries and sorted traversal in O(L); a HashSet only exact lookups (O(L) to hash) with less memory.
2. **Complexity of insert and search?** O(L) for a word of length L; memory O(total characters × alphabet) in the worst case.
3. **How does a trie solve maximum XOR?** Insert numbers bit by bit from the top; for each query, prefer the child with the opposite bit at each level.

📖 Full note: [Day 32](../day-32-tries.md) · Practice: [Day 32 practice](../day-32-practice-problems.md)

## Day 33: Union-Find (Disjoint Set Union) and Kruskal's MST
> **In one line:** union-find keeps groups with a parent array; with path compression and union by size, `find` and `union` are nearly O(1), which powers connectivity questions and Kruskal's minimum spanning tree.
>
> **Picture:** clubs merging: each member points to someone who knows the club president, and asking around shortens the chain for next time.

**Summary**
- `find(x)` follows parents to the root (compress the path); `union(a, b)` links the smaller root under the bigger one.
- `union` returning false means a and b were already connected → a cycle in an undirected graph.
- Kruskal: sort edges by weight, add an edge if it joins two different components; stop at V − 1 edges.

**Must-know template**
```java
static final class DSU {                                         // union by size + path compression
    private final int[] parent, size;                            // forest of trees
    int components;                                              // number of groups
    DSU(int n) { parent = new int[n]; size = new int[n]; components = n; for (int i = 0; i < n; i++) { parent[i] = i; size[i] = 1; } } // everyone alone
    int find(int x) { while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x]; } return x; } // iterative, path halving
    boolean union(int a, int b) {                                // false if already in the same group
        int ra = find(a), rb = find(b); if (ra == rb) return false; // same root: would form a cycle
        if (size[ra] < size[rb]) { int t = ra; ra = rb; rb = t; } // attach the smaller tree
        parent[rb] = ra; size[ra] += size[rb]; components--;     // merge
        return true;                                             // merged
    }
}
static long kruskal(int n, int[][] edges) {                      // edges {u, v, w}; MST weight or -1 if disconnected
    int[][] e = edges.clone(); Arrays.sort(e, Comparator.comparingInt(x -> x[2])); // lightest first
    DSU d = new DSU(n); long total = 0; int used = 0;            // build the forest
    for (int[] x : e) if (d.union(x[0], x[1])) { total += x[2]; used++; } // joins two components: keep it
    return used == n - 1 ? total : -1;                           // a spanning tree has n - 1 edges
}
```

**Top traps**
- `parent[a] = b` instead of linking the roots `parent[find(a)] = find(b)`.
- Recursive `find` without union by size can overflow on long chains.
- Forgetting to check whether Kruskal used n − 1 edges (disconnected graph).

**Top 3 interview questions**
1. **Complexity with both optimisations?** O(α(n)) amortized per operation (inverse Ackermann, ≤ 4 in practice).
2. **How does union-find detect a cycle?** While adding undirected edges, an edge whose endpoints already share a root closes a cycle.
3. **Kruskal vs Prim?** Kruskal sorts edges and uses union-find (good for sparse edge lists); Prim grows one tree with a priority queue (good with adjacency lists, dense graphs).

📖 Full note: [Day 33](../day-33-union-find.md) · Practice: [Day 33 practice](../day-33-practice-problems.md)

## Day 34: Segment Trees and Fenwick Trees (range queries with updates)
> **In one line:** when an array changes and you keep asking for range sums (or min/max), a Fenwick tree or segment tree answers both the update and the query in O(log n) instead of O(n).
>
> **Picture:** a company's org chart of subtotals: changing one employee's figure updates only their managers up the chain.

**Summary**
- Prefix sums are O(1) per query but O(n) per update; Fenwick (BIT) and segment trees make both O(log n).
- Fenwick: 1-indexed, `i += i & -i` to update, `i -= i & -i` to query a prefix; range sum = `prefix(r) − prefix(l − 1)`.
- Segment tree handles any associative operation (min, max, gcd) and range updates with lazy propagation.

**Must-know template**
```java
static final class Fenwick {                                     // point update, prefix/range sum, all O(log n)
    private final long[] t;                                      // 1-indexed internal array
    Fenwick(int n) { t = new long[n + 1]; }                      // n elements, indexes 0..n-1 for the caller
    void add(int i, long delta) { for (i++; i < t.length; i += i & -i) t[i] += delta; } // climb to the covering nodes
    long prefix(int i) { long s = 0; for (i++; i > 0; i -= i & -i) s += t[i]; return s; } // sum of 0..i
    long range(int l, int r) { return prefix(r) - (l == 0 ? 0 : prefix(l - 1)); } // sum of l..r inclusive
}
```

**Top traps**
- Fenwick indexes start at 1: `i & -i` is 0 at index 0 and the loop never ends.
- `add` takes a delta: to set a value, add `newValue − oldValue` (keep the old array).
- `int` sums overflow on large inputs; use `long`.

**Top 3 interview questions**
1. **Prefix sums vs Fenwick vs segment tree?** Static array → prefix sums; point updates + sums → Fenwick; other operations or range updates → segment tree.
2. **What does `i & -i` do?** Isolates the lowest set bit, i.e. the size of the range that Fenwick node i covers.
3. **What is lazy propagation?** Storing a pending range update at a node and pushing it to children only when needed, keeping range updates O(log n).

📖 Full note: [Day 34](../day-34-segment-fenwick.md) · Practice: [Day 34 practice](../day-34-practice-problems.md)

## Day 35: Bit Manipulation (masks, Integer bit methods, subsets as numbers)
> **In one line:** an `int` is 32 switches; AND, OR, XOR, shifts and a handful of tricks (`x & (x − 1)`, `x & −x`) check, set and count them in O(1).
>
> **Picture:** a row of light switches: a mask is a stencil telling you which switches to look at or flip.

**Summary**
- Test bit k: `(x >> k) & 1`; set `x | (1 << k)`; clear `x & ~(1 << k)`; flip `x ^ (1 << k)`.
- `x & (x − 1)` clears the lowest set bit (power of two test: `x > 0 && (x & (x − 1)) == 0`); XOR of everything finds the single unpaired number.
- `>>` keeps the sign, `>>>` fills with zeros; `Integer.bitCount`, `highestOneBit`, `numberOfTrailingZeros` are built in.

**Must-know template**
```java
static boolean isPowerOfTwo(int x) { return x > 0 && (x & (x - 1)) == 0; } // one bit set; x > 0 excludes 0 and MIN_VALUE
static int singleNumber(int[] a) { int r = 0; for (int x : a) r ^= x; return r; } // pairs cancel: x ^ x = 0
static List<List<Integer>> subsetsByMask(int[] a) {              // every subset as a number 0 .. 2^n - 1
    List<List<Integer>> res = new ArrayList<>();                 // results
    for (int mask = 0; mask < (1 << a.length); mask++) {         // n <= 30 here
        List<Integer> s = new ArrayList<>();                     // this subset
        for (int k = 0; k < a.length; k++) if ((mask >> k & 1) == 1) s.add(a[k]); // bit k on: include a[k]
        res.add(s);                                              // record
    }
    return res;                                                  // 2^n subsets
}
```

**Top traps**
- `1 << 31` is negative and `1 << 32 == 1` (shift distance is taken mod 32); use `1L << k` for longs.
- Precedence: `x & 1 == 0` parses as `x & (1 == 0)` and doesn't compile; write `(x & 1) == 0`.
- `-8 >> 1 == -4` but `-8 >>> 1` is a huge positive number.

**Top 3 interview questions**
1. **How do you count set bits?** `Integer.bitCount(x)`, or loop `x &= x − 1` once per set bit (Kernighan).
2. **`>>` vs `>>>`?** Arithmetic shift copies the sign bit; logical shift fills with zeros.
3. **Find the one number that appears once when every other appears twice?** XOR all values: pairs cancel, O(n) time, O(1) space.

📖 Full note: [Day 35](../day-35-bit-manipulation.md) · Practice: [Day 35 practice](../day-35-practice-problems.md)

## Day 36: String Algorithms (KMP, Z-function, rolling hash, String.indexOf)
> **In one line:** naive search is O(n·m) in the worst case; KMP's failure table and the Z-function find every match in O(n + m), and rolling hashes compare substrings in O(1).
>
> **Picture:** when a word half-matches, KMP remembers how much of the pattern you've already seen instead of starting from scratch.

**Summary**
- KMP prefix function `pi[i]` = length of the longest proper prefix of `p[0..i]` that is also its suffix.
- Search with the trick `pattern + '#' + text` (a separator not in either) or a separate matching loop.
- `String.indexOf` is a simple scan (fine in practice); rolling hash needs a collision check or double hashing.

**Must-know template**
```java
static int[] prefixFunction(String s) {                          // KMP failure table
    int[] pi = new int[s.length()];                              // pi[0] = 0
    for (int i = 1; i < s.length(); i++) {                       // extend from the previous border
        int k = pi[i - 1];                                       // current border length
        while (k > 0 && s.charAt(i) != s.charAt(k)) k = pi[k - 1]; // fall back to a shorter border
        if (s.charAt(i) == s.charAt(k)) k++;                     // extend by one character
        pi[i] = k;                                               // record
    }
    return pi;                                                   // O(n) amortized
}
static List<Integer> findAll(String text, String pat) {          // all start indexes of pat in text, O(n + m)
    List<Integer> res = new ArrayList<>(); if (pat.isEmpty()) return res; // empty pattern: define as no matches
    int[] pi = prefixFunction(pat); int k = 0;                   // k = characters matched so far
    for (int i = 0; i < text.length(); i++) {                    // scan the text once
        while (k > 0 && text.charAt(i) != pat.charAt(k)) k = pi[k - 1]; // mismatch: fall back
        if (text.charAt(i) == pat.charAt(k)) k++;                // match one more
        if (k == pat.length()) { res.add(i - k + 1); k = pi[k - 1]; } // full match; keep going for overlaps
    }
    return res;                                                  // overlapping matches included
}
```

**Top traps**
- Building strings with `+=` in a loop is O(n²); use `StringBuilder`.
- Rolling hash without handling negative mod (`((h % M) + M) % M`) or without a collision check.
- Forgetting overlapping matches ("aaa" contains "aa" twice).

**Top 3 interview questions**
1. **What does the KMP table store?** For each prefix, the longest proper prefix that is also a suffix, so a mismatch can resume without re-reading text.
2. **KMP complexity and why?** O(n + m): `k` rises at most once per character and every fall back lowers it.
3. **Risk of Rabin–Karp?** Hash collisions: verify the substring on a hash match (or use two moduli); worst case is O(n·m).

📖 Full note: [Day 36](../day-36-string-algorithms.md) · Practice: [Day 36 practice](../day-36-practice-problems.md)

## Day 37: Advanced Graphs (Floyd–Warshall, bridges, articulation points, SCCs)
> **In one line:** Floyd–Warshall gives all-pairs shortest paths in O(V³); Tarjan's low-link values find bridges, cut vertices and strongly connected components in one DFS.
>
> **Picture:** a road network: a bridge is the one road whose closure splits the town in two.

**Summary**
- Floyd–Warshall: `k` (the intermediate vertex) is the **outermost** loop; negative `dist[i][i]` means a negative cycle.
- Tarjan: `tin[u]` = discovery time, `low[u]` = earliest time reachable using one back edge; edge (u, v) is a bridge if `low[v] > tin[u]`.
- SCCs (Kosaraju/Tarjan): mutual reachability groups in directed graphs; condensing them gives a DAG.

**Must-know template**
```java
static long[][] floyd(long[][] w) {                              // w[i][j] = edge weight, INF if none, 0 on the diagonal
    final long INF = Long.MAX_VALUE / 4; int n = w.length;       // INF small enough to add twice without overflow
    long[][] d = new long[n][]; for (int i = 0; i < n; i++) d[i] = w[i].clone(); // copy
    for (int k = 0; k < n; k++)                                  // allow vertex k as an intermediate: OUTERMOST
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++)  // every pair
            if (d[i][k] < INF && d[k][j] < INF) d[i][j] = Math.min(d[i][j], d[i][k] + d[k][j]); // go through k
    return d;                                                    // O(V^3)
}
static List<int[]> bridges(List<List<Integer>> g) {              // undirected, simple graph
    int n = g.size(); int[] tin = new int[n], low = new int[n]; Arrays.fill(tin, -1); // -1 = unvisited
    List<int[]> res = new ArrayList<>(); int[] timer = {0};      // results and a mutable clock
    for (int s = 0; s < n; s++) if (tin[s] == -1) dfsBridge(g, s, -1, tin, low, timer, res); // each component
    return res;                                                  // edges whose removal disconnects the graph
}
static void dfsBridge(List<List<Integer>> g, int u, int parent, int[] tin, int[] low, int[] timer, List<int[]> res) { // recursive Tarjan
    tin[u] = low[u] = timer[0]++;                                // discovery time
    for (int v : g.get(u)) {                                     // neighbours
        if (v == parent) continue;                               // don't use the tree edge back to the parent
        if (tin[v] != -1) low[u] = Math.min(low[u], tin[v]);     // back edge
        else { dfsBridge(g, v, u, tin, low, timer, res); low[u] = Math.min(low[u], low[v]); // tree edge: child's best
            if (low[v] > tin[u]) res.add(new int[] {u, v}); }    // v's subtree can't reach above u: bridge
    }
}
```

**Top traps**
- Putting `k` as an inner loop in Floyd–Warshall gives wrong answers.
- `INF + INF` overflow; guard or use `MAX_VALUE / 4`.
- Bridges with parallel edges: skip the parent **edge id**, not the parent vertex.

**Top 3 interview questions**
1. **When Floyd–Warshall over repeated Dijkstra?** Small dense graphs (V ≤ ~400), negative edges allowed, simple code; Dijkstra × V for large sparse graphs.
2. **Bridge condition?** Tree edge (u, v) with `low[v] > tin[u]`; articulation point uses `low[v] >= tin[u]` (root: two or more DFS children).
3. **What is an SCC?** A maximal set of vertices where each reaches every other; found in O(V + E) by Tarjan or Kosaraju.

📖 Full note: [Day 37](../day-37-advanced-graphs.md) · Practice: [Day 37 practice](../day-37-practice-problems.md)

## Day 38: Monotonic Stack and Monotonic Deque (next greater, histogram, window max)
> **In one line:** keep a stack (or deque) whose values stay sorted; each element is pushed and popped once, so "next greater", "largest rectangle" and "sliding window maximum" all become O(n).
>
> **Picture:** people queueing by height for a photo: anyone shorter than the newcomer standing behind them can never be seen again, so they leave.

**Summary**
- Next greater element: scan, and while the stack top is smaller than the current value, pop it; its answer is the current value.
- Store **indexes**, not values, so you can compute widths and distances.
- Sliding window maximum: a deque of indexes with decreasing values; drop the front when it leaves the window.

**Must-know template**
```java
static int[] nextGreater(int[] a) {                              // -1 if none to the right
    int[] res = new int[a.length]; Arrays.fill(res, -1);         // default answer
    Deque<Integer> st = new ArrayDeque<>();                      // indexes whose answer is still unknown (values decreasing)
    for (int i = 0; i < a.length; i++) {                         // left to right
        while (!st.isEmpty() && a[st.peek()] < a[i]) res[st.pop()] = a[i]; // a[i] is the first bigger value for them
        st.push(i);                                              // wait for its own answer
    }
    return res;                                                  // each index pushed and popped once: O(n)
}
static int[] windowMax(int[] a, int k) {                         // maximum of every window of size k
    int[] res = new int[Math.max(0, a.length - k + 1)]; Deque<Integer> dq = new ArrayDeque<>(); // indexes, values decreasing
    for (int i = 0; i < a.length; i++) {                         // add a[i]
        while (!dq.isEmpty() && dq.peekFirst() <= i - k) dq.pollFirst(); // front left the window
        while (!dq.isEmpty() && a[dq.peekLast()] <= a[i]) dq.pollLast(); // smaller values can never be a maximum again
        dq.offerLast(i);                                         // add the new index
        if (i >= k - 1) res[i - k + 1] = a[dq.peekFirst()];      // front is the window's maximum
    }
    return res;                                                  // O(n)
}
static long largestRectangle(int[] h) {                          // histogram
    long best = 0; Deque<Integer> st = new ArrayDeque<>();       // increasing heights
    for (int i = 0; i <= h.length; i++) {                        // i == n acts as a height-0 sentinel
        int cur = i == h.length ? 0 : h[i];                      // current height
        while (!st.isEmpty() && h[st.peek()] >= cur) {           // bar on top can't extend past i
            int height = h[st.pop()]; int left = st.isEmpty() ? -1 : st.peek(); // its left boundary
            best = Math.max(best, (long) height * (i - left - 1)); // width between the boundaries
        }
        st.push(i);                                              // push current bar
    }
    return best;                                                 // O(n)
}
```

**Top traps**
- Storing values instead of indexes (you lose widths and window positions).
- Forgetting the final flush (sentinel) in the histogram problem.
- Using `Stack` (synchronized, legacy) instead of `ArrayDeque`.

**Top 3 interview questions**
1. **Why is a monotonic stack O(n) despite the inner while loop?** Each index is pushed once and popped at most once: 2n operations in total.
2. **Sliding window max complexity with a heap vs a deque?** Heap O(n log n) (lazy deletion), deque O(n).
3. **Next smaller vs next greater?** Flip the comparison; for "previous" variants, read the stack top before pushing.

📖 Full note: [Day 38](../day-38-monotonic-stack-deque.md) · Practice: [Day 38 practice](../day-38-practice-problems.md)

## Day 39: Intervals and Sweep Line (merge, insert, meeting rooms, difference arrays)
> **In one line:** sort intervals by start and merge or count in one pass; turn starts and ends into +1/−1 events to find maximum overlap; use difference arrays for many range additions.
>
> **Picture:** people entering and leaving a room: the highest headcount is the number of chairs you need.

**Summary**
- Merge: sort by start; if `start <= lastEnd`, extend `lastEnd = max(lastEnd, end)`, else start a new interval.
- Meeting rooms: sort starts and ends separately (or events with end before start at equal times) and track the running count.
- Difference array: `d[l] += x; d[r + 1] -= x`, then a prefix sum gives the final array.

**Must-know template**
```java
static List<int[]> merge(int[][] intervals) {                    // merge overlapping [start, end] intervals
    int[][] iv = intervals.clone(); Arrays.sort(iv, Comparator.comparingInt(x -> x[0])); // by start
    List<int[]> res = new ArrayList<>();                         // merged intervals
    for (int[] x : iv) {                                         // in start order
        if (!res.isEmpty() && x[0] <= res.get(res.size() - 1)[1]) // overlaps (touching counts) the last one
            res.get(res.size() - 1)[1] = Math.max(res.get(res.size() - 1)[1], x[1]); // extend; max handles nesting
        else res.add(new int[] {x[0], x[1]});                    // a new interval (copied)
    }
    return res;                                                  // O(n log n)
}
static int minRooms(int[][] meetings) {                          // half-open [start, end)
    int n = meetings.length; int[] s = new int[n], e = new int[n]; // separate starts and ends
    for (int i = 0; i < n; i++) { s[i] = meetings[i][0]; e[i] = meetings[i][1]; } // copy
    Arrays.sort(s); Arrays.sort(e);                              // both ascending
    int rooms = 0, best = 0, j = 0;                              // j walks the ends
    for (int i = 0; i < n; i++) {                                // each start
        while (e[j] <= s[i]) { j++; rooms--; }                   // meetings that ended by now free a room
        best = Math.max(best, ++rooms);                          // this meeting takes one
    }
    return best;                                                 // peak overlap
}
```

**Top traps**
- `Comparator` written as `(a, b) -> a[0] - b[0]` overflows for extreme values; use `comparingInt`.
- Forgetting `Math.max` when merging (a nested interval would shrink the end).
- Closed vs half-open intervals: decide whether touching endpoints overlap.

**Top 3 interview questions**
1. **Merge intervals complexity?** O(n log n) for sorting plus O(n) merge.
2. **Minimum meeting rooms?** Peak number of simultaneous meetings: sweep sorted starts and ends, or a min-heap of end times.
3. **What is a difference array for?** Many range additions followed by reads: O(1) per update, one O(n) prefix sum at the end.

📖 Full note: [Day 39](../day-39-intervals-sweep-line.md) · Practice: [Day 39 practice](../day-39-practice-problems.md)

## Day 40: Advanced DP Patterns (LIS O(n log n), interval DP, bitmask DP, tree DP)
> **In one line:** LIS with patience sorting runs in O(n log n); interval DP solves ranges from short to long; bitmask DP stores "which items are used" in an int; tree DP returns two values from each child.
>
> **Picture:** patience solitaire: place each card on the leftmost pile whose top is at least as big; the number of piles is the LIS length.

**Summary**
- LIS: `tails[k]` = smallest possible tail of an increasing subsequence of length k + 1; binary-search where each value goes.
- Interval DP: `dp[i][j]` over ranges, loop by length; bitmask DP (e.g. TSP) is O(2ⁿ · n²), fine for n ≤ ~16–20.
- Tree DP (house robber III): each node returns {best if taken, best if skipped}.

**Must-know template**
```java
static int lis(int[] a) {                                        // strictly increasing, O(n log n)
    int[] tails = new int[a.length]; int len = 0;                // tails[0..len) is sorted
    for (int x : a) {                                            // each value
        int lo = 0, hi = len;                                    // lower bound of x in tails
        while (lo < hi) { int mid = (lo + hi) >>> 1; if (tails[mid] < x) lo = mid + 1; else hi = mid; } // first tail >= x
        tails[lo] = x;                                           // replace, or extend when lo == len
        if (lo == len) len++;                                    // a longer subsequence exists
    }
    return len;                                                  // tails is NOT itself an LIS
}
static long[] robTree(int[][] children, int[] val, int u) {      // {taken, skipped} for the subtree of u
    long take = val[u], skip = 0;                                // u alone
    for (int c : children[u]) { long[] r = robTree(children, val, c); take += r[1]; skip += Math.max(r[0], r[1]); } // children must be skipped if u is taken
    return new long[] {take, skip};                              // answer = max of both at the root
}
```

**Top traps**
- Believing `tails` is the actual subsequence (it's only the length).
- Non-decreasing LIS needs "first tail > x" (upper bound), not lower bound.
- Bitmask DP on n = 30 (2³⁰ states × n is too big).

**Top 3 interview questions**
1. **LIS in O(n log n)?** Keep the smallest tail for each length and binary-search where each element replaces a tail.
2. **How do you order loops in interval DP?** By interval length, so shorter ranges are computed before the longer ones that use them.
3. **When is bitmask DP feasible?** When the subset dimension has n ≤ about 20 (2ⁿ states).

📖 Full note: [Day 40](../day-40-advanced-dp.md) · Practice: [Day 40 practice](../day-40-practice-problems.md)

## Day 41: Math for Interviews (GCD/LCM, sieve, modular arithmetic, fast power)
> **In one line:** Euclid's gcd, the sieve of Eratosthenes, `% MOD` after every multiply with `long`, and fast exponentiation by squaring cover almost every math interview question.
>
> **Picture:** cutting a rectangle into the biggest equal squares: keep cutting off squares until nothing is left; the last size is the gcd.

**Summary**
- `gcd(a, b) = gcd(b, a % b)`; `lcm = a / gcd * b` (divide first to avoid overflow).
- Sieve: cross out multiples starting at `p * p`; O(n log log n).
- Modular: `(a * b) % M` with `long`; Java `%` can be negative, fix with `((x % M) + M) % M`; modular inverse for prime M is `pow(a, M − 2)`.

**Must-know template**
```java
static long gcd(long a, long b) { return b == 0 ? Math.abs(a) : gcd(b, a % b); } // Euclid, O(log min)
static long lcm(long a, long b) { return a / gcd(a, b) * b; }    // divide first so the product stays smaller
static boolean[] sieve(int n) {                                  // isPrime[0..n]
    boolean[] isPrime = new boolean[n + 1]; Arrays.fill(isPrime, true); // assume prime
    isPrime[0] = false; if (n >= 1) isPrime[1] = false;          // 0 and 1 aren't prime
    for (int p = 2; (long) p * p <= n; p++)                      // only up to sqrt(n); long avoids overflow
        if (isPrime[p]) for (int m = p * p; m <= n; m += p) isPrime[m] = false; // smaller multiples already crossed out
    return isPrime;                                              // O(n log log n)
}
static long modPow(long base, long exp, long mod) {              // base^exp % mod by squaring
    long r = 1 % mod; base %= mod; if (base < 0) base += mod;    // normalise (1 % 1 == 0)
    while (exp > 0) {                                            // look at exp's bits
        if ((exp & 1) == 1) r = r * base % mod;                  // bit set: multiply in
        base = base * base % mod; exp >>= 1;                     // square for the next bit
    }
    return r;                                                    // O(log exp); needs mod < ~3e9 for long safety
}
```

**Top traps**
- `int * int` overflows before `% MOD`; cast one side to `long` first.
- `-7 % 3 == -1` in Java (the sign follows the dividend).
- The sieve's inner loop starting at `2 * p` (works but slower) or `p * p` overflowing an `int`.

**Top 3 interview questions**
1. **Why does Euclid's algorithm work?** Any common divisor of a and b also divides a mod b, so the pair (b, a mod b) has the same gcd, and it shrinks fast.
2. **How do you compute aᵇ mod m quickly?** Square-and-multiply over the bits of b: O(log b) multiplications.
3. **Why 10⁹ + 7?** It's prime (inverses exist) and fits in an int, while products of two values still fit in a long.

📖 Full note: [Day 41](../day-41-math-for-interviews.md) · Practice: [Day 41 practice](../day-41-practice-problems.md)

## Day 42: Exceptions (checked vs unchecked, finally, try-with-resources, custom)
> **In one line:** checked exceptions (`Exception` but not `RuntimeException`) must be caught or declared; unchecked ones signal bugs; `try`-with-resources closes things for you, and `finally` always runs (and can swallow exceptions if misused).
>
> **Picture:** a fire alarm system: some alarms you're legally required to plan for (checked), others mean someone broke the building rules (unchecked).

**Summary**
- `Throwable` → `Error` (don't catch) and `Exception` → `RuntimeException` (unchecked) and the rest (checked).
- try-with-resources closes resources in **reverse** order, even on exceptions; close failures become **suppressed** exceptions.
- Catch specific types first; wrap with a cause (`new MyException("msg", e)`); never `return` from `finally`.

**Must-know template**
```java
static final class OrderException extends Exception {           // checked custom exception
    OrderException(String msg, Throwable cause) { super(msg, cause); } // keep the cause chain
}
static String readFirstLine(java.nio.file.Path p) throws OrderException { // translate low-level errors
    try (BufferedReader r = Files.newBufferedReader(p)) {        // closed automatically, even on exceptions
        String line = r.readLine();                              // may be null on an empty file
        return line == null ? "" : line;                         // normal result
    } catch (IOException e) {                                    // specific type
        throw new OrderException("cannot read " + p, e);         // wrap, keeping the cause
    }
}
@SuppressWarnings("finally")                                     // demo of a classic trap
static int finallyWins() { try { return 1; } finally { return 2; } } // finally's return replaces the try's: returns 2
```

**Top traps**
- `return` (or `throw`) inside `finally` silently discards the original exception or return value.
- `catch (Exception e) {}` swallowing everything, including bugs.
- Catching a superclass before its subclass doesn't compile ("already been caught").

**Top 3 interview questions**
1. **Checked vs unchecked?** Checked must be caught or declared (recoverable conditions like I/O); unchecked (`RuntimeException`, `Error`) need not be (programming errors).
2. **Does `finally` always run?** Yes for normal completion, `return`, `break` and exceptions; not if the JVM exits (`System.exit`), crashes or the thread is killed.
3. **What are suppressed exceptions?** In try-with-resources, an exception thrown by `close()` after the body already threw is attached to the main exception via `addSuppressed`.

📖 Full note: [Day 42](../day-42-exceptions.md) · Practice: [Day 42 practice](../day-42-practice-problems.md)

## Day 43: Generics (type parameters, bounds, wildcards and PECS, erasure)
> **In one line:** generics move type errors from run time to compile time; `? extends T` for reading (Producer Extends), `? super T` for writing (Consumer Super), and type arguments are erased at run time.
>
> **Picture:** labelled storage boxes: the label is checked when you put things in, then peeled off before the boxes go into the warehouse (erasure).

**Summary**
- `List<Integer>` is **not** a `List<Number>` (invariance); arrays are covariant and fail at run time with `ArrayStoreException`.
- PECS: `copy(List<? super T> dst, List<? extends T> src)`; bounded type: `<T extends Comparable<? super T>>`.
- Erasure: no `new T()`, no `instanceof List<String>`, no generic arrays; `List<String>` and `List<Integer>` share one class at run time.

**Must-know template**
```java
static <T extends Comparable<? super T>> T max(Collection<? extends T> items) { // bounded type + wildcard
    Iterator<? extends T> it = items.iterator(); T best = it.next(); // NoSuchElementException if empty
    while (it.hasNext()) { T x = it.next(); if (x.compareTo(best) > 0) best = x; } // compare with the bound
    return best;                                                 // works for Integer, String, LocalDate...
}
static <T> void copyAll(List<? super T> dst, List<? extends T> src) { // PECS: src produces, dst consumes
    for (T x : src) dst.add(x);                                  // read as T, write as T
}
static boolean erasureDemo() { return new ArrayList<String>().getClass() == new ArrayList<Integer>().getClass(); } // true: one runtime class
```

**Top traps**
- Trying to `add` to a `List<? extends Number>` (only `null` is allowed).
- Raw types (`List list`) turn off checking and give heap pollution warnings.
- Overloading `f(List<String>)` and `f(List<Integer>)` doesn't compile (same erasure).

**Top 3 interview questions**
1. **What is type erasure?** The compiler checks generic types and then replaces them with their bounds (`Object` by default), inserting casts; the JVM doesn't know type arguments.
2. **Explain PECS.** Use `? extends T` when you only read T values (a producer), `? super T` when you only write T values (a consumer).
3. **Why can't you create `new T[]`?** The element type is erased, so the JVM can't create an array of the right runtime type.

📖 Full note: [Day 43](../day-43-generics.md) · Practice: [Day 43 practice](../day-43-practice-problems.md)

## Day 44: The Collections Framework (List, Set, Map, Queue, internals, equals/hashCode)
> **In one line:** pick by need: `ArrayList` (index), `ArrayDeque` (stack/queue), `HashMap`/`HashSet` (O(1) lookup), `TreeMap` (sorted), `LinkedHashMap` (order or LRU), `PriorityQueue` (min first); keys need consistent `equals`/`hashCode`.
>
> **Picture:** a toolbox: a drawer per job, and grabbing the wrong one makes the job slow, not impossible.

**Summary**
- `HashMap`: table of buckets, index = spread hash `& (n − 1)`, resize at 0.75 load, buckets become red-black trees past 8 entries (table ≥ 64).
- Equal objects must have equal hash codes; mutable fields in keys break lookups after mutation.
- Iterating while modifying → `ConcurrentModificationException`; use `Iterator.remove` or `removeIf`.

**Must-know template**
```java
record Point(int x, int y) {}                                    // records get equals/hashCode/toString for free
static <K, V> Map<K, V> lruCache(int capacity) {                 // LinkedHashMap in access order
    return new LinkedHashMap<>(16, 0.75f, true) {                // true = access order
        @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > capacity; } // evict least recently used
    };
}
static String collectionsDemo() {                                // a few must-know behaviours
    Map<String, Integer> freq = new TreeMap<>();                 // sorted keys
    for (String w : "b a b c b a".split(" ")) freq.merge(w, 1, Integer::sum); // count words
    List<Integer> nums = new ArrayList<>(List.of(1, 2, 3, 4));   // mutable copy
    nums.removeIf(n -> n % 2 == 0);                              // safe removal while iterating
    nums.remove(Integer.valueOf(1));                             // removes the VALUE 1, not index 1
    return freq + " " + nums + " " + new HashSet<>(List.of(new Point(1, 2))).contains(new Point(1, 2)); // "{a=2, b=3, c=1} [3] true"
}
```

**Top traps**
- `list.remove(1)` on a `List<Integer>` removes index 1, not the value 1.
- Overriding `equals` without `hashCode` → `HashSet` duplicates and failed lookups.
- `List.of(...)` is immutable and rejects `null`; `Arrays.asList` is fixed-size but writable.

**Top 3 interview questions**
1. **How does `HashMap.get` work?** Hash the key, spread the bits, index the bucket, then compare with `hashCode` and `equals` along the bucket's list or tree.
2. **`ArrayList` vs `LinkedList`?** ArrayList has O(1) random access and is cache-friendly; LinkedList's O(1) insertion needs a node in hand, so ArrayList/ArrayDeque almost always win.
3. **`HashMap` vs `TreeMap` vs `LinkedHashMap`?** O(1) unordered; O(log n) sorted with navigation (`floorKey`, `ceilingKey`); O(1) with insertion or access order.

📖 Full note: [Day 44](../day-44-collections-framework.md) · Practice: [Day 44 practice](../day-44-practice-problems.md)

## Day 45: Lambdas and Functional Interfaces (java.util.function, method refs, capture)
> **In one line:** a lambda is a short implementation of an interface with one abstract method; the big four are `Function`, `Predicate`, `Consumer` and `Supplier`, and captured local variables must be effectively final.
>
> **Picture:** a sticky note with a recipe on it: you hand the note over, and the other person cooks when they're ready.

**Summary**
- Functional interface = exactly one abstract method (`default`/`static` methods don't count); `@FunctionalInterface` makes the compiler check it.
- Method references: static (`Integer::parseInt`), bound (`str::length`), unbound (`String::length`), constructor (`ArrayList::new`).
- Compose with `andThen`, `compose`, `Predicate.and/or/negate`, `Comparator.comparing(...).thenComparing(...)`; primitive versions (`IntPredicate`) avoid boxing.

**Must-know template**
```java
@FunctionalInterface interface TriFunction<A, B, C, R> { R apply(A a, B b, C c); } // one abstract method
static String lambdaDemo() {                                     // the big four plus composition
    Function<String, Integer> len = String::length;              // unbound method reference: s -> s.length()
    Function<Integer, Integer> twice = x -> x * 2;               // lambda
    Predicate<String> empty = String::isEmpty;                   // test
    Supplier<List<String>> fresh = ArrayList::new;               // constructor reference
    Consumer<List<String>> addHi = l -> l.add("hi");             // side effect
    List<String> l = fresh.get(); addHi.accept(l);               // ["hi"]
    TriFunction<Integer, Integer, Integer, Integer> sum3 = (a, b, c) -> a + b + c; // custom interface
    return len.andThen(twice).apply("abc") + " " + twice.compose(len).apply("ab") + " " + empty.negate().test("") + " " + l + " " + sum3.apply(1, 2, 3); // "6 4 false [hi] 6"
}
static List<Runnable> captureDemo(List<String> out) {            // capture rules
    List<Runnable> rs = new ArrayList<>();                       // tasks
    for (int i = 0; i < 3; i++) { int copy = i; rs.add(() -> out.add("task" + copy)); } // `i` itself isn't effectively final; a copy is
    return rs;                                                   // each lambda remembers its own copy
}
```

**Top traps**
- Using a loop variable that changes inside a lambda (compile error: must be effectively final).
- `this` inside a lambda means the enclosing object (an anonymous class has its own `this`).
- Boxing costs with `Function<Integer, Integer>` in hot loops; use `IntUnaryOperator`.

**Top 3 interview questions**
1. **What is a functional interface?** An interface with exactly one abstract method, so a lambda or method reference can implement it.
2. **Why must captured variables be effectively final?** The lambda captures a copy of the value; allowing changes would make the copy and the variable disagree (and be racy across threads).
3. **Lambda vs anonymous class?** Lambdas are shorter, have no own `this` or state, and are compiled via `invokedynamic`; anonymous classes can have fields and implement interfaces with several methods.

📖 Full note: [Day 45](../day-45-lambdas-functional-interfaces.md) · Practice: [Day 45 practice](../day-45-practice-problems.md)

## Day 46: The Streams API (lazy pipelines, map/filter/collect/groupingBy, parallel traps)
> **In one line:** a stream is a lazy pipeline (source → intermediate operations → one terminal operation) that processes elements one at a time; `collect(groupingBy(...))` replaces most manual map-building loops.
>
> **Picture:** an assembly line: nothing moves until a customer (the terminal operation) places an order, then items flow through every station one by one.

**Summary**
- Intermediate operations (`filter`, `map`, `sorted`) are lazy; nothing runs without a terminal operation (`collect`, `count`, `forEach`).
- A stream can be consumed once; short-circuiting operations (`findFirst`, `anyMatch`, `limit`) stop early.
- `toMap` throws on duplicate keys unless you pass a merge function; parallel streams need stateless, non-interfering operations.

**Must-know template**
```java
record Emp(String name, String dept, int salary) {}              // sample data type
static String streamDemo(List<Emp> emps) {                       // the most asked collectors
    Map<String, Long> countByDept = emps.stream().collect(Collectors.groupingBy(Emp::dept, TreeMap::new, Collectors.counting())); // sorted map of counts
    Map<String, Integer> topPay = emps.stream().collect(Collectors.toMap(Emp::dept, Emp::salary, Math::max, TreeMap::new)); // merge function for duplicate keys
    String names = emps.stream().filter(e -> e.salary() > 50).map(Emp::name).sorted().collect(Collectors.joining(",")); // filter, map, sort, join
    int total = emps.stream().mapToInt(Emp::salary).sum();       // primitive stream: no boxing
    Map<Boolean, List<String>> split = emps.stream().collect(Collectors.partitioningBy(e -> e.salary() >= 60, Collectors.mapping(Emp::name, Collectors.toList()))); // two groups
    return countByDept + " " + topPay + " " + names + " " + total + " " + split; // one line summary
}
```

**Top traps**
- Reusing a stream → `IllegalStateException: stream has already been operated upon or closed`.
- `Collectors.toMap` without a merge function on duplicate keys → `IllegalStateException`.
- `peek`/`map` with side effects that never run because there's no terminal operation (or `count()` skips them when the size is known).

**Top 3 interview questions**
1. **What does "lazy" mean for streams?** Intermediate operations only build the pipeline; elements flow through all stages one by one when a terminal operation runs.
2. **`map` vs `flatMap`?** `map` turns each element into one element; `flatMap` turns each into a stream and flattens them.
3. **When are parallel streams a bad idea?** Small data, blocking I/O, shared mutable state, ordered operations like `limit` on ordered sources, or a busy common ForkJoinPool.

📖 Full note: [Day 46](../day-46-streams-api.md) · Practice: [Day 46 practice](../day-46-practice-problems.md)

## Day 47: Optional, Immutability and Records
> **In one line:** `Optional` says "maybe no value" in return types; immutable objects (final class, private final fields, defensive copies) are thread-safe by design; records generate the constructor, accessors, `equals`, `hashCode` and `toString`.
>
> **Picture:** a sealed envelope: Optional tells you it might be empty before you open it; an immutable object is a letter written in ink that nobody can alter.

**Summary**
- `Optional`: `map`, `flatMap`, `filter`, `orElse` (always evaluates its argument), `orElseGet` (lazy), `orElseThrow`; don't use it for fields or parameters.
- Immutability: no setters, `final` fields, copy mutable inputs in and out (`List.copyOf`).
- Records are shallowly immutable; validate in a compact constructor; a record holding a mutable list still needs `List.copyOf`.

**Must-know template**
```java
record Money(String currency, long cents, List<String> tags) {   // record = data carrier
    Money {                                                      // compact constructor: validate and copy
        Objects.requireNonNull(currency, "currency");            // fail fast on null
        if (cents < 0) throw new IllegalArgumentException("negative"); // invariant
        tags = List.copyOf(tags);                                // defensive, unmodifiable copy (shallow immutability fixed)
    }
    Money plus(long more) { return new Money(currency, cents + more, tags); } // "withers" return new objects
}
static String optionalDemo(Map<String, String> emails, String user) { // chain instead of null checks
    return Optional.ofNullable(emails.get(user))                 // maybe absent
        .map(String::trim)                                       // only runs when present
        .filter(e -> e.contains("@"))                            // drop invalid values
        .orElseGet(() -> "none");                                // lazy default
}
```

**Top traps**
- `Optional.of(null)` throws `NullPointerException`; use `ofNullable`.
- `orElse(expensiveCall())` runs the call even when a value is present.
- A record with a `List` component is not deeply immutable unless you copy it.

**Top 3 interview questions**
1. **`orElse` vs `orElseGet`?** `orElse(x)` evaluates x eagerly every time; `orElseGet(supplier)` calls the supplier only when empty.
2. **How do you make a class immutable?** Final class, private final fields, no setters, defensive copies of mutable inputs and outputs, don't leak `this` in the constructor.
3. **What does a record generate, and what can't it do?** Canonical constructor, accessors, `equals`/`hashCode`/`toString`; it's final, can't extend another class and can't have extra instance fields.

📖 Full note: [Day 47](../day-47-optional-immutability-records.md) · Practice: [Day 47 practice](../day-47-practice-problems.md)

## Day 48: Concurrency Basics (threads, synchronized, volatile, atomics, executors, CHM)
> **In one line:** shared mutable state needs either a lock (`synchronized`, `ReentrantLock`), an atomic class, or a thread-safe collection; `volatile` gives visibility but not atomicity; use an `ExecutorService` instead of raw threads and always shut it down.
>
> **Picture:** a shared whiteboard: `volatile` makes sure everyone sees the latest writing; `synchronized` is the single marker pen that only one person can hold at a time.

**Summary**
- `count++` is read-modify-write: two threads lose updates; fix with `AtomicInteger`, `LongAdder` or `synchronized`.
- `volatile` = visibility + ordering (happens-before) for one variable; it doesn't make compound actions atomic.
- `ConcurrentHashMap`: lock-free reads, CAS/bin-level locking for writes; use `merge`/`compute` for atomic updates; null keys and values are forbidden.

**Must-know template**
```java
static long parallelCount(int threads, int perThread) throws Exception { // correct concurrent counting
    ExecutorService pool = Executors.newFixedThreadPool(threads); // reuse a fixed set of threads
    AtomicLong counter = new AtomicLong();                       // CAS-based, no lost updates
    ConcurrentHashMap<String, Integer> perWorker = new ConcurrentHashMap<>(); // thread-safe map
    try {                                                        // always shut the pool down
        List<Future<?>> fs = new ArrayList<>();                  // to wait for completion
        for (int t = 0; t < threads; t++) {                      // submit the tasks
            String name = "w" + t;                               // effectively final for the lambda
            fs.add(pool.submit(() -> { for (int i = 0; i < perThread; i++) { counter.incrementAndGet(); perWorker.merge(name, 1, Integer::sum); } })); // atomic updates only
        }
        for (Future<?> f : fs) f.get();                          // wait; rethrows task failures as ExecutionException
    } finally { pool.shutdown(); }                               // no new tasks; threads exit when idle
    return counter.get() + perWorker.values().stream().mapToLong(Integer::longValue).sum(); // both equal threads * perThread
}
static final class SafeCounter {                                 // the lock version
    private int n;                                               // guarded by `this`
    synchronized void inc() { n++; }                             // mutual exclusion + visibility
    synchronized int get() { return n; }                         // reads need the same lock
}
```

**Top traps**
- Calling `run()` instead of `start()` runs the code on the current thread.
- `volatile int count; count++` still loses updates.
- Forgetting `shutdown()` keeps non-daemon pool threads alive, so the JVM doesn't exit.

**Top 3 interview questions**
1. **`synchronized` vs `volatile`?** synchronized gives mutual exclusion and visibility; volatile only visibility and ordering for single reads/writes.
2. **What is a deadlock and how do you avoid it?** Threads each holding a lock the other needs; acquire locks in one global order, use `tryLock` with timeouts, keep critical sections small.
3. **Why does `ConcurrentHashMap` forbid nulls?** `get` returning null would be ambiguous (absent or mapped to null), and you can't check with `containsKey` atomically between threads.

📖 Full note: [Day 48](../day-48-concurrency-basics.md) · Practice: [Day 48 practice](../day-48-practice-problems.md)

## Day 49: JVM Memory and Garbage Collection (heap, stack, metaspace, GC, leaks, OOM)
> **In one line:** objects live on the heap and are collected when unreachable from GC roots; each thread has its own stack of frames; most objects die young, so generational collectors (G1 by default, ZGC for low pauses) collect the young area often and cheaply.
>
> **Picture:** a restaurant: tables (the heap) are cleared once no guest's ticket (a reference from a GC root) points at them; most tables turn over fast.

**Summary**
- Areas: heap (objects, young/old), thread stacks (frames, local primitives and references), metaspace (class metadata), code cache.
- Reachability from GC roots (thread stacks, static fields, JNI) decides liveness; cycles are collected.
- Leaks in Java = unwanted references: static caches, listeners never removed, `ThreadLocal` in pools; diagnose with `jcmd GC.heap_info`, heap dumps (`jmap`/`-XX:+HeapDumpOnOutOfMemoryError`) and thread dumps (`jstack`).

**Must-know template**
```java
static String memoryDemo() {                                     // what you can observe from code
    Runtime rt = Runtime.getRuntime();                           // JVM memory counters
    long usedBefore = rt.totalMemory() - rt.freeMemory();        // bytes in use now
    int depth = recurseDepth(0);                                 // stack frames until StackOverflowError
    return "max=" + (rt.maxMemory() > 0) + " used>0=" + (usedBefore > 0) + " depth>1000=" + (depth > 1000);                     // "max=true used>0=true depth>1000=true"
}
static int recurseDepth(int d) {                                 // deliberately unbounded recursion
    try { return recurseDepth(d + 1); }                          // one frame per call on this thread's stack
    catch (StackOverflowError e) { return d; }                   // an Error: catch only in demos like this
}
```

**Top traps**
- Saying "Java has no memory leaks": unreachable objects are collected, but reachable unused ones are not.
- `System.gc()` is only a hint; never rely on it (or on `finalize`, deprecated).
- `StackOverflowError` (deep recursion, per thread) vs `OutOfMemoryError` (heap, metaspace, native threads).

**Top 3 interview questions**
1. **Stack vs heap?** Stack: per thread, frames with locals and references, freed on return; heap: shared, all objects, freed by GC.
2. **How does the GC decide what to free?** It marks objects reachable from GC roots; everything else is garbage, cycles included.
3. **How do you investigate an OutOfMemoryError?** Capture a heap dump (`-XX:+HeapDumpOnOutOfMemoryError`), open it in a tool like Eclipse MAT, find the biggest retained sizes and the paths to GC roots; check GC logs.

📖 Full note: [Day 49](../day-49-jvm-memory-gc.md) · Practice: [Day 49 practice](../day-49-practice-problems.md)

## Day 50: Java I/O and NIO (streams vs readers, buffering, Files API, big files)
> **In one line:** byte streams move raw bytes, readers/writers move characters through a charset; buffer everything; prefer `java.nio.file.Files` for paths, and stream huge files line by line instead of reading them into memory.
>
> **Picture:** a bucket brigade: buffering passes full buckets instead of single cups.

**Summary**
- `InputStream`/`OutputStream` = bytes; `Reader`/`Writer` = chars; always specify the charset (`UTF_8`).
- `BufferedReader` reads 8 KB chunks; `Files.lines` and `Files.newBufferedReader` stream lazily (close them: try-with-resources).
- `Files.readAllLines`/`readString` load the whole file; `Files.walk` streams directories; NIO channels and buffers underpin it all.

**Must-know template**
```java
static Map<String, Long> countLevels(Path log) throws IOException { // stream a big log without loading it
    try (Stream<String> lines = Files.lines(log, StandardCharsets.UTF_8)) { // lazy; must be closed
        return lines.map(l -> l.split(" ", 3))                   // "time LEVEL message"
                    .filter(p -> p.length >= 2)                  // skip malformed lines
                    .collect(Collectors.groupingBy(p -> p[1], TreeMap::new, Collectors.counting())); // count per level
    }
}
static void copyBuffered(Path from, Path to) throws IOException { // manual buffered byte copy
    try (InputStream in = new BufferedInputStream(Files.newInputStream(from)); // buffered bytes in
         OutputStream out = new BufferedOutputStream(Files.newOutputStream(to))) { // buffered bytes out; closed in reverse order
        byte[] buf = new byte[8192]; int n;                      // 8 KB chunks
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);   // write only the bytes actually read
    }
}
```

**Top traps**
- `out.write(buf)` instead of `write(buf, 0, n)` writes leftover garbage on the last chunk.
- Not closing `Files.lines` leaks a file handle.
- Relying on the platform default charset (Java 18+ defaults to UTF-8, older versions don't).

**Top 3 interview questions**
1. **Byte streams vs character streams?** Bytes for binary data; chars for text, with a charset converting between bytes and chars.
2. **Why buffer?** Each unbuffered read/write can be a system call; buffering batches them into large chunks.
3. **How do you process a 10 GB log file?** Stream it line by line (`BufferedReader`/`Files.lines`), keep only aggregates in memory, and close it with try-with-resources.

📖 Full note: [Day 50](../day-50-java-io-nio.md) · Practice: [Day 50 practice](../day-50-practice-problems.md)

## Day 51: SOLID and Core Design Patterns (Singleton, Factory, Builder, Strategy, Observer, Decorator)
> **In one line:** SOLID keeps classes small and swappable (one reason to change, extend without editing, honest subtypes, small interfaces, depend on abstractions); the six patterns are named recipes for the most common object-design problems.
>
> **Picture:** LEGO: standard studs (interfaces) let you swap any brick without rebuilding the model.

**Summary**
- S: one reason to change; O: add behaviour with new classes, not edits; L: subtypes keep the parent's promises; I: small interfaces; D: depend on interfaces, inject them.
- Singleton: enum or the holder idiom (lazy, thread-safe, no locking); Builder for many optional parameters; Factory hides `new`.
- Strategy swaps an algorithm (often a lambda); Observer notifies listeners; Decorator wraps an object to add behaviour (like `BufferedReader` around a `Reader`).

**Must-know template**
```java
enum Config { INSTANCE; final Map<String, String> values = new HashMap<>(); } // simplest thread-safe singleton
static final class Lazy { private Lazy() {} private static final class Holder { static final Lazy I = new Lazy(); } static Lazy get() { return Holder.I; } } // holder idiom: created on first get()
interface Discount { long apply(long cents); }                   // Strategy (a functional interface)
static final class Order {                                       // built with a Builder
    final String id; final long cents; final Discount discount;  // immutable fields
    private Order(Builder b) { id = b.id; cents = b.cents; discount = b.discount; } // only the builder constructs
    long total() { return discount.apply(cents); }               // delegate to the strategy
    static final class Builder {                                 // fluent builder
        private String id; private long cents; private Discount discount = c -> c; // defaults
        Builder id(String v) { id = v; return this; }            // each setter returns the builder
        Builder cents(long v) { cents = v; return this; }        // chainable
        Builder discount(Discount d) { discount = d; return this; } // inject the strategy (D in SOLID)
        Order build() { if (id == null) throw new IllegalStateException("id required"); return new Order(this); } // validate once
    }
}
static final class EventBus {                                    // Observer
    private final List<Consumer<String>> listeners = new CopyOnWriteArrayList<>(); // safe to iterate while others subscribe
    void subscribe(Consumer<String> l) { listeners.add(l); }     // register
    void publish(String e) { listeners.forEach(l -> l.accept(e)); } // notify all
}
static Discount withCap(Discount inner, long minCents) { return c -> Math.max(minCents, inner.apply(c)); } // Decorator: wraps and adds behaviour
```

**Top traps**
- Double-checked locking without `volatile` (a half-built object can be seen).
- Square extends Rectangle with independent setters breaks Liskov.
- Pattern overuse: a lambda is often enough for Strategy, a static factory method for Factory.

**Top 3 interview questions**
1. **Best way to write a thread-safe singleton?** An `enum` (also safe against serialization and reflection) or the static holder idiom for lazy creation.
2. **Strategy vs Decorator?** Strategy swaps the algorithm inside one object; Decorator wraps an object with the same interface to add behaviour around it.
3. **Explain dependency inversion with an example.** `OrderService` depends on a `PaymentGateway` interface passed in the constructor, so tests can inject a fake and production a real gateway.

📖 Full note: [Day 51](../day-51-solid-design-patterns.md) · Practice: [Day 51 practice](../day-51-practice-problems.md)

## Day 52: Modern Java 17–21 (var, switch expressions, text blocks, records, sealed, patterns, virtual threads)
> **In one line:** newer Java removes boilerplate: `var`, arrow `switch` expressions, text blocks, records, sealed hierarchies with exhaustive pattern-matching `switch`, record patterns and virtual threads for cheap blocking concurrency.
>
> **Picture:** the same car with a modern dashboard: fewer knobs, and a warning light (a compile error) when you forget a case.

**Summary**
- `var` infers local types only (no fields, needs an initialiser); switch expressions yield values and don't fall through.
- Sealed interface + records + `switch` with type/record patterns = exhaustive without a `default` (a new subtype breaks compilation where it should).
- Virtual threads (Java 21): `Executors.newVirtualThreadPerTaskExecutor()`; great for blocking I/O, no help for CPU-bound work; avoid pinning with long `synchronized` blocking.

**Must-know template**
```java
sealed interface Shape permits Circle, Rect {}                   // closed hierarchy
record Circle(double r) implements Shape {}                      // records are implicitly final
record Rect(double w, double h) implements Shape {}              // data carrier
static double area(Shape s) {                                    // exhaustive: no default needed
    return switch (s) {                                          // switch expression
        case Circle(double r) -> Math.PI * r * r;                // record pattern deconstructs
        case Rect(double w, double h) when w == h -> w * w;      // guard: squares
        case Rect(double w, double h) -> w * h;                  // general rectangle
    };
}
static String describe(Object o) {                               // pattern matching for instanceof and switch
    if (o instanceof String s && !s.isBlank()) return "text " + s.length(); // binding variable s
    return switch (o) { case Integer i when i > 0 -> "positive"; case Integer i -> "int"; case null -> "null"; default -> "other"; }; // null handled explicitly
}
static int virtualThreads(int tasks) throws Exception {          // one cheap thread per task
    try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) { // close() waits for the tasks
        List<Future<Integer>> fs = new ArrayList<>();            // results
        for (int i = 0; i < tasks; i++) { int n = i; fs.add(ex.submit(() -> { Thread.sleep(10); return n; })); } // blocking is fine
        int sum = 0; for (Future<Integer> f : fs) sum += f.get(); return sum; // collect
    }
}
```

**Top traps**
- `var x = null;` or `var` on fields doesn't compile; `var list = new ArrayList<>()` infers `ArrayList<Object>`.
- Switch without a `case null` throws `NullPointerException` on null.
- A guarded case placed after an unguarded one for the same type is a "dominated" compile error.

**Top 3 interview questions**
1. **Why sealed classes?** To list every allowed subtype so the compiler can check switches for exhaustiveness and the domain stays closed.
2. **Virtual vs platform threads?** Virtual threads are cheap JVM-managed threads mounted on a few carrier threads; blocking unmounts them, so millions can wait on I/O.
3. **Switch statement vs switch expression?** The expression returns a value, uses `->` without fall-through and must be exhaustive.

📖 Full note: [Day 52](../day-52-modern-java.md) · Practice: [Day 52 practice](../day-52-practice-problems.md)

## Day 53: Unit Testing with JUnit 5 (Arrange-Act-Assert, assertions, parameterized tests, fakes)
> **In one line:** a unit test arranges inputs, acts once, and asserts the result; JUnit 5 gives `@Test`, `assertEquals(expected, actual)`, `assertThrows`, `@BeforeEach`, `@ParameterizedTest`; fakes and injected clocks keep tests fast and repeatable.
>
> **Picture:** a car's pre-flight checklist: each item checked the same way every time, and one failure names exactly what broke.

**Summary**
- AAA: arrange, act, assert; one behaviour per test with a descriptive name; `@BeforeEach` gives each test a fresh object (a new instance per test method).
- `assertEquals(expected, actual)` order matters for messages; `assertThrows` returns the exception to inspect; doubles need a delta.
- Inject dependencies (a `Clock`, a repository interface) so tests use fakes; avoid sleeps, real time and shared static state.

**Must-know template**
```java
static final class Check {                                       // a tiny stand-in for JUnit's Assertions (no jar needed)
    static void assertEquals(Object expected, Object actual) { if (!Objects.equals(expected, actual)) throw new AssertionError("expected <" + expected + "> but was <" + actual + ">"); } // same message shape as JUnit
    static <T extends Throwable> T assertThrows(Class<T> type, Runnable code) { // returns the exception for further checks
        try { code.run(); } catch (Throwable t) { if (type.isInstance(t)) return type.cast(t); throw new AssertionError("wrong exception: " + t); } // wrong type
        throw new AssertionError("expected " + type.getSimpleName() + " to be thrown"); // nothing thrown
    }
}
static final class Greeter {                                     // code under test, with an injected Clock
    private final Clock clock;                                   // dependency, not LocalTime.now() directly
    Greeter(Clock clock) { this.clock = clock; }                 // constructor injection
    String greet(String name) {                                  // behaviour to test
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name required"); // validation
        return (LocalTime.now(clock).getHour() < 12 ? "Good morning, " : "Good afternoon, ") + name; // time-dependent
    }
}
static int runGreeterTests() {                                   // what @Test methods would contain
    Clock nineAm = Clock.fixed(Instant.parse("2026-12-04T09:00:00Z"), ZoneOffset.UTC); // arrange: fixed time AND zone
    Check.assertEquals("Good morning, Vignesh", new Greeter(nineAm).greet("Vignesh")); // act + assert
    var e = Check.assertThrows(IllegalArgumentException.class, () -> new Greeter(nineAm).greet(" ")); // expected failure
    Check.assertEquals("name required", e.getMessage());         // inspect the exception
    return 3;                                                    // assertions passed
}
```

**Top traps**
- Swapping `assertEquals(actual, expected)`: the test still works but the failure message lies.
- `Clock.fixed` still has a zone: `LocalTime.now(clock)` depends on it.
- Tests that depend on each other's order or on shared static state (JUnit doesn't guarantee method order).

**Top 3 interview questions**
1. **What makes a good unit test?** Fast, isolated, repeatable, self-checking, one behaviour, clear name, AAA structure.
2. **How do you test code that uses the current time?** Inject a `java.time.Clock` and pass `Clock.fixed(...)` in tests.
3. **`@BeforeEach` vs `@BeforeAll`?** BeforeEach runs before every test (fresh state); BeforeAll runs once per class and must be static (unless per-class lifecycle).

📖 Full note: [Day 53](../day-53-unit-testing-junit5.md) · Practice: [Day 53 practice](../day-53-practice-problems.md)

## Every-corner checklist (run this on every answer you write)
> **In one line:** most interview bugs are the same dozen corner cases; say them out loud before you code and test them before you say "done".
>
> **Picture:** a pilot's walk-around: the same quick circle around the plane every time, however experienced the pilot is.

| Corner | Ask yourself | Days |
|---|---|---|
| Empty input | `n == 0`, `""`, `null`, empty tree or graph? | 10, 13, 21, 22 |
| One element | Does the loop or window still work with `n == 1`? | 10, 14, 15, 20 |
| Duplicates | Equal values: `<` or `<=`? Skip duplicate results? | 14, 19, 20, 31 |
| Negatives and zero | Negative numbers, `%` of negatives, zero weights or sizes? | 2, 16, 27, 41 |
| Overflow | `int` sums, `mid`, `a * b`, `Integer.MIN_VALUE` negation, `MAX_VALUE + 1`? | 2, 18, 20, 28, 41 |
| Off-by-one | Inclusive or exclusive bounds, `i - 1` vs `i` in DP tables? | 10, 20, 29 |
| Cycles | Visited sets, cycle detection, self-loops? | 21, 25, 26, 33 |
| Disconnected | Loop over every start vertex, not only vertex 0? | 25, 26, 33, 37 |
| Mutation | Changing a collection while iterating, mutating a key or a caller's array? | 12, 44, 47 |
| Equality | `==` vs `equals`, `equals` without `hashCode`, `Integer` cache? | 5, 9, 44 |
| Resources | Streams and files closed, executors shut down? | 42, 48, 50 |
| Concurrency | Shared mutable state guarded, check-then-act atomic? | 48 |
| Time and zones | Injected `Clock`, explicit zone and charset? | 50, 53 |

Before saying "done": state the time and space complexity, walk one normal example and one corner case through the code, and name the trade-off you made.

## The night before
> **In one line:** don't learn anything new; reread the summaries and traps, retype five templates from memory, and sleep.
>
> **Picture:** an athlete's taper week: lighter sessions so you arrive fresh, not exhausted.

1. Read every **Summary** and **Top traps** block above (about an hour).
2. Retype from memory, then compare: binary search lower bound (Day 20), BFS (Day 25), Dijkstra (Day 27), coin change (Day 28), union-find (Day 33).
3. Answer the **Top 3 interview questions** for Days 44, 46, 48, 49 and 51 out loud; those come up in almost every Java interview.
4. Skim [weak-spots.md](weak-spots.md) for anything still marked weak.
5. Stop by 10 PM.
