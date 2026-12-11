# Python Day 9: Async Basics and FastAPI Concepts

**Goal:** understand Python concurrency as a Java developer (threads, the GIL, processes and `asyncio`), write `async`/`await` code that runs many slow I/O calls at once (exactly what AI services do when they call LLM and vector-database APIs), and learn FastAPI, the most popular Python web framework for AI backends, by mapping every idea to Spring Boot. FastAPI and pydantic are third-party, so their code is **marked not run**; a small pure-Python router shows the same mechanics and does run.

**Facts used today (from official docs, read without saving):**
- **Python docs, asyncio:** `asyncio.run()` starts the event loop; `async def` defines a coroutine function, and calling it returns a coroutine object that does nothing until awaited; `asyncio.gather` returns results in the order of its arguments; `TaskGroup` (3.11+) cancels the other tasks if one fails and raises an `ExceptionGroup`; `asyncio.timeout` (3.11+) cancels a block that takes too long; `asyncio.to_thread` runs a blocking function in a thread so the loop keeps going.
- **Python docs, threading and concurrent.futures:** in CPython the global interpreter lock (GIL) lets only one thread run Python bytecode at a time, so threads help with I/O but not with CPU-bound Python code; `ProcessPoolExecutor` uses separate processes for CPU work. CPython 3.13 added an optional free-threaded build without the GIL, a separate build that is not the default.
- **FastAPI docs, First Steps:** an app is `app = FastAPI()`; a path operation is a function under a decorator such as `@app.get("/")`; it can return dicts, lists or pydantic models, which become JSON; interactive docs are served at `/docs` and the OpenAPI schema at `/openapi.json`; the development server starts with `fastapi dev`, production with `fastapi run`.
- **FastAPI docs, Concurrency and async / await:** use `async def` when you call libraries with `await`; use plain `def` for blocking libraries, and FastAPI runs those in a thread pool; the same applies to dependencies; "if you just don't know, use normal def".

**How this note was verified:** every runnable Python block was run with python3 (standard library only) and its real output is shown. Async examples use very short sleeps and print orders and comparisons, never raw timings. Blocks starting with `# not run` (FastAPI, pydantic, httpx, uvicorn and a process pool) were not executed. Every Java equivalent was compiled with JDK 21; Spring code is shown as `// not run` text.

**Read this with:** [Backend Day 7](../backend/day-07-mini-rest-api.md) (REST in Java), [AI Day 4](../ai-engineering/day-04-calling-llm-apis-from-java.md) (calling LLM APIs from Java).

## 1. Three ways to do several things at once
> **In one line:** threads share memory but take turns on the GIL, processes run truly in parallel, and asyncio runs many waiting tasks on one thread.
>
> **Picture:** one chef with many timers (asyncio), several chefs sharing one knife (threads with the GIL), several kitchens (processes).

| Model | Python | Good for | Java equivalent |
|---|---|---|---|
| async on one thread | asyncio, async and await | thousands of network calls (LLM APIs, databases, HTTP) | CompletableFuture chains, reactive code, virtual threads |
| threads | threading, ThreadPoolExecutor | blocking I/O libraries | ExecutorService with platform threads |
| processes | multiprocessing, ProcessPoolExecutor | CPU-heavy pure Python code | not needed: Java threads run in parallel |
| native code | numpy and similar release the GIL | number crunching (Day 10) | plain Java loops are already fast |

The key difference from Java: a Java thread pool runs CPU work on all cores; in standard CPython, threads take turns running Python code. For I/O-bound work (most web and AI backends) that hardly matters, because threads and coroutines spend their time waiting.

## 2. async def and await
> **In one line:** async def makes a coroutine function; await pauses the current coroutine until the awaited one finishes, letting the loop run others meanwhile.
>
> **Picture:** putting the kettle on and doing the dishes instead of staring at the kettle.

Calling an `async def` function does **not** run it; it returns a coroutine object. `await` runs it (inside another coroutine), and `asyncio.run(main())` starts everything from normal code. Forgetting `await` is the classic bug: you get a coroutine object instead of a result, and Python warns that it was never awaited.

**Python:**

```python
import asyncio
async def fetch(name: str) -> str:
    await asyncio.sleep(0.01)          # stands in for a network call
    return f"data for {name}"
async def main():
    coro = fetch("users")
    print(type(coro).__name__)
    print(await coro)
    print(await fetch("orders"))
asyncio.run(main())
```

**Output:**

```text
coroutine
data for users
data for orders
```

**Java equivalent:**

```java
static CompletableFuture<String> fetch(String name) { // an async method in Java
    return CompletableFuture.supplyAsync(() -> "data for " + name); // runs on a pool
} // end fetch
static void demo() { // a caller
    System.out.println(fetch("users").join()); // join waits, like await
} // end demo
```

## 3. Running coroutines concurrently: gather and create_task
> **In one line:** gather starts several coroutines together and returns their results in argument order, even though they finish in a different order.
>
> **Picture:** sending three friends to three shops at once instead of visiting the shops one after another.

Three calls of 0.2 seconds take about 0.2 seconds together, not 0.6. `create_task` starts a coroutine in the background right away. Results come back in the order you passed them, which is usually what you want; the completion order is shown separately.

**Python:**

```python
import asyncio, time
async def call(name: str, seconds: float, finished: list) -> str:
    await asyncio.sleep(seconds)
    finished.append(name)
    return name.upper()
async def main():
    finished = []
    start = time.perf_counter()
    results = await asyncio.gather(call("slow", 0.2, finished), call("fast", 0.05, finished), call("mid", 0.1, finished))
    elapsed = time.perf_counter() - start
    print("results in argument order:", results)
    print("finished in this order:", finished)
    print("took less than the 0.35 s a sequential run needs:", elapsed < 0.3)
    task = asyncio.create_task(call("background", 0.01, finished))
    print("task started, done yet?", task.done())
    print(await task, task.done())
asyncio.run(main())
```

**Output:**

```text
results in argument order: ['SLOW', 'FAST', 'MID']
finished in this order: ['fast', 'mid', 'slow']
took less than the 0.35 s a sequential run needs: True
task started, done yet? False
BACKGROUND True
```

**Java equivalent:**

```java
static void demo() { // allOf waits for several futures
    CompletableFuture<String> a = CompletableFuture.supplyAsync(() -> "SLOW"); // first call
    CompletableFuture<String> b = CompletableFuture.supplyAsync(() -> "FAST"); // second call
    CompletableFuture.allOf(a, b).join(); // wait for both
    System.out.println(List.of(a.join(), b.join())); // results in the order you list them
} // end demo
```

## 4. TaskGroup and timeouts: structured concurrency
> **In one line:** a TaskGroup waits for all its tasks and cancels the rest if one fails; asyncio.timeout cancels slow work.
>
> **Picture:** a team leader who calls everyone back the moment one member reports a disaster.

`async with asyncio.TaskGroup() as tg:` replaces most uses of `gather` in new code (3.11+): failures are not lost, and siblings are cancelled. Errors arrive as an `ExceptionGroup` (Day 5, section 7). Java 21 offers `StructuredTaskScope` as a preview API with the same idea.

**Python:**

```python
import asyncio
async def job(n: int) -> int:
    await asyncio.sleep(0.01 * n)
    if n == 2:
        raise ValueError(f"job {n} failed")
    return n * 10
async def main():
    async with asyncio.TaskGroup() as tg:
        tasks = [tg.create_task(job(n)) for n in (1, 3)]
    print([t.result() for t in tasks])
    try:
        async with asyncio.TaskGroup() as tg:
            ok = tg.create_task(job(5))
            tg.create_task(job(2))
    except* ValueError as eg:
        print("caught:", [str(e) for e in eg.exceptions], "| sibling cancelled:", ok.cancelled())
    try:
        async with asyncio.timeout(0.05):
            await asyncio.sleep(1)
    except TimeoutError:
        print("timed out after 0.05 s")
asyncio.run(main())
```

**Output:**

```text
[10, 30]
caught: ['job 2 failed'] | sibling cancelled: True
timed out after 0.05 s
```

**Java equivalent:**

```java
static int job(int n) { if (n == 2) throw new IllegalStateException("job " + n + " failed"); return n * 10; } // the work
static void demo() throws Exception { // a timeout on a future
    CompletableFuture<Integer> f = CompletableFuture.supplyAsync(() -> job(3)); // start
    System.out.println(f.orTimeout(1, TimeUnit.SECONDS).get()); // 30, or a TimeoutException if slow
} // end demo
```

## 5. The blocking-call trap and asyncio.to_thread
> **In one line:** a normal blocking call such as time.sleep or a synchronous HTTP client freezes the whole event loop; move it to a thread with asyncio.to_thread.
>
> **Picture:** one cook who stops everything to watch one pot boil: every other dish waits.

Inside `async def`, never call blocking functions (`time.sleep`, `requests.get`, a synchronous database driver). The loop has one thread; while it is blocked, no other coroutine runs. The fix is an async library (httpx, asyncpg) or `asyncio.to_thread(blocking_fn, args)`. FastAPI does this automatically for plain `def` endpoints.

**Python:**

```python
import asyncio, time
async def ticker(log: list):
    for i in range(3):
        log.append(f"tick {i}")
        await asyncio.sleep(0.02)
def blocking_io():
    time.sleep(0.12)            # a synchronous library call
    return "io done"
async def bad(log):
    time.sleep(0.06)            # blocks the loop: ticker cannot run
    log.append("bad done")
async def good(log):
    log.append(await asyncio.to_thread(blocking_io))
async def main():
    log = []
    await asyncio.gather(bad(log), ticker(log))
    print(log)
    log = []
    await asyncio.gather(good(log), ticker(log))
    print(log)
asyncio.run(main())
```

**Output:**

```text
['bad done', 'tick 0', 'tick 1', 'tick 2']
['tick 0', 'tick 1', 'tick 2', 'io done']
```

**Java equivalent:**

```java
static void demo() throws Exception { // with virtual threads, blocking calls are cheap
    try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) { // Java 21
        Future<String> f = ex.submit(() -> { Thread.sleep(60); return "io done"; }); // blocking is fine here
        System.out.println(f.get()); // io done
    } // the executor closes and waits
} // end demo
```

## 6. Limiting concurrency with a Semaphore
> **In one line:** asyncio.Semaphore(k) lets at most k coroutines into a section at once, the standard way to respect an API rate or connection limit.
>
> **Picture:** a club bouncer letting in five people at a time.

LLM providers limit requests per minute and concurrent connections. Wrap each call in `async with sem:`. The block below launches 10 calls with a limit of 3 and records the highest number running at the same moment.

**Python:**

```python
import asyncio
async def call_llm(i: int, sem: asyncio.Semaphore, state: dict) -> str:
    async with sem:
        state["running"] += 1
        state["peak"] = max(state["peak"], state["running"])
        await asyncio.sleep(0.01)
        state["running"] -= 1
        return f"answer {i}"
async def main():
    sem = asyncio.Semaphore(3)
    state = {"running": 0, "peak": 0}
    answers = await asyncio.gather(*(call_llm(i, sem, state) for i in range(10)))
    print(len(answers), answers[0], answers[-1], "| peak concurrency:", state["peak"])
asyncio.run(main())
```

**Output:**

```text
10 answer 0 answer 9 | peak concurrency: 3
```

**Java equivalent:**

```java
static final Semaphore SEM = new Semaphore(3); // java.util.concurrent.Semaphore
static String callLlm(int i) throws InterruptedException { // a guarded call
    SEM.acquire(); // wait for a slot
    try { return "answer " + i; } finally { SEM.release(); } // always give the slot back
} // end callLlm
```

## 7. Producer and consumer with asyncio.Queue
> **In one line:** an asyncio.Queue passes work between coroutines; a bounded queue applies back-pressure when consumers are slower.
>
> **Picture:** a conveyor belt between the bakers and the packers that stops the bakers when it is full.

`await q.put(x)` waits if the queue is full; `await q.get()` waits if it is empty. `q.task_done()` and `await q.join()` let the producer wait until everything was processed. Java's `BlockingQueue` is the thread-based equivalent.

**Python:**

```python
import asyncio
async def producer(q: asyncio.Queue, docs: list[str]):
    for d in docs:
        await q.put(d)
async def worker(name: str, q: asyncio.Queue, out: list):
    while True:
        doc = await q.get()
        out.append(f"{name}:{doc}")
        await asyncio.sleep(0)
        q.task_done()
async def main():
    q = asyncio.Queue(maxsize=2)
    out = []
    workers = [asyncio.create_task(worker(f"w{i}", q, out)) for i in range(2)]
    await producer(q, ["d1", "d2", "d3", "d4", "d5"])
    await q.join()
    for w in workers:
        w.cancel()
    print(sorted(x.split(":")[1] for x in out), len(out))
asyncio.run(main())
```

**Output:**

```text
['d1', 'd2', 'd3', 'd4', 'd5'] 5
```

**Java equivalent:**

```java
static void demo() throws InterruptedException { // a bounded BlockingQueue
    BlockingQueue<String> q = new ArrayBlockingQueue<>(2); // capacity 2
    q.put("d1"); q.put("d2"); // put blocks when full
    System.out.println(q.take() + " " + q.take()); // take blocks when empty
} // end demo
```

## 8. async for and async with
> **In one line:** async generators yield values that need awaiting, and async context managers await during setup and cleanup.
>
> **Picture:** a drip-feed of results, each one taking a moment to arrive.

Streaming LLM responses arrive token by token; client libraries expose them as async iterators consumed with `async for`. Database sessions and HTTP clients are async context managers used with `async with`.

**Python:**

```python
import asyncio
from contextlib import asynccontextmanager
async def stream_tokens(text: str):
    for word in text.split():
        await asyncio.sleep(0)
        yield word
@asynccontextmanager
async def session(name: str):
    print("open", name)
    try:
        yield name
    finally:
        print("close", name)
async def main():
    async with session("http") as s:
        words = [w async for w in stream_tokens("tokens arrive one by one")]
        print(s, words)
asyncio.run(main())
```

**Output:**

```text
open http
http ['tokens', 'arrive', 'one', 'by', 'one']
close http
```

**Java equivalent:**

```java
static void demo() { // Java streams of results are usually Flux (Reactor) or a blocking Iterator
    Iterator<String> tokens = List.of("tokens", "arrive", "one", "by", "one").iterator(); // a stand-in
    while (tokens.hasNext()) System.out.print(tokens.next() + " "); // consume one by one
} // end demo
```

## 9. Threads and the GIL
> **In one line:** ThreadPoolExecutor is ExecutorService; threads overlap waiting, but CPU-bound Python code does not speed up because of the GIL.
>
> **Picture:** several cashiers sharing one till: fine when customers are slow to pay, useless when the till itself is the bottleneck.

`executor.map` and `submit` work like Java. For blocking I/O (old database drivers, file systems) threads are simple and effective. For CPU-heavy Python loops, use processes or native libraries. The block shows I/O-style waiting overlapping on threads.

**Python:**

```python
from concurrent.futures import ThreadPoolExecutor
import time, threading
def download(n: int) -> str:
    time.sleep(0.05)                       # waiting releases the GIL
    return f"file{n} on a pool thread: {threading.current_thread().name.startswith('ThreadPool')}"
start = time.perf_counter()
with ThreadPoolExecutor(max_workers=4) as ex:
    results = list(ex.map(download, range(4)))
print(results)
print("overlapped (well under 0.2 s):", time.perf_counter() - start < 0.15)
```

**Output:**

```text
['file0 on a pool thread: True', 'file1 on a pool thread: True', 'file2 on a pool thread: True', 'file3 on a pool thread: True']
overlapped (well under 0.2 s): True
```

**Java equivalent:**

```java
static void demo() throws Exception { // the Java version
    try (ExecutorService ex = Executors.newFixedThreadPool(4)) { // four threads
        List<Future<String>> fs = new ArrayList<>(); // results
        for (int n = 0; n < 4; n++) { int k = n; fs.add(ex.submit(() -> { Thread.sleep(50); return "file" + k; })); } // submit
        for (Future<String> f : fs) System.out.print(f.get() + " "); // in submission order
    } // close waits for completion
} // end demo
```

```python
# not run: starts worker processes; shown for CPU-bound work
from concurrent.futures import ProcessPoolExecutor
def cpu_heavy(n: int) -> int:
    return sum(i * i for i in range(n))
if __name__ == "__main__":                 # required: workers re-import this module
    with ProcessPoolExecutor() as ex:      # one process per core by default
        print(list(ex.map(cpu_heavy, [10**6] * 4)))
```

## 10. FastAPI in one picture: Spring Boot concepts mapped
> **In one line:** FastAPI turns decorated, type-hinted functions into HTTP endpoints, validation and OpenAPI docs, the way Spring turns annotated methods into controllers.
>
> **Picture:** the same restaurant, with a shorter menu card.

| Spring Boot | FastAPI | Notes |
|---|---|---|
| @RestController class | app = FastAPI() or APIRouter() | no class needed |
| @GetMapping("/items/{{id}}") | @app.get("/items/{{item_id}}") | path operation decorator |
| @PathVariable Long id | item_id: int parameter | matched by name, converted by type hint |
| @RequestParam int limit | limit: int = 10 | a parameter not in the path is a query parameter |
| @RequestBody ItemDto dto with @Valid | item: Item (a pydantic BaseModel) | validated automatically, 422 on errors |
| ResponseEntity status codes | status_code=201 in the decorator | or return a Response |
| throw ResponseStatusException | raise HTTPException(status_code=404) | turned into a JSON error |
| @Autowired or constructor injection | Depends(get_db) | dependency injection by function |
| @ControllerAdvice | @app.exception_handler(...) | global error mapping |
| Filter or HandlerInterceptor | @app.middleware("http") | runs around every request |
| springdoc-openapi | built in: /docs and /openapi.json | generated from the type hints |
| MockMvc | TestClient(app) | in-process HTTP tests |
| embedded Tomcat | uvicorn (an ASGI server) | started by fastapi dev or fastapi run |
| application.yml | pydantic-settings or environment variables | settings objects |

## 11. A FastAPI service (not run)
> **In one line:** one file shows models, path and query parameters, dependency injection, errors, async endpoints and a test client.
>
> **Picture:** a full menu written on one card.

```python
# not run: requires fastapi and pydantic (third-party); file app/main.py
from typing import Annotated
from fastapi import Depends, FastAPI, HTTPException, status
from pydantic import BaseModel, Field

app = FastAPI(title="doc-assistant")

class AskRequest(BaseModel):                       # like a validated DTO
    question: str = Field(min_length=3, max_length=500)
    top_k: int = Field(default=3, ge=1, le=20)

class Answer(BaseModel):
    answer: str
    sources: list[str]

DOCS = {"leave": "Employees get 24 days of leave.", "wfh": "WFH needs manager approval."}

def get_store() -> dict[str, str]:                 # a dependency, like a Spring bean
    return DOCS

Store = Annotated[dict[str, str], Depends(get_store)]

@app.get("/docs/{doc_id}")                         # path parameter
def read_doc(doc_id: str, store: Store) -> dict:   # plain def: FastAPI runs it in a thread pool
    if doc_id not in store:
        raise HTTPException(status_code=404, detail="doc not found")
    return {"id": doc_id, "text": store[doc_id]}

@app.get("/search")                                # query parameters: /search?q=leave&limit=5
def search(q: str, store: Store, limit: int = 10) -> list[str]:
    return [k for k, v in store.items() if q.lower() in v.lower()][:limit]

@app.post("/ask", status_code=status.HTTP_200_OK, response_model=Answer)
async def ask(req: AskRequest, store: Store) -> Answer:   # async def: awaits I/O
    hits = [k for k, v in store.items() if any(w in v.lower() for w in req.question.lower().split())]
    # a real service would await an LLM call here, for example with httpx.AsyncClient
    return Answer(answer=f"Found {len(hits)} relevant docs", sources=hits[: req.top_k])
```

```python
# not run: requires fastapi (its TestClient needs httpx); file tests/test_main.py
from fastapi.testclient import TestClient
from app.main import app

client = TestClient(app)

def test_read_doc():
    r = client.get("/docs/leave")
    assert r.status_code == 200 and "24 days" in r.json()["text"]

def test_missing_doc_is_404():
    assert client.get("/docs/nope").status_code == 404

def test_validation_error_is_422():
    assert client.post("/ask", json={"question": "hi"}).status_code == 422   # min_length=3
```

```bash
# not run: installs packages and starts a server process
python -m pip install "fastapi[standard]"      # FastAPI plus uvicorn and the fastapi CLI
fastapi dev app/main.py                        # development server with auto-reload on 127.0.0.1:8000
fastapi run app/main.py                        # production mode
curl -s localhost:8000/docs/leave              # call an endpoint (Swagger UI lives at /docs)
```

The Spring version of the same `read_doc` endpoint, for comparison (not run, Spring is not on this box):

```java
// not run: needs Spring Boot // shown for comparison
@RestController // a controller bean
class DocController { // the class FastAPI does not need
    private final Map<String, String> store; // injected dependency
    DocController(Map<String, String> store) { this.store = store; } // constructor injection
    @GetMapping("/docs/{docId}") // path operation
    Map<String, String> readDoc(@PathVariable String docId) { // path variable
        String text = store.get(docId); // lookup
        if (text == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "doc not found"); // 404
        return Map.of("id", docId, "text", text); // JSON body
    } // end readDoc
} // end DocController
```

## 12. How FastAPI works inside: a runnable mini router
> **In one line:** a decorator registers each function under a method and path pattern, and the type hints tell the router how to convert path and query strings; this toy version uses only the standard library.
>
> **Picture:** a model railway that shows how the real signal box routes trains.

This is not FastAPI, just the core idea in 40 lines: `@app.get(path)` stores the function; a request is matched against the patterns **in registration order** (FastAPI also matches in order, so declare `/users/me` before `/users/{{id}}`); `inspect.signature` and the hints convert `"42"` into `42`; errors become 404 or 422 responses.

**Python:**

```python
import inspect, re
class MiniApp:
    def __init__(self):
        self.routes = []
    def get(self, pattern):
        def deco(func):
            regex = "^" + re.sub(r"{(\w+)}", r"(?P<\1>[^/]+)", pattern) + "$"
            self.routes.append(("GET", re.compile(regex), func))
            return func
        return deco
    def handle(self, method, url):
        path, _, query = url.partition("?")
        params = dict(p.split("=", 1) for p in query.split("&") if p)
        for m, regex, func in self.routes:
            match = regex.match(path)
            if m == method and match:
                raw = {**params, **match.groupdict()}
                args = {}
                for name, p in inspect.signature(func).parameters.items():
                    if name in raw:
                        try:
                            args[name] = p.annotation(raw[name])
                        except ValueError:
                            return 422, {"detail": f"{name} must be {p.annotation.__name__}"}
                    elif p.default is inspect.Parameter.empty:
                        return 422, {"detail": f"{name} is required"}
                return 200, func(**args)
        return 404, {"detail": "Not Found"}
app = MiniApp()
@app.get("/users/me")
def me():
    return {"user": "current"}
@app.get("/users/{user_id}")
def user(user_id: int, verbose: str = "no"):
    return {"user_id": user_id, "verbose": verbose}
for url in ["/users/me", "/users/42?verbose=yes", "/users/abc", "/nothing"]:
    print(url, "->", app.handle("GET", url))
```

**Output:**

```text
/users/me -> (200, {'user': 'current'})
/users/42?verbose=yes -> (200, {'user_id': 42, 'verbose': 'yes'})
/users/abc -> (422, {'detail': 'user_id must be int'})
/nothing -> (404, {'detail': 'Not Found'})
```

**Java equivalent:**

```java
// Spring does the same with reflection over annotations: // the Java idea
// it scans @GetMapping methods, compiles path patterns, and converts @PathVariable strings with ConversionService. // matching and conversion
static Object convert(String raw, Class<?> type) { return type == int.class ? Integer.parseInt(raw) : raw; } // the tiny core of conversion
```

## 13. Validation the pydantic way, simulated with a dataclass
> **In one line:** pydantic models validate and convert incoming JSON using type hints; a dataclass with __post_init__ shows the idea without the library.
>
> **Picture:** a customs desk that checks every field on the form and politely lists all the mistakes.

pydantic (not run here) converts `"25"` to `25` for an `int` field and reports every error at once, which FastAPI turns into a 422 response. The runnable version below converts and collects errors by hand, so you can see what the library automates.

**Python:**

```python
from dataclasses import dataclass, fields
class ValidationError(Exception):
    def __init__(self, errors):
        super().__init__(f"{len(errors)} validation errors")
        self.errors = errors
@dataclass
class AskRequest:
    question: str
    top_k: int = 3
    def __post_init__(self):
        errors = []
        for f in fields(self):
            value = getattr(self, f.name)
            try:
                setattr(self, f.name, f.type(value))
            except (TypeError, ValueError):
                errors.append({"loc": f.name, "msg": f"not a valid {f.type.__name__}"})
        if isinstance(self.question, str) and len(self.question) < 3:
            errors.append({"loc": "question", "msg": "at least 3 characters"})
        if isinstance(self.top_k, int) and not 1 <= self.top_k <= 20:
            errors.append({"loc": "top_k", "msg": "between 1 and 20"})
        if errors:
            raise ValidationError(errors)
print(AskRequest(question="What is the leave policy?", top_k="5"))
try:
    AskRequest(question="hi", top_k="lots")
except ValidationError as e:
    print(e, e.errors)
```

**Output:**

```text
AskRequest(question='What is the leave policy?', top_k=5)
2 validation errors [{'loc': 'top_k', 'msg': 'not a valid int'}, {'loc': 'question', 'msg': 'at least 3 characters'}]
```

**Java equivalent:**

```java
// not run: Jakarta Bean Validation needs a library // shown for comparison
record AskRequest(@NotBlank @Size(min = 3) String question, @Min(1) @Max(20) int topK) {} // annotations instead of hints
```

```python
# not run: requires pydantic (third-party)
from pydantic import BaseModel, Field, ValidationError

class AskRequest(BaseModel):
    question: str = Field(min_length=3)
    top_k: int = Field(default=3, ge=1, le=20)

print(AskRequest(question="What is the leave policy?", top_k="5"))   # "5" becomes 5
try:
    AskRequest(question="hi", top_k="lots")
except ValidationError as e:
    print(e.error_count(), [err["loc"] for err in e.errors()])         # both problems reported
```

## 14. Calling many LLM requests concurrently (simulated)
> **In one line:** an async client plus a semaphore and a timeout per call is the standard pattern for fan-out to model APIs; here a fake client with fixed delays stands in for the network.
>
> **Picture:** sending ten letters by courier at once, with at most three couriers on the road and a deadline for each.

The real version uses `httpx.AsyncClient` (not run below). The simulation keeps the structure identical: one shared client, a semaphore, `asyncio.timeout` per call, and results gathered in input order with failures marked instead of crashing the batch.

**Python:**

```python
import asyncio
class FakeLLM:
    async def complete(self, prompt: str) -> str:
        await asyncio.sleep(0.2 if "slow" in prompt else 0.01)
        return prompt.upper()
async def ask(client, prompt, sem):
    async with sem:
        try:
            async with asyncio.timeout(0.1):
                return await client.complete(prompt)
        except TimeoutError:
            return "TIMEOUT"
async def main():
    client, sem = FakeLLM(), asyncio.Semaphore(3)
    prompts = ["a", "b", "slow c", "d"]
    print(await asyncio.gather(*(ask(client, p, sem) for p in prompts)))
asyncio.run(main())
```

**Output:**

```text
['A', 'B', 'TIMEOUT', 'D']
```

**Java equivalent:**

```java
static void demo() { // Java 11+ HttpClient has sendAsync returning CompletableFuture
    List<CompletableFuture<String>> calls = Stream.of("a", "b", "d") // prompts
        .map(p -> CompletableFuture.supplyAsync(() -> p.toUpperCase()).completeOnTimeout("TIMEOUT", 100, TimeUnit.MILLISECONDS)) // per-call deadline
        .toList(); // start all
    System.out.println(calls.stream().map(CompletableFuture::join).toList()); // [A, B, D]
} // end demo
```

```python
# not run: requires httpx (third-party) and a real API key and endpoint
import asyncio, os, httpx

async def complete(client: httpx.AsyncClient, prompt: str) -> str:
    r = await client.post("/v1/chat/completions", json={"model": "[model-name]", "messages": [{"role": "user", "content": prompt}]})
    r.raise_for_status()
    return r.json()["choices"][0]["message"]["content"]

async def main():
    headers = {"Authorization": f"Bearer {os.environ['API_KEY']}"}
    async with httpx.AsyncClient(base_url="https://[provider-host]", headers=headers, timeout=30) as client:
        print(await asyncio.gather(*(complete(client, p) for p in ["q1", "q2"])))

asyncio.run(main())
```

## 15. Inside asyncio: an event loop is a ready queue plus a timer heap
> **In one line:** the loop repeatedly runs every ready callback, then sleeps until the earliest timer is due and moves it to the ready queue; a coroutine that awaits sleep simply registers a timer and gives control back.
>
> **Picture:** a single chef with a to-do list and a row of kitchen timers: cook whatever is ready, otherwise wait for the next timer to ring.

The mini loop below uses generators as tasks and a virtual clock, so it runs instantly and repeatably. `yield delay` means "wake me after `delay` seconds". Real asyncio uses the same two structures (`loop._ready` is a deque and `loop._scheduled` is a heap) plus the operating system's I/O selector.

| Loop operation | Cost |
|---|---|
| schedule a ready callback | O(1) (append to a deque) |
| schedule a timer | O(log n) (push on a heap) |
| pick the next timer | O(log n) (pop from the heap) |
| a task waiting for I/O | costs nothing until the selector reports it ready |

**Python:**

```python
import heapq, itertools
from collections import deque
class MiniLoop:
    def __init__(self):
        self.now, self.ready, self.timers, self.seq = 0.0, deque(), [], itertools.count()
    def spawn(self, gen):
        self.ready.append(gen)
    def run(self):
        while self.ready or self.timers:
            if not self.ready:
                self.now, _, gen = heapq.heappop(self.timers)
                self.ready.append(gen)
            gen = self.ready.popleft()
            try:
                delay = next(gen)
                heapq.heappush(self.timers, (self.now + delay, next(self.seq), gen))
            except StopIteration:
                pass
loop = MiniLoop()
def task(name, delays):
    for d in delays:
        print(f"t={loop.now:.1f} {name} waits {d}")
        yield d
    print(f"t={loop.now:.1f} {name} done")
loop.spawn(task("fetch-a", [1.0, 0.5]))
loop.spawn(task("fetch-b", [0.3, 0.3, 0.3]))
loop.run()
print("total virtual time:", loop.now)
```

**Output:**

```text
t=0.0 fetch-a waits 1.0
t=0.0 fetch-b waits 0.3
t=0.3 fetch-b waits 0.3
t=0.6 fetch-b waits 0.3
t=0.9 fetch-b done
t=1.0 fetch-a waits 0.5
t=1.5 fetch-a done
total virtual time: 1.5
```

**Java equivalent:**

```java
ScheduledExecutorService ex = Executors.newSingleThreadScheduledExecutor(); // one thread plus a delay queue: the same two structures
ScheduledFuture<String> f = ex.schedule(() -> "fired", 10, TimeUnit.MILLISECONDS); // a timer
System.out.println(f.get()); // fired
ex.shutdown(); // stop the loop thread
```

## 16. Inside asyncio: a coroutine is driven by send()
> **In one line:** calling an async def function returns a coroutine object; the event loop drives it by calling send(None) until it raises StopIteration, whose value is the return value; await passes control down to whatever object yields.
>
> **Picture:** a puppet that only moves when someone pulls the string, and hands back a note when the show ends.

You never do this in application code, but doing it once by hand removes the magic: below, a coroutine is driven without any event loop, using a tiny awaitable whose `__await__` yields a request to the driver.

**Python:**

```python
class Pause:
    def __init__(self, label): self.label = label
    def __await__(self):
        reply = yield f"paused at {self.label}"
        return reply
async def job():
    a = await Pause("first")
    b = await Pause("second")
    return a + b
coro = job()
print(type(coro).__name__)
print(coro.send(None))
print(coro.send(10))
try:
    coro.send(32)
except StopIteration as stop:
    print("returned", stop.value)
```

**Output:**

```text
coroutine
paused at first
paused at second
returned 42
```

**Java equivalent:**

```java
CompletableFuture<Integer> a = new CompletableFuture<>(), b = new CompletableFuture<>(); // two pending values
CompletableFuture<Integer> job = a.thenCombine(b, Integer::sum); // the continuation runs when both arrive
a.complete(10); b.complete(32); // the "driver" supplies the values
System.out.println(job.join()); // 42
```

## 17. Dry runs: interleaving, timers and a semaphore
> **In one line:** three traces of who runs when on a single thread.
>
> **Picture:** a referee's notebook for a match where only one player can touch the ball at a time.

**Dry run 1: two coroutines that yield with sleep(0)**

`await asyncio.sleep(0)` gives the loop a chance to run the other task; without an await, a coroutine runs to completion without interruption.

| task | event |
|---|---|
| A | step 0 |
| B | step 0 |
| A | step 1 |
| B | step 1 |
| A | step 2 |
| B | finished |
| A | finished |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import asyncio
log = []
async def worker(name, steps):
    for i in range(steps):
        log.append(f"{name} ; step {i}")
        await asyncio.sleep(0)
    log.append(f"{name} ; finished")
async def main():
    await asyncio.gather(worker("A", 3), worker("B", 2))
asyncio.run(main())
print("\n".join(log))
```

**Output:**

```text
A ; step 0
B ; step 0
A ; step 1
B ; step 1
A ; step 2
B ; finished
A ; finished
```

**Dry run 2: the timer heap of the mini loop**

With delays 1.0 then 0.5 for task a and 0.3 three times for task b, the heap always releases the earliest wake-up time.

| time | event | heap after the event |
|---|---|---|
| 0.3 | b wakes | [(0.6, 'b'), (1.0, 'a')] |
| 0.6 | b wakes | [(0.9, 'b'), (1.0, 'a')] |
| 0.9 | b wakes | [(1.0, 'a')] |
| 1.0 | a wakes | [(1.5, 'a')] |
| 1.5 | a wakes | [] |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import heapq
timers, now, events = [], 0.0, []
plans = {"a": [1.0, 0.5], "b": [0.3, 0.3, 0.3]}
for name in plans:
    heapq.heappush(timers, (now + plans[name].pop(0), name))
while timers:
    now, name = heapq.heappop(timers)
    nxt = plans[name].pop(0) if plans[name] else None
    if nxt is not None:
        heapq.heappush(timers, (round(now + nxt, 1), name))
    print(f"{now:.1f} ; {name} wakes ; {sorted(timers)}")
```

**Output:**

```text
0.3 ; b wakes ; [(0.6, 'b'), (1.0, 'a')]
0.6 ; b wakes ; [(0.9, 'b'), (1.0, 'a')]
0.9 ; b wakes ; [(1.0, 'a')]
1.0 ; a wakes ; [(1.5, 'a')]
1.5 ; a wakes ; []
```

**Dry run 3: Semaphore(2) admits two jobs at a time**

Four jobs start together; each holds the semaphore across two loop turns. The third job enters only when one of the first two leaves.

| job | event | jobs inside |
|---|---|---|
| job 1 | enters | 1 inside |
| job 2 | enters | 2 inside |
| job 1 | leaves | - |
| job 2 | leaves | - |
| job 3 | enters | 2 inside |
| job 4 | enters | 2 inside |
| job 3 | leaves | - |
| job 4 | leaves | - |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
import asyncio
log = []
async def job(n, sem):
    async with sem:
        log.append(f"job {n} ; enters ; {2 - sem._value} inside")
        await asyncio.sleep(0)
        await asyncio.sleep(0)
        log.append(f"job {n} ; leaves ; -")
async def main():
    sem = asyncio.Semaphore(2)
    await asyncio.gather(*(job(n, sem) for n in range(1, 5)))
asyncio.run(main())
print("\n".join(log))
```

**Output:**

```text
job 1 ; enters ; 1 inside
job 2 ; enters ; 2 inside
job 1 ; leaves ; -
job 2 ; leaves ; -
job 3 ; enters ; 2 inside
job 4 ; enters ; 2 inside
job 3 ; leaves ; -
job 4 ; leaves ; -
```

```java
Semaphore sem = new Semaphore(2); // at most two holders
System.out.println(sem.tryAcquire() + " " + sem.tryAcquire() + " " + sem.tryAcquire()); // true true false
```

## 18. More corners of async code
> **In one line:** eight details behind most asyncio bugs.
>
> **Picture:** warning stickers on a pressure cooker.

**Calling a coroutine function does not run it**

You get a coroutine object; forgetting `await` means the work never happens (and Python warns "never awaited").

```python
import asyncio
async def save(): return "saved"
c = save()
print(type(c).__name__)
c.close()
print(asyncio.run(save()))
```

**Output:**

```text
coroutine
saved
```

**gather returns results in argument order, not finishing order**

And `return_exceptions=True` turns failures into values.

```python
import asyncio
async def after(delay, value):
    await asyncio.sleep(delay)
    if value == "bad": raise ValueError("bad input")
    return value
async def main():
    print(await asyncio.gather(after(0.02, "slow"), after(0.0, "fast")))
    print(await asyncio.gather(after(0, "ok"), after(0, "bad"), return_exceptions=True))
asyncio.run(main())
```

**Output:**

```text
['slow', 'fast']
['ok', ValueError('bad input')]
```

**asyncio.timeout cancels a slow operation**

The cancelled task sees CancelledError; the caller sees TimeoutError.

```python
import asyncio
async def main():
    try:
        async with asyncio.timeout(0.01):
            await asyncio.sleep(1)
    except TimeoutError:
        print("timed out")
asyncio.run(main())
```

**Output:**

```text
timed out
```

**TaskGroup cancels the siblings when one task fails**

Errors arrive as an ExceptionGroup, handled with `except*`.

```python
import asyncio
async def ok(log):
    try:
        await asyncio.sleep(1)
    except asyncio.CancelledError:
        log.append("sibling cancelled"); raise
async def bad():
    raise ValueError("boom")
async def main():
    log = []
    try:
        async with asyncio.TaskGroup() as tg:
            tg.create_task(ok(log)); tg.create_task(bad())
    except* ValueError as eg:
        print([str(e) for e in eg.exceptions], log)
asyncio.run(main())
```

**Output:**

```text
['boom'] ['sibling cancelled']
```

**A blocking call freezes every task**

`time.sleep` blocks the whole loop; `asyncio.sleep` or `asyncio.to_thread` does not.

```python
import asyncio, time
async def ticker(log):
    for _ in range(3):
        log.append("tick"); await asyncio.sleep(0)
async def blocker(log):
    time.sleep(0.01); log.append("blocking call done")
async def main():
    log = []
    await asyncio.gather(blocker(log), ticker(log))
    print(log)
asyncio.run(main())
```

**Output:**

```text
['blocking call done', 'tick', 'tick', 'tick']
```

**Tasks need a reference, or they can be garbage collected**

Keep tasks in a set (or use a TaskGroup); `create_task` alone is fire-and-forget.

```python
import asyncio
async def main():
    tasks = set()
    for i in range(3):
        t = asyncio.create_task(asyncio.sleep(0, result=i))
        tasks.add(t); t.add_done_callback(tasks.discard)
    print(sorted(await asyncio.gather(*tasks)), len(tasks))
asyncio.run(main())
```

**Output:**

```text
[0, 1, 2] 0
```

**An async generator works with async for**

Each item can await, as with streaming LLM tokens.

```python
import asyncio
async def tokens():
    for t in ["Hel", "lo", "!"]:
        await asyncio.sleep(0)
        yield t
async def main():
    print("".join([t async for t in tokens()]))
asyncio.run(main())
```

**Output:**

```text
Hello!
```

**The GIL switches threads every few milliseconds**

`sys.getswitchinterval()` shows the interval; CPU-bound threads do not run in parallel (unless you use the free-threaded build).

```python
import sys
print(sys.getswitchinterval())
```

**Output:**

```text
0.005
```

**Java equivalent of results in argument order:**

```java
List<CompletableFuture<String>> fs = List.of(CompletableFuture.supplyAsync(() -> "slow"), CompletableFuture.completedFuture("fast")); // two futures
System.out.println(fs.stream().map(CompletableFuture::join).toList()); // [slow, fast]: joined in list order
```

## 19. Java habits that bite with async and FastAPI
> **In one line:** the reflexes that cause frozen servers and confusing bugs.
>
> **Picture:** treating a one-lane bridge like a motorway.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| blocking calls are fine on virtual threads | a blocking call inside async def freezes the loop | async libraries or asyncio.to_thread |
| calling a method runs it | calling an async function only creates a coroutine | await it, or create a task |
| threads use all cores | the GIL serialises Python bytecode | processes or native libraries for CPU work |
| future.get() anywhere | await only inside async def | asyncio.run at the top level |
| allOf then join | gather loses siblings on failure handling | TaskGroup for new code |
| @Autowired fields | no container | Depends with small provider functions |
| @Valid plus annotations | validation from type hints | pydantic models with Field constraints |
| controller method order does not matter | FastAPI matches routes in order | declare fixed paths before parameter paths |
| one big thread pool for everything | plain def endpoints use a thread pool, async def ones the loop | pick def or async def per endpoint deliberately |
| synchronized blocks | asyncio code needs asyncio.Lock, threads need threading.Lock | the lock that matches the model |
| unbounded parallel calls | LLM APIs return 429 errors | Semaphore plus retries with backoff |
| springdoc setup | docs come free | open /docs on the running app |

## 20. Scenarios: what would you do?
> **In one line:** twenty async and API situations.
>
> **Picture:** a dispatcher's board with twelve calls coming in.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | Embed 1,000 documents with an API that allows 5 concurrent calls | asyncio with Semaphore(5) and gather in batches | executor of size 5 or a Semaphore |
| 2 | An async endpoint calls a synchronous database driver | make the endpoint plain def, or use to_thread, or an async driver | blocking JDBC on virtual threads |
| 3 | One of five parallel calls fails and the rest are useless | TaskGroup cancels the siblings | StructuredTaskScope (preview) or manual cancel |
| 4 | A call sometimes hangs | asyncio.timeout around it | orTimeout on the future |
| 5 | CPU-heavy feature extraction in Python | ProcessPoolExecutor or numpy | a parallel stream |
| 6 | Stream LLM tokens to the browser | async generator and a streaming response | SseEmitter or Flux |
| 7 | /users/me returns 422 "id must be int" | declare /users/me before /users/{id} | Spring prefers the more specific pattern automatically |
| 8 | Share a DB session per request | a Depends function that yields the session | request-scoped bean or @Transactional |
| 9 | Return 201 on create | status_code=201 in the decorator | ResponseEntity.status(201) |
| 10 | Reject a question shorter than 3 characters | pydantic Field(min_length=3), automatic 422 | @Size(min = 3) with @Valid |
| 11 | Integration-test endpoints without a server | TestClient(app) | MockMvc |
| 12 | Background work after responding | BackgroundTasks or a queue worker | @Async or a message queue |
| 13 | An endpoint "saves" but nothing is written | the coroutine was called without await | a CompletableFuture never joined |
| 14 | All requests stall while one runs a report | move the blocking call to asyncio.to_thread or a process pool | blocking an event-loop thread in WebFlux |
| 15 | Results come back in a different order than expected | gather keeps argument order; as_completed gives finishing order | allOf versus anyOf |
| 16 | One failing call should stop the others | TaskGroup | structured concurrency (StructuredTaskScope) |
| 17 | A background task silently disappears | keep a reference or use a TaskGroup | an executor without a stored Future |
| 18 | Calls to an LLM API hit rate limits | asyncio.Semaphore around each call | a Semaphore or a Bulkhead |
| 19 | A request must give up after 2 seconds | async with asyncio.timeout(2) | orTimeout on a CompletableFuture |
| 20 | Need to stream tokens to the client | an async generator with async for | a Flux in WebFlux |

## 21. Interview questions on today
> **In one line:** async and FastAPI questions for AI backend roles.
>
> **Picture:** a mock design chat with the platform lead.

**Q1. What is the GIL and when does it matter?**

<details><summary>Answer</summary>

A lock in CPython that lets one thread run Python bytecode at a time; it limits CPU-bound threaded code, not I/O-bound code, because waiting releases it.

</details>

**Q2. asyncio versus threads?**

<details><summary>Answer</summary>

asyncio runs many coroutines on one thread with explicit await points, cheap and predictable for I/O; threads suit blocking libraries; neither speeds up CPU-bound Python.

</details>

**Q3. What happens if you call a blocking function inside async def?**

<details><summary>Answer</summary>

The event loop stops until it returns, so every other request and task waits; use an async library or asyncio.to_thread.

</details>

**Q4. gather versus TaskGroup?**

<details><summary>Answer</summary>

Both run tasks concurrently; TaskGroup (3.11+) cancels remaining tasks when one fails and raises an ExceptionGroup, giving structured concurrency.

</details>

**Q5. def or async def for a FastAPI endpoint?**

<details><summary>Answer</summary>

async def when you await async libraries; plain def when you call blocking libraries, which FastAPI then runs in a thread pool.

</details>

**Q6. How does FastAPI validate a request body?**

<details><summary>Answer</summary>

The parameter is a pydantic model; FastAPI parses the JSON into it, converting and validating by type hints and Field constraints, and returns 422 with all errors on failure.

</details>

**Q7. What is Depends?**

<details><summary>Answer</summary>

FastAPI dependency injection: a function whose result is passed into the endpoint; dependencies can depend on others and can yield for setup and teardown.

</details>

**Q8. How do you limit calls to a rate-limited API?**

<details><summary>Answer</summary>

A Semaphore for concurrency, a token bucket or sliding window for rate, timeouts per call, and retries with exponential backoff on 429 or 5xx.

</details>

## 22. What to practise next
> **In one line:** solve the Day 9 set, then numpy and pandas for AI work.
>
> **Picture:** rehearse the kitchen rush before opening night.

Practice set: [Day 9 practice problems](day-09-practice-problems.md). Previous: [Day 8](day-08-typing-and-testing.md). Next: [Day 10: numpy and pandas concepts](day-10-numpy-pandas-for-ai.md). Track index: [INDEX](INDEX.md).
