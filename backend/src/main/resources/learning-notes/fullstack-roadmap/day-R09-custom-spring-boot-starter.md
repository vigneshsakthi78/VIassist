# Day R9: Build Your Own Spring Boot Starter

**Track:** Fullstack roadmap, backend gaps (Month 3: Spring Boot internals). Practice: [day-R09-practice.md](day-R09-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), M6 + M7 Partly):**
- A custom auto-configuration.
- `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
- The `@ConditionalOn*` family.
- `@ConfigurationProperties` with generated IDE metadata.
- Testing with `ApplicationContextRunner`.
- How auto-configurations are ordered.
- Relaxed binding: which property and environment-variable spellings actually bind.

**How this was checked:** a real 3-module Maven build (`vessel-tracker-spring-boot-autoconfigure`, `vessel-tracker-spring-boot-starter`, `app`) on **Spring Boot 3.5.16** with Maven 3.9.9 and JDK 21.0.13, in `/tmp/rb/r09` (removed afterwards). The 6 `ApplicationContextRunner` tests ran under Maven Surefire and all passed. Every *Real output* block is pasted from those runs. Anything not run says **from memory, not run on the box**.

**One-line summary of the day:** a starter is just a jar with a configuration class listed in the `AutoConfiguration.imports` file. Spring Boot loads every listed class, sorts the classes, and keeps only those whose `@ConditionalOn...` checks pass. `@ConditionalOnMissingBean` lets the application override any bean simply by defining its own.

---

## Contents
1. What a starter is (and the two-module naming rule)
2. The project we built (real files)
3. `@ConfigurationProperties` and the generated metadata (real JSON)
4. The auto-configuration class and the `.imports` file (real)
5. The conditions, one by one (real `--debug` report)
6. Using the starter in an app: default, disabled, overridden, with and without Jackson (real)
7. Testing with `ApplicationContextRunner` (real: 6 tests, 0 failures)
8. Ordering: `after`, `before`, `@AutoConfigureOrder`, and why order changes results (real)
9. Relaxed binding: property and env-var spellings (real, 1,200 keys)
10. Built-in explained: how Spring Boot finds and filters auto-configurations
11. Common mistakes and gotchas
12. Interview Q&A
13. Scenario questions
14. Revision summary

---

## 1. What a starter is (and the two-module naming rule)

**One line:** a starter is a dependency you add, and it brings a ready-configured feature. Inside, the **autoconfigure** module holds the code and the **starter** module only pulls in dependencies.

**Analogy:** a hotel room. The **starter** is the booking: one thing you ask for. The **auto-configuration** is housekeeping, which sets up the bed, towels and Wi-Fi only if you haven't brought your own (`@ConditionalOnMissingBean`), only if the room has the right socket (`@ConditionalOnClass`), and only if you didn't put up the "do not disturb" sign (`@ConditionalOnProperty(enabled=false)`).

| Module | Contains | Name rule |
|---|---|---|
| `xyz-spring-boot-autoconfigure` | `@AutoConfiguration` classes, `@ConfigurationProperties`, the `.imports` file, optional dependencies | your own starters: `xyz-spring-boot-...`. **Never** `spring-boot-starter-xyz`, which is reserved for the Spring team |
| `xyz-spring-boot-starter` | **no code**, just a POM depending on autoconfigure + the libraries the feature needs | what users add |

Small internal starters often merge the two modules into one, which is fine. The split helps when the auto-config supports **optional** libraries (here, Jackson) and the starter picks a sensible default set.

**MACK use case:** every MACK microservice repeats the same setup: a vessel-tracking client, a common audit logger, the Solverminds header filter. Put it in a `mack-common-spring-boot-starter`. Then each service just adds the dependency and overrides only what differs.

---

## 2. The project we built (real files)

```text
tracker-parent/                                  (parent: spring-boot-starter-parent 3.5.16)
├── vessel-tracker-spring-boot-autoconfigure/
│   ├── src/main/java/com/sm/tracker/autoconfigure/
│   │   ├── TrackerProperties.java              @ConfigurationProperties("sm.tracker")
│   │   ├── VesselTracker.java                  interface
│   │   ├── HttpVesselTracker.java              default implementation
│   │   ├── JsonPositionParser.java             needs Jackson (optional)
│   │   └── TrackerAutoConfiguration.java       @AutoConfiguration
│   ├── src/main/resources/META-INF/spring/
│   │   └── org.springframework.boot.autoconfigure.AutoConfiguration.imports
│   └── src/test/java/.../TrackerAutoConfigurationTest.java
├── vessel-tracker-spring-boot-starter/          (pom only)
└── app/                                         (a consumer: @SpringBootApplication)
```
Autoconfigure dependencies:
```xml
<dependency>spring-boot-autoconfigure</dependency>
<dependency>spring-boot-configuration-processor  <optional>true</optional></dependency>   <!-- generates property metadata -->
<dependency>spring-boot-autoconfigure-processor  <optional>true</optional></dependency>   <!-- generates condition metadata (faster startup) -->
<dependency>jackson-databind                     <optional>true</optional></dependency>   <!-- compile against it, don't force it on users -->
<dependency>spring-boot-starter-test             <scope>test</scope></dependency>
```
**`<optional>true</optional>`** means "I compile against this, but whoever depends on me doesn't get it automatically". That is exactly what `@ConditionalOnClass` needs.

---

## 3. `@ConfigurationProperties` and the generated metadata (real JSON)

**One line:** a plain class whose fields are filled from `sm.tracker.*` properties. It is type-safe (a `Duration` and a `List` are converted for you), and the annotation processor turns your **Javadoc** into IDE auto-complete help.

```java
/** Settings for the vessel tracker client. */
@ConfigurationProperties(prefix = "sm.tracker")
public class TrackerProperties {
  /** Turn the tracker on or off. */
  private boolean enabled = true;
  /** Base URL of the AIS position service. */
  private String baseUrl = "https://ais.example.com";
  /** How long to wait for the AIS service. */
  private Duration timeout = Duration.ofSeconds(5);
  /** Ports to watch, as UN/LOCODEs. */
  private List<String> watchPorts = new ArrayList<>();
  // getters + setters
}
```
**Real generated file** `target/classes/META-INF/spring-configuration-metadata.json` (trimmed):
```json
{
  "groups": [ { "name": "sm.tracker", "type": "com.sm.tracker.autoconfigure.TrackerProperties", ... } ],
  "properties": [
    { "name": "sm.tracker.base-url", "type": "java.lang.String", "description": "Base URL of the AIS position service.", "defaultValue": "https:\/\/ais.example.com" },
    { "name": "sm.tracker.enabled", "type": "java.lang.Boolean", "description": "Turn the tracker on or off.", "defaultValue": true },
    { "name": "sm.tracker.timeout", "type": "java.time.Duration", "description": "How long to wait for the AIS service.", "defaultValue": "5s" },
    { "name": "sm.tracker.watch-ports", "type": "java.util.List<java.lang.String>", "description": "Ports to watch, as UN\/LOCODEs." }
  ],
  "hints": []
}
```
- Field `baseUrl` becomes the property `base-url`. Kebab-case is the canonical form.
- The default `Duration.ofSeconds(5)` became `"5s"`. The processor reads simple field initialisers.
- IntelliJ and VS Code read this file to auto-complete `application.properties`. Without the processor, your users get "unknown property" warnings.
- You can add hints (allowed values) and deprecations in `META-INF/additional-spring-configuration-metadata.json` (from memory, not run on the box).

**Immutable alternative** (Spring Boot 3 detects a single constructor automatically, from memory, not run on the box):
```java
@ConfigurationProperties("sm.tracker")
public record TrackerProperties(@DefaultValue("true") boolean enabled, @DefaultValue("https://ais.example.com") String baseUrl,
                                @DefaultValue("5s") Duration timeout, List<String> watchPorts) {}
```
Add `@Validated` and `@NotBlank` and similar (with `spring-boot-starter-validation`) to fail fast on bad configuration.

---

## 4. The auto-configuration class and the `.imports` file (real)

```java
@AutoConfiguration                                                       // = @Configuration(proxyBeanMethods = false) + ordering attributes
@ConditionalOnProperty(prefix = "sm.tracker", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(TrackerProperties.class)                  // registers and binds TrackerProperties as a bean
public class TrackerAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean                                              // type defaults to the return type: VesselTracker
  public VesselTracker vesselTracker(TrackerProperties props) { return new HttpVesselTracker(props); }

  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(ObjectMapper.class)                                // safe: checked by name from bytecode before loading the class
  static class JacksonParserConfiguration {
    @Bean @ConditionalOnMissingBean
    JsonPositionParser jsonPositionParser(ObjectProvider<ObjectMapper> om) { return new JsonPositionParser(om.getIfAvailable(ObjectMapper::new)); }
  }
}
```
**The registration file** (one fully-qualified class name per line):
```text
src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
com.sm.tracker.autoconfigure.TrackerAutoConfiguration
```
- Since Spring Boot 3.0 this file replaces the old `spring.factories` key `EnableAutoConfiguration` (the old key was removed in 3.0, from memory).
- **Never** let component scanning pick up auto-configuration classes. Put them in a package the app won't scan, or they'll be processed as normal configs, before user beans, and `@ConditionalOnMissingBean` breaks.
- `ObjectProvider<ObjectMapper>` means "give me one if it exists". That keeps the bean working even when no `ObjectMapper` bean is defined.

**Real generated condition metadata** (`META-INF/spring-autoconfigure-metadata.properties`, from `spring-boot-autoconfigure-processor`):
```text
com.sm.tracker.autoconfigure.TrackerAutoConfiguration=
com.sm.tracker.autoconfigure.TrackerAutoConfiguration$JacksonParserConfiguration=
com.sm.tracker.autoconfigure.TrackerAutoConfiguration$JacksonParserConfiguration.ConditionalOnClass=com.fasterxml.jackson.databind.ObjectMapper
```
Boot reads this file to filter out `@ConditionalOnClass` misses **without loading the classes**, which makes startup faster (section 10).

---

## 5. The conditions, one by one (real `--debug` report)

| Condition | Passes when | Typical use |
|---|---|---|
| `@ConditionalOnClass(X.class)` / `(name = "a.b.X")` | class X is on the classpath | only configure Jackson support if Jackson is present |
| `@ConditionalOnMissingClass` | class absent | fallback implementation |
| `@ConditionalOnBean(T.class)` | a bean of type T is **already registered** | "configure a health check only if a DataSource exists" |
| `@ConditionalOnMissingBean` | no bean of that type yet | **let users override** |
| `@ConditionalOnProperty(prefix, name, havingValue, matchIfMissing)` | the property equals `havingValue` (or is missing and `matchIfMissing = true`) | on/off switches |
| `@ConditionalOnWebApplication` / `OnNotWebApplication` | servlet/reactive app or not | web-only beans |
| `@ConditionalOnResource("classpath:x.yml")` | the resource exists | |
| `@ConditionalOnExpression("${a} and ${b}")` | a SpEL expression is true | last resort |
| `@ConditionalOnSingleCandidate(T.class)` | exactly one T bean, or one primary | |
| `@ConditionalOnThreading(VIRTUAL)` | virtual threads enabled (Boot 3.2+, from memory) | |

**Real output of `java ... App --debug`** (the CONDITIONS EVALUATION REPORT, our part):
```text
   TrackerAutoConfiguration matched:
      - @ConditionalOnProperty (sm.tracker.enabled=true) matched (OnPropertyCondition)

   TrackerAutoConfiguration#vesselTracker matched:
      - @ConditionalOnMissingBean (types: com.sm.tracker.autoconfigure.VesselTracker; SearchStrategy: all) did not find any beans (OnBeanCondition)

   TrackerAutoConfiguration.JacksonParserConfiguration:
      Did not match:
         - @ConditionalOnClass did not find required class 'com.fasterxml.jackson.databind.ObjectMapper' (OnClassCondition)
```
This report is **the** debugging tool for "why is my bean (not) there?". In a web app the same information is at `/actuator/conditions`.

**Important rule:** `@ConditionalOnBean` and `@ConditionalOnMissingBean` only see beans **registered so far**. Use them **only in auto-configurations**, which run after all user configuration. In a normal `@Configuration` the result depends on parsing order and is unreliable (the Spring Boot docs say this explicitly, from memory).

---

## 6. Using the starter in an app: default, disabled, overridden, with and without Jackson (real)

`app/application.properties`:
```properties
sm.tracker.watch-ports=INMAA,NLRTM
sm.tracker.timeout=2s
```
**Real output:**
```text
== default
VesselTracker beans: [vesselTracker]
describe: HttpVesselTracker(https://ais.example.com, timeout=PT2S, ports=[INMAA, NLRTM])
JsonPositionParser beans: []                                  ← Jackson is optional in autoconfigure, so not on the app's classpath

== disabled  (--sm.tracker.enabled=false)
VesselTracker beans: []
JsonPositionParser beans: []

== with jackson on classpath  (jackson-databind 2.21.4 added)
VesselTracker beans: [vesselTracker]
describe: HttpVesselTracker(https://ais.example.com, timeout=PT2S, ports=[INMAA, NLRTM])
JsonPositionParser beans: [jsonPositionParser]                ← @ConditionalOnClass now passes

== user defines its own bean   (@Bean VesselTracker fakeTracker() in App2)
VesselTracker beans: [fakeTracker] -> FakeTracker for tests   ← auto-config backed off
```
**Dry run of the override:**
1. User configuration is processed first, so `fakeTracker` is registered.
2. The auto-config runs, and `@ConditionalOnMissingBean(VesselTracker)` finds `fakeTracker`.
3. It skips `vesselTracker`, leaving exactly one bean, with no `@Primary` needed.

That's how every Spring Boot default works: define your own `ObjectMapper`, `DataSource` or `RestClient.Builder` and Boot steps aside.

---

## 7. Testing with `ApplicationContextRunner` (real: 6 tests, 0 failures)

**One line:** `ApplicationContextRunner` starts a tiny, fast application context per test, with exactly the auto-configs, user configs, properties and classloader you choose. There's no `@SpringBootTest`, no web server and no full classpath scan.

```java
private final ApplicationContextRunner runner = new ApplicationContextRunner()
    .withConfiguration(AutoConfigurations.of(TrackerAutoConfiguration.class));

@Test void createsDefaultBeans() {
  runner.run(ctx -> {
    assertThat(ctx).hasSingleBean(VesselTracker.class).hasSingleBean(JsonPositionParser.class);
    assertThat(ctx.getBean(VesselTracker.class)).isInstanceOf(HttpVesselTracker.class);
  });
}
@Test void bindsProperties() {
  runner.withPropertyValues("sm.tracker.base-url=http://ais.local", "sm.tracker.timeout=750ms", "sm.tracker.watch-ports=INMAA,SGSIN")
      .run(ctx -> {
        TrackerProperties p = ctx.getBean(TrackerProperties.class);
        assertThat(p.getTimeout()).isEqualTo(Duration.ofMillis(750));
        assertThat(p.getWatchPorts()).containsExactly("INMAA", "SGSIN");
        assertThat(ctx.getBean(VesselTracker.class).describe()).isEqualTo("HttpVesselTracker(http://ais.local, timeout=PT0.75S, ports=[INMAA, SGSIN])");
      });
}
@Test void backsOffWhenUserDefinesTracker() {
  runner.withUserConfiguration(UserConfig.class).run(ctx -> {
    assertThat(ctx).hasSingleBean(VesselTracker.class);
    assertThat(ctx.getBean(VesselTracker.class).describe()).isEqualTo("mine");
  });
}
@Test void disabledByProperty() {
  runner.withPropertyValues("sm.tracker.enabled=false")
        .run(ctx -> assertThat(ctx).doesNotHaveBean(VesselTracker.class).doesNotHaveBean(TrackerProperties.class));
}
@Test void noJacksonNoParser() {
  runner.withClassLoader(new FilteredClassLoader(ObjectMapper.class))          // pretend Jackson isn't on the classpath
        .run(ctx -> assertThat(ctx).hasSingleBean(VesselTracker.class).doesNotHaveBean(JsonPositionParser.class));
}
@Test void badDurationFailsStartup() {
  runner.withPropertyValues("sm.tracker.timeout=soon").run(ctx -> {
    assertThat(ctx).hasFailed();
    System.out.println("STARTUP FAILURE: " + ctx.getStartupFailure().getClass().getSimpleName() + " / root: " + rootCause(ctx.getStartupFailure()).getMessage());
  });
}
```
**Real output** (Surefire report + the printed line):
```text
STARTUP FAILURE: UnsatisfiedDependencyException / root: 'soon' is not a valid duration
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.534 s -- in com.sm.tracker.autoconfigure.TrackerAutoConfigurationTest
```
- 6 contexts in about 0.5 s, because each one only has our auto-config.
- `FilteredClassLoader` is the standard way to test `@ConditionalOnClass` branches.
- `hasFailed()` plus `getStartupFailure()` test "bad configuration fails fast". The outer exception is `UnsatisfiedDependencyException` because the `vesselTracker` bean needed the properties bean, which couldn't bind. Look at the **root cause** for the real reason.
- Related runners: `WebApplicationContextRunner` and `ReactiveWebApplicationContextRunner` (from memory, not run on the box).

---

## 8. Ordering: `after`, `before`, `@AutoConfigureOrder`, and why order changes results (real)

**One line:** auto-configurations are first sorted alphabetically, then by `@AutoConfigureOrder`, then rearranged so that every class comes after the classes it names in `after` (and before those in `before`). Because `@ConditionalOnBean` only sees beans registered so far, **the order can change which beans exist**.

```java
@AutoConfiguration(after = DataSourceAutoConfiguration.class)     // "run me after the DataSource is set up"
@ConditionalOnBean(DataSource.class)
public class AuditAutoConfiguration { ... }
```
**Dry run** (practice P1 examples, matching the real Spring behaviour):
```text
A0: @ConditionalOnBean(T1)        A1: @ConditionalOnMissingBean(T1), defines T1
no ordering   → A0 runs first (alphabetical): no T1 yet → skipped;  A1 → T1.       Result: T0=0, T1=1
A0 after A1   → A1 first → T1;  then A0 sees T1 → T0.                              Result: T0=1, T1=1
```
Forget `after` and your bean silently goes missing on some machines (whenever class names change the alphabetical order). Practice P1 simulates the real sorter and conditions. It was checked against **800 real `ApplicationContextRunner` runs** with 6 generated auto-configurations each.

---

## 9. Relaxed binding: property and env-var spellings (real, 1,200 keys)

**One line:** in property files, case, dashes and underscores inside a name don't matter. In environment variables, `_` separates levels, a trailing number is a list index, and the "legacy" form (where every `.` and `-` became `_`) also works, but only if it matches exactly.

**Real results** (each key bound with Spring Boot's real `Binder` to `TrackerProperties`, using a property source named `systemEnvironment` for env-style keys):
```text
sm.tracker.base-url        -> sm.tracker.base-url
sm.tracker.baseUrl         -> sm.tracker.base-url
sm.tracker.base_url        -> sm.tracker.base-url
sm.tracker.baseurl         -> sm.tracker.base-url
sm.tracker.BASE-URL        -> sm.tracker.base-url
SM_TRACKER_BASEURL         -> sm.tracker.base-url      ← canonical env form (dashes removed)
SM_TRACKER_BASE_URL        -> sm.tracker.base-url      ← legacy form ('-' written as '_')
SM__TRACKER_BASE_URL       -> none                     ← double underscore breaks the legacy match
SM_TRACKER_WATCHPORTS_0    -> watch-ports[0]
SM_TRACKER_WATCH_PORTS_0   -> watch-ports[0]
SM_TRACKER_TIME_OUT        -> none                     ← 'timeout' has no dash, so TIME_OUT means time.out
sm.tracker.watchPorts[1]   -> error: The elements [sm.tracker.watchports[1]] were left unbound.   ← list indexes must start at 0
```
- **Disclosed:** my first probe named the env-style property source `"env"`. Then `SM_TRACKER_BASEURL` bound to **nothing**, because Spring Boot only applies the environment-variable name mapping to a source named `systemEnvironment`. I renamed it and re-ran everything. In a real app the OS environment always has that name, so this only matters in tests that build sources by hand.
- **Rule for Kubernetes/Docker env vars:** take the canonical property, replace `.` with `_`, **remove** the `-`, and uppercase it: `sm.tracker.base-url` → `SM_TRACKER_BASEURL`. List element `[0]` → `_0_` or a trailing `_0`.
- Practice P2 is this binder, checked on 1,200 random real keys.

---

## 10. Built-in explained: how Spring Boot finds and filters auto-configurations

**One line:** `@SpringBootApplication` includes `@EnableAutoConfiguration`, which imports `AutoConfigurationImportSelector`. That selector reads every `.imports` file on the classpath, drops exclusions and quick `OnClass` misses, sorts the rest, and hands them to the configuration parser **after** all user configuration.

**Simple equivalent code:**
```java
List<String> selectAutoConfigurations(ClassLoader cl, Environment env) {
  List<String> names = new ArrayList<>();
  for (URL url : cl.getResources("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"))
    names.addAll(readLines(url));                                   // every jar contributes (~150 classes from Boot itself)
  names = new ArrayList<>(new LinkedHashSet<>(names));              // de-duplicate
  names.removeAll(exclusions(env));                                 // @SpringBootApplication(exclude=...), spring.autoconfigure.exclude
  Properties meta = load("META-INF/spring-autoconfigure-metadata.properties");
  names.removeIf(n -> {                                             // fast filter: no class loading
    String req = meta.getProperty(n + ".ConditionalOnClass");
    return req != null && Arrays.stream(req.split(",")).anyMatch(c -> !isPresent(c, cl));
  });
  return sort(names);                                               // alphabetical → @AutoConfigureOrder → after/before (practice P1)
}
// later, ConfigurationClassParser processes each class in that order; full conditions (OnBean, OnProperty...) are evaluated then
```
- **Complexity:** O(number of candidates) to read and filter, plus O(V + E) for the after/before sort. The fast `OnClass` filter is why ~150 candidate classes cost only milliseconds.
- **Why user config comes first:** `AutoConfigurationImportSelector` is a `DeferredImportSelector`, which Spring processes only after all regular `@Configuration` classes are parsed. That ordering is what makes `@ConditionalOnMissingBean` back off correctly.
- `isPresent` uses `ClassUtils.isPresent`, which tries to load the class and catches `ClassNotFoundException` (from memory of the source).

---

## 11. Common mistakes and gotchas

1. Auto-config class inside a component-scanned package → processed as user config → `@ConditionalOnMissingBean` misfires.
2. Forgetting the `.imports` file (or a typo in it) → the starter silently does nothing. Check the `--debug` report: your class won't appear at all.
3. Using `@ConditionalOnBean` in a regular `@Configuration` → depends on parsing order.
4. Referencing optional classes in **method signatures** of the outer auto-config class → `NoClassDefFoundError` when the class is absent. Put them in a nested `@ConditionalOnClass` config (as we did with `JacksonParserConfiguration`).
5. Non-optional heavy dependencies in autoconfigure → every user gets them.
6. Naming your starter `spring-boot-starter-x` (reserved).
7. No configuration processor → no IDE help, and typos go unnoticed.
8. Missing `after = ...` when you depend on another auto-config's bean → a bean that sometimes isn't there.
9. `@ConditionalOnMissingBean` on a broad type (`Object`, `Executor`) → backs off because of unrelated beans.
10. Env var `SM_TRACKER_TIME_OUT` for `timeout`, or list index gaps (`[1]` without `[0]`).
11. Testing starters only with `@SpringBootTest` → slow and can't easily simulate a missing class. Use `ApplicationContextRunner` + `FilteredClassLoader`.

---

## 12. Interview Q&A

**Q1. How does Spring Boot auto-configuration work?** `@EnableAutoConfiguration` imports a deferred selector that reads `META-INF/spring/...AutoConfiguration.imports` from all jars, filters with conditions, sorts, and registers the matching configs after user configuration.

**Q2. `spring.factories` vs `AutoConfiguration.imports`?** Boot 2.7 introduced the `.imports` file. Boot 3 removed auto-config registration via `spring.factories` (that file is still used for other extension points such as `EnvironmentPostProcessor`, from memory).

**Q3. How does a user override a bean from your starter?** By defining a bean of the same type. The starter's `@ConditionalOnMissingBean` backs off (real: `[fakeTracker]` only).

**Q4. Why should `@ConditionalOnBean` be used only in auto-configurations?** It sees only bean definitions registered so far. Auto-configs run after user configs, and in a defined order.

**Q5. How do you control the order of auto-configurations?** `@AutoConfiguration(after/before = ...)`, or `@AutoConfigureAfter/Before`, plus `@AutoConfigureOrder` for coarse ordering. Never `@Order` (that's for beans, not config classes).

**Q6. How do you test an auto-configuration?** With `ApplicationContextRunner`: `withConfiguration(AutoConfigurations.of(...))`, `withUserConfiguration`, `withPropertyValues`, `withClassLoader(new FilteredClassLoader(...))`, then AssertJ `hasSingleBean`, `doesNotHaveBean` and `hasFailed`.

**Q7. What does `spring-boot-configuration-processor` do?** It generates `spring-configuration-metadata.json` from `@ConfigurationProperties` (names, types, Javadoc descriptions, defaults) for IDE auto-completion.

**Q8. `@ConfigurationProperties` vs `@Value`?** `@ConfigurationProperties` is type-safe, groups related settings, supports relaxed binding, validation and metadata. `@Value` is for a single value, and SpEL in it is checked only at runtime.

**Q9. What is relaxed binding?** Equivalent spellings that bind to the same property: `base-url`, `baseUrl`, `base_url`, `BASE-URL`, env `SM_TRACKER_BASEURL` (and legacy `SM_TRACKER_BASE_URL`).

**Q10. How do you find out why an auto-config didn't apply?** Run with `--debug`, or set `logging.level.org.springframework.boot.autoconfigure=DEBUG`, or use `/actuator/conditions`. Read the matched/did-not-match reasons.

**Q11. How do you exclude an auto-configuration?** `@SpringBootApplication(exclude = X.class)` or `spring.autoconfigure.exclude=...`.

---

## 13. Scenario questions

**S1. "Every MACK service copies the same 200 lines of config for audit logging and the Solverminds request-header filter."** Build `mack-common-spring-boot-starter` with an `@AutoConfiguration`, `@ConditionalOnMissingBean` on every bean, an `enabled` switch, properties with Javadoc, and `ApplicationContextRunner` tests. Release it as an internal Maven artifact.

**S2. "We added the starter but the bean isn't created."** Check, in order: the `.imports` file path and spelling; the `--debug` report; whether the class is excluded; whether a condition failed (property, missing class); whether a user bean made it back off.

**S3. "The app crashes with `NoClassDefFoundError: com/fasterxml/jackson/...` on a service without Jackson."** The auto-config references Jackson types outside a `@ConditionalOnClass`-guarded nested class. Move those beans into the guarded nested config.

**S4. "Our audit bean exists on dev but not in prod."** It uses `@ConditionalOnBean(DataSource)` without `after = DataSourceAutoConfiguration.class`, so the order differs. Add `after`.

**S5. "Ops set `SM_TRACKER_TIME_OUT=10s` in Kubernetes and nothing changed."** It binds `sm.tracker.time.out`, not `timeout`. Use `SM_TRACKER_TIMEOUT` (real: `TIME_OUT` → none).

**S6. "A starter should only configure a client in web apps and only if the user didn't set `client.url` to empty."** Use `@ConditionalOnWebApplication`, `@ConditionalOnProperty("client.url")` (which matches when the property is present and not `false`; from memory, not run on the box), `@ConditionalOnMissingBean`, and test each branch with the runner.

---

## 14. Revision summary

- Starter = autoconfigure module (code, `.imports`, optional dependencies) + starter POM (dependencies only). Name it `xyz-spring-boot-starter`.
- `.imports` file: `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`, one class per line.
- `@AutoConfiguration` + `@ConditionalOnProperty` switch + `@EnableConfigurationProperties` + `@ConditionalOnMissingBean` beans + a nested `@ConditionalOnClass` config for optional libraries.
- Configuration processor → `spring-configuration-metadata.json` (Javadoc becomes descriptions, `5s` defaults). Autoconfigure processor → fast `OnClass` filtering.
- The `--debug` report shows matched / did-not-match reasons (real).
- The user's bean wins (real `[fakeTracker]`). Disabled → no beans. Jackson present → parser bean.
- `ApplicationContextRunner`: 6 real tests in 0.53 s. `FilteredClassLoader` simulates a missing class. `hasFailed()` covers bad config ('soon' is not a valid duration).
- Order: alphabetical → `@AutoConfigureOrder` → after/before. `OnBean` sees only earlier beans, so order changes results.
- Relaxed binding: properties ignore case/`-`/`_`. Env var: `.`→`_`, drop `-`, uppercase. Legacy `BASE_URL` also works, `TIME_OUT` doesn't. List indexes start at 0.
