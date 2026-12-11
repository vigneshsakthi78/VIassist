# Fullstack Roadmap Day R21: RxJS 2, Higher-Order Operators and Real Apps (switchMap/mergeMap/concatMap/exhaustMap, Combining, Unsubscribe Strategies, takeUntilDestroyed, async Pipe, Signals Interop, Marble Testing)

**Goal:** answer the most-asked Angular RxJS question, "switchMap vs mergeMap vs concatMap vs exhaustMap?", with exact timelines, then learn how real Angular code combines streams, avoids memory leaks, bridges to signals, and **tests** all of it with marbles.

**Plan position:** Month 4, Angular day 6. Builds on R20. Reactor tie-in: `flatMap` = `mergeMap`, `concatMap` = `concatMap`, `switchMap` = `switchMap` (dev-essentials Day 14).

**How this note was verified:** RxJS 7.8.2 in virtual time (`TestScheduler`), plus real Angular 22.3.2 components in `TestBed` for unsubscribe/interop (real timers there), compiled with `ngc` and run in node v24.22.1. The four flattening strategies were checked against **hand-written models on 1,500 random timelines each** (6,000 cases, 0 mismatches). Fixes after runs are disclosed in place. Anything not run says **from memory, not run on the box**.

---

## 1. Higher-order Observables: what "flattening" means
> **In one line:** when each value starts **another** Observable (each keystroke starts an HTTP call), you get an Observable *of* Observables; a flattening operator decides how to merge them into one stream: all at once, one by one, latest only, or ignore new ones while busy.
>
> **Picture:** a restaurant kitchen getting orders (outer values), where each order takes time to cook (an inner Observable).
> - **mergeMap**: cook every order in parallel.
> - **concatMap**: cook one at a time, in order (a queue).
> - **switchMap**: a new order **cancels** the one being cooked ("actually, make that a dosa").
> - **exhaustMap**: while cooking, **ignore** new orders (a "busy" sign).

**New terms:**
- **Higher-order Observable**: an Observable whose values are Observables.
- **Outer / inner**: the source stream / the stream created per value.
- **Flattening**: subscribing to the inner Observables and forwarding their values into one output.
- **Concurrency**: how many inners run at once (`mergeMap(fn, 2)` limits it to 2).

## 2. The four strategies on one timeline
Outer values at frames 0 (`a`), 2 (`b`) and 9 (`c`). Each inner emits `v1` at +1 and `v2` at +3, then completes at +4:

```ts
import { TestScheduler } from 'rxjs/testing';
import { switchMap, mergeMap, concatMap, exhaustMap, Observable, OperatorFunction } from "rxjs";
// outer: 3 clicks/keystrokes at frames 0, 2, 9.  inner: a "request" per value that emits twice: at +1 and +3, completes at +4
const outerM = 'a-b------c|';
const run = (name: string, op: (f: (v: string) => Observable<string>) => OperatorFunction<string, unknown>) => {
  const ts = new TestScheduler(() => {}); const out: string[] = [];
  ts.run((h) => {
    h.cold(outerM).pipe(op((v) => h.cold('-x-y|', { x: v + '1', y: v + '2' })))
      .subscribe({ next: (v) => out.push(`${ts.now()}:${v}`), complete: () => out.push(`${ts.now()}:|`) });
    h.flush();
  });
  console.log(name.padEnd(11), out.join('  '));
};
console.log('outer      ', '0:a  2:b  9:c  10:|   (inner per value: -x-y|  -> value1 at +1, value2 at +3, complete +4)');
run('mergeMap', mergeMap);
run('concatMap', concatMap);
run('switchMap', switchMap);
run('exhaustMap', exhaustMap);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
outer       0:a  2:b  9:c  10:|   (inner per value: -x-y|  -> value1 at +1, value2 at +3, complete +4)
mergeMap    1:a1  3:a2  3:b1  5:b2  10:c1  12:c2  13:|
concatMap   1:a1  3:a2  5:b1  7:b2  10:c1  12:c2  13:|
switchMap   1:a1  3:b1  5:b2  10:c1  12:c2  13:|
exhaustMap  1:a1  3:a2  10:c1  12:c2  13:|
```

**Dry run:**
- **mergeMap:** `a`'s inner (1, 3) and `b`'s inner (3, 5) overlap. At frame 3 both `a2` and `b1` appear. All 6 values arrive.
- **concatMap:** `b` arrives at 2 but waits until `a`'s inner completes at 4, then starts: `b1` at 5, `b2` at 7. Order is preserved, nothing is lost.
- **switchMap:** `b` at 2 **unsubscribes** `a`'s inner, so `a2` (due at 3) never comes. `b` runs fully, then `c`.
- **exhaustMap:** `b` arrives at 2 while `a` is busy (until 4) and is **dropped**. `c` at 9 starts normally.

| Operator | New outer value while an inner is running | Order | Loses values? | Real Angular use | Spring/Java analogy |
|---|---|---|---|---|---|
| `switchMap` | Cancels the old inner | Latest only | Yes (stale ones) | Search/autocomplete, route-param -> load details, filter changes | Cancel the previous `Future` |
| `mergeMap` | Runs in parallel | Arrival order of results | No | Fire-and-forget saves, parallel uploads (with a concurrency limit) | `ExecutorService` for all tasks |
| `concatMap` | Queues | Strict input order | No | Ordered saves (PATCH steps), sequential DB-like updates | A single-thread executor |
| `exhaustMap` | Ignores the new value | First wins | Yes (new ones) | Login/submit button (prevent double submit), refresh-token call | A lock with `tryLock()` |

### 2.1 Proving the rules on random inputs
Each hand model below is a few lines of plain logic: merge = every inner fully; concat = start at `max(arrival, previous end)`; switch = drop inner values at or after the next outer arrival; exhaust = drop outer values that arrive while busy (**including at the exact frame the previous inner completes**). They were compared with RxJS on random outer timelines and random inner shapes:

```ts
// Random check: hand models of mergeMap / concatMap / switchMap / exhaustMap vs RxJS, in virtual time.
// Inner for value v started at time s: emits v1 at s+1, v2 at s+L-? (configurable), completes at s+L.
import { TestScheduler } from 'rxjs/testing';
import { switchMap, mergeMap, concatMap, exhaustMap } from 'rxjs';
type E = string; // "t:value" or "t:|"
function model(kind: string, outer: { t: number; v: string }[], outerEnd: number, gaps: number[]): E[] {
  // inner template: emissions at s+gaps[0], s+gaps[1], ...; complete at s+gaps[last]+1
  const L = gaps[gaps.length - 1] + 1;
  const ev: { t: number; order: number; s: string }[] = []; let ord = 0;
  const push = (t: number, s: string) => ev.push({ t, order: ord++, s });
  let lastEnd = 0;
  if (kind === 'merge') { for (const o of outer) { gaps.forEach((g, k) => push(o.t + g, `${o.v}${k + 1}`)); lastEnd = Math.max(lastEnd, o.t + L); } }
  if (kind === 'concat') { let free = 0; for (const o of outer) { const s = Math.max(o.t, free); gaps.forEach((g, k) => push(s + g, `${o.v}${k + 1}`)); free = s + L; } lastEnd = free; }
  if (kind === 'switch') { for (let i = 0; i < outer.length; i++) { const s = outer[i].t, cut = i + 1 < outer.length ? outer[i + 1].t : Infinity;
      gaps.forEach((g, k) => { if (s + g < cut) push(s + g, `${outer[i].v}${k + 1}`); }); if (s + L <= cut || i === outer.length - 1) lastEnd = Math.max(lastEnd, s + L); } }
  if (kind === 'exhaust') { let busyUntil = -1; for (const o of outer) { if (o.t <= busyUntil) continue; // still busy at the same frame -> dropped
      gaps.forEach((g, k) => push(o.t + g, `${o.v}${k + 1}`)); busyUntil = o.t + L; lastEnd = o.t + L; } }
  const end = Math.max(outerEnd, lastEnd);
  return [...ev.sort((a, b) => a.t - b.t || a.order - b.order).map((e) => `${e.t}:${e.s}`), `${end}:|`];
}
let seed = 2024; const R = (n: number) => (seed = (seed * 16807) % 2147483647) % n;
let bad = 0, cases = 0;
for (let k = 0; k < 1500; k++) {
  const len = 2 + R(18); let m = ''; const outer: { t: number; v: string }[] = [];
  const names = 'abcdefghijklmnopqrstuvwxyz';
  for (let t = 0; t < len; t++) { if (R(3) === 0) { const v = names[outer.length]; m += v; outer.push({ t, v }); } else m += '-'; }
  m += '|';
  const g1 = 1 + R(3), g2 = g1 + 1 + R(3); const gaps = [g1, g2];
  const innerM = '-'.repeat(g1) + 'x' + '-'.repeat(g2 - g1 - 1) + 'y|';
  for (const [kind, op] of [['merge', mergeMap], ['concat', concatMap], ['switch', switchMap], ['exhaust', exhaustMap]] as const) {
    const ts = new TestScheduler(() => {}); const real: E[] = [];
    ts.run((h) => { h.cold(m).pipe((op as any)((v: string) => h.cold(innerM, { x: v + '1', y: v + '2' })))
      .subscribe({ next: (v: unknown) => real.push(`${ts.now()}:${v}`), complete: () => real.push(`${ts.now()}:|`) }); h.flush(); });
    const mod = model(kind, outer, len, gaps); cases++;
    if (real.join(' ') !== mod.join(' ')) { bad++; if (bad <= 3) console.log('diff', kind, m, innerM, '\n real ', real.join(' '), '\n model', mod.join(' ')); }
  }
}
console.log(`${cases} random outer/inner timelines (4 strategies), mismatches vs hand models = ${bad}`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
6000 random outer/inner timelines (4 strategies), mismatches vs hand models = 0
```

**Edge rule confirmed by the 0 mismatches:** when an outer value and an inner event fall on the **same** frame, the outer value is processed first (it was scheduled earlier). So `switchMap` cancels an inner value due at exactly that frame, and `exhaustMap` still counts an inner completing at that frame as busy. From memory, not run on the box: with real timers these exact ties are rare, but the order of same-tick events is the same idea.

**Cost:** `mergeMap` holds up to N active inner subscriptions (memory O(N)); `concatMap` holds a buffer of waiting values (it can grow without bound if the producer is faster); `switchMap`/`exhaustMap` hold at most one.

## 3. Real app 1: search autocomplete (the roadmap exercise)
```ts
// Search autocomplete: debounceTime + distinctUntilChanged + switchMap, with a fake API whose latency varies.
// Teardown logs prove that switchMap CANCELS the stale request (HttpClient aborts the XHR the same way).
import { TestScheduler } from 'rxjs/testing';
import { debounceTime, distinctUntilChanged, switchMap, filter, map, Observable, catchError, of, timer } from 'rxjs';
const ts = new TestScheduler(() => {}); const log: string[] = [];
const latency: Record<string, number> = { ch: 2, che: 8, chen: 3 };          // 'che' is slow
const searchPorts = (q: string) => new Observable<string[]>((s) => {
  log.push(`t=${ts.now()} GET /api/ports?q=${q}`);
  let answered = false;
  const sub = timer(latency[q] ?? 1).subscribe(() => {           // rxjs timer = virtual time inside ts.run
    answered = true;
    if (q === 'boom') { s.error(new Error('500')); return; }
    s.next(['CHENNAI', 'CHENGDU', 'CHERBOURG'].filter((p) => p.toLowerCase().startsWith(q))); s.complete();
  });
  return () => { if (!answered) log.push(`t=${ts.now()}   CANCELLED ${q} (teardown before the response)`); sub.unsubscribe(); };
});
ts.run((h) => {
  //            keystrokes: c   ch          che        chen  (pause)  chen again (same text)  boom
  const input$ = h.cold('a-b---c------d-----------e----f-------|', { a: 'c', b: 'ch', c: 'che', d: 'chen', e: 'chen', f: 'boom' });
  input$.pipe(
    map((q: string) => q.trim().toLowerCase()),
    filter((q) => q.length >= 2),                      // don't search for 1 letter
    debounceTime(3),
    distinctUntilChanged(),
    switchMap((q) => searchPorts(q).pipe(catchError(() => of([`(search failed for ${q})`])))),   // catchError INSIDE
  ).subscribe({ next: (r) => log.push(`t=${ts.now()} RESULT ${JSON.stringify(r)}`), complete: () => log.push(`t=${ts.now()} complete`) });
  h.flush();
});
console.log(log.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
t=5 GET /api/ports?q=ch
t=7 RESULT ["CHENNAI","CHENGDU","CHERBOURG"]
t=9 GET /api/ports?q=che
t=16   CANCELLED che (teardown before the response)
t=16 GET /api/ports?q=chen
t=19 RESULT ["CHENNAI","CHENGDU"]
t=33 GET /api/ports?q=boom
t=34 RESULT ["(search failed for boom)"]
t=38 complete
```

**Dry run:**
1. `c` at 0 is filtered out (fewer than 2 letters). `ch` at 2 -> debounced -> request at **5**, answered at 7.
2. `che` at 6 -> request at 9. It's slow (8 frames). `chen` at 13 -> debounced to 16 -> `switchMap` **cancels** `che` (`CANCELLED che` at 16), so the stale `che` results can never overwrite `chen`'s. With `HttpClient`, this teardown **aborts the XHR** (R24 proves it).
3. `chen` typed again at 25 -> `distinctUntilChanged` drops it: no request.
4. `boom` -> the API errors. `catchError` **inside** the `switchMap` turns it into a message, and the search box keeps working. If `catchError` were placed after `switchMap` on the outer stream, the first error would **complete the whole stream**, and the box would stop searching forever.

**Fix disclosed:** the first version of this fake API used the global `setTimeout`. `TestScheduler` virtualises RxJS's own timers, not the global `setTimeout`, so no response ever arrived inside the virtual run. It was rewritten with RxJS `timer()`. A second fix: the first teardown log printed "cancelled" on **normal** completions too (teardown also runs after `complete`). An `answered` flag now separates real cancellations from normal cleanup. Neither fix changed the pipeline being taught.

## 4. Combining streams: `forkJoin`, `combineLatest`, `zip`, `withLatestFrom`
```ts
import { TestScheduler } from 'rxjs/testing';
import { forkJoin, combineLatest, zip, withLatestFrom, Observable } from 'rxjs';
const show = (title: string, f: (h: any) => Observable<unknown>) => { const ts = new TestScheduler(() => {}); const out: string[] = [];
  ts.run((h) => { f(h).subscribe({ next: (v) => out.push(`${ts.now()}:${JSON.stringify(v)}`), error: (e) => out.push(`${ts.now()}:#${e}`), complete: () => out.push(`${ts.now()}:|`) }); h.flush(); });
  console.log(title.padEnd(38), out.join('  ')); };
const A = '-a----b--|', B = '---1-----2-|';
console.log('A = -a----b--|    B = ---1-----2-|');
show('forkJoin([A, B])  (last of each)', (h) => forkJoin([h.cold(A), h.cold(B)]));
show('combineLatest([A, B])', (h) => combineLatest([h.cold(A), h.cold(B)]));
show('zip([A, B])  (pairs by index)', (h) => zip([h.cold(A), h.cold(B)]));
show('A.pipe(withLatestFrom(B))', (h) => h.cold(A).pipe(withLatestFrom(h.cold(B))));
show('forkJoin with an error in B', (h) => forkJoin([h.cold(A), h.cold('---1-#', {}, 'HTTP 404')]));
show('forkJoin with an EMPTY B (no value)', (h) => forkJoin([h.cold(A), h.cold('---|')]));
show('forkJoin({ vessel, crew }) object form', (h) => forkJoin({ vessel: h.cold('--v|', { v: 'ESSEX' }), crew: h.cold('----c|', { c: 23 }) }));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
A = -a----b--|    B = ---1-----2-|
forkJoin([A, B])  (last of each)       11:["b","2"]  11:|
combineLatest([A, B])                  3:["a","1"]  6:["b","1"]  9:["b","2"]  11:|
zip([A, B])  (pairs by index)          3:["a","1"]  9:["b","2"]  9:|
A.pipe(withLatestFrom(B))              6:["b","1"]  9:|
forkJoin with an error in B            5:#HTTP 404
forkJoin with an EMPTY B (no value)    3:|
forkJoin({ vessel, crew }) object form 5:{"vessel":"ESSEX","crew":23}  5:|
```

| Operator | Emits when | Completes when | Use it for | Java analogy |
|---|---|---|---|---|
| `forkJoin` | **Once**, when **all** complete, with each one's **last** value | right after | Several independent HTTP calls for one screen (vessel + crew + cargo) | `CompletableFuture.allOf` |
| `combineLatest` | Each time **any** emits, once all have emitted at least once | all complete | Filters + data, form fields together | |
| `zip` | When every source has a value at the **same index** | the shortest completes | Pairing request/response by order | `Stream.zip`-like (Guava `Streams.zip`) |
| `withLatestFrom` | Only when the **source** emits, with the latest of the others | the source completes | "On Save click, take the current form value" | |

**Gotchas proven above:**
- `forkJoin` with an error in **any** source errors immediately (`5:#HTTP 404`), and you lose the other results. Put `catchError(() => of(null))` on each call if partial data is acceptable.
- `forkJoin` with a source that completes **without** a value completes with **no value at all** (`3:|`). A UI waiting for it hangs. Typical cause: an `EMPTY` from a `filter`ed stream.
- `forkJoin` only works with streams that **complete** (HTTP does; `valueChanges` and `interval` don't).
- `withLatestFrom` emits nothing until the other stream has a value (`a` at 1 was dropped because `B` had nothing yet).

## 5. Unsubscribe strategies: which ones really stop the leak?
> **In one line:** a subscription to a stream that never completes keeps running (and keeps your component alive in memory) **after the component is destroyed**, unless something unsubscribes.

Seven components subscribe to a 5 ms `interval`. All are destroyed after 40 ms, and then the test counts ticks for 60 ms more:

```ts
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { AsyncPipe } from '@angular/common';
import { interval, Subject, takeUntil, Subscription, tap, finalize } from 'rxjs';
const ticks: Record<string, number> = {};
const ticker = (name: string) => interval(5).pipe(tap(() => ticks[name] = (ticks[name] ?? 0) + 1), finalize(() => ticks[name + ' finalized'] = 1));

@Component({ selector: 'leaky', template: `leaky` })
class Leaky { constructor() { ticker('1 leaky (no unsubscribe)').subscribe(); } }
@Component({ selector: 'manual', template: `manual` })
class Manual { private sub: Subscription = ticker('2 manual unsubscribe in ngOnDestroy').subscribe(); ngOnDestroy() { this.sub.unsubscribe(); } }
@Component({ selector: 'until-subject', template: `subject` })
class UntilSubject { private destroy$ = new Subject<void>(); constructor() { ticker('3 takeUntil(destroy$)').pipe(takeUntil(this.destroy$)).subscribe(); }
  ngOnDestroy() { this.destroy$.next(); this.destroy$.complete(); } }
@Component({ selector: 'until-destroyed', template: `ud` })
class UntilDestroyed { constructor() { ticker('4 takeUntilDestroyed()').pipe(takeUntilDestroyed()).subscribe(); } }
@Component({ selector: 'until-destroyed-later', template: `udl` })
class UntilDestroyedLater { private ref = inject(DestroyRef); ngOnInit() { ticker('5 takeUntilDestroyed(destroyRef) in ngOnInit').pipe(takeUntilDestroyed(this.ref)).subscribe(); } }
@Component({ selector: 'async-pipe', imports: [AsyncPipe], template: `{{ t$ | async }}` })
class AsyncP { t$ = ticker('6 async pipe'); }
@Component({ selector: 'to-signal', template: `{{ t() }}` })
class ToSig { t = toSignal(ticker('7 toSignal'), { initialValue: -1 }); }

@Component({ selector: 'app-u', imports: [Leaky, Manual, UntilSubject, UntilDestroyed, UntilDestroyedLater, AsyncP, ToSig],
  template: `@if (show()) { <leaky /><manual /><until-subject /><until-destroyed /><until-destroyed-later /><async-pipe /><to-signal /> }` })
class App { show = signal(true); }
const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
const f = TestBed.createComponent(App); await f.whenStable();
await wait(40);
f.componentInstance.show.set(false); await f.whenStable();          // destroy all children
const atDestroy = { ...ticks };
await wait(60);
for (const k of Object.keys(ticks).filter((k) => !k.endsWith('finalized')).sort())
  console.log(k.padEnd(46), 'ticks after destroy:', String(ticks[k] - atDestroy[k]).padStart(2), '| finalized:', ticks[k + ' finalized'] ? 'yes' : 'NO -> LEAK');
process.exit(0);   // the leaky interval would otherwise keep node alive forever -- that IS the leak
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1 leaky (no unsubscribe)                       ticks after destroy: 12 | finalized: NO -> LEAK
2 manual unsubscribe in ngOnDestroy            ticks after destroy:  0 | finalized: yes
3 takeUntil(destroy$)                          ticks after destroy:  0 | finalized: yes
4 takeUntilDestroyed()                         ticks after destroy:  0 | finalized: yes
5 takeUntilDestroyed(destroyRef) in ngOnInit   ticks after destroy:  0 | finalized: yes
6 async pipe                                   ticks after destroy:  0 | finalized: yes
7 toSignal                                     ticks after destroy:  0 | finalized: yes
```

**Reading the results:** only the leaky one kept ticking (12 extra ticks, never finalized; the script even has to call `process.exit`, because the leaked interval would keep Node alive forever, which **is** the leak). All six strategies stopped at destroy time.

| Strategy | How | Pros | Cons |
|---|---|---|---|
| `async` pipe | `{{ obs$ \| async }}` | Subscribes and unsubscribes automatically; calls `markForCheck` (works with OnPush) | Each `\| async` is a separate subscription (cold = several calls) |
| `toSignal(obs$)` | Signal in the template | Automatic cleanup, signal-friendly | Needs an injection context (§6) |
| `takeUntilDestroyed()` | In a constructor/field | One line, automatic | Outside an injection context you must pass `DestroyRef` (case 5) |
| `takeUntil(destroy$)` | Subject + `ngOnDestroy` | Works in older versions | Boilerplate; must be the **last** operator (from memory: an operator after it, like `switchMap`, can keep inner subscriptions alive) |
| Manual `unsubscribe()` | Keep the `Subscription` | Explicit | Easy to forget; one field per subscription |
| `take(1)` / `first()` | For one-shot streams | Simple | Only if you really need one value |

**Do I need to unsubscribe from `HttpClient`?** It completes after one response, so a leak is unlikely, but a destroyed component can still receive the response and run code. With `switchMap`/`takeUntilDestroyed`/`async`, the request is **cancelled** when it's no longer needed. From memory, not run on the box (R24 runs HttpClient).

**Memory leak hunting** (from memory, not run on the box): Chrome DevTools -> Memory -> take a heap snapshot, navigate away and back several times, take another, then search for your component class name. Instances that should be gone but are still retained by a `SafeSubscriber` point to a missing unsubscribe.

## 6. Signals interop: `toSignal` and `toObservable`
```ts
import { signal, computed, ApplicationRef, inject } from '@angular/core';
import { toSignal, toObservable } from '@angular/core/rxjs-interop';
import { BehaviorSubject, of, Subject, delay, switchMap } from 'rxjs';
// 1) toSignal: Observable -> Signal (subscribes now, unsubscribes on destroy)
const status$ = new BehaviorSubject<'IDLE' | 'SAVING'>('IDLE');
await TestBed.runInInjectionContext(async () => {
  const status = toSignal(status$, { requireSync: true });        // BehaviorSubject emits synchronously -> no undefined
  const label = computed(() => status() === 'SAVING' ? 'Saving...' : 'Saved');
  console.log('1) toSignal requireSync:', status(), label());
  status$.next('SAVING'); console.log('   after next:', status(), label());
  const later = toSignal(new Subject<number>());                  // no initial value -> undefined until it emits
  console.log('   toSignal of a Subject before any value:', later());
  const fromHttp = toSignal(of([1, 2, 3]).pipe(delay(5)), { initialValue: [] as number[] });
  console.log('   initialValue while "HTTP" is in flight:', JSON.stringify(fromHttp()));
  await new Promise((r) => setTimeout(r, 10)); console.log('   after it arrives:', JSON.stringify(fromHttp()));
});
// 2) toObservable: Signal -> Observable (emits via an effect: async, and only the LAST of several sync writes)
await TestBed.runInInjectionContext(async () => {
  const appRef = inject(ApplicationRef);
  const query = signal('ch'); const seen: string[] = [];
  toObservable(query).pipe(switchMap((q) => of(`results for ${q}`))).subscribe((v) => seen.push(v));
  console.log('2) toObservable right after subscribe:', JSON.stringify(seen), '(nothing yet: it is effect-based)');
  await appRef.whenStable(); console.log('   after a CD pass:', JSON.stringify(seen));
  query.set('che'); query.set('chen'); await appRef.whenStable();
  console.log('   after set(che), set(chen), one pass:', JSON.stringify(seen), '(che was skipped)');
});
// 3) toSignal outside an injection context fails (it needs a DestroyRef to clean up)
try { toSignal(of(1)); } catch (e: any) { console.log('3)', e.message.split('.')[0]); }
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1) toSignal requireSync: IDLE Saved
   after next: SAVING Saving...
   toSignal of a Subject before any value: undefined
   initialValue while "HTTP" is in flight: []
   after it arrives: [1,2,3]
2) toObservable right after subscribe: [] (nothing yet: it is effect-based)
   after a CD pass: ["results for ch"]
   after set(che), set(chen), one pass: ["results for ch","results for chen"] (che was skipped)
3) NG0203: toSignal() can only be used within an injection context such as a constructor, a factory function, a field initializer, or a function used with `runInInjectionContext`
```

**Rules learned from the run:**
1. `toSignal(obs$)` subscribes **immediately** and keeps the latest value. Before the first emission, the value is `undefined`, unless you pass `initialValue` (`[]` while the "HTTP" call was in flight) or `requireSync: true` for streams that emit synchronously (a `BehaviorSubject`). It unsubscribes automatically when its injection context is destroyed, which is why it fails outside one (NG0203).
2. `toObservable(signal)` is built on an **effect**: nothing is emitted synchronously, the first value arrives after a CD pass, and **only the latest** of several synchronous writes is emitted (`che` was skipped). Good for feeding a signal into `switchMap`; bad if you need every value.
3. The common Angular 22 shape: route param or filter **signal** -> `toObservable` -> `debounceTime` / `switchMap(http)` -> `toSignal` -> `computed` -> template. From memory, not run on the box: newer `resource()` / `httpResource()` APIs do this in one step.

## 7. Marble testing: the real thing
> **In one line:** describe the input timeline and the expected output timeline as marble strings, and `TestScheduler` runs the code in virtual time and compares them frame by frame.

**New terms:**
- **`hot(m)`**: a stream that's already "running" (subscription starts at frame 0 of the test); `^` can mark the subscription point.
- **`cold(m)`**: starts when subscribed (an HTTP fake).
- **`expectObservable(obs).toBe(m, values)`**: asserts the output timeline.
- **`expectSubscriptions(cold.subscriptions).toBe('--^---!')`**: asserts **when** an inner was subscribed (`^`) and unsubscribed (`!`), which proves cancellation.

```ts
// RxJS marble TESTS: expectObservable(...).toBe(expectedMarbles), with node:assert as the comparator.
import { TestScheduler } from 'rxjs/testing';
import { deepStrictEqual } from 'node:assert';
import { debounceTime, distinctUntilChanged, switchMap, mergeMap, Observable, OperatorFunction } from 'rxjs';
// code under test: the autocomplete pipeline, with the "API" injected so tests can fake it
const autocomplete = (search: (q: string) => Observable<string>, flatten: typeof switchMap | typeof mergeMap = switchMap): OperatorFunction<string, string> =>
  (input$) => input$.pipe(debounceTime(2), distinctUntilChanged(), (flatten as typeof switchMap)((q: string) => search(q)));
const test = (name: string, body: (ts: TestScheduler) => void) => {
  const ts = new TestScheduler((actual, expected) => deepStrictEqual(actual, expected));
  try { body(ts); console.log('PASS', name); }
  catch (e: any) { console.log('FAIL', name, '\n' + e.message.split('\n').slice(0, 16).join('\n')); }
};
test('debounces, ignores repeats, and only the latest search wins', (ts) => ts.run(({ cold, hot, expectObservable, expectSubscriptions }) => {
  const input = hot('a-b---b---c---|', { a: 'ch', b: 'che', c: 'chen' });
  const api: Record<string, Observable<string>> = { che: cold<string>('---x|', { x: 'R(che)' }), chen: cold<string>('-y|', { y: 'R(chen)' }) };
  expectObservable(input.pipe(autocomplete((q) => api[q] ?? (cold('|') as Observable<string>)))).toBe('-------x-----y|', { x: 'R(che)', y: 'R(chen)' });   // x at 7, y at 13, complete at 14
  expectSubscriptions((api['che'] as any).subscriptions).toBe('----^---!');
}));
test('a slow old response must not overwrite a newer one (switchMap)', (ts) => ts.run(({ cold, hot, expectObservable }) => {
  const input = hot('a---b-------|', { a: 'che', b: 'chen' });
  const api: Record<string, Observable<string>> = { che: cold<string>('------x|', { x: 'OLD' }), chen: cold<string>('-y|', { y: 'NEW' }) };
  expectObservable(input.pipe(autocomplete((q) => api[q]))).toBe('-------y----|', { y: 'NEW' });
}));
test('SAME test, but the code was "refactored" to mergeMap (this test should catch the bug)', (ts) => ts.run(({ cold, hot, expectObservable }) => {
  const input = hot('a---b-------|', { a: 'che', b: 'chen' });
  const api: Record<string, Observable<string>> = { che: cold<string>('------x|', { x: 'OLD' }), chen: cold<string>('-y|', { y: 'NEW' }) };
  expectObservable(input.pipe(autocomplete((q) => api[q], mergeMap))).toBe('-------y----|', { y: 'NEW' });
}));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
PASS debounces, ignores repeats, and only the latest search wins
PASS a slow old response must not overwrite a newer one (switchMap)
FAIL SAME test, but the code was "refactored" to mergeMap (this test should catch the bug) 
Expected values to be strictly deep-equal:
+ actual - expected
... Skipped lines

  [
    {
      frame: 7,
      notification: {
        error: undefined,
...
    {
+     frame: 8,
+     notification: {
+       error: undefined,
+       kind: 'N',
+       value: 'OLD'
```

**Reading the results:**
- Test 1 passes: `che` is requested at 4 (`ch` at 0 was replaced by `che` at 2, + debounce 2), its fake API is subscribed from 4 to 8 (`----^---!`), the repeated `che` at 6 is ignored, and `chen` (typed at 10, debounced to 12) answers at 13.
- Test 2 passes: the old slow response is cancelled by `switchMap`.
- Test 3 **fails on purpose**: the same test against a "refactor" to `mergeMap` shows `OLD` arriving at frame 8, **after** `NEW`. That's exactly the race bug users see as "the results flicker back to the old search". **This is why you write marble tests for stream logic.**

**Fix disclosed (to the test, not the code):** in the first run, test 1 **failed** because my expected marble put `chen`'s result at frame 12. The real answer is 13: debounce to 12, plus 1 frame of fake API latency. The expected string was corrected to `-------x-----y|`. Count frames carefully; each character, including `|`, is one frame (from memory: letters inside `( )` groups share a frame).

**Angular tie-in:** the same `TestScheduler` works inside Jest/Vitest tests of Angular services (with `expect(actual).toEqual(expected)` as the comparator). R28 covers TestBed + HttpTestingController.

## 8. Common mistakes
1. **`mergeMap` for search:** stale responses overwrite new ones (test 3).
2. **`switchMap` for saves:** a second click **cancels** the first save mid-flight (the server may or may not have processed it). Use `concatMap` (order) or `exhaustMap` (ignore double clicks).
3. **`catchError` on the outer stream:** the first error kills the stream (§3).
4. **Nested subscribes** (`a$.subscribe(a => b$.subscribe(...))`): no cancellation, leaks, callback hell. Use a flattening operator.
5. **`forkJoin` on non-completing streams** (`valueChanges`): it never emits.
6. **`takeUntil` not last** in the pipe: it may not cancel inner subscriptions.
7. **Several `| async` on one cold HTTP stream**: duplicate requests. Use one `@if (x$ | async; as x)`, `shareReplay(1)`, or `toSignal`.
8. **`toSignal` in a method** (not an injection context): NG0203.
9. **Expecting `toObservable` to emit every write**: it emits the latest per effect run.

## 9. Interview questions
1. **switchMap vs mergeMap vs concatMap vs exhaustMap?** See the table and the timeline in §2 (cancel / parallel / queue / ignore). Name a use case for each.
2. **Why is switchMap right for autocomplete?** It cancels stale requests, so the newest query's results always win; cancellation also aborts the HTTP request.
3. **How do you prevent a double submit?** `exhaustMap` on the click stream (and disable the button, and use an idempotency key on the backend).
4. **forkJoin vs combineLatest?** Once with the last values when all complete vs on every emission after all have emitted. forkJoin needs completing sources and fails fast on errors.
5. **How do you prevent memory leaks from subscriptions?** `async` pipe, `toSignal`, `takeUntilDestroyed`. Avoid manual subscribes in components (real run: only the unmanaged one leaked).
6. **What does `takeUntilDestroyed` need?** An injection context, or an explicit `DestroyRef`.
7. **`toSignal` vs `async` pipe?** Both auto-unsubscribe. `toSignal` gives a signal usable in `computed` and in TS code; `async` is template-only.
8. **What is a higher-order Observable?** An Observable of Observables, flattened by `*Map`/`*All` operators.
9. **What is marble testing and why use it?** Virtual-time tests with timeline strings; they prove timing, cancellation (`expectSubscriptions`) and races deterministically.
10. **Where should `catchError` go in a `switchMap` pipeline?** Inside the inner Observable.
11. **Custom RxJS operator?** A function `(source) => new Observable(...)` or a `pipe(...)` composition (R20 P1). That's the roadmap's "Expert: custom RxJS operator".

## 10. Scenario questions
1. **"A user clicks Approve on a DMS document three times quickly; the backend gets three approvals."** `exhaustMap` on the click stream, disable the button while pending, and make the Spring endpoint idempotent.
2. **"The details panel sometimes shows the previous vessel."** Route param -> `switchMap(id => http.get(...))`. It was probably `mergeMap` or nested subscribes.
3. **"A dashboard needs 4 independent APIs and must render when all are ready, but a failed widget must not blank the page."** `forkJoin({ a: a$.pipe(catchError(() => of(null))), ... })`.
4. **"Upload 50 files, at most 3 at a time, in any order."** `from(files).pipe(mergeMap(upload, 3))`.
5. **"A real-time notification stream (websocket) must stop when leaving the page."** `webSocket(...)` + `takeUntilDestroyed()` or `toSignal`, plus `retry` with backoff for reconnects.

## 11. Revision summary
- Flattening: merge = parallel, concat = queue, switch = cancel the old, exhaust = ignore the new. Proven on 6,000 random timelines.
- Autocomplete = `debounceTime` + `distinctUntilChanged` + `switchMap` + inner `catchError`.
- `forkJoin` (all complete, last values, fails fast, empty = no value), `combineLatest` (any emits), `zip` (by index), `withLatestFrom` (source-driven).
- Unsubscribe: `async`, `toSignal`, `takeUntilDestroyed` (DestroyRef outside the constructor), `takeUntil` last, manual.
- `toSignal` (immediate, `initialValue`/`requireSync`, injection context), `toObservable` (effect-based, latest only).
- Marble tests: `hot`/`cold`, `expectObservable().toBe()`, `expectSubscriptions()`; they catch the switchMap -> mergeMap race.

Practice: [day-R21-practice.md](day-R21-practice.md).
