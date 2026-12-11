# Backend Day 53: Exceptions and Error Handling in Production Java (finally blocks that swallow exceptions, try-with-resources close order and suppressed exceptions, causes that keep the root, the interrupt flag that catching clears, a class broken for the life of the JVM, helpful NullPointerException messages, the cost of a throw measured with and without a stack trace, the JVM dropping stack traces from hot NPEs, and mapping exceptions to HTTP status codes at the boundary)

**Goal:**
- Write error handling that keeps the information you need at 3 a.m. (the root cause and its stack trace), gives clients a correct and safe answer, and never hides a failure.
- Know what interviewers probe: checked against unchecked, `finally` pitfalls, try-with-resources and suppressed exceptions, wrapping with causes, `InterruptedException`, `Error` against `Exception`, the cost of exceptions, and where to translate them.
- Ready for: "Checked or unchecked exceptions?", "What happens if `close()` throws?", "Why is my log missing the real error?", "Is it OK to catch `Exception`?", "What do you do with InterruptedException?", "Are exceptions slow?", "How do you map errors to HTTP responses?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. No Spring or web server was run; the HTTP mapping is plain Java.
- `ExceptionBehaviour` and `ErrorMapping` print the same output every run; each gave the same md5 on 3 runs.
- `ExceptionCost` is timed; its ranges come from 7 runs (6 before the build plus the one pasted). It is a hand-written loop, not JMH, so treat the numbers as sizes ("hundreds of nanoseconds"), not as exact costs.
- What I say about JVM internals beyond the outputs (how the JIT handles throws, the `OmitStackTraceInFastThrow` flag) is as I know it, not verified further here.
- **A fix I made along the way:** my first `ExceptionCost` didn't compile. I had called `new RuntimeException(msg, null, false, false)` to switch the stack trace off, but that constructor is `protected`; only a subclass can use it. The program now has a small `NoTrace` subclass.
- **Three things a run showed me:**
  - **A `return` in `finally` makes an exception disappear.** `try { throw … } finally { return -1; }` returned −1 and the exception was gone, with no trace anywhere. A `throw` in `finally` did the same to the original exception (0 suppressed).
  - **Creating the stack trace is most of the cost of a shallow throw.** One level deep, a new exception added 355–425 ns per failure; the same throw without a stack trace added 3–7 ns, and a shared instance 0–7 ns. Deeper calls make every throw costlier, because the stack must be unwound frame by frame: at 100 levels, 1,991–3,509 ns even without a trace.
  - **The JVM stopped giving stack traces for a hot `NullPointerException`.** Of 100,000 NPEs thrown in one loop, 50,337 had no stack trace and no message, the first of them at number 22,017. As I know it, this is the JVM's `OmitStackTraceInFastThrow` optimisation, on by default; `-XX:-OmitStackTraceInFastThrow` turns it off.
- Builds on backend [Day 13](day-13-validation-and-errors.md) (validation and Spring error responses), [Day 29](day-29-resilience-patterns.md) (retries and which errors are retryable), [Day 52](day-52-completablefuture-async-composition.md) (`CompletionException`), [Day 34](day-34-java-memory-model-concurrency.md) (interruption), [Day 33](day-33-jvm-memory-garbage-collection.md) (the JIT and `Error`s like `OutOfMemoryError`).

---

## 1. Simple explanation
> **In one line:** an exception is a message that something went wrong, carried up the call stack until someone who can act on it catches it.
>
> **Picture:** a fire alarm in an office building. A smoke detector (the `throw`) on the 3rd floor rings; the alarm goes up to whoever is responsible (the `catch`). Disconnecting the alarm (an empty catch) stops the noise, not the fire. Writing "smoke detected" on a new form without the original note (wrapping without a cause) loses which room it was.

| You want | Do | Avoid |
|---|---|---|
| clean up a resource | try-with-resources | `close()` in `finally` by hand |
| add context | `throw new X("what failed", e)` | `throw new X("what failed")` (cause lost) |
| a caller can recover | a specific exception type (checked if they must handle it) | `throws Exception` |
| a programming bug | let it fail fast (unchecked) | catching and continuing |
| an interrupted wait | restore the flag: `Thread.currentThread().interrupt()` | an empty `catch (InterruptedException e)` |
| answer an HTTP client | map at one boundary, log the root once | stack traces in the response |

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the labels on the alarm panel.

| Term | Meaning |
|---|---|
| `Throwable` | the root of everything that can be thrown: `Exception` and `Error` |
| Checked exception | a subclass of `Exception` but not of `RuntimeException`; the compiler forces you to catch or declare it (`IOException`) |
| Unchecked exception | `RuntimeException` and its subclasses (`IllegalArgumentException`, `NullPointerException`); not checked by the compiler |
| `Error` | serious JVM problems (`OutOfMemoryError`, `StackOverflowError`, `NoClassDefFoundError`); usually not caught |
| Cause | the exception that led to this one: `new X(msg, cause)`, read with `getCause()` |
| Suppressed exception | an extra exception attached to the main one with `addSuppressed`, typically from `close()` |
| Stack trace | the list of method frames, recorded when the exception object is **created** |
| try-with-resources | `try (R r = …) { }`: closes each resource automatically, in reverse order |
| Interrupt flag | a per-thread boolean that asks a thread to stop waiting; blocking methods throw `InterruptedException` and clear it |
| Exception translation | catching a low-level exception and throwing one that makes sense at your layer, with the original as the cause |

## 3. What Java really does
> **In one line:** `finally` can override what `try` did, close errors attach to the main one, causes must be passed by hand, and catching `InterruptedException` clears the flag.
>
> **Picture:** the rules printed on the back of the alarm panel, with what happens when you break each one.

```java
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class ExceptionBehaviour {                                               // what Java really does with exceptions, one rule per line
    static class Res implements AutoCloseable {
        final String name; final boolean failClose; static final List<String> log = new ArrayList<>();
        Res(String name, boolean failClose) { this.name = name; this.failClose = failClose; log.add("open " + name); }
        public void close() { log.add("close " + name); if (failClose) throw new IllegalStateException("close " + name + " failed"); }
    }
    @SuppressWarnings("finally") static int returnInFinally() { try { return 1; } finally { return 2; } }
    @SuppressWarnings("finally") static int swallowInFinally() { try { throw new IllegalStateException("real problem"); } finally { return -1; } }
    static int finallyDoesNotChangeReturned() { int x = 1; try { return x; } finally { x = 99; } }
    static void maskedByFinally() { try { throw new IllegalStateException("real problem"); } finally { throw new IllegalArgumentException("cleanup failed"); } }
    static class Broken { static final int VALUE = Integer.parseInt("not a number"); }
    static class Holder { String name; }
    static Exception make() { return new Exception("made here"); }
    static int depth = 0; static void recurse() { depth++; recurse(); }

    public static void main(String[] a) throws Exception {
        System.out.println("1) finally and return:");
        System.out.println("   try { return 1 } finally { return 2 }          -> " + returnInFinally());
        System.out.println("   try { throw } finally { return -1 }            -> " + swallowInFinally() + " (the exception is gone)");
        System.out.println("   try { return x } finally { x = 99 }            -> " + finallyDoesNotChangeReturned() + " (the value was already taken)");
        try { maskedByFinally(); } catch (Exception e) { System.out.println("   throw in try, throw in finally                 -> caller sees " + e.getClass().getSimpleName() + ": " + e.getMessage() + "; suppressed " + e.getSuppressed().length); }

        System.out.println("2) try-with-resources:");
        Res.log.clear();
        try (Res r1 = new Res("A", false); Res r2 = new Res("B", false)) { Res.log.add("body"); }
        System.out.println("   order: " + Res.log);
        Res.log.clear();
        try (Res r1 = new Res("A", true); Res r2 = new Res("B", true)) { throw new IOException("body failed"); }
        catch (IOException e) { StringJoiner j = new StringJoiner(", "); for (Throwable s : e.getSuppressed()) j.add(s.getMessage());
            System.out.println("   body and both closes fail: caught \"" + e.getMessage() + "\", suppressed [" + j + "], order " + Res.log); }
        Res.log.clear();
        try (Res r1 = new Res("A", true)) { Res.log.add("body ok"); }
        catch (IllegalStateException e) { System.out.println("   body ok, close fails: caught \"" + e.getMessage() + "\" (a successful body can still throw)"); }
        Res.log.clear();
        try (Res r1 = new Res("A", false); Res r2 = null) { Res.log.add("body with a null resource"); }
        System.out.println("   a null resource is skipped: " + Res.log);

        System.out.println("3) catching and wrapping:");
        try { try { Integer.parseInt("12x"); } catch (NumberFormatException e) { throw new IllegalArgumentException("bad order quantity", e); } }
        catch (IllegalArgumentException e) { Throwable root = e; int levels = 0; while (root.getCause() != null) { root = root.getCause(); levels++; }
            System.out.println("   wrapped with cause: top \"" + e.getMessage() + "\", root " + root.getClass().getSimpleName() + " \"" + root.getMessage() + "\" (" + levels + " level down)"); }
        try { try { Integer.parseInt("12x"); } catch (NumberFormatException e) { throw new IllegalArgumentException("bad order quantity"); } }
        catch (IllegalArgumentException e) { System.out.println("   wrapped without cause: getCause() = " + e.getCause() + " (the original stack trace is lost)"); }
        try { List<Integer> l = List.of(1); l.add(2); }
        catch (UnsupportedOperationException | ClassCastException e) { System.out.println("   multi-catch: " + e.getClass().getSimpleName() + " from List.of(...).add, message " + e.getMessage()); }
        Future<?> f = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }).submit(() -> { throw new IllegalStateException("inside the task"); });
        try { f.get(); } catch (ExecutionException e) { System.out.println("   Future.get wraps: " + e.getClass().getSimpleName() + " -> cause " + e.getCause().getClass().getSimpleName() + " \"" + e.getCause().getMessage() + "\""); }

        System.out.println("4) interruption:");
        Thread.currentThread().interrupt();
        try { Thread.sleep(1_000); } catch (InterruptedException e) { System.out.println("   after catching InterruptedException the flag is " + Thread.currentThread().isInterrupted() + " (cleared)"); Thread.currentThread().interrupt(); }
        System.out.println("   after re-interrupting it is " + Thread.interrupted() + " (and Thread.interrupted() clears it again: " + Thread.currentThread().isInterrupted() + ")");

        System.out.println("5) errors from the JVM:");
        try { System.out.println(Broken.VALUE); } catch (ExceptionInInitializerError e) { System.out.println("   first use of a class whose static init throws: " + e.getClass().getSimpleName() + ", cause " + e.getCause().getClass().getSimpleName()); }
        try { System.out.println(Broken.VALUE); } catch (NoClassDefFoundError e) { System.out.println("   second use: " + e.getClass().getSimpleName() + " (the class stays broken for the life of the JVM)"); }
        Holder h = new Holder();
        try { h.name.length(); } catch (NullPointerException e) { System.out.println("   helpful NPE message: " + e.getMessage()); }
        try { recurse(); } catch (StackOverflowError e) { System.out.println("   StackOverflowError caught after more than 1,000 frames: " + (depth > 1_000) + " (the depth varies with -Xss and the JIT)"); }
        Exception made = make(); try { throw made; } catch (Exception e) { System.out.println("   a stack trace starts at: " + e.getStackTrace()[0].getMethodName() + "() (where it was created, not main(), where it was thrown and caught)"); }
    }
}
```

Real output (JDK 21):

```text
1) finally and return:
   try { return 1 } finally { return 2 }          -> 2
   try { throw } finally { return -1 }            -> -1 (the exception is gone)
   try { return x } finally { x = 99 }            -> 1 (the value was already taken)
   throw in try, throw in finally                 -> caller sees IllegalArgumentException: cleanup failed; suppressed 0
2) try-with-resources:
   order: [open A, open B, body, close B, close A]
   body and both closes fail: caught "body failed", suppressed [close B failed, close A failed], order [open A, open B, close B, close A]
   body ok, close fails: caught "close A failed" (a successful body can still throw)
   a null resource is skipped: [open A, body with a null resource, close A]
3) catching and wrapping:
   wrapped with cause: top "bad order quantity", root NumberFormatException "For input string: "12x"" (1 level down)
   wrapped without cause: getCause() = null (the original stack trace is lost)
   multi-catch: UnsupportedOperationException from List.of(...).add, message null
   Future.get wraps: ExecutionException -> cause IllegalStateException "inside the task"
4) interruption:
   after catching InterruptedException the flag is false (cleared)
   after re-interrupting it is true (and Thread.interrupted() clears it again: false)
5) errors from the JVM:
   first use of a class whose static init throws: ExceptionInInitializerError, cause NumberFormatException
   second use: NoClassDefFoundError (the class stays broken for the life of the JVM)
   helpful NPE message: Cannot invoke "String.length()" because "<local2>.name" is null
   StackOverflowError caught after more than 1,000 frames: true (the depth varies with -Xss and the JIT)
   a stack trace starts at: make() (where it was created, not main(), where it was thrown and caught)
```

- **`finally` wins:** a `return` in `finally` replaces the `try`'s return value and silently drops an exception in flight. A `throw` in `finally` replaces the original exception, and nothing records the first one (suppressed 0). Never `return` or `throw` from `finally`; the compiler warns about it with `-Xlint:finally`.
- **`finally` can't change a returned value:** the value of `x` was taken when `return x` ran, so setting `x = 99` afterwards had no effect (for an object, changing its fields would show, because the reference is returned).
- **try-with-resources closes in reverse order** (B, then A) and records close failures as suppressed on the body's exception: "body failed" with [close B failed, close A failed]. That is exactly what hand-written `finally { close(); }` gets wrong: there the close error replaces the body's error.
- **A successful body can still throw:** when only `close()` fails, that close error is what you get. For writers, this matters: a buffered file or a socket can report a failed write only at `close()`.
- **A `null` resource is skipped**, not an NPE.
- **Wrap with the cause:** the wrapped exception kept the `NumberFormatException` one level down. Without the cause, `getCause()` is `null` and the original stack trace is gone for good.
- **`List.of(…).add` throws `UnsupportedOperationException` with no message** (null): a reminder to log the class, not just the message.
- **`Future.get` wraps the task's exception in `ExecutionException`** (and `join` in `CompletionException`, Day 52): unwrap before deciding what it means.
- **Catching `InterruptedException` clears the flag:** it was `false` inside the catch. If you can't rethrow, restore it with `Thread.currentThread().interrupt()`, or the code that owns the thread (a pool shutting down) never learns it was asked to stop. `Thread.interrupted()` reads **and clears** it.
- **A failing static initialiser breaks the class for good:** the first use gave `ExceptionInInitializerError` (cause `NumberFormatException`), the second `NoClassDefFoundError`, which sends people looking for a missing jar. Look for the first error in the log.
- **Helpful NPE messages** (JDK 14 and later) say which reference was null: `"<local2>.name" is null`. Local variables show as `<local2>` because `javac` doesn't keep their names unless the code is compiled with `-g`; fields and method calls are named.
- **`StackOverflowError` can be caught**, but the depth at which it happens depends on the thread's stack size (`-Xss`) and on the JIT, so I only print "more than 1,000 frames".
- **The stack trace is filled in when the exception is created:** it starts at `make()`, not in `main()` where it was thrown. A preallocated exception carries the trace of wherever it was made, which misleads anyone who reads it.

## 4. The cost of a throw (timed)
> **In one line:** a throw is cheap if the exception has no stack trace and the catch is near; filling in a stack trace and unwinding many frames is what costs.
>
> **Picture:** the alarm itself is cheap; writing down every room on the way and walking down 100 floors is not.

`ExceptionCost` calls a method that recurses 1, 20 or 100 levels and fails 1 call in 7. It fails by returning an error code, throwing a new exception, throwing an exception without a stack trace (`writableStackTrace = false`), or throwing one shared instance. "Extra per failure" is (time per call − error-code time per call) × 7.

```java
public class ExceptionCost {                                                    // how much does a throw cost, and when does the JVM drop the stack trace?
    static class NoTrace extends RuntimeException { NoTrace() { super("no trace", null, false, false); } }   // that constructor is protected: only a subclass can switch the trace off
    static final RuntimeException SHARED = new NoTrace();                      // preallocated once
    static int viaCode(int d, int i) { return d == 0 ? (i % 7 == 0 ? -1 : i) : viaCode(d - 1, i); }
    static int viaThrow(int d, int i) { if (d == 0) { if (i % 7 == 0) throw new IllegalStateException("bad " + i); return i; } return viaThrow(d - 1, i); }
    static int viaNoTrace(int d, int i) { if (d == 0) { if (i % 7 == 0) throw new NoTrace(); return i; } return viaNoTrace(d - 1, i); }
    static int viaShared(int d, int i) { if (d == 0) { if (i % 7 == 0) throw SHARED; return i; } return viaShared(d - 1, i); }
    static long run(int kind, int depth, int n) {
        long sum = 0;
        for (int i = 0; i < n; i++) {
            try {
                sum += switch (kind) { case 0 -> { int r = viaCode(depth, i); yield r < 0 ? 1 : r; } case 1 -> viaThrow(depth, i); case 2 -> viaNoTrace(depth, i); default -> viaShared(depth, i); };
            } catch (RuntimeException e) { sum += 1; }
        }
        return sum;
    }
    static String nulls(Object[] arr) { int npes = 0, noTrace = 0, noMessage = 0, firstBare = -1, n = 200_000;
        for (int i = 0; i < n; i++) { try { arr[i % arr.length].hashCode(); } catch (NullPointerException e) { npes++; if (e.getStackTrace().length == 0) { noTrace++; if (firstBare < 0) firstBare = npes; } if (e.getMessage() == null) noMessage++; } }
        return String.format("%,d implicit NPEs in a hot loop: %,d had no stack trace and %,d no message; the first bare one was number %,d", npes, noTrace, noMessage, firstBare); }
    public static void main(String[] a) {
        String[] names = {"error code", "new exception", "no stack trace", "shared instance"};
        int n = 700_000; long sink = 0;
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT
            for (int depth : new int[]{1, 20, 100}) {
                double[] ns = new double[4];
                for (int k = 0; k < 4; k++) { long t0 = System.nanoTime(); sink += run(k, depth, n); ns[k] = (System.nanoTime() - t0) / (double) n; }
                if (round == 1) System.out.printf("depth %3d: ns per call: %s %.1f, %s %.1f, %s %.1f, %s %.1f | extra per failure: %s %.0f ns, %s %.0f ns, %s %.0f ns%n", depth,
                    names[0], ns[0], names[1], ns[1], names[2], ns[2], names[3], ns[3], names[1], (ns[1] - ns[0]) * 7, names[2], (ns[2] - ns[0]) * 7, names[3], (ns[3] - ns[0]) * 7);
            }
        }
        System.out.println("(700,000 calls per cell, 1 in 7 fails; checksum used: " + (sink != 0) + ")");
        System.out.println(nulls(new Object[]{null, "x"}));
    }
}
```

Real output (JDK 21):

```text
depth   1: ns per call: error code 1.3, new exception 62.0, no stack trace 2.3, shared instance 1.6 | extra per failure: new exception 425 ns, no stack trace 7 ns, shared instance 2 ns
depth  20: ns per call: error code 20.0, new exception 197.1, no stack trace 89.1, shared instance 81.4 | extra per failure: new exception 1240 ns, no stack trace 483 ns, shared instance 430 ns
depth 100: ns per call: error code 105.9, new exception 796.4, no stack trace 426.9, shared instance 393.0 | extra per failure: new exception 4834 ns, no stack trace 2247 ns, shared instance 2009 ns
(700,000 calls per cell, 1 in 7 fails; checksum used: true)
100,000 implicit NPEs in a hot loop: 50,337 had no stack trace and 50,337 no message; the first bare one was number 22,017
```

| Extra cost per failure (7 runs) | New exception | No stack trace | Shared instance |
|---|---|---|---|
| depth 1 | 355–425 ns | 3–7 ns | 0–7 ns |
| depth 20 | 1,188–1,368 ns | 453–495 ns | 418–457 ns |
| depth 100 | 4,610–5,520 ns | 1,991–3,509 ns | 1,712–3,369 ns |

- **At depth 1 the stack trace is nearly all of the cost:** a new exception added 355–425 ns, against 3–7 ns without a trace. As I know it, the JIT can turn a throw and a nearby catch into a jump when it compiles them together, which is why the no-trace throw is almost free here.
- **Deep throws cost more even without a trace:** unwinding 20 or 100 frames added 453–495 and 1,991–3,509 ns. The new exception was the costliest at every depth in all 7 runs.
- **The depth-100 numbers move a lot between runs** (the error-code time per call alone was 105.9–305.9 ns), so read them as sizes.
- **What it means for a backend:** a few hundred nanoseconds to a few microseconds per throw is nothing next to a database call (milliseconds). Exceptions become a problem when they are the normal path in a hot loop (parsing millions of values with `Integer.parseInt` inside try/catch), or when every one is logged with its stack trace. Don't remove stack traces to save time; they are what you debug with.
- **The bare NPEs:** after the loop got hot, the JVM threw NPEs with no stack trace and no message (50,337 of 100,000, the same in all 7 runs). In production this shows up as a log full of `java.lang.NullPointerException` with nothing after it. Find the first occurrence in the log, which still has a trace, or run with `-XX:-OmitStackTraceInFastThrow`. Why only about half were bare, although the first came at number 22,017, I didn't dig into; my guess is that the method was compiled again, but that is a guess.

## 5. Translating exceptions at the API boundary
> **In one line:** unwrap the wrappers, decide status and retryability from the root cause, show the client a safe message, and log the full cause once.
>
> **Picture:** the receptionist who tells visitors "the lift is out of order, use the stairs", while the engineer gets the full fault report.

```java
import java.io.*;
import java.lang.reflect.UndeclaredThrowableException;
import java.net.SocketTimeoutException;
import java.util.*;
import java.util.concurrent.*;

public class ErrorMapping {                                                     // translating exceptions at the API boundary: unwrap, classify, hide internals
    static class NotFound extends RuntimeException { NotFound(String m) { super(m); } }
    static class Conflict extends RuntimeException { Conflict(String m) { super(m); } }
    record Mapped(int status, boolean retryable, String publicMessage, String root) {}
    static Throwable unwrap(Throwable t) {                                      // wrappers that only say "it failed somewhere else"
        while ((t instanceof CompletionException || t instanceof ExecutionException || t instanceof UndeclaredThrowableException || t instanceof UncheckedIOException) && t.getCause() != null) t = t.getCause();
        return t;
    }
    static Mapped map(Throwable thrown) {
        Throwable t = unwrap(thrown); String root = t.getClass().getSimpleName() + ": " + t.getMessage();
        if (t instanceof NotFound) return new Mapped(404, false, t.getMessage(), root);
        if (t instanceof IllegalArgumentException) return new Mapped(400, false, "invalid request: " + t.getMessage(), root);
        if (t instanceof Conflict) return new Mapped(409, false, t.getMessage(), root);
        if (t instanceof SocketTimeoutException || t instanceof TimeoutException) return new Mapped(504, true, "upstream timed out", root);
        if (t instanceof IOException) return new Mapped(503, true, "upstream unavailable", root);
        if (t instanceof RejectedExecutionException) return new Mapped(503, true, "busy, retry later", root);
        if (t instanceof InterruptedException) { Thread.currentThread().interrupt(); return new Mapped(503, true, "shutting down", root); }
        return new Mapped(500, false, "internal error (ref 7f3a)", root);       // never send the internal message to the client
    }
    public static void main(String[] a) {
        List<Throwable> cases = List.of(
            new NotFound("order 42 not found"),
            new CompletionException(new NotFound("order 42 not found")),
            new ExecutionException(new CompletionException(new SocketTimeoutException("Read timed out"))),
            new UncheckedIOException(new IOException("Connection reset")),
            new UndeclaredThrowableException(new TimeoutException("pool wait 30 s")),
            new IllegalArgumentException("quantity must be positive"),
            new NumberFormatException("For input string: \"12x\""),
            new Conflict("version 7 expected, found 8"),
            new RejectedExecutionException("queue full"),
            new NullPointerException("Cannot invoke \"Customer.email()\" because \"order.customer\" is null"),
            new CompletionException(null));
        System.out.printf("%-36s | %-6s | %-9s | %-44s | %s%n", "thrown (outermost)", "status", "retryable", "client sees", "logged root cause");
        for (Throwable t : cases) { Mapped m = map(t);
            System.out.printf("%-36s | %-6d | %-9s | %-44s | %s%n", t.getClass().getSimpleName(), m.status(), m.retryable(), m.publicMessage(), m.root()); }
        Thread.currentThread().interrupt(); Mapped m = map(new InterruptedException("sleep interrupted"));
        System.out.println("InterruptedException -> " + m.status() + ", and the interrupt flag was restored: " + Thread.interrupted());
    }
}
```

Real output (JDK 21):

```text
thrown (outermost)                   | status | retryable | client sees                                  | logged root cause
NotFound                             | 404    | false     | order 42 not found                           | NotFound: order 42 not found
CompletionException                  | 404    | false     | order 42 not found                           | NotFound: order 42 not found
ExecutionException                   | 504    | true      | upstream timed out                           | SocketTimeoutException: Read timed out
UncheckedIOException                 | 503    | true      | upstream unavailable                         | IOException: Connection reset
UndeclaredThrowableException         | 504    | true      | upstream timed out                           | TimeoutException: pool wait 30 s
IllegalArgumentException             | 400    | false     | invalid request: quantity must be positive   | IllegalArgumentException: quantity must be positive
NumberFormatException                | 400    | false     | invalid request: For input string: "12x"     | NumberFormatException: For input string: "12x"
Conflict                             | 409    | false     | version 7 expected, found 8                  | Conflict: version 7 expected, found 8
RejectedExecutionException           | 503    | true      | busy, retry later                            | RejectedExecutionException: queue full
NullPointerException                 | 500    | false     | internal error (ref 7f3a)                    | NullPointerException: Cannot invoke "Customer.email()" because "order.customer" is null
CompletionException                  | 500    | false     | internal error (ref 7f3a)                    | CompletionException: null
InterruptedException -> 503, and the interrupt flag was restored: true
```

- **Unwrap first:** the same `NotFound` arrived bare and inside a `CompletionException`; both became 404 only because `unwrap` removed `CompletionException`, `ExecutionException`, `UndeclaredThrowableException` (from proxies) and `UncheckedIOException`.
- **Retryable or not:** timeouts, connection resets and a full queue are worth retrying (503/504, with backoff, Day 29); bad input, not found and conflicts are not (4xx).
- **A broad mapping can blame the client:** `NumberFormatException` is a subclass of `IllegalArgumentException`, so it became a 400 "invalid request". That is right for a bad query parameter, and wrong if the server failed to parse its own config. Validate input explicitly and throw your own validation exception, rather than mapping every `IllegalArgumentException` to 400.
- **Never send internals:** the NPE's message names a field (`order.customer`); the client saw "internal error (ref 7f3a)" and the log got the root cause. Put the same reference id in the log line so support can find it.
- **An empty wrapper is still a 500:** `new CompletionException(null)` has no cause to unwrap; the mapper must still answer.
- **`InterruptedException` at the boundary:** it maps to 503 and restores the interrupt flag (`true` after mapping).

## 6. Where this bites in a backend
> **In one line:** the places where error handling goes wrong in real services.
>
> **Picture:** the alarm wiring map of the building.

- **Spring `@Transactional`** rolls back on unchecked exceptions and on `Error`, but by default **not** on checked exceptions (as I know Spring's default rule); a checked `IOException` thrown out of a transactional method commits. Use `rollbackFor`, or unchecked exceptions.
- **`@ControllerAdvice` / `@ExceptionHandler`** is the boundary of section 5: one place that maps and logs. Controllers shouldn't catch and build responses themselves.
- **Logging twice:** a service logs and rethrows, the controller logs again, the advice logs again: three stack traces for one failure. Log once, at the boundary, or where you handle it.
- **JDBC and JPA:** `SQLException` and `DataAccessException` carry vendor codes (unique violation, deadlock, timeout); map those to 409 or retry, rather than 500.
- **Async code:** exceptions in `CompletableFuture` stages and `@Async` methods go nowhere unless something handles them (Day 52).
- **Retries:** only retry what is retryable and idempotent; a retried 400 is just more load.
- **Batch jobs:** decide per record whether to skip, retry or stop the job, and keep a count of skipped records (Day 44).

## 7. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `AutoCloseable.close()` | called by try-with-resources, in reverse order | the `Res` resources |
| `Throwable.getSuppressed()` / `addSuppressed` | extra exceptions attached to the main one | close failures |
| `Throwable(String, Throwable)` | sets the message and the cause | wrapping with context |
| `Throwable(String, Throwable, boolean, boolean)` | protected; can turn off suppression and the stack trace | the `NoTrace` exception |
| `getCause()`, `getStackTrace()` | the cause; the frames recorded at creation | unwrapping, showing where it was made |
| multi-catch `catch (A \| B e)` | one handler for unrelated types | `List.of(...).add` |
| `Future.get()` → `ExecutionException` | wraps the task's exception | the executor example |
| `Thread.interrupt()`, `isInterrupted()`, `Thread.interrupted()` | set; read; read and clear the flag | the interruption rules |
| `ExceptionInInitializerError`, `NoClassDefFoundError` | static init failed; class unusable afterwards | the `Broken` class |
| `UncheckedIOException`, `UndeclaredThrowableException` | unchecked wrappers for checked exceptions | the unwrapping list |
| `record Mapped` | a small immutable result | status, retryable, messages |
| `System.nanoTime()` | a monotonic clock for durations | timing the throws |

## 8. Common mistakes
> **In one line:** the slips that hide failures or leak them.
>
> **Picture:** the warning stickers.

- **`return` or `throw` in `finally`:** the original exception disappears (section 3).
- **Closing by hand in `finally`:** a close error replaces the real one; use try-with-resources.
- **Wrapping without the cause:** the root and its stack trace are gone.
- **Empty `catch`**, or `catch (Exception e) { log.error(e.getMessage()); }`: the message may be `null` (as for `List.of(...).add`) and the stack trace is dropped; log the exception object.
- **Swallowing `InterruptedException`:** the flag stays cleared, and shutdowns hang.
- **Catching `Throwable` or `Error` and carrying on:** after `OutOfMemoryError` or a broken class, the JVM may not be in a usable state.
- **Exceptions as normal control flow in hot loops:** hundreds of nanoseconds to microseconds each; check first (`hasNext`, a regex, `tryParse`-style helpers).
- **Reading only the last "NoClassDefFoundError":** the real cause is the first `ExceptionInInitializerError`.
- **Bare NPEs in the log:** the fast-throw optimisation; look further back or use the flag.
- **Mapping by broad types:** `IllegalArgumentException` → 400 also catches server-side parse bugs.
- **Stack traces or SQL in API responses:** an information leak.
- **`throws Exception` on every method:** callers can't tell what can actually go wrong.

## 9. Every-corner checklist
> **In one line:** what to check before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Every resource in try-with-resources; no `return`/`throw` in `finally`.
- [ ] Every wrap passes the cause; messages say what was being done and with which id.
- [ ] Checked exceptions only where the caller can do something; otherwise unchecked.
- [ ] `InterruptedException`: rethrow, or restore the flag and stop.
- [ ] One boundary maps exceptions to responses: unwrap, status, retryable, safe message, reference id.
- [ ] Log once, with the exception object (stack trace), at the place that handles it.
- [ ] Transactions roll back for the exceptions you expect (checked ones too).
- [ ] No exceptions on the normal path of hot code.
- [ ] Alerts on rates of 5xx and of specific exception classes, not on single errors.

## 10. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **Checked or unchecked?** Checked when the caller can reasonably recover and must decide (a missing file the user chose); unchecked for programming errors and for failures the caller can't handle. Many modern codebases use mostly unchecked, plus clear types.
2. **What happens if `close()` throws in try-with-resources?** If the body also threw, the close error is added as suppressed to the body's exception; if the body succeeded, the close error is thrown. Resources close in reverse order.
3. **What does a `return` in `finally` do?** It replaces the result and discards any exception in flight: the program returned −1 and the exception vanished.
4. **Why pass the cause when wrapping?** It keeps the root exception and its stack trace; without it, `getCause()` is null.
5. **What do you do with `InterruptedException`?** Rethrow it, or restore the flag with `Thread.currentThread().interrupt()` and stop the work; catching it clears the flag.
6. **Should you catch `Error`?** Generally no; `OutOfMemoryError` or `NoClassDefFoundError` mean the JVM or the class is in a bad state. A top-level handler may log it and exit.
7. **Are exceptions slow?** Creating the stack trace is the main cost: 355–425 ns extra per failure here at depth 1, against 3–7 ns without a trace. That is negligible per request, and a problem only as normal control flow in hot loops.
8. **Why do some NPEs in production have no stack trace?** The JVM's fast-throw optimisation for hot implicit exceptions: 50,337 of 100,000 here. Look at earlier log lines or disable it with `-XX:-OmitStackTraceInFastThrow`.
9. **Where should exceptions become HTTP responses?** In one boundary (`@ControllerAdvice` in Spring): unwrap, map to a status and a safe message, log the root once with a reference id.
10. **Why does `NoClassDefFoundError` appear when the jar is present?** The class's static initialiser failed earlier (`ExceptionInInitializerError`); after that, every use gives `NoClassDefFoundError`.
11. **What is a suppressed exception?** A secondary exception attached to the main one, usually from cleanup, read with `getSuppressed()`.
12. **Does `@Transactional` roll back on checked exceptions?** Not by default, as I know Spring's rule; only on unchecked exceptions and errors, unless you set `rollbackFor`.

## 11. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"The log says `NullPointerException` and nothing else, thousands of times."** Fast-throw dropped the trace. Find the first occurrence after the deploy, which has the trace, or restart with `-XX:-OmitStackTraceInFastThrow`, then fix the null.
2. **"An order was saved although the payment step threw."** The exception was checked and `@Transactional` didn't roll back, or a `catch` swallowed it. Add `rollbackFor`, or make it unchecked; remove the empty catch.
3. **"We get `NoClassDefFoundError: PricingRules` but the class is in the jar."** Search for the first `ExceptionInInitializerError`: a static block failed (bad config, missing env var). Move risky work out of static initialisers.
4. **"The service won't shut down; threads are stuck in a loop."** A `catch (InterruptedException e) {}` swallowed the interrupt. Restore the flag and exit the loop.
5. **"Clients get 500 for invalid input."** Validation errors aren't mapped: throw a validation exception and map it to 400 at the boundary.
6. **"Clients get 400 when our database is down."** A broad mapping (a parse or `IllegalArgumentException` from the driver or config) is blamed on the client. Map by your own exception types and by the root cause.
7. **"Every error appears three times in the logs."** Log-and-rethrow at each layer. Log once at the boundary.

## 12. Practice tasks and quick revision
> **In one line:** do these, then read the sticky note.
>
> **Picture:** the warm-up laps and the note on the monitor.

1. Rewrite `maskedByFinally` so the cleanup error is attached as suppressed to the real one, and print both.
2. Add a `DataAccessException`-like wrapper with a vendor error code to `ErrorMapping`, and map "unique violation" to 409 and "deadlock" to 503 (retryable).
3. Run `ExceptionCost` with `-XX:-OmitStackTraceInFastThrow` and check that every NPE keeps its trace.
4. Write a `parseOrNull` helper and compare it with `Integer.parseInt` in a try/catch on a million strings where half are invalid.

**Practice:** [Day 53 practice problems](day-53-practice-problems.md): 12 Java problems checked against independent Python versions.

**Quick revision:**
- No `return`/`throw` in `finally`; try-with-resources closes in reverse and keeps close errors as suppressed.
- Wrap with the cause; log the exception object once, at the boundary.
- `InterruptedException`: rethrow, or restore the flag.
- Unwrap `CompletionException`/`ExecutionException` before deciding.
- Map at one boundary: status, retryable, safe message, reference id.
- A throw costs mostly its stack trace (hundreds of ns at depth 1); fine per request, not in hot loops.
- Bare NPEs = fast-throw; look for the first occurrence.
