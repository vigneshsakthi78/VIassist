# Fullstack Roadmap Day R24: HttpClient with Spring Boot (Interceptors, JWT + Refresh, Errors, Retry, Cancel, Timeout, Progress, Caching, CORS/Proxy)

**Goal:** make Angular talk to your Spring Boot API the way a production app does: one place adds the token, one place refreshes it (only once, even when 10 requests fail together), one place turns every Spring error into one shape the screens understand, slow calls can be cancelled, flaky calls retry politely, big files show progress, and CORS never surprises you.

**Plan position:** Month 4, Angular day 9. Uses R19 (DI, `inject()`), R20/R21 (Observables, `switchMap`, `retry`, `shareReplay`, `catchError`, `finalize`) and R23 (mapping Spring 400 errors onto a form).

**How this note was verified:** a real **Spring Boot 4.2.0 app on Java 21** (`DmsApi`, ~230 lines: JWT access + rotating refresh tokens, a bearer filter, CORS config, paging, `@Valid`, multipart upload, a streamed report, a slow search and a flaky endpoint) ran on `localhost:8089` on the box. The Angular side used real `@angular/common/http` 22.3.2 (`HttpClient`, functional interceptors, the default fetch backend and `withXhr()`), compiled with `ngc` (strict) and run in node v24.22.1 inside `TestBed`. Unit tests used the real `HttpTestingController`. A hand model of retry-with-backoff was cross-checked against real RxJS `retry()` on 2,000 random cases (0 mismatches). Internals quoted in §1.2 were read from the installed `@angular/common` 22.3.2 source. **Not run:** a real browser (CORS is enforced by browsers, so CORS was checked with curl against the real Spring app instead), `ng serve` with a proxy file, and upload progress (explained in §8). Those parts say **from memory, not run on the box**. **Fixes after runs are disclosed in §13.**

---

## 1. HttpClient in one picture
> **In one line:** `HttpClient` builds a request object, passes it through a chain of interceptors (your middleware), and a backend (fetch by default in v22) sends it; you get back a **cold Observable**, so nothing is sent until someone subscribes.
>
> **Picture:** a courier office. You fill a parcel form (`HttpRequest`). The form goes past several desks (interceptors): one stamps the address, one attaches your ID badge, one writes the time. The last desk (backend) hands it to the truck (fetch). Nothing leaves the office until you sign the "send" box (`subscribe`).

**New terms:**
- **`HttpClient`**: the service you inject to make HTTP calls (`get`, `post`, `put`, `delete`, `patch`, `request`).
- **`HttpRequest`**: an **immutable** object describing one call (method, url, headers, params, body, context). To change it you `clone()` it.
- **Interceptor**: a function `(req, next) => Observable<HttpEvent>` that sits in the chain. It can change the request, change the response, retry, cache or fail fast. Like a Spring `OncePerRequestFilter` or `ClientHttpRequestInterceptor` on `RestTemplate`/`RestClient`.
- **Backend** (`HttpBackend`): the last link that really talks to the network. v22 default = `FetchBackend` (uses `fetch()`); `withXhr()` switches to `HttpXhrBackend` (uses `XMLHttpRequest`).
- **`HttpEvent`**: everything the chain can emit: `Sent`, `UploadProgress`, `ResponseHeader`, `DownloadProgress`, `Response` (the final `HttpResponse`). Normally you only see the body, because `HttpClient` filters to the final response.
- **Cold Observable**: does its work only when subscribed, once per subscriber (R20).

**v22 fact (read from the installed typings):** `provideHttpClient()` now uses **fetch by default**; `withFetch()` is marked `@deprecated` ("not required anymore. `FetchBackend` is the default"); `withXhr()` opts back into XHR; `withJsonpSupport()` is deprecated in 22.1. Older tutorials say "add `withFetch()` for SSR": that advice is now obsolete.

Setup in a real app (`app.config.ts`):

```ts
export const appConfig: ApplicationConfig = {
  providers: [
    provideHttpClient(withInterceptors([errorInterceptor, baseUrlInterceptor, authInterceptor, retryInterceptor])),
  ],
};
```

### 1.1 The basics, against the real Spring app

```ts
import { HttpClient, HttpErrorResponse, HttpParams, HttpHeaders, provideHttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { API, Page, Vessel, login, resetServer, serverStats } from './lib_api.js';
TestBed.configureTestingModule({ providers: [provideHttpClient()] });
const http = TestBed.inject(HttpClient); await resetServer(); const { accessToken } = await login();
const auth = new HttpHeaders({ Authorization: `Bearer ${accessToken}` });
// 1) HttpParams is IMMUTABLE: set() returns a NEW object
const p0 = new HttpParams(); p0.set('size', '2');
const p1 = new HttpParams().set('size', 2).set('flag', 'SG').append('page', 1);
console.log('ignored set() ->', JSON.stringify(p0.toString()), '| chained ->', p1.toString());
// 2) cold: building the request sends nothing; each subscribe sends one request
const req$ = http.get<Page<Vessel>>(`${API}/vessels`, { headers: auth, params: p1 });
console.log('after http.get() without subscribe, server saw:', (await serverStats()).calls['GET /api/vessels'] ?? 0, 'requests');
const page = await firstValueFrom(req$); await firstValueFrom(req$);
console.log('after 2 subscribes:', (await serverStats()).calls['GET /api/vessels'], 'requests | page', page.page, 'of', page.totalPages, '|', page.content.map((v) => v.name).join(', '));
// 3) observe: 'response' -> status + headers (only the CORS-exposed ones are readable in a browser)
const res = await firstValueFrom(http.get<Page<Vessel>>(`${API}/vessels`, { headers: auth.set('X-Request-Id', 'r-42'), observe: 'response' }));
console.log('observe response -> status', res.status, '| X-Total-Count', res.headers.get('X-Total-Count'), '| X-Request-Id', res.headers.get('X-Request-Id'), '| body size', res.body!.content.length);
// 4) errors are HttpErrorResponse with status + parsed JSON body
const fail = async (label: string, p: Promise<unknown>) => { try { await p; } catch (e) { const er = e as HttpErrorResponse;
  console.log(label.padEnd(18), 'status', er.status, '|', er.name, '| ok', er.ok, '| body', JSON.stringify(er.error), '| message:', er.message); } };
await fail('404 not found', firstValueFrom(http.get(`${API}/vessels/123`, { headers: auth })));
await fail('400 @Valid', firstValueFrom(http.post(`${API}/bookings`, { bookingNo: 'x', containers: 60, shipper: '' }, { headers: auth })));
await fail('401 no token', firstValueFrom(http.get(`${API}/vessels`)));
await fail('server down', firstValueFrom(http.get('http://localhost:8099/api/vessels')));
// 5) created + text response
const created = await firstValueFrom(http.post<{ id: number }>(`${API}/bookings`, { bookingNo: 'BKG-9', containers: 2, shipper: 'Acme' }, { headers: auth, observe: 'response' }));
console.log('POST ->', created.status, JSON.stringify(created.body));
const raw = await firstValueFrom(http.get(`${API}/vessels/9300003`, { headers: auth, responseType: 'text' }));
console.log("responseType 'text' ->", typeof raw, raw);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
ignored set() -> "" | chained -> size=2&flag=SG&page=1
after http.get() without subscribe, server saw: 0 requests
after 2 subscribes: 2 requests | page 1 of 6 | HMM ALGECIRAS 1, ESSEX 2
observe response -> status 200 | X-Total-Count 23 | X-Request-Id r-42 | body size 5
404 not found      status 404 | HttpErrorResponse | ok false | body {"status":404,"error":"vessel 123 not found"} | message: Http failure response for http://localhost:8089/api/vessels/123: 404 
400 @Valid         status 400 | HttpErrorResponse | ok false | body {"fieldErrors":[{"field":"bookingNo","message":"must look like BKG-123"},{"field":"containers","message":"must be less than or equal to 50"},{"field":"shipper","message":"must not be blank"}],"status":400,"error":"validation failed"} | message: Http failure response for http://localhost:8089/api/bookings: 400 
401 no token       status 401 | HttpErrorResponse | ok false | body {"status":401,"error":"token missing or expired"} | message: Http failure response for http://localhost:8089/api/vessels: 401 
server down        status 0 | HttpErrorResponse | ok false | body {} | message: Http failure response for http://localhost:8099/api/vessels: 0 undefined
POST -> 201 {"bookingNo":"BKG-9","id":501}
responseType 'text' -> string {"imo":"9300003","name":"MSC GULSUN 1","flag":"SG"}
```

**Dry run (what each line proves):**
1. `p0.set(...)` returned a new object that nobody kept, so `p0` is still empty: **`HttpParams` and `HttpHeaders` are immutable**. Always chain or reassign. `append` adds a second value for the same key; `set` replaces.
2. `http.get()` alone sent **0** requests. Two `firstValueFrom` calls sent **2**. Every subscribe = one more HTTP call. If a template has `@if (data$ | async)` and `{{ (data$ | async)?.length }}`, that's two calls (fix: one `async` with `as`, `toSignal`, or `shareReplay`).
3. `observe: 'response'` gives the whole `HttpResponse`: status, headers and body. Node can read every header, but **a browser only lets JS read headers that Spring lists in `exposedHeaders`** (that's why the Spring CORS config exposes `X-Total-Count` and `X-Request-Id`; see §11).
4. Every non-2xx becomes an `HttpErrorResponse` with `status`, `ok=false`, and `error` = **the parsed JSON body Spring sent**. Here the 400 carries our `@RestControllerAdvice` field list, the 404 the custom message.
5. **Server down = `status 0`**, `error` = the network error (printed as `{}`), message `... 0 undefined`. Status 0 also means "CORS blocked" or "request cancelled/timed out" in a browser: the browser hides the real reason from JS on purpose.
6. `observe:'response'` on the POST shows Spring's `201 Created`. `responseType: 'text'` returns the raw string (no JSON parse), useful for CSV or plain text endpoints.

**Typed responses are a promise, not a check:** `http.get<Vessel>()` only tells TypeScript what to *assume*. If Spring renames `imo` to `imoNumber`, nothing fails at runtime; you just get `undefined`. Validate at the boundary for important data (a small `isVessel()` guard or a schema library), or generate types from Spring's OpenAPI (`springdoc-openapi` + `openapi-generator`/`orval`).

### 1.2 How it works inside (read from the installed 22.3.2 source)
> **In one line:** the interceptors are folded right-to-left into one function, each runs inside an injection context (that's why `inject()` works in them), and the fetch backend turns unsubscribe into `AbortController.abort()`.

The chain is built once with `reduceRight` (real code, `_module-chunk.mjs`):

```js
this.chain = dedupedInterceptorFns.reduceRight(
  (nextSequencedFn, interceptorFn) => chainedInterceptorFn(nextSequencedFn, interceptorFn, this.injector),
  interceptorChainEndFn);
function chainedInterceptorFn(chainTailFn, interceptorFn, injector) {
  return (initialRequest, finalHandlerFn) => runInInjectionContext(injector, () =>
    interceptorFn(initialRequest, downstreamRequest => chainTailFn(downstreamRequest, finalHandlerFn)));
}
```

**Simple equivalent (what it means):**

```ts
// interceptors [A, B, C] become: A(req, r1 => B(r1, r2 => C(r2, r3 => backend(r3))))
function buildChain(fns: HttpInterceptorFn[], backend: (r: HttpRequest<unknown>) => Observable<HttpEvent<unknown>>) {
  return fns.reduceRight<(r: HttpRequest<unknown>) => Observable<HttpEvent<unknown>>>(
    (next, fn) => (req) => fn(req, next), backend);
}
```

So **the request goes A -> B -> C -> backend, and the response comes back C -> B -> A** (like Spring filters, or Russian dolls). The first interceptor in the array is the outermost: it sees the request first and the response (or error) last. Note `HTTP_INTERCEPTOR_FNS` has a default factory `[xsrfInterceptorFn]`: the XSRF interceptor is built in unless you add `withNoXsrfProtection()`.

The fetch backend, simplified from the real `FetchBackend.handle`:

```ts
handle(req) {
  return new Observable((observer) => {
    const aborter = new AbortController(); let done = false;
    this.doRequest(req, aborter.signal, observer);                      // fetch(url, { signal, ...init })
    const timeoutId = req.timeout ? setTimeout(() => aborter.abort(new DOMException('signal timed out', 'TimeoutError')), req.timeout) : undefined;
    return () => {                                                      // TEARDOWN = what unsubscribe runs
      clearTimeout(timeoutId);
      if (!done && !aborter.signal.aborted) aborter.abort();            // cancel the network call
    };
  });
}
```

**Cost:** building the chain is O(number of interceptors) once; each request walks it once, O(k) function calls, which is negligible next to a network round trip. Each `clone()` copies the request object (headers are copied lazily), so cloning 5 times per request is fine; cloning in a loop over 10,000 items is not.

## 2. Functional interceptors
> **In one line:** an interceptor is just a function; return `next(req)` to pass on, `next(req.clone({...}))` to change the request, pipe operators on the result to change the response, or return your own Observable to short-circuit.
>
> **Picture:** desks in the courier office again. Each desk may add a stamp (clone with a header), refuse the parcel (throw), hand back a parcel from the shelf without sending it (cache), or send it again if the truck broke down (retry).

**New terms:**
- **`HttpInterceptorFn`**: the type `(req: HttpRequest<unknown>, next: HttpHandlerFn) => Observable<HttpEvent<unknown>>`.
- **`HttpContextToken`**: a typed per-request flag that travels with the request but is **never sent** to the server (like a Spring `RequestAttribute`, not a header). Read with `req.context.get(TOKEN)`.
- **Class interceptor** (old style): `@Injectable() class X implements HttpInterceptor` + `{ provide: HTTP_INTERCEPTORS, useClass: X, multi: true }` + `withInterceptorsFromDi()`. Still works; the typings say DI-provided interceptors "may be phased out". Prefer functions.

```ts
import { HttpClient, HttpContext, HttpContextToken, HttpErrorResponse, HttpInterceptorFn, HttpResponse, provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { catchError, finalize, firstValueFrom, tap, throwError } from 'rxjs';
import { API, login, resetServer } from './lib_api.js';
const log: string[] = [];
@Injectable({ providedIn: 'root' }) class TokenStore { access = ''; }
export const SKIP_AUTH = new HttpContextToken<boolean>(() => false);           // per-request flag, default false
let seq = 0;
const baseUrl: HttpInterceptorFn = (req, next) => { log.push(`1 baseUrl  -> ${req.url}`); return next(req.url.startsWith('http') ? req : req.clone({ url: `${API}${req.url}` })); };
const requestId: HttpInterceptorFn = (req, next) => { const id = `r-${++seq}`; log.push(`2 reqId    -> ${id}`); return next(req.clone({ setHeaders: { 'X-Request-Id': id } })); };
const auth: HttpInterceptorFn = (req, next) => {
  if (req.context.get(SKIP_AUTH)) { log.push('3 auth     -> skipped (context)'); return next(req); }
  log.push('3 auth     -> Bearer added'); return next(req.clone({ setHeaders: { Authorization: `Bearer ${inject(TokenStore).access}` } }));
};
const timing: HttpInterceptorFn = (req, next) => {
  const t0 = performance.now(); log.push(`4 timing   -> start ${req.method} ${req.urlWithParams.replace(API, '')}`);
  return next(req).pipe(
    tap((ev) => { if (ev instanceof HttpResponse) log.push(`4 timing   <- ${ev.status} (header X-Request-Id=${ev.headers.get('X-Request-Id')})`); }),
    finalize(() => log.push(`4 timing   <- done in ${performance.now() - t0 < 2000 ? '<2s' : 'slow'}`)));
};
const errors: HttpInterceptorFn = (req, next) => next(req).pipe(catchError((e: HttpErrorResponse) => {
  log.push(`1 errors   <- caught ${e.status}, rethrow as a domain error`);
  return throwError(() => ({ code: e.status === 0 ? 'OFFLINE' : `HTTP_${e.status}`, message: e.error?.error ?? e.message }));
}));
TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([errors, baseUrl, requestId, auth, timing]), withNoXsrfProtection())] });
await resetServer(); TestBed.inject(TokenStore).access = (await login()).accessToken; const http = TestBed.inject(HttpClient);
log.push('=== GET /vessels?size=1');
await firstValueFrom(http.get('/vessels', { params: { size: 1 } }));
log.push('=== GET /vessels/42 (404)');
try { await firstValueFrom(http.get('/vessels/42')); } catch (e) { log.push(`component got: ${JSON.stringify(e)}`); }
log.push('=== POST /auth/login with SKIP_AUTH');
await firstValueFrom(http.post('/auth/login', { username: 'vicky', password: 'secret' }, { context: new HttpContext().set(SKIP_AUTH, true) }));
console.log(log.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
=== GET /vessels?size=1
1 baseUrl  -> /vessels
2 reqId    -> r-1
3 auth     -> Bearer added
4 timing   -> start GET /vessels?size=1
4 timing   <- 200 (header X-Request-Id=r-1)
4 timing   <- done in <2s
=== GET /vessels/42 (404)
1 baseUrl  -> /vessels/42
2 reqId    -> r-2
3 auth     -> Bearer added
4 timing   -> start GET /vessels/42
1 errors   <- caught 404, rethrow as a domain error
4 timing   <- done in <2s
component got: {"code":"HTTP_404","message":"vessel 42 not found"}
=== POST /auth/login with SKIP_AUTH
1 baseUrl  -> /auth/login
2 reqId    -> r-3
3 auth     -> skipped (context)
4 timing   -> start POST /auth/login
4 timing   <- 200 (header X-Request-Id=null)
4 timing   <- done in <2s
```

**Dry run:**
1. Order in `withInterceptors([errors, baseUrl, requestId, auth, timing])`. The log shows `baseUrl -> reqId -> auth -> timing` on the way out (numbers 1–4), and the response passes `timing` first (`<- 200`), so `timing` is closest to the network.
2. `baseUrl` turned `/vessels` into the full URL. Components never hard-code the host; change it once per environment.
3. `requestId` put `X-Request-Id: r-1` on the request. Spring echoed it back (`header X-Request-Id=r-1`). Put the same id in Spring's MDC (`MDC.put("requestId", ...)` in a filter) and you can follow one click from the browser to the Spring log line. That's a real support win for MACK-style tickets.
4. 404 case: the error travels back out: `timing`'s `finalize` still ran, and the outermost `errors` caught it and rethrew a **domain error** `{code:'HTTP_404', message}`. Components never see `HttpErrorResponse`.
5. `SKIP_AUTH` context: the auth interceptor saw the flag and didn't add a header. On the login response the server didn't send `X-Request-Id` back (`null`) because only `/vessels` echoes it.

**Gotchas:**
- `req.headers.set(...)` returns a new object and **doesn't change `req`**. Always `req.clone({ setHeaders: {...} })`.
- Interceptors run for **every** request, including ones to other hosts (a CDN, a maps API). Check the URL before attaching your token, or you leak your JWT to a third party.
- Use `inject()` at the top of the function body, not inside a later callback (like `catchError`): the injection context only exists while the interceptor function itself is running (R19, NG0203). The R24 tests call `inject(AuthService)` at the top for this reason.

## 3. JWT: attach the token, refresh it once
> **In one line:** an auth interceptor adds `Authorization: Bearer <access>`; when Spring says 401 because the access token expired, the interceptor gets a new one using the refresh token and repeats the request. **All parallel 401s must share one refresh**, or rotating refresh tokens break.
>
> **Picture:** a gym with day passes. Your pass expired; three friends arrive with the same expired pass. If all three run to the counter with the same renewal coupon, the counter accepts the first and tears up the coupon; the other two are thrown out. Smart version: one friend goes to the counter, the others wait, then all walk in with the new pass.

**New terms:**
- **Access token**: short-lived JWT (minutes) sent on every call. Spring verifies the signature and `exp` without a DB lookup.
- **Refresh token**: long-lived, opaque, sent **only** to `/auth/refresh` to get a new access token.
- **Rotation**: every refresh returns a new refresh token and **invalidates the old one**. Reuse of an old one = likely theft -> reject (the demo server does this with `refreshTokens.remove(...)`).
- **Single-flight** (also "request coalescing"): if an operation is already running, later callers join it instead of starting a new one.

The Spring side (real, from the demo app):

```java
@PostMapping("/auth/refresh")
Tokens refresh(@Valid @RequestBody RefreshRequest r, @RequestParam(defaultValue = "60") long ttl) throws InterruptedException {
  Thread.sleep(150);                                             // slow enough that parallel 401s overlap
  String user = refreshTokens.remove(r.refreshToken());          // rotation: a refresh token works once
  if (user == null) throw new ResponseStatusExceptionLike(HttpStatus.UNAUTHORIZED, "refresh token invalid");
  String next = UUID.randomUUID().toString(); refreshTokens.put(next, user);
  return new Tokens(jwt.issue(user, "USER", ttl), next, ttl);
}
```

The Angular side, the wrong way and the right way, both against the real server:

```ts
import { HttpBackend, HttpClient, HttpErrorResponse, HttpInterceptorFn, HttpRequest, provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, filter, finalize, firstValueFrom, forkJoin, map, shareReplay, switchMap, take, throwError, BehaviorSubject } from 'rxjs';
import { API, Tokens, Vessel, login, resetServer, serverStats, sleep } from './lib_api.js';

@Injectable({ providedIn: 'root' })
export class AuthService {
  access = ''; refresh = ''; loggedOut = false;
  private http = new HttpClient(inject(HttpBackend));                  // a client that SKIPS all interceptors (no loop on /refresh)
  private refreshing$: Observable<string> | null = null;               // the one in-flight refresh, shared by everyone
  set(t: Tokens) { this.access = t.accessToken; this.refresh = t.refreshToken; }
  /** Single-flight refresh: the first caller starts it, later callers join the same Observable. */
  refreshOnce(): Observable<string> {
    this.refreshing$ ??= this.http.post<Tokens>(`${API}/auth/refresh?ttl=60`, { refreshToken: this.refresh }).pipe(
      map((t) => { this.set(t); return t.accessToken; }),
      catchError((e) => { this.logout(); return throwError(() => e); }),
      finalize(() => (this.refreshing$ = null)),                        // next expiry starts a fresh refresh
      shareReplay({ bufferSize: 1, refCount: false }));                  // late joiners get the same new token
    return this.refreshing$;
  }
  logout() { this.loggedOut = true; this.access = ''; this.refresh = ''; }
}
const withToken = (req: HttpRequest<unknown>, token: string) => req.clone({ setHeaders: { Authorization: `Bearer ${token}` } });
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  if (req.url.includes('/auth/')) return next(req);
  return next(withToken(req, auth.access)).pipe(catchError((e: HttpErrorResponse) => {
    if (e.status !== 401 || auth.loggedOut) return throwError(() => e);
    return auth.refreshOnce().pipe(switchMap((fresh) => next(withToken(req, fresh))));   // retry ONCE with the new token
  }));
};
// The common WRONG version: every 401 starts its own refresh
@Injectable({ providedIn: 'root' }) class NaiveAuth { access = ''; refresh = ''; }
const naiveInterceptor: HttpInterceptorFn = (req, next) => {
  const a = inject(NaiveAuth); const raw = new HttpClient(inject(HttpBackend));
  return next(withToken(req, a.access)).pipe(catchError((e: HttpErrorResponse) => e.status !== 401 ? throwError(() => e) :
    raw.post<Tokens>(`${API}/auth/refresh`, { refreshToken: a.refresh }).pipe(switchMap((t) => { a.access = t.accessToken; a.refresh = t.refreshToken; return next(withToken(req, t.accessToken)); }))));
};
async function run(label: string, interceptor: HttpInterceptorFn, tokenHolder: () => { access: string; refresh: string }) {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([interceptor]), withNoXsrfProtection())] });
  await resetServer(); const t = await login(1); const h = tokenHolder(); h.access = t.accessToken; h.refresh = t.refreshToken;   // access token lives 1 s
  await sleep(1100);                                                                                                              // ...now it's expired
  const http = TestBed.inject(HttpClient);
  const results = await Promise.allSettled(['9300000', '9300001', '9300002'].map((imo) => firstValueFrom(http.get<Vessel>(`${API}/vessels/${imo}`))));
  const s = await serverStats();
  console.log(`--- ${label}`);
  console.log('results:', results.map((r) => (r.status === 'fulfilled' ? r.value.name : `FAILED ${(r.reason as HttpErrorResponse).status}`)).join(' | '));
  console.log('server calls:', JSON.stringify(s.calls)); console.log('server events:', JSON.stringify(s.events));
}
await run('naive: refresh per 401 (3 parallel requests, expired token, rotating refresh tokens)', naiveInterceptor, () => TestBed.inject(NaiveAuth));
await run('single-flight refresh', authInterceptor, () => TestBed.inject(AuthService));
// refresh token itself is invalid -> logout, no retry loop
TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([authInterceptor]), withNoXsrfProtection())] });
await resetServer(); const a = TestBed.inject(AuthService); a.access = 'expired.or.bad'; a.refresh = 'stolen-or-old';
try { await firstValueFrom(TestBed.inject(HttpClient).get(`${API}/vessels`)); } catch (e) { console.log('--- bad refresh token\nrequest failed with', (e as HttpErrorResponse).status, '| loggedOut =', a.loggedOut, '| server calls:', JSON.stringify((await serverStats()).calls)); }
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
--- naive: refresh per 401 (3 parallel requests, expired token, rotating refresh tokens)
results: FAILED 401 | EVER GIVEN 1 | FAILED 401
server calls: {"401 /api/vessels/9300000":1,"401 /api/vessels/9300001":1,"401 /api/vessels/9300002":1,"GET /api/vessels/{imo}":1,"login":1,"refresh":3}
server events: ["refresh REJECTED (reused or unknown token)","refresh REJECTED (reused or unknown token)","refresh OK for vicky"]
--- single-flight refresh
results: ESSEX 1 | EVER GIVEN 1 | MAERSK MC-KINNEY 1
server calls: {"401 /api/vessels/9300000":1,"401 /api/vessels/9300001":1,"401 /api/vessels/9300002":1,"GET /api/vessels/{imo}":3,"login":1,"refresh":1}
server events: ["refresh OK for vicky"]
--- bad refresh token
request failed with 401 | loggedOut = true | server calls: {"401 /api/vessels":1,"refresh":1}
```

**Dry run (naive):** the access token lives 1 s; we wait 1.1 s, then fire 3 GETs. All 3 get 401. Each interceptor posts `/auth/refresh` with **the same** refresh token. The server's events show one `refresh OK` and two `REJECTED (reused or unknown token)`. Result: 1 success (whichever refresh reached the server first; it changed between runs), **2 failures** for the user, even though they did nothing wrong. With real Spring Security plus reuse detection, the server might even revoke the whole session family and log the user out.

**Dry run (single-flight):**
1. Request 1 gets 401 -> `refreshOnce()`: `refreshing$` is null, so it builds the refresh Observable and stores it.
2. Requests 2 and 3 get 401 -> `refreshOnce()`: `refreshing$` already exists -> they get **the same** Observable.
3. `shareReplay({bufferSize:1, refCount:false})` means one HTTP call for all subscribers, and anyone who joins after it finished still gets the token.
4. On success, `map` stores both new tokens; `finalize` clears `refreshing$` so the **next** expiry (60 s later) starts a fresh refresh.
5. Each request repeats itself **once** with the new token (`switchMap(fresh => next(withToken(req, fresh)))`). Server calls: `refresh: 1`, three 401s, then three successful `GET /api/vessels/{imo}`.

**Bad refresh token:** the refresh itself returns 401 -> `catchError` calls `logout()`, the error goes to the caller, and **no loop**: the refresh request is sent with a client built on `HttpBackend` directly (`new HttpClient(inject(HttpBackend))`), so it skips all interceptors, and the interceptor also ignores `/auth/` URLs. Server calls: exactly one 401 and one refresh.

**Why `HttpBackend` directly?** If the refresh went through the same chain, a 401 from `/auth/refresh` would trigger... another refresh. Bypassing the chain is the standard trick. Its cost: the refresh call also skips your baseUrl/requestId interceptors, so write its full URL.

**Unit test, no server (real `HttpTestingController`):**

```ts
import { HttpClient, HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Observable, catchError, firstValueFrom, retry, throwError, timer } from 'rxjs';
import { TestScheduler } from 'rxjs/testing';
import { AuthService, authInterceptor } from './lib_auth.js';
import { API } from './lib_api.js';

// 1) Unit-test the single-flight refresh with HttpTestingController (no server: we play the server)
TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([authInterceptor])), provideHttpClientTesting()] });
const http = TestBed.inject(HttpClient), ctl = TestBed.inject(HttpTestingController), auth = TestBed.inject(AuthService);
auth.access = 'OLD'; auth.refresh = 'R1';
const got: string[] = [];
for (const id of ['1', '2', '3']) http.get<{ id: string }>(`${API}/vessels/${id}`).subscribe((v) => got.push(v.id));
const first = ctl.match((r) => r.url.startsWith(`${API}/vessels/`));
console.log('sent:', first.map((r) => `${r.request.url.replace(API, '')} [${r.request.headers.get('Authorization')}]`).join(', '));
first.forEach((r) => r.flush({ error: 'expired' }, { status: 401, statusText: 'Unauthorized' }));
const refreshes = ctl.match(`${API}/auth/refresh?ttl=60`);
console.log('refresh requests in flight:', refreshes.length, '| body', JSON.stringify(refreshes[0].request.body));
refreshes[0].flush({ accessToken: 'NEW', refreshToken: 'R2', expiresIn: 60 });
const retried = ctl.match((r) => r.url.startsWith(`${API}/vessels/`));
console.log('retried:', retried.map((r) => `${r.request.url.replace(API, '')} [${r.request.headers.get('Authorization')}]`).join(', '));
retried.forEach((r) => r.flush({ id: r.request.url.split('/').pop() }));
console.log('component got:', got.join(','), '| stored refresh token:', auth.refresh);
ctl.verify(); console.log('verify(): no unexpected requests left');

// 2) Map every Spring error shape to ONE typed ApiError (what components see)
export interface ApiError { status: number; message: string; fieldErrors: Record<string, string>; retryable: boolean }
export function toApiError(e: HttpErrorResponse): ApiError {
  const b = e.error, fieldErrors: Record<string, string> = {};
  if (e.status === 0) return { status: 0, message: 'Cannot reach the server. Check your connection.', fieldErrors, retryable: true };
  let message = `Request failed (${e.status})`;
  if (b && typeof b === 'object') {
    message = b.detail ?? b.message ?? b.error ?? b.title ?? message;          // ProblemDetail: detail/title; custom: error/message
    for (const f of b.fieldErrors ?? b.errors ?? []) if (f?.field) fieldErrors[f.field] = f.message ?? f.defaultMessage ?? 'invalid';
  } else if (typeof b === 'string' && b.trim()) message = b.length > 200 ? message : b;
  return { status: e.status, message, fieldErrors, retryable: [502, 503, 504].includes(e.status) };
}
const show = (label: string, body: string | object, status: number, contentType = 'application/json') => {
  http.get(`${API}/x`).pipe(catchError((e) => throwError(() => toApiError(e)))).subscribe({ error: (a) => console.log(label.padEnd(26), JSON.stringify(a)) });
  ctl.expectOne(`${API}/x`).flush(body, { status, statusText: 'x', headers: { 'Content-Type': contentType } });
};
auth.access = 'NEW';
show('custom 400 (our advice)', { status: 400, error: 'validation failed', fieldErrors: [{ field: 'bookingNo', message: 'must look like BKG-123' }] }, 400);
show('ProblemDetail 404', { type: 'about:blank', title: 'Not Found', status: 404, detail: 'vessel 9 not found', instance: '/api/vessels/9' }, 404, 'application/problem+json');
show('Boot default /error 500', { timestamp: '2026-12-09T07:00:00Z', status: 500, error: 'Internal Server Error', path: '/api/x' }, 500);
show('proxy 502 HTML page', '<html><body>Bad Gateway</body></html>'.repeat(10), 502, 'text/html');
http.get(`${API}/x`).pipe(catchError((e) => throwError(() => toApiError(e)))).subscribe({ error: (a) => console.log('network down (status 0)'.padEnd(26), JSON.stringify(a)) });
ctl.expectOne(`${API}/x`).error(new Event('error') as ProgressEvent);   // node has no ProgressEvent; in a browser test use new ProgressEvent('error')
ctl.verify();

// 3) Hand model of retry-with-backoff vs the real RxJS retry({count, delay}) in virtual time, random cases
function model(fails: number, count: number, base: number): { tries: number[]; ok: boolean; end: number } {
  const tries: number[] = []; let t = 0;
  for (let attempt = 0; ; attempt++) {
    tries.push(t);
    if (attempt >= fails) return { tries, ok: true, end: t };          // this try succeeds
    if (attempt >= count) return { tries, ok: false, end: t };         // out of retries
    t += base * 2 ** attempt;                                          // wait 1x, 2x, 4x ...
  }
}
let cases = 0, mismatches = 0;
for (let i = 0; i < 2000; i++) {
  const fails = Math.floor(Math.random() * 6), count = Math.floor(Math.random() * 5), base = 1 + Math.floor(Math.random() * 20);
  const ts = new TestScheduler(() => {}); let real!: { tries: number[]; ok: boolean; end: number };
  ts.run(() => {
    let n = 0; const tries: number[] = [];
    const src = new Observable<string>((s) => { tries.push(ts.now()); if (n++ < fails) s.error(new Error('503')); else { s.next('ok'); s.complete(); } });
    src.pipe(retry({ count, delay: (_e, attempt) => timer(base * 2 ** (attempt - 1)) })).subscribe({
      next: () => (real = { tries, ok: true, end: ts.now() }), error: () => (real = { tries, ok: false, end: ts.now() }) });
  });
  cases++; if (JSON.stringify(real) !== JSON.stringify(model(fails, count, base))) { mismatches++; if (mismatches < 3) console.log('MISMATCH', fails, count, base, JSON.stringify(real), JSON.stringify(model(fails, count, base))); }
}
console.log(`retry model vs RxJS: ${cases} random cases, ${mismatches} mismatches`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
sent: /vessels/1 [Bearer OLD], /vessels/2 [Bearer OLD], /vessels/3 [Bearer OLD]
refresh requests in flight: 1 | body {"refreshToken":"R1"}
retried: /vessels/1 [Bearer NEW], /vessels/2 [Bearer NEW], /vessels/3 [Bearer NEW]
component got: 1,2,3 | stored refresh token: R2
verify(): no unexpected requests left
custom 400 (our advice)    {"status":400,"message":"validation failed","fieldErrors":{"bookingNo":"must look like BKG-123"},"retryable":false}
ProblemDetail 404          {"status":404,"message":"vessel 9 not found","fieldErrors":{},"retryable":false}
Boot default /error 500    {"status":500,"message":"Internal Server Error","fieldErrors":{},"retryable":false}
proxy 502 HTML page        {"status":502,"message":"Request failed (502)","fieldErrors":{},"retryable":true}
network down (status 0)    {"status":0,"message":"Cannot reach the server. Check your connection.","fieldErrors":{},"retryable":true}
retry model vs RxJS: 2000 random cases, 0 mismatches
```

Part 1 of that output is the refresh test: 3 requests with `Bearer OLD` -> we flush 401 for all -> **exactly one** refresh request in flight (`match` returns 1) carrying `R1` -> we flush new tokens -> 3 retried requests with `Bearer NEW` -> component gets `1,2,3`; `verify()` proves nothing else was sent. (Parts 2 and 3 are explained in §4 and §5.) `provideHttpClientTesting()` replaces the backend, so even the "skip interceptors" refresh client is captured, which is why the test sees it.

**Where to keep tokens (interview favourite):**

| Option | XSS can steal it? | CSRF risk? | Notes |
|---|---|---|---|
| `localStorage` | yes (any injected script reads it) | no | simple; common; weakest |
| memory (a service field) | harder (gone on reload) | no | refresh on startup via a cookie |
| `HttpOnly; Secure; SameSite` cookie for the refresh token | no (JS can't read it) | yes, mitigate with SameSite + XSRF token | best practice: access in memory, refresh in HttpOnly cookie |

With cookies across origins, Angular must send `withCredentials: true` and Spring must say `allowCredentials(true)` with an exact origin (not `*`). Angular's built-in XSRF interceptor reads cookie `XSRF-TOKEN` and sends header `X-XSRF-TOKEN`, which matches Spring Security's `CookieCsrfTokenRepository.withHttpOnlyFalse()` defaults (from memory, not run on the box). Note the built-in one only adds the header for relative URLs (same origin) and non-GET methods.

## 4. One error shape for the whole app
> **In one line:** Spring can answer errors in several shapes (your `@RestControllerAdvice` map, RFC 9457 `ProblemDetail`, Boot's default `/error` JSON, an HTML page from a proxy, or nothing at all when the network is down). Convert all of them to one `ApiError` in one place.
>
> **Picture:** a hospital receives patients speaking Tamil, Hindi and English. The front desk translates everything into one standard form, so doctors (components) read only one language.

**New terms:**
- **`ProblemDetail`** (RFC 9457, Spring 6+): JSON with `type`, `title`, `status`, `detail`, `instance`, content type `application/problem+json`. Enabled for Spring MVC's own exceptions with `spring.mvc.problemdetails.enabled=true`, or by returning `ProblemDetail` from your `@ExceptionHandler` (from memory, not run on the box: the demo server uses a custom map instead, so the `ProblemDetail` body in the test was played by `HttpTestingController`).
- **Retryable**: an error where trying again later might work (network down, 502, 503, 504). 4xx means "your request is wrong": retrying won't help.

The mapper is `toApiError` in the `g_testing` code above. Its real output for each shape is part 2 of that output: custom 400 -> the field map (feed it straight into R23 P2's form mapper); ProblemDetail 404 -> `detail`; Boot default 500 -> `error`; a proxy's HTML 502 page -> a generic message (never show raw HTML in a toast) with `retryable: true`; network down -> status 0 with a friendly message.

**Where to call it:** in an outermost `errorInterceptor` (like `errors` in §2) so every service gets `ApiError`. Don't show toasts from the interceptor for everything: a 404 on "check if booking exists" is normal for that screen. Pattern: the interceptor maps; components decide what to show; a global handler shows only status 0 and 5xx.

**Spring tie-in:** decide the error contract with the backend team once (fields, codes) and keep it in both the `@RestControllerAdvice` and `toApiError`. Never leak stack traces: `server.error.include-stacktrace=never` (the default) (from memory, not run on the box).

## 5. Retry with exponential backoff
> **In one line:** retry only GETs, only for retryable errors, a few times, waiting longer each time (100, 200, 400 ms), and let everything else fail at once.
>
> **Picture:** calling a busy shop. Ring, wait a bit, ring again, wait twice as long, ring again. If they say "wrong number" (404), you stop at once.

**New terms:**
- **Exponential backoff**: wait `base × 2^(attempt-1)` before attempt n+1.
- **Jitter**: add a random part to the wait so 5,000 browsers don't all retry at the same millisecond after a server restart (the "thundering herd").
- **Idempotent**: doing it twice = doing it once (GET, PUT, DELETE by id). POST usually isn't: retrying "create booking" could book twice, unless Spring supports an `Idempotency-Key` header.

```ts
import { HttpClient, HttpContext, HttpContextToken, HttpErrorResponse, HttpHeaders, HttpInterceptorFn, HttpResponse, provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { firstValueFrom, of, retry, tap, throwError, timer } from 'rxjs';
import { API, login, resetServer, serverStats } from './lib_api.js';

// ---- retry with exponential backoff: only for "try again later" errors, never for 4xx ----
const RETRYABLE = new Set([0, 502, 503, 504]);
export const retryInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.method !== 'GET') return next(req);                       // never auto-repeat a POST (it could book twice)
  return next(req).pipe(retry({
    count: 3,
    delay: (err: HttpErrorResponse, attempt) => {                    // attempt = 1, 2, 3
      if (!RETRYABLE.has(err.status)) return throwError(() => err);  // 400/401/404: give up at once
      const ms = 100 * 2 ** (attempt - 1);                            // 100, 200, 400 ms
      log.push(`  retry #${attempt} after ${ms} ms (status ${err.status})`);
      return timer(ms);
    },
  }));
};
const log: string[] = [];

// ---- a tiny GET cache with TTL; a request can opt out with an HttpContext flag ----
export const CACHE = new HttpContextToken<boolean>(() => false);
const cache = new Map<string, { at: number; res: HttpResponse<unknown> }>();
export const cacheInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.method !== 'GET' || !req.context.get(CACHE)) {
    if (req.method !== 'GET') cache.clear();                          // any write -> forget everything (simple invalidation)
    return next(req);
  }
  const key = req.urlWithParams, hit = cache.get(key);
  if (hit && Date.now() - hit.at < 300) { log.push(`  cache HIT  ${key.replace(API, '')}`); return of(hit.res.clone()); }
  log.push(`  cache MISS ${key.replace(API, '')}`);
  return next(req).pipe(tap((ev) => { if (ev instanceof HttpResponse) cache.set(key, { at: Date.now(), res: ev }); }));
};

TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([cacheInterceptor, retryInterceptor]), withNoXsrfProtection())] });
const http = TestBed.inject(HttpClient); await resetServer();
const headers = new HttpHeaders({ Authorization: `Bearer ${(await login()).accessToken}` });
const t0 = Date.now();
log.push('A) /flaky fails twice with 503, then works');
const a = await firstValueFrom(http.get<{ attempt: number }>(`${API}/flaky`, { headers, params: { key: 'A', fails: 2 } }));
log.push(`  -> ok on attempt ${a.attempt}, total ~${Math.round((Date.now() - t0) / 100) * 100} ms`);
log.push('B) /flaky fails 5 times: 1 try + 3 retries, then the error reaches the caller');
try { await firstValueFrom(http.get(`${API}/flaky`, { headers, params: { key: 'B', fails: 5 } })); } catch (e) { log.push(`  -> caller got ${(e as HttpErrorResponse).status}`); }
log.push('C) 404 is not retried');
try { await firstValueFrom(http.get(`${API}/vessels/1`, { headers })); } catch (e) { log.push(`  -> caller got ${(e as HttpErrorResponse).status} (no retry lines above)`); }
log.push('D) cache: 3 GETs with CACHE=true, then a POST, then GET again');
const ctx = new HttpContext().set(CACHE, true);
for (let i = 0; i < 3; i++) await firstValueFrom(http.get(`${API}/vessels`, { headers, params: { size: 2 }, context: ctx }));
await firstValueFrom(http.post(`${API}/bookings`, { bookingNo: 'BKG-1', containers: 1, shipper: 'Acme' }, { headers }));
await firstValueFrom(http.get(`${API}/vessels`, { headers, params: { size: 2 }, context: ctx }));
const s = await serverStats();
log.push(`server saw: flaky A=${s.events.filter((e) => e.startsWith('flaky A')).length} calls, flaky B=${s.events.filter((e) => e.startsWith('flaky B')).length} calls, GET /api/vessels=${s.calls['GET /api/vessels']}, 404 lookups=${s.calls['GET /api/vessels/{imo}']}`);
console.log(log.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
A) /flaky fails twice with 503, then works
  retry #1 after 100 ms (status 503)
  retry #2 after 200 ms (status 503)
  -> ok on attempt 3, total ~300 ms
B) /flaky fails 5 times: 1 try + 3 retries, then the error reaches the caller
  retry #1 after 100 ms (status 503)
  retry #2 after 200 ms (status 503)
  retry #3 after 400 ms (status 503)
  -> caller got 503
C) 404 is not retried
  -> caller got 404 (no retry lines above)
D) cache: 3 GETs with CACHE=true, then a POST, then GET again
  cache MISS /vessels?size=2
  cache HIT  /vessels?size=2
  cache HIT  /vessels?size=2
  cache MISS /vessels?size=2
server saw: flaky A=3 calls, flaky B=4 calls, GET /api/vessels=2, 404 lookups=1
```

**Dry run:**
- A: server fails calls 1 and 2 with 503; retry #1 waits 100 ms, retry #2 waits 200 ms; call 3 succeeds. Server saw **3** calls for key A. The caller never knew.
- B: fails 5 times; we allow `count: 3` -> 1 try + 3 retries = **4** calls, then the 503 reaches the caller.
- C: 404 -> the `delay` function returned `throwError`, so `retry` gives up at once: only **1** lookup on the server.
- D is the cache, explained in §9.

**How `retry({count, delay})` works inside:** on error, if retries are left, it calls your `delay(error, attemptNumber)`; when that Observable **emits**, it re-subscribes to the source (which, for HTTP, sends the request again because it's cold). If `delay` **errors**, that error goes to the subscriber. Simple model:

```ts
function retrySketch<T>(count: number, delay: (e: any, n: number) => Observable<unknown>) {
  return (src: Observable<T>) => new Observable<T>((sub) => {
    let n = 0, inner: Subscription, waiter: Subscription | undefined;
    const go = () => { inner = src.subscribe({ next: (v) => sub.next(v), complete: () => sub.complete(),
      error: (e) => { if (++n > count) return sub.error(e);
        waiter = delay(e, n).pipe(take(1)).subscribe({ next: go, error: (e2) => sub.error(e2) }); } }); };
    go();
    return () => { inner?.unsubscribe(); waiter?.unsubscribe(); };
  });
}
```

A model of the *timing* (when each try happens) was checked against real `retry` in virtual time on 2,000 random (fails, count, base) cases: see part 3 of the `g_testing` output above, **0 mismatches**. Cost: n tries = n requests, total wait = base × (2^n − 1). With base 100 and 3 retries that's 700 ms of extra waiting in the worst case: keep it short for user-facing screens.

**Gotchas:** place `retry` **inside** the auth refresh (closer to the network than auth), or a 401 may be retried pointlessly; in this note it's retryable-only anyway. Respect `Retry-After` when Spring sends it (the demo sends `Retry-After: 0`). Never retry inside a `switchMap` search without thinking: the retry delays may outlive the user's next keystroke (that's fine: switchMap cancels the whole inner, retries included).

## 6. Cancellation and timeout
> **In one line:** unsubscribing from an HTTP Observable aborts the fetch; `switchMap`, `takeUntilDestroyed` and the `timeout` option all cancel this way. **But cancelling in the browser does not stop the work already running in Spring.**
>
> **Picture:** you cancel a food order by hanging up the phone. You'll stop waiting, but the kitchen may already be cooking it.

```ts
import { HttpClient, HttpErrorResponse, HttpHeaders, provideHttpClient, withNoXsrfProtection } from '@angular/common/http';
import { Component, inject, signal, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subject, switchMap, firstValueFrom, timeout, catchError, of } from 'rxjs';
import { API, login, resetServer, serverStats, sleep } from './lib_api.js';
TestBed.configureTestingModule({ providers: [provideHttpClient(withNoXsrfProtection())] });
const http = TestBed.inject(HttpClient); await resetServer();
const headers = new HttpHeaders({ Authorization: `Bearer ${(await login()).accessToken}` });
const search = (q: string) => http.get<{ q: string; hits: number }>(`${API}/slow-search`, { headers, params: { q } });   // server needs ~1.5 s
// 1) switchMap: a new term cancels the old HTTP call (fetch AbortController.abort() under the hood)
const term$ = new Subject<string>(); const got: string[] = [];
const sub = term$.pipe(switchMap((q) => search(q))).subscribe((r) => got.push(`${r.q}:${r.hits}`));
term$.next('mae'); await sleep(350); term$.next('maer'); await sleep(350); term$.next('maersk'); await sleep(1900);
console.log('1) switchMap results:', JSON.stringify(got));
// 2) plain unsubscribe = cancel
const s2 = search('manual').subscribe(); await sleep(250); s2.unsubscribe();
// 3) the v22 `timeout` request option vs the RxJS timeout() operator
try { await firstValueFrom(http.get(`${API}/slow-search`, { headers, params: { q: 'opt-timeout' }, timeout: 300 })); }
catch (e) { const er = e as HttpErrorResponse; console.log('3a) timeout option     -> status', er.status, '|', er.name, '|', er.message); }
try { await firstValueFrom(search('rx-timeout').pipe(timeout(300))); } catch (e: any) { console.log('3b) rxjs timeout(300)  ->', e.name, '|', e.message); }
// 4) component destroyed while loading -> takeUntilDestroyed cancels the request
@Component({ selector: 'vessel-search', template: `{{ result() }}` })
class VesselSearch { result = signal('loading'); constructor() { search('destroyed').pipe(takeUntilDestroyed()).subscribe((r) => this.result.set(String(r.hits))); } }
const f = TestBed.createComponent(VesselSearch); await sleep(250); f.destroy();
await sleep(600);
const s = await serverStats();
console.log('server: slow-search calls =', s.calls['GET /api/slow-search']); console.log(s.events.map((e) => '   ' + e).join('\n'));
sub.unsubscribe();
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
1) switchMap results: ["maersk:3"]
3a) timeout option     -> status 0 | HttpErrorResponse | Http failure response for http://localhost:8089/api/slow-search?q=opt-timeout: 0 undefined
3b) rxjs timeout(300)  -> TimeoutError | Timeout has occurred
server: slow-search calls = 7
   slow-search q=mae FINISHED
   slow-search q=maer FINISHED
   slow-search q=maersk FINISHED
   slow-search q=manual FINISHED
```

**Dry run:**
1. `switchMap`: terms `mae`, `maer`, `maersk` arrive 350 ms apart; the server needs ~1.5 s each. Each new term unsubscribes the previous inner request (fetch abort). The component gets **only `maersk:3`**: no stale result can arrive late and overwrite the newer one. This is the main reason to cancel.
2. Plain `unsubscribe()` after 250 ms cancels `manual`.
3a. **v22 `timeout` request option** (new; read from the typings: `timeout?: number`, must be a positive integer, else runtime error 2822): after 300 ms the backend aborts with a `TimeoutError` and you get `HttpErrorResponse` with **status 0**.
3b. The RxJS `timeout(300)` operator instead gives an RxJS `TimeoutError` (`name: 'TimeoutError'`, message `Timeout has occurred`) and also unsubscribes, which aborts the fetch. Pick one style per app; the option keeps errors uniform as `HttpErrorResponse`.
4. A component destroyed during loading: `takeUntilDestroyed()` unsubscribed, which aborted the request.

**The surprise (real, look at the server lines):** the server log says `mae FINISHED`, `maer FINISHED`, `manual FINISHED`, even though the browser side cancelled them. 7 calls arrived and the ones that had time all ran to the end. Why: Spring (Tomcat) only notices a gone client when a **write fails**, and our endpoint writes tiny 1-byte chunks that fit in the OS socket buffer, so no write ever failed. (The rest, like `destroyed` and `opt-timeout`, simply hadn't reached 1.5 s when the stats were read.) A separate plain `fetch` + `AbortController` probe gave the same result: `fetch rejected: AbortError` on the client, `slow-search q=probe FINISHED` on the server.

**What this means for your backend:** a cancelled report request still runs its SQL to the end. Protect Spring with `@Transactional(timeout = 10)`, JDBC/Hibernate query timeouts (`jakarta.persistence.query.timeout`), `spring.mvc.async.request-timeout` for async endpoints, and for very long jobs use "start job -> poll status / SSE" instead of one long request (from memory, not run on the box).

## 7. Streams and binary bodies: `responseType`
> **In one line:** `responseType` decides how the body is read: `'json'` (default, parsed), `'text'`, `'blob'` (files) or `'arraybuffer'` (raw bytes).

Download a PDF with its server-given name (see practice P4 for the `Content-Disposition` parser, tested):

```ts
this.http.get(`/api/documents/${id}`, { responseType: 'blob', observe: 'response' }).subscribe((r) => {
  const url = URL.createObjectURL(r.body!);                       // a temporary blob: URL in the browser
  const a = document.createElement('a'); a.href = url; a.download = fileNameFrom(r.headers.get('Content-Disposition')); a.click();
  URL.revokeObjectURL(url);                                       // free the memory
});
```

(The click/`createObjectURL` part is browser-only: from memory, not run on the box.) Spring side: `ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, UTF_8).build().toString()).body(resource)`, and add `Content-Disposition` to `exposedHeaders` or the browser hides it from JS.

## 8. Upload and download progress
> **In one line:** ask for `reportProgress: true, observe: 'events'` and you receive `DownloadProgress`/`UploadProgress` events with `loaded` and `total` bytes.

```ts
import { HttpClient, HttpEventType, HttpEvent, provideHttpClient, withXhr, withNoXsrfProtection, HttpHeaders } from '@angular/common/http';
import { lastValueFrom, tap, toArray } from 'rxjs';
import { API, login, resetServer } from './lib_api.js';
// node has no XMLHttpRequest; Angular's own server package ships the `xhr2` library, so the test borrows it (test-only polyfill, a browser has XHR built in)
(globalThis as any).XMLHttpRequest = ((await import('xhr2' as any)) as any).default;
const name = (t: HttpEventType) => HttpEventType[t];
async function download(label: string, providers: any[]) {
  TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers }); const http = TestBed.inject(HttpClient);
  const auth = new HttpHeaders({ Authorization: `Bearer ${(await login()).accessToken}` });
  const events = await lastValueFrom(http.get(`${API}/reports/monthly`, { headers: auth, responseType: 'arraybuffer', reportProgress: true, observe: 'events' }).pipe(toArray()));
  const progress = events.filter((e) => e.type === HttpEventType.DownloadProgress).map((e: any) => (e.total ? Math.round((100 * e.loaded) / e.total) + '%' : e.loaded + 'B'));
  const last = events.at(-1) as any;
  console.log(`${label}: ${events.length} events | types ${[...new Set(events.map((e) => name(e.type)))].join(', ')} | progress ${progress.join(' ')} | body ${last.body?.byteLength} bytes`);
}
await resetServer();
await download('download, default (fetch) backend', [provideHttpClient(withNoXsrfProtection())]);
await download('download, withXhr()          ', [provideHttpClient(withXhr(), withNoXsrfProtection())]);
async function upload(label: string, providers: any[], bytes: number) {
  TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers }); const http = TestBed.inject(HttpClient);
  const auth = new HttpHeaders({ Authorization: `Bearer ${(await login()).accessToken}` });
  const form = new FormData(); form.append('file', new Blob([new Uint8Array(bytes)], { type: 'application/pdf' }), 'BL-12345.pdf'); form.append('docType', 'BL');
  try {
    const events = await lastValueFrom(http.post(`${API}/documents`, form, { headers: auth, reportProgress: true, observe: 'events' }).pipe(toArray()));
    const up = events.filter((e) => e.type === HttpEventType.UploadProgress).map((e: any) => Math.round((100 * e.loaded) / e.total) + '%');
    console.log(`${label}: types ${[...new Set(events.map((e) => name(e.type)))].join(', ')} | upload progress events ${up.length} ${up.slice(0, 3).join(' ')}${up.length > 3 ? ' ... ' + up.at(-1) : ''} | response ${JSON.stringify((events.at(-1) as any).body)}`);
  } catch (e: any) { console.log(`${label}: FAILED ${e.status ?? ''} ${e.message ?? e}`); }
}
await upload('upload 3 MB, default backend ', [provideHttpClient(withNoXsrfProtection())], 3_000_000);
await upload('upload 900 KB, default (fetch)', [provideHttpClient(withNoXsrfProtection())], 900_000);
// xhr2 (node) can't send FormData, so the XHR upload test sends the raw bytes to a PUT endpoint instead (a browser XHR sends FormData fine)
async function uploadRaw(label: string, providers: any[], bytes: number) {
  TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers }); const http = TestBed.inject(HttpClient);
  const headers = new HttpHeaders({ Authorization: `Bearer ${(await login()).accessToken}`, 'Content-Type': 'application/octet-stream', 'X-File-Name': 'BL-12345.pdf' });
  const events = await lastValueFrom(http.put(`${API}/documents/raw`, new Uint8Array(bytes).buffer, { headers, reportProgress: true, observe: 'events' }).pipe(toArray()));
  const up = events.filter((e) => e.type === HttpEventType.UploadProgress).map((e: any) => Math.round((100 * e.loaded) / e.total) + '%');
  console.log(`${label}: types ${[...new Set(events.map((e) => name(e.type)))].join(', ')} | upload progress events ${up.length}: ${up.length > 6 ? up.slice(0, 3).join(' ') + ' ... ' + up.slice(-2).join(' ') : up.join(' ')} | response ${JSON.stringify((events.at(-1) as any).body)}`);
}
await uploadRaw('upload 900 KB raw, default (fetch)', [provideHttpClient(withNoXsrfProtection())], 900_000);
await uploadRaw('upload 900 KB raw, withXhr()     ', [provideHttpClient(withXhr(), withNoXsrfProtection())], 900_000);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, against the real Spring Boot 4.2.0 app (Java 21) on localhost:8089, run on the box):**

```text
download, default (fetch) backend: 14 events | types Sent, ResponseHeader, DownloadProgress, Response | progress 8% 16% 29% 37% 49% 57% 70% 78% 86% 98% 100% | body 200000 bytes
download, withXhr()          : 15 events | types Sent, ResponseHeader, DownloadProgress, Response | progress 8% 16% 24% 29% 37% 49% 57% 70% 78% 86% 98% 100% | body 200000 bytes
upload 3 MB, default backend : FAILED 413 Http failure response for http://localhost:8089/api/documents: 413 
upload 900 KB, default (fetch): types Sent, ResponseHeader, DownloadProgress, Response | upload progress events 0  | response {"fileName":"BL-12345.pdf","bytes":900000,"docType":"BL"}
upload 900 KB raw, default (fetch): types Sent, ResponseHeader, DownloadProgress, Response | upload progress events 0:  | response {"fileName":"BL-12345.pdf","bytes":900000}
upload 900 KB raw, withXhr()     : types Sent, ResponseHeader, DownloadProgress, Response | upload progress events 0:  | response {"fileName":"BL-12345.pdf","bytes":900000}
```

**Dry run and what it proves:**
1. **Download progress works with the default fetch backend**: the server streams 10 × 20 KB chunks with `Content-Length: 200000`; we got progress events from 8% to 100% and a 200,000-byte body. `total` comes from `Content-Length`; without it `total` is `undefined` (show "1.2 MB received" instead of a %). `withXhr()` gave the same event types. The exact count of progress events changes per run (13–16 here), because it depends on how the chunks arrive, so never write code that expects a fixed number of them.
2. **3 MB upload failed with 413**: Spring's default `spring.servlet.multipart.max-file-size` is **1MB** (the Spring log line: `MaxUploadSizeExceededException: Maximum upload size exceeded`). Fix on the server: `spring.servlet.multipart.max-file-size=20MB` and `max-request-size=25MB`. Check the size in Angular first for a nicer message.
3. **Upload progress: 0 events in every run here.** For the fetch backend that's expected and documented (the installed typings say: "The Fetch API doesn't support progress report on uploads"). For `withXhr()` it's a **test limitation**: node has no `XMLHttpRequest`, so the test borrowed the `xhr2` library that ships with Angular's server package, and `xhr2` doesn't fire upload progress events. **In a real browser, `withXhr()` + `reportProgress: true` does emit `UploadProgress` events (from memory, not run on the box).** So: if a screen needs an upload progress bar, use `provideHttpClient(withXhr())` (app-wide) for that app.

Typical upload code (browser; from memory, not run on the box except the shape of events above):

```ts
upload(file: File) {
  const form = new FormData(); form.append('file', file); form.append('docType', 'BL');   // Spring: @RequestParam MultipartFile file
  return this.http.post<UploadResult>('/api/documents', form, { reportProgress: true, observe: 'events' }).pipe(
    map((e) => e.type === HttpEventType.UploadProgress ? { pct: Math.round(100 * e.loaded / (e.total ?? file.size)) }
             : e.type === HttpEventType.Response ? { done: e.body } : null),
    filter((x) => x !== null));
}
```

**Gotcha:** never set `Content-Type: multipart/form-data` yourself for `FormData`; the browser must add it with the `boundary=` part, and a hand-set header without the boundary makes Spring fail with "no multipart boundary was found" (from memory, not run on the box).

## 9. Caching
> **In one line:** keep GET responses for a short time so repeat visits don't hit Spring, and throw the cache away when the data changes.
>
> **Picture:** a notice board in the office: everyone reads the posted copy instead of phoning HR; when HR changes the rule, they replace the notice.

Part D of the `f_retry_cache` output above: three GETs with `CACHE=true` -> `MISS, HIT, HIT` (the server saw only one); after a POST the interceptor cleared the cache -> `MISS` again. Total server GETs: **2** for 4 calls.

**Choices to state in an interview:**

| Where | How | Good for |
|---|---|---|
| Interceptor (above) | `Map<urlWithParams, response>` + TTL, opt-in per request with `HttpContext` | reference data (ports, flags, currencies) |
| Service + `shareReplay` | one Observable per key, shared | de-duplicating parallel calls (practice P3: 0 mismatches over 300 random runs) |
| HTTP caching | Spring sends `Cache-Control: max-age=60` / `ETag`, browser handles it | public, rarely changing data |
| State library | R25 (NgRx entity / SignalStore) | screens that edit the data |

**Gotchas:** key the cache on `urlWithParams`, not `url`, or page 2 shows page 1. Never cache per-user data in a cache that survives logout (clear it in `logout()`). Clearing *everything* on any write is crude but safe; precise invalidation (by tag or URL prefix) is R25. `of(hit.res.clone())` returns a copy so one screen can't mutate another screen's object.

## 10. httpResource (signals, brief)
> **In one line:** `httpResource(() => url)` is a signal-based GET: it re-fetches when signals in the URL function change and gives you `value()`, `isLoading()`, `error()`, `status()`.

```ts
imo = signal('9300003');
vessel = httpResource<Vessel>(() => `/api/vessels/${this.imo()}`);   // goes through the same interceptors
// template: @if (vessel.isLoading()) {...} @else if (vessel.error()) {...} @else { {{ vessel.value()?.name }} }
```

It exists in the installed 22.3.2 exports (seen in the `http.mjs` export list). It cancels the previous request when the signal changes (switchMap-like). Use it for reads in signal-based components; use `HttpClient` for writes (from memory, not run on the box: this note didn't execute `httpResource`).

## 11. CORS and the dev proxy
> **In one line:** the browser blocks JS from reading responses from another origin unless the server says it's allowed; in development, avoid the problem with a dev-server proxy; in production, serve both under one domain or configure Spring CORS exactly.
>
> **Picture:** a gated apartment. Visitors (requests from another origin) need the security guard (browser) to see the resident's (server's) written permission before entering. For "unusual" visits (custom headers like `Authorization`, methods like PUT), the guard phones ahead first (the **preflight** `OPTIONS` request).

**New terms:**
- **Origin**: scheme + host + port. `http://localhost:4200` and `http://localhost:8089` are **different origins** (different ports).
- **Preflight**: an automatic `OPTIONS` request the browser sends before a "non-simple" request, asking "may I send `Authorization` with GET?".
- **Exposed headers**: response headers JS may read cross-origin (besides a few safe ones).

The real Spring config from the demo app:

```java
@Configuration
class Cors implements WebMvcConfigurer {
  @Override public void addCorsMappings(CorsRegistry r) {
    r.addMapping("/api/**").allowedOrigins("http://localhost:4200").allowedMethods("GET", "POST", "PUT", "DELETE")
      .allowedHeaders("Authorization", "Content-Type", "X-Request-Id").exposedHeaders("X-Request-Id", "X-Total-Count").allowCredentials(true).maxAge(3600);
  }
}
```

**Real output (curl against the Spring Boot 4.2.0 app on Java 21, run on the box; `Date` headers removed):**

```text
$ curl -i -X OPTIONS /api/vessels  (preflight from http://localhost:4200, asking to send Authorization)
HTTP/1.1 200 
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
Access-Control-Allow-Origin: http://localhost:4200
Access-Control-Allow-Methods: GET,POST,PUT,DELETE
Access-Control-Allow-Headers: authorization
Access-Control-Expose-Headers: X-Request-Id, X-Total-Count
Access-Control-Allow-Credentials: true
Access-Control-Max-Age: 3600
Allow: GET, HEAD, PATCH, POST, PUT, DELETE, OPTIONS
Content-Length: 0


$ curl -i -X OPTIONS /api/vessels  (preflight from http://evil.example)
HTTP/1.1 403 
Vary: Origin
Vary: Access-Control-Request-Method
Vary: Access-Control-Request-Headers
Transfer-Encoding: chunked

Invalid CORS request


$ curl -i /api/vessels  (no token)
HTTP/1.1 401 
WWW-Authenticate: Bearer error="invalid_token"
Content-Type: application/json;charset=ISO-8859-1
Content-Length: 49

{"status":401,"error":"token missing or expired"}
```

**Reading it:** from the allowed origin, the preflight returns 200 with `Access-Control-Allow-Origin: http://localhost:4200`, the allowed methods, `Allow-Headers: authorization`, the exposed headers, credentials true and `Max-Age: 3600` (the browser caches the preflight for an hour, so not every call pays for it). From `http://evil.example` -> **403 `Invalid CORS request`**. A request with no token -> our filter's 401 JSON.

**Gotchas:**
- With **Spring Security**, CORS must be enabled in the security chain too (`http.cors(Customizer.withDefaults())` plus a `CorsConfigurationSource` bean), or the security filter rejects the `OPTIONS` preflight with 401 before MVC's CORS config runs. Our demo filter lets `OPTIONS` through by hand for the same reason (from memory, not run on the box for Spring Security itself).
- `allowedOrigins("*")` + `allowCredentials(true)` is rejected by Spring (use `allowedOriginPatterns` if you really need patterns).
- "CORS error" in the browser console + `status 0` in Angular = the server didn't send the right headers. It's a **server config** problem, never fixed in Angular code.
- CORS is not security for your API: curl ignores it. It only protects users' browsers.

**Dev proxy (no CORS in development at all; from memory, not run on the box):** `proxy.conf.json`

```json
{
  "/api": { "target": "http://localhost:8089", "secure": false, "changeOrigin": true, "logLevel": "debug" }
}
```

Then in `angular.json` -> `serve.options.proxyConfig: "proxy.conf.json"` (or `ng serve --proxy-config proxy.conf.json`). Angular calls `/api/vessels` (same origin 4200); the dev server forwards to 8089. In production, put Nginx (or the Spring app itself serving the built `dist/` files) in front so both are one origin: no CORS config needed.

## 12. Common mistakes
1. Subscribing twice (two `async` pipes) -> two HTTP calls. Share or use one subscription.
2. Forgetting to subscribe to a `post`/`delete` -> **nothing is sent**.
3. `req.headers.set(...)` without `clone` -> header silently missing.
4. Refresh per 401 (no single-flight) -> random logouts with rotating refresh tokens (shown above: 2 of 3 failed).
5. Refresh request going through the auth interceptor -> infinite loop.
6. Retrying POSTs or 4xx errors.
7. Attaching the JWT to third-party URLs.
8. Showing `err.message` ("Http failure response for ...") to users. Map it.
9. Expecting cancel to stop the server's work.
10. Setting the multipart `Content-Type` by hand; forgetting Spring's 1MB upload default.
11. Fixing a CORS error in Angular instead of Spring (or the proxy).
12. Caching by `url` without params, or across logout.

## 13. Fixes made after runs (honest log)
- `g_testing`: `ctl.expectOne(...).error(new ProgressEvent('error'))` crashed in node with `ReferenceError: ProgressEvent is not defined` (node has no `ProgressEvent`). Changed the test to `new Event('error') as ProgressEvent`; in a browser test keep `new ProgressEvent('error')`.
- `g_testing`: first compile failed with TS2345 because the helper typed the flushed body as `unknown`; changed it to `string | object`.
- `d_progress`: node has no `XMLHttpRequest`, so the `withXhr()` tests borrow `xhr2` (a test-only polyfill), and because `xhr2` can't send `FormData`, the XHR upload uses raw bytes to a `PUT /documents/raw` endpoint. Both are test workarounds, not app code.
- The tests `a`–`e` and the server were written by an earlier session (interrupted); I re-ran all of them, plus the curl CORS checks, in this session against the same Spring jar, and the outputs pasted here are from this re-run. Timing-dependent lines differ from run to run: the number of download progress events (13–16, because chunk arrival times vary) and **which** of the three naive requests wins the refresh race (always exactly one). Everything else matched the earlier run.

## 14. Interview questions
1. **Why is `HttpClient` cold, and why does it matter?** Each subscribe sends a request; no subscribe, no request. Duplicate `async` pipes = duplicate calls; a forgotten subscribe = nothing saved.
2. **Interceptor order?** Array order on the way out, reverse on the way back; built with `reduceRight`. Put the error mapper first (outermost) and timing/retry last (closest to the network).
3. **Functional vs class interceptors?** Functions with `inject()` via `withInterceptors`; classes via `HTTP_INTERCEPTORS` multi-provider + `withInterceptorsFromDi()`, which may be phased out.
4. **How do you refresh a JWT safely with parallel requests?** Single-flight with a shared `refreshing$` (`shareReplay`), refresh via `HttpBackend` to skip interceptors, retry each request once, logout if the refresh fails, clear `refreshing$` in `finalize`.
5. **What is `HttpContext`?** Typed per-request metadata for interceptors (skip auth, enable cache, custom timeout) that's never sent over the wire.
6. **What does status 0 mean?** No HTTP response reached JS: network down, CORS blocked, aborted, or timed out.
7. **How do you cancel requests?** Unsubscribe (directly, `switchMap`, `takeUntilDestroyed`, `timeout`); fetch is aborted via `AbortController`. The server may continue.
8. **Upload progress?** `reportProgress` + `observe:'events'`; requires `withXhr()` because fetch can't report upload progress.
9. **Retry policy?** Only idempotent requests, only 0/502/503/504, exponential backoff + jitter, small count, honour `Retry-After`.
10. **CORS vs proxy?** Proxy for dev (same origin), exact `allowedOrigins` + Spring Security `cors()` for prod cross-origin, or serve both from one origin.
11. **Where do you store tokens?** Access in memory, refresh in an HttpOnly Secure SameSite cookie; localStorage is XSS-exposed.
12. **What changed in v22's HttpClient?** Fetch is the default backend (`withFetch` deprecated, `withXhr` to opt out), a per-request `timeout` option, JSONP deprecated (22.1), `httpResource` for signals.

## 15. Scenario questions
1. **"Users get randomly logged out around the 15-minute mark."** -> Parallel 401s each refreshing with a rotating refresh token. Make the refresh single-flight; also handle a late 401 for a request sent with the old token (practice P2).
2. **"The vessel search sometimes shows results for an older query."** -> `mergeMap` or plain subscribes; use `switchMap` so old requests are cancelled.
3. **"Report download shows no progress %."** -> Spring isn't sending `Content-Length` (chunked streaming); compute the size up front or show bytes received.
4. **"Upload of a 3 MB BL PDF fails with 413."** -> Spring multipart default is 1MB; raise `max-file-size`/`max-request-size`; also check Nginx `client_max_body_size`.
5. **"Works with Postman, fails in the browser with status 0."** -> CORS. Fix Spring config (and Spring Security `cors()`), or use the dev proxy.
6. **"The total count header is always null in Angular but visible in DevTools."** -> Not in `exposedHeaders`.
7. **"After the user cancels, the DB still runs a 2-minute query."** -> Cancellation doesn't reach the SQL; add query/transaction timeouts or an async job pattern.
8. **"Our 503s during deploys show error toasts."** -> Retry with backoff for GETs on 503, then a friendly "server restarting" message.

## 16. Revision summary
- `HttpClient` = request -> interceptor chain (`reduceRight`, injection context) -> backend (fetch default in v22). Cold Observable.
- `HttpParams`/`HttpHeaders`/`HttpRequest` are immutable: chain, `clone`.
- Errors: `HttpErrorResponse` with `status` and parsed `error` body; status 0 = no response. Map everything to one `ApiError`.
- Auth: Bearer interceptor; single-flight refresh with `shareReplay` + `finalize`; refresh via `HttpBackend`; logout on refresh failure. Real run: naive 1/3 ok, single-flight 3/3 ok with one refresh.
- Retry: GET + 0/502/503/504 + backoff (model = RxJS, 2,000 random cases).
- Cancel: unsubscribe aborts fetch; `timeout` option -> status 0; the server keeps working unless it's protected.
- Progress: download works on fetch; upload needs `withXhr()`. Spring upload default limit 1MB -> 413.
- Cache: opt-in `HttpContext`, key by `urlWithParams`, TTL, clear on writes/logout.
- CORS: exact origins, exposed headers, Spring Security `cors()`; dev proxy avoids it.
- Test with `provideHttpClientTesting()` + `HttpTestingController` (`expectOne`, `match`, `flush`, `error`, `verify`).

Practice: [day-R24-practice.md](day-R24-practice.md).
