# Fullstack Roadmap Day R30 (optional): React Performance and Architecture (Re-renders, memo, the React Compiler, React.lazy and Suspense, Transitions, List Virtualization, Profiler, Feature Folders and a Shared UI Kit)

**Goal:** if a role asks for React instead of Angular, be able to explain **why React re-renders**, make a slow screen fast with the right tool (and prove it with numbers), split bundles, virtualize long lists, and organize a large React codebase. Every idea is mapped to the Angular version you already know.

**Plan position:** optional track (R30). Do it only if you also target React roles; Angular stays your main framework. Builds on R16 (TypeScript), R18 (Angular change detection and signals), R27 (architecture) and R28 (Angular performance).

**How this note was verified:** run on the box with **React 19.3.1 / react-dom 19.3.1**, **react-window 2.5.5**, **babel-plugin-react-compiler 1.0.0**, **Vite 8.4.2**, **Vitest 5.1.2 + jsdom 31.0.1 + Testing Library 16.3.3**, TypeScript via `tsx` 4.23.15, node v24.22.1:
- render counts with real `react-dom/client` in jsdom, driven by `act()`;
- the React Compiler applied to the same source with Babel, and its compiled output;
- real `vite build` outputs (eager vs `React.lazy`);
- real `vitest run`, including a failing planted bug.

**Not run (no browser):** the React DevTools Profiler UI, Chrome performance traces, Lighthouse/Web Vitals, real scrolling. Those parts say **from memory, not run on the box**. Render counts below come from development builds without `<StrictMode>`. In dev, StrictMode renders components **twice** on purpose to catch impure code.

---

## 1. Why React re-renders (and how it differs from Angular)
> **In one line:** when a component's state changes, React calls that component function again **and, by default, every child under it**, builds a new virtual tree, compares it with the old one, and touches the DOM only where something changed.
>
> **Picture:** a manager (parent) who, every time anything changes on their desk, asks every person in their team (children) to redo their report from scratch, even if nothing in their part changed. The final printout (DOM) only changes where the reports differ, but the redoing (rendering) costs time.

**New terms:**
- **Render**: calling a component function to get JSX. It's cheap per component, expensive when thousands run or one does heavy work.
- **Commit**: applying the differences to the DOM.
- **Reconciliation**: comparing the new element tree with the old one (keys decide identity in lists, like Angular's `track`).
- **Props / state / context**: inputs from the parent / the component's own data / values shared down the tree. A change in any of them re-renders the component.
- **Referential equality**: `{}` !== `{}` and `() => {}` !== `() => {}`; a new object or function each render looks like a changed prop.
- **`memo(Component)`**: skip re-rendering a child when all props are shallow-equal (`Object.is` per prop).
- **`useMemo(fn, deps)` / `useCallback(fn, deps)`**: keep the same computed value / function between renders until a dependency changes.

**Angular mapping:**
| React | Angular (R18) |
|---|---|
| re-render the component and its children on state change | change detection checks components (OnPush: only when inputs/signals/events change) |
| `memo(Child)` | `ChangeDetectionStrategy.OnPush` (the v22 default) |
| `useMemo` | `computed()` / pure pipe |
| `useCallback` | not needed (methods are stable on the class instance) |
| `key` in lists | `track` in `@for` |
| context | DI services (providedIn / component providers) |
| React Compiler (auto-memo) | signals give fine-grained updates without manual memo |

## 2. Measuring re-renders (real)
> **In one line:** count renders before optimizing: the `<Profiler>` component (or React DevTools' Profiler tab) reports each commit and its duration; in tests a render counter works too.

```tsx
import { $ } from './dom.ts';
import { Profiler, memo, useCallback, useMemo, useState, createContext, useContext, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { act } from 'react';

const vessels = Array.from({ length: 2000 }, (_, i) => ({ id: i, name: `VESSEL ${i}`, teu: (i * 7919) % 24000 }));
const counts: Record<string, number> = {};
const hit = (k: string) => (counts[k] = (counts[k] ?? 0) + 1);
let filterRuns = 0;

// ----- 1) a search box above a big list: what re-renders when you type? -----
function VesselList({ items, onPick }: { items: typeof vessels; onPick: (id: number) => void }) {
  hit('list');
  return <ul>{items.slice(0, 50).map((v) => <li key={v.id} onClick={() => onPick(v.id)}>{v.name}</li>)}</ul>;
}
const MemoList = memo(VesselList);                     // skip re-render when props are shallow-equal

function Page({ variant }: { variant: 'naive' | 'memo-only' | 'memo+hooks' }) {
  const [note, setNote] = useState('');                // unrelated state: a notes field
  const [minTeu] = useState(10000);
  const big = variant === 'memo+hooks'
    ? useMemo(() => { filterRuns++; return vessels.filter((v) => v.teu >= minTeu); }, [minTeu])   // recompute only when minTeu changes
    : (filterRuns++, vessels.filter((v) => v.teu >= minTeu));
  const pick = variant === 'memo+hooks' ? useCallback((id: number) => console.log('picked', id), []) : (id: number) => console.log('picked', id);
  const List = variant === 'naive' ? VesselList : MemoList;
  return <div><input id="note" value={note} onChange={(e) => setNote(e.target.value)} /><List items={big} onPick={pick} /></div>;
}

async function type(text: string) {
  const input = $('#note') as HTMLInputElement;
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')!.set!;
  for (const ch of text) await act(async () => { setter.call(input, input.value + ch); input.dispatchEvent(new window.Event('input', { bubbles: true })); });
}

console.log('1) typing 5 characters into a field above a 2,000-item list');
for (const variant of ['naive', 'memo-only', 'memo+hooks'] as const) {
  counts.list = 0; filterRuns = 0;
  const host = document.createElement('div'); document.body.append(host);
  const root = createRoot(host);
  let commits = 0;
  await act(async () => root.render(<Profiler id="page" onRender={() => commits++}><Page variant={variant} /></Profiler>));
  const afterMount = { list: counts.list, filter: filterRuns };
  await type('hello');
  console.log(`   ${variant.padEnd(10)} -> list renders: ${counts.list - afterMount.list} | filter runs: ${filterRuns - afterMount.filter} | Profiler commits: ${commits - 1}`);
  await act(async () => root.unmount()); host.remove();
}

// ----- 2) one big context vs split contexts -----
type Shop = { user: string; cartCount: number; setCart: (n: number) => void };
const BigCtx = createContext<Shop>(null!);
const UserCtx = createContext('');
const CartCtx = createContext<{ cartCount: number; setCart: (n: number) => void }>(null!);

const UserBadgeBig = memo(() => { hit('badge-big'); return <span>{useContext(BigCtx).user}</span>; });
const CartBig = memo(() => { const c = useContext(BigCtx); hit('cart-big'); return <button id="add-big" onClick={() => c.setCart(c.cartCount + 1)}>{c.cartCount}</button>; });
const UserBadgeSplit = memo(() => { hit('badge-split'); return <span>{useContext(UserCtx)}</span>; });
const CartSplit = memo(() => { const c = useContext(CartCtx); hit('cart-split'); return <button id="add-split" onClick={() => c.setCart(c.cartCount + 1)}>{c.cartCount}</button>; });

function BigProvider({ children }: { children: ReactNode }) {
  const [cartCount, setCart] = useState(0);
  return <BigCtx.Provider value={{ user: 'vicky', cartCount, setCart }}>{children}</BigCtx.Provider>;
}
function SplitProvider({ children }: { children: ReactNode }) {
  const [cartCount, setCart] = useState(0);
  const cart = useMemo(() => ({ cartCount, setCart }), [cartCount]);
  return <UserCtx.Provider value="vicky"><CartCtx.Provider value={cart}>{children}</CartCtx.Provider></UserCtx.Provider>;
}
const host2 = document.createElement('div'); document.body.append(host2);
const root2 = createRoot(host2);
await act(async () => root2.render(<><BigProvider><UserBadgeBig /><CartBig /></BigProvider><SplitProvider><UserBadgeSplit /><CartSplit /></SplitProvider></>));
for (const k of Object.keys(counts)) counts[k] = 0;
for (let i = 0; i < 3; i++) { await act(async () => ($('#add-big') as HTMLButtonElement).click()); await act(async () => ($('#add-split') as HTMLButtonElement).click()); }
console.log('\n2) clicking "add to cart" 3 times: who re-renders?');
console.log(`   one big context  -> cart: ${counts['cart-big']}, user badge: ${counts['badge-big']} (re-rendered for nothing)`);
console.log(`   split contexts   -> cart: ${counts['cart-split']}, user badge: ${counts['badge-split']}`);
console.log(`   cart labels: big=${$('#add-big').textContent} split=${$('#add-split').textContent}`);
await act(async () => root2.unmount());
```

**Real output:**

```text
1) typing 5 characters into a field above a 2,000-item list
   naive      -> list renders: 5 | filter runs: 5 | Profiler commits: 5
   memo-only  -> list renders: 5 | filter runs: 5 | Profiler commits: 5
   memo+hooks -> list renders: 0 | filter runs: 0 | Profiler commits: 5

2) clicking "add to cart" 3 times: who re-renders?
   one big context  -> cart: 3, user badge: 3 (re-rendered for nothing)
   split contexts   -> cart: 3, user badge: 0
   cart labels: big=3 split=3
```

**Dry run of part 1 (typing 5 characters into a notes field):**
1. **naive:** each keystroke re-renders `Page`, which re-runs the 2,000-item filter **and** re-renders the list: 5 and 5.
2. **memo-only:** wrapping the list in `memo` changed **nothing** (still 5 renders). `filter()` returns a **new array** and the inline arrow is a **new function** on every render, so the shallow prop check sees "changed" every time. This is the most common React performance mistake: `memo` without stable props is wasted.
3. **memo + `useMemo` + `useCallback`:** the array and the callback keep their identity, so `memo` skips the list: **0 list renders, 0 filter runs**. The page itself still commits 5 times (the input must update).

**Part 2 (context):** one context object `{user, cartCount, setCart}` is a **new object** on every provider render, so every consumer re-renders, even the user badge that only reads `user` (3 wasted renders). Splitting it into `UserCtx` and `CartCtx` (and memoizing the cart value) re-renders only the cart. Rule: split contexts by how often they change; or use a store with **selectors** (Zustand, Redux Toolkit) so components subscribe to slices.

**The Profiler API:** `<Profiler id onRender={(id, phase, actualDuration, baseDuration, startTime, commitTime) => ...}>` works in production builds only with the profiling build of react-dom. The DevTools Profiler tab shows a flame chart per commit and "why did this render?" (from memory, not run on the box).

## 3. The React Compiler: automatic memoization (real)
> **In one line:** React Compiler 1.0 is a Babel plugin that rewrites your components at build time to cache values, callbacks and JSX automatically, so plain code gets the `memo`/`useMemo`/`useCallback` benefits; it only compiles components that follow the Rules of React.

The plain source (no manual memoization), compiled twice:

```tsx
// Plain code: no memo, no useMemo, no useCallback. Compiled twice: as-is, and with the React Compiler.
import { Profiler, useState } from 'react';
import { filterBig, onListCommit } from './b_helpers.ts';     // filterBig counts its calls (outside the component)

const vessels = Array.from({ length: 2000 }, (_, i) => ({ id: i, name: `VESSEL ${i}`, teu: (i * 7919) % 24000 }));
type Vessel = (typeof vessels)[number];

function VesselList({ items, onPick }: { items: Vessel[]; onPick: (id: number) => void }) {
  return <ul>{items.slice(0, 50).map((v) => <li key={v.id} onClick={() => onPick(v.id)}>{v.name}</li>)}</ul>;
}
export function Page() {
  const [note, setNote] = useState('');
  const [minTeu] = useState(10000);
  const big = filterBig(vessels, minTeu);
  const pick = (id: number) => console.log('picked', id);
  return (
    <div>
      <input id="note" value={note} onChange={(e) => setNote(e.target.value)} />
      <Profiler id="list" onRender={onListCommit}><VesselList items={big} onPick={pick} /></Profiler>
    </div>
  );
}
```

**Compiler log (real):**

```text
b_compiler_src.tsx: CompileSuccess VesselList
b_compiler_src.tsx: CompileSuccess Page
b_compiler_bad.tsx: CompileError - This value cannot be modified
b_compiler_bad.tsx: CompileError - This value cannot be modified
```

**Typing 5 characters (real):**

```text
typing 5 characters (same source, no manual memoization)
   without compiler   -> filterBig calls: 5 | list subtree commits (Profiler): 5 | input shows "hello"
   React Compiler 1.0 -> filterBig calls: 0 | list subtree commits (Profiler): 0 | input shows "hello"
```

**What the compiler generated for `Page` (real output, excerpt):**

```js
export function Page() {
  const $ = _c(10);
  const [note, setNote] = useState("");
  const [minTeu] = useState(10000);
  let t0;
  if ($[0] !== minTeu) {
    t0 = filterBig(vessels, minTeu);
    $[0] = minTeu;
    $[1] = t0;
  } else {
    t0 = $[1];
  }
  const big = t0;
  const pick = _temp;
  let t1;
  if ($[2] === Symbol.for("react.memo_cache_sentinel")) {
    t1 = e => setNote(e.target.value);
    $[2] = t1;
  } else {
    t1 = $[2];
  }
  let t2;
  if ($[3] !== note) {
    t2 = /*#__PURE__*/_jsxDEV("input", {
      id: "note",
      value: note,
      onChange: t1
    }, void 0, false);
    $[3] = note;
    $[4] = t2;
  } else {
    t2 = $[4];
  }
  let t3;
  if ($[5] !== big) {
    t3 = /*#__PURE__*/_jsxDEV(Profiler, {
      id: "list",
      onRender: onListCommit,
      children: /*#__PURE__*/_jsxDEV(VesselList, {
        items: big,
        onPick: pick
      }, void 0, false)
    }, void 0, false);
    $[5] = big;
    $[6] = t3;
  } else {
    t3 = $[6];
  }
  let t4;
  if ($[7] !== t2 || $[8] !== t3) {
    t4 = /*#__PURE__*/_jsxDEV("div", {
      children: [t2, t3]
    }, void 0, true);
    $[7] = t2;
    $[8] = t3;
    $[9] = t4;
  } else {
    t4 = $[9];
  }
  return t4;
}
```

**Reading it:** `_c(10)` allocates a 10-slot cache for this component instance. Each value is recomputed only if its inputs changed (`if ($[0] !== minTeu)`), the event handler is created once (sentinel check), and the `<VesselList>` element itself is cached while `big` is the same. React sees **the same element object** as last time and skips that subtree. So the plain code got **0** filter calls and **0** list commits, the same as the hand-tuned version in §2. `pick` became `_temp`: a function that uses nothing from the component was hoisted out entirely.

**When the compiler refuses (real):** my first test version counted renders by writing to a module variable inside the component (`stats.list++`). The compiler reported `CompileError - This value cannot be modified` for both components and **left them uncompiled** (0 cache slots in the output). It does this silently unless you log or lint: side effects during render break the Rules of React, and the compiler won't optimize code it can't prove safe. Use `eslint-plugin-react-hooks` (its compiler rules) to see these in the editor (from memory, not run on the box). It also **assumes functions you call during render are pure**: `filterBig` counted its own calls, and the compiler memoized it by its arguments.

**Practical advice (2026):** enable the compiler in new projects (`babel-plugin-react-compiler` via the Vite React plugin's Babel option, or Next.js `reactCompiler: true`); keep manual `memo`/`useMemo` for code that can't be compiled or for libraries; still fix architecture problems (giant contexts, huge lists), which no compiler solves.

## 4. Code splitting: `React.lazy` + `Suspense` (real)
> **In one line:** `lazy(() => import('./ReportsPage'))` makes the bundler put that page in its own file, downloaded the first time it renders; `<Suspense fallback>` shows something while it downloads; an error boundary handles a failed download.
>
> **Picture:** the same as Angular's `loadComponent` (R28): pack the ski suit in the hold, not in the cabin bag.

**Real builds of the same app** (a Reports page that imports a 1.1 MB data module standing in for a chart library):

```tsx
import { lazy, Suspense, useState } from 'react';
import { CatalogPage } from './features/catalog';
const ReportsPage = lazy(() => import('./features/reports/ReportsPage'));   // LAZY: own chunk, loaded on first render
export function App() {
  const [page, setPage] = useState<'catalog' | 'reports'>('catalog');
  return <main><nav><button onClick={() => setPage('catalog')}>Catalog</button><button onClick={() => setPage('reports')}>Reports</button></nav>
    <Suspense fallback={<p>Loading...</p>}>{page === 'catalog' ? <CatalogPage /> : <ReportsPage />}</Suspense></main>;
}
```

```text
$ npx vite build   # App.tsx = eager import
vite v8.4.2 building client environment for production...
transforming...
✓ 21 modules transformed.
rendering chunks...
computing gzip size...
dist/index.html                    0.20 kB │ gzip:   0.17 kB
dist/assets/index-Cw-I2Hb_.js  1,324.15 kB │ gzip: 303.31 kB

[plugin builtin:vite-reporter] 
(!) Some chunks are larger than 500 kB after minification. Consider:
- Using dynamic import() to code-split the application
- Use build.rolldownOptions.output.codeSplitting to improve chunking: https://rolldown.rs/reference/OutputOptions.codeSplitting
- Adjust chunk size limit for this warning via build.chunkSizeWarningLimit.
✓ built in 189ms
exit 0
```

```text
$ npx vite build   # App.tsx = React.lazy
vite v8.4.2 building client environment for production...
transforming...
✓ 22 modules transformed.
rendering chunks...
computing gzip size...
dist/index.html                          0.20 kB │ gzip:   0.17 kB
dist/assets/index-B3W2ngLa.js          221.42 kB │ gzip:  69.38 kB
dist/assets/ReportsPage-D1OKbWOF.js  1,104.67 kB │ gzip: 234.43 kB

[plugin builtin:vite-reporter] 
(!) Some chunks are larger than 500 kB after minification. Consider:
- Using dynamic import() to code-split the application
- Use build.rolldownOptions.output.codeSplitting to improve chunking: https://rolldown.rs/reference/OutputOptions.codeSplitting
- Adjust chunk size limit for this warning via build.chunkSizeWarningLimit.
✓ built in 136ms
exit 0
```

**What the builds show:** eager: one **1,324 kB** file (303 kB gzip) that every user downloads before seeing anything. Lazy: **221 kB** initial (69 kB gzip) plus a `ReportsPage-*.js` chunk downloaded only when someone opens Reports. Note the difference from Angular: Vite only **warns** about the 500 kB chunk limit and exits 0, while Angular's budgets **failed the build** (R28). In React projects add a size check in CI yourself (e.g. `size-limit` or a bundle-stats step; from memory, not run on the box).

**Loading states and failures (real, jsdom):**

```tsx
import { $ } from './dom.ts';
import { act, Component, lazy, Suspense, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';

// A fake "chunk": in a Vite build, lazy(() => import('./Reports')) becomes a separate JS file fetched on first render.
let resolveChunk!: () => void, rejectChunk!: (e: Error) => void;
const Reports = lazy(() => new Promise<{ default: () => ReactNode }>((res, rej) => {
  resolveChunk = () => res({ default: () => <h2>Reports (heavy chart library)</h2> });
  rejectChunk = rej;
}));

class ChunkErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }      // render fallback UI instead of a blank page
  render() { return this.state.failed ? <p>Could not load this page. <button>Retry</button></p> : this.props.children; }
}

function App() {
  const [page, setPage] = useState<'home' | 'reports'>('home');
  return <main>
    <nav><button id="go" onClick={() => setPage('reports')}>Reports</button></nav>
    <ChunkErrorBoundary>
      <Suspense fallback={<p>Loading reports...</p>}>{page === 'home' ? <h2>Home</h2> : <Reports />}</Suspense>
    </ChunkErrorBoundary>
  </main>;
}

const visible = (el: Element): string => [...el.childNodes].map((n) => n.nodeType === 3 ? n.textContent : (n as HTMLElement).style?.display === 'none' ? '' : visible(n as Element)).join('');
const hidden = () => [...document.querySelectorAll('main > *:not(nav)')].filter((e) => (e as HTMLElement).style.display === 'none').map((e) => `<${e.tagName.toLowerCase()} style="${e.getAttribute('style')}">${e.textContent}</${e.tagName.toLowerCase()}>`);
const show = (label: string) => console.log(`${label.padEnd(40)} -> visible: "${visible($('main')).replace(/^Reports/, '')}"${hidden().length ? ' | hidden in the DOM: ' + hidden().join(' ') : ''}`);
const root = createRoot($('#root'));
await act(async () => root.render(<App />));
show('first render');
await act(async () => ($('#go') as HTMLButtonElement).click());
show('after clicking Reports (chunk pending)');
await act(async () => resolveChunk());
show('chunk loaded');

// The same app when the chunk download fails (deploy removed old chunks, flaky network)
const Broken = lazy(() => Promise.reject(new Error('Failed to fetch dynamically imported module')));
const root2Host = document.createElement('div'); document.body.append(root2Host);
const root2 = createRoot(root2Host, { onCaughtError: (e) => console.log('   onCaughtError:', (e as Error).message) });
await act(async () => root2.render(<ChunkErrorBoundary><Suspense fallback={<p>Loading...</p>}><Broken /></Suspense></ChunkErrorBoundary>));
console.log(`${'chunk failed to load'.padEnd(40)} -> ${root2Host.textContent}`);

// Navigation inside a transition: React keeps showing the old page (no fallback flash) until the chunk is ready
import { useTransition } from 'react';
let resolve2!: () => void;
const Reports2 = lazy(() => new Promise<{ default: () => ReactNode }>((res) => { resolve2 = () => res({ default: () => <h2>Reports</h2> }); }));
function App2() {
  const [page, setPage] = useState<'home' | 'reports'>('home');
  const [isPending, startTransition] = useTransition();
  return <section>
    <button id="go2" onClick={() => startTransition(() => setPage('reports'))}>{isPending ? 'Opening...' : 'Open reports'}</button>
    <Suspense fallback={<p>Loading reports...</p>}>{page === 'home' ? <h2>Home</h2> : <Reports2 />}</Suspense>
  </section>;
}
const host3 = document.createElement('div'); document.body.append(host3);
const root3 = createRoot(host3);
await act(async () => root3.render(<App2 />));
await act(async () => (host3.querySelector('#go2') as HTMLButtonElement).click());
console.log(`${'with startTransition, chunk pending'.padEnd(40)} -> ${host3.textContent}`);
await act(async () => resolve2());
console.log(`${'with startTransition, chunk loaded'.padEnd(40)} -> ${host3.textContent}`);
```

```text
first render                             -> visible: "Home"
after clicking Reports (chunk pending)   -> visible: "Loading reports..." | hidden in the DOM: <h2 style="display: none !important;">Home</h2>
chunk loaded                             -> visible: "Reports (heavy chart library)"
   onCaughtError: Failed to fetch dynamically imported module
chunk failed to load                     -> Could not load this page. Retry
with startTransition, chunk pending      -> Opening...Home
with startTransition, chunk loaded       -> Open reportsReports
```

**Dry run:**
1. Clicking Reports while the chunk is pending showed the **fallback**. Interesting detail from the real DOM: React didn't remove `Home` yet; it **hid** it with `display: none !important` (so it can restore it if needed) and showed the fallback beside it.
2. When the chunk arrived, Reports replaced both.
3. A failed import (`Failed to fetch dynamically imported module`, typical right after a deploy deleted old chunk files) was caught by the **error boundary** (a class component; there's no hook version), so the user saw "Could not load this page. Retry" instead of a blank screen. `onCaughtError` (React 19 root option) is where you log it to monitoring.
4. With `startTransition`, React **kept showing Home** (and the button said "Opening...") until the chunk was ready, then switched. No fallback flash. Routers (React Router, TanStack Router, Next.js) wrap navigations in transitions for this reason.

**Where to split:** routes first (each page lazy), then heavy widgets (charts, editors, PDF viewers), modals that most users never open. Prefetch on hover/idle for likely next pages. Angular comparison: `loadComponent`/`@defer` do the same, with `@defer (on viewport)` being more declarative than anything built into React.

## 5. Keeping input responsive: `useDeferredValue` and `useTransition` (real)
> **In one line:** mark slow updates as non-urgent so React updates the input first and renders the expensive part afterwards (and can abandon that work if the user keeps typing).

```tsx
import { $ } from './dom.ts';
import { act, memo, useDeferredValue, useState } from 'react';
import { createRoot } from 'react-dom/client';

const renders: string[] = [];
const ports = Array.from({ length: 5000 }, (_, i) => `PORT-${i}`);
const Results = memo(function Results({ q }: { q: string }) {       // slow part: filters 5,000 items
  renders.push(`Results(q="${q}")`);
  const hits = ports.filter((p) => p.includes(q.toUpperCase()));
  return <p id="hits">{hits.length} hits</p>;
});
function Search() {
  const [q, setQ] = useState('');
  const deferredQ = useDeferredValue(q);                             // a copy of q that may lag behind
  renders.push(`Search(q="${q}", deferredQ="${deferredQ}")`);
  return <div><input id="q" value={q} onChange={(e) => setQ(e.target.value)} />
    <div style={{ opacity: q !== deferredQ ? 0.5 : 1 }}><Results q={deferredQ} /></div></div>;
}
const root = createRoot($('#root'));
await act(async () => root.render(<Search />));
renders.length = 0;
const input = $('#q') as HTMLInputElement;
const setValue = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')!.set!;
await act(async () => { setValue.call(input, '12'); input.dispatchEvent(new window.Event('input', { bubbles: true })); });
console.log('typing "12": render order');
renders.forEach((r, i) => console.log(`  ${i + 1}. ${r}`));
console.log('result:', $('#hits').textContent);
```

```text
typing "12": render order
  1. Search(q="12", deferredQ="")
  2. Search(q="12", deferredQ="12")
  3. Results(q="12")
result: 199 hits
```

**Dry run:** typing `12` first rendered `Search` with `q="12"` but `deferredQ=""`: the input updated immediately, and the memoized `Results` was **skipped** (its prop hadn't changed). Then React rendered again in the background with `deferredQ="12"`, and only then did `Results` filter the 5,000 ports (199 hits). In a browser, if another key arrives during that background render, React throws it away and starts over with the newer value. Meanwhile the `opacity: 0.5` shows "results are catching up". **`useTransition`** does the same when you own the `setState` call (`startTransition(() => setFilter(x))`); `useDeferredValue` when you only receive the value. Debouncing (practice P3) is the other tool: it reduces how often work starts, while transitions make the work interruptible.

## 6. Long lists: virtualization (real)
> **In one line:** render only the rows in view plus a few extra (overscan), position them absolutely inside a tall spacer, and swap them while scrolling.

```tsx
import { renderToString } from 'react-dom/server';
import { List, type RowComponentProps } from 'react-window';

const rows = Array.from({ length: 10_000 }, (_, i) => ({ id: i, bl: `BL-${100000 + i}`, status: i % 3 ? 'RELEASED' : 'HOLD' }));
type RowData = { items: typeof rows };

function Row({ index, style, items, ariaAttributes }: RowComponentProps<RowData>) {
  const r = items[index];
  return <div className="row" style={style} {...ariaAttributes}>{r.bl} {r.status}</div>;   // style = absolute position from react-window
}

const all = renderToString(<div>{rows.map((r) => <div key={r.id} className="row">{r.bl} {r.status}</div>)}</div>);
const virt = renderToString(<List rowComponent={Row} rowProps={{ items: rows }} rowCount={rows.length} rowHeight={40} defaultHeight={480} overscanCount={3} />);
const count = (html: string) => (html.match(/class="row"/g) ?? []).length;
const first = virt.match(/BL-\d+/)?.[0], last = [...virt.matchAll(/BL-\d+/g)].at(-1)?.[0];
console.log(`all 10,000 rows : ${count(all)} row elements, ${(all.length / 1024).toFixed(0)} KB of HTML`);
console.log(`react-window    : ${count(virt)} row elements (${first} .. ${last}), ${(virt.length / 1024).toFixed(1)} KB of HTML`);
console.log(`scroll height   : ${virt.match(/height:(\d+)px/g)?.at(-1)} (10,000 x 40 px, so the scrollbar looks right)`);
```

```text
all 10,000 rows : 10000 row elements, 544 KB of HTML
react-window    : 15 row elements (BL-100000 .. BL-100014), 3.0 KB of HTML
scroll height   : height:400000px (10,000 x 40 px, so the scrollbar looks right)
```

**What it shows:** 10,000 plain rows = **10,000 elements, 544 KB of HTML**; react-window rendered **15 rows** (480 px / 40 px = 12 visible + 3 overscan below, since we're at the top) in **3 KB**, inside a **400,000 px** tall area so the scrollbar is correct. Unlike Angular's CDK in R28 (0 rows on the server), react-window 2 renders a first window during server rendering because I gave it `defaultHeight`. Practice P2 checks my window formula against the library on 2,000 random lists.

**Choices:** `react-window` (small, fixed/variable heights, used here), `@tanstack/react-virtual` (headless: you render the markup, good for tables and grids), `react-virtuoso` (dynamic heights, chat-style lists). Gotchas: give the list a real height, use stable keys, keep row components cheap and memoized, and remember **Ctrl+F and screen readers only see rendered rows** (consider paging for documents users search in the page; R26 server paging).

## 7. Architecture: feature folders and a shared UI kit
> **In one line:** organize by business feature (catalog, orders, reports), each with a small public `index.ts`; put generic, presentational components in a `shared/ui` kit; keep server state in a query library and client state small.
>
> **Picture:** the same as R27's Angular structure: shops in a mall (features) with one front door each (public API), plus a shared hardware store (UI kit) that sells to everyone but never buys from a shop.

The app used for the builds above (real files):
```text
app/src/
  main.tsx                 createRoot + StrictMode
  App.tsx                  routes / lazy pages
  features/
    catalog/  CatalogPage.tsx, CatalogPage.test.tsx, index.ts   (public API: export { CatalogPage })
    reports/  ReportsPage.tsx, port-codes.ts                      (lazy: imported only via React.lazy)
  shared/
    ui/       Button.tsx, index.ts                                (presentational kit, no feature imports)
    hooks/    useDebounce.ts, useDebounce.test.ts
```

**Rules (enforce with ESLint `import/no-restricted-paths` or `eslint-plugin-boundaries`, or Nx tags as in R27; from memory, not run on the box):**
1. `features/*` may import `shared/*`, never another feature's internals (only its `index.ts`, and better through routes or events).
2. `shared/ui` imports nothing from `features`; components are props-in, events-out (Angular's presentational components).
3. **Server state** (data from Spring): TanStack Query (`useQuery`, caching, refetch, retries, optimistic updates); not copied into global stores. **Client state**: local `useState` first, then context for rarely-changing values (theme, user), then Zustand/Redux Toolkit with selectors for shared, frequently changing UI state.
4. Data access in one place per feature (`features/orders/api.ts` with typed functions generated from OpenAPI), so components never build URLs.
5. Shared UI kit: build on an accessible headless library (Radix, React Aria) + Tailwind (R26), document it in Storybook, and test components with Testing Library by **role and name** (as below).

## 8. Testing React (real)
```tsx
import { describe, it, expect, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/react';
import { CatalogPage } from './CatalogPage';

afterEach(cleanup);
describe('CatalogPage', () => {
  it('counts clicks on "Add to cart" (found by role and name, like a user)', () => {
    render(<CatalogPage />);
    const button = screen.getByRole('button', { name: /add to cart/i });
    fireEvent.click(button); fireEvent.click(button);
    expect(button).toHaveProperty('textContent', 'Add to cart (2)');
  });
});
```

```ts
import { useEffect, useState } from 'react';
/** value, but only after it stopped changing for `ms` milliseconds (search boxes) */
export function useDebounce<T>(value: T, ms = 300): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(value), ms);
    return () => clearTimeout(t);              // a new value cancels the pending timer
  }, [value, ms]);
  return debounced;
}
```

```ts
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { renderHook, act } from '@testing-library/react';
import { useDebounce } from './useDebounce';

describe('useDebounce', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());
  it('emits only after 300 ms of silence', () => {
    const { result, rerender } = renderHook(({ v }) => useDebounce(v, 300), { initialProps: { v: 'm' } });
    rerender({ v: 'ma' }); act(() => vi.advanceTimersByTime(200));
    rerender({ v: 'mae' }); act(() => vi.advanceTimersByTime(200));
    expect(result.current).toBe('m');           // still the first value: the timer kept restarting
    act(() => vi.advanceTimersByTime(100));
    expect(result.current).toBe('mae');
  });
});
```

```text
$ npx vitest run --reporter=verbose

 RUN  v5.1.2 /tmp/r30/app

 ✓ src/shared/hooks/useDebounce.test.ts > useDebounce > emits only after 300 ms of silence 15ms
 ✓ src/features/catalog/CatalogPage.test.tsx > CatalogPage > counts clicks on "Add to cart" (found by role and name, like a user) 57ms

 Test Files  2 passed (2)
      Tests  2 passed (2)
   Start at  07:45:59
   Duration  647ms (environment 71%, import 14%, tests 7%, transform 7%, worker 1%)

exit 0
```

**The same test after deleting the `clearTimeout` cleanup on purpose:**

```text
$ npx vitest run src/shared   # after deleting the clearTimeout cleanup on purpose
 RUN  v5.1.2 /tmp/r30/app
 ❯ src/shared/hooks/useDebounce.test.ts (1 test | 1 failed) 20ms
   ❯ useDebounce (1)
     × emits only after 300 ms of silence 19ms
⎯⎯⎯⎯⎯⎯⎯ Failed Tests 1 ⎯⎯⎯⎯⎯⎯⎯
 FAIL  src/shared/hooks/useDebounce.test.ts > useDebounce > emits only after 300 ms of silence
AssertionError: expected 'ma' to be 'm' // Object.is equality
Expected: "m"
Received: "ma"
 ❯ src/shared/hooks/useDebounce.test.ts:12:28
     10|     rerender({ v: 'ma' }); act(() => vi.advanceTimersByTime(200));
     11|     rerender({ v: 'mae' }); act(() => vi.advanceTimersByTime(200));
     12|     expect(result.current).toBe('m');           // still the first val…
       |                            ^
     13|     act(() => vi.advanceTimersByTime(100));
     14|     expect(result.current).toBe('mae');
⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯[1/1]⎯
 Test Files  1 failed (1)
      Tests  1 failed (1)
   Start at  07:46:06
   Duration  594ms (environment 75%, import 14%, transform 7%, tests 4%, worker 1%)
exit 1
```

**What this shows:** Testing Library queries the DOM the way a user does (`getByRole('button', { name: /add to cart/i })`), so tests survive refactors and also check accessibility. Fake timers make debounce tests instant. The planted bug (an effect without cleanup, a classic React leak) was caught: the stale timer from `'ma'` fired. Angular comparison: the same Vitest runner and fake timers as R28; Testing Library also has an Angular version. E2E is the same Playwright as R28.

## 9. Common mistakes
1. `memo` with inline objects/functions/arrays as props (real: memo-only = 5 renders, same as naive).
2. One huge context for everything (real: badge re-rendered 3 times for nothing).
3. Side effects during render, which also make the React Compiler skip the component (real `CompileError`).
4. Expensive work directly in render (filter/sort/format of thousands of rows) instead of `useMemo`/the compiler or moving it to the server.
5. Index as `key` for reorderable or editable lists (same bug as Angular's `track $index`, R28 P1).
6. No error boundary around lazy routes (blank page after a deploy).
7. Rendering 10,000 rows instead of virtualizing or paging.
8. Effects without cleanup: timers, subscriptions, `AbortController` for fetch (real failing test).
9. Copying server data into Redux/Zustand and keeping it in sync by hand instead of a query cache.
10. Measuring in dev mode/StrictMode (double renders) instead of a production profiling build.

## 10. Interview questions
1. **When does a React component re-render?** Its state changes, its parent re-renders (unless memoized with equal props), or a context it reads changes.
2. **`memo` vs `useMemo` vs `useCallback`?** Skip a child render / cache a value / cache a function identity; useless without stable props.
3. **What does the React Compiler do?** Auto-memoizes values, callbacks and JSX at build time; skips code that breaks the Rules of React.
4. **How do you find a slow component?** React DevTools Profiler (flame chart, why-did-render), `<Profiler>` in code, Chrome performance panel for long tasks.
5. **`React.lazy` and `Suspense`?** Route/component code splitting with a fallback; error boundary for failed chunks; transitions avoid fallback flashes.
6. **`useTransition` vs `useDeferredValue` vs debounce?** Interruptible low-priority updates (own the setter / receive the value) vs fewer updates.
7. **Virtualization: how and when?** Render visible rows + overscan in a tall spacer; hundreds+ rows; trade-offs: find-in-page, accessibility, variable heights.
8. **Context performance problems?** New value object each render re-renders all consumers; split contexts, memoize values, or use a selector-based store.
9. **How do you structure a large React app?** Feature folders with public APIs, a shared UI kit, server state in TanStack Query, boundaries enforced by lint.
10. **React vs Angular for an enterprise app?** Angular: batteries included (router, forms, DI, HTTP, i18n), consistent structure, signals; React: smaller core, huge ecosystem, more decisions (router, state, forms), the compiler and RSC (React Server Components, Next.js). Both fine; team skills and consistency decide.

## 11. Scenario questions
1. **"Typing in the filter box lags on the 3,000-row documents grid."** -> Profile; memoize rows and the filtered array (or enable the compiler), `useDeferredValue` for the grid, virtualize, or filter on the server.
2. **"The first load is 1.3 MB."** -> `React.lazy` per route (real: 1,324 kB -> 221 kB), lazy heavy widgets, analyze with `rollup-plugin-visualizer`, add a size limit in CI.
3. **"After a deploy some users see a blank page when opening Reports."** -> Old chunk deleted; error boundary with retry/reload, keep old assets for a while on the CDN.
4. **"Everything re-renders when the cart changes."** -> Split the context or move the cart to a selector store.
5. **"Our team wants to rewrite the Angular DMS in React."** -> Ask what problem it solves; costs (rewrite, retraining, two stacks); alternative: micro frontends for new modules only (R27), or stay on Angular with signals.

## 12. Fixes made after runs (honest log)
- jsdom setup: assigning `navigator` to `globalThis` threw (`only a getter` in node 24); removed it. `React is not defined`: tsx needed `"jsx": "react-jsx"` in a `tsconfig.json`.
- React Compiler: `@babel/preset-typescript` no longer accepts `isTSX`/`allExtensions`; removed the options. My first compiler demo didn't compile at all because the components counted renders by mutating a module variable during render (now shown as the "refuses" example); the final version counts with a `<Profiler>` and an external function.
- `c_lazy`: my first output read `textContent`, which included the hidden `Home` heading (React hides, not removes, it during suspense); now prints only visible text plus the hidden elements.
- Practice P1: my first version counted row renders with a `<Profiler>` around each row and reported 1,000 for the fast table too: a Profiler whose element is re-created by the parent reports a commit even when the memoized child inside bails out. Switched to a render counter inside the rows (in the §3 compiler demo the Profiler element was cached, so it measured correctly there).

## 13. Revision summary
- Re-render = component + children by default; commit touches only changed DOM.
- Count first (Profiler, counters). Real: naive 5, memo-only 5 (unstable props), memo+hooks 0.
- Split contexts by change frequency (real: badge 3 -> 0).
- React Compiler 1.0: auto-memo (real: 0 filter calls, 0 list commits without manual hooks); skips impure components (real CompileError).
- `React.lazy` + `Suspense` + error boundary (real: 1,324 kB -> 221 kB + lazy chunk; failure handled; transition avoids fallback flash).
- `useDeferredValue`/`useTransition` keep input responsive (real render order).
- Virtualize long lists (real: 10,000 -> 15 elements; formula = library on 2,000 random lists).
- Feature folders + public `index.ts` + shared UI kit; server state in a query cache.
- Testing Library by role; fake timers; a planted missing cleanup caught (real).

Practice: [day-R30-practice.md](day-R30-practice.md).
