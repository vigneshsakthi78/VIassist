# Frontend Day 9: Forms, Routing and State Management

**Goal:** build the three things every real React app needs beyond components: forms that validate and submit correctly, routing that maps URLs to screens in a single-page app, and a clear plan for where each piece of state lives (component, URL, global store or server cache). Every idea is shown in JSX, simulated in plain JavaScript that runs, and compared with Spring MVC and Java.

**Facts used today (from official docs, read without saving):**
- **react.dev, `<input>` and `<form>`:** an input with `value` and `onChange` is controlled (React state is the source of truth); with `defaultValue` it is uncontrolled and you read it on submit; React 19 lets `<form action={fn}>` call a function with the form's `FormData`, and `useActionState` tracks the result and pending state.
- **MDN Web Docs, History API and `URL`/`URLSearchParams`:** `history.pushState` changes the URL without a page load and `popstate` fires on back and forward; `URLSearchParams` parses query strings, treating `+` as a space and keeping repeated keys.
- **MDN, Constraint Validation:** `required`, `minlength`, `maxlength`, `pattern`, `min`, `max` and `type="email"` give built-in browser validation, readable through `validity`.
- **React Router documentation (reactrouter.com):** routes map URL patterns with dynamic segments (`:id`) and splats (`*`) to components; routes nest to share layouts; when several routes match, the most specific one wins; `useParams`, `useSearchParams` and `useNavigate` read and change the location.
- **react.dev, "Choosing the State Structure" and "Scaling Up with Reducer and Context":** keep state minimal, avoid duplication, derive what you can, and combine a reducer with context for app-wide state.

**How this note was verified:** JSX needs React and a bundler, so JSX blocks are marked "not run". Each has a plain JavaScript simulation (a tiny router, store and validator written for this note, not the real libraries) run with node v24.22.1, with the real output pasted below it; `URL`, `URLSearchParams` and `FormData` are built into node, so those examples use the real classes. Every Java equivalent was compiled with JDK 21.

## 1. Controlled versus uncontrolled inputs
> **In one line:** a controlled input shows a state value and reports every change through onChange; an uncontrolled input keeps its own value and you read it when the form is submitted.
>
> **Picture:** a puppet whose strings you hold (controlled) versus a pet you check on at the end of the day (uncontrolled).

Controlled inputs let you validate or format on every keystroke, disable the submit button, or mirror the value elsewhere; they cost a re-render per keystroke. Uncontrolled inputs (with `defaultValue`, read via `FormData` or a ref) are simpler for plain forms. Never switch an input between the two (for example from `value={undefined}` to a string).

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
function Controlled() {
  const [email, setEmail] = useState("");
  return <input value={email} onChange={(e) => setEmail(e.target.value.trim().toLowerCase())} />;
}
function Uncontrolled() {
  return <form onSubmit={(e) => { e.preventDefault(); console.log(new FormData(e.currentTarget).get("email")); }}>
    <input name="email" defaultValue="" />
  </form>;
}
```

**Simulation in plain JavaScript (run):** a controlled input whose state normalises each keystroke, and a real FormData object read on submit.

```js
let state = "";
const onChange = (typed) => { state = typed.trim().toLowerCase(); };
for (const keystrokes of ["A", "As", "AsH", "AsHa@X.com "]) onChange(keystrokes);
console.log("controlled value shown:", JSON.stringify(state));
const fd = new FormData();
fd.append("email", "Asha@Example.com");
fd.append("tags", "vip");
fd.append("tags", "beta");
console.log("uncontrolled on submit:", fd.get("email"), fd.getAll("tags"), Object.fromEntries(fd));
```

**Output:**

```text
controlled value shown: "asha@x.com"
uncontrolled on submit: Asha@Example.com [ 'vip', 'beta' ] { email: 'Asha@Example.com', tags: 'beta' }
```

**Java equivalent:**

```java
record SignupForm(String email, List<String> tags) {} // Spring MVC binds request parameters into this on submit, like FormData
SignupForm f = new SignupForm("Asha@Example.com", List.of("vip", "beta")); // what @ModelAttribute would build
System.out.println(f.email().toLowerCase() + " " + f.tags()); // normalising happens in Java code, not per keystroke
```

## 2. Submitting: preventDefault, FormData and form actions
> **In one line:** onSubmit with e.preventDefault() stops the full-page post; React 19 form actions receive FormData directly and useActionState tracks pending and result.
>
> **Picture:** catching a letter before it goes to the post office, so you can deliver it by hand.

Without `preventDefault`, the browser sends the form like a classic Spring MVC form post and reloads the page. With React you usually send JSON with `fetch` (Day 10). Disable the submit button while pending to avoid double submits, and keep the server as the final validator.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
async function saveLink(prevState, formData) {
  const res = await fetch("/api/links", { method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ url: formData.get("url") }) });
  return res.ok ? { ok: true } : { ok: false, error: `HTTP ${res.status}` };
}
function NewLink() {
  const [state, formAction, isPending] = useActionState(saveLink, null);
  return <form action={formAction}>
    <input name="url" type="url" required />
    <button disabled={isPending}>{isPending ? "Saving..." : "Shorten"}</button>
    {state?.error && <p role="alert">{state.error}</p>}
  </form>;
}
```

**Simulation in plain JavaScript (run):** the action function with a fake server, and a pending flag around it.

```js
const fakeServer = async (body) => (body.url.startsWith("http") ? new Response(JSON.stringify({ code: "x1" }), { status: 201 }) : new Response('{"error":"bad url"}', { status: 400 }));
async function saveLink(prev, formData) {
  const res = await fakeServer({ url: formData.get("url") });
  return res.ok ? { ok: true, code: (await res.json()).code } : { ok: false, error: `HTTP ${res.status}` };
}
let isPending = false;
async function submit(url) {
  if (isPending) return console.log("ignored double submit for", url);
  isPending = true;
  const fd = new FormData(); fd.set("url", url);
  const p = saveLink(null, fd);
  submit(url);
  console.log(url, "->", await p);
  isPending = false;
}
(async () => { await submit("https://example.com"); await submit("ftp:/oops"); })();
```

**Output:**

```text
ignored double submit for https://example.com
https://example.com -> { ok: true, code: 'x1' }
ignored double submit for ftp:/oops
ftp:/oops -> { ok: false, error: 'HTTP 400' }
```

**Java equivalent:**

```java
record LinkRequest(String url) {} // the JSON body
static String save(LinkRequest r) { return r.url().startsWith("http") ? "201 x1" : "400 bad url"; } // a @PostMapping handler in miniature
```

## 3. Validation: client rules mirror server rules
> **In one line:** validate on the client for fast feedback and on the server for safety; keep the rules identical, and treat the server's 400 response as the final word.
>
> **Picture:** a receptionist who checks your form before the clerk, but the clerk checks it again anyway.

Browser attributes (`required`, `minLength`, `type="email"`, `pattern`) give free validation; a JavaScript validator gives custom messages and cross-field rules (password confirmation). On the Spring side the same rules are Bean Validation annotations (`@NotBlank`, `@Size`, `@Email`) and `@Valid`. Practice problem P3 implements a rule engine.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
const rules = { email: { required: true, email: true }, password: { required: true, minLength: 8 }, confirm: { matches: "password" } };
function validate(values) { /* returns { field: message } */ }
<input name="email" type="email" required aria-invalid={!!errors.email} aria-describedby="email-error" />
{errors.email && <p id="email-error" role="alert">{errors.email}</p>}
```

**Simulation in plain JavaScript (run):** a validator that returns the first error per field.

```js
const rules = {
  email: [["required"], ["email"]],
  password: [["required"], ["minLength", 8]],
  confirm: [["matches", "password"]],
};
function validate(values) {
  const errors = {};
  for (const [field, list] of Object.entries(rules)) {
    const v = (values[field] ?? "").trim();
    for (const [rule, arg] of list) {
      const msg = rule === "required" && !v ? "is required"
        : rule === "email" && v && !/^[^@ ]+@[^@ ]+[.][^@ ]+$/.test(v) ? "is not a valid email"
        : rule === "minLength" && v && v.length < arg ? `needs at least ${arg} characters`
        : rule === "matches" && v !== (values[arg] ?? "").trim() ? `must match ${arg}` : null;
      if (msg) { errors[field] = `${field} ${msg}`; break; }
    }
  }
  return errors;
}
console.log(validate({ email: "", password: "short", confirm: "shorter" }));
console.log(validate({ email: "asha@example.com", password: "long enough", confirm: "long enough" }));
```

**Output:**

```text
{
  email: 'email is required',
  password: 'password needs at least 8 characters',
  confirm: 'confirm must match password'
}
{}
```

**Java equivalent:**

```java
record Signup(String email, String password) {} // with Bean Validation: @NotBlank @Email String email, @NotBlank @Size(min = 8) String password
static Map<String, String> validate(Signup s) { Map<String, String> e = new LinkedHashMap<>(); if (s.email() == null || s.email().isBlank()) e.put("email", "email is required"); if (s.password() == null || s.password().length() < 8) e.put("password", "password needs at least 8 characters"); return e; } // what @Valid would collect
```

## 4. Showing errors accessibly
> **In one line:** link each error to its input with aria-describedby, mark the input aria-invalid, announce errors with role="alert", and move focus to the first invalid field on submit.
>
> **Picture:** a teacher who circles the mistake and writes the note right next to it, not on a separate page.

Day 2 covered labels and ARIA. For forms: a visible `<label>` for every input, errors in text (not only red borders), focus on the first error, and server errors (a 400 with field errors from Spring) mapped back onto the same fields.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
function Field({ name, label, error, ...rest }) {
  const id = `f-${name}`, errId = `${id}-error`;
  return <div>
    <label htmlFor={id}>{label}</label>
    <input id={id} name={name} aria-invalid={error ? true : undefined} aria-describedby={error ? errId : undefined} {...rest} />
    {error && <p id={errId} role="alert">{error}</p>}
  </div>;
}
```

**Simulation in plain JavaScript (run):** mapping a Spring-style 400 body onto fields and choosing which input gets focus.

```js
const springError = { status: 400, errors: [{ field: "url", message: "must be a valid URL" }, { field: "alias", message: "size must be between 3 and 20" }] };
const fieldOrder = ["alias", "url", "expiresAt"];
const byField = Object.fromEntries(springError.errors.map((e) => [e.field, e.message]));
const focusFirst = fieldOrder.find((f) => f in byField);
console.log(byField, "focus:", focusFirst);
const attrs = (name) => (byField[name] ? { "aria-invalid": "true", "aria-describedby": `f-${name}-error` } : {});
console.log(attrs("url"), attrs("expiresAt"));
```

**Output:**

```text
{ url: 'must be a valid URL', alias: 'size must be between 3 and 20' } focus: alias
{ 'aria-invalid': 'true', 'aria-describedby': 'f-url-error' } {}
```

**Java equivalent:**

```java
record FieldError(String field, String message) {} // the shape Spring's validation errors are usually mapped to
List<FieldError> errors = List.of(new FieldError("url", "must be a valid URL")); // from a MethodArgumentNotValidException handler
System.out.println(errors.get(0).field() + ": " + errors.get(0).message()); // url: must be a valid URL
```

## 5. Form libraries: React Hook Form and Zod
> **In one line:** for large forms, a library handles registration, validation timing, dirty and touched state; a schema library defines the rules once and gives you the TypeScript type too.
>
> **Picture:** hiring a form-processing clerk instead of doing every check yourself.

React Hook Form keeps inputs mostly uncontrolled (fast) and runs validation on submit or blur; Zod schemas validate unknown data (Day 6's validator, industrial strength) and can be shared between form and API code. They need npm packages, so the code is shown, not run:

```tsx
// not run: needs react-hook-form, zod and @hookform/resolvers from npm
import { useForm } from "react-hook-form";
import { z } from "zod";
import { zodResolver } from "@hookform/resolvers/zod";
const schema = z.object({ url: z.string().url(), alias: z.string().min(3).max(20).optional() });
type LinkForm = z.infer<typeof schema>;              // the TypeScript type comes from the schema
function NewLinkForm() {
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<LinkForm>({ resolver: zodResolver(schema) });
  return <form onSubmit={handleSubmit(async (data) => { await createLink(data); })}>
    <input {...register("url")} aria-invalid={!!errors.url} />
    {errors.url && <p role="alert">{errors.url.message}</p>}
    <button disabled={isSubmitting}>Shorten</button>
  </form>;
}
```

**Java equivalent:**

```java
// not run: Bean Validation defines the rules once on the DTO, like a Zod schema
// public record LinkForm(@NotBlank @URL String url, @Size(min = 3, max = 20) String alias) {}
```


## 6. Client-side routing: one page, many URLs
> **In one line:** a single-page app loads index.html once; a router reads the URL, renders the matching screen and changes the URL with the History API, without a page reload.
>
> **Picture:** a museum guide who changes the room sign while you stay in the same building.

Clicking a router `<Link>` calls `history.pushState`; back and forward fire `popstate`, and the router re-renders. Because the browser may request `/links/abc` directly (a refresh or a shared link), the server must return `index.html` for unknown non-API paths; with Spring Boot that is a fallback controller or a resource resolver (Day 12).

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
import { BrowserRouter, Routes, Route, Link } from "react-router";
function App() {
  return <BrowserRouter>
    <nav><Link to="/">Home</Link> <Link to="/links/abc">abc</Link></nav>
    <Routes>
      <Route path="/" element={<Home />} />
      <Route path="/links/:code" element={<LinkDetails />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  </BrowserRouter>;
}
```

**Simulation in plain JavaScript (run):** a 20-line router with a fake history object: push, back, forward, and the matching screen each time.

```js
const history = { entries: ["/"], index: 0, listeners: [],
  push(url) { this.entries = this.entries.slice(0, this.index + 1).concat(url); this.index++; this.emit(); },
  go(n) { this.index = Math.max(0, Math.min(this.entries.length - 1, this.index + n)); this.emit(); },
  emit() { this.listeners.forEach((f) => f(this.entries[this.index])); } };
const routes = [["/", () => "Home"], ["/links/:code", (p) => `Link ${p.code}`], ["*", () => "Not found"]];
function match(path) {
  for (const [pattern, screen] of routes) {
    if (pattern === "*") return screen({});
    const a = pattern.split("/"), b = path.split("/");
    if (a.length !== b.length) continue;
    const params = {};
    if (a.every((seg, i) => (seg.startsWith(":") ? ((params[seg.slice(1)] = decodeURIComponent(b[i])), true) : seg === b[i]))) return screen(params);
  }
}
history.listeners.push((url) => console.log(url.padEnd(12), "->", match(url)));
history.push("/links/abc");
history.push("/nope");
history.go(-1);
history.go(-1);
history.go(+2);
```

**Output:**

```text
/links/abc   -> Link abc
/nope        -> Not found
/links/abc   -> Link abc
/            -> Home
/nope        -> Not found
```

**Java equivalent:**

```java
// Spring MVC maps URLs to handlers on the server, the router does it in the browser
record Route(String pattern, String screen) {} // like @GetMapping("/links/{code}")
List<Route> routes = List.of(new Route("/", "Home"), new Route("/links/{code}", "Link")); // the route table
System.out.println(routes.get(1).pattern().replace("{code}", "abc")); // /links/abc
```

## 7. Route params and query strings
> **In one line:** path params identify the resource (/links/:code), query strings hold optional view settings (?page=2&sort=clicks); URL and URLSearchParams parse both safely.
>
> **Picture:** the street address versus the delivery notes.

Read them with `useParams()` and `useSearchParams()` in React Router; in plain JavaScript use `URL` and `URLSearchParams`, which handle percent-encoding, `+` as space and repeated keys. They map directly to Spring's `@PathVariable` and `@RequestParam`. Practice problem P2 implements the parser by hand.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
function LinkDetails() {
  const { code } = useParams();                       // like @PathVariable String code
  const [search, setSearch] = useSearchParams();      // like @RequestParam
  const page = Number(search.get("page") ?? "1");
  return <button onClick={() => setSearch({ page: String(page + 1) })}>Next page</button>;
}
```

**Simulation in plain JavaScript (run):** the real URL and URLSearchParams classes, built into node.

```js
const url = new URL("http://localhost:5173/links/ab%20c?page=2&sort=clicks&tag=java&tag=web&q=spring+boot");
console.log(url.pathname, decodeURIComponent(url.pathname.split("/")[2]));
const sp = url.searchParams;
console.log(sp.get("page"), Number(sp.get("page")) + 1, sp.getAll("tag"), sp.get("q"), sp.get("missing"));
sp.set("page", "3");
sp.delete("tag");
sp.append("q2", "a&b=c");
console.log(url.search);
console.log(Object.fromEntries(new URLSearchParams("a=1&a=2&b=3")), "<- fromEntries keeps only the last a");
```

**Output:**

```text
/links/ab%20c ab c
2 3 [ 'java', 'web' ] spring boot null
?page=3&sort=clicks&q=spring+boot&q2=a%26b%3Dc
{ a: '2', b: '3' } <- fromEntries keeps only the last a
```

**Java equivalent:**

```java
URI uri = URI.create("http://localhost:5173/links/ab%20c?page=2&q=spring+boot"); // parsing
System.out.println(uri.getPath() + " " + uri.getRawQuery()); // /links/ab c page=2&q=spring+boot
System.out.println(URLDecoder.decode("spring+boot", java.nio.charset.StandardCharsets.UTF_8)); // spring boot: + is a space in query strings
```

## 8. Nested routes, layouts and the most specific match
> **In one line:** routes nest so a parent layout (header, sidebar) stays while the child area changes; when several patterns match, static segments beat :params, which beat * splats.
>
> **Picture:** a building with a fixed lobby and rooms that change behind it.

A parent route renders `<Outlet />` where the child goes, like Thymeleaf layout fragments or a JSP include. Ranking means `/links/new` (static) wins over `/links/:code` (param) for the URL `/links/new`, regardless of order. Practice problem P1 implements the ranking.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
<Routes>
  <Route element={<AppLayout />}>                    {/* header and sidebar, renders <Outlet /> */}
    <Route path="/" element={<Home />} />
    <Route path="/links/new" element={<NewLink />} />
    <Route path="/links/:code" element={<LinkDetails />} />
    <Route path="/files/*" element={<Files />} />
  </Route>
  <Route path="*" element={<NotFound />} />
</Routes>
```

**Simulation in plain JavaScript (run):** scoring each pattern (static 3, param 2, splat 1 per segment) and picking the best match.

```js
const patterns = ["/links/:code", "/links/new", "/files/*", "*"];
function score(pattern, path) {
  const p = pattern.split("/").filter(Boolean), s = path.split("/").filter(Boolean);
  let total = 0;
  for (let i = 0; i < p.length; i++) {
    if (p[i] === "*") return total + 1;
    if (i >= s.length) return -1;
    if (p[i].startsWith(":")) total += 2; else if (p[i] === s[i]) total += 3; else return -1;
  }
  return p.length === s.length ? total : -1;
}
for (const path of ["/links/new", "/links/abc", "/files/a/b.txt", "/other"]) {
  const best = patterns.map((p) => [p, score(p, path)]).filter(([, sc]) => sc >= 0).sort((a, b) => b[1] - a[1])[0];
  console.log(path.padEnd(15), "->", best[0]);
}
```

**Output:**

```text
/links/new      -> /links/new
/links/abc      -> /links/:code
/files/a/b.txt  -> /files/*
/other          -> *
```

**Java equivalent:**

```java
// Spring MVC also prefers the more specific pattern: /links/new beats /links/{code}
Map<String, Integer> scores = Map.of("/links/{code}", 5, "/links/new", 6); // illustrative specificity scores
System.out.println(Collections.max(scores.entrySet(), Map.Entry.comparingByValue()).getKey()); // /links/new
```

## 9. Protected routes and redirects
> **In one line:** a guard component checks login before rendering a route and redirects to /login with the original location, so the user returns there after signing in.
>
> **Picture:** a bouncer who notes which room you wanted and walks you there after checking your ticket.

Client-side guards are for user experience only: anyone can edit JavaScript, so the Spring API must still check every request (Day 10). After a successful login, navigate to the saved location with `replace` so the back button does not return to the login page.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
function RequireAuth({ children }) {
  const { user } = useAuth();
  const location = useLocation();
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  return children;
}
<Route path="/dashboard" element={<RequireAuth><Dashboard /></RequireAuth>} />
```

**Simulation in plain JavaScript (run):** a guard function and a login that returns to the saved location.

```js
const session = { user: null };
const protectedPaths = ["/dashboard", "/links/new"];
function navigate(path, state = {}) {
  if (protectedPaths.includes(path) && !session.user) return { redirect: "/login", state: { from: path } };
  return { render: path, state };
}
const first = navigate("/dashboard");
console.log(first);
session.user = { name: "Asha" };
console.log("after login go to", first.state.from, "->", navigate(first.state.from));
console.log(navigate("/"));
```

**Output:**

```text
{ redirect: '/login', state: { from: '/dashboard' } }
after login go to /dashboard -> { render: '/dashboard', state: {} }
{ render: '/', state: {} }
```

**Java equivalent:**

```java
// Spring Security does this on the server: the saved request, then a redirect after login
String requested = "/dashboard"; boolean loggedIn = false; // the request and the session
System.out.println(loggedIn ? "render " + requested : "302 /login (saved " + requested + ")"); // like ExceptionTranslationFilter plus RequestCache
```

## 10. Where should this state live?
> **In one line:** pick the smallest home that works: a component, the closest common parent, the URL, a server cache, or a global store, in that order.
>
> **Picture:** storing things in a house: a pocket, a shared drawer, the front door, the fridge, or the attic.

| Kind of state | Example | Best home | Java or Spring analogy |
|---|---|---|---|
| UI-local | is this dropdown open | useState in the component | a local variable |
| shared by siblings | selected row and details panel | closest common parent (lift it) | a field in the parent object |
| shareable view settings | page, sort, filter, tab | the URL query string | request parameters |
| form input | fields, errors, touched | form state or a form library | a form-backing object |
| server data | links, users, orders | a server cache (TanStack Query, SWR, loaders) | a second-level cache in front of the DB |
| app-wide client state | current user, theme, cart | context plus reducer, or a store (Zustand, Redux Toolkit) | a session-scoped bean |
| derived | filtered list, totals | compute during render | a getter, not a field |
| persisted across visits | theme, draft text | localStorage behind a hook | a cookie or user preference row |

The most common mistake is putting server data into a global store by hand and then writing caching, refetching and invalidation yourself. Practice problem P4 shows how a store with selectors avoids needless re-renders.

## 11. A global store: subscribe, getState and selectors
> **In one line:** an external store keeps state outside React, components subscribe to the slice they need, and only those whose slice changed re-render; useSyncExternalStore connects React to it.
>
> **Picture:** a newsletter with topics: you only get an email when your topic has news.

Libraries such as Zustand and Redux Toolkit are this pattern with extras (devtools, middleware, immutable updates). The key rules: updates create new objects (so `Object.is` detects changes) and components select small slices. This is the observer pattern you know from Java, with immutability added.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
import { create } from "zustand";
const useCart = create((set) => ({
  items: [], theme: "light",
  add: (item) => set((s) => ({ items: [...s.items, item] })),
}));
function CartBadge() { const count = useCart((s) => s.items.length); return <span>{count}</span>; }   // re-renders only when the count changes
function ThemeLabel() { const theme = useCart((s) => s.theme); return <span>{theme}</span>; }
```

**Simulation in plain JavaScript (run):** a 15-line store with selector subscriptions; each subscriber logs when it would re-render.

```js
function createStore(init) {
  let state = init;
  const subs = new Set();
  return {
    getState: () => state,
    setState(patch) { const prev = state; state = { ...state, ...(typeof patch === "function" ? patch(state) : patch) }; subs.forEach((s) => s(prev, state)); },
    subscribe(selector, onChange) { const s = (a, b) => { if (!Object.is(selector(a), selector(b))) onChange(selector(b)); }; subs.add(s); return () => subs.delete(s); },
  };
}
const store = createStore({ items: [], theme: "light" });
store.subscribe((s) => s.items.length, (n) => console.log("CartBadge re-renders with", n));
const unsub = store.subscribe((s) => s.theme, (t) => console.log("ThemeLabel re-renders with", t));
store.setState((s) => ({ items: [...s.items, "pen"] }));
store.setState({ theme: "light" });
store.setState({ theme: "dark" });
unsub();
store.setState({ theme: "light" });
console.log(store.getState());
```

**Output:**

```text
CartBadge re-renders with 1
ThemeLabel re-renders with dark
{ items: [ 'pen' ], theme: 'light' }
```

**Java equivalent:**

```java
interface Listener { void changed(Object value); } // the observer pattern
Map<String, List<Listener>> topics = new HashMap<>(); // listeners per slice
topics.computeIfAbsent("theme", k -> new ArrayList<>()).add(v -> System.out.println("ThemeLabel re-renders with " + v)); // subscribe to one slice
topics.getOrDefault("theme", List.of()).forEach(l -> l.changed("dark")); // notify only that slice
```

## 12. Context plus reducer for app-wide state without a library
> **In one line:** put a reducer's state and dispatch in context, so any component can read the state or dispatch actions; split contexts so readers of one part do not re-render for another.
>
> **Picture:** a central switchboard: anyone can place a call, and the operator updates the board.

This is React's built-in "store": `useReducer` (Day 8) at the top, two contexts (one for state, one for dispatch, since dispatch never changes), and a custom hook to read them. It is enough for auth, theme and small carts; for large, frequently changing state a store library with selectors scales better.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
const CartState = createContext(null), CartDispatch = createContext(null);
function CartProvider({ children }) {
  const [state, dispatch] = useReducer(cartReducer, { items: [] });
  return <CartState value={state}><CartDispatch value={dispatch}>{children}</CartDispatch></CartState>;
}
const useCart = () => useContext(CartState);
const useCartDispatch = () => useContext(CartDispatch);
function AddButton({ item }) { const dispatch = useCartDispatch(); return <button onClick={() => dispatch({ type: "add", item })}>Add</button>; }
```

**Simulation in plain JavaScript (run):** the reducer and a dispatch function shared by two "components".

```js
function cartReducer(state, action) {
  switch (action.type) {
    case "add": return { items: [...state.items, action.item] };
    case "remove": return { items: state.items.filter((x) => x !== action.item) };
    default: return state;
  }
}
let state = { items: [] };
const readers = [];
const dispatch = (action) => { const next = cartReducer(state, action); if (next !== state) { state = next; readers.forEach((r) => r(state)); } };
readers.push((s) => console.log("CartSummary sees", s.items));
const AddButton = (item) => () => dispatch({ type: "add", item });
AddButton("pen")(); AddButton("ink")();
dispatch({ type: "remove", item: "pen" });
dispatch({ type: "unknown" });
```

**Output:**

```text
CartSummary sees [ 'pen' ]
CartSummary sees [ 'pen', 'ink' ]
CartSummary sees [ 'ink' ]
```

**Java equivalent:**

```java
@FunctionalInterface interface Reducer<S, A> { S apply(S state, A action); } // the same shape as a JavaScript reducer
Reducer<List<String>, String> add = (s, item) -> Stream.concat(s.stream(), Stream.of(item)).toList(); // add action
System.out.println(add.apply(add.apply(List.of(), "pen"), "ink")); // [pen, ink]
```

## 13. URL state and persisted state
> **In one line:** keep shareable view settings (filters, page, tab) in the URL so links and the back button work; keep user preferences in localStorage behind a small hook.
>
> **Picture:** writing the shelf number on the library slip, so anyone with the slip finds the same book.

URL state survives refresh and sharing; component state does not. localStorage stores strings only (use JSON), is per origin, is readable by any script on the page (never put tokens there carelessly, Day 10), and may be unavailable (private mode, quota), so wrap it in `try`.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
function useLocalStorage(key, initial) {
  const [value, setValue] = useState(() => {
    try { const raw = localStorage.getItem(key); return raw === null ? initial : JSON.parse(raw); } catch { return initial; }
  });
  useEffect(() => { try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* quota or private mode */ } }, [key, value]);
  return [value, setValue];
}
```

**Simulation in plain JavaScript (run):** a Map standing in for localStorage, and filters written to and read from the URL.

```js
const storage = new Map();
const localStorageStub = { getItem: (k) => (storage.has(k) ? storage.get(k) : null), setItem: (k, v) => storage.set(k, String(v)) };
function load(key, initial) { try { const raw = localStorageStub.getItem(key); return raw === null ? initial : JSON.parse(raw); } catch { return initial; } }
console.log(load("theme", "light"));
localStorageStub.setItem("theme", JSON.stringify("dark"));
localStorageStub.setItem("broken", "{not json");
console.log(load("theme", "light"), load("broken", "fallback"), typeof localStorageStub.getItem("theme"));
const filters = { q: "spring boot", page: 2, tags: ["java", "web"] };
const sp = new URLSearchParams();
sp.set("q", filters.q); sp.set("page", String(filters.page)); filters.tags.forEach((t) => sp.append("tag", t));
const shareable = "/links?" + sp.toString();
console.log(shareable);
const back = new URL(shareable, "http://localhost:5173").searchParams;
console.log({ q: back.get("q"), page: Number(back.get("page")), tags: back.getAll("tag") });
```

**Output:**

```text
light
dark fallback string
/links?q=spring+boot&page=2&tag=java&tag=web
{ q: 'spring boot', page: 2, tags: [ 'java', 'web' ] }
```

**Java equivalent:**

```java
java.util.prefs.Preferences prefs = java.util.prefs.Preferences.userRoot().node("demo-not-written"); // a per-user key-value store, like localStorage
System.out.println(prefs.get("theme", "light")); // read with a default; nothing is written here
```

## 14. Optimistic updates with rollback
> **In one line:** update the screen immediately as if the server said yes, send the request, and undo the change if it fails, so the app feels instant.
>
> **Picture:** ticking an item off your list as you hand it to the cashier, and un-ticking it if the card is declined.

Good for likes, toggles and reordering where failure is rare. Keep the previous value to roll back, show an error message on failure, and refetch to reconcile. React 19 has `useOptimistic` for this; data libraries offer the same through mutation callbacks. Practice problem P5 simulates concurrent optimistic updates.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
function LikeButton({ link }) {
  const [likes, setLikes] = useState(link.likes);
  async function like() {
    setLikes((n) => n + 1);                                   // optimistic
    try { const res = await fetch(`/api/links/${link.code}/like`, { method: "POST" }); if (!res.ok) throw new Error(); }
    catch { setLikes((n) => n - 1); alert("Could not like, please retry"); }   // rollback
  }
  return <button onClick={like}>Like {likes}</button>;
}
```

**Simulation in plain JavaScript (run):** one call succeeds and one fails; the display moves instantly and the failure is rolled back.

```js
let likes = 10;
const shown = [];
const server = (ok, ms) => new Promise((resolve, reject) => setTimeout(() => (ok ? resolve() : reject(new Error("500"))), ms));
async function like(ok, ms) {
  likes += 1; shown.push(`optimistic ${likes}`);
  try { await server(ok, ms); shown.push(`confirmed (${likes})`); }
  catch (e) { likes -= 1; shown.push(`rolled back to ${likes} after ${e.message}`); }
}
Promise.all([like(true, 10), like(false, 5)]).then(() => console.log(shown));
```

**Output:**

```text
[
  'optimistic 11',
  'optimistic 12',
  'rolled back to 11 after 500',
  'confirmed (11)'
]
```

**Java equivalent:**

```java
AtomicInteger likes = new AtomicInteger(10); // shown value
likes.incrementAndGet(); // optimistic change
boolean serverOk = false; // the call failed
if (!serverOk) likes.decrementAndGet(); // compensate, like a saga rollback
System.out.println(likes.get()); // 10
```

## 15. Server state is not client state
> **In one line:** data that lives on the server (links, orders) should come from a cache that knows about loading, errors, staleness and refetching, not from hand-written global variables.
>
> **Picture:** reading the departures board instead of copying it into your notebook once.

TanStack Query (or SWR, or React Router loaders) gives you `data`, `isPending`, `error`, caching by key, deduplication, background refetching and invalidation after mutations, which is Day 8's practice problem P4 grown up. Shown, not run, because it needs npm packages:

```tsx
// not run: needs @tanstack/react-query from npm
import { useQuery, useMutation, useQueryClient } from "@tanstack/react-query";
function Links() {
  const qc = useQueryClient();
  const { data, isPending, error } = useQuery({ queryKey: ["links"], queryFn: () => fetch("/api/links").then((r) => r.json()), staleTime: 30_000 });
  const create = useMutation({
    mutationFn: (url: string) => fetch("/api/links", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ url }) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["links"] }),   // refetch the list after creating
  });
  if (isPending) return <p>Loading...</p>;
  if (error) return <p role="alert">Could not load links</p>;
  return <ul>{data.map((l: { code: string }) => <li key={l.code}>{l.code}</li>)}</ul>;
}
```

**Java equivalent:**

```java
// not run: Spring's cache abstraction is the server-side cousin
// @Cacheable("links") List<Link> all() { ... }   @CacheEvict(value = "links", allEntries = true) Link create(...) { ... }
```


## 16. Browser history: push versus replace
> **In one line:** navigate pushes a new history entry; navigate with replace swaps the current one; back and forward move an index, and pushing after going back discards the forward entries.
>
> **Picture:** a stack of visited pages with a bookmark that slides up and down.

Use replace for redirects (login, after a form submit that should not be repeated) so the back button does not loop. Pushing a new page after going back removes the forward history, exactly like browsers do. Practice problem P6 implements this model.

**React (JSX):**

```jsx
// not run: needs React 19 (and React Router for routes) with a bundler such as Vite
const navigate = useNavigate();
navigate("/links/abc");                       // push
navigate("/login", { replace: true });        // replace current entry
navigate(-1);                                  // back
```

**Simulation in plain JavaScript (run):** an array plus an index, the same model browsers use.

```js
const h = { stack: ["/"], i: 0 };
const push = (u) => { h.stack = h.stack.slice(0, h.i + 1).concat(u); h.i = h.stack.length - 1; };
const replace = (u) => { h.stack[h.i] = u; };
const go = (n) => { h.i = Math.max(0, Math.min(h.stack.length - 1, h.i + n)); };
const show = (label) => console.log(label.padEnd(18), h.stack.map((u, k) => (k === h.i ? `[${u}]` : u)).join(" "));
push("/links"); show("push /links");
push("/links/abc"); show("push /links/abc");
go(-1); show("back");
push("/settings"); show("push /settings");
replace("/login"); show("replace /login");
go(5); show("forward 5 (clamped)");
```

**Output:**

```text
push /links        / [/links]
push /links/abc    / /links [/links/abc]
back               / [/links] /links/abc
push /settings     / /links [/settings]
replace /login     / /links [/login]
forward 5 (clamped) / /links [/login]
```

**Java equivalent:**

```java
Deque<String> back = new ArrayDeque<>(List.of("/")), forward = new ArrayDeque<>(); // two stacks, another classic model
back.push("/links"); forward.clear(); // push clears forward
forward.push(back.pop()); // back
System.out.println(back.peek() + " " + forward); // / [/links]
```

## 17. Java habits that bite in forms, routing and state
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Java habit | Frontend reality | Do this instead |
|---|---|---|
| the server renders each page | the router renders screens in the browser | serve index.html for unknown non-API paths |
| form posts reload the page | React forms send JSON with fetch | preventDefault or form actions |
| validation only with @Valid | users want instant feedback | validate on both sides with the same rules |
| session holds view state | a refresh loses component state | put shareable state in the URL |
| one big session object | one big context re-renders everything | small contexts or a store with selectors |
| cache server data in a map | hand-made caches go stale | a server-state library |
| security checks in controllers | route guards are only UX | the API checks every request |
| redirect after POST | history entries pile up | navigate with replace |
| @RequestParam parses for you | query values are strings | parse numbers and defaults explicitly |
| mutable form-backing objects | state must be replaced, not mutated | spread into a new object |
| errors shown on a new page | errors belong next to fields | aria-describedby and role alert |
| transactions roll back for you | optimistic UI must roll back by hand | keep the previous value and undo on failure |

## 18. Scenarios: what would you do?
> **In one line:** twelve situations from real projects.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | Refreshing /links/abc gives a 404 from Spring | no SPA fallback on the server | forward non-API paths to index.html |
| 2 | Shared link opens page 1 instead of page 3 | page kept in component state | page in the query string |
| 3 | Double links created on a slow network | submit not disabled while pending | isPending disables the button; idempotency key |
| 4 | Form shows no errors but the API says 400 | server rules differ from client rules | map field errors from the response |
| 5 | A user edits JavaScript and opens /admin | client-only guard | the API returns 403; the guard is UX only |
| 6 | Back button returns to the login page | login redirect used push | navigate with replace |
| 7 | Typing in one field re-renders the whole app | form state in a global context | keep form state local |
| 8 | Liked count jumps back and forth | optimistic update without rollback order | rollback by delta, then refetch |
| 9 | /links/new shows the details page | pattern ranking misunderstood | static segments win; check route order |
| 10 | Search with a + sign finds nothing | + decoded as a space | encode with URLSearchParams or encodeURIComponent |
| 11 | App crashes in private browsing | localStorage throws | wrap storage in try and fall back |
| 12 | List is stale after creating an item | cache not invalidated | invalidate the list query after the mutation |

## 19. Interview questions on today
> **In one line:** common questions on forms, routing and state.
>
> **Picture:** the app-architecture round.

**Q1. Controlled versus uncontrolled components?**

<details><summary>Answer</summary>

Controlled inputs take value from state and report changes with onChange; uncontrolled inputs keep their own value, read with FormData or a ref.

</details>

**Q2. How does client-side routing work?**

<details><summary>Answer</summary>

The router matches the URL to a route, renders it, and changes the URL with history.pushState; popstate handles back and forward.

</details>

**Q3. Why does a refresh on a deep link 404?**

<details><summary>Answer</summary>

The server has no file at that path; it must return index.html for non-API routes so the client router can take over.

</details>

**Q4. Where should state live?**

<details><summary>Answer</summary>

In the smallest scope that works: component, common parent, URL, server cache or global store; derive everything else.

</details>

**Q5. Context versus Redux or Zustand?**

<details><summary>Answer</summary>

Context passes values down; with a reducer it is enough for small global state. Stores add selectors (fewer re-renders), devtools and middleware.

</details>

**Q6. What is server state?**

<details><summary>Answer</summary>

Data owned by the backend; manage it with a cache library that handles loading, staleness, refetching and invalidation.

</details>

**Q7. What is an optimistic update?**

<details><summary>Answer</summary>

Showing the expected result before the server confirms, and rolling back if the request fails.

</details>

**Q8. Is client-side validation enough?**

<details><summary>Answer</summary>

No. It is for user experience; the server must validate again because requests can be crafted by hand.

</details>

## 20. What to practise next
> **In one line:** solve the Day 9 set, then connect the frontend to a Spring Boot API.
>
> **Picture:** the app is assembled; next, plug it into the backend.

Practice set: [Day 9 practice problems](day-09-practice-problems.md). Previous: [Day 8](day-08-react-hooks.md). Next: [Day 10: calling a Spring Boot API](day-10-calling-spring-boot.md). Track index: [INDEX](INDEX.md).
