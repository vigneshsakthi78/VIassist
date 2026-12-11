# Fullstack Roadmap Day R27: Angular Architecture and Security (Feature Structure, Smart/Presentational, Facades, Clean Architecture, Nx, Micro Frontends, Multi-Tenant UI, XSS + DomSanitizer, CSP, OIDC Guards)

**Goal:** organise a large Angular codebase so 10+ developers can work on it for years without it turning into spaghetti, and close the security holes interviewers (and pen-testers) look for: XSS, unsafe URLs, missing CSP, and broken login flows.

**Plan position:** Month 5, Angular advanced day 3. Uses R17 (components, directives, pipes), R19 (DI, abstract-class tokens), R22 (guards, `canMatch`), R24 (JWT, XSRF, interceptors) and R25 (stores).

**How this note was verified:** Angular 22.3.2 compiled with `ngc` (strict templates) and run in node v24.22.1: components in `TestBed` on the server testing platform, routing with `RouterTestingHarness`, SSR with the real `renderApplication` from `@angular/platform-server` (for the CSP nonce), and WebCrypto (`crypto.subtle`, the same API browsers have) for PKCE, checked against the **RFC 7636 test vector**. Angular's URL sanitizer was compared with a hand model on 20,000 random strings (0 mismatches; the model was written after reading the source regex, so it's a plain-code restatement, not an independent discovery). **Not run:** Nx itself (the module-boundary rule was demonstrated with a 30-line checker I wrote instead), Module Federation / micro frontends, a real identity provider (Keycloak/Azure AD), a real browser enforcing CSP or Trusted Types. Those parts say **from memory, not run on the box**.

---

## 1. Folder structure: by feature, not by type
> **In one line:** group code by **business feature** (bookings, vessels, documents), and inside each feature split by **role** (feature pages, UI components, data access, utilities); never one giant `components/` + `services/` folder.
>
> **Picture:** a department store organised by department (kitchen, toys, clothing), each with its own shelves, till and storeroom, instead of one floor with all shelves, one with all tills, one with all storerooms. To change "toys" you go to one place.

**New terms:**
- **Feature (domain)**: a business area with its own screens and data (bookings, vessels, invoices). Like a bounded context in DDD or a module in your Spring backend.
- **Library types** (the common Nx naming, also good without Nx):
  - `feature`: routed pages and smart components for a use case.
  - `ui`: presentational components (no services, no HTTP).
  - `data-access`: services, stores, API clients, models for a domain.
  - `util`: pure functions, pipes, validators; no Angular state.
- **Public API (`index.ts`)**: the one file other code may import from; everything else is private to the library.

```text
src/app/
  core/                      app-wide singletons: auth, http interceptors, error handler, layout shell
  shared/ui/                 design-system pieces used everywhere (button wrappers, page header)
  shared/util/               format.ts, date.ts, validators.ts
  bookings/
    feature/                 bookings-page.ts (routed), booking-edit.page.ts
    ui/                      booking-list.ts, booking-status-badge.ts
    data-access/             booking.api.ts, booking.store.ts, booking.model.ts
    bookings.routes.ts       lazy loaded: { path: 'bookings', loadChildren: () => import('./bookings/bookings.routes') }
  vessels/ ...
```

**Spring tie-in:** the same split as a well-structured Spring Boot app: `controller` (feature), `dto`/`mapper` (ui-ish view models), `service` + `repository` (data-access), `util`. And "package by feature" (`com.solverminds.dms.booking.*`) instead of "package by layer" is the same argument.

## 2. Smart vs presentational components, and facades
> **In one line:** **presentational** components only take inputs and emit outputs (easy to reuse and test); **smart** (container) components get data from a **facade** and pass it down; the facade hides which state library sits behind it.
>
> **Picture:** a TV (presentational) shows whatever signal comes in and sends button presses out; the set-top box (smart) decides what to show; the cable company's network (store/API) is behind the set-top box, and you can switch provider (facade implementation) without buying a new TV.

**New terms:**
- **Presentational (dumb) component**: `input()`/`output()` only, no injected services (except maybe pure helpers), OnPush-friendly.
- **Smart (container) component**: injects services/facades, handles routing params, passes data down.
- **Facade**: a service with a small, use-case shaped API (`bookings`, `openCount`, `confirm(id)`) that hides the store, effects and HTTP behind it. A pattern from GoF, the same idea as a Spring `@Service` sitting in front of several repositories.

```ts
import { Component, Injectable, Signal, computed, inject, input, output, signal } from '@angular/core';
import { mkdirSync, writeFileSync, readdirSync, readFileSync, statSync, rmSync } from 'node:fs';
import { join, relative } from 'node:path';

interface Booking { id: number; no: string; status: 'OPEN' | 'CONFIRMED' }
// ---- presentational ("dumb") component: inputs in, events out, no services, no HTTP ----
@Component({
  selector: 'booking-list',
  template: `@for (b of bookings(); track b.id) {<li>{{ b.no }} {{ b.status }} @if (b.status === 'OPEN') {<button (click)="confirm.emit(b.id)">confirm</button>}</li>} @empty {<li>none</li>}`,
})
export class BookingList { bookings = input.required<Booking[]>(); confirm = output<number>(); }

// ---- facade: the ONLY thing the smart component knows; hides whether it's NgRx, SignalStore or a plain service ----
export abstract class BookingFacade { abstract bookings: Signal<Booking[]>; abstract openCount: Signal<number>; abstract confirm(id: number): void; }
@Injectable() class SignalBookingFacade extends BookingFacade {
  private state = signal<Booking[]>([{ id: 1, no: 'BKG-1', status: 'OPEN' }, { id: 2, no: 'BKG-2', status: 'CONFIRMED' }]);
  bookings = this.state.asReadonly(); openCount = computed(() => this.state().filter((b) => b.status === 'OPEN').length);
  confirm(id: number) { this.state.update((l) => l.map((b) => (b.id === id ? { ...b, status: 'CONFIRMED' } : b))); }
}
@Injectable() class FakeBookingFacade extends BookingFacade {                       // for Storybook / tests / demo mode
  calls: number[] = []; bookings = signal<Booking[]>([{ id: 9, no: 'DEMO-9', status: 'OPEN' }]); openCount = signal(1);
  confirm(id: number) { this.calls.push(id); }
}
// ---- smart ("container") component: talks to the facade, passes data down ----
@Component({ selector: 'bookings-page', imports: [BookingList], template: `<h2>Open: {{ f.openCount() }}</h2><booking-list [bookings]="f.bookings()" (confirm)="f.confirm($event)" />` })
class BookingsPage { f = inject(BookingFacade); }

for (const impl of [SignalBookingFacade, FakeBookingFacade]) {
  TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [{ provide: BookingFacade, useClass: impl }] });
  const fx = TestBed.createComponent(BookingsPage); await fx.whenStable();
  const before = fx.nativeElement.textContent.replace(/\s+/g, ' ').trim();
  (fx.nativeElement.querySelector('button') as HTMLButtonElement).click(); await fx.whenStable();
  const after = fx.nativeElement.textContent.replace(/\s+/g, ' ').trim();
  console.log(`${impl.name.padEnd(20)} before: "${before}" | after click: "${after}"${impl === FakeBookingFacade ? ' | fake recorded confirm(' + (TestBed.inject(BookingFacade) as FakeBookingFacade).calls + ')' : ''}`);
}
// the presentational component alone: no providers needed at all
TestBed.resetTestingModule(); const pl = TestBed.createComponent(BookingList); pl.componentRef.setInput('bookings', []); await pl.whenStable();
console.log('BookingList alone, no providers:', JSON.stringify(pl.nativeElement.textContent));

// ---- module boundaries: a tiny version of Nx "enforce-module-boundaries" over a sample feature-based tree ----
const root = '/tmp/rr/sample-app';
const files: Record<string, string> = {
  'libs/bookings/feature/bookings-page.ts': `import { BookingList } from '../ui/booking-list';\nimport { BookingStore } from '../data-access/booking.store';`,
  'libs/bookings/ui/booking-list.ts': `import { formatTeu } from '../../shared/util/format';`,
  'libs/bookings/data-access/booking.store.ts': `import { HttpClient } from '@angular/common/http';`,
  'libs/vessels/feature/vessel-page.ts': `import { BookingStore } from '../../bookings/data-access/booking.store';`,
  'libs/vessels/ui/vessel-card.ts': `import { VesselStore } from '../data-access/vessel.store';`,
  'libs/vessels/data-access/vessel.store.ts': `export class VesselStore {}`,
  'libs/shared/util/format.ts': `import { BookingList } from '../../bookings/ui/booking-list';`,
};
rmSync(root, { recursive: true, force: true });
for (const [p, src] of Object.entries(files)) { mkdirSync(join(root, p, '..'), { recursive: true }); writeFileSync(join(root, p), src); }
// rules: type -> allowed types; and a feature domain may only import its own domain or 'shared'
const ALLOWED: Record<string, string[]> = { feature: ['feature', 'ui', 'data-access', 'util'], ui: ['ui', 'util'], 'data-access': ['data-access', 'util'], util: ['util'] };
const tagOf = (file: string) => { const [, domain, type] = relative(root, file).split('/'); return { domain, type }; };
const walk = (d: string): string[] => readdirSync(d).flatMap((n) => (statSync(join(d, n)).isDirectory() ? walk(join(d, n)) : [join(d, n)]));
const violations: string[] = [];
for (const file of walk(root)) {
  const from = tagOf(file);
  for (const m of readFileSync(file, 'utf8').matchAll(/from '(\.[^']+)'/g)) {
    const target = join(file, '..', m[1]) + '.ts', to = tagOf(target);
    if (!ALLOWED[from.type].includes(to.type)) violations.push(`${relative(root, file)} (${from.type}) -> ${to.type}: type not allowed`);
    if (to.domain !== from.domain && to.domain !== 'shared') violations.push(`${relative(root, file)} -> ${to.domain}: crosses into another domain`);
  }
}
console.log('boundary check:', violations.length, 'violations'); violations.forEach((v) => console.log('  ', v));
rmSync(root, { recursive: true, force: true });
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
SignalBookingFacade  before: "Open: 1BKG-1 OPEN confirmBKG-2 CONFIRMED" | after click: "Open: 0BKG-1 CONFIRMED BKG-2 CONFIRMED"
FakeBookingFacade    before: "Open: 1DEMO-9 OPEN confirm" | after click: "Open: 1DEMO-9 OPEN confirm" | fake recorded confirm(9)
BookingList alone, no providers: "none"
boundary check: 4 violations
   libs/shared/util/format.ts (util) -> ui: type not allowed
   libs/shared/util/format.ts -> bookings: crosses into another domain
   libs/vessels/feature/vessel-page.ts -> bookings: crosses into another domain
   libs/vessels/ui/vessel-card.ts (ui) -> data-access: type not allowed
```

**Dry run (the first two lines and the third):**
1. With `SignalBookingFacade`: page shows `Open: 1`, BKG-1 has a confirm button; clicking it -> the list emits `confirm(1)` -> the page calls `facade.confirm(1)` -> state updates -> `Open: 0`, no button.
2. **Same page, different facade** (`FakeBookingFacade`, swapped with one provider line): the click is recorded (`confirm(9)`) and nothing else changes. The page and the list didn't change at all. That's the payoff: you can later move from a signal service to NgRx without touching any component, and you can run the UI in demo/Storybook mode with fakes.
3. The presentational `BookingList` renders alone with **no providers at all** (`"none"` for an empty list). Easy to unit test and reuse.

The rest of that output (the boundary check) is §4.

**Trade-offs (say them in interviews):** facades add a layer; for a small app it's ceremony. They can also become "god services" if one facade serves every screen; keep one facade per use case/feature. Critics of facades over NgRx say they hide the action log's "events" nature by turning everything into method calls; a middle way is facade methods that dispatch well-named events.

## 3. Clean architecture in the frontend
> **In one line:** keep business rules (pure TypeScript) at the centre, depending on nothing; UI and HTTP are outer layers that depend inward, so you can change the UI library or the API without rewriting the rules.

```text
   [ UI components ]  ->  [ facades / use cases ]  ->  [ domain: models + pure rules ]
   [ HTTP adapters ]  ->  implements ports (abstract classes) defined by the inner layers
```

| Layer | Angular example | Depends on |
|---|---|---|
| Domain | `booking.model.ts`, `canCancel(booking, today): boolean`, IMO check digit (R23) | nothing (no Angular imports) |
| Use case / application | `BookingFacade`, `ConfirmBookingUseCase` | domain + abstract ports |
| Adapters | `HttpBookingRepository extends BookingRepository` (calls Spring), NgRx effects | Angular, HttpClient |
| UI | components, templates | facades |

**Why it pays in your world:** shipping rules (cut-off times, container limits, document checks) live in pure functions you can unit test in milliseconds and even share with Node tools; the Spring API can change its JSON and only the adapter changes (map DTO -> domain model in one place, like a MapStruct mapper). **Cost:** more files and mapping code; use it for complex domains, not for a simple admin CRUD screen.

## 4. Nx monorepos and module boundaries
> **In one line:** **Nx** is a build system for monorepos (many apps and libraries in one Git repo) that knows the dependency graph, rebuilds/retests only what a change affects, caches results, and **enforces which library may import which** with tags and a lint rule.
>
> **Picture:** a city with zoning laws: homes, shops and factories each have zones, and the planning office refuses a factory in a residential street. Nx's lint rule is the planning office.

**New terms:**
- **Monorepo**: one repository holding several apps/libraries (the DMS web app, the admin app, a shared UI library). Not a monolith: they can deploy separately.
- **Project graph**: who depends on whom, computed from imports.
- **Affected**: `nx affected -t test` runs tests only for projects touched by your change (and their dependents).
- **Computation caching**: if inputs didn't change, Nx replays the previous result (locally or from a remote cache).
- **Tags + `@nx/enforce-module-boundaries`**: label libraries (`type:ui`, `scope:bookings`) and declare allowed dependencies in ESLint config (from memory, not run on the box):

```json
"@nx/enforce-module-boundaries": ["error", { "depConstraints": [
  { "sourceTag": "type:feature",     "onlyDependOnLibsWithTags": ["type:feature", "type:ui", "type:data-access", "type:util"] },
  { "sourceTag": "type:ui",          "onlyDependOnLibsWithTags": ["type:ui", "type:util"] },
  { "sourceTag": "type:data-access", "onlyDependOnLibsWithTags": ["type:data-access", "type:util"] },
  { "sourceTag": "type:util",        "onlyDependOnLibsWithTags": ["type:util"] },
  { "sourceTag": "scope:bookings",   "onlyDependOnLibsWithTags": ["scope:bookings", "scope:shared"] }
]}]
```

I didn't install Nx; instead the `d_architecture` code above writes a small sample tree and checks the **same rules** with a 30-line script. Its real output found **4 violations**: a shared util importing a bookings UI component (wrong type *and* wrong domain: shared code must not depend on features, or everything depends on everything), the vessels feature importing the bookings store directly (cross-domain: go through a shared contract or the backend instead), and a vessels UI component importing a store (UI must stay presentational). That's exactly what the Nx rule reports in CI.

**Without Nx:** Angular CLI workspaces with `projects/` libraries, plus ESLint `no-restricted-imports` or `eslint-plugin-boundaries` for the same rules (from memory, not run on the box).

## 5. Micro frontends and Module Federation (from memory, not run on the box)
> **In one line:** split one big web app into several **independently built and deployed** frontends owned by different teams, and compose them at runtime in a shell app; Module Federation (Webpack) or Native Federation (esbuild, works with the Angular CLI's application builder) loads the remote parts and shares Angular itself as a singleton.
>
> **Picture:** a food court: each stall (team) cooks and opens on its own schedule; the court (shell) gives them a shared roof, seating and payment system.

**New terms:**
- **Shell (host)**: the app the user loads; owns layout, login, navigation.
- **Remote**: a separately deployed frontend exposing routes/components.
- **Shared dependencies**: Angular, RxJS, the design system, loaded **once** as singletons; version mismatches here are the classic failure.
- **Native Federation** (`@angular-architects/native-federation`): the esbuild/import-map-based variant for modern Angular CLI builds.

```ts
// shell routes: load a remote's routes at runtime (Native Federation style)
{ path: 'documents', loadChildren: () => loadRemoteModule('documents', './routes').then((m) => m.DOCUMENT_ROUTES) }
```

| Use micro frontends when | Avoid when |
|---|---|
| several teams must deploy independently, different release cycles | one team, one release cadence |
| a huge app where build/test times hurt despite Nx caching | you mainly want "clean code" (use libraries + boundaries instead) |
| integrating legacy apps gradually (strangler pattern) | strict consistent UX with heavy shared state |

**Costs:** runtime version conflicts, duplicated bundles if sharing is misconfigured, cross-app state and routing complexity, harder local dev and E2E. Most teams are better served by **a modular monolith in an Nx monorepo** (one deploy, enforced boundaries). Say this in interviews; it shows judgement. Backend analogy: microservices vs a modular monolith, with the same trade-offs you know from Spring Cloud.

## 6. Multi-tenant UI
> **In one line:** one deployed app serves several customer companies (tenants); the app works out the tenant (from the subdomain, the login token, or a route prefix), loads that tenant's config (name, colours, enabled features), and sends the tenant id with every API call, while **Spring enforces tenant isolation**.

The real run is in `c_oidc_tenant` (§9): `maersk.dms.example.com` -> Maersk config, primary `#42b0d5`, EDI menu shown, `X-Tenant-Id: T01`; `msc...` -> MSC, no EDI, `T02`; an unknown host throws instead of silently falling back to some tenant.

**Design points:**
- Tenant resolved **once at startup** (a `provideAppInitializer` that fetches `/api/tenant-config` for the host, then an `InjectionToken`), so every component and interceptor sees the same value.
- Theme per tenant = set CSS variables at runtime (`document.documentElement.style.setProperty('--mat-sys-primary', t.primary)`), which works because Material 3 reads tokens (R26).
- Feature flags per tenant -> `canMatch` guards (practice P4) + `@if (features.has('edi'))` in menus.
- **The header is a hint, not security**: Spring must derive the tenant from the authenticated token/claims, and filter every query by tenant (Hibernate `@TenantId`/filters, or schema/database per tenant). Otherwise a user can change `X-Tenant-Id` in DevTools and read another company's data.
- Clear all caches/stores on tenant switch (R25).

## 7. XSS and Angular's sanitizer
> **In one line:** Angular treats every value bound into the DOM as untrusted: `{{ }}` always becomes text; `[innerHTML]`, `[href]`, `[src]`, `[style]` are **sanitized** by context; and `bypassSecurityTrust*` turns this off, so only use it on values you made safe yourself.
>
> **Picture:** airport security. Every bag (value) is scanned according to where it's going (cabin = HTML, hold = URL). A diplomatic bag (`bypassSecurityTrust...`) skips the scanner; give that status only to bags you packed yourself.

**New terms:**
- **XSS (cross-site scripting)**: an attacker gets their JavaScript to run in your users' browsers (steal tokens, act as the user). Usually via user-controlled content shown as HTML.
- **Security contexts**: `HTML`, `STYLE`, `URL`, `RESOURCE_URL` (things that load code: `<script src>`, `<iframe src>`), `SCRIPT`.
- **Sanitize**: remove dangerous parts but keep the rest. **Escape**: show as text.
- **`DomSanitizer`**: `sanitize(context, value)` and `bypassSecurityTrustHtml/Url/ResourceUrl/Style/Script(value)`.

```ts
import { Component, SecurityContext, inject, ɵ_sanitizeUrl as sanitizeUrl } from '@angular/core';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';

const warnings: string[] = []; console.warn = (m: string) => warnings.push(String(m).split(' (see')[0]);
const evil = `<b>Cargo note</b><img src="x" onerror="alert(document.cookie)"><script>steal()</script><a href="javascript:alert(1)">click</a><a href="https://maersk.com">ok link</a><style>body{display:none}</style>`;
@Component({
  selector: 'note-view',
  template: `
    <p id="interp">{{ note }}</p>
    <div id="html" [innerHTML]="note"></div>
    <div id="trusted" [innerHTML]="trusted"></div>
    <a id="link" [href]="userUrl">open</a>`,
})
class NoteView {
  private s = inject(DomSanitizer);
  note = evil;
  userUrl = 'javascript:alert(1)';
  trusted: SafeHtml = this.s.bypassSecurityTrustHtml('<button onclick="doIt()">I promise this is safe</button>');
}
const f = TestBed.createComponent(NoteView); await f.whenStable();
const el: HTMLElement = f.nativeElement, q = (s: string) => el.querySelector(s)!;
console.log('1) {{ }} interpolation -> shown as TEXT, starts with:', JSON.stringify(q('#interp').textContent!.slice(0, 30)), '| <img> elements created:', q('#interp').querySelectorAll('img').length);
console.log('2) [innerHTML] (sanitized) ->', q('#html').innerHTML);
console.log('3) bypassSecurityTrustHtml ->', q('#trusted').innerHTML);
console.log('4) [href] with javascript: ->', q('#link').getAttribute('href'));
console.log('dev-mode warnings:'); warnings.forEach((w) => console.log('   ', w));
// 5) sanitize() by hand, e.g. before putting user HTML into a PDF or email preview
const s = TestBed.inject(DomSanitizer);
console.log('5) sanitize(HTML) ->', s.sanitize(SecurityContext.HTML, '<i onclick="x()">hi</i><iframe src="https://evil"></iframe>'));
try { s.sanitize(SecurityContext.RESOURCE_URL, 'https://cdn.example.com/x.js'); } catch (e: any) { console.log('6) sanitize(RESOURCE_URL) ->', e.message.split('\n')[0]); }

// 7) Angular's URL rule vs my hand model, on random strings
function mySafeUrl(url: string): boolean {
  if (url.toLowerCase().startsWith('javascript:')) return false;
  const i = url.search(/[:/?#&]/);                         // first "special" character
  if (i < 0) return true;                                  // plain relative path like "vessels"
  const ch = url[i];
  if (ch === ':') return i > 0 && /^[a-z0-9+.-]+$/i.test(url.slice(0, i));   // a scheme such as https: mailto: tel: data:
  if (ch === '&') return false;                            // "a&b..." before any / ? # is rejected
  return true;                                             // relative URL: /x, ?q, #frag
}
const alphabet = ['a', 'J', 'v', ':', '/', '?', '#', '&', ' ', '\t', '.', '+', '-', '1', 'javascript:', 'JaVaScRiPt:', 'data:', 'https:', 'mailto:'];
let n = 0, mism = 0; const ex: string[] = [], before = warnings.length;
for (let i = 0; i < 20000; i++) {
  const u = Array.from({ length: 1 + Math.floor(Math.random() * 5) }, () => alphabet[Math.floor(Math.random() * alphabet.length)]).join('');
  const real = sanitizeUrl(u) === u; n++;
  if (real !== mySafeUrl(u)) { mism++; if (ex.length < 3) ex.push(JSON.stringify(u) + ' real=' + real); }
}
console.log(`7) URL sanitizer vs hand model: ${n} random URLs, ${mism} mismatches`); ex.forEach((e) => console.log('   ', e));
console.log('   examples:', ['https://x.io', 'mailto:ops@line.com', 'data:image/png;base64,AA', '/vessels?id=1', 'javascript:alert(1)', ' javascript:alert(1)', 'page&id=1', '?a=1&b=2'].map((u) => `${JSON.stringify(u)} -> ${JSON.stringify(sanitizeUrl(u))}`).join(' | '));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
1) {{ }} interpolation -> shown as TEXT, starts with: "<b>Cargo note</b><img src=\"x\" " | <img> elements created: 0
2) [innerHTML] (sanitized) -> <b>Cargo note</b><img src="x"><a href="unsafe:javascript:alert(1)">click</a><a href="https://maersk.com">ok link</a>
3) bypassSecurityTrustHtml -> <button onclick="doIt()">I promise this is safe</button>
4) [href] with javascript: -> unsafe:javascript:alert(1)
dev-mode warnings:
    WARNING: sanitizing unsafe URL value javascript:alert(1)
    WARNING: sanitizing HTML stripped some content, see https://angular.dev/best-practices/security#preventing-cross-site-scripting-xss
    WARNING: sanitizing unsafe URL value javascript:alert(1)
5) sanitize(HTML) -> <i>hi</i>
6) sanitize(RESOURCE_URL) -> NG05201: unsafe value used in a resource URL context (see https://angular.dev/best-practices/security#preventing-cross-site-scripting-xss). Find more at https://v22.angular.dev/errors/NG05201
7) URL sanitizer vs hand model: 20000 random URLs, 0 mismatches
   examples: "https://x.io" -> "https://x.io" | "mailto:ops@line.com" -> "mailto:ops@line.com" | "data:image/png;base64,AA" -> "data:image/png;base64,AA" | "/vessels?id=1" -> "/vessels?id=1" | "javascript:alert(1)" -> "unsafe:javascript:alert(1)" | " javascript:alert(1)" -> "unsafe: javascript:alert(1)" | "page&id=1" -> "unsafe:page&id=1" | "?a=1&b=2" -> "?a=1&b=2"
```

**Dry run:**
1. `{{ note }}` shows the HTML **as text**; 0 `<img>` elements were created. Interpolation is always safe.
2. `[innerHTML]` kept `<b>`, the safe `<a href="https://...">` and `<img src="x">`, but **removed** `onerror=...`, the whole `<script>` and `<style>` elements, and rewrote `javascript:` to `unsafe:javascript:...`, a scheme the browser won't execute. Dev mode warned `sanitizing HTML stripped some content`.
3. `bypassSecurityTrustHtml` kept `onclick="doIt()"`: **nothing was checked**. If that string came from a user, you just shipped XSS.
4. `[href]="userUrl"` with `javascript:alert(1)` -> `unsafe:javascript:alert(1)`, with a warning.
5. `sanitize(SecurityContext.HTML, ...)` by hand stripped `onclick` and the `<iframe>`.
6. `RESOURCE_URL` can't be sanitized at all: **NG05201**. Angular can't know if a script URL is safe, so you must explicitly trust it (and only for URLs you control, e.g. from your config, never from user input).
7. The URL rule (from the source: `SAFE_URL_PATTERN = /^(?!javascript:)(?:[a-z0-9+.-]+:|[^&:\/?#]*(?:[\/?#]|$))/i`), restated as code and checked on 20,000 random URLs (0 mismatches): not starting with `javascript:` (any case), and either a scheme made of `[a-z0-9+.-]` followed by `:` (so `https:`, `mailto:`, `tel:`, `data:` pass) or a relative URL. Real examples: `" javascript:..."` with a leading space -> `unsafe:` (the space breaks the scheme), `"page&id=1"` -> `unsafe:` (a quirk: `&` before any `/?#`), `"?a=1&b=2"` -> allowed.

**Internals, simply:** the HTML sanitizer parses the string into an inert document (not attached to the page, so nothing runs), walks it, keeps only allow-listed elements (`b`, `p`, `a`, `img`, `table`...) and attributes (`href`, `src`, `title`... with URL attributes passed through the URL rule), drops `script`/`style`/event handlers/unknown elements (like the SVG in practice P1), and serializes the result. Cost: O(size of HTML) per binding change; fine for notes, not for re-rendering 1 MB of HTML on every keystroke.

**Other XSS doors Angular can't close for you:** building HTML strings and setting `element.innerHTML` directly via `ElementRef` (bypasses the sanitizer), `document.write`, third-party libraries that inject HTML, server-side template injection in SSR (escape on the server too), and `eval`/`new Function` with user data. Angular templates themselves can't be injected unless you compile user-supplied templates at runtime (never do this).

**Spring tie-in:** the backend should **also** validate/encode: store plain text where possible, sanitize rich text server-side (OWASP Java HTML Sanitizer), and send `Content-Type: application/json` with `X-Content-Type-Options: nosniff` so JSON can't be treated as HTML.

## 8. CSP (Content Security Policy) and Trusted Types
> **In one line:** CSP is an HTTP header that tells the browser which scripts and styles may run (only from your domain, or inline ones carrying this response's random **nonce**); even if an attacker injects a `<script>`, the browser refuses to run it.
>
> **Picture:** a guest list at the door. Only names on the list (your domain) and people with tonight's wristband (the nonce) get in.

**New terms:**
- **Nonce**: a random value generated **per response**, put in the CSP header and on each allowed inline `<script>`/`<style>`.
- **`'unsafe-inline'`**: allows all inline scripts/styles; defeats much of CSP's purpose for scripts.
- **Trusted Types**: a browser feature (Chromium) that, when required by CSP, blocks string assignments to dangerous sinks (`innerHTML`, script URLs) unless they come from a policy. Angular supports it with the policy name `angular` (and `angular#unsafe-bypass` for the bypass methods).

```ts
import { Component, CSP_NONCE, provideZonelessChangeDetection } from '@angular/core';
import { bootstrapApplication, BootstrapContext } from '@angular/platform-browser';
import { renderApplication, provideServerRendering } from '@angular/platform-server';

// A strict CSP forbids inline <style> unless it carries the per-response nonce. Angular adds the nonce to the
// component styles it injects, if you tell it the nonce (CSP_NONCE token, or ngCspNonce on the root element).
@Component({ selector: 'app-root', template: `<h1>Vessel tracker</h1>`, styles: `h1 { color: rebeccapurple; }` })
class App {}
const nonce = 'r4nd0mPerRequest==';                     // in real SSR: crypto.randomBytes(16).toString('base64') per response
const doc = `<!doctype html><html><head><meta http-equiv="Content-Security-Policy" content="default-src 'self'; style-src 'self' 'nonce-${nonce}'; script-src 'self' 'nonce-${nonce}'"></head><body><app-root></app-root></body></html>`;
for (const withNonce of [false, true]) {
  const html = await renderApplication((context: BootstrapContext) => bootstrapApplication(App, {
    providers: [provideZonelessChangeDetection(), provideServerRendering(), ...(withNonce ? [{ provide: CSP_NONCE, useValue: nonce }] : [])] }, context), { document: doc, url: '/' });
  const style = html.match(/<style[^>]*>[^<]*<\/style>/)?.[0] ?? '(no style)';
  console.log(`${withNonce ? 'with CSP_NONCE   ' : 'without CSP_NONCE'} -> ${style.replace(/\s+/g, ' ')}`);
}
```

```text
without CSP_NONCE -> <style ng-app-id="ng">h1[_ngcontent-ng-c4074159614] { color: rebeccapurple; }</style>
with CSP_NONCE    -> <style nonce="r4nd0mPerRequest==" ng-app-id="ng">h1[_ngcontent-ng-c4074159614] { color: rebeccapurple; }</style>
```

(That's the real SSR output, run with `node` on the box; `renderApplication` from `@angular/platform-server` 22.3.2.) **What it shows:** Angular injects component styles as inline `<style>` tags. Without a nonce, a strict `style-src 'self' 'nonce-...'` policy would block them and the app would render unstyled. With `CSP_NONCE` provided, Angular put `nonce="r4nd0mPerRequest=="` on the `<style>`. Alternatives: `<app-root ngCspNonce="...">` in `index.html` (the server fills it per request).

**A good starting policy for an Angular + Spring app (from memory, not run on the box; test in report-only mode first):**

```text
Content-Security-Policy: default-src 'self'; script-src 'self' 'nonce-{random}'; style-src 'self' 'nonce-{random}';
  img-src 'self' data:; connect-src 'self' https://api.example.com; frame-ancestors 'none'; base-uri 'self';
  object-src 'none'; require-trusted-types-for 'script'; trusted-types angular angular#bundler
```

Set it in Spring Security: `http.headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives("...")))`, or in Nginx. Start with `Content-Security-Policy-Report-Only` and a `report-uri`/`report-to` endpoint to find what breaks. `frame-ancestors 'none'` also stops clickjacking.

## 9. Login with OIDC: PKCE, guards, and what guards can't do
> **In one line:** a browser app logs in with **OpenID Connect Authorization Code + PKCE** (redirect to Keycloak/Azure AD/Okta, come back with a one-time code, exchange it using a secret `code_verifier` only this tab knows); guards then use the token's claims to show or hide routes, and Spring validates the token on every API call.
>
> **Picture:** a cloakroom ticket torn in two. You keep one half (the verifier); the cloakroom gets a fingerprint of it (the challenge). When someone comes back with a code, they must show the matching half, so a stolen code alone is useless.

**New terms:**
- **OIDC (OpenID Connect)**: an identity layer on OAuth 2.0; gives an **ID token** (who the user is) and an **access token** (what the app may call).
- **Authorization Code flow**: the provider redirects back with `?code=...&state=...`; the app exchanges the code for tokens.
- **PKCE** (Proof Key for Code Exchange, RFC 7636): `code_verifier` = random secret; `code_challenge = base64url(SHA-256(verifier))`, sent at the start; the verifier is sent at exchange time. Required for public clients (SPAs); the old implicit flow is deprecated.
- **`state`**: a random value stored before redirecting and checked on return (CSRF / login-swap protection; practice P2).
- **Claims**: fields in a token (`sub`, `email`, `realm_access.roles` in Keycloak, `roles`/`groups` in Azure AD).
- **BFF (Backend for Frontend)**: an alternative where Spring does the OIDC login, keeps tokens server-side, and gives the browser only an HttpOnly session cookie. Considered the most secure option for SPAs today (no tokens in JS).

```ts
import { Component, Injectable, InjectionToken, inject, signal } from '@angular/core';
import { CanMatchFn, Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { HttpClient, HttpInterceptorFn, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

// ---- 1) PKCE (RFC 7636): the browser proves it is the same app that started the login ----
const b64url = (bytes: Uint8Array) => Buffer.from(bytes).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
export async function pkceChallenge(verifier: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));   // same WebCrypto API as in browsers
  return b64url(new Uint8Array(digest));
}
export function newVerifier(): string { return b64url(crypto.getRandomValues(new Uint8Array(32))); }   // 43 chars
const rfcVerifier = 'dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk';
console.log('PKCE RFC 7636 Appendix B vector -> challenge', await pkceChallenge(rfcVerifier), '| expected E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM');
const v = newVerifier(); console.log('fresh verifier length', v.length, '| only URL-safe chars:', /^[A-Za-z0-9_-]+$/.test(v));
const authorizeUrl = new URL('https://login.example.com/realms/dms/protocol/openid-connect/auth');
Object.entries({ response_type: 'code', client_id: 'dms-web', redirect_uri: 'https://dms.example.com/callback', scope: 'openid profile', state: 'xyz123', code_challenge: await pkceChallenge(v), code_challenge_method: 'S256' }).forEach(([k, val]) => authorizeUrl.searchParams.set(k, val));
console.log('authorize URL params:', [...authorizeUrl.searchParams.keys()].join(', '));

// ---- 2) a role guard that reads claims from the (already validated) ID token ----
const part = (o: object) => Buffer.from(JSON.stringify(o)).toString('base64url');
const fakeIdToken = (claims: object) => `${part({ alg: 'RS256' })}.${part(claims)}.signature-not-checked-in-browser`;
@Injectable({ providedIn: 'root' }) export class Session {
  idToken = signal<string | null>(null);
  claims() { const t = this.idToken(); if (!t) return null; return JSON.parse(Buffer.from(t.split('.')[1], 'base64url').toString()); }   // decode only, NOT verify
  hasRole(r: string) { return (this.claims()?.realm_access?.roles ?? []).includes(r); }
}
export const roleGuard = (role: string): CanMatchFn => (_route, segments) => {
  const s = inject(Session), router = inject(Router);
  if (!s.idToken()) return router.createUrlTree(['/login'], { queryParams: { returnUrl: '/' + segments.map((x) => x.path).join('/') } });
  return s.hasRole(role) ? true : router.createUrlTree(['/forbidden']);
};
@Component({ selector: 'admin-page', template: 'ADMIN PAGE' }) class Admin {}
@Component({ selector: 'login-page', template: 'LOGIN' }) class Login {}
@Component({ selector: 'forbidden-page', template: 'FORBIDDEN' }) class Forbidden {}
TestBed.configureTestingModule({ providers: [provideRouter([
  { path: 'admin/users', component: Admin, canMatch: [roleGuard('dms-admin')] },
  { path: 'login', component: Login }, { path: 'forbidden', component: Forbidden }])] });
const h = await RouterTestingHarness.create(), router = TestBed.inject(Router), session = TestBed.inject(Session);
const go = async (label: string) => { await h.navigateByUrl('/admin/users'); console.log(label.padEnd(30), '->', router.url, '|', h.routeNativeElement?.textContent); };
await go('not logged in');
session.idToken.set(fakeIdToken({ sub: 'vicky', realm_access: { roles: ['dms-user'] } })); await go('logged in as dms-user');
session.idToken.set(fakeIdToken({ sub: 'vicky', realm_access: { roles: ['dms-user', 'dms-admin'] } })); await go('logged in as dms-admin');

// ---- 3) multi-tenant UI: tenant from the host name -> config + header on every API call ----
export interface Tenant { id: string; name: string; primary: string; features: string[] }
const TENANTS: Record<string, Tenant> = { maersk: { id: 'T01', name: 'Maersk Line', primary: '#42b0d5', features: ['edi', 'reports'] }, msc: { id: 'T02', name: 'MSC', primary: '#ffd200', features: ['reports'] } };
export const TENANT = new InjectionToken<Tenant>('TENANT');
export const tenantFromHost = (host: string): Tenant => TENANTS[host.split('.')[0]] ?? (() => { throw new Error(`unknown tenant for host ${host}`); })();
export const tenantInterceptor: HttpInterceptorFn = (req, next) => next(req.clone({ setHeaders: { 'X-Tenant-Id': inject(TENANT).id } }));
for (const host of ['maersk.dms.example.com', 'msc.dms.example.com']) {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ providers: [{ provide: TENANT, useFactory: () => tenantFromHost(host) }, provideHttpClient(withInterceptors([tenantInterceptor])), provideHttpClientTesting()] });
  const t = TestBed.inject(TENANT); TestBed.inject(HttpClient).get('/api/vessels').subscribe();
  const req = TestBed.inject(HttpTestingController).expectOne('/api/vessels');
  console.log(`${host.padEnd(24)} -> ${t.name}, primary ${t.primary}, EDI menu shown: ${t.features.includes('edi')}, header X-Tenant-Id=${req.request.headers.get('X-Tenant-Id')}`); req.flush([]);
}
try { tenantFromHost('evil.dms.example.com'); } catch (e: any) { console.log('unknown host ->', e.message); }
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
PKCE RFC 7636 Appendix B vector -> challenge E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM | expected E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM
fresh verifier length 43 | only URL-safe chars: true
authorize URL params: response_type, client_id, redirect_uri, scope, state, code_challenge, code_challenge_method
not logged in                  -> /login?returnUrl=%2Fadmin%2Fusers | LOGIN
logged in as dms-user          -> /forbidden | FORBIDDEN
logged in as dms-admin         -> /admin/users | ADMIN PAGE
maersk.dms.example.com   -> Maersk Line, primary #42b0d5, EDI menu shown: true, header X-Tenant-Id=T01
msc.dms.example.com      -> MSC, primary #ffd200, EDI menu shown: false, header X-Tenant-Id=T02
unknown host -> unknown tenant for host evil.dms.example.com
```

**Dry run:**
1. PKCE: SHA-256 of the RFC's sample verifier, base64url-encoded, gives **exactly** the RFC's expected challenge `E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM`. A fresh verifier from 32 random bytes is 43 URL-safe characters (the RFC allows 43–128).
2. The authorize URL carries `response_type=code`, `client_id`, `redirect_uri`, `scope=openid profile`, `state`, `code_challenge`, `code_challenge_method=S256`.
3. Guard: not logged in -> `/login?returnUrl=%2Fadmin%2Fusers` (remember where to go back; validate it on return, R22 practice and P2 here); a `dms-user` -> `/forbidden`; a `dms-admin` -> the admin page. Because it's `canMatch`, the lazy admin chunk isn't even downloaded for non-admins (R22).
4. **The browser only decodes the token; it does not verify the signature** (`signature-not-checked-in-browser`). Anyone can edit their token or the JS and see the admin *page*. That's fine, because the page is useless without data: **Spring must check the role on every endpoint** (`@PreAuthorize("hasRole('DMS_ADMIN')")` with a `JwtAuthenticationConverter` mapping `realm_access.roles`, from memory, not run on the box). Guards are UX; the backend is security.

**Libraries (from memory, not run on the box):** `angular-oauth2-oidc` or `angular-auth-oidc-client` implement the flow (discovery, PKCE, silent refresh, token storage); Keycloak also has `keycloak-angular`. Prefer a maintained library over hand-rolling the full flow; know the parts above to configure and debug it.

## 10. Common mistakes
1. Folders by type (`components/`, `services/`) in a big app.
2. Presentational components injecting stores/HTTP.
3. Shared libraries importing feature code (cycles; everything depends on everything).
4. Micro frontends for a single team "for clean architecture".
5. `bypassSecurityTrustHtml(userInput)`.
6. Setting `nativeElement.innerHTML` directly (skips sanitizing).
7. Trusting a `RESOURCE_URL` built from user input (script/iframe injection).
8. CSP with `'unsafe-inline'` for scripts; forgetting the nonce for Angular's inline styles.
9. Treating guards (or hidden buttons) as security.
10. No `state` check in the OIDC callback; open redirect via `returnUrl`.
11. Tenant id taken from a client header in Spring.

## 11. Fixes made after runs (honest log)
- `c_oidc_tenant`: the first run printed two **NG0912** "Component ID generation collision" warnings: my three tiny route components had no selector and similar metadata, so Angular generated the same component id. Gave each a selector; the warnings disappeared.
- `a_sanitizer` (method note, not a fix): I wrote the URL hand model after reading `SAFE_URL_PATTERN` in the installed source, so the 0-mismatch result proves my plain-code reading of the regex (including the `&` quirk), not an independent rediscovery.
- `b_csp_nonce`: when I first printed its output through a `sed` range, the second line seemed missing; running `node` directly showed both lines. The output pasted above is from that direct run. Nothing in the test changed.

## 12. Interview questions
1. **How do you structure a large Angular app?** By feature/domain; inside: feature, ui, data-access, util; lazy routes per feature; public APIs; enforced boundaries (Nx tags or ESLint).
2. **Smart vs presentational?** Presentational = inputs/outputs only, reusable, easy tests; smart = gets data (facade/store), handles routing, passes data down.
3. **What is a facade and why?** A use-case API over state/HTTP; decouples components from the state library; swappable (shown: a fake facade with one provider change). Risk: god services.
4. **What does Nx give you?** Project graph, affected commands, computation caching (local/remote), generators, module boundary enforcement.
5. **When micro frontends?** Independent teams/deploys or legacy integration; otherwise a modular monolith. Mention shared singletons and version skew.
6. **How does Angular prevent XSS?** Contextual auto-sanitization (HTML/URL/style), interpolation as text, NG05201 for resource URLs, `bypassSecurityTrust*` as an explicit opt-out; plus CSP and Trusted Types support.
7. **What is CSP and how does Angular work with it?** A header restricting script/style sources; Angular needs a nonce for its inline styles (`CSP_NONCE` / `ngCspNonce`), supports Trusted Types (`angular` policy).
8. **Explain Authorization Code + PKCE.** Verifier/challenge (S256), `state`, code exchange; why implicit flow is deprecated; BFF as an alternative.
9. **Are route guards security?** No; UX. Spring must authorize every request; the client can be modified.
10. **How do you build a multi-tenant UI?** Resolve tenant at startup (host/token), config token, runtime theming via CSS variables, feature flags via guards, header for routing, isolation enforced in Spring.

## 13. Scenario questions
1. **"Pen-test found stored XSS in shipment remarks shown on the dashboard."** -> Someone used `bypassSecurityTrustHtml` or `nativeElement.innerHTML`; switch to `[innerHTML]` with the sanitizer (or plain text), sanitize on Spring too, add CSP.
2. **"After enabling CSP, the app loads without styles."** -> Angular's inline component styles need the nonce: provide `CSP_NONCE` per request in SSR or `ngCspNonce`.
3. **"Users of company A see company B's vessels after changing a header."** -> Spring trusted `X-Tenant-Id`; derive tenant from the token and filter queries by tenant.
4. **"The admin screen is hidden by a guard, but a tester called the admin API from curl."** -> Add `@PreAuthorize` checks on the API; guards don't protect data.
5. **"Three teams keep breaking each other's code in one Angular app."** -> Nx with tags and boundary rules, CODEOWNERS per library, affected CI; micro frontends only if they need separate deploys.
6. **"After login, users land on a phishing site."** -> Unvalidated `returnUrl`; only allow same-app relative paths (P2).

## 14. Revision summary
- Structure by feature; types feature/ui/data-access/util; public APIs; lazy routes.
- Smart vs presentational; facades decouple components from state (real swap with a fake facade).
- Clean architecture: pure domain at the centre; adapters (HTTP/NgRx) outside.
- Nx: graph, affected, cache, boundaries (real mini-checker: 4 violations).
- Micro frontends: independent deploys; costs; prefer modular monolith.
- Multi-tenant: tenant at startup, config token, CSS-variable theming, feature guards, Spring isolation.
- XSS: interpolation = text; `[innerHTML]`/`[href]` sanitized (real output); bypass = no checks; NG05201 for resource URLs; URL rule checked on 20,000 random strings.
- CSP: nonce for Angular's inline styles (real SSR output), Trusted Types, report-only first.
- OIDC: Code + PKCE (RFC vector matched), `state`, claims-based `canMatch`; guards are UX, Spring enforces.

Practice: [day-R27-practice.md](day-R27-practice.md).
