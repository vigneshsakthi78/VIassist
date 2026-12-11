# Backend Day 70: Thread-Local State and Request Context (one value per thread with `ThreadLocal`, and why a pooled thread keeps it for the next request; `remove()` in `finally`; `InheritableThreadLocal`, which copies at thread creation, so a pool worker keeps the value of whoever created it; capturing the context at submit time and restoring, not clearing, afterwards, because `CallerRunsPolicy` runs tasks on the caller; `CompletableFuture` stages that run outside your wrapper; a dropped `ThreadLocal` whose value stays reachable; virtual threads; and, timed, a `get()` at 1.01–1.22 ns, and 5,000 tasks that forgot `remove()` keeping 24–40 MB after GC against 0.0 MB with it)

**Goal:**
- Know what **`ThreadLocal`** gives you: a variable with one value per thread, used for request context (user, tenant, trace id, locale, a transaction), per-thread caches (a `SimpleDateFormat`, a buffer) and logging context (MDC).
- Know the three ways it goes wrong in services: a **pooled thread** carries a value into the next request; the context **doesn't follow** a task to another thread (executors, `CompletableFuture`, virtual threads you start yourself); and a forgotten value **leaks memory** for as long as the thread lives.
- Write the standard fix: capture the context when a task is **submitted**, set it when the task **runs**, and **restore** the worker's previous value in `finally`.
- Ready for: "What is a `ThreadLocal` and when would you use it?", "Why did user A see user B's data?", "How do you pass the trace id to an async task?", "`InheritableThreadLocal` and thread pools?", "Do `ThreadLocal`s leak memory?", "What about virtual threads and `ScopedValue`?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux (x86_64) on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about the JDK's internals (how `ThreadLocalMap` stores entries and cleans them, how `CompletableFuture` runs dependent stages), about Logback's MDC, Spring, Tomcat, gRPC and OpenTelemetry, and about `ScopedValue` (a preview API in JDK 21, so not used here) is as I know it from their docs and source, not something these programs show.
- `CtxLab` printed the same output on 6 runs (md5 `ea9b9246`), and the pasted output is a 7th. Every line it prints is forced: tasks run on single-thread executors one `get()` at a time, latches hold a worker while tasks queue up, and stages are attached to a `CompletableFuture` before it can complete. One line rests on the JDK's code as I know it rather than on ordering alone: section 7's value stays reachable because the thread's map holds it strongly and that thread makes no further `ThreadLocal` calls that could clean the entry.
- `CtxBench` runs each measurement twice in one JVM and prints the second; its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **What I changed after a run:**
  - The first `CtxBench` compared `ThreadLocal.get()` with a plain static field and measured 0.00 to 0.01 ns for the field: the JIT had moved the read out of the loop. The baseline is now a `volatile` field, which must be read every time.
  - The first run of the task timing measured the plain tasks first and the wrapped tasks second, and the wrapped ones came out faster in all 3 runs. That is an ordering effect, not a result. The two now alternate, 3 times each, and the best of each is printed.
  - I added the `thenApply` experiment to section 6 after the first full version of `CtxLab`, so that the rule behind practice problem 10 comes from a run on this box (the md5 above is of the final version).
- **What the runs showed:**
  - **Per thread:** a value set on one thread was invisible on another; `withInitial`'s supplier ran once per thread that read it.
  - **Pools:** a task that set a value and didn't remove it left it for the next task on the same worker (it read `alice`); with `remove()` in `finally` the next task read `null`.
  - **`InheritableThreadLocal`:** a pool worker created while main held `alice` still read `alice` after main switched to `bob`; a new thread read `bob`. A child's `set` didn't reach the parent, but the default copy is the same object, so a child's `add` to an inherited list did (unless `childValue` copies).
  - **Capture at submit:** queued tasks saw the value from their own submission (`dave`, then `erin`), an unwrapped task saw `null`, and the worker was clean afterwards.
  - **Restore, don't clear:** a wrapper that clears in `finally` wiped the caller's own value when it ran on the caller's thread, directly or through `CallerRunsPolicy` with a busy worker; a restoring wrapper left `main-user` in place, even when the task threw.
  - **`CompletableFuture`:** `supplyAsync` without a wrapper read `null`; a second async stage needs its own wrapper; a `thenApply` attached before completion ran on the pool thread **after** the wrapper had restored, and read `null`.
  - **Leak:** a 1 MB value stayed reachable after its `ThreadLocal` was dropped and `System.gc()` ran.
  - **Virtual threads:** 10,000 virtual threads each kept their own value across a sleep, and the initializer ran 10,000 times; they inherit `InheritableThreadLocal`s by default, unless built with `inheritInheritableThreadLocals(false)`.
  - **Timed:** a volatile field read took 0.26–0.43 ns and `ThreadLocal.get()` 1.01–1.22 ns (at least 2 times as long, still about a nanosecond). 200,000 tiny tasks on 4 threads took 0.18–0.20 µs each plain and 0.16–0.22 µs each when capturing and restoring 3 values; the ranges overlap, so the wrapping cost was lost in the pool's own cost. 5,000 tasks on one pooled thread that each set a new 10 KB `ThreadLocal` (50 MB in all) and didn't remove it left 24–40 MB in use after GC; with `remove()`, 0.0 MB.
- Builds on [Day 26](day-26-performance-pools-virtual-threads.md) (pools and virtual threads), [Day 34](day-34-java-memory-model-concurrency.md) (the memory model), [Day 52](day-52-completablefuture-async-composition.md) (`CompletableFuture`), [Day 30](day-30-observability-slos-tracing.md) (trace ids) and [Day 47](day-47-multi-tenancy-tenant-isolation.md) (tenant isolation); [Day 69](day-69-lock-free-programming-cas-and-atomics.md) was the previous concurrency day.

---

## 1. Simple explanation
> **In one line:** a `ThreadLocal` is a pocket on each thread; whatever you put there stays with that thread, not with your request.
>
> **Picture:** a hotel where every room (thread) has a safe. A guest (request) puts a passport in the safe. If the guest checks out without emptying it, the next guest in that room finds the passport, and a guest who moves to another room finds an empty safe there.

A `ThreadLocal<T>` object is a key; each thread has its own map from such keys to values. `get()` and `set()` touch only the current thread's map, so no locking is needed and no other thread can see the value. That makes it convenient for "ambient" request data: the web framework sets the user on the request thread, and code deep in the call stack reads it without passing it through every method.

The convenience rests on one assumption: **one request = one thread, from start to end.** Thread pools break the first half (a thread serves many requests, one after another), and asynchronous code breaks the second (a request hops between threads). Every rule today follows from that.

## 2. Key definitions
> **In one line:** the words of thread-local context.
>
> **Picture:** the labels on the hotel's safes and keys.

- **`ThreadLocal<T>`:** a per-thread variable; `get`, `set`, `remove`, and `withInitial(supplier)` for a lazily created first value per thread.
- **`ThreadLocalMap`:** the map each `Thread` holds; its entries have a **weak** reference to the `ThreadLocal` key and a **strong** reference to the value, as I know the JDK code. Entries whose key was collected are "stale" and are cleaned only when the thread later uses its map.
- **`InheritableThreadLocal<T>`:** copied from the parent thread **when a child thread is created**; `childValue(parent)` decides what the child gets (by default the same object).
- **Request context:** the data that belongs to one request: user, tenant, trace and span id, deadline, locale, MDC entries.
- **Context propagation:** carrying that context to whatever thread does the next piece of work, usually by **capturing** it at submit time and **restoring** it at run time.
- **MDC (Mapped Diagnostic Context):** a per-thread map that the logger adds to every log line (Logback, Log4j 2), as I know them.
- **`ScopedValue`:** an immutable binding for the duration of a method call, inherited by child threads in structured concurrency; a preview API in JDK 21 (final in a later JDK, as I know it).

## 3. The program: what follows a task, and what stays behind
> **In one line:** nine experiments, each printing only what the threads can't change.
>
> **Picture:** a hotel inspector checking every safe after each guest.

```java
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;

public class CtxLab {                                                           // thread-local state and request context: what follows a task to another thread, and what stays behind
    static final ThreadLocal<String> USER = new ThreadLocal<>();
    static final AtomicInteger inits = new AtomicInteger();
    static final ThreadLocal<String> WITH_INIT = ThreadLocal.withInitial(() -> { inits.incrementAndGet(); return "none"; });
    static final InheritableThreadLocal<String> ITL = new InheritableThreadLocal<>();
    static final InheritableThreadLocal<List<String>> SHARED = new InheritableThreadLocal<>();
    static final InheritableThreadLocal<List<String>> COPIED = new InheritableThreadLocal<>() { protected List<String> childValue(List<String> p) { return new ArrayList<>(p); } };

    static String onThread(Callable<String> c) throws Exception {               // run c on a new platform thread and wait for it
        String[] r = new String[1]; Exception[] ex = new Exception[1];
        Thread t = new Thread(() -> { try { r[0] = c.call(); } catch (Exception e) { ex[0] = e; } }); t.start(); t.join();
        if (ex[0] != null) throw ex[0]; return r[0];
    }
    static Runnable capturing(Runnable task) {                                  // capture at submit time; restore the worker's previous value afterwards
        String captured = USER.get();
        return () -> { String prev = USER.get(); USER.set(captured); try { task.run(); } finally { if (prev == null) USER.remove(); else USER.set(prev); } };
    }
    static Runnable clearing(Runnable task) {                                   // a common shortcut: set, run, then remove (wrong when the task runs on the caller's thread)
        String captured = USER.get();
        return () -> { USER.set(captured); try { task.run(); } finally { USER.remove(); } };
    }
    static <T> Supplier<T> capturingSupplier(Supplier<T> s) {
        String captured = USER.get();
        return () -> { String prev = USER.get(); USER.set(captured); try { return s.get(); } finally { if (prev == null) USER.remove(); else USER.set(prev); } };
    }

    public static void main(String[] args) throws Exception {
        System.out.println("1. ThreadLocal: one value per thread");
        USER.set("main-user");
        System.out.println("   thread A sets alice and reads: " + onThread(() -> { USER.set("alice"); return USER.get(); }));
        System.out.println("   thread B reads without setting: " + onThread(USER::get));
        System.out.println("   main still reads: " + USER.get());
        String a = onThread(WITH_INIT::get), b = onThread(() -> { WITH_INIT.get(); return WITH_INIT.get(); });
        System.out.println("   withInitial: " + a + ", " + b + "; the initializer ran " + inits.get() + " times (once per thread that read it)");
        USER.remove(); System.out.println("   after remove() main reads: " + USER.get());

        System.out.println("2. A pooled thread keeps its ThreadLocal between tasks");
        ExecutorService one = Executors.newSingleThreadExecutor();
        one.submit(() -> USER.set("alice")).get();                              // task 1 sets and forgets
        System.out.println("   task 2 (a different request) reads: " + one.submit(USER::get).get());
        one.submit(() -> { USER.set("bob"); try { /* the request */ } finally { USER.remove(); } }).get();
        System.out.println("   after a task that removes in finally, the next task reads: " + one.submit(USER::get).get());
        one.shutdown();

        System.out.println("3. InheritableThreadLocal copies at thread creation, not at task submission");
        ITL.set("alice"); ExecutorService pool = Executors.newFixedThreadPool(1);
        System.out.println("   first task (its worker is created now, from main): " + pool.submit(ITL::get).get());
        ITL.set("bob");
        System.out.println("   main switches to bob; the second task reads: " + pool.submit(ITL::get).get());
        System.out.println("   a new thread created now reads: " + onThread(ITL::get));
        String child = onThread(() -> { ITL.set("carol"); return ITL.get(); });
        System.out.println("   a child sets carol and reads " + child + "; main still reads: " + ITL.get());
        pool.shutdown();
        SHARED.set(new ArrayList<>(List.of("x"))); COPIED.set(new ArrayList<>(List.of("x")));
        onThread(() -> { SHARED.get().add("from-child"); COPIED.get().add("from-child"); return null; });
        System.out.println("   a child adds to the inherited list: the parent's default copy " + SHARED.get() + ", with childValue() copying " + COPIED.get());

        System.out.println("4. Capturing the context at submit time");
        ExecutorService w = Executors.newSingleThreadExecutor(); CountDownLatch gate = new CountDownLatch(1);
        w.submit(() -> { try { gate.await(); } catch (InterruptedException e) { } });   // hold the worker so both tasks wait in the queue
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        USER.set("dave"); Future<?> f1 = w.submit(capturing(() -> seen.add("captured: " + USER.get())));
        Future<?> f2 = w.submit(() -> seen.add("not captured: " + USER.get()));
        USER.set("erin"); Future<?> f3 = w.submit(capturing(() -> seen.add("captured: " + USER.get())));
        gate.countDown(); f1.get(); f2.get(); f3.get();
        System.out.println("   main submitted as dave, dave, then erin; the worker saw: " + seen);
        System.out.println("   the worker's own value afterwards: " + w.submit(USER::get).get());
        w.shutdown();

        System.out.println("5. Restore, don't clear: when the task runs on the caller's thread");
        USER.set("main-user"); clearing(() -> { }).run();
        System.out.println("   a clearing wrapper run directly: main now reads " + USER.get());
        String[] in = new String[1];
        USER.set("req-1"); Runnable r = capturing(() -> { in[0] = USER.get(); }); USER.set("main-user"); r.run();   // captured as req-1, run by main as main-user
        System.out.println("   a restoring wrapper run directly: the task read " + in[0] + ", main reads " + USER.get());
        USER.set("req-3"); Runnable thrower = capturing(() -> { throw new IllegalStateException("boom"); }); USER.set("main-user");
        try { thrower.run(); } catch (IllegalStateException e) { }
        System.out.println("   a task that threw: main reads " + USER.get() + " (restored in finally)");
        CountDownLatch busy = new CountDownLatch(1), started = new CountDownLatch(1);
        ThreadPoolExecutor tpe = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(), new ThreadPoolExecutor.CallerRunsPolicy());
        tpe.execute(() -> { started.countDown(); try { busy.await(); } catch (InterruptedException e) { } });
        started.await(); Thread me = Thread.currentThread(); boolean[] onCaller = new boolean[1];
        USER.set("req-2"); Runnable task = clearing(() -> onCaller[0] = Thread.currentThread() == me); USER.set("main-user");
        tpe.execute(task);                                                      // the worker is busy and the queue holds nothing: CallerRunsPolicy runs it here
        System.out.println("   CallerRunsPolicy with a busy worker: the task ran on the caller's thread: " + onCaller[0] + "; after a clearing wrapper the caller reads " + USER.get());
        busy.countDown(); tpe.shutdown();

        System.out.println("6. CompletableFuture: an async stage runs on another thread");
        ExecutorService cfPool = Executors.newFixedThreadPool(2); USER.set("frank");
        String plain = CompletableFuture.supplyAsync(() -> String.valueOf(USER.get()), cfPool).get();
        String wrapped = CompletableFuture.supplyAsync(capturingSupplier(() -> String.valueOf(USER.get())), cfPool).get();
        String chained = CompletableFuture.supplyAsync(capturingSupplier(() -> USER.get()), cfPool).thenApplyAsync(x -> x + " -> " + USER.get(), cfPool).get();
        System.out.println("   supplyAsync reads: " + plain + "; with a capturing supplier: " + wrapped + "; a second async stage without one: " + chained);
        CountDownLatch hold = new CountDownLatch(1);
        CompletableFuture<String> first = CompletableFuture.supplyAsync(capturingSupplier(() -> { try { hold.await(); } catch (InterruptedException e) { } return USER.get(); }), cfPool);
        CompletableFuture<String> dependent = first.thenApply(x -> x + " -> " + USER.get() + " on " + (Thread.currentThread().getName().startsWith("pool") ? "the pool thread" : "another thread"));   // attached while the first stage is still blocked
        hold.countDown();
        System.out.println("   a thenApply attached before the stage completed runs where it completed, after the wrapper restored: " + dependent.get());
        cfPool.shutdown(); USER.remove();

        System.out.println("7. A dropped ThreadLocal's value stays reachable from the thread that set it");
        String reach = onThread(() -> {
            ThreadLocal<byte[]> tl = new ThreadLocal<>(); byte[] big = new byte[1 << 20]; tl.set(big);
            WeakReference<byte[]> val = new WeakReference<>(big); big = null; tl = null;    // only the thread's map refers to the value now
            for (int i = 0; i < 3; i++) { System.gc(); Thread.sleep(20); }
            return "after the ThreadLocal was dropped and System.gc() was called, the 1 MB value is still reachable: " + (val.get() != null);
        });
        System.out.println("   " + reach);

        System.out.println("8. Virtual threads: each has its own ThreadLocal values");
        int n = 10_000; AtomicInteger ok = new AtomicInteger(); inits.set(0);
        try (ExecutorService v = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) { int id = i; v.submit(() -> { WITH_INIT.get(); USER.set("u" + id); Thread.sleep(1); if (("u" + id).equals(USER.get())) ok.incrementAndGet(); return null; }); }
        }
        System.out.println("   " + n + " virtual threads set, slept and read back their own value: " + ok.get() + " correct; the initializer ran " + inits.get() + " times");
        ITL.set("grace");
        System.out.println("   a virtual thread inherits by default: " + virt(Thread.ofVirtual()) + "; with inheritInheritableThreadLocals(false): " + virt(Thread.ofVirtual().inheritInheritableThreadLocals(false)));

        System.out.println("9. A context map: copy it when you capture it");
        Map<String, String> mdc = new HashMap<>(Map.of("traceId", "t-1"));
        ExecutorService q = Executors.newSingleThreadExecutor(); CountDownLatch g2 = new CountDownLatch(1);
        q.submit(() -> { try { g2.await(); } catch (InterruptedException e) { } });
        Map<String, String> byRef = mdc, byCopy = Map.copyOf(mdc);
        Future<String> r1 = q.submit(() -> new TreeMap<>(byRef).toString()), r2 = q.submit(() -> new TreeMap<>(byCopy).toString());
        mdc.put("traceId", "t-2"); mdc.put("user", "heidi"); g2.countDown();
        System.out.println("   captured by reference: " + r1.get() + "; captured as a copy: " + r2.get());
        q.shutdown();
    }
    static String virt(Thread.Builder bld) throws InterruptedException { String[] r = new String[1]; Thread t = bld.start(() -> r[0] = ITL.get()); t.join(); return r[0]; }
}
```

Real output (JDK 21):

```text
1. ThreadLocal: one value per thread
   thread A sets alice and reads: alice
   thread B reads without setting: null
   main still reads: main-user
   withInitial: none, none; the initializer ran 2 times (once per thread that read it)
   after remove() main reads: null
2. A pooled thread keeps its ThreadLocal between tasks
   task 2 (a different request) reads: alice
   after a task that removes in finally, the next task reads: null
3. InheritableThreadLocal copies at thread creation, not at task submission
   first task (its worker is created now, from main): alice
   main switches to bob; the second task reads: alice
   a new thread created now reads: bob
   a child sets carol and reads carol; main still reads: bob
   a child adds to the inherited list: the parent's default copy [x, from-child], with childValue() copying [x]
4. Capturing the context at submit time
   main submitted as dave, dave, then erin; the worker saw: [captured: dave, not captured: null, captured: erin]
   the worker's own value afterwards: null
5. Restore, don't clear: when the task runs on the caller's thread
   a clearing wrapper run directly: main now reads null
   a restoring wrapper run directly: the task read req-1, main reads main-user
   a task that threw: main reads main-user (restored in finally)
   CallerRunsPolicy with a busy worker: the task ran on the caller's thread: true; after a clearing wrapper the caller reads null
6. CompletableFuture: an async stage runs on another thread
   supplyAsync reads: null; with a capturing supplier: frank; a second async stage without one: frank -> null
   a thenApply attached before the stage completed runs where it completed, after the wrapper restored: frank -> null on the pool thread
7. A dropped ThreadLocal's value stays reachable from the thread that set it
   after the ThreadLocal was dropped and System.gc() was called, the 1 MB value is still reachable: true
8. Virtual threads: each has its own ThreadLocal values
   10000 virtual threads set, slept and read back their own value: 10000 correct; the initializer ran 10000 times
   a virtual thread inherits by default: grace; with inheritInheritableThreadLocals(false): null
9. A context map: copy it when you capture it
   captured by reference: {traceId=t-2, user=heidi}; captured as a copy: {traceId=t-1}
```

What the output shows:
- **Sections 1 and 2:** the value lives on the thread. On a pool thread, task 2 (a different request) read `alice`, which task 1 had left there. This is how one user sees another user's data, or a tenant filter applies the wrong tenant. `remove()` in `finally` is the fix for anything you set.
- **Section 3:** `InheritableThreadLocal` is copied when a thread is **created**. Pool workers are created once, by whichever thread submitted first, so they keep that thread's value forever: the second task read `alice` although main had switched to `bob`. Never rely on it with pools. Also, the copy is shallow by default: a child's change to an inherited mutable object shows up in the parent.
- **Section 4:** capture at submit time. The wrapper reads the context when the task is **created** (on the submitting thread) and sets it when the task **runs** (on the worker). Queued tasks then see their own submitter's context, not the latest one.
- **Section 5:** restore, don't clear. A task can run on the caller's own thread: a direct executor, `CallerRunsPolicy` when the pool is full, `ForkJoinPool` work done by a joining thread, or a `CompletableFuture` stage that was already complete. A wrapper that calls `remove()` in `finally` then wipes the caller's own context. Save the previous value and put it back.
- **Section 6:** `CompletableFuture` doesn't propagate `ThreadLocal`s. Each async stage needs its own wrapper. A non-async stage attached before completion runs on the completing thread **after** the wrapped supplier has returned, so it sees that thread's own context (`null`), not the captured one.
- **Section 7:** the leak. The map's key is weak but the value is strong, so a dropped `ThreadLocal` doesn't free its value. The value stays until the thread uses its map again and happens to clean that entry, or until the thread dies, and pool threads live as long as the application.
- **Section 8:** virtual threads are threads, so `ThreadLocal`s work on them, one copy per virtual thread. With a thread per task there is nothing to leak into the next request. But a per-thread cache (one buffer per thread) becomes one buffer per task: the initializer ran 10,000 times.
- **Section 9:** capture a **copy** of a mutable context map. A reference captured at submit time shows later changes (`t-2`, `heidi`), which belong to a different moment, or to a different request.

## 4. What thread-local context costs (timed)
> **In one line:** reading it is cheap, propagating it is lost in the noise, and forgetting `remove()` costs real memory.
>
> **Picture:** the hotel's bill: a key costs nothing, moving a guest's things costs little, and abandoned luggage fills the storeroom.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class CtxBench {                                                         // what thread-local context costs: a read, a wrapped task, and a leak
    static final ThreadLocal<Integer> TL = ThreadLocal.withInitial(() -> 7);
    static final ThreadLocal<String> A = new ThreadLocal<>(), B = new ThreadLocal<>(), C = new ThreadLocal<>();
    static volatile Integer field = 7; static volatile long sink;   // volatile, so the JIT can't hoist the read out of the loop (a plain static field read measured 0.00 to 0.01 ns: hoisted)
    static Runnable wrap(Runnable r) {                                          // capture three values at submit, restore the worker's own afterwards
        String a = A.get(), b = B.get(), c = C.get();
        return () -> { String pa = A.get(), pb = B.get(), pc = C.get(); A.set(a); B.set(b); C.set(c);
            try { r.run(); } finally { A.set(pa); B.set(pb); C.set(pc); } };
    }
    static double reads(boolean tl, int n) { long s = 0, t0 = System.nanoTime(); for (int i = 0; i < n; i++) s += tl ? TL.get() : field; sink = s; return (System.nanoTime() - t0) / (double) n; }
    static double tasks(boolean wrapped, int n) throws Exception {
        ExecutorService p = Executors.newFixedThreadPool(4); AtomicLong done = new AtomicLong(); A.set("req"); B.set("user"); C.set("tenant");
        long t0 = System.nanoTime(); CountDownLatch all = new CountDownLatch(n);
        for (int i = 0; i < n; i++) { Runnable r = () -> { done.incrementAndGet(); all.countDown(); }; p.execute(wrapped ? wrap(r) : r); }
        all.await(); double ns = (System.nanoTime() - t0) / (double) n; p.shutdown(); p.awaitTermination(10, TimeUnit.SECONDS);
        if (done.get() != n) throw new AssertionError(); return ns;
    }
    static long used() throws InterruptedException { Runtime rt = Runtime.getRuntime(); for (int i = 0; i < 3; i++) { System.gc(); Thread.sleep(50); } return rt.totalMemory() - rt.freeMemory(); }
    static double leak(boolean remove, int n) throws Exception {               // n tasks on one pooled thread, each with its own new ThreadLocal holding 10 KB
        ExecutorService one = Executors.newSingleThreadExecutor(); one.submit(() -> { }).get(); long before = used();
        for (int i = 0; i < n; i++) one.submit(() -> { ThreadLocal<byte[]> t = new ThreadLocal<>(); t.set(new byte[10_240]); if (remove) t.remove(); }).get();
        double mb = (used() - before) / 1048576.0; one.shutdown(); one.awaitTermination(10, TimeUnit.SECONDS); return mb;
    }
    public static void main(String[] args) throws Exception {
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            double f = reads(false, 200_000_000), t = reads(true, 200_000_000);
            double raw = Double.MAX_VALUE, wr = Double.MAX_VALUE;
            for (int k = 0; k < 3; k++) { raw = Math.min(raw, tasks(false, 200_000)); wr = Math.min(wr, tasks(true, 200_000)); }   // alternate, keep the best of 3 each
            double lk = leak(false, 5_000), rm = leak(true, 5_000);
            if (round == 0) continue;
            System.out.printf("reading a volatile static field:  %.2f ns per read%n", f);
            System.out.printf("reading a ThreadLocal (get()):    %.2f ns per read%n", t);
            System.out.printf("200,000 tasks on 4 threads, plain (best of 3):              %.2f us per task%n", raw / 1e3);
            System.out.printf("200,000 tasks, capturing and restoring 3 values (best of 3): %.2f us per task%n", wr / 1e3);
            System.out.printf("5,000 tasks on one thread, each a new 10 KB ThreadLocal, no remove(): %.1f MB still used after GC%n", lk);
            System.out.printf("the same with remove() in each task:                                  %.1f MB still used after GC%n", rm);
        }
    }
}
```

Real output (JDK 21):

```text
reading a volatile static field:  0.26 ns per read
reading a ThreadLocal (get()):    1.01 ns per read
200,000 tasks on 4 threads, plain (best of 3):              0.19 us per task
200,000 tasks, capturing and restoring 3 values (best of 3): 0.21 us per task
5,000 tasks on one thread, each a new 10 KB ThreadLocal, no remove(): 24.2 MB still used after GC
the same with remove() in each task:                                  0.0 MB still used after GC
```

Over 7 runs:
- **A read:** `ThreadLocal.get()` took 1.01–1.22 ns against 0.26–0.43 ns for a volatile field read, at least 2 times as long, and still about a nanosecond. It is a hash lookup in the current thread's map. Nobody should avoid `ThreadLocal` for speed, but a hot loop can read it once into a local variable.
- **A wrapped task:** 200,000 tasks took 0.18–0.20 µs each plain and 0.16–0.22 µs each when capturing and restoring 3 values. The two ranges overlap: queueing and handing a task to a worker cost more than six `get`/`set` calls, so this measurement can't separate the wrapping cost from noise.
- **A leak:** 5,000 tasks on one pooled thread each set a new `ThreadLocal` holding 10 KB and didn't remove it. That is 50 MB in all, and 24–40 MB was still in use after GC; with `remove()`, 0.0 MB. It is less than 50 MB because, as I know the JDK code, a `set` on that thread cleans some stale entries once a GC has collected their keys, so how much stays depends on when GC ran during the loop. That is why the number varied between runs. The usual real-world form is a library that creates a `ThreadLocal` per object instead of a `static final` one, or values that drag a whole web-app class loader along on redeploy.

## 5. Patterns in production practice
> **In one line:** set context at the edge, read it deep down, carry it explicitly across threads, and clean up in `finally`.
>
> **Picture:** the hotel's procedure card for the front desk.

- **Set at the entry point, clear in `finally`:** a servlet filter or interceptor sets user, tenant and trace id at the start of a request and removes them in `finally`. Spring's `RequestContextHolder`, `SecurityContextHolder` and transaction synchronisation are `ThreadLocal`s managed this way, as I know them.
- **Wrap executors, not tasks:** decorate the `Executor` (or use a `TaskDecorator` in Spring, as I know it) so every submitted task captures and restores the context, and nobody can forget it.
- **Use the tracing library's propagation:** OpenTelemetry's `Context.current().wrap(runnable)` and `Context.taskWrapping(executor)`, and gRPC's `Context`, do exactly the capture-restore dance, as I know them. Logback's MDC has `getCopyOfContextMap()` and `setContextMap()` for the same purpose.
- **Prefer explicit parameters for business data.** Pass the tenant or user as an argument where you can; keep `ThreadLocal` for cross-cutting data (tracing, logging, security) that you don't want in every signature.
- **`static final` `ThreadLocal`s only.** One key per kind of data; never one per object.
- **With virtual threads:** keep request context in `ThreadLocal` (it works); drop per-thread caches of expensive objects (they become per-task); look at `ScopedValue` once it is final in your JDK.

## 6. Java built-ins used today, explained
> **In one line:** the classes and methods in the programs.
>
> **Picture:** the label on each key and safe.

| Built-in | What it does | Note |
|---|---|---|
| `ThreadLocal.withInitial(supplier)` | a per-thread value, created on first `get` per thread | the supplier runs once per thread |
| `get()`, `set(v)`, `remove()` | read, write and delete the current thread's value | `remove` in `finally` |
| `InheritableThreadLocal` | copied to child threads at creation | not at task submission |
| `childValue(parent)` | what the child gets | override to copy mutable values |
| `Executors.newSingleThreadExecutor()` | one worker, tasks in order | makes "the next task" well defined |
| `ThreadPoolExecutor.CallerRunsPolicy` | runs a rejected task on the submitting thread | the caller's context is at stake |
| `SynchronousQueue` | a queue with no capacity | with a busy worker, every submission is rejected |
| `CompletableFuture.supplyAsync(s, executor)` | runs `s` on the executor | no context propagation |
| `thenApply` / `thenApplyAsync` | a dependent stage, on the completing thread / on an executor | `thenApply` may also run on the caller if already complete |
| `Executors.newVirtualThreadPerTaskExecutor()` | a new virtual thread per task | `close()` waits for all tasks |
| `Thread.ofVirtual().inheritInheritableThreadLocals(false)` | a builder that skips the copy | also on `Thread.ofPlatform()` |
| `Map.copyOf(map)` | an immutable copy | a snapshot for capture |
| `WeakReference.get()` | `null` once the object has been collected | used to test reachability |

## 7. Common mistakes
> **In one line:** the bugs that come with thread-local context.
>
> **Picture:** the incident reports in the hotel manager's drawer.

1. **`set` without `remove` on a pooled thread:** the next request inherits the value (section 2).
2. **`remove` outside `finally`:** an exception skips it.
3. **Expecting `ThreadLocal` values in an async task:** executors, `CompletableFuture`, parallel streams and `@Async` methods run elsewhere.
4. **`InheritableThreadLocal` with a pool:** workers keep the creator's value forever (section 3).
5. **Capturing at run time** (reading the context inside the task): it reads the worker's value, not the submitter's.
6. **Clearing instead of restoring** in a wrapper: wipes the caller's context under `CallerRunsPolicy` or a direct executor (section 5).
7. **Capturing a mutable map by reference:** the task sees later changes (section 9).
8. **A wrapped async stage followed by unwrapped `thenApply` stages** that expect the context (section 6).
9. **A `ThreadLocal` per instance** (not `static final`): every object adds an entry to every thread that touched it; the values leak.
10. **Large values in a per-thread cache on a big pool, or on virtual threads:** one copy per thread, or per task.
11. **Holding application objects in a `ThreadLocal` of a container thread:** on redeploy the old class loader can't be collected (Tomcat logs a warning for this, as I know it).
12. **Using a `ThreadLocal` to pass business parameters** that a method argument would make explicit and testable.

## 8. Every-corner checklist
> **In one line:** what to check before trusting request context.
>
> **Picture:** the housekeeping list for every room.

- [ ] Every `set` has a `remove` in `finally` at the same level.
- [ ] Every executor that runs request work is wrapped to capture and restore the context.
- [ ] Wrappers restore the previous value (not `remove`), and do it in `finally`.
- [ ] Each async stage that needs the context has it (or reads it from an argument).
- [ ] Mutable context (MDC maps, baggage) is copied at capture.
- [ ] No `InheritableThreadLocal` is relied on across pools.
- [ ] `ThreadLocal`s are `static final`; values are small.
- [ ] Per-thread caches are reviewed for virtual threads.
- [ ] Tests run two requests on one pooled thread and check that the second sees nothing of the first.
- [ ] Logs from async work still carry the trace id.

## 9. Interview questions with answers
> **In one line:** the questions on thread-local state and how to answer them.
>
> **Picture:** the hotel manager's job interview.

1. **What is a `ThreadLocal`?** A variable with one value per thread, stored in the thread's own map; no locking, no sharing.
2. **When would you use one?** For cross-cutting request context (user, tenant, trace id, transaction, locale) and per-thread caches of non-thread-safe objects; not for business parameters.
3. **Why can user A see user B's data?** A pooled thread kept a value that a previous request set and didn't remove; clear in `finally`.
4. **How do you pass context to an async task?** Capture it when submitting, set it in the task, restore the previous value in `finally`; wrap the executor so it happens for every task.
5. **Why restore instead of clear?** The task may run on the caller's thread (`CallerRunsPolicy`, a direct executor, an already-completed future), and clearing would wipe the caller's own context.
6. **Does `InheritableThreadLocal` solve propagation?** Only for threads created by the request; pool workers are created once and keep their creator's value.
7. **Do `ThreadLocal`s leak memory?** The key is weak but the value is strong, so a value stays while the thread lives unless removed; with pools that is forever. Here 5,000 forgotten 10 KB values kept 24–40 MB.
8. **Is `ThreadLocal.get()` slow?** About 1.01–1.22 ns here: a hash lookup; fine unless in a tight loop.
9. **How do `ThreadLocal`s behave with virtual threads?** They work, one copy per virtual thread; per-thread caches become per-task; request context leaks less because threads aren't reused.
10. **What is `ScopedValue`?** An immutable value bound for the duration of a call and visible to child tasks in structured concurrency, without `set`/`remove` and without leaks; a preview in JDK 21.
11. **How does MDC get into async logs?** Copy the MDC map at submit (`getCopyOfContextMap`) and set it in the task, then restore; or use a context-propagating executor.
12. **Why does a `thenApply` after a wrapped `supplyAsync` lose the context?** It runs on the thread that completed the stage, after the wrapper has already restored that thread's own value.

## 10. Scenario-based questions
> **In one line:** production symptoms and the thread-local cause behind them.
>
> **Picture:** the incident tickets on the front desk.

1. **Rarely, a user sees another user's order list.** A user id in a `ThreadLocal` that isn't removed when the request ends, read by the next request on that pooled thread before it is set; remove in `finally` and set at the very start.
2. **Logs from background tasks have no trace id.** The executor doesn't propagate MDC; wrap it to copy the context.
3. **After a traffic spike, the logged user on some requests is the API caller itself, then empty.** `CallerRunsPolicy` ran tasks on the request thread, and the wrapper cleared the context; restore instead.
4. **Heap grows after every redeploy until `OutOfMemoryError: Metaspace`.** Application objects held in `ThreadLocal`s of container threads keep the old class loader; remove them, or don't store app classes in container threads.
5. **Memory use doubled after moving to virtual threads.** A per-thread cache of large buffers became one per task; use a shared pool of buffers.
6. **The tenant filter applied the wrong tenant in an async job.** The job ran on a worker that had inherited (or kept) another tenant's context; pass the tenant explicitly, or capture and restore it.

## 11. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the card.
>
> **Picture:** the homework and the pocket card.

- **Practice:** [Day 70 practice problems](day-70-practice-problems.md): 12 problems that model thread-local context step by step (cleanup in `finally` on a pool, `InheritableThreadLocal` copies, capture at submit, restore under `CallerRunsPolicy`, MDC snapshots, stale entries and leaks, deadline propagation, scoped bindings, initializer counts on pools and virtual threads, a `CompletableFuture` chain, lazily created pool workers, and a leak detector).
- **Quick revision:**
  - `ThreadLocal` = one value per thread; pools reuse threads.
  - `set` → `remove` in `finally`.
  - Capture at submit, restore (not clear) at run.
  - `InheritableThreadLocal` copies at thread creation only.
  - Async stages run elsewhere; wrap each one.
  - Weak key, strong value: forgotten values live as long as the thread.
  - Virtual threads: context works; per-thread caches become per-task.
