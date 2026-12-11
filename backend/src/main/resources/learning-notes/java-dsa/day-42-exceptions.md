# Day 42: Exceptions (checked vs unchecked, try/catch/finally, try-with-resources, custom exceptions)

## 1. Simple explanation
> **In one line:** an exception is Java's way of saying "something went wrong here, and I can't continue normally", and handing the problem to whoever is ready to deal with it.
>
> **Picture:** a fire alarm in an office. When a fire starts (an error), the person nearby doesn't keep typing. The alarm goes off (**throw**), people leave their desks floor by floor (the **stack unwinds**), and the first trained fire warden on the way (**catch**) takes charge. Whatever happens, the last person out switches off the gas (**finally**).

Without exceptions, every method would have to return a special "error code" and every caller would have to check it. People forget to check, and the program keeps going with bad data. With exceptions, the error **cannot be ignored silently**: if nobody catches it, the program stops and prints exactly where it happened (the **stack trace**).

| Idea | What it means | Keyword |
|---|---|---|
| **Throw** | Raise the alarm | `throw new X(...)` |
| **Catch** | Handle the alarm | `try { ... } catch (X e) { ... }` |
| **Finally** | Always run, error or not | `finally { ... }` |
| **Declare** | Warn callers that this method may raise a checked alarm | `throws X` |
| **Auto-close** | Close files, sockets and locks for you | `try (var r = ...) { ... }` |

Where you meet it at work:
- **Input validation:** a REST controller turns a bad request into `IllegalArgumentException`, and a global handler maps it to HTTP 400.
- **I/O:** files, sockets and databases fail for reasons outside your code (disk full, network down), so their methods throw **checked** `IOException` / `SQLException`.
- **Resource safety:** `try-with-resources` guarantees that connections and files are closed even when a query fails, which prevents "too many open files" outages.
- **Retries:** a payment client catches a timeout, retries 3 times with backoff, then wraps the failure in a business exception such as `PaymentFailedException`.

## 2. Key definitions
> **In one line:** the words you'll hear in every exception question, each with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Exception** | An object describing an error, created and thrown at run time | `new IllegalStateException("closed")` |
| **Throwable** | The root class of everything that can be thrown | `Throwable` → `Error`, `Exception` |
| **Error** | A serious problem the program usually can't fix | `OutOfMemoryError`, `StackOverflowError` |
| **Checked exception** | The compiler forces you to catch it or declare it with `throws` | `IOException`, `SQLException`, `InterruptedException` |
| **Unchecked exception** | A `RuntimeException` (or `Error`); the compiler doesn't force handling | `NullPointerException`, `IllegalArgumentException` |
| **Stack trace** | The list of method calls that were active when the exception was created | `at Main.parse(Main.java:12)` |
| **Unwinding** | Leaving methods one by one until a matching `catch` is found | `c()` → `b()` → `a()` |
| **Cause (chaining)** | The original exception kept inside a new one | `new ServiceException("load failed", e)` |
| **Suppressed exception** | A second exception (usually from `close()`) attached to the main one so it isn't lost | `e.getSuppressed()` |
| **Resource** | Anything that must be closed: it implements `AutoCloseable` | `BufferedReader`, `Connection`, `Lock` wrapper |
| **Multi-catch** | One catch block for several unrelated types | `catch (IOException \| SQLException e)` |
| **Exception table** | The bytecode list "if an exception happens between these instructions, jump here" | shown by `javap -c` |

**Note:** "unchecked" doesn't mean "unimportant". It means "the compiler doesn't check that you handled it". A `NullPointerException` is unchecked, and it's the most common production crash.

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **throw** | Hand a problem object to whoever called you, right now | `throw new IllegalStateException("closed");` |
| **throws** | A label on a method saying "I might hand you this checked problem" | `void read() throws IOException` |
| **catch** | A block that takes the problem and deals with it | `catch (IOException e) { retry(); }` |
| **finally** | A block that runs however the try ends | closing a lock in `finally` |
| **Propagate** | Let a problem pass up to your caller without catching it | `b()` doesn't catch, so `a()` gets it |
| **Rethrow** | Catch a problem, do something (log), then throw it again | `catch (IOException e) { log(e); throw e; }` |
| **Precise rethrow** | The compiler remembers the real types a caught `Exception` can be | `catch (Exception e) { throw e; }` with `throws IOException` |
| **Wrap / translate** | Put a low-level problem inside a new one that fits your layer | `new StorageException("save failed", ioEx)` |
| **Domain exception** | An exception named after your business problem | `InsufficientFundsException` |
| **AutoCloseable** | The interface with one method, `close()`, that try-with-resources calls | `class Res implements AutoCloseable` |
| **Closeable** | The older I/O version of `AutoCloseable`; its `close()` throws only `IOException` | `InputStream implements Closeable` |
| **Unreachable code** | Code the compiler can prove can never run, so it refuses it | a catch for a child after its parent |
| **Override** | A child class replacing a parent's method with its own | `B.f()` replacing `A.f()` |
| **Bytecode** | The simple instructions javac writes into `.class` files | `athrow`, `areturn` |
| **javap** | A JDK tool that prints the bytecode and exception table of a class | `javap -c FlowDemo` |
| **fillInStackTrace** | The method that records the call stack when an exception is created | the expensive part of `new Exception()` |
| **JIT** | The part of the JVM that turns hot bytecode into machine code while running | it also does "fast throw" |
| **Fast throw** | The JIT reusing a ready-made exception with no stack trace after many throws | NPE log lines with no `at ...` |
| **Interrupt flag** | A yes/no mark on a thread meaning "please stop" | `Thread.currentThread().interrupt()` sets it |
| **Shutdown hook** | Code the JVM runs when it is asked to exit | `Runtime.getRuntime().addShutdownHook(t)` |
| **NaN / Infinity** | Special `double` values for "not a number" and "too big"; no exception is thrown | `0.0 / 0` is NaN, `5.0 / 0` is Infinity |

## 3. The exception family tree: checked vs unchecked
> **In one line:** everything under `RuntimeException` and `Error` is unchecked; every other `Exception` is checked.
>
> **Picture:** a family tree. Grandparent `Throwable` has two children: `Error` (emergencies like a building collapse) and `Exception` (everyday problems). One branch of `Exception`, called `RuntimeException`, holds the "you made a programming mistake" problems.

```
Throwable
├── Error                        (unchecked: don't catch, usually fatal)
│   ├── OutOfMemoryError
│   ├── StackOverflowError
│   └── AssertionError
└── Exception                    (checked, except the RuntimeException branch)
    ├── IOException              (checked)
    │   ├── FileNotFoundException
    │   └── EOFException
    ├── SQLException             (checked)
    ├── InterruptedException     (checked)
    ├── CloneNotSupportedException (checked)
    └── RuntimeException         (unchecked)
        ├── NullPointerException
        ├── IllegalArgumentException
        │   └── NumberFormatException
        ├── IllegalStateException
        ├── IndexOutOfBoundsException
        │   ├── ArrayIndexOutOfBoundsException
        │   └── StringIndexOutOfBoundsException
        ├── ArithmeticException            (int divide by zero)
        ├── ClassCastException
        ├── UnsupportedOperationException  (List.of(...).add)
        └── ConcurrentModificationException
```

**Rule of thumb for which to use:**

| Situation | Use | Why |
|---|---|---|
| The caller made a mistake (bad argument, wrong state) | **Unchecked** (`IllegalArgumentException`, `IllegalStateException`) | The fix is to change the calling code, not to catch |
| Something outside the program failed and the caller can reasonably recover (file missing, network down) | **Checked** (`IOException`) or a domain exception | The compiler reminds every caller to plan for it |
| The JVM itself is in trouble | **Error** (never throw it yourself) | Nothing sensible can be done |

Modern frameworks (Spring, most libraries written after 2010) lean towards unchecked exceptions, because checked exceptions don't work well with lambdas and streams (see Day 45) and force `throws` clauses through every layer. Know both sides for the interview.

**Dry run: does it compile?**

| Code | Compiles? | Why |
|---|---|---|
| `void f() { throw new IOException(); }` | ❌ | checked and neither caught nor declared |
| `void f() throws IOException { throw new IOException(); }` | ✅ | declared |
| `void f() { throw new IllegalStateException(); }` | ✅ | unchecked |
| `try { int x = 1; } catch (IOException e) { }` | ❌ | "exception is never thrown in body": a checked catch needs a body that can throw it |
| `try { int x = 1; } catch (Exception e) { }` | ✅ | `Exception` also covers runtime exceptions, so it's always allowed |
| `catch (Exception e) {} catch (IOException e) {}` | ❌ | the second block is unreachable: the parent already caught it |
| `catch (IOException \| Exception e)` | ❌ | multi-catch alternatives can't be parent and child |
| Overriding `void f() throws IOException` with `void f() throws Exception` | ❌ | an override may throw **fewer or narrower** checked exceptions, not broader |
| Overriding `void f()` with `void f() throws RuntimeException` | ✅ | unchecked exceptions are free |

**Note:** `UncheckedIOException` (Java 8) is the standard wrapper that turns an `IOException` into an unchecked one, for example inside a lambda.

## 4. try / catch / finally: the exact flow
> **In one line:** Java runs the `try`; on an exception it jumps to the **first** matching `catch`; and `finally` runs on **every** way out (normal end, exception, `return`, `break`, `continue`).
>
> **Picture:** a cooking recipe with a safety step. You cook (try). If something burns, you follow the "burnt" instructions (catch). And whatever happened, you switch off the stove at the end (finally).

```java
public class FlowDemo {  // the whole program: FlowDemo
    static String run(int mode) {                                // mode decides how the try block ends
        StringBuilder log = new StringBuilder();                 // records the order of events
        try {                                                    // the protected block
            log.append("try ");                                  // always starts here
            if (mode == 1) throw new IllegalArgumentException(); // leave the try with an exception
            if (mode == 2) return log.append("return ").toString(); // leave the try with return (finally still runs)
            log.append("end ");                                  // normal end of the try
        } catch (IllegalArgumentException e) {  // runs only if the try threw this type (or a child)
            log.append("catch ");                                // runs only for mode 1
        } finally {  // runs on every exit: normal, return, or exception
            log.append("finally");                               // runs in every mode
        }
        return log.toString();                                   // reached in modes 0 and 1
    }

    public static void main(String[] args) {  // the program starts here
        for (int mode = 0; mode <= 2; mode++)                    // try all three ways out
            System.out.println(mode + ": " + run(mode));         // print the event order
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
0: try end finally
1: try catch finally
2: try return
```

**Dry run:** why mode 2 prints `try return ` without `finally`.

| Step | What happens | `log` |
|---|---|---|
| 1 | `"try "` appended | `try ` |
| 2 | `return log.append("return ").toString()`: the expression is **evaluated first**, creating the String `"try return "` | `try return ` |
| 3 | The return value is saved in a hidden local variable | (saved: `"try return "`) |
| 4 | `finally` runs: appends `"finally"` to the **StringBuilder** | `try return finally` |
| 5 | The method returns the **saved String**, which was made before step 4 | returns `try return ` |

So `finally` did run (the builder changed), but it couldn't change a value that was already computed. If the saved value were a mutable object (the builder itself), the caller **would** see the change. This is a classic trick question.

**The rules, one by one:**
1. Catch blocks are checked **top to bottom**; the first one whose type matches wins. Put **specific types first** (`FileNotFoundException` before `IOException`), or the compiler rejects the code as unreachable.
2. **Multi-catch** `catch (A | B e)`: `e` is implicitly `final`, and its type is the closest common parent.
3. `finally` runs after the try (and after the catch, if one ran), **even if the catch throws**.
4. `finally` does **not** run if the JVM stops: `System.exit()`, a crash, `kill -9`, or a thread that never leaves the try (an infinite loop).
5. An exception that no catch matches continues up the call stack **after** `finally` runs.

### The three finally traps
> **In one line:** never `return` or `throw` from `finally`, because it silently replaces what the try block was doing.
>
> **Picture:** the last person to speak in a meeting decides what the boss hears. If `finally` speaks (returns or throws), the try block's message is thrown away.

```java
public class FinallyTraps {  // the whole program: FinallyTraps
    @SuppressWarnings("finally")  // silence the "finally cannot complete normally" warning on purpose
    static int returnWins() {                                  // which return wins?
        try { return 1; }                                      // the try wants to return 1
        finally { return 2; }                                  // TRAP 1: this return replaces it
    }

    @SuppressWarnings("finally")  // silence the "finally cannot complete normally" warning on purpose
    static int swallowed() {                                   // where does the exception go?
        try { throw new IllegalStateException("real problem"); } // the real error...
        finally { return -1; }                                 // TRAP 2: ...vanishes; the caller sees -1, no exception
    }

    static void masked() {                                     // which exception does the caller see?
        try { throw new IllegalStateException("real problem"); } // the real error...
        finally { throw new RuntimeException("cleanup failed"); } // TRAP 3: ...is replaced by this one
    }

    static int primitiveCopy() {                               // can finally change a returned primitive?
        int x = 10;                                            // a local primitive
        try { return x; }                                      // value 10 is saved for returning
        finally { x = 20; }                                    // changing x now has no effect on the saved value
    }

    public static void main(String[] args) {  // the program starts here
        System.out.println(returnWins());                      // 2
        System.out.println(swallowed());                       // -1: the exception disappeared
        try { masked(); } catch (RuntimeException e) { System.out.println(e.getMessage()); } // cleanup failed
        System.out.println(primitiveCopy());                   // 10
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
2
-1
cleanup failed
10
```

- **Trap 1 and 2:** javac warns ("finally clause cannot complete normally", visible with `-Xlint:finally`), but the code compiles. Sonar and IntelliJ flag it too.
- **Trap 3** is why try-with-resources exists: with a hand-written `finally { in.close(); }`, an exception from `close()` hides the real error from the try.

## 5. try-with-resources and what the compiler turns it into
> **In one line:** `try (R r = ...) { ... }` closes `r` automatically, in reverse order, and keeps a `close()` failure as a "suppressed" exception instead of letting it hide the real one.
>
> **Picture:** a hotel room key card that switches off the lights when you leave. You never forget, even if you leave in a hurry (an exception), and if the lights themselves break while switching off, the receptionist notes it on your bill instead of forgetting why you left.

**New word: `AutoCloseable`.** An interface with one method, `void close() throws Exception`. `Closeable` (from `java.io`) is its older child, whose `close()` throws `IOException` and must be safe to call twice (idempotent).

```java
try (BufferedReader in = Files.newBufferedReader(path);    // opened first
     BufferedWriter out = Files.newBufferedWriter(copy)) { // opened second
    out.write(in.readLine());                               // the work
}                                                           // closes out first, then in (reverse order)
```

**What the compiler generates** (simplified from the Java Language Specification, section 14.20.3), for one resource:

```
final BufferedReader in = Files.newBufferedReader(path);   // 1. if this line throws, there is nothing to close
Throwable primary = null;                                  // 2. remembers the body's exception
try {
    out.write(in.readLine());                              // 3. your body
} catch (Throwable t) {
    primary = t;                                           // 4. remember it...
    throw t;                                               //    ...and rethrow it unchanged
} finally {
    if (in != null) {                                      // 5. a null resource is simply skipped
        if (primary != null) {
            try { in.close(); }                            // 6a. body failed: close, and if close fails too...
            catch (Throwable s) { primary.addSuppressed(s); } //  ...attach it to the body's exception
        } else {
            in.close();                                    // 6b. body succeeded: a close() failure is THE exception
        }
    }
}
```

**Dry run: who wins when things fail?**

| Body | `close()` | Exception the caller sees | `getSuppressed()` |
|---|---|---|---|
| OK | OK | none | (none) |
| OK | throws C | **C** | empty |
| throws B | OK | **B** | empty |
| throws B | throws C | **B** | `[C]` |
| throws B, two resources | both close calls throw C2, C1 | **B** | `[C2, C1]` (closing order) |
| the resource's constructor throws | (never opened) | the constructor's exception | empty, and nothing is closed |

**Rules and gotchas:**
- Resources are closed **after** the try body but **before** any `catch` or `finally` you write on the same statement. So in `catch`, the resource is already closed.
- Since Java 9 you can use an existing variable if it is final or effectively final: `try (in) { ... }`.
- Wrapping streams: `new BufferedReader(new FileReader(f))` as **one** resource closes the inner reader through the outer one. But if the `BufferedReader` constructor failed, the `FileReader` would leak. Declaring each as its own resource is the fully safe form.
- `Lock` isn't `AutoCloseable`. Use `lock.lock(); try { ... } finally { lock.unlock(); }`, with `lock()` **before** the `try`. If `lock()` itself failed inside the try, `unlock()` would throw `IllegalMonitorStateException`.
- `ExecutorService` became `AutoCloseable` in Java 19 (its `close()` waits for tasks). `Stream` is `AutoCloseable` too, which matters for `Files.lines(path)`: always use it inside try-with-resources.

## 6. Throwing, rethrowing, chaining and custom exceptions
> **In one line:** throw the most specific type, keep the original as the **cause** when you translate, and create your own exception class only when callers need to tell it apart.
>
> **Picture:** passing a complaint up the chain at work. The manager writes a new summary for the director ("order 42 failed") but **staples the customer's original letter to it** (the cause), so nobody loses the details.

```java
// A custom checked exception: callers must handle it.
public class InsufficientFundsException extends Exception {          // extend Exception: checked
    private final long shortBy;                                        // extra data callers can use
    public InsufficientFundsException(String msg, long shortBy) {      // message + data constructor
        super(msg);                                                    // the message goes to Throwable
        this.shortBy = shortBy;                                        // keep the amount
    }
    public long getShortBy() { return shortBy; }                       // read-only access
}

// A custom unchecked exception for translating low-level failures.
public class StorageException extends RuntimeException {             // extend RuntimeException: unchecked
    public StorageException(String msg, Throwable cause) {             // ALWAYS offer a cause constructor
        super(msg, cause);                                             // the chain keeps the original stack trace
    }
}
```

**Translation (wrap and rethrow):**
```java
try {  // the guarded block starts
    Files.readString(path);                                            // low level: IOException
} catch (IOException e) {  // handles the checked I/O failure
    throw new StorageException("cannot load " + path, e);             // high level, original kept as the cause
}
```
The stack trace then shows `Caused by: java.nio.file.NoSuchFileException: ...` under your message. If you write `new StorageException("cannot load " + e.getMessage())` without `e`, the original stack trace is **lost** forever. That's one of the most common review comments.

**Checklist for a good custom exception:**
1. A name ending in `Exception` that says **what** went wrong (`OrderNotFoundException`, not `MyException`).
2. Constructors `(String message)` and `(String message, Throwable cause)`.
3. Extra fields for data callers need (an id, an amount), made `final`.
4. Checked only if callers can genuinely recover; otherwise unchecked.
5. (Optional) `private static final long serialVersionUID = 1L;`, because `Throwable` is `Serializable` and javac's `-Xlint:serial` warns without it.

**Rethrowing details:**
- `throw e;` rethrows the **same object**: the stack trace still points to where it was **created**, not to the rethrow line.
- **Precise rethrow (Java 7):** `catch (Exception e) { log(e); throw e; }` may be declared as `throws IOException` if the try can only throw `IOException`, as long as `e` is not reassigned. The compiler tracks the real types.
- `throw null;` compiles, and throws a `NullPointerException`.
- The stack trace is filled in when the exception is **constructed** (`new`), not when it is thrown.

## 7. Using exceptions well (and the costs)
> **In one line:** use exceptions for exceptional situations, catch them only where you can do something useful, and never swallow them silently.
>
> **Picture:** a smoke detector. It should ring for real fires, not every time you make toast; and taking its battery out (an empty `catch`) is worse than having none.

| Do | Don't |
|---|---|
| Validate early: `Objects.requireNonNull(x, "x")`, `if (n < 0) throw new IllegalArgumentException("n < 0: " + n)` | Let a bad value travel far and crash later with a confusing NPE |
| Catch the **narrowest** type you can handle | `catch (Exception e)` everywhere (it also catches NPEs from your own bugs) |
| Log **or** rethrow, once, with context | Log and rethrow at every layer (the same stack trace printed 5 times) |
| Restore the interrupt flag: `catch (InterruptedException e) { Thread.currentThread().interrupt(); ... }` | Swallow `InterruptedException` (shutdown stops working, Day 48) |
| Include the bad value in the message | `throw new RuntimeException("error")` |
| Use return values (`Optional`, `boolean`, `-1`) for **expected** outcomes, such as "not found" | Use exceptions as loop control (`while (true) { try { it.next() } catch ... }`) |
| Catch `Error` only at the top level, to log it and exit | `catch (Throwable t)` deep in business code |

**What an exception costs.** Creating one calls `fillInStackTrace()`, which walks the whole call stack, so it is slow when the stack is deep. Throwing and catching an exception that was created earlier is cheap. The measured numbers are in section 8. Error handling is not "free", but it only matters in hot loops: a failed `Integer.parseInt` per line on a million lines is noticeable, while one exception per HTTP request is not.

**Defensive patterns for frequent failures:**
```java
static OptionalInt tryParse(String s) {                                // no exception for the expected "not a number" case
    if (s == null || s.isEmpty()) return OptionalInt.empty();          // empty input: no number
    int i = (s.charAt(0) == '-' || s.charAt(0) == '+') ? 1 : 0;        // allow a sign
    if (i == s.length()) return OptionalInt.empty();                    // just "-" or "+"
    for (int j = i; j < s.length(); j++)                               // check every character
        if (!Character.isDigit(s.charAt(j))) return OptionalInt.empty(); // a letter: not a number
    try { return OptionalInt.of(Integer.parseInt(s)); }                // digits only: parse (may still overflow)
    catch (NumberFormatException e) { return OptionalInt.empty(); }    // too big for int: rare, so the exception is fine here
}
```
(`Character.isDigit` also accepts non-ASCII digits such as `'٣'`, and `Integer.parseInt` accepts them too, so the two stay consistent.)

## 8. How it works inside: the exception table, stack traces, suppressed exceptions
> **In one line:** a `try` costs nothing while no exception happens. The compiler writes a side table "if instructions X to Y fail with type T, jump to Z", copies `finally` into every exit path, and only **creating** an exception (filling its stack trace) is expensive.
>
> **Picture:** an emergency-exit map on the back of a hotel door. It costs nothing while you sleep. Only when the alarm rings does anyone look at it to find the nearest exit.

**1. The exception table.** Compile this method and run `javap -c Tiny`:
```
static int safeDiv(int a, int b) {
    try { return a / b; }
    catch (ArithmeticException e) { return 0; }
    finally { System.out.print(""); }
}
```
The bytecode (JDK 21) ends with:
```
    Exception table:
       from    to  target type
           0     4    14   Class java/lang/ArithmeticException
           0     4    27   any
          14    17    27   any
          27    29    27   any
```
How to read it:
- Instructions 0–3 are `a / b`. If they throw an `ArithmeticException`, jump to 14 (the catch). Any other throwable jumps to 27.
- The `System.out.print("")` call (the finally body) appears **three times** in the bytecode: at 4 (after a normal try), at 17 (after the catch) and at 29 (the "any" path, which ends with `athrow` to rethrow). **`finally` is copied into every exit path**, which is why it runs on `return` too.
- When an exception is thrown, the JVM searches this table for the current method. If no row matches, it pops the method's frame and searches the caller's table. That is **stack unwinding**.
- While nothing goes wrong, these rows are never read, so a `try` block has **zero cost on the normal path**.

**2. The stack trace.** `Throwable`'s constructor calls `fillInStackTrace()`, which records every frame on the current thread's stack. The cost grows with stack depth. Ways to make an exception cheap:
- Construct it once and reuse it (a "preallocated" exception, used by some parsers and Netty). The stack trace is then meaningless.
- Use the protected constructor `RuntimeException(msg, cause, enableSuppression, writableStackTrace)` with `writableStackTrace = false`.
- Note that the JVM itself, after the same built-in exception (such as an NPE) is thrown many times from the same place, may reuse a preallocated one **without a stack trace** (`-XX:+OmitStackTraceInFastThrow`, on by default). Logs then show `java.lang.NullPointerException` with no lines. Look further back in the log for the first occurrence, or run with `-XX:-OmitStackTraceInFastThrow`.

**3. Run it yourself.** The program below shows suppressed exceptions and their order, the null-resource rule, where the stack trace points, and the cost of creating exceptions at different stack depths.

```java
import java.util.*;                                                     // List, ArrayList

public class ExceptionsInside {  // the whole program: ExceptionsInside
    record Res(String name, List<String> log, boolean failClose) implements AutoCloseable { // a test resource
        Res { log.add("open " + name); }                                // record the opening order
        @Override public void close() {                                 // called automatically
            log.add("close " + name);                                   // record the closing order
            if (failClose) throw new IllegalStateException("close " + name + " failed"); // optionally fail
        }
    }

    static class Cheap extends RuntimeException {                       // an exception without a stack trace
        Cheap() { super("cheap", null, false, false); }                 // no suppression, no stack trace
    }

    static RuntimeException made() { return new RuntimeException("x"); } // created here...
    static void thrower(RuntimeException e) { throw e; }                // ...thrown here

    static long sink;                                                   // stops the JIT from removing work
    static long createAtDepth(int depth, int reps) {                    // time creating exceptions deep in the stack
        if (depth > 0) return createAtDepth(depth - 1, reps);           // recurse to make the stack deeper
        long t = System.nanoTime();                                     // start the clock
        for (int i = 0; i < reps; i++) sink += new RuntimeException().getStackTrace().length; // create + use the trace
        return (System.nanoTime() - t) / reps;                          // nanoseconds per exception
    }

    public static void main(String[] args) {  // the program starts here
        List<String> log = new ArrayList<>();                           // shared event log
        try (Res a = new Res("A", log, true); Res b = new Res("B", log, true)) { // both closes will fail
            log.add("body");                                            // the body runs...
            throw new IllegalArgumentException("body failed");          // ...and fails
        } catch (IllegalArgumentException e) {  // runs only if the try threw this type (or a child)
            log.add("catch sees: " + e.getMessage());                   // the body's exception wins
            for (Throwable s : e.getSuppressed()) log.add("  suppressed: " + s.getMessage()); // closes, in order
        }
        log.forEach(System.out::println);                               // print the events

        try (Res r = null) {                                            // a null resource is allowed
            System.out.println("null resource: body ran, close skipped"); // no NullPointerException
        }

        RuntimeException e = made();                                    // create in made()
        try { thrower(e); } catch (RuntimeException c) {                // throw in thrower()
            System.out.println("trace starts at: " + c.getStackTrace()[0].getMethodName()); // made, not thrower
        }

        System.out.println("parseInt(\"\\u0663\") = " + Integer.parseInt("\u0663")); // Arabic-Indic digit three

        for (int round = 0; round < 3; round++) {                       // warm up the JIT, keep the last round
            long shallow = createAtDepth(0, 20_000);                    // stack depth about 3
            long deep = createAtDepth(1_000, 20_000);                   // stack depth about 1,000
            long t = System.nanoTime();                                 // time the cheap version
            for (int i = 0; i < 20_000; i++) sink += new Cheap().getStackTrace().length; // no trace: length 0
            long cheap = (System.nanoTime() - t) / 20_000;              // nanoseconds per cheap exception
            if (round == 2) System.out.printf("ns per exception: shallow %d, depth 1000 %d, no stack trace %d%n", shallow, deep, cheap); // results
        }
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
open A
open B
body
close B
close A
catch sees: body failed
  suppressed: close B failed
  suppressed: close A failed
null resource: body ran, close skipped
trace starts at: made
parseInt("\u0663") = 3
ns per exception: shallow 683, depth 1000 140331, no stack trace 61
```

What the output shows:
- Resources open A then B, close **B then A**. The body's exception wins, and both close failures are kept as suppressed exceptions, in closing order.
- The catch block runs **after** both resources were closed.
- The stack trace belongs to the place where the exception was **created**.
- A deep stack makes creating an exception much slower, and turning off the stack trace makes it close to free.

## 9. Cost summary
> **In one line:** what each exception feature costs, so you know when it matters.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs.

| Operation | Cost | Notes |
|---|---|---|
| Entering a `try` block, no exception | **O(1), about free** | only an exception-table entry |
| `new Exception()` | O(stack depth) | `fillInStackTrace` walks every frame |
| `throw` + `catch` of an existing exception | O(frames unwound) | table lookup per frame |
| `e.getStackTrace()` | O(depth) the first time | converts the raw trace into `StackTraceElement` objects |
| `e.printStackTrace()` / logging it | O(depth) plus I/O | the slowest part in practice |
| try-with-resources with k resources | O(k) `close()` calls | the same cost as a correct hand-written finally |
| Exception without a stack trace | about the cost of a small object | `writableStackTrace = false` |

## 10. Common mistakes
> **In one line:** the exception bugs people really write, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Empty catch:** `catch (IOException e) {}` hides failures. Fix: handle, rethrow wrapped, or at least log with the stack trace (`log.error("msg", e)`, not `log.error(e.getMessage())`).
2. **Losing the cause:** `throw new ServiceException(e.getMessage())`. Fix: `new ServiceException("context", e)`.
3. **Catching `Exception` or `Throwable` too early:** it hides programming bugs (NPE, ClassCast). Fix: catch specific types; catch broad types only at the top (a request handler or `main`).
4. **`return` or `throw` inside `finally`:** silently discards the real result or exception (section 4).
5. **Closing resources by hand** in `finally` without a null check or nested try. Fix: try-with-resources.
6. **Swallowing `InterruptedException`:** the thread forgets it was asked to stop. Fix: `Thread.currentThread().interrupt()` and return, or rethrow.
7. **Wrong catch order:** a parent before its child doesn't compile; a too-broad catch first hides the specific handling.
8. **Exceptions for normal control flow:** using `NumberFormatException` to test "is this a number?" on every line of a big file. Fix: validate first, or use a tryParse returning `OptionalInt`.
9. **Logging and rethrowing at every layer:** the same error appears many times in the log. Fix: log once, where it is handled.
10. **Throwing generic types:** `throw new RuntimeException("bad")` gives callers nothing to catch selectively. Fix: `IllegalArgumentException`, `IllegalStateException`, `UnsupportedOperationException`, or a named domain exception.
11. **Checked exceptions inside lambdas:** `list.forEach(f -> Files.delete(f))` doesn't compile. Fix: a loop, or wrap in `UncheckedIOException` (Day 45).

## 11. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write error handling.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Null input** | Fail fast with a clear message | `Objects.requireNonNull(name, "name")` |
| **null resource** | try-with-resources skips `close()` for null | `try (Res r = null) {}` is fine |
| **Exception in a constructor** | The object never exists, so it can't be closed; release anything already acquired | open the second file only after the first succeeded |
| **Exception in `close()`** | Is it suppressed (body failed) or the main exception (body succeeded)? | section 5 table |
| **Return in try + finally** | The value is computed before `finally`; a mutable object can still change | section 4 dry run |
| **`System.exit` in try** | `finally` does not run | shutdown hooks run instead |
| **Integer overflow** | `Integer.parseInt("2147483648")` throws `NumberFormatException` | check length or catch |
| **Divide by zero** | `int` throws `ArithmeticException`; `double` gives `Infinity` or `NaN` with no exception | `5 / 0` vs `5.0 / 0` |
| **Interrupts** | Restore the flag in `catch (InterruptedException e)` | Day 48 |
| **Stack overflow** | Deep recursion throws `StackOverflowError`, an Error; catching it is unreliable | go iterative (Day 18) |
| **Multi-catch** | `e` is final; the alternatives can't be related by inheritance | `catch (IOException \| SQLException e)` |
| **Overriding** | An override can't add or broaden checked exceptions | `throws IOException` → `throws FileNotFoundException` is fine |
| **Fast throw** | Repeated built-in exceptions may lose their stack trace in logs | `-XX:-OmitStackTraceInFastThrow` |
| **Serialization** | Custom exceptions are `Serializable`; non-serializable fields break remote calls | make fields serializable or `transient` |

### More corners (checked in the runnable sections below)
- **The compile table in section 3:** all 9 rows were compiled by javac inside a program; every ✅ and ❌ is right (13b, trace 1).
- **`break` and `continue`** also run `finally`: the loop printed `fin` for every pass (13b, trace 2).
- **Returning a mutable object:** `return sb` shows the change made in finally; `return sb.toString()` does not (13b, trace 3).
- **All six rows of the section 5 table,** including "second constructor throws: the first resource is still closed" (13b, trace 4).
- **Reassigning a caught `Exception`** turns precise rethrow off, and assigning to a multi-catch parameter does not compile (13b, trace 7).
- **`parseInt` corners:** `"+5"` and `"-0"` are fine, `" 5"` and `""` throw, and an Arabic-Indic digit is accepted (13b, trace 8).
- **`new RuntimeException(cause)`** copies `cause.toString()` into its own message (13c).

## 12. Interview questions with answers
> **In one line:** the exception questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Checked vs unchecked?** Checked exceptions (subclasses of `Exception` outside `RuntimeException`) must be caught or declared, and the compiler enforces it. Unchecked ones (`RuntimeException`, `Error`) don't. Use checked for recoverable conditions outside the program's control, and unchecked for programming errors.
2. **`final`, `finally`, `finalize`?** `final` makes a variable unassignable, a method non-overridable, or a class non-extendable. `finally` is the block that always runs after try/catch. `finalize()` was a GC callback, deprecated since Java 9 and marked for removal; use try-with-resources or `Cleaner` instead.
3. **Does `finally` always run?** On every normal exit, exception, `return`, `break` or `continue`. Not when the JVM exits (`System.exit`, crash), or when the thread never leaves the try.
4. **What happens if both try and finally return?** The finally's return wins and any exception from the try is discarded. Avoid it.
5. **How does try-with-resources work?** The compiler generates a finally that closes each resource in reverse order. If the body threw, close failures are added as suppressed exceptions; otherwise a close failure is thrown. Resources must implement `AutoCloseable`.
6. **What is a suppressed exception?** A secondary exception attached with `addSuppressed` to the main one, so it isn't lost. Read it with `getSuppressed()`.
7. **`throw` vs `throws`?** `throw` is a statement that raises one exception object. `throws` is part of a method signature that lists checked exceptions it may raise.
8. **Can you catch an `Error`?** Yes, it compiles, but you rarely should. After `OutOfMemoryError` the JVM may be unstable. Catch it only at the top to log and shut down.
9. **Why is `catch (Exception e)` considered bad?** It also catches runtime exceptions from bugs (NPE, ClassCast), so they get handled like expected failures and stay hidden.
10. **How would you design exceptions for a service layer?** A small hierarchy of unchecked domain exceptions (`NotFoundException`, `ConflictException`, `ValidationException`) that carry ids and keep the cause, translated from low-level ones at the boundary, and mapped to HTTP codes in one global handler.
11. **Why are exceptions slow, and are try blocks slow?** Creating one fills the stack trace (O(depth)). Try blocks without an exception cost nothing, thanks to the exception table.
12. **What does `ConcurrentModificationException` mean?** A collection was structurally changed while it was being iterated (even in one thread). Use `iterator.remove()` or `removeIf` (Day 44).

13. **Does `finally` run on `break` and `continue`?** Yes. Any way of leaving the try block runs it; only leaving the JVM (or never leaving the block) skips it (13b, trace 2).
14. **A method does `return sb;` and finally appends to `sb`. What does the caller see?** The appended text, because the saved return value is a reference to the same builder. With `return sb.toString()` the String was made before finally, so the caller sees the old text (13b, trace 3).
15. **The second resource's constructor throws. Is the first one closed?** Yes. Each resource gets its own nested try in the expansion, so A is closed; B never existed, so there is nothing to close (13b, trace 4).
16. **When does precise rethrow stop working?** When you assign a new value to the catch parameter. Then the compiler only knows "Exception", so `throws IOException` is no longer enough (13b, trace 7).
17. **What is the message of `new RuntimeException(ioEx)`?** `ioEx.toString()`, e.g. `java.io.IOException: disk`. Pass your own message, `new RuntimeException("save failed", ioEx)`, to add context (13c).

## 13. Scenario-based questions
> **In one line:** real work situations where error handling decides whether a system is reliable.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **The service runs out of database connections after a few hours, and the logs show occasional `SQLException`s.** Connections were closed in the try block, so an exception skipped `close()` and leaked the connection. Fix: try-with-resources for `Connection`, `PreparedStatement` and `ResultSet`; turn on the pool's leak detection (HikariCP `leakDetectionThreshold`).
2. **Production logs show `java.lang.NullPointerException` with no stack trace lines.** The JIT's fast-throw optimisation reuses a preallocated exception after many throws from the same place. Search earlier logs for the first occurrence (which has the trace), or restart with `-XX:-OmitStackTraceInFastThrow`. Java 14+ also gives helpful NPE messages ("Cannot invoke ... because "x" is null").
3. **A CSV import of 2 million lines is slow, and the profiler shows `fillInStackTrace`.** Every invalid number threw a `NumberFormatException`. Validate with a cheap check first (a tryParse returning `OptionalInt`), and count bad lines instead of throwing.
4. **A file-copy utility reports "close failed" instead of the real "disk full" error.** The close exception masked the write exception in a hand-written finally. With try-with-resources, "disk full" is thrown and "close failed" is attached as suppressed.
5. **A REST API returns HTTP 500 with a stack trace for "user not found".** Throw a `NotFoundException` (unchecked), and map it in a global handler (`@ControllerAdvice` in Spring) to 404 with a clean JSON body. Never return stack traces to clients; it leaks internals.
6. **A worker thread doesn't stop during shutdown.** Its loop caught `InterruptedException` and continued. Restore the flag with `Thread.currentThread().interrupt()` and exit the loop (Day 48).
7. **A teammate asks: "Should our payment client throw a checked `PaymentException`?"** If every caller must decide what to do (retry, show a message, refund), checked makes that visible. If most callers just propagate it to a global handler, unchecked avoids `throws` noise and works with lambdas. Either way: keep the cause, include the payment id, and separate retryable from non-retryable failures (two subclasses, or a field).
8. **Several layers each log the same exception before rethrowing it, so one failure creates 5 log entries and alert noise.** Log once at the boundary that handles it (the controller or the job runner). Lower layers either handle it or wrap and rethrow with context, without logging.

9. **"A cleanup step in finally changes the object we just returned, and callers see half-cleared data."**
   The return saves a reference, not a copy. Return an unmodifiable copy (`List.copyOf`) or a String, or move the cleanup out of finally (13b, trace 3).
10. **"After a failed open of the second file, the first file stays locked."**
    The code opened both files by hand before the try. Put both in one try-with-resources header; if the second fails, the first is still closed (13b, trace 4).
11. **"Logs only say `RuntimeException: java.io.IOException: null`, and we can't tell what failed."**
    Someone wrapped with `new RuntimeException(e)` and the inner exception had no message. Wrap with context: `new StorageException("save order 42 failed", e)` (13b, trace 6, and 13c).
12. **"A config loader rejects ` 8080` read from a file as not a number."**
    `Integer.parseInt` does not trim spaces. Call `strip()` first and report the bad value in the message (13b, trace 8).

## 13b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small programs that check the compile table, the finally rules, the try-with-resources table and the parsing corners against the real JDK.
>
> **Picture:** a test drive: the rules in the note are the manual, and these runs take the car out on the road to prove them.

Eight small runs. Traces 1 and 7 hand code snippets to the real Java compiler from inside the program (`javax.tools.JavaCompiler`, class files kept in memory, nothing written to disk) and print what it says. The others run the flow rules and show the section 10 mistakes on purpose.

```java
import java.io.*;                                              // IOException, FileNotFoundException, streams
import java.net.URI;                                           // names for in-memory source files
import java.util.*;                                            // lists
import javax.tools.*;                                          // the compiler, run inside this program

public class Day42Trace {                                      // eight small runs that check the exception rules
    static String compile(String body) {                       // compile one snippet in memory; return "compiles" or the first error
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); // javac as a library
        DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); // collects error messages
        String src = "import java.io.*;\nclass T {\n" + body + "\n}"; // wrap the snippet in a class
        JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) { // source held in a String
            @Override public CharSequence getCharContent(boolean ignore) { return src; } };  // javac asks for the text here
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(dc, null, null)) { // class files go to memory, not disk
            @Override public JavaFileObject getJavaFileForOutput(Location l, String name, JavaFileObject.Kind k, FileObject sib) {  // javac asks where to write a .class file
                return new SimpleJavaFileObject(URI.create("mem:///" + name + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream(); } }; } };
        boolean ok = jc.getTask(null, fm, dc, List.of("-Xlint:none"), null, List.of(file)).call(); // run javac
        if (ok) return "compiles";                             // no errors
        return "error: " + dc.getDiagnostics().get(0).getMessage(Locale.ROOT).split("\n")[0]; // first error, first line
    }
    record Res(String name, List<String> log, boolean failClose) implements AutoCloseable { // a test resource
        @Override public void close() { log.add("close " + name); if (failClose) throw new IllegalStateException("C" + name); } } // optionally fail on close
    static String twr(boolean bodyFails, boolean closeAFails, boolean closeBFails, boolean two) { // one try-with-resources run
        List<String> log = new ArrayList<>();                  // closing order
        try { if (two) { try (Res a = new Res("A", log, closeAFails); Res b = new Res("B", log, closeBFails)) { if (bodyFails) throw new IllegalArgumentException("B0"); } } // two resources
              else { try (Res a = new Res("A", log, closeAFails)) { if (bodyFails) throw new IllegalArgumentException("B0"); } } // one resource
              return "no exception; " + log; }                 // nothing escaped
        catch (RuntimeException e) { List<String> sup = new ArrayList<>(); for (Throwable s : e.getSuppressed()) sup.add(s.getMessage()); return "caller sees " + e.getMessage() + ", suppressed " + sup + "; " + log; } // what escaped
    }
    static StringBuilder sbReturn() { StringBuilder sb = new StringBuilder("try"); try { return sb; } finally { sb.append("+finally"); } } // returns the builder object itself
    static String strReturn() { StringBuilder sb = new StringBuilder("try"); try { return sb.toString(); } finally { sb.append("+finally"); } } // returns a String made before finally

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: the section 3 compile table, checked by javac"); // header
        String[][] rows = {                                    // label, snippet
            {"throw checked, no throws", "void f() { throw new IOException(); }"},  // row 1: expect an error
            {"throw checked, declared", "void f() throws IOException { throw new IOException(); }"},  // row 2: expect it to compile
            {"throw unchecked", "void f() { throw new IllegalStateException(); }"},  // row 3: expect it to compile
            {"catch IOException, body can't throw", "void f() { try { int x = 1; } catch (IOException e) { } }"},  // row 4: expect an error
            {"catch Exception, body can't throw", "void f() { try { int x = 1; } catch (Exception e) { } }"},  // row 5: expect it to compile
            {"Exception before IOException", "void f() throws IOException { try { if (true) throw new IOException(); } catch (Exception e) {} catch (IOException e) {} }"},  // row 6: expect an error
            {"IOException | Exception", "void f() { try { throw new IOException(); } catch (IOException | Exception e) {} }"},  // row 7: expect an error
            {"override broadens throws", "static class A { void f() throws IOException {} } static class B extends A { @Override void f() throws Exception {} }"},  // row 8: expect an error
            {"override adds unchecked", "static class A { void f() {} } static class B extends A { @Override void f() throws RuntimeException {} }"}};  // row 9: expect it to compile
        for (String[] r : rows) System.out.println("  " + r[0] + ": " + compile(r[1])); // one line each

        System.out.println("Trace 2: finally on break and continue"); // header
        StringBuilder flow = new StringBuilder(); for (int i = 0; i < 4; i++) { try { if (i == 1) continue; if (i == 3) break; flow.append("body").append(i).append(' '); } finally { flow.append("fin").append(i).append(' '); } } // every exit runs finally
        System.out.println("  " + flow.toString().trim());     // the order

        System.out.println("Trace 3: what a return saves before finally runs"); // header
        System.out.println("  return the builder: " + sbReturn() + "; return builder.toString(): " + strReturn()); // object vs copy

        System.out.println("Trace 4: the section 5 table, row by row"); // header
        System.out.println("  body OK, close OK: " + twr(false, false, false, false)); // row 1
        System.out.println("  body OK, close throws: " + twr(false, true, false, false)); // row 2
        System.out.println("  body throws, close OK: " + twr(true, false, false, false)); // row 3
        System.out.println("  body throws, close throws: " + twr(true, true, false, false)); // row 4
        System.out.println("  body throws, two closes throw: " + twr(true, true, true, true)); // row 5
        List<String> log = new ArrayList<>(); try (Res a = new Res("A", log, false); Res b = makeOrFail()) { log.add("body"); } catch (IllegalStateException e) { System.out.println("  second constructor throws: caller sees " + e.getMessage() + "; " + log + " (A is still closed, B never existed)"); } // row 6

        System.out.println("Trace 5: the first matching catch wins");  // header
        for (int k = 0; k < 3; k++) { String got; try { if (k == 0) throw new FileNotFoundException("f"); if (k == 1) throw new EOFException("e"); throw new IOException("i"); } catch (FileNotFoundException e) { got = "FileNotFound block"; } catch (IOException e) { got = "IOException block (" + e.getClass().getSimpleName() + ")"; } System.out.println("  throw " + new String[]{"FileNotFoundException", "EOFException", "IOException"}[k] + " -> " + got); } // specific first

        System.out.println("Trace 6: keeping or losing the cause");  // header
        Exception low = new IOException("disk full"); RuntimeException kept = new RuntimeException("save failed", low), lost = new RuntimeException("save failed: " + low.getMessage()); // two ways to wrap
        StringBuilder chain = new StringBuilder(); for (Throwable t = kept; t != null; t = t.getCause()) chain.append(t.getClass().getSimpleName()).append('(').append(t.getMessage()).append(") "); // walk the chain
        System.out.println("  kept: " + chain.toString().trim() + "; lost: cause = " + lost.getCause()); // the original is gone

        System.out.println("Trace 7: precise rethrow and multi-catch rules, checked by javac"); // header
        System.out.println("  catch Exception, rethrow, declared throws IOException: " + compile("void g() throws IOException {} void f() throws IOException { try { g(); } catch (Exception e) { throw e; } }")); // precise rethrow
        System.out.println("  same, but e reassigned first: " + compile("void g() throws IOException {} void f() throws IOException { try { g(); } catch (Exception e) { e = new Exception(); throw e; } }")); // breaks it
        System.out.println("  assign to a multi-catch parameter: " + compile("void f() { try { throw new IOException(); } catch (IOException | RuntimeException e) { e = null; } }")); // e is final
        try { throw null; } catch (NullPointerException e) { System.out.println("  throw null -> " + e.getClass().getSimpleName()); } // compiles, throws NPE

        System.out.println("Trace 8: parsing and dividing: which ones throw?"); // header
        for (String s : new String[]{"+5", "-0", " 5", "", "2147483647", "2147483648", "\u0663"}) { String r; try { r = String.valueOf(Integer.parseInt(s)); } catch (NumberFormatException e) { r = "NumberFormatException"; } System.out.println("  parseInt(\"" + s + "\") -> " + r); } // edge inputs
        try { System.out.println(5 / zero()); } catch (ArithmeticException e) { System.out.println("  5 / 0 -> ArithmeticException: " + e.getMessage()); } System.out.println("  5.0 / 0 -> " + (5.0 / zero()) + ", 0.0 / 0 -> " + (0.0 / zero())); // int vs double
    }
    static Res makeOrFail() { throw new IllegalStateException("ctor B failed"); } // a resource whose creation fails
    static int zero() { return 0; }                            // hides the constant so javac does not warn
}
```
```text
Trace 1: the section 3 compile table, checked by javac
  throw checked, no throws: error: unreported exception java.io.IOException; must be caught or declared to be thrown
  throw checked, declared: compiles
  throw unchecked: compiles
  catch IOException, body can't throw: error: exception java.io.IOException is never thrown in body of corresponding try statement
  catch Exception, body can't throw: compiles
  Exception before IOException: error: exception java.io.IOException has already been caught
  IOException | Exception: error: Alternatives in a multi-catch statement cannot be related by subclassing
  override broadens throws: error: f() in T.B cannot override f() in T.A
  override adds unchecked: compiles
Trace 2: finally on break and continue
  body0 fin0 fin1 body2 fin2 fin3
Trace 3: what a return saves before finally runs
  return the builder: try+finally; return builder.toString(): try
Trace 4: the section 5 table, row by row
  body OK, close OK: no exception; [close A]
  body OK, close throws: caller sees CA, suppressed []; [close A]
  body throws, close OK: caller sees B0, suppressed []; [close A]
  body throws, close throws: caller sees B0, suppressed [CA]; [close A]
  body throws, two closes throw: caller sees B0, suppressed [CB, CA]; [close B, close A]
  second constructor throws: caller sees ctor B failed; [close A] (A is still closed, B never existed)
Trace 5: the first matching catch wins
  throw FileNotFoundException -> FileNotFound block
  throw EOFException -> IOException block (EOFException)
  throw IOException -> IOException block (IOException)
Trace 6: keeping or losing the cause
  kept: RuntimeException(save failed) IOException(disk full); lost: cause = null
Trace 7: precise rethrow and multi-catch rules, checked by javac
  catch Exception, rethrow, declared throws IOException: compiles
  same, but e reassigned first: error: unreported exception java.lang.Exception; must be caught or declared to be thrown
  assign to a multi-catch parameter: error: multi-catch parameter e may not be assigned
  throw null -> NullPointerException
Trace 8: parsing and dividing: which ones throw?
  parseInt("+5") -> 5
  parseInt("-0") -> 0
  parseInt(" 5") -> NumberFormatException
  parseInt("") -> NumberFormatException
  parseInt("2147483647") -> 2147483647
  parseInt("2147483648") -> NumberFormatException
  parseInt("٣") -> 3
  5 / 0 -> ArithmeticException: / by zero
  5.0 / 0 -> Infinity, 0.0 / 0 -> NaN
```
**What to notice:**
- Trace 1: javac agrees with all 9 rows of the section 3 table. The "parent before child" error is worded "has already been caught".
- Trace 2: pass 1 `continue`s and pass 3 `break`s, but `fin1` and `fin3` still print.
- Trace 3: a return keeps a **reference**. The builder shows `+finally`; the String made before finally does not.
- Trace 4: close order is always reverse (B, then A). A close failure is the main exception only when the body succeeded; otherwise it becomes suppressed.
- Trace 5: `EOFException` has no block of its own, so the `IOException` block (its parent) takes it.
- Trace 6: wrapping with `(message, cause)` keeps the whole chain; copying only the message leaves `getCause()` as null.
- Trace 7: `e = new Exception()` makes the precise rethrow fail with "unreported exception java.lang.Exception".
- Trace 8: `parseInt` accepts a sign and any Unicode decimal digit, but not spaces, an empty string, or a value past 2147483647. `int` divide by zero throws; `double` gives Infinity or NaN.

## 13c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** six more built-ins, each written in simple code and compared with the JDK on 500 random cases.
>
> **Picture:** taking a toy apart and building your own copy: if yours behaves the same every time, you understand how it works.

Section 8 looked inside the exception table, stack traces and suppressed exceptions. Here are the other built-ins the note and its practice set use, each rebuilt in simple code and compared with the JDK on 500 random cases, including empty strings and the `int` limits.

```java
import java.util.*;                                            // Random, Objects, lists

public class Day42Builtins {                                   // other built-ins Day 42 relies on, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(4242);                      // fixed seed
    static int myParseInt(String s) {                          // what Integer.parseInt does, in simple code
        if (s == null || s.isEmpty()) throw new NumberFormatException("empty"); // nothing to read
        int i = 0, n = s.length(); boolean neg = false;        // position and sign
        char c0 = s.charAt(0); if (c0 == '-' || c0 == '+') { neg = c0 == '-'; i = 1; if (n == 1) throw new NumberFormatException("sign only"); } // optional sign
        long limit = neg ? 2147483648L : 2147483647L, v = 0;   // the biggest allowed size
        for (; i < n; i++) { int d = Character.digit(s.charAt(i), 10); if (d < 0) throw new NumberFormatException("bad char"); v = v * 10 + d; if (v > limit) throw new NumberFormatException("too big"); } // digit by digit
        return (int) (neg ? -v : v);                           // apply the sign
    }
    static String parseResult(String s, boolean mine) { try { return String.valueOf(mine ? myParseInt(s) : Integer.parseInt(s)); } catch (NumberFormatException e) { return "NFE"; } } // value or "NFE"
    static String randomNumberText() {                         // signs, digits, spaces and boundary values
        if (rnd.nextInt(4) == 0) { long b = rnd.nextBoolean() ? 2147483647L : -2147483648L; return String.valueOf(b + rnd.nextInt(5) - 2); } // near the int limits
        String alpha = "0123456789+- x"; StringBuilder sb = new StringBuilder(); int len = rnd.nextInt(12); // random junk-or-number
        for (int k = 0; k < len; k++) sb.append(rnd.nextInt(10) < 7 ? (char) ('0' + rnd.nextInt(10)) : alpha.charAt(rnd.nextInt(alpha.length()))); // mostly digits
        return sb.toString();                                  // the text
    }
    static final class Res implements AutoCloseable {          // a resource that may fail on close
        final int id; final boolean fail; final List<String> log; Res(int id, boolean fail, List<String> log) { this.id = id; this.fail = fail; this.log = log; } // its settings
        @Override public void close() { log.add("c" + id); if (fail) throw new IllegalStateException("close" + id); } } // log, then maybe throw
    static String describe(Throwable t, List<String> log) { if (t == null) return "ok " + log; StringBuilder sb = new StringBuilder(t.getMessage()); for (Throwable s : t.getSuppressed()) sb.append(" +").append(s.getMessage()); return sb + " " + log; } // main, suppressed, close order
    static String realTwr(boolean[] fails, boolean bodyFails) { // the real try-with-resources, with 1 to 3 resources
        List<String> log = new ArrayList<>(); int k = fails.length; // close order
        try { if (k == 1) { try (Res a = new Res(0, fails[0], log)) { if (bodyFails) throw new RuntimeException("body"); } } // one
              else if (k == 2) { try (Res a = new Res(0, fails[0], log); Res b = new Res(1, fails[1], log)) { if (bodyFails) throw new RuntimeException("body"); } } // two
              else { try (Res a = new Res(0, fails[0], log); Res b = new Res(1, fails[1], log); Res c = new Res(2, fails[2], log)) { if (bodyFails) throw new RuntimeException("body"); } } // three
        } catch (RuntimeException e) { return describe(e, log); } return describe(null, log); // what escaped
    }
    static String myTwr(boolean[] fails, boolean bodyFails) {  // the same, written the way the compiler expands it
        List<String> log = new ArrayList<>(); Throwable primary = bodyFails ? new RuntimeException("body") : null; // the body's exception, if any
        for (int id = fails.length - 1; id >= 0; id--) {       // close in reverse order
            try { new Res(id, fails[id], log).close(); }       // close this one
            catch (Throwable t) { if (primary == null) primary = t; else primary.addSuppressed(t); } } // first failure wins, later ones are attached
        return describe(primary, log);                         // same report format
    }
    static String myToString(Throwable t) { String m = t.getLocalizedMessage(); return m == null ? t.getClass().getName() : t.getClass().getName() + ": " + m; } // Throwable.toString
    static String checkIndexResult(int i, int n, boolean mine) { // Objects.checkIndex or my copy
        try { if (mine) { if (i < 0 || i >= n) throw new IndexOutOfBoundsException("Index " + i + " out of bounds for length " + n); return "ok " + i; } return "ok " + Objects.checkIndex(i, n); } // check
        catch (IndexOutOfBoundsException e) { return e.getMessage(); } } // the message
    static String addResult(int a, int b, boolean mine) { try { if (mine) { long r = (long) a + b; if (r != (int) r) throw new ArithmeticException("integer overflow"); return "" + (int) r; } return "" + Math.addExact(a, b); } catch (ArithmeticException e) { return e.getMessage(); } } // addExact or my copy
    static String nonNullResult(Object o, String msg, boolean mine) { try { if (mine) { if (o == null) throw new NullPointerException(msg); return "ok"; } Objects.requireNonNull(o, msg); return "ok"; } catch (NullPointerException e) { return "NPE " + e.getMessage(); } } // requireNonNull or my copy
    static int pickInt() { switch (rnd.nextInt(3)) { case 0: return rnd.nextInt(41) - 20; case 1: return rnd.nextInt(); default: return rnd.nextBoolean() ? Integer.MAX_VALUE - rnd.nextInt(3) : Integer.MIN_VALUE + rnd.nextInt(3); } } // small, random, extreme

    public static void main(String[] args) {                   // 500 random cases per built-in
        int pi = 0, tw = 0, ts = 0, ci = 0, ae = 0, rn = 0, T = 500, nfe = 0, sup = 0; // agreements and a few counts
        for (int t = 0; t < T; t++) {                          // one round
            String s = randomNumberText(); String a1 = parseResult(s, false); if (a1.equals(parseResult(s, true))) pi++; if (a1.equals("NFE")) nfe++; // parseInt
            int k = 1 + rnd.nextInt(3); boolean[] f = new boolean[k]; for (int j = 0; j < k; j++) f[j] = rnd.nextBoolean(); boolean body = rnd.nextBoolean(); String real = realTwr(f, body); if (real.equals(myTwr(f, body))) tw++; if (real.contains("+")) sup++; // try-with-resources
            Throwable x = switch (rnd.nextInt(4)) { case 0 -> new IllegalStateException(rnd.nextBoolean() ? null : "m" + t); case 1 -> new java.io.IOException("io" + t); case 2 -> new RuntimeException(new java.io.IOException(rnd.nextBoolean() ? null : "inner")); default -> new Exception((String) null, new Error("e")); }; if (x.toString().equals(myToString(x))) ts++; // toString, including the (cause) constructor
            int i = pickInt(), n = Math.abs(rnd.nextInt(40)); if (checkIndexResult(i, n, false).equals(checkIndexResult(i, n, true))) ci++; // checkIndex
            int p = pickInt(), q = pickInt(); if (addResult(p, q, false).equals(addResult(p, q, true))) ae++; // addExact
            Object o = rnd.nextBoolean() ? null : "x"; String msg = "arg" + rnd.nextInt(5); if (nonNullResult(o, msg, false).equals(nonNullResult(o, msg, true))) rn++; // requireNonNull
        }
        System.out.println("Integer.parseInt: " + pi + "/" + T + " (" + nfe + " were NumberFormatException)"); // results
        System.out.println("try-with-resources vs hand expansion: " + tw + "/" + T + " (" + sup + " had suppressed)"); // results
        System.out.println("Throwable.toString: " + ts + "/" + T); // results
        System.out.println("Objects.checkIndex: " + ci + "/" + T); // results
        System.out.println("Math.addExact: " + ae + "/" + T); // results
        System.out.println("Objects.requireNonNull: " + rn + "/" + T); // results
        System.out.println("new RuntimeException(new IOException(\"disk\")).getMessage() = " + new RuntimeException(new java.io.IOException("disk")).getMessage()); // the message comes from the cause
    }
}
```
```text
Integer.parseInt: 500/500 (238 were NumberFormatException)
try-with-resources vs hand expansion: 500/500 (227 had suppressed)
Throwable.toString: 500/500
Objects.checkIndex: 500/500
Math.addExact: 500/500
Objects.requireNonNull: 500/500
new RuntimeException(new IOException("disk")).getMessage() = java.io.IOException: disk
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Integer.parseInt(s)` | optional sign, then `Character.digit` per char; throws `NumberFormatException` on an empty string, a bad char, or overflow | O(length) | O(1) |
| try-with-resources | closes in reverse order; the first failure is the main one, later ones go in with `addSuppressed` | O(k) closes | O(k) suppressed list |
| `Throwable.toString()` | class name, plus `": " + message` when the message is not null | O(message length) | O(message length) |
| `Objects.checkIndex(i, n)` | throws `IndexOutOfBoundsException("Index i out of bounds for length n")` unless 0 ≤ i < n | O(1) | O(1) |
| `Math.addExact(a, b)` | adds, and throws `ArithmeticException("integer overflow")` if the true sum does not fit | O(1) | O(1) |
| `Objects.requireNonNull(o, msg)` | throws `NullPointerException(msg)` if `o` is null, else returns `o` | O(1) | O(1) |

**Worth remembering:** `new RuntimeException(cause)` sets its message to `cause.toString()`. That is why logs can read `RuntimeException: java.io.IOException: disk`.

## 14. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** problems to solve on your own so that error handling becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Write `int safeParse(String s, int fallback)` without letting any exception escape, then a version that never creates an exception for invalid input.
2. Write a resource class whose `close()` throws, and print the main and suppressed exceptions for all four rows of the section 5 table.
3. Implement String to Integer (atoi) (LeetCode 8) with overflow clamping and no exceptions.
4. Design an exception hierarchy for a bank: `InsufficientFundsException`, `AccountNotFoundException`, `AccountFrozenException`. Decide checked or unchecked and justify it.
5. Translate an `IOException` into your own `StorageException`, then print the full chain with `getCause()` in a loop.
6. The [Day 42 practice set](day-42-practice-problems.md): 10 stdin problems that simulate exception flow, verified against brute-force checkers.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Tree:** `Throwable` → `Error` (unchecked) and `Exception` → `RuntimeException` (unchecked); every other `Exception` is **checked** (catch or declare).
- **Flow:** first matching catch wins (specific first); `finally` runs on every exit except JVM exit; a return value is computed before finally.
- **Traps:** no `return`/`throw` in finally; never swallow; keep the cause; restore the interrupt flag.
- **try-with-resources:** closes in reverse order, before your catch/finally; null resources are skipped; close failures become **suppressed** when the body failed.
- **Custom exception:** a clear name, `(msg)` and `(msg, cause)` constructors, final data fields, unchecked unless callers can recover.
- **Inside:** the exception table means a try costs nothing; creating an exception costs O(stack depth); `finally` is copied to every exit.

---

**Next:** [Day 42 practice problems](day-42-practice-problems.md), then [Day 43: generics](day-43-generics.md).
