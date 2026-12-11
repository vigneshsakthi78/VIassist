# Fullstack Roadmap Day R29: Angular Advanced (SSR, SSG, Hydration incl. Incremental, PWA and Service Workers, WebSockets and SSE, i18n, the Ivy Compiler, Schematics and Builders)

**Goal:** know what Angular does on the server (SSR/SSG, hydration), offline (service worker), in real time (WebSockets, SSE), across languages (i18n), inside the compiler (Ivy) and in the CLI (schematics, builders), well enough to choose, configure and debug each one, and to explain them in an interview.

**Plan position:** Month 5, Angular advanced day 5 (the last core Angular day). Builds on R16–R28; R27 already used `renderApplication` for the CSP nonce.

**How this note was verified:** (1) The **real Angular CLI 22.3.0 project** from R28: real `ng add @angular/ssr`, `ng add @angular/pwa`, `ng add @angular/localize`; a real `ng build` that **prerendered** routes; the real **Express SSR server** started and queried with `curl` (including a real **SSRF host check** failure); the real generated `ngsw.json`; real `ng extract-i18n` files; a **custom schematic** run with the real schematics CLI. (2) Small programs compiled with `ngc` and run in node v24.22.1: `renderApplication` with hydration and incremental hydration (the real `ngh` markers and transfer state), rxjs `webSocket` against a real `ws` 8.23.1 server, a real `EventSource` (node's experimental one) against an SSE endpoint, runtime translations with `$localize`, the real Ivy compiled output. Build tools print UTC times (`07:17Z` = 12:47 IST). **Not run (no browser on the box):** the browser side of hydration, service worker caching/updates, install prompts, and Spring's `SseEmitter`/STOMP. Those parts say **from memory, not run on the box**.

---

## 1. Rendering modes: CSR, SSR, SSG
> **In one line:** **CSR** (client-side rendering) sends an empty page and the browser builds it with JavaScript; **SSR** (server-side rendering) builds the HTML on the server for every request; **SSG** (static site generation, also "prerendering") builds the HTML once at build time.
>
> **Picture:** a restaurant: CSR hands you raw ingredients and a recipe (fast to hand over, slow to eat), SSR cooks each dish when you order, SSG has the most popular dishes ready on the counter.

**New terms:**
- **Hydration**: the browser **reuses** the server's HTML and attaches Angular to it (listeners, state) instead of throwing it away and re-rendering.
- **Transfer state**: data the server already fetched, embedded in the page (`<script id="ng-state">`) so the browser doesn't fetch it again.
- **TTFB / FCP / LCP**: time to first byte, first contentful paint, largest contentful paint (R28).
- **SSRF** (Server-Side Request Forgery): tricking a server into calling URLs the attacker chooses.

| Mode | HTML made | Good for | Costs |
|---|---|---|---|
| CSR | in the browser | logged-in apps, dashboards (most DMS screens) | slow first paint, poor SEO |
| SSR | per request on a Node server | public pages with fresh data, SEO, social previews | a Node server to run, scale and secure |
| SSG | once at build time | marketing pages, docs, vessel profiles that change rarely | rebuild to update |

**In Angular 22 you pick per route**, in `app.routes.server.ts`. What `ng add @angular/ssr` created (real):

```text
$ ng add @angular/ssr --skip-confirmation --defaults
CREATE src/main.server.ts (292 bytes)
CREATE src/app/app.config.server.ts (426 bytes)
CREATE src/app/app.routes.server.ts (166 bytes)
CREATE src/server.ts (1609 bytes)
UPDATE angular.json (2138 bytes)
UPDATE tsconfig.app.json (416 bytes)
UPDATE package.json (1012 bytes)
UPDATE src/app/app.config.ts (406 bytes)

$ ng add @angular/pwa --skip-confirmation --defaults
CREATE ngsw-config.json (639 bytes)
CREATE public/manifest.webmanifest (1223 bytes)
CREATE public/icons/icon-128x128.png (2875 bytes)
CREATE public/icons/icon-144x144.png (3077 bytes)
CREATE public/icons/icon-152x152.png (3293 bytes)
CREATE public/icons/icon-192x192.png (4306 bytes)
CREATE public/icons/icon-384x384.png (11028 bytes)
CREATE public/icons/icon-512x512.png (16332 bytes)
CREATE public/icons/icon-72x72.png (1995 bytes)
CREATE public/icons/icon-96x96.png (2404 bytes)
UPDATE angular.json (2161 bytes)
UPDATE package.json (1054 bytes)
UPDATE src/app/app.config.ts (638 bytes)
UPDATE src/index.html (429 bytes)
```

My route config (real file):

```ts
import { RenderMode, ServerRoute } from '@angular/ssr';

export const serverRoutes: ServerRoute[] = [
  { path: '', renderMode: RenderMode.Prerender },                       // SSG: HTML made once at build time
  { path: 'vessel/:id', renderMode: RenderMode.Prerender,
    async getPrerenderParams() { return [{ id: 'EVERGIVEN' }, { id: 'ESSEX' }]; } },  // in real life: fetch ids from Spring
  { path: 'reports', renderMode: RenderMode.Server },                   // SSR: HTML made per request
  { path: 'account', renderMode: RenderMode.Client },                   // CSR: empty shell, browser renders
  { path: '**', renderMode: RenderMode.Server },
];
```

Real build:

```text
❯ Building...
✔ Building...
Browser bundles     
Initial chunk files  | Names            |  Raw size | Estimated transfer size
main-BR7IFDJY.js     | main             | 271.10 kB |                74.24 kB
styles-5INURTSO.css  | styles           |   0 bytes |                 0 bytes

                     | Initial total    | 271.10 kB |                74.24 kB

Lazy chunk files     | Names            |  Raw size | Estimated transfer size
chunk-ChoKaa3C.js    | reports          |   1.28 MB |               504.22 kB
chunk-BzvebNVF.js    | vessel           | 374 bytes |               374 bytes
chunk-ByKfGDgY.js    | account          | 339 bytes |               339 bytes


Server bundles      
Initial chunk files  | Names            |  Raw size
server.mjs           | server           | 983.80 kB |                        
polyfills.server.mjs | polyfills.server | 250.03 kB |                        
main.server.mjs      | main.server      | 177.67 kB |                        
chunk-CBRRONIK.mjs   | -                | 139.85 kB |                        
chunk-C2KJ4ATU.mjs   | -                |   1.54 kB |                        
chunk-KYQQYI4M.mjs   | -                |   1.01 kB |                        

Lazy chunk files     | Names            |  Raw size
chunk-DXNGP3SM.mjs   | reports          |   1.28 MB |                        
chunk-RBXOAK24.mjs   | xhr2             |  12.17 kB |                        
chunk-XDZ7ZLR6.mjs   | xhr2             |  12.08 kB |                        
chunk-HTC3JUKE.mjs   | vessel           | 440 bytes |                        
chunk-HTYUHCAX.mjs   | account          | 408 bytes |                        

Prerendered 3 static routes.
Application bundle generation complete. [4.958 seconds] - 2026-12-09T07:17:42.816Z

Output location: /tmp/rr/app28/dist/demo-app

exit 0
```

```text
$ cat dist/demo-app/prerendered-routes.json
{
  "routes": {
    "/": {},
    "/vessel/ESSEX": {},
    "/vessel/EVERGIVEN": {}
  }
}
$ find dist/demo-app/browser -name "index*.html"
./index.csr.html
./index.html
./vessel/ESSEX/index.html
./vessel/EVERGIVEN/index.html
```

**What the build shows:** two bundles now (browser + server); **"Prerendered 3 static routes"**: `/` and the two vessel ids returned by `getPrerenderParams` became real `index.html` files; `index.csr.html` is the empty shell for `Client` routes.

## 2. The SSR server and the SSRF host check (real)
> **In one line:** `server.ts` is a normal Express app: it serves static files and hands every other request to `AngularNodeAppEngine`, which picks prerendered HTML, renders on demand, or sends the CSR shell, according to the route's mode.

The first real attempt failed, which is worth seeing:

```text
$ curl -s localhost:4123/
HTTP/1.1 400 Bad Request
X-Powered-By: Express
content-type: text/plain
  app-root: (no app-root)
  ng-state script: no | bytes: 57
$ curl -s localhost:4123/vessel/ESSEX
HTTP/1.1 400 Bad Request
X-Powered-By: Express
content-type: text/plain
  app-root: (no app-root)
  ng-state script: no | bytes: 57
$ curl -s localhost:4123/vessel/NEWSHIP
HTTP/1.1 400 Bad Request
X-Powered-By: Express
content-type: text/plain
  app-root: (no app-root)
  ng-state script: no | bytes: 57
$ curl -s localhost:4123/reports
HTTP/1.1 400 Bad Request
X-Powered-By: Express
content-type: text/plain
  app-root: (no app-root)
  ng-state script: no | bytes: 57
$ curl -s localhost:4123/account
HTTP/1.1 400 Bad Request
X-Powered-By: Express
content-type: text/plain
  app-root: (no app-root)
  ng-state script: no | bytes: 57
```

Server log:

```text
Node Express server listening on http://localhost:4123
ERROR: Bad Request ("http://localhost:4123/").
Header "host" with value "localhost:4123" is not allowed.

For more information, see https://angular.dev/best-practices/security#preventing-server-side-request-forgery-ssrf
ERROR: Bad Request ("http://localhost:4123/vessel/ESSEX").
Header "host" with value "localhost:4123" is not allowed.
```

**Why:** the engine builds absolute URLs from the `Host` header. If any host were accepted, an attacker could send `Host: internal-admin.local` and make your server's relative HTTP calls go there (SSRF). Angular now rejects hosts that aren't allowed. Fix: `security.allowedHosts` in `angular.json` (or `new AngularNodeAppEngine({ allowedHosts: [...] })`), or the `NG_ALLOWED_HOSTS` environment variable, which is what I used:

```bash
NG_ALLOWED_HOSTS=localhost PORT=4123 node dist/demo-app/server/server.mjs
```

```text
$ curl -s localhost:4123/
  HTTP/1.1 200 OK
  content-type: text/html;charset=UTF-8
  etag: "454f27de10f48a9d"
  app-root: <app-root ng-version="22.3.2" _nghost-ng-c1942659592="" ngh="1" ng-server-context="ssg"> ... (the starter page, shortened)
  has <h2>: Home | ng-state script: yes | bytes: 22255
$ curl -s localhost:4123/vessel/ESSEX
  HTTP/1.1 200 OK
  content-type: text/html;charset=UTF-8
  etag: "a484fc9dfb0d9eab"
  app-root: <app-root ng-version="22.3.2" _nghost-ng-c1942659592="" ngh="1" ng-server-context="ssg"> ... (the starter page, shortened)
  has <h2>: Vessel ESSEX | ng-state script: yes | bytes: 22321
$ curl -s localhost:4123/vessel/NEWSHIP
  HTTP/1.1 200 OK
  content-type: text/html;charset=UTF-8
  app-root: <app-root ng-version="22.3.2" _nghost-ng-c1942659592="" ngh="1" ng-server-context="ssr"> ... (the starter page, shortened)
  has <h2>: Vessel NEWSHIP | ng-state script: yes | bytes: 22323
$ curl -s localhost:4123/reports
  HTTP/1.1 200 OK
  content-type: text/html;charset=UTF-8
  app-root: <app-root ng-version="22.3.2" _nghost-ng-c1942659592="" ngh="1" ng-server-context="ssr"> ... (the starter page, shortened)
  has <h2>: Reports | ng-state script: yes | bytes: 22347
$ curl -s localhost:4123/account
  HTTP/1.1 200 OK
  content-type: text/html;charset=UTF-8
  app-root: <app-root> ... (the starter page, shortened)
  has <h2>: (none) | ng-state script: no | bytes: 645
```

**Reading it:** `ng-server-context="ssg"` for the prerendered `/` and `/vessel/ESSEX` (with an `etag`, served as files); `/vessel/NEWSHIP` was **not** in the prerender list, so it fell back to rendering on demand (`ssr`); `/reports` is `Server` mode (`ssr`); `/account` is `Client`: an empty `<app-root></app-root>` of 645 bytes, the browser does everything. (The `app-root` lines are shortened by me; the starter page markup is long.)

**Production notes (from memory, not run on the box):** put Nginx or a CDN in front (gzip/brotli, cache SSG files), keep the Spring API separate (`/api` proxied), never render user-specific data into cached HTML, set `allowedHosts` to your real domains, and run the Node server with a process manager or in a container.

## 3. Hydration, transfer state and incremental hydration (real server side)
> **In one line:** the server adds small markers to the HTML (`ngh`) and serializes fetched data; the browser matches its component tree to the existing DOM instead of rebuilding it; **incremental hydration** leaves `@defer (hydrate on ...)` blocks as plain server HTML until a trigger fires, so their JavaScript is not even downloaded before that.

```ts
import { Component, inject, PLATFORM_ID, signal, afterNextRender, provideZonelessChangeDetection, TransferState, makeStateKey } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { HttpClient, provideHttpClient, withFetch } from '@angular/common/http';
import { bootstrapApplication, BootstrapContext, provideClientHydration, withIncrementalHydration } from '@angular/platform-browser';
import { renderApplication, provideServerRendering } from '@angular/platform-server';
import { createServer } from 'node:http';

// A tiny "Spring" API on a random port: counts how many times it is called.
let apiCalls = 0;
const api = createServer((req, res) => { apiCalls++; res.setHeader('content-type', 'application/json');
  res.end(JSON.stringify([{ id: 1, name: 'EVER GIVEN' }, { id: 2, name: 'MAERSK ESSEX' }])); });
await new Promise<void>((r) => api.listen(0, '127.0.0.1', () => r()));
const base = `http://127.0.0.1:${(api.address() as any).port}`;

@Component({ selector: 'port-map', template: `<p>map widget (heavy)</p>` })
class PortMap {}

@Component({
  selector: 'app-root', imports: [PortMap],
  template: `
    <h1>Vessels</h1> <button (click)="reload()">Reload</button>
    <ul>@for (v of vessels(); track v.id) { <li>{{ v.name }}</li> }</ul>
    <p>platform: {{ where }} | afterNextRender ran: {{ rendered() }}</p>
    @defer (hydrate on viewport) { <port-map /> } @placeholder { <p>map placeholder</p> }`,
})
class App {
  vessels = signal<{ id: number; name: string }[]>([]);
  where = isPlatformBrowser(inject(PLATFORM_ID)) ? 'browser' : 'server';
  rendered = signal(false);
  reload() { /* a click before hydration is captured by event replay and re-run after hydration */ }
  constructor() {
    inject(HttpClient).get<{ id: number; name: string }[]>(`${base}/api/vessels`).subscribe((v) => this.vessels.set(v));
    afterNextRender(() => this.rendered.set(true));     // browser-only hook: never runs during SSR
  }
}

const html = await renderApplication((ctx: BootstrapContext) => bootstrapApplication(App, { providers: [
  provideZonelessChangeDetection(), provideServerRendering(), provideHttpClient(withFetch()),
  provideClientHydration(withIncrementalHydration())] }, ctx), { document: '<!doctype html><html><head></head><body><app-root></app-root></body></html>', url: '/' });

const body = html.slice(html.indexOf('<app-root'), html.indexOf('</app-root>') + 11);
console.log('--- server HTML for <app-root> (whitespace squeezed) ---');
console.log(body.replace(/ng-version="[^"]+"/, 'ng-version="22.3.2"').replace(/\s+/g, ' ').replace(/> </g, '>\n<'));
const state = html.match(/<script id="ng-state" type="application\/json">([\s\S]*?)<\/script>/)?.[1] ?? '(none)';
console.log('--- <script id="ng-state"> (transfer state, shortened) ---');
const st = state.split(base.replace(/\//g, '\\u002F')).join('http:\\u002F\\u002F127.0.0.1:PORT');
console.log(st.replace(/,"__ngh/g, ',\n"__ngh'));
console.log('--- other markers ---');
console.log('ngh attributes:', (html.match(/ ngh="/g) ?? []).length, '| jsaction attributes:', (html.match(/jsaction=/g) ?? []).length,
  '| event-dispatch contract script:', /jsaction|__jsaction_bootstrap|Contract/.test(html) ? 'present' : 'absent');
console.log('API calls during SSR:', apiCalls);
api.close();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
--- server HTML for <app-root> (whitespace squeezed) ---
<app-root ng-version="22.3.2" ngh="1" ng-server-context="other"><h1>Vessels</h1><button jsaction="click:;">Reload</button><ul><li>EVER GIVEN</li><li>MAERSK ESSEX</li><!--container--></ul><p>platform: server | afterNextRender ran: false</p><!--container--><!--container--><port-map ngh="0"><p>map widget (heavy)</p></port-map><!--ngh=d0--></app-root>
--- <script id="ng-state"> (transfer state, shortened) ---
{"91211a70a6001197b056428be107368f1fa8d3cecfe3e8b57c40a3122b4b6264":{"b":[{"id":1,"name":"EVER GIVEN"},{"id":2,"name":"MAERSK ESSEX"}],"h":{},"s":200,"st":"OK","u":"http:\u002F\u002F127.0.0.1:PORT\u002Fapi\u002Fvessels","rt":"json"},
"__nghData__":[{},{"t":{"6":"t0","9":"t1","10":"t2","11":"t3"},"c":{"6":[{"i":"t0","r":1,"x":2}],"9":[],"10":[],"11":[{"i":"t1","r":1,"di":"d0","s":2}]}}],
"__nghDeferData__":{"d0":{"r":1,"s":2,"t":[2]}}}
--- other markers ---
ngh attributes: 2 | jsaction attributes: 1 | event-dispatch contract script: present
API calls during SSR: 1
```

**Dry run:**
1. The component's `HttpClient.get` ran **on the server** (API calls: 1) and the list is already in the HTML. The response was stored in `ng-state` under a hash key (`b` = body, `s` = status, `u` = URL). In the browser, the same `get` is answered from this cache during hydration, so Spring is **not** called a second time (default: GET/HEAD without auth headers are cached; configure with `withHttpTransferCacheOptions`) (browser side from memory).
2. `ngh="1"` / `ngh="0"` point into `__nghData__`: for each component, which nodes are containers, how many views a `@for` rendered (`"x":2` = 2 items), so the client can walk the existing DOM.
3. `platform: server`, `afterNextRender ran: false`: `afterNextRender`/`afterEveryRender` never run on the server; put DOM measuring, `localStorage`, charts there (practice P1 shows the crash otherwise).
4. The `@defer (hydrate on viewport)` block was **rendered on the server** (`<port-map>` with its HTML, `<!--ngh=d0-->`), with `__nghDeferData__` describing the trigger. In the browser it stays as static HTML until it scrolls into view; only then is the chunk loaded and hydrated (from memory). Without `hydrate`, a normal `@defer` renders its **placeholder** on the server.
5. The button got `jsaction="click:;"`: **event replay**. A click before Angular has hydrated is recorded by a tiny inline script (the "event-dispatch contract", present) and replayed after hydration, so early clicks aren't lost. `withIncrementalHydration()` turns it on; for normal hydration use `withEventReplay()`.

**Hydration mismatch (NG0500 family, from memory, not run on the box):** if the client renders different DOM than the server (e.g. `new Date()`, `Math.random()`, `window.innerWidth`, direct DOM manipulation, invalid HTML like `<div>` inside `<p>` that the browser "fixes"), hydration errors in dev mode. Fix the cause; as a last resort mark a component with `ngSkipHydration`.

## 4. PWA and the service worker
> **In one line:** a **service worker** is a script the browser runs in the background that sits between your app and the network: it can cache files and API responses, serve them offline, and update the app in the background; Angular's service worker is configured by `ngsw-config.json`.
>
> **Picture:** a ship's store room: when the ship is out of signal (offline), the crew still has supplies (cached files); when back in port, the store room is restocked (update).

What `ng add @angular/pwa` created (real): `ngsw-config.json`, a web manifest, icons, and `provideServiceWorker('ngsw-worker.js', { enabled: !isDevMode(), registrationStrategy: 'registerWhenStable:30000' })` in `app.config.ts`. I added two `dataGroups` for the API (real file):

```json
{
  "$schema": "./node_modules/@angular/service-worker/config/schema.json",
  "index": "/index.html",
  "assetGroups": [
    {
      "name": "app",
      "installMode": "prefetch",
      "resources": {
        "files": [
          "/favicon.ico",
          "/index.csr.html",
          "/index.html",
          "/manifest.webmanifest",
          "/*.css",
          "/*.js"
        ]
      }
    },
    {
      "name": "assets",
      "installMode": "lazy",
      "updateMode": "prefetch",
      "resources": {
        "files": [
          "/**/*.(svg|cur|jpg|jpeg|png|apng|webp|avif|gif|otf|ttf|woff|woff2)"
        ]
      }
    }
  ],
  "dataGroups": [
    {
      "name": "vessel-api",
      "urls": [
        "/api/vessels/**"
      ],
      "cacheConfig": {
        "strategy": "freshness",
        "maxSize": 100,
        "maxAge": "1h",
        "timeout": "3s"
      }
    },
    {
      "name": "port-codes",
      "urls": [
        "/api/ports"
      ],
      "cacheConfig": {
        "strategy": "performance",
        "maxSize": 1,
        "maxAge": "7d"
      }
    }
  ]
}
```

The build turned it into `ngsw.json` (real, shortened by a script):

```text
$ ngsw.json (generated at build time; shortened)
configVersion: 1
assetGroup 'app': installMode=prefetch, updateMode=prefetch, urls=9 -> ['/chunk-ByKfGDgY.js', '/chunk-BzvebNVF.js', '/chunk-ChoKaa3C.js', '/favicon.ico'] ...
assetGroup 'assets': installMode=lazy, updateMode=prefetch, urls=8 -> ['/icons/icon-128x128.png', '/icons/icon-144x144.png', '/icons/icon-152x152.png', '/icons/icon-192x192.png'] ...
dataGroup {"name": "vessel-api", "patterns": ["\\/api\\/vessels\\/.*"], "strategy": "freshness", "maxSize": 100, "maxAge": 3600000, "timeoutMs": 3000, "cacheQueryOptions": {"ignoreVary": true}, "version": 1}
dataGroup {"name": "port-codes", "patterns": ["\\/api\\/ports"], "strategy": "performance", "maxSize": 1, "maxAge": 604800000, "cacheQueryOptions": {"ignoreVary": true}, "version": 1}
hashTable: 17 files, e.g.
   /chunk-ByKfGDgY.js 39138d4448129e35ea9616fdc3a5fd09c4a66ded
   /chunk-BzvebNVF.js d1642a8b55fdd1bf4e4bf81f8a9ee50b702637c7
   /chunk-ChoKaa3C.js 685b0fb8e99371b201a015d6d4654ce7e5cf7d7a
navigationUrls: [{'positive': True, 'regex': '^\\/.*$'}, {'positive': False, 'regex': '^\\/(?:.+\\/)?[^/]*\\.[^/]*$'}, {'positive': False, 'regex': '^\\/(?:.+\\/)?[^/]*__[^/]*$'}] ...
```

**What it means:**
- **assetGroups** (app files): `prefetch` = download all at install (the app shell works offline); `lazy` = cache when first used (icons).
- **hashTable**: a SHA-1 per file. On each visit the service worker checks `ngsw.json`; if a hash changed, a **new version** is downloaded in the background and activated on the next load (or when you call `SwUpdate.activateUpdate()`).
- **dataGroups** (API calls): `freshness` = network first, cache if the network fails or takes over `timeout` (3 s); use it for vessel positions. `performance` = cache first until `maxAge` (7 days here); use it for port codes that rarely change. **Never** cache user-specific or sensitive data unless you mean to.
- **navigationUrls**: which URLs are app routes (served `index.html` offline) vs files.

**Updates (from memory, not run on the box):**
```ts
const sw = inject(SwUpdate);
sw.versionUpdates.pipe(filter((e): e is VersionReadyEvent => e.type === 'VERSION_READY'))
  .subscribe(() => { if (confirm('A new version is available. Reload?')) document.location.reload(); });
sw.unrecoverable.subscribe(() => document.location.reload());   // the cached version is broken
```
Gotchas: service workers need **HTTPS** (localhost is allowed); they are disabled in dev mode; a bad `ngsw` config can keep users on an old version for a long time (deploy `safety-worker.js` to remove it, it's in the build output above); testing needs `http-server` on the production build, not `ng serve`.

## 5. Real time: WebSockets and SSE (real)
> **In one line:** **WebSocket** is a two-way channel kept open (chat, live collaboration); **SSE** (Server-Sent Events) is one-way server-to-browser over plain HTTP with built-in reconnect (live vessel positions, job progress, notifications); **polling** is asking every N seconds (simplest, fine for slow data).
>
> **Picture:** WebSocket = a phone call (both talk); SSE = a radio station (you listen; if the signal drops, the radio re-tunes itself); polling = calling every 5 minutes to ask "anything new?".

```ts
// NODEFLAGS: --experimental-eventsource --no-warnings
import { Injectable, Component, inject, DestroyRef, provideZonelessChangeDetection } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { TestBed } from '@angular/core/testing';
import { platformServerTesting, ServerTestingModule } from '@angular/platform-server/testing';
import { webSocket, WebSocketSubject } from 'rxjs/webSocket';
import { Observable, retry, timer, take, scan, toArray, firstValueFrom, map } from 'rxjs';
import { createServer } from 'node:http';

type Position = { vessel: string; seq: number; conn?: number };

@Injectable({ providedIn: 'root' })
export class VesselSocket {
  private url = `ws://127.0.0.1:${port}/ws`;                   // in a browser: `wss://${location.host}/ws`
  // WebSocket: two-way. webSocket() returns a Subject: next() sends, subscribe() receives.
  positions(vessel: string): Observable<Position> {
    return new Observable<Position>((sub) => {
      const ws: WebSocketSubject<any> = webSocket({ url: this.url,
        openObserver: { next: () => log.push('WS client: open, sending subscribe') } });
      ws.next({ type: 'subscribe', vessel });                  // queued until the socket is open
      return ws.subscribe(sub);                                 // unsubscribe -> socket closed
    }).pipe(
      // the server dropped us: reconnect with backoff (50, 100, 200 ms...), and resubscribe (a new Observable run)
      retry({ count: 5, delay: (_e, n) => { log.push(`WS client: connection lost, retry #${n} in ${50 * 2 ** (n - 1)} ms`); return timer(50 * 2 ** (n - 1)); }, resetOnSuccess: true }),
    );
  }
}

@Injectable({ providedIn: 'root' })
export class VesselEvents {
  // SSE: one-way server -> browser over plain HTTP. EventSource reconnects by itself and sends Last-Event-ID.
  stream(): Observable<Position> {
    return new Observable<Position>((sub) => {
      const es = new EventSource(`http://127.0.0.1:${port}/api/events`);   // browser: relative URL, cookies sent
      es.addEventListener('position', (e) => sub.next(JSON.parse((e as MessageEvent).data)));
      es.onerror = () => log.push(`SSE client: error, readyState=${es.readyState} (0 = reconnecting, 2 = closed)`);
      return () => { es.close(); log.push('SSE client: closed by unsubscribe'); };     // otherwise it reconnects forever
    });
  }
}

@Component({ selector: 'live-panel', template: `last WS seq: {{ ws()?.seq ?? '-' }}` })
class LivePanel {
  ws = toSignal(inject(VesselSocket).positions('ESSEX'));       // toSignal unsubscribes when the component is destroyed
}

TestBed.configureTestingModule({ providers: [provideZonelessChangeDetection()] });
const sock = TestBed.inject(VesselSocket), events = TestBed.inject(VesselEvents);

console.log('== WebSocket with reconnect (take 4 messages) ==');
const wsMsgs = await firstValueFrom(sock.positions('ESSEX').pipe(take(4), toArray()));
await new Promise((r) => setTimeout(r, 30));
console.log(log.splice(0).join('\n'));
console.log('received:', wsMsgs.map((m) => `seq ${m.seq} (conn ${m.conn})`).join(', '));

console.log('\n== SSE with automatic reconnect + Last-Event-ID (take 4 events) ==');
const sseMsgs = await firstValueFrom(events.stream().pipe(take(4), toArray()));
await new Promise((r) => setTimeout(r, 30));
console.log(log.splice(0).join('\n'));
console.log('received:', sseMsgs.map((m) => `seq ${m.seq} (conn ${m.conn})`).join(', '), sseMsgs.every((m, i) => m.seq === i + 1) ? '-> seq 1..4, no gap, no duplicate' : '-> GAP or DUPLICATE');

console.log('\n== toSignal in a component: destroying the component closes the socket ==');
const f = TestBed.createComponent(LivePanel);
await new Promise((r) => setTimeout(r, 80)); await f.whenStable();
console.log('rendered:', f.nativeElement.textContent);
f.destroy(); await new Promise((r) => setTimeout(r, 50));
console.log('open WS connections on the server after destroy:', [...wss.clients].filter((c) => c.readyState === 1).length);
wss.close(); http.close(); http.closeAllConnections();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
== WebSocket with reconnect (take 4 messages) ==
WS server: connection #1
WS client: open, sending subscribe
WS server: got {"type":"subscribe","vessel":"ESSEX"}
WS client: connection lost, retry #1 in 50 ms
WS server: connection #2
WS client: open, sending subscribe
WS server: got {"type":"subscribe","vessel":"ESSEX"}
received: seq 1 (conn 1), seq 2 (conn 1), seq 1 (conn 2), seq 2 (conn 2)

== SSE with automatic reconnect + Last-Event-ID (take 4 events) ==
SSE server: connection #1, Last-Event-ID header = (none)
SSE client: error, readyState=0 (0 = reconnecting, 2 = closed)
SSE server: connection #1 closed
SSE server: connection #2, Last-Event-ID header = 1
SSE client: closed by unsubscribe
SSE server: connection #2 closed
received: seq 1 (conn 1), seq 2 (conn 2), seq 3 (conn 2), seq 4 (conn 2) -> seq 1..4, no gap, no duplicate

== toSignal in a component: destroying the component closes the socket ==
rendered: last WS seq: 5
open WS connections on the server after destroy: 0
```

**Dry run:**
1. **WebSocket:** `webSocket()` gives a `WebSocketSubject`: `next()` sends (queued until open), `subscribe()` receives. The server dropped connection #1 after 2 messages; `retry` with a delay **reconnected** and, because the whole Observable re-ran, **re-sent the subscribe message** (a classic bug: reconnecting without resubscribing). Messages from connection 2 start again at seq 1: a WebSocket doesn't resume by itself; if you can't lose messages, add sequence numbers and ask the server for "everything after seq N".
2. **SSE:** the server sent `retry: 50` and events with `id:`. When connection #1 dropped, `EventSource` reported `readyState=0` (reconnecting) and reconnected **by itself**, sending the header **`Last-Event-ID: 1`**. Notice: event 2 of connection 1 was lost (written right before the drop), but the server resumed from id 1, so seq 2 arrived again on connection 2: **no gap, no duplicate**. That's why SSE events should carry an `id`.
3. **Unsubscribe closes:** without `es.close()` in the teardown, `EventSource` reconnects forever (leaks after the component is gone).
4. **`toSignal`** in a component: destroying the component unsubscribed, which closed the socket (server: 0 open connections). The `last WS seq` number depends on timing (4 or 5 across my runs).

**Angular-specific notes:**
- `HttpClient` can't do SSE or WebSockets; use `EventSource`/`webSocket()` wrapped in a service returning Observables, as above. Wrap in `isPlatformBrowser` checks (no sockets during SSR).
- `EventSource` can't send an `Authorization` header: use cookie auth on the same origin, or a short-lived token in the URL (logged by proxies, so avoid), or a fetch-based SSE client (`@microsoft/fetch-event-source`).
- Zone apps: socket callbacks trigger change detection on every message; with signals/zoneless it's fine; for very chatty streams batch with `bufferTime(250)` or `auditTime`.

**Spring side (from memory, not run on the box):**
```java
@GetMapping(path = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public SseEmitter events(@RequestHeader(name = "Last-Event-ID", required = false) Long lastId) {
    SseEmitter emitter = new SseEmitter(0L);                       // no timeout; proxies may still cut it
    positions.since(lastId).forEach(p -> send(emitter, p));       // resume
    registry.add(emitter); emitter.onCompletion(() -> registry.remove(emitter));
    return emitter;
}
// send: emitter.send(SseEmitter.event().id(String.valueOf(p.seq())).name("position").data(p));
// WebFlux alternative: Flux<ServerSentEvent<Position>>; WebSocket: spring-websocket + STOMP (@MessageMapping, SimpMessagingTemplate)
```
Behind Nginx: `proxy_buffering off;` and a long `proxy_read_timeout` for SSE; `Upgrade`/`Connection` headers for WebSockets. Multiple app instances: fan out via Redis/Kafka pub-sub so every instance can push to its own clients.

## 6. i18n: built-in (`@angular/localize`) and runtime alternatives (real)
> **In one line:** mark text with `i18n` in templates and `$localize` in code, extract it to translation files with `ng extract-i18n`, translate, and either **build one app per language** (the default, fastest) or **load translations at runtime** before the app starts; numbers, dates and currencies follow `LOCALE_ID`.

### 6a. Locale-aware formatting (real)
**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
en-US  -> ₹1,234,567.50 | 10,000,000 | Dec 9, 2026, 9:15:00 AM
en-IN  -> ₹12,34,567.50 | 1,00,00,000 | 9 Dec 2026, 9:15:00 am
de     -> 1.234.567,50 ₹ | 10.000.000 | 09.12.2026, 09:15:00
ta     -> ₹12,34,567.50 | 1,00,00,000 | 9 டிச., 2026, 9:15:00 AM
ar     -> ‏1,234,567.50 ₹ | 10,000,000 | 09‏/12‏/2026، 9:15:00 ص

source language (no translations loaded):
  Vessels in port / No vessels waiting / Status: at the berth / placeholder="Search vessel"
  Vessels in port / One vessel waiting / Status: at anchor / placeholder="Search vessel"
  Vessels in port / 7 vessels waiting / Status: unknown / placeholder="Search vessel"

after loadTranslations, the component that was ALREADY rendered once:
  Vessels in port / No vessels waiting / Status: at the berth / placeholder="Search vessel"
  Vessels in port / One vessel waiting / Status: at anchor / placeholder="Search vessel"
  Vessels in port / 7 vessels waiting / Status: unknown / placeholder="Search vessel"

after loadTranslations, a component rendered for the first time now:
  Schiffe im Hafen / Keine Schiffe warten / Status: am Liegeplatz / placeholder="Schiff suchen"
  Schiffe im Hafen / Ein Schiff warten / Status: vor Anker / placeholder="Schiff suchen"
  Schiffe im Hafen / 7 Schiffe warten / Status: unbekannt / placeholder="Schiff suchen"

$localize directly in code: Buchung BKG-9001 gespeichert
after clearTranslations:   Booking BKG-9001 saved
```

The first five lines are the `currency`/`number`/`date` pipes under five `LOCALE_ID`s: **en-IN and ta group by lakh/crore** (`12,34,567.50`, `1,00,00,000`), German swaps `.` and `,` and puts `₹` after the number, Arabic adds right-to-left marks (`‏`) and its own separators. Users in Chennai expect lakh grouping: use `en-IN`, not `en-US`. (Locales must be registered with `registerLocaleData`, or come from the build's `localize` setting.)

### 6b. Marking and extracting text
The component (same template as in the test above, real file in the CLI project):

```ts
import { Component, signal } from '@angular/core';
@Component({ selector: 'app-vessel-summary', template: `
  <h3 i18n="Page title@@vesselsTitle">Vessels in port</h3>
  <p i18n="@@vesselCount">{count(), plural, =0 {No vessels} =1 {One vessel} other {{{ count() }} vessels}} waiting</p>
  <p i18n="@@status">Status: {status(), select, berthed {at the berth} anchored {at anchor} other {unknown}}</p>
  <input i18n-placeholder="@@searchPh" placeholder="Search vessel" />` })
export class VesselSummary { count = signal(0); status = signal('berthed'); }
```

Real `ng extract-i18n --format=json`:

```json
{
  "locale": "en-US",
  "translations": {
    "vesselsTitle": "Vessels in port",
    "8272051682274162992": "{VAR_PLURAL, plural, =0 {No vessels} =1 {One vessel} other {{INTERPOLATION} vessels}}",
    "vesselCount": "{$ICU} waiting",
    "status": "Status: {$ICU}",
    "1970153700560166148": "{VAR_SELECT, select, berthed {at the berth} anchored {at anchor} other {unknown}}",
    "searchPh": "Search vessel"
  }
}
```

Real XLIFF 1.2 (default format, beginning):

```xml
<?xml version="1.0" encoding="UTF-8" ?>
<xliff version="1.2" xmlns="urn:oasis:names:tc:xliff:document:1.2">
  <file source-language="en-US" datatype="plaintext" original="ng2.template">
    <body>
      <trans-unit id="vesselsTitle" datatype="html">
        <source>Vessels in port</source>
        <context-group purpose="location">
          <context context-type="sourcefile">src/app/vessel-summary.ts</context>
          <context context-type="linenumber">3,4</context>
        </context-group>
        <note priority="1" from="description">Page title</note>
      </trans-unit>
      <trans-unit id="8272051682274162992" datatype="html">
        <source>{VAR_PLURAL, plural, =0 {No vessels} =1 {One vessel} other {<x id="INTERPOLATION"/> vessels}}</source>
        <context-group purpose="location">
          <context context-type="sourcefile">src/app/vessel-summary.ts</context>
          <context context-type="linenumber">4,5</context>
        </context-group>
      </trans-unit>
      <trans-unit id="vesselCount" datatype="html">
        <source><x id="ICU" equiv-text="{count(), plural, =0 {No vessels} =1 {One vessel} other {{{ count() }} vessels}}" xid="6799620944646149686"/> waiting</source>
        <context-group purpose="location">
          <context context-type="sourcefile">src/app/vessel-summary.ts</context>
          <context context-type="linenumber">4,5</context>
        </context-group>
      </trans-unit>
      <trans-unit id="status" datatype="html">
        <source>Status: <x id="ICU" equiv-text="{status(), select, berthed {at the berth} anchored {at anchor} other {unknown}}" xid="1970153700560166148"/></source>
        <context-group purpose="location">
          <context context-type="sourcefile">src/app/vessel-summary.ts</context>
          <context context-type="linenumber">5,6</context>
        </context-group>
      </trans-unit>
      <trans-unit id="1970153700560166148" datatype="html">
        <source>{VAR_SELECT, select, berthed {at the berth} anchored {at anchor} other {unknown}}</source>
        <context-group purpose="location">
          <context context-type="sourcefile">src/app/vessel-summary.ts</context>
          <context context-type="linenumber">5,6</context>
        </context-group>
      </trans-unit>
      <trans-unit id="searchPh" datatype="html">
        <source>Search vessel</source>
        <context-group purpose="location">
          <context context-type="sourcefile">src/app/vessel-summary.ts</context>
          <context context-type="linenumber">6,7</context>
        </context-group>
      </trans-unit>
    </body>
  </file>
</xliff>
```

**Notes:** `@@vesselsTitle` is a **custom id** (stable even if the English text changes; otherwise the id is a hash of the text and **changes when the text changes**, losing the translation). `Page title` is the description for translators. ICU expressions (`plural`, `select`) become **separate messages** with hash ids, referenced as `{$ICU}` from the outer text.

### 6c. The runtime result (code at the end of the test above)
In the `c_i18n` output: after `loadTranslations`, the component that had **already rendered once stayed English**, while a component rendered for the first time was German. Angular evaluates a component's translated strings once, when its template is first created, and caches them. That's why runtime translations must be loaded **before bootstrap** (in `main.ts`: `await fetch('/assets/i18n/de.json')` -> `loadTranslations(...)` -> then `bootstrapApplication`), and why switching language at runtime with the built-in i18n means a page reload.

**Translator gotcha visible in the output:** `Ein Schiff warten` is wrong German (singular needs `wartet`). Put the verb **inside** each ICU branch (`=1 {One vessel waiting} other {{{n}} vessels waiting}`) so translators can make it agree.

**Build-time vs runtime:**
| | `@angular/localize` build-time | runtime libraries (Transloco, ngx-translate) |
|---|---|---|
| How | one build per locale (`ng build --localize` -> `dist/browser/de/`, `/ta/`) | one build, JSON loaded at runtime |
| Switch language | reload / different URL | instantly, no reload |
| Speed | fastest (strings inlined at build) | small runtime cost |
| Fits | public sites, SEO per language | apps where users switch language often |
(Table from memory; the `--localize` multi-build was not run on the box.)

## 7. The Ivy compiler (real compiled output)
> **In one line:** Ivy (Angular's compiler and runtime since v9) turns each component's decorator and template into **static properties on the class** (`ɵcmp`, `ɵfac`) containing a template **function** made of small instructions; only the instructions you use end up in the bundle (tree-shakable), and each component compiles on its own (locality).

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
--- compiled output (ngc, AOT; only the PURE comments removed) ---
static ɵfac = function VesselBadge_Factory(__ngFactoryType__) { return new (__ngFactoryType__ || VesselBadge)(); };
    static ɵcmp = i0.ɵɵdefineComponent({ type: VesselBadge, selectors: [["vessel-badge"]], inputs: { name: [1, "name"], teu: [1, "teu"], late: [1, "late"] }, outputs: { picked: "picked" }, decls: 2, vars: 4, consts: [[1, "badge", 3, "click"]], template: function VesselBadge_Template(rf, ctx) { if (rf & 1) {
            i0.ɵɵdomElementStart(0, "span", 0);
            i0.ɵɵdomListener("click", function VesselBadge_Template_span_click_0_listener() { return ctx.picked.emit(ctx.name()); });
            i0.ɵɵtext(1);
            i0.ɵɵdomElementEnd();
        } if (rf & 2) {
            i0.ɵɵclassProp("late", ctx.late());
            i0.ɵɵadvance();
            i0.ɵɵtextInterpolate2("", ctx.name(), " (", ctx.teu(), " TEU)");
        } }, encapsulation: 2 });
}

--- runtime: VesselBadge.ɵcmp ---
selectors: [["vessel-badge"]] | decls: 2 | vars: 4 | inputs: ["name","teu","late"] | outputs: {"picked":"picked"} | onPush: true | template is a function: true

rendered: <span class="badge">ESSEX (9500 TEU)</span>
late=true: <span class="badge late">ESSEX (9500 TEU)</span>
```

**Reading the real output:**
- `ɵfac`: a factory that creates the class (DI arguments would be `ɵɵdirectiveInject(...)` calls here; this class has none).
- `ɵcmp = ɵɵdefineComponent({...})`: everything the runtime needs: selector, inputs (`[1, "name"]`: the `1` flag marks a **signal input**), outputs, `decls: 2` (two template nodes: the span and the text), `vars: 4` (binding slots), `consts` (static attributes: `class="badge"`, and a marker for the listener).
- The template **function** runs with `rf & 1` (**create**: build DOM, attach listeners, once) and `rf & 2` (**update**: only the bindings, on every check). `ɵɵadvance()` moves to the next node; `ɵɵtextInterpolate2` updates the text only if a value changed. The `dom...` instructions are a faster path the compiler picks when no directives can match the element.
- `onPush: true` at runtime: OnPush is the v22 default (R18).
- **Why it matters to you:** this is why AOT errors appear at build time (R28), why unused features cost nothing, why libraries ship "partially compiled" code (the `ɵɵngDeclare...` format finished by the app's build, which R25 tripped over in node), and why `ng-template`/structural directives are just "embedded view" instructions.

**View Engine** (the pre-Ivy compiler) is gone since v13; old libraries that relied on it don't work.

## 8. CLI builders and schematics (real custom schematic)
> **In one line:** a **schematic** is a code generator that edits a virtual copy of your project (`ng generate`, `ng add`, `ng update` migrations); a **builder** is the code behind an `ng build`/`ng test`/`ng serve` target in `angular.json`.
>
> **Picture:** a schematic is a template-based form filler for code (fill in the name, get five correct files and a route); a builder is the machine on the production line that a target runs.

A team schematic that generates a DMS feature (page + API service + spec) and registers a lazy route:

```js
// A schematic = a function (options) => Rule. A Rule = (tree, context) => tree. The Tree is a virtual file system:
// nothing touches the disk until every rule succeeded (so a failing schematic leaves no half-written files).
const { apply, url, applyTemplates, move, mergeWith, chain, SchematicsException } = require('@angular-devkit/schematics');
const { strings } = require('@angular-devkit/core');

function addRoute(options) {
  return (tree, context) => {
    const file = `${options.path}/app.routes.ts`;
    const src = tree.readText(file);
    const d = strings.dasherize(options.name), c = strings.classify(options.name);
    if (src.includes(`path: '${d}'`)) throw new SchematicsException(`Route '${d}' already exists in ${file}`);
    const route = `  { path: '${d}', loadComponent: () => import('./${d}/${d}.page').then((m) => m.${c}Page) },\n`;
    const at = src.lastIndexOf('];');                       // simple text edit; real schematics use the TS AST
    tree.overwrite(file, src.slice(0, at) + route + src.slice(at));
    context.logger.info(`added lazy route '${d}'`);
    return tree;
  };
}

exports.feature = (options) => chain([
  addRoute(options),                                        // checks first: fails cleanly if the feature exists
  mergeWith(apply(url('./files'), [applyTemplates({ ...strings, ...options }), move(options.path)])),  // applyTemplates also strips .template
]);
```

```ts
import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';

@Injectable({ providedIn: 'root' })
export class <%= classify(name) %>Api {
  private http = inject(HttpClient);
  list() { return this.http.get<unknown[]>('<%= api %>/<%= dasherize(name) %>'); }
}
```

Real runs (in the CLI project):

```text
$ npx schematics ../schem/collection.json:feature port-calls --api=/api/v1 --dry-run
Debug mode enabled by default for local collections.
    added lazy route 'port-calls'
CREATE src/app/port-calls/port-calls.api.ts (275 bytes)
CREATE src/app/port-calls/port-calls.page.spec.ts (485 bytes)
CREATE src/app/port-calls/port-calls.page.ts (248 bytes)
UPDATE src/app/app.routes.ts (531 bytes)
Dry run enabled. No files written to disk.
exit 0

$ npx schematics ../schem/collection.json:feature port-calls --api=/api/v1 --dry-run=false
Debug mode enabled by default for local collections.
    added lazy route 'port-calls'
CREATE src/app/port-calls/port-calls.api.ts (275 bytes)
CREATE src/app/port-calls/port-calls.page.spec.ts (485 bytes)
CREATE src/app/port-calls/port-calls.page.ts (248 bytes)
UPDATE src/app/app.routes.ts (531 bytes)
exit 0

$ (run it again)
Debug mode enabled by default for local collections.
An error occured:
Error: Route 'port-calls' already exists in src/app/app.routes.ts
   (stack trace lines removed)
exit 1
```

**What the runs show:**
1. Dry run first: shows CREATE/UPDATE and writes nothing. Local collections default to debug/dry-run in the schematics CLI; `--dry-run=false` writes.
2. The **Tree** is virtual: all rules run, and only if all succeed does anything hit the disk. The second run threw in `addRoute`, so **no file was written**.
3. Generated code is real: `/api/v1/port-calls`, `PortCallsPage`, and after generating, the real `ng test` ran **11 tests, all passed** (the generated spec included) and `ng build` produced a `port-calls-page` lazy chunk.
4. **Fix made after the first run:** I first used `template()`, which kept the `.template` suffix (it created `port-calls.api.ts.template`); `applyTemplates()` renders and strips the suffix. The first-try output, for honesty:

```text
$ npx schematics ../schem/collection.json:feature port-calls --api=/api/v1 --dry-run
Debug mode enabled by default for local collections.
    added lazy route 'port-calls'
CREATE src/app/port-calls/port-calls.api.ts.template (275 bytes)
CREATE src/app/port-calls/port-calls.page.spec.ts.template (485 bytes)
CREATE src/app/port-calls/port-calls.page.ts.template (248 bytes)
UPDATE src/app/app.routes.ts (531 bytes)
Dry run enabled. No files written to disk.
exit 0

$ npx schematics ../schem/collection.json:feature port-calls --api=/api/v1 --dry-run=false
Debug mode enabled by default for local collections.
    added lazy route 'port-calls'
CREATE src/app/port-calls/port-calls.api.ts.template (275 bytes)
CREATE src/app/port-calls/port-calls.page.spec.ts.template (485 bytes)
CREATE src/app/port-calls/port-calls.page.ts.template (248 bytes)
UPDATE src/app/app.routes.ts (531 bytes)
exit 0

$ (run it again)
Debug mode enabled by default for local collections.
An error occured:
Error: A merge conflicted on path "/src/app/port-calls/port-calls.api.ts.template".
    at /tmp/rr/node_modules/@angular-devkit/schematics/src/tree/host-tree.js:146:35
    at Array.forEach (<anonymous>)
    at HostTree.merge (/tmp/rr/node_modules/@angular-devkit/schematics/src/tree/host-tree.js:135:23)
    at /tmp/rr/node_modules/@angular-devkit/schematics/src/rules/base.js:74:98
    at /tmp/rr/node_modules/rxjs/dist/cjs/internal/operators/map.js:10:37
    at OperatorSubscriber._this._next (/tmp/rr/node_modules/rxjs/dist/cjs/internal/operators/OperatorSubscriber.js:33:21)
    at Subscriber.next (/tmp/rr/node_modules/rxjs/dist/cjs/internal/Subscriber.js:51:18)
    at /tmp/rr/node_modules/rxjs/dist/cjs/internal/observable/innerFrom.js:120:28
    at process.processTicksAndRejections (node:internal/process/task_queues:104:5)
exit 1
```

(That first try's second run also failed, but only because the leftover files collided: "A merge conflicted". I then moved `addRoute` first so the error message says what's wrong.)

**In real projects (from memory, not run on the box):** publish schematics in an npm package (`"schematics": "./collection.json"` in `package.json`) and run `ng g @dms/schematics:feature port-calls`; set it as the default collection in `angular.json`; use `ng update` **migrations** (schematics too) to move teams to new APIs; edit TypeScript with the AST (`@schematics/angular/utility`) instead of string slicing. Angular's own migrations: `ng generate @angular/core:control-flow`, `:signal-inputs`, `:inject`, `:standalone`.

**Builders (from memory, not run on the box):** `@angular/build:application` (esbuild, browser + server), `@angular/build:dev-server` (Vite-based), `@angular/build:unit-test` (Vitest, R28), `@angular/build:extract-i18n`. A custom builder is `createBuilder((options, context) => ({ success: true }))` from `@angular-devkit/architect`, registered in a `builders.json`, used as `"builder": "@dms/builders:deploy"` in `angular.json`, e.g. to upload `dist/` to S3 after a build.

## 9. Common mistakes
1. Touching `window`, `document`, `localStorage` during SSR (practice P1: real crash). Use `afterNextRender` or `isPlatformBrowser`.
2. Caching user-specific HTML (SSG/CDN) or rendering secrets into transfer state (it's visible in the page source).
3. Forgetting `allowedHosts` (real 400) or, worse, disabling the check with `*`.
4. Hydration mismatches from `Date`/random values or DOM manipulation.
5. A service worker caching API responses with personal data, or users stuck on an old version without an update prompt.
6. WebSocket reconnect without resubscribing (fixed in §5) or without backoff and jitter (practice P2): 5,000 clients reconnecting in the same second after a deploy.
7. SSE without `id` (no resume) or without `close()` (reconnects forever).
8. Loading runtime translations after the first render (real: the first component stayed English).
9. Text-hash i18n ids that change with every English edit; use custom ids for important text.
10. String-slicing schematics that break on unusual formatting; use the AST for anything beyond toy edits.

## 10. Interview questions
1. **SSR vs SSG vs CSR?** Per request / at build time / in the browser; Angular 22 chooses per route with `RenderMode`.
2. **What is hydration?** Reusing server HTML and attaching Angular instead of re-rendering; markers `ngh`, transfer state avoids double HTTP calls.
3. **Incremental hydration?** `@defer (hydrate on viewport|interaction|idle|...)` blocks stay static until triggered; JS loaded on demand; event replay for early clicks.
4. **How to avoid double HTTP calls with SSR?** HTTP transfer cache (on by default with `provideClientHydration`), `TransferState` for custom data.
5. **Why can't I use `localStorage` in a component constructor with SSR?** It doesn't exist on the server; use `afterNextRender`/`isPlatformBrowser`.
6. **What does the Angular service worker cache?** Asset groups (prefetch/lazy) and data groups (freshness/performance); versioned by `ngsw.json` hashes.
7. **WebSocket vs SSE vs polling?** Two-way / one-way with auto-reconnect and `Last-Event-ID` / simple periodic requests.
8. **How do you do i18n in Angular?** `i18n` attributes, `$localize`, `ng extract-i18n`, build per locale or load at runtime before bootstrap; ICU for plural/select; `LOCALE_ID` for formatting.
9. **What is Ivy?** The compiler/runtime that generates `ɵcmp`/`ɵfac` and template instruction functions; locality and tree-shaking.
10. **What is a schematic?** A generator/migration that transforms a virtual Tree, committed atomically; used by `ng generate`, `ng add`, `ng update`.
11. **What is a builder?** The implementation of an architect target (`ng build`, `ng test`).
12. **What is the SSRF risk in SSR?** Host header abuse making the server call internal URLs; Angular checks `allowedHosts`.

## 11. Scenario questions
1. **"Marketing wants Google to index vessel profile pages; the rest is a logged-in DMS."** -> Prerender the profile pages (`getPrerenderParams` from Spring), keep the app routes `Client`.
2. **"After enabling SSR, the dashboard calls `/api/summary` twice."** -> Transfer cache not active (missing `provideClientHydration`) or the request has auth headers / is POST; configure `withHttpTransferCacheOptions` or skip the call on the server.
3. **"Port agents on ships lose connection; they want to see the last documents offline."** -> PWA with `prefetch` app shell, `freshness` data group for the document list; never cache document contents with personal data without approval; update prompt.
4. **"Live berth updates for 2,000 users."** -> SSE from Spring (one-way), `id` per event for resume, Nginx `proxy_buffering off`, Redis/Kafka fan-out across instances, backoff with jitter in the client.
5. **"Customers in Germany see ₹ amounts with commas wrong."** -> `LOCALE_ID` per user, `formatCurrency` with the right currency (practice P3), no hand-made formatting.
6. **"Every new feature is created differently by each developer."** -> A team schematic (like §8) + Nx/ESLint boundaries (R27).

## 12. Fixes made after runs (honest log)
- SSR server: the first real `curl` got **400** from the SSRF host check; fixed with `NG_ALLOWED_HOSTS=localhost` (shown above).
- Schematic: `template()` left `.template` suffixes; switched to `applyTemplates()`; moved `addRoute` first for a clear error (both outputs shown).
- `b_realtime`: first compile failed with `TS7016` (no types for `ws`); installed `@types/ws`. The first run used the browser testing platform and crashed with `document is not defined`; switched to the server testing platform. Added `--no-warnings` to hide node's "EventSource is experimental" warning.
- `c_i18n`: my first runtime-translation attempt showed **no** German at all: I had loaded translations after the component's first render (the real caching behaviour now explained in §6c) and I hadn't included the ICU messages' hash ids; I took the ids from the real `ng extract-i18n` output and added a second component to show both cases.
- Practice P3: the German tests first failed because the space before `€`/`$` is a **no-break space** (U+00A0); the expected strings now use `\u00a0`. P1: `NG0912` id collision between two test components with the same selector; added a host attribute (same fix as R27).
- `a_ssr_hydration`: the API port is random per run; the script prints `PORT` instead, and `ng-version` is normalized.

## 13. Revision summary
- Render mode per route: `Prerender` (SSG), `Server` (SSR), `Client` (CSR); `getPrerenderParams` for parameterized routes (real: 3 routes prerendered; NEWSHIP fell back to SSR).
- `NG_ALLOWED_HOSTS`/`allowedHosts` or 400 (real).
- Hydration: `ngh` markers, `ng-state` transfer cache (real: 1 API call), `afterNextRender` browser-only, `@defer (hydrate on ...)`, event replay `jsaction` (real).
- PWA: `ngsw-config.json` -> `ngsw.json` with hashes; assetGroups prefetch/lazy; dataGroups freshness/performance (real); `SwUpdate` (memory).
- WebSocket: `webSocket()` + retry + resubscribe (real); SSE: auto-reconnect + `Last-Event-ID` (real); close on unsubscribe; `toSignal` cleans up (real).
- i18n: lakh grouping with `en-IN` (real), custom ids, ICU messages, extract (real), load translations **before** first render (real).
- Ivy: `ɵfac`, `ɵcmp`, create/update template function (real).
- Schematics: virtual Tree, atomic, dry run, `applyTemplates` (real); builders = targets.

Practice: [day-R29-practice.md](day-R29-practice.md).
