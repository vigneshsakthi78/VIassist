# Day 48: Concurrency Basics (threads, synchronized, volatile, atomics, ExecutorService, ConcurrentHashMap internals)

## 1. Simple explanation
> **In one line:** concurrency means several threads running at the same time inside one program, and the whole difficulty is that when they share data, they can step on each other's toes (races), not see each other's changes (visibility), or wait for each other forever (deadlock).
>
> **Picture:** a restaurant kitchen. Each cook is a **thread**; the shared fridge, stove and order board are **shared memory**. Two cooks grabbing the last egg at once is a **race**. A cook who keeps reading an old copy of the order board is a **visibility** bug. Two cooks each holding one pan and waiting for the other's pan is a **deadlock**. The rules of the kitchen (one person at the stove at a time, shout when you update the board) are `synchronized`, `volatile` and the concurrent classes.

```java
Thread t = new Thread(() -> System.out.println("hello from " + Thread.currentThread().getName())); // a task for a new thread
t.start();                                          // a NEW thread runs the lambda; main continues at once
t.join();                                           // main waits until t has finished

ExecutorService pool = Executors.newFixedThreadPool(4);        // in real code: reuse a pool of threads
Future<Integer> f = pool.submit(() -> 6 * 7);                  // hand over a task that returns a value
System.out.println(f.get());                                   // wait for it: 42
pool.shutdown();                                               // let the pool's threads finish and exit
```

| Idea | What it is | Example |
|---|---|---|
| **Thread** | An independent path of execution with its own call stack | `new Thread(runnable).start()` |
| **Shared state** | Data more than one thread can read and write | a static counter, a shared `HashMap` |
| **Race condition** | The result depends on how threads happen to interleave | `count++` from two threads loses updates |
| **Lock / monitor** | Only one thread at a time may hold it | `synchronized (lock) { ... }` |
| **Visibility** | Whether one thread's write is seen by another | `volatile boolean running` |
| **Thread pool** | A set of reusable threads fed from a task queue | `ExecutorService` |
| **Concurrent collection** | A collection built for many threads at once | `ConcurrentHashMap`, `CopyOnWriteArrayList` |

Where you meet it at work: every web server handles requests on many threads at once (your Spring beans are shared by all of them!), background jobs and schedulers, caches, parallel calls to other services, message consumers, and parallel streams (Day 46). Interviews always ask about it, because concurrency bugs are rare in tests and expensive in production.

## 2. Key definitions
> **In one line:** the words used when talking about concurrency, each with a plain meaning and an example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Process vs thread** | A process is a running program with its own memory; threads are workers **inside** it sharing that memory | one JVM = one process, many threads |
| **Concurrency vs parallelism** | Concurrency: many tasks in progress (maybe interleaved on one core). Parallelism: literally at the same instant on several cores | a 1-core server is concurrent, not parallel |
| **Atomic** | Happens as one indivisible step; nobody can see it half done | `AtomicInteger.incrementAndGet()` |
| **Critical section** | Code that touches shared state and must not run in two threads at once | the body of a `synchronized` block |
| **Race condition** | A bug where the outcome depends on timing | check-then-act: `if (!map.containsKey(k)) map.put(k, v)` |
| **Data race** | Two threads access the same variable, at least one writes, with no synchronisation | a plain `int counter` |
| **Intrinsic lock (monitor)** | The lock every Java object has, used by `synchronized` | `synchronized (this)` |
| **Reentrant** | A thread that holds a lock can take it again without blocking itself | a synchronized method calling another one |
| **Happens-before** | The Java Memory Model's rule for "this write is guaranteed visible to that read" | unlock → later lock of the same monitor |
| **volatile** | A field whose every write is seen by later reads in other threads, and which is never reordered with the code around it (the CPU still uses its caches; the JVM adds the needed barriers) | `volatile boolean stop` |
| **CAS (compare-and-set)** | A CPU instruction: "set to new value only if it is still the old value"; the base of lock-free code | `atomic.compareAndSet(5, 6)` |
| **Deadlock** | Threads each waiting for a lock another one holds, forever | A holds L1 wants L2; B holds L2 wants L1 |
| **Thread-safe** | Works correctly when used from many threads without extra locking by the caller | `ConcurrentHashMap`, immutable objects |
| **ExecutorService** | A thread pool you submit tasks to | `Executors.newFixedThreadPool(8)` |
| **Future** | A handle to a result that may not be ready yet | `future.get()` |
| **Virtual thread** (Java 21) | A very cheap thread managed by the JVM, ideal for blocking I/O tasks | `Executors.newVirtualThreadPerTaskExecutor()` |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Task** | A piece of work you hand to a thread | `() -> sendEmail()` |
| **Runnable / Callable** | A task with no result / a task that returns a result and may throw checked exceptions | `Runnable r = () -> log();` / `Callable<Integer> c = () -> 42;` |
| **Interleave** | Two threads' steps mixed together in some order you don't control | A reads, B reads, A writes, B writes |
| **Contention** | Many threads wanting the same lock or variable at once | 8 threads hammering one `AtomicInteger` |
| **Block / blocked** | Stop and wait until something becomes free | waiting to enter a `synchronized` block |
| **Spin** | Keep looping and checking instead of sleeping | `while (!stop) {}` |
| **Hoist** | The JIT moving a read out of a loop because it thinks the value never changes | reading `stop` once, before the loop |
| **Memory barrier (fence)** | A CPU instruction that stops reads/writes from moving past it | what a `volatile` write adds |
| **Publish** | Make an object reachable by other threads | storing it in a shared field |
| **Interrupt** | A polite "please stop" flag set on a thread | `t.interrupt()` |
| **Daemon thread** | A background thread that does not keep the JVM alive | `t.setDaemon(true)`; all virtual threads |
| **Carrier thread** | The real OS thread a virtual thread runs on for a while | a ForkJoinPool worker |
| **Back-pressure** | Slowing down whoever sends work when the workers are full | `CallerRunsPolicy` |
| **Rejection policy** | What a pool does with a task it has no room for | `AbortPolicy` throws `RejectedExecutionException` |
| **Bin** | One slot of a hash table's array, holding a list or tree of entries | `table[5]` |
| **ForwardingNode** | A marker left in a bin that was already moved to the new table during a resize | readers follow it to the new table |
| **Counter cell** | One of several small counters that are added up for the total | `LongAdder`, CHM's size |
| **Semaphore** | A box of permits: take one to enter, give it back when done | at most 3 downloads at once |
| **Latch** | A gate that opens once a count reaches zero, and stays open | `CountDownLatch` to start threads together |
| **Stress test** | Running code with many threads many times to shake out races | 8 threads × 1,000,000 increments |
| **Weakly consistent** | An iterator that never throws on changes but may or may not show them | `ConcurrentHashMap.keySet()` |

## 3. Threads: create, start, join, states
> **In one line:** you give a thread a task (a `Runnable` lambda), `start()` it so it runs in parallel, and `join()` it to wait for it; along the way it moves through six states.
>
> **Picture:** hiring a temporary cook. `new Thread(task)` is signing the contract (NEW), `start()` is the first day at work (RUNNABLE), waiting for the stove is BLOCKED, waiting to be called is WAITING / TIMED_WAITING, and going home for good is TERMINATED.

```java
Runnable task = () -> System.out.println("working on " + Thread.currentThread().getName()); // what to do
Thread t = new Thread(task, "worker-1");      // a thread object (NEW): nothing runs yet
t.setDaemon(false);                           // daemon threads don't keep the JVM alive; normal ones do
t.start();                                    // creates the OS thread and calls run() ON IT
t.join();                                     // wait until it finishes (join(ms) waits at most ms)
// t.run();                                   // a plain method call: runs on the CURRENT thread, no new thread
// t.start();                                 // a second start(): IllegalThreadStateException
```

| State | Meaning | How you get there |
|---|---|---|
| `NEW` | created, not started | `new Thread(...)` |
| `RUNNABLE` | running or ready to run (the OS decides) | `start()` |
| `BLOCKED` | waiting to **enter** a `synchronized` block another thread holds | contention on a monitor |
| `WAITING` | waiting with no timeout to be woken | `join()`, `lock.wait()`, `LockSupport.park()` |
| `TIMED_WAITING` | waiting with a timeout | `Thread.sleep(ms)`, `join(ms)`, `wait(ms)` |
| `TERMINATED` | `run()` finished (normally or with an exception) | the end |

(All six were observed on JDK 21 by the program in section 10.)

**Corners:**
- **`start()` vs `run()`:** only `start()` creates a new thread. Calling `run()` executes the task on the caller (the program prints "run on main").
- **A thread can be started only once.** Create a new `Thread` (or better, use a pool).
- **Interrupting** is a polite request: `t.interrupt()` sets a flag; blocking methods (`sleep`, `wait`, `join`, `BlockingQueue.take`) throw `InterruptedException` and clear it. Catch it and either rethrow or call `Thread.currentThread().interrupt()` (Day 42's weak spot).
- **Uncaught exceptions** end only that thread; the JVM prints the stack trace and keeps running.
- **Virtual threads (Java 21):** `Thread.ofVirtual().start(task)` or `Executors.newVirtualThreadPerTaskExecutor()`. They are cheap enough to create one per task (millions), and blocking I/O doesn't waste an OS thread. They don't make CPU-bound code faster, and the same locking rules apply.

## 4. The three dangers: atomicity, visibility, ordering
> **In one line:** shared data goes wrong in three ways: a "single" step like `count++` is really three steps that can interleave (atomicity), a thread may keep using a stale cached value (visibility), and the compiler or CPU may reorder instructions (ordering).
>
> **Picture:** two cashiers updating the same paper ledger. Each reads the total, adds their sale in their head, and writes the new total. If both read 100 before either writes, one sale vanishes.

`count++` compiles to three steps: **read** count, **add** 1, **write** count back.

**Dry run: two threads run `count++` once each, starting from count = 5**

| Time | Thread A | Thread B | `count` in memory |
|---|---|---|---|
| 1 | read 5 | | 5 |
| 2 | | read 5 | 5 |
| 3 | add → 6 | | 5 |
| 4 | | add → 6 | 5 |
| 5 | write 6 | | 6 |
| 6 | | write 6 | **6** (should be 7: one update lost) |

The section 10 program does this 2 × 1,000,000 times, and the plain counter ends below 2,000,000 (the exact number changes every run).

**Visibility:** each core has caches and the JIT may keep a field in a register. Without a happens-before relationship, a thread may **never** see another thread's write. The classic: `while (!stop) {}` where `stop` is a plain `boolean` set by another thread. The JIT can hoist the read out of the loop, and the loop never ends (shown in section 10).

**Ordering:** the compiler and CPU may reorder independent writes. Another thread can then see `ready == true` before it sees `data = 42`, if neither is protected. That's why the unsafe double-checked locking idiom (without `volatile`) can hand out a half-built object.

**The cure for all three is the same idea:** create a happens-before edge. The rules you need:
1. **Monitor lock:** an unlock of a monitor happens-before every later lock of the **same** monitor.
2. **volatile:** a write to a volatile field happens-before every later read of that field.
3. **Thread start/join:** everything before `t.start()` is visible in t; everything t did is visible after `t.join()` returns.
4. **final fields:** visible once the constructor finishes, if `this` didn't escape (Day 47).
5. **Concurrent library classes:** putting into a `ConcurrentHashMap`/`BlockingQueue` or completing a `Future` happens-before the matching get/take.

## 5. synchronized: one thread at a time
> **In one line:** `synchronized` makes a block run under an object's lock, so only one thread at a time executes it (atomicity), and everything written before the unlock is visible to the next thread that takes the lock (visibility).
>
> **Picture:** the key to the single kitchen stove. Whoever holds the key cooks; others queue at the door (BLOCKED). When you hand the key over, the next cook also sees everything you left on the stove.

```java
class Counter {  // a counter that is safe to share
    private int count;                                     // shared state, guarded by "this"
    public synchronized void increment() { count++; }      // locks "this" for the whole method
    public synchronized int get() { return count; }        // READS must lock too, or they may see stale values
}
class Registry {  // a registry guarded by a private lock
    private static final Map<String, String> MAP = new HashMap<>(); // guarded by LOCK
    private static final Object LOCK = new Object();       // a private lock object: no outsider can lock it
    static void register(String k, String v) {  // adds k only if it is new
        synchronized (LOCK) {                              // a block: lock only what's needed
            if (!MAP.containsKey(k)) MAP.put(k, v);        // check-then-act is now atomic
        }
    }
    static synchronized void reset() { MAP.clear(); }      // static synchronized locks Registry.class, a DIFFERENT lock than LOCK!
}
```

**What gets locked:**

| Code | Lock used |
|---|---|
| `synchronized void m()` | `this` (the instance) |
| `static synchronized void m()` | the `Class` object (`Counter.class`) |
| `synchronized (obj) { ... }` | `obj` |

**Corners:**
- Two threads only exclude each other if they lock the **same** object. Instance methods on two different instances don't block each other; `static synchronized` and instance `synchronized` don't block each other either.
- **Reentrant:** a synchronized method can call another synchronized method on the same object without deadlocking itself.
- An exception thrown inside the block **releases** the lock (javac adds a handler, like `finally`, Day 42).
- Don't lock on `String` literals or boxed `Integer`s (shared, cached instances, Day 47) or on publicly reachable objects; use a `private final Object lock`.
- `ReentrantLock` (java.util.concurrent.locks) does the same with extras: `tryLock(timeout)`, interruptible waiting, fairness, several `Condition`s. Always `unlock()` in `finally`.

**Deadlock:** two threads take two locks in opposite orders.

**Dry run: a deadlock between worker-1 and worker-2**

| Time | worker-1 | worker-2 | Holds A | Holds B |
|---|---|---|---|---|
| 1 | locks A | | worker-1 | – |
| 2 | | locks B | worker-1 | worker-2 |
| 3 | wants B: **BLOCKED** | | worker-1 | worker-2 |
| 4 | | wants A: **BLOCKED** | worker-1 | worker-2 |
| 5… | waits forever | waits forever | | |

The four conditions (all must hold): mutual exclusion, hold-and-wait, no preemption, circular wait. **Fix:** break circular wait. Always take locks in one global order (for example by account id), or use `tryLock` with a timeout and back off. Find deadlocks with `jstack <pid>` (it prints "Found one Java-level deadlock") or `ThreadMXBean.findDeadlockedThreads()`, which the section 10 program uses.

## 6. volatile: visibility without locking
> **In one line:** `volatile` guarantees that every read sees the latest write and that writes before it aren't reordered after it, but it does **not** make compound actions like `count++` atomic.
>
> **Picture:** a public whiteboard instead of private notebooks: everyone reads the same board, always the latest version. But if two people both read "5" and both write "6", the board still ends up wrong.

```java
class Worker implements Runnable {  // a loop that another thread can stop
    private volatile boolean running = true;               // written by one thread, read by another
    public void run() { while (running) { doWork(); } }    // sees the change promptly
    public void stop() { running = false; }                // called from another thread
}

class Config {                                             // safe lazy initialisation: double-checked locking
    private static volatile Config instance;               // volatile is REQUIRED here
    static Config get() {  // returns the one shared Config, building it on first use
        Config c = instance;                               // one volatile read on the fast path
        if (c == null) {                                   // first check, no lock
            synchronized (Config.class) {                  // only the first callers pay for the lock
                c = instance;                              // second check, under the lock
                if (c == null) instance = c = new Config(); // the volatile write publishes a fully built object
            }
        }
        return c;                                          // never a half-constructed Config
    }
}
```
(For singletons, the "holder class" idiom `static class Holder { static final Config I = new Config(); }` is simpler: class initialisation is already thread-safe and lazy.)

| Need | `volatile` | `synchronized` | `AtomicInteger` |
|---|---|---|---|
| Visibility | yes | yes | yes |
| Atomic `x++` / check-then-act | **no** | yes | yes (single variable) |
| Several variables updated together | no | yes | no (unless wrapped in one object) |
| Blocking | never | threads may block | never (CAS retry loop) |
| Typical use | flags, publishing an immutable object | compound invariants | counters, sequence numbers |

The section 10 program shows a `volatile int` incremented by two threads also losing updates.

## 7. Atomic classes and CAS
> **In one line:** `AtomicInteger`, `AtomicLong`, `AtomicReference` and friends update a single variable atomically without locks, using the CPU's compare-and-set instruction in a retry loop.
>
> **Picture:** updating a shared scoreboard with a rule: "write 7 only if it still says 6". If someone changed it meanwhile, read the new value and try again.

```java
AtomicInteger hits = new AtomicInteger();                  // starts at 0
hits.incrementAndGet();                                    // atomic ++, returns the new value
hits.addAndGet(5);                                         // atomic += 5
hits.updateAndGet(x -> Math.max(x, 10));                   // atomic read-modify-write with a function (must be side-effect free: it may retry)
boolean won = hits.compareAndSet(16, 0);                   // set to 0 only if it is 16 right now
LongAdder requests = new LongAdder();                      // for very hot counters: spreads updates over cells
requests.increment();                                      // cheap even with many threads
long total = requests.sum();                               // adds the cells (not an atomic snapshot)
```

**What `incrementAndGet` does (a CAS loop):**
```java
int incrementAndGet(AtomicInteger a) {                     // the idea behind the JDK method
    while (true) {                                         // retry until we win
        int old = a.get();                                 // 1. read the current value
        int next = old + 1;                                // 2. compute the new one
        if (a.compareAndSet(old, next)) return next;       // 3. write ONLY if nobody changed it meanwhile
    }                                                      // someone did: loop and try again
}
```

**Dry run: two threads increment from 5 with CAS**

| Step | Thread A | Thread B | Value |
|---|---|---|---|
| 1 | reads 5 | reads 5 | 5 |
| 2 | CAS(5 → 6) **succeeds** | | 6 |
| 3 | | CAS(5 → 6) **fails** (value is 6) | 6 |
| 4 | | rereads 6, CAS(6 → 7) succeeds | **7** (nothing lost) |

Under heavy contention, many threads keep failing and retrying on the same variable; `LongAdder` avoids that by giving threads separate cells and summing them on read (`ConcurrentHashMap`'s size counter uses the same trick, section 9).

## 8. ExecutorService: thread pools, Future, and shutting down
> **In one line:** instead of creating a thread per task, submit tasks to an `ExecutorService`, a pool of reusable threads fed by a queue; you get a `Future` back for each result, and you must `shutdown()` the pool when done.
>
> **Picture:** a taxi rank. Instead of buying a car for every trip (a new thread), passengers (tasks) queue at the rank and the next free taxi (pool thread) takes them. The receipt you get (Future) lets you collect the result later.

Why pools: creating a platform thread costs about a megabyte of stack reserve and an OS call; thousands of threads waste memory and time on context switches; a pool caps concurrency and reuses threads.

```java
ExecutorService pool = Executors.newFixedThreadPool(4);           // 4 threads, an unbounded queue
Future<Integer> f = pool.submit(() -> compute());                 // Callable: returns a value, may throw checked exceptions
pool.execute(() -> log("fire and forget"));                       // Runnable, no Future: an exception goes to the thread's handler
Integer r = f.get(2, TimeUnit.SECONDS);                           // wait at most 2 s (TimeoutException otherwise)
List<Future<Integer>> all = pool.invokeAll(List.of(() -> 1, () -> 2, () -> 3)); // run all, wait for all
Integer fastest = pool.invokeAny(List.of(() -> slow(), () -> fast())); // the first to succeed; others are cancelled
pool.shutdown();                                                  // no new tasks; queued ones still run
if (!pool.awaitTermination(30, TimeUnit.SECONDS))                 // wait for them
    pool.shutdownNow();                                           // then interrupt whatever is still running

try (ExecutorService vt = Executors.newVirtualThreadPerTaskExecutor()) { // Java 21: one virtual thread per task
    vt.submit(() -> callRemoteService());                         // great for blocking I/O
}                                                                 // close() waits for the tasks (ExecutorService is AutoCloseable since Java 19)
```

| Factory | Threads | Queue | Use for | Watch out |
|---|---|---|---|---|
| `newFixedThreadPool(n)` | exactly n | unbounded `LinkedBlockingQueue` | steady CPU-bound work | the queue can grow until OutOfMemoryError |
| `newCachedThreadPool()` | 0 … unlimited, idle ones die after 60 s | none (`SynchronousQueue`) | many short tasks | a burst can create thousands of threads |
| `newSingleThreadExecutor()` | 1 | unbounded | tasks that must run in order | |
| `newScheduledThreadPool(n)` | n | delay queue | `schedule`, `scheduleAtFixedRate` | an exception cancels a periodic task silently |
| `newVirtualThreadPerTaskExecutor()` | a new virtual thread per task | none | blocking I/O, many tasks | not for CPU-bound speed-ups |
| `new ThreadPoolExecutor(core, max, keepAlive, unit, queue, factory, handler)` | your choice | your choice | production code | understand the rules below |

**How `ThreadPoolExecutor` decides, for each new task:** (1) fewer than `core` threads → start a new thread; (2) otherwise put it in the queue; (3) queue full → start a thread up to `max`; (4) still no room → the **rejection handler** (`AbortPolicy` throws `RejectedExecutionException`; `CallerRunsPolicy` makes the submitting thread run it, which slows submitters down: natural back-pressure). Note the surprise: with an unbounded queue, step 3 never happens, so `max` is ignored.

**Sizing rule of thumb:** CPU-bound work: about the number of cores (`Runtime.getRuntime().availableProcessors()`). I/O-bound work: cores × (1 + wait time / compute time), or virtual threads.

**Corners (checked on JDK 21 by the section 10 program):**
- An exception inside a `submit`ted task is **captured in the Future**. If nobody calls `get()`, it disappears silently. `get()` throws `ExecutionException` whose `getCause()` is the original exception.
- Submitting after `shutdown()` throws `RejectedExecutionException`.
- Forgetting `shutdown()` on a pool of non-daemon threads keeps the JVM alive after `main` ends.
- `for (Future<Integer> f : pool.invokeAll(List.of(() -> 1, () -> 2)))` doesn't compile ("Future<Object> cannot be converted to Future<Integer>"): without a target type the lambdas become `Callable<Object>`. Put the tasks in a `List<Callable<Integer>>` variable first.
- `Future.get()` without a timeout can block forever; prefer the timed version in services.
- **`CompletableFuture`** chains asynchronous steps without blocking: `supplyAsync(() -> 20).thenApply(x -> x + 1).thenCombine(other, (x, y) -> x * y)`. By default it runs on the common ForkJoin pool (Day 46). Pass your own executor for blocking work.

## 9. ConcurrentHashMap internals
> **In one line:** since Java 8, `ConcurrentHashMap` is a `HashMap`-like array of bins where reads take no lock at all, an insert into an empty bin is a single CAS, and an insert into a non-empty bin locks **only that bin's first node**, so threads working on different bins never wait for each other.
>
> **Picture:** a post office with a thousand pigeonholes. Anyone may look into any hole at any time. To put a letter into an empty hole, you just drop it in if it's still empty (CAS). To add to a hole that already has letters, you hold that one hole's flap shut for a moment (lock the first node); everyone else keeps using the other 999 holes.

**The structure:** a `volatile Node<K,V>[] table` (power-of-two size, like HashMap), each `Node` holding `hash`, `key`, a `volatile val` and a `volatile next`. A bin becomes a red-black tree (`TreeBin`) when a 9th entry joins a bin that already holds 8, if the table has at least 64 bins (a smaller table is resized instead), exactly like HashMap (Day 44; checked once with reflection on JDK 21; see the note at the end of 15b).

**`get(key)` (no lock):** spread the hash (`(h ^ (h >>> 16)) & 0x7fffffff`), read the bin with a volatile read, walk the list or tree. Volatile reads guarantee you see fully published nodes. It never blocks, even during a resize (a moved bin holds a `ForwardingNode` that redirects the read to the new table).

**`put(key, value)`:**
1. Reject null keys and values (`NullPointerException`).
2. If the table doesn't exist yet, create it (only one thread wins, using a CAS on `sizeCtl`).
3. Find the bin. If it's **empty**, CAS the new node in. No lock. If the CAS fails (another thread got there first), loop and retry.
4. If the bin holds a `ForwardingNode` (a resize is moving bins), **help** move bins, then retry in the new table.
5. Otherwise `synchronized (firstNodeOfBin)`: walk the bin, replace the value or append a node (or insert into the tree), and count the bin's length.
6. If the bin already held 8 nodes before this put (so it now has 9), treeify it (or resize if the table has fewer than 64 bins).
7. Add 1 to the size counter: a `LongAdder`-style `baseCount` plus `CounterCell[]` to avoid one hot CAS variable. If the count passed the threshold (0.75 × capacity), start or join a resize.

**Dry run: two threads put at the same time**

| Case | Thread A | Thread B | Result |
|---|---|---|---|
| different bins (3 and 9) | CAS into empty bin 3 | CAS into empty bin 9 | both succeed at once, no lock at all |
| same empty bin 5 | CAS(null → nodeA) **succeeds** | CAS(null → nodeB) **fails** | B loops, sees a non-empty bin, locks nodeA and appends nodeB |
| same non-empty bin 7 | locks the first node of bin 7 | waits for that **one** bin's lock | B appends after A releases; other bins stay free |
| during a resize | finds a ForwardingNode | moves a range of bins to help | the resize finishes faster with more threads |

**Why no nulls?** In a concurrent map, `get(k) == null` must mean "absent". With null values allowed you'd need `containsKey(k)` to tell "absent" from "mapped to null", and another thread could change the map between the two calls. So both are banned.

**Iterators are weakly consistent:** they never throw `ConcurrentModificationException`, see each element at most once, and may or may not show changes made after they were created. (The program adds keys while iterating: no exception.)

**`size()` is an estimate under concurrent updates** (it sums the counter cells). Use `mappingCount()` for a `long`. Don't use `size()` for decisions like "if size < 100 then put".

**Atomic compound operations: use them, never check-then-act:**
```java
ConcurrentHashMap<String, Integer> counts = new ConcurrentHashMap<>(); // shared by many threads
ConcurrentHashMap<String, List<String>> lists = new ConcurrentHashMap<>(); // a second map: key -> list of values
counts.merge(word, 1, Integer::sum);                       // atomic "add 1 or start at 1"
lists.computeIfAbsent(key, k -> new ArrayList<>()).add(x); // atomic create-if-missing on a ConcurrentHashMap<String, List<String>> (the function runs at most once per key)
counts.compute(key, (k, v) -> v == null ? 1 : v + 1);      // atomic read-modify-write
// WRONG: if (!counts.containsKey(w)) counts.put(w, 1); else counts.put(w, counts.get(w) + 1); // two threads interleave between calls
```
Keep the functions passed to `compute*`/`merge` short and never update the same map from inside them: they run while the bin is locked. A nested update of the same key throws `IllegalStateException: Recursive update` (Day 45, and 15b trace 6); for any other key the Javadoc simply says the function must not modify the map (it can block other threads or misbehave).

**Java 7 for comparison:** the map was split into 16 `Segment`s, each a small hash table with its own `ReentrantLock`, so at most 16 writers could work at once ("concurrency level"). Java 8 replaced this with per-bin locking and CAS, which scales much further and uses less memory.

**`Collections.synchronizedMap(map)` vs `ConcurrentHashMap`:** the first wraps every method in one lock (one thread at a time, even for reads, and you must lock manually while iterating). `ConcurrentHashMap` lets reads and different-bin writes run in parallel. `Hashtable` is the legacy fully synchronized map: avoid it.

## 10. How it works inside: seeing races, visibility, deadlock and the pools on the real JVM
> **In one line:** the program below makes every danger from sections 3 to 9 actually happen on JDK 21: lost updates, a loop that never sees a flag, a real deadlock found by the JVM, all six thread states, exceptions hidden in Futures, and `HashMap` vs `ConcurrentHashMap` under 8 threads.
>
> **Picture:** a crash-test lab: instead of describing what happens in a collision, we crash real cars and look at the dents.

What the JVM does underneath:
- **`synchronized`** compiles to `monitorenter`/`monitorexit` bytecodes (for blocks), plus an exception handler that runs `monitorexit` (like `finally`). A synchronized **method** just has the `ACC_SYNCHRONIZED` flag. HotSpot keeps uncontended locks cheap (a CAS on the object header) and only inflates to an OS-level monitor under contention.
- **`volatile`** reads and writes are compiled with memory barriers (on x86 the write uses a `lock`-prefixed instruction), which stop reordering across them and make the write visible to other cores.
- **Atomics** call `compareAndSet` intrinsics that become a single `lock cmpxchg` instruction on x86.
- **A thread pool** is a set of worker threads looping on `queue.take()`; `submit` wraps your task in a `FutureTask` that stores the result or the exception.

```java
import java.util.*;                                                    // List, Map, HashMap, ArrayList
import java.util.concurrent.*;                                         // ExecutorService, Future, ConcurrentHashMap
import java.util.concurrent.atomic.*;                                  // AtomicInteger
import java.lang.management.*;                                         // ManagementFactory, ThreadMXBean

public class ConcurrencyInside {  // makes every danger really happen
    static int plain = 0;                                              // no protection at all
    static volatile int vol = 0;                                       // visible, but ++ still isn't atomic
    static int locked = 0;                                             // guarded by ConcurrencyInside.class
    static final AtomicInteger atomic = new AtomicInteger();           // lock-free and atomic
    static boolean stop = false;                                       // a plain (non-volatile) flag

    public static void main(String[] args) throws Exception {  // the program starts here; join and get may throw
        // 1. Lost updates: 2 threads x 1,000,000 increments each
        Runnable inc = () -> {                                         // the task both threads run
            for (int i = 0; i < 1_000_000; i++) {                      // many times
                plain++; vol++;                                        // read-add-write: can interleave
                synchronized (ConcurrencyInside.class) { locked++; }   // one thread at a time
                atomic.incrementAndGet();                              // CAS loop
            }
        };
        Thread t1 = new Thread(inc), t2 = new Thread(inc);             // two threads, same task
        System.out.println("1. before start: " + t1.getState());       // NEW
        t1.start(); t2.start(); t1.join(); t2.join();                  // run both, wait for both
        System.out.println("   after join: " + t1.getState());         // TERMINATED
        System.out.println("   plain " + plain + ", volatile " + vol + ", synchronized " + locked + ", atomic " + atomic.get() + " (expected 2000000)"); // only the last two are right

        // 2. Visibility: a spinning thread may never see a plain flag change
        Thread spinner = new Thread(() -> { long n = 0; while (!stop) n++; }); // the JIT may hoist the read of stop
        spinner.setDaemon(true);                                       // daemon: it can't keep the JVM alive
        spinner.start();                                               // start spinning
        Thread.sleep(200);                                             // let the JIT compile the loop
        stop = true;                                                   // plain write: no happens-before edge
        spinner.join(1000);                                            // wait up to 1 s
        System.out.println("2. spinner still running 1 s after stop = true: " + spinner.isAlive()); // usually true

        // 3. Thread states: TIMED_WAITING, WAITING, BLOCKED
        Object lock = new Object();                                    // a monitor
        Thread sleeper = new Thread(() -> pause(300));                 // will sleep
        Thread waiter = new Thread(() -> { synchronized (lock) { try { lock.wait(); } catch (InterruptedException e) { } } }); // waits to be notified
        waiter.setDaemon(true);                                        // never notified: don't block exit
        sleeper.start(); waiter.start();                               // start both
        Thread.sleep(50);                                              // give them time to settle
        Thread blocked;                                                // will wait for the monitor
        synchronized (lock) {                                          // main holds the lock (wait() released it)...
            blocked = new Thread(() -> { synchronized (lock) { } });   // ...so this thread can't enter
            blocked.start();                                           // start it
            Thread.sleep(50);                                          // let it try
            System.out.println("3. sleeper " + sleeper.getState() + ", waiter " + waiter.getState() + ", blocked " + blocked.getState()); // three states
        }
        new Thread(() -> System.out.println("   run() instead of start() runs on: " + Thread.currentThread().getName())).run(); // no new thread
        try { t1.start(); }                                            // a finished thread...
        catch (IllegalThreadStateException e) { System.out.println("   starting a thread twice: IllegalThreadStateException"); } // ...can't restart

        // 4. A real deadlock, found by the JVM
        Object a = new Object(), b = new Object();                     // two locks
        Thread w1 = new Thread(() -> { synchronized (a) { pause(100); synchronized (b) { } } }, "worker-1"); // a then b
        Thread w2 = new Thread(() -> { synchronized (b) { pause(100); synchronized (a) { } } }, "worker-2"); // b then a
        w1.setDaemon(true); w2.setDaemon(true);                        // so the program can still exit
        w1.start(); w2.start();                                        // start both
        Thread.sleep(500);                                             // plenty of time to deadlock
        long[] ids = ManagementFactory.getThreadMXBean().findDeadlockedThreads(); // the JVM's own detector (what jstack uses)
        System.out.println("4. deadlocked threads: " + (ids == null ? 0 : ids.length) + ", worker-1 is " + w1.getState()); // 2, BLOCKED

        // 5. ExecutorService: names, results, hidden exceptions, shutdown
        ExecutorService pool = Executors.newFixedThreadPool(3);        // 3 reusable threads
        System.out.println("5. task ran on " + pool.submit(() -> Thread.currentThread().getName()).get()); // a pool thread
        int sum = 0;                                                   // collect results
        List<Callable<Integer>> tasks = List.of(() -> 1, () -> 2, () -> 3); // typed list: inside a for-each header the lambdas would infer Object
        for (Future<Integer> f : pool.invokeAll(tasks)) sum += f.get(); // run all, wait for all
        System.out.println("   invokeAll sum " + sum);                 // 6
        Future<?> failing = pool.submit(() -> { throw new IllegalStateException("boom"); }); // the exception is stored, not printed
        try { failing.get(); }                                         // only get() reveals it...
        catch (ExecutionException e) { System.out.println("   get() -> ExecutionException, cause: " + e.getCause()); } // ...wrapped
        pool.shutdown();                                               // stop accepting tasks
        System.out.println("   terminated in time: " + pool.awaitTermination(1, TimeUnit.SECONDS)); // queued tasks finished
        try { pool.submit(() -> 1); }                                  // too late
        catch (RejectedExecutionException e) { System.out.println("   submit after shutdown: RejectedExecutionException"); } // refused

        // 6. HashMap vs ConcurrentHashMap: 8 threads x 100,000 merges into 100 keys
        Map<Integer, Integer> hash = new HashMap<>();                  // not thread-safe
        ConcurrentHashMap<Integer, Integer> chm = new ConcurrentHashMap<>(); // thread-safe
        ExecutorService eight = Executors.newFixedThreadPool(8);        // 8 threads
        List<Callable<Void>> jobs = new ArrayList<>();                 // 8 identical jobs
        for (int j = 0; j < 8; j++) jobs.add(() -> {                   // each job...
            for (int i = 0; i < 100_000; i++) {                        // ...does 100,000 updates
                chm.merge(i % 100, 1, Integer::sum);                   // atomic per key
                try { hash.merge(i % 100, 1, Integer::sum); }          // racy: lost updates or a corrupted map
                catch (RuntimeException e) { }                         // (it may even throw; ignore for the demo)
            }
            return null;                                               // Callable<Void>
        });
        eight.invokeAll(jobs);                                         // run and wait
        eight.shutdown();                                              // clean up
        System.out.println("6. ConcurrentHashMap total " + chm.values().stream().mapToInt(Integer::intValue).sum() // 800000
            + ", HashMap total " + hash.values().stream().mapToInt(Integer::intValue).sum() + " (expected 800000)"); // less

        // 7. ConcurrentHashMap rules: no nulls, no ConcurrentModificationException
        try { chm.put(1, null); }                                      // a null value
        catch (NullPointerException e) { System.out.println("7. put(k, null): NullPointerException"); } // refused
        ConcurrentHashMap<String, Integer> m = new ConcurrentHashMap<>(Map.of("a", 1, "b", 2)); // two keys
        for (String k : m.keySet()) m.put(k + "x", 0);                 // modify while iterating
        System.out.println("   added keys while iterating: no exception, size now " + m.size()); // weakly consistent

        // 8. CompletableFuture: a non-blocking pipeline
        int r = CompletableFuture.supplyAsync(() -> 20)                // runs on the common pool
            .thenApply(x -> x + 1)                                     // 21
            .thenCombine(CompletableFuture.supplyAsync(() -> 2), (x, y) -> x * y) // combine with another async result
            .get();                                                    // wait for the final value
        System.out.println("8. CompletableFuture result " + r);        // 42
    }
    static void pause(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // sleep, keeping the interrupt flag
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. before start: NEW
   after join: TERMINATED
   plain 1979253, volatile 1979177, synchronized 2000000, atomic 2000000 (expected 2000000)
2. spinner still running 1 s after stop = true: true
3. sleeper TIMED_WAITING, waiter WAITING, blocked BLOCKED
   run() instead of start() runs on: main
   starting a thread twice: IllegalThreadStateException
4. deadlocked threads: 2, worker-1 is BLOCKED
5. task ran on pool-1-thread-1
   invokeAll sum 6
   get() -> ExecutionException, cause: java.lang.IllegalStateException: boom
   terminated in time: true
   submit after shutdown: RejectedExecutionException
6. ConcurrentHashMap total 800000, HashMap total 791495 (expected 800000)
7. put(k, null): NullPointerException
   added keys while iterating: no exception, size now 5
8. CompletableFuture result 42
```

What the output shows (the counts change from run to run):
- **1:** the plain and volatile counters lost updates; `synchronized` and `AtomicInteger` reached exactly 2,000,000.
- **2:** after `stop = true`, the spinning thread was still running a second later: without `volatile` (or a lock) it never saw the write. Making `stop` volatile fixes it.
- **3:** `Thread.sleep` gives TIMED_WAITING, `wait()` gives WAITING, and waiting to enter a held monitor gives BLOCKED. `run()` ran on `main`, and a finished thread can't be started again.
- **4:** the JVM found both threads in the deadlock, each BLOCKED on the other's lock.
- **5:** the task ran on `pool-…-thread-1`; the exception only surfaced through `get()`; after `shutdown`, new tasks are rejected.
- **6:** `ConcurrentHashMap.merge` counted all 800,000 updates; the shared `HashMap` lost many.
- **7:** no nulls; modifying while iterating doesn't throw (the iterator may or may not see the new keys).
- **8:** asynchronous steps were combined without blocking until the final `get()`.

## 11. Cost summary
> **In one line:** uncontended locks and atomics are cheap; contention, blocking and creating threads are what cost.
>
> **Picture:** a single-lane bridge: free when nobody else is on it, a traffic jam when everyone arrives at once.

| What | Cost | Note |
|---|---|---|
| Uncontended `synchronized` | tens of nanoseconds (a CAS) | the JIT can even remove locks on objects that never escape |
| Contended lock | microseconds+ (parking/unparking threads) | shrink critical sections; split locks |
| `volatile` read / write | a read is nearly free on x86; a write costs a memory barrier | |
| `AtomicInteger.incrementAndGet` | one CAS; retries under contention | `LongAdder` for hot counters |
| `ConcurrentHashMap.get` | like `HashMap.get` (no lock) | |
| `ConcurrentHashMap.put` | a CAS (empty bin) or a short bin lock | other bins unaffected |
| `Collections.synchronizedMap` | one global lock per call | readers block each other |
| Creating a platform thread | tens of microseconds plus about 1 MB of reserved stack | reuse via pools |
| Creating a virtual thread | about a microsecond, a few hundred bytes | millions are fine |
| Context switch | a few microseconds | too many threads → time lost switching |

## 12. Common mistakes
> **In one line:** the concurrency bugs that show up in code reviews and production incidents again and again.
>
> **Picture:** the "wet floor" signs of the kitchen: each marks a spot where someone already slipped.

1. **`count++` on a shared field** (even a `volatile` one): use `AtomicInteger`/`LongAdder` or a lock.
2. **Check-then-act on a concurrent map** (`if (!map.containsKey(k)) map.put(k, v)`): use `putIfAbsent`, `computeIfAbsent`, `merge`.
3. **Synchronising writes but not reads:** readers may see stale or half-updated state. Guard every access with the same lock.
4. **Locking on different objects** (an instance lock in one method, the class lock in another; a new lock object per call) and thinking they exclude each other.
5. **Locking on strings, boxed numbers or `this` of a public object:** others can lock it too. Use a `private final Object lock`.
6. **A non-volatile stop flag:** the loop may never end.
7. **Taking several locks in different orders:** deadlock. Fix one global order.
8. **Calling `run()` instead of `start()`**, or starting a thread twice.
9. **Swallowing `InterruptedException`** (empty catch): restore the flag or rethrow.
10. **Never calling `get()` on Futures:** task exceptions vanish silently. Log inside the task or check the futures.
11. **Unbounded queues and cached pools under load:** OutOfMemoryError or thousands of threads. Use bounded queues and a rejection policy.
12. **Forgetting `shutdown()`:** the JVM doesn't exit; threads leak in tests and redeploys.
13. **Sharing non-thread-safe objects:** `HashMap`, `ArrayList`, `SimpleDateFormat`, `StringBuilder` across threads. Use concurrent or immutable alternatives, or confine them to one thread.
14. **Mutable state in Spring singletons** (a field in a `@Service` written per request): every request thread shares it.
15. **Blocking calls (HTTP, JDBC) on the common ForkJoin pool** via parallel streams or `CompletableFuture.supplyAsync` without an executor.
16. **Holding a lock while doing slow work** (I/O, remote calls): everyone else waits. Copy what you need under the lock, then work outside it.

## 13. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review code that more than one thread can reach.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Shared mutable state** | List every field more than one thread can reach; can it be immutable or thread-confined? | records, local variables |
| **Atomicity** | Are compound actions (`++`, check-then-act, read-modify-write) atomic? | `AtomicInteger`, `merge`, a lock |
| **Visibility** | Is every shared read covered by the same lock, a volatile, or a concurrent class? | `volatile boolean running` |
| **Same lock** | Do all accesses to a piece of state use the **same** lock object? | document "guarded by lock" |
| **Lock ordering** | Several locks: one global order, or `tryLock` with timeout | lock accounts by id |
| **Lock scope** | No I/O or remote calls while holding a lock | copy under the lock, work outside |
| **Interruption** | `InterruptedException` restored or rethrown; long loops check `isInterrupted()` | `Thread.currentThread().interrupt()` |
| **Pool sizing and queues** | bounded queue, rejection policy, sensible thread count | `ThreadPoolExecutor` with `ArrayBlockingQueue` |
| **Exceptions in tasks** | Are Futures checked or exceptions logged inside the task? | `future.get()` / try-catch-log |
| **Shutdown** | Are pools shut down (try-with-resources in Java 19+)? | `awaitTermination` then `shutdownNow` |
| **Timeouts** | `get(timeout)`, `tryLock(timeout)`, `poll(timeout)` instead of blocking forever | |
| **Collections** | `ConcurrentHashMap` (no nulls), `CopyOnWriteArrayList` (read-mostly), `BlockingQueue` | never a shared `HashMap` |
| **Compound CHM functions** | short, side-effect free, never touching other keys of the same map | `computeIfAbsent(k, x -> new ArrayList<>())` |
| **Testing** | many threads, many iterations, a `CountDownLatch` to start them together | stress tests, `jcstress` |

### More corners (checked in the runnable sections below)
- **`ThreadPoolExecutor` with `core = 0`** still starts one thread when a task is queued and no thread is alive, so work is never stranded; with an unbounded queue it stays at that one thread (15b, trace 4).
- **`CallerRunsPolicy` runs the task on the submitting thread** (here `main`), which slows the submitter down (15b, trace 4).
- **`execute` sends an exception to the thread's uncaught-exception handler; `submit` stores it in the Future,** and `get()` wraps it in `ExecutionException` (15b, trace 5).
- **`invokeAny` skips failed tasks** and returns the first success; only if all fail does it throw `ExecutionException` (15b, trace 5).
- **`cancel(true)` interrupts a running task,** and `get()` then throws `CancellationException` (15b, trace 5).
- **An `InterruptedException` clears the flag;** `Thread.interrupted()` reads and clears it; a `sleep` with the flag already set throws at once (15b, trace 3).
- **`ConcurrentHashMap.get(null)` and `containsKey(null)` throw NPE** too, not only `put` (15b, trace 6).
- **`volatile int[]` makes only the reference volatile,** not the elements; it compiles, but `a[0]++` is still a race. Use `AtomicIntegerArray` (15b, trace 2).
- **`final volatile` does not compile,** and `volatile` is not allowed on local variables (15b, trace 2).
- **A virtual thread is always a daemon and has no name by default** (15b, trace 8).
- **`CompletableFuture.join()` wraps a failure in `CompletionException`; `get()` wraps it in `ExecutionException`** (15b, trace 8).
- **A CHM bin becomes a tree on the 9th entry, not the 8th** (a one-off reflection check, see the end of 15b).

## 14. Interview questions with answers
> **In one line:** the concurrency questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Process vs thread?** A process has its own memory space; threads are units of execution inside a process that share its heap but each have their own stack. Threads are cheaper to create and switch between, but sharing memory needs synchronisation.
2. **`start()` vs `run()`?** `start()` creates a new thread that calls `run()`; calling `run()` directly just executes it on the current thread.
3. **What does `synchronized` guarantee?** Mutual exclusion (only one thread holds a given monitor at a time) and visibility (everything done before releasing the lock is visible to the next thread that acquires the same lock).
4. **`volatile` vs `synchronized`?** `volatile` gives visibility and ordering for one variable, without locking and without atomicity for compound actions. `synchronized` gives atomicity for whole blocks plus visibility, but threads may block.
5. **Why is `count++` not thread-safe, and how do you fix it?** It's read, add, write: two threads can read the same value and one update is lost. Use `AtomicInteger.incrementAndGet()`, `LongAdder`, or a lock.
6. **What is CAS?** Compare-and-set: atomically "set to new only if it currently equals expected", done by one CPU instruction. Atomic classes retry it in a loop; it's lock-free, but contention causes retries.
7. **What is a deadlock, and how do you prevent it?** Threads waiting for each other's locks forever. It needs mutual exclusion, hold-and-wait, no preemption and circular wait. Prevent it with a global lock order, `tryLock` with timeouts, or fewer locks. Detect it with `jstack` or `ThreadMXBean`.
8. **Why use an `ExecutorService` instead of `new Thread()`?** Threads are reused (creating them is costly), concurrency is capped, tasks queue up, and you get Futures, timeouts and orderly shutdown.
9. **`submit` vs `execute`?** `submit` returns a Future and captures exceptions inside it (lost if you never call `get`); `execute` returns nothing and lets exceptions reach the thread's uncaught-exception handler.
10. **How does `ConcurrentHashMap` work in Java 8+?** An array of bins; `get` takes no lock (volatile reads); `put` uses a CAS for an empty bin and otherwise `synchronized` on the bin's first node; a bin turns into a tree when a 9th entry joins it (tables of 64+ bins); the size uses counter cells; resizing is done cooperatively by the threads that run into it, via ForwardingNodes. In Java 7 it used 16 locked segments.
11. **Why doesn't `ConcurrentHashMap` allow nulls?** Because `get` returning null must unambiguously mean "absent"; with null values you'd need a separate `containsKey` call, and the map could change between the two calls.
12. **`ConcurrentHashMap` vs `Collections.synchronizedMap` vs `Hashtable`?** The last two use one lock for everything (readers block each other, and iteration needs manual locking); CHM allows concurrent reads and concurrent writes to different bins, and its iterators never throw CME.
13. **What is happens-before?** The memory model's guarantee that one action's effects are visible to another: unlock → lock of the same monitor, volatile write → read, `start()` → the thread's actions, the thread's actions → `join()` returning, and final fields after construction.
14. **What are virtual threads?** Lightweight threads (Java 21) scheduled by the JVM onto a few carrier threads. Blocking just unmounts them, so one per task is fine even for millions of I/O-bound tasks. They don't speed up CPU-bound work.

15. **What happens when you `submit` to a `ThreadPoolExecutor` with core 1, max 2 and a queue of 1, four times, with tasks that never finish?** Task 1 starts a thread, task 2 waits in the queue, task 3 starts a second thread, task 4 is rejected (15b, trace 4).
16. **Why can `maximumPoolSize` be ignored?** Extra threads are only started when the queue is full. With an unbounded `LinkedBlockingQueue` it never is, so the pool stays at `core` threads (15b, trace 4).
17. **What does `Thread.interrupted()` do that `isInterrupted()` does not?** It also clears the flag, so calling it twice gives `true` then `false` (15b, trace 3).
18. **Where does an exception thrown by an `execute`d task go?** To the thread's uncaught-exception handler (by default printed to stderr). A `submit`ted task's exception is stored in its Future instead (15b, trace 5).
19. **How do you stop a running task submitted to a pool?** `future.cancel(true)` interrupts it; the task must react to the interrupt (blocking calls throw, loops check `isInterrupted()`) (15b, trace 5).
20. **Is `volatile int[] arr` enough to make `arr[i]++` safe?** No. Only the array reference is volatile, and `++` is not atomic anyway. Use `AtomicIntegerArray` or a lock (15b, trace 2).
21. **Why does `Runnable r = () -> Thread.sleep(10);` not compile, but the same in a `Callable` does?** `Runnable.run()` declares no checked exceptions; `Callable.call()` declares `throws Exception` (15b, trace 2).
22. **How many times does the function in `computeIfAbsent` run if 8 threads ask for the same key at once?** Once. The bin is locked while it runs, and the others then see the stored value (15b, trace 6).

## 15. Scenario-based questions
> **In one line:** real work situations where concurrency causes a bug, and the fix you'd explain in an interview.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A page-view counter in a Spring `@Service` (`private int views; views++;`) reports fewer views than the access logs under load.** The service is a singleton shared by all request threads, and `++` races. Use `AtomicLong` or `LongAdder`, or better, count in the database or a metrics library.
2. **A cache built with `HashMap` occasionally returns wrong values, and once a thread spun at 100 % CPU forever.** Concurrent writes corrupt a `HashMap` (in old JDKs, a resize could create a cycle in a bucket). Use `ConcurrentHashMap` with `computeIfAbsent`.
3. **A transfer service deadlocks when A pays B while B pays A at the same moment.** Each transfer locks `from`, then `to`. Always lock the account with the smaller id first (or use a single `tryLock` with timeout and retry).
4. **A background job "stopped" with `job.running = false`, but logs show it still running hours later.** The flag isn't volatile, so the worker thread never saw the change. Make it `volatile`, or use interruption (`future.cancel(true)` plus `isInterrupted()` checks).
5. **Nightly reports silently stopped being generated; no errors in the logs.** The task was `submit`ted to a scheduled executor, threw an exception, and the exception was stored in a Future nobody read (a periodic task is also cancelled after the first exception). Catch and log inside the task, and alert on failures.
6. **After a traffic spike the service died with OutOfMemoryError; the heap dump is full of `Runnable`s.** A `newFixedThreadPool` has an unbounded queue, so tasks piled up faster than they ran. Use a bounded `ThreadPoolExecutor` queue with `CallerRunsPolicy` (back-pressure) or reject with HTTP 503.
7. **An app makes 200 blocking HTTP calls per request using a fixed pool of 8 threads, and latency is terrible.** The threads spend their time waiting. Use an I/O-sized pool, asynchronous HTTP with `CompletableFuture`, or Java 21 virtual threads (`newVirtualThreadPerTaskExecutor`).
8. **A unit test for a "thread-safe" class always passes, but production shows lost updates.** One thread in a test proves nothing. Write a stress test: N threads released together by a `CountDownLatch`, many iterations, then assert the totals; use `jcstress` for memory-model questions.

9. **"We set `corePoolSize = 0` and `maximumPoolSize = 20` with a `LinkedBlockingQueue`, expecting the pool to grow with load, but only one thread ever runs."**
   Extra threads start only when the queue is full, and an unbounded queue never is. Use a bounded queue, or set `core = max` and `allowCoreThreadTimeOut(true)` (15b, trace 4).
10. **"A shutdown hook calls `future.cancel(true)`, but the job keeps running."**
    The job swallows the interrupt (an empty `catch (InterruptedException e)`) or never checks the flag. Restore the flag and check `Thread.currentThread().isInterrupted()` in long loops (15b, traces 3 and 5).
11. **"Errors from fire-and-forget tasks appear in stderr but never in our log files."**
    `execute` sends them to the default uncaught-exception handler, which prints to stderr. Give the pool a `ThreadFactory` that sets a handler which logs (15b, trace 5).
12. **"A `volatile long[] stats` array is updated by many threads, and the totals are wrong."**
    Only the reference is volatile. Use `AtomicLongArray`, one `LongAdder` per slot, or a lock (15b, trace 2).
13. **"A helper calls `cache.get(key)` with a key that is sometimes null, and it crashes since we switched to `ConcurrentHashMap`."**
    `ConcurrentHashMap` refuses null keys even in `get` and `containsKey`. Check for null first (15b, trace 6).
14. **"Under load, the submitting thread itself becomes slow, and request handling stalls."**
    The pool uses `CallerRunsPolicy`: when the pool is full, the caller runs the task. That is back-pressure working as designed; size the pool and queue, or reject with HTTP 503 instead (15b, trace 4).
15. **"An expensive `computeIfAbsent` loader was expected to run once per key, but a colleague added a second `get`-then-`put` path, and now the loader runs twice."**
    Only `computeIfAbsent` is atomic. Route every load through it (15b, trace 6).

## 15b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small runs that make the thread, pool, interrupt and ConcurrentHashMap rules visible on the real JVM.
>
> **Picture:** a science lab: instead of trusting the textbook, you do the experiment and look at the result.

Eight small runs that check this note's claims on the real JDK. Every thread is started by this program, made a daemon or released by a latch, and joined with a time limit, so the program always ends. Trace 2 calls javac as a library in memory (no files written).

```java
import java.io.*;                                              // ByteArrayOutputStream
import java.net.URI;                                           // names for in-memory sources
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // pools, futures, latches, ConcurrentHashMap
import java.util.concurrent.atomic.*;                          // AtomicInteger, LongAdder
import javax.tools.*;                                          // javac as a library

public class Day48Trace {                                      // eight small runs that check the note's claims
    static String compile(String body) {                       // compiles one class body in memory; "ok" or the first error
        String src = "import java.util.*; import java.util.concurrent.*; class T { " + body + " }"; // the wrapper
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); // javac and its messages
        JavaFileObject f = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) { @Override public CharSequence getCharContent(boolean b) { return src; } }; // source in memory
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(dc, null, null)) { @Override public JavaFileObject getJavaFileForOutput(Location l, String n, JavaFileObject.Kind k, FileObject s) { // class files go nowhere
            return new SimpleJavaFileObject(URI.create("mem:///" + n + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream(); } }; } }; // thrown away
        boolean ok = jc.getTask(null, fm, dc, List.of("-Xlint:none", "-proc:none"), null, List.of(f)).call(); // compile
        if (ok) return "ok";                                   // compiled
        String m = dc.getDiagnostics().get(0).getMessage(Locale.ROOT); return "error: " + m.lines().findFirst().orElse(m); } // first line of the first error
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // sleep, keeping the flag
    static synchronized boolean staticHolds() { return Thread.holdsLock(Day48Trace.class); } // static synchronized locks the Class object
    synchronized int depth(int n) { return n == 0 ? (Thread.holdsLock(this) ? 1 : 0) : depth(n - 1); } // reentrant: takes "this" again and again

    public static void main(String[] args) throws Exception {  // runs the traces in order
        System.out.println("== 1. lost updates: 4 threads x 250,000 increments, started together by a latch"); // section 4
        int[] plain = {0}; AtomicInteger atomic = new AtomicInteger(); LongAdder adder = new LongAdder(); CountDownLatch go = new CountDownLatch(1); List<Thread> ts = new ArrayList<>(); // the counters
        for (int i = 0; i < 4; i++) { Thread t = new Thread(() -> { try { go.await(); } catch (InterruptedException e) { return; } for (int j = 0; j < 250_000; j++) { plain[0]++; atomic.incrementAndGet(); adder.increment(); } }); t.setDaemon(true); t.start(); ts.add(t); } // four workers wait at the gate
        go.countDown(); for (Thread t : ts) t.join(10_000);    // open the gate, wait (at most 10 s each)
        System.out.println("  plain counter lost updates: " + (plain[0] < 1_000_000) + " (the exact number changes every run), AtomicInteger " + atomic.get() + ", LongAdder " + adder.sum()); // plain loses some

        System.out.println("== 2. compile rules (javac)");         // sections 3, 6, 8, 9
        String[][] rows = {                                    // label, class body
            {"invokeAll(List.of(lambdas)) in for-each", "void f(ExecutorService p) throws Exception { for (Future<Integer> x : p.invokeAll(List.of(() -> 1, () -> 2))) {} }"}, // no target type
            {"invokeAll(List.of(lambdas)) assigned", "void f(ExecutorService p) throws Exception { List<Future<Integer>> all = p.invokeAll(List.of(() -> 1, () -> 2)); }"}, // a target type
            {"invokeAny(List.of(lambdas)) assigned", "int slow() { return 1; } int fast() { return 2; } void f(ExecutorService p) throws Exception { Integer r = p.invokeAny(List.of(() -> slow(), () -> fast())); }"}, // a target type
            {"Integer map, computeIfAbsent(new ArrayList)", "void f(String key) { ConcurrentHashMap<String, Integer> counts = new ConcurrentHashMap<>(); counts.computeIfAbsent(key, k -> new ArrayList<>()); }"}, // wrong value type
            {"Thread.sleep inside a Runnable lambda", "void f() { Runnable r = () -> Thread.sleep(10); }"}, // checked exception
            {"Thread.sleep inside a Callable lambda", "void f() { Callable<Integer> c = () -> { Thread.sleep(10); return 1; }; }"}, // Callable may throw
            {"lambda changes a local counter", "void f() { int n = 0; Runnable r = () -> n++; }"}, // effectively final
            {"synchronized on an int", "void f() { int x = 0; synchronized (x) { } }"}, // needs a reference
            {"volatile local variable", "void f() { volatile int x = 0; }"}, // only fields
            {"final volatile field", "final volatile int x = 0;"}, // contradiction
            {"volatile array elements", "volatile int[] a = new int[4]; void f() { a[0]++; }"}, // compiles, but only the reference is volatile
        };
        for (String[] r : rows) System.out.printf("  %-44s %s%n", r[0], compile(r[1])); // compile each

        System.out.println("== 3. interruption");                  // section 3 corners
        boolean[] flagInCatch = {true}; Thread s = new Thread(() -> { try { Thread.sleep(5_000); } catch (InterruptedException e) { flagInCatch[0] = Thread.currentThread().isInterrupted(); } }); s.start(); sleep(50); s.interrupt(); s.join(2_000); // interrupt a sleeper
        System.out.println("  sleeping thread interrupted -> InterruptedException; flag inside catch: " + flagInCatch[0] + " (cleared)"); // false
        Thread.currentThread().interrupt(); long t0 = System.nanoTime(); String early; try { Thread.sleep(5_000); early = "slept"; } catch (InterruptedException e) { early = "threw at once (" + (System.nanoTime() - t0) / 1_000_000 + " ms)"; } // flag already set
        System.out.println("  flag set before sleep(5000): " + early); // no waiting
        Thread.currentThread().interrupt(); boolean first = Thread.interrupted(), second = Thread.interrupted(); System.out.println("  Thread.interrupted() twice: " + first + ", " + second + " (it reads AND clears)"); // true, false

        System.out.println("== 4. how ThreadPoolExecutor places tasks (core 1, max 2, queue of 1)"); // section 8
        CountDownLatch hold = new CountDownLatch(1); ThreadPoolExecutor tpe = new ThreadPoolExecutor(1, 2, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1)); // a tiny pool
        for (int i = 1; i <= 4; i++) { String res; try { tpe.execute(() -> { try { hold.await(); } catch (InterruptedException e) { } }); res = "accepted"; } catch (RejectedExecutionException e) { res = "REJECTED (AbortPolicy)"; } System.out.println("  task " + i + ": " + res + "; threads " + tpe.getPoolSize() + ", queued " + tpe.getQueue().size()); } // watch the rules
        hold.countDown(); tpe.shutdown(); tpe.awaitTermination(2, TimeUnit.SECONDS); // release and stop
        ThreadPoolExecutor unb = new ThreadPoolExecutor(1, 50, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>()); CountDownLatch hold2 = new CountDownLatch(1); for (int i = 0; i < 20; i++) unb.execute(() -> { try { hold2.await(); } catch (InterruptedException e) { } }); // unbounded queue
        System.out.println("  max 50 with an unbounded queue, 20 tasks: threads " + unb.getPoolSize() + ", queued " + unb.getQueue().size() + " (max is never used)"); hold2.countDown(); unb.shutdown(); unb.awaitTermination(2, TimeUnit.SECONDS); // 1 and 19
        ThreadPoolExecutor zero = new ThreadPoolExecutor(0, 5, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>()); CountDownLatch hold4 = new CountDownLatch(1); for (int i = 0; i < 20; i++) zero.execute(() -> { try { hold4.await(); } catch (InterruptedException e) { } }); sleep(100); // core 0
        System.out.println("  core 0, max 5, unbounded queue, 20 tasks: threads " + zero.getPoolSize() + ", queued " + zero.getQueue().size() + " (one thread is started so queued work is not stranded)"); hold4.countDown(); zero.shutdown(); zero.awaitTermination(2, TimeUnit.SECONDS); // 1 and 19
        ThreadPoolExecutor cr = new ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, new SynchronousQueue<>(), new ThreadPoolExecutor.CallerRunsPolicy()); CountDownLatch hold3 = new CountDownLatch(1); cr.execute(() -> { try { hold3.await(); } catch (InterruptedException e) { } }); String[] ranOn = {""}; cr.execute(() -> ranOn[0] = Thread.currentThread().getName()); // second task has no room
        System.out.println("  CallerRunsPolicy: the second task ran on '" + ranOn[0] + "'"); hold3.countDown(); cr.shutdown(); cr.awaitTermination(2, TimeUnit.SECONDS); // main

        System.out.println("== 5. where task exceptions go");      // section 8 corners
        String[] seen = {"nothing"}; CountDownLatch handled = new CountDownLatch(1); ExecutorService ex = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r); t.setUncaughtExceptionHandler((th, e) -> { seen[0] = e.toString(); handled.countDown(); }); return t; }); // a factory with a handler
        ex.execute(() -> { throw new IllegalStateException("from execute"); }); handled.await(2, TimeUnit.SECONDS); System.out.println("  execute: the thread's handler got " + seen[0]); // reaches the handler
        Future<?> sub = ex.submit(() -> { throw new IllegalStateException("from submit"); }); sleep(100); System.out.println("  submit: handler still saw only the first one; isDone " + sub.isDone() + "; get() -> " + tryGet(sub)); // stored in the Future
        List<Callable<Integer>> mix = List.of(() -> { throw new RuntimeException("x"); }, () -> { sleep(50); return 7; }); System.out.println("  invokeAny(fail, 7 after 50 ms) = " + ex.invokeAny(mix)); // the first success
        List<Callable<Integer>> allFail = List.of(() -> { throw new RuntimeException("a"); }, () -> { throw new RuntimeException("b"); }); try { ex.invokeAny(allFail); } catch (ExecutionException e) { System.out.println("  invokeAny(all fail) -> ExecutionException"); } // nothing succeeded
        CountDownLatch started = new CountDownLatch(1); boolean[] interrupted = {false}; Future<?> longTask = ex.submit(() -> { started.countDown(); try { Thread.sleep(5_000); } catch (InterruptedException e) { interrupted[0] = true; } }); started.await(); longTask.cancel(true); sleep(100); // cancel a running task
        System.out.println("  cancel(true) on a sleeping task: interrupted " + interrupted[0] + ", isCancelled " + longTask.isCancelled() + ", get() -> " + tryGet(longTask)); ex.shutdown(); ex.awaitTermination(2, TimeUnit.SECONDS); // CancellationException

        System.out.println("== 6. ConcurrentHashMap corners");      // section 9
        ConcurrentHashMap<String, Integer> chm = new ConcurrentHashMap<>(Map.of("a", 1)); // one key
        System.out.println("  get(null): " + tryRun(() -> chm.get(null)) + "; containsKey(null): " + tryRun(() -> chm.containsKey(null)) + "; put(k, null): " + tryRun(() -> chm.put("k", null))); // all refuse null
        System.out.println("  nested computeIfAbsent on the same key: " + tryRun(() -> chm.computeIfAbsent("z", k -> chm.computeIfAbsent("z", k2 -> 1)))); // Recursive update
        AtomicInteger calls = new AtomicInteger(); ConcurrentHashMap<Integer, Integer> once = new ConcurrentHashMap<>(); CountDownLatch go6 = new CountDownLatch(1); List<Thread> six = new ArrayList<>(); // 8 threads ask for the same 100 keys
        for (int i = 0; i < 8; i++) { Thread t = new Thread(() -> { try { go6.await(); } catch (InterruptedException e) { return; } for (int k = 0; k < 100; k++) once.computeIfAbsent(k, x -> { calls.incrementAndGet(); return x; }); }); t.setDaemon(true); t.start(); six.add(t); } go6.countDown(); for (Thread t : six) t.join(5_000); // race them
        System.out.println("  8 threads x computeIfAbsent on 100 keys: the function ran " + calls.get() + " times (once per key)"); // 100
        System.out.println("  putIfAbsent(\"a\", 9) returns " + chm.putIfAbsent("a", 9) + " and keeps a=" + chm.get("a") + "; mappingCount " + chm.mappingCount()); // existing value

        System.out.println("== 7. which lock is held");              // section 5
        System.out.println("  static synchronized holds Day48Trace.class: " + staticHolds() + "; reentrant depth(3) still holds this: " + (new Day48Trace().depth(3) == 1)); // class lock, reentrancy
        Object lock = new Object(); try { synchronized (lock) { throw new IllegalStateException(); } } catch (IllegalStateException e) { } boolean[] got = {false}; Thread t7 = new Thread(() -> { synchronized (lock) { got[0] = true; } }); t7.start(); t7.join(2_000); // throw inside the block
        System.out.println("  after an exception inside synchronized, another thread got the lock: " + got[0] + "; main holds it: " + Thread.holdsLock(lock)); // released
        Day48Trace inst = new Day48Trace(); CountDownLatch inStatic = new CountDownLatch(1), release = new CountDownLatch(1); Thread holder = new Thread(() -> { synchronized (Day48Trace.class) { inStatic.countDown(); try { release.await(); } catch (InterruptedException e) { } } }); holder.setDaemon(true); holder.start(); inStatic.await(); // someone holds the class lock
        boolean[] instDone = {false}; Thread other = new Thread(() -> { synchronized (inst) { instDone[0] = true; } }); other.start(); other.join(1_000); release.countDown(); holder.join(1_000); // the instance lock is a different lock
        System.out.println("  while another thread holds the class lock, an instance lock was still free: " + instDone[0]); // true

        System.out.println("== 8. virtual threads and CompletableFuture"); // sections 3 and 8
        Thread v = Thread.ofVirtual().unstarted(() -> { }); System.out.println("  virtual: isVirtual " + v.isVirtual() + ", isDaemon " + v.isDaemon() + ", name '" + v.getName() + "'"); // always daemon, no name
        long tv = System.nanoTime(); try (ExecutorService vt = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 10_000; i++) vt.submit(() -> sleep(10)); } long msV = (System.nanoTime() - tv) / 1_000_000; // close() waits
        System.out.println("  10,000 tasks that each sleep 10 ms on virtual threads: under 3 s: " + (msV < 3_000) + " (8 platform threads would need about 10,000 x 10 / 8 = 12,500 ms)"); // fast
        CompletableFuture<Integer> bad = CompletableFuture.supplyAsync(() -> { throw new IllegalArgumentException("bad"); }); // a failing step
        System.out.println("  join() -> " + tryRun(bad::join) + "; get() -> " + tryRun(() -> { try { return bad.get(); } catch (Exception e) { throw new RuntimeException(e.getClass().getSimpleName()); } })); // two wrappers
        System.out.println("  exceptionally(e -> -1) = " + bad.exceptionally(e -> -1).join() + "; handle((v, e) -> e == null ? v : 0) = " + bad.handle((val, e) -> e == null ? val : 0).join()); // recover
    }
    static String tryGet(Future<?> f) { try { return String.valueOf(f.get(1, TimeUnit.SECONDS)); } catch (ExecutionException e) { return "ExecutionException(cause " + e.getCause() + ")"; } catch (CancellationException e) { return "CancellationException"; } catch (Exception e) { return e.getClass().getSimpleName(); } } // what get() gives
    static String tryRun(Callable<Object> c) { try { return String.valueOf(c.call()); } catch (Exception e) { return e.getClass().getSimpleName() + (e.getMessage() != null && !e.getMessage().contains("$") ? ": " + e.getMessage() : ""); } } // a value or the exception
}
```
```text
== 1. lost updates: 4 threads x 250,000 increments, started together by a latch
  plain counter lost updates: true (the exact number changes every run), AtomicInteger 1000000, LongAdder 1000000
== 2. compile rules (javac)
  invokeAll(List.of(lambdas)) in for-each      error: incompatible types: java.util.concurrent.Future<java.lang.Object> cannot be converted to java.util.concurrent.Future<java.lang.Integer>
  invokeAll(List.of(lambdas)) assigned         ok
  invokeAny(List.of(lambdas)) assigned         ok
  Integer map, computeIfAbsent(new ArrayList)  error: incompatible types: bad return type in lambda expression
  Thread.sleep inside a Runnable lambda        error: unreported exception java.lang.InterruptedException; must be caught or declared to be thrown
  Thread.sleep inside a Callable lambda        ok
  lambda changes a local counter               error: local variables referenced from a lambda expression must be final or effectively final
  synchronized on an int                       error: unexpected type
  volatile local variable                      error: illegal start of expression
  final volatile field                         error: illegal combination of modifiers: final and volatile
  volatile array elements                      ok
== 3. interruption
  sleeping thread interrupted -> InterruptedException; flag inside catch: false (cleared)
  flag set before sleep(5000): threw at once (0 ms)
  Thread.interrupted() twice: true, false (it reads AND clears)
== 4. how ThreadPoolExecutor places tasks (core 1, max 2, queue of 1)
  task 1: accepted; threads 1, queued 0
  task 2: accepted; threads 1, queued 1
  task 3: accepted; threads 2, queued 1
  task 4: REJECTED (AbortPolicy); threads 2, queued 1
  max 50 with an unbounded queue, 20 tasks: threads 1, queued 19 (max is never used)
  core 0, max 5, unbounded queue, 20 tasks: threads 1, queued 19 (one thread is started so queued work is not stranded)
  CallerRunsPolicy: the second task ran on 'main'
== 5. where task exceptions go
  execute: the thread's handler got java.lang.IllegalStateException: from execute
  submit: handler still saw only the first one; isDone true; get() -> ExecutionException(cause java.lang.IllegalStateException: from submit)
  invokeAny(fail, 7 after 50 ms) = 7
  invokeAny(all fail) -> ExecutionException
  cancel(true) on a sleeping task: interrupted true, isCancelled true, get() -> CancellationException
== 6. ConcurrentHashMap corners
  get(null): NullPointerException: Cannot invoke "Object.hashCode()" because "key" is null; containsKey(null): NullPointerException: Cannot invoke "Object.hashCode()" because "key" is null; put(k, null): NullPointerException
  nested computeIfAbsent on the same key: IllegalStateException: Recursive update
  8 threads x computeIfAbsent on 100 keys: the function ran 100 times (once per key)
  putIfAbsent("a", 9) returns 1 and keeps a=1; mappingCount 1
== 7. which lock is held
  static synchronized holds Day48Trace.class: true; reentrant depth(3) still holds this: true
  after an exception inside synchronized, another thread got the lock: true; main holds it: false
  while another thread holds the class lock, an instance lock was still free: true
== 8. virtual threads and CompletableFuture
  virtual: isVirtual true, isDaemon true, name ''
  10,000 tasks that each sleep 10 ms on virtual threads: under 3 s: true (8 platform threads would need about 10,000 x 10 / 8 = 12,500 ms)
  join() -> CompletionException: java.lang.IllegalArgumentException: bad; get() -> RuntimeException: ExecutionException
  exceptionally(e -> -1) = -1; handle((v, e) -> e == null ? v : 0) = 0
```
**What to notice:**
- Trace 1: the plain counter lost updates (it printed `true`; the exact loss changes every run, for example 49,586 or 86,009 of 1,000,000 in two runs); `AtomicInteger` and `LongAdder` reached exactly 1,000,000.
- Trace 2: the for-each `invokeAll` really fails, while the same call assigned to a `List<Future<Integer>>` compiles. The `Integer` map with a list value does not compile, which is why section 9 uses a separate `lists` map.
- Trace 3: the flag was already cleared inside the `catch`; a pre-set flag made `sleep(5000)` return at once.
- Trace 4: the four placement rules, step by step; with an unbounded queue (or core 0) only one thread ever runs.
- Trace 5: `execute` → handler, `submit` → Future; `invokeAny` returned 7 after a failure; `cancel(true)` interrupted the sleeping task.
- Trace 6: null is refused even in `get`; the loader ran exactly once per key under 8 threads.
- Trace 7: the class lock and an instance lock are different locks; an exception released the lock.
- Trace 8: 10,000 sleeping virtual threads finished in well under 3 seconds.

**One-off check (not part of this program):** reading `ConcurrentHashMap`'s private `table` needs `--add-opens java.base/java.util.concurrent=ALL-UNNAMED`. A separate run with 10 keys of the same hash in `new ConcurrentHashMap<>(256)` showed the bin as `Node` for entries 1 to 8 and `TreeBin` from the 9th entry. It also showed the table had 512 slots, not 256: the `ConcurrentHashMap(int)` constructor treats the number as how many entries you expect, so it makes room for them under the 0.75 load factor (256 / 0.75 ≈ 342, rounded up to the next power of two, 512). `new HashMap<>(256)` would have 256 slots.

## 15c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** six concurrency built-ins written as plain code, and checked against the JDK on 500 random cases each.
>
> **Picture:** taking a toy apart and putting it back together: once you have rebuilt it, it holds no mystery.

Sections 7 to 9 explained what these tools do inside. Here are six of them written as plain code and compared with the JDK on 500 random cases each (including huge values that wrap, functions that return null, full and empty queues, tiny pools and negative permits).

```java
import java.util.*;                                            // collections, Random
import java.util.concurrent.*;                                 // queues, pools, Semaphore, ConcurrentHashMap
import java.util.concurrent.atomic.*;                          // AtomicInteger, LongAdder
import java.util.function.*;                                   // IntUnaryOperator, BiFunction

public class Day48Builtins {                                   // rebuilds six concurrency built-ins in plain code and compares them with the JDK
    static Random rnd = new Random(48);                        // fixed seed: same run every time

    static final class MyAtomic {                              // AtomicInteger's update methods, written as CAS loops
        final AtomicInteger cell = new AtomicInteger();        // we only use get() and compareAndSet()
        int incrementAndGet() { while (true) { int o = cell.get(), n = o + 1; if (cell.compareAndSet(o, n)) return n; } } // retry until we win
        int getAndAdd(int d) { while (true) { int o = cell.get(); if (cell.compareAndSet(o, o + d)) return o; } } // returns the OLD value
        int updateAndGet(IntUnaryOperator f) { while (true) { int o = cell.get(), n = f.applyAsInt(o); if (cell.compareAndSet(o, n)) return n; } } // f may run more than once
        int accumulateAndGet(int x, IntBinaryOperator f) { while (true) { int o = cell.get(), n = f.applyAsInt(o, x); if (cell.compareAndSet(o, n)) return n; } } // same with an argument
    }
    static final class MyAdder {                               // LongAdder: a base plus cells; sum adds them all
        long base; final long[] cells = new long[4];           // real cells are padded objects, made on contention
        void add(long x, int threadHint) { if (threadHint == 0) base += x; else cells[threadHint % 4] += x; } // contended threads go to their own cell
        long sum() { long s = base; for (long c : cells) s += c; return s; } // not a snapshot under concurrency
        long sumThenReset() { long s = sum(); base = 0; Arrays.fill(cells, 0); return s; } // read and clear
    }
    static final class MyQueue {                               // ArrayBlockingQueue's non-blocking methods: a ring buffer
        final String[] items; int head, count;                 // where the oldest is, and how many
        MyQueue(int cap) { items = new String[cap]; }          // fixed capacity
        boolean offer(String s) { Objects.requireNonNull(s); if (count == items.length) return false; items[(head + count++) % items.length] = s; return true; } // false when full
        String poll() { if (count == 0) return null; String s = items[head]; items[head] = null; head = (head + 1) % items.length; count--; return s; } // null when empty
        String peek() { return count == 0 ? null : items[head]; } // look, don't take
        int remainingCapacity() { return items.length - count; } // free slots
    }
    static String place(int threads, int queued, int core, int max, int cap) { if (threads < core) return "thread"; if (queued < cap) return "queue"; if (threads < max) return "thread"; return "reject"; } // ThreadPoolExecutor's four rules
    static final class MySemaphore {                           // Semaphore's non-blocking methods: one counter
        int permits; MySemaphore(int p) { permits = p; }       // starting permits (may be negative)
        boolean tryAcquire(int n) { if (permits < n) return false; permits -= n; return true; } // take n if there are n
        void release(int n) { permits += n; }                  // give back (even more than taken)
    }
    static Integer myMerge(Map<String, Integer> m, String k, int v) { Integer o = m.get(k); Integer n = (o == null) ? Integer.valueOf(v) : (o + v == 0 ? null : Integer.valueOf(o + v)); if (n == null) m.remove(k); else m.put(k, n); return n; } // merge with a function that returns null on 0
    static Integer myCompute(Map<String, Integer> m, String k) { Integer o = m.get(k); Integer n = (o == null) ? Integer.valueOf(1) : (o >= 3 ? null : Integer.valueOf(o + 1)); if (n == null) m.remove(k); else m.put(k, n); return n; } // compute: null removes
    static Integer myCia(Map<String, Integer> m, String k, int v) { Integer o = m.get(k); if (o != null) return o; if (v < 0) return null; m.put(k, v); return v; } // computeIfAbsent: a null result stores nothing

    public static void main(String[] args) throws Exception {  // 500 random cases per built-in
        int at = 0, ad = 0, ch = 0, qu = 0, tp = 0, se = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            AtomicInteger real = new AtomicInteger(); MyAtomic mine = new MyAtomic(); boolean same = true; // two counters
            for (int i = 0; i < 20; i++) { int op = rnd.nextInt(4), x = rnd.nextBoolean() ? rnd.nextInt(10) - 5 : rnd.nextInt(); // random op, sometimes huge values (wrap)
                int a = switch (op) { case 0 -> real.incrementAndGet(); case 1 -> real.getAndAdd(x); case 2 -> real.updateAndGet(v -> v * 3 + x); default -> real.accumulateAndGet(x, Math::max); }; // JDK
                int b = switch (op) { case 0 -> mine.incrementAndGet(); case 1 -> mine.getAndAdd(x); case 2 -> mine.updateAndGet(v -> v * 3 + x); default -> mine.accumulateAndGet(x, Math::max); }; // ours
                same &= a == b && real.get() == mine.cell.get(); } // same return value and same state
            if (same) at++;                                    // agree
            LongAdder la = new LongAdder(); MyAdder ma = new MyAdder(); boolean sa = true; // two adders
            for (int i = 0; i < 20; i++) { long x = rnd.nextBoolean() ? rnd.nextInt(100) - 50 : rnd.nextLong(); la.add(x); ma.add(x, rnd.nextInt(6)); sa &= la.sum() == ma.sum(); if (rnd.nextInt(10) == 0) sa &= la.sumThenReset() == ma.sumThenReset(); } // add, sometimes reset
            if (sa) ad++;                                      // agree
            ConcurrentHashMap<String, Integer> cm = new ConcurrentHashMap<>(); Map<String, Integer> hm = new HashMap<>(); boolean sc = true; // two maps
            for (int i = 0; i < 25; i++) { String k = "k" + rnd.nextInt(4); int v = rnd.nextInt(7) - 3, op = rnd.nextInt(4); // random op
                Integer a = switch (op) { case 0 -> cm.merge(k, v, (o, n) -> o + n == 0 ? null : o + n); case 1 -> cm.compute(k, (kk, o) -> o == null ? Integer.valueOf(1) : (o >= 3 ? null : Integer.valueOf(o + 1))); case 2 -> cm.computeIfAbsent(k, kk -> v < 0 ? null : v); default -> cm.putIfAbsent(k, v); }; // JDK
                Integer b = switch (op) { case 0 -> myMerge(hm, k, v); case 1 -> myCompute(hm, k); case 2 -> myCia(hm, k, v); default -> hm.putIfAbsent(k, v); }; // ours
                sc &= Objects.equals(a, b) && cm.equals(hm); } // same result and same contents
            if (sc) ch++;                                      // agree
            int cap = 1 + rnd.nextInt(4); ArrayBlockingQueue<String> abq = new ArrayBlockingQueue<>(cap); MyQueue mq = new MyQueue(cap); boolean sq = true; // two queues
            for (int i = 0; i < 20; i++) { int op = rnd.nextInt(3); String x = "e" + i; // random op
                if (op == 0) sq &= abq.offer(x) == mq.offer(x); else if (op == 1) sq &= Objects.equals(abq.poll(), mq.poll()); else sq &= Objects.equals(abq.peek(), mq.peek()); // offer, poll, peek
                sq &= abq.remainingCapacity() == mq.remainingCapacity() && abq.size() == mq.count; } // same fill level
            if (sq) qu++;                                      // agree
            int core = rnd.nextInt(3), max = Math.max(1, core + rnd.nextInt(3)), qcap = 1 + rnd.nextInt(3), n = 1 + rnd.nextInt(8); CountDownLatch hold = new CountDownLatch(1); // a random tiny pool
            ThreadPoolExecutor tpe = new ThreadPoolExecutor(core, max, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(qcap)); boolean st = true; int thr = 0, qd = 0; // real pool and our model
            for (int i = 0; i < n; i++) { String exp = place(thr, qd, core, max, qcap); String got; try { tpe.execute(() -> { try { hold.await(); } catch (InterruptedException e) { } }); got = (tpe.getPoolSize() > thr && !(thr == 0 && core == 0)) ? "thread" : "queue"; } catch (RejectedExecutionException e) { got = "reject"; } // submit a task that blocks
                if (exp.equals("thread")) thr++; else if (exp.equals("queue")) { if (thr == 0) { thr = 1; got = "queue"; } else qd++; } // rule 2b: queued but no thread alive -> start one, and it takes the task from the queue
                for (int w = 0; w < 200 && tpe.getQueue().size() != qd; w++) Thread.sleep(5); // give a new thread time to take its task
                st &= exp.equals(got) && tpe.getPoolSize() == thr && tpe.getQueue().size() == qd; } // compare with the rules
            hold.countDown(); tpe.shutdown(); tpe.awaitTermination(2, TimeUnit.SECONDS); if (st) tp++; // release, stop, count
            int p0 = rnd.nextInt(5) - 1; Semaphore sem = new Semaphore(p0); MySemaphore ms = new MySemaphore(p0); boolean ss = true; // two semaphores (a negative start is allowed)
            for (int i = 0; i < 20; i++) { int k = 1 + rnd.nextInt(3); if (rnd.nextBoolean()) ss &= sem.tryAcquire(k) == ms.tryAcquire(k); else { sem.release(k); ms.release(k); } ss &= sem.availablePermits() == ms.permits; } // try to take, or give back
            if (ss) se++;                                      // agree
        }
        System.out.println("AtomicInteger (incrementAndGet, getAndAdd, updateAndGet, accumulateAndGet): " + at + "/" + T); // results
        System.out.println("LongAdder (add, sum, sumThenReset): " + ad + "/" + T); // results
        System.out.println("ConcurrentHashMap (merge, compute, computeIfAbsent, putIfAbsent): " + ch + "/" + T); // results
        System.out.println("ArrayBlockingQueue (offer, poll, peek, remainingCapacity): " + qu + "/" + T); // results
        System.out.println("ThreadPoolExecutor task placement: " + tp + "/" + T); // results
        System.out.println("Semaphore (tryAcquire, release, availablePermits): " + se + "/" + T); // results
    }
}
```
```text
AtomicInteger (incrementAndGet, getAndAdd, updateAndGet, accumulateAndGet): 500/500
LongAdder (add, sum, sumThenReset): 500/500
ConcurrentHashMap (merge, compute, computeIfAbsent, putIfAbsent): 500/500
ArrayBlockingQueue (offer, poll, peek, remainingCapacity): 500/500
ThreadPoolExecutor task placement: 500/500
Semaphore (tryAcquire, release, availablePermits): 500/500
```
| Built-in | The plain code inside | Time | Extra space |
|---|---|---|---|
| `AtomicInteger.updateAndGet(f)` etc. | read, compute, `compareAndSet`, retry if someone changed it | O(1), more retries under contention | O(1) |
| `LongAdder` | a `base` plus an array of cells; `sum()` adds them all | `add` O(1); `sum` O(cells) | O(cells) |
| `ConcurrentHashMap.merge/compute/computeIfAbsent` | the same rules as `HashMap`: a null result removes (or stores nothing), done under the bin lock | O(1) expected | O(1) |
| `ArrayBlockingQueue.offer/poll/peek` | a ring buffer with a head index and a count; `offer` returns false when full, `poll` null when empty | O(1) | O(capacity) |
| `ThreadPoolExecutor.execute` | fewer than core → new thread; else queue; queue full → new thread up to max; else reject (plus: queued with no live thread → start one) | O(1) | one worker per thread |
| `Semaphore.tryAcquire/release` | one permit counter; `release` may raise it above the start, and the start may be negative | O(1) | O(1) |

**Worth remembering:** the function you pass to `updateAndGet` can run more than once when threads collide, so it must have no side effects. The plain versions above are single-threaded models; the real classes add CAS or locks to make the same steps safe.

## 16. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make the concurrency tools second nature.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. LeetCode 1114 (Print in Order), 1115 (Print FooBar Alternately) and 1116 (Print Zero Even Odd), solved once with `synchronized`/`wait`/`notifyAll` and once with `Semaphore` or `CountDownLatch`.
2. Write a bounded blocking queue with `ReentrantLock` and two `Condition`s (`notFull`, `notEmpty`), and stress-test it with 4 producers and 4 consumers.
3. Implement a thread-safe LRU cache (Day 44's `LinkedHashMap` + a lock) and measure it against `ConcurrentHashMap`.
4. Parallel word count: split a big file into chunks, count with an `ExecutorService`, and merge with `ConcurrentHashMap.merge`.
5. Reproduce a deadlock, find it with `jstack`, and fix it with lock ordering.
6. The [Day 48 practice set](day-48-practice-problems.md): 10 problems where real threads must produce exact, checked answers.

## 17. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Threads:** `start()` (not `run()`), `join()`, six states (NEW, RUNNABLE, BLOCKED, WAITING, TIMED_WAITING, TERMINATED); handle `InterruptedException`; virtual threads for blocking I/O.
- **Three dangers:** atomicity (`count++` = read-add-write), visibility (stale values), ordering (reordering). Cure: happens-before (lock/unlock, volatile, start/join, final fields, concurrent classes).
- **synchronized:** mutual exclusion + visibility; locks `this` / the Class / an object; reentrant; same lock everywhere; deadlock = circular wait → fix a lock order.
- **volatile:** visibility + ordering, **not** atomicity; for flags and safe publication (double-checked locking needs it).
- **Atomics:** CAS retry loops; `LongAdder` for hot counters.
- **ExecutorService:** pools reuse threads; `submit` → Future (exceptions hidden until `get`); `shutdown` + `awaitTermination`; bounded queues + rejection policy; size ≈ cores for CPU work.
- **ConcurrentHashMap:** lock-free `get`; CAS into empty bins; `synchronized` on the bin's head otherwise; treeify at 8; counter cells; cooperative resize; no nulls; weakly consistent iterators; use `merge`/`compute*`, never check-then-act.

---

**Next:** [Day 48 practice problems](day-48-practice-problems.md), then [Mock Interview 5 (Java core, Days 42 to 48)](revision/mock-interview-5.md).
