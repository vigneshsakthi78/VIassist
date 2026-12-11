# Frontend Day 5: Asynchronous JavaScript (Event Loop, Promises, async/await, fetch)

**Goal:** understand how one JavaScript thread handles timers, network calls and clicks without blocking, and write correct asynchronous code with promises, `async`/`await` and `fetch`. Every idea is compared with the Java tools you already know: threads, `ExecutorService`, `CompletableFuture` and `HttpClient`.

**Facts used today (from official docs, read without saving):**
- **MDN Web Docs, the event loop and microtasks:** JavaScript runs one task at a time on one thread; after each task, the engine runs every queued microtask (promise callbacks, `queueMicrotask`) before the next task (timers, I/O, events) starts.
- **MDN, `Promise`:** a promise is pending, then fulfilled or rejected once; `then`, `catch` and `finally` return new promises; `Promise.all`, `allSettled`, `race` and `any` combine promises; `Promise.all([])` fulfils immediately and `Promise.any([])` rejects with an `AggregateError`.
- **MDN, `async function` and `await`:** an async function always returns a promise; `await` pauses only that function and resumes it in a microtask.
- **MDN, `fetch()` and `Response`:** `fetch` rejects only on network failure (or abort); an HTTP error such as 404 or 500 still fulfils, so check `response.ok` (status 200 to 299).
- **MDN, `AbortController` and `AbortSignal.timeout()`:** a signal cancels a fetch or any code that listens to it; `AbortSignal.timeout(ms)` aborts with a `TimeoutError`.

**How this note was verified:** every JavaScript block was run with node v24.22.1 and its real output is pasted below it. The `fetch` examples talk only to a tiny server started inside the same script on 127.0.0.1 (localhost) and closed at the end; nothing reaches the internet. Every Java equivalent was compiled with JDK 21.

## 1. One thread, one call stack
> **In one line:** JavaScript runs your code on a single thread; while a function runs, nothing else in that page can run, so long work freezes the page.
>
> **Picture:** one cashier serving a queue: fast as long as nobody stands at the counter for ten minutes.

Java gives you many threads and locks. Browser JavaScript gives you one main thread plus an event loop; waiting (for the network, a timer or a click) happens outside your code, and your callback runs later. The upside: no data races on ordinary variables, so no `synchronized`. The downside: a slow loop blocks everything, including timers, as the run below shows.

**JavaScript:**

```js
const start = Date.now();
setTimeout(() => {
  const late = Date.now() - start;
  console.log("timer asked for 10 ms, ran after at least 100 ms:", late >= 100);
}, 10);
while (Date.now() - start < 100) { /* busy work blocks the only thread */ }
console.log("busy loop finished first");
```

**Output:**

```text
busy loop finished first
timer asked for 10 ms, ran after at least 100 ms: true
```

**Java equivalent:**

```java
Thread worker = new Thread(() -> System.out.println("runs on another thread")); // Java can run work in parallel
worker.start(); // starts immediately on a second thread
worker.join(); // the main thread waits; JavaScript cannot block like this
```

## 2. The event loop: tasks and microtasks
> **In one line:** after each task the loop drains all microtasks (promise callbacks), then takes the next task (timer, I/O, event); this fixes the output order.
>
> **Picture:** a doctor who finishes every quick follow-up question from the current patient before calling the next patient in the waiting room.

Synchronous code runs first. Promise callbacks and `queueMicrotask` go to the microtask queue, which empties completely after the current task. `setTimeout(fn, 0)` goes to the task queue and waits for the next turn of the loop. This is the most asked JavaScript interview question; practice problem P1 turns it into an algorithm.

**JavaScript:**

```js
console.log("1 sync");
setTimeout(() => console.log("5 timer (task)"), 0);
Promise.resolve().then(() => console.log("3 promise (microtask)"));
queueMicrotask(() => console.log("4 queueMicrotask (microtask)"));
setTimeout(() => {
  console.log("6 second timer");
  Promise.resolve().then(() => console.log("7 microtask queued inside a timer runs before the next timer"));
}, 0);
setTimeout(() => console.log("8 third timer"), 0);
console.log("2 sync again");
```

**Output:**

```text
1 sync
2 sync again
3 promise (microtask)
4 queueMicrotask (microtask)
5 timer (task)
6 second timer
7 microtask queued inside a timer runs before the next timer
8 third timer
```

**Java equivalent:**

```java
ExecutorService loop = Executors.newSingleThreadExecutor(); // one thread taking tasks from a queue: the closest Java picture of the event loop
loop.submit(() -> System.out.println("task 1")); // like a setTimeout callback
loop.submit(() -> System.out.println("task 2")); // runs only after task 1 returns
loop.shutdown(); // Java has no separate microtask queue; CompletableFuture callbacks run on pool threads
```

## 3. Callbacks and callback hell
> **In one line:** the original async style passes a function to call later; nesting them for sequential steps becomes unreadable and error handling is manual.
>
> **Picture:** leaving instructions inside instructions inside instructions.

Node-style callbacks take `(error, result)`. Every level must check the error, and an exception thrown inside a callback cannot be caught by a `try` around the outer call because the outer call has already returned. Promises fixed this; you still meet callbacks in event listeners and old libraries.

**JavaScript:**

```js
function getUser(id, cb) { setTimeout(() => cb(null, { id, name: "Asha" }), 5); }
function getOrders(user, cb) { setTimeout(() => cb(null, [{ id: 1, total: 250 }]), 5); }
function getInvoice(order, cb) { setTimeout(() => (order.total > 1000 ? cb(new Error("too large")) : cb(null, `INV-${order.id}`)), 5); }
getUser(7, (err, user) => {
  if (err) return console.log("error", err.message);
  getOrders(user, (err2, orders) => {
    if (err2) return console.log("error", err2.message);
    getInvoice(orders[0], (err3, inv) => {
      if (err3) return console.log("error", err3.message);
      console.log(user.name, "invoice", inv);
    });
  });
});
try { setTimeout(() => { try { throw new Error("thrown later"); } catch (e) { console.log("only a try inside the callback catches:", e.message); } }, 1); }
catch (e) { console.log("never printed"); }
```

**Output:**

```text
only a try inside the callback catches: thrown later
Asha invoice INV-1
```

**Java equivalent:**

```java
ScheduledExecutorService ses = Executors.newSingleThreadScheduledExecutor(); // timers in Java
ses.schedule(() -> System.out.println("callback after 5 ms"), 5, TimeUnit.MILLISECONDS); // like setTimeout(cb, 5)
ses.shutdown(); // already scheduled work still runs
```

## 4. Promises: a value that arrives later
> **In one line:** a Promise is pending, then fulfilled with a value or rejected with an error, exactly once; it is JavaScript's CompletableFuture.
>
> **Picture:** a restaurant buzzer: it will buzz once, either "food ready" or "sorry, sold out".

`new Promise((resolve, reject) => ...)` wraps callback code. Calling `resolve` a second time does nothing. `then` registers what to do with the value; its callback always runs asynchronously, even when the promise is already fulfilled. `Promise.resolve(x)` and `Promise.reject(e)` make settled promises, like `CompletableFuture.completedFuture`.

**JavaScript:**

```js
function delay(ms, value) { return new Promise((resolve) => setTimeout(() => resolve(value), ms)); }
const p = new Promise((resolve, reject) => { resolve("first"); resolve("second"); reject(new Error("ignored")); });
p.then((v) => console.log("settled once with", v));
console.log("then callbacks never run synchronously");
delay(10, 42).then((v) => console.log("after 10 ms:", v));
Promise.reject(new Error("no stock")).catch((e) => console.log("rejected:", e.message));
const pending = new Promise(() => {});
console.log(Object.prototype.toString.call(pending), typeof pending.then);
```

**Output:**

```text
then callbacks never run synchronously
[object Promise] function
settled once with first
rejected: no stock
after 10 ms: 42
```

**Java equivalent:**

```java
CompletableFuture<String> p = new CompletableFuture<>(); // pending
p.complete("first"); p.complete("second"); // the second completion is ignored, like resolve twice
p.thenAccept(v -> System.out.println("settled once with " + v)); // runs now on this thread, unlike a JavaScript then
CompletableFuture<Integer> later = CompletableFuture.supplyAsync(() -> 42); // like delay(10, 42)
```

## 5. Chaining then, catch and finally
> **In one line:** each then returns a new promise for whatever its callback returns; returning a promise waits for it; a thrown error skips to the next catch.
>
> **Picture:** an assembly line where each station passes its output on, and a fault sends the item straight to the repair desk.

Return values matter: forgetting `return` inside a `then` passes `undefined` along (a top Day 5 bug). `catch` returns a normal value to recover, or throws to keep failing. `finally` runs either way and passes the original result through. Compare with `thenApply` (map), `thenCompose` (flatMap), `exceptionally` (recover) and `whenComplete` (finally) in Java.

**JavaScript:**

```js
const delay = (ms, v) => new Promise((r) => setTimeout(() => r(v), ms));
Promise.resolve(2)
  .then((x) => x * 10)
  .then((x) => delay(5, x + 1))
  .then((x) => { console.log("value", x); if (x > 20) throw new Error("over limit"); return x; })
  .then(() => console.log("skipped because of the error"))
  .catch((e) => { console.log("caught", e.message); return 0; })
  .finally(() => console.log("finally sees no value and passes the result on"))
  .then((x) => console.log("recovered with", x));
```

**Output:**

```text
value 21
caught over limit
finally sees no value and passes the result on
recovered with 0
```

**Java equivalent:**

```java
CompletableFuture.completedFuture(2) // start
    .thenApply(x -> x * 10) // map
    .thenCompose(x -> CompletableFuture.supplyAsync(() -> x + 1)) // flatMap: wait for another future
    .thenApply(x -> { if (x > 20) throw new IllegalStateException("over limit"); return x; }) // a throw fails the chain
    .exceptionally(e -> 0) // recover, like catch
    .whenComplete((v, e) -> System.out.println("finally")) // like finally
    .thenAccept(x -> System.out.println("recovered with " + x)); // recovered with 0
```

## 6. Rejections and unhandled rejections
> **In one line:** a rejected promise with no catch is an unhandled rejection: Node stops the process by default and browsers log an error; always end a chain with catch or await it inside try.
>
> **Picture:** a returned letter that nobody opens, until the post office shuts the house down.

Errors thrown inside `then` callbacks become rejections. A `try` around code that only *creates* a promise does not catch its later rejection. In Node an unhandled rejection crashes the process (here a handler prints it instead, so the run is readable). In Java, an exception inside a `CompletableFuture` that nobody joins is silently lost, which is arguably worse.

**JavaScript:**

```js
process.on("unhandledRejection", (reason) => console.log("unhandled rejection:", reason.message));
function risky() { return Promise.reject(new Error("db down")); }
try { risky(); } catch (e) { console.log("never printed: try does not see later rejections"); }
risky().catch((e) => console.log("handled with catch:", e.message));
new Promise(() => { throw new Error("thrown in executor"); }).catch((e) => console.log("executor throw becomes a rejection:", e.message));
Promise.resolve().then(() => JSON.parse("{bad json")).catch((e) => console.log(e.name, "from inside then"));
```

**Output:**

```text
handled with catch: db down
executor throw becomes a rejection: thrown in executor
SyntaxError from inside then
unhandled rejection: db down
```

**Java equivalent:**

```java
CompletableFuture<Void> lost = CompletableFuture.runAsync(() -> { throw new IllegalStateException("db down"); }); // nobody joins: the error is silently lost
try { lost.join(); } catch (CompletionException e) { System.out.println("join rethrows: " + e.getCause().getMessage()); } // joining surfaces it
```

## 7. async and await
> **In one line:** an async function returns a promise; await pauses only that function until a promise settles, so asynchronous code reads like blocking Java code.
>
> **Picture:** putting a bookmark in a book while the kettle boils, then reading on from the bookmark.

`await` works on any value (a non-promise is wrapped). Errors from awaited promises are thrown at the `await`, so plain `try`/`catch`/`finally` works. Top-level `await` is allowed in ES modules. Code after the call to an async function keeps running: the caller is not paused, only the async function is. Java 21 virtual threads give the same readable style by making blocking cheap.

**JavaScript:**

```js
const delay = (ms, v) => new Promise((r) => setTimeout(() => r(v), ms));
async function loadProfile(id) {
  console.log("loadProfile start", id);
  const user = await delay(5, { id, name: "Ravi" });
  const orders = await delay(5, [120, 300]);
  if (id < 0) throw new Error("bad id");
  return `${user.name}: ${orders.length} orders`;
}
async function main() {
  const p = loadProfile(7);
  console.log("caller keeps running; got a", p.constructor.name);
  console.log(await p);
  try { await loadProfile(-1); } catch (e) { console.log("caught with try:", e.message); } finally { console.log("finally runs"); }
  console.log(await 5, "(await on a plain value)");
}
main();
```

**Output:**

```text
loadProfile start 7
caller keeps running; got a Promise
Ravi: 2 orders
loadProfile start -1
caught with try: bad id
finally runs
5 (await on a plain value)
```

**Java equivalent:**

```java
try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) { // Java 21 virtual threads
    Future<String> p = ex.submit(() -> { Thread.sleep(5); return "Ravi: 2 orders"; }); // blocking code on a cheap thread
    System.out.println(p.get()); // get() blocks this thread; await suspends only the async function
} // the executor waits for its tasks when closed
```

## 8. Sequential versus parallel awaits
> **In one line:** awaiting independent calls one after another adds their times; start them all first and await Promise.all to overlap them.
>
> **Picture:** boiling the kettle and toasting bread at the same time instead of one after the other.

A dashboard that loads the user, the orders and the notifications with three sequential awaits takes the sum of the three latencies. Starting all three calls and awaiting `Promise.all` takes roughly the slowest one. Keep sequential awaits only when a call needs the previous result. (Times below are rounded to the nearest 100 ms so the output repeats.)

**JavaScript:**

```js
const delay = (ms, v) => new Promise((r) => setTimeout(() => r(v), ms));
const round = (ms) => Math.round(ms / 100) * 100;
async function sequential() {
  const t0 = performance.now();
  const a = await delay(200, "user"), b = await delay(200, "orders");
  return [a, b, round(performance.now() - t0)];
}
async function parallel() {
  const t0 = performance.now();
  const [a, b] = await Promise.all([delay(200, "user"), delay(200, "orders")]);
  return [a, b, round(performance.now() - t0)];
}
(async () => {
  console.log("sequential", await sequential());
  console.log("parallel  ", await parallel());
})();
```

**Output:**

```text
sequential [ 'user', 'orders', 400 ]
parallel   [ 'user', 'orders', 200 ]
```

**Java equivalent:**

```java
CompletableFuture<String> a = CompletableFuture.supplyAsync(() -> "user"); // both start now
CompletableFuture<String> b = CompletableFuture.supplyAsync(() -> "orders"); // in parallel
CompletableFuture.allOf(a, b).join(); // wait for both, like await Promise.all
System.out.println(a.join() + " " + b.join()); // user orders
```

## 9. Promise.all, allSettled, race and any
> **In one line:** all fails fast on the first rejection; allSettled waits for every result; race takes the first to settle either way; any takes the first success.
>
> **Picture:** four ways to wait for friends: everyone or nothing, everyone whatever happens, whoever arrives first, the first one who actually brings food.

Use `all` when every result is required, `allSettled` for independent widgets that may fail separately, `race` for a timeout, and `any` for redundant mirrors. Note that `all` rejecting does not cancel the other operations; they keep running unless you abort them (section 10). Practice problem P2 simulates all four.

**JavaScript:**

```js
const ok = (ms, v) => new Promise((r) => setTimeout(() => r(v), ms));
const fail = (ms, m) => new Promise((_, j) => setTimeout(() => j(new Error(m)), ms));
(async () => {
  console.log("all       ", await Promise.all([ok(10, "a"), ok(5, "b")]));
  console.log("all fails ", await Promise.all([ok(10, "a"), fail(5, "b failed")]).catch((e) => e.message));
  const settled = await Promise.allSettled([ok(10, "a"), fail(5, "b failed")]);
  console.log("allSettled", settled.map((s) => s.status + ":" + (s.value ?? s.reason.message)));
  console.log("race      ", await Promise.race([ok(10, "slow"), fail(5, "fast failure")]).catch((e) => "rejected " + e.message));
  console.log("any       ", await Promise.any([fail(5, "mirror 1 down"), ok(10, "mirror 2")]));
  console.log("any empty ", await Promise.any([]).catch((e) => e.constructor.name));
  console.log("all empty ", await Promise.all([]));
})();
```

**Output:**

```text
all        [ 'a', 'b' ]
all fails  b failed
allSettled [ 'fulfilled:a', 'rejected:b failed' ]
race       rejected fast failure
any        mirror 2
any empty  AggregateError
all empty  []
```

**Java equivalent:**

```java
CompletableFuture<String> a = CompletableFuture.supplyAsync(() -> "a"), b = CompletableFuture.supplyAsync(() -> "b"); // two calls
CompletableFuture.allOf(a, b).join(); // like Promise.all, but returns Void: read each future afterwards
Object first = CompletableFuture.anyOf(a, b).join(); // like Promise.race: the first to complete, success or failure
System.out.println(first); // a or b
```

## 10. Timeouts and cancellation with AbortController
> **In one line:** promises cannot be cancelled by themselves; pass an AbortSignal to fetch or your own code, and abort it on a timeout, a new search or leaving the page.
>
> **Picture:** a walkie-talkie given to a runner: one word and they stop.

`AbortSignal.timeout(ms)` makes a signal that aborts by itself. `AbortSignal.any([a, b])` combines signals. Your own async functions should accept a `signal`, clear their timers on abort and reject with `signal.reason`. Java's `future.cancel(true)` and `orTimeout` play the same role.

**JavaScript:**

```js
function wait(ms, signal) {
  return new Promise((resolve, reject) => {
    signal?.throwIfAborted();
    const id = setTimeout(() => resolve(`done after ${ms} ms`), ms);
    signal?.addEventListener("abort", () => { clearTimeout(id); reject(signal.reason); }, { once: true });
  });
}
const c = new AbortController();
setTimeout(() => c.abort(new Error("user left the page")), 20);
wait(1000, c.signal).catch((e) => console.log("cancelled:", e.message));
wait(1000, AbortSignal.timeout(30)).catch((e) => console.log("timed out:", e.name));
wait(10).then((v) => console.log(v));
setTimeout(() => wait(5, c.signal).catch((e) => console.log("already aborted:", e.message)), 40);
```

**Output:**

```text
done after 10 ms
cancelled: user left the page
timed out: TimeoutError
already aborted: user left the page
```

**Java equivalent:**

```java
CompletableFuture<String> slow = CompletableFuture.supplyAsync(() -> { try { Thread.sleep(1000); } catch (InterruptedException e) { } return "done"; }); // a slow call
try { slow.orTimeout(30, TimeUnit.MILLISECONDS).join(); } catch (CompletionException e) { System.out.println("timed out: " + e.getCause().getClass().getSimpleName()); } // TimeoutException
```

## 11. fetch: calling an HTTP API
> **In one line:** fetch(url, options) returns a promise for a Response; read the body once with json() or text(); it is the browser's HttpClient.
>
> **Picture:** ordering by post: the envelope (status and headers) arrives first, and you open the parcel (body) separately.

The run below starts a tiny server on 127.0.0.1 inside the same script, calls it three times and closes it. Note the two awaits: one for the headers, one for the body. Sending JSON needs `method`, a `content-type` header and `JSON.stringify` for the body. Day 10 adds CORS, credentials and tokens when the server is Spring Boot.

**JavaScript:**

```js
const http = require("node:http");
const server = http.createServer((req, res) => {
  const send = (status, body) => { res.writeHead(status, { "content-type": "application/json" }); res.end(JSON.stringify(body)); };
  if (req.method === "GET" && req.url === "/api/links/abc") return send(200, { code: "abc", url: "https://example.com" });
  if (req.method === "POST" && req.url === "/api/links") {
    let raw = "";
    req.on("data", (chunk) => (raw += chunk));
    req.on("end", () => send(201, { code: "x1", url: JSON.parse(raw).url }));
    return;
  }
  send(404, { error: "not found" });
});
server.listen(0, "127.0.0.1", async () => {
  const base = `http://127.0.0.1:${server.address().port}`;
  const res = await fetch(`${base}/api/links/abc`);
  console.log(res.status, res.ok, res.headers.get("content-type"));
  console.log(await res.json());
  const missing = await fetch(`${base}/api/links/zzz`);
  console.log(missing.status, missing.ok, await missing.json());
  const created = await fetch(`${base}/api/links`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ url: "https://example.org" }) });
  console.log(created.status, await created.json());
  server.close(); server.closeAllConnections();
});
```

**Output:**

```text
200 true application/json
{ code: 'abc', url: 'https://example.com' }
404 false { error: 'not found' }
201 { code: 'x1', url: 'https://example.org' }
```

**Java equivalent:**

```java
HttpClient client = HttpClient.newHttpClient(); // like the browser's fetch
HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/api/links/abc")).GET().build(); // placeholder local URL
CompletableFuture<HttpResponse<String>> res = client.sendAsync(req, HttpResponse.BodyHandlers.ofString()); // asynchronous, like fetch
res.thenAccept(r -> System.out.println(r.statusCode() + " " + r.body())); // not run here: compile only
```

## 12. fetch error handling: three different failures
> **In one line:** a 404 or 500 does not reject fetch; check response.ok; a network failure rejects with a TypeError; a bad body rejects at json().
>
> **Picture:** a parcel that arrives with "address unknown" stamped on it is still a delivered parcel.

Handle all three: (1) network failure or abort: `fetch` rejects; (2) HTTP error: `res.ok` is false, so read the error body and throw your own error; (3) a body that is not JSON: `res.json()` rejects with a `SyntaxError`. `Response` objects can be created directly, which makes this easy to test without a server; the network failure below uses a localhost port that was just closed.

**JavaScript:**

```js
class HttpError extends Error { constructor(status, body) { super(`HTTP ${status}`); this.status = status; this.body = body; } }
async function getJson(res) {
  if (!res.ok) throw new HttpError(res.status, await res.text());
  return res.json();
}
(async () => {
  console.log(await getJson(new Response('{"code":"abc"}', { status: 200 })));
  try { await getJson(new Response('{"error":"not found"}', { status: 404 })); } catch (e) { console.log(e.name, e.message, e.status, e.body); }
  try { await getJson(new Response("<html>oops</html>", { status: 200 })); } catch (e) { console.log(e.name, "from json()"); }
  const server = require("node:http").createServer().listen(0, "127.0.0.1");
  await new Promise((r) => server.once("listening", r));
  const port = server.address().port;
  await new Promise((r) => server.close(r));
  try { await fetch(`http://127.0.0.1:${port}/`); } catch (e) { console.log(e.name, e.message, e.cause.code); }
})();
```

**Output:**

```text
{ code: 'abc' }
Error HTTP 404 404 {"error":"not found"}
SyntaxError from json()
TypeError fetch failed ECONNREFUSED
```

**Java equivalent:**

```java
HttpResponse<String> r = null; // placeholder for client.send(...)
if (r != null && r.statusCode() >= 400) throw new IllegalStateException("HTTP " + r.statusCode()); // Java's HttpClient also does not throw on 404
try { HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:1/")).build(), HttpResponse.BodyHandlers.ofString()); } catch (ConnectException e) { System.out.println("network failure"); } // like the TypeError
```

## 13. Retries with exponential backoff
> **In one line:** retry only failures that may succeed later (network errors, 503, 429), wait longer each time with a cap, and give up after a few tries.
>
> **Picture:** knocking again a little later each time, not hammering the door.

Never retry a 400 or 401: it will fail again. A POST that creates something should be retried only if the server supports idempotency keys. Adding random jitter spreads retries from many clients. Practice problem P4 computes the waits; Spring Retry and Resilience4j do the same on the Java side.

**JavaScript:**

```js
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function withRetry(fn, { retries = 3, base = 5, cap = 40 } = {}) {
  for (let attempt = 0; ; attempt++) {
    try { return await fn(attempt); }
    catch (e) {
      const retryable = e.status === 503 || e.status === 429 || e.name === "TypeError";
      if (!retryable || attempt >= retries) throw e;
      const wait = Math.min(cap, base * 2 ** attempt);
      console.log(`attempt ${attempt + 1} failed (${e.status ?? e.name}), waiting ${wait} ms`);
      await sleep(wait);
    }
  }
}
const flaky = (failures) => async (attempt) => { if (attempt < failures) throw Object.assign(new Error("busy"), { status: 503 }); return `ok on attempt ${attempt + 1}`; };
(async () => {
  console.log(await withRetry(flaky(2)));
  await withRetry(async () => { throw Object.assign(new Error("bad input"), { status: 400 }); }).catch((e) => console.log("not retried:", e.status));
  await withRetry(flaky(9), { retries: 2 }).catch((e) => console.log("gave up:", e.message));
})();
```

**Output:**

```text
attempt 1 failed (503), waiting 5 ms
attempt 2 failed (503), waiting 10 ms
ok on attempt 3
not retried: 400
attempt 1 failed (503), waiting 5 ms
attempt 2 failed (503), waiting 10 ms
gave up: busy
```

**Java equivalent:**

```java
int attempt = 0; long base = 5, cap = 40; // same policy in Java
while (true) { try { System.out.println("call"); break; } catch (RuntimeException e) { if (++attempt > 3) throw e; Thread.sleep(Math.min(cap, base << (attempt - 1))); } } // capped exponential backoff
```

## 14. Async iteration: for await and async generators
> **In one line:** an async generator yields values that arrive over time (pages of results, stream chunks), and for await consumes them one by one.
>
> **Picture:** a conveyor belt that brings the next box only when it is ready.

Paginated APIs, server-sent events and streamed response bodies fit this shape. `response.body` in fetch is a stream you can read chunk by chunk. The closest Java picture is an `Iterator` whose `next()` blocks, or a reactive `Flux` in Spring WebFlux.

**JavaScript:**

```js
async function* pages(total, size) {
  for (let start = 0; start < total; start += size) {
    await new Promise((r) => setTimeout(r, 5));
    yield Array.from({ length: Math.min(size, total - start) }, (_, i) => start + i + 1);
  }
}
(async () => {
  let count = 0;
  for await (const page of pages(7, 3)) { console.log("page", page); count += page.length; }
  console.log("items", count);
  const body = new Response("chunked text").body;
  let bytes = 0;
  for await (const chunk of body) bytes += chunk.length;
  console.log("stream bytes", bytes);
})();
```

**Output:**

```text
page [ 1, 2, 3 ]
page [ 4, 5, 6 ]
page [ 7 ]
items 7
stream bytes 12
```

**Java equivalent:**

```java
Iterator<List<Integer>> pages = List.of(List.of(1, 2, 3), List.of(4, 5, 6), List.of(7)).iterator(); // a blocking iterator over pages
while (pages.hasNext()) System.out.println("page " + pages.next()); // for await without the waiting
```

## 15. Race conditions in the UI: latest request wins
> **In one line:** when a user types fast, older responses can arrive after newer ones; ignore or abort stale requests so the screen shows the latest query.
>
> **Picture:** two letters posted a day apart: the older one may still arrive second.

Single-threaded does not mean race-free. Typical fix: abort the previous request with its `AbortController`, or keep a request counter and drop responses whose number is not the latest. React's effect cleanup (Day 8) uses the same idea. Practice problem P5 computes which responses reach the screen.

**JavaScript:**

```js
const sleep = (ms, signal) => new Promise((resolve, reject) => {
  const id = setTimeout(resolve, ms);
  signal?.addEventListener("abort", () => { clearTimeout(id); reject(signal.reason); }, { once: true });
});
const latency = { j: 30, ja: 5, jav: 20 };
let shownNaive = [], shownSafe = [], current = null;
async function searchNaive(q) { await sleep(latency[q]); shownNaive.push(q); }
async function searchSafe(q) {
  current?.abort();
  const c = (current = new AbortController());
  try { await sleep(latency[q], c.signal); shownSafe.push(q); } catch { /* stale request aborted */ }
}
for (const [i, q] of ["j", "ja", "jav"].entries()) setTimeout(() => { searchNaive(q); searchSafe(q); }, i * 2);
setTimeout(() => console.log("naive screen history", shownNaive, "final:", shownNaive.at(-1)), 60);
setTimeout(() => console.log("safe screen history ", shownSafe, "final:", shownSafe.at(-1)), 60);
```

**Output:**

```text
naive screen history [ 'ja', 'jav', 'j' ] final: j
safe screen history  [ 'jav' ] final: jav
```

**Java equivalent:**

```java
AtomicLong latest = new AtomicLong(); // request counter
long mine = latest.incrementAndGet(); // number this request
String response = "results"; // placeholder for the reply
if (mine == latest.get()) System.out.println("show " + response); // drop the reply if a newer request was sent
```

## 16. Browser-only async: events, rendering and long tasks
> **In one line:** clicks and key presses are tasks; the browser renders between tasks; long tasks make the page janky, so split work or move it to a Web Worker.
>
> **Picture:** a stage crew that can change the scenery only between scenes.

Event listeners run as tasks; `requestAnimationFrame` runs just before the next paint; a Web Worker is a real second thread that talks to the page with messages (closest to a Java thread with a `BlockingQueue`). These need a browser, so the block is shown, not run.

**JavaScript (browser):**

```js
// not run: needs a browser page with a button and a status element
const button = document.querySelector("#save");
const status = document.querySelector("#status");
button.addEventListener("click", async () => {
  button.disabled = true;               // stop double submits while waiting
  status.textContent = "Saving...";      // the browser paints this before the fetch finishes
  try {
    const res = await fetch("/api/links", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ url: "https://example.com" }) });
    status.textContent = res.ok ? "Saved" : `Error ${res.status}`;
  } catch {
    status.textContent = "Network problem, please retry";
  } finally {
    button.disabled = false;
  }
});
requestAnimationFrame(() => console.log("runs right before the next paint"));
const worker = new Worker("heavy.js");   // a real background thread for CPU-heavy work
worker.postMessage({ numbers: [5, 3, 9] });
worker.onmessage = (e) => console.log("worker result", e.data);
```

**Java equivalent:**

```java
javax.swing.SwingUtilities.invokeLater(() -> System.out.println("UI update on the event dispatch thread")); // Swing has the same single UI thread rule
new Thread(() -> System.out.println("heavy work off the UI thread")).start(); // like a Web Worker
```


## 17. Java habits that bite in async JavaScript
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Java habit | JavaScript reality | Do this instead |
|---|---|---|
| block with future.get() | nothing can block the only thread | await inside an async function |
| a new thread per slow job | one thread plus an event loop | async I/O; Web Worker for CPU work |
| synchronized for shared state | no data races, but stale responses still race | abort or ignore stale requests |
| HttpClient throws on failure only | fetch fulfils on 404 and 500 | check res.ok every time |
| exceptions propagate up the stack | a missing await loses the error | await or return every promise |
| forEach is fine for side effects | forEach does not wait for async callbacks | for...of with await, or Promise.all |
| Thread.sleep for delays | no sleep; busy loops freeze the page | await a setTimeout promise |
| thenApply versus thenCompose | then flattens returned promises automatically | just return the value or promise |
| future.cancel(true) | promises cannot be cancelled | AbortController signals |
| allOf then join each future | Promise.all returns the values in order | destructure the array |
| silently lost async exceptions | unhandled rejections crash Node | end chains with catch |
| retry loops everywhere | retrying 4xx never helps | retry 503, 429 and network errors only |

## 18. Scenarios: what would you do?
> **In one line:** twelve async bugs from real projects.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | Page shows "undefined" for the user name | missing return in a then callback | return the value; prefer async/await |
| 2 | "All saved" appears before saving ends | async callback inside forEach | for...of with await or Promise.all |
| 3 | Error page never shows for a 404 | fetch does not reject on HTTP errors | check res.ok and throw |
| 4 | Dashboard takes 3 seconds | three independent sequential awaits | start all, await Promise.all |
| 5 | Search shows results for an older query | out-of-order responses | abort the previous request |
| 6 | Node server exits on a bad request | unhandled rejection | catch at the boundary |
| 7 | Spinner never stops after an error | spinner reset only on success | reset in finally |
| 8 | Page freezes while sorting 1 million rows | long task on the main thread | Web Worker or chunked work |
| 9 | Double orders after a slow click | button not disabled while waiting | disable during the request; idempotency key |
| 10 | Retry storm after an outage | immediate fixed retries from every client | exponential backoff with jitter and a cap |
| 11 | Request hangs forever on a bad network | no timeout | AbortSignal.timeout |
| 12 | try/catch does not catch a failed call | promise returned without await inside try | return await inside try |

## 19. Interview questions on today
> **In one line:** the async questions every frontend round asks.
>
> **Picture:** the second warm-up set.

**Q1. What is the event loop?**

<details><summary>Answer</summary>

The loop that runs one task at a time on the main thread, draining all microtasks after each task, so callbacks run when the stack is empty.

</details>

**Q2. Microtask versus task?**

<details><summary>Answer</summary>

Microtasks (promise callbacks, queueMicrotask) run right after the current task, all of them; tasks (timers, I/O, events) run one per loop turn.

</details>

**Q3. Why does setTimeout(fn, 0) not run immediately?**

<details><summary>Answer</summary>

It queues a task, which runs only after the current code and all microtasks finish; browsers also clamp nested timers.

</details>

**Q4. Promise.all versus allSettled?**

<details><summary>Answer</summary>

all rejects as soon as one input rejects; allSettled always fulfils with a status for every input.

</details>

**Q5. Does fetch reject on a 500?**

<details><summary>Answer</summary>

No. It rejects only on network errors or abort; check response.ok or response.status.

</details>

**Q6. How do you cancel a fetch?**

<details><summary>Answer</summary>

Pass signal from an AbortController and call abort(), or use AbortSignal.timeout(ms).

</details>

**Q7. async/await versus then?**

<details><summary>Answer</summary>

Same promises underneath; await reads sequentially and lets try/catch handle errors, then is useful for small chains.

</details>

**Q8. How is this different from Java threads?**

<details><summary>Answer</summary>

JavaScript code never runs in parallel on the main thread; waiting is done by the runtime, not by blocked threads, so there are no locks but long code blocks everything.

</details>

## 20. What to practise next
> **In one line:** solve the Day 5 set, then add types with TypeScript.
>
> **Picture:** the timing is done; next, the safety net.

Practice set: [Day 5 practice problems](day-05-practice-problems.md). Previous: [Day 4](day-04-javascript-core.md). Next: [Day 6: TypeScript](day-06-typescript.md). Track index: [INDEX](INDEX.md).
