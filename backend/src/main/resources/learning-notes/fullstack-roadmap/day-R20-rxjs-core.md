# Fullstack Roadmap Day R20: RxJS 1, the Core (Observable, Observer, Subscription, Subjects, Cold vs Hot, Core Operators, Marbles)

**Goal:** understand RxJS from the inside: what an Observable really is, why it's lazy, how subscriptions end, the four Subjects, cold vs hot, and the everyday operators. The roadmap marks this module **"Very Important"**: Angular's `HttpClient`, router events and forms all speak RxJS.

**Plan position:** Month 4, Angular day 5. You already know Project Reactor (dev-essentials Day 14). RxJS is the same Reactive Streams idea in TypeScript, so the mapping is in section 9.

**How this note was verified:** RxJS 7.8.2 (the version `ng new` 22.3 pins, `~7.8.0`), compiled with TypeScript 6.0.3 (through `ngc`) and run in node v24.22.1. Time-based operators were run in **virtual time** with RxJS's own `TestScheduler`, so the frame numbers are exact and repeatable. Two independent checks:
1. A hand-written mini Observable vs RxJS on 3,000 random pipelines (0 mismatches).
2. Hand models of `debounceTime` and `distinctUntilChanged` vs RxJS on 4,000 random timelines (0 mismatches, after one disclosed fix to the model).

Anything not run says **from memory, not run on the box**.

---

## 1. What reactive programming is
> **In one line:** instead of *asking* for data (pull: `list.get(i)`), you *subscribe* and data is *pushed* to you when it's ready, as a stream over time.
>
> **Picture:** a newspaper subscription. You don't go to the press every morning; the paper arrives. You can cancel (unsubscribe). The paper can stop for good (complete), or the press can burn down (error).

| | Single value | Many values |
|---|---|---|
| **Pull** (you ask) | a function call `get()` | an `Iterator` / Java `Stream` |
| **Push** (it tells you) | a `Promise` / `CompletableFuture` | an **Observable** / Reactor `Flux` |

**New terms:**
- **Stream**: a sequence of events over time.
- **Observable**: a lazy description of a stream; nothing runs until `subscribe()`.
- **Observer**: the object with `next(value)`, `error(err)` and `complete()` callbacks that receives events.
- **Subscription**: the handle returned by `subscribe()`; `unsubscribe()` stops it and runs the cleanup (**teardown**).
- **Producer**: the code inside the Observable that creates values (a timer, an HTTP request, DOM events).
- **Operator**: a function that takes an Observable and returns a new one (`map`, `filter`, ...), chained with `pipe()`.
- **The contract**: `next*` then at most one of `error` or `complete`. After that, nothing more.

## 2. Observable, Observer, Subscription: the lifecycle
```ts
import { Observable, Observer } from 'rxjs';
// An Observable is a FUNCTION that, when subscribed, pushes values to an observer. Nothing happens until subscribe().
const log: string[] = [];
const vesselPositions$ = new Observable<string>((subscriber) => {
  log.push('  producer started');                       // runs once PER subscribe (cold)
  subscriber.next('13.08N 80.29E');
  subscriber.next('13.10N 80.31E');
  const id = setTimeout(() => { subscriber.next('13.12N 80.33E (late)'); subscriber.complete(); }, 10);
  return () => { clearTimeout(id); log.push('  teardown: timer cleared'); };   // runs on complete, error or unsubscribe
});
log.push('1) created, nobody subscribed yet');
const observer: Observer<string> = {
  next: (v) => log.push(`  next ${v}`), error: (e) => log.push(`  error ${e}`), complete: () => log.push('  complete'),
};
log.push('2) subscriber A (stays to the end)');
vesselPositions$.subscribe(observer);
log.push('3) subscriber B (unsubscribes immediately)');
const subB = vesselPositions$.subscribe((v) => log.push(`  B got ${v}`));
subB.unsubscribe();
await new Promise((r) => setTimeout(r, 30));
console.log(log.join('\n'));

// Error ends the stream; values after complete/error are ignored
const out: string[] = [];
new Observable<number>((s) => { s.next(1); s.error(new Error('HTTP 500')); s.next(2); s.complete(); })
  .subscribe({ next: (v) => out.push(`next ${v}`), error: (e) => out.push(`error ${e.message}`), complete: () => out.push('complete') });
console.log('4) after error:', out);

// Promise vs Observable: eager vs lazy
const p = new Promise<number>((res) => { console.log('5) promise executor runs NOW (eager)'); res(1); });
const o = new Observable<number>((s) => { console.log('5) observable producer runs only on subscribe (lazy)'); s.next(1); s.complete(); });
console.log('5) both created');
await p; o.subscribe();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1) created, nobody subscribed yet
2) subscriber A (stays to the end)
  producer started
  next 13.08N 80.29E
  next 13.10N 80.31E
3) subscriber B (unsubscribes immediately)
  producer started
  B got 13.08N 80.29E
  B got 13.10N 80.31E
  teardown: timer cleared
  next 13.12N 80.33E (late)
  complete
  teardown: timer cleared
4) after error: [ 'next 1', 'error HTTP 500' ]
5) promise executor runs NOW (eager)
5) both created
5) observable producer runs only on subscribe (lazy)
```

**Dry run:**
1. Creating the Observable runs nothing (`1)` and no `producer started` yet).
2. Subscriber A: the producer runs (**cold**: one execution per subscriber), two values arrive synchronously, and a timer is set.
3. Subscriber B: a **second** execution starts (`producer started` again). B gets the two sync values, then `unsubscribe()` runs B's teardown immediately (`timer cleared`), so B never sees the late value.
4. 10 ms later, A's timer fires: `late`, `complete`, then A's teardown runs **automatically** on completion.
5. Error: `next 1`, then `error HTTP 500`. The `next(2)` and `complete()` after it are ignored (the contract).
6. A Promise's body runs **immediately** when it is created (eager). The Observable's body waits for `subscribe` (lazy).

**Promise vs Observable:**

| | Promise | Observable |
|---|---|---|
| Starts | Eagerly, on creation | Lazily, on subscribe |
| Values | Exactly one (or a rejection) | 0..N, then maybe complete/error |
| Cancel | No | `unsubscribe()` runs the teardown (HTTP calls are aborted, R24) |
| Re-run | No (cached result) | Each subscribe re-runs (cold) |
| Operators | `then` | 100+ (`map`, `switchMap`, `retry`, `debounceTime` ...) |

### 2.1 How it works inside: a 40-line Observable, checked against RxJS
An Observable is really just a **function wrapped in a class**: `subscribe(observer)` calls the producer function with a guarded observer. Operators are functions `Observable -> Observable` that subscribe to the source inside their own producer:

```ts
// A ~40-line Observable with map/filter/take/scan, checked against real RxJS on random inputs
import { from, map as rmap, filter as rfilter, take as rtake, scan as rscan, Observable as RxObservable } from 'rxjs';
type Obs<T> = { next: (v: T) => void; complete: () => void; closed: boolean };
class Mini<T> {
  constructor(private producer: (o: Obs<T>) => (() => void) | void) {}
  subscribe(next: (v: T) => void, complete: () => void = () => {}) {
    let teardown: (() => void) | undefined;   // declared BEFORE the producer runs: complete() may fire synchronously
    const o: Obs<T> = { closed: false, next: (v) => { if (!o.closed) next(v); }, complete: () => { if (!o.closed) { o.closed = true; complete(); teardown?.(); } } };
    teardown = this.producer(o) || undefined;
    if (o.closed) teardown?.();                 // completed during the producer: clean up now
    return { unsubscribe: () => { o.closed = true; teardown?.(); } };
  }
  pipe<R>(op: (src: Mini<T>) => Mini<R>) { return op(this); }
  static fromArray<T>(xs: T[]) { return new Mini<T>((o) => { for (const x of xs) { if (o.closed) return; o.next(x); } o.complete(); }); }
}
const map = <T, R>(f: (v: T, i: number) => R) => (src: Mini<T>) => new Mini<R>((o) => { let i = 0; const s = src.subscribe((v) => o.next(f(v, i++)), () => o.complete()); return () => s.unsubscribe(); });
const filter = <T>(p: (v: T) => boolean) => (src: Mini<T>) => new Mini<T>((o) => { const s = src.subscribe((v) => { if (p(v)) o.next(v); }, () => o.complete()); return () => s.unsubscribe(); });
const scan = <T, A>(f: (a: A, v: T) => A, seed: A) => (src: Mini<T>) => new Mini<A>((o) => { let acc = seed; const s = src.subscribe((v) => o.next(acc = f(acc, v)), () => o.complete()); return () => s.unsubscribe(); });
const take = <T>(n: number) => (src: Mini<T>) => new Mini<T>((o) => {
  if (n <= 0) { o.complete(); return; }
  let c = 0; let s: { unsubscribe(): void } | undefined; let done = false;
  s = src.subscribe((v) => { if (done) return; o.next(v); if (++c >= n) { done = true; o.complete(); s?.unsubscribe(); } }, () => o.complete());
  if (done) s.unsubscribe();
  return () => s?.unsubscribe();
});
const collectMini = (m: Mini<number>) => { const out: (number | string)[] = []; m.subscribe((v) => out.push(v), () => out.push('|')); return out.join(','); };
const collectRx = (m: RxObservable<number>) => { const out: (number | string)[] = []; m.subscribe({ next: (v) => out.push(v), complete: () => out.push('|') }); return out.join(','); };
let seed = 5; const R = (n: number) => (seed = (seed * 48271) % 2147483647) % n;
let mismatches = 0; const N = 3000;
for (let t = 0; t < N; t++) {
  const xs = Array.from({ length: R(12) }, () => R(20) - 5);
  const k = R(3), n = R(8), d = 1 + R(4);
  const a = collectMini(Mini.fromArray(xs).pipe(map((v: number, i) => v * k + i)).pipe(filter((v: number) => v % d !== 0)).pipe(scan((acc: number, v: number) => acc + v, 0)).pipe(take(n)));
  const b = collectRx(from(xs).pipe(rmap((v, i) => v * k + i), rfilter((v) => v % d !== 0), rscan((acc, v) => acc + v, 0), rtake(n)));
  if (a !== b) { mismatches++; if (mismatches < 4) console.log('diff', xs, k, n, d, a, b); }
}
console.log(`${N} random pipelines map->filter->scan->take, mismatches vs RxJS 7.8.2 = ${mismatches}`);
console.log('example:', collectMini(Mini.fromArray([3, 1, 4, 1, 5, 9, 2, 6]).pipe(map((v: number) => v * 2)).pipe(filter((v: number) => v > 4)).pipe(take(3))));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
3000 random pipelines map->filter->scan->take, mismatches vs RxJS 7.8.2 = 0
example: 6,8,10,|
```

**What the model shows:**
- `pipe(op)` is just `op(this)`. Chaining builds a chain of nested producers. **Nothing runs until the last one is subscribed**, then each one subscribes to its source, from the end back to the beginning.
- The `closed` flag enforces the contract (no `next` after `complete`).
- `take(n)` **unsubscribes from its source** after n values. That's how `take(1)` stops an infinite stream.

**Fix disclosed:** the first version of this model crashed with `ReferenceError: Cannot access 'teardown' before initialization`. A synchronous source (`fromArray`) called `complete()` **while the producer was still running**, before the `teardown` variable had been assigned. The fix declares `teardown` before running the producer and cleans up right after if it already completed. Real RxJS handles this exact case too (from memory: `Subscriber` adds the teardown to an already-closed subscription and runs it immediately).

**Cost:** each operator adds one subscriber object and one function call per value: O(operators) per value. Memory: O(operators) per subscription.

## 3. Subjects: Observables you can push into
> **In one line:** a Subject is both an Observable (you can subscribe) and an Observer (you can call `next`), and it **multicasts**: one `next()` reaches every current subscriber.
>
> **Picture:** a radio station. **Subject** = live radio (tune in late, miss what was said). **BehaviorSubject** = live radio that repeats the last announcement to anyone who tunes in. **ReplaySubject(n)** = it replays the last n announcements. **AsyncSubject** = it only broadcasts the final result when the show ends.

```ts
import { Subject, BehaviorSubject, ReplaySubject, AsyncSubject } from 'rxjs';
const run = (name: string, s: Subject<string>) => {
  const out: string[] = [];
  s.subscribe({ next: (v) => out.push(`A:${v}`), complete: () => out.push('A:|') });
  s.next('v1'); s.next('v2');
  s.subscribe({ next: (v) => out.push(`B:${v}`), complete: () => out.push('B:|') });   // late subscriber
  s.next('v3'); s.complete();
  s.subscribe({ next: (v) => out.push(`C:${v}`), complete: () => out.push('C:|') });   // after complete
  console.log(name.padEnd(22), out.join(' '));
};
run('Subject', new Subject<string>());
run('BehaviorSubject(v0)', new BehaviorSubject<string>('v0'));
run('ReplaySubject(2)', new ReplaySubject<string>(2));
run('AsyncSubject', new AsyncSubject<string>());
const b = new BehaviorSubject(0); b.next(5);
console.log('BehaviorSubject.getValue() =', b.getValue(), '| value =', b.value);
// one execution shared by many subscribers (multicast)
let execs = 0; const s = new Subject<number>();
s.subscribe(() => execs++); s.subscribe(() => execs++); s.next(1);
console.log('one next() reached', execs, 'subscribers');
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
Subject                A:v1 A:v2 A:v3 B:v3 A:| B:| C:|
BehaviorSubject(v0)    A:v0 A:v1 A:v2 B:v2 A:v3 B:v3 A:| B:| C:|
ReplaySubject(2)       A:v1 A:v2 B:v1 B:v2 A:v3 B:v3 A:| B:| C:v2 C:v3 C:|
AsyncSubject           A:v3 B:v3 A:| B:| C:v3 C:|
BehaviorSubject.getValue() = 5 | value = 5
one next() reached 2 subscribers
```

**Reading the table (A subscribes first, then v1 and v2 are sent, then B subscribes, then v3 and complete, then C subscribes):**

| Type | What a late subscriber gets | After complete, a new subscriber gets | Typical Angular use |
|---|---|---|---|
| `Subject` | only future values (B: v3) | only `complete` | Event bus: "save clicked" |
| `BehaviorSubject(init)` | the **current** value immediately, then future (B: v2, v3) | only `complete` | **State** with a current value (logged-in user, selected vessel); `getValue()` reads it synchronously |
| `ReplaySubject(n)` | the last n values, then future (B: v1, v2, v3) | the last n values + `complete` (C: v2, v3) | Caching the last n messages |
| `AsyncSubject` | nothing until complete, then the **last** value (v3) | last value + complete | Rare; a "final result" |

**Gotcha:** `BehaviorSubject` **requires** an initial value; `ReplaySubject(1)` is similar but has no value until the first `next`. In modern Angular, **signals** often replace `BehaviorSubject` for state (R18 §7). `BehaviorSubject` is still everywhere in existing code and services.

**Best practice:** keep the Subject **private** and expose `subject.asObservable()`, so components can't call `next()` (the same idea as `asReadonly()` for signals).

## 4. Cold vs hot, `share` and `shareReplay`
> **In one line:** a **cold** Observable starts a new producer for each subscriber (every subscribe = a new HTTP call); a **hot** one has a producer that runs anyway and is shared (DOM clicks, websockets, Subjects).

```ts
import { Observable, share, shareReplay, interval, take, Subject } from 'rxjs';
// cold: every subscriber gets its OWN execution (think: every subscriber triggers its own HTTP request)
let httpCalls = 0;
const fakeHttp$ = new Observable<string>((s) => { httpCalls++; const id = setTimeout(() => { s.next(`vessels#${httpCalls}`); s.complete(); }, 5); return () => clearTimeout(id); });
const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
fakeHttp$.subscribe(); fakeHttp$.subscribe(); fakeHttp$.subscribe(); await wait(20);
console.log('cold, 3 subscribers -> HTTP calls:', httpCalls);
httpCalls = 0;
const shared$ = fakeHttp$.pipe(share());
const got: string[] = [];
shared$.subscribe((v) => got.push('A ' + v)); shared$.subscribe((v) => got.push('B ' + v)); await wait(20);
shared$.subscribe((v) => got.push('C ' + v)); await wait(20);               // after completion: share() starts a NEW execution
console.log('share(): A and B share one call; C after completion re-runs ->', got, 'calls:', httpCalls);
httpCalls = 0; got.length = 0;
const cached$ = fakeHttp$.pipe(shareReplay({ bufferSize: 1, refCount: false }));
cached$.subscribe((v) => got.push('A ' + v)); await wait(20);
cached$.subscribe((v) => got.push('B ' + v)); cached$.subscribe((v) => got.push('C ' + v));
console.log('shareReplay(1): late subscribers get the cached value ->', got, 'calls:', httpCalls);
// hot: produces whether or not anyone listens (like a websocket or DOM clicks)
const clicks = new Subject<string>(); const seen: string[] = [];
clicks.next('click-1 (nobody listening, lost)');
clicks.subscribe((v) => seen.push(v)); clicks.next('click-2');
console.log('hot:', seen);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
cold, 3 subscribers -> HTTP calls: 3
share(): A and B share one call; C after completion re-runs -> [ 'A vessels#1', 'B vessels#1', 'C vessels#2' ] calls: 2
shareReplay(1): late subscribers get the cached value -> [ 'A vessels#1', 'B vessels#1', 'C vessels#1' ] calls: 1
hot: [ 'click-2' ]
```

**Dry run:**
1. Cold: 3 subscribers -> **3 HTTP calls**. That's the classic bug of a template using `vessels$ | async` three times.
2. `share()`: A and B subscribe before the call finishes and share **one** call (`vessels#1`). C subscribes **after** it completed, and `share()` starts a **new** execution (`vessels#2`). `share` does **not** cache.
3. `shareReplay({ bufferSize: 1, refCount: false })`: one call; late subscribers get the cached value. That's the standard way to cache a lookup list (ports, currencies).
4. Hot Subject: `click-1` was sent before anyone listened and is lost.

**`shareReplay` gotcha:** with `refCount: false` (the default), the source subscription is kept even when all subscribers leave. That's fine for a finite HTTP call, but a **leak** for an infinite source (a websocket or `interval`). Use `refCount: true` for those. From memory, not run on the box.

## 5. Everyday operators, in virtual time (marble diagrams)
> **In one line:** marble syntax draws a stream as text: each character is one frame of time; `-` = nothing, a letter = a value, `|` = complete, `#` = error.

**New terms:**
- **Marble diagram**: a picture of a stream over time.
- **`TestScheduler`**: RxJS's virtual clock; time-based operators run instantly and exactly. Each line below prints `frame:value`.
- **`cold(marbles)`**: creates a cold test Observable from a marble string.

```ts
import { TestScheduler } from 'rxjs/testing';
import { map, filter, tap, scan, take, debounceTime, distinctUntilChanged, catchError, retry, finalize, of, defer, Observable } from 'rxjs';
// Marble syntax: each character is 1 "frame" of virtual time; letters = values, | = complete, # = error, - = nothing
const ts = new TestScheduler(() => {});
// record with times: use the scheduler's now()
const timed = (title: string, build: (h: any) => Observable<unknown>) => ts.run((h) => {
  const out: string[] = []; const t0 = ts.now();          // print times relative to the start of this run (frame numbers)
  build(h).subscribe({ next: (v) => out.push(`${ts.now() - t0}:${JSON.stringify(v)}`), error: (e) => out.push(`${ts.now() - t0}:#${e?.message ?? e}`), complete: () => out.push(`${ts.now() - t0}:|`) });
  h.flush();
  console.log(title.padEnd(40), out.join('  '));
});
const v = { a: 1, b: 2, c: 3, d: 4, e: 5 };
timed('source           -a-b-c-d-e|', (h) => h.cold('-a-b-c-d-e|', v));
timed('map(x*10)', (h) => h.cold('-a-b-c-d-e|', v).pipe(map((x: number) => x * 10)));
timed('filter(odd)', (h) => h.cold('-a-b-c-d-e|', v).pipe(filter((x: number) => x % 2 === 1)));
timed('scan(sum)', (h) => h.cold('-a-b-c-d-e|', v).pipe(scan((s: number, x: number) => s + x, 0)));
timed('take(2)', (h) => h.cold('-a-b-c-d-e|', v).pipe(take(2)));
const typed = { h: 'c', i: 'ch', j: 'che', k: 'chen', l: 'chenn' };
timed('typing           -h-i-j------k-l------|', (h) => h.cold('-h-i-j------k-l------|', typed));
timed('debounceTime(3)', (h) => h.cold('-h-i-j------k-l------|', typed).pipe(debounceTime(3)));
timed('distinctUntilChanged on  a-a-b-a-a|', (h) => h.cold('a-a-b-a-a|').pipe(distinctUntilChanged()));
timed('error source     -a-#', (h) => h.cold('-a-#', v, new Error('HTTP 503')));
timed('catchError -> of(fallback)', (h) => h.cold('-a-#', v, new Error('HTTP 503')).pipe(catchError(() => of('cached'))));
let attempts = 0;
timed('retry(2) on a source failing at t=2', (h) => defer(() => { attempts++; return h.cold('-a-#', v, new Error('HTTP 503')); }).pipe(retry(2)));
console.log('  subscriptions made by retry(2):', attempts);
attempts = 0;
timed('retry({count:3, delay:5}) succeeds on 3rd', (h) => defer(() => { attempts++; return attempts < 3 ? h.cold('-#', {}, new Error('503')) : h.cold('-a|', v); }).pipe(retry({ count: 3, delay: 5 })));
console.log('  attempts:', attempts);
const tapLog: string[] = [];
timed('tap + finalize', (h) => h.cold('-a-b|', v).pipe(tap((x) => tapLog.push(`tap ${x}`)), finalize(() => tapLog.push('finalize'))));
console.log('  side effects:', tapLog.join(', '));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
source           -a-b-c-d-e|             1:1  3:2  5:3  7:4  9:5  10:|
map(x*10)                                1:10  3:20  5:30  7:40  9:50  10:|
filter(odd)                              1:1  5:3  9:5  10:|
scan(sum)                                1:1  3:3  5:6  7:10  9:15  10:|
take(2)                                  1:1  3:2  3:|
typing           -h-i-j------k-l------|  1:"c"  3:"ch"  5:"che"  12:"chen"  14:"chenn"  21:|
debounceTime(3)                          8:"che"  17:"chenn"  21:|
distinctUntilChanged on  a-a-b-a-a|      0:"a"  4:"b"  6:"a"  9:|
error source     -a-#                    1:1  3:#HTTP 503
catchError -> of(fallback)               1:1  3:"cached"  3:|
retry(2) on a source failing at t=2      1:1  4:1  7:1  9:#HTTP 503
  subscriptions made by retry(2): 3
retry({count:3, delay:5}) succeeds on 3rd 13:1  14:|
  attempts: 3
tap + finalize                           1:1  3:2  4:|
  side effects: tap 1, tap 2, finalize
```

**Reading the timeline, operator by operator:**
- **`map`, `filter`, `scan`**: same timing as the source; `scan` is a running reduce (1, 3, 6, 10, 15), like Reactor's `scan`. `take(2)` completes right after the 2nd value (`3:|`) and unsubscribes from the source.
- **`debounceTime(3)`** (search boxes): emits a value only after **3 quiet frames**. Typing `c, ch, che` at frames 1, 3, 5, then a pause -> `che` at frame 8 (5 + 3). Then `chen, chenn` at 12, 14 -> `chenn` at 17. Two requests instead of five.
- **`distinctUntilChanged`**: drops a value equal to the **previous** one (`a a b a a` -> `a b a`). It's not a global "distinct".
- **`catchError`**: replaces the failed stream with a fallback (`cached`) and completes normally. **Placement matters:** inside a `switchMap` it keeps the outer stream alive (R21).
- **`retry(2)`**: on error, **resubscribes** to the source. That's only useful for **cold** sources (a new HTTP call each time). 3 subscriptions in total (1 + 2 retries); the third error passes through.
- **`retry({ count: 3, delay: 5 })`**: waits 5 frames before each retry; succeeds on attempt 3 at frame 13. For HTTP, add a growing delay (backoff) and retry only safe (idempotent) requests: GET, not POST payment.
- **`tap`**: side effects (logging) without changing values. **`finalize`**: runs on complete, error **or** unsubscribe (like Java `finally`).

### 5.1 Checking `debounceTime` and `distinctUntilChanged` with hand models
```ts
// Random check of debounceTime(d) and distinctUntilChanged() against hand models, in virtual time.
import { TestScheduler } from 'rxjs/testing';
import { debounceTime, distinctUntilChanged, throttleTime, auditTime } from 'rxjs';
type Ev = { t: number; v: string };
// model: a value is emitted at t+d if no newer value arrives within d frames; on complete, the pending value is flushed at completion time
function debounceModel(evs: Ev[], d: number, end: number): Ev[] {
  const out: Ev[] = [];
  for (let i = 0; i < evs.length; i++) {
    const next = evs[i + 1];
    const fire = evs[i].t + d;
    if (next && next.t <= fire) continue;           // replaced before the timer fired (a new value exactly at t+d also cancels it)
    out.push({ t: Math.min(fire, fire > end ? end : fire), v: evs[i].v });
  }
  return out;
}
function distinctModel(evs: Ev[]): Ev[] { return evs.filter((e, i) => i === 0 || e.v !== evs[i - 1].v); }
let seed = 42; const R = (n: number) => (seed = (seed * 16807) % 2147483647) % n;
let bad = 0, cases = 0;
for (let k = 0; k < 2000; k++) {
  const len = 3 + R(25), d = 1 + R(5); let m = ''; const evs: Ev[] = [];
  for (let t = 0; t < len; t++) { if (R(3) === 0) { const v = 'abc'[R(3)]; m += v; evs.push({ t, v }); } else m += '-'; }
  m += '|'; const end = len;
  for (const op of ['debounce', 'distinct'] as const) {
    const ts = new TestScheduler(() => {});
    const real: Ev[] = [];
    ts.run((h) => {
      const src = h.cold(m);
      (op === 'debounce' ? src.pipe(debounceTime(d)) : src.pipe(distinctUntilChanged())).subscribe((v: string) => real.push({ t: ts.now(), v }));
      h.flush();
    });
    const model = op === 'debounce' ? debounceModel(evs, d, end) : distinctModel(evs);
    cases++;
    if (JSON.stringify(real) !== JSON.stringify(model)) { bad++; if (bad < 4) console.log('diff', op, m, d, JSON.stringify(real), JSON.stringify(model)); }
  }
}
console.log(`${cases} random timelines (debounceTime with d=1..5, distinctUntilChanged), mismatches vs hand models = ${bad}`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
4000 random timelines (debounceTime with d=1..5, distinctUntilChanged), mismatches vs hand models = 0
```

**Fix disclosed (to the model, not to RxJS):** the first model assumed that when a new value arrives **exactly** at the moment the pending timer would fire, the timer wins and emits first. RxJS disagreed on 872 of 4,000 cases. The real rule: a new value arriving at frame `t + d` **still cancels** the pending one. The model was changed from `<` to `<=`, and then all 4,000 cases matched. The completion rule was right from the start: on `complete`, a pending debounced value is **emitted immediately**, then the stream completes.

**Cost of the operators:** O(1) per value for `map`/`filter`/`scan`/`distinctUntilChanged`; `debounceTime` also does one timer schedule/cancel per value.

## 6. Creation functions you'll use
| Function | What it makes | Example |
|---|---|---|
| `of(a, b)` | Emits the arguments, then completes | `of(cached)` as a fallback |
| `from(x)` | From an array, Promise or iterable | `from(fetch(url))` |
| `fromEvent(el, 'input')` | DOM events (hot) | search box keystrokes |
| `interval(ms)` / `timer(ms, period)` | Ticks | polling vessel positions |
| `defer(() => obs)` | Creates the Observable at subscribe time | fresh headers per retry |
| `throwError(() => err)` | Errors immediately | tests, mapping errors |
| `EMPTY` / `NEVER` | Completes immediately / never emits | filtering out in `switchMap` |

(Table from memory, not run on the box. `of`, `from` and `defer` were run above.)

## 7. Common mistakes
1. **Forgetting that HTTP Observables are cold:** three `| async` on the same `vessels$` = three requests. Use `shareReplay(1)`, or one `@if (vessels$ | async; as v)`, or `toSignal` (R21).
2. **Never subscribing:** `this.http.post(...)` does **nothing** without `subscribe` (lazy). This is the #1 RxJS bug for Java developers used to `RestTemplate`.
3. **Not unsubscribing from infinite streams** (`interval`, websockets, `valueChanges`): memory leaks and duplicated work. R21 covers `takeUntilDestroyed` and the `async` pipe.
4. **Exposing a Subject publicly:** anybody can `next()` into your state. Expose `asObservable()`.
5. **Using `share()` expecting a cache:** it doesn't cache after completion (real run: 2 calls).
6. **`retry` on a POST:** may create duplicate orders. Retry only idempotent calls, or use an idempotency key (backend Module 7).
7. **`catchError` returning nothing:** it must return an Observable (`of(x)`, `EMPTY`, or `throwError`).
8. **Thinking `distinctUntilChanged` compares deeply:** it uses `===` by default. Pass a comparator for objects.

## 8. Interview questions
1. **Observable vs Promise?** Lazy vs eager; many values vs one; cancellable vs not; re-executes per subscribe vs cached.
2. **What is an Observable internally?** A wrapper around a subscribe function; operators wrap it in new Observables; subscription walks the chain back to the source.
3. **Cold vs hot?** Cold creates a producer per subscriber (HTTP); hot shares an existing producer (DOM events, Subjects).
4. **Subject types?** Subject (future only), BehaviorSubject (current + future, needs an initial value), ReplaySubject(n) (last n + future), AsyncSubject (last value on complete).
5. **`share` vs `shareReplay`?** Both multicast; `shareReplay` replays the last n values to late subscribers, even after completion; `share` restarts after completion.
6. **What does `unsubscribe` do?** Stops delivery and runs the teardown chain (clear timers, abort XHR).
7. **`debounceTime` vs `throttleTime`?** Debounce waits for silence and then emits the last value; throttle emits the first value and then ignores values for a window (from memory, not run on the box).
8. **Where do you put `catchError`?** As close as possible to the failing inner call, so the outer stream survives (R21 shows this with `switchMap`).
9. **How does `retry` work?** It resubscribes to the source on error, so it only helps cold sources. Use `{ count, delay }` for backoff.
10. **What is the Observable contract?** `next*` then optionally `error` or `complete`; nothing after a terminal event.

## 9. Reactor (Java) to RxJS map
| Reactor (dev-essentials Day 14) | RxJS |
|---|---|
| `Flux<T>` / `Mono<T>` | `Observable<T>` (no separate single-value type; HTTP Observables emit once) |
| `Flux.just`, `Flux.fromIterable` | `of`, `from` |
| `map`, `filter`, `scan`, `take` | same names |
| `flatMap` / `concatMap` / `switchMap` | `mergeMap` / `concatMap` / `switchMap` (R21) |
| `onErrorResume` / `onErrorReturn` | `catchError(() => of(x))` |
| `retryWhen(Retry.backoff(...))` | `retry({ count, delay })` |
| `doOnNext` / `doFinally` | `tap` / `finalize` |
| `Sinks.many().multicast()` | `Subject` |
| `cache()` / `share()` | `shareReplay()` / `share()` |
| `Disposable.dispose()` | `subscription.unsubscribe()` |
| `StepVerifier` + virtual time | `TestScheduler` + marbles |
| Backpressure (`request(n)`) | **None built in.** You drop or merge values with `debounceTime`, `throttleTime`, `auditTime`, `sample` |

## 10. Scenario questions
1. **"The vessel list page fires the same GET 3 times."** Multiple subscriptions to a cold Observable. Use `shareReplay(1)`, one `async` with `as`, or `toSignal`.
2. **"A search box hammers the Spring API on every keystroke."** `debounceTime(300)` + `distinctUntilChanged()` + `switchMap` (R21).
3. **"An intermittent 503 from the gateway."** `retry({ count: 3, delay: (err, i) => timer(2 ** i * 200) })` on GETs only; show a message after the last failure.
4. **"After an HTTP error, the stream stops working."** The error terminated the stream. Move `catchError` inside the inner Observable.
5. **"Share the logged-in user across components."** A service with a private `BehaviorSubject<User | null>` exposing `user$`, or a signal.

## 11. Revision summary
- An Observable = a lazy function that pushes `next*` and then `error | complete` to an Observer; `subscribe` starts it, `unsubscribe` tears it down.
- Cold = one producer per subscriber; hot = a shared producer. `share` multicasts; `shareReplay(n)` multicasts and caches.
- Subjects: Subject / BehaviorSubject / ReplaySubject / AsyncSubject. Their late-subscriber behaviour was proven above.
- Operators are functions `Observable -> Observable`; `pipe` chains them.
- `debounceTime` emits after quiet time (a new value at exactly `t + d` still cancels; flushes on complete). `distinctUntilChanged` compares with the previous value only.
- `catchError` replaces, `retry` resubscribes (cold only), `finalize` always runs.

Practice: [day-R20-practice.md](day-R20-practice.md).
