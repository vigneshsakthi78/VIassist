# Backend Day 11: Spring Boot Project Anatomy and Configuration (properties, YAML, profiles, @ConfigurationProperties, and which value wins)

**Goal:**
- Open any Spring Boot project and know what every file and folder is for: the build file, the main class, `src/main/resources`, `application.properties`/`application.yml`, tests, and the executable jar the build produces.
- Know what `SpringApplication.run(...)` does between `main` and "Started ShopApplication in 2.1 seconds".
- Write configuration in properties or YAML, split it by profile, and bind it into type-safe `@ConfigurationProperties` records with durations, sizes, lists, maps and validation.
- Predict, for any key, **which of Boot's 15 property sources and 4 file levels supplies the value**, and fix "my setting is ignored" problems in minutes.

**How this was verified, honestly:**
- **Spring is not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework` starts with `// not run: Spring isn't installed`; YAML and properties examples are marked the same way. The rules come from the Spring Boot reference documentation (read again today for the source order, file levels, activation properties and conversions; Boot 3.x and 4.0 behave the same here).
- What *was* run: plain-Java simulations of each mechanism: the startup event sequence, a YAML-to-properties flattener, profile expressions and document activation, the property-source order, relaxed names, a binder for records with `Duration` and `DataSize`, and (section 12) a real executable "fat jar" built with `javac` and `jar` and started by our own launcher class.
- The resolution and binding rules are cross-checked against independent Python versions in the practice set.

---

## 1. Simple explanation
> **In one line:** a Spring Boot project is an ordinary Java project with a main class that calls `SpringApplication.run`, plus a configuration file; Boot reads settings from many places in a fixed order, so the same jar can run on your laptop, in testing and in production with different values.
>
> **Picture:** a restaurant chain: every branch uses the same recipe book (the jar), but each branch has a notice board (configuration) saying the local opening hours, the supplier's phone number and today's specials, and the manager's handwritten note on top beats the printed notice underneath.

Day 9 built the container and Day 10 the web layer. Today is about the **project around them**: where code and settings live, how the application starts, and how settings get in. The two ideas to hold on to:
- **Code is the same everywhere; configuration changes.** The database URL, passwords, timeouts and feature switches don't belong in Java code. They come from files, environment variables or command-line arguments at start-up.
- **There's a strict order.** When the same key is set in several places, the more "local and specific" place wins: a command-line argument beats an environment variable, which beats `application.properties` outside the jar, which beats the one inside the jar.

## 2. Key definitions
> **In one line:** these words appear in every Spring Boot configuration discussion; each one is a precise thing in Boot's code.
>
> **Picture:** the labels on the notice-board layers: printed notice, branch notice, manager's note, today's sticky note.

| Term | Meaning |
|---|---|
| **Starter** | A dependency that brings a tested set of libraries for one job: `spring-boot-starter-webmvc` (Spring MVC, Tomcat, Jackson; called `spring-boot-starter-web` before Boot 4), `spring-boot-starter-data-jpa`. Boot 4 adds a test companion for each (`spring-boot-starter-webmvc-test`), and a plain library such as `flyway-core` no longer switches anything on without its starter (`spring-boot-starter-flyway`) |
| **Parent / BOM** | `spring-boot-starter-parent` (or the `spring-boot-dependencies` BOM) fixes the versions of hundreds of libraries, so starters don't need version numbers |
| **Main class** | The class with `@SpringBootApplication` and `main`, in the root package; it starts everything |
| **`Environment`** | Spring's view of all configuration: an ordered list of **property sources** plus the active profiles |
| **Property source** | One place values come from: a file, the OS environment, system properties, command-line arguments, ... Earlier in the search order = higher priority |
| **Config data** | Boot's name for configuration files: `application.properties`, `application.yml`, their profile variants, and anything brought in with `spring.config.import` |
| **Profile** | A named set of configuration (and beans) that can be switched on: `dev`, `test`, `prod`. Activated with `spring.profiles.active` |
| **Profile-specific file** | `application-{profile}.properties` (or `.yml`); loaded only when that profile is active, and it overrides `application.properties` from the same location |
| **Multi-document file** | One file holding several logical documents, separated by `---` in YAML or `#---` in properties; each can have its own activation condition |
| **Relaxed binding** | Boot matches `shop.tax-rate`, `shop.taxRate`, `shop.tax_rate` and `SHOP_TAXRATE` to the same property |
| **`@ConfigurationProperties`** | A class or record whose fields are filled from all keys under a prefix, with type conversion and optional validation |
| **Executable ("fat") jar** | The single jar the build produces: your classes in `BOOT-INF/classes`, every dependency jar inside `BOOT-INF/lib`, and a launcher that sets up the class path, so `java -jar app.jar` is enough |

## 3. A real Spring Boot project, file by file (not run: Spring isn't installed)
> **In one line:** a Boot project is the standard Maven/Gradle layout with one main class, one configuration file and one test; everything else is your own code in packages below the main class.
>
> **Picture:** a new branch's opening kit: the recipe book, the front-door key (main class), the notice board (configuration) and a fire drill sheet (the test).

This is what start.spring.io generates for a web app with Maven (the Gradle version differs only in the build file):

```text
shop/
├── pom.xml                                  the build: parent, starters, the Boot Maven plugin
├── mvnw, mvnw.cmd, .mvn/wrapper/            the Maven wrapper: a pinned Maven version, no install needed
├── src/main/java/com/shop/
│   ├── ShopApplication.java                 @SpringBootApplication + main: the root package
│   ├── order/OrderController.java           your code, in packages below the main class
│   ├── order/OrderService.java
│   └── order/OrderRepository.java
├── src/main/resources/
│   ├── application.properties               (or application.yml) the default configuration
│   ├── application-dev.properties           optional: settings for the dev profile
│   ├── static/                              files served as they are (CSS, JS, images)
│   └── templates/                           server-side templates (Thymeleaf), if used
├── src/test/java/com/shop/
│   └── ShopApplicationTests.java            @SpringBootTest: "does the context start?"
└── target/shop-0.0.1-SNAPSHOT.jar           after `./mvnw package`: the executable jar
```

The build file, cut to the parts that matter:

```xml
<!-- not run: Maven isn't installed. pom.xml of a Spring Boot 4 web app -->
<parent>                                                      <!-- inherit plugin setup and dependency versions -->
  <groupId>org.springframework.boot</groupId>                 <!-- Boot's own group -->
  <artifactId>spring-boot-starter-parent</artifactId>         <!-- the parent POM -->
  <version>4.0.0</version>                                    <!-- the only Boot version number in the file -->
</parent>                                                     <!-- end parent -->
<properties><java.version>21</java.version></properties>      <!-- the compiler release -->
<dependencies>                                                <!-- no versions: the parent manages them -->
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-webmvc</artifactId></dependency> <!-- Spring MVC + Tomcat + Jackson (Boot 3: spring-boot-starter-web) -->
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency> <!-- Bean Validation (Hibernate Validator) -->
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-configuration-processor</artifactId><optional>true</optional></dependency> <!-- generates metadata for IDE completion -->
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-webmvc-test</artifactId><scope>test</scope></dependency> <!-- Boot 4: one test starter per technology, each bringing JUnit 5, AssertJ, Mockito (Boot 3: spring-boot-starter-test) -->
</dependencies>                                               <!-- end dependencies -->
<build><plugins><plugin>                                      <!-- the plugin that builds the executable jar -->
  <groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId> <!-- repackage goal: BOOT-INF layout + launcher -->
</plugin></plugins></build>                                   <!-- end build -->
```

The main class, a configuration file and the generated test:

```java
// not run: Spring isn't installed
package com.shop;                                                               // the root package: scanning starts here

import org.springframework.boot.SpringApplication;                              // the bootstrap class
import org.springframework.boot.autoconfigure.SpringBootApplication;            // @Configuration + @EnableAutoConfiguration + @ComponentScan
import org.springframework.boot.context.properties.ConfigurationPropertiesScan; // find @ConfigurationProperties records

@SpringBootApplication                                                          // Day 9: scan this package and below, apply auto-configuration
@ConfigurationPropertiesScan                                                    // register every @ConfigurationProperties type below this package
public class ShopApplication {                                                  // the main class
    public static void main(String[] args) {                                    // the JVM's entry point
        SpringApplication.run(ShopApplication.class, args);                     // build the Environment and the context, start Tomcat
    }                                                                           // end main
}                                                                               // end class
```

```properties
# not run: src/main/resources/application.properties
spring.application.name=shop
# used in logs, metrics and service discovery
server.port=8080
# the default; 0 picks a free port
shop.tax-rate=0.18
# your own keys: kebab-case, grouped under a prefix
shop.checkout.timeout=30s
# a Duration: 30 seconds
shop.uploads.max-size=10MB
# a DataSize: 10 megabytes (binary: 10 * 1024 * 1024 bytes)
spring.datasource.url=${DB_URL:jdbc:postgresql://localhost:5432/shop}
# a placeholder with a default: the environment variable wins if it's set
```

```java
// not run: Spring isn't installed
package com.shop;                                                               // same package as the main class

import org.junit.jupiter.api.Test;                                              // JUnit 5
import org.springframework.boot.test.context.SpringBootTest;                    // start the whole context

@SpringBootTest                                                                 // finds ShopApplication by searching up the packages
class ShopApplicationTests {                                                    // the generated test
    @Test void contextLoads() { }                                               // passes if every bean can be created: a cheap, valuable smoke test
}                                                                               // end class
```

## 4. What `SpringApplication.run` does, step by step
> **In one line:** `run` prepares the `Environment` (all configuration) first, then creates and refreshes the application context (all beans, the web server), then calls your runners, publishing an event at every stage.
>
> **Picture:** opening a branch in the morning: read the notice board, switch on the lights and ovens, unlock the door, then announce "we're open".

The order matters for troubleshooting. Configuration is complete **before** any bean exists, which is why `@PropertySource` on a configuration class is too late for `logging.*` or `spring.main.*`. And the app counts as "ready" only after all runners have finished. This program prints the sequence with Boot's real event names:

```java
import java.util.*;                                                             // lists
import java.util.function.Consumer;                                             // listeners

public class StartupEvents {                                                    // the life of SpringApplication.run, simulated
    static final List<Consumer<String>> listeners = new ArrayList<>();          // ApplicationListener beans and spring.factories listeners
    static void publish(String event) { listeners.forEach(l -> l.accept(event)); } // multicast to every listener

    static void run(boolean beanFails) {                                        // SpringApplication.run(ShopApplication.class, args)
        try {                                                                   // any failure becomes ApplicationFailedEvent
            publish("ApplicationStartingEvent");                                // before anything: logging isn't even configured
            System.out.println("   prepare Environment: command line, env vars, system properties, application.properties, profiles"); // config data loaded
            publish("ApplicationEnvironmentPreparedEvent");                     // configuration complete; no context yet
            System.out.println("   print banner; create context (servlet web app)"); // the banner, then an empty context
            publish("ApplicationContextInitializedEvent");                      // initializers have run; no bean definitions yet
            System.out.println("   load bean definitions from ShopApplication"); // the primary source registered
            publish("ApplicationPreparedEvent");                                // definitions ready; refresh is next
            System.out.println("   refresh: component scan, auto-configuration, create singletons, start Tomcat"); // Day 9 + Day 10
            if (beanFails) throw new IllegalStateException("Failed to bind properties under 'shop.checkout.timeout' to java.time.Duration"); // a typical failure
            publish("ServletWebServerInitializedEvent (port 8080), then ContextRefreshedEvent"); // the server starts at the end of refresh, then refresh is announced
            publish("ApplicationStartedEvent + AvailabilityChangeEvent(LivenessState.CORRECT)"); // context refreshed, runners not yet called
            System.out.println("   call ApplicationRunner and CommandLineRunner beans (in @Order)"); // e.g. warm caches, seed data
            publish("ApplicationReadyEvent + AvailabilityChangeEvent(ReadinessState.ACCEPTING_TRAFFIC)"); // now send it traffic
            System.out.println("   log: Started ShopApplication in 2.1 seconds (process running for 2.4)"); // the familiar log line (example timing)
        } catch (RuntimeException e) {                                          // startup failed
            publish("ApplicationFailedEvent");                                  // listeners can report it
            System.out.println("   context closed; FailureAnalyzer prints: " + e.getMessage()); // the "APPLICATION FAILED TO START" block
        }                                                                       // end try
    }                                                                           // end run

    public static void main(String[] args) {                                    // entry point
        listeners.add(e -> System.out.println("event: " + e));                  // one listener that logs everything
        System.out.println("== a normal start =="); run(false);                 // the happy path
        System.out.println("== a start that fails during refresh =="); run(true); // a bad property
    }                                                                           // end main
}                                                                               // end class
```

```text
== a normal start ==
event: ApplicationStartingEvent
   prepare Environment: command line, env vars, system properties, application.properties, profiles
event: ApplicationEnvironmentPreparedEvent
   print banner; create context (servlet web app)
event: ApplicationContextInitializedEvent
   load bean definitions from ShopApplication
event: ApplicationPreparedEvent
   refresh: component scan, auto-configuration, create singletons, start Tomcat
event: ServletWebServerInitializedEvent (port 8080), then ContextRefreshedEvent
event: ApplicationStartedEvent + AvailabilityChangeEvent(LivenessState.CORRECT)
   call ApplicationRunner and CommandLineRunner beans (in @Order)
event: ApplicationReadyEvent + AvailabilityChangeEvent(ReadinessState.ACCEPTING_TRAFFIC)
   log: Started ShopApplication in 2.1 seconds (process running for 2.4)
== a start that fails during refresh ==
event: ApplicationStartingEvent
   prepare Environment: command line, env vars, system properties, application.properties, profiles
event: ApplicationEnvironmentPreparedEvent
   print banner; create context (servlet web app)
event: ApplicationContextInitializedEvent
   load bean definitions from ShopApplication
event: ApplicationPreparedEvent
   refresh: component scan, auto-configuration, create singletons, start Tomcat
event: ApplicationFailedEvent
   context closed; FailureAnalyzer prints: Failed to bind properties under 'shop.checkout.timeout' to java.time.Duration
```

What each stage is good for:
- **Before the context** (`ApplicationStartingEvent`, `ApplicationEnvironmentPreparedEvent`): only listeners registered in `META-INF/spring.factories` or with `SpringApplication.addListeners` see these, because no beans exist yet. This is where Boot itself configures logging.
- **During refresh**: almost every startup error happens here (a missing bean, a bad property, a port in use). Boot's `FailureAnalyzer`s turn the exception into the "APPLICATION FAILED TO START / Description / Action" block.
- **`ApplicationReadyEvent`**: the right moment for "the app is up" work that needs everything (for example, registering with a load balancer). Kubernetes readiness probes use the matching `ReadinessState.ACCEPTING_TRAFFIC` (Day 18).

## 5. Properties or YAML: the same keys, two spellings
> **In one line:** YAML is a tree written with indentation; Boot flattens it into exactly the same dotted keys as a `.properties` file, with `[0]`, `[1]` for list items, so both formats feed one set of keys.
>
> **Picture:** the same shopping list written as an outline (YAML) or as one full line per item (properties): "Groceries > Fruit > apples" vs `groceries.fruit=apples`.

```yaml
# not run: src/main/resources/application.yml
spring:
  application:
    name: shop            # becomes spring.application.name
shop:
  tax-rate: 0.18
  admins: [asha@shop.in, ravi@shop.in]   # an inline list
  servers:                # a list of maps
    - host: a.internal
      port: 8081
    - host: b.internal
      port: 8082
  greeting: "Hello: #1 customer"         # quotes keep ': ' and ' #' as text
```

Boot reads YAML with SnakeYAML and flattens it. This program does the same for the common subset (maps, block and inline lists, lists of maps, quotes, comments, `---`), and prints the properties a `.properties` file would need:

```java
import java.util.*;                                                             // collections

public class YamlToProperties {                                                 // flatten a YAML subset into dotted keys
    record Frame(int indent, String path) { }                                   // an open map or list item
    static final Deque<Frame> stack = new ArrayDeque<>();                       // open parents, innermost on top
    static final Map<String, Integer> counters = new HashMap<>();               // next list index per list path
    static final List<String> out = new ArrayList<>();                          // the properties lines

    static String join(String parent, String key) { return parent.isEmpty() ? key : parent + "." + key; } // dotted path
    static String stripComment(String line) {                                   // a '#' outside quotes, at the start or after a space
        boolean single = false, dbl = false;                                    // inside quotes?
        for (int i = 0; i < line.length(); i++) {                               // scan
            char c = line.charAt(i);                                            // this character
            if (c == '\'' && !dbl) single = !single; else if (c == '"' && !single) dbl = !dbl; // toggle quote state
            else if (c == '#' && !single && !dbl && (i == 0 || line.charAt(i - 1) == ' ')) return line.substring(0, i); // a comment starts
        }                                                                       // end scan
        return line;                                                            // no comment
    }                                                                           // end stripComment
    static String unquote(String v) {                                           // "x" or 'x' -> x
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) return v.substring(1, v.length() - 1); // quoted
        return v;                                                               // plain
    }                                                                           // end unquote
    static void emit(String path, String value) {                               // one key, or several for an inline list
        if (value.startsWith("[") && value.endsWith("]")) {                     // [a, b]
            String[] items = value.substring(1, value.length() - 1).split(",");  // simple items only
            for (int i = 0; i < items.length; i++) out.add(path + "[" + i + "]=" + unquote(items[i].trim())); // indexed keys
        } else out.add(path + "=" + unquote(value));                            // a scalar
    }                                                                           // end emit

    static void handle(int indent, String content) {                            // one logical line at an indentation
        while (!stack.isEmpty() && stack.peek().indent() >= indent) stack.pop(); // close deeper or equal parents
        String parent = stack.isEmpty() ? "" : stack.peek().path();             // where this line belongs
        if (content.startsWith("- ")) {                                         // a list item
            int index = counters.merge(parent, 1, Integer::sum) - 1;            // 0, 1, 2, ... per list
            String item = parent + "[" + index + "]", rest = content.substring(2).trim(); // its path and content
            if (rest.contains(": ") || rest.endsWith(":")) { stack.push(new Frame(indent, item)); handle(indent + 2, rest); } // a map inside the item
            else emit(item, rest);                                              // a plain item
            return;                                                             // done
        }                                                                       // end list item
        int colon = content.indexOf(": ");                                      // "key: value"
        String key = colon < 0 ? content.substring(0, content.length() - 1) : content.substring(0, colon); // "key:" alone opens a map
        String value = colon < 0 ? "" : content.substring(colon + 2).trim();   // the value, maybe empty
        String path = join(parent, key);                                        // the full key
        if (value.isEmpty()) stack.push(new Frame(indent, path));               // children follow, more indented
        else emit(path, value);                                                 // a leaf
    }                                                                           // end handle

    static List<String> flatten(List<String> lines) {                           // the whole file
        int doc = 1;                                                            // document number
        for (String raw : lines) {                                              // each physical line
            if (raw.trim().equals("---")) { out.add("#--- (document " + (++doc) + ")"); stack.clear(); counters.clear(); continue; } // a new document
            String line = stripComment(raw);                                    // drop comments
            if (line.isBlank()) continue;                                       // nothing left
            int indent = line.length() - line.stripLeading().length();          // leading spaces
            handle(indent, line.trim());                                        // process it
        }                                                                       // end lines
        return out;                                                             // the properties
    }                                                                           // end flatten

    public static void main(String[] args) {                                    // entry point
        List<String> yaml = List.of(                                            // application.yml, line by line
            "spring:", "  application:", "    name: shop            # a comment",  // nested maps
            "shop:", "  tax-rate: 0.18", "  admins: [asha@shop.in, ravi@shop.in]", // a scalar and an inline list
            "  servers:", "    - host: a.internal", "      port: 8081", "    - host: b.internal", "      port: 8082", // a list of maps
            "  greeting: \"Hello: #1 customer\"",                               // quotes protect ': ' and ' #'
            "---", "spring:", "  config:", "    activate:", "      on-profile: prod", "shop:", "  tax-rate: 0.12"); // a second document
        flatten(yaml).forEach(System.out::println);                             // the result
    }                                                                           // end main
}                                                                               // end class
```

```text
spring.application.name=shop
shop.tax-rate=0.18
shop.admins[0]=asha@shop.in
shop.admins[1]=ravi@shop.in
shop.servers[0].host=a.internal
shop.servers[0].port=8081
shop.servers[1].host=b.internal
shop.servers[1].port=8082
shop.greeting=Hello: #1 customer
#--- (document 2)
spring.config.activate.on-profile=prod
shop.tax-rate=0.12
```

**Dry run 1: the `servers` list** (how the stack makes `shop.servers[1].port`)

| Line (indent) | Stack before (innermost first) | Action | Output |
|---|---|---|---|
| `shop:` (0) | empty | open map `shop` | |
| `servers:` (2) | `shop@0` | open map `shop.servers` | |
| `- host: a.internal` (4) | `shop.servers@2`, `shop@0` | item 0 of `shop.servers`; push `shop.servers[0]@4`; handle `host: a.internal` at indent 6 | `shop.servers[0].host=a.internal` |
| `port: 8081` (6) | `shop.servers[0]@4`, ... | indent 6 > 4, so the parent is the item | `shop.servers[0].port=8081` |
| `- host: b.internal` (4) | `shop.servers[0]@4`, ... | pop the item (4 ≥ 4); item 1; push `shop.servers[1]@4` | `shop.servers[1].host=b.internal` |
| `port: 8082` (6) | `shop.servers[1]@4`, ... | parent is item 1 | `shop.servers[1].port=8082` |

YAML traps that real SnakeYAML adds (our flattener keeps values as text, so it doesn't show them):
- **Unquoted `on`, `off`, `yes`, `no`** are booleans in YAML 1.1, which SnakeYAML follows. `country: no` becomes `false`. Quote such values.
- **Leading zeros:** `zip: 0123` may be read as an octal number (83). Quote codes, PINs and phone numbers.
- **Tabs aren't allowed** for indentation; mixed indentation silently moves a key under the wrong parent.
- A **colon followed by a space** or a **space followed by `#`** inside a value needs quotes, as `greeting` shows.
- If `application.properties` and `application.yml` sit in the same place, **the `.properties` file wins** for keys in both. Pick one format per project.

## 6. Multi-document files and activation conditions
> **In one line:** one file can hold several documents (`---` in YAML, `#---` in properties); each later document overrides earlier ones, and a document with `spring.config.activate.on-profile` is used only when its profile expression matches.
>
> **Picture:** a notice board with laminated cards: the base card is always up, and cards marked "Sundays only" or "Festival season & weekends" are clipped on top only when that's true.

```properties
# not run: application.properties with three documents
shop.tax-rate=0.18
shop.banner=Welcome
#---
spring.config.activate.on-profile=prod
shop.tax-rate=0.12
#---
spring.config.activate.on-profile=prod & (eu | us)
shop.banner=Welcome, international customer
```

Profile expressions use `!` (not), `&` (and), `|` (or) and parentheses. **`&` and `|` can't be mixed without parentheses**: `prod & eu | us` is rejected as malformed, because people disagree on what it means. This program evaluates expressions with those rules and then decides which documents apply:

```java
import java.util.*;                                                             // collections

public class ProfileExpressions {                                               // Spring's Profiles.of(...) syntax, evaluated
    static String src; static int pos;                                          // the expression and a cursor
    static Set<String> active;                                                  // the active profiles

    static boolean parse(String expression, Set<String> profiles) {             // evaluate one expression
        src = expression.replace(" ", ""); pos = 0; active = profiles;          // spaces don't matter
        boolean v = expr();                                                     // the whole expression
        if (pos != src.length()) throw new IllegalArgumentException("Malformed profile expression [" + expression + "]"); // leftovers
        return v;                                                               // the result
    }                                                                           // end parse
    static boolean expr() {                                                     // term (& term)* or term (| term)*, never both
        boolean v = term(); char op = 0;                                        // the first operand; which operator this level uses
        while (pos < src.length() && (src.charAt(pos) == '&' || src.charAt(pos) == '|')) { // more operands
            char c = src.charAt(pos++);                                         // the operator
            if (op != 0 && op != c) throw new IllegalArgumentException("Malformed profile expression: mixes '&' and '|' without parentheses"); // ambiguous
            op = c; boolean right = term();                                     // the next operand (evaluated even if not needed, to check syntax)
            v = c == '&' ? v && right : v || right;                             // combine
        }                                                                       // end operands
        return v;                                                               // this level's value
    }                                                                           // end expr
    static boolean term() {                                                     // !term, (expr), or a profile name
        if (pos >= src.length()) throw new IllegalArgumentException("Malformed profile expression: missing operand"); // "prod &"
        char c = src.charAt(pos);                                               // what comes next
        if (c == '!') { pos++; return !term(); }                                // negation
        if (c == '(') { pos++; boolean v = expr(); if (pos >= src.length() || src.charAt(pos) != ')') throw new IllegalArgumentException("Malformed profile expression: missing ')'"); pos++; return v; } // a group
        int start = pos;                                                        // a name
        while (pos < src.length() && "&|!()".indexOf(src.charAt(pos)) < 0) pos++; // read it
        if (start == pos) throw new IllegalArgumentException("Malformed profile expression: missing operand"); // e.g. "&&"
        return active.contains(src.substring(start, pos));                      // is it active?
    }                                                                           // end term

    public static void main(String[] args) {                                    // entry point
        Set<String> profiles = Set.of("prod", "eu");                            // what's active
        for (String e : List.of("prod", "!dev", "prod & (eu | us)", "prod & !eu", "(prod | staging) & !dev", "prod & eu | us", "prod &")) { // expressions
            try { System.out.println(e + " -> " + parse(e, profiles)); }        // evaluate
            catch (IllegalArgumentException x) { System.out.println(e + " -> error: " + x.getMessage()); } // rejected
        }                                                                       // end expressions
        String[][] docs = { {"(always)", "shop.tax-rate=0.18", "shop.banner=Welcome"}, {"prod", "shop.tax-rate=0.12"}, {"prod & (eu | us)", "shop.banner=Welcome, international customer"} }; // the file above
        for (Set<String> p : List.of(Set.<String>of(), Set.of("prod"), Set.of("prod", "eu"))) { // three runs
            Map<String, String> merged = new TreeMap<>();                       // later documents override
            for (String[] d : docs) {                                           // top to bottom
                if (!d[0].equals("(always)") && !parse(d[0], p)) continue;      // inactive document
                for (int i = 1; i < d.length; i++) { String[] kv = d[i].split("=", 2); merged.put(kv[0], kv[1]); } // apply it
            }                                                                   // end documents
            System.out.println("profiles " + new TreeSet<>(p) + " -> " + merged); // the result
        }                                                                       // end runs
    }                                                                           // end main
}                                                                               // end class
```

```text
prod -> true
!dev -> true
prod & (eu | us) -> true
prod & !eu -> false
(prod | staging) & !dev -> true
prod & eu | us -> error: Malformed profile expression: mixes '&' and '|' without parentheses
prod & -> error: Malformed profile expression: missing operand
profiles [] -> {shop.banner=Welcome, shop.tax-rate=0.18}
profiles [prod] -> {shop.banner=Welcome, shop.tax-rate=0.12}
profiles [eu, prod] -> {shop.banner=Welcome, international customer, shop.tax-rate=0.12}
```

Rules worth remembering:
- Documents are applied **top to bottom**, so put the general document first and the specific ones after it.
- An activation condition can also be `spring.config.activate.on-cloud-platform=kubernetes` (Boot detects the platform).
- A profile-specific **file** (`application-prod.properties`) is just a whole file with an implicit `on-profile=prod`; you don't need both techniques for one setting.
- **`@PropertySource` can't load multi-document files or YAML.** Use `spring.config.import` instead (section 8).

## 7. Profiles: active, default, include and groups
> **In one line:** `spring.profiles.active` names the profiles; included profiles come first, groups expand in place, `default` is used when nothing is active, and with several profiles the last one's file wins.
>
> **Picture:** choosing outfits: "work" (active) always comes with "glasses" (include), "winter" is a group that means "coat + scarf", and if you choose nothing you wear the default clothes.

The rules, from the Spring Boot reference:
- `spring.profiles.active=prod,live` is an ordinary property: **the highest source wins as a whole**, so `--spring.profiles.active=dev` on the command line replaces the list from the file rather than adding to it.
- `spring.profiles.include` **adds** profiles, and included profiles come **before** the active ones.
- `spring.profiles.group.production=proddb,prodmq` expands `production` into itself plus its members, depth-first.
- No active profile → the `default` profile (renamable with `spring.profiles.default`), so `application-default.properties` loads.
- **`active`, `include`, `group` and `default` may only appear in non-profile-specific documents.** Setting `spring.profiles.active` inside `application-prod.properties` or an `on-profile` document fails at startup.
- With several active profiles, profile files load in that order and **the last one wins**: with `prod,live`, `application-live.properties` overrides `application-prod.properties`.

```java
import java.util.*;                                                             // collections

public class ProfileResolver {                                                  // Boot's Profiles: the final active list and the file order
    static List<String> resolve(List<String> active, List<String> include, Map<String, List<String>> groups) { // as Boot computes it
        List<String> start = new ArrayList<>(include);                          // included profiles first
        for (String p : active) if (!start.contains(p)) start.add(p);           // then the active ones
        Deque<String> stack = new ArrayDeque<>();                               // depth-first group expansion
        for (int i = start.size() - 1; i >= 0; i--) stack.push(start.get(i));   // first profile on top
        LinkedHashSet<String> result = new LinkedHashSet<>();                   // unique, in order
        while (!stack.isEmpty()) {                                              // expand
            String p = stack.pop();                                             // the next profile
            if (!result.add(p)) continue;                                       // already there
            List<String> members = groups.getOrDefault(p, List.of());           // its group, if any
            for (int i = members.size() - 1; i >= 0; i--) stack.push(members.get(i)); // members come right after it
        }                                                                       // end expansion
        return result.isEmpty() ? List.of("default") : List.copyOf(result);     // nothing active -> "default"
    }                                                                           // end resolve

    public static void main(String[] args) {                                    // entry point
        Map<String, List<String>> groups = Map.of("production", List.of("proddb", "prodmq")); // spring.profiles.group.production=proddb,prodmq
        System.out.println("nothing set:                 " + resolve(List.of(), List.of(), groups)); // the default profile
        System.out.println("active=dev:                  " + resolve(List.of("dev"), List.of(), groups)); // one profile
        System.out.println("active=production,live:      " + resolve(List.of("production", "live"), List.of(), groups)); // a group, then another
        System.out.println("+ include=common:            " + resolve(List.of("production", "live"), List.of("common"), groups)); // include goes first
        List<String> order = resolve(List.of("prod", "live"), List.of(), groups); // which file wins?
        Map<String, Map<String, String>> files = Map.of(                        // file -> its settings
            "application.properties", Map.of("shop.tax-rate", "0.18", "shop.banner", "Welcome", "shop.cache", "off"), // base
            "application-prod.properties", Map.of("shop.tax-rate", "0.12", "shop.cache", "on"), // prod
            "application-live.properties", Map.of("shop.tax-rate", "0.10"));    // live
        Map<String, String> env = new TreeMap<>(), from = new TreeMap<>();      // the merged result and where each value came from
        List<String> load = new ArrayList<>(List.of("application.properties")); // the base file first
        for (String p : order) load.add("application-" + p + ".properties");    // then each profile file, in order
        for (String f : load) files.getOrDefault(f, Map.of()).forEach((k, v) -> { env.put(k, v); from.put(k, f); }); // later files override
        env.forEach((k, v) -> System.out.println(k + "=" + v + "   (from " + from.get(k) + ")")); // the winners
    }                                                                           // end main
}                                                                               // end class
```

```text
nothing set:                 [default]
active=dev:                  [dev]
active=production,live:      [production, proddb, prodmq, live]
+ include=common:            [common, production, proddb, prodmq, live]
shop.banner=Welcome   (from application.properties)
shop.cache=on   (from application-prod.properties)
shop.tax-rate=0.10   (from application-live.properties)
```

Using profiles well:
- Use profiles for **environments and optional features** (`dev`, `prod`, `kafka`), not for each customer or each developer.
- **Don't put production secrets in `application-prod.properties`** inside the jar. Profiles choose *which* settings apply; secrets still come from the environment (section 14).
- Beans can be profile-specific too: `@Profile("dev")` on a `@Component` or `@Bean`, and `@Profile("!prod")` for "anything but production". Mistyping a profile name raises no error; the bean or file is just never used. Log the active profiles at startup (Boot does: "The following 2 profiles are active: ...").

## 8. Which value wins? Boot's source order, all of it
> **In one line:** Boot searches property sources from the most specific to the most general (command line, then system properties, then environment variables, then files outside the jar, then files inside it, then defaults), and the first source that has the key wins.
>
> **Picture:** sticky notes on a printed notice: today's sticky note (command line) beats the manager's note (environment), which beats the branch notice (external file), which beats the head-office print (the file inside the jar).

The Spring Boot reference lists the sources from **lowest to highest** priority (later ones override earlier ones):

| # | Source (lowest first) | Typical use |
|---|---|---|
| 1 | Default properties (`SpringApplication.setDefaultProperties`) | Fallbacks set in code |
| 2 | `@PropertySource` on `@Configuration` classes | Legacy extra files; added during refresh, so too late for `logging.*` and `spring.main.*` |
| 3 | **Config data**: `application.properties`/`.yml` and profile variants (4 levels, below) | Normal configuration |
| 4 | `random.*` values | `${random.uuid}`, `${random.int(100)}` |
| 5 | **OS environment variables** | Containers, CI, secrets (`SPRING_DATASOURCE_PASSWORD`) |
| 6 | **Java system properties** (`-Dkey=value`) | JVM-level switches |
| 7–9 | JNDI, `ServletContext` and `ServletConfig` parameters | Only when deployed as a war in an app server |
| 10 | `SPRING_APPLICATION_JSON` | A JSON block in one variable, for platforms that mangle key names |
| 11 | **Command-line arguments** (`--server.port=9090`) | One-off overrides |
| 12–14 | Test sources: `@SpringBootTest(properties = ...)`, `@DynamicPropertySource`, `@TestPropertySource` | Tests (e.g. a Testcontainers URL) |
| 15 | DevTools global settings (`~/.config/spring-boot`) | Your own machine, when DevTools is on |

And inside "config data", files are applied in this order (later wins):
1. `application.properties` **inside** the jar (`classpath:/`, then `classpath:/config/`),
2. profile-specific files inside the jar (`application-prod.properties`),
3. `application.properties` **outside** the jar (`./`, then `./config/`, then `./config/*/`),
4. profile-specific files outside the jar.

At the same location, `.properties` beats `.yml`. With several profiles, the last profile wins within each level. This program builds the full search list for a run and shows, for each key, the winner and every value it hides, which is exactly what Actuator's `/actuator/env` endpoint shows (Day 18):

```java
import java.util.*;                                                             // collections

public class ConfigOrder {                                                      // Boot's property-source order, simulated
    record Source(String name, Map<String, String> values) { }                  // one property source

    static String canonical(String key) { return key.toLowerCase(Locale.ROOT).replace("-", "").replace("_", ""); } // compare names loosely, like relaxed binding
    static String envToKey(String env) { return env.toLowerCase(Locale.ROOT).replace('_', '.'); } // SHOP_TAXRATE -> shop.taxrate

    static List<Source> searchOrder(Map<String, String> commandLine, Map<String, String> sysProps, Map<String, String> env, // highest first
                                    Map<String, Map<String, String>> files, List<String> profiles, Map<String, String> defaults) { // files, active profiles, fallbacks
        List<Source> out = new ArrayList<>();                                   // highest priority first
        out.add(new Source("command line", commandLine));                       // --key=value
        out.add(new Source("system properties", sysProps));                     // -Dkey=value
        Map<String, String> envKeys = new LinkedHashMap<>();                    // environment variables in property form
        env.forEach((k, v) -> envKeys.put(envToKey(k), v));                     // relaxed: SHOP_TAXRATE -> shop.taxrate
        out.add(new Source("OS environment", envKeys));                         // the environment
        List<String> lowToHigh = new ArrayList<>();                             // config data, lowest first
        for (String group : List.of("classpath:/;classpath:/config/", "file:./;file:./config/")) { // inside the jar, then outside
            String[] locations = group.split(";");                              // locations in one group
            for (String loc : locations) for (String ext : List.of("yml", "properties")) lowToHigh.add(loc + "application." + ext); // plain files; .properties after .yml
            for (String p : profiles) for (String loc : locations) for (String ext : List.of("yml", "properties")) lowToHigh.add(loc + "application-" + p + "." + ext); // profile files, last profile highest
        }                                                                       // end groups
        for (int i = lowToHigh.size() - 1; i >= 0; i--)                         // highest first
            if (files.containsKey(lowToHigh.get(i))) out.add(new Source(lowToHigh.get(i), files.get(lowToHigh.get(i)))); // only files that exist
        out.add(new Source("default properties", defaults));                    // SpringApplication.setDefaultProperties
        return out;                                                             // the search order
    }                                                                           // end searchOrder

    static void explain(String key, List<Source> sources) {                     // the winner and what it hides
        boolean found = false;                                                  // has a source supplied it yet?
        for (Source s : sources)                                                // highest first
            for (Map.Entry<String, String> e : s.values().entrySet())           // its keys
                if (canonical(e.getKey()).equals(canonical(key))) {             // the same property, loosely
                    System.out.println((found ? "    hidden: " : key + " = " + e.getValue() + "   <- ") + (found ? e.getValue() + "  (" + s.name() + ")" : s.name())); // winner first
                    found = true;                                               // the rest are hidden
                }                                                               // end match
        if (!found) System.out.println(key + " is not set anywhere");           // no source has it
    }                                                                           // end explain

    public static void main(String[] args) {                                    // entry point
        Map<String, Map<String, String>> files = new LinkedHashMap<>();         // which files exist
        files.put("classpath:/application.properties", Map.of("shop.tax-rate", "0.18", "server.port", "8080", "shop.banner", "Welcome")); // inside the jar
        files.put("classpath:/application.yml", Map.of("shop.banner", "Hello from YAML", "shop.region", "south")); // same place, YAML
        files.put("classpath:/application-prod.properties", Map.of("shop.tax-rate", "0.12", "server.port", "8443")); // prod, inside the jar
        files.put("file:./config/application.properties", Map.of("server.port", "9000")); // next to the jar
        List<Source> order = searchOrder(Map.of("server.port", "9090"), Map.of(), Map.of("SHOP_TAXRATE", "0.05"), files, List.of("prod"), Map.of("shop.region", "north")); // one run
        System.out.println("search order (highest first):");                   // the list
        order.forEach(s -> System.out.println("  " + s.name()));                // each source
        for (String key : List.of("server.port", "shop.tax-rate", "shop.banner", "shop.region", "shop.currency")) explain(key, order); // five keys
    }                                                                           // end main
}                                                                               // end class
```

```text
search order (highest first):
  command line
  system properties
  OS environment
  file:./config/application.properties
  classpath:/application-prod.properties
  classpath:/application.properties
  classpath:/application.yml
  default properties
server.port = 9090   <- command line
    hidden: 9000  (file:./config/application.properties)
    hidden: 8443  (classpath:/application-prod.properties)
    hidden: 8080  (classpath:/application.properties)
shop.tax-rate = 0.05   <- OS environment
    hidden: 0.12  (classpath:/application-prod.properties)
    hidden: 0.18  (classpath:/application.properties)
shop.banner = Welcome   <- classpath:/application.properties
    hidden: Hello from YAML  (classpath:/application.yml)
shop.region = south   <- classpath:/application.yml
    hidden: north  (default properties)
shop.currency is not set anywhere
```

**Dry run 2: `server.port` with the `prod` profile** (highest source first)

| Source | Has `server.port`? | Result |
|---|---|---|
| command line `--server.port=9090` | yes: `9090` | **winner**; the search for this key stops here |
| system properties | no | |
| OS environment | no (`SERVER_PORT` isn't set) | |
| `file:./config/application.properties` (outside the jar) | `9000` | hidden |
| `classpath:/application-prod.properties` | `8443` | hidden |
| `classpath:/application.properties` | `8080` | hidden |

Remove the command-line argument and the answer becomes `9000`. The file next to the jar beats even the jar's **profile-specific** file, because the external level is higher. That surprises many people, and it's the reason operations teams can fix a setting without rebuilding.

Things that follow from the order:
- **"My change to `application.properties` is ignored."** Something higher sets the same key: an environment variable left in the container or CI (`SERVER_PORT`), a `-D` flag, a file in `./config/`, or a profile file. Check `/actuator/env` or run with `--debug`.
- **Lists and maps are replaced, not merged, across sources.** If the jar's file sets `shop.admins[0..2]` and an environment variable sets `SHOP_ADMINS=x`, the result is the one-item list `[x]`.
- `spring.config.location` **replaces** the default locations; `spring.config.additional-location` adds to them. `spring.config.import=optional:file:./secrets.properties` pulls in another file whose values beat the file that imported it.

## 9. Placeholders, random values and relaxed names
> **In one line:** `${key:default}` reads another property (from the whole `Environment`, at the moment it's used), `${random.*}` makes random values, and relaxed binding lets `shop.tax-rate`, `shop.taxRate` and `SHOP_TAXRATE` mean the same property.
>
> **Picture:** a form field that says "same as the delivery address, or 'collect in store' if there isn't one": it's filled in from the final, corrected delivery address, not from the first draft.

Day 9 built a placeholder resolver and the environment-variable naming rule, so here are only the points that matter for configuration files:
- **Placeholders are resolved against the whole `Environment`, late.** `app.url=http://${server.address:localhost}:${server.port}` in the jar's file uses the *winning* `server.port`, even if it comes from the command line. So you can define a value once and refer to it from many keys.
- **Defaults:** `${DB_URL:jdbc:postgresql://localhost/shop}` (everything after the first `:` is the default, colons included). Nested: `${PRIMARY_URL:${FALLBACK_URL:jdbc:h2:mem:shop}}`.
- **Unresolvable placeholders** without a default fail at startup ("Could not resolve placeholder 'DB_URL' in value ...") when the value is used. That's usually what you want for required secrets.
- **Random values:** `${random.uuid}`, `${random.int}`, `${random.int(100)}` (0 to 99), `${random.int[1024,65536]}`, `${random.long}`, `${random.value}`. Each *reference* gets its own value, so two keys referring to `${random.int}` differ. Useful for test instance ids, never for secrets.
- **Relaxed names:** write keys in **kebab-case** (`shop.tax-rate`). `@ConfigurationProperties` also accepts `shop.taxRate` and `shop.tax_rate` in files and `SHOP_TAXRATE` in the environment (plus the legacy `SHOP_TAX_RATE`, tried only when `SHOP_TAXRATE` is missing). `@Value("${shop.tax-rate}")` gets the same leniency, but `@Value("${shop.taxRate}")` doesn't match a kebab-case file key. Always refer to the kebab form.

This program shows late resolution and the per-reference random values:

```java
import java.util.*;                                                             // collections
import java.util.regex.*;                                                       // finding ${...}

public class LatePlaceholders {                                                 // placeholders use the final, winning values
    static String resolve(String value, List<Map<String, String>> sources, Random random) { // like PropertySourcesPlaceholdersResolver
        Matcher m = Pattern.compile("\\$\\{([^:}]+)(?::([^}]*))?}").matcher(value); // ${key} or ${key:default} (no nesting in this demo)
        StringBuilder out = new StringBuilder();                                // the result
        while (m.find()) {                                                      // each placeholder
            String key = m.group(1), def = m.group(2), found = null;            // its parts
            if (key.equals("random.int(100)")) found = String.valueOf(random.nextInt(100)); // a fresh random value per reference
            for (Map<String, String> s : sources) if (found == null && s.containsKey(key)) found = s.get(key); // highest source first
            if (found == null) found = def;                                     // the default, if any
            if (found == null) throw new IllegalStateException("Could not resolve placeholder '" + key + "' in value \"" + value + "\""); // startup fails
            m.appendReplacement(out, Matcher.quoteReplacement(found));          // substitute
        }                                                                       // end placeholders
        m.appendTail(out);                                                      // the rest of the text
        return out.toString();                                                  // done
    }                                                                           // end resolve

    public static void main(String[] args) {                                    // entry point
        Map<String, String> commandLine = Map.of("server.port", "9090");        // highest
        Map<String, String> jarFile = Map.of("server.port", "8080", "app.url", "http://${server.address:localhost}:${server.port}/shop", // lowest
            "instance.a", "${random.int(100)}", "instance.b", "${random.int(100)}", "db.url", "${DB_URL}"); // random and required values
        List<Map<String, String>> sources = List.of(commandLine, jarFile);      // highest first
        Random random = new Random(7);                                          // fixed seed so the output is stable
        System.out.println("app.url    = " + resolve(jarFile.get("app.url"), sources, random)); // uses the command-line port
        System.out.println("instance.a = " + resolve(jarFile.get("instance.a"), sources, random) + ", instance.b = " + resolve(jarFile.get("instance.b"), sources, random)); // two references, two values
        try { resolve(jarFile.get("db.url"), sources, random); }                // a required value nobody set
        catch (IllegalStateException e) { System.out.println("db.url     -> " + e.getMessage()); } // the startup error
    }                                                                           // end main
}                                                                               // end class
```

```text
app.url    = http://localhost:9090/shop
instance.a = 36, instance.b = 64
db.url     -> Could not resolve placeholder 'DB_URL' in value "${DB_URL}"
```

## 10. `@ConfigurationProperties`: typed settings in a record
> **In one line:** a record annotated `@ConfigurationProperties("shop")` gets every key under `shop.` bound to its components, with relaxed names and conversions (`30s` → `Duration`, `10MB` → `DataSize`, comma lists, indexed lists, maps), and `@Validated` checks it at startup.
>
> **Picture:** a pre-printed form with labelled boxes (the record) that the clerk fills from the notice board, converting "half an hour" into minutes and refusing the form if a required box is empty.

This is how it looks in a real project:

```java
// not run: Spring isn't installed
package com.shop.config;                                                        // below the main class, so @ConfigurationPropertiesScan finds it

import jakarta.validation.Valid;                                                // cascade validation into nested objects
import jakarta.validation.constraints.*;                                        // constraints
import java.math.BigDecimal;                                                    // money and rates
import java.time.Duration;                                                      // "30s"
import java.util.List;                                                          // lists
import java.util.Map;                                                           // maps
import org.springframework.boot.context.properties.ConfigurationProperties;     // the binding annotation
import org.springframework.boot.context.properties.bind.DefaultValue;           // defaults for record components
import org.springframework.util.unit.DataSize;                                  // "10MB"
import org.springframework.validation.annotation.Validated;                     // validate at startup

@Validated                                                                      // without it, the constraints are ignored
@ConfigurationProperties("shop")                                                // binds shop.*
public record ShopProperties(                                                   // constructor binding: one constructor, no setters
        @NotBlank String name,                                                  // shop.name
        @DecimalMin("0") @DecimalMax("1") BigDecimal taxRate,                   // shop.tax-rate (or taxRate, tax_rate, SHOP_TAXRATE)
        @DefaultValue("30s") Duration timeout,                                  // shop.timeout, 30 seconds if unset
        @DefaultValue("10MB") DataSize maxUpload,                               // shop.max-upload
        List<String> admins,                                                    // shop.admins=a,b or shop.admins[0]=a
        @Valid List<Server> servers,                                            // shop.servers[0].host=...
        Map<String, Integer> limits,                                            // shop.limits.orders=100
        boolean enabled) {                                                      // shop.enabled; false if unset
    public record Server(@NotBlank String host, @Min(1) int port) { }          // a nested record
}                                                                               // end record

// elsewhere: inject it like any bean
// @Service class CheckoutService { CheckoutService(ShopProperties props) { ... props.timeout() ... } }
```

This program is a small binder that does the same work with reflection: it walks the record's components, finds keys with relaxed matching, converts the text, and reports failures the way Boot does. It also lists keys under the prefix that matched nothing, which Boot **ignores silently** (a typo like `shop.tax-rat` is the classic way to lose a setting):

```java
import java.lang.reflect.*;                                                     // records, generics
import java.math.BigDecimal;                                                    // decimals
import java.time.Duration;                                                      // durations
import java.util.*;                                                             // collections
import java.util.regex.*;                                                       // "30s", "10MB"

public class MiniBinder {                                                       // a tiny Spring Boot Binder
    record DataSize(long bytes) { public String toString() { return bytes + " bytes"; } } // stand-in for Spring's DataSize
    record Server(String host, int port) { }                                   // a nested record
    record ShopProperties(String name, BigDecimal taxRate, Duration timeout, DataSize maxUpload, // the target
                          List<String> admins, List<Server> servers, Map<String, Integer> limits, boolean enabled) { } // more components
    static class BindException extends RuntimeException { BindException(String m) { super(m); } } // a startup failure
    static final Set<String> used = new HashSet<>();                            // keys that were bound

    static String canon(String key) { return key.toLowerCase(Locale.ROOT).replace("-", "").replace("_", ""); } // relaxed comparison
    static String kebab(String camel) { return camel.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT); } // taxRate -> tax-rate

    static Duration duration(String v) {                                        // Boot's DurationStyle, simplified
        if (v.matches("[+-]?\\d+")) return Duration.ofMillis(Long.parseLong(v)); // a bare number = milliseconds
        if (v.toUpperCase(Locale.ROOT).matches("[+-]?P.+")) return Duration.parse(v); // ISO-8601: PT30S
        Matcher m = Pattern.compile("([+-]?\\d+)([a-zA-Z]{1,2})").matcher(v);  // "30s"
        if (m.matches()) {                                                      // number + unit
            long n = Long.parseLong(m.group(1));                                // the amount
            switch (m.group(2).toLowerCase(Locale.ROOT)) {                      // the unit
                case "ns": return Duration.ofNanos(n);                          // nanoseconds
                case "us": return Duration.ofNanos(n * 1000);                   // microseconds
                case "ms": return Duration.ofMillis(n);                         // milliseconds
                case "s": return Duration.ofSeconds(n);                         // seconds
                case "m": return Duration.ofMinutes(n);                         // minutes
                case "h": return Duration.ofHours(n);                           // hours
                case "d": return Duration.ofDays(n);                            // days
                default: break;                                                 // unknown unit
            }                                                                   // end units
        }                                                                       // end simple form
        throw new IllegalArgumentException("'" + v + "' is not a valid duration"); // nothing fits
    }                                                                           // end duration
    static DataSize dataSize(String v) {                                        // Spring's DataSize.parse, simplified
        Matcher m = Pattern.compile("([+-]?\\d+)([A-Z]{0,2})").matcher(v.trim()); // "10MB"; units in capitals
        if (m.matches()) {                                                      // number + optional unit
            long f = switch (m.group(2)) { case "", "B" -> 1; case "KB" -> 1L << 10; case "MB" -> 1L << 20; case "GB" -> 1L << 30; case "TB" -> 1L << 40; default -> 0; }; // binary multiples
            if (f > 0) return new DataSize(Long.parseLong(m.group(1)) * f);     // in bytes
        }                                                                       // end match
        throw new IllegalArgumentException("'" + v + "' is not a valid data size"); // nothing fits
    }                                                                           // end dataSize
    static Object convert(String raw, Class<?> type) {                          // the conversion service, simplified
        String v = raw.trim();                                                  // surrounding spaces don't count
        if (type == String.class) return raw;                                   // as written
        if (type == int.class || type == Integer.class) return Integer.valueOf(v); // numbers
        if (type == BigDecimal.class) return new BigDecimal(v);                 // decimals
        if (type == Duration.class) return duration(v);                         // 30s, PT30S, 500
        if (type == DataSize.class) return dataSize(v);                         // 10MB
        if (type == boolean.class || type == Boolean.class) {                   // booleans
            String w = v.toLowerCase(Locale.ROOT);                              // any case
            if (List.of("true", "on", "yes", "1").contains(w)) return true;     // a yes word
            if (List.of("false", "off", "no", "0").contains(w)) return false;   // a no word
            throw new IllegalArgumentException("Invalid boolean value '" + v + "'"); // anything else
        }                                                                       // end booleans
        throw new IllegalStateException("No converter for " + type);            // not supported here
    }                                                                           // end convert
    static Object scalar(Map<String, String> props, String path, Class<?> type) { // find one key, relaxed, and convert it
        for (Map.Entry<String, String> e : props.entrySet()) {                  // every key
            if (!canon(e.getKey()).equals(canon(path))) continue;               // a different property
            used.add(e.getKey());                                               // consumed
            try { return convert(e.getValue(), type); }                         // the value
            catch (IllegalArgumentException x) {                                // Boot's message, shortened
                throw new BindException("Failed to bind properties under '" + path + "' to " + type.getName() + ":\n    Property: " + e.getKey() + "\n    Value: \"" + e.getValue() + "\"\n    Reason: failed to convert java.lang.String to " + type.getName() + " (" + x.getMessage() + ")"); // the report
            }                                                                   // end catch
        }                                                                       // end keys
        return null;                                                            // not set
    }                                                                           // end scalar
    static List<Object> list(Map<String, String> props, String path, Class<?> elem) { // indexed or comma-separated
        List<Object> out = new ArrayList<>();                                   // the elements
        for (int i = 0; ; i++) {                                                // path[0], path[1], ...
            String ip = path + "[" + i + "]";                                   // the element's path
            if (props.keySet().stream().noneMatch(k -> canon(k).equals(canon(ip)) || canon(k).startsWith(canon(ip) + "."))) break; // no more elements
            out.add(elem == String.class ? scalar(props, ip, String.class) : bind(props, ip, elem)); // a value or a nested record
        }                                                                       // end indexed
        if (!out.isEmpty()) return out;                                         // the indexed form won
        Object single = elem == String.class ? scalar(props, path, String.class) : null; // "a, b"
        if (single == null) return null;                                        // not set
        for (String s : ((String) single).split(",")) out.add(s.trim());        // split and trim
        return out;                                                             // the list
    }                                                                           // end list
    static Map<String, Object> map(Map<String, String> props, String path, Class<?> valueType) { // path.KEY=value
        Map<String, Object> out = new TreeMap<>();                              // sorted for stable output
        int dots = path.split("\\.").length;                                    // segments before the map key
        for (String k : new ArrayList<>(props.keySet())) {                      // every key
            if (!canon(k).startsWith(canon(path) + ".")) continue;              // not under this map
            String mapKey = String.join(".", Arrays.copyOfRange(k.split("\\."), dots, k.split("\\.").length)); // the rest is the map key
            out.put(mapKey, scalar(props, k, valueType));                       // convert the value
        }                                                                       // end keys
        return out.isEmpty() ? null : out;                                      // null if nothing was set
    }                                                                           // end map
    static Object bind(Map<String, String> props, String prefix, Class<?> type) { // constructor binding for a record
        RecordComponent[] cs = type.getRecordComponents();                      // its components
        Object[] args = new Object[cs.length]; Class<?>[] types = new Class<?>[cs.length]; // constructor arguments
        for (int i = 0; i < cs.length; i++) {                                   // each component
            types[i] = cs[i].getType(); String path = prefix + "." + kebab(cs[i].getName()); // e.g. shop.tax-rate
            Type[] generic = cs[i].getGenericType() instanceof ParameterizedType p ? p.getActualTypeArguments() : new Type[0]; // List<X>, Map<K, V>
            if (types[i] == List.class) args[i] = list(props, path, (Class<?>) generic[0]); // a list
            else if (types[i] == Map.class) args[i] = map(props, path, (Class<?>) generic[1]); // a map
            else { Object v = scalar(props, path, types[i]); args[i] = v != null ? v : types[i] == boolean.class ? (Object) false : types[i] == int.class ? (Object) 0 : null; } // a value, or the type's default
        }                                                                       // end components
        try { return type.getDeclaredConstructor(types).newInstance(args); }    // the canonical constructor
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } // a demo bug
    }                                                                           // end bind

    static void run(String label, Map<String, String> props) {                  // bind, validate, report
        System.out.println("== " + label + " ==");                              // a heading
        used.clear();                                                           // fresh
        try {                                                                   // binding can fail
            ShopProperties p = (ShopProperties) bind(props, "shop", ShopProperties.class); // bind shop.*
            List<String> errors = new ArrayList<>();                            // @Validated checks
            if (p.name() == null || p.name().isBlank()) errors.add("    Property: shop.name\n    Reason: must not be blank"); // @NotBlank
            if (p.taxRate() != null && p.taxRate().compareTo(BigDecimal.ONE) > 0) errors.add("    Property: shop.tax-rate\n    Value: \"" + p.taxRate() + "\"\n    Reason: must be less than or equal to 1"); // @DecimalMax("1")
            if (!errors.isEmpty()) System.out.println("Binding to target ShopProperties failed:\n" + String.join("\n\n", errors)); // Boot's report
            else for (RecordComponent c : ShopProperties.class.getRecordComponents()) System.out.println("  " + c.getName() + " = " + c.getAccessor().invoke(p)); // the bound values
        } catch (BindException e) { System.out.println(e.getMessage()); }       // a conversion failure
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } // a demo bug
        List<String> ignored = props.keySet().stream().filter(k -> canon(k).startsWith("shop.") && !used.contains(k)).sorted().toList(); // under the prefix, never bound
        if (!ignored.isEmpty()) System.out.println("  not bound to anything (Boot ignores these silently): " + ignored); // the typo warning Boot doesn't give
    }                                                                           // end run

    public static void main(String[] args) {                                    // entry point
        Map<String, String> good = new LinkedHashMap<>();                       // the merged Environment, already flattened
        good.put("shop.name", "Shop South"); good.put("shop.tax_rate", "0.18"); good.put("shop.timeout", "30s"); // relaxed spelling: tax_rate
        good.put("shop.maxUpload", "10MB"); good.put("shop.admins", "asha@shop.in, ravi@shop.in"); // camelCase key; a comma list
        good.put("shop.servers[0].host", "a.internal"); good.put("shop.servers[0].port", "8081"); // an indexed list of records
        good.put("shop.servers[1].host", "b.internal"); good.put("shop.servers[1].port", "8082"); // the second element
        good.put("shop.limits.orders", "100"); good.put("shop.limits.carts", "20"); good.put("shop.enabled", "yes"); good.put("other.key", "x"); // a map, a boolean, another prefix
        run("a good configuration", good);                                      // binds
        run("a value that can't be converted", Map.of("shop.name", "Shop", "shop.timeout", "30 seconds")); // fails at startup
        Map<String, String> invalid = new LinkedHashMap<>(); invalid.put("shop.name", " "); invalid.put("shop.tax-rate", "1.5"); invalid.put("shop.tax-rat", "0.2"); // blank, too big, a typo
        run("values that fail validation", invalid);                            // two errors and an ignored key
        for (String d : List.of("500", "PT2M", "2m", "1d", "10ns")) System.out.println("duration \"" + d + "\" -> " + duration(d)); // the duration forms
    }                                                                           // end main
}                                                                               // end class
```

```text
== a good configuration ==
  name = Shop South
  taxRate = 0.18
  timeout = PT30S
  maxUpload = 10485760 bytes
  admins = [asha@shop.in, ravi@shop.in]
  servers = [Server[host=a.internal, port=8081], Server[host=b.internal, port=8082]]
  limits = {carts=20, orders=100}
  enabled = true
== a value that can't be converted ==
Failed to bind properties under 'shop.timeout' to java.time.Duration:
    Property: shop.timeout
    Value: "30 seconds"
    Reason: failed to convert java.lang.String to java.time.Duration ('30 seconds' is not a valid duration)
== values that fail validation ==
Binding to target ShopProperties failed:
    Property: shop.name
    Reason: must not be blank

    Property: shop.tax-rate
    Value: "1.5"
    Reason: must be less than or equal to 1
  not bound to anything (Boot ignores these silently): [shop.tax-rat]
duration "500" -> PT0.5S
duration "PT2M" -> PT2M
duration "2m" -> PT2M
duration "1d" -> PT24H
duration "10ns" -> PT0.00000001S
```

**Dry run 3: binding three components of the good configuration**

| Component | Path looked up | Key found (relaxed) | Raw text | Converted value |
|---|---|---|---|---|
| `taxRate` (`BigDecimal`) | `shop.tax-rate` → canonical `shop.taxrate` | `shop.tax_rate` → `shop.taxrate`: equal | `0.18` | `0.18` |
| `maxUpload` (`DataSize`) | `shop.max-upload` → `shop.maxupload` | `shop.maxUpload` → `shop.maxupload`: equal | `10MB` | 10 × 1024 × 1024 = `10485760 bytes` |
| `servers` (`List<Server>`) | `shop.servers[0]`, `shop.servers[1]`, `shop.servers[2]` | keys start with `shop.servers[0].` and `[1].`; none for `[2]`, so the list ends | `a.internal`, `8081`, ... | two `Server` records |

Conversion facts to remember:
- **Durations:** a bare number means **milliseconds** (`timeout=30` is 30 ms, not 30 s; `@DurationUnit(ChronoUnit.SECONDS)` changes the default). Prefer explicit units: `ns`, `us`, `ms`, `s`, `m`, `h`, `d`, or ISO `PT30S`.
- **Data sizes:** a bare number means **bytes**; units `B`, `KB`, `MB`, `GB`, `TB` are binary (1 KB = 1024 B).
- **Missing values:** objects become `null` and primitives get their zero value unless the component has `@DefaultValue`. A missing nested record is `null` too; `@DefaultValue` on it creates an empty one.
- **Unknown keys are ignored** by default. That's convenient for shared files and dangerous for typos; the configuration processor's metadata gives IDE warnings for unknown keys (section 11).

## 11. `@Value` or `@ConfigurationProperties`, and the metadata that powers IDE completion
> **In one line:** use `@ConfigurationProperties` records for groups of related settings (typed, validated, documented, relaxed), and keep `@Value` for a single value or a SpEL expression.
>
> **Picture:** a proper form with labelled boxes vs a sticky note with one number on it.

| | `@ConfigurationProperties` | `@Value("${...}")` |
|---|---|---|
| Granularity | A whole prefix in one typed object | One value per field or parameter |
| Relaxed binding | Full (`tax-rate`, `taxRate`, `tax_rate`, `SHOP_TAXRATE`) | Only when you write the kebab-case form |
| Validation | `@Validated` + Bean Validation constraints | None (write checks yourself) |
| Complex types | Lists, maps, nested records, `Duration`, `DataSize` | Simple values; lists need SpEL tricks |
| IDE completion and docs | Yes, with `spring-boot-configuration-processor` | No |
| SpEL (`#{...}`) | No | Yes |
| Testing | `new ShopProperties(...)` in a unit test | Needs a Spring context or reflection |

```java
// not run: Spring isn't installed. Three ways to register and use configuration properties.
@SpringBootApplication                                                          // the main class
@ConfigurationPropertiesScan                                                    // 1. scan for @ConfigurationProperties types below this package
public class ShopApplication { }                                                // main method omitted

@Configuration                                                                  // a configuration class
@EnableConfigurationProperties(ShopProperties.class)                            // 2. or register specific types explicitly
class ShopConfig {                                                              // e.g. in a library's auto-configuration
    @Bean                                                                       // 3. bind properties onto a third-party object you can't annotate
    @ConfigurationProperties("shop.pool")                                       // shop.pool.maximum-pool-size, shop.pool.jdbc-url, ...
    HikariDataSource reportingDataSource() { return new HikariDataSource(); }   // setters are called after creation
}                                                                               // end class

@Service                                                                        // a consumer
class InvoiceService {                                                          // uses one value only
    private final BigDecimal taxRate;                                           // final, constructor-injected
    InvoiceService(@Value("${shop.tax-rate:0.18}") BigDecimal taxRate) { this.taxRate = taxRate; } // kebab-case key, with a default
}                                                                               // end class
```

**Configuration metadata.** With `spring-boot-configuration-processor` on the annotation-processor path, compiling a `@ConfigurationProperties` type writes `META-INF/spring-configuration-metadata.json` into your jar: every key, its type, its default and the Javadoc of the component. IDEs (IntelliJ, VS Code with the Spring tools) use it to auto-complete `shop.` keys in `application.properties`, show documentation on hover, and **flag unknown keys**, which catches the `shop.tax-rat` typo before it reaches production. Boot's own starters ship the same metadata, which is why `server.` and `spring.datasource.` complete.

## 12. How it works inside: an executable "fat jar" built and launched by hand
> **In one line:** `java -jar app.jar` can only put one jar on the class path, so Boot packs your classes and every dependency jar inside one jar and makes a small launcher the `Main-Class`; the launcher builds a class loader over the nested jars and then calls your real `main`.
>
> **Picture:** a moving box that contains smaller labelled boxes, with a note taped on top: "open me first, then unpack the boxes inside and start with the kitchen".

Day 8 showed that `java -jar` ignores `-cp`, and a jar inside a jar isn't readable by the normal class loader. The Spring Boot Maven/Gradle plugin solves both. Its `repackage` step produces this layout:

```text
shop-0.0.1-SNAPSHOT.jar
├── META-INF/MANIFEST.MF        Main-Class: org.springframework.boot.loader.launch.JarLauncher
│                               Start-Class: com.shop.ShopApplication
├── org/springframework/boot/loader/...   the launcher's classes, at the root
├── BOOT-INF/classes/           your compiled classes and application.properties
├── BOOT-INF/lib/               every dependency jar, stored uncompressed
├── BOOT-INF/classpath.idx      the order of the jars in lib/
└── BOOT-INF/layers.idx         layer names for Docker images (Day 21)
```

This program builds the same structure for a tiny app with one library, using only the JDK (`javax.tools` to compile, `java.util.jar` to package). Its launcher does what Boot's `JarLauncher` does, except that it extracts the nested jars to a temporary folder, whereas Boot reads them in place with its own `JarFile` implementation. Then the program runs `java -jar` on the result as a child process that exits by itself, and deletes everything in `finally`:

```java
import javax.tools.*;                                                           // the compiler API
import java.io.*;                                                               // streams
import java.nio.file.*;                                                         // files
import java.util.*;                                                             // collections
import java.util.jar.*;                                                         // jar writing
import java.util.stream.*;                                                      // walking folders

public class FatJar {                                                           // build and run a Boot-style executable jar
    static void compile(Path src, Path out, String classPath) throws IOException { // javac, in process
        List<String> files; try (Stream<Path> s = Files.walk(src)) { files = s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).toList(); } // the sources
        List<String> args = new ArrayList<>(List.of("-d", out.toString()));     // output folder
        if (classPath != null) args.addAll(List.of("-cp", classPath));           // dependencies
        args.addAll(files);                                                     // what to compile
        if (ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)) != 0) throw new IllegalStateException("compile failed"); // like javac
    }                                                                           // end compile
    static void write(Path file, String... lines) throws IOException { Files.createDirectories(file.getParent()); Files.writeString(file, String.join("\n", lines)); } // a source file
    static void addTree(JarOutputStream jar, Path root, String prefix) throws IOException { // copy a folder into the jar under a prefix
        try (Stream<Path> s = Files.walk(root)) {                               // every file
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {    // in a stable order
                jar.putNextEntry(new JarEntry(prefix + root.relativize(p).toString().replace('\\', '/'))); // the entry name
                Files.copy(p, jar); jar.closeEntry();                           // its bytes
            }                                                                   // end files
        }                                                                       // end walk
    }                                                                           // end addTree

    public static void main(String[] args) throws Exception {                   // entry point
        Path work = Files.createTempDirectory("fatjar");                        // everything lives here
        try {                                                                   // always clean up
            write(work.resolve("lib-src/lib/Greeter.java"),                     // a "dependency"
                "package lib;",                                                 // its package
                "public class Greeter { public static String greet(String n) { return \"Hello, \" + n + \"!\"; } }"); // one method
            compile(work.resolve("lib-src"), work.resolve("lib-classes"), null); // compile the library
            Path libJar = work.resolve("greeting-lib.jar");                     // package it as an ordinary jar
            try (JarOutputStream j = new JarOutputStream(Files.newOutputStream(libJar))) { addTree(j, work.resolve("lib-classes"), ""); } // the library jar

            write(work.resolve("app-src/com/shop/ShopApplication.java"),        // our application
                "package com.shop;",                                            // root package
                "public class ShopApplication {",                               // the Start-Class
                "  public static void main(String[] args) {",                   // its main
                "    System.out.println(lib.Greeter.greet(\"shop\"));",         // uses the nested library
                "    System.out.println(\"app loaded by: \" + ShopApplication.class.getClassLoader().getName());", // not the system class loader
                "  }",                                                          // end main
                "}");                                                           // end class
            compile(work.resolve("app-src"), work.resolve("app-classes"), libJar.toString()); // compile against the library

            write(work.resolve("launcher-src/launcher/MiniJarLauncher.java"),   // the launcher, like Boot's JarLauncher
                "package launcher;",                                            // at the jar's root
                "import java.net.*; import java.nio.file.*; import java.util.*; import java.util.jar.*;", // what it needs
                "public class MiniJarLauncher {",                               // the Main-Class
                "  public static void main(String[] args) throws Exception {",  // started by java -jar
                "    Path self = Path.of(MiniJarLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI());", // our own jar
                "    Path tmp = Files.createTempDirectory(\"boot-inf\");",      // where nested jars are extracted
                "    try (JarFile jar = new JarFile(self.toFile())) {",         // read our own jar
                "      List<URL> urls = new ArrayList<>();",                    // the class path we build
                "      for (JarEntry e : Collections.list(jar.entries())) {",   // every entry
                "        if (!e.getName().startsWith(\"BOOT-INF/\") || e.isDirectory()) continue;", // only BOOT-INF content
                "        Path out = tmp.resolve(e.getName()); Files.createDirectories(out.getParent());", // mirror the layout
                "        try (var in = jar.getInputStream(e)) { Files.copy(in, out); }", // extract
                "        if (e.getName().startsWith(\"BOOT-INF/lib/\")) urls.add(out.toUri().toURL());", // each nested jar
                "      }",                                                      // end entries
                "      urls.add(0, tmp.resolve(\"BOOT-INF/classes/\").toUri().toURL());", // the app's classes first
                "      String start = jar.getManifest().getMainAttributes().getValue(\"Start-Class\");", // which main to call
                "      System.out.println(\"launcher: class path = BOOT-INF/classes + \" + (urls.size() - 1) + \" nested jar(s); Start-Class = \" + start);", // what it built
                "      try (URLClassLoader loader = new URLClassLoader(\"app\", urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {", // a fresh loader
                "        Thread.currentThread().setContextClassLoader(loader);",   // frameworks look here
                "        loader.loadClass(start).getMethod(\"main\", String[].class).invoke(null, (Object) args);", // the real main
                "      }",                                                      // loader closed
                "    } finally {",                                              // tidy up the extraction
                "      try (var s = Files.walk(tmp)) { s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }", // delete it
                "    }",                                                        // end finally
                "  }",                                                          // end main
                "}");                                                           // end class
            compile(work.resolve("launcher-src"), work.resolve("launcher-classes"), null); // compile the launcher

            Path fat = work.resolve("shop-0.0.1-SNAPSHOT.jar");                 // the executable jar
            Manifest mf = new Manifest(); Attributes a = mf.getMainAttributes();  // its manifest
            a.put(Attributes.Name.MANIFEST_VERSION, "1.0"); a.put(Attributes.Name.MAIN_CLASS, "launcher.MiniJarLauncher"); a.putValue("Start-Class", "com.shop.ShopApplication"); // Main-Class + Start-Class
            try (JarOutputStream j = new JarOutputStream(Files.newOutputStream(fat), mf)) { // write the layout
                addTree(j, work.resolve("launcher-classes"), "");               // the launcher at the root
                addTree(j, work.resolve("app-classes"), "BOOT-INF/classes/");   // our classes
                j.putNextEntry(new JarEntry("BOOT-INF/lib/greeting-lib.jar")); Files.copy(libJar, j); j.closeEntry(); // a jar inside the jar
            }                                                                   // end jar
            try (JarFile jf = new JarFile(fat.toFile())) { System.out.println("entries:"); Collections.list(jf.entries()).forEach(e -> System.out.println("  " + e.getName())); } // the layout

            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString(); // the same JDK
            Process p = new ProcessBuilder(java, "-jar", fat.toString()).redirectErrorStream(true).start(); // java -jar shop.jar
            String output = new String(p.getInputStream().readAllBytes());      // everything it printed
            System.out.println("java -jar output (exit " + p.waitFor() + "):"); // its exit code
            output.lines().forEach(l -> System.out.println("  " + l));          // indented
            System.out.println("plain -cp without the launcher: " + tryPlainClassPath(java, fat)); // why the launcher is needed
        } finally {                                                             // remove every file we made
            try (Stream<Path> s = Files.walk(work)) { s.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); } // deepest first
            System.out.println("temp folder deleted: " + !Files.exists(work));  // proof
        }                                                                       // end finally
    }                                                                           // end main
    static String tryPlainClassPath(String java, Path fat) throws Exception {   // java -cp shop.jar com.shop.ShopApplication
        Process p = new ProcessBuilder(java, "-cp", fat.toString(), "com.shop.ShopApplication").redirectErrorStream(true).start(); // no launcher
        String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); // its output
        return out.lines().filter(l -> l.startsWith("Error")).findFirst().orElse(out.strip()); // the first error line
    }                                                                           // end tryPlainClassPath
}                                                                               // end class
```

```text
entries:
  META-INF/MANIFEST.MF
  launcher/MiniJarLauncher.class
  BOOT-INF/classes/com/shop/ShopApplication.class
  BOOT-INF/lib/greeting-lib.jar
java -jar output (exit 0):
  launcher: class path = BOOT-INF/classes + 1 nested jar(s); Start-Class = com.shop.ShopApplication
  Hello, shop!
  app loaded by: app
plain -cp without the launcher: Error: Could not find or load main class com.shop.ShopApplication
temp folder deleted: true
```

What the output proves:
- The class is in the jar, but `java -cp shop.jar com.shop.ShopApplication` can't find it: classes under `BOOT-INF/classes/` aren't at the jar's root, and nested jars aren't on any class path. Without the launcher, the jar is just a container.
- Our classes were loaded by the launcher's class loader (`app`), not the JVM's application class loader. Boot does the same (its class loader is `LaunchedClassLoader`), which is why code that assumes "everything is on the system class path" can misbehave inside a Boot jar.
- Boot's real launcher (`org.springframework.boot.loader.launch.JarLauncher` since Boot 3.2) avoids extraction and reads nested jars directly, which keeps startup fast. For production containers, `java -Djarmode=tools -jar app.jar extract` unpacks the jar into a normal folder of jars, which starts faster again and works with the JVM's class-data sharing (CDS) and Java 24's AOT cache (Day 21).

## 13. Runners, startup failures and the switches under `spring.main`
> **In one line:** `ApplicationRunner`/`CommandLineRunner` beans run once after the context is ready; startup failures come with a "Description/Action" report; and a handful of `spring.main.*` and logging settings change how the app starts.
>
> **Picture:** the opening checklist (runners), the "why we couldn't open today" note on the door (the failure report), and the switches by the door (banner, lazy start, web or not).

```java
// not run: Spring isn't installed
@Component                                                                      // a bean like any other
@Order(1)                                                                       // runners run in @Order order
class WarmUpCache implements ApplicationRunner {                                // runs after the context is refreshed
    private final ProductCatalog catalog;                                       // a collaborator
    WarmUpCache(ProductCatalog catalog) { this.catalog = catalog; }             // constructor injection
    @Override public void run(ApplicationArguments args) {                      // parsed arguments: args.getOptionValues("seed")
        catalog.loadTopSellers();                                               // keep it short: readiness waits for runners
    }                                                                           // end run
}                                                                               // end class
```

- `CommandLineRunner.run(String... args)` gets the raw arguments; `ApplicationRunner.run(ApplicationArguments)` gets them parsed (`--seed=42` → option `seed`). An exception thrown by a runner **fails the startup**.
- Long work in a runner delays `ApplicationReadyEvent`, so Kubernetes doesn't send traffic yet. That's right for "must finish before serving" work and wrong for background jobs (use `@Async` or a scheduler, Day 19).

**Reading a startup failure.** Boot's failure analyzers turn common exceptions into a short report:

```text
***************************
APPLICATION FAILED TO START
***************************

Description:

Web server failed to start. Port 8080 was already in use.

Action:

Identify and stop the process that's listening on port 8080 or configure this application to listen on another port.
```

| Report says | Usual cause | First step |
|---|---|---|
| "Port 8080 was already in use" | Another instance (often your own earlier run) is still running | Stop that process by its PID, or set `server.port` |
| "required a bean of type ... that could not be found" | Class not scanned, missing starter, or a `@Profile`/condition switched it off | Day 9 checklist; run with `--debug` for the conditions report |
| "Failed to bind properties under 'x' to ..." | A value can't be converted (`30 seconds` for a `Duration`) | Fix the value; check which source supplied it (section 8) |
| "Binding to target ... failed ... must not be blank" | `@Validated` properties missing a required key | Set the key for this environment |
| "Failed to configure a DataSource: 'url' attribute is not specified" | A JDBC/JPA starter is present but no database is configured | Set `spring.datasource.url`, or remove the starter |
| "The dependencies of some of the beans form a cycle" | A circular dependency (Day 9) | Restructure; don't enable `allow-circular-references` |

Useful switches:

```properties
# not run: application.properties
spring.main.banner-mode=off
# console (default), log, or off
spring.main.lazy-initialization=true
# create beans on first use: faster startup, but errors appear at the first request instead of at startup
spring.main.web-application-type=none
# run as a plain (batch or CLI) app, without starting Tomcat
spring.main.keep-alive=true
# keep the JVM alive even with no non-daemon threads (Boot 3.2+, useful with virtual threads)
logging.level.org.springframework.boot.autoconfigure=debug
# the conditions report, like --debug
spring.jmx.enabled=false
# the default since Boot 2.2
```

**DevTools** (`spring-boot-devtools`, a development-only dependency) restarts the app automatically when classes change, using two class loaders so restarts take a second or two, sets development-friendly defaults (template caching off), and is **switched off automatically** when the app runs from a packaged jar with `java -jar`. Never ship it as a normal dependency.

## 14. Configuration in production: secrets, containers and imports
> **In one line:** the jar should contain safe defaults only; each environment injects its own values (environment variables, mounted files, a secret store) at startup, and secrets never live in the repository or the image.
>
> **Picture:** the head office prints the recipe book, but each branch keeps its safe's combination in its own sealed envelope, not on the notice board.

The Twelve-Factor App rule, "store config in the environment", is what Boot's source order is built for:

| Way | How it looks | Good for |
|---|---|---|
| Environment variables | `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_PASSWORD`, `SHOP_TAXRATE` | Containers, CI; the simplest option |
| Mounted secret files (configuration trees) | `spring.config.import=optional:configtree:/run/secrets/` reads each file name as a key and its content as the value | Kubernetes Secrets and Docker secrets mounted as files |
| An extra file next to the jar | `./config/application.properties` or `spring.config.import=optional:file:./secrets.properties` | Simple servers, quick fixes without a rebuild |
| A config server or secret store | Spring Cloud Config, HashiCorp Vault, AWS Secrets Manager/Parameter Store, Azure Key Vault, imported with `spring.config.import=...` | Many services, rotation, auditing (Day 20) |
| `SPRING_APPLICATION_JSON` | `SPRING_APPLICATION_JSON='{"shop":{"tax-rate":0.12}}'` | Platforms that can't set dotted names |

```properties
# not run: application.properties packaged in the jar: safe defaults and required secrets
spring.datasource.url=${DB_URL:jdbc:postgresql://localhost:5432/shop}
# a local default for developers
spring.datasource.username=${DB_USER:shop}
# a local default
spring.datasource.password=${DB_PASSWORD}
# no default on purpose: startup fails clearly if it's missing
spring.config.import=optional:configtree:/run/secrets/
# in Kubernetes, a Secret mounted at /run/secrets/db.password supplies db.password
```

Rules that prevent the classic incidents:
- **No secrets in `application*.properties` committed to Git**, including `application-prod.properties`. If one was ever committed, rotate it; deleting the line doesn't remove it from history.
- **No secrets baked into Docker images** (`ENV DB_PASSWORD=...` in a Dockerfile is visible to anyone who pulls the image).
- **Don't log the `Environment`.** Actuator's `/actuator/env` masks values by default since Boot 3 (`management.endpoint.env.show-values=never`); keep it that way in production.
- Give each environment its own credentials, so that a leaked test password can't reach production data.

## 15. Common mistakes
> **In one line:** most configuration bugs are a value set somewhere higher than you think, a typo nobody reports, a unit you assumed, or a secret in the wrong place.
>
> **Picture:** changing the printed notice while yesterday's sticky note is still on top of it.

| Mistake | What goes wrong | Fix |
|---|---|---|
| Editing `application.properties` while `SERVER_PORT` or `-Dserver.port` is set | The change is ignored | Check `/actuator/env` or the startup log; remove the higher source |
| A typo: `shop.tax-rat=0.2` | Silently ignored; the default is used | `@ConfigurationProperties` + the configuration processor (IDE warnings) and a test that binds the file |
| `shop.timeout=30` for a `Duration` | 30 **milliseconds** | Always write the unit: `30s` |
| `@Value("${shop.taxRate}")` with `shop.tax-rate` in the file | "Could not resolve placeholder" | Refer to the kebab-case form in `@Value` |
| `SHOP_TAX_RATE` to set `shop.tax-rate` | Works only as a legacy fallback: a forgotten `SHOP_TAXRATE` (say from CI) wins over it, and the name also matches `shop.tax.rate` | `SHOP_TAXRATE`, the documented form |
| `spring.profiles.active` inside `application-prod.properties` | Startup fails (invalid in profile-specific documents) | Set it in `application.properties`, the environment or the command line |
| `prod & eu \| us` as a profile expression | Startup fails: malformed expression | Parenthesise: `prod & (eu \| us)` |
| Expecting `--spring.profiles.active=dev` to *add* `dev` | It replaces the whole list from the file | Use `spring.profiles.include` or groups for "always on" profiles |
| `country: no` or `zip: 0123` in YAML | Becomes `false` / an octal number | Quote such values |
| Both `application.properties` and `application.yml` | The `.properties` value wins silently | One format per project |
| Secrets in `application-prod.properties` or the Dockerfile | Leaked with the repository or image | Environment variables, mounted secrets, a secret store |
| `@ConfigurationProperties` constraints without `@Validated` | Constraints never checked | Add `@Validated` |
| A list split across sources (`admins[0]` in the jar, `SHOP_ADMINS` in the environment) | The higher source replaces the whole list | Set the whole list in one place |
| `flyway-core` alone on Boot 4 | Migrations never run, no error | Add `spring-boot-starter-flyway` (Boot 4 modules) |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check layout, startup, files, profiles, binding and secrets before configuration changes go to review.
>
> **Picture:** the branch manager's checklist before opening a new branch.

- [ ] **Layout:** the main class sits in the root package; configuration records live below it; one configuration format (properties or YAML).
- [ ] **Keys:** your own keys are grouped under a prefix (`shop.`), written in kebab-case, bound through `@ConfigurationProperties` records with `@Validated`.
- [ ] **Units:** every `Duration` and `DataSize` value has an explicit unit.
- [ ] **Defaults:** the jar's `application.properties` runs the app locally with no extra setup (`${DB_URL:...}` defaults) but has **no** production secrets.
- [ ] **Required values:** secrets use placeholders without defaults, so a missing one fails startup with a clear message.
- [ ] **Profiles:** set only in non-profile-specific places; expressions parenthesised; the active profiles appear in the startup log as expected.
- [ ] **Order:** you know which source supplies each production value (environment, mounted files, config server), and nothing higher overrides it by accident.
- [ ] **YAML:** values like `no`, `on`, `0123` quoted; no tabs; lists set in one source only.
- [ ] **Startup:** runners are short; a failure report reads clearly; `@SpringBootTest contextLoads` passes with the test profile.
- [ ] **Packaging:** `java -jar` works from a clean folder; DevTools isn't a runtime dependency.

## 17. Interview questions with answers
> **In one line:** configuration questions check that you understand Boot's source order, profiles, binding and how the executable jar works.
>
> **Picture:** being asked to explain how a branch knows its own opening hours.

1. **What does `@SpringBootApplication` do, and why does its package matter?** It combines `@SpringBootConfiguration`, `@EnableAutoConfiguration` and `@ComponentScan`. Scanning starts at its package, so components in sibling packages aren't found.
2. **What happens in `SpringApplication.run`?** It prepares the `Environment` (all property sources and profiles), prints the banner, creates the application context, refreshes it (scanning, auto-configuration, creating singletons, starting the web server), calls `ApplicationRunner`/`CommandLineRunner` beans, and publishes events at each stage, ending with `ApplicationReadyEvent`.
3. **Explain Boot's property-source order.** From lowest to highest: default properties, `@PropertySource`, config data files, `random.*`, OS environment variables, Java system properties, JNDI/servlet parameters, `SPRING_APPLICATION_JSON`, command-line arguments, then test sources. The highest source that has the key wins.
4. **And the order of config files?** Inside the jar: `application`, then `application-{profile}`; outside the jar: `application`, then `application-{profile}`. Later wins, so an external file beats a profile file inside the jar. At one location `.properties` beats `.yml`; with several profiles the last one wins.
5. **How do profiles work?** `spring.profiles.active` selects them (the highest source's list wins as a whole), `spring.profiles.include` adds profiles before the active ones, `spring.profiles.group` expands a name into several, and `default` is used if none is active. Profile-specific files and `on-profile` documents load only for active profiles; `@Profile` does the same for beans.
6. **properties vs YAML?** Same keys: YAML is flattened into dotted keys with `[i]` for lists. YAML is more readable for nested data but has type traps (`no`, `0123`, tabs) and can't be loaded with `@PropertySource`; `.properties` wins when both exist at one location.
7. **`@Value` vs `@ConfigurationProperties`?** `@ConfigurationProperties` binds a whole prefix into a typed, validatable object with full relaxed binding and IDE metadata; `@Value` injects one value and supports SpEL. Prefer `@ConfigurationProperties` for anything beyond a single value.
8. **What is relaxed binding?** Boot matches `shop.tax-rate`, `shop.taxRate`, `shop.tax_rate` and the environment variable `SHOP_TAXRATE` to the same property. The canonical form is lower-case kebab-case; environment names are upper-case with `_` for dots and no dashes. Boot also accepts the legacy `SHOP_TAX_RATE` (dashes as `_`), but only when `SHOP_TAXRATE` isn't set.
9. **How are `Duration` and `DataSize` properties written?** `30s`, `500ms`, `2m`, `1h`, `1d` or ISO `PT30S`; a bare number means milliseconds. Sizes: `10MB`, `512KB` (binary units); a bare number means bytes.
10. **How do you validate configuration?** Put `@Validated` on the `@ConfigurationProperties` type and Bean Validation constraints on its components; invalid values fail startup with a "Binding to target ... failed" report.
11. **How would you supply a database password in Kubernetes?** As a Secret, exposed either as an environment variable (`SPRING_DATASOURCE_PASSWORD`) or as a mounted file read with `spring.config.import=optional:configtree:/run/secrets/`; the property in the jar is `${DB_PASSWORD}` with no default.
12. **What is the executable jar's structure, and why the launcher?** `BOOT-INF/classes` (your code), `BOOT-INF/lib` (dependency jars, nested), and Boot's loader classes at the root. `Main-Class` is `JarLauncher`, which builds a class loader over the nested jars and calls the `Start-Class`; the standard JVM can't load classes from jars inside jars.
13. **What are `CommandLineRunner` and `ApplicationRunner`?** Beans whose `run` method is called once after the context is refreshed and before the app is reported ready; the second gets parsed arguments. A runner exception fails startup.
14. **How do you find out where a property value came from?** `/actuator/env` (or `/actuator/env/{key}`) lists every source and which one wins; `--debug` prints the auto-configuration report; the startup log shows the active profiles.
15. **What changed in Boot 4 for project setup?** Smaller modules with one starter each (`spring-boot-starter-webmvc` replaces `spring-boot-starter-web`, which is deprecated), a test starter per technology, and libraries such as Flyway needing their starter to be auto-configured. Configuration-property rules are unchanged.

## 18. Scenario-based questions
> **In one line:** configuration problems you'll meet in real deployments, and the first thing to check.
>
> **Picture:** the branch manager's incident log.

1. **You changed `server.port` to 9000 in `application.properties`, rebuilt, and the app still starts on 8080 in the container.** A higher source sets it: a `SERVER_PORT` variable in the container spec, a `-Dserver.port` in the start script, or `./config/application.properties` in the image. Look at `/actuator/env/server.port` or the container's environment.
2. **Production uses the test database after a deployment.** `SPRING_PROFILES_ACTIVE` wasn't set (so `default` was active and the jar's defaults applied), or the profile name was mistyped (`prd`), or a `DB_URL` default pointed at test. Remove defaults for production-only values and log the active profiles at startup.
3. **A new timeout setting has no effect.** It's probably spelled differently from the record component (`shop.check-out-timeout` vs `shop.checkout.timeout`), or the value has no unit (`30` = 30 ms). Bind it in a test (`new ApplicationContextRunner()` or a `@SpringBootTest` with `properties`) and assert the `Duration`.
4. **After moving the YAML to a Kubernetes ConfigMap, the boolean feature switch `beta: on` turns the feature off for one service.** YAML 1.1 converts unquoted `on`/`off`/`yes`/`no`. Quote string values, and use `true`/`false` for booleans.
5. **The database password appears in a public Git repository.** Rotate it immediately (assume it's compromised), remove it from the file, move it to the environment or a secret store, and add secret scanning to CI. Removing the line isn't enough: it stays in history and in any image built from it.
6. **The app starts locally but fails in CI with "Failed to configure a DataSource".** CI runs without the local `application-dev.properties`, and a JPA starter needs a database. Give tests their own configuration (a Testcontainers database or an embedded one, Day 17) and make sure the test profile is active.
7. **A deploy script's `export PAYMENT_API-KEY=...` and the app starts without its key.** Bash refuses the name (`not a valid identifier`, checked on this machine), so the variable was never set, and the script went on. Environment variable names shouldn't contain dashes; relaxed binding looks for `PAYMENT_APIKEY` (dashes removed, dots become underscores, upper case) for `payment.api-key`, and the legacy `PAYMENT_API_KEY` as a fallback. Fix the name, run scripts with `set -e`, and check `/actuator/env` (secured) to see which source won. Prevent: document the exact env var name next to each property, and fail startup when a required secret is missing.
8. **`@ConfigurationProperties` values are `null` although the YAML looks right.** The class isn't registered (no `@EnableConfigurationProperties`/`@ConfigurationPropertiesScan`), the prefix is wrong, or the YAML indentation put the keys under another parent. Fix the registration and prefix. Prevent: use `@Validated` with `@NotNull` on required properties so startup fails loudly instead of running with nulls.
9. **A setting changed in the Kubernetes ConfigMap doesn't take effect.** Spring reads configuration at startup; a changed ConfigMap needs a restart (or a refresh mechanism you set up on purpose). Fix: roll the deployment after config changes (many teams add a hash of the ConfigMap as a pod annotation so changes trigger a rollout). Prevent: treat config like code, with a deployment per change.
10. **The `prod` profile accidentally enables the H2 console.** `application.properties` sets `spring.h2.console.enabled=true` and nothing in `application-prod.properties` turns it off. Fix: keep risky settings off by default and turn them on only in `application-dev.properties`. Prevent: a startup check (or test) that fails when the prod profile has dev-only features.
11. **Two teams' services share a library that reads `app.timeout`, and one team's value leaks into the other.** A properties file inside the library jar (`application.properties` on the classpath) competes with the app's own. Fix: libraries should ship defaults in code or in `@ConfigurationProperties` defaults, never an `application.properties`. Prevent: use a unique prefix per library.
12. **A YAML value `version: 1.10` arrives as `1.1`.** YAML parsed it as a number. Fix: quote it (`version: "1.10"`). The same trap turns `on/off/yes/no` into booleans in YAML 1.1 parsers and zip codes with leading zeros into numbers. Prevent: quote every value that is really a string.

## 19. Practice tasks
> **In one line:** the practice set turns today's configuration rules into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** branch trainees practising with sample notice boards before running a real branch.

The [Day 11 practice set](day-11-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on 500 random inputs.

Extensions you can run with only the JDK:
1. Extend section 5's flattener with YAML 1.1 booleans: print a warning for unquoted `on`, `off`, `yes`, `no` values.
2. Add `spring.config.import` to section 8's simulation: an imported file's values beat the file that imported it.
3. Add `@DefaultValue` support to section 10's binder with a custom annotation on record components.
4. Make section 12's launcher read nested jars without extracting them, by reading each nested jar into memory and defining classes with a custom `ClassLoader`.

## 20. Quick revision
> **In one line:** one main class, one configuration file, many sources in a fixed order, profiles to switch sets of values, typed records to bind them, and a launcher that makes one jar runnable.
>
> **Picture:** the one-page card you read on the bus before the interview.

- **Project:** `pom.xml`/`build.gradle` with the Boot parent and starters; `@SpringBootApplication` main class in the root package; `src/main/resources/application.properties`; `@SpringBootTest contextLoads`.
- **Startup:** prepare `Environment` → banner → create context → refresh (beans, web server) → runners → `ApplicationReadyEvent`.
- **Order (highest first):** command line > `SPRING_APPLICATION_JSON` > system properties > environment variables > external profile file > external file > jar profile file > jar file > `@PropertySource` > defaults. `.properties` beats `.yml`; the last profile wins.
- **Profiles:** `active` (replaced as a whole), `include` (added first), `group` (expanded), `default` if none; never set them in profile-specific documents; expressions with `!`, `&`, `|` and parentheses.
- **YAML:** flattened to dotted keys; quote `on`/`no`/`0123`; `---` separates documents (`#---` in properties).
- **Binding:** `@ConfigurationProperties("shop")` record + `@Validated`; relaxed names; `30s`, `10MB`; lists replaced not merged; unknown keys ignored.
- **`@Value`:** single values, kebab-case keys, `${key:default}`.
- **Production:** secrets from the environment, `configtree:` mounts or a secret store; never in Git or images.
- **Jar:** `BOOT-INF/classes` + `BOOT-INF/lib` + `JarLauncher` → `Start-Class`.

---

**Next:** [Day 11 practice problems](day-11-practice-problems.md), then [Day 12: bean lifecycle, scopes, qualifiers, circular dependencies and proxies built by hand](day-12-beans-and-proxies.md).

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 11's precedence list and defaults matched the Spring Boot reference ("Externalized Configuration"); the audit adds the config-file corners and runs the documented rule for turning property names into environment variables.
>
> **Picture:** a translator between two alphabets: dots and dashes on one side, capitals and underscores on the other, with a fixed rule so nobody guesses.

**More corners:**
- **`spring.config.location` replaces** the default locations, while `spring.config.additional-location` adds to them; using the first by mistake makes the jar's `application.properties` vanish.
- **`spring.config.import=optional:file:./secrets.properties`** doesn't fail when the file is missing; without `optional:` startup stops with `ConfigDataResourceNotFoundException`.
- **Multi-document files:** `---` separates documents in YAML and `#---` in `.properties` (Boot 2.4+); each document can have `spring.config.activate.on-profile`.
- **`spring.profiles.active` can't be set inside a profile-specific document** (or one activated by `on-profile`); Boot 2.4+ fails with `InvalidConfigDataPropertyException`. Use `spring.profiles.group.<name>` to activate several profiles together.
- **Units:** a bare number is milliseconds for `Duration`, bytes for `DataSize` and days for `Period`, unless the property declares `@DurationUnit`/`@DataSizeUnit`/`@PeriodUnit`. Write `30s` or `10MB` to be explicit.
- **Records bind through their constructor** (no `@ConstructorBinding` needed since Boot 3.0 when there's a single constructor), so properties classes can be immutable.
- **Unknown keys are ignored by default:** a typo like `shop.tax-rat=0.12` binds nothing. `@Validated` plus constraints, or `ignoreUnknownFields = false`, turns typos into startup errors.

**Internals, run on JDK 21:** the reference's rule for environment variables: replace dots with underscores, remove dashes, uppercase, and write list indexes as `_N_`. Binding works backwards from these names, which is why `SHOP_TAXRATE` reaches `shop.tax-rate`.

```java
public class EnvNames {                                                         // property name -> environment variable name
    static String toEnv(String prop) {                                          // the documented conversion
        return prop.replace("[", "_").replace("]", "")                          // list index [0] -> _0
                   .replace(".", "_")                                           // dots become underscores
                   .replace("-", "")                                            // dashes are removed
                   .toUpperCase();                                              // everything upper case
    }
    public static void main(String[] args) {                                    // entry point
        String[] props = {"server.port", "shop.tax-rate", "spring.datasource.hikari.maximum-pool-size", "shop.payment[0].name", "spring.main.log-startup-info"}; // examples
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Property in application.properties | Environment variable |"); // header
        System.out.println("|---|---|");                                       // separator
        for (String p : props) System.out.println("| `" + p + "` | `" + toEnv(p) + "` |"); // one row each
        System.out.println("note: SHOP_TAX_RATE would bind to shop.tax.rate, not shop.tax-rate"); // the classic mistake
    }
}
```

```text
== DR1
| Property in application.properties | Environment variable |
|---|---|
| `server.port` | `SERVER_PORT` |
| `shop.tax-rate` | `SHOP_TAXRATE` |
| `spring.datasource.hikari.maximum-pool-size` | `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE` |
| `shop.payment[0].name` | `SHOP_PAYMENT_0_NAME` |
| `spring.main.log-startup-info` | `SPRING_MAIN_LOGSTARTUPINFO` |
note: SHOP_TAX_RATE would bind to shop.tax.rate, not shop.tax-rate
```

**Dry run 4: property names as environment variables** (copied from the output above)

| Property in application.properties | Environment variable |
|---|---|
| `server.port` | `SERVER_PORT` |
| `shop.tax-rate` | `SHOP_TAXRATE` |
| `spring.datasource.hikari.maximum-pool-size` | `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE` |
| `shop.payment[0].name` | `SHOP_PAYMENT_0_NAME` |
| `spring.main.log-startup-info` | `SPRING_MAIN_LOGSTARTUPINFO` |

Reading it: dashes disappear rather than turning into underscores, because an underscore already means "a dot". So `SHOP_TAX_RATE` would be read as `shop.tax.rate`, a different key, and the value would silently not bind. A list element becomes `SHOP_PAYMENT_0_NAME`; Boot accepts the `_0_` separator form when it looks the name up.

**Dry run 5: which `server.port` wins**

| Source set | Value | Wins? |
|---|---|---|
| `application.properties` inside the jar | 8080 | no |
| `application-prod.properties` inside the jar (profile `prod`) | 8081 | no |
| `application.properties` next to the jar | 9000 | no |
| `SERVER_PORT` environment variable | 9100 | no |
| `--server.port=9200` on the command line | 9200 | yes |

**More scenarios:**
13. **The ops team set `SHOP_TAX_RATE=0.12` in Kubernetes, but the app still uses 0.18.** The dash in `tax-rate` must be removed, not replaced: the variable is `SHOP_TAXRATE`. Add validation so a missing value fails startup instead of falling back.
14. **After adding `--spring.config.location=/etc/shop/`, every default setting from the jar disappeared.** `spring.config.location` replaces the default search locations. Use `spring.config.additional-location`.
