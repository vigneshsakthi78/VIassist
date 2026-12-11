# Fullstack Roadmap Day R19: Angular Dependency Injection (Injector Hierarchy, Providers, Tokens, Resolution Rules)

**Goal:** understand Angular DI as well as you understand Spring IoC: who creates objects, how many instances exist, where they're looked up, how to swap implementations, and the classic errors.

**Plan position:** Month 4, Angular day 4. Compare constantly with Spring (backend/day-09, backend/day-12 and low-level-design/day-113 in your notes).

**How this note was verified:** same setup as R16–R18 (real `ngc` 22.3.2 AOT compile, node v24.22.1, `TestBed` on the server testing platform, same hidden harness). Resolution rules were also checked against a hand-written model on 400 random injector trees (4,000 lookups, 0 mismatches). Anything not run says **from memory, not run on the box**.

---

## 1. DI in one picture
> **In one line:** you **ask** for what you need (`inject(VesselService)`), and Angular's injectors **find or create** it, the same "don't call `new`" idea as Spring.
>
> **Picture:** a hotel. You call reception for towels. Your floor's housekeeping answers first (component providers); if they don't have any, the main desk does (root). You never go to the laundry yourself.

**New terms:**
- **Injector**: an object that holds **providers** and the instances they've created (like Spring's `ApplicationContext`).
- **Provider**: a recipe telling an injector how to create a value for a **token** (like a `@Bean` method).
- **Token**: the key used to look up a dependency: a class, an abstract class, or an `InjectionToken` (like a bean type or name).
- **`inject(Token)`**: the function that asks for a dependency. It only works in an **injection context**: field initializers, constructors, provider factories, `runInInjectionContext`.
- **`@Injectable({ providedIn: 'root' })`**: "make one app-wide instance, lazily, and drop it from the bundle if nobody uses it" (**tree-shakable**).

```ts
import { Component, Injectable, inject } from '@angular/core';
let created = 0;
@Injectable({ providedIn: 'root' })          // one app-wide instance, created on first use, tree-shakable
class VesselService { id = ++created; list() { return ['ESSEX', 'EVER GIVEN']; } }

@Component({ selector: 'list-a', template: `A sees service #{{ svc.id }}` })
class ListA { svc = inject(VesselService); }                         // modern: inject() in a field
@Component({ selector: 'list-b', template: `B sees service #{{ svc.id }}` })
class ListB { constructor(public svc: VesselService) {} }          // classic: constructor parameter
@Component({ selector: 'app-di', imports: [ListA, ListB], template: `<list-a /> | <list-b />` })
class App {}
console.log('instances before any component:', created);
const f = TestBed.createComponent(App); await f.whenStable();
console.log(clean((f.nativeElement as HTMLElement).innerHTML), '| instances:', created);
console.log('TestBed.inject gives the same one:', TestBed.inject(VesselService).id);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
instances before any component: 0
<list-a>A sees service #1</list-a> | <list-b>B sees service #1</list-b> | instances: 1
TestBed.inject gives the same one: 1
```

**Dry run:** 0 instances before anything asks (lazy, like a `@Lazy` singleton bean). `ListA` asks with `inject()` in a field; `ListB` asks with a constructor parameter (Angular reads the parameter type: the compiler writes it into `ɵfac`, R16 §2.1). Both get instance `#1`: one root singleton.

| Spring | Angular |
|---|---|
| `@Service` + component scan | `@Injectable({ providedIn: 'root' })` |
| `@Bean` method in `@Configuration` | `{ provide: X, useFactory: ... }` in `appConfig.providers` |
| Constructor injection | constructor params **or** `inject()` (preferred in modern code) |
| Inject by interface | **Not possible**: TS interfaces are erased (real error in §4). Use an abstract class or an `InjectionToken` |
| `@Qualifier("name")` | A distinct `InjectionToken` per variant |
| `@Primary` | No equivalent: the nearest provider wins (§2) |
| `List<Validator>` injection | `multi: true` providers (§3) |
| `@Scope("prototype")` | Component-level `providers` (one per component instance) or a factory function |
| `Optional<T>` / `@Autowired(required=false)` | `inject(T, { optional: true })` -> `null` |
| `ObjectProvider<T>` / `@Lazy` to break cycles | `inject(Injector)` and `get()` later (§5) |

## 2. The injector hierarchy (ElementInjector and EnvironmentInjector)
> **In one line:** there are two trees. **Element injectors** follow the component tree (from `providers`/`viewProviders` on components and directives), and **environment injectors** are app-level (root, lazy routes, platform). Lookup goes up the element tree first, then up the environment tree.

```text
 lookup for token T from <field-x>:
   ElementInjector(field-x) -> ElementInjector(form-x) -> ... -> ElementInjector(app root component)
        | not found
   EnvironmentInjector(lazy route, if any) -> EnvironmentInjector(root: appConfig.providers + providedIn:'root')
        -> PlatformInjector -> NullInjector => throws NG0201 (or returns null if optional)
```

**New terms:**
- **ElementInjector**: created for an element whose component/directive declares `providers`/`viewProviders`. Its instances live and die with that element.
- **EnvironmentInjector**: the root injector (from `bootstrapApplication` providers), plus one per lazy-loaded route that declares `providers` (R22).
- **Resolution modifiers** (options to `inject`): `optional` (null instead of an error), `self` (only this element), `skipSelf` (start at the parent), `host` (stop at the host component's boundary).
- **`viewProviders`**: providers visible to the component's **own template** only, **not** to content projected into it.

```ts
import { Component, Injectable, inject } from '@angular/core';
let n = 0;
@Injectable() class FormState { id = ++n; }               // NOT providedIn: must be provided somewhere
@Injectable({ providedIn: 'root' }) class Logger { id = 'root-logger'; }

@Component({ selector: 'field-x', template: `[field: nearest #{{ st?.id ?? 'none' }}, self-only {{ own?.id ?? 'none' }}, skipSelf #{{ parent?.id ?? 'none' }}]` })
class Field {
  st = inject(FormState, { optional: true });                         // nearest provider upwards
  own = inject(FormState, { self: true, optional: true });            // only my own element injector
  parent = inject(FormState, { skipSelf: true, optional: true });     // start looking at my parent
}
@Component({ selector: 'own-field', providers: [FormState], template: `[own-field: self #{{ own.id }}, skipSelf #{{ parent?.id ?? 'none' }}]` })
class OwnField { own = inject(FormState, { self: true }); parent = inject(FormState, { skipSelf: true, optional: true }); }
@Component({ selector: 'form-x', imports: [Field], providers: [FormState], template: `form #{{ st.id }} <field-x /> <ng-content />` })
class FormX { st = inject(FormState); }

@Component({ selector: 'log-x', template: `{{ log.id }}` })
class LogX { log = inject(Logger); }
@Component({ selector: 'vp-host', imports: [LogX], viewProviders: [{ provide: Logger, useValue: { id: 'view-logger' } }],
  template: `own view: <log-x /> | projected: <ng-content />` })
class VpHost {}
@Component({ selector: 'p-host', imports: [LogX], providers: [{ provide: Logger, useValue: { id: 'provider-logger' } }],
  template: `own view: <log-x /> | projected: <ng-content />` })
class PHost {}

@Component({ selector: 'app-h', imports: [FormX, Field, OwnField, VpHost, PHost, LogX],
  template: `<p>1st: <form-x><own-field /></form-x></p><p>2nd: <form-x /></p><p>outside: <field-x /></p>
             <p>viewProviders: <vp-host><log-x /></vp-host></p><p>providers: <p-host><log-x /></p-host></p>` })
class App {}
const f = TestBed.createComponent(App); await f.whenStable();
Array.from((f.nativeElement as HTMLElement).querySelectorAll('p')).forEach(p => console.log(p.textContent!.replace(/\s+/g, ' ').trim()));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1st: form #1 [field: nearest #1, self-only none, skipSelf #1][own-field: self #2, skipSelf #1]
2nd: form #3 [field: nearest #3, self-only none, skipSelf #3]
outside: [field: nearest #none, self-only none, skipSelf #none]
viewProviders: own view: view-logger | projected: root-logger
providers: own view: provider-logger | projected: provider-logger
```

**Dry run:**
1. The first `<form-x>` provides `FormState`, so it gets instance `#1`. Its `field-x` has no own provider: nearest = `#1`, `self` = none, `skipSelf` = `#1`.
2. `<own-field>` (projected into the first form) provides its own: `self` = `#2`. `skipSelf` looks from its parent element in the **declaring** template (the App's template, where it sits inside `<form-x>`), so it finds `#1`.
3. The second `<form-x>` gets a fresh `#3`: component-level providers mean **one instance per component instance** (like Spring prototype scope per component).
4. The `field-x` outside any form finds nothing; with `optional: true` it gets `null` -> `none`. Without `optional` it would throw NG0201 (§5).
5. **`viewProviders` vs `providers`:** with `viewProviders`, the host's own view sees `view-logger`, but the projected `<log-x>` sees `root-logger`. With `providers`, both see `provider-logger`. Use `viewProviders` when a component's internal helpers must not leak to whatever the user projects.

**Checked against a model on random trees:** the rule "start at the node (or its parent for `skipSelf`), walk up, the first provider wins; `self` looks only at the node; not found -> null if optional, else error" was compared with Angular's `Injector.create` trees:

```ts
// Random check: Angular's injector resolution (Injector.create trees) vs a hand model.
// Model rule: start at the node (or its parent if skipSelf); walk up; first node that provides the token wins;
// with self, look ONLY at the node; nothing found -> optional ? null : error.
import { Injector, InjectionToken } from '@angular/core';
const T = new InjectionToken<string>('T');
let seed = 99; const R = (n: number) => (seed = (seed * 16807) % 2147483647) % n;
let cases = 0, mismatches = 0;
for (let tree = 0; tree < 400; tree++) {
  const size = 2 + R(9); const parent: number[] = [-1]; const provides: boolean[] = [R(2) === 0];
  const injs: Injector[] = [Injector.create({ providers: provides[0] ? [{ provide: T, useValue: 'n0' }] : [] })];
  for (let i = 1; i < size; i++) {
    const p = R(i); parent.push(p); provides.push(R(3) === 0);
    injs.push(Injector.create({ providers: provides[i] ? [{ provide: T, useValue: 'n' + i }] : [], parent: injs[p] }));
  }
  for (let q = 0; q < 10; q++) {
    const node = R(size), mode = R(3), optional = R(2) === 0; // mode 0 normal, 1 self, 2 skipSelf
    let model: string;
    if (mode === 1) model = provides[node] ? 'n' + node : (optional ? 'null' : 'ERR');
    else { let cur = mode === 2 ? parent[node] : node; model = optional ? 'null' : 'ERR';
      while (cur !== -1) { if (provides[cur]) { model = 'n' + cur; break; } cur = parent[cur]; } }
    let real: string;
    try { const v = injs[node].get(T, undefined, { optional, self: mode === 1, skipSelf: mode === 2 }); real = v === null ? 'null' : String(v); }
    catch { real = 'ERR'; }
    cases++; if (real !== model) { mismatches++; if (mismatches < 4) console.log('diff', { node, mode, optional, real, model }); }
  }
}
console.log(`400 random injector trees, ${cases} lookups (normal/self/skipSelf x optional), mismatches vs model = ${mismatches}`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
400 random injector trees, 4000 lookups (normal/self/skipSelf x optional), mismatches vs model = 0
```

## 3. Provider recipes: `useClass`, `useValue`, `useFactory`, `useExisting`, `multi`
> **In one line:** a provider maps a token to *how* to get the value: a class to instantiate, a ready value, a factory function, an alias to another token, or one entry in a list.

**New terms:**
- **`InjectionToken<T>('desc')`**: a typed, unique token for non-class values (strings, config objects, functions) and for "interfaces". It can have its own `factory` + `providedIn`.
- **Abstract class token**: an abstract class survives compilation (it's real JavaScript), so it can be the "interface" that implementations are bound to.

```ts
import { InjectionToken, Injectable, inject, Injector } from '@angular/core';
// Tokens: a class, an abstract class (TS interfaces are erased, so they can't be tokens), or an InjectionToken
export const API_URL = new InjectionToken<string>('API_URL');
export const FEATURE_FLAGS = new InjectionToken<Record<string, boolean>>('FLAGS', { providedIn: 'root', factory: () => ({ newGrid: false }) });
abstract class DocStorage { abstract save(name: string): string; }
@Injectable() class S3Storage extends DocStorage { save(n: string) { return `s3://bucket/${n}`; } }
@Injectable() class LocalStorageX extends DocStorage { save(n: string) { return `local:${n}`; } }
let created = 0;
@Injectable() class Clock { id = ++created; now() { return '2026-12-09T11:00+05:30'; } }
// multi provider: a plugin list (like HTTP interceptors or Spring's List<Validator> injection)
interface DocValidator { name: string; check(doc: string): boolean }
const DOC_VALIDATORS = new InjectionToken<DocValidator[]>('DOC_VALIDATORS');

const inj = Injector.create({ providers: [
  { provide: API_URL, useValue: 'https://api.solverminds.example/dms' },        // useValue
  { provide: DocStorage, useClass: S3Storage },                                    // useClass: bind abstract -> impl
  Clock,                                                                           // shorthand for { provide: Clock, useClass: Clock }
  { provide: 'LegacyClock', useExisting: Clock },                                  // useExisting: alias, SAME instance
  { provide: 'CopyClock', useClass: Clock },                                       // useClass again: a NEW instance
  { provide: 'uploadUrl', useFactory: (base: string, s: DocStorage) => `${base}/upload?target=${s.save('x')}`, deps: [API_URL, DocStorage] },
  { provide: DOC_VALIDATORS, multi: true, useValue: { name: 'notEmpty', check: (d: string) => d.length > 0 } },
  { provide: DOC_VALIDATORS, multi: true, useValue: { name: 'pdfOnly', check: (d: string) => d.endsWith('.pdf') } },
] });
console.log('useValue   API_URL     :', inj.get(API_URL));
console.log('useClass   DocStorage  :', inj.get(DocStorage).save('bl-001.pdf'), '| is S3Storage?', inj.get(DocStorage) instanceof S3Storage);
console.log('useExisting same object:', inj.get('LegacyClock' as any) === inj.get(Clock), '| useClass copy same?', inj.get('CopyClock' as any) === inj.get(Clock), '| Clock instances:', created);
console.log('useFactory uploadUrl   :', inj.get('uploadUrl' as any));
console.log('multi validators       :', inj.get(DOC_VALIDATORS).map(v => `${v.name}=${v.check('bl-001.pdf')}`).join(', '));
console.log('token with own factory :', JSON.stringify(Injector.create({ providers: [], parent: inj }).get(FEATURE_FLAGS, null) ?? 'not found in a plain Injector.create tree (providedIn root needs the app root injector)'));
console.log('singleton per injector :', inj.get(DocStorage) === inj.get(DocStorage));
const child = Injector.create({ providers: [{ provide: DocStorage, useClass: LocalStorageX }], parent: inj });
console.log('child overrides        :', child.get(DocStorage).save('a.pdf'), '| child still sees parent API_URL:', child.get(API_URL));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
useValue   API_URL     : https://api.solverminds.example/dms
useClass   DocStorage  : s3://bucket/bl-001.pdf | is S3Storage? true
useExisting same object: true | useClass copy same? false | Clock instances: 2
useFactory uploadUrl   : https://api.solverminds.example/dms/upload?target=s3://bucket/x
multi validators       : notEmpty=true, pdfOnly=true
token with own factory : "not found in a plain Injector.create tree (providedIn root needs the app root injector)"
singleton per injector : true
child overrides        : local:a.pdf | child still sees parent API_URL: https://api.solverminds.example/dms
```

**Reading the output:**
- `useClass` bound the abstract `DocStorage` to `S3Storage`, like `@Bean DocStorage storage() { return new S3Storage(); }`.
- `useExisting` is an **alias**: `LegacyClock` returns the **same** object as `Clock` (`true`). `useClass: Clock` under another token made a **second** instance (`false`; 2 instances total). Interviewers love this difference.
- `useFactory` with `deps` builds a value from other dependencies (in modern code, a factory can just call `inject()` inside instead of `deps`).
- `multi: true` collects every provider for the token into an **array**: exactly how `HTTP_INTERCEPTORS` (class-based interceptors, R24) and `APP_INITIALIZER`-style hooks work.
- An `InjectionToken` with `providedIn: 'root'` + `factory` is a default that the app's root injector creates. A bare `Injector.create` tree isn't an app root, so it wasn't found there (real output). Inside a real app or `TestBed`, `inject(FEATURE_FLAGS)` gives `{ newGrid: false }` (from memory, not run on the box).
- One instance **per injector** (`true`). A child injector can **override** a token and still see the parent's other tokens: the same idea as a Spring child context.

**Ways to register providers (where to put them):**

| Where | Scope / lifetime | Typical use |
|---|---|---|
| `@Injectable({ providedIn: 'root' })` | App singleton, lazy, tree-shakable | Most services |
| `bootstrapApplication(App, { providers })` / `appConfig` | App singleton | `provideRouter`, `provideHttpClient`, config tokens |
| Route `providers: [...]` | One per lazy route's environment injector | Feature-scoped services (R22) |
| Component `providers` | One per component instance (and its children) | Form state, a wizard's state, a table's local store |
| Component `viewProviders` | Same, but hidden from projected content | Internal helpers |
| `Injector.create` / `createEnvironmentInjector` | Manual | Libraries, dynamic plugins, tests |

## 4. "Inject by interface": the Java habit that fails
**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r19/e_interface_token.err.ts:3:56 - error TS2693: 'DocStorage' only refers to a type, but is being used as a value here.

3 @Injectable() export class Uploader { storage = inject(DocStorage); }   // a Java habit: inject by interface
                                                         ~~~~~~~~~~
```

TypeScript interfaces **don't exist at runtime** (Frontend Day 6 §1), so there's nothing for the injector to use as a key. Solutions:
1. **Abstract class as the token** (§3, `DocStorage`): it's both the type and the runtime key.
2. **`InjectionToken<DocStorage>`** with an interface type: `inject(DOC_STORAGE)` is fully typed.

## 5. The classic DI errors (real messages)
```ts
import { Component, Injectable, inject, Injector, forwardRef } from '@angular/core';
@Injectable() class NotProvided {}
@Component({ selector: 'needs-x', template: `x` })
class NeedsX { x = inject(NotProvided); }
try { TestBed.createComponent(NeedsX); } catch (e: any) { console.log('1)', e.message.split('\n')[0]); }

@Injectable({ providedIn: 'root' }) class A { b = inject(forwardRef(() => B)); }
@Injectable({ providedIn: 'root' }) class B { a = inject(A); }
try { TestBed.inject(A); } catch (e: any) { console.log('2)', e.message.split('\n')[0]); }

class Plain { svc = inject(Injector); }
try { new Plain(); } catch (e: any) { console.log('3)', e.message.split('\n')[0]); }

// fix for 2): break the cycle -- inject lazily through the Injector, or extract a third service
@Injectable({ providedIn: 'root' }) class A2 { private inj = inject(Injector); get b() { return this.inj.get(B2); } hello() { return 'A2'; } }
@Injectable({ providedIn: 'root' }) class B2 { a = inject(A2); hello() { return 'B2 -> ' + this.a.hello(); } }
console.log('2 fixed)', TestBed.inject(A2).b.hello());
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1) NG0201: No provider found for `NotProvided`. Source: DynamicTestModule. Find more at https://v22.angular.dev/errors/NG0201
2) NG0200: Circular dependency detected for `A`. Source: DynamicTestModule. Path: A -> B -> A. Find more at https://v22.angular.dev/errors/NG0200
3) NG0203: The `Injector` token injection failed. `inject()` function must be called from an injection context such as a constructor, a factory function, a field initializer, or a function used with `runInInjectionContext`. Find more at https://v22.angular.dev/errors/NG0203
2 fixed) B2 -> A2
```

| Error | Cause | Fix |
|---|---|---|
| **NG0201 No provider found** | A token without `providedIn` that nobody provided, or a lookup with `self` that failed | Add `providedIn: 'root'`, or provide it in `appConfig`/route/component |
| **NG0200 Circular dependency** (`A -> B -> A`) | Two services inject each other at creation | Extract the shared part into a third service; or inject `Injector` and `get()` lazily (the fix above); or redesign with events |
| **NG0203 inject() outside an injection context** | `inject()` called in a normal method, a `setTimeout`, or `new Plain()` | Call it in a field initializer/constructor, or wrap in `runInInjectionContext(injector, fn)` |

**Spring comparison for cycles:** Spring Boot 2.6+ also refuses circular references by default and you'd use `@Lazy`/`ObjectProvider`. It's the same idea, and the same advice: redesign.

`forwardRef(() => B)` (used in the code) only solves "class B isn't defined yet at this line" (declaration order). It does **not** solve a real circular dependency, as error 2 proves.

## 6. Internals: what `inject()` really does (simple equivalent)
```ts
// from memory, not run on the box: the shape of Angular's lookup (the random model in §2 checks the rules)
function resolve(token, node, flags) {
  let cur = flags.skipSelf ? node.parent : node;
  while (cur) {                                   // 1) element injectors (bloom filter makes misses cheap)
    if (cur.has(token)) return cur.getOrCreate(token);    // singleton per injector: cache the instance
    if (flags.self || (flags.host && cur.isHostBoundary)) break;
    cur = cur.parent;
  }
  if (!flags.self) {
    const v = environmentInjector.get(token, NOT_FOUND); // 2) environment chain: route -> root -> platform
    if (v !== NOT_FOUND) return v;
  }
  if (flags.optional) return null;
  throw new Error('NG0201: No provider found for ' + token);
}
```
**Cost:** element lookups use a **bloom filter** (a compact bit set per element that answers "definitely not here" quickly), so a lookup is about O(depth) in the worst case and usually much cheaper. Creation happens once per injector, then the instance is cached (a map lookup).

**When is a provider created?** Lazily, on first `inject` (seen: 0 instances before the first component). From memory, not run on the box: `providers` on a component are instantiated when that component (or a child) first asks, not when the component is created.

## 7. `inject()` vs constructor injection
| | `inject()` | constructor parameters |
|---|---|---|
| Works in functions (guards, interceptors, resolvers, factories) | Yes (R22, R24 use it everywhere) | No |
| Inheritance | Subclasses don't need to repeat `super(...)` args | Must pass all dependencies to `super()` |
| Options | `{ optional, self, skipSelf, host }` | `@Optional() @Self() @SkipSelf() @Host()` decorators |
| Style today | Preferred (the CLI's style) | Still common in existing code |

## 8. Common mistakes
1. Providing a root service **again** in a component's `providers` "to be safe": you get a **second** instance, and state is no longer shared (the `#1` vs `#3` effect above).
2. Using an interface as a token (TS2693, §4).
3. Calling `inject()` inside methods or callbacks (NG0203).
4. Solving a real cycle with `forwardRef` (it doesn't; NG0200 still happens).
5. Mixing up `useExisting` (alias, same instance) and `useClass` (new instance).
6. Forgetting `multi: true`: the last provider **replaces** the earlier ones instead of adding to the list.
7. Keeping per-user or per-screen state in a root singleton and forgetting to reset it on logout.
8. Assuming `viewProviders` are visible to projected content (they aren't).

## 9. Interview questions
1. **How does Angular hierarchical DI work?** Element injectors along the component tree, then environment injectors (route -> root -> platform -> null). The first provider found wins; modifiers change the start/stop rules.
2. **`providedIn: 'root'` vs listing in `providers`?** Both give a root singleton; `providedIn` is lazy and tree-shakable.
3. **Component-level providers?** One instance per component instance, shared with its children; destroyed with the component.
4. **`useClass` vs `useExisting`?** A new instance vs an alias to the existing one (real: `false` vs `true`).
5. **What is `InjectionToken` for?** Non-class values and interface-typed dependencies, with optional `providedIn` + `factory` defaults.
6. **Multi providers?** Collect several providers under one token into an array (interceptors, validators, plugins).
7. **`self`, `skipSelf`, `optional`, `host`?** Only this element; start at the parent; null instead of an error; stop at the host component.
8. **`providers` vs `viewProviders`?** `viewProviders` are hidden from projected content.
9. **ElementInjector vs EnvironmentInjector?** Component/directive-level vs app/route-level.
10. **Circular dependency: how do you detect and fix it?** NG0200 shows the path; extract a service or inject lazily.
11. **Why `inject()` over constructor injection?** It works in functional APIs, makes inheritance easier, and supports options without decorators.
12. **Compare with Spring IoC.** Same inversion-of-control idea. Spring has one main context with scopes; Angular has a **tree** of injectors whose shape follows the UI, so scope = position in the tree.

## 10. Scenario questions
1. **"Two tabs of the same editor must not share unsaved state."** Provide the editor state service in the editor component's `providers`: one per tab.
2. **"Swap S3 storage for local storage in tests and in an on-prem build."** Abstract class (or `InjectionToken`) + `useClass` in `appConfig` per environment, or `TestBed.overrideProvider` in tests.
3. **"Add audit logging to every HTTP call without touching services."** A multi-provider interceptor (R24).
4. **"A feature module's service must only exist while the feature's routes are active."** Route-level `providers` on the lazy route (its environment injector, R22).
5. **"`AuthService` needs `ApiService`, and `ApiService` needs `AuthService` for tokens."** A cycle. Move token storage into a `TokenStore` both depend on, or let an interceptor attach tokens (R24).

## 11. Revision summary
- Ask with `inject()`; injectors find or create, lazily; one instance per injector.
- Element tree first (component `providers`/`viewProviders`), then environment (route -> root -> platform); first match wins; `optional`/`self`/`skipSelf`/`host`.
- Recipes: `useClass` (new instance), `useValue`, `useFactory` (+ `deps` or `inject` inside), `useExisting` (alias, same instance), `multi` (array).
- Tokens: classes, abstract classes, `InjectionToken`. **Never interfaces** (erased).
- Errors: NG0201 no provider, NG0200 cycle (`forwardRef` doesn't fix it), NG0203 injection context.

Practice: [day-R19-practice.md](day-R19-practice.md).
