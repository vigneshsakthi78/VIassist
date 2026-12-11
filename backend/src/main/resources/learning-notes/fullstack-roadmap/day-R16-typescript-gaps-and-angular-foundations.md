# Fullstack Roadmap Day R16: TypeScript Gaps (Intersection Types, Decorators) and Angular Foundations

**Goal:** close the two TypeScript gaps the audit found (intersection types and decorators), then build the base of Angular: what it is, what the CLI creates, standalone components vs NgModules, templates, and the four kinds of data binding. Every idea is tied back to Java and Spring Boot, which you already know.

**Where this sits in your 6-month plan:** Month 4 (Angular + TypeScript + RxJS), day 1 of the Angular block. Prerequisites you already have: `frontend-for-backend-devs/day-06-typescript.md` (types, generics, narrowing, utility types) and `day-05-async-javascript.md` (event loop, Promises).

**How this note was verified (honest list):**
- Every code block marked "Real output" was compiled on the box with the real Angular AOT compiler `ngc` (`@angular/compiler-cli` 22.3.2, TypeScript 6.0.3, `strict: true`, `strictTemplates: true`) and run with node v24.22.1. Components were rendered either with `@angular/platform-server` 22.3.2 (server rendering in Node) or with `TestBed` on the server testing platform (a DOM emulation in Node). The output is pasted exactly as printed.
- Blocks marked "Real compiler output" are deliberate mistakes; the error text is exactly what `ngc` printed.
- The project layout in section 6 comes from a real `ng new` run with Angular CLI 22.3 on the box (`--skip-install`, so `ng serve` itself was not run).
- Anything else is marked **from memory, not run on the box**.
- Small test-harness lines (setting up `TestBed` for Node) are hidden from the code blocks to keep them readable; they don't change what the code does. The hidden lines are always exactly these (needed only because the tests run in Node instead of a browser):

```ts
import '@angular/compiler';   // lets Angular's own partially-compiled library code finish compiling
import { TestBed } from '@angular/core/testing';
import { platformServerTesting, ServerTestingModule } from '@angular/platform-server/testing';
TestBed.initTestEnvironment(ServerTestingModule, platformServerTesting());
```

---

## Part A: the two TypeScript gaps

## 1. Intersection types (`A & B`)
> **In one line:** `A & B` is a type that has **all** the properties of `A` **and** all the properties of `B` at the same time.
>
> **Picture:** a person who is both a "Driver" and a "Cook". To fill that job you must show a driving licence **and** a food-safety certificate. A union (`Driver | Cook`) is the opposite: either certificate is enough.

**New terms:**
- **Type alias** (`type X = ...`): a name for a type, like a Java `typealias` would be if Java had one.
- **Intersection type** (`&`): combine shapes; the value must satisfy every part.
- **Union type** (`|`): the value is one of the shapes (covered in Frontend Day 6 §4).
- **`never`**: the type with no values at all ("this cannot happen").

**Java comparison:** Java has intersection types only in generics bounds: `<T extends Serializable & Comparable<T>>` means "T must be both". TypeScript lets you use `&` anywhere.

```ts
// 1) Intersection = "has ALL of these shapes at once"
type HasId = { id: number };
type Audited = { createdBy: string; createdAt: string };
type DmsDocument = HasId & Audited & { title: string };

const d: DmsDocument = { id: 7, title: 'Bill of Lading', createdBy: 'vicky', createdAt: '2026-12-09' };
console.log('1)', d);

// 2) A generic merge: the return type is A & B (this is what Object.assign / spread give you)
function merge<A extends object, B extends object>(a: A, b: B): A & B {
  return { ...a, ...b };
}
const m = merge({ id: 1 }, { createdBy: 'asha', createdAt: '2026-12-01' });
console.log('2)', m.id, m.createdBy);   // both properties are known to the compiler

// 3) Same key, different types -> that key becomes never (impossible)
type A = { code: string };
type B = { code: number };
type AB = A & B;                          // code: string & number = never
type CodeOfAB = AB['code'];
const proof: CodeOfAB[] = [];             // only an empty array fits never[]
console.log('3) values that fit never:', proof.length);

// 4) Union vs intersection on the SAME two types
type Ship = { imo: string; name: string };
type Port = { unlocode: string; name: string };
function describeUnion(x: Ship | Port) { return x.name; }               // only shared keys are safe
function describeBoth(x: Ship & Port) { return `${x.name} ${x.imo} ${x.unlocode}`; } // every key is safe
console.log('4)', describeUnion({ unlocode: 'INMAA', name: 'Chennai' }), '|',
  describeBoth({ imo: '9321483', unlocode: 'INMAA', name: 'Both' }));

// 5) Intersection distributes over a union:  (A | B) & C  ==  (A & C) | (B & C)
type Loaded = { state: 'loaded'; data: string[] };
type Failed = { state: 'failed'; error: string };
type WithTime = { at: number };
type Res = (Loaded | Failed) & WithTime;
function show(r: Res) { return r.state === 'loaded' ? `ok ${r.data.length} @${r.at}` : `err ${r.error} @${r.at}`; }
console.log('5)', show({ state: 'loaded', data: ['a', 'b'], at: 1 }), '|', show({ state: 'failed', error: '500', at: 2 }));

// 6) Real Angular-style use: a component's inputs + a mixin of "loading" fields
type LoadingState = { loading: boolean; error: string | null };
type VesselVm = { vessels: Ship[] } & LoadingState;
const vm: VesselVm = { vessels: [], loading: true, error: null };
console.log('6)', JSON.stringify(vm));

// 7) interface extends vs & : both combine shapes
interface AuditedI { createdBy: string }
interface DocI extends AuditedI { id: number }
const di: DocI = { id: 1, createdBy: 'x' };
console.log('7)', di);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1) {
  id: 7,
  title: 'Bill of Lading',
  createdBy: 'vicky',
  createdAt: '2026-12-09'
}
2) 1 asha
3) values that fit never: 0
4) Chennai | Both 9321483 INMAA
5) ok 2 @1 | err 500 @2
6) {"vessels":[],"loading":true,"error":null}
7) { id: 1, createdBy: 'x' }
```

**Dry run of line 3 (`A & B` with a clash):**
1. `A` says `code` is a `string`. `B` says `code` is a `number`.
2. The intersection needs `code` to be a string **and** a number at once.
3. No value is both, so `code` becomes `never`.
4. The object type still exists, but you can never create a valid value of it (see error 2 below).

**Dry run of line 5 (distribution):** `(Loaded | Failed) & WithTime` becomes `(Loaded & WithTime) | (Failed & WithTime)`. So after `r.state === 'loaded'` narrows the union, `r.data` and `r.at` are both available. This pattern is how you add common fields (a timestamp, a request id) to every case of a state union.

What the compiler says when you get it wrong:

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r16/a_intersection.err.ts:4:7 - error TS2322: Type '{ id: number; }' is not assignable to type 'Doc'.
  Property 'createdBy' is missing in type '{ id: number; }' but required in type 'Audited'.

4 const missing: Doc = { id: 1 };                          // error 1: createdBy is missing
        ~~~~~~~

  t/r16/a_intersection.err.ts:2:18
    2 type Audited = { createdBy: string };
                       ~~~~~~~~~
    'createdBy' is declared here.
t/r16/a_intersection.err.ts:8:29 - error TS2322: Type 'string' is not assignable to type 'never'.

8 const impossible: A & B = { code: 'X' };                 // error 2: code is never
                              ~~~~

  t/r16/a_intersection.err.ts:6:12
    6 type A = { code: string };
                 ~~~~
    The expected type comes from property 'code' which is declared here on type 'A & B'
t/r16/a_intersection.err.ts:11:11 - error TS2430: Interface 'Bad' incorrectly extends interface 'Base'.
  Types of property 'code' are incompatible.
    Type 'number' is not assignable to type 'string'.

11 interface Bad extends Base { code: number }              // error 3: extends reports the clash right here
             ~~~
```

**`interface extends` vs `&` (when to pick which):**

| | `interface B extends A` | `type B = A & {...}` |
|---|---|---|
| Clash on a property | Error at the declaration (error 3 above) | Silently becomes `never`; error only when you build a value |
| Works with unions / primitives | No (interfaces describe object shapes) | Yes (`(X | Y) & Z`) |
| Declaration merging (two `interface User` blocks merge) | Yes | No |
| Typical use in Angular | Component/DTO shapes | Mixing view-model pieces (`{ data } & LoadingState`) |

**How `&` costs at runtime:** nothing. Types are erased. `merge()` above costs one object spread: O(number of keys).

## 2. Decorators: what `@Component` really is
> **In one line:** a decorator is a plain function that TypeScript calls **once, when the class is defined**, and it receives the class (or a member) so it can record or change something.
>
> **Picture:** a sticker on a parcel at the warehouse. The sticker is stuck on once, when the parcel is packed, not every time someone opens it. Later, the sorting machine (the framework) reads the stickers to decide where parcels go.

**New terms:**
- **Decorator**: a function applied with `@name` above a class, method, property or parameter.
- **Decorator factory**: a function that *returns* a decorator, so you can pass settings: `@MiniComponent({...})`. `@Component({...})` is a factory.
- **Metadata**: extra data about a class (its selector, template, dependencies) that a framework reads later.
- **`experimentalDecorators`**: the older TypeScript decorator flavour. Angular projects still turn it on (the real `ng new` tsconfig in section 6 has `"experimentalDecorators": true`). TypeScript 5+ also supports the newer standard (TC39) decorators when this flag is off; they have a different function signature. **From memory, not run on the box:** the standard flavour has no parameter decorators.

**Java comparison:** this is the closest TypeScript gets to Java annotations plus Spring's processing of them. But there is a big difference:
- A Java annotation is **passive data**. Something else (reflection, Spring's `BeanPostProcessor`, an annotation processor) must read it.
- A TypeScript decorator is **active code** that runs immediately.

Below, a home-made `@MiniComponent`, `@MiniInput`, `@Timed` (like Spring AOP `@Around`) and `@Inject`:

```ts
// Legacy ("experimentalDecorators": true) decorators: the flavour Angular projects compile with.
// A decorator is just a FUNCTION that TypeScript calls for you when the class is DEFINED (not when objects are created).
const registry: Record<string, { selector: string; template: string; cls: any }> = {};
const log: string[] = [];

// decorator FACTORY: MiniComponent(config) returns the real decorator
function MiniComponent(config: { selector: string; template: string }) {
  log.push(`factory MiniComponent(${config.selector}) evaluated`);
  return function (cls: any) {                       // class decorator: receives the constructor
    log.push(`class decorator applied to ${cls.name}`);
    registry[config.selector] = { ...config, cls };  // like Angular JIT storing metadata on the class
  };
}
function MiniInput() {                               // property decorator: (prototype, propertyName)
  return function (proto: any, key: string) {
    log.push(`property decorator on ${key}`);
    (proto.constructor.__inputs ??= []).push(key);
  };
}
function Timed(proto: any, key: string, desc: PropertyDescriptor) {  // method decorator = Spring @Around
  log.push(`method decorator on ${key}`);
  const original = desc.value;
  desc.value = function (...args: any[]) {
    const t = performance.now();
    try { return original.apply(this, args); }
    finally { log.push(`${key} took ${(performance.now() - t) >= 0 ? 'some' : '?'} ms`); }
  };
}
function Inject(token: string) {                     // parameter decorator: (target, key, index)
  return function (target: any, _key: string | undefined, index: number) {
    log.push(`parameter decorator: ctor arg #${index} wants '${token}'`);
    (target.__deps ??= [])[index] = token;
  };
}

log.push('--- before class definition');
@MiniComponent({ selector: 'vessel-card', template: '<b>{{name}}</b> ({{imo}})' })
class VesselCard {
  @MiniInput() name = '';
  @MiniInput() imo = '';
  constructor(@Inject('API_URL') public api: string) {}
  @Timed render() { return registry['vessel-card'].template.replace(/{{(\w+)}}/g, (_, k) => (this as any)[k]); }
}
log.push('--- after class definition (no object created yet)');

const c = new VesselCard('https://api.example');      // a mini "framework" would read __deps to build this
c.name = 'MAERSK ESSEX'; c.imo = '9321483';
console.log(c.render());
console.log('inputs:', (VesselCard as any).__inputs, 'deps:', (VesselCard as any).__deps);
console.log(log.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
<b>MAERSK ESSEX</b> (9321483)
inputs: [ 'name', 'imo' ] deps: [ 'API_URL' ]
--- before class definition
property decorator on name
property decorator on imo
method decorator on render
factory MiniComponent(vessel-card) evaluated
parameter decorator: ctor arg #0 wants 'API_URL'
class decorator applied to VesselCard
--- after class definition (no object created yet)
render took some ms
```

**Dry run of the order (this is an interview favourite):**
1. `--- before class definition` is logged first: normal top-to-bottom code.
2. When the `class VesselCard` statement runs, TypeScript applies **member decorators first** in source order: `name`, `imo`, then the method `render`.
3. Then it evaluates the class decorator **factory** call `MiniComponent(...)` (yes, after the members, as the real output shows), then constructor **parameter** decorators, and finally the class decorator itself.
4. `--- after class definition` comes next. No object exists yet, but the registry is already filled. That is exactly how Angular's old JIT mode found your components.
5. `new VesselCard(...)` and `render()` run normally; the `@Timed` wrapper logs `render took some ms`.

**Built-in internals (simple equivalent):** for `@Timed render(){}` TypeScript emits roughly:

```ts
// from memory, not run on the box: the shape of the emitted helper
let desc = Object.getOwnPropertyDescriptor(VesselCard.prototype, 'render');
desc = Timed(VesselCard.prototype, 'render', desc) ?? desc;
Object.defineProperty(VesselCard.prototype, 'render', desc);
```

Cost: decorators run **once per class at load time**, O(number of decorators). Zero cost per object, unless your decorator wraps a method (then every call pays for the wrapper, like a Spring proxy).

### 2.1 What Angular's compiler does with `@Component`
In Angular, `@Component` is mostly a **marker for the compiler**. The AOT compiler (`ngc`, the one the CLI uses) reads it at build time and generates code. This is the real emitted JavaScript for a 1-line component:

```ts
import { Component, signal } from '@angular/core';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

@Component({ selector: 'app-hello', template: `<p>Hello {{ name() }}</p>` })
export class Hello { name = signal('Vicky'); }

// What did ngc (the AOT compiler) turn @Component into?
console.log('static members on the class:', Object.getOwnPropertyNames(Hello).filter(k => !['length', 'name', 'prototype'].includes(k)));
const js = readFileSync(fileURLToPath(import.meta.url), 'utf8');
const start = js.indexOf('export class Hello');
console.log(js.slice(start, js.indexOf('(() => {', start) > 0 ? js.indexOf('(() => {', start) : start + 1400).trim());
console.log('contains the word "@Component" in the emitted JS?', js.includes('@Component'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
static members on the class: [ 'ɵfac', 'ɵcmp', 'decorators' ]
export class Hello {
    name = signal('Vicky', /* @ts-ignore */
    ...(ngDevMode ? [{ debugName: "name" }] : /* istanbul ignore next */ []));
    static ɵfac = function Hello_Factory(__ngFactoryType__) { return new (__ngFactoryType__ || Hello)(); };
    static ɵcmp = /*@__PURE__*/ i0.ɵɵdefineComponent({ type: Hello, selectors: [["app-hello"]], decls: 2, vars: 1, template: function Hello_Template(rf, ctx) { if (rf & 1) {
            i0.ɵɵdomElementStart(0, "p");
            i0.ɵɵtext(1);
            i0.ɵɵdomElementEnd();
        } if (rf & 2) {
            i0.ɵɵadvance();
            i0.ɵɵtextInterpolate1("Hello ", ctx.name());
        } }, encapsulation: 2 });
}
contains the word "@Component" in the emitted JS? true
```

**Reading the output, line by line:**
- `ɵfac` is the **factory**: how to create the class (like a Spring `BeanDefinition`'s instantiation strategy). If the constructor needed services, you'd see `ɵɵdirectiveInject(...)` calls here.
- `ɵcmp` is the **component definition**: selector, how many DOM nodes (`decls: 2`), how many bindings (`vars: 1`), and the template compiled into a **function**.
- The template function runs in two modes. `rf & 1` is **create mode** (build the `<p>` and text node once). `rf & 2` is **update mode** (on every check, write the new text only if `name()` changed).
- The `ɵ` prefix (Greek theta) marks Angular private APIs. Never call them in your code.
- `decorators` remains because our plain `ngc` setup keeps the original decorator data for tests and tools. **From memory, not run on the box:** the CLI's production build removes this class metadata, so the shipped bundle only has `ɵfac`/`ɵcmp`.

**Why this matters:** the template is compiled into instructions ahead of time, so the browser never parses your HTML template at runtime. That's **AOT (Ahead-Of-Time) compilation**, the default since Angular 9 (Ivy). The alternative, **JIT (Just-In-Time)**, ships the compiler to the browser and compiles there (slower start, bigger bundle).

---

## Part B: Angular foundations

## 3. What Angular is (architecture in one picture)
> **In one line:** Angular is a complete, opinionated framework (like Spring Boot for the browser): components for the UI, dependency injection for services, a router, forms, an HTTP client and a compiler, all from one team and versioned together.
>
> **Picture:** React is a box of excellent tools; Angular is a fully fitted kitchen where every drawer has a fixed place.

```text
  main.ts --bootstrapApplication(App, appConfig)--> Angular platform
                                         |
          +------------------------------+------------------------------+
          |                              |                              |
   Component tree                Environment injector             Router
   App                           (root services: HttpClient,      (URL -> component)
    +- Header                     your @Injectable services)
    +- VesselList ---uses---> VesselService --HttpClient--> Spring Boot REST API
         +- VesselCard (x N)
          |
   Each component = TypeScript class (state + methods)
                    + template (HTML with bindings)
                    + styles (scoped CSS)
                    + metadata (@Component: selector, imports, ...)
```

| Angular piece | What it does | Spring Boot cousin |
|---|---|---|
| Component | A piece of UI: class + template + styles | A controller + its view (Thymeleaf), but living in the browser |
| Service (`@Injectable`) | Business logic / data access shared by components | `@Service` bean |
| Dependency injection | Angular builds services and hands them to constructors / `inject()` | Spring IoC container |
| `appConfig.providers` | Registers app-wide services | `@Configuration` + `@Bean` |
| Router | Maps URL paths to components | `@RequestMapping` paths |
| `HttpClient` | Calls REST APIs, returns Observables | `RestClient` / `WebClient` |
| Pipes | Format values in templates (`date`, `currency`) | Thymeleaf `#dates` / formatters |
| Signals / RxJS | Reactive state and async streams | Project Reactor (`Mono`/`Flux`) |
| CLI (`ng`) | Create, build, test, serve | Spring Initializr + Maven/Gradle |

**New terms:**
- **Component**: a TypeScript class with `@Component`; Angular creates one object per place it appears on the page.
- **Template**: the HTML for a component, extended with Angular syntax (`{{ }}`, `[ ]`, `( )`, `@if`).
- **Selector**: the custom HTML tag that places the component (`<vessel-card>`).
- **Bootstrap**: start the app by creating the root component and attaching it to `<app-root>` in `index.html`.
- **SPA (Single-Page Application)**: one HTML page; JavaScript swaps content when the URL changes, without full page reloads.

## 4. Standalone components vs NgModules
> **In one line:** today each component lists what it uses in its own `imports: [...]` (standalone); older apps grouped components into `@NgModule` classes that declared them.
>
> **Picture:** standalone = every worker carries their own toolbox. NgModule = workers belong to a department, and the department owns the shared toolbox.

**New terms:**
- **NgModule**: a class with `@NgModule({ declarations, imports, exports, providers, bootstrap })` that groups components. Still common in existing company apps (likely at Solverminds if the app started before 2023).
- **Standalone component**: a component not declared in any NgModule. It is the default since Angular v19 (you don't write `standalone: true` any more). An old component must say `standalone: false` to be declared in a module, as the code below does.
- **`declarations`**: components/directives/pipes that *belong* to an NgModule.
- **`exports`**: what an NgModule makes available to modules that import it.

Both styles really rendered on the box (server-side rendering in Node):

```ts
import { Component, NgModule, provideZonelessChangeDetection } from '@angular/core';
import { BrowserModule, bootstrapApplication } from '@angular/platform-browser';
import { ServerModule, renderModule, renderApplication } from '@angular/platform-server';

// ---------- Style 1: NgModule (legacy / existing apps) ----------
@Component({ selector: 'old-badge', standalone: false, template: `<i>module badge</i>` })
class OldBadge {}
@Component({ selector: 'app-root', standalone: false, template: `<h1>NgModule app</h1><old-badge></old-badge>` })
class OldRoot {}
@NgModule({ declarations: [OldRoot, OldBadge], imports: [BrowserModule], bootstrap: [OldRoot],
            providers: [provideZonelessChangeDetection()] })
class AppModule {}
@NgModule({ imports: [AppModule, ServerModule], bootstrap: [OldRoot] })
class AppServerModule {}

// ---------- Style 2: standalone (default since v19) ----------
@Component({ selector: 'new-badge', template: `<i>standalone badge</i>` })
class NewBadge {}
@Component({ selector: 'app-root', imports: [NewBadge], template: `<h1>Standalone app</h1><new-badge />` })
class NewRoot {}

const pick = (h: string) => h.match(/<app-root[\s\S]*?<\/app-root>/)![0].replace(/ ng-(version|server-context)="[^"]*"/g, '');
console.log(pick(await renderModule(AppServerModule, { document: '<app-root></app-root>' })));
console.log(pick(await renderApplication((ctx) => bootstrapApplication(NewRoot, { providers: [provideZonelessChangeDetection()] }, ctx),
  { document: '<app-root></app-root>' })));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
<app-root><h1>NgModule app</h1><old-badge><i>module badge</i></old-badge></app-root>
<app-root><h1>Standalone app</h1><new-badge><i>standalone badge</i></new-badge></app-root>
```

**The most common error in both styles:** using a component you didn't import. `ngc` catches it at build time:

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r16/f_missing_import.err.ts:5:47 - error NG8001: 'vessel-card' is not a known element:
1. If 'vessel-card' is an Angular component, then verify that it is included in the '@Component.imports' of this component.
2. If 'vessel-card' is a Web Component then add 'CUSTOM_ELEMENTS_SCHEMA' to the '@Component.schemas' of this component to suppress this message. Find more at https://next.angular.dev/errors/NG8001

5 @Component({ selector: 'app-root', template: `<vessel-card />` })
                                                ~~~~~~~~~~~~~~~
```

| | NgModule style | Standalone style |
|---|---|---|
| Where dependencies are listed | In the module's `declarations`/`imports` | In each component's `imports` |
| Bootstrap | `platformBrowser().bootstrapModule(AppModule)` | `bootstrapApplication(App, appConfig)` |
| App-wide services | `providers` in `AppModule` | `providers` in `appConfig` (`provideRouter`, `provideHttpClient`) |
| Lazy loading | `loadChildren: () => import(...).then(m => m.FeatureModule)` | `loadComponent` / `loadChildren` returning routes |
| Tree-shaking | Coarser (a module pulls in everything it declares) | Finer (each component pulls in only what it imports) |
| When you'll see it | Older/enterprise code | All new code, all new docs |

**Mixing is allowed:** a standalone component can import an NgModule (`imports: [FormsModule]` in section 7), and an NgModule can import a standalone component. Migration: **from memory, not run on the box**, `ng generate @angular/core:standalone` migrates a module app in steps.

## 5. A component, piece by piece
> **In one line:** `@Component` = selector (where) + template (what it shows) + imports (what it uses) + the class (data and behaviour).

```ts
// from memory, not run on the box (same shape as the real ng new output in section 6)
import { Component, signal } from '@angular/core';
@Component({
  selector: 'app-vessel-card',        // used as <app-vessel-card />
  imports: [DatePipe],                // what the template uses
  templateUrl: './vessel-card.html',  // or template: `...` inline
  styleUrl: './vessel-card.css',      // styles scoped to this component (R17 §5)
})
export class VesselCard {
  protected readonly name = signal('MAERSK ESSEX');   // state the template reads
}
```

Naming in Angular v20+ (seen in the real `ng new` below): files are `app.ts`, `app.html`, `app.css` and the class is `App`, **not** `app.component.ts` / `AppComponent` as in older tutorials. Both work; new CLI output uses the short style.

## 6. The Angular CLI and the project structure (real `ng new`)
> **In one line:** `ng` is the command-line tool that creates projects and code, and runs the dev server, build and tests, just like `mvn`/`gradle` plus Spring Initializr.

Real command run on the box: `npx @angular/cli@22.3 new demo-app --skip-install --skip-git --defaults`. It created exactly these files:

```text
.editorconfig  .gitignore  .prettierrc  .vscode/{extensions,launch,tasks}.json
README.md  angular.json  package.json  tsconfig.json  tsconfig.app.json  tsconfig.spec.json
public/favicon.ico
src/index.html  src/main.ts  src/styles.css
src/app/app.ts  src/app/app.html  src/app/app.css  src/app/app.spec.ts
src/app/app.config.ts  src/app/app.routes.ts
```

The real generated files (copied as created):

```ts
// src/main.ts
import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';

bootstrapApplication(App, appConfig)
  .catch((err) => console.error(err));
```

```ts
// src/app/app.config.ts
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter } from '@angular/router';
import { routes } from './app.routes';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes)
  ]
};
```

```ts
// src/app/app.ts
import { Component, signal } from '@angular/core';
import { RouterOutlet } from '@angular/router';

@Component({
  imports: [RouterOutlet],
  selector: 'app-root',
  styleUrl: './app.css',
  templateUrl: './app.html',
})
export class App {
  protected readonly title = signal('demo-app');
}
```

Facts read straight from the generated `package.json` and `angular.json`:
- Dependencies: `@angular/*` `^22.3.0`, `rxjs ~7.8.0`, `tslib`. **No `zone.js`**: new apps are **zoneless** by default (R18 explains what that means).
- Dev dependencies: `@angular/build`, `@angular/cli`, `@angular/compiler-cli`, `typescript ~6.0.2`, **`vitest ^5.0.0` and `jsdom`** (the unit-test runner is Vitest now, not Karma/Jasmine), `prettier`.
- Builders: `@angular/build:application` (build, esbuild-based), `@angular/build:dev-server` (serve), `@angular/build:unit-test` (test).
- Production budgets: warning at 500 kB, error at 1 MB for the initial bundle; 4 kB / 8 kB per component style.
- `tsconfig.json` has `"experimentalDecorators": true` and Angular options `strictInjectionParameters`, `strictInputAccessModifiers`.

| Command | What it does | Java cousin |
|---|---|---|
| `ng new my-app` | Create a project | Spring Initializr |
| `ng serve` | Dev server with live reload on `http://localhost:4200` | `mvn spring-boot:run` + devtools |
| `ng build` | Production build into `dist/` (AOT, minified, hashed file names) | `mvn package` |
| `ng test` | Unit tests (Vitest in v22) | `mvn test` |
| `ng generate component vessel-card` (`ng g c`) | Create a component's files | IDE "new class" |
| `ng g service`, `ng g pipe`, `ng g directive`, `ng g guard` | Other building blocks | |
| `ng add @angular/material` | Install a library and run its setup schematic | adding a Spring Boot starter |
| `ng update` | Upgrade Angular and run code migrations | OpenRewrite recipes |

(Command table from memory, not run on the box, except `ng new` above.)

**Request flow when the browser opens the app:**
1. Browser loads `index.html`, which contains `<app-root></app-root>` (real file, generated).
2. It loads the bundled `main.js`. `bootstrapApplication(App, appConfig)` creates the root injector with the `providers`.
3. Angular finds `<app-root>`, creates the `App` object, runs its template's create mode, and the page appears.
4. From then on, Angular re-runs update mode for components whose data changed (R18).

## 7. Templates and the four kinds of data binding
> **In one line:** data flows class -> page with `{{ }}` and `[ ]`, page -> class with `( )`, and both ways with `[( )]`.
>
> **Picture:** a shop counter. `{{ }}` is the price board you read, `[ ]` is the shopkeeper setting the display, `( )` is the customer ringing the bell, and `[( )]` is a shared notebook both sides write in.

| Syntax | Name | Direction | Example |
|---|---|---|---|
| `{{ expr }}` | Interpolation | class -> view (as text) | `{{ title }}` |
| `[prop]="expr"` | Property binding | class -> view (DOM property / child input) | `[disabled]="saving()"` |
| `[attr.x]`, `[class.x]`, `[style.x.unit]` | Attribute / class / style binding | class -> view | `[attr.aria-label]`, `[class.busy]`, `[style.width.px]` |
| `(event)="stmt"` | Event binding | view -> class | `(click)="onSave($event)"` |
| `[(x)]="field"` | Two-way binding ("banana in a box") | both | `[(ngModel)]="name"`, `[(qty)]="qty"` |

**New terms:**
- **DOM property vs HTML attribute**: an attribute is the text in the HTML source (`<input value="a">`); a property is the live JavaScript field on the element object (`input.value`). `[value]` sets the property. For things that have no property (like `aria-*`), use `[attr.aria-label]`.
- **`$event`**: the event object in an event binding (here a `MouseEvent`).
- **`ngModel`**: a directive from `FormsModule` that two-way binds a form control (R23 goes deeper).
- **`model()`**: a writable signal input for two-way binding between a parent and a child component (Angular 17.2+).

The real run below: the component renders, then the test clicks the button, types into the input, and clicks a child button twice:

```ts
import { Component, signal, model } from '@angular/core';
import { FormsModule } from '@angular/forms';

// A child with a two-way "model" input: parent writes [(qty)]
@Component({ selector: 'qty-box', template: `<button class="plus" (click)="qty.set(qty() + 1)">+</button>` })
class QtyBox { qty = model(1); }

@Component({
  selector: 'app-binding', imports: [FormsModule, QtyBox],
  template: `
    <h2>{{ title }} - {{ 2 + 3 }} - {{ user?.name ?? 'guest' }}</h2>
    <p class="xss">{{ evil }}</p>
    <button class="save" [disabled]="saving()" [attr.aria-label]="'Save ' + title"
            [class.busy]="saving()" [style.width.px]="width" (click)="onSave($event)">Save</button>
    <input class="name" [(ngModel)]="name" />
    <span class="echo">{{ name }}</span>
    <qty-box [(qty)]="qty" />
    <span class="qty">{{ qty() }}</span>
  `,
})
class BindingDemo {
  title = 'Vessel'; user: { name: string } | null = null; evil = '<img src=x onerror=alert(1)>';
  saving = signal(false); width = 120; name = 'Chennai'; qty = signal(1); lastEvent = '';
  onSave(e: Event) { this.lastEvent = e.type; this.saving.set(true); }
}

const f = TestBed.createComponent(BindingDemo);
await f.whenStable();
const root: HTMLElement = f.nativeElement;
const $ = (s: string) => root.querySelector(s) as HTMLElement;
const btnHtml = () => $('.save').outerHTML.replace(/ _ng\w+-[\w-]+=""/g, '');
console.log('h2   :', $('h2').textContent);
console.log('xss  :', $('.xss').innerHTML, '(escaped text, not a real <img>):', $('.xss').querySelector('img') === null);
console.log('btn  :', btnHtml());
$('.save').click(); await f.whenStable();
console.log('click:', 'lastEvent =', f.componentInstance.lastEvent, '| btn now:', btnHtml());

// two-way: model -> view
const input = $('.name') as HTMLInputElement;
console.log('input.value initially:', JSON.stringify(input.value));
// two-way: view -> model (type into the box)
input.value = 'Mumbai'; input.dispatchEvent(new (root.ownerDocument.defaultView as any ?? globalThis).Event('input'));
await f.whenStable();
console.log('after typing: component.name =', f.componentInstance.name, '| echo =', $('.echo').textContent);
// model() two-way with a child
$('.plus').click(); $('.plus').click(); await f.whenStable();
console.log('after 2 clicks in child: parent qty() =', f.componentInstance.qty(), '| span =', $('.qty').textContent);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
h2   : Vessel - 5 - guest
xss  : &lt;img src=x onerror=alert(1)&gt; (escaped text, not a real <img>): true
btn  : <button class="save" style="width: 120px;" aria-label="Save Vessel">Save</button>
click: lastEvent = click | btn now: <button class="save busy" style="width: 120px;" aria-label="Save Vessel" disabled="">Save</button>
input.value initially: "Chennai"
after typing: component.name = Mumbai | echo = Mumbai
after 2 clicks in child: parent qty() = 3 | span = 3
```

**Dry run:**
1. **Create + first check:** `{{ title }}` -> `Vessel`; `{{ 2 + 3 }}` -> `5`; `user?.name ?? 'guest'` -> `user` is `null`, so `?.` gives `undefined` and `??` picks `guest`.
2. **XSS safety:** `{{ evil }}` puts the string in as **text**, so the browser shows `<img ...>` literally (`&lt;img...` in the HTML) and no `<img>` element exists (`true`). Interpolation never creates HTML.
3. **Property bindings:** `saving()` is `false`, so there is no `disabled` and no `busy` class; `[style.width.px]="120"` writes `width: 120px`; `[attr.aria-label]` writes the attribute.
4. **Click:** `(click)` calls `onSave($event)` -> `lastEvent = 'click'`, `saving.set(true)`. Angular sees a signal changed, re-runs update mode, and the button gets `busy` and `disabled`.
5. **Two-way with `ngModel`:** the class value `Chennai` went into the box. Typing `Mumbai` fires an `input` event; `ngModel` writes it back into `name`; the `<span>` echoes `Mumbai`.
6. **Two-way with `model()`:** each child click does `qty.set(qty()+1)`; `[(qty)]` sends it back to the parent signal: 1 -> 2 -> 3.

**What `[(x)]` really is (simple equivalent):** banana-in-a-box is sugar for a property binding plus an event binding:

```html
<!-- from memory, not run on the box: these two lines mean the same -->
<input [(ngModel)]="name" />
<input [ngModel]="name" (ngModelChange)="name = $event" />
<!-- for a model() input named qty, the event is qtyChange -->
<qty-box [qty]="qty()" (qtyChange)="qty.set($event)" />
```

Cost: each binding is one comparison per check (old value vs new value, stored in the component's view data) and a DOM write only when it changed. That's why `vars: 1` appeared in `ɵcmp` above: one slot per binding.

## 8. Template expression rules (gotchas)
- Templates allow a **limited** JavaScript subset: no `new`, no assignments in interpolation (`{{ a = 1 }}` is an error), no `++`, no globals like `window` or `console` (only class members). **From memory, not run on the box.**
- `?.` and `??` work as in TypeScript. With `strictTemplates`, the compiler type-checks every expression against the class, just like Java checks method calls.
- Don't call heavy functions in templates (`{{ computeTotal() }}`): with the default strategy they can run on **every** check. Use a `computed()` signal (R18) or a pure pipe (R17).
- Template members should be `protected` or `public`; `private` members aren't accessible from the template (the real `ng new` output uses `protected readonly title`).

## 9. Common mistakes
1. **Forgetting `imports: [X]`** in a standalone component: `NG8001 'x' is not a known element` (real error above).
2. **Using `[value]` when you meant `[attr.value]`** (or vice versa). Properties and attributes are different (section 7).
3. **Binding a string literal by accident:** `[title]="Vessel"` looks for a class field named `Vessel`; you meant `[title]="'Vessel'"` or `title="Vessel"`.
4. **`[(ngModel)]` without `FormsModule`** in `imports`: compile error that `ngModel` is not a known property of `input` (from memory, not run on the box).
5. **Expecting `{{ html }}` to render HTML:** it never does (XSS-safe). Use `[innerHTML]`, which Angular **sanitizes** (R27 covers `DomSanitizer`).
6. **Thinking decorators run per object:** they run once at class definition (section 2).
7. **Relying on intersection clashes to fail early:** `A & B` with a clash silently makes `never`; prefer `interface extends` if you want an early error.
8. **Copying old tutorials blindly:** `AppComponent`/`app.component.ts`, `standalone: true`, `zone.js` and Karma are older defaults. v22's `ng new` uses `App`, standalone by default, zoneless, and Vitest.

## 10. Interview questions (with answers)
1. **What's an intersection type? How is it different from a union?** `A & B` has all members of both; `A | B` is one or the other, so only shared members are safe to use without narrowing.
2. **What happens with `{code:string} & {code:number}`?** `code` becomes `never`; no value can be created.
3. **What is a decorator in TypeScript? How is it different from a Java annotation?** A function called at class-definition time that can record metadata or replace members. A Java annotation is passive data read later via reflection or processing.
4. **In what order are legacy decorators applied?** Members first (in order), then parameter decorators, then the class decorator. Factories evaluate before the decorator they return. The real run showed the class factory evaluated after member decorators.
5. **What does `@Component` compile into?** With AOT, static `ɵfac` (factory) and `ɵcmp` (definition with a compiled template function with create/update modes).
6. **AOT vs JIT?** AOT compiles templates at build time (faster start, smaller bundle, template errors at build time). JIT compiles in the browser. AOT is the default.
7. **Standalone vs NgModule?** Standalone components list their own `imports`; NgModules group declarations. Standalone is the default since v19; NgModules still work and can be mixed.
8. **Property vs attribute binding?** `[x]` sets a DOM property or a component input; `[attr.x]` sets an HTML attribute (needed for `aria-*`, `colspan` etc.).
9. **What does `[(ngModel)]` desugar to?** `[ngModel]` + `(ngModelChange)`.
10. **Is interpolation safe from XSS?** Yes; it inserts text, not HTML (proved above).
11. **What does `bootstrapApplication` do?** Creates the platform and root injector from `appConfig.providers`, creates the root component, attaches it to its selector in `index.html`, and starts change detection.
12. **What's in `angular.json`?** Project config: builders for build/serve/test, assets, styles, budgets and configurations (production/development), like a `pom.xml` for the front end.

## 11. Scenario questions
1. **"Your company app has 40 NgModules. A new feature needs a standalone component. Can you mix them?"** Yes. Import the standalone component into the NgModule's `imports`, or import an NgModule into the standalone component's `imports`. Migrate gradually with the standalone migration schematic.
2. **"A teammate wrote `<button [aria-label]="label">` and gets an error."** `aria-label` is not a DOM property of `button`; use `[attr.aria-label]="label"`.
3. **"The backend sends HTML in a description field, and it shows as raw tags."** That's interpolation escaping it. If it must render, use `[innerHTML]` (sanitized). Better, have Spring Boot send plain text or a safe subset.
4. **"You need every API state object to carry a `requestId`."** `type WithReq<T> = T & { requestId: string }`. Because of distribution, it works on a union of states too.
5. **"Build fails with NG8001 only in CI, not in your IDE."** CI runs the AOT compiler with strict templates; check the component's `imports` list.

## 12. Revision summary
- `A & B` = all members of both; a clash becomes `never`; `&` distributes over `|`.
- Decorators are functions run once at class definition. Order: members, then parameters, then class. Factories let you pass config.
- `@Component` is read by the AOT compiler and turned into `ɵfac` + `ɵcmp` (a template function with create and update modes).
- Angular = components + DI + router + forms + HttpClient + compiler (a "Spring Boot for the browser").
- v22 `ng new`: standalone, zoneless, `App`/`app.ts` naming, Vitest, `@angular/build` (esbuild) builders.
- Bindings: `{{ }}` text, `[prop]`, `[attr.x]`/`[class.x]`/`[style.x]`, `(event)`, `[(two-way)]` = `[x]` + `(xChange)`.
- Interpolation is XSS-safe. Templates are type-checked with `strictTemplates`.

Practice: [day-R16-practice.md](day-R16-practice.md).
