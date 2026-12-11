# Backend Day 16: Spring Security (the filter chain, authentication vs authorization, password hashing, JWT, OAuth 2.0 resource servers, method security, CSRF, CORS, security headers)

**Goal:**
- Explain what happens to a request before your controller runs: `DelegatingFilterProxy` → `FilterChainProxy` → the matching `SecurityFilterChain` → each security filter, and where 401 and 403 come from.
- Know authentication (who are you?) from authorization (what may you do?), and how `AuthenticationManager`, `UserDetailsService`, `PasswordEncoder` and `SecurityContextHolder` fit together.
- Store passwords correctly (salted, slow, upgradable hashes) and build and verify a JWT by hand, so the magic disappears.
- Configure a stateless API with a JWT resource server, URL rules and `@PreAuthorize`, and know when CSRF matters, how CORS really works, and which headers Spring adds for you.

**How this was verified, honestly:**
- **Spring Security is not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Security 7 reference ("Architecture", "Password Storage", "CSRF", "What's New in 7.0" and 7.2), read on 4 Dec 2026, plus RFC 7519 (JWT), RFC 7515 (JWS), RFC 6749/6750 (OAuth 2.0, bearer tokens) and the Fetch standard (CORS).
- What *was* run with JDK 21 (11 programs; the 7 Spring snippets are marked not run): a small `FilterChainProxy` with ordered security filters, a login flow through an `AuthenticationManager`, real password hashing with the JDK's PBKDF2 (`PBKDF2WithHmacSHA256`) behind a `{id}`-prefixed delegating encoder, a URL-rule authorizer with first-match semantics, an ownership check against IDOR, a JWT signed and verified with HMAC-SHA256 using only `javax.crypto` (its signature was cross-checked with Python's `hmac`), CSRF and CORS decision models, RFC 6238 TOTP codes checked against the RFC's published test vectors, SQL injection against real SQLite (concatenation vs bind parameters), and login defences against user enumeration and brute force. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** Spring Security is a row of guards (servlet filters) standing in front of your controllers: one works out who is calling (authentication), another decides whether that caller may do this (authorization), and others block well-known browser attacks.
>
> **Picture:** an office building: the receptionist checks your ID badge (authentication), the badge reader on each floor decides which doors open for you (authorization), and the security desk also refuses parcels from strangers that claim to come from you (CSRF).

Without security, anyone who can reach your server can call `DELETE /api/orders/42`. With Spring Security:
- Every request passes through a **chain of filters** before Spring MVC sees it. The filters can stop the request with `401 Unauthorized` (we don't know who you are) or `403 Forbidden` (we know, and the answer is no).
- **Authentication** turns credentials (a username and password, a session cookie, a `Bearer` token) into an `Authentication` object stored in the `SecurityContextHolder` for the rest of the request.
- **Authorization** compares that `Authentication` (its authorities such as `ROLE_ADMIN` or `SCOPE_orders.read`) with rules on URLs (`authorizeHttpRequests`) and on methods (`@PreAuthorize`).
- **Exploit protection** is on by default: CSRF tokens for browser sessions, security headers (`X-Content-Type-Options`, `X-Frame-Options`, HSTS on HTTPS), and an `HttpFirewall` that rejects malformed URLs.

Adding `spring-boot-starter-security` alone already locks everything: every endpoint requires login, a login form and HTTP Basic are enabled, and Boot logs a generated password for a user named `user`. Real applications then declare their own `SecurityFilterChain` bean.

## 2. Key definitions
> **In one line:** the nouns of Spring Security: principals, credentials, authorities, the security context, the filter chain, encoders, tokens and the browser protections.
>
> **Picture:** the badge office's glossary: who you are, what proves it, which doors your badge opens, and who checks it where.

| Term | Meaning |
|---|---|
| Authentication | Proving who the caller is. Also the name of the object (`Authentication`) holding the principal, credentials and authorities after login. |
| Authorization | Deciding whether an authenticated (or anonymous) caller may perform an action. |
| Principal | The identity: usually a `UserDetails` (username) or, for JWTs, a `Jwt` whose `sub` is the user. |
| Credentials | What proves the identity: a password, a token. Erased after authentication. |
| `GrantedAuthority` | A permission string: `ROLE_ADMIN`, `SCOPE_orders.read`, `orders:write`. `hasRole("ADMIN")` checks for `ROLE_ADMIN`; `hasAuthority("ROLE_ADMIN")` checks the exact string. |
| `SecurityContextHolder` | Holds the current `SecurityContext` (and its `Authentication`) for this thread. Cleared by `FilterChainProxy` after every request. |
| `SecurityFilterChain` | An ordered list of security filters plus a `RequestMatcher` saying which requests it handles. Only the **first** matching chain runs. |
| `FilterChainProxy` | The single servlet filter (a bean, behind `DelegatingFilterProxy`) that picks the chain, runs it, clears the context and applies the `HttpFirewall`. |
| `AuthenticationManager` / `ProviderManager` | Takes an unauthenticated `Authentication` (for example username + password) and returns an authenticated one or throws `AuthenticationException`. `ProviderManager` asks each `AuthenticationProvider` in turn. |
| `UserDetailsService` | Loads a user by username (from a database, LDAP...) for password login. |
| `PasswordEncoder` | Hashes and checks passwords. `DelegatingPasswordEncoder` stores `{bcrypt}$2a$10$...` so the algorithm can change later. Default: bcrypt, strength 10. |
| 401 vs 403 | 401: not authenticated (missing or bad credentials; `AuthenticationEntryPoint`, with `WWW-Authenticate`). 403: authenticated but not allowed (`AccessDeniedHandler`). |
| Session vs token | A session keeps state on the server and sends an opaque cookie (`JSESSIONID`); a token (JWT) carries signed claims, so the server only needs the key to check it. |
| JWT | JSON Web Token: `base64url(header).base64url(payload).base64url(signature)`. Signed, not encrypted: anyone can read the claims. |
| OAuth 2.0 / OIDC | OAuth 2.0 delegates access: an authorization server issues access tokens that resource servers accept. OpenID Connect adds login (an ID token about the user). |
| CSRF | Cross-Site Request Forgery: another site makes the user's browser send a request with the user's cookies attached. Defeated by a token the other site can't read, and by `SameSite` cookies. |
| CORS | Cross-Origin Resource Sharing: browser rules for when JavaScript from one origin may read responses from another. The server opts in with `Access-Control-Allow-*` headers. CORS is not an authentication mechanism. |
| IDOR | Insecure Direct Object Reference: the user is authenticated but reads `/orders/43`, which belongs to someone else, because nobody checked ownership. |

## 3. Security in a real Spring Boot 4 application (not run: Spring isn't installed)
> **In one line:** declare one `SecurityFilterChain` bean per kind of client: a stateless chain for the JSON API that accepts JWTs, and (if you have one) a session-based chain with form login and CSRF for the browser UI.
>
> **Picture:** two entrances to the same building: a staff door that scans badges (tokens) and a visitor desk that signs people in and hands out a visitor pass (session).

```java
// not run
package com.example.shop.security;                                              // the security configuration

import org.springframework.context.annotation.*;                                // @Configuration, @Bean, @Order
import org.springframework.core.annotation.Order;                               // chain order
import org.springframework.http.HttpMethod;                                     // method-specific rules
import org.springframework.security.config.Customizer;                          // withDefaults()
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity; // @PreAuthorize
import org.springframework.security.config.annotation.web.builders.HttpSecurity; // the DSL
import org.springframework.security.config.http.SessionCreationPolicy;          // stateless
import org.springframework.security.crypto.factory.PasswordEncoderFactories;    // the delegating encoder
import org.springframework.security.crypto.password.PasswordEncoder;            // hashing
import org.springframework.security.web.SecurityFilterChain;                    // the chain

@Configuration                                                                  // a configuration class
@EnableMethodSecurity                                                           // turns on @PreAuthorize / @PostAuthorize
class SecurityConfig {                                                          // all security rules in one place

    @Bean @Order(1)                                                             // checked first
    SecurityFilterChain api(HttpSecurity http) throws Exception {               // the JSON API: stateless, JWT
        http.securityMatcher("/api/**")                                         // this chain only handles /api/**
            .authorizeHttpRequests(auth -> auth                                 // URL rules: first match wins
                .requestMatchers(HttpMethod.GET, "/api/products/**").permitAll() // public catalogue
                .requestMatchers("/api/admin/**").hasRole("ADMIN")              // needs ROLE_ADMIN
                .requestMatchers(HttpMethod.POST, "/api/orders").hasAuthority("SCOPE_orders.write") // a token scope
                .anyRequest().authenticated())                                  // everything else: any logged-in caller
            .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))         // validate Bearer JWTs
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)) // no HttpSession
            .csrf(csrf -> csrf.disable())                                       // no cookies -> no CSRF risk (section 10)
            .cors(Customizer.withDefaults());                                   // use the CorsConfigurationSource bean
        return http.build();                                                    // the chain
    }                                                                           // end api

    @Bean @Order(2)                                                             // everything else
    SecurityFilterChain web(HttpSecurity http) throws Exception {               // the server-rendered admin UI
        http.authorizeHttpRequests(auth -> auth                                 // URL rules
                .requestMatchers("/login", "/css/**").permitAll()               // the login page itself
                .anyRequest().authenticated())                                  // the rest needs a session
            .formLogin(Customizer.withDefaults())                               // username/password form
            .logout(Customizer.withDefaults());                                 // POST /logout
        return http.build();                                                    // CSRF stays on (default)
    }                                                                           // end web

    @Bean                                                                       // used by DaoAuthenticationProvider
    PasswordEncoder passwordEncoder() {                                         // {bcrypt}... by default
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();      // upgradable hashes (section 6)
    }                                                                           // end passwordEncoder
}                                                                               // end class
```

```properties
# not run: application.properties
# where JWTs come from: Spring fetches the issuer's metadata and public keys (JWKS)
spring.security.oauth2.resourceserver.jwt.issuer-uri=https://auth.example.com/realms/shop
# print the security filters at startup and each request's path through them (development only)
logging.level.org.springframework.security=DEBUG
```

```java
// not run
@Service                                                                        // business logic
class OrderService {                                                            // method security on the service layer
    @PreAuthorize("hasRole('ADMIN') or #customerId == authentication.name")     // admins, or the owner
    List<OrderResponse> ordersOf(String customerId) { return List.of(); }       // checked before the method runs

    @PostAuthorize("returnObject.customerId() == authentication.name")          // checked after: the result's owner
    OrderResponse find(String orderId) { return null; }                         // stops IDOR (section 7)
}                                                                               // end class
```

Things that changed in **Spring Security 7** (with Spring Boot 4) and trip up older tutorials:
- `and()` is gone from the `HttpSecurity` DSL: use the lambda style shown above.
- `authorizeRequests` is gone: use `authorizeHttpRequests` (built on `AuthorizationManager`).
- `AntPathRequestMatcher` and `MvcRequestMatcher` are gone in favour of `PathPatternRequestMatcher` (plain strings in `requestMatchers(...)` keep working).
- `http.csrf(csrf -> csrf.spa())` configures CSRF for single-page applications in one line.
- Multi-factor authentication support was added, Spring Authorization Server became part of Spring Security, and the OAuth 2.0 password grant was removed.

## 4. How it works inside: the security filter chain
> **In one line:** the servlet container calls `DelegatingFilterProxy`, which hands the request to the `FilterChainProxy` bean; it picks the first `SecurityFilterChain` whose matcher fits and runs its filters in a fixed order, authentication filters before `ExceptionTranslationFilter` and `AuthorizationFilter` last.
>
> **Picture:** airport security lanes: the first lane whose sign matches your ticket takes you, and inside it the ID check always comes before the gate agent who decides whether you board.

The order that matters (from Spring Security's `FilterOrderRegistration`, abbreviated): `SecurityContextHolderFilter` (load the context) → `HeaderWriterFilter` → `CorsFilter` → `CsrfFilter` → `LogoutFilter` → authentication filters (`UsernamePasswordAuthenticationFilter`, `BearerTokenAuthenticationFilter`, `BasicAuthenticationFilter`) → `RequestCacheAwareFilter` → `AnonymousAuthenticationFilter` → `ExceptionTranslationFilter` → `AuthorizationFilter`.

Two filters cooperate to produce 401 and 403:
- `AuthorizationFilter` (last) checks the URL rules and throws `AccessDeniedException` if the rule says no.
- `ExceptionTranslationFilter` (just before it) catches that: if the caller is **anonymous**, it starts authentication through the `AuthenticationEntryPoint` (`401` with `WWW-Authenticate` for APIs, a redirect to `/login` for form login); if the caller **is** authenticated, it calls the `AccessDeniedHandler` (`403`).

The program is a working miniature of this design: two chains, each a list of filter objects that call `chain.doFilter` to continue, with a trace of every filter a request passes through:

```java
import java.util.*;                                                             // collections

public class FilterChainDemo {                                                  // FilterChainProxy, chains and filters in miniature
    record Req(String method, String path, Map<String, String> headers) {}      // an HTTP request
    static class Resp { int status = 200; String note = "controller ran"; }    // the response being built
    record Auth(String name, Set<String> authorities) {}                        // an authenticated caller
    static class AuthenticationException extends RuntimeException { AuthenticationException(String m) { super(m); } } // 401 family
    static class AccessDeniedException extends RuntimeException { AccessDeniedException(String m) { super(m); } }   // 403 family

    static Auth context;                                                        // SecurityContextHolder (one thread here)
    static List<String> trace;                                                  // filters visited

    interface Filter { void doFilter(Req r, Resp s, Chain c); }                 // a servlet filter, simplified
    record Chain(List<Filter> filters, int pos, List<String> names) {           // the rest of the chain
        void doFilter(Req r, Resp s) {                                          // continue
            if (pos == filters.size()) return;                                  // end: the controller (already the default response)
            trace.add(names.get(pos));                                          // record the visit
            filters.get(pos).doFilter(r, s, new Chain(filters, pos + 1, names)); // call the next filter
        }                                                                       // end doFilter
    }                                                                           // end Chain

    static final Map<String, Auth> TOKENS = Map.of("tok-asha", new Auth("asha", Set.of("ROLE_USER")), "tok-root", new Auth("root", Set.of("ROLE_USER", "ROLE_ADMIN"))); // valid bearer tokens
    static final Map<String, Auth> SESSIONS = Map.of("s1", new Auth("asha", Set.of("ROLE_USER"))); // valid session cookies

    static Filter bearer = (r, s, c) -> {                                       // BearerTokenAuthenticationFilter
        String h = r.headers().get("Authorization");                            // Authorization: Bearer ...
        if (h != null) {                                                        // a token was sent
            Auth a = TOKENS.get(h.substring(7));                                // validate it (signature, expiry in real life)
            if (a == null) { s.status = 401; s.note = "WWW-Authenticate: Bearer error=\"invalid_token\""; return; } // stop here
            context = a;                                                        // authenticated
        }                                                                       // no token: stay anonymous
        c.doFilter(r, s);                                                       // continue
    };                                                                          // end bearer
    static Filter session = (r, s, c) -> { String id = r.headers().get("Cookie"); if (id != null) context = SESSIONS.get(id); c.doFilter(r, s); }; // session lookup
    static Filter csrf = (r, s, c) -> {                                         // CsrfFilter
        boolean unsafe = !r.method().equals("GET");                             // GET, HEAD, OPTIONS, TRACE are exempt
        if (unsafe && !"t-123".equals(r.headers().get("X-CSRF-TOKEN"))) { s.status = 403; s.note = "invalid CSRF token"; return; } // AccessDeniedHandler
        c.doFilter(r, s);                                                       // continue
    };                                                                          // end csrf
    static Filter exceptionTranslation(boolean api) {                           // ExceptionTranslationFilter
        return (r, s, c) -> {                                                   // wraps the rest of the chain
            try { c.doFilter(r, s); }                                           // run later filters
            catch (AccessDeniedException e) {                                   // authorization said no
                if (context == null) { s.status = api ? 401 : 302; s.note = api ? "WWW-Authenticate: Bearer" : "Location: /login"; } // anonymous: start authentication
                else { s.status = 403; s.note = "access denied for " + context.name(); } // authenticated: forbidden
            }                                                                   // end catch
        };                                                                      // end filter
    }                                                                           // end exceptionTranslation
    static Filter authorization(boolean api) {                                  // AuthorizationFilter: first matching rule wins
        return (r, s, c) -> {                                                   // the URL rules
            boolean ok;                                                         // the decision
            if (api && r.method().equals("GET") && r.path().startsWith("/api/products/")) ok = true; // permitAll
            else if (api && r.path().startsWith("/api/admin/")) ok = context != null && context.authorities().contains("ROLE_ADMIN"); // hasRole("ADMIN")
            else ok = context != null;                                          // anyRequest().authenticated()
            if (!ok) throw new AccessDeniedException("Access Denied");          // ExceptionTranslationFilter decides 401 vs 403
            c.doFilter(r, s);                                                   // on to the controller
        };                                                                      // end filter
    }                                                                           // end authorization

    static Resp filterChainProxy(Req r) {                                       // the one servlet-level filter
        trace = new ArrayList<>(); Resp s = new Resp();                         // fresh state
        boolean api = r.path().startsWith("/api/");                             // securityMatcher("/api/**") or the catch-all chain
        List<Filter> fs = api ? List.of((Filter) (q, p, c) -> c.doFilter(q, p), bearer, exceptionTranslation(true), authorization(true)) // the api chain
                              : List.of((Filter) (q, p, c) -> c.doFilter(q, p), csrf, session, exceptionTranslation(false), authorization(false)); // the web chain
        List<String> names = api ? List.of("SecurityContextHolder", "BearerToken", "ExceptionTranslation", "Authorization") // short filter names
                                 : List.of("SecurityContextHolder", "Csrf", "Session", "ExceptionTranslation", "Authorization"); // web names
        try { new Chain(fs, 0, names).doFilter(r, s); }                         // run the chosen chain
        finally { context = null; }                                             // FilterChainProxy always clears the context
        System.out.printf("%-4s %-18s %-14s [%s] %s -> %d %s%n", r.method(), r.path(), new TreeMap<>(r.headers()).values(), api ? "api" : "web", // the request (sorted: Map.of order is random)
                String.join(">", trace), s.status, s.note);                     // the path through the filters and the result
        return s;                                                               // the response
    }                                                                           // end filterChainProxy

    public static void main(String[] args) {                                    // entry point
        filterChainProxy(new Req("GET", "/api/products/7", Map.of()));          // public
        filterChainProxy(new Req("GET", "/api/orders", Map.of()));              // anonymous on a protected URL
        filterChainProxy(new Req("GET", "/api/orders", Map.of("Authorization", "Bearer forged"))); // a bad token
        filterChainProxy(new Req("GET", "/api/admin/stats", Map.of("Authorization", "Bearer tok-asha"))); // authenticated, wrong role
        filterChainProxy(new Req("GET", "/api/admin/stats", Map.of("Authorization", "Bearer tok-root"))); // an admin
        filterChainProxy(new Req("GET", "/home", Map.of()));                    // browser, no session
        filterChainProxy(new Req("POST", "/profile", Map.of("Cookie", "s1")));  // session but no CSRF token
        filterChainProxy(new Req("POST", "/profile", Map.of("Cookie", "s1", "X-CSRF-TOKEN", "t-123"))); // session with the token
        System.out.println("context after all requests: " + context);          // nothing leaks between requests
    }                                                                           // end main
}                                                                               // end class
```

```text
GET  /api/products/7    []             [api] SecurityContextHolder>BearerToken>ExceptionTranslation>Authorization -> 200 controller ran
GET  /api/orders        []             [api] SecurityContextHolder>BearerToken>ExceptionTranslation>Authorization -> 401 WWW-Authenticate: Bearer
GET  /api/orders        [Bearer forged] [api] SecurityContextHolder>BearerToken -> 401 WWW-Authenticate: Bearer error="invalid_token"
GET  /api/admin/stats   [Bearer tok-asha] [api] SecurityContextHolder>BearerToken>ExceptionTranslation>Authorization -> 403 access denied for asha
GET  /api/admin/stats   [Bearer tok-root] [api] SecurityContextHolder>BearerToken>ExceptionTranslation>Authorization -> 200 controller ran
GET  /home              []             [web] SecurityContextHolder>Csrf>Session>ExceptionTranslation>Authorization -> 302 Location: /login
POST /profile           [s1]           [web] SecurityContextHolder>Csrf -> 403 invalid CSRF token
POST /profile           [s1, t-123]    [web] SecurityContextHolder>Csrf>Session>ExceptionTranslation>Authorization -> 200 controller ran
context after all requests: null
```

**Dry run** of `GET /api/admin/stats` with `tok-asha`:

| Step | Filter | What it does | `context` |
|---|---|---|---|
| 1 | `FilterChainProxy` | path starts with `/api/` → the api chain | null |
| 2 | `SecurityContextHolder` | (loads an empty context; stateless) | null |
| 3 | `BearerToken` | `tok-asha` is valid → sets the authentication | asha [ROLE_USER] |
| 4 | `ExceptionTranslation` | calls the rest inside `try` | asha |
| 5 | `Authorization` | `/api/admin/` rule needs `ROLE_ADMIN` → throws `AccessDeniedException` | asha |
| 6 | `ExceptionTranslation` | catches it; caller is authenticated → 403 | asha |
| 7 | `FilterChainProxy` | `finally`: clears the context | null |

What the output shows: the **same** `AccessDeniedException` becomes 401 for an anonymous caller and 403 for an authenticated one; a bad token is rejected by the authentication filter itself (it never reaches authorization); the browser chain redirects to `/login` instead of sending 401; CSRF stops the session-based POST before authentication even looks at the cookie; and the context is cleared after every request, so one user's identity can never leak into the next request on the same thread.

## 5. Authentication: from a password to an `Authentication`
> **In one line:** an authentication filter builds an unauthenticated token, `ProviderManager` asks each `AuthenticationProvider`, `DaoAuthenticationProvider` loads the user and checks the account and the password, and the result is stored in the `SecurityContext`.
>
> **Picture:** a passport desk: the clerk looks up your record, checks it isn't flagged or expired, then compares your face with the photo, and either stamps the passport or says "not admitted" without saying why.

```java
// not run
@Bean                                                                           // where users come from
UserDetailsService users(UserRepository repo) {                                 // a lambda implementation
    return username -> repo.findByEmail(username)                               // load from the database
            .map(u -> User.withUsername(u.getEmail())                           // build Spring's UserDetails
                    .password(u.getPasswordHash())                              // e.g. {bcrypt}$2a$10$...
                    .roles(u.getRole())                                         // "ADMIN" becomes ROLE_ADMIN
                    .accountLocked(u.isLocked()).disabled(!u.isActive())        // account status flags
                    .build())                                                   // the UserDetails
            .orElseThrow(() -> new UsernameNotFoundException(username));        // turned into "Bad credentials"
}                                                                               // end users
```

`DaoAuthenticationProvider` (via `AbstractUserDetailsAuthenticationProvider`) checks in this order: load the user → **pre-authentication checks** (locked, disabled, account expired) → **password check** with the `PasswordEncoder` → **post-authentication checks** (credentials expired). A missing user and a wrong password both become `BadCredentialsException("Bad credentials")` (`hideUserNotFoundExceptions` is true by default), and for a missing user it still runs a password check against a dummy hash, so response time doesn't reveal which usernames exist. The program follows the same order:

```java
import java.util.*;                                                             // collections

public class LoginFlow {                                                        // ProviderManager + DaoAuthenticationProvider, simplified
    record UserDetails(String username, String password, boolean locked, boolean enabled, boolean credentialsExpired) {} // a loaded user
    static final Map<String, UserDetails> DB = Map.of(                          // the user store
            "asha", new UserDetails("asha", "s3cret", false, true, false),      // a normal user
            "ravi", new UserDetails("ravi", "pass1", true, true, false),        // locked after too many failures
            "mina", new UserDetails("mina", "pw", false, false, false),         // disabled
            "old", new UserDetails("old", "x", false, true, true));             // password must be changed
    static int hashChecks = 0;                                                  // how many password comparisons ran

    static boolean passwordMatches(String raw, String stored) { hashChecks++; return raw.equals(stored); } // stands in for PasswordEncoder.matches

    static String authenticate(String username, String password) {              // returns the outcome
        UserDetails u = DB.get(username);                                       // UserDetailsService.loadUserByUsername
        if (u == null) { passwordMatches(password, "dummy-hash"); return "BadCredentialsException: Bad credentials"; } // same message, same work
        if (u.locked()) return "LockedException: User account is locked";       // pre-authentication checks
        if (!u.enabled()) return "DisabledException: User is disabled";         // pre-authentication checks
        if (!passwordMatches(password, u.password())) return "BadCredentialsException: Bad credentials"; // the password check
        if (u.credentialsExpired()) return "CredentialsExpiredException: User credentials have expired"; // post-authentication check
        return "authenticated " + u.username() + " (credentials erased)";       // success: stored in the SecurityContext
    }                                                                           // end authenticate

    public static void main(String[] args) {                                    // entry point
        String[][] tries = {{"asha", "s3cret"}, {"asha", "wrong"}, {"nobody", "s3cret"}, {"ravi", "wrong"}, {"mina", "pw"}, {"old", "x"}}; // attempts
        for (String[] t : tries) System.out.printf("%-7s %-7s -> %s%n", t[0], t[1], authenticate(t[0], t[1])); // one line each
        System.out.println("password checks run: " + hashChecks + " (the unknown user cost the same as a real one)"); // timing defence
    }                                                                           // end main
}                                                                               // end class
```

```text
asha    s3cret  -> authenticated asha (credentials erased)
asha    wrong   -> BadCredentialsException: Bad credentials
nobody  s3cret  -> BadCredentialsException: Bad credentials
ravi    wrong   -> LockedException: User account is locked
mina    pw      -> DisabledException: User is disabled
old     x       -> CredentialsExpiredException: User credentials have expired
password checks run: 4 (the unknown user cost the same as a real one)
```

Notice `ravi`: the account is locked, so the answer is "locked" even with a wrong password; that tells an attacker the username exists. Spring does this by default because a locked user needs to know why. If that disclosure matters to you, map `LockedException` and `DisabledException` to the same generic message in your failure handler.

## 6. Storing passwords: salted, slow and upgradable
> **In one line:** never store passwords or fast hashes of them; store a slow, salted hash (bcrypt, scrypt, Argon2 or PBKDF2) tuned to take about a second, prefixed with the algorithm's id so you can upgrade later.
>
> **Picture:** a safe whose combination dial is deliberately stiff: one turn is no bother for the owner, but trying a million combinations takes a burglar years.

Why each property matters:
- **Hash, don't encrypt.** You never need the password back, only to check it.
- **Salt** (random per user, stored next to the hash): the same password gives different hashes, so precomputed rainbow tables are useless and one cracked hash doesn't reveal everyone who used "Password1".
- **Slow** (an adaptive work factor): checking one guess must cost the attacker real time. Spring Security's docs recommend tuning the work factor so one check takes roughly **one second** on your hardware; `BCryptPasswordEncoder` defaults to strength 10.
- **Upgradable**: `DelegatingPasswordEncoder` stores `{id}hash` (`{bcrypt}$2a$10$...`, `{noop}`, `{pbkdf2}`, `{argon2}`...). New hashes use the default id; old ones still verify, and you can re-hash on the next successful login.

The program implements a delegating encoder with **real PBKDF2-HMAC-SHA256 from the JDK**, plus a legacy unsalted SHA-256 to show why upgrades are needed. Hashes are random (salted), so the program prints facts about them rather than the hashes themselves:

```java
import java.security.*;                                                         // SecureRandom, MessageDigest
import java.util.*;                                                             // Base64, HexFormat, Map
import javax.crypto.SecretKeyFactory;                                           // PBKDF2
import javax.crypto.spec.PBEKeySpec;                                            // its parameters

public class PasswordHashing {                                                  // a DelegatingPasswordEncoder in miniature
    static final int ITERATIONS = 100_000;                                      // the work factor (tune to ~1 s in production)
    static final SecureRandom RANDOM = new SecureRandom();                      // salts must be unpredictable

    static byte[] pbkdf2(String raw, byte[] salt, int iterations) throws Exception { // the slow hash
        PBEKeySpec spec = new PBEKeySpec(raw.toCharArray(), salt, iterations, 256); // password, salt, rounds, 256 bits
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); // derive
    }                                                                           // end pbkdf2

    static String sha256(String raw) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes())); } // fast, unsalted: legacy

    static String encode(String raw) throws Exception {                         // always the current default
        byte[] salt = new byte[16]; RANDOM.nextBytes(salt);                     // a fresh salt per password
        Base64.Encoder b64 = Base64.getEncoder().withoutPadding();              // compact text
        return "{pbkdf2}" + ITERATIONS + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(pbkdf2(raw, salt, ITERATIONS)); // {id}rounds$salt$hash
    }                                                                           // end encode

    static boolean matches(String raw, String stored) throws Exception {        // delegate by id
        String id = stored.substring(1, stored.indexOf('}')), rest = stored.substring(stored.indexOf('}') + 1); // "{id}rest"
        switch (id) {                                                           // which encoder
            case "pbkdf2" -> {                                                  // the current one
                String[] p = rest.split("\\$");                                 // rounds, salt, hash
                byte[] expected = Base64.getDecoder().decode(p[2]);             // stored hash
                byte[] actual = pbkdf2(raw, Base64.getDecoder().decode(p[1]), Integer.parseInt(p[0])); // recompute with the stored salt and rounds
                return MessageDigest.isEqual(expected, actual);                 // constant-time comparison
            }                                                                   // end pbkdf2
            case "sha256" -> { return MessageDigest.isEqual(rest.getBytes(), sha256(raw).getBytes()); } // legacy
            case "noop" -> { return MessageDigest.isEqual(rest.getBytes(), raw.getBytes()); } // plain text (tests only!)
            default -> throw new IllegalArgumentException("There is no PasswordEncoder mapped for the id \"" + id + "\""); // unknown id
        }                                                                       // end switch
    }                                                                           // end matches

    static boolean upgradeEncoding(String stored) { return !stored.startsWith("{pbkdf2}" + ITERATIONS + "$"); } // old id or old work factor

    public static void main(String[] args) throws Exception {                   // entry point
        String a = encode("Password1"), b = encode("Password1");                // two users, same password
        System.out.println("format:                 " + a.replaceAll("\\$.*", "\\$<salt>\\$<hash>")); // what is stored
        System.out.println("same password, same hash? " + a.equals(b));         // salts differ
        System.out.println("matches(correct):       " + matches("Password1", a)); // login works
        System.out.println("matches(wrong):         " + matches("password1", a)); // wrong password
        System.out.println("legacy sha256 for two users identical? " + sha256("Password1").equals(sha256("Password1"))); // no salt: rainbow tables work

        Map<String, String> db = new LinkedHashMap<>(Map.of("ravi", "{sha256}" + sha256("letmein"))); // a user from the old system
        db.put("test", "{noop}secret");                                         // a test user
        for (String user : List.of("ravi", "test")) {                           // each logs in successfully once
            String raw = user.equals("ravi") ? "letmein" : "secret";            // their password
            boolean ok = matches(raw, db.get(user));                            // verify with the old format
            if (ok && upgradeEncoding(db.get(user))) db.put(user, encode(raw)); // re-hash on successful login
            System.out.println(user + ": login " + ok + ", now stored as " + db.get(user).substring(0, db.get(user).indexOf('}') + 1) + "... still matches? " + matches(raw, db.get(user))); // upgraded
        }                                                                       // end users
        try { matches("x", "{md5}abc"); } catch (IllegalArgumentException e) { System.out.println(e.getMessage()); } // an unknown id
    }                                                                           // end main
}                                                                               // end class
```

```text
format:                 {pbkdf2}100000$<salt>$<hash>
same password, same hash? false
matches(correct):       true
matches(wrong):         false
legacy sha256 for two users identical? true
ravi: login true, now stored as {pbkdf2}... still matches? true
test: login true, now stored as {pbkdf2}... still matches? true
There is no PasswordEncoder mapped for the id "md5"
```

In Spring, the upgrade on login happens automatically when your `UserDetailsService` bean also implements `UserDetailsPasswordService`: `DaoAuthenticationProvider` calls `updatePassword` with the new hash after a successful login whose stored hash `upgradeEncoding` reports as outdated.

Rules of thumb: never log passwords or put them in URLs; compare secrets in constant time (`MessageDigest.isEqual`, which every Spring encoder uses); rate-limit and lock out login attempts; check new passwords against breached-password lists (NIST SP 800-63B) rather than forcing complexity rules.

## 7. Authorization: URL rules, method security and ownership
> **In one line:** URL rules are checked top to bottom and the first match decides, so specific paths go before general ones; `hasRole("X")` means the authority `ROLE_X`; and "logged in" is never the same as "allowed to see *this* record".
>
> **Picture:** a list of door rules taped to the guard's desk, read from the top: if "staff may enter any door" is above "only managers may enter the vault", the vault is open to all staff.

The program evaluates `requestMatchers` rules exactly as `authorizeHttpRequests` does (first matching rule wins), with two classic traps:

```java
import java.util.*;                                                             // collections

public class UrlRules {                                                         // first-match URL authorization
    record Rule(String pattern, String check) {}                                // requestMatchers(pattern).check
    record Caller(String name, Set<String> authorities) {}                      // null = anonymous

    static boolean matches(String pattern, String path) {                       // "/api/**" style patterns
        if (pattern.equals("**")) return true;                                  // anyRequest()
        if (pattern.endsWith("/**")) { String base = pattern.substring(0, pattern.length() - 3); return path.equals(base) || path.startsWith(base + "/"); } // prefix
        return pattern.equals(path);                                            // exact
    }                                                                           // end matches

    static String decide(List<Rule> rules, String path, Caller c) {             // AuthorizationManager for requests
        for (Rule r : rules) {                                                  // top to bottom
            if (!matches(r.pattern(), path)) continue;                          // not this rule
            boolean ok = switch (r.check().split(":")[0]) {                     // the rule's check
                case "permitAll" -> true;                                       // anyone
                case "authenticated" -> c != null;                              // any logged-in caller
                case "hasRole" -> c != null && c.authorities().contains("ROLE_" + r.check().split(":")[1]); // adds ROLE_
                case "hasAuthority" -> c != null && c.authorities().contains(r.check().split(":")[1]); // exact string
                default -> false;                                               // denyAll
            };                                                                  // end switch
            return (ok ? "allow" : c == null ? "401" : "403") + " by " + r.pattern() + " " + r.check(); // the first match decides
        }                                                                       // end rules
        return "no rule matched";                                               // Spring requires anyRequest() last to avoid this
    }                                                                           // end decide

    public static void main(String[] args) {                                    // entry point
        List<Rule> good = List.of(new Rule("/api/admin/**", "hasRole:ADMIN"), new Rule("/api/**", "authenticated"), // specific first
                new Rule("/public/**", "permitAll"), new Rule("**", "denyAll"));// then general, deny the rest
        List<Rule> bad = List.of(new Rule("/api/**", "authenticated"), new Rule("/api/admin/**", "hasRole:ADMIN"), new Rule("**", "denyAll")); // general first: the trap
        Caller asha = new Caller("asha", Set.of("ROLE_USER"));                  // a normal user
        Caller ops = new Caller("ops", Set.of("ADMIN"));                        // an authority loaded without the ROLE_ prefix
        Caller root = new Caller("root", Set.of("ROLE_USER", "ROLE_ADMIN"));    // a real admin
        System.out.println("good order, asha  GET /api/admin/users -> " + decide(good, "/api/admin/users", asha)); // denied
        System.out.println("bad order,  asha  GET /api/admin/users -> " + decide(bad, "/api/admin/users", asha));  // allowed by the wrong rule!
        System.out.println("good order, ops   GET /api/admin/users -> " + decide(good, "/api/admin/users", ops));  // "ADMIN" isn't "ROLE_ADMIN"
        System.out.println("good order, root  GET /api/admin/users -> " + decide(good, "/api/admin/users", root)); // allowed
        System.out.println("good order, anon  GET /api/orders      -> " + decide(good, "/api/orders", null));       // 401
        System.out.println("good order, anon  GET /public/logo.png -> " + decide(good, "/public/logo.png", null));  // public
        System.out.println("good order, asha  GET /internal/debug  -> " + decide(good, "/internal/debug", asha));   // denied by default
    }                                                                           // end main
}                                                                               // end class
```

```text
good order, asha  GET /api/admin/users -> 403 by /api/admin/** hasRole:ADMIN
bad order,  asha  GET /api/admin/users -> allow by /api/** authenticated
good order, ops   GET /api/admin/users -> 403 by /api/admin/** hasRole:ADMIN
good order, root  GET /api/admin/users -> allow by /api/admin/** hasRole:ADMIN
good order, anon  GET /api/orders      -> 401 by /api/** authenticated
good order, anon  GET /public/logo.png -> allow by /public/** permitAll
good order, asha  GET /internal/debug  -> 403 by ** denyAll
```

**Method security** (`@EnableMethodSecurity`) puts rules on service methods, where the business context is: `@PreAuthorize("hasRole('ADMIN')")`, `@PreAuthorize("#customerId == authentication.name")`, `@PostAuthorize("returnObject.ownerId() == authentication.name")`. It works through a proxy, so the Day 12 rules apply: calls from inside the same class (`this.find()`) skip the check, and private methods aren't intercepted.

**IDOR (broken object-level authorization)**, number one on the OWASP API Security Top 10, is what happens when only the URL is protected. Asha is authenticated, so `/api/orders/**` lets her in, and then nothing stops her from reading order 1002, which is Ravi's:

```java
import java.util.*;                                                             // collections

public class OwnershipCheck {                                                   // authenticated is not authorized
    record Order(long id, String owner, String total) {}                        // a stored order
    static final Map<Long, Order> ORDERS = Map.of(1001L, new Order(1001, "asha", "499.00"), 1002L, new Order(1002, "ravi", "12999.00")); // the table

    static String findUnchecked(long id, String caller) {                       // GET /api/orders/{id}, URL rule only
        Order o = ORDERS.get(id);                                               // look it up
        return o == null ? "404" : "200 " + o;                                  // anyone logged in sees anything
    }                                                                           // end findUnchecked

    static String findChecked(long id, String caller, boolean isAdmin) {        // with an ownership rule
        Order o = ORDERS.get(id);                                               // look it up
        if (o == null || !(isAdmin || o.owner().equals(caller))) return "404";  // not yours: same answer as "doesn't exist"
        return "200 " + o;                                                      // yours (or you're support)
    }                                                                           // end findChecked

    public static void main(String[] args) {                                    // entry point
        System.out.println("unchecked, asha reads 1001: " + findUnchecked(1001, "asha")); // her own
        System.out.println("unchecked, asha reads 1002: " + findUnchecked(1002, "asha") + "  <- IDOR"); // someone else's
        System.out.println("checked,   asha reads 1002: " + findChecked(1002, "asha", false)); // hidden
        System.out.println("checked,   asha reads 9999: " + findChecked(9999, "asha", false)); // indistinguishable
        System.out.println("checked,   admin reads 1002: " + findChecked(1002, "support", true)); // allowed by role
    }                                                                           // end main
}                                                                               // end class
```

```text
unchecked, asha reads 1001: 200 Order[id=1001, owner=asha, total=499.00]
unchecked, asha reads 1002: 200 Order[id=1002, owner=ravi, total=12999.00]  <- IDOR
checked,   asha reads 1002: 404
checked,   asha reads 9999: 404
checked,   admin reads 1002: 200 Order[id=1002, owner=ravi, total=12999.00]
```

Answering `404` for someone else's record (rather than `403`) avoids confirming that the id exists. Better still, put the owner into the query (`findByIdAndOwner(id, caller)`), so a missing ownership check can't even be expressed. Non-guessable ids (UUIDs) make probing harder but are never the protection.

## 8. Sessions vs tokens, and a JWT built by hand
> **In one line:** a session keeps the user's state on the server behind an opaque cookie, while a JWT carries signed claims the server can verify with only a key; JWTs scale without shared session storage but can't be revoked before they expire unless you add a denylist.
>
> **Picture:** a cloakroom ticket (session: the coat stays with the attendant, the ticket means nothing on its own) versus a signed, dated permission slip (JWT: everything is written on it, and the signature proves the school wrote it).

| | Server session (`JSESSIONID`) | JWT access token |
|---|---|---|
| State | On the server (memory, Redis, JDBC via Spring Session) | In the token |
| Sent as | Cookie, attached by the browser automatically | `Authorization: Bearer ...`, added by the client |
| Logout / revoke | Delete the session: immediate | Wait for `exp`, or keep a denylist of `jti`s |
| Scaling | Needs sticky sessions or a shared store | Any instance with the key can verify |
| CSRF exposure | Yes (cookies are automatic) | No, unless you put the token in a cookie |
| Good for | Server-rendered apps, BFFs | APIs called by SPAs, mobile apps, other services |

A JWT is three base64url parts: a header (`{"alg":"HS256","typ":"JWT"}`), a payload of claims (`sub`, `iss`, `exp`, `iat`, `aud`, plus your own), and a signature over the first two. **It's signed, not encrypted**: never put secrets in it. The program builds and verifies one with HMAC-SHA256 from `javax.crypto`, then tries the classic attacks:

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.security.MessageDigest;                                             // constant-time comparison
import java.util.*;                                                             // Base64
import java.util.regex.*;                                                       // reading claims
import javax.crypto.Mac;                                                        // HMAC
import javax.crypto.spec.SecretKeySpec;                                         // the key

public class JwtByHand {                                                        // HS256 JWTs with only the JDK
    static final byte[] KEY = "demo-only-256-bit-secret-key-1234".getBytes(StandardCharsets.UTF_8); // at least 256 bits for HS256
    static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();  // base64url, no '='
    static final Base64.Decoder D64 = Base64.getUrlDecoder();                   // and back

    static String hmac(String data) throws Exception {                          // the signature
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(KEY, "HmacSHA256")); // HMAC-SHA256 with our key
        return B64.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8))); // base64url of the MAC
    }                                                                           // end hmac

    static String sign(String headerJson, String payloadJson) throws Exception { // header.payload.signature
        String unsigned = B64.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8)) + "." + B64.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8)); // the signed part
        return unsigned + "." + hmac(unsigned);                                 // append the signature
    }                                                                           // end sign

    static long claim(String json, String name) {                               // read a numeric claim
        Matcher m = Pattern.compile("\"" + name + "\":(\\d+)").matcher(json);   // "exp":1764851800
        return m.find() ? Long.parseLong(m.group(1)) : -1;                      // -1 if absent
    }                                                                           // end claim

    static String verify(String token, long now) throws Exception {             // what a resource server does
        String[] p = token.split("\\.", -1);                                    // keep an empty signature
        if (p.length != 3) return "rejected: malformed";                        // three parts or nothing
        String header = new String(D64.decode(p[0]), StandardCharsets.UTF_8), payload = new String(D64.decode(p[1]), StandardCharsets.UTF_8); // readable by anyone
        if (!header.contains("\"alg\":\"HS256\"")) return "rejected: unexpected alg in " + header; // never trust the token's own alg (alg=none attack)
        if (!MessageDigest.isEqual(hmac(p[0] + "." + p[1]).getBytes(), p[2].getBytes())) return "rejected: bad signature"; // tampering
        if (!payload.contains("\"iss\":\"https://auth.shop.in\"")) return "rejected: wrong issuer"; // who issued it
        if (now >= claim(payload, "exp")) return "rejected: expired at " + claim(payload, "exp"); // too late
        return "valid: " + payload;                                             // trust the claims
    }                                                                           // end verify

    public static void main(String[] args) throws Exception {                   // entry point
        String header = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";                  // the header
        String payload = "{\"iss\":\"https://auth.shop.in\",\"sub\":\"asha\",\"roles\":[\"USER\"],\"iat\":1764850900,\"exp\":1764851800}"; // 15-minute token
        String token = sign(header, payload);                                   // issue it
        long now = 1764851000;                                                  // a fixed clock (seconds since 1970)
        System.out.println("token: " + token);                                  // what travels in the Authorization header
        System.out.println("payload anyone can read: " + new String(D64.decode(token.split("\\.")[1]), StandardCharsets.UTF_8)); // not encrypted
        System.out.println("1 genuine:         " + verify(token, now));         // accepted
        String[] parts = token.split("\\.");                                    // tamper with the payload
        String forged = parts[0] + "." + B64.encodeToString(payload.replace("USER", "ADMIN").getBytes(StandardCharsets.UTF_8)) + "." + parts[2]; // keep the old signature
        System.out.println("2 roles -> ADMIN:  " + verify(forged, now));        // the signature no longer fits
        String none = B64.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "." + parts[1] + "."; // unsigned token
        System.out.println("3 alg=none:        " + verify(none, now));          // refused
        System.out.println("4 after expiry:    " + verify(token, 1764851800));  // exp is exclusive
        System.out.println("5 other issuer:    " + verify(sign(header, payload.replace("auth.shop.in", "evil.example")), now)); // signed with our key, wrong iss
    }                                                                           // end main
}                                                                               // end class
```

```text
token: eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJodHRwczovL2F1dGguc2hvcC5pbiIsInN1YiI6ImFzaGEiLCJyb2xlcyI6WyJVU0VSIl0sImlhdCI6MTc2NDg1MDkwMCwiZXhwIjoxNzY0ODUxODAwfQ.UxY-Ez4i2eU3rv95dOk7VAerviC4cfgHO4x-vEUL1Ak
payload anyone can read: {"iss":"https://auth.shop.in","sub":"asha","roles":["USER"],"iat":1764850900,"exp":1764851800}
1 genuine:         valid: {"iss":"https://auth.shop.in","sub":"asha","roles":["USER"],"iat":1764850900,"exp":1764851800}
2 roles -> ADMIN:  rejected: bad signature
3 alg=none:        rejected: unexpected alg in {"alg":"none"}
4 after expiry:    rejected: expired at 1764851800
5 other issuer:    rejected: wrong issuer
```

**Dry run** of check 2 (the forged token):

| Step | Value | Result |
|---|---|---|
| split | 3 parts | continue |
| header | `{"alg":"HS256","typ":"JWT"}` | alg is the expected one, continue |
| recompute HMAC over `part0.part1'` | a new signature for the **changed** payload | differs from `part2` (made for the old payload) |
| compare (constant time) | not equal | `rejected: bad signature` |

What production adds: asymmetric keys (RS256/ES256), where the authorization server signs with a private key and resource servers fetch the public keys from its JWKS endpoint, so no resource server can mint tokens; a short `exp` (5 to 15 minutes) plus refresh tokens; a small clock skew allowance (Spring's default is 60 seconds); checking `aud` so a token for another API is refused; and never accepting the algorithm the token names unless it's on your allowlist (`spring.security.oauth2.resourceserver.jwt.jws-algorithms`).

**Where should a browser keep the token?** `localStorage` is readable by any script on the page, so one XSS bug leaks it. Many teams use the **BFF pattern** instead: the browser holds only an `HttpOnly`, `Secure`, `SameSite` session cookie for a small backend, which keeps the tokens server-side (and then CSRF protection is needed again, section 10).

## 9. OAuth 2.0 and OpenID Connect in one page
> **In one line:** an authorization server (Keycloak, Okta, Auth0, Spring Authorization Server) logs users in and issues tokens; your API is a resource server that only validates them; your web or mobile app is a client that obtains them with the authorization-code flow and PKCE.
>
> **Picture:** a hotel: the front desk (authorization server) checks your passport and programs a key card; room doors (resource servers) only check the card; the card says which rooms and until when.

| Role | In your system | Spring support |
|---|---|---|
| Resource owner | The user | — |
| Client | The SPA, mobile app, or a backend calling another API | `spring-boot-starter-oauth2-client` (`oauth2Login`, `OAuth2AuthorizedClientManager`) |
| Authorization server | Keycloak, Okta, Entra ID, Spring Authorization Server | Spring Authorization Server (part of Spring Security since 7.0) |
| Resource server | Your REST API | `spring-boot-starter-oauth2-resource-server` (`oauth2ResourceServer().jwt()`) |

**Flows to know:**
- **Authorization code + PKCE**: for users. The app redirects to the authorization server, the user logs in there (your app never sees the password), the app receives a one-time code and exchanges it, together with the PKCE verifier, for tokens. Required for SPAs and mobile apps.
- **Client credentials**: for service-to-service calls with no user. The service authenticates with its own id and secret (or a key) and gets a token whose scopes say what it may call.
- **Refresh token**: gets a new short-lived access token without logging in again; rotate it on every use.
- **Not anymore**: the implicit flow and the resource-owner password grant (removed from Spring Security 7) are deprecated by OAuth 2.1 practice.

**Resource server details that come up in interviews:**
- With `issuer-uri` set, Spring discovers the JWKS endpoint, checks the signature, `iss`, `exp` and `nbf` (60 s clock skew), and `aud` if you set `spring.security.oauth2.resourceserver.jwt.audiences`.
- By default the `scope` (or `scp`) claim becomes authorities with the `SCOPE_` prefix: a token with `scope: "orders.read"` passes `hasAuthority("SCOPE_orders.read")`.
- Roles in a custom claim need mapping: `spring.security.oauth2.resourceserver.jwt.authorities-claim-name=roles` and `authority-prefix=ROLE_`, or a `JwtAuthenticationConverter` bean.
- **OpenID Connect** adds an **ID token** (who logged in, for the client) next to the **access token** (what the bearer may call, for APIs). Never send the ID token to an API as if it were an access token.

## 10. CSRF and CORS: two different problems
> **In one line:** CSRF is another site making the *browser* send a request that carries your cookies, and the fix is a token the other site can't read; CORS is the browser *relaxing* its same-origin rule so your own front end on another origin may read your API's responses; neither protects you from curl.
>
> **Picture:** CSRF: a stranger slips a signed cheque into your outgoing mail, so the bank also asks for a code only you know. CORS: the bank's receptionist has a list of offices allowed to phone in and read your balance; anyone can still walk up to the counter.

**When does a CSRF attack actually work?** The model below plays an attacker page on `evil.example` that submits to `bank.in` and works out, step by step, whether the browser attaches the cookie (the `SameSite` attribute decides) and whether Spring's `CsrfFilter` stops it:

```java
import java.util.*;                                                             // collections

public class CsrfModel {                                                        // can evil.example act as the user on bank.in?
    record Attack(String what, String method, boolean topLevelNavigation) {}    // a form POST, a link, an img tag...
    record Site(String auth, String sameSite, boolean csrfOn) {}                // how bank.in is set up

    static boolean cookieSent(Site s, Attack a) {                               // browser rule for cross-site requests
        if (!s.auth().equals("cookie")) return false;                           // bearer tokens are never added by the browser
        return switch (s.sameSite()) {                                          // the cookie's SameSite attribute
            case "None" -> true;                                                // always sent (needs Secure)
            case "Lax" -> a.method().equals("GET") && a.topLevelNavigation();   // only top-level GET navigations
            default -> false;                                                   // Strict: never cross-site
        };                                                                      // end switch
    }                                                                           // end cookieSent

    static String outcome(Site s, Attack a) {                                   // what happens
        if (!cookieSent(s, a)) return "blocked: request arrives anonymous";     // no credentials, so it's harmless
        boolean unsafe = !Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(a.method()); // CsrfFilter checks only these
        if (s.csrfOn() && unsafe) return "blocked: 403, no CSRF token";         // attacker can't read the token
        return "ATTACK WORKS";                                                  // authenticated state change
    }                                                                           // end outcome

    public static void main(String[] args) {                                    // entry point
        Attack form = new Attack("auto-submitted <form method=post>", "POST", true); // the classic
        Attack link = new Attack("link to GET /transfer?to=evil", "GET", true); // a state-changing GET
        Attack fetch = new Attack("fetch(..., {method:'PUT', credentials:'include'})", "PUT", false); // scripted
        List<Site> sites = List.of(new Site("cookie", "None", false), new Site("cookie", "None", true), // cookie, no SameSite help
                new Site("cookie", "Lax", false), new Site("cookie", "Lax", true), new Site("bearer", "-", false)); // Lax, and a token API
        for (Site s : sites)                                                    // each setup
            for (Attack a : List.of(form, link, fetch))                         // each attack
                System.out.printf("%-6s SameSite=%-4s csrf=%-5s | %-4s %-6s -> %s%n", s.auth(), s.sameSite(), s.csrfOn(), a.method(), a.topLevelNavigation() ? "nav" : "script", outcome(s, a)); // one row
    }                                                                           // end main
}                                                                               // end class
```

```text
cookie SameSite=None csrf=false | POST nav    -> ATTACK WORKS
cookie SameSite=None csrf=false | GET  nav    -> ATTACK WORKS
cookie SameSite=None csrf=false | PUT  script -> ATTACK WORKS
cookie SameSite=None csrf=true  | POST nav    -> blocked: 403, no CSRF token
cookie SameSite=None csrf=true  | GET  nav    -> ATTACK WORKS
cookie SameSite=None csrf=true  | PUT  script -> blocked: 403, no CSRF token
cookie SameSite=Lax  csrf=false | POST nav    -> blocked: request arrives anonymous
cookie SameSite=Lax  csrf=false | GET  nav    -> ATTACK WORKS
cookie SameSite=Lax  csrf=false | PUT  script -> blocked: request arrives anonymous
cookie SameSite=Lax  csrf=true  | POST nav    -> blocked: request arrives anonymous
cookie SameSite=Lax  csrf=true  | GET  nav    -> ATTACK WORKS
cookie SameSite=Lax  csrf=true  | PUT  script -> blocked: request arrives anonymous
bearer SameSite=-    csrf=false | POST nav    -> blocked: request arrives anonymous
bearer SameSite=-    csrf=false | GET  nav    -> blocked: request arrives anonymous
bearer SameSite=-    csrf=false | PUT  script -> blocked: request arrives anonymous
```

What the rows teach:
1. With `SameSite=None` and CSRF disabled, every attack works. Enabling CSRF stops POST and PUT, but the **GET that changes state** still works: CSRF protection deliberately ignores safe methods, so never change data on GET.
2. `SameSite=Lax` already stops cross-site POSTs (set it explicitly: Chromium browsers treat a cookie with no attribute as Lax, but MDN notes only "some browsers" do, and that implicit Lax still sends the cookie on cross-site POSTs for the first two minutes after it is set), but it's defence in depth, not a replacement for the token: older browsers, same-site subdomains and that GET hole remain.
3. A pure bearer-token API isn't exposed at all, which is why the stateless API chain in section 3 can disable CSRF. If the token lives in a cookie (the BFF pattern), you're back in rows 1 to 4.

**CSRF in Spring:** on by default; the token is stored in the session (`HttpSessionCsrfTokenRepository`), and Thymeleaf forms include it automatically. For a single-page app, `csrf(csrf -> csrf.spa())` (Spring Security 7) sets up the cookie-to-header pattern: the server sets an `XSRF-TOKEN` cookie readable by your JavaScript, and the app echoes it in an `X-XSRF-TOKEN` header, which a page on another site can't do because it can't read your cookies.

**CORS, modelled as `DefaultCorsProcessor` does it:**

```java
import java.util.*;                                                             // collections

public class CorsModel {                                                        // what Spring answers to cross-origin calls
    record Config(Set<String> origins, Set<String> methods, Set<String> headers, boolean credentials, long maxAge) { // CorsConfiguration
        Config {                                                                // validated like Spring does at request time
            if (credentials && origins.contains("*")) throw new IllegalArgumentException("allowCredentials=true cannot be combined with allowedOrigins=\"*\"; list the origins or use allowedOriginPatterns"); // the classic misconfig
        }                                                                       // end validation
    }                                                                           // end Config
    record Req(String method, String origin, String preflightMethod, List<String> preflightHeaders) {} // Origin + Access-Control-Request-*

    static String handle(Config c, Req r) {                                     // DefaultCorsProcessor, simplified
        if (r.origin() == null) return "not a CORS request (no Origin): handled normally, CORS adds nothing"; // curl, server-to-server
        if (r.origin().equals("https://api.bank.in")) return "same origin: no CORS headers needed"; // its own origin
        if (!c.origins().contains("*") && !c.origins().contains(r.origin())) return "403 Invalid CORS request (origin not allowed)"; // unknown site
        boolean preflight = r.method().equals("OPTIONS") && r.preflightMethod() != null; // the browser's permission check
        if (preflight) {                                                        // answer the preflight
            if (!c.methods().contains(r.preflightMethod())) return "403 Invalid CORS request (method " + r.preflightMethod() + " not allowed)"; // method check
            for (String h : r.preflightHeaders()) if (!c.headers().contains(h.toLowerCase())) return "403 Invalid CORS request (header " + h + " not allowed)"; // header check
            return "200 preflight: Access-Control-Allow-Origin: " + r.origin() + ", Allow-Methods: " + new TreeSet<>(c.methods()) + ", Allow-Headers: " + r.preflightHeaders() + (c.credentials() ? ", Allow-Credentials: true" : "") + ", Max-Age: " + c.maxAge(); // allowed
        }                                                                       // end preflight
        return "actual " + r.method() + ": Access-Control-Allow-Origin: " + r.origin() + (c.credentials() ? ", Allow-Credentials: true" : "") + ", Vary: Origin"; // the browser may now read the response
    }                                                                           // end handle

    public static void main(String[] args) {                                    // entry point
        Config c = new Config(Set.of("https://app.bank.in"), Set.of("GET", "POST", "PUT"), Set.of("content-type", "authorization"), true, 3600); // the front end's origin
        System.out.println("1 " + handle(c, new Req("GET", "https://app.bank.in", null, List.of())));                     // simple request
        System.out.println("2 " + handle(c, new Req("OPTIONS", "https://app.bank.in", "PUT", List.of("Content-Type", "Authorization")))); // preflight ok
        System.out.println("3 " + handle(c, new Req("OPTIONS", "https://app.bank.in", "DELETE", List.of())));              // method not listed
        System.out.println("4 " + handle(c, new Req("OPTIONS", "https://app.bank.in", "POST", List.of("X-Debug"))));       // header not listed
        System.out.println("5 " + handle(c, new Req("GET", "https://evil.example", null, List.of())));                     // other site
        System.out.println("6 " + handle(c, new Req("DELETE", null, null, List.of())));                                    // curl: CORS isn't access control
        System.out.println("7 " + handle(c, new Req("GET", "https://api.bank.in", null, List.of())));                      // same origin
        try { new Config(Set.of("*"), Set.of("GET"), Set.of(), true, 0); } catch (IllegalArgumentException e) { System.out.println("8 " + e.getMessage()); } // misconfig
    }                                                                           // end main
}                                                                               // end class
```

```text
1 actual GET: Access-Control-Allow-Origin: https://app.bank.in, Allow-Credentials: true, Vary: Origin
2 200 preflight: Access-Control-Allow-Origin: https://app.bank.in, Allow-Methods: [GET, POST, PUT], Allow-Headers: [Content-Type, Authorization], Allow-Credentials: true, Max-Age: 3600
3 403 Invalid CORS request (method DELETE not allowed)
4 403 Invalid CORS request (header X-Debug not allowed)
5 403 Invalid CORS request (origin not allowed)
6 not a CORS request (no Origin): handled normally, CORS adds nothing
7 same origin: no CORS headers needed
8 allowCredentials=true cannot be combined with allowedOrigins="*"; list the origins or use allowedOriginPatterns
```

The CORS corners interviewers like:
- An origin is scheme + host + port: `http://app.bank.in` and `https://app.bank.in:8443` are both different from `https://app.bank.in`.
- Preflight `OPTIONS` requests carry no credentials, so with Spring Security in place you must enable `http.cors(...)`, which runs CORS *before* authentication. If you configure CORS only in Spring MVC (`WebMvcConfigurer.addCorsMappings`), the security chain rejects preflights with 401 first.
- `Vary: Origin` stops a shared cache from serving one origin's CORS answer to another.
- Row 6 is the important one: CORS only governs what *browsers* let scripts read. It never replaces authentication.

```java
@Bean                                                                           // not run: CORS for the security chain
CorsConfigurationSource corsConfigurationSource() {                             // http.cors(withDefaults()) finds this bean
    CorsConfiguration c = new CorsConfiguration();                              // the rules
    c.setAllowedOrigins(List.of("https://app.bank.in"));                        // exact origins, no "*" with credentials
    c.setAllowedMethods(List.of("GET", "POST", "PUT"));                         // what the SPA uses
    c.setAllowedHeaders(List.of("Content-Type", "Authorization", "X-XSRF-TOKEN")); // headers the SPA sends
    c.setAllowCredentials(true);                                                // cookies may be sent
    c.setMaxAge(3600L);                                                         // browsers cache the preflight for an hour
    UrlBasedCorsConfigurationSource src = new UrlBasedCorsConfigurationSource(); // per-path registry
    src.registerCorsConfiguration("/api/**", c);                                // only the API
    return src;                                                                 // used by CorsFilter
}                                                                               // end bean
```

## 11. Security headers
> **In one line:** Spring Security adds a set of protective response headers by default; you mostly add a Content-Security-Policy and leave the rest alone.
>
> **Picture:** the "fragile, this way up, do not open" stickers on a parcel: cheap to add, and they tell every handler (the browser) how to treat it.

| Header (Spring default value) | What it stops |
|---|---|
| `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`, `Pragma: no-cache`, `Expires: 0` | Private pages left in shared or back-button caches (override per response for static or public data) |
| `X-Content-Type-Options: nosniff` | The browser guessing that an uploaded "image" is a script |
| `Strict-Transport-Security: max-age=31536000 ; includeSubDomains` (HTTPS responses only) | Downgrade to plain HTTP on later visits |
| `X-Frame-Options: DENY` | Clickjacking: your page framed invisibly by another site |
| `X-XSS-Protection: 0` | Turns off the old browser XSS filter, which itself caused leaks |
| Not default: `Content-Security-Policy` | Injected scripts running at all; the strongest XSS mitigation |

```java
http.headers(h -> h                                                             // not run: tuning the defaults
        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'; frame-ancestors 'none'")) // only our own scripts; no framing
        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))); // don't leak full URLs
```

Behind a load balancer that terminates TLS, set `server.forward-headers-strategy=framework` (or `native`) so the app knows the original request was HTTPS. Otherwise HSTS is never sent and redirects point to `http://`.

## 12. Multi-factor authentication
> **In one line:** a second factor means a stolen password alone is not enough; Spring Security 7 records each completed factor as a `FactorGrantedAuthority` and can require several factors in an authorization rule.
>
> **Picture:** a bank locker that needs your key *and* the manager's key: losing one is not a disaster.

The factors are something you know (a password), something you have (a phone app's code, a passkey, an email link) and something you are (biometrics, usually unlocking a passkey). Spring Security has one-time-token login (`oneTimeTokenLogin()`, for magic links or codes), passkeys (`webAuthn()`), and in version 7 multi-factor rules:

```java
@EnableMultiFactorAuthentication(authorities = {                                // not run: Spring Security 7
        FactorGrantedAuthority.PASSWORD_AUTHORITY, FactorGrantedAuthority.OTT_AUTHORITY }) // every rule now also needs FACTOR_PASSWORD and FACTOR_OTT
@Configuration                                                                  // with formLogin() and oneTimeTokenLogin() enabled
class MfaConfig { }                                                             // hasRole("ADMIN") then requires both factors plus the role
```

The authenticator-app codes most people know are **TOTP** (RFC 6238): HMAC of the current 30-second step number with a shared secret, cut down to 6 digits. The program implements it and checks it against the RFC's published test vectors (secret `12345678901234567890`, 8 digits, SHA-1):

```java
import java.nio.ByteBuffer;                                                     // long to 8 bytes
import java.util.*;                                                             // collections
import javax.crypto.Mac;                                                        // HMAC
import javax.crypto.spec.SecretKeySpec;                                         // the shared secret

public class Totp {                                                             // RFC 6238 time-based one-time passwords
    static String code(byte[] secret, long unixSeconds, int digits) throws Exception { // the code for a moment
        long step = unixSeconds / 30;                                           // 30-second time step
        Mac mac = Mac.getInstance("HmacSHA1"); mac.init(new SecretKeySpec(secret, "HmacSHA1")); // authenticator apps use SHA-1
        byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());   // HMAC of the step counter
        int off = h[h.length - 1] & 0x0f;                                       // dynamic truncation: low 4 bits pick an offset
        int bin = ((h[off] & 0x7f) << 24) | ((h[off + 1] & 0xff) << 16) | ((h[off + 2] & 0xff) << 8) | (h[off + 3] & 0xff); // 31-bit number
        return String.format("%0" + digits + "d", bin % (int) Math.pow(10, digits)); // keep the last digits, zero-padded
    }                                                                           // end code

    static long lastUsedStep = -1;                                              // replay protection (per user in real life)

    static String verify(byte[] secret, String typed, long now) throws Exception { // the server side
        for (int drift = -1; drift <= 1; drift++) {                             // accept one step either side for clock drift
            long t = now + drift * 30L;                                         // neighbouring step
            if (code(secret, t, 6).equals(typed)) {                             // matches?
                if (t / 30 <= lastUsedStep) return "rejected: code already used"; // same or older step: replay
                lastUsedStep = t / 30;                                          // remember it
                return "ok (drift " + drift + ")";                              // accepted
            }                                                                   // end match
        }                                                                       // end drift loop
        return "rejected: wrong code";                                          // no match in the window
    }                                                                           // end verify

    public static void main(String[] args) throws Exception {                   // entry point
        byte[] rfc = "12345678901234567890".getBytes();                         // the RFC 6238 SHA-1 test secret
        for (long t : new long[]{59, 1111111109, 1111111111, 1234567890, 2000000000}) // the RFC's test times
            System.out.println("t=" + t + " -> " + code(rfc, t, 8));            // must equal the published values
        long now = 1764851000;                                                  // a fixed clock
        String fromPhone = code(rfc, now - 30, 6);                              // the phone is one step behind
        System.out.println("phone shows " + fromPhone + ": " + verify(rfc, fromPhone, now)); // accepted with drift
        System.out.println("same code again: " + verify(rfc, fromPhone, now));  // replay stopped
        System.out.println("guess 000000: " + verify(rfc, "000000", now));      // almost surely wrong
    }                                                                           // end main
}                                                                               // end class
```

```text
t=59 -> 94287082
t=1111111109 -> 07081804
t=1111111111 -> 14050471
t=1234567890 -> 89005924
t=2000000000 -> 69279037
phone shows 986559: ok (drift -1)
same code again: rejected: code already used
guess 000000: rejected: wrong code
```

The published values for those five times are `94287082`, `07081804`, `14050471`, `89005924` and `69279037`. Rate-limit code attempts as well: six digits is only a million possibilities.

## 13. Testing security
> **In one line:** use `spring-security-test` to call endpoints as anonymous, as a user, as an admin, with a JWT and with or without a CSRF token, and assert both the allowed *and* the refused cases.
>
> **Picture:** a locksmith checks that the right key opens the door *and* that the wrong keys don't.

```java
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;           // not run: Boot 4 test slice (spring-boot-webmvc-test module)
import org.springframework.test.context.bean.override.mockito.MockitoBean;     // replaces @MockBean
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*; // jwt(), csrf(), user()

@WebMvcTest(OrderController.class)                                              // web layer only; the SecurityFilterChain beans are included
@Import(SecurityConfig.class)                                                   // make sure your real rules are loaded
class OrderSecurityTest {                                                       // the matrix: who can do what
    @Autowired MockMvcTester mvc;                                               // AssertJ-style MockMvc
    @MockitoBean OrderService orders;                                           // no real service

    @Test void anonymousGets401() {                                             // no token
        assertThat(mvc.get().uri("/api/orders/1")).hasStatus(401);              // the entry point answers
    }                                                                           // end test
    @Test void userTokenReadsOwnOrders() {                                      // a JWT with a scope
        assertThat(mvc.get().uri("/api/orders/1").with(jwt().jwt(j -> j.subject("asha")).authorities(new SimpleGrantedAuthority("SCOPE_orders.read")))).hasStatus(200); // allowed
    }                                                                           // end test
    @Test void userCannotOpenAdmin() {                                          // the important negative test
        assertThat(mvc.get().uri("/api/admin/users").with(jwt())).hasStatus(403); // authenticated but not allowed
    }                                                                           // end test
    @Test @WithMockUser(roles = "USER") void formPostNeedsCsrf() {              // a session-style user
        assertThat(mvc.post().uri("/profile")).hasStatus(403);                  // no token
        assertThat(mvc.post().uri("/profile").with(csrf())).hasStatus(200);     // with a valid token
    }                                                                           // end test
}                                                                               // end class
```

Method security (`@PreAuthorize`) is tested at the service level: load the service bean in a small Spring test with `@EnableMethodSecurity`, then call it inside `@WithMockUser(username = "asha")` and expect `AuthorizationDeniedException` for someone else's data. Keep one end-to-end test against the real authorization server (Testcontainers Keycloak, Day 17) so that issuer, audience and claim mapping are tested for real.

## 14. Common attacks and the Spring answer to each
> **In one line:** most real breaches are boring: injected SQL, a missing ownership check, leaked secrets, guessable logins or over-trusting input; each has a standard, cheap defence.
>
> **Picture:** burglars rarely pick locks; they try the back door someone left open. The checklist is about closing back doors.

**SQL injection on real SQLite.** Building SQL with `+` lets the input rewrite the query; a bound parameter (`?`) is always just a value:

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // collections

public class SqlInjection {                                                     // concatenation vs bind parameters
    static Connection con;                                                      // one connection

    static List<String> rows(ResultSet rs) throws SQLException {                // read "name/role" rows
        List<String> out = new ArrayList<>();                                   // results
        while (rs.next()) out.add(rs.getString(1) + "/" + rs.getString(2));     // two columns
        return out;                                                             // done
    }                                                                           // end rows

    static String unsafe(String name) {                                         // string building: the bug
        String sql = "SELECT username, role FROM users WHERE username = '" + name + "'"; // input becomes SQL
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) { return rows(rs).toString(); } // run whatever it became
        catch (SQLException e) { return "error (leaks schema hints): " + e.getMessage().split("\n")[0]; } // errors help attackers too
    }                                                                           // end unsafe

    static String safe(String name) throws SQLException {                       // a bound parameter
        try (PreparedStatement ps = con.prepareStatement("SELECT username, role FROM users WHERE username = ?")) { // the shape is fixed
            ps.setString(1, name);                                              // input is only ever a value
            try (ResultSet rs = ps.executeQuery()) { return rows(rs).toString(); } // run it
        }                                                                       // end statement
    }                                                                           // end safe

    public static void main(String[] args) throws Exception {                   // entry point
        con = DriverManager.getConnection("jdbc:minisqlite::memory:");          // real SQLite
        try (Statement st = con.createStatement()) {                            // set up
            st.executeUpdate("CREATE TABLE users (username TEXT PRIMARY KEY, role TEXT, password_hash TEXT)"); // the table
            st.executeUpdate("INSERT INTO users VALUES ('asha','USER','{bcrypt}$2a$10$Ab'), ('root','ADMIN','{bcrypt}$2a$10$Zz')"); // two users
        }                                                                       // end setup
        for (String in : List.of("asha", "x' OR '1'='1", "x' UNION SELECT username, password_hash FROM users --")) { // normal, bypass, data theft
            System.out.println("input: " + in);                                 // what the attacker typed
            System.out.println("  concatenated: " + unsafe(in));                // rewritten query
            System.out.println("  bound (?):    " + safe(in));                  // just a strange name
        }                                                                       // end inputs
        con.close();                                                            // done
    }                                                                           // end main
}                                                                               // end class
```

```text
input: asha
  concatenated: [asha/USER]
  bound (?):    [asha/USER]
input: x' OR '1'='1
  concatenated: [asha/USER, root/ADMIN]
  bound (?):    []
input: x' UNION SELECT username, password_hash FROM users --
  concatenated: [asha/{bcrypt}$2a$10$Ab, root/{bcrypt}$2a$10$Zz]
  bound (?):    []
```

Spring Data derived queries, JPQL with `:name` parameters and `JdbcClient.param(...)` all bind values. The holes appear with string-built native queries, `ORDER BY` built from a request parameter (use the Day 15 whitelist: identifiers can't be bound) and `LIKE` patterns (bind them too, and escape `%` and `_` if users mustn't search with wildcards).

**Login defences.** Three quiet leaks around a login endpoint, and how Spring closes them: a different message for "no such user", which reveals who has an account; a faster answer for unknown users, since no hash is computed; and unlimited guesses.

```java
import java.util.*;                                                             // collections

public class LoginDefences {                                                    // enumeration, timing and brute force
    static final Map<String, String> USERS = Map.of("asha", "Correct-Horse-9"); // username -> password (hashed in real life)
    static int hashesComputed = 0;                                              // stands in for time spent
    static final Map<String, Deque<Long>> FAILS = new HashMap<>();              // username -> failure times

    static boolean slowHashMatches(String raw, String stored) {                 // bcrypt-like: always costs one unit
        hashesComputed++;                                                       // the expensive part
        return stored != null && stored.equals(raw);                            // compare
    }                                                                           // end slowHashMatches

    static String naiveLogin(String user, String pw) {                          // what not to do
        if (!USERS.containsKey(user)) return "401 no such user";                // tells attackers who exists, and is fast
        return slowHashMatches(pw, USERS.get(user)) ? "200" : "401 wrong password"; // different message
    }                                                                           // end naiveLogin

    static String login(String user, String pw, long now) {                     // DaoAuthenticationProvider style, plus throttling
        Deque<Long> f = FAILS.computeIfAbsent(user, k -> new ArrayDeque<>());   // this account's failures
        while (!f.isEmpty() && f.peekFirst() <= now - 900) f.pollFirst();       // keep the last 15 minutes
        if (f.size() >= 5) return "429 too many attempts, retry after " + (f.peekFirst() + 900 - now) + "s"; // locked for a while
        boolean ok = slowHashMatches(pw, USERS.getOrDefault(user, "dummy-hash-for-timing")); // hash even for unknown users
        if (ok) { f.clear(); return "200"; }                                    // success resets the counter
        f.addLast(now);                                                         // count the failure
        return "401 Bad credentials";                                           // one message for every failure
    }                                                                           // end login

    public static void main(String[] args) {                                    // entry point
        hashesComputed = 0; String a = naiveLogin("nobody", "x"); int ha = hashesComputed; // unknown user
        hashesComputed = 0; String b = naiveLogin("asha", "x"); int hb = hashesComputed;   // known user
        System.out.println("naive: unknown -> " + a + " (" + ha + " hash), known -> " + b + " (" + hb + " hash)"); // two leaks
        hashesComputed = 0; a = login("nobody", "x", 0); ha = hashesComputed;   // unknown user
        hashesComputed = 0; b = login("asha", "x", 0); hb = hashesComputed;     // known user
        System.out.println("fixed: unknown -> " + a + " (" + ha + " hash), known -> " + b + " (" + hb + " hash)"); // identical
        for (int t = 10; t <= 50; t += 10) System.out.println("t=" + t + "s guess -> " + login("asha", "guess" + t, t)); // the attack goes on
        System.out.println("t=60s right password -> " + login("asha", "Correct-Horse-9", 60)); // even the owner waits
        System.out.println("t=901s right password -> " + login("asha", "Correct-Horse-9", 901)); // after the first failure ages out
    }                                                                           // end main
}                                                                               // end class
```

```text
naive: unknown -> 401 no such user (0 hash), known -> 401 wrong password (1 hash)
fixed: unknown -> 401 Bad credentials (1 hash), known -> 401 Bad credentials (1 hash)
t=10s guess -> 401 Bad credentials
t=20s guess -> 401 Bad credentials
t=30s guess -> 401 Bad credentials
t=40s guess -> 401 Bad credentials
t=50s guess -> 429 too many attempts, retry after 850s
t=60s right password -> 429 too many attempts, retry after 840s
t=901s right password -> 200
```

Spring already does the first two: `DaoAuthenticationProvider` hides `UsernameNotFoundException` behind `BadCredentialsException` and runs the encoder against a dummy password when the user doesn't exist. Throttling you add yourself, or at the gateway. Note the trade-off in the output: a per-account lock lets an attacker lock real users out, so many systems throttle per IP plus account, add a CAPTCHA, or slow down instead of locking.

| Attack | What it looks like | Defence in a Spring app |
|---|---|---|
| Broken object-level authorization (IDOR) | `/orders/1002` shows someone else's order | Ownership in the query or `@PostAuthorize` (section 7) |
| Mass assignment | `{"role":"ADMIN"}` in a profile update | Request DTOs without those fields (Day 15) |
| XSS | `<script>` stored in a review and shown to others | Template auto-escaping (Thymeleaf `th:text`), CSP, `HttpOnly` cookies |
| SSRF | "Import from URL" fetches `http://169.254.169.254/` (cloud metadata) | Allowlist hosts, block private ranges, no redirects |
| Secrets leaking | Passwords in logs, JWTs in URLs, keys in Git | Never log request bodies or `Authorization`; tokens in headers; secrets from a vault or environment |
| Session fixation | Attacker plants a session id before login | Spring changes the session id on login by default (`changeSessionId`) |
| Open redirect | `?next=https://evil.example` after login | Only redirect to relative paths or an allowlist |
| Vulnerable dependency | An old library with a known CVE | Dependency scanning (OWASP Dependency-Check, Dependabot), timely Boot upgrades |
| Exposed Actuator | `/actuator/env` or `/actuator/heapdump` reachable from the internet | Expose only `health` and `info` publicly; secure the rest (Day 18) |

## 15. Common mistakes
> **In one line:** these are the errors seen most in code reviews and incident reports.
>
> **Picture:** the potholes everyone on this road has hit at least once.

1. **`permitAll()` thought to skip security.** The request still passes the whole filter chain (and a bad token can still fail). To skip everything, give the path its own chain, or for static resources use `web.ignoring()` only if you accept that no headers are added.
2. **Rules in the wrong order.** `/api/**` before `/api/admin/**` (section 7). Specific first, `anyRequest()` last.
3. **`hasRole("ROLE_ADMIN")` or authorities without the prefix.** `hasRole` adds `ROLE_`; `hasAuthority` compares exactly.
4. **Disabling CSRF on a cookie-session app** because a POST from Postman failed. Send the token instead.
5. **Long-lived JWTs with no revocation**, or secrets and personal data inside the payload.
6. **Accepting the token's own `alg`, or no `aud` check**: a token issued for another API works on yours.
7. **CORS `*` with credentials**, or CORS configured only in MVC so preflights get 401.
8. **`@PreAuthorize` on a private method or a self-call.** The proxy never sees it, so the check never runs.
9. **Fast or unsalted hashes** (MD5, SHA-256) for passwords, or a bcrypt strength so high that login becomes a denial-of-service lever.
10. **Returning entities from security-sensitive endpoints**, which leaks `passwordHash`, internal flags or other users' data through nested relations.
11. **Security tests that only check the happy path.** The 401 and 403 cases are the ones that regress.
12. **Thread-pool handoffs losing the user.** `SecurityContextHolder` is thread-local; `@Async` code sees no user unless you use `DelegatingSecurityContextExecutor` (Day 19).

## 16. Every-corner checklist
> **In one line:** tick these before calling an endpoint secured.
>
> **Picture:** a pilot's pre-flight card: short, boring, and it saves lives.

- [ ] Every path is covered by a rule, and the last rule is `anyRequest().authenticated()` or `denyAll()`.
- [ ] Specific matchers come before broad ones; one chain per kind of client, with `securityMatcher` and `@Order`.
- [ ] Passwords use `DelegatingPasswordEncoder` (bcrypt, argon2 or pbkdf2) with a strength tuned to roughly 0.5 to 1 second of hashing on your hardware.
- [ ] Object-level checks: every read or write of a record checks that the caller owns it or has a role that allows it.
- [ ] Request DTOs contain only fields the client may set.
- [ ] JWTs: short `exp`, signature checked against an allowlisted algorithm, `iss` and `aud` checked, no secrets in the payload.
- [ ] Cookie sessions: CSRF on, cookies `HttpOnly`, `Secure` and `SameSite`, session id changed at login, logout invalidates the session.
- [ ] CORS lists exact origins and is configured through `http.cors()`.
- [ ] Default headers kept, a CSP added, HTTPS everywhere with HSTS, forwarded headers configured behind proxies.
- [ ] Login: one generic error message, throttling, MFA for admin and sensitive actions.
- [ ] Secrets come from the environment or a vault, never from Git; logs never contain passwords or tokens.
- [ ] Actuator: only `health` and `info` public.
- [ ] Tests cover anonymous (401), wrong role (403), someone else's record (404 or 403), missing CSRF (403) and an expired or tampered token.
- [ ] Dependencies are scanned and Spring Boot is kept on a supported version.

## 17. Interview questions with answers
> **In one line:** security questions check that you can trace a request through the filter chain, tell authentication from authorization, and pick the right tool (session or JWT, CSRF on or off, CORS rules) for a given client, with reasons.
>
> **Picture:** walking an inspector around the building: every guard, every door, every key, and why each is there.

1. **How does Spring Security plug into a servlet app?** The container calls `DelegatingFilterProxy`, a normal servlet filter that hands the request to the Spring bean `FilterChainProxy`. That bean picks the **first** `SecurityFilterChain` whose `securityMatcher` matches and runs its filters in a fixed order (CSRF, logout, authentication filters, `ExceptionTranslationFilter`, `AuthorizationFilter`). It also clears the `SecurityContext` afterwards and rejects malformed URLs with the `HttpFirewall`.
2. **Authentication vs authorization?** Authentication establishes who the caller is (credentials → `Authentication` in the `SecurityContextHolder`). Authorization decides whether that `Authentication` may perform this action (URL rules, `@PreAuthorize`, ownership checks). Failing the first gives 401; failing the second gives 403.
3. **What happens during a form login?** `UsernamePasswordAuthenticationFilter` builds an unauthenticated token and calls `AuthenticationManager` (`ProviderManager`), which asks `DaoAuthenticationProvider` → `UserDetailsService.loadUserByUsername` → `PasswordEncoder.matches`. On success it changes the session id, stores the authenticated token in the `SecurityContext` (and the session), and redirects. On failure every reason becomes "Bad credentials".
4. **Who sends 401 and 403?** `ExceptionTranslationFilter` catches `AuthenticationException` and `AccessDeniedException` from later filters. For an anonymous caller it calls the `AuthenticationEntryPoint` (401 or a redirect to the login page); for an authenticated caller it calls the `AccessDeniedHandler` (403).
5. **How should passwords be stored?** With a slow, salted, adaptive hash (bcrypt, argon2, scrypt or PBKDF2) behind `DelegatingPasswordEncoder`, so the stored value carries its algorithm id (`{bcrypt}...`) and old hashes can be upgraded on login (`UserDetailsPasswordService`). Never encrypt passwords (reversible) and never use fast hashes like SHA-256.
6. **Session or JWT?** Sessions: simple, instantly revocable, need shared storage when scaled, and need CSRF protection. JWT: stateless and easy to verify anywhere, but can't be revoked before expiry without a denylist, so keep them short and use refresh tokens. Browser apps often use a session-based BFF; APIs used by mobile apps and other services use bearer tokens.
7. **How is a JWT verified?** Split into three parts; check that the header's algorithm is on the allowlist (never trust `alg` blindly, especially `none`); recompute or verify the signature (HMAC with the shared key, or RSA/EC with the authorization server's public key from JWKS); then check `exp`, `nbf`, `iss` and `aud`. Only then use the claims. Remember the payload is only base64url, not encrypted.
8. **What does an OAuth 2.0 resource server do in Spring Boot?** With `spring.security.oauth2.resourceserver.jwt.issuer-uri` set, it fetches the issuer's metadata and keys, validates every bearer token, and maps the `scope`/`scp` claim to `SCOPE_` authorities. Use `audiences` to require your API's audience and `authorities-claim-name`/`authority-prefix` to map a `roles` claim to `ROLE_` authorities.
9. **Authorization code + PKCE vs client credentials?** Code + PKCE: a user logs in at the authorization server, and a public client (SPA, mobile app) exchanges a one-time code plus its PKCE verifier for tokens, so a stolen code is useless. Client credentials: a service authenticates as itself, with no user involved, for machine-to-machine calls.
10. **When do you need CSRF protection?** Whenever the browser attaches credentials automatically: session or auth cookies, including a BFF. Not for APIs that only accept `Authorization: Bearer` headers. Spring's `CsrfFilter` checks unsafe methods, which is one more reason never to change state on GET. `SameSite` cookies help but don't replace the token.
11. **What is CORS, and why doesn't it secure an API?** A browser rule: scripts from origin A can't read responses from origin B unless B's responses say so (`Access-Control-Allow-Origin`); for non-simple requests the browser first sends an `OPTIONS` preflight. Servers and curl ignore CORS entirely, so it only controls which web front ends can *read* your responses in a browser. Authentication and authorization still do the protecting.
12. **`hasRole` vs `hasAuthority`?** `hasRole("ADMIN")` checks for the authority `ROLE_ADMIN`; `hasAuthority("ADMIN")` checks the exact string. JWT scopes become `SCOPE_x` authorities, so for them use `hasAuthority("SCOPE_x")`.
13. **URL rules or method security?** Both. URL rules give coarse protection for whole areas, and they apply even to endpoints someone forgets to annotate. `@PreAuthorize`/`@PostAuthorize` express business rules next to the code ("only the owner or support") and also protect non-HTTP entry points such as messages or scheduled jobs. They are proxy-based, so self-invocation and private methods aren't checked.
14. **What is IDOR, and how do you prevent it?** Insecure direct object reference: an authenticated user changes an id in the URL and gets someone else's data because only the URL was protected. Check ownership on every object access, ideally inside the query (`findByIdAndOwner`), answer 404 for other people's records, and test it.
15. **What's new in Spring Security 7?** The lambda DSL only (`and()` removed), `authorizeHttpRequests` only, `PathPatternRequestMatcher` instead of the Ant and MVC matchers, built-in multi-factor authentication (`@EnableMultiFactorAuthentication`, `FactorGrantedAuthority`), `csrf().spa()`, and Spring Authorization Server merged into Spring Security. The OAuth 2.0 password grant is gone.
16. **How do you get the current user in a controller?** `@AuthenticationPrincipal Jwt jwt` (or your `UserDetails` type) as a parameter, or `Authentication`/`Principal` parameters. In other code use `SecurityContextHolder.getContext().getAuthentication()`, remembering it's thread-local: `@Async` and other executors need `DelegatingSecurityContextExecutor` or context propagation.

## 18. Scenario-based questions
> **In one line:** security incidents and tickets from real projects, and the first thing to check.
>
> **Picture:** the security desk's incident log: what happened, which door was open, how it was closed.

1. **After adding Spring Security, every POST from the React app returns 403, but GETs work.** CSRF is on by default and the SPA sends no token. If the app uses cookie sessions, enable `csrf(c -> c.spa())` and send `X-XSRF-TOKEN`. If it really uses bearer tokens only, put the API in its own stateless chain with CSRF disabled. Don't just disable CSRF for a cookie-based app.
2. **The browser console shows a CORS error, but Postman works.** Postman doesn't apply CORS. Check that the front end's exact origin is allowed, that `http.cors()` is enabled in the security chain (otherwise the credential-less preflight gets 401), and that credentials aren't combined with `*`.
3. **Users of a mobile app keep access for an hour after an admin disables their account.** JWTs are valid until `exp`. Shorten access-token lifetimes to minutes, check account status when refreshing, and for urgent cases keep a denylist of `jti` values or a per-user "tokens issued before" timestamp checked by the resource server.
4. **A pentest shows that customers can download other customers' invoices by changing the number in the URL.** IDOR. Add an ownership check in the service or query (`findByIdAndCustomer`), return 404 for others' invoices, add negative tests for every object endpoint, and review similar endpoints.
5. **Login became slow (800 ms) after a "security hardening" ticket, and CPU spikes during a credential-stuffing attack.** Someone raised the bcrypt strength. Tune the cost to your hardware (about 0.5 to 1 s is the usual ceiling for interactive logins; lower for high-traffic APIs), rate-limit login attempts per IP and account, and consider MFA and breached-password checks.
6. **`@PreAuthorize("hasRole('ADMIN')")` doesn't stop anyone.** Method security isn't enabled (`@EnableMethodSecurity`), the method is private, or it's called from the same class. Enable it, move the check to a public method on another bean, and add a test that expects `AuthorizationDeniedException`.
7. **An admin endpoint is reachable by normal users.** Look at the rule order: a broad `requestMatchers("/api/**").authenticated()` above `/api/admin/**`. Move specific rules first and add a 403 test for a normal user.
8. **Tokens from the company's identity provider are accepted, but every request fails `hasRole('ADMIN')`.** Roles arrive in a custom claim (for example `roles` or `realm_access.roles`), while the default converter only maps `scope` to `SCOPE_`. Set `authorities-claim-name` and `authority-prefix=ROLE_`, or write a `JwtAuthenticationConverter`.
9. **A service in the test environment accepts production tokens.** Both trust the same issuer and the service doesn't check `aud`. Set `spring.security.oauth2.resourceserver.jwt.audiences` to each environment's audience (or use separate issuers or realms).
10. **Secrets were found in the logs.** A request-logging filter printed headers and bodies, including `Authorization` and passwords. Remove or mask them, rotate the leaked credentials, purge the logs where possible, and add a test or log-scanning rule.
11. **Logged-in users are randomly logged out when the app runs on two instances.** Sessions live in each instance's memory and the load balancer sends requests to either. Fix: sticky sessions as a stopgap, better Spring Session with Redis/JDBC, or stateless JWTs. Prevent: test with two instances before production.
12. **After a password change, the user's other devices stay logged in.** Existing sessions or tokens are not invalidated. Fix: for sessions, expire them via the session registry/Spring Session; for JWTs, short access tokens plus refresh-token revocation (store a token version per user and check it). Prevent: treat "log out everywhere" as a requirement.

## 19. Practice tasks
> **In one line:** the practice set turns today's security mechanics into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** a new guard practising on a model of the building before the first night shift.

The [Day 16 practice set](day-16-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK:
1. Add `nbf` (not before), `aud` and a 60-second clock skew to section 8's verifier, and a `kid` header that selects one of two keys so you can rotate keys without breaking live tokens.
2. Give section 4's chain a second `SecurityFilterChain` for `/actuator/health` that permits everything, and show that only the first matching chain runs.
3. Extend section 6's encoder with `{bcrypt}`-style cost upgrades: when a stored PBKDF2 hash has fewer than 210,000 iterations, rehash on successful login.
4. Turn section 7's URL rules into a start-up validator that warns when a rule can never match because an earlier, broader rule covers it.
5. Add refresh-token rotation to section 8: each refresh token works once; reusing an old one revokes the whole family (a sign it was stolen).

## 20. Quick revision
> **In one line:** filters in front of everything; authentication makes an `Authentication`, authorization judges it; slow salted hashes; short signed tokens checked properly; CSRF for cookies; CORS is a browser rule; check ownership on every record.
>
> **Picture:** the guard's pocket card: badge, door list, key rules, and "check the name on the parcel".

- **Path of a request:** `DelegatingFilterProxy` → `FilterChainProxy` → first matching `SecurityFilterChain` → its filters → `DispatcherServlet`.
- **401 vs 403:** not authenticated (entry point) vs authenticated but refused (access-denied handler), both via `ExceptionTranslationFilter`.
- **Login:** `AuthenticationManager` → `DaoAuthenticationProvider` → `UserDetailsService` + `PasswordEncoder`; one generic error; session id changed.
- **Passwords:** `DelegatingPasswordEncoder` (`{bcrypt}` by default, strength 10), upgrade on login, never fast hashes.
- **Rules:** specific matchers first, `anyRequest()` last; `hasRole("X")` = `ROLE_X`; `@EnableMethodSecurity` + `@PreAuthorize`, proxy rules apply.
- **Objects:** check ownership on every read and write, 404 for others' records.
- **JWT:** header.payload.signature; signed, not encrypted; allowlisted alg, signature, `exp`, `iss`, `aud`; short-lived plus refresh tokens.
- **OAuth 2.0:** code + PKCE for users, client credentials for services; your API is a resource server with `issuer-uri`; scopes become `SCOPE_`.
- **CSRF:** needed when cookies authenticate; Spring checks unsafe methods; `csrf.spa()` for SPAs; never change state on GET.
- **CORS:** exact origins, `http.cors()`, no `*` with credentials; it only governs browsers.
- **Headers:** defaults kept, add a CSP, HTTPS + HSTS.
- **Spring Security 7:** lambda DSL only, `PathPatternRequestMatcher`, MFA with `FactorGrantedAuthority`, `csrf.spa()`.

---

**Next:** [Day 16 practice problems](day-16-practice-problems.md), then [Day 17: Testing Spring Boot](day-17-testing.md): unit tests, `@WebMvcTest`, `@DataJpaTest`, `@SpringBootTest`, Mockito and Testcontainers.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit corrected the claim that `SameSite=Lax` is the default in all modern browsers (MDN: only some browsers do it, with a two-minute exception), and adds a run of the browser's cookie decision plus security-config corners.
>
> **Picture:** a doorman deciding whether your membership card goes in with you: it depends on which door you came from, whether you walked or were carried, and what the card itself says.

**Fixed in this audit:** section 10 said `SameSite=Lax` is "the default in modern browsers when no attribute is set". MDN's `Set-Cookie` reference says *some* browsers use `Lax` by default (Chromium-based ones do; Firefox and Safari did not at the time of writing, check MDN's compatibility table), and that this implicit Lax still sends the cookie on cross-site `POST`s for two minutes after it was set. Always set `SameSite` explicitly; Spring Boot can with `server.servlet.session.cookie.same-site`.

**More corners:**
- **`SameSite=None` requires `Secure`**; browsers reject a `None` cookie sent over plain HTTP.
- **"Same site" is not "same origin":** `app.shop.in` and `api.shop.in` are the same site (same registrable domain), so `SameSite` does nothing between them; CSRF tokens and CORS still matter.
- **Spring Security 6+ defers loading the CSRF token** and uses `XorCsrfTokenRequestAttributeHandler` (BREACH protection), so a SPA that reads the raw cookie value must use the plain handler or the SPA-specific configuration (`csrf.spa()` in Spring Security 7).
- **`permitAll()` is not "skip security":** the filters still run (CORS, CSRF, headers); `web.ignoring()` skips the chain entirely and loses those protections, so Spring logs a warning for it.
- **Rule order matters:** `requestMatchers` are checked top to bottom; put `/admin/**` before a broad `anyRequest().authenticated()`, and end with `anyRequest()`.
- **`hasRole("ADMIN")` checks the authority `ROLE_ADMIN`**; `hasAuthority("ADMIN")` checks exactly `ADMIN`. JWT scopes become `SCOPE_...` authorities.
- **BCrypt only uses the first 72 bytes** of a password; recent Spring Security versions refuse to *create* a hash from more than 72 bytes (`IllegalArgumentException: password cannot be more than 72 bytes`) instead of silently truncating, while checking old hashes still works. Very long passphrases need a different encoder (Argon2 or PBKDF2).

**Internals, run on JDK 21:** the browser's decision whether to attach a cookie, following MDN's rules for each `SameSite` value.

```java
public class SameSiteDecision {                                                 // does the browser send the cookie?
    static String send(String sameSite, boolean crossSite, String method, boolean topLevel, int secondsSinceSet) { // MDN rules
        if (!crossSite) return "yes";                                           // same-site requests always carry it
        switch (sameSite) {                                                     // cross-site cases
            case "Strict": return "no";                                         // never cross-site
            case "None": return "yes (needs Secure)";                           // always, over HTTPS only
            case "Lax": return topLevel && method.equals("GET") ? "yes" : "no"; // only top-level safe navigations
            default:                                                            // attribute missing: implicit Lax in Chromium
                if (topLevel && method.equals("GET")) return "yes";             // same as Lax
                if (topLevel && method.equals("POST") && secondsSinceSet <= 120) return "yes (2-minute exception)"; // Lax-allowing-unsafe
                return "no (Chromium) / yes (no implicit Lax)";                 // browsers differ
        }
    }
    public static void main(String[] args) {                                    // entry point
        Object[][] cases = {{"Lax", true, "POST", true, 600}, {"Lax", true, "GET", true, 600}, {"Lax", true, "GET", false, 600}, // Lax cases
                            {"Strict", true, "GET", true, 600}, {"None", true, "POST", false, 600},                          // Strict and None
                            {"(missing)", true, "POST", true, 60}, {"(missing)", true, "POST", true, 600}, {"Lax", false, "POST", false, 600}}; // implicit Lax
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| SameSite | Cross-site? | Request | Seconds since set | Cookie sent? |"); // header
        System.out.println("|---|---|---|---|---|");                           // separator
        for (Object[] c : cases) {                                              // each case
            String kind = (String) c[2] + ((boolean) c[3] ? " navigation" : " fetch/iframe/img"); // describe the request
            System.out.println("| " + c[0] + " | " + c[1] + " | " + kind + " | " + c[4] + " | " + send((String) c[0], (boolean) c[1], (String) c[2], (boolean) c[3], (int) c[4]) + " |"); // one row
        }
    }
}
```

```text
== DR1
| SameSite | Cross-site? | Request | Seconds since set | Cookie sent? |
|---|---|---|---|---|
| Lax | true | POST navigation | 600 | no |
| Lax | true | GET navigation | 600 | yes |
| Lax | true | GET fetch/iframe/img | 600 | no |
| Strict | true | GET navigation | 600 | no |
| None | true | POST fetch/iframe/img | 600 | yes (needs Secure) |
| (missing) | true | POST navigation | 60 | yes (2-minute exception) |
| (missing) | true | POST navigation | 600 | no (Chromium) / yes (no implicit Lax) |
| Lax | false | POST fetch/iframe/img | 600 | yes |
```

**Dry run 3: the browser's cookie decision** (copied from the output above)

| SameSite | Cross-site? | Request | Seconds since set | Cookie sent? |
|---|---|---|---|---|
| Lax | true | POST navigation | 600 | no |
| Lax | true | GET navigation | 600 | yes |
| Lax | true | GET fetch/iframe/img | 600 | no |
| Strict | true | GET navigation | 600 | no |
| None | true | POST fetch/iframe/img | 600 | yes (needs Secure) |
| (missing) | true | POST navigation | 60 | yes (2-minute exception) |
| (missing) | true | POST navigation | 600 | no (Chromium) / yes (no implicit Lax) |
| Lax | false | POST fetch/iframe/img | 600 | yes |

Reading it: an explicit `Lax` blocks the classic CSRF attack (a cross-site form `POST`) but allows a cross-site link (`GET` navigation), so a state-changing `GET` is still exploitable. A missing attribute behaves differently across browsers and during the first two minutes, which is why CSRF tokens stay on for cookie sessions. `None` sends the cookie everywhere: only use it when you really need cross-site cookies, with CSRF protection.

**More scenarios:**
13. **A security test shows CSRF works against the app in Firefox but not in Chrome.** The session cookie has no `SameSite` attribute; Chrome treats it as Lax, Firefox doesn't. Set `server.servlet.session.cookie.same-site=lax` (or `strict`) and keep CSRF protection on.
14. **After a Spring Security upgrade, users with 100-character passphrases get a 500 when they change their password.** BCrypt only uses 72 bytes, and the newer encoder refuses to hash longer input (existing logins still verify). Use Argon2 or PBKDF2 through `DelegatingPasswordEncoder` for new hashes, upgrading on next login.
