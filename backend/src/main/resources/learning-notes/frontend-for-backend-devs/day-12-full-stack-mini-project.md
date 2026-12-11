# Frontend Day 12: A Full-Stack Mini Project (a React UI for the URL Shortener)

**Goal:** put the whole track together by building the browser side of [Project 01: URL shortener](../projects/01-url-shortener.md): a React and TypeScript single-page app that creates short links, shows their stats, deletes them with an API key, handles every error the Spring API can return, and is finally built and served by the same Spring Boot application. Each step points back to the day that taught it and to the project step it talks to.

**Facts used today (from official docs, read without saving):**
- **The project's own API contract** (section 5 of the project): `POST /api/v1/urls` returns `201` with a `Location` header, or `400`, `409` and `429` problem+json errors; `GET /{code}` returns `302`; `GET /api/v1/urls/{code}` returns stats; `DELETE /api/v1/urls/{code}` needs `X-API-Key` and returns `204`, `401`, `403` or `404`.
- **Spring Boot reference, static content:** by default Spring Boot serves static files from `classpath:/static` (also `/public`, `/resources`, `/META-INF/resources`), so a built frontend copied to `src/main/resources/static` is served at `/`.
- **Vite docs:** `vite build` writes `dist/` with content-hashed assets under `dist/assets/`; the dev server can proxy paths such as `/api` to another server.
- **MDN, Fetch API:** `fetch` resolves for HTTP error statuses (only network failures reject), and `redirect: "manual"` stops it from following a redirect.

**How this note was verified:** every JavaScript and TypeScript block was run with node v24.22.1 (TypeScript through Node's type stripping, which removes types without checking them) and its real output is pasted below it. Network examples talk only to a small fake of the Spring API started inside the same script on 127.0.0.1 and closed at the end. React components, Vite config and Spring classes need npm packages or Spring jars, so they are marked "not run"; every plain Java equivalent was compiled with JDK 21. API keys in examples are placeholders.

## 1. What we are building
> **In one line:** a single-page app with three screens (create, stats, delete) on top of the four endpoints of the URL shortener, first on two dev servers, then as one Spring Boot jar.
>
> **Picture:** putting a shop front on a warehouse that already works.

The backend is exactly the one built in [the project](../projects/01-url-shortener.md); nothing in it changes except, at the end, where the built frontend files live. The frontend has no business rules of its own: it validates early for a nicer experience, but Spring stays the source of truth (Day 9).

```mermaid
flowchart LR
  B[Browser: React app] -->|dev: localhost:5173, Vite proxies /api| V[Vite dev server]
  V -->|/api/v1/urls| S[Spring Boot :8080]
  B -->|prod: same origin| S
  S --> P[(PostgreSQL)]
  S --> R[(Redis cache)]
```

| Screen | Route in the app | Endpoint it calls | Taught on |
|---|---|---|---|
| create a link | / | POST /api/v1/urls | Days 7, 9, 10 |
| show the result and copy it | / (after submit) | none (uses the 201 body) | Days 7, 8 |
| stats for one code | /stats/:code | GET /api/v1/urls/{code} | Days 8, 9 |
| delete with an API key | /stats/:code | DELETE /api/v1/urls/{code} | Day 10 |
| follow a short link | /abc123 (not the app) | GET /{code} returns 302 | Day 1 |

## 2. Project layout, side by side with the backend
> **In one line:** the frontend lives in its own folder next to the Maven project; types mirror the Java DTOs; one api module talks to Spring.
>
> **Picture:** two rooms of the same house, with one door between them.

```text
url-shortener/
  pom.xml                         backend build (the project)
  src/main/java/.../link/         LinkController, LinkService, UrlValidator
  src/main/resources/static/      filled by the frontend build in section 14
  frontend/
    package.json                  scripts: dev, build, test, lint (Day 11)
    vite.config.ts                proxy /api to :8080 in development
    src/
      api/types.ts                LinkResponse, LinkStats, Problem: mirror the Java records
      api/client.ts               one fetch wrapper (Day 10)
      validation.ts               mirrors UrlValidator for early feedback
      state/createLink.ts         a reducer for the create form (Day 9)
      components/LinkForm.tsx     form, result, copy button
      components/LinkStats.tsx    stats screen with delete
      App.tsx                     routes: / and /stats/:code
    src/**/*.test.ts(x)           Vitest and Testing Library (Day 11)
```

## 3. Types that mirror the Java DTOs
> **In one line:** write TypeScript types for the request, response and error bodies once, copied from the Java records, so the compiler checks every use in the app.
>
> **Picture:** a bilingual contract: the same clauses written in both languages.

The Java records `CreateLinkRequest` and `LinkResponse` from project step 4.2 become TypeScript types. `Instant` travels as an ISO-8601 string and `long` ids would travel as strings (Day 10, section 14). In a bigger project, generate these types from the OpenAPI document instead of copying them. The block runs with type stripping, so it shows the shape at run time; `tsc` would check it at build time.

**TypeScript:**

```ts
type CreateLinkRequest = { url: string; alias?: string; expiresAt?: string };
type LinkResponse = { code: string; shortUrl: string; longUrl: string; expiresAt: string | null };
type Problem = { type: string; title: string; status: number; detail?: string; instance?: string; errors?: { field: string; message: string }[] };
const req: CreateLinkRequest = { url: "https://docs.spring.io/spring-boot/index.html" };
const wire = '{"code":"KKqUoGk","shortUrl":"http://localhost:8080/KKqUoGk","longUrl":"https://docs.spring.io/spring-boot/index.html","expiresAt":null}';
const res: LinkResponse = JSON.parse(wire);
const err: Problem = { type: "about:blank", title: "Invalid URL", status: 400, detail: "scheme not allowed", instance: "/api/v1/urls" };
console.log(JSON.stringify(req));
console.log(res.code, res.expiresAt === null ? "never expires" : res.expiresAt);
console.log(`${err.status} ${err.title}: ${err.detail}`);
```

**Output:**

```text
{"url":"https://docs.spring.io/spring-boot/index.html"}
KKqUoGk never expires
400 Invalid URL: scheme not allowed
```

**Java equivalent:**

```java
record CreateLinkRequest(String url, String alias, Instant expiresAt) {} // the project's request body (validation annotations left out)
record LinkResponse(String code, String shortUrl, String longUrl, Instant expiresAt) {} // the project's response body
LinkResponse r = new LinkResponse("KKqUoGk", "http://localhost:8080/KKqUoGk", "https://docs.spring.io/spring-boot/index.html", null); // what the controller returns
System.out.println(r.code() + " " + (r.expiresAt() == null ? "never expires" : r.expiresAt())); // KKqUoGk never expires
```

## 4. A fake Spring API and the typed client, end to end
> **In one line:** one fetch wrapper turns every non-2xx answer into an ApiError carrying the problem body and Retry-After, so screens only deal with data or one error type.
>
> **Picture:** one interpreter at the border who translates every reply, polite or not, into your language.

The server below is a few dozen lines of Node imitating the project's controller and `@RestControllerAdvice` (same paths, statuses, headers and problem+json bodies), so the client can be exercised without Java, a database or Redis. It allows four creates and then answers `429` with `Retry-After: 30`, like the project's token bucket in milestone M6. The client is the Day 10 wrapper, specialised for these endpoints.

**TypeScript:**

```ts
const http = require("node:http");
type Problem = { type: string; title: string; status: number; detail?: string; instance?: string };
type Stored = { code: string; longUrl: string; createdAt: string; expiresAt: string | null; clicks: number; ownerKey: string | null };
const store = new Map<string, Stored>();
let counter = 0, creates = 0;
const toBase62 = (n: number): string => { const a = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; let s = ""; do { s = a[n % 62] + s; n = Math.floor(n / 62); } while (n > 0); return s; };
function send(res: any, status: number, body?: unknown, headers: Record<string, string> = {}) {
  const json = body === undefined ? "" : JSON.stringify(body);
  const type = status >= 400 ? "application/problem+json" : "application/json";
  res.writeHead(status, body === undefined ? headers : { "content-type": type, ...headers }).end(json);
}
const problem = (status: number, title: string, instance: string, detail?: string): Problem => ({ type: "about:blank", title, status, ...(detail ? { detail } : {}), instance });
const server = http.createServer((req: any, res: any) => {
  let raw = "";
  req.on("data", (c: string) => (raw += c));
  req.on("end", () => {
    const path: string = req.url;
    const m = path.match(/^\/api\/v1\/urls\/([A-Za-z0-9_-]{1,16})$/);
    if (req.method === "POST" && path === "/api/v1/urls") {
      if (++creates > 4) return send(res, 429, problem(429, "Too Many Requests", path), { "retry-after": "30" });
      const body = JSON.parse(raw || "{}");
      if (!/^https?:\/\//i.test(body.url ?? "")) return send(res, 400, problem(400, "Invalid URL", path, "scheme not allowed"));
      const code = body.alias ?? toBase62(916132832 + counter++);
      if (store.has(code)) return send(res, 409, problem(409, "Conflict", path, "alias already in use"));
      store.set(code, { code, longUrl: body.url, createdAt: "2030-01-15T10:30:00Z", expiresAt: null, clicks: 0, ownerKey: req.headers["x-api-key"] ?? null });
      return send(res, 201, { code, shortUrl: "http://localhost:8080/" + code, longUrl: body.url, expiresAt: null }, { location: "/api/v1/urls/" + code });
    }
    if (m && req.method === "GET") {
      const l = store.get(m[1]);
      if (!l) return send(res, 404, problem(404, "Not Found", path));
      const { ownerKey, ...publicPart } = l;
      return send(res, 200, publicPart);
    }
    if (m && req.method === "DELETE") {
      const l = store.get(m[1]), key = req.headers["x-api-key"];
      if (!key) return send(res, 401, problem(401, "Unauthorized", path));
      if (!l) return send(res, 404, problem(404, "Not Found", path));
      if (l.ownerKey !== key) return send(res, 403, problem(403, "Forbidden", path));
      store.delete(m[1]);
      return send(res, 204);
    }
    const r = path.match(/^\/([A-Za-z0-9_-]{1,16})$/);
    if (r && req.method === "GET" && store.has(r[1])) { store.get(r[1])!.clicks++; return send(res, 302, undefined, { location: store.get(r[1])!.longUrl }); }
    send(res, 404, problem(404, "Not Found", path));
  });
});
type LinkResponse = { code: string; shortUrl: string; longUrl: string; expiresAt: string | null };
type LinkStats = { code: string; longUrl: string; createdAt: string; expiresAt: string | null; clicks: number };
class ApiError extends Error {
  status: number; problem: Problem; retryAfter: string | null;
  constructor(status: number, problem: Problem, retryAfter: string | null) { super(problem.title); this.status = status; this.problem = problem; this.retryAfter = retryAfter; }
}
function makeApi(base: string, apiKey: string | null) {
  async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
    const headers: Record<string, string> = { accept: "application/json" };
    if (body !== undefined) headers["content-type"] = "application/json";
    if (apiKey) headers["x-api-key"] = apiKey;
    const res = await fetch(base + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    if (!res.ok) throw new ApiError(res.status, await res.json(), res.headers.get("retry-after"));
    return (res.status === 204 ? null : await res.json()) as T;
  }
  return {
    createLink: (url: string, alias?: string) => call<LinkResponse>("POST", "/api/v1/urls", alias ? { url, alias } : { url }),
    getStats: (code: string) => call<LinkStats>("GET", "/api/v1/urls/" + code),
    deleteLink: (code: string) => call<null>("DELETE", "/api/v1/urls/" + code),
  };
}
server.listen(0, "127.0.0.1", async () => {
  const base = "http://127.0.0.1:" + server.address().port;
  const owner = makeApi(base, "placeholder-key-owner"), stranger = makeApi(base, "placeholder-key-other"), anonymous = makeApi(base, null);
  const show = async (label: string, p: Promise<unknown>) => {
    try { console.log(label.padEnd(22), "ok   ", JSON.stringify(await p)); }
    catch (e: any) { console.log(label.padEnd(22), "error", e.status, e.problem.title + (e.problem.detail ? ": " + e.problem.detail : "") + (e.retryAfter ? " (retry after " + e.retryAfter + " s)" : "")); }
  };
  await show("create", owner.createLink("https://example.com/docs"));
  await show("create with alias", owner.createLink("https://example.com/blog", "blog"));
  await show("alias taken", owner.createLink("https://example.com/other", "blog"));
  await show("bad scheme", owner.createLink("ftp://example.com"));
  await show("fifth create", owner.createLink("https://example.com/5"));
  const follow = await fetch(base + "/blog", { redirect: "manual" });
  console.log("follow /blog".padEnd(22), follow.status, follow.headers.get("location"));
  await show("stats", owner.getStats("blog"));
  await show("delete without key", anonymous.deleteLink("blog"));
  await show("delete, other key", stranger.deleteLink("blog"));
  await show("delete, owner key", owner.deleteLink("blog"));
  await show("stats after delete", owner.getStats("blog"));
  server.close();
});
```

**Output:**

```text
create                 ok    {"code":"100000","shortUrl":"http://localhost:8080/100000","longUrl":"https://example.com/docs","expiresAt":null}
create with alias      ok    {"code":"blog","shortUrl":"http://localhost:8080/blog","longUrl":"https://example.com/blog","expiresAt":null}
alias taken            error 409 Conflict: alias already in use
bad scheme             error 400 Invalid URL: scheme not allowed
fifth create           error 429 Too Many Requests (retry after 30 s)
follow /blog           302 https://example.com/blog
stats                  ok    {"code":"blog","longUrl":"https://example.com/blog","createdAt":"2030-01-15T10:30:00Z","expiresAt":null,"clicks":1}
delete without key     error 401 Unauthorized
delete, other key      error 403 Forbidden
delete, owner key      ok    null
stats after delete     error 404 Not Found
```

**Java equivalent:**

```java
// Java mirror of the client: one method that maps non-2xx answers to an exception carrying status and body
record ApiError(int status, String title) {} // what the screens receive on failure
int status = 409; String body = "alias already in use"; // pretend HTTP answer
Object result = status >= 200 && status < 300 ? body : new ApiError(status, body); // the wrapper's one decision
System.out.println(result); // ApiError[status=409, title=alias already in use]
```

Note the fifth call: the rejected `ftp://` request and the `409` both used up a token, because the fake checks the rate limit before validation. The real project behaves the same way, since its rate-limit filter runs before the controller. That is worth knowing when you test error screens: a test that sends several bad requests can get `429` instead of the `400` it expects, so reset the limiter between tests.

## 5. Early validation that mirrors UrlValidator
> **In one line:** repeat the cheap checks of the server's UrlValidator in the browser for instant feedback, but always handle the server's 400 too, because the server has the final word.
>
> **Picture:** a tailor checking your size before the fitting room, while the fitting room still decides.

Project step 4.1 rejects non-http(s) schemes, missing hosts, URLs longer than 2048 characters and links that point back at the shortener itself (to stop loops). The browser version below uses the standard `URL` parser, the same one the browser uses for links; the Java version uses `java.net.URI`. Practice problem P1 is a string-only version you can test exhaustively.

**TypeScript:**

```ts
const OWN_HOST = "localhost";
function checkUrl(input: string): string {
  const s = input.trim();
  if (s.length === 0) return "required";
  if (s.length > 2048) return "too long";
  let u: URL;
  try { u = new URL(s); } catch { return "not a URL"; }
  if (u.protocol !== "http:" && u.protocol !== "https:") return "scheme not allowed";
  if (!u.hostname) return "missing host";
  if (u.hostname === OWN_HOST) return "points to this service";
  return "ok";
}
for (const s of ["https://example.com/a?b=1", "  https://Example.com  ", "ftp://example.com", "javascript:alert(1)", "example.com", "http://localhost:8080/abc", "", "https://x.io/" + "a".repeat(2040)])
  console.log(JSON.stringify(s.length > 40 ? s.slice(0, 20) + "..." : s).padEnd(30), checkUrl(s));
```

**Output:**

```text
"https://example.com/a?b=1"    ok
"  https://Example.com  "      ok
"ftp://example.com"            scheme not allowed
"javascript:alert(1)"          scheme not allowed
"example.com"                  not a URL
"http://localhost:8080/abc"    points to this service
""                             required
"https://x.io/aaaaaaa..."      too long
```

**Java equivalent:**

```java
URI u = URI.create("ftp://example.com"); // java.net.URI, as in the project's UrlValidator
String verdict = !Set.of("http", "https").contains(u.getScheme()) ? "scheme not allowed" : u.getHost() == null ? "missing host" : "ok"; // same order of checks
System.out.println(verdict); // scheme not allowed
```

## 6. The create form as a reducer
> **In one line:** model the form as a small state machine (idle, submitting, success, error) driven by actions, so double submits and late responses cannot put the screen in an impossible state.
>
> **Picture:** a traffic light: it can only move along its wires, never show red and green at once.

This is the Day 9 `useReducer` pattern applied to the project. Two real bugs it prevents: a double click sending two `POST` requests (two short links for one URL), and a slow failed response arriving after the user already started editing. Practice problem P3 asks you to implement it with those guards.

**TypeScript:**

```ts
type State = { status: "idle" | "submitting" | "success" | "error"; url: string; error: string | null; shortUrl: string | null };
type Action = { type: "edit"; url: string } | { type: "submit" } | { type: "success"; shortUrl: string } | { type: "failure"; message: string };
const initial: State = { status: "idle", url: "", error: null, shortUrl: null };
function reducer(s: State, a: Action): State {
  switch (a.type) {
    case "edit": return { ...s, url: a.url, status: s.status === "submitting" ? s.status : "idle", error: null };
    case "submit": return s.status === "submitting" ? s : s.url.trim() === "" ? { ...s, status: "error", error: "required" } : { ...s, status: "submitting", error: null, shortUrl: null };
    case "success": return s.status === "submitting" ? { ...s, status: "success", shortUrl: a.shortUrl } : s;
    case "failure": return s.status === "submitting" ? { ...s, status: "error", error: a.message } : s;
  }
}
const actions: Action[] = [{ type: "submit" }, { type: "edit", url: "https://example.com" }, { type: "submit" }, { type: "submit" }, { type: "success", shortUrl: "http://localhost:8080/abc" }, { type: "failure", message: "late" }];
let s = initial;
for (const a of actions) { s = reducer(s, a); console.log(a.type.padEnd(8), s.status.padEnd(10), s.error ?? "", s.shortUrl ?? ""); }
```

**Output:**

```text
submit   error      required 
edit     idle        
submit   submitting  
submit   submitting  
success  success     http://localhost:8080/abc
failure  success     http://localhost:8080/abc
```

**Java equivalent:**

```java
enum Status { IDLE, SUBMITTING, SUCCESS, ERROR } // the same states as a Java enum
Status s = Status.SUBMITTING; // after the first submit
Status afterSecondSubmit = s == Status.SUBMITTING ? s : Status.SUBMITTING; // the double-submit guard
System.out.println(afterSecondSubmit); // SUBMITTING
```

## 7. Turning API errors into form messages
> **In one line:** map each status the create endpoint can return to a message next to the right input: 400 under the URL, 409 under the alias, 429 as a countdown, network and 5xx as a retry banner.
>
> **Picture:** a receptionist who knows which desk each complaint belongs to.

This specialises the Day 10 status table for the project's contract. The rule of thumb: show the server's `detail` when it is meant for users (validation messages), and a fixed friendly text plus a request id when it is not (500s).

**TypeScript:**

```ts
type Shown = { field: "url" | "alias" | null; text: string };
function toMessage(status: number, problem: { detail?: string } = {}, retryAfter: string | null = null): Shown {
  if (status === 0) return { field: null, text: "Cannot reach the server. Check your connection and try again." };
  if (status === 400) return { field: "url", text: problem.detail ? `Invalid URL: ${problem.detail}` : "Invalid URL" };
  if (status === 409) return { field: "alias", text: "That alias is taken. Try another one." };
  if (status === 429) return { field: null, text: `Too many links. Try again in ${/^\d+$/.test(retryAfter ?? "") ? retryAfter : 60} seconds.` };
  if (status >= 500) return { field: null, text: "Something went wrong on our side. Please try again." };
  return { field: null, text: "Unexpected response " + status };
}
console.log(toMessage(400, { detail: "scheme not allowed" }));
console.log(toMessage(409));
console.log(toMessage(429, {}, "30"));
console.log(toMessage(503));
console.log(toMessage(0));
```

**Output:**

```text
{ field: 'url', text: 'Invalid URL: scheme not allowed' }
{ field: 'alias', text: 'That alias is taken. Try another one.' }
{ field: null, text: 'Too many links. Try again in 30 seconds.' }
{
  field: null,
  text: 'Something went wrong on our side. Please try again.'
}
{
  field: null,
  text: 'Cannot reach the server. Check your connection and try again.'
}
```

**Java equivalent:**

```java
// Java: the server side of the same table lives in ApiErrors (@RestControllerAdvice) in project step 4.2
Map<Integer, String> fieldFor = Map.of(400, "url", 409, "alias"); // which input shows the message
System.out.println(fieldFor.getOrDefault(429, "banner")); // banner
```

## 8. The React components
> **In one line:** LinkForm owns the reducer and calls the API; LinkResult shows and copies the short URL; LinkStats loads stats for a code and offers delete; App wires the two routes.
>
> **Picture:** three shop counters: order here, collect here, returns here.

Shown, not run (needs React, React Router and Vite). Every pattern was practised earlier: controlled inputs and `useReducer` (Day 9), effects with cleanup (Day 8), conditional rendering and lists (Day 7), the API client (section 4), labels and live regions for screen readers (Day 2).

```tsx
// not run: needs React 19 and Vite from npm
import { useReducer, useState } from "react";
import { api, ApiError } from "../api/client";
import { reducer, initial } from "../state/createLink";
import { checkUrl } from "../validation";
import { toMessage } from "../api/messages";
export function LinkForm() {
  const [s, dispatch] = useReducer(reducer, initial);
  const [alias, setAlias] = useState("");
  async function onSubmit(e: React.FormEvent) {
    e.preventDefault();
    const local = checkUrl(s.url);
    if (local !== "ok") return dispatch({ type: "failure", message: local });
    dispatch({ type: "submit" });
    try {
      const link = await api.createLink(s.url.trim(), alias || undefined);
      dispatch({ type: "success", shortUrl: link.shortUrl });
    } catch (err) {
      const shown = err instanceof ApiError ? toMessage(err.status, err.problem, err.retryAfter) : toMessage(0);
      dispatch({ type: "failure", message: shown.text });
    }
  }
  return (
    <form onSubmit={onSubmit} noValidate>
      <label htmlFor="url">Long URL</label>
      <input id="url" type="url" value={s.url} onChange={(e) => dispatch({ type: "edit", url: e.target.value })} aria-invalid={s.status === "error"} aria-describedby="url-error" />
      <label htmlFor="alias">Alias (optional)</label>
      <input id="alias" value={alias} onChange={(e) => setAlias(e.target.value)} pattern="[A-Za-z0-9_-]{3,16}" />
      <button type="submit" disabled={s.status === "submitting"}>{s.status === "submitting" ? "Shortening..." : "Shorten"}</button>
      <p id="url-error" role="alert">{s.status === "error" ? s.error : ""}</p>
      {s.status === "success" && s.shortUrl && <LinkResult shortUrl={s.shortUrl} />}
    </form>
  );
}
function LinkResult({ shortUrl }: { shortUrl: string }) {
  const [copied, setCopied] = useState(false);
  return (
    <p aria-live="polite">
      <a href={shortUrl}>{shortUrl}</a>{" "}
      <button type="button" onClick={async () => { await navigator.clipboard.writeText(shortUrl); setCopied(true); }}>{copied ? "Copied" : "Copy"}</button>
    </p>
  );
}
```

```tsx
// not run: needs React 19 and Vite from npm
import { useEffect, useState } from "react";
import { useParams, useNavigate } from "react-router";
import { api, ApiError, type LinkStats as Stats } from "../api/client";
export function LinkStats() {
  const { code = "" } = useParams();
  const navigate = useNavigate();
  const [stats, setStats] = useState<Stats | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let ignore = false;
    api.getStats(code).then((s) => { if (!ignore) setStats(s); }).catch((e) => { if (!ignore) setError(e instanceof ApiError && e.status === 404 ? "No such link" : "Could not load stats"); });
    return () => { ignore = true; };
  }, [code]);
  if (error) return <p role="alert">{error}</p>;
  if (!stats) return <p>Loading...</p>;
  return (
    <section aria-labelledby="stats-title">
      <h2 id="stats-title">Stats for {stats.code}</h2>
      <dl><dt>Target</dt><dd>{stats.longUrl}</dd><dt>Clicks</dt><dd>{stats.clicks}</dd><dt>Created</dt><dd>{new Date(stats.createdAt).toLocaleString()}</dd></dl>
      <button onClick={async () => { await api.deleteLink(code); navigate("/"); }}>Delete</button>
    </section>
  );
}
```

**Java equivalent:**

```java
// not run: needs Spring Boot on the classpath
// The server-side counterpart is LinkController in project step 4.2: one handler per endpoint, thin, delegating to LinkService.
// React components are the same idea on the client: thin, delegating to the api module and the reducer.
```


## 9. Loading stats without races
> **In one line:** when the code in the URL changes quickly, ignore (or abort) the older request so a slow earlier answer cannot overwrite the newer one.
>
> **Picture:** cancelling the first taxi when you book a second, so two do not turn up.

The `ignore` flag in the component above is the Day 8 fix for this race. The runnable block reproduces it: two requests leave in order, the first one answers last, and only the guarded version shows the right code. `AbortController` additionally cancels the network request itself.

**TypeScript:**

```ts
const delay = (ms: number, v: string) => new Promise<string>((r) => setTimeout(() => r(v), ms));
const fetchStats = (code: string) => delay(code === "old" ? 30 : 10, "stats for " + code);
async function run(guarded: boolean) {
  let shown = "(none)";
  const cleanups: (() => void)[] = [];
  for (const code of ["old", "new"]) {
    cleanups.forEach((c) => c());
    let ignore = false;
    cleanups.push(() => { if (guarded) ignore = true; });
    fetchStats(code).then((s) => { if (!ignore) shown = s; });
  }
  await delay(50, "");
  console.log(guarded ? "with the ignore flag:" : "without a guard:     ", shown);
}
run(false).then(() => run(true));
```

**Output:**

```text
without a guard:      stats for old
with the ignore flag: stats for new
```

**Java equivalent:**

```java
// Java: the same race with CompletableFuture; keep a reference to the latest request and drop older results
AtomicLong latest = new AtomicLong(); long mine = latest.incrementAndGet(); latest.incrementAndGet(); // a newer request started
System.out.println(mine == latest.get() ? "apply" : "ignore stale result"); // ignore stale result
```

## 10. Remembering recent links in the browser
> **In one line:** keep the last few created links in localStorage so the user can find them again; store only public data, never the API key.
>
> **Picture:** a sticky note on your own monitor: handy, but anyone at your desk can read it.

Short URLs are public anyway, so `localStorage` is fine for them (Day 10, section 8 explains why tokens are different). Keep the list small, newest first, without duplicates, and survive corrupt data. The block uses a `Map` in place of `localStorage`, which exists only in browsers; the API is the same two calls, `getItem` and `setItem`, with string values. Practice problem P4 is this list with more operations.

**TypeScript:**

```ts
const storage = new Map<string, string>();
const localStorageLike = { getItem: (k: string) => storage.get(k) ?? null, setItem: (k: string, v: string) => void storage.set(k, v) };
const KEY = "recentLinks", MAX = 3;
function load(): string[] {
  try { const v = JSON.parse(localStorageLike.getItem(KEY) ?? "[]"); return Array.isArray(v) ? v : []; } catch { return []; }
}
function remember(code: string) {
  const next = [code, ...load().filter((c) => c !== code)].slice(0, MAX);
  localStorageLike.setItem(KEY, JSON.stringify(next));
}
for (const c of ["abc", "blog", "xyz", "abc", "docs"]) remember(c);
console.log(load());
localStorageLike.setItem(KEY, "{not json");
console.log("after corrupt data:", load());
```

**Output:**

```text
[ 'docs', 'abc', 'xyz' ]
after corrupt data: []
```

**Java equivalent:**

```java
Deque<String> recent = new ArrayDeque<>(); // like LinkedHashSet in access order, by hand
for (String c : List.of("abc", "blog", "xyz", "abc", "docs")) { recent.remove(c); recent.addFirst(c); while (recent.size() > 3) recent.removeLast(); } // newest first, capped
System.out.println(recent); // [docs, abc, xyz]
```

## 11. Development setup: two servers, one origin
> **In one line:** run Spring on 8080 and Vite on 5173, and let Vite proxy /api to Spring so the browser sees one origin and no CORS configuration is needed.
>
> **Picture:** a receptionist forwarding calls to the back office.

This is the Day 10 recommendation applied to the project. Redirects (`GET /{code}`) are tested against `localhost:8080` directly, because they belong to Spring, not to the app.

```bash
# not run: starts servers and downloads packages
./mvnw spring-boot:run                        # backend on http://localhost:8080 (project milestone M4)
cd frontend && npm ci && npm run dev          # frontend on http://localhost:5173, /api proxied to 8080
curl -i localhost:5173/api/v1/urls/abc        # through the proxy: same answer as port 8080
```

```ts
// not run: frontend/vite.config.ts needs vite and @vitejs/plugin-react
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
export default defineConfig({
  plugins: [react()],
  server: { proxy: { "/api": "http://localhost:8080" } },
  build: { outDir: "../src/main/resources/static", emptyOutDir: true },
});
```

**Java equivalent:**

```java
// not run: needs Spring Boot on the classpath
// If you skip the proxy, the project needs CORS for http://localhost:5173 instead (Day 10, section 4):
// registry.addMapping("/api/**").allowedOrigins("http://localhost:5173").allowedMethods("GET", "POST", "DELETE").allowedHeaders("Content-Type", "X-API-Key");
```


## 12. Testing the frontend against the contract
> **In one line:** unit-test the validator and reducer, component-test the form with a mocked client, and keep one end-to-end test that runs against the real Spring app.
>
> **Picture:** checking each brick, then one wall, then walking through the finished house once.

Shown, not run (needs Vitest and Testing Library). The runnable blocks in sections 4 to 10 are the same checks without a framework. On the backend side, the project's `@WebMvcTest` tests (step 4.2) pin the same contract from the other end, so a change on either side breaks a test.

```ts
// not run: frontend/src/state/createLink.test.ts needs vitest
import { describe, it, expect } from "vitest";
import { reducer, initial } from "./createLink";
describe("create form reducer", () => {
  it("ignores a second submit while the first is in flight", () => {
    const typed = reducer(initial, { type: "edit", url: "https://example.com" });
    const once = reducer(typed, { type: "submit" });
    expect(reducer(once, { type: "submit" })).toBe(once);
  });
  it("ignores a late failure after success", () => {
    let s = reducer(reducer(reducer(initial, { type: "edit", url: "https://x.io" }), { type: "submit" }), { type: "success", shortUrl: "http://localhost:8080/a" });
    expect(reducer(s, { type: "failure", message: "late" }).status).toBe("success");
  });
});
```

```tsx
// not run: needs React 19 and Vite from npm
// frontend/src/components/LinkForm.test.tsx needs vitest, @testing-library/react and msw
it("shows the alias error from a 409", async () => {
  server.use(http.post("/api/v1/urls", () => HttpResponse.json({ title: "Conflict", status: 409, detail: "alias already in use" }, { status: 409 })));
  render(<LinkForm />);
  await userEvent.type(screen.getByLabelText("Long URL"), "https://example.com");
  await userEvent.type(screen.getByLabelText("Alias (optional)"), "blog");
  await userEvent.click(screen.getByRole("button", { name: "Shorten" }));
  expect(await screen.findByRole("alert")).toHaveTextContent("That alias is taken");
});
```

**Java equivalent:**

```java
// not run: needs Spring Boot on the classpath
// @WebMvcTest(LinkController.class): mockMvc.perform(post("/api/v1/urls").contentType(JSON).content("{\"url\":\"https://example.com\",\"alias\":\"blog\"}")).andExpect(status().isConflict());
```


## 13. One jar: which requests go where
> **In one line:** when Spring serves the built app, every path must reach exactly one owner: /api to controllers, /assets to static files, short codes to the redirect, and app routes such as /stats/abc to index.html.
>
> **Picture:** a post room sorting letters into pigeonholes: one letter, one hole.

This is the one real conflict between the shortener and a single-page app: the project's redirect mapping `/{code}` matches `/stats` or `/about` too. Reserve the app's route names (the project's alias rule then rejects them as aliases), forward app routes to `index.html`, and keep `/assets/` for static files. The function below is the routing table; practice problem P2 tests it.

**TypeScript:**

```ts
const RESERVED = new Set(["stats", "about", "login"]);
function owner(method: string, path: string): string {
  if (path.startsWith("/api/")) return "api controller";
  if (path.startsWith("/assets/") || path === "/favicon.ico") return "static file (cached, hashed)";
  if (method !== "GET") return "404";
  if (path === "/" || path.startsWith("/stats/") || RESERVED.has(path.slice(1))) return "index.html (the React app)";
  if (/^\/[A-Za-z0-9_-]{1,16}$/.test(path)) return "redirect (302)";
  return "404";
}
for (const [m, p] of [["GET", "/"], ["GET", "/KKqUoGk"], ["GET", "/stats/KKqUoGk"], ["GET", "/stats"], ["POST", "/api/v1/urls"], ["GET", "/assets/index-fc787e30.js"], ["GET", "/a/b"], ["DELETE", "/KKqUoGk"]])
  console.log(m.padEnd(6), p.padEnd(26), owner(m, p));
```

**Output:**

```text
GET    /                          index.html (the React app)
GET    /KKqUoGk                   redirect (302)
GET    /stats/KKqUoGk             index.html (the React app)
GET    /stats                     index.html (the React app)
POST   /api/v1/urls               api controller
GET    /assets/index-fc787e30.js  static file (cached, hashed)
GET    /a/b                       404
DELETE /KKqUoGk                   404
```

**Java equivalent:**

```java
Set<String> reserved = Set.of("stats", "about", "login"); // app routes that may not become aliases
String path = "/stats"; // an incoming GET
String owner = reserved.contains(path.substring(1)) ? "forward:/index.html" : path.matches("/[A-Za-z0-9_-]{1,16}") ? "redirect" : "404"; // the same table in Java
System.out.println(owner); // forward:/index.html
```

The Spring side of the table, shown and not run:

```java
// not run: needs Spring Boot on the classpath
@Controller // forwards app routes to the single-page app; static files and /api are handled elsewhere
class SpaForwardController { // keeps deep links such as /stats/abc working after a browser refresh
    @GetMapping({"/", "/stats", "/about", "/login", "/stats/{code:[A-Za-z0-9_-]{1,16}}"}) String app() { return "forward:/index.html"; } // explicit app routes only
}
// and in the alias validation: if (Set.of("stats", "about", "login", "api", "assets").contains(alias)) throw new InvalidAliasException(alias); // reserved words
```

## 14. Building and packaging
> **In one line:** npm run build writes the app into src/main/resources/static, then mvn package puts it inside the jar; the Docker image from the project needs only one extra build stage.
>
> **Picture:** baking the bread (Vite), then packing it in the same box as the butter (the jar).

Two ways, both shown and not run. The simplest is a build script; the cleanest for CI is a multi-stage Dockerfile that builds the frontend in a Node image and copies `dist` into the Maven stage before `mvn package` (project milestone M9).

```bash
# not run: downloads packages and builds
cd frontend && npm ci && npm run build && cd ..   # writes ../src/main/resources/static (see vite.config.ts)
./mvnw -B package                                 # the jar now contains static/index.html and static/assets/
java -jar target/url-shortener.jar                # one process serves the app, the API and the redirects
curl -sI localhost:8080/ | head -1                # expected: HTTP/1.1 200 (index.html)
```

Extra Dockerfile stage in front of the project's Dockerfile (shown as text, not run):

```text
FROM node:24-alpine AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npx vite build --outDir /web/dist

# in the project's Maven build stage, before mvn package:
COPY --from=web /web/dist src/main/resources/static
```

**Java equivalent:**

```java
// not run: needs Spring Boot on the classpath
// Spring Boot serves classpath:/static automatically; add long caching for hashed files only:
// spring.web.resources.chain.strategy.content.enabled=true   (or set Cache-Control per path in a WebMvcConfigurer)
```


## 15. Cache headers for the packaged app
> **In one line:** serve hashed files from /assets with a one-year immutable cache and index.html with no-cache, so a deploy is visible on the next page load.
>
> **Picture:** printing the edition number on every book cover, and keeping only the catalogue at the front desk up to date.

This is Day 11, section 10, applied to the jar. The redirect responses are a separate concern: the project already uses `302` rather than `301` so browsers do not cache the target permanently.

**TypeScript:**

```ts
function cacheControl(path: string): string {
  if (/^\/assets\/.+-[A-Za-z0-9_-]{8}\.(js|css|svg|png|woff2)$/.test(path)) return "public, max-age=31536000, immutable";
  if (path === "/" || path.endsWith(".html")) return "no-cache";
  return "public, max-age=3600";
}
for (const p of ["/", "/index.html", "/assets/index-fc787e30.js", "/assets/index-a23d0f93.css", "/favicon.ico"]) console.log(p.padEnd(28), cacheControl(p));
```

**Output:**

```text
/                            no-cache
/index.html                  no-cache
/assets/index-fc787e30.js    public, max-age=31536000, immutable
/assets/index-a23d0f93.css   public, max-age=31536000, immutable
/favicon.ico                 public, max-age=3600
```

**Java equivalent:**

```java
// Spring: registry.addResourceHandler("/assets/**").addResourceLocations("classpath:/static/assets/").setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
Duration oneYear = Duration.ofDays(365); // the same max-age in seconds
System.out.println(oneYear.toSeconds()); // 31536000
```

## 16. CI for the whole project
> **In one line:** one pipeline: frontend install, lint, type check, tests and build, then the Maven build that packages everything, then the image.
>
> **Picture:** one assembly line with two halves and one quality gate at the end.

The project's GitHub Actions job (milestone M10) grows a few frontend steps before `mvn verify`. Shown, not run.

```bash
# not run: CI steps; need network access to npm and Maven repositories
npm ci --prefix frontend                       # exact frontend install
npm run lint --prefix frontend                 # ESLint
npx --prefix frontend tsc --noEmit -p frontend # type check
npm test --prefix frontend                     # Vitest
npm run build --prefix frontend                # writes src/main/resources/static
./mvnw -B verify                               # backend tests plus the jar that now includes the app
```

**Java equivalent:**

```java
// not run: needs Spring Boot on the classpath
// frontend-maven-plugin can run npm from inside mvn verify, so a single Maven command builds both halves
```


## 17. Milestones for the frontend half
> **In one line:** eight small milestones, each tied to a project milestone and a day of this track.
>
> **Picture:** the same staircase as the project, one flight for the frontend.

| # | Milestone | Done when | Needs project milestone | Day |
|---|---|---|---|---|
| F1 | scaffold with Vite and TypeScript, lint and test scripts | npm run lint and npm test pass on an empty app | none | 11 |
| F2 | types and API client | the client passes tests against MSW handlers | M4 (REST API) | 6, 10 |
| F3 | create form with validation and the reducer | double submit and late responses are covered by tests | M4 | 9 |
| F4 | error messages for 400, 409, 429 and 5xx | each error has a component test | M4, M6 (rate limiting) | 10 |
| F5 | stats screen with routing and delete | deep link /stats/abc works after refresh | M7 (click counting), M8 (API keys) | 8, 9 |
| F6 | accessibility pass | labels, alerts, focus and keyboard use checked | none | 2 |
| F7 | one jar: build into static, SPA forwarding, cache headers | java -jar serves app, API and redirects | M9 (Docker) | 11, 12 |
| F8 | CI and one end-to-end test | the pipeline is green and Playwright creates and follows a link | M10 (CI) | 11 |

## 18. Java habits that bite in a full-stack project
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Backend habit | Full-stack reality | Do this instead |
|---|---|---|
| the server validates, so the client need not | users want instant feedback | validate in both; the server decides |
| the client validates, so the server need not | anyone can call the API with curl | the server always validates |
| DTOs are defined once in Java | the client needs the same shapes | mirror or generate TypeScript types |
| one request, one response | users click twice and navigate away | guard double submits and ignore stale answers |
| errors are exceptions | the client sees status and problem+json | one ApiError type and a message table |
| the root path belongs to the API | the app and short codes share paths | reserve app route names and forward them |
| static files are an afterthought | the app is a set of cached files | immutable hashed assets, no-cache index.html |
| test the controller only | the contract has two ends | MockMvc on one side, MSW on the other |
| secrets in configuration | anything in the bundle is public | API keys typed by the user, never built in |
| 301 for redirects | browsers cache 301 forever | 302 as in the project |
| one deploy unit | frontend and backend can drift | build both in one pipeline and one jar or image |
| logs show everything | the browser has its own console and network tab | reproduce with DevTools open |

## 19. Scenarios: what would you do?
> **In one line:** twelve problems you will meet when you build this project.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | Refreshing /stats/abc gives a 404 page | Spring has no mapping for the app route | forward app routes to index.html |
| 2 | Opening /stats redirects to some random site | someone created the alias stats | reserve app route names as aliases |
| 3 | Two short links for one click | double submit | disable the button and guard in the reducer |
| 4 | Stats show the previous code for a moment | stale response overwrote the new one | ignore flag or AbortController in the effect |
| 5 | Every request fails with a CORS error in dev | calling :8080 directly without CORS config | use the Vite proxy or allow the dev origin |
| 6 | Bad URL error never appears after a few tries | the rate limiter answers 429 first | show the 429 countdown; reset the limiter in tests |
| 7 | Users see the old app after deploy | index.html cached | no-cache for index.html |
| 8 | Copy button does nothing on staging | the Clipboard API needs a secure context (HTTPS) | serve staging over HTTPS; fall back to selecting the text |
| 9 | Delete returns 401 although a key was typed | the header name differs from X-API-Key | one constant for the header name; a test for it |
| 10 | Dates in stats are off by hours | ISO string shown without conversion | format with toLocaleString or Intl.DateTimeFormat |
| 11 | Jar is 40 MB bigger than expected | node_modules copied into static | copy only dist; check the jar contents |
| 12 | The front page works but a click on a short link shows the app | the SPA fallback catches every path | forward only explicit app routes, never all paths |

## 20. Explaining the project in an interview
> **In one line:** a two-minute story: what it does, how the halves talk, the three trickiest decisions, and what you would do next.
>
> **Picture:** a guided tour that stops only at the interesting rooms.

**Q1. Walk me through the architecture.**

<details><summary>Answer</summary>

A React and TypeScript single-page app built with Vite, served as static files by the Spring Boot service that also exposes the REST API and the redirect endpoint; PostgreSQL stores links and Redis caches lookups. In development Vite proxies /api to Spring, so there is one origin and no CORS.

</details>

**Q2. How does the frontend handle errors?**

<details><summary>Answer</summary>

One fetch wrapper turns non-2xx responses into an ApiError with the problem+json body and Retry-After; a table maps 400 to the URL field, 409 to the alias field, 429 to a countdown and 5xx to a retry banner.

</details>

**Q3. How did you avoid duplicate links from double clicks?**

<details><summary>Answer</summary>

The form is a reducer whose submit action is ignored while a request is in flight, and the button is disabled; late responses are ignored unless the form is still submitting.

</details>

**Q4. How do short codes and app routes coexist?**

<details><summary>Answer</summary>

App route names are reserved words that cannot be aliases, Spring forwards only those routes to index.html, everything under /api and /assets has its own handler, and any other single segment is treated as a code.

</details>

**Q5. Where is the API key kept?**

<details><summary>Answer</summary>

Users type it when they delete; it is held in memory for the session and never stored in localStorage or built into the bundle.

</details>

**Q6. How is it tested?**

<details><summary>Answer</summary>

Unit tests for the validator and reducer, component tests with a mocked client, MockMvc tests on the Spring side for the same contract, and one Playwright test that creates and follows a link against the real jar.

</details>

**Q7. What would you do next?**

<details><summary>Answer</summary>

Generate the TypeScript types from the OpenAPI document, add an expiry date picker with time-zone handling, and add a small dashboard that polls click counts.

</details>

## 21. Track complete: what to do next
> **In one line:** solve the Day 12 set, then use the revision folder; then build the frontend half of the project for real.
>
> **Picture:** graduation day, with homework.

Practice set: [Day 12 practice problems](day-12-practice-problems.md). Previous: [Day 11](day-11-testing-and-build-tools.md). The project this day builds on: [Project 01: URL shortener](../projects/01-url-shortener.md). Revision: [revision plan](revision/revision-plan.md). Track index: [INDEX](INDEX.md).
