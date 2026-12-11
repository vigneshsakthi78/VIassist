# Backend Day 18: Actuator, logging and metrics (health checks, liveness and readiness, endpoint security, SLF4J and Logback, MDC and correlation IDs, structured logs, Micrometer, percentiles, Prometheus, tracing)

**Goal:**
- Make a running service **observable**: know whether it is up (health), what it is doing (logs), how well it is doing it (metrics), and where time goes inside one request (traces).
- Use Spring Boot Actuator safely: what is exposed by default, how health is calculated and mapped to HTTP status codes, and why liveness and readiness are different questions.
- Log like a professional: SLF4J levels and parameterised messages, logger hierarchy, log groups, rotation, correlation IDs in the MDC (and why they vanish on other threads), and JSON logs.
- Record and read metrics correctly: counters, gauges, timers, tags and cardinality, percentiles vs averages, Prometheus `rate()`, sampling.

**How this was verified, honestly:**
- **Spring Boot, Micrometer, Logback and Prometheus are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework`, `io.micrometer` or `org.slf4j` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Boot 4 reference ("Production-ready Features": endpoints, monitoring, metrics, observability, tracing, loggers; "Logging"), read on 4 Dec 2026. The default order of health statuses was checked in Spring Boot's source (`Status.DEFAULT_ORDER`).
- What *was* run with JDK 21 (11 programs; the Spring snippets are marked not run): a miniature actuator serving `/actuator/health` over a real HTTP server bound to 127.0.0.1 on a free port, a health aggregator with status-to-HTTP mapping, an availability state machine for probes, an exposure and access resolver, a logger hierarchy with levels and groups, a size-based rolling log file in a temporary folder, an MDC built on `ThreadLocal` that loses its correlation ID on a thread pool (and the fix), a JSON log encoder, a tiny metrics registry with tags and percentiles, and Prometheus text output with `rate()` across a counter reset. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** observability means you can answer "is it working, and if not, why?" from the outside, using four signals: health checks, logs, metrics and traces.
>
> **Picture:** a hospital patient: a nurse checks "alive and able to take visitors?" (health), the chart records what happened and when (logs), monitors show heart rate and blood pressure over time (metrics), and a test follows one dose of medicine through the body (a trace).

When a service runs on a server you can't see, you need it to report on itself:
- **Health checks** answer a yes/no question many times a minute: "should traffic be sent here?" and "should this process be restarted?". Load balancers and Kubernetes ask them.
- **Logs** are timestamped text (or JSON) lines describing events: "order 42 created", "payment gateway timed out". They explain *one* event in detail.
- **Metrics** are numbers aggregated over time: requests per second, error rate, 99th-percentile latency, free connections in the pool. They are cheap to keep for months and drive dashboards and alerts.
- **Traces** follow *one request* across threads and services, showing how long each step (span) took, so you can see where the 2 seconds went.

**Spring Boot Actuator** adds production endpoints (`/actuator/health`, `/actuator/metrics`, `/actuator/loggers`, `/actuator/prometheus`...) and wires **Micrometer** (metrics and observations) and logging together, so most of this needs configuration rather than code.

## 2. Key definitions
> **In one line:** the vocabulary of operations; interviewers expect precise answers, especially for liveness vs readiness and percentiles.
>
> **Picture:** the instrument panel of a car: each gauge has one job, and confusing the fuel gauge with the temperature gauge ends badly.

| Term | Meaning |
|---|---|
| **Actuator** | Spring Boot module (`spring-boot-starter-actuator`) that adds monitoring and management endpoints under `/actuator` |
| **Endpoint** | One actuator feature with an id: `health`, `info`, `metrics`, `loggers`, `env`, `beans`, `mappings`, `threaddump`, `heapdump`, `prometheus`, `shutdown`... |
| **Exposed vs accessible** | Exposed = reachable over HTTP or JMX (`management.endpoints.web.exposure.include`); access = whether the endpoint exists and which operations are allowed (`management.endpoint.<id>.access`: `none`, `read-only`, `unrestricted`) |
| **HealthIndicator** | A bean that returns `Health.up()` / `Health.down()` with details; Boot adds ones for the database, disk space, Redis, RabbitMQ and more |
| **Status aggregation** | Combining several statuses into one; by default the worst wins in the order DOWN, OUT_OF_SERVICE, UP, UNKNOWN |
| **Liveness** | "Is the process healthy, or should it be restarted?" Must not depend on external systems |
| **Readiness** | "Can it take traffic right now?" False during startup, warm-up and graceful shutdown |
| **SLF4J** | The logging *facade* (API) your code calls: `log.info("Order {} created", id)` |
| **Logback** | The logging *implementation* Spring Boot uses by default: appenders, patterns, rotation |
| **Log level** | TRACE < DEBUG < INFO < WARN < ERROR; a logger prints events at or above its effective level |
| **MDC** | Mapped Diagnostic Context: per-thread key-value pairs (such as `traceId`) added to every log line on that thread |
| **Correlation ID / trace ID** | An id shared by all log lines and spans of one request, across services |
| **Structured logging** | Logs written as JSON objects (ECS, GELF, Logstash formats in Boot) so tools can search fields |
| **Micrometer** | The metrics facade ("SLF4J for metrics"): `Counter`, `Gauge`, `Timer`, `DistributionSummary`, exported to Prometheus, Datadog, OTLP... |
| **Tag (dimension)** | A key-value label on a metric (`uri=/orders`, `status=200`); each distinct combination is a separate time series |
| **Cardinality** | The number of distinct tag combinations; unbounded values (user ids, raw URLs) explode memory and cost |
| **Percentile (p99)** | The value below which 99% of observations fall; shows tail latency that averages hide |
| **Span / trace** | A span is one timed operation; a trace is the tree of spans for one request |
| **Sampling** | Recording only a fraction of traces (Boot's default probability is 0.1, i.e. 10%) |
| **SLI / SLO** | Service-level indicator (a measured number, such as the share of requests under 300 ms) and objective (its target, such as 99.9%) |

## 3. Observability in a real Spring Boot 4 project (not run)
> **In one line:** add the actuator starter, expose only what you need, secure the rest, write health indicators for what really matters, and record business metrics through the injected `MeterRegistry`.
>
> **Picture:** fitting a new car with a dashboard: the factory gauges come with the kit, you add a gauge for the trailer you tow, and you lock the bonnet.

```xml
<!-- not run: pom.xml dependencies -->
<dependency>                                                              <!-- health, info, metrics, loggers, ... endpoints -->
    <groupId>org.springframework.boot</groupId>                           <!-- Boot's own group -->
    <artifactId>spring-boot-starter-actuator</artifactId>                 <!-- the actuator starter -->
</dependency>
<dependency>                                                              <!-- /actuator/prometheus for scraping -->
    <groupId>io.micrometer</groupId>                                      <!-- Micrometer's group -->
    <artifactId>micrometer-registry-prometheus</artifactId>               <!-- Prometheus registry -->
</dependency>
<dependency>                                                              <!-- tracing: Micrometer Tracing + OpenTelemetry + OTLP export -->
    <groupId>org.springframework.boot</groupId>                           <!-- Boot's own group -->
    <artifactId>spring-boot-starter-opentelemetry</artifactId>            <!-- the OpenTelemetry starter -->
</dependency>
```

```yaml
# not run: application.yaml
spring:
  application:
    name: orders                                  # shows in every log line and as a metrics tag source
management:
  endpoints:
    web:
      exposure:
        include: "health,info,metrics,prometheus"  # only health is exposed by default; quote "*" in YAML
  endpoint:
    health:
      show-details: when-authorized               # never (default), when-authorized, always
      probes:
        add-additional-paths: true                # /livez and /readyz on the main port
      group:
        readiness:
          include: "readinessState,db"            # traffic only when the database answers too
  metrics:
    tags:
      region: ap-south-1                          # a common tag on every meter
    distribution:
      percentiles-histogram:
        http.server.requests: true                # histogram buckets so Prometheus can compute p99
  tracing:
    sampling:
      probability: 0.1                            # 10% of requests traced (the default)
  info:
    java:
      enabled: true                               # java, os, process and env contributors are off by default
logging:
  level:
    root: info                                    # INFO and above everywhere
    com.example.orders: debug                     # more detail for our own code
    sql: warn                                     # predefined group: org.springframework.jdbc.core, org.hibernate.SQL
  structured:
    format:
      console: ecs                                # JSON logs (ecs, gelf or logstash)
```

```java
// not run: a health indicator, a business metric and a security chain for the actuator
import io.micrometer.core.instrument.Counter;                                   // a count that only goes up
import io.micrometer.core.instrument.MeterRegistry;                             // the Spring-managed registry
import io.micrometer.core.instrument.Timer;                                     // counts and times events
import org.springframework.boot.health.contributor.Health;                      // Boot 4 package for health types
import org.springframework.boot.health.contributor.HealthIndicator;             // one health check
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest; // matchers for actuator URLs
import org.springframework.context.annotation.Bean;                             // bean factory methods
import org.springframework.context.annotation.Configuration;                    // configuration class
import org.springframework.security.config.annotation.web.builders.HttpSecurity; // security DSL
import org.springframework.security.web.SecurityFilterChain;                    // one filter chain
import org.springframework.stereotype.Component;                                // component scanning
import org.springframework.stereotype.Service;                                  // service stereotype
import org.slf4j.Logger;                                                        // the SLF4J API
import org.slf4j.LoggerFactory;                                                 // creates loggers

@Component                                                                      // id "paymentGateway" (suffix HealthIndicator dropped)
class PaymentGatewayHealthIndicator implements HealthIndicator {                // reported under /actuator/health
    private final PaymentClient client;                                         // our client for the gateway
    PaymentGatewayHealthIndicator(PaymentClient client) { this.client = client; } // constructor injection
    @Override public Health health() {                                          // called on each health request
        long ms = client.pingMillis();                                          // a cheap, time-limited check
        return ms < 500 ? Health.up().withDetail("latencyMs", ms).build()       // healthy
                        : Health.down().withDetail("latencyMs", ms).build();    // slow counts as down
    }                                                                           // end health
}                                                                               // end class

@Service                                                                        // business code with a metric
class OrderService {                                                            // creates orders
    private static final Logger log = LoggerFactory.getLogger(OrderService.class); // one logger per class
    private final Counter created;                                              // orders created
    private final Timer checkout;                                               // checkout duration
    OrderService(MeterRegistry registry) {                                      // inject the registry, never use static Metrics
        this.created = Counter.builder("orders.created").tag("channel", "web").register(registry); // bounded tag values only
        this.checkout = Timer.builder("orders.checkout").publishPercentileHistogram().register(registry); // histogram for p99
    }                                                                           // end constructor
    Order place(Cart cart) {                                                    // one checkout
        return checkout.record(() -> {                                          // time the whole block
            Order o = save(cart);                                               // the real work
            created.increment();                                                // count it
            log.info("Order {} created for {} items", o.id(), cart.size());     // parameterised: no string building if INFO is off
            return o;                                                           // result
        });                                                                     // end record
    }                                                                           // end place
}                                                                               // end class

@Configuration                                                                  // security for actuator URLs only
class ActuatorSecurity {                                                        // a separate chain
    @Bean SecurityFilterChain actuatorChain(HttpSecurity http) throws Exception { // matched first for /actuator/**
        http.securityMatcher(EndpointRequest.toAnyEndpoint())                   // only actuator endpoints
            .authorizeHttpRequests(a -> a                                       // rules
                .requestMatchers(EndpointRequest.to("health", "info")).permitAll() // probes and info are public
                .anyRequest().hasRole("OPS"))                                   // everything else needs ops staff
            .httpBasic(b -> {});                                                // simple auth for tools
        return http.build();                                                    // the chain
    }                                                                           // end actuatorChain
}                                                                               // end class
```

What each piece does:
- **Exposure:** by default only `health` is exposed over HTTP (and JMX). Every endpoint you add to `include` is a possible information leak: `env` and `configprops` show configuration (values are masked as `******` by default), `heapdump` contains every secret in memory.
- **Security:** if Spring Security is present and you define no `SecurityFilterChain`, Boot secures every actuator endpoint except `/health`. Once you define your own chain, Boot backs off and the rules are yours, which is why the example has a dedicated chain matched by `EndpointRequest`.
- **Health details** are hidden by default (`show-details: never`), because a public response like `{"db": {"status": "DOWN", "error": "Connection refused: db-prod-1:5432"}}` helps attackers.
- **Metrics** come for free for HTTP requests (`http.server.requests`), the JVM (`jvm.memory.used`, `jvm.gc.pause`, threads), the connection pool (`hikaricp.connections.active`), and more. Business metrics like `orders.created` you add yourself.

## 4. How it works inside: an actuator in 80 lines
> **In one line:** an actuator endpoint is just a handler under `/actuator/<id>` that is registered only if the endpoint is exposed, and `/health` asks every health indicator, keeps the worst status and turns it into 200 or 503.
>
> **Picture:** a reception desk that phones every department ("are you OK?"), writes the worst answer on a whiteboard at the door, and keeps the staff-only rooms locked unless they're on the visitors' list.

The program starts a real HTTP server on 127.0.0.1 with port 0 (the operating system picks a free port), registers the exposed endpoints, calls them with `java.net.http.HttpClient`, and stops the server in `finally`.

```java
import com.sun.net.httpserver.HttpServer;                                       // the JDK's small HTTP server
import java.net.InetSocketAddress;                                              // bind address
import java.net.URI;                                                            // request URLs
import java.net.http.*;                                                         // HttpClient, HttpRequest, HttpResponse
import java.nio.charset.StandardCharsets;                                       // UTF-8 bodies
import java.util.*;                                                             // collections
import java.util.function.Supplier;                                             // a health check is a supplier of a status

public class MiniActuator {                                                     // health, exposure and status codes, for real over HTTP
    static final List<String> ORDER = List.of("DOWN", "OUT_OF_SERVICE", "UP", "UNKNOWN"); // Status.DEFAULT_ORDER: worst first
    static final Map<String, Supplier<String>> indicators = new LinkedHashMap<>(); // id -> check (like HealthIndicator beans)
    static boolean dbUp = true;                                                 // a switch to simulate the database failing

    static String aggregate(Collection<String> statuses) {                      // like SimpleStatusAggregator
        return statuses.stream().filter(ORDER::contains)                        // ignore unknown codes
                .min(Comparator.comparingInt(ORDER::indexOf)).orElse("UNKNOWN"); // the worst known status, or UNKNOWN
    }                                                                           // end aggregate

    static int httpStatus(String status) {                                      // the default HttpCodeStatusMapper
        return status.equals("DOWN") || status.equals("OUT_OF_SERVICE") ? 503 : 200; // only these two give 503
    }                                                                           // end httpStatus

    static void reply(com.sun.net.httpserver.HttpExchange ex, int code, String body) throws java.io.IOException { // write a JSON response
        byte[] b = body.getBytes(StandardCharsets.UTF_8);                       // encode
        ex.getResponseHeaders().add("Content-Type", "application/json");        // JSON
        ex.sendResponseHeaders(code, b.length);                                 // status line and length
        try (var os = ex.getResponseBody()) { os.write(b); }                    // body, then close the exchange
    }                                                                           // end reply

    public static void main(String[] args) throws Exception {                   // entry point
        indicators.put("db", () -> dbUp ? "UP" : "DOWN");                       // DataSourceHealthIndicator stand-in
        indicators.put("diskSpace", () -> "UP");                                // DiskSpaceHealthIndicator stand-in
        indicators.put("ping", () -> "UP");                                     // PingHealthIndicator stand-in
        Set<String> include = Set.of("health", "info");                         // management.endpoints.web.exposure.include
        Map<String, String> all = Map.of("health", "", "info", "{\"app\":\"orders\"}", "env", "{\"secret\":\"...\"}"); // endpoints that exist
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // localhost only, free port
        for (String id : new TreeSet<>(all.keySet())) {                         // register endpoints in a fixed order
            if (!include.contains(id)) continue;                                // not exposed: no mapping at all, so 404
            server.createContext("/actuator/" + id, ex -> {                     // one handler per exposed endpoint
                if (!id.equals("health")) { reply(ex, 200, all.get(id)); return; } // simple endpoints return their JSON
                Map<String, String> s = new LinkedHashMap<>();                  // component statuses
                indicators.forEach((k, v) -> s.put(k, v.get()));                // ask every indicator, every request
                String overall = aggregate(s.values());                         // worst status wins
                reply(ex, httpStatus(overall), "{\"status\":\"" + overall + "\",\"components\":" + s + "}"); // body and code
            });                                                                 // end handler
        }                                                                       // end registration
        server.start();                                                         // begin accepting connections
        HttpClient client = HttpClient.newHttpClient();                         // the "load balancer"
        String base = "http://127.0.0.1:" + server.getAddress().getPort();      // the chosen port (not printed: it changes)
        try {                                                                   // always stop the server
            for (String path : List.of("/actuator/health", "/actuator/info", "/actuator/env")) { // three requests
                HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()); // GET
                System.out.println("GET " + path + " -> " + r.statusCode() + (r.statusCode() == 404 ? "" : " " + r.body())); // show code and body
            }                                                                   // end requests
            dbUp = false;                                                       // the database goes away
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(base + "/actuator/health")).build(), HttpResponse.BodyHandlers.ofString()); // ask again
            System.out.println("db down: GET /actuator/health -> " + r.statusCode() + " " + r.body()); // 503 now
            System.out.println("aggregate([UP, UNKNOWN]) = " + aggregate(List.of("UP", "UNKNOWN")) + ", aggregate([FATAL]) = " + aggregate(List.of("FATAL"))); // edge cases
        } finally {                                                             // clean shutdown
            server.stop(0);                                                     // close the port immediately
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```

```text
GET /actuator/health -> 200 {"status":"UP","components":{db=UP, diskSpace=UP, ping=UP}}
GET /actuator/info -> 200 {"app":"orders"}
GET /actuator/env -> 404
db down: GET /actuator/health -> 503 {"status":"DOWN","components":{db=DOWN, diskSpace=UP, ping=UP}}
aggregate([UP, UNKNOWN]) = UP, aggregate([FATAL]) = UNKNOWN
```

**Dry run** of the request after the database goes down:

| Step | What happens | State |
|---|---|---|
| 1 | `GET /actuator/health` reaches the `health` handler | handler exists because `health` is in `include` |
| 2 | ask `db` | `DOWN` (dbUp is false) |
| 3 | ask `diskSpace`, `ping` | `UP`, `UP` |
| 4 | aggregate `[DOWN, UP, UP]` | positions in the order list: 0, 2, 2 → minimum 0 → `DOWN` |
| 5 | map `DOWN` to HTTP | 503 Service Unavailable |
| 6 | the load balancer sees 503 | stops sending traffic to this instance |

Three lessons hide here:
- **Not exposed means not there.** `/actuator/env` returned 404 because no handler was registered, not 403. That's why exposure is the first line of defence.
- **One failing dependency makes the whole health DOWN.** If a non-essential dependency (a recommendations service) is a health indicator, its outage takes your instance out of the load balancer. Decide what belongs in which health group (section 5).
- **Unknown status codes are ignored.** The aggregator ignores a status that is not in its order list: a custom `FATAL` alone gives `UNKNOWN`, and next to `UP` indicators the result is `UP` (HTTP 200 either way!) until you add it to `management.endpoint.health.status.order` and map it with `management.endpoint.health.status.http-mapping.fatal=503`.

## 5. Health groups, liveness and readiness
> **In one line:** liveness asks "restart me?" and must only reflect the process itself; readiness asks "send me traffic?" and may include dependencies this instance needs; mixing them up turns a database outage into a restart storm.
>
> **Picture:** a shop assistant: "alive" means not fainted (call an ambulance if not); "ready" means at the till with the card machine working (send customers elsewhere if not). A broken card machine is no reason to call an ambulance.

Spring Boot keeps an internal **availability state** and exposes it as two health groups, `/actuator/health/liveness` and `/actuator/health/readiness` (also `/livez` and `/readyz` on the main port with `management.endpoint.health.probes.add-additional-paths=true`). Kubernetes uses them like this:
- **livenessProbe fails** → Kubernetes **restarts** the container.
- **readinessProbe fails** → Kubernetes **stops routing traffic** to it, without restarting.
- **startupProbe** (optional) gives a slow-starting app time before liveness checks begin.

The program walks an application through its lifecycle, as the Boot reference describes it, and shows what each probe returns, with the database included in readiness only.

```java
import java.util.*;                                                             // collections

public class Probes {                                                           // availability states and probe answers
    enum Liveness { CORRECT, BROKEN }                                           // LivenessState
    enum Readiness { ACCEPTING_TRAFFIC, REFUSING_TRAFFIC }                      // ReadinessState
    static Liveness live = Liveness.BROKEN;                                     // before the context is refreshed
    static Readiness ready = Readiness.REFUSING_TRAFFIC;                        // not ready yet
    static boolean db = true;                                                   // external dependency

    static String probe(String group) {                                         // what the HTTP probe answers
        boolean ok = group.equals("liveness") ? live == Liveness.CORRECT        // liveness: only the process's own state
                : ready == Readiness.ACCEPTING_TRAFFIC && db;                   // readiness group: readinessState + db
        return (ok ? "200 UP" : "503 " + (group.equals("liveness") ? "DOWN" : "OUT_OF_SERVICE")); // REFUSING_TRAFFIC maps to OUT_OF_SERVICE
    }                                                                           // end probe

    static void phase(String name) {                                            // print one row
        System.out.printf("%-22s live=%-8s ready=%-18s liveness=%-7s readiness=%s%n", name, live, ready, probe("liveness"), probe("readiness")); // the row
    }                                                                           // end phase

    public static void main(String[] args) {                                    // entry point
        phase("starting");                                                      // server not started; in reality no HTTP answer at all yet
        live = Liveness.CORRECT; phase("context refreshed");                    // ApplicationStartedEvent: alive, still warming up
        ready = Readiness.ACCEPTING_TRAFFIC; phase("runners finished");         // ApplicationReadyEvent: take traffic
        db = false; phase("database down");                                     // readiness fails, liveness stays UP: no restart
        db = true; phase("database back");                                      // traffic returns by itself
        ready = Readiness.REFUSING_TRAFFIC; phase("graceful shutdown");         // stop new traffic, finish in-flight requests
        live = Liveness.BROKEN; phase("unrecoverable error");                   // e.g. app publishes LivenessState.BROKEN: restart me
    }                                                                           // end main
}                                                                               // end class
```

```text
starting               live=BROKEN   ready=REFUSING_TRAFFIC   liveness=503 DOWN readiness=503 OUT_OF_SERVICE
context refreshed      live=CORRECT  ready=REFUSING_TRAFFIC   liveness=200 UP  readiness=503 OUT_OF_SERVICE
runners finished       live=CORRECT  ready=ACCEPTING_TRAFFIC  liveness=200 UP  readiness=200 UP
database down          live=CORRECT  ready=ACCEPTING_TRAFFIC  liveness=200 UP  readiness=503 OUT_OF_SERVICE
database back          live=CORRECT  ready=ACCEPTING_TRAFFIC  liveness=200 UP  readiness=200 UP
graceful shutdown      live=CORRECT  ready=REFUSING_TRAFFIC   liveness=200 UP  readiness=503 OUT_OF_SERVICE
unrecoverable error    live=BROKEN   ready=REFUSING_TRAFFIC   liveness=503 DOWN readiness=503 OUT_OF_SERVICE
```

What to take from it:
- **Never put the database in the liveness group.** If the shared database goes down and liveness fails, Kubernetes restarts *every* instance, again and again, and they all hammer the database when it comes back. The Boot reference says it plainly: the liveness probe should not depend on health checks for external systems.
- **Readiness and shared dependencies are a judgement call.** Boot adds no external checks to readiness by default. If *all* instances share one database, failing readiness on all of them removes the whole service (clients get connection refused or 503 from the load balancer); sometimes it's better to stay ready and return clear errors.
- **Your code can change the state:** publish `AvailabilityChangeEvent.publish(context, LivenessState.BROKEN)` when the app is in an unrecoverable state (a corrupted cache), or `ReadinessState.REFUSING_TRAFFIC` while a long batch hogs resources.
- **Health groups** are reusable: `management.endpoint.health.group.custom.include=db,redis` gives `/actuator/health/custom`, with its own `show-details`, roles and status mapping. Startup fails if a group names an indicator that doesn't exist (unless `validate-group-membership=false`).
- **Health checks must be fast.** Boot logs a warning for any indicator slower than 10 seconds (`management.endpoint.health.logging.slow-indicator-threshold`); probes usually time out after 1 second. Use timeouts inside indicators.

## 6. Exposing, restricting and securing endpoints
> **In one line:** an endpoint is usable only if its access level allows it *and* it is exposed over that technology; `exclude` beats `include`, `max-permitted` caps everything, and sensitive values are masked unless you opt in.
>
> **Picture:** a building's rooms: some are bricked up (access none), some have a glass wall (read-only: look, don't touch), some have an open door (unrestricted), and only rooms on the visitor map (exposure) can be reached from the street at all.

The rules, from the Boot 4 reference:
1. **Access** (`management.endpoint.<id>.access` = `none`, `read-only`, `unrestricted`): all endpoints are unrestricted by default except `shutdown` and `heapdump` (the program models those two as `none`, so they must be opted in). `management.endpoints.access.default=none` makes access opt-in. `management.endpoints.access.max-permitted` caps every endpoint (it wins over the others). An endpoint with access `none` is removed from the application context entirely.
2. **Exposure** (`management.endpoints.web.exposure.include` / `exclude`, and the same for `jmx`): by default only `health`. `*` means all. `exclude` wins over `include`.
3. **Read-only** means only `@ReadOperation` methods (HTTP GET); `@WriteOperation` (POST) and `@DeleteOperation` (DELETE) are refused.
4. **Sanitising:** `env`, `configprops` and `quartz` show values as `******` unless `show-values` is `always` or `when-authorized` (and the user is authorised).

```java
import java.util.*;                                                             // collections

public class ExposureRules {                                                    // decide what an actuator request gets
    static Map<String, String> access = new HashMap<>();                        // management.endpoint.<id>.access overrides
    static String accessDefault = "unrestricted", maxPermitted = "unrestricted"; // management.endpoints.access.*
    static Set<String> include = Set.of("health"), exclude = Set.of();          // management.endpoints.web.exposure.*
    static final List<String> LEVELS = List.of("none", "read-only", "unrestricted"); // ordered weakest to strongest

    static String accessOf(String id) {                                         // the effective access level
        String def = id.equals("shutdown") || id.equals("heapdump") ? "none" : accessDefault; // not unrestricted by default (modelled as none)
        String a = access.getOrDefault(id, def);                                // per-endpoint setting wins over the default
        return LEVELS.get(Math.min(LEVELS.indexOf(a), LEVELS.indexOf(maxPermitted))); // but never above max-permitted
    }                                                                           // end accessOf

    static String request(String method, String id) {                           // what an HTTP request gets
        String a = accessOf(id);                                                // effective access
        if (a.equals("none")) return "404 (endpoint removed)";                  // no bean, no mapping
        boolean exposed = (include.contains("*") || include.contains(id)) && !exclude.contains(id); // exclude wins
        if (!exposed) return "404 (not exposed)";                               // exists, but not over HTTP
        if (!method.equals("GET") && a.equals("read-only")) return "405 (read-only)"; // writes refused (the exact code is a detail)
        return "200";                                                           // allowed
    }                                                                           // end request

    static String sanitize(String key, String value, String showValues, boolean authorized) { // env/configprops values
        boolean show = showValues.equals("always") || (showValues.equals("when-authorized") && authorized); // opt-in only
        return key + "=" + (show ? value : "******");                           // masked by default
    }                                                                           // end sanitize

    static void show(String label) {                                            // print a scenario
        System.out.println(label);                                              // heading
        for (String r : List.of("GET health", "GET env", "POST loggers", "POST shutdown", "GET heapdump")) { // the same five requests
            String[] p = r.split(" ");                                          // method and id
            System.out.printf("  %-14s -> %s%n", r, request(p[0], p[1]));       // the answer
        }                                                                       // end requests
    }                                                                           // end show

    public static void main(String[] args) {                                    // entry point
        show("defaults:");                                                      // only health
        include = Set.of("*"); exclude = Set.of("env");                         // expose everything except env
        show("include=*, exclude=env:");                                        // shutdown and heapdump still need access
        access.put("loggers", "read-only"); access.put("shutdown", "unrestricted"); // per-endpoint access
        show("loggers read-only, shutdown unrestricted:");                      // POST loggers refused, shutdown allowed
        maxPermitted = "read-only";                                             // a global cap
        show("max-permitted=read-only:");                                       // every write refused
        System.out.println(sanitize("spring.datasource.password", "s3cret", "never", true)); // default
        System.out.println(sanitize("spring.datasource.password", "s3cret", "when-authorized", false)); // anonymous user
        System.out.println(sanitize("spring.datasource.password", "s3cret", "when-authorized", true)); // ops user
    }                                                                           // end main
}                                                                               // end class
```

```text
defaults:
  GET health     -> 200
  GET env        -> 404 (not exposed)
  POST loggers   -> 404 (not exposed)
  POST shutdown  -> 404 (endpoint removed)
  GET heapdump   -> 404 (endpoint removed)
include=*, exclude=env:
  GET health     -> 200
  GET env        -> 404 (not exposed)
  POST loggers   -> 200
  POST shutdown  -> 404 (endpoint removed)
  GET heapdump   -> 404 (endpoint removed)
loggers read-only, shutdown unrestricted:
  GET health     -> 200
  GET env        -> 404 (not exposed)
  POST loggers   -> 405 (read-only)
  POST shutdown  -> 200
  GET heapdump   -> 404 (endpoint removed)
max-permitted=read-only:
  GET health     -> 200
  GET env        -> 404 (not exposed)
  POST loggers   -> 405 (read-only)
  POST shutdown  -> 405 (read-only)
  GET heapdump   -> 404 (endpoint removed)
spring.datasource.password=******
spring.datasource.password=******
spring.datasource.password=s3cret
```

Security checklist for endpoints:
- Expose the minimum: `health` (and `info`, `prometheus` if a scraper needs it). Never expose `env`, `configprops`, `heapdump`, `threaddump`, `beans` or `mappings` publicly.
- Run the actuator on a **separate port** (`management.server.port=8081`, optionally `management.server.address=127.0.0.1`) that only the internal network can reach; the probes can stay on the main port through `/livez` and `/readyz`.
- Secure the rest with a dedicated `SecurityFilterChain` and `EndpointRequest.toAnyEndpoint()` (section 3). With Spring Security's defaults, CSRF protection makes `POST /actuator/loggers` fail with 403 until you configure it for non-browser clients.
- Read operations without parameters are cached (`management.endpoint.<id>.cache.time-to-live`), so a dashboard polling `/actuator/beans` won't rebuild the answer every time.

## 7. Logging with SLF4J: levels, hierarchy and groups
> **In one line:** your code talks to the SLF4J API, Logback decides what's printed; every logger is named after its class, inherits its level from the nearest configured parent package, and only events at or above that level are written.
>
> **Picture:** a company's mail rules: the CEO sets "only important mail" for everyone, a department head can override it for their department, and a team can override it again; each letter follows the rule of the closest boss.

Rules worth knowing exactly:
- **Levels:** `TRACE < DEBUG < INFO < WARN < ERROR` (`OFF` disables). Boot's default is INFO for the root logger. Logback has no FATAL; Boot maps it to ERROR.
- **Effective level:** `logging.level.com.example=debug` applies to `com.example.orders.OrderService` too, unless a more specific logger is configured. `logging.level.root` is the fallback.
- **Groups:** `logging.group.tomcat=org.apache.catalina,org.apache.coyote,org.apache.tomcat` then `logging.level.tomcat=trace`. Predefined groups: `web` (`org.springframework.core.codec`, `org.springframework.http`, `org.springframework.web`, ...) and `sql` (`org.springframework.jdbc.core`, `org.hibernate.SQL`, ...).
- **Environment variables** work for packages only: `LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB=DEBUG`. Relaxed binding lowercases the name, so a single class can't be targeted that way.
- **`--debug`** turns on DEBUG for a selection of core loggers (container, Hibernate, Boot), not for your whole application.
- **Parameterised messages:** `log.debug("Order {} for {}", id, customer)` builds the string only if DEBUG is enabled. `log.debug("Order " + id + " for " + customer)` builds it every time, even when nothing is printed. Pass an exception as the **last argument** to get its stack trace: `log.error("Payment failed for {}", id, e)`.

```java
import java.util.*;                                                             // collections

public class LoggerTree {                                                       // effective levels, groups and lazy formatting
    static final List<String> LEVELS = List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "OFF"); // lowest to highest
    static final Map<String, String> configured = new HashMap<>();              // logging.level.* after expanding groups
    static final Map<String, List<String>> groups = Map.of("sql", List.of("org.springframework.jdbc.core", "org.hibernate.SQL")); // a predefined group
    static int toStringCalls = 0;                                               // how often an argument was turned into text

    static void setLevel(String name, String level) {                           // like one logging.level line
        for (String n : groups.getOrDefault(name, List.of(name))) configured.put(n, level); // a group sets each member
    }                                                                           // end setLevel

    static String effective(String logger) {                                    // walk up the dotted name
        for (String n = logger; ; n = n.substring(0, n.lastIndexOf('.'))) {     // com.a.b -> com.a -> com
            if (configured.containsKey(n)) return configured.get(n) + " (from " + n + ")"; // nearest configured ancestor
            if (!n.contains(".")) return configured.getOrDefault("root", "INFO") + " (from root)"; // fall back to root
        }                                                                       // end walk
    }                                                                           // end effective

    static boolean enabled(String logger, String level) {                       // would this event be written?
        String eff = effective(logger).split(" ")[0];                           // the level word
        return LEVELS.indexOf(level) >= LEVELS.indexOf(eff);                    // at or above the threshold
    }                                                                           // end enabled

    static String format(String pattern, Object... args) {                      // SLF4J-style {} replacement
        StringBuilder sb = new StringBuilder(); int a = 0, i = 0;               // output and positions
        while (i < pattern.length()) {                                          // scan the pattern
            if (pattern.startsWith("{}", i) && a < args.length) { sb.append(args[a++]); i += 2; } // replace one placeholder
            else sb.append(pattern.charAt(i++));                                // copy a character
        }                                                                       // end scan
        return sb.toString();                                                   // the message
    }                                                                           // end format

    static void debug(String logger, String pattern, Object... args) {          // a logger.debug call
        if (enabled(logger, "DEBUG")) System.out.println("DEBUG " + logger + " - " + format(pattern, args)); // format only if enabled
    }                                                                           // end debug

    record Order(int id) { public String toString() { toStringCalls++; return "Order#" + id; } } // counts its own formatting

    public static void main(String[] args) {                                    // entry point
        setLevel("root", "WARN");                                               // logging.level.root=warn
        setLevel("com.example", "INFO");                                        // our company's code
        setLevel("com.example.orders", "DEBUG");                                // one package in detail
        setLevel("sql", "DEBUG");                                               // a group: SQL logging on
        for (String l : List.of("com.example.orders.OrderService", "com.example.billing.Invoices", "org.hibernate.SQL", "org.apache.catalina.Engine")) // four loggers
            System.out.printf("%-34s %s%n", l, effective(l));                   // where the level comes from
        Order o = new Order(42);                                                // an argument with an expensive toString
        for (int i = 0; i < 1000; i++) debug("com.example.billing.Invoices", "Saw {}", o);   // DEBUG is off here: no formatting
        System.out.println("parameterised, disabled: toString called " + toStringCalls + " times"); // 0
        for (int i = 0; i < 1000; i++) { String msg = "Saw " + o; if (enabled("com.example.billing.Invoices", "DEBUG")) System.out.println(msg); } // concatenation always builds
        System.out.println("concatenated, disabled:  toString called " + toStringCalls + " times"); // 1000
        debug("com.example.orders.OrderService", "Order {} has {} items, {} left", o, 3); // fewer args than {}: the rest stay
    }                                                                           // end main
}                                                                               // end class
```

```text
com.example.orders.OrderService    DEBUG (from com.example.orders)
com.example.billing.Invoices       INFO (from com.example)
org.hibernate.SQL                  DEBUG (from org.hibernate.SQL)
org.apache.catalina.Engine         WARN (from root)
parameterised, disabled: toString called 0 times
concatenated, disabled:  toString called 1000 times
DEBUG com.example.orders.OrderService - Order Order#42 has 3 items, {} left
```

In real code:

```java
// not run: idiomatic SLF4J
import org.slf4j.Logger;                                                        // the API
import org.slf4j.LoggerFactory;                                                 // the factory

class PaymentService {                                                          // any class
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class); // named com.example.payments.PaymentService
    void pay(long orderId, Card card) {                                         // a business method
        log.debug("Paying order {} with card ending {}", orderId, card.last4()); // never log the full card number
        try {                                                                   // the risky part
            gateway.charge(orderId, card);                                      // remote call
            log.info("Order {} paid", orderId);                                 // one INFO line per business event
        } catch (GatewayException e) {                                          // the failure
            log.error("Payment failed for order {}", orderId, e);               // exception last: full stack trace, logged once
            throw e;                                                            // don't log AND rethrow at every layer
        }                                                                       // end try
        if (log.isTraceEnabled()) log.trace("Gateway state {}", gateway.dumpState()); // guard calls that are expensive to *compute*
        log.atInfo().setMessage("Refund issued").addKeyValue("orderId", orderId).log(); // SLF4J fluent API: a field in JSON logs
    }                                                                           // end pay
}                                                                               // end class
```

How to choose a level:
- **ERROR:** something failed and someone should look (a payment failed after retries). Each ERROR should be actionable; alerting on ERROR count is common.
- **WARN:** unexpected but handled (a retry succeeded, a deprecated parameter was used, a pool nearly exhausted).
- **INFO:** business and lifecycle events worth keeping (order placed, application started, a scheduled job finished with counts). Not one line per loop iteration.
- **DEBUG/TRACE:** detail for diagnosing, normally off in production and switched on for one package when needed (section 8).

## 8. Log output: patterns, files, rotation and changing levels at runtime
> **In one line:** Boot logs to the console by default, writes a file only if you set `logging.file.name` or `logging.file.path`, rotates it at 10 MB keeping 7 archives, and lets you change a logger's level on a live system through `/actuator/loggers`.
>
> **Picture:** a ship's log book: one page per entry, a new book when the old one is full, old books archived in a box with room for only seven, and the captain can ask for more detail on one subject mid-voyage.

The default console line looks like this (from the Boot reference):

```text
2026-11-17T03:48:15.430Z  INFO 12526 --- [myapp] [           main] o.s.b.d.f.logexample.MyApplication       : Starting MyApplication using Java 25 with PID 12526
```

Date and time (milliseconds), level, process id, `---`, application name (if `spring.application.name` is set), thread, abbreviated logger name, message; with tracing on, a correlation id `[traceId-spanId]` appears before the logger name.

Files and rotation:
- `logging.file.name=/var/log/orders.log` (or `logging.file.path=/var/log`, which writes `spring.log` there; if both are set, `file.name` wins).
- Rotation with Logback: `logging.logback.rollingpolicy.max-file-size` (10 MB by default), `max-history` (7 archives), `total-size-cap`, `file-name-pattern`, `clean-history-on-start`.
- In containers the usual choice is **console only**, as JSON, and let the platform collect stdout (section 10, Day 21).
- For full control, write `logback-spring.xml` (preferred over `logback.xml` because Boot can add `<springProfile>` and `<springProperty>` to it).

```xml
<!-- not run: src/main/resources/logback-spring.xml -->
<configuration>                                                           <!-- Logback configuration root -->
    <include resource="org/springframework/boot/logging/logback/defaults.xml"/> <!-- Boot's patterns and converters -->
    <include resource="org/springframework/boot/logging/logback/console-appender.xml"/> <!-- the CONSOLE appender -->
    <springProfile name="dev">                                            <!-- only with the dev profile -->
        <root level="INFO"><appender-ref ref="CONSOLE"/></root>           <!-- readable console logs -->
        <logger name="com.example" level="DEBUG"/>                        <!-- detail for our code -->
    </springProfile>                                                      <!-- end dev -->
    <springProfile name="prod">                                           <!-- production -->
        <root level="INFO"><appender-ref ref="CONSOLE"/></root>           <!-- console, collected by the platform -->
    </springProfile>                                                      <!-- end prod -->
</configuration>                                                          <!-- end configuration -->
```

Here is size-based rotation done for real on files in a temporary folder, with tiny limits so you can see it happen (Logback's rolling appender does the same with 10 MB and 7 archives):

```java
import java.io.IOException;                                                     // file errors
import java.nio.file.*;                                                         // Files, Path
import java.util.*;                                                             // collections

public class RollingLog {                                                       // a size-based rolling file appender
    final Path dir; final long maxBytes; final int maxHistory;                  // where, when to roll, how many archives to keep
    int rolls = 0;                                                              // how many times we rolled

    RollingLog(Path dir, long maxBytes, int maxHistory) { this.dir = dir; this.maxBytes = maxBytes; this.maxHistory = maxHistory; } // settings

    void append(String line) throws IOException {                               // write one log line
        Path active = dir.resolve("app.log");                                   // the file being written
        byte[] b = (line + "\n").getBytes();                                    // the bytes to add
        if (Files.exists(active) && Files.size(active) + b.length > maxBytes) roll(active); // full: archive it first
        Files.write(active, b, StandardOpenOption.CREATE, StandardOpenOption.APPEND); // then append
    }                                                                           // end append

    void roll(Path active) throws IOException {                                 // app.log -> app.1.log, older ones shift up
        Files.deleteIfExists(dir.resolve("app." + maxHistory + ".log"));        // the oldest archive falls off the end
        for (int i = maxHistory - 1; i >= 1; i--) {                             // shift app.i -> app.(i+1)
            Path src = dir.resolve("app." + i + ".log");                        // an archive
            if (Files.exists(src)) Files.move(src, dir.resolve("app." + (i + 1) + ".log")); // make room
        }                                                                       // end shift
        Files.move(active, dir.resolve("app.1.log"));                           // newest archive
        rolls++;                                                                // count it
    }                                                                           // end roll

    public static void main(String[] args) throws IOException {                 // entry point
        Path dir = Files.createTempDirectory("rolling-demo");                   // a private temporary folder
        try {                                                                   // always clean up
            RollingLog log = new RollingLog(dir, 100, 3);                       // roll at 100 bytes, keep 3 archives
            for (int i = 1; i <= 20; i++) log.append(String.format("2026-12-04T10:00:%02d INFO order %d created", i, i)); // 20 lines of 41 or 42 bytes
            List<String> names = new ArrayList<>();                             // what is on disk now
            try (var s = Files.list(dir)) { s.forEach(p -> names.add(p.getFileName().toString())); } // list the folder
            Collections.sort(names);                                            // stable order
            System.out.println("rolled " + log.rolls + " times; files: " + names); // 3 archives + the active file
            for (String n : names) System.out.println(n + " first line: " + Files.readAllLines(dir.resolve(n)).get(0)); // which lines survived
            System.out.println("lines 1-12 are gone: max-history deleted them, so size the history for how far back you need to look"); // the lesson
        } finally {                                                             // remove the demo files
            try (var s = Files.list(dir)) { for (Path p : s.toList()) Files.delete(p); } // files first
            Files.delete(dir);                                                  // then the folder
        }                                                                       // end cleanup
    }                                                                           // end main
}                                                                               // end class
```

```text
rolled 9 times; files: [app.1.log, app.2.log, app.3.log, app.log]
app.1.log first line: 2026-12-04T10:00:17 INFO order 17 created
app.2.log first line: 2026-12-04T10:00:15 INFO order 15 created
app.3.log first line: 2026-12-04T10:00:13 INFO order 13 created
app.log first line: 2026-12-04T10:00:19 INFO order 19 created
lines 1-12 are gone: max-history deleted them, so size the history for how far back you need to look
```

**Dry run** of the first rolls (lines 1 to 9 are 41 bytes with the newline, later ones 42; the limit is 100, so two lines fit per file):

| Line | app.log before | Fits? | Action | Files after |
|---|---|---|---|---|
| 1 | missing | yes | create, write | app.log (41) |
| 2 | 41 bytes | 82 ≤ 100 | append | app.log (82) |
| 3 | 82 bytes | 123 > 100 | roll: app.log → app.1.log, then write | app.1.log (lines 1–2), app.log (line 3) |
| 5 | 82 bytes | no | roll: app.1 → app.2, app.log → app.1 | app.2 (1–2), app.1 (3–4), app.log (5) |
| 9 | 82 bytes | no | roll: app.3 (1–2) deleted first, then shift | app.3 (3–4), app.2 (5–6), app.1 (7–8), app.log (9) |

**Changing levels at runtime** (expose `loggers` and secure it):

```text
GET  /actuator/loggers/com.example.orders     → {"configuredLevel":null,"effectiveLevel":"INFO"}
POST /actuator/loggers/com.example.orders     body {"configuredLevel":"DEBUG"}   → 204, DEBUG from now on, no restart
POST /actuator/loggers/com.example.orders     body {"configuredLevel":null}      → back to the inherited level
```

Turn DEBUG on for one package while you reproduce a problem, then turn it off: DEBUG everywhere in production can multiply log volume (and cost) many times over and slow the service. The change applies to one instance only and is lost on restart.

## 9. MDC and correlation IDs (and why they vanish on other threads)
> **In one line:** the MDC is a per-thread map that every log line includes; a filter puts the request's id in it at the start and must remove it at the end, and work handed to another thread starts with an empty MDC unless you copy it across.
>
> **Picture:** a name badge clipped to a worker: everything they write gets the badge number, but if they pass a job to a colleague, the colleague wears their own badge (or none), and if the worker forgets to take the badge off, the next customer's paperwork gets the old number.

In a web app many requests are handled at once, so log lines from different requests interleave. A **correlation id** (with Micrometer Tracing, the `traceId` and `spanId`) in every line lets you filter one request's story out of millions of lines, even across services. Boot includes `[traceId-spanId]` in the default pattern when tracing is on; you can add your own keys with `logging.pattern.level=user:%X{user} %5p`, and JSON formats include every MDC entry automatically.

The MDC is a `ThreadLocal` map. That gives two classic bugs, both reproduced below with real threads:

```java
import java.util.*;                                                             // collections
import java.util.concurrent.*;                                                  // thread pools

public class MdcThreads {                                                       // a ThreadLocal MDC, a leak and a lost id
    static final ThreadLocal<Map<String, String>> MDC = ThreadLocal.withInitial(HashMap::new); // like org.slf4j.MDC
    static final List<String> lines = Collections.synchronizedList(new ArrayList<>()); // collected log lines

    static void log(String msg) { lines.add("[" + MDC.get().getOrDefault("traceId", "-") + "] " + msg); } // every line shows the id

    static Runnable withMdc(Runnable task) {                                    // what a TaskDecorator / context propagation does
        Map<String, String> copy = new HashMap<>(MDC.get());                    // capture the caller's context now
        return () -> {                                                          // runs later on a pool thread
            Map<String, String> before = MDC.get();                             // whatever the pool thread had
            MDC.set(copy);                                                      // install the caller's context
            try { task.run(); } finally { MDC.set(before); }                    // always restore
        };                                                                      // end wrapper
    }                                                                           // end withMdc

    public static void main(String[] args) throws Exception {                   // entry point
        ExecutorService web = Executors.newSingleThreadExecutor();              // one "Tomcat" worker, reused for every request
        ExecutorService async = Executors.newSingleThreadExecutor();            // an @Async-style pool
        web.submit(() -> {                                                      // request A, with a correct filter
            MDC.get().put("traceId", "aaa1");                                   // filter: put the id
            try {                                                               // the request
                log("A: controller start");                                     // has the id
                async.submit(() -> log("A: async email, no propagation")).get(); // another thread: id missing
                async.submit(withMdc(() -> log("A: async email, copied context"))).get(); // copied: id present
            } catch (Exception e) { throw new RuntimeException(e); }            // not expected
            finally { MDC.get().remove("traceId"); }                            // filter: always remove
        }).get();                                                               // wait for request A
        web.submit(() -> { MDC.get().put("traceId", "bbb2"); log("B: buggy filter forgets to clear"); }).get(); // request B leaks its id
        web.submit(() -> log("C: a new request without an id of its own")).get(); // request C on the same pooled thread
        web.shutdown(); async.shutdown();                                       // stop both pools
        lines.forEach(System.out::println);                                     // the log, in order
    }                                                                           // end main
}                                                                               // end class
```

```text
[aaa1] A: controller start
[-] A: async email, no propagation
[aaa1] A: async email, copied context
[bbb2] B: buggy filter forgets to clear
[bbb2] C: a new request without an id of its own
```

The fixes in Spring:
- **Always clear in `finally`** (or use `MDC.putCloseable("k", v)` in try-with-resources). Tomcat reuses threads, so a forgotten MDC entry attaches request B's id to request C's lines, which sends you chasing the wrong request during an incident.
- **Propagate context to other threads:** for `@Async` and `ThreadPoolTaskExecutor`, set a `TaskDecorator` that copies the MDC (the `withMdc` wrapper above); with Micrometer Tracing, `ContextPropagatingTaskDecorator` carries the trace context (and so `traceId` in the MDC) across. `CompletableFuture.supplyAsync(...)` without an executor runs on the common pool, with no context at all.
- **Across services**, the id travels in HTTP headers (`traceparent` for W3C trace context), which tracing instruments add to `RestClient`/`WebClient` calls and read on the other side (section 14).
- Return the trace id to the caller in error responses (for example in a `ProblemDetail` property) so a support ticket can quote it.

## 10. Structured (JSON) logging
> **In one line:** set `logging.structured.format.console=ecs` (or `gelf`, `logstash`) and every line becomes one JSON object with the level, logger, thread, message, MDC entries and key-value pairs as separate fields, which log tools can filter without fragile regular expressions.
>
> **Picture:** a filing cabinet with labelled folders instead of a shoebox of handwritten notes: you can pull out "all ERRORs for order 42" in seconds.

A plain-text line has to be parsed with a regular expression that breaks when someone changes the pattern or when a message contains a newline (stack traces!). A JSON line has fields. The ECS example from the Boot reference:

```text
{"@timestamp":"2024-01-01T10:15:00.067462556Z","log":{"level":"INFO","logger":"org.example.Application"},"process":{"pid":39599,"thread":{"name":"main"}},"service":{"name":"simple"},"message":"No active profile set, falling back to 1 default profile: \"default\"","ecs":{"version":"8.11"}}
```

Things to get right: one object per line, **escape** quotes, backslashes and newlines in messages, keep the stack trace inside one field, and add context as fields (from the MDC or `addKeyValue`) rather than gluing it into the message. The program writes a tiny ECS-style encoder:

```java
import java.util.*;                                                             // collections

public class JsonLog {                                                          // a minimal structured log encoder
    static String esc(String s) {                                               // JSON string escaping
        StringBuilder b = new StringBuilder("\"");                              // opening quote
        for (char c : s.toCharArray()) {                                        // each character
            switch (c) {                                                        // the characters JSON forbids raw
                case '"' -> b.append("\\\"");                                   // quote
                case '\\' -> b.append("\\\\");                                  // backslash
                case '\n' -> b.append("\\n");                                   // newline: keeps one event on one line
                case '\t' -> b.append("\\t");                                   // tab
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); } // other control characters
            }                                                                   // end switch
        }                                                                       // end loop
        return b.append('"').toString();                                        // closing quote
    }                                                                           // end esc

    static String event(String ts, String level, String logger, String msg, Map<String, String> mdc, Throwable t) { // one log event
        StringBuilder b = new StringBuilder("{");                               // the object
        b.append("\"@timestamp\":").append(esc(ts));                            // when
        b.append(",\"log\":{\"level\":").append(esc(level)).append(",\"logger\":").append(esc(logger)).append('}'); // what and where
        b.append(",\"message\":").append(esc(msg));                             // the message, escaped
        for (var e : new TreeMap<>(mdc).entrySet()) b.append(',').append(esc(e.getKey())).append(':').append(esc(e.getValue())); // MDC entries as fields
        if (t != null) b.append(",\"error\":{\"type\":").append(esc(t.getClass().getName())).append(",\"message\":").append(esc(String.valueOf(t.getMessage()))) // the exception
                        .append(",\"stack_trace\":").append(esc(t.getClass().getName() + ": " + t.getMessage() + "\n\tat PaymentService.pay(PaymentService.java:42)")).append('}'); // a short fixed trace
        return b.append('}').toString();                                        // close the object
    }                                                                           // end event

    public static void main(String[] args) {                                    // entry point
        Map<String, String> mdc = Map.of("traceId", "4bf92f3577b34da6a3ce929d0e0e4736", "orderId", "42"); // context
        System.out.println(event("2026-12-04T10:15:00.067Z", "INFO", "com.example.Orders", "Order created", mdc, null)); // a normal event
        System.out.println(event("2026-12-04T10:15:01.002Z", "ERROR", "com.example.Payments", "Card \"****1111\" declined\nretrying", mdc, new IllegalStateException("gateway said no"))); // quotes, newline, exception
        String forged = "ok\n2026-12-04T10:15:02Z INFO admin logged in";        // log injection attempt through user input
        System.out.println("plain text would print " + forged.lines().count() + " lines; JSON keeps it in one: " + event("t", "WARN", "x", forged, Map.of(), null)); // the defence
    }                                                                           // end main
}                                                                               // end class
```

```text
{"@timestamp":"2026-12-04T10:15:00.067Z","log":{"level":"INFO","logger":"com.example.Orders"},"message":"Order created","orderId":"42","traceId":"4bf92f3577b34da6a3ce929d0e0e4736"}
{"@timestamp":"2026-12-04T10:15:01.002Z","log":{"level":"ERROR","logger":"com.example.Payments"},"message":"Card \"****1111\" declined\nretrying","orderId":"42","traceId":"4bf92f3577b34da6a3ce929d0e0e4736","error":{"type":"java.lang.IllegalStateException","message":"gateway said no","stack_trace":"java.lang.IllegalStateException: gateway said no\n\tat PaymentService.pay(PaymentService.java:42)"}}
plain text would print 2 lines; JSON keeps it in one: {"@timestamp":"t","log":{"level":"WARN","logger":"x"},"message":"ok\n2026-12-04T10:15:02Z INFO admin logged in"}
```

Every output line above was also parsed with Python's `json.loads` to confirm it is valid JSON. Two lessons beyond formatting:
- **Log injection:** with plain-text logs, a user who sends `ok\n... INFO admin logged in` as a username can forge a fake log line. JSON escaping (or stripping newlines from user input) prevents it.
- **Never log secrets or personal data**: passwords, tokens, full card numbers, and anything regulations (GDPR, PCI DSS) restrict. Mask at the source; once a secret is in the log pipeline, it's copied to many systems.

## 11. Metrics with Micrometer: counters, gauges, timers, tags and cardinality
> **In one line:** a counter only goes up, a gauge samples a current value, a timer records how long and how often, and each distinct combination of tag values is a separate time series, so tags must have a small, fixed set of values.
>
> **Picture:** an electricity meter (counter: keeps adding), a thermometer (gauge: the value right now), a stopwatch with a tally sheet (timer), and labels on each meter: one label per flat is fine, one label per lightbulb switch-on is not.

| Meter | Use for | Example | Don't |
|---|---|---|---|
| `Counter` | things that happen | `orders.created`, `payments.failed` | decrement it; use it for current values |
| `Gauge` | a current value read on demand | queue size, pool connections in use, cache size | hold a strong reference you forget (it reads a weakly-held object) |
| `Timer` | duration and count of events | `http.server.requests`, `orders.checkout` | time with `System.currentTimeMillis` by hand |
| `DistributionSummary` | sizes that aren't time | payload bytes, items per order | — |
| `LongTaskTimer` | work still in progress | a running batch job | — |

Boot's `http.server.requests` timer is tagged with `method`, `uri` (the **template**, such as `/orders/{id}`), `status`, `outcome` and `exception`. The template matters: tagging the raw path `/orders/123` would create one series per order. The program shows how fast cardinality grows:

```java
import java.util.*;                                                             // collections

public class MiniRegistry {                                                     // meters keyed by name + tags, like a MeterRegistry
    static final Map<String, double[]> timers = new TreeMap<>();                // id -> {count, totalMs, maxMs}
    static final Map<String, Long> counters = new TreeMap<>();                  // id -> count

    static String id(String name, String... tags) {                             // a meter's identity: name and sorted tags
        TreeMap<String, String> t = new TreeMap<>();                            // sorted, so tag order doesn't matter
        for (int i = 0; i < tags.length; i += 2) t.put(tags[i], tags[i + 1]);   // key, value pairs
        return name + t;                                                        // e.g. http.server.requests{method=GET, ...}
    }                                                                           // end id

    static void time(String id, double ms) {                                    // Timer.record
        double[] t = timers.computeIfAbsent(id, k -> new double[3]);            // new series on first use
        t[0]++; t[1] += ms; t[2] = Math.max(t[2], ms);                          // count, total, max
    }                                                                           // end time

    static void count(String id) { counters.merge(id, 1L, Long::sum); }         // Counter.increment

    public static void main(String[] args) {                                    // entry point
        Random r = new Random(7);                                               // fixed seed: same output every run
        for (int i = 0; i < 1000; i++) {                                        // 1000 requests
            long order = 1 + r.nextInt(400);                                    // which order was asked for
            boolean found = order <= 380;                                       // a few ids don't exist
            double ms = 5 + r.nextInt(40);                                      // latency
            String status = found ? "200" : "404";                              // response
            time(id("http.server.requests", "method", "GET", "uri", "/orders/{id}", "status", status), ms); // template: bounded
            time(id("bad.requests", "method", "GET", "uri", "/orders/" + order, "status", status), ms);    // raw path: unbounded
            if (!found) count(id("orders.lookup.missing", "reason", "not_found"));  // a business counter
        }                                                                       // end loop
        long good = timers.keySet().stream().filter(k -> k.startsWith("http.")).count(); // series with templates
        long bad = timers.keySet().stream().filter(k -> k.startsWith("bad.")).count();   // series with raw paths
        System.out.println("series with uri template: " + good);                // 2 (200 and 404)
        System.out.println("series with raw uri:      " + bad + " (and growing with every new id)"); // hundreds
        timers.forEach((k, t) -> { if (k.startsWith("http.")) System.out.printf("%s count=%.0f mean=%.1fms max=%.0fms%n", k, t[0], t[1] / t[0], t[2]); }); // what a dashboard shows
        System.out.println(counters);                                           // the counter
    }                                                                           // end main
}                                                                               // end class
```

```text
series with uri template: 2
series with raw uri:      367 (and growing with every new id)
http.server.requests{method=GET, status=200, uri=/orders/{id}} count=944 mean=24.3ms max=44ms
http.server.requests{method=GET, status=404, uri=/orders/{id}} count=56 mean=26.8ms max=44ms
{orders.lookup.missing{reason=not_found}=56}
```

Cardinality rules:
- Tag values must come from a **small, known set**: HTTP method, status, URI template, outcome, region, a bounded enum. Never user ids, order ids, emails, raw URLs, exception messages or timestamps.
- Every series costs memory in the app and money in the metrics backend. A few unbounded tags can take down a Prometheus server.
- Need per-user detail? That's what logs and traces are for (high-cardinality data belongs there: an observation's `highCardinalityKeyValue` goes to traces only, `lowCardinalityKeyValue` to metrics and traces).
- Use **common tags** (`management.metrics.tags.region=...`) for deployment dimensions, and `MeterFilter` beans (or `management.metrics.enable.<prefix>=false`) to rename, limit or drop meters. Register meters through the injected `MeterRegistry`; static `Metrics.*` uses a global registry that Spring doesn't manage.

## 12. Percentiles, histograms and why averages lie
> **In one line:** the mean hides the slow requests users complain about, percentiles show them, and percentiles cannot be averaged across instances: publish histogram buckets and let the backend combine them.
>
> **Picture:** ten people in a lift, nine weigh 70 kg and one weighs 250 kg: the average (88 kg) describes nobody, and to know the heaviest 1% of riders across all lifts in a city you need each lift's full weight chart, not each lift's own "heaviest 1%" number.

The program measures the latency of two instances, one healthy and one with a slow dependency, and compares the mean, the percentiles per instance, the wrong way of combining them (averaging p99s) and the right way (merging histogram buckets):

```java
import java.util.*;                                                             // collections

public class Percentiles {                                                      // mean vs percentiles vs merged histograms
    static double pct(List<Double> xs, double p) {                              // nearest-rank percentile on raw data
        List<Double> s = new ArrayList<>(xs); Collections.sort(s);              // sorted copy
        int rank = (int) Math.ceil(p / 100.0 * s.size());                       // nearest rank (1-based)
        return s.get(Math.max(rank, 1) - 1);                                    // the value at that rank
    }                                                                           // end pct

    static final double[] BUCKETS = {10, 25, 50, 100, 250, 500, 1000, 2500};    // histogram upper bounds in ms ("le")

    static long[] histogram(List<Double> xs) {                                  // cumulative bucket counts, like Prometheus
        long[] c = new long[BUCKETS.length];                                    // one counter per bucket
        for (double x : xs) for (int i = 0; i < BUCKETS.length; i++) if (x <= BUCKETS[i]) c[i]++; // cumulative: every bucket >= x
        return c;                                                               // counts
    }                                                                           // end histogram

    static double fromHistogram(long[] c, long total, double p) {               // the upper bound of the bucket holding the p-th value
        double need = Math.ceil(p / 100.0 * total);                             // how many observations must be covered
        for (int i = 0; i < c.length; i++) if (c[i] >= need) return BUCKETS[i]; // first bucket that covers them
        return Double.POSITIVE_INFINITY;                                        // beyond the last bucket
    }                                                                           // end fromHistogram

    public static void main(String[] args) {                                    // entry point
        Random r = new Random(42);                                              // fixed seed
        List<Double> a = new ArrayList<>(), b = new ArrayList<>();              // two instances
        for (int i = 0; i < 1000; i++) a.add(20 + r.nextInt(30) + 0.0);         // instance A: 20 to 49 ms
        for (int i = 0; i < 1000; i++) b.add(i % 20 == 0 ? 800 + r.nextInt(400) : 20 + r.nextInt(30) + 0.0); // B: 5% take 800 to 1199 ms
        List<Double> all = new ArrayList<>(a); all.addAll(b);                   // every request, for the true answer
        System.out.printf("mean A=%.1f B=%.1f all=%.1f ms%n", a.stream().mapToDouble(d -> d).average().orElse(0), b.stream().mapToDouble(d -> d).average().orElse(0), all.stream().mapToDouble(d -> d).average().orElse(0)); // means
        System.out.printf("p50  A=%.0f B=%.0f | p95 A=%.0f B=%.0f | p99 A=%.0f B=%.0f%n", pct(a, 50), pct(b, 50), pct(a, 95), pct(b, 95), pct(a, 99), pct(b, 99)); // per instance
        System.out.printf("true p99 over all requests:    %.0f ms%n", pct(all, 99)); // the real answer
        System.out.printf("average of the two p99s:       %.0f ms (meaningless)%n", (pct(a, 99) + pct(b, 99)) / 2); // the classic mistake
        long[] ha = histogram(a), hb = histogram(b), merged = new long[BUCKETS.length]; // bucket counts per instance
        for (int i = 0; i < BUCKETS.length; i++) merged[i] = ha[i] + hb[i];     // buckets add up exactly
        System.out.println("merged buckets (le -> count):  " + java.util.stream.IntStream.range(0, BUCKETS.length).mapToObj(i -> (int) BUCKETS[i] + "->" + merged[i]).toList()); // the shape
        System.out.printf("p99 from merged histogram:     <= %.0f ms (bucket bound)%n", fromHistogram(merged, 2000, 99)); // right, at bucket precision
        System.out.printf("share of requests <= 250 ms:   %.2f%% (an SLI you can alert on)%n", 100.0 * merged[4] / 2000); // SLO-style measure
    }                                                                           // end main
}                                                                               // end class
```

```text
mean A=34.1 B=83.4 all=58.7 ms
p50  A=34 B=35 | p95 A=48 B=49 | p99 A=49 B=1139
true p99 over all requests:    1056 ms
average of the two p99s:       594 ms (meaningless)
merged buckets (le -> count):  [10->0, 25->389, 50->1950, 100->1950, 250->1950, 500->1950, 1000->1972, 2500->2000]
p99 from merged histogram:     <= 2500 ms (bucket bound)
share of requests <= 250 ms:   97.50% (an SLI you can alert on)
```

**Dry run** of the p99 from the merged histogram (2,000 requests, so the 99th percentile is request number 1,980 in sorted order):

| Bucket (le, ms) | Cumulative count | Covers 1,980? |
|---|---|---|
| 10, 25 | small | no |
| 50 | 1,950 | no (all of A + B's fast 95%) |
| 100, 250, 500 | 1,950 | no: nothing between 50 and 800 ms |
| 1000 | 1,972 | no: only 22 of B's 50 slow requests are ≤ 1,000 ms |
| 2500 | 2,000 | **yes**: p99 ≤ 2,500 ms |

The true p99 (1,056 ms) lies between 1,000 and 2,500, so the histogram can only say "at most 2,500 ms". A histogram percentile is only as precise as its buckets: Micrometer's percentile histograms use many finer buckets, and SLO buckets (`slo=300ms,1s`) put boundaries exactly where your objectives are. Notice also that B's p95 (49 ms) looks perfect: its slow 5% only show up at p99.

How this maps to Spring:
- `management.metrics.distribution.percentiles-histogram.http.server.requests=true` publishes histogram buckets (`http_server_requests_seconds_bucket{le="..."}`), and Prometheus computes percentiles across all instances with `histogram_quantile(0.99, sum by (le) (rate(..._bucket[5m])))`.
- `management.metrics.distribution.percentiles.http.server.requests=0.95,0.99` computes percentiles **inside each instance**: handy for one instance, but they can't be combined.
- `management.metrics.distribution.slo.http.server.requests=100ms,300ms` adds buckets at your objective boundaries, so "share of requests under 300 ms" is exact.
- Alert on percentiles and error rates (what users feel), not on averages or CPU alone.

## 13. Prometheus: the scrape format, `rate()` and counter resets
> **In one line:** Prometheus pulls `/actuator/prometheus` every few seconds, stores each series as timestamped samples, and turns ever-growing counters into per-second rates with `rate()`, which understands that a counter dropping to a lower value means the app restarted.
>
> **Picture:** reading a car's odometer every 15 minutes: the speed is the difference divided by the time, and if the odometer suddenly shows a smaller number, someone fitted a new one, so you count from zero again instead of reporting a negative speed.

With `micrometer-registry-prometheus` on the classpath and `prometheus` exposed, the endpoint returns text like the program prints below. Micrometer converts names (`http.server.requests` → `http_server_requests_seconds_*`; base unit seconds) and every timer becomes `_count`, `_sum` and `_max` series, plus `_bucket` series when histograms are on.

```java
import java.util.*;                                                             // collections

public class PromText {                                                         // exposition format and rate() with a reset
    static String series(String name, Map<String, String> tags, double v) {     // one sample line
        StringJoiner j = new StringJoiner(",", "{", "}");                       // label set
        new TreeMap<>(tags).forEach((k, val) -> j.add(k + "=\"" + val + "\"")); // sorted labels, quoted values
        return name + j + " " + v;                                              // name{labels} value
    }                                                                           // end series

    static double increase(long[] samples) {                                    // like Prometheus increase(): handles resets
        double inc = 0;                                                         // running total
        for (int i = 1; i < samples.length; i++) {                              // consecutive pairs
            long d = samples[i] - samples[i - 1];                               // raw difference
            inc += d >= 0 ? d : samples[i];                                     // a drop means a restart: the new value is all new
        }                                                                       // end pairs
        return inc;                                                             // total increase over the window
    }                                                                           // end increase

    public static void main(String[] args) {                                    // entry point
        Map<String, String> ok = Map.of("method", "GET", "uri", "/orders/{id}", "status", "200", "outcome", "SUCCESS"); // tags
        System.out.println("# TYPE http_server_requests_seconds summary");      // metadata line
        System.out.println(series("http_server_requests_seconds_count", ok, 944)); // how many
        System.out.println(series("http_server_requests_seconds_sum", ok, 22.938)); // total seconds
        System.out.println("# TYPE http_server_requests_seconds_max gauge");    // max is a gauge (decays over time)
        System.out.println(series("http_server_requests_seconds_max", ok, 0.044)); // slowest recent request
        System.out.println("# TYPE orders_created_total counter");              // counters get _total
        System.out.println(series("orders_created_total", Map.of("channel", "web", "application", "orders"), 1290)); // a business counter
        long[] scrapes = {1200, 1260, 1290, 15, 75};                            // every 15 s; the app restarted after the third
        double naive = scrapes[scrapes.length - 1] - scrapes[0];                // last minus first
        double inc = increase(scrapes);                                         // reset-aware
        double window = 15.0 * (scrapes.length - 1);                            // 60 seconds
        System.out.printf("naive last-first: %.0f orders (negative!)%n", naive); // wrong
        System.out.printf("increase(): %.0f orders, rate(): %.2f orders/s over %.0f s%n", inc, inc / window, window); // right
        double mean = 22.938 / 944;                                             // sum / count
        System.out.printf("mean latency from _sum/_count: %.1f ms%n", mean * 1000); // the only average you can compute safely
    }                                                                           // end main
}                                                                               // end class
```

```text
# TYPE http_server_requests_seconds summary
http_server_requests_seconds_count{method="GET",outcome="SUCCESS",status="200",uri="/orders/{id}"} 944.0
http_server_requests_seconds_sum{method="GET",outcome="SUCCESS",status="200",uri="/orders/{id}"} 22.938
# TYPE http_server_requests_seconds_max gauge
http_server_requests_seconds_max{method="GET",outcome="SUCCESS",status="200",uri="/orders/{id}"} 0.044
# TYPE orders_created_total counter
orders_created_total{application="orders",channel="web"} 1290.0
naive last-first: -1125 orders (negative!)
increase(): 165 orders, rate(): 2.75 orders/s over 60 s
mean latency from _sum/_count: 24.3 ms
```

Queries every backend developer should be able to read:
- **Request rate:** `sum(rate(http_server_requests_seconds_count[5m]))`.
- **Error ratio:** `sum(rate(http_server_requests_seconds_count{outcome="SERVER_ERROR"}[5m])) / sum(rate(http_server_requests_seconds_count[5m]))`.
- **Mean latency:** `rate(..._sum[5m]) / rate(..._count[5m])` (rates, not raw totals, so restarts don't distort it).
- **p99 latency:** `histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket[5m])))`.
- **Saturation:** `hikaricp_connections_pending`, `jvm_threads_live_threads`, `jvm_memory_used_bytes{area="heap"}`, `process_cpu_usage`.

The usual dashboard follows the **RED** method for services (Rate, Errors, Duration) and **USE** for resources (Utilisation, Saturation, Errors).

## 14. Tracing: spans, propagation and sampling
> **In one line:** a trace id is created when a request enters the system and travels in the `traceparent` header to every service it calls; each service records spans (timed steps) under that id, so one request's path and timings can be drawn as a tree.
>
> **Picture:** a parcel with one tracking number: every depot scans it in and out, and the tracking page shows each leg and where it waited longest.

The W3C `traceparent` header has four parts: `00-<trace-id: 32 hex>-<parent span id: 16 hex>-<flags>`, where flag `01` means "sampled". Micrometer Tracing (with OpenTelemetry or Brave) creates spans for incoming HTTP requests, outgoing `RestClient`/`WebClient` calls, JDBC and messaging, puts `traceId`/`spanId` in the MDC, and exports spans (OTLP, Zipkin). Boot samples **10%** of traces by default (`management.tracing.sampling.probability`).

The program runs two real HTTP services on 127.0.0.1 (free ports): `orders` receives a request without a header, starts a trace, calls `payments` with a `traceparent`, and both log with the trace id. Ids come from a seeded random generator, so the output is the same every run:

```java
import com.sun.net.httpserver.HttpServer;                                       // JDK HTTP server
import java.net.InetSocketAddress;                                              // bind address
import java.net.URI;                                                            // URLs
import java.net.http.*;                                                         // HttpClient
import java.util.*;                                                             // collections

public class TracePropagation {                                                 // W3C traceparent across two services
    static final Random ids = new Random(2026);                                 // seeded: same ids every run
    static final List<String> log = Collections.synchronizedList(new ArrayList<>()); // both services' log lines

    static String hex(int chars) {                                              // random lowercase hex id
        StringBuilder b = new StringBuilder();                                  // the id
        while (b.length() < chars) b.append(Integer.toHexString(ids.nextInt(16))); // one hex digit at a time
        return b.toString();                                                    // 32 for a trace, 16 for a span
    }                                                                           // end hex

    record Span(String traceId, String spanId, String parentId, boolean sampled) { // the current span's context
        String header() { return "00-" + traceId + "-" + spanId + "-" + (sampled ? "01" : "00"); } // what goes on the wire
        static Span childOf(String traceparent) {                               // continue an incoming trace
            if (traceparent == null) return new Span(hex(32), hex(16), null, true); // no header: start a new trace (sampled here)
            String[] p = traceparent.split("-");                                // version, trace id, parent span id, flags
            return new Span(p[1], hex(16), p[2], p[3].equals("01"));            // same trace, new span, remember the parent
        }                                                                       // end childOf
    }                                                                           // end Span

    static void log(String service, Span s, String msg) {                       // a log line with the correlation id
        log.add(String.format("%-8s [%s-%s] parent=%-16s %s", service, s.traceId(), s.spanId(), s.parentId() == null ? "-" : s.parentId(), msg)); // pattern like Boot's
    }                                                                           // end log

    public static void main(String[] args) throws Exception {                   // entry point
        HttpClient client = HttpClient.newHttpClient();                         // shared client
        HttpServer payments = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // downstream service
        HttpServer orders = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);   // upstream service
        payments.createContext("/charge", ex -> {                               // payments' handler
            Span s = Span.childOf(ex.getRequestHeaders().getFirst("traceparent")); // continue the caller's trace
            log("payments", s, "charging card");                                // logged with the same trace id
            byte[] b = "PAID".getBytes();                                       // response body
            ex.sendResponseHeaders(200, b.length); try (var os = ex.getResponseBody()) { os.write(b); } // reply
        });                                                                     // end payments
        orders.createContext("/checkout", ex -> {                               // orders' handler
            Span s = Span.childOf(ex.getRequestHeaders().getFirst("traceparent")); // no header from the browser: new trace
            log("orders", s, "checkout started");                               // first line of the trace
            Span call = new Span(s.traceId(), hex(16), s.spanId(), s.sampled()); // a client span for the outgoing call
            try {                                                               // call payments
                HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + payments.getAddress().getPort() + "/charge")) // downstream URL
                        .header("traceparent", call.header()).build();          // propagate the context
                log("orders", call, "calling payments with traceparent " + call.header()); // show the header
                String r = client.send(req, HttpResponse.BodyHandlers.ofString()).body(); // the remote call
                log("orders", s, "checkout finished: " + r);                    // back in the server span
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); } // keep the interrupt flag
            byte[] b = "OK".getBytes();                                         // response body
            ex.sendResponseHeaders(200, b.length); try (var os = ex.getResponseBody()) { os.write(b); } // reply
        });                                                                     // end orders
        payments.start(); orders.start();                                       // both listening on localhost
        try {                                                                   // always stop both
            client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + orders.getAddress().getPort() + "/checkout")).build(), HttpResponse.BodyHandlers.ofString()); // the "browser"
            log.forEach(System.out::println);                                   // the combined log
            long sampled = 0;                                                   // head-based sampling over many new traces
            Random r = new Random(1);                                           // seeded decisions
            for (int i = 0; i < 10_000; i++) if (r.nextDouble() < 0.1) sampled++; // probability 0.1 per trace
            System.out.println("sampled " + sampled + " of 10000 traces at probability 0.1; children follow the parent's flag"); // about 1000
        } finally {                                                             // cleanup
            orders.stop(0); payments.stop(0);                                   // release both ports
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```

```text
orders   [93d2c389d02cdf9526b4804b02045ab2-924e8c8c134e4951] parent=-                checkout started
orders   [93d2c389d02cdf9526b4804b02045ab2-e0f6220ed2ea808c] parent=924e8c8c134e4951 calling payments with traceparent 00-93d2c389d02cdf9526b4804b02045ab2-e0f6220ed2ea808c-01
payments [93d2c389d02cdf9526b4804b02045ab2-797b3b0295344818] parent=e0f6220ed2ea808c charging card
orders   [93d2c389d02cdf9526b4804b02045ab2-924e8c8c134e4951] parent=-                checkout finished: PAID
sampled 1002 of 10000 traces at probability 0.1; children follow the parent's flag
```

What to notice:
- The **trace id is the same** in both services; each span has its own id and points to its **parent**, which is how the backend draws the tree: `orders /checkout` → `orders → payments call` → `payments /charge`.
- The **sampling decision** is made once, at the root, and carried in the flags, so a trace is either recorded everywhere or nowhere (parent-based sampling). 10% is a sensible production default; use 1.0 locally. Logs still carry trace ids even for unsampled traces, so log correlation works at 100%.
- Context is lost exactly where the MDC is lost (section 9): new threads, `CompletableFuture` on the common pool, message queues without header propagation. Use instrumented clients (`RestClient.Builder` from Spring, not `new RestTemplate()`) and context-propagating executors.
- **Observations** tie it together: `Observation.createNotStarted("orders.checkout", registry).observe(() -> ...)` produces a timer metric and a span from one piece of code; `@Observed` does the same with `management.observations.annotations.enabled=true`.

## 15. Common mistakes
> **In one line:** most observability failures are either leaks (too much exposed or logged) or blind spots (the wrong signal, or none, when it matters).
>
> **Picture:** a security camera system that either films the bathroom or points at the wall.

| Mistake | What goes wrong | Fix |
|---|---|---|
| `exposure.include=*` on a public port | `env`, `heapdump`, `threaddump` leak secrets and internals | expose `health` (and what scrapers need), secure the rest, separate management port |
| Database in the liveness probe | a database outage restarts every pod in a loop | liveness = process only; dependencies at most in readiness |
| Health indicator without timeouts | probes time out, pods flap between ready and not ready | short timeouts inside checks, cached results for expensive ones |
| `show-details: always` publicly | connection strings and versions shown to anyone | `when-authorized` with roles |
| String concatenation in `log.debug` | CPU and garbage even when DEBUG is off | `{}` placeholders; `isDebugEnabled()` for expensive computations |
| Logging and rethrowing at every layer | one failure appears five times with five stack traces | log once, where it's handled |
| MDC not cleared | the next request on the pooled thread inherits the old id | `try/finally` or `putCloseable` |
| `@Async` without context propagation | async log lines have no trace id | `TaskDecorator` / `ContextPropagatingTaskDecorator` |
| Secrets or personal data in logs | compliance breach, leaked tokens | mask at the source, review log statements in code review |
| DEBUG left on in production | huge log bills, slower app | change levels temporarily via `/actuator/loggers` |
| User ids or raw URLs as metric tags | cardinality explosion, memory and cost blow up | bounded tag values; ids in logs and traces |
| Averaging percentiles across instances | dashboards that hide the tail | histograms + `histogram_quantile` |
| Alerting on CPU only | users suffer while CPU looks fine (waiting on a pool or a lock) | alert on error rate and latency percentiles (RED) |
| Static `Metrics.counter(...)` | meters not in the Spring-managed registry, not exported | inject `MeterRegistry` |
| `new RestTemplate()` | no trace propagation, no client metrics | build clients from Spring's injected builders |

## 16. Every-corner checklist
> **In one line:** tick these before a service goes to production.
>
> **Picture:** the pilot's pre-flight card: short, boring, and it catches what memory misses.

- [ ] `spring-boot-starter-actuator` is on the classpath; only the needed endpoints are exposed (`health`, plus `info`/`prometheus` if used); `env`, `heapdump`, `threaddump`, `beans`, `configprops` and `mappings` are not public.
- [ ] Actuator endpoints sit behind their own `SecurityFilterChain` (`EndpointRequest`) or on an internal management port (`management.server.port`), and `shutdown`/`heapdump` stay inaccessible unless deliberately enabled.
- [ ] `show-details` is `never` or `when-authorized` (with roles), never `always` on a public port.
- [ ] Liveness contains only the process's own state; readiness includes only dependencies this instance truly needs; Kubernetes probes point at `/actuator/health/liveness` and `/readiness` (or `/livez`, `/readyz`), with sensible timeouts and a startup probe for slow starters.
- [ ] Custom health indicators are fast, use timeouts, and don't call expensive operations on every probe; custom statuses are added to `status.order` and `http-mapping`.
- [ ] Graceful shutdown is on (`server.shutdown=graceful` is the default in recent Boot versions; check yours), so readiness turns to refusing while in-flight requests finish.
- [ ] `spring.application.name` is set (it appears in logs and as the default service name).
- [ ] Log levels: INFO for root, DEBUG only for specific packages and only temporarily; levels can be changed at runtime through a secured `loggers` endpoint.
- [ ] Every log call uses `{}` placeholders; exceptions are passed as the last argument and logged once, where handled.
- [ ] No passwords, tokens, card numbers or personal data in logs, MDC, metric tags or span attributes.
- [ ] Production logs are structured JSON on stdout (`logging.structured.format.console`), or files with rotation sized for your retention needs.
- [ ] A correlation/trace id is in every log line, it survives `@Async` and executor hops (`TaskDecorator`/context propagation), and the MDC is cleared after each request.
- [ ] Business metrics exist for what matters (orders created, payments failed) and use the injected `MeterRegistry` with bounded tag values.
- [ ] Latency histograms are published for key timers (`percentiles-histogram` or SLO buckets), and dashboards use `histogram_quantile`, not averaged percentiles.
- [ ] Alerts exist for error ratio, p99 latency against the SLO, saturation (`hikaricp_connections_pending`, heap after GC, threads), and the service being down; each alert links to a runbook.
- [ ] Tracing is on with a sensible sampling probability (10% in production by default, 100% locally), HTTP clients are built from Spring's builders so headers propagate, and the trace id is returned in error responses.

## 17. Interview questions with answers
> **In one line:** observability questions check that you can run what you build: know what's exposed, how health works, how to log and measure properly, and how to find one slow request among millions.
>
> **Picture:** the on-call handover: the next engineer asks what each dashboard means and what they should do at 3 a.m.

1. **What is Spring Boot Actuator?** A module (`spring-boot-starter-actuator`) that adds production endpoints under `/actuator` (health, info, metrics, loggers, prometheus, env, threaddump, ...) and wires Micrometer metrics and observations. By default only `health` is exposed over HTTP and JMX.
2. **How do you expose and secure endpoints?** `management.endpoints.web.exposure.include/exclude` controls exposure (exclude wins); `management.endpoint.<id>.access` (`none`, `read-only`, `unrestricted`) controls whether an endpoint exists and allows writes. Secure them with a `SecurityFilterChain` matched by `EndpointRequest.toAnyEndpoint()`, or put them on a separate internal port. If Spring Security is present and you define no chain, Boot secures everything except `/health`.
3. **How is the overall health status computed?** Every `HealthIndicator` returns a status; the `StatusAggregator` sorts them by the order DOWN, OUT_OF_SERVICE, UP, UNKNOWN and takes the first (the worst). DOWN and OUT_OF_SERVICE map to HTTP 503, everything else to 200. Custom statuses must be added to `status.order` and the HTTP mapping.
4. **Liveness vs readiness?** Liveness: "is the process OK, or should it be restarted?"; it must not depend on external systems. Readiness: "can it serve traffic now?"; false during startup, warm-up and graceful shutdown, and it may include dependencies the instance needs. Kubernetes restarts on liveness failure and stops routing on readiness failure.
5. **How do you write a custom health check?** A bean implementing `HealthIndicator` returning `Health.up()/down().withDetail(...)`; its id is the bean name minus `HealthIndicator`. Keep it fast with timeouts, and put it in the right health group.
6. **SLF4J vs Logback?** SLF4J is the API (facade) your code calls; Logback is the default implementation in Spring Boot that formats and writes events. Libraries using other APIs (JUL, Commons Logging, Log4j) are routed to it.
7. **Why `log.debug("x {}", y)` instead of `"x " + y`?** The placeholder version only builds the message if DEBUG is enabled; concatenation builds the string (and calls `toString`) every time. For expensive arguments, also guard with `isDebugEnabled()`.
8. **How do you change log levels without a restart?** POST `{"configuredLevel":"DEBUG"}` to `/actuator/loggers/<logger>` (secured), and `null` to reset. It affects one instance until restart. Configuration-wise: `logging.level.<package>`, groups (`logging.group.*`, predefined `web` and `sql`).
9. **What is the MDC and what are its pitfalls?** A per-thread map whose entries (traceId, userId) are added to every log line. Pitfalls: entries leak to the next request on a pooled thread if not cleared in `finally`, and they don't follow work to other threads unless copied (`TaskDecorator`, context propagation).
10. **Why structured logging?** JSON lines have fields (level, logger, traceId, orderId) that log platforms index and query reliably; no fragile regexes, multi-line stack traces stay in one event, and escaping defeats log-injection. Boot supports `ecs`, `gelf` and `logstash` via `logging.structured.format.console/file`.
11. **Counter vs gauge vs timer?** Counter: monotonically increasing count of events (rate via `rate()`). Gauge: a current value sampled on demand (queue size). Timer: count, total time and max of events, optionally a histogram for percentiles.
12. **What is metric cardinality and why does it matter?** The number of distinct tag-value combinations; each is a separate time series. Unbounded values (user ids, raw paths) create millions of series, exhausting memory and budget. Use bounded tags (URI templates, status, outcome) and put ids in logs and traces.
13. **Why are percentiles better than averages, and how do you aggregate them?** Averages hide the slow tail that users notice; p95/p99 show it. You can't average percentiles across instances; publish histogram buckets and compute percentiles in the backend (`histogram_quantile` over summed bucket rates).
14. **What does `rate()` do with a counter that resets?** It treats a drop as a restart and counts the new value as fresh increase, so restarts don't create negative or huge spikes. That's why counters (not gauges) are used for event counts.
15. **What is distributed tracing and how does the id travel?** Each request gets a trace id; each step is a span with its own id and a parent id. The context travels in headers (W3C `traceparent`), added by instrumented clients and read by instrumented servers. Micrometer Tracing (OpenTelemetry or Brave bridge) records spans and puts `traceId`/`spanId` in the MDC. Boot samples 10% by default.
16. **Logs, metrics or traces: which for what?** Metrics to detect (cheap, aggregated, alertable: "error rate is up"), traces to locate (which service or step is slow for which requests), logs to explain (what exactly happened in that request). A trace id links all three.

## 18. Scenario-based questions
> **In one line:** production situations where the four signals tell you what to do first.
>
> **Picture:** the on-call runbook: symptom, first check, fix.

1. **During a 2-minute database outage, every pod restarted several times and recovery took 15 minutes.** The `db` indicator was part of the liveness probe (or the probe hit `/actuator/health`, which includes `db`). Point liveness at `/actuator/health/liveness`, keep external systems out of it, and decide deliberately whether readiness should include the database.
2. **A security scan finds `/actuator/env` and `/actuator/heapdump` reachable from the internet.** `exposure.include=*` on the public port. Expose only `health` (plus what monitoring needs), move management to an internal port, secure with `EndpointRequest`, and rotate any secrets that may have leaked (a heap dump contains them in memory).
3. **Users report slowness, but the average latency dashboard is flat at 80 ms.** The average hides the tail. Plot p99 from histograms: maybe one instance or one endpoint has 2-second requests. Then use traces of slow requests to find the step (often a pool wait or a slow downstream call).
4. **The Prometheus server runs out of memory after a release.** A new metric tag with unbounded values (user id, raw URI, exception message). Find the series count by metric name, remove the tag (or drop it with a `MeterFilter`), and put the detail in logs or traces.
5. **Log lines from `@Async` email sending have no trace id, so support can't follow an order's journey.** The MDC is per thread. Configure the executor with a context-propagating `TaskDecorator` (Micrometer's `ContextPropagatingTaskDecorator`) and avoid `CompletableFuture.supplyAsync` without an executor.
6. **Request C's log lines show request B's user id.** A filter put `userId` in the MDC and never removed it; Tomcat reused the thread. Remove in `finally` (or `MDC.putCloseable`).
7. **The log bill tripled this month.** Someone left `logging.level.root=debug` (or SQL logging) on in production, or a loop logs at INFO. Set root back to INFO, use `/actuator/loggers` for temporary detail, log business events once, and sample very chatty logs.
8. **An incident ticket says "order 42 failed at 10:15"; finding the cause takes hours of grepping.** No correlation. Add trace ids to logs (Micrometer Tracing), JSON logs with `orderId` as a field, and return the trace id in error responses so support can search one id across services.
9. **Readiness flaps every few minutes under load.** A custom indicator calls a slow downstream service without a timeout, exceeding the probe's 1-second timeout. Add timeouts and caching to the check, raise the probe timeout sensibly, and don't put non-essential dependencies in readiness.
10. **After every deployment, error rate spikes for 30 seconds.** Pods receive traffic before they are ready (no readiness probe, or warm-up not reflected) and old pods are killed mid-request. Use readiness probes, graceful shutdown with a `preStop` delay, and publish `ReadinessState.ACCEPTING_TRAFFIC` only after warm-up.
11. **Heap usage climbs slowly for days until the pod is OOM-killed.** Clue: `jvm_memory_used_bytes{area="heap"}` after GC rises steadily. Take a heap dump before it dies (`/actuator/heapdump`, secured, or `-XX:+HeapDumpOnOutOfMemoryError`) and look at the biggest retainers: usually an unbounded cache, a static collection or listeners never removed. Fix the leak, bound caches. Prevent: alert on post-GC heap trend, not just the current value.
12. **Requests slow down whenever traffic rises, but CPU stays at 30%.** Clue: `hikaricp_connections_pending` > 0 and `hikaricp_connections_active` at the maximum. The pool is exhausted: slow queries, long transactions or leaked connections. Read a thread dump (`/actuator/threaddump`) to see threads waiting for connections; find the slow queries. Fix them (and only then consider a bigger pool). Prevent: alert on pending connections and set `leak-detection-threshold` in non-prod.

## 19. Practice tasks
> **In one line:** the practice set turns today's operations machinery into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** a trainee pilot in the simulator: every failure can be practised safely before it happens for real.

The [Day 18 practice set](day-18-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK:
1. Give section 4's mini actuator health groups: `/actuator/health/liveness` and `/actuator/health/readiness` with different members, and a `show-details` switch that hides the components.
2. Add time-based rotation to section 8's rolling log (a new file per day, using an injected `Clock`) and a `total-size-cap` that deletes the oldest archives first.
3. Make section 9's `withMdc` wrapper a reusable `Executor` decorator and prove with 100 concurrent tasks that every log line carries its own request's id.
4. Add a gauge (queue size read through a lambda) and a `DistributionSummary` (payload bytes) to section 11's registry, and print the whole registry in Prometheus format using section 13's encoder.
5. Extend section 14 to a third service and print the span tree with each span's duration, indenting children under parents.

## 20. Quick revision
> **In one line:** health for "send traffic or restart?", logs to explain, metrics to detect, traces to locate; expose little, secure the rest, keep tags bounded, use histograms, and carry one trace id everywhere.
>
> **Picture:** the hospital chart again: vital signs on the monitor, notes in the file, a tracer dye for one dose, and the patient's wristband number on every page.

- **Actuator:** only `health` exposed by default; `exposure.include/exclude` (exclude wins); `endpoint.<id>.access` none/read-only/unrestricted; `shutdown`/`heapdump` not unrestricted by default; secure with `EndpointRequest` or a management port.
- **Health:** worst status wins (DOWN, OUT_OF_SERVICE, UP, UNKNOWN); DOWN/OUT_OF_SERVICE → 503; details hidden by default; groups; liveness = process only, readiness = can serve now.
- **Logging:** SLF4J API + Logback; levels TRACE → ERROR, inherited by package; groups `web`, `sql`; `{}` placeholders; exception last; files rotate at 10 MB keeping 7; `/actuator/loggers` for runtime changes.
- **MDC:** per-thread; clear in `finally`; copy to other threads; trace ids appear as `[traceId-spanId]`.
- **JSON logs:** `logging.structured.format.console=ecs|gelf|logstash`; MDC and `addKeyValue` become fields; escaping stops log injection; never log secrets.
- **Metrics:** Counter, Gauge, Timer, DistributionSummary; inject `MeterRegistry`; bounded tags; URI templates; common tags; `MeterFilter`.
- **Percentiles:** averages hide tails; don't average p99s; publish histograms; `histogram_quantile`; SLO buckets.
- **Prometheus:** `/actuator/prometheus`; `_count`, `_sum`, `_max`, `_bucket`; `rate()` handles resets; RED and USE.
- **Tracing:** `traceparent` = version-traceId-parentSpanId-flags; spans form a tree; 10% sampling by default, decided at the root; propagate through instrumented clients and executors.

---

**Next:** [Day 18 practice problems](day-18-practice-problems.md), then [Day 19: caching, scheduling, async and events](day-19-caching-scheduling-async-events.md): `@Cacheable` and cache stores, `@Scheduled`, `@Async` and thread pools, application events and `@TransactionalEventListener`.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit corrected how an unknown custom health status aggregates (the aggregator ignores it: alone it gives UNKNOWN, next to UP it gives UP) and replays Spring Boot's aggregation and HTTP mapping on JDK 21.
>
> **Picture:** a panel of judges with a ranked list of verdicts; a judge who shouts a word not on the list is simply not counted.

**Fixed in this audit:** section 4 said a custom `FATAL` status "aggregates to UNKNOWN". The Spring Boot reference: the aggregator sorts the statuses it knows and takes the first; "if no HealthIndicator returns a status that is known to the StatusAggregator, an UNKNOWN status is used". So `FATAL` next to `UP` indicators gives `UP`, and only `FATAL` alone gives `UNKNOWN`; both answer HTTP 200 until `FATAL` is added to `management.endpoint.health.status.order` and mapped to 503.

**More corners:**
- **Default HTTP mapping:** `DOWN` and `OUT_OF_SERVICE` → 503; `UP`, `UNKNOWN` and anything unmapped → 200.
- **Probes:** `/actuator/health/liveness` and `/readiness` are added automatically on Kubernetes (or with `management.endpoint.health.probes.enabled=true`); the liveness group should contain only `livenessState`, never the database.
- **`management.server.port`** puts actuator on a separate port, so it can stay off the public load balancer; health groups can also be exposed on the main port with `additional-path`.
- **`show-details: when-authorized`** shows component details only to authenticated users with the configured roles; `show-components` can show names and statuses without details.
- **Metric tag cardinality:** Spring MVC's `http.server.requests` uses the URI *template* (`/orders/{id}`); a request that matches no handler is tagged `UNKNOWN` (or `NOT_FOUND` for 404s), so ids don't explode the series count, unless you add your own tags with raw values.
- **Logger levels at runtime:** `POST /actuator/loggers/com.shop` with `{"configuredLevel":"DEBUG"}` changes the level until restart; it needs the `loggers` endpoint exposed (and secured).

**Internals, run on JDK 21:** Spring Boot's `SimpleStatusAggregator` rule (keep only known statuses, take the first in the order list, else UNKNOWN) and the default HTTP mapping.

```java
import java.util.*;                                                             // List, Map

public class HealthAggregate {                                                  // aggregation and HTTP status, as the Boot reference describes
    static String aggregate(List<String> statuses, List<String> order) {        // SimpleStatusAggregator
        return statuses.stream().filter(order::contains)                        // unknown statuses are ignored
                       .min(Comparator.comparingInt(order::indexOf))            // first in the order list wins
                       .orElse("UNKNOWN");                                      // nothing known -> UNKNOWN
    }
    static int http(String status, Map<String, Integer> mapping) {              // HttpCodeStatusMapper
        return mapping.getOrDefault(status, 200);                               // unmapped -> 200
    }
    public static void main(String[] args) {                                    // entry point
        List<String> def = List.of("DOWN", "OUT_OF_SERVICE", "UP", "UNKNOWN");  // default order
        List<String> custom = List.of("FATAL", "DOWN", "OUT_OF_SERVICE", "UP", "UNKNOWN"); // with status.order configured
        Map<String, Integer> defMap = Map.of("DOWN", 503, "OUT_OF_SERVICE", 503); // default mapping
        Map<String, Integer> custMap = Map.of("DOWN", 503, "OUT_OF_SERVICE", 503, "FATAL", 503); // plus http-mapping.fatal=503
        Object[][] cases = {{List.of("UP", "UP"), def, defMap}, {List.of("UP", "DOWN"), def, defMap},          // ordinary cases
                            {List.of("UP", "FATAL"), def, defMap}, {List.of("FATAL"), def, defMap},             // FATAL not configured
                            {List.of("UP", "FATAL"), custom, custMap}, {List.of("UNKNOWN", "UP"), def, defMap}}; // FATAL configured; UNKNOWN component
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Component statuses | FATAL configured? | Aggregate | HTTP |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        for (Object[] c : cases) {                                              // each case
            @SuppressWarnings("unchecked") List<String> s = (List<String>) c[0]; // statuses
            @SuppressWarnings("unchecked") List<String> o = (List<String>) c[1]; // order
            @SuppressWarnings("unchecked") Map<String, Integer> m = (Map<String, Integer>) c[2]; // mapping
            String agg = aggregate(s, o);                                       // overall status
            System.out.println("| " + s + " | " + (o.contains("FATAL") ? "yes" : "no") + " | " + agg + " | " + http(agg, m) + " |"); // one row
        }
    }
}
```

```text
== DR1
| Component statuses | FATAL configured? | Aggregate | HTTP |
|---|---|---|---|
| [UP, UP] | no | UP | 200 |
| [UP, DOWN] | no | DOWN | 503 |
| [UP, FATAL] | no | UP | 200 |
| [FATAL] | no | UNKNOWN | 200 |
| [UP, FATAL] | yes | FATAL | 503 |
| [UNKNOWN, UP] | no | UP | 200 |
```

**Dry run 4: aggregating component statuses** (copied from the output above)

| Component statuses | FATAL configured? | Aggregate | HTTP |
|---|---|---|---|
| [UP, UP] | no | UP | 200 |
| [UP, DOWN] | no | DOWN | 503 |
| [UP, FATAL] | no | UP | 200 |
| [FATAL] | no | UNKNOWN | 200 |
| [UP, FATAL] | yes | FATAL | 503 |
| [UNKNOWN, UP] | no | UP | 200 |

Reading it: `DOWN` beats `UP`, as expected. An unconfigured `FATAL` is invisible: next to `UP` the instance reports `UP`, alone it reports `UNKNOWN`, and both answer 200, so a load balancer keeps sending traffic. Once `FATAL` is first in `status.order` and mapped to 503, the same components give `FATAL`/503. Note that `UNKNOWN` sorts after `UP` in the default order, so an `UNKNOWN` component doesn't pull an otherwise healthy instance down.

**More scenarios:**
13. **A custom `FATAL` health status never takes pods out of rotation.** It isn't in `management.endpoint.health.status.order`, so the aggregator ignores it. Add it to the order (first) and map it with `management.endpoint.health.status.http-mapping.fatal=503`; test it with a unit test on the indicator.
14. **The metrics bill jumped after a release, with millions of `http.server.requests` series.** A filter added a custom tag holding the raw request path (`/orders/123`). Tag with the URI template or drop the tag; set a `MeterFilter` limit on distinct tag values as a guard.
