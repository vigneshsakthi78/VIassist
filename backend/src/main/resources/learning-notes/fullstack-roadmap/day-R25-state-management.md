# Fullstack Roadmap Day R25: State Management (Signal Services, NgRx Store/Effects/Entity, ComponentStore, SignalStore, Server vs Client State, Optimistic Updates, Cache Invalidation)

**Goal:** know where every piece of data in an Angular app should live, pick the right tool (a service with signals, NgRx Store, ComponentStore or SignalStore) for a given screen, and do the tricky parts right: derived data without recomputing, optimistic updates that roll back correctly, and caches that refresh when the data changes.

**Plan position:** Month 5, Angular advanced day 1. Uses R18 (signals, `computed`), R19 (DI scopes), R20/R21 (RxJS, `switchMap`, `shareReplay`) and R24 (HttpClient, `HttpTestingController`).

**How this note was verified:** real **NgRx 22.0.1** (`@ngrx/store`, `@ngrx/effects`, `@ngrx/entity`, `@ngrx/component-store`, `@ngrx/signals`, `@ngrx/operators`), installed into the scratch project for this day, with Angular 22.3.2, compiled with `ngc` (strict) and run in node v24.22.1 in `TestBed`. HTTP was played by the real `HttpTestingController` (no backend needed for state). Two hand models were cross-checked against the real library on random inputs: the entity adapter (3,000 random programs, 60,000 operations, 0 mismatches, including "did it return the same object") and `createSelector` memoization (practice P2: 15,000 random steps, 0 mismatches in results **and** projector call counts). Anything not run says **from memory, not run on the box**. **Fixes after runs are disclosed in §11.**

---

## 1. What "state" is, and the two kinds
> **In one line:** state is any data that can change while the app runs; **server state** is a copy of data owned by Spring (vessels, bookings), **client state** is owned by the browser (which tab is open, a filter, a draft form). Treat them differently.
>
> **Picture:** your phone's photo gallery shows *thumbnails of photos stored in the cloud* (server state: a cache that can go stale) and *which album you're looking at* (client state: only your phone knows it).

**New terms:**
- **State**: data that changes over time and that the UI shows.
- **Server state**: lives in the DB; the browser holds a **cache** of it. Problems: it can be stale, two screens may load it twice, writes must refresh it.
- **Client (UI) state**: lives only in the browser: selected row, open panel, sort order, wizard step, unsaved form values.
- **Derived state**: computed from other state (filtered list, totals). **Never store it**; compute it (`computed`, selectors).
- **Single source of truth**: each piece of data is stored in exactly one place; everything else reads from there.
- **Store**: an object that holds state and controls how it changes.

| Question | Server state | Client state |
|---|---|---|
| Who owns it? | Spring + DB | the browser |
| Can it be out of date? | yes (someone else edits) | no |
| Main problems | loading/error flags, caching, de-duplication, invalidation, optimistic updates | sharing between components, persistence across routes |
| Typical tool | a cache layer (`httpResource`, a query cache like P4, NgRx entity + effects) | signals in a service, ComponentStore, SignalStore |

**Spring tie-in:** server state in the browser is like a Hibernate second-level cache or a Spring `@Cacheable`: fast reads, but you must evict on writes (`@CacheEvict`). Everything in §8 is "`@CacheEvict` for the browser".

### 1.1 Which tool when (the decision table)
| Situation | Use | Why |
|---|---|---|
| State used by one component | component fields / `signal()` | simplest; dies with the component |
| Shared by a few components on one feature | **service with signals** (§2) | no library, easy to read |
| Complex local state for one big component (grid with paging/sorting/selection) | **ComponentStore** (§5) or a component-level SignalStore | scoped to the component, destroyed with it |
| Feature/app-wide state, team of many devs, need strict patterns, devtools, action log | **NgRx Store + Effects + Entity** (§3–4) | events are explicit, time-travel debugging, testable |
| New code in v22 that wants structure without the action ceremony | **SignalStore** (§6) | signals-first, plugins (entities, events), less boilerplate |
| Mostly "load from API, show, refresh" | a server-state cache (§8, P4) / `httpResource` | don't build a Redux store just to cache GETs |

Rule of thumb said in interviews: **"Start with signals in a service; add NgRx when the pain (many writers, hard-to-trace changes, big team) is real."**

## 2. A service with signals (the default)
> **In one line:** a root service keeps a private writable `signal`, exposes read-only `computed` views, and offers methods as the only way to change it.
>
> **Picture:** a bank. You can look at your balance on the screen (read-only signal), but only the teller (a method) can change it, and the teller follows rules.

```ts
import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, Injectable, computed, inject, signal } from '@angular/core';
import { API, V, Vessel } from './lib_h.js';

// A "service with a signal" store: private writable state, public read-only signals, methods = the only way to change it
interface VesselState { items: Vessel[]; flag: string | null; loading: boolean; error: string | null }
@Injectable({ providedIn: 'root' })
export class VesselStore {
  private http = inject(HttpClient);
  private state = signal<VesselState>({ items: [], flag: null, loading: false, error: null });
  readonly items = computed(() => this.state().items);                      // read-only views
  readonly loading = computed(() => this.state().loading);
  readonly error = computed(() => this.state().error);
  readonly visible = computed(() => { const { items, flag } = this.state(); return flag ? items.filter((v) => v.flag === flag) : items; });
  readonly count = computed(() => this.visible().length);
  setFlag(flag: string | null) { this.state.update((s) => ({ ...s, flag })); }
  load() {
    this.state.update((s) => ({ ...s, loading: true, error: null }));
    this.http.get<Vessel[]>(`${API}/vessels`).subscribe({
      next: (items) => this.state.update((s) => ({ ...s, items, loading: false })),
      error: (e) => this.state.update((s) => ({ ...s, loading: false, error: e.error?.error ?? 'load failed' })),
    });
  }
  rename(imo: string, name: string) { this.state.update((s) => ({ ...s, items: s.items.map((v) => (v.imo === imo ? { ...v, name } : v)) })); }
}
@Component({ selector: 'vessel-list', template: `@if (store.loading()) {loading...} @else if (store.error(); as e) {error: {{ e }}} @else {{{ store.count() }} vessels: @for (v of store.visible(); track v.imo) {{{ v.name }} }}` })
class VesselList { store = inject(VesselStore); }
@Component({ selector: 'vessel-badge', template: `badge={{ store.count() }}` })
class VesselBadge { store = inject(VesselStore); }

TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
const ctl = TestBed.inject(HttpTestingController), store = TestBed.inject(VesselStore);
const list = TestBed.createComponent(VesselList), badge = TestBed.createComponent(VesselBadge);
const show = async (label: string) => { await list.whenStable(); await badge.whenStable(); console.log(label.padEnd(22), '|', list.nativeElement.textContent.trim(), '|', badge.nativeElement.textContent); };
store.load(); await show('load() called');
ctl.expectOne(`${API}/vessels`).flush([V('1', 'ESSEX'), V('2', 'EVER GIVEN', 'SG'), V('3', 'MSC GULSUN', 'SG')]); await show('server answered');
store.setFlag('SG'); await show("setFlag('SG')");
store.rename('2', 'EVER GLORY'); await show('rename 2');
store.load(); ctl.expectOne(`${API}/vessels`).flush({ error: 'db down' }, { status: 500, statusText: 'x' }); await show('reload fails');
// computed is memoized: same result object until its inputs change
const a = store.visible(), b = store.visible(); store.setFlag('SG'); const c = store.visible();
console.log('visible() twice -> same array:', a === b, '| after setFlag to the SAME value -> same array:', a === c);
ctl.verify();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
load() called          | loading... | badge=0
server answered        | 3 vessels: ESSEX EVER GIVEN MSC GULSUN | badge=3
setFlag('SG')          | 2 vessels: EVER GIVEN MSC GULSUN | badge=2
rename 2               | 2 vessels: EVER GLORY MSC GULSUN | badge=2
reload fails           | error: db down | badge=2
visible() twice -> same array: true | after setFlag to the SAME value -> same array: false
```

**Dry run:**
1. `load()` sets `loading: true`; both components re-render: the list shows `loading...`, the badge `0`. **Two components share one store** because it's `providedIn: 'root'` (one instance, R19).
2. The server answers (we `flush` 3 vessels) -> `items` updated, `loading: false` -> `3 vessels`, `badge=3`.
3. `setFlag('SG')` -> `visible` and `count` recompute -> 2 vessels in **both** components.
4. `rename('2', ...)` creates a new array and a new object for vessel 2 only (immutable update) -> list shows `EVER GLORY`.
5. A failed reload keeps the old items and sets `error` -> the list shows the error; the badge keeps showing 2 (it only reads `count`). Decide per screen whether stale data or an error is better.
6. **Memoization (real):** reading `visible()` twice returned the same array (`true`). But `setFlag('SG')` when the flag was already `'SG'` gave a **new array** (`false`): `update(s => ({...s, flag}))` always creates a new state object, so every `computed` reading `state()` re-runs. Fixes: skip no-op writes (`if (s.flag === flag) return s`), split state into several signals (`flag = signal(...)`; signals skip equal primitive writes by default with `Object.is`), or give `computed` an `equal` function.

**Why private + read-only?** Components can't do `store.items.set([])` behind your back:

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r25/a_readonly.err.ts:9:9 - error TS2339: Property 'set' does not exist on type 'Signal<number>'.

9 s.lines.set(5);       // a component tries to write a computed
          ~~~
t/r25/a_readonly.err.ts:10:7 - error TS2339: Property 'set' does not exist on type 'Signal<{ lines: number; }>'.

10 s.raw.set({ lines: 5 }); // or the read-only view
         ~~~
t/r25/a_readonly.err.ts:11:3 - error TS2341: Property 'state' is private and only accessible within class 'CartStore'.

11 s.state.set({ lines: 5 }); // or the private signal
     ~~~~~
```

**Internals, simply:** `computed` remembers its last value and the versions of the signals it read; on read, if none of its inputs changed version, it returns the cached value (R18's push-pull model). Cost: reading is O(1) when nothing changed; a change marks dependents dirty (O(number of dependents)), and recomputation happens lazily on the next read.

**When it stops scaling:** many methods mutating the same state from different features; nobody knows *why* state changed; no action log. That's where NgRx's explicit events help.

## 3. NgRx Store: actions, reducers, selectors
> **In one line:** state lives in one immutable object; components **dispatch actions** (events); pure **reducers** compute the next state; **selectors** read and derive data with memoization; **effects** do side effects like HTTP.
>
> **Picture:** a ship's logbook. Nobody erases or edits the current page. Every event is written as a new log line ("[Bridge] Course Changed to 270"), and the ship's current status is always "the result of all log lines so far". Anyone can read the status board (selectors). The radio officer (effect) hears certain log lines, calls the port, and writes the reply as a new log line.

**New terms:**
- **Action**: a plain object `{ type: '[Source] Event', ...payload }`. Name it as **something that happened** (`[Vessels Page] Opened`), not as a command (`setLoading`). "Good action hygiene".
- **`createActionGroup`**: creates several actions with one source; event `'Flag Selected'` becomes the creator `flagSelected(...)`.
- **Reducer**: a **pure** function `(state, action) => newState`. Pure = same inputs give the same output, no HTTP, no `Date.now()`, no mutation.
- **`createFeature`**: bundles a feature name + reducer and **auto-generates selectors** for each top-level field (`selectFlag`, `selectLoading`, ...).
- **Selector**: a function `state => value`; `createSelector` memoizes it (recomputes only when inputs change).
- **Effect**: an Observable that listens to actions and returns new actions (or none).
- **Meta-reducer**: a function that wraps every reducer (like a servlet filter around each reducer call): logging, undo/redo (practice P1), state hydration from `localStorage`.
- **Entity adapter**: helpers to store a collection as `{ ids: [...], entities: { id: item } }` (§4).

The whole flow, real:

```ts
import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inject } from '@angular/core';
import { ActionReducer, MetaReducer, Store, createActionGroup, createFeature, createReducer, createSelector, emptyProps, on, props, provideState, provideStore } from '@ngrx/store';
import { Actions, createEffect, ofType, provideEffects } from '@ngrx/effects';
import { EntityState, createEntityAdapter } from '@ngrx/entity';
import { catchError, config, map, of, switchMap } from 'rxjs';
import { API, V, Vessel } from './lib_h.js';

// 1) ACTIONS: events that happened ("[Source] Event"), never commands to a specific reducer
export const VesselsPage = createActionGroup({ source: 'Vessels Page', events: { Opened: emptyProps(), 'Flag Selected': props<{ flag: string | null }>(), Renamed: props<{ imo: string; name: string }>() } });
export const VesselsApi = createActionGroup({ source: 'Vessels API', events: { 'Load Success': props<{ vessels: Vessel[] }>(), 'Load Failure': props<{ error: string }>() } });

// 2) STATE + ENTITY ADAPTER: { ids: [], entities: {} } plus our own fields
interface VesselsState extends EntityState<Vessel> { flag: string | null; loading: boolean; error: string | null }
const adapter = createEntityAdapter<Vessel>({ selectId: (v) => v.imo, sortComparer: (a, b) => a.name.localeCompare(b.name) });
const initialState: VesselsState = adapter.getInitialState({ flag: null, loading: false, error: null });

// 3) REDUCER: pure (state, action) => new state
export const vesselsFeature = createFeature({
  name: 'vessels',
  reducer: createReducer(initialState,
    on(VesselsPage.opened, (s) => ({ ...s, loading: true, error: null })),
    on(VesselsApi.loadSuccess, (s, { vessels }) => adapter.setAll(vessels, { ...s, loading: false })),
    on(VesselsApi.loadFailure, (s, { error }) => ({ ...s, loading: false, error })),
    on(VesselsPage.flagSelected, (s, { flag }) => ({ ...s, flag })),
    on(VesselsPage.renamed, (s, { imo, name }) => adapter.updateOne({ id: imo, changes: { name } }, s))),
  extraSelectors: ({ selectVesselsState }) => ({ ...adapter.getSelectors(selectVesselsState) }),
});
// 4) SELECTORS: memoized derived data
let projectorRuns = 0;
export const selectVisible = createSelector(vesselsFeature.selectAll, vesselsFeature.selectFlag, (all, flag) => { projectorRuns++; return flag ? all.filter((v) => v.flag === flag) : all; });
export const selectVm = createSelector(selectVisible, vesselsFeature.selectLoading, vesselsFeature.selectError, (vessels, loading, error) => ({ vessels: vessels.map((v) => v.name), loading, error }));

// 5) EFFECT: listens for actions, does the side effect (HTTP), dispatches the result action
export const loadVessels = createEffect((actions$ = inject(Actions), http = inject(HttpClient)) => actions$.pipe(
  ofType(VesselsPage.opened),
  switchMap(() => http.get<Vessel[]>(`${API}/vessels`).pipe(
    map((vessels) => VesselsApi.loadSuccess({ vessels })),
    catchError((e) => of(VesselsApi.loadFailure({ error: e.error?.error ?? 'load failed' })))))), { functional: true });

// a meta-reducer = a reducer wrapper (like a servlet filter around every reducer call); here: an action log
const log: string[] = [];
const logger: MetaReducer = (reducer: ActionReducer<any>) => (state, action) => { const next = reducer(state, action); if (!action.type.startsWith('@ngrx')) log.push(`  ${action.type}`); return next; };

TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
  provideStore({}, { metaReducers: [logger] }), provideState(vesselsFeature), provideEffects({ loadVessels })] });
const store = TestBed.inject(Store), ctl = TestBed.inject(HttpTestingController);
const vms: string[] = []; store.select(selectVm).subscribe((vm) => vms.push(JSON.stringify(vm)));
store.dispatch(VesselsPage.opened());
ctl.expectOne(`${API}/vessels`).flush([V('3', 'MSC GULSUN', 'SG'), V('1', 'ESSEX'), V('2', 'EVER GIVEN', 'SG')]);
store.dispatch(VesselsPage.flagSelected({ flag: 'SG' }));
store.dispatch(VesselsPage.renamed({ imo: '2', name: 'AAA FIRST' }));
store.dispatch(VesselsPage.flagSelected({ flag: 'SG' }));               // same flag again
store.dispatch(VesselsPage.opened()); ctl.expectOne(`${API}/vessels`).flush({ error: 'db down' }, { status: 500, statusText: 'x' });
console.log('actions seen by the meta-reducer:\n' + log.join('\n'));
console.log('view models emitted (distinct only):\n' + vms.map((v) => '  ' + v).join('\n'));
console.log('selectVisible projector runs:', projectorRuns);
let st: any; store.select((s) => s).subscribe((s) => (st = s)).unsubscribe();
console.log('raw entity state: ids', JSON.stringify(st.vessels.ids), '| entities keys', JSON.stringify(Object.keys(st.vessels.entities)));

// 6) runtime checks (on by default in dev mode): mutating state inside a reducer throws
const bad = createReducer({ list: [] as string[] }, on(VesselsPage.opened, (s) => { s.list.push('x'); return s; }));
TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [provideStore({ bad })] });
// the reducer runs inside the store's RxJS pipeline, so the error does NOT come out of dispatch(); RxJS reports it as unhandled
config.onUnhandledError = (e: any) => console.log('  RxJS unhandled error ->', e.constructor.name + ':', e.message);
try { TestBed.inject(Store).dispatch(VesselsPage.opened()); console.log('mutating reducer: dispatch() returned normally'); } catch (e: any) { console.log('dispatch threw', e.message); }
await new Promise((r) => setTimeout(r, 10));
ctl.verify();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
actions seen by the meta-reducer:
  [Vessels Page] Opened
  [Vessels API] Load Success
  [Vessels Page] Flag Selected
  [Vessels Page] Renamed
  [Vessels Page] Flag Selected
  [Vessels Page] Opened
  [Vessels API] Load Failure
view models emitted (distinct only):
  {"vessels":[],"loading":false,"error":null}
  {"vessels":[],"loading":true,"error":null}
  {"vessels":["ESSEX","EVER GIVEN","MSC GULSUN"],"loading":false,"error":null}
  {"vessels":["EVER GIVEN","MSC GULSUN"],"loading":false,"error":null}
  {"vessels":["AAA FIRST","MSC GULSUN"],"loading":false,"error":null}
  {"vessels":["AAA FIRST","MSC GULSUN"],"loading":true,"error":null}
  {"vessels":["AAA FIRST","MSC GULSUN"],"loading":false,"error":"db down"}
selectVisible projector runs: 4
raw entity state: ids ["2","1","3"] | entities keys ["1","2","3"]
mutating reducer: dispatch() returned normally
  RxJS unhandled error -> TypeError: Cannot add property 0, object is not extensible
```

**Dry run:**
1. `dispatch(VesselsPage.opened())` -> the meta-reducer logs it -> reducer sets `loading: true` -> the `selectVm` subscriber gets a new view model `{vessels:[], loading:true}`.
2. The effect `loadVessels` was listening with `ofType(VesselsPage.opened)` -> it calls HTTP. We flush 3 vessels -> it dispatches `[Vessels API] Load Success` -> reducer `adapter.setAll(...)` -> VM shows 3 names **sorted by name** (the adapter's `sortComparer`).
3. `Flag Selected 'SG'` -> 2 names. `Renamed` -> `adapter.updateOne` -> `AAA FIRST` is now first (re-sorted). The raw state shows `ids ["2","1","3"]` (sorted order) while `entities` is a lookup by id.
4. **The second `Flag Selected 'SG'` produced no new view model** (look: only 7 VMs for 8 state changes incl. init). The reducer returned a new state object, but `selectFlag` returned the same `'SG'` and `selectAll` the same array, so `selectVisible`'s projector did **not** run (`projector runs: 4` = init, load, flag, rename) and `store.select` skips identical outputs. Compare with the signal service in §2, which recomputed on the same no-op write. This is the memoization NgRx is known for.
5. `Opened` again then a 500 -> `Load Failure` -> VM keeps the old vessels plus `error: "db down"`.
6. **Runtime checks (real):** a reducer that does `s.list.push('x')` didn't fail inside `dispatch()`; in dev mode NgRx **freezes** state, so `push` threw `TypeError: Cannot add property 0, object is not extensible`, and because reducers run inside the store's RxJS pipeline, the error surfaced as an **RxJS unhandled error**, not from `dispatch()`. In the first run (no handler) it crashed the process. Lesson: in tests, watch the console for these; in production builds the freeze check is off, so the mutation would **silently** break change detection instead.

**How it works inside (simplified, from memory of the NgRx source, not run on the box as written):**

```ts
class MiniStore<S> {
  private actions$ = new BehaviorSubject<Action>({ type: '@ngrx/store/init' });
  readonly state$ = this.actions$.pipe(observeOn(queueScheduler), scan((s, a) => this.reducer(s, a), this.initial), shareReplay(1));
  constructor(private reducer: (s: S, a: Action) => S, private initial: S) { this.state$.subscribe(); }
  dispatch(a: Action) { this.actions$.next(a); }                              // effects also subscribe to actions$
  select<R>(fn: (s: S) => R) { return this.state$.pipe(map(fn), distinctUntilChanged()); }
}
```

That's why the reducer error came out as an RxJS error: the reducer runs inside `scan`. **Cost:** each dispatch runs **every** reducer (the root reducer combines all features), each `on()` lookup is a map hit, so dispatch is O(features); selectors are O(1) when inputs are unchanged thanks to memoization.

**`createSelector` memoization** (practice P2 writes it by hand and matches the real one exactly): level 1, if called with the same state object, return the last result; level 2, run the input selectors, and if all inputs are `===` the last ones, return the last result without running the projector. Gotcha: a projector that returns a new object/array every time (`.map`) is fine *because of* level 2, but an **input selector** that returns a new array every time (`s => s.items.filter(...)`) breaks memoization for everything downstream. Put filtering in the projector, not in input selectors.

### 3.1 Effects in depth
> **In one line:** an effect is `actions$ -> filter by type -> do async work -> map to a success/failure action`; choose the flattening operator on purpose.

| Effect for | Operator | Why (R21) |
|---|---|---|
| Load/search (latest wins) | `switchMap` | cancel stale requests |
| Save each item in order | `concatMap` | keep order, no overlap |
| Submit/login (ignore double clicks) | `exhaustMap` | ignore while busy |
| Delete many independent items | `mergeMap` | parallel |

**Must-know gotchas:**
- **`catchError` inside the inner pipe**, never on the outer `actions$` pipe: an error that reaches the outer stream completes the effect, and it never runs again. (NgRx re-subscribes failed effects up to 10 times by default via `defaultEffectsErrorHandler`, but don't rely on it.) (From memory, not run on the box; the ComponentStore test in §5 shows the "still alive after error" property for its effect.)
- `{ dispatch: false }` for effects that only navigate, log or show a toast.
- `{ functional: true }` + `inject()` defaults is the v15+ style used above; class effects with `@Injectable` + `createEffect(() => ...)` still work.
- `concatLatestFrom(() => store.select(x))` (from `@ngrx/operators`) to read state inside an effect lazily.

### 3.2 Testing NgRx (from memory, not run on the box)
- **Reducers and selectors**: plain functions. `expect(reducer(state, action)).toEqual(...)`; `selector.projector(a, b)` tests the projector alone.
- **Effects**: `provideMockActions(() => actions$)` from `@ngrx/effects/testing` + `HttpTestingController` or a mocked service; marble tests (R21).
- **Components**: `provideMockStore({ initialState, selectors: [{ selector: selectVm, value: ... }] })` from `@ngrx/store/testing` (its exports `MockStore`, `provideMockStore`, `createMockStore` were seen in the installed package).

## 4. NgRx Entity: collections done right
> **In one line:** store lists as `{ ids, entities }` so you can find one item by id in O(1), update one without copying all, and keep a stable order; the adapter gives you tested helpers (`addOne`, `setAll`, `updateOne`, `upsertOne`, `removeOne`, ...).
>
> **Picture:** a library: a catalog (`ids`, the shelf order) plus a drawer of index cards keyed by book number (`entities`). To find a book you go straight to its card instead of walking the shelf.

**New terms:**
- **Normalized state**: each entity stored once, by id; other places store ids, not copies (like foreign keys in SQL, and the same reason: one place to update).
- **`selectId`**: how to read the id (`v => v.imo`); default `x => x.id`.
- **`sortComparer`**: if given, `ids` stay sorted (insert cost O(log n) search + O(n) array insert); if not, insertion order.

**Exact semantics, checked:** a hand model of the unsorted adapter (above in `c_entity_random`; `addOne` ignores an existing id, `setOne` replaces or appends, `upsertOne` merges or appends, `updateOne` merges only if it exists, `removeOne`, `removeAll`) vs the real `createEntityAdapter` on 3,000 random programs:

```ts
import { createEntityAdapter, EntityState } from '@ngrx/entity';
// Hand model of the UNSORTED entity adapter: ids keep insertion order, entities is a lookup map
interface Row { id: number; name: string; flag?: string }
type S = { ids: number[]; entities: Record<number, Row> };
const model = {
  addOne: (s: S, r: Row): S => (r.id in s.entities ? s : { ids: [...s.ids, r.id], entities: { ...s.entities, [r.id]: r } }),
  setOne: (s: S, r: Row): S => ({ ids: r.id in s.entities ? s.ids : [...s.ids, r.id], entities: { ...s.entities, [r.id]: r } }),
  upsertOne: (s: S, r: Row): S => (r.id in s.entities ? { ids: s.ids, entities: { ...s.entities, [r.id]: { ...s.entities[r.id], ...r } } } : model.addOne(s, r)),
  updateOne: (s: S, id: number, changes: Partial<Row>): S => (id in s.entities ? { ids: s.ids, entities: { ...s.entities, [id]: { ...s.entities[id], ...changes } } } : s),
  removeOne: (s: S, id: number): S => { if (!(id in s.entities)) return s; const e = { ...s.entities }; delete e[id]; return { ids: s.ids.filter((x) => x !== id), entities: e }; },
  removeAll: (s: S): S => ({ ids: [], entities: {} }),
};
const adapter = createEntityAdapter<Row>();
let programs = 0, ops = 0, mism = 0, refMism = 0; const sameRefStats: Record<string, [number, number]> = {};
const rnd = (n: number) => Math.floor(Math.random() * n);
for (let p = 0; p < 3000; p++) {
  let real: EntityState<Row> = adapter.getInitialState(), mine: S = { ids: [], entities: {} };
  for (let k = 0; k < 20; k++) {
    const op = ['addOne', 'setOne', 'upsertOne', 'updateOne', 'removeOne', 'removeAll'][Math.min(5, rnd(11) >> 1)];
    const id = rnd(6), row: Row = rnd(2) ? { id, name: 'n' + rnd(4) } : { id, name: 'n' + rnd(4), flag: rnd(2) ? 'IN' : 'SG' };
    const before = real, beforeMine = mine;
    switch (op) {
      case 'addOne': real = adapter.addOne(row, real); mine = model.addOne(mine, row); break;
      case 'setOne': real = adapter.setOne(row, real); mine = model.setOne(mine, row); break;
      case 'upsertOne': real = adapter.upsertOne(row, real); mine = model.upsertOne(mine, row); break;
      case 'updateOne': { const ch = { name: 'u' + rnd(4) }; real = adapter.updateOne({ id, changes: ch }, real); mine = model.updateOne(mine, id, ch); break; }
      case 'removeOne': real = adapter.removeOne(id, real); mine = model.removeOne(mine, id); break;
      case 'removeAll': real = adapter.removeAll(real); mine = model.removeAll(mine); break;
    }
    ops++;
    const sr = sameRefStats[op] ??= [0, 0]; if (real === before) sr[0]++; else sr[1]++;
    if ((real === before) !== (mine === beforeMine)) refMism++;
    const norm = (s: any) => JSON.stringify({ ids: s.ids, entities: s.ids.map((i: number) => s.entities[i]) });
    if (norm(real) !== norm(mine) || Object.keys(real.entities).length !== real.ids.length) { mism++; if (mism < 3) console.log('MISMATCH', op, row, norm(real), norm(mine)); }
  }
  programs++;
}
console.log(`entity adapter vs hand model: ${programs} programs, ${ops} ops, state mismatches: ${mism}, "same object returned" mismatches: ${refMism}`);
console.log('same state object returned (no-op) vs new object, per op:');
for (const [op, [same, nw]] of Object.entries(sameRefStats)) console.log(`  ${op.padEnd(10)} same=${same} new=${nw}`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
entity adapter vs hand model: 3000 programs, 60000 ops, state mismatches: 0, "same object returned" mismatches: 0
same state object returned (no-op) vs new object, per op:
  removeAll  same=0 new=5447
  upsertOne  same=0 new=10877
  addOne     same=3548 new=7278
  updateOne  same=7379 new=3584
  setOne     same=0 new=10881
  removeOne  same=7425 new=3581
```

**What the "same object" column teaches (real):** `addOne` of an existing id, `updateOne`/`removeOne` of a missing id return **the very same state object**, so selectors and OnPush views do nothing. `setOne`, `upsertOne` and `removeAll` **always** return a new object, even when nothing really changed (`removeAll` on an empty collection, `setOne` with identical values). In a hot path (a WebSocket pushing the same row every second), prefer `updateOne`/`addOne` or compare first, or every push re-runs selectors.

**Cost table:**

| Operation | Plain array | Entity state |
|---|---|---|
| find by id | O(n) | O(1) |
| update one | O(n) copy + find | O(1) map copy (shallow, O(n) keys) + no ids change |
| remove one | O(n) | O(n) (ids filter) |
| keep sorted on insert | O(n log n) re-sort | O(n) insert at position |

(The entities object spread is a shallow copy, so "O(1)" is really O(n) pointer copies, but no item objects are copied and no array search happens.)

**SQL tie-in:** `ids` = an ordered index, `entities` = a primary-key hash index. Normalizing (bookings store `vesselImo`, not a vessel copy) = 3NF; it removes update anomalies, exactly like in your Oracle schemas.

## 5. ComponentStore: local state for one component
> **In one line:** `ComponentStore<T>` is a small store you **provide in a component**, so each instance of that component gets its own store, and it's destroyed with the component; it has `select`/`selectSignal`, `updater`, `patchState` and `effect`.
>
> **Picture:** a restaurant table's own order pad, versus the kitchen's master board. Each table writes on its own pad; when the guests leave, the pad goes in the bin.

```ts
import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, Injectable, inject } from '@angular/core';
import { ComponentStore } from '@ngrx/component-store';
import { tapResponse } from '@ngrx/operators';
import { Observable, switchMap, tap } from 'rxjs';
import { API, V, Vessel } from './lib_h.js';

// ComponentStore: a small store that lives and dies with ONE component (provided in the component's providers)
interface PagerState { page: number; size: number; rows: Vessel[]; total: number; loading: boolean; error: string | null }
@Injectable()
export class VesselPagerStore extends ComponentStore<PagerState> {
  private http = inject(HttpClient);
  constructor() { super({ page: 0, size: 2, rows: [], total: 0, loading: false, error: null }); }
  readonly vm$ = this.select(({ page, rows, total, loading, error }) => ({ page, names: rows.map((r) => r.name).join(','), total, loading, error }));
  readonly vm = this.selectSignal((s) => `page ${s.page} [${s.rows.map((r) => r.name).join(',')}] of ${s.total}${s.loading ? ' (loading)' : ''}${s.error ? ' ERROR ' + s.error : ''}`);
  readonly setPage = this.updater((s, page: number) => ({ ...s, page }));
  // effect: takes a value or an Observable of values; switchMap cancels the previous page request
  readonly loadPage = this.effect((page$: Observable<number>) => page$.pipe(
    tap((page) => this.patchState({ page, loading: true, error: null })),
    switchMap((page) => this.http.get<{ content: Vessel[]; totalElements: number }>(`${API}/vessels`, { params: { page, size: 2 } }).pipe(
      tapResponse({ next: (r) => this.patchState({ rows: r.content, total: r.totalElements, loading: false }),
                    error: (e: any) => this.patchState({ loading: false, error: e.error?.error ?? 'failed' }) })))));
}
@Component({ selector: 'vessel-pager', providers: [VesselPagerStore], template: `{{ store.vm() }}` })
class VesselPager { store = inject(VesselPagerStore); }

TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
const ctl = TestBed.inject(HttpTestingController);
const f = TestBed.createComponent(VesselPager), store = f.componentInstance.store;
const show = async (l: string) => { await f.whenStable(); console.log(l.padEnd(28), '|', f.nativeElement.textContent); };
const vm$log: string[] = []; store.vm$.subscribe((v) => vm$log.push(JSON.stringify(v)));
store.loadPage(0); await show('loadPage(0)');
ctl.expectOne(`${API}/vessels?page=0&size=2`).flush({ content: [V('1', 'A'), V('2', 'B')], totalElements: 5 }); await show('page 0 answered');
store.loadPage(1); store.loadPage(2); await show('loadPage(1) then (2) fast');
const reqs = ctl.match(() => true); console.log('requests:', reqs.map((r) => `${r.request.urlWithParams} cancelled=${r.cancelled}`).join(' | '));
reqs[1].flush({ content: [V('5', 'E')], totalElements: 5 }); await show('page 2 answered');
store.loadPage(9); ctl.expectOne(`${API}/vessels?page=9&size=2`).flush({ error: 'page out of range' }, { status: 400, statusText: 'x' }); await show('bad page');
store.loadPage(0); ctl.expectOne(`${API}/vessels?page=0&size=2`).flush({ content: [V('1', 'A'), V('2', 'B')], totalElements: 5 }); await show('after an error, effect still alive');
f.destroy();
store.loadPage(1); console.log('after component destroy, loadPage(1) sent requests:', ctl.match(() => true).length);
console.log('vm$ emissions:', vm$log.length);
ctl.verify();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
loadPage(0)                  | page 0 [] of 0 (loading)
page 0 answered              | page 0 [A,B] of 5
loadPage(1) then (2) fast    | page 2 [A,B] of 5 (loading)
requests: /api/vessels?page=1&size=2 cancelled=true | /api/vessels?page=2&size=2 cancelled=false
page 2 answered              | page 2 [E] of 5
bad page                     | page 9 [E] of 5 ERROR page out of range
after an error, effect still alive | page 0 [A,B] of 5
after component destroy, loadPage(1) sent requests: 0
vm$ emissions: 10
```

**Dry run:**
1. `loadPage(0)` -> `patchState({loading: true})` -> view shows `(loading)`; the request has `page=0&size=2`.
2. Answered -> `[A,B] of 5`.
3. `loadPage(1)` then `loadPage(2)` immediately -> the controller shows page 1 **`cancelled=true`** and page 2 pending: the effect's `switchMap` cancelled the stale page. The view already says `page 2` (set in `tap`) while still showing old rows: decide whether to clear rows on page change.
4. Page 2 answered -> `[E]`.
5. A 400 -> `tapResponse`'s `error` set the message; **the effect stayed alive** (`loadPage(0)` worked afterwards). `tapResponse` (from `@ngrx/operators`) catches inside, which is why. A plain `tap` + an error would have killed the effect stream.
6. After `fixture.destroy()`, `loadPage(1)` sent **0** requests: the store was destroyed with the component (`providers: [VesselPagerStore]` = one store per component instance, R19 element injector), and its effects were unsubscribed.

**ComponentStore vs global Store:** no actions or reducers, just methods; no devtools by default; perfect for complex but local UI (a grid, a wizard, a map panel). In new v22 code, a SignalStore provided at component level gives the same scoping with signals.

## 6. NgRx SignalStore
> **In one line:** `signalStore(withState(...), withComputed(...), withMethods(...), withHooks(...))` builds a store class from features; every state field becomes a signal; `patchState` updates; `rxMethod` connects RxJS pipelines; plugins add entities (`withEntities`) and events.
>
> **Picture:** Lego. Each `with...` block adds a part: state, derived values, methods, lifecycle hooks, an entity collection. Snap them together into one store.

**New terms:**
- **`withState`**: initial state; each top-level key becomes a signal (`store.query()`); nested objects become `DeepSignal`s (`store.filter.flag()`).
- **`withComputed`**: derived signals.
- **`withMethods`**: methods that call `patchState(store, partial | updater)`.
- **`rxMethod<T>(pipe(...))`**: a method you can call with a value, a **signal** (re-runs when it changes) or an Observable; inside is a normal RxJS pipe (debounce, switchMap).
- **`withHooks({ onInit, onDestroy })`**: lifecycle.
- **`withEntities<T>()`**: adds `ids`, `entityMap`, `entities` and updaters like `setAllEntities`, `updateEntity`, `addEntity`, `removeEntity` (read from the installed `@ngrx/signals/entities` exports).
- **`signalStoreFeature`**: package several `with...` into one reusable feature (practice P3).
- **`protectedState`** (default `true`): outside code can't `patchState` the store (checked by TypeScript; see below).

v22.0.1 exports seen in the installed package: `signalStore, signalState, signalStoreFeature, withState, withComputed, withMethods, withHooks, withProps, withLinkedState, withFeature, patchState, getState, watchState, signalMethod, deepComputed`; plus sub-packages `entities`, `events` (`event`, `eventGroup`, `withReducer`, `withEventHandlers`, `injectDispatch`: Redux-style events on top of SignalStore), `rxjs-interop` (`rxMethod`), `resource` and `testing` (`unprotected`).

```ts
import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { computed, inject } from '@angular/core';
import { getState, patchState, signalStore, withComputed, withHooks, withMethods, withState } from '@ngrx/signals';
import { setAllEntities, updateEntity, withEntities } from '@ngrx/signals/entities';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { tapResponse } from '@ngrx/operators';
import { debounceTime, distinctUntilChanged, pipe, switchMap, tap } from 'rxjs';
import { API, V, Vessel } from './lib_h.js';

export const VesselSignalStore = signalStore(
  { providedIn: 'root' },
  withEntities<Vessel>(),                                                   // adds ids(), entityMap(), entities()
  withState({ query: '', loading: false, error: null as string | null }),
  withComputed(({ entities, query }) => ({
    count: computed(() => entities().length),
    sgCount: computed(() => entities().filter((v) => v.flag === 'SG').length),
  })),
  withMethods((store, http = inject(HttpClient)) => ({
    setQuery(query: string) { patchState(store, { query }); },
    // rxMethod: feed it a value, a signal or an Observable; the RxJS pipe decides debounce/cancel
    search: rxMethod<string>(pipe(
      debounceTime(300), distinctUntilChanged(),
      tap(() => patchState(store, { loading: true, error: null })),
      switchMap((q) => http.get<Vessel[]>(`${API}/vessels`, { params: { q } }).pipe(
        tapResponse({ next: (vs) => patchState(store, setAllEntities(vs, { selectId: (v) => v.imo }), { loading: false }),
                      error: (e: any) => patchState(store, { loading: false, error: e.error?.error ?? 'failed' }) }))))),
    rename(imo: string, name: string) { patchState(store, updateEntity({ id: imo, changes: { name } }, { selectId: (v: Vessel) => v.imo })); },
  })),
  withHooks({ onInit(store) { store.search(store.query); } }),             // search re-runs whenever the query SIGNAL changes
);

TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
const ctl = TestBed.inject(HttpTestingController), store = TestBed.inject(VesselSignalStore);
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
const show = (l: string) => console.log(l.padEnd(34), '|', JSON.stringify({ names: store.entities().map((v) => v.name), count: store.count(), sg: store.sgCount(), loading: store.loading(), error: store.error() }));
TestBed.tick(); await sleep(350); console.log('initial query "" sent:', ctl.match(() => true).map((r) => r.request.urlWithParams).join(','));
store.setQuery('m'); TestBed.tick(); await sleep(100); store.setQuery('ma'); TestBed.tick(); await sleep(100); store.setQuery('mae'); TestBed.tick(); await sleep(350);
const r = ctl.match(() => true); console.log('typed m, ma, mae within 300 ms -> requests:', r.map((x) => x.request.urlWithParams).join(','));
show('loading');
r[0].flush([V('1', 'MAERSK A', 'SG'), V('2', 'MAERSK B')]); show('answered');
store.rename('2', 'MAERSK BETA'); show("rename('2')");
console.log('getState():', JSON.stringify(getState(store)));
// protectedState (default true) is a COMPILE-TIME guard (see e_protected.err.ts); 'as any' gets around it at runtime:
(store as any).query.set('hack'); console.log('after (store as any).query.set("hack"): query =', store.query());
patchState(store as any, { query: 'outside' }); console.log('after patchState(store as any, ...): query =', store.query());
ctl.match(() => true); ctl.verify();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial query "" sent: /api/vessels?q=
typed m, ma, mae within 300 ms -> requests: /api/vessels?q=mae
loading                            | {"names":[],"count":0,"sg":0,"loading":true,"error":null}
answered                           | {"names":["MAERSK A","MAERSK B"],"count":2,"sg":1,"loading":false,"error":null}
rename('2')                        | {"names":["MAERSK A","MAERSK BETA"],"count":2,"sg":1,"loading":false,"error":null}
getState(): {"entityMap":{"1":{"imo":"1","name":"MAERSK A","flag":"SG"},"2":{"imo":"2","name":"MAERSK BETA","flag":"IN"}},"ids":["1","2"],"query":"mae","loading":false,"error":null}
after (store as any).query.set("hack"): query = hack
after patchState(store as any, ...): query = outside
```

**Dry run:**
1. `onInit` calls `store.search(store.query)` with the **signal itself**, so `rxMethod` re-runs whenever `query` changes. After the initial `""` passes the 300 ms debounce -> request `q=`.
2. Typing `m`, `ma`, `mae` within 300 ms -> `debounceTime` drops the first two -> **one** request `q=mae`. (`TestBed.tick()` runs the effect that feeds the signal into the pipe.)
3. Flush -> `setAllEntities(..., { selectId })` fills `ids`/`entityMap`; `count`/`sgCount` recompute.
4. `updateEntity` renames vessel 2.
5. `getState(store)` gives a plain snapshot (good for logging or persisting).
6. **Protection is compile-time only (real finding):** with `(store as any)`, both `query.set('hack')` and `patchState` from outside **worked at runtime**. TypeScript is what stops it:

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r25/e_protected.err.ts:4:12 - error TS2345: Argument of type '{ count: Signal<number>; } & StateSource<{ count: number; }>' is not assignable to parameter of type 'WritableStateSource<{ count: number; }>'.
  The types of '[STATE_SOURCE].count' are incompatible between these types.
    Type 'Signal<number>' is missing the following properties from type 'WritableSignal<number>': set, update, asReadonly, [ɵWRITABLE_SIGNAL]

4 patchState(store, { count: 1 });   // from a component: not allowed
             ~~~~~
t/r25/e_protected.err.ts:5:13 - error TS2339: Property 'set' does not exist on type 'Signal<number>'.

5 store.count.set(1);                // the state signals are read-only from outside
              ~~~
```

So: keep `strict` on, don't use `as any` on stores, and review for it. To test a protected store's state directly, the package provides `unprotected(store)` in `@ngrx/signals/testing`.

**SignalStore vs NgRx Store:**

| | NgRx Store | SignalStore |
|---|---|---|
| Change via | actions + reducers | methods + `patchState` (or the events plugin) |
| Read via | selectors (Observables, or `selectSignal`) | signals directly |
| Boilerplate | more (actions, reducer, selectors, effects) | less |
| Devtools / action log | built in (`@ngrx/store-devtools`) | via community/plugins (from memory) |
| Scope | global (feature states) | root or component-level (`providers: [Store]`) |
| Best for | large apps needing strict event traceability | most new v22 feature stores |

## 7. Optimistic updates
> **In one line:** update the screen immediately as if the server said yes, send the request, and **undo only your own change** if the server says no.
>
> **Picture:** a waiter writes "1 coffee" on your bill as soon as you order (optimistic). If the kitchen has no coffee, the waiter crosses out *that one line*, not the whole bill.

**New terms:**
- **Optimistic update**: apply first, confirm later. Feels instant. Good when failures are rare (rename, toggle, reorder).
- **Pessimistic update**: wait for the server, then update. Safer for money, bookings, anything with business rules on the server.
- **Rollback**: undoing a failed optimistic change.

```ts
import { HttpClient, provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
// TEST-ONLY: on the server test DOM (domino) the built-in XSRF interceptor reads document.cookie for PUT/DELETE to
// relative URLs and fails with 'NotYetImplemented'; a browser has cookies, so real apps don't need withNoXsrfProtection().
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Injectable, inject, signal } from '@angular/core';
import { API, V, Vessel } from './lib_h.js';

// Optimistic update: change the screen first, send the request, undo only if it fails
@Injectable({ providedIn: 'root' })
export class OptimisticVessels {
  private http = inject(HttpClient);
  readonly list = signal<Vessel[]>([V('1', 'ESSEX'), V('2', 'EVER GIVEN'), V('3', 'MSC GULSUN')]);
  readonly toast = signal('');
  // WRONG: remember the whole list, restore it on error -> wipes other changes made meanwhile
  renameSnapshot(imo: string, name: string) {
    const snapshot = this.list();
    this.list.update((l) => l.map((v) => (v.imo === imo ? { ...v, name } : v)));
    this.http.put(`${API}/vessels/${imo}`, { name }).subscribe({ error: (e) => { this.list.set(snapshot); this.toast.set(`rename of ${imo} failed`); } });
  }
  // RIGHT: undo only what THIS call changed, and only if nobody changed that field again since
  rename(imo: string, name: string) {
    const old = this.list().find((v) => v.imo === imo)!.name;
    this.list.update((l) => l.map((v) => (v.imo === imo ? { ...v, name } : v)));
    this.http.put(`${API}/vessels/${imo}`, { name }).subscribe({ error: () => {
      this.list.update((l) => l.map((v) => (v.imo === imo && v.name === name ? { ...v, name: old } : v)));
      this.toast.set(`rename of ${imo} failed, undone`); } });
  }
  remove(imo: string) {
    const idx = this.list().findIndex((v) => v.imo === imo), item = this.list()[idx];
    this.list.update((l) => l.filter((v) => v.imo !== imo));
    this.http.delete(`${API}/vessels/${imo}`).subscribe({ error: () => {
      this.list.update((l) => { const c = [...l]; c.splice(Math.min(idx, c.length), 0, item); return c; });   // put it back where it was
      this.toast.set(`delete of ${imo} failed, restored`); } });
  }
}
const names = (s: OptimisticVessels) => s.list().map((v) => v.name).join(', ');
for (const mode of ['renameSnapshot', 'rename'] as const) {
  TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [provideHttpClient(withNoXsrfProtection()), provideHttpClientTesting()] });
  const s = TestBed.inject(OptimisticVessels), ctl = TestBed.inject(HttpTestingController);
  console.log(`--- ${mode}: rename 1 (will FAIL) and rename 2 (will succeed), both in flight`);
  s[mode]('1', 'ESSEX X'); s[mode]('2', 'EVER GLORY'); console.log('  screen right away  :', names(s));
  ctl.expectOne(`${API}/vessels/2`).flush({}); ctl.expectOne(`${API}/vessels/1`).flush({ error: 'locked' }, { status: 409, statusText: 'Conflict' });
  console.log('  after server replies:', names(s), '|', s.toast()); ctl.verify();
}
TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [provideHttpClient(withNoXsrfProtection()), provideHttpClientTesting()] });
const s = TestBed.inject(OptimisticVessels), ctl = TestBed.inject(HttpTestingController);
console.log('--- optimistic delete of 2, server says 500');
s.remove('2'); console.log('  screen right away  :', names(s)); ctl.expectOne(`${API}/vessels/2`).flush(null, { status: 500, statusText: 'x' });
console.log('  after server replies:', names(s), '|', s.toast()); ctl.verify();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
--- renameSnapshot: rename 1 (will FAIL) and rename 2 (will succeed), both in flight
  screen right away  : ESSEX X, EVER GLORY, MSC GULSUN
  after server replies: ESSEX, EVER GIVEN, MSC GULSUN | rename of 1 failed
--- rename: rename 1 (will FAIL) and rename 2 (will succeed), both in flight
  screen right away  : ESSEX X, EVER GLORY, MSC GULSUN
  after server replies: ESSEX, EVER GLORY, MSC GULSUN | rename of 1 failed, undone
--- optimistic delete of 2, server says 500
  screen right away  : ESSEX, MSC GULSUN
  after server replies: ESSEX, EVER GIVEN, MSC GULSUN | delete of 2 failed, restored
```

**Dry run (the bug and the fix):**
1. `renameSnapshot`: rename 1 and rename 2 both show instantly. Rename 2 succeeds, rename 1 fails (409). The rollback restores the **snapshot taken before rename 1**, which was taken before rename 2 too, so `EVER GLORY` **disappears from the screen even though the server saved it**. The screen and the DB now disagree.
2. `rename` (fixed): the rollback undoes only vessel 1's name, and only if it's still the optimistic value (`v.name === name`, so a newer edit isn't overwritten). Result: `ESSEX, EVER GLORY, MSC GULSUN`: correct.
3. Optimistic delete: removed at once; on 500 it's put back **at its old index**, with a toast.

**Rules to say in interviews:** roll back per item, not by snapshot; tell the user (toast) on rollback; for creates, use a temporary client id and swap it for the server id on success; after success, prefer the server's response (it may have normalized the data); never do optimistic for actions the server often rejects (a booking with credit checks).

**Spring tie-in:** concurrent edits need **optimistic locking** on the server too: `@Version` on the JPA entity, send the version with the PUT, Spring returns 409 on `OptimisticLockException`. The 409 in the test is exactly that case; the UI should then reload that vessel.

## 8. Cache invalidation for server state
> **In one line:** cached server data needs a **freshness rule** (stale after N seconds), **de-duplication** (two screens asking at once = one request) and **invalidation** (after a write, mark related queries as stale), usually by **tags**.
>
> **Picture:** milk in your fridge: it has an expiry date (stale time), you don't buy two bottles because two family members asked at the same time (de-dup), and if someone tells you the milk went bad, you throw out every bottle from that batch (invalidate by tag).

Practice P4 builds this `QueryCache` and the real run shows: 2 screens at once -> 1 request; at 0.5 s (fresh) -> none; at 1.5 s (stale, staleMs=1000) -> refetch; `invalidate('vessels')` -> refetches `/api/vessels` and `/api/vessels/1` but **not** `/api/ports`.

**Strategies:**

| Strategy | How | When |
|---|---|---|
| Time-based (TTL / stale time) | refetch when older than N | reference data, dashboards |
| Invalidate on write | after POST/PUT/DELETE succeeds, invalidate tags | your own edits |
| Update cache from the response | put the PUT response into the cache (no refetch) | when Spring returns the saved entity |
| Server push | WebSocket/SSE says "vessel 7 changed" -> invalidate `vessel:7` (R29) | multi-user screens (port operations) |
| Stale-while-revalidate | show cached data immediately, refetch in background | lists users revisit often |

**In NgRx terms:** invalidation = an effect that listens to `[Vessel API] Rename Success` and dispatches `[Vessels] Load` (or updates the entity from the response). In SignalStore: a method that calls the API and then `patchState(store, updateEntity(...))`.

**Gotchas:** clear all caches on logout (user A's data must not show to user B on a shared terminal); key by URL **with** params; failed requests must not be cached (P4 deletes the entry on error, the R24 cache did the same).

## 9. Common mistakes
1. Storing derived data (filtered lists, totals) in state: it gets out of sync. Compute it.
2. Mutating state (`push`, `obj.x = 1`) in reducers or `update()`: OnPush/signals don't see it; NgRx dev mode throws (shown above).
3. Copying server data into many stores: two sources of truth. Normalize (entity) or use one cache.
4. Putting everything in NgRx "because the project uses NgRx": form drafts and hover state belong in the component.
5. Commands as actions (`[Vessels] Set Loading True`): use events (`[Vessels Page] Opened`), let reducers decide.
6. `catchError` on the outer effect stream: the effect dies after the first error.
7. Input selectors that create new arrays: memoization breaks downstream.
8. Snapshot rollback for optimistic updates (shown above).
9. `as any` on a SignalStore to patch it from outside.
10. Forgetting to clear caches/stores on logout.

## 10. Interview questions
1. **Server state vs client state?** Server state is a cache of DB data (stale, needs invalidation); client state is owned by the UI. Use different tools.
2. **When would you introduce NgRx?** Many components/features change the same state, you need traceability (action log, devtools, time travel), a large team needs one strict pattern. Not for a CRUD screen.
3. **Explain the NgRx data flow.** Component dispatches action -> reducers compute new state (pure) -> selectors derive data -> components re-render; effects listen for actions, do side effects, dispatch result actions.
4. **Why must reducers be pure and immutable?** Predictable, testable, enables memoized selectors and `===` change detection; NgRx freezes state in dev to catch mutations.
5. **How does `createSelector` memoize?** Same state -> last result; else same input results (`===`) -> last result without running the projector. Default memory = 1 (last args only).
6. **Entity adapter benefits?** O(1) lookups, normalized data, tested CRUD helpers, sorted ids, ready selectors (`selectAll`, `selectEntities`, `selectIds`, `selectTotal`).
7. **ComponentStore vs Store?** Local, provided per component, destroyed with it, methods not actions.
8. **What is SignalStore?** Signals-first store built from features (`withState`, `withComputed`, `withMethods`, `withHooks`, `withEntities`, custom `signalStoreFeature`); `patchState`; `rxMethod` for RxJS; protected state by default (compile-time).
9. **How do you do optimistic updates safely?** Apply, send, roll back only that item if it's still the optimistic value, notify, reconcile with the server response; use `@Version` on Spring for conflicts.
10. **How do you invalidate cached data?** Tags + invalidate on write success, TTL, update-from-response, server push.
11. **switchMap vs exhaustMap vs concatMap in effects?** Latest-wins loads, ignore-while-busy submits, ordered saves.
12. **How do you test NgRx?** Reducers/selectors as pure functions (`projector`), effects with mock actions + marbles, components with `provideMockStore`.

## 11. Scenario questions + fixes made after runs
**Scenarios:**
1. **"After renaming two vessels quickly, one name reverts though the DB has it."** -> Snapshot rollback; switch to per-item rollback (§7).
2. **"The dashboard calls `/api/vessels` four times on load."** -> Four widgets each fetch; put a de-duplicating cache in front (P4) or load once in a store and select.
3. **"A grid component is used twice on one page and both instances share selection."** -> The store is `providedIn: 'root'`; provide it in the component's `providers` (ComponentStore / component-level SignalStore).
4. **"After the first HTTP error, the Load button does nothing anymore."** -> `catchError` on the outer effect pipe (or plain `tap` in ComponentStore); move it inside / use `tapResponse`.
5. **"Port operations screen must show changes from other users."** -> Server push (WebSocket/SSE, R29) that updates the entity or invalidates tags; plus `@Version` for edit conflicts.
6. **"OnPush list doesn't update after `addVessel`."** -> The reducer/`update` mutated the array; return a new array.

**Fixes made after runs (honest log):**
- `b_ngrx`: the "mutating reducer" check first crashed the process (`TypeError: Cannot add property 0, object is not extensible` reported by RxJS as unhandled), because I expected `dispatch()` to throw. Added `config.onUnhandledError` to print it instead, and rewrote §3 point 6 to explain why it doesn't come out of `dispatch()`.
- `c_entity_random`: first run failed with "The injectable 'ActionsSubject' needs to be compiled using the JIT compiler" because `@ngrx/entity` imports `@ngrx/store`, whose partially compiled classes need `@angular/compiler` loaded; added `import '@angular/compiler'` at the top (test setup only).
- `e_signal_store`: I expected writes from outside via `as any` to throw at runtime; they didn't (`query = hack`, `query = outside`). I changed the test to print the values and added `e_protected.err.ts` to show the compile-time protection.
- `f_optimistic`: PUT/DELETE requests failed instantly with `NotYetImplemented`: the built-in XSRF interceptor reads `document.cookie` for non-GET requests to relative URLs, and the server test DOM (domino) doesn't implement cookies. Added `withNoXsrfProtection()` **in the test only**, with a comment; a browser doesn't need it.
- Removed unused imports after the first runs (no output change).

## 12. Revision summary
- Two kinds of state: server (a cache: stale, de-dup, invalidate) and client (UI-owned). Never store derived data.
- Default: a root service with a private `signal` + read-only `computed` + methods. Beware no-op writes creating new objects (real: recomputed).
- NgRx Store: actions (events) -> pure reducers -> memoized selectors; effects for side effects (pick switch/concat/exhaust/merge; catch inside). Dev mode freezes state (real `TypeError`).
- Entity: `{ids, entities}`, O(1) lookup; adapter semantics matched a hand model on 60,000 random ops; `setOne/upsertOne/removeAll` always return new objects.
- ComponentStore: per-component, destroyed with it (real: 0 requests after destroy), `tapResponse` keeps effects alive.
- SignalStore: `withState/withComputed/withMethods/withHooks/withEntities`, `patchState`, `rxMethod` (debounce + switchMap real: 1 request for 3 keystrokes); protection is compile-time.
- Optimistic: per-item rollback (snapshot rollback lost a saved change in the real run); Spring `@Version` for conflicts.
- Cache invalidation: stale time, de-dup, tags, invalidate on write, clear on logout.

Practice: [day-R25-practice.md](day-R25-practice.md).
