# Fullstack Roadmap Day R18: Change Detection and Signals (OnPush, Zone.js, Zoneless, signal/computed/effect, Control Flow, @defer)

**Goal:** understand **when and why Angular updates the screen**. This is the #1 Angular internals interview topic ("Explain change detection internally", "How does OnPush work?", "Signals vs RxJS"), and the root cause of most "the screen didn't update" bugs.

**Plan position:** Month 4, Angular day 3. Uses R16 (template create/update mode) and R17 (lifecycle hooks).

**How this note was verified:** same setup as R16/R17. Real `ngc` 22.3.2 AOT compile, node v24.22.1, `TestBed` on the server testing platform, with the same hidden harness. One file loads the real `zone.js` 0.16.3 to show the zone-based mode. The signals library was also checked against an **independent hand-written model** on 300 random programs (3,675 reads compared, 0 mismatches). Anything not run says **from memory, not run on the box**.

**Big real finding for Angular 22 (read from the installed `@angular/core` 22.3.2 type definitions, `enum ChangeDetectionStrategy`):**

```text
OnPush = 0   "... NOTE: OnPush is enabled by default."
Eager = 1    "the component is checked eagerly when the change detection traversal reaches it"
Default = 1  "This value is equivalent to setting `Eager` and is due to be removed. @deprecated Use `Eager` instead."
```

So in v22, a component with **no** `changeDetection` setting is **OnPush**, and the old "Default" strategy is now called **Eager**. Most tutorials and existing company code (Angular ≤ 20) assume the opposite. Section 3 proves it with a real run. **From memory, not run on the box:** the switch happened in v22, and `ng update` adds `ChangeDetectionStrategy.Eager` to existing components so their behaviour doesn't change.

---

## 1. What change detection is
> **In one line:** change detection (CD) is Angular re-running each component template's **update mode** to copy new data from the class into the DOM.
>
> **Picture:** a ward nurse doing rounds. **Eager** = visit every bed on every round. **OnPush** = visit only beds whose call-light is on. **Signals** = the patient's monitor pages the nurse directly, so only that bed gets a visit.

**New terms:**
- **Change detection pass** (tick): one walk over the component tree, top-down, running templates' update mode.
- **Dirty**: marked as needing a check.
- **Zone.js**: a library that **patches** (wraps) browser async APIs (`setTimeout`, `addEventListener`, `Promise`, XHR) so Angular knows "some async thing finished, run a pass". The older default.
- **Zoneless**: no Zone.js. Angular is told about changes explicitly: by signals, template events, `markForCheck()`, the `async` pipe, `setInput()`. The default in new apps (the real `ng new` in R16 had no `zone.js`).
- **Scheduler**: the part that batches notifications and runs one pass soon after (in a microtask/animation frame), instead of one pass per change.

```text
 something happens --> who notifies? -------------------------> scheduler --> ONE pass (top-down)
  click in template     the template listener marks its view dirty            for each view:
  signal.set()          the signal marks views that READ it                    Eager  -> refresh
  markForCheck()        marks this view + ancestors                            OnPush -> refresh only if dirty
  setInput()/async pipe  mark the view                                                    (or an input ref changed)
  setTimeout + plain field  NOTHING (zoneless)  /  Zone.js (zone mode)
```

**Java tie-in:** a Swing app repaints when you call `repaint()`. Zone.js is like "repaint after every event, just in case"; signals are like a JavaFX `Property` binding that knows exactly what depends on it.

## 2. Signals: `signal`, `computed`, `effect`, `untracked`, `linkedSignal`
> **In one line:** a signal is a value box that remembers who read it, so when it changes, exactly those readers (computeds, effects, templates) are told.
>
> **Picture:** a WhatsApp group: whoever reads the group message (`signal()`) is automatically in the group; `set()` notifies only the members.

**New terms:**
- **`signal(v)`**: a writable signal. Read it with `s()`, write with `s.set(v)` / `s.update(fn)`.
- **`computed(fn)`**: a read-only derived signal; **lazy** (runs only when read) and **memoized** (cached until a dependency changes).
- **`effect(fn)`**: runs side effects (logging, `localStorage`, calling a non-Angular library) when signals it read change. It runs **asynchronously**, as part of CD.
- **Dependency tracking**: during a run, every signal read is recorded as a dependency (automatically, no list to maintain).
- **Equality cut-off**: if a computed's new value is `===` (or `equal()`) to the old one, its readers aren't disturbed.
- **`untracked(fn)`**: read without becoming a dependency.
- **`linkedSignal(fn)`**: writable, but **resets** from its source when the source changes (a "selected item" that resets when the list changes).

```ts
import { signal, computed, effect, untracked, linkedSignal, ApplicationRef } from '@angular/core';
const log: string[] = [];
// 1) signal: a box with a value that tells readers when it changes
const qty = signal(2);
const price = signal(100);
qty.set(3); qty.update(q => q + 1);
console.log('1) qty =', qty(), '| read-only view:', typeof (qty.asReadonly() as any).set, '(asReadonly() has no set)');

// 2) computed: derived, LAZY and MEMOIZED
let runs = 0;
const total = computed(() => { runs++; return qty() * price(); });
console.log('2) runs before any read =', runs);
console.log('   total =', total(), total(), total(), '| runs =', runs);
price.set(150); price.set(150);                         // second set is the same value -> no change
console.log('   after price change: runs still =', runs, '(lazy) -> read', total(), '-> runs =', runs);

// 3) equality cut-off: a computed that produces an equal value does not wake its readers
let evenRuns = 0;
const isEven = computed(() => qty() % 2 === 0);
const label = computed(() => { evenRuns++; return isEven() ? 'even' : 'odd'; });
label(); qty.set(6); label(); qty.set(8); label();
console.log('3) qty 4 -> 6 -> 8 keeps isEven = true, label recomputed', evenRuns, 'time(s)');

// 4) dynamic dependency tracking: only signals READ in the last run are dependencies
const useInr = signal(true); const inr = signal(8400); const usd = signal(100);
let showRuns = 0;
const shown = computed(() => { showRuns++; return useInr() ? `₹${inr()}` : `$${usd()}`; });
shown(); usd.set(200); shown();
console.log('4) usd changed while useInr=true -> recomputed?', showRuns > 1 ? 'yes' : 'no', '| value', shown());

// 5) untracked: read without subscribing
const user = signal('vicky'); let auditRuns = 0;
const audit = computed(() => { auditRuns++; return `${qty()} by ${untracked(user)}`; });
audit(); user.set('asha'); audit();
console.log('5) user changed, audit recomputed?', auditRuns > 1 ? 'yes' : 'no', '| value', audit(), '(stale user on purpose)');

// 6) custom equality
const filter = signal({ port: 'INMAA' }, { equal: (a, b) => a.port === b.port });
let fRuns = 0; const f2 = computed(() => { fRuns++; return filter().port; });
f2(); filter.set({ port: 'INMAA' }); f2();
console.log('6) new object, same port -> recomputed?', fRuns > 1 ? 'yes' : 'no');

// 7) linkedSignal: writable, but RESETS when its source changes
const vessel = signal('ESSEX');
const selectedHold = linkedSignal(() => `${vessel()}-hold-1`);
selectedHold.set('ESSEX-hold-3');
console.log('7) user picked:', selectedHold());
vessel.set('EVER GIVEN');
console.log('   vessel changed ->', selectedHold());

// 8) effect: runs asynchronously, batched, with cleanup
await TestBed.runInInjectionContext(async () => {
  const appRef = TestBed.inject(ApplicationRef);
  const ref = effect((onCleanup) => {
    const q = qty();
    log.push(`effect ran with qty=${q}`);
    onCleanup(() => log.push(`cleanup before next run (was ${q})`));
  });
  log.push('effect created (not run yet)');
  await appRef.whenStable();
  qty.set(10); qty.set(11); qty.set(12);                 // three writes...
  log.push('three writes done');
  await appRef.whenStable();                              // ...one run
  ref.destroy(); log.push('effect destroyed');
});
console.log('8) ' + log.join('\n   '));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1) qty = 4 | read-only view: undefined (asReadonly() has no set)
2) runs before any read = 0
   total = 400 400 400 | runs = 1
   after price change: runs still = 1 (lazy) -> read 600 -> runs = 2
3) qty 4 -> 6 -> 8 keeps isEven = true, label recomputed 1 time(s)
4) usd changed while useInr=true -> recomputed? no | value ₹8400
5) user changed, audit recomputed? no | value 8 by vicky (stale user on purpose)
6) new object, same port -> recomputed? no
7) user picked: ESSEX-hold-3
   vessel changed -> EVER GIVEN-hold-1
8) effect created (not run yet)
   effect ran with qty=8
   three writes done
   cleanup before next run (was 8)
   effect ran with qty=12
   cleanup before next run (was 12)
   effect destroyed
```

**Dry run:**
1. `qty` goes 2 -> 3 -> 4. `asReadonly()` gives a view without `set`, to expose state from a service safely.
2. Creating `total` runs **nothing** (`runs = 0`). The first read computes (`runs = 1`); the next two reads use the cache. After `price.set(150)`, nothing recomputes until someone reads (**lazy**). Setting the same `150` again is ignored (the equality check on the signal itself).
3. `isEven` recomputes for 6 and 8 but stays `true`, so `label` is **not** recomputed (only 1 run total). That's the equality cut-off.
4. While `useInr()` is `true`, the computed never read `usd`, so `usd` isn't a dependency; changing it doesn't recompute. Dependencies are re-recorded on every run (dynamic).
5. `untracked(user)` -> changing `user` doesn't recompute. The value is stale on purpose: use this only for "read but don't react" values.
6. A custom `equal` treats a new object with the same `port` as unchanged.
7. `linkedSignal`: the user's choice `hold-3` sticks until `vessel` changes, then it resets to `EVER GIVEN-hold-1`.
8. `effect`: creating it doesn't run it; it runs during the next CD (`qty=8`). Three writes in a row cause **one** run (`qty=12`), with the cleanup of the previous run first. Destroying the effect runs the last cleanup.

### 2.1 How signals work inside (simple equivalent, checked on random inputs)
Angular's signals use a **push-pull** graph:
- **Push (cheap):** `set()` walks to its consumers and only **marks** them dirty. It doesn't compute anything.
- **Pull (lazy):** reading a computed recomputes it only if it's dirty, re-recording its dependencies.

The model below is about 20 lines. It was run on 300 random programs (random DAGs of 4 signals and 8 computeds with **conditional** dependencies, 60 random writes/reads each) against Angular's real `signal`/`computed`:

```ts
// An independent hand-written signal model (push dirty flags, pull values) checked against Angular's
// signal/computed on random programs: random DAGs, random writes, random reads.
import { signal, computed, Signal, WritableSignal } from '@angular/core';

class MNode { // model node
  value: number = 0; dirty = true; deps: MNode[] = []; users = new Set<MNode>();
  constructor(public fn: ((get: (n: MNode) => number) => number) | null, v = 0) { this.value = v; if (!fn) this.dirty = false; }
  get(): number {
    if (this.fn && this.dirty) {
      for (const d of this.deps) d.users.delete(this);
      this.deps = [];
      this.value = this.fn((n) => { if (!this.deps.includes(n)) { this.deps.push(n); n.users.add(this); } return n.get(); });
      this.dirty = false;
    }
    return this.value;
  }
  set(v: number) { if (v === this.value) return; this.value = v; this.markUsers(); }
  markUsers() { for (const u of this.users) { if (!u.dirty) { u.dirty = true; u.markUsers(); } } }
}
let rnd = 12345; const R = (n: number) => { rnd = (rnd * 1103515245 + 12345) % 2147483648; return rnd % n; };
let mismatches = 0, programs = 0, checks = 0;
for (let p = 0; p < 300; p++) {
  programs++;
  const S = 4, C = 8;
  const ang: (Signal<number>)[] = [], mod: MNode[] = [];
  for (let i = 0; i < S; i++) { const v = R(5); ang.push(signal(v)); mod.push(new MNode(null, v)); }
  for (let i = 0; i < C; i++) {
    const n = ang.length;
    const a = R(n), b = R(n), c = R(n), op = R(3);     // node = cond ? x op y : z (conditional deps!)
    const fA = () => { const x = ang[a](); return x % 2 === 0 ? (op === 0 ? x + ang[b]() : op === 1 ? x * 2 - ang[b]() : Math.max(x, ang[b]())) : ang[c]() % 7; };
    const fM = (get: (n: MNode) => number) => { const x = get(mod[a]); return x % 2 === 0 ? (op === 0 ? x + get(mod[b]) : op === 1 ? x * 2 - get(mod[b]) : Math.max(x, get(mod[b]))) : get(mod[c]) % 7; };
    ang.push(computed(fA)); mod.push(new MNode(fM));
  }
  for (let step = 0; step < 60; step++) {
    if (R(2) === 0) { const i = R(S), v = R(9) - 2; (ang[i] as WritableSignal<number>).set(v); mod[i].set(v); }
    else { const i = R(S + C); checks++; if (ang[i]() !== mod[i].get()) mismatches++; }
  }
  for (let i = 0; i < S + C; i++) { checks++; if (ang[i]() !== mod[i].get()) mismatches++; }
}
console.log(`${programs} random programs, ${checks} reads compared, mismatches = ${mismatches}`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
300 random programs, 3675 reads compared, mismatches = 0
```

**What the model leaves out (real Angular has it):** version numbers per node (so a computed whose dependencies changed but produced equal values doesn't dirty its consumers: the cut-off from step 3), cycle detection (a computed reading itself throws), and the hook that makes a template a consumer that schedules CD.

**Cost:** `set()` is O(transitive consumers) for marking; a read of a clean computed is O(1); a dirty read is O(the function + its dependencies). Memory: each edge is stored both ways.

## 3. Eager vs OnPush (with zoneless), proven
> **In one line:** an **Eager** component is checked on every pass that reaches it; an **OnPush** component (the v22 default) is checked only when it's marked dirty: an input **reference** changed, an event happened in its template, a signal it reads changed, or `markForCheck()` was called.

The test has an Eager parent with three children: Eager, OnPush (explicit) and "unset" (no strategy written). Each template calls a counter, so you can see how often each one actually ran:

```ts
import { Component, ChangeDetectionStrategy, ChangeDetectorRef, input, signal, inject } from '@angular/core';
const checks: Record<string, number> = { eager: 0, push: 0, unset: 0 };
type Vessel = { name: string };

// Eager = the OLD default ("Default"/CheckAlways): checked on every pass that reaches it
@Component({ selector: 'row-eager', changeDetection: ChangeDetectionStrategy.Eager, template: `<i>{{ count('eager') }}{{ v().name }}</i>` })
class RowEager { v = input.required<Vessel>(); count(k: string) { checks[k]++; return ''; } }
// No strategy written at all: in Angular 22 this is OnPush
@Component({ selector: 'row-unset', template: `<u>{{ count('unset') }}{{ v().name }}</u>` })
class RowUnset { v = input.required<Vessel>(); count(k: string) { checks[k]++; return ''; } }

@Component({ selector: 'row-push', changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<b>{{ count('push') }}{{ v().name }}|{{ local }}|{{ sig() }}</b><button (click)="local = local + 1">+</button>` })
class RowPush {
  v = input.required<Vessel>(); local = 0; sig = signal(0); cdr = inject(ChangeDetectorRef);
  count(k: string) { checks[k]++; return ''; }
}
@Component({ selector: 'app-cd', imports: [RowEager, RowPush, RowUnset], changeDetection: ChangeDetectionStrategy.Eager,
  template: `<row-eager [v]="vessel" /><row-push [v]="vessel" /><row-unset [v]="vessel" /><span>{{ plain }}</span><s>{{ tick() }}</s>` })
class App { vessel: Vessel = { name: 'ESSEX' }; plain = 'p0'; tick = signal(0); }

const f = TestBed.createComponent(App); await f.whenStable();
const r = f.nativeElement as HTMLElement;
const push = () => f.debugElement.children[1].componentInstance as RowPush;
const show = (step: string) => console.log(step.padEnd(40), '| eager:', r.querySelector('i')!.textContent!.padEnd(8), '| onpush:', r.querySelector('b')!.textContent!.padEnd(14), '| unset:', r.querySelector('u')!.textContent!.padEnd(8), '| span:', r.querySelector('span')!.textContent, '|', JSON.stringify(checks));
show('0) first render');

// A) zoneless + a plain field changed in a timer: NOBODY tells Angular -> nothing re-renders
await new Promise<void>(res => setTimeout(() => { f.componentInstance.plain = 'p1'; res(); }, 0));
await f.whenStable(); show('A) plain field set in setTimeout');
// B) mutate the input object, then make Angular run a pass (a signal read by App changes)
f.componentInstance.vessel.name = 'MUTATED';               // mutation, same reference
f.componentInstance.tick.update(t => t + 1); await f.whenStable(); show('B) mutate input object + a CD pass');
// C) new reference -> OnPush children get the new input and are refreshed
f.componentInstance.vessel = { name: 'NEW REF' }; f.componentInstance.tick.update(t => t + 1); await f.whenStable(); show('C) new object reference + a CD pass');
// D) an event inside the OnPush child marks it (and ancestors) dirty and schedules CD
(r.querySelector('button') as HTMLButtonElement).click(); await f.whenStable(); show('D) click inside OnPush child');
// E) plain field change inside OnPush, no event -> stale until markForCheck
push().local = 99; await f.whenStable(); show('E) plain field inside OnPush, no notify');
push().cdr.markForCheck(); await f.whenStable(); show('F) markForCheck()');
// G) a signal read in the OnPush template -> marks only that view, scheduled automatically
push().sig.set(7); await f.whenStable(); show('G) signal.set inside OnPush (zoneless)');
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
0) first render                          | eager: ESSEX    | onpush: ESSEX|0|0      | unset: ESSEX    | span: p0 | {"eager":2,"push":1,"unset":1}
A) plain field set in setTimeout         | eager: ESSEX    | onpush: ESSEX|0|0      | unset: ESSEX    | span: p0 | {"eager":2,"push":1,"unset":1}
B) mutate input object + a CD pass       | eager: MUTATED  | onpush: ESSEX|0|0      | unset: ESSEX    | span: p1 | {"eager":4,"push":1,"unset":1}
C) new object reference + a CD pass      | eager: NEW REF  | onpush: NEW REF|0|0    | unset: NEW REF  | span: p1 | {"eager":6,"push":2,"unset":2}
D) click inside OnPush child             | eager: NEW REF  | onpush: NEW REF|1|0    | unset: NEW REF  | span: p1 | {"eager":8,"push":3,"unset":2}
E) plain field inside OnPush, no notify  | eager: NEW REF  | onpush: NEW REF|1|0    | unset: NEW REF  | span: p1 | {"eager":8,"push":3,"unset":2}
F) markForCheck()                        | eager: NEW REF  | onpush: NEW REF|99|0   | unset: NEW REF  | span: p1 | {"eager":10,"push":4,"unset":2}
G) signal.set inside OnPush (zoneless)   | eager: NEW REF  | onpush: NEW REF|99|7   | unset: NEW REF  | span: p1 | {"eager":11,"push":5,"unset":2}
```

**Dry run, step by step:**
- **0)** First render: each view renders once. Eager shows `2` because, in development mode, Angular runs a second verification pass (`checkNoChanges`, the thing that throws `NG0100 ExpressionChangedAfterItHasBeenChecked`) that re-evaluates Eager templates. From memory, not run on the box: production builds skip that pass.
- **A)** Zoneless + a plain field set in `setTimeout`: **nothing** updated (`span: p0`, no counters moved). Nobody told Angular.
- **B)** Mutating `vessel.name` and then causing a pass (a signal the parent reads): the Eager row shows `MUTATED`. The OnPush **and the "unset" rows still show `ESSEX`**: same input reference, so they're skipped. That proves "no strategy" = OnPush in v22. The parent's `span` also caught up to `p1`, because the parent is Eager and was refreshed.
- **C)** A **new** object reference: both OnPush rows refresh (`NEW REF`).
- **D)** A click inside the OnPush row marks it and its ancestors dirty, and the zoneless scheduler runs a pass: `local` shows `1`.
- **E)** A plain field set from outside, with no notification -> stale (`1`, not `99`).
- **F)** `markForCheck()` -> refreshed (`99`).
- **G)** `sig.set(7)` -> only the view that reads `sig` needs refreshing (`push` +1). The Eager row's counter moved by one, not two. **Observation, not checked in Angular's source:** this fits Angular's "targeted" refresh for signal-only changes, plus the dev-mode verification pass walking the tree.

**The rule set to memorize (OnPush is refreshed when):**
1. An `input` gets a new value by `===` (a new reference for objects/arrays).
2. An event bound in its template (or a host listener) fires.
3. A signal read in its template changes.
4. `markForCheck()` (the `async` pipe calls it for you) or `setInput()` is called.

## 4. Zone.js mode (the older default) and `runOutsideAngular`
```ts
import 'zone.js';
import { Component, NgZone, provideZoneChangeDetection, inject, ChangeDetectionStrategy } from '@angular/core';
// Same "plain field in setTimeout" as step A, but WITH zone.js: Zone patches setTimeout and tells Angular.
@Component({ selector: 'app-z', changeDetection: ChangeDetectionStrategy.Eager, template: `<span>{{ plain }}</span>` })
class App { plain = 'p0'; zone = inject(NgZone); }
TestBed.configureTestingModule({ providers: [provideZoneChangeDetection()] });
const f = TestBed.createComponent(App); f.autoDetectChanges(); await f.whenStable();
const span = () => (f.nativeElement as HTMLElement).querySelector('span')!.textContent;
console.log('zone.js loaded? ', typeof (globalThis as any).Zone, '| start:', span());
f.componentInstance.zone.run(() => setTimeout(() => { f.componentInstance.plain = 'p1 (inside zone)'; }, 0));
await new Promise(r => setTimeout(r, 20)); await f.whenStable();
console.log('after setTimeout inside the Angular zone :', span());
f.componentInstance.zone.runOutsideAngular(() => setTimeout(() => { f.componentInstance.plain = 'p2 (outside zone)'; }, 0));
await new Promise(r => setTimeout(r, 20)); await f.whenStable();
console.log('after setTimeout outside the Angular zone:', span(), '(not refreshed)');

// The same with an OnPush (v22 default) component: zone.js triggers a pass, but OnPush skips it
@Component({ selector: 'app-z2', template: `<span>{{ plain }}</span>` })
class App2 { plain = 'q0'; zone = inject(NgZone); }
const g = TestBed.createComponent(App2); g.autoDetectChanges(); await g.whenStable();
g.componentInstance.zone.run(() => setTimeout(() => { g.componentInstance.plain = 'q1'; }, 0));
await new Promise(r => setTimeout(r, 20)); await g.whenStable();
console.log('OnPush (no strategy written) + zone, plain field in setTimeout:', (g.nativeElement as HTMLElement).querySelector('span')!.textContent);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
zone.js loaded?  function | start: p0
after setTimeout inside the Angular zone : p1 (inside zone)
after setTimeout outside the Angular zone: p1 (inside zone) (not refreshed)
OnPush (no strategy written) + zone, plain field in setTimeout: q0
```

**Reading it:**
- With Zone.js, a plain field set in a `setTimeout` **inside** the Angular zone **does** update an Eager component: Zone.js saw the timer finish and triggered a pass. That's why old Angular "just worked" with plain fields.
- `runOutsideAngular` -> Zone.js doesn't notify -> stale (`p1`, not `p2`). Use it for high-frequency work (mousemove, websockets, animation loops) and re-enter with `zone.run()` only when the UI must change.
- With an **OnPush** component (the v22 default), even Zone.js doesn't help a plain field (`q0`): the pass runs, but the component isn't dirty. Plain mutable fields + OnPush = stale UI. Use signals.

| | Zone.js mode | Zoneless (v22 default) |
|---|---|---|
| Who triggers CD | Zone.js after any patched async callback | Signals, template events, `markForCheck`, `async` pipe, `setInput` |
| Plain field set in `setTimeout` | Updates (Eager component) | Doesn't update |
| Bundle | +zone.js (about 30 kB minified, from memory) | smaller |
| Debugging | Stack traces include zone frames | Clean stack traces |
| Setup | `provideZoneChangeDetection()` + `zone.js` in polyfills | default; `provideZonelessChangeDetection()` in older versions |
| Migration hint | | Make state signals; replace `setTimeout`+field with `signal.set` |

## 5. Built-in control flow: `@if`, `@for`, `@switch`, `@let`
> **In one line:** template blocks built into the compiler (no imports) that replace `*ngIf`/`*ngFor`/`*ngSwitch`; `@for` **requires** a `track` expression.

**New terms:**
- **`track`**: how `@for` recognises the same item between renders (like `equals()`/`hashCode()` for DOM reuse). Use a stable id.
- **Implicit variables in `@for`:** `$index`, `$first`, `$last`, `$even`, `$odd`, `$count`.
- **`@empty`**: shown when the list is empty.
- **`@if (expr; as x)`**: stores the result in `x` (narrowed: not null inside).
- **`@let`**: a template-local variable (v18.1+).

```ts
import { Component, signal } from '@angular/core';
type Box = { id: string; teu: number };
@Component({
  selector: 'app-cf',
  template: `
    @if (status() === 'loading') { <p>Loading...</p> }
    @else if (user(); as u) { <p>Hi {{ u.name }}</p> }
    @else { <p>Please log in</p> }
    @switch (mode()) { @case ('sea') { <b>Ship</b> } @case ('air') { <b>Plane</b> } @default { <b>?</b> } }
    @let total = sum();
    <ul>@for (b of boxes(); track b.id; let i = $index, f = $first, l = $last, c = $count) {
      <li [attr.data-id]="b.id">{{ i }}/{{ c }} {{ b.id }}={{ b.teu }}{{ f ? ' first' : '' }}{{ l ? ' last' : '' }}</li>
    } @empty { <li>no containers</li> }</ul>
    <em>total {{ total }}</em>`,
})
class Cf {
  status = signal<'loading' | 'done'>('loading'); user = signal<{ name: string } | null>(null); mode = signal('sea');
  boxes = signal<Box[]>([{ id: 'MSKU1', teu: 2 }, { id: 'TGHU2', teu: 1 }]);
  sum = () => this.boxes().reduce((s, b) => s + b.teu, 0);
}
const f = TestBed.createComponent(Cf); await f.whenStable();
const r = f.nativeElement as HTMLElement; const c = f.componentInstance;
const show = (s: string) => console.log(s.padEnd(26), clean(r.innerHTML).replace(/\s+/g, ' ').replace(/> </g, '><').trim());
show('loading');
c.status.set('done'); await f.whenStable(); show('done, no user');
c.user.set({ name: 'Vicky' }); c.mode.set('air'); await f.whenStable(); show('user + air');
const firstLi = r.querySelector('li');
c.boxes.set([{ id: 'MSKU1', teu: 4 }, { id: 'TGHU2', teu: 1 }, { id: 'CAIU3', teu: 2 }]);   // NEW objects, same ids
await f.whenStable(); show('new array, same ids');
console.log('same <li> DOM node reused for MSKU1 (track b.id)?', r.querySelector('li') === firstLi);
c.boxes.set([]); await f.whenStable(); show('empty');
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
loading                    <p>Loading...</p><b>Ship</b><ul><li data-id="MSKU1">0/2 MSKU1=2 first</li><li data-id="TGHU2">1/2 TGHU2=1 last</li></ul><em>total 3</em>
done, no user              <p>Please log in</p><b>Ship</b><ul><li data-id="MSKU1">0/2 MSKU1=2 first</li><li data-id="TGHU2">1/2 TGHU2=1 last</li></ul><em>total 3</em>
user + air                 <p>Hi Vicky</p><b>Plane</b><ul><li data-id="MSKU1">0/2 MSKU1=2 first</li><li data-id="TGHU2">1/2 TGHU2=1 last</li></ul><em>total 3</em>
new array, same ids        <p>Hi Vicky</p><b>Plane</b><ul><li data-id="MSKU1">0/3 MSKU1=4 first</li><li data-id="TGHU2">1/3 TGHU2=1</li><li data-id="CAIU3">2/3 CAIU3=2 last</li></ul><em>total 7</em>
same <li> DOM node reused for MSKU1 (track b.id)? true
empty                      <p>Hi Vicky</p><b>Plane</b><ul><li>no containers</li></ul><em>total 0</em>
```

**Dry run:** `loading` -> the first branch. `done` with no user -> `@else`. With a user -> `@else if (user(); as u)` gives `Hi Vicky`. `@switch` picks `Plane`. A new array with **new objects** but the same ids: `track b.id` matches `MSKU1` with its old row and **keeps the same DOM `<li>` node** (`true`), only updating the text (`=4`). Then `@empty`.

### 5.1 Why `track` matters: a real measurement on 1,000 rows
```ts
// How many <li> DOM nodes survive a refresh of 1000 rows that arrive as NEW objects (like a fresh HTTP response)?
import { Component, signal } from '@angular/core';
type Row = { id: number; v: number };
const mk = (n: number, shift: number) => Array.from({ length: n }, (_, i) => ({ id: i + shift, v: Math.random() }));
@Component({ selector: 'by-id', template: `<ul>@for (r of rows(); track r.id) {<li>{{ r.id }}</li>}</ul>` })
class ById { rows = signal<Row[]>(mk(1000, 0)); }
@Component({ selector: 'by-obj', template: `<ul>@for (r of rows(); track r) {<li>{{ r.id }}</li>}</ul>` })
class ByObj { rows = signal<Row[]>(mk(1000, 0)); }
for (const [name, C] of [['track r.id', ById], ['track r (object identity)', ByObj]] as const) {
  const f = TestBed.createComponent(C as any); await f.whenStable();
  const before = new Set(Array.from((f.nativeElement as HTMLElement).querySelectorAll('li')));
  (f.componentInstance as any).rows.set(mk(1000, 1));     // fresh objects; ids shifted by one: 999 ids still present
  await f.whenStable();
  const after = Array.from((f.nativeElement as HTMLElement).querySelectorAll('li'));
  console.log(`${name.padEnd(26)}: ${after.filter(li => before.has(li)).length} of ${after.length} <li> nodes reused`);
}
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
track r.id                : 999 of 1000 <li> nodes reused
track r (object identity) : 0 of 1000 <li> nodes reused
NG0956: The configured tracking expression (track by identity) caused re-creation of the entire collection of size 1000. This is an expensive operation requiring destruction and subsequent creation of DOM nodes, directives, components etc. Please review the "track expression" and make sure that it uniquely identifies items in a collection. Find more at https://v22.angular.dev/errors/NG0956
```

A fresh HTTP response always has **new objects**. With `track r.id`, 999 of 1,000 DOM rows were reused. With `track r` (object identity), **all 1,000** were destroyed and recreated, and Angular itself printed the real dev-mode warning **NG0956** about it. **Cost:** `@for` reconciliation is about O(n) with a map from track keys to views; DOM creation is the expensive part, and a good `track` avoids it.

**Java tie-in:** `track` is the `equals()`/`hashCode()` of the DOM world. A bad key is like a `HashMap` key whose `hashCode` changes on every request.

## 6. Deferrable views: `@defer`
> **In one line:** `@defer` splits part of a template (and the components it uses) into a **separate lazy-loaded JavaScript chunk**, loaded only when a trigger fires.
>
> **Picture:** a restaurant brings the dessert menu only when you finish your main course.

**New terms:**
- **Trigger**: when to load. `on idle` (the default: when the browser is idle), `on viewport` (scrolled into view), `on interaction`, `on hover`, `on immediate`, `on timer(2s)`, or `when <condition>`.
- **`prefetch on ...`**: download early, render later.
- **`@placeholder (minimum 500ms)`**: shown before loading starts; `minimum` avoids flicker.
- **`@loading (after 100ms; minimum 1s)`**: shown while loading; `after` avoids flashing for fast loads.
- **`@error`**: shown if loading fails.

The test controls the states by hand (`DeferBlockBehavior.Manual`):

```ts
import { Component, signal } from '@angular/core';
import { DeferBlockBehavior, DeferBlockState } from '@angular/core/testing';
@Component({ selector: 'heavy-chart', template: `<b>CHART (heavy, lazy-loaded)</b>` })
class HeavyChart {}
@Component({
  selector: 'app-defer', imports: [HeavyChart],
  template: `
    @defer (on viewport; prefetch on idle) { <heavy-chart /> }
    @placeholder (minimum 500ms) { <p>chart placeholder</p> }
    @loading (after 100ms; minimum 1s) { <p>loading chart...</p> }
    @error { <p>could not load chart</p> }
    @defer (when ready()) { <i>shown when ready() is true</i> } @placeholder { <i>waiting for ready()</i> }`,
})
class DeferDemo { ready = signal(false); }
TestBed.configureTestingModule({ deferBlockBehavior: DeferBlockBehavior.Manual });
const f = TestBed.createComponent(DeferDemo); await f.whenStable();
const r = f.nativeElement as HTMLElement;
const show = (s: string) => console.log(s.padEnd(22), clean(r.innerHTML).replace(/\s+/g, ' ').trim());
show('initial');
const [chart, gate] = await f.getDeferBlocks();
console.log('defer blocks found:', 2, '| state is driven manually in this test');
await chart.render(DeferBlockState.Loading); show('chart: Loading');
await chart.render(DeferBlockState.Complete); show('chart: Complete');
await gate.render(DeferBlockState.Complete); show('gate: Complete');
// error path on a fresh copy
const g = TestBed.createComponent(DeferDemo); await g.whenStable();
const [chart2] = await g.getDeferBlocks();
await chart2.render(DeferBlockState.Error);
console.log('fresh copy, chart: Error'.padEnd(22), clean((g.nativeElement as HTMLElement).innerHTML).replace(/\s+/g, ' ').trim());
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial                <p>chart placeholder</p><i>waiting for ready()</i>
defer blocks found: 2 | state is driven manually in this test
chart: Loading         <p>loading chart...</p><i>waiting for ready()</i>
chart: Complete        <heavy-chart><b>CHART (heavy, lazy-loaded)</b></heavy-chart><i>waiting for ready()</i>
gate: Complete         <heavy-chart><b>CHART (heavy, lazy-loaded)</b></heavy-chart><i>shown when ready() is true</i>
fresh copy, chart: Error <p>could not load chart</p><i>waiting for ready()</i>
```

**Rules and gotchas:**
- Components inside `@defer` must be **standalone** and **not used elsewhere eagerly** in the same file, or they can't be split into a separate chunk. From memory, not run on the box (the chunk split itself needs `ng build`, which wasn't run).
- During server-side rendering, the **placeholder** is rendered (R29 covers incremental hydration, which builds on `@defer`).
- `on viewport` needs a single root element in `@placeholder`.
- Don't defer what's visible on first paint (it hurts LCP, Largest Contentful Paint).

## 7. Signals vs RxJS (the interview question)
| | Signals | RxJS Observables (R20, R21) |
|---|---|---|
| Model | A **value** that changes over time (always has a current value) | A **stream** of events over time (may never emit, may complete) |
| Read | Synchronous `s()` | Subscribe (async push) |
| Best for | UI state, derived state, template bindings | Async events: HTTP, websockets, debounced search, retries, cancellation, combining streams |
| Glitch-free derived values | Yes (computed) | `combineLatest` can emit intermediate combos |
| Time operators (`debounceTime`, `switchMap`) | No | Yes |
| Cleanup | Automatic (no subscriptions) | Must unsubscribe (or `async` pipe / `takeUntilDestroyed`) |
| Bridge | `toSignal(obs$)`, `toObservable(sig)` (R21) | |

Rule of thumb: **RxJS for events and async workflows, signals for the state the template shows.** Typical shape: `HttpClient` Observable -> `toSignal` -> `computed` -> template.

**Java tie-in:** signals are like a `volatile` field plus an observer list; RxJS is like Project Reactor's `Flux` (dev-essentials Day 14).

## 8. Common mistakes
1. **Assuming Eager in v22.** A component with no strategy is OnPush now (real run, step B). Plain field mutations won't show; use signals or immutable inputs.
2. **Mutating arrays/objects passed to OnPush children** (`items.push(x)`): no new reference -> no refresh. Use `items = [...items, x]` or `signal.update(a => [...a, x])`.
3. **Setting signals inside `computed`**: not allowed (computeds must be pure). Use `linkedSignal` or an event handler.
4. **Using `effect` to copy one signal into another**: use `computed` / `linkedSignal`. Effects are for side effects outside Angular.
5. **`track $index` or `track item` with fresh HTTP data**: every row is recreated (NG0956). Track a stable id.
6. **Expecting `setTimeout` + field to update in zoneless**: it won't (step A).
7. **Heavy work in templates on Eager components**: it runs on every pass, twice in dev mode (counters above).
8. **`runOutsideAngular` then forgetting to re-enter**: the UI never updates.
9. **Deferring above-the-fold content**: worse first paint.

## 9. Interview questions
1. **Explain Angular change detection internally.** A tree of views; a pass walks it top-down running each template's update function, comparing each binding's previous value (stored in the view's data) with the new one and writing the DOM only on change. Eager views are always refreshed when reached; OnPush views only when dirty. Passes are scheduled by Zone.js (zone mode) or by explicit notifications (zoneless).
2. **How does OnPush work?** It's refreshed only on a new input reference, a template event, a template signal change, or `markForCheck`/`async`. Otherwise it's skipped with its subtree (unless descendants are dirty).
3. **What's new in v22?** OnPush is the default and `Default` is deprecated in favour of `Eager` (read from the 22.3.2 typings); zoneless is the default for new apps.
4. **What is Zone.js and why go zoneless?** It patches async APIs to trigger CD automatically. Zoneless gives fewer, targeted passes, smaller bundles, clean stack traces, and better compatibility with native async/await.
5. **`computed` vs `effect`?** `computed` derives a value, pure and lazy. `effect` performs side effects, runs asynchronously during CD, and is batched (3 writes -> 1 run in the real test).
6. **How do signals know their dependencies?** Every read during a run is recorded (dynamic tracking); `set()` pushes "dirty" marks; reads pull new values lazily.
7. **What is the equality cut-off?** An unchanged computed result doesn't propagate (`label` didn't recompute).
8. **`linkedSignal` use case?** A selection that resets when its source list changes but can be set by the user.
9. **Why must `@for` have `track`?** To map items to existing DOM views; a stable id reused 999/1000 rows vs 0/1000 by object identity.
10. **What does `@defer` do?** Lazy-loads a template block and its dependencies as a separate chunk on a trigger, with placeholder/loading/error states.
11. **What is `ExpressionChangedAfterItHasBeenCheckedError`?** The dev-mode verification pass found a binding whose value changed after the check (usually state changed during a hook like `ngAfterViewInit`). Fix the data flow; don't hide it with `setTimeout`.
12. **Signals vs RxJS?** See the table: state vs streams; bridge with `toSignal`/`toObservable`.

## 10. Scenario questions
1. **"After upgrading to Angular 22, some screens stopped updating."** They relied on Eager + mutable fields. Either add `changeDetection: ChangeDetectionStrategy.Eager` as a stopgap (what `ng update` does) or move state to signals / immutable updates.
2. **"A dashboard with 50 widgets is slow."** Make widgets OnPush with signal state, `track` by id, `@defer (on viewport)` for below-the-fold widgets, and run chart libraries outside Angular (zone mode) or just use signals (zoneless).
3. **"A live vessel-position feed updates 20 times per second."** Throttle in RxJS (`auditTime(100)`), write to a signal, and only the view that reads it refreshes.
4. **"NG0100 appears after you set a loading flag in `ngAfterViewInit`."** Move the state change earlier (constructor/`ngOnInit`), or make it a signal that's set from an event.
5. **"The order table re-renders entirely on every poll."** `track` by object or `$index` with fresh data; switch to `track order.id`.

## 11. Revision summary
- CD = re-run template update functions; bindings compare old vs new and touch the DOM only on change.
- v22: **OnPush is the default**, `Default` -> `Eager` (deprecated name). New apps are **zoneless**.
- OnPush refresh triggers: new input ref, template event, template signal, `markForCheck`/`async`/`setInput`.
- Zone.js triggers passes after patched async callbacks; `runOutsideAngular` opts out.
- Signals: push dirty marks, pull values lazily; `computed` memoizes with equality cut-off; `effect` is async and batched; `untracked`; `linkedSignal`.
- `@if/@else if/@else`, `@switch`, `@for (...; track id)` with `$index/$first/$last/$count`, `@empty`, `@let`.
- `@defer` with triggers, `prefetch`, `@placeholder`/`@loading`/`@error`.

Practice: [day-R18-practice.md](day-R18-practice.md).
