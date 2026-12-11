# Day R13: Spring Security Leftovers (Custom Auth Filter, OAuth2 Login, Session Fixation, RBAC vs ABAC, Security Tests)

> **Who this is for:** a Spring Boot developer who has used `@PreAuthorize` and JWT, but has never written their own authentication filter, never traced an OAuth2 login, and can't yet say why a rule is ignored or how a session id changes on login.
> **Goal for today:**
> - Write a custom authentication filter (`OncePerRequestFilter`) and put it in the right place in the chain.
> - Run two `SecurityFilterChain`s side by side (stateless API + browser login).
> - Understand OAuth2/OIDC login on the client side, step by step.
> - See session fixation protection working, and what happens when it's switched off.
> - Compare RBAC (roles) and ABAC (attributes) on the same endpoint.
> - Write security integration tests with MockMvc and `spring-security-test`, and see a test catch a real rule-order bug.
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026:
> - JDK 21.0.13, **Spring Boot 3.5.16**, **Spring Security 6.5.11**, Spring Authorization Server (from the Boot 3.5.16 starter), spring-security-test 6.5.11, JUnit 5.12.2.
> - A real **Spring Authorization Server** was started on port 18131 as a tiny OAuth2/OIDC provider. Its real discovery document is pasted in section 3.
> - The app's HTTP behaviour was tested **in-process with MockMvc** (the real filter chain, real controllers, real `@PreAuthorize`). Anything marked **(from memory, not run on the box)** was not run.
>
> **Fixes and changes after a run (disclosed):**
> 1. An earlier worker had started this day; I re-ran everything from scratch myself. I changed the two demo switches (`demo.fixOrder`, `demo.noFixationProtection`) from JVM system properties to Spring properties read through `Environment`, so a test class can flip them with `@SpringBootTest(properties=...)`. Outputs below are from after that change.
> 2. My first start of the app failed, because the app was started at the same moment as the authorization server and `issuer-uri` discovery couldn't connect. I kept this as a real gotcha (section 3.4) and restarted the app after the server was up.
> 3. I had planned to drive the live app with `curl`. That step was not allowed by the box's safety review, so every HTTP check below runs in-process with MockMvc instead. Because of that, the **full browser round trip** of OAuth2 login (log in at the provider, get the code, exchange it for tokens) was **not run**. The first step (the real redirect to the provider) was run, and the rest is marked from memory.
> 4. `AuditRuleTest` (section 6.3) was written on purpose to fail against the buggy rule order, to show a test catching a bug.

---

## 0. The big picture

**One line:** every HTTP request walks through a line of security filters. One of them works out **who you are** (authentication), and the last one decides **whether you may do this** (authorization).

**Analogy:** a port gate. The first guard checks your ID card (authentication: "you are Ravi, planner, India region"). The last guard checks the rule board ("planners may approve voyages") and your details ("Ravi may approve voyage 2 because it's Indian and under his limit"). If you have no ID, you are sent to the ID office (401 / login page). If you have an ID but the rule says no, you're turned away (403).

```
request ─► DelegatingFilterProxy ─► FilterChainProxy ─► pick the FIRST SecurityFilterChain whose matcher matches
                                                          │
                                   ┌──────────────────────┴───────────────────────┐
                           'api' chain (/api/**)                         'web' chain (everything else)
                           stateless, no CSRF                            session, CSRF, form login, OAuth2 login
                           ApiKeyFilter → ... → AuthorizationFilter      ... → OAuth2LoginAuthenticationFilter → ... → AuthorizationFilter
```

**New terms**
- **Authentication**: proving who the caller is. In code, an `Authentication` object (principal + authorities + "authenticated" flag).
- **Authorization**: deciding whether that caller may do this action.
- **Principal**: "the who" inside an `Authentication` (a username, a user object, an OIDC user).
- **GrantedAuthority**: a string permission like `ROLE_ADMIN` or `SCOPE_read`. `hasRole("ADMIN")` checks for `ROLE_ADMIN`.
- **SecurityContext / SecurityContextHolder**: the box holding the current `Authentication`. By default it's a `ThreadLocal`, so each request thread has its own.
- **SecurityFilterChain**: an ordered list of filters plus a matcher that says which requests it handles.
- **FilterChainProxy**: the one servlet filter Spring Security registers. It picks a chain and runs its filters.
- **401 Unauthorized**: "I don't know who you are" (really "unauthenticated"). **403 Forbidden**: "I know who you are, and the answer is no".
- **RBAC**: role-based access control: decisions use only roles. **ABAC**: attribute-based access control: decisions use attributes of the user, the resource, the action and the environment.

---

## 1. Two chains, side by side (real output)

**One line:** you can have many `SecurityFilterChain` beans. `@Order` decides which is tried first, and the **first chain whose `securityMatcher` matches wins**. Only one chain runs per request.

**Analogy:** two gates at the port: a truck gate (machines with API keys, no visitor book) and a visitor gate (people, with a visitor book = HTTP session). A truck never goes through the visitor gate.

The app (`demo.app.App`) prints each chain's filters at startup. **Real output:**
```
CHAIN DefaultSecurityFilterChain defined as 'api' in [demo.app.App] matching [Or [Mvc [pattern='/api/**']]] and having filters [DisableEncodeUrl, WebAsyncManagerIntegration, SecurityContextHolder, HeaderWriter, Logout, ApiKey, RequestCacheAware, SecurityContextHolderAwareRequest, AnonymousAuthentication, SessionManagement, ExceptionTranslation, Authorization]
CHAIN DefaultSecurityFilterChain defined as 'web' in [demo.app.App] matching [any request] and having filters [DisableEncodeUrl, WebAsyncManagerIntegration, SecurityContextHolder, HeaderWriter, Csrf, Logout, OAuth2AuthorizationRequestRedirect, OAuth2LoginAuthentication, UsernamePasswordAuthentication, DefaultResources, DefaultLoginPageGenerating, DefaultLogoutPageGenerating, RequestCacheAware, SecurityContextHolderAwareRequest, AnonymousAuthentication, ExceptionTranslation, Authorization]
```

What to notice:
- The **api** chain has **no `CsrfFilter`** (we disabled it: no cookies, so no CSRF risk) and **our `ApiKeyFilter`** sits exactly where we asked: before where `UsernamePasswordAuthenticationFilter` would be (that filter isn't in this chain, but its slot in the ordering still exists).
- The **web** chain has `OAuth2AuthorizationRequestRedirectFilter` and `OAuth2LoginAuthenticationFilter` because we called `.oauth2Login()`, and `UsernamePasswordAuthenticationFilter` + `DefaultLoginPageGeneratingFilter` because we called `.formLogin()`.
- The **api** chain lists `SessionManagementFilter` and the web chain doesn't (real output). The session fixation work for logins happens inside the authentication filters, through `SessionAuthenticationStrategy` (section 4). Why exactly the stateless chain gets the separate filter in 6.5 is **from memory, not checked on the box**: I believe `STATELESS` configures it to stop session creation.
- `ExceptionTranslationFilter` turns "access denied" into 401/redirect-to-login (anonymous caller) or 403 (known caller). `AuthorizationFilter` is always last.

**The code that was run:**
```java
@Bean @Order(1)
SecurityFilterChain api(HttpSecurity http, Environment env) throws Exception {
  http.securityMatcher("/api/**")
      .csrf(c -> c.disable())
      .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
      .addFilterBefore(new ApiKeyFilter(), UsernamePasswordAuthenticationFilter.class)
      .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
      .authorizeHttpRequests(a -> {
          a.requestMatchers("/api/public/**").permitAll()
           .requestMatchers("/api/admin/**").hasRole("ADMIN");
          if (env.getProperty("demo.fixOrder", Boolean.class, false)) {
            a.requestMatchers("/api/voyages/*/audit").hasRole("AUDITOR")            // specific rule first (the fix)
             .requestMatchers(HttpMethod.GET, "/api/voyages/**").authenticated();
          } else {
            a.requestMatchers(HttpMethod.GET, "/api/voyages/**").authenticated()    // (1) broad rule first...
             .requestMatchers("/api/voyages/*/audit").hasRole("AUDITOR");          // (2) ...so this never applies to GET
          }
          a.requestMatchers(HttpMethod.POST, "/api/voyages/*/approve").hasAnyRole("ADMIN", "PLANNER")
           .anyRequest().denyAll(); });
  return http.build();
}

@Bean @Order(2)
SecurityFilterChain web(HttpSecurity http, Environment env) throws Exception {
  http.authorizeHttpRequests(a -> a.requestMatchers("/", "/login", "/error").permitAll().anyRequest().authenticated())
      .formLogin(f -> f.defaultSuccessUrl("/me", true))
      .oauth2Login(o -> o.defaultSuccessUrl("/me", true))
      .sessionManagement(s -> { if (env.getProperty("demo.noFixationProtection", Boolean.class, false)) s.sessionFixation(f -> f.none()); });
  return http.build();
}
```

**Why `HttpStatusEntryPoint(401)` in the api chain?** Without it, an anonymous API caller would be redirected (302) to a login page, which is useless for a machine. An **AuthenticationEntryPoint** is "what to do when an anonymous caller is denied".

---

## 2. A custom authentication filter (`OncePerRequestFilter`)

**One line:** a custom auth filter reads a credential from the request, turns it into an `Authentication`, puts it into the `SecurityContext`, and passes the request on. It does **not** decide access; `AuthorizationFilter` does that later.

**Analogy:** the ID-card guard only stamps your hand with your name and role. Whether you may enter a room is the job of the door guard further in.

```java
public static class ApiKeyFilter extends OncePerRequestFilter {
  @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
    String key = req.getHeader("X-API-KEY");
    if (key != null) {
      ApiUser u = KEYS.get(key);
      if (u == null) { res.setStatus(401); res.setContentType("application/json"); res.getWriter().write("{\"error\":\"bad api key\"}"); return; }  // stop the chain
      var ctx = SecurityContextHolder.createEmptyContext(); ctx.setAuthentication(new ApiKeyAuthentication(u));
      SecurityContextHolder.setContext(ctx);
    }
    chain.doFilter(req, res);   // no key: continue anonymous; authorization decides later
  }
}

// an Authentication that also carries the user's attributes (needed for ABAC later)
public static class ApiKeyAuthentication extends AbstractAuthenticationToken {
  final ApiUser user;
  ApiKeyAuthentication(ApiUser u) { super(u.roles().stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()); user = u; setAuthenticated(true); }
  @Override public Object getCredentials() { return ""; }
  @Override public Object getPrincipal() { return user; }
  @Override public String getName() { return user.name(); }
}
```
`ApiUser` is `record ApiUser(String name, List<String> roles, String region, BigDecimal limit)`. The demo keys are `k-admin` (asha, ADMIN), `k-plan-in` (ravi, PLANNER, IN, limit 50,000), `k-plan-sg` (mei, PLANNER, SG, 50,000), `k-plan-lo` (dev, PLANNER, IN, 5,000), `k-audit` (kiran, AUDITOR), `k-viewer` (lata, no roles). (These are toy keys inside a demo, not real credentials.)

**Three design choices, and why:**
1. **No key → continue anonymous.** Then `/api/public/**` still works without a key, and protected URLs get a clean 401 from the entry point.
2. **Wrong key → 401 immediately and `return`** (don't call `chain.doFilter`). A wrong key is a definite failure, so there's no point going on.
3. **`createEmptyContext()` + `setContext()`**, not `getContext().setAuthentication(...)`. The second form can change a context object that another thread shares in some setups. The Spring docs recommend the first.

### 2.1 How `OncePerRequestFilter` works inside (simple equivalent code)

**One line:** it remembers in a request attribute that it already ran, so a forward/include or an async dispatch doesn't run it twice.

```java
// simplified version of what Spring's OncePerRequestFilter.doFilter does
public final void doFilter(ServletRequest rq, ServletResponse rs, FilterChain chain) {
  HttpServletRequest req = (HttpServletRequest) rq;
  String flag = getClass().getName() + ".FILTERED";
  if (req.getAttribute(flag) != null || shouldNotFilter(req)) { chain.doFilter(rq, rs); return; }  // already done, or skipped
  req.setAttribute(flag, Boolean.TRUE);
  try { doFilterInternal(req, (HttpServletResponse) rs, chain); }
  finally { req.removeAttribute(flag); }
}
```
Cost: O(1) per request (one attribute get/set). Override `shouldNotFilter(request)` to skip paths (e.g. `/actuator/health`). There are also `shouldNotFilterAsyncDispatch()` and `shouldNotFilterErrorDispatch()`.

### 2.2 Results (real output, MockMvc through the real chain)
```
GET /api/public/ping (no key)                    -> 200 pong
GET /api/admin/stats (no key)                    -> 401
GET /api/admin/stats key=nope                    -> 401 {"error":"bad api key"}
GET /api/admin/stats key=k-admin                 -> 200 stats
GET /api/admin/stats key=k-plan-in               -> 403
GET /api/voyages/1 key=k-viewer                  -> 200 voyage 1
DELETE /api/voyages/1 key=k-admin                -> 403
POST /api/voyages/1/approve key=k-viewer         -> 403
stateless chain created a session? false, Set-Cookie=null
```
**Dry run** of `GET /api/admin/stats` with `k-plan-in`:
1. `FilterChainProxy`: `/api/**` matches → the **api** chain.
2. `ApiKeyFilter`: key found → ravi, `[ROLE_PLANNER]` put in the context.
3. `AnonymousAuthenticationFilter`: context already has an `Authentication` → does nothing.
4. `AuthorizationFilter`: rules are checked top to bottom. `/api/public/**` no; `/api/admin/**` **yes** → `hasRole("ADMIN")` → ravi has `ROLE_PLANNER` only → **deny**.
5. `ExceptionTranslationFilter` catches `AccessDeniedException`. The caller is not anonymous → **403**.

With **no key**, step 2 does nothing, step 3 puts an `AnonymousAuthenticationToken`, step 4 denies, and step 5 sees an anonymous caller → calls the entry point → **401**.

`DELETE /api/voyages/1` as admin gives 403 because no rule matches DELETE until `anyRequest().denyAll()`.

### 2.3 Where else could the filter go?
- **`addFilterBefore/After/At(filter, SomeFilter.class)`**: the position is relative to a known Spring filter. Spring keeps a fixed order number for each built-in filter.
- **Don't make the filter a `@Component`** unless you also stop Boot from registering it as a normal servlet filter. Boot auto-registers every `Filter` bean with the servlet container, so it would run **twice**: once outside Spring Security (before the `SecurityContext` exists) and once inside. Fix: a `FilterRegistrationBean` with `setEnabled(false)`, or just `new` it like we did. **(from memory, not run on the box)**
- **The "Spring way" alternative**: an `AuthenticationConverter` + `AuthenticationManager` + `AuthenticationFilter`. The converter turns the request into an unauthenticated token, and an `AuthenticationProvider` checks it. This is more code, but it plugs into events, `ProviderManager` and multiple providers. A plain `OncePerRequestFilter` is fine for a simple API key. **(from memory, not run on the box)**

---

## 3. OAuth2 / OpenID Connect login on the client side

**One line:** "Login with X" means your app sends the browser to X, X logs the user in and sends back a one-time **code**, and your app swaps the code (server to server) for tokens and builds an `OAuth2AuthenticationToken`.

**Analogy:** a hotel lets you in with a letter from your company. The hotel sends you to your company's office (redirect). The office checks your ID and gives you a sealed ticket (code). The hotel phones the office directly with the ticket number and its own password (client secret) and gets your details (tokens). You never carry the details yourself, so you can't forge them.

**New terms**
- **OAuth2**: a standard for giving an app limited access (scopes) without sharing the password. **OIDC** (OpenID Connect): a layer on OAuth2 that adds **login**: an **ID token** (a signed JWT that says who the user is).
- **Authorization server / provider / issuer**: the system that logs users in and issues tokens (Keycloak, Okta, Azure AD, Google, or Spring Authorization Server).
- **Client**: your app. **client_id / client_secret**: its name and password at the provider.
- **Authorization code flow**: the redirect → code → token swap described above.
- **redirect_uri**: where the provider sends the browser back. It must exactly match a registered value.
- **state**: a random value your app sends and checks on return, to stop forged callbacks (a CSRF defence for login).
- **nonce**: a random value placed into the ID token, to stop replaying an old ID token.
- **PKCE** ("pixie"): the client sends a hash of a secret (`code_challenge`) first, and the secret (`code_verifier`) when swapping the code. A stolen code is useless without it.
- **Discovery**: `/.well-known/openid-configuration`, a JSON document listing the provider's endpoints.

### 3.1 The provider that was run (real)
A real Spring Authorization Server, configured only with properties:
```properties
server.port=18131
spring.security.oauth2.authorizationserver.issuer=http://127.0.0.1:18131
spring.security.oauth2.authorizationserver.client.mack.registration.client-id=mack-web
spring.security.oauth2.authorizationserver.client.mack.registration.client-secret={noop}mack-secret
spring.security.oauth2.authorizationserver.client.mack.registration.client-authentication-methods=client_secret_basic
spring.security.oauth2.authorizationserver.client.mack.registration.authorization-grant-types=authorization_code
spring.security.oauth2.authorizationserver.client.mack.registration.redirect-uris=http://localhost:18130/login/oauth2/code/mack
spring.security.oauth2.authorizationserver.client.mack.registration.scopes=openid,profile
spring.security.oauth2.authorizationserver.client.mack.require-authorization-consent=false
```
Its discovery document, **real output** (first lines):
```json
{
    "issuer": "http://127.0.0.1:18131",
    "authorization_endpoint": "http://127.0.0.1:18131/oauth2/authorize",
    "device_authorization_endpoint": "http://127.0.0.1:18131/oauth2/device_authorization",
    "token_endpoint": "http://127.0.0.1:18131/oauth2/token",
    "token_endpoint_auth_methods_supported": [
        "client_secret_basic",
        "client_secret_post",
        "client_secret_jwt",
        "private_key_jwt",
        "tls_client_auth",
        "self_signed_tls_client_auth"
    ],
    "jwks_uri": "http://127.0.0.1:18131/oauth2/jwks",
    "userinfo_endpoint": "http://127.0.0.1:18131/userinfo",
    "end_session_endpoint": "http://127.0.0.1:18131/connect/logout",
    "response_types_supported": [
        "code"
    ],
```

### 3.2 The client side (our app)
```properties
spring.security.oauth2.client.registration.mack.client-id=mack-web
spring.security.oauth2.client.registration.mack.client-secret=mack-secret
spring.security.oauth2.client.registration.mack.scope=openid,profile
spring.security.oauth2.client.registration.mack.redirect-uri={baseUrl}/login/oauth2/code/{registrationId}
spring.security.oauth2.client.provider.mack.issuer-uri=http://127.0.0.1:18131
```
With `issuer-uri`, Boot calls the discovery URL **at startup** and fills in every endpoint. In the test profile I listed the endpoints by hand (`authorization-uri`, `token-uri`, `jwk-set-uri`, `user-name-attribute`) so tests start without a running provider.

### 3.3 The flow, step by step
1. Browser: `GET /oauth2/authorization/mack`. **`OAuth2AuthorizationRequestRedirectFilter`** builds the request, saves it in the session (with `state` and `nonce`), and redirects. **Real output** (MockMvc, so the host is `localhost` with no port):
   ```
   oauth2 start -> 302
     Location: http://127.0.0.1:18131/oauth2/authorize?response_type=code&client_id=mack-web&scope=openid%20profile&state=RiuwQstsdSCir-eGJQaH5nACO3KjHG6Nfj9W0aPGEEk%3D&redirect_uri=http://localhost/login/oauth2/code/mack&nonce=iY7JnYxrn2As4kAjqqM61r3qLnlOA2tpEd9lCAm4UGM
   ```
   Notice there's **no `code_challenge`**: for a *confidential* client (one with a secret), Spring Security 6.5 doesn't add PKCE unless you turn it on. Public clients (no secret) get PKCE automatically. Many teams turn it on for all clients (`OAuth2AuthorizationRequestCustomizers.withPkce()`). **(PKCE customizer from memory, not run on the box)**
2. The provider shows its login page, the user logs in, and the provider redirects back to `redirect_uri?code=...&state=...`. **(from memory, not run on the box)**
3. **`OAuth2LoginAuthenticationFilter`** handles `/login/oauth2/code/mack`: loads the saved request, checks that `state` matches, and calls the token endpoint with the code and `client_id:client_secret` (HTTP Basic). **(from memory, not run on the box)**
4. For OIDC, `OidcAuthorizationCodeAuthenticationProvider` validates the ID token: signature via `jwks_uri`, `iss`, `aud` = client_id, expiry, and that `nonce` matches. It then builds an `OidcUser` (and may call `userinfo`). **(from memory, not run on the box)**
5. The result is an **`OAuth2AuthenticationToken`** with authorities like `OIDC_USER` and `SCOPE_openid`, saved in the HTTP session, and the browser goes to `/me`. The test version of that object is in section 6 (real output).

**Mapping provider roles to your roles:** by default you get `OIDC_USER` + `SCOPE_*`, not `ROLE_ADMIN`. To use your roles, provide a `GrantedAuthoritiesMapper` bean or a custom `OidcUserService` that reads a `roles` or `groups` claim. **(from memory, not run on the box)**

### 3.4 The startup race (real output)
When the app and the provider were started together, the app failed:
```
WARN ... Exception encountered during context initialization - cancelling refresh attempt: org.springframework.beans.factory.UnsatisfiedDependencyException: Error creating bean with name 'api' defined in demo.app.App: ...
```
The root causes deeper in the same log (real output):
```
Caused by: org.springframework.beans.factory.BeanCreationException: Error creating bean with name 'clientRegistrationRepository' defined in class path resource [org/springframework/boot/autoconfigure/security/oauth2/client/OAuth...
Caused by: java.lang.IllegalArgumentException: Unable to resolve Configuration with the provided Issuer of "http://127.0.0.1:18131"
Caused by: java.net.ConnectException: Connection refused (connect failed)
``` **Lesson:** `issuer-uri` makes the provider a **startup dependency**. In Kubernetes, if Keycloak is down, your pods crash-loop. Options: list the endpoints explicitly (no discovery call), add start ordering or retries, or accept it as fail-fast.

### 3.5 OAuth2 login vs resource server (often confused)
| | `oauth2Login()` (client) | `oauth2ResourceServer().jwt()` |
|---|---|---|
| Who calls you | a **browser** | another **service** or SPA with a bearer token |
| State | HTTP session | stateless, token on every request |
| What it does | runs the redirect + code flow | only validates the incoming JWT |
| Typical use | server-rendered app, BFF for Angular | REST API behind Angular, microservices |

For Angular + Spring Boot, the common secure design is a **BFF** (backend for frontend): Spring does `oauth2Login()` and keeps tokens on the server, Angular only has a session cookie, and the BFF forwards calls with the access token (Spring Cloud Gateway `TokenRelay`). **(from memory, not run on the box)**

---

## 4. Session fixation

**One line:** an attacker plants a session id in your browser *before* you log in. If the id stays the same after login, the attacker's copy of that id is now a logged-in session. The fix is to **change the session id at login**.

**Analogy:** someone hands you a locker key before you enter a gym. You put your valuables in that locker. The person kept a copy of the key. The fix: the gym gives you a **new** locker number at the moment you sign in.

**Attack, step by step**
1. Attacker opens the site and gets `JSESSIONID=A` (anonymous).
2. Attacker gets the victim's browser to use `A` (an old trick was a URL like `;jsessionid=A`, which is why Spring adds `DisableEncodeUrlFilter`; or a cookie set from a sibling subdomain).
3. Victim logs in. If the server keeps `A`, session `A` is now authenticated.
4. Attacker sends `Cookie: JSESSIONID=A` and is logged in as the victim.

**Spring's default:** `sessionFixation().changeSessionId()`. It calls the Servlet 3.1 `HttpServletRequest.changeSessionId()`: same session object and attributes, **new id**. Other options: `migrateSession()` (new session, copy attributes), `newSession()` (new empty session), `none()` (keep the id: unsafe).

**Real output (MockMvc, form login with CSRF token):**
```
fixation: session before login=10 after=12 changed=true -> 302 /me              (default: changeSessionId)
[sessionFixation none] before=1 after=1 changed=false                          (protection switched off)
```
(MockMvc's session ids are simple counters; a real Tomcat id is a long random string.)

**Where it happens inside:** `UsernamePasswordAuthenticationFilter` (and `OAuth2LoginAuthenticationFilter`) call `SessionAuthenticationStrategy.onAuthentication(...)` after a successful login. The default composite strategy includes `ChangeSessionIdAuthenticationStrategy` and `CsrfAuthenticationStrategy`, which also gives you a fresh CSRF token. Simple equivalent code:
```java
// what ChangeSessionIdAuthenticationStrategy boils down to
void onAuthentication(Authentication auth, HttpServletRequest req, HttpServletResponse res) {
  HttpSession s = req.getSession(false);
  if (s != null) {
    String old = s.getId();
    req.changeSessionId();                               // container issues a new id, keeps attributes
    publish(new SessionFixationProtectionEvent(auth, old, req.getSession().getId()));
  }
}
```
O(1). Related settings: `maximumSessions(1)` (concurrent session control), `invalidSessionUrl`, cookie flags `HttpOnly`, `Secure`, `SameSite=Lax` (`server.servlet.session.cookie.*`).

**CSRF in the same run (real output):**
```
GET /me (anonymous)                              -> 302
  Location: http://localhost/login
POST /login without CSRF token                   -> 403
POST /login with CSRF, wrong password            -> 302          (to /login?error, asserted in section 6.3)
```
A login form POST without the CSRF token is rejected with 403 before the password is even checked.

---

## 5. RBAC vs ABAC on the same endpoint

**One line:** RBAC asks "what role do you have?". ABAC asks "who are you, what is this thing, and what are the conditions?".

**Analogy:** RBAC is "all supervisors may sign invoices". ABAC is "a supervisor may sign an invoice from their own region, up to their limit, that someone else raised, and that isn't closed yet".

| | RBAC | ABAC |
|---|---|---|
| Inputs | user's roles | user attributes (region, limit), resource attributes (region, amount, status, creator), action, environment (time, IP) |
| Where in Spring | URL rules (`hasRole`), `@PreAuthorize("hasRole('X')")` | `@PreAuthorize("@bean.check(authentication, #id)")`, a custom `AuthorizationManager`, or a policy engine (OPA, Cedar) |
| Strength | simple, easy to audit | expresses real business rules |
| Weakness | "role explosion" (PLANNER_IN_UNDER_50K...) | harder to test and audit; needs the resource loaded |

**The ABAC policy that was run** (deny-overrides: all DENY rules are checked before any ALLOW):
```java
@Component("abac")
public static class VoyageAbac {
  public boolean canApprove(Authentication auth, long id) {
    Voyage v = VOYAGES.get(id);
    if (v == null || !(auth.getPrincipal() instanceof ApiUser u)) return false;
    if (v.status().equals("CLOSED")) return false;                 // deny overrides everything
    if (v.createdBy().equals(u.name())) return false;              // four-eyes rule: never approve your own
    if (u.roles().contains("ADMIN")) return true;
    return u.roles().contains("PLANNER") && u.region().equals(v.region()) && v.amount().compareTo(u.limit()) <= 0;
  }
}

@PostMapping("/api/voyages/{id}/approve") @PreAuthorize("@abac.canApprove(authentication, #id)")
String approve(@PathVariable long id, Authentication a) { return "approved " + id + " by " + a.getName(); }
```
Voyages: 1 = IN, 4,000, OPEN, by dev · 2 = IN, 20,000, OPEN, by mei · 3 = SG, 20,000, OPEN, by ravi · 4 = IN, 90,000, OPEN, by mei · 5 = IN, 1,000, CLOSED · 6 = SG, 3,000, OPEN, by mei · 9 = doesn't exist.

**Two layers:** the URL rule (RBAC) `hasAnyRole("ADMIN","PLANNER")` runs first in `AuthorizationFilter`; then `@PreAuthorize` (ABAC) runs in the method interceptor.

**Real output** (status for each key × voyage; 200 = approved):
| key (user) | v1 | v2 | v3 | v4 | v5 | v6 | v9 |
|---|---|---|---|---|---|---|---|
| k-admin (asha, ADMIN) | 200 | 200 | 200 | 200 | 403 | 200 | 403 |
| k-plan-in (ravi, IN, 50k) | 200 | 200 | 403 | 403 | 403 | 403 | 403 |
| k-plan-sg (mei, SG, 50k) | 403 | 403 | 200 | 403 | 403 | 403 | 403 |
| k-plan-lo (dev, IN, 5k) | 403 | 403 | 403 | 403 | 403 | 403 | 403 |
| k-audit (kiran, AUDITOR) | 403 | 403 | 403 | 403 | 403 | 403 | 403 |

**Dry runs**
- ravi → v3: PLANNER passes the URL rule. ABAC: OPEN ✓, created by ravi himself → **four-eyes deny** → 403. (It's also SG, but deny-overrides stops at the first deny.)
- mei → v6: OPEN, SG region matches, 3,000 ≤ 50,000, but created by mei → 403.
- dev → v1: 4,000 ≤ 5,000 and IN, but dev created it → 403. dev → v2: 20,000 > 5,000 → 403.
- asha → v5: ADMIN, but CLOSED is checked first → 403. That's why the order is "all denies first".
- kiran → anything: AUDITOR fails the **URL rule**, so the method is never called.
- anyone → v9: unknown id → `false` → **403, not 404**. That leaks less (an attacker can't tell "doesn't exist" from "not yours"), but it confuses developers. Decide on purpose.

**How `@PreAuthorize` works inside (simplified):** `@EnableMethodSecurity` registers an `AuthorizationManagerBeforeMethodInterceptor`. On each call, `PreAuthorizeAuthorizationManager` evaluates the SpEL expression with a `MethodSecurityEvaluationContext`. `authentication` is the current `Authentication`, `#id` is the method argument (needs `-parameters`, which Boot's Maven plugin sets), and `@abac` looks up the bean. `false` → `AuthorizationDeniedException` (a subclass of `AccessDeniedException`) → 403. Cost: one SpEL evaluation per call (the parsed expression is cached).

---

## 6. Security integration tests

**One line:** `spring-security-test` lets MockMvc run requests through the **real** filter chain with a fake logged-in user, so you test rules, not just controllers.

**Tools** (all used in the run)
- `@WithMockUser(username, roles)`: puts a `UsernamePasswordAuthenticationToken` into the context for the whole test method.
- `.with(user("asha").roles("ADMIN"))`: the same, per request.
- `.with(oauth2Login())` / `.with(oidcLogin())`: a fake `OAuth2AuthenticationToken`, with no provider needed.
- `.with(csrf())`: adds a valid CSRF token.
- `formLogin().user(..).password(..)`: performs a real form login POST.
- `jwt()` for resource servers, and `@WithUserDetails` to load a real user from your `UserDetailsService` (not used today).

### 6.1 Real output
```
@WithMockUser PLANNER GET /me                    -> 200 UsernamePasswordAuthenticationToken ravi [ROLE_PLANNER] sess…
user(asha).roles(ADMIN) GET /me                  -> 200 UsernamePasswordAuthenticationToken asha [ROLE_ADMIN] sessio…
oauth2Login() GET /me                            -> 200 OAuth2AuthenticationToken user [OAUTH2_USER, SCOPE_read] ses…
oidcLogin() sub=vicky GET /me                    -> 200 OAuth2AuthenticationToken vicky [OIDC_USER, SCOPE_read] sess…
formLogin(vicky/pw) via SecurityMockMvc          -> 302
```
Note the default fake authorities: `oauth2Login()` gives `OAUTH2_USER` + `SCOPE_read`. If your app maps roles from claims, set authorities explicitly in the test, or the test proves nothing.

### 6.2 The rule-order trap (real output)
With the broad rule first, a user with **no roles** can read the audit page:
```
GET /api/voyages/1/audit key=k-viewer (ORDER TRAP) -> 200 audit 1
GET /api/voyages/1/audit key=k-audit             -> 200 audit 1
```
With the specific rule first (`demo.fixOrder=true`):
```
[fixOrder] GET /api/voyages/1/audit key=k-viewer -> 403
[fixOrder] GET /api/voyages/1/audit key=k-audit -> 200
[fixOrder] GET /api/voyages/1 key=k-viewer -> 200
```
**Why:** `authorizeHttpRequests` checks rules **top to bottom and stops at the first match**. `GET /api/voyages/**` matches `/api/voyages/1/audit`, so the `AUDITOR` rule is never reached. Rule: **specific before general**. Spring does not warn you about this one. (It does refuse to start if you add a rule after `anyRequest()`: from memory, not run on the box.)

### 6.3 A test catching the bug (real output)
```java
@SpringBootTest(classes = App.class) @AutoConfigureMockMvc @ActiveProfiles("test")
class AuditRuleTest {
  @Autowired MockMvc mvc;
  @Test void viewerCannotReadAudit() throws Exception {
    mvc.perform(get("/api/voyages/1/audit").header("X-API-KEY", "k-viewer")).andExpect(status().isForbidden());
  }
  @Test void auditorCanReadAudit() throws Exception {
    mvc.perform(get("/api/voyages/1/audit").header("X-API-KEY", "k-audit")).andExpect(status().isOk());
  }
  @Test void wrongPasswordGoesToLoginError() throws Exception {
    mvc.perform(post("/login").param("username", "vicky").param("password", "bad").with(csrf()))
       .andExpect(status().isFound()).andExpect(redirectedUrl("/login?error"));
  }
  @Test void plannerCannotApproveOwnVoyage() throws Exception {
    mvc.perform(post("/api/voyages/1/approve").header("X-API-KEY", "k-plan-lo")).andExpect(status().isForbidden());
  }
}
```
Against the default (buggy) order, `mvn test -Dtest=AuditRuleTest`:
```
[ERROR] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 2.318 s <<< FAILURE! -- in demo.app.AuditRuleTest
[ERROR] demo.app.AuditRuleTest.viewerCannotReadAudit -- Time elapsed: 0.557 s <<< FAILURE!
java.lang.AssertionError: Status expected:<403> but was:<200>
```
The three other tests passed. This is the value of security tests: they write down the **negative** cases ("X must NOT get in") that manual testing forgets.

**What to test for every endpoint (checklist):** anonymous → 401 (or a login redirect), wrong role → 403, right role → 200, the ABAC edge (own record, other region, limit exactly equal), CSRF missing → 403 for browser POSTs, and that stateless APIs never create a session.

**Context caching tip:** each distinct `@SpringBootTest` configuration starts a new Spring context. In this run, `FixedOrderTest` (different properties) got its own context. Keep the number of combinations small, or the test suite gets slow.

---

## 7. Gotchas (quick list)
1. **Rule order:** first match wins. Specific before general (section 6.2).
2. **`hasRole("ADMIN")` checks `ROLE_ADMIN`.** `hasAuthority("ADMIN")` checks `ADMIN`. Mixing them gives silent 403s.
3. **A custom filter as a `@Component` runs twice** (section 2.3).
4. **401 vs 403:** an anonymous caller gets the entry point (401/redirect), a known caller gets 403.
5. **`issuer-uri` = startup dependency** (section 3.4).
6. **`redirect_uri` must match exactly**: `localhost` vs `127.0.0.1`, a port, or `http` vs `https` behind a proxy (set `server.forward-headers-strategy=framework`). **(from memory, not run on the box)**
7. **Session fixation off (`none()`)** = the id survives login (section 4).
8. **`SecurityContextHolder` is a ThreadLocal.** `@Async` and executors don't carry it unless you use `DelegatingSecurityContextExecutor` or `MODE_INHERITABLETHREADLOCAL`. Virtual threads are still threads, so the same rule applies. **(from memory, not run on the box)**
9. **Unknown id in ABAC → 403**, not 404 (section 5). Decide on purpose.
10. **`@PreAuthorize` on a private method or a self-call is ignored** (proxy rule, see R8).
11. **Disabling CSRF on a cookie-based chain** opens CSRF attacks. Only disable it for truly stateless token/API-key chains.
12. **Default fake authorities in tests** (`SCOPE_read`) may not match production mapping (section 6.1).

## 8. Interview questions and answers
1. **What's the difference between authentication and authorization?** Authentication proves who you are and produces an `Authentication`. Authorization decides if that identity may perform an action. Failing the first gives 401, failing the second gives 403.
2. **How does a request reach Spring Security?** The servlet container calls `DelegatingFilterProxy`, which calls the `FilterChainProxy` bean. That picks the first `SecurityFilterChain` whose matcher matches and runs its filters in order.
3. **How do you write a custom authentication filter?** Extend `OncePerRequestFilter`, read the credential, validate it, build an `Authentication`, set a new `SecurityContext`, then call `chain.doFilter`. Register it with `addFilterBefore` in a chain, not as a plain `@Component`.
4. **Why `OncePerRequestFilter`?** It guarantees a single run per request across forwards, includes and async dispatches, using a request attribute.
5. **Explain the OAuth2 authorization code flow.** Redirect to the provider with client_id, scope, state, nonce (and PKCE). The user logs in. The provider redirects back with a code. The client exchanges the code + secret for tokens at the token endpoint. It validates the ID token and creates the session.
6. **Why is `state` needed? And PKCE?** `state` binds the callback to the browser that started the login (stops login CSRF). PKCE makes a stolen code useless without the verifier.
7. **OAuth2 login vs resource server?** Login = browser + session + code flow. Resource server = validate bearer JWTs, stateless.
8. **What is session fixation, and how does Spring stop it?** Reusing a pre-login session id after login. Spring changes the session id on authentication (`changeSessionId` by default).
9. **RBAC vs ABAC?** Roles only vs attributes of user, resource, action and environment. Use RBAC for coarse URL rules, ABAC for business rules like limits, regions and the four-eyes rule.
10. **How do you implement ABAC in Spring?** `@PreAuthorize("@policy.check(authentication, #id)")`, or a custom `AuthorizationManager<MethodInvocation>`, or an external policy engine. Keep deny rules first.
11. **How do you test security?** `@SpringBootTest` + `@AutoConfigureMockMvc` with `@WithMockUser`, `user()`, `jwt()`, `oauth2Login()`, `csrf()`. Assert the negative cases.
12. **Why is my rule ignored?** An earlier rule matched first, or another chain handled the request, or the role prefix is wrong.

## 9. Scenario questions
1. **"QA says a viewer can open the audit page."** Check the order of `requestMatchers`: a broad `GET /api/voyages/**` above the audit rule. Move the specific rule up and add a test like `viewerCannotReadAudit`.
2. **"After moving to Keycloak, pods crash-loop when Keycloak restarts."** It's `issuer-uri` discovery at startup. List the endpoints explicitly or add startup retries, and add a readiness dependency.
3. **"Our partner's API calls get a 302 to /login."** The API isn't in a chain with an `HttpStatusEntryPoint`, or the request missed the api chain's `securityMatcher`. Add a separate stateless chain for `/api/**`.
4. **"A planner approved their own voyage."** Add the four-eyes rule to the ABAC policy before any allow rule, plus a test for "own record".
5. **"Users get logged in as someone else after clicking a link."** Check whether session fixation protection was turned off or the id is in URLs. Restore `changeSessionId`, set `HttpOnly`, `Secure` and `SameSite` on the cookie, and keep `DisableEncodeUrlFilter`.
6. **"Angular SPA with Spring Boot: where do the tokens live?"** Prefer a BFF: Spring `oauth2Login()` keeps tokens on the server, the browser only holds a session cookie, CSRF is on with the cookie-to-header pattern.

## 10. Revision summary
- One `FilterChainProxy`, many `SecurityFilterChain`s. The **first matching chain** runs, and inside it the **first matching rule** wins.
- A custom auth filter = read credential → build `Authentication` → new `SecurityContext` → `chain.doFilter`. Bad credential → 401 and stop. No credential → stay anonymous.
- 401 = unknown caller (entry point), 403 = known caller denied.
- OAuth2 login = redirect (state, nonce, maybe PKCE) → code → token swap → ID token check → `OAuth2AuthenticationToken` in the session. `issuer-uri` = startup dependency.
- Session fixation: the id must change at login. Spring's default `changeSessionId` does it (real: 10 → 12; with `none()`: 1 → 1).
- RBAC for coarse rules, ABAC (deny-overrides, four-eyes, region, limit) in `@PreAuthorize` with a policy bean.
- Test the negative cases with `spring-security-test`. A test caught the real rule-order bug (`expected:<403> but was:<200>`).

Practice: [day-R13-practice.md](day-R13-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).
