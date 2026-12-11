# Frontend Day 10: Calling a Spring Boot API (CORS, JWT Storage Trade-offs, CSRF, Error Handling)

**Goal:** connect a React app on `http://localhost:5173` to a Spring Boot API on `http://localhost:8080` safely: understand why the browser blocks the call at first (CORS), how to authenticate (sessions, JWT, refresh tokens), where to keep tokens and why each choice is a trade-off, how CSRF protection works with cookies, and how to turn Spring's error responses into good screens. You know the server side; today is the browser's side of the same requests.

**Facts used today (from official docs, read without saving):**
- **MDN Web Docs, CORS:** browsers apply the same-origin policy to `fetch`; an origin is scheme + host + port; a cross-origin request is "simple" (no preflight) only with method GET, HEAD or POST, only CORS-safelisted headers (`Accept`, `Accept-Language`, `Content-Language`, `Content-Type`, and a single-range `Range`), and a `Content-Type` of `application/x-www-form-urlencoded`, `multipart/form-data` or `text/plain`; anything else sends an `OPTIONS` preflight first; for credentialed requests the server must answer with an explicit origin, not `*`, plus `Access-Control-Allow-Credentials: true`; `Access-Control-Max-Age` caches a preflight (default 5 seconds); JavaScript only sees "an error occurred" when CORS fails, the details are in the browser console.
- **MDN, cookies:** `HttpOnly` cookies are not readable by JavaScript; `Secure` cookies travel only over HTTPS; `SameSite=Lax` (some browsers, Chromium first, use Lax when the attribute is missing, so set it explicitly) blocks cookies on most cross-site sub-requests, `Strict` blocks all cross-site sending, and `None` requires `Secure`.
- **Spring Security reference, CSRF:** CSRF protection is on by default for unsafe methods such as POST; `CookieCsrfTokenRepository` writes the token to a cookie named `XSRF-TOKEN` and reads it from the `X-XSRF-TOKEN` header (or the `_csrf` parameter); `CookieCsrfTokenRepository.withHttpOnlyFalse()` lets JavaScript read that cookie.
- **Spring Framework reference, CORS and error responses:** CORS can be configured per controller with `@CrossOrigin` or globally with `WebMvcConfigurer.addCorsMappings` (and through `http.cors()` when Spring Security is used); `ProblemDetail` implements RFC 9457 "problem details" (`type`, `title`, `status`, `detail`, `instance`, served as `application/problem+json`).
- **RFC 7519 (JWT):** a JSON Web Token is three base64url parts, header.payload.signature; registered claims include `exp` (expiry, seconds since the epoch), `nbf`, `iat`, `sub` and `iss`.

**How this note was verified:** every JavaScript block was run with node v24.22.1 and its real output is pasted below it. Network examples talk only to tiny servers started inside the same script on 127.0.0.1 and closed at the end. Node is not a browser, so it does not enforce CORS; the CORS blocks print the headers a browser would check, and a small function applies the browser's rules. Spring code needs Spring jars, which are not on this machine, so Spring blocks are marked "not run"; every plain Java equivalent was compiled with JDK 21. Secrets in examples are obvious placeholders.

## 1. Two origins: why the browser gets involved
> **In one line:** the React dev server (localhost:5173) and Spring (localhost:8080) are different origins because the port differs; the browser lets the page read a cross-origin response only if the server allows it.
>
> **Picture:** two flats in the same building with different door numbers: the caretaker still asks before passing parcels between them.

The same-origin policy protects users: a random site's JavaScript must not read your bank's API responses using your cookies. An origin is scheme + host + port, so `http://localhost:5173` and `http://localhost:8080` differ, and so do `http` and `https`. The request may still reach Spring; what the browser blocks is the page reading the response (and, for preflighted requests, sending the real request at all). Postman and curl ignore CORS because they are not browsers.

**JavaScript:**

```js
const origin = (u) => new URL(u).origin;
const pairs = [
  ["http://localhost:5173/app", "http://localhost:8080/api/links"],
  ["http://localhost:8080/", "http://localhost:8080/api/links"],
  ["https://app.example.com", "https://api.example.com/links"],
  ["http://example.com", "https://example.com"],
  ["https://example.com:443/a", "https://example.com/b"],
];
for (const [page, api] of pairs) console.log(origin(page).padEnd(26), "->", origin(api).padEnd(26), origin(page) === origin(api) ? "same origin" : "cross-origin: CORS applies");
```

**Output:**

```text
http://localhost:5173      -> http://localhost:8080      cross-origin: CORS applies
http://localhost:8080      -> http://localhost:8080      same origin
https://app.example.com    -> https://api.example.com    cross-origin: CORS applies
http://example.com         -> https://example.com        cross-origin: CORS applies
https://example.com        -> https://example.com        same origin
```

**Java equivalent:**

```java
URI page = URI.create("http://localhost:5173/app"), api = URI.create("http://localhost:8080/api/links"); // two URLs
boolean same = page.getScheme().equals(api.getScheme()) && page.getHost().equals(api.getHost()) && page.getPort() == api.getPort(); // scheme + host + port
System.out.println(same ? "same origin" : "cross-origin"); // cross-origin
```

## 2. Simple requests versus preflighted requests
> **In one line:** GET, HEAD and POST with only safelisted headers and form-like content types go straight out; JSON bodies, PUT, DELETE or an Authorization header trigger an OPTIONS preflight first.
>
> **Picture:** knocking before entering: a quick delivery goes straight to the letterbox, a big parcel needs the door opened first.

Almost every real API call from React is preflighted, because `Content-Type: application/json` and `Authorization: Bearer ...` are not safelisted. The preflight asks "may I send PUT with these headers from this origin?" and Spring must answer the `OPTIONS` request (Spring Security must let it through without authentication). Practice problem P1 implements the rule.

**JavaScript:**

```js
const SAFE_HEADERS = ["accept", "accept-language", "content-language", "content-type"];
const SAFE_TYPES = ["application/x-www-form-urlencoded", "multipart/form-data", "text/plain"];
function needsPreflight(method, headers = {}) {
  if (!["GET", "HEAD", "POST"].includes(method)) return true;
  for (const [name, value] of Object.entries(headers)) {
    const n = name.toLowerCase();
    if (!SAFE_HEADERS.includes(n)) return true;
    if (n === "content-type" && !SAFE_TYPES.includes(value.split(";")[0].trim().toLowerCase())) return true;
  }
  return false;
}
console.log("GET /api/links                ", needsPreflight("GET"));
console.log("POST form data                ", needsPreflight("POST", { "Content-Type": "application/x-www-form-urlencoded" }));
console.log("POST JSON                     ", needsPreflight("POST", { "Content-Type": "application/json" }));
console.log("GET with Authorization        ", needsPreflight("GET", { Authorization: "Bearer placeholder-token" }));
console.log("DELETE                        ", needsPreflight("DELETE"));
console.log("POST text/plain; charset=utf-8", needsPreflight("POST", { "content-type": "text/plain; charset=utf-8" }));
```

**Output:**

```text
GET /api/links                 false
POST form data                 false
POST JSON                      true
GET with Authorization         true
DELETE                         true
POST text/plain; charset=utf-8 false
```

**Java equivalent:**

```java
Set<String> safe = Set.of("accept", "accept-language", "content-language", "content-type"); // safelisted header names
Map<String, String> headers = Map.of("Content-Type", "application/json"); // a JSON call
boolean preflight = headers.keySet().stream().anyMatch(h -> !safe.contains(h.toLowerCase())) || !headers.getOrDefault("Content-Type", "text/plain").startsWith("text/plain"); // simplified rule
System.out.println(preflight); // true
```

## 3. A preflight on the wire
> **In one line:** the browser sends OPTIONS with Origin, Access-Control-Request-Method and Access-Control-Request-Headers; the server answers with the allowed origin, methods, headers and a max age.
>
> **Picture:** a phone call to ask "can I come round with three friends?" before you set off.

Below, a tiny local server plays Spring's role and a raw HTTP client plays the browser. The browser then checks the answer: is my origin allowed, is my method listed, is every header I want listed? If so it sends the real request; if not, the real request is never sent and `fetch` rejects with a `TypeError`. `Vary: Origin` tells caches that the answer depends on the origin.

**JavaScript:**

```js
const http = require("node:http");
const ALLOWED = ["http://localhost:5173"];
const server = http.createServer((req, res) => {
  const origin = req.headers.origin;
  if (ALLOWED.includes(origin)) {
    res.setHeader("Access-Control-Allow-Origin", origin);
    res.setHeader("Vary", "Origin");
    res.setHeader("Access-Control-Allow-Credentials", "true");
  }
  if (req.method === "OPTIONS") {
    res.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE");
    res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization, X-XSRF-TOKEN");
    res.setHeader("Access-Control-Max-Age", "3600");
    res.writeHead(204).end();
  } else res.writeHead(200, { "content-type": "application/json" }).end('{"ok":true}');
});
function preflight(port, origin) {
  return new Promise((resolve) => {
    http.request({ host: "127.0.0.1", port, method: "OPTIONS", path: "/api/links/abc", headers: { Origin: origin, "Access-Control-Request-Method": "PUT", "Access-Control-Request-Headers": "content-type, authorization" } }, (res) => {
      res.resume();
      resolve({ status: res.statusCode, allowOrigin: res.headers["access-control-allow-origin"] ?? "(none)", methods: res.headers["access-control-allow-methods"], maxAge: res.headers["access-control-max-age"] });
    }).end();
  });
}
server.listen(0, "127.0.0.1", async () => {
  const port = server.address().port;
  for (const origin of ["http://localhost:5173", "https://evil.example"]) {
    const r = await preflight(port, origin);
    const browserAllows = r.allowOrigin === origin && r.methods.includes("PUT");
    console.log(origin.padEnd(22), r, "-> browser sends the PUT:", browserAllows);
  }
  server.close();
});
```

**Output:**

```text
http://localhost:5173  {
  status: 204,
  allowOrigin: 'http://localhost:5173',
  methods: 'GET, POST, PUT, DELETE',
  maxAge: '3600'
} -> browser sends the PUT: true
https://evil.example   {
  status: 204,
  allowOrigin: '(none)',
  methods: 'GET, POST, PUT, DELETE',
  maxAge: '3600'
} -> browser sends the PUT: false
```

**Java equivalent:**

```java
HttpRequest preflight = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/api/links/abc")) // placeholder local URL
    .method("OPTIONS", HttpRequest.BodyPublishers.noBody()) // the preflight method
    .header("Access-Control-Request-Method", "PUT").build(); // what the browser would ask (Java's client does not enforce CORS; Origin is a restricted header it sets itself)
System.out.println(preflight.method() + " " + preflight.headers().map()); // OPTIONS {...}
```

## 4. Configuring CORS in Spring Boot
> **In one line:** allow exactly your frontend origins, the methods and headers you use, and credentials only if you use cookies; with Spring Security, enable cors() so preflights are answered before authentication.
>
> **Picture:** a guest list at the door, written once for the whole building.

Three places, from narrowest to widest. With Spring Security, CORS must be handled by Security's filter chain (`http.cors(...)`), otherwise the unauthenticated `OPTIONS` preflight gets a 401 and the browser reports a CORS error that is really an auth error. Do not use `allowedOrigins("*")` together with `allowCredentials(true)`: browsers reject it and Spring refuses that combination (use `allowedOriginPatterns` if you truly need wildcards). Practice problem P2 evaluates such a configuration.

```java
// not run: needs Spring Boot and Spring Security on the classpath
@CrossOrigin(origins = "http://localhost:5173") // 1) one controller
@RestController @RequestMapping("/api/links") class LinkController { } // the annotated controller
@Configuration class WebConfig implements WebMvcConfigurer { // 2) global Spring MVC config
    @Override public void addCorsMappings(CorsRegistry r) { r.addMapping("/api/**").allowedOrigins("http://localhost:5173").allowedMethods("GET", "POST", "PUT", "DELETE").allowCredentials(true).maxAge(3600); } // explicit origin with credentials
} // end WebConfig
@Bean SecurityFilterChain api(HttpSecurity http) throws Exception { return http.cors(Customizer.withDefaults()).authorizeHttpRequests(a -> a.anyRequest().authenticated()).build(); } // 3) Security answers preflights first
@Bean CorsConfigurationSource corsConfigurationSource() { CorsConfiguration c = new CorsConfiguration(); c.setAllowedOrigins(List.of("http://localhost:5173")); c.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE")); c.setAllowedHeaders(List.of("Content-Type", "Authorization", "X-XSRF-TOKEN")); c.setAllowCredentials(true); UrlBasedCorsConfigurationSource s = new UrlBasedCorsConfigurationSource(); s.registerCorsConfiguration("/api/**", c); return s; } // used by http.cors()
```

**JavaScript (what the browser does with the answer):** the decision rules for reading a response, applied to four server answers.

```js
function browserMayRead({ requestOrigin, credentials }, h) {
  const acao = h["access-control-allow-origin"];
  if (!acao) return "blocked: no Access-Control-Allow-Origin";
  if (acao === "*") return credentials ? "blocked: * is not allowed with credentials" : "allowed";
  if (acao !== requestOrigin) return `blocked: ${acao} is not ${requestOrigin}`;
  if (credentials && h["access-control-allow-credentials"] !== "true") return "blocked: credentials not allowed";
  return "allowed";
}
const req = { requestOrigin: "http://localhost:5173", credentials: true };
console.log(browserMayRead(req, {}));
console.log(browserMayRead(req, { "access-control-allow-origin": "*" }));
console.log(browserMayRead({ ...req, credentials: false }, { "access-control-allow-origin": "*" }));
console.log(browserMayRead(req, { "access-control-allow-origin": "http://localhost:5173", "access-control-allow-credentials": "true" }));
console.log(browserMayRead(req, { "access-control-allow-origin": "http://localhost:3000", "access-control-allow-credentials": "true" }));
```

**Output:**

```text
blocked: no Access-Control-Allow-Origin
blocked: * is not allowed with credentials
allowed
allowed
blocked: http://localhost:3000 is not http://localhost:5173
```

## 5. The alternative: one origin through a proxy
> **In one line:** in development, the Vite dev server can proxy /api to Spring so the browser sees a single origin and CORS disappears; in production, serve the app and the API from one origin too.
>
> **Picture:** a receptionist who forwards your questions to the back office, so you only ever talk to the front desk.

With a proxy, the page calls `/api/links` on `localhost:5173`, and Vite forwards it to `localhost:8080`. Cookies, CSRF and redirects then behave as in production. In production, either Spring serves the built files from `src/main/resources/static` (Day 12), or a reverse proxy (nginx, a cloud load balancer) routes `/api` to Spring and everything else to the static files. Either way, no CORS configuration is needed.

```js
// not run: vite.config.ts in the frontend project (needs Vite from npm)
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
export default defineConfig({
  plugins: [react()],
  server: { port: 5173, proxy: { "/api": { target: "http://localhost:8080", changeOrigin: true } } },
});
```

**Java equivalent:**

```java
// not run: the same idea on the Java side is a gateway route, for example Spring Cloud Gateway
// spring.cloud.gateway.routes[0].uri=http://localhost:8080  spring.cloud.gateway.routes[0].predicates[0]=Path=/api/**
```


## 6. Sending cookies: credentials and SameSite
> **In one line:** fetch sends cookies cross-origin only with credentials: "include", and only if the server allows credentials for that exact origin and the cookie's SameSite rule permits it.
>
> **Picture:** a hotel key card that works only in the hotel that issued it, unless the hotel says otherwise.

Same-origin requests send cookies by default (`credentials: "same-origin"`). For cross-origin cookie authentication you need all of: `credentials: "include"` in fetch, `Access-Control-Allow-Credentials: true` with an explicit origin, and a cookie whose `SameSite` allows it. Note that `localhost:5173` and `localhost:8080` are cross-origin but same-site (site ignores the port), so `SameSite=Lax` cookies are still sent between them; `app.example.com` and `api.example.com` are also same-site, while `example.com` and `example.org` are cross-site.

**JavaScript:**

```js
function cookieSent({ sameSite, secure, https, sameSiteRequest, topLevelNavigation, method }) {
  if (secure && !https) return false;
  if (sameSiteRequest) return true;
  if (sameSite === "Strict") return false;
  if (sameSite === "Lax") return topLevelNavigation && method === "GET";
  return sameSite === "None" && secure;
}
const cases = [
  ["Lax, localhost:5173 -> :8080 (same site)", { sameSite: "Lax", secure: false, https: false, sameSiteRequest: true }],
  ["Lax, fetch from another site", { sameSite: "Lax", secure: true, https: true, sameSiteRequest: false, topLevelNavigation: false, method: "POST" }],
  ["Lax, link click from another site", { sameSite: "Lax", secure: true, https: true, sameSiteRequest: false, topLevelNavigation: true, method: "GET" }],
  ["None; Secure, fetch from another site", { sameSite: "None", secure: true, https: true, sameSiteRequest: false, topLevelNavigation: false, method: "POST" }],
  ["Strict, link click from another site", { sameSite: "Strict", secure: true, https: true, sameSiteRequest: false, topLevelNavigation: true, method: "GET" }],
];
for (const [label, c] of cases) console.log(label.padEnd(40), cookieSent(c) ? "cookie sent" : "cookie NOT sent");
```

**Output:**

```text
Lax, localhost:5173 -> :8080 (same site) cookie sent
Lax, fetch from another site             cookie NOT sent
Lax, link click from another site        cookie sent
None; Secure, fetch from another site    cookie sent
Strict, link click from another site     cookie NOT sent
```

**Java equivalent:**

```java
// Spring Boot sets these attributes on the session cookie with properties, shown as Java constants here
String sessionCookie = "JSESSIONID=placeholder; Path=/; HttpOnly; Secure; SameSite=Lax"; // server.servlet.session.cookie.same-site=lax
System.out.println(sessionCookie.contains("HttpOnly") + " " + sessionCookie.contains("SameSite=Lax")); // true true
```

## 7. Authentication options: sessions versus tokens
> **In one line:** a session keeps the login on the server and gives the browser a cookie id; a JWT puts signed claims in the token itself, so any server with the key can verify it without a lookup.
>
> **Picture:** a cloakroom ticket (the coat stays with the attendant) versus a signed letter of introduction (everything is in the letter).

For a React app served from the same site as its Spring API, a session cookie (`HttpOnly`, `Secure`, `SameSite`) with CSRF protection is simple and robust. JWTs suit separate APIs, mobile clients and microservices; their weak points are revocation (a stolen token works until `exp`) and storage in the browser (section 8). A JWT is signed, not encrypted: anyone can read the payload, so never put secrets in it. Below, a token is built and verified with HMAC-SHA256 using node's built-in crypto module.

**JavaScript:**

```js
const crypto = require("node:crypto");
const b64url = (s) => Buffer.from(s).toString("base64url");
const SECRET = "placeholder-secret-for-teaching-only";
function sign(payload) {
  const head = b64url(JSON.stringify({ alg: "HS256", typ: "JWT" })), body = b64url(JSON.stringify(payload));
  const sig = crypto.createHmac("sha256", SECRET).update(`${head}.${body}`).digest("base64url");
  return `${head}.${body}.${sig}`;
}
function verify(token, nowSec) {
  const [head, body, sig] = token.split(".");
  const expected = crypto.createHmac("sha256", SECRET).update(`${head}.${body}`).digest("base64url");
  if (sig.length !== expected.length || !crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(expected))) return "bad signature";
  const claims = JSON.parse(Buffer.from(body, "base64url").toString());
  return claims.exp <= nowSec ? "expired" : `valid for ${claims.sub}, roles ${claims.roles}`;
}
const now = 1_900_000_000;
const token = sign({ sub: "asha", roles: ["USER"], iat: now, exp: now + 900 });
console.log(token.split(".").map((p) => p.length), "<- three base64url parts");
console.log("payload anyone can read:", JSON.parse(Buffer.from(token.split(".")[1], "base64url")));
console.log(verify(token, now + 60));
console.log(verify(token, now + 901));
const [h, b, s] = token.split(".");
const forged = [h, b64url(JSON.stringify({ sub: "asha", roles: ["ADMIN"], iat: now, exp: now + 900 })), s].join(".");
console.log(verify(forged, now + 60));
```

**Output:**

```text
[ 36, 87, 43 ] <- three base64url parts
payload anyone can read: { sub: 'asha', roles: [ 'USER' ], iat: 1900000000, exp: 1900000900 }
valid for asha, roles USER
expired
bad signature
```

**Java equivalent:**

```java
javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256"); // the same HMAC on the Java side
mac.init(new javax.crypto.spec.SecretKeySpec("placeholder-secret-for-teaching-only".getBytes(), "HmacSHA256")); // placeholder key
String head = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes()); // header part
String body = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"asha\"}".getBytes()); // payload part
String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((head + "." + body).getBytes())); // signature part
System.out.println(head + "." + body + "." + sig); // a real HS256 JWT; Spring Security's resource server verifies these
```

## 8. Where to keep the token: the trade-offs
> **In one line:** every storage option trades one risk for another; the usual recommendation is an HttpOnly cookie (with CSRF protection) or an access token kept only in memory with a refresh token in an HttpOnly cookie.
>
> **Picture:** deciding where to keep your house key: in your pocket, under the mat, or with the concierge.

| Where | Readable by injected script (XSS)? | Sent automatically (CSRF risk)? | Survives refresh? | Verdict |
|---|---|---|---|---|
| localStorage | yes, any script can steal it | no | yes | simple but an XSS steals the token for its whole lifetime |
| sessionStorage | yes | no | per tab only | same XSS risk, less convenient |
| JavaScript memory (a variable) | only while the attacker runs in the page | no | no | good for short access tokens; pair with a refresh cookie |
| HttpOnly cookie | no, script cannot read it | yes, so add SameSite and CSRF tokens | yes | strong default for same-site apps |
| non-HttpOnly cookie | yes | yes | yes | worst of both; avoid for tokens |

Two clarifications. First, XSS is game over in any design (an attacker running script in your page can make requests as the user), but HttpOnly at least stops the token from being copied and used elsewhere later. Second, CSRF only matters for credentials the browser attaches by itself (cookies), which is why cookie-based designs need `SameSite` plus Spring Security's CSRF token (section 10). The simulation below shows what an injected script can read in each design.

```js
const browser = {
  localStorage: new Map([["token", "eyJ...access-token-in-localStorage"]]),
  cookies: [{ name: "refresh", value: "opaque-refresh-token", httpOnly: true }, { name: "theme", value: "dark", httpOnly: false }],
  memory: { accessToken: "eyJ...access-token-in-memory" },
};
const documentCookie = () => browser.cookies.filter((c) => !c.httpOnly).map((c) => `${c.name}=${c.value}`).join("; ");
function injectedScript() {
  return { fromLocalStorage: browser.localStorage.get("token"), fromDocumentCookie: documentCookie() };
}
console.log("what an XSS payload can read:", injectedScript());
console.log("HttpOnly refresh cookie readable by script:", documentCookie().includes("refresh"));
console.log("memory token survives a page refresh:", false, "(the variable is gone, so the app calls /auth/refresh with the cookie)");
```

**Output:**

```text
what an XSS payload can read: {
  fromLocalStorage: 'eyJ...access-token-in-localStorage',
  fromDocumentCookie: 'theme=dark'
}
HttpOnly refresh cookie readable by script: false
memory token survives a page refresh: false (the variable is gone, so the app calls /auth/refresh with the cookie)
```

**Java equivalent:**

```java
record ResponseCookieLike(String name, String value, boolean httpOnly, boolean secure, String sameSite) {} // a local stand-in for Spring's ResponseCookie
ResponseCookieLike refresh = new ResponseCookieLike("refresh", "opaque-refresh-token", true, true, "Strict"); // what Spring's ResponseCookie.from(...).httpOnly(true).secure(true).sameSite("Strict") builds
System.out.println(refresh); // the browser stores it; JavaScript can never read it
```


## 9. Access and refresh tokens, with a single refresh
> **In one line:** keep a short-lived access token in memory and a long-lived refresh token in an HttpOnly cookie; on a 401, refresh once and retry, and make concurrent requests share that one refresh.
>
> **Picture:** a day pass you can renew at the front desk with your membership card, without queueing twice when friends arrive together.

Without "single flight", five requests that fail at once trigger five refresh calls, and with refresh-token rotation four of them fail and log the user out. The fix is to keep the refresh promise and let every waiting request await it. Practice problem P4 counts refreshes for a timeline.

**JavaScript:**

```js
let accessToken = null, refreshing = null, refreshCalls = 0;
const server = {
  async refresh() { refreshCalls++; await new Promise((r) => setTimeout(r, 10)); return `access-${refreshCalls}`; },
  async get(path, token) { await new Promise((r) => setTimeout(r, 2)); return token === `access-${refreshCalls}` && token ? { status: 200, body: `${path} ok` } : { status: 401 }; },
};
function refreshOnce() {
  refreshing ??= server.refresh().then((t) => { accessToken = t; return t; }).finally(() => { refreshing = null; });
  return refreshing;
}
async function api(path) {
  let res = await server.get(path, accessToken);
  if (res.status === 401) { await refreshOnce(); res = await server.get(path, accessToken); }
  return res.body ?? `failed ${res.status}`;
}
(async () => {
  console.log(await Promise.all(["/api/links", "/api/me", "/api/stats"].map(api)));
  console.log("refresh calls:", refreshCalls);
  console.log(await api("/api/links"), "| refresh calls still:", refreshCalls);
})();
```

**Output:**

```text
[ '/api/links ok', '/api/me ok', '/api/stats ok' ]
refresh calls: 1
/api/links ok | refresh calls still: 1
```

**Java equivalent:**

```java
CompletableFuture<String>[] inFlight = new CompletableFuture[1]; // the shared refresh, like the refreshing promise
Supplier<CompletableFuture<String>> refreshOnce = () -> { synchronized (inFlight) { if (inFlight[0] == null) inFlight[0] = CompletableFuture.supplyAsync(() -> "access-1"); return inFlight[0]; } }; // single flight
System.out.println(refreshOnce.get().join() + " " + (refreshOnce.get() == refreshOnce.get())); // access-1 true
```

## 10. CSRF protection with cookies
> **In one line:** when the browser sends credentials automatically, another site can trigger requests with them; Spring Security requires a CSRF token that only your own page can read and send back in a header.
>
> **Picture:** a secret handshake: the club recognises your face (cookie), but also asks for today's password, which strangers do not know.

With `CookieCsrfTokenRepository.withHttpOnlyFalse()`, Spring sets a readable `XSRF-TOKEN` cookie; your fetch wrapper copies it into the `X-XSRF-TOKEN` header for POST, PUT, PATCH and DELETE. An attacker's site can make the browser send your cookies, but cannot read the token, so its forged request fails with 403. Pure bearer-token APIs (Authorization header, no cookies) do not need CSRF tokens because browsers never attach that header by themselves.

**JavaScript:**

```js
const serverSession = { csrf: "c5e1-placeholder" };
function springCsrfFilter(req) {
  if (["GET", "HEAD", "OPTIONS"].includes(req.method)) return 200;
  return req.headers["X-XSRF-TOKEN"] === serverSession.csrf ? 200 : 403;
}
const documentCookie = "XSRF-TOKEN=c5e1-placeholder; theme=dark";
const readCookie = (name) => documentCookie.split("; ").find((c) => c.startsWith(name + "="))?.split("=")[1];
const ourApp = { method: "POST", headers: { "X-XSRF-TOKEN": readCookie("XSRF-TOKEN") } };
const attackerSite = { method: "POST", headers: {} };
console.log("our app POST:", springCsrfFilter(ourApp));
console.log("forged POST from another site (cookies sent, token unknown):", springCsrfFilter(attackerSite));
console.log("GET needs no token:", springCsrfFilter({ method: "GET", headers: {} }));
```

**Output:**

```text
our app POST: 200
forged POST from another site (cookies sent, token unknown): 403
GET needs no token: 200
```

**Java equivalent:**

```java
String expected = "c5e1-placeholder"; // the token Spring stored
Map<String, String> headers = Map.of(); // a forged request has no X-XSRF-TOKEN header
System.out.println(expected.equals(headers.get("X-XSRF-TOKEN")) ? 200 : 403); // 403, like CsrfFilter plus AccessDeniedHandler
```

## 11. Spring's side of token and cookie authentication
> **In one line:** a resource server validates bearer JWTs; a cookie setup issues HttpOnly cookies and enables CSRF with a cookie repository.
>
> **Picture:** the bouncer's instructions, written for the backend team.

Both setups shown for reference (not run). Pick one per application; mixing them is where most security bugs come from.

```java
// not run: needs Spring Boot and Spring Security on the classpath
@Bean SecurityFilterChain bearerApi(HttpSecurity http) throws Exception { // option A: Authorization: Bearer <jwt>
    return http.cors(Customizer.withDefaults()) // answer preflights
        .csrf(csrf -> csrf.disable()) // no cookies are used for auth, so CSRF does not apply
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)) // no server session
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())) // validate the JWT signature and exp
        .authorizeHttpRequests(a -> a.requestMatchers("/api/public/**").permitAll().anyRequest().authenticated()).build(); // rules
} // end bearerApi
@Bean SecurityFilterChain cookieApp(HttpSecurity http) throws Exception { // option B: session cookie for a same-site SPA
    return http.csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())) // XSRF-TOKEN cookie, X-XSRF-TOKEN header
        .authorizeHttpRequests(a -> a.anyRequest().authenticated()).formLogin(Customizer.withDefaults()).build(); // session login
} // end cookieApp
```


## 12. One API client for the whole app
> **In one line:** wrap fetch once: base URL, JSON headers, credentials, the CSRF header, a timeout, and conversion of error responses into one error type; components then call api.get and api.post.
>
> **Picture:** one switchboard operator instead of everyone dialling outside lines themselves.

Spring Boot 3 can return errors as `application/problem+json` (`ProblemDetail`, RFC 9457) with `type`, `title`, `status`, `detail` and extra properties such as field errors. The wrapper below parses that shape, falls back to text, and adds a timeout with `AbortSignal.timeout`. It is tested against a local server that imitates Spring's responses.

Note the `204 No Content` case: there is no body to parse, so the wrapper returns `null` instead of calling `res.json()`, which would throw on an empty body.

**JavaScript:**

```js
class ApiError extends Error {
  constructor(status, problem) { super(problem.detail ?? problem.title ?? `HTTP ${status}`); this.name = "ApiError"; this.status = status; this.problem = problem; }
}
function createApi(baseUrl, { getCsrf = () => null, timeoutMs = 5000 } = {}) {
  async function request(method, path, body) {
    const headers = { Accept: "application/json, application/problem+json" };
    if (body !== undefined) headers["Content-Type"] = "application/json";
    const csrf = getCsrf();
    if (csrf && !["GET", "HEAD"].includes(method)) headers["X-XSRF-TOKEN"] = csrf;
    const res = await fetch(baseUrl + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), credentials: "include", signal: AbortSignal.timeout(timeoutMs) });
    const type = res.headers.get("content-type") ?? "";
    const data = res.status === 204 ? null : type.includes("json") ? await res.json() : await res.text();
    if (!res.ok) throw new ApiError(res.status, typeof data === "object" && data ? data : { detail: String(data) });
    return data;
  }
  return { get: (p) => request("GET", p), post: (p, b) => request("POST", p, b), del: (p) => request("DELETE", p) };
}
const server = require("node:http").createServer((req, res) => {
  if (req.method === "GET" && req.url === "/api/links/abc") return res.writeHead(200, { "content-type": "application/json" }).end('{"code":"abc","url":"https://example.com"}');
  if (req.method === "POST") return res.writeHead(400, { "content-type": "application/problem+json" }).end(JSON.stringify({ type: "about:blank", title: "Bad Request", status: 400, detail: "Validation failed", errors: [{ field: "url", message: "must be a valid URL" }] }));
  if (req.method === "DELETE") return res.writeHead(204).end();
  res.writeHead(500, { "content-type": "text/plain" }).end("Internal Server Error");
});
server.listen(0, "127.0.0.1", async () => {
  const api = createApi(`http://127.0.0.1:${server.address().port}`, { getCsrf: () => "c5e1-placeholder" });
  console.log(await api.get("/api/links/abc"));
  try { await api.post("/api/links", { url: "nope" }); } catch (e) { console.log(e.name, e.status, e.message, e.problem.errors); }
  console.log("delete returns", await api.del("/api/links/abc"));
  try { await api.get("/api/boom"); } catch (e) { console.log(e.name, e.status, e.message); }
  server.close(); server.closeAllConnections();
});
```

**Output:**

```text
{ code: 'abc', url: 'https://example.com' }
ApiError 400 Validation failed [ { field: 'url', message: 'must be a valid URL' } ]
delete returns null
ApiError 500 Internal Server Error
```

**Java equivalent:**

```java
record ProblemDetailLike(String type, String title, int status, String detail) {} // the RFC 9457 shape Spring's ProblemDetail serialises to
ProblemDetailLike p = new ProblemDetailLike("about:blank", "Bad Request", 400, "Validation failed"); // what @ExceptionHandler can return
System.out.println(p.status() + " " + p.detail()); // 400 Validation failed
```

## 13. Turning status codes into good screens
> **In one line:** each status class needs a different reaction: show field errors for 400, go to login for 401, explain for 403, a not-found page for 404, a refresh hint for 409, wait for 429, and retry or apologise for 5xx.
>
> **Picture:** a triage nurse: different symptoms, different rooms.

Centralise the mapping in one function used by every screen (practice problem P5 builds it). Never show stack traces or raw server messages to users; log the problem `instance` or a request id for support. For 401 during a refresh flow, try the single refresh first (section 9).

**JavaScript:**

```js
function reaction(status, problem = {}, headers = {}) {
  if (status >= 200 && status < 300) return "show data";
  if (status === 400) return problem.errors?.length ? `mark ${problem.errors.length} field(s): ${problem.errors.map((e) => e.field).join(", ")}` : `show "${problem.detail ?? "Please check your input"}"`;
  if (status === 401) return "go to /login and come back afterwards";
  if (status === 403) return "show 'You do not have access to this'";
  if (status === 404) return "show the not-found screen";
  if (status === 409) return "show 'Someone else changed this; reload'";
  if (status === 429) return `wait ${Number(headers["retry-after"] ?? 1)} s, then retry`;
  if (status >= 500) return "retry with backoff, then show 'Something went wrong (ref: request id)'";
  return "show a generic error";
}
for (const [s, p, h] of [[200], [400, { errors: [{ field: "url" }, { field: "alias" }] }], [400, { detail: "Alias is taken" }], [401], [403], [404], [409], [429, {}, { "retry-after": "30" }], [503]]) console.log(String(s).padEnd(4), reaction(s, p, h));
```

**Output:**

```text
200  show data
400  mark 2 field(s): url, alias
400  show "Alias is taken"
401  go to /login and come back afterwards
403  show 'You do not have access to this'
404  show the not-found screen
409  show 'Someone else changed this; reload'
429  wait 30 s, then retry
503  retry with backoff, then show 'Something went wrong (ref: request id)'
```

**Java equivalent:**

```java
int status = 409; // from the response
String reaction = switch (status / 100) { case 2 -> "show data"; case 4 -> status == 401 ? "login" : "explain"; case 5 -> "retry"; default -> "generic"; }; // the same triage
System.out.println(reaction); // explain
```

## 14. Dates, ids and money across the wire
> **In one line:** JSON has no date, long or decimal type: send Instants as ISO-8601 strings, 64-bit ids and money as strings, and parse them deliberately on the client.
>
> **Picture:** shipping fragile goods: you choose the packaging, or the courier chooses for you.

Jackson writes `Instant` and `LocalDate` as ISO strings when `WRITE_DATES_AS_TIMESTAMPS` is off (Spring Boot's default). A `Long` id above 2^53 silently changes in JavaScript (Day 4), so serialise such ids as strings. `BigDecimal` money is safest as a string (or integer paise), formatted with `Intl.NumberFormat` for display.

**JavaScript:**

```js
const json = '{"id": 1234567890123456789, "idStr": "1234567890123456789", "createdAt": "2030-01-15T10:30:00Z", "day": "2030-01-15", "price": "1999.50"}';
const o = JSON.parse(json);
console.log(o.id, "<- number lost digits;", o.idStr, "<- string kept them");
const created = new Date(o.createdAt);
console.log(created.toISOString(), created.getTime());
console.log(new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Kolkata" }).format(created));
const [y, m, d] = o.day.split("-").map(Number);
console.log("LocalDate parts:", y, m, d, "(avoid new Date(\"2030-01-15\") for local dates: it means midnight UTC)");
console.log(new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR" }).format(Number(o.price)), "| paise as integer:", Math.round(Number(o.price) * 100));
```

**Output:**

```text
1234567890123456800 <- number lost digits; 1234567890123456789 <- string kept them
2030-01-15T10:30:00.000Z 1894703400000
15 Jan 2030, 4:00 pm
LocalDate parts: 2030 1 15 (avoid new Date("2030-01-15") for local dates: it means midnight UTC)
₹1,999.50 | paise as integer: 199950
```

**Java equivalent:**

```java
record LinkDto(String id, Instant createdAt, LocalDate day, BigDecimal price) {} // ids as String, Jackson writes the rest as ISO strings
LinkDto d = new LinkDto(String.valueOf(1234567890123456789L), Instant.parse("2030-01-15T10:30:00Z"), LocalDate.of(2030, 1, 15), new BigDecimal("1999.50")); // values
System.out.println(d); // safe to serialise
```

## 15. Pagination: reading a Spring Data page
> **In one line:** Spring Data returns a page of items plus metadata (page number, size, total elements, total pages); the client builds next and previous links and page buttons from that metadata.
>
> **Picture:** a book's table of contents: which chapter you are on and how many there are.

Request with `?page=0&size=20&sort=createdAt,desc` (pages are 0-based in Spring Data). Recent Spring Data versions recommend serialising pages through `PagedModel`, which puts the metadata under a `page` object: `{ content: [...], page: { size, number, totalElements, totalPages } }`; older apps return the full `PageImpl` shape. Read whichever your API sends, once, in the API client. Practice problem P6 computes the page bar.

**JavaScript:**

```js
const body = { content: [{ code: "a1" }, { code: "a2" }], page: { size: 2, number: 1, totalElements: 7, totalPages: 4 } };
const { number, totalPages, totalElements, size } = body.page;
const info = {
  showing: `${number * size + 1}-${number * size + body.content.length} of ${totalElements}`,
  hasPrev: number > 0, hasNext: number + 1 < totalPages,
  prev: number > 0 ? `/api/links?page=${number - 1}&size=${size}` : null,
  next: number + 1 < totalPages ? `/api/links?page=${number + 1}&size=${size}` : null,
  buttons: Array.from({ length: totalPages }, (_, i) => (i === number ? `[${i + 1}]` : String(i + 1))).join(" "),
};
console.log(info);
```

**Output:**

```text
{
  showing: '3-4 of 7',
  hasPrev: true,
  hasNext: true,
  prev: '/api/links?page=0&size=2',
  next: '/api/links?page=2&size=2',
  buttons: '1 [2] 3 4'
}
```

**Java equivalent:**

```java
record PageMeta(int size, int number, long totalElements, int totalPages) {} // the "page" object of PagedModel
PageMeta m = new PageMeta(2, 1, 7, 4); // page 2 of 4
System.out.println((m.number() + 1 < m.totalPages()) + " " + (m.number() > 0)); // hasNext true, hasPrevious true
```

## 16. Testing API calls without a server
> **In one line:** test components against a fake network: Mock Service Worker intercepts fetch in tests and the browser, or inject a fake API client; test the wrapper itself against a local test server.
>
> **Picture:** a flight simulator for your network code.

Shown, not run (needs npm packages). The local servers used throughout this note are the same idea without a library.

```js
// not run: needs msw, vitest and @testing-library/react from npm
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
const server = setupServer(
  http.get("/api/links/:code", ({ params }) => HttpResponse.json({ code: params.code, url: "https://example.com" })),
  http.post("/api/links", () => HttpResponse.json({ title: "Bad Request", status: 400, errors: [{ field: "url", message: "must be a valid URL" }] }, { status: 400 })),
);
beforeAll(() => server.listen());
afterAll(() => server.close());
test("shows field errors from Spring", async () => { /* render the form, submit, expect the url error text */ });
```

**Java equivalent:**

```java
// not run: on the Spring side the mirror image is MockMvc or WebTestClient
// mockMvc.perform(options("/api/links").header("Origin", "http://localhost:5173").header("Access-Control-Request-Method", "POST")).andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
```


## 17. Java habits that bite when the browser is the client
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Backend habit | Browser reality | Do this instead |
|---|---|---|
| it works in Postman | Postman ignores CORS | test from the real origin in a browser |
| CORS errors are server bugs | often a 401 or 500 on the preflight | check the OPTIONS response first |
| allowedOrigins("*") is fine | not with credentials | list explicit origins |
| permitAll for OPTIONS is optional | Security blocks unauthenticated preflights | http.cors() so preflights pass |
| tokens are just strings | where they live decides the attack surface | HttpOnly cookie or memory plus refresh cookie |
| CSRF is a form-login thing | any cookie auth needs it | CookieCsrfTokenRepository and the X-XSRF-TOKEN header |
| JWT payloads are private | base64url is readable by anyone | no secrets in claims |
| exceptions carry the error | the client only sees status and body | ProblemDetail with field errors |
| Long ids everywhere | JavaScript numbers lose digits above 2^53 | ids as strings in JSON |
| dates as java.util.Date | JSON has strings only | ISO-8601 and explicit parsing |
| retry inside the service | the browser can retry too | retry idempotent calls only, with backoff |
| one refresh per failed call | parallel 401s race | single-flight refresh |

## 18. Scenarios: what would you do?
> **In one line:** twelve integration problems from real projects.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | CORS error only on POST, GET works | JSON body triggers a preflight that is not allowed | allow the method and Content-Type header |
| 2 | CORS error after adding Spring Security | preflight rejected with 401 | http.cors() and a CorsConfigurationSource |
| 3 | Cookies not sent to the API | missing credentials include or ACAC | credentials include plus explicit origin and ACAC true |
| 4 | Login works locally, fails on HTTPS staging | cookie without Secure or wrong SameSite | Secure, SameSite set deliberately |
| 5 | POST returns 403 with cookie auth | missing CSRF header | send X-XSRF-TOKEN from the XSRF-TOKEN cookie |
| 6 | Random logouts with several tabs open | refresh token rotation race | single-flight refresh; tolerate reuse window |
| 7 | Security review flags token in localStorage | XSS can exfiltrate it | move to HttpOnly cookie or memory |
| 8 | Order id opens the wrong order | long id parsed as number | serialise ids as strings |
| 9 | Dates shown one day off | date-only string parsed as UTC midnight | parse LocalDate parts manually |
| 10 | Users see a raw stack trace | server error body shown as is | map to friendly messages; log a request id |
| 11 | Preflight before every single request | no Access-Control-Max-Age | set maxAge (for example 3600) |
| 12 | Works on 5173, broken after build | API base URL hard-coded to localhost | relative /api with a proxy or same-origin serving |

## 19. Interview questions on today
> **In one line:** common full-stack integration questions.
>
> **Picture:** the integration round.

**Q1. What is CORS and who enforces it?**

<details><summary>Answer</summary>

A header-based protocol that lets a server allow other origins to read its responses; the browser enforces it, not the server.

</details>

**Q2. When is a preflight sent?**

<details><summary>Answer</summary>

For methods other than GET, HEAD and POST, for non-safelisted headers such as Authorization, or for content types other than form, multipart and text/plain.

</details>

**Q3. Why can credentials not be used with Access-Control-Allow-Origin: *?**

<details><summary>Answer</summary>

Browsers require an explicit origin for credentialed requests so a server cannot accidentally share user data with every site.

</details>

**Q4. Where should a JWT be stored?**

<details><summary>Answer</summary>

It is a trade-off: localStorage is exposed to XSS; HttpOnly cookies resist XSS theft but need CSRF protection; memory plus a refresh cookie is a common balance.

</details>

**Q5. What is CSRF and how does Spring prevent it?**

<details><summary>Answer</summary>

Another site making the browser send authenticated requests; Spring requires a token the attacker cannot read, sent in a header or parameter.

</details>

**Q6. Session versus JWT?**

<details><summary>Answer</summary>

Sessions are server-side state with an opaque cookie and easy revocation; JWTs are self-contained and stateless but hard to revoke before expiry.

</details>

**Q7. How do you avoid CORS entirely?**

<details><summary>Answer</summary>

Serve the app and the API from one origin: a dev proxy in development and same-origin hosting or a reverse proxy in production.

</details>

**Q8. How should the client handle a 401?**

<details><summary>Answer</summary>

Try one shared token refresh and retry; if that fails, send the user to login and return to the original page afterwards.

</details>

## 20. What to practise next
> **In one line:** solve the Day 10 set, then learn the build and test tools.
>
> **Picture:** the wires are connected; next, the workshop.

Practice set: [Day 10 practice problems](day-10-practice-problems.md). Previous: [Day 9](day-09-forms-routing-state.md). Next: [Day 11: testing and build tools](day-11-testing-and-build-tools.md). Track index: [INDEX](INDEX.md).
