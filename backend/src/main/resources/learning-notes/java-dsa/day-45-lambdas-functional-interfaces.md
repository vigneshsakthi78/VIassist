# Day 45: Lambdas and Functional Interfaces (syntax, java.util.function, method references, capture, composition)

## 1. Simple explanation
> **In one line:** a lambda is a small piece of behaviour (a function) that you can store in a variable, pass to a method, or return, just like a number or a string.
>
> **Picture:** a recipe card. Instead of cooking for a friend, you hand them the card ("add 2 eggs, stir"). They decide **when** to cook and **how many times**. A lambda is that card: `x -> x * 2` is "double whatever you get".

Before Java 8, passing behaviour meant writing an anonymous class:
```java
Collections.sort(names, new Comparator<String>() {   // 5 lines of ceremony...
    @Override  // we replace the interface method
    public int compare(String a, String b) {  // the one method a Comparator needs
        return a.length() - b.length();              // ...for 1 line of logic (and an overflow-prone one)
    }
});
```
With a lambda:
```java
names.sort((a, b) -> Integer.compare(a.length(), b.length())); // just the logic
names.sort(Comparator.comparingInt(String::length));          // or a method reference
```

| Idea | What it is | Example |
|---|---|---|
| **Lambda expression** | An anonymous function | `(a, b) -> a + b` |
| **Functional interface** | An interface with exactly **one** abstract method: the "shape" a lambda fills | `Comparator<T>`, `Runnable`, `Function<T, R>` |
| **Method reference** | A shortcut for a lambda that just calls an existing method | `String::length`, `System.out::println` |
| **Capture** | A lambda using a local variable from outside | `int base = 10; x -> x + base` |
| **Composition** | Building bigger functions from smaller ones | `f.andThen(g)`, `p.and(q)` |

Where you meet it at work: **streams** (Day 46), sorting with comparators, event listeners and callbacks, `CompletableFuture.thenApply(...)`, `ExecutorService.submit(() -> ...)` (Day 48), `map.computeIfAbsent(k, key -> new ArrayList<>())`, Spring configuration (`http.authorizeHttpRequests(auth -> auth...)`), retry and timing wrappers, and strategy maps that replace long `switch` statements.

## 2. Key definitions
> **In one line:** the words used when talking about lambdas, each explained with an example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Functional interface** | An interface with exactly one abstract method (SAM = single abstract method) | `interface Runnable { void run(); }` |
| **`@FunctionalInterface`** | An annotation asking the compiler to check "exactly one abstract method" | optional, but documents intent |
| **Target type** | The functional interface a lambda is converted to, taken from the context | `Predicate<String> p = s -> s.isEmpty();` |
| **Method reference** | `Class::method` or `obj::method`, a lambda that only forwards to a method | `Integer::parseInt` |
| **Effectively final** | A local variable never reassigned after initialisation (even without `final`) | `int n = 5;` then never `n = 6` |
| **Capture / closure** | The lambda keeps a copy of the outside variables it uses | `x -> x * factor` |
| **Higher-order function** | A function that takes or returns functions | `Function<Integer, Function<Integer, Integer>> add = a -> b -> a + b;` |
| **Pure function** | Its result depends only on its inputs, with no side effects | `x -> x * x` |
| **Side effect** | Changing something outside the function (a field, a list, the console) | `x -> list.add(x)` |
| **Primitive specialisation** | An interface working on `int`/`long`/`double` directly, so nothing is boxed | `IntPredicate`, `ToIntFunction<T>`, `IntUnaryOperator` |
| **invokedynamic** | The bytecode instruction that creates lambda objects lazily at run time | shown by `javap -c` |
| **`LambdaMetafactory`** | The JDK class that builds the hidden class implementing your functional interface | used by invokedynamic |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Anonymous class** | A class with no name, written right where it is used | `new Runnable() { public void run() {} }` |
| **Abstract method** | A method with no body that someone else must fill in | `R apply(T t);` |
| **Default method** | An interface method that already has a body | `andThen` in `Function` |
| **Infer** | The compiler works something out by itself | it knows `s` is a `String` in `Predicate<String> p = s -> ...` |
| **Receiver** | The object a method is called on | in `s.length()`, `s` is the receiver |
| **Bound / unbound reference** | Bound: the object is fixed now (`str::length`). Unbound: the object comes as the first argument (`String::length`) | |
| **Boxing** | Wrapping an `int` in an `Integer` object | `Integer x = 5;` |
| **Short-circuit** | Stopping early when the answer is already known | `false && anything` never looks at `anything` |
| **Curry** | Turning a 2-input function into a function that returns a function | `a -> b -> a + b` |
| **Memoise** | Remembering answers so you never compute the same one twice | a `Map<Integer, Long>` for Fibonacci |
| **Bytecode** | The instructions inside a `.class` file that the JVM runs | `iadd` adds two ints |
| **Hidden class** | A class made at run time that no other code can find by name | `Day45Trace$$Lambda/0x...` |
| **Call site** | One place in the code where a call happens | each `invokedynamic` is one call site |
| **JIT / inline** | The JVM compiles hot code to machine code and copies small methods into their callers | a tiny lambda can disappear completely |
| **Escape analysis** | The JIT notices an object never leaves a method, so it need not create it | a capturing lambda used only locally |
| **Megamorphic** | One call site that sees many different classes, so the JIT cannot inline | `f.apply(x)` called with 10 different lambdas |
| **Data race** | Two threads change the same value at the same time and updates get lost | `count[0]++` in a parallel stream |
| **Stack overflow** | Too many calls inside calls: the thread's call stack runs out of room | a 10,000-step `andThen` chain |
| **Overload** | Two methods with the same name but different parameter types | `submit(Runnable)` and `submit(Callable)` |
| **Strategy** | A piece of behaviour you pick at run time | a `Map<String, IntBinaryOperator>` of calculator operations |

## 3. Lambda syntax, from long to short
> **In one line:** `(parameters) -> expression` or `(parameters) -> { statements; }`; types, parentheses and braces can be dropped when the compiler can work them out.
>
> **Picture:** a form you can fill in fully or in shorthand, like writing "Mon" instead of "Monday" when everyone already knows what you mean.

| Form | Example | When |
|---|---|---|
| No parameters | `() -> 42` | `Supplier<Integer>`, `Runnable` (`() -> doWork()`) |
| One parameter, no parentheses | `s -> s.length()` | exactly one parameter without a type |
| Typed parameters | `(String s) -> s.length()` | to help inference, or for clarity |
| `var` parameters (Java 11) | `(var a, var b) -> a + b` | to put annotations on them: `(@NonNull var s) -> ...` |
| Two or more parameters | `(a, b) -> a + b` | parentheses required |
| Block body | `x -> { int y = x * 2; return y + 1; }` | several statements; needs `return` if a value is expected |
| Expression body | `x -> x * 2 + 1` | one expression; its value is returned automatically |

**Dry run: turning an anonymous class into a method reference, step by step**

| Step | Code | What was removed |
|---|---|---|
| 1 | `new Function<String, Integer>() { public Integer apply(String s) { return s.length(); } }` | (the starting point) |
| 2 | `(String s) -> { return s.length(); }` | the class, the method name and the return type: the target type tells the compiler |
| 3 | `(String s) -> s.length()` | the braces and `return`: one expression |
| 4 | `s -> s.length()` | the parameter type: inferred from `Function<String, Integer>` |
| 5 | `String::length` | the parameter itself: the lambda only calls one method on its argument |

**Rules:**
- A lambda **has no type of its own**. It needs a **target type**: `var f = x -> x;` doesn't compile ("cannot infer type"), but `Function<Integer, Integer> f = x -> x;` does.
- You can't mix: either all parameters typed or none (`(int a, b) -> ...` is an error), and `var` can't be mixed with explicit types.
- A lambda parameter or local can't **shadow** a local variable of the enclosing method: `int x = 1; Function<Integer, Integer> f = x -> x;` is "variable x is already defined".
- `return` in a lambda returns from the **lambda**, not from the enclosing method. And `break`/`continue` can't jump out of it.

## 4. Functional interfaces and the java.util.function toolbox
> **In one line:** the JDK ships 43 ready-made functional interfaces in `java.util.function`. Learn the six families (Function, BiFunction, Supplier, Consumer, Predicate, Operator), and the rest are combinations or primitive versions.
>
> **Picture:** standard plug sockets. Any appliance (lambda) with the matching plug shape (parameters and return type) fits the socket (interface), so libraries and your code connect without adapters.

| Interface | Method | Takes → returns | Typical use |
|---|---|---|---|
| `Function<T, R>` | `R apply(T t)` | T → R | transform: `String::length` |
| `BiFunction<T, U, R>` | `R apply(T t, U u)` | T, U → R | `map.merge(k, v, (old, nw) -> old + nw)` |
| `Supplier<T>` | `T get()` | () → T | lazy values, factories: `ArrayList::new` |
| `Consumer<T>` | `void accept(T t)` | T → nothing | side effects: `System.out::println` |
| `BiConsumer<T, U>` | `void accept(T t, U u)` | T, U → nothing | `map.forEach((k, v) -> ...)` |
| `Predicate<T>` | `boolean test(T t)` | T → boolean | filters: `String::isEmpty` |
| `BiPredicate<T, U>` | `boolean test(T t, U u)` | T, U → boolean | `(s, n) -> s.length() > n` |
| `UnaryOperator<T>` | `T apply(T t)` | T → T | `String::toUpperCase`; extends `Function<T, T>` |
| `BinaryOperator<T>` | `T apply(T a, T b)` | T, T → T | `Integer::sum`, reductions; extends `BiFunction<T, T, T>` |

**Primitive versions** avoid boxing (`Integer` objects) in hot code:
- `IntFunction<R>` (int → R), `ToIntFunction<T>` (T → int), `IntUnaryOperator` (int → int), `IntBinaryOperator` (int, int → int), `IntPredicate`, `IntConsumer`, `IntSupplier`, `IntToLongFunction`, `ObjIntConsumer<T>`, and the same for `Long` and `Double`.
- `BooleanSupplier` is the only boolean one. There's no `CharFunction` or `FloatFunction`, so use `int` and `double`.

**Older functional interfaces you already know:** `Runnable` (() → void), `Callable<V>` (() → V, may throw checked exceptions), `Comparator<T>` ((T, T) → int), `ActionListener`, `FileFilter`.

**Writing your own:**
```java
@FunctionalInterface                                   // the compiler checks: exactly one abstract method
interface TriFunction<A, B, C, R> {                    // the JDK has no 3-argument Function
    R apply(A a, B b, C c);                            // the single abstract method
    default <V> TriFunction<A, B, C, V> andThen(Function<? super R, ? extends V> after) { // defaults are allowed
        return (a, b, c) -> after.apply(apply(a, b, c)); // compose with a Function
    }
}
TriFunction<Integer, Integer, Integer, Integer> vol = (l, w, h) -> l * w * h; // fill it with a lambda
```
- **Default and static methods don't count** towards "one abstract method". Neither do abstract methods that match public `Object` methods: `Comparator` declares `boolean equals(Object)` and is still functional.
- Prefer the standard interfaces; write your own when you need a meaningful name (`OrderValidator`), a checked exception in the signature, or more than two parameters.

## 5. Method references: four kinds
> **In one line:** a method reference is a lambda that only forwards its arguments to one existing method; there are four kinds, depending on where the receiver object comes from.
>
> **Picture:** a speed-dial button on a phone. Instead of typing the whole number (writing the lambda), you press "2" and it calls the right person (method).

| Kind | Syntax | Lambda equivalent | Example |
|---|---|---|---|
| Static method | `Class::staticMethod` | `x -> Class.staticMethod(x)` | `Integer::parseInt`, `Math::max` |
| Instance method of a **particular** object | `obj::method` | `x -> obj.method(x)` | `System.out::println`, `this::validate` |
| Instance method of an **arbitrary** object of a type | `Class::instanceMethod` | `(x, y) -> x.instanceMethod(y)`: the first argument becomes the receiver | `String::length`, `String::compareToIgnoreCase` |
| Constructor | `Class::new` | `x -> new Class(x)` | `ArrayList::new`, `int[]::new` (`n -> new int[n]`) |

**Dry run: what does `String::compareTo` become?** The target is `Comparator<String>`, whose method is `int compare(String a, String b)`.

| Step | Reasoning |
|---|---|
| 1 | `compareTo` isn't static, and no object is given before `::`, so it's the "arbitrary object" kind |
| 2 | The **first** parameter (`a`) becomes the receiver |
| 3 | The remaining parameter (`b`) becomes the argument |
| 4 | Result: `(a, b) -> a.compareTo(b)`, which is natural order |

**Gotchas:**
- `obj::method` evaluates `obj` **once, immediately**. `System.out::println` captures the current `System.out`, and `nullRef::toString` throws `NullPointerException` right away, not when called. The lambda `() -> nullRef.toString()` would fail only when called.
- Overloaded methods can make a reference ambiguous, for example `Integer::toString` as a `Function<Integer, String>` (static `toString(int)` or instance `toString()`?). It doesn't compile; use a lambda.
- `ArrayList::new` matches `Supplier<ArrayList>` (no arguments) **and** `Function<Integer, ArrayList>` (initial capacity); the target type picks one.

## 6. Capture and "effectively final"
> **In one line:** a lambda may read local variables from the enclosing method only if they're never reassigned (effectively final), because the lambda gets a **copy** of the value, not the variable.
>
> **Picture:** taking a photo of a whiteboard. Your photo (the lambda's copy) shows what was written when you took it. If people could keep rewriting the board, nobody would know which version your photo should match, so Java requires that the board never changes once photographed.

```java
int base = 10;                                   // effectively final: never reassigned
IntUnaryOperator add = x -> x + base;            // captures a copy of base (10)
// base = 11;                                    // would make the line above a compile error

int[] counter = {0};                             // the "array trick": the reference is final...
Runnable inc = () -> counter[0]++;               // ...but the contents can change (works, but is a smell)
AtomicInteger safe = new AtomicInteger();        // the thread-safe version
Runnable inc2 = safe::incrementAndGet;           // fine in parallel code too
```
**Why the rule exists:**
1. **Lifetime:** local variables live on the stack and vanish when the method returns, but the lambda may run later (on another thread, after the method has finished). So the value is **copied** into the lambda object, and a copy of something that keeps changing would be confusing.
2. **Thread safety:** without the rule, lambdas running on other threads would share mutable locals, a source of data races.

**What can be captured, and how:**

| Captured thing | Rule | Notes |
|---|---|---|
| Local variable / parameter | must be effectively final | its value is copied |
| Instance field (`this.count`) | any field, even mutable | the lambda captures `this`, so it reads the **current** field value each time |
| Static field | anything | no capture at all |
| `this` | captured implicitly when you use a field or method | **memory leak risk**: a long-lived lambda keeps the whole enclosing object alive |

**Dry run: `this` in a lambda vs in an anonymous class**

| Code inside class `Outer` | `this` refers to | Prints something like (the hash part varies) |
|---|---|---|
| `Runnable r = () -> System.out.println(this);` | the enclosing `Outer` object | `Outer@1b6d3586` |
| `Runnable r = new Runnable() { public void run() { System.out.println(this); } };` | the anonymous `Runnable` object | `Outer$1@4554617c` |

A lambda doesn't introduce a new scope for names: `this`, `super` and local names mean the same as just outside it. An anonymous class is a real class with its own `this`, and it can shadow names. (Section 9 runs this.)

## 7. Composing functions
> **In one line:** default methods like `andThen`, `compose`, `and`, `or`, `negate` and `thenComparing` let you build big behaviour from small, tested pieces.
>
> **Picture:** LEGO bricks. Each brick (small lambda) is simple; snapping them together (composition) builds the whole model without new bricks.

```java
Function<Integer, Integer> plus2 = x -> x + 2;          // f
Function<Integer, Integer> times3 = x -> x * 3;         // g
plus2.andThen(times3).apply(5);                         // g(f(5)) = (5 + 2) * 3 = 21
plus2.compose(times3).apply(5);                         // f(g(5)) = 5 * 3 + 2 = 17
Function.<Integer>identity();                           // x -> x, useful as a neutral starting point

Predicate<String> nonEmpty = s -> !s.isEmpty();         // simple predicates...
Predicate<String> shortWord = s -> s.length() < 5;      // ...
Predicate<String> both = nonEmpty.and(shortWord);       // short-circuit AND
Predicate<String> notShort = Predicate.not(shortWord);  // Java 11; same as shortWord.negate()

Consumer<String> log = s -> System.out.print("[" + s + "]"); // consumers chain too
Consumer<String> twice = log.andThen(log);              // runs log, then log again

BinaryOperator<Integer> larger = BinaryOperator.maxBy(Comparator.naturalOrder()); // (a, b) -> the larger
```

**Dry run: `andThen` vs `compose` with x = 5**

| Expression | Order | Steps | Result |
|---|---|---|---|
| `plus2.andThen(times3)` | plus2 **first**, then times3 | 5 → 7 → 21 | 21 |
| `plus2.compose(times3)` | times3 **first**, then plus2 | 5 → 15 → 17 | 17 |

Memory hook: **`f.andThen(g)` reads left to right; `f.compose(g)` reads like maths, f(g(x)).**

**Corner: a very long chain overflows the stack.** `f.andThen(g)` returns a new lambda that calls f, then g. Chaining 10,000 steps in a loop builds 10,000 nested lambdas, and one call goes 10,000 calls deep. On this box (JDK 21, default stack), 5,000 `andThen` steps worked and 10,000 threw `StackOverflowError` (Day 45 practice problems 1 and 4). For long, data-driven chains, keep a `List<LongUnaryOperator>` and loop over it instead.

**Currying** (a function that returns a function):
```java
Function<Integer, Function<Integer, Integer>> add = a -> b -> a + b; // a curried adder
Function<Integer, Integer> add10 = add.apply(10);                  // "partially applied": b -> 10 + b
add10.apply(5);                                                    // 15
```

## 8. Checked exceptions and lambdas
> **In one line:** standard functional interfaces don't declare checked exceptions, so a lambda calling `Files.readString` (`IOException`) doesn't compile in `map(...)`; wrap it, use a custom interface, or use a loop.
>
> **Picture:** a conveyor belt with no room for a "problem" tray. If an item might be damaged (a checked exception), you have to deal with it at the station itself; you can't put it on the belt and hope.

```java
paths.stream().map(p -> Files.readString(p))            // compile error: unreported IOException
    .toList();  // collect the results into a list

paths.stream().map(p -> {                               // fix 1: catch and wrap inside the lambda
    try { return Files.readString(p); }                 // the checked call
    catch (IOException e) { throw new UncheckedIOException(e); } // rethrow unchecked, keep the cause
}).toList();  // end of the lambda, then collect

@FunctionalInterface interface IOFunction<T, R> { R apply(T t) throws IOException; } // fix 2: own interface
static <T, R> Function<T, R> unchecked(IOFunction<T, R> f) {                       // an adapter
    return t -> { try { return f.apply(t); } catch (IOException e) { throw new UncheckedIOException(e); } };  // call f; turn IOException into UncheckedIOException, keeping the cause
}
paths.stream().map(unchecked(Files::readString)).toList(); // reusable and readable
```
Fix 3: a plain `for` loop, which can simply declare `throws IOException`. It's often the clearest choice. Avoid "sneaky throw" tricks that hide checked exceptions from the compiler: callers can no longer catch them by type.

## 9. How it works inside: invokedynamic, hidden classes, and what a lambda costs
> **In one line:** javac turns the lambda body into a private method and emits an `invokedynamic` instruction. On first use, `LambdaMetafactory` spins up a hidden class implementing the interface. A non-capturing lambda then becomes one shared object; a capturing lambda creates a small object holding the captured values each time it is evaluated.
>
> **Picture:** a vending machine that is only built the first time someone asks for a snack. After that, every request for the same snack (a non-capturing lambda) gets the same pre-packed item instantly, while custom orders (capturing lambdas) are wrapped fresh each time with the customer's details on the label.

**1. What javac generates.** For
```
Runnable r = () -> System.out.println("hi");
int base = 10;
IntUnaryOperator f = x -> x + base;
```
`javap -c -p` (JDK 21) shows:
```
       0: invokedynamic #7,  0     // InvokeDynamic #0:run:()Ljava/lang/Runnable;
      10: invokedynamic #11,  0    // InvokeDynamic #1:applyAsInt:(I)Ljava/util/function/IntUnaryOperator;
  private static void lambda$main$0();
  private static int lambda$main$1(int, int);
    Code:
       0: iload_1
       1: iload_0
       2: iadd
       3: ireturn
```
- Each lambda body became a **private static method** (`lambda$main$0`, `lambda$main$1`). It would be an instance method if it used `this`.
- The captured `base` became an **extra first parameter**: `lambda$main$1(int base, int x)` computes `x + base`. That's what "capturing a copy" means in bytecode.
- No `.class` file is generated per lambda (anonymous classes produce `Outer$1.class`). The first time each `invokedynamic` runs, `LambdaMetafactory` creates a **hidden class** in memory, and later executions reuse the linked call site.

**2. Run it yourself.**
```java
import java.util.*;                                                     // HashMap, Map
import java.util.function.*;                                            // Supplier, IntUnaryOperator, Function

public class LambdaInside {  // shows what a lambda really is at run time
    static Supplier<String> nonCapturing() { return () -> "hi"; }       // uses nothing from outside
    static IntUnaryOperator capturing(int base) { return x -> x + base; } // captures base

    String name = "Outer instance";                                     // a field to show what "this" means
    void thisDemo() {                                                   // compare a lambda and an anonymous class
        Runnable lambda = () -> System.out.println("lambda this: " + this.name); // this = the LambdaInside object
        Runnable anon = new Runnable() {                                // a real class with its own this
            String name = "anonymous object";                           // shadows the outer field
            public void run() { System.out.println("anonymous this: " + this.name); } // this = the Runnable
        };
        lambda.run();                                                   // Outer instance
        anon.run();                                                     // anonymous object
    }

    static Map<Integer, Long> memo = new HashMap<>();                   // memo table for the trap below
    static long fib(int n) {                                            // memoised Fibonacci, the WRONG way
        if (n < 2) return n;                                            // base cases
        return memo.computeIfAbsent(n, k -> fib(k - 1) + fib(k - 2));   // recursion modifies the map inside computeIfAbsent
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println("non-capturing, same object each time: " + (nonCapturing() == nonCapturing())); // one shared instance
        System.out.println("capturing, same object each time: " + (capturing(1) == capturing(1)));        // a new object per evaluation
        Supplier<String> s = nonCapturing();                            // look at the generated class
        System.out.println("class: " + s.getClass().getName().replaceAll("0x[0-9a-f]+", "0x...") + ", hidden: " + s.getClass().isHidden()); // a hidden class

        new LambdaInside().thisDemo();                                  // this in a lambda vs an anonymous class

        String nothing = null;                                          // a null receiver
        try { Supplier<String> ref = nothing::toUpperCase; }            // obj::method evaluates obj NOW...
        catch (NullPointerException e) { System.out.println("method reference on null: NPE when CREATED"); } // ...so it fails here
        Supplier<String> lam = () -> nothing.toUpperCase();             // the lambda form...
        System.out.println("lambda on null: created fine, fails only when called"); // ...is lazy

        try { fib(30); }                                                // recursive computeIfAbsent
        catch (ConcurrentModificationException e) { System.out.println("recursive computeIfAbsent: ConcurrentModificationException"); } // Java 9+ detects it

        int n = 20_000_000;                                             // cost of boxing in functional code
        Function<Integer, Integer> boxed = x -> x + 1;                  // Integer -> Integer: boxes and unboxes
        IntUnaryOperator prim = x -> x + 1;                             // int -> int: no objects
        for (int round = 0; round < 3; round++) {                       // warm up, print the last round
            long t0 = System.nanoTime(); long a = 0;                    // time the boxed version
            for (int i = 0; i < n; i++) a += boxed.apply(i & 1023);     // the small values hit the Integer cache only below 128
            long t1 = System.nanoTime(); long b = 0;                    // time the primitive version
            for (int i = 0; i < n; i++) b += prim.applyAsInt(i & 1023); // plain int arithmetic
            long t2 = System.nanoTime();                                // done
            if (round == 2) System.out.printf("20M calls: Function<Integer,Integer> %d ms, IntUnaryOperator %d ms (same sum: %b)%n", (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, a == b); // results
        }
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
non-capturing, same object each time: true
capturing, same object each time: false
class: LambdaInside$$Lambda/0x..., hidden: true
lambda this: Outer instance
anonymous this: anonymous object
method reference on null: NPE when CREATED
lambda on null: created fine, fails only when called
recursive computeIfAbsent: ConcurrentModificationException
20M calls: Function<Integer,Integer> 52 ms, IntUnaryOperator 5 ms (same sum: true)
```

What the output shows:
- A non-capturing lambda is created once and reused, while a capturing one creates a new object per evaluation (cheap, but not free in a hot loop). The JLS doesn't promise either behaviour, so never compare lambdas with `==` in real code.
- The lambda's class is a **hidden class** (`...$$Lambda/0x...`), invisible to normal class loading.
- `this` inside a lambda is the enclosing object.
- `obj::method` evaluates `obj` immediately, while the lambda is lazy.
- Modifying a `HashMap` from inside its own `computeIfAbsent` is detected and rejected. For memoisation, use `get` + `put`, or an array.
- Boxing makes a generic `Function<Integer, Integer>` noticeably slower than `IntUnaryOperator`. Often the JIT removes much of the boxing, but not reliably.

## 10. Cost summary
> **In one line:** lambdas are cheap; what costs is boxing, capturing in hot loops, and long chains of tiny calls the JIT can't inline.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs.

| Thing | Cost | Notes |
|---|---|---|
| First execution of a lambda expression | microseconds (links the call site, spins a hidden class) | once per lambda in the code, at first use |
| Non-capturing lambda, later uses | about free | the same instance every time (HotSpot behaviour) |
| Capturing lambda | one small object per evaluation | often removed by escape analysis |
| Calling through an interface | about a direct call once the JIT inlines it | megamorphic call sites (many lambda classes at one spot) are slower |
| `Function<Integer, Integer>` vs `IntUnaryOperator` | boxing: several times slower in the measurement above | use primitive specialisations in hot paths |
| Method reference vs lambda | the same | `String::length` is not faster than `s -> s.length()` |

## 11. Common mistakes
> **In one line:** the lambda mistakes that show up in reviews and interviews, with the fix.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Modifying a captured local** (`count++` inside a lambda): doesn't compile. Fix: use a stream reduction (`count()`, `sum()`), or an `AtomicInteger` if you really need a side effect.
2. **The array trick in parallel code** (`int[] c = {0}; list.parallelStream().forEach(x -> c[0]++)`): a data race, giving wrong counts. Fix: `count()`, `LongAdder`, or `AtomicLong`.
3. **Side effects in lambdas passed to streams** (adding to an outside list in `map`). Fix: `collect(...)` (Day 46).
4. **Long multi-line lambdas.** Fix: extract a named private method and use a method reference (`this::validateOrder`).
5. **Comparator by subtraction** (`(a, b) -> a - b`). Fix: `Integer.compare` / `Comparator.comparingInt`.
6. **Confusing `andThen` and `compose`**: `f.andThen(g)` is g(f(x)); `f.compose(g)` is f(g(x)).
7. **Checked exceptions** in `map`/`forEach`. Fix: a wrapper with `UncheckedIOException` (keeping the cause), a custom interface, or a loop.
8. **`obj::method` on a null `obj`**: NPE at creation, not at call time.
9. **Recursive `computeIfAbsent`** for memoisation: `ConcurrentModificationException` (HashMap) or a deadlock or `IllegalStateException` ("Recursive update") in `ConcurrentHashMap`. Fix: `get` then `put`.
10. **Capturing `this` in long-lived callbacks** (listeners, caches), which keeps big objects alive: a memory leak. Fix: capture only what's needed, or unregister.
11. **Boxing in hot paths** (`Function<Integer, Integer>` over millions of values). Fix: `IntUnaryOperator`, `IntStream`.
12. **Ambiguous overloads**: `executor.submit(() -> doWork())` can match `Runnable` or `Callable`. Fix: cast or use a block body to make the intent clear.

## 12. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review lambda code.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Target type** | Is there a functional interface for the lambda to become? | `var f = x -> x;` doesn't compile |
| **Effectively final** | Captured locals never reassigned, including later in the method | move the assignment, or copy into a new final variable |
| **null** | null receivers of method references; null inputs to `Function`s | `Objects::nonNull` as a filter |
| **Exceptions** | checked exceptions can't escape standard interfaces | a wrapper keeping the cause |
| **Order of composition** | `andThen` vs `compose`; `and`/`or` short-circuit left to right | `p.and(q)` doesn't call q if p is false |
| **Side effects** | lambdas in streams should be pure; order of execution isn't guaranteed in parallel | `peek` only for debugging |
| **Thread safety** | captured mutable objects shared between threads | `AtomicInteger`, `ConcurrentHashMap` |
| **Boxing** | generic interfaces box primitives | `ToIntFunction`, `IntPredicate` |
| **Overloads** | `Runnable` vs `Callable`; `Consumer` vs `Function` targets | add a cast or a typed parameter |
| **Serialization** | lambdas are serializable only if the target type is (`(Runnable & Serializable) () -> ...`) | rarely needed; avoid |
| **Identity** | never compare lambdas with `==`; no meaningful `equals` | store the reference if you need to unregister |
| **Recursion** | a lambda can't refer to itself directly while being defined | use a method, or a field holding it |
| **Chain depth** | thousands of `andThen`/`and`/`thenComparing` links nest calls that deep | 10,000 `andThen` steps threw `StackOverflowError`; loop over a `List` instead |

### More corners (checked in the runnable sections below)
- **Mixing `var` with a typed parameter** (`(var a, int b) -> ...`) fails exactly like mixing typed and untyped ones (14b, trace 2).
- **`break` inside a lambda body**, even when the lambda sits inside a loop, is "break outside switch or loop" (14b, trace 2).
- **Two lambdas with the same text** at different places get different hidden classes; the same capturing lambda evaluated three times gives three objects of one class (14b, trace 6).
- **A lambda that uses a field** becomes a private *instance* method, not a static one (14b, trace 1).
- **`System.out::println` keeps the old stream** after `System.setOut`; the lambda form follows the new one (14b, trace 5).
- **`BinaryOperator.maxBy` keeps the first element on a tie**, and so does `minBy` (14c).
- **`Map.merge` removes the key** when the function returns `null`; `computeIfAbsent` stores nothing when the function returns `null` (14c).
- **A ternary mixing `int` and `Integer`** unboxes: `old == null ? v : f.apply(old, v)` throws `NullPointerException` when `f` returns `null`. Write `Integer.valueOf(v)`. (This bit the first version of section 14c.)

## 13. Interview questions with answers
> **In one line:** the lambda questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a functional interface?** An interface with exactly one abstract method, so a lambda or method reference can implement it. Default and static methods, and methods matching `Object`'s public methods, don't count. `@FunctionalInterface` makes the compiler check it.
2. **Lambda vs anonymous class?** A lambda has no own `this` (it refers to the enclosing object), can't have state or multiple methods, and creates no `.class` file: it's linked through invokedynamic and a hidden class. An anonymous class can implement interfaces with several methods, extend classes, have fields, and shadow names.
3. **Why must captured variables be effectively final?** The lambda receives a copy of the value, because it may run after the method returned or on another thread. Allowing changes would make the copy inconsistent and invite data races.
4. **Name the main interfaces in java.util.function.** Function, BiFunction, Supplier, Consumer, BiConsumer, Predicate, BiPredicate, UnaryOperator, BinaryOperator, plus primitive versions like IntPredicate and ToIntFunction.
5. **What are the four kinds of method references?** Static (`Integer::parseInt`), a bound instance (`System.out::println`), an unbound instance whose first parameter is the receiver (`String::length`), and a constructor (`ArrayList::new`).
6. **How are lambdas implemented?** javac moves the body into a private (usually static) method and emits invokedynamic. At first execution, LambdaMetafactory creates a hidden class implementing the interface that calls that method. Captured values become fields or extra arguments.
7. **`andThen` vs `compose`?** `f.andThen(g)` = g(f(x)); `f.compose(g)` = f(g(x)).
8. **How do you handle checked exceptions in lambdas?** Catch inside and rethrow unchecked (keeping the cause), define a functional interface that declares the exception plus an adapter, or use a plain loop.
9. **Is a lambda an object?** Yes: evaluating a lambda expression yields an instance of a (hidden) class implementing the functional interface. Its identity isn't specified, so don't rely on `==`.
10. **What does `this` mean inside a lambda?** The same as just outside it: the enclosing instance. Inside an anonymous class it's the anonymous object.
11. **Can a lambda throw an exception?** Yes, any unchecked exception, and checked ones only if the functional interface's method declares them (like `Callable.call() throws Exception`).
12. **What is `Supplier` useful for?** Lazy or repeated creation: `Optional.orElseGet(supplier)` only calls it when needed (unlike `orElse(value)`), `ThreadLocal.withInitial`, factories, `Logger.debug(Supplier<String>)` to avoid building messages that won't be logged.

13. **What does javac generate for a lambda that uses a field?** A private *instance* method `lambda$f$0`, because it needs `this`; a lambda that uses only parameters and captured locals becomes a private *static* method (14b, trace 1).
14. **Why does an anonymous class produce `Outer$1.class` but a lambda no file?** The anonymous class is a real class compiled ahead of time; the lambda's class is spun up in memory at run time by `LambdaMetafactory` as a hidden class (14b, trace 1).
15. **Which overload does `submit(() -> 42)` pick, `Runnable` or `Callable`?** `Callable`: the body returns a value, which a `Runnable` cannot. `() -> {}` and `() -> System.out.flush()` (a void call) pick `Runnable` (14b, trace 8).
16. **Does `p.or(q)` call q when p is true?** No. `and` and `or` short-circuit exactly like `&&` and `||` (14b, trace 3 and 14c).
17. **What happens with a 10,000-step `andThen` chain?** Each step is a call inside a call, so one `apply` goes 10,000 levels deep. On this box 5,000 worked and 10,000 threw `StackOverflowError`; a `List` of steps in a loop handles 100,000 (14b, trace 4).

## 14. Scenario-based questions
> **In one line:** real work situations where lambdas make code cleaner, faster or safer, or cause a bug.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A 200-line `switch` maps report types to formatting logic and keeps growing.** Replace it with a `Map<ReportType, Function<Data, String>>` (or an `EnumMap`) of strategies. Adding a type is now adding one entry, and each strategy can be tested on its own.
2. **A logging call `log.debug("State: " + bigObject.dump())` costs 15 % CPU even with debug off.** The string is built before `debug` checks the level. Use the supplier form `log.debug(() -> "State: " + bigObject.dump())` (java.util.logging and Log4j 2 support it), or guard with `isDebugEnabled()`.
3. **A teammate counts matching orders with `int[] count = {0}; orders.parallelStream().forEach(o -> { if (o.isLate()) count[0]++; });` and gets different numbers each run.** A data race on `count[0]`. Use `orders.parallelStream().filter(Order::isLate).count()`.
4. **A desktop app leaks memory: closed windows are never garbage-collected.** Each window registered a lambda listener on a global event bus, and the lambda captures `this` (the window). Unregister the listener when the window closes (keeping the lambda reference to do so), or use weak listeners.
5. **A file-processing stream doesn't compile because `Files.lines(path)` throws `IOException` inside `flatMap`.** Write a small `unchecked(...)` adapter that wraps in `UncheckedIOException`, then catch `UncheckedIOException` at the boundary and rethrow `getCause()`. Close each `Files.lines` stream (try-with-resources in a helper method).
6. **A memoised recursive pricing function using `cache.computeIfAbsent(key, k -> compute(k))` throws `ConcurrentModificationException` in production.** `compute` recursively calls `computeIfAbsent` on the same `HashMap`. Use `get`, compute, then `put` (or an explicit recursion with a separate memo array).
7. **Validation rules for a signup form must be configurable.** Use a `List<Function<Form, Optional<String>>>` of validators, run in order and collecting the error messages. Rules are added by configuration, and each rule is a tiny testable lambda (practice problem 9).
8. **A retry helper is copy-pasted around ten HTTP calls.** Write `static <T> T retry(int times, Supplier<T> call)`, a higher-order function taking the call as a lambda, and reuse it: `retry(3, () -> client.get(url))`. Handle only retryable exceptions, and back off between attempts (Day 42 practice 6).

9. **"After we redirect `System.out` in a test, some log lines still appear on the console."**
   Those call sites hold `System.out::println`, which bound the old stream when the reference was created. Use `s -> System.out.println(s)` or inject a `PrintStream` (14b, trace 5).
10. **"A rule engine builds one `Predicate` per rule with `and`, and with 20,000 rules it crashes."**
    The chain is 20,000 calls deep. Keep the rules in a `List<Predicate<T>>` and loop with `allMatch` (14b, trace 4).
11. **"A word-count job using `map.merge(word, 1, (a, b) -> a + b == 0 ? null : a + b)` loses words."**
    A `null` result from `merge` removes the key. Check whether that was intended (14c).
12. **"Our memo cache switched from `HashMap` to `ConcurrentHashMap` and now throws `IllegalStateException: Recursive update`."**
    The recursion calls `computeIfAbsent` inside `computeIfAbsent`. Both maps reject it, in different ways. Compute first, then `putIfAbsent` (14b, trace 7).

## 14b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small programs that check the generated bytecode, the compile rules, composition, chain depth, binding, identity, recursive memoising and checked exceptions.
>
> **Picture:** a test drive: the rules in the note are the manual, and these runs take the car out on the road to prove them.

Eight small runs that check this note's claims. Traces 1 and 2 use **javac as a library**: the code is compiled in memory (no files written), and trace 1 loads the result and lists the generated `lambda$` methods by reflection, instead of running `javap`.

```java
import java.io.*;                                              // PrintStream, ByteArrayOutputStream, IOException
import java.lang.reflect.*;                                    // Method, Modifier
import java.net.URI;                                           // names for in-memory sources
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // Callable, ConcurrentHashMap
import java.util.function.*;                                   // the functional interfaces
import javax.tools.*;                                          // javac as a library

public class Day45Trace {                                      // eight small runs that check the note's claims
    static Map<String, byte[]> classes = new TreeMap<>();      // class files produced by the last in-memory compile

    static String compile(String src) {                        // compiles one class T in memory; returns "ok" or the first error
        classes.clear();                                       // forget earlier output
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); // javac and its messages
        JavaFileObject f = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) { @Override public CharSequence getCharContent(boolean b) { return src; } }; // source in memory
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(dc, null, null)) { @Override public JavaFileObject getJavaFileForOutput(Location l, String n, JavaFileObject.Kind k, FileObject s) { // class files go to memory, not disk
            return new SimpleJavaFileObject(URI.create("mem:///" + n + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream() { @Override public void close() { classes.put(n, toByteArray()); } }; } }; } }; // keep the bytes
        boolean ok = jc.getTask(null, fm, dc, List.of("-Xlint:none", "-proc:none"), null, List.of(f)).call(); // compile
        if (ok) return "ok";                                   // compiled
        String m = dc.getDiagnostics().get(0).getMessage(Locale.ROOT); return "error: " + m.lines().findFirst().orElse(m); } // first line of the first error
    static Class<?> load(String name) throws Exception {       // loads a class from the in-memory bytes
        ClassLoader cl = new ClassLoader(Day45Trace.class.getClassLoader()) { @Override protected Class<?> findClass(String n) throws ClassNotFoundException { byte[] b = classes.get(n); if (b == null) throw new ClassNotFoundException(n); return defineClass(n, b, 0, b.length); } }; // a tiny loader
        return cl.loadClass(name); }                           // the class

    interface IOFunction<T, R> { R apply(T t) throws IOException; } // section 8's own interface
    static <T, R> Function<T, R> unchecked(IOFunction<T, R> f) { return t -> { try { return f.apply(t); } catch (IOException e) { throw new UncheckedIOException(e); } }; } // section 8's adapter
    static String which(Runnable r) { return "Runnable"; }     // overload 1
    static String which(Callable<?> c) { return "Callable"; }  // overload 2
    static int n = 0;                                          // a counter for short-circuit checks
    static Map<Integer, Long> memo = new HashMap<>();          // HashMap memo for trace 7
    static long fibH(int k) { return k < 2 ? k : memo.computeIfAbsent(k, x -> fibH(x - 1) + fibH(x - 2)); } // the wrong memo on HashMap
    static Map<Integer, Long> cmemo = new ConcurrentHashMap<>(); // ConcurrentHashMap memo for trace 7
    static long fibC(int k) { return k < 2 ? k : cmemo.computeIfAbsent(k, x -> fibC(x - 1) + fibC(x - 2)); } // the wrong memo on ConcurrentHashMap

    public static void main(String[] args) throws Exception {  // runs the traces in order
        System.out.println("== 1. what javac generates (compiled in memory, read by reflection)"); // section 9 part 1
        System.out.println("lambdas: " + compile("import java.util.function.*; class T { public static void main(String[] a) { Runnable r = () -> System.out.println(\"hi\"); int base = 10; IntUnaryOperator f = x -> x + base; } }") + ", class files " + classes.keySet()); // two lambdas, one class file
        for (Method m : load("T").getDeclaredMethods()) if (m.getName().startsWith("lambda$")) System.out.println("  " + Modifier.toString(m.getModifiers()) + " " + m.getReturnType() + " " + m.getName() + Arrays.toString(m.getParameterTypes())); // private static methods
        System.out.println("anonymous class: " + compile("class T { void f() { Runnable r = new Runnable() { public void run() {} }; } }") + ", class files " + classes.keySet()); // an extra T$1
        System.out.println("lambda using this: " + compile("class T { int k; void f() { Runnable r = () -> System.out.println(k); } }")); // becomes an instance method
        for (Method m : load("T").getDeclaredMethods()) if (m.getName().startsWith("lambda$")) System.out.println("  " + Modifier.toString(m.getModifiers()) + " " + m.getName()); // no "static"

        System.out.println("== 2. the compile rules from sections 3, 4 and 5"); // each row in javac
        String[][] rows = {                                    // label, body inside a method of class T
            {"var f = x -> x;", "var f = x -> x;"},            // no target type
            {"Function<Integer,Integer> f = x -> x;", "java.util.function.Function<Integer,Integer> f = x -> x;"}, // with a target type
            {"(int a, b) -> a + b", "java.util.function.IntBinaryOperator f = (int a, b) -> a + b;"}, // mixed typed and untyped
            {"(var a, int b) -> a + b", "java.util.function.IntBinaryOperator f = (var a, int b) -> a + b;"}, // mixed var and typed
            {"(var a, var b) -> a + b", "java.util.function.IntBinaryOperator f = (var a, var b) -> a + b;"}, // all var
            {"int x = 1; x -> x shadows x", "int x = 1; java.util.function.IntUnaryOperator f = x -> x;"}, // shadowing a local
            {"captured base reassigned later", "int base = 10; java.util.function.IntUnaryOperator f = x -> x + base; base = 11;"}, // not effectively final
            {"Integer::toString as Function<Integer,String>", "java.util.function.Function<Integer,String> f = Integer::toString;"}, // ambiguous
            {"ArrayList::new as Supplier", "java.util.function.Supplier<java.util.ArrayList<String>> f = java.util.ArrayList::new;"}, // no-arg constructor
            {"ArrayList::new as Function<Integer,..>", "java.util.function.Function<Integer, java.util.ArrayList<String>> f = java.util.ArrayList::new;"}, // capacity constructor
            {"Comparator is functional (has equals)", "java.util.Comparator<String> c = (a, b) -> 0;"}, // equals(Object) does not count
            {"break inside a lambda in a loop", "for (int i = 0; i < 3; i++) { Runnable r = () -> { break; }; }"}, // cannot jump out
            {"map(p -> Files.readString(p))", "java.util.List<java.nio.file.Path> ps = java.util.List.of(); ps.stream().map(p -> java.nio.file.Files.readString(p)).toList();"}, // checked exception
        };
        for (String[] r : rows) System.out.printf("  %-46s %s%n", r[0], compile("class T { void f() { " + r[1] + " } }")); // compile each row

        System.out.println("== 3. andThen, compose and short-circuit");   // section 7
        Function<Integer, Integer> plus2 = x -> x + 2, times3 = x -> x * 3;  // f and g
        System.out.println("plus2.andThen(times3)(5) = " + plus2.andThen(times3).apply(5) + ", plus2.compose(times3)(5) = " + plus2.compose(times3).apply(5)); // 21 and 17
        Predicate<String> p = s -> { n++; return s.isEmpty(); }, q = s -> { n++; return s.length() < 5; }; // counting predicates
        n = 0; boolean r1 = p.and(q).test("hello"); int callsAnd = n; n = 0; boolean r2 = p.negate().or(q).test("hello"); // p false: and stops; not p true: or stops
        System.out.println("p.and(q)(\"hello\") = " + r1 + " with " + callsAnd + " call(s); p.negate().or(q) = " + r2 + " with " + n + " call(s)"); // 1 call each
        Consumer<String> log = s -> System.out.print("[" + s + "]"); log.andThen(log).accept("x"); System.out.println(" <- Consumer.andThen runs both"); // [x][x]

        System.out.println("== 4. how deep can an andThen chain go? (default stack)"); // section 7's corner
        for (int depth : new int[]{1_000, 5_000, 10_000, 20_000, 100_000}) { // chain lengths
            Function<Long, Long> f = x -> x; for (int i = 0; i < depth; i++) f = f.andThen(x -> x + 1); // build the chain
            try { System.out.println("  " + depth + " steps: " + f.apply(0L)); } catch (StackOverflowError e) { System.out.println("  " + depth + " steps: StackOverflowError"); } } // run it
        List<LongUnaryOperator> steps = new ArrayList<>(); for (int i = 0; i < 100_000; i++) steps.add(x -> x + 1); long v = 0; for (LongUnaryOperator s : steps) v = s.applyAsLong(v); // the loop instead
        System.out.println("  a List of 100000 steps in a loop: " + v); // no recursion

        System.out.println("== 5. obj::method binds obj now; a lambda reads it later"); // section 5 gotchas
        PrintStream real = System.out; ByteArrayOutputStream buf = new ByteArrayOutputStream(); // a second "console"
        Consumer<String> ref = System.out::println, lam = s -> System.out.println(s); // created while System.out is the real console
        System.setOut(new PrintStream(buf, true)); ref.accept("from ref"); lam.accept("from lambda"); System.setOut(real); // swap, call both, swap back
        System.out.println("  captured into the swapped stream: " + buf.toString().strip().replace(System.lineSeparator(), " | ")); // only the lambda followed the swap
        String nothing = null; try { Supplier<String> s = nothing::trim; System.out.println("  created"); } catch (NullPointerException e) { System.out.println("  nothing::trim -> NPE when created"); } // eager
        Supplier<String> lazy = () -> nothing.trim(); System.out.println("  () -> nothing.trim() created; calling it: " + tryGet(lazy)); // lazy

        System.out.println("== 6. instances and classes");       // section 9 output
        List<Supplier<String>> made = new ArrayList<>(); for (int i = 0; i < 3; i++) made.add(() -> "hi"); // the same non-capturing expression 3 times
        List<IntSupplier> cap = new ArrayList<>(); for (int i = 0; i < 3; i++) { int k = i; cap.add(() -> k); } // the same capturing expression 3 times
        System.out.println("  non-capturing: distinct objects " + new HashSet<>(made).size() + ", capturing: distinct objects " + new HashSet<>(cap).size() + ", capturing classes " + cap.stream().map(Object::getClass).distinct().count()); // 1, 3, 1
        Supplier<String> a = () -> "hi", b = () -> "hi"; System.out.println("  two identical-looking lambdas share a class: " + (a.getClass() == b.getClass()) + "; hidden: " + a.getClass().isHidden()); // different call sites

        System.out.println("== 7. recursive computeIfAbsent");   // section 9 and mistake 9
        try { System.out.println("  HashMap: " + fibH(30)); } catch (ConcurrentModificationException e) { System.out.println("  HashMap: ConcurrentModificationException"); } // detected since Java 9
        Thread t = new Thread(() -> { try { System.out.println("  ConcurrentHashMap: " + fibC(30)); } catch (IllegalStateException e) { System.out.println("  ConcurrentHashMap: IllegalStateException(" + e.getMessage() + ")"); } }); // may also hang
        t.setDaemon(true); t.start(); t.join(3000); if (t.isAlive()) System.out.println("  ConcurrentHashMap: still running after 3 s (stuck)"); // never wait forever

        System.out.println("== 8. checked exceptions and overloads"); // section 8 and mistake 12
        Function<String, String> read = unchecked(s -> { if (s.isEmpty()) throw new FileNotFoundException("empty name"); return s.toUpperCase(); }); // a throwing body
        System.out.println("  read(\"a\") = " + read.apply("a")); // works
        try { read.apply(""); } catch (UncheckedIOException e) { System.out.println("  read(\"\") -> UncheckedIOException, cause " + e.getCause().getClass().getSimpleName() + ": " + e.getCause().getMessage()); } // cause kept
        System.out.println("  which(() -> 42) = " + which(() -> 42) + ", which(() -> {}) = " + which(() -> {}) + ", which(() -> System.out.flush()) = " + which(() -> System.out.flush())); // value -> Callable, void -> Runnable
    }
    static String tryGet(Supplier<String> s) { try { return s.get(); } catch (NullPointerException e) { return "NPE now"; } } // calls a supplier safely
}
```
```text
== 1. what javac generates (compiled in memory, read by reflection)
lambdas: ok, class files [T]
  private static int lambda$main$1[int, int]
  private static void lambda$main$0[]
anonymous class: ok, class files [T, T$1]
lambda using this: ok
  private lambda$f$0
== 2. the compile rules from sections 3, 4 and 5
  var f = x -> x;                                error: cannot infer type for local variable f
  Function<Integer,Integer> f = x -> x;          ok
  (int a, b) -> a + b                            error: invalid lambda parameter declaration
  (var a, int b) -> a + b                        error: invalid lambda parameter declaration
  (var a, var b) -> a + b                        ok
  int x = 1; x -> x shadows x                    error: variable x is already defined in method f()
  captured base reassigned later                 error: local variables referenced from a lambda expression must be final or effectively final
  Integer::toString as Function<Integer,String>  error: incompatible types: invalid method reference
  ArrayList::new as Supplier                     ok
  ArrayList::new as Function<Integer,..>         ok
  Comparator is functional (has equals)          ok
  break inside a lambda in a loop                error: break outside switch or loop
  map(p -> Files.readString(p))                  error: unreported exception java.io.IOException; must be caught or declared to be thrown
== 3. andThen, compose and short-circuit
plus2.andThen(times3)(5) = 21, plus2.compose(times3)(5) = 17
p.and(q)("hello") = false with 1 call(s); p.negate().or(q) = true with 1 call(s)
[x][x] <- Consumer.andThen runs both
== 4. how deep can an andThen chain go? (default stack)
  1000 steps: 1000
  5000 steps: 5000
  10000 steps: StackOverflowError
  20000 steps: StackOverflowError
  100000 steps: StackOverflowError
  a List of 100000 steps in a loop: 100000
== 5. obj::method binds obj now; a lambda reads it later
from ref
  captured into the swapped stream: from lambda
  nothing::trim -> NPE when created
  () -> nothing.trim() created; calling it: NPE now
== 6. instances and classes
  non-capturing: distinct objects 1, capturing: distinct objects 3, capturing classes 1
  two identical-looking lambdas share a class: false; hidden: true
== 7. recursive computeIfAbsent
  HashMap: ConcurrentModificationException
  ConcurrentHashMap: IllegalStateException(Recursive update)
== 8. checked exceptions and overloads
  read("a") = A
  read("") -> UncheckedIOException, cause FileNotFoundException: empty name
  which(() -> 42) = Callable, which(() -> {}) = Runnable, which(() -> System.out.flush()) = Runnable
```
**What to notice:**
- Trace 1: two lambdas, one class file; the anonymous class adds `T$1`. The captured `base` is the first `int` parameter of `lambda$main$1`. Using a field makes the method non-static.
- Trace 2: every row of the rules in sections 3 to 5 behaves as described; the `Integer::toString` row fails because both `toString(int)` and `toString()` fit.
- Trace 3: `p` is false, so `p.and(q)` never calls `q`; `p.negate()` is true, so `or` never calls `q`.
- Trace 4: the exact limit depends on the stack size and the JIT, so treat 5,000 and 10,000 as "this box", not a rule.
- Trace 5: only the lambda's line went into the swapped stream.
- Trace 6: one shared non-capturing object; capturing lambdas make a new object per evaluation, all of one class.
- Trace 7: `HashMap` throws `ConcurrentModificationException`; `ConcurrentHashMap` throws `IllegalStateException("Recursive update")` here. The thread has a 3-second limit in case it hangs instead.
- Trace 8: the adapter keeps the original exception as the cause.

## 14c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** six built-ins that take or return functions, each written in simple code and compared with the JDK on 500 random cases.
>
> **Picture:** taking a toy apart and building your own copy: if yours behaves the same every time, you understand how it works.

Section 9 showed what a lambda is. Here are six built-ins that take or return functions, each rebuilt in a few lines and compared with the JDK on 500 random cases, including how many times the predicates were called.

```java
import java.util.*;                                            // collections
import java.util.function.*;                                   // the functional interfaces

public class Day45Builtins {                                   // functional built-ins rebuilt in simple code and checked on 500 random cases each
    static Random rnd = new Random(4545);                      // fixed seed
    static <T, R, V> Function<T, V> myAndThen(Function<T, R> f, Function<R, V> g) { return x -> g.apply(f.apply(x)); } // f first, then g
    static <T, R, V> Function<V, R> myCompose(Function<T, R> f, Function<V, T> g) { return x -> f.apply(g.apply(x)); } // g first, then f
    static <T> Predicate<T> myAnd(Predicate<T> p, Predicate<T> q) { return x -> p.test(x) && q.test(x); } // && stops early
    static <T> Predicate<T> myOr(Predicate<T> p, Predicate<T> q) { return x -> p.test(x) || q.test(x); } // || stops early
    static <T> Predicate<T> myNot(Predicate<T> p) { return x -> !p.test(x); } // flips the answer
    static <T> BinaryOperator<T> myMaxBy(Comparator<T> c) { return (a, b) -> c.compare(a, b) >= 0 ? a : b; } // a tie keeps the FIRST
    static <T> BinaryOperator<T> myMinBy(Comparator<T> c) { return (a, b) -> c.compare(a, b) <= 0 ? a : b; } // a tie keeps the FIRST
    static int myCompare(int[] a, int[] b) { int c = Integer.compare(b[0], a[0]); if (c != 0) return c; c = Integer.compare(a[1], b[1]); return c != 0 ? -c : 0; } // whole chain reversed: key0 desc, then key1 desc
    static void myMerge(Map<String, Integer> m, String k, int v, BiFunction<Integer, Integer, Integer> f) { Integer old = m.get(k); Integer nv = old == null ? Integer.valueOf(v) : f.apply(old, v); if (nv == null) m.remove(k); else m.put(k, nv); } // null result removes
    static void myComputeIfAbsent(Map<String, Integer> m, String k, Function<String, Integer> f) { if (m.get(k) == null) { Integer v = f.apply(k); if (v != null) m.put(k, v); } } // null result stores nothing
    static int calls;                                          // counts predicate calls
    static String w() { StringBuilder b = new StringBuilder(); for (int i = 0, n = rnd.nextInt(5); i < n; i++) b.append((char) ('a' + rnd.nextInt(3))); return b.toString(); } // 0-4 letters

    public static void main(String[] args) {                   // 500 random cases per built-in
        int fc = 0, pr = 0, cm = 0, mm = 0, mg = 0, ca = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            int k1 = rnd.nextInt(21) - 10, k2 = rnd.nextInt(21) - 10, x = rnd.nextInt(2001) - 1000; Function<Integer, Integer> f = v -> v * k1 + 1, g = v -> v - k2; // random small functions
            if (f.andThen(g).apply(x).equals(myAndThen(f, g).apply(x)) && f.compose(g).apply(x).equals(myCompose(f, g).apply(x))) fc++; // andThen and compose
            int lim = rnd.nextInt(5); String s = w(); Predicate<String> p = z -> { calls++; return z.isEmpty(); }, q = z -> { calls++; return z.length() < lim; }; // counting predicates
            calls = 0; boolean a1 = p.and(q).test(s), a2 = p.or(q).test(s), a3 = p.negate().test(s), a4 = Predicate.not(q).test(s); int jdkCalls = calls; // the JDK
            calls = 0; boolean b1 = myAnd(p, q).test(s), b2 = myOr(p, q).test(s), b3 = myNot(p).test(s), b4 = myNot(q).test(s); // the simple versions
            if (a1 == b1 && a2 == b2 && a3 == b3 && a4 == b4 && calls == jdkCalls) pr++; // same answers AND same number of calls
            List<int[]> rows = new ArrayList<>(); for (int i = 0, n = 1 + rnd.nextInt(8); i < n; i++) rows.add(new int[]{rnd.nextInt(3), rnd.nextInt(3)}); // pairs
            Comparator<int[]> jdk = Comparator.<int[]>comparingInt(r -> r[0]).thenComparingInt(r -> r[1]).reversed(); List<int[]> s1 = new ArrayList<>(rows), s2 = new ArrayList<>(rows); s1.sort(jdk); s2.sort(Day45Builtins::myCompare); // reversed whole chain
            if (s1.equals(s2)) cm++;                           // same order (same objects, same positions)
            List<int[]> objs = new ArrayList<>(rows); Comparator<int[]> by0 = Comparator.comparingInt(r -> r[0]); int[] jm = objs.get(0), mx = objs.get(0), jn = objs.get(0), mn = objs.get(0); // maxBy/minBy folds
            for (int[] o : objs) { jm = BinaryOperator.maxBy(by0).apply(jm, o); mx = myMaxBy(by0).apply(mx, o); jn = BinaryOperator.minBy(by0).apply(jn, o); mn = myMinBy(by0).apply(mn, o); } // fold left to right
            if (jm == mx && jn == mn) mm++;                    // the very same object (tie rule checked)
            Map<String, Integer> m1 = new HashMap<>(), m2 = new HashMap<>(); BiFunction<Integer, Integer, Integer> sumOrDrop = (o, v) -> o + v > 5 ? null : o + v; // null removes the key
            for (int i = 0; i < 10; i++) { String k = "k" + rnd.nextInt(3); int v = rnd.nextInt(4); m1.merge(k, v, sumOrDrop); myMerge(m2, k, v, sumOrDrop); } if (m1.equals(m2)) mg++; // merge
            Map<String, Integer> c1 = new HashMap<>(), c2 = new HashMap<>(); Function<String, Integer> lenOrNull = k -> k.length() % 2 == 0 ? null : k.length(); // null stores nothing
            for (int i = 0; i < 10; i++) { String k = w(); if (rnd.nextInt(4) == 0) { c1.put(k, null); c2.put(k, null); } c1.computeIfAbsent(k, lenOrNull); myComputeIfAbsent(c2, k, lenOrNull); } if (c1.equals(c2)) ca++; // computeIfAbsent, including keys mapped to null
        }
        System.out.println("andThen / compose: " + fc + "/" + T);  // results
        System.out.println("and / or / negate / not (answers and call counts): " + pr + "/" + T); // results
        System.out.println("thenComparing(...).reversed(): " + cm + "/" + T); // results
        System.out.println("BinaryOperator.maxBy / minBy (same object on ties): " + mm + "/" + T); // results
        System.out.println("Map.merge with a null result: " + mg + "/" + T); // results
        System.out.println("Map.computeIfAbsent with a null result: " + ca + "/" + T); // results
    }
}
```
```text
andThen / compose: 500/500
and / or / negate / not (answers and call counts): 500/500
thenComparing(...).reversed(): 500/500
BinaryOperator.maxBy / minBy (same object on ties): 500/500
Map.merge with a null result: 500/500
Map.computeIfAbsent with a null result: 500/500
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `f.andThen(g)` / `f.compose(g)` | returns a new lambda `x -> g.apply(f.apply(x))` / `x -> f.apply(g.apply(x))` | O(1) to build, one extra call per use | one small object |
| `p.and(q)` / `p.or(q)` / `negate()` / `Predicate.not(p)` | `x -> p.test(x) && q.test(x)`; `or` uses the OR operator, `negate` uses `!` | O(1) | one small object |
| `comparing(...).thenComparing(...).reversed()` | `reversed()` swaps the two arguments of the whole chain | O(keys) per compare | one object per link |
| `BinaryOperator.maxBy(c)` / `minBy(c)` | `(a, b) -> c.compare(a, b) >= 0 ? a : b` (`<= 0` for minBy): a tie keeps `a` | O(1) | one small object |
| `Map.merge(k, v, f)` | absent or null: store v; otherwise store `f(old, v)`, or remove the key if that is `null` | O(1) average for `HashMap` | O(1) |
| `Map.computeIfAbsent(k, f)` | absent or null: compute `f(k)` and store it unless it is `null`; return the value | O(1) average | O(1) |

**Worth remembering:** most functional built-ins are one-line lambdas wrapped around your lambdas. The cost is one extra call per link, which the JIT usually inlines, until the chain gets very long.

## 15. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make lambdas and functional interfaces second nature.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Rewrite three anonymous classes from older code (a `Comparator`, a `Runnable`, a `FileFilter`) as lambdas, then as method references where possible.
2. Write `static <T, R> Function<T, R> memoize(Function<T, R> f)` that is safe for non-recursive functions, and explain why it breaks for recursive ones.
3. Build a calculator using `Map<String, IntBinaryOperator>` and evaluate Reverse Polish Notation (LeetCode 150).
4. Implement `Predicate<String>` combinators for a password policy using `and`, `or`, `negate` and `Predicate.not`.
5. Write a `TriFunction` functional interface with an `andThen` default method.
6. The [Day 45 practice set](day-45-practice-problems.md): 10 problems where the solution's structure is built from lambdas.

## 16. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Lambda** = behaviour as a value; needs a **target** functional interface (one abstract method; defaults/statics/Object methods don't count).
- **Core six:** `Function`, `Supplier`, `Consumer`, `Predicate`, `UnaryOperator`, `BinaryOperator` (+ Bi- and primitive versions such as `IntPredicate`).
- **Method refs:** static, bound (`obj::m`, evaluates obj now), unbound (`Type::m`, the first argument is the receiver), constructor (`Type::new`).
- **Capture:** effectively final locals are copied; fields are read live through `this`; `this` = the enclosing object.
- **Compose:** `f.andThen(g)` = g(f(x)), `f.compose(g)` = f(g(x)); `and`/`or`/`negate`/`Predicate.not`; `thenComparing`.
- **Inside:** private `lambda$...` method + invokedynamic + a LambdaMetafactory hidden class; non-capturing = one shared instance.
- **Traps:** checked exceptions, mutable captures in parallel code, recursive `computeIfAbsent`, boxing, `this` leaks.

---

**Next:** [Day 45 practice problems](day-45-practice-problems.md), then [Day 46: the Streams API](day-46-streams-api.md).
