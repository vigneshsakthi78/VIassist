# Frontend Day 11: Testing and Build Tools (npm, Vite, Linting, Vitest; Shown, Not Run)

**Goal:** understand the frontend toolchain the way you understand Maven or Gradle: what `package.json`, `npm`, the lockfile and `node_modules` do, how version ranges are resolved, what a bundler such as Vite does to your code (module graph, tree shaking, content hashes, environment variables), how linting and formatting fit in, and how frontend tests are written (unit tests, mocks, fake timers, component tests, end-to-end tests). The tools themselves are npm packages, so their commands are shown and marked "not run"; the ideas behind them are rebuilt in small plain-JavaScript programs that do run.

**Facts used today (from official docs, read without saving):**
- **npm docs (package.json, npm ci, scripts):** `package.json` must be real JSON; `name` and `version` are required only to publish; `npm ci` needs an existing `package-lock.json`, fails if it does not match `package.json` instead of updating it, deletes an existing `node_modules` first, and never writes to `package.json` or the lockfile; `npm run <name>` also runs `pre<name>` and `post<name>` scripts when they exist; `npm test` is a shortcut for the `test` script.
- **node-semver README (bundled with npm):** a caret range `^1.2.3` allows changes that do not modify the left-most non-zero part, so `^1.2.3` is `>=1.2.3 <2.0.0`, `^0.2.3` is `>=0.2.3 <0.3.0` and `^0.0.3` is `>=0.0.3 <0.0.4`; a tilde range `~1.2.3` allows patch changes only, `>=1.2.3 <1.3.0`; pre-release versions match only when the range opts into them.
- **Node.js docs (modules):** a bare import such as `require("react")` is looked up in `node_modules` folders, starting in the importing file's folder and walking up to the root; folders that are themselves named `node_modules` are skipped when building that list.
- **Vite docs (env variables and modes):** only variables prefixed `VITE_` are exposed to client code through `import.meta.env`, always as strings, and are statically replaced at build time; `.env`, `.env.local`, `.env.[mode]` and `.env.[mode].local` are loaded, mode-specific files win over generic ones, and variables already in the process environment win over all files; `vite` (dev) runs in `development` mode and `vite build` in `production` mode; `VITE_*` values must not contain secrets because they end up in the bundle.

**How this note was verified:** every JavaScript block was run with node v24.22.1 and its real output is pasted below it; no npm package was installed, so blocks that need Vite, Vitest, ESLint, Prettier, Testing Library or Playwright are marked "not run". Shell commands are shown in `bash` blocks marked "not run" because they would download packages. Every plain Java equivalent was compiled with JDK 21.

## 1. The toolchain map: Maven and Gradle, translated
> **In one line:** a frontend project has the same jobs as a Java build (dependencies, compile, test, package, check style), split across several small tools instead of one.
>
> **Picture:** a Swiss army knife (Maven) versus a toolbox of single-purpose tools (npm, Vite, Vitest, ESLint, Prettier).

Read this table once; the rest of the note fills in each row. The big difference: Maven is one program with a fixed lifecycle, while a frontend project wires small tools together through `scripts` in `package.json`.

| Job | Java world | Frontend world | Notes |
|---|---|---|---|
| project file | pom.xml or build.gradle | package.json | JSON only, no comments |
| dependency download | Maven Central into ~/.m2 | the npm registry into ./node_modules | per project, not shared |
| exact versions | versions pinned in the pom | package-lock.json | commit it |
| clean CI install | mvn -B dependency:go-offline | npm ci | fails if the lockfile is stale |
| compile | javac | tsc (type check) plus esbuild or Rollup (transform) | Vite drives both |
| package | jar or war | a dist folder of static files | HTML, JS, CSS, images |
| dev run | spring-boot:run plus DevTools | vite dev server with hot module replacement | serves source files directly |
| unit tests | JUnit 5 | Vitest or Jest | describe, it, expect |
| mocks | Mockito | vi.fn and vi.mock | module mocking is built in |
| web tests | MockMvc | Testing Library with jsdom | query by role and text |
| end-to-end | Selenium | Playwright or Cypress | real browsers |
| static analysis | Checkstyle, SpotBugs, PMD | ESLint | rules as plugins |
| formatting | Spotless or google-java-format | Prettier | no arguments about style |

## 2. package.json: the pom.xml of a frontend project
> **In one line:** package.json names the project, lists runtime dependencies and dev-only dependencies with version ranges, and defines named scripts.
>
> **Picture:** a shopping list with brand names and "or similar" notes, plus a list of chores.

`dependencies` end up in the browser bundle (React, a router); `devDependencies` are build and test tools (Vite, Vitest, ESLint, TypeScript), like Maven's `test` and `provided` scopes. `"type": "module"` makes `.js` files ES modules. Because it is plain JSON, you can read it with any JSON parser, which is all the block below does.

**JavaScript:**

```js
const pkg = JSON.parse(`{
  "name": "shortener-ui",
  "private": true,
  "version": "0.1.0",
  "type": "module",
  "scripts": { "dev": "vite", "build": "tsc --noEmit && vite build", "test": "vitest run", "lint": "eslint ." },
  "dependencies": { "react": "^19.0.0", "react-dom": "^19.0.0" },
  "devDependencies": { "vite": "^7.0.0", "vitest": "^3.0.0", "typescript": "~5.8.0", "eslint": "^9.0.0" }
}`);
console.log("scripts:", Object.keys(pkg.scripts).join(", "));
console.log("shipped to the browser:", Object.keys(pkg.dependencies));
console.log("tools only:", Object.keys(pkg.devDependencies).length, "packages");
console.log("build runs:", pkg.scripts.build.split(" && "));
```

**Output:**

```text
scripts: dev, build, test, lint
shipped to the browser: [ 'react', 'react-dom' ]
tools only: 4 packages
build runs: [ 'tsc --noEmit', 'vite build' ]
```

**Java equivalent:**

```java
Map<String, String> dependencies = new TreeMap<>(Map.of("react", "^19.0.0", "react-dom", "^19.0.0")); // like <dependencies> with scope compile
Map<String, String> testScope = new TreeMap<>(Map.of("vitest", "^3.0.0", "eslint", "^9.0.0")); // like <scope>test</scope>
System.out.println(dependencies.keySet() + " " + testScope.size()); // [react, react-dom] 2
```

The version numbers in this example are illustrative; check the current major versions on each tool's site before starting a real project.

## 3. Installing: npm install versus npm ci
> **In one line:** npm install resolves ranges and may update the lockfile; npm ci installs exactly what the lockfile says, from scratch, and fails if the lockfile and package.json disagree.
>
> **Picture:** cooking from a recipe that says "some flour" versus following a sealed meal kit.

Use `npm install` (or `npm install react-router`) on your laptop when you change dependencies; use `npm ci` in CI and Docker builds so every build gets the same tree. Nothing below was run: each command downloads from the npm registry.

```bash
# not run: these commands download packages from the npm registry
npm install                      # resolve ranges, fill node_modules, write package-lock.json
npm install react-router         # add a runtime dependency (like adding a <dependency>)
npm install -D vitest            # add a dev dependency (like <scope>test</scope>)
npm ci                           # CI: delete node_modules, install exactly the lockfile, never edit it
npm outdated                     # list packages with newer versions (like versions:display-dependency-updates)
npm audit                        # known vulnerabilities in the tree (like OWASP dependency-check)
```

**Java equivalent:**

```java
// not run: needs Maven plugins or Spring on the classpath
// mvn -B -ntp verify          // a CI build that resolves the pom's fixed versions
// mvn versions:display-dependency-updates // like npm outdated
```


## 4. Version ranges: caret, tilde and exact
> **In one line:** a caret range allows anything that keeps the left-most non-zero number; a tilde range allows patch updates only; an exact version allows one version.
>
> **Picture:** ordering "a size 9 shoe, any colour" (caret) versus "size 9, black, any lace" (tilde) versus "this exact pair" (exact).

Maven projects almost always pin exact versions; npm projects use ranges and rely on the lockfile to pin. The rules are easy to get wrong for `0.x` versions, where the caret is much stricter. Practice problem P1 implements these rules.

**JavaScript:**

```js
const parse = (v) => v.split(".").map(Number);
const cmp = (a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2];
function satisfies(range, version) {
  const v = parse(version);
  if (range.startsWith("^")) {
    const b = parse(range.slice(1));
    const upper = b[0] > 0 ? [b[0] + 1, 0, 0] : b[1] > 0 ? [0, b[1] + 1, 0] : [0, 0, b[2] + 1];
    return cmp(v, b) >= 0 && cmp(v, upper) < 0;
  }
  if (range.startsWith("~")) { const b = parse(range.slice(1)); return cmp(v, b) >= 0 && cmp(v, [b[0], b[1] + 1, 0]) < 0; }
  return cmp(v, parse(range)) === 0;
}
for (const [r, v] of [["^1.2.3", "1.9.0"], ["^1.2.3", "2.0.0"], ["^0.2.3", "0.2.9"], ["^0.2.3", "0.3.0"], ["^0.0.3", "0.0.4"], ["~1.2.3", "1.2.8"], ["~1.2.3", "1.3.0"], ["1.2.3", "1.2.4"]])
  console.log(r.padEnd(7), v.padEnd(6), satisfies(r, v));
```

**Output:**

```text
^1.2.3  1.9.0  true
^1.2.3  2.0.0  false
^0.2.3  0.2.9  true
^0.2.3  0.3.0  false
^0.0.3  0.0.4  false
~1.2.3  1.2.8  true
~1.2.3  1.3.0  false
1.2.3   1.2.4  false
```

**Java equivalent:**

```java
// Maven ranges exist ([1.2.3,2.0.0) means >=1.2.3 <2.0.0) but are rarely used; this is the caret rule by hand
int[] base = {1, 2, 3}, v = {1, 9, 0}; // ^1.2.3 and a candidate
boolean ok = Arrays.compare(v, base) >= 0 && v[0] == base[0]; // same major, not lower
System.out.println(ok); // true
```

## 5. The lockfile: why the same package.json can give different trees
> **In one line:** a range resolves to the newest matching version at install time, so two installs a month apart can differ; package-lock.json records the exact versions (and hashes) so every install repeats the first one.
>
> **Picture:** a photograph of the shopping trolley, so the next shop buys exactly the same items.

Commit `package-lock.json`. Without it, a new minor release of a dependency can change your build overnight, the frontend version of "works on my machine". The block below resolves the same range against the registry's list on two dates.

**JavaScript:**

```js
const satisfiesCaret = (base, v) => { const [a, b] = [base, v].map((s) => s.split(".").map(Number)); return b[0] === a[0] && (b[1] > a[1] || (b[1] === a[1] && b[2] >= a[2])); };
const newest = (range, published) => published.filter((v) => satisfiesCaret(range.slice(1), v)).sort((x, y) => x.localeCompare(y, undefined, { numeric: true })).at(-1);
const january = ["4.17.0", "4.17.1", "4.18.0", "5.0.0"];
const march = [...january, "4.19.0"];
console.log("install in January:", newest("^4.17.0", january));
console.log("install in March:  ", newest("^4.17.0", march), "<- a different build from the same package.json");
const lock = { "node_modules/router-lib": { version: "4.18.0", integrity: "sha512-PLACEHOLDER" } };
console.log("npm ci in March with the January lockfile:", lock["node_modules/router-lib"].version);
```

**Output:**

```text
install in January: 4.18.0
install in March:   4.19.0 <- a different build from the same package.json
npm ci in March with the January lockfile: 4.18.0
```

**Java equivalent:**

```java
// Maven: <version>4.18.0</version> is already exact, so the pom acts as its own lockfile
String pinned = "4.18.0"; // the version every build uses
System.out.println("every build uses " + pinned); // every build uses 4.18.0
```

## 6. Where does import "react" come from? node_modules resolution
> **In one line:** a bare import is looked up in node_modules folders, starting next to the importing file and walking up to the root; the first match wins.
>
> **Picture:** looking for your keys in the room you are in, then the hallway, then the front door.

This is why two versions of a library can coexist: `lib-a` can carry its own `node_modules/react` deep inside, and code inside `lib-a` finds that one first. It is also why an undeclared ("phantom") dependency can work by accident: it was hoisted to the top-level `node_modules` by someone else's dependency. Java has one flat classpath, so two versions of a class clash instead. Practice problem P2 implements the lookup list.

**JavaScript:**

```js
function lookupDirs(fromDir) {
  const parts = fromDir.split("/").filter(Boolean), dirs = [];
  for (let i = parts.length; i >= 0; i--) {
    if (i > 0 && parts[i - 1] === "node_modules") continue;
    dirs.push("/" + [...parts.slice(0, i), "node_modules"].join("/"));
  }
  return dirs;
}
console.log(lookupDirs("/app/src/components"));
console.log(lookupDirs("/app/node_modules/lib-a/dist"));
```

**Output:**

```text
[
  '/app/src/components/node_modules',
  '/app/src/node_modules',
  '/app/node_modules',
  '/node_modules'
]
[
  '/app/node_modules/lib-a/dist/node_modules',
  '/app/node_modules/lib-a/node_modules',
  '/app/node_modules',
  '/node_modules'
]
```

**Java equivalent:**

```java
// Java: one classpath, searched in order; the first jar that has the class wins for the whole JVM
List<String> classpath = List.of("app.jar", "lib-a.jar", "react-like.jar"); // order matters
System.out.println("searched in order: " + classpath); // searched in order: [app.jar, lib-a.jar, react-like.jar]
```

## 7. ES modules versus CommonJS
> **In one line:** ES modules (import and export) are the standard and what Vite bundles; CommonJS (require and module.exports) is Node's older system; a module runs once and every importer shares the same instance.
>
> **Picture:** two plug standards in one house: new sockets everywhere, a few old ones still in the garage.

In a Vite project you write `import { useState } from "react"` and `export function Button()`. Imports are static, so tools can see the whole graph without running code, which is what makes tree shaking (section 9) possible. `import()` with parentheses loads a module lazily and returns a promise (used for route-level code splitting). Below, a CommonJS script imports an ES module from a `data:` URL to show both styles in one runnable file.

**JavaScript:**

```js
(async () => {
  const esm = await import("data:text/javascript,export const name = 'esm'; export default function add(a, b) { return a + b; }");
  console.log(esm.name, esm.default(2, 3));
  const again = await import("data:text/javascript,export const name = 'esm'; export default function add(a, b) { return a + b; }");
  console.log("same instance on the second import:", esm === again);
  const path = require("node:path");
  console.log("CommonJS require still works:", path.posix.join("src", "main.tsx"));
})();
```

**Output:**

```text
esm 5
same instance on the second import: true
CommonJS require still works: src/main.tsx
```

**Java equivalent:**

```java
// Java: import is compile-time only; a class is loaded once per class loader, like a module instance
Class<?> a = String.class, b = Class.forName("java.lang.String"); // two ways to get it
System.out.println(a == b); // true
```

## 8. What a bundler does: the module graph
> **In one line:** starting from the entry file, the bundler follows imports to build a graph, orders modules so dependencies run first, and writes a few files instead of hundreds.
>
> **Picture:** a librarian who reads the first book's references, fetches those books, then their references, and shelves them in reading order.

Browsers can load ES modules directly (that is what the Vite dev server serves), but hundreds of small requests are slow in production, so `vite build` uses Rollup to bundle. Each module runs once, after the modules it imports (a depth-first, post-order walk); a cycle is broken by not re-entering a module that is still being evaluated. Practice problem P3 computes this order.

**JavaScript:**

```js
const graph = {
  "main.tsx": ["App.tsx", "api.ts"],
  "App.tsx": ["LinkForm.tsx", "api.ts"],
  "LinkForm.tsx": ["validate.ts"],
  "api.ts": ["config.ts"],
  "validate.ts": [],
  "config.ts": [],
};
const order = [], seen = new Set();
(function visit(m) {
  if (seen.has(m)) return;
  seen.add(m);
  for (const dep of graph[m]) visit(dep);
  order.push(m);
})("main.tsx");
console.log(order.join(" -> "));
```

**Output:**

```text
validate.ts -> LinkForm.tsx -> config.ts -> api.ts -> App.tsx -> main.tsx
```

**Java equivalent:**

```java
Map<String, List<String>> graph = Map.of("main", List.of("app", "api"), "app", List.of("api"), "api", List.of()); // who imports whom
List<String> order = new ArrayList<>(); Set<String> seen = new HashSet<>(); // result and visited
Deque<String> todo = new ArrayDeque<>(List.of("api", "app", "main")); // a precomputed post-order, as javac would order compilation
while (!todo.isEmpty()) { String m = todo.poll(); if (seen.add(m)) order.add(m); } // each once
System.out.println(order + " " + graph.size()); // [api, app, main] 3
```

## 9. Tree shaking: dropping code nobody uses
> **In one line:** because imports and exports are static, the bundler marks the exports reachable from the entry and leaves the rest out of the bundle.
>
> **Picture:** shaking a tree so the dead leaves fall and only the living branches stay.

Import only what you use (`import { format } from "date-lib"`) and prefer libraries published as ES modules. Code with side effects at module level (for example, a polyfill that patches a global) cannot be dropped safely; packages declare `"sideEffects": false` in `package.json` to say they have none. The JVM does something similar only at the class level (ProGuard or GraalVM native-image reachability). Practice problem P4 computes the kept set.

**JavaScript:**

```js
const uses = {
  "main.run": ["utils.formatDate", "api.getLink"],
  "api.getLink": ["utils.json"],
  "api.deleteLink": ["utils.json"],
  "utils.formatDate": [],
  "utils.json": [],
  "utils.slugify": [],
};
const keep = new Set(["main.run"]), queue = ["main.run"];
while (queue.length) for (const u of uses[queue.shift()]) if (!keep.has(u)) { keep.add(u); queue.push(u); }
console.log("kept:   ", [...keep].sort());
console.log("dropped:", Object.keys(uses).filter((k) => !keep.has(k)).sort());
```

**Output:**

```text
kept:    [ 'api.getLink', 'main.run', 'utils.formatDate', 'utils.json' ]
dropped: [ 'api.deleteLink', 'utils.slugify' ]
```

**Java equivalent:**

```java
Map<String, List<String>> uses = Map.of("main", List.of("a"), "a", List.of("b"), "b", List.of(), "unused", List.of()); // call graph
Set<String> keep = new TreeSet<>(List.of("main")); Deque<String> q = new ArrayDeque<>(keep); // start at the entry
while (!q.isEmpty()) for (String u : uses.get(q.poll())) if (keep.add(u)) q.add(u); // breadth-first reachability
System.out.println(keep); // [a, b, main]
```

## 10. Content hashes and caching
> **In one line:** the build names each file after a hash of its contents, so it can be cached for a year; index.html is never cached long because it points at the current hashed names.
>
> **Picture:** a library that stamps each edition with a unique number, so an old copy is never mistaken for the new one.

After `vite build`, `dist/assets/index-<hash>.js` changes name whenever its content changes. Serve hashed assets with `Cache-Control: public, max-age=31536000, immutable` and `index.html` with `Cache-Control: no-cache` (revalidate every time). Spring's resource chain can do the same for server-rendered apps (`VersionResourceResolver` with a content strategy).

**JavaScript:**

```js
const { createHash } = require("node:crypto");
const hashed = (name, content) => {
  const h = createHash("sha256").update(content).digest("hex").slice(0, 8);
  const dot = name.lastIndexOf(".");
  return name.slice(0, dot) + "-" + h + name.slice(dot);
};
console.log(hashed("index.js", "console.log('v1')"));
console.log(hashed("index.js", "console.log('v1')"), "<- same content, same name");
console.log(hashed("index.js", "console.log('v2')"), "<- new content, new name");
const cacheHeader = (file) => (/-[0-9a-f]{8}\./.test(file) ? "public, max-age=31536000, immutable" : "no-cache");
for (const f of ["index.html", hashed("index.js", "console.log('v2')")]) console.log(f.padEnd(20), cacheHeader(f));
```

**Output:**

```text
index-fc787e30.js
index-fc787e30.js <- same content, same name
index-a23d0f93.js <- new content, new name
index.html           no-cache
index-a23d0f93.js    public, max-age=31536000, immutable
```

**Java equivalent:**

```java
byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest("console.log('v1')".getBytes()); // same input as the JavaScript
String name = "index-" + HexFormat.of().formatHex(digest).substring(0, 8) + ".js"; // first 8 hex characters
System.out.println(name.length()); // 20
```

## 11. Vite: the dev server and the production build
> **In one line:** in development Vite serves your source files as native ES modules and swaps edited modules in place (hot module replacement); for production it bundles, minifies and hashes everything into dist.
>
> **Picture:** a test kitchen where you taste each dish as you change it, then a factory line that packs the final meals.

Shown, not run (Vite is an npm package). The proxy is the same one used on Day 10 to avoid CORS in development.

```bash
# not run: downloads Vite and starts servers
npm create vite@latest shortener-ui -- --template react-ts   # scaffold a React + TypeScript project
npm run dev                    # dev server on http://localhost:5173 with hot module replacement
npm run build                  # type check, then bundle into dist/ with hashed file names
npm run preview                # serve dist/ locally to test the production build
```

```ts
// not run: vite.config.ts needs the vite and @vitejs/plugin-react packages
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
export default defineConfig({
  plugins: [react()],
  server: { port: 5173, proxy: { "/api": "http://localhost:8080" } },
  build: { outDir: "dist", sourcemap: true },
});
```

**Java equivalent:**

```java
// not run: needs Maven plugins or Spring on the classpath
// spring-boot-devtools restarts the app on change: the closest thing to hot module replacement
// mvn package produces target/app.jar: the closest thing to vite build producing dist/
```


## 12. Environment variables: VITE_ prefix and modes
> **In one line:** only VITE_-prefixed variables reach browser code, as strings, baked in at build time; mode files override generic files and the real environment overrides all files.
>
> **Picture:** a press release: whatever is printed in it is public forever, so never print the safe code.

This mirrors Spring profiles: `.env.production` is like `application-prod.properties`, and environment variables override files in both worlds. The crucial difference: anything in a frontend build is public. An API base URL is fine; an API secret is not, because it ships inside the JavaScript file. Practice problem P5 merges these files.

**JavaScript:**

```js
const files = {
  ".env": { VITE_API_URL: "/api", VITE_TITLE: "Shortener", DB_PASSWORD: "placeholder-never-shipped" },
  ".env.production": { VITE_TITLE: "Shortener (prod)" },
  ".env.production.local": { VITE_API_URL: "https://api.example.com" },
};
function clientEnv(mode, processEnv) {
  const merged = Object.assign({}, files[".env"], files[".env.local"], files[`.env.${mode}`], files[`.env.${mode}.local`], processEnv);
  const out = { MODE: mode };
  for (const [k, v] of Object.entries(merged)) if (k.startsWith("VITE_")) out[k] = String(v);
  return out;
}
console.log(clientEnv("development", {}));
console.log(clientEnv("production", { VITE_TITLE: "from CI" }));
console.log("typeof VITE_RETRIES:", typeof clientEnv("development", { VITE_RETRIES: 3 }).VITE_RETRIES);
```

**Output:**

```text
{ MODE: 'development', VITE_API_URL: '/api', VITE_TITLE: 'Shortener' }
{
  MODE: 'production',
  VITE_API_URL: 'https://api.example.com',
  VITE_TITLE: 'from CI'
}
typeof VITE_RETRIES: string
```

**Java equivalent:**

```java
Properties base = new Properties(), prod = new Properties(); // application.properties and application-prod.properties
base.setProperty("app.title", "Shortener"); prod.setProperty("app.title", "Shortener (prod)"); // the profile file wins
Properties merged = new Properties(); merged.putAll(base); merged.putAll(prod); // later sources override earlier ones
System.out.println(merged.getProperty("app.title")); // Shortener (prod)
```

## 13. Linting: ESLint is Checkstyle plus SpotBugs
> **In one line:** a linter parses your code and reports patterns that are legal but risky (== instead of ===, unused variables, missing hook dependencies); configure it once, run it in CI, fail the build on errors.
>
> **Picture:** a spell checker that also knows common grammar mistakes.

ESLint 9 reads a flat config file, `eslint.config.js`, which exports an array of config objects. For React projects, add the hooks plugin so `react-hooks/rules-of-hooks` and `react-hooks/exhaustive-deps` catch the Day 8 bugs. A real linter works on a syntax tree; the toy rule below works on text, just to show the idea of rule, location and message.

**JavaScript:**

```js
const source = ["let a = 1;", "if (a == '1') {", "  var b = 2;", "  console.log(a !== b);", "}"];
const rules = [
  { id: "eqeqeq", re: /[^=!]([=!]=)[^=]/g, skip: 1, msg: (m) => `use ${m[1]}= instead of ${m[1]}` },
  { id: "no-var", re: /\bvar\b/g, skip: 0, msg: () => "use let or const" },
];
for (const [i, line] of source.entries())
  for (const r of rules)
    for (const m of line.matchAll(r.re)) console.log(`${i + 1}:${m.index + 1 + r.skip} ${r.id} ${r.msg(m)}`);
```

**Output:**

```text
2:7 eqeqeq use === instead of ==
3:3 no-var use let or const
```

**Java equivalent:**

```java
// Checkstyle and SpotBugs do this on the Java syntax tree; here is the same idea on text
String line = "if (a == b) {"; // one source line
int col = line.indexOf("=="); // naive search
System.out.println(col >= 0 ? "1:" + (col + 1) + " compare objects with equals()" : "clean"); // 1:7 compare objects with equals()
```

```js
// not run: eslint.config.js needs eslint, typescript-eslint and eslint-plugin-react-hooks from npm
import js from "@eslint/js";
import tseslint from "typescript-eslint";
import reactHooks from "eslint-plugin-react-hooks";
export default [
  js.configs.recommended,
  ...tseslint.configs.recommended,
  { plugins: { "react-hooks": reactHooks }, rules: { eqeqeq: "error", "no-var": "error", "react-hooks/rules-of-hooks": "error", "react-hooks/exhaustive-deps": "warn" } },
];
```

## 14. Formatting and type checking as build steps
> **In one line:** Prettier rewrites code into one style so reviews discuss logic, not spaces; tsc --noEmit type-checks the whole project because the bundler only strips types and never checks them.
>
> **Picture:** a copy editor (Prettier) and a fact checker (tsc) who both sign off before printing.

This surprises Java developers: Vite (and Node, as used in this track) removes TypeScript types without checking them, so a type error does not stop `vite build` by itself. Put `tsc --noEmit` in the `build` script or the CI pipeline, as the `package.json` in section 2 does.

```bash
# not run: needs prettier and typescript from npm
npx prettier --check .          # fail if any file is not formatted (like spotless:check)
npx prettier --write .          # format every file (like spotless:apply)
npx tsc --noEmit                # type check only; write nothing (like javac -d /dev/null)
npm run lint                    # eslint . from the scripts section
```

**Java equivalent:**

```java
// not run: needs Maven plugins or Spring on the classpath
// mvn spotless:check   fails the build on formatting differences
// javac already refuses to compile on a type error, so Java needs no separate step
```


## 15. Unit tests: Vitest is JUnit with describe and it
> **In one line:** a test file groups cases with describe, writes each case with it (or test), checks results with expect matchers, and shares setup through beforeEach and afterEach.
>
> **Picture:** a checklist on a clipboard: each line a small claim, each tick a passed check.

Vitest uses the same API as Jest and reuses Vite's config, so tests understand TypeScript and imports without extra setup. The mini runner below implements `describe`, `it`, `expect(...).toBe` and `toEqual` and `beforeEach`, to show that a test framework is mostly bookkeeping; the real Vitest file is shown after it.

**JavaScript:**

```js
const { isDeepStrictEqual } = require("node:util");
const tests = [], befores = [];
const describe = (name, body) => body(name);
const beforeEach = (fn) => befores.push(fn);
const it = (name, fn) => tests.push({ name, fn });
const expect = (actual) => ({
  toBe: (want) => { if (!Object.is(actual, want)) throw new Error(`expected ${want}, got ${actual}`); },
  toEqual: (want) => { if (!isDeepStrictEqual(actual, want)) throw new Error(`expected ${JSON.stringify(want)}, got ${JSON.stringify(actual)}`); },
});
const toCode = (n) => { const a = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; let s = ""; do { s = a[n % 62] + s; n = Math.floor(n / 62); } while (n > 0); return s; };
let calls;
describe("toCode", () => {
  beforeEach(() => { calls = 0; });
  it("encodes zero", () => expect(toCode(0)).toBe("0"));
  it("encodes 61 as Z", () => expect(toCode(61)).toBe("Z"));
  it("encodes 62 as 10", () => expect(toCode(62)).toBe("10"));
  it("a deliberately wrong test", () => expect([toCode(1), toCode(2)]).toEqual(["1", "3"]));
});
let passed = 0;
for (const t of tests) {
  befores.forEach((b) => b());
  try { t.fn(); passed++; console.log("  ok  ", t.name); } catch (e) { console.log("  FAIL", t.name, "-", e.message); }
}
console.log(`${passed}/${tests.length} passed`);
```

**Output:**

```text
  ok   encodes zero
  ok   encodes 61 as Z
  ok   encodes 62 as 10
  FAIL a deliberately wrong test - expected ["1","3"], got ["1","2"]
3/4 passed
```

**Java equivalent:**

```java
// JUnit 5: @Test methods, assertEquals, @BeforeEach; written as plain code here so it compiles without junit.jar
String a = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; // base62 alphabet
String got = String.valueOf(a.charAt(61)); // toCode(61)
if (!got.equals("Z")) throw new AssertionError("expected Z, got " + got); // assertEquals("Z", got)
System.out.println("ok"); // ok
```

```ts
// not run: src/code.test.ts needs vitest from npm; run with npm test
import { describe, it, expect, beforeEach } from "vitest";
import { toCode } from "./code";
describe("toCode", () => {
  it("encodes 62 as 10", () => {
    expect(toCode(62)).toBe("10");
  });
  it.each([[0, "0"], [61, "Z"], [3844, "100"]])("toCode(%i) is %s", (n, want) => {
    expect(toCode(n)).toBe(want);
  });
});
```

## 16. Mocks and spies: vi.fn is Mockito.mock
> **In one line:** a mock function records every call and returns what you tell it to, so you can test a component without the real API.
>
> **Picture:** a stunt double who follows the script exactly and keeps a diary of every scene.

`vi.fn()` creates a spy; `mockResolvedValue` makes it return a promise; `toHaveBeenCalledWith` checks the arguments; `vi.mock("./api")` replaces a whole module. Reset spies between tests (`vi.clearAllMocks()` in `beforeEach`, or `clearMocks: true` in the config) or calls leak from one test to the next. The mini `fn` below is enough to test a service that calls an API client.

**JavaScript:**

```js
function fn(impl = () => undefined) {
  const spy = (...args) => { spy.calls.push(args); return impl(...args); };
  spy.calls = [];
  spy.mockReturnValue = (v) => { impl = () => v; return spy; };
  return spy;
}
const api = { createLink: fn().mockReturnValue(Promise.resolve({ code: "abc", shortUrl: "http://localhost:8080/abc" })) };
async function shorten(url, client) {
  if (!url.startsWith("http")) return { error: "must start with http" };
  const link = await client.createLink({ url });
  return { message: "Created " + link.shortUrl };
}
(async () => {
  console.log(await shorten("ftp://x", api), "calls:", api.createLink.calls.length);
  console.log(await shorten("https://example.com", api), "calls:", api.createLink.calls.length);
  console.log("called with:", api.createLink.calls[0][0]);
})();
```

**Output:**

```text
{ error: 'must start with http' } calls: 0
{ message: 'Created http://localhost:8080/abc' } calls: 1
called with: { url: 'https://example.com' }
```

**Java equivalent:**

```java
// Mockito: LinkClient client = mock(LinkClient.class); when(client.create(any())).thenReturn(link); verify(client).create(req);
List<Object[]> calls = new ArrayList<>(); // a hand-made spy keeps the same diary
Function<String, String> client = url -> { calls.add(new Object[] {url}); return "abc"; }; // stubbed answer
System.out.println(client.apply("https://example.com") + " " + calls.size()); // abc 1
```

## 17. Fake timers: testing debounce and timeouts
> **In one line:** fake timers replace setTimeout with a clock you advance by hand, so a test of a 300 ms debounce runs instantly and exactly.
>
> **Picture:** a film editor who skips ahead to the moment that matters instead of watching in real time.

`vi.useFakeTimers()` then `vi.advanceTimersByTime(300)` is the Vitest form; the Java equivalent is injecting a `Clock` (or a `ScheduledExecutorService` you control) instead of calling `Thread.sleep` in tests. The block below writes a tiny fake clock and uses it to test a debounced search box (Day 8).

**JavaScript:**

```js
function fakeClock() {
  let now = 0, timers = [], nextId = 1;
  return {
    setTimeout: (fn, ms) => { const id = nextId++; timers.push({ id, at: now + ms, fn }); return id; },
    clearTimeout: (id) => { timers = timers.filter((t) => t.id !== id); },
    advance(ms) {
      const end = now + ms;
      for (;;) {
        const due = timers.filter((t) => t.at <= end).sort((a, b) => a.at - b.at || a.id - b.id)[0];
        if (!due) break;
        timers = timers.filter((t) => t !== due); now = due.at; due.fn();
      }
      now = end;
    },
  };
}
function debounce(fn, ms, clock) {
  let id = null;
  return (...args) => { clock.clearTimeout(id); id = clock.setTimeout(() => fn(...args), ms); };
}
const clock = fakeClock(), searches = [];
const search = debounce((q) => searches.push(q), 300, clock);
search("r"); clock.advance(100); search("re"); clock.advance(100); search("rea");
clock.advance(299); console.log("after 299 ms:", searches);
clock.advance(1);   console.log("after 300 ms:", searches);
```

**Output:**

```text
after 299 ms: []
after 300 ms: [ 'rea' ]
```

**Java equivalent:**

```java
// Java: inject a Clock instead of reading the system time, then move it in the test
Clock start = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC); // frozen time
Clock later = Clock.offset(start, Duration.ofMillis(300)); // advanced by hand
System.out.println(Duration.between(start.instant(), later.instant()).toMillis()); // 300
```

## 18. Component tests: query the screen like a user
> **In one line:** Testing Library renders a component into a fake DOM (jsdom) and finds elements by role, label or text, the way a user or a screen reader would, not by CSS class.
>
> **Picture:** testing a vending machine by pressing its buttons, not by opening the back panel.

Priority of queries: `getByRole` (with a name), then `getByLabelText`, `getByText`, and only as a last resort `getByTestId`. `getBy...` throws if there is no match or more than one, which makes tests fail loudly; `findBy...` waits for elements that appear after a fetch; `queryBy...` returns null for "should not be there" checks. The runnable block implements `getByRole` over a small accessibility tree; the real test is shown after it.

**JavaScript:**

```js
const screen = [
  { role: "heading", name: "Shorten a link" },
  { role: "textbox", name: "Long URL" },
  { role: "button", name: "Shorten" },
  { role: "button", name: "Clear" },
];
function getByRole(role, { name } = {}) {
  const found = screen.filter((n) => n.role === role && (name === undefined || n.name === name));
  if (found.length !== 1) throw new Error(`expected 1 ${role}${name ? ` named "${name}"` : ""}, found ${found.length}`);
  return found[0];
}
console.log(getByRole("button", { name: "Shorten" }));
for (const q of [["button", {}], ["link", {}]]) {
  try { getByRole(...q); } catch (e) { console.log("throws:", e.message); }
}
```

**Output:**

```text
{ role: 'button', name: 'Shorten' }
throws: expected 1 button, found 2
throws: expected 1 link, found 0
```

**Java equivalent:**

```java
// MockMvc plays the same role on the server: assert on what the client sees, not on internals
Map<String, String> response = Map.of("status", "201", "Location", "/api/v1/urls/abc"); // what a client receives
System.out.println(response.get("status") + " " + response.get("Location")); // 201 /api/v1/urls/abc
```

```jsx
// not run: needs React 19, Vitest and Testing Library from npm
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { LinkForm } from "./LinkForm";
it("shows the short link after submit", async () => {
  const api = { createLink: vi.fn().mockResolvedValue({ shortUrl: "http://localhost:8080/abc" }) };
  render(<LinkForm api={api} />);
  await userEvent.type(screen.getByRole("textbox", { name: "Long URL" }), "https://example.com");
  await userEvent.click(screen.getByRole("button", { name: "Shorten" }));
  expect(await screen.findByText("http://localhost:8080/abc")).toBeInTheDocument();
  expect(api.createLink).toHaveBeenCalledWith({ url: "https://example.com" });
});
```

## 19. End-to-end tests and the test pyramid
> **In one line:** Playwright drives real browsers against the running app and API; keep these few and slow, with many fast unit and component tests underneath.
>
> **Picture:** a pyramid: a wide base of cheap bricks, a narrow tip of expensive ones.

| Layer | Frontend tool | Java counterpart | How many | Speed |
|---|---|---|---|---|
| unit | Vitest | JUnit | hundreds | milliseconds each |
| component | Vitest with Testing Library and jsdom | MockMvc or @WebMvcTest | dozens to hundreds | tens of milliseconds |
| contract or API | MSW handlers matching the OpenAPI spec | Spring Cloud Contract, REST Assured | one per endpoint | fast |
| end-to-end | Playwright or Cypress | Selenium, Testcontainers for the backend | a handful of critical paths | seconds each |

```bash
# not run: downloads Playwright and its browsers
npm init playwright@latest      # scaffold Playwright tests and download browsers
npx playwright test             # run end-to-end tests headless
npx playwright test --ui        # interactive runner with time travel
```

```ts
// not run: e2e/shorten.spec.ts needs @playwright/test and both servers running on localhost
import { test, expect } from "@playwright/test";
test("create and follow a short link", async ({ page }) => {
  await page.goto("http://localhost:5173/");
  await page.getByRole("textbox", { name: "Long URL" }).fill("https://example.com");
  await page.getByRole("button", { name: "Shorten" }).click();
  await expect(page.getByRole("link", { name: /localhost:8080/ })).toBeVisible();
});
```

**Java equivalent:**

```java
// not run: needs Maven plugins or Spring on the classpath
// Selenium WebDriver: driver.get("http://localhost:5173/"); driver.findElement(By.name("url")).sendKeys("https://example.com");
```


## 20. A CI pipeline for the frontend
> **In one line:** install from the lockfile, then lint, type-check, test and build, failing fast; cache the npm cache folder, not node_modules.
>
> **Picture:** an assembly line where every station can stop the belt.

The same shape as a `mvn -B verify` job. Shown as the commands a CI step runs; nothing was run.

```bash
# not run: a CI job; needs network access to the npm registry
npm ci                          # exact install from package-lock.json
npm run lint                    # ESLint, fails on errors
npx tsc --noEmit                # type check
npm test -- --coverage          # Vitest once, with a coverage report
npm run build                   # dist/ with hashed assets, ready to copy into the image
```

**Java equivalent:**

```java
// not run: needs Maven plugins or Spring on the classpath
// mvn -B verify runs compile, checkstyle, test and package in one lifecycle
// cache ~/.m2/repository between runs, like caching ~/.npm
```


## 21. Java habits that bite in the frontend toolchain
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Java habit | Frontend reality | Do this instead |
|---|---|---|
| versions in the build file are exact | package.json holds ranges | commit package-lock.json and use npm ci in CI |
| one shared ~/.m2 for all projects | node_modules is per project | never commit node_modules; add it to .gitignore |
| the compiler stops on type errors | Vite strips types without checking | run tsc --noEmit in build and CI |
| properties files can hold secrets | VITE_ values are baked into public JS | keep secrets on the server |
| env values have types | import.meta.env values are strings | convert with Number or a comparison |
| one class version per JVM | nested node_modules allow several copies | check duplicates with npm ls |
| test-scoped jars never ship | a devDependency imported by app code is bundled anyway | only import runtime packages from src |
| a long Cache-Control on everything | index.html must stay fresh | immutable for hashed assets, no-cache for index.html |
| assertions are synchronous | an unawaited promise lets a test pass early | return or await promises in tests |
| Mockito resets per test class | spies keep calls until cleared | clearAllMocks in beforeEach or clearMocks in config |
| select elements by id in tests | ids and classes change; roles do not | getByRole with a name |
| Thread.sleep in tests | real timers make tests slow and flaky | fake timers |

## 22. Scenarios: what would you do?
> **In one line:** twelve build and test problems from real projects.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | CI build broke overnight with no code change | a caret range picked up a new minor version | commit the lockfile and use npm ci |
| 2 | npm ci fails with "lockfile out of sync" | package.json edited without npm install | run npm install locally and commit both files |
| 3 | Type error reached production | build ran vite build without tsc | make build run tsc --noEmit first |
| 4 | An API key shows up in the browser bundle | it was put in a VITE_ variable | rotate the key; move the call behind the backend |
| 5 | Users see the old app after a deploy | index.html cached for a long time | no-cache for index.html; immutable only for hashed files |
| 6 | Bundle doubled in size | a whole library imported for one function | named imports and an ES-module build of the library |
| 7 | Two copies of React; hooks throw "invalid hook call" | a dependency brought its own React version | npm ls react, then dedupe or align versions |
| 8 | A test passes even when the code is broken | the assertion runs in an unawaited then | await the promise or use findBy queries |
| 9 | Tests pass alone but fail together | spy calls or module state leak between tests | reset mocks and state in beforeEach |
| 10 | A debounce test takes seconds and flakes | real timers | fake timers and advance the clock |
| 11 | A refactor renamed a CSS class and 40 tests broke | tests query by class name | query by role and accessible name |
| 12 | Works on the dev server, blank page after build | wrong base path or absolute imports of /src | set base in vite.config and run npm run preview before deploying |

## 23. Interview questions on today
> **In one line:** common frontend tooling questions for full-stack roles.
>
> **Picture:** the tooling round.

**Q1. What is the difference between dependencies and devDependencies?**

<details><summary>Answer</summary>

Dependencies are needed at run time and bundled for the browser; devDependencies are build and test tools. It is close to Maven's compile versus test or provided scopes.

</details>

**Q2. Why commit package-lock.json, and when do you use npm ci?**

<details><summary>Answer</summary>

The lockfile pins the exact tree so every install is identical; npm ci installs exactly that, from scratch, and fails if it is out of date, which is what CI needs.

</details>

**Q3. What does ^1.4.2 allow? And ^0.4.2?**

<details><summary>Answer</summary>

^1.4.2 allows >=1.4.2 <2.0.0; ^0.4.2 allows only >=0.4.2 <0.5.0, because the caret keeps the left-most non-zero part fixed.

</details>

**Q4. What does Vite do differently in dev and build?**

<details><summary>Answer</summary>

In dev it serves native ES modules with hot module replacement and no bundling; in build it bundles with Rollup, tree-shakes, minifies and writes content-hashed files to dist.

</details>

**Q5. What is tree shaking and what defeats it?**

<details><summary>Answer</summary>

Dropping exports that are never imported, based on static import and export statements; CommonJS modules, side effects at module level and namespace imports of huge libraries defeat it.

</details>

**Q6. How do you keep secrets out of a frontend?**

<details><summary>Answer</summary>

You cannot hide anything that ships to the browser; keep secrets on the server and expose only public values through VITE_ variables.

</details>

**Q7. How do you test a component that calls an API?**

<details><summary>Answer</summary>

Inject or mock the client (vi.fn or MSW), render with Testing Library, act like a user, and assert on what appears on screen and on what the mock received.

</details>

**Q8. Why is tsc --noEmit needed if Vite compiles TypeScript?**

<details><summary>Answer</summary>

Vite only removes types for speed; tsc is the only step that checks them.

</details>

## 24. What to practise next
> **In one line:** solve the Day 11 set, then build the full-stack mini project.
>
> **Picture:** the workshop is set up; next, build something in it.

Practice set: [Day 11 practice problems](day-11-practice-problems.md). Previous: [Day 10](day-10-calling-spring-boot.md). Next: [Day 12: full-stack mini project](day-12-full-stack-mini-project.md). Track index: [INDEX](INDEX.md).
