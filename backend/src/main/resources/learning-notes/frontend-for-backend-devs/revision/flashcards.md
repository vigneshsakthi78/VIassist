# Frontend for Backend Developers: Flashcards (all 12 days)

**How to use:** read the question, answer out loud, then open the answer. Mark misses and repeat them tomorrow (spaced repetition). Answers are inside the **Answer** arrows.

_Built from the interview sections of the twelve day notes plus four or five Java-to-frontend translation cards per day._

**Total cards: 144**

## Day 1: How the Browser Works (HTML, CSS, DOM, Rendering, the Request Lifecycle)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-01-how-the-browser-works.md](../day-01-how-the-browser-works.md)_

**1. What happens when you type a URL and press Enter?**
<details><summary>Answer</summary>

URL parsing, DNS, TCP and TLS, an HTTP request with cookies, the server response, HTML parsing into the DOM, CSS into the CSSOM, render tree, layout, paint, composite; scripts and images load along the way.

</details>

**2. What is the DOM?**
<details><summary>Answer</summary>

The tree of objects the browser builds from HTML; JavaScript reads and changes it, and changes trigger layout and paint.

</details>

**3. What is the difference between display:none and visibility:hidden?**
<details><summary>Answer</summary>

display:none removes the element from the render tree and layout; visibility:hidden keeps its space but draws nothing.

</details>

**4. defer versus async?**
<details><summary>Answer</summary>

Both download without blocking the parser; defer runs after parsing in document order, async runs as soon as it arrives in any order.

</details>

**5. What is an origin?**
<details><summary>Answer</summary>

Scheme, host and port together; the same-origin policy isolates pages and is relaxed only by CORS.

</details>

**6. What is a reflow and how do you avoid unnecessary ones?**
<details><summary>Answer</summary>

Recomputing layout; batch DOM writes, avoid reading layout properties between writes, and animate transform and opacity.

</details>

**7. How does event delegation work?**
<details><summary>Answer</summary>

Events bubble, so one listener on a parent can handle events from all its children by checking event.target.

</details>

**8. How do HTTP caching headers affect a frontend deploy?**
<details><summary>Answer</summary>

Hashed asset names can be cached for a year; index.html must be revalidated so it points at the new hashes.

</details>

**9. What happens between typing a URL and seeing a page, in five steps?**
<details><summary>Answer</summary>

DNS lookup, TCP and TLS connection, HTTP request and response, parsing HTML into the DOM (fetching CSS and scripts), then style, layout, paint and composite.

</details>

**10. What is the DOM, in Java terms?**
<details><summary>Answer</summary>

A live tree of node objects built from the HTML, like a parsed org.w3c.dom.Document that JavaScript can read and change; changes are re-rendered on screen.

</details>

**11. Why does a script tag in the head slow the first paint, and what fixes it?**
<details><summary>Answer</summary>

A classic script blocks HTML parsing while it downloads and runs; add defer (or type="module", which defers by default) so parsing continues.

</details>

**12. What is the difference between layout (reflow) and paint?**
<details><summary>Answer</summary>

Layout computes sizes and positions of boxes; paint fills in pixels. Changing width triggers layout, changing colour only paint, and transform or opacity often only compositing.

</details>

## Day 2: HTML and Accessibility Essentials
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-02-html-and-accessibility.md](../day-02-html-and-accessibility.md)_

**13. Why use semantic HTML?**
<details><summary>Answer</summary>

Elements carry meaning and behaviour: keyboard support, roles for screen readers, structure for search engines, and less code.

</details>

**14. div with onclick or button?**
<details><summary>Answer</summary>

button: focusable, Enter and Space work, announced as a button; the div needs tabindex, key handling and a role to match.

</details>

**15. What is the first rule of ARIA?**
<details><summary>Answer</summary>

Do not use ARIA when a native element provides the semantics and behaviour.

</details>

**16. How does a screen reader know what an input is?**
<details><summary>Answer</summary>

Its accessible name: aria-labelledby, aria-label, an associated label, then weaker fallbacks.

</details>

**17. What is the WCAG AA contrast requirement?**
<details><summary>Answer</summary>

4.5:1 for normal text, 3:1 for large text and for UI components.

</details>

**18. alt="" versus no alt?**
<details><summary>Answer</summary>

alt="" marks a decorative image to skip; a missing alt is an error and readers may announce the file name.

</details>

**19. What does tabindex="-1" do?**
<details><summary>Answer</summary>

Makes an element focusable by script but removes it from the Tab sequence.

</details>

**20. How do you prevent XSS when showing user text?**
<details><summary>Answer</summary>

Escape it, or use textContent or framework bindings; never put user text into innerHTML.

</details>

**21. What is semantic HTML and why does a backend developer care?**
<details><summary>Answer</summary>

Elements that say what content is (header, nav, main, button, table) instead of generic div; screen readers, search engines and tests rely on it, as an API relies on correct status codes.

</details>

**22. Why is a div with a click handler not a button?**
<details><summary>Answer</summary>

It is not focusable, not announced as a button and does not react to Enter or Space; a real button gets all of that for free.

</details>

**23. How do you label a form input properly?**
<details><summary>Answer</summary>

A label element with for matching the input id (or wrapping the input); placeholder text is not a label.

</details>

**24. What is the first rule of ARIA?**
<details><summary>Answer</summary>

Do not use ARIA if a native HTML element already has the semantics you need; ARIA changes what is announced, not behaviour.

</details>

## Day 3: CSS Layout (Box Model, Flexbox, Grid, Responsive Design)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-03-css-layout.md](../day-03-css-layout.md)_

**25. Explain the box model.**
<details><summary>Answer</summary>

Content, padding, border, margin; with content-box, width is the content only; with border-box it includes padding and border.

</details>

**26. Flexbox or grid?**
<details><summary>Answer</summary>

Flexbox for one direction (toolbars, rows of items); grid for two dimensions (page shells, galleries); they combine well.

</details>

**27. How do you centre a div?**
<details><summary>Answer</summary>

On the parent: display:flex with justify-content and align-items center, or display:grid with place-items:center.

</details>

**28. What does flex: 1 mean?**
<details><summary>Answer</summary>

flex-grow 1, flex-shrink 1, flex-basis 0, so siblings with flex: 1 share space equally.

</details>

**29. What is an fr?**
<details><summary>Answer</summary>

A share of the space left in the grid container after fixed tracks and gaps.

</details>

**30. What is mobile-first?**
<details><summary>Answer</summary>

Base styles for small screens, then min-width media queries that add layout for larger screens.

</details>

**31. Why does z-index not work?**
<details><summary>Answer</summary>

The element is not positioned, or it is inside a stacking context whose own order is lower.

</details>

**32. em versus rem?**
<details><summary>Answer</summary>

em is relative to the element font size and compounds when nested; rem is relative to the root font size.

</details>

**33. What does box-sizing: border-box change?**
<details><summary>Answer</summary>

width and height include padding and border, so a 200px box stays 200px wide after adding padding; most projects set it on every element.

</details>

**34. Flexbox or grid: when do you use which?**
<details><summary>Answer</summary>

Flexbox for one dimension (a row of buttons, a navbar); grid for two dimensions (page layout, card grids with aligned rows and columns).

</details>

**35. How does CSS decide which rule wins?**
<details><summary>Answer</summary>

Importance, then specificity (inline style, ids, classes and attributes, elements), then source order: the later rule wins among equals.

</details>

**36. What does mobile-first responsive CSS mean?**
<details><summary>Answer</summary>

Write the base styles for small screens, then add min-width media queries that adjust the layout for wider screens.

</details>

## Day 4: JavaScript Core for Java Developers (Types, Equality Traps, Scope, Closures, this)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-04-javascript-core.md](../day-04-javascript-core.md)_

**37. == versus ===?**
<details><summary>Answer</summary>

=== compares type and value without conversion; == converts types first; always use === (x == null is the one accepted shortcut).

</details>

**38. null versus undefined?**
<details><summary>Answer</summary>

undefined means a value was never assigned; null is an explicit "no value"; typeof null is "object" for historical reasons.

</details>

**39. What is a closure?**
<details><summary>Answer</summary>

A function together with the variables of the scope where it was created, which it keeps access to after that scope ends.

</details>

**40. let, const, var?**
<details><summary>Answer</summary>

let and const are block-scoped (const cannot be reassigned); var is function-scoped and hoisted; avoid var.

</details>

**41. How is this determined?**
<details><summary>Answer</summary>

By the call: obj.f() sets this to obj, a plain call leaves it undefined in strict mode, new sets a new object, bind fixes it, and arrow functions use the outer this.

</details>

**42. Why is 0.1 + 0.2 not 0.3?**
<details><summary>Answer</summary>

Numbers are binary IEEE 754 doubles, which cannot represent 0.1 exactly; Java doubles behave the same.

</details>

**43. What is hoisting?**
<details><summary>Answer</summary>

Declarations are processed before code runs: function declarations are fully available, var is undefined until assigned, and let and const are in the temporal dead zone.

</details>

**44. How do you deep-copy an object?**
<details><summary>Answer</summary>

structuredClone (or a library); spread and Object.assign copy one level only.

</details>

**45. Name three JavaScript values that are falsy but are not false.**
<details><summary>Answer</summary>

Any three of 0, -0, 0n, "" (empty string), null, undefined and NaN. Empty arrays and objects are truthy.

</details>

**46. Why does 0.1 + 0.2 !== 0.3, and what do you use for money?**
<details><summary>Answer</summary>

Numbers are IEEE-754 doubles, exactly like Java double; use integer minor units (paise, cents) or a decimal library, and send money as strings in JSON.

</details>

**47. let, const or var?**
<details><summary>Answer</summary>

const by default, let when you must reassign, never var: var is function-scoped and hoisted, which causes the classic loop-closure bug.

</details>

**48. What does this refer to inside an arrow function?**
<details><summary>Answer</summary>

The this of the surrounding code: arrow functions do not have their own this, which makes them safe for callbacks.

</details>

## Day 5: Asynchronous JavaScript (Event Loop, Promises, async/await, fetch)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-05-async-javascript.md](../day-05-async-javascript.md)_

**49. What is the event loop?**
<details><summary>Answer</summary>

The loop that runs one task at a time on the main thread, draining all microtasks after each task, so callbacks run when the stack is empty.

</details>

**50. Microtask versus task?**
<details><summary>Answer</summary>

Microtasks (promise callbacks, queueMicrotask) run right after the current task, all of them; tasks (timers, I/O, events) run one per loop turn.

</details>

**51. Why does setTimeout(fn, 0) not run immediately?**
<details><summary>Answer</summary>

It queues a task, which runs only after the current code and all microtasks finish; browsers also clamp nested timers.

</details>

**52. Promise.all versus allSettled?**
<details><summary>Answer</summary>

all rejects as soon as one input rejects; allSettled always fulfils with a status for every input.

</details>

**53. Does fetch reject on a 500?**
<details><summary>Answer</summary>

No. It rejects only on network errors or abort; check response.ok or response.status.

</details>

**54. How do you cancel a fetch?**
<details><summary>Answer</summary>

Pass signal from an AbortController and call abort(), or use AbortSignal.timeout(ms).

</details>

**55. async/await versus then?**
<details><summary>Answer</summary>

Same promises underneath; await reads sequentially and lets try/catch handle errors, then is useful for small chains.

</details>

**56. How is this different from Java threads?**
<details><summary>Answer</summary>

JavaScript code never runs in parallel on the main thread; waiting is done by the runtime, not by blocked threads, so there are no locks but long code blocks everything.

</details>

**57. Order these: synchronous code, a promise callback, a setTimeout(0) callback.**
<details><summary>Answer</summary>

Synchronous code first, then microtasks (promise callbacks), then the next macrotask (the timer).

</details>

**58. What is the difference between Promise.all and Promise.allSettled?**
<details><summary>Answer</summary>

all rejects as soon as one promise rejects; allSettled waits for all and reports each result, like collecting every CompletableFuture outcome.

</details>

**59. Does fetch reject on a 404 or 500?**
<details><summary>Answer</summary>

No. It resolves with a Response whose ok is false; only network failures (and aborts) reject.

</details>

**60. How do you cancel a fetch?**
<details><summary>Answer</summary>

Pass the signal of an AbortController and call abort(); AbortSignal.timeout(ms) gives a timeout signal.

</details>

## Day 6: TypeScript for Java Developers (Types, Interfaces, Generics, Narrowing)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-06-typescript.md](../day-06-typescript.md)_

**61. interface versus type?**
<details><summary>Answer</summary>

Both describe shapes; interfaces can be reopened and extended with extends; type aliases can also name unions, tuples and computed types. Pick one style per codebase.

</details>

**62. any versus unknown?**
<details><summary>Answer</summary>

any disables checking; unknown accepts anything but must be narrowed before use, so it is the safe choice for untrusted data.

</details>

**63. What is structural typing?**
<details><summary>Answer</summary>

Compatibility is decided by the members a value has, not by declared names; Java is nominal.

</details>

**64. What is a discriminated union?**
<details><summary>Answer</summary>

A union whose members share a literal field (kind or type); checking it narrows to one member.

</details>

**65. What does never mean?**
<details><summary>Answer</summary>

A type with no values: the result of a function that always throws, or what is left after all cases are handled.

</details>

**66. Why can TypeScript not check API responses?**
<details><summary>Answer</summary>

Types are erased at compile time; runtime data must be checked with code such as type guards or a schema library.

</details>

**67. What does strict mode turn on?**
<details><summary>Answer</summary>

strictNullChecks, noImplicitAny, strictFunctionTypes and other checks; it should be on for all new code.

</details>

**68. as versus satisfies?**
<details><summary>Answer</summary>

as overrides the inferred type without checking; satisfies validates against a type and keeps the precise inferred type.

</details>

**69. Structural or nominal typing: which does TypeScript use?**
<details><summary>Answer</summary>

Structural: any value with the right shape fits a type, even without implements. Java is nominal.

</details>

**70. What is the difference between unknown and any?**
<details><summary>Answer</summary>

any switches checking off; unknown accepts anything but forces you to narrow before use, so it is the safe choice for parsed JSON.

</details>

**71. What is a discriminated union?**
<details><summary>Answer</summary>

A union of object types that share a literal field such as kind or status, so a switch on that field narrows to one member, like a sealed interface with records.

</details>

**72. Do TypeScript types exist at run time?**
<details><summary>Answer</summary>

No. They are erased, so incoming data must be validated at run time (with a schema or hand-written checks) before trusting a type.

</details>

## Day 7: React Fundamentals (Components, Props, State, Rendering)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-07-react-fundamentals.md](../day-07-react-fundamentals.md)_

**73. What is JSX?**
<details><summary>Answer</summary>

Syntax that compiles to function calls creating element objects; it is not HTML and not a template language.

</details>

**74. Props versus state?**
<details><summary>Answer</summary>

Props are read-only inputs from the parent; state is data the component owns and changes with a setter, which triggers a re-render.

</details>

**75. What triggers a re-render?**
<details><summary>Answer</summary>

A state change in the component (compared with Object.is), a re-render of its parent, or a context change.

</details>

**76. Why are keys needed?**
<details><summary>Answer</summary>

So React can match list items between renders and keep their state and DOM nodes; they must be stable and unique among siblings.

</details>

**77. What is the virtual DOM?**
<details><summary>Answer</summary>

The tree of plain element objects React builds on each render; React compares it with the previous one and applies minimal DOM changes.

</details>

**78. Why must state be immutable?**
<details><summary>Answer</summary>

React detects changes by reference; a mutated object is the same reference, so React skips the update and memoised children see stale data.

</details>

**79. What does lifting state up mean?**
<details><summary>Answer</summary>

Moving shared state to the closest common ancestor and passing values and callbacks down.

</details>

**80. Is setState synchronous?**
<details><summary>Answer</summary>

No; it queues an update and React batches updates in an event into one re-render; the variable in the current render does not change.

</details>

**81. What is a React component, in Java terms?**
<details><summary>Answer</summary>

A function from props to a description of UI (JSX), closer to a pure template method than to a stateful object.

</details>

**82. Props versus state?**
<details><summary>Answer</summary>

Props are inputs passed by the parent and read-only; state is data the component owns and changes with a setter, which triggers a re-render.

</details>

**83. Why do list items need a key?**
<details><summary>Answer</summary>

So React can match items between renders; use a stable id, not the array index, or state moves to the wrong row when the list changes.

</details>

**84. Why must state be updated immutably?**
<details><summary>Answer</summary>

React compares old and new state by reference; mutating an array in place keeps the same reference, so React may skip the re-render.

</details>

## Day 8: React Hooks (useState, useEffect, useRef, useMemo, useReducer, useContext, Custom Hooks, Common Bugs)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-08-react-hooks.md](../day-08-react-hooks.md)_

**85. What are the rules of hooks?**
<details><summary>Answer</summary>

Call hooks only at the top level of components or custom hooks, in the same order every render; never in conditions, loops or callbacks.

</details>

**86. When does useEffect run?**
<details><summary>Answer</summary>

After the render is committed: after every render without a dependency array, once with [], or when a dependency changes by Object.is.

</details>

**87. What is the cleanup function for?**
<details><summary>Answer</summary>

Undoing the effect (unsubscribe, clear timers, abort requests) before the next run and on unmount.

</details>

**88. useMemo versus useCallback?**
<details><summary>Answer</summary>

useMemo caches a computed value; useCallback caches a function; both keep the old result while dependencies are unchanged.

</details>

**89. useRef versus useState?**
<details><summary>Answer</summary>

Both persist between renders; changing state re-renders, changing ref.current does not.

</details>

**90. What is a stale closure?**
<details><summary>Answer</summary>

A callback that captured values from an old render, such as an interval created with [] that keeps reading the first count.

</details>

**91. When use useReducer?**
<details><summary>Answer</summary>

When state has several related parts or transitions depend on the event type; the reducer is pure and testable.

</details>

**92. Why does my effect run twice?**
<details><summary>Answer</summary>

Strict Mode in development mounts, unmounts and mounts again to check cleanups; production runs it once.

</details>

**93. What do the dependencies of useEffect mean?**
<details><summary>Answer</summary>

The effect re-runs after a render in which any listed value changed; an empty array means after the first render only; no array means after every render.

</details>

**94. What is a stale closure in a hook?**
<details><summary>Answer</summary>

A callback that captured state from an earlier render and keeps using the old value; fix with the functional updater or correct dependencies.

</details>

**95. What are the rules of hooks?**
<details><summary>Answer</summary>

Call hooks only at the top level of a component or custom hook, never in loops, conditions or nested functions, so the call order is the same every render.

</details>

**96. When do you reach for useRef?**
<details><summary>Answer</summary>

For a mutable value that must survive renders without causing one (a timer id, the previous value) or for a reference to a DOM element.

</details>

## Day 9: Forms, Routing and State Management
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-09-forms-routing-state.md](../day-09-forms-routing-state.md)_

**97. Controlled versus uncontrolled components?**
<details><summary>Answer</summary>

Controlled inputs take value from state and report changes with onChange; uncontrolled inputs keep their own value, read with FormData or a ref.

</details>

**98. How does client-side routing work?**
<details><summary>Answer</summary>

The router matches the URL to a route, renders it, and changes the URL with history.pushState; popstate handles back and forward.

</details>

**99. Why does a refresh on a deep link 404?**
<details><summary>Answer</summary>

The server has no file at that path; it must return index.html for non-API routes so the client router can take over.

</details>

**100. Where should state live?**
<details><summary>Answer</summary>

In the smallest scope that works: component, common parent, URL, server cache or global store; derive everything else.

</details>

**101. Context versus Redux or Zustand?**
<details><summary>Answer</summary>

Context passes values down; with a reducer it is enough for small global state. Stores add selectors (fewer re-renders), devtools and middleware.

</details>

**102. What is server state?**
<details><summary>Answer</summary>

Data owned by the backend; manage it with a cache library that handles loading, staleness, refetching and invalidation.

</details>

**103. What is an optimistic update?**
<details><summary>Answer</summary>

Showing the expected result before the server confirms, and rolling back if the request fails.

</details>

**104. Is client-side validation enough?**
<details><summary>Answer</summary>

No. It is for user experience; the server must validate again because requests can be crafted by hand.

</details>

**105. Controlled or uncontrolled input?**
<details><summary>Answer</summary>

Controlled: React state holds the value and onChange updates it (easy validation); uncontrolled: the DOM holds it and you read it on submit (less code).

</details>

**106. Where do you validate a form?**
<details><summary>Answer</summary>

In the browser for fast feedback and on the server for security; the server is the source of truth and its 400 errors must be shown next to fields.

</details>

**107. What is client-side routing?**
<details><summary>Answer</summary>

Changing the URL with the History API and rendering a different component without a full page load; the server must return index.html for those URLs.

</details>

**108. When do you need a global state library?**
<details><summary>Answer</summary>

Only when many distant components share state that props and context make awkward; server data usually belongs in a query cache instead.

</details>

## Day 10: Calling a Spring Boot API (CORS, JWT Storage Trade-offs, CSRF, Error Handling)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-10-calling-spring-boot.md](../day-10-calling-spring-boot.md)_

**109. What is CORS and who enforces it?**
<details><summary>Answer</summary>

A header-based protocol that lets a server allow other origins to read its responses; the browser enforces it, not the server.

</details>

**110. When is a preflight sent?**
<details><summary>Answer</summary>

For methods other than GET, HEAD and POST, for non-safelisted headers such as Authorization, or for content types other than form, multipart and text/plain.

</details>

**111. Why can credentials not be used with Access-Control-Allow-Origin: *?**
<details><summary>Answer</summary>

Browsers require an explicit origin for credentialed requests so a server cannot accidentally share user data with every site.

</details>

**112. Where should a JWT be stored?**
<details><summary>Answer</summary>

It is a trade-off: localStorage is exposed to XSS; HttpOnly cookies resist XSS theft but need CSRF protection; memory plus a refresh cookie is a common balance.

</details>

**113. What is CSRF and how does Spring prevent it?**
<details><summary>Answer</summary>

Another site making the browser send authenticated requests; Spring requires a token the attacker cannot read, sent in a header or parameter.

</details>

**114. Session versus JWT?**
<details><summary>Answer</summary>

Sessions are server-side state with an opaque cookie and easy revocation; JWTs are self-contained and stateless but hard to revoke before expiry.

</details>

**115. How do you avoid CORS entirely?**
<details><summary>Answer</summary>

Serve the app and the API from one origin: a dev proxy in development and same-origin hosting or a reverse proxy in production.

</details>

**116. How should the client handle a 401?**
<details><summary>Answer</summary>

Try one shared token refresh and retry; if that fails, send the user to login and return to the original page afterwards.

</details>

**117. Who enforces CORS?**
<details><summary>Answer</summary>

The browser. The server only sends headers; curl and Postman ignore CORS.

</details>

**118. Why is a JWT payload not secret?**
<details><summary>Answer</summary>

It is only base64url-encoded; anyone holding the token can read it. The signature prevents changes, not reading.

</details>

**119. What does SameSite=Lax do?**
<details><summary>Answer</summary>

It stops the browser from sending the cookie on most cross-site sub-requests (fetch, images, forms that POST) while still sending it on top-level link navigation.

</details>

**120. Why share one refresh promise between parallel 401s?**
<details><summary>Answer</summary>

So only one refresh call happens; with rotating refresh tokens parallel refreshes would invalidate each other and log the user out.

</details>

## Day 11: Testing and Build Tools (npm, Vite, Linting, Vitest; Shown, Not Run)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-11-testing-and-build-tools.md](../day-11-testing-and-build-tools.md)_

**121. What is the difference between dependencies and devDependencies?**
<details><summary>Answer</summary>

Dependencies are needed at run time and bundled for the browser; devDependencies are build and test tools. It is close to Maven's compile versus test or provided scopes.

</details>

**122. Why commit package-lock.json, and when do you use npm ci?**
<details><summary>Answer</summary>

The lockfile pins the exact tree so every install is identical; npm ci installs exactly that, from scratch, and fails if it is out of date, which is what CI needs.

</details>

**123. What does ^1.4.2 allow? And ^0.4.2?**
<details><summary>Answer</summary>

^1.4.2 allows >=1.4.2 <2.0.0; ^0.4.2 allows only >=0.4.2 <0.5.0, because the caret keeps the left-most non-zero part fixed.

</details>

**124. What does Vite do differently in dev and build?**
<details><summary>Answer</summary>

In dev it serves native ES modules with hot module replacement and no bundling; in build it bundles with Rollup, tree-shakes, minifies and writes content-hashed files to dist.

</details>

**125. What is tree shaking and what defeats it?**
<details><summary>Answer</summary>

Dropping exports that are never imported, based on static import and export statements; CommonJS modules, side effects at module level and namespace imports of huge libraries defeat it.

</details>

**126. How do you keep secrets out of a frontend?**
<details><summary>Answer</summary>

You cannot hide anything that ships to the browser; keep secrets on the server and expose only public values through VITE_ variables.

</details>

**127. How do you test a component that calls an API?**
<details><summary>Answer</summary>

Inject or mock the client (vi.fn or MSW), render with Testing Library, act like a user, and assert on what appears on screen and on what the mock received.

</details>

**128. Why is tsc --noEmit needed if Vite compiles TypeScript?**
<details><summary>Answer</summary>

Vite only removes types for speed; tsc is the only step that checks them.

</details>

**129. What is the frontend equivalent of mvn verify?**
<details><summary>Answer</summary>

A script chain: npm ci, then lint, tsc --noEmit, the tests and the build, usually as separate CI steps.

</details>

**130. Why can a VITE_ variable never hold a secret?**
<details><summary>Answer</summary>

Vite pastes its value into the JavaScript bundle at build time, and anyone can download the bundle.

</details>

**131. What is hot module replacement?**
<details><summary>Answer</summary>

The dev server swaps an edited module in the running page without a full reload, keeping state where possible.

</details>

**132. What is the test pyramid for a frontend?**
<details><summary>Answer</summary>

Many unit tests, a good number of component tests, a few contract tests and a handful of end-to-end tests.

</details>

## Day 12: A Full-Stack Mini Project (a React UI for the URL Shortener)
> **In one line:** 12 cards: the interview questions of the note plus the Java-to-frontend translations you need daily.
>
> **Picture:** a stack of index cards with the Java idea on the front and the browser idea on the back.

_Source: [day-12-full-stack-mini-project.md](../day-12-full-stack-mini-project.md)_

**133. Walk me through the architecture.**
<details><summary>Answer</summary>

A React and TypeScript single-page app built with Vite, served as static files by the Spring Boot service that also exposes the REST API and the redirect endpoint; PostgreSQL stores links and Redis caches lookups. In development Vite proxies /api to Spring, so there is one origin and no CORS.

</details>

**134. How does the frontend handle errors?**
<details><summary>Answer</summary>

One fetch wrapper turns non-2xx responses into an ApiError with the problem+json body and Retry-After; a table maps 400 to the URL field, 409 to the alias field, 429 to a countdown and 5xx to a retry banner.

</details>

**135. How did you avoid duplicate links from double clicks?**
<details><summary>Answer</summary>

The form is a reducer whose submit action is ignored while a request is in flight, and the button is disabled; late responses are ignored unless the form is still submitting.

</details>

**136. How do short codes and app routes coexist?**
<details><summary>Answer</summary>

App route names are reserved words that cannot be aliases, Spring forwards only those routes to index.html, everything under /api and /assets has its own handler, and any other single segment is treated as a code.

</details>

**137. Where is the API key kept?**
<details><summary>Answer</summary>

Users type it when they delete; it is held in memory for the session and never stored in localStorage or built into the bundle.

</details>

**138. How is it tested?**
<details><summary>Answer</summary>

Unit tests for the validator and reducer, component tests with a mocked client, MockMvc tests on the Spring side for the same contract, and one Playwright test that creates and follows a link against the real jar.

</details>

**139. What would you do next?**
<details><summary>Answer</summary>

Generate the TypeScript types from the OpenAPI document, add an expiry date picker with time-zone handling, and add a small dashboard that polls click counts.

</details>

**140. Why does a single-page app need SPA forwarding on the server?**
<details><summary>Answer</summary>

Deep links such as /stats/abc are client routes; after a refresh the server must answer with index.html instead of 404.

</details>

**141. Why reserve app route names in a URL shortener?**
<details><summary>Answer</summary>

Otherwise someone can create an alias such as stats that captures the app route.

</details>

**142. Optimistic update: what must you add?**
<details><summary>Answer</summary>

A rollback when the server call fails, restoring the item at its original position.

</details>

**143. Why mirror the Java DTOs as TypeScript types?**
<details><summary>Answer</summary>

So the compiler checks every use of the API data in the UI; generating them from OpenAPI keeps both sides in sync.

</details>

**144. What cache headers does the packaged app need?**
<details><summary>Answer</summary>

Immutable, one-year caching for content-hashed assets and no-cache for index.html.

</details>

## After the cards
> **In one line:** turn misses into practice.
>
> **Picture:** a coach circling the drills you fumbled.

Missed a card? Re-read that section of the day note, then solve one problem from that day's practice set. Traps are collected in [weak spots](weak-spots.md); the full plan is in the [revision plan](revision-plan.md).
