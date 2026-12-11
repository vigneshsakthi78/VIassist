# Frontend Day 1: How the Browser Works (HTML, CSS, DOM, Rendering, the Request Lifecycle)

**Goal:** know what happens between typing a URL and seeing pixels, in the same depth you know what happens between an HTTP request hitting Tomcat and a Spring controller returning JSON. Every step is compared with its Java equivalent, and every mechanism is shown with a small JavaScript program that runs on Node.js (no browser is needed).

**Facts used today (from official docs, read without saving):**
- **MDN Web Docs, "How browsers work" and "Critical rendering path":** the browser parses HTML into the DOM and CSS into the CSSOM, combines them into a render tree, then runs layout (sizes and positions), paint (pixels into layers) and compositing (layers onto the screen); `display: none` elements are left out of the render tree.
- **MDN, `<script>`:** a classic script without `async` or `defer` blocks HTML parsing while it downloads and runs; `defer` scripts run after parsing in document order; `async` scripts run as soon as they arrive, in any order; module scripts are deferred by default.
- **MDN, HTTP caching and cookies:** `Cache-Control: max-age` sets freshness, an `ETag` lets the browser revalidate with `If-None-Match` and get `304 Not Modified`; cookies are sent back on matching requests, with `Path`, `Expires`/`Max-Age`, `Secure`, `HttpOnly` and `SameSite` attributes.
- **Node.js documentation:** Node provides the same `URL`, `URLSearchParams`, `Request`, `Response`, `Headers`, `EventTarget` and `fetch` globals as browsers, so these can be demonstrated without a browser. The box runs node v24.22.1.

**How this note was verified:** every JavaScript block without a "not run" first line was run with node and its real output is pasted below it. Browser-only code (the real DOM, `document`, `window`) and HTML or CSS files are marked **not run**; next to each one is a plain-JavaScript simulation that runs and shows the same mechanism. Every Java equivalent was compiled with JDK 21.

## 1. The whole journey in one picture
> **In one line:** URL, DNS, TCP and TLS, HTTP request, HTML response, parse, DOM and CSSOM, render tree, layout, paint, composite.
>
> **Picture:** a restaurant order: you name the dish (URL), the waiter finds the kitchen (DNS), the kitchen cooks (server), and the plate is arranged before it reaches you (rendering).

A backend developer usually sees only the middle of this journey: the request arriving at the server. The browser does a similar amount of work on each side of it. The program below lists the steps with who does each one, which is the answer to the classic interview question "what happens when you type a URL?".

**JavaScript:**

```js
const steps = [
  ["parse the URL", "browser"], ["DNS lookup: host name to IP", "browser and resolver"],
  ["TCP connect and TLS handshake", "browser and server"], ["send GET / with headers and cookies", "browser"],
  ["route, run controller, return HTML", "server (Spring)"], ["parse HTML into the DOM", "browser"],
  ["parse CSS into the CSSOM", "browser"], ["build the render tree", "browser"],
  ["layout: compute sizes and positions", "browser"], ["paint and composite layers", "browser and GPU"],
];
steps.forEach(([what, who], i) => console.log(String(i + 1).padStart(2), what.padEnd(40), who));
```

**Output:**

```text
 1 parse the URL                            browser
 2 DNS lookup: host name to IP              browser and resolver
 3 TCP connect and TLS handshake            browser and server
 4 send GET / with headers and cookies      browser
 5 route, run controller, return HTML       server (Spring)
 6 parse HTML into the DOM                  browser
 7 parse CSS into the CSSOM                 browser
 8 build the render tree                    browser
 9 layout: compute sizes and positions      browser
10 paint and composite layers               browser and GPU
```

**Java equivalent:**

```java
String[][] steps = {{"parse the URL", "browser"}, {"route, run controller, return HTML", "server (Spring)"}}; // the same table, shortened
for (int i = 0; i < steps.length; i++) System.out.printf("%2d %-40s %s%n", i + 1, steps[i][0], steps[i][1]); // one line per step
```

## 2. URLs: the first thing the browser parses
> **In one line:** the WHATWG URL parser splits a URL into protocol, host, port, path, query and fragment; the fragment never reaches the server.
>
> **Picture:** an envelope: country, city, street, house number, and a sticky note for yourself that the postman ignores.

Node has the same `URL` class as browsers. Relative links (`../b`) are resolved against the page's URL, exactly like `URI.resolve` in Java. The part after `#` is used only by the browser (scrolling, client-side routing) and is not sent in the request.

**JavaScript:**

```js
const u = new URL("https://shop.example.com:8443/api/items?q=red+shoes&page=2#reviews");
console.log(u.protocol, u.hostname, u.port, u.pathname);
console.log(u.searchParams.get("q"), u.searchParams.get("page"), u.hash);
console.log(new URL("../img/logo.png", "https://a.example/docs/guide/intro.html").href);
console.log(u.origin);
```

**Output:**

```text
https: shop.example.com 8443 /api/items
red shoes 2 #reviews
https://a.example/docs/img/logo.png
https://shop.example.com:8443
```

**Java equivalent:**

```java
URI u = URI.create("https://shop.example.com:8443/api/items?q=red+shoes&page=2#reviews"); // java.net.URI
System.out.println(u.getScheme() + " " + u.getHost() + " " + u.getPort() + " " + u.getPath()); // https shop.example.com 8443 /api/items
System.out.println(URI.create("https://a.example/docs/guide/intro.html").resolve("../img/logo.png")); // https://a.example/docs/img/logo.png
```

Note: Java's `URI.getQuery()` does not turn `+` into a space; `URLSearchParams` does, because `+` means space in form encoding. That difference causes real bugs when a Java backend and a JavaScript frontend encode query strings differently.

## 3. The origin: the security boundary of the web
> **In one line:** an origin is scheme plus host plus port; the browser isolates pages by origin, and that is why CORS exists (Day 10).
>
> **Picture:** flats in one building: same street address, different door numbers, separate keys.

`https://app.example.com` and `https://api.example.com` are different origins, and so are `http://localhost:5173` (a Vite dev server) and `http://localhost:8080` (Spring Boot). The browser lets a page read responses only from its own origin unless the server allows more with CORS headers.

**JavaScript:**

```js
const origin = (s) => new URL(s).origin;
const pairs = [
  ["https://app.example.com/a", "https://app.example.com/b?x=1"],
  ["https://app.example.com", "https://api.example.com"],
  ["http://localhost:5173", "http://localhost:8080"],
  ["https://example.com", "https://example.com:443/x"],
  ["http://example.com", "https://example.com"],
];
for (const [a, b] of pairs) console.log(origin(a) === origin(b) ? "same origin " : "cross-origin", a, "|", b);
```

**Output:**

```text
same origin  https://app.example.com/a | https://app.example.com/b?x=1
cross-origin https://app.example.com | https://api.example.com
cross-origin http://localhost:5173 | http://localhost:8080
same origin  https://example.com | https://example.com:443/x
cross-origin http://example.com | https://example.com
```

**Java equivalent:**

```java
static String origin(URI u) { // scheme + host + effective port
    int port = u.getPort() != -1 ? u.getPort() : (u.getScheme().equals("https") ? 443 : 80); // default ports
    return u.getScheme() + "://" + u.getHost() + ":" + port; // comparable key
} // end origin
```

## 4. The HTTP request and response, seen from the browser
> **In one line:** the browser sends a method, a path, headers (including cookies) and maybe a body; the response has a status, headers and a body.
>
> **Picture:** a letter and its reply, each with an envelope (headers) and contents (body).

Node 24 has the browser's `Request`, `Response` and `Headers` classes, so you can build both sides without any network. `response.ok` is true for statuses 200 to 299, and the body can be read only once, like a Java `InputStream`.

**JavaScript:**

```js
const req = new Request("https://api.example.com/items", {
  method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ name: "pen" }),
});
console.log(req.method, req.url, req.headers.get("content-type"));
const res = new Response(JSON.stringify({ id: 7, name: "pen" }), { status: 201, headers: { "Content-Type": "application/json", ETag: '"v1"' } });
console.log(res.status, res.ok, res.headers.get("etag"));
const body = await res.json();
console.log(body, res.bodyUsed);
try { await res.text(); } catch (e) { console.log(e.name + ":", e.message); }
```

**Output:**

```text
POST https://api.example.com/items application/json
201 true "v1"
{ id: 7, name: 'pen' } true
TypeError: Body is unusable: Body has already been read
```

**Java equivalent:**

```java
HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.example.com/items")) // java.net.http, built but not sent
    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"pen\"}")).build(); // POST with a JSON body
System.out.println(req.method() + " " + req.uri() + " " + req.headers().firstValue("content-type").orElse("")); // POST https://api.example.com/items application/json
```

The `await` at the top level works because node runs this file as an ES module once it sees top-level `await`. In a browser, top-level `await` works only in `<script type="module">`.

## 5. HTML becomes a tree: parsing into the DOM
> **In one line:** the HTML parser reads tags and builds a tree of nodes called the DOM (Document Object Model).
>
> **Picture:** turning an indented outline into a family tree.

The browser's parser is forgiving: it closes tags you forgot and knows that `<br>` and `<img>` never have children (void elements). The simulation below is a tiny parser for well-formed HTML that builds the same kind of tree and prints it with indentation.

**HTML input (a file, not run):**

```html
<!-- not run: an HTML file that a browser would load -->
<!doctype html>
<html>
  <head><title>Shop</title></head>
  <body>
    <h1 id="top">Items</h1>
    <ul class="list"><li>Pen</li><li>Ink<br>blue</li></ul>
  </body>
</html>
```

**JavaScript (a mini parser that runs):**

```js
const VOID = new Set(["br", "img", "input", "meta", "link", "hr"]);
function parse(html) {
  const root = { tag: "#document", attrs: {}, children: [] }, stack = [root];
  for (const m of html.matchAll(/<(\/?)([a-z0-9]+)([^>]*)>|([^<]+)/gi)) {
    const [, close, tag, rest, text] = m, top = stack.at(-1);
    if (text !== undefined) { if (text.trim()) top.children.push({ text: text.trim() }); continue; }
    if (close) { stack.pop(); continue; }
    const attrs = Object.fromEntries([...rest.matchAll(/([a-z-]+)="([^"]*)"/g)].map((a) => [a[1], a[2]]));
    const node = { tag: tag.toLowerCase(), attrs, children: [] };
    top.children.push(node);
    if (!VOID.has(node.tag)) stack.push(node);
  }
  return root;
}
function show(node, depth = 0) {
  const pad = "  ".repeat(depth);
  if (node.text) return console.log(pad + JSON.stringify(node.text));
  const a = Object.entries(node.attrs).map(([k, v]) => ` ${k}=${v}`).join("");
  console.log(pad + node.tag + a);
  node.children.forEach((c) => show(c, depth + 1));
}
show(parse('<html><head><title>Shop</title></head><body><h1 id="top">Items</h1><ul class="list"><li>Pen</li><li>Ink<br>blue</li></ul></body></html>'));
```

**Output:**

```text
#document
  html
    head
      title
        "Shop"
    body
      h1 id=top
        "Items"
      ul class=list
        li
          "Pen"
        li
          "Ink"
          br
          "blue"
```

**Java equivalent:** Java ships the same W3C DOM interfaces (`org.w3c.dom.Document`, `Element`, `Node`) for XML. Parsing XHTML with them gives the same tree:

```java
var doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder() // the W3C DOM API, built into the JDK
    .parse(new ByteArrayInputStream("<ul class='list'><li>Pen</li><li>Ink</li></ul>".getBytes())); // well-formed markup only
org.w3c.dom.NodeList items = doc.getElementsByTagName("li"); // same method name as in the browser
System.out.println(items.getLength() + " " + items.item(1).getTextContent()); // 2 Ink
```


## 6. The DOM API: reading and changing the page
> **In one line:** JavaScript in the page finds elements with querySelector, changes text and attributes, and adds or removes nodes; each change can trigger layout and paint again.
>
> **Picture:** rearranging furniture while guests are in the room: every move is visible.

**Browser code (not run, needs a page):**

```js
// not run: needs a browser page with the HTML from section 5
const list = document.querySelector("ul.list");      // first element matching a CSS selector
const item = document.createElement("li");           // a new, detached element
item.textContent = "Paper";                          // textContent is safe; innerHTML would parse HTML (XSS risk)
list.append(item);                                   // now attached: the browser will re-layout and repaint
document.getElementById("top").classList.add("big"); // change a class so new CSS rules apply
```

**Simulation that runs (a minimal DOM with the same method names):**

```js
class El {
  constructor(tag, attrs = {}) { this.tag = tag; this.attrs = attrs; this.children = []; this.parent = null; this.text = ""; }
  append(c) { c.parent = this; this.children.push(c); return c; }
  get textContent() { return this.text + this.children.map((c) => c.textContent).join(""); }
  set textContent(v) { this.children = []; this.text = v; }
  *walk() { yield this; for (const c of this.children) yield* c.walk(); }
  getElementById(id) { for (const e of this.walk()) if (e.attrs.id === id) return e; return null; }
  querySelectorAll(tag) { return [...this.walk()].filter((e) => e !== this && e.tag === tag); }
}
const body = new El("body");
const ul = body.append(new El("ul", { id: "list" }));
for (const name of ["Pen", "Ink"]) ul.append(new El("li")).textContent = name;
body.getElementById("list").append(new El("li")).textContent = "Paper";
console.log(body.querySelectorAll("li").length, JSON.stringify(ul.textContent));
ul.children[0].textContent = "<b>Pencil</b>";
console.log(ul.children[0].textContent);
```

**Output:**

```text
3 "PenInkPaper"
<b>Pencil</b>
```

**Java equivalent:**

```java
var doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument(); // an empty W3C document
org.w3c.dom.Element ul = doc.createElement("ul"); doc.appendChild(ul); // createElement and appendChild, as in the browser
org.w3c.dom.Element li = doc.createElement("li"); li.setTextContent("Paper"); ul.appendChild(li); // setTextContent never parses markup
System.out.println(ul.getChildNodes().getLength() + " " + ul.getTextContent()); // 1 Paper
```


## 7. CSS and the cascade: which rule wins
> **In one line:** when several rules set the same property, the browser picks by importance, then specificity (ids, classes, element names), then source order.
>
> **Picture:** a court with three tie-breakers: rank first, then seniority, then who spoke last.

Specificity is a triple: (number of ids, number of classes, attributes and pseudo-classes, number of element names). Compare left to right, like comparing version numbers. Inline `style=""` beats all of them, and `!important` beats normal declarations. The program computes specificity for simple selectors.

**JavaScript:**

```js
function specificity(sel) {
  const ids = (sel.match(/#[\w-]+/g) || []).length;
  const classes = (sel.match(/\.[\w-]+|\[[^\]]+\]|:(?!:)[\w-]+/g) || []).length;
  const elements = (sel.replace(/#[\w-]+|\.[\w-]+|\[[^\]]+\]|::?[\w-]+/g, " ").match(/[a-z][\w-]*/gi) || []).length;
  return [ids, classes, elements];
}
const rules = [["p", "black"], [".note", "blue"], ["div p.note", "green"], ["#intro", "red"], ["p.note:hover", "purple"]];
for (const [sel, color] of rules) console.log(sel.padEnd(14), JSON.stringify(specificity(sel)), color);
const cmp = (a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2];
const winner = rules.map((r, i) => [specificity(r[0]), i, r]).sort((x, y) => cmp(x[0], y[0]) || x[1] - y[1]).at(-1)[2];
console.log("winner for <p id=intro class=note> in a div, even while hovered:", winner[0], winner[1]);
```

**Output:**

```text
p              [0,0,1] black
.note          [0,1,0] blue
div p.note     [0,1,2] green
#intro         [1,0,0] red
p.note:hover   [0,2,1] purple
winner for <p id=intro class=note> in a div, even while hovered: #intro red
```

**Java equivalent:**

```java
record Spec(int ids, int classes, int elements) implements Comparable<Spec> { // the same triple as a Java record
    public int compareTo(Spec o) { return Comparator.comparingInt(Spec::ids).thenComparingInt(Spec::classes).thenComparingInt(Spec::elements).compare(this, o); } // left to right
} // end Spec
```

## 8. CSSOM plus DOM gives the render tree
> **In one line:** only visible things go into the render tree: display:none removes an element and its children, while visibility:hidden keeps its space.
>
> **Picture:** a seating plan: absent guests get no chair, invisible guests keep an empty chair.

The `<head>`, `<script>` and anything with `display: none` are not rendered. `visibility: hidden` and `opacity: 0` elements still take up space, so they stay in the render tree and in layout.

**JavaScript:**

```js
const dom = { tag: "body", style: {}, children: [
  { tag: "h1", style: {}, children: [] },
  { tag: "div", style: { display: "none" }, children: [{ tag: "p", style: {}, children: [] }] },
  { tag: "p", style: { visibility: "hidden" }, children: [] },
  { tag: "script", style: { display: "none" }, children: [] },
  { tag: "footer", style: { opacity: "0" }, children: [] },
] };
function renderTree(node) {
  if (node.style.display === "none") return null;
  return { tag: node.tag, children: node.children.map(renderTree).filter(Boolean) };
}
const names = (n) => [n.tag, ...n.children.flatMap(names)];
console.log("DOM:   ", JSON.stringify(names({ ...dom, children: dom.children })));
console.log("render:", JSON.stringify(names(renderTree(dom))));
```

**Output:**

```text
DOM:    ["body","h1","div","p","p","script","footer"]
render: ["body","h1","p","footer"]
```

**Java equivalent:**

```java
record Box(String tag, String display, List<Box> kids) { // a DOM node with its computed display
    Box render() { return display.equals("none") ? null : new Box(tag, display, kids.stream().map(Box::render).filter(Objects::nonNull).toList()); } // prune hidden subtrees
} // end Box
```

## 9. Layout: computing positions (and margin collapsing)
> **In one line:** layout turns the render tree into boxes with x, y, width and height; in normal flow, block elements stack vertically and adjacent vertical margins collapse to the larger one.
>
> **Picture:** stacking books on a shelf where the gap between two books is the larger of their two personal-space rules, not the sum.

Margin collapsing surprises everyone once: two paragraphs with `margin: 16px 0` are 16px apart, not 32px. The simulation stacks blocks the way the browser does in normal flow (ignoring floats, flexbox and grid, which Day 3 covers).

**JavaScript:**

```js
function stack(blocks) {
  let y = 0, prevBottom = null;
  return blocks.map(({ name, height, mt, mb }) => {
    y += prevBottom === null ? mt : Math.max(prevBottom, mt);
    const box = { name, top: y, bottom: y + height };
    y += height; prevBottom = mb;
    return box;
  }).concat([{ name: "container height", top: 0, bottom: y + (prevBottom ?? 0) }]);
}
const out = stack([{ name: "h1", height: 40, mt: 0, mb: 24 }, { name: "p1", height: 60, mt: 16, mb: 16 }, { name: "p2", height: 60, mt: 16, mb: 16 }]);
for (const b of out) console.log(b.name.padEnd(17), b.top, b.bottom);
```

**Output:**

```text
h1                0 40
p1                64 124
p2                140 200
container height  0 216
```

**Java equivalent:**

```java
static int containerHeight(int[][] blocks) { // each block: height, marginTop, marginBottom
    int y = 0; Integer prevBottom = null; // running position and the previous bottom margin
    for (int[] b : blocks) { y += prevBottom == null ? b[1] : Math.max(prevBottom, b[1]); y += b[0]; prevBottom = b[2]; } // collapse adjacent margins
    return y + (prevBottom == null ? 0 : prevBottom); // add the last bottom margin
} // end containerHeight
```

## 10. Paint and composite: why some animations are cheap
> **In one line:** changing geometry (width, top) reruns layout, changing colours reruns paint, and changing transform or opacity can be done by the compositor alone.
>
> **Picture:** moving a framed picture across a wall versus repainting the picture every frame.

At 60 frames per second the browser has about 16.7 ms per frame. Animating `transform` and `opacity` skips layout and paint, so it stays smooth; animating `left` or `width` makes every frame do layout for the whole affected area. Reading `offsetHeight` right after a style change forces a synchronous layout ("layout thrashing").

**JavaScript:**

```js
const cost = { width: "layout", height: "layout", top: "layout", margin: "layout", "font-size": "layout",
  color: "paint", "background-color": "paint", "box-shadow": "paint", transform: "composite", opacity: "composite" };
const order = ["composite", "paint", "layout"];
for (const prop of ["transform", "opacity", "color", "width", "top"]) {
  const stage = cost[prop];
  console.log(prop.padEnd(10), "->", order.slice(0, order.indexOf(stage) + 1).reverse().join(" + "));
}
console.log("frame budget at 60 fps:", (1000 / 60).toFixed(1), "ms");
```

**Output:**

```text
transform  -> composite
opacity    -> composite
color      -> paint + composite
width      -> layout + paint + composite
top        -> layout + paint + composite
frame budget at 60 fps: 16.7 ms
```

**Java equivalent:**

```java
Map<String, String> cost = Map.of("transform", "composite", "color", "paint", "width", "layout"); // the same lookup
System.out.println(cost.get("width") + " " + String.format("%.1f", 1000 / 60.0)); // layout 16.7
```

## 11. Scripts: blocking, defer, async and modules
> **In one line:** a plain script stops the HTML parser until it downloads and runs; defer waits for parsing and keeps order; async runs whenever it arrives.
>
> **Picture:** a tour guide who stops the whole group to read a sign (plain), reads all signs at the end in order (defer), or reads each sign the moment someone hands it over (async).

**HTML (not run):**

```html
<!-- not run: four ways to load a script -->
<script src="analytics.js"></script>             <!-- blocks parsing while it downloads and runs -->
<script src="app.js" defer></script>             <!-- runs after parsing, in document order -->
<script src="ads.js" async></script>             <!-- runs as soon as it arrives, any order -->
<script type="module" src="main.js"></script>    <!-- modules are deferred by default -->
```

**Simulation that runs:** given download times, it prints when each script executes (one time unit for the parser to reach each tag, scripts take no time to run).

```js
function schedule(scripts) {
  let t = 0; const events = [];
  for (const [i, s] of scripts.entries()) {
    t += 1;
    const ready = t + s.download;
    if (s.mode === "plain") { t = ready; events.push([t, s.name]); }
    else if (s.mode === "async") events.push([ready, s.name]);
  }
  let d = t;
  for (const s of scripts) if (s.mode === "defer") { d = Math.max(d, 1 + scripts.indexOf(s) + s.download); events.push([d, s.name]); }
  console.log("parsing finished at", t);
  return events.sort((a, b) => a[0] - b[0]).map(([time, name]) => `${time}: ${name}`);
}
console.log(schedule([
  { name: "app.js (defer)", mode: "defer", download: 2 },
  { name: "ads.js (async)", mode: "async", download: 1 },
  { name: "analytics.js (plain)", mode: "plain", download: 5 },
  { name: "chat.js (async)", mode: "async", download: 9 },
]).join("\n"));
```

**Output:**

```text
parsing finished at 9
3: ads.js (async)
8: analytics.js (plain)
9: app.js (defer)
18: chat.js (async)
```

**Java equivalent:** the closest analogy is an `ExecutorService`: a plain script is a synchronous call, async is `submit` with no ordering, and defer is a list of tasks run in order after the main work.

```java
List<String> deferred = new ArrayList<>(List.of("app.js")); // defer: queued in order
try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) { pool.submit(() -> "ads.js"); } // async: runs whenever ready
System.out.println("parse done, now run " + deferred); // defer runs after parsing
```


## 12. Events: capture, target, bubble
> **In one line:** a click travels from the window down to the target (capture) and back up (bubble); listeners on ancestors can handle events for many children (delegation).
>
> **Picture:** a message passed down a chain of managers to an employee, then the reply passed back up the same chain.

`addEventListener(type, fn)` listens in the bubble phase; `{ capture: true }` listens on the way down. `event.stopPropagation()` stops the journey. Event delegation (one listener on the `<ul>` instead of one per `<li>`) works because of bubbling. Node's `EventTarget` has the same API but no tree, so the simulation adds the tree walk.

**JavaScript:**

```js
function dispatch(path, listeners, stopAt = null) {
  const fired = [];
  const phases = [...path.map((n) => [n, "capture"]), ...[...path].reverse().map((n) => [n, "bubble"])];
  for (const [node, phase] of phases) {
    for (const l of listeners) if (l.node === node && l.phase === phase) {
      fired.push(`${node}:${phase}`);
      if (stopAt === `${node}:${phase}`) return fired;
    }
  }
  return fired;
}
const path = ["window", "body", "ul", "li"];
const ls = [{ node: "ul", phase: "bubble" }, { node: "body", phase: "capture" }, { node: "li", phase: "bubble" }, { node: "window", phase: "bubble" }];
console.log(dispatch(path, ls).join(" -> "));
console.log(dispatch(path, ls, "ul:bubble").join(" -> "));
const target = new EventTarget();
target.addEventListener("ping", (e) => console.log("EventTarget in node got", e.type));
target.dispatchEvent(new Event("ping"));
```

**Output:**

```text
body:capture -> li:bubble -> ul:bubble -> window:bubble
body:capture -> li:bubble -> ul:bubble
EventTarget in node got ping
```

**Java equivalent:**

```java
List<Consumer<String>> listeners = new ArrayList<>(); // Swing and Spring events are flat lists of listeners, no tree
listeners.add(e -> System.out.println("got " + e)); // like addEventListener
listeners.forEach(l -> l.accept("ping")); // dispatch: got ping
```

## 13. Cookies and storage
> **In one line:** cookies travel with every matching request; localStorage and sessionStorage stay in the browser and are readable by any script on the page.
>
> **Picture:** a wristband checked at every door (cookie) versus a locker only you open (storage), but anyone holding your locker key can open it.

`Set-Cookie: session=abc; Path=/; HttpOnly; Secure; SameSite=Lax` means: send it back to this site for every path, hide it from JavaScript, only over HTTPS, and not on most cross-site requests. Day 10 uses this to decide where a JWT should live. The program parses a `Set-Cookie` header and builds the `Cookie` header for a request.

**JavaScript:**

```js
function parseSetCookie(header) {
  const [pair, ...attrs] = header.split(";").map((s) => s.trim());
  const [name, value] = pair.split("=");
  const c = { name, value, path: "/", httpOnly: false, secure: false, sameSite: "Lax" };
  for (const a of attrs) {
    const [k, v] = a.split("=");
    const key = k.toLowerCase();
    if (key === "path") c.path = v; else if (key === "httponly") c.httpOnly = true;
    else if (key === "secure") c.secure = true; else if (key === "samesite") c.sameSite = v;
  }
  return c;
}
const jar = [parseSetCookie("session=abc123; Path=/; HttpOnly; Secure; SameSite=Strict"), parseSetCookie("theme=dark; Path=/settings")];
console.log(jar[0]);
const cookieHeader = (path) => jar.filter((c) => path.startsWith(c.path)).map((c) => `${c.name}=${c.value}`).join("; ");
console.log(JSON.stringify(cookieHeader("/settings/profile")), JSON.stringify(cookieHeader("/cart")));
```

**Output:**

```text
{
  name: 'session',
  value: 'abc123',
  path: '/',
  httpOnly: true,
  secure: true,
  sameSite: 'Strict'
}
"session=abc123; theme=dark" "session=abc123"
```

**Java equivalent:**

```java
List<HttpCookie> cookies = HttpCookie.parse("Set-Cookie: session=abc123; Path=/; HttpOnly; Secure"); // java.net.HttpCookie
HttpCookie c = cookies.get(0); // one cookie
System.out.println(c.getName() + " " + c.getPath() + " " + c.isHttpOnly() + " " + c.getSecure()); // session / true true
```

## 14. HTTP caching: fresh, revalidate or fetch
> **In one line:** Cache-Control max-age decides how long a stored response is fresh; after that the browser revalidates with If-None-Match and may get a cheap 304.
>
> **Picture:** milk with a best-before date: drink it while fresh, sniff it after the date, buy new if it has gone off.

Spring sets these headers with `ResponseEntity.ok().cacheControl(CacheControl.maxAge(...)).eTag(...)`. Build tools such as Vite put a content hash in file names (`app.3f9a1c.js`), so those files can be cached for a year with `immutable`, while `index.html` is revalidated every time.

**JavaScript:**

```js
function decide(stored, now) {
  if (!stored) return "fetch (nothing stored)";
  if (stored.noStore) return "fetch (no-store)";
  if (now - stored.time < stored.maxAge) return "use cache (fresh)";
  return stored.etag ? `revalidate with If-None-Match: ${stored.etag}` : "fetch (stale, no validator)";
}
const css = { time: 0, maxAge: 31536000, etag: null };
const html = { time: 0, maxAge: 0, etag: '"abc"' };
console.log(decide(css, 3600));
console.log(decide(html, 5));
console.log(decide({ time: 0, maxAge: 60, etag: null }, 120));
console.log(decide(undefined, 0));
const res304 = new Response(null, { status: 304 });
console.log(res304.status, res304.ok);
```

**Output:**

```text
use cache (fresh)
revalidate with If-None-Match: "abc"
fetch (stale, no validator)
fetch (nothing stored)
304 false
```

**Java equivalent:**

```java
static String decide(long storedAt, long maxAge, String etag, long now) { // the same decision in Java
    if (now - storedAt < maxAge) return "use cache (fresh)"; // within max-age
    return etag != null ? "revalidate with If-None-Match: " + etag : "fetch"; // stale
} // end decide
```

Note the last line: `304` is not "ok" (`ok` means 200 to 299), but `fetch` in a browser handles a 304 for you and hands your code the cached 200 response.

## 15. Measuring it: DevTools and Core Web Vitals
> **In one line:** the browser DevTools show every step above; three field metrics summarise user experience.
>
> **Picture:** a car dashboard: speed, fuel and engine warnings instead of guessing.

| Tool or metric | What it shows | Java world equivalent |
|---|---|---|
| Network tab | every request, status, headers, timing, cache hits | access logs plus a tracing span per request |
| Elements tab | the live DOM and the computed CSS of each element | a debugger watching object fields |
| Performance tab | a timeline of parse, script, layout, paint per frame | a profiler flame graph (async-profiler, JFR) |
| Largest Contentful Paint (LCP) | when the biggest visible element appeared | time to first useful response |
| Interaction to Next Paint (INP) | delay between a user action and the next frame | p99 latency of an endpoint |
| Cumulative Layout Shift (CLS) | how much content jumped while loading | no direct equivalent: a visual stability score |
| Lighthouse | a lab audit of performance, accessibility and best practices | a static analysis report such as SonarQube |

## 16. Java habits that bite in the browser
> **In one line:** backend instincts that need adjusting on day one.
>
> **Picture:** driving on the other side of the road: same car, different reflexes.

| Java habit | Browser reality | Do this instead |
|---|---|---|
| the server controls the output | the browser re-renders on every DOM change | batch DOM changes; let a framework do it |
| one thread per request | one main thread for the whole page | never block it; keep work small (Day 5) |
| the client is trusted inside the firewall | all frontend code and storage is readable by the user | validate on the server; no secrets in JS |
| URL query parsing with URI | + means space in form encoding | use URLSearchParams on both sides consistently |
| set headers and forget | caching headers decide what users see after a deploy | hash asset names; revalidate index.html |
| localhost is one place | localhost:5173 and localhost:8080 are different origins | configure CORS or a dev proxy (Day 10) |
| XML DOM is for config files | the HTML DOM is the live UI | learn querySelector and events well |
| innerHTML is like a template | innerHTML parses markup and can run attacker code | use textContent or a framework |
| assume a fast network | mobile networks are slow and lossy | measure with throttling in DevTools |
| logs on the server tell all | errors happen in users' browsers | collect frontend errors and Web Vitals |
| margins add up | vertical margins collapse | use gap in flex or grid layouts (Day 3) |
| scripts load in order | async scripts run in any order | use defer or modules for app code |

## 17. Scenarios: what would you do?
> **In one line:** twelve real situations and the browser idea behind each.
>
> **Picture:** a shift at the front desk with twelve customers.

| # | Situation | What is happening | Fix |
|---|---|---|---|
| 1 | Users still see the old app after a deploy | index.html or bundles cached | hashed file names; no-cache on index.html |
| 2 | The page is blank for 3 s on mobile | a large blocking script in the head | defer or module scripts; split the bundle |
| 3 | A fetch to the Spring API fails with a CORS error | different origins | allow the frontend origin on the server (Day 10) |
| 4 | Text jumps down when an image loads | no reserved space: layout shift | set width and height on images |
| 5 | An animation stutters | animating top or width causes layout each frame | animate transform and opacity |
| 6 | A search box with + in the query finds nothing | + decoded as space | encode with URLSearchParams or encodeURIComponent |
| 7 | Clicking a list item does nothing for new items | listeners attached only to old items | delegate: one listener on the parent |
| 8 | Login works on http://localhost but not in production | Secure or SameSite cookie rules | serve over HTTPS; set SameSite deliberately |
| 9 | A page has 5,000 rows and scrolling is slow | huge DOM and layout cost | paginate or virtualise the list |
| 10 | The CSS colour you set is ignored | a more specific rule wins | check specificity in DevTools; avoid ids in CSS |
| 11 | Two paragraphs are closer than expected | margin collapsing | use gap or padding |
| 12 | A user-supplied name breaks the page layout | innerHTML injected markup | textContent; escape on render |

## 18. Interview questions on today
> **In one line:** the questions backend developers get in full-stack interviews.
>
> **Picture:** a pop quiz at the end of the tour.

**Q1. What happens when you type a URL and press Enter?**

<details><summary>Answer</summary>

URL parsing, DNS, TCP and TLS, an HTTP request with cookies, the server response, HTML parsing into the DOM, CSS into the CSSOM, render tree, layout, paint, composite; scripts and images load along the way.

</details>

**Q2. What is the DOM?**

<details><summary>Answer</summary>

The tree of objects the browser builds from HTML; JavaScript reads and changes it, and changes trigger layout and paint.

</details>

**Q3. What is the difference between display:none and visibility:hidden?**

<details><summary>Answer</summary>

display:none removes the element from the render tree and layout; visibility:hidden keeps its space but draws nothing.

</details>

**Q4. defer versus async?**

<details><summary>Answer</summary>

Both download without blocking the parser; defer runs after parsing in document order, async runs as soon as it arrives in any order.

</details>

**Q5. What is an origin?**

<details><summary>Answer</summary>

Scheme, host and port together; the same-origin policy isolates pages and is relaxed only by CORS.

</details>

**Q6. What is a reflow and how do you avoid unnecessary ones?**

<details><summary>Answer</summary>

Recomputing layout; batch DOM writes, avoid reading layout properties between writes, and animate transform and opacity.

</details>

**Q7. How does event delegation work?**

<details><summary>Answer</summary>

Events bubble, so one listener on a parent can handle events from all its children by checking event.target.

</details>

**Q8. How do HTTP caching headers affect a frontend deploy?**

<details><summary>Answer</summary>

Hashed asset names can be cached for a year; index.html must be revalidated so it points at the new hashes.

</details>

## 19. What to practise next
> **In one line:** solve the Day 1 set, then move to HTML and accessibility.
>
> **Picture:** the end of the tour, with the map in your hand.

Practice set: [Day 1 practice problems](day-01-practice-problems.md). Next: [Day 2: HTML and accessibility](day-02-html-and-accessibility.md). Track index: [INDEX](INDEX.md).
