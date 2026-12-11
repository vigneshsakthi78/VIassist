# Backend Day 52: CompletableFuture and Async Composition in Production Code (which thread runs each stage, exceptions wrapped in CompletionException, cancel(true) that doesn't stop the work, orTimeout and completeOnTimeout, allOf and thenCompose, a 2-thread pool that deadlocked on nested joins and couldn't be shut down, a fire-and-forget error that vanished, and 200 slow calls fanned out on the common pool, a fixed pool and virtual threads)

**Goal:**
- Call several services at once and combine the answers without blocking threads you don't own, losing errors, or hanging forever.
- Know what interviewers probe: `thenApply` against `thenCompose`, `join` against `get`, where callbacks run, how exceptions travel, why the common pool is a trap for blocking calls, timeouts, and cancellation.
- Ready for: "How do you call three services in parallel?", "What does thenApplyAsync do differently?", "Why did my CompletableFuture swallow the exception?", "What happens if a dependency is slow?", "Why did the app hang under load?", "CompletableFuture or virtual threads?".

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs. The "remote calls" are `Thread.sleep(50)`; no network was used.
- `AsyncBehaviour` and `Starvation` print the same output every run; each gave the same md5 on 3 runs. Their outputs don't depend on timing: they print what happened, not how long it took. (`Starvation` waits 1 s for a deadlock it expects, and 0.2 s for an error it expects not to see.)
- `AsyncTimed` is timed; its ranges come from 7 runs (6 before the build plus the one pasted). They were very steady, because sleeping, not CPU, sets the time.
- What I say about internals beyond the outputs (how the common pool sizes itself, how `orTimeout` schedules) is as I know it from the JDK docs and source, not run.
- **Three things a run showed me:**
  - **`exceptionally` doesn't always see your exception.** On a failed `supplyAsync` it received `CompletionException(IllegalStateException: db down)`. On a future failed with `completeExceptionally(e)` it received the `IllegalStateException` itself. So `if (t instanceof IllegalStateException)` silently fails in the first case: unwrap first.
  - **A nested `join()` deadlocked a 2-thread pool, and `shutdownNow()` couldn't free it.** Two outer tasks each waited on an inner task queued behind them; after 1 s none of the 2 inner tasks had run. `join()` ignores interrupts, so the pool still hadn't stopped 1 s after `shutdownNow()`, and the first version of my program never exited until `timeout` killed it. The same work written with `thenCompose` finished at once.
  - **The common pool is the wrong place for blocking calls.** 200 calls that each sleep 50 ms took 1,454–1,455 ms on the common pool (7 threads on this box), 502–508 ms on a fixed pool of 20, and 51–52 ms on virtual threads.
- Builds on backend [Day 26](day-26-performance-pools-virtual-threads.md) (thread pools, virtual threads), [Day 34](day-34-java-memory-model-concurrency.md) (the memory model), [Day 29](day-29-resilience-patterns.md) (timeouts, retries), [Day 41](day-41-java-httpclient-timeouts-retries.md) (`HttpClient.sendAsync` returns a CompletableFuture), [Day 51](day-51-collections-and-streams.md).

---

## 1. Simple explanation
> **In one line:** a CompletableFuture is a box that will hold a result or an error later; you attach steps to it instead of waiting for it.
>
> **Picture:** ordering at a food court. You get a buzzer (the future) and leave instructions: "when the burger is ready, add fries, then bring it to table 7" (stages). Nobody stands at the counter waiting, unless you call `join()`, which means standing there holding the buzzer.

| You want | Use | Avoid |
|---|---|---|
| run something in the background | `supplyAsync(fn, yourExecutor)` | `supplyAsync(fn)` for blocking work (it uses the common pool) |
| transform the result | `thenApply(fn)` | `join()` then transform |
| the next step is itself async | `thenCompose(fn)` | `thenApply` (you get a future inside a future) |
| two independent results | `thenCombine` | calling one, then the other |
| wait for N results | `allOf(...)`, then `join` each part | a loop of `get()` with no timeout |
| recover from an error | `exceptionally` / `handle` (unwrap first) | `whenComplete` (it doesn't recover) |
| a deadline | `orTimeout`, `completeOnTimeout` | `get()` with no timeout |

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the labels on the food court's screens.

| Term | Meaning |
|---|---|
| `CompletableFuture<T>` | a `Future` you can complete yourself and chain stages onto |
| Stage | a step attached with `then…`, `handle`, `exceptionally` or `whenComplete`; it runs when the previous one finishes |
| `…Async` variants | run the stage in an executor (the common pool if none is given) instead of whichever thread completed the previous stage |
| Common pool | `ForkJoinPool.commonPool()`: shared by the whole JVM (parallel streams too); parallelism = CPUs − 1 by default (7 here) |
| `join()` / `get()` | block until done; `join` throws the unchecked `CompletionException`, `get` the checked `ExecutionException` |
| `CompletionException` | the wrapper around a failure thrown inside a stage |
| Completed exceptionally | finished with an error instead of a value |
| Fan-out / fan-in | start many calls at once / wait for all of them and combine |
| Thread starvation | tasks can't run because every pool thread is blocked waiting |
| Fire-and-forget | starting async work and never looking at its future |

## 3. Where stages run, and how errors travel
> **In one line:** a non-async stage runs in whatever thread finished the previous one, or in the caller if that already happened; an error skips every stage until a handler.
>
> **Picture:** a relay race. If the previous runner already finished when you attach the next leg, you run it yourself; an error is a dropped baton that every runner passes along until someone picks it up.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class AsyncBehaviour {                                                   // what CompletableFuture really does; output does not depend on timing
    static boolean pooled() { return !Thread.currentThread().getName().equals("main"); }
    static String name(Throwable t) { return t == null ? "null" : t.getClass().getSimpleName() + (t.getCause() != null ? "(" + t.getCause().getClass().getSimpleName() + ": " + t.getCause().getMessage() + ")" : ": " + t.getMessage()); }
    public static void main(String[] a) throws Exception {
        System.out.println("1. which thread runs a stage");
        CompletableFuture<Integer> done = CompletableFuture.completedFuture(1);
        System.out.println("   thenApply on an already completed future runs in the caller (main): " + !done.thenApply(x -> pooled()).join());
        System.out.println("   thenApplyAsync runs in a pool thread: " + done.thenApplyAsync(x -> pooled()).join());
        ExecutorService named = Executors.newFixedThreadPool(2, r -> new Thread(r, "io-pool"));
        System.out.println("   thenApplyAsync(fn, executor) runs in that executor: " + done.thenApplyAsync(x -> Thread.currentThread().getName(), named).join());
        System.out.println("   common pool parallelism on this box: " + ForkJoinPool.commonPool().getParallelism() + " (CPUs " + Runtime.getRuntime().availableProcessors() + ")");

        System.out.println("2. exceptions");
        CompletableFuture<Integer> boom = CompletableFuture.supplyAsync(() -> { throw new IllegalStateException("db down"); });
        AtomicBoolean ranNext = new AtomicBoolean();
        CompletableFuture<Integer> next = boom.thenApply(x -> { ranNext.set(true); return x + 1; });
        try { next.join(); } catch (CompletionException e) { System.out.println("   join() throws " + name(e) + "; the thenApply after it ran: " + ranNext.get()); }
        try { next.get(); } catch (ExecutionException e) { System.out.println("   get() throws " + name(e)); }
        String[] seen = new String[1];
        int rec = boom.exceptionally(t -> { seen[0] = name(t); return -1; }).join();
        System.out.println("   exceptionally on the failed supplyAsync sees " + seen[0] + " and recovers with " + rec);
        CompletableFuture<Integer> manual = new CompletableFuture<>(); manual.completeExceptionally(new IllegalStateException("db down"));
        rec = manual.exceptionally(t -> { seen[0] = name(t); return -1; }).join();
        System.out.println("   exceptionally on completeExceptionally(e) sees " + seen[0] + " and recovers with " + rec);
        System.out.println("   handle gets (value, error): " + boom.handle((v, t) -> v + " / " + name(t)).join());
        try { boom.whenComplete((v, t) -> {}).join(); } catch (CompletionException e) { System.out.println("   whenComplete does not recover: join still throws " + name(e)); }

        System.out.println("3. cancel does not stop the work");
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1); AtomicBoolean finished = new AtomicBoolean(), interrupted = new AtomicBoolean();
        CompletableFuture<String> slow = CompletableFuture.supplyAsync(() -> {
            started.countDown();
            try { release.await(); } catch (InterruptedException e) { interrupted.set(true); }
            finished.set(true); return "late";
        }, named);
        started.await(); boolean c = slow.cancel(true); release.countDown();
        try { slow.join(); } catch (CancellationException e) { System.out.println("   cancel(true) returned " + c + "; join throws CancellationException"); }
        named.shutdown(); named.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println("   but the task was interrupted: " + interrupted.get() + ", and it ran to the end: " + finished.get());

        System.out.println("4. timeouts (Java 9+)");
        CompletableFuture<String> never = new CompletableFuture<>();
        try { never.orTimeout(50, TimeUnit.MILLISECONDS).join(); } catch (CompletionException e) { System.out.println("   orTimeout: " + name(e)); }
        System.out.println("   completeOnTimeout: " + new CompletableFuture<String>().completeOnTimeout("cached value", 50, TimeUnit.MILLISECONDS).join());

        System.out.println("5. combining");
        List<CompletableFuture<Integer>> parts = new ArrayList<>(); for (int i = 1; i <= 5; i++) { int v = i; parts.add(CompletableFuture.supplyAsync(() -> v * v)); }
        CompletableFuture<Void> all = CompletableFuture.allOf(parts.toArray(new CompletableFuture[0]));
        System.out.println("   allOf gives Void (" + all.join() + "); results come from the parts: " + all.thenApply(v -> parts.stream().map(CompletableFuture::join).toList()).join());
        CompletableFuture<Integer> bad = CompletableFuture.supplyAsync(() -> { throw new IllegalArgumentException("part 3"); });
        try { CompletableFuture.allOf(parts.get(0), bad).join(); } catch (CompletionException e) { System.out.println("   allOf with one failure fails: " + name(e)); }
        CompletableFuture<CompletableFuture<Integer>> nested = done.thenApply(x -> CompletableFuture.supplyAsync(() -> x + 1));
        System.out.println("   thenApply with an async function nests: " + nested.join().getClass().getSimpleName() + " inside; thenCompose flattens: " + done.thenCompose(x -> CompletableFuture.supplyAsync(() -> x + 1)).join());
        System.out.println("   thenCombine joins two results: " + CompletableFuture.supplyAsync(() -> "user").thenCombine(CompletableFuture.supplyAsync(() -> "orders"), (u, o) -> u + "+" + o).join());
    }
}
```

Real output (JDK 21):

```text
1. which thread runs a stage
   thenApply on an already completed future runs in the caller (main): true
   thenApplyAsync runs in a pool thread: true
   thenApplyAsync(fn, executor) runs in that executor: io-pool
   common pool parallelism on this box: 7 (CPUs 8)
2. exceptions
   join() throws CompletionException(IllegalStateException: db down); the thenApply after it ran: false
   get() throws ExecutionException(IllegalStateException: db down)
   exceptionally on the failed supplyAsync sees CompletionException(IllegalStateException: db down) and recovers with -1
   exceptionally on completeExceptionally(e) sees IllegalStateException: db down and recovers with -1
   handle gets (value, error): null / CompletionException(IllegalStateException: db down)
   whenComplete does not recover: join still throws CompletionException(IllegalStateException: db down)
3. cancel does not stop the work
   cancel(true) returned true; join throws CancellationException
   but the task was interrupted: false, and it ran to the end: true
4. timeouts (Java 9+)
   orTimeout: CompletionException(TimeoutException: null)
   completeOnTimeout: cached value
5. combining
   allOf gives Void (null); results come from the parts: [1, 4, 9, 16, 25]
   allOf with one failure fails: CompletionException(IllegalArgumentException: part 3)
   thenApply with an async function nests: CompletableFuture inside; thenCompose flattens: 2
   thenCombine joins two results: user+orders
```

- **Section 1 of the output:** on an already completed future, `thenApply` ran in `main`. If the future had still been running, it would have run in the pool thread that completed it. That's why heavy or blocking work in a plain `thenApply` can end up on an I/O thread you don't control. `thenApplyAsync(fn, executor)` puts it where you choose (`io-pool`).
- **Exceptions skip stages:** the `thenApply` after the failing `supplyAsync` never ran. `join()` threw `CompletionException` and `get()` threw `ExecutionException`, both wrapping the original `IllegalStateException`.
- **Unwrap before you check the type:** `exceptionally` saw the `CompletionException` wrapper on the async failure, but the bare exception on `completeExceptionally(e)`. A small helper does it: `Throwable cause = t instanceof CompletionException && t.getCause() != null ? t.getCause() : t;`.
- **`handle` sees both** (value, error) and can recover; **`whenComplete` only looks**: `join` still threw.
- **Cancel only changes the future:** `cancel(true)` returned true and `join` threw `CancellationException`, but the task wasn't interrupted and ran to the end. The `mayInterruptIfRunning` flag is ignored by CompletableFuture, as I know it from its docs, and the run agrees. To really stop work, pass your own cancellation signal or use an executor's `Future`.
- **Timeouts:** `orTimeout` failed the future with `TimeoutException`, and `completeOnTimeout` supplied a fallback. Neither stops the underlying work either.
- **Combining:** `allOf` gives `Void`, so read the parts afterwards. One failed part fails `allOf`. `thenApply` with an async function nested a future inside a future; `thenCompose` flattened it.

### A dry run of a typical pipeline

```java
CompletableFuture<User> user = supplyAsync(() -> userApi.get(id), io);        // 1
CompletableFuture<List<Order>> orders = supplyAsync(() -> orderApi.list(id), io); // 2, starts at the same time as 1
CompletableFuture<Page> page = user.thenCombine(orders, Page::new)             // 3, runs when both are done
    .orTimeout(300, MILLISECONDS)                                              // 4
    .exceptionally(t -> Page.fallback(id));                                    // 5
```

1. Two `io` threads start both calls at once.
2. Say the orders call finishes first: its result waits inside `orders`.
3. When the user call finishes, `thenCombine` runs `Page::new` in that same `io` thread, because it is not an async variant.
4. If both haven't finished within 300 ms, `orTimeout` completes the chain with `TimeoutException`. The two calls keep running until they return.
5. `exceptionally` turns any failure (a timeout, or a `CompletionException` from either call) into the fallback page. The caller gets a page either way.

## 4. Fan-out: which executor (timed)
> **In one line:** blocking calls need as many threads as calls in flight; the common pool has CPUs − 1.
>
> **Picture:** a food court with 7 cooks (the common pool), 20 cooks (a fixed pool), or a cook per order who steps aside while the oven runs (virtual threads).

`AsyncTimed` starts 20 and then 200 calls that each sleep 50 ms, and waits for all of them. Ranges over 7 runs:

```java
import java.util.*;
import java.util.concurrent.*;

public class AsyncTimed {                                                       // fan out N slow calls (50 ms each) four ways
    static int call(int i) { try { Thread.sleep(50); } catch (InterruptedException e) { throw new RuntimeException(e); } return i; }
    static long fan(int n, Executor ex) {
        long t0 = System.nanoTime(); List<CompletableFuture<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) { int v = i; fs.add(ex == null ? CompletableFuture.supplyAsync(() -> call(v)) : CompletableFuture.supplyAsync(() -> call(v), ex)); }
        long sum = 0; for (var f : fs) sum += f.join();
        if (sum != (long) n * (n - 1) / 2) throw new AssertionError();
        return (System.nanoTime() - t0) / 1_000_000;
    }
    public static void main(String[] a) {
        ExecutorService fixed = Executors.newFixedThreadPool(20), virt = Executors.newVirtualThreadPerTaskExecutor();
        fan(20, null); fan(20, fixed); fan(20, virt);                            // warm up
        for (int n : new int[]{20, 200}) {
            long seq = -1; if (n == 20) { long t0 = System.nanoTime(); for (int i = 0; i < n; i++) call(i); seq = (System.nanoTime() - t0) / 1_000_000; }   // 200 in a row would take 10 s
            System.out.printf("%3d calls of 50 ms: sequential %s, common pool %d ms, fixed pool of 20 %d ms, virtual threads %d ms%n",
                n, n == 200 ? "not run (would be about 10,000 ms)" : seq + " ms", fan(n, null), fan(n, fixed), fan(n, virt));
        }
        fixed.shutdown(); virt.shutdown();
    }
}
```

Real output (JDK 21):

```text
 20 calls of 50 ms: sequential 1002 ms, common pool 151 ms, fixed pool of 20 53 ms, virtual threads 50 ms
200 calls of 50 ms: sequential not run (would be about 10,000 ms), common pool 1454 ms, fixed pool of 20 505 ms, virtual threads 51 ms
```

| Calls | Sequential | Common pool (7) | Fixed pool of 20 | Virtual threads |
|---|---|---|---|---|
| 20 | 1,002–1,003 ms | 151 ms | 52–54 ms | 50–51 ms |
| 200 | not run (about 10,000 ms) | 1,454–1,455 ms | 502–508 ms | 51–52 ms |

- **The common pool runs 7 at a time:** 20 calls need 3 rounds of 50 ms (about 150 ms), and 200 calls need 29 rounds (about 1,450 ms). The measurements match that.
- **A fixed pool of 20** does 20 at a time: 200 calls take 10 rounds (about 500 ms).
- **Virtual threads** park while sleeping, so all 200 ran at once: about 50 ms.
- **Blocking the common pool hurts everyone:** parallel streams and every `supplyAsync` without an executor in the whole JVM share those 7 threads. As I know it, `ForkJoinPool` can add threads for blocking that goes through `ManagedBlocker`; plain `Thread.sleep` or socket reads in a `supplyAsync` don't get that help, and the 151 ms and 1,454–1,455 ms here are consistent with exactly 7 threads.
- **In practice:** give blocking calls their own bounded executor (or virtual threads), sized for the calls in flight, and keep a timeout on each call so a slow dependency can't use up the pool.

## 5. Starvation and lost errors
> **In one line:** never block a pool thread waiting for work queued in the same pool, and always attach something that looks at errors.
>
> **Picture:** two cooks who each wait for the other to make the sauce: nothing is cooked, and the manager can't send them home.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class Starvation {                                                       // nested blocking joins in a small pool, and fire-and-forget errors
    public static void main(String[] a) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });   // daemon, so the stuck threads cannot keep the JVM alive
        AtomicInteger innerRan = new AtomicInteger();
        List<CompletableFuture<Integer>> outers = new ArrayList<>();
        for (int i = 0; i < 2; i++) outers.add(CompletableFuture.supplyAsync(() -> {
            CompletableFuture<Integer> inner = CompletableFuture.supplyAsync(() -> { innerRan.incrementAndGet(); return 1; }, pool);
            return inner.join() + 1;                                            // blocks a pool thread while waiting for a task queued in the same pool
        }, pool));
        try { CompletableFuture.allOf(outers.toArray(new CompletableFuture[0])).get(1, TimeUnit.SECONDS); System.out.println("nested join in a 2-thread pool: finished"); }
        catch (TimeoutException e) { System.out.println("nested join in a 2-thread pool: stuck after 1 s; inner tasks run so far: " + innerRan.get() + " of 2"); }
        pool.shutdownNow();
        System.out.println("after shutdownNow(), did the pool stop within 1 s? " + pool.awaitTermination(1, TimeUnit.SECONDS) + " (join() ignores interrupts)");

        ExecutorService pool2 = Executors.newFixedThreadPool(2); innerRan.set(0);
        List<CompletableFuture<Integer>> composed = new ArrayList<>();
        for (int i = 0; i < 2; i++) composed.add(CompletableFuture.supplyAsync(() -> 1, pool2)
            .thenCompose(x -> CompletableFuture.supplyAsync(() -> { innerRan.incrementAndGet(); return x + 1; }, pool2)));   // no thread waits
        CompletableFuture.allOf(composed.toArray(new CompletableFuture[0])).get(1, TimeUnit.SECONDS);
        System.out.println("same work with thenCompose: finished, inner tasks run " + innerRan.get() + " of 2, results " + composed.stream().map(CompletableFuture::join).toList());
        pool2.shutdown();

        CountDownLatch seen = new CountDownLatch(1);
        CompletableFuture.runAsync(() -> { throw new IllegalStateException("email failed"); });   // nobody looks at this future
        Thread.sleep(200);
        System.out.println("runAsync that throws, with no handler: nothing was printed above this line");
        CompletableFuture.runAsync(() -> { throw new IllegalStateException("email failed"); })
            .whenComplete((v, t) -> { if (t != null) { System.out.println("with whenComplete logging: " + t.getCause().getMessage()); seen.countDown(); } });
        seen.await(2, TimeUnit.SECONDS);
    }
}
```

Real output (JDK 21):

```text
nested join in a 2-thread pool: stuck after 1 s; inner tasks run so far: 0 of 2
after shutdownNow(), did the pool stop within 1 s? false (join() ignores interrupts)
same work with thenCompose: finished, inner tasks run 2 of 2, results [2, 2]
runAsync that throws, with no handler: nothing was printed above this line
with whenComplete logging: email failed
```

- **Nested join:** each of the 2 threads ran an outer task that queued an inner task and then waited for it, with no thread left to run the inner tasks: 0 of 2 ran in 1 s.
- **`shutdownNow()` didn't help:** it interrupts threads, but `join()` ignores interrupts (`get()` would have thrown `InterruptedException`). The pool reported it hadn't stopped after 1 s more. My first version used normal (non-daemon) threads, and the program never exited; it was killed by a 60 s `timeout`. The version shown uses daemon threads so that it can finish.
- **`thenCompose` fixed it:** no thread waits; the inner task is just the next stage. Both finished, with results [2, 2].
- **Fire-and-forget loses errors:** a `runAsync` that threw printed nothing at all. Only a stage that looks (`whenComplete`, `exceptionally`, `handle`) or a `join` ever sees the error.

## 6. Where this bites in a backend
> **In one line:** request handlers, HTTP clients, Spring `@Async`, and shutdown.
>
> **Picture:** the places the food court gets crowded.

- **Aggregating endpoints** (a page that calls 5 services): fan out on an I/O executor, give each call a timeout, use `completeOnTimeout` or `exceptionally` for optional parts, and keep an overall deadline below the endpoint's SLA.
- **`HttpClient.sendAsync`** ([Day 41](day-41-java-httpclient-timeouts-retries.md)) already returns a CompletableFuture; add a request timeout and avoid blocking in its callbacks.
- **Spring `@Async` methods returning `CompletableFuture`:** they run on Spring's executor, as I know it. Configure it (size, queue, rejection) instead of relying on defaults.
- **Request context** (MDC log ids, security context, transactions) is per thread: it doesn't follow a task into another thread unless you pass it on. Copy the MDC into the task, and never expect a `@Transactional` boundary to cross into a `supplyAsync`.
- **Shutdown:** close your executors on application stop (`shutdown`, then `awaitTermination`); stuck `join()` calls won't respond to interrupts (section 5).
- **Virtual threads (Java 21):** plain blocking code on a virtual-thread executor is often simpler than long chains: write `var u = userApi.get(id)` and fan out with `submit`. Structured concurrency (`StructuredTaskScope`) is a preview API in Java 21 (not run here).

## 7. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `CompletableFuture.supplyAsync(fn[, ex])` / `runAsync` | runs fn in ex (or the common pool); returns a future | starting work |
| `completedFuture(v)`, `new CompletableFuture<>()` + `complete` / `completeExceptionally` | already done / completed by hand | tests, adapters |
| `thenApply` / `thenApplyAsync(fn, ex)` | transform the value, in the completing thread / in ex | the thread demo |
| `thenCompose` | the function returns a future; flatten it | the async next step, the starvation fix |
| `thenCombine` | combine two independent results | user + orders |
| `allOf` / `anyOf` | all done (Void) / the first done | fan-in |
| `exceptionally`, `handle`, `whenComplete` | recover / see both and recover / only look | error handling |
| `orTimeout`, `completeOnTimeout` (Java 9+) | fail or complete after a delay | deadlines |
| `join()` / `get()` / `get(t, unit)` | block: unchecked / checked / with a timeout | waiting at the edge |
| `cancel(true)` | completes with `CancellationException`; does not interrupt the task | the cancel demo |
| `ForkJoinPool.commonPool().getParallelism()` | the common pool's size | 7 on this box |
| `Executors.newFixedThreadPool(n, factory)` | n threads, with named or daemon threads | `io-pool`, the starvation pool |
| `Executors.newVirtualThreadPerTaskExecutor()` | a new virtual thread per task (Java 21) | fan-out of blocking calls |
| `CountDownLatch` | wait until a count reaches 0 | coordinating the cancel demo |
| `AtomicBoolean` / `AtomicInteger` | thread-safe flags and counters | observing what ran |

## 8. Common mistakes
> **In one line:** the slips that hang, hide errors, or crowd the pool.
>
> **Picture:** the warning signs at the food court.

- Blocking calls in `supplyAsync(fn)` without an executor: they share 7 threads with the whole JVM (1,454–1,455 ms for 200 calls).
- `join()` inside a pool task waiting for work in the same pool: a deadlock that `shutdownNow` can't break.
- `get()` or `join()` with no timeout at the edge: a slow dependency hangs the request thread.
- Checking `t instanceof MyException` in `exceptionally` without unwrapping `CompletionException`.
- Expecting `whenComplete` to recover, or `cancel(true)` / `orTimeout` to stop the work.
- Fire-and-forget `runAsync` with no error handling: the failure is silent.
- `thenApply(x -> callAsync(x))`: a future inside a future; use `thenCompose`.
- Heavy work in a non-async stage, which then runs on an I/O or caller thread.
- Forgetting that MDC, security context and transactions don't follow the task to another thread.
- Creating a new executor per request and never shutting it down.

## 9. Every-corner checklist
> **In one line:** what to check before you ship async code.
>
> **Picture:** the pre-flight checklist.

- [ ] Every blocking call runs on a named, bounded executor (or virtual threads), not the common pool.
- [ ] Every remote call has its own timeout, and the whole chain has a deadline.
- [ ] Every future is joined, or has an error-handling stage that logs.
- [ ] Error handlers unwrap `CompletionException`.
- [ ] No `join()` inside a pool task waiting on the same pool; use `thenCompose`.
- [ ] Optional parts have fallbacks (`completeOnTimeout`, `exceptionally`).
- [ ] Cancellation of real work uses a flag or interruptible calls, not `cancel(true)` alone.
- [ ] Context (MDC, tenant, user) is passed explicitly into tasks.
- [ ] Executors are shut down on application stop.
- [ ] Tests use `completedFuture`, `failedFuture` and fixed executors for deterministic behaviour.

## 10. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **thenApply or thenCompose?** `thenApply` for a plain transform; `thenCompose` when the function returns another future (it flattens). `thenApply` with an async function gives a future inside a future.
2. **Where does a thenApply callback run?** In the thread that completed the previous stage, or in the caller if it was already complete (`main` in the demo). `…Async` variants run in the given executor, or the common pool.
3. **join or get?** Both block. `join` throws the unchecked `CompletionException`, `get` the checked `ExecutionException`, and only `get` responds to interrupts and has a timeout overload.
4. **Why did my exception "disappear"?** Nobody joined the future or attached a handler (the `runAsync` demo printed nothing). Or the handler checked the type without unwrapping `CompletionException`.
5. **Does cancel(true) stop the task?** No. The future becomes cancelled, but the task wasn't interrupted and ran to the end in the demo.
6. **How do you call three services in parallel with a deadline?** `supplyAsync` each on an I/O executor, then `allOf` or `thenCombine`, `orTimeout` on the result, and `exceptionally` for a fallback.
7. **Why not use the common pool for HTTP calls?** It has CPUs − 1 threads shared by the whole JVM: 200 blocking calls took 1,454–1,455 ms there against 51–52 ms on virtual threads.
8. **What is thread starvation?** Every pool thread is blocked waiting for tasks that need a pool thread to run. Nested joins in a 2-thread pool ran 0 of 2 inner tasks.
9. **exceptionally, handle or whenComplete?** Recover from errors / see both outcomes and return a new value / look only (logging); `whenComplete` passes the error on.
10. **What does allOf return?** `CompletableFuture<Void>`: read the parts afterwards. One failure fails it.
11. **CompletableFuture or virtual threads?** Virtual threads let you write blocking code that scales (all 200 calls in about 50 ms). CompletableFuture is still useful for composing, timeouts and callbacks from async APIs.
12. **How do you test async code?** Inject the executor (a direct or single-thread one in tests), use `completedFuture` and `failedFuture`, and always join with a timeout.

## 11. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Under load, the service stops responding, and thread dumps show pool threads in `CompletableFuture.join`."** That is nested joins starving the pool. Replace them with `thenCompose`, or move the inner work to a different executor; add timeouts.
2. **"Parallel streams elsewhere got slow after we added async HTTP calls."** Both share the common pool. Give the HTTP calls their own executor or virtual threads.
3. **"A dashboard endpoint takes as long as its slowest widget."** Give each widget a timeout with a fallback (`completeOnTimeout`), plus an overall deadline, and render partial results.
4. **"Emails sometimes don't go out, and there's nothing in the logs."** That is fire-and-forget `runAsync` with no handler. Add `whenComplete` logging, or use an outbox or queue with retries.
5. **"Our error handler never matches `DownstreamException`."** It receives `CompletionException`; unwrap the cause first.
6. **"After a timeout, the downstream service still receives the full load."** `orTimeout` doesn't cancel the call. Use client-side request timeouts ([Day 41](day-41-java-httpclient-timeouts-retries.md)) and a circuit breaker ([Day 29](day-29-resilience-patterns.md)).
7. **"Logs from async tasks have no request id."** MDC is per thread: wrap tasks to copy the MDC in and clear it afterwards.

## 12. Practice tasks and quick revision
> **In one line:** do these, then read the sticky note.
>
> **Picture:** the warm-up laps and the note on the monitor.

1. Change `AsyncTimed` to a fixed pool of 7 and check that it matches the common pool's timings.
2. Make the nested-join example work by giving the inner tasks a separate pool, and explain why it now finishes.
3. Write `unwrap(Throwable)` and use it in an `exceptionally` that recovers only from `TimeoutException`.
4. Build a 3-service aggregator with a 200 ms deadline and a fallback for one optional service; test it with fake services that sleep.

**Practice:** [Day 52 practice problems](day-52-practice-problems.md): 12 Java problems checked against independent Python versions.

**Quick revision:**
- Non-async stages run in the completing thread (or the caller); `…Async(fn, ex)` puts them where you choose.
- Errors skip stages; `join` → `CompletionException`, `get` → `ExecutionException`; unwrap in handlers.
- `exceptionally` / `handle` recover; `whenComplete` only looks.
- `cancel(true)`, `orTimeout` and `completeOnTimeout` change the future, not the running work.
- Blocking calls: your own bounded executor or virtual threads, never the common pool (7 threads here).
- No `join` inside a pool waiting on the same pool; `thenCompose` instead.
- Every future gets joined or a logging handler.
