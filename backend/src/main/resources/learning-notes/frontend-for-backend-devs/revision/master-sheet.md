# Frontend for Backend Developers: Master Sheet

**Goal:** every big idea of the twelve days on one page, each beside the Java or Spring idea you already know. Use it for a last look before an interview.

## Day 1: How the Browser Works (HTML, CSS, DOM, Rendering, the Request Lifecycle)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-01-how-the-browser-works.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| Servlet request lifecycle | URL to DNS, TCP and TLS, HTTP, parse, render | the browser is the client runtime |
| org.w3c.dom.Document | the DOM | live, changes repaint |
| template rendering | style, layout, paint, composite | layout is the expensive step |
| blocking I/O in a request | a script without defer blocks parsing | use defer or type=module |

Note: [Day 1](../day-01-how-the-browser-works.md).

## Day 2: HTML and Accessibility Essentials
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-02-html-and-accessibility.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| an API with proper status codes | semantic HTML | meaning for tools and people |
| input validation annotations | required, type=email, pattern | plus server checks |
| API documentation | labels, headings, landmarks | screen readers navigate by them |
| a custom protocol | ARIA | use native elements first |

Note: [Day 2](../day-02-html-and-accessibility.md).

## Day 3: CSS Layout (Box Model, Flexbox, Grid, Responsive Design)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-03-css-layout.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| layout managers in Swing | flexbox (1D) and grid (2D) | grid for pages, flex for rows |
| class hierarchy | the cascade and specificity | later rule wins among equals |
| padding inside a JPanel | box model, border-box | width includes padding |
| different deployment profiles | media queries | mobile first, min-width |

Note: [Day 3](../day-03-css-layout.md).

## Day 4: JavaScript Core for Java Developers (Types, Equality Traps, Scope, Closures, this)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-04-javascript-core.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| equals versus == | === versus == | never use == |
| long and BigDecimal | double only; BigInt; strings for money | ids as strings in JSON |
| effectively final captures | closures capture variables | let per loop iteration |
| this is fixed | this depends on the call | arrow functions keep it |

Note: [Day 4](../day-04-javascript-core.md).

## Day 5: Asynchronous JavaScript (Event Loop, Promises, async/await, fetch)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-05-async-javascript.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| ExecutorService queue | event loop: microtasks then macrotasks | promise callbacks first |
| CompletableFuture | Promise | then, catch, finally |
| allOf and join | Promise.all, allSettled, race, any | all fails fast |
| RestClient throws on 4xx | fetch resolves on 4xx | check res.ok |

Note: [Day 5](../day-05-async-javascript.md).

## Day 6: TypeScript for Java Developers (Types, Interfaces, Generics, Narrowing)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-06-typescript.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| nominal types | structural types | shape decides |
| Object | unknown (safe) and any (unsafe) | prefer unknown |
| sealed interface with records | discriminated union | switch on a literal field |
| generics with reified checks at runtime (casts) | generics erased like Java | validate at boundaries |

Note: [Day 6](../day-06-typescript.md).

## Day 7: React Fundamentals (Components, Props, State, Rendering)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-07-react-fundamentals.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| a view template | a component: props in, JSX out | pure function of props and state |
| fields in a controller | state with useState | setter triggers a render |
| equals and hashCode in a Set | keys in lists | stable ids, not indexes |
| defensive copies | immutable updates | new object, new reference |

Note: [Day 7](../day-07-react-fundamentals.md).

## Day 8: React Hooks (useState, useEffect, useRef, useMemo, useReducer, useContext, Custom Hooks, Common Bugs)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-08-react-hooks.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| lifecycle callbacks | useEffect with dependencies | cleanup before re-run |
| a field that does not trigger anything | useRef | mutable, no render |
| a cache with @Cacheable | useMemo | recompute when deps change |
| a helper service | a custom hook | name starts with use |

Note: [Day 8](../day-08-react-hooks.md).

## Day 9: Forms, Routing and State Management
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-09-forms-routing-state.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| Bean Validation | form validation in state | server stays the source of truth |
| @RequestMapping | client-side routes | server forwards to index.html |
| @RequestParam | URLSearchParams | values are strings |
| a singleton bean holding state | context or a store | only for truly shared state |

Note: [Day 9](../day-09-forms-routing-state.md).

## Day 10: Calling a Spring Boot API (CORS, JWT Storage Trade-offs, CSRF, Error Handling)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-10-calling-spring-boot.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| @CrossOrigin and CorsConfigurationSource | CORS enforced by the browser | preflight for JSON and Authorization |
| HTTP session | cookie (HttpOnly) or token (memory) | XSS versus CSRF trade-off |
| CsrfFilter | X-XSRF-TOKEN header from the cookie | only for cookie auth |
| ProblemDetail | one ApiError and a message table | field errors next to inputs |

Note: [Day 10](../day-10-calling-spring-boot.md).

## Day 11: Testing and Build Tools (npm, Vite, Linting, Vitest; Shown, Not Run)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-11-testing-and-build-tools.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| pom.xml | package.json | ranges plus a lockfile |
| mvn verify | npm ci, lint, tsc, test, build | tsc is the only type check |
| JUnit and Mockito | Vitest and vi.fn | reset mocks between tests |
| application-prod.properties | .env.production and VITE_ variables | everything in the bundle is public |

Note: [Day 11](../day-11-testing-and-build-tools.md).

## Day 12: A Full-Stack Mini Project (a React UI for the URL Shortener)
> **In one line:** the Java idea on the left, the frontend idea in the middle; details in day-12-full-stack-mini-project.md.
>
> **Picture:** a two-column phrasebook.

| Java or backend idea | Frontend equivalent | Remember |
|---|---|---|
| record DTOs | TypeScript types mirroring them | or generate from OpenAPI |
| @RestControllerAdvice | error-to-message mapping | 400 field, 409 alias, 429 wait |
| a jar with static resources | dist copied into static | SPA forwarding for app routes |
| 302 instead of 301 | immutable hashed assets, no-cache index.html | deploys show up immediately |

Note: [Day 12](../day-12-full-stack-mini-project.md).

Back to the [track index](../INDEX.md).
