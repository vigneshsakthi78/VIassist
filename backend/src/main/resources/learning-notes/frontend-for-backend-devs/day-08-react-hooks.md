# Frontend Day 8: React Hooks (useState, useEffect, useRef, useMemo, useReducer, useContext, Custom Hooks, Common Bugs)

**Goal:** use hooks correctly and debug the bugs they cause: effects that run too often or never, stale values inside timers, missing cleanups, race conditions when fetching, and infinite render loops. Every hook is shown in JSX, simulated in plain JavaScript that runs, and compared with the Java idea it resembles.

**Facts used today (from official docs, read without saving):**
- **react.dev, Rules of Hooks:** call hooks only at the top level of a component or a custom hook, never inside conditions, loops or nested functions, because React matches hooks by call order; custom hook names start with `use`.
- **react.dev, `useEffect`:** an effect synchronises a component with an external system; it runs after the render is committed; with no dependency array it runs after every render, with `[]` only after mount, and otherwise when a dependency changed (compared with `Object.is`); the cleanup function runs before the effect re-runs and on unmount; in development, Strict Mode runs setup and cleanup one extra time to reveal missing cleanups.
- **react.dev, "You Might Not Need an Effect":** derive values during render instead of syncing them with effects; handle user events in event handlers.
- **react.dev, `useRef`, `useMemo`, `useCallback`, `useReducer`, `useContext`:** a ref holds a mutable value that does not cause re-renders; `useMemo` caches a computed value and `useCallback` caches a function between renders while dependencies are unchanged; `useReducer` moves update logic into a pure reducer function; `useContext` reads the nearest provider's value above the component.

**How this note was verified:** JSX needs React and a bundler, so JSX blocks are marked "not run". Each one has a plain JavaScript simulation, using a 40-line hooks runtime written for this note (a teaching model of the rules above, not React's code), run with node v24.22.1, with the real output pasted below it. Every Java equivalent was compiled with JDK 21.

## 1. What hooks are, and the rules of hooks
> **In one line:** hooks are functions such as useState that let a function component keep data between renders; React stores their values in a list per component and matches them by call order.
>
> **Picture:** numbered lockers: the first hook call always opens locker 1, the second locker 2, so skipping one makes everyone open the wrong locker.

This is why hooks must be called in the same order on every render: no hooks inside `if`, loops or callbacks. The simulation's runtime (copied into each block so it runs alone) shows the list. In Java terms, it is as if a class had no fields and the framework handed back field values by position each time a method ran.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Profile({ showEmail }) {
  const [name, setName] = useState("Asha");          // hook 1
  if (showEmail) {
    const [email, setEmail] = useState("a@x.com");   // wrong: hook 2 exists only sometimes
  }
  const [age, setAge] = useState(30);                // hook 2 or 3: React mixes them up
  return <p>{name} {age}</p>;
}
```

**Simulation in plain JavaScript (run):** the conditional hook shifts every later hook to the wrong slot.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
function Profile({ showEmail }) {
  const [name] = useState("Asha");
  if (showEmail) useState("a@x.com");
  const [age] = useState(30);
  return `${name} is ${age}`;
}
const p = mount(Profile, { showEmail: true });
console.log("first render: ", p.output);
p.update({ showEmail: false });
console.log("second render:", p.output, "<- age read the email slot");
```

**Output:**

```text
first render:  Asha is 30
second render: Asha is a@x.com <- age read the email slot
```

**Java equivalent:**

```java
Object[] slots = { "Asha", "a@x.com", 30 }; // values stored by position, like React's hook list
int next = 0; // the call counter for one render
String name = (String) slots[next++]; Object age = slots[next++]; // skipping the email call reads the wrong slot
System.out.println(name + " is " + age); // Asha is a@x.com
```

## 2. useState in depth: lazy init, updaters and objects
> **In one line:** pass a function to useState for expensive initial values; use updater functions when the new state depends on the old; replace objects instead of mutating them.
>
> **Picture:** a notebook: you write a new page each time instead of erasing the old one.

`useState(expensive())` calls `expensive` on every render (the result is ignored after the first); `useState(() => expensive())` calls it once. For objects, spread the old one: `setForm({ ...form, email })`, or with an updater `setForm((f) => ({ ...f, email }))`. Setting the same value (by `Object.is`) skips the re-render.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
const [items, setItems] = useState(() => JSON.parse(localStorage.getItem("cart") ?? "[]"));  // read once
const [form, setForm] = useState({ name: "", email: "" });
const onEmail = (e) => setForm((f) => ({ ...f, email: e.target.value }));
```

**Simulation in plain JavaScript (run):** counting how often the initialiser runs, and replacing an object.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
let initCalls = 0;
const expensive = () => { initCalls++; return [1, 2, 3]; };
function Eager() { const [v] = useState(expensive()); return v.length; }
function Lazy() { const [v] = useState(() => expensive()); return v.length; }
const e = mount(Eager); e.update(); e.update();
console.log("eager init calls after 3 renders:", initCalls);
initCalls = 0;
const l = mount(Lazy); l.update(); l.update();
console.log("lazy init calls after 3 renders: ", initCalls);
function Form() { const [f, setF] = useState({ name: "Asha", email: "" }); return { f, setEmail: (x) => setF((old) => ({ ...old, email: x })) }; }
const form = mount(Form);
const before = form.output.f;
form.output.setEmail("asha@example.com");
queueMicrotask(() => console.log(form.output.f, "new object:", before !== form.output.f, "old untouched:", before.email === ""));
```

**Output:**

```text
eager init calls after 3 renders: 3
lazy init calls after 3 renders:  1
{ name: 'Asha', email: 'asha@example.com' } new object: true old untouched: true
```

**Java equivalent:**

```java
Supplier<List<Integer>> expensive = () -> List.of(1, 2, 3); // a lazy initialiser, like useState(() => ...)
record Form(String name, String email) { Form withEmail(String e) { return new Form(name, e); } } // "wither" returns a new object
Form f = new Form("Asha", ""); Form g = f.withEmail("asha@example.com"); // like setForm(f => ({ ...f, email }))
System.out.println(g + " " + (f != g)); // a new object; f is unchanged
```

## 3. useEffect: synchronising with the outside world
> **In one line:** an effect runs after React has updated the screen and connects the component to something outside React: a timer, a subscription, the document title, a network request.
>
> **Picture:** a stage manager who adjusts the lights after the actors have taken their places.

Rendering must stay pure (no requests, no timers, no DOM writes); effects are where those go. The order is: render (call the component), commit (update the DOM), then run effects. If an effect only computes something from props or state, it should not be an effect (section 15).

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Title({ unread }) {
  useEffect(() => {
    document.title = unread > 0 ? `(${unread}) Inbox` : "Inbox";
  }, [unread]);
  return <h1>Inbox</h1>;
}
```

**Simulation in plain JavaScript (run):** a fake document object; the log shows that the effect runs after the render.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
const documentStub = { title: "" };
const log = [];
function Title({ unread }) {
  log.push(`render with ${unread}`);
  useEffect(() => { documentStub.title = unread > 0 ? `(${unread}) Inbox` : "Inbox"; log.push(`effect sets title "${documentStub.title}"`); }, [unread]);
  return "<h1>Inbox</h1>";
}
const c = mount(Title, { unread: 0 });
c.update({ unread: 3 });
c.update({ unread: 3 });
console.log(log);
```

**Output:**

```text
[
  'render with 0',
  'effect sets title "Inbox"',
  'render with 3',
  'effect sets title "(3) Inbox"',
  'render with 3'
]
```

**Java equivalent:**

```java
Runnable afterCommit = () -> System.out.println("update the window title"); // an effect is a callback run after the view is updated
String view = "<h1>Inbox</h1>"; // render first
System.out.println(view); afterCommit.run(); // then the side effect, like @TransactionalEventListener(AFTER_COMMIT)
```

## 4. The dependency array
> **In one line:** no array: run after every render; []: run once after mount; [a, b]: run when a or b changed, compared with Object.is.
>
> **Picture:** a smoke alarm: no array is an alarm that rings constantly, [] rings once at installation, [a, b] rings only when that room changes.

Every reactive value used inside the effect (props, state, values computed from them) must be listed; the `react-hooks/exhaustive-deps` lint rule checks this (practice problem P6 builds a tiny version). Objects and functions created during render are new every time, so listing them makes the effect run on every render. Practice problem P1 predicts the run and cleanup log.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
useEffect(() => { console.log("every render"); });
useEffect(() => { console.log("mount only"); }, []);
useEffect(() => { console.log("userId changed"); }, [userId]);
```

**Simulation in plain JavaScript (run):** three effects in one component over three renders.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
const log = [];
function C({ userId, filter }) {
  useEffect(() => { log.push("A every render"); });
  useEffect(() => { log.push("B mount only"); }, []);
  useEffect(() => { log.push(`C userId=${userId}`); }, [userId]);
  useEffect(() => { log.push("D object dep: runs every time"); }, [{ filter }]);
  return null;
}
const c = mount(C, { userId: 1, filter: "all" });
log.push("--");
c.update({ userId: 1, filter: "all" });
log.push("--");
c.update({ userId: 2, filter: "all" });
console.log(log);
```

**Output:**

```text
[
  'A every render',
  'B mount only',
  'C userId=1',
  'D object dep: runs every time',
  '--',
  'A every render',
  'D object dep: runs every time',
  '--',
  'A every render',
  'C userId=2',
  'D object dep: runs every time'
]
```

**Java equivalent:**

```java
Object[] prevDeps = { 1 }, nextDeps = { 2 }; // dependency values from two renders
boolean changed = !Arrays.equals(prevDeps, nextDeps); // React uses Object.is per item, like reference or primitive equality
System.out.println("re-run effect: " + changed); // true
```

## 5. Cleanup: undo what the effect did
> **In one line:** return a function from the effect to stop timers, unsubscribe or abort requests; React calls it before the next run and on unmount.
>
> **Picture:** checking out of a hotel room before checking into the next one.

Without cleanup, every re-run adds another interval or listener, and unmounted components keep receiving events (memory leaks and "state update on unmounted component" bugs). Java's equivalents are `try-with-resources`, `close()` and `@PreDestroy`.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Clock() {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(id);       // cleanup
  }, []);
  return <time>{new Date(now).toLocaleTimeString()}</time>;
}
```

**Simulation in plain JavaScript (run):** a fake event bus; the subscriber count shows the leak without cleanup.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
const bus = { subs: new Set(), on(f) { this.subs.add(f); }, off(f) { this.subs.delete(f); } };
function Leaky({ room }) { useEffect(() => { bus.on(() => room); }, [room]); return null; }
function Clean({ room }) { useEffect(() => { const f = () => room; bus.on(f); return () => bus.off(f); }, [room]); return null; }
for (const C of [Leaky, Clean]) {
  bus.subs.clear();
  const c = mount(C, { room: "a" });
  c.update({ room: "b" }); c.update({ room: "c" });
  const live = bus.subs.size;
  c.unmount();
  console.log(C.name, "subscribers while mounted:", live, "after unmount:", bus.subs.size);
}
```

**Output:**

```text
Leaky subscribers while mounted: 3 after unmount: 3
Clean subscribers while mounted: 1 after unmount: 0
```

**Java equivalent:**

```java
try (ExecutorService timer = Executors.newSingleThreadExecutor()) { // the resource the effect creates
    timer.submit(() -> System.out.println("tick")); // the effect's work
} // close() runs automatically, like the cleanup function
```

## 6. Fetching data in an effect, without race conditions
> **In one line:** when the effect fetches, ignore or abort the response if the dependency changed before it arrived; otherwise a slow old response overwrites the new one.
>
> **Picture:** cancelling the taxi you booked for the old address when you change your plans.

This is Day 5's "latest request wins" inside React. Use an `ignore` flag or an `AbortController` in the cleanup. In real projects a data library (TanStack Query, SWR, or a framework loader) handles caching, deduplication and races; practice problem P4 models such a cache.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function User({ id }) {
  const [user, setUser] = useState(null);
  useEffect(() => {
    const controller = new AbortController();
    fetch(`/api/users/${id}`, { signal: controller.signal })
      .then((r) => r.json())
      .then(setUser)
      .catch((e) => { if (e.name !== "AbortError") throw e; });
    return () => controller.abort();
  }, [id]);
  return <p>{user ? user.name : "Loading..."}</p>;
}
```

**Simulation in plain JavaScript (run):** a fake API where user 1 is slow and user 2 is fast; the id changes from 1 to 2 quickly.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
const latency = { 1: 30, 2: 5 }, names = { 1: "Asha", 2: "Ravi" };
const fakeFetch = (id, signal) => new Promise((resolve, reject) => {
  const t = setTimeout(() => resolve(names[id]), latency[id]);
  signal?.addEventListener("abort", () => { clearTimeout(t); reject(Object.assign(new Error("aborted"), { name: "AbortError" })); });
});
function Naive({ id }) { const [u, setU] = useState(null); useEffect(() => { fakeFetch(id).then(setU); }, [id]); return u; }
function Safe({ id }) {
  const [u, setU] = useState(null);
  useEffect(() => { const c = new AbortController(); fakeFetch(id, c.signal).then(setU).catch(() => {}); return () => c.abort(); }, [id]);
  return u;
}
const naive = mount(Naive, { id: 1 }), safe = mount(Safe, { id: 1 });
setTimeout(() => { naive.update({ id: 2 }); safe.update({ id: 2 }); }, 2);
setTimeout(() => console.log("id is 2; naive shows", naive.output, "| safe shows", safe.output), 50);
```

**Output:**

```text
id is 2; naive shows Asha | safe shows Ravi
```

**Java equivalent:**

```java
AtomicLong generation = new AtomicLong(); // bumped when the id changes
long mine = generation.incrementAndGet(); // this request's generation
CompletableFuture.supplyAsync(() -> "Asha").thenAccept(u -> { if (mine == generation.get()) System.out.println("show " + u); }); // drop stale replies
```

## 7. Strict Mode runs effects twice in development
> **In one line:** in development, React mounts, unmounts and re-mounts every component once, so an effect without proper cleanup shows its bug immediately.
>
> **Picture:** a fire drill: leave the building and come back once, to prove the exits work.

Seeing a request twice in the network tab during development is expected, not a bug in React. The fix is never "use a flag to run once"; it is a cleanup that undoes the effect (or moving the work to an event handler). Production builds run effects once.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
import { StrictMode } from "react";
createRoot(document.getElementById("root")).render(<StrictMode><App /></StrictMode>);
```

**Simulation in plain JavaScript (run):** mount, unmount and mount again, as Strict Mode does, with and without cleanup.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
function strictMount(C, props) { const first = mount(C, props); first.unmount(); return mount(C, props); }
let connections = 0;
function NoCleanup() { useEffect(() => { connections++; }, []); return null; }
function WithCleanup() { useEffect(() => { connections++; return () => connections--; }, []); return null; }
strictMount(NoCleanup, {});
console.log("open connections without cleanup:", connections);
connections = 0;
strictMount(WithCleanup, {});
console.log("open connections with cleanup:   ", connections);
```

**Output:**

```text
open connections without cleanup: 2
open connections with cleanup:    1
```

**Java equivalent:**

```java
AtomicInteger connections = new AtomicInteger(); // open connections
Runnable open = connections::incrementAndGet, close = connections::decrementAndGet; // setup and cleanup
open.run(); close.run(); open.run(); // the Strict Mode sequence: setup, cleanup, setup
System.out.println(connections.get()); // 1: balanced, so the double run is harmless
```

## 8. useRef: a mutable box that does not re-render
> **In one line:** useRef returns the same { current } object on every render; changing current does not trigger a render; it also holds DOM elements.
>
> **Picture:** a sticky note on the back of the component: handy for notes, invisible to the audience.

Use refs for timer ids, the previous value, a flag such as "is mounted", or a DOM node (`<input ref={inputRef}>` then `inputRef.current.focus()`). Do not read or write refs during rendering to decide what to show; that is what state is for. In Java terms, a ref is a private mutable field that the view never looks at.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Search() {
  const inputRef = useRef(null);
  const renders = useRef(0);
  renders.current++;                     // allowed but not shown: does not re-render
  return <><input ref={inputRef} /><button onClick={() => inputRef.current.focus()}>Focus</button></>;
}
```

**Simulation in plain JavaScript (run):** a ref survives renders and changing it causes none.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
function Stopwatch() {
  const [shown, setShown] = useState(0);
  const ticks = useRef(0);
  const prev = useRef(null);
  const before = prev.current;
  prev.current = shown;
  return { shown, before, tick: () => { ticks.current++; }, publish: () => setShown(ticks.current), ticks };
}
const s = mount(Stopwatch);
s.output.tick(); s.output.tick(); s.output.tick();
console.log("ticks", s.output.ticks.current, "renders", s.renders, "shown", s.output.shown);
s.output.publish();
queueMicrotask(() => console.log("after publish: renders", s.renders, "shown", s.output.shown, "previous shown", s.output.before));
```

**Output:**

```text
ticks 3 renders 1 shown 0
after publish: renders 2 shown 3 previous shown 0
```

**Java equivalent:**

```java
static class Stopwatch { private int ticks; private int shown; // ticks is like a ref, shown is like state
    void tick() { ticks++; } // no repaint
    void publish() { shown = ticks; System.out.println("repaint " + shown); } } // explicit repaint
```

## 9. useMemo and useCallback: caching between renders
> **In one line:** useMemo keeps a computed value and useCallback keeps a function until a dependency changes; use them for expensive calculations and for stable props passed to memoised children.
>
> **Picture:** a chef who keeps yesterday's stock if the ingredients have not changed.

Without memoisation, a component recomputes everything and creates new functions on every render; usually that is fine and fast. It matters when (1) the calculation is genuinely slow, or (2) the value is a dependency of an effect or a prop of a `React.memo` child, where a new reference forces work. Compare with a Java cache keyed by the inputs (`computeIfAbsent`). The React Compiler can add this memoisation automatically.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Report({ orders, minTotal }) {
  const big = useMemo(() => orders.filter((o) => o.total >= minTotal), [orders, minTotal]);
  const onSelect = useCallback((id) => console.log("selected", id), []);
  return <OrderTable rows={big} onSelect={onSelect} />;
}
```

**Simulation in plain JavaScript (run):** counting how often the filter runs over four renders.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
let filterRuns = 0;
function Report({ orders, minTotal, theme }) {
  const big = useMemo(() => { filterRuns++; return orders.filter((o) => o.total >= minTotal); }, [orders, minTotal]);
  const onSelect = useMemo(() => (id) => id, []);
  return { big, onSelect, theme };
}
const orders = [{ id: 1, total: 100 }, { id: 2, total: 900 }];
const r = mount(Report, { orders, minTotal: 500, theme: "light" });
const firstHandler = r.output.onSelect;
r.update({ orders, minTotal: 500, theme: "dark" });
r.update({ orders, minTotal: 50, theme: "dark" });
r.update({ orders: [...orders], minTotal: 50, theme: "dark" });
console.log("renders", r.renders, "filter runs", filterRuns, "same handler", firstHandler === r.output.onSelect, r.output.big.map((o) => o.id));
```

**Output:**

```text
renders 4 filter runs 3 same handler true [ 1, 2 ]
```

**Java equivalent:**

```java
Map<List<Object>, List<Integer>> cache = new HashMap<>(); // keyed by the dependency values
List<Integer> big = cache.computeIfAbsent(List.of(500), k -> List.of(2)); // computed once per distinct deps
System.out.println(big + " " + cache.size()); // [2] 1
```

## 10. useReducer: state transitions in one pure function
> **In one line:** useReducer(reducer, initial) gives state and dispatch; the reducer (state, action) => newState holds all update logic, which makes complex state testable.
>
> **Picture:** a vending machine diagram: each button press moves the machine to a defined next state.

Choose `useReducer` when several values change together or the next state depends on the kind of event (loading, success, error). The reducer is a pure function you can unit-test without React, exactly like a Java state machine with a `switch` over sealed event types. Practice problem P2 is a fetch-status reducer.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function reducer(state, action) {
  switch (action.type) {
    case "add": return { ...state, items: [...state.items, action.item] };
    case "remove": return { ...state, items: state.items.filter((i) => i.id !== action.id) };
    case "clear": return { ...state, items: [] };
    default: return state;
  }
}
function Cart() {
  const [state, dispatch] = useReducer(reducer, { items: [] });
  return <button onClick={() => dispatch({ type: "add", item: { id: 1, name: "pen" } })}>Add pen</button>;
}
```

**Simulation in plain JavaScript (run):** the reducer is plain JavaScript, so it runs and can be tested without any runtime.

```js
function reducer(state, action) {
  switch (action.type) {
    case "add": return { ...state, items: [...state.items, action.item] };
    case "remove": return { ...state, items: state.items.filter((i) => i.id !== action.id) };
    case "clear": return { ...state, items: [] };
    default: return state;
  }
}
const actions = [{ type: "add", item: { id: 1, name: "pen" } }, { type: "add", item: { id: 2, name: "ink" } }, { type: "remove", id: 1 }, { type: "typo" }];
const states = actions.reduce((acc, a) => [...acc, reducer(acc.at(-1), a)], [{ items: [] }]);
console.log(states.map((s) => s.items.map((i) => i.name).join(",") || "(empty)"));
console.log("unknown action returns the same object:", states.at(-1) === states.at(-2));
```

**Output:**

```text
[ '(empty)', 'pen', 'pen,ink', 'ink', 'ink' ]
unknown action returns the same object: true
```

**Java equivalent:**

```java
sealed interface CartAction permits AddItem, RemoveItem {} // the action union
record AddItem(String name) implements CartAction {} // one action
record RemoveItem(String name) implements CartAction {} // another
static List<String> reduce(List<String> items, CartAction a) { return switch (a) { case AddItem x -> Stream.concat(items.stream(), Stream.of(x.name())).toList(); case RemoveItem x -> items.stream().filter(i -> !i.equals(x.name())).toList(); }; } // pure reducer
```

## 11. useContext: passing values deep without props
> **In one line:** a context provides a value (theme, current user, locale) to every component below the provider; components read the nearest provider with useContext.
>
> **Picture:** a building's public announcement system: every room hears it without passing notes along the corridor.

Context removes "prop drilling" through components that do not use the value. It is dependency injection for the component tree: the provider is the bean definition, `useContext` is `@Autowired`. When the provider's value changes, every consumer below re-renders (practice problem P3), so keep context values stable (memoise the object) and do not put fast-changing data in one big context.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
const ThemeContext = createContext("light");
function App() {
  return <ThemeContext value="dark"><Toolbar /></ThemeContext>;   // React 19: the context itself is the provider
}
function Toolbar() { return <Button />; }                          // does not mention the theme
function Button() { const theme = useContext(ThemeContext); return <button className={theme}>OK</button>; }
```

**Simulation in plain JavaScript (run):** a provider stack; each component reads the nearest value above it.

```js
function createContext(defaultValue) { return { defaultValue, stack: [] }; }
const useContext = (ctx) => (ctx.stack.length ? ctx.stack.at(-1) : ctx.defaultValue);
function provide(ctx, value, renderChildren) { ctx.stack.push(value); try { return renderChildren(); } finally { ctx.stack.pop(); } }
const Theme = createContext("light");
const Button = () => `<button class="${useContext(Theme)}">OK</button>`;
const Toolbar = () => Button();
console.log(Toolbar());
console.log(provide(Theme, "dark", () => Toolbar() + provide(Theme, "high-contrast", Toolbar)));
console.log(Toolbar(), "<- outside every provider again");
```

**Output:**

```text
<button class="light">OK</button>
<button class="dark">OK</button><button class="high-contrast">OK</button>
<button class="light">OK</button> <- outside every provider again
```

**Java equivalent:**

```java
ThreadLocal<String> theme = ThreadLocal.withInitial(() -> "light"); // the closest Java analogue: an implicit value for everything below
theme.set("dark"); // the provider
System.out.println("<button class=\"" + theme.get() + "\">OK</button>"); // a deep component reads it without parameters
theme.remove(); // leaving the provider
```

## 12. Custom hooks: reuse logic, not state
> **In one line:** a custom hook is a function starting with use that calls other hooks; each component that calls it gets its own independent state.
>
> **Picture:** a recipe shared between kitchens: each kitchen cooks its own pot.

Extract repeated hook logic: `useDebounce`, `useLocalStorage`, `useFetch`, `useOnlineStatus`. Two components calling `useCounter()` do not share a counter (use context or a store for that, Day 9). A custom hook is like a Java helper class you instantiate per component, not a singleton.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function useDebouncedValue(value, delay) {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const id = setTimeout(() => setDebounced(value), delay);
    return () => clearTimeout(id);
  }, [value, delay]);
  return debounced;
}
function SearchBox() {
  const [text, setText] = useState("");
  const query = useDebouncedValue(text, 300);
  // fetch results for query, not for every keystroke
}
```

**Simulation in plain JavaScript (run):** the custom hook in the mini runtime; typing "j", "ja", "jav" quickly yields one debounced value.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
function useDebouncedValue(value, delay) {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => { const id = setTimeout(() => setDebounced(value), delay); return () => clearTimeout(id); }, [value, delay]);
  return debounced;
}
function useCounter() { const [n, setN] = useState(0); return [n, () => setN((x) => x + 1)]; }
const seen = [];
function SearchBox({ text }) { const q = useDebouncedValue(text, 20); seen.push(q); return q; }
const box = mount(SearchBox, { text: "" });
setTimeout(() => box.update({ text: "j" }), 1);
setTimeout(() => box.update({ text: "ja" }), 5);
setTimeout(() => box.update({ text: "jav" }), 9);
setTimeout(() => console.log("debounced values seen:", [...new Set(seen)]), 60);
const a = mount(() => useCounter()), b = mount(() => useCounter());
a.output[1]();
queueMicrotask(() => console.log("two components, independent counters:", a.output[0], b.output[0]));
```

**Output:**

```text
two components, independent counters: 1 0
debounced values seen: [ '', 'jav' ]
```

**Java equivalent:**

```java
static class Counter { int n; int inc() { return ++n; } } // a helper with its own state, one instance per component, like a custom hook
static String demo() { Counter a = new Counter(), b = new Counter(); a.inc(); return a.n + " " + b.n; } // 1 0: not a singleton
```

## 13. Bug: the stale closure in setInterval
> **In one line:** an effect with [] captures the values from the first render forever, so an interval that reads count keeps seeing 0.
>
> **Picture:** a photo of the scoreboard taken at kick-off, consulted for the whole match.

Symptom: a counter that goes from 0 to 1 and stops. Fixes: use an updater (`setCount((c) => c + 1)`), list `count` as a dependency (the interval is recreated each time), or keep the latest value in a ref. Java lambdas cannot capture changing locals at all (effectively final rule), which hides this class of bug.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Ticker() {
  const [count, setCount] = useState(0);
  useEffect(() => {
    const id = setInterval(() => setCount(count + 1), 1000);   // bug: count is always 0 here
    return () => clearInterval(id);
  }, []);
  return <p>{count}</p>;
}
```

**Simulation in plain JavaScript (run):** five ticks of a 5 ms interval with the buggy and the fixed version.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
function Stale() {
  const [count, setCount] = useState(0);
  useEffect(() => { const id = setInterval(() => setCount(count + 1), 5); return () => clearInterval(id); }, []);
  return count;
}
function Fixed() {
  const [count, setCount] = useState(0);
  useEffect(() => { const id = setInterval(() => setCount((c) => c + 1), 5); return () => clearInterval(id); }, []);
  return count;
}
const s = mount(Stale), f = mount(Fixed);
setTimeout(() => { console.log("after about 5 ticks: stale", s.output, "| fixed >= 4:", f.output >= 4); s.unmount(); f.unmount(); }, 28);
```

**Output:**

```text
after about 5 ticks: stale 1 | fixed >= 4: true
```

**Java equivalent:**

```java
AtomicInteger count = new AtomicInteger(); // shared, always current
ScheduledExecutorService ses = Executors.newSingleThreadScheduledExecutor(); // timer
ScheduledFuture<?> job = ses.scheduleAtFixedRate(count::incrementAndGet, 0, 5, TimeUnit.MILLISECONDS); // reads the live value, like an updater function
job.cancel(false); ses.shutdown(); // cleanup
```

## 14. Bug: the infinite render loop
> **In one line:** setting state inside an effect that depends on that state, or listing an object created during render as a dependency, makes the effect run, set state, render, and run again forever.
>
> **Picture:** a thermostat that turns on the heating because the heating turned on.

Typical causes: `useEffect(() => setData({...}))` with no array; `useEffect(..., [options])` where `options = { page }` is created each render; `setCount(count + 1)` inside an effect depending on `count`. Fixes: correct dependencies, depend on primitives (`page` not `{ page }`), memoise objects, or compute the value during render.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
function Results({ page }) {
  const [rows, setRows] = useState([]);
  const options = { page, size: 20 };                  // new object every render
  useEffect(() => {
    fetchRows(options).then(setRows);                 // setRows gives a new array: render again
  }, [options]);                                      // options always "changed": loop
}
```

**Simulation in plain JavaScript (run):** the runtime stops after 6 renders so the loop is visible but finite.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
let renders = 0;
function Loop({ page }) {
  renders++;
  const [rows, setRows] = useState([]);
  const options = { page, size: 20 };
  useEffect(() => { if (renders < 6) setRows([options.page]); }, [options]);
  return rows;
}
function NoLoop({ page }) {
  const [rows, setRows] = useState([]);
  useEffect(() => { setRows([page]); }, [page]);
  return rows;
}
const loop = mount(Loop, { page: 1 }), ok = mount(NoLoop, { page: 1 });
setTimeout(() => console.log("object dependency renders:", loop.renders, "(capped) | primitive dependency renders:", ok.renders), 20);
```

**Output:**

```text
object dependency renders: 6 (capped) | primitive dependency renders: 2
```

**Java equivalent:**

```java
Object first = new Object(), second = new Object(); // two renders each create an options object
System.out.println(first == second); // false: a new reference every time, so a reference comparison always says "changed"
```

## 15. You might not need an effect
> **In one line:** values that can be computed from props or state should be computed during render; responses to user actions belong in event handlers, not effects.
>
> **Picture:** writing the total at the bottom of the bill as you add lines, instead of hiring someone to watch the bill and rewrite the total.

Effects that copy state into other state cause an extra render with stale values in between, and they get out of sync. The React docs list common cases: filtering a list (compute it), resetting state when a prop changes (use a `key`), sending a request after a button click (do it in the click handler). Java analogy: a getter that computes `total()` instead of a field updated by a listener.

**React (JSX):**

```jsx
// not run: needs React 19 and a bundler such as Vite
// avoid
const [fullName, setFullName] = useState("");
useEffect(() => setFullName(first + " " + last), [first, last]);
// prefer
const fullName = first + " " + last;
```

**Simulation in plain JavaScript (run):** the effect version renders twice and shows a stale value in between.

```js
// mini hooks runtime (state, effect, ref, memo) so this block runs in plain node; a teaching model, not React itself
let cur = null;
const useState = (i) => cur.state(i), useEffect = (f, d) => cur.effect(f, d), useRef = (v) => cur.ref(v), useMemo = (f, d) => cur.memo(f, d);
const same = (a, b) => a !== undefined && b !== undefined && a.length === b.length && a.every((x, i) => Object.is(x, b[i]));
function mount(Component, props = {}) {
  const hooks = [], self = { renders: 0, output: null, props };
  let k = 0, pending = [], scheduled = false;
  const api = {
    state(init) {
      const i = k++;
      if (!(i in hooks)) hooks[i] = { v: typeof init === "function" ? init() : init };
      const hk = hooks[i];
      return [hk.v, (u) => {
        const nv = typeof u === "function" ? u(hk.v) : u;
        if (Object.is(nv, hk.v)) return;
        hk.v = nv;
        if (!scheduled) { scheduled = true; queueMicrotask(() => { scheduled = false; self.update(); }); }
      }];
    },
    effect(fn, deps) {
      const i = k++, old = hooks[i];
      if (old && same(old.deps, deps)) return;
      hooks[i] = { deps, cleanup: old?.cleanup };
      pending.push(() => { hooks[i].cleanup?.(); const c = fn(); hooks[i].cleanup = typeof c === "function" ? c : undefined; });
    },
    ref(init) { const i = k++; if (!(i in hooks)) hooks[i] = { current: init }; return hooks[i]; },
    memo(fn, deps) { const i = k++, old = hooks[i]; if (old && same(old.deps, deps)) return old.v; hooks[i] = { deps, v: fn() }; return hooks[i].v; },
  };
  self.update = (newProps) => {
    if (newProps) self.props = newProps;
    k = 0; pending = []; cur = api; self.renders++;
    self.output = Component(self.props);
    cur = null;
    const run = pending; pending = []; run.forEach((f) => f());
  };
  self.unmount = () => hooks.forEach((hk) => hk?.cleanup?.());
  self.update();
  return self;
}
const shown = [];
function WithEffect({ first, last }) {
  const [full, setFull] = useState("");
  useEffect(() => { setFull(first + " " + last); }, [first, last]);
  shown.push(`effect version shows "${full}"`);
  return full;
}
function Derived({ first, last }) { const full = first + " " + last; shown.push(`derived version shows "${full}"`); return full; }
mount(WithEffect, { first: "Asha", last: "Rao" });
mount(Derived, { first: "Asha", last: "Rao" });
queueMicrotask(() => console.log(shown));
```

**Output:**

```text
[
  'effect version shows ""',
  'derived version shows "Asha Rao"',
  'effect version shows "Asha Rao"'
]
```

**Java equivalent:**

```java
record Person(String first, String last) { String fullName() { return first + " " + last; } } // derived, never stored
System.out.println(new Person("Asha", "Rao").fullName()); // always in sync
```

## 16. Testing hooks and components
> **In one line:** React Testing Library renders components and finds elements by role and text, the way users do; renderHook tests a custom hook alone.
>
> **Picture:** testing a car by driving it, not by inspecting the engine bolts.

Day 11 sets up the tools; this is what a test looks like (shown, not run, because it needs npm packages):

```jsx
// not run: needs React 19 and a bundler such as Vite
import { render, screen, renderHook, act } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
test("counter increments", async () => {
  render(<Counter />);
  await userEvent.click(screen.getByRole("button", { name: /clicked 0 times/i }));
  expect(screen.getByRole("button")).toHaveTextContent("Clicked 1 times");
});
test("useCounter", () => {
  const { result } = renderHook(() => useCounter());
  act(() => result.current[1]());
  expect(result.current[0]).toBe(1);
});
```

**Java equivalent:**

```java
// not run: the same idea with JUnit 5 and a pure function under test
// @Test void reducerAddsItem() { assertEquals(List.of("pen"), reduce(List.of(), new AddItem("pen"))); }
```


## 17. Java habits that bite with hooks
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Java habit | React hooks reality | Do this instead |
|---|---|---|
| fields hold the latest value | closures hold the value of their render | updaters, deps or refs |
| init code in a constructor | the component body runs every render | lazy useState or an effect with [] |
| @PreDestroy for cleanup | cleanup is returned from the effect | return a function from every effect that subscribes |
| listeners update fields | effects that copy state go stale | derive during render |
| call order does not matter | hooks are matched by call order | hooks at the top level only |
| singletons for shared logic | custom hooks give each caller its own state | context or a store to share state |
| equals for change detection | Object.is on dependencies | primitive deps or memoised objects |
| caches everywhere | useMemo has a cost too | memoise only slow or reference-sensitive values |
| @Autowired dependencies | useContext reads the nearest provider | keep context values stable |
| run once means run once | Strict Mode runs effects twice in dev | write symmetric cleanups |
| fire a request when data is needed | effects can race | abort in cleanup or use a data library |
| state machine classes | useReducer with a pure reducer | test the reducer like any function |

## 18. Scenarios: what would you do?
> **In one line:** twelve hook bugs from real projects.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | Counter stops at 1 | stale closure in an interval | updater function |
| 2 | Browser tab freezes on a page | effect sets state with object deps | primitive deps or useMemo |
| 3 | Two requests per page load in dev | Strict Mode double effect | expected; make cleanup abort |
| 4 | Old user shown after switching quickly | fetch race in effect | AbortController in cleanup |
| 5 | Memory keeps growing on a dashboard | interval without cleanup | clearInterval in cleanup |
| 6 | Rendered fewer hooks than expected error | hook inside a condition | move hooks to the top |
| 7 | Search fires on every keystroke | no debounce | useDebouncedValue |
| 8 | Memo child still re-renders | inline function prop | useCallback |
| 9 | Whole app re-renders on each keypress | fast-changing value in a big context | split context or move state down |
| 10 | Form shows old values for a new record | state initialised from props once | key the form by record id |
| 11 | Total flickers wrong for one frame | derived value synced by effect | compute during render |
| 12 | Lint warns about missing dependency | reactive value not listed | add it, or move the value out |

## 19. Interview questions on today
> **In one line:** the hooks questions every React round asks.
>
> **Picture:** the hooks round.

**Q1. What are the rules of hooks?**

<details><summary>Answer</summary>

Call hooks only at the top level of components or custom hooks, in the same order every render; never in conditions, loops or callbacks.

</details>

**Q2. When does useEffect run?**

<details><summary>Answer</summary>

After the render is committed: after every render without a dependency array, once with [], or when a dependency changes by Object.is.

</details>

**Q3. What is the cleanup function for?**

<details><summary>Answer</summary>

Undoing the effect (unsubscribe, clear timers, abort requests) before the next run and on unmount.

</details>

**Q4. useMemo versus useCallback?**

<details><summary>Answer</summary>

useMemo caches a computed value; useCallback caches a function; both keep the old result while dependencies are unchanged.

</details>

**Q5. useRef versus useState?**

<details><summary>Answer</summary>

Both persist between renders; changing state re-renders, changing ref.current does not.

</details>

**Q6. What is a stale closure?**

<details><summary>Answer</summary>

A callback that captured values from an old render, such as an interval created with [] that keeps reading the first count.

</details>

**Q7. When use useReducer?**

<details><summary>Answer</summary>

When state has several related parts or transitions depend on the event type; the reducer is pure and testable.

</details>

**Q8. Why does my effect run twice?**

<details><summary>Answer</summary>

Strict Mode in development mounts, unmounts and mounts again to check cleanups; production runs it once.

</details>

## 20. What to practise next
> **In one line:** solve the Day 8 set, then forms, routing and app-wide state.
>
> **Picture:** the parts move; next, the whole app.

Practice set: [Day 8 practice problems](day-08-practice-problems.md). Previous: [Day 7](day-07-react-fundamentals.md). Next: [Day 9: forms, routing and state management](day-09-forms-routing-state.md). Track index: [INDEX](INDEX.md).
