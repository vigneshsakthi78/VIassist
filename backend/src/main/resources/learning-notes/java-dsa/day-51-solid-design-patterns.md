# Day 51: SOLID and Core Design Patterns (Singleton variants, Factory, Builder, Strategy, Observer, Decorator)

## 1. Simple explanation
> **In one line:** SOLID is five rules of thumb that keep classes small, replaceable and easy to change, and design patterns are named, proven shapes of code for problems that keep coming back (one shared instance, choosing an algorithm at run time, building complex objects, reacting to events, adding behaviour without editing a class).
>
> **Picture:** building with LEGO. SOLID is the advice "use standard studs, keep each brick simple, don't glue bricks together". Design patterns are the famous building instructions: everyone recognises "a wheel assembly" or "a hinge", so you can say the name instead of explaining every brick.

```java
interface DiscountStrategy { long apply(long cents); }                 // STRATEGY: one interface, many algorithms
DiscountStrategy none = c -> c, blackFriday = c -> c * 70 / 100;       // each algorithm is a lambda
Order order = Order.builder().id("o-1").amountCents(10_000).build();   // BUILDER: readable construction with validation
long toPay = blackFriday.apply(order.amountCents());                   // 7000: the caller picks the algorithm
InputStream in = new BufferedInputStream(new FileInputStream("a.log")); // DECORATOR: Day 50's streams wrap each other
```

| Idea | What it is | Example |
|---|---|---|
| **SOLID** | Five design principles: Single responsibility, Open/closed, Liskov substitution, Interface segregation, Dependency inversion | a service that depends on an interface, not a concrete class |
| **Design pattern** | A reusable solution shape with a name (from the 1994 "Gang of Four" book) | Singleton, Factory, Builder, Strategy, Observer, Decorator |
| **Creational patterns** | How objects get created | Singleton, Factory, Builder |
| **Behavioural patterns** | How objects talk and share work | Strategy, Observer |
| **Structural patterns** | How objects are combined | Decorator (also Adapter, Proxy) |
| **Coupling** | How much one class depends on another's details | `new MySqlRepo()` inside a service = tight coupling |
| **Cohesion** | How focused one class is on one job | a `PdfInvoiceRenderer` that only renders PDFs |

Where you meet it at work: Spring beans are singletons created by factories and wired by dependency inversion; `@Transactional` works through proxies; Java's I/O is a tower of decorators; `Comparator` is a strategy; listeners and event buses are observers; Lombok's `@Builder` and records with builders are everywhere. And in interviews: "explain SOLID with examples", "write a thread-safe singleton", "what's the difference between Strategy and State / Decorator and Proxy?", and "refactor this `switch` into something open for extension".

## 2. Key definitions
> **In one line:** the words used when talking about design, each with a plain meaning and an example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Abstraction** | Depending on *what* something does, not *how* | `PaymentGateway` interface instead of `StripeClient` |
| **Polymorphism** | One call, different behaviour depending on the real object (Day 11) | `shape.area()` on circles and squares |
| **Composition over inheritance** | Build behaviour by holding objects, not by extending classes | a `Car` *has an* `Engine`; a decorator *wraps* a stream |
| **Dependency injection (DI)** | Dependencies are passed in (constructor), not created inside | `new OrderService(repo, clock)` |
| **Inversion of control (IoC)** | A framework creates and wires your objects and calls your code | the Spring container |
| **Lazy initialisation** | Create something only when it's first needed | the holder-class singleton |
| **Thread-safe publication** | Making sure other threads see a fully built object (Day 48) | `volatile`, final fields, class initialisation |
| **Immutable object** | Can't change after construction (Day 47) | records, built objects without setters |
| **Fluent interface** | Methods return `this` so calls chain | `builder.id("o-1").amount(5).build()` |
| **Callback / listener** | An object you register so someone calls you back later | `button.addActionListener(e -> ...)` |
| **God class** | One huge class that does everything; violates SRP | `OrderManager` with 4,000 lines |
| **Anti-pattern** | A common "solution" that causes more problems than it solves | singletons as global mutable state |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Interface** | A list of methods a class promises to have, with no (or only default) code | `interface PriceService { long price(String sku); }` |
| **Concrete class** | A real class you can `new`, as opposed to an interface or abstract class | `DbPrices` |
| **Subject** | In Observer, the object that has news and tells its listeners | `OrderEvents` |
| **Subscribe / unsubscribe** | Put yourself on, or take yourself off, the subject's list | `events.subscribe(l)` |
| **Wrapper** | An object that holds another object and passes calls on to it | `new Cached(db)` |
| **Delegate** | Hand a call on to another object to do the real work | `return inner.price(s);` |
| **Proxy** | A stand-in object with the same interface that controls access to the real one | Spring's `@Transactional` bean |
| **Dynamic proxy** | A proxy class the JDK writes at run time for any interface you name | `Proxy.newProxyInstance(...)` |
| **Self-invocation** | A method calling another method of the same object through `this`, skipping any wrapper | `twice()` calling `hello()` |
| **Reflection** | Code that looks at and calls classes, fields and constructors by name at run time | `getDeclaredConstructor().setAccessible(true)` |
| **Serialization** | Turning an object into bytes (and back) | `ObjectOutputStream.writeObject(x)` |
| **`readResolve`** | A special private method that lets deserialization return an existing object instead of the new copy | `return INSTANCE;` |
| **Class initialisation** | The moment the JVM runs a class's `static` blocks and field setters, once per class | on first `get()` in the holder idiom |
| **Compile-time constant** | A `static final` primitive or `String` set to a literal; the compiler copies its value into callers | `static final int ANSWER = 42;` |
| **`ExceptionInInitializerError`** | What you get when a `static` block throws; every later use gives `NoClassDefFoundError` | a singleton whose config file is missing |
| **Classloader** | The part of the JVM that loads classes; two classloaders can load "the same" class twice | two WARs on one WildFly |
| **Happens-before** | Java's rule for when one thread is guaranteed to see another thread's writes (Day 48) | a `volatile` write, then a read |
| **Registry** | A map from a name to the thing (or constructor) that handles it | `Map.of("card", CardGateway::new)` |
| **Optional operation** | A method an interface lists but lets a class refuse with `UnsupportedOperationException` | `List.of("a").add("b")` |
| **View** | A live window onto another collection; changes to the original show through | `Collections.unmodifiableList(list)` |
| **Defensive copy** | A private copy taken so that outside code can't change your data later | `List.copyOf(members)` |
| **Fail-fast iterator** | An iterator that throws `ConcurrentModificationException` when it notices the list changed | `ArrayList` in a for-each |
| **Snapshot iterator** | An iterator that walks the array as it was when the loop started | `CopyOnWriteArrayList` |
| **Lapsed listener** | A listener nobody uses any more but the subject still holds: a leak | a closed screen still subscribed |
| **Weak reference** | A reference the garbage collector ignores when deciding what to keep (Day 49) | `new WeakReference<>(listener)` |
| **Comparator** | A small strategy object that says which of two things comes first | `Comparator.comparingInt(String::length)` |
| **Template method** | A base class fixes the steps; subclasses fill in some of them | `AbstractList` asks you only for `get` and `size` |
| **Adapter** | A wrapper that makes one interface look like another | `InputStreamReader`: bytes in, chars out |
| **YAGNI / KISS** | "You aren't gonna need it" / "keep it simple": don't add flexibility before it's needed | an `if` instead of a strategy map for two cases |

## 3. SOLID, one principle at a time
> **In one line:** each SOLID letter is a test you can apply to a class: does it have one reason to change (S), can it be extended without editing (O), can subclasses replace parents safely (L), are interfaces small (I), and does it depend on abstractions (D)?
>
> **Picture:** a well-run kitchen. Each cook has one station (S); a new dish is a new recipe card, not a rebuilt kitchen (O); any trained cook can cover any station of their rank (L); the dessert chef isn't handed the fish manual (I); cooks ask for "a sharp knife", not "the knife from shop X" (D).

| Letter | Principle | Violation smell | Fix |
|---|---|---|---|
| **S** | Single Responsibility: one reason to change | `InvoiceService` computes totals **and** renders PDFs **and** sends emails | split into `InvoiceCalculator`, `InvoiceRenderer`, `InvoiceMailer` |
| **O** | Open/Closed: open for extension, closed for modification | a `switch (type)` that grows with every new payment type | an interface + one class (or lambda) per type, chosen from a map (Strategy) |
| **L** | Liskov Substitution: a subtype must work wherever its parent is expected | `Square extends Rectangle` breaks `setWidth`; a subclass throws `UnsupportedOperationException` | don't inherit; model separately or use a common read-only interface |
| **I** | Interface Segregation: many small interfaces beat one fat one | `Worker { work(); eat(); }` forces `Robot` to implement `eat()` | split into `Workable`, `Eatable` |
| **D** | Dependency Inversion: depend on abstractions; high-level code doesn't `new` low-level details | `OrderService` does `new MySqlOrderRepository()` | inject an `OrderRepository` interface through the constructor |

**Open/closed, before and after:**
```java
// BEFORE: every new type means editing (and re-testing) this method
long fee(String type, long cents) {                                    // closed to extension
    switch (type) {                                                    // grows forever
        case "CARD": return cents * 2 / 100;                           // 2 %
        case "UPI":  return 0;                                         // free
        default: throw new IllegalArgumentException(type);             // unknown type
    }
}
// AFTER: a new type is one new map entry; fee() never changes
Map<String, LongUnaryOperator> FEES = Map.of(                          // strategies by key
    "CARD", c -> c * 2 / 100,                                          // 2 %
    "UPI",  c -> 0);                                                   // free
long fee(String type, long cents) {                                    // closed to modification
    LongUnaryOperator f = FEES.get(type);                              // look up the strategy
    if (f == null) throw new IllegalArgumentException(type);           // unknown type
    return f.applyAsLong(cents);                                       // run it
}
```

**Dry run: why `Square extends Rectangle` breaks Liskov (the test was written for rectangles)**

| Step | Code in the test | Rectangle | Square (overrides both setters to keep sides equal) |
|---|---|---|---|
| 1 | `r.setWidth(5)` | 5 × 0 | 5 × 5 |
| 2 | `r.setHeight(4)` | 5 × 4 | **4 × 4** (setting the height also changed the width) |
| 3 | `assert r.area() == 20` | 20 ✅ | **16 ❌** |

The `Square` is a correct square, but not a correct `Rectangle`: code written for rectangles breaks when handed one. Section 11 runs this.

**Corners:**
- **SRP is about reasons to change, not "one method per class".** A class with ten methods that all change for the same reason (the invoice layout) is fine.
- **Open/closed doesn't mean "never edit code".** It means the *common* kind of change (a new payment type, a new report format) shouldn't require editing tested core logic.
- **LSP also covers behaviour:** a subclass must not strengthen preconditions (accept less), weaken postconditions (promise less) or throw new unchecked exceptions for valid input. `Collections.unmodifiableList` throwing on `add` is the famous borderline case: the `List` interface marks `add` as an *optional operation*, so it is allowed by the written contract, yet it still surprises code that expected a modifiable list (`List.of(...)` behaves the same way; section 16b, trace 3).
- **ISP in Java** often shows up as default methods misused to hide fat interfaces, or as "marker" methods that throw `UnsupportedOperationException`.
- **DIP ≠ a DI framework.** Passing an interface through a constructor is dependency inversion; Spring just automates the wiring. Constructor injection also makes dependencies `final` and tests easy (pass a fake).

## 4. Singleton: one instance, and the five ways to write it
> **In one line:** a singleton guarantees a class has exactly one instance and gives a global way to reach it; the hard parts are creating it safely when several threads ask at once and stopping reflection or serialization from making a second one.
>
> **Picture:** a country's president: there is exactly one at a time, everyone knows how to address the office, and the constitution (the code) must stop two people from being sworn in on the same day.

| Variant | Lazy? | Thread-safe? | Notes |
|---|---|---|---|
| **Eager:** `private static final X INSTANCE = new X();` | no (created when the class initialises) | yes (class initialisation is thread-safe) | simplest; fine when creation is cheap |
| **Lazy, `synchronized getInstance()`** | yes | yes | every call takes a lock (usually cheap, but contended under load) |
| **Double-checked locking** (`volatile` field) | yes | yes, **only with `volatile`** | the lock is taken only during creation |
| **Holder class** (initialisation-on-demand) | yes | yes (the JVM's class init lock) | lazy without any explicit locking: the usual best choice for classes |
| **`enum` with one constant** | no (created when the enum initialises) | yes | also safe against reflection and serialization: Joshua Bloch's recommendation |

```java
public final class Config {                                            // DOUBLE-CHECKED LOCKING
    private static volatile Config instance;                           // volatile: no half-built object can be seen
    private Config() { }                                               // nobody else can call new
    public static Config get() {                                       // the global access point
        Config c = instance;                                           // one volatile read on the fast path
        if (c == null) {                                               // 1st check, no lock
            synchronized (Config.class) {                              // only while it might still be missing
                c = instance;                                          // 2nd check, under the lock
                if (c == null) instance = c = new Config();            // create exactly once
            }
        }
        return c;                                                      // the one instance
    }
}

public final class Registry {                                          // HOLDER CLASS (lazy, lock-free)
    private Registry() { }                                             // private constructor
    private static class Holder { static final Registry I = new Registry(); } // initialised on first use of Holder
    public static Registry get() { return Holder.I; }                  // first call triggers Holder's class init
}

public enum Clock { INSTANCE; long now() { return System.currentTimeMillis(); } } // ENUM: one constant, the JVM enforces it
```

**Dry run: double-checked locking WITHOUT `volatile` (why it can break)**

| Step | Thread A | Thread B | `instance` |
|---|---|---|---|
| 1 | sees null, takes the lock | | null |
| 2 | starts `new Config()`: allocates memory | | null |
| 3 | the JIT/CPU may publish the reference **before** the constructor finishes (reordering) | | → a half-built object |
| 4 | | 1st check: `instance != null` → returns it **without locking** | → half-built |
| 5 | | reads a field that the constructor hasn't set yet: 0 / null | |
| 6 | constructor finishes | (too late) | → complete |

With `volatile`, the write in step 3 can't be reordered before the constructor's writes, and thread B's read sees either null or the complete object (the happens-before rule from Day 48).

**How singletons get broken, and the defences:**
- **Reflection:** `Constructor.setAccessible(true)` then `newInstance()` calls the private constructor again. Defence: throw from the constructor if an instance already exists, or use an `enum` (reflection refuses to create enum constants: `IllegalArgumentException: Cannot reflectively create enum objects`). Section 11 shows both.
- **Serialization:** deserializing creates a new object. Defence: `private Object readResolve() { return INSTANCE; }`, or an `enum`.
- **Cloning:** don't implement `Cloneable` (or throw `CloneNotSupportedException`).
- **Several classloaders:** each classloader (two WARs on one WildFly) gets its **own** "singleton". A singleton is one per class per classloader, not one per JVM.

**Corners:**
- **A singleton is global state.** It hides dependencies (any method can call `Config.get()`) and makes tests share state. Prefer one instance created at start-up and **injected** (what Spring does: its beans are singletons per container, not GoF singletons).
- **Mutable singletons need thread safety** for their own state too: the pattern only makes creation safe.
- **Lazy isn't always better.** Eager creation fails fast at start-up instead of on the first request at 3 AM.

## 5. Factory: let something else decide which class to create
> **In one line:** a factory is a method or object whose job is to create objects, so callers ask for "a parser for CSV" instead of writing `new CsvParser()`, and the choice of concrete class lives in one place.
>
> **Picture:** ordering at a restaurant. You say "one vegetarian thali" (what you want); the kitchen decides which cook, which pans and which ingredients (the concrete classes).

| Kind | Shape | JDK / framework examples |
|---|---|---|
| **Static factory method** | `static X of(...)`, `valueOf`, `from`, `newInstance` instead of a public constructor | `List.of`, `Integer.valueOf` (can return cached objects!), `Path.of`, `Optional.of` |
| **Simple factory** | one method that picks a class from a parameter | `parserFor("csv")` returning `CsvParser` or `JsonParser` |
| **Factory method** (GoF) | a superclass defines `create()`, subclasses decide the concrete type | `Iterable.iterator()`, `Collection.stream()` |
| **Abstract factory** | an object that creates a whole family of related objects | `DocumentBuilderFactory`, JDBC `Connection` creating `Statement`s |
| **Registry factory** | a map from key to constructor reference: open for extension | `Map<String, Supplier<Parser>>` |

```java
interface Parser { List<String> parse(String text); }                  // what callers depend on
Map<String, Supplier<Parser>> PARSERS = Map.of(                        // a registry: key -> how to create
    "csv",  CsvParser::new,                                            // constructor references
    "json", JsonParser::new);                                          // add a format = add one line
static Parser parserFor(String format) {                               // the factory method
    Supplier<Parser> s = PARSERS.get(format.toLowerCase());            // look up
    if (s == null) throw new IllegalArgumentException("no parser for " + format); // fail clearly
    return s.get();                                                    // a NEW parser each call
}
```

**Corners:**
- **Static factories can have names** (`Duration.ofSeconds`, `ofMinutes`), can return a **subtype** or a **cached** instance (`Integer.valueOf(127) == Integer.valueOf(127)` is true, 128 isn't: Day 44's cache), and can return `Optional`.
- **A factory that returns `null`** for unknown keys moves the crash elsewhere. Throw, or return `Optional`.
- **Factory + DIP:** the factory is the one place that knows concrete classes; everything else uses the interface. Spring's container is a giant factory.

## 6. Builder: readable construction with validation
> **In one line:** a builder collects the parts of a complex object step by step with named methods, then `build()` validates them and creates an (often immutable) object in one go.
>
> **Picture:** ordering a custom pizza on an app: pick the base, then the sauce, then toppings in any order, and only when you press "Order" is the pizza checked ("you need a size!") and made.

**The problem it solves: telescoping constructors.** `new Order("o-1", "c-9", 10_000, "INR", null, true, false)`: which `boolean` is which? With a builder:

```java
public record Order(String id, String customer, long amountCents, String currency, boolean express) { // immutable result
    public static Builder builder() { return new Builder(); }          // entry point
    public static final class Builder {                                // mutable, used once
        private String id, customer, currency = "INR";                 // defaults live here
        private long amountCents; private boolean express;             // optional parts
        public Builder id(String v) { id = v; return this; }           // fluent: return this
        public Builder customer(String v) { customer = v; return this; } // named, any order
        public Builder amountCents(long v) { amountCents = v; return this; } // no positional mix-ups
        public Builder currency(String v) { currency = v; return this; } // override the default
        public Builder express(boolean v) { express = v; return this; } // optional flag
        public Order build() {                                         // validate everything once
            if (id == null || id.isBlank()) throw new IllegalStateException("id is required"); // required field
            if (amountCents <= 0) throw new IllegalStateException("amount must be positive"); // business rule
            return new Order(id, customer, amountCents, currency, express); // all-or-nothing creation
        }
    }
}
Order o = Order.builder().id("o-1").customer("c-9").amountCents(10_000).express(true).build(); // reads like a sentence
```

**Corners:**
- **Validate in `build()`** (or in the record's compact constructor, so every path is checked). A builder without validation just moves invalid objects around.
- **Builders are not thread-safe** and are meant to be used once. Don't share one between threads or reuse it to build two objects unless you copy its state.
- **When not to use one:** two or three required parameters → a constructor or static factory is clearer.
- **Lombok's `@Builder`** generates exactly this; in interviews, be able to write it by hand. Other JDK builders: `StringBuilder`, `HttpRequest.newBuilder()`, `Stream.builder()`, `Locale.Builder`.

## 7. Strategy: swap the algorithm, keep the caller
> **In one line:** Strategy puts each variant of an algorithm behind one interface, so the caller picks (or is given) a variant at run time instead of branching on a type code; in modern Java a strategy is usually just a lambda.
>
> **Picture:** a maps app: "fastest", "shortest" and "avoid tolls" are three route strategies. The navigation screen stays the same; only the route calculator changes.

```java
@FunctionalInterface interface ShippingCost { long cents(int grams, int km); } // the strategy interface
Map<String, ShippingCost> RATES = Map.of(                                      // the available strategies
    "standard", (g, km) -> 4_000 + g / 100,                                    // flat + weight
    "express",  (g, km) -> 9_000 + g / 50 + km * 10,                           // pricier, distance matters
    "pickup",   (g, km) -> 0);                                                 // free
long quote(String mode, int grams, int km) {                                   // the context: never changes
    return RATES.getOrDefault(mode, RATES.get("standard")).cents(grams, km);   // delegate to the chosen strategy
}
```

| You see | It's Strategy |
|---|---|
| `list.sort(Comparator.comparing(Order::amount))` | the comparator is the sorting strategy |
| `ThreadPoolExecutor(..., new CallerRunsPolicy())` | the rejection policy (Day 48) |
| `Collectors.groupingBy(key, downstream)` | the downstream collector |
| Spring `@Qualifier("upi") PaymentGateway` / `Map<String, PaymentGateway>` injection | strategies chosen by name |

**Corners:**
- **Strategy vs State:** in Strategy, the **caller** chooses the algorithm; in State, the object **switches itself** as its state changes (an order moving from NEW to PAID changes how `cancel()` behaves).
- **Strategy vs if/else:** two stable branches don't need a pattern. Use Strategy when variants keep being added, are configured at run time, or need separate tests.
- **Stateless strategies can be shared** (one lambda instance for all threads); a strategy with mutable fields must not be.

## 8. Observer: tell everyone who's interested
> **In one line:** a subject keeps a list of observers (listeners) and calls each of them when something happens, so the subject doesn't need to know who reacts or how.
>
> **Picture:** a newsletter: readers subscribe and unsubscribe; when an issue is published, the publisher sends it to the current list without knowing what each reader does with it.

```java
interface OrderListener { void onPaid(String orderId); }               // the observer interface
class OrderEvents {                                                    // the subject
    private final List<OrderListener> listeners = new CopyOnWriteArrayList<>(); // safe to change while notifying
    void subscribe(OrderListener l) { listeners.add(l); }              // register
    void unsubscribe(OrderListener l) { listeners.remove(l); }         // MUST be called, or it leaks (Day 49)
    void paid(String id) { for (OrderListener l : listeners) l.onPaid(id); } // notify everyone, in order
}
events.subscribe(id -> mailer.sendReceipt(id));                        // observers know about the subject...
events.subscribe(id -> stock.release(id));                             // ...the subject knows nothing about them
```

**Dry run: a listener unsubscribes itself during notification** (4 listeners; section 11 runs this)

| Step | With `ArrayList` | With `CopyOnWriteArrayList` |
|---|---|---|
| list | [mailer, oneShot, stock, audit], iterator cursor 0 | same, backing array v1 |
| notify mailer | ok, cursor 1 | ok (walking v1) |
| notify oneShot: it calls `unsubscribe(this)` | element removed, size 3, modCount changes; cursor 2 | `remove` copies to a new array v2 = [mailer, stock, audit]; the loop still walks v1 |
| `hasNext()`: cursor 2 < size 3 → `next()` | `next()` sees the changed modCount → **ConcurrentModificationException** (fail-fast, Day 44); stock and audit never hear about the payment | stock, then audit notified from v1 ✅ |
| next `paid()` | (crashed) | uses v2: oneShot is gone ✅ |

**The nastier case:** with only **3** listeners, removing the 2nd leaves size 2 and cursor 2, so `hasNext()` returns false and the loop **ends quietly**: no exception, and the last listener (stock) is simply skipped. Section 11 shows it. A silent skip is worse than a crash, so never rely on the CME to find this bug.

**Corners:**
- **Forgotten listeners leak** (the subject keeps them, and everything they reference, alive: Day 49). Unsubscribe in `close()`/`@PreDestroy`, or return a handle (`AutoCloseable subscription`).
- **A slow or throwing observer** blocks or breaks the others. Catch exceptions per listener, and run slow work asynchronously (an executor or a message queue).
- **Order of notification** is usually registration order, but don't rely on it for correctness.
- **Re-entrancy:** an observer that triggers another event during notification can cause loops. Guard against it.
- **Java's own versions:** `java.util.Observer` is deprecated (since Java 9). Use your own interface, `PropertyChangeSupport`, `java.util.concurrent.Flow` (reactive streams), Spring `ApplicationEvent`s, or a message broker across services.

## 9. Decorator: add behaviour by wrapping
> **In one line:** a decorator implements the same interface as the object it wraps, forwards calls to it, and adds something before or after, so behaviours can be stacked at run time without subclassing every combination.
>
> **Picture:** a phone in a case with a screen protector and a ring holder: each layer adds a feature, the phone inside is unchanged, and you can add or remove layers freely.

```java
interface PriceService { long price(String sku); }                     // the shared interface
class DbPrices implements PriceService { public long price(String s) { return 1999; } } // the real thing (slow)
class Cached implements PriceService {                                 // decorator 1: caching
    private final PriceService inner; private final Map<String, Long> cache = new ConcurrentHashMap<>(); // wraps another PriceService
    Cached(PriceService inner) { this.inner = inner; }                 // composition, not inheritance
    public long price(String s) { return cache.computeIfAbsent(s, inner::price); } // add caching, then delegate
}
class Logged implements PriceService {                                 // decorator 2: logging
    private final PriceService inner; Logged(PriceService inner) { this.inner = inner; } // wraps another PriceService
    public long price(String s) { long p = inner.price(s); System.out.println(s + " -> " + p); return p; } // delegate, then log
}
PriceService svc = new Logged(new Cached(new DbPrices()));             // stack in any order you need
```

| Where Java uses it | The decorator | Adds |
|---|---|---|
| `java.io` (Day 50) | `BufferedInputStream`, `GZIPInputStream`, `InputStreamReader` | buffering, decompression, decoding |
| `java.util.Collections` | `unmodifiableList`, `synchronizedMap`, `checkedList` | read-only, locking, type checks |
| Servlets / Undertow | `HttpServletRequestWrapper`, filters | headers, logging, security |
| Spring / Jakarta EE | proxies around beans | transactions, security, caching (`@Transactional`, `@Cacheable`) |

**Corners:**
- **Order matters:** `Logged(Cached(db))` logs every call; `Cached(Logged(db))` logs only cache misses. Section 11 shows the difference.
- **Decorator vs inheritance:** with subclasses, *buffered + gzip + decoding* would need a class per combination; decorators combine at run time.
- **Decorator vs Proxy:** same structure; a decorator **adds** behaviour the client chooses, a proxy **controls access** (lazy loading, remote calls, security) and often hides that it's there. Spring's `@Transactional` proxy is both, in practice.
- **Self-invocation:** a method calling another method on `this` bypasses the wrapper. That's why `@Transactional` on a method called from the same class does nothing in Spring with its default proxy mode (AspectJ weaving, which changes the class itself, doesn't have this problem). Section 16b, trace 6, shows the same effect with a JDK dynamic proxy.
- **Identity and equality:** a decorated object is a different object: `equals`, `==` and `instanceof DbPrices` no longer hold.

## 10. Patterns you already use: a map of the JDK and frameworks
> **In one line:** you meet these patterns daily without naming them; recognising them helps you read framework code and answer "where have you used a design pattern?".
>
> **Picture:** learning the names of trees on your daily walk: the trees were always there, now you can talk about them.

| Pattern | In the JDK | In Spring / Jakarta EE / WildFly |
|---|---|---|
| Singleton | `Runtime.getRuntime()`, enum constants | singleton-scoped beans, `@Singleton` EJBs |
| Factory | `List.of`, `Calendar.getInstance()`, `DocumentBuilderFactory`, `Executors.newFixedThreadPool` | `BeanFactory`, `@Bean` methods, `FactoryBean` |
| Builder | `StringBuilder`, `HttpClient.newBuilder()`, `Stream.builder()` | `UriComponentsBuilder`, `ResponseEntity.ok().header(...)` |
| Strategy | `Comparator`, `RejectedExecutionHandler`, `Collector` | `PasswordEncoder`, `@Qualifier` beans, resolvers |
| Observer | `PropertyChangeListener`, `Flow.Subscriber`, GUI listeners | `ApplicationListener`, `@EventListener`, CDI `@Observes` |
| Decorator | `java.io` streams, `Collections.unmodifiable*` | servlet filters, bean proxies |
| Template method | `AbstractList` (you implement `get` and `size`), `InputStream.read(byte[])` built on `read()` | `JdbcTemplate`, `RestTemplate` callbacks |
| Adapter | `Arrays.asList`, `InputStreamReader` (bytes → chars) | `HandlerAdapter` |
| Proxy | `java.lang.reflect.Proxy` | `@Transactional`, `@Async`, JPA lazy loading |
| Iterator | `Iterator`, `Spliterator` | `Page`/`Slice` iteration |

## 11. How it works inside: running every pattern, and the attacks on it, on the real JVM
> **In one line:** the program below proves sections 3 to 9 on JDK 21: the holder class is initialised only on the first `get()`, reflection and serialization break a plain singleton but not a defended one or an enum, double-checked locking creates one instance under a 64-call race, strategies come from a map, observers crash or silently skip with `ArrayList` but not with `CopyOnWriteArrayList`, decorator order changes behaviour, the builder rejects bad input, the Square breaks LSP, and `Integer.valueOf` caches.
>
> **Picture:** a locksmith's demo: install each lock, then try to pick it in front of you.

What happens underneath:
- **Class initialisation is lazy and locked.** The JVM runs a class's `static` initialiser the first time the class is actively used (a static method call, a static field read, `new`), and holds an initialisation lock so only one thread runs it. The holder idiom rides on this: `Holder` is a separate class, so it isn't initialised until `get()` reads `Holder.I`.
- **Reflection** goes through `Constructor.newInstance`, which checks whether the class is an enum and throws `IllegalArgumentException` before any constructor runs. For normal classes, `setAccessible(true)` turns off the `private` check.
- **Serialization** builds a new object without calling your constructor, then, if the class has `readResolve()`, returns whatever that method returns. Enums are written as just their name and read back with `Enum.valueOf`.
- **`ArrayList`'s iterator** remembers `expectedModCount`; `next()` throws if the list's `modCount` changed, but `hasNext()` only compares `cursor != size`, which is why the 3-listener case ends quietly.

```java
import java.io.*;                                                    // serialization streams
import java.lang.reflect.*;                                          // Constructor, InvocationTargetException
import java.util.*;                                                  // List, Map, ArrayList
import java.util.concurrent.*;                                       // CopyOnWriteArrayList, executors, latches
import java.util.concurrent.atomic.*;                                // AtomicInteger
import java.util.function.*;                                         // LongUnaryOperator

public class PatternsInside {  // runs every pattern and every attack on it on the real JVM
    static final List<String> events = new ArrayList<>();             // records class-initialisation order

    static class Lazy {                                              // holder idiom
        static { events.add("Lazy initialised"); }                   // runs when Lazy is first used
        static void hello() { events.add("Lazy.hello called"); }     // using Lazy does NOT touch Holder
        private static class Holder { static { events.add("Holder initialised"); } static final Lazy I = new Lazy(); } // created on demand
        static Lazy get() { return Holder.I; }                       // first call initialises Holder
    }

    static class Classic implements Serializable {                   // a classic singleton, no defences
        static final Classic INSTANCE = new Classic();               // eager instance
        private Classic() { }                                        // private constructor (reflection can still call it)
    }
    static class Guarded implements Serializable {                   // a defended singleton
        static final Guarded INSTANCE = new Guarded();               // eager instance
        private Guarded() { if (INSTANCE != null) throw new IllegalStateException("already created"); } // refuse a 2nd call
        private Object readResolve() { return INSTANCE; }            // deserialization returns the real one
    }
    enum Single { INSTANCE }                                         // the enum singleton

    static class Dcl {                                               // double-checked locking, counting creations
        static final AtomicInteger created = new AtomicInteger();    // how many constructors ran
        private static volatile Dcl instance;                        // volatile is essential
        private Dcl() { created.incrementAndGet(); }                 // count every construction
        static Dcl get() {                                           // the access point
            Dcl c = instance;                                        // fast path: one volatile read
            if (c == null) {                                         // first check
                synchronized (Dcl.class) {                           // lock only when missing
                    c = instance;                                    // second check
                    if (c == null) instance = c = new Dcl();         // create once
                }
            }
            return c;                                                // the one instance
        }
    }

    interface PriceService { long price(String sku); }               // the decorator interface
    static class Db implements PriceService { int calls; public long price(String s) { calls++; return s.length() * 100L; } } // the "slow" real service
    static class Cached implements PriceService {                    // caching decorator
        final PriceService inner; final Map<String, Long> cache = new HashMap<>(); // wrapped service and cache
        Cached(PriceService inner) { this.inner = inner; }           // composition
        public long price(String s) { return cache.computeIfAbsent(s, inner::price); } // cache, then delegate
    }
    static class Logged implements PriceService {                    // logging decorator
        final PriceService inner; int lines; Logged(PriceService inner) { this.inner = inner; } // wrapped service, log counter
        public long price(String s) { lines++; return inner.price(s); } // "log" by counting, then delegate
    }

    record Order(String id, long amountCents, boolean express) {     // the immutable product
        static final class Builder {                                 // its builder
            private String id; private long amountCents; private boolean express; // collected parts
            Builder id(String v) { id = v; return this; }            // fluent setter
            Builder amountCents(long v) { amountCents = v; return this; } // fluent setter
            Builder express(boolean v) { express = v; return this; } // fluent setter
            Order build() {                                          // validate, then create
                if (id == null) throw new IllegalStateException("id is required"); // required field
                if (amountCents <= 0) throw new IllegalStateException("amount must be positive"); // rule
                return new Order(id, amountCents, express);          // all-or-nothing
            }
        }
    }

    static class Rectangle { int w, h; void setW(int v) { w = v; } void setH(int v) { h = v; } int area() { return w * h; } } // the base class
    static class Square extends Rectangle {                          // "a square is a rectangle"?
        @Override void setW(int v) { w = v; h = v; }                 // keeps sides equal...
        @Override void setH(int v) { w = v; h = v; }                 // ...which breaks Rectangle's contract
    }
    static int stretch(Rectangle r) { r.setW(5); r.setH(4); return r.area(); } // a caller written for Rectangle expects 20

    public static void main(String[] args) throws Exception {  // the program starts here; reflection and serialization may throw
        Lazy.hello();                                                // touch the outer class only
        events.add("calling get()");                                 // marker
        Lazy a = Lazy.get(), b = Lazy.get();                         // first and second call
        System.out.println("1. holder: " + events + ", same=" + (a == b)); // Holder initialised only on get()

        Constructor<Classic> cc = Classic.class.getDeclaredConstructor(); // the private constructor
        cc.setAccessible(true);                                      // bypass "private"
        Classic second = cc.newInstance();                           // a second "singleton"!
        System.out.println("2a. reflection vs classic: second instance created, same=" + (second == Classic.INSTANCE)); // false
        Constructor<Guarded> gc = Guarded.class.getDeclaredConstructor(); // the guarded constructor
        gc.setAccessible(true);                                      // bypass "private"
        try { gc.newInstance(); } catch (InvocationTargetException e) { System.out.println("2b. reflection vs guarded: " + e.getCause()); } // the guard fires
        Constructor<Single> ec = Single.class.getDeclaredConstructor(String.class, int.class); // enums have (name, ordinal)
        ec.setAccessible(true);                                      // bypass "private"
        try { ec.newInstance("TWO", 1); } catch (IllegalArgumentException e) { System.out.println("2c. reflection vs enum: " + e.getMessage()); } // the JVM refuses

        System.out.println("3. serialization: classic same=" + (roundTrip(Classic.INSTANCE) == Classic.INSTANCE) // new object
            + ", guarded(readResolve) same=" + (roundTrip(Guarded.INSTANCE) == Guarded.INSTANCE) // readResolve swaps it back
            + ", enum same=" + (roundTrip(Single.INSTANCE) == Single.INSTANCE)); // enums serialize by name

        ExecutorService pool = Executors.newFixedThreadPool(8);      // 8 threads race on get()
        CountDownLatch start = new CountDownLatch(1);                // release them together
        Set<Dcl> seen = ConcurrentHashMap.newKeySet();               // distinct instances observed
        List<Future<?>> fs = new ArrayList<>();                      // to wait for all tasks
        for (int i = 0; i < 64; i++) fs.add(pool.submit(() -> { start.await(); seen.add(Dcl.get()); return null; })); // 64 racing calls
        start.countDown();                                           // go!
        for (Future<?> f : fs) f.get();                              // wait for every call
        pool.shutdown();                                             // stop the threads
        System.out.println("4. DCL: 64 racing calls -> constructors run=" + Dcl.created.get() + ", distinct instances=" + seen.size()); // 1 and 1

        Map<String, LongUnaryOperator> fees = Map.of("card", x -> x * 2 / 100, "upi", x -> 0, "wallet", x -> x / 100); // strategies
        System.out.println("5. strategy: fee on 10000 -> card " + fees.get("card").applyAsLong(10_000) // 2%
            + ", upi " + fees.get("upi").applyAsLong(10_000) + ", wallet " + fees.get("wallet").applyAsLong(10_000)); // 0% and 1%

        System.out.println("6. observer, 4 listeners: ArrayList -> " + notifyAll(new ArrayList<>(), true)); // fail-fast CME
        System.out.println("   4 listeners: CopyOnWriteArrayList -> " + notifyAll(new CopyOnWriteArrayList<>(), true)); // snapshot iteration
        System.out.println("   3 listeners: ArrayList -> " + notifyAll(new ArrayList<>(), false)); // the silent-skip quirk

        String[] calls = {"tea", "tea", "rice", "tea", "rice"};      // 5 lookups, 2 distinct
        Db db1 = new Db(); Logged outerLog = new Logged(new Cached(db1)); // log outside the cache
        for (String s : calls) outerLog.price(s);                    // run the lookups
        Db db2 = new Db(); Logged innerLog = new Logged(db2); Cached outerCache = new Cached(innerLog); // log inside the cache
        for (String s : calls) outerCache.price(s);                  // same lookups
        System.out.println("7. decorator order: Logged(Cached(db)) logs " + outerLog.lines + ", db calls " + db1.calls // 5 logs, 2 db
            + "; Cached(Logged(db)) logs " + innerLog.lines + ", db calls " + db2.calls); // 2 logs, 2 db

        System.out.println("8. builder: " + new Order.Builder().id("o-1").amountCents(10_000).express(true).build()); // valid
        try { new Order.Builder().amountCents(500).build(); } catch (IllegalStateException e) { System.out.println("   missing id -> " + e.getMessage()); } // rejected
        try { new Order.Builder().id("o-2").build(); } catch (IllegalStateException e) { System.out.println("   zero amount -> " + e.getMessage()); } // rejected

        System.out.println("9. LSP: stretch(Rectangle)=" + stretch(new Rectangle()) + ", stretch(Square)=" + stretch(new Square())); // 20 vs 16

        Integer i127a = Integer.valueOf(127), i127b = Integer.valueOf(127), i128a = Integer.valueOf(128), i128b = Integer.valueOf(128); // static factory with a cache
        System.out.println("10. static factory cache: valueOf(127)==valueOf(127) " + (i127a == i127b) + ", valueOf(128)==valueOf(128) " + (i128a == i128b)); // true, false
    }

    static Object roundTrip(Object o) throws Exception {             // serialize then deserialize in memory
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();   // in-memory sink
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) { out.writeObject(o); } // write
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) { return in.readObject(); } // read back
    }

    static String notifyAll(List<Consumer<String>> listeners, boolean audit) { // subject logic on a given list type
        List<String> got = new ArrayList<>();                        // who received the event
        Consumer<String>[] self = new Consumer[1];                   // lets the one-shot listener refer to itself
        listeners.add(e -> got.add("mailer"));                       // listener 1
        self[0] = e -> { got.add("oneShot"); listeners.remove(self[0]); }; // listener 2 unsubscribes itself
        listeners.add(self[0]);                                      // register it
        listeners.add(e -> got.add("stock"));                        // listener 3
        if (audit) listeners.add(e -> got.add("audit"));             // optional listener 4
        try { for (Consumer<String> l : listeners) l.accept("paid"); } // notify everyone
        catch (ConcurrentModificationException e) { return "CME after " + got; } // fail-fast iterator
        return "notified " + got + ", now " + listeners.size() + " listeners"; // everyone got it
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. holder: [Lazy initialised, Lazy.hello called, calling get(), Holder initialised], same=true
2a. reflection vs classic: second instance created, same=false
2b. reflection vs guarded: java.lang.IllegalStateException: already created
2c. reflection vs enum: Cannot reflectively create enum objects
3. serialization: classic same=false, guarded(readResolve) same=true, enum same=true
4. DCL: 64 racing calls -> constructors run=1, distinct instances=1
5. strategy: fee on 10000 -> card 200, upi 0, wallet 100
6. observer, 4 listeners: ArrayList -> CME after [mailer, oneShot]
   4 listeners: CopyOnWriteArrayList -> notified [mailer, oneShot, stock, audit], now 3 listeners
   3 listeners: ArrayList -> notified [mailer, oneShot], now 2 listeners
7. decorator order: Logged(Cached(db)) logs 5, db calls 2; Cached(Logged(db)) logs 2, db calls 2
8. builder: Order[id=o-1, amountCents=10000, express=true]
   missing id -> id is required
   zero amount -> amount must be positive
9. LSP: stretch(Rectangle)=20, stretch(Square)=16
10. static factory cache: valueOf(127)==valueOf(127) true, valueOf(128)==valueOf(128) false
```

What the output shows:
- **Part 1:** using `Lazy.hello()` initialised `Lazy` but **not** `Holder`; `Holder` was initialised only when `get()` was called, and both calls returned the same object.
- **Part 2:** reflection made a **second** `Classic`; the constructor guard stopped it for `Guarded`; for the enum, the JVM itself refused ("Cannot reflectively create enum objects").
- **Part 3:** a serialization round trip produced a new `Classic`, but `readResolve` returned the real `Guarded`, and the enum came back as the same constant.
- **Part 4:** 64 calls released together on 8 threads ran the constructor exactly once.
- **Part 5:** three fee strategies from one map; adding a fourth is one map entry (open/closed).
- **Part 6:** with 4 listeners the `ArrayList` threw CME after the self-removal; `CopyOnWriteArrayList` notified everyone; with 3 listeners the `ArrayList` loop ended **without an error and skipped stock**.
- **Part 7:** both stacks hit the database only twice for 5 lookups, but logging outside the cache logged all 5 calls, while logging inside logged only the 2 misses.
- **Part 8:** the builder made a valid order and rejected two invalid ones with clear messages.
- **Part 9:** the same caller got 20 from a `Rectangle` and 16 from a `Square`: the subclass broke the base class's promise (section 3).
- **Part 10:** `Integer.valueOf` returned the same cached object for 127 but new objects for 128 (the default cache is −128 to 127).

## 12. When NOT to use a pattern (the costs)
> **In one line:** every pattern adds classes and indirection, so use one only when it removes a real, current pain; "it might change some day" is not a reason.
>
> **Picture:** scaffolding on a building: essential while the walls go up, but nobody wants to live in a house that still has it.

| Pattern | Pays off when | Costs / overkill when |
|---|---|---|
| Singleton | truly one shared resource per process (a cache, a metrics registry) and no DI container | hidden global state, hard tests, classloader surprises; with Spring, just use a bean |
| Factory | the concrete class depends on input or config, or creation is complex | one implementation that will never change: plain `new` is clearer |
| Builder | 4+ parameters, several optional, validation across fields | 2–3 required fields: a constructor or a record |
| Strategy | variants are added often, chosen at run time, tested separately | two stable branches: an `if` is easier to read |
| Observer | many independent reactions to one event, added by different teams | one fixed reaction: a direct call is easier to follow and debug |
| Decorator | combinable add-ons (logging, caching, retry) around one interface | a single fixed add-on: put it in the class; deep stacks are hard to debug |

**Rule of three:** write it plainly the first time, notice the duplication the second time, refactor into a pattern the third time. **YAGNI** ("you aren't gonna need it") and **KISS** ("keep it simple") beat speculative flexibility.

## 13. Common mistakes
> **In one line:** the design mistakes that interviewers spot in a whiteboard answer and that cause real bugs.
>
> **Picture:** the classic chess blunders: each is easy to avoid once someone has shown it to you.

1. **Double-checked locking without `volatile`**: other threads can see a half-built object (section 4).
2. **Thinking a private constructor makes a singleton unbreakable**: reflection and serialization create new instances (section 11, parts 2–3). Use an enum or add guards and `readResolve`.
3. **Mutable state in a singleton or shared strategy without synchronisation**: the pattern made creation safe, not use.
4. **A builder without validation**, or one reused to build two objects that then share a mutable list.
5. **Modifying the listener list while notifying with an `ArrayList`**: CME, or worse, a silently skipped listener.
6. **Forgetting to unsubscribe listeners**: a classic memory leak (Day 49).
7. **Stacking decorators in the wrong order** (logging outside the cache when you meant to log misses, or retry outside a circuit breaker).
8. **Subclassing for reuse when the "is-a" promise doesn't hold** (Square/Rectangle, a `Stack extends Vector`): violates LSP; prefer composition.
9. **"Interface for everything"**: one-implementation interfaces named `FooImpl` everywhere, adding indirection without benefit (ISP is about *small*, client-specific interfaces, not *more* interfaces).
10. **God classes** (an `OrderService` with 3,000 lines doing pricing, emails and PDFs): violates SRP; split by reason to change.
11. **Calling a `@Transactional` / `@Cacheable` method from the same class** and expecting the proxy to apply.
12. **Pattern-name-dropping without trade-offs** in interviews: always say what it costs and when you wouldn't use it.

## 14. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you design a class or review a pattern in code.
>
> **Picture:** an architect's checklist before signing a drawing: load, exits, wiring, plumbing.

| Corner | What to check | Example |
|---|---|---|
| **Responsibility** | Can you describe the class in one sentence without "and"? | `InvoicePdfRenderer`, not `OrderManager` |
| **Extension** | Can a new variant be added without editing a `switch` in five places? | strategy map, registry factory |
| **Substitutability** | Does every subclass keep the base class's promises (pre/postconditions, exceptions)? | no `UnsupportedOperationException` overrides |
| **Dependencies** | Does high-level code depend on interfaces, injected through the constructor? | `OrderService(PaymentGateway g)` |
| **Threads** | Lazy creation safe? Shared state guarded? Listeners list safe to change during notify? | holder idiom, `CopyOnWriteArrayList` |
| **Singletons** | Reflection, serialization, cloning, several classloaders | enum, `readResolve` |
| **Validation** | Are invalid objects impossible to construct? | `build()` / compact constructor checks |
| **Immutability** | Can the built object be changed afterwards? Defensive copies of lists? | `List.copyOf` in the record |
| **Lifecycle** | Who unsubscribes, closes, shuts down? | `AutoCloseable` subscription |
| **Errors** | One failing observer or decorator shouldn't break the rest silently | catch per listener and log |
| **Order** | Decorator and filter order intentional and documented | log misses vs log all |
| **Simplicity** | Would a plain `if`, constructor or method be clearer today? | rule of three |

### More corners (checked in the runnable sections below)
- **Reading a compile-time constant doesn't initialise its class:** `Consts.ANSWER` (a `static final int` set to a literal) is copied into the caller by javac. Neither do `Consts.class` and `new Consts[3]`. Reading a non-constant field, calling a static method or `new` does (16b, trace 1).
- **A static field read through a subclass initialises only the class that declares it:** `Child.shared` ran `Parent`'s static block, not `Child`'s (16b, trace 1).
- **`Class.forName(name)` initialises the class; `Class.forName(name, false, loader)` doesn't.** JDBC drivers relied on the first form for years (16b, trace 1).
- **A singleton whose static block throws is broken for good:** the first use throws `ExceptionInInitializerError`, every later use throws `NoClassDefFoundError`, until the JVM restarts. Don't do risky work (files, network) in a static initialiser (16b, trace 2).
- **A `Cloneable` singleton can be copied with `clone()`.** Don't implement `Cloneable`, or override `clone()` to throw (16b, trace 2).
- **An enum serializes as little more than its name** and comes back as the same constant; its fields are not written at all (16b, trace 2).
- **`List.of`, `Collections.unmodifiableList` and `Arrays.asList` all refuse `add`**, but `Arrays.asList` allows `set`, and an unmodifiable *view* still changes when its backing list changes. `List.of(...).remove(null)` throws even though there is nothing to remove (16b, trace 3).
- **A record that stores a list as given is not immutable:** change the original list and the record changes. Copy it in the compact constructor with `List.copyOf`, which also rejects `null` elements (16b, trace 4).
- **Reusing a builder carries its old state into the next object** (`order-1`, then `order-12`). Create a new builder per object, or reset it in `build()` (16b, trace 4).
- **Non-capturing lambdas are usually one shared object; capturing ones are new each time.** It's a JDK detail: never use `==` on lambdas (16b, trace 5).
- **Enum constants with their own bodies are anonymous subclasses:** `PLUS.getClass() != Op.class`; use `getDeclaringClass()` (or `EnumMap`/`switch`) instead (16b, trace 5).
- **A JDK dynamic proxy can't see self-calls:** `twice()` calling `hello()` on `this` went straight to the real object. `equals`, `hashCode` and `toString` do go through the handler (16b, trace 6).
- **One throwing listener in a plain loop stops all the listeners after it.** Catch per listener (16b, trace 7).
- **`CopyOnWriteArrayList`'s iterator doesn't support `remove()`**, and listeners added during notification are not notified in that round (16b, trace 7).
- **Static factories may return a subtype you didn't ask for:** `EnumSet.noneOf` gives a `RegularEnumSet` (one `long`) for up to 64 constants and a `JumboEnumSet` (a `long[]`) above that (16b, trace 8).
- **`Long`, `Short` and `Byte` caches are fixed at −128..127, `Character` at 0..127;** only `Integer`'s upper bound can be raised (`-XX:AutoBoxCacheMax`) (16c, check 4).

## 15. Interview questions with answers
> **In one line:** the design questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Explain SOLID in one breath.** Single responsibility (one reason to change), open/closed (extend without editing), Liskov substitution (subtypes keep the base's promises), interface segregation (small client-specific interfaces), dependency inversion (depend on abstractions, inject the details).
2. **How do you write a thread-safe lazy singleton?** The holder idiom: a private static nested class holding the instance, initialised on first access by the JVM's thread-safe class initialisation. Or an enum if laziness doesn't matter. Double-checked locking works only with a `volatile` field.
3. **Why does double-checked locking need `volatile`?** Without it, the reference can be published before the constructor's writes are visible, so another thread skipping the lock can see a half-initialised object. `volatile` adds the happens-before edge.
4. **Why is an enum the best singleton?** The JVM guarantees one instance per constant, it's thread-safe, reflection can't create more, and serialization preserves identity automatically.
5. **How can a singleton be broken?** Reflection on the private constructor, deserialization without `readResolve`, cloning, and loading the class in several classloaders.
6. **Factory method vs abstract factory?** A factory method creates one product, often letting subclasses choose the type; an abstract factory is an object that creates a whole family of related products that must match.
7. **When would you use a builder?** Many parameters, several optional, or cross-field validation; it gives named, readable construction and an immutable result. Not for two or three required fields.
8. **Strategy vs State?** Same structure; in Strategy the client picks the algorithm, in State the object changes its own behaviour as its internal state changes.
9. **What is the Observer pattern, and what are its pitfalls?** A subject notifies registered listeners of events. Pitfalls: leaks from forgotten listeners, modifying the list during notification, slow or throwing listeners blocking others, and hard-to-follow control flow.
10. **Decorator vs inheritance? Decorator vs proxy?** Decorators add behaviour by wrapping at run time and combine freely, avoiding a subclass per combination. A proxy has the same shape but controls access (lazy loading, remote, security, transactions).
11. **Give an example of LSP being violated.** `Square extends Rectangle` with setters that keep sides equal: code that sets width 5 and height 4 expects area 20 and gets 16. Also overriding a method to throw `UnsupportedOperationException`.
12. **Which patterns does Spring use?** Singleton-scoped beans, factories (`BeanFactory`, `@Bean`), proxies/decorators for `@Transactional` and `@Cacheable`, template method (`JdbcTemplate`), observer (`ApplicationEvent`), strategy (injected implementations).

13. **When exactly does the holder idiom create its instance?** When `Holder` is initialised, which happens on the first read of `Holder.I`, inside the first `get()`. Using the outer class, its constants or its `.class` doesn't trigger it (16b, trace 1).
14. **What happens if a singleton's static initialiser throws?** The first use throws `ExceptionInInitializerError` (with the real cause), and every later use throws `NoClassDefFoundError`: the class is marked as failed and can't be retried in that classloader (16b, trace 2).
15. **Can reflection break an enum singleton?** No. `Constructor.newInstance` refuses enum classes with "Cannot reflectively create enum objects", and serialization writes only the constant's name and maps it back to the existing constant (16b, trace 2).
16. **Is `Collections.unmodifiableList` immutable?** No, it's a read-only *view*: you can't change it through the view, but changes to the original list show through. `List.copyOf` makes a real immutable copy (16b, trace 3).
17. **Does throwing `UnsupportedOperationException` from `add` violate LSP?** By the letter of the `List` contract, no: `add` is an optional operation. In spirit, it surprises any caller that expected to add, so document it and prefer types that say "read-only" when you design your own interfaces (16b, trace 3).
18. **How do you make a record that holds a list truly immutable?** Copy the list in the compact constructor with `List.copyOf` (which also rejects nulls), so neither the caller's later changes nor `members().add(...)` can change it (16b, trace 4).
19. **Why doesn't `@Transactional` work on a method called from the same class?** Spring's default AOP uses a proxy around the bean; a call through `this` goes to the real object directly and skips the proxy. A JDK dynamic proxy shows the same thing (16b, trace 6).
20. **How would you stop one failing listener from breaking the others?** Wrap each call in `try/catch`, log the error and continue; for slow listeners, hand the work to an executor so the subject's thread isn't blocked (16b, trace 7).
21. **Why does `EnumSet.noneOf` return different classes?** It's a static factory: for enums with up to 64 constants it returns a `RegularEnumSet` backed by one `long`, otherwise a `JumboEnumSet` backed by a `long[]`. Callers see only `EnumSet` (16b, trace 8; 16c, check 1).
22. **Which wrapper caches can you rely on with `==`?** None in production code; always use `equals`. The guaranteed ranges are −128..127 for `Integer`, `Long`, `Short`, `Byte`, 0..127 for `Character`, and both `Boolean` values (16c, check 4).
23. **When does removing from an `ArrayList` inside a for-each not throw?** When you remove the second-to-last element: the size drops to the cursor value, `hasNext()` says false and the last element is silently skipped (16c, check 3).
24. **How many calls reach the real service in `Logged(Cached(db))` vs `Cached(Logged(db))`?** Only the distinct keys reach `db` in both; the outer `Logged` sees every call, the inner one sees only cache misses. Any layer with a cache above it sees only first sightings (16c, check 5).

## 16. Scenario-based questions
> **In one line:** real work situations where a design choice causes a bug or a slowdown, and the fix you'd explain in an interview.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **Adding a new payment method means editing `switch (type)` blocks in six classes, and last time one was missed.** Replace the type code with a `PaymentGateway` interface and a registry (`Map<String, PaymentGateway>`, which Spring can inject); each new method is one new class. Open/closed in practice.
2. **A config singleton occasionally returns `null` fields right after start-up under load.** It uses double-checked locking without `volatile`, so threads see a half-built object. Make the field `volatile`, or switch to the holder idiom or eager initialisation.
3. **Two WARs on one WildFly each log "cache initialised", and they see different cache contents.** Each deployment has its own classloader, so each gets its own "singleton". For truly shared state, use a server-level module or an external cache (Infinispan, Redis), not a static field.
4. **Heap grows after every screen refresh in a long-running admin tool.** Each refresh registers a new listener with a long-lived event bus and never removes it, and each listener holds its screen's data. Unsubscribe on close, or return an `AutoCloseable` subscription (Day 49 heap dump: the bus's listener list dominates).
5. **Some orders never get stock released after payment, with no exception in the log.** A one-shot listener removes itself during notification from an `ArrayList`; with this list size the loop ends early and skips the last listener silently. Use `CopyOnWriteArrayList` (or collect removals and apply them after the loop).
6. **Adding caching to a price service made the "price lookups" metric drop by 90%, alarming the business team.** The metrics decorator was placed inside the cache, so it now counts only cache misses. Decide what the metric means and put the decorator outside the cache if it should count all requests.
7. **Order objects with negative amounts reach the database from several code paths.** Construction is spread over setters. Make `Order` an immutable record with validation in its compact constructor and create it through a builder; invalid orders then can't exist.
8. **A `@Transactional` method doesn't roll back when called from another method of the same service.** The call goes through `this`, bypassing Spring's proxy (decorator), so no transaction is started. Call it through the injected bean (another service), or move the transaction boundary to the public entry method.

9. **After a config file went missing for one minute, every request fails with `NoClassDefFoundError: Could not initialize class AppConfig` even though the file is back.** The singleton's static block threw once, so the class is permanently failed in that JVM. Load the file lazily in a method you can retry (or fail fast at start-up), not in a static initialiser; restart to recover now (16b, trace 2).
10. **A team "froze" a list by returning `Collections.unmodifiableList(items)`, yet a report shows items changing after it was published.** It's a view, and the service still adds to `items`. Return `List.copyOf(items)` (16b, trace 3).
11. **Two `Order` objects built in a loop share the same line items.** The loop reused one builder whose `List` field was handed straight to `Order`. Create a new builder per order, and copy the list in the record's compact constructor (16b, trace 4).
12. **A caching proxy written with `Proxy.newProxyInstance` gets far fewer hits than expected.** The service's default method calls the cached method on `this`, so the inner calls bypass the proxy. Call through the proxy reference, or move the caching into the method itself (16b, trace 6).
13. **After the audit service went down, emails were still sent but stock was never released, with only one exception in the log.** The event loop called listeners without isolation, so the audit listener's exception stopped the stock listener. Catch per listener and alert on failures (16b, trace 7).
14. **A code review rejects `if (handler == HANDLERS.get("csv"))` that compares strategy lambdas with `==`.** Lambda identity is a JDK detail (non-capturing ones are usually shared, capturing ones are not). Compare keys or use an enum of strategies instead (16b, trace 5).

## 16b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight short runs that show the JVM rules behind the patterns: class initialisation, singleton breakers, read-only lists, leaking records, lambda identity, proxies, observer failures and factory caches.
>
> **Picture:** a science-class demo table: each little experiment proves one sentence from the textbook.

Eight small runs that check this note's claims on the real JDK 21. Nothing is written to disk (serialization goes to a byte array). The output was the same in two runs.

**What to notice:**
- Trace 1: reading the constant `ANSWER`, using `Consts.class` and making a `Consts[]` did **not** initialise `Consts`; reading the non-constant `BOXED` did. `Child.shared` initialised only `Parent`. `forName(..., false, ...)` loaded `Child` without initialising it; plain `forName` did.
- Trace 2: a throwing static block gave `ExceptionInInitializerError` once and `NoClassDefFoundError` after that. `clone()` made a second "singleton". The enum refused reflection and came back from serialization as the same constant.
- Trace 3: three kinds of list refused `add`; `Arrays.asList` still allowed `set`. The unmodifiable *view* showed the later `"c"`, the copy didn't.
- Trace 4: the record without a copy changed when the caller's list changed; `List.copyOf` protected it and rejected a `null`. A reused `StringBuilder` produced `order-12`.
- Trace 5: the non-capturing lambda was one shared object, the capturing ones were two. Enum constants with bodies are subclasses of `Op`.
- Trace 6: the proxy saw only `twice`, not the two `hello` calls inside it. `equals` was forwarded to the real object, which said false.
- Trace 7: the throwing listener stopped `stock` in the plain loop, not in the isolated one. `CopyOnWriteArrayList` walked its snapshot (`[a, b]`), refused `iterator.remove()`, and a weakly held listener was collected (usually; `System.gc()` is only a request).
- Trace 8: the wrapper caches, and `EnumSet` returning different classes for a 6-constant and a 164-constant enum.

```java
import java.io.*;                                              // serialization
import java.lang.ref.*;                                        // WeakReference
import java.lang.reflect.*;                                    // Proxy, Constructor
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // CopyOnWriteArrayList
import java.util.function.*;                                   // Supplier, IntSupplier

public class Day51Trace {                                      // eight small runs that check this note's claims
    static final List<String> log = new ArrayList<>();         // what happened, in order
    static class Consts { static final int ANSWER = 42; static final Integer BOXED = 7; static { log.add("Consts initialised"); } } // a constant and a non-constant
    static class Parent { static int shared = 1; static { log.add("Parent initialised"); } } // a parent with a static field
    static class Child extends Parent { static { log.add("Child initialised"); } } // its child
    static class Fragile { static final Fragile I; static { if (log.size() >= 0) throw new IllegalStateException("config file missing"); I = null; } } // a singleton whose creation fails
    static class Cloner implements Cloneable { static final Cloner INSTANCE = new Cloner(); private Cloner() { } @Override public Cloner clone() throws CloneNotSupportedException { return (Cloner) super.clone(); } } // a singleton that is Cloneable
    enum Op { PLUS { int apply(int a, int b) { return a + b; } }, TIMES { int apply(int a, int b) { return a * b; } }; abstract int apply(int a, int b); } // an enum of strategies
    interface Greeter { String hello(String n); default String twice(String n) { return hello(n) + " " + hello(n); } } // an interface with a default method
    static class Plain implements Greeter { public String hello(String n) { return "hi " + n; } } // the real object
    record Team(String name, List<String> members) { }        // a record holding a list as given
    record SafeTeam(String name, List<String> members) { SafeTeam { members = List.copyOf(members); } } // the same with a defensive copy

    public static void main(String[] args) throws Exception {  // runs the traces in order
        System.out.println("== 1. what triggers class initialisation (the holder idiom depends on this)"); // section 4 and 11
        int x = Consts.ANSWER; log.add("read ANSWER=" + x); Class<?> c = Consts.class; log.add("used Consts.class"); Consts[] arr = new Consts[3]; log.add("made Consts[" + arr.length + "]"); // none of these initialise
        Integer y = Consts.BOXED; log.add("read BOXED=" + y);     // a non-constant static field: initialises
        int z = Child.shared; log.add("read Child.shared=" + z); // a parent's field through the child: only Parent
        Class.forName("Day51Trace$Child", false, Day51Trace.class.getClassLoader()); log.add("forName(Child, initialize=false)"); Class.forName("Day51Trace$Child"); log.add("forName(Child)"); // false: no init; default: init
        for (String s : log) System.out.println("  " + s); log.clear(); // the order of events
        if (c == null) System.out.print("");                    // keep c used

        System.out.println("== 2. more ways a singleton breaks");   // section 4
        try { Object f = Fragile.I; System.out.println(f); } catch (Throwable t) { System.out.println("  first use of a failing singleton: " + t.getClass().getSimpleName() + " caused by " + t.getCause().getMessage()); } // ExceptionInInitializerError
        try { Object f = Fragile.I; System.out.println(f); } catch (Throwable t) { System.out.println("  second use: " + t.getClass().getSimpleName() + " (the class stays broken until the JVM restarts)"); } // NoClassDefFoundError
        System.out.println("  clone() of a Cloneable singleton gives a second object: " + (Cloner.INSTANCE.clone() != Cloner.INSTANCE)); // true
        Constructor<?> ec = Op.class.getDeclaredConstructors()[0]; ec.setAccessible(true); try { ec.newInstance("X", 9); } catch (IllegalArgumentException e) { System.out.println("  reflection on an enum constructor: " + e.getMessage()); } // refused
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); try (ObjectOutputStream oo = new ObjectOutputStream(bo)) { oo.writeObject(Op.PLUS); } // serialize an enum constant
        try (ObjectInputStream oi = new ObjectInputStream(new ByteArrayInputStream(bo.toByteArray()))) { System.out.println("  enum after serialization is the same constant: " + (oi.readObject() == Op.PLUS) + " (" + bo.size() + " bytes: little more than its name)"); } // identity kept

        System.out.println("== 3. optional operations: lists that refuse add (an LSP surprise)"); // section 3 corner
        List<String> backing = new ArrayList<>(List.of("a", "b")); List<String> view = Collections.unmodifiableList(backing), copy = List.copyOf(backing); List<String> fixed = Arrays.asList("a", "b"); // four lists
        System.out.println("  add on List.of: " + tryIt(() -> List.of("a").add("b")) + "; on unmodifiableList: " + tryIt(() -> view.add("c")) + "; on Arrays.asList: " + tryIt(() -> fixed.add("c")) + ", but set works: " + tryIt(() -> fixed.set(0, "z"))); // UOE x3
        backing.add("c"); System.out.println("  after backing.add(\"c\"): the unmodifiable VIEW shows " + view + ", the copy shows " + copy + " (a view is not a copy)"); // the view changes
        System.out.println("  remove(null) on List.of: " + tryIt(() -> List.of("a").remove(null)) + " (even a no-op call refuses)"); // UOE

        System.out.println("== 4. builders and records that leak mutable state"); // section 6
        List<String> people = new ArrayList<>(List.of("asha")); Team t1 = new Team("core", people); SafeTeam s1 = new SafeTeam("core", people); people.add("ravi"); // change the list afterwards
        System.out.println("  record without a copy: " + t1.members() + "; with List.copyOf in the compact constructor: " + s1.members()); // leak vs safe
        System.out.println("  members().add on the safe record: " + tryIt(() -> s1.members().add("x")) + "; null member in List.copyOf: " + tryIt(() -> new SafeTeam("t", Arrays.asList("a", null)))); // immutable; nulls rejected
        StringBuilder reused = new StringBuilder("order-"); String o1 = reused.append(1).toString(), o2 = reused.append(2).toString(); System.out.println("  a reused builder carries old state: first " + o1 + ", second " + o2); // order-1, order-12

        System.out.println("== 5. strategies as lambdas and enums");    // section 7
        Supplier<IntBinaryOperatorHolder> make = () -> new IntBinaryOperatorHolder((a, b) -> a + b); int k = 3; IntSupplier[] cap = new IntSupplier[2]; for (int i = 0; i < 2; i++) cap[i] = () -> k; // non-capturing vs capturing lambdas
        System.out.println("  the same non-capturing lambda expression evaluated twice: same object " + (make.get().op == make.get().op) + "; a capturing one: same object " + (cap[0] == cap[1]) + " (identity is a JDK detail: never rely on it)"); // true / false
        System.out.println("  enum constants with bodies: PLUS.apply(3,4)=" + Op.PLUS.apply(3, 4) + ", TIMES.apply(3,4)=" + Op.TIMES.apply(3, 4) + "; PLUS.getClass()==Op.class " + (Op.PLUS.getClass() == Op.class) + ", getDeclaringClass()==Op.class " + (Op.PLUS.getDeclaringClass() == Op.class)); // anonymous subclasses
        Comparator<String> byLen = Comparator.comparingInt(String::length); List<String> words = new ArrayList<>(Arrays.asList("ccc", null, "a", "bb", "aa")); words.sort(Comparator.nullsFirst(byLen.thenComparing(Comparator.reverseOrder()))); // combine strategies
        System.out.println("  nullsFirst(byLength, then reverse alphabetical): " + words); // [null, a, bb, aa, ccc]

        System.out.println("== 6. a JDK dynamic proxy as a decorator, and self-invocation"); // section 9
        List<String> calls = new ArrayList<>(); Plain real = new Plain(); // the target and a call log
        Greeter proxy = (Greeter) Proxy.newProxyInstance(Greeter.class.getClassLoader(), new Class<?>[]{Greeter.class}, (p, m, a) -> { calls.add(m.getName()); return m.invoke(real, a); }); // log, then forward to the real object
        String r = proxy.twice("ana"); System.out.println("  proxy.twice(\"ana\") = \"" + r + "\"; the proxy saw only " + calls + ": the inner hello() calls went through `this` (the real object), not the proxy"); // self-invocation
        calls.clear(); boolean eq = proxy.equals(proxy); System.out.println("  even equals() goes through the handler: " + calls + " -> " + eq + " (the real object is not the proxy)"); // equals forwarded: real.equals(proxy) is false
        System.out.println("  proxy class " + (proxy.getClass().getSimpleName().startsWith("$Proxy") ? "$ProxyN" : proxy.getClass().getSimpleName()) + ", instanceof Plain: " + (proxy instanceof Plain ? "true" : "false") + " (a wrapper is a different object)"); // identity lost

        System.out.println("== 7. observer failure modes");           // section 8
        List<Runnable> plain = new ArrayList<>(); List<String> heard = new ArrayList<>(); plain.add(() -> heard.add("mailer")); plain.add(() -> { throw new IllegalStateException("audit down"); }); plain.add(() -> heard.add("stock")); // a throwing listener in the middle
        try { for (Runnable l : plain) l.run(); } catch (IllegalStateException e) { System.out.println("  plain loop: " + e.getMessage() + " -> heard " + heard + " (stock never notified)"); } // one failure stops the rest
        heard.clear(); for (Runnable l : plain) { try { l.run(); } catch (RuntimeException e) { heard.add("[" + e.getMessage() + " logged]"); } } System.out.println("  isolated loop: heard " + heard); // isolation
        CopyOnWriteArrayList<String> cow = new CopyOnWriteArrayList<>(List.of("a", "b")); List<String> seen = new ArrayList<>(); for (String s : cow) { seen.add(s); cow.add("late-" + s); } System.out.println("  COW: added during the loop, seen " + seen + ", list now " + cow); // snapshot iteration
        System.out.println("  COW iterator.remove(): " + tryIt(() -> { Iterator<String> it = cow.iterator(); it.next(); it.remove(); return null; }) + "; ArrayList add during for-each: " + tryIt(() -> { List<String> al = new ArrayList<>(List.of("a", "b")); for (String s : al) al.add(s); return null; })); // UOE / CME
        WeakReference<Runnable> weak = new WeakReference<>(new Runnable() { public void run() { } }); System.gc(); System.out.println("  a listener held only weakly after GC: " + (weak.get() == null ? "collected (weak listeners disappear unless someone else holds them)" : "still there")); // lapsed listener

        System.out.println("== 8. static factories can return cached objects and subtypes"); // section 5
        System.out.println("  Integer.valueOf(127)==: " + (Integer.valueOf(127) == Integer.valueOf(127)) + ", 128: " + (Integer.valueOf(128) == Integer.valueOf(128)) + "; Long.valueOf(-128)==: " + (Long.valueOf(-128) == Long.valueOf(-128)) + "; Character.valueOf('z')==: " + (Character.valueOf('z') == Character.valueOf('z')) + "; Boolean.valueOf(true)==TRUE: " + (Boolean.valueOf(true) == Boolean.TRUE)); // caches
        System.out.println("  EnumSet.noneOf(Thread.State) is a " + EnumSet.noneOf(Thread.State.class).getClass().getSimpleName() + " (" + Thread.State.values().length + " constants); EnumSet.noneOf(Character.UnicodeScript) is a " + EnumSet.noneOf(Character.UnicodeScript.class).getClass().getSimpleName() + " (" + Character.UnicodeScript.values().length + " constants)"); // one long vs a long[]
        System.out.println("  List.of() == List.of(): " + (List.of() == List.of()) + "; Optional.empty() == Optional.empty(): " + (Optional.empty() == Optional.empty()) + "; new ArrayList<>() twice: " + (new ArrayList<>() == new ArrayList<>())); // shared empties
    }
    record IntBinaryOperatorHolder(java.util.function.IntBinaryOperator op) { } // holds a strategy
    interface Act { Object run() throws Exception; }           // a call that may throw
    static String tryIt(Act a) { try { Object v = a.run(); return v instanceof Boolean ? "returned " + v : v == null ? "ok" : "returned " + v; } catch (Exception e) { return e.getClass().getSimpleName(); } } // result or exception name
}
```
```text
== 1. what triggers class initialisation (the holder idiom depends on this)
  read ANSWER=42
  used Consts.class
  made Consts[3]
  Consts initialised
  read BOXED=7
  Parent initialised
  read Child.shared=1
  forName(Child, initialize=false)
  Child initialised
  forName(Child)
== 2. more ways a singleton breaks
  first use of a failing singleton: ExceptionInInitializerError caused by config file missing
  second use: NoClassDefFoundError (the class stays broken until the JVM restarts)
  clone() of a Cloneable singleton gives a second object: true
  reflection on an enum constructor: Cannot reflectively create enum objects
  enum after serialization is the same constant: true (70 bytes: little more than its name)
== 3. optional operations: lists that refuse add (an LSP surprise)
  add on List.of: UnsupportedOperationException; on unmodifiableList: UnsupportedOperationException; on Arrays.asList: UnsupportedOperationException, but set works: returned a
  after backing.add("c"): the unmodifiable VIEW shows [a, b, c], the copy shows [a, b] (a view is not a copy)
  remove(null) on List.of: UnsupportedOperationException (even a no-op call refuses)
== 4. builders and records that leak mutable state
  record without a copy: [asha, ravi]; with List.copyOf in the compact constructor: [asha]
  members().add on the safe record: UnsupportedOperationException; null member in List.copyOf: NullPointerException
  a reused builder carries old state: first order-1, second order-12
== 5. strategies as lambdas and enums
  the same non-capturing lambda expression evaluated twice: same object true; a capturing one: same object false (identity is a JDK detail: never rely on it)
  enum constants with bodies: PLUS.apply(3,4)=7, TIMES.apply(3,4)=12; PLUS.getClass()==Op.class false, getDeclaringClass()==Op.class true
  nullsFirst(byLength, then reverse alphabetical): [null, a, bb, aa, ccc]
== 6. a JDK dynamic proxy as a decorator, and self-invocation
  proxy.twice("ana") = "hi ana hi ana"; the proxy saw only [twice]: the inner hello() calls went through `this` (the real object), not the proxy
  even equals() goes through the handler: [equals] -> false (the real object is not the proxy)
  proxy class $ProxyN, instanceof Plain: false (a wrapper is a different object)
== 7. observer failure modes
  plain loop: audit down -> heard [mailer] (stock never notified)
  isolated loop: heard [mailer, [audit down logged], stock]
  COW: added during the loop, seen [a, b], list now [a, b, late-a, late-b]
  COW iterator.remove(): UnsupportedOperationException; ArrayList add during for-each: ConcurrentModificationException
  a listener held only weakly after GC: collected (weak listeners disappear unless someone else holds them)
== 8. static factories can return cached objects and subtypes
  Integer.valueOf(127)==: true, 128: false; Long.valueOf(-128)==: true; Character.valueOf('z')==: true; Boolean.valueOf(true)==TRUE: true
  EnumSet.noneOf(Thread.State) is a RegularEnumSet (6 constants); EnumSet.noneOf(Character.UnicodeScript) is a JumboEnumSet (164 constants)
  List.of() == List.of(): true; Optional.empty() == Optional.empty(): true; new ArrayList<>() twice: false
```
**Why it matters:** the holder idiom, the enum singleton and `@Transactional` all rest on JVM rules that you can now see: when a class is initialised, what serialization writes, and that a wrapper can't see calls made through `this`.
## 16c. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six JDK pieces behind the patterns, rewritten as simple code and compared with the real thing on 500 random cases each.
>
> **Picture:** taking a toy apart and rebuilding it: when it works the same as the shop one, you know how it works.

Sections 4 to 9 described how these built-ins behave. Here are six of them written as plain code and compared with the JDK on 500 random cases each: `EnumSet` for a 164-constant enum as a `long[]` bit vector, `CopyOnWriteArrayList` snapshot iteration with changes during the loop, the `ArrayList` fail-fast rules (CME vs silent skip), the wrapper caches, decorator stacks with random cache and logging layers, and `Comparator` combinators against a hand-written compare. It takes well under a second.

```java
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // CopyOnWriteArrayList

public class Day51Builtins {                                   // six simple models checked against the real JDK, 500 random cases each
    static final Random R = new Random(51);                    // fixed seed: the same cases every run
    static int pass, total;                                    // overall counters
    static void check(String name, int ok) { System.out.println(name + ": " + ok + "/500"); pass += ok; total += 500; } // one line per check

    // 1. EnumSet for a big enum: model = long[] bit vector (what JumboEnumSet does)
    static boolean enumSetCase() {                             // one random case
        Character.UnicodeScript[] all = Character.UnicodeScript.values(); long[] bits = new long[(all.length + 63) >>> 6]; // one bit per constant
        EnumSet<Character.UnicodeScript> real = EnumSet.noneOf(Character.UnicodeScript.class); // the real set
        for (int i = 0; i < 40; i++) {                          // random adds and removes
            int o = R.nextInt(all.length); boolean add = R.nextBoolean(); // pick a constant and an operation
            long before = bits[o >>> 6]; if (add) bits[o >>> 6] |= 1L << o; else bits[o >>> 6] &= ~(1L << o); // model: set or clear the bit (shift uses o mod 64)
            boolean modelChanged = before != bits[o >>> 6]; boolean realChanged = add ? real.add(all[o]) : real.remove(all[o]); // did it change?
            if (modelChanged != realChanged) return false;     // add/remove return values must agree
        }
        List<Character.UnicodeScript> order = new ArrayList<>(); int size = 0; // model iteration: ascending ordinal
        for (int w = 0; w < bits.length; w++) for (int b = 0; b < 64; b++) if ((bits[w] & (1L << b)) != 0) { order.add(all[w * 64 + b]); size++; } // walk the words
        return size == real.size() && order.equals(new ArrayList<>(real)); // size and order match
    }

    // 2. CopyOnWriteArrayList: iteration sees the snapshot taken when the loop started
    static boolean cowCase() {                                 // one random case
        CopyOnWriteArrayList<Integer> real = new CopyOnWriteArrayList<>(); List<Integer> model = new ArrayList<>(); // real list and plain model
        int n = R.nextInt(6); for (int i = 0; i < n; i++) { real.add(i); model.add(i); } // same start
        List<Integer> snapshot = new ArrayList<>(model), seen = new ArrayList<>(); // model: what the loop will see
        for (Integer v : real) {                                // change the list while walking it
            seen.add(v); int op = R.nextInt(3); // record and pick a change
            if (op == 0) { real.add(100 + v); model.add(100 + v); } else if (op == 1 && !model.isEmpty()) { Integer gone = model.get(0); real.remove(gone); model.remove(gone); } // add or remove
        }
        return seen.equals(snapshot) && model.equals(real);   // saw the snapshot; ended with all changes
    }

    // 3. ArrayList for-each with remove(element) inside: model the cursor/size/modCount rules
    static boolean failFastCase() {                            // one random case
        int n = 1 + R.nextInt(6); int removeAt = R.nextInt(n); // list 0..n-1; remove this value when we see it
        List<Integer> real = new ArrayList<>(); for (int i = 0; i < n; i++) real.add(i); // the real list
        List<Integer> realSeen = new ArrayList<>(); String realEnd; // what the real loop did
        try { for (Integer v : real) { realSeen.add(v); if (v == removeAt) real.remove(v); } realEnd = "quiet"; } catch (ConcurrentModificationException e) { realEnd = "CME"; } // Integer v: remove(Object)
        List<Integer> modelSeen = new ArrayList<>(); String modelEnd; int cursor = 0, size = n; boolean changed = false; // model iterator state
        while (true) {                                          // the iterator loop
            if (cursor == size) { modelEnd = "quiet"; break; }   // hasNext(): cursor != size
            if (changed) { modelEnd = "CME"; break; }            // next(): modCount check
            int v = cursor; modelSeen.add(v);                    // nothing has moved yet, so the value equals its index
            if (v == removeAt) { size--; changed = true; } cursor++; // remove shrinks size and bumps modCount
        }
        return realEnd.equals(modelEnd) && realSeen.equals(modelSeen) && (modelEnd.equals("quiet") == (removeAt == n - 2)); // quiet exactly when the 2nd-to-last is removed
    }

    // 4. box caches: == is true only for equal values inside the cache range
    static boolean cacheCase() {                               // one random case
        int v = R.nextInt(600) - 300; int kind = R.nextInt(4); // value and wrapper type
        boolean model, real;                                   // predicted and actual identity
        switch (kind) {                                        // per wrapper type
            case 0 -> { model = v >= -128 && v <= 127; real = Integer.valueOf(v) == Integer.valueOf(v); } // Integer: -128..127 (default)
            case 1 -> { model = v >= -128 && v <= 127; real = Long.valueOf(v) == Long.valueOf(v); } // Long: -128..127, fixed
            case 2 -> { short s = (short) v; model = s >= -128 && s <= 127; real = Short.valueOf(s) == Short.valueOf(s); } // Short: -128..127
            default -> { char ch = (char) (v + 300); model = ch <= 127; real = Character.valueOf(ch) == Character.valueOf(ch); } // Character: 0..127
        }
        return model == real;                                  // they agree
    }

    // 5. decorator order: calls reaching each layer
    interface Svc { long get(String k); }                      // the shared interface
    static boolean decoratorCase() {                           // one random case
        int depth = 1 + R.nextInt(4); boolean[] isCache = new boolean[depth]; for (int i = 0; i < depth; i++) isCache[i] = R.nextBoolean(); // layers, outermost first
        int[] realCount = new int[depth + 1]; Svc svc = k -> { realCount[depth]++; return k.length(); }; // the real service counts too
        for (int i = depth - 1; i >= 0; i--) {                  // wrap from the inside out
            final Svc inner = svc; final int idx = i;           // capture
            if (isCache[i]) { Map<String, Long> cache = new HashMap<>(); svc = k -> { realCount[idx]++; return cache.computeIfAbsent(k, inner::get); }; } // caching layer
            else svc = k -> { realCount[idx]++; return inner.get(k); }; // counting (logging) layer
        }
        int calls = 1 + R.nextInt(20); String[] keys = new String[calls]; for (int i = 0; i < calls; i++) keys[i] = "k" + R.nextInt(6); // random lookups
        for (String k : keys) svc.get(k);                      // run them
        int distinct = (int) Arrays.stream(keys).distinct().count(); // model: a cache lets only first sightings through
        for (int layer = 0; layer <= depth; layer++) {          // every layer, and the real service
            boolean cacheAbove = false; for (int j = 0; j < layer; j++) cacheAbove |= isCache[j]; // any cache outside this layer?
            if (realCount[layer] != (cacheAbove ? distinct : calls)) return false; // all calls, or only misses
        }
        return true;                                           // every count matched
    }

    // 6. Comparator strategies: nullsFirst(comparing(len).thenComparing(reverse)) vs a hand-written compare
    static boolean comparatorCase() {                          // one random case
        List<String> a = new ArrayList<>(); int n = R.nextInt(10); for (int i = 0; i < n; i++) a.add(R.nextInt(5) == 0 ? null : "abc".substring(0, 1 + R.nextInt(3)) + (char) ('a' + R.nextInt(3))); // random words with nulls
        List<String> b = new ArrayList<>(a);                   // the same list for the model
        a.sort(Comparator.nullsFirst(Comparator.comparingInt(String::length).thenComparing(Comparator.reverseOrder()))); // built from strategies
        b.sort((p, q) -> { if (p == null || q == null) return p == null ? (q == null ? 0 : -1) : 1; if (p.length() != q.length()) return p.length() - q.length(); return q.compareTo(p); }); // written by hand
        return a.equals(b);                                    // same order
    }

    interface Case { boolean run(); }                          // one random case
    static int run(Case c) { int ok = 0; for (int i = 0; i < 500; i++) if (c.run()) ok++; return ok; } // 500 of them

    public static void main(String[] args) {                   // run all six checks
        check("1 EnumSet (164 constants) vs long[] bit model", run(Day51Builtins::enumSetCase)); // JumboEnumSet
        check("2 CopyOnWriteArrayList snapshot iteration", run(Day51Builtins::cowCase)); // observer lists
        check("3 ArrayList remove-in-for-each: CME vs silent skip", run(Day51Builtins::failFastCase)); // section 8 dry run
        check("4 Integer/Long/Short/Character valueOf caches", run(Day51Builtins::cacheCase)); // static factories
        check("5 decorator order: calls reaching each layer", run(Day51Builtins::decoratorCase)); // section 9
        check("6 Comparator strategy combinators vs hand-written", run(Day51Builtins::comparatorCase)); // section 7
        System.out.println("total " + pass + "/" + total);     // overall
    }
}
```
```text
1 EnumSet (164 constants) vs long[] bit model: 500/500
2 CopyOnWriteArrayList snapshot iteration: 500/500
3 ArrayList remove-in-for-each: CME vs silent skip: 500/500
4 Integer/Long/Short/Character valueOf caches: 500/500
5 decorator order: calls reaching each layer: 500/500
6 Comparator strategy combinators vs hand-written: 500/500
total 3000/3000
```
| Built-in | The plain code inside | Time | Extra space |
|---|---|---|---|
| `EnumSet` (`JumboEnumSet` above 64 constants) | one bit per constant in a `long[]`; `add` sets bit `ordinal % 64` of word `ordinal / 64`; iteration walks the bits in ordinal order | O(1) add/remove/contains; O(words + size) iteration | ⌈constants / 64⌉ longs |
| `CopyOnWriteArrayList` | every change copies the array; an iterator keeps the array it started with | O(n) per change, O(1) per read | a new array per change |
| `ArrayList` iterator | `hasNext` = `cursor != size`; `next` throws if `modCount` changed | O(1) | none |
| `Integer.valueOf` (and `Long`, `Short`, `Character`) | return a pre-made box when the value is in the cache range, else `new` | O(1) | 256 boxes (128 for `Character`) made once |
| decorator stack | each layer forwards; a caching layer forwards only the first sighting of a key | O(layers) per call | one map per caching layer |
| `Comparator.nullsFirst(comparing(...).thenComparing(...))` | nulls first, then compare the key, and only on a tie the next comparator | O(1) per compare; sort O(n log n) | none |

**Worth remembering:** most patterns in the JDK are tiny code: a bit vector behind a factory, an array copy behind a listener list, a counter behind fail-fast. Knowing the small code tells you the cost and the corner cases.

## 17. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that turn pattern names into code you can write on a whiteboard in five minutes.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Write all five singleton variants from memory; then attack each with reflection and serialization, as in section 11.
2. Refactor a 5-branch `switch` that calculates discounts into a strategy map, then add a sixth discount without touching existing code.
3. Write a builder for an `HttpRequest`-like record with required URL, optional headers (defensively copied) and validation of the method name.
4. Write an event bus with `subscribe` returning an `AutoCloseable`, per-listener exception isolation, and a test where a listener unsubscribes during notification.
5. Write `Retrying`, `Timed` and `Cached` decorators around one interface and show that their order changes the number of calls to the real service.
6. LeetCode 146 (LRU Cache) as a caching decorator; LeetCode 1115/1116 (concurrency printing) to practise the visibility rules behind DCL.
7. The [Day 51 practice set](day-51-practice-problems.md): 10 problems that simulate and check these patterns.

## 18. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **SOLID:** one reason to change; extend, don't edit; subtypes keep promises (Square ≠ Rectangle); small interfaces; depend on abstractions, inject details.
- **Singleton:** eager, `synchronized`, DCL **with `volatile`**, holder idiom (best lazy), enum (best overall). Broken by reflection, serialization (`readResolve`), cloning, classloaders. Prefer DI.
- **Factory:** callers ask for *what*, the factory decides *which class*; static factories (`List.of`, `valueOf` with its −128..127 cache); registry maps.
- **Builder:** named steps, defaults, validation in `build()`, immutable result; not for 2–3 fields.
- **Strategy:** an interface (usually a lambda) per algorithm; a map replaces a `switch`; vs State.
- **Observer:** subject notifies listeners; `CopyOnWriteArrayList` for safe changes during notify; unsubscribe or leak; isolate failures.
- **Decorator:** same interface, wrap and add; order matters; `java.io` streams, Spring proxies; self-invocation bypasses it.
- **Costs:** every pattern adds indirection; rule of three, YAGNI.

---

**Next:** [Day 51 practice problems](day-51-practice-problems.md), then [Day 52: Modern Java 17–21](day-52-modern-java.md).
