# Frontend Day 7: React Fundamentals (Components, Props, State, Rendering)

**Goal:** understand React the way a backend developer understands a framework: what a component is, how data flows down through props, how state changes cause re-renders, and what the "virtual DOM" really does. Every idea is shown in JSX (React's syntax), then simulated in plain JavaScript that runs in node, then compared with Java.

**Facts used today (from official docs, read without saving):**
- **react.dev (official React docs):** React 19.3 is the current version; components are JavaScript functions that return markup; JSX is a syntax extension that compiles to function calls; props are read-only; state is a component's memory, set with `useState`, and setting state queues a re-render; state updates in one event are batched; React compares old and new state with `Object.is`; list items need stable, unique `key`s; React escapes values embedded in JSX.
- **react.dev, "Thinking in React":** build a static version from props first, then find the minimal state, decide where it lives (the closest common parent), and pass callbacks down for changes ("inverse data flow").
- **react.dev, "Render and Commit":** rendering means calling your components; React then commits only the DOM changes needed.

**How this note was verified:** JSX needs a compiler and a browser, so every JSX block is marked "not run". Next to each one, a plain JavaScript simulation (a 15-line renderer and a 30-line hooks runtime written for this note, not real React) was run with node v24.22.1, and its real output is pasted below it. The simulations copy React's rules from the docs above, but they are teaching models, not React's real code. Every Java equivalent was compiled with JDK 21.

## 1. The idea: UI is a function of state
> **In one line:** instead of changing the page step by step, you describe what the page should look like for the current data, and React makes the DOM match.
>
> **Picture:** a spreadsheet: you change a number and every formula cell updates itself.

With plain DOM code (Day 1) you write *how* to change the page: find the element, set its text, add a class. React flips this: you write *what* the page should be, `view = f(state)`, and React works out the changes. This is close to server-side templates such as Thymeleaf or JSP, except it re-runs in the browser every time the data changes.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Greeting({ name, unread }) {
  return <p>Hello {name}, you have {unread} new messages</p>;
}
```

**Simulation in plain JavaScript (run):** the same component as a function of its inputs; calling it twice with different data gives two descriptions of the page.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const Greeting = ({ name, unread }) => h("p", null, "Hello ", name, ", you have ", unread, " new messages");
console.log(render(h(Greeting, { name: "Asha", unread: 3 })));
console.log(render(h(Greeting, { name: "Asha", unread: 4 })));
```

**Output:**

```text
<p>Hello Asha, you have 3 new messages</p>
<p>Hello Asha, you have 4 new messages</p>
```

**Java equivalent:**

```java
record Greeting(String name, int unread) { String render() { return "<p>Hello " + name + ", you have " + unread + " new messages</p>"; } } // view = f(data), like a template
System.out.println(new Greeting("Asha", 3).render()); // the server renders once per request; React re-renders in the browser on every change
```

## 2. JSX is just function calls
> **In one line:** JSX looks like HTML but compiles to calls such as jsx("p", props) that build plain objects describing the UI; curly braces embed any JavaScript expression.
>
> **Picture:** a shorthand that a translator expands into full sentences before anyone reads it.

Differences from HTML: `className` instead of `class`, `htmlFor` instead of `for`, camelCase event names (`onClick`), every tag must be closed, and a component returns one root (use a fragment `<>...</>` to group). Inside `{}` you can put expressions (`{price * qty}`), not statements (`if` or `for`).

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
const el = <a className="link" href="/orders/7">Order {7 * 1}</a>;
// the compiler turns it into roughly:
// const el = jsx("a", { className: "link", href: "/orders/7", children: ["Order ", 7] });
```

**Simulation in plain JavaScript (run):** the object that JSX produces, and the HTML it renders to.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const el = h("a", { className: "link", href: "/orders/7" }, "Order ", 7 * 1);
console.log(JSON.stringify(el));
console.log(render(el));
console.log(render(h("label", { htmlFor: "email" }, "Email")).replace("htmlFor", "for"));
```

**Output:**

```text
{"type":"a","props":{"className":"link","href":"/orders/7","children":["Order ",7]}}
<a class="link" href="/orders/7">Order 7</a>
<label for="email">Email</label>
```

**Java equivalent:**

```java
record Element(String type, Map<String, Object> props, List<Object> children) {} // what JSX builds: a tree of plain objects
Element el = new Element("a", Map.of("class", "link", "href", "/orders/7"), List.of("Order ", 7)); // like jsx("a", ...)
System.out.println(el.type() + " " + el.children()); // a [Order , 7]
```

## 3. Components: functions that return UI
> **In one line:** a component is a function whose name starts with a capital letter, takes props and returns JSX; you compose bigger components from smaller ones.
>
> **Picture:** Lego bricks that snap together into a model.

Components replace Java classes for UI pieces. Keep them small and pure: same props, same output, no side effects while rendering (side effects go in event handlers or effects, Day 8). Capitalisation matters: `<Card />` is your component, `<card />` would be an HTML tag.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Avatar({ name }) { return <span className="avatar">{name[0]}</span>; }
function UserCard({ user }) {
  return (
    <div className="card">
      <Avatar name={user.name} />
      <strong>{user.name}</strong>
    </div>
  );
}
```

**Simulation in plain JavaScript (run):** the same two components built from h() calls.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const Avatar = ({ name }) => h("span", { className: "avatar" }, name[0]);
const UserCard = ({ user }) => h("div", { className: "card" }, h(Avatar, { name: user.name }), h("strong", null, user.name));
console.log(render(h(UserCard, { user: { name: "Ravi" } })));
```

**Output:**

```text
<div class="card"><span class="avatar">R</span><strong>Ravi</strong></div>
```

**Java equivalent:**

```java
static String avatar(String name) { return "<span class=\"avatar\">" + name.charAt(0) + "</span>"; } // a small component
static String userCard(String name) { return "<div class=\"card\">" + avatar(name) + "<strong>" + name + "</strong></div>"; } // composed from smaller ones
```

## 4. Props: read-only inputs, including children
> **In one line:** props are the arguments a parent passes to a child; the child must never change them; children is the prop for nested content.
>
> **Picture:** a recipe card handed to a cook: they follow it, they do not rewrite it.

Props flow one way, from parent to child, like constructor arguments to an immutable object. Use destructuring with defaults (`{ size = "md" }`) for optional props. The special `children` prop lets a component wrap anything, which replaces many inheritance hierarchies (section 14).

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Button({ kind = "primary", disabled = false, children }) {
  return <button className={`btn btn-${kind}`} disabled={disabled}>{children}</button>;
}
<Button>Save</Button>
<Button kind="danger" disabled>Delete</Button>
```

**Simulation in plain JavaScript (run):** defaults, boolean props and children; note that props objects are frozen in development builds of React, which the simulation imitates with Object.freeze.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const Button = (props) => {
  const { kind = "primary", disabled = false, children } = props;
  console.log("props frozen:", Object.isFrozen(props));
  return h("button", { className: `btn btn-${kind}`, disabled: disabled ? "" : false }, ...children);
};
const frozen = (p) => Object.freeze({ ...p });
const call = (C, p, ...kids) => ({ type: (q) => C(frozen(q)), props: { ...p, children: kids } });
console.log(render(call(Button, {}, "Save")));
console.log(render(call(Button, { kind: "danger", disabled: true }, "Delete")));
```

**Output:**

```text
props frozen: true
<button class="btn btn-primary">Save</button>
props frozen: true
<button class="btn btn-danger" disabled="">Delete</button>
```

**Java equivalent:**

```java
record ButtonProps(String kind, boolean disabled, String children) { ButtonProps { kind = kind == null ? "primary" : kind; } } // immutable props with a default
ButtonProps p = new ButtonProps(null, false, "Save"); // like <Button>Save</Button>
System.out.println(p.kind() + " " + p.children()); // primary Save; no setters exist
```

## 5. Rendering lists with keys
> **In one line:** turn an array into elements with map, and give each element a stable, unique key (usually the database id) so React can match items between renders.
>
> **Picture:** name tags at a party: people can move around and still be recognised.

Keys are not passed to your component as a prop; React uses them to track which item is which. Never use `Math.random()` as a key (every render looks like new items) and avoid the array index when items can be inserted, removed or reordered (section 12 shows the bug).

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function OrderList({ orders }) {
  return (
    <ul>
      {orders.map((o) => <li key={o.id}>#{o.id}: {o.total} INR</li>)}
    </ul>
  );
}
```

**Simulation in plain JavaScript (run):** map produces an array of elements; the renderer flattens it.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const OrderList = ({ orders }) => h("ul", null, orders.map((o) => h("li", { key: o.id }, "#", o.id, ": ", o.total, " INR")));
const orders = [{ id: 101, total: 250 }, { id: 102, total: 1200 }];
console.log(render(h(OrderList, { orders })));
console.log(orders.map((o) => o.id), "<- the keys React would use");
```

**Output:**

```text
<ul><li>#101: 250 INR</li><li>#102: 1200 INR</li></ul>
[ 101, 102 ] <- the keys React would use
```

**Java equivalent:**

```java
record Order(long id, int total) {} // a row
List<Order> orders = List.of(new Order(101, 250), new Order(102, 1200)); // data
System.out.println(orders.stream().map(o -> "<li>#" + o.id() + ": " + o.total() + " INR</li>").collect(Collectors.joining("", "<ul>", "</ul>"))); // like map in JSX
```

## 6. Conditional rendering and the 0 trap
> **In one line:** use if before return, the ternary a ? b : c, or cond && element inside JSX; null, undefined, true and false render nothing, but 0 renders as "0".
>
> **Picture:** a light switch that is supposed to be off, but the number zero is painted on it.

`{count && <Badge />}` prints a stray `0` when count is 0, because `0 && x` is `0` and React renders numbers. Write `{count > 0 && <Badge />}` or a ternary. Returning `null` from a component renders nothing, like returning an empty string from a template fragment.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Inbox({ count, loading }) {
  if (loading) return <p>Loading...</p>;
  return (
    <div>
      {count && <span className="badge">{count}</span>}
      {count > 0 ? <p>{count} unread</p> : <p>All caught up</p>}
    </div>
  );
}
```

**Simulation in plain JavaScript (run):** the same rules in the simulation: false and null vanish, 0 does not.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const Inbox = ({ count, loading }) => loading ? h("p", null, "Loading...")
  : h("div", null, count && h("span", { className: "badge" }, count), count > 0 ? h("p", null, count, " unread") : h("p", null, "All caught up"));
console.log(render(h(Inbox, { count: 2 })));
console.log(render(h(Inbox, { count: 0 })), "<- the stray 0");
console.log(render(h(Inbox, { loading: true })));
console.log(JSON.stringify([render(null), render(false), render(true), render(undefined), render(0), render("")]));
```

**Output:**

```text
<div><span class="badge">2</span><p>2 unread</p></div>
<div>0<p>All caught up</p></div> <- the stray 0
<p>Loading...</p>
["","","","","0",""]
```

**Java equivalent:**

```java
int count = 0; // unread messages
String html = (count > 0 ? "<span class=\"badge\">" + count + "</span>" : "") + (count > 0 ? "<p>" + count + " unread</p>" : "<p>All caught up</p>"); // Java has no truthiness, so no 0 trap
System.out.println(html); // <p>All caught up</p>
```

## 7. Events: pass a function, do not call it
> **In one line:** onClick={handleClick} passes the function; onClick={handleClick()} calls it during render and passes its result; use an arrow to pass arguments.
>
> **Picture:** leaving a phone number versus phoning right now.

Event handlers receive a synthetic event (with `preventDefault()` and `target`), much like a DOM event from Day 1. They are the right place for side effects: sending a request, setting state, navigating. In Java Swing terms, `onClick` is `addActionListener`.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function DeleteButton({ id, onDelete }) {
  return (
    <>
      <button onClick={() => onDelete(id)}>Delete</button>   {/* right: runs on click */}
      <button onClick={onDelete(id)}>Oops</button>          {/* wrong: runs while rendering */}
    </>
  );
}
```

**Simulation in plain JavaScript (run):** the renderer keeps handlers in props; only the "oops" version runs during render.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const calls = [];
const onDelete = (id) => { calls.push(`delete ${id}`); };
const right = h("button", { onClick: () => onDelete(7) }, "Delete");
console.log("after building the right button:", calls);
const wrong = h("button", { onClick: onDelete(7) }, "Oops");
console.log("after building the wrong button:", calls, "and its onClick is", wrong.props.onClick);
right.props.onClick({ preventDefault() {} });
console.log("after a click on the right button:", calls);
```

**Output:**

```text
after building the right button: []
after building the wrong button: [ 'delete 7' ] and its onClick is undefined
after a click on the right button: [ 'delete 7', 'delete 7' ]
```

**Java equivalent:**

```java
List<String> calls = new ArrayList<>(); // side effects
Consumer<Integer> onDelete = id -> calls.add("delete " + id); // the handler
Runnable onClick = () -> onDelete.accept(7); // passing a function: nothing runs yet
System.out.println(calls); onClick.run(); System.out.println(calls); // [] then [delete 7]
```

## 8. State: a component's memory
> **In one line:** useState returns the current value and a setter; calling the setter does not change the variable now, it queues a re-render in which useState returns the new value.
>
> **Picture:** a whiteboard outside the room: the component reads it each time it is called, and the setter writes a note for next time.

A function component runs from the top on every render, so a normal local variable is reset each time. `useState` keeps the value outside the function (React stores it per component instance, in call order, which is why hooks cannot be called conditionally). Within one render, `count` is a constant snapshot; this surprises Java developers who expect a field.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
import { useState } from "react";
function Counter() {
  const [count, setCount] = useState(0);
  return <button onClick={() => setCount(count + 1)}>Clicked {count} times</button>;
}
```

**Simulation in plain JavaScript (run):** the mini runtime keeps state in an array outside the component and re-renders after the batch, as React does.

```js
// mini hooks runtime: state lives outside the component, updates are queued and applied in one batch
let current = null;
const useState = (init) => current.useState(init);
function createRoot(Component, props = {}) {
  const hooks = [], root = { renders: 0, output: null };
  let cursor = 0, scheduled = false;
  const api = {
    useState(init) {
      const k = cursor++;
      if (!(k in hooks)) hooks[k] = { value: typeof init === "function" ? init() : init, queue: [] };
      const hook = hooks[k];
      return [hook.value, (u) => { hook.queue.push(u); if (!scheduled) { scheduled = true; queueMicrotask(flush); } }];
    },
  };
  const draw = () => { cursor = 0; current = api; root.renders++; root.output = Component(props); current = null; };
  function flush() {
    scheduled = false;
    let changed = false;
    for (const hook of hooks) {
      const before = hook.value;
      for (const u of hook.queue) hook.value = typeof u === "function" ? u(hook.value) : u;
      hook.queue = [];
      if (!Object.is(before, hook.value)) changed = true;
    }
    if (changed) draw();
  }
  draw();
  return root;
}
function Counter() {
  const [count, setCount] = useState(0);
  return { text: `Clicked ${count} times`, click: () => { setCount(count + 1); console.log("inside the handler count is still", count); } };
}
const root = createRoot(Counter);
console.log(root.output.text, "renders:", root.renders);
root.output.click();
queueMicrotask(() => {
  console.log(root.output.text, "renders:", root.renders);
  root.output.click();
  queueMicrotask(() => console.log(root.output.text, "renders:", root.renders));
});
```

**Output:**

```text
Clicked 0 times renders: 1
inside the handler count is still 0
Clicked 1 times renders: 2
inside the handler count is still 1
Clicked 2 times renders: 3
```

**Java equivalent:**

```java
static class Counter { private int count; String render() { return "Clicked " + count + " times"; } void click() { count++; } } // a Java field changes at once
static String demo() { Counter c = new Counter(); c.click(); return c.render(); } // Clicked 1 times: no re-render, you call render() yourself
```

## 9. Batching and updater functions
> **In one line:** all setState calls in one event are batched into one re-render; setCount(count + 1) three times adds 1, while setCount(c => c + 1) three times adds 3.
>
> **Picture:** three people writing "make it 1" on the whiteboard versus three people writing "add one".

Because `count` is a snapshot, three `setCount(count + 1)` calls all queue "set to 1". An updater function receives the latest pending value, so updates chain. Use the updater form whenever the new value depends on the old one. Practice problem P4 turns these rules into exact predictions.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Counter() {
  const [count, setCount] = useState(0);
  function plusThreeWrong() { setCount(count + 1); setCount(count + 1); setCount(count + 1); }
  function plusThreeRight() { setCount((c) => c + 1); setCount((c) => c + 1); setCount((c) => c + 1); }
  return <><button onClick={plusThreeWrong}>+3?</button><button onClick={plusThreeRight}>+3</button> {count}</>;
}
```

**Simulation in plain JavaScript (run):** one batch, one re-render, two different results.

```js
// mini hooks runtime: state lives outside the component, updates are queued and applied in one batch
let current = null;
const useState = (init) => current.useState(init);
function createRoot(Component, props = {}) {
  const hooks = [], root = { renders: 0, output: null };
  let cursor = 0, scheduled = false;
  const api = {
    useState(init) {
      const k = cursor++;
      if (!(k in hooks)) hooks[k] = { value: typeof init === "function" ? init() : init, queue: [] };
      const hook = hooks[k];
      return [hook.value, (u) => { hook.queue.push(u); if (!scheduled) { scheduled = true; queueMicrotask(flush); } }];
    },
  };
  const draw = () => { cursor = 0; current = api; root.renders++; root.output = Component(props); current = null; };
  function flush() {
    scheduled = false;
    let changed = false;
    for (const hook of hooks) {
      const before = hook.value;
      for (const u of hook.queue) hook.value = typeof u === "function" ? u(hook.value) : u;
      hook.queue = [];
      if (!Object.is(before, hook.value)) changed = true;
    }
    if (changed) draw();
  }
  draw();
  return root;
}
function Counter() {
  const [count, setCount] = useState(0);
  return {
    count,
    wrong: () => { setCount(count + 1); setCount(count + 1); setCount(count + 1); },
    right: () => { setCount((c) => c + 1); setCount((c) => c + 1); setCount((c) => c + 1); },
  };
}
const root = createRoot(Counter);
root.output.wrong();
queueMicrotask(() => {
  console.log("after wrong +3:", root.output.count, "renders:", root.renders);
  root.output.right();
  queueMicrotask(() => console.log("after right +3:", root.output.count, "renders:", root.renders));
});
```

**Output:**

```text
after wrong +3: 1 renders: 2
after right +3: 4 renders: 3
```

**Java equivalent:**

```java
AtomicInteger count = new AtomicInteger(0); // shared value
int snapshot = count.get(); // what the render saw
count.set(snapshot + 1); count.set(snapshot + 1); count.set(snapshot + 1); // three "set to 1"
count.updateAndGet(c -> c + 1); count.updateAndGet(c -> c + 1); // updater functions chain: like setCount(c => c + 1)
System.out.println(count.get()); // 3
```

## 10. Immutability: never mutate state
> **In one line:** React decides whether to re-render by comparing old and new state with Object.is; mutating an array or object in place keeps the same reference, so nothing updates.
>
> **Picture:** handing in the same exam paper with an answer scribbled over: the teacher sees "already marked" and skips it.

Create new arrays and objects: spread (`[...items, x]`, `{ ...user, name }`), `map`, `filter`, `toSorted`. This is the same discipline as immutable value objects (records, `List.copyOf`) in Java, and it makes change detection a cheap reference comparison instead of a deep comparison.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function TodoList() {
  const [items, setItems] = useState(["write tests"]);
  const addWrong = () => { items.push("deploy"); setItems(items); };       // same array: no re-render
  const addRight = () => setItems([...items, "deploy"]);                  // new array: re-render
  const rename = (i, text) => setItems(items.map((x, j) => (j === i ? text : x)));
  return <ul>{items.map((x) => <li key={x}>{x}</li>)}</ul>;
}
```

**Simulation in plain JavaScript (run):** the runtime bails out when Object.is says nothing changed.

```js
// mini hooks runtime: state lives outside the component, updates are queued and applied in one batch
let current = null;
const useState = (init) => current.useState(init);
function createRoot(Component, props = {}) {
  const hooks = [], root = { renders: 0, output: null };
  let cursor = 0, scheduled = false;
  const api = {
    useState(init) {
      const k = cursor++;
      if (!(k in hooks)) hooks[k] = { value: typeof init === "function" ? init() : init, queue: [] };
      const hook = hooks[k];
      return [hook.value, (u) => { hook.queue.push(u); if (!scheduled) { scheduled = true; queueMicrotask(flush); } }];
    },
  };
  const draw = () => { cursor = 0; current = api; root.renders++; root.output = Component(props); current = null; };
  function flush() {
    scheduled = false;
    let changed = false;
    for (const hook of hooks) {
      const before = hook.value;
      for (const u of hook.queue) hook.value = typeof u === "function" ? u(hook.value) : u;
      hook.queue = [];
      if (!Object.is(before, hook.value)) changed = true;
    }
    if (changed) draw();
  }
  draw();
  return root;
}
function TodoList() {
  const [items, setItems] = useState(["write tests"]);
  return { items, addWrong: () => { items.push("deploy"); setItems(items); }, addRight: () => setItems([...items, "review"]) };
}
const root = createRoot(TodoList);
root.output.addWrong();
queueMicrotask(() => {
  console.log("after mutating: renders", root.renders, "but the array is", root.output.items);
  root.output.addRight();
  queueMicrotask(() => console.log("after a new array: renders", root.renders, root.output.items));
});
```

**Output:**

```text
after mutating: renders 1 but the array is [ 'write tests', 'deploy' ]
after a new array: renders 2 [ 'write tests', 'deploy', 'review' ]
```

**Java equivalent:**

```java
List<String> items = List.of("write tests"); // immutable list
List<String> next = Stream.concat(items.stream(), Stream.of("review")).toList(); // a new list, like [...items, "review"]
System.out.println((items == next) + " " + next); // false [write tests, review]: a cheap reference check detects the change
```

## 11. Rendering and reconciliation (the virtual DOM)
> **In one line:** on every render React builds a new element tree, compares it with the previous one, and applies only the differences to the real DOM.
>
> **Picture:** a proofreader comparing two drafts and sending only the corrections to the printer.

"Virtual DOM" just means the plain objects from section 2. The comparison rules: a different element type replaces the whole subtree; the same type keeps the DOM node and updates changed attributes; children are matched by key. Rendering (calling components) is cheap; touching the real DOM is the expensive part.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
// render 1: <ul><li>Tea</li><li>Coffee</li></ul>
// render 2: <ul><li>Tea</li><li className="hot">Cocoa</li></ul>
// React changes one text node and adds one class; it does not rebuild the list
```

**Simulation in plain JavaScript (run):** a 15-line diff that compares two element trees and lists the DOM operations, following the same rules.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
function diff(a, b, path = "root", ops = []) {
  if (typeof a !== "object" || typeof b !== "object") { if (a !== b) ops.push(`${path}: set text "${b}"`); return ops; }
  if (a.type !== b.type) { ops.push(`${path}: replace <${a.type}> with <${b.type}>`); return ops; }
  const keys = new Set([...Object.keys(a.props), ...Object.keys(b.props)]);
  for (const k of keys) if (k !== "children" && a.props[k] !== b.props[k]) ops.push(`${path}: set ${k}=${b.props[k]}`);
  const n = Math.max(a.props.children.length, b.props.children.length);
  for (let i = 0; i < n; i++) {
    const x = a.props.children[i], y = b.props.children[i];
    if (x === undefined) ops.push(`${path}/${i}: insert`); else if (y === undefined) ops.push(`${path}/${i}: remove`); else diff(x, y, `${path}/${i}`, ops);
  }
  return ops;
}
const v1 = h("ul", null, h("li", null, "Tea"), h("li", null, "Coffee"));
const v2 = h("ul", null, h("li", null, "Tea"), h("li", { className: "hot" }, "Cocoa"));
console.log(diff(v1, v2));
console.log(diff(v1, h("ol", null)));
```

**Output:**

```text
[ 'root/1: set className=hot', 'root/1/0: set text "Cocoa"' ]
[ 'root: replace <ul> with <ol>' ]
```

**Java equivalent:**

```java
record Node(String type, String text) {} // a tiny element
Node before = new Node("li", "Coffee"), after = new Node("li", "Cocoa"); // two renders
System.out.println(before.type().equals(after.type()) ? "update text to " + after.text() : "replace node"); // the same rule: same type means update in place
```

## 12. Keys and the index-key bug
> **In one line:** React attaches component state to keys; with index keys, inserting at the top shifts every item's state to the wrong row.
>
> **Picture:** coat-check tickets numbered by hook position: move one coat and everyone gets the wrong coat back.

The classic symptom: a list of rows with a checkbox or an input; you add an item at the top and the checked state stays on the first row instead of following its item. With `key={item.id}`, state follows the item. Practice problem P3 computes exactly which rows end up checked.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
{items.map((item, i) => <Row key={i} item={item} />)}        // bug when inserting or deleting
{items.map((item) => <Row key={item.id} item={item} />)}     // state follows the item
```

**Simulation in plain JavaScript (run):** state stored by key, before and after inserting an item at the top.

```js
function renderRows(items, keyOf, stateByKey) {
  return items.map((item, i) => `${item.name}:${stateByKey.get(keyOf(item, i)) ? "checked" : "-"}`);
}
for (const [label, keyOf] of [["index keys", (item, i) => i], ["id keys   ", (item) => item.id]]) {
  const state = new Map();
  const before = [{ id: "a", name: "Milk" }, { id: "b", name: "Eggs" }];
  state.set(keyOf(before[0], 0), true);
  const after = [{ id: "c", name: "Bread" }, ...before];
  console.log(label, renderRows(before, keyOf, state), "->", renderRows(after, keyOf, state));
}
```

**Output:**

```text
index keys [ 'Milk:checked', 'Eggs:-' ] -> [ 'Bread:checked', 'Milk:-', 'Eggs:-' ]
id keys    [ 'Milk:checked', 'Eggs:-' ] -> [ 'Bread:-', 'Milk:checked', 'Eggs:-' ]
```

**Java equivalent:**

```java
Map<String, Boolean> checkedById = new HashMap<>(Map.of("a", true)); // state keyed by a stable id
List<String> ids = List.of("c", "a", "b"); // a new item inserted at the top
System.out.println(ids.stream().map(id -> id + ":" + checkedById.getOrDefault(id, false)).toList()); // the check follows item a
```

## 13. Lifting state up and one-way data flow
> **In one line:** when two components need the same data, move the state to their closest common parent and pass the value down as props and a setter callback down as another prop.
>
> **Picture:** one thermostat for the house instead of one per room that disagree.

Data flows down (props), events flow up (callbacks). There is one source of truth for each piece of state; everything else is derived during render (do not copy props into state). This is the same principle as keeping one authoritative table in the database and computing views from it. Practice problem P5 finds the right parent in a component tree.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Filters({ query, onQuery }) { return <input value={query} onChange={(e) => onQuery(e.target.value)} />; }
function Results({ items, query }) { return <ul>{items.filter((x) => x.includes(query)).map((x) => <li key={x}>{x}</li>)}</ul>; }
function SearchPage({ items }) {
  const [query, setQuery] = useState("");        // lifted to the common parent
  return <><Filters query={query} onQuery={setQuery} /><Results items={items} query={query} /></>;
}
```

**Simulation in plain JavaScript (run):** the parent owns the state; the input child reports changes upward; the results child only reads.

```js
// mini hooks runtime: state lives outside the component, updates are queued and applied in one batch
let current = null;
const useState = (init) => current.useState(init);
function createRoot(Component, props = {}) {
  const hooks = [], root = { renders: 0, output: null };
  let cursor = 0, scheduled = false;
  const api = {
    useState(init) {
      const k = cursor++;
      if (!(k in hooks)) hooks[k] = { value: typeof init === "function" ? init() : init, queue: [] };
      const hook = hooks[k];
      return [hook.value, (u) => { hook.queue.push(u); if (!scheduled) { scheduled = true; queueMicrotask(flush); } }];
    },
  };
  const draw = () => { cursor = 0; current = api; root.renders++; root.output = Component(props); current = null; };
  function flush() {
    scheduled = false;
    let changed = false;
    for (const hook of hooks) {
      const before = hook.value;
      for (const u of hook.queue) hook.value = typeof u === "function" ? u(hook.value) : u;
      hook.queue = [];
      if (!Object.is(before, hook.value)) changed = true;
    }
    if (changed) draw();
  }
  draw();
  return root;
}
const Filters = ({ query, onQuery }) => ({ value: query, type: (text) => onQuery(text) });
const Results = ({ items, query }) => items.filter((x) => x.includes(query));
function SearchPage({ items }) {
  const [query, setQuery] = useState("");
  return { filters: Filters({ query, onQuery: setQuery }), results: Results({ items, query }) };
}
const root = createRoot(SearchPage, { items: ["java", "javascript", "python"] });
console.log(root.output.filters.value === "", root.output.results);
root.output.filters.type("script");
queueMicrotask(() => console.log(JSON.stringify(root.output.filters.value), root.output.results));
```

**Output:**

```text
true [ 'java', 'javascript', 'python' ]
"script" [ 'javascript' ]
```

**Java equivalent:**

```java
static class SearchPage { private String query = ""; private final List<String> items = List.of("java", "javascript", "python"); // the single source of truth
    void onQuery(String q) { query = q; } // the callback passed to the input child
    List<String> results() { return items.stream().filter(x -> x.contains(query)).toList(); } } // derived, never stored
```

## 14. Composition instead of inheritance
> **In one line:** build variations by wrapping and passing components (children, render props, slot props), not by extending component classes.
>
> **Picture:** a picture frame that accepts any picture, instead of a new frame class per picture.

React's docs recommend composition over inheritance for UI. A `Card` that renders `children` replaces a `BaseCard` class with subclasses. Pass elements as props for multiple "slots" (`header`, `footer`). Java developers will recognise the decorator and strategy patterns.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Card({ title, footer, children }) {
  return <section className="card"><h2>{title}</h2><div>{children}</div>{footer && <footer>{footer}</footer>}</section>;
}
<Card title="Order #7" footer={<button>Pay</button>}><p>2 items, 450 INR</p></Card>
```

**Simulation in plain JavaScript (run):** children and a footer slot filled by the caller.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const Card = ({ title, footer, children }) => h("section", { className: "card" }, h("h2", null, title), h("div", null, ...children), footer && h("footer", null, footer));
console.log(render(h(Card, { title: "Order #7", footer: h("button", null, "Pay") }, h("p", null, "2 items, 450 INR"))));
console.log(render(h(Card, { title: "Empty" })));
```

**Output:**

```text
<section class="card"><h2>Order #7</h2><div><p>2 items, 450 INR</p></div><footer><button>Pay</button></footer></section>
<section class="card"><h2>Empty</h2><div></div></section>
```

**Java equivalent:**

```java
static String card(String title, String body, Optional<String> footer) { return "<section><h2>" + title + "</h2><div>" + body + "</div>" + footer.map(f -> "<footer>" + f + "</footer>").orElse("") + "</section>"; } // slots as parameters
```

## 15. JSX escapes text: XSS protection by default
> **In one line:** values inside {} are escaped, so user input cannot inject HTML; dangerouslySetInnerHTML turns that off and needs sanitised input.
>
> **Picture:** a printer that prints the letters "<script>" instead of obeying them.

Escaping is why `{comment.text}` is safe even if the text contains `<img onerror=...>`. Risky spots that remain: `dangerouslySetInnerHTML`, `href={userUrl}` with a `javascript:` URL (validate the scheme), and building HTML strings by hand. Thymeleaf's `th:text` (escaped) versus `th:utext` (raw) is the same split.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Comment({ text, html }) {
  return (
    <>
      <p>{text}</p>                                            {/* escaped: safe */}
      <div dangerouslySetInnerHTML={{ __html: html }} />       {/* raw: only with sanitised HTML */}
    </>
  );
}
```

**Simulation in plain JavaScript (run):** the escaping step of the renderer applied to hostile input.

```js
// mini React-like renderer (about 15 lines) so this block runs in plain node
const h = (type, props, ...children) => ({ type, props: { ...props, children: children.flat() } });
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
function render(n) {
  if (n === null || n === undefined || n === false || n === true) return "";
  if (typeof n !== "object") return esc(n);
  if (typeof n.type === "function") return render(n.type(n.props));
  const { children, ...attrs } = n.props;
  const a = Object.entries(attrs).filter(([k, v]) => v !== null && v !== undefined && v !== false && !k.startsWith("on") && k !== "key")
    .map(([k, v]) => ` ${k === "className" ? "class" : k}="${esc(v)}"`).join("");
  return `<${n.type}${a}>${children.map(render).join("")}</${n.type}>`;
}
const attack = '<img src=x onerror="alert(1)">';
console.log(render(h("p", null, attack)));
console.log(render(h("a", { href: '" onmouseover="alert(1)' }, "link")));
const safeScheme = (url) => /^https?:/i.test(url) ? url : "#";
console.log(safeScheme("javascript:alert(1)"), safeScheme("https://example.com"));
```

**Output:**

```text
<p>&lt;img src=x onerror=&quot;alert(1)&quot;&gt;</p>
<a href="&quot; onmouseover=&quot;alert(1)">link</a>
# https://example.com
```

**Java equivalent:**

```java
String attack = "<img src=x onerror=\"alert(1)\">"; // hostile input
String escaped = attack.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); // what th:text and JSX do
System.out.println(escaped); // printed as text, never run
```

## 16. A React project in practice
> **In one line:** a Vite project has index.html, src/main.jsx (or .tsx) that mounts the root component, and one file per component.
>
> **Picture:** the standard Maven layout, for the browser.

With TypeScript (Day 6) components are `.tsx` files and props get an interface. Creating and running a project needs npm and downloads, so the commands are shown, not run (Day 11 covers the tools).

```bash
# not run: needs npm and network downloads
npm create vite@latest shortener-ui -- --template react-ts   # scaffold a React + TypeScript project
cd shortener-ui && npm install && npm run dev                # install, then dev server on http://localhost:5173
```

```text
shortener-ui/
  index.html          <- the single HTML page with <div id="root">
  package.json        <- like pom.xml: dependencies and scripts
  src/main.tsx        <- mounts <App /> into #root
  src/App.tsx         <- the top component
  src/components/LinkCard.tsx
```

```tsx
// not run: needs React 19 and a bundler such as Vite
import { createRoot } from "react-dom/client";
interface LinkCardProps { code: string; url: string; clicks: number }
function LinkCard({ code, url, clicks }: LinkCardProps) {
  return <li><a href={url}>{code}</a> ({clicks} clicks)</li>;
}
function App() {
  const links: LinkCardProps[] = [{ code: "abc", url: "https://example.com", clicks: 3 }];
  return <ul>{links.map((l) => <LinkCard key={l.code} {...l} />)}</ul>;
}
createRoot(document.getElementById("root")!).render(<App />);
```

**Java equivalent:**

```java
// not run: the Spring MVC way renders on the server instead
// @GetMapping("/links") String links(Model model) { model.addAttribute("links", service.all()); return "links"; } // Thymeleaf template links.html
```


## 17. Java habits that bite in React
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Java habit | React reality | Do this instead |
|---|---|---|
| fields change immediately | state is a snapshot per render | read the new value on the next render |
| mutate objects through setters | mutation is invisible to React | create new objects and arrays |
| inheritance for variations | composition is the norm | children and slot props |
| call a method to update the view | React re-renders from state | set state; never touch the DOM directly |
| store derived values in fields | derived state goes stale | compute during render |
| getters and setters on a model | props are read-only | callbacks passed down |
| class per screen | small function components | one component per piece of UI |
| loops in templates | map over arrays | map with a stable key |
| null checks before printing | null and false render nothing, 0 renders | count > 0 and ternaries |
| th:utext for HTML | dangerouslySetInnerHTML | escape by default; sanitise when raw |
| listener objects | pass functions, do not call them | onClick={() => f(id)} |
| one global model | state lives in the closest common parent | lift state only as high as needed |

## 18. Scenarios: what would you do?
> **In one line:** twelve React bugs from real projects.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | Clicking Add does nothing on screen | array mutated with push | setItems([...items, x]) |
| 2 | Counter goes up by 1 after three increments | stale snapshot | updater function c => c + 1 |
| 3 | A stray 0 appears in the header | count && element | count > 0 && element |
| 4 | Checked rows jump after adding an item | index used as key | key = item id |
| 5 | Handler fires on page load | onClick={f()} calls it while rendering | onClick={() => f()} |
| 6 | Warning: each child should have a unique key | missing key in map | add key={id} |
| 7 | Two widgets show different totals | duplicated state | lift state to the common parent |
| 8 | Edited name reverts when the parent re-renders | prop copied into state | derive from props or reset with a key |
| 9 | Rendering hooks in an if crashes | hook order changed | call hooks at the top level only |
| 10 | User comment runs a script | dangerouslySetInnerHTML with raw input | render as text or sanitise |
| 11 | Typing in the input is slow | whole page re-renders on each key | move state down; memo heavy children |
| 12 | Component shows old data after navigation | state kept for the same position | key the component by id |

## 19. Interview questions on today
> **In one line:** common React fundamentals questions.
>
> **Picture:** the React warm-up round.

**Q1. What is JSX?**

<details><summary>Answer</summary>

Syntax that compiles to function calls creating element objects; it is not HTML and not a template language.

</details>

**Q2. Props versus state?**

<details><summary>Answer</summary>

Props are read-only inputs from the parent; state is data the component owns and changes with a setter, which triggers a re-render.

</details>

**Q3. What triggers a re-render?**

<details><summary>Answer</summary>

A state change in the component (compared with Object.is), a re-render of its parent, or a context change.

</details>

**Q4. Why are keys needed?**

<details><summary>Answer</summary>

So React can match list items between renders and keep their state and DOM nodes; they must be stable and unique among siblings.

</details>

**Q5. What is the virtual DOM?**

<details><summary>Answer</summary>

The tree of plain element objects React builds on each render; React compares it with the previous one and applies minimal DOM changes.

</details>

**Q6. Why must state be immutable?**

<details><summary>Answer</summary>

React detects changes by reference; a mutated object is the same reference, so React skips the update and memoised children see stale data.

</details>

**Q7. What does lifting state up mean?**

<details><summary>Answer</summary>

Moving shared state to the closest common ancestor and passing values and callbacks down.

</details>

**Q8. Is setState synchronous?**

<details><summary>Answer</summary>

No; it queues an update and React batches updates in an event into one re-render; the variable in the current render does not change.

</details>

## 20. What to practise next
> **In one line:** solve the Day 7 set, then learn hooks properly.
>
> **Picture:** the components work; next, their lifecycle.

Practice set: [Day 7 practice problems](day-07-practice-problems.md). Previous: [Day 6](day-06-typescript.md). Next: [Day 8: React hooks](day-08-react-hooks.md). Track index: [INDEX](INDEX.md).
