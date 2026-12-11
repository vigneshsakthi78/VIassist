# Fullstack Roadmap Day R22: Angular Router (Params, Child Routes, Lazy Loading, Preloading, Functional Guards, Resolvers, Navigation Events, Role-Based Routing)

**Goal:** know what happens from "user clicks a link" to "the right component shows", how to protect routes (the interview question "What happens when a user navigates to a protected route?"), and how lazy loading keeps a 50-feature app fast.

**Plan position:** Month 4, Angular day 7. Uses R19 (DI: guards are functions using `inject()`, and lazy routes get their own injector) and R21 (route params are Observables).

**How this note was verified:** real `@angular/router` 22.3.2, compiled with `ngc` and run with `RouterTestingHarness` (the official router test helper) in `TestBed` on the server testing platform, node v24.22.1. Lazy routes are real dynamic `import()`s of separately compiled files, so the "chunk downloaded" lines are real module loads. A real `ng build` (which would split them into chunk files) was not run. **One test-only line is disclosed in §5:** preloading had to be started by hand, because TestBed doesn't run the app bootstrap step that normally starts it. Anything not run says **from memory, not run on the box**.

---

## 1. What the router does
> **In one line:** the router turns the URL into a tree of components: it matches the path against your `Routes`, runs guards and resolvers, then renders the matched components into `<router-outlet>`s, all without reloading the page.
>
> **Picture:** the reception desk in an office building. The URL is the visitor's slip ("Floor 3, Room 12"). Reception checks the slip against the floor plan (routes), the security guard checks the badge (guards), someone fetches the files before the visitor enters (resolvers), and the visitor is shown into the room (outlet).

**New terms:**
- **Route**: one entry `{ path, component | loadComponent | loadChildren | redirectTo, children, canActivate, resolve, data, title, providers }`.
- **`<router-outlet>`**: the placeholder where the matched component is rendered; nested outlets render child routes.
- **`routerLink`**: a directive for links; it builds the `href` and navigates without a page reload.
- **Route parameter** (`:imo`): a variable part of the path (like `@PathVariable`). **Query parameter** (`?tab=crew`): like `@RequestParam`.
- **`ActivatedRoute`**: injectable info about the current route (params, query params, data), as **Observables** and a **snapshot**.
- **`UrlTree`**: a parsed URL object; returning one from a guard means "redirect here".

**Spring tie-in:** `Routes` are like `@RequestMapping`s, guards like Spring Security filters / `@PreAuthorize`, resolvers like a `@ModelAttribute` method that loads data before the handler runs. But all of this runs **in the browser**, so it's UX, not security. The backend must still check (§7).

## 2. Configuration, params, child routes, redirects, the wildcard
```ts
import { Component, inject, input } from '@angular/core';
import { provideRouter, Routes, Router, RouterLink, RouterOutlet, ActivatedRoute, withComponentInputBinding, NavigationStart, NavigationEnd, RoutesRecognized, GuardsCheckEnd, ResolveEnd, NavigationError, Event as RouterEvent } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Location } from '@angular/common';
import { toSignal } from '@angular/core/rxjs-interop';
import { map } from 'rxjs';

@Component({ selector: 'home-page', imports: [RouterLink], template: `<h1>Home</h1><a routerLink="/vessels/9321483" [queryParams]="{ tab: 'crew' }">Essex</a>` })
class HomePage {}
@Component({ selector: 'vessel-shell', imports: [RouterOutlet, RouterLink], template: `<h2>Vessel {{ imo() }}</h2><nav><a routerLink="crew">crew</a> <a routerLink="cargo">cargo</a></nav><router-outlet />` })
class VesselShell { imo = input<string>(); }                    // filled from :imo by withComponentInputBinding()
@Component({ selector: 'crew-tab', template: `<p>Crew: snapshot imo={{ imo }} tab={{ tab }} | live imo={{ liveImo() }} tab={{ liveTab() }}</p>` })
class CrewTab {
  private r = inject(ActivatedRoute);
  imo = this.r.parent!.snapshot.paramMap.get('imo'); tab = this.r.snapshot.queryParamMap.get('tab');       // read ONCE
  liveImo = toSignal(this.r.parent!.paramMap.pipe(map((p) => p.get('imo'))));                              // follows changes
  liveTab = toSignal(this.r.queryParamMap.pipe(map((q) => q.get('tab'))));
}
@Component({ selector: 'cargo-tab', template: `<p>Cargo of {{ imo() }}</p>` })
class CargoTab { imo = input<string>(); }                       // parent params are NOT inherited by default -> undefined
@Component({ selector: 'not-found', template: `<p>404 - no page for this URL</p>` })
class NotFound {}

const routes: Routes = [
  { path: '', component: HomePage, title: 'Home' },
  { path: 'vessels/:imo', component: VesselShell, children: [
      { path: '', redirectTo: 'crew', pathMatch: 'full' },
      { path: 'crew', component: CrewTab },
      { path: 'cargo', component: CargoTab },
  ] },
  { path: 'ships/:imo', redirectTo: 'vessels/:imo' },            // old URL kept working
  { path: '**', component: NotFound },                            // wildcard LAST
];
TestBed.configureTestingModule({ providers: [provideRouter(routes, withComponentInputBinding())] });
const events: string[] = [];
const router = TestBed.inject(Router);
router.events.subscribe((e: RouterEvent) => {
  if (e instanceof NavigationStart) events.push(`NavigationStart(${e.url})`);
  else if (e instanceof RoutesRecognized) events.push('RoutesRecognized');
  else if (e instanceof GuardsCheckEnd) events.push('GuardsCheckEnd');
  else if (e instanceof ResolveEnd) events.push('ResolveEnd');
  else if (e instanceof NavigationEnd) events.push(`NavigationEnd(${e.urlAfterRedirects})`);
  else if (e instanceof NavigationError) events.push('NavigationError');
});
const harness = await RouterTestingHarness.create();
const loc = TestBed.inject(Location);
const text = () => (harness.fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ').trim();
await harness.navigateByUrl('/'); console.log('/                 ->', text(), '| link href:', (harness.fixture.nativeElement as HTMLElement).querySelector('a')!.getAttribute('href'));
((harness.fixture.nativeElement as HTMLElement).querySelector('a') as HTMLAnchorElement).click(); await harness.fixture.whenStable();
console.log('click Essex       ->', loc.path(), '|', text());
await harness.navigateByUrl('/vessels/9811000'); console.log('/vessels/9811000  ->', loc.path(), '|', text(), '<- CrewTab was REUSED');
await harness.navigateByUrl('/vessels/9811000/cargo'); console.log('.../cargo         ->', text(), '(cargo input imo is empty: parent param not inherited)');
await harness.navigateByUrl('/ships/111'); console.log('/ships/111        ->', loc.path(), '|', text());
await harness.navigateByUrl('/nope/x'); console.log('/nope/x           ->', text());
await router.navigate(['vessels', '777', 'cargo'], { queryParams: { from: 'search' } }); await harness.fixture.whenStable();
console.log('router.navigate   ->', loc.path(), '| serialized tree:', router.serializeUrl(router.createUrlTree(['/vessels', 5], { queryParams: { tab: 'crew' }, fragment: 'top' })));
console.log('events for the first navigation:', events.slice(0, 5).join(' -> '));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
/                 -> HomeEssex | link href: /vessels/9321483?tab=crew
click Essex       -> /vessels/9321483/crew?tab=crew | Vessel 9321483crewcargoCrew: snapshot imo=9321483 tab=crew | live imo=9321483 tab=crew
/vessels/9811000  -> /vessels/9811000/crew | Vessel 9811000crewcargoCrew: snapshot imo=9321483 tab=crew | live imo=9811000 tab= <- CrewTab was REUSED
.../cargo         -> Vessel 9811000crewcargoCargo of 9811000 (cargo input imo is empty: parent param not inherited)
/ships/111        -> /vessels/111/crew | Vessel 111crewcargoCrew: snapshot imo=111 tab= | live imo=111 tab=
/nope/x           -> 404 - no page for this URL
router.navigate   -> /vessels/777/cargo?from=search | serialized tree: /vessels/5?tab=crew#top
events for the first navigation: NavigationStart(/) -> RoutesRecognized -> GuardsCheckEnd -> ResolveEnd -> NavigationEnd(/)
```

**Dry run:**
1. `/` -> `HomePage`. `routerLink` + `[queryParams]` produced a real `href` (`/vessels/9321483?tab=crew`), so open-in-new-tab and SEO still work.
2. Clicking it -> `VesselShell` with `imo = 9321483`. The empty child path redirected to `crew` (`pathMatch: 'full'` = only when the remaining URL is exactly empty). The result is `/vessels/9321483/crew?tab=crew`.
3. **The big gotcha (real):** navigating to `/vessels/9811000` **reused** the same `VesselShell` and `CrewTab` objects, because the route config is the same and only the param changed. The **snapshot** still says `9321483`, while the **live** Observable (`paramMap`) and the **input binding** (`Vessel 9811000`) updated. Rule: use `paramMap` Observables, or `withComponentInputBinding()` inputs, never a one-time snapshot, in components that can be re-entered with different params.
4. `withComponentInputBinding()` passed `:imo` straight into `VesselShell`'s `imo` input. But the child `CargoTab` got **nothing**: parent params are not inherited by children by default. From memory, not run on the box: `withRouterConfig({ paramsInheritanceStrategy: 'always' })` changes that.
5. `ships/:imo` -> `redirectTo: 'vessels/:imo'` kept an old URL working (it became `/vessels/111/crew`).
6. `**` (the wildcard) caught `/nope/x` -> the 404 page. **It must be last**: routes are matched in order, first match wins.
7. `router.navigate([...], { queryParams })` builds the URL from segments; `createUrlTree` + `serializeUrl` shows the exact URL (`/vessels/5?tab=crew#top`).

**Navigation lifecycle (real event order):** `NavigationStart -> RoutesRecognized -> GuardsCheckEnd -> ResolveEnd -> NavigationEnd`, or `NavigationCancel`/`NavigationError`. Use these for a global loading bar or analytics. Full list from memory, not run on the box: `GuardsCheckStart`, `ResolveStart`, `ActivationStart/End`, `ChildActivationStart/End`, `RouteConfigLoadStart/End` (seen in §5), `Scroll`.

### 2.1 How matching works (simple equivalent)
```ts
// from memory, not run on the box: the idea of the router's recognizer (the real one also handles outlets, matchers, empty paths)
function match(routes: Route[], segments: string[]): Route[] | null {
  for (const r of routes) {                                  // ORDER MATTERS: first match wins
    if (r.path === '**') return [r];
    const parts = r.path!.split('/').filter(Boolean);
    if (parts.length > segments.length) continue;
    if (!parts.every((p, i) => p.startsWith(':') || p === segments[i])) continue;
    const rest = segments.slice(parts.length);
    if (rest.length === 0 && (!r.children || r.pathMatch !== 'prefix')) return [r];
    if (r.children) { const sub = match(r.children, rest); if (sub) return [r, ...sub]; }   // backtrack if children fail
  }
  return null;
}
```
Cost: O(routes × segments) per navigation; lazy children are loaded once and then cached (§5).

## 3. Functional guards and resolvers
> **In one line:** guards are functions that answer "may we enter / leave / even consider this route?" with `true`, `false`, a `UrlTree` (redirect) or a `RedirectCommand`; resolvers fetch data **before** the component is shown.

| Guard | Question | Typical use |
|---|---|---|
| `canActivate` | May the user open this route? | Logged in? |
| `canActivateChild` | May the user open any child of this route? | Role checks for a whole section |
| `canDeactivate` | May the user **leave**? | Unsaved changes |
| `canMatch` | Should this route even be **considered**? (if not, matching continues with the next route) | Role-based routing: same URL, different component; also blocks the lazy chunk download |
| `resolve` | Which data must be loaded first? | Load a vessel before showing the page |

```ts
import { Component, Injectable, inject, signal, input } from '@angular/core';
import { provideRouter, Routes, Router, CanActivateFn, CanActivateChildFn, CanDeactivateFn, CanMatchFn, ResolveFn, RedirectCommand, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Location } from '@angular/common';
import { of, delay } from 'rxjs';

@Injectable({ providedIn: 'root' })
class Auth { user = signal<{ name: string; roles: string[] } | null>(null); }
const log: string[] = [];
// functional guards: plain functions that can use inject()
const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(Auth), router = inject(Router);
  log.push(`authGuard(${state.url})`);
  return auth.user() ? true : router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });   // redirect, don't just return false
};
const roleGuard: CanActivateChildFn = (route) => {
  const need: string[] = route.data['roles'] ?? []; const roles = inject(Auth).user()?.roles ?? [];
  log.push(`roleGuard(need ${need})`);
  return need.every((r) => roles.includes(r)) || new RedirectCommand(inject(Router).parseUrl('/forbidden'));
};
const isAdmin: CanMatchFn = () => (inject(Auth).user()?.roles ?? []).includes('ADMIN');
interface HasUnsaved { dirty(): boolean }
let confirmAnswer = false;
const unsavedGuard: CanDeactivateFn<HasUnsaved> = (c) => { log.push(`unsavedGuard(dirty=${c.dirty()})`); return !c.dirty() || confirmAnswer; };
const vesselResolver: ResolveFn<{ imo: string; name: string }> = (route) => {
  log.push('vesselResolver'); return of({ imo: route.paramMap.get('imo')!, name: 'ESSEX' }).pipe(delay(5));   // fake HTTP
};

@Component({ selector: 'p-login', template: `<p>Login page</p>` }) class LoginPage {}
@Component({ selector: 'p-403', template: `<p>403 Forbidden</p>` }) class Forbidden {}
@Component({ selector: 'p-dash-user', template: `<p>User dashboard</p>` }) class UserDash {}
@Component({ selector: 'p-dash-admin', template: `<p>ADMIN dashboard</p>` }) class AdminDash {}
@Component({ selector: 'p-vessel', template: `<p>Vessel {{ vessel()?.name }} ({{ vessel()?.imo }})</p>` })
class VesselPage { vessel = input<{ imo: string; name: string }>(); }        // the resolver result arrives as an input
@Component({ selector: 'p-edit', template: `<p>Editing</p>` })
class EditPage implements HasUnsaved { changed = signal(false); dirty() { return this.changed(); } }
@Component({ selector: 'p-audit', template: `<p>Audit log</p>` }) class AuditPage {}

const routes: Routes = [
  { path: 'login', component: LoginPage },
  { path: 'forbidden', component: Forbidden },
  { path: 'dashboard', component: AdminDash, canMatch: [isAdmin] },   // same path, chosen by role
  { path: 'dashboard', component: UserDash },
  { path: 'app', canActivate: [authGuard], canActivateChild: [roleGuard], children: [
      { path: 'vessels/:imo', component: VesselPage, resolve: { vessel: vesselResolver } },
      { path: 'edit', component: EditPage, canDeactivate: [unsavedGuard] },
      { path: 'audit', component: AuditPage, data: { roles: ['AUDITOR'] } },
  ] },
];
TestBed.configureTestingModule({ providers: [provideRouter(routes, withComponentInputBinding())] });
const h = await RouterTestingHarness.create(); const loc = TestBed.inject(Location); const auth = TestBed.inject(Auth);
const t = () => (h.fixture.nativeElement as HTMLElement).textContent!.trim();
const go = async (url: string, note = '') => { log.length = 0; const ok = await TestBed.inject(Router).navigateByUrl(url); await h.fixture.whenStable(); console.log(url.padEnd(20), '->', String(ok).padEnd(5), loc.path().padEnd(34), t().padEnd(22), log.join(', '), note); };
await go('/app/vessels/9321483', '(not logged in)');
auth.user.set({ name: 'vicky', roles: ['USER'] });
await go('/app/vessels/9321483', '(logged in: resolver ran BEFORE the page showed)');
await go('/app/audit', '(no AUDITOR role)');
await go('/dashboard', '(USER)');
auth.user.set({ name: 'admin', roles: ['USER', 'ADMIN'] });
await go('/dashboard', '(ADMIN, but we are already on /dashboard)');
await go('/login');
await go('/dashboard', '(ADMIN: canMatch picked the other route)');
await go('/app/edit');
(h.routeDebugElement!.componentInstance as EditPage).changed.set(true);
await go('/login', '(unsaved changes, user says Cancel)');
confirmAnswer = true;
await go('/login', '(user confirms)');
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
/app/vessels/9321483 -> true  /login?returnUrl=%2Fapp%2Fvessels%2F9321483 Login page             authGuard(/app/vessels/9321483) (not logged in)
/app/vessels/9321483 -> true  /app/vessels/9321483               Vessel ESSEX (9321483) authGuard(/app/vessels/9321483), roleGuard(need ), vesselResolver (logged in: resolver ran BEFORE the page showed)
/app/audit           -> true  /forbidden                         403 Forbidden          roleGuard(need AUDITOR) (no AUDITOR role)
/dashboard           -> true  /dashboard                         User dashboard          (USER)
/dashboard           -> false /dashboard                         User dashboard          (ADMIN, but we are already on /dashboard)
/login               -> true  /login                             Login page              
/dashboard           -> true  /dashboard                         ADMIN dashboard         (ADMIN: canMatch picked the other route)
/app/edit            -> true  /app/edit                          Editing                authGuard(/app/edit), roleGuard(need ) 
/login               -> false /app/edit                          Editing                unsavedGuard(dirty=true) (unsaved changes, user says Cancel)
/login               -> true  /login                             Login page             unsavedGuard(dirty=true) (user confirms)
```

**Dry run ("What happens when a user navigates to a protected route?"):**
1. **Not logged in:** `authGuard` returns a `UrlTree` to `/login?returnUrl=%2Fapp%2Fvessels%2F9321483`. The router cancels this navigation and starts a new one to the login page. After login you can `navigateByUrl(returnUrl)`.
2. **Logged in:** `authGuard` (on the parent) -> `roleGuard` (`canActivateChild`; this route needs no roles) -> `vesselResolver` (a 5 ms fake HTTP call). Only then is `VesselPage` created, and the resolved object arrives as its `vessel` input (thanks to `withComponentInputBinding`).
3. **Missing role:** `roleGuard` returns `RedirectCommand` -> `/forbidden`.
4. **`canMatch` role routing:** for a USER, `isAdmin` is false, so the matcher **skips** the first `dashboard` route and uses the second. **Real gotcha:** after the user became ADMIN, navigating to `/dashboard` while already **on** `/dashboard` returned `false` and changed nothing (same-URL navigation is ignored by default). Coming from `/login`, the ADMIN dashboard appeared.
5. **`canDeactivate`:** with unsaved changes and the user answering Cancel, the guard returns `false`. The navigation fails (`false`), and we stay on `/app/edit`. When confirmed, we leave.

**Guard return values:** `boolean | UrlTree | RedirectCommand`, or an Observable/Promise of them. With an Observable, the router takes the **first** value (from memory, not run on the box). Prefer redirects (UrlTree/RedirectCommand) over `false` + `router.navigate()` inside the guard, so the router manages one clean navigation.

**Resolver trade-off:** the page waits for the data (no half-empty screen), but the user sees **nothing** happen until the call returns. For slow calls, it's often better to navigate immediately and show a skeleton (load in the component with `switchMap`/`toSignal`). Errors in a resolver cancel the navigation (`NavigationError`), so handle them (`catchError` -> redirect).

## 4. Role-based routing, put together
```ts
// from memory, not run on the box: the usual production shape (each piece was run separately above)
export const routes: Routes = [
  { path: 'login', loadComponent: () => import('./login/login') },
  { path: '', canActivate: [authGuard], canActivateChild: [roleGuard], children: [
      { path: 'documents', loadChildren: () => import('./documents/routes'), data: { roles: ['DMS_USER'] } },
      { path: 'admin', canMatch: [hasRole('ADMIN')], loadChildren: () => import('./admin/routes') },   // non-admins never download it
      { path: '', pathMatch: 'full', redirectTo: 'documents' },
  ] },
  { path: '**', loadComponent: () => import('./not-found') },
];
const hasRole = (role: string): CanMatchFn => () => inject(Auth).hasRole(role);   // a guard factory
```

## 5. Lazy loading, preloading and route-level providers
> **In one line:** `loadComponent` / `loadChildren` use dynamic `import()`, so a feature's code is downloaded only when its route is first visited; a preloading strategy downloads chosen features in the background after the app starts.

These two files are the lazy features:

```ts
// A lazy feature: this file becomes a separate chunk in a real `ng build`
import { Component, Injectable, inject } from '@angular/core';
import { Routes } from '@angular/router';
(globalThis as any).__lazyLog?.push('lib_admin.routes module evaluated (chunk downloaded)');
let made = 0;
@Injectable() export class AdminStore { id = ++made; }
@Component({ selector: 'admin-users', template: `<p>Admin users (store #{{ store.id }})</p>` })
class AdminUsers { store = inject(AdminStore); }
@Component({ selector: 'admin-audit', template: `<p>Admin audit (store #{{ store.id }})</p>` })
class AdminAudit { store = inject(AdminStore); }
export const ADMIN_ROUTES: Routes = [
  { path: '', providers: [AdminStore], children: [                 // route-level provider: one store for the whole feature
    { path: 'users', component: AdminUsers },
    { path: 'audit', component: AdminAudit },
  ] },
];
```

```ts
import { Component } from '@angular/core';
(globalThis as any).__lazyLog?.push('lib_report module evaluated (chunk downloaded)');
@Component({ selector: 'report-page', template: `<p>Lazy report page</p>` })
export default class ReportPage {}                                 // default export -> loadComponent: () => import(...)
```

And the app with a custom preloading strategy:

```ts
import { Component, Injectable } from '@angular/core';
import { provideRouter, Routes, Router, RouterPreloader, withPreloading, PreloadingStrategy, Route, RouteConfigLoadStart, RouteConfigLoadEnd } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Observable, of } from 'rxjs';
const log: string[] = ((globalThis as any).__lazyLog = []);
@Component({ selector: 'home-x', template: `<p>Home</p>` }) class Home {}
// a custom preloading strategy: preload only routes marked data.preload = true
@Injectable({ providedIn: 'root' })
class FlaggedPreloading implements PreloadingStrategy {
  preload(route: Route, load: () => Observable<unknown>) { log.push(`preload strategy asked about '${route.path}' -> ${route.data?.['preload'] ? 'YES' : 'no'}`); return route.data?.['preload'] ? load() : of(null); }
}
const routes: Routes = [
  { path: '', component: Home },
  { path: 'admin', loadChildren: () => import('./lib_admin.routes.js').then((m) => m.ADMIN_ROUTES), data: { preload: false } },
  { path: 'report', loadComponent: () => import('./lib_report.js'), data: { preload: true } },
];
TestBed.configureTestingModule({ providers: [provideRouter(routes, withPreloading(FlaggedPreloading))] });
const router = TestBed.inject(Router);
router.events.subscribe((e) => { if (e instanceof RouteConfigLoadStart) log.push(`RouteConfigLoadStart(${e.route.path})`); if (e instanceof RouteConfigLoadEnd) log.push(`RouteConfigLoadEnd(${e.route.path})`); });
TestBed.inject(RouterPreloader).setUpPreloading();   // a real app does this at bootstrap; TestBed does not, so we start it by hand
const h = await RouterTestingHarness.create();
const t = () => (h.fixture.nativeElement as HTMLElement).textContent!.trim();
log.push('--- navigate to /'); await h.navigateByUrl('/'); await new Promise((r) => setTimeout(r, 20));
log.push(`screen: ${t()}`);
log.push('--- navigate to /admin/users'); await h.navigateByUrl('/admin/users'); log.push(`screen: ${t()}`);
log.push('--- navigate to /admin/audit'); await h.navigateByUrl('/admin/audit'); log.push(`screen: ${t()} (same feature store instance)`);
log.push('--- navigate to /report'); await h.navigateByUrl('/report'); log.push(`screen: ${t()}`);
console.log(log.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
--- navigate to /
preload strategy asked about 'admin' -> no
preload strategy asked about 'report' -> YES
RouteConfigLoadStart(report)
lib_report module evaluated (chunk downloaded)
RouteConfigLoadEnd(report)
screen: Home
--- navigate to /admin/users
RouteConfigLoadStart(admin)
lib_admin.routes module evaluated (chunk downloaded)
RouteConfigLoadEnd(admin)
screen: Admin users (store #1)
--- navigate to /admin/audit
screen: Admin audit (store #1) (same feature store instance)
--- navigate to /report
screen: Lazy report page
```

**Dry run:**
1. After the first navigation, the preloader asked the strategy about each lazy route: `admin` -> no, `report` -> **YES**. The report module was loaded in the background while the user was on Home.
2. `/admin/users`: **only now** is the admin module loaded (`RouteConfigLoadStart/End`, `module evaluated`).
3. `/admin/audit` shows `store #1` again. `providers: [AdminStore]` on the feature's route created **one environment injector for the whole feature** (R19), shared by its pages.
4. `/report`: no load events, because it was preloaded.

**Test-only line (disclosed):** `TestBed.inject(RouterPreloader).setUpPreloading()`. Without it, the first run showed the strategy **never being asked**, because in a real app the router starts preloading during bootstrap, which `TestBed` doesn't run.

**Built-in strategies:** `NoPreloading` (the default) and `PreloadAllModules` (`withPreloading(PreloadAllModules)`). Custom strategies like this one let you preload by flag, by role, or only on fast networks (`navigator.connection`).

**Why lazy loading improves performance (interview):** a smaller initial bundle, so faster first load (LCP). Each feature costs download time only when needed. `canMatch` can even prevent unauthorized users from downloading admin code. Cost: a small delay on the first visit to a lazy route, which preloading hides.

## 6. Programmatic navigation and other details
- `router.navigate(['vessels', id], { relativeTo: this.route, queryParams, queryParamsHandling: 'merge' })` vs `router.navigateByUrl('/vessels/5?tab=crew')`. Both return `Promise<boolean>` (`false` = blocked or ignored, seen above).
- `routerLinkActive="active"` adds a CSS class when the link matches the current URL (from memory, not run on the box).
- `title: 'Home'` on a route sets `document.title` (a custom `TitleStrategy` can add the app name).
- **Server config:** with HTML5 URLs (`/vessels/5`), a refresh asks the **server** for `/vessels/5`. Spring Boot / nginx must return `index.html` for unknown non-API paths (a forward to `index.html`), or the user gets a 404. From memory, not run on the box.

## 7. Security note: guards are not security
Guards run in the user's browser; anyone can bypass them with DevTools or by calling the API directly. They exist for **UX** (don't show pages the user can't use). **Real security** is Spring Security on every endpoint: `@PreAuthorize("hasRole('ADMIN')")`, 401/403 responses. The frontend should handle 401 (redirect to login) and 403 (show forbidden), which is R24's interceptor job.

## 8. Common mistakes
1. **Reading `route.snapshot` in a reused component** -> stale data when only the param changes (real run: snapshot `9321483`, live `9811000`).
2. **Putting `**` before other routes** -> everything is a 404.
3. **Forgetting `pathMatch: 'full'` on an empty-path redirect** -> an infinite redirect or an every-URL match (from memory, not run on the box).
4. **Returning `false` and calling `router.navigate()` inside a guard** -> two competing navigations. Return a `UrlTree`.
5. **Using `canActivate` to hide admin code** -> the chunk is still downloadable. Use `canMatch` to skip the route.
6. **Expecting re-navigation to the same URL to re-run guards/resolvers** -> ignored by default (real `false`). Use `onSameUrlNavigation: 'reload'` + `runGuardsAndResolvers` if needed (from memory, not run on the box).
7. **Heavy resolvers** -> the app feels frozen. Show progress via router events, or load in the component.
8. **Expecting children to see parent params** through `input()` -> not by default (CargoTab was empty).

## 9. Interview questions
1. **What happens when a user navigates to a protected route?** NavigationStart -> URL matched (including `canMatch`) -> `canActivate`/`canActivateChild` run (`UrlTree` = redirect) -> resolvers -> components activated -> NavigationEnd (§3 dry run).
2. **`canActivate` vs `canMatch`?** `canActivate` blocks entering a matched route; `canMatch` makes the router skip the route and try the next. Good for role-based variants and for not downloading lazy code.
3. **What does `canDeactivate` do?** It asks the active component whether it may be left (unsaved changes).
4. **How does lazy loading work?** `loadComponent`/`loadChildren` with `import()` creates a separate chunk, loaded on first navigation and cached (`RouteConfigLoadStart/End`).
5. **Preloading strategies?** `NoPreloading` (default), `PreloadAllModules`, or custom (`preload(route, load)`).
6. **Snapshot vs Observable params?** The snapshot is read once; `paramMap` emits when params change on a reused component.
7. **What are route-level providers?** An environment injector per route subtree: services scoped to a feature.
8. **What is `withComponentInputBinding`?** It binds route params, query params, data and resolved data to component inputs by name.
9. **Resolver pros and cons?** The data is ready on first render; but there is no feedback while loading, and errors cancel the navigation.
10. **Why must the backend still check permissions?** Guards are client-side and bypassable.

## 10. Scenario questions
1. **"The vessel page shows the previous vessel after clicking 'next vessel'."** A snapshot read in a reused component. Switch to `paramMap` + `switchMap`, or input binding.
2. **"Admins and users share `/dashboard` but need different screens."** Two routes with `canMatch` (real run), or one component with role-based content.
3. **"Users lose half-filled forms by clicking the menu."** `canDeactivate` + a confirm dialog; also `beforeunload` for tab closes.
4. **"The first load of a 50-feature app takes 8 seconds."** Lazy-load every feature, preload the likely next ones, `@defer` heavy widgets, and check bundle budgets (R28).
5. **"After login, return the user to where they were going."** The guard adds `returnUrl` (real run); the login page navigates to it after success. **Validate** it's a relative app URL (prevent open redirects).

## 11. Revision summary
- `Routes` are matched in order (wildcard last); child routes nest outlets; `redirectTo` + `pathMatch`.
- Params: `:id` and query params; reused components need `paramMap` Observables or input binding, not the snapshot.
- Functional guards with `inject()`: `canActivate`, `canActivateChild`, `canDeactivate`, `canMatch`; return a `UrlTree`/`RedirectCommand` to redirect. Resolvers load data first.
- Events: NavigationStart -> RoutesRecognized -> GuardsCheckEnd -> ResolveEnd -> NavigationEnd.
- Lazy: `loadComponent`/`loadChildren` + preloading strategies; route `providers` scope services to a feature.
- Guards are UX, not security. Spring Security protects the data.

Practice: [day-R22-practice.md](day-R22-practice.md).
