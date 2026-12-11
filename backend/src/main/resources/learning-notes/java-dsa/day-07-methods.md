# Day 7: Methods (Functions)

## 1. Simple explanation
> **In one line:** a method is a named, reusable block of steps that can take inputs and hand back one result.
>
> **Picture:** a juicer: you put fruit in (the arguments), press the button (call it), and get juice back (the return value), and you can use it again tomorrow.

A **method** is a named block of code that does one job. You write it once, then **call** it by name whenever you need that job done. You can hand it some inputs and it can hand back a result.

**Child-level picture:** a juice machine. You put in fruit (inputs), press the button (call), and get juice back (return value). You don't need to know how the blades work inside; you just use the machine whenever you want juice. And you build the machine once, not every time you're thirsty.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Method** | A named, reusable block of code inside a class |
| **Call / invoke** | Running a method by writing its name with `()` |
| **Parameter** | A variable listed in the method definition that receives input: `int a` |
| **Argument** | The actual value passed in the call: `add(5, 3)` → 5 and 3 |
| **Return type** | The type of value the method gives back (`int`, `String`, or `void` for nothing) |
| **`return`** | Sends a value back and ends the method immediately |
| **Signature** | Method name + parameter types (order matters). Return type is NOT part of it |
| **Overloading** | Same method name, different parameter lists |
| **Call stack** | The pile of currently running method calls; newest on top |
| **Recursion** | A method that calls itself |
| **Pass-by-value** | Java always passes a copy of the value into a method |
| **Stack frame** | The box of memory for one method call: its parameters, local variables and the place to return to (example: each recursive call gets a fresh frame) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Base case** | The stop rule of a recursive method: the answer it knows without calling itself again | `if (n <= 1) return 1;` |
| **Recursive case** | The line where the method calls itself on a smaller problem | `return n * factorial(n - 1);` |
| **Local variable** | A variable made inside a method; it disappears when the method ends | `int sum = a + b;` |
| **Reference** | An arrow that points to an object; the variable holds the arrow, not the object | `int[] nums = {1, 2, 3};` |
| **Mutate** | Change the inside of an object | `arr[0] = 999;` |
| **Widening** | Turning a smaller number type into a bigger one automatically | `int` 5 → `long` 5 |
| **Boxing** | Wrapping a primitive in its object class automatically | `int` 5 → `Integer` 5 |
| **Side effect** | Anything a method changes outside itself (printing, changing a passed-in list) | `list.clear()` inside a helper |
| **Static** | Belongs to the class, so you call it without making an object | `Math.max(2, 3)` |
| **Instance method** | Works on one object's own data, so it needs an object | `c.increment()` |
| **`StackOverflowError`** | The error when the call stack runs out of room, usually from recursion that never stops | `forever(0)` |
| **Amortized** | Average cost per call over many calls, even if a few calls are slow | `StringBuilder.append` |

## 3. Anatomy of a method
> **In one line:** a method has modifiers, a return type, a name, parameters in brackets and a body in braces.
>
> **Picture:** the label on a machine: who may use it, what comes out, its name, and what you must put in.

```java
public class Calc {  // a class is the box that holds our methods
    //  modifier  'static'  return type  name  (parameters)
    public static int add(int a, int b) {   // takes two ints, gives back an int
        int sum = a + b;                     // do the work
        return sum;                          // send the answer back
    }

    static void greet(String name) {         // void: returns nothing
        System.out.println("Hello, " + name);  // print a greeting; nothing is returned
    }

    public static void main(String[] args) {  // the program starts here
        int result = add(5, 3);              // call add with arguments 5 and 3; result = 8
        System.out.println(result);  // prints 8
        System.out.println(add(10, 20));     // use the returned value directly
        greet("Vignesh");                    // call a void method as a statement
    }
}
```

## 4. `return` details
> **In one line:** `return` ends the method at once and hands a value back; every path of a non-void method must return.
>
> **Picture:** a boomerang: whatever path it flies, it has to come back to your hand.

```java
public class Returns {  // a class to show how return works
    static String grade(int marks) {  // gives back a String grade
        if (marks >= 90) return "A";    // return exits immediately; lines below don't run
        if (marks >= 60) return "B";  // not 90+, but 60 or more
        return "C";                      // every path must return something for non-void methods
    }
    static void printIfPositive(int n) {  // void: gives nothing back
        if (n <= 0) return;              // in a void method, bare 'return;' just exits early
        System.out.println(n + " is positive");  // only reached when n is above 0
    }
    public static void main(String[] args) {  // the program starts here
        System.out.println(grade(95) + grade(70) + grade(10)); // ABC
        printIfPositive(-3);             // prints nothing
        printIfPositive(4);  // prints "4 is positive"
    }
}
```

## 5. Static vs instance methods (first look)
> **In one line:** a static method belongs to the class; an instance method needs an object and can use that object's fields.
>
> **Picture:** a school's notice board (one for everyone, static) versus each student's own diary (one per object).

- **static** methods belong to the class. Call them as `ClassName.method()` (or just `method()` from the same class). Example: `Math.max(3, 7)`.
- **instance** methods belong to an object. You first create an object with `new`, then call `obj.method()`. Example: `"hello".toUpperCase()`.
- A static method **cannot** directly use instance variables or call instance methods (there's no object, no `this`). Day 10 explains objects fully.
```java
public class Counter {  // a class whose objects each keep a count
    int count = 0;                         // instance variable: each object has its own
    void increment() { count++; }          // instance method: works on one object's data
    static int twice(int x) { return x * 2; } // static: needs no object
    public static void main(String[] args) {  // the program starts here
        System.out.println(twice(21));     // 42, called without an object
        Counter c = new Counter();         // create an object
        c.increment();                     // call an instance method on it
        c.increment();  // count becomes 2
        System.out.println(c.count);       // 2
        // increment();                    // does not compile from static main: no object to work on
    }
}
```

## 6. Pass-by-value (most asked, most misunderstood)
> **In one line:** Java always copies what you pass in: a copy of the number, or a copy of the address of an object.
>
> **Picture:** giving a friend a photocopy of your house key: they can rearrange your furniture (change the object), but if they throw their copy away or cut a new key, your key is unaffected.

Java **always** passes a **copy**.
- For primitives, the copy is the value itself → the method can't change the caller's variable.
- For objects, the copy is the **reference** (the address note). The method can change the object's insides through it, but can't make the caller's variable point to a different object.

**Picture:** I photocopy the note that has your house address and give it to a painter. The painter can go to your house and paint it (change the object). If the painter scribbles a new address on *their* copy, your note still has your address.
```java
import java.util.Arrays;  // brings in Arrays.toString for printing arrays

public class PassByValue {  // a class to show what Java copies when you call a method
    static void tryChange(int x) { x = 100; }                 // changes only the local copy
    static void paint(int[] arr) { arr[0] = 999; }            // follows the reference, changes the real array
    static void reassign(int[] arr) { arr = new int[]{7, 7}; } // points the COPY elsewhere; caller unaffected
    static void rename(StringBuilder sb) { sb.append(" (edited)"); } // mutates the shared object

    public static void main(String[] args) {  // the program starts here
        int n = 5;  // a plain int
        tryChange(n);  // the method gets a copy of 5
        System.out.println(n);                         // 5
        int[] nums = {1, 2, 3};  // an array; nums holds a reference (an arrow) to it
        paint(nums);  // the method gets a copy of the arrow, which points at the same array
        System.out.println(Arrays.toString(nums));     // [999, 2, 3]
        reassign(nums);  // the method points its own copy somewhere else
        System.out.println(Arrays.toString(nums));     // [999, 2, 3] still
        StringBuilder sb = new StringBuilder("report");  // a changeable text object
        rename(sb);  // the method changes the shared object
        System.out.println(sb);                        // report (edited)
    }
}
```
Interview line: **"Java is strictly pass-by-value; for objects, the value passed is the reference."**

## 7. Method overloading
> **In one line:** several methods may share a name if their parameter lists differ, and the compiler picks one from the argument types.
>
> **Picture:** a "print" button on a printer that behaves differently for a photo and for a document.

Same name, different parameter lists (number, types, or order of types). The compiler picks the best match at **compile time** (static polymorphism).
```java
public class Overload {  // several methods with the same name, different parameters
    static int area(int side) { return side * side; }                   // square
    static int area(int l, int w) { return l * w; }                      // rectangle
    static double area(double radius) { return Math.PI * radius * radius; } // circle
    static void show(long x) { System.out.println("long " + x); }  // picked when widening int to long is enough
    static void show(Integer x) { System.out.println("Integer " + x); }  // picked only if no widening match exists (boxing comes second)
    static void show(int... xs) { System.out.println("varargs " + xs.length); }  // the last resort: varargs

    public static void main(String[] args) {  // the program starts here
        System.out.println(area(4));          // 16
        System.out.println(area(4, 5));       // 20
        System.out.printf("%.2f%n", area(1.0)); // 3.14
        show(5);   // picks long: widening beats boxing, boxing beats varargs
    }
}
```
**Resolution order:** exact match → widening (`int` → `long`) → boxing (`int` → `Integer`) → varargs.

Not overloading: changing only the return type (`int f()` and `double f()` → compile error), or only parameter names.

**Dry run: which `show` does `show(5)` call?** Candidates: `show(long)`, `show(Integer)`, `show(int...)`.

| Phase | Rule the compiler tries | Matches for `5` (an `int`) | Picked? |
|---|---|---|---|
| 1 | exact type or **widening** only | `show(long)` (int widens to long) | **yes**, so it stops here |
| 2 | boxing or unboxing allowed | `show(Integer)` | only if phase 1 found nothing |
| 3 | varargs allowed | `show(int...)` | only if phases 1 and 2 found nothing |

`p(null)` with `p(Object)` and `p(String)` picks **`p(String)`**, the most specific type. With `p(String)` and `p(Integer)`, `p(null)` is a compile error: it's ambiguous.

## 8. Varargs (variable number of arguments)
> **In one line:** `int... nums` lets callers pass any number of values, which arrive as an array.
>
> **Picture:** a shopping bag that holds as many or as few items as you put in, even none.

```java
public class Varargs {  // a class to show methods that take any number of arguments
    static int sum(int... numbers) {      // numbers is really an int[] inside
        int total = 0;  // running total starts at 0
        for (int n : numbers) total += n;  // add every number passed in
        return total;  // the total of all of them
    }
    static void log(String level, String... parts) { // varargs must be the LAST parameter, only one allowed
        System.out.println(level + ": " + String.join(" ", parts));  // join the words with spaces after the level
    }
    public static void main(String[] args) {  // the program starts here
        System.out.println(sum());           // 0  (empty array)
        System.out.println(sum(1, 2, 3));    // 6
        System.out.println(sum(new int[]{4, 5})); // 9, you can pass an array too
        log("ERROR", "upload", "failed", "for", "doc", "42");  // five words become one String[] of length 5
    }
}
```

## 9. The call stack
> **In one line:** every call puts a frame (its own local variables) on top of a stack, and `return` removes it.
>
> **Picture:** a stack of plates: you can only add or take the top plate.

Each call gets its own **stack frame** holding its parameters and local variables. When a method returns, its frame is removed (popped). Last in, first out (LIFO), like a stack of plates.
```
main() calls a(), a() calls b():
| b()   |  <- top, running now
| a()   |
| main()|
```
This is exactly what a **stack trace** in `server.log` shows: the chain of method calls at the moment an exception happened, newest at the top. Too many nested calls (usually runaway recursion) → `StackOverflowError`.

## 10. Recursion (gentle introduction)
> **In one line:** a recursive method solves a problem by calling itself on a smaller version, until it reaches a base case.
>
> **Picture:** Russian dolls: open one, find a smaller one inside, until you reach the tiny solid doll (the base case).

A method calling itself on a smaller problem. Every recursive method needs:
1. **Base case**: when to stop (no more self-calls).
2. **Recursive case**: call itself with a smaller input, moving toward the base case.

**Picture:** Russian nesting dolls. Open a doll, find a smaller doll, open it... until the tiniest doll that doesn't open (base case).
```java
public class Recursion {  // a class with small recursive methods
    static long factorial(int n) {  // n! computed by calling itself
        if (n <= 1) return 1;              // base case: 0! = 1! = 1
        return n * factorial(n - 1);       // recursive case: n! = n * (n-1)!
    }
    static int sumDigits(int n) {  // adds the digits of n, one per call
        if (n == 0) return 0;              // base case
        return n % 10 + sumDigits(n / 10); // last digit + sum of the rest
    }
    static int countdownDepth = 0;  // counts how deep the runaway recursion got
    static void forever(int n) { countdownDepth++; forever(n + 1); } // no base case!

    public static void main(String[] args) {  // the program starts here
        System.out.println(factorial(5));  // 120 = 5*4*3*2*1
        System.out.println(sumDigits(4821)); // 15
        try {  // code that might throw
            forever(0);  // this call never stops by itself
        } catch (StackOverflowError e) {   // expected exception: runaway recursion
            System.out.println("StackOverflowError after about " + countdownDepth + " calls");  // report how deep it went (the number depends on the stack size)
        }
    }
}
```
`factorial(3)` unfolds as `3 * factorial(2)` → `3 * 2 * factorial(1)` → `3 * 2 * 1` = 6. Recursion becomes central later (trees, backtracking, divide and conquer).

**Dry run: `fact(4)` on the call stack**

| Step | Call stack (top on the right) | What happens | Value returned |
|---|---|---|---|
| 1 | `fact(4)` | 4 > 1, so it calls `fact(3)` | |
| 2 | `fact(4) fact(3)` | it calls `fact(2)` | |
| 3 | `fact(4) fact(3) fact(2)` | it calls `fact(1)` | |
| 4 | `fact(4) fact(3) fact(2) fact(1)` | base case | 1 |
| 5 | `fact(4) fact(3) fact(2)` | 2 × 1 | 2 |
| 6 | `fact(4) fact(3)` | 3 × 2 | 6 |
| 7 | `fact(4)` | 4 × 6 | **24** |

The stack is 4 frames deep, so the extra space is O(n). With n = 100,000 the stack runs out and you get a `StackOverflowError`.

## 11. Built-in `Math` methods (all static)
> **In one line:** `Math` is a toolbox of static methods: `max`, `abs`, `pow`, `sqrt`, `round` and more.
>
> **Picture:** the calculator app on your phone: always there, no need to build one.

```java
System.out.println(Math.max(3, 9));      // 9
System.out.println(Math.min(3, 9));      // 3
System.out.println(Math.abs(-7));        // 7
System.out.println(Math.pow(2, 10));     // 1024.0 (always returns double)
System.out.println(Math.sqrt(49));       // 7.0
System.out.println(Math.round(2.5));     // 3 (rounds half up)
System.out.println(Math.round(-2.5));    // -2 (half up = toward positive infinity)
System.out.println(Math.ceil(2.1));      // 3.0
System.out.println(Math.floor(2.9));     // 2.0
System.out.println(Math.floorMod(-7, 3)); // 2 (always non-negative for positive divisor)
System.out.println((int) (Math.random() * 6) + 1 >= 1); // random dice roll 1..6
```

## 12. Good method design
> **In one line:** one job per method, a clear name, few parameters, and no hidden surprises.
>
> **Picture:** kitchen tools: a peeler peels; you don't want a peeler that also sometimes boils water.

- **One job per method** (Single Responsibility). If you need "and" to describe it, split it.
- **Verb names**: `parseLine`, `countErrors`, `isValid` (booleans start with `is`/`has`/`can`).
- **Short**: ideally fits on a screen.
- **Few parameters** (3 or fewer is nice; more → group them into an object).
- **No surprise side effects**: a method named `getTotal()` shouldn't also delete records.
- **DRY**: Don't Repeat Yourself. Copy-pasted code → make a method.

## 13. Time and space complexity
> **In one line:** how much time and memory each methods operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

- A method call itself costs **O(1)** (create a frame, jump, return). The method's complexity is whatever its body does.
- Recursion uses **O(depth)** stack space: `factorial(n)` uses O(n) stack frames. Java's default thread stack (often 512 KB–1 MB) handles roughly thousands to tens of thousands of frames, depending on frame size. Deep recursion on big inputs → use a loop instead.
- Recursion time = (number of calls) × (work per call). `factorial`: n calls × O(1) = **O(n)**.

## 14. Common mistakes
> **In one line:** the bugs people really make with methods, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Forgetting `return` on some path of a non-void method ("missing return statement").
- Calling an instance method from `static main` without an object.
- Thinking a method can swap two `int`s for the caller (it can't; pass-by-value).
- Overloading by return type only.
- Recursion without a base case, or a base case never reached → `StackOverflowError`.
- Ignoring a returned value: `name.toUpperCase();` alone does nothing useful (Strings are immutable; you must store the result).
- Huge methods doing 5 jobs; hard to test and debug.

### Every-corner checklist (run through it before you say "done")
- **`finally` beats `return`:** `try { return 1; } finally { print }` prints first and then returns 1. A `return 2;` inside `finally` silently replaces the 1 and even swallows exceptions. Never return from `finally`.
- **Null arguments:** decide what a method does with `null` (throw `IllegalArgumentException` or `NullPointerException` early with `Objects.requireNonNull(x, "x")`, or treat it as empty) and write it down. `p(null)` picks the most specific overload, and two equally specific ones make the call ambiguous.
- **Varargs edge cases:** `count()` receives an empty array (length 0, not `null`), but `count((int[]) null)` receives `null`. Only one varargs parameter is allowed, and it must come last.
- **Overload priority:** widening (`int` → `long`) beats boxing (`int` → `Integer`), which beats varargs. Return type alone can't tell two overloads apart.
- **Reassigning a parameter doesn't affect the caller:** `a = new int[]{99}` inside the method leaves the caller's array alone, but `a[0] = 99` changes it. `s += "!"` on a String parameter does nothing for the caller, while `sb.append("!")` on a StringBuilder does.
- **Recursion depth:** the default stack holds roughly 10,000 to 20,000 simple frames (it depends on the frame size and `-Xss`). Recursion over a 10⁵-long list or a degenerate tree overflows: use a loop or an explicit stack. Java does **not** optimise tail calls.
- **Exponential recursion:** naive `fib(n)` makes about 1.6ⁿ calls (fib(50) would take minutes). Memoise it (Day 28) or loop.
- **`Math` traps:** `Math.round(-2.5)` is −2 but `Math.round(2.5)` is 3 (it rounds half up, towards +∞). `Math.rint(2.5)` is 2.0 (half to even). `Math.floor(-2.5)` is −3.0. `Math.sqrt(-1)` is NaN. `Math.pow(0, 0)` is 1.0. `Math.min(-0.0, 0.0)` is −0.0. `Math.abs(Integer.MIN_VALUE)` is negative.
- **Static context:** `main` is static, so calling an instance method directly from it is a compile error ("non-static method cannot be referenced from a static context"). Create an object first, or make the helper static.
- **Ignoring the return value:** `s.trim();` alone does nothing, because Strings are immutable. Write `s = s.trim();`.

- **Every path returns:** in a non-void method, check each `if` branch. If one branch can fall off the end, the compiler says "missing return statement".
- **Base case first:** put the stop rule at the very top of a recursive method, and check that every call moves closer to it (`n - 1`, `n / 10`). Negative input is a corner too: `sumDigits(-123)` returns −6, because Java's `%` keeps the minus sign. Take `Math.abs` first if you want 6.
- **Overflow inside recursion:** `factorial(21)` overflows `long` silently, just like the loop version. Recursion does not protect you from number limits.
- **Same name, different counts:** `area(4)` and `area(4, 5)` are two methods. Calling `area(4.0)` picks the `double` version, so the answer type changes too.
- **Arguments are worked out first:** in `f(a(), b())`, `a()` runs before `b()`, left to right, before `f` starts.

## 15. Interview questions with answers
> **In one line:** short questions an interviewer asks about methods, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Is Java pass-by-value or pass-by-reference?** Always pass-by-value. For objects the value is a copy of the reference, so the object can be mutated but the caller's variable can't be re-pointed.
2. **What is method overloading?** Same name, different parameter lists, resolved at compile time.
3. **Can we overload by return type only?** No, the signature (name + parameter types) must differ.
4. **Can we overload `main`?** Yes; the JVM only calls `public static void main(String[])`.
5. **Can a static method call a non-static method?** Not directly; it needs an object: `new MyClass().method()`.
6. **What is the method signature?** Name plus parameter types in order. Return type, parameter names and exceptions aren't part of it.
7. **What is varargs and its rules?** `type... name` accepts zero or more arguments as an array; only one per method and it must be last.
8. **What causes `StackOverflowError`?** Too-deep call stack, typically infinite or very deep recursion.
9. **Difference between parameter and argument?** Parameter is in the definition; argument is the value given in the call.
10. **Overload resolution order?** Exact match, then widening, then boxing/unboxing, then varargs.
11. **What does `Math.round(-2.5)` return?** -2, because `round` is `floor(x + 0.5)`.
12. **Recursion vs iteration?** Recursion is often cleaner for tree-like problems but uses O(depth) stack and risks overflow; iteration uses O(1) stack and is usually faster.

13. **What does a stack frame hold?** The method's parameters, its local variables, and the address to go back to when it returns. One frame per active call; it is removed when the call returns.
14. **Why can't a method return two values, and what do you do instead?** A method has one return type. Return an array, a small record (`record MinMax(int min, int max) {}`), or an object with two fields.
15. **Is `static int count` inside a class shared between objects?** Yes. One copy belongs to the class, so every object sees the same value. Instance fields are one copy per object.
16. **What is tail recursion, and does Java optimise it?** The recursive call is the very last action (`return f(n - 1, acc * n);`). Some languages turn it into a loop; Java does not, so deep tail recursion can still overflow the stack.

## 16. Scenario-based questions
> **In one line:** real work situations where methods decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A teammate wrote `void resetCount(int count) { count = 0; }` and is confused why the counter isn't reset. Explain.**
   `count` is a copy of the caller's value; changing it doesn't affect the caller. Return the new value (`count = reset()`), or keep the counter in an object field.
2. **A WildFly `server.log` shows `java.lang.StackOverflowError` with the same 2 method names repeating hundreds of times in the stack trace. What's going on?**
   Infinite recursion, often two methods calling each other (e.g., `toString()` of Parent printing Child whose `toString()` prints Parent, or a JPA entity's bidirectional relation in JSON serialization). Break the cycle (exclude one side, `@JsonIgnore`, or add a base case).
3. **A method `processUpload` is 400 lines long, and every bug fix breaks something else. How do you refactor?**
   Split it into small single-purpose methods (`validate`, `extractMetadata`, `storeFile`, `notify`), each easy to test; keep the top-level method as a short readable sequence of calls.
4. **A utility method mutates the list passed to it and callers are surprised to see their data changed. What principle was violated and how do you protect callers?**
   Unexpected side effects. Document it, or better, work on a copy (`new ArrayList<>(input)`) or return a new list; for read-only inputs pass `List.copyOf(...)`/`Collections.unmodifiableList`.
5. **In an interview you write a recursive solution that works for small input but fails at n = 100,000. What happened and what do you suggest?**
   The recursion depth exceeds the thread's stack → `StackOverflowError`. Convert to an iterative loop (or an explicit stack), or use tail-recursive logic rewritten as a loop.
6. **You call `log("ERROR", ...)` 10 million times per hour, and profiling shows lots of garbage from it. Why could a varargs method be involved?**
   Each varargs call allocates a new array for the arguments. Logging frameworks provide fixed-arity overloads (`info(String, Object)`, `info(String, Object, Object)`) to avoid that allocation on hot paths.

## 17. Practice tasks
> **In one line:** problems to solve on your own so that methods becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Write `isEven(int n)`, `isPrime(int n)` and `reverse(int n)` methods and test them from `main`.
2. Overload `max` for two ints, three ints and two doubles.
3. Write a varargs method `average(double... values)` that returns 0 for no input.
4. Write a recursive `power(base, exp)` and then make it faster: `x^n = (x^(n/2))²` (this is O(log n)).
5. Write a method `countLevel(String[] lines, String level)` that returns how many lines contain that log level.
6. Prove pass-by-value to yourself: write a `swap(int a, int b)` and see that it doesn't swap.

## 17b. How it works inside (built-ins used in this note)
> **In one line:** calls, overload choice, varargs, `String.join` and the `Math` functions, shown as the plain code the JDK really runs.
>
> **Picture:** a glass-backed watch: you can see every gear turn.

_Added 2 Dec 2026. "Inside" code is simplified, but the idea matches the real JDK and JVM._

### What really happens when you call a method (the call stack)
**Picture:** a stack of sticky notes on your desk. When your boss (`main`) asks you to do a job (`add`), you put a new sticky note on top with the job's inputs and your scratch work. When the job is done, you read the answer off the note, throw the note away, and go back to the note underneath.

Each sticky note is a **stack frame**. One frame holds:
- the **parameters** (copies of the arguments),
- the **local variables**,
- a small "scratch pad" called the **operand stack** where the JVM does its maths,
- the **return address**: where to continue in the caller after the method finishes.

```java
static int add(int a, int b) {   // a frame is created: slots for a and b
    int sum = a + b;             // sum gets a slot in the same frame
    return sum;                  // the value is handed back, then the frame is thrown away
}
```
The compiler turns `int r = add(5, 3);` into bytecode roughly like this (you can see it yourself with `javap -c Calc`):
```
iconst_5            // push 5 onto the scratch pad
iconst_3            // push 3 onto the scratch pad
invokestatic add    // new frame for add: 5 → a, 3 → b; jump into add
istore_1            // when add returns, store its answer into local slot 1 (r)
```
And inside `add`:
```
iload_0             // push a
iload_1             // push b
iadd                // pop both, push a + b
istore_2            // store into sum
iload_2             // push sum
ireturn             // hand it back to the caller and drop this frame
```
- **Time:** making and dropping a frame is O(1). Very small hot methods are often **inlined** by the JIT compiler (their body is copied into the caller), so the call costs nothing at all.
- **Space:** O(1) per active call. A recursion that is d calls deep uses O(d) frames.
- **Why `StackOverflowError`?** Each thread gets a fixed-size stack (by default 1 MB on 64-bit Linux, changeable with `-Xss2m`). When the frames don't fit any more, the JVM throws `StackOverflowError`. It's an `Error`, not an `Exception`: you normally don't catch it, you fix the recursion.

**Four kinds of "call" instructions** (a favourite senior interview topic):
| Bytecode | Used for | How the method is chosen |
|---|---|---|
| `invokestatic` | `static` methods | fixed at compile time |
| `invokespecial` | constructors, `private` methods, `super.x()` | fixed at compile time |
| `invokevirtual` | normal instance methods | at **runtime**, from the object's real class (Day 11 polymorphism) |
| `invokeinterface` | methods called through an interface type | at runtime, like invokevirtual |

### Pass-by-value, seen from inside
When you call `paint(nums)`, the JVM copies the **value in the `nums` box** into the new frame. For an `int` that value is the number. For an array or object, that value is a **reference** (an address-like pointer). So both frames now hold a copy of the same address and point at the same array on the heap:
```
main frame:   nums ──┐
                     ├──> heap: [999, 2, 3]
paint frame:  arr ───┘
```
`arr = new int[]{7, 7}` only changes the box in `paint`'s frame. When `paint` returns, that frame is thrown away, and `main`'s box was never touched. That's the whole story of "Java is pass-by-value."

### Overloading is decided by the compiler, not at runtime
For `show(5)` the compiler looks for candidates in **three phases** and stops at the first phase that finds a match:
1. Phase 1: exact match or **widening** only (`int` → `long`, `int` → `double`). No boxing, no varargs.
2. Phase 2: allow **boxing/unboxing** (`int` → `Integer`).
3. Phase 3: allow **varargs**.

Inside a phase, it picks the **most specific** method (for example `show(long)` beats `show(double)`, because a `long` can widen to a `double` but not the other way round). If two are equally specific, you get a compile error: "reference to show is ambiguous". The chosen method is written into the `.class` file, so the decision costs nothing at runtime.

### Varargs: `sum(int... numbers)`
Varargs is just a hidden array. The compiler rewrites the call:
```java
sum(1, 2, 3);                    // what you write
sum(new int[]{1, 2, 3});         // what the compiler produces
sum();                           // what you write
sum(new int[0]);                 // an empty array, never null (unless you pass null yourself)
```
- **Time:** O(k) to build the array of k arguments. **Space:** O(k) for the new array **on every call**. That's why logging libraries have fixed overloads like `info(String, Object, Object)` for hot paths.

### `String.join(" ", parts)`
```java
static String join(String sep, String... parts) {       // simplified
    StringBuilder sb = new StringBuilder();             // one growing buffer (Day 9)
    for (int i = 0; i < parts.length; i++) {            // each word in order
        if (i > 0) sb.append(sep);                      // separator only BETWEEN words
        sb.append(parts[i]);                            // the word itself
    }
    return sb.toString();                               // build the final String once
}
```
- Time O(total characters), space O(total characters) for the result.
- The real JDK first adds up all the lengths, then fills one exact-size array, so it never has to grow. `null` elements become the text `"null"`.

### `Math.max`, `Math.min`, `Math.abs`
```java
static int max(int a, int b) { return (a >= b) ? a : b; }   // pick the bigger one
static int min(int a, int b) { return (a <= b) ? a : b; }   // pick the smaller one
static int abs(int a)        { return (a < 0) ? -a : a; }   // flip negatives
```
- All O(1). The JIT turns them into single CPU instructions ("intrinsics").
- ⚠️ Trap: `Math.abs(Integer.MIN_VALUE)` is **still negative** (−2,147,483,648), because +2,147,483,648 doesn't fit in an `int`. Use `Math.absExact(x)` (Java 15+) to get an exception instead.
- For `double`, `Math.max(-0.0, 0.0)` is `0.0` and `Math.max(NaN, 5)` is `NaN`. The real code handles these special values.

### `Math.pow(a, b)` and `Math.sqrt(x)`
- Both work on `double` and are done by hardware or a highly tuned C routine. O(1).
- `Math.pow` always returns a `double`, so `(int) Math.pow(10, 9)` is fine, but for big powers of whole numbers use a loop or fast power with `long`, because a `double` only keeps about 15 to 16 exact digits: `(long) Math.pow(3, 39)` is **not** exactly 3³⁹.
- Fast power by halving (practice task 4) is **O(log n)**:
```java
static long power(long base, int exp) {  // x to the power n by halving
    if (exp == 0) return 1;                   // anything to the power 0 is 1
    long half = power(base, exp / 2);         // solve the half-size problem once
    return (exp % 2 == 0) ? half * half       // even: x^n = (x^(n/2))²
                          : half * half * base; // odd: one extra x
}
```

### `Math.round`, `Math.floor`, `Math.ceil`, `Math.floorMod`
```java
static long round(double x) { return (long) Math.floor(x + 0.5); } // the classic idea
static int floorMod(int x, int y) {  // a remainder that is never negative when y > 0
    int r = x % y;                            // Java's % keeps the sign of x: -7 % 3 = -1
    if ((r != 0) && ((r ^ y) < 0)) r += y;    // signs differ? shift into 0..y-1: -1 + 3 = 2
    return r;  // now in 0..y-1
}
```
- All O(1).
- Precise note: since Java 7, `Math.round` no longer literally computes `floor(x + 0.5)`, because that gives the wrong answer for `0.49999999999999994` (adding 0.5 rounds up to 1.0 in binary). The real code works on the bits of the double. The rule you should say in interviews is still "**round half up, toward positive infinity**".

### `Math.random()`
```java
static double random() {  // a number in [0.0, 1.0)
    return RandomHolder.SHARED.nextDouble();   // one shared java.util.Random, created on first use
}
```
`Random` is a **linear congruential generator**: `seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1)`. It's predictable if someone knows the seed, so never use it for passwords or tokens; use `java.security.SecureRandom`. In multi-threaded code prefer `ThreadLocalRandom.current().nextInt(1, 7)` (no shared lock). O(1).

### `Arrays.toString(int[])` (used in the pass-by-value demo)
Walks the array once and builds `"[a, b, c]"` with a `StringBuilder`. O(n) time and O(n) space for the text. Full inside code is in Day 8, section 15b.

### Run it yourself: `Day7Inside.java`
Everything in this section in one program: the stack running out, pass-by-value with arrays and ints, overloads chosen by the compiler, varargs, a simple `String.join` (checked against the JDK on 50,000 random lists), and the `Math` traps.

**New words:** a **stack frame** is the small "notebook page" a method gets for its parameters and local variables; the page is thrown away when the method returns. The **call stack** is the pile of those pages. A **reference** is the address of an object, like a house address written on paper; passing it to a method copies the paper, not the house.
```java
import java.util.*;                                         // Arrays, Random, List

public class Day7Inside {                                   // what really happens when methods are called
    static int depth = 0;                                   // how deep the recursion got

    static void dive() { depth++; dive(); }                 // calls itself forever: each call adds a stack frame

    static void reassign(int[] a) { a = new int[]{99}; }    // changes only the LOCAL copy of the reference
    static void mutate(int[] a) { a[0] = 99; }              // follows the copied reference to the SAME array
    static void bump(int x) { x++; }                        // changes only the local copy of the value

    static String which(Object o) { return "Object"; }      // overload 1
    static String which(String s) { return "String"; }      // overload 2 (more specific)

    static int count(int... xs) { return xs.length; }       // varargs: xs is a real int[] built by the caller

    static String myJoin(String sep, List<String> parts) {  // String.join, simplified
        StringBuilder sb = new StringBuilder();             // the result being built
        for (int i = 0; i < parts.size(); i++) {            // each part
            if (i > 0) sb.append(sep);                      // separator only BETWEEN parts
            sb.append(parts.get(i));                        // the part itself
        }
        return sb.toString();                               // done
    }

    public static void main(String[] args) {  // the program starts here
        try { dive(); } catch (StackOverflowError e) {      // the stack ran out of room
            System.out.println("StackOverflowError after more than 1,000 calls: " + (depth > 1000)); // exact depth varies
        }

        int[] arr = {1};                                    // one array object
        reassign(arr);                                      // the method got a COPY of the reference
        System.out.println("after reassign: " + arr[0]);    // still 1
        mutate(arr);                                        // the copy still points at the same array
        System.out.println("after mutate: " + arr[0]);      // now 99
        int n = 5; bump(n);                                 // a copy of 5 was bumped
        System.out.println("after bump: " + n);             // still 5

        Object o = "hi";                                    // declared type Object, real object a String
        System.out.println(which(o) + " " + which("hi") + " " + which((String) null)); // compiler picks by DECLARED type

        System.out.println(count() + " " + count(7) + " " + count(1, 2, 3) + " " + count(new int[]{4, 5})); // 0 1 3 2

        Random rnd = new Random(7);                         // fixed seed
        int bad = 0;                                        // disagreements with the JDK
        for (int t = 0; t < 50_000; t++) {                  // random lists of words
            List<String> parts = new ArrayList<>();         // the words
            int k = rnd.nextInt(5);                         // 0..4 words
            for (int i = 0; i < k; i++) parts.add("w" + rnd.nextInt(10)); // e.g. w3
            if (!myJoin(", ", parts).equals(String.join(", ", parts))) bad++; // must match
            int a = rnd.nextInt(), b = rnd.nextInt(41) - 20; // any int, and a small divisor
            if (b != 0 && Math.floorMod(a, b) != ((a % b) + b) % b) bad++; // floorMod = "remainder with the sign of b"
        }
        System.out.println("mismatches: " + bad);           // expect 0

        System.out.println(Math.round(2.5) + " " + Math.round(-2.5) + " " + Math.floor(-2.5) + " " + Math.ceil(-2.5) + " " + (int) -2.5);  // prints 3 -2 -3.0 -2.0 -2
        System.out.println(Math.abs(Integer.MIN_VALUE) + " " + Math.sqrt(-1) + " " + Math.pow(0, 0)); // traps
        double r = Math.random();                           // 0.0 <= r < 1.0
        int dice = (int) (r * 6) + 1;                       // scale to 0..5, shift to 1..6
        System.out.println("dice in 1..6: " + (dice >= 1 && dice <= 6)); // always true
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
StackOverflowError after more than 1,000 calls: true
after reassign: 1
after mutate: 99
after bump: 5
Object String String
0 1 3 2
mismatches: 0
3 -2 -3.0 -2.0 -2
-2147483648 NaN 1.0
dice in 1..6: true
```
**What the output teaches:**
- Endless recursion ends in `StackOverflowError`, not an infinite loop. The exact depth depends on the frame size and the `-Xss` setting (usually 10,000 to 50,000 simple frames), so never rely on a number.
- `reassign` could not swap the caller's array: it received a **copy of the reference**. `mutate` changed the array itself, because both copies point to the same house. `bump` changed only its own copy of 5. Java is **always** pass-by-value; for objects the value being passed is the reference.
- `which(o)` printed `Object` even though `o` holds a String. **Overloads are chosen at compile time by the declared type.** (Overrides are chosen at run time; see Day 11.) `which((String) null)` picks the String version.
- `count()` gives 0: varargs with no arguments builds an **empty array**, never `null`.
- `Math.round(-2.5)` is −2 (it rounds half up), `floor(-2.5)` is −3.0, `ceil(-2.5)` is −2.0, and `(int) -2.5` is −2 (a cast chops toward zero). `Math.abs(Integer.MIN_VALUE)` is still negative, `Math.sqrt(-1)` is `NaN` (no exception), and `Math.pow(0, 0)` is 1.0.

## 17c. Corrections and precision notes
> **In one line:** corrections and exact facts about methods.
>
> **Picture:** a red-pen correction in the margin.

- **Section 11, dice roll:** the line `System.out.println((int) (Math.random() * 6) + 1 >= 1);` prints `true`, not a dice number, because the `>= 1` turns the whole thing into a comparison. The correct dice roll is:
```java
int dice = (int) (Math.random() * 6) + 1;   // random() gives 0.0 up to (not incl.) 1.0; ×6 → 0..5.999; cast → 0..5; +1 → 1..6
System.out.println(dice);                   // prints a number from 1 to 6
```
- **Section 11, `Math.round`:** "rounds half up" is right. "`round` is `floor(x + 0.5)`" (interview answer 11) is the textbook idea, but see 17b for the one value where that formula and the real method differ.
- **Section 13, stack size:** the default thread stack on 64-bit Linux and Windows is **1 MB** (`-Xss1m`). How many frames fit depends on frame size; the demo printed about 28,000 calls on JDK 21, and that number changes between runs and JIT states.
- **`Math.abs` can return a negative number** (see 17b). Worth adding to your list of overflow traps.

## 17d. More scenario-based questions
> **In one line:** real work situations where methods decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A utility `static double average(int... values)` is called from a dashboard 2 million times a minute, and the GC log shows lots of short-lived `int[]` objects. Why, and how do you fix it?**
   Every varargs call allocates a new array. Add fixed overloads for the common cases (`average(int a, int b)`, `average(int a, int b, int c)`) or pass an existing array.
8. **A teammate writes `static int hash(String s) { return Math.abs(s.hashCode()) % 10; }` to pick one of 10 partitions. Once in a while it throws `ArrayIndexOutOfBoundsException: Index -8`. How?**
   When `hashCode()` is `Integer.MIN_VALUE` (a real example: `"polygenelubricants".hashCode()` is exactly −2,147,483,648), `Math.abs` stays negative, and −2,147,483,648 `% 10` is **−8**, a negative index. (Sneaky detail: with 16 partitions this exact value gives `% 16` = 0, so the bug hides until someone changes the partition count.) Use `Math.floorMod(s.hashCode(), 10)` or `(s.hashCode() & 0x7fffffff) % 10`.
9. **Two overloads `log(String msg, Object... args)` and `log(String msg, Throwable t)` exist. A call `log("failed", e)` with an exception goes to the wrong method in a code review example. Which one does Java pick?**
   `log(String, Throwable)`. Phase 1 (no varargs) finds it, so varargs is never considered. Knowing the three phases lets you predict which overload runs without guessing.
10. **A recursive method that walks a folder tree works on your laptop but throws `StackOverflowError` on the production WildFly server for the same folders. What could differ?**
   The thread stack size. Server worker threads may be created with a smaller stack (`-Xss` or the thread pool's settings), so fewer frames fit. Make the walk iterative with an `ArrayDeque`, which uses heap memory, or use `Files.walk`.

**Practice:** solve [day-07-practice-problems.md](day-07-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 17e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** six small programs inside one, printing each call, return and choice as it happens.
>
> **Picture:** a slow-motion replay of a cricket shot: you see every movement that was too fast to notice live.

Read each trace slowly, one line at a time. Every line is something the computer really did, in that order.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | `factorial(4)` pushing and popping frames | Calls go in deeper (more indent); answers come back out in reverse order |
| 2 | `sumDigits` doing one digit per call | Each frame does a tiny job; the base case `sumDigits(0)` ends the chain |
| 3 | What a method can and cannot change | Copy of a number: no effect. Copy of an arrow: can change the array, cannot re-point yours |
| 4 | Which overload the compiler picks | Widening beats boxing beats varargs |
| 5 | Order of work in `add(a(), b())` | Arguments are worked out left to right, before the method starts |
| 6 | Overflow inside recursion | `factorial(21)` gives a wrong negative number with no error |

```java
public class Day7Trace {                                        // prints what happens step by step when methods call each other
    static int depth = 0;                                       // how many calls are open right now
    static String pad() { return "  ".repeat(depth); }          // two spaces per open call, so the picture shows nesting

    static long factorial(int n) {                              // n! with a trace of every call and return
        System.out.println(pad() + "call factorial(" + n + ")"); // a new frame is pushed
        depth++;                                                // one more open call
        long result = (n <= 1) ? 1 : n * factorial(n - 1);      // base case or recursive case
        depth--;                                                // this frame is about to be popped
        System.out.println(pad() + "return " + result + " from factorial(" + n + ")"); // the answer goes back
        return result;                                          // hand it to the caller
    }
    static int sumDigits(int n) {                               // digit sum, no trace (used for the table below)
        if (n == 0) return 0;                                   // base case
        return n % 10 + sumDigits(n / 10);                      // last digit + the rest
    }
    static void tryChange(int x) { x = 100; }                   // changes only its own copy
    static void paint(int[] a) { a[0] = 999; }                  // follows the arrow and changes the real array
    static void reassign(int[] a) { a = new int[]{7, 7}; }      // re-points its own copy of the arrow
    static void show(long x) { System.out.println("  picked show(long)"); }       // widening match
    static void show(Integer x) { System.out.println("  picked show(Integer)"); } // boxing match
    static void show(int... x) { System.out.println("  picked show(int...)"); }   // varargs match
    static int a() { System.out.println("  a() runs"); return 1; } // shows the order arguments are worked out
    static int b() { System.out.println("  b() runs"); return 2; } // second argument
    static int add(int x, int y) { System.out.println("  add starts"); return x + y; } // runs after both arguments

    public static void main(String[] args) {                    // run every trace
        System.out.println("Trace 1: factorial(4), one line per push and pop");   // heading for this trace
        factorial(4);                                           // watch the stack grow and shrink
        System.out.println("Trace 2: sumDigits peels one digit per call");   // heading for this trace
        int n = 4821;                                           // starting number
        while (n != 0) {                                        // show each call's own work
            System.out.println("  sumDigits(" + n + ") = " + (n % 10) + " + sumDigits(" + (n / 10) + ")"); // one frame's job
            n /= 10;                                            // the next, smaller call
        }
        System.out.println("  sumDigits(0) = 0 (base case), total = " + sumDigits(4821)); // 15
        System.out.println("  sumDigits(-123) = " + sumDigits(-123) + " (the sign stays)"); // -6
        System.out.println("Trace 3: what each method can change");   // heading for this trace
        int v = 5; tryChange(v);                                // copy of 5 goes in
        System.out.println("  after tryChange: v = " + v);      // still 5
        int[] arr = {1, 2, 3}; paint(arr);                      // copy of the arrow goes in
        System.out.println("  after paint: arr[0] = " + arr[0]); // 999
        reassign(arr);                                          // the copy is re-pointed, not ours
        System.out.println("  after reassign: arr.length = " + arr.length); // still 3
        System.out.println("Trace 4: which overload does show(5) pick?");   // heading for this trace
        show(5);                                                // int: widening to long wins
        show(Integer.valueOf(5));                               // already an Integer: exact match
        show();                                                 // no arguments: only varargs fits
        show(1, 2);                                             // two ints: only varargs fits
        System.out.println("Trace 5: arguments are worked out left to right, before the call");   // heading for this trace
        System.out.println("  add(a(), b()) = " + add(a(), b())); // a, then b, then add
        System.out.println("Trace 6: factorial(21) overflows silently");   // heading for this trace
        System.out.println("  factorial(20) = " + quiet(20) + ", factorial(21) = " + quiet(21)); // the second one is wrong
    }
    static long quiet(int n) { return n <= 1 ? 1 : n * quiet(n - 1); } // the same factorial without printing
}
```
```text
Trace 1: factorial(4), one line per push and pop
call factorial(4)
  call factorial(3)
    call factorial(2)
      call factorial(1)
      return 1 from factorial(1)
    return 2 from factorial(2)
  return 6 from factorial(3)
return 24 from factorial(4)
Trace 2: sumDigits peels one digit per call
  sumDigits(4821) = 1 + sumDigits(482)
  sumDigits(482) = 2 + sumDigits(48)
  sumDigits(48) = 8 + sumDigits(4)
  sumDigits(4) = 4 + sumDigits(0)
  sumDigits(0) = 0 (base case), total = 15
  sumDigits(-123) = -6 (the sign stays)
Trace 3: what each method can change
  after tryChange: v = 5
  after paint: arr[0] = 999
  after reassign: arr.length = 3
Trace 4: which overload does show(5) pick?
  picked show(long)
  picked show(Integer)
  picked show(int...)
  picked show(int...)
Trace 5: arguments are worked out left to right, before the call
  a() runs
  b() runs
  add starts
  add(a(), b()) = 3
Trace 6: factorial(21) overflows silently
  factorial(20) = 2432902008176640000, factorial(21) = -4249290049419214848
```
**What to notice:**
- In Trace 1 the deepest call (`factorial(1)`) is the first one to finish. That is the "last in, first out" rule of a stack.
- The stack held 4 frames at the deepest point, so the extra memory is O(n) for `factorial(n)`.
- In Trace 3, only `paint` changed what the caller sees, because it changed the array through the shared arrow.
- In Trace 6, the answer for 21 is negative. Use `Math.multiplyExact` or `BigInteger` when the result might be too big.

## 17f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library method from this note as a few lines of plain Java, with its cost, checked against the real one.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `Math.max(a, b)` / `Math.min(a, b)` | the bigger / smaller of two | `a >= b ? a : b` | O(1) | O(1) |
| `Math.abs(x)` | drops the minus sign | `x < 0 ? -x : x` (so `abs(MIN_VALUE)` stays negative) | O(1) | O(1) |
| `Math.pow(a, b)` | a to the power b, as a `double` | for whole numbers: multiply by halving the exponent (below) | O(1) in hardware; the loop is O(log b) | O(1) |
| `Math.sqrt(x)` | square root, as a `double` | for whole numbers: binary search for the biggest r with r × r ≤ n | O(1) in hardware; the search is O(log n) | O(1) |
| `Math.floor` / `Math.ceil` | round down / up to a whole number | cast to `long` (cuts toward 0), then step down once if x was negative with a fraction | O(1) | O(1) |
| `Math.round(x)` | nearest whole number, halves go up | about `floor(x + 0.5)` (see the precision note in 17c) | O(1) | O(1) |
| `Math.floorMod(x, y)` | remainder with the sign of y | `((x % y) + y) % y` | O(1) | O(1) |
| `Math.random()` | a double in [0.0, 1.0) | one shared `java.util.Random`, `nextDouble()` | O(1) | O(1) |
| `String.join(sep, parts)` | the parts glued with sep between them | a `StringBuilder`, adding sep before every part except the first | O(total length) | O(total length) |
| `Arrays.toString(arr)` | `[1, 2, 3]` text for an array | a `StringBuilder` with `"[" `, `", "` between items, `"]"` | O(n) | O(n) |
| `StringBuilder.append(x)` | adds to the end of a growing buffer | copy into free slots; double the array when full | O(length of x), amortized | O(1) per char, amortized |

The program writes the whole-number versions by hand and checks them against the JDK on 100,000 random inputs. The last lines show two traps of working in `double`.

```java
import java.util.*;                                             // Arrays, Random, List

public class Day7Builtins {                                     // hand-made versions of the built-ins used in this note, checked against the JDK
    static int myMax(int a, int b) { return a >= b ? a : b; }   // Math.max: the bigger one
    static int myMin(int a, int b) { return a <= b ? a : b; }   // Math.min: the smaller one
    static int myAbs(int x) { return x < 0 ? -x : x; }          // Math.abs: MIN_VALUE stays negative, same as the JDK
    static long myPow(long base, int exp) {                     // whole-number power by halving, O(log exp)
        long result = 1;                                        // x^0 = 1
        while (exp > 0) {                                       // until no bits of exp are left
            if ((exp & 1) == 1) result *= base;                 // this bit is on: multiply it in
            base *= base;                                       // x, x², x⁴, x⁸ ...
            exp >>= 1;                                          // move to the next bit
        }
        return result;                                          // the power
    }
    static long myIsqrt(long n) {                               // floor of the square root, by binary search
        long lo = 0, hi = Math.min(n, 3037000499L);             // 3037000499² is the largest square that fits in a long
        while (lo < hi) {                                       // narrow the range
            long mid = (lo + hi + 1) / 2;                       // round up so the loop always moves
            if (mid * mid <= n) lo = mid; else hi = mid - 1;    // keep the half that can hold the answer
        }
        return lo;                                              // the biggest r with r*r <= n
    }
    static double myFloor(double x) {                           // Math.floor for numbers that fit in a long
        long t = (long) x;                                      // a cast cuts toward zero: -2.5 -> -2
        return (x < t) ? t - 1 : t;                             // negative with a fraction: one more step down
    }
    static double myCeil(double x) { return -myFloor(-x); }     // ceil is floor seen in a mirror
    static String myToString(int[] a) {                         // Arrays.toString
        if (a == null) return "null";                           // the JDK prints null for a null array
        StringBuilder sb = new StringBuilder("[");              // opening bracket
        for (int i = 0; i < a.length; i++) {                    // each element
            if (i > 0) sb.append(", ");                         // comma and space between items
            sb.append(a[i]);                                    // the number itself
        }
        return sb.append(']').toString();                       // closing bracket
    }
    public static void main(String[] args) {                    // compare each hand version with the JDK one
        Random r = new Random(7);                               // fixed seed: the same run every time
        int bad = 0;                                            // mismatches
        for (int t = 0; t < 100000; t++) {                      // many random inputs
            int a = r.nextInt(), b = r.nextInt();               // any ints
            if (Math.max(a, b) != myMax(a, b) || Math.min(a, b) != myMin(a, b) || Math.abs(a) != myAbs(a)) bad++; // compare
            int base = r.nextInt(21) - 10, exp = r.nextInt(15); // small enough that the power fits
            if ((long) Math.pow(base, exp) != myPow(base, exp)) bad++; // Math.pow works in double; exact for these sizes
            long n = r.nextLong() & Long.MAX_VALUE;             // a non-negative long
            long s = myIsqrt(n);                                // hand square root
            if (!(s * s <= n && (s + 1) * (s + 1) > n)) bad++;  // the definition of floor(sqrt(n))
            double x = (r.nextDouble() - 0.5) * 2e6;            // a double between -1,000,000 and 1,000,000
            if (Math.floor(x) != myFloor(x) || Math.ceil(x) != myCeil(x)) bad++; // compare
            int[] arr = new int[r.nextInt(5)];                  // a short array, maybe empty
            for (int i = 0; i < arr.length; i++) arr[i] = r.nextInt(100) - 50; // fill it
            if (!Arrays.toString(arr).equals(myToString(arr))) bad++; // compare
        }
        System.out.println("random checks: 100000 rounds, mismatches = " + bad); // expect 0
        System.out.println("(long) Math.sqrt(999999999999999999L) = " + (long) Math.sqrt(999999999999999999L) + ", exact = " + myIsqrt(999999999999999999L)); // double rounding trap
        System.out.println("Math.pow(3, 39) as long = " + (long) Math.pow(3, 39) + ", exact = " + myPow(3, 39)); // double has only 53 bits
        System.out.println("myFloor(-2.5) = " + myFloor(-2.5) + ", myCeil(-2.5) = " + myCeil(-2.5)); // -3.0 and -2.0
        System.out.println("Arrays.toString(new int[0]) = " + Arrays.toString(new int[0]) + ", null array -> " + Arrays.toString((int[]) null)); // [] and null
    }
}
```
```text
random checks: 100000 rounds, mismatches = 0
(long) Math.sqrt(999999999999999999L) = 1000000000, exact = 999999999
Math.pow(3, 39) as long = 4052555153018976256, exact = 4052555153018976267
myFloor(-2.5) = -3.0, myCeil(-2.5) = -2.0
Arrays.toString(new int[0]) = [], null array -> null
```
**What to notice:**
- Zero mismatches for max, min, abs, floor, ceil, `Arrays.toString` and small powers.
- `(long) Math.sqrt(999999999999999999L)` gives 1,000,000,000, which is one too many. A `double` keeps only about 15 to 16 digits, so the input was rounded before the square root was taken. For exact whole-number roots, use a binary search or check `r * r > n` and step down.
- `(long) Math.pow(3, 39)` ends in ...256 instead of ...267. A `double` has 53 bits of precision, so big powers lose their last digits. For exact whole-number powers, use the halving loop (with `multiplyExact` if it might overflow).
- `Arrays.toString` of an empty array is `[]`, and of a `null` array is the text `null` (no crash).

## 18. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Method = named reusable block: `modifiers returnType name(params) { body }`.
- `return` sends back a value and exits; `void` returns nothing.
- Static = class-level, no object; instance = needs an object.
- Java is always pass-by-value (copy of the value or of the reference).
- Overloading: same name, different parameters; resolution exact → widening → boxing → varargs; return type alone doesn't count.
- Varargs `type...`: one, last, is an array.
- Call stack = LIFO frames; stack trace = the stack at the crash; recursion needs a base case; deep recursion → `StackOverflowError`.

**Next:** Arrays, the first real data structure: many values in one row of boxes.

## 19. Live lesson recap (taught 2026-12-07)
> **In one line:** today's 30-minute class covered only the core idea: define a method once, call it many times, pass values in, get one value back.
>
> **Picture:** a juice machine you build once and press whenever you're thirsty.

### What was taught
- **Define vs call:** writing `static int max(int a, int b) { ... }` builds the machine; writing `max(4, 9)` presses the button.
- **Parameter vs argument:** `a` and `b` are the empty slots (parameters); `4` and `9` are the fruit you put in (arguments).
- **`return`:** hands one value back and ends the method at once. `void` means "gives nothing back".
- **Methods calling methods:** `maxOfThree` reuses `max` instead of repeating the if/else.
- **Loop code becomes a method:** the Day 6 reverse-a-number loop moved into `reverse(int n)`, and `isPalindrome` became one line.

### Verified code (JDK 21, `java Day7Live.java`)
```java
public class Day7Live {                                  // the class that holds our methods
    static int max(int a, int b) {                       // takes two ints, gives back the bigger one
        if (a > b) return a;                             // a is bigger: send it back, stop here
        return b;                                        // otherwise b (also covers a == b)
    }
    static int maxOfThree(int a, int b, int c) {         // reuse max instead of writing new if/else
        return max(max(a, b), c);                        // inner call runs first, its answer feeds the outer call
    }
    static int reverse(int n) {                          // Day 6 loop, now packed into a method
        int rev = 0;                                     // reversed number is built here
        while (n > 0) {                                  // while digits remain
            rev = rev * 10 + n % 10;                     // shift rev left, glue on the last digit
            n = n / 10;                                  // chop the last digit off n (the local copy)
        }
        return rev;                                      // hand the answer back
    }
    static boolean isPalindrome(int n) {                 // YES/NO question, so return type is boolean
        return n == reverse(n);                          // n is unchanged here: reverse got a copy
    }
    public static void main(String[] args) {             // the program starts here
        System.out.println(max(4, 9));                   // 9
        System.out.println(maxOfThree(7, 12, 3));        // 12
        System.out.println(reverse(12345));              // 54321
        System.out.println(isPalindrome(12321) ? "YES" : "NO"); // YES
        System.out.println(isPalindrome(1230) ? "YES" : "NO");  // NO (reverse gives 321)
    }
}
```

### Dry run: `maxOfThree(7, 12, 3)`
| Step | Call | Returns |
|---|---|---|
| 1 | `max(7, 12)` (inner call first) | 12 |
| 2 | `max(12, 3)` | 12 |
| 3 | `maxOfThree` returns | 12 |

Each call gets its own stack frame (its own `a`, `b`), pushed when called and popped when it returns.

### Cost
- `max`, `maxOfThree`: O(1) time, O(1) space.
- `reverse`, `isPalindrome`: O(d) time where d = number of digits (about log₁₀ n), O(1) extra space.
- Calling a method has a tiny fixed cost (push a frame, jump, pop). The JIT often **inlines** small methods, so the cost disappears in hot code. Never avoid methods for "speed".

### Live practice tasks
1. **Biggest of Three:** write `max(int a, int b)`, then `maxOfThree(int a, int b, int c)` that reuses it. Read 3 numbers with Scanner and print the biggest (7 12 3 gives 12; also try -5 -2 -9 gives -2).
2. **Loops to methods:** turn the Day 6 homework into `reverse(int n)` and `isPalindrome(int n)`, then call them from `main` (12321 gives 12321 and YES; 1230 gives 321 and NO).

### Live scenario question with model answer
**Q:** In a MACK-DMS style codebase, the 10%-off-above-₹1000 discount rule is copy-pasted in 5 different screens. Finance changes it to 12%, a developer updates 4 places, and one screen keeps charging the old price. What went wrong, and how do methods prevent it?

**A:** The same rule lived in 5 copies, so a change needed 5 edits and one was missed (this is the DRY principle being broken: Don't Repeat Yourself). Put the rule in one method, for example `static double finalPrice(double price)`, and have all 5 screens call it. Now the change is made in one place, it is easy to unit-test once, and every screen stays consistent. Bonus: put the rate in one named constant (`DISCOUNT_RATE`) or config so the next change doesn't touch the logic at all.

### Interview quick-fire from today
- **Parameter vs argument?** Parameter is the variable in the definition; argument is the actual value in the call.
- **Can a method return two values?** Not directly. Return an object/record or an array holding both.
- **Is the return type part of the signature?** No. Name + parameter types only, so two methods differing only in return type don't compile.
- **What does `return;` do in a `void` method?** Exits early, returning nothing.
- **Does `reverse(n)` change the caller's `n`?** No. Java passes a copy of primitives (pass-by-value, section 6).

### Next lesson preview
Method overloading and varargs (sections 7 and 8), then pass-by-value in depth (section 6).
