# Spring Boot Scenario Bank: 130 production and interview scenarios

**What this is:** real situations a Spring Boot developer meets at work and in interviews, grouped by area. Each one is written the same way, in plain words:
- **Situation:** what you see or what someone tells you.
- **Clues:** the evidence that points the way.
- **Investigate:** the steps, in order, that find the cause quickly.
- **Root cause:** what was really wrong.
- **Fix:** the change, with code (Spring code is marked `// not run`: Spring isn't installed on this machine, so it was checked for comments, not compiled).
- **Prevent:** how to stop it happening again.

**How to use it:** for interviews, read the situation, cover the rest, and say out loud how you would investigate before you look. Interviewers care most about the *order* of your steps: look at the evidence (logs, metrics, traces, thread dumps) before changing anything, change one thing at a time, and prevent the repeat.

**A method that works for almost every scenario:**
1. **Read the exact error** (the first `Caused by:` at the bottom of the stack trace is usually the real one).
2. **Find when it started** and what changed then (deploy, config, traffic, data, a dependency).
3. **Measure, don't guess:** logs with trace ids, metrics (latency percentiles, error rate, pool usage, heap after GC), traces, thread dumps, heap dumps.
4. **Reproduce** it small (a test or a local run) if you can.
5. **Fix the cause, not the symptom** (a bigger pool or more memory hides problems).
6. **Prevent:** a test, an alert, a check in code review, a runbook.

Related notes: [Day 9](../day-09-spring-boot-ioc-di.md) (IoC/DI), [Day 10](../day-10-spring-mvc-flow.md) (MVC), [Day 11](../day-11-spring-boot-config.md) (config), [Day 12](../day-12-beans-and-proxies.md) (beans and proxies), [Day 13](../day-13-validation-and-errors.md) (validation), [Day 14](../day-14-jpa-and-transactions.md) (JPA), [Day 15](../day-15-rest-best-practices.md) (REST), [Day 16](../day-16-security.md) (security), [Day 17](../day-17-testing.md) (testing), [Day 18](../day-18-actuator-logging.md) (Actuator, logging and metrics), [Day 19](../day-19-caching-scheduling-async-events.md) (caching, async, scheduling, events), [Day 20](../day-20-microservices-messaging.md) (microservices and messaging), [Day 21](../day-21-docker-deploy.md) (Docker and deployment), [Day 22](../day-22-master-sheet-production-scenarios.md) (master sheet and production scenarios).

**Areas:** A. Startup failures · B. Beans and dependency injection · C. Configuration and profiles · D. REST and validation · E. JPA, lazy loading and transactions · F. Connection pool exhaustion · G. Slow endpoints · H. Memory leaks and OutOfMemoryError · I. Security, JWT and CORS · J. Caching and stale data · K. `@Async` and `@Scheduled` · L. Microservice calls: timeouts, retries, circuit breakers · M. Kafka: duplicates, ordering and poison messages · N. Deployment, Docker and Actuator health · O. Logging and tracing

---

## A. Startup failures
> **In one line:** when the app won't start, Boot prints a "APPLICATION FAILED TO START" report with a description and an action; read it and the last `Caused by:` before changing anything.
>
> **Picture:** a car that won't start: check the dashboard warning light first, not the engine.

### A1. "Port 8080 was already in use"
- **Situation:** you run the app and it stops at once with "Web server failed to start. Port 8080 was already in use."
- **Clues:** another copy of the app (or another program) is still running; it happens after a crash or when two apps share a machine.
- **Investigate:** 1. Find who owns the port: `ss -ltnp | grep 8080` (Linux) or `netstat -ano | findstr 8080` (Windows). 2. Decide whether that process should be running.
- **Root cause:** two processes can't listen on the same port.
- **Fix:** stop the old process (by its exact PID), or give this app another port:
```properties
# application-dev.properties
server.port=8081
# or server.port=0 to let the operating system pick a free port (tests)
```
- **Prevent:** in tests use `RANDOM_PORT`; in containers every app can use 8080 because each container has its own network namespace.

### A2. "Failed to configure a DataSource: 'url' attribute is not specified"
- **Situation:** a new service with `spring-boot-starter-data-jpa` fails to start in CI.
- **Clues:** the message says no URL and "no embedded datasource could be configured"; locally it works because a developer has a local properties file.
- **Investigate:** 1. Check which profile is active (first log lines). 2. Look for `spring.datasource.url` in the files and environment of that profile.
- **Root cause:** JPA starter on the classpath makes Boot try to build a `DataSource`, but no URL is set for this environment.
- **Fix:** provide the URL through the environment (or Testcontainers in tests):
```yaml
# application.yaml
spring:
  datasource:
    url: ${DB_URL}                 # set per environment; startup fails clearly if missing
    username: ${DB_USER}           # never hard-code real credentials
    password: ${DB_PASSWORD}       # from a secret store
```
- **Prevent:** an integration test in CI that starts the full context with a real database container.

### A3. "Migration checksum mismatch for migration version 3"
- **Situation:** after a merge, the app fails at startup during Flyway migration.
- **Clues:** someone edited `V3__add_status.sql`, which had already run in that database.
- **Investigate:** 1. `git log` on the migration file. 2. Compare with the `flyway_schema_history` table (checksum column).
- **Root cause:** applied migrations must never change; Flyway stores a checksum and refuses to continue when the file differs.
- **Fix:** restore the original V3 and put the change in a new migration:
```sql
-- not run (PostgreSQL): V7__fix_status_default.sql: a new file instead of editing V3
ALTER TABLE orders ALTER COLUMN status SET DEFAULT 'NEW';  -- the intended change
```
- **Prevent:** treat migrations as append-only; a CI step that fails if an existing migration file changes. (`flyway repair` only for local databases, never to hide changes in shared ones.)

### A4. "Schema-validation: missing column [discount] in table [orders]"
- **Situation:** with `spring.jpa.hibernate.ddl-auto=validate`, production fails to start after a deployment.
- **Clues:** a new field `discount` was added to the entity, but no migration adds the column.
- **Investigate:** 1. Compare the entity with the table (`\d orders` in psql). 2. Check that the migration exists and ran (schema history table).
- **Root cause:** the code and the schema are out of step; `validate` caught it at startup (good: it would otherwise fail on the first query).
- **Fix:** add the migration in the same pull request as the entity change:
```sql
-- not run (PostgreSQL): V8__orders_discount.sql
ALTER TABLE orders ADD COLUMN discount NUMERIC(10,2) NOT NULL DEFAULT 0;  -- matches the new entity field
```
- **Prevent:** `ddl-auto=validate` in every environment except throwaway ones, never `update` in production; Testcontainers tests run the real migrations.

### A5. "The dependencies of some of the beans form a cycle"
- **Situation:** after adding a call from `PaymentService` to `OrderService`, startup fails with a box diagram of a cycle.
- **Clues:** `OrderService → PaymentService → OrderService`.
- **Investigate:** 1. Read the cycle in the report. 2. Ask which responsibility is in the wrong class.
- **Root cause:** two beans need each other through constructors; Boot forbids circular references by default.
- **Fix:** move the shared logic to a third bean, or decouple with an event:
```java
// not run: break the cycle with an application event
import org.springframework.context.ApplicationEventPublisher;                 // publishes events
import org.springframework.context.event.EventListener;                       // receives events
import org.springframework.stereotype.Service;                                // service stereotype

record PaymentCompleted(long orderId) {}                                      // the event: a plain record

@Service class PaymentService {                                               // no longer depends on OrderService
    private final ApplicationEventPublisher events;                           // the only dependency
    PaymentService(ApplicationEventPublisher events) { this.events = events; } // constructor injection
    void complete(long orderId) { events.publishEvent(new PaymentCompleted(orderId)); } // announce, don't call
}                                                                             // end class

@Service class OrderStatusUpdater {                                           // reacts to payments
    @EventListener void on(PaymentCompleted e) { /* mark order e.orderId() as paid */ } // decoupled
}                                                                             // end class
```
- **Prevent:** don't set `spring.main.allow-circular-references=true` to hide it; keep dependencies pointing one way (controller → service → repository).

### A6. The app starts and immediately exits with code 0
- **Situation:** `java -jar app.jar` prints the banner, "Started Application in 2.1 seconds", then stops.
- **Clues:** no "Tomcat started on port" line.
- **Investigate:** 1. Check dependencies: is `spring-boot-starter-web` (or webflux) there? 2. Check `spring.main.web-application-type`.
- **Root cause:** without a web server, a Spring Boot app finishes when `main` and runners finish: it's a command-line app.
- **Fix:** add the web starter (or set `spring.main.web-application-type=servlet` if it was set to `none` by mistake):
```xml
<!-- pom.xml -->
<dependency>                                                              <!-- brings embedded Tomcat and Spring MVC -->
    <groupId>org.springframework.boot</groupId>                           <!-- Boot's group -->
    <artifactId>spring-boot-starter-web</artifactId>                      <!-- web starter -->
</dependency>
```
- **Prevent:** a smoke test that starts the jar and calls `/actuator/health`.

### A7. `ClassNotFoundException` / `NoSuchMethodError` right after a dependency upgrade
- **Situation:** after upgrading one library, startup fails with `NoSuchMethodError: 'void com.fasterxml...'` deep inside another library.
- **Clues:** two versions of the same library are on the classpath, or a library was compiled against a newer version than the one you have.
- **Investigate:** 1. `mvn dependency:tree -Dincludes=<group>` (or `gradle dependencies`) to see which versions are pulled and by whom. 2. Check the Boot release notes for the versions Boot manages.
- **Root cause:** a version conflict: you overrode a version that Boot's dependency management chose, or a library brought an incompatible transitive version.
- **Fix:** let Boot's BOM manage versions; remove explicit versions for managed libraries, or exclude the wrong transitive one:
```xml
<!-- pom.xml: remove the hard-coded version so the Boot parent/BOM decides -->
<dependency>                                                              <!-- managed by Spring Boot -->
    <groupId>com.fasterxml.jackson.core</groupId>                         <!-- Jackson 2 group -->
    <artifactId>jackson-databind</artifactId>                             <!-- no <version>: Boot picks a compatible one -->
</dependency>
```
- **Prevent:** upgrade Boot as a whole, read its migration guide, and run the full test suite; a dependency-convergence check in the build.

## B. Beans and dependency injection
> **In one line:** most DI errors are "no bean", "too many beans", "the proxy was skipped" or "a singleton holds state"; the message usually names the type, so start there.
>
> **Picture:** a staffing agency: no candidate for a job, two candidates and nobody chose, or one worker shared by every office.

### B1. "required a bean of type 'PaymentGateway' that could not be found"
- **Situation:** startup fails after moving classes to a new package.
- **Clues:** the class still has `@Component`, but it now lives in `com.shop.integrations` while the main class is in `com.shop.app`.
- **Investigate:** 1. Compare packages: component scanning starts at the main class's package. 2. Run with `--debug` to see conditions if the bean is conditional.
- **Root cause:** the class is outside the scanned packages (or excluded by `@Profile`/`@Conditional...`).
- **Fix:** put the main class in the root package:
```java
// not run: the main class sits at the top of the package tree
package com.shop;                                                             // root package: scans com.shop.** (app, integrations, ...)

import org.springframework.boot.SpringApplication;                            // launcher
import org.springframework.boot.autoconfigure.SpringBootApplication;          // scan + auto-configuration

@SpringBootApplication                                                        // component scan starts here
public class ShopApplication {                                                // main class
    public static void main(String[] args) { SpringApplication.run(ShopApplication.class, args); } // start
}                                                                             // end class
```
- **Prevent:** one root package per application; a context-loads test in CI.

### B2. "required a single bean, but 2 were found"
- **Situation:** a second implementation of `NotificationSender` (SMS) is added, and startup fails where `NotificationSender` is injected.
- **Clues:** the message lists `emailSender` and `smsSender`.
- **Investigate:** decide whether there's a sensible default, or whether the caller must choose each time.
- **Root cause:** Spring can't guess which of two candidates you want.
- **Fix:** mark a default and name the other where needed, or inject all of them:
```java
// not run: a default plus explicit choice
import java.util.Map;                                                         // all beans by name
import org.springframework.beans.factory.annotation.Qualifier;                // pick by name
import org.springframework.context.annotation.Primary;                        // the default
import org.springframework.stereotype.Component;                              // component stereotype
import org.springframework.stereotype.Service;                                // service stereotype

interface NotificationSender { void send(String to, String text); }           // the contract
@Primary @Component("emailSender") class EmailSender implements NotificationSender { public void send(String to, String t) {} } // default
@Component("smsSender") class SmsSender implements NotificationSender { public void send(String to, String t) {} } // alternative

@Service class AlertService {                                                 // needs a specific one
    private final NotificationSender sms;                                     // explicitly SMS
    AlertService(@Qualifier("smsSender") NotificationSender sms) { this.sms = sms; } // named choice
}                                                                             // end class

@Service class Broadcast {                                                    // wants every channel
    private final Map<String, NotificationSender> senders;                    // bean name -> sender
    Broadcast(Map<String, NotificationSender> senders) { this.senders = senders; } // Spring fills the map
}                                                                             // end class
```
- **Prevent:** when adding a second implementation, search for every injection point of the interface.

### B3. Users see each other's data now and then
- **Situation:** under load, a customer sees another customer's name on the checkout page.
- **Clues:** can't reproduce with one user; happens only with concurrent traffic.
- **Investigate:** 1. Search singletons (`@Service`, `@Component`, `@RestController`) for mutable fields that are written during a request. 2. Check prototype beans injected into singletons.
- **Root cause:** a singleton holds per-request data in a field, shared by all threads.
- **Fix:** keep request data in local variables and parameters:
```java
// not run: stateless service
import org.springframework.stereotype.Service;                                // service stereotype

@Service class CheckoutService {                                              // one instance for all requests
    // private Customer current;  <- the bug: shared by every thread
    Receipt checkout(Customer customer, Cart cart) {                          // everything comes in as parameters
        Money total = cart.total();                                           // local variable: one per call
        return new Receipt(customer.name(), total);                           // nothing stored in fields
    }                                                                         // end checkout
}                                                                             // end class
```
- **Prevent:** a review rule: singletons have only `final` fields set in the constructor.

### B4. `@Transactional` / `@Cacheable` / `@Async` silently does nothing
- **Situation:** a method annotated `@Transactional(propagation = REQUIRES_NEW)` doesn't commit separately; a `@Cacheable` method hits the database every time.
- **Clues:** the annotated method is called from another method **in the same class**, or it is `private`/`final`.
- **Investigate:** 1. Put a breakpoint and look at the stack: is there a proxy (`CglibAopProxy`) frame? 2. Check the method's visibility.
- **Root cause:** these features work through a proxy around the bean; calls inside the object (`this.method()`) never pass through it.
- **Fix:** move the method to another bean and call it through injection:
```java
// not run: call through another bean so the proxy applies
import org.springframework.stereotype.Service;                                // service stereotype
import org.springframework.transaction.annotation.Propagation;                // propagation options
import org.springframework.transaction.annotation.Transactional;              // transaction proxy

@Service class AuditService {                                                 // separate bean = separate proxy
    @Transactional(propagation = Propagation.REQUIRES_NEW)                    // its own transaction
    public void record(String event) { /* insert audit row */ }               // public, called from outside
}                                                                             // end class

@Service class OrderService {                                                 // the caller
    private final AuditService audit;                                         // injected proxy
    OrderService(AuditService audit) { this.audit = audit; }                  // constructor injection
    @Transactional public void place(Order o) { /* save order */ audit.record("placed " + o.id()); } // goes through the proxy
}                                                                             // end class
```
- **Prevent:** know the proxy rules; tests that check the behaviour (a rollback test, a cache-hit test).

### B5. A bean you defined replaces Boot's auto-configuration and things break elsewhere
- **Situation:** you added your own `ObjectMapper` bean to register one module; now dates in every API response changed format.
- **Clues:** `spring.jackson.*` properties stopped working at the same time.
- **Investigate:** 1. Check the conditions report (`--debug`): the Jackson auto-configuration shows "did not match: found bean". 2. Diff a response before and after.
- **Root cause:** Boot's auto-configured beans are `@ConditionalOnMissingBean`; defining your own makes Boot back off completely.
- **Fix:** customise Boot's bean instead of replacing it:
```java
// not run: extend the auto-configured Jackson 3 JsonMapper (Boot 4)
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer; // Boot 4 customizer
import org.springframework.context.annotation.Bean;                          // bean method
import org.springframework.context.annotation.Configuration;                 // config class

@Configuration class JacksonConfig {                                         // keeps Boot's mapper
    @Bean JsonMapperBuilderCustomizer moneyModule() {                         // adds to it
        return builder -> builder.addModule(new MoneyModule());              // one extra module, all spring.jackson.* still apply
    }                                                                         // end bean
}                                                                             // end class
```
- **Prevent:** prefer `*Customizer` beans and properties over replacing auto-configured beans; read the conditions report after adding infrastructure beans.

### B6. `NullPointerException` on an `@Autowired` field
- **Situation:** `orderRepository` is `null` inside a class, causing an NPE.
- **Clues:** the class was created with `new OrderHelper()` somewhere, or it's a static field.
- **Investigate:** find where the object is created; Spring injects only into objects it creates.
- **Root cause:** an object made with `new` (or a static field) is invisible to Spring.
- **Fix:** make it a bean and inject it via the constructor:
```java
// not run: constructor injection, never new for beans
import org.springframework.stereotype.Component;                              // component stereotype

@Component class OrderHelper {                                                // a bean now
    private final OrderRepository repo;                                       // final: must be provided
    OrderHelper(OrderRepository repo) { this.repo = repo; }                   // Spring passes it in
}                                                                             // end class
// callers inject OrderHelper instead of calling new OrderHelper()
```
- **Prevent:** constructor injection with `final` fields (a missing dependency fails at startup, not at runtime).

### B7. A prototype bean behaves like a singleton
- **Situation:** a `@Scope("prototype")` `ReportBuilder` keeps rows from the previous report.
- **Clues:** it's injected into a singleton service once.
- **Investigate:** check where it's injected: a singleton gets one prototype instance at creation, forever.
- **Root cause:** prototype scope means "new instance per injection", not "per method call".
- **Fix:** ask for a fresh instance each time with `ObjectProvider`:
```java
// not run: a new prototype per use
import org.springframework.beans.factory.ObjectProvider;                      // lazy lookup
import org.springframework.stereotype.Service;                                // service stereotype

@Service class ReportService {                                                // singleton
    private final ObjectProvider<ReportBuilder> builders;                     // a factory, not an instance
    ReportService(ObjectProvider<ReportBuilder> builders) { this.builders = builders; } // injected once
    Report monthly() { return builders.getObject().addRows(load()).build(); } // a brand-new builder every call
}                                                                             // end class
```
- **Prevent:** prefer plain objects (`new ReportBuilder()`) for short-lived helpers; use prototype beans only when they need injection.

## C. Configuration and profiles
> **In one line:** Spring takes each property from the highest-priority source that sets it; most config bugs are a wrong profile, a misspelled key or a higher source overriding the file you edited.
>
> **Picture:** sticky notes on a fridge: the note on top wins, and you edited one underneath.

### C1. Production connected to the test database
- **Situation:** after a deployment, production orders appear in the test database.
- **Clues:** the startup log says `No active profile set, falling back to 1 default profile: "default"`.
- **Investigate:** 1. Read the first log lines for active profiles. 2. Check the deployment for `SPRING_PROFILES_ACTIVE`. 3. Look at what `application.properties` (the default file) contains.
- **Root cause:** the profile wasn't set, and the default file contained a real (test) database URL.
- **Fix:** set the profile in the deployment and keep the default file free of real environments:
```yaml
# Kubernetes deployment (excerpt)
env:
  - name: SPRING_PROFILES_ACTIVE       # the profile for this environment
    value: prod                        # loads application-prod.yaml on top of application.yaml
  - name: DB_URL                       # the real URL comes from the environment
    valueFrom: { secretKeyRef: { name: orders-db, key: url } }  # a secret, not a file in Git
```
- **Prevent:** fail startup when no profile is active in deployed environments; no real URLs in `application.yaml`.

### C2. You changed a property and nothing happened
- **Situation:** you set `shop.checkout-timeout=10s` in `application.properties`, but the app still uses 5 s.
- **Clues:** the container has an environment variable `SHOP_CHECKOUTTIMEOUT=5s`, or a command-line argument.
- **Investigate:** 1. `/actuator/env/shop.checkout-timeout` (secured) shows which property source supplied the value. 2. List env vars in the container.
- **Root cause:** command-line arguments and environment variables beat `application.properties` in Spring's property order.
- **Fix:** change the value where it really comes from (or remove the override). Keep the binding typed:
```java
// not run: typed, validated properties
import jakarta.validation.constraints.NotNull;                                // required value
import java.time.Duration;                                                    // "10s" binds to a Duration
import org.springframework.boot.context.properties.ConfigurationProperties;   // binds shop.*
import org.springframework.validation.annotation.Validated;                   // validate at startup

@Validated                                                                    // startup fails if invalid
@ConfigurationProperties(prefix = "shop")                                     // shop.checkout-timeout
record ShopProperties(@NotNull Duration checkoutTimeout) {}                   // relaxed binding: checkout-timeout, CHECKOUTTIMEOUT
```
- **Prevent:** one documented place per setting per environment; log the effective values of important settings at startup (never secrets).

### C3. A secret was committed to Git
- **Situation:** a scan finds `spring.datasource.password=Prod#2026` in the repository history.
- **Clues:** it's in `application-prod.properties`, committed months ago.
- **Investigate:** 1. Find every place the secret is used. 2. Check access logs for misuse.
- **Root cause:** secrets kept in configuration files under version control.
- **Fix:** **rotate the secret first** (assume it's leaked), then read it from the environment or a secret store:
```properties
# application-prod.properties: no secret values, only references
spring.datasource.password=${DB_PASSWORD}
```
- **Prevent:** secret scanning in CI and pre-commit hooks; secrets only in a vault or the platform's secret objects; removing it from history doesn't un-leak it.

### C4. A YAML value changes meaning
- **Situation:** `feature.beta: on` disables the feature in one service, and `version: 1.10` arrives as `1.1`.
- **Clues:** the values are unquoted in YAML.
- **Investigate:** print the bound value at startup or read `/actuator/configprops` (secured).
- **Root cause:** YAML converts unquoted values: `on/off/yes/no` can become booleans and `1.10` a number.
- **Fix:** quote values that are strings:
```yaml
feature:
  beta: "on"            # a string, exactly as written
version: "1.10"         # not the number 1.1
zip: "02134"            # keeps the leading zero
```
- **Prevent:** prefer typed properties (`boolean enabled`) with clear values (`true`/`false`), and quote everything that is really text.

### C5. A profile-specific bean is missing in one environment
- **Situation:** `staging` fails with "no bean of type StorageClient", while `prod` works.
- **Clues:** `S3StorageClient` is `@Profile("prod")`, `LocalStorageClient` is `@Profile("dev")`; nothing covers `staging`.
- **Investigate:** list profiles per environment and the `@Profile` annotations of each implementation.
- **Root cause:** profiles were used as environment names, so a new environment matched nothing.
- **Fix:** select by a property that every environment sets, with a safe default:
```java
// not run: choose by property instead of environment name
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // property condition
import org.springframework.stereotype.Component;                              // component stereotype

@Component @ConditionalOnProperty(name = "storage.type", havingValue = "s3")  // storage.type=s3
class S3StorageClient implements StorageClient { }                            // cloud storage

@Component @ConditionalOnProperty(name = "storage.type", havingValue = "local", matchIfMissing = true) // the default
class LocalStorageClient implements StorageClient { }                         // disk storage
```
- **Prevent:** profiles for *capabilities* (`s3`, `kafka`) or a property per choice; a startup test per environment's configuration.

### C6. Config works locally, fails in the container: file not found
- **Situation:** the app reads `src/main/resources/templates/invoice.html` with `new File(...)` and fails in the Docker image.
- **Clues:** works in the IDE, `FileNotFoundException` from the jar.
- **Investigate:** list the jar contents (`jar tf app.jar | grep invoice`): the file is inside the jar, not on disk.
- **Root cause:** files packed in a jar are classpath resources, not files.
- **Fix:** read it as a resource stream:
```java
// not run: read from the classpath, which works inside a jar
import java.io.InputStream;                                                   // a stream, not a File
import java.nio.charset.StandardCharsets;                                     // decode
import org.springframework.core.io.ClassPathResource;                         // classpath resource

class InvoiceTemplate {                                                       // loads the template
    String load() throws java.io.IOException {                                // read once at startup
        try (InputStream in = new ClassPathResource("templates/invoice.html").getInputStream()) { // inside the jar
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);     // the content
        }                                                                     // closes the stream
    }                                                                         // end load
}                                                                             // end class
```
- **Prevent:** never use `new File("src/...")`; test the built jar (or image), not only the IDE.

### C7. Time zone differences between environments
- **Situation:** a daily report shows yesterday's orders on the server but today's on a developer's laptop.
- **Clues:** the server runs in UTC, the laptop in IST; the code uses `LocalDate.now()`.
- **Investigate:** log `ZoneId.systemDefault()` at startup in each environment; find calls to `now()` without a clock or zone.
- **Root cause:** dates depend on the JVM's default time zone.
- **Fix:** store instants in UTC and convert with an explicit business zone and an injected `Clock`:
```java
// not run: explicit zone and clock
import java.time.*;                                                           // Clock, ZoneId, LocalDate
import org.springframework.context.annotation.Bean;                           // bean method
import org.springframework.context.annotation.Configuration;                  // config class

@Configuration class TimeConfig {                                             // one clock for the app
    @Bean Clock clock() { return Clock.systemUTC(); }                         // tests replace it with Clock.fixed(...)
}                                                                             // end class

class ReportDates {                                                           // business dates
    static final ZoneId BUSINESS = ZoneId.of("Asia/Kolkata");                 // the zone the business works in
    static LocalDate today(Clock clock) { return LocalDate.now(clock.withZone(BUSINESS)); } // explicit, testable
}                                                                             // end class
```
- **Prevent:** UTC for storage and servers, explicit zones in business logic, tests around midnight.

## D. REST and validation
> **In one line:** the HTTP status code tells you which layer refused the request: 404 mapping, 405 method, 415/406 content types, 400 binding or validation, 500 your code.
>
> **Picture:** a post office counter: wrong address (404), wrong window (405), a parcel in a language they don't read (415), a form filled in wrongly (400), or the clerk dropped it (500).

### D1. New endpoint returns 404
- **Situation:** `GET /api/v2/orders` returns 404 although the controller method exists.
- **Clues:** no log line from the controller; other endpoints work.
- **Investigate:** 1. Check `/actuator/mappings` (secured) or the startup log at DEBUG for `RequestMappingHandlerMapping`: is the path registered? 2. Compare the class-level and method-level paths and the context path (`server.servlet.context-path`).
- **Root cause:** usually a path typo, a missing class-level `@RequestMapping` prefix, the controller outside the scanned package, or `@Controller` without `@ResponseBody` returning a view name that doesn't exist.
- **Fix:** make the mapping explicit:
```java
// not run: explicit, complete mapping
import java.util.List;                                                        // response type
import org.springframework.web.bind.annotation.*;                             // REST annotations

@RestController                                                               // @Controller + @ResponseBody
@RequestMapping("/api/v2/orders")                                             // class-level prefix
class OrderV2Controller {                                                     // in a scanned package
    @GetMapping List<OrderDto> list() { return List.of(); }                   // GET /api/v2/orders
}                                                                             // end class
```
- **Prevent:** a `@WebMvcTest` per controller that calls each path.

### D2. 415 Unsupported Media Type from one client only
- **Situation:** `POST /orders` works in Postman but returns 415 from a partner's system.
- **Clues:** the partner sends `Content-Type: text/plain` (or none).
- **Investigate:** log the request headers at the gateway or with a debug filter for that partner.
- **Root cause:** `@RequestBody` with JSON needs `Content-Type: application/json`; no converter reads `text/plain` into your DTO.
- **Fix:** ask the client to send the right header; if you must accept it, declare it deliberately (`consumes = {"application/json", "text/plain"}` plus a converter). Return a helpful problem body:
```java
// not run: a clear 415 message
import org.springframework.http.*;                                            // ProblemDetail, HttpStatus
import org.springframework.web.HttpMediaTypeNotSupportedException;           // the exception
import org.springframework.web.bind.annotation.*;                             // advice annotations

@RestControllerAdvice class MediaTypeAdvice {                                 // global handler
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)               // 415
    ProblemDetail unsupported(HttpMediaTypeNotSupportedException e) {         // build the body
        ProblemDetail p = ProblemDetail.forStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE); // status 415
        p.setDetail("Send Content-Type: application/json (got " + e.getContentType() + ")"); // tells the client what to do
        return p;                                                             // RFC 9457 problem JSON
    }                                                                         // end handler
}                                                                             // end class
```
- **Prevent:** API docs (OpenAPI) that state media types; contract tests with partners.

### D3. Invalid data saved despite validation annotations
- **Situation:** orders with quantity 0 are in the database although `@Min(1)` is on the DTO.
- **Clues:** no 400 responses at all in the logs.
- **Investigate:** 1. Is `spring-boot-starter-validation` on the classpath? 2. Is `@Valid` on the `@RequestBody` parameter? 3. Is the field inside a nested object or list without `@Valid` on it?
- **Root cause:** validation only cascades where `@Valid` is placed, and nothing validates without the validation starter.
- **Fix:**
```java
// not run: validation that really runs, including nested lines
import jakarta.validation.Valid;                                              // cascade
import jakarta.validation.constraints.*;                                      // constraints
import java.util.List;                                                        // lines
import org.springframework.web.bind.annotation.*;                             // REST annotations

record OrderLine(@NotBlank String sku, @Min(1) int quantity) {}               // rules per line
record CreateOrder(@NotEmpty List<@Valid OrderLine> lines) {}                 // @Valid on the element type cascades

@RestController class Orders {                                                // controller
    @PostMapping("/orders") void create(@Valid @RequestBody CreateOrder body) { } // @Valid triggers validation -> 400
}                                                                             // end class
```
- **Prevent:** add the validation starter in every web service template; tests that post invalid nested data.

### D4. Clients receive 500 with internal details
- **Situation:** a pentest shows responses like `500 ... could not execute statement; SQL [n/a]; constraint [uk_email]`.
- **Clues:** an `@ExceptionHandler(Exception.class)` returns `e.getMessage()`.
- **Investigate:** search handlers for `getMessage()` in responses; check `server.error.include-message`/`include-stacktrace`.
- **Root cause:** internal exception messages leak to clients, and a duplicate email (a client error) is reported as 500.
- **Fix:** map known exceptions to proper statuses with safe messages; log the details with a reference:
```java
// not run: safe error responses
import java.util.UUID;                                                        // reference ids
import org.slf4j.*;                                                           // logging
import org.springframework.dao.DataIntegrityViolationException;              // constraint violations
import org.springframework.http.*;                                            // ProblemDetail
import org.springframework.web.bind.annotation.*;                             // advice

@RestControllerAdvice class ErrorsAdvice {                                    // global handler
    private static final Logger log = LoggerFactory.getLogger(ErrorsAdvice.class); // logger
    @ExceptionHandler(DataIntegrityViolationException.class)                  // e.g. duplicate email
    ProblemDetail conflict() { return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Email already registered"); } // 409, no SQL
    @ExceptionHandler(Exception.class)                                        // anything unexpected
    ProblemDetail unexpected(Exception e) {                                   // last resort
        String ref = UUID.randomUUID().toString().substring(0, 8);            // short reference
        log.error("Unexpected error ref={}", ref, e);                         // full details only in logs
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong"); // generic text
        p.setProperty("reference", ref);                                      // support can find the log line
        return p;                                                             // safe body
    }                                                                         // end handler
}                                                                             // end class
```
- **Prevent:** keep `server.error.include-stacktrace=never` (the default), check unique constraints in tests, review handlers.

### D5. Bad JSON returns 500 instead of 400
- **Situation:** `{"quantity": "abc"}` or a missing brace returns 500.
- **Clues:** the log shows `HttpMessageNotReadableException` reaching the catch-all handler.
- **Investigate:** check which handler produced the 500.
- **Root cause:** a catch-all `Exception` handler swallows framework exceptions that Spring would map to 400.
- **Fix:** extend `ResponseEntityExceptionHandler` so Spring's standard exceptions keep their correct statuses, and add your own handlers next to it:
```java
// not run: keep Spring's standard mappings (400, 405, 415, ...)
import org.springframework.web.bind.annotation.RestControllerAdvice;          // advice
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler; // standard mappings

@RestControllerAdvice                                                         // global
class ApiErrors extends ResponseEntityExceptionHandler {                      // handles MVC exceptions with ProblemDetail
    // add handlers for your own exceptions here; Exception.class last and narrow
}                                                                             // end class
```
- **Prevent:** tests posting malformed JSON and wrong types; `spring.mvc.problemdetails.enabled=true` for consistent bodies.

### D6. A `PATCH` can't clear a field
- **Situation:** `PATCH /customers/7 {"phone": null}` doesn't remove the phone number.
- **Clues:** the handler copies only non-null DTO fields.
- **Investigate:** read the merge code; a DTO can't tell "absent" from "null".
- **Root cause:** with a plain DTO, a missing field and an explicit `null` both become `null`.
- **Fix:** use JSON Merge Patch semantics: read the body as a tree and check which keys are present:
```java
// not run: distinguish "absent" from "null" with a JSON tree (Jackson 3 in Boot 4)
import tools.jackson.databind.JsonNode;                                       // Jackson 3 tree model
import org.springframework.web.bind.annotation.*;                             // REST annotations

@RestController class CustomerPatch {                                         // controller
    @PatchMapping(path = "/customers/{id}", consumes = "application/merge-patch+json") // RFC 7396
    void patch(@PathVariable long id, @RequestBody JsonNode body) {           // raw tree, keys preserved
        if (body.has("phone")) {                                              // the key was sent
            String phone = body.get("phone").isNull() ? null : body.get("phone").asString(); // null means remove
            // customers.updatePhone(id, phone);
        }                                                                     // absent key: leave unchanged
    }                                                                         // end patch
}                                                                             // end class
```
- **Prevent:** define PATCH semantics in the API contract and test "set", "clear" and "leave unchanged".

### D7. Duplicate orders after client retries
- **Situation:** during a network blip, some customers were charged twice.
- **Clues:** two `POST /payments` with the same body seconds apart; the client retried after a timeout.
- **Investigate:** match the duplicate requests in logs by customer and amount; check the client's retry policy.
- **Root cause:** `POST` isn't idempotent; a retry after a lost response repeats the action.
- **Fix:** an `Idempotency-Key` header stored with a unique constraint; a repeated key returns the first result:
```java
// not run: idempotent POST
import org.springframework.http.ResponseEntity;                               // response
import org.springframework.web.bind.annotation.*;                             // REST annotations

@RestController class Payments {                                              // controller
    private final PaymentService service;                                     // business logic
    Payments(PaymentService service) { this.service = service; }              // injection
    @PostMapping("/payments")                                                 // create a payment
    ResponseEntity<PaymentDto> pay(@RequestHeader("Idempotency-Key") String key, @RequestBody PayRequest req) { // key required
        return service.findByKey(key)                                         // seen this key before?
                .map(ResponseEntity::ok)                                      // yes: return the original result
                .orElseGet(() -> ResponseEntity.status(201).body(service.payOnce(key, req))); // no: do it once (unique index on key)
    }                                                                         // end pay
}                                                                             // end class
```
- **Prevent:** idempotency keys for every non-idempotent operation that clients retry; a unique constraint so concurrent retries can't both succeed.

## E. JPA, lazy loading and transactions
> **In one line:** most JPA incidents are too many queries (N+1), queries at the wrong time (lazy loading outside a transaction), or transactions that don't do what the annotation seems to say.
>
> **Picture:** a librarian who fetches one book per trip, who's gone home when you ask for the next chapter, or who forgets to file the paperwork.

### E1. N+1 queries make a list page slow
- **Situation:** `GET /orders` takes 3 seconds for 100 orders.
- **Clues:** the SQL log (or `hibernate.generate_statistics`) shows 1 query for orders plus 100 `select ... from customer where id=?`.
- **Investigate:** 1. Enable SQL logging in a test (`logging.level.org.hibernate.SQL=debug`). 2. Count statements per request. 3. Find the lazy association touched in the loop (often while building DTOs).
- **Root cause:** each order's lazy `customer` is loaded separately when accessed.
- **Fix:** fetch what the page needs in one query:
```java
// not run: fetch the association with the orders
import java.util.List;                                                        // results
import org.springframework.data.jpa.repository.*;                             // EntityGraph, Query, JpaRepository

interface OrderRepository extends JpaRepository<Order, Long> {                // repository
    @EntityGraph(attributePaths = "customer")                                 // join the customer in the same query
    List<Order> findByStatus(String status);                                  // 1 query instead of N+1
    @Query("select new com.shop.OrderRow(o.id, c.name, o.total) from Order o join o.customer c where o.status = :s") // DTO projection
    List<OrderRow> rows(String s);                                            // only the columns the page shows
}                                                                             // end interface
```
- **Prevent:** a test that asserts the number of statements per endpoint; `spring.jpa.properties.hibernate.default_batch_fetch_size=50` as a safety net.

### E2. `LazyInitializationException: could not initialize proxy - no Session`
- **Situation:** after setting `spring.jpa.open-in-view=false`, the order details endpoint fails.
- **Clues:** the exception happens while Jackson serialises `order.getLines()` in the controller.
- **Investigate:** find which lazy association is accessed after the service method (and its transaction) has returned.
- **Root cause:** lazy associations need an open persistence context; the transaction ended in the service.
- **Fix:** load what the response needs inside the service and return a DTO:
```java
// not run: build the DTO inside the transaction
import org.springframework.stereotype.Service;                                // service
import org.springframework.transaction.annotation.Transactional;              // transaction

@Service class OrderQueries {                                                 // read side
    private final OrderRepository repo;                                       // repository
    OrderQueries(OrderRepository repo) { this.repo = repo; }                  // injection
    @Transactional(readOnly = true)                                           // persistence context open here
    OrderDetailsDto details(long id) {                                        // returns a DTO, not the entity
        Order o = repo.findWithLinesById(id).orElseThrow();                   // join fetch lines (entity graph)
        return OrderDetailsDto.from(o);                                       // all lazy data read before returning
    }                                                                         // end details
}                                                                             // end class
```
- **Prevent:** keep `open-in-view=false`, return DTOs from services, never serialise entities.

### E3. Transaction doesn't roll back on a checked exception
- **Situation:** a payment fails with `PaymentDeclinedException`, but the order row stays in the database.
- **Clues:** `PaymentDeclinedException extends Exception` (checked).
- **Investigate:** check the exception type and the `@Transactional` attributes.
- **Root cause:** by default Spring rolls back only on unchecked exceptions (`RuntimeException`, `Error`); checked exceptions commit.
- **Fix:**
```java
// not run: roll back on the checked exception too
import org.springframework.transaction.annotation.Transactional;              // transaction

class CheckoutService {                                                       // service
    @Transactional(rollbackFor = PaymentDeclinedException.class)              // include the checked exception
    public void checkout(Cart cart) throws PaymentDeclinedException {         // public, called through the proxy
        // save order, then charge; a decline now rolls the order back
    }                                                                         // end checkout
}                                                                             // end class
```
- **Prevent:** prefer unchecked business exceptions; a test that asserts the row is gone after a failure (with a real commit path, not only a rolled-back test).

### E4. Exception caught inside the method: nothing rolls back
- **Situation:** an insert fails halfway through an import, the code logs the error, and half the data is committed.
- **Clues:** `try { ... } catch (Exception e) { log.error(...) }` inside the `@Transactional` method.
- **Investigate:** search for catches inside transactional methods.
- **Root cause:** the proxy only sees exceptions that leave the method; a swallowed exception means "success, commit".
- **Fix:** let it propagate, or mark the transaction for rollback explicitly:
```java
// not run: either rethrow or mark rollback-only
import org.springframework.transaction.annotation.Transactional;              // transaction
import org.springframework.transaction.interceptor.TransactionAspectSupport;  // current transaction status

class ImportService {                                                         // service
    @Transactional public void importAll(java.util.List<Row> rows) {          // one transaction
        try { rows.forEach(this::insert); }                                   // may fail midway
        catch (RuntimeException e) {                                          // we want to log it
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly(); // still roll everything back
            throw e;                                                          // and tell the caller (preferred)
        }                                                                     // end catch
    }                                                                         // end importAll
    void insert(Row r) { }                                                    // insert one row
}                                                                             // end class
```
- **Prevent:** don't catch inside transactional methods unless you decide the outcome deliberately.

### E5. "Transaction silently rolled back because it has been marked as rollback-only"
- **Situation:** checkout fails with `UnexpectedRollbackException` when one optional step (a loyalty-points update) fails, even though the caller caught that exception.
- **Clues:** both methods are `@Transactional` (REQUIRED), in different beans.
- **Investigate:** see which inner method threw and that it joined the outer transaction.
- **Root cause:** the inner method's exception marked the *shared* transaction rollback-only; catching it in the outer method can't undo that, so the commit fails.
- **Fix:** run the optional step in its own transaction (or don't make it transactional and handle errors without throwing through the proxy):
```java
// not run: the optional step gets its own transaction
import org.springframework.stereotype.Service;                                // service
import org.springframework.transaction.annotation.*;                          // Transactional, Propagation

@Service class LoyaltyService {                                               // separate bean
    @Transactional(propagation = Propagation.REQUIRES_NEW)                    // independent: its failure doesn't poison checkout
    public void addPoints(long customerId, int points) { }                    // may throw
}                                                                             // end class
// in CheckoutService: try { loyalty.addPoints(id, 10); } catch (RuntimeException e) { log.warn(...); }
```
- **Prevent:** decide for each step whether it must succeed with the main work; better still, do optional work after commit (event + `@TransactionalEventListener`).

### E6. Lost updates when two people edit the same order
- **Situation:** two support agents edit order 42; one agent's change disappears.
- **Clues:** both saved within a minute; no error shown.
- **Investigate:** check the audit trail and whether the entity has a `@Version`.
- **Root cause:** last write wins: the second save overwrote the first without noticing.
- **Fix:** optimistic locking:
```java
// not run: optimistic locking
import jakarta.persistence.*;                                                 // JPA annotations

@Entity class Order {                                                         // entity
    @Id Long id;                                                              // key
    @Version long version;                                                    // checked on update: "where id=? and version=?"
    String note;                                                              // editable field
}                                                                             // end class
// a stale save throws ObjectOptimisticLockingFailureException -> map it to 409 Conflict and ask the user to reload
```
- **Prevent:** `@Version` on entities that users edit; send the version (or an ETag) to the client and back with `If-Match`.

### E7. A batch import is slow and memory keeps growing
- **Situation:** importing 1 million rows takes hours and the heap grows until OOM.
- **Clues:** one transaction, `save()` per row, `GenerationType.IDENTITY` ids.
- **Investigate:** watch heap and SQL statements: every entity stays in the persistence context, and IDENTITY prevents JDBC batching.
- **Root cause:** the persistence context grows without limit, and inserts go one by one.
- **Fix:** batch, flush and clear in chunks; use a sequence for ids:
```java
// not run: chunked inserts
import jakarta.persistence.EntityManager;                                     // JPA
import org.springframework.transaction.annotation.Transactional;              // transaction

class BulkImport {                                                            // importer
    private final EntityManager em;                                           // injected
    BulkImport(EntityManager em) { this.em = em; }                            // constructor
    @Transactional public void importChunk(java.util.List<Product> chunk) {   // one transaction per chunk (e.g. 1,000 rows)
        for (int i = 0; i < chunk.size(); i++) {                              // each row
            em.persist(chunk.get(i));                                         // queued
            if (i % 50 == 49) { em.flush(); em.clear(); }                     // send a JDBC batch, free memory
        }                                                                     // end rows
    }                                                                         // end importChunk
}                                                                             // end class
// application.yaml: spring.jpa.properties.hibernate.jdbc.batch_size: 50, order_inserts: true; ids from a SEQUENCE
```
- **Prevent:** for very large loads, use JDBC batch or the database's bulk tools (`COPY`); measure with production-sized data.

### E8. Entity changes are saved without calling `save()`
- **Situation:** a read endpoint "formats" a customer name on the entity, and the database changes.
- **Clues:** the change is in a `@Transactional` method; an `UPDATE` appears in the SQL log at commit.
- **Investigate:** look for setters called on managed entities.
- **Root cause:** dirty checking: managed entities are compared at flush, and changes are written automatically.
- **Fix:** don't modify entities for display; map to a DTO. Mark read methods read-only:
```java
// not run: read-only and DTO mapping
import org.springframework.transaction.annotation.Transactional;              // transaction

class CustomerQueries {                                                       // read side
    @Transactional(readOnly = true)                                           // Hibernate skips dirty checking/flush for this session
    public CustomerDto get(long id, CustomerRepository repo) {                // returns a DTO
        Customer c = repo.findById(id).orElseThrow();                         // managed entity
        return new CustomerDto(c.getId(), c.getName().toUpperCase());         // format the copy, not the entity
    }                                                                         // end get
}                                                                             // end class
```
- **Prevent:** entities change only in command methods; reads return DTOs.

### E9. Remote call inside a transaction holds locks and connections
- **Situation:** order placement calls the payment API inside `@Transactional`; when the API is slow, the whole app slows down.
- **Clues:** `hikaricp_connections_active` at max while the payment API latency rises; database shows "idle in transaction" sessions.
- **Investigate:** a trace of a slow request shows the DB connection held during the HTTP call.
- **Root cause:** the connection (and row locks) are held for the duration of the remote call.
- **Fix:** split the work: short transaction → remote call → short transaction, with a state machine or an outbox:
```java
// not run: no network calls inside a transaction
class PlaceOrder {                                                            // orchestration (not transactional itself)
    private final OrderTx tx; private final PaymentClient payments;           // collaborators
    PlaceOrder(OrderTx tx, PaymentClient payments) { this.tx = tx; this.payments = payments; } // injection
    void place(Cart cart) {                                                   // the flow
        long id = tx.createPending(cart);                                     // transaction 1: order PENDING (fast)
        PaymentResult r = payments.charge(id, cart.total());                  // remote call, no DB connection held
        tx.finish(id, r);                                                     // transaction 2: PAID or FAILED (fast)
    }                                                                         // end place
}                                                                             // end class
```
- **Prevent:** a review rule: no HTTP, messaging waits or sleeps inside `@Transactional`; alert on long transactions.

## F. Connection pool exhaustion
> **In one line:** "Connection is not available, request timed out after 30000ms" means every connection in the pool was busy for 30 seconds; find *why* they're busy before making the pool bigger.
>
> **Picture:** a restaurant with 10 tables: adding tables doesn't help if diners never leave.

### F1. Requests hang for 30 seconds and then fail under load
- **Situation:** at peak, requests wait 30 s and fail with `SQLTransientConnectionException: HikariPool-1 - Connection is not available, request timed out after 30000ms`.
- **Clues:** `hikaricp_connections_pending` > 0, `active` = maximum (default 10); CPU is low.
- **Investigate:** 1. Take a thread dump (`/actuator/threaddump`, secured) during the problem: what are the threads *holding* connections doing (slow query? HTTP call? waiting for a lock?). 2. Look at slow-query logs and `hikaricp_connections_usage_seconds`. 3. Check for long transactions.
- **Root cause:** connections held too long (slow queries, remote calls in transactions, big transactions) or leaked.
- **Fix:** shorten what holds connections (indexes, move remote calls out, smaller transactions); then size the pool from measurements:
```yaml
spring:
  datasource:
    hikari:
      maximum-pool-size: 20          # sized from measurements, and the database's max_connections / number of instances
      connection-timeout: 3000       # fail fast (3 s) instead of piling up threads for 30 s
      leak-detection-threshold: 20000 # logs a stack trace when a connection is held > 20 s (non-prod first)
```
- **Prevent:** alert on pending connections; load tests with realistic traffic.

### F2. A connection leak after a code change
- **Situation:** the pool slowly runs out over hours; restarts "fix" it.
- **Clues:** `active` connections climb and never fall back, even at night.
- **Investigate:** set `leak-detection-threshold`; the log shows the stack trace where the leaked connection was taken.
- **Root cause:** code that takes a connection manually (`dataSource.getConnection()`) and doesn't close it on every path.
- **Fix:** try-with-resources, or let Spring manage connections (`JdbcTemplate`, repositories):
```java
// not run: always close manually obtained connections
import java.sql.*;                                                            // JDBC
import javax.sql.DataSource;                                                  // the pool

class LegacyReport {                                                          // old code path
    private final DataSource ds;                                              // injected pool
    LegacyReport(DataSource ds) { this.ds = ds; }                             // constructor
    int count() throws SQLException {                                         // one query
        try (Connection c = ds.getConnection();                               // returned to the pool on every path
             PreparedStatement ps = c.prepareStatement("select count(*) from orders"); // closed too
             ResultSet rs = ps.executeQuery()) {                              // and the result set
            rs.next(); return rs.getInt(1);                                   // the value
        }                                                                     // all closed here, even on exceptions
    }                                                                         // end count
}                                                                             // end class
```
- **Prevent:** prefer `JdbcTemplate`; static analysis for unclosed resources; leak detection in staging.

### F3. Too many instances × pool size overwhelm the database
- **Situation:** after scaling from 4 to 20 pods, the database refuses connections ("too many clients already").
- **Clues:** each pod has a pool of 20; 20 × 20 = 400 > the database's `max_connections` (say 200).
- **Investigate:** multiply pods × pool size (+ other apps); compare with the database limit.
- **Root cause:** pool size is per instance; scaling out multiplies connections.
- **Fix:** smaller pools per pod (often 5–10 is plenty), or a connection pooler (PgBouncer) in front of the database; cap autoscaling.
- **Prevent:** a capacity rule in the runbook: `pods × pool ≤ database limit − headroom`.

### F4. Pool exhausted by `@Transactional` methods calling slow services
- **Situation:** when the email provider is slow, the API stops serving reads too.
- **Clues:** threads holding connections are in `EmailClient.send` (thread dump).
- **Investigate:** the thread dump shows a DB transaction around an HTTP call.
- **Root cause:** the email is sent inside the transaction, so each slow email holds a connection.
- **Fix:** send after commit, asynchronously:
```java
// not run: side effects after commit
import org.springframework.scheduling.annotation.Async;                       // run on another thread
import org.springframework.stereotype.Component;                              // component
import org.springframework.transaction.event.*;                               // after-commit listener

@Component class OrderEmails {                                                // listener bean
    @Async                                                                    // don't block the request thread
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)        // only if the order really committed
    void on(OrderPlaced e) { /* emailClient.send(...) with a timeout */ }     // no DB connection held
}                                                                             // end class
```
- **Prevent:** "no remote calls in transactions" rule; timeouts on every client.

### F5. Pool waits caused by row locks
- **Situation:** checkout slows to seconds during a flash sale on one product.
- **Clues:** the database shows many sessions waiting on a lock for the same `products` row; connections are held while waiting.
- **Investigate:** check `pg_stat_activity` (wait events) / lock views; find the statement holding the lock.
- **Root cause:** every checkout runs `UPDATE products SET stock = stock - 1 WHERE id = ?` inside a long transaction, serialising on one row.
- **Fix:** keep the locking statement short and last in the transaction, make it conditional, and don't do other work while holding it:
```sql
-- not run (PostgreSQL): one short atomic statement, no read-then-write
UPDATE products SET stock = stock - 1                    -- decrement
WHERE id = :id AND stock > 0;                            -- never below zero; 0 rows updated = sold out
```
- **Prevent:** load-test hot rows; for extreme cases reserve stock in a queue or shard the counter.

### F6. Database restart leaves the app with broken connections
- **Situation:** after a database failover, the first requests fail with "connection reset" or "This connection has been closed".
- **Clues:** errors stop after a minute or two.
- **Investigate:** check Hikari's `max-lifetime` and the database/load balancer idle timeouts.
- **Root cause:** pooled connections pointed at the old server; they're discovered dead only when used.
- **Fix:** keep `max-lifetime` shorter than any network or database idle timeout, and let reads retry once when safe:
```yaml
spring:
  datasource:
    hikari:
      max-lifetime: 1500000      # 25 min: below the proxy/database idle cut-off (e.g. 30 min)
      keepalive-time: 300000     # 5 min: test idle connections periodically
```
- **Prevent:** practise failovers in staging and watch error rates during them.

### F7. Switching to virtual threads caused connection timeouts
- **Situation:** after setting `spring.threads.virtual.enabled=true`, throughput tests fail with "Connection is not available, request timed out after 30000ms".
- **Clues:** before the switch, at most 200 requests ran at once (Tomcat's thread limit); now thousands do, and they all reach the 10-connection pool.
- **Investigate:** Hikari `pending` jumps into the thousands while `active` stays at 10; request latency equals the wait for a connection.
- **Root cause:** virtual threads remove the thread limit, which had been acting as an accidental concurrency limit. The database pool is now the bottleneck, and requests queue for it until the 30 s timeout.
- **Fix:** an explicit limit in front of the database work (`@ConcurrencyLimit` or a semaphore sized near the pool), shorter connection hold times, and a pool sized from Little's law (rate × hold time + headroom) within the database's limit.
- **Prevent:** load test any threading change; alert on pending connections; remember that virtual threads help waiting, not shared resources.

## G. Slow endpoints
> **In one line:** measure where the time goes (trace spans, metrics, thread dumps) before changing anything; the slow part is rarely where you guess.
>
> **Picture:** a slow delivery: was it the warehouse, the van or the traffic? Look at the tracking log, don't guess.

### G1. One endpoint's p99 jumped from 200 ms to 4 s after a release
- **Situation:** dashboards show `http.server.requests` p99 for `/search` at 4 s since this morning's deploy.
- **Clues:** p50 is unchanged; only some requests are slow.
- **Investigate:** 1. Open slow traces for `/search` and see which span is long (DB? HTTP? none = CPU/GC). 2. Diff the release for that path. 3. Compare query plans before and after.
- **Root cause (example):** a new filter `lower(name) like ?` stopped using the index, so large customers' searches scan the table.
- **Fix:** an index that matches the query, or change the query:
```sql
-- not run (PostgreSQL): an expression index matching the new filter
CREATE INDEX idx_products_lower_name ON products (lower(name));  -- usable by lower(name) = ? / LIKE 'abc%' (with text_pattern_ops)
```
- **Prevent:** run `EXPLAIN` in code review for new queries; performance tests with production-sized data; alert on p99 per endpoint.

### G2. Slow because of a downstream service without a timeout
- **Situation:** checkout requests take 30–60 s when the tax service is slow.
- **Clues:** the trace shows a 55 s span for `POST tax-service/calc`; Tomcat threads are all busy.
- **Investigate:** check the HTTP client configuration: no connect/read timeouts set.
- **Root cause:** without timeouts, callers wait as long as the remote side takes, and threads pile up.
- **Fix:** set timeouts on every client:
```java
// not run: RestClient with timeouts
import java.net.http.HttpClient;                                              // JDK client
import java.time.Duration;                                                    // durations
import org.springframework.context.annotation.*;                              // Bean, Configuration
import org.springframework.http.client.JdkClientHttpRequestFactory;           // adapter
import org.springframework.web.client.RestClient;                             // client

@Configuration class TaxClientConfig {                                        // config
    @Bean RestClient taxClient(RestClient.Builder builder) {                  // Boot-provided builder
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build(); // connect timeout 1 s
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(http); // wrap it
        f.setReadTimeout(Duration.ofSeconds(2));                              // response must arrive within 2 s
        return builder.baseUrl("http://tax-service").requestFactory(f).build(); // client with timeouts
    }                                                                         // end bean
}                                                                             // end class
```
- **Prevent:** a rule: no client without timeouts; add a circuit breaker (see L3).

### G3. Endpoint slow only on the first request after deploy
- **Situation:** the first few requests after startup take 3–5 s, then 50 ms.
- **Clues:** only right after deploys; load balancer sends traffic as soon as the pod is "ready".
- **Investigate:** traces of first requests: class loading, JIT, pool creation, cache misses.
- **Root cause:** cold start: lazy initialisation of connections, caches and JIT compilation happens on user requests.
- **Fix:** warm up before readiness: open the pool at startup (Hikari does by default with `minimum-idle`), pre-load hot caches in an `ApplicationRunner`, and only then report ready. Consider CDS/AOT cache to shorten startup.
- **Prevent:** measure first-request latency in deploy checks; use a slow-start setting on the load balancer if available.

### G4. CPU at 100% and slow responses
- **Situation:** all endpoints slow; CPU pinned at 100%.
- **Clues:** no slow DB spans; GC metrics normal.
- **Investigate:** 1. Take several thread dumps a few seconds apart; threads repeatedly in the same method are the hotspot. 2. Or use a profiler (async-profiler, JFR: `jcmd <pid> JFR.start duration=60s filename=rec.jfr`).
- **Root cause (example):** a regex with catastrophic backtracking on user input, or building huge strings in a loop.
- **Fix:** fix the hotspot (simpler regex, input length limits, `StringBuilder`).
- **Prevent:** JFR continuous recording in production (low overhead), input limits, load tests.

### G5. GC pauses cause latency spikes
- **Situation:** every few minutes, p99 spikes to 2 s.
- **Clues:** `jvm.gc.pause` max lines up with the spikes; heap usage saw-tooths close to max.
- **Investigate:** GC logs (`-Xlog:gc*:file=gc.log`), heap usage after GC (is the "floor" rising? then it's a leak, see H).
- **Root cause:** heap too small for the live data, so the GC works constantly; or a burst of big allocations.
- **Fix:** right-size the heap (`-XX:MaxRAMPercentage=75` in containers), reduce allocation (stream big results instead of loading them), consider a low-pause collector (ZGC: `-XX:+UseZGC`).
- **Prevent:** dashboards for GC pause and heap after GC; load tests.

### G6. Slow because of a huge response
- **Situation:** `GET /orders` gets slower every month.
- **Clues:** response size grew to 20 MB; no pagination.
- **Investigate:** check response sizes (`Content-Length`) and the query: it loads all orders.
- **Root cause:** unbounded results.
- **Fix:** pagination with a maximum page size:
```java
// not run: paginated endpoint with a cap
import org.springframework.data.domain.*;                                     // Page, Pageable
import org.springframework.web.bind.annotation.*;                             // REST annotations

@RestController class OrderList {                                             // controller
    private final OrderRepository repo;                                       // repository
    OrderList(OrderRepository repo) { this.repo = repo; }                     // injection
    @GetMapping("/orders") Page<OrderRow> list(Pageable pageable) {           // ?page=0&size=20&sort=createdAt,desc
        return repo.findRows(pageable);                                       // only one page from the DB
    }                                                                         // end list
}                                                                             // end class
// application.yaml: spring.data.web.pageable.max-page-size: 100   (default max is 2000)
```
- **Prevent:** every list endpoint paginated from day one; keyset pagination for deep pages.

### G7. Slow due to synchronous logging under load
- **Situation:** latency rises when traffic rises, even for trivial endpoints.
- **Clues:** thread dumps show many threads waiting on the logging appender's lock; DEBUG logging was left on.
- **Investigate:** check log levels and volume (lines per second); disk I/O.
- **Root cause:** too many log lines written synchronously to a slow disk or console.
- **Fix:** set levels back to INFO (at runtime via `/actuator/loggers`), remove log-per-row loops; use an async appender where appropriate.
- **Prevent:** log-volume alerts; DEBUG only for a specific logger and for a limited time.

### G8. The page is slow 10% of the time, but every service's p99 looks fine
- **Situation:** users say the product page is often slow; each of the 10 backend services it calls meets its own p99 target.
- **Clues:** the page calls all 10 in parallel and waits for the slowest; each is slow about 1% of the time.
- **Investigate:** a trace of a slow page shows a different slow service each time; the page's p90 is close to the services' p99.
- **Root cause:** fan-out: the page is slow whenever any call is, so `1 − 0.99¹⁰ ≈ 9.6%` of pages hit a slow call.
- **Fix:** timeouts with partial results for optional parts, fewer calls per page (aggregate on the server), tighter p99 targets for services used in fan-out, and hedged requests for idempotent reads (send a second copy if the first is slower than p95).
- **Prevent:** set SLOs on the page, not only on each service; work out each service's budget backwards from the page target.

### G9. Latency is fine at 70% load and terrible at 95%
- **Situation:** a load test shows p99 at 80 ms up to 70% of the expected peak and over 2 s at 95%; nothing errors.
- **Clues:** CPU and the connection pool aren't full on average, but queues (Tomcat, Hikari pending) grow in bursts.
- **Investigate:** compare arrival rate × hold time (Little's law) with the pool size and thread count; look at the burstiness of arrivals per second, not the average.
- **Root cause:** queueing: as utilisation of a bottleneck approaches 100%, waiting time grows sharply, and real traffic is bursty, so short spikes exceed capacity long before the average does.
- **Fix:** keep the bottleneck's average utilisation well below 100% at peak (more capacity or less work per request: faster queries, caching), and shed or rate-limit load above a safe level.
- **Prevent:** capacity planning on p99 at peak, not on average utilisation; load tests with bursty arrivals.

## H. Memory leaks and OutOfMemoryError
> **In one line:** a leak is memory that is still referenced but no longer needed; find who holds it with a heap dump, don't just raise `-Xmx`.
>
> **Picture:** a cupboard that fills up because nobody throws away old boxes; a bigger cupboard only delays the problem.

### H1. `OutOfMemoryError: Java heap space` after days of uptime
- **Situation:** the service dies every 3–4 days with OOM; restarts help for a while.
- **Clues:** heap used *after* GC rises steadily day by day.
- **Investigate:** 1. Run with `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/dumps`. 2. Open the dump in Eclipse MAT; look at "Leak Suspects" and the dominator tree. 3. Find the biggest retained collections and who references them.
- **Root cause (example):** a static `Map` used as a cache with no eviction.
- **Fix:** a bounded cache:
```java
// not run: bounded cache instead of a static map
import com.github.benmanes.caffeine.cache.*;                                  // Caffeine
import java.time.Duration;                                                    // durations

class PriceCache {                                                            // was: static Map<String, Price> CACHE = new HashMap<>()
    private final Cache<String, Price> cache = Caffeine.newBuilder()          // bounded cache
            .maximumSize(10_000)                                              // at most 10,000 entries
            .expireAfterWrite(Duration.ofMinutes(10))                         // and entries age out
            .build();                                                         // ready
    Price get(String sku, java.util.function.Function<String, Price> load) { return cache.get(sku, load); } // load on miss
}                                                                             // end class
```
- **Prevent:** no unbounded static collections; alert on heap after GC.

### H2. Container killed with exit code 137 but no Java OOM
- **Situation:** Kubernetes restarts the pod with `OOMKilled`; no `OutOfMemoryError` in logs.
- **Clues:** the container memory limit is 1 GiB and `-Xmx1g` is set.
- **Investigate:** compare heap max with the container limit; Java also uses non-heap memory (metaspace, thread stacks, direct buffers, code cache).
- **Root cause:** heap + non-heap > container limit, so the kernel kills the process.
- **Fix:** let the JVM size the heap relative to the container and leave headroom:
```text
JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
# 1 GiB limit -> ~768 MiB heap, ~256 MiB for metaspace, threads, buffers
```
- **Prevent:** watch `jvm.memory.used` by area and the container's memory; set requests = limits for memory.

### H3. Memory grows with each request using ThreadLocal
- **Situation:** heap grows slowly; the dump shows large objects referenced from Tomcat worker threads.
- **Clues:** a `ThreadLocal<UserContext>` is set in a filter but never removed.
- **Investigate:** dominator tree → `Thread` → `threadLocals` → your objects.
- **Root cause:** pooled threads live forever; anything left in a `ThreadLocal` stays (and leaks into the next request: a security risk too).
- **Fix:** always clear in `finally`:
```java
// not run: ThreadLocal cleaned up in finally
import jakarta.servlet.*;                                                     // filter API
import java.io.IOException;                                                   // exceptions

class UserContextFilter implements Filter {                                   // servlet filter
    static final ThreadLocal<String> USER = new ThreadLocal<>();             // per-thread value
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException { // per request
        try { USER.set("alice"); chain.doFilter(req, res); }                  // set and continue
        finally { USER.remove(); }                                            // ALWAYS remove: no leak, no cross-request data
    }                                                                         // end doFilter
}                                                                             // end class
```
- **Prevent:** prefer request-scoped beans or MDC with cleanup; review every `ThreadLocal.set`.

### H4. OOM when exporting a large report
- **Situation:** "Export all orders to CSV" crashes the service for large customers.
- **Clues:** heap jumps by gigabytes during the export; `findAll()` returns 2 million entities.
- **Investigate:** heap dump at OOM shows a huge `ArrayList` of entities.
- **Root cause:** the whole result set loaded into memory before writing.
- **Fix:** stream rows from the DB to the response:
```java
// not run: stream rows straight to the response
import java.io.*;                                                             // writer
import org.springframework.jdbc.core.JdbcTemplate;                            // JDBC
import org.springframework.web.bind.annotation.*;                             // REST annotations
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody; // streaming body

@RestController class Export {                                                // controller
    private final JdbcTemplate jdbc;                                          // injected
    Export(JdbcTemplate jdbc) { this.jdbc = jdbc; jdbc.setFetchSize(500); }  // fetch in chunks of 500 rows
    @GetMapping(value = "/orders.csv", produces = "text/csv") StreamingResponseBody csv() { // body written as we go
        return out -> {                                                       // runs while the response is open
            Writer w = new BufferedWriter(new OutputStreamWriter(out));       // buffered writer
            jdbc.query("select id, total from orders", rs -> {                // row callback: one row at a time
                try { w.write(rs.getLong(1) + "," + rs.getBigDecimal(2) + "\n"); } catch (IOException e) { throw new UncheckedIOException(e); } // write the row
            });                                                               // end query
            w.flush();                                                        // send the rest
        };                                                                    // end body
    }                                                                         // end csv
}                                                                             // end class
```
- **Prevent:** large exports as background jobs writing to storage, with a download link.

### H5. Metaspace OOM after many redeploys or dynamic classes
- **Situation:** `OutOfMemoryError: Metaspace` in a long-running service that generates classes (scripting, proxies per request).
- **Clues:** `jvm.classes.loaded` keeps rising.
- **Investigate:** class histogram: `jcmd <pid> GC.class_histogram`; look for thousands of generated classes.
- **Root cause:** creating new proxies/classes per request (e.g. a new `ObjectMapper` with modules per call, or compiling scripts each time) that are never unloaded.
- **Fix:** create such objects once and reuse them (singleton beans).
- **Prevent:** alert on loaded-class count growth.

### H6. Native memory: too many threads
- **Situation:** `OutOfMemoryError: unable to create native thread`.
- **Clues:** `jvm.threads.live` is 5,000+; code uses `Executors.newCachedThreadPool()` or `new Thread()` per task.
- **Investigate:** a thread dump grouped by name shows thousands of `pool-N-thread-M`.
- **Root cause:** unbounded thread creation; each platform thread reserves stack memory.
- **Fix:** bounded executors (Spring's task executor with a queue capacity), or virtual threads for blocking work (`spring.threads.virtual.enabled=true`, Java 21+).
- **Prevent:** alert on thread count; never create threads per request.

### H7. Listener or callback list keeps growing
- **Situation:** each WebSocket connection registers a listener on a singleton event bus; memory grows with connections over time.
- **Clues:** the dump shows a singleton holding a list with 300,000 listeners for long-closed sessions.
- **Investigate:** dominator tree → event bus → listeners.
- **Root cause:** listeners added on connect but not removed on disconnect.
- **Fix:** unregister on close (and use try/finally or the framework's close callback).
- **Prevent:** a test that opens and closes many connections and checks the listener count returns to zero.

## I. Security, JWT and CORS
> **In one line:** 401 means "who are you?" (authentication failed), 403 means "I know you, but no" (authorisation or CSRF), and CORS errors are the *browser* protecting users, not the server refusing.
>
> **Picture:** a building: no badge (401), badge without access to this floor (403), and a receptionist who won't pass on a phone call from an unknown company (CORS).

### I1. Every request returns 401 after adding Spring Security
- **Situation:** after adding `spring-boot-starter-security`, the whole API returns 401.
- **Clues:** the log prints "Using generated security password".
- **Investigate:** that's the default: everything is secured with HTTP Basic and a generated user.
- **Root cause:** no `SecurityFilterChain` of your own yet.
- **Fix:** define the rules explicitly:
```java
// not run: explicit security rules
import org.springframework.context.annotation.*;                              // Bean, Configuration
import org.springframework.security.config.Customizer;                        // defaults
import org.springframework.security.config.annotation.web.builders.HttpSecurity; // DSL
import org.springframework.security.web.SecurityFilterChain;                  // result

@Configuration class SecurityConfig {                                         // config
    @Bean SecurityFilterChain api(HttpSecurity http) throws Exception {       // the chain
        return http                                                           // start
            .authorizeHttpRequests(a -> a                                     // rules, first match wins
                .requestMatchers("/public/**").permitAll()                    // open
                .requestMatchers("/admin/**").hasRole("ADMIN")                // admins
                .anyRequest().authenticated())                                // everything else needs a login
            .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))      // JWT bearer tokens
            .build();                                                         // done
    }                                                                         // end bean
}                                                                             // end class
```
- **Prevent:** a security test per role and path (`@WithMockUser`, or `jwt()` request post-processor).

### I2. POST returns 403 but GET works
- **Situation:** a browser form's `POST /profile` returns 403; GET pages work.
- **Clues:** the user is logged in; no `X-CSRF-TOKEN` header or `_csrf` field.
- **Investigate:** enable `logging.level.org.springframework.security=debug` in dev: "Invalid CSRF token found".
- **Root cause:** CSRF protection is on by default for state-changing requests in session-based apps.
- **Fix:** send the token (Thymeleaf forms do automatically; SPAs read the `XSRF-TOKEN` cookie with `CookieCsrfTokenRepository`). Disable CSRF *only* for stateless APIs authenticated by bearer tokens.
- **Prevent:** understand the auth model before touching CSRF; tests with and without `csrf()`.

### I3. Valid JWT rejected with 401
- **Situation:** tokens from the identity provider are rejected; the client is sure the token is fresh.
- **Clues:** the `WWW-Authenticate` response header says `invalid_token` with a description (e.g. "The iss claim is not valid" or "Jwt expired").
- **Investigate:** decode the token (header and payload only, never paste production tokens into public sites): check `iss`, `aud`, `exp`, `kid`. Compare with `spring.security.oauth2.resourceserver.jwt.issuer-uri` and the JWK set.
- **Root cause (common ones):** issuer mismatch (`https://idp/realms/x` vs `.../x/`), clock skew between servers, token for another audience, or signing key rotated and not yet fetched.
- **Fix:** correct the issuer/audience configuration; keep server clocks in sync (NTP); Spring tolerates 60 s skew by default.
```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: https://login.example.com/realms/shop   # must equal the token's iss exactly
          audiences: shop-api                                 # reject tokens meant for other services
```
- **Prevent:** integration test with a token from a test issuer; monitor 401 rates after IdP changes.

### I4. User gets 403 although they have the role
- **Situation:** an admin calls `/admin/users` and gets 403.
- **Clues:** the token has `"roles": ["ADMIN"]`; the rule is `hasRole("ADMIN")`.
- **Investigate:** debug log of authorities: the authentication has `SCOPE_profile`, `SCOPE_email` but no `ROLE_ADMIN`.
- **Root cause:** by default Spring maps the `scope`/`scp` claim to `SCOPE_` authorities; `hasRole("ADMIN")` checks for `ROLE_ADMIN`.
- **Fix:** map the roles claim:
```java
// not run: map a "roles" claim to ROLE_ authorities
import org.springframework.context.annotation.Bean;                           // bean
import org.springframework.security.oauth2.server.resource.authentication.*;  // converters

class JwtRoles {                                                              // config fragment
    @Bean JwtAuthenticationConverter jwtAuthenticationConverter() {           // used by the resource server
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter(); // claim -> authorities
        roles.setAuthoritiesClaimName("roles");                               // read "roles" instead of "scope"
        roles.setAuthorityPrefix("ROLE_");                                    // ADMIN -> ROLE_ADMIN
        JwtAuthenticationConverter c = new JwtAuthenticationConverter();      // wraps it
        c.setJwtGrantedAuthoritiesConverter(roles);                           // plug in
        return c;                                                             // done
    }                                                                         // end bean
}                                                                             // end class
```
- **Prevent:** a test with a token that has roles and one without.

### I5. CORS error in the browser, but curl works
- **Situation:** the React app at `https://app.example.com` gets "blocked by CORS policy" calling `https://api.example.com`.
- **Clues:** curl and Postman work; the browser's preflight `OPTIONS` gets 401 or no `Access-Control-Allow-Origin` header.
- **Investigate:** browser dev tools → Network → the OPTIONS request and its response headers.
- **Root cause:** CORS isn't configured, or Spring Security blocks the preflight before CORS handling.
- **Fix:** enable CORS in the security chain with a specific origin:
```java
// not run: CORS handled inside Spring Security
import java.util.List;                                                        // lists
import org.springframework.context.annotation.Bean;                           // beans
import org.springframework.web.cors.*;                                        // CORS config

class CorsSetup {                                                             // config fragment
    @Bean CorsConfigurationSource corsConfigurationSource() {                 // picked up by http.cors(...)
        CorsConfiguration c = new CorsConfiguration();                        // rules
        c.setAllowedOrigins(List.of("https://app.example.com"));              // exact origin, not "*"
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));         // methods
        c.setAllowedHeaders(List.of("Authorization", "Content-Type"));        // headers the app sends
        UrlBasedCorsConfigurationSource s = new UrlBasedCorsConfigurationSource(); // by path
        s.registerCorsConfiguration("/api/**", c);                            // apply to the API
        return s;                                                             // done
    }                                                                         // end bean
}                                                                             // end class
// and in the SecurityFilterChain: http.cors(Customizer.withDefaults())
```
- **Prevent:** never `allowedOrigins("*")` together with credentials (it's rejected anyway); an e2e test from the real front-end origin.

### I6. Actuator endpoints exposed to the internet
- **Situation:** a scanner finds `/actuator/env` and `/actuator/heapdump` reachable publicly.
- **Clues:** `management.endpoints.web.exposure.include=*` in production config.
- **Investigate:** list exposed endpoints at `/actuator`; check the security rules for `/actuator/**`.
- **Root cause:** everything exposed without authentication; heap dumps contain secrets.
- **Fix:** expose only what you need, secure the rest, or move management to a separate internal port:
```yaml
management:
  server:
    port: 8081                         # internal-only port, not routed by the public load balancer
  endpoints:
    web:
      exposure:
        include: health,info,prometheus # nothing sensitive
```
- **Prevent:** a deploy check that `/actuator/env` is not reachable from outside; rotate any secrets that may have leaked.

### I7. Passwords stored in plain text or MD5
- **Situation:** an audit finds the `users.password` column contains MD5 hashes.
- **Clues:** custom code calls `MessageDigest.getInstance("MD5")`.
- **Investigate:** search the code for MD5/SHA usage on passwords.
- **Root cause:** fast hashes are easy to crack; passwords need slow, salted hashing.
- **Fix:** use `DelegatingPasswordEncoder` (bcrypt by default) and upgrade on next login:
```java
// not run: modern password hashing with upgrade support
import org.springframework.context.annotation.Bean;                           // bean
import org.springframework.security.crypto.factory.PasswordEncoderFactories;  // factory
import org.springframework.security.crypto.password.PasswordEncoder;          // interface

class Passwords {                                                             // config fragment
    @Bean PasswordEncoder passwordEncoder() {                                 // used for login checks
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();    // stores "{bcrypt}$2a$..."; reads old ids too
    }                                                                         // end bean
}                                                                             // end class
// old hashes: store them as "{MD5}..." temporarily; UserDetailsPasswordService re-hashes after a successful login
```
- **Prevent:** never write your own password hashing; security review checklist.

### I8. A user can read another user's order (IDOR)
- **Situation:** changing `/orders/1001` to `/orders/1002` shows someone else's order.
- **Clues:** the endpoint checks "is logged in" only.
- **Investigate:** review authorisation in the service: is ownership checked?
- **Root cause:** authentication without object-level authorisation.
- **Fix:** check ownership (in the query or with method security):
```java
// not run: object-level authorisation
import org.springframework.security.access.prepost.PreAuthorize;              // method security (@EnableMethodSecurity)
import org.springframework.security.core.annotation.AuthenticationPrincipal;  // current user
import org.springframework.security.oauth2.jwt.Jwt;                           // JWT principal
import org.springframework.web.bind.annotation.*;                             // REST annotations

@RestController class MyOrders {                                              // controller
    private final OrderRepository repo;                                       // repository
    MyOrders(OrderRepository repo) { this.repo = repo; }                      // injection
    @GetMapping("/orders/{id}")                                               // read one order
    OrderDto get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {   // who is asking
        return repo.findByIdAndOwnerId(id, jwt.getSubject())                  // only the owner's row matches
                .map(OrderDto::from)                                          // to DTO
                .orElseThrow(() -> new OrderNotFound(id));                    // 404: don't reveal that it exists
    }                                                                         // end get
    @PreAuthorize("hasRole('SUPPORT')") @GetMapping("/support/orders/{id}") OrderDto any(@PathVariable long id) { return null; } // support can see all
}                                                                             // end class
```
- **Prevent:** tests where user B requests user A's resources; prefer non-guessable ids as defence in depth (not as the only control).

## J. Caching
> **In one line:** a cache trades freshness for speed; every caching bug is either "the cache didn't apply", "it returned old data", or "it grew or stampeded".
>
> **Picture:** a notice board copy of the timetable: fast to read, but someone must replace it when the timetable changes.

### J1. `@Cacheable` has no effect
- **Situation:** the slow method runs on every call despite `@Cacheable("prices")`.
- **Clues:** no `@EnableCaching`; or the method is called from the same class.
- **Investigate:** 1. Check `@EnableCaching` exists. 2. Check the call path: `this.price(...)` bypasses the proxy. 3. Is the method public and the bean a Spring bean?
- **Root cause:** caching is proxy-based; self-invocation and missing `@EnableCaching` skip it.
- **Fix:**
```java
// not run: caching enabled and called through the proxy
import org.springframework.cache.annotation.*;                                // caching annotations
import org.springframework.context.annotation.Configuration;                  // config
import org.springframework.stereotype.Service;                                // service

@Configuration @EnableCaching class CacheConfig {}                            // turns on the caching proxies
@Service class PriceService {                                                 // cached bean
    @Cacheable("prices") public Price price(String sku) { return slowLookup(sku); } // public, called from OTHER beans
    Price slowLookup(String sku) { return null; }                             // the slow work
}                                                                             // end class
```
- **Prevent:** a test that calls twice and verifies the slow dependency ran once.

### J2. Users see an old price after an update
- **Situation:** an admin changes a price; the product page shows the old price for up to an hour.
- **Clues:** reads use `@Cacheable("prices")`; the update method has no cache annotation.
- **Investigate:** check write paths for `@CacheEvict`/`@CachePut`; check the TTL.
- **Root cause:** the cache isn't invalidated on update.
- **Fix:** evict (or put) on write:
```java
// not run: keep the cache in step with writes
import org.springframework.cache.annotation.*;                                // annotations

class PriceAdmin {                                                            // write side
    @CacheEvict(cacheNames = "prices", key = "#sku")                          // remove the stale entry
    public void changePrice(String sku, java.math.BigDecimal p) { }           // update the DB
}                                                                             // end class
```
- **Prevent:** every cached read has a matching eviction on each write path, plus a TTL as a safety net.

### J3. Stale data on some instances only
- **Situation:** with 4 pods, after a price change some users see the new price and others the old one.
- **Clues:** caches are local (Caffeine) per pod; eviction ran only on the pod that handled the update.
- **Investigate:** call each pod directly (or check pod labels in logs) and compare responses.
- **Root cause:** local caches aren't shared; an eviction on one pod doesn't reach the others.
- **Fix:** a shared cache (Redis) for data that must be consistent, or short TTLs, or broadcast evictions with messages.
- **Prevent:** decide per cache: "is staleness of N minutes acceptable?" Document it.

### J4. Cache stampede after expiry
- **Situation:** every 10 minutes the database spikes and requests slow down.
- **Clues:** spikes match the cache TTL; hundreds of identical queries at the same moment.
- **Investigate:** query logs show the same query repeated in the same second.
- **Root cause:** when a hot key expires, all concurrent requests miss and reload at once.
- **Fix:** `@Cacheable(sync = true)` (one loader per key within an instance), refresh-ahead (Caffeine `refreshAfterWrite`), and jittered TTLs.
```java
// not run: only one thread loads a missing key
import org.springframework.cache.annotation.Cacheable;                        // annotation

class Catalog {                                                               // hot data
    @Cacheable(cacheNames = "catalog", sync = true)                           // others wait for the first loader
    public CatalogDto load(String region) { return null; }                    // expensive query
}                                                                             // end class
```
- **Prevent:** load tests that include expiry moments.

### J5. Wrong data returned: key collision
- **Situation:** customer A sometimes sees customer B's discounts.
- **Clues:** `@Cacheable("discounts") public List<Discount> forCustomer(Long id, String region)` but the cache key was set to `#region`.
- **Investigate:** inspect cache keys (Redis `SCAN` in a test environment, or log keys).
- **Root cause:** the key doesn't include everything the result depends on.
- **Fix:** key on all inputs: `key = "#id + ':' + #region"`, or rely on the default key (all parameters).
- **Prevent:** a test with two customers; never cache user-specific data under a shared key.

### J6. Cache grows until memory runs out
- **Situation:** heap grows over days; the dump shows the cache map is huge.
- **Clues:** `spring.cache.type=simple` (a `ConcurrentHashMap`, no limits).
- **Investigate:** check the cache provider and its limits.
- **Root cause:** the simple cache has no size limit or expiry.
- **Fix:** Caffeine with a spec:
```yaml
spring:
  cache:
    cache-names: prices,catalog
    caffeine:
      spec: maximumSize=10000,expireAfterWrite=10m   # bounded and expiring
```
- **Prevent:** monitor `cache.size` and hit ratio (`cache.gets` with result=hit/miss); Caffeine `recordStats` for metrics.

### J7. `ClassCastException` or deserialisation errors from Redis after a deploy
- **Situation:** after renaming a DTO field, cache reads fail with serialization errors.
- **Clues:** old entries in Redis were written by the previous version.
- **Investigate:** check the cached value format and the deploy timing.
- **Root cause:** cached data outlives the code that wrote it.
- **Fix:** version the key prefix (`prices:v2::`), or flush that cache on deploy; use JSON with tolerant reading of unknown fields.
- **Prevent:** treat cache formats like an API; include a version in the cache name for breaking changes.

### J8. Latency spikes every morning at 09:00 for five minutes
- **Situation:** every day at 09:00 p99 jumps and the database CPU spikes, then everything recovers.
- **Clues:** pods are restarted nightly at 03:00 and caches have a fixed 6-hour TTL, so most entries were loaded at about 03:00 and expire together at about 09:00, the start of office traffic.
- **Investigate:** the cache hit rate drops to near zero at 09:00; the database query rate rises at exactly the same moment.
- **Root cause:** synchronised expiry: entries loaded together expire together, and every miss goes to the database at the busiest time.
- **Fix:** add random jitter to TTLs (for example 6 h ± 10%), refresh hot entries ahead of expiry, use `sync = true` for hot keys, and stop the nightly restart if nothing needs it.
- **Prevent:** a cache hit-rate panel next to latency; review any time-based job or TTL that lines up with traffic peaks.

## K. @Async and @Scheduled pitfalls
> **In one line:** `@Async` and `@Scheduled` run code on other threads; problems come from proxies not applying, thread pools that are too small or unbounded, lost exceptions, and running once per instance.
>
> **Picture:** handing jobs to helpers: if nobody hires helpers, you do the jobs yourself; if one helper does all the jobs, they queue; if a helper fails quietly, nobody knows.

### K1. `@Async` method still runs on the request thread
- **Situation:** sending an email still slows the request, despite `@Async`.
- **Clues:** the log shows the same thread name (`http-nio-8080-exec-3`) in both.
- **Investigate:** check `@EnableAsync` and whether the method is called from the same class.
- **Root cause:** no `@EnableAsync`, or self-invocation bypasses the proxy (same as `@Transactional`).
- **Fix:** add `@EnableAsync` and move the async method into another bean.
- **Prevent:** log thread names in tests; a test asserting the work ran on a different thread.

### K2. Exceptions in `@Async` methods disappear
- **Situation:** emails silently stop being sent; no errors in the logs.
- **Clues:** the method is `@Async void send(...)`.
- **Investigate:** for `void` methods, exceptions go to the `AsyncUncaughtExceptionHandler` (default: logs at ERROR, maybe filtered out); for `CompletableFuture`, the exception is stored in the future and nobody reads it.
- **Root cause:** nobody observes failures of fire-and-forget work.
- **Fix:** handle and record failures:
```java
// not run: make async failures visible
import java.lang.reflect.Method;                                              // reflection type
import org.slf4j.*;                                                           // logging
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;     // handler type
import org.springframework.context.annotation.Configuration;                  // config
import org.springframework.scheduling.annotation.*;                           // EnableAsync, AsyncConfigurer

@Configuration @EnableAsync class AsyncConfig implements AsyncConfigurer {   // async setup
    private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class); // logger
    @Override public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() { // for void @Async methods
        return (Throwable ex, Method m, Object... args) -> log.error("Async failure in {}", m.getName(), ex); // log with stack trace; also count a metric
    }                                                                         // end handler
}                                                                             // end class
```
- **Prevent:** important work goes through a durable queue (outbox + retries), not fire-and-forget threads; alert on the failure metric.

### K3. Async tasks pile up and memory grows
- **Situation:** under load, memory grows and tasks finish minutes late.
- **Clues:** the executor's queue size metric (`executor.queued`) keeps climbing.
- **Investigate:** check the `spring.task.execution.pool.*` settings: the default queue capacity is unbounded.
- **Root cause:** producers are faster than the pool; the unbounded queue hides it until memory runs out.
- **Fix:** bound the queue and decide what happens when it's full:
```yaml
spring:
  task:
    execution:
      pool:
        core-size: 8
        max-size: 16          # only grows beyond core when the queue is full
        queue-capacity: 500   # bounded: when full and at max-size, new tasks are rejected
```
- **Prevent:** monitor executor metrics; push back to callers (or use a message broker) instead of an unbounded in-memory queue.

### K4. Scheduled jobs delay each other
- **Situation:** the 5-minute report job started late; the cleanup job ran an hour late.
- **Clues:** both are `@Scheduled`; the thread name is always `scheduling-1`.
- **Investigate:** check the scheduler pool size: Boot's default is 1 thread.
- **Root cause:** one long job blocks all others on the single scheduler thread.
- **Fix:** raise `spring.task.scheduling.pool.size`, or hand long work off to an executor from the scheduled method. (With virtual threads enabled, Boot uses a `SimpleAsyncTaskScheduler`.)
- **Prevent:** log job start/end and duration; alert when a job overruns its interval.

### K5. Scheduled job runs on every instance
- **Situation:** after scaling to 3 pods, customers receive the daily summary email 3 times.
- **Clues:** each pod's log shows "sending daily summary" at 08:00.
- **Investigate:** `@Scheduled` runs in every instance of the app.
- **Root cause:** no cluster-wide coordination.
- **Fix:** a distributed lock (ShedLock) or a dedicated job runner:
```java
// not run: only one instance runs the job (ShedLock)
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;               // ShedLock annotation
import org.springframework.scheduling.annotation.Scheduled;                   // scheduling

class DailySummary {                                                          // job bean
    @Scheduled(cron = "0 0 8 * * *", zone = "Asia/Kolkata")                   // 08:00 IST
    @SchedulerLock(name = "dailySummary", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M") // lock row in a shared table
    public void send() { }                                                    // only the lock holder runs this
}                                                                             // end class
// plus @EnableSchedulerLock(defaultLockAtMostFor = "PT30M") and a LockProvider bean (e.g. JdbcTemplateLockProvider)
```
- **Prevent:** make jobs idempotent (record "summary sent for date D") so a double run is harmless.

### K6. Cron job runs at the wrong time
- **Situation:** the "midnight" job runs at 5:30 AM IST.
- **Clues:** servers run in UTC; the cron has no zone.
- **Investigate:** check the `zone` attribute and the server's time zone.
- **Root cause:** cron uses the server's default zone when `zone` isn't set; midnight UTC = 05:30 IST.
- **Fix:** `@Scheduled(cron = "0 0 0 * * *", zone = "Asia/Kolkata")`. Remember Spring cron has 6 fields (seconds first).
- **Prevent:** always set the zone; unit-test cron expressions with `CronExpression.parse(...).next(...)`.

### K7. `@Async` loses the security context and MDC
- **Situation:** async audit logging records "anonymous" and logs lack the trace id.
- **Clues:** both live in ThreadLocals of the request thread.
- **Investigate:** log `SecurityContextHolder.getContext()` and MDC inside the async method.
- **Root cause:** a new thread doesn't inherit ThreadLocals.
- **Fix:** a `TaskDecorator` that copies MDC (and security context if needed) to the worker:
```java
// not run: copy MDC to async threads
import java.util.Map;                                                         // MDC map
import org.slf4j.MDC;                                                         // MDC
import org.springframework.context.annotation.Bean;                           // bean
import org.springframework.core.task.TaskDecorator;                           // decorator

class AsyncContext {                                                          // config fragment
    @Bean TaskDecorator mdcTaskDecorator() {                                  // Boot applies a TaskDecorator bean to its executor
        return task -> {                                                      // called on the submitting thread
            Map<String, String> copy = MDC.getCopyOfContextMap();             // capture now
            return () -> {                                                    // runs on the worker
                if (copy != null) MDC.setContextMap(copy);                    // restore
                try { task.run(); } finally { MDC.clear(); }                  // run, then clean up
            };                                                                // end wrapper
        };                                                                    // end decorator
    }                                                                         // end bean
}                                                                             // end class
// with Micrometer Tracing, context propagation can do this for you (ContextPropagatingTaskDecorator)
```
- **Prevent:** a test that checks the trace id appears in async log lines; pass needed data (user id) as method arguments.

### K8. Shutdown kills in-flight async work
- **Situation:** during deploys, some emails are never sent.
- **Clues:** the queue had tasks when the pod stopped.
- **Investigate:** check executor shutdown settings and the pod's termination grace period.
- **Root cause:** the executor is shut down without waiting for queued tasks.
- **Fix:**
```yaml
spring:
  task:
    execution:
      shutdown:
        await-termination: true
        await-termination-period: 30s   # wait for running tasks (keep below the pod's grace period)
```
- **Prevent:** durable work belongs in a queue or outbox table, not memory; drain before stopping.

## L. Microservices: timeouts, retries and circuit breakers
> **In one line:** every network call can be slow or fail, so each one needs a timeout, a careful retry policy, a circuit breaker for persistent failures and a fallback.
>
> **Picture:** phoning a shop: hang up after a while (timeout), try again once or twice (retry), stop calling if it's clearly closed today (circuit breaker), and go to another shop (fallback).

### L1. One slow service takes down everything (cascading failure)
- **Situation:** the recommendations service slowed down and the whole shop went down.
- **Clues:** product pages call recommendations synchronously; all Tomcat threads are waiting on it.
- **Investigate:** thread dump: hundreds of threads in the recommendations client; no timeouts.
- **Root cause:** a non-essential dependency without timeout/bulkhead consumed all threads.
- **Fix:** timeout + circuit breaker + fallback (empty recommendations):
```java
// not run: Resilience4j circuit breaker with a fallback
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;        // annotation
import java.util.List;                                                        // result
import org.springframework.stereotype.Service;                                // service

@Service class Recommendations {                                              // client wrapper
    @CircuitBreaker(name = "recs", fallbackMethod = "none")                   // opens after repeated failures
    public List<String> forProduct(long id) { return callRemote(id); }         // remote call with a timeout
    List<String> none(long id, Throwable t) { return List.of(); }             // fallback: page renders without recs
    List<String> callRemote(long id) { return List.of(); }                    // RestClient call
}                                                                             // end class
```
- **Prevent:** classify dependencies (critical vs optional); bulkheads (separate pools) for optional ones.

### L2. Retries make an outage worse (retry storm)
- **Situation:** a brief database hiccup in the inventory service turned into a 20-minute outage.
- **Clues:** request volume to inventory jumped 27× during the incident.
- **Investigate:** three layers each retry 3 times: 3 × 3 × 3 = 27 attempts per user click.
- **Root cause:** retries at every layer multiply, without backoff, hitting a struggling service.
- **Fix:** retry in one layer only, with exponential backoff and jitter, and only for safe (idempotent) operations:
```yaml
resilience4j:
  retry:
    instances:
      inventory:
        max-attempts: 3                       # total attempts, including the first
        wait-duration: 200ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2     # 200 ms, 400 ms
        retry-exceptions: java.io.IOException # only transient errors
```
- **Prevent:** a retry budget; circuit breakers stop retries when the service is clearly down.

### L3. Circuit breaker never opens
- **Situation:** the payment API is down for 10 minutes, yet every request still waits and fails.
- **Clues:** the breaker's state metric stays `CLOSED`.
- **Investigate:** check the breaker config: `minimum-number-of-calls` (default 100) and the sliding window; low traffic never reaches the minimum. Check that the exceptions thrown are recorded as failures and that the annotation is actually applied (proxy, self-invocation).
- **Root cause:** thresholds unsuitable for the traffic, or the annotation isn't applied.
- **Fix:**
```yaml
resilience4j:
  circuitbreaker:
    instances:
      payments:
        sliding-window-size: 20
        minimum-number-of-calls: 10       # decide after 10 calls, not 100
        failure-rate-threshold: 50        # open when half fail
        wait-duration-in-open-state: 30s  # then try a few calls (half-open)
```
- **Prevent:** expose breaker state on dashboards (`resilience4j.circuitbreaker.state`); test by simulating failures.

### L4. Retried payment charged the customer twice
- **Situation:** a timeout on `POST /charge` was retried; the first attempt had succeeded.
- **Clues:** the provider shows two charges a few seconds apart.
- **Investigate:** the client retried a non-idempotent call after a read timeout.
- **Root cause:** a timeout doesn't mean failure; the server may have done the work.
- **Fix:** send an idempotency key with every charge (the same key on retries) — see D7 — or don't retry non-idempotent calls automatically.
- **Prevent:** retries only for idempotent calls unless the API supports idempotency keys.

### L5. Service can't find another service after deploy
- **Situation:** `orders` gets `UnknownHostException: inventory` in a new environment.
- **Clues:** works locally; the new cluster uses a different namespace.
- **Investigate:** resolve DNS from inside the pod (`nslookup inventory`), check the configured URL.
- **Root cause:** a hard-coded host that only works in one environment.
- **Fix:** externalise URLs (`inventory.base-url` per profile / environment variable) and use the platform's service DNS (`inventory.shop.svc.cluster.local`).
- **Prevent:** smoke tests after deploy that call each dependency's health.

### L6. Distributed transaction: order saved but stock not reserved
- **Situation:** sometimes orders exist without a stock reservation.
- **Clues:** orders service saves the order, then calls inventory; when the call fails, nothing is undone.
- **Investigate:** find orders without reservations and their logs.
- **Root cause:** no atomicity across services; one step succeeded and the other failed.
- **Fix:** a saga: each step has a compensating action (cancel order if reservation fails), driven by events; use the outbox pattern so the event is published only if the order committed.
- **Prevent:** design for partial failure; reconciliation jobs that detect and fix mismatches.

### L7. Timeouts misaligned across layers
- **Situation:** users see 504 from the gateway while the backend later logs success.
- **Clues:** gateway timeout 10 s, service A → B timeout 30 s.
- **Investigate:** list the timeouts on the whole path.
- **Root cause:** inner timeouts longer than outer ones: the outer layer gives up while inner work continues (wasting resources, causing duplicates on retry).
- **Fix:** inner timeouts shorter than outer: gateway 10 s > A 8 s > A→B 3 s. Propagate a deadline if possible.
- **Prevent:** document a timeout budget per request path.

### L8. Config change needs restarts of 30 services
- **Situation:** changing a feature flag requires redeploying everything.
- **Clues:** flags live in each `application.yaml`.
- **Investigate:** list the settings that change often.
- **Root cause:** dynamic settings stored as static configuration.
- **Fix:** a feature-flag service or a config server for values that change at runtime; Kubernetes ConfigMaps mounted with a refresh mechanism; keep startup-only settings in normal config.
- **Prevent:** separate "deploy-time config" from "runtime flags" in design.

### L9. The fallback hid an outage for two days
- **Situation:** product pages showed "No recommendations" for everyone for two days before anyone noticed.
- **Clues:** the recommendations service is healthy now; the orders team sees no errors in their logs.
- **Investigate:** breaker metrics (`resilience4j_circuitbreaker_state`) show the breaker OPEN most of the time, with short HALF_OPEN periods; trial calls time out because the dependency's cache is cold after each restart.
- **Root cause:** the fallback returned an empty list silently, there was no alert on breaker state or fallback rate, and the half-open trials used a too-strict slow-call threshold.
- **Fix:** alert on breaker state and on the fallback rate, and give trial calls a realistic time limit:
```yaml
resilience4j:
  circuitbreaker:
    instances:
      recs:
        slow-call-duration-threshold: 2s        # cold-cache trials still count as healthy
        permitted-number-of-calls-in-half-open-state: 5
        wait-duration-in-open-state: 10s
```
- **Prevent:** every fallback increments a metric; a fallback that hides data is a degradation someone must see on a dashboard.

### L10. A concurrency limit turned a slowdown into timeouts everywhere
- **Situation:** after adding `@ConcurrencyLimit(10)` to the fraud-check client, checkout requests started timing out at the gateway during peaks.
- **Clues:** fraud-check latency itself is fine (p99 300 ms); checkout p99 jumped to 8 s.
- **Investigate:** thread dumps show many request threads blocked waiting for a permit in the concurrency throttle; the limit makes extra callers *wait*, not fail.
- **Root cause:** a waiting limit turns overload into queueing delay, which grew past the gateway's timeout; the callers that eventually got through were serving users who had already given up.
- **Fix:** reject when full instead of waiting (a semaphore bulkhead with no wait time, or a short maximum wait), and return a fast, honest answer:
```java
// not run: fail fast when all permits are taken
import java.util.concurrent.Semaphore;                                        // permits
import org.springframework.stereotype.Service;                                // service

@Service class FraudGateway {                                                 // wraps the fraud-check client
    private final Semaphore permits = new Semaphore(10);                      // the bulkhead
    private final FraudClient client;                                         // HTTP service interface
    FraudGateway(FraudClient client) { this.client = client; }                // injection
    Verdict check(Order o) {                                                  // called per checkout
        if (!permits.tryAcquire()) return Verdict.REVIEW_LATER;               // full: don't queue, decide later
        try { return client.check(o); } finally { permits.release(); }        // normal path
    }                                                                         // end check
}                                                                             // end class
```
- **Prevent:** for every limit, decide explicitly between waiting (with a bound shorter than the caller's deadline) and rejecting; load-test the peak.

### L11. A saga left a customer charged for a cancelled order
- **Situation:** an order was cancelled because no courier was available, but the customer's card was never refunded.
- **Clues:** the saga record says `CANCELLED`; the payment provider shows a charge and no refund; one ERROR log line "refund failed: timeout".
- **Investigate:** the orchestrator ran each compensation once, logged failures, and marked the saga cancelled regardless.
- **Root cause:** compensations were treated as best-effort; a single timeout lost the refund, and the final state lied.
- **Fix:** persist a pending state per compensation, retry with an idempotency key until it succeeds, and page a human after N attempts:
```java
// not run: retry a compensation and keep the saga honest
import org.springframework.resilience.annotation.Retryable;                   // Spring Framework 7 retries
import org.springframework.stereotype.Service;                                // service

@Service class Compensations {                                                // undo actions
    private final PaymentsClient payments;                                    // HTTP service interface
    Compensations(PaymentsClient payments) { this.payments = payments; }      // injection
    @Retryable(maxRetries = 5, delay = 1000, multiplier = 2, maxDelay = 30000) // keep trying with backoff
    void refund(Saga s) { payments.refund(s.paymentId(), "refund-" + s.id()); } // same key on every attempt
}                                                                             // end class
// if refund still fails: saga state = NEEDS_ATTENTION(refund, release), alert on-call
```
- **Prevent:** a nightly reconciliation of charges against orders; tests for every compensation's failure path.

## M. Kafka: duplicates, ordering and poison messages
> **In one line:** Kafka gives at-least-once delivery and ordering only within a partition, so consumers must be idempotent, keys must group related events, and bad messages need a dead-letter path.
>
> **Picture:** a conveyor belt split into lanes: parcels in one lane stay in order, a parcel can come round twice, and a broken parcel must be set aside or it jams the lane.

### M1. Duplicate processing after a consumer restart
- **Situation:** after a deploy, some "order paid" emails went out twice.
- **Clues:** the consumer processed records, then restarted before the offset commit.
- **Investigate:** compare processed record offsets in logs with committed offsets around the restart.
- **Root cause:** at-least-once delivery: records processed but not yet committed are delivered again.
- **Fix:** make processing idempotent: record each event id with a unique constraint and skip repeats:
```java
// not run: idempotent consumer
import org.springframework.kafka.annotation.KafkaListener;                    // listener
import org.springframework.stereotype.Component;                              // component
import org.springframework.transaction.annotation.Transactional;              // DB transaction

@Component class PaidListener {                                               // consumer
    private final ProcessedEvents processed; private final Mailer mailer;     // collaborators
    PaidListener(ProcessedEvents p, Mailer m) { this.processed = p; this.mailer = m; } // injection
    @KafkaListener(topics = "order-paid", groupId = "emails")                 // consume
    @Transactional public void on(OrderPaid e) {                              // one DB transaction
        if (!processed.markIfNew(e.eventId())) return;                        // insert into processed_events (unique id); false = seen before
        mailer.queuePaidEmail(e.orderId());                                   // side effect, written in the same transaction (outbox)
    }                                                                         // end on
}                                                                             // end class
```
- **Prevent:** every consumer designed for duplicates; events carry a unique id.

### M2. Events for one order processed out of order
- **Situation:** an order shows "SHIPPED" then flips back to "PAID".
- **Clues:** events were produced without a key (or with a random key).
- **Investigate:** check which partitions the order's events landed in.
- **Root cause:** ordering is guaranteed only within a partition; without a key, events spread across partitions and are consumed in parallel.
- **Fix:** use the order id as the key so all its events go to the same partition:
```java
// not run: key by order id to keep per-order ordering
import org.springframework.kafka.core.KafkaTemplate;                          // producer

class OrderEvents {                                                           // publisher
    private final KafkaTemplate<String, OrderEvent> kafka;                    // injected
    OrderEvents(KafkaTemplate<String, OrderEvent> kafka) { this.kafka = kafka; } // constructor
    void publish(OrderEvent e) { kafka.send("orders", e.orderId(), e); }      // key = orderId -> same partition
}                                                                             // end class
```
- **Prevent:** also store a version/sequence in each event and ignore older ones (protects against replays).

### M3. One bad message blocks the partition (poison pill)
- **Situation:** consumer lag on partition 3 grows forever; logs repeat the same exception.
- **Clues:** the same offset fails again and again (deserialisation error or a bug for that payload).
- **Investigate:** find the failing offset in the logs; inspect that record.
- **Root cause:** a record that can never succeed is retried endlessly.
- **Fix:** limited retries, then a dead-letter topic; and an `ErrorHandlingDeserializer` so bad bytes don't crash the poll loop:
```java
// not run: retry twice, then send to <topic>-dlt
import org.springframework.context.annotation.Bean;                           // bean
import org.springframework.kafka.core.KafkaTemplate;                          // producer for the DLT
import org.springframework.kafka.listener.*;                                  // DefaultErrorHandler, DeadLetterPublishingRecoverer
import org.springframework.util.backoff.FixedBackOff;                         // backoff

class KafkaErrors {                                                           // config fragment
    @Bean DefaultErrorHandler errorHandler(KafkaTemplate<Object, Object> template) { // Boot wires it into listener containers
        var recoverer = new DeadLetterPublishingRecoverer(template);          // publishes to "<topic>-dlt", same partition
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2L)); // 2 retries 1 s apart, then DLT
    }                                                                         // end bean
}                                                                             // end class
```
```yaml
spring:
  kafka:
    consumer:
      key-deserializer: org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
      value-deserializer: org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
      properties:
        spring.deserializer.value.delegate.class: org.springframework.kafka.support.serializer.JacksonJsonDeserializer
```
- **Prevent:** monitor the DLT; a runbook for inspecting and replaying DLT records.

### M4. Consumer lag keeps growing
- **Situation:** events arrive faster than they're processed; lag reaches millions.
- **Clues:** each record calls a slow API; one consumer thread per instance; 12 partitions but 2 instances × concurrency 1.
- **Investigate:** lag per partition, processing time per record, number of active consumers.
- **Root cause:** not enough parallelism (max parallelism = number of partitions) or slow per-record work.
- **Fix:** raise listener concurrency (up to partitions), speed up processing (batching, caching), add partitions for future growth:
```yaml
spring:
  kafka:
    listener:
      concurrency: 6      # 2 instances x 6 threads = 12 consumers for 12 partitions
```
- **Prevent:** alert on lag; capacity-plan partitions for peak load.

### M5. Constant rebalancing
- **Situation:** consumers keep rebalancing; throughput drops and duplicates increase.
- **Clues:** logs show "consumer poll timeout has expired" / members leaving the group.
- **Investigate:** time per batch vs `max.poll.interval.ms` (default 5 min); `max.poll.records` (default 500).
- **Root cause:** processing a batch takes longer than the poll interval, so the broker thinks the consumer died.
- **Fix:** smaller batches (`max.poll.records: 50`), faster processing, or a longer interval if justified.
- **Prevent:** measure batch processing time; alert on rebalance frequency.

### M6. Event published but database transaction rolled back (or the opposite)
- **Situation:** downstream services receive "OrderCreated" for orders that don't exist.
- **Clues:** the code saves the order and sends to Kafka in the same method; the DB commit failed after the send.
- **Investigate:** compare event ids with database rows.
- **Root cause:** two systems (DB and Kafka) can't commit atomically with a plain send.
- **Fix:** the transactional outbox: write the event to an `outbox` table in the same DB transaction; a relay (poller or CDC such as Debezium) publishes it to Kafka afterwards.
- **Prevent:** never "save then send" (or "send then save") across systems without an outbox.

### M7. Messages lost when the producer can't reach the broker
- **Situation:** during a broker maintenance, some events never arrived.
- **Clues:** code calls `kafka.send(...)` and ignores the returned future.
- **Investigate:** search for producer errors; check `acks` and retries.
- **Root cause:** send failures were never observed.
- **Fix:** keep `acks=all` and idempotent producers (Kafka client defaults since 3.0), handle the result, and prefer the outbox for critical events:
```java
// not run: observe the send result
class SafePublish {                                                           // publisher
    void publish(org.springframework.kafka.core.KafkaTemplate<String, String> kafka, String key, String json) { // inputs
        kafka.send("orders", key, json)                                       // returns CompletableFuture<SendResult>
             .whenComplete((ok, ex) -> { if (ex != null) { /* log, metric, retry from outbox */ } }); // never ignore failures
    }                                                                         // end publish
}                                                                             // end class
```
- **Prevent:** alert on producer error metrics; outbox for anything that must not be lost.

### M8. Schema change breaks consumers
- **Situation:** after the producer renamed `amount` to `total`, consumers fail.
- **Clues:** deserialisation errors right after the producer's deploy.
- **Investigate:** compare the payloads before and after.
- **Root cause:** an incompatible change to a shared contract.
- **Fix:** evolve compatibly: add the new field, keep the old one until all consumers move; or use a schema registry with compatibility checks.
- **Prevent:** contract tests between producer and consumers; versioned event types.

### M9. More consumer threads didn't make the backlog shrink
- **Situation:** consumer lag was growing, so the team raised `spring.kafka.listener.concurrency` from 6 to 12, then added two more pods; lag kept growing.
- **Clues:** the topic has 6 partitions; most of the new consumer threads log "Adding newly assigned partitions:" with an empty list.
- **Investigate:** `kafka-consumer-groups --describe --group emails` shows 6 members owning partitions and the rest with none.
- **Root cause:** within a group each partition is read by exactly one consumer, so parallelism is capped by the partition count.
- **Fix:** speed up per-record work (batching, fewer remote calls), or increase partitions, knowing that keys will move to other partitions:
```java
// not run: create the topic with room to grow
import org.apache.kafka.clients.admin.NewTopic;                                // topic definition
import org.springframework.context.annotation.Bean;                           // bean
import org.springframework.kafka.config.TopicBuilder;                         // builder

class Topics {                                                                // part of a @Configuration class
    @Bean NewTopic emails() { return TopicBuilder.name("emails").partitions(24).replicas(3).build(); } // sized for future consumers
}                                                                             // end class
```
- **Prevent:** choose the partition count for the peak parallelism you'll need; alert on lag per partition, not just in total.

### M10. Ordering broke right after the topic was given more partitions
- **Situation:** the day the orders topic went from 6 to 8 partitions, some shipments were created for orders that showed "payment pending".
- **Clues:** for affected orders, `OrderPaid` was consumed before `OrderCreated`; they sat in different partitions.
- **Investigate:** compute the key's partition before and after (`toPositive(murmur2(key)) % n`): most keys map to a new partition, while their older events are still queued in the old one.
- **Root cause:** the key-to-partition mapping depends on the partition count, so per-key ordering isn't guaranteed across the change.
- **Fix:** pause the producers and let consumers drain before adding partitions, or migrate to a new topic with the larger count; make consumers check state transitions (`PAID` only after `CREATED`, otherwise park and retry).
- **Prevent:** size partitions up front; treat a partition change as a migration with a runbook; also make sure every producer (including non-Java ones) uses the murmur2 partitioner.

### M11. Failed records vanished, with only a log line
- **Situation:** finance found 40 payments missing from the ledger service; the producer's logs show they were sent.
- **Clues:** the ledger consumer logged `Backoff FixedBackOff{interval=0, ... maxAttempts=9} exhausted for ...` for each one; there's no dead-letter topic.
- **Investigate:** the listener threw on a new currency code; `DefaultErrorHandler` used its defaults: 10 quick attempts, then the default recoverer, which only logs, and the offset was committed.
- **Root cause:** no recoverer that keeps the record; bad records are skipped and lost.
- **Fix:** publish to a dead-letter topic after a few spaced retries, mark validation errors as not retryable, and replay after the fix:
```java
// not run: keep failed records in orders-dlt
import org.springframework.context.annotation.Bean;                           // bean
import org.springframework.kafka.core.KafkaTemplate;                          // producer for the DLT
import org.springframework.kafka.listener.*;                                  // DefaultErrorHandler, DeadLetterPublishingRecoverer
import org.springframework.util.backoff.FixedBackOff;                         // retry policy

class KafkaErrors {                                                           // part of a @Configuration class
    @Bean DefaultErrorHandler errorHandler(KafkaTemplate<Object, Object> t) { // Boot attaches it to the listener factory
        DefaultErrorHandler h = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(t), new FixedBackOff(1000L, 2L)); // 3 attempts, then <topic>-dlt
        h.addNotRetryableExceptions(IllegalArgumentException.class);          // bad data: straight to the DLT
        return h;                                                             // the handler
    }                                                                         // end bean
}                                                                             // end class
```
- **Prevent:** alert on DLT traffic; keep a tested replay tool; create the DLT with as many partitions as the source topic.

## N. Deployment, Docker and Actuator health
> **In one line:** a deploy goes well when the image is small and reproducible, the app starts fast, readiness gates traffic, liveness only restarts truly stuck apps, and shutdown drains requests.
>
> **Picture:** a theatre: doors open only when the actors are ready (readiness), a stuck actor is replaced (liveness), and at closing time the show ends before the lights go off (graceful shutdown).

### N1. Pods restart in a loop during startup
- **Situation:** new pods are killed before they finish starting; `CrashLoopBackOff`.
- **Clues:** startup takes 60 s; the liveness probe starts after 10 s and fails 3 times.
- **Investigate:** `kubectl describe pod` shows "Liveness probe failed"; app logs show it was still starting.
- **Root cause:** liveness checks start before the app can answer.
- **Fix:** a startup probe that protects slow starts:
```yaml
startupProbe:
  httpGet: { path: /actuator/health/liveness, port: 8080 }
  periodSeconds: 5
  failureThreshold: 30          # up to 150 s to start
livenessProbe:
  httpGet: { path: /actuator/health/liveness, port: 8080 }
  periodSeconds: 10
readinessProbe:
  httpGet: { path: /actuator/health/readiness, port: 8080 }
  periodSeconds: 5
```
- **Prevent:** measure startup time; reduce it (lazy initialisation for non-critical beans, CDS).

### N2. A database outage restarts every pod
- **Situation:** the database went down for 2 minutes and all pods restarted repeatedly.
- **Clues:** the liveness probe pointed at `/actuator/health`, which includes the `db` indicator.
- **Investigate:** check which health URL the liveness probe uses.
- **Root cause:** an external dependency in liveness: restarting can't fix the database and makes recovery slower.
- **Fix:** liveness = `/actuator/health/liveness` (app state only); put external checks in readiness only if taking the pod out of rotation helps.
- **Prevent:** a review rule: liveness never depends on other systems.

### N3. Errors during every rolling deploy
- **Situation:** each deploy causes a burst of 502s.
- **Clues:** pods are killed while serving requests; no graceful shutdown.
- **Investigate:** correlate 502s with pod termination times.
- **Root cause:** the app stops immediately on SIGTERM, and the load balancer still sends traffic for a few seconds.
- **Fix:** graceful shutdown (the default since Boot 3.4) with a phase timeout, plus a short pre-stop delay:
```yaml
server:
  shutdown: graceful                          # stop accepting, finish in-flight requests
spring:
  lifecycle:
    timeout-per-shutdown-phase: 20s           # max wait (default 30s)
# Kubernetes: lifecycle.preStop sleep 5-10 s, terminationGracePeriodSeconds > preStop + 20 s
```
- **Prevent:** a load test running during a deploy in staging.

### N4. The image is 900 MB and builds slowly
- **Situation:** every build uploads a huge image; deploys are slow.
- **Clues:** `FROM` a full JDK image; the fat jar copied as one layer.
- **Investigate:** `docker history` shows the layer sizes.
- **Root cause:** a JDK base instead of a JRE, and dependencies rebuilt into a new layer on every code change.
- **Fix:** multi-stage build with a JRE base and layered jar extraction:
```text
# Dockerfile (not run here: no Docker on this machine)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN ./mvnw -q package -DskipTests && java -Djarmode=tools -jar target/app.jar extract --layers --launcher --destination extracted
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/extracted/dependencies/ ./
COPY --from=build /app/extracted/spring-boot-loader/ ./
COPY --from=build /app/extracted/snapshot-dependencies/ ./
COPY --from=build /app/extracted/application/ ./
USER 1000
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
```
- **Prevent:** or use `mvn spring-boot:build-image` (Buildpacks), which layers automatically.

### N5. Works locally, fails in the container: config not picked up
- **Situation:** in the container, the app uses H2 instead of PostgreSQL.
- **Clues:** the env var is `spring.datasource.url` (with dots), which many shells and platforms can't pass.
- **Investigate:** `/actuator/env` (secured) shows which property sources set the value.
- **Root cause:** environment variables use the relaxed-binding form: upper case with underscores.
- **Fix:** `SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/shop`; secrets from a secret store or mounted files (`spring.config.import=configtree:/run/secrets/`).
- **Prevent:** a startup log line (without secrets) showing the active profile and database host; fail fast if required config is missing (`@Validated` `@ConfigurationProperties`).

### N6. The container runs as root
- **Situation:** a security scan flags that the app runs as root in the container.
- **Clues:** no `USER` instruction in the Dockerfile.
- **Investigate:** `docker run --rm image id` shows uid 0.
- **Root cause:** images run as root by default.
- **Fix:** add a non-root user (`USER 1000`), read-only root filesystem where possible, and write temp files to a mounted volume.
- **Prevent:** an image policy in CI that rejects root images; regular base image updates for CVEs.

### N7. Health shows UP but the app can't serve requests
- **Situation:** `/actuator/health` says UP, but checkout fails because the payment provider credentials expired.
- **Clues:** health includes only db and disk.
- **Investigate:** list the health contributors; think about what "ready" really means for this app.
- **Root cause:** health checks don't cover a critical dependency.
- **Fix:** a custom indicator (cheap, cached, with a timeout) and include it in the readiness group only if losing it should stop traffic; otherwise alert on it:
```java
// not run: custom health indicator (Boot 4 package)
import org.springframework.boot.health.contributor.*;                         // Health, HealthIndicator
import org.springframework.stereotype.Component;                              // component

@Component("paymentProvider") class PaymentHealth implements HealthIndicator { // shows as "paymentProvider"
    private volatile boolean lastCheckOk = true;                              // updated by a scheduled background check
    @Override public Health health() {                                        // must be fast: no remote call here
        return lastCheckOk ? Health.up().build()                              // UP
                           : Health.down().withDetail("reason", "auth failed").build(); // DOWN with a safe detail
    }                                                                         // end health
}                                                                             // end class
```
- **Prevent:** synthetic transactions (a test checkout) that alert end to end.

### N8. Every pod stop takes exactly the grace period and ends in exit 137
- **Situation:** each deploy takes about 30 s longer per pod than it should, and a few requests fail when old pods go away.
- **Clues:** the Dockerfile ends with `ENTRYPOINT java -jar app.jar` (shell form); pod events show the container killed after the grace period; the app log never shows "Commencing graceful shutdown".
- **Investigate:** `docker run` the image and `docker exec <id> ps -o pid,comm`: PID 1 is `sh`, not `java`; `docker stop` takes 10 s (Docker's default) and the exit code is 137.
- **Root cause:** the kubelet sends SIGTERM to PID 1 only. The shell doesn't forward it, so Spring never starts its graceful shutdown and the container is SIGKILLed when the grace period ends.
- **Fix:** exec form, so java is PID 1:
```text
# Dockerfile (not run here: no Docker on this machine)
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/app.jar"]
# or, in a start script: exec java $JAVA_OPTS -jar /app/app.jar
```
- **Prevent:** a local `docker stop` test in CI that expects exit code 143 and the shutdown log line.

### N9. Long GC pauses although the heap is "only" 256 MB
- **Situation:** the service is slow under load; GC logs show long stop-the-world pauses.
- **Clues:** container limit 1 GiB, CPU limit 1, no JVM flags; the GC log says "Using Serial".
- **Investigate:** `java -XX:+PrintFlagsFinal -version | grep -E "MaxHeapSize|UseSerialGC|UseG1GC"` inside the container (or log the effective flags at startup).
- **Root cause:** by default the heap is 25% of the limit (256 MB here), and with fewer than 2 CPUs (or less than about 1792 MB) the JVM doesn't consider itself a server-class machine and picks Serial GC, a single-threaded collector.
- **Fix:** `-XX:MaxRAMPercentage=70`, a CPU limit of at least 2 (or none, with a request), and `-XX:+UseG1GC` if you want G1 regardless.
- **Prevent:** print the effective heap size and collector at startup in every environment; load test with production limits.

### N10. Long downloads fail during deploys although graceful shutdown is on
- **Situation:** report downloads that take 20–35 s are cut off whenever a deploy runs.
- **Clues:** preStop sleep 10 s, `spring.lifecycle.timeout-per-shutdown-phase: 30s`, and no `terminationGracePeriodSeconds` (default 30 s); terminated pods exit with 137.
- **Investigate:** add up the termination budget: preStop (10) + shutdown phase (up to 30) + closing pools = more than 30 s.
- **Root cause:** the grace period starts with preStop; after 30 s the kubelet SIGKILLs the container while Spring is still waiting for requests.
- **Fix:**
```yaml
# Kubernetes Deployment (not run here)
spec:
  template:
    spec:
      terminationGracePeriodSeconds: 50       # preStop 10 + phase 30 + margin 10
      containers:
        - name: app
          lifecycle:
            preStop:
              sleep: { seconds: 10 }          # Kubernetes 1.32+; older: exec sleep
```
- **Prevent:** a review rule: preStop + `timeout-per-shutdown-phase` + margin ≤ grace period; move very long work to async jobs with a download link.

### N11. Old pods fail with "column does not exist" halfway through a rollout
- **Situation:** during a rolling deploy, errors climb on the pods that haven't been replaced yet.
- **Clues:** the new release's Flyway migration ran `ALTER TABLE customers RENAME COLUMN name TO full_name`; old pods still query `name`.
- **Investigate:** match the errors to the old image tag; read the migration in the release.
- **Root cause:** during a rollout (and after a rollback) the previous version runs against the new schema; a rename or drop breaks it at once.
- **Fix:** finish the rollout quickly (or restore the column) now; redo the change as expand → switch → contract:
```sql
-- not run
ALTER TABLE customers ADD COLUMN full_name TEXT;            -- release 1: expand (old code ignores it)
UPDATE customers SET full_name = name WHERE full_name IS NULL; -- backfill; release 1 also writes both columns
ALTER TABLE customers DROP COLUMN name;                     -- release 3: contract, once no running or rollback version reads it
```
- **Prevent:** every migration must be compatible with the previous release; make this a checklist item in code review.

### N12. A token is found in the production image although the Dockerfile deletes it
- **Situation:** a security scan reports a GitHub token inside the image.
- **Clues:** `COPY .npmrc /root/` in one step and `RUN rm /root/.npmrc` in a later step.
- **Investigate:** `docker history --no-trunc image` shows the COPY step; `docker save image | tar` and open that layer's archive: the file is there.
- **Root cause:** each step is a separate layer and every layer ships; the later delete only adds a whiteout that hides the file from the merged view.
- **Fix:** rotate the token immediately, then use a secret mount that never becomes part of a layer:
```text
# Dockerfile (not run here)
RUN --mount=type=secret,id=npmrc,target=/root/.npmrc npm ci
# build: docker build --secret id=npmrc,src=$HOME/.npmrc .
```
- **Prevent:** image secret scanning in CI; multi-stage builds where only the final artefacts are copied.

### N13. Production runs different code than staging with the same tag
- **Situation:** a bug fixed in staging still happens in production, though both run `orders:latest`.
- **Clues:** staging pulled yesterday, production nodes today after another push; `imagePullPolicy: IfNotPresent`, so some nodes still have an older `latest`.
- **Investigate:** compare the image digests (`kubectl get pod -o jsonpath='{..imageID}'`) across environments and nodes.
- **Root cause:** `latest` is a moving label, not a version; which image a node runs depends on when it pulled.
- **Fix:** tag images with the commit sha (and deploy by tag or digest); promote the same digest from staging to production.
- **Prevent:** a policy check that rejects `latest` in manifests; show the build's git sha in `/actuator/info`.

### N14. A rollback makes things worse: "No enum constant OrderStatus.PARTIALLY_SHIPPED"
- **Situation:** the new release has a bug, you roll back, and the old version starts failing on reads.
- **Clues:** the new release added an enum value and wrote it to rows (and messages) while it was live; the old code maps the column to a Java enum.
- **Investigate:** the stack trace from `Enum.valueOf`; count the rows with the new value.
- **Root cause:** data written by the new version isn't readable by the old one; a rollback of code doesn't roll back data.
- **Fix:** roll forward with a fix, or ship the old version with a tolerant mapping:
```java
// not run: tolerant enum reading
enum OrderStatus { NEW, PAID, SHIPPED, UNKNOWN;                                 // UNKNOWN catches values from newer versions
    static OrderStatus from(String s) {                                         // used by a converter or mapper
        try { return valueOf(s); } catch (IllegalArgumentException e) { return UNKNOWN; } // don't crash on new values
    }                                                                           // end from
}                                                                               // end enum
```
- **Prevent:** "can read the new value" ships one release before "starts writing it" (expand/contract for data and message formats).

### N15. A node drain took the whole service down for a minute
- **Situation:** during routine node maintenance, the service returned 503 for about a minute.
- **Clues:** 2 replicas scheduled on the same node; no PodDisruptionBudget; no spread rules.
- **Investigate:** `kubectl get pods -o wide` shows the node of each pod; the drain's eviction times match the outage.
- **Root cause:** a voluntary disruption (drain) evicted both pods at once; new pods needed startup time before becoming ready.
- **Fix:**
```yaml
# not run here
apiVersion: policy/v1
kind: PodDisruptionBudget
metadata: { name: orders-pdb }
spec:
  minAvailable: 1                     # a drain waits instead of evicting the last ready pod
  selector: { matchLabels: { app: orders } }
# plus topologySpreadConstraints on kubernetes.io/hostname and 3+ replicas for important services
```
- **Prevent:** a PDB and spread rules in the service template; check them in review.

## O. Logging and tracing
> **In one line:** good logs are structured, levelled, carry a trace id and never contain secrets; tracing shows where time went across services.
>
> **Picture:** a ship's log with a voyage number on every line, so you can follow one voyage through many ports.

### O1. Can't find all logs for one failing request
- **Situation:** a customer reports an error; logs from 6 services can't be linked.
- **Clues:** no trace id in log lines.
- **Investigate:** check whether tracing is on and whether the log pattern includes the ids.
- **Root cause:** no correlation id propagated and logged.
- **Fix:** add Micrometer Tracing (in Boot 4: `spring-boot-starter-opentelemetry`); Boot then adds `traceId`/`spanId` to logs automatically (`logging.pattern.correlation`), and propagates headers on `RestClient`/`WebClient` built from Boot's builders.
- **Prevent:** return the trace id to clients in an error response field so support can search it.

### O2. Secrets in logs
- **Situation:** an audit finds JWTs and card numbers in log files.
- **Clues:** a filter logs all request headers and bodies at INFO.
- **Investigate:** search logs for `Authorization:` and long digit strings.
- **Root cause:** blanket request logging.
- **Fix:** remove body/header dumping; log only selected safe fields; mask values (`****1234`); purge affected log storage and rotate leaked tokens.
- **Prevent:** a logging guideline, a test that greps logs for sensitive patterns, and log-pipeline masking.

### O3. Stack traces missing from error logs
- **Situation:** logs show "Payment failed: null" with no stack trace.
- **Clues:** `log.error("Payment failed: " + e.getMessage())`.
- **Investigate:** check how exceptions are logged.
- **Root cause:** only the message was logged (and it was null).
- **Fix:** pass the exception as the last argument: `log.error("Payment failed for order {}", orderId, e);` SLF4J prints the full stack trace.
- **Prevent:** a lint rule against logging `e.getMessage()` alone.

### O4. Logs fill the disk
- **Situation:** the node runs out of disk; the app crashes writing logs.
- **Clues:** `app.log` is 40 GB; DEBUG left on; no rotation configured for a custom appender.
- **Investigate:** check file sizes and rotation settings.
- **Root cause:** unbounded log files.
- **Fix:** in containers, log to stdout and let the platform ship and rotate; for files, use Boot's rotation:
```yaml
logging:
  file:
    name: /var/log/app/app.log
  logback:
    rollingpolicy:
      max-file-size: 10MB      # default 10MB
      max-history: 7           # default 7 archives
      total-size-cap: 1GB      # hard cap on all archives
```
- **Prevent:** disk alerts; INFO as the default level.

### O5. Log search can't parse multi-line logs
- **Situation:** each stack trace line appears as a separate log event in the log platform.
- **Clues:** plain text logs shipped line by line.
- **Investigate:** look at the raw lines in the shipper.
- **Root cause:** text logs aren't one event per line.
- **Fix:** structured JSON logging (one JSON object per event, stack trace inside a field): `logging.structured.format.console=ecs` (or `logstash`, `gelf`).
- **Prevent:** structured logs in all environments except local development.

### O6. Traces are missing for most requests
- **Situation:** only about 1 in 10 requests has a trace in the tracing backend.
- **Clues:** default sampling.
- **Investigate:** check `management.tracing.sampling.probability` (default 0.1 = 10%).
- **Root cause:** sampling is working as configured.
- **Fix:** raise it where affordable (`1.0` in staging), or use tail-based sampling in the collector to keep all error and slow traces.
- **Prevent:** decide on sampling deliberately; document that log lines always have trace ids even for unsampled requests.

### O7. The dashboard's "fleet p99" doesn't match what users feel
- **Situation:** the dashboard shows a fleet p99 of 700 ms while the SLO report says 80 ms; nobody knows which to trust.
- **Clues:** the panel averages each pod's p99; one quiet pod on a slow node has a p99 of 1.5 s, busy pods have 60 ms.
- **Investigate:** compare the panel's query with a percentile computed from summed histogram buckets.
- **Root cause:** percentiles can't be averaged: pods carry different traffic, so the mean of their p99s is neither the fleet's p99 nor a bound on it.
- **Fix:** publish histograms (`percentiles-histogram` or SLO buckets) and compute `histogram_quantile` over `sum by (le)` of the bucket rates; show per-pod p99 separately to find outliers.
- **Prevent:** a dashboard review rule: no averaging of percentiles; label which aggregation each panel uses.

### O8. A 0.3% error rate ran all week and nobody was paged
- **Situation:** the monthly report shows the error budget is gone; there was no major incident.
- **Clues:** a steady 0.3% of checkout requests failed for a week after a library upgrade; the SLO is 99.9%.
- **Investigate:** compute the burn rate: 0.3% / 0.1% = 3, which spends a 30-day budget in 10 days but stays far below the fast-burn paging thresholds (14.4 and 6).
- **Root cause:** only fast-burn alerts existed; slow leaks need a slow-burn alert.
- **Fix:** add the SRE Workbook's ticket alert (10% of the budget in 3 days, burn rate 1, with a 6-hour short window); find the failing route by error count per endpoint.
- **Prevent:** review SLO burn weekly; alert on new error types after each release.

### O9. The error alert pages for every blip and keeps firing long after recovery
- **Situation:** on-call engineers get paged for 1-minute spikes that fix themselves, and a real 10-minute incident kept the alert red for an hour.
- **Clues:** the alert is "error rate over 1-hour window > threshold" (long tail after recovery), plus a second "5-minute error rate > 1%" alert (blips).
- **Investigate:** replay past incidents against the rules; count pages that needed no action.
- **Root cause:** single-window alerts: a long window is slow to start and slow to stop; a short window is noisy.
- **Fix:** multiwindow, multi-burn-rate alerts: page only when both the 1-hour and the 5-minute windows exceed burn rate 14.4 (and 6-hour plus 30-minute at 6); the short window makes the alert stop about 5 minutes after errors stop.
- **Prevent:** track alert precision (pages that needed action) as a team metric; delete alerts nobody acts on.

## P. Symptom lookup and quick revision
> **In one line:** start from what you can see (an error message, a status code or a metric) and jump to the scenario that explains it.
>
> **Picture:** the index at the back of a repair manual: find the noise the car makes, then turn to the page.

| You see | First suspects | Scenarios |
|---|---|---|
| App won't start, "APPLICATION FAILED TO START" | missing bean, port in use, bad config, migration failure | A1–A7, B1, B2, C5, C6 |
| `NoUniqueBeanDefinitionException` / circular reference | two candidates, constructor cycle | B2, A5 |
| 404 / 405 / 415 | mapping path, HTTP method, Content-Type | D1, D2 |
| 400 expected but data saved | `@Valid` missing, validation starter missing | D3 |
| 500 with SQL text in body | catch-all handler leaking messages | D4, D5 |
| One list call = hundreds of queries | N+1 | E1 |
| `LazyInitializationException` | access after the transaction | E2 |
| Partial data after an error | checked exception, swallowed exception | E3, E4 |
| `UnexpectedRollbackException` | inner REQUIRED method failed | E5 |
| "Connection is not available, request timed out" | slow queries, remote calls in transactions, leaks | F1–F5, E9 |
| p99 up, p50 normal | missing index, slow dependency, GC | G1, G2, G5 |
| CPU 100% | hot loop / regex: take thread dumps or JFR | G4 |
| Heap after GC keeps rising | leak: static map, ThreadLocal, listeners | H1, H3, H7 |
| `OOMKilled`, exit 137, no Java OOM | heap + non-heap > container limit | H2 |
| 401 everywhere | default security, JWT issuer/audience/clock | I1, I3 |
| 403 | CSRF, role mapping, authorisation | I2, I4 |
| Browser CORS error, curl works | CORS config / preflight blocked | I5 |
| Old data after update | missing eviction, local caches per pod | J2, J3 |
| `@Cacheable`/`@Async`/`@Transactional` ignored | proxy not applied: self-invocation, not enabled | B4, J1, K1 |
| Job ran 3 times / at 05:30 | per-instance scheduling, cron zone | K5, K6 |
| Everything slow when one service is slow | no timeouts, no circuit breaker | G2, L1, L3 |
| Traffic ×27 during an incident | layered retries | L2 |
| Duplicates from Kafka | at-least-once, no idempotency | M1 |
| Kafka lag stuck on one partition | poison message | M3 |
| Lag grows, extra consumers idle | partitions cap parallelism | M9 |
| Out-of-order events after adding partitions | keys moved partitions | M10, M2 |
| Records missing, "Backoff ... exhausted" in logs | default recoverer only logs | M11, M3 |
| Fallback everywhere, no errors | breaker open, no alert | L9 |
| Timeouts after adding a concurrency limit | callers wait for permits | L10 |
| Cancelled order still charged | best-effort compensation | L11, L6 |
| Restart loop on deploy / DB outage | probes misconfigured | N1, N2 |
| 502s on every deploy | no graceful shutdown | N3 |
| Shutdown always takes the full grace period, exit 137 | shell-form `ENTRYPOINT`: SIGTERM not forwarded | N8 |
| Long GC pauses in a small container | 25% default heap, Serial GC with 1 CPU | N9, H2 |
| Long requests cut during deploys despite graceful shutdown | preStop + phase timeout > grace period | N10, N3 |
| "Column does not exist" on old pods mid-rollout | rename/drop not backward compatible | N11 |
| Secret found in image, Dockerfile deletes it | earlier layer still ships it | N12 |
| Same tag, different code in two environments | `latest` tag, `IfNotPresent` | N13 |
| Rollback fails reading new data | new enum value written by the newer version | N14 |
| Whole service down during node maintenance | no PodDisruptionBudget, pods on one node | N15 |
| Pool timeouts right after enabling virtual threads | thread limit was the only concurrency limit | F7 |
| Page slow ~10% of the time, every service within its p99 | fan-out tail | G8 |
| Fine at 70% load, terrible at 95% | queueing near saturation, bursty arrivals | G9 |
| Daily spike at the same time, cache hit rate drops | synchronised TTL expiry | J8, J4 |
| Dashboard p99 disagrees with the SLO report | averaged percentiles | O7 |
| Budget gone with no incident | slow burn, no ticket alert | O8 |
| Pages for blips, alert red long after recovery | single-window alerts | O9 |
| Can't link logs across services | no trace id | O1 |

**Five habits that prevent most of these incidents:**
1. A timeout on every network call, and no network calls inside a transaction.
2. Services return DTOs; `open-in-view=false`; check the SQL count per endpoint.
3. Everything that can be retried or redelivered is idempotent (keys, unique constraints).
4. Every cache, queue and pool is bounded and has a metric and an alert.
5. Liveness checks the app only; readiness gates traffic; shutdown is graceful.

**How to answer a scenario question in an interview (60–90 seconds):**
1. *Clarify:* "Is it all endpoints or one? Since when? Any deploy?"
2. *Evidence first:* metrics → traces → logs → thread/heap dumps.
3. *Name the likely causes* in order of probability.
4. *Fix now* (mitigate: roll back, scale, flip a flag), then *fix properly* (code change).
5. *Prevent:* a test, an alert or a rule so it can't happen silently again.
