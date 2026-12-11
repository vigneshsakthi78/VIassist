# Day R03: Concurrency Leftovers (Exchanger, Livelock, Starvation, Scheduling, Structured Concurrency, 10,000 API Calls, Concurrent File Processing)

> **Who this is for:** a Java developer who knows `ExecutorService`, `synchronized` and `CompletableFuture`, and now needs the corner cases interviewers love, plus two "build it" exercises: call an API 10,000 times without killing it, and process many files in parallel without losing data.
> **Goal for today:**
> - Use `Exchanger` and know when it fits.
> - Tell deadlock, livelock and starvation apart, and see fair vs unfair locks measured.
> - Know what thread priorities really do on Linux.
> - Use `ScheduledExecutorService` correctly (fixed rate vs fixed delay, the silent-death trap).
> - Use JDK 21 structured concurrency (`StructuredTaskScope`, preview).
> - Make 10,000 calls with bounded concurrency in four ways and compare them.
> - Process 200 files concurrently and see a shared `HashMap` corrupt itself.
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026 with **OpenJDK 21.0.13** (8 CPUs), `javac --release 21 --enable-preview`, no extra jars. The "remote API" in section 6 is **simulated** with a 20 ms `Thread.sleep` plus a counter of calls in flight: no network was used. Timings will differ on your laptop; the shapes won't. Anything marked **(from memory, not run on the box)** was not run.
>
> **Fixes after the first run (disclosed):**
> 1. **Livelock, attempt 1:** my first demo didn't livelock at all (`retries=0`): each thread got both locks before the other started. I added a 1 ms pause while holding the first lock.
> 2. **Livelock, attempt 2:** I made both threads step back in lockstep with a `CyclicBarrier`. One thread finished after 1 retry and the other then waited forever at the barrier: a bug in my demo, not a livelock.
> 3. **Livelock, attempt 3 (kept):** a fixed 1 ms back-off. Real result: the OS's timing jitter broke the symmetry after **1 retry**, every time (3 runs). So a true livelock was **not reproduced** on the box. Section 2 explains why and shows the classic pattern; that part is from memory.
> Every other section's output is from the first full run.

---

## 0. The big picture

**One line:** most concurrency bugs are about **who waits for whom** (deadlock, livelock, starvation) or **who touches shared data at the same time** (races). Most concurrency designs are about **how many things run at once** (bounded concurrency) and **who cleans up** (structured concurrency).

**Analogy:** a port with cranes (threads), trucks (tasks) and a gate (a semaphore). Too few cranes → trucks queue. Too many trucks let in at once → the yard jams (the remote API's rate limit). Two crane drivers each waiting for the other's container → deadlock. Two drivers both politely backing off forever → livelock. One small truck never getting a crane because big trucks keep cutting in → starvation.

**New terms**
- **Deadlock:** threads wait for each other forever and nobody moves (state BLOCKED/WAITING).
- **Livelock:** threads keep **reacting** to each other and keep running, but no one makes progress.
- **Starvation:** some thread is runnable but rarely or never gets the resource, because others keep winning.
- **Fair lock:** waiting threads get the lock in arrival (FIFO) order. **Unfair (barging) lock:** a thread that arrives just as the lock is released may grab it before the queued ones.
- **Bounded concurrency:** at most K tasks run at once (pool size or semaphore permits).
- **Structured concurrency:** child tasks live inside a scope; the scope doesn't end until they all end, and failures/cancellation flow through it.
- **Virtual thread:** a cheap JDK-managed thread (JDK 21); blocking parks it and frees its carrier (an OS thread).

---

## 1. `Exchanger`: two threads swap objects at a meeting point

**One line:** `exchange(x)` waits until the partner thread also calls `exchange(y)`; then the first gets `y` and the second gets `x`.

**Analogy:** two trucks meet at a depot: the full trailer goes to the unloader, and the empty trailer goes back to the loader. Neither leaves until both have arrived.

**Real output** (a producer fills a buffer of 3; a consumer drains it; they swap full ↔ empty):
```
producer round 1 hands over [1, 2, 3]
consumer round 1 drains [1, 2, 3]
producer got back [] (empty buffer to refill)
producer round 2 hands over [4, 5, 6]
producer got back [] (empty buffer to refill)
consumer round 2 drains [4, 5, 6]
producer round 3 hands over [7, 8, 9]
producer got back [] (empty buffer to refill)
consumer round 3 drains [7, 8, 9]
exchange with nobody: TimeoutException
```
(Lines from the two threads interleave differently from run to run; the swaps are always paired.)

```java
Exchanger<List<Integer>> ex = new Exchanger<>();
// producer:  buf = ex.exchange(buf);      // gives the full list, receives the empty one
// consumer:  buf = ex.exchange(buf);      // gives the empty list, receives the full one
ex.exchange(x, 200, TimeUnit.MILLISECONDS) // TimeoutException if no partner comes
```
**Inside (simplified):** the first thread to arrive puts its item into a "slot" with CAS and parks. The second finds the slot, takes the item, leaves its own, and unparks the first. Under heavy contention the real class spreads threads over an "arena" of slots. Equivalent simple code (one pair only):
```java
class SimpleExchanger<T> {
  private T item; private boolean waiting;
  synchronized T exchange(T mine) throws InterruptedException {
    if (!waiting) { item = mine; waiting = true; while (waiting) wait(); T got = item; item = null; return got; }
    T theirs = item; item = mine; waiting = false; notifyAll(); return theirs;
  }
}
```
O(1) per exchange. **Use it for:** double-buffering between exactly two threads (fill one buffer while the other is drained), and genetic-algorithm style swaps. With more than two parties, use a `BlockingQueue` instead.

---

## 2. Deadlock vs livelock vs starvation

| | Threads moving? | Progress? | Typical cause | Fix |
|---|---|---|---|---|
| Deadlock | no (BLOCKED) | none | locks taken in different orders | one global lock order; `tryLock` with timeout |
| Livelock | **yes** (RUNNABLE) | none | everyone backs off and retries **in the same rhythm** | **random** back-off (jitter), a priority/tie-breaker |
| Starvation | yes | some threads only | unfair locks, priorities, long tasks hogging a pool | fair locks/queues, separate pools, time slicing |

### 2.1 Livelock: the pattern and what happened on the box
The demo (real code): two threads take their "first" lock, pause 1 ms, `tryLock` the other one, and if that fails, release and retry:
```java
first.lock();
try {
  LockSupport.parkNanos(1_000_000);                  // hold the first lock 1 ms, so both threads hold one each
  if (second.tryLock()) { try { done.incrementAndGet(); return; } finally { second.unlock(); } }
} finally { first.unlock(); }
retries.incrementAndGet();                           // "after you!" - both step back...
if (randomBackoff) LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(1_000, 200_000));
else LockSupport.parkNanos(1_000_000);               // ...and step forward again after exactly 1 ms
```
**Real output** (3 runs, all alike):
```
livelock (fixed 1 ms)     finished=2/2 retries=1 in 3 ms
livelock (random backoff) finished=2/2 retries=1 in 3 ms
```
The first attempt failed for both (that's the "after you" moment, `retries=1`), and then the OS woke the two threads a few microseconds apart, so one got both locks. **Lesson:** on a real JVM, scheduling jitter usually breaks perfect symmetry, which is why livelocks are rare in tests and appear in production under exactly-equal timing: two services retrying a conflicting write every 100 ms, two nodes in a leader election with the same timeout, Ethernet without random back-off. **The fix is randomness:** exponential back-off **with jitter** (R14's Resilience4j `RetryConfig` with `randomizedWaitFactor`). **(Real-world examples from memory, not run on the box)**

### 2.2 Starvation: unfair vs fair `ReentrantLock` (real output)
4 platform threads compete for one lock for 500 ms, each holding it for a short spin:
```
unfair lock: acquisitions per thread [24497, 39820, 26304, 49464] total=140085 max/min=2.0
fair   lock: acquisitions per thread [15773, 15759, 15748, 15732] total=63012 max/min=1.0
```
- **Unfair** (the default, and how `synchronized` behaves): about **2.2×** more total work, but one thread got 2× what another got. With more threads or longer holds, a thread can wait a very long time.
- **Fair** (`new ReentrantLock(true)`): perfectly even, but **55% less throughput**: every release hands the lock to a parked thread, which must wake up (a context switch), instead of letting an already-running thread grab it.

**Inside:** both use `AbstractQueuedSynchronizer` (a CAS on an `int state` + a FIFO queue of parked threads). Unfair `lock()` first tries `compareAndSet(0, 1)` (barging), and only queues if that fails. Fair `lock()` first checks `hasQueuedPredecessors()` and queues behind them. Simple equivalent:
```java
boolean tryAcquire(boolean fair) {
  if (state == 0 && (!fair || queue.isEmpty()) && CAS(state, 0, 1)) { owner = currentThread(); return true; }
  if (owner == currentThread()) { state++; return true; }   // re-entrant
  return false;                                             // caller enqueues and parks
}
```
O(1) uncontended; a CAS + park/unpark when contended.

### 2.3 Thread priorities on Linux (real output)
16 busy threads on 8 CPUs, half at `MIN_PRIORITY` (1), half at `MAX_PRIORITY` (10):
```
priorities on 8 CPUs, 16 threads: MIN_PRIORITY work=197,219,662  MAX_PRIORITY work=157,351,705  ratio=0.80
```
High priority did **not** get more CPU (the ratio is just noise). On Linux, HotSpot ignores Java priorities unless you run with `-XX:ThreadPriorityPolicy=1` as root. On Windows they map to OS priorities. Virtual threads ignore `setPriority` completely. **Never use priorities for correctness.** (The Linux flag detail is from memory, not run on the box.)

---

## 3. Scheduling with `ScheduledExecutorService` (real output)

**One line:** `scheduleAtFixedRate` aims at a fixed **grid** (0, p, 2p, ...); `scheduleWithFixedDelay` waits a fixed **gap** after each run ends. Neither ever runs the same task twice at once.

A task that takes 150 ms, scheduled every 100 ms:
```
fixedRate  (period 100 ms, task 150 ms) starts at ms ~ [0, 150, 300, 450]
fixedDelay (delay 100 ms, task 150 ms) starts at ms ~ [0, 250, 500, 750]
```
- **Fixed rate:** run 2 was due at 100, but run 1 was still busy until 150, so it started at 150 (late, never overlapping). Formula: `start[k] = max(k·p, start[k−1] + dur[k−1])`.
- **Fixed delay:** `start[k] = start[k−1] + dur[k−1] + delay`.

**The silent-death trap (real output):**
```
task that throws on run 3: runs=3 isDone=true
  future.get() -> java.lang.IllegalStateException: boom
```
After one exception the task is **never scheduled again**, and nothing is logged, because the exception is stored in the `ScheduledFuture` and nobody calls `get()`. **Fix:** wrap the body in `try { ... } catch (Throwable t) { log.error(...); }`. Spring's `@Scheduled` uses a `TaskScheduler` that logs the error and keeps the schedule (from memory, not run on the box).

**Inside:** `ScheduledThreadPoolExecutor` keeps a `DelayedWorkQueue` (a binary heap ordered by trigger time). A worker takes the head when its time comes, runs it, computes the next time and puts it back: O(log n) per run. A periodic task is re-queued only after it finishes, which is why runs never overlap.

**Spring Boot equivalents** (from memory, not run on the box): `@EnableScheduling` + `@Scheduled(fixedRate = 100)`, `fixedDelay`, `cron = "0 0 2 * * *"` with `zone = "Asia/Kolkata"`. The default scheduler has **one thread** (`spring.task.scheduling.pool.size=1`), so a slow job delays all others. With `spring.threads.virtual.enabled=true`, Boot 3.2+ runs scheduled tasks on virtual threads. In a cluster every node runs the job; use ShedLock or a DB lock so only one runs.

---

## 4. Structured concurrency (JDK 21 preview)

**One line:** fork subtasks inside a `try (var scope = ...)` block; `join()` waits for them; when the block ends, no subtask is left running.

**Analogy:** a team lead sends three people to get quotes. In "all must succeed" mode, if one calls to say "the office is closed", the lead calls the other two back at once. In "first answer wins" mode, the first quote received ends the errand and the others are called back.

```java
try (var scope = new StructuredTaskScope.ShutdownOnFailure()) {
  var a = scope.fork(() -> fetch("MSC", 100, false, ev));
  var b = scope.fork(() -> fetch("Maersk", 50, true, ev));      // fails after 50 ms
  var c = scope.fork(() -> fetch("ONE", 1000, false, ev));      // would take 1 s
  scope.join();
  scope.throwIfFailed();
}
```
**Real output:**
```
ShutdownOnFailure states: MSC=UNAVAILABLE Maersk=FAILED ONE=UNAVAILABLE
  throwIfFailed -> java.lang.IllegalStateException: Maersk down after 76 ms; events=[Maersk failed, ONE cancelled, MSC cancelled]
ShutdownOnSuccess result=Quote[carrier=Maersk, usd=800] after 90 ms
  events=[Maersk ok, MSC cancelled, ONE cancelled]
```
- The whole scope ended after **76 ms**, not 1,000 ms: the failure **interrupted** the siblings (they printed "cancelled").
- `UNAVAILABLE` = the subtask didn't complete (cancelled). `FAILED` = it threw.
- With `CompletableFuture.allOf`, the 1-second call would keep running after the failure unless you cancel it yourself, and `cancel(true)` on a `CompletableFuture` **does not interrupt** the running thread.
- Compile and run with `--enable-preview` on JDK 21. The API changed in later JDKs (JDK 25 uses `StructuredTaskScope.open(Joiner...)`), so check your version. **(The JDK 25 API is from memory, not run on the box)**
- **ScopedValue** (also preview in 21) is the structured replacement for `ThreadLocal`: the value is visible to forked subtasks and is automatically gone after the scope. (From memory, not run on the box.)

---

## 5. Exercise: make 10,000 API calls with at most 100 at a time

**One line:** the limit is set by the **remote** side (rate limits, its connection pool), not by how many threads you can create. Measure both time and peak concurrency.

The fake API: `Thread.sleep(20)` plus an `inFlight` counter that records the peak. Ideal time with 100 at once = 10,000 × 20 ms / 100 = **2,000 ms**.

**Real output:**
```
sequential (first 200 only)            time= 4037 ms  peak concurrent calls=    1  checksum=594
fixed pool of 100 platform threads     time= 2034 ms  peak concurrent calls=  100  checksum=29994
virtual threads + Semaphore(100)       time= 2044 ms  peak concurrent calls=  100  checksum=29994
CompletableFuture on a pool of 100     time= 2031 ms  peak concurrent calls=  100  checksum=29994
CompletableFuture, default common pool time= 2881 ms  peak concurrent calls=    7  checksum=2997
virtual threads, NO limit              time=   32 ms  peak concurrent calls=10000  checksum=29994
common pool parallelism = 7 (first-1000 run above)
```
(The common-pool line ran only the first 1,000 calls, so its checksum is different.)

What it shows:
- **Sequential** would take 10,000 × 20 ms = 200 s (200 calls took 4 s).
- The three bounded approaches all hit the ideal ~2,000 ms with a peak of exactly 100.
- **`supplyAsync` without an executor** uses the common `ForkJoinPool` (parallelism = CPUs − 1 = 7): only 7 calls at once, 1,000 calls took 2.9 s. Never do blocking I/O on the common pool.
- **Virtual threads with no limit** were fastest (32 ms!) because the fake API has no limit. A real API would see **10,000 simultaneous requests**: 429 Too Many Requests, a socket-exhaustion error, or a DoS on your partner. Virtual threads make threads cheap; they don't make the other side bigger.

**Which one to choose**
| Approach | Good | Watch out |
|---|---|---|
| Fixed pool of K | simple, familiar, K = concurrency | K platform threads (~1 MB stack each); queue is unbounded by default |
| Virtual threads + `Semaphore(K)` | cheapest threads, plain blocking code, limit stays explicit | acquire/release in `try/finally`; pinning in `synchronized` blocks on JDK 21 |
| `CompletableFuture` + pool of K | composition (`thenCombine`, timeouts) | always pass the executor; exceptions arrive wrapped in `CompletionException` |
| Reactive (Project Reactor `Flux.flatMap(call, K)`) | backpressure built in | different programming model |

Production extras (from memory, not run on the box): an `HttpClient` with a connection pool sized to K, a timeout on every call, retry with jitter for 429/503, a rate limiter (Resilience4j `RateLimiter`, or Guava) when the limit is "per second" rather than "at once", and results collected in submission order if needed.

**Inside `Semaphore`:** also AQS: `state` = permits left; `acquire()` CASes `state − 1` if > 0, else parks in the queue; `release()` CASes `state + 1` and unparks the next waiter. O(1) per call.

---

## 6. Exercise: concurrent file processing (real output)

200 files × 2,000 lines × 8 words (3.2 million words), word counts:
```
files=200 words=3200000 sequential 397 ms, virtual threads + ConcurrentHashMap/LongAdder 164 ms, same result=true
plain HashMap shared by 8 threads: total=2093177 (lost 1106823 counts), keys=18
```
- One virtual thread per file + `ConcurrentHashMap.computeIfAbsent(w, k -> new LongAdder()).increment()` gave **exactly** the sequential result, 2.4× faster on 8 CPUs.
- A plain `HashMap` shared by 8 threads **lost 1.1 million counts** and ended with **18 keys for 8 distinct words**: concurrent resizes and puts corrupted its internal table, so the same word exists in several buckets. No exception was thrown. This is why a race is worse than a crash.

**Why `LongAdder` and not `AtomicLong`:** under contention, `AtomicLong` makes every thread CAS the same memory word (retries). `LongAdder` gives contending threads separate cells and adds them up in `sum()`. Writes are faster, and reads are a bit slower and not an atomic snapshot.

**Design checklist for "process N files":** one task per file (or per chunk for huge files); bounded if each task holds memory (`Semaphore`); results merged with a concurrent map, or each task returns its own map and you merge after `join` (no shared state at all: often the cleanest); files read in streaming mode (`Files.lines`) for big inputs; failures collected per file, not killing the whole batch; and for CPU-heavy parsing, a pool sized to the CPUs instead of virtual threads.

---

## 7. Gotchas (quick list)
1. `Exchanger` is for exactly two parties; a third caller pairs with whoever is waiting.
2. Livelock needs **symmetry**; jitter breaks it. Always add jitter to retries.
3. Fair locks cost throughput (55% less here). Use them only when starvation is a real problem.
4. Thread priorities do nothing on Linux by default.
5. A scheduled task that throws is silently cancelled forever.
6. `scheduleAtFixedRate` never overlaps runs: a slow task makes later runs late, not parallel.
7. `CompletableFuture.supplyAsync` without an executor = the common pool = CPUs − 1 threads.
8. `cancel(true)` on a `CompletableFuture` doesn't interrupt the running task. Structured concurrency does.
9. Unlimited virtual threads = unlimited load on the downstream system.
10. A shared `HashMap` under concurrent writes loses data and corrupts silently.
11. `StructuredTaskScope` is a preview API in JDK 21 and changed later.

## 8. Interview questions and answers
1. **Deadlock vs livelock vs starvation?** No one moves / everyone moves but nothing completes / some threads never get a turn.
2. **How do you prevent livelock?** Random back-off (jitter), or a deterministic tie-breaker (e.g. lower id wins).
3. **What's a fair lock, and why isn't it the default?** FIFO hand-over; it prevents starvation but costs throughput (measured: 63k vs 140k acquisitions).
4. **When is `Exchanger` useful?** Double buffering between a producer and a consumer.
5. **fixedRate vs fixedDelay?** Grid vs gap. Neither overlaps runs of one task.
6. **What happens when a scheduled task throws?** It's cancelled; the exception is kept in its future.
7. **What is structured concurrency?** Subtasks bound to a scope: they finish or are cancelled before the scope exits, and errors propagate. `ShutdownOnFailure` / `ShutdownOnSuccess`.
8. **How do you make 10,000 calls with at most 100 in flight?** A pool of 100, or virtual threads + `Semaphore(100)`, or `CompletableFuture` on a 100-thread executor. Time ≈ N × latency / K.
9. **Why not just use virtual threads with no limit?** The downstream service becomes the bottleneck (rate limit, connection exhaustion).
10. **`ConcurrentHashMap` + `LongAdder` vs `AtomicLong`?** LongAdder spreads contention over cells; better for hot counters.
11. **Do Java thread priorities work?** Not on Linux by default; never rely on them.

## 9. Scenario questions
1. **"Our nightly job stopped running weeks ago and nobody noticed."** A `ScheduledExecutorService` task threw once. Catch `Throwable` inside, log it, and add a heartbeat metric/alert.
2. **"The partner API started returning 429 after we moved to virtual threads."** The old pool size used to be the implicit limit. Add a `Semaphore` or a rate limiter with the partner's limit.
3. **"Two instances keep retrying a conflicting update every 100 ms and both keep failing."** A livelock. Add jittered exponential back-off, or a tie-breaker.
4. **"One tenant's small jobs wait minutes behind another tenant's huge jobs."** Starvation in a shared pool. Separate pools/queues per tenant, or fair scheduling, or limit big jobs.
5. **"Word counts are slightly wrong only in production."** A shared non-thread-safe map. Use per-task maps merged at the end, or `ConcurrentHashMap` with `merge`/`LongAdder`.
6. **"Quote aggregation should fail fast if any carrier fails, and stop the others."** `StructuredTaskScope.ShutdownOnFailure` (JDK 21 preview), or `CompletableFuture` with manual cancellation and interruption-aware tasks.

## 10. Revision summary
- `Exchanger`: two threads swap at a meeting point; timeout if no partner.
- Livelock = busy but no progress; fixed by jitter. On the box, jitter broke the symmetry after 1 retry.
- Unfair lock: 140k acquisitions, uneven (2×). Fair: 63k, perfectly even.
- Priorities: no effect on Linux (ratio 0.80).
- fixedRate `max(k·p, prevEnd)` → 0, 150, 300, 450. fixedDelay `prevEnd + d` → 0, 250, 500, 750. A thrown exception silently stops the schedule.
- Structured concurrency: failure after 50 ms cancelled siblings; the scope ended in 76 ms instead of 1 s.
- 10,000 calls × 20 ms at 100 at once ≈ 2,000 ms with pool, semaphore or CF+pool. The common pool gave 7 at once. No limit gave 10,000 at once.
- 200 files: CHM + LongAdder exact and 2.4× faster; a shared HashMap lost 1.1M counts and had 18 keys for 8 words.

Practice: [day-R03-practice.md](day-R03-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).
