# Day 52: Modern Java 17–21 (var, switch expressions, text blocks, records, sealed classes, pattern matching, record patterns, virtual threads)

**Goal:** know the language features added between Java 10 and Java 21 well enough to use them in real code, read them in code reviews, and explain the corner cases in an interview: what the compiler checks, what it generates, and what still bites at run time. Everything below was compiled and run on JDK 21.0.13 on this box.

---

## 1. Simple explanation
> **In one line:** modern Java removes boilerplate (`var`, records, text blocks, arrow `switch`), lets the compiler prove more about your types (sealed classes, exhaustive `switch`, pattern matching), and makes "one thread per request" cheap again (virtual threads).
>
> **Picture:** the same old car, but with power steering, parking sensors and a hybrid engine: you still drive it the same way, it just does more of the boring and dangerous work for you.

Before and after, in one look:

```java
// Java 8 style                                                     
Object o = load();                                                     // some value of unknown type
if (o instanceof Order) {                                              // check the type...
    Order order = (Order) o;                                           // ...then cast it by hand
    String label;                                                      // assigned in every branch below
    switch (order.status()) {                                          // statement switch
        case NEW: label = "new"; break;                                // forget a break and you fall through
        case PAID: label = "paid"; break;                              // repeated assignment
        default: label = "other";                                      // needed even if all cases are listed
    }
}

// Java 21 style
if (load() instanceof Order(var id, var status, var amount)) {         // test, cast and unpack in one step
    var label = switch (status) { case NEW -> "new"; case PAID -> "paid"; case SHIPPED -> "shipped"; }; // an expression, exhaustive, no breaks
}
```

| Feature | Final in | What it gives you |
|---|---|---|
| `var` for local variables | 10 (lambda parameters: 11) | the compiler infers the type; less noise |
| `switch` expressions, `->` labels, `yield` | 14 | a switch that returns a value, no fall-through, checked for exhaustiveness |
| Text blocks `"""` | 15 | multi-line strings (SQL, JSON, XML) without `\n` and `+` |
| Records | 16 | immutable data carriers with constructor, accessors, `equals`, `hashCode`, `toString` |
| Pattern matching for `instanceof` | 16 | `if (o instanceof String s)`: test and bind in one step |
| Sealed classes and interfaces | 17 | a closed list of subtypes that the compiler knows |
| Pattern matching for `switch` | 21 | `case Circle c ->`, guards with `when`, `case null` |
| Record patterns | 21 | `case Rect(double w, double h) ->`: deconstruct, even nested |
| Virtual threads | 21 | millions of cheap threads for blocking I/O code |
| Sequenced collections | 21 | `getFirst()`, `getLast()`, `reversed()` on lists, deques, linked sets and maps |

**LTS releases** (long-term support, what servers actually run): 8, 11, 17, 21 (and 25 in September 2025). Features from 17 and 21 are what interviewers ask about today.

## 2. Key definitions
> **In one line:** the words used in this note, each in one sentence.
>
> **Picture:** a glossary at the start of a manual: read it once, come back when a word is unfamiliar.

- **Type inference:** the compiler works out a type from the code instead of you writing it (`var x = 5` → `int`).
- **Switch expression:** a `switch` that produces a value (`int n = switch (...) { ... };`).
- **Exhaustive:** every possible input value is covered by some case; the compiler checks this for switch expressions and pattern switches.
- **`yield`:** returns a value from a block inside a switch expression (`case X -> { log(); yield 1; }`).
- **Text block:** a string literal between `"""` delimiters that can span lines; the compiler strips the common indentation.
- **Record:** a `final` class whose state is a fixed list of components; Java generates the boilerplate.
- **Sealed type:** a class or interface that lists (`permits`) exactly which classes may extend or implement it.
- **Pattern:** a test plus bindings, such as `String s` (a type pattern) or `Point(int x, int y)` (a record pattern).
- **Binding variable:** the variable a pattern introduces (`s`, `x`, `y`), in scope only where the match is certain.
- **Guard:** a `when` condition after a case pattern (`case Integer i when i > 10 ->`).
- **Dominance:** a case label that can never match because an earlier one always matches first (a compile error).
- **Virtual thread:** a `Thread` managed by the JVM rather than the OS, mounted on a small pool of **carrier** (platform) threads only while it runs.
- **Pinning:** a virtual thread that can't unmount from its carrier while it blocks (in Java 21: inside `synchronized` or native code).
- **Preview feature:** a finished-looking feature that needs `--enable-preview` and may still change (in Java 21: unnamed `_` variables, string templates, structured concurrency, scoped values).

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Boilerplate** | Code you write again and again that says nothing new | getters, `equals`, `hashCode` by hand |
| **Static type** | The type the compiler knows for a variable; it never changes while the program runs | `var n = 5;` is an `int` forever |
| **Initialiser** | The value on the right of `=` when a variable is declared | `= new ArrayList<String>()` |
| **Diamond `<>`** | Asking the compiler to guess the type arguments of `new` | `new ArrayList<>()` |
| **Intersection type** | A type that is several types at once, which you can't write by hand | `Serializable & Comparable<…>` |
| **Conditional operator** | `a ? b : c`; its type comes from both branches | `yes ? 1 : 2.0` is a `double` |
| **Unboxing** | Turning an `Integer` back into an `int`; `null` can't be unboxed (NPE) | `int x = (Integer) null;` |
| **Fall-through** | An old `case` running on into the next one because `break` is missing | `case NEW: p = 1;` then `case PAID:` |
| **Arrow label** | `case X ->`: runs only its own right side | `case NEW -> 1;` |
| **`MatchException`** | What an exhaustive switch throws when a value appears that didn't exist when it was compiled | a new enum constant, old class file |
| **Delimiter** | The marks that start and end something | `"""` around a text block |
| **Escape sequence** | A backslash code inside a string that stands for another character | `\n`, `\t`, `\s` |
| **Interned string** | One shared `String` object for every identical constant in the program | `"a\nb\n" == """`…`"""` |
| **Component (record)** | One of the values listed in a record's header | `x` and `y` in `record Point(int x, int y)` |
| **Accessor** | The method a record generates to read a component | `p.x()` |
| **Canonical / compact constructor** | The constructor taking all components; the compact form has no parameter list and only checks or adjusts | `Money { if (cents < 0) throw …; }` |
| **Permitted subclass** | A class named in a sealed type's `permits` list | `Card` in `permits Card, Cash` |
| **Algebraic data type** | A type that is "exactly one of these shapes", each with fixed fields | sealed `Shape` = `Circle` or `Rect` |
| **Type pattern** | A test plus a new variable: `String s` | `o instanceof String s` |
| **Record pattern** | A pattern that takes a record apart: `Point(var x, var y)` | `case Point(var x, var y) ->` |
| **Flow scoping** | A binding exists only where the compiler can prove the match succeeded | after `if (!(o instanceof String s)) return;` |
| **Total pattern** | A pattern that matches every non-null value of the selector's type | `case Object o` |
| **`invokedynamic`** | A bytecode that asks a bootstrap method, once, how to do something | a pattern switch calls `SwitchBootstraps.typeSwitch` |
| **Carrier thread** | The platform thread a virtual thread runs on for a while | `ForkJoinPool-1-worker-1` |
| **Mount / unmount** | Put a virtual thread on a carrier / take it off while it waits | it unmounts during `Thread.sleep` |
| **Continuation** | A saved "where I was" (the stack frames) that can be resumed later | how a virtual thread is parked on the heap |
| **Semaphore** | A counter of permits: take one before using a resource, give it back after | `new Semaphore(50)` around DB calls |
| **Sequenced collection** | A collection with a defined first and last element (Java 21) | `list.getFirst()`, `set.reversed()` |
| **View** | A live window onto another collection; changes go both ways | `list.reversed()` |
| **LTS** | Long-term support: a Java release that gets updates for years | 17, 21, 25 |

## 3. `var`: local variable type inference
> **In one line:** `var` lets the compiler infer the static type of a local variable from its initialiser; the type is still fixed at compile time (Java stays statically typed), you just don't write it.
>
> **Picture:** a form that fills in "nationality" automatically from your passport: the field still has one value, you just didn't type it.

```java
var count = 10;                                                        // int
var total = 10L;                                                       // long (the literal decides)
var names = new ArrayList<String>();                                   // ArrayList<String>, not List<String>
var entries = map.entrySet();                                          // Set<Map.Entry<String, List<Order>>>: the big win
for (var e : entries) System.out.println(e.getKey());                  // in for-each loops too
try (var in = Files.newBufferedReader(path)) { in.readLine(); }        // and in try-with-resources
BiFunction<Integer, Integer, Integer> add = (var a, var b) -> a + b;   // Java 11: lets you annotate lambda parameters
```

**Dry run: what does the compiler infer?**

| Code | Inferred type | Why |
|---|---|---|
| `var a = 1;` | `int` | the literal's type |
| `var b = 'c';` | `char` | not `String` |
| `var c = 1.0f;` | `float` | the suffix decides |
| `var list = new ArrayList<>();` | `ArrayList<Object>` | the diamond has nothing to infer from (section 13 adds `1` and `"x"` to it) |
| `var l = List.of(1, "a");` | `List<Serializable & Comparable<…> & Constable & ConstantDesc>` (as jshell's `/vars` prints it) | an intersection type you couldn't even write |
| `var x = cond ? 1 : 2.0;` | `double` | numeric promotion in the conditional |
| `var n = null;` | compile error | "cannot infer type for local variable n" |

**Where `var` is NOT allowed:** fields, method parameters, return types, `catch` parameters, without an initialiser (`var x;`), with `null`, with an array initialiser (`var a = {1, 2};`), with a lambda or method reference alone (`var f = () -> 1;`: a lambda needs a target type).

**Corners:**
- **`var` is not a keyword** but a *reserved type name*: `var var = 1;` compiles; a class named `var` doesn't.
- **The declared type is the concrete class.** `var names = new ArrayList<String>()` means you can't later assign a `LinkedList` to it; usually fine for locals.
- **Readability rule:** use `var` when the type is obvious from the right-hand side (`new`, a well-named factory) or long and noisy; avoid it when the reader would have to guess (`var result = process(input);`).
- **Generics and `var`:** `var list = new ArrayList<>()` silently becomes `ArrayList<Object>`: always give the type argument with `var`.

## 4. Switch expressions: arrows, `yield` and exhaustiveness
> **In one line:** the arrow form `case X ->` never falls through, a `switch` can now be an expression that returns a value, and the compiler refuses to compile a switch expression that doesn't cover every possible value.
>
> **Picture:** a vending machine: every button gives exactly one product, and the machine won't be sold until every button has something behind it.

```java
enum Status { NEW, PAID, SHIPPED, CANCELLED }                          // a closed set of values
int priority = switch (status) {                                       // the whole switch is a value
    case NEW, PAID -> 1;                                               // several labels, comma-separated
    case SHIPPED -> 2;                                                 // no break needed, no fall-through
    case CANCELLED -> {                                                // a block when you need statements
        audit.log("cancelled order");                                  // side effect
        yield 0;                                                       // yield is the block's result
    }
};                                                                     // no default: all 4 constants are covered
String size = switch (code) { case "S" -> "small"; case "M" -> "medium"; default -> "unknown"; }; // Strings need a default
```

**Dry run: old fall-through vs arrow**, with `status = NEW`

| Old style | Executes | New style | Executes |
|---|---|---|---|
| `case NEW: p = 1;` (no break) | `p = 1` | `case NEW -> 1;` | result 1, done |
| `case PAID: p = 2; break;` | `p = 2` (fell through!), break | `case PAID -> 2;` | (skipped) |
| final value | **2** (bug) | final value | **1** |

**Corners:**
- **Exhaustiveness:** a switch *expression* (and any switch with patterns) must cover all values. For enums and sealed types, listing every constant or subtype is enough, no `default`. For `int`/`String`, you need `default`. The error reads "the switch expression does not cover all possible input values".
- **If a new enum constant appears at run time** (the enum was recompiled, your class wasn't), an exhaustive switch without `default` throws `MatchException` (Java 21; checked on this box by recompiling only the enum). A `default` hides new constants silently; leaving it out lets the compiler tell you when the enum changes.
- **`null`:** a switch on a `null` reference throws `NullPointerException` unless it has a `case null` label (Java 21; allowed on any reference-type switch, including String and enum switches). A String switch's NPE message names `String.hashCode()`, because string switches are compiled to a switch on `hashCode()` plus `equals`.
- **Old and new labels can't be mixed** in one switch (`case A:` and `case B ->`).
- **`yield` vs `return`:** `return` inside a switch expression is a compile error; `yield` gives the value. The colon form can also be an expression with `yield` (rarely useful).
- **Statement switches with arrows** don't need to be exhaustive (unless they use patterns or `null`); expressions do.

## 5. Text blocks: multi-line strings
> **In one line:** a text block starts with `"""` and a line break, ends with `"""`, keeps the line breaks, and removes the indentation that is common to all lines (including the line of the closing `"""`).
>
> **Picture:** cutting a block of text out of a page with a ruler placed at the leftmost letter: everything to the left of the ruler is margin and goes away.

```java
// a SQL query written as a text block (no comments inside the quotes)
String sql = """
    SELECT id, amount
    FROM orders
    WHERE status = 'PAID'
    """;                                                               // "SELECT id, amount\nFROM orders\nWHERE status = 'PAID'\n"
// a JSON template whose closing delimiter sits on the last content line
String json = """
    {"id": %d, "name": "%s"}""".formatted(7, "Asha");                  // closing """ on the same line: no final newline
```

**Dry run: how the indentation is stripped** (dots are spaces)

| Line in the source | Leading spaces | After stripping 8 |
|---|---|---|
| `............a` | 12 | `....a` |
| `............b` | 12 | `....b` |
| `........"""` (closing delimiter on its own line) | 8 ← the minimum | (ends the block after `b\n`) |
| **Result** | | `"....a\n....b\n"`, exactly what section 13 prints |

The algorithm (JLS 3.10.6): split into lines, find the smallest indentation over non-blank lines **and** the closing-delimiter line, remove that much from each line, strip trailing spaces on every line, then interpret escapes.

| Escape | Meaning | Use |
|---|---|---|
| `\` at the end of a line | join with the next line (no newline) | long one-line strings split for readability |
| `\s` | one space that is never stripped | keep a trailing space |
| `\"""` | a literal `"""` | quotes inside |
| `\n`, `\t` | as usual | rarely needed |

**Corners:**
- **The opening `"""` must be followed by a line break**; `"""abc"""` doesn't compile.
- **Tabs vs spaces:** each counts as one whitespace character. Mixing them gives surprising indentation. Use spaces.
- **Line endings are always `\n`**, even if the source file uses `\r\n`.
- **Trailing spaces are removed** (editors often add them invisibly): use `\s` when one matters.
- **Text blocks are just `String`s** (same type, same interning of constants). Use `formatted()` for values; never build SQL from user input this way: still use `PreparedStatement` parameters.

## 6. Records (a quick recap) and sealed types
> **In one line:** a record is a transparent, immutable data carrier, and a sealed interface fixes the list of its implementations, so together they model "a value is exactly one of these shapes", which the compiler can check.
>
> **Picture:** a set of official forms: each form has fixed fields (record), and the office accepts only these three kinds of form (sealed).

```java
public record Money(long cents, String currency) {                     // components -> private final fields + accessors
    public Money {                                                     // compact constructor: validation, no field assignments
        if (cents < 0) throw new IllegalArgumentException("negative");  // reject invalid state
        Objects.requireNonNull(currency);                              // fields are assigned after this body
    }
    public Money plus(Money o) { return new Money(cents + o.cents, currency); } // "withers" return new records
}

public sealed interface Payment permits Card, Upi, Cash { }            // only these three may implement it
public record Card(String last4, Money amount) implements Payment { }  // records are implicitly final
public record Upi(String vpa, Money amount) implements Payment { }     // another permitted subtype
public non-sealed class Cash implements Payment { }                    // non-sealed: anyone may extend Cash
```

| Modifier on a permitted subclass | Meaning |
|---|---|
| `final` (records and enums are implicitly final) | the hierarchy stops here |
| `sealed ... permits ...` | it continues, but again only with listed classes |
| `non-sealed` | open again: anyone may extend this branch |

**Corners:**
- **Every permitted subclass must say one of `final`, `sealed` or `non-sealed`** (records are already final), and must extend the sealed type directly.
- **Same module or package:** permitted subclasses must be in the same module (or, without modules, the same package). If they're in the same file, `permits` can be omitted.
- **Sealed ≠ final:** the sealed type itself can have many subclasses; it just controls which.
- **The class file records the list** in a `PermittedSubclasses` attribute (`javap -v` shows it), and the JVM enforces it: a class not in the list can't be loaded as a subclass.
- **Records recap:** implicitly `final`, can't extend classes (they extend `java.lang.Record`), can implement interfaces, can have static fields and methods, and instance methods, but no extra instance fields. Arrays and mutable lists inside records break immutability unless copied (`List.copyOf`).
- **Sealed + records = algebraic data types.** "A payment is a Card, a Upi or Cash" becomes a type the compiler knows completely, which is what makes the exhaustive switches of sections 8 and 9 possible.

## 7. Pattern matching for `instanceof`
> **In one line:** `o instanceof String s` tests the type and, if it matches, gives you `s` already cast; `s` exists only where the compiler can prove the test succeeded ("flow scoping").
>
> **Picture:** a bouncer who checks your ID and hands you a wristband at the same time: past the door, you're known to be over 18 without anyone checking again.

```java
if (obj instanceof String s && !s.isBlank()) {                         // s is usable on the right of && (only evaluated if matched)
    System.out.println(s.strip());                                     // and inside the if
}
if (!(obj instanceof Order order)) {                                   // negated test...
    throw new IllegalArgumentException("not an order");                // ...the if-branch always leaves
}
process(order);                                                        // so order is in scope AFTER the if
@Override public boolean equals(Object o) {                            // the classic use: equals in one line
    return o instanceof Money m && cents == m.cents && currency.equals(m.currency); // test, cast, compare
}
```

**Dry run: where is the binding `s` in scope?**

| Code | `s` in scope? | Why |
|---|---|---|
| `if (o instanceof String s) { HERE }` | yes | inside the true branch the match is certain |
| `if (o instanceof String s) { } else { HERE }` | no | here the match failed |
| `o instanceof String s && HERE` | yes | `&&` evaluates the right side only after a match |
| `o instanceof String s \|\| HERE` | no (compile error) | the right side runs only when the match failed |
| `if (!(o instanceof String s)) return; HERE` | yes | the only way to reach HERE is a successful match |
| `while (!(o instanceof String s)) { o = next(); } HERE` | yes | the loop exits only on a match |

**Corners:**
- **`null instanceof X` is always false** (section 9's demo prints it), so a pattern never binds `null`; no NPE either.
- **A binding can shadow nothing:** it can't reuse the name of a local variable already in scope, but it can shadow a field (careful: `if (o instanceof Point x)` inside a class with a field `x`).
- **Bindings are not final by default** (you could reassign `s`); don't.
- **Compile-time check:** `"abc" instanceof Integer i` is an error: a String can never be an Integer. Since Java 21, a pattern that always matches is allowed (`str instanceof CharSequence cs` where `str` is a `String`); with `--release 17` the same line fails with "unconditional patterns in instanceof are not supported" (both checked on this box).

## 8. Pattern matching for `switch`
> **In one line:** since Java 21, `case` labels can be type patterns and record patterns with optional `when` guards, `null` can be a case, and the compiler checks that the cases are exhaustive and that no case is hidden behind an earlier one.
>
> **Picture:** a mail-sorting machine: the parcel goes down the first chute whose rule matches ("heavy parcels to Delhi", then "any parcel to Delhi", then "anything else"), and the machine refuses a rule list where a chute can never be reached.

```java
static String describe(Object o) {                                     // any object
    return switch (o) {  // a switch expression on o: its value is returned
        case null -> "nothing";                                        // without this: NullPointerException
        case Integer i when i > 1_000 -> "big number " + i;            // guarded pattern: checked first
        case Integer i -> "number " + i;                               // unguarded: the rest of the Integers
        case String s when s.isBlank() -> "blank text";                // a guard can call methods
        case String s -> "text of length " + s.length();               // all other Strings
        case int[] arr -> "array of " + arr.length;                    // arrays work too
        default -> "something else: " + o.getClass().getSimpleName();  // needed: Object has unlimited subtypes
    };
}
static double area(Shape s) {                                          // Shape is sealed: Circle, Square, Rect
    return switch (s) {                                                // no default needed: all subtypes listed
        case Circle c -> Math.PI * c.r() * c.r();                      // type pattern
        case Square q -> q.side() * q.side();                          // type pattern
        case Rect(double w, double h) -> w * h;                        // record pattern (section 9)
    };                                                                 // add a 4th Shape and this stops compiling
}
```

**Dry run: `describe(...)` tries the cases top to bottom**

| Input | `case null` | `Integer i when i > 1000` | `Integer i` | `String s when blank` | `String s` | Result |
|---|---|---|---|---|---|---|
| `5000` | no | **yes** | | | | `big number 5000` |
| `42` | no | type ok, guard false | **yes** | | | `number 42` |
| `"  "` | no | no | no | **yes** | | `blank text` |
| `"hi"` | no | no | no | guard false | **yes** | `text of length 2` |
| `null` | **yes** | | | | | `nothing` |
| `2.5` | no | no | no | no | no | `something else: Double` |

**Corners:**
- **Order matters, and the compiler checks it.** `case CharSequence cs` before `case String s` is a compile error: "this case label is dominated by a preceding case label". A guarded case may come before the unguarded one of the same type, not after.
- **Exhaustiveness:** a pattern switch must cover every value: `default`, a total pattern (`case Object o`), or all permitted subtypes of a sealed type. The error is the same as in section 4.
- **`null`:** without `case null`, a pattern switch throws NPE on null (as old switches did). `case null, default ->` handles both in one label.
- **Guards** must be side-effect free in spirit; they run in order and may run for several cases.
- **Primitive selectors:** in Java 21, pattern labels need a reference-type selector; `switch (intValue)` still uses constant labels. (Primitive patterns are a later preview feature.)
- **How it's compiled:** `javac` emits one `invokedynamic` to `SwitchBootstraps.typeSwitch`, which returns the index of the first matching case label, then a normal `tableswitch` on that index (checked with `javap -c` on this box). Guards that fail make it re-run from the next index.
- **Instead of the Visitor pattern:** sealed types plus pattern switches let you add operations (`area`, `perimeter`, `toSvg`) as plain methods, and the compiler tells you every switch to update when a new subtype appears.

## 9. Record patterns: deconstruct in one step
> **In one line:** a record pattern like `Point(int x, int y)` matches a record and binds its components, and patterns can be nested to reach deep into a structure; final in Java 21.
>
> **Picture:** unpacking a parcel and the boxes inside it in one move, with each item landing in a labelled tray.

```java
record Point(int x, int y) { }                                         // a simple record
record Line(Point from, Point to) { }                                  // records inside a record
static String where(Object o) {  // record patterns on any object
    return switch (o) {  // a switch expression on o: its value is returned
        case Point(int x, int y) when x == 0 && y == 0 -> "origin";     // deconstruct + guard
        case Point(var x, var y) -> "point " + x + "," + y;            // var infers int
        case Line(Point(var x1, var y1), Point to) -> "line from " + x1 + "," + y1 + " to " + to; // nested pattern
        default -> "unknown";                                          // anything else
    };
}
if (obj instanceof Line(Point(var x1, var y1), Point(var x2, var y2))) { // works with instanceof too
    double len = Math.hypot(x2 - x1, y2 - y1);                         // all four numbers, no accessor calls
}
```

**Corners:**
- **`null` components:** a nested *record* pattern never matches `null` (`Line(null, p)` doesn't match `Line(Point(var x, var y), …)`), but a nested *type* pattern that covers the whole component type does (`Point to` matches a `null` `to`). Section 13 shows both.
- **Types must match the components** (or be `var`); the number of patterns must equal the number of components.
- **Generic records:** `case Box<String>(var s)` or `instanceof Box<?>(String s)`; the compiler infers what it can.
- **The accessors are called** to get the components: a record that overrides an accessor (for example to copy a list) runs that code during matching.
- **Unnamed patterns `_`** (`case Point(var x, _)`) are a **preview** feature in Java 21 ("unnamed variables are a preview feature and are disabled by default"); final in Java 22. On 21 production code, name the unused component.

## 10. Virtual threads: one thread per request, cheap again
> **In one line:** a virtual thread is a real `java.lang.Thread` that the JVM schedules onto a few carrier (OS) threads; when it blocks on I/O, sleep or a lock, it unmounts and frees the carrier, so you can run hundreds of thousands of blocking tasks with plain, simple code.
>
> **Picture:** restaurant tables and waiters. Platform threads are one waiter per table, standing idle while the guests read the menu. Virtual threads are a few waiters serving many tables: whenever a table is "waiting" (reading the menu = blocked on I/O), the waiter goes to another table.

```java
Thread t = Thread.ofVirtual().name("order-", 0).start(() -> handle(req)); // start one virtual thread
Thread.startVirtualThread(() -> handle(req));                          // shorthand
try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) { // one NEW virtual thread per task
    for (Request r : requests) ex.submit(() -> handle(r));             // 10,000 tasks = 10,000 threads, fine
}                                                                      // close() waits for all tasks (Java 19+)
boolean v = Thread.currentThread().isVirtual();                        // true inside
// Spring Boot 3.2+: spring.threads.virtual.enabled=true serves requests on virtual threads
```

| | Platform thread | Virtual thread |
|---|---|---|
| Backed by | one OS thread for its whole life | a carrier thread only while running |
| Stack | fixed reservation (default 1 MB on Linux x64 here, Day 49) | grows on the heap, starts at a few hundred bytes |
| Creating one | ~tens of µs, needs a kernel thread | ~1 µs, just an object |
| How many | thousands | millions |
| Pool them? | yes (expensive) | **no**: create one per task |
| Scheduler | the OS | a `ForkJoinPool` with one carrier per CPU core by default |
| Good for | CPU-bound work, long-lived threads | blocking I/O: HTTP calls, JDBC, files, sleeps |

**Dry run: 2 carriers, 4 virtual threads**, each "compute 1 ms → database call 10 ms → compute 1 ms"

| Time (ms) | Carrier 1 | Carrier 2 | Waiting on I/O (unmounted) |
|---|---|---|---|
| 0–1 | V1 computes | V2 computes | |
| 1 | V1 blocks → unmounts | V2 blocks → unmounts | V1, V2 |
| 1–2 | V3 computes | V4 computes | V1, V2 |
| 2 | V3 blocks → unmounts | V4 blocks → unmounts | V1–V4 (both carriers idle, no OS thread wasted) |
| 11–12 | V1's reply arrived → V1 mounts, computes | V2 mounts, computes | V3, V4 |
| 12 | V1 done; V3's reply arrives → V3 mounts | V2 done; V4 mounts | |
| 12–13 | V3 computes | V4 computes | |
| 13 | V3 done | V4 done | all four finished |

Two OS threads finished four 12 ms requests in ~13 ms; with a pool of 2 platform threads it would take ~24 ms, because each thread would sit idle for 10 ms per request.

**How it works underneath:** a virtual thread is a `Continuation` (its stack frames, saved on the heap) plus a scheduler. Blocking calls in the JDK (`Socket` reads, `Thread.sleep`, `LockSupport.park`, `BlockingQueue.take`, JDBC drivers built on these) check "am I virtual?" and, if so, **yield**: the frames are copied to the heap, the carrier picks up another virtual thread, and when the I/O completes the thread is scheduled again, possibly on a different carrier. The thread's `toString` shows its current carrier: `VirtualThread[#20]/runnable@ForkJoinPool-1-worker-1` (section 13).

## 11. Virtual-thread pitfalls: pinning, ThreadLocals and limits
> **In one line:** virtual threads speed up *waiting*, not *computing*; in Java 21 they get stuck to their carrier inside `synchronized`, they multiply ThreadLocal memory, and they remove the natural limit that a thread pool used to give you.
>
> **Picture:** the waiters again: if a guest grabs the waiter's sleeve while reading the menu (`synchronized` + blocking), that waiter can't serve anyone else until the guest lets go.

| Pitfall | What happens | Fix |
|---|---|---|
| **Pinning: blocking inside `synchronized`** (Java 21–23) | the virtual thread can't unmount; the carrier is blocked too. Section 13: 64 tasks sleeping 100 ms inside `synchronized` took ~800 ms on 8 carriers, vs ~100 ms with `ReentrantLock` | use `ReentrantLock` around blocking code; find cases with `-Djdk.tracePinnedThreads=short` (prints `reason:MONITOR`) or the JFR event `jdk.VirtualThreadPinned`; JDK 24 (JEP 491) removes this limitation |
| **Pinning in native code** | a JNI call or a native frame on the stack can't be unmounted | rarely matters; keep native calls short |
| **CPU-bound work** | no waiting means nothing to gain; you still have only as many carriers as cores | use a platform pool sized to the cores (or parallel streams) |
| **Pooling virtual threads** | defeats the purpose and keeps the old limits | one new virtual thread per task |
| **Unlimited concurrency** | 100,000 virtual threads can open 100,000 DB connections and flood a downstream service | limit the *resource*, not the threads: a `Semaphore`, the connection pool's size, a rate limiter |
| **ThreadLocal caches** | one cached object per thread × a million threads = memory blow-up (Day 49 ThreadLocal leaks) | don't cache expensive objects in ThreadLocals; scoped values (preview in 21) are the future replacement |
| **Thread dumps** | `jstack` doesn't list thousands of virtual threads | `jcmd <pid> Thread.dump_to_file -format=json out.json` |
| **Long-running loops without blocking** | a virtual thread computing for seconds never yields its carrier | split the work or move it to a platform pool |

**Corners:**
- **Virtual threads are always daemon threads** and have normal priority; `setDaemon(false)` throws.
- **`ExecutorService` is `AutoCloseable` since Java 19**; `close()` waits for submitted tasks, which makes try-with-resources the natural scope.
- **Structured concurrency** (`StructuredTaskScope`, preview in 21) is the planned way to fork and join subtasks with cancellation; on 21 production code use `CompletableFuture` or plain futures.
- **WildFly / Jakarta EE:** request threads come from the server's own pools (Undertow worker threads, EJB pools); turning on virtual threads is a server feature, not something an application does by creating threads. In plain Java services and Spring Boot 3.2+, it's one setting.

## 12. Smaller features you'll meet every day (Java 11–21)
> **In one line:** a handful of small API additions that make everyday code shorter and error messages clearer.
>
> **Picture:** the new shortcuts in an app you've used for years: nothing dramatic, but you use them every day once you know them.

| Feature | Since | Example |
|---|---|---|
| Helpful NullPointerException messages | 14 (on by default 15) | `Cannot invoke "String.length()" because "<local1>" is null`; compile with `-g` to see real variable names instead of `<local1>` |
| `String` methods | 11–15 | `isBlank()`, `strip()` (Unicode-aware `trim`), `lines()`, `repeat(3)`, `formatted(...)`, `indent(n)`, `stripIndent()` |
| `Stream.toList()` | 16 | an **unmodifiable** list (unlike `collect(Collectors.toList())`, which happens to be an `ArrayList`) |
| `Collectors.teeing`, `Stream.mapMulti` | 12, 16 | two collectors at once; flexible flatMap |
| Sequenced collections | 21 | `list.getFirst()`, `getLast()`, `reversed()`; `LinkedHashMap.firstEntry()`, `putFirst`, `pollLastEntry()` |
| `Math.clamp(v, lo, hi)` | 21 | `Math.clamp(15, 0, 10)` = 10 |
| `StringBuilder.repeat`, `Character.isEmoji` | 21 | small conveniences |
| `HttpClient` | 11 | a modern HTTP/2 client with sync and async APIs |
| `Files.readString` / `writeString`, `Path.of` | 11 | Day 50 |
| Single-file programs: `java Main.java` | 11 | run a source file without `javac` |
| `record`, `enum`, `interface` declared locally inside a method | 16 | small helper types next to their use |
| Default charset UTF-8 | 18 | Day 50 |
| `Object.finalize` deprecated for removal, Security Manager deprecated | 18, 17 | use `Cleaner` / try-with-resources |

**Preview in Java 21 (need `--enable-preview`, don't use in production):** unnamed patterns and variables `_` (final in 22), string templates (later withdrawn), unnamed classes and instance `main` methods, structured concurrency, scoped values.

## 13. How it works inside: every feature, run on JDK 21
> **In one line:** the program below proves sections 3 to 12 on the real JVM: inferred types, the fall-through bug vs arrows, text-block stripping, a sealed hierarchy seen through reflection, the pattern-switch dry run, record patterns with `null` components, flow scoping, a helpful NPE, virtual threads (10,000 sleeping tasks, pinning vs `ReentrantLock`) and sequenced collections.
>
> **Picture:** a car's test drive after reading the brochure: every promised feature, tried once on the road.

What happens underneath:
- **`var`, records, sealed types, text blocks and switch expressions are compile-time features:** the class files look like hand-written code (a text block is an ordinary string constant; a record is a final class with generated methods; a sealed interface carries a `PermittedSubclasses` attribute).
- **Pattern switches** compile to `invokedynamic SwitchBootstraps.typeSwitch` plus a `tableswitch` (checked with `javap -c` on this box).
- **Virtual threads are a run-time feature:** the JDK's blocking methods detect a virtual thread and unmount it from its carrier (a `ForkJoinPool` worker).

```java
import java.util.*;                                                  // List, ArrayList, LinkedHashMap
import java.util.concurrent.*;                                       // executors
import java.util.concurrent.locks.*;                                 // ReentrantLock

public class ModernInside {  // runs every modern feature on the real JVM
    sealed interface Shape permits Circle, Square, Rect { }          // a closed hierarchy
    record Circle(double r) implements Shape { }                     // permitted subtype 1
    record Square(double side) implements Shape { }                  // permitted subtype 2
    record Rect(double w, double h) implements Shape { }             // permitted subtype 3
    record Point(int x, int y) { }                                   // for record patterns
    record Line(Point from, Point to) { }                            // nested records
    record Customer(String name) { }                                 // for the helpful NPE
    record Order(String id, Customer customer) { }                   // customer may be null
    enum Status { NEW, PAID, SHIPPED, CANCELLED }                    // for the switch expression

    static double area(Shape s) {                                    // exhaustive over a sealed type: no default
        return switch (s) {                                          // a switch expression on s
            case Circle c -> Math.PI * c.r() * c.r();                // type pattern
            case Square q -> q.side() * q.side();                    // type pattern
            case Rect(double w, double h) -> w * h;                  // record pattern
        };
    }

    static String describe(Object o) {                               // the table of section 8
        return switch (o) {                                          // a switch expression on o
            case null -> "nothing";                                  // explicit null case
            case Integer i when i > 1_000 -> "big number " + i;      // guard first
            case Integer i -> "number " + i;                         // the remaining Integers
            case String s when s.isBlank() -> "blank text";          // guarded String
            case String s -> "text of length " + s.length();         // other Strings
            default -> "something else: " + o.getClass().getSimpleName(); // the rest
        };
    }

    static String where(Object o) {                                  // record patterns and nulls
        return switch (o) {                                          // a switch expression on o
            case Line(Point(var x1, var y1), Point to) -> "nested: from " + x1 + "," + y1 + " to " + to; // nested record pattern
            case Line(var from, var to) -> "outer only: from " + from + " to " + to; // matches when from is null
            default -> "other";                                      // anything else
        };
    }

    static int oldSwitch(Status st) {                                // the fall-through bug of section 4
        int p = 0;                                                   // result
        switch (st) {                                                // statement switch, colon labels
            case NEW: p = 1;                                         // missing break!
            case PAID: p = 2; break;                                 // NEW falls into here
            default: p = 3;                                          // everything else
        }
        return p;                                                    // NEW gives 2
    }

    static int newSwitch(Status st) {                                // the same logic with arrows
        return switch (st) {                                         // a switch expression on st
            case NEW -> 1;                                           // no fall-through possible
            case PAID -> 2;                                          // one result per label
            case SHIPPED, CANCELLED -> {                             // a block with yield
                int base = 3;                                        // some statements
                yield base;                                          // the block's value
            }
        };
    }

    static long time(Runnable r) { long t = System.nanoTime(); r.run(); return (System.nanoTime() - t) / 1_000_000; } // elapsed ms

    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // sleep without checked exceptions

    public static void main(String[] args) throws Exception {  // the program starts here; join() may throw
        var count = 10; var total = 10L; var ratio = 1.0f; var letter = 'c'; // inferred primitives
        var mixed = new ArrayList<>();                               // ArrayList<Object>: nothing to infer from
        mixed.add(1); mixed.add("x");                                // so anything goes in
        System.out.println("1. var: " + ((Object) count).getClass().getSimpleName() + ", " + ((Object) total).getClass().getSimpleName() + ", " // boxed to show the type
            + ((Object) ratio).getClass().getSimpleName() + ", " + ((Object) letter).getClass().getSimpleName() + "; new ArrayList<>() accepted " + mixed); // Float, Character, [1, x]

        System.out.println("2. switch: old fall-through NEW -> " + oldSwitch(Status.NEW) + ", arrow NEW -> " + newSwitch(Status.NEW) + ", CANCELLED -> " + newSwitch(Status.CANCELLED)); // 2 vs 1

        // The next two text blocks have no end-of-line comments: inside a text block a // would become part of the string.
        String tb = """
            a
            b
        """;                                                         // closing delimiter indented 8, lines 12
        // the second text block: \s at a line end and \ at a line end
        String keep = """
            trailing\s
            joined \
            line""";                                                 // \s keeps a space, \ joins lines
        System.out.println("3. text blocks: " + tb.replace(' ', '.').replace("\n", "\\n") + " | " + keep.replace(' ', '.').replace("\n", "\\n")); // dots show spaces

        System.out.println("4. sealed: isSealed=" + Shape.class.isSealed() + ", permits=" + Arrays.stream(Shape.class.getPermittedSubclasses()).map(Class::getSimpleName).toList() // reflection sees the list
            + ", areas=" + area(new Circle(1)) + " " + area(new Square(2)) + " " + area(new Rect(2, 3))); // exhaustive switch

        for (Object o : new Object[] {5000, 42, "  ", "hi", null, 2.5}) System.out.println("5. describe(" + (o instanceof String s ? "\"" + s + "\"" : o) + ") = " + describe(o)); // the dry run of section 8

        System.out.println("6. record patterns: " + where(new Line(new Point(1, 2), null)) + " | " + where(new Line(null, new Point(3, 4)))); // null components

        Object obj = "Asha";                                         // a value of unknown type
        if (!(obj instanceof String name)) throw new IllegalStateException(); // negated test that leaves
        Object nothing = null;                                       // null reference
        System.out.println("7. instanceof: name in scope after the if -> " + name.toUpperCase() + "; null instanceof Object -> " + (nothing instanceof Object)); // ASHA, false

        Order order = new Order("o-1", null);                        // customer missing
        try { System.out.println(order.customer().name()); }         // NPE on the chained call
        catch (NullPointerException e) { System.out.println("8. helpful NPE: " + e.getMessage()); } // says exactly what was null

        String[] seen = new String[2];                               // filled in by the virtual thread
        Thread vt = Thread.ofVirtual().start(() -> { seen[0] = String.valueOf(Thread.currentThread().isVirtual()); seen[1] = Thread.currentThread().toString(); }); // a virtual thread describes itself
        vt.join();                                                   // wait for it
        System.out.println("9. virtual thread: isVirtual=" + seen[0] + ", daemon=" + vt.isDaemon() + ", toString while running: " + seen[1].replaceAll("\\d+", "N")); // numbers vary, so N
        long v = time(() -> { try (var ex = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 10_000; i++) ex.submit(() -> sleep(100)); } }); // 10,000 sleeping tasks
        long p = time(() -> { try (var ex = Executors.newFixedThreadPool(200)) { for (int i = 0; i < 2_000; i++) ex.submit(() -> sleep(100)); } }); // 2,000 tasks, 200 platform threads
        System.out.println("10. 10,000 virtual threads x 100 ms sleep: " + v + " ms; 2,000 tasks on 200 platform threads: " + p + " ms"); // ~0.15 s vs ~1 s

        int cpus = Runtime.getRuntime().availableProcessors();       // number of carriers by default
        long pinned = time(() -> { try (var ex = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 64; i++) ex.submit(() -> { synchronized (new Object()) { sleep(100); } }); } }); // blocking inside synchronized
        long locked = time(() -> { try (var ex = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 64; i++) ex.submit(() -> { var l = new ReentrantLock(); l.lock(); try { sleep(100); } finally { l.unlock(); } }); } }); // the same with a ReentrantLock
        System.out.println("11. pinning on " + cpus + " carriers, 64 tasks x 100 ms: inside synchronized " + pinned + " ms, with ReentrantLock " + locked + " ms"); // ~64/8*100 vs ~100

        List<Integer> nums = new ArrayList<>(List.of(3, 1, 2));      // a sequenced collection
        var lhm = new LinkedHashMap<String, Integer>(); lhm.put("a", 1); lhm.put("b", 2); lhm.putFirst("z", 0); // putFirst is new in 21
        List<Integer> doubled = nums.stream().map(x -> x * 2).toList(); // Stream.toList: unmodifiable
        String add; try { doubled.add(9); add = "added"; } catch (UnsupportedOperationException e) { add = "UnsupportedOperationException"; } // can't modify
        System.out.println("12. sequenced: first=" + nums.getFirst() + " last=" + nums.getLast() + " reversed=" + nums.reversed() + " map=" + lhm + " lastEntry=" + lhm.lastEntry() + "; Stream.toList().add -> " + add); // the new methods
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. var: Integer, Long, Float, Character; new ArrayList<>() accepted [1, x]
2. switch: old fall-through NEW -> 2, arrow NEW -> 1, CANCELLED -> 3
3. text blocks: ....a\n....b\n | trailing.\njoined.line
4. sealed: isSealed=true, permits=[Circle, Square, Rect], areas=3.141592653589793 4.0 6.0
5. describe(5000) = big number 5000
5. describe(42) = number 42
5. describe("  ") = blank text
5. describe("hi") = text of length 2
5. describe(null) = nothing
5. describe(2.5) = something else: Double
6. record patterns: nested: from 1,2 to null | outer only: from null to Point[x=3, y=4]
7. instanceof: name in scope after the if -> ASHA; null instanceof Object -> false
8. helpful NPE: Cannot invoke "ModernInside$Customer.name()" because the return value of "ModernInside$Order.customer()" is null
9. virtual thread: isVirtual=true, daemon=true, toString while running: VirtualThread[#N]/runnable@ForkJoinPool-N-worker-N
10. 10,000 virtual threads x 100 ms sleep: 146 ms; 2,000 tasks on 200 platform threads: 1017 ms
11. pinning on 8 carriers, 64 tasks x 100 ms: inside synchronized 802 ms, with ReentrantLock 101 ms
12. sequenced: first=3 last=2 reversed=[2, 1, 3] map={z=0, a=1, b=2} lastEntry=b=2; Stream.toList().add -> UnsupportedOperationException
```

What the output shows:
- **Part 1:** `var` inferred `int`, `long`, `float` and `char` (boxed here only to print their class); `new ArrayList<>()` with `var` became `ArrayList<Object>` and accepted both a number and a string.
- **Part 2:** the colon switch without `break` returned 2 for NEW (fall-through); the arrow switch returned 1, and a block with `yield` returned 3.
- **Part 3** (its lines carry no comments, because inside a text block `//` is just text): the text block lost exactly the 8 spaces of the closing delimiter's indentation, keeping 4 (`....a\n....b\n`); `\s` kept a trailing space and `\` joined two lines.
- **Part 4:** reflection reports the sealed interface and its three permitted records; the exhaustive switch needs no `default`.
- **Part 5:** exactly the dry-run table of section 8, including `null` → "nothing".
- **Part 6:** a `null` `to` matched the type pattern `Point to`; a `null` `from` didn't match the nested record pattern, so the second case was used.
- **Part 7:** `name` was in scope after the negated `instanceof`, and `null instanceof Object` is false.
- **Part 8:** the helpful NPE message names the exact call whose result was `null`.
- **Part 9:** inside the virtual thread, `isVirtual()` was true, it was a daemon, and its `toString` named its carrier, a ForkJoinPool worker.
- **Part 10:** 10,000 virtual threads each sleeping 100 ms finished in well under a second (about 150 ms here); 200 platform threads needed about 1 s for just 2,000 such tasks.
- **Part 11:** on 8 carriers, 64 tasks sleeping inside `synchronized` were pinned and ran 8 at a time (about 800 ms); the same tasks with a `ReentrantLock` all slept together (about 100 ms). Timings vary slightly per run; the ratios don't.
- **Part 12:** `getFirst`, `getLast`, `reversed` and `putFirst` (Java 21), and `Stream.toList()` returned an unmodifiable list.

## 14. Common mistakes
> **In one line:** the modern-Java mistakes that show up in code reviews and interviews.
>
> **Picture:** the new buttons on a remote control: handy, but press the wrong one and the TV does something surprising.

1. **`var list = new ArrayList<>();`**: becomes `ArrayList<Object>`; always give the type argument.
2. **`var` hiding the type** where the reader needs it (`var x = service.process(req);`).
3. **Adding `default` to an exhaustive enum/sealed switch "just in case"**: the compiler can no longer tell you when a new constant or subtype appears.
4. **Forgetting `case null`** (or a null check) before a pattern switch on data from outside: NPE.
5. **Putting a broader pattern first** (`case Object o` or `case CharSequence cs` before `case String s`): a compile error; with guards, putting the unguarded case first.
6. **Trailing spaces in text blocks** silently removed; or **building SQL with `formatted()`** from user input (still SQL injection).
7. **Mutable components in records** (`List`, arrays) shared with callers; and arrays breaking `equals`.
8. **Sealed hierarchies across packages** without modules: a compile error; permitted subclasses must live in the same package (or module).
9. **Using virtual threads for CPU-bound work**, or **pooling them** (`newFixedThreadPool(100, virtualFactory)`).
10. **Blocking inside `synchronized` on virtual threads** in Java 21: pinning; carriers run out and throughput collapses.
11. **Removing the concurrency limit by accident:** a virtual thread per request with no `Semaphore` floods the database.
12. **Big ThreadLocal caches with virtual threads**: one copy per thread, and there are millions.
13. **Using preview features** (`_`, string templates) in code that must compile without `--enable-preview`.
14. **Assuming `Stream.toList()` is modifiable** like `Collectors.toList()`.

## 15. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review code that uses Java 17–21 features.
>
> **Picture:** the pre-flight walk-around: two minutes that catch the problems that are expensive in the air.

| Corner | What to check | Example |
|---|---|---|
| **Inference** | Is every `var` type obvious from the line? Diamonds with type arguments? | `var map = new HashMap<String, List<Order>>()` |
| **Exhaustiveness** | Switch expressions and pattern switches cover everything, ideally without `default` on enums/sealed types | add a constant → compile errors show every switch |
| **Null** | Pattern switches on outside data have `case null` or a check before | `case null, default ->` |
| **Order** | Specific and guarded cases before general ones | `Integer i when i > 0` before `Integer i` |
| **Scope** | Pattern bindings used only where the match is certain | `&&`, not `\|\|` |
| **Text blocks** | Closing delimiter position, trailing spaces (`\s`), final newline wanted or not | SQL, JSON fixtures |
| **Records** | Validation in the compact constructor, defensive copies of collections | `List.copyOf(items)` |
| **Sealed** | Each permitted subclass `final`, `sealed` or `non-sealed`; same package/module | records are final |
| **Blocking vs CPU** | Virtual threads only for blocking work | HTTP/JDBC fan-out |
| **Pinning** | No blocking I/O inside `synchronized` on virtual threads (Java 21–23) | `ReentrantLock` |
| **Limits** | Downstream resources protected by semaphores or pool sizes | `new Semaphore(50)` around DB calls |
| **ThreadLocals** | Nothing heavy cached per thread | formatter caches |
| **Version** | Feature final in the Java version you deploy on; no preview flags in production | WildFly/JDK of the server |

### More corners (checked in the runnable sections below)
- **`var` with the conditional operator** takes the type of the *combined* branches: `yes ? 1 : 2.0` is a `double` (1.0), `yes ? 'a' : 0` is a `char`, and `yes ? (Integer) null : 0` throws NPE because the result type is `int` (17b, trace 1).
- **Every `var` misuse is a compile error with a clear message**: no initialiser, `null` and a lambda give "cannot infer type", a field gives "'var' is not allowed here" (17b, trace 2).
- **A guarded case after the unguarded case of the same type is "dominated"**, just like `CharSequence` before `String` (17b, trace 2).
- **`s` from `o instanceof String s || s.isEmpty()` doesn't exist on the right side**: javac says "cannot find symbol" (17b, trace 2).
- **`return` inside a switch-expression block is refused** ("attempt to return out of a switch expression"); use `yield` (17b, trace 2).
- **A record can't declare an instance field** ("field declaration must be static") (17b, trace 2).
- **Only recompiling an enum** makes an old exhaustive switch throw `MatchException` for the new constant, while the same switch with `default` quietly returns the wrong answer (17b, trace 3).
- **Moving the closing `"""` left adds indentation to every line**; moving it to the content's column removes it all (17b, trace 4).
- **A text block is the same interned object as the equal plain literal**: `"""…""" == "a\n  b\n"` is true. `String.stripIndent()` and `translateEscapes()` apply the same rules to strings built at run time (17b, trace 4).
- **Records compare `double` components with `Double.compare`**: `NaN` equals `NaN`, but `0.0` does not equal `-0.0`. Arrays inside records are compared by identity, and `toString` prints `[I@…` (17b, trace 5).
- **A record pattern calls the accessor each time it is tried**: two `case Counted(String n)` labels called `name()` twice (17b, trace 5).
- **A `non-sealed` subclass reopens the hierarchy**: `Coins extends Cash` is still a `Pay`, and the switch over `Pay` stays exhaustive with `case Cash` (17b, trace 6).
- **Virtual threads ignore `setPriority`** (always 5) and refuse `setDaemon(false)` with `IllegalArgumentException` (17b, trace 7).
- **`InheritableThreadLocal` values are copied into a new virtual thread**, plain `ThreadLocal`s start fresh (17b, trace 7).
- **`Stream.toList()` allows `null` elements but not changes**; `List.of(null)` throws NPE (17b, trace 8).
- **`trim()` removes only characters ≤ U+0020**; `strip()` and `isBlank()` use `Character.isWhitespace`, so an em space (U+2003) goes, but a non-breaking space (U+00A0) stays (17b, trace 8; 17c, check 6).
- **`reversed()` is a live view**: adding to it changes the original list. `LinkedHashSet.addFirst` moves an existing element; `TreeSet.addFirst` throws (17b, trace 8; 17c, check 5).

## 16. Interview questions with answers
> **In one line:** the modern-Java questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Does `var` make Java dynamically typed?** No. The compiler infers one fixed static type at compile time; the variable can never hold a value of another type. It works only for local variables with an initialiser.
2. **Switch expression vs switch statement?** An expression returns a value, uses `->` (no fall-through) or `yield`, and must be exhaustive. Statements may fall through with `:` labels and needn't cover everything (unless they use patterns).
3. **What is a sealed class and why use one?** A class or interface that lists its permitted subtypes. It lets you model a closed set of alternatives (a payment is Card, Upi or Cash), and lets the compiler check exhaustiveness in pattern switches, without a `default`.
4. **`final`, `sealed`, `non-sealed`?** Each permitted subclass must choose one: stop the hierarchy, continue it with another closed list, or open it again for anyone.
5. **What is pattern matching for `instanceof`?** `if (o instanceof String s)` tests and casts in one step; `s` is in scope only where the match is certain, including after a negated test that returns.
6. **What does pattern matching for `switch` add?** Type and record patterns as case labels, `when` guards, `case null`, dominance checking and exhaustiveness for sealed types. It replaces `instanceof` chains and often the Visitor pattern.
7. **What are record patterns?** Patterns that deconstruct a record into its components, possibly nested: `case Line(Point(var x1, var y1), Point to)`. Final in Java 21.
8. **What happens to `null` in a pattern switch?** Without `case null`, it throws NPE. A nested record pattern never matches `null`; a nested type pattern covering the whole component type does.
9. **What is a virtual thread?** A `Thread` scheduled by the JVM on a small pool of carrier threads. When it blocks on I/O, it unmounts (its stack is saved on the heap), so millions can exist. It's for blocking I/O-bound work, not CPU-bound work.
10. **What is pinning?** In Java 21, a virtual thread that blocks inside `synchronized` (or native code) can't unmount, so its carrier is blocked too. Use `ReentrantLock`; detect it with `-Djdk.tracePinnedThreads` or JFR. Fixed in JDK 24.
11. **Should you pool virtual threads?** No. Create one per task (`newVirtualThreadPerTaskExecutor`). Limit access to scarce resources with semaphores or connection pools instead.
12. **What's a text block's indentation rule?** The compiler removes the smallest indentation among the non-blank lines and the closing delimiter's line, strips trailing spaces, and normalises line endings to `\n`.

13. **What does `var x = flag ? 1 : 2.0;` infer, and why?** `double`: the conditional operator promotes both branches to one type first, so even when `flag` is true, `x` is 1.0 (17b, trace 1).
14. **Why can `Integer r = flag ? maybeNull : 0;` throw NPE?** One branch is an `int`, so the whole expression is `int`, and `maybeNull` is unboxed before being boxed again. Make both branches `Integer` (17b, trace 1).
15. **What happens at run time when an enum gains a constant but a class switching on it isn't recompiled?** An exhaustive switch without `default` throws `MatchException` (Java 21); one with `default` silently runs the default branch (17b, trace 3).
16. **Why does a `null` String switch's NPE mention `hashCode()`?** javac compiles a String switch to a switch on `s.hashCode()` followed by `equals` checks, so the first thing it does with `null` is call `hashCode()` (17b, trace 3).
17. **How does the closing delimiter change a text block?** It takes part in the "smallest indentation" calculation: putting it further left than the content keeps that many extra spaces on every line; putting it on the last content line removes the final newline (17b, trace 4).
18. **Are two records with equal arrays equal?** No. Record `equals` compares reference components with `Objects.equals`, which for arrays means identity. Override `equals`, or use a `List` (17b, trace 5).
19. **How does a record compare `double` components?** Like `Double.compare`: `NaN` equals `NaN`, and `0.0` differs from `-0.0`, which is different from `==` (17b, trace 5; 17c, check 4).
20. **How is a pattern switch executed?** javac emits an `invokedynamic` to `SwitchBootstraps.typeSwitch`, which returns the index of the first label at or after a restart index that matches (−1 for `null`), then a `tableswitch` on that index. A failed guard restarts the search at the next index (17c, check 3).
21. **Can a virtual thread be a non-daemon thread or have a high priority?** No: virtual threads are always daemon threads (`setDaemon(false)` throws) and always have normal priority (`setPriority` is ignored) (17b, trace 7).
22. **Do `ThreadLocal`s work on virtual threads?** Yes, each virtual thread has its own values, and `InheritableThreadLocal`s are copied from the creating thread. The problem is memory: millions of threads means millions of copies (17b, trace 7).
23. **`trim()` vs `strip()`?** `trim()` removes characters up to U+0020; `strip()` removes Unicode white space (`Character.isWhitespace`), such as the em space. Neither removes a non-breaking space (17b, trace 8).
24. **What is special about `reversed()` on a `List` or `LinkedHashSet`?** It returns a view, not a copy: changes through it reach the original. Adding to the front of the reversed view adds to the end of the original (17b, trace 8; 17c, check 5).

## 17. Scenario-based questions
> **In one line:** real work situations where a modern-Java feature causes or fixes a problem, and what you'd say in an interview.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A new order status `ON_HOLD` was added, and invoices for held orders came out with the wrong tax, with no error anywhere.** Every `switch` on the status had `default ->` branches that silently handled the new value. Remove `default` from switch expressions over enums so the compiler lists every switch that must handle `ON_HOLD`; at run time an unhandled value then throws `MatchException` instead of doing the wrong thing.
2. **A service moved to virtual threads, and throughput got worse under load.** A thread dump or `-Djdk.tracePinnedThreads=short` shows `reason:MONITOR`: a `synchronized` method wraps an HTTP call, pinning all 8 carriers. Replace it with a `ReentrantLock` (or narrow the lock so no I/O happens inside), or upgrade to JDK 24+.
3. **After switching to one virtual thread per request, the database starts refusing connections.** The old 200-thread pool was also an accidental limit on concurrent DB calls. Put an explicit limit back: the connection pool's maximum plus a `Semaphore` around the calls, or a bounded executor for the DB layer.
4. **A batch job that resizes images was moved to virtual threads, and it didn't get any faster.** The work is CPU-bound; virtual threads help only while waiting. Use a platform pool sized to the cores (or a parallel stream).
5. **A JSON fixture written as a text block fails a strict comparison because of one missing space.** The trailing space was stripped by the text-block rules. Use `\s`, or compare parsed JSON instead of raw strings.
6. **A code review finds a chain of `if (shape instanceof Circle) … else if (shape instanceof Square) …` in five places, and one of them misses the new `Triangle`.** Make `Shape` sealed and replace the chains with pattern switches without `default`; the compiler will reject every switch that misses a subtype.
7. **A pattern switch on a request field crashes with NPE in production for old clients.** The field is absent (`null`) for old clients. Add `case null ->` (or `case null, default ->`) and decide the behaviour explicitly.
8. **A team on WildFly with Java 17 wants to use record patterns and virtual threads.** Both are final only in Java 21 (record patterns were preview in 19–20; virtual threads preview in 19–20). Plan the upgrade to a WildFly release supporting Java 21 first, and don't ship preview features.

9. **A hotfix added `ON_HOLD` to the `Status` enum and redeployed only the enum's JAR; invoices now fail with `MatchException`.** An exhaustive switch in another JAR was compiled against the old enum. Rebuild every module that switches on the enum (the compiler then shows each switch to fix), and never ship an enum change without its users (17b, trace 3).
10. **A cache keyed by a record with a `byte[]` component never gets hits.** Arrays use identity in the record's `equals` and `hashCode`, so every new key is "different". Store the bytes as a `List<Byte>`, a `String` (Base64), or override `equals`/`hashCode` with `Arrays.equals`/`Arrays.hashCode` (17b, trace 5).
11. **A deduplication step treats `-0.0` and `0.0` sensor readings as different records, and also says two `NaN` readings are the same.** Records compare doubles like `Double.compare`. Normalise `-0.0` to `0.0` in the compact constructor, and decide explicitly what `NaN` should mean (17b, trace 5).
12. **A user-name check lets "\u00a0admin" through although `strip()` was applied.** U+00A0 (non-breaking space) isn't white space for `Character.isWhitespace`. Normalise with a regex such as `\p{Z}` or `\h`, or reject such characters (17c, check 6).
13. **After moving to virtual threads, a per-thread `SimpleDateFormat` cache in a `ThreadLocal` uses gigabytes of heap.** Every virtual thread gets its own copy. Use the thread-safe `DateTimeFormatter` (one shared instance) instead of caching per thread (17b, trace 7).
14. **A reviewer finds `var total = isPremium ? discount : 0;` where `discount` is an `Integer` that can be `null`.** The `int` branch forces unboxing, so a missing discount crashes with NPE. Write `isPremium && discount != null ? discount : 0`, or make both branches `Integer` (17b, trace 1).

## 17b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight short runs that show the rules behind modern Java: inference, javac's error messages, MatchException, text blocks, records, sealed types, virtual-thread facts and small APIs.
>
> **Picture:** a science-class demo table: each little experiment proves one sentence from the textbook.

Eight small runs that check this note's claims on the real JDK 21. Trace 2 and trace 3 compile small Java files with the compiler that ships inside the JDK (`javax.tools`); the program writes them only into a scratch folder it creates inside the current folder, and deletes it at the end, even if a trace fails. The output was the same in two runs.

**What to notice:**
- Trace 1: the conditional operator decided the types (`Double 1.0`, `Character a`), and the `int` branch turned a `null` `Integer` into an NPE.
- Trace 2: fifteen rules, each with javac's real message: `var` misuses, a missing enum constant, two kinds of dominance, an impossible `instanceof`, `||` scoping, sealed-modifier and `permits` errors, a text block on one line, `return` in a switch expression, a record instance field, and `_` being preview in 21.
- Trace 3: after recompiling only the enum, the exhaustive switch threw `MatchException` and the one with `default` returned `"other"`. A `null` String switch failed in `String.hashCode()`.
- Trace 4: the closing delimiter's position decided how many spaces were kept; trailing spaces vanished, `\s` survived; a text block is the same object as the equal literal.
- Trace 5: equal arrays made unequal records; `NaN` equal, `-0.0` not; the accessor was called once per record pattern tried.
- Trace 6: a `non-sealed` branch let `Coins` in, and the switch over the sealed `Pay` still needed no `default`.
- Trace 7: a virtual thread's fixed priority and daemon status, `InheritableThreadLocal` copying, and one thread per task.
- Trace 8: `Stream.toList()` vs `Collectors.toList()`, `trim` vs `strip`, `Math.clamp`, the live `reversed()` view and a helpful NPE that names a field.

```java
import java.io.*;                                              // StringWriter
import java.lang.reflect.*;                                    // Method, RecordComponent
import java.net.*;                                             // URLClassLoader
import java.nio.file.*;                                        // the scratch folder
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // executors
import java.util.stream.*;                                     // Stream, Collectors
import javax.tools.*;                                          // the in-process compiler

public class Day52Trace {                                      // eight small runs that check this note's claims
    record Pair(int[] nums, String tag) { }                    // a record with an array component
    record Temp(double c) { }                                  // a record with a double component
    record Counted(String name) { static int calls; public String name() { calls++; return name; } } // counts accessor calls
    sealed interface Pay permits Card, Cash { }                // a sealed type
    record Card(String last4) implements Pay { }               // final (record)
    static non-sealed class Cash implements Pay { }            // open again
    static class Coins extends Cash { }                        // allowed: Cash is non-sealed
    static int[] missing;                                      // a null static array for the helpful NPE
    static final JavaCompiler JC = ToolProvider.getSystemJavaCompiler(); // javac inside this JVM

    static String compile(Path dir, String cls, String src, String... extra) throws IOException { // writes Cls.java, compiles it; returns the first error or "ok"
        Path f = dir.resolve(cls + ".java"); Files.writeString(f, src); StringWriter w = new StringWriter(); // the source file and a sink for messages
        DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); StandardJavaFileManager fm = JC.getStandardFileManager(dc, null, null); // collect diagnostics
        List<String> opts = new ArrayList<>(List.of("-d", dir.toString(), "-cp", dir.toString(), "-proc:none", "-Xlint:none")); opts.addAll(List.of(extra)); // options
        boolean ok = JC.getTask(w, fm, dc, opts, null, fm.getJavaFileObjects(f)).call(); fm.close(); // compile
        if (ok) return "ok";                                   // compiled
        return dc.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).map(d -> d.getMessage(Locale.ROOT).split("\n")[0]).findFirst().orElse("?"); } // first error line

    public static void main(String[] args) throws Exception {  // runs the traces in order
        Path dir = Files.createTempDirectory(Path.of(""), "day52-trace-"); // scratch folder inside the current folder
        try { run(dir); } finally { try (Stream<Path> s = Files.walk(dir)) { s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); } } // always cleaned up
        System.out.println("scratch folder removed: " + !Files.exists(dir)); } // proof

    static void run(Path dir) throws Exception {               // the eight traces
        System.out.println("== 1. inference and the conditional operator");   // section 3
        boolean yes = args0(); var a = yes ? 1 : 2.0; var b = yes ? 'a' : 0; Object c = yes ? 1 : "s"; // three conditionals
        System.out.println("  yes ? 1 : 2.0 -> " + ((Object) a).getClass().getSimpleName() + " " + a + "; yes ? 'a' : 0 -> " + ((Object) b).getClass().getSimpleName() + " " + b + "; Object o = yes ? 1 : \"s\" -> " + c.getClass().getSimpleName()); // Double 1.0, Character a, Integer
        Integer none = null; try { var r = yes ? none : 0; System.out.println(r); } catch (NullPointerException e) { System.out.println("  var r = yes ? (Integer) null : 0 -> NullPointerException (the int branch makes the whole thing int, so null is unboxed)"); } // the ternary NPE
        var list = new ArrayList<>(); list.add(1); list.add("x"); System.out.println("  var list = new ArrayList<>() took " + list + " (ArrayList<Object>)"); // the diamond trap

        System.out.println("== 2. javac's rules, checked by compiling small files"); // sections 3-9
        String[][] rules = {                                   // name, source
            {"VarNoInit", "class VarNoInit { void m() { var x; } }"}, {"VarNull", "class VarNull { void m() { var n = null; } }"},  // rules VarNoInit and VarNull
            {"VarLambda", "class VarLambda { void m() { var f = () -> 1; } }"}, {"VarField", "class VarField { var x = 1; }"},  // rules VarLambda and VarField
            {"NotExhaustive", "class NotExhaustive { enum E { A, B } int m(E e) { return switch (e) { case A -> 1; }; } }"},  // rule NotExhaustive
            {"Dominated", "class Dominated { String m(Object o) { return switch (o) { case CharSequence cs -> \"cs\"; case String s -> \"s\"; default -> \"x\"; }; } }"},  // rule Dominated
            {"GuardAfter", "class GuardAfter { String m(Object o) { return switch (o) { case Integer i -> \"i\"; case Integer i when i > 0 -> \"pos\"; default -> \"x\"; }; } }"},  // rule GuardAfter
            {"Impossible", "class Impossible { boolean m() { return \"abc\" instanceof Integer i; } }"},  // rule Impossible
            {"OrScope", "class OrScope { int m(Object o) { if (o instanceof String s || s.isEmpty()) return 1; return 0; } }"},  // rule OrScope
            {"SealedNoModifier", "sealed interface S permits T { } class T implements S { } class SealedNoModifier { }"},  // rule SealedNoModifier
            {"NotPermitted", "sealed interface P permits Q { } final class Q implements P { } final class R implements P { } class NotPermitted { }"},  // rule NotPermitted
            {"TextBlockSameLine", "class TextBlockSameLine { String s = \"\"\"abc\"\"\"; }"},  // rule TextBlockSameLine
            {"ReturnInSwitch", "class ReturnInSwitch { int m(int x) { return switch (x) { case 1 -> { return 5; } default -> 0; }; } }"},  // rule ReturnInSwitch
            {"RecordField", "record RecordField(int a) { int extra; }"},  // rule RecordField
            {"UnnamedPreview", "class UnnamedPreview { record P(int x, int y) { } int m(Object o) { return o instanceof P(var x, _) ? x : 0; } }"},  // rule UnnamedPreview
        };
        for (String[] r : rules) { Path d = Files.createDirectory(dir.resolve("r-" + r[0])); System.out.println("  " + r[0] + ": " + compile(d, r[0], r[1])); } // each rule

        System.out.println("== 3. a new enum constant meets an old switch (separate compilation)"); // section 4 corner
        Path m = Files.createDirectory(dir.resolve("match")); // its own folder
        compile(m, "Color", "public enum Color { RED, GREEN }"); // version 1 of the enum
        compile(m, "Use", "public class Use { public static String strict(Color c) { return switch (c) { case RED -> \"red\"; case GREEN -> \"green\"; }; } public static String lenient(Color c) { return switch (c) { case RED -> \"red\"; case GREEN -> \"green\"; default -> \"other\"; }; } }"); // compiled against version 1
        compile(m, "Color", "public enum Color { RED, GREEN, BLUE }"); // version 2: only the enum is recompiled
        try (URLClassLoader cl = new URLClassLoader(new URL[]{m.toUri().toURL()}, null)) { // load the mixed versions
            Class<?> color = cl.loadClass("Color"), use = cl.loadClass("Use"); Object blue = color.getField("BLUE").get(null); // BLUE exists only in version 2
            try { use.getMethod("strict", color).invoke(null, blue); } catch (InvocationTargetException e) { System.out.println("  exhaustive switch without default: " + e.getCause().getClass().getSimpleName()); } // MatchException
            System.out.println("  the same switch with default: \"" + use.getMethod("lenient", color).invoke(null, blue) + "\" (silently wrong)"); } // other
        String sNull = args0() ? null : "x"; try { switch (sNull) { case "a" -> System.out.print(""); default -> System.out.print(""); } } catch (NullPointerException e) { System.out.println("  String switch on null: " + e.getMessage()); } // hashCode in the message
        String tag = switch (sNull) { case null -> "null case"; case "a" -> "a"; default -> "other"; }; System.out.println("  with case null: " + tag); // handled

        System.out.println("== 4. text blocks");                // section 5
        // t1: closing delimiter at the same indentation as "a"
        String t1 = """
            a
              b
            """;                                                // closing delimiter at the content's indentation
        // t2: closing delimiter 4 spaces further left
        String t2 = """
            a
              b
        """;                                                    // closing delimiter 4 to the left: 4 more spaces kept
        // t3: escapes and trailing spaces
        String t3 = """
            x\s
            y   
            z""";                                               // \s kept; the 3 spaces after y stripped; no final newline
        System.out.println("  t1=" + show(t1) + "  t2=" + show(t2) + "  t3=" + show(t3)); // dots show spaces
        System.out.println("  same object as the plain literal: " + (t1 == "a\n  b\n") + "; stripIndent() on a runtime string: " + show("    p\n      q\n    ".stripIndent()) + "; translateEscapes(): " + show("tab\\tend\\s".translateEscapes())); // interned; the runtime versions

        System.out.println("== 5. records");                    // section 6
        Pair p1 = new Pair(new int[]{1, 2}, "t"), p2 = new Pair(new int[]{1, 2}, "t"); // equal contents, different arrays
        System.out.println("  records with equal arrays: equals " + p1.equals(p2) + "; toString shows " + p1.toString().replaceAll("@[0-9a-f]+", "@HASH")); // false; [I@...
        System.out.println("  Temp(NaN).equals(Temp(NaN)) " + new Temp(Double.NaN).equals(new Temp(Double.NaN)) + ", Temp(0.0).equals(Temp(-0.0)) " + new Temp(0.0).equals(new Temp(-0.0)) + " (records compare doubles like Double.compare, not ==)"); // true, false
        System.out.println("  components seen by reflection: " + Arrays.stream(Pair.class.getRecordComponents()).map(rc -> rc.getType().getSimpleName() + " " + rc.getName()).toList() + "; superclass " + Pair.class.getSuperclass().getSimpleName()); // [int[] nums, String tag], Record
        Counted.calls = 0; Object k = new Counted("asha"); String who = switch (k) { case Counted(String n) when n.startsWith("z") -> "z"; case Counted(String n) -> n; default -> "?"; }; System.out.println("  record pattern match called the accessor " + Counted.calls + " times for " + who + " (once per pattern tried)"); // 2

        System.out.println("== 6. sealed types through reflection"); // section 6
        System.out.println("  Pay.isSealed " + Pay.class.isSealed() + ", permits " + Arrays.stream(Pay.class.getPermittedSubclasses()).map(Class::getSimpleName).toList() + "; Cash.isSealed " + Cash.class.isSealed() + ", Coins is a Pay: " + Pay.class.isAssignableFrom(Coins.class)); // true [Card, Cash] false true
        Pay pay = new Coins(); String kind = switch (pay) { case Card cd -> "card " + cd.last4(); case Cash cs -> "cash (" + cs.getClass().getSimpleName() + ")"; }; System.out.println("  exhaustive switch over Pay with no default: " + kind); // cash (Coins)

        System.out.println("== 7. virtual threads: facts that don't depend on timing"); // sections 10-11
        Thread vt = Thread.ofVirtual().name("w-", 0).unstarted(() -> { }); // not started yet
        System.out.println("  state " + vt.getState() + ", name " + vt.getName() + ", daemon " + vt.isDaemon() + ", priority " + vt.getPriority()); // NEW w-0 true 5
        try { vt.setDaemon(false); } catch (IllegalArgumentException e) { System.out.println("  setDaemon(false): IllegalArgumentException (" + e.getMessage() + ")"); } // refused
        vt.setPriority(Thread.MAX_PRIORITY); System.out.println("  setPriority(10) is ignored: priority " + vt.getPriority()); // still 5
        ThreadLocal<String> tl = ThreadLocal.withInitial(() -> "fresh"); InheritableThreadLocal<String> itl = new InheritableThreadLocal<>(); itl.set("from main"); tl.set("main only"); String[] seen = new String[2]; // per-thread values
        Thread t = Thread.ofVirtual().start(() -> { seen[0] = tl.get(); seen[1] = itl.get(); }); t.join(); System.out.println("  in a new virtual thread: ThreadLocal " + seen[0] + ", InheritableThreadLocal " + seen[1]); // fresh, from main
        Set<Long> ids = ConcurrentHashMap.newKeySet(); try (var ex = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 1000; i++) ex.submit(() -> ids.add(Thread.currentThread().threadId())); } // one thread per task
        System.out.println("  1000 tasks on newVirtualThreadPerTaskExecutor ran on " + ids.size() + " different threads (close() waited for all)"); // 1000

        System.out.println("== 8. small everyday features");     // section 12
        List<String> tl1 = Stream.of("a", null).toList(), tl2 = Stream.of("a", null).collect(Collectors.toList()); // two ways to collect
        System.out.println("  Stream.toList() allows null: " + tl1 + ", add -> " + tryIt(() -> tl1.add("b")) + "; Collectors.toList() is a " + tl2.getClass().getSimpleName() + "; List.of(null) -> " + tryIt(() -> List.of((Object) null))); // UOE, ArrayList, NPE
        String em = "\u2003hi\u2003"; System.out.println("  trim() keeps the em space: " + (em.trim().length()) + " chars; strip() removes it: " + em.strip().length() + "; \"\\u2003\".isBlank() " + "\u2003".isBlank() + "; \"a\\r\\nb\\rc\".lines().count() " + "a\r\nb\rc".lines().count()); // 4, 2, true, 3
        System.out.println("  Math.clamp(15, 0, 10) " + Math.clamp(15, 0, 10) + ", Math.clamp(5L, 0, 10) returns int " + Math.clamp(5L, 0, 10) + ", Math.clamp(1, 5, 0) -> " + tryIt(() -> Math.clamp(1, 5, 0))); // 10, 5, IAE
        List<Integer> nums = new ArrayList<>(List.of(1, 2, 3)); List<Integer> rev = nums.reversed(); rev.add(0); System.out.println("  reversed() is a view: adding 0 to it made the list " + nums); // [0, 1, 2, 3]
        LinkedHashSet<String> lhs = new LinkedHashSet<>(List.of("a", "b", "c")); lhs.addFirst("c"); System.out.println("  LinkedHashSet.addFirst(\"c\") moved it: " + lhs + "; TreeSet.addFirst -> " + tryIt(() -> { new TreeSet<>(List.of(1)).addFirst(0); return null; }) + "; List.of().getFirst() -> " + tryIt(() -> List.of().getFirst())); // [c, a, b], UOE, NoSuchElement
        try { System.out.println(missing[0]); } catch (NullPointerException e) { System.out.println("  helpful NPE: " + e.getMessage()); } // names the field
    }
    static boolean args0() { return System.nanoTime() != 0; } // true, but the compiler can't know it
    static String show(String s) { return s.replace(' ', '.').replace("\t", "\\t").replace("\n", "\\n"); } // make spaces and newlines visible
    interface Act { Object run() throws Exception; }           // a call that may throw
    static String tryIt(Act a) { try { Object v = a.run(); return v == null ? "ok" : "returned " + v; } catch (Exception e) { return e.getClass().getSimpleName(); } } // result or exception name
}
```
```text
== 1. inference and the conditional operator
  yes ? 1 : 2.0 -> Double 1.0; yes ? 'a' : 0 -> Character a; Object o = yes ? 1 : "s" -> Integer
  var r = yes ? (Integer) null : 0 -> NullPointerException (the int branch makes the whole thing int, so null is unboxed)
  var list = new ArrayList<>() took [1, x] (ArrayList<Object>)
== 2. javac's rules, checked by compiling small files
  VarNoInit: cannot infer type for local variable x
  VarNull: cannot infer type for local variable n
  VarLambda: cannot infer type for local variable f
  VarField: 'var' is not allowed here
  NotExhaustive: the switch expression does not cover all possible input values
  Dominated: this case label is dominated by a preceding case label
  GuardAfter: this case label is dominated by a preceding case label
  Impossible: incompatible types: java.lang.String cannot be converted to java.lang.Integer
  OrScope: cannot find symbol
  SealedNoModifier: sealed, non-sealed or final modifiers expected
  NotPermitted: class is not allowed to extend sealed class: P (as it is not listed in its 'permits' clause)
  TextBlockSameLine: illegal text block open delimiter sequence, missing line terminator
  ReturnInSwitch: attempt to return out of a switch expression
  RecordField: field declaration must be static
  UnnamedPreview: unnamed variables are a preview feature and are disabled by default.
== 3. a new enum constant meets an old switch (separate compilation)
  exhaustive switch without default: MatchException
  the same switch with default: "other" (silently wrong)
  String switch on null: Cannot invoke "String.hashCode()" because "<local11>" is null
  with case null: null case
== 4. text blocks
  t1=a\n..b\n  t2=....a\n......b\n  t3=x.\ny\nz
  same object as the plain literal: true; stripIndent() on a runtime string: p\n..q\n; translateEscapes(): tab\tend.
== 5. records
  records with equal arrays: equals false; toString shows Pair[nums=[I@HASH, tag=t]
  Temp(NaN).equals(Temp(NaN)) true, Temp(0.0).equals(Temp(-0.0)) false (records compare doubles like Double.compare, not ==)
  components seen by reflection: [int[] nums, String tag]; superclass Record
  record pattern match called the accessor 2 times for asha (once per pattern tried)
== 6. sealed types through reflection
  Pay.isSealed true, permits [Card, Cash]; Cash.isSealed false, Coins is a Pay: true
  exhaustive switch over Pay with no default: cash (Coins)
== 7. virtual threads: facts that don't depend on timing
  state NEW, name w-0, daemon true, priority 5
  setDaemon(false): IllegalArgumentException ('false' not legal for virtual threads)
  setPriority(10) is ignored: priority 5
  in a new virtual thread: ThreadLocal fresh, InheritableThreadLocal from main
  1000 tasks on newVirtualThreadPerTaskExecutor ran on 1000 different threads (close() waited for all)
== 8. small everyday features
  Stream.toList() allows null: [a, null], add -> UnsupportedOperationException; Collectors.toList() is a ArrayList; List.of(null) -> NullPointerException
  trim() keeps the em space: 4 chars; strip() removes it: 2; "\u2003".isBlank() true; "a\r\nb\rc".lines().count() 3
  Math.clamp(15, 0, 10) 10, Math.clamp(5L, 0, 10) returns int 5, Math.clamp(1, 5, 0) -> IllegalArgumentException
  reversed() is a view: adding 0 to it made the list [0, 1, 2, 3]
  LinkedHashSet.addFirst("c") moved it: [c, a, b]; TreeSet.addFirst -> UnsupportedOperationException; List.of().getFirst() -> NoSuchElementException
  helpful NPE: Cannot load from int array because "Day52Trace.missing" is null
scratch folder removed: true
```
**Why it matters:** most of modern Java is checked by the compiler, so the fastest way to learn the rules is to ask javac, as trace 2 does. The few run-time surprises (`MatchException`, record equality, ThreadLocal copies) are exactly the ones worth remembering for interviews.
## 17c. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six JDK pieces behind modern Java, rewritten as simple code and compared with the real thing on 500 random cases each.
>
> **Picture:** taking a toy apart and rebuilding it: when it works the same as the shop one, you know how it works.

Sections 3 to 12 described what these features do. Here are six of them written as plain code and compared with the JDK on 500 random cases each: `String.stripIndent()` (the text-block algorithm), `String.translateEscapes()`, the real `SwitchBootstraps.typeSwitch` call that every pattern switch makes, record `equals`/`hashCode` with tricky doubles and nulls, `LinkedHashSet`'s sequenced methods, and `strip`/`isBlank`/`Math.clamp`. It takes well under a second.

```java
import java.lang.invoke.*;                                     // MethodHandles for SwitchBootstraps
import java.lang.runtime.SwitchBootstraps;                     // what a pattern switch calls
import java.util.*;                                            // collections

public class Day52Builtins {                                   // six simple models checked against the real JDK, 500 random cases each
    static final Random R = new Random(52);                    // fixed seed: the same cases every run
    static int pass, total;                                    // overall counters
    static void check(String name, int ok) { System.out.println(name + ": " + ok + "/500"); pass += ok; total += 500; } // one line per check
    interface Case { boolean run() throws Throwable; }         // one random case
    static int run(Case c) throws Throwable { int ok = 0; for (int i = 0; i < 500; i++) if (c.run()) ok++; return ok; } // 500 of them
    static String randLines(String alphabet, int maxLines) {   // random lines of spaces, tabs and letters
        StringBuilder sb = new StringBuilder(); int n = 1 + R.nextInt(maxLines); // how many lines
        for (int i = 0; i < n; i++) { int len = R.nextInt(8); for (int j = 0; j < len; j++) sb.append(alphabet.charAt(R.nextInt(alphabet.length()))); if (i < n - 1 || R.nextBoolean()) sb.append('\n'); } // one line
        return sb.toString(); }                                // the text

    // 1. String.stripIndent: the JLS text-block algorithm on a runtime string
    static String stripModel(String s) {                       // split, find the minimum indent, strip it and trailing white space
        List<String> lines = new ArrayList<>(Arrays.asList(s.split("\n", -1))); // the last element is the closing line ("" after a final \n)
        int min = Integer.MAX_VALUE;                           // smallest indentation
        for (int i = 0; i < lines.size(); i++) { String l = lines.get(i); boolean last = i == lines.size() - 1; if (!last && l.isBlank()) continue; int k = 0; while (k < l.length() && Character.isWhitespace(l.charAt(k))) k++; min = Math.min(min, k); } // blank lines don't count, the last line always does
        StringBuilder out = new StringBuilder();               // the result
        for (int i = 0; i < lines.size(); i++) { String l = lines.get(i); String cut = l.isBlank() ? "" : l.substring(Math.min(min, l.length())); int e = cut.length(); while (e > 0 && Character.isWhitespace(cut.charAt(e - 1))) e--; out.append(cut, 0, e); if (i < lines.size() - 1) out.append('\n'); } // strip each line
        return out.toString(); }                               // done

    // 2. String.translateEscapes: a hand-written escape reader
    static String escModel(String s) {                         // one pass over the backslashes
        StringBuilder o = new StringBuilder();                 // the result
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c != '\\') { o.append(c); continue; } char d = s.charAt(++i); // an escape starts
            switch (d) { case 'b' -> o.append('\b'); case 't' -> o.append('\t'); case 'n' -> o.append('\n'); case 'f' -> o.append('\f'); case 'r' -> o.append('\r'); case 's' -> o.append(' '); // simple escapes
                case '\'', '"', '\\' -> o.append(d); case '\n' -> { } // quotes, backslash; a line join adds nothing
                default -> { int lim = d <= '3' ? 3 : 2, v = 0, k = 0; while (k < lim && i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '7') { v = v * 8 + s.charAt(i) - '0'; i++; k++; } i--; o.append((char) v); } } } // octal: up to 3 digits if it starts with 0-3
        return o.toString(); }                                 // done
    static String randEsc() {                                  // a random string with valid escapes
        String[] parts = {"a", "b", " ", "\\t", "\\n", "\\s", "\\\\", "\\\"", "\\'", "\\\n", "\\0", "\\7", "\\12", "\\101", "\\377", "\\400", "x"}; // pieces
        StringBuilder sb = new StringBuilder(); int n = R.nextInt(8); for (int i = 0; i < n; i++) sb.append(parts[R.nextInt(parts.length)]); return sb.toString(); } // joined

    // 3. SwitchBootstraps.typeSwitch: the first label at or after restart that the object is an instance of
    static final Class<?>[] TYPES = {Object.class, Number.class, Integer.class, Long.class, CharSequence.class, String.class, StringBuilder.class, Comparable.class, Double.class}; // label types
    static final Object[] VALUES = {null, 1, 2L, 3.0, "s", new StringBuilder("b"), 'c', new int[0], List.of()}; // test objects
    static boolean typeSwitchCase() throws Throwable {         // one random case
        int n = 1 + R.nextInt(5); Class<?>[] labels = new Class<?>[n]; for (int i = 0; i < n; i++) labels[i] = TYPES[R.nextInt(TYPES.length)]; // random case labels
        CallSite cs = SwitchBootstraps.typeSwitch(MethodHandles.lookup(), "typeSwitch", MethodType.methodType(int.class, Object.class, int.class), (Object[]) labels); // what javac's invokedynamic gets
        Object v = VALUES[R.nextInt(VALUES.length)]; int restart = R.nextInt(n + 1); int real = (int) cs.dynamicInvoker().invoke(v, restart); // the real answer
        int model; if (v == null) model = -1; else { model = n; for (int i = restart; i < n; i++) if (labels[i].isInstance(v)) { model = i; break; } } // null -> -1; no match -> n
        return model == real; }                                // agree?

    // 4. record equals/hashCode: components compared like Objects.equals and Double.compare
    record Row(int a, String b, double c) { }                  // the record under test
    static boolean recordCase() {                              // one random case
        double[] ds = {0.0, -0.0, Double.NaN, 1.5, Double.POSITIVE_INFINITY}; String[] ss = {null, "x", "y"}; // tricky values
        Row p = new Row(R.nextInt(2), ss[R.nextInt(3)], ds[R.nextInt(5)]), q = new Row(R.nextInt(2), ss[R.nextInt(3)], ds[R.nextInt(5)]); // two rows
        boolean model = p.a() == q.a() && Objects.equals(p.b(), q.b()) && Double.compare(p.c(), q.c()) == 0; // the model
        return model == p.equals(q) && (!model || p.hashCode() == q.hashCode()); } // equal rows must share a hash

    // 5. LinkedHashSet as a SequencedSet: addFirst/addLast move an existing element
    static boolean seqCase() {                                 // one random case
        LinkedHashSet<Integer> real = new LinkedHashSet<>(); List<Integer> model = new ArrayList<>(); // real and model
        for (int i = 0; i < 12; i++) { int v = R.nextInt(5); switch (R.nextInt(6)) { // random operation
            case 0 -> { real.addFirst(v); model.remove(Integer.valueOf(v)); model.add(0, v); } // move or insert at the front
            case 1 -> { real.addLast(v); model.remove(Integer.valueOf(v)); model.add(v); } // move or insert at the end
            case 2 -> { real.add(v); if (!model.contains(v)) model.add(v); } // plain add keeps an existing position
            case 3 -> { if (!model.isEmpty()) { if (!real.removeFirst().equals(model.remove(0))) return false; } } // take the first
            case 4 -> { if (!model.isEmpty()) { if (!real.removeLast().equals(model.remove(model.size() - 1))) return false; } } // take the last
            default -> { real.reversed().addFirst(v); model.remove(Integer.valueOf(v)); model.add(v); } } } // the reversed view's front is the end
        return new ArrayList<>(real).equals(model) && new ArrayList<>(real.reversed()).equals(reverse(model)); } // order both ways
    static List<Integer> reverse(List<Integer> l) { List<Integer> r = new ArrayList<>(l); Collections.reverse(r); return r; } // a reversed copy

    // 6. strip / stripLeading / stripTrailing / isBlank by Character.isWhitespace, and Math.clamp
    static boolean stripCase() {                               // one random case
        String alphabet = " \t\n\u2003\u00a0\u2028ab\u3000"; String s = randLines(alphabet, 2); // includes non-breaking space (not white space) and em space (white space)
        int b = 0, e = s.length(); while (b < e && Character.isWhitespace(s.codePointAt(b))) b++; while (e > b && Character.isWhitespace(s.codePointAt(e - 1))) e--; // the model
        boolean stripOk = s.strip().equals(s.substring(b, e)) && s.isBlank() == (b == e) && s.stripLeading().equals(s.substring(b)) && s.stripTrailing().equals(s.substring(0, b == e ? 0 : e)); // all four
        long v = R.nextLong() >> R.nextInt(64); int lo = R.nextInt(201) - 100, hi = lo + R.nextInt(100); int clampModel = (int) (v < lo ? lo : v > hi ? hi : v); // clamp model
        return stripOk && Math.clamp(v, lo, hi) == clampModel; } // both agree

    public static void main(String[] args) throws Throwable {  // run all six checks
        check("1 stripIndent vs the JLS algorithm", run(() -> { String s = randLines("  \tab", 5); return s.stripIndent().equals(stripModel(s)); })); // text blocks
        check("2 translateEscapes vs a hand escape reader", run(() -> { String s = randEsc(); return s.translateEscapes().equals(escModel(s)); })); // escapes
        check("3 SwitchBootstraps.typeSwitch vs first-match", run(Day52Builtins::typeSwitchCase)); // pattern switch
        check("4 record equals/hashCode vs Double.compare model", run(Day52Builtins::recordCase)); // records
        check("5 LinkedHashSet sequenced ops vs a list", run(Day52Builtins::seqCase)); // sequenced collections
        check("6 strip/isBlank/Math.clamp vs models", run(Day52Builtins::stripCase)); // small features
        System.out.println("total " + pass + "/" + total);     // overall
    }
}
```
```text
1 stripIndent vs the JLS algorithm: 500/500
2 translateEscapes vs a hand escape reader: 500/500
3 SwitchBootstraps.typeSwitch vs first-match: 500/500
4 record equals/hashCode vs Double.compare model: 500/500
5 LinkedHashSet sequenced ops vs a list: 500/500
6 strip/isBlank/Math.clamp vs models: 500/500
total 3000/3000
```
| Built-in | The plain code inside | Time | Extra space |
|---|---|---|---|
| text block / `stripIndent()` | split into lines; minimum indentation over non-blank lines and the last line; cut it; strip trailing white space | O(n) | O(n) |
| `translateEscapes()` | copy characters; after `\` read one escape (octal: up to 3 digits if the first is 0–3, else 2) | O(n) | O(n) |
| pattern `switch` (`typeSwitch`) | `null` → −1; else the first label at or after the restart index with `isInstance`; none → label count | O(labels) per call | none |
| record `equals` | same class, then each component: `==` for ints, `Double.compare` for doubles, `Objects.equals` for references | O(components) | none |
| `LinkedHashSet.addFirst` | remove the element if present, link it at the head | O(1) | none |
| `String.strip()` | skip `Character.isWhitespace` code points from both ends | O(n) | the new string |

**Worth remembering:** none of these is magic. A pattern switch is "find the first matching label", and a text block is "cut the common margin": knowing the small code tells you every corner case.

## 18. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make the new syntax automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Model an expression tree as a sealed interface (`Num`, `Add`, `Mul`, `Neg` records) and write `eval`, `show` and `simplify` with pattern switches and nested record patterns (e.g. `case Mul(Num(var a), var e) when a == 0 -> new Num(0)`).
2. Rewrite an old `equals` and a Visitor-based class from earlier days with pattern matching; compare the line counts.
3. Fetch 1,000 URLs (or simulate 1,000 calls of 200 ms each) with a fixed pool of 10 platform threads, then with virtual threads, then with virtual threads plus a `Semaphore(50)`; time all three.
4. Write a small program that blocks inside `synchronized` on virtual threads, run it with `-Djdk.tracePinnedThreads=short`, then fix it with `ReentrantLock`.
5. LeetCode 150 (Evaluate Reverse Polish Notation) and 224 (Basic Calculator) using a sealed `Token` type and a switch expression.
6. The [Day 52 practice set](day-52-practice-problems.md): 10 problems that simulate and check these features.

## 19. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **`var`:** locals only, needs an initialiser, static type fixed at compile time; `new ArrayList<>()` → `ArrayList<Object>`.
- **Switch expressions:** `->` no fall-through, `yield` from blocks, must be exhaustive; enum/sealed need no `default` (and are better without); unknown constant at run time → `MatchException`.
- **Text blocks:** strip the minimum indentation (closing delimiter counts), strip trailing spaces (`\s` keeps one), `\` joins lines, `\n` endings.
- **Records + sealed:** data carriers + closed hierarchies = types the compiler fully knows; subclasses are `final`/`sealed`/`non-sealed`.
- **Patterns:** `instanceof String s` with flow scoping; switch with type/record patterns, `when` guards, `case null`, dominance errors; nested record patterns don't match null; `_` is preview in 21.
- **Virtual threads:** cheap threads for blocking I/O, one per task, never pooled; pinning in `synchronized` (Java 21–23) → `ReentrantLock`; limit resources with semaphores; not for CPU-bound work.
- **Small things:** helpful NPEs, `Stream.toList()` unmodifiable, `getFirst/getLast/reversed`, `Math.clamp`, `String.strip/isBlank/repeat/formatted`.

---

**Next:** [Day 52 practice problems](day-52-practice-problems.md), then [Day 53: Unit testing with JUnit 5](day-53-unit-testing-junit5.md).
