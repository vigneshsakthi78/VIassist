# Fullstack Roadmap Day R28: Angular Performance and Testing (Change Detection Cost, Lazy Loading, Bundle Budgets, AOT, Virtual Scroll, Web Vitals, TestBed, Harnesses, HttpTestingController, Vitest, Playwright)

**Goal:** make Angular apps fast (small first download, cheap change detection, smooth long lists) and prove they work with the right kind of test at the right level, from a 1 ms pure-function test to a full browser E2E.

**Plan position:** Month 5, Angular advanced day 4. Builds on R18 (OnPush is the default in v22, signals, `track`), R22 (lazy routes, `canMatch`), R24 (`HttpTestingController`) and R26 (Material).

**How this note was verified:** two kinds of real runs. (1) A **real Angular CLI 22.3.0 project** (the `ng new` skeleton with `npm install`): real `ng build` production builds (bundle sizes, a lazy chunk, a **real budget failure**, real AOT compile errors) and real `ng test` with **Vitest 5.1.2 + jsdom** through `@angular/build:unit-test` (passing and failing runs). (2) Small programs compiled with `ngc` and run in node v24.22.1 in `TestBed` (server DOM): change-detection call counts, DOM size, Material **component harnesses**, `HttpTestingController`, `RouterTestingHarness`. Build tools print times in UTC (`...T07:12Z` = 12:42 IST). **Not run:** a real browser, so **no Lighthouse, Web Vitals, Chrome DevTools profiling or Playwright/Cypress runs**; CDK virtual scroll could not lay out in the server DOM (shown and explained). Those parts say **from memory, not run on the box**.

---

## Part A: Performance

## 1. Where Angular apps get slow
> **In one line:** three places: **loading** (too much JavaScript before the first screen), **change detection** (too much template work on every update), and **rendering** (too many DOM nodes); measure first, then fix the one that's actually slow.
>
> **Picture:** a restaurant: slow because the menu is a 300-page book (loading), because the waiter re-reads every table's order after each new customer (change detection), or because the tables are so crowded nobody can move (DOM size).

**New terms:**
- **Bundle**: a JavaScript file the build produces. **Initial** bundles load before the first screen; **lazy** chunks load later, on demand.
- **Raw size vs transfer size**: raw = bytes on disk (what the browser parses); transfer = after gzip/brotli over the network.
- **Change detection (CD)**: Angular checking templates for changed values and updating the DOM (R18).
- **Core Web Vitals**: Google's user-centred metrics: **LCP** (Largest Contentful Paint: main content visible, good ≤ 2.5 s), **INP** (Interaction to Next Paint: responsiveness, good ≤ 200 ms), **CLS** (Cumulative Layout Shift: visual stability, good ≤ 0.1).
- **Lighthouse**: Chrome's audit tool (performance, accessibility, best practices, SEO).

## 2. The cost of template expressions (real counts)
> **In one line:** a method call in a template runs on **every** check of that component (twice per check in dev mode); a pure pipe or a `computed` runs only when its inputs change.

```ts
import { ChangeDetectionStrategy, Component, Pipe, PipeTransform, computed, input, signal } from '@angular/core';
import { ScrollingModule } from '@angular/cdk/scrolling';

// 1) What runs on every change detection pass: method calls in templates vs computed vs pure pipes
let methodCalls = 0, pipeCalls = 0, computedRuns = 0;
@Pipe({ name: 'teuLabel' }) class TeuLabelPipe implements PipeTransform { transform(teu: number) { pipeCalls++; return teu >= 10000 ? 'ULCV' : 'feeder'; } }
@Component({
  selector: 'vessel-row', imports: [TeuLabelPipe], changeDetection: ChangeDetectionStrategy.Eager,   // Eager = the old "Default", checked every pass
  template: `{{ label() }} | {{ teu() | teuLabel }} | {{ cached() }} | {{ tick() }}`,
})
class VesselRow {
  teu = input(20000); tick = signal(0);
  label() { methodCalls++; return this.teu() >= 10000 ? 'ULCV' : 'feeder'; }                 // runs on EVERY check
  cached = computed(() => { computedRuns++; return this.teu() >= 10000 ? 'ULCV' : 'feeder'; }); // runs when teu changes
}
const f = TestBed.createComponent(VesselRow); await f.whenStable();
for (let i = 0; i < 10; i++) { f.componentInstance.tick.update((x) => x + 1); await f.whenStable(); }   // 10 unrelated changes
console.log(`after 1 render + 10 unrelated changes: method ${methodCalls} calls | pure pipe ${pipeCalls} | computed ${computedRuns}`);
f.componentRef.setInput('teu', 900); await f.whenStable();
console.log(`after the input really changed:        method ${methodCalls} calls | pure pipe ${pipeCalls} | computed ${computedRuns}`);

// 2) DOM size: 10,000 rows with @for vs CDK virtual scroll
interface Row { id: number; name: string }
const rows: Row[] = Array.from({ length: 10000 }, (_, i) => ({ id: i, name: 'VESSEL ' + i }));
@Component({ selector: 'all-rows', template: `<div class="list">@for (r of rows; track r.id) {<div class="row">{{ r.name }}</div>}</div>` })
class AllRows { rows = rows; }
@Component({
  selector: 'virtual-rows', imports: [ScrollingModule],
  template: `<cdk-virtual-scroll-viewport itemSize="48" style="height: 480px"><div *cdkVirtualFor="let r of rows; trackBy: byId" class="row">{{ r.name }}</div></cdk-virtual-scroll-viewport>`,
})
class VirtualRows { rows = rows; byId = (_: number, r: Row) => r.id; }
for (const C of [AllRows, VirtualRows]) {
  TestBed.resetTestingModule(); const t0 = performance.now(); const fx = TestBed.createComponent(C as any); await fx.whenStable(); const ms = performance.now() - t0;
  const el = fx.nativeElement as HTMLElement;
  console.log(`${C.name.padEnd(12)} rendered .row elements: ${el.querySelectorAll('.row').length} | total elements: ${el.querySelectorAll('*').length} | first render ${ms < 1000 ? 'under 1 s' : Math.round(ms) + ' ms'}`);
}
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
after 1 render + 10 unrelated changes: method 22 calls | pure pipe 1 | computed 1
after the input really changed:        method 24 calls | pure pipe 2 | computed 2
AllRows      rendered .row elements: 10000 | total elements: 10001 | first render under 1 s
VirtualRows  rendered .row elements: 0 | total elements: 3 | first render under 1 s
```

**Dry run (first two lines):**
1. The component is `Eager` (checked on every pass; in v22 the default is OnPush, R18, so `Eager` is set on purpose to show the worst case). 1 first render + 10 unrelated changes = **11 checks**, and the method ran **22 times**: **two calls per check**, because in dev mode Angular runs a second "check no changes" pass to catch expressions that change while being checked (the source of `ExpressionChangedAfterItHasBeenCheckedError`). Production runs it once.
2. The pure pipe ran **1** time and `computed` **1** time: their input (`teu`) didn't change, so cached values were reused.
3. When `teu` really changed: the method +2 (one more check), pipe +1, computed +1.

**Lesson:** a cheap method is fine; an expensive one (filtering 5,000 rows, formatting dates with `Intl`) inside a template multiplies by every check × every row. Move it to `computed` or a pure pipe. With OnPush + signals (the v22 default) components are checked far less often, which is why these rules matter most in older Eager/Default code.

**Related rules from R18 (real there):** `track item.id` instead of `track $index` (R18 measured 999 vs 0 of 1,000 rows reused; practice P1 here shows the user-visible bug), signals over mutable fields, `runOutsideAngular` for high-frequency events in zone apps.

## 3. Lazy loading, `@defer` and bundle budgets (real `ng build`)
> **In one line:** code you `import` at the top of a file goes into the same bundle; code you load with `import()` (lazy routes, `loadComponent`, `@defer`) becomes a separate chunk downloaded only when needed; **budgets** make the build fail when bundles grow too big.
>
> **Picture:** packing for a trip: put daily clothes in the cabin bag (initial bundle), the ski suit in the hold (lazy chunk) because you only need it in the mountains; the airline's weight limit (budget) stops you packing everything in the cabin.

The fresh `ng new` app, built for production:

```text
❯ Building...
✔ Building...
Initial chunk files | Names         |  Raw size | Estimated transfer size
main-OCH5SYOV.js    | main          | 219.15 kB |                60.12 kB
styles-5INURTSO.css | styles        |   0 bytes |                 0 bytes
                    | Initial total | 219.15 kB |                60.12 kB
Application bundle generation complete. [1.889 seconds] - 2026-12-09T07:12:25.626Z
Output location: /tmp/rr/app28/dist/demo-app
```

I then added a `Reports` page that imports a **1.28 MB data module** (40,000 fake port codes; it stands in for a heavy library like a chart or Excel package):

```ts
import { Routes } from '@angular/router';
import { Home } from './home';
import { Reports } from './reports/reports';          // EAGER: imported at the top -> part of main.js

export const routes: Routes = [
  { path: '', component: Home },
  { path: 'reports', component: Reports },
];
```

```text
❯ Building...
✔ Building...
Initial chunk files | Names         | Raw size | Estimated transfer size
main-O4RPJSXP.js    | main          |  1.50 MB |               564.12 kB
styles-5INURTSO.css | styles        |  0 bytes |                 0 bytes
                    | Initial total |  1.50 MB |               564.12 kB
Application bundle generation failed. [3.526 seconds] - 2026-12-09T07:12:43.090Z
▲ [WARNING] bundle initial exceeded maximum budget. Budget 500.00 kB was not met by 1.00 MB with a total of 1.50 MB.
✘ [ERROR] bundle initial exceeded maximum budget. Budget 1.00 MB was not met by 500.25 kB with a total of 1.50 MB.
exit 1
```

Same page, loaded lazily:

```ts
import { Routes } from '@angular/router';
import { Home } from './home';

export const routes: Routes = [
  { path: '', component: Home },
  { path: 'reports', loadComponent: () => import('./reports/reports').then((m) => m.Reports) },   // LAZY: own chunk
];
```

```text
❯ Building...
✔ Building...
Initial chunk files | Names         |  Raw size | Estimated transfer size
chunk-3HXGQVK6.js   | -             | 112.89 kB |                33.95 kB
main-HFPMI3BX.js    | main          | 108.42 kB |                27.83 kB
styles-5INURTSO.css | styles        |   0 bytes |                 0 bytes
                    | Initial total | 221.32 kB |                61.78 kB
Lazy chunk files    | Names         |  Raw size | Estimated transfer size
chunk-V4C64ZMS.js   | reports       |   1.28 MB |               503.86 kB
Application bundle generation complete. [2.893 seconds] - 2026-12-09T07:12:46.742Z
Output location: /tmp/rr/app28/dist/demo-app
exit 0
```

**What the three real builds show:**
1. Baseline: **219 kB raw / 60 kB transfer** for Angular + router + the starter page.
2. Eager import: `main` jumped to **1.50 MB raw / 564 kB transfer**; the default budgets in `angular.json` (`initial`: warning at 500 kB, **error at 1 MB**) produced a warning **and an error**, and the build **failed** (exit 1). That is what you want in CI: a teammate's innocent `import` can't silently triple your load time.
3. Lazy `loadComponent`: initial total back to **221 kB**, and a **lazy chunk `reports` of 1.28 MB** downloaded only when someone opens `/reports`. The initial code is now split into `main` + a shared `chunk-...` (code shared by main and the lazy chunk is pulled out so it isn't downloaded twice).

**Budgets in `angular.json`** (real config from the skeleton):

```json
"budgets": [
  { "type": "initial", "maximumWarning": "500kB", "maximumError": "1MB" },
  { "type": "anyComponentStyle", "maximumWarning": "4kB", "maximumError": "8kB" }
]
```

Other types: `bundle` (a named chunk), `anyScript`, `allScript`, `all`. Tighten them for your app (e.g. initial error at 600 kB) so regressions fail early.

**`@defer` (template-level lazy loading, v17+):** `@defer (on viewport) { <app-port-chart /> } @placeholder { <div class="chart-skeleton"></div> }` puts the chart's component and its imports in a separate chunk loaded when the placeholder scrolls into view (R18 drove `@defer` states in TestBed). Triggers: `on idle` (default), `viewport`, `interaction`, `hover`, `immediate`, `timer(2s)`, `when cond`; `prefetch on idle`. Use it for below-the-fold widgets and heavy dialogs (from memory, not built on the box).

**Finding what's big (from memory, not run on the box):** `ng build --stats-json` then `npx esbuild-visualizer --metadata dist/<app>/stats.json` (or `source-map-explorer`). Common culprits: moment.js with all locales (use `date-fns`/`Intl`), whole lodash (`lodash-es` per function), chart libraries, icon fonts, and eagerly imported feature modules.

## 4. AOT vs JIT (real)
> **In one line:** **AOT** (Ahead-of-Time) compiles templates to JavaScript during the build: smaller bundles (no compiler shipped), faster start, and **template errors fail the build**; **JIT** (Just-in-Time) compiles in the browser at runtime. AOT is the default since v9 and the only sensible choice for production.

A broken template, built with the real CLI:

```ts
@Component({ selector: 'app-home', template: `<h2>{{ titel }}</h2><app-vessel-card />` })
export class Home { title = 'Home'; }
```

```text
❯ Building...
✔ Building...
Application bundle generation failed. [1.607 seconds] - 2026-12-09T07:13:25.826Z
✘ [ERROR] TS2551: Property 'titel' does not exist on type 'Home'. Did you mean 'title'? [plugin angular-compiler]
    /tmp/rr/app28/src/app/home.ts:2:53:
      2 │ ... 'app-home', template: `<h2>{{ titel }}</h2><app-vessel-card />` })
        ╵                                   ~~~~~
✘ [ERROR] NG8001: 'app-vessel-card' is not a known element:
1. If 'app-vessel-card' is an Angular component, then verify that it is included in the '@Component.imports' of this component.
2. If 'app-vessel-card' is a Web Component then add 'CUSTOM_ELEMENTS_SCHEMA' to the '@Component.schemas' of this component to suppress this message. Find more at https://next.angular.dev/errors/NG8001 [plugin angular-compiler]
    /tmp/rr/app28/src/app/home.ts:2:66:
      2 │ ... 'app-home', template: `<h2>{{ titel }}</h2><app-vessel-card />` })
        ╵                                                ~~~~~~~~~~~~~~~~~~~
exit 1
```

Both mistakes (a typo'd property, TS2551 with "Did you mean 'title'?", and a component that isn't imported, NG8001) were caught **at build time**; with JIT they would only appear when a user opens that screen. (R25 also hit the JIT side for real: a partially compiled library, `@ngrx/entity`, needed `import '@angular/compiler'` in the node test before it would run, which is what happens when JIT compilation is needed at runtime.) Turn on `strictTemplates` (the default in new projects) so bindings are type-checked like TypeScript.

## 5. Long lists: virtual scrolling
> **In one line:** render only the rows that are visible (plus a small buffer) and reuse them as the user scrolls, so 10,000 rows cost about as much as 20.

The second half of the `a_render_cost` output above: rendering 10,000 rows with `@for` created **10,000 row elements** (10,001 in total). The CDK virtual scroll version created **0 rows**: in the server DOM there is no layout, so the viewport measures its height as 0 and decides nothing is visible. **In a browser** with a 480 px viewport and 48 px rows it renders about 10 visible rows plus a buffer, and swaps them while scrolling (from memory, not run on the box). That result is still a real lesson: **virtual scroll renders nothing during SSR** (R29), so server-rendered pages show an empty list until hydration. Give such lists a server-side first page or a skeleton.

```html
<cdk-virtual-scroll-viewport itemSize="48" class="h-[480px]">
  <div *cdkVirtualFor="let r of rows; trackBy: byId" class="row">{{ r.name }}</div>
</cdk-virtual-scroll-viewport>
```

**Rules:** fixed row height (`itemSize`) is simplest and fastest; variable heights need the experimental autosize strategy; combine with server paging for 100k+ rows (R26 P1); tables: `mat-table` doesn't virtualize by itself (use CDK virtual scroll with a fixed-height row layout, or server paging).

## 6. Measuring: Lighthouse, Web Vitals, profiling (from memory, not run on the box)
- **Lighthouse** (Chrome DevTools > Lighthouse, or `npx lighthouse https://... --view`) on a **production build**, mobile profile, incognito. Track LCP, TBT (proxy for INP in lab), CLS.
- **Real users**: the `web-vitals` library sends LCP/INP/CLS from real browsers to your monitoring (e.g. an endpoint in Spring, Grafana). Lab and field numbers differ; field data is the truth.
- **Angular DevTools** (browser extension): the profiler shows each change-detection cycle, which components were checked and how long they took; the injector tree view helps with DI issues.
- **Chrome Performance panel**: long tasks (> 50 ms) hurt INP; look for big scripting blocks after clicks.
- **Typical fixes per metric:** LCP: smaller initial JS (lazy, `@defer`), SSR/prerender (R29), `NgOptimizedImage` with `priority` on the hero image, preconnect to the API; INP: less work per click (move heavy work to a Web Worker, `computed` instead of methods, avoid giant synchronous loops); CLS: reserve space for images/ads/skeletons, set `width`/`height` (`NgOptimizedImage` enforces it).

## Part B: Testing

## 7. The testing pyramid for Angular
> **In one line:** many fast unit tests (pure functions, services, components with TestBed), fewer integration tests (a feature with routing/HTTP mocked), and a handful of E2E tests in a real browser for the critical journeys.
>
> **Picture:** a car factory: test every bolt (unit), each assembled engine on a bench (integration), and take a few finished cars for a road test (E2E). You can't road-test every bolt.

| Level | Angular tools | Speed | What it catches |
|---|---|---|---|
| Unit: pure functions, pipes, validators | Vitest/Jest, no TestBed | ~1 ms | logic bugs |
| Unit: services | TestBed + `HttpTestingController` / mocks | ms | API usage, mapping, error handling |
| Component | TestBed + `ComponentFixture` + harnesses | ms–tens of ms | template bindings, events, a11y attributes |
| Integration | TestBed with real router (`RouterTestingHarness`), real child components | tens of ms | wiring between pieces |
| E2E | **Playwright** (or Cypress) against `ng serve`/a deployed env + Spring | seconds | the whole system, browsers, CSS, real HTTP |

**Spring tie-in:** the same split as JUnit unit tests, `@WebMvcTest` slices with MockMvc (≈ component tests with `HttpTestingController`), `@SpringBootTest` + Testcontainers (≈ integration), and a few end-to-end smoke tests.

## 8. Vitest: the default test runner in new Angular projects (real `ng test`)
> **In one line:** in v22 `ng new` sets up **Vitest** (the real skeleton here came with `vitest` and `jsdom` in `package.json`; it became the default around v21, from memory) (fast, Jest-compatible API, `vi.fn`, fake timers) with jsdom via the `@angular/build:unit-test` builder; Karma/Jasmine is legacy, and Jest is still common in existing projects.

The specs I added to the real project:

```ts
// a pure function: the cheapest thing to test
export function teuClass(teu: number): 'feeder' | 'panamax' | 'ULCV' {
  if (!Number.isFinite(teu) || teu < 0) throw new Error(`invalid TEU ${teu}`);
  return teu < 3000 ? 'feeder' : teu < 10000 ? 'panamax' : 'ULCV';
}
```

```ts
import { teuClass } from './teu';

describe('teuClass', () => {
  it.each([[0, 'feeder'], [2999, 'feeder'], [3000, 'panamax'], [9999, 'panamax'], [10000, 'ULCV'], [24000, 'ULCV']] as const)(
    '%i TEU -> %s', (teu, expected) => { expect(teuClass(teu)).toBe(expected); });
  it('rejects negative and NaN', () => {
    expect(() => teuClass(-1)).toThrow('invalid TEU -1');
    expect(() => teuClass(NaN)).toThrow(/invalid/);
  });
});
```

```ts
import { Component, output, signal } from '@angular/core';
// emits the search term 300 ms after the user stops typing
@Component({ selector: 'app-search-box', template: `<input (input)="onInput($any($event.target).value)" />` })
export class SearchBox {
  search = output<string>();
  private timer: ReturnType<typeof setTimeout> | undefined;
  readonly typed = signal('');
  onInput(v: string) { this.typed.set(v); clearTimeout(this.timer); this.timer = setTimeout(() => this.search.emit(v.trim()), 300); }
}
```

```ts
import { TestBed } from '@angular/core/testing';
import { SearchBox } from './search-box';

describe('SearchBox', () => {
  beforeEach(() => vi.useFakeTimers());          // Vitest fake timers: control setTimeout without waiting
  afterEach(() => vi.useRealTimers());

  it('emits once, 300 ms after the last keystroke', () => {
    const fixture = TestBed.createComponent(SearchBox);
    const spy = vi.fn();                          // a mock function that records its calls
    fixture.componentInstance.search.subscribe(spy);
    const input: HTMLInputElement = fixture.nativeElement.querySelector('input');
    for (const v of ['m', 'ma', 'mae ']) { input.value = v; input.dispatchEvent(new Event('input')); vi.advanceTimersByTime(100); }
    expect(spy).not.toHaveBeenCalled();           // only 100 ms since the last key
    vi.advanceTimersByTime(200);
    expect(spy).toHaveBeenCalledTimes(1);
    expect(spy).toHaveBeenCalledWith('mae');      // trimmed
  });
});
```

**Real `ng test --watch=false --reporters=verbose`:**

```text
 RUN  v5.1.2 /tmp/rr/app28
 ✓ |demo-app| src/app/search-box.spec.ts > SearchBox > emits once, 300 ms after the last keystroke
 ✓ |demo-app| src/app/app.spec.ts > App > should create the app
 ✓ |demo-app| src/app/app.spec.ts > App > should render title
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > 0 TEU -> feeder
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > 2999 TEU -> feeder
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > 3000 TEU -> panamax
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > 9999 TEU -> panamax
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > 10000 TEU -> ULCV
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > 24000 TEU -> ULCV
 ✓ |demo-app| src/app/teu.spec.ts > teuClass > rejects negative and NaN
 Test Files  3 passed (3)
      Tests  10 passed (10)
   Start at  07:13:12
   Duration  755ms (environment 60%, setup 29%, tests 6%, import 3%, transform 2%, worker 1%)
```

**The same run after I planted a bug** (`teu < 3000` changed to `teu <= 3000`, then reverted):

```text
 RUN  v5.1.2 /tmp/rr/app28
 ❯ |demo-app| src/app/teu.spec.ts (7 tests | 1 failed) 10ms
   ❯ teuClass (7)
     × 3000 TEU -> panamax 5ms
⎯⎯⎯⎯⎯⎯⎯ Failed Tests 1 ⎯⎯⎯⎯⎯⎯⎯
 FAIL  |demo-app| src/app/teu.spec.ts > teuClass > 3000 TEU -> panamax
AssertionError: expected 'feeder' to be 'panamax' // Object.is equality
Expected: "panamax"
Received: "feeder"
 ❯ src/app/teu.spec.ts:5:64
      3| describe('teuClass', () => {
      4|   it.each([[0, 'feeder'], [2999, 'feeder'], [3000, 'panamax'], [9999, …
      5|     '%i TEU -> %s', (teu, expected) => { expect(teuClass(teu)).toBe(ex…
       |                                                                ^
      6|   it('rejects negative and NaN', () => {
      7|     expect(() => teuClass(-1)).toThrow('invalid TEU -1');
⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯[1/1]⎯
 Test Files  1 failed | 2 passed (3)
      Tests  1 failed | 9 passed (10)
   Start at  07:13:15
   Duration  843ms (environment 60%, setup 28%, tests 5%, transform 3%, import 3%, worker 1%)
```

**What this shows:**
1. `it.each` turns one test into 6 boundary cases (2999/3000, 9999/10000 are the boundaries: test the edges, the same habit as your JUnit `@ParameterizedTest`).
2. **Fake timers**: `vi.useFakeTimers()` + `vi.advanceTimersByTime(100)` make 300 ms debounce tests run instantly and deterministically; `vi.fn()` records calls (`toHaveBeenCalledTimes(1)`, `toHaveBeenCalledWith('mae')`).
3. TestBed works unchanged under Vitest (the starter `App` spec passed).
4. The planted off-by-one bug was caught by exactly the boundary case `3000 TEU -> panamax`, with a clear diff (`Expected "panamax", Received "feeder"`). That is the "mutation testing" idea: a good test suite fails when you deliberately break the code.

**Jest/Jasmine differences to know:** `vi.fn()` = `jest.fn()` = `jasmine.createSpy()`; `vi.spyOn(obj, 'm')` = `spyOn(obj, 'm')`; Jasmine's `fakeAsync`/`tick` need zone.js (gone from zoneless apps), so prefer Vitest fake timers or `await fixture.whenStable()`.

## 9. TestBed, ComponentFixture and component harnesses (real)
> **In one line:** `TestBed` builds a mini Angular app for one test; `ComponentFixture` gives you the component instance, its DOM and `whenStable()`; **component harnesses** let tests talk to Material components the way a user does ("set the input", "click the Search button") without depending on their internal DOM.
>
> **Picture:** testing a car radio on a bench (TestBed) instead of in the car; the harness is the radio's official button panel, so your test doesn't break when the manufacturer rewires the inside.

**New terms:**
- **`ComponentFixture<T>`**: `componentInstance`, `nativeElement`, `debugElement` (`query(By.css(...))`), `componentRef.setInput(name, v)`, `whenStable()`, `detectChanges()`.
- **`HttpTestingController`**: intercepts HTTP; `expectOne`, `match`, `flush`, `error`, `verify` (R24).
- **Component harness**: a test API for a component (`MatButtonHarness.isDisabled()`, `MatInputHarness.setValue()`), loaded with `TestbedHarnessEnvironment.loader(fixture)`. The same harness works in E2E environments too (CDK has Protractor/Selenium-style environments; Playwright via community packages, from memory).

```ts
import { Component, Injectable, inject, input, output, signal } from '@angular/core';
import { By } from '@angular/platform-browser';
import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestbedHarnessEnvironment } from '@angular/cdk/testing/testbed';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonHarness } from '@angular/material/button/testing';
import { MatInputModule } from '@angular/material/input';
import { MatInputHarness } from '@angular/material/input/testing';
import { FormsModule } from '@angular/forms';

const results: string[] = []; let passed = 0, failed = 0;
async function it(name: string, fn: () => Promise<void> | void) { try { await fn(); passed++; results.push(`  ok   ${name}`); } catch (e: any) { failed++; results.push(`  FAIL ${name}: ${e.message}`); } }
function expectEq<T>(actual: T, expected: T) { if (JSON.stringify(actual) !== JSON.stringify(expected)) throw new Error(`expected ${JSON.stringify(expected)} but got ${JSON.stringify(actual)}`); }

// ---- component under test ----
@Injectable({ providedIn: 'root' }) class VesselApi { private http = inject(HttpClient); search(q: string) { return this.http.get<string[]>('/api/vessels', { params: { q } }); } }
@Component({
  selector: 'vessel-search', imports: [MatButtonModule, MatInputModule, FormsModule],
  template: `
    <mat-form-field><mat-label>Vessel</mat-label><input matInput [(ngModel)]="q" /></mat-form-field>
    <button mat-flat-button [disabled]="q.length < 2 || busy()" (click)="run()">Search</button>
    <ul>@for (n of names(); track n) {<li>{{ n }}</li>}</ul>
    @if (error()) {<p class="err">{{ error() }}</p>}`,
})
class VesselSearch {
  private api = inject(VesselApi);
  title = input('Vessels'); searched = output<string>();
  q = ''; busy = signal(false); names = signal<string[]>([]); error = signal('');
  run() { this.busy.set(true); this.searched.emit(this.q);
    this.api.search(this.q).subscribe({ next: (n) => { this.names.set(n); this.busy.set(false); }, error: () => { this.error.set('Search failed'); this.busy.set(false); } }); }
}
const setup = async () => {
  TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(VesselSearch); await fixture.whenStable();
  return { fixture, ctl: TestBed.inject(HttpTestingController), loader: TestbedHarnessEnvironment.loader(fixture) };
};
await it('button is disabled until 2 characters are typed (component harnesses)', async () => {
  const { loader } = await setup();
  const input = await loader.getHarness(MatInputHarness), button = await loader.getHarness(MatButtonHarness.with({ text: 'Search' }));
  expectEq(await button.isDisabled(), true);
  await input.setValue('ma'); expectEq(await button.isDisabled(), false);
});
await it('search calls the API with q and shows the names (HttpTestingController)', async () => {
  const { fixture, ctl, loader } = await setup(); const emitted: string[] = []; fixture.componentInstance.searched.subscribe((q) => emitted.push(q));
  await (await loader.getHarness(MatInputHarness)).setValue('maersk'); await (await loader.getHarness(MatButtonHarness)).click();
  const req = ctl.expectOne((r) => r.url === '/api/vessels'); expectEq(req.request.params.get('q'), 'maersk');
  expectEq(await (await loader.getHarness(MatButtonHarness)).isDisabled(), true);           // busy while loading
  req.flush(['MAERSK A', 'MAERSK B']); await fixture.whenStable();
  expectEq(fixture.debugElement.queryAll(By.css('li')).map((d) => d.nativeElement.textContent), ['MAERSK A', 'MAERSK B']);
  expectEq(emitted, ['maersk']); ctl.verify();
});
await it('shows an error when the API fails', async () => {
  const { fixture, ctl, loader } = await setup();
  await (await loader.getHarness(MatInputHarness)).setValue('xx'); await (await loader.getHarness(MatButtonHarness)).click();
  ctl.expectOne((r) => r.url === '/api/vessels').flush(null, { status: 500, statusText: 'x' }); await fixture.whenStable();
  expectEq(fixture.nativeElement.querySelector('.err')?.textContent, 'Search failed');
});
await it('a mocked service instead of HTTP (provider override)', async () => {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ providers: [{ provide: VesselApi, useValue: { search: (q: string) => ({ subscribe: (o: any) => o.next([`FAKE ${q}`]) }) } }] });
  const fixture = TestBed.createComponent(VesselSearch); fixture.componentInstance.q = 'abc'; fixture.componentInstance.run(); await fixture.whenStable();
  expectEq(fixture.nativeElement.querySelector('li')?.textContent, 'FAKE abc');
});
await it('DELIBERATELY WRONG expectation, to show what a failure looks like', async () => {
  const { fixture } = await setup(); expectEq(fixture.componentInstance.names(), ['SOMETHING']);
});
console.log(results.join('\n')); console.log(`${passed} passed, ${failed} failed`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
  ok   button is disabled until 2 characters are typed (component harnesses)
  ok   search calls the API with q and shows the names (HttpTestingController)
  ok   shows an error when the API fails
  ok   a mocked service instead of HTTP (provider override)
  FAIL DELIBERATELY WRONG expectation, to show what a failure looks like: expected ["SOMETHING"] but got []
4 passed, 1 failed
```

**Dry run:**
1. Harness test: the Search button is disabled with an empty input; after `setValue('ma')` it's enabled. No CSS selectors into Material internals, no manual `dispatchEvent`; the harness types and waits for stability itself.
2. HTTP test: typing and clicking via harnesses; `expectOne` checks `q=maersk`; while the request is pending the button is disabled (busy); after `flush`, the list shows both names (queried with `By.css('li')`) and the `searched` output emitted `maersk`; `verify()` proves no other requests.
3. Error path: a 500 shows `Search failed`.
4. Provider override: replace `VesselApi` with a tiny fake: the component test doesn't even need HTTP.
5. A **deliberately wrong** expectation, to show what a failure looks like (4 passed, 1 failed). (This file uses a 10-line `it`/`expectEq` helper instead of Vitest, because it runs on the server testing platform; the real Vitest runs are in §8.)

**What to test in a component:** inputs render correctly; user actions call the right service/emit the right output; loading/empty/error states; accessibility attributes that matter (`aria-invalid`, disabled states). **Don't test:** Angular itself (that `[value]` binds), private methods, CSS pixel values (E2E/visual tests do that).

## 10. E2E with Playwright (from memory, not run on the box)
> **In one line:** Playwright drives real Chromium/Firefox/WebKit, waits automatically for elements, and runs fast in parallel; use it for a few critical user journeys against a running app + Spring (or with mocked network routes).

```ts
// e2e/booking.spec.ts  (from memory, not run on the box: no browser here)
import { test, expect } from '@playwright/test';
test('create a booking end to end', async ({ page }) => {
  await page.goto('/login');
  await page.getByLabel('Username').fill('vicky');
  await page.getByLabel('Password').fill(process.env.E2E_PASSWORD!);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('link', { name: 'Bookings' }).click();
  await page.getByRole('button', { name: 'New booking' }).click();
  await page.getByLabel('Booking number').fill('BKG-9001');
  await page.getByLabel('Containers').fill('2');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('row', { name: /BKG-9001/ })).toBeVisible();
});
// mock a slow/failed backend for one test:
// await page.route('**/api/vessels*', (r) => r.fulfill({ status: 503, body: '{"error":"try again"}' }));
```

**Good practices:** select by role/label (`getByRole`, `getByLabel`), which also tests accessibility; no `sleep`, rely on auto-waiting and `expect(...).toBeVisible()`; seed test data via the Spring API, not via the UI; run in CI with traces on failure (`trace: 'on-first-retry'`); keep E2E few (login, search, create/edit booking, upload document). **Cypress** is the main alternative (in-browser runner, great DX, historically Chromium-first); Protractor is dead (removed years ago).

## 11. Common mistakes
1. Heavy methods in templates (real: 2 calls per check in dev mode).
2. Eager imports of heavy libraries into the initial bundle (real: 219 kB -> 1.50 MB, budget error).
3. Loose or missing budgets, so regressions slip through.
4. `track $index` for lists of editable or stateful rows (practice P1: real lost state).
5. Rendering 10,000 DOM rows instead of paging/virtual scroll.
6. Testing implementation details (private fields, internal Material DOM) instead of behaviour (harnesses, roles).
7. `setTimeout`-based waits in tests; use fake timers or `whenStable()`.
8. Forgetting `httpTestingController.verify()`, so unexpected calls go unnoticed.
9. Too many slow E2E tests and too few unit tests (inverted pyramid).
10. Measuring performance on a dev build (dev mode does double checks, no minification).

## 12. Fixes made after runs (honest log)
- Practice P1: the first run failed with `Cannot set properties of undefined (setting 'draft')`: the server DOM (domino) has no `element.dataset`. Switched the test to a plain property on the element (`(el as any).draft`). Browsers have `dataset`.
- `a_render_cost`: no fix, but a note: the "first render under 1 s" timings aren't a benchmark (the server DOM is not a browser); only the element counts and call counts are meaningful.
- The real CLI project: the planted bug in `teu.ts` (`<` -> `<=`) was deliberate and was reverted right after the failing run; the AOT error template in `home.ts` was also temporary and restored from a backup.

## 13. Interview questions
1. **How do you improve initial load?** Lazy routes/`loadComponent`, `@defer`, remove heavy deps, budgets, SSR/prerender, image optimization, HTTP caching/compression.
2. **What do bundle budgets do?** Warn/fail the build when bundle sizes exceed limits (real run failed at 1.50 MB > 1 MB).
3. **AOT vs JIT?** AOT compiles templates at build (smaller, faster, build-time template errors); JIT compiles in the browser (dev/legacy only).
4. **Why avoid method calls in templates?** They run on every CD check (twice in dev); use `computed`/pure pipes.
5. **OnPush/signals and performance?** OnPush (v22 default) skips components unless inputs/signals/events change; signals give fine-grained updates.
6. **When virtual scrolling?** Hundreds to thousands of uniform rows; needs fixed item size ideally; nothing renders on the server.
7. **Core Web Vitals?** LCP ≤ 2.5 s, INP ≤ 200 ms, CLS ≤ 0.1; measure in the field with `web-vitals`, in the lab with Lighthouse.
8. **TestBed vs pure unit tests?** Pure functions without TestBed (fastest); TestBed for DI/templates.
9. **What are component harnesses?** Stable test APIs for components (Material ships them) that hide internal DOM; work across test environments.
10. **How do you test HTTP code?** `provideHttpClientTesting()` + `HttpTestingController` (`expectOne`, `flush`, `verify`), or mock the service.
11. **Vitest vs Jest vs Karma?** Vitest = new default (fast, ESM, Jest-like API); Jest common in existing apps; Karma deprecated.
12. **Playwright vs Cypress?** Both modern; Playwright: multi-browser, parallel, auto-wait, network mocking; Cypress: in-browser runner, time-travel UI. Select by role/label.

## 14. Scenario questions
1. **"First load takes 8 s on a ship's satellite connection."** -> Check `ng build` output; lazy-load features, `@defer` heavy widgets, remove moment/lodash bloat, enable brotli on Nginx, budgets; consider SSR for the landing page.
2. **"Typing in the filter box lags with 3,000 rows."** -> Template methods per row; move filtering to `computed`, debounce input, `track` by id, virtual scroll or server paging.
3. **"After reordering, users' half-typed comments jump to other rows."** -> `track $index`; use `track row.id` (P1).
4. **"Our tests break every Material upgrade."** -> They query Material's internal DOM; switch to component harnesses.
5. **"Tests pass locally but the CI build fails."** -> Budget exceeded or AOT template error (both are build-time failures; read the real errors above).
6. **"A test suite takes 20 minutes."** -> Too much E2E; move logic to unit tests, mock HTTP, run E2E only for critical paths; Vitest + Nx affected (R27).

## 15. Revision summary
- Slow = loading, CD, DOM. Measure first (Lighthouse, Web Vitals, Angular DevTools).
- Template methods run every check (real 22 calls / 11 checks in dev); `computed`/pure pipes 1.
- Real builds: 219 kB baseline; eager 1.28 MB import -> 1.50 MB + **budget error**; lazy -> 221 kB initial + 1.28 MB lazy chunk.
- AOT catches template errors at build time (real TS2551 + NG8001).
- Virtual scroll renders only visible rows; renders nothing on the server (real: 0 rows).
- Pyramid: many unit, some integration, few E2E.
- Vitest is the default (`ng test`), fake timers, `vi.fn`, `it.each` boundaries; a planted bug was caught (real).
- TestBed + harnesses + `HttpTestingController` + provider overrides (real tests).
- Playwright for critical journeys; select by role/label; no sleeps.

Practice: [day-R28-practice.md](day-R28-practice.md).
