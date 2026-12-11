# Spring Boot Master Revision: the whole track on one page (Days 9–22)

**Goal:** revise every Spring Boot day in one sitting: the rules that decide behaviour, the defaults that cause incidents, the traps interviewers love, and where to go deeper. Each section points to the day note that explains and proves it. Use it the night before an interview, or as the daily page in the [15-day revision plan](revision-plan-15-days.md).

**How this page was checked:** the two programs were run with JDK 21 and their output is shown. Spring snippets are marked `// not run` (Spring isn't installed on this machine). Every rule here is copied from a day note that was verified against the official references, and the corrections made on 4 Dec 2026 (environment-variable names) are already included.

## 1. How to use this page
> **In one line:** read one section, close the page, say its rules out loud, then open the linked day only for what you couldn't explain.
>
> **Picture:** a map of a city you've already walked through: it reminds you where every street goes, without walking it again.

| Area | Sections here | Day notes | Practice |
|---|---|---|---|
| Container and configuration | 3, 4, 5 | [9](../day-09-spring-boot-ioc-di.md), [11](../day-11-spring-boot-config.md), [12](../day-12-beans-and-proxies.md) | day 9, 11, 12 practice sets |
| Web layer and REST | 6, 8 | [10](../day-10-spring-mvc-flow.md), [13](../day-13-validation-and-errors.md), [15](../day-15-rest-best-practices.md) | day 10, 13, 15 practice sets |
| Persistence | 7 | [14](../day-14-jpa-and-transactions.md) | day 14 practice set |
| Security | 9 | [16](../day-16-security.md) | day 16 practice set |
| Testing and observability | 10, 11 | [17](../day-17-testing.md), [18](../day-18-actuator-logging.md) | day 17, 18 practice sets |
| Async, caching, scheduling, events | 12 | [19](../day-19-caching-scheduling-async-events.md) | day 19 practice set |
| Microservices, Kafka, deployment | 13, 14 | [20](../day-20-microservices-messaging.md), [21](../day-21-docker-deploy.md) | day 20, 21 practice sets |
| Production numbers | 15 | [22](../day-22-master-sheet-production-scenarios.md) | day 22 practice set |

Revision tools: [quizzes 2–4](quiz-02.md), [mocks 2–4](mock-02.md), the [scenario bank](spring-boot-scenarios.md), [flashcards](flashcards.md) and [weak spots](weak-spots.md).

## 2. One request through every layer
> **In one line:** a request passes the servlet filters (security first), the `DispatcherServlet`, interceptors, argument resolution and validation, your controller, a transactional proxy and the repository; an exception travels back up to `@RestControllerAdvice`, and the response goes back out through the same filters.
>
> **Picture:** a parcel through an airport: security screening, check-in, the conveyor, the plane, and on the way back the same gates in reverse; a problem anywhere sends it to the lost-luggage desk.

This program walks two requests through simplified versions of those layers and prints each step. The first succeeds; the second fails validation and is turned into a problem-details 400 by the advice.

```java
import java.util.*;                                                             // lists and maps

public class RequestJourney {                                                   // the Spring MVC + Security + transaction path, simplified
    static List<String> trace = new ArrayList<>();                              // what happened, in order
    record Request(String method, String path, String token, Map<String, String> body) { } // an HTTP request
    record Response(int status, String body) { }                                // an HTTP response
    static class ValidationException extends RuntimeException { ValidationException(String m) { super(m); } } // like MethodArgumentNotValidException

    static Response securityFilter(Request r) {                                 // the security filter chain runs first
        trace.add("security filter: token " + (r.token() == null ? "missing" : "valid")); // authentication
        if (r.token() == null) return new Response(401, "unauthenticated");    // stops here: the controller never runs
        Response res = dispatcher(r);                                           // continue down the chain
        trace.add("security filter: response " + res.status() + " passes back out"); // filters see the way out too
        return res;                                                             // back to the client
    }                                                                           // end securityFilter

    static Response dispatcher(Request r) {                                     // the DispatcherServlet
        trace.add("dispatcher: " + r.method() + " " + r.path() + " -> OrderController.create"); // handler mapping
        trace.add("interceptor preHandle");                                     // HandlerInterceptor
        try {                                                                   // exceptions go to the advice
            if (!r.body().containsKey("productId")) throw new ValidationException("productId: must not be null"); // @Valid @RequestBody
            trace.add("argument resolved and validated");                       // Jackson + Bean Validation
            String id = transactional(() -> repositorySave(r.body()));          // the controller calls the service proxy
            trace.add("interceptor postHandle");                                // after the handler, before the body is written
            return new Response(201, "{\"id\":" + id + "}");                    // ResponseEntity.created(...)
        } catch (ValidationException e) {                                       // @RestControllerAdvice
            trace.add("advice: " + e.getMessage() + " -> 400 problem details"); // ProblemDetail
            return new Response(400, "{\"status\":400,\"detail\":\"" + e.getMessage() + "\"}"); // application/problem+json
        } finally { trace.add("interceptor afterCompletion"); }                 // always runs
    }                                                                           // end dispatcher

    interface Work { String run(); }                                            // the service method body
    static String transactional(Work w) {                                       // the @Transactional proxy
        trace.add("tx proxy: begin");                                           // get a connection, begin
        try { String r = w.run(); trace.add("tx proxy: commit"); return r; }   // flush + commit
        catch (RuntimeException e) { trace.add("tx proxy: rollback"); throw e; } // unchecked: roll back
    }                                                                           // end transactional
    static String repositorySave(Map<String, String> body) { trace.add("repository: insert order for product " + body.get("productId")); return "101"; } // SQL

    public static void main(String[] args) {                                    // two requests
        for (Request r : List.of(new Request("POST", "/orders", "jwt", Map.of("productId", "7")), new Request("POST", "/orders", "jwt", Map.of()))) { // good, then invalid
            trace.clear();                                                      // fresh trace per request
            Response res = securityFilter(r);                                   // in through the front door
            trace.forEach(s -> System.out.println("  " + s));                   // the journey
            System.out.println("=> " + res.status() + " " + res.body());        // what the client gets
        }                                                                       // end requests
    }                                                                           // end main
}                                                                               // end class
```

```text
  security filter: token valid
  dispatcher: POST /orders -> OrderController.create
  interceptor preHandle
  argument resolved and validated
  tx proxy: begin
  repository: insert order for product 7
  tx proxy: commit
  interceptor postHandle
  interceptor afterCompletion
  security filter: response 201 passes back out
=> 201 {"id":101}
  security filter: token valid
  dispatcher: POST /orders -> OrderController.create
  interceptor preHandle
  advice: productId: must not be null -> 400 problem details
  interceptor afterCompletion
  security filter: response 400 passes back out
=> 400 {"status":400,"detail":"productId: must not be null"}
```

**Dry run: the invalid request** (no `productId`)

| Step | Layer | What happens | State after |
|---|---|---|---|
| 1 | Security filter | token present: authenticated | request continues |
| 2 | `DispatcherServlet` | `POST /orders` mapped to `OrderController.create` | handler chosen |
| 3 | Interceptor | `preHandle` returns true | continue |
| 4 | Argument resolver | JSON read, `@Valid` fails on `productId` | `ValidationException` thrown |
| 5 | Transaction proxy | **never reached**: no transaction, no SQL | nothing to roll back |
| 6 | `@RestControllerAdvice` | maps the exception to a 400 problem-details body | response built |
| 7 | Interceptor | `afterCompletion` (from `finally`); `postHandle` is skipped on an exception | done |
| 8 | Security filter | sees the 400 on the way out | sent to the client |

## 3. Startup: what `SpringApplication.run` does
> **In one line:** prepare the `Environment` (property sources and profiles), create the context, register your beans and then auto-configurations (whose conditions see your beans), instantiate the singletons, start the web server, run the runners, then publish "ready".
>
> **Picture:** opening a restaurant: read today's notices (config), hire the staff you named, let the agency fill the posts you left empty (auto-configuration), open the doors (web server), then the manager's checklist (runners).

- **Order matters:** your `@Configuration` and component-scanned beans come first; auto-configurations come after and back off with `@ConditionalOnMissingBean`. Defining your own `ObjectMapper` or `DataSource` therefore *replaces* Boot's, with all its customisations ([Day 11](../day-11-spring-boot-config.md)).
- **Scanning:** from the main class's package downwards, by whole package segments: `com.shop` doesn't scan `com.shopping` ([Day 9](../day-09-spring-boot-ioc-di.md)).
- **Failures are good:** a missing required property, a constructor cycle or two candidate beans fail at startup, with a failure-analysis report, rather than at 3 a.m. Read the report; it usually names the fix.
- **Why didn't a bean appear?** Run with `--debug`, or open `/actuator/conditions`, for the conditions evaluation report.

## 4. Configuration: which value wins
> **In one line:** the highest source that has a key wins (command line, then system properties, then environment variables, then files outside the jar, then files inside it); profiles add files where the last active profile wins; environment names are the key upper-cased with dots as `_` and dashes removed.
>
> **Picture:** sticky notes on a printed notice: today's sticky note beats the manager's note, which beats the branch notice, which beats head office's print.

| Rule | Example | Trap |
|---|---|---|
| Source order (highest first) | `--server.port` > `-Dserver.port` > `SERVER_PORT` > `./config/application.properties` > jar files | a forgotten environment variable silently beats your file change |
| Outside beats inside, even profile files | `./config/application.properties` beats the jar's `application-prod.properties` | "but I changed the prod file" |
| Profiles | `active=prod,live`: `live` wins over `prod`; the command line *replaces* the list; `include` comes first | `spring.profiles.active` inside a profile file fails at startup |
| Environment names | `shop.tax-rate` → `SHOP_TAXRATE` (documented); Boot also tries the legacy `SHOP_TAX_RATE` **after** it, and reads lower-case names | with both set, `SHOP_TAXRATE` wins; a dash in a variable name (`SPRING_DATASOURCE-URL`) never binds |
| Typed settings | `@ConfigurationProperties("shop") record ShopProperties(...)` + `@Validated` | `@Value("${shop.taxRate}")` doesn't match a kebab-case file key |
| Units | `Duration` without a unit = milliseconds (`30` = 30 ms) | always write `30s` |
| Lists vs maps | a higher source *replaces* a whole list, but maps merge key by key | one env entry wipes the file's list |

Proof when in doubt: `/actuator/env` (secured) shows every source that has a key and which one won ([Day 11](../day-11-spring-boot-config.md), weak spots #36, #44–46).

## 5. Beans and proxies
> **In one line:** beans are singletons by default, created in dependency order through their constructors, initialised (`@PostConstruct`), then possibly wrapped in a proxy that adds transactions, caching, async or security, and only calls that go **through** the proxy get those features.
>
> **Picture:** a receptionist who logs every visitor coming through the front door but never sees colleagues walking between offices.

| Topic | Rule | Trap |
|---|---|---|
| Lifecycle | constructor → injection → aware → `@PostConstruct` → `afterPropertiesSet` → init method → proxy; shutdown in reverse | `@PostConstruct` runs on the raw object: no transaction there |
| Scopes | singleton (shared, must be stateless), prototype (new per lookup, no destroy callbacks), request/session | a prototype injected into a singleton is created once; a mutable field in a singleton leaks data between users |
| Choosing a candidate | qualifier → single → `@Primary` → single non-`@Fallback` → name match → lowest `@Priority` | two primaries is an error |
| Cycles | constructor cycles always fail; Boot 2.6+ forbids all cycles | fix the design, don't re-enable them |
| Proxy limits | self-invocation, `private`/`final` methods, `new`-created objects, `@PostConstruct` | `@Transactional`, `@Cacheable`, `@Async` silently do nothing |
| `@Configuration` | full mode proxies `@Bean` methods (one instance); `proxyBeanMethods = false` doesn't | calling a `@Bean` method in lite mode creates a second instance |

([Day 9](../day-09-spring-boot-ioc-di.md), [Day 12](../day-12-beans-and-proxies.md), weak spots #35, #37.)

## 6. The web layer: mapping, validation and errors
> **In one line:** the most specific mapping wins, Jackson converts the body by `Content-Type`, `@Valid` checks it, and one `@RestControllerAdvice` turns every failure into the right status with an RFC 9457 problem-details body.
>
> **Picture:** a post-office counter: the right window for your form, a clerk who checks every box, and one desk that explains, politely and in the same format, why a form was refused.

| Situation | Result |
|---|---|
| `@Valid @RequestBody` fails | `MethodArgumentNotValidException` → 400 |
| `@RequestParam @Min(1)` fails (Spring 6.1+) | `HandlerMethodValidationException` → 400 |
| class-level `@Validated` on a controller | `ConstraintViolationException` → **500** unless handled |
| malformed JSON / wrong type | `HttpMessageNotReadableException` / `MethodArgumentTypeMismatchException` → 400 |
| wrong `Content-Type` / `Accept` | 415 / 406 |
| path exists, method doesn't | 405 with an `Allow` header |
| `null` and `""` | every constraint except the `@Not...` family accepts `null`; `@Email` also accepts `""`, so required means `@NotBlank` |

Keep controllers thin and stateless, return DTOs, never leak stack traces, and log unexpected errors with a correlation id ([Day 10](../day-10-spring-mvc-flow.md), [Day 13](../day-13-validation-and-errors.md)).

## 7. Persistence and transactions
> **In one line:** inside a transaction the persistence context tracks managed entities and writes their changes at flush; lazy associations load on access (N+1 if you loop); `@Transactional` rolls back only on unchecked exceptions; `@Version` stops lost updates.
>
> **Picture:** a shop's notebook of today's changes: nothing reaches the ledger until closing time (flush and commit), and a page torn out (rollback) never happened.

| Topic | Rule | Trap |
|---|---|---|
| Entity states | new → managed (`persist`/`find`) → detached (after the context closes) → removed | changing a detached entity changes nothing |
| Dirty checking | a managed entity's changes are written at flush without `save()` | an accidental setter in a transactional method is saved too |
| Flush | before commit, before a JPQL query touching the tables, or on `flush()` | a constraint violation appears at commit, far from the cause |
| Lazy loading | `@OneToMany` lazy, `@ManyToOne` eager by default | N+1 in loops; `LazyInitializationException` outside the transaction |
| Fixes for N+1 | `JOIN FETCH`, `@EntityGraph`, DTO projections, batch fetching | fetch join + paging = in-memory paging |
| Rollback rules | `RuntimeException` and `Error` roll back; checked exceptions **commit** | use `rollbackFor`, or don't throw checked ones |
| Propagation | `REQUIRED` joins (inner failure marks rollback-only, so a caught failure ends in `UnexpectedRollbackException`); `REQUIRES_NEW` suspends | `REQUIRES_NEW` holds a second connection: pool deadlock risk |
| Locking | `@Version` → `OptimisticLockException` (409/412); guarded `UPDATE ... WHERE stock >= ?` | read-then-write in Java loses updates |
| Boundaries | short transactions in the service layer; no remote calls inside | a slow HTTP call inside a transaction exhausts the pool |

([Day 14](../day-14-jpa-and-transactions.md).)

## 8. REST done right
> **In one line:** nouns in URLs, honest status codes, idempotency keys for POST, ETags for caching and lost updates, keyset pagination for deep pages, DTOs for the contract, and PATCH that knows "absent" from "null".
>
> **Picture:** a well-run library: clear shelf labels, a receipt for every loan, and a note on each book saying which edition you're holding.

- **Status codes:** 201 + `Location` for create, 204 for an empty success, 400 malformed, 401 unauthenticated, 403 forbidden, 404 missing, 409 state conflict, 412/428 ETag preconditions, 415/406 media types, 422 for semantic validation if your API uses it, 429 with `Retry-After`, 503 when overloaded.
- **Idempotency:** GET/PUT/DELETE are idempotent; POST and PATCH need an `Idempotency-Key` stored with the first result (and a unique constraint).
- **ETags:** `If-None-Match` → 304; `If-Match` → 412 if stale; require it with 428.
- **Paging:** OFFSET reads and skips rows (slow, shifting pages); keyset uses the full sort key ending in a unique column, `(created, id)`; cap `size`.
- **PATCH:** apply only the keys that were sent (JSON Merge Patch or a tree), or explicit `null` can't clear a field.
- **Versioning:** additive changes first; Spring Framework 7 has built-in API versioning for breaking ones ([Day 15](../day-15-rest-best-practices.md)).

## 9. Security
> **In one line:** a chain of servlet filters authenticates the request and authorizes it by rules checked top to bottom (first match wins), passwords are stored salted and slow, JWTs are signed not encrypted, CSRF matters for cookies, and CORS is a browser rule, not a defence.
>
> **Picture:** a building with a guard at the gate (authentication), a keycard reader on each floor (authorization), and a visitor badge that anyone can read but no one can forge (a signed token).

```java
@Bean SecurityFilterChain api(HttpSecurity http) throws Exception {             // not run: Spring Security
    return http.securityMatcher("/api/**")                                       // not run: this chain handles the API
        .authorizeHttpRequests(a -> a.requestMatchers("/api/public/**").permitAll() // not run: specific rules first
            .requestMatchers("/api/admin/**").hasRole("ADMIN")                   // not run: before the catch-all
            .anyRequest().authenticated())                                       // not run: catch-all last
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))             // not run: verifies signature, exp, nbf
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)) // not run: no session
        .csrf(c -> c.disable())                                                  // not run: fine for bearer tokens only
        .build();                                                                // not run
}                                                                                // not run
```

- **Access control is the top risk:** check ownership (`findByIdAndOwner`, `@PreAuthorize`), not just "logged in".
- **Passwords:** `DelegatingPasswordEncoder` (`{bcrypt}` by default, strength 10); never encrypt or plain-hash them.
- **Tokens:** short-lived access tokens, refresh with rotation; pin the algorithm and key; keep secrets out of the payload.
- **CSRF vs CORS:** CSRF protection for cookie sessions (tokens, `SameSite`); CORS lists the origins that may read responses ([Day 16](../day-16-security.md)).

## 10. Testing
> **In one line:** many fast unit tests with injected fakes and clocks, slices for one layer with real wiring, a few full `@SpringBootTest`s, real infrastructure through Testcontainers, and a context cache you keep warm by sharing configuration.
>
> **Picture:** a car factory testing each part on a bench, each assembly on a rig, and only a few whole cars on the track.

- **Slices:** `@WebMvcTest` (controllers, JSON, validation, security rules), `@DataJpaTest` (repositories, transactional and rolled back), `@JsonTest`, `@RestClientTest`.
- **Context cache:** each distinct configuration, profile, property set or `@MockitoBean` set starts another context; `@DirtiesContext` discards one.
- **Rollback hides bugs:** constraints are only hit at flush, so call `flush()`; nothing after commit runs.
- **Flaky tests:** inject `Clock` and fixed zones, wait for conditions instead of sleeping, seed randomness, set the locale.
- **Quality:** coverage shows what ran; mutation testing shows what the assertions would catch ([Day 17](../day-17-testing.md)).

## 11. Observability
> **In one line:** health groups for Kubernetes, levelled logs with correlation ids, metrics with bounded tags read as rates and percentiles, traces across services, and endpoints that are exposed and secured on purpose.
>
> **Picture:** a car's dashboard (metrics), its trip recorder (logs) and a GPS trail of the journey (traces).

- **Probes:** liveness = the app itself (never the database); readiness = can take traffic now.
- **Logs:** the nearest configured logger wins, by whole segments; MDC is thread-local, so copy it across async hops; JSON logs for machines.
- **Metrics:** counters → `rate()`/`increase()` (resets handled); percentiles from histograms; bounded tags such as URI templates, never ids.
- **Exposure:** only `health` over HTTP by default; secure the rest, or use a separate management port ([Day 18](../day-18-actuator-logging.md)).

## 12. Caching, async, scheduling and events
> **In one line:** each of these is a proxy or a thread pool with defaults that bite: cache keys must contain everything that changes the result, `@Async` needs a bounded executor and context propagation, `@Scheduled` runs on every instance on one thread, and events are synchronous unless you make them otherwise.
>
> **Picture:** a busy kitchen: a fridge of prepared dishes (cache), helpers working in the back (async), a wall clock for timed tasks (scheduling), and a bell that rings for everyone at once (events).

| Feature | Default | What to do |
|---|---|---|
| Cache | simple map: unbounded, no expiry, caches null | Caffeine or Redis with size and TTL; `sync = true` against stampedes; evict after commit |
| `@Async` | 8 core threads, unbounded queue (never grows past 8) | bounded queue, a rejection policy, a `TaskDecorator` for MDC/security context |
| `@Scheduled` | 1 thread; every instance runs it | `fixedDelay` for slow jobs, explicit `zone` for cron, ShedLock or a CronJob |
| Events | synchronous, same transaction | `@TransactionalEventListener(AFTER_COMMIT)`; an outbox when it must not be lost |

([Day 19](../day-19-caching-scheduling-async-events.md).)

## 13. Microservices and Kafka
> **In one line:** every remote call gets a timeout within the caller's deadline, a few jittered retries only when safe, a circuit breaker and a bulkhead; Kafka keeps order per partition (by key), delivers at least once, and needs idempotent consumers and dead-letter topics.
>
> **Picture:** phoning a supplier: you set a time limit, try again a couple of times politely, stop calling for a while if they never answer, and keep a written record so a repeated order isn't shipped twice.

- **Calls:** timeouts below the caller's remaining deadline; retry 2–3 times with backoff and jitter only on timeouts and 503s; one retry layer only; a circuit breaker with a fallback; bulkheads per dependency.
- **Idempotency:** keys plus a unique constraint on every side-effecting call and consumer.
- **Kafka:** `murmur2(key) % partitions`, so adding partitions moves keys; one consumer per partition per group; commit after processing; dead-letter topic after limited retries; outbox for producing reliably.
- **Sagas:** local transactions plus compensations, not distributed locks ([Day 20](../day-20-microservices-messaging.md)).

## 14. Containers and deployment
> **In one line:** a small, layered, non-root image with no secrets inside; the heap sized as a percentage of the container limit; startup, readiness and liveness probes that tell the truth; graceful shutdown that fits the grace period; and rollouts that keep enough pods ready.
>
> **Picture:** moving house with labelled boxes: the heavy furniture goes in first and rarely moves, the daily things go in last, and you don't leave the keys taped to the outside.

- **Image:** multi-stage build, dependencies before code (layered jar), exec-form `ENTRYPOINT`, a non-root `USER`, a pinned tag or digest.
- **Memory:** `-XX:MaxRAMPercentage` (default 25%), headroom for non-heap; exit 137 = killed for memory.
- **Probes:** a `startupProbe` for slow starts; readiness for traffic; liveness for deadlocks only.
- **Shutdown:** SIGTERM → stop accepting, finish in-flight work within `timeout-per-shutdown-phase` (30 s), all inside `terminationGracePeriodSeconds` (30 s); a short `preStop` sleep so endpoints update first.
- **Rollouts:** `maxSurge` rounds up, `maxUnavailable` rounds down; migrations must be backward compatible (expand, then contract) because old and new pods run together ([Day 21](../day-21-docker-deploy.md)).

## 15. The numbers to know
> **In one line:** most incidents are a default nobody chose: 200 Tomcat threads, a pool of 10 with a 30-second wait, an unbounded async queue, 25% heap, a 30-second grace period, and averages that hide the slowest users.
>
> **Picture:** the factory settings on a new phone: fine in the shop, and the first thing to check when it misbehaves at work.

The full table with sources is in [Day 22, section 10](../day-22-master-sheet-production-scenarios.md). This program turns the most important defaults into the limits they imply, with Little's law (`busy = rate × time held`):

```java
public class DefaultLimits {                                                    // what the defaults mean in numbers
    public static void main(String[] args) {                                    // entry point
        int tomcatThreads = 200, hikariPool = 10;                               // Boot's defaults
        double dbHoldSeconds = 0.050, requestSeconds = 0.200;                   // per request: connection held, total time
        System.out.println("max requests/s through a pool of " + hikariPool + " at 50 ms held: " + (int) (hikariPool / dbHoldSeconds)); // k / t
        System.out.println("max requests/s through " + tomcatThreads + " threads at 200 ms each: " + (int) (tomcatThreads / requestSeconds)); // the thread ceiling
        int containerMiB = 1024;                                                // the memory limit
        System.out.println("default heap in a " + containerMiB + " MiB container: " + containerMiB * 25 / 100 + " MiB (MaxRAMPercentage=25)"); // 25%
        double slo = 0.999; int minutesIn30Days = 30 * 24 * 60;                 // a monthly availability SLO
        System.out.println("error budget at 99.9% over 30 days: " + String.format("%.1f", (1 - slo) * minutesIn30Days) + " minutes"); // 1 - SLO
        int shutdownPhase = 30, preStop = 5, grace = 30;                        // seconds
        System.out.println("preStop + shutdown phase = " + (preStop + shutdownPhase) + " s vs grace " + grace + " s: " + (preStop + shutdownPhase > grace ? "SIGKILL before the drain ends" : "fits")); // the shutdown budget
    }                                                                           // end main
}                                                                               // end class
```

```text
max requests/s through a pool of 10 at 50 ms held: 200
max requests/s through 200 threads at 200 ms each: 1000
default heap in a 1024 MiB container: 256 MiB (MaxRAMPercentage=25)
error budget at 99.9% over 30 days: 43.2 minutes
preStop + shutdown phase = 35 s vs grace 30 s: SIGKILL before the drain ends
```

The pool, not the 200 threads, is the first ceiling for anything that touches the database; and a 5-second `preStop` plus the default 30-second shutdown phase doesn't fit the default 30-second grace period in the worst case (the phase timeout is a maximum), so raise `terminationGracePeriodSeconds` (to 45, say) whenever you add a `preStop`.

## 16. The traps that cost the most
> **In one line:** a dozen mistakes cause most Spring Boot incidents and most failed interview answers; know each one's symptom and fix.
>
> **Picture:** the potholes on your daily road: you stop hitting them once you know exactly where they are.

| Trap | Symptom | Fix | Where |
|---|---|---|---|
| Self-invocation | `@Transactional`/`@Cacheable`/`@Async` ignored | call through another bean | [12](../day-12-beans-and-proxies.md), weak spot #35 |
| Checked exception in a transaction | partial data committed | `rollbackFor`, or unchecked exceptions | [14](../day-14-jpa-and-transactions.md) |
| State in a singleton | users see each other's data | locals, immutable beans | [9](../day-09-spring-boot-ioc-di.md) |
| N+1 / open-in-view | slow pages, many queries | fetch per use case, OSIV off | [14](../day-14-jpa-and-transactions.md) |
| Remote call inside a transaction | pool exhausted when a dependency slows | call outside, then update | [22](../day-22-master-sheet-production-scenarios.md) |
| Missing timeouts / retry storms | cascading outage | deadlines, jittered capped retries, breakers | [20](../day-20-microservices-messaging.md) |
| Unbounded queues and caches | OOM after hours | bounds, TTLs, rejection policies | [19](../day-19-caching-scheduling-async-events.md) |
| Leftover environment variable | config change ignored | `/actuator/env`, one spelling | [11](../day-11-spring-boot-config.md), weak spot #36 |
| Database in liveness | every pod restarts at once | liveness = the app only | [18](../day-18-actuator-logging.md) |
| Heap = container limit | exit 137 without an OOM error | `MaxRAMPercentage` with headroom | [21](../day-21-docker-deploy.md) |
| `@Scheduled` on every pod | jobs run N times | ShedLock or a CronJob, plus idempotency | [19](../day-19-caching-scheduling-async-events.md) |
| Alerting on averages | pages too late, or for blips | percentiles and burn rates | [22](../day-22-master-sheet-production-scenarios.md) |

## 17. Every-corner checklist (before you say "done")
> **In one line:** run through these before shipping a Spring Boot feature or ending an interview design answer.
>
> **Picture:** a pilot's pre-flight walk around the plane: the same short list every time, however experienced the pilot.

- [ ] Inputs validated (`@Valid`, sizes capped), errors as problem details, no internals leaked.
- [ ] Ownership checked on every resource id; secrets outside the image and the repository.
- [ ] Transactions short, in the service layer, no remote calls inside; rollback rules right for checked exceptions.
- [ ] No N+1 (SQL counted in a test); paging capped; indexes for the queries.
- [ ] Concurrent edits handled (`@Version`/ETag or guarded updates); POST retries safe (idempotency key).
- [ ] Every remote call has a timeout, limited retries with jitter, a breaker and a fallback.
- [ ] Caches bounded with TTLs and keys that include everything relevant; executors bounded.
- [ ] Logs with correlation ids; metrics with bounded tags; an alert on an SLO, not an average.
- [ ] Probes honest; graceful shutdown inside the grace period; heap leaves headroom; migrations backward compatible.
- [ ] Tests: unit for rules, a slice per layer, one end-to-end flow, with time and randomness controlled.

## 18. Interview questions with answers
> **In one line:** fifteen questions that cover the track; answer each in under a minute, then check.
>
> **Picture:** the warm-up laps before a race: short, fast, and showing whether the engine is ready.

1. **What does auto-configuration do?** Registers beans for what's on the classpath, guarded by conditions, after your own beans, so yours win (`@ConditionalOnMissingBean`).
2. **Why constructor injection?** Required dependencies are explicit, fields can be `final`, tests need no Spring, and cycles fail fast.
3. **How does `@Transactional` work?** A proxy begins a transaction, calls the method, then commits, or rolls back on unchecked exceptions; only calls through the proxy are covered.
4. **REQUIRED vs REQUIRES_NEW?** Join the current transaction vs suspend it and run your own.
5. **What causes `LazyInitializationException`?** Touching a lazy association after the persistence context closed; fetch what the use case needs inside the transaction.
6. **How do you stop lost updates?** `@Version` (optimistic) with 409/412, a guarded `UPDATE`, or `SELECT ... FOR UPDATE` for short critical sections.
7. **How do you make POST safe to retry?** An `Idempotency-Key` stored with a unique constraint; replay the stored response.
8. **401 vs 403?** Not authenticated vs authenticated but not allowed.
9. **How is a JWT verified?** Recompute the signature with the expected algorithm and key, then check `exp`, `nbf`, the issuer and the audience.
10. **Liveness vs readiness?** Restart me vs don't send me traffic right now.
11. **Why are averages misleading?** They hide the tail; use p95/p99 from histograms.
12. **How do you avoid a cache stampede?** `sync = true`, TTL jitter, early refresh.
13. **What does at-least-once delivery mean for a consumer?** Duplicates will happen, so processing must be idempotent.
14. **How do you size a connection pool?** Little's law from the measured hold time and peak rate, plus headroom, within what the database can handle.
15. **What happens on SIGTERM in Kubernetes?** The pod leaves the endpoints, `preStop` runs, Boot drains in-flight requests, then SIGKILL comes after the grace period.

## 19. Scenario-based questions
> **In one line:** twelve production situations across the whole track; say the first evidence you'd check, the cause and the fix, then compare with the [scenario bank](spring-boot-scenarios.md), which has 130 more.
>
> **Picture:** a fire drill: you practise the exits before there's smoke.

1. **A config change has no effect in production.** Evidence: `/actuator/env`. Cause: a higher source (often an environment variable, or the legacy and documented spellings both set). Fix: remove it; keep one source per key.
2. **A new endpoint returns 404.** Evidence: the mappings at startup. Cause: a controller outside the scanned package, or a missing class-level prefix. Fix: move it; add a MockMvc test for the real URL.
3. **Users see each other's carts.** Evidence: a mutable field in a singleton. Fix: locals or request scope; a concurrent test.
4. **An order is saved even though payment threw.** Evidence: a checked exception and `@Transactional`. Fix: `rollbackFor`, or charge before writing.
5. **An order list page makes 101 queries.** Evidence: SQL logs or statistics. Cause: N+1 on a lazy collection. Fix: a fetch join or DTO projection, with paging on ids.
6. **Two agents' edits overwrite each other.** Cause: no versioning. Fix: `@Version`, ETags with `If-Match`, and 409/412.
7. **Admins' pages are reachable by every user.** Evidence: the rule order. Cause: a catch-all before `/admin/**`. Fix: specific rules first, `anyRequest()` last; a security slice test.
8. **The test suite got 3× slower.** Evidence: the number of contexts started. Cause: new `@MockitoBean` combinations. Fix: shared base classes.
9. **Async logs lost their request id.** Cause: MDC is thread-local. Fix: a `TaskDecorator` or context propagation.
10. **A slow payment provider takes checkout down.** Evidence: connection held time and pending connections. Cause: the remote call inside the transaction, and no timeout. Fix: a timeout plus a breaker now; move the call outside the transaction.
11. **Invoices are emailed twice every night.** Cause: `@Scheduled` on every pod. Fix: ShedLock or a CronJob, plus an idempotent "sent" flag.
12. **Pods restart in a loop during a database incident.** Evidence: liveness failures with the `db` indicator down. Cause: the database in the liveness group. Fix: liveness on the app only; the database in readiness at most.

## 20. Practice tasks and quick revision
> **In one line:** five tasks that make you use the rules, and a ten-line summary to reread before any interview.
>
> **Picture:** a musician's scales before a concert: a few minutes that keep the fingers honest.

**Practice tasks**
1. Change `RequestJourney` so the repository throws a runtime exception; predict the trace (rollback, then the advice mapping to 500), then run it.
2. Add a second filter (logging) before security and a 403 case for a non-admin; check the order of trace lines.
3. Change `DefaultLimits` to a hold time of 20 ms and a pool of 20; explain which ceiling now comes first.
4. Take any five rows from section 16 and find the matching scenario in the [scenario bank](spring-boot-scenarios.md); retell each in under a minute.
5. Do [quiz 3](quiz-03.md) and [quiz 4](quiz-04.md) closed-book, then add every miss to the [weak spots](weak-spots.md) or [flashcards](flashcards.md).

**Quick revision**
- Highest property source wins; env names drop dashes (legacy `_` form is a fallback); outside the jar beats inside.
- Your beans first, auto-configuration backs off; scanning follows package segments.
- Proxies add transactions, caching, async and security, but only for calls that come through them.
- Unchecked exceptions roll back, checked ones commit; `REQUIRED` joins, `REQUIRES_NEW` suspends.
- Managed entities are saved at flush; lazy loading in loops is N+1; `@Version` stops lost updates.
- Validation: `@NotBlank` for required strings; one advice; problem details; no leaks.
- REST: honest status codes, idempotency keys, ETags, keyset paging, DTOs.
- Security: first matching rule wins; check ownership; signed is not encrypted; CSRF for cookies.
- Production: timeouts, jittered retries, breakers, bounded pools and queues, percentiles, burn rates.
- Kubernetes: honest probes, heap as a percentage, graceful shutdown inside the grace period.
