# Frontend for Backend Developers: Weak Spots

**Goal:** the fourteen places where Java instincts give the wrong frontend answer, each with a runnable demo of the trap, the fix, and the Java behaviour next to it. Read this the night before an interview.

**Verified:** every JavaScript and TypeScript block was run with node v24.22.1 (TypeScript through type stripping) and the real output is shown; every Java block was compiled with JDK 21.

## How to use this page
> **In one line:** predict the output of each demo before reading it, then say the fix out loud.
>
> **Picture:** a list of potholes on your daily road, with where each one is.

- Each section: the trap in one line, a demo, the fix, and the Java behaviour.
- If you predicted wrong, go back to the day note linked at the start of the section.
- Come back after each quiz and tick the ones you got right.

## 1. == converts types; === does not
> **In one line:** loose equality coerces operands, so "0" == 0 and null == undefined are true; always use ===.
>
> **Picture:** two clerks: one accepts any ID that looks similar, one checks the exact card.

[Day 4](../day-04-javascript-core.md). Java `==` on objects compares references and on primitives compares values without converting strings. JavaScript `==` silently converts, which makes comparisons surprising.

**JavaScript:**

```js
console.log("0" == 0, "" == 0, null == undefined, [1] == 1);
console.log("0" === 0, null === undefined, Object.is(NaN, NaN), NaN === NaN);
```

**Output:**

```text
true true true true
false false true false
```

**Java equivalent:**

```java
String a = new String("x"), b = new String("x"); // two objects with equal content
System.out.println((a == b) + " " + a.equals(b)); // false true
```

## 2. Numbers are doubles, and big ids lose digits
> **In one line:** every JavaScript number is a 64-bit double, so integers above 2^53 are rounded; send long ids as strings.
>
> **Picture:** a ruler with millimetre marks only up to a point, then only centimetres.

[Day 4](../day-04-javascript-core.md). A Java `long` id such as an order number survives inside the JVM but not inside `JSON.parse` in the browser.

**JavaScript:**

```js
console.log(Number.MAX_SAFE_INTEGER, 2 ** 53 + 1);
console.log(JSON.parse('{"id": 9007199254740993}').id, JSON.parse('{"id": "9007199254740993"}').id);
console.log(0.1 + 0.2, (10 + 20) / 100);
```

**Output:**

```text
9007199254740991 9007199254740992
9007199254740992 9007199254740993
0.30000000000000004 0.3
```

**Java equivalent:**

```java
long id = 9007199254740993L; // fine as a long
System.out.println(id + " " + (double) id); // 9007199254740993 9.007199254740992E15
```

## 3. var leaks out of blocks and loops
> **In one line:** var is function-scoped, so closures in a loop all see the final value; let creates a new binding per iteration.
>
> **Picture:** one shared whiteboard versus a fresh notepad for each meeting.

[Day 4](../day-04-javascript-core.md). Java lambdas can only capture effectively final variables, so this bug cannot happen there.

**JavaScript:**

```js
const a = [], b = [];
for (var i = 0; i < 3; i++) a.push(() => i);
for (let j = 0; j < 3; j++) b.push(() => j);
console.log(a.map((f) => f()), b.map((f) => f()));
```

**Output:**

```text
[ 3, 3, 3 ] [ 0, 1, 2 ]
```

**Java equivalent:**

```java
List<Supplier<Integer>> fs = new ArrayList<>(); // captured values
for (int i = 0; i < 3; i++) { int copy = i; fs.add(() -> copy); } // Java forces a final copy
System.out.println(fs.stream().map(Supplier::get).toList()); // [0, 1, 2]
```

## 4. this depends on how a function is called
> **In one line:** a method passed as a callback loses its object; use an arrow function or bind.
>
> **Picture:** a phone that forgets whose it is once you hand it to someone else.

[Day 4](../day-04-javascript-core.md). In Java, `this` is fixed to the instance that owns the method; a method reference such as `counter::inc` keeps it bound.

**JavaScript:**

```js
"use strict";
const counter = { n: 0, inc() { return this === undefined ? "this is undefined" : ++this.n; } };
const loose = counter.inc;
console.log(counter.inc(), loose(), [1].map(() => counter.inc())[0], counter.inc.bind(counter)());
```

**Output:**

```text
1 this is undefined 2 3
```

**Java equivalent:**

```java
AtomicInteger n = new AtomicInteger(); // the object
Supplier<Integer> inc = n::incrementAndGet; // a bound method reference keeps its receiver
System.out.println(inc.get() + " " + inc.get()); // 1 2
```

## 5. Promise callbacks run after synchronous code
> **In one line:** then callbacks are microtasks: they run after the current code finishes and before timers.
>
> **Picture:** a waiter who finishes taking the whole table's order before bringing anything.

[Day 5](../day-05-async-javascript.md). A `CompletableFuture` callback may run immediately on the same thread if the future is already complete; a promise callback never does.

**JavaScript:**

```js
console.log("1 sync");
setTimeout(() => console.log("4 timer"), 0);
Promise.resolve().then(() => console.log("3 microtask"));
console.log("2 sync");
```

**Output:**

```text
1 sync
2 sync
3 microtask
4 timer
```

**Java equivalent:**

```java
CompletableFuture<String> done = CompletableFuture.completedFuture("x"); // already complete
done.thenAccept(v -> System.out.println("runs now, on this thread")); // no queue in between
System.out.println("after"); // printed second
```

## 6. fetch does not throw on HTTP errors
> **In one line:** fetch resolves for 404 and 500; check response.ok or the status yourself.
>
> **Picture:** a courier who delivers the "sorry, not found" letter as faithfully as the parcel.

[Day 5](../day-05-async-javascript.md). Spring's `RestClient` throws `HttpClientErrorException` for 4xx by default; `fetch` treats any HTTP answer as success.

**JavaScript:**

```js
const http = require("node:http");
const server = http.createServer((req, res) => res.writeHead(404).end("missing"));
server.listen(0, "127.0.0.1", async () => {
  const res = await fetch("http://127.0.0.1:" + server.address().port + "/x");
  console.log("resolved:", res.status, res.ok, await res.text());
  server.close();
});
```

**Output:**

```text
resolved: 404 false missing
```

**Java equivalent:**

```java
int status = 404; // what the server answered
System.out.println(status >= 400 ? "RestClient would throw here" : "ok"); // RestClient would throw here
```

## 7. TypeScript types vanish at run time
> **In one line:** a type annotation on parsed JSON is a promise you made, not a check; validate data at the boundary.
>
> **Picture:** a label on a box that nobody checks against the contents.

[Day 6](../day-06-typescript.md). Jackson fails (or leaves nulls) when JSON does not match a Java class; TypeScript trusts whatever arrives.

**TypeScript:**

```ts
type User = { id: string; age: number };
const u: User = JSON.parse('{"id": 7, "age": "forty"}');
console.log(typeof u.id, typeof u.age, u.age + 1);
const isUser = (x: any): x is User => typeof x?.id === "string" && typeof x?.age === "number";
console.log("valid?", isUser(u));
```

**Output:**

```text
number string forty1
valid? false
```

**Java equivalent:**

```java
record User(String id, int age) {} // Jackson would reject "forty" for an int
System.out.println(new User("7", 40)); // User[id=7, age=40]
```

## 8. Mutating state does not re-render
> **In one line:** React compares state by reference; push onto the same array and nothing changes on screen; create a new array.
>
> **Picture:** repainting a house while the inspector only checks the address.

[Day 7](../day-07-react-fundamentals.md). In Java, mutating a list a view observes is normal; in React the new state must be a new object.

**JavaScript:**

```js
let rendered = 0, state = ["a"];
const setState = (next) => { if (!Object.is(next, state)) { state = next; rendered++; } };
state.push("b"); setState(state);
console.log("after push:", rendered, "renders");
setState([...state, "c"]);
console.log("after copy:", rendered, "render", state);
```

**Output:**

```text
after push: 0 renders
after copy: 1 render [ 'a', 'b', 'c' ]
```

**Java equivalent:**

```java
List<String> items = new ArrayList<>(List.of("a")); // a mutable list
List<String> next = new ArrayList<>(items); next.add("b"); // React style: a new list
System.out.println((items == next) + " " + next); // false [a, b]
```

## 9. Stale closures in hooks
> **In one line:** a callback created in an old render keeps reading old state; use the functional updater.
>
> **Picture:** a photo of the scoreboard taken at half time.

[Day 8](../day-08-react-hooks.md). A Java lambda capturing a field reads its current value; a JavaScript closure captured a value of one render.

**JavaScript:**

```js
let count = 0;
const setCount = (v) => { count = typeof v === "function" ? v(count) : v; };
function render() { const seen = count; return { stale: () => setCount(seen + 1), fresh: () => setCount((c) => c + 1) }; }
const r = render();
r.stale(); r.stale(); console.log("stale updater twice:", count);
count = 0; const r2 = render();
r2.fresh(); r2.fresh(); console.log("functional updater twice:", count);
```

**Output:**

```text
stale updater twice: 1
functional updater twice: 2
```

**Java equivalent:**

```java
AtomicInteger count = new AtomicInteger(); // a shared field
Runnable inc = count::incrementAndGet; // always reads the current value
inc.run(); inc.run(); System.out.println(count.get()); // 2
```

## 10. Effects run after render, and cleanups run first
> **In one line:** an effect runs after the screen updates; before it re-runs (or on unmount) its previous cleanup runs.
>
> **Picture:** a stage crew that clears the old set before building the next one.

[Day 8](../day-08-react-hooks.md). Closest Java analogy: try-with-resources, where close() always runs before the next resource is opened.

**JavaScript:**

```js
const log = [];
let cleanup = null;
function commit(dep) {
  log.push("render " + dep);
  if (cleanup) cleanup();
  log.push("effect " + dep);
  cleanup = () => log.push("cleanup " + dep);
}
commit("a"); commit("b"); cleanup();
console.log(log.join(" -> "));
```

**Output:**

```text
render a -> effect a -> render b -> cleanup a -> effect b -> cleanup b
```

**Java equivalent:**

```java
try (AutoCloseable a = () -> System.out.println("cleanup a")) { System.out.println("effect a"); } // closed before the next one
System.out.println("effect b"); // effect a, cleanup a, effect b
```

## 11. CORS is enforced by the browser, not by Spring
> **In one line:** the server only sends headers; the browser decides whether the page may read the response.
>
> **Picture:** a bouncer at the club door, not at the bar.

[Day 10](../day-10-calling-spring-boot.md). Postman and curl get the response because they are not browsers; a CORS error in the console often hides a 401 or 500 on the preflight.

**JavaScript:**

```js
const browserMayRead = (acao, origin, withCredentials) => (acao === "*" ? !withCredentials : acao === origin);
console.log(browserMayRead("http://localhost:5173", "http://localhost:5173", true));
console.log(browserMayRead("*", "http://localhost:5173", true));
console.log(browserMayRead(null, "http://localhost:5173", false));
```

**Output:**

```text
true
false
false
```

**Java equivalent:**

```java
String acao = "*"; boolean credentials = true; // headers the server sent
System.out.println(acao.equals("*") && credentials ? "blocked by the browser" : "readable"); // blocked by the browser
```

## 12. Tokens in localStorage are readable by any script
> **In one line:** injected script can read localStorage; HttpOnly cookies cannot be read by script but need CSRF protection.
>
> **Picture:** a key under the doormat versus a key held by the concierge.

[Day 10](../day-10-calling-spring-boot.md). On the server, a session id never leaves the cookie jar of the client; in the browser, where you store a token decides who can steal it.

**JavaScript:**

```js
const storage = new Map([["accessToken", "eyJ...placeholder"]]);
const document = { cookie: "theme=dark" };
const injected = () => ({ stolen: storage.get("accessToken"), cookies: document.cookie });
console.log(injected());
console.log("an HttpOnly session cookie is never in document.cookie:", !document.cookie.includes("SESSION"));
```

**Output:**

```text
{ stolen: 'eyJ...placeholder', cookies: 'theme=dark' }
an HttpOnly session cookie is never in document.cookie: true
```

**Java equivalent:**

```java
Map<String, String> httpOnlyCookies = Map.of("SESSION", "placeholder"); // kept by the browser, hidden from scripts
System.out.println(httpOnlyCookies.containsKey("SESSION")); // true
```

## 13. Version ranges move; the lockfile does not
> **In one line:** ^ and ~ ranges resolve to the newest match at install time; commit package-lock.json and use npm ci.
>
> **Picture:** a recipe that says "any flour" versus a sealed kit.

[Day 11](../day-11-testing-and-build-tools.md). Maven versions are exact unless you use ranges, so the pom is effectively the lockfile.

**JavaScript:**

```js
const caret = (base, v) => { const [a, b] = [base, v].map((s) => s.split(".").map(Number)); return a[0] > 0 ? b[0] === a[0] && (b[1] > a[1] || (b[1] === a[1] && b[2] >= a[2])) : b[0] === 0 && b[1] === a[1] && b[2] >= a[2]; };
console.log(caret("1.2.3", "1.9.0"), caret("1.2.3", "2.0.0"), caret("0.2.3", "0.3.0"), caret("0.2.3", "0.2.9"));
console.log(["1.10.0", "1.9.0"].sort(), ["1.10.0", "1.9.0"].sort((x, y) => x.localeCompare(y, undefined, { numeric: true })));
```

**Output:**

```text
true false false true
[ '1.10.0', '1.9.0' ] [ '1.9.0', '1.10.0' ]
```

**Java equivalent:**

```java
String pinned = "1.9.0"; // a pom pins one version
System.out.println("every build uses " + pinned); // every build uses 1.9.0
```

## 14. Dates: UTC instants versus local display
> **In one line:** parse and store instants in UTC; a date-only string becomes UTC midnight, which is the previous day in the Americas.
>
> **Picture:** one meeting time written on clocks in two cities.

[Day 10](../day-10-calling-spring-boot.md). Java separates `Instant`, `LocalDate` and `ZonedDateTime`; JavaScript `Date` is always an instant, displayed in the runtime's zone.

**JavaScript:**

```js
const d = new Date("2030-01-15");
console.log(d.toISOString());
console.log(d.toLocaleDateString("en-US", { timeZone: "America/New_York" }), d.toLocaleDateString("en-GB", { timeZone: "Asia/Kolkata" }));
const [y, m, day] = "2030-01-15".split("-").map(Number);
console.log("LocalDate parts:", y, m, day);
```

**Output:**

```text
2030-01-15T00:00:00.000Z
1/14/2030 15/01/2030
LocalDate parts: 2030 1 15
```

**Java equivalent:**

```java
LocalDate local = LocalDate.parse("2030-01-15"); // no zone at all
System.out.println(local + " " + local.atStartOfDay(ZoneOffset.UTC).toInstant()); // 2030-01-15 2030-01-15T00:00:00Z
```

## After this page
> **In one line:** turn each miss into one practice problem.
>
> **Picture:** a mechanic fixing the squeak you just heard.

Each spot names its day; solve one problem from that day's practice set, then retake the matching quiz section ([quiz 1](quiz-01.md) for Days 1 to 6, [quiz 2](quiz-02.md) for Days 7 to 12).
