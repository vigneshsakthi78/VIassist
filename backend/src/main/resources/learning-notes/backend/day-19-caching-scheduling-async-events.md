# Backend Day 19: Caching, scheduling, async and events (`@Cacheable`, cache keys and eviction, Caffeine and Redis, stampedes, `@Async` and thread pools, `@Scheduled` and cron, distributed locks, application events, `@TransactionalEventListener`)

**Goal:**
- Make slow reads fast with Spring's cache abstraction, and keep cached data correct: keys, conditions, eviction, expiry, stampedes and multiple instances.
- Run work in the background with `@Async` and know exactly which thread pool runs it, what happens when the pool is full, and where exceptions and context go.
- Run work on a timetable with `@Scheduled` (fixed delay, fixed rate, cron with time zones), and make sure a job runs once in a cluster, not once per pod.
- Decouple code with application events, and know when a listener runs: immediately, after commit, after rollback or never.

**How this was verified, honestly:**
- **Spring Boot, Caffeine, Redis and ShedLock are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework`, `com.github.benmanes` or `net.javacrumbs` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Boot 4.2 reference ("Caching", "Task Execution and Scheduling") and the Spring Framework 7.1 reference ("Cache Abstraction", "Task Execution and Scheduling", "Standard and Custom Events", "Transaction-bound Events"), read on 4 Dec 2026.
- What *was* run with JDK 21: plain-Java versions of each mechanism, including a caching proxy built with `java.lang.reflect.Proxy` (and the self-invocation trap), Spring's default key rules, an LRU cache with expiry on a fake clock, a stampede with and without per-key locking, the stale-cache race, a `ThreadPoolExecutor` showing the order core → queue → max → reject, lost async exceptions and MDC copying, fixed rate vs fixed delay on a simulated clock, a small cron parser, a lock table for cluster-wide scheduling, an event multicaster and transaction-bound listeners. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** caching remembers answers, `@Async` hands work to helpers, `@Scheduled` does work on a timetable, and events let one part of the code announce "this happened" without knowing who listens.
>
> **Picture:** a busy café: the menu board answers common questions without asking the kitchen (cache), runners deliver orders while the cashier serves the next customer (async), the cleaner comes every hour (scheduled), and a bell rings when coffee is ready so whoever cares can react (events).

All four features work the same way in Spring: you add an annotation, and Spring wraps your bean in a **proxy** that does the extra work before or after your method:
- `@Cacheable` on a method: the proxy first looks in a cache; on a hit, your method isn't called at all.
- `@Async` on a method: the proxy submits the call to a thread pool and returns immediately.
- `@Scheduled` on a method: a scheduler thread calls it at the right times (no proxy needed, but a scheduler must be enabled).
- `@EventListener` on a method: when someone publishes an event of that type, Spring calls the method (by default on the publisher's thread, before `publishEvent` returns).

Because three of them are proxies, they share the famous trap from Day 12: **calling the method from inside the same class skips the proxy, so nothing happens**.

## 2. Key definitions
> **In one line:** the words you need to discuss these features precisely in an interview.
>
> **Picture:** a glossary card for the café staff.

| Term | Meaning in plain words |
|---|---|
| Cache | A fast key → value store holding results you computed before. |
| Cache hit / miss | Hit: the key was there, return it. Miss: compute, then (usually) store. |
| Cache-aside | The application checks the cache, and on a miss reads the database and fills the cache. `@Cacheable` is cache-aside. |
| TTL (time to live) | How long an entry stays before it expires (`expireAfterWrite`). |
| Eviction | Removing entries: because they expired, because the cache is full (LRU and friends), or because you asked (`@CacheEvict`). |
| LRU | "Least recently used": when full, throw out the entry not touched for the longest time. |
| Stampede (dog-piling) | Many requests miss the same key at once and all recompute it. |
| Stale data | The cache still holds an old value after the source changed. |
| `CacheManager` | Spring's registry of named caches (`prices`, `catalog`); Boot picks one from the classpath. |
| `SimpleKey` | The key Spring builds when a method has zero or several parameters. |
| Executor / thread pool | A set of worker threads plus a queue of waiting tasks. |
| Core size / max size / queue capacity | Threads kept alive / the most threads allowed / how many tasks can wait. |
| Rejection | What happens when the queue is full and all max threads are busy (default: throw `TaskRejectedException`). |
| `CompletableFuture` | A handle to a result that arrives later; can carry an exception. |
| Fixed delay | Wait N after the previous run *finishes*, then run again. |
| Fixed rate | Start every N, measured from the previous *start*. |
| Cron expression | A timetable like `0 0 2 * * *` (second minute hour day month weekday). |
| Distributed lock | A lock stored in a shared place (database row, Redis key) so only one instance runs a job. |
| Application event | A plain object published with `ApplicationEventPublisher`; delivered to matching listeners. |
| Transaction-bound listener | `@TransactionalEventListener`: runs at a transaction phase (by default after commit). |
| Outbox | A table where events are written in the same transaction as the data, then published reliably later. |

## 3. Caching, async, scheduling and events in a real Spring Boot 4 project (not run)
> **In one line:** one starter, four enabling annotations, and a few properties give you all four features; the rest is choosing keys, pools and phases carefully.
>
> **Picture:** the café's opening checklist: switch on the menu board, hire runners, pin up the cleaning rota, hang the bell.

**Dependencies (Maven):** `spring-boot-starter-cache` for the cache abstraction (plus `com.github.ben-manes.caffeine:caffeine` for a real local cache, or `spring-boot-starter-data-redis` for a shared one). `@Async`, `@Scheduled` and events are in Spring core: no extra starter.

**Configuration (`application.yaml`):**
```yaml
spring:
  cache:
    cache-names: products,prices          # create these caches at startup
    caffeine:
      spec: maximumSize=10000,expireAfterWrite=10m   # bounded, entries expire 10 min after being written
  task:
    execution:
      thread-name-prefix: app-async-      # names show up in logs and thread dumps
      pool:
        core-size: 8                      # default 8
        max-size: 16                      # only used once the queue is full
        queue-capacity: 500               # default is unbounded: always set a bound in production
      shutdown:
        await-termination: true           # let running tasks finish on shutdown
        await-termination-period: 20s
    scheduling:
      pool:
        size: 4                           # default 1: one slow job delays all others
      thread-name-prefix: app-sched-
```

**Turning the features on:**
```java
// not run: enable caching, async and scheduling once, in a configuration class
import org.springframework.cache.annotation.EnableCaching;                    // @Cacheable and friends
import org.springframework.context.annotation.Configuration;                  // configuration class
import org.springframework.scheduling.annotation.EnableAsync;                 // @Async
import org.springframework.scheduling.annotation.EnableScheduling;            // @Scheduled

@Configuration                                                                // a configuration class
@EnableCaching                                                                // creates the caching proxies
@EnableAsync                                                                  // creates the async proxies
@EnableScheduling                                                             // starts the scheduler for @Scheduled methods
class BackgroundConfig {}                                                     // nothing else needed: Boot supplies the beans
```

**Caching a read, updating and evicting on writes:**
```java
// not run: a product service with caching
import java.math.BigDecimal;                                                  // prices
import org.springframework.cache.annotation.*;                                // Cacheable, CachePut, CacheEvict, CacheConfig
import org.springframework.stereotype.Service;                                // service bean

@Service                                                                      // Spring bean, so it gets a proxy
@CacheConfig(cacheNames = "products")                                         // default cache for this class
class ProductService {                                                        // the cached service
    private final ProductRepository repo;                                     // database access
    ProductService(ProductRepository repo) { this.repo = repo; }              // constructor injection

    @Cacheable(key = "#id", unless = "#result == null")                       // look up by id; don't cache "not found"
    public ProductDto find(long id) {                                         // a miss runs the body
        return repo.findById(id).map(ProductDto::from).orElse(null);          // slow database read
    }                                                                         // end find

    @CachePut(key = "#result.id()")                                           // always runs, then stores the new value
    public ProductDto rename(long id, String name) {                          // a write that returns the updated value
        return ProductDto.from(repo.rename(id, name));                        // update and return
    }                                                                         // end rename

    @CacheEvict(key = "#id")                                                  // remove the entry after a successful delete
    public void delete(long id) { repo.deleteById(id); }                      // delete in the database

    @CacheEvict(cacheNames = "prices", allEntries = true)                     // wipe a whole cache, e.g. after a price import
    public void reloadPrices() { }                                            // the import itself would go here
}                                                                             // end class
```

**Running work in the background:**
```java
// not run: @Async with a result and with a dedicated executor
import java.util.concurrent.CompletableFuture;                                // async result
import org.springframework.scheduling.annotation.Async;                       // annotation
import org.springframework.stereotype.Service;                                // service bean

@Service                                                                      // bean with an async proxy
class ReportService {                                                         // background work
    @Async                                                                    // runs on the default executor (applicationTaskExecutor)
    public CompletableFuture<Report> build(long customerId) {                 // caller gets a future immediately
        Report r = new Report(customerId);                                    // slow work happens on a pool thread
        return CompletableFuture.completedFuture(r);                          // complete the future with the result
    }                                                                         // end build

    @Async("mailExecutor")                                                    // runs on the bean named mailExecutor
    public void sendWelcome(String email) { }                                 // void: exceptions go to AsyncUncaughtExceptionHandler
}                                                                             // end class
```

**Running work on a timetable:**
```java
// not run: three kinds of schedule
import java.util.concurrent.TimeUnit;                                         // time units
import org.springframework.scheduling.annotation.Scheduled;                   // annotation
import org.springframework.stereotype.Component;                              // bean

@Component                                                                    // must be a bean
class Jobs {                                                                  // scheduled jobs
    @Scheduled(fixedDelay = 30, timeUnit = TimeUnit.SECONDS)                  // 30 s after the previous run ENDS
    void pollPartnerFeed() { }                                                // void, no arguments

    @Scheduled(fixedRate = 60_000, initialDelay = 10_000)                     // every 60 s from the previous START; first after 10 s
    void publishMetrics() { }                                                 // default unit is milliseconds

    @Scheduled(cron = "0 30 2 * * *", zone = "Asia/Kolkata")                  // 02:30:00 every day, India time
    void nightlyCleanup() { }                                                 // six fields: second minute hour day month weekday
}                                                                             // end class
```

**Publishing and listening to events:**
```java
// not run: an event, a publisher and two kinds of listener
import org.springframework.context.ApplicationEventPublisher;                 // publishing API
import org.springframework.context.event.EventListener;                       // plain listener
import org.springframework.stereotype.*;                                      // Service, Component
import org.springframework.transaction.annotation.Transactional;              // transactions
import org.springframework.transaction.event.TransactionalEventListener;      // transaction-bound listener

record OrderPlaced(long orderId, String email) {}                             // any object can be an event

@Service class OrderService {                                                 // the publisher
    private final ApplicationEventPublisher events;                           // injected by Spring
    OrderService(ApplicationEventPublisher events) { this.events = events; }  // constructor injection
    @Transactional public void place(long id, String email) {                 // inside a transaction
        // save the order ...
        events.publishEvent(new OrderPlaced(id, email));                      // announce it; listeners decide what to do
    }                                                                         // end place
}                                                                             // end class

@Component class OrderListeners {                                             // the listeners
    @EventListener                                                            // runs immediately, same thread, inside the transaction
    void audit(OrderPlaced e) { }                                             // an exception here rolls back the order

    @TransactionalEventListener                                               // default phase AFTER_COMMIT: only if the order really saved
    void email(OrderPlaced e) { }                                             // a failure here can't undo the order
}                                                                             // end class
```

## 4. How it works inside: a caching proxy in 60 lines
> **In one line:** `@Cacheable` works because callers hold a *proxy*; the proxy checks the cache and only calls your real object on a miss, so calls that never go through the proxy are never cached.
>
> **Picture:** a receptionist in front of an expert: visitors ask the receptionist, who answers from notes when possible; but if the expert talks to herself in her office, the receptionist never hears it.

Spring builds the proxy with CGLIB or JDK dynamic proxies (Day 12). The JDK version is easy to write ourselves with `java.lang.reflect.Proxy`: every call on the proxy goes to one `invoke` method, where we can look for our own `@Cached` annotation.

```java
import java.lang.annotation.*;                                                // annotation support
import java.lang.reflect.*;                                                   // Proxy, Method, InvocationHandler
import java.util.*;                                                           // maps and lists

public class MiniCacheProxy {                                                 // a hand-made @Cacheable
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD)           // visible at runtime, on methods
    @interface Cached { String value(); }                                     // our version of @Cacheable("name")

    interface ProductLookup {                                                 // JDK proxies need an interface
        @Cached("products") String find(long id);                             // cached method
        String findTwice(long id);                                            // NOT cached; calls find() internally
    }                                                                         // end interface

    static class RealLookup implements ProductLookup {                        // the real bean
        int dbCalls = 0;                                                      // counts "slow" database reads
        public String find(long id) { dbCalls++; return "product-" + id; }    // pretend this takes 200 ms
        public String findTwice(long id) { return find(id) + "," + find(id); } // self-invocation: this.find(), no proxy
    }                                                                         // end class

    static Object proxyFor(Object target, Map<String, Map<Object, Object>> caches) { // wraps any bean
        InvocationHandler h = (proxy, m, args) -> {                           // every proxy call lands here
            Cached c = m.getAnnotation(Cached.class);                         // is the interface method annotated?
            if (c == null) return m.invoke(target, args);                     // no: just call the real object
            Map<Object, Object> cache = caches.computeIfAbsent(c.value(), k -> new HashMap<>()); // the named cache
            Object key = args[0];                                             // single parameter = the key (Spring's rule)
            if (cache.containsKey(key)) { System.out.println("  HIT  " + c.value() + "[" + key + "]"); return cache.get(key); } // hit: real method skipped
            System.out.println("  MISS " + c.value() + "[" + key + "]");      // miss
            Object value = m.invoke(target, args);                            // call the real method
            cache.put(key, value);                                            // remember the answer
            return value;                                                     // return it
        };                                                                    // end handler
        return Proxy.newProxyInstance(MiniCacheProxy.class.getClassLoader(),  // create the proxy class
                target.getClass().getInterfaces(), h);                        // implementing the bean's interfaces
    }                                                                         // end proxyFor

    public static void main(String[] args) {                                  // demo
        RealLookup real = new RealLookup();                                   // the real bean
        Map<String, Map<Object, Object>> caches = new HashMap<>();            // the "CacheManager"
        ProductLookup lookup = (ProductLookup) proxyFor(real, caches);        // what other beans get injected
        System.out.println("find(1) twice through the proxy:");               // case 1
        lookup.find(1); lookup.find(1);                                       // second call is a hit
        System.out.println("  db calls so far: " + real.dbCalls);             // 1
        System.out.println("findTwice(2) through the proxy:");                // case 2
        System.out.println("  result: " + lookup.findTwice(2));               // not annotated, and inner calls skip the proxy
        System.out.println("  db calls so far: " + real.dbCalls);             // 3: both inner calls went to the database
        System.out.println("find(2) through the proxy:");                     // case 3
        lookup.find(2);                                                       // still a miss: inner calls never filled the cache
        System.out.println("  db calls so far: " + real.dbCalls);             // 4
        System.out.println("cache contents: " + caches);                      // what was stored
    }                                                                         // end main
}                                                                             // end class
```
```text
find(1) twice through the proxy:
  MISS products[1]
  HIT  products[1]
  db calls so far: 1
findTwice(2) through the proxy:
  result: product-2,product-2
  db calls so far: 3
find(2) through the proxy:
  MISS products[2]
  db calls so far: 4
cache contents: {products={1=product-1, 2=product-2}}
```

**Dry run: who calls whom**

| Call | Goes through proxy? | Cache before | Result | `dbCalls` after |
|---|---|---|---|---|
| `lookup.find(1)` | yes | `{}` | MISS, store `1 → product-1` | 1 |
| `lookup.find(1)` | yes | `{1}` | HIT, real method skipped | 1 |
| `lookup.findTwice(2)` | yes, but not annotated | `{1}` | handler calls the real `findTwice` | 1 |
| ↳ `this.find(2)` (inside) | **no**: `this` is the real object | `{1}` | real method, no caching | 2 |
| ↳ `this.find(2)` (inside) | **no** | `{1}` | real method again | 3 |
| `lookup.find(2)` | yes | `{1}` | MISS, store `2 → product-2` | 4 |

**What this teaches:**
- The cache lives *outside* your object, in the proxy's handler. Your method body knows nothing about it.
- `findTwice` called `find` twice and both went to the database: that's the self-invocation trap. The fixes are the same as for `@Transactional` (Day 12): move the cached method to another bean, or inject the proxy of yourself (`@Lazy` self-reference), or use the cache API directly.
- A cache only helps for calls **from other beans**, so annotate the method that other beans call.
- Spring's real interceptor adds what we skipped: key expressions, `condition`/`unless`, `sync`, several caches per method, and error handling (`CacheErrorHandler`).

## 5. Cache keys, conditions, `unless` and nulls
> **In one line:** the key decides which calls share an answer; get it wrong and users see each other's data, or the cache never hits.
>
> **Picture:** pigeonholes in a mail room: labelling them only by surname mixes up two people called Kumar.

**Spring's default key (`SimpleKeyGenerator`):**
- no parameters → `SimpleKey.EMPTY` (one entry for the whole cache);
- one parameter → the parameter itself (so its `equals`/`hashCode` must be correct);
- several parameters → a `SimpleKey` holding all of them, compared element by element.

The key does **not** include the method name or the class. Two methods that share a cache name and have the same single argument share entries, which is a classic bug.

```java
import java.util.*;                                                           // collections

public class CacheKeys {                                                      // Spring's key rules in plain Java
    record SimpleKey(List<Object> params) {                                   // value-based equality like Spring's SimpleKey
        static final SimpleKey EMPTY = new SimpleKey(List.of());              // key for no-argument methods
    }                                                                         // end record

    static Object key(Object... params) {                                     // SimpleKeyGenerator.generateKey
        if (params.length == 0) return SimpleKey.EMPTY;                       // no parameters
        if (params.length == 1 && params[0] != null && !params[0].getClass().isArray()) return params[0]; // one plain parameter
        return new SimpleKey(Arrays.asList(params));                          // several (or null/array): wrap them all
    }                                                                         // end key

    static final Map<Object, Object> users = new HashMap<>();                 // ONE cache named "users"

    static Object cached(Object key, java.util.function.Supplier<Object> body) { // @Cacheable("users") behaviour
        return users.computeIfAbsent(key, k -> body.get());                   // miss: run body; hit: return stored value
    }                                                                         // end cached

    record Point(int x, int y) {}                                             // a record: equals/hashCode by value
    static class BadPoint { int x, y; BadPoint(int x, int y) { this.x = x; this.y = y; } } // no equals/hashCode

    public static void main(String[] args) {                                  // demo
        System.out.println("key()          = " + key());                      // EMPTY
        System.out.println("key(7)         = " + key(7));                     // the Integer itself
        System.out.println("key(7, \"IN\")   = " + key(7, "IN"));             // SimpleKey of both
        System.out.println("same SimpleKey? " + key(7, "IN").equals(key(7, "IN"))); // true: compared by value

        Object user = cached(key(7L), () -> "User(7, Asha)");                 // findUser(7) -> cache "users"
        Object count = cached(key(7L), () -> 42);                             // countOrders(7) also uses cache "users"!
        System.out.println("findUser(7)    -> " + user);                      // the user
        System.out.println("countOrders(7) -> " + count + "   <- wrong: the user came back"); // collision

        Map<Object, Object> points = new HashMap<>();                         // a cache keyed by objects
        points.put(key(new Point(1, 2)), "A");                                // store with a record key
        System.out.println("record key hit?   " + points.containsKey(key(new Point(1, 2)))); // true
        points.put(key(new BadPoint(1, 2)), "B");                             // store with an identity-based key
        System.out.println("BadPoint key hit? " + points.containsKey(key(new BadPoint(1, 2)))); // false: never hits
    }                                                                         // end main
}                                                                             // end class
```
```text
key()          = SimpleKey[params=[]]
key(7)         = 7
key(7, "IN")   = SimpleKey[params=[7, IN]]
same SimpleKey? true
findUser(7)    -> User(7, Asha)
countOrders(7) -> User(7, Asha)   <- wrong: the user came back
record key hit?   true
BadPoint key hit? false
```

**How to fix the collision:** give each method its own cache name (`users`, `orderCounts`), or include something distinguishing in the key: `@Cacheable(cacheNames = "users", key = "'count:' + #id")`.

**`condition` and `unless`: when they're evaluated**

| Attribute | Evaluated | Can see `#result`? | Effect when it says no |
|---|---|---|---|
| `condition = "#id > 0"` | **before** the call | no | no caching at all for this call: no lookup, no store |
| `unless = "#result == null"` | **after** the call | yes | the result is returned but not stored |

- **Null results:** by default a `null` return *is* stored (the simple and Caffeine caches allow null values), so "not found" is remembered. That is useful against repeated lookups of missing ids, but bad if the item is created a second later. Use `unless = "#result == null"` or a short TTL.
- **`sync = true`** locks per key while one thread computes (see section 7). It can't be combined with `unless`, and a method can use only one cache when `sync` is set.
- **`@CachePut`** always runs the method and stores the result; don't put `@Cacheable` and `@CachePut` on the same method.
- **`@CacheEvict`** removes after the method succeeds; `beforeInvocation = true` removes even if the method then throws.
- **Key expressions** use SpEL: `#id`, `#p0`, `#user.email`, `#root.methodName`, `#result` (only in `unless`/`@CachePut` keys).

## 6. Choosing a cache provider, eviction and expiry
> **In one line:** Boot picks a cache from the classpath; for production you want a *bounded* local cache (Caffeine) or a *shared* one (Redis), never the unbounded default map.
>
> **Picture:** a fridge: limited space (size bound), food goes off (TTL), and the oldest untouched leftovers are thrown out first (LRU).

**How Boot chooses** (when you haven't defined a `CacheManager` bean), checking in this order: Generic (a `Cache` bean), JCache (JSR-107), Hazelcast, Infinispan, Couchbase, Redis, Caffeine, Cache2k, and finally **Simple** (a `ConcurrentHashMap` per cache: no size limit, no expiry, fine for learning only). `spring.cache.type=caffeine` forces a choice, and `spring.cache.type=none` turns caching off (useful in some tests).

| | Caffeine (local) | Redis (shared) |
|---|---|---|
| Where data lives | inside each JVM's heap | in a separate server |
| Speed | nanoseconds, no network | ~0.2–1 ms network round trip |
| Consistency across pods | each pod has its own copy (can differ) | one copy for everyone |
| Survives restarts | no | yes |
| Config | `spring.cache.caffeine.spec=maximumSize=500,expireAfterWrite=10m` | `spring.cache.redis.time-to-live=10m` |
| Values must be | any object | serialisable (JSON or JDK serialisation) |
| Typical use | reference data, per-pod hot items | sessions, data that must look the same on all pods |

Many systems use both: Caffeine as a small first level and Redis behind it.

**Expiry vs eviction:**
- `expireAfterWrite=10m`: the entry is gone 10 minutes after it was stored, however often it's read. Bounds staleness.
- `expireAfterAccess=10m`: gone after 10 minutes *without reads*. Hot entries can live forever (and be stale forever).
- `maximumSize=10000`: when full, Caffeine evicts entries it predicts are least useful (Window TinyLFU, close to LRU in effect).
- `refreshAfterWrite=5m` (needs a `CacheLoader`): after 5 minutes the next read returns the old value *and* triggers a background reload, so no request waits.

The program below builds an LRU cache with a TTL on a fake clock, using `LinkedHashMap` in access order (its `removeEldestEntry` hook is how LRU caches are often written in interviews).

```java
import java.util.*;                                                           // LinkedHashMap

public class LruTtl {                                                         // LRU + expire-after-write on a fake clock
    static long now = 0;                                                      // fake clock in seconds

    static class Cache<K, V> {                                                // a tiny Caffeine-like cache
        record Entry<V>(V value, long writtenAt) {}                           // value plus write time
        final int maxSize; final long ttl;                                    // limits
        int hits, misses, evictions, expirations;                             // statistics
        final LinkedHashMap<K, Entry<V>> map;                                 // the storage
        Cache(int maxSize, long ttl) {                                        // constructor
            this.maxSize = maxSize; this.ttl = ttl;                           // remember limits
            this.map = new LinkedHashMap<>(16, 0.75f, true) {                 // true = access order: get() moves to the end
                protected boolean removeEldestEntry(Map.Entry<K, Entry<V>> e) { // called after each put
                    boolean full = size() > Cache.this.maxSize;               // over the limit?
                    if (full) { evictions++; System.out.println("    evict LRU " + e.getKey()); } // the first entry is least recently used
                    return full;                                              // true removes it
                }                                                             // end hook
            };                                                                // end map
        }                                                                     // end constructor
        V get(K key, java.util.function.Function<K, V> loader) {              // cache-aside lookup
            Entry<V> e = map.get(key);                                        // also marks it recently used
            if (e != null && now - e.writtenAt() >= ttl) {                    // present but too old
                map.remove(key); expirations++; e = null;                     // treat as missing
                System.out.println("    expired " + key);                     // show it
            }                                                                 // end expiry check
            if (e != null) { hits++; return e.value(); }                      // fresh hit
            misses++;                                                         // miss
            V v = loader.apply(key);                                          // load from the "database"
            map.put(key, new Entry<>(v, now));                                // store with the write time
            return v;                                                         // return the fresh value
        }                                                                     // end get
    }                                                                         // end class

    public static void main(String[] args) {                                  // demo
        Cache<String, String> c = new Cache<>(3, 60);                         // at most 3 entries, 60 s TTL
        String[][] steps = {{"0", "A"}, {"5", "B"}, {"10", "C"}, {"15", "A"}, {"20", "D"}, {"30", "B"}, {"70", "A"}, {"75", "C"}}; // (time, key)
        for (String[] s : steps) {                                            // run the timeline
            now = Long.parseLong(s[0]);                                       // move the clock
            int before = c.misses;                                            // to see whether this was a miss
            c.get(s[1], k -> k.toLowerCase());                                // load = lower-case the key
            System.out.printf("t=%2d get %s -> %s   order now %s%n", now, s[1], c.misses > before ? "MISS" : "hit ", c.map.keySet()); // LRU order, oldest first
        }                                                                     // end timeline
        System.out.printf("hits=%d misses=%d evictions=%d expirations=%d%n", c.hits, c.misses, c.evictions, c.expirations); // summary
    }                                                                         // end main
}                                                                             // end class
```
```text
t= 0 get A -> MISS   order now [A]
t= 5 get B -> MISS   order now [A, B]
t=10 get C -> MISS   order now [A, B, C]
t=15 get A -> hit    order now [B, C, A]
    evict LRU B
t=20 get D -> MISS   order now [C, A, D]
    evict LRU C
t=30 get B -> MISS   order now [A, D, B]
    expired A
t=70 get A -> MISS   order now [D, B, A]
    evict LRU D
t=75 get C -> MISS   order now [B, A, C]
hits=1 misses=7 evictions=3 expirations=1
```

**Dry run (max 3, TTL 60 s; order is oldest → newest use):**

| t | get | What happens | Order after |
|---|---|---|---|
| 0 | A | miss, store A@0 | A |
| 5 | B | miss, store B@5 | A B |
| 10 | C | miss, store C@10 | A B C |
| 15 | A | hit; A becomes most recent | B C A |
| 20 | D | miss; size 4 > 3, evict eldest **B** | C A D |
| 30 | B | miss (it was evicted); evict eldest **C** | A D B |
| 70 | A | A was written at 0: 70 − 0 ≥ 60 → expired, reload A@70 | D B A |
| 75 | C | miss (evicted at t=30); evict eldest **D** | B A C |

Note at t=15: reading A made it "recent", so B was evicted instead of A. But A was still written at t=0, so expire-after-write removed it at t=70 even though it was popular. That is the point of `expireAfterWrite`: it caps how stale a value can be.

## 7. Cache stampede and `sync = true`
> **In one line:** when a hot key is missing, every concurrent request recomputes it unless one request is made to load while the others wait.
>
> **Picture:** the café runs out of today's special and twenty waiters walk into the kitchen to ask for it at once, instead of one asking and the rest waiting.

By default Spring's cache abstraction **doesn't lock**: if 50 threads miss the same key at the same moment, the method runs 50 times. `@Cacheable(sync = true)` asks the provider to lock that entry so one thread computes and the others wait for its value. `ConcurrentHashMap.computeIfAbsent` gives exactly that per-key behaviour, which is how the Simple and Caffeine providers implement it.

```java
import java.util.concurrent.*;                                                // executors, maps, latches
import java.util.concurrent.atomic.AtomicInteger;                             // counter

public class Stampede {                                                       // 50 requests for one cold key
    static final AtomicInteger loads = new AtomicInteger();                   // how often the "database" was hit

    static String slowLoad(String key) {                                      // the expensive call
        loads.incrementAndGet();                                              // count it
        try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } // 100 ms query
        return key.toUpperCase();                                             // the value
    }                                                                         // end slowLoad

    static int run(boolean sync) throws Exception {                           // one experiment
        loads.set(0);                                                         // reset the counter
        ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();  // empty cache: the key just expired
        ExecutorService pool = Executors.newFixedThreadPool(50);              // 50 concurrent requests
        CountDownLatch start = new CountDownLatch(1);                         // release all threads together
        for (int i = 0; i < 50; i++) {                                        // submit 50 requests
            pool.submit(() -> {                                               // one request
                start.await();                                                // wait for the start signal
                if (sync) return cache.computeIfAbsent("menu", Stampede::slowLoad); // per-key lock: one loader, others wait
                String v = cache.get("menu");                                 // plain cache-aside: check...
                if (v == null) { v = slowLoad("menu"); cache.put("menu", v); } // ...then load: everyone who missed loads
                return v;                                                     // the answer
            });                                                               // end request
        }                                                                     // end submit
        start.countDown();                                                    // go!
        pool.shutdown(); pool.awaitTermination(10, TimeUnit.SECONDS);         // wait for all requests
        return loads.get();                                                   // how many loads happened
    }                                                                         // end run

    public static void main(String[] args) throws Exception {                 // demo
        int plain = run(false);                                               // without locking
        System.out.println("without sync: more than 1 load? " + (plain > 1) + (plain >= 40 ? " (most requests loaded)" : "")); // nearly all 50 typically
        System.out.println("with sync:    loads = " + run(true));             // exactly one
    }                                                                         // end main
}                                                                             // end class
```
```text
without sync: more than 1 load? true (most requests loaded)
with sync:    loads = 1
```

The exact "without sync" count changes from run to run (usually 50 here, because every thread checks before the first 100 ms load finishes), so the program prints a yes/no answer instead of the number.

**Fixes, from simplest:**
1. `@Cacheable(cacheNames = "menu", sync = true)`: one loader per key **per JVM**. With 10 pods you get up to 10 loads, which is usually fine.
2. **Refresh ahead** (`refreshAfterWrite` with Caffeine): popular keys are reloaded in the background before they expire, so readers never see a miss.
3. **Jittered TTLs**: expire after 10 minutes ± 1 minute so thousands of keys loaded together don't expire together.
4. **Serve stale while revalidating**: keep the old value and reload asynchronously.
5. For a shared cache across pods, a short Redis lock around the reload (`SET key value NX PX 5000`).

## 8. Keeping the cache correct: invalidation and the stale-write race
> **In one line:** evict on every write path, prefer evicting over putting, keep a TTL as a safety net, and know that a read racing a write can still put old data back.
>
> **Picture:** updating a shop window display: if one assistant replaces the price tag while another, still holding the old tag from the stockroom, puts it back up a second later, the window shows the old price.

**Write strategies:**
- **Evict on write** (`@CacheEvict` after updating the database): the next read loads fresh data. Simple and usually right.
- **Put on write** (`@CachePut`): saves one database read, but two concurrent writes can store their values in the opposite order from the database commits.
- **Write-through / write-behind:** the cache itself writes to the database (common with some data grids, less with Spring's annotations).

**The race that eviction alone doesn't fix** (cache-aside):

| Time | Reader thread | Writer thread | Database | Cache |
|---|---|---|---|---|
| 1 | miss on `price:7` | | 100 | – |
| 2 | reads DB: **100** | | 100 | – |
| 3 | (paused, e.g. GC) | updates DB to 120 | 120 | – |
| 4 | | evicts `price:7` | 120 | – |
| 5 | puts **100** into cache | | 120 | **100** (stale!) |

The cache now serves 100 until the entry expires. The program replays this timeline step by step (no real threads, so it's deterministic) and shows two defences: a TTL that bounds the damage, and **delayed double delete** (evict again shortly after the write).

```java
import java.util.*;                                                           // maps

public class StaleRace {                                                      // cache-aside race, replayed deterministically
    static final Map<String, Integer> db = new HashMap<>(Map.of("price:7", 100)); // the database
    static final Map<String, int[]> cache = new HashMap<>();                  // key -> {value, writtenAt}
    static int now = 0;                                                       // fake clock (seconds)

    static Integer read(String key, int ttl) {                                // what a reader sees right now
        int[] e = cache.get(key);                                             // cache lookup
        if (e != null && now - e[1] < ttl) return e[0];                       // fresh hit
        return db.get(key);                                                   // miss (or expired): the database
    }                                                                         // end read

    static void scenario(String name, boolean doubleDelete, int ttl) {        // replay the five steps
        db.put("price:7", 100); cache.clear(); now = 0;                       // reset
        int readerSaw = db.get("price:7");                                    // t1-t2: reader misses and reads 100
        now = 1; db.put("price:7", 120);                                      // t3: writer updates the DB
        cache.remove("price:7");                                              // t4: writer evicts
        now = 2; cache.put("price:7", new int[]{readerSaw, now});             // t5: the slow reader stores the OLD value
        if (doubleDelete) { now = 3; cache.remove("price:7"); }               // writer evicts again ~1 s later
        System.out.printf("%-26s t=3: %d   t=30: %d   t=70: %d%n", name,     // what users see over time
                at(3, ttl), at(30, ttl), at(70, ttl));                        // three moments
    }                                                                         // end scenario

    static int at(int t, int ttl) {                                           // read at time t (moves the clock forward)
        now = t;                                                              // set the clock
        Integer v = read("price:7", ttl);                                     // what the user gets
        if (cache.get("price:7") == null || now - cache.get("price:7")[1] >= ttl) cache.put("price:7", new int[]{db.get("price:7"), now}); // a miss refills
        return v;                                                             // report it
    }                                                                         // end at

    public static void main(String[] args) {                                  // demo
        System.out.println("database is 120 after t=1; users should see 120"); // the truth
        scenario("evict only, no TTL", false, Integer.MAX_VALUE);             // stale forever
        scenario("evict only, TTL 60 s", false, 60);                          // stale until the TTL
        scenario("evict + double delete", true, 60);                          // fixed quickly
    }                                                                         // end main
}                                                                             // end class
```
```text
database is 120 after t=1; users should see 120
evict only, no TTL         t=3: 100   t=30: 100   t=70: 100
evict only, TTL 60 s       t=3: 100   t=30: 100   t=70: 120
evict + double delete      t=3: 120   t=30: 120   t=70: 120
```

**Reading the output:** with no TTL the wrong price stays until someone evicts it again (here: forever). A 60-second TTL limits the damage to about a minute. Evicting a second time a moment after the write removes the stale entry the slow reader put back (it's still a race in theory, but the window becomes tiny).

**Rules that keep caches honest:**
- Every write path evicts: API updates, admin screens, batch imports, *and* changes made directly in the database (those need a message or a TTL).
- Always set a TTL, even with eviction: it is the safety net for the paths you forgot.
- Never cache user-specific data under a key that doesn't include the user.
- Cache **DTOs**, not JPA entities (lazy proxies and session-bound objects don't belong in a cache).
- With several pods and a local cache, decide how stale is acceptable; if "never", use a shared cache or broadcast evictions.

## 9. `@Async` inside: the proxy, the executor and the order core → queue → max → reject
> **In one line:** `@Async` submits your method call to an executor and returns at once; with a thread pool, extra threads beyond the core size are created **only when the queue is full**, which surprises almost everyone.
>
> **Picture:** a bank with 2 permanent tellers, a waiting area with 3 chairs, and 2 temporary tellers who are called in only when every chair is taken; when even they are busy, new customers are turned away.

**What the async proxy does:** it wraps the call in a task, submits it to an executor and returns:
- `void` → returns immediately; the caller never learns about failures.
- `CompletableFuture<T>` (or `Future<T>`) → returns a future at once; the real result or exception arrives later.
- Any other return type can't work asynchronously; Spring returns `null` to the caller and the real result is lost.

**Which executor runs it** (Boot 4):
1. `@Async("mailExecutor")` → that bean.
2. Otherwise, an `AsyncConfigurer` bean's `getAsyncExecutor()`.
3. Otherwise, the auto-configured `applicationTaskExecutor`: a `ThreadPoolTaskExecutor` (8 core threads, **unbounded queue**, thread names `task-1`, `task-2`...), or a `SimpleAsyncTaskExecutor` on virtual threads when `spring.threads.virtual.enabled=true`.
4. If you define your own `Executor` bean, Boot's one backs off (unless `spring.task.execution.mode=force`); Spring MVC still needs a bean named `applicationTaskExecutor`.

**The order of a thread pool** (`java.util.concurrent.ThreadPoolExecutor`, which `ThreadPoolTaskExecutor` wraps), for each new task:
1. fewer than **core** threads running → start a new thread;
2. else if the **queue** has room → queue it;
3. else if fewer than **max** threads → start an extra thread;
4. else → **reject** (Spring's default throws `TaskRejectedException`).

So with an unbounded queue (Boot's default), step 3 never happens and `max-size` is ignored: 8 threads work while everything else waits in a queue that can grow until memory runs out.

```java
import java.util.concurrent.*;                                                // ThreadPoolExecutor and friends

public class PoolOrder {                                                      // core -> queue -> max -> reject
    public static void main(String[] args) throws Exception {                 // demo
        CountDownLatch release = new CountDownLatch(1);                       // keeps every task busy until we say so
        ThreadPoolExecutor pool = new ThreadPoolExecutor(                     // the pool behind ThreadPoolTaskExecutor
                2, 4,                                                         // core 2, max 4
                60, TimeUnit.SECONDS,                                         // keep-alive for extra threads
                new ArrayBlockingQueue<>(3),                                  // queue capacity 3
                new ThreadPoolExecutor.AbortPolicy());                        // when full: throw (Spring's default too)
        for (int i = 1; i <= 8; i++) {                                        // submit 8 long tasks
            int id = i;                                                       // effectively final copy
            String where;                                                     // what happened to this task
            int threadsBefore = pool.getPoolSize(), queuedBefore = pool.getQueue().size(); // state before
            try {                                                             // submission can be rejected
                pool.execute(() -> { try { release.await(); } catch (InterruptedException e) { } }); // a task that blocks
                if (pool.getPoolSize() > threadsBefore) where = threadsBefore < 2 ? "new core thread" : "queue full -> extra thread"; // a thread was added
                else where = "queued";                                        // otherwise it waits in the queue
            } catch (RejectedExecutionException e) {                          // queue full and max threads busy
                where = "REJECTED";                                           // turned away
            }                                                                 // end try
            System.out.printf("task %d: %-26s threads=%d queued=%d%n", id, where, pool.getPoolSize(), pool.getQueue().size()); // state after
        }                                                                     // end loop
        release.countDown();                                                  // let all tasks finish
        pool.shutdown();                                                      // no new tasks
        System.out.println("finished cleanly: " + pool.awaitTermination(5, TimeUnit.SECONDS)); // true
        System.out.println("completed tasks: " + pool.getCompletedTaskCount()); // 7 (one was rejected)
    }                                                                         // end main
}                                                                             // end class
```
```text
task 1: new core thread            threads=1 queued=0
task 2: new core thread            threads=2 queued=0
task 3: queued                     threads=2 queued=1
task 4: queued                     threads=2 queued=2
task 5: queued                     threads=2 queued=3
task 6: queue full -> extra thread threads=3 queued=3
task 7: queue full -> extra thread threads=4 queued=3
task 8: REJECTED                   threads=4 queued=3
finished cleanly: true
completed tasks: 7
```

**Dry run (core 2, queue 3, max 4):**

| Task | Threads before | Queue before | Rule that applies | Threads / queued after |
|---|---|---|---|---|
| 1 | 0 | 0 | threads < core → new thread | 1 / 0 |
| 2 | 1 | 0 | threads < core → new thread | 2 / 0 |
| 3 | 2 | 0 | core full, queue has room → queue | 2 / 1 |
| 4 | 2 | 1 | queue has room | 2 / 2 |
| 5 | 2 | 2 | queue has room | 2 / 3 |
| 6 | 2 | 3 | queue full, threads < max → extra thread | 3 / 3 |
| 7 | 3 | 3 | queue full, threads < max → extra thread | 4 / 3 |
| 8 | 4 | 3 | queue full, threads = max → **reject** | 4 / 3 |

Notice that task 6 runs *before* tasks 3, 4 and 5, which have been waiting in the queue longer. Thread pools don't promise first-come first-served across threads.

**Choosing settings:**
- **CPU-bound work:** about as many threads as cores; a bounded queue.
- **Blocking I/O (HTTP calls, email):** more threads, or virtual threads (`spring.threads.virtual.enabled=true`). With virtual threads there is no pool to size, so limit concurrency to protect downstream systems with `spring.task.execution.simple.concurrency-limit`.
- **Always bound the queue** (`queue-capacity`) and decide what rejection means: fail the request, fall back, or `CallerRunsPolicy` (the submitting thread runs the task itself, which slows producers down naturally).
- **Name the threads** (`thread-name-prefix`) so thread dumps and logs show which pool is busy.
- **Separate pools for separate jobs** (`@Async("mailExecutor")`), so slow emails can't starve report generation.

## 10. Async exceptions and lost context
> **In one line:** an exception in async code is stored in a future or handed to a handler; if nobody looks, it's gone. ThreadLocal values (MDC, security context, transactions) don't follow the task to the new thread unless you copy them.
>
> **Picture:** sending a courier: if the parcel is undeliverable and you never check the tracking page, you'll never know; and the courier doesn't carry your office badge unless you hand it over.

```java
import java.util.*;                                                           // maps
import java.util.concurrent.*;                                                // executors and futures

public class AsyncErrors {                                                    // what happens to errors and context
    static final ThreadLocal<Map<String, String>> MDC = ThreadLocal.withInitial(HashMap::new); // a mini MDC

    static Runnable copyContext(Runnable task) {                              // what a TaskDecorator does
        Map<String, String> captured = new HashMap<>(MDC.get());              // runs on the SUBMITTING thread: take a copy
        return () -> {                                                        // runs on the worker thread
            MDC.get().putAll(captured);                                       // restore the copy
            try { task.run(); } finally { MDC.get().clear(); }                // run, then clean up (pool threads are reused)
        };                                                                    // end wrapper
    }                                                                         // end copyContext

    public static void main(String[] args) throws Exception {                 // demo
        ExecutorService pool = Executors.newSingleThreadExecutor();           // one worker, so the order is predictable

        CompletableFuture<Void> fireAndForget = CompletableFuture.runAsync(() -> { // like an @Async void method
            throw new IllegalStateException("SMTP down");                     // fails on the worker
        }, pool);                                                             // run on our pool
        Thread.sleep(200);                                                    // the caller has moved on
        System.out.println("1. fire-and-forget: caller saw nothing; failed? " + fireAndForget.isCompletedExceptionally()); // true, but nobody checks

        CompletableFuture<String> withResult = CompletableFuture.supplyAsync(() -> { // like @Async CompletableFuture<String>
            if (true) throw new IllegalArgumentException("no such customer"); // fails
            return "report";                                                  // never reached
        }, pool);                                                             // run on our pool
        try { withResult.get(); }                                             // the caller waits for it
        catch (ExecutionException e) { System.out.println("2. get() throws ExecutionException, cause: " + e.getCause().getMessage()); } // the cause is wrapped

        String handled = CompletableFuture.supplyAsync(() -> {                // the same failure...
            if (true) throw new IllegalArgumentException("no such customer"); // fails
            return "report";                                                  // never reached
        }, pool).exceptionally(ex -> "fallback after " + ex.getCause().getClass().getSimpleName()).get(); // ...turned into a value
        System.out.println("3. exceptionally(): " + handled);                 // handled explicitly

        MDC.get().put("traceId", "abc123");                                   // set on the request thread
        pool.submit(() -> System.out.println("4. plain submit, traceId on worker = " + MDC.get().get("traceId"))).get(); // null: not copied
        pool.submit(copyContext(() -> System.out.println("5. decorated submit, traceId on worker = " + MDC.get().get("traceId")))).get(); // abc123
        pool.submit(() -> System.out.println("6. after the decorated task, worker MDC = " + MDC.get())).get(); // {}: cleaned up
        pool.shutdown();                                                      // stop the worker
    }                                                                         // end main
}                                                                             // end class
```
```text
1. fire-and-forget: caller saw nothing; failed? true
2. get() throws ExecutionException, cause: no such customer
3. exceptionally(): fallback after IllegalArgumentException
4. plain submit, traceId on worker = null
5. decorated submit, traceId on worker = abc123
6. after the decorated task, worker MDC = {}
```

**In Spring:**
- For `@Async void` methods, uncaught exceptions go to the `AsyncUncaughtExceptionHandler` (default: log at ERROR). Provide your own through `AsyncConfigurer` to add metrics or alerts.
- For `CompletableFuture` methods, the exception lives in the future. Someone must call `join()`/`get()` or attach `exceptionally`/`whenComplete`.
- A `TaskDecorator` bean is applied by Boot to the auto-configured executor; it's the place to copy MDC (exactly what `copyContext` does). With Micrometer's context propagation, `spring.task.execution.propagate-context=true` (Boot 4.2, default false) does this for you.
- **Transactions don't cross threads.** An `@Async` method called from a `@Transactional` method runs *outside* that transaction: it may not see uncommitted rows, and its own failure won't roll back the caller. If it needs data the caller just wrote, trigger it after commit (section 14).
- **Security context:** `SecurityContextHolder` is a ThreadLocal too; wrap the executor in `DelegatingSecurityContextAsyncTaskExecutor` if async code needs the user.

## 11. `@Scheduled`: fixed delay, fixed rate and cron when a run is slow
> **In one line:** fixed delay waits after each run ends, fixed rate tries to keep to a timetable and catches up after a slow run, and cron skips the slots it missed; none of them overlap a method with itself on the default single scheduler thread.
>
> **Picture:** three bus companies. One waits 2 minutes after each bus returns (fixed delay). One keeps a timetable and sends delayed buses back to back to catch up (fixed rate). One only leaves at the clock times printed on the sign and simply skips any it missed (cron).

**Rules from the Spring reference:**
- Scheduled methods return `void` and take no arguments; they must be on beans; `@EnableScheduling` must be present.
- Times are in **milliseconds** unless you set `timeUnit`; `initialDelay` delays the first run; `initialDelay` alone means "run once".
- Cron has **six** fields: second, minute, hour, day of month, month, day of week. Without `zone`, the server's default time zone is used.
- Boot's scheduler has **one thread** by default (`spring.task.scheduling.pool.size`), so all scheduled methods share it.

What happens when a run takes longer than the period? The program simulates a job that should run every 2 s, where the first run takes 5 s and later runs take 1 s, on a single scheduler thread:
- **fixed delay:** next start = previous end + 2;
- **fixed rate** (Java's `scheduleAtFixedRate`, which Spring uses): planned times are 0, 2, 4, 6..., and a run starts at its planned time or as soon as the previous run ends, whichever is later;
- **cron `*/2 * * * * *`:** after each run, the next time is the next matching second **after the run finished** (checked in Spring's `CronTrigger` source: it uses the last completion time), so missed slots are skipped.

```java
import java.util.*;                                                           // lists

public class ScheduleSim {                                                    // start times of a 2-second job, single thread
    static final int[] DURATION = {5, 1, 1, 1, 1, 1};                         // first run is slow, then 1 s each

    public static void main(String[] args) {                                  // demo
        List<String> delay = new ArrayList<>(), rate = new ArrayList<>(), cron = new ArrayList<>(); // results
        int end = 0;                                                          // fixed delay
        for (int i = 0; i < DURATION.length; i++) {                           // each run
            int start = (i == 0) ? 0 : end + 2;                               // 2 s after the previous run ENDS
            end = start + DURATION[i];                                        // when it finishes
            delay.add(start + "-" + end);                                     // record start-end
        }                                                                     // end fixed delay
        end = 0;                                                              // fixed rate
        for (int i = 0; i < DURATION.length; i++) {                           // each run
            int planned = i * 2;                                              // 0, 2, 4, 6 ... (timetable)
            int start = Math.max(planned, end);                               // late runs start as soon as the thread is free
            end = start + DURATION[i];                                        // finish time
            rate.add(start + "-" + end);                                      // record
        }                                                                     // end fixed rate
        end = 0;                                                              // cron */2
        int next = 0;                                                         // first matching second
        for (int i = 0; i < DURATION.length; i++) {                           // each run
            int start = next;                                                 // runs at the matching second
            end = start + DURATION[i];                                        // finish time
            next = (end / 2 + 1) * 2;                                         // next even second strictly AFTER the finish
            cron.add(start + "-" + end);                                      // record
        }                                                                     // end cron
        System.out.println("fixedDelay=2s : " + delay);                       // spaced by 2 s gaps
        System.out.println("fixedRate=2s  : " + rate);                        // catches up back to back
        System.out.println("cron */2      : " + cron);                        // skips missed slots
    }                                                                         // end main
}                                                                             // end class
```
```text
fixedDelay=2s : [0-5, 7-8, 10-11, 13-14, 16-17, 19-20]
fixedRate=2s  : [0-5, 5-6, 6-7, 7-8, 8-9, 10-11]
cron */2      : [0-5, 6-7, 8-9, 10-11, 12-13, 14-15]
```

**Dry run (fixed rate):**

| Run | Planned | Previous end | Start = max | End |
|---|---|---|---|---|
| 1 | 0 | – | 0 | 5 |
| 2 | 2 | 5 | 5 | 6 |
| 3 | 4 | 6 | 6 | 7 |
| 4 | 6 | 7 | 7 | 8 |
| 5 | 8 | 8 | 8 | 9 |
| 6 | 10 | 9 | 10 | 11 |

Runs 2–4 start back to back to catch up, then the timetable is back on track. Cron (`0-5, 6-7, 8-9, ...`) dropped the slots at 2 and 4 instead.

**Which to use:**
- **Polling** something (an inbox, a partner API) → `fixedDelay`: never piles up, always leaves a gap.
- **Sampling** at a steady rate (metrics, heartbeats) → `fixedRate`, as long as runs are shorter than the period.
- **Business times** ("02:30 every night", "9 am on weekdays") → `cron` with an explicit `zone`.
- **Overlap:** a method never overlaps *itself* on Spring's scheduler (the next run is planned only after the current one ends). Different methods run in parallel only if the pool has more than one thread. If you make the method `@Async`, runs *can* overlap: then you need a guard.

## 12. Cron expressions and time zones
> **In one line:** Spring cron is `second minute hour day-of-month month day-of-week`, all fields must match, and the time zone decides what "02:30" means.
>
> **Picture:** an alarm clock with six dials; the alarm rings only when every dial points at the current time.

| Field | Allowed | Examples |
|---|---|---|
| second | 0–59 | `0`, `*/10` |
| minute | 0–59 | `0,30`, `*/15` |
| hour | 0–23 | `9-17`, `2` |
| day of month | 1–31 (`?` = no restriction) | `1`, `L` (last day) |
| month | 1–12 or `JAN`–`DEC` | `*`, `JAN-MAR` |
| day of week | 0–7 (0 and 7 are Sunday) or `MON`–`SUN` | `MON-FRI` |

Macros: `@hourly`, `@daily` (`@midnight`), `@weekly`, `@monthly`, `@yearly`. In Spring's `CronExpression`, day-of-month and day-of-week are checked separately and **both** must match, so `0 0 0 13 * FRI` means "midnight on Friday the 13th" (classic Unix cron would run on every 13th *and* every Friday).

The program is a small cron engine (numbers, names, `*`, `?`, lists, ranges and steps) that finds the next fire times. Its results were cross-checked with an independent Python brute force (day by day, then every second of each matching day).

```java
import java.time.*;                                                           // dates, times, zones
import java.util.*;                                                           // sets, lists

public class CronNext {                                                       // a mini Spring-style cron engine
    static final List<String> DAYS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"); // 0..6
    static final List<String> MONTHS = List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"); // 1..12

    static int value(String s, List<String> names, int base) {                // "MON" -> 1, "5" -> 5
        int i = names == null ? -1 : names.indexOf(s.toUpperCase());          // a name?
        return i >= 0 ? i + base : Integer.parseInt(s);                       // name index or number
    }                                                                         // end value

    static Set<Integer> field(String spec, int min, int max, List<String> names, int base) { // parse one field
        Set<Integer> out = new TreeSet<>();                                   // allowed values
        for (String part : spec.split(",")) {                                 // lists: a,b,c
            String range = part; int step = 1;                                // default step
            if (part.contains("/")) { range = part.split("/")[0]; step = Integer.parseInt(part.split("/")[1]); } // a-b/n or */n
            int lo = min, hi = max;                                           // "*" or "?"
            if (!range.equals("*") && !range.equals("?")) {                   // explicit value or range
                String[] ab = range.split("-");                               // a-b ?
                lo = value(ab[0], names, base);                               // start
                hi = ab.length > 1 ? value(ab[1], names, base) : (part.contains("/") ? max : lo); // end ("5/10" runs to max)
            }                                                                 // end explicit
            for (int v = lo; v <= hi; v += step) out.add(v);                  // expand
        }                                                                     // end parts
        return out;                                                           // the set
    }                                                                         // end field

    static List<ZonedDateTime> next(String cron, ZonedDateTime after, int count) { // the next `count` fire times
        if (cron.equals("@hourly")) cron = "0 0 * * * *";                     // macro
        if (cron.equals("@daily")) cron = "0 0 0 * * *";                      // macro
        String[] f = cron.trim().split("\\s+");                               // six fields
        Set<Integer> sec = field(f[0], 0, 59, null, 0), min = field(f[1], 0, 59, null, 0), hour = field(f[2], 0, 23, null, 0); // time fields
        Set<Integer> dom = field(f[3], 1, 31, null, 0), mon = field(f[4], 1, 12, MONTHS, 1), dow = field(f[5], 0, 7, DAYS, 0); // date fields
        if (dow.contains(7)) dow.add(0);                                      // 7 is Sunday too
        List<ZonedDateTime> out = new ArrayList<>();                          // results
        LocalDate d = after.toLocalDate();                                    // start with the same day
        for (int day = 0; day < 3000 && out.size() < count; day++, d = d.plusDays(1)) { // up to ~8 years ahead
            if (!dom.contains(d.getDayOfMonth()) || !mon.contains(d.getMonthValue()) || !dow.contains(d.getDayOfWeek().getValue() % 7)) continue; // ALL must match
            for (int h : hour) for (int m : min) for (int s : sec) {          // times in increasing order
                ZonedDateTime t = ZonedDateTime.of(d, LocalTime.of(h, m, s), after.getZone()); // that local time in the zone
                if (t.isAfter(after) && out.size() < count && (out.isEmpty() || t.isAfter(out.get(out.size() - 1)))) out.add(t); // strictly later
            }                                                                 // end times
        }                                                                     // end days
        return out;                                                           // done
    }                                                                         // end next

    public static void main(String[] args) {                                  // demo
        ZoneId ist = ZoneId.of("Asia/Kolkata");                               // India
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 4, 10, 15, 30, 0, ist); // Friday 4 Dec 2026, 10:15:30 IST
        String[] exprs = {"0 */15 9-17 * * MON-FRI", "0 30 2 * * *", "0 0 0 13 * FRI", "@hourly", "0 0 9 1 JAN-MAR *"}; // examples
        for (String e : exprs) {                                              // each expression
            System.out.println(e);                                            // the expression
            for (ZonedDateTime t : next(e, now, 3)) System.out.println("   " + t.toLocalDateTime() + " IST  = " + t.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime() + " UTC"); // both zones
        }                                                                     // end expressions
    }                                                                         // end main
}                                                                             // end class
```
```text
0 */15 9-17 * * MON-FRI
   2026-12-04T10:30 IST  = 2026-12-04T05:00 UTC
   2026-12-04T10:45 IST  = 2026-12-04T05:15 UTC
   2026-12-04T11:00 IST  = 2026-12-04T05:30 UTC
0 30 2 * * *
   2026-12-05T02:30 IST  = 2026-12-04T21:00 UTC
   2026-12-06T02:30 IST  = 2026-12-05T21:00 UTC
   2026-12-07T02:30 IST  = 2026-12-06T21:00 UTC
0 0 0 13 * FRI
   2027-08-13T00:00 IST  = 2027-08-12T18:30 UTC
   2028-10-13T00:00 IST  = 2028-10-12T18:30 UTC
   2029-04-13T00:00 IST  = 2029-04-12T18:30 UTC
@hourly
   2026-12-04T11:00 IST  = 2026-12-04T05:30 UTC
   2026-12-04T12:00 IST  = 2026-12-04T06:30 UTC
   2026-12-04T13:00 IST  = 2026-12-04T07:30 UTC
0 0 9 1 JAN-MAR *
   2027-01-01T09:00 IST  = 2027-01-01T03:30 UTC
   2027-02-01T09:00 IST  = 2027-02-01T03:30 UTC
   2027-03-01T09:00 IST  = 2027-03-01T03:30 UTC
```

**What to notice:**
- `0 */15 9-17 * * MON-FRI` from 10:15:30 gives 10:30, not 10:15: the next time is always *strictly after* "now".
- `0 30 2 * * *` in IST is 21:00 **UTC the previous day**. A server in UTC without `zone = "Asia/Kolkata"` would run it at 02:30 UTC = 08:00 IST.
- Friday the 13th happens only one to three times a year; with Unix-style OR (every 13th plus every Friday) it would run about 63 times a year.
- **Daylight saving:** India has no DST, but zones like `Europe/London` skip 01:00–02:00 one night in spring and repeat it in autumn. A job at `0 30 1 * * *` in London may be skipped or shifted on those nights, so schedule critical jobs outside 01:00–03:00 local time, or use UTC.
- Test expressions in unit tests: `CronExpression.parse("0 30 2 * * *").next(LocalDateTime.of(...))`.

## 13. Running a job once in a cluster: lock tables (ShedLock)
> **In one line:** every pod runs every `@Scheduled` method, so a job that must run once needs a shared lock; ShedLock stores it as a database row with a "locked until" time.
>
> **Picture:** a single key to the store room hanging in the office: whoever takes it does the stock count; the key has a tag saying "return by 9:30" in case the person forgets.

ShedLock's JDBC provider keeps one row per job: `name`, `lock_until`, `locked_at`, `locked_by`. To acquire, a pod runs an `UPDATE ... SET lock_until = now + lockAtMostFor ... WHERE name = ? AND lock_until <= now`; if one row changed, it holds the lock. When the job ends, it sets `lock_until` to `max(now, locked_at + lockAtLeastFor)`.
- **`lockAtMostFor`**: a safety net if the pod dies while holding the lock; it must be longer than the job's normal run time.
- **`lockAtLeastFor`**: keeps the lock for a minimum time, so a pod whose clock is a few seconds behind (or whose scheduler fires a bit later) doesn't run the job again right after a very short run.

The program replays three situations with three pods on a fake clock.

```java
import java.util.*;                                                           // maps

public class LockTable {                                                      // ShedLock's lock row, simulated
    static long lockUntil = 0, lockedAt = 0; static String lockedBy = "";     // the single row for job "dailySummary"
    static long releaseAt = Long.MAX_VALUE, releaseValue = 0;                 // a running job's future unlock
    static List<String> runs = new ArrayList<>();                             // who actually ran the job

    static void applyRelease(long now) {                                      // jobs that finished by "now" have unlocked
        if (releaseAt <= now) { lockUntil = releaseValue; releaseAt = Long.MAX_VALUE; } // the unlock UPDATE happened
    }                                                                         // end applyRelease

    static boolean tryLock(String pod, long now, long atMost) {               // UPDATE ... WHERE lock_until <= now
        if (lockUntil > now) return false;                                    // 0 rows updated: someone holds it
        lockUntil = now + atMost; lockedAt = now; lockedBy = pod;             // 1 row updated: we hold it
        return true;                                                          // acquired
    }                                                                         // end tryLock

    static void fire(String pod, long now, long jobSeconds, long atMost, long atLeast, boolean crash) { // a scheduler trigger on one pod
        applyRelease(now);                                                    // see the row as it is at this moment
        if (!tryLock(pod, now, atMost)) { System.out.printf("  t=%4d %s: skipped (locked by %s until %d)%n", now, pod, lockedBy, lockUntil); return; } // someone else has it
        runs.add(pod + "@" + now);                                            // the job runs
        if (crash) { System.out.printf("  t=%4d %s: RUNS, then crashes without unlocking%n", now, pod); return; } // lock stays until atMost
        long end = now + jobSeconds;                                          // when the job finishes
        releaseAt = end; releaseValue = Math.max(end, lockedAt + atLeast);    // unlock: max(now, locked_at + lockAtLeastFor)
        System.out.printf("  t=%4d %s: RUNS for %ds, at t=%d sets lock_until=%d%n", now, pod, jobSeconds, end, releaseValue); // report
    }                                                                         // end fire

    static void reset(String title) { lockUntil = 0; lockedAt = 0; lockedBy = ""; releaseAt = Long.MAX_VALUE; runs.clear(); System.out.println(title); } // new scenario

    public static void main(String[] args) {                                  // demo
        reset("1. normal day: 3 pods fire within 2 s (clock skew), job takes 120 s, atMost=1800, atLeast=60"); // scenario 1
        fire("pod-a", 0, 120, 1800, 60, false); fire("pod-b", 1, 120, 1800, 60, false); fire("pod-c", 2, 120, 1800, 60, false); // three triggers
        System.out.println("  runs: " + runs);                                // one run

        reset("2. very short job (1 s), pod-c's clock is 5 s behind, atLeast=0"); // scenario 2
        fire("pod-a", 0, 1, 1800, 0, false); fire("pod-b", 0, 1, 1800, 0, false); fire("pod-c", 5, 1, 1800, 0, false); // pod-c fires after release
        System.out.println("  runs: " + runs + "  <- ran twice");             // double run
        reset("   same with atLeast=60");                                     // fix
        fire("pod-a", 0, 1, 1800, 60, false); fire("pod-b", 0, 1, 1800, 60, false); fire("pod-c", 5, 1, 1800, 60, false); // pod-c is blocked
        System.out.println("  runs: " + runs);                                // once

        reset("3. pod-a crashes mid-job; the job is due again at t=900 and t=1800 (atMost=1800)"); // scenario 3
        fire("pod-a", 0, 120, 1800, 60, true); fire("pod-b", 900, 120, 1800, 60, false); fire("pod-b", 1800, 120, 1800, 60, false); // lock expires at 1800
        System.out.println("  runs: " + runs);                                // pod-b takes over after atMost
    }                                                                         // end main
}                                                                             // end class
```
```text
1. normal day: 3 pods fire within 2 s (clock skew), job takes 120 s, atMost=1800, atLeast=60
  t=   0 pod-a: RUNS for 120s, at t=120 sets lock_until=120
  t=   1 pod-b: skipped (locked by pod-a until 1800)
  t=   2 pod-c: skipped (locked by pod-a until 1800)
  runs: [pod-a@0]
2. very short job (1 s), pod-c's clock is 5 s behind, atLeast=0
  t=   0 pod-a: RUNS for 1s, at t=1 sets lock_until=1
  t=   0 pod-b: skipped (locked by pod-a until 1800)
  t=   5 pod-c: RUNS for 1s, at t=6 sets lock_until=6
  runs: [pod-a@0, pod-c@5]  <- ran twice
   same with atLeast=60
  t=   0 pod-a: RUNS for 1s, at t=1 sets lock_until=60
  t=   0 pod-b: skipped (locked by pod-a until 1800)
  t=   5 pod-c: skipped (locked by pod-a until 60)
  runs: [pod-a@0]
3. pod-a crashes mid-job; the job is due again at t=900 and t=1800 (atMost=1800)
  t=   0 pod-a: RUNS, then crashes without unlocking
  t= 900 pod-b: skipped (locked by pod-a until 1800)
  t=1800 pod-b: RUNS for 120s, at t=1920 sets lock_until=1920
  runs: [pod-a@0, pod-b@1800]
```

**Lessons:**
- Choose `lockAtMostFor` comfortably above the normal run time (if a run outlives it, a second pod may start a parallel run), but not so large that a crash blocks the job for a whole day.
- Use `lockAtLeastFor` for short jobs, to cover clock skew between pods.
- Even with a lock, make the job **idempotent** ("summary for 4 Dec already sent? skip"), because locks can expire and pods can pause.
- Alternatives: run scheduled jobs in a single dedicated instance, use a Kubernetes `CronJob` (a separate pod per run), or use Quartz in clustered mode (`spring-boot-starter-quartz` with a JDBC job store) for many jobs with persistence and misfire handling.

## 14. Application events: synchronous by default
> **In one line:** `publishEvent` calls every matching listener **on the same thread, one after another, before it returns**, so a listener's exception reaches the publisher and a listener's slowness slows the publisher.
>
> **Picture:** a school announcement over the loudspeaker: the principal waits while each class reacts in turn, and if one class shouts "fire!", the announcement stops.

**Rules from the Spring reference:**
- Any object can be an event; listeners are `@EventListener` methods (or `ApplicationListener<E>` beans) matched by parameter type, including generics and supertypes.
- Delivery is synchronous by default: same thread, same transaction, in `@Order` order.
- `condition = "#event.total >= 100"` (SpEL) filters events.
- A listener that **returns** an object publishes it as a new event (a collection or array publishes several). This doesn't work for `@Async` listeners.
- `@Async` on a listener runs it on the executor; its exceptions don't reach the publisher.

The program is a miniature multicaster with ordering, conditions, return-value chaining, exception propagation and one async listener.

```java
import java.util.*;                                                           // lists
import java.util.concurrent.*;                                                // executor
import java.util.function.*;                                                  // Predicate, Function

public class MiniEvents {                                                     // a tiny ApplicationEventMulticaster
    record OrderPlaced(long id, int total) {}                                 // an event
    record EmailQueued(long orderId) {}                                       // a follow-up event
    record Listener(String name, Class<?> type, int order, Predicate<Object> condition, boolean async, Function<Object, Object> body) {} // a registered listener

    static final List<Listener> listeners = new ArrayList<>();                // registry
    static final ExecutorService async = Executors.newSingleThreadExecutor(r -> new Thread(r, "task-1")); // the "@Async" pool
    static volatile CountDownLatch gate = new CountDownLatch(0);              // demo only: keeps the printed order stable

    static void publish(Object event) {                                       // ApplicationEventPublisher.publishEvent
        listeners.stream()                                                    // all listeners
                .filter(l -> l.type().isInstance(event) && l.condition().test(event)) // type matches and condition passes
                .sorted(Comparator.comparingInt(Listener::order))             // @Order: lower runs first
                .forEach(l -> {                                               // deliver
                    if (l.async()) {                                          // @Async listener
                        async.submit(() -> {                                  // hand off; the publisher moves on
                            try { gate.await(); l.body().apply(event); }      // (wait until main has printed) then run on task-1
                            catch (RuntimeException | InterruptedException e) { System.out.println("    [" + Thread.currentThread().getName() + "] " + l.name() + " failed: " + e.getMessage() + " (only logged)"); } // AsyncUncaughtExceptionHandler
                        });                                                   // end submit
                        return;                                               // don't wait
                    }                                                         // end async
                    Object result = l.body().apply(event);                    // synchronous call: exceptions propagate
                    if (result != null) publish(result);                      // a returned object becomes a new event
                });                                                           // end deliver
    }                                                                         // end publish

    static Function<Object, Object> say(String name, Function<Object, Object> then) { // a listener body that logs its thread
        return e -> { System.out.println("    [" + Thread.currentThread().getName() + "] " + name + " <- " + e); return then.apply(e); }; // log then act
    }                                                                         // end say

    public static void main(String[] args) throws Exception {                 // demo
        listeners.add(new Listener("audit", OrderPlaced.class, 1, e -> true, false, say("audit", e -> null))); // first
        listeners.add(new Listener("loyalty", OrderPlaced.class, 2, e -> ((OrderPlaced) e).total() >= 100, false, say("loyalty", e -> null))); // condition
        listeners.add(new Listener("stock", OrderPlaced.class, 3, e -> true, false, say("stock", e -> { // may fail
            if (((OrderPlaced) e).id() == 13) throw new IllegalStateException("out of stock"); return null; }))); // fails for order 13
        listeners.add(new Listener("email", OrderPlaced.class, 4, e -> true, false, say("email", e -> new EmailQueued(((OrderPlaced) e).id())))); // returns a new event
        listeners.add(new Listener("mailer", EmailQueued.class, 1, e -> true, false, say("mailer", e -> null))); // listens to the follow-up
        listeners.add(new Listener("analytics", OrderPlaced.class, 5, e -> true, true, say("analytics", e -> { throw new RuntimeException("tracking API down"); }))); // async and failing

        for (OrderPlaced e : List.of(new OrderPlaced(1, 50), new OrderPlaced(2, 150), new OrderPlaced(13, 80))) { // three orders
            System.out.println("[main] publish " + e);                         // publisher's view
            gate = new CountDownLatch(1);                                     // async listeners wait for this
            try { publish(e); System.out.println("[main] publishEvent returned normally"); } // all sync listeners done
            catch (RuntimeException ex) { System.out.println("[main] publishEvent threw: " + ex.getMessage() + " (later listeners skipped)"); } // a sync listener failed
            gate.countDown();                                                 // now let the async listener print
            async.submit(() -> {}).get();                                     // wait for the async listener so output stays in order
        }                                                                     // end orders
        async.shutdown();                                                     // stop the pool
    }                                                                         // end main
}                                                                             // end class
```
```text
[main] publish OrderPlaced[id=1, total=50]
    [main] audit <- OrderPlaced[id=1, total=50]
    [main] stock <- OrderPlaced[id=1, total=50]
    [main] email <- OrderPlaced[id=1, total=50]
    [main] mailer <- EmailQueued[orderId=1]
[main] publishEvent returned normally
    [task-1] analytics <- OrderPlaced[id=1, total=50]
    [task-1] analytics failed: tracking API down (only logged)
[main] publish OrderPlaced[id=2, total=150]
    [main] audit <- OrderPlaced[id=2, total=150]
    [main] loyalty <- OrderPlaced[id=2, total=150]
    [main] stock <- OrderPlaced[id=2, total=150]
    [main] email <- OrderPlaced[id=2, total=150]
    [main] mailer <- EmailQueued[orderId=2]
[main] publishEvent returned normally
    [task-1] analytics <- OrderPlaced[id=2, total=150]
    [task-1] analytics failed: tracking API down (only logged)
[main] publish OrderPlaced[id=13, total=80]
    [main] audit <- OrderPlaced[id=13, total=80]
    [main] stock <- OrderPlaced[id=13, total=80]
[main] publishEvent threw: out of stock (later listeners skipped)
```

**Dry run for order 13:** audit (order 1) runs; loyalty is skipped by its condition (80 < 100); stock (order 3) throws, so `publishEvent` throws and email (4) and analytics (5) never run. That's what happens in Spring too: in a `@Transactional` publisher, the exception would also roll back the order. For orders 1 and 2, analytics fails on `task-1`, but the publisher never knows.

**When to use which:**
- **Plain `@EventListener`** for work that must succeed together with the publisher (same transaction): e.g. writing an audit row.
- **`@TransactionalEventListener`** for side effects that must happen only if the data was saved (emails, cache eviction, publishing to Kafka).
- **`@Async` + `@TransactionalEventListener`** for slow side effects after commit, off the request thread.
- **Not for reliability:** in-memory events are lost if the process dies. Use an outbox (section 16) when the side effect must happen.

## 15. Transaction-bound events: `@TransactionalEventListener`
> **In one line:** the listener is parked until the transaction finishes, then runs in its phase (AFTER_COMMIT by default); with no transaction it doesn't run at all unless `fallbackExecution = true`.
>
> **Picture:** a wedding photographer told to take the photo "after the vows": if the wedding is called off, there's no photo; if there's no wedding that day, the photographer goes home.

| Phase | Runs when | If the listener throws |
|---|---|---|
| `BEFORE_COMMIT` | just before commit, still inside the transaction | the exception propagates and the transaction **rolls back** |
| `AFTER_COMMIT` (default) | after a successful commit | logged only; the data is already committed and the caller isn't told |
| `AFTER_ROLLBACK` | after a rollback | logged only |
| `AFTER_COMPLETION` | after commit **or** rollback | logged only |

(Checked in Spring's source: all three "after" phases are delivered from one `afterCompletion` callback per listener, called in registration order, so AFTER_COMMIT and AFTER_COMPLETION listeners interleave rather than run in two groups; each call is wrapped in a `try/catch` that logs "TransactionSynchronization.afterCompletion threw exception".)

**Doing database work in an AFTER_COMMIT listener:** the old transaction has committed but its resources are still bound to the thread, so plain repository writes may silently not be committed. Since Spring 6.1 a `@TransactionalEventListener` method may only carry `@Transactional(propagation = REQUIRES_NEW)` or `NOT_SUPPORTED`; anything else fails at startup with `IllegalStateException`.

```java
import java.util.*;                                                           // lists and maps

public class TxEvents {                                                       // transaction synchronisation, simplified
    enum Phase { BEFORE_COMMIT, AFTER_COMMIT, AFTER_ROLLBACK, AFTER_COMPLETION } // the four phases
    record Parked(String name, Phase phase, Runnable body) {}                 // a listener waiting for the transaction
    static List<Parked> sync = null;                                          // null = no active transaction (a ThreadLocal in Spring)
    static final List<String> db = new ArrayList<>(), pending = new ArrayList<>(); // committed rows / rows written in the open transaction

    static void begin() { sync = new ArrayList<>(); pending.clear(); }        // start a transaction

    static void publishToTxListener(String name, Phase phase, boolean fallbackExecution, Runnable body) { // @TransactionalEventListener delivery
        if (sync != null) { sync.add(new Parked(name, phase, body)); System.out.println("    parked " + name + " until " + phase); } // wait for the phase
        else if (fallbackExecution) { System.out.println("    no transaction, fallbackExecution=true -> run " + name + " now"); body.run(); } // run immediately
        else System.out.println("    no transaction -> " + name + " is NOT invoked");          // silently skipped
    }                                                                         // end publish

    static void run(Set<Phase> phases, List<Parked> parked) {                 // one pass in registration order (like afterCompletion)
        for (Parked l : parked) if (phases.contains(l.phase())) {             // listeners whose phase matches this outcome
            try { l.body().run(); }                                           // run it
            catch (RuntimeException e) {                                      // a listener failed
                if (phases.contains(Phase.BEFORE_COMMIT)) throw e;            // before commit: propagate (causes rollback)
                System.out.println("    LOG ERROR afterCompletion threw: " + e.getMessage()); // after: only logged
            }                                                                 // end catch
        }                                                                     // end loop
    }                                                                         // end run

    static void commit() {                                                    // the transaction manager's commit
        List<Parked> parked = sync;                                           // listeners for this transaction
        try { run(EnumSet.of(Phase.BEFORE_COMMIT), parked); }                 // may throw
        catch (RuntimeException e) { System.out.println("    before-commit failed: " + e.getMessage() + " -> rolling back"); rollback(); throw e; } // roll back
        db.addAll(pending); sync = null;                                      // COMMIT: rows become visible
        System.out.println("    COMMITTED, db=" + db);                        // show the data
        run(EnumSet.of(Phase.AFTER_COMMIT, Phase.AFTER_COMPLETION), parked);  // one pass, in registration order
    }                                                                         // end commit

    static void rollback() {                                                  // the transaction manager's rollback
        List<Parked> parked = sync; pending.clear(); sync = null;             // discard the writes
        System.out.println("    ROLLED BACK, db=" + db);                      // unchanged
        run(EnumSet.of(Phase.AFTER_ROLLBACK, Phase.AFTER_COMPLETION), parked); // one pass, in registration order
    }                                                                         // end rollback

    static void placeOrder(String id, boolean failLater, boolean emailFails) { // a @Transactional service method
        begin();                                                              // @Transactional starts
        pending.add(id);                                                      // INSERT the order
        publishToTxListener("sendEmail(" + id + ")", Phase.AFTER_COMMIT, false, () -> { // default phase
            if (emailFails) throw new RuntimeException("SMTP down");          // the side effect fails
            System.out.println("    email sent for " + id);                   // the side effect
        });                                                                   // end listener
        publishToTxListener("releaseReservation(" + id + ")", Phase.AFTER_ROLLBACK, false, () -> System.out.println("    reservation released for " + id)); // compensation
        if (failLater) { rollback(); return; }                                // a later step threw
        commit();                                                             // method returns normally
    }                                                                         // end placeOrder

    public static void main(String[] args) {                                  // demo
        System.out.println("A. order commits"); placeOrder("o1", false, false); // happy path
        System.out.println("B. a later step fails"); placeOrder("o2", true, false); // rollback
        System.out.println("C. listener fails after commit"); placeOrder("o3", false, true); // order kept, email lost
        System.out.println("D. published outside any transaction");          // e.g. from a scheduled job
        publishToTxListener("sendEmail(o4)", Phase.AFTER_COMMIT, false, () -> System.out.println("    email sent for o4")); // skipped
        publishToTxListener("sendEmail(o5)", Phase.AFTER_COMMIT, true, () -> System.out.println("    email sent for o5")); // fallback
        System.out.println("E. BEFORE_COMMIT listener fails");               // validation-style listener
        begin(); pending.add("o6");                                           // inside a transaction
        publishToTxListener("checkLimits(o6)", Phase.BEFORE_COMMIT, false, () -> { throw new IllegalStateException("credit limit exceeded"); }); // fails
        try { commit(); } catch (RuntimeException e) { System.out.println("    caller sees: " + e.getMessage()); } // propagates
    }                                                                         // end main
}                                                                             // end class
```
```text
A. order commits
    parked sendEmail(o1) until AFTER_COMMIT
    parked releaseReservation(o1) until AFTER_ROLLBACK
    COMMITTED, db=[o1]
    email sent for o1
B. a later step fails
    parked sendEmail(o2) until AFTER_COMMIT
    parked releaseReservation(o2) until AFTER_ROLLBACK
    ROLLED BACK, db=[o1]
    reservation released for o2
C. listener fails after commit
    parked sendEmail(o3) until AFTER_COMMIT
    parked releaseReservation(o3) until AFTER_ROLLBACK
    COMMITTED, db=[o1, o3]
    LOG ERROR afterCompletion threw: SMTP down
D. published outside any transaction
    no transaction -> sendEmail(o4) is NOT invoked
    no transaction, fallbackExecution=true -> run sendEmail(o5) now
    email sent for o5
E. BEFORE_COMMIT listener fails
    parked checkLimits(o6) until BEFORE_COMMIT
    before-commit failed: credit limit exceeded -> rolling back
    ROLLED BACK, db=[o1, o3]
    caller sees: credit limit exceeded
```

**Reading the output:**
- **A:** the email waits for the commit, then runs.
- **B:** after a rollback, the email never runs, and the AFTER_ROLLBACK compensation does.
- **C:** the email failed *after* commit: the order is saved, the email is lost, and only a log line says so. That is why important side effects need retries or an outbox.
- **D:** outside a transaction, a transactional listener is skipped silently, which is a common surprise when the same event is published from a batch job without `@Transactional`.
- **E:** a BEFORE_COMMIT failure rolls the whole transaction back and reaches the caller.

## 16. Events vs the transactional outbox
> **In one line:** an after-commit listener can still lose the side effect if the process dies between commit and listener; writing the event into an outbox table in the same transaction makes it durable.
>
> **Picture:** telling a colleague "remind me to call the client" (memory: lost if they go home sick) vs writing it in the shared task book (durable: anyone can pick it up).

| Step | After-commit listener | Outbox |
|---|---|---|
| 1 | save order, commit | save order **and** an `outbox` row, commit together |
| 2 | (process crashes here) | (process crashes here) |
| 3 | listener never runs: **email lost** | after restart, the relay finds the unsent outbox row |
| 4 | – | relay sends it, then marks the row as sent |
| Delivery | at most once | at least once (so the receiver must be idempotent) |

```java
// not run: outbox written in the same transaction, relayed by a scheduled job
import java.util.List;                                                        // rows
import org.springframework.scheduling.annotation.Scheduled;                   // relay schedule
import org.springframework.stereotype.Service;                                // services
import org.springframework.transaction.annotation.Transactional;              // transactions

@Service class PlaceOrderService {                                            // write side
    private final OrderRepository orders; private final OutboxRepository outbox; // repositories
    PlaceOrderService(OrderRepository o, OutboxRepository x) { this.orders = o; this.outbox = x; } // injection
    @Transactional public void place(Order o) {                               // one transaction
        orders.save(o);                                                       // the business data
        outbox.save(new OutboxRow("OrderPlaced", o.getId(), "{\"orderId\":" + o.getId() + "}")); // the event, same commit
    }                                                                         // end place
}                                                                             // end class

@Service class OutboxRelay {                                                  // read side (one instance: use ShedLock)
    private final OutboxRepository outbox; private final EventSender sender;  // collaborators
    OutboxRelay(OutboxRepository x, EventSender s) { this.outbox = x; this.sender = s; } // injection
    @Scheduled(fixedDelay = 1000)                                             // poll every second after the last run ends
    @Transactional public void relay() {                                      // mark-as-sent commits with the batch
        List<OutboxRow> batch = outbox.findTop100BySentAtIsNullOrderByIdAsc(); // oldest unsent first
        for (OutboxRow r : batch) { sender.send(r); r.markSent(); }           // send, then mark (a crash in between = resend)
    }                                                                         // end relay
}                                                                             // end class
```

Change-data-capture tools (for example Debezium reading the database log) can replace the polling relay.

## 17. Common mistakes
> **In one line:** nearly every bug here is a proxy that never ran, a resource without a bound, or work that happened at the wrong moment relative to a transaction.
>
> **Picture:** a kitchen where the timer was never switched on, the order rail has no end, and dishes go out before the chef has tasted them.

| Mistake | What goes wrong | Fix |
|---|---|---|
| No `@EnableCaching` / `@EnableAsync` / `@EnableScheduling` | annotations silently ignored | enable once in a configuration class |
| Calling a `@Cacheable`/`@Async` method from the same class | proxy skipped: no caching, runs synchronously | move it to another bean |
| `@Async` on a `private` method or a non-bean (`new Service()`) | runs synchronously | public method on a Spring bean |
| Default Simple cache in production | unbounded map, no expiry, memory leak | Caffeine with `maximumSize` and `expireAfterWrite`, or Redis with a TTL |
| Two methods sharing a cache name and key | one method returns the other's data | separate cache names or prefixed keys |
| Caching JPA entities | lazy-loading errors, stale managed objects | cache DTOs |
| No eviction on some write path | stale data until restart | evict on every write, plus a TTL |
| Local cache with several pods | users see different values per pod | shared cache, short TTL or broadcast eviction |
| Default unbounded executor queue | tasks pile up, memory grows, `max-size` ignored | `queue-capacity`, rejection policy, metrics |
| `@Async void` for important work | failures vanish | return `CompletableFuture` and handle it, or use a durable queue |
| `@Async` expecting the caller's transaction or user | work runs outside the transaction without the security context | pass ids; after-commit trigger; context-propagating executor |
| Single scheduler thread with slow jobs | jobs delay each other | `spring.task.scheduling.pool.size`, or hand work to an executor |
| Cron without `zone` | runs at the wrong local time on UTC servers | `zone = "Asia/Kolkata"` |
| `@Scheduled` job with several pods | runs once per pod | ShedLock / single runner / Kubernetes CronJob, and idempotent jobs |
| `@EventListener` for emails inside a transaction | email sent, then the transaction rolls back | `@TransactionalEventListener` (AFTER_COMMIT) |
| Transactional listener with no transaction | silently never runs | publish inside a transaction or set `fallbackExecution = true` |
| DB writes in an AFTER_COMMIT listener without `REQUIRES_NEW` | changes not committed (or startup error in Spring 6.1+) | `@Transactional(propagation = REQUIRES_NEW)` |
| Relying on in-memory events for must-happen side effects | lost on crash between commit and listener | transactional outbox |

## 18. Every-corner checklist
> **In one line:** go through these before relying on caching, async work, schedules or events in production.
>
> **Picture:** the café manager's closing checklist: board updated, runners paid, rota pinned, bell working.

- [ ] `@EnableCaching`, `@EnableAsync` and `@EnableScheduling` are present exactly where needed, and every annotated method is public, on a bean, and called from another bean.
- [ ] Each cache has a clear name, a key that includes everything the result depends on (including the user/tenant for personal data), a size bound and a TTL.
- [ ] Every write path (API, admin, batch, direct database changes) evicts or refreshes the affected entries; the TTL is the safety net.
- [ ] Hot keys use `sync = true` or refresh-ahead; TTLs are jittered when many keys are loaded together.
- [ ] Cached values are DTOs, immutable where possible, and serialisable for Redis (with a version in the key prefix for breaking changes).
- [ ] Cache metrics (hits, misses, size, evictions) are on dashboards; Caffeine has `recordStats` enabled.
- [ ] Executors have names, bounded queues, a deliberate rejection policy and metrics; slow or risky work has its own executor.
- [ ] Async failures are visible: `AsyncUncaughtExceptionHandler` for `void`, handled futures otherwise; important work goes through a durable queue or outbox.
- [ ] MDC, trace and security context reach async threads (`TaskDecorator`, `spring.task.execution.propagate-context`, `DelegatingSecurityContextAsyncTaskExecutor`).
- [ ] Graceful shutdown waits for running tasks (`spring.task.execution.shutdown.await-termination`) within the pod's grace period.
- [ ] Scheduled jobs: the right kind (delay, rate, cron), explicit `zone` for cron, enough scheduler threads, logged start, end and duration, and an alert when a job is late or failing.
- [ ] Scheduled jobs that must run once per cluster use a lock (`lockAtMostFor` above the normal run time, `lockAtLeastFor` for short jobs) and are idempotent.
- [ ] Events: plain listeners only for work that belongs in the same transaction; side effects use `@TransactionalEventListener`; nothing important relies on an in-memory event surviving a crash.
- [ ] Tests: cache hit/miss and eviction, async completion (Awaitility), cron expressions (`CronExpression.next`), listener phases with real commits (not rolled-back test transactions).

## 19. Interview questions with answers
> **In one line:** interviewers probe whether you know the proxy rules, the defaults, and what happens under load or failure.
>
> **Picture:** a driving test that includes the emergency stop, not just a lap of the car park.

1. **How does `@Cacheable` work?** A proxy around the bean computes a key from the arguments, looks in the named cache, and on a hit returns the stored value without calling the method; on a miss it calls the method and stores the result (unless `unless` vetoes it). It's enabled with `@EnableCaching`.
2. **What is the default cache key?** `SimpleKeyGenerator`: no arguments → `SimpleKey.EMPTY`; one argument → the argument itself; several → a `SimpleKey` of all of them. The method name isn't part of it, so methods sharing a cache can collide.
3. **`@Cacheable` vs `@CachePut` vs `@CacheEvict`?** Cacheable: skip the method on a hit. CachePut: always run the method and store the result. CacheEvict: remove one key or all entries (`allEntries`), after the method by default or before it with `beforeInvocation = true`.
4. **`condition` vs `unless`?** `condition` is evaluated before the call and can switch caching off entirely for that call; `unless` is evaluated after the call, can use `#result`, and only prevents storing.
5. **Which cache does Spring Boot use?** If you define no `CacheManager`, it detects providers in order (Generic, JCache, Hazelcast, Infinispan, Couchbase, Redis, Caffeine, Cache2k) and falls back to Simple (`ConcurrentHashMap`). `spring.cache.type` forces one.
6. **Caffeine or Redis?** Caffeine: in-process, fastest, but each instance has its own copy. Redis: shared and survives restarts, but adds a network hop and serialisation. Often both: a small local first level and Redis behind it.
7. **What is a cache stampede and how do you prevent it?** Many concurrent misses on one key all recompute it. Use `sync = true` (one loader per key per JVM), refresh-ahead, jittered TTLs, or a distributed lock for very expensive loads.
8. **How do you keep a cache consistent with the database?** Evict on every write path, keep a TTL as a safety net, prefer eviction to `@CachePut`, consider delayed double delete for the read/write race, and use a shared cache or broadcast evictions when several instances cache locally.
9. **How does `@Async` work, and what can it return?** A proxy submits the call to an executor and returns immediately. Return `void` (fire-and-forget, errors go to `AsyncUncaughtExceptionHandler`) or `CompletableFuture`/`Future` (errors are stored in the future). It needs `@EnableAsync` and a call through the proxy.
10. **Which executor does `@Async` use in Spring Boot?** A named one if given (`@Async("mailExecutor")`), else an `AsyncConfigurer`'s executor, else Boot's `applicationTaskExecutor`: a `ThreadPoolTaskExecutor` with 8 core threads and an unbounded queue, or a virtual-thread `SimpleAsyncTaskExecutor` when virtual threads are enabled.
11. **Explain core size, max size and queue capacity.** New tasks first start threads up to the core size, then wait in the queue, and only when the queue is full do extra threads start up to the max size; after that tasks are rejected. With an unbounded queue, the max size never matters.
12. **Does an `@Async` method run in the caller's transaction?** No. Transactions, the MDC and the security context are bound to the thread. The async method runs without them unless it starts its own transaction, and it may not see the caller's uncommitted data.
13. **fixedDelay vs fixedRate vs cron?** fixedDelay: N after the previous run ends. fixedRate: every N from the previous start, catching up after slow runs (no overlap on the same method by default). cron: business times in a time zone; the next time is computed after the run completes, so missed slots are skipped.
14. **Why does my scheduled job run three times?** Each of the three instances runs its own scheduler. Use a distributed lock (ShedLock), a dedicated instance or a Kubernetes CronJob, and make the job idempotent.
15. **Are Spring events synchronous?** Yes, by default: listeners run on the publisher's thread, in order, inside its transaction, and their exceptions propagate to the publisher. Use `@Async` on a listener for background handling.
16. **What does `@TransactionalEventListener` do?** It defers the listener to a transaction phase: AFTER_COMMIT by default, or BEFORE_COMMIT, AFTER_ROLLBACK, AFTER_COMPLETION. Without a transaction it doesn't run unless `fallbackExecution = true`. Exceptions after commit are only logged.
17. **When would you use an outbox instead of an after-commit listener?** When the side effect must not be lost: the event row is committed with the data, and a relay publishes it later (at least once), surviving crashes between commit and publish.

## 20. Scenario-based questions
> **In one line:** real situations where today's mechanisms misbehave, and how to reason from the clue to the fix.
>
> **Picture:** the café's incident book: what the customer saw, what the staff found, and what changed.

1. **A product's price was changed by an admin, but customers see the old price for hours.** Clue: the read method is `@Cacheable("prices")`; the admin update path has no eviction and the cache has no TTL. Add `@CacheEvict(cacheNames = "prices", key = "#sku")` on every write path (including the bulk import), and a TTL as a safety net. Prevent: a test that updates and then reads.
2. **After adding `@Cacheable`, the database load didn't drop at all.** Clue: the cached method is called from another method of the same class, or `@EnableCaching` is missing. Self-invocation skips the proxy. Move the cached method to its own bean and enable caching; verify with a test that counts repository calls.
3. **Customer A sometimes sees customer B's recommended products.** Clue: `@Cacheable(cacheNames = "recs", key = "#category")` on a method that also depends on the logged-in user. Include the user in the key (`key = "#userId + ':' + #category"`) or don't cache personalised data. Flush the cache after the fix.
4. **Every 10 minutes the database CPU spikes and the home page slows down.** Clue: the spikes match the cache TTL; logs show the same query hundreds of times in one second. Stampede on a hot key: use `sync = true`, refresh-ahead (`refreshAfterWrite`) and jittered TTLs.
5. **With 4 pods, users see different stock counts depending on which pod they hit.** Clue: Caffeine (local) caches; eviction runs only on the pod that handled the update. Use Redis for data that must agree across pods, or a short TTL with an accepted staleness, or broadcast evictions over a topic.
6. **Under load, "send confirmation email" tasks finish 20 minutes late and memory grows.** Clue: `executor.queued` keeps rising; the default executor queue is unbounded, so `max-size` never kicks in. Bound `queue-capacity`, give email its own executor with enough threads (or virtual threads with a concurrency limit), and move important emails to a durable queue.
7. **Password reset emails stopped being sent last week and nobody noticed.** Clue: `@Async void sendReset(...)`; the SMTP credentials expired; errors only appear at ERROR level from the async handler, and nobody alerts on it. Add an `AsyncUncaughtExceptionHandler` that records a metric, alert on it, and add retries through an outbox.
8. **The nightly 02:30 report runs at 08:00 IST.** Clue: servers run in UTC; `@Scheduled(cron = "0 30 2 * * *")` has no zone. Add `zone = "Asia/Kolkata"`, and test with `CronExpression.next`.
9. **A cleanup job every 5 minutes sometimes runs 40 minutes late.** Clue: the thread name is always `scheduling-1`; a report job on the same scheduler takes 35 minutes. Raise `spring.task.scheduling.pool.size`, or make the long job hand its work to an executor; log job durations and alert on lateness.
10. **After scaling to 3 pods, customers get the daily digest three times.** Clue: each pod logs "sending digest" at 08:00. Add ShedLock (`@SchedulerLock` with `lockAtMostFor` above the run time and `lockAtLeastFor` for clock skew) and record "digest sent for date D" so a second run does nothing.
11. **Customers received "order confirmed" emails for orders that don't exist.** Clue: the email is sent from a plain `@EventListener` (or directly) inside the `@Transactional` method; a later step failed and rolled back. Use `@TransactionalEventListener` (AFTER_COMMIT) so emails go out only after commit; consider `@Async` to keep the request fast.
12. **A loyalty-points listener "works on my machine" but never runs when orders are imported by the batch job.** Clue: it's a `@TransactionalEventListener`, and the batch job publishes the event without a transaction. Wrap the import step in a transaction, or set `fallbackExecution = true` if running without one is acceptable.
13. **The app fails to start after adding `@Transactional` to an after-commit listener that writes an audit row.** Clue: `IllegalStateException: @TransactionalEventListener method must not be annotated with @Transactional unless when declared as REQUIRES_NEW or NOT_SUPPORTED`. Use `@Transactional(propagation = Propagation.REQUIRES_NEW)`, because the original transaction has already committed.

## 21. Practice tasks
> **In one line:** the practice set turns today's mechanisms into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** fire drills for the café: practise the stampede and the late-night job before they happen for real.

The [Day 19 practice set](day-19-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK:
1. Add `condition`, `unless` and `@CacheEvict` support to section 4's proxy (read new annotations in the handler), and a `sync` flag that uses `computeIfAbsent`.
2. Give section 6's cache `refreshAfterWrite`: after the refresh time, return the old value and reload it on a background thread.
3. Wrap section 9's pool in an `@Async`-style helper that returns `CompletableFuture`, uses `CallerRunsPolicy` when full, and prints which thread ran each task.
4. Add `L` (last day of month) and `MON#2` (second Monday) to section 12's cron engine, and test them against a brute force.
5. Combine sections 13 and 16: an outbox relay that runs on three simulated pods with a lock row, and prove each outbox row is sent at least once and usually exactly once.

## 22. Quick revision
> **In one line:** caching, async, scheduling and events are proxies or schedulers around your beans; bound every resource, choose keys and phases deliberately, and assume several instances.
>
> **Picture:** the café again: a menu board that's kept up to date, enough runners with a limited queue, a rota with the right time zone and one key for the store room, and a bell that rings only after the order is really in.

- **Proxy rules:** `@Enable...` needed; public method on a bean; called from another bean; self-invocation skips it.
- **Cache annotations:** `@Cacheable` (skip on hit), `@CachePut` (always run, store), `@CacheEvict` (`allEntries`, `beforeInvocation`), `@Caching`, `@CacheConfig`.
- **Keys:** none → `SimpleKey.EMPTY`; one → the argument; many → `SimpleKey`; no method name; SpEL `key`, `condition` (before), `unless` (after, `#result`).
- **Providers:** detection order ends in Simple (unbounded map); production: Caffeine (`spec=maximumSize=...,expireAfterWrite=...`) or Redis (`time-to-live`).
- **Correctness:** evict on every write, TTL as safety net, stampede → `sync = true`/refresh-ahead/jitter, stale-write race → TTL/double delete, pods → shared cache.
- **`@Async`:** returns `void` or `CompletableFuture`; Boot executor = 8 core threads, unbounded queue (set `queue-capacity`); order core → queue → max → reject; no transaction, MDC or security context unless propagated.
- **`@Scheduled`:** ms by default; fixedDelay (after end), fixedRate (from start, catches up), cron (6 fields, `zone`, missed slots skipped); one scheduler thread by default; runs on every pod → ShedLock + idempotency.
- **Events:** synchronous, same thread and transaction, `@Order`, `condition`, return value = new event; `@Async` listener exceptions only logged.
- **`@TransactionalEventListener`:** AFTER_COMMIT default; BEFORE_COMMIT can roll back; after-phase exceptions only logged; no transaction → skipped unless `fallbackExecution`; DB work needs `REQUIRES_NEW`; must-happen side effects → outbox.

---

**Next:** [Day 19 practice problems](day-19-practice-problems.md), then [Day 20: microservices and messaging](day-20-microservices-messaging.md): service boundaries, HTTP clients, timeouts, retries and circuit breakers, Kafka producers and consumers, delivery guarantees and sagas.

## 23. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 19's defaults matched the Spring Boot reference (8 core threads with an unbounded queue for `@Async`, one scheduler thread, simple cache storing nulls); the audit adds executor corners and runs a real `ThreadPoolExecutor` to show that extra threads appear only after the queue is full.
>
> **Picture:** a bank with 2 permanent tellers, a waiting room of 3 chairs and 2 temporary tellers who are called in only when every chair is taken; the next customer is turned away.

**More corners:**
- **`ThreadPoolExecutor` grows past `corePoolSize` only when the queue is full.** With Boot's default unbounded queue, `spring.task.execution.pool.max-size` never matters: the pool stays at 8 threads and the queue grows until memory runs out.
- **Rejection policy:** Spring's `ThreadPoolTaskExecutor` defaults to `AbortPolicy` (`TaskRejectedException`); `CallerRunsPolicy` slows the producer instead, which is a simple form of back-pressure (set it with a `ThreadPoolTaskExecutorCustomizer` bean).
- **Virtual threads:** with `spring.threads.virtual.enabled=true` (Boot 3.2+, JDK 21+), Boot uses a `SimpleAsyncTaskExecutor` with virtual threads for `@Async` and a `SimpleAsyncTaskScheduler` for `@Scheduled`: no pool and no queue, so limit concurrency yourself (`spring.task.execution.simple.concurrency-limit`) when calling a fragile dependency.
- **`@Async` return types:** `void` loses exceptions to the `AsyncUncaughtExceptionHandler` (logged by default); return `CompletableFuture<T>` so callers can see failures.
- **`@Scheduled` overlap:** with the single default scheduler thread, a 5-minute job blocks every other `@Scheduled` method; `fixedRate` runs don't overlap on one thread, they queue up and run back to back.
- **`@Cacheable` keys with `sync = true`** can't be combined with `unless` and allow only one cache per annotation.
- **Shutdown:** `spring.task.execution.shutdown.await-termination=true` (with a period) lets queued tasks finish on graceful shutdown; otherwise queued tasks are dropped when the context closes.

**Internals, run on JDK 21:** a real `ThreadPoolExecutor` with 2 core threads, a queue of 3, a maximum of 4 threads and the abort policy. Every task blocks on a latch so nothing finishes while we submit, which makes the run deterministic.

```java
import java.util.concurrent.*;                                                  // ThreadPoolExecutor, ArrayBlockingQueue, CountDownLatch

public class PoolGrowth {                                                       // when does a pool add threads and reject tasks?
    public static void main(String[] args) throws Exception {                   // entry point
        CountDownLatch release = new CountDownLatch(1);                         // holds every task until the end
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 4, 60, TimeUnit.SECONDS, // core 2, max 4, idle timeout 60 s
                new ArrayBlockingQueue<>(3), new ThreadPoolExecutor.AbortPolicy()); // bounded queue of 3, reject when full
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Task | Outcome | Threads | Queued |");            // header
        System.out.println("|---|---|---|---|");                               // separator
        for (int t = 1; t <= 8; t++) {                                          // submit 8 tasks
            String outcome;                                                     // what happened to this task
            int before = pool.getPoolSize();                                    // threads before submitting
            try {                                                               // submitting may be rejected
                pool.execute(() -> { try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }); // block until released
                outcome = pool.getPoolSize() > before ? (before < 2 ? "new core thread" : "queue full: extra thread") : "queued"; // classify
            } catch (RejectedExecutionException e) { outcome = "rejected"; }    // queue full and max threads reached
            System.out.println("| " + t + " | " + outcome + " | " + pool.getPoolSize() + " | " + pool.getQueue().size() + " |"); // one row
        }
        release.countDown();                                                    // let every task finish
        pool.shutdown();                                                        // no new tasks
        System.out.println("terminated cleanly: " + pool.awaitTermination(5, TimeUnit.SECONDS)); // wait for the workers
    }
}
```

```text
== DR1
| Task | Outcome | Threads | Queued |
|---|---|---|---|
| 1 | new core thread | 1 | 0 |
| 2 | new core thread | 2 | 0 |
| 3 | queued | 2 | 1 |
| 4 | queued | 2 | 2 |
| 5 | queued | 2 | 3 |
| 6 | queue full: extra thread | 3 | 3 |
| 7 | queue full: extra thread | 4 | 3 |
| 8 | rejected | 4 | 3 |
terminated cleanly: true
```

**Dry run 6: eight tasks into a 2-core, 3-queue, 4-max pool** (copied from the output above)

| Task | Outcome | Threads | Queued |
|---|---|---|---|
| 1 | new core thread | 1 | 0 |
| 2 | new core thread | 2 | 0 |
| 3 | queued | 2 | 1 |
| 4 | queued | 2 | 2 |
| 5 | queued | 2 | 3 |
| 6 | queue full: extra thread | 3 | 3 |
| 7 | queue full: extra thread | 4 | 3 |
| 8 | rejected | 4 | 3 |

Reading it: tasks 1–2 start core threads; 3–5 wait in the queue even though the pool could grow; only when the queue is full do tasks 6–7 get extra threads; task 8 is rejected. With an unbounded queue the last two stages never happen, which is exactly Boot's default: 8 threads and an ever-growing queue.

**More scenarios:**
14. **The team raised `spring.task.execution.pool.max-size` to 50, but only 8 `@Async` tasks ever run at once.** The default queue is unbounded, so the pool never grows past the core size. Set `queue-capacity` (and decide on a rejection policy), or raise `core-size`.
15. **After enabling virtual threads, a partner API starts returning 429s.** The virtual-thread executor has no pool limit, so thousands of `@Async` calls hit the partner at once. Set `spring.task.execution.simple.concurrency-limit` or guard the client with a semaphore or bulkhead.
