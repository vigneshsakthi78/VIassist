# Backend Day 12: Beans, Scopes, Lifecycle and Proxies (what the Spring container really does with your classes)

**Goal:**
- Declare beans the right way (`@Component` and friends vs `@Bean` methods) and predict every bean's **name**.
- Recite the **bean lifecycle** in order, from constructor to `@PreDestroy`, and know where each callback and each proxy comes from.
- Choose the right **scope** (singleton, prototype, request, session) and avoid the "prototype inside a singleton" trap.
- Predict which bean Spring injects when several match: `@Primary`, `@Fallback`, `@Qualifier`, parameter names and `@Priority`, in the exact order Spring checks them.
- Explain **circular dependencies**: why constructor cycles always fail, how the three singleton caches resolve field cycles, and why Boot refuses them by default.
- Build **JDK and class-based (CGLIB-style) proxies by hand**, and use them to explain the self-invocation trap, `final` methods, and why `@Configuration` classes are proxied.

**How this was verified, honestly:**
- **Spring is not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework` starts with `// not run: Spring isn't installed`.
- The rules were checked against the Spring Framework source code on GitHub (`DefaultListableBeanFactory`, `DefaultSingletonBeanRegistry`, `AbstractAutowireCapableBeanFactory`, read on 4 Dec 2026) and the Spring Framework 6/7 and Spring Boot 3/4 reference documentation.
- What *was* run with JDK 21: plain-Java simulations of each mechanism (bean names, the lifecycle, scopes, candidate selection, the three-cache cycle resolution, post-processors, shutdown order) and two real proxies: one made with `java.lang.reflect.Proxy`, and one made by generating a subclass's source code at runtime and compiling it with `javax.tools`, which is what CGLIB does at the bytecode level.
- The selection and lifecycle rules are cross-checked against independent Python versions in the practice set.

---

## 1. Simple explanation
> **In one line:** a bean is just an object that Spring creates, wires, possibly wraps in a proxy, hands out, and finally destroys; today is about each of those steps.
>
> **Picture:** a theatre's stage manager: every actor (bean) is hired once (singleton) or per show (prototype), gets their props (dependencies) before going on stage, may get a stand-in who speaks for them (a proxy), and is sent home in reverse order at the end of the night.

On Day 9 you built a tiny DI container: find classes, call constructors, pass dependencies. Spring's container does the same, plus four things that cause most real-world surprises:
- **Lifecycle callbacks:** code that runs after injection (`@PostConstruct`) and before shutdown (`@PreDestroy`).
- **Scopes:** whether you get the same object every time or a new one.
- **Choosing between candidates:** what happens when two beans fit one constructor parameter.
- **Proxies:** the object you receive is often *not* your class but a generated wrapper that adds transactions, caching, security or async behaviour around your methods. If you understand proxies, you understand why `@Transactional` "sometimes doesn't work".

## 2. Key definitions
> **In one line:** these are the container's moving parts; each name maps to a real interface or class in Spring.
>
> **Picture:** the stage manager's vocabulary: cast list, call sheet, understudy, stage door.

| Term | Meaning |
|---|---|
| **Bean** | An object created and managed by the Spring container |
| **Bean definition** | The recipe for a bean: its class or factory method, scope, dependencies, init and destroy methods, `primary`/`fallback` flags. Spring reads all definitions first and creates beans afterwards |
| **`BeanFactory` / `ApplicationContext`** | The container. `ApplicationContext` is the full version (events, messages, resources, auto-registered post-processors) that every Boot app uses |
| **Scope** | How many instances exist: `singleton` (one per container, the default), `prototype` (a new one per request to the container), `request`, `session`, `application` (web only) |
| **Lifecycle callback** | A method Spring calls at a fixed moment: after injection (`@PostConstruct`, `afterPropertiesSet`, `initMethod`) or at shutdown (`@PreDestroy`, `destroy`, `destroyMethod`) |
| **`BeanFactoryPostProcessor`** | Runs once, **before** any normal bean is created, and may change bean definitions (example: resolving `${...}` placeholders) |
| **`BeanPostProcessor` (BPP)** | Runs around the initialization of **every** bean and may replace it, usually with a proxy. `@Autowired`, `@PostConstruct`, `@Transactional`, `@Async` and AOP all work through BPPs |
| **Proxy** | A generated object that implements the same interface (JDK proxy) or extends the same class (CGLIB proxy) and runs extra code before and after calling the real bean |
| **AOP** | Aspect-oriented programming: adding behaviour (an *aspect*, such as logging or transactions) to many methods without editing them; Spring implements it with proxies |
| **Autowire candidate** | A bean whose type fits an injection point; if several fit, Spring narrows them down with qualifiers, `@Primary`, `@Fallback`, names and `@Priority` |
| **Circular dependency** | A needs B and B needs A (directly or through a longer loop) |

## 3. Declaring beans: stereotypes, `@Bean` methods and bean names
> **In one line:** annotate your own classes with `@Component` (or `@Service`, `@Repository`, `@Controller`) and write `@Bean` methods for objects you can't annotate or need to build with code; each bean gets a name from its class or method.
>
> **Picture:** actors who walk in with their own CV (annotated classes) vs actors the casting director hires by phone with specific instructions (`@Bean` methods).

```java
// not run: Spring isn't installed
package com.shop;                                                               // below the main class's package, so it's scanned

import org.springframework.context.annotation.*;                                // @Configuration, @Bean, @Primary
import org.springframework.stereotype.*;                                         // @Service, @Repository
import java.time.Clock;                                                         // a JDK class we can't annotate

@Repository                                                                     // a bean + database exception translation
class OrderRepository { }                                                       // bean name: "orderRepository"

@Service                                                                        // a bean; @Service is @Component with a clearer meaning
class OrderService {                                                            // bean name: "orderService"
    private final OrderRepository repo;                                         // a required dependency
    private final Clock clock;                                                  // supplied by the @Bean method below
    OrderService(OrderRepository repo, Clock clock) {                           // one constructor: @Autowired isn't needed
        this.repo = repo;                                                       // store the repository
        this.clock = clock;                                                     // store the clock
    }                                                                           // end constructor
}                                                                               // end class

@Configuration                                                                  // a class of @Bean factory methods (proxied: section 11)
class TimeConfig {                                                              // its own bean name: "timeConfig"
    @Bean                                                                       // the method's return value becomes a bean
    Clock clock() {                                                             // bean name: the method name, "clock"
        return Clock.systemUTC();                                               // any code you like can build it
    }                                                                           // end clock
    @Bean(name = "shopZoneClock", destroyMethod = "")                           // an explicit name; "" turns off the inferred close()/shutdown() call
    Clock zoneClock() {                                                         // a second Clock bean: injecting Clock is now ambiguous (section 6)
        return Clock.system(java.time.ZoneId.of("Asia/Kolkata"));               // a different time zone
    }                                                                           // end zoneClock
}                                                                               // end class
```

**Which one to use:**

| Use | When |
|---|---|
| `@Component` / `@Service` / `@Repository` / `@Controller` / `@RestController` | Your own classes. `@Repository` also turns database exceptions into Spring's `DataAccessException` family; `@RestController` = `@Controller` + `@ResponseBody` |
| `@Bean` method in a `@Configuration` class | Classes from libraries (`Clock`, `ObjectMapper`, an HTTP client), objects built with code or conditions, or several beans of one type with different settings |
| `@Import(SomeConfig.class)` | Bringing in a configuration class that isn't scanned (libraries, tests) |

**Bean names, exactly:** a scanned class gets its simple name with the first letter lower-cased, **unless the first two letters are both capitals**, in which case the name stays as it is (Spring uses `java.beans.Introspector.decapitalize`). A nested class keeps its outer class's name with a dot. A `@Bean` method's bean is named after the method. Boot refuses two beans with the same name (`BeanDefinitionOverrideException`, because `spring.main.allow-bean-definition-overriding` is `false`).

The same naming rule, run with the JDK's own `Introspector`:

```java
import java.beans.Introspector;                                                 // the JDK class Spring calls
import java.util.List;                                                          // sample class names

public class BeanNames {                                                        // AnnotationBeanNameGenerator's default rule
    static String shortName(String className) {                                 // like Spring's ClassUtils.getShortName
        String s = className.substring(className.lastIndexOf('.') + 1);         // drop the package
        return s.replace('$', '.');                                             // a nested class: Outer$Inner -> Outer.Inner
    }                                                                           // end shortName
    static String beanName(String className) {                                  // the name a scanned class gets
        return Introspector.decapitalize(shortName(className));                 // first letter lower-case, unless two capitals start it
    }                                                                           // end beanName
    public static void main(String[] args) {                                    // entry point
        for (String c : List.of("com.shop.OrderService", "com.shop.URLShortener", "com.shop.XRayScanner", "com.shop.Id", "com.shop.A", "com.shop.Config$Clocks")) // tricky class names
            System.out.printf("%-24s -> %s%n", c, beanName(c));                 // class name -> bean name
    }                                                                           // end main
}                                                                               // end class
```

```text
com.shop.OrderService    -> orderService
com.shop.URLShortener    -> URLShortener
com.shop.XRayScanner     -> XRayScanner
com.shop.Id              -> id
com.shop.A               -> a
com.shop.Config$Clocks   -> config.Clocks
```

`URLShortener` stays `URLShortener`, so `@Qualifier("urlShortener")` finds nothing. If you rely on a name, write it: `@Component("urlShortener")`.

## 4. The bean lifecycle, step by step
> **In one line:** construct → inject → "aware" callbacks → post-processors before init (`@PostConstruct`) → `afterPropertiesSet` → init method → post-processors after init (proxies are made here) → in use → `@PreDestroy` → `destroy` → destroy method.
>
> **Picture:** an actor's evening: arrive (constructor), collect props (injection), learn the role's name and the theatre (aware), warm up (init callbacks), get a microphone taped on (the proxy), perform, then take off the microphone and go home (destroy callbacks).

What you write in a real application (each callback style shown once; in practice pick one, usually the annotations):

```java
// not run: Spring isn't installed
import jakarta.annotation.PostConstruct;                                         // from jakarta.annotation-api (in every Boot starter)
import jakarta.annotation.PreDestroy;                                            // the matching shutdown callback
import org.springframework.beans.factory.*;                                     // InitializingBean, DisposableBean, BeanNameAware
import org.springframework.stereotype.Service;                                  // the stereotype

@Service                                                                        // a singleton bean
class PriceCache implements BeanNameAware, InitializingBean, DisposableBean {   // all three callback styles at once
    private final PriceClient client;                                           // constructor-injected
    PriceCache(PriceClient client) { this.client = client; }                    // 1. constructor: dependencies arrive here
    public void setBeanName(String name) { }                                    // 3. aware callback: the bean learns its name
    @PostConstruct void warmUp() { client.loadAll(); }                          // 4. after injection: safe to use dependencies
    public void afterPropertiesSet() { }                                        // 5. the interface version (ties code to Spring)
    @PreDestroy void flush() { }                                                // 8. at shutdown, first
    public void destroy() { }                                                   // 9. at shutdown, the interface version
}                                                                               // end class
```

**Why not do the work in the constructor?** With constructor injection the dependencies are already there, so simple setup *can* go in the constructor. Use `@PostConstruct` when the work needs field- or setter-injected values or an aware callback's result, none of which exist yet inside the constructor. Know its limit: `@PostConstruct` runs on the **raw object, before any proxy exists** (step 7 comes later), so calling your own `@Transactional` or `@Cacheable` method from it gets no transaction and no cache. Heavy start-up work that needs proxies or other beans' full behaviour (a cache warm-up inside a transaction) belongs in an `ApplicationRunner` or an `ApplicationReadyEvent` listener, which run after the whole context is ready.

A simulation of the exact order, with the same names Spring uses. The container calls each step for each bean, a post-processor wraps one bean in a proxy, and shutdown runs in reverse creation order:

```java
import java.lang.annotation.*;                                                  // our stand-in annotations
import java.lang.reflect.*;                                                     // reflection and proxies
import java.util.*;                                                             // lists and maps

public class Lifecycle {                                                        // the order Spring follows for one bean
    @Retention(RetentionPolicy.RUNTIME) @interface PostConstruct {}             // stand-in for jakarta.annotation.PostConstruct
    @Retention(RetentionPolicy.RUNTIME) @interface PreDestroy {}                // stand-in for jakarta.annotation.PreDestroy
    interface BeanNameAware { void setBeanName(String n); }                     // Spring's aware callback
    interface InitializingBean { void afterPropertiesSet(); }                   // Spring's init interface
    interface DisposableBean { void destroy(); }                                // Spring's destroy interface
    interface Repo { String find(); }                                           // a dependency
    interface Prices { String price(String sku); }                              // the bean's interface (so a JDK proxy can wrap it)

    static void log(String s) { System.out.println(s); }                        // one line per step

    static class PriceRepo implements Repo {                                    // a simple bean
        PriceRepo() { log("priceRepo:  1. constructor"); }                      // created first (the other bean needs it)
        public String find() { return "42.00"; }                                // the data
        @PreDestroy void close() { log("priceRepo:  8. @PreDestroy"); }         // destroyed last
    }                                                                           // end PriceRepo

    static class PriceService implements Prices, BeanNameAware, InitializingBean, DisposableBean { // every callback style
        final Repo repo; String name; boolean warm;                             // state set by the steps below
        PriceService(Repo repo) { this.repo = repo; log("priceService: 1. constructor(repo)"); } // constructor injection
        public void setBeanName(String n) { name = n; log("priceService: 3. setBeanName(" + n + ")"); } // aware
        @PostConstruct void warmUp() { warm = true; log("priceService: 4. @PostConstruct (repo says " + repo.find() + ")"); } // dependencies are usable
        public void afterPropertiesSet() { log("priceService: 5. afterPropertiesSet"); } // the interface style
        void customInit() { log("priceService: 6. initMethod"); }               // @Bean(initMethod = "customInit")
        public String price(String sku) { return sku + "=" + repo.find(); }     // business method
        @PreDestroy void flush() { log("priceService: 8. @PreDestroy"); }       // shutdown, first
        public void destroy() { log("priceService: 9. destroy()"); }            // shutdown, the interface style
        void customDestroy() { log("priceService: 10. destroyMethod"); }        // @Bean(destroyMethod = "customDestroy")
    }                                                                           // end PriceService

    static void callAnnotated(Object bean, Class<? extends Annotation> a) throws Exception { // what CommonAnnotationBeanPostProcessor does
        for (Method m : bean.getClass().getDeclaredMethods())                   // look at every method
            if (m.isAnnotationPresent(a)) { m.setAccessible(true); m.invoke(bean); } // call the annotated ones
    }                                                                           // end callAnnotated

    static Object initialize(String name, Object bean, String initMethod) throws Exception { // initializeBean(), simplified
        if (bean instanceof BeanNameAware b) b.setBeanName(name);               // 3. aware methods
        callAnnotated(bean, PostConstruct.class);                               // 4. a BPP's "before init": @PostConstruct
        if (bean instanceof InitializingBean b) b.afterPropertiesSet();         // 5. the interface
        if (initMethod != null) bean.getClass().getDeclaredMethod(initMethod).invoke(bean); // 6. the custom init method
        if (bean instanceof Prices target) {                                    // 7. a BPP's "after init": wrap in a proxy
            log(name + ": 7. postProcessAfterInitialization -> proxy");         // the auto-proxy creator's moment
            return Proxy.newProxyInstance(Prices.class.getClassLoader(), new Class<?>[]{Prices.class}, // a JDK proxy
                (p, m, args) -> { log("  [proxy] before " + m.getName()); Object r = m.invoke(target, args); log("  [proxy] after " + m.getName()); return r; }); // around advice
        }                                                                       // end wrap
        return bean;                                                            // other beans are returned as they are
    }                                                                           // end initialize

    public static void main(String[] args) throws Exception {                   // entry point
        List<Object> created = new ArrayList<>();                               // creation order, for shutdown
        log("-- startup --");                                                   // phase marker
        PriceRepo repo = new PriceRepo();                                       // 1. the dependency is created first
        Object repoBean = initialize("priceRepo", repo, null);                  // its own lifecycle (no callbacks to print)
        created.add(repo);                                                      // remember the raw object
        PriceService raw = new PriceService(repo);                              // 1. constructor
        log("priceService: 2. populate fields/setters (none here)");            // 2. field and setter injection
        Prices bean = (Prices) initialize("priceService", raw, "customInit");   // 3-7
        created.add(raw);                                                       // remember the raw object
        log("-- in use: the context hands out the proxy, class " + (bean instanceof PriceService ? "PriceService" : "a JDK proxy") + " --"); // what gets injected
        log(bean.price("sku-1"));                                               // a call goes through the proxy
        log("-- shutdown: reverse creation order --");                          // phase marker
        Collections.reverse(created);                                           // the last created is destroyed first
        for (Object b : created) {                                              // each bean
            callAnnotated(b, PreDestroy.class);                                 // @PreDestroy
            if (b instanceof DisposableBean d) d.destroy();                     // destroy()
            if (b instanceof PriceService s) s.customDestroy();                 // destroyMethod
        }                                                                       // end loop
        if (repoBean != repo) throw new AssertionError();                       // the repository wasn't proxied
    }                                                                           // end main
}                                                                               // end class
```

```text
-- startup --
priceRepo:  1. constructor
priceService: 1. constructor(repo)
priceService: 2. populate fields/setters (none here)
priceService: 3. setBeanName(priceService)
priceService: 4. @PostConstruct (repo says 42.00)
priceService: 5. afterPropertiesSet
priceService: 6. initMethod
priceService: 7. postProcessAfterInitialization -> proxy
-- in use: the context hands out the proxy, class a JDK proxy --
  [proxy] before price
  [proxy] after price
sku-1=42.00
-- shutdown: reverse creation order --
priceService: 8. @PreDestroy
priceService: 9. destroy()
priceService: 10. destroyMethod
priceRepo:  8. @PreDestroy
```

**Dry run 1: what `priceService` looks like after each step**

| Step | Who calls it | `repo` | `name` | `warm` | What other beans receive |
|---|---|---|---|---|---|
| 1. constructor | the factory, with `priceRepo` already created | set | null | false | nothing yet |
| 2. populate | `AutowiredAnnotationBeanPostProcessor` (fields, setters) | set | null | false | nothing yet |
| 3. `setBeanName` | `invokeAwareMethods` | set | `priceService` | false | nothing yet |
| 4. `@PostConstruct` | `CommonAnnotationBeanPostProcessor`, before init | set | `priceService` | **true** | nothing yet |
| 5. `afterPropertiesSet` | `invokeInitMethods` | set | `priceService` | true | nothing yet |
| 6. init method | `invokeInitMethods` | set | `priceService` | true | nothing yet |
| 7. after init | e.g. the auto-proxy creator (`@Transactional`, `@Async`, aspects) | set | `priceService` | true | **the proxy**, not the raw object |
| 8–10. shutdown | `context.close()` (Boot registers a JVM shutdown hook) | set | `priceService` | true | — |

Facts behind the table (from `AbstractAutowireCapableBeanFactory.initializeBean`):
- The aware methods called directly are `BeanNameAware`, `BeanClassLoaderAware` and `BeanFactoryAware`, in that order. `ApplicationContextAware` and `EnvironmentAware` are called by a post-processor during the "before init" phase, just before `@PostConstruct`.
- A post-processor can return a **different object**. From step 7 on, the container stores and injects that object; your class never knows.
- **Prototype beans get no destroy callbacks.** The container hands them out and forgets them.
- A `@Bean` method's bean with a public `close()` or `shutdown()` method gets it called at shutdown automatically (the destroy method is "inferred"); write `@Bean(destroyMethod = "")` to stop that.
- Shutdown destroys a bean **before** the beans it depends on, so `@PreDestroy` can still use its dependencies.

## 5. Scopes: one instance, or many?
> **In one line:** singletons are created once per container and shared by everyone; prototypes are created on every request to the container; request and session beans live for one HTTP request or user session and are reached through a proxy.
>
> **Picture:** the theatre owns one stage (singleton), hands each audience member a new programme (prototype), and gives each show its own ticket stub (request scope) that the usher looks up for whoever is in front of them.

| Scope | Instances | Destroy callbacks | Typical use |
|---|---|---|---|
| `singleton` (default) | One per container (not per JVM: two contexts have two) | Yes | Services, repositories, controllers, clients: anything stateless |
| `prototype` | A new one each time it's injected or requested with `getBean` | **No** | Stateful helpers, builders |
| `request` | One per HTTP request | Yes, at request end | Per-request context (correlation ID, current tenant) |
| `session` | One per HTTP session | Yes, when the session ends | A shopping cart in a server-rendered app |
| `application` | One per `ServletContext` | Yes | Rare; shared across contexts in one web app |

```java
// not run: Spring isn't installed
@Component @Scope("prototype")                                                  // a new Cart each time the container is asked
class Cart { final List<String> items = new ArrayList<>(); }                   // stateful

@Component @RequestScope                                                        // one per HTTP request, injected as a class-based proxy
class RequestInfo { String correlationId; }                                    // per-request data

@Service                                                                        // a singleton
class Checkout {                                                                // lives as long as the application
    private final Cart cart;                                                    // TRAP: injected once, so effectively a singleton
    private final ObjectProvider<Cart> carts;                                   // FIX: ask the container each time
    private final RequestInfo info;                                             // a proxy that finds the current request's object
    Checkout(Cart cart, ObjectProvider<Cart> carts, RequestInfo info) {          // all three injected at startup
        this.cart = cart; this.carts = carts; this.info = info;                 // store them
    }                                                                           // end constructor
    Cart newCart() { return carts.getObject(); }                                // a new prototype instance per call
}                                                                               // end class
```

The two scope traps, simulated: a prototype injected into a singleton, the `ObjectProvider` fix, and a request-scoped bean reached through a proxy that looks up "the current request" (a `ThreadLocal`, like Spring's `RequestContextHolder`):

```java
import java.lang.reflect.Proxy;                                                 // the scoped proxy
import java.util.*;                                                             // maps and lists
import java.util.function.Supplier;                                             // stands in for ObjectProvider

public class Scopes {                                                           // singleton, prototype and request scope
    static int nextId = 1;                                                      // gives every created object a visible number
    static class Cart { final int id = nextId++; final List<String> items = new ArrayList<>(); } // a prototype bean
    interface RequestInfo { String id(); }                                      // a request-scoped bean's interface
    record RequestInfoImpl(String id) implements RequestInfo {}                 // the real per-request object

    static final ThreadLocal<Map<String, Object>> CURRENT_REQUEST = new ThreadLocal<>(); // like RequestContextHolder

    static class Checkout {                                                     // a singleton
        final Cart cart;                                                        // injected once
        final Supplier<Cart> carts;                                             // the ObjectProvider fix
        final RequestInfo info;                                                 // the scoped proxy
        Checkout(Cart cart, Supplier<Cart> carts, RequestInfo info) { this.cart = cart; this.carts = carts; this.info = info; } // constructor injection
    }                                                                           // end Checkout

    public static void main(String[] args) {                                    // entry point
        Supplier<Cart> prototype = Cart::new;                                   // the prototype scope: new object per request
        RequestInfo scopedProxy = (RequestInfo) Proxy.newProxyInstance(         // what @RequestScope injects
            RequestInfo.class.getClassLoader(), new Class<?>[]{RequestInfo.class}, // the same interface
            (p, m, a) -> m.invoke(CURRENT_REQUEST.get().computeIfAbsent("requestInfo", // find this request's object
                k -> new RequestInfoImpl("req-" + nextId++)), a));              // or create it on first use in this request
        Checkout checkout = new Checkout(prototype.get(), prototype, scopedProxy); // the singleton, created once at startup

        for (String user : List.of("ana", "bo")) {                              // two HTTP requests, one after the other
            CURRENT_REQUEST.set(new HashMap<>());                               // the request starts
            checkout.cart.items.add(user + "'s shoes");                         // TRAP: everyone shares one cart
            Cart own = checkout.carts.get();                                    // FIX: a new cart per call
            own.items.add(user + "'s shoes");                                   // only this user's item
            System.out.printf("%s: shared cart #%d %s | own cart #%d %s | request %s, again %s%n", user, // one line per request
                checkout.cart.id, checkout.cart.items, own.id, own.items, checkout.info.id(), checkout.info.id()); // ids show identity
            CURRENT_REQUEST.remove();                                           // the request ends: its beans are dropped
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
ana: shared cart #1 [ana's shoes] | own cart #2 [ana's shoes] | request req-3, again req-3
bo: shared cart #1 [ana's shoes, bo's shoes] | own cart #4 [bo's shoes] | request req-5, again req-5
```

Read it like this:
- **Shared cart #1** has both users' shoes: the prototype was injected once, when the singleton was built, so it acts like a singleton. This is a real data leak between users.
- **Own cart** is new for each call (#2, then #4), because `ObjectProvider.getObject()` asks the container every time. Other fixes: a `@Lookup` method, or `@Scope(value = "prototype", proxyMode = ScopedProxyMode.TARGET_CLASS)`.
- **The request bean** is the same within one request (called twice, one id) and different in the next. The singleton holds only the proxy, which looks up the real object for the current request on every call. Using it outside a request (in a scheduled job) fails with "No thread-bound request found".
- **Singletons must be thread-safe.** One instance serves every request at the same time, so keep state out of fields (Day 10, section 12).

## 6. Two beans fit: `@Primary`, `@Fallback`, `@Qualifier`, names and `@Priority`
> **In one line:** Spring first keeps only beans of the right type (and the right qualifier, if one is given); if several remain it tries, in order, the single `@Primary` bean, the single non-`@Fallback` bean, a bean whose name equals the parameter name, then the lowest `@Priority`, and otherwise fails with `NoUniqueBeanDefinitionException`.
>
> **Picture:** casting for one role with several actors who fit: the star with top billing gets it; otherwise the only one who isn't an understudy; otherwise the one whose name is already printed in the script; otherwise the one with the highest rank on the call sheet; otherwise the director refuses to choose.

```java
// not run: Spring isn't installed
@Configuration                                                                  // two beans of one type
class Clocks {                                                                  // both are Clock
    @Bean @Primary Clock utcClock() { return Clock.systemUTC(); }               // the default choice for "a Clock"
    @Bean Clock istClock() { return Clock.system(ZoneId.of("Asia/Kolkata")); }  // used only when asked for
}                                                                               // end class

@Service                                                                        // three ways to receive a Clock
class Reports {                                                                 // injection points
    Reports(Clock clock,                                                        // @Primary wins: utcClock
            @Qualifier("istClock") Clock local,                                 // the qualifier filters first: istClock
            List<Clock> all) { }                                                // every Clock, in @Order order
}                                                                               // end class
```

The exact order, from `DefaultListableBeanFactory.determineAutowireCandidate` in Spring Framework 6.2 and 7 (Boot 3.4+ and 4):

| Step | Rule | Fails with |
|---|---|---|
| 0 | Keep beans whose type fits and that are autowire candidates. With `@Qualifier("x")`, keep only beans with qualifier `x` **or bean name `x`** | none left: `NoSuchBeanDefinitionException` (unless the point is `Optional`, `ObjectProvider` or `required = false`) |
| 1 | Exactly one left → take it | |
| 2 | Exactly one `@Primary` → take it | two primaries: `NoUniqueBeanDefinitionException` "more than one 'primary' bean found" |
| 3 | Exactly one bean **not** marked `@Fallback` (new in 6.2) → take it | |
| 4 | A bean whose name (or alias) equals the parameter or field name → take it | |
| 5 | The lowest `@jakarta.annotation.Priority` value → take it (only `@Priority`, not `@Order`) | a tie at the top: `NoUniqueBeanDefinitionException` |
| 6 | Otherwise | `NoUniqueBeanDefinitionException`: "expected single matching bean but found 2" |

Two version notes: before 6.2, the name match (step 4) came *after* `@Priority`, and `@Fallback` didn't exist. Name matching also needs the parameter names in the class files, which Boot's build plugins provide with `-parameters` (Spring 6.1 dropped the old debug-info fallback).

A collection injection point (`List<Clock>`, `Map<String, Clock>`) gets **every** candidate. A list is sorted by `@Order`, `Ordered` or `@Priority` (lower first), and beans without an order go last in registration order; a map's keys are the bean names.

The rules as a program. Each line is one injection point against a set of beans:

```java
import java.util.*;                                                             // lists, maps, comparators

public class PickCandidate {                                                    // Spring 6.2/7 autowire candidate selection
    record Bean(String name, boolean primary, boolean fallback, Integer priority, String qualifier, Integer order) {} // one Clock bean's metadata
    static Bean b(String name) { return new Bean(name, false, false, null, null, null); } // a plain bean

    static String pick(List<Bean> beans, String paramName, String qualifier) {  // a single-valued injection point
        List<Bean> c = new ArrayList<>();                                       // step 0: the candidates
        for (Bean x : beans)                                                    // every bean of the right type
            if (qualifier == null || qualifier.equals(x.qualifier()) || qualifier.equals(x.name())) c.add(x); // the qualifier filter (or the bean name)
        if (c.isEmpty()) return "NoSuchBeanDefinitionException";                // nothing fits
        if (c.size() == 1) return c.get(0).name();                              // step 1
        List<Bean> primaries = c.stream().filter(Bean::primary).toList();       // step 2
        if (primaries.size() > 1) return "NoUniqueBeanDefinitionException (more than one 'primary')"; // two stars
        if (primaries.size() == 1) return primaries.get(0).name();              // the star
        List<Bean> normal = c.stream().filter(x -> !x.fallback()).toList();     // step 3: non-fallback beans
        if (normal.size() == 1) return normal.get(0).name();                    // the only non-understudy
        for (Bean x : c) if (x.name().equals(paramName)) return x.name();       // step 4: the parameter name
        Integer best = null; String bestName = null; boolean tie = false;       // step 5: @Priority
        for (Bean x : c) {                                                      // every candidate
            if (x.priority() == null) continue;                                 // no @Priority: ignored here
            if (best == null || x.priority() < best) { best = x.priority(); bestName = x.name(); tie = false; } // a better one
            else if (x.priority().equals(best)) tie = true;                     // the same top value
        }                                                                       // end loop
        if (tie) return "NoUniqueBeanDefinitionException (same highest priority)"; // a tie
        if (bestName != null) return bestName;                                  // the winner
        return "NoUniqueBeanDefinitionException (found " + c.size() + ")";      // step 6
    }                                                                           // end pick

    static List<String> list(List<Bean> beans) {                                // a List<Clock> injection point
        List<Bean> sorted = new ArrayList<>(beans);                             // registration order to start with
        sorted.sort(Comparator.comparing((Bean x) -> x.order() != null ? x.order() : x.priority() != null ? x.priority() : Integer.MAX_VALUE)); // stable: unordered keep their order, last
        return sorted.stream().map(Bean::name).toList();                        // the names, in injection order
    }                                                                           // end list

    public static void main(String[] args) {                                    // entry point
        List<Bean> two = List.of(b("utcClock"), b("istClock"));                 // two plain beans
        Bean utcPrimary = new Bean("utcClock", true, false, null, null, null);  // @Primary
        Bean istFallback = new Bean("istClock", false, true, null, null, null); // @Fallback
        System.out.println("A plain, param 'clock'        -> " + pick(two, "clock", null)); // no rule decides
        System.out.println("B plain, param 'istClock'     -> " + pick(two, "istClock", null)); // the name decides
        System.out.println("C utc @Primary, param 'istClock' -> " + pick(List.of(utcPrimary, b("istClock")), "istClock", null)); // primary beats the name
        System.out.println("D utc @Primary, @Qualifier(\"istClock\") -> " + pick(List.of(utcPrimary, b("istClock")), "clock", "istClock")); // the qualifier filters first
        System.out.println("E ist @Fallback, param 'clock' -> " + pick(List.of(b("utcClock"), istFallback), "clock", null)); // the non-fallback one
        System.out.println("F both @Primary               -> " + pick(List.of(utcPrimary, new Bean("istClock", true, false, null, null, null)), "clock", null)); // two stars
        System.out.println("G @Priority 2 and 1           -> " + pick(List.of(new Bean("utcClock", false, false, 2, null, null), new Bean("istClock", false, false, 1, null, null)), "clock", null)); // lower wins
        System.out.println("H @Priority 1 and 1           -> " + pick(List.of(new Bean("utcClock", false, false, 1, null, null), new Bean("istClock", false, false, 1, null, null)), "clock", null)); // a tie
        System.out.println("I @Qualifier(\"local\") on ist, asked 'local' -> " + pick(List.of(b("utcClock"), new Bean("istClock", false, false, null, "local", null)), "clock", "local")); // a qualifier value
        System.out.println("J @Qualifier(\"gmtClock\")      -> " + pick(two, "clock", "gmtClock")); // nothing matches
        System.out.println("K List<Clock> with @Order(2) on utc, @Order(1) on ist, plus fixedClock -> " // collection injection
            + list(List.of(new Bean("fixedClock", false, false, null, null, null), new Bean("utcClock", false, false, null, null, 2), new Bean("istClock", false, false, null, null, 1)))); // three beans
    }                                                                           // end main
}                                                                               // end class
```

```text
A plain, param 'clock'        -> NoUniqueBeanDefinitionException (found 2)
B plain, param 'istClock'     -> istClock
C utc @Primary, param 'istClock' -> utcClock
D utc @Primary, @Qualifier("istClock") -> istClock
E ist @Fallback, param 'clock' -> utcClock
F both @Primary               -> NoUniqueBeanDefinitionException (more than one 'primary')
G @Priority 2 and 1           -> istClock
H @Priority 1 and 1           -> NoUniqueBeanDefinitionException (same highest priority)
I @Qualifier("local") on ist, asked 'local' -> istClock
J @Qualifier("gmtClock")      -> NoSuchBeanDefinitionException
K List<Clock> with @Order(2) on utc, @Order(1) on ist, plus fixedClock -> [istClock, utcClock, fixedClock]
```

**Dry run 2: case C, `@Primary` on `utcClock`, parameter named `istClock`**

| Step | Candidates | Check | Result |
|---|---|---|---|
| 0 | utcClock, istClock | no qualifier: keep both Clocks | 2 left |
| 1 | utcClock, istClock | exactly one? | no |
| 2 | utcClock, istClock | exactly one `@Primary`? | **yes: utcClock** → injected |
| 4 | (not reached) | the name `istClock` would have matched | never checked |

So a `@Primary` bean beats even a perfectly named parameter. To get `istClock` you must say so with `@Qualifier("istClock")` (case D), which filters at step 0, before `@Primary` is considered.

**Which tool to use:** `@Primary` for "the usual one" (and one per type at most); `@Fallback` for a default that should give way to any other bean (a library's default); `@Qualifier` (or a custom qualifier annotation) at the injection point when a class needs a specific one; never rely on `@Priority` or parameter names for anything important, because a rename silently changes behaviour.

## 7. Circular dependencies and the three singleton caches
> **In one line:** a cycle through constructors can never be built and always fails; a cycle through fields or setters can be built by handing out an "early" reference to a half-made bean, which Spring can do with its three caches but which Boot switches off by default since 2.6.
>
> **Picture:** two actors who each refuse to walk on stage until the other is already there: if each needs the other in their contract (constructors) the show never starts; if they only need to be introduced later (fields), one walks on half-dressed and gets introduced while finishing.

```java
// not run: Spring isn't installed
@Service class OrderService {                                                   // needs PaymentService
    OrderService(PaymentService payments) { }                                   // constructor injection
}                                                                               // end class
@Service class PaymentService {                                                 // needs OrderService back: a cycle
    PaymentService(OrderService orders) { }                                     // fails at startup, always
}                                                                               // end class
```

Boot's startup failure report for a cycle looks like this:

```text
***************************
APPLICATION FAILED TO START
***************************

Description:

The dependencies of some of the beans in the application context form a cycle:

┌─────┐
|  orderService defined in file [.../OrderService.class]
↑     ↓
|  paymentService defined in file [.../PaymentService.class]
└─────┘

Action:

Relying upon circular references is discouraged and they are prohibited by default. Update your application to remove the dependency cycle between beans. As a last resort, it may be possible to break the cycle automatically by setting spring.main.allow-circular-references to true.
```

**The three caches** (fields of `DefaultSingletonBeanRegistry`):
1. `singletonObjects`: finished beans.
2. `earlySingletonObjects`: early references already handed out to someone.
3. `singletonFactories`: for a bean that has been constructed but not yet populated, a small function that produces its early reference. The function asks the post-processors for the reference, so if the bean will be proxied the **proxy** is made early and handed out.

Plus a set, `singletonsCurrentlyInCreation`: asking for a bean in this set that isn't in any cache means a cycle with nothing to hand out, which is a `BeanCurrentlyInCreationException`.

A mini container with the same three caches and the same checks:

```java
import java.util.*;                                                             // maps, sets, lists
import java.util.function.Supplier;                                             // the singleton factories

public class Cycles {                                                           // DefaultSingletonBeanRegistry, simplified
    record Def(List<String> ctorDeps, List<String> fieldDeps, String wrap) {}   // wrap: null, "aop" (early-aware) or "plain"
    static class Obj {                                                          // a bean instance or a proxy
        final String name; final Obj target; final Map<String, Obj> refs = new LinkedHashMap<>(); // fields
        Obj(String name, Obj target) { this.name = name; this.target = target; } // a proxy has a target
        public String toString() { return target == null ? name : "proxy(" + name + ")"; } // readable
    }                                                                           // end Obj

    final Map<String, Def> defs; final boolean allowCircular; final boolean trace; // configuration
    final Map<String, Obj> singletonObjects = new LinkedHashMap<>();            // cache 1: finished beans
    final Map<String, Obj> earlySingletonObjects = new LinkedHashMap<>();       // cache 2: early references handed out
    final Map<String, Supplier<Obj>> singletonFactories = new LinkedHashMap<>(); // cache 3: makers of early references
    final Set<String> inCreation = new LinkedHashSet<>();                       // singletonsCurrentlyInCreation
    final Set<String> earlyProxied = new HashSet<>();                           // what the AOP post-processor already wrapped

    Cycles(Map<String, Def> defs, boolean allowCircular, boolean trace) { this.defs = defs; this.allowCircular = allowCircular; this.trace = trace; } // constructor

    void log(String s) { if (trace) System.out.println("    " + s); }           // optional step-by-step trace

    Obj getBean(String name) {                                                  // getSingleton + createBean
        if (singletonObjects.containsKey(name)) return singletonObjects.get(name); // cache 1
        if (earlySingletonObjects.containsKey(name)) return earlySingletonObjects.get(name); // cache 2
        if (singletonFactories.containsKey(name)) {                             // cache 3
            Obj early = singletonFactories.remove(name).get();                  // make the early reference once
            earlySingletonObjects.put(name, early);                             // move it to cache 2
            log("early reference for " + name + ": " + early + " (factory -> earlySingletonObjects)"); // trace
            return early;                                                       // the half-made bean (or its proxy)
        }                                                                       // end cache 3
        if (!inCreation.add(name))                                              // already being created, nothing to hand out
            throw new IllegalStateException("BeanCurrentlyInCreationException: '" + name + "' is currently in creation: unresolvable circular reference"); // a cycle
        Def d = defs.get(name);                                                 // the recipe
        log("create " + name + " (in creation: " + inCreation + ")");          // trace
        List<Obj> args = new ArrayList<>();                                     // constructor arguments
        for (String dep : d.ctorDeps()) args.add(getBean(dep));                 // must be complete BEFORE construction
        Obj raw = new Obj(name, null);                                          // the constructor runs
        for (int i = 0; i < args.size(); i++) raw.refs.put(d.ctorDeps().get(i), args.get(i)); // constructor-injected
        if (allowCircular) {                                                    // expose an early reference
            singletonFactories.put(name, () -> earlyReference(name, raw));       // getEarlyBeanReference
            log(name + " constructed; factory registered in singletonFactories"); // trace
        }                                                                       // end expose
        for (String dep : d.fieldDeps()) raw.refs.put(dep, getBean(dep));        // populate fields: may come back to us
        Obj finished = initialize(name, raw);                                   // post-processors after init
        Obj early = earlySingletonObjects.get(name);                            // was an early reference handed out?
        if (early != null && finished != early && finished != raw)              // others hold something different
            throw new IllegalStateException("BeanCurrentlyInCreationException: '" + name + "' has been injected into other beans in its raw version as part of a circular reference, but has eventually been wrapped"); // Spring's own check
        Obj result = early != null ? early : finished;                          // the object everyone shares
        singletonObjects.put(name, result);                                     // cache 1
        earlySingletonObjects.remove(name); singletonFactories.remove(name); inCreation.remove(name); // clean up
        log(name + " finished: " + result + " (in singletonObjects)");           // trace
        return result;                                                          // done
    }                                                                           // end getBean

    Obj earlyReference(String name, Obj raw) {                                  // SmartInstantiationAwareBeanPostProcessor
        if ("aop".equals(defs.get(name).wrap())) { earlyProxied.add(name); return new Obj(name, raw); } // the proxy is made early
        return raw;                                                             // otherwise the raw object
    }                                                                           // end earlyReference

    Obj initialize(String name, Obj raw) {                                      // postProcessAfterInitialization
        String w = defs.get(name).wrap();                                       // does a post-processor wrap it?
        if (w == null) return raw;                                              // no
        if (w.equals("aop") && earlyProxied.contains(name)) return raw;         // already proxied early: keep the same proxy
        return new Obj(name, raw);                                              // wrap now (a "plain" processor can't do it early)
    }                                                                           // end initialize

    static String run(String label, Map<String, Def> defs, boolean allow, boolean trace) { // start a context
        Cycles c = new Cycles(defs, allow, trace);                              // a fresh container
        try {                                                                   // creation may fail
            Obj a = c.getBean("a");                                             // ask for the first bean
            Obj b = c.getBean("b");                                             // and the second
            Obj aInB = b.target == null ? b.refs.get("a") : b.target.refs.get("a"); // what b holds for a
            return label + ": OK, a = " + a + ", b holds " + aInB + ", same object: " + (aInB == a); // shared?
        } catch (IllegalStateException e) { return label + ": " + e.getMessage(); } // the failure
    }                                                                           // end run

    public static void main(String[] args) {                                    // entry point
        Map<String, Def> ctorCycle = Map.of("a", new Def(List.of("b"), List.of(), null), "b", new Def(List.of("a"), List.of(), null)); // constructors
        Map<String, Def> fieldCycle = Map.of("a", new Def(List.of(), List.of("b"), null), "b", new Def(List.of(), List.of("a"), null)); // fields
        Map<String, Def> aopCycle = Map.of("a", new Def(List.of(), List.of("b"), "aop"), "b", new Def(List.of(), List.of("a"), null)); // a is @Transactional
        Map<String, Def> plainWrap = Map.of("a", new Def(List.of(), List.of("b"), "plain"), "b", new Def(List.of(), List.of("a"), null)); // a wrapped late
        Map<String, Def> mixed = Map.of("a", new Def(List.of(), List.of("b"), null), "b", new Def(List.of("a"), List.of(), null)); // a field, b constructor
        System.out.println(run("1 constructor cycle, allowed     ", ctorCycle, true, false)); // never works
        System.out.println(run("2 field cycle, Boot default      ", fieldCycle, false, false)); // forbidden
        System.out.println(run("3 field cycle, allowed           ", fieldCycle, true, false)); // works with early references
        System.out.println(run("4 field cycle, a proxied (AOP)   ", aopCycle, true, false)); // the proxy is made early
        System.out.println(run("5 field cycle, a wrapped late    ", plainWrap, true, false)); // raw version leaked
        System.out.println(run("6 a field -> b constructor -> a  ", mixed, true, false)); // works if a is created first
        Map<String, Def> mixedOther = Map.of("a", new Def(List.of("b"), List.of(), null), "b", new Def(List.of(), List.of("a"), null)); // the same shape, the constructor side asked first
        System.out.println(run("7 a constructor -> b field -> a  ", mixedOther, true, false)); // fails: nothing early to hand out
        System.out.println("trace of case 3:");                                 // the caches step by step
        run("3", fieldCycle, true, true);                                       // print the trace
    }                                                                           // end main
}                                                                               // end class
```

```text
1 constructor cycle, allowed     : BeanCurrentlyInCreationException: 'a' is currently in creation: unresolvable circular reference
2 field cycle, Boot default      : BeanCurrentlyInCreationException: 'a' is currently in creation: unresolvable circular reference
3 field cycle, allowed           : OK, a = a, b holds a, same object: true
4 field cycle, a proxied (AOP)   : OK, a = proxy(a), b holds proxy(a), same object: true
5 field cycle, a wrapped late    : BeanCurrentlyInCreationException: 'a' has been injected into other beans in its raw version as part of a circular reference, but has eventually been wrapped
6 a field -> b constructor -> a  : OK, a = a, b holds a, same object: true
7 a constructor -> b field -> a  : BeanCurrentlyInCreationException: 'a' is currently in creation: unresolvable circular reference
trace of case 3:
    create a (in creation: [a])
    a constructed; factory registered in singletonFactories
    create b (in creation: [a, b])
    b constructed; factory registered in singletonFactories
    early reference for a: a (factory -> earlySingletonObjects)
    b finished: b (in singletonObjects)
    a finished: a (in singletonObjects)
```

**Dry run 3: case 3, the caches while `a` and `b` are created**

| Moment | `inCreation` | `singletonFactories` | `earlySingletonObjects` | `singletonObjects` |
|---|---|---|---|---|
| `getBean(a)`: not cached, start creating | a | – | – | – |
| `a` constructed, factory registered | a | a | – | – |
| populate `a.b` → `getBean(b)`: start creating | a, b | a | – | – |
| `b` constructed, factory registered | a, b | a, b | – | – |
| populate `b.a` → `getBean(a)`: cache 3 hit, early `a` made | a, b | b | **a** | – |
| `b` finished | a | – | a | b |
| back in `a`: `a.b` set, `a` finished (early object = final object) | – | – | – | a, b |

Case by case:
1. **Constructor cycle:** `a` can't be constructed until `b` exists, and `b` can't until `a` exists. Nothing has been constructed, so there's nothing early to hand out. This **always** fails, whatever the setting. A `@Lazy` on one constructor parameter breaks it by injecting a lazy proxy, but that hides the design problem.
2. **Boot's default** (`spring.main.allow-circular-references=false` since Boot 2.6): no early references are exposed, so any cycle fails at startup.
3. **Allowed:** `b` receives `a` while `a` is half-made, and it's the same object that finishes.
4. **With a proxy:** the early-reference function asks the AOP post-processor, which makes the proxy early. `b` holds the proxy, and the same proxy becomes the finished bean, so `@Transactional` still works through `b`.
5. **Wrapped late:** a post-processor that wraps only at the end (Spring's `@Async` processor works like this) leaves `b` holding the raw object. Spring detects it and fails with "injected into other beans in its raw version".
6. and 7. **Order matters:** creating `a` first works, because `b`'s constructor gets `a`'s early reference. Case 7 is the same shape with the constructor side created first, and it fails: `a` is still inside its constructor call, so there's nothing early to hand out. The outcome depends on bean creation order, which is exactly why cycles are fragile.

**The real fix** is design: move the shared logic into a third bean that both use, or replace one direction with an event (Day 19).

## 8. Proxies, part 1: a JDK dynamic proxy built by hand
> **In one line:** `java.lang.reflect.Proxy` creates, at runtime, a new class that implements your interfaces and sends every call to one `InvocationHandler`, which can run code before and after calling the real object.
>
> **Picture:** a receptionist who answers the boss's phone line: callers think they're talking to the boss's number, the receptionist logs the call, puts it through, and notes when it ends.

This is the smaller of Spring's two proxy kinds. Spring uses it when a bean implements an interface **and** class-based proxies are switched off (`spring.aop.proxy-target-class=false`; Boot's default is `true`, see section 9). Here is a "transaction" proxy, written the way Spring's `TransactionInterceptor` behaves: commit on success, roll back on a runtime exception:

```java
import java.lang.reflect.*;                                                     // Proxy, InvocationHandler, Method
import java.util.*;                                                             // lists

public class JdkProxy {                                                         // a hand-made @Transactional
    interface OrderService { String place(String item); String status(); }      // the bean's interface
    static class DefaultOrderService implements OrderService {                  // the real bean
        public String place(String item) {                                      // business method
            if (item.isBlank()) throw new IllegalArgumentException("empty item"); // a business failure
            return "placed " + item;                                            // success
        }                                                                       // end place
        public String status() { return "ok"; }                                 // another method
    }                                                                           // end DefaultOrderService

    static InvocationHandler tx(Object target, boolean unwrap) {                // the handler
        return (proxy, method, args) -> {                                       // every call lands here
            if (method.getDeclaringClass() == Object.class) return method.invoke(target, args); // toString, equals, hashCode: pass straight on
            System.out.println("  BEGIN   " + method.getName());               // before: open a transaction
            try {                                                               // call the real object
                Object result = method.invoke(target, args);                    // reflection: the real method
                System.out.println("  COMMIT  " + method.getName());           // after: success
                return result;                                                  // hand back the result
            } catch (InvocationTargetException e) {                             // the real method threw
                System.out.println("  ROLLBACK " + method.getName() + " (" + e.getCause().getMessage() + ")"); // after: failure
                throw unwrap ? e.getCause() : e;                                // unwrap, or leak the reflection wrapper
            }                                                                   // end try
        };                                                                      // end handler
    }                                                                           // end tx

    static OrderService proxy(OrderService target, boolean unwrap) {            // what the auto-proxy creator does
        return (OrderService) Proxy.newProxyInstance(                           // generate the class and an instance
            OrderService.class.getClassLoader(),                                // the class loader to define it in
            new Class<?>[]{OrderService.class},                                 // the interfaces it implements
            tx(target, unwrap));                                                // where every call goes
    }                                                                           // end proxy

    public static void main(String[] args) {                                    // entry point
        OrderService orders = proxy(new DefaultOrderService(), true);           // the bean other beans receive
        System.out.println(orders.place("shoes"));                              // through the proxy
        try { orders.place(" "); } catch (IllegalArgumentException e) { System.out.println("caller sees: " + e); } // the original exception
        System.out.println("proxy class is a generated $Proxy: " + (Proxy.isProxyClass(orders.getClass()) && orders.getClass().getSimpleName().startsWith("$Proxy"))); // a runtime-made class
        System.out.println("is an OrderService: " + (orders instanceof OrderService)); // implements the interface
        System.out.println("is a DefaultOrderService: " + (orders instanceof DefaultOrderService)); // but is NOT the class
        try { DefaultOrderService d = (DefaultOrderService) orders; System.out.println(d); } // injecting by class
        catch (ClassCastException e) { System.out.println("cast to the class fails: ClassCastException"); } // Spring: BeanNotOfRequiredTypeException
        OrderService leaky = proxy(new DefaultOrderService(), false);           // a handler that forgets to unwrap
        try { leaky.place(" "); } catch (RuntimeException e) { System.out.println("without unwrapping, caller sees: " + e.getClass().getSimpleName() + " caused by " + e.getCause().getClass().getSimpleName()); } // the wrong exception type
    }                                                                           // end main
}                                                                               // end class
```

```text
  BEGIN   place
  COMMIT  place
placed shoes
  BEGIN   place
  ROLLBACK place (empty item)
caller sees: java.lang.IllegalArgumentException: empty item
proxy class is a generated $Proxy: true
is an OrderService: true
is a DefaultOrderService: false
cast to the class fails: ClassCastException
  BEGIN   place
  ROLLBACK place (empty item)
without unwrapping, caller sees: UndeclaredThrowableException caused by InvocationTargetException
```

What this shows:
- The proxy **is an `OrderService` but not a `DefaultOrderService`**. If some bean asks for the class (`DefaultOrderService orders`) and the container made a JDK proxy, startup fails with `BeanNotOfRequiredTypeException`. That's one reason Boot defaults to class-based proxies.
- Every interface method goes through the handler; methods that aren't in the interface aren't on the proxy at all.
- `Method.invoke` wraps the real exception in `InvocationTargetException`. A handler that doesn't unwrap it makes callers see `UndeclaredThrowableException`, which breaks every `catch` and every `@ExceptionHandler`. Spring's own handlers unwrap.

## 9. Proxies, part 2: a class-based (CGLIB-style) proxy built by hand
> **In one line:** a class-based proxy is a generated **subclass** of your bean class that overrides every method it can and calls the real bean in between "before" and "after" code; `final`, `private` and `static` methods can't be overridden, so they escape the proxy.
>
> **Picture:** a stunt double who wears the same costume and can play any scene that can be re-shot (overridable methods), but scenes filmed in one take (final methods) are played by the double himself, without the real actor's skills.

Spring's class-based proxies are made by CGLIB (repackaged inside Spring as `org.springframework.cglib`), which writes the subclass's **bytecode** directly. We do the same thing one level higher: read the target class with reflection, **generate Java source** for the subclass, compile it with the JDK's own compiler (`javax.tools`), load it, and use it. The program builds a tiny "application" (two classes) in a temp folder first, because the generated subclass must be compiled against real class files:

```java
import javax.tools.ToolProvider;                                                // the JDK's compiler, in process
import java.lang.reflect.*;                                                     // Method, Modifier
import java.net.*;                                                              // URLClassLoader
import java.nio.file.*;                                                         // temp folders and files
import java.util.*;                                                             // lists
import java.util.function.BiConsumer;                                           // the "advice" callback
import java.util.stream.*;                                                      // joining

public class SubclassProxy {                                                    // what CGLIB does, in source form
    static final String PROXY = "Inventory$$SpringCGLIB$$0";                    // Spring's naming style for proxy classes

    static void compile(Path out, Path... files) {                              // javac, in process
        List<String> args = new ArrayList<>(List.of("-d", out.toString(), "-cp", out.toString())); // output and class path
        for (Path f : files) args.add(f.toString());                            // the sources
        if (ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)) != 0) throw new IllegalStateException("compile failed"); // like javac
    }                                                                           // end compile

    static String generate(Class<?> target, String name) {                      // the proxy generator
        if (Modifier.isFinal(target.getModifiers()))                            // a final class can't have subclasses
            throw new IllegalArgumentException("Cannot subclass final class " + target.getName()); // CGLIB's message
        String t = target.getSimpleName();                                      // the superclass
        List<String> src = new ArrayList<>(List.of(                             // the generated class, line by line
            "public class " + name + " extends " + t + " {",                    // a subclass
            "  private final " + t + " target;",                                // the real bean
            "  private final java.util.function.BiConsumer<String, String> advice;", // before/after code
            "  public " + name + "(" + t + " target, java.util.function.BiConsumer<String, String> advice) {", // constructor
            "    super(null); this.target = target; this.advice = advice;",     // the superclass's own fields stay empty
            "  }"));                                                            // end constructor
        Method[] methods = target.getDeclaredMethods();                         // every method the class declares
        Arrays.sort(methods, Comparator.comparing(Method::getName));            // a stable order
        for (Method m : methods) {                                              // one override per method, if allowed
            int mod = m.getModifiers();                                         // public, final, static, ...
            if (Modifier.isPrivate(mod) || Modifier.isStatic(mod) || Modifier.isFinal(mod)) { // can't be overridden
                src.add("  // cannot override " + m.getName() + "(): " + Modifier.toString(mod)); // note what escapes
                continue;                                                       // next method
            }                                                                   // end skip
            Class<?>[] p = m.getParameterTypes();                               // the parameter types
            String params = IntStream.range(0, p.length).mapToObj(i -> p[i].getCanonicalName() + " a" + i).collect(Collectors.joining(", ")); // "String a0, int a1"
            String names = IntStream.range(0, p.length).mapToObj(i -> "a" + i).collect(Collectors.joining(", ")); // "a0, a1"
            String call = "target." + m.getName() + "(" + names + ")";          // delegate to the real bean
            String body = m.getReturnType() == void.class ? call + ";" : "return " + call + ";"; // return its value, if any
            String vis = Modifier.isPublic(mod) ? "public " : Modifier.isProtected(mod) ? "protected " : ""; // keep the visibility
            src.add("  @Override " + vis + m.getReturnType().getCanonicalName() + " " + m.getName() + "(" + params + ") {"); // the override
            src.add("    advice.accept(\"before\", \"" + m.getName() + "\"); try { " + body + " } finally { advice.accept(\"after\", \"" + m.getName() + "\"); }"); // around advice
            src.add("  }");                                                     // end override
        }                                                                       // end loop
        src.add("}");                                                           // end class
        return String.join("\n", src);                                          // the source text
    }                                                                           // end generate

    static Object call(Object obj, String name, Object... args) throws Exception { // call any method by name, even protected
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass())     // the proxy first, then its superclasses
            for (Method m : c.getDeclaredMethods())                             // declared methods
                if (m.getName().equals(name) && m.getParameterCount() == args.length) { m.setAccessible(true); return m.invoke(obj, args); } // found
        throw new NoSuchMethodException(name);                                  // not found
    }                                                                           // end call

    public static void main(String[] args) throws Exception {                   // entry point
        Path work = Files.createTempDirectory("cglib-demo");                    // everything lives here
        try {                                                                   // always delete the folder
            Path src = Files.createDirectories(work.resolve("src")), out = Files.createDirectories(work.resolve("classes")); // sources and classes
            Files.writeString(src.resolve("Repo.java"), String.join("\n",       // a dependency
                "public class Repo {",                                          // the class
                "  private final String name;",                                 // a field
                "  public Repo(String name) { this.name = name; }",             // constructor
                "  public String name() { return name; }",                      // accessor
                "}"));                                                          // end Repo
            Files.writeString(src.resolve("Inventory.java"), String.join("\n",  // the bean class to be proxied
                "public class Inventory {",                                     // not final: it can be subclassed
                "  protected final Repo repo;",                                 // set by the constructor
                "  public Inventory(Repo repo) { this.repo = repo; }",          // constructor injection
                "  public String reserve(String sku) { return \"reserved \" + sku + \" in \" + repo.name(); }", // public: proxied
                "  public String reserveTwice(String sku) { return reserve(sku) + \" / \" + reserve(sku); }", // calls itself: section 10
                "  protected int count() { return 7; }",                        // protected: proxied by a subclass
                "  public final String describe() { return \"inventory in \" + repo.name(); }", // final: escapes the proxy
                "  private String secret() { return \"hidden\"; }",            // private: escapes the proxy
                "  public static Inventory create() { return new Inventory(new Repo(\"static\")); }", // static: escapes the proxy
                "}"));                                                          // end Inventory
            Files.writeString(src.resolve("Locked.java"), "public final class Locked { }"); // a final class
            compile(out, src.resolve("Repo.java"), src.resolve("Inventory.java"), src.resolve("Locked.java")); // build the "application"

            try (URLClassLoader reader = new URLClassLoader(new URL[]{out.toUri().toURL()})) { // load it to read it with reflection
                String generated = generate(reader.loadClass("Inventory"), PROXY);  // write the subclass's source
                System.out.println("generated source:\n" + generated);          // show it
                Files.writeString(src.resolve(PROXY + ".java"), generated);     // save it
                try { generate(reader.loadClass("Locked"), "Locked$$Proxy"); }  // a final class
                catch (IllegalArgumentException e) { System.out.println("final class: " + e.getMessage()); } // refused
            }                                                                   // end reader
            compile(out, src.resolve(PROXY + ".java"));                         // compile the generated proxy

            try (URLClassLoader app = new URLClassLoader(new URL[]{out.toUri().toURL()})) { // a fresh loader for the running app
                Class<?> repoClass = app.loadClass("Repo"), invClass = app.loadClass("Inventory"); // the app's classes
                Object target = invClass.getConstructor(repoClass).newInstance(repoClass.getConstructor(String.class).newInstance("main-db")); // the real bean
                BiConsumer<String, String> advice = (when, m) -> System.out.println("    [" + when + " " + m + "]"); // the "aspect"
                Object proxy = app.loadClass(PROXY).getConstructor(invClass, BiConsumer.class).newInstance(target, advice); // the proxy bean
                System.out.println("proxy class " + proxy.getClass().getName() + ", is an Inventory: " + invClass.isInstance(proxy)); // can be injected by class
                System.out.println("reserve -> " + call(proxy, "reserve", "sku-1"));  // intercepted
                System.out.println("count -> " + call(proxy, "count"));         // protected: intercepted too
                System.out.println("reserveTwice -> " + call(proxy, "reserveTwice", "sku-2")); // the inner calls are NOT intercepted
                try { call(proxy, "describe"); }                                // final: runs on the proxy itself
                catch (InvocationTargetException e) { System.out.println("describe -> " + e.getCause().getClass().getSimpleName() + ": " + e.getCause().getMessage()); } // the proxy's own field is empty
                System.out.println("describe on the real bean -> " + call(target, "describe")); // the real bean is fine
            }                                                                   // end app
        } finally {                                                             // clean up
            try (Stream<Path> s = Files.walk(work)) { s.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); } // deepest first
            System.out.println("temp folder deleted: " + !Files.exists(work));  // proof
        }                                                                       // end finally
    }                                                                           // end main
}                                                                               // end class
```

```text
generated source:
public class Inventory$$SpringCGLIB$$0 extends Inventory {
  private final Inventory target;
  private final java.util.function.BiConsumer<String, String> advice;
  public Inventory$$SpringCGLIB$$0(Inventory target, java.util.function.BiConsumer<String, String> advice) {
    super(null); this.target = target; this.advice = advice;
  }
  @Override protected int count() {
    advice.accept("before", "count"); try { return target.count(); } finally { advice.accept("after", "count"); }
  }
  // cannot override create(): public static
  // cannot override describe(): public final
  @Override public java.lang.String reserve(java.lang.String a0) {
    advice.accept("before", "reserve"); try { return target.reserve(a0); } finally { advice.accept("after", "reserve"); }
  }
  @Override public java.lang.String reserveTwice(java.lang.String a0) {
    advice.accept("before", "reserveTwice"); try { return target.reserveTwice(a0); } finally { advice.accept("after", "reserveTwice"); }
  }
  // cannot override secret(): private
}
final class: Cannot subclass final class Locked
proxy class Inventory$$SpringCGLIB$$0, is an Inventory: true
    [before reserve]
    [after reserve]
reserve -> reserved sku-1 in main-db
    [before count]
    [after count]
count -> 7
    [before reserveTwice]
    [after reserveTwice]
reserveTwice -> reserved sku-2 in main-db / reserved sku-2 in main-db
describe -> NullPointerException: Cannot invoke "Repo.name()" because "this.repo" is null
describe on the real bean -> inventory in main-db
temp folder deleted: true
```

What this shows, and how it maps to real Spring:
- **The proxy *is* an `Inventory`** (a subclass), so it can be injected wherever the class is asked for. That's why Boot sets `spring.aop.proxy-target-class=true` by default: class-based proxies even for beans that have interfaces.
- **Overridable methods are intercepted**, including `protected` ones (Spring 6 made `@Transactional` work on protected and package-private methods of class-based proxies).
- **`final`, `private` and `static` methods are not.** The `final` `describe()` ran on the *proxy object itself*, whose inherited `repo` field was never set, giving a `NullPointerException`. Real CGLIB proxies are created through Objenesis without calling any constructor, so their fields are just as empty. A `final` `@Transactional` method silently has no transaction, and may crash like this one. Kotlin classes are `final` by default, which is why Spring projects use the `kotlin-spring` (all-open) compiler plugin.
- **`reserveTwice` printed one before/after pair, not three:** inside the real bean, `reserve(...)` means `this.reserve(...)`, and `this` is the real bean, not the proxy (section 10).
- **A `final` class can't be proxied at all** (`Cannot subclass final class`): Spring fails at startup if such a bean needs a proxy and has no interface to use instead.
- Real CGLIB writes bytecode instead of source, caches the generated class, and calls the target through a fast generated "method proxy" rather than reflection; the structure is the same.

## 10. The self-invocation trap, and which methods a proxy can advise
> **In one line:** a call from one method of a bean to another method of the same bean doesn't go through the proxy, so the second method's `@Transactional`, `@Async`, `@Cacheable` or `@PreAuthorize` is ignored.
>
> **Picture:** the receptionist logs calls coming in from outside, but when the boss talks to himself in his office, no receptionist hears it.

```java
// not run: Spring isn't installed
@Service                                                                        // proxied because of @Transactional
class OrderService {                                                            // the trap in its most common form
    public void importAll(List<String> rows) {                                  // no @Transactional here
        for (String row : rows) importOne(row);                                 // this.importOne(...): bypasses the proxy
    }                                                                           // end importAll
    @Transactional                                                              // never applied when called from importAll
    public void importOne(String row) { }                                       // each row was meant to get its own transaction
}                                                                               // end class
```

The trap and two fixes, with a JDK proxy that honours a `@Tx` annotation the way Spring's interceptor honours `@Transactional`:

```java
import java.lang.annotation.*;                                                  // our @Tx annotation
import java.lang.reflect.*;                                                     // Proxy
import java.util.*;                                                             // lists

public class SelfInvocation {                                                   // why this.method() skips the proxy
    @Retention(RetentionPolicy.RUNTIME) @interface Tx {}                        // stand-in for @Transactional
    interface Orders { void importAll(List<String> rows); void importAllViaSelf(List<String> rows); void importOne(String row); } // the bean's interface

    static class OrderService implements Orders {                               // the real bean
        Orders self;                                                            // fix 1: a reference to the proxy
        public void importAll(List<String> rows) { for (String r : rows) importOne(r); }        // this.importOne: no proxy
        public void importAllViaSelf(List<String> rows) { for (String r : rows) self.importOne(r); } // through the proxy
        @Tx public void importOne(String row) { System.out.println("      import " + row); } // should run in a transaction
    }                                                                           // end OrderService

    static Orders proxy(OrderService target) {                                  // the auto-proxy creator
        return (Orders) Proxy.newProxyInstance(Orders.class.getClassLoader(), new Class<?>[]{Orders.class}, (p, m, args) -> { // every outside call
            boolean tx = target.getClass().getMethod(m.getName(), m.getParameterTypes()).isAnnotationPresent(Tx.class); // annotation on the class's method
            if (tx) System.out.println("    BEGIN tx (" + m.getName() + ")");   // open a transaction
            try { return m.invoke(target, args); }                              // the real method
            catch (InvocationTargetException e) { throw e.getCause(); }         // unwrap
            finally { if (tx) System.out.println("    COMMIT tx (" + m.getName() + ")"); } // close it
        });                                                                     // end handler
    }                                                                           // end proxy

    public static void main(String[] args) {                                    // entry point
        OrderService raw = new OrderService();                                  // the real bean
        Orders orders = proxy(raw);                                             // what other beans receive
        raw.self = orders;                                                      // fix 1: inject the proxy into the bean (@Lazy self-injection)
        System.out.println("1. outside call to importOne:");                    // goes through the proxy
        orders.importOne("r1");                                                 // a transaction
        System.out.println("2. importAll calls this.importOne:");               // the trap
        orders.importAll(List.of("r2", "r3"));                                  // no transactions at all
        System.out.println("3. importAllViaSelf calls self.importOne:");        // fix 1
        orders.importAllViaSelf(List.of("r4", "r5"));                           // one transaction per row
        System.out.println("4. a caller loops over importOne (fix 2: move the loop out):"); // fix 2
        for (String r : List.of("r6", "r7")) orders.importOne(r);               // each call goes through the proxy
    }                                                                           // end main
}                                                                               // end class
```

```text
1. outside call to importOne:
    BEGIN tx (importOne)
      import r1
    COMMIT tx (importOne)
2. importAll calls this.importOne:
      import r2
      import r3
3. importAllViaSelf calls self.importOne:
    BEGIN tx (importOne)
      import r4
    COMMIT tx (importOne)
    BEGIN tx (importOne)
      import r5
    COMMIT tx (importOne)
4. a caller loops over importOne (fix 2: move the loop out):
    BEGIN tx (importOne)
      import r6
    COMMIT tx (importOne)
    BEGIN tx (importOne)
      import r7
    COMMIT tx (importOne)
```

**Fixes, best first:**
1. **Move the method to another bean** (a `RowImporter` service): calls between beans always go through proxies. This is the clean design.
2. **Let the caller loop** (case 4), or make the outer method the transactional one if one big transaction is what you want.
3. **Inject the bean's own proxy** with `@Lazy` or `ObjectProvider<OrderService>` (case 3). It works, but it reads oddly.
4. `AopContext.currentProxy()` with `@EnableAspectJAutoProxy(exposeProxy = true)`: ties code to Spring AOP.
5. **AspectJ weaving** (compile-time or load-time) changes the class itself, so even self-calls are advised; rarely worth the build complexity.

**What a proxy can intercept:**

| Method | JDK proxy | Class-based proxy (Boot's default) |
|---|---|---|
| `public`, declared in an interface | yes | yes |
| `public`, not in any interface | no (not on the proxy at all) | yes |
| `protected` / package-private | no | yes (for `@Transactional` since Spring 6) |
| `private` | no | no |
| `final` | n/a (interfaces) | **no, and runs on the empty proxy** |
| `static` | no | no |
| called from the same bean (`this.x()`) | no | no |
| called during `@PostConstruct` on itself | no | no (the proxy doesn't exist yet: section 4) |

## 11. Why `@Configuration` classes are proxied: full mode vs lite mode
> **In one line:** in a `@Configuration` class, one `@Bean` method calling another returns the existing singleton, because Spring replaces the class with a CGLIB subclass that intercepts those calls; without that proxy ("lite" mode), each call creates a new object.
>
> **Picture:** asking the casting office for "the lead actor" twice gets you the same person; phoning an acting school directly each time (lite mode) sends a new actor every time.

```java
// not run: Spring isn't installed
@Configuration                                                                  // full mode: proxyBeanMethods = true by default
class DbConfig {                                                                // turned into DbConfig$$SpringCGLIB$$0 at startup
    @Bean DataSource dataSource() { return new HikariDataSource(); }            // one connection pool, please
    @Bean OrderRepo orderRepo() { return new OrderRepo(dataSource()); }         // intercepted: the existing pool
    @Bean AuditRepo auditRepo() { return new AuditRepo(dataSource()); }         // intercepted: the same pool
}                                                                               // end class

@Configuration(proxyBeanMethods = false)                                        // lite mode: no proxy, faster startup
class DbConfigLite {                                                            // what Boot's own auto-configurations use
    @Bean DataSource dataSource() { return new HikariDataSource(); }            // one pool
    @Bean OrderRepo orderRepo(DataSource ds) { return new OrderRepo(ds); }      // take the bean as a parameter instead of calling the method
}                                                                               // end class
```

The three styles side by side, with a hand-written subclass that does what CGLIB generates for full mode:

```java
import java.util.*;                                                             // maps and lists
import java.util.function.Supplier;                                             // bean factories

public class ConfigModes {                                                      // full mode, lite mode, lite with parameters
    static int pools = 0;                                                       // how many connection pools exist
    static class DataSource { final int id = ++pools; }                        // each one opens 10 connections in real life
    record Repo(String name, DataSource ds) {}                                  // two repositories that need the pool

    static class DbConfig {                                                     // the class you write
        DataSource dataSource() { return new DataSource(); }                    // @Bean
        Repo orderRepo() { return new Repo("orderRepo", dataSource()); }        // @Bean calling another @Bean method
        Repo auditRepo() { return new Repo("auditRepo", dataSource()); }        // @Bean calling it again
    }                                                                           // end DbConfig

    static class DbConfigProxy extends DbConfig {                               // what CGLIB generates in full mode
        final Map<String, Object> singletons;                                   // the container's singleton cache
        DbConfigProxy(Map<String, Object> singletons) { this.singletons = singletons; } // given the container
        @Override DataSource dataSource() {                                     // intercept the @Bean method
            Object existing = singletons.get("dataSource");                     // already created?
            if (existing != null) return (DataSource) existing;                 // return the singleton
            DataSource created = super.dataSource();                            // otherwise run your method once
            singletons.put("dataSource", created);                              // and cache the result
            return created;                                                     // the one and only
        }                                                                       // end dataSource
    }                                                                           // end DbConfigProxy

    static String refresh(DbConfig config) {                                    // the container calls each @Bean method once, in order
        Map<String, Object> beans = config instanceof DbConfigProxy p ? p.singletons : new LinkedHashMap<>(); // the singleton cache
        Map<String, Supplier<Object>> methods = new LinkedHashMap<>();          // the @Bean methods
        methods.put("dataSource", config::dataSource);                          // first
        methods.put("orderRepo", config::orderRepo);                            // second
        methods.put("auditRepo", config::auditRepo);                            // third
        for (var m : methods.entrySet()) beans.putIfAbsent(m.getKey(), m.getValue().get()); // create each bean once
        Repo o = (Repo) beans.get("orderRepo"), a = (Repo) beans.get("auditRepo"); // the results
        return "dataSource bean #" + ((DataSource) beans.get("dataSource")).id + ", orderRepo uses #" + o.ds().id + ", auditRepo uses #" + a.ds().id; // which pool each one got
    }                                                                           // end refresh

    public static void main(String[] args) {                                    // entry point
        pools = 0;                                                              // count from zero
        System.out.println("full mode (proxied):        " + refresh(new DbConfigProxy(new LinkedHashMap<>())) + ", pools created: " + pools); // shared
        pools = 0;                                                              // count from zero
        System.out.println("lite mode, calling methods: " + refresh(new DbConfig()) + ", pools created: " + pools); // three pools
        pools = 0;                                                              // count from zero
        Map<String, Object> beans = new LinkedHashMap<>();                      // lite mode done right: parameters
        DataSource ds = new DataSource(); beans.put("dataSource", ds);          // @Bean DataSource dataSource()
        beans.put("orderRepo", new Repo("orderRepo", (DataSource) beans.get("dataSource"))); // @Bean Repo orderRepo(DataSource ds)
        beans.put("auditRepo", new Repo("auditRepo", (DataSource) beans.get("dataSource"))); // @Bean Repo auditRepo(DataSource ds)
        System.out.println("lite mode, parameters:      dataSource bean #" + ds.id + ", orderRepo uses #" + ((Repo) beans.get("orderRepo")).ds().id + ", auditRepo uses #" + ((Repo) beans.get("auditRepo")).ds().id + ", pools created: " + pools); // shared, no proxy
    }                                                                           // end main
}                                                                               // end class
```

```text
full mode (proxied):        dataSource bean #1, orderRepo uses #1, auditRepo uses #1, pools created: 1
lite mode, calling methods: dataSource bean #1, orderRepo uses #2, auditRepo uses #3, pools created: 3
lite mode, parameters:      dataSource bean #1, orderRepo uses #1, auditRepo uses #1, pools created: 1
```

Rules that follow:
- **Lite mode** is any `@Bean` method in a `@Component` (or any non-`@Configuration`) class, or in `@Configuration(proxyBeanMethods = false)`. Calling a `@Bean` method there is a plain Java call that makes a new object, which is a silent bug (three connection pools above, each with its own connections).
- **Prefer parameters** (`orderRepo(DataSource ds)`): it works in both modes, makes the dependency visible, and lets you use `proxyBeanMethods = false`, which starts faster and works with GraalVM native images. All of Boot's auto-configurations are written this way.
- Because full-mode configuration classes are subclassed, they and their `@Bean` methods **can't be `final` or `private`**.
- A `@Bean` method that returns a `BeanFactoryPostProcessor` (such as `PropertySourcesPlaceholderConfigurer`) should be **`static`**, so Spring can call it without creating the configuration class early (before `@Value` and `@Autowired` processing is set up).

## 12. How it works inside: post-processors are the container's plug-ins
> **In one line:** Spring's container does very little itself; bean-definition post-processors edit the recipes before anything is created, bean post-processors inject, call init methods and wrap beans in proxies, and auto-configuration adds definitions only if you haven't defined your own.
>
> **Picture:** a stage manager who works from a checklist that other departments can add steps to: the script editor fixes the scripts before rehearsal (definition post-processors), and costume and sound each take every actor for a moment before the show (bean post-processors).

The real order inside `AbstractApplicationContext.refresh()`, simplified:

| Phase | What happens | Examples |
|---|---|---|
| 1. Load definitions | Your `@Configuration` classes are parsed, packages scanned, `@Import`s followed; **auto-configurations are processed last** (they're "deferred" imports) | `ConfigurationClassPostProcessor` |
| 2. `BeanFactoryPostProcessor`s | Edit definitions before any normal bean exists | Placeholder resolution in definitions, `@ConditionalOnMissingBean` evaluated against what's registered |
| 3. Register `BeanPostProcessor`s | Created first, sorted by `PriorityOrdered`, then `Ordered`, then the rest | `AutowiredAnnotationBeanPostProcessor`, `CommonAnnotationBeanPostProcessor`, the auto-proxy creator |
| 4. Create all non-lazy singletons | Each goes through the lifecycle of section 4, passing every BPP | Your beans |
| 5. Finish | `SmartInitializingSingleton`s, lifecycle beans started (web server), `ContextRefreshedEvent` | |

A mini context that follows this order. Its definition post-processor resolves `${...}` placeholders, its bean post-processors inject fields, call `@PostConstruct` and add a transaction proxy to classes marked `@Tx`, and an auto-configured default `Clock` backs off when the application defines its own:

```java
import java.lang.annotation.*;                                                  // our annotations
import java.lang.reflect.*;                                                     // fields, methods, proxies
import java.util.*;                                                             // maps and lists
import java.util.function.Function;                                             // bean factories

public class MiniContext {                                                      // refresh(), simplified
    @Retention(RetentionPolicy.RUNTIME) @interface Inject {}                    // stand-in for @Autowired
    @Retention(RetentionPolicy.RUNTIME) @interface PostConstruct {}             // stand-in for @PostConstruct
    @Retention(RetentionPolicy.RUNTIME) @interface Tx {}                        // stand-in for @Transactional

    record Clock(String zone) {}                                                // a bean type
    interface Orders { String place(String item); }                            // the service's interface
    @Tx static class OrderService implements Orders {                          // a transactional service
        @Inject Clock clock;                                                    // field injection
        final String currency;                                                  // from a ${...} placeholder
        OrderService(String currency) { this.currency = currency; }             // constructor
        @PostConstruct void ready() { System.out.println("      @PostConstruct: clock=" + clock.zone() + ", currency=" + currency); } // after injection
        public String place(String item) { return item + " in " + currency + " at " + clock.zone(); } // business method
    }                                                                           // end OrderService

    record Def(String name, Class<?> type, Map<String, String> props, Function<Map<String, String>, Object> factory, boolean autoConfig) {} // a bean definition

    static Map<String, Object> refresh(boolean userDefinesClock, Map<String, String> env) { // one application start
        List<Def> defs = new ArrayList<>();                                     // phase 1: definitions
        if (userDefinesClock) defs.add(new Def("istClock", Clock.class, Map.of("zone", "${APP_ZONE:Asia/Kolkata}"), p -> new Clock(p.get("zone")), false)); // the user's @Bean
        defs.add(new Def("orderService", OrderService.class, Map.of("currency", "${SHOP_CURRENCY:INR}"), p -> new OrderService(p.get("currency")), false)); // a scanned @Service
        defs.add(new Def("defaultClock", Clock.class, Map.of("zone", "UTC"), p -> new Clock(p.get("zone")), true)); // auto-configuration: @ConditionalOnMissingBean(Clock.class)
        System.out.println("  1. definitions: " + defs.stream().map(d -> d.name() + (d.autoConfig() ? " (auto-config, last)" : "")).toList()); // what was found

        List<Def> resolved = new ArrayList<>();                                 // phase 2: definition post-processors
        for (Def d : defs) {                                                    // each recipe
            boolean userHasType = defs.stream().anyMatch(o -> !o.autoConfig() && o.type() == d.type()); // the condition
            if (d.autoConfig() && userHasType) { System.out.println("  2. condition: " + d.name() + " skipped, a " + d.type().getSimpleName() + " bean already exists"); continue; } // back off
            Map<String, String> props = new LinkedHashMap<>();                  // resolved values
            for (var e : d.props().entrySet()) props.put(e.getKey(), resolve(e.getValue(), env)); // placeholder resolution
            if (!props.equals(d.props())) System.out.println("  2. placeholders: " + d.name() + " " + d.props() + " -> " + props); // show changes
            resolved.add(new Def(d.name(), d.type(), props, d.factory(), d.autoConfig())); // the edited recipe
        }                                                                       // end loop

        Map<String, Object> beans = new LinkedHashMap<>();                      // phase 4: create the singletons
        for (Def d : resolved) getBean(d, resolved, beans, "");                 // in registration order (dependencies on demand)
        return beans;                                                           // the running context
    }                                                                           // end refresh

    static Object getBean(Def d, List<Def> defs, Map<String, Object> beans, String indent) { // create one bean, or return it
        if (beans.containsKey(d.name())) return beans.get(d.name());            // already a finished singleton
        System.out.println(indent + "  4. create " + d.name());                 // the lifecycle begins
        Object bean = d.factory().apply(d.props());                             // instantiate
        for (Field f : bean.getClass().getDeclaredFields())                     // BPP 1: AutowiredAnnotationBeanPostProcessor
            if (f.isAnnotationPresent(Inject.class)) {                          // an injection point
                Def depDef = defs.stream().filter(o -> f.getType().isAssignableFrom(o.type())).findFirst().orElseThrow(); // by type, among the definitions
                Object dep = getBean(depDef, defs, beans, indent + "    ");     // created on demand if needed
                try { f.setAccessible(true); f.set(bean, dep); } catch (IllegalAccessException e) { throw new IllegalStateException(e); } // inject
                System.out.println(indent + "      inject " + f.getName() + " = " + dep); // show it
            }                                                                   // end injection
        for (Method m : bean.getClass().getDeclaredMethods())                   // BPP 2: CommonAnnotationBeanPostProcessor
            if (m.isAnnotationPresent(PostConstruct.class)) { try { m.setAccessible(true); m.invoke(bean); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } } // init callback
        if (bean.getClass().isAnnotationPresent(Tx.class)) {                    // BPP 3: the auto-proxy creator
            Object target = bean;                                               // the raw bean
            bean = Proxy.newProxyInstance(Orders.class.getClassLoader(), bean.getClass().getInterfaces(), (p, m, a) -> { // wrap it
                System.out.println("      [tx begin] " + m.getName());         // before
                try { return m.invoke(target, a); } finally { System.out.println("      [tx commit] " + m.getName()); } // after
            });                                                                 // end proxy
            System.out.println(indent + "      wrapped in a transaction proxy"); // show it
        }                                                                       // end proxy step
        beans.put(d.name(), bean);                                              // a finished singleton
        return bean;                                                            // to the caller (maybe an injection)
    }                                                                           // end getBean

    static String resolve(String v, Map<String, String> env) {                  // ${NAME:default}
        if (!v.startsWith("${")) return v;                                      // a plain value
        String inner = v.substring(2, v.length() - 1); int colon = inner.indexOf(':'); // NAME and default
        String key = colon < 0 ? inner : inner.substring(0, colon);             // the name
        if (env.containsKey(key)) return env.get(key);                          // set: use it
        if (colon >= 0) return inner.substring(colon + 1);                      // the default
        throw new IllegalArgumentException("Could not resolve placeholder '" + key + "'"); // Spring's message
    }                                                                           // end resolve

    public static void main(String[] args) {                                    // entry point
        System.out.println("start 1: the application defines its own Clock, SHOP_CURRENCY=EUR"); // first start
        Map<String, Object> ctx = refresh(true, Map.of("SHOP_CURRENCY", "EUR")); // run it
        System.out.println("  beans: " + ctx.keySet());                         // what exists
        System.out.println("  call: " + ((Orders) ctx.get("orderService")).place("shoes")); // through the proxy
        System.out.println("start 2: no Clock of its own, no environment");     // second start
        ctx = refresh(false, Map.of());                                         // run it
        System.out.println("  beans: " + ctx.keySet());                         // the auto-configured clock exists
    }                                                                           // end main
}                                                                               // end class
```

```text
start 1: the application defines its own Clock, SHOP_CURRENCY=EUR
  1. definitions: [istClock, orderService, defaultClock (auto-config, last)]
  2. placeholders: istClock {zone=${APP_ZONE:Asia/Kolkata}} -> {zone=Asia/Kolkata}
  2. placeholders: orderService {currency=${SHOP_CURRENCY:INR}} -> {currency=EUR}
  2. condition: defaultClock skipped, a Clock bean already exists
  4. create istClock
  4. create orderService
      inject clock = Clock[zone=Asia/Kolkata]
      @PostConstruct: clock=Asia/Kolkata, currency=EUR
      wrapped in a transaction proxy
  beans: [istClock, orderService]
      [tx begin] place
      [tx commit] place
  call: shoes in EUR at Asia/Kolkata
start 2: no Clock of its own, no environment
  1. definitions: [orderService, defaultClock (auto-config, last)]
  2. placeholders: orderService {currency=${SHOP_CURRENCY:INR}} -> {currency=INR}
  4. create orderService
      4. create defaultClock
      inject clock = Clock[zone=UTC]
      @PostConstruct: clock=UTC, currency=INR
      wrapped in a transaction proxy
  beans: [defaultClock, orderService]
```

What the two starts show:
- **The auto-configured `defaultClock` backed off** in start 1 because the application defined a `Clock`. This only works because auto-configurations are processed **after** your own configuration; that's why `@ConditionalOnMissingBean` belongs on auto-configuration classes, not on your own `@Configuration` classes (where the result depends on the order of processing).
- **Placeholders were resolved before any bean existed**: `${SHOP_CURRENCY:INR}` became `EUR` from the environment, or the default `INR`.
- **Dependencies are created on demand**: in start 2, `orderService` comes first, and creating it triggers `defaultClock` in the middle, exactly as `getBean` recursion does in Spring. Creation order follows dependencies, not the order you declared things, so never rely on declaration order; use a real dependency (or `@DependsOn`, section 13).
- Injection, `@PostConstruct` and the proxy were each done by a separate plug-in. In real Spring you can write your own `BeanPostProcessor` the same way (for example, to wrap every bean of a type in a metrics proxy), but most needs are covered by aspects (`@Aspect`) and events.

## 13. Startup and shutdown order: `@Lazy`, `@DependsOn`, lifecycle phases
> **In one line:** singletons are created at startup in an order driven by their dependencies (not by declaration), `@Lazy` beans wait until first use, `SmartLifecycle` beans start in rising phase order and stop in falling order, and at shutdown every bean is destroyed before the beans it depends on.
>
> **Picture:** setting up a stage: the floor goes in before the furniture, the furniture before the actors; the lights come on last and go off first; at the end the actors leave before the furniture is carried out.

| Tool | Effect |
|---|---|
| `@Lazy` on a bean | Not created at startup; created on first use. On an injection point: a lazy proxy is injected instead |
| `spring.main.lazy-initialization=true` | Every bean lazy: faster startup, but configuration errors appear at the first request instead of at startup, and the first request is slow |
| `@DependsOn("dataSource")` | Create `dataSource` first (and destroy this bean before it), even without a real reference: for side effects such as database migrations |
| `SmartLifecycle` with `getPhase()` | `start()` after all singletons exist, lowest phase first; `stop()` at shutdown, highest phase first, before any bean is destroyed. Boot's web server and graceful shutdown are lifecycle beans in late phases, so the server stops taking requests first |
| `@PreDestroy` / `destroy()` | Called at `context.close()` (Boot registers a JVM shutdown hook), dependents first |

A simulation of startup and shutdown for a small shop application:

```java
import java.util.*;                                                             // maps, lists, sets

public class StartStop {                                                        // creation, lifecycle phases and destruction
    record Def(String name, List<String> deps, boolean lazy, boolean prototype, Integer phase) {} // a bean definition
    static Def d(String name, String... deps) { return new Def(name, List.of(deps), false, false, null); } // a plain singleton
    final Map<String, Def> defs = new LinkedHashMap<>();                        // registration (scan) order
    final List<String> finished = new ArrayList<>();                            // disposable beans, in the order they finished
    final Map<String, Set<String>> dependents = new HashMap<>();                // who depends on whom (dependentBeanMap)
    int prototypes = 0;                                                         // prototype instances handed out

    String getBean(String name) {                                               // create on demand
        Def def = defs.get(name);                                               // the recipe
        if (def.prototype()) return name + "#" + (++prototypes);                // a new one every time, never tracked
        if (finished.contains(name)) return name;                               // an existing singleton
        for (String dep : def.deps()) {                                         // dependencies first
            dependents.computeIfAbsent(dep, k -> new LinkedHashSet<>()).add(name); // remember the edge
            getBean(dep);                                                       // create the dependency
        }                                                                       // end dependencies
        finished.add(name);                                                     // finished: registered for destruction
        return name;                                                            // the singleton
    }                                                                           // end getBean

    final Set<String> destroyed = new LinkedHashSet<>();                        // destruction order
    void destroy(String name) {                                                 // destroyBean: dependents first
        if (destroyed.contains(name)) return;                                   // only once
        for (String dep : dependents.getOrDefault(name, Set.of())) destroy(dep); // beans that need this one go first
        destroyed.add(name);                                                    // now this one
    }                                                                           // end destroy

    public static void main(String[] args) {                                    // entry point
        StartStop ctx = new StartStop();                                        // the container
        for (Def def : List.of(                                                 // registration order, as scanning found them
                d("orderService", "orderRepo"),                                 // needs the repository
                d("flywayMigrator", "dataSource"),                              // @DependsOn("dataSource")
                new Def("kafkaListener", List.of("orderService"), false, false, 0), // SmartLifecycle, phase 0
                new Def("webServer", List.of("orderService"), false, false, 100), // SmartLifecycle, a later phase
                d("dataSource"),                                                // the connection pool
                d("orderRepo", "dataSource"),                                   // needs the pool
                new Def("reportService", List.of("orderRepo"), true, false, null), // @Lazy
                new Def("cart", List.of(), false, true, null)))                 // @Scope("prototype")
            ctx.defs.put(def.name(), def);                                      // register

        for (Def def : ctx.defs.values())                                       // preInstantiateSingletons
            if (!def.lazy() && !def.prototype()) ctx.getBean(def.name());       // only eager singletons
        System.out.println("created at startup:   " + ctx.finished);           // dependency-driven order
        List<Def> lifecycle = ctx.defs.values().stream().filter(x -> x.phase() != null).sorted(Comparator.comparing(Def::phase)).toList(); // SmartLifecycle beans
        System.out.println("start(), low phase first:  " + lifecycle.stream().map(x -> x.name() + "(" + x.phase() + ")").toList()); // start order
        System.out.println("first use of cart:    " + ctx.getBean("cart") + ", " + ctx.getBean("cart")); // prototypes
        System.out.println("first use of report:  " + ctx.getBean("reportService") + " (created now, lazily)"); // lazy
        System.out.println("-- context.close() --");                            // shutdown
        System.out.println("stop(), high phase first:  " + lifecycle.reversed().stream().map(x -> x.name() + "(" + x.phase() + ")").toList()); // stop order
        List<String> reverse = new ArrayList<>(ctx.finished); Collections.reverse(reverse); // destroySingletons: reverse of finishing
        for (String name : reverse) ctx.destroy(name);                          // each with its dependents first
        System.out.println("destroyed:            " + ctx.destroyed);           // dependents before dependencies
        System.out.println("never destroyed:      cart#1, cart#2 (prototypes)"); // no callbacks for prototypes
    }                                                                           // end main
}                                                                               // end class
```

```text
created at startup:   [dataSource, orderRepo, orderService, flywayMigrator, kafkaListener, webServer]
start(), low phase first:  [kafkaListener(0), webServer(100)]
first use of cart:    cart#1, cart#2
first use of report:  reportService (created now, lazily)
-- context.close() --
stop(), high phase first:  [webServer(100), kafkaListener(0)]
destroyed:            [reportService, webServer, kafkaListener, flywayMigrator, orderService, orderRepo, dataSource]
never destroyed:      cart#1, cart#2 (prototypes)
```

What to notice:
- `orderService` is registered first but finishes after `dataSource` and `orderRepo`, because dependencies come first.
- `reportService` (lazy) wasn't created at startup, so a broken configuration in it would only show up at its first use. It joins the shutdown list when it's finally created, and it's destroyed before `orderRepo`, which it uses.
- `webServer` starts last and stops first, while `orderService` is still alive, so in-flight requests can finish. That's the idea behind Boot's graceful shutdown (`server.shutdown=graceful`, the default since Boot 3.4, with `spring.lifecycle.timeout-per-shutdown-phase` defaulting to 30 seconds).
- `dataSource` is destroyed last: every `@PreDestroy` that needs the database still has it.

## 14. Seeing and testing the container in a real application
> **In one line:** when wiring goes wrong, read the exception's name (it tells you which rule failed), list beans with `/actuator/beans`, read the conditions report, and test configuration in milliseconds with `ApplicationContextRunner`.
>
> **Picture:** the stage manager's call sheet on the wall: who is in tonight's cast, who replaced whom, and why the understudy didn't go on.

| Exception | Rule that failed | Usual fix |
|---|---|---|
| `NoSuchBeanDefinitionException` / "required a bean of type 'X' that could not be found" | Step 0 of section 6: no candidate | The class isn't scanned (package outside the main class's), a missing starter, a `@Profile` or condition that excluded it |
| `NoUniqueBeanDefinitionException` | Section 6: several candidates, nothing decided | `@Primary`, `@Qualifier`, or remove a duplicate |
| `BeanCurrentlyInCreationException` / "form a cycle" | Section 7 | Break the cycle (a third bean, an event) |
| `BeanNotOfRequiredTypeException` | A JDK proxy injected where the class is required (section 8) | Inject the interface, or keep class-based proxies |
| `BeanDefinitionOverrideException` | Two definitions with the same name (Boot forbids overriding) | Rename one; check for a duplicate `@Bean` method name |
| `UnsatisfiedDependencyException` | A wrapper: read its "nested exception" for the real cause | Read the innermost cause first |
| `BeanCreationException` | The bean's constructor, `@PostConstruct` or factory method threw | The stack trace's "Caused by" at the bottom |

Commands and endpoints (not run here):
- `/actuator/beans` (with `management.endpoints.web.exposure.include=beans`) lists every bean with its scope, type, resource and dependencies.
- `--debug` or `debug=true` prints the **conditions evaluation report**: every auto-configuration that matched or didn't, and why (for example, `@ConditionalOnMissingBean (types: java.time.Clock; SearchStrategy: all) found beans of type 'java.time.Clock' istClock`).
- `/actuator/conditions` shows the same report over HTTP.

`ApplicationContextRunner` starts a tiny context (no web server, no scanning) for one configuration, which makes it ideal for testing conditions and wiring. It's in `spring-boot-test`, so it's available with any Boot test starter:

```java
// not run: Spring isn't installed
import org.springframework.boot.test.context.runner.ApplicationContextRunner;   // a context per test, in milliseconds
import org.junit.jupiter.api.Test;                                              // JUnit 5
import static org.assertj.core.api.Assertions.assertThat;                       // fluent assertions

class ClockConfigTest {                                                         // tests the back-off rule from section 12
    private final ApplicationContextRunner runner = new ApplicationContextRunner() // the base setup
        .withUserConfiguration(DefaultClockConfig.class);                       // the configuration under test

    @Test void providesUtcClockByDefault() {                                    // no user Clock
        runner.run(ctx -> assertThat(ctx).hasSingleBean(java.time.Clock.class)  // exactly one Clock
                                         .hasBean("defaultClock"));              // and it's ours
    }                                                                           // end test

    @Test void backsOffWhenUserDefinesClock() {                                 // the user brings one
        runner.withBean("istClock", java.time.Clock.class, java.time.Clock::systemDefaultZone) // register a user bean
              .run(ctx -> assertThat(ctx).hasSingleBean(java.time.Clock.class)  // still exactly one
                                         .doesNotHaveBean("defaultClock"));      // the default backed off
    }                                                                           // end test

    @Test void failsClearlyOnBadProperty() {                                    // a startup failure is a result too
        runner.withPropertyValues("shop.clock.zone=Mars/Olympus")               // an invalid zone
              .run(ctx -> assertThat(ctx).hasFailed());                         // the context didn't start
    }                                                                           // end test
}                                                                               // end class
```

## 15. Common mistakes
> **In one line:** most container bugs are a proxy that isn't there (self-calls, `final`, `private`, `@PostConstruct`), a scope that leaks state, or two beans where Spring can't choose.
>
> **Picture:** an actor who skips the microphone check and wonders why nobody hears him.

| Mistake | What goes wrong | Fix |
|---|---|---|
| Calling a `@Transactional` method from the same class | No transaction (no proxy on `this` calls) | Move it to another bean (section 10) |
| `@Transactional` on a `private` or `final` method | Silently ignored; a `final` method may even see `null` fields | Make it public (or protected) and non-final |
| Calling your own `@Transactional`/`@Cacheable` method in `@PostConstruct` | No proxy exists yet | `ApplicationRunner` or `ApplicationReadyEvent` |
| Injecting a prototype into a singleton | One shared instance: state leaks between users | `ObjectProvider<T>`, `@Lookup`, or a scoped proxy |
| Mutable fields in a singleton service | Race conditions under load | Keep state in local variables, the database, or a thread-safe structure |
| Two beans of one type, no `@Primary` | `NoUniqueBeanDefinitionException` at startup | `@Primary` for the usual one, `@Qualifier` where needed |
| Relying on a parameter name to pick a bean | A rename silently switches beans | An explicit `@Qualifier` |
| `@Qualifier("urlShortener")` for class `URLShortener` | Not found: the bean is named `URLShortener` | Name it explicitly: `@Component("urlShortener")` |
| Calling `@Bean` methods from each other in a `@Component` class | A new object per call (three connection pools) | `@Configuration`, or better, `@Bean` method parameters |
| Constructor injection cycle | Startup fails | Redesign; a third bean or an event |
| Turning on `allow-circular-references` to "fix" a cycle | Fragile startup that depends on creation order; raw-version errors with some proxies | Redesign |
| A `final` class (or a Kotlin class) that needs a proxy | Startup fails or the advice is missing | Non-final class, or the `kotlin-spring` plugin |
| Injecting `DefaultOrderService` while JDK proxies are on | `BeanNotOfRequiredTypeException` | Inject the interface; keep Boot's class-based default |
| Expecting `@PreDestroy` on prototype beans | Never called | Clean up yourself, or use a different scope |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check declarations, names, scopes, selection, cycles, proxies, lifecycle and tests before wiring changes go to review.
>
> **Picture:** the stage manager's checklist before the curtain goes up.

- [ ] **Declaration:** own classes use stereotypes; library objects and multi-instance beans use `@Bean` methods with parameters; configuration classes are `@Configuration(proxyBeanMethods = false)` unless they call `@Bean` methods directly.
- [ ] **Names:** any bean that is selected by name has an explicit name; no two `@Bean` methods share a name.
- [ ] **Injection style:** constructor injection with `final` fields; no field injection in production code.
- [ ] **Scope:** services are stateless singletons; prototypes are reached through `ObjectProvider`; request/session beans are only used inside requests.
- [ ] **Selection:** every type with several beans has one `@Primary` (or `@Fallback` defaults), and specific uses carry `@Qualifier`.
- [ ] **Cycles:** none; `spring.main.allow-circular-references` stays `false`.
- [ ] **Proxies:** every `@Transactional`/`@Async`/`@Cacheable`/`@PreAuthorize` method is public, non-final, non-static, called from another bean, and not from `@PostConstruct`.
- [ ] **Lifecycle:** `@PostConstruct` work is short; heavy warm-up runs in `ApplicationRunner`; resources are released in `@PreDestroy`; graceful shutdown is configured with a sensible timeout.
- [ ] **Conditions:** your own auto-configuration uses `@ConditionalOnMissingBean` and is registered in `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`, not component-scanned.
- [ ] **Tests:** `ApplicationContextRunner` tests cover back-off and failure cases; one `@SpringBootTest` proves the full context starts.

## 17. Interview questions with answers
> **In one line:** container questions check that you know the lifecycle, the scopes, how Spring picks a bean, how cycles are handled and how proxies work.
>
> **Picture:** being asked to walk through the theatre's evening from the actors' arrival to locking up.

1. **What is a bean, and what's the difference between `BeanFactory` and `ApplicationContext`?** An object created and managed by the container. `BeanFactory` is the basic container (definitions, creation, injection); `ApplicationContext` extends it with events, internationalised messages, resource loading, environment and profiles, and automatic registration of post-processors. Applications always use an `ApplicationContext`.
2. **Walk through the bean lifecycle.** Instantiate (constructor) → populate (fields, setters) → `BeanNameAware`, `BeanClassLoaderAware`, `BeanFactoryAware` → `postProcessBeforeInitialization` (including `ApplicationContextAware` and `@PostConstruct`) → `afterPropertiesSet` → custom init method → `postProcessAfterInitialization` (proxies) → in use → at close: `@PreDestroy` → `destroy()` → custom destroy method.
3. **`@Component` vs `@Bean`?** `@Component` marks your own class for scanning; `@Bean` is a factory method in a configuration class, used for third-party classes, construction logic, or several beans of one type.
4. **What scopes exist, and what's the trap with prototypes?** Singleton (default), prototype, request, session, application (and websocket). A prototype injected into a singleton is created once, at injection; use `ObjectProvider`, `@Lookup` or a scoped proxy for a new instance each time. Prototypes get no destroy callbacks.
5. **Is a singleton bean thread-safe?** No. Spring creates one instance and shares it across all threads; it's thread-safe only if it has no mutable shared state.
6. **How does Spring choose between two beans of the same type?** Filter by type and qualifier (a qualifier also matches a bean name), then: a single `@Primary`, a single non-`@Fallback` bean, a bean whose name matches the parameter name, the lowest `@Priority`, otherwise `NoUniqueBeanDefinitionException`. (In Spring 6.2+ the name match comes before `@Priority`.)
7. **How does Spring resolve circular dependencies?** For field or setter injection of singletons it exposes an early reference through three caches (`singletonObjects`, `earlySingletonObjects`, `singletonFactories`); the factory can create an AOP proxy early. Constructor cycles can't be resolved. Boot forbids all cycles by default since 2.6 (`spring.main.allow-circular-references=false`).
8. **JDK dynamic proxy vs CGLIB proxy?** JDK proxies implement the bean's interfaces and work only through them; CGLIB proxies subclass the bean class, so they can be injected by class but can't intercept `final`, `private` or `static` methods and can't proxy `final` classes. Boot uses CGLIB by default (`spring.aop.proxy-target-class=true`).
9. **Why does `@Transactional` sometimes not work?** Self-invocation (a `this` call skips the proxy), a `private`/`final`/`static` method, calling it from `@PostConstruct`, the bean not being a Spring bean (`new`), catching the exception inside the method, or a checked exception (no rollback by default; Day 14).
10. **What's the difference between full and lite `@Configuration`?** Full mode (default) proxies the class so `@Bean` method calls return the container's singleton; lite mode (`proxyBeanMethods = false`, or `@Bean` in a `@Component`) calls methods directly, creating new objects. Prefer method parameters and lite mode.
11. **`BeanFactoryPostProcessor` vs `BeanPostProcessor`?** The first edits bean *definitions* before any bean is created (placeholders, conditions, `@Configuration` parsing); the second processes bean *instances* around initialization (injection, `@PostConstruct`, proxies).
12. **How does `@ConditionalOnMissingBean` let you override auto-configuration?** Auto-configurations are processed after user configuration, so when the condition is checked, your bean is already registered and the default backs off.
13. **What does `@Lazy` do, and what's the cost of global lazy initialization?** The bean is created on first use (or a lazy proxy is injected). Global lazy init speeds startup but moves configuration errors and first-call latency to runtime.
14. **In what order are beans destroyed?** Lifecycle beans stop first, highest phase first; then singletons are destroyed in reverse creation order, each one after the beans that depend on it. Prototypes aren't destroyed.
15. **How do you debug "required a bean of type X that could not be found"?** Check the package (scanning starts at the main class's package), the starter, `@Profile` and conditions (`--debug` conditions report), and whether the class is annotated; test the configuration with `ApplicationContextRunner`.

## 18. Scenario-based questions
> **In one line:** container problems from real projects, and the first thing to check.
>
> **Picture:** the stage manager's incident notebook.

1. **Users occasionally see another user's cart items.** A stateful object is shared: a prototype `Cart` injected into a singleton, or a mutable field in a singleton service. Make the service stateless, store the cart per user (session or database), and use `ObjectProvider` for true prototypes. Add a concurrency test.
2. **A bulk import should commit each row separately, but one bad row rolls back everything (or nothing is ever rolled back).** `importAll` calls `this.importOne`, so `importOne`'s `@Transactional(propagation = REQUIRES_NEW)` never applies. Move `importOne` to a separate bean and call it through the injected proxy.
3. **After upgrading Boot, startup fails with "The dependencies of some of the beans form a cycle".** Boot 2.6+ forbids cycles. Find the loop in the report, then extract the shared logic into a third bean or replace one direction with an application event. Setting `allow-circular-references=true` only hides it.
4. **The database connection count is three times what the pool size suggests.** Several `DataSource` instances exist: `@Bean` methods calling each other in a lite-mode class, or a library defining its own pool. List beans of type `DataSource` with `/actuator/beans`; use parameters instead of method calls.
5. **A team adds a second `RestClient` bean for a partner API, and unrelated services fail to start with `NoUniqueBeanDefinitionException`.** Every unqualified `RestClient` injection point is now ambiguous. Either mark the general client `@Primary`, or (Spring 6.2+) mark the new partner client `@Fallback`, so unqualified injection points keep getting the general one; then inject the partner client where it's needed with `@Qualifier("partnerClient")`.
6. **A Kotlin service's `@Transactional` methods never roll back.** Kotlin classes and methods are `final` by default, so the CGLIB proxy can't override them. Apply the `kotlin-spring` (all-open) compiler plugin, which opens classes annotated with Spring stereotypes and `@Transactional`.
7. **`@Cacheable` on a method has no effect: the database is hit every time.** The method is called from inside the same class (self-invocation skips the proxy), is private, or caching isn't enabled (`@EnableCaching`). Fix: call it through another bean, make it public, enable caching. Prevent: a test that calls twice and verifies the repository was called once.
8. **A bean's `@PreDestroy` never runs, so files stay locked after shutdown.** The bean is a prototype (Spring doesn't manage prototype destruction), or the JVM is killed with `kill -9`/OOM. Fix: make it a singleton, or close it yourself; send SIGTERM and allow time for graceful shutdown. Prevent: don't rely on shutdown hooks for data safety.
9. **`ClassCastException: com.sun.proxy.$Proxy123 cannot be cast to OrderServiceImpl`.** Code asks for the concrete class while a JDK interface proxy was created. Fix: inject the interface type, or switch to class-based proxies (Boot uses CGLIB by default; check `spring.aop.proxy-target-class` wasn't set to false). Prevent: depend on interfaces or on the class, consistently.
10. **An `@EventListener` method receives every event twice.** The listener bean exists twice (scanned and also declared as a `@Bean`), or events are published by two contexts (parent/child). Fix: remove the duplicate definition. Prevent: check `/actuator/beans` for duplicates after adding config classes.
11. **A singleton keeps growing in memory over days.** It holds a `HashMap` cache without a size limit or eviction (or a `ThreadLocal` that's never removed). Clue: a heap dump shows the map as the dominator. Fix: use a bounded cache (Caffeine with `maximumSize` and `expireAfterWrite`). Prevent: no unbounded collections in singletons.
12. **A `@Configuration` class with `proxyBeanMethods = false` suddenly creates two `ObjectMapper`s.** In "lite" mode one `@Bean` method calling another just runs the method again: a second instance. Fix: take the dependency as a parameter of the `@Bean` method instead of calling the method. Prevent: always pass beans as method parameters.

## 19. Practice tasks
> **In one line:** the practice set turns today's container rules into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** understudies rehearsing every scene before their first real show.

The [Day 12 practice set](day-12-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on 500 random inputs.

Extensions you can run with only the JDK:
1. Add `@Order` support to section 12's mini context so its post-processors run in a configurable order, and show that putting the proxy step before `@PostConstruct` breaks the init callback.
2. Extend section 9's generator to handle methods that throw checked exceptions and overloaded methods.
3. Add a `request` scope to section 5's program that runs two requests on two virtual threads at the same time, and show that each sees its own object.
4. Make section 7's container print Boot's cycle diagram (`┌─────┐ ... └─────┘`) for any cycle it detects, including longer ones (a → b → c → a).

## 20. Quick revision
> **In one line:** beans are created dependencies-first, called back in a fixed order, maybe wrapped in proxies, and destroyed dependents-first; proxies explain almost every "annotation doesn't work" bug.
>
> **Picture:** the one-page card you read on the bus before the interview.

- **Declare:** stereotypes for your classes, `@Bean` (with parameters) for the rest; names from the class (two capitals keep their case) or the method.
- **Lifecycle:** constructor → inject → aware → `@PostConstruct` → `afterPropertiesSet` → init method → **proxy** → use → `@PreDestroy` → `destroy` → destroy method.
- **Scopes:** singleton (shared, must be stateless), prototype (new per lookup, no destroy), request/session (through a scoped proxy).
- **Choosing:** qualifier/type filter → `@Primary` → non-`@Fallback` → parameter name → `@Priority` → error.
- **Cycles:** constructors never; fields only with early references from three caches; Boot forbids them by default.
- **Proxies:** JDK = interfaces only; CGLIB = subclass (Boot's default); no `final`/`private`/`static`; no self-calls; nothing during `@PostConstruct`.
- **`@Configuration`:** full mode proxies `@Bean` calls; lite mode doesn't; prefer parameters and `proxyBeanMethods = false`.
- **Plug-ins:** `BeanFactoryPostProcessor` edits definitions; `BeanPostProcessor` handles instances; auto-configuration comes last and backs off.
- **Order:** create dependencies first; lifecycle start low phase → high; stop high → low; destroy dependents first.

---

**Next:** [Day 12 practice problems](day-12-practice-problems.md), then [Day 13: validation and global exception handling](day-13-validation-and-errors.md): Bean Validation with `@Valid` and groups, custom constraints, and one consistent error format with `@ControllerAdvice` and `ProblemDetail`.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 12's proxy rules matched the Spring Framework reference (including protected and package-private `@Transactional` methods on class-based proxies since 6.0); the audit adds advice-ordering corners and runs two interceptor orders side by side.
>
> **Picture:** two envelopes around a letter: whichever envelope is outside is opened first and sealed last.

**More corners:**
- **Several advices on one bean share one proxy**; their order comes from `@Order`/`Ordered` on the advisors. `@Transactional` and `@Cacheable` default to the lowest precedence (`Ordered.LOWEST_PRECEDENCE`), so set `@EnableTransactionManagement(order = ...)` or `@EnableCaching(order = ...)` when the order matters.
- **`@Retryable` + `@Transactional` (Spring Framework 7):** the reference says the retry advice is applied outermost, so each attempt runs in its own transaction.
- **`publicMethodsOnly`:** registering `new AnnotationTransactionAttributeSource(true)` restores the pre-6.0 behaviour of ignoring non-public methods for every proxy type.
- **`final` classes and methods:** a CGLIB proxy can't subclass a `final` class (startup fails) or override a `final` method (the call goes straight to the proxy instance, whose fields are unset, so you can see `null` dependencies). Kotlin classes are final by default; the `kotlin-spring` plugin opens them.
- **`AopContext.currentProxy()`** works only with `@EnableAspectJAutoProxy(exposeProxy = true)`; prefer moving the method to another bean or injecting `self` lazily.
- **`@Async` and `@Transactional` on the same method:** the async proxy hands the call to another thread, and the transaction starts on that thread, so the caller's transaction is not shared.

**Internals, run on JDK 21:** a repository call that fails twice and then succeeds, wrapped by a retry interceptor and a transaction interceptor in both possible orders, built with `java.lang.reflect.Proxy`.

```java
import java.lang.reflect.*;                                                     // Proxy, InvocationHandler
import java.util.*;                                                             // List, ArrayList

public class AdviceOrder {                                                      // which interceptor is outermost matters
    interface Repo { String save(); }                                           // the proxied interface
    static List<String> log = new ArrayList<>();                                // what happened, in order
    static int calls;                                                           // how many times the real method ran
    static Repo target() {                                                      // the real bean: fails on calls 1 and 2
        return () -> { calls++; if (calls < 3) throw new IllegalStateException("deadlock"); return "saved"; }; // third call succeeds
    }
    static Repo tx(Repo inner) {                                                // transaction interceptor
        return (Repo) Proxy.newProxyInstance(Repo.class.getClassLoader(), new Class<?>[]{Repo.class}, (p, m, a) -> { // JDK proxy
            log.add("BEGIN");                                                   // start a transaction
            try { Object r = m.invoke(inner, a); log.add("COMMIT"); return r; } // success commits
            catch (InvocationTargetException e) { log.add("ROLLBACK"); throw e.getCause(); } // failure rolls back
        });
    }
    static Repo retry(Repo inner) {                                             // retry interceptor: up to 3 attempts
        return (Repo) Proxy.newProxyInstance(Repo.class.getClassLoader(), new Class<?>[]{Repo.class}, (p, m, a) -> { // JDK proxy
            for (int attempt = 1; ; attempt++) {                                // loop until success or out of attempts
                try { return m.invoke(inner, a); }                              // delegate inward
                catch (InvocationTargetException e) {                           // the inner layer threw
                    log.add("retry after attempt " + attempt);                  // note the retry
                    if (attempt == 3) throw e.getCause();                       // give up after 3
                }
            }
        });
    }
    static String run(String name, Repo chain) {                                // run one configuration
        log.clear(); calls = 0;                                                 // reset state
        String result;                                                          // what the caller gets
        try { result = chain.save(); } catch (Throwable t) { result = "failed: " + t.getMessage(); } // call through the proxies
        long begins = log.stream().filter("BEGIN"::equals).count();             // transactions started
        return "| " + name + " | " + calls + " | " + begins + " | " + String.join(", ", log) + " | " + result + " |"; // table row
    }
    public static void main(String[] args) {                                    // entry point
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Order (outer → inner) | Real calls | Transactions | Log | Caller gets |"); // header
        System.out.println("|---|---|---|---|---|");                           // separator
        System.out.println(run("retry → tx → repo", retry(tx(target()))));      // Spring Framework 7's order
        System.out.println(run("tx → retry → repo", tx(retry(target()))));      // the risky order
    }
}
```

```text
== DR1
| Order (outer → inner) | Real calls | Transactions | Log | Caller gets |
|---|---|---|---|---|
| retry → tx → repo | 3 | 3 | BEGIN, ROLLBACK, retry after attempt 1, BEGIN, ROLLBACK, retry after attempt 2, BEGIN, COMMIT | saved |
| tx → retry → repo | 3 | 1 | BEGIN, retry after attempt 1, retry after attempt 2, COMMIT | saved |
```

**Dry run 4: the same failing call under two advice orders** (copied from the output above)

| Order (outer → inner) | Real calls | Transactions | Log | Caller gets |
|---|---|---|---|---|
| retry → tx → repo | 3 | 3 | BEGIN, ROLLBACK, retry after attempt 1, BEGIN, ROLLBACK, retry after attempt 2, BEGIN, COMMIT | saved |
| tx → retry → repo | 3 | 1 | BEGIN, retry after attempt 1, retry after attempt 2, COMMIT | saved |

Reading it: with retry outside, every attempt gets a fresh transaction, so a deadlock victim (whose transaction the database already rolled back) can really try again. With the transaction outside, all three attempts share one transaction; on PostgreSQL the first error has already aborted it ("current transaction is aborted, commands ignored until end of transaction block"), so the "successful" third attempt would fail for real, and any partial writes from attempt 1 are still in the transaction.

**More scenarios:**
13. **A retried service method still fails with "current transaction is aborted" on PostgreSQL.** The retry runs inside the transaction. Put the retry outside (Spring Framework 7's `@Retryable` does this when combined with `@Transactional`; with older libraries, order the advisors or retry in a caller bean).
14. **A Kotlin service's `@Transactional` methods see `null` repositories.** Kotlin classes and methods are final, so the CGLIB proxy can't override them. Apply the `kotlin-spring` (all-open) compiler plugin.
