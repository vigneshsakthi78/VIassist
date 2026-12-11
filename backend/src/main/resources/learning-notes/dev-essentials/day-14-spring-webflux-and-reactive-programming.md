# Dev Essentials Day 14: Spring WebFlux and Reactive Programming (Mono and Flux, operators, backpressure, schedulers, errors and retries, blocking pitfalls, hot and cold, Context, WebClient, the Netty event loop, testing with StepVerifier, and virtual threads vs reactive)

**Goal:**
- Understand **reactive programming**: you describe a pipeline of steps over values that arrive **later**, and nothing runs until someone **subscribes** and **asks for data** (`request(n)`).
- Use Project Reactor's two types, **`Mono`** (0 or 1 value) and **`Flux`** (0 to N values), and the operators you meet in every WebFlux codebase: `map`, `filter`, `flatMap`, `concatMap`, `zip`, `reduce`, `buffer`, `take`, `onErrorResume`, `retryWhen`, `timeout`.
- Know what **backpressure** really is (a demand count that flows upstream), how **schedulers** move work between threads, why **one blocking call on an event-loop thread** slows every request, and how to wrap blocking code safely.
- Know **when to choose WebFlux, and when Spring MVC on virtual threads is the simpler answer** (Java 21).
- Ready for: "Mono vs Flux?", "What is backpressure?", "flatMap vs concatMap?", "publishOn vs subscribeOn?", "What happens if you block in WebFlux?", "Cold vs hot?", "How do you test reactive code?", "WebFlux or virtual threads?", "What does `subscribe()` do?", "How do you retry with backoff?".

**How this relates to the others:** [Day 12](day-12-grpc-and-protobuf.md) and [Day 13](day-13-graphql.md) streamed data too (gRPC streams, GraphQL subscriptions); the [backend track](../backend/INDEX.md) covers Spring MVC, thread pools and `CompletableFuture`; the [Java track](../java-dsa/) covers threads and lambdas. Today is the "non-blocking" way to build the same REST services.

**How this was verified, honestly:**
- **The real library:** **reactor-core 3.9.0** and **reactor-test 3.9.0** (the latest release on Maven Central on 9 Dec 2026), with `reactive-streams 1.0.4` and `jspecify 1.0.0`, downloaded into `/tmp` (no Maven on the box, so the jars were fetched with `curl` from Maven Central) and deleted afterwards.
- `ReactorLab.java`: 11 sections of real Reactor code (laziness, 14 operators, flatMap vs concatMap in **virtual time**, request(n) traces, overflow strategies, errors, retry with backoff, schedulers with thread names, the real "block() is not supported" error, hot vs cold, Context, 10,000 virtual threads vs 10,000 `Mono.delay`s). Same output on 6 runs (md5 `8e620d59`); the pasted output is a 7th run. Timing lines print only "under 2 s: true", never raw milliseconds, so they repeat.
- `MiniFlux.java`: a **tiny Reactor written by hand on the JDK's `java.util.concurrent.Flow`** (4 sources and 20 operators, real `request(n)` accounting, no libraries). Same output on 6 runs (md5 `49cfd2c4`).
- `FlowLab.java`: what the JDK itself ships (`CompletableFuture`, `Flow` + `SubmissionPublisher`) and a simulated event loop. Same output on 6 runs (md5 `3fb8a10d`).
- **Independent check** (`xcheck.py`, seed 2414): **3,000 random pipelines** (1–6 operators, a subscriber asking for 1, 2, 3 or 5 items at a time, or unbounded) run three ways: **MiniFlux**, the **real Reactor 3.9.0**, and a **plain-Python list model**: **0 differ** in any pair, and **0** backpressure violations (more items than requested) or double terminals in either Java version. A second seed (77) also gave 0. A test of the test spoils 30 answers and it counts exactly **30**.
- **Not run on the box, from memory:** Spring WebFlux, `WebClient`, Reactor Netty, R2DBC, Spring Boot settings, Spring MVC with virtual threads, BlockHound and the debug agent. Those parts are labelled.
- **What I changed after a run, disclosed:**
  - `ReactorLab` Section 8 first used `Mono.just(x).block()` inside a parallel thread to show the "blocking is not supported" error, and **no error came**: `Mono.just` overrides `block()` and returns its value without waiting. I kept that line as a lesson and added a `Mono.delay(...).block()`, which does throw. I also removed a pointless `Schedulers.parallel() == null` check from Section 6 (the output didn't change).
  - `MiniFlux`'s first run printed `TWO TERMINALS` for `reduce`, `count`, `defaultIfEmpty` and `onErrorReturn` with a subscriber asking for 1 at a time: the subscriber's next `request(1)`, made **inside** `onNext`, re-entered the stage and completed it a second time. I added a `flushing` guard (re-entrancy is the classic reactive bug; Reactor guards it with its `WIP` counters).
  - The same run showed one extra `request(1)` to the source: my "dropped an item, so ask for one more" rule compared the demand before and after `onNext`, which a re-entrant request also changes. I now count emitted items instead. `reduce` and `count` also forwarded the subscriber's `request(1)` to a source that already had an unbounded request; they no longer do. All three fixes came **before** the cross-check, which then gave 0 differ on its first run.
  - `FlowLab` Section 3 was first written with confusing flags and mixed "finish time" with "response time"; I rewrote it with a priority queue and response times only.
  - `xcheck.py` printed "seed 2414" for a run with seed 77; I fixed the label.

---

## 1. Words you need today
> **In one line:** a **publisher** produces values, a **subscriber** consumes them, and the **subscription** between them carries the subscriber's **demand** (`request(n)`) up and the values down.
>
> **Picture:** a tap and a glass. The glass (subscriber) says "give me 3 sips" (request 3); the tap (publisher) may pour at most 3; when the glass is empty it asks again. Nothing pours until a glass is put under the tap (subscribe).

- **Synchronous / blocking:** the thread waits (does nothing) until a call returns, e.g. a JDBC query holds its thread for 50 ms.
- **Asynchronous / non-blocking:** the call returns at once and the result comes later through a **callback** (a function you handed over); the thread is free in the meantime.
- **Reactive programming:** writing code as a **pipeline of operators over streams of values** that arrive asynchronously, with built-in error handling and **backpressure**.
- **Reactive Streams:** a small standard (4 Java interfaces, also in the JDK as `java.util.concurrent.Flow` since Java 9): `Publisher`, `Subscriber`, `Subscription`, `Processor`. Rules: nothing is sent before `request(n)`; never more than requested in total; signals in order `onSubscribe onNext* (onComplete | onError)?`.
- **Signal:** one of `onSubscribe`, `onNext(value)`, `onComplete`, `onError(e)`. **Terminal signal:** `onComplete` or `onError`; at most one, after which nothing more comes.
- **Demand:** the running total the subscriber has asked for minus what it received. **Unbounded demand:** `request(Long.MAX_VALUE)`, "send everything".
- **Backpressure:** the consumer controls the speed through demand, so a fast producer can't flood a slow consumer.
- **Project Reactor:** the reactive library used by Spring (from Pivotal/VMware/Broadcom). **`Mono<T>`:** a publisher of 0 or 1 value. **`Flux<T>`:** 0 to N values.
- **Operator:** a method like `map` that returns a new `Mono`/`Flux` wrapping the old one. **Assembly time:** when you chain operators (nothing runs). **Subscription time:** when `subscribe()` is called (the chain is wired up). **Execution:** values flowing.
- **Cold publisher:** starts from scratch for each subscriber (an HTTP call, `Flux.range`). **Hot publisher:** emits whether or not anyone listens; late subscribers miss earlier values (a sink, a stock ticker).
- **Scheduler:** Reactor's thread pool abstraction: `Schedulers.parallel()` (CPU work, one thread per core), `Schedulers.boundedElastic()` (blocking work, capped pool), `Schedulers.single()`, `Schedulers.immediate()`.
- **`publishOn` / `subscribeOn`:** operators that move execution to a scheduler (Section 8).
- **Event loop:** a thread that runs many short tasks from a queue, one after another, never waiting; Netty uses a few of them (about one per core) to serve thousands of connections.
- **Netty:** the non-blocking network library under Spring WebFlux, gRPC-Java and many others. **Reactor Netty:** Reactor's HTTP client/server on Netty.
- **Spring WebFlux:** Spring's reactive web framework (since Spring 5, 2017), the alternative to Spring MVC. **`WebClient`:** its non-blocking HTTP client.
- **R2DBC:** reactive (non-blocking) database drivers, because JDBC is blocking.
- **Virtual thread:** a cheap JVM-managed thread (Java 21, JEP 444); blocking it only parks it, its carrier OS thread runs something else.
- **Prefetch / replenish:** an operator asks upstream for a batch (prefetch, often 32 or 256) and asks for more when 75% is used (replenish).
- **Fusion:** Reactor's optimisation where neighbouring operators share one queue or skip the request protocol; it changes how many `request` calls you see, never which values you get.
- **StepVerifier / virtual time:** reactor-test's tool for asserting signals, with a fake clock so `delay(10 minutes)` tests run instantly.

## 2. Why reactive: the thread-per-request problem
> **In one line:** in classic Spring MVC each request holds one thread for its whole life, including the time it only waits for the database; reactive (or virtual threads) frees the thread while it waits.
>
> **Picture:** a restaurant where each waiter stays at one table until the guests finish (thread per request) vs waiters who take an order, hand it to the kitchen and serve other tables meanwhile (event loop).

- Spring MVC on Tomcat: default 200 worker threads (from memory: `server.tomcat.threads.max=200`). A request that spends 2 ms of CPU and 98 ms waiting on a database still holds a thread for 100 ms, so 200 threads serve at most about **2,000 requests per second**, while the CPU is mostly idle.
- More threads? Each platform thread reserves stack memory (about 1 MB by default on 64-bit Linux, from memory, `-Xss`) and costs a context switch; 10,000 OS threads hurt.
- **Reactive answer (2017+):** a few event-loop threads, never blocked; every wait becomes a callback, expressed as `Mono`/`Flux` pipelines.
- **Java 21 answer:** **virtual threads**: write normal blocking code; the JVM parks the virtual thread while it waits (Section 13).
- Reactive also gives you **backpressure and streaming** (server-sent events, streaming JSON, Kafka/RSocket pipelines), which virtual threads don't.

### Dry run: 5 requests on one event loop, simulated
`FlowLab` Section 3 (below) runs five requests that arrive 1 ms apart on ONE thread, each needing 1 ms of CPU, where request 2 also needs a 200 ms database call:
1. **Blocking on the loop:** request 2's 200 ms call holds the only thread, so requests 3, 4 and 5 wait behind it: response times **1, 201, 201, 201, 201 ms**.
2. **Offloaded:** the loop hands the call to a worker pool and returns at once; requests 3–5 take **1 ms** each and request 2 takes 202 ms (its own wait plus a 1 ms callback).

One blocking call on an event loop makes **everyone** on that loop slow. That is the number-one WebFlux production bug (Section 9).

## 3. Mono and Flux: nothing happens until you subscribe
> **In one line:** building a pipeline is writing a recipe; `subscribe()` (or `block()`, or Spring returning it to the client) is cooking it, and every subscribe cooks it again.
>
> **Picture:** a recipe card: writing "chop onions" doesn't chop anything; each cook who follows the card chops their own onions.

- `Mono.just(x)` takes an **already computed** value: `Mono.just(work())` runs `work()` at assembly time, even if nobody subscribes (Section 1 of the real output: "work() ran for just" printed before any subscribe).
- `Mono.fromCallable(() -> work())`, `Mono.defer(() -> ...)`, `Flux.defer` run the code **per subscription**: subscribing twice ran it twice.
- `Mono.empty()` (no value, completes), `Mono.error(e)`, `Flux.range`, `Flux.fromIterable`, `Flux.interval(Duration)` (a tick every period, on the parallel scheduler).
- `subscribe(onNext, onError, onComplete)` starts it. **Always pass an error handler**; without one, an error is logged as "Operator called default onErrorDropped" (from memory) and lost.
- `block()` subscribes and **waits** for the value: fine in `main`, tests and batch jobs, **forbidden on event-loop threads** (Section 9).
- In WebFlux you **don't** subscribe yourself: you **return** the `Mono`/`Flux` from the controller and the framework subscribes when the response is written. A `Mono` created but neither returned nor subscribed does nothing (a classic "my save never happened" bug).

## 4. The operators you need (all run on the real Reactor below)
> **In one line:** operators are the Stream API for values that arrive over time: transform, filter, combine, collect, and control errors and time.
>
> **Picture:** stations on a factory conveyor belt; each station does one job to each item and passes it on.

| Need | Operator | Real result in the lab |
|---|---|---|
| change each value | `map(f)` | `range(1,10).filter(even).map(x*x)` → `[4, 16, 36, 64, 100]` |
| keep some | `filter(p)` | |
| one async call per value | `flatMap(f)` (concurrent, order **not** kept), `concatMap(f)` (one at a time, order kept), `flatMapSequential(f)` (concurrent, order kept) | Section 3 of the output |
| combine pairwise | `zip(a, b, f)`: stops at the shorter | `zip("a","b","c" ; 1,2)` → `[a1, b2]` |
| fold to one value | `reduce(seed, f)`, `count()`, `collectList()`, `collectMap` | sum 1..100 = 5050 |
| running total | `scan(f)` (emits the first value as is), `scan(seed, f)` (emits the seed first) | `[5, 6, 10]` and `[0, 5, 6, 10]` |
| batches | `buffer(n)`, `window(n)`, `bufferTimeout(n, d)` | `[[1, 2, 3], [4, 5, 6], [7, 8]]` |
| duplicates | `distinct()` (remembers all: memory grows), `distinctUntilChanged()` (only the last) | `[3, 1, 2]` and `[1, 2, 1]` |
| slices | `take(n)`, `skip(n)`, `takeWhile(p)`, `skipWhile(p)`, `takeUntilOther(p)` | `[3, 4, 5]` |
| nothing came | `defaultIfEmpty(v)`, `switchIfEmpty(other)` | `[-1]` |
| errors | `onErrorReturn`, `onErrorResume`, `onErrorMap`, `retry(n)`, `retryWhen(Retry.backoff(...))`, `timeout(d)` | Section 5–6 |
| side effects (logging, metrics) | `doOnNext`, `doOnError`, `doOnSubscribe`, `doOnRequest`, `doFinally`, `log()` | |
| several sources | `merge` (interleaved), `concat` (one after another), `zip`, `combineLatest`, `Mono.zip(a, b)` (parallel calls) | |
| start / end values | `startWith(v)`, `concatWithValues(v)` | |

### Dry run: flatMap vs concatMap vs flatMapSequential (virtual time)
Items 1, 2, 3; item i takes (4 − i) seconds (so item 1 is the slowest):
1. **flatMap** subscribes to all three inner calls at once; results come as they finish: r3 at 1 s, r2 at 2 s, r1 at 3 s → `[r3@1s, r2@2s, r1@3s]`. Fast, **order lost**.
2. **concatMap** waits for each inner call before starting the next: r1 at 3 s, r2 at 3 + 2 = 5 s, r3 at 5 + 1 = 6 s → `[r1@3s, r2@5s, r3@6s]`. Order kept, **slow** (the times add up).
3. **flatMapSequential** runs all three at once but **holds back** early results until the earlier ones are out: everything at 3 s, in order → `[r1@3s, r2@3s, r3@3s]`.

Interview line: "flatMap for parallel calls when order doesn't matter (with a concurrency limit, `flatMap(f, 8)`); concatMap when order or one-at-a-time matters (writes to the same row); flatMapSequential for parallel calls with order."

**`flatMap` concurrency:** by default it subscribes to up to **256** inners at once (from memory: `Queues.SMALL_BUFFER_SIZE`); for "call a downstream service per item", always pass a limit (`flatMap(this::callApi, 10)`) or you can open 256 calls at once against a service that allows 20.

## 5. Backpressure: demand flows up, data flows down
> **In one line:** every subscriber says how many items it can take (`request(n)`); each operator passes that number upstream (sometimes changed), and the source never sends more than asked.
>
> **Picture:** a conveyor belt where each worker raises a card "3 more" to the worker before them; the first worker only puts items on the belt when a card is up.

### Dry run: a subscriber that asks for 3 at a time (real Reactor, Section 4 of the output)
`Flux.range(1, 8).doOnRequest(log).filter(x != 4).map(x * 10)`, subscriber requests 3 at the start and 3 more after every 3 items:
1. Subscriber `request(3)` → map → filter → source sees `request(3)`.
2. Source emits 1, 2, 3 → `onNext 10, 20, 30`. The subscriber asks for 3 more.
3. Source emits 4: the filter drops it. You might expect the filter to ask for one more (`request(1)`) to make up for it; here the source saw **no extra request**: Reactor **fused** `range` and `filter` (the filter tells the source "not accepted", and the source sends the next one without using up demand). The values 5, 6, 7 arrive → `onNext 50, 60, 70`.
4. `request(3)` again: 8 arrives, the source is empty → `onComplete`.

Without fusion (my `MiniFlux` below, and Reactor when fusion is not possible) the filter does exactly the "ask for one more" step: `range:1:8 filter%:3, chunk 2` shows `source request(2), source request(1) x4, source request(2), source request(1) x2`. **Same values either way**; the cross-check proves it on 3,000 pipelines.

### How operators change demand (real numbers from the lab)
- **`limitRate(4)`** over an unbounded subscriber: the source saw `[4, 3, 3, 3, 3, 3, 3]`: first 4, then **refills 3 when 75% is used**. Use it to stop an unbounded subscriber from asking a database cursor for everything at once.
- **`take(5)`** on `range(1, 1000)`: the source saw one `request(5)` (Reactor 3.5+ caps the demand at n; older versions passed the full demand through, from memory) and was then **cancelled**.
- **`publishOn(scheduler, 8)`**: prefetch **8**, then refills of **6** (8 − 8/4): `[8, 6, 6, 6, ...]`. The default prefetch is 256 (from memory, `Queues.SMALL_BUFFER_SIZE`).
- **`reduce`, `count`, `collectList`** request **unbounded**: they need everything anyway (and hold it in memory for `collectList`).

### When the producer can't slow down (real overflow strategies)
A hot source (`Flux.interval`, a sensor, a Kafka consumer without pause) emits 1 item per ms for 50 ms; the consumer takes 10 ms per item (virtual time):

| Strategy | Real result | When |
|---|---|---|
| `onBackpressureBuffer(5)` | got **6 items `[0..5]`, then `OverflowException`** (the 7th item found 5 waiting; the error is delivered after the buffered items) | short bursts; an unbounded buffer = an OutOfMemoryError later |
| `onBackpressureDrop()` | got **5 items `[0, 10, 20, 30, 40]`**, the rest dropped | metrics, mouse moves, "latest price" feeds |
| `onBackpressureLatest()` | got **6 items `[0, 9, 19, 29, 39, 49]`**: when the consumer asks, it gets the newest waiting item | dashboards, status updates |

## 6. Errors: terminal, and handled with operators
> **In one line:** an error ends the stream (no more values, ever); you turn it into a fallback value, a fallback stream, a retry, or a different exception.
>
> **Picture:** a broken conveyor belt stops for good; you can put a spare item in the box (`onErrorReturn`), switch to the backup belt (`onErrorResume`), or restart the belt (`retry`).

Real results for `range(1, 5).map(x == 3 ? throw : x)`:
- plain: `onNext 1, onNext 2, onError bad 3` (and `onComplete` is **never** called; 4 and 5 are never produced).
- `onErrorReturn(-1)` → `[1, 2, -1]`; `onErrorResume(e -> Flux.just(100, 200))` → `[1, 2, 100, 200]`.
- `onErrorContinue` → `[1, 2, 4, 5]`: drops the bad item and goes on. It sounds handy but works through a hidden context flag that only some operators honour (from memory: the Reactor docs warn against it); prefer catching inside a `flatMap`: `flatMap(x -> call(x).onErrorResume(e -> Mono.empty()))`.
- `retry(2)` on a call that fails twice: `ok on try 3` (retry **resubscribes**, so the call runs again: only safe when the call is idempotent). `retry(1)`: `block()` threw `try 2 failed`.
- `doFinally` reports **how** it ended: `onComplete`, `onError` or **`cancel`** (after `take(2)` the upstream was cancelled, real).
- `retryWhen(Retry.fixedDelay(3, 2 s))` in virtual time: attempts at **t = 0, 2000, 4000, 6000 ms**, then `Retries exhausted: 3/3`. In production use `Retry.backoff(3, Duration.ofMillis(200)).maxBackoff(...).jitter(0.5)` (exponential with jitter, from memory) and filter which errors to retry (`.filter(e -> e instanceof WebClientRequestException)`): never retry a 400.
- `timeout(Duration)`: `Mono.never().timeout(5 s)` failed with `TimeoutException` after exactly 5 virtual seconds (StepVerifier passed).

## 7. Testing with StepVerifier and virtual time
> **In one line:** `StepVerifier` subscribes, checks each expected signal in order, and fails the test on anything else; virtual time lets a 1-hour timeout test run in milliseconds.
>
> **Picture:** a checklist at the end of the conveyor: "first a 1, then a 2, then the end bell", with a remote control that fast-forwards the clock.

```java
// shape of a test (the lab's Section 6 runs this pattern for real)
StepVerifier.create(service.find(101))          // subscribes
    .expectNext(new Doc(101, "manual"))
    .verifyComplete();                          // also: .expectError(NotFound.class).verify(), .expectNextCount(3), .thenCancel()

StepVerifier.withVirtualTime(() -> callWithRetry())   // the Supplier matters: operators must be created AFTER the fake clock is installed
    .expectSubscription()
    .thenAwait(Duration.ofSeconds(10))          // fast-forward
    .expectError().verify();
```
- Without `verify()` (or a `verify...` method) **nothing runs**: the test passes while checking nothing.
- `withVirtualTime` needs the pipeline built **inside** the supplier; a `Mono` built earlier already captured the real clock.
- Also: `TestPublisher` (a controllable source), `PublisherProbe` (was this branch subscribed?), from memory.

## 8. Schedulers: which thread runs my code?
> **In one line:** by default everything runs on the thread that subscribed or emitted; `publishOn` switches the thread for the operators **after** it, `subscribeOn` switches the thread where the **subscription starts** (so the source runs there).
>
> **Picture:** a relay race: `publishOn` is a baton handover in the middle of the track (runners after it are new); `subscribeOn` decides who runs the first leg.

Real thread names from the lab (two single-thread schedulers named A and B):
1. `range.map1.publishOn(A).map2`: `map1` on **main**, `map2` on **A**.
2. `range.map1.subscribeOn(A).map2`: **both** on A (the whole chain starts on A).
3. `.subscribeOn(A).subscribeOn(B).publishOn(B)`: `map1` on **A**: with two `subscribeOn`s, **the one nearest the source wins**; `map2` on B because of `publishOn(B)`.
- `Mono.fromCallable(...).subscribeOn(boundedElastic())` ran on a thread named `boundedElastic-N`: **the** way to call blocking code (JDBC, a legacy SDK, file IO) from reactive code.
- Real sizes on this box: `parallel()` has **one thread per CPU core**; `boundedElastic()` is capped at **10 × cores** threads with a queue of **100,000** tasks per thread.
- Thread names like `A-2`, `B-3`: the number after the dash comes from a counter, so it depends on how many scheduler threads were created before (the same on every run here).
- `ThreadLocal`s (MDC logging, security context) **don't follow** a value across threads; use Reactor's **Context** (Section 11) and Micrometer context propagation (from memory: `Hooks.enableAutomaticContextPropagation()` since Reactor 3.5.3).

## 9. Blocking pitfalls (the bugs that hit production)
> **In one line:** never block an event-loop or parallel thread; wrap blocking calls in `fromCallable(...).subscribeOn(boundedElastic())`, or don't use WebFlux for a blocking stack.
>
> **Picture:** a single toll booth on a highway: if the attendant stops to take a phone call, every car queues.

- **`block()` inside a reactive thread:** Reactor throws: real message: *"block()/blockFirst()/blockLast() are blocking, which is not supported in thread parallel-N"*. It checks `Schedulers.isInNonBlockingThread()` (real: `false` on main, `true` on a parallel thread). Reactor Netty's event loops are non-blocking threads too (from memory).
- **But not every block is caught:** `Mono.just(1).block()` inside a parallel thread returned **1 with no error** (real): `Mono.just` overrides `block()` because its value is already there. Reactor only catches `block()`; a JDBC call, `Thread.sleep`, `RestTemplate`, `synchronized` waits and `Files.readAllBytes` are **not detected**. Tool: **BlockHound** (a Java agent that throws when a blocking JDK method runs on a non-blocking thread; from memory: `BlockHound.install()` in tests).
- **JDBC/JPA in WebFlux:** blocking. Options: R2DBC (Spring Data R2DBC, no lazy loading, no JPA), or wrap repository calls on `boundedElastic` (then you have thread-per-call again, capped), or use Spring MVC.
- **`subscribe()` inside a controller or service** ("fire and forget"): the work loses the request's context and errors, and isn't tied to the response. Return the publisher and chain it (`then`, `flatMap`).
- **Heavy CPU work on the event loop** (a 300 ms PDF render, big JSON, bcrypt): also blocks it; move it to `parallel()` with `publishOn`.
- **Losing errors:** `subscribe(x -> ...)` with no error callback.
- **`collectList()` on a huge stream:** memory; stream it (`Flux` response with `application/x-ndjson` or SSE).

## 10. Cold vs hot, and caching
> **In one line:** cold = each subscriber gets its own run from the start; hot = one shared run that late subscribers join in the middle.
>
> **Picture:** a movie on demand (cold) vs a live TV channel (hot).

- Real: `Flux.range(1, 3)` gave both subscribers `[1, 2, 3]` (cold). A `Sinks.many().multicast()` sink: the early subscriber got `[e1, e2]`, the late one only `[e2]` (hot).
- **Every subscribe re-runs a cold pipeline:** `Mono.fromCallable` subscribed twice called twice. Subscribing twice to a `WebClient` `Mono` = **two HTTP calls**, a common cause of "why is the API called twice?".
- `.cache()` turns it into "run once, replay to everyone": 3 subscribes to the cached Mono added **1** call (real). `share()` and `publish().refCount()` share one live run; `replay(n)` keeps the last n for late subscribers (from memory).
- **Sinks** (`Sinks.one()`, `Sinks.many().unicast()/multicast()/replay()`) are how you push values from non-reactive code (a listener, a callback) into a Flux; check the `EmitResult` of `tryEmitNext`.

## 11. Context: the reactive replacement for ThreadLocal
> **In one line:** values like the user, tenant or trace id travel with the **subscription**, not the thread; you write them with `contextWrite` at the bottom of the chain and read them upstream with `deferContextual`.
>
> **Picture:** a note pinned to the order ticket that goes to every station, whoever works it, instead of a note on one worker's desk.

- Real: `Mono.deferContextual(ctx -> "user=" + ctx.get("user")).contextWrite(Context.of("user", "vicky"))` → `user=vicky`; without `contextWrite` → `user=none`.
- Context flows **from the subscriber up**: `contextWrite` affects the operators **above** it. Spring Security's reactive `ReactiveSecurityContextHolder` uses it (from memory).
- It is immutable: each write returns a new Context.

## 12. Spring WebFlux and WebClient (from memory, not run on the box)
> **In one line:** the same `@RestController` style as Spring MVC, but methods return `Mono`/`Flux`, the server is Reactor Netty on a few event-loop threads, and outbound calls use `WebClient`.
>
> **Picture:** the same restaurant menu (annotations) with a different kitchen (non-blocking).

```java
// from memory, not run on the box (needs spring-boot-starter-webflux)
@RestController @RequestMapping("/docs")
class DocController {
    private final DocRepository repo;            // ReactiveCrudRepository<Doc, Long> (Spring Data R2DBC or reactive MongoDB)
    private final WebClient vessels;             // built once: WebClient.builder().baseUrl("http://vessel-service").build()

    @GetMapping("/{id}")
    Mono<DocView> one(@PathVariable long id) {
        return repo.findById(id)
            .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND)))
            .flatMap(doc -> vessels.get().uri("/vessels/{id}", doc.vesselId())
                    .retrieve()                                       // 4xx/5xx become WebClientResponseException
                    .bodyToMono(Vessel.class)
                    .timeout(Duration.ofSeconds(2))
                    .retryWhen(Retry.backoff(2, Duration.ofMillis(200)).filter(e -> e instanceof WebClientRequestException))
                    .map(v -> new DocView(doc, v.name())));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)   // server-sent events: one event per document
    Flux<Doc> stream() { return repo.findAll().delayElements(Duration.ofMillis(10)); }

    @GetMapping("/legacy/{id}")
    Mono<String> legacy(@PathVariable long id) {                        // a blocking SDK, wrapped correctly
        return Mono.fromCallable(() -> legacySdk.fetch(id)).subscribeOn(Schedulers.boundedElastic());
    }
}
```
- **Parallel calls:** `Mono.zip(userMono, ordersMono, (u, o) -> ...)` runs both HTTP calls at the same time; chaining them with `flatMap` runs them one after the other.
- **WebClient vs RestTemplate vs RestClient:** `RestTemplate` is blocking and in maintenance; `RestClient` (Spring 6.1) is the modern **blocking** client for Spring MVC; `WebClient` is non-blocking (also usable from MVC). Configure timeouts on the underlying `HttpClient` (connect timeout, response timeout) and the connection pool (Reactor Netty's default max connections is from memory `2 × cores`, min 16, per host).
- **Functional endpoints:** `RouterFunction` + `HandlerFunction` instead of annotations.
- **Netty event loops:** Reactor Netty uses about one event-loop thread per core (names like `reactor-http-nio-1` or `-epoll-1`, from memory); each thread serves many connections through `epoll`/selectors. A request's whole pipeline runs on its connection's loop unless you `publishOn`.
- **Error handling:** `@ExceptionHandler` / `@ControllerAdvice` work as in MVC; `onErrorResume` for local fallbacks.
- **Debugging:** reactive stack traces show operator internals, not your code. Use `.checkpoint("load doc")`, `Hooks.onOperatorDebug()` (slow, dev only), or the `reactor-tools` `ReactorDebugAgent` (low cost, from memory), and `.log()` to print signals.
- **Spring Boot settings (from memory):** `spring-boot-starter-webflux` alone gives Netty; with both web starters on the classpath, Spring Boot picks **MVC**.

## 13. Virtual threads vs reactive (Java 21)
> **In one line:** virtual threads let you keep simple blocking code and still handle thousands of waiting requests; reactive is still the tool for streaming, backpressure and fan-out pipelines, but it costs readability.
>
> **Picture:** reactive = a juggler who never holds a ball; virtual threads = thousands of cheap assistants who can each hold a ball and wait.

- Real: **10,000 virtual threads** each sleeping 100 ms finished **in under 2 s**, using **no more carrier threads than CPU cores**; **10,000 `Mono.delay(100 ms)`** with `flatMap(…, 10_000)` also finished in under 2 s. Both scale for waiting; the code is the difference.
- **How a virtual thread works:** its stack lives on the heap as a **continuation**; when it blocks on IO, `sleep` or a `java.util.concurrent` lock, the JVM **unmounts** it from its carrier (a `ForkJoinPool` platform thread, one per core by default) and mounts another. Cost: about 1 KB to start, growing with the stack, vs about 1 MB reserved for a platform thread (from memory).
- **Pinning (JDK 21–23):** blocking inside a `synchronized` block (or a native call) keeps the carrier pinned; with few carriers that stalls everything. JDK 24 (JEP 491) removed the `synchronized` case (from memory); on JDK 21 prefer `ReentrantLock` around blocking calls, and watch `-Djdk.tracePinnedThreads=full` (JDK 21).
- **Spring Boot 3.2+:** `spring.threads.virtual.enabled=true` runs Tomcat requests, `@Async` and schedulers on virtual threads (from memory).
- **Don't pool virtual threads** and don't use them for CPU-heavy work (they don't add CPUs). Limit concurrency to a database with a `Semaphore` or the connection pool, not with a thread pool size.
- **Choose:**

| Situation | Choice |
|---|---|
| CRUD service on JPA/JDBC, team knows MVC | **Spring MVC + virtual threads** (Java 21) |
| Gateway / BFF fanning out to many HTTP services, streaming responses, SSE, WebSockets | **WebFlux** (Spring Cloud Gateway is built on it) |
| Kafka/event streams with backpressure, rate limits, windows | **Reactor** (Reactor Kafka) or Kafka Streams |
| Mixed: an MVC app that needs a few parallel HTTP calls | MVC + `RestClient` on virtual threads, or `WebClient` + `Mono.zip(...).block()` on a virtual thread |

## 14. What the JDK ships: CompletableFuture and Flow (run below)
> **In one line:** `CompletableFuture` is the JDK's eager one-value async result (close to `Mono`); `java.util.concurrent.Flow` holds the Reactive Streams interfaces, and `SubmissionPublisher` is the JDK's one ready-made publisher.
>
> **Picture:** the JDK gives you the plug and socket shapes (Flow) and one extension cord (SubmissionPublisher); Reactor is the whole electrical kit.

- **`CompletableFuture` mapping:** `thenApply` ≈ `map`, `thenCompose` ≈ `flatMap`, `thenCombine` ≈ `zip`, `exceptionally` ≈ `onErrorReturn`, `allOf` ≈ "wait for all". Real difference: **eager**: `supplyAsync` ran its body at creation with no subscriber (real output), it can't be retried by resubscribing, can't stream many values, has no backpressure, and `join()` wraps failures in `CompletionException` (real).
- **Inside `CompletableFuture` (OpenJDK, from memory of the source):** a `volatile Object result` and a lock-free **stack of `Completion` objects** (`stack` field, pushed with a CAS). `complete(v)` sets the result with one CAS (only the first completion wins) and then pops and runs the waiting completions. `thenApply` on an already-completed future runs at once on the calling thread; otherwise it pushes a completion. `MiniFuture` in `FlowLab` is the same idea with `synchronized` and a list. **Cost:** `complete` O(k) for k waiting callbacks; `thenApply` O(1); memory O(k).
- **`SubmissionPublisher` (real, Section 2):** with a buffer of 4 and a subscriber that requested 2, `offer` accepted items 1–6 (2 delivered, 4 buffered; the return value is the **estimated lag**: 1, 1, 1, 2, 3, 4) and **dropped 7 and 8** (returned −1 after the drop handler said "don't retry"). After `request(3)`, items 3, 4, 5 came; `close()` did **not** complete the subscriber yet, because item 6 still waited for demand. **Inside:** one ring buffer per subscriber (capacity rounded up to a power of two: asked 4, got 4), delivery tasks on an `Executor` (default `ForkJoinPool.commonPool()`); `submit` **blocks** when a buffer is full, `offer` drops or waits with a timeout. O(1) per item per subscriber; memory O(buffer × subscribers).
- **`Executors.newVirtualThreadPerTaskExecutor()`:** a new virtual thread per task, no pooling; `close()` (try-with-resources) waits for all tasks: that is why Section 11's loop needs no explicit wait. O(1) per task.

## 15. Inside Reactor (what the operators really do, from memory of the source, checked against behaviour)
> **In one line:** each operator is a class holding its source; `subscribe()` walks the chain from the bottom up creating one subscriber per operator, then `request(n)` travels up and values travel down through them.
>
> **Picture:** Russian dolls: `map(filter(range))`; subscribing opens them from the outside in, data comes out from the inside.

- `Flux.range(1, 8).filter(p).map(f)` builds `FluxMap(FluxFilter(FluxRange))`. `subscribe(s)` calls `FluxMap.subscribe` → wraps `s` in a `MapSubscriber` → `FluxFilter.subscribe(mapSubscriber)` → `FilterSubscriber` → `FluxRange` calls `onSubscribe` with its `RangeSubscription`. Then `s.request(3)` goes `MapSubscriber → FilterSubscriber → RangeSubscription`.
- **Drain loops:** sources and queue-using operators use a `WIP` ("work in progress") counter so that a `request` made from inside `onNext` doesn't recurse; it bumps the counter and the running loop picks it up. `MiniFlux`'s `emitting/again` flags are the same trick (and missing it was my first bug).
- **Demand arithmetic** is capped at `Long.MAX_VALUE` (`Operators.addCap`): unbounded stays unbounded.
- **Queues:** `publishOn`, `flatMap`, `concatMap` keep bounded queues (ring buffers) sized by prefetch; the replenish rule (75%) matches the `[8, 6, 6, ...]` and `[4, 3, 3, ...]` traces.
- **Fusion:** macro fusion (at assembly: `just().map()` becomes a callable) and micro fusion (sync/async queue sharing, conditional subscribers with `tryOnNext`), which is why the real filter trace had no `request(1)`s.
- **Complexities:** `map`, `filter`, `take`, `scan`: O(1) time and space per item. `distinct`: O(1) average per item (a `HashSet`), **O(distinct values) memory**. `buffer(n)`: O(n) memory. `collectList`/`reduce`: O(N) and O(1) memory respectively. `flatMap(f, c)`: up to c inner subscriptions plus their queues. `concatMap(f, 0)`: one inner at a time.

## 16. The lab: a tiny Reactor in Java (MiniFlux, JDK only)
> **In one line:** 4 sources and 20 operators on `java.util.concurrent.Flow` with honest `request(n)` accounting, so you can see each request reach the source, cross-checked against the real Reactor.
>
> **Picture:** building a small working model engine to understand the real one.

How to read the demo lines: `pipeline`, then how many the subscriber asks for at a time (`inf` = unbounded), then the values and the end (`C` = complete, `E:msg` = error), then every `request`/`cancel` each publisher received, with repeats squeezed (`x4`).

```java
import java.io.*; import java.util.*; import java.util.concurrent.Flow.*;
// Dev Essentials Day 14 lab: a tiny Reactor written on java.util.concurrent.Flow (JDK only, no libraries), single-threaded.
// Every stage obeys the Reactive Streams rules: nothing flows before request(n), never more than requested, one terminal signal.
// java MiniFlux.java          -> the demo;   java MiniFlux.java x  -> reads "PIPELINE#CHUNK" lines, prints "values|C" or "values|E:msg"
public class MiniFlux {
    static List<String> trace = new ArrayList<>(); static boolean tracing;
    // ---------- a source that emits a fixed list, then completes (or fails) ----------
    static Publisher<Long> array(List<Long> v, String error) { return array(v, error, "source"); }
    static Publisher<Long> array(List<Long> v, String error, String name) { return s -> s.onSubscribe(new Subscription() {
        int i; long demand; boolean cancelled, term, emitting, again;
        public void request(long n) {
            if (tracing) trace.add(name + " request(" + (n == Long.MAX_VALUE ? "unbounded" : n) + ")");
            demand = n == Long.MAX_VALUE || demand + n < 0 ? Long.MAX_VALUE : demand + n; drain(); }
        public void cancel() { cancelled = true; if (tracing) trace.add(name + " cancel"); }
        void drain() {
            if (emitting) { again = true; return; } emitting = true;                     // a request made from inside onNext only raises demand: no recursion
            do { again = false;
                while (demand > 0 && i < v.size() && !cancelled) { if (demand != Long.MAX_VALUE) demand--; s.onNext(v.get(i++)); }
                if (i == v.size() && !cancelled && !term) { term = true; if (error == null) s.onComplete(); else s.onError(new IllegalStateException(error)); }
            } while (again); emitting = false; } }); }
    // ---------- the base of a one-in, at-most-one-out stage (map, filter, ...) ----------
    static abstract class Stage implements Subscriber<Long>, Subscription {
        Subscriber<? super Long> down; Subscription up; boolean done, unboundedUp; long wanted, emitted;   // wanted = requested by downstream minus delivered
        public void onSubscribe(Subscription s) { up = s; down.onSubscribe(this); }
        public void onNext(Long x) { if (done) return; long before = emitted; try { handle(x); } catch (RuntimeException e) { up.cancel(); fail(e); return; }
            if (!done && emitted == before && !unboundedUp) up.request(1); }              // dropped an item: ask upstream for one more (like Reactor's filter)
        abstract void handle(long x);
        void emit(long y) { wanted--; emitted++; down.onNext(y); }
        public void onError(Throwable e) { fail(e); }
        public void onComplete() { if (!done) { done = true; down.onComplete(); } }
        void fail(Throwable e) { if (!done) { done = true; down.onError(e); } }
        void finish() { up.cancel(); onComplete(); }
        public void request(long n) { wanted = n == Long.MAX_VALUE || wanted + n < 0 ? Long.MAX_VALUE : wanted + n; up.request(n); }
        public void cancel() { done = true; up.cancel(); } }
    interface Make { Stage make(); }
    static Publisher<Long> stage(Publisher<Long> p, Make m) { return s -> { Stage st = m.make(); st.down = s; p.subscribe(st); }; }
    // ---------- a stage that emits one value at the end (reduce, count, defaultIfEmpty, onErrorReturn): it waits for demand ----------
    static abstract class Later extends Stage { Long pending; boolean pendingEnd, flushing;
        void later(Long v) { done = true; pending = v; pendingEnd = true; flush(); }
        void flush() { if (!pendingEnd || flushing) return;                                // flushing: a request made inside onNext must not complete twice
            if (pending != null) { if (wanted <= 0) return; flushing = true; long v = pending; pending = null; wanted--; down.onNext(v); flushing = false; }
            pendingEnd = false; down.onComplete(); }
        public void request(long n) { wanted = n == Long.MAX_VALUE || wanted + n < 0 ? Long.MAX_VALUE : wanted + n; if (pendingEnd) flush(); else if (!done && !unboundedUp) up.request(n); } }
    // ---------- concat: subscribe to the next publisher when one completes (startWith, concatWith, onErrorResume, concatMap's inners) ----------
    static class Relay implements Subscription { Subscription cur; long wanted; boolean cancelled;
        public void request(long n) { wanted = n == Long.MAX_VALUE || wanted + n < 0 ? Long.MAX_VALUE : wanted + n; if (cur != null) cur.request(n); }
        public void cancel() { cancelled = true; if (cur != null) cur.cancel(); } }
    static Publisher<Long> concat(Publisher<Long> a, Publisher<Long> b) { return s -> { Relay r = new Relay(); s.onSubscribe(r); a.subscribe(new Subscriber<Long>() {
        public void onSubscribe(Subscription x) { r.cur = x; if (r.wanted > 0) x.request(r.wanted); }
        public void onNext(Long v) { if (r.wanted != Long.MAX_VALUE) r.wanted--; s.onNext(v); }
        public void onError(Throwable e) { s.onError(e); }
        public void onComplete() { if (!r.cancelled) b.subscribe(new Subscriber<Long>() {
            public void onSubscribe(Subscription x) { r.cur = x; if (r.wanted > 0) x.request(r.wanted); }
            public void onNext(Long v) { if (r.wanted != Long.MAX_VALUE) r.wanted--; s.onNext(v); }
            public void onError(Throwable e) { s.onError(e); } public void onComplete() { s.onComplete(); } }); } }); }; }
    static Publisher<Long> onErrorResume(Publisher<Long> a, Publisher<Long> b) { return s -> { Relay r = new Relay(); s.onSubscribe(r); a.subscribe(new Subscriber<Long>() {
        public void onSubscribe(Subscription x) { r.cur = x; if (r.wanted > 0) x.request(r.wanted); }
        public void onNext(Long v) { if (r.wanted != Long.MAX_VALUE) r.wanted--; s.onNext(v); }
        public void onComplete() { s.onComplete(); }
        public void onError(Throwable e) { b.subscribe(new Subscriber<Long>() { public void onSubscribe(Subscription x) { r.cur = x; if (r.wanted > 0) x.request(r.wanted); }
                public void onNext(Long v) { if (r.wanted != Long.MAX_VALUE) r.wanted--; s.onNext(v); }
                public void onError(Throwable e2) { s.onError(e2); } public void onComplete() { s.onComplete(); } }); } }); }; }
    // concatMap with no prefetch: ask upstream for ONE item, play its inner publisher to the end, then ask for the next
    static Publisher<Long> concatMap(Publisher<Long> p, int k) { return s -> { Relay r = new Relay(); s.onSubscribe(r);
        p.subscribe(new Subscriber<Long>() { Subscription up; boolean upDone, active;
            public void onSubscribe(Subscription x) { up = x; up.request(1); }
            public void onNext(Long v) { active = true; List<Long> in = new ArrayList<>(); for (int i = 0; i < k; i++) in.add(v * 10 + i);
                array(in, null, "inner").subscribe(new Subscriber<Long>() {
                    public void onSubscribe(Subscription x) { r.cur = x; if (r.wanted > 0) x.request(r.wanted); }
                    public void onNext(Long y) { if (r.wanted != Long.MAX_VALUE) r.wanted--; s.onNext(y); }
                    public void onError(Throwable e) { s.onError(e); }
                    public void onComplete() { active = false; r.cur = null; if (upDone) s.onComplete(); else if (!r.cancelled) up.request(1); } }); }
            public void onError(Throwable e) { s.onError(e); }
            public void onComplete() { upDone = true; if (!active) s.onComplete(); } }); }; }
    // ---------- parsing "range:1:8 map+:3 filter%:2 take:4" into publishers ----------
    static Publisher<Long> build(String pipe) {
        String[] t = pipe.trim().split(" "); String[] a = t[0].split(":"); Publisher<Long> p;
        switch (a[0]) {
            case "range" -> { List<Long> v = new ArrayList<>(); for (long i = 0; i < Long.parseLong(a[2]); i++) v.add(Long.parseLong(a[1]) + i); p = array(v, null); }
            case "just" -> { List<Long> v = new ArrayList<>(); for (String x : a[1].split(",")) v.add(Long.parseLong(x)); p = array(v, null); }
            case "empty" -> p = array(List.of(), null);
            default -> p = array(List.of(), "boom");
        }
        for (int i = 1; i < t.length; i++) { String[] o = t[i].split(":"); long k = o.length > 1 ? Long.parseLong(o[1]) : 0; p = op(p, o[0], k); }
        return p;
    }
    static Publisher<Long> op(Publisher<Long> p, String name, long k) {
        return switch (name) {
            case "map+" -> stage(p, () -> new Stage() { void handle(long x) { emit(x + k); } });
            case "map*" -> stage(p, () -> new Stage() { void handle(long x) { emit(x * k); } });
            case "fail" -> stage(p, () -> new Stage() { void handle(long x) { if (x == k) throw new IllegalStateException("bad " + k); emit(x); } });
            case "filter%" -> stage(p, () -> new Stage() { void handle(long x) { if (x % k == 0) emit(x); } });
            case "filter>" -> stage(p, () -> new Stage() { void handle(long x) { if (x > k) emit(x); } });
            case "skip" -> stage(p, () -> new Stage() { long seen; void handle(long x) { if (++seen > k) emit(x); } });
            case "takeWhile<" -> stage(p, () -> new Stage() { void handle(long x) { if (x < k) emit(x); else finish(); } });
            case "skipWhile<" -> stage(p, () -> new Stage() { boolean on; void handle(long x) { if (on || x >= k) { on = true; emit(x); } } });
            case "distinct" -> stage(p, () -> new Stage() { Set<Long> seen = new HashSet<>(); void handle(long x) { if (seen.add(x)) emit(x); } });
            case "dedup" -> stage(p, () -> new Stage() { Long last; void handle(long x) { if (last == null || last != x) emit(x); last = x; } });
            case "scan" -> stage(p, () -> new Stage() { Long acc; void handle(long x) { acc = acc == null ? x : acc + x; emit(acc); } });
            case "take" -> stage(p, () -> new Stage() { long got, asked;
                public void onSubscribe(Subscription s) { up = s; down.onSubscribe(this); if (k == 0) finish(); }
                public void request(long n) { if (done) return; wanted += n; long give = Math.min(n, k - asked); if (give > 0) { asked += give; up.request(give); } }   // never ask for more than k in total
                void handle(long x) { emit(x); if (++got == k) finish(); } });
            case "reduce" -> stage(p, () -> new Later() { Long acc;
                public void onSubscribe(Subscription s) { up = s; unboundedUp = true; down.onSubscribe(this); up.request(Long.MAX_VALUE); }
                void handle(long x) { acc = acc == null ? x : acc + x; }
                public void onComplete() { if (!done) later(acc); } });
            case "count" -> stage(p, () -> new Later() { long n;
                public void onSubscribe(Subscription s) { up = s; unboundedUp = true; down.onSubscribe(this); up.request(Long.MAX_VALUE); }
                void handle(long x) { n++; } public void onComplete() { if (!done) later(n); } });
            case "default" -> stage(p, () -> new Later() { boolean any; void handle(long x) { any = true; emit(x); } public void onComplete() { if (!done) later(any ? null : k); } });
            case "onErrorReturn" -> stage(p, () -> new Later() { void handle(long x) { emit(x); } public void onError(Throwable e) { if (!done) later(k); } });
            case "onErrorResume" -> onErrorResume(p, array(List.of(k, k + 1), null, "fallback"));
            case "startWith" -> concat(array(List.of(k), null, "startWith"), p);
            case "concatWith" -> concat(p, array(List.of(k), null, "concatWith"));
            case "concatMap" -> concatMap(p, (int) k);
            default -> throw new IllegalArgumentException(name);
        };
    }
    // ---------- a subscriber that asks for CHUNK items at a time (0 = unbounded) and checks it never gets more than it asked for ----------
    static String run(String pipe, long chunk) {
        StringBuilder sb = new StringBuilder(); List<String> vals = new ArrayList<>(); String[] end = {null};
        build(pipe).subscribe(new Subscriber<Long>() { Subscription s; long out, got;
            public void onSubscribe(Subscription x) { s = x; out = chunk == 0 ? Long.MAX_VALUE : chunk; s.request(out); }
            public void onNext(Long v) { vals.add(String.valueOf(v)); if (chunk == 0) return; if (--out < 0) end[0] = "VIOLATION"; if (++got % chunk == 0) { out += chunk; s.request(chunk); } }
            public void onError(Throwable e) { if (end[0] == null) end[0] = "E:" + e.getMessage(); else end[0] = "TWO TERMINALS"; }
            public void onComplete() { if (end[0] == null) end[0] = "C"; else end[0] = "TWO TERMINALS"; } });
        return String.join(",", vals) + "|" + (end[0] == null ? "HUNG" : end[0]);
    }
    static void demo(String pipe, long chunk) { tracing = true; trace.clear(); String r = run(pipe, chunk); tracing = false;
        List<String> c = new ArrayList<>();                                                // squeeze repeats: "source request(1) x5"
        for (int i = 0; i < trace.size(); ) { int j = i; while (j < trace.size() && trace.get(j).equals(trace.get(i))) j++; c.add(trace.get(i) + (j - i > 1 ? " x" + (j - i) : "")); i = j; }
        System.out.printf("%-38s chunk %-3s -> %s%n      %s%n", pipe, chunk == 0 ? "inf" : chunk, r, String.join(", ", c)); }
    public static void main(String[] args) throws IOException {
        if (args.length > 0) { BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); String l; StringBuilder sb = new StringBuilder();
            while ((l = in.readLine()) != null) { int h = l.lastIndexOf('#'); sb.append(run(l.substring(0, h), Long.parseLong(l.substring(h + 1)))).append('\n'); } System.out.print(sb); return; }
        System.out.println("pipeline (chunk = how many the subscriber asks for at a time) -> values|end, then what each publisher saw");
        demo("range:1:6 map*:10", 0);
        demo("range:1:6 map*:10", 2);
        demo("range:1:8 filter%:3", 2);
        demo("range:1:1000 take:3", 0);
        demo("range:1:1000 filter%:100 take:2", 0);
        demo("range:1:5 fail:3", 0);
        demo("range:1:5 fail:3 onErrorReturn:-1", 1);
        demo("range:1:5 fail:3 onErrorResume:100", 0);
        demo("range:1:5 takeWhile<:3", 0);
        demo("range:1:5 reduce", 1);
        demo("empty count", 1);
        demo("empty default:-1", 1);
        demo("range:1:3 concatMap:2", 1);
        demo("range:1:3 startWith:0 concatWith:9", 2);
        demo("error onErrorReturn:7", 1);
    }
}
```

Real output (JDK 21):

```text
pipeline (chunk = how many the subscriber asks for at a time) -> values|end, then what each publisher saw
range:1:6 map*:10                      chunk inf -> 10,20,30,40,50,60|C
      source request(unbounded)
range:1:6 map*:10                      chunk 2   -> 10,20,30,40,50,60|C
      source request(2) x4
range:1:8 filter%:3                    chunk 2   -> 3,6|C
      source request(2), source request(1) x4, source request(2), source request(1) x2
range:1:1000 take:3                    chunk inf -> 1,2,3|C
      source request(3), source cancel
range:1:1000 filter%:100 take:2        chunk inf -> 100,200|C
      source request(2), source request(1) x198, source cancel
range:1:5 fail:3                       chunk inf -> 1,2|E:bad 3
      source request(unbounded), source cancel
range:1:5 fail:3 onErrorReturn:-1      chunk 1   -> 1,2,-1|C
      source request(1) x3, source cancel
range:1:5 fail:3 onErrorResume:100     chunk inf -> 1,2,100,101|C
      source request(unbounded), source cancel, fallback request(unbounded)
range:1:5 takeWhile<:3                 chunk inf -> 1,2|C
      source request(unbounded), source cancel
range:1:5 reduce                       chunk 1   -> 15|C
      source request(unbounded)
empty count                            chunk 1   -> 0|C
      source request(unbounded)
empty default:-1                       chunk 1   -> -1|C
      source request(1)
range:1:3 concatMap:2                  chunk 1   -> 10,11,20,21,30,31|C
      source request(1), inner request(1) x3, source request(1), inner request(1) x3, source request(1), inner request(1) x3, source request(1)
range:1:3 startWith:0 concatWith:9     chunk 2   -> 0,1,2,3,9|C
      startWith request(2), source request(1), source request(2) x2, concatWith request(2)
error onErrorReturn:7                  chunk 1   -> 7|C
      source request(1)
```

What to notice:
- `take:3` on 1,000 items: the source got `request(3)` and a `cancel`: **3 items produced, not 1,000** (laziness + demand).
- `filter%:100 take:2`: `request(2)`, then **198** `request(1)`s (one per dropped item), then `cancel`: a filter that drops a lot generates a lot of signalling; Reactor's fusion avoids most of it.
- `fail:3 onErrorReturn:-1`: the error cancelled the source after 3 requests and the fallback value still respected demand.
- `concatMap:2`: one upstream item at a time (`source request(1)` between inner runs). That is `concatMap(f, 0)` in Reactor (no prefetch), which is what the cross-check uses.
- `startWith:0 concatWith:9`: concat hands the **leftover demand** to the next publisher.

## 17. The JDK lab (FlowLab)
```java
import java.util.*; import java.util.concurrent.*;
// Dev Essentials Day 14: what the JDK itself ships for async code (JDK 21, no libraries): CompletableFuture, Flow + SubmissionPublisher,
// and a simulated event loop that shows why one blocking call hurts every request on that thread. Deterministic (no real clocks).
public class FlowLab {
    public static void main(String[] a) throws Exception {
        System.out.println("== 1. CompletableFuture: the JDK's Mono (one value, later)");
        Executor same = Runnable::run;                                                    // run callbacks on the calling thread: deterministic
        CompletableFuture<String> doc = CompletableFuture.supplyAsync(() -> "doc-101", same);
        System.out.println("  thenApply (like map): " + doc.thenApply(String::toUpperCase).join());
        System.out.println("  thenCompose (like flatMap): " + doc.thenCompose(d -> CompletableFuture.supplyAsync(() -> d + " on vessel V1", same)).join());
        System.out.println("  thenCombine (like zip): " + doc.thenCombine(CompletableFuture.completedFuture(3), (d, n) -> d + " x" + n).join());
        CompletableFuture<String> bad = CompletableFuture.supplyAsync(() -> { throw new IllegalStateException("db down"); }, same);
        System.out.println("  exceptionally (like onErrorReturn): " + bad.exceptionally(e -> "fallback because " + e.getCause().getMessage()).join());
        try { bad.join(); } catch (CompletionException e) { System.out.println("  join() on a failed future throws CompletionException wrapping " + e.getCause()); }
        List<CompletableFuture<Integer>> all = new ArrayList<>(); for (int i = 1; i <= 4; i++) { int k = i; all.add(CompletableFuture.supplyAsync(() -> k * k, same)); }
        System.out.println("  allOf then join each (like Flux.merge + collectList): " + CompletableFuture.allOf(all.toArray(new CompletableFuture[0])).thenApply(v -> all.stream().map(CompletableFuture::join).toList()).join());
        CompletableFuture<String> eager = CompletableFuture.supplyAsync(() -> { System.out.println("  supplyAsync body ran at creation, no one subscribed (CompletableFuture is EAGER, Mono is LAZY)"); return "x"; }, same);
        System.out.println("  isDone right after creation: " + eager.isDone());

        MiniFuture<String> mf = new MiniFuture<>(); MiniFuture<Integer> len = mf.thenApply(String::length);
        System.out.println("  MiniFuture (the idea inside CompletableFuture): before complete, len done? " + len.done + "; after complete(\"doc-101\"): " + (mf.complete("doc-101") ? len.value : null));
        System.out.println("\n== 2. java.util.concurrent.Flow + SubmissionPublisher: request(n) and a bounded buffer");
        List<String> log = new ArrayList<>();
        try (SubmissionPublisher<Integer> pub = new SubmissionPublisher<>(same, 4)) {      // buffer of 4 per subscriber (rounded up to a power of 2)
            Flow.Subscription[] sub = new Flow.Subscription[1];
            pub.subscribe(new Flow.Subscriber<>() {
                public void onSubscribe(Flow.Subscription s) { sub[0] = s; log.add("onSubscribe, request(2)"); s.request(2); }
                public void onNext(Integer x) { log.add("onNext " + x); }
                public void onError(Throwable t) { log.add("onError " + t); }
                public void onComplete() { log.add("onComplete"); } });
            System.out.println("  maxBufferCapacity: " + pub.getMaxBufferCapacity());
            for (int i = 1; i <= 8; i++) { int lag = pub.offer(i, (s, item) -> { log.add("dropped " + item + " (buffer full)"); return false; }); log.add("offer(" + i + ") -> " + lag); }
            log.add("subscriber now requests 3 more"); sub[0].request(3);
        }
        log.forEach(s -> System.out.println("  " + s));

        System.out.println("  (no onComplete: close() was called, but item 6 still waits in the buffer for demand; completion comes after the data)");

        System.out.println("\n== 3. An event loop: ONE thread serves every request on its connections (simulated clock, ms)");
        System.out.println("  five requests arrive at t = 0, 1, 2, 3, 4 ms; each handler needs 1 ms of CPU; request 2 also needs a 200 ms database call");
        for (String mode : List.of("block", "offload")) {
            System.out.println(mode.equals("block") ? "  -- the JDBC call runs ON the event loop (blocking)" : "  -- the JDBC call is offloaded to a worker pool (like subscribeOn(boundedElastic)); the loop runs a 1 ms callback when it returns");
            PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.<long[]>comparingLong(t -> t[1]).thenComparingLong(t -> t[0]));   // {request, ready at, cpu ms, is callback}
            for (int r = 1; r <= 5; r++) q.add(new long[]{r, r - 1, r == 2 && mode.equals("block") ? 201 : 1, 0});
            long clock = 0; Map<Long, Long> finished = new TreeMap<>();
            while (!q.isEmpty()) {
                long[] t = q.poll(); clock = Math.max(clock, t[1]) + t[2];                    // the single thread runs one task at a time, to the end
                if (t[0] == 2 && mode.equals("offload") && t[3] == 0) q.add(new long[]{2, clock + 200, 1, 1});   // the worker answers 200 ms later
                else finished.put(t[0], clock - (t[0] - 1));
            }
            System.out.println("    response time per request (ms): " + finished);
        }
    }
    // the core idea of CompletableFuture: a result slot plus a list of callbacks to run once it is filled (the real one uses a
    // lock-free stack of Completion objects and a volatile result field, so complete() and thenApply() can race from any threads)
    static class MiniFuture<T> { T value; boolean done; List<Runnable> waiting = new ArrayList<>();
        synchronized boolean complete(T v) { if (done) return false; value = v; done = true; waiting.forEach(Runnable::run); waiting.clear(); return true; }
        synchronized <R> MiniFuture<R> thenApply(java.util.function.Function<T, R> f) { MiniFuture<R> next = new MiniFuture<>();
            Runnable r = () -> next.complete(f.apply(value)); if (done) r.run(); else waiting.add(r); return next; } }
}
```

Real output (JDK 21):

```text
== 1. CompletableFuture: the JDK's Mono (one value, later)
  thenApply (like map): DOC-101
  thenCompose (like flatMap): doc-101 on vessel V1
  thenCombine (like zip): doc-101 x3
  exceptionally (like onErrorReturn): fallback because db down
  join() on a failed future throws CompletionException wrapping java.lang.IllegalStateException: db down
  allOf then join each (like Flux.merge + collectList): [1, 4, 9, 16]
  supplyAsync body ran at creation, no one subscribed (CompletableFuture is EAGER, Mono is LAZY)
  isDone right after creation: true
  MiniFuture (the idea inside CompletableFuture): before complete, len done? false; after complete("doc-101"): 7

== 2. java.util.concurrent.Flow + SubmissionPublisher: request(n) and a bounded buffer
  maxBufferCapacity: 4
  onSubscribe, request(2)
  onNext 1
  offer(1) -> 1
  onNext 2
  offer(2) -> 1
  offer(3) -> 1
  offer(4) -> 2
  offer(5) -> 3
  offer(6) -> 4
  dropped 7 (buffer full)
  offer(7) -> -1
  dropped 8 (buffer full)
  offer(8) -> -1
  subscriber now requests 3 more
  onNext 3
  onNext 4
  onNext 5
  (no onComplete: close() was called, but item 6 still waits in the buffer for demand; completion comes after the data)

== 3. An event loop: ONE thread serves every request on its connections (simulated clock, ms)
  five requests arrive at t = 0, 1, 2, 3, 4 ms; each handler needs 1 ms of CPU; request 2 also needs a 200 ms database call
  -- the JDBC call runs ON the event loop (blocking)
    response time per request (ms): {1=1, 2=201, 3=201, 4=201, 5=201}
  -- the JDBC call is offloaded to a worker pool (like subscribeOn(boundedElastic)); the loop runs a 1 ms callback when it returns
    response time per request (ms): {1=1, 2=202, 3=1, 4=1, 5=1}
```

## 18. The real Reactor session
```java
import reactor.core.publisher.*; import reactor.core.scheduler.*; import reactor.test.StepVerifier; import reactor.test.scheduler.VirtualTimeScheduler;
import reactor.util.context.Context; import reactor.util.retry.Retry; import org.reactivestreams.Subscription;
import java.time.Duration; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
// Dev Essentials Day 14: the REAL Project Reactor (reactor-core 3.9.0 + reactor-test 3.9.0 from Maven Central, in /tmp)
// run: java -cp '/tmp/d14lib/*' ReactorLab.java
public class ReactorLab {
    static void h(String s) { System.out.println("\n== " + s); }
    static List<String> log = Collections.synchronizedList(new ArrayList<>());
    static String th() { return Thread.currentThread().getName(); }
    public static void main(String[] a) throws Exception {
        h("1. Nothing happens until you subscribe (assembly vs subscription)");
        Flux<Integer> f = Flux.range(1, 3).doOnSubscribe(s -> System.out.println("  subscribed")).map(x -> { System.out.println("  map " + x); return x * 10; });
        System.out.println("  pipeline built, nothing printed yet");
        f.subscribe(x -> System.out.println("  got " + x), e -> {}, () -> System.out.println("  complete"));
        Mono<String> eager = Mono.just(work("just"));                      // work() runs NOW, at assembly
        Mono<String> lazy = Mono.fromCallable(() -> work("fromCallable")); // runs only when subscribed
        System.out.println("  assembled both; subscribing to lazy:"); lazy.subscribe(); lazy.subscribe();
        h("2. Operators: map, filter, reduce, collectList, buffer, zip, scan, distinct, take, skip, defaultIfEmpty");
        System.out.println("  " + Flux.range(1, 10).filter(x -> x % 2 == 0).map(x -> x * x).collectList().block());
        System.out.println("  reduce sum 1..100 = " + Flux.range(1, 100).reduce(0, Integer::sum).block());
        System.out.println("  buffer(3): " + Flux.range(1, 8).buffer(3).collectList().block());
        System.out.println("  zip: " + Flux.zip(Flux.just("a", "b", "c"), Flux.range(1, 2), (s, n) -> s + n).collectList().block());
        System.out.println("  scan: " + Flux.just(5, 1, 4).scan(Integer::sum).collectList().block() + "  scan with seed 0: " + Flux.just(5, 1, 4).scan(0, Integer::sum).collectList().block());
        System.out.println("  distinct: " + Flux.just(3, 1, 3, 2, 1).distinct().collectList().block() + "  distinctUntilChanged: " + Flux.just(1, 1, 2, 2, 1).distinctUntilChanged().collectList().block());
        System.out.println("  skip(2).take(3): " + Flux.range(1, 10).skip(2).take(3).collectList().block());
        System.out.println("  empty + defaultIfEmpty(-1): " + Flux.<Integer>empty().defaultIfEmpty(-1).collectList().block() + "  Mono.empty().block() = " + Mono.empty().block());
        System.out.println("  count: " + Flux.range(1, 7).count().block() + "  hasElements of empty: " + Flux.empty().hasElements().block());
        h("3. flatMap vs concatMap vs flatMapSequential (virtual time; item i takes (4 - i) seconds)");
        for (String op : List.of("flatMap", "concatMap", "flatMapSequential")) {
            VirtualTimeScheduler vts = VirtualTimeScheduler.getOrSet(); List<String> out = new ArrayList<>();
            java.util.function.Function<Integer, Mono<String>> slow = i -> Mono.just("r" + i).delayElement(Duration.ofSeconds(4 - i), vts);
            Flux<Integer> src = Flux.range(1, 3);
            Flux<String> r = op.equals("flatMap") ? src.flatMap(slow) : op.equals("concatMap") ? src.concatMap(slow) : src.flatMapSequential(slow);
            r.subscribe(x -> out.add(x + "@" + vts.now(TimeUnit.SECONDS) + "s"));
            vts.advanceTimeBy(Duration.ofSeconds(10)); System.out.printf("  %-18s %s%n", op, out); VirtualTimeScheduler.reset();
        }
        h("4. Backpressure: the subscriber asks for 3 at a time (watch request(n) reach the source)");
        Flux.range(1, 8).doOnRequest(n -> System.out.println("  source got request(" + n + ")")).filter(x -> x != 4).map(x -> x * 10)
            .subscribe(new BaseSubscriber<Integer>() {
                int got = 0;
                protected void hookOnSubscribe(Subscription s) { System.out.println("  subscriber: request(3)"); request(3); }
                protected void hookOnNext(Integer v) { System.out.println("  onNext " + v); if (++got % 3 == 0) { System.out.println("  subscriber: request(3)"); request(3); } }
                protected void hookOnComplete() { System.out.println("  onComplete"); } });
        System.out.println("  -- limitRate(4) over an unbounded subscriber: requests seen by the source");
        List<Long> reqs = new ArrayList<>(); Flux.range(1, 20).doOnRequest(reqs::add).limitRate(4).blockLast(); System.out.println("  " + reqs);
        reqs.clear(); Flux.range(1, 1000).doOnRequest(reqs::add).take(5).blockLast(); System.out.println("  take(5) on range(1,1000): source requests " + reqs);
        reqs.clear(); Flux.range(1, 1000).doOnRequest(reqs::add).filter(x -> x % 100 == 0).take(2).blockLast(); System.out.println("  filter(x%100==0).take(2): source requests " + reqs.size() + " times, first " + reqs.get(0));
        reqs.clear(); Flux.range(1, 100).doOnRequest(reqs::add).publishOn(Schedulers.single(), 8).blockLast(); System.out.println("  publishOn(prefetch 8): source requests " + reqs);
        System.out.println("  -- a fast producer, a slow consumer: overflow strategies (virtual time, 1 item per ms for 50 ms, consumer takes 10 ms per item)");
        for (String st : List.of("buffer(5) -> error", "drop", "latest")) {
            VirtualTimeScheduler vts = VirtualTimeScheduler.getOrSet(); List<Long> got = new ArrayList<>(); AtomicReference<String> err = new AtomicReference<>("none");
            Flux<Long> src = Flux.interval(Duration.ofMillis(1), vts).take(50);
            Flux<Long> p = st.startsWith("buffer") ? src.onBackpressureBuffer(5) : st.equals("drop") ? src.onBackpressureDrop() : src.onBackpressureLatest();
            p.subscribe(new BaseSubscriber<Long>() {
                protected void hookOnSubscribe(Subscription s) { request(1); }
                protected void hookOnNext(Long v) { got.add(v); vts.schedule(() -> request(1), 10, TimeUnit.MILLISECONDS); }
                protected void hookOnError(Throwable t) { err.set(t.getClass().getSimpleName()); } });
            vts.advanceTimeBy(Duration.ofSeconds(2)); System.out.printf("  %-18s got %d items %s, error %s%n", st, got.size(), got, err.get()); VirtualTimeScheduler.reset();
        }
        h("5. Errors are terminal; onErrorReturn, onErrorResume, retry, doFinally");
        Flux<Integer> bad = Flux.range(1, 5).map(x -> { if (x == 3) throw new IllegalStateException("bad " + x); return x; });
        bad.subscribe(x -> System.out.println("  onNext " + x), e -> System.out.println("  onError " + e.getMessage()), () -> System.out.println("  never printed"));
        System.out.println("  onErrorReturn(-1): " + bad.onErrorReturn(-1).collectList().block());
        System.out.println("  onErrorResume(Flux.just(100, 200)): " + bad.onErrorResume(e -> Flux.just(100, 200)).collectList().block());
        System.out.println("  onErrorContinue (drops the bad item, avoid in general): " + bad.onErrorContinue((e, v) -> {}).collectList().block());
        AtomicInteger tries = new AtomicInteger();
        Mono<String> flaky = Mono.fromCallable(() -> { if (tries.incrementAndGet() < 3) throw new RuntimeException("try " + tries.get() + " failed"); return "ok on try " + tries.get(); });
        System.out.println("  retry(2) on a call that fails twice: " + flaky.retry(2).block());
        tries.set(0); try { flaky.retry(1).block(); } catch (RuntimeException e) { System.out.println("  retry(1): block() throws " + e.getMessage()); }
        Flux.just(1, 2).doFinally(sig -> System.out.println("  doFinally: " + sig)).blockLast();
        Flux.range(1, 100).doFinally(sig -> System.out.println("  doFinally after take(2): " + sig)).take(2).blockLast();
        h("6. retryWhen(backoff) in virtual time: when does each attempt happen?");
        List<String> at = new ArrayList<>();
        StepVerifier.withVirtualTime(() -> Mono.defer(() -> { at.add("t=" + VirtualTimeScheduler.get().now(TimeUnit.MILLISECONDS) + "ms"); return Mono.error(new RuntimeException("down")); })
                .retryWhen(Retry.fixedDelay(3, Duration.ofSeconds(2))))
            .expectSubscription().thenAwait(Duration.ofSeconds(10)).expectErrorMatches(e -> { System.out.println("  final error: " + e.getMessage()); return true; }).verify();
        System.out.println("  attempts at " + at);
        StepVerifier.withVirtualTime(() -> Mono.never().timeout(Duration.ofSeconds(5)))
            .expectSubscription().expectNoEvent(Duration.ofSeconds(5)).expectError(TimeoutException.class).verify();
        System.out.println("  Mono.never().timeout(5 s): TimeoutException after exactly 5 virtual seconds (StepVerifier passed)");
        h("7. Schedulers: publishOn moves what is BELOW it, subscribeOn moves where the source starts");
        Scheduler A = Schedulers.newSingle("A"), B = Schedulers.newSingle("B");
        log.clear(); Flux.range(1, 2).map(x -> { log.add("map1 " + x + " on " + th()); return x; }).publishOn(A).map(x -> { log.add("map2 " + x + " on " + th()); return x; }).blockLast(); log.forEach(s -> System.out.println("  " + s));
        log.clear(); Flux.range(1, 2).map(x -> { log.add("map1 " + x + " on " + th()); return x; }).subscribeOn(A).map(x -> { log.add("map2 " + x + " on " + th()); return x; }).blockLast(); log.forEach(s -> System.out.println("  " + s));
        log.clear(); Flux.range(1, 1).map(x -> { log.add("map1 on " + th()); return x; }).subscribeOn(A).subscribeOn(B).publishOn(B).map(x -> { log.add("map2 on " + th()); return x; }).blockLast(); log.forEach(s -> System.out.println("  " + s + "   (two subscribeOn: the one nearest the source wins)"));
        System.out.println("  boundedElastic thread: " + Mono.fromCallable(ReactorLab::th).subscribeOn(Schedulers.boundedElastic()).block().replaceAll("-\\d+$", "-N"));
        h("8. Blocking pitfalls");
        System.out.println("  Mono.just(1).block() inside parallel: " + Mono.just(1).publishOn(Schedulers.parallel()).map(x -> Mono.just(x).block()).block() + " (no error: Mono.just overrides block() and never waits)");
        try { Mono.just(1).publishOn(Schedulers.parallel()).map(x -> Mono.delay(Duration.ofMillis(1)).block()).block(); }
        catch (IllegalStateException e) { System.out.println("  block() inside a parallel thread: " + e.getMessage().replaceAll("parallel-\\d+", "parallel-N")); }
        System.out.println("  Schedulers.isInNonBlockingThread() on main: " + Schedulers.isInNonBlockingThread() + ", on parallel: " + Mono.fromCallable(Schedulers::isInNonBlockingThread).subscribeOn(Schedulers.parallel()).block());
        System.out.println("  the fix: wrap the blocking call: Mono.fromCallable(jdbcCall).subscribeOn(Schedulers.boundedElastic())");
        System.out.println("  parallel() threads = CPU cores on this box: " + (Schedulers.DEFAULT_POOL_SIZE == Runtime.getRuntime().availableProcessors()) + "; boundedElastic cap = 10 x cores: " + (Schedulers.DEFAULT_BOUNDED_ELASTIC_SIZE == 10 * Runtime.getRuntime().availableProcessors()) + ", queue per thread " + Schedulers.DEFAULT_BOUNDED_ELASTIC_QUEUESIZE);
        h("9. Cold vs hot");
        Flux<Integer> cold = Flux.range(1, 3);
        System.out.println("  cold, subscriber 1: " + cold.collectList().block() + ", subscriber 2: " + cold.collectList().block());
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(); List<String> s1 = new ArrayList<>(), s2 = new ArrayList<>();
        sink.asFlux().subscribe(s1::add); sink.tryEmitNext("e1"); sink.asFlux().subscribe(s2::add); sink.tryEmitNext("e2"); sink.tryEmitComplete();
        System.out.println("  hot sink: early subscriber " + s1 + ", late subscriber " + s2);
        AtomicInteger calls = new AtomicInteger(); Mono<Integer> m = Mono.fromCallable(calls::incrementAndGet);
        m.block(); m.block(); Mono<Integer> c = m.cache(); c.block(); c.block(); c.block();
        System.out.println("  Mono.fromCallable subscribed 2 times = " + 2 + " calls; then .cache() subscribed 3 times adds " + (calls.get() - 2) + " call");
        h("10. Context (the reactive ThreadLocal): written at the bottom, read upstream");
        String who = Mono.deferContextual(ctx -> Mono.just("user=" + ctx.getOrDefault("user", "none"))).contextWrite(Context.of("user", "vicky")).block();
        System.out.println("  " + who + "; without contextWrite: " + Mono.deferContextual(ctx -> Mono.just("user=" + ctx.getOrDefault("user", "none"))).block());
        h("11. Virtual threads vs reactive: 10,000 waits of 100 ms each");
        long t0 = System.nanoTime(); Set<String> carriers = ConcurrentHashMap.newKeySet();
        try (var ex = Executors.newVirtualThreadPerTaskExecutor()) { for (int i = 0; i < 10_000; i++) ex.submit(() -> { Thread.sleep(100); carriers.add(Thread.currentThread().toString().replaceAll(".*@", "")); return 0; }); }
        long vt = (System.nanoTime() - t0) / 1_000_000;
        t0 = System.nanoTime(); long n = Flux.range(1, 10_000).flatMap(i -> Mono.delay(Duration.ofMillis(100)), 10_000).count().block(); long rx = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("  virtual threads: 10,000 sleeps done, under 2 s: " + (vt < 2000) + ", carrier threads used <= cores: " + (carriers.size() <= Runtime.getRuntime().availableProcessors()));
        System.out.println("  Reactor flatMap(Mono.delay, concurrency 10,000): " + n + " done, under 2 s: " + (rx < 2000));
        System.out.println("  (one platform thread each would need 10,000 OS threads of about 1 MB stack reserve each)");
        A.dispose(); B.dispose();
    }
    static String work(String who) { System.out.println("  work() ran for " + who); return who; }
}
```

Real output (reactor-core 3.9.0 on JDK 21):

```text
== 1. Nothing happens until you subscribe (assembly vs subscription)
  pipeline built, nothing printed yet
  subscribed
  map 1
  got 10
  map 2
  got 20
  map 3
  got 30
  complete
  work() ran for just
  assembled both; subscribing to lazy:
  work() ran for fromCallable
  work() ran for fromCallable

== 2. Operators: map, filter, reduce, collectList, buffer, zip, scan, distinct, take, skip, defaultIfEmpty
  [4, 16, 36, 64, 100]
  reduce sum 1..100 = 5050
  buffer(3): [[1, 2, 3], [4, 5, 6], [7, 8]]
  zip: [a1, b2]
  scan: [5, 6, 10]  scan with seed 0: [0, 5, 6, 10]
  distinct: [3, 1, 2]  distinctUntilChanged: [1, 2, 1]
  skip(2).take(3): [3, 4, 5]
  empty + defaultIfEmpty(-1): [-1]  Mono.empty().block() = null
  count: 7  hasElements of empty: false

== 3. flatMap vs concatMap vs flatMapSequential (virtual time; item i takes (4 - i) seconds)
  flatMap            [r3@1s, r2@2s, r1@3s]
  concatMap          [r1@3s, r2@5s, r3@6s]
  flatMapSequential  [r1@3s, r2@3s, r3@3s]

== 4. Backpressure: the subscriber asks for 3 at a time (watch request(n) reach the source)
  subscriber: request(3)
  source got request(3)
  onNext 10
  onNext 20
  onNext 30
  subscriber: request(3)
  source got request(3)
  onNext 50
  onNext 60
  onNext 70
  subscriber: request(3)
  source got request(3)
  onNext 80
  onComplete
  -- limitRate(4) over an unbounded subscriber: requests seen by the source
  [4, 3, 3, 3, 3, 3, 3]
  take(5) on range(1,1000): source requests [5]
  filter(x%100==0).take(2): source requests 1 times, first 2
  publishOn(prefetch 8): source requests [8, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6]
  -- a fast producer, a slow consumer: overflow strategies (virtual time, 1 item per ms for 50 ms, consumer takes 10 ms per item)
  buffer(5) -> error got 6 items [0, 1, 2, 3, 4, 5], error OverflowException
  drop               got 5 items [0, 10, 20, 30, 40], error none
  latest             got 6 items [0, 9, 19, 29, 39, 49], error none

== 5. Errors are terminal; onErrorReturn, onErrorResume, retry, doFinally
  onNext 1
  onNext 2
  onError bad 3
  onErrorReturn(-1): [1, 2, -1]
  onErrorResume(Flux.just(100, 200)): [1, 2, 100, 200]
  onErrorContinue (drops the bad item, avoid in general): [1, 2, 4, 5]
  retry(2) on a call that fails twice: ok on try 3
  retry(1): block() throws try 2 failed
  doFinally: onComplete
  doFinally after take(2): cancel

== 6. retryWhen(backoff) in virtual time: when does each attempt happen?
  final error: Retries exhausted: 3/3
  attempts at [t=0ms, t=2000ms, t=4000ms, t=6000ms]
  Mono.never().timeout(5 s): TimeoutException after exactly 5 virtual seconds (StepVerifier passed)

== 7. Schedulers: publishOn moves what is BELOW it, subscribeOn moves where the source starts
  map1 1 on main
  map1 2 on main
  map2 1 on A-2
  map2 2 on A-2
  map1 1 on A-2
  map2 1 on A-2
  map1 2 on A-2
  map2 2 on A-2
  map1 on A-2   (two subscribeOn: the one nearest the source wins)
  map2 on B-3   (two subscribeOn: the one nearest the source wins)
  boundedElastic thread: boundedElastic-N

== 8. Blocking pitfalls
  Mono.just(1).block() inside parallel: 1 (no error: Mono.just overrides block() and never waits)
  block() inside a parallel thread: block()/blockFirst()/blockLast() are blocking, which is not supported in thread parallel-N
  Schedulers.isInNonBlockingThread() on main: false, on parallel: true
  the fix: wrap the blocking call: Mono.fromCallable(jdbcCall).subscribeOn(Schedulers.boundedElastic())
  parallel() threads = CPU cores on this box: true; boundedElastic cap = 10 x cores: true, queue per thread 100000

== 9. Cold vs hot
  cold, subscriber 1: [1, 2, 3], subscriber 2: [1, 2, 3]
  hot sink: early subscriber [e1, e2], late subscriber [e2]
  Mono.fromCallable subscribed 2 times = 2 calls; then .cache() subscribed 3 times adds 1 call

== 10. Context (the reactive ThreadLocal): written at the bottom, read upstream
  user=vicky; without contextWrite: user=none

== 11. Virtual threads vs reactive: 10,000 waits of 100 ms each
  virtual threads: 10,000 sleeps done, under 2 s: true, carrier threads used <= cores: true
  Reactor flatMap(Mono.delay, concurrency 10,000): 10000 done, under 2 s: true
  (one platform thread each would need 10,000 OS threads of about 1 MB stack reserve each)
```

## 19. The cross-check: MiniFlux vs the real Reactor vs Python
The Reactor side (`XRun.java`) builds each pipeline with real operators (`concatMap` with prefetch 0, `concatWithValues`, `reduce(...).flux()`, and so on):

```java
import reactor.core.publisher.*; import org.reactivestreams.Subscription; import java.io.*; import java.util.*;
// the same pipeline language as MiniFlux, built on the REAL Reactor; reads "PIPELINE#CHUNK" lines, prints "values|C" or "values|E:msg"
public class XRun {
    static Flux<Long> build(String pipe) {
        String[] t = pipe.trim().split(" "); String[] a = t[0].split(":"); Flux<Long> f;
        switch (a[0]) {
            case "range" -> { List<Long> v = new ArrayList<>(); for (long i = 0; i < Long.parseLong(a[2]); i++) v.add(Long.parseLong(a[1]) + i); f = Flux.fromIterable(v); }
            case "just" -> f = Flux.fromStream(Arrays.stream(a[1].split(",")).map(Long::parseLong));
            case "empty" -> f = Flux.empty();
            default -> f = Flux.error(new IllegalStateException("boom"));
        }
        for (int i = 1; i < t.length; i++) { String[] o = t[i].split(":"); long k = o.length > 1 ? Long.parseLong(o[1]) : 0;
            f = switch (o[0]) {
                case "map+" -> f.map(x -> x + k); case "map*" -> f.map(x -> x * k);
                case "fail" -> f.map(x -> { if (x == k) throw new IllegalStateException("bad " + k); return x; });
                case "filter%" -> f.filter(x -> x % k == 0); case "filter>" -> f.filter(x -> x > k);
                case "skip" -> f.skip(k); case "take" -> f.take(k);
                case "takeWhile<" -> f.takeWhile(x -> x < k); case "skipWhile<" -> f.skipWhile(x -> x < k);
                case "distinct" -> f.distinct(); case "dedup" -> f.distinctUntilChanged(); case "scan" -> f.scan(Long::sum);
                case "reduce" -> f.reduce(Long::sum).flux(); case "count" -> f.count().flux(); case "default" -> f.defaultIfEmpty(k);
                case "onErrorReturn" -> f.onErrorReturn(k); case "onErrorResume" -> f.onErrorResume(e -> Flux.just(k, k + 1));
                case "startWith" -> f.startWith(k); case "concatWith" -> f.concatWithValues(k);
                case "concatMap" -> f.concatMap(x -> Flux.range(0, (int) k).map(j -> x * 10 + j), 0);
                default -> throw new IllegalArgumentException(o[0]); }; }
        return f;
    }
    static String run(String pipe, long chunk) {
        List<String> vals = new ArrayList<>(); String[] end = {null};
        build(pipe).subscribe(new BaseSubscriber<Long>() { long out, got;
            protected void hookOnSubscribe(Subscription s) { out = chunk == 0 ? Long.MAX_VALUE : chunk; request(out); }
            protected void hookOnNext(Long v) { vals.add(String.valueOf(v)); if (chunk == 0) return; if (--out < 0) end[0] = "VIOLATION"; if (++got % chunk == 0) { out += chunk; request(chunk); } }
            protected void hookOnError(Throwable e) { end[0] = end[0] == null ? "E:" + e.getMessage() : "TWO TERMINALS"; }
            protected void hookOnComplete() { end[0] = end[0] == null ? "C" : "TWO TERMINALS"; } });
        return String.join(",", vals) + "|" + (end[0] == null ? "HUNG" : end[0]);
    }
    public static void main(String[] args) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in)); String l; StringBuilder sb = new StringBuilder();
        while ((l = in.readLine()) != null) { int h = l.lastIndexOf('#'); sb.append(run(l.substring(0, h), Long.parseLong(l.substring(h + 1)))).append('\n'); }
        System.out.print(sb);
    }
}
```

```python
# Independent check of MiniFlux.java (JDK only) against the REAL Reactor 3.9.0 (XRun.java) and a plain-Python list model
# random pipelines of 1-6 operators over small sources, each read by a subscriber asking for 1-5 items at a time (or unbounded)
# xcheck.py damage -> test of the test: spoils every 100th MiniFlux answer, the check must count exactly those
import random, subprocess, sys
SEED = int(sys.argv[2]) if len(sys.argv) > 2 else 2414; R = random.Random(SEED)
def model(pipe):                                   # eager list model: (values, end) where end is 'C' or 'E:msg'
    t = pipe.split(' '); a = t[0].split(':')
    if a[0] == 'range': v, end = [int(a[1]) + i for i in range(int(a[2]))], 'C'
    elif a[0] == 'just': v, end = [int(x) for x in a[1].split(',')], 'C'
    elif a[0] == 'empty': v, end = [], 'C'
    else: v, end = [], 'E:boom'
    for op in t[1:]:
        o = op.split(':'); n, k = o[0], (int(o[1]) if len(o) > 1 else 0)
        if n == 'map+': v = [x + k for x in v]
        elif n == 'map*': v = [x * k for x in v]
        elif n == 'fail':
            if k in v: v, end = v[:v.index(k)], f'E:bad {k}'
        elif n == 'filter%': v = [x for x in v if x % k == 0]
        elif n == 'filter>': v = [x for x in v if x > k]
        elif n == 'skip': v = v[k:]
        elif n == 'take':
            if len(v) >= k: v, end = v[:k], 'C'
        elif n == 'takeWhile<':
            i = next((i for i, x in enumerate(v) if x >= k), None)
            if i is not None: v, end = v[:i], 'C'
        elif n == 'skipWhile<':
            i = next((i for i, x in enumerate(v) if x >= k), len(v)); v = v[i:]
        elif n == 'distinct': v = list(dict.fromkeys(v))
        elif n == 'dedup': v = [x for i, x in enumerate(v) if i == 0 or v[i - 1] != x]
        elif n == 'scan':
            s, out = 0, []
            for x in v: s += x; out.append(s)
            v = out
        elif n == 'reduce': v = [] if end != 'C' else ([sum(v)] if v else [])
        elif n == 'count': v = [] if end != 'C' else [len(v)]
        elif n == 'default': v = v if v or end != 'C' else [k]
        elif n == 'onErrorReturn':
            if end != 'C': v, end = v + [k], 'C'
        elif n == 'onErrorResume':
            if end != 'C': v, end = v + [k, k + 1], 'C'
        elif n == 'startWith': v = [k] + v
        elif n == 'concatWith':
            if end == 'C': v = v + [k]
        elif n == 'concatMap': v = [x * 10 + j for x in v for j in range(k)]
    return ','.join(map(str, v)) + '|' + end
def gen():
    r = R.random()
    if r < .6: src = f'range:{R.randint(-3, 5)}:{R.randint(0, 12)}'
    elif r < .85: src = 'just:' + ','.join(str(R.randint(-2, 6)) for _ in range(R.randint(1, 8)))
    elif r < .93: src = 'empty'
    else: src = 'error'
    ops = []
    for _ in range(R.randint(1, 6)):
        n = R.choice(['map+', 'map*', 'fail', 'fail', 'filter%', 'filter>', 'skip', 'take', 'take', 'takeWhile<', 'skipWhile<', 'distinct', 'dedup', 'scan',
                      'reduce', 'count', 'default', 'onErrorReturn', 'onErrorResume', 'startWith', 'concatWith', 'concatMap'])
        k = {'map*': R.randint(-2, 3), 'filter%': R.randint(1, 4), 'skip': R.randint(0, 4), 'take': R.randint(0, 6), 'concatMap': R.randint(0, 3)}.get(n, R.randint(-3, 8))
        ops.append(n if n in ('distinct', 'dedup', 'scan', 'reduce', 'count') else f'{n}:{k}')
    return ' '.join([src] + ops) + '#' + str(R.choice([0, 1, 1, 2, 3, 5]))
cases = [gen() for _ in range(3000)]
run = lambda cmd: subprocess.run(cmd, input='\n'.join(cases) + '\n', capture_output=True, text=True, check=True).stdout.split('\n')
mini = run(['java', 'MiniFlux.java', 'x']); real = run(['java', '-cp', '/tmp/d14lib/*:/tmp/d14xr', 'XRun'])
if 'damage' in sys.argv: mini = [m + ('X' if i % 100 == 0 else '') for i, m in enumerate(mini[:3000])]
bad_real = sum(mini[i] != real[i] for i in range(3000)); bad_py = sum(mini[i] != model(c[:c.rindex('#')]) for i, c in enumerate(cases)); py_real = sum(real[i] != model(c[:c.rindex('#')]) for i, c in enumerate(cases))
for i, c in enumerate(cases):
    if mini[i] != real[i] and 'damage' not in sys.argv and bad_real < 6: print('  differ:', c, '| mini', mini[i], '| reactor', real[i], '| python', model(c[:c.rindex('#')]))
print(f'{len(cases):,} pipelines (seed {SEED}), {sum(1 for c in cases if c.endswith("#0")):,} unbounded, {sum("|E:" in r for r in real[:3000]):,} end in an error, {sum(r.startswith("|") for r in real[:3000]):,} emit nothing')
print(f'MiniFlux vs REAL Reactor 3.9.0: {bad_real} differ; MiniFlux vs Python model: {bad_py} differ; Reactor vs Python model: {py_real} differ')
print(f'backpressure violations (more items than requested) or double/missing terminals: MiniFlux {sum(("VIOLATION" in m) or ("TWO" in m) or ("HUNG" in m) for m in mini)}, Reactor {sum(("VIOLATION" in m) or ("TWO" in m) or ("HUNG" in m) for m in real)}')
```

Real output (seed 2414, then the test of the test, then seed 77):

```text
3,000 pipelines (seed 2414), 531 unbounded, 308 end in an error, 1,000 emit nothing
MiniFlux vs REAL Reactor 3.9.0: 0 differ; MiniFlux vs Python model: 0 differ; Reactor vs Python model: 0 differ
backpressure violations (more items than requested) or double/missing terminals: MiniFlux 0, Reactor 0

3,000 pipelines (seed 2414), 531 unbounded, 308 end in an error, 1,000 emit nothing
MiniFlux vs REAL Reactor 3.9.0: 30 differ; MiniFlux vs Python model: 30 differ; Reactor vs Python model: 0 differ
backpressure violations (more items than requested) or double/missing terminals: MiniFlux 0, Reactor 0

3,000 pipelines (seed 77), 512 unbounded, 288 end in an error, 971 emit nothing
MiniFlux vs REAL Reactor 3.9.0: 0 differ; MiniFlux vs Python model: 0 differ; Reactor vs Python model: 0 differ
backpressure violations (more items than requested) or double/missing terminals: MiniFlux 0, Reactor 0
```

- About a third of the pipelines emit nothing (a `take:0`, a filter, an early error): kept on purpose, empty and error paths are where reactive bugs hide.
- The Python model is **eager** (it computes whole lists); it agrees with the lazy versions because each operator was modelled with its laziness rule (`take` ignores a later error, `reduce` and `count` pass errors on, `concatWith` doesn't run after an error).

## 20. Common mistakes
- Calling `block()` (or JDBC, `RestTemplate`, `Thread.sleep`) on an event-loop thread.
- Creating a `Mono` and never returning or subscribing it ("the save never ran").
- Subscribing twice to a cold `WebClient` call (two HTTP calls); use `cache()` or restructure.
- `flatMap` without a concurrency limit against a rate-limited service; `flatMap` where order matters.
- `Mono.just(expensive())` instead of `Mono.fromCallable(...)` or `defer` (runs at assembly, even if never needed).
- `subscribe()` without an error handler; `onErrorContinue` as a general error strategy.
- Retrying non-idempotent calls, or retrying 4xx errors; retry without backoff or a limit.
- `ThreadLocal`/MDC values lost after `publishOn` (use Context + context propagation).
- `collectList()` of an unbounded stream; `distinct()` on an endless stream (memory).
- `StepVerifier` without `verify()`; virtual-time tests that build the pipeline outside the supplier.
- Choosing WebFlux for a JPA-heavy CRUD service "for performance" (it gets slower and harder to debug); virtual threads are the simpler win.
- `synchronized` around blocking calls on JDK 21 virtual threads (pinning).

## 21. Every-corner checklist
- [ ] I can explain Publisher/Subscriber/Subscription and the signal order, and what `request(n)` means.
- [ ] I know the difference between assembly, subscription and execution, and between `just` and `fromCallable`/`defer`.
- [ ] I can pick between `map`, `flatMap`, `concatMap`, `flatMapSequential`, `zip`, `merge`, `concat`.
- [ ] I can read a request trace and explain `limitRate`, `take`, `publishOn` prefetch and the 75% refill.
- [ ] I can choose an overflow strategy (buffer, drop, latest, error) for a hot source.
- [ ] I can handle errors with `onErrorReturn/Resume/Map`, `retryWhen(backoff)` with a filter, `timeout`, `doFinally`.
- [ ] I can place `publishOn` and `subscribeOn` correctly and wrap blocking code on `boundedElastic`.
- [ ] I can explain cold vs hot, `cache`, `share`, sinks.
- [ ] I can use Context for user/tenant/trace values.
- [ ] I can write a WebFlux controller with `WebClient`, timeouts and parallel calls with `Mono.zip`.
- [ ] I can test with `StepVerifier` and virtual time.
- [ ] I can argue WebFlux vs MVC on virtual threads for a given service, including pinning.

## 22. Interview questions with answers
1. **Mono vs Flux?** `Mono` emits 0 or 1 value then completes or errors; `Flux` emits 0 to N values. Both are lazy publishers.
2. **What is backpressure?** The subscriber controls the flow by requesting n items; the publisher never sends more than requested; operators pass demand upstream (sometimes reshaped, e.g. `limitRate`, prefetch).
3. **flatMap vs concatMap?** flatMap subscribes to inner publishers concurrently and interleaves results (order lost, up to 256 by default); concatMap runs one inner at a time and keeps order; flatMapSequential is concurrent but reorders back.
4. **publishOn vs subscribeOn?** `publishOn` changes the thread for downstream operators from that point; `subscribeOn` changes the thread where subscription (and so the source) runs, wherever you put it; the one closest to the source wins.
5. **What happens if you block in WebFlux?** The event-loop thread stops serving all its other connections; latency rises for everyone; Reactor throws for `block()` on non-blocking threads, other blocking calls go undetected (BlockHound finds them).
6. **How do you call a blocking API from reactive code?** `Mono.fromCallable(() -> blocking()).subscribeOn(Schedulers.boundedElastic())`.
7. **Cold vs hot publishers?** Cold restarts for each subscriber (HTTP call, DB query); hot shares one live stream (sinks, `share()`); late subscribers to hot miss earlier values.
8. **What does `subscribe()` do?** Wires the chain bottom-up, calls `onSubscribe`, and the subscriber's request starts the data flow; without it nothing runs.
9. **How do you retry with backoff?** `retryWhen(Retry.backoff(3, Duration.ofMillis(200)).maxBackoff(Duration.ofSeconds(2)).filter(this::isTransient))`; only for idempotent calls.
10. **How do you test reactive code?** `StepVerifier.create(pub).expectNext(...).verifyComplete()`; `withVirtualTime` for delays and timeouts.
11. **WebFlux or virtual threads?** Virtual threads (Spring MVC, Java 21) for typical blocking CRUD with JDBC/JPA: simple code, similar scalability for waiting; WebFlux for streaming, gateways, high fan-out and backpressure.
12. **What is Reactor Context and why is it needed?** A per-subscription immutable map flowing upstream, replacing `ThreadLocal` because reactive code hops threads.

## 23. Scenario-based questions
1. **A WebFlux service's p99 latency jumps from 20 ms to 2 s under load, CPU is low.** Something blocks the event loop: take a thread dump and look at `reactor-http-nio` threads stuck in JDBC/socket reads; run BlockHound in tests; move the call to `boundedElastic` or R2DBC.
2. **The DMS portal page calls 3 services one after another (300 ms each).** They are chained with `flatMap`; independent calls should use `Mono.zip(a, b, c)` (about 300 ms total), with a timeout each.
3. **Uploading a 2 GB ship drawing through a WebFlux endpoint runs out of memory.** Something aggregates (`bodyToMono(byte[].class)`, `DataBufferUtils.join`); stream it with `Flux<DataBuffer>` to the storage client, and set `maxInMemorySize` limits.
4. **The vessel API gets called twice per request.** The same cold `Mono` is subscribed twice (e.g. once for logging, once for the response); use `cache()` or restructure into one chain.
5. **Logs lose the trace id after a `publishOn`.** MDC is a `ThreadLocal`; enable Micrometer context propagation (`Hooks.enableAutomaticContextPropagation()`) or put it in Reactor Context.
6. **A Kafka consumer pipeline overwhelms a downstream service that allows 20 calls at once.** `flatMap(this::call, 20)` (concurrency limit) plus `limitRate`, and a retry with backoff on 429/503.
7. **A team wants to rewrite a JPA CRUD app in WebFlux for speed.** Measure first; on Java 21 enable virtual threads in Spring MVC and size the connection pool; WebFlux with blocking JPA would be slower and harder to debug.
8. **A reactive test with `delayElements(1 minute)` takes 10 minutes.** Use `StepVerifier.withVirtualTime(() -> pipeline())` and `thenAwait`.
9. **A dashboard feed sends 1,000 updates/s but the browser handles 10/s.** `onBackpressureLatest()` or `sample(Duration.ofMillis(100))` on the SSE stream.
10. **A scheduled job does `webClient...subscribe()` and errors vanish.** Fire-and-forget without an error handler; return/compose the Mono, add `doOnError` logging, or `block()` in the (non-reactive) job thread with a timeout.

## 24. Practice tasks
- In `ReactorLab`, replace `flatMap` with `flatMap(slow, 1)` in Section 3: which other operator does it behave like now?
- Add `limitRate(2)` before `take(5)` in Section 4 and predict the request trace before running it.
- In `MiniFlux`, add `buffer:n` (emit sums of n items) and add it to `XRun` and the Python model; run `xcheck.py`.
- Change `FlowLab` Section 3 to two event loops, with requests alternating between them: what happens to request 3 now?
- The practice set: [day-14-practice-problems.md](day-14-practice-problems.md).

## 25. Quick revision
- Reactive = lazy pipelines over async values with backpressure; nothing runs until subscribe.
- `Mono` 0..1, `Flux` 0..N; `just` is eager, `fromCallable`/`defer` are lazy.
- Signals: `onSubscribe onNext* (onComplete|onError)`; demand via `request(n)`, never exceeded.
- flatMap (concurrent, unordered, limit it), concatMap (ordered, one at a time), flatMapSequential (concurrent, ordered); `Mono.zip` for parallel calls.
- `limitRate(n)`: n then 75% refills; `take(n)` caps demand and cancels; `publishOn` prefetch 256 by default.
- Hot sources: buffer (bounded), drop, latest.
- Errors are terminal: `onErrorReturn/Resume/Map`, `retryWhen(backoff)` with a filter, `timeout`, `doFinally(signal)`.
- `publishOn` = downstream thread; `subscribeOn` = source thread (nearest the source wins); blocking → `boundedElastic`.
- Never block an event loop; `block()` is caught, JDBC isn't (BlockHound).
- Cold restarts per subscriber (watch double HTTP calls); `cache()`/`share()`; Context instead of ThreadLocal.
- Test with `StepVerifier`, virtual time for delays.
- Java 21: Spring MVC + virtual threads for blocking CRUD; WebFlux for streaming, gateways and fan-out; beware pinning on JDK 21.
- **Next:** Day 15, MongoDB.
