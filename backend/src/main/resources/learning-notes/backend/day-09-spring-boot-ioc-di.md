# Backend Day 9: Spring Boot Concepts, IoC and Dependency Injection (with a tiny container in plain Java)

**Goal:**
- Understand what Spring's container does when your app starts: it finds your classes, decides which object each constructor needs, creates them in the right order, and hands them to each other. That is **inversion of control (IoC)** and **dependency injection (DI)**.
- Read everyday Spring Boot code (`@SpringBootApplication`, `@Service`, `@Repository`, `@Configuration`, `@Bean`, `@Value`, `@Primary`, `@Qualifier`) and know what each annotation makes the container do.
- Know the classic startup failures and what they mean: "required a bean of type X that could not be found", "required a single bean, but 2 were found", and circular references.
- Understand Spring Boot's own ideas: starters, auto-configuration that backs off when you define your own bean, and externalised configuration with profiles.

**How this was verified, honestly:**
- **Spring and Spring Boot are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework` is marked `// not run: Spring isn't installed` and has no `main`. Behaviour described for real Spring is from its documentation, not from a run here. Everything in this note applies to Spring Boot 3 (Spring Framework 6) and to Spring Boot 4 (Spring Framework 7, released November 2025); where they differ, both are named.
- What *was* run: a tiny DI container written in plain Java with reflection and our own annotations (`@Component`, `@Inject`, `@Primary`, `@Named`, `@Scope`, `@Bean`, `@PostConstruct`, `@PreDestroy`, conditions). It's built up section by section, and section 14 puts it all together. Every program was compiled and run on JDK 21 and its real output is shown.
- The container's rules (bean names, creation order, candidate selection, scopes, property resolution, auto-configuration conditions) are cross-checked against independent Python versions in the practice set.

---

## 1. Simple explanation
> **In one line:** instead of each class creating the objects it needs with `new`, a container creates every object once, works out who needs whom, and passes the right objects into each constructor.
>
> **Picture:** a film set: actors don't hire their own co-stars or build their own scenery. The production office casts everyone, builds the set and tells each actor who's in the scene. Actors just act.

Without a container, a class builds its own helpers:

```java
class OrderService {                                                            // not run: a sketch of the problem
    private final PaymentGateway payments = new StripeGateway("sk_live_...");   // hard-wired: the real gateway, a real key
    private final OrderRepository orders = new JdbcOrderRepository("jdbc:postgresql://prod/shop"); // hard-wired: the real database
}                                                                               // end class
```

This works until you want to test `OrderService` without charging a card, run it against a different database, or share one connection pool between ten classes. With **dependency injection**, the class only *declares* what it needs:

```java
class OrderService {                                                            // not run: the same class with DI
    private final PaymentGateway payments;                                      // an interface, not a concrete class
    private final OrderRepository orders;                                       // same
    OrderService(PaymentGateway payments, OrderRepository orders) {             // "give me these"
        this.payments = payments;                                               // store what was given
        this.orders = orders;                                                   // store what was given
    }                                                                           // end constructor
}                                                                               // end class
```

Someone else decides which `PaymentGateway` to pass: a fake in a unit test, Stripe in production. That "someone else" can be your own `main` method (manual DI) or a container such as Spring's. **Inversion of control** is the broader idea: the framework calls your code (creates your objects, calls your controller methods), instead of your code calling the framework. "Don't call us, we'll call you."

## 2. Key definitions
> **In one line:** a container holds bean definitions, creates beans from them, injects dependencies into them and manages their life from startup to shutdown.
>
> **Picture:** a theatre's casting sheet (definitions), the actors in costume (beans), the stage manager who sends each one on cue (the container).

| Term | Meaning | Spring example |
|---|---|---|
| **Inversion of control (IoC)** | The framework controls object creation and calls your code | Spring creates your `@Service` and calls its methods when needed |
| **Dependency injection (DI)** | An object receives its dependencies from outside (constructor, setter or field) | `OrderService(PaymentGateway p)` |
| **Bean** | An object created and managed by the container | Any `@Component`/`@Service` instance, or a `@Bean` method's result |
| **Container / application context** | The object that holds bean definitions and beans | `ApplicationContext` (`AnnotationConfigApplicationContext`, the one Boot builds) |
| **Bean definition** | The recipe: class or factory method, scope, dependencies, init/destroy methods | `BeanDefinition` |
| **Component scanning** | Finding classes marked as components in a package and its subpackages | `@ComponentScan`, included in `@SpringBootApplication` |
| **Stereotype annotation** | `@Component` and its specialisations that say what a class is for | `@Service`, `@Repository`, `@Controller`, `@RestController`, `@Configuration` |
| **Scope** | How many instances exist and for how long | `singleton` (default: one per container), `prototype` (new each time), `request`, `session` |
| **Qualifier / primary** | Ways to choose between several beans of the same type | `@Qualifier("stripe")`, `@Primary` |
| **`@Configuration` + `@Bean`** | A class whose methods create beans (for classes you can't annotate) | `@Bean DataSource dataSource()` |
| **Lifecycle callback** | A method the container calls after injection or before shutdown | `@PostConstruct`, `@PreDestroy` |
| **Bean post-processor** | A hook that can modify or wrap every bean after creation (this is how proxies are added) | `BeanPostProcessor`; used for `@Transactional`, `@Async` |
| **Starter** | A dependency that pulls in a group of libraries for one purpose | `spring-boot-starter-web`, `spring-boot-starter-data-jpa` |
| **Auto-configuration** | Beans Boot defines for you, but only under conditions (class present, bean missing, property set) | `DataSourceAutoConfiguration` |
| **Externalised configuration** | Settings from properties files, environment variables and command-line arguments, in a fixed priority order | `application.properties`, `SERVER_PORT=9090`, `--server.port=9090` |
| **Profile** | A named set of beans and properties switched on together | `application-prod.properties`, `@Profile("prod")` |

## 3. Life without a container: hard-wired objects vs manual injection
> **In one line:** constructor injection already works without any framework: `main` creates the objects and passes them in, and tests pass fakes instead.
>
> **Picture:** a desk lamp with the bulb soldered in vs one with a socket: same light, but only one lets you swap the bulb.

The program compares a hard-wired service with an injected one. The "real" gateway here only prints, but imagine it charging a card:

```java
import java.util.*;                                                             // lists, maps

public class ManualWiring {                                                     // DI without any framework
    interface PaymentGateway { String charge(String customer, long paise); }    // what the service needs
    interface OrderRepository { void save(String order); List<String> all(); }  // where orders go

    static class RealGateway implements PaymentGateway {                        // the production gateway
        public String charge(String c, long p) { return "REAL CHARGE " + c + " " + p; } // imagine an HTTP call to the bank
    }                                                                           // end class
    static class MemoryRepository implements OrderRepository {                  // an in-memory store
        private final List<String> rows = new ArrayList<>();                    // stored orders
        public void save(String o) { rows.add(o); }                             // store
        public List<String> all() { return rows; }                              // read
    }                                                                           // end class

    static class HardWiredService {                                             // creates its own dependencies
        private final PaymentGateway payments = new RealGateway();              // fixed: tests can't replace it
        String checkout(String c, long p) { return payments.charge(c, p); }     // always the real gateway
    }                                                                           // end class

    static class OrderService {                                                 // receives its dependencies
        private final PaymentGateway payments; private final OrderRepository orders; // declared needs
        OrderService(PaymentGateway payments, OrderRepository orders) { this.payments = payments; this.orders = orders; } // constructor injection
        String checkout(String c, long p) { String r = payments.charge(c, p); orders.save(c + ":" + p); return r; } // the business logic
    }                                                                           // end class

    public static void main(String[] args) {                                    // the "composition root"
        System.out.println("hard-wired: " + new HardWiredService().checkout("asha", 49_900)); // no choice
        OrderRepository repo = new MemoryRepository();                          // one shared repository
        OrderService prod = new OrderService(new RealGateway(), repo);          // production wiring
        System.out.println("production: " + prod.checkout("asha", 49_900));     // real gateway
        List<String> calls = new ArrayList<>();                                 // what the fake saw
        PaymentGateway fake = (c, p) -> { calls.add(c + "/" + p); return "FAKE OK"; }; // a test double as a lambda
        OrderService test = new OrderService(fake, new MemoryRepository());     // test wiring
        System.out.println("test:       " + test.checkout("ravi", 100) + ", fake saw " + calls); // nothing charged
        System.out.println("shared repo holds " + repo.all());                  // the production repo
    }                                                                           // end main
}                                                                               // end class
```

```text
hard-wired: REAL CHARGE asha 49900
production: REAL CHARGE asha 49900
test:       FAKE OK, fake saw [ravi/100]
shared repo holds [asha:49900]
```

The `main` method that wires everything is called the **composition root**. In a small app, manual wiring like this is perfectly fine. A container earns its place when there are hundreds of classes, objects that must be shared (one connection pool), objects with a life cycle (open at startup, close at shutdown), and cross-cutting behaviour (transactions, security, metrics) to wrap around many beans.

## 4. What real Spring Boot code looks like (not run: Spring isn't installed)
> **In one line:** you annotate classes, declare dependencies as constructor parameters, and `SpringApplication.run` builds the container, creates every bean and starts the web server.
>
> **Picture:** filling in a cast list and handing it to the production office; you never phone the actors yourself.

```java
package com.shop;                                                               // not run: Spring isn't installed

import org.springframework.boot.SpringApplication;                              // starts the app
import org.springframework.boot.autoconfigure.SpringBootApplication;            // the main annotation

@SpringBootApplication                                                          // = @SpringBootConfiguration + @EnableAutoConfiguration + @ComponentScan
public class ShopApplication {                                                  // must be in the top-level package
    public static void main(String[] args) {                                    // the JVM entry point
        SpringApplication.run(ShopApplication.class, args);                     // build the context, create beans, start Tomcat
    }                                                                           // end main
}                                                                               // end class
```

```java
package com.shop.orders;                                                        // not run: Spring isn't installed (a subpackage, so it's scanned)

import org.springframework.stereotype.Repository;                               // stereotype for data access
import org.springframework.stereotype.Service;                                  // stereotype for business logic

interface PaymentGateway { String charge(String customer, long paise); }        // an interface
@Service class StripeGateway implements PaymentGateway {                        // a bean of type PaymentGateway
    public String charge(String c, long p) { return "charged"; }                // imagine the real call
}                                                                               // end class
@Repository class OrderRepository { }                                           // a bean; @Repository also translates SQL exceptions
@Service class OrderService {                                                   // a bean with two dependencies
    private final PaymentGateway payments; private final OrderRepository orders; // final: set once
    OrderService(PaymentGateway payments, OrderRepository orders) {             // one constructor: no @Autowired needed (Spring 4.3+)
        this.payments = payments; this.orders = orders;                         // Spring passes the beans in
    }                                                                           // end constructor
}                                                                               // end class
```

```text
# application.properties (not run)
server.port=8080                                                                # the embedded Tomcat's port
shop.tax-rate=0.18                                                              # our own setting, read with @Value or @ConfigurationProperties
spring.profiles.active=dev                                                      # also load application-dev.properties
```

What happens at `SpringApplication.run`, in order (simplified):
1. Create the `Environment`: read command-line arguments, environment variables and `application.properties` (plus the active profile's file).
2. Create the application context and register `ShopApplication` as a configuration class.
3. **Component scan** `com.shop` and every subpackage: each class with `@Component` (or `@Service`, `@Repository`, `@Controller`, `@Configuration`) becomes a bean definition. Spring reads the class files' bytes (with the ASM library) to find annotations without loading every class.
4. Process `@Configuration` classes: every `@Bean` method becomes a bean definition too.
5. Load **auto-configurations** listed in `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` inside Boot's jars, and keep only those whose conditions pass (`@ConditionalOnClass`, `@ConditionalOnMissingBean`, `@ConditionalOnProperty`).
6. Create every **singleton** bean eagerly, each one after the beans its constructor needs; call `@PostConstruct` methods; let post-processors wrap beans in proxies.
7. Start the embedded web server and run any `CommandLineRunner` beans. On shutdown: close the context and call `@PreDestroy` methods in reverse order.

The rest of this note builds steps 3, 4, 5 and 6 in plain Java.

## 5. A tiny container, step 1: components and constructor injection
> **In one line:** register classes marked `@Component`, and to create one, first create (or reuse) a bean for each constructor parameter's type, recursively, keeping one instance of each.
>
> **Picture:** cooking a dish from a recipe that lists other recipes as ingredients: make each sub-recipe first, and if you already made the sauce for another dish, reuse it.

Our own annotations stand in for Spring's: `@Component` marks a bean class, and `@Inject` picks a constructor when a class has several (Spring's `@Autowired`). The container keeps **bean definitions** (name → class) in registration order, and a **singleton cache** (name → object):

```java
import java.lang.annotation.*;                                                  // our own annotations
import java.lang.reflect.*;                                                     // constructors, reflection
import java.util.*;                                                             // maps, lists

public class MiniContainer {                                                    // a DI container in about 50 lines
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE) @interface Component {}       // "this class is a bean" (like @Component)
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.CONSTRUCTOR) @interface Inject {}   // "use this constructor" (like @Autowired)

    static class Container {                                                    // the application context
        final Map<String, Class<?>> defs = new LinkedHashMap<>();               // bean name -> class, in registration order
        final Map<String, Object> singletons = new HashMap<>();                 // bean name -> the one instance
        private int depth = 0;                                                  // indentation of the log
        Container(Class<?>... classes) { for (Class<?> c : classes) if (c.isAnnotationPresent(Component.class)) defs.put(beanName(c), c); } // "scan" a list of classes
        static String beanName(Class<?> c) {                                    // Spring's default name rule (java.beans.Introspector.decapitalize)
            String s = c.getSimpleName();                                       // e.g. "OrderService"
            return s.length() > 1 && Character.isUpperCase(s.charAt(1)) ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1); // "URLShortener" stays as it is
        }                                                                       // end beanName
        void refresh() { for (String n : defs.keySet()) getByName(n); }         // create every singleton now, in registration order
        <T> T getBean(Class<T> type) { return type.cast(getByName(nameFor(type, "getBean"))); } // look up by type
        String nameFor(Class<?> type, String who) {                             // exactly one candidate, or a clear error
            List<String> found = new ArrayList<>();                             // matching bean names
            for (var e : defs.entrySet()) if (type.isAssignableFrom(e.getValue())) found.add(e.getKey()); // assignable = same class, subclass or implementation
            if (found.isEmpty()) throw new IllegalStateException(who + " required a bean of type " + type.getSimpleName() + " that could not be found"); // Spring's wording
            if (found.size() > 1) throw new IllegalStateException(who + " required a single bean, but " + found.size() + " were found: " + found); // ambiguous
            return found.get(0);                                                // the one
        }                                                                       // end nameFor
        Object getByName(String name) {                                         // create or reuse
            Object done = singletons.get(name); if (done != null) return done;  // already created: reuse
            Class<?> c = defs.get(name); Constructor<?> k = pickConstructor(c); // which constructor
            String pad = "  ".repeat(depth);                                    // log indentation
            System.out.println(pad + "create " + name + (k.getParameterCount() == 0 ? "" : ", needs " + Arrays.stream(k.getParameterTypes()).map(Class::getSimpleName).toList())); // log
            depth++; Object[] args = new Object[k.getParameterCount()];         // one argument per parameter
            for (int i = 0; i < args.length; i++) args[i] = getByName(nameFor(k.getParameterTypes()[i], "Parameter " + i + " of constructor in " + c.getSimpleName())); // dependencies first
            depth--;                                                            // back up one level
            try { k.setAccessible(true); Object bean = k.newInstance(args); singletons.put(name, bean); System.out.println(pad + "ready  " + name); return bean; } // call the constructor, cache
            catch (ReflectiveOperationException e) { throw new IllegalStateException("cannot create " + name, e); } // constructor threw or isn't accessible
        }                                                                       // end getByName
        static Constructor<?> pickConstructor(Class<?> c) {                     // Spring's rule, simplified
            Constructor<?>[] all = c.getDeclaredConstructors();                 // every constructor
            if (all.length == 1) return all[0];                                 // only one: use it, no annotation needed
            List<Constructor<?>> marked = Arrays.stream(all).filter(k -> k.isAnnotationPresent(Inject.class)).toList(); // the marked ones
            if (marked.size() == 1) return marked.get(0);                       // exactly one marked
            throw new IllegalStateException(c.getSimpleName() + " has several constructors; mark one with @Inject"); // can't choose
        }                                                                       // end pickConstructor
    }                                                                           // end Container

    interface PaymentGateway { String charge(String customer, long paise); }    // a dependency by interface
    @Component static class StripeGateway implements PaymentGateway { public String charge(String c, long p) { return "charged " + c + " " + p; } } // the only implementation
    @Component static class OrderRepository { final List<String> rows = new ArrayList<>(); } // a shared store
    @Component static class OrderService {                                      // needs two beans
        final PaymentGateway payments; final OrderRepository repo;              // dependencies
        OrderService(PaymentGateway payments, OrderRepository repo) { this.payments = payments; this.repo = repo; } // constructor injection
        String checkout(String c, long p) { repo.rows.add(c); return payments.charge(c, p); } // business logic
    }                                                                           // end class
    @Component static class InvoiceService { final OrderRepository repo; InvoiceService(OrderRepository repo) { this.repo = repo; } } // needs the repository too
    @Component static class URLShortener { }                                    // a name starting with two capitals
    static class NotABean { }                                                   // no @Component: ignored by the scan

    public static void main(String[] args) {                                    // entry point
        Container ctx = new Container(OrderService.class, InvoiceService.class, StripeGateway.class, OrderRepository.class, URLShortener.class, NotABean.class); // registration order matters
        System.out.println("definitions: " + ctx.defs.keySet());                // NotABean isn't there
        ctx.refresh();                                                          // eager creation
        OrderService orders = ctx.getBean(OrderService.class);                  // ask by type
        System.out.println(orders.checkout("asha", 49_900));                    // works
        System.out.println("one shared repository? " + (orders.repo == ctx.getBean(InvoiceService.class).repo)); // singleton
        System.out.println("asking twice gives the same object? " + (ctx.getBean(OrderService.class) == orders)); // the cache
        try { ctx.getBean(NotABean.class); } catch (IllegalStateException e) { System.out.println("error: " + e.getMessage()); } // not a bean
    }                                                                           // end main
}                                                                               // end class
```

```text
definitions: [orderService, invoiceService, stripeGateway, orderRepository, URLShortener]
create orderService, needs [PaymentGateway, OrderRepository]
  create stripeGateway
  ready  stripeGateway
  create orderRepository
  ready  orderRepository
ready  orderService
create invoiceService, needs [OrderRepository]
ready  invoiceService
create URLShortener
ready  URLShortener
charged asha 49900
one shared repository? true
asking twice gives the same object? true
error: getBean required a bean of type NotABean that could not be found
```

**Dry run 1: `refresh()` with registration order `orderService, invoiceService, stripeGateway, orderRepository, URLShortener`**

| Step | Call | Singleton cache before | What happens |
|---|---|---|---|
| 1 | `getByName("orderService")` | empty | Not cached. One constructor `(PaymentGateway, OrderRepository)`; resolve parameter 0 first |
| 2 | `nameFor(PaymentGateway)` | empty | Only `StripeGateway` implements it → `stripeGateway` |
| 3 | `getByName("stripeGateway")` | empty | No parameters → construct, cache |
| 4 | `getByName("orderRepository")` | stripeGateway | No parameters → construct, cache |
| 5 | back in step 1 | stripeGateway, orderRepository | Both arguments ready → `new OrderService(...)`, cache |
| 6 | `getByName("invoiceService")` | 3 beans | Needs `OrderRepository` → **cached**, reused (no "create" line) |
| 7 | `getByName("stripeGateway")`, `getByName("orderRepository")` | 4 beans | Both cached: nothing printed |
| 8 | `getByName("URLShortener")` | 4 beans | No parameters → construct |

The order of creation is a **depth-first** walk: a bean is finished only after everything below it. Registration order decides only which tree is walked first. Real Spring does the same in `DefaultListableBeanFactory.preInstantiateSingletons()`; with debug logging for `org.springframework.beans`, its "Creating shared instance of singleton bean" lines appear in the same order.

## 6. Constructor, setter and field injection
> **In one line:** constructor injection makes an object complete the moment it exists (and lets fields be `final`); field injection writes into private fields with reflection after construction, so a plain `new` gives you an object with `null` inside.
>
> **Picture:** a car delivered with its engine fitted vs a car delivered empty with a note saying "the engine will be fitted later by someone".

Spring supports three ways in. Field injection looks shortest, which is why it's popular in tutorials:

```java
// not run: Spring isn't installed; three styles side by side
@Service class A { private final Repo repo; A(Repo repo) { this.repo = repo; } }              // constructor: preferred
@Service class B { private Notifier n = Notifier.NONE; @Autowired(required = false) void setNotifier(Notifier n) { this.n = n; } } // setter: for optional dependencies
@Service class C { @Autowired private Repo repo; }                                            // field: shortest, hardest to test
```

This program shows what field injection really does: `Field.setAccessible(true)` and `Field.set(...)`, the same reflection Spring uses. It also shows what happens when a test creates the class with `new`:

```java
import java.lang.annotation.*;                                                  // our annotation
import java.lang.reflect.*;                                                     // fields
import java.util.*;                                                             // lists

public class InjectionStyles {                                                  // what each style means
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.FIELD) @interface Inject {} // a field to be filled in

    static class OrderRepository { final List<String> rows = new ArrayList<>(List.of("o1", "o2")); } // a dependency
    interface Notifier { void send(String msg); Notifier NONE = m -> { }; }     // an optional dependency with a no-op default

    static class FieldService { @Inject private OrderRepository repo; int count() { return repo.rows.size(); } } // field injection
    static class CtorService {                                                  // constructor injection
        private final OrderRepository repo;                                     // final: can't be forgotten or changed
        CtorService(OrderRepository repo) { this.repo = Objects.requireNonNull(repo, "repo"); } // fail fast if missing
        int count() { return repo.rows.size(); }                                // always safe
    }                                                                           // end class
    static class SetterService {                                                // setter injection for an optional dependency
        private Notifier notifier = Notifier.NONE;                              // safe default
        void setNotifier(Notifier n) { this.notifier = n; }                     // called only if such a bean exists
        String placeOrder() { notifier.send("order placed"); return "placed"; } // works either way
    }                                                                           // end class

    static void injectFields(Object bean, Map<Class<?>, Object> beans) throws IllegalAccessException { // what a container does for field injection
        for (Field f : bean.getClass().getDeclaredFields())                     // every field, private included
            if (f.isAnnotationPresent(Inject.class)) { f.setAccessible(true); f.set(bean, beans.get(f.getType())); } // break encapsulation and write
    }                                                                           // end injectFields

    public static void main(String[] args) throws Exception {                   // entry point
        Map<Class<?>, Object> beans = Map.of(OrderRepository.class, new OrderRepository()); // a pretend container
        try { new FieldService().count(); } catch (NullPointerException e) { System.out.println("unit test with new FieldService(): " + e.getMessage()); } // the classic test failure
        FieldService managed = new FieldService(); injectFields(managed, beans); // the container's way
        System.out.println("after reflection filled the private field: count = " + managed.count()); // works only inside the container
        System.out.println("constructor style in a test: count = " + new CtorService(new OrderRepository()).count()); // the compiler forces you to pass it
        try { new CtorService(null); } catch (NullPointerException e) { System.out.println("constructor style with null: " + e.getMessage()); } // fails at construction, not later
        List<String> sent = new ArrayList<>(); SetterService s = new SetterService(); // optional dependency
        System.out.println("setter style without a notifier: " + s.placeOrder() + ", sent " + sent); // the default no-op
        s.setNotifier(sent::add); System.out.println("setter style with a notifier: " + s.placeOrder() + ", sent " + sent); // injected later
    }                                                                           // end main
}                                                                               // end class
```

```text
unit test with new FieldService(): Cannot read field "rows" because "this.repo" is null
after reflection filled the private field: count = 2
constructor style in a test: count = 2
constructor style with null: repo
setter style without a notifier: placed, sent []
setter style with a notifier: placed, sent [order placed]
```

**Why constructor injection is the default recommendation** (Spring's own docs say so):
- The object can't exist half-built, and fields can be `final` (the Java Memory Model guarantees other threads see a `final` field's value once the constructor has finished).
- Tests need no container and no reflection: `new OrderService(fakeGateway, repo)`.
- A constructor with eight parameters is a visible warning that the class does too much; eight `@Autowired` fields hide the same problem.
- Circular dependencies fail immediately and loudly (section 9) instead of being patched over.

Use setter injection for genuinely optional dependencies, and field injection only where the framework creates the object and tests do too (some test classes use it).

## 7. Scopes: singleton, prototype, and the prototype-inside-a-singleton trap
> **In one line:** a singleton bean is created once per container and shared; a prototype bean is created fresh every time it's requested, but if a singleton asks for it in its constructor, that one copy is kept for ever.
>
> **Picture:** the office coffee machine (one, shared) vs paper cups (a new one each time); but if you glue a paper cup to the machine, everyone drinks from that one cup.

Real Spring's scopes:

| Scope | Instances | Typical use | Destroy callback? |
|---|---|---|---|
| `singleton` (default) | One per container, created at startup unless `@Lazy` | Services, repositories, controllers, clients | Yes, at shutdown |
| `prototype` | A new one per `getBean` or per injection point | Stateful helpers, builders | **No:** the container forgets it after handing it out |
| `request` (web) | One per HTTP request | Per-request data | Yes, at the end of the request |
| `session` (web) | One per HTTP session | A user's cart in a server-side session | Yes, when the session ends |

The program implements singleton and prototype, then shows the trap and the fix (inject a *provider* and ask it each time):

```java
import java.lang.annotation.*;                                                  // our annotation
import java.lang.reflect.*;                                                     // constructors, generic types
import java.util.*;                                                             // maps
import java.util.function.Supplier;                                             // the provider type

public class ScopesDemo {                                                       // singleton vs prototype
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE) @interface Prototype {} // like @Scope("prototype")

    static class Ctx {                                                          // a minimal container
        final Map<Class<?>, Object> singletons = new HashMap<>();               // one per class
        <T> T get(Class<T> c) {                                                 // get or create
            boolean proto = c.isAnnotationPresent(Prototype.class);             // which scope
            if (!proto && singletons.containsKey(c)) return c.cast(singletons.get(c)); // reuse a singleton
            try {                                                               // create
                Constructor<?> k = c.getDeclaredConstructors()[0]; Object[] a = new Object[k.getParameterCount()]; // the only constructor
                for (int i = 0; i < a.length; i++) {                            // each parameter
                    Type t = k.getGenericParameterTypes()[i];                   // generic type, e.g. Supplier<ShoppingCart>
                    if (t instanceof ParameterizedType pt && pt.getRawType() == Supplier.class) { Class<?> target = (Class<?>) pt.getActualTypeArguments()[0]; a[i] = (Supplier<?>) () -> get(target); } // a provider: resolve later, on each call
                    else a[i] = get(k.getParameterTypes()[i]);                  // a plain dependency: resolve now
                }                                                               // end parameters
                k.setAccessible(true); T bean = c.cast(k.newInstance(a));       // construct
                if (!proto) singletons.put(c, bean);                            // only singletons are remembered
                return bean;                                                    // done
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } // reflection failed
        }                                                                       // end get
    }                                                                           // end Ctx

    static class PriceService { }                                               // a singleton
    @Prototype static class ShoppingCart { static int made = 0; final int id = ++made; final List<String> items = new ArrayList<>(); } // a prototype with state
    static class CheckoutStuck { final ShoppingCart cart; CheckoutStuck(ShoppingCart cart) { this.cart = cart; } } // a singleton holding a prototype
    static class CheckoutFixed { final Supplier<ShoppingCart> carts; CheckoutFixed(Supplier<ShoppingCart> carts) { this.carts = carts; } } // a singleton holding a provider

    public static void main(String[] args) {                                    // entry point
        Ctx ctx = new Ctx();                                                    // the container
        System.out.println("singleton twice: same object? " + (ctx.get(PriceService.class) == ctx.get(PriceService.class))); // true
        System.out.println("prototype twice: ids " + ctx.get(ShoppingCart.class).id + " and " + ctx.get(ShoppingCart.class).id); // new each time
        CheckoutStuck stuck = ctx.get(CheckoutStuck.class);                     // the singleton gets one cart at creation
        for (String customer : List.of("asha", "ravi")) { ShoppingCart c = ctx.get(CheckoutStuck.class).cart; c.items.add(customer + "'s shoes"); System.out.println("stuck: " + customer + " uses cart " + c.id + " " + c.items); } // shared by everyone
        for (String customer : List.of("asha", "ravi")) { ShoppingCart c = ctx.get(CheckoutFixed.class).carts.get(); c.items.add(customer + "'s shoes"); System.out.println("fixed: " + customer + " uses cart " + c.id + " " + c.items); } // a fresh cart per call
        System.out.println("stuck is a singleton too? " + (stuck == ctx.get(CheckoutStuck.class))); // yes, which is the point
    }                                                                           // end main
}                                                                               // end class
```

```text
singleton twice: same object? true
prototype twice: ids 1 and 2
stuck: asha uses cart 3 [asha's shoes]
stuck: ravi uses cart 3 [asha's shoes, ravi's shoes]
fixed: asha uses cart 4 [asha's shoes]
fixed: ravi uses cart 5 [ravi's shoes]
stuck is a singleton too? true
```

In real Spring the fixes are `ObjectProvider<ShoppingCart>` (call `getObject()` each time), `jakarta.inject.Provider<ShoppingCart>`, an `@Lookup` method, or for `request`/`session` scope a **scoped proxy** (`@Scope(value = "request", proxyMode = ScopedProxyMode.TARGET_CLASS)`): the singleton holds a proxy that finds the current request's object on every call. Better still: if the "prototype" only holds per-call data, pass that data as method arguments and keep beans stateless.

## 8. Several candidates: `@Primary`, `@Qualifier` and injecting all of them
> **In one line:** when several beans fit a parameter's type, the container needs a tie-breaker: a qualifier names the one you want, a primary bean is the default, and a `List<T>` parameter takes all of them.
>
> **Picture:** asking a hotel for "a taxi": with three firms on the list, the desk needs you to name one, or to have a house favourite.

Real Spring code (not run):

```java
// not run: Spring isn't installed
@Service @Primary class UpiGateway implements PaymentGateway { }                // the default when nobody says which
@Service class StripeGateway implements PaymentGateway { }                       // bean name "stripeGateway"
@Service class RefundService { RefundService(@Qualifier("stripeGateway") PaymentGateway g) { } } // this one, by name
@Service class GatewayHealth { GatewayHealth(List<PaymentGateway> all) { } }     // every PaymentGateway bean (ordered by @Order)
```

Our version supports `@Primary`, `@Named("beanName")` on a parameter (standing in for `@Qualifier`), and `List<T>` parameters. It builds two contexts: one where a choice is impossible, one where every injection point has an answer:

```java
import java.lang.annotation.*;                                                  // our annotations
import java.lang.reflect.*;                                                     // parameters, generic types
import java.util.*;                                                             // maps, lists

public class Candidates {                                                       // choosing among several beans of one type
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE) @interface Primary {}       // the default candidate
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.PARAMETER) @interface Named { String value(); } // a qualifier by bean name

    static class Ctx {                                                          // a minimal container
        final Map<String, Class<?>> defs = new LinkedHashMap<>(); final Map<String, Object> made = new HashMap<>(); // definitions, singletons
        Ctx(Class<?>... cs) { for (Class<?> c : cs) defs.put(Character.toLowerCase(c.getSimpleName().charAt(0)) + c.getSimpleName().substring(1), c); } // names
        Object bean(String name) {                                              // create or reuse
            if (made.containsKey(name)) return made.get(name);                  // cached
            try {                                                               // build
                Constructor<?> k = defs.get(name).getDeclaredConstructors()[0]; Object[] a = new Object[k.getParameterCount()]; // the constructor
                for (int i = 0; i < a.length; i++) a[i] = resolve(k.getParameters()[i], defs.get(name).getSimpleName()); // each parameter
                k.setAccessible(true); Object b = k.newInstance(a); made.put(name, b); return b; // construct and cache
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } // reflection failed
        }                                                                       // end bean
        List<String> ofType(Class<?> t) { return defs.keySet().stream().filter(n -> t.isAssignableFrom(defs.get(n))).toList(); } // candidates by type
        Object resolve(Parameter p, String owner) {                             // the selection rules
            if (p.getType() == List.class) {                                    // List<T>: all candidates
                Class<?> t = (Class<?>) ((ParameterizedType) p.getParameterizedType()).getActualTypeArguments()[0]; // T
                return ofType(t).stream().map(this::bean).toList();             // in registration order
            }                                                                   // end list
            List<String> c = ofType(p.getType());                               // 1. by type
            Named q = p.getAnnotation(Named.class);                             // 2. a qualifier narrows by name
            if (q != null) c = c.stream().filter(n -> n.equals(q.value())).toList(); // keep the named one
            if (c.size() == 1) return bean(c.get(0));                           // exactly one: done
            if (c.isEmpty()) throw new IllegalStateException(owner + " required a bean of type " + p.getType().getSimpleName() + (q == null ? "" : " named " + q.value()) + " that could not be found"); // none
            List<String> prim = c.stream().filter(n -> defs.get(n).isAnnotationPresent(Primary.class)).toList(); // 3. primary beans
            if (prim.size() == 1) return bean(prim.get(0));                     // exactly one primary
            throw new IllegalStateException(owner + " required a single bean, but " + c.size() + " were found: " + c); // still ambiguous
        }                                                                       // end resolve
    }                                                                           // end Ctx

    interface PaymentGateway { String name(); }                                 // three implementations below
    static class StripeGateway implements PaymentGateway { public String name() { return "stripe"; } } // plain
    static class RazorpayGateway implements PaymentGateway { public String name() { return "razorpay"; } } // plain
    @Primary static class UpiGateway implements PaymentGateway { public String name() { return "upi"; } } // the default
    static class Checkout { final PaymentGateway g; Checkout(PaymentGateway g) { this.g = g; } } // no preference
    static class RefundService { final PaymentGateway g; RefundService(@Named("stripeGateway") PaymentGateway g) { this.g = g; } } // wants Stripe
    static class GatewayHealth { final List<PaymentGateway> all; GatewayHealth(List<PaymentGateway> all) { this.all = all; } } // wants all
    static class Broken { Broken(@Named("paypalGateway") PaymentGateway g) { } } // names a bean that doesn't exist

    public static void main(String[] args) {                                    // entry point
        try { new Ctx(StripeGateway.class, RazorpayGateway.class, Checkout.class).bean("checkout"); } // two candidates, no primary
        catch (IllegalStateException e) { System.out.println("context 1: " + e.getMessage()); } // Spring's NoUniqueBeanDefinitionException, in words
        Ctx ctx = new Ctx(StripeGateway.class, RazorpayGateway.class, UpiGateway.class, Checkout.class, RefundService.class, GatewayHealth.class, Broken.class); // with a primary
        System.out.println("Checkout gets      " + ((Checkout) ctx.bean("checkout")).g.name());                   // the primary
        System.out.println("RefundService gets " + ((RefundService) ctx.bean("refundService")).g.name());         // the qualifier beats the primary
        System.out.println("GatewayHealth gets " + ((GatewayHealth) ctx.bean("gatewayHealth")).all.stream().map(PaymentGateway::name).toList()); // all three
        try { ctx.bean("broken"); } catch (IllegalStateException e) { System.out.println("broken: " + e.getMessage()); } // a typo in a qualifier
        Parameter p = Checkout.class.getDeclaredConstructors()[0].getParameters()[0]; // the parameter's real name?
        System.out.println("parameter name seen by reflection: " + p.getName() + " (name present: " + p.isNamePresent() + ")"); // compiled without -parameters
    }                                                                           // end main
}                                                                               // end class
```

```text
context 1: Checkout required a single bean, but 2 were found: [stripeGateway, razorpayGateway]
Checkout gets      upi
RefundService gets stripe
GatewayHealth gets [stripe, razorpay, upi]
broken: Broken required a bean of type PaymentGateway named paypalGateway that could not be found
parameter name seen by reflection: arg0 (name present: false)
```

**Dry run 2: resolving each injection point in context 2**

| Injection point | 1. Candidates by type | 2. After qualifier | 3. Primary | Result |
|---|---|---|---|---|
| `Checkout(PaymentGateway g)` | stripeGateway, razorpayGateway, upiGateway | (no qualifier) 3 left | upiGateway is the only `@Primary` | **upiGateway** |
| `RefundService(@Named("stripeGateway") g)` | same 3 | stripeGateway | not needed: 1 left | **stripeGateway** |
| `GatewayHealth(List<PaymentGateway> all)` | same 3 | (lists take all) | not used | **[stripe, razorpay, upi]** |
| `Broken(@Named("paypalGateway") g)` | same 3 | none left | not reached | **error: could not be found** |
| context 1 `Checkout(PaymentGateway g)` | stripeGateway, razorpayGateway | 2 left | no primary | **error: 2 were found** |

Real Spring has one more fallback before giving up: if the **parameter name** matches a bean name (`Checkout(PaymentGateway stripeGateway)`), that bean is chosen. That needs parameter names in the class file, which `javac` writes only with `-parameters`, as the last line of the output shows (`arg0`). Spring Boot's Maven and Gradle plugins add `-parameters` for you; since Spring 6.1, Spring no longer reads names from debug information, so a project built without that flag loses this fallback (and named `@PathVariable`/`@RequestParam` binding, Day 10). An explicit `@Qualifier` is clearer anyway.

## 9. Circular dependencies: detecting them, and why Spring refuses them
> **In one line:** if A needs B and B needs A, no constructor can run first; a container must track the beans "currently in creation" and stop with the whole cycle in the message, instead of recursing until the stack overflows.
>
> **Picture:** two people at a door, each saying "after you" for ever; someone has to notice the loop and say so.

Section 5's container has no protection: a cycle recurses until `StackOverflowError`. The fix is a set of names currently being created, kept in creation order so the error can print the path. The program also shows the old workaround for field injection (create the object first, publish an **early reference**, fill fields later), which is how Spring used to "resolve" such cycles and why Spring Boot 2.6 turned it off by default:

```java
import java.util.*;                                                             // maps, sets
import java.util.function.Function;                                             // a bean recipe

public class Cycles {                                                           // detecting circular references
    record Def(List<String> needs, Function<Object[], Object> make) { }         // a bean definition: dependency names and a constructor call

    static class Ctx {                                                          // a container with cycle detection
        final Map<String, Def> defs = new LinkedHashMap<>(); final Map<String, Object> made = new HashMap<>(); // definitions, singletons
        final LinkedHashSet<String> inCreation = new LinkedHashSet<>();         // Spring's "singletonsCurrentlyInCreation", in order
        final boolean detect;                                                   // detection on or off
        Ctx(boolean detect) { this.detect = detect; }                           // choose
        Object get(String name) {                                               // create or reuse
            if (made.containsKey(name)) return made.get(name);                  // cached
            if (detect && !inCreation.add(name)) {                              // already on the way down: a cycle
                List<String> path = new ArrayList<>(inCreation); path = path.subList(path.indexOf(name), path.size()); // from the first occurrence
                throw new IllegalStateException("circular reference: " + String.join(" -> ", path) + " -> " + name); // the whole loop
            }                                                                   // end check
            Def d = defs.get(name); Object[] args = d.needs().stream().map(this::get).toArray(); // dependencies first
            Object bean = d.make().apply(args); made.put(name, bean); inCreation.remove(name); return bean; // construct, cache, done
        }                                                                       // end get
    }                                                                           // end Ctx

    static class A { final Object b; A(Object b) { this.b = b; } }              // A needs B in its constructor
    static class B { final Object c; B(Object c) { this.c = c; } }              // B needs C
    static class C { final Object a; C(Object a) { this.a = a; } }              // C needs A: the loop
    static class FieldA { FieldB b; } static class FieldB { FieldA a; }         // field injection: no constructor arguments

    public static void main(String[] args) {                                    // entry point
        for (boolean detect : List.of(false, true)) {                           // without, then with detection
            Ctx ctx = new Ctx(detect);                                          // fresh container
            ctx.defs.put("a", new Def(List.of("b"), x -> new A(x[0]))); ctx.defs.put("b", new Def(List.of("c"), x -> new B(x[0]))); ctx.defs.put("c", new Def(List.of("a"), x -> new C(x[0]))); // a -> b -> c -> a
            ctx.defs.put("report", new Def(List.of(), x -> "report"));          // an innocent bean
            try { ctx.get("report"); ctx.get("a"); }                            // the innocent one works; then the loop
            catch (StackOverflowError e) { System.out.println("no detection:   StackOverflowError after recursing until the thread's stack ran out"); } // the useless failure
            catch (IllegalStateException e) { System.out.println("with detection: " + e.getMessage()); } // the useful one
        }                                                                       // end loop
        Map<String, Object> early = new HashMap<>();                            // early references (Spring's second-level cache, simplified)
        FieldA fa = new FieldA(); early.put("fieldA", fa);                      // 1. construct A with no dependencies and publish it
        FieldB fb = new FieldB(); early.put("fieldB", fb);                      // 2. construct B, publish it
        fb.a = (FieldA) early.get("fieldA");                                    // 3. B's field gets the early, not yet finished A
        System.out.println("while B was being filled in, A.b was " + fa.b);     // A is still half-built at this moment
        fa.b = fb;                                                              // 4. now finish A
        System.out.println("after both: a.b.a == a? " + (fa.b.a == fa));        // the cycle "works", but code in step 3 saw a half-built A
    }                                                                           // end main
}                                                                               // end class
```

```text
no detection:   StackOverflowError after recursing until the thread's stack ran out
with detection: circular reference: a -> b -> c -> a
while B was being filled in, A.b was null
after both: a.b.a == a? true
```

**Dry run 3: `get("a")` with detection on**

| Step | Call | `inCreation` after the check | What happens |
|---|---|---|---|
| 1 | `get("a")` | [a] | not cached, not in creation → resolve `b` |
| 2 | `get("b")` | [a, b] | resolve `c` |
| 3 | `get("c")` | [a, b, c] | resolve `a` |
| 4 | `get("a")` | [a, b, c] (add fails) | `a` is already in creation → cycle; path from `a`: `a -> b -> c` |
| 5 | throw | | `circular reference: a -> b -> c -> a`; nothing was constructed |

**What real Spring does:**
- **Constructor cycles always fail**, with `BeanCurrentlyInCreationException` and, in Spring Boot, a startup report drawing the cycle as a box diagram.
- **Field and setter cycles** used to be resolved silently with early references, exactly like the last part of the program. Since **Spring Boot 2.6** they fail too, unless you set `spring.main.allow-circular-references=true`. That flag is a sign of a design problem, not a fix.
- **Real fixes:** move the shared logic into a third bean that both use; have one side publish an event instead of calling the other; or, rarely, inject `ObjectProvider<B>` or mark one parameter `@Lazy` so the dependency is looked up on first use.

## 10. `@Configuration` and `@Bean`: beans from methods, and why Spring proxies the class
> **In one line:** a `@Bean` method is a recipe whose return value becomes a singleton; when one `@Bean` method calls another, Spring's generated subclass intercepts the call and returns the existing bean instead of running the method again.
>
> **Picture:** a canteen menu where "thali" includes "dal": the kitchen serves the dal already in the pot, it doesn't cook a fresh pot every time someone orders a thali.

You need `@Bean` for classes you can't annotate (a JDK `HttpClient`, a library's `DataSource`) or when creation needs logic:

```java
// not run: Spring isn't installed
@Configuration                                                                  // proxyBeanMethods = true by default
class DataConfig {                                                              // a configuration class
    @Bean DataSource dataSource() { return new HikariDataSource(); }            // bean name = method name: "dataSource"
    @Bean OrderRepository orders() { return new OrderRepository(dataSource()); } // calls the method above
    @Bean AuditRepository audit(DataSource ds) { return new AuditRepository(ds); } // the parameter style: no inner call needed
}                                                                               // end class
```

Run naively, `orders()` calls `dataSource()`, which builds a **second** connection pool. Spring avoids this by generating a CGLIB subclass of `DataConfig` at startup whose `dataSource()` checks the container first. JDK 21 has no standard way to generate such a class at runtime, so the program writes that subclass **by hand**, exactly as the generated one behaves:

```java
import java.lang.reflect.*;                                                     // methods
import java.util.*;                                                             // maps, lists

public class BeanMethods {                                                      // @Bean methods with and without the proxy
    static int pools = 0;                                                       // how many pools were opened
    static class DataSource { final int id = ++pools; }                         // a "connection pool": expensive, must be one
    static class OrderRepository { final DataSource ds; OrderRepository(DataSource ds) { this.ds = ds; } } // uses the pool
    static class AuditRepository { final DataSource ds; AuditRepository(DataSource ds) { this.ds = ds; } } // uses the pool

    static class DataConfig {                                                   // the configuration class as written
        DataSource dataSource() { return new DataSource(); }                    // @Bean
        OrderRepository orders() { return new OrderRepository(dataSource()); }  // @Bean, calls another @Bean method
        AuditRepository audit(DataSource ds) { return new AuditRepository(ds); } // @Bean, parameter style
    }                                                                           // end class

    static class Container {                                                    // calls @Bean methods and caches the results
        final Map<String, Object> beans = new LinkedHashMap<>(); final Object config; // singletons; the config instance
        Container(Object config) { this.config = config; }                      // which config object to call
        Object bean(String name) {                                              // a bean by method name
            if (beans.containsKey(name)) return beans.get(name);                // cached
            try {                                                               // call the factory method
                Method m = Arrays.stream(DataConfig.class.getDeclaredMethods()).filter(x -> x.getName().equals(name)).findFirst().orElseThrow(); // find it
                Object[] args = Arrays.stream(m.getParameters()).map(p -> bean(Character.toLowerCase(p.getType().getSimpleName().charAt(0)) + p.getType().getSimpleName().substring(1))).toArray(); // parameters are beans too
                m.setAccessible(true); Object b = m.invoke(config, args); beans.put(name, b); return b; // invoke and cache
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } // reflection failed
        }                                                                       // end bean
    }                                                                           // end Container

    static class DataConfigProxy extends DataConfig {                           // what CGLIB generates (written by hand here)
        Container ctx;                                                          // the container to consult
        @Override DataSource dataSource() { return (DataSource) ctx.beans.computeIfAbsent("dataSource", k -> super.dataSource()); } // existing bean first
    }                                                                           // end class

    static void run(String label, DataConfig config, Container ctx) {           // create the three beans and report
        pools = 0;                                                              // reset the counter
        for (String n : List.of("dataSource", "orders", "audit")) ctx.bean(n);  // eager creation in method order
        DataSource bean = (DataSource) ctx.bean("dataSource");                  // the registered pool
        System.out.println(label + ": pools opened = " + pools + "; orders uses pool " + ((OrderRepository) ctx.bean("orders")).ds.id + ", audit uses pool " + ((AuditRepository) ctx.bean("audit")).ds.id + ", the bean is pool " + bean.id); // which pool each got
    }                                                                           // end run

    public static void main(String[] args) {                                    // entry point
        DataConfig plain = new DataConfig(); run("plain class (proxyBeanMethods = false)", plain, new Container(plain)); // the inner call makes a second pool
        DataConfigProxy proxy = new DataConfigProxy(); Container ctx = new Container(proxy); proxy.ctx = ctx; // wire the proxy to the container
        run("proxied class (proxyBeanMethods = true) ", proxy, ctx);            // the inner call returns the bean
    }                                                                           // end main
}                                                                               // end class
```

```text
plain class (proxyBeanMethods = false): pools opened = 2; orders uses pool 2, audit uses pool 1, the bean is pool 1
proxied class (proxyBeanMethods = true) : pools opened = 1; orders uses pool 1, audit uses pool 1, the bean is pool 1
```

Two consequences you'll meet in real code:
- `@Configuration` classes and their `@Bean` methods **must not be `final` or `private`**, because the generated subclass has to override them.
- Spring Boot's own auto-configurations use `@Configuration(proxyBeanMethods = false)` and take dependencies as **method parameters** (like `audit(DataSource ds)` above). That skips generating subclasses, which makes startup faster, and it's the safer style in your own code too.

## 11. The bean lifecycle, post-processors and proxies
> **In one line:** after the constructor and injection, the container calls `@PostConstruct`, lets post-processors replace the bean (often with a proxy that adds transactions or timing), and at shutdown calls `@PreDestroy` in reverse creation order.
>
> **Picture:** a new employee: hired (constructor), handed a laptop (injection), inducted (`@PostConstruct`), given a badge that logs every door they open (the proxy), and on leaving, returns things in the reverse order.

The order for each singleton in real Spring:
1. Constructor (with constructor injection).
2. Field and setter injection.
3. `*Aware` callbacks (`BeanNameAware`, `ApplicationContextAware`).
4. `BeanPostProcessor.postProcessBeforeInitialization`, which is where `@PostConstruct` methods run.
5. `InitializingBean.afterPropertiesSet()`, then a custom `initMethod`.
6. `BeanPostProcessor.postProcessAfterInitialization`, where proxies for `@Transactional`, `@Async`, `@Cacheable` are created. **The proxy, not your object, becomes the bean.**
7. In use. At shutdown, in reverse creation order: `@PreDestroy`, `DisposableBean.destroy()`, a custom `destroyMethod`. Prototype beans are not destroyed.

The program runs this with our own `@PostConstruct`, `@PreDestroy` and `@Transactional`, and a post-processor that wraps beans with a JDK dynamic proxy (`java.lang.reflect.Proxy`, which works for interfaces; Spring Boot uses CGLIB subclasses by default so that classes work too):

```java
import java.lang.annotation.*;                                                  // our annotations
import java.lang.reflect.*;                                                     // methods, proxies
import java.util.*;                                                             // lists

public class Lifecycle {                                                        // init, proxies, destroy
    @Retention(RetentionPolicy.RUNTIME) @interface PostConstruct {}             // after injection
    @Retention(RetentionPolicy.RUNTIME) @interface PreDestroy {}                // before shutdown
    @Retention(RetentionPolicy.RUNTIME) @interface Transactional {}             // wrap this method in a transaction

    interface OrderService { void placeOrder(String id); void audit(String id); } // the proxy implements this interface
    static class Pool { boolean open; @PostConstruct void start() { open = true; System.out.println("  pool: @PostConstruct, opened"); } @PreDestroy void stop() { System.out.println("  pool: @PreDestroy, closed"); } } // a resource
    static class OrderServiceImpl implements OrderService {                     // the real object
        final Pool pool; OrderServiceImpl(Pool pool) { this.pool = pool; System.out.println("  orderService: constructor, pool open? " + pool.open); } // the pool is already initialised
        @PostConstruct void init() { System.out.println("  orderService: @PostConstruct"); } // our own init
        @Transactional public void placeOrder(String id) { System.out.println("    placeOrder " + id); audit(id); } // calls another method on this
        @Transactional public void audit(String id) { System.out.println("    audit " + id); } // also transactional
        @PreDestroy void bye() { System.out.println("  orderService: @PreDestroy"); } // cleanup
    }                                                                           // end class

    static final List<Object> created = new ArrayList<>();                      // creation order, for shutdown
    static void call(Object bean, Class<? extends Annotation> a) throws Exception { for (Method m : bean.getClass().getDeclaredMethods()) if (m.isAnnotationPresent(a)) { m.setAccessible(true); m.invoke(bean); } } // run annotated callbacks
    static Object postProcess(Object bean) {                                    // postProcessAfterInitialization
        boolean tx = Arrays.stream(bean.getClass().getDeclaredMethods()).anyMatch(m -> m.isAnnotationPresent(Transactional.class)); // anything to wrap?
        if (!tx) return bean;                                                   // keep the bean as it is
        System.out.println("  post-processor: wrapping " + bean.getClass().getSimpleName() + " in a transaction proxy"); // the swap
        return Proxy.newProxyInstance(bean.getClass().getClassLoader(), bean.getClass().getInterfaces(), (proxy, m, args) -> { // a JDK dynamic proxy
            boolean wrap = bean.getClass().getMethod(m.getName(), m.getParameterTypes()).isAnnotationPresent(Transactional.class); // the target's annotation
            if (wrap) System.out.println("    BEGIN (" + m.getName() + ")");    // start a transaction
            Object r = m.invoke(bean, args);                                    // call the real object
            if (wrap) System.out.println("    COMMIT (" + m.getName() + ")");   // commit
            return r;                                                           // pass the result back
        });                                                                     // end proxy
    }                                                                           // end postProcess
    static Object init(Object bean) throws Exception { call(bean, PostConstruct.class); created.add(bean); return postProcess(bean); } // steps 4 to 6

    public static void main(String[] args) throws Exception {                   // entry point
        System.out.println("startup:");                                         // phase 1
        Pool pool = (Pool) init(new Pool());                                    // dependencies first
        OrderService orders = (OrderService) init(new OrderServiceImpl(pool));  // constructor, init, proxy
        System.out.println("the bean's class: " + (orders instanceof OrderServiceImpl ? "OrderServiceImpl" : "a proxy implementing " + orders.getClass().getInterfaces()[0].getSimpleName())); // not your class any more
        System.out.println("call through the proxy:"); orders.placeOrder("o-1"); // audit runs inside without its own BEGIN
        System.out.println("call audit from outside:"); orders.audit("o-2");    // through the proxy: wrapped
        System.out.println("shutdown:");                                        // phase 3
        for (int i = created.size() - 1; i >= 0; i--) call(created.get(i), PreDestroy.class); // reverse creation order
    }                                                                           // end main
}                                                                               // end class
```

```text
startup:
  pool: @PostConstruct, opened
  orderService: constructor, pool open? true
  orderService: @PostConstruct
  post-processor: wrapping OrderServiceImpl in a transaction proxy
the bean's class: a proxy implementing OrderService
call through the proxy:
    BEGIN (placeOrder)
    placeOrder o-1
    audit o-1
    COMMIT (placeOrder)
call audit from outside:
    BEGIN (audit)
    audit o-2
    COMMIT (audit)
shutdown:
  orderService: @PreDestroy
  pool: @PreDestroy, closed
```

Look at the first call: `placeOrder` was wrapped, but its inner call `audit(id)` printed no `BEGIN`. Inside the object, `audit` is called on `this`, the real object, so the proxy never sees it. This is the **self-invocation trap**: in Spring, a `@Transactional` (or `@Async`, `@Cacheable`) method called from another method of the same class gets none of the proxy's behaviour: no transaction of its own, no separate thread, no caching. Here it happens to be harmless, because `audit` runs inside `placeOrder`'s transaction. It bites when the inner method needs its own behaviour, such as `REQUIRES_NEW` or `@Async`. Fixes: move the method to another bean, or call it through the proxy (inject the bean into itself lazily, which is a last resort).

Proxies also explain three more rules: `final` classes and `final` methods can't be proxied by CGLIB (the annotation is silently ignored on a `final` method); `private` methods are never intercepted; and `bean.getClass()` in a debugger shows something like `OrderService$$SpringCGLIB$$0`.

## 12. Externalised configuration: properties, environment variables and profiles
> **In one line:** Spring Boot looks up each setting in an ordered list of sources (command line, system properties, environment variables, the active profile's file, then `application.properties`), and the first source that has it wins.
>
> **Picture:** a set of transparent sheets stacked on a desk: you read each spot through the top sheet that has something written there.

The same jar runs on a laptop, in tests and in production; only its configuration changes. Real Spring Boot's order has more than a dozen levels; the ones you use daily, **highest priority first**:

| Priority | Source | Example |
|---|---|---|
| 1 | Command-line arguments | `java -jar shop.jar --server.port=9090` |
| 2 | Java system properties | `java -Dserver.port=9090 -jar shop.jar` |
| 3 | OS environment variables | `SERVER_PORT=9090` |
| 4 | The active profile's file | `application-prod.properties` (active with `--spring.profiles.active=prod`) |
| 5 | `application.properties` (or `.yml`) | packaged in the jar: the defaults |

Environment variables can't contain dots or dashes, so Boot uses **relaxed binding**: to find `shop.tax-rate` in the environment, replace `.` with `_`, remove `-`, and upper-case it, giving `SHOP_TAXRATE`, the documented name. Boot also tries a **legacy** name, where each dash becomes `_` (`SHOP_TAX_RATE`), but only after `SHOP_TAXRATE`: if both are set, `SHOP_TAXRATE` wins. (Spring Boot's `SystemEnvironmentPropertyMapper` maps `foo.the-bar` to `FOO_THEBAR` and then `FOO_THE_BAR`; checked in the 2.7, 3.3 and current sources on 4 Dec 2026.) `SHOP_TAX_RATE` is ambiguous, because it's also the name for `shop.tax.rate`, so prefer `SHOP_TAXRATE`.

```java
// not run: Spring isn't installed
@Service class PriceService {                                                   // reads settings two ways
    PriceService(@Value("${shop.tax-rate:0.18}") double taxRate) { }            // one value, with a default after the colon
}                                                                               // end class
@ConfigurationProperties(prefix = "shop") record ShopProperties(double taxRate, int maxItems, String currency) { } // a typed group: shop.tax-rate -> taxRate
```

The program implements the lookup order, relaxed names for environment variables, `${name:default}` placeholders (including one inside another value), and binding a `shop.*` group into a record, as `@ConfigurationProperties` does:

```java
import java.lang.reflect.*;                                                     // record components
import java.util.*;                                                             // maps, lists

public class Props {                                                            // Spring Boot's property lookup, simplified
    record Source(String name, Map<String, String> values, boolean env) { }     // one sheet in the stack
    record ShopProperties(double taxRate, int maxItems, String currency) { }    // a typed configuration group

    static class Environment {                                                  // the ordered sources
        final List<Source> sources = new ArrayList<>();                         // highest priority first
        static List<String> names(Source s, String key) {                       // the names to try in one source
            if (!s.env()) return List.of(key);                                  // files: the key itself
            String canonical = key.replace(".", "_").replace("-", "").toUpperCase(Locale.ROOT); // shop.tax-rate -> SHOP_TAXRATE
            String legacy = key.replace(".", "_").replace("-", "_").toUpperCase(Locale.ROOT);   // shop.tax-rate -> SHOP_TAX_RATE, tried second
            return canonical.equals(legacy) ? List.of(canonical) : List.of(canonical, legacy); // no dash: one name
        }                                                                       // end names
        String raw(String key) {                                                // first source that has it
            for (Source s : sources)                                            // top sheet first
                for (String k : names(s, key))                                  // canonical name first, then legacy
                    if (s.values().containsKey(k)) return s.values().get(k);    // found
            return null;                                                        // nowhere
        }                                                                       // end raw
        String where(String key) {                                              // which sheet (and name) won
            for (Source s : sources) for (String k : names(s, key)) if (s.values().containsKey(k)) return s.env() ? s.name() + " " + k : s.name(); // the winner
            return "-";                                                         // nowhere
        }                                                                       // end where
        String resolve(String text) {                                           // replace ${name} and ${name:default}
            int i = text.indexOf("${"); if (i < 0) return text;                 // nothing to do
            int depth = 0, j = i;                                               // find the matching }
            for (; j < text.length(); j++) { if (text.startsWith("${", j)) { depth++; j++; } else if (text.charAt(j) == '}' && --depth == 0) break; } // nested placeholders
            if (j == text.length()) throw new IllegalArgumentException("unclosed placeholder in " + text); // no }
            String inner = text.substring(i + 2, j); int colon = inner.indexOf(':'); // name and default
            String key = colon < 0 ? inner : inner.substring(0, colon), value = raw(key); // look the key up
            if (value == null && colon < 0) throw new IllegalArgumentException("Could not resolve placeholder '" + key + "'"); // Spring's message
            String replaced = value != null ? resolve(value) : resolve(inner.substring(colon + 1)); // the value or the default, resolved too
            return text.substring(0, i) + replaced + resolve(text.substring(j + 1)); // and the rest of the text
        }                                                                       // end resolve
        <T extends Record> T bind(String prefix, Class<T> type) throws ReflectiveOperationException { // like @ConfigurationProperties
            RecordComponent[] cs = type.getRecordComponents(); Object[] args = new Object[cs.length]; Class<?>[] ts = new Class<?>[cs.length]; // one value per component
            for (int i = 0; i < cs.length; i++) {                               // each component
                String kebab = cs[i].getName().replaceAll("([A-Z])", "-$1").toLowerCase(Locale.ROOT); // taxRate -> tax-rate
                String v = resolve("${" + prefix + "." + kebab + "}"); ts[i] = cs[i].getType(); // look it up
                args[i] = ts[i] == double.class ? Double.parseDouble(v) : ts[i] == int.class ? Integer.parseInt(v) : v; // convert the text
            }                                                                   // end components
            return type.getDeclaredConstructor(ts).newInstance(args);           // the canonical constructor
        }                                                                       // end bind
    }                                                                           // end Environment

    static Environment env(List<String> argv, Map<String, String> osEnv) {      // build the stack for one run
        Map<String, String> cli = new HashMap<>(); for (String a : argv) if (a.startsWith("--")) { String[] kv = a.substring(2).split("=", 2); cli.put(kv[0], kv[1]); } // --key=value
        Map<String, String> app = Map.of("shop.tax-rate", "0.18", "shop.max-items", "50", "shop.currency", "INR", "spring.profiles.active", "dev", "shop.banner", "Welcome to ${shop.name:Shop} (${shop.currency})"); // application.properties
        Map<String, Map<String, String>> profiles = Map.of("dev", Map.of("shop.max-items", "5"), "prod", Map.of("shop.max-items", "500", "shop.name", "MegaShop")); // application-{profile}.properties
        Environment e = new Environment();                                      // the stack
        e.sources.add(new Source("command line", cli, false)); e.sources.add(new Source("environment", osEnv, true)); // the top sheets
        String profile = Objects.requireNonNullElse(e.raw("spring.profiles.active"), app.get("spring.profiles.active")); // which profile file to add
        e.sources.add(new Source("application-" + profile + ".properties", profiles.get(profile), false)); // the profile's sheet
        e.sources.add(new Source("application.properties", app, false));       // the bottom sheet
        return e;                                                               // ready
    }                                                                           // end env

    public static void main(String[] args) throws Exception {                   // entry point
        List<List<String>> runs = List.of(List.of(), List.of("--spring.profiles.active=prod"), List.of("--spring.profiles.active=prod", "--shop.max-items=7")); // three launches
        for (List<String> argv : runs) {                                        // each launch
            Environment e = env(argv, Map.of("SHOP_TAXRATE", "0.05", "SHOP_TAX_RATE", "0.07", "SHOP_CURRENCY", "USD")); // the same OS environment each time
            System.out.println("args " + argv + ":");                           // which launch
            for (String k : List.of("shop.max-items", "shop.tax-rate", "shop.currency")) System.out.println("  " + k + " = " + e.resolve("${" + k + "}") + "   (from " + e.where(k) + ")"); // value and winner
            System.out.println("  shop.banner = " + e.resolve("${shop.banner}"));   // a value with placeholders inside
            System.out.println("  bound: " + e.bind("shop", ShopProperties.class)); // the typed group
        }                                                                       // end runs
        Environment e = env(List.of(), Map.of());                               // a plain launch
        System.out.println("@Value(\"${shop.timeout:30s}\") = " + e.resolve("${shop.timeout:30s}")); // the default
        try { e.resolve("${shop.api-key}"); } catch (IllegalArgumentException ex) { System.out.println("@Value(\"${shop.api-key}\") -> " + ex.getMessage()); } // missing, no default: startup fails
    }                                                                           // end main
}                                                                               // end class
```

```text
args []:
  shop.max-items = 5   (from application-dev.properties)
  shop.tax-rate = 0.05   (from environment SHOP_TAXRATE)
  shop.currency = USD   (from environment SHOP_CURRENCY)
  shop.banner = Welcome to Shop (USD)
  bound: ShopProperties[taxRate=0.05, maxItems=5, currency=USD]
args [--spring.profiles.active=prod]:
  shop.max-items = 500   (from application-prod.properties)
  shop.tax-rate = 0.05   (from environment SHOP_TAXRATE)
  shop.currency = USD   (from environment SHOP_CURRENCY)
  shop.banner = Welcome to MegaShop (USD)
  bound: ShopProperties[taxRate=0.05, maxItems=500, currency=USD]
args [--spring.profiles.active=prod, --shop.max-items=7]:
  shop.max-items = 7   (from command line)
  shop.tax-rate = 0.05   (from environment SHOP_TAXRATE)
  shop.currency = USD   (from environment SHOP_CURRENCY)
  shop.banner = Welcome to MegaShop (USD)
  bound: ShopProperties[taxRate=0.05, maxItems=7, currency=USD]
@Value("${shop.timeout:30s}") = 30s
@Value("${shop.api-key}") -> Could not resolve placeholder 'shop.api-key'
```

What to notice:
- Both `SHOP_TAXRATE=0.05` and `SHOP_TAX_RATE=0.07` are set, and `0.05` wins: Boot tries the canonical name `SHOP_TAXRATE` first and the legacy name `SHOP_TAX_RATE` only if that's missing. Either one beats `application.properties`. `SHOP_CURRENCY` has only one name, since `shop.currency` has no dash.
- The profile file overrides `application.properties`, and the command line overrides both.
- A missing property without a default stops the application at startup. That's a feature: better than running with a `null` API key.
- Secrets belong in environment variables or a secret store, never in `application.properties` inside the jar.

## 13. Spring Boot's auto-configuration and starters
> **In one line:** Boot ships hundreds of ready-made configuration classes, each guarded by conditions such as "this class is on the classpath", "the user hasn't defined this bean" and "this property is set", so adding a jar switches a feature on and defining your own bean switches Boot's default off.
>
> **Picture:** a hotel room that comes with a kettle unless you've brought your own, and with an iron only if you ask for one at check-in.

A **starter** is a dependency with almost no code: a POM that pulls in a group of libraries that work together. `spring-boot-starter-web` brings Spring MVC, an embedded Tomcat, Jackson for JSON and the core starter (Spring itself, logging, and `spring-boot-autoconfigure`). The auto-configuration classes are what turn those jars into beans:

```java
// not run: Spring isn't installed; roughly what Boot's own code looks like
@AutoConfiguration                                                              // listed in META-INF/spring/...AutoConfiguration.imports
@ConditionalOnClass(ObjectMapper.class)                                         // only if Jackson is on the classpath
public class JacksonAutoConfiguration {                                         // one of Boot's auto-configurations
    @Bean @ConditionalOnMissingBean                                             // only if the user hasn't defined an ObjectMapper
    ObjectMapper jacksonObjectMapper() { return new ObjectMapper(); }           // Boot's default
}                                                                               // end class
```

(That's the Spring Boot 3 / Jackson 2 version. Boot 4 auto-configures Jackson 3, whose classes moved to `tools.jackson`, and the bean to replace is a `JsonMapper`; the conditions work the same way.)

Two details make this work. Auto-configurations are processed **after** your own configuration, so `@ConditionalOnMissingBean` can see your beans. And `@ConditionalOnClass` is checked from the class file's metadata without loading the missing class, so a missing jar doesn't cause an error.

The program evaluates conditions the same way. The configuration names follow Boot's, except `HttpClientAutoConfiguration`, which is made up for the demo. The classpath check is done for real (`Class.forName` on this JVM) and a report like the one `java -jar app.jar --debug` prints:

```java
import java.util.*;                                                             // lists, maps
import java.util.function.Predicate;                                            // conditions

public class AutoConfig {                                                       // conditional configuration
    record Condition(String text, Predicate<Ctx> test) { }                      // a named check
    record AutoConfiguration(String name, String beanName, List<Condition> conditions) { } // one auto-configuration with one bean
    record Ctx(Set<String> beans, Map<String, String> props) { }                // what conditions can look at

    static Condition onClass(String cls) { return new Condition("@ConditionalOnClass(" + cls.substring(cls.lastIndexOf('.') + 1) + ")", c -> { try { Class.forName(cls, false, AutoConfig.class.getClassLoader()); return true; } catch (ClassNotFoundException e) { return false; } }); } // a real classpath check, no initialisation
    static Condition onMissingBean(String bean) { return new Condition("@ConditionalOnMissingBean(" + bean + ")", c -> !c.beans().contains(bean)); } // the user hasn't defined it
    static Condition onBean(String bean) { return new Condition("@ConditionalOnBean(" + bean + ")", c -> c.beans().contains(bean)); } // needs another bean to exist
    static Condition onProperty(String key, String value) { return new Condition("@ConditionalOnProperty(" + key + "=" + value + ")", c -> value.equals(c.props().get(key))); } // a setting switches it on

    static final List<AutoConfiguration> AUTO = List.of(                        // Boot's list, in a fixed order
        new AutoConfiguration("HttpClientAutoConfiguration", "httpClient", List.of(onClass("java.net.http.HttpClient"), onMissingBean("httpClient"))), // JDK class: present
        new AutoConfiguration("DataSourceAutoConfiguration", "dataSource", List.of(onClass("org.postgresql.Driver"), onMissingBean("dataSource"))), // no driver jar here
        new AutoConfiguration("JacksonAutoConfiguration", "objectMapper", List.of(onClass("com.fasterxml.jackson.databind.ObjectMapper"), onMissingBean("objectMapper"))), // no Jackson here
        new AutoConfiguration("JdbcTemplateAutoConfiguration", "jdbcTemplate", List.of(onClass("java.sql.DriverManager"), onBean("dataSource"), onMissingBean("jdbcTemplate"))), // needs a DataSource from somewhere
        new AutoConfiguration("CacheAutoConfiguration", "cacheManager", List.of(onProperty("shop.cache.enabled", "true"), onMissingBean("cacheManager")))); // opt-in by property

    static void start(String label, List<String> userBeans, Map<String, String> props) { // one application start
        Set<String> beans = new LinkedHashSet<>(userBeans);                     // 1. the user's configuration first
        List<String> positive = new ArrayList<>(), negative = new ArrayList<>(); // the report
        for (AutoConfiguration a : AUTO) {                                      // 2. then each auto-configuration
            Ctx ctx = new Ctx(beans, props);                                    // conditions see the beans so far
            Optional<Condition> failed = a.conditions().stream().filter(c -> !c.test().test(ctx)).findFirst(); // first failing condition
            if (failed.isEmpty()) { beans.add(a.beanName()); positive.add(a.name()); } // all passed: register its bean
            else negative.add(a.name() + " (did not match: " + failed.get().text() + ")"); // the reason
        }                                                                       // end auto-configurations
        System.out.println(label);                                              // which start
        System.out.println("  Positive matches: " + positive);                  // switched on
        for (String n : negative) System.out.println("  Negative match:   " + n); // switched off, with the reason
        System.out.println("  beans: " + beans);                                // the result
    }                                                                           // end start

    public static void main(String[] args) {                                    // entry point
        start("start 1: no beans of our own, no settings", List.of("orderService"), Map.of()); // defaults
        start("start 2: we define our own httpClient and dataSource, and enable the cache", List.of("orderService", "httpClient", "dataSource"), Map.of("shop.cache.enabled", "true")); // Boot backs off, and builds on our dataSource
    }                                                                           // end main
}                                                                               // end class
```

```text
start 1: no beans of our own, no settings
  Positive matches: [HttpClientAutoConfiguration]
  Negative match:   DataSourceAutoConfiguration (did not match: @ConditionalOnClass(Driver))
  Negative match:   JacksonAutoConfiguration (did not match: @ConditionalOnClass(ObjectMapper))
  Negative match:   JdbcTemplateAutoConfiguration (did not match: @ConditionalOnBean(dataSource))
  Negative match:   CacheAutoConfiguration (did not match: @ConditionalOnProperty(shop.cache.enabled=true))
  beans: [orderService, httpClient]
start 2: we define our own httpClient and dataSource, and enable the cache
  Positive matches: [JdbcTemplateAutoConfiguration, CacheAutoConfiguration]
  Negative match:   HttpClientAutoConfiguration (did not match: @ConditionalOnMissingBean(httpClient))
  Negative match:   DataSourceAutoConfiguration (did not match: @ConditionalOnClass(Driver))
  Negative match:   JacksonAutoConfiguration (did not match: @ConditionalOnClass(ObjectMapper))
  beans: [orderService, httpClient, dataSource, jdbcTemplate, cacheManager]
```

Ways to see and steer this in a real application:
- `--debug` (or `debug=true`) prints the **conditions evaluation report** with positive and negative matches, as above. Actuator's `/actuator/conditions` endpoint shows the same at runtime.
- To replace a default, define your own bean of that type; the auto-configuration backs off. To switch one off completely, use `@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)` or `spring.autoconfigure.exclude=...`.
- In start 2, `JdbcTemplateAutoConfiguration` matched because *our* `dataSource` bean already existed: user configuration is processed first, so auto-configurations can build on it as well as back off from it.
- Adding a starter can change behaviour without any code change: add `spring-boot-starter-data-jpa` and Boot will try to configure a `DataSource`, failing at startup if no database URL or embedded database is available.

## 14. How it works inside: component scanning and the whole container in one program
> **In one line:** scanning turns a package name into a folder, every class file under it into a class name, and every class carrying `@Component` into a bean definition; the container then creates singletons depth-first, picks candidates, injects settings, runs callbacks and closes everything in reverse.
>
> **Picture:** a stage manager walking the corridor of one theatre wing, reading the name on every dressing-room door, then calling the actors on stage in the right order and sending them home in reverse.

This program uses real compiled classes instead of nested ones. It writes the sources for a small shop application (our annotations in package `ann`, the application under `com.shop`, plus a decoy class in `com.shopping`), compiles them with `javac`, and scans the output folder the way `@ComponentScan("com.shop")` does. Two simplifications: Spring reads class files with ASM *without loading* them, while we load each class to check its annotations; and Spring also finds classes inside jars, while we only scan a folder.

```java
import javax.tools.ToolProvider;                                                // in-process javac
import java.io.File;                                                            // path separator
import java.lang.annotation.Annotation;                                         // annotation types
import java.lang.reflect.*;                                                     // constructors, parameters, methods
import java.net.URLClassLoader;                                                 // load the compiled classes
import java.nio.file.*;                                                         // files and folders
import java.util.*;                                                             // collections

public class TinySpring {                                                       // scan + container + lifecycle
    static final Map<String, String> SOURCES = new LinkedHashMap<>();           // file -> source code
    static {                                                                    // the application, as source files
        for (String[] a : new String[][]{{"Component", "TYPE", ""}, {"Primary", "TYPE", ""}, {"Named", "PARAMETER", "String value();"}, {"Value", "PARAMETER", "String value();"}, {"PostConstruct", "METHOD", ""}, {"PreDestroy", "METHOD", ""}}) // six annotations
            SOURCES.put("ann/" + a[0] + ".java", "package ann; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) @Target(ElementType." + a[1] + ") public @interface " + a[0] + " { " + a[2] + " }"); // one file each
        SOURCES.put("com/shop/pay/PaymentGateway.java", "package com.shop.pay; public interface PaymentGateway { String charge(long paise); }"); // an interface
        SOURCES.put("com/shop/pay/StripeGateway.java", "package com.shop.pay; @ann.Component public class StripeGateway implements PaymentGateway { public String charge(long p) { return \"stripe:\" + p; } }"); // implementation 1
        SOURCES.put("com/shop/pay/UpiGateway.java", "package com.shop.pay; @ann.Component @ann.Primary public class UpiGateway implements PaymentGateway { public String charge(long p) { return \"upi:\" + p; } }"); // implementation 2, the default
        SOURCES.put("com/shop/repo/OrderRepository.java", String.join("\n",   // a repository with callbacks
            "package com.shop.repo; import java.util.*;",                       // package and imports
            "@ann.Component public class OrderRepository {",                    // a component
            "    public final List<String> rows = new ArrayList<>();",          // the stored orders
            "    @ann.PostConstruct public void open() { System.out.println(\"    orderRepository: @PostConstruct (open the pool)\"); }", // init callback
            "    @ann.PreDestroy public void close() { System.out.println(\"    orderRepository: @PreDestroy (close the pool)\"); }", // destroy callback
            "}"));                                                              // end of OrderRepository.java
        SOURCES.put("com/shop/orders/OrderService.java", String.join("\n",     // the service: four kinds of injection
            "package com.shop.orders; import com.shop.pay.PaymentGateway; import com.shop.repo.OrderRepository;", // package and imports
            "@ann.Component public class OrderService {",                       // a component
            "    final PaymentGateway pay, refunds; final OrderRepository repo; final double tax;", // its dependencies and a setting
            "    public OrderService(PaymentGateway pay, @ann.Named(\"stripeGateway\") PaymentGateway refunds, OrderRepository repo, @ann.Value(\"shop.tax-rate\") double tax) {", // by type, by name, by type, a setting
            "        this.pay = pay; this.refunds = refunds; this.repo = repo; this.tax = tax; }", // store them
            "    public String checkout(long paise) { long total = Math.round(paise * (1 + tax)); repo.rows.add(\"order \" + total); return pay.charge(total) + \", refunds via \" + refunds.charge(0).split(\":\")[0] + \", rows \" + repo.rows; }", // the business method
            "    @ann.PreDestroy public void stop() { System.out.println(\"    orderService: @PreDestroy\"); }", // destroy callback
            "}"));                                                              // end of OrderService.java
        SOURCES.put("com/shop/util/Helper.java", "package com.shop.util; public class Helper { }"); // in the package, but no @Component
        SOURCES.put("com/shopping/Coupon.java", "package com.shopping; @ann.Component public class Coupon { }"); // annotated, but outside com.shop
    }                                                                           // end sources

    static class Container implements AutoCloseable {                           // the application context
        final ClassLoader loader; final Map<String, String> props;              // where classes come from; settings
        final Class<? extends Annotation> component, primary, named, value, postConstruct, preDestroy; // annotation types from that loader
        final Map<String, Class<?>> defs = new LinkedHashMap<>(); final Map<String, Object> singletons = new HashMap<>(); // definitions, beans
        final LinkedHashSet<String> inCreation = new LinkedHashSet<>(); final List<String> created = new ArrayList<>(); // cycle detection, shutdown order
        @SuppressWarnings("unchecked") Class<? extends Annotation> ann(String n) throws ClassNotFoundException { return (Class<? extends Annotation>) loader.loadClass("ann." + n); } // load one annotation type
        Container(ClassLoader loader, Map<String, String> props) throws Exception { // set up
            this.loader = loader; this.props = props;                           // keep them
            component = ann("Component"); primary = ann("Primary"); named = ann("Named"); value = ann("Value"); postConstruct = ann("PostConstruct"); preDestroy = ann("PreDestroy"); // the six types
        }                                                                       // end constructor
        void scan(Path root, String basePackage) throws Exception {             // @ComponentScan(basePackage)
            try (var files = Files.walk(root.resolve(basePackage.replace('.', '/')))) { // the package's folder and every subfolder
                for (Path p : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) { // every class file, in a stable order
                    String name = root.relativize(p).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", ""); // com/shop/pay/UpiGateway.class -> com.shop.pay.UpiGateway
                    Class<?> c = loader.loadClass(name);                        // load it (Spring reads the bytes with ASM instead)
                    if (c.isAnnotationPresent(component)) defs.put(beanName(c), c); // only components become definitions
                }                                                               // end files
            }                                                                   // end walk
        }                                                                       // end scan
        static String beanName(Class<?> c) { String s = c.getSimpleName(); return s.length() > 1 && Character.isUpperCase(s.charAt(1)) ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1); } // decapitalize
        void refresh() throws Exception { for (String n : defs.keySet()) bean(n); } // eager singletons
        Object bean(String name) throws Exception {                             // create or reuse
            if (singletons.containsKey(name)) return singletons.get(name);      // cached
            if (!inCreation.add(name)) throw new IllegalStateException("circular reference: " + String.join(" -> ", inCreation) + " -> " + name); // a cycle
            Class<?> c = defs.get(name); Constructor<?> k = c.getConstructors()[0]; // the public constructor
            Object[] args = new Object[k.getParameterCount()];                  // its arguments
            for (int i = 0; i < args.length; i++) args[i] = resolve(k.getParameters()[i], c); // each parameter
            Object b = k.newInstance(args);                                     // construct
            for (Method m : c.getMethods()) if (m.isAnnotationPresent(postConstruct)) m.invoke(b); // init callbacks
            singletons.put(name, b); created.add(name); inCreation.remove(name); // register
            System.out.println("  created " + name + " (" + c.getName() + ")"); return b; // log and return
        }                                                                       // end bean
        Object resolve(Parameter p, Class<?> owner) throws Exception {          // one injection point
            Annotation v = p.getAnnotation(value);                              // a setting?
            if (v != null) {                                                    // @Value("key")
                String key = (String) value.getMethod("value").invoke(v), raw = props.get(key); // look it up
                if (raw == null) throw new IllegalStateException("Could not resolve placeholder '" + key + "' for " + owner.getSimpleName()); // missing
                return p.getType() == double.class ? Double.parseDouble(raw) : p.getType() == int.class ? Integer.parseInt(raw) : raw; // convert
            }                                                                   // end value
            List<String> c = new ArrayList<>(); for (var e : defs.entrySet()) if (p.getType().isAssignableFrom(e.getValue())) c.add(e.getKey()); // by type
            Annotation q = p.getAnnotation(named);                              // a qualifier?
            if (q != null) { String want = (String) named.getMethod("value").invoke(q); c.removeIf(n -> !n.equals(want)); } // narrow by name
            if (c.size() > 1) { List<String> prim = c.stream().filter(n -> defs.get(n).isAnnotationPresent(primary)).toList(); if (prim.size() == 1) c = prim; } // the primary breaks the tie
            if (c.size() != 1) throw new IllegalStateException(owner.getSimpleName() + " required a single bean of type " + p.getType().getSimpleName() + ", but " + c.size() + " were found: " + c); // 0 or several
            return bean(c.get(0));                                              // create or reuse it
        }                                                                       // end resolve
        public void close() throws Exception {                                  // shutdown
            for (int i = created.size() - 1; i >= 0; i--) { Object b = singletons.get(created.get(i)); for (Method m : b.getClass().getMethods()) if (m.isAnnotationPresent(preDestroy)) m.invoke(b); } // reverse order
        }                                                                       // end close
    }                                                                           // end Container

    public static void main(String[] args) throws Exception {                   // entry point
        Path root = Files.createTempDirectory("tinyspring"), src = root.resolve("src"), out = root.resolve("classes"); // a scratch project
        try {                                                                   // always clean up
            List<String> files = new ArrayList<>();                             // for javac
            for (var e : SOURCES.entrySet()) { Path f = src.resolve(e.getKey()); Files.createDirectories(f.getParent()); Files.writeString(f, e.getValue()); files.add(f.toString()); } // write sources
            List<String> javacArgs = new ArrayList<>(List.of("-d", out.toString())); javacArgs.addAll(files); // javac -d classes ...
            System.out.println("javac exit code: " + ToolProvider.getSystemJavaCompiler().run(null, null, null, javacArgs.toArray(String[]::new))); // compile
            try (URLClassLoader loader = new URLClassLoader(new java.net.URL[]{out.toUri().toURL()}); Container ctx = new Container(loader, Map.of("shop.tax-rate", "0.18"))) { // closed in reverse: context first
                ctx.scan(out, "com.shop");                                      // @ComponentScan("com.shop")
                System.out.println("scanned com.shop: " + ctx.defs.keySet());   // what became a definition
                try (var all = Files.walk(out)) { System.out.println("a naive startsWith(\"com.shop\") would also take: " + all.map(p -> out.relativize(p).toString().replace(File.separatorChar, '.')).filter(n -> n.startsWith("com.shop") && !n.startsWith("com.shop.") && n.endsWith(".class")).map(n -> n.replaceAll("\\.class$", "")).toList()); } // the prefix trap
                System.out.println("refresh:"); ctx.refresh();                  // create everything
                Object orders = ctx.bean("orderService");                       // ask for the service
                System.out.println("checkout(10000): " + orders.getClass().getMethod("checkout", long.class).invoke(orders, 10_000L)); // call it by reflection: its class didn't exist when TinySpring was compiled
                System.out.println("shutdown:");                                // the try-with-resources closes ctx now
            }                                                                   // end context
        } finally { try (var s = Files.walk(root)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } } // remove the scratch project
    }                                                                           // end main
}                                                                               // end class
```

```text
javac exit code: 0
scanned com.shop: [orderService, stripeGateway, upiGateway, orderRepository]
a naive startsWith("com.shop") would also take: [com.shopping.Coupon]
refresh:
  created upiGateway (com.shop.pay.UpiGateway)
  created stripeGateway (com.shop.pay.StripeGateway)
    orderRepository: @PostConstruct (open the pool)
  created orderRepository (com.shop.repo.OrderRepository)
  created orderService (com.shop.orders.OrderService)
checkout(10000): upi:11800, refunds via stripe, rows [order 11800]
shutdown:
    orderService: @PreDestroy
    orderRepository: @PreDestroy (close the pool)
```

Every rule from sections 5 to 12 shows up in this one run:
- **Scanning:** `Helper` (no annotation) and `com.shopping.Coupon` (outside the base package) are not beans. A package is matched as a folder, so `com.shop` never matches `com.shopping`; a naive `startsWith("com.shop")` check would, which is exactly why Spring compares whole package segments. In real Boot, the `@SpringBootApplication` class's package is the base package, so a class in a sibling package is silently skipped; the error appears later as "required a bean ... that could not be found".
- **Creation order:** the scan order (alphabetical paths) decided which tree was walked first; `orderService` waited for both gateways and the repository.
- **Candidates:** `pay` got the `@Primary` `upiGateway`; `refunds` got `stripeGateway` by name.
- **Settings:** our toy `@Value("shop.tax-rate")` (the mini container takes a bare key; real Spring needs `@Value("${shop.tax-rate}")`) converted the text `0.18` to a `double`, giving 10,000 × 1.18 = 11,800.
- **Lifecycle:** `@PostConstruct` ran before anything used the repository; shutdown ran `@PreDestroy` for `orderService` before `orderRepository`, the reverse of creation, so the service could still use the pool while stopping.

## 15. Common mistakes
> **In one line:** most Spring startup failures and odd runtime behaviour come from classes outside the scanned package, ambiguous beans, cycles, state in singletons and calls that bypass the proxy.
>
> **Picture:** a theatre where the actor waits in the wrong building, two actors answer to the same name, and someone talks to the actor instead of through the microphone.

| Mistake | What goes wrong | Fix |
|---|---|---|
| A class in a package outside the main class's package (`com.shopping` next to `com.shop`) | Not scanned; "required a bean of type ... that could not be found" | Keep the `@SpringBootApplication` class in the top-level package, or list packages in `scanBasePackages` |
| Two implementations of one interface, no tie-breaker | "required a single bean, but 2 were found" at startup | `@Primary` on the default, `@Qualifier` where a specific one is needed, or `List<T>` if all are wanted |
| Field injection everywhere | `NullPointerException` in unit tests; hidden dependencies; no `final` | Constructor injection |
| A constructor cycle, "fixed" with `allow-circular-references` | Half-built objects, ordering bugs | Extract the shared part into a third bean, or use events |
| Mutable state in a singleton (a counter, a "current user" field) | Data leaks between requests and threads | Keep singletons stateless; pass data as arguments; use request scope or thread-safe types |
| A prototype injected into a singleton | One "prototype" shared for ever | `ObjectProvider<T>`, `Provider<T>`, `@Lookup`, or a scoped proxy |
| `@Transactional` method called from the same class | No transaction of its own; `REQUIRES_NEW`, `@Async`, `@Cacheable` silently ignored | Move the method to another bean |
| `@Transactional` on a `private` or `final` method, or a `final` class | The proxy can't intercept it; silently no transaction | Make it public and non-final |
| `@Bean` method calls in a `proxyBeanMethods = false` class | A second instance (two pools) | Take dependencies as `@Bean` method parameters |
| `SHOP_TAX_RATE` to override `shop.tax-rate` | Works only as a legacy fallback: a `SHOP_TAXRATE` set elsewhere (an old CI variable) silently wins, and the name also matches `shop.tax.rate` | `SHOP_TAXRATE` (remove dashes, dots → `_`, upper-case), the documented form |
| Secrets in `application.properties` inside the jar | Leaked with the artifact and the repo | Environment variables or a secret manager; `${DB_PASSWORD}` placeholders |
| Defining your own bean "just in case" (e.g. an `ObjectMapper`) | Boot's auto-configured one backs off, along with its settings (date formats, modules) | Customise instead (`Jackson2ObjectMapperBuilderCustomizer` in Boot 3, `JsonMapperBuilderCustomizer` in Boot 4), or define it deliberately |
| Calling `new MyService()` inside another bean | That object isn't a bean: no injection, no proxy, no transactions | Inject it |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check scanning, wiring, scopes, cycles, proxies, configuration and startup output before a Spring change goes to review.
>
> **Picture:** a stage manager's last walk round before curtain-up: every actor present, cued and in costume.

- [ ] **Scanning:** the main class sits in the top-level package; every new `@Component` is in it or below it; no accidental component in a test package leaking into the app.
- [ ] **Wiring:** constructor injection with `final` fields; one constructor (or one marked `@Autowired`); no `new` for things that should be beans.
- [ ] **Candidates:** every interface with several beans has a `@Primary` or `@Qualifier` at each use; qualifier names match bean names (method name for `@Bean`, decapitalised class name otherwise, `URLShortener` stays as it is).
- [ ] **Cycles:** none; `spring.main.allow-circular-references` not set.
- [ ] **Scopes:** singletons are stateless or thread-safe; prototypes reached through a provider; request/session beans through a scoped proxy.
- [ ] **Proxies:** `@Transactional`/`@Async`/`@Cacheable` methods are public, non-final, and called from another bean.
- [ ] **Lifecycle:** resources opened in `@PostConstruct` (or a `@Bean(destroyMethod)`) are closed in `@PreDestroy`; nothing heavy in constructors that tests must run.
- [ ] **Configuration:** every `@Value` has a sensible default or is meant to fail fast; typed groups use `@ConfigurationProperties`; environment-variable names follow relaxed binding; no secrets in the jar.
- [ ] **Profiles:** `dev`/`test`/`prod` differences are in profile files, not in `if` statements; tests run with an explicit profile.
- [ ] **Auto-configuration:** you know which defaults you replaced; `--debug` report checked after adding a starter.
- [ ] **Startup:** the app starts with no warnings; the startup time and the number of beans are reasonable.

## 17. Interview questions with answers
> **In one line:** Spring core questions check that you know what the container does at startup and can explain the classic failures.
>
> **Picture:** being asked to explain how the theatre runs, not just to act in the play.

1. **What is IoC, and what is DI?** Inversion of control: the framework creates objects and calls your code, instead of your code driving everything. Dependency injection is the main way Spring does it: an object receives its dependencies (constructor, setter or field) instead of creating them, so they can be swapped (fakes in tests, other implementations in production).
2. **What is a Spring bean?** An object created and managed by the Spring container, from a bean definition (a component class found by scanning, or a `@Bean` method), with a scope and a lifecycle.
3. **`BeanFactory` vs `ApplicationContext`?** `BeanFactory` is the basic container (definitions, creation, injection, lazy by default). `ApplicationContext` extends it with eager singletons, events, internationalisation, resource loading, environment and profiles, and automatic registration of post-processors. Applications use an `ApplicationContext`.
4. **Why prefer constructor injection?** Required dependencies are explicit and can't be forgotten, fields can be `final`, the object is never half-built, tests need no container, cycles fail fast, and a long parameter list reveals a class doing too much.
5. **What does `@SpringBootApplication` do?** It combines `@SpringBootConfiguration` (a `@Configuration`), `@EnableAutoConfiguration` (load Boot's conditional configurations) and `@ComponentScan` (scan this class's package and subpackages).
6. **`@Component` vs `@Service` vs `@Repository` vs `@Controller`?** All register a bean. `@Repository` also translates persistence exceptions into Spring's `DataAccessException`; `@Controller` marks a web controller for Spring MVC (Day 10); `@Service` only documents intent.
7. **`@Component` vs `@Bean`?** `@Component` goes on your own class and is found by scanning. `@Bean` goes on a method in a `@Configuration` class and registers its return value; use it for third-party classes or creation logic.
8. **What happens when two beans match an injection point?** Startup fails with `NoUniqueBeanDefinitionException`, unless a qualifier narrows it, one is `@Primary`, or the parameter name matches a bean name (needs `-parameters`). A `List<T>` or `Map<String, T>` parameter receives all of them.
9. **What are the bean scopes, and the default?** Singleton (default, one per container), prototype (new per request to the container), and in web apps request, session and application. Prototype beans aren't destroyed by the container.
10. **Explain the bean lifecycle.** Instantiate → inject → aware callbacks → `postProcessBeforeInitialization` (`@PostConstruct`) → `afterPropertiesSet`/init method → `postProcessAfterInitialization` (proxies) → in use → on close `@PreDestroy`, `destroy()`, destroy method, in reverse creation order.
11. **How does Spring handle circular dependencies?** Constructor cycles always fail (`BeanCurrentlyInCreationException`). Field/setter cycles used to be resolved with early references; since Spring Boot 2.6 they fail unless `spring.main.allow-circular-references=true`. The right fix is a design change.
12. **Why doesn't `@Transactional` work when I call the method from the same class?** Spring adds transactions through a proxy around the bean. A call on `this` goes straight to the object and skips the proxy, so no transaction is started for that call.
13. **What does `proxyBeanMethods` mean?** With `true` (the default for `@Configuration`), Spring subclasses the configuration class so that calling one `@Bean` method from another returns the existing singleton. With `false` (used by Boot's auto-configurations), the call just runs the method, so dependencies should be method parameters.
14. **How does auto-configuration work?** Boot lists auto-configuration classes in `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. After your configuration is processed, each is applied only if its conditions pass (`@ConditionalOnClass`, `@ConditionalOnMissingBean`, `@ConditionalOnProperty`...). Defining your own bean makes the default back off. `--debug` shows the report.
15. **What's a starter?** A dependency (mostly just a POM) that brings a consistent set of libraries for one purpose, e.g. `spring-boot-starter-web` = Spring MVC + embedded Tomcat + Jackson + logging + auto-configuration, with versions managed by Boot's BOM.
16. **In what order does Boot read configuration?** Simplified, highest first: command-line arguments, Java system properties, OS environment variables, profile-specific `application-{profile}.properties`, then `application.properties`; files outside the jar beat those inside.

## 18. Scenario-based questions
> **In one line:** startup failures and strange behaviour you'll meet with a Spring app, and the first thing to check.
>
> **Picture:** the stage manager's notebook of things that went wrong on opening nights.

1. **After a refactor, startup fails with "Parameter 0 of constructor in OrderService required a bean of type PaymentGateway that could not be found".** Either no class implements it as a bean (annotation missing, or a `@Profile`/condition excluded it) or the class moved outside the scanned packages. Check the package against the main class's package, and the conditions report with `--debug`.
2. **Adding a second payment provider breaks startup with "required a single bean, but 2 were found".** Decide the default and mark it `@Primary`, and use `@Qualifier("razorpayGateway")` where the other is needed. If code should pick at runtime (per customer), inject `Map<String, PaymentGateway>` and choose by key.
3. **Users occasionally see another user's cart total.** A singleton holds per-user state in a field (or a prototype was injected into a singleton). Make the service stateless and keep per-user data in the request, the session or the database.
4. **A method annotated `@Transactional(propagation = REQUIRES_NEW)` doesn't commit separately when called from `placeOrder` in the same class.** Self-invocation bypasses the proxy. Move the method to a separate bean (e.g. `AuditService`) and inject it.
5. **In production the app connects to the dev database.** The active profile wasn't set (`SPRING_PROFILES_ACTIVE=prod`), or an environment variable had the wrong relaxed name (`SPRING_DATASOURCE_URL` is right; check for typos), so the value from `application.properties` was used. Print the active profiles at startup and avoid real URLs in the default file.
6. **After defining your own `ObjectMapper` bean to add one module, dates in every API response change format.** Boot's auto-configured mapper backed off, and with it all of `spring.jackson.*` settings. Use a customizer bean instead (`Jackson2ObjectMapperBuilderCustomizer` in Boot 3, `JsonMapperBuilderCustomizer` in Boot 4, where the auto-configured bean is a Jackson 3 `JsonMapper`), so Boot's mapper is kept and extended.
7. **The app starts, but a `@Component` you just wrote never runs its `@PostConstruct` code.** Clue: no log line from it, and `/actuator/beans` (or a debugger) doesn't list it. Check the package: the class must be in or below the package of the `@SpringBootApplication` class. Fix: move it, or add `@ComponentScan`/`@Import` deliberately. Prevent: keep one root package for the whole app.
8. **Startup takes 90 seconds and the team blames Spring.** Clue: the log shows long gaps between "Starting" and "Started". Measure first: run with `--debug` or enable `BufferingApplicationStartup` and read `/actuator/startup` to see which beans are slow. The usual culprits are beans that call remote services or load big files in their constructor or `@PostConstruct`. Fix: move the work to `ApplicationReadyEvent` or make it lazy. Prevent: constructors only assign fields.
9. **A `@Value("${payment.timeout}")` field is `null` in a unit test but fine in the running app.** The test creates the object with `new`, so Spring never injected anything. Fix: use constructor injection with a parameter, and pass the value in the test. Prevent: avoid field injection; constructors make dependencies visible and testable.
10. **Two beans both named `orderClient` exist and startup fails with "bean could not be registered, a bean with that name has already been defined".** Two `@Bean` methods (or a `@Component` and a `@Bean`) have the same name in different configuration classes. Boot disables bean-definition overriding by default. Fix: rename one (`@Bean("partnerOrderClient")`). Don't just set `spring.main.allow-bean-definition-overriding=true`: it hides real mistakes.
11. **A strategy map `Map<String, DiscountRule>` is empty in production but full locally.** The rule classes are annotated `@Profile("dev")` or `@ConditionalOnProperty` that is only set in the local file. Check the conditions report (`--debug`, "Negative matches"). Fix the condition or set the property in every environment. Prevent: an integration test that asserts the map size.
12. **After adding a library, startup fails with "APPLICATION FAILED TO START ... Consider defining a bean of type ..." for a class from that library.** The library expects you to provide a bean, or its auto-configuration is conditional on a property or class you don't have. Read the library's docs for the required bean or property, and run with `--debug` to see why its auto-configuration didn't match. Fix: add the bean or property. Prevent: pin library versions with the Boot BOM.

## 19. Practice tasks
> **In one line:** the practice set turns today's container rules into ten verified Java exercises; the extensions below grow the tiny container.
>
> **Picture:** apprentice stagehands rehearsing each cue on its own before the full dress rehearsal.

The [Day 9 practice set](day-09-practice-problems.md) has 10 problems with tested solutions: default bean names, creation order with missing beans and cycles, choosing among candidates, counting instances per scope, resolving `${...}` placeholders, relaxed environment-variable names, evaluating auto-configuration conditions, lifecycle init and destroy order, `@Bean` methods with and without the proxy, and component-scan package matching.

Extensions you can run with only the JDK:
1. Add `@Lazy` to section 14's container: a lazy singleton is created on first `bean(...)` call, not in `refresh()`. Print the creation log to prove it.
2. Add `List<T>` and `Map<String, T>` injection to section 14's container (all candidates, in registration order).
3. Add a `BeanPostProcessor` interface to the container, and write one that wraps every bean whose class has an `@Timed` method in a JDK proxy printing the call's duration.
4. Make `scan` read jars too: open each jar on a class path with `java.util.jar.JarFile` and apply the same package rule to its entries.

## 20. Quick revision
> **In one line:** the container scans components, builds definitions, creates singletons depth-first with constructor injection, breaks ties with primary and qualifiers, runs lifecycle callbacks and proxies, and Boot adds conditional defaults and layered configuration.
>
> **Picture:** the one-page summary card you read on the bus before the interview.

- **IoC/DI:** objects receive dependencies; the container (or your `main`) does the wiring.
- **Beans:** `@Component` family found by scanning the main class's package and below; `@Bean` methods in `@Configuration` classes; default name = decapitalised class name or the method name.
- **Injection:** constructor (preferred, `final`), setter (optional), field (avoid); one constructor needs no `@Autowired`.
- **Choosing:** by type → qualifier → primary → parameter name; `List<T>` takes all; otherwise "not found" or "2 were found".
- **Scopes:** singleton (default, shared, must be stateless), prototype (new each time, not destroyed), request/session (scoped proxies).
- **Cycles:** constructor cycles always fail; field cycles fail since Boot 2.6; fix the design.
- **Lifecycle:** construct → inject → `@PostConstruct` → proxies → use → `@PreDestroy` in reverse order.
- **Proxies:** add transactions etc.; self-invocation, `private` and `final` methods bypass them.
- **Configuration:** command line > system properties > env vars (relaxed: `SHOP_TAXRATE`) > profile file > `application.properties`; `${key:default}`; `@ConfigurationProperties` for groups.
- **Boot:** starters bring libraries; auto-configurations apply when their conditions pass and back off when you define your own bean; `--debug` explains why.

---

**Next:** [Day 9 practice problems](day-09-practice-problems.md), then [Day 10: the Spring MVC request flow](day-10-spring-mvc-flow.md).

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit labelled the toy container's bare-key `@Value("shop.tax-rate")` (real Spring needs `${...}`) and adds the rules Spring uses to choose one bean when several match.
>
> **Picture:** a receptionist with three plumbers on file: she sends the one you named, else the one marked "preferred", else the one whose name matches your note, else she phones you to ask.

**Fixed in this audit:** section 14's summary said `@Value("shop.tax-rate")` converted the setting. That is the note's own mini container; in Spring a bare string is injected literally, and the placeholder form `@Value("${shop.tax-rate}")` reads the property (with `:default` after a colon).

**More corners:**
- **`@Value` without `${}`** injects the literal text: `@Value("shop.tax-rate") String s` gives the string `"shop.tax-rate"` and a `double` parameter fails at startup with a conversion error.
- **`#{...}` is SpEL, `${...}` is a property placeholder**; `#{${shop.rate} * 100}` combines them (placeholder resolved first).
- **`@Fallback` (Spring Framework 6.2+)** marks a bean to use only when no other candidate exists, the opposite of `@Primary`.
- **Injecting `List<PaymentGateway>`** gets every matching bean, ordered by `@Order`/`Ordered`; `Map<String, PaymentGateway>` keys them by bean name. Neither fails when there are several.
- **`ObjectProvider<T>`** lets you ask lazily (`getIfAvailable()`, `getIfUnique()`), which avoids startup failures for optional beans.
- **Bean names:** `@Component` on `PaymentService` gives `paymentService`; a class starting with two capitals keeps its name (`URLParser` stays `URLParser`, per `Introspector.decapitalize`); `@Bean` methods use the method name.
- **Circular constructor dependencies** fail at startup (`BeanCurrentlyInCreationException`), and since Spring Boot 2.6 even field/setter cycles are refused unless `spring.main.allow-circular-references=true`.

**Internals, run on JDK 21:** a simplified model of how Spring picks one bean for an injection point with three `PaymentGateway` beans: `razorpayGateway` (`@Primary`), `stripeGateway` and `upiGateway` (`@Qualifier("upi")`).

```java
import java.util.*;                                                             // List, Set

public class PickOneBean {                                                      // simplified autowire-candidate resolution
    record Bean(String name, boolean primary, String qualifier) {}              // a candidate bean of the requested type
    static String choose(List<Bean> beans, String qualifier, String paramName) { // qualifier on the injection point, parameter name
        List<Bean> c = new ArrayList<>(beans);                                  // step 1: all beans of the type
        if (qualifier != null) c.removeIf(b -> !qualifier.equals(b.qualifier()) && !qualifier.equals(b.name())); // step 2: @Qualifier filters (a bean name also qualifies)
        if (c.isEmpty()) return "NoSuchBeanDefinitionException";                 // nothing left
        if (c.size() == 1) return c.get(0).name() + " (only candidate)";        // unique
        List<Bean> p = c.stream().filter(Bean::primary).toList();               // step 3: @Primary
        if (p.size() == 1) return p.get(0).name() + " (@Primary)";              // one primary wins
        for (Bean b : c) if (b.name().equals(paramName)) return b.name() + " (parameter name)"; // step 4: name fallback
        return "NoUniqueBeanDefinitionException";                               // still ambiguous
    }
    public static void main(String[] args) {                                    // entry point
        List<Bean> all = List.of(new Bean("razorpayGateway", true, null),       // marked @Primary
                                 new Bean("stripeGateway", false, null),        // plain
                                 new Bean("upiGateway", false, "upi"));         // @Qualifier("upi")
        String[][] points = {{null, "gateway"}, {"upi", "gateway"}, {"stripeGateway", "gateway"}, {"card", "gateway"}}; // injection points
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Injection point | Candidates after @Qualifier | Chosen |"); // header
        System.out.println("|---|---|---|");                                   // separator
        for (String[] pt : points) {                                            // each injection point
            long n = all.stream().filter(b -> pt[0] == null || pt[0].equals(b.qualifier()) || pt[0].equals(b.name())).count(); // candidates left
            String label = pt[0] == null ? "PaymentGateway gateway" : "@Qualifier(\"" + pt[0] + "\") PaymentGateway gateway"; // how it looks in code
            System.out.println("| " + label + " | " + n + " | " + choose(all, pt[0], pt[1]) + " |"); // one row
        }
        List<Bean> noPrimary = List.of(new Bean("stripeGateway", false, null), new Bean("upiGateway", false, "upi")); // remove the primary bean
        System.out.println("no @Primary, param 'upiGateway': " + choose(noPrimary, null, "upiGateway")); // name fallback
        System.out.println("no @Primary, param 'gateway': " + choose(noPrimary, null, "gateway")); // ambiguous
    }
}
```

```text
== DR1
| Injection point | Candidates after @Qualifier | Chosen |
|---|---|---|
| PaymentGateway gateway | 3 | razorpayGateway (@Primary) |
| @Qualifier("upi") PaymentGateway gateway | 1 | upiGateway (only candidate) |
| @Qualifier("stripeGateway") PaymentGateway gateway | 1 | stripeGateway (only candidate) |
| @Qualifier("card") PaymentGateway gateway | 0 | NoSuchBeanDefinitionException |
no @Primary, param 'upiGateway': upiGateway (parameter name)
no @Primary, param 'gateway': NoUniqueBeanDefinitionException
```

**Dry run 4: which gateway each injection point gets** (copied from the output above)

| Injection point | Candidates after @Qualifier | Chosen |
|---|---|---|
| PaymentGateway gateway | 3 | razorpayGateway (@Primary) |
| @Qualifier("upi") PaymentGateway gateway | 1 | upiGateway (only candidate) |
| @Qualifier("stripeGateway") PaymentGateway gateway | 1 | stripeGateway (only candidate) |
| @Qualifier("card") PaymentGateway gateway | 0 | NoSuchBeanDefinitionException |

Reading it: a qualifier narrows first, so `@Primary` never overrides an explicit `@Qualifier`. Without one, the primary bean wins. Only when neither decides does Spring try the parameter name (which needs `-parameters` at compile time; Spring Boot's build plugins set it). The real resolver has more steps (`@Fallback`, `@Priority`, generics), but this order explains nearly every "expected single matching bean but found 2" error.

**More scenarios:**
13. **After adding a second `PaymentGateway`, startup fails with "expected single matching bean but found 2".** Mark the default one `@Primary`, or put `@Qualifier` on the injection points that need a specific one; inject `List<PaymentGateway>` where all are wanted.
14. **`@Value("app.mode") String mode` always equals "app.mode".** The placeholder syntax is missing. Use `@Value("${app.mode}")`, or better a `@ConfigurationProperties` record.
