# Day 113: Design a Dependency-Injection Container, like Spring's ApplicationContext, Guice or Dagger (you tell it "a `Repo` is a `SqlRepo`, one for the whole app" and "a `RequestId` is new every time"; it reads each class's constructor, builds the objects in the right order, hands **the same** singleton to everyone, finds **every** missing binding and **every** cycle **before** the app serves anything, warns when a singleton would keep a short-lived object for ever, and closes everything in **reverse** order at shutdown)

**Goal:**
- Design the core of a dependency-injection (DI) container, the part of Spring, Guice or Dagger that turns "who needs what" into built objects:
  - **Bindings:** a key (a type name, optionally with a `@Named` qualifier, like `String@db.url`) mapped to how to make it, with a **scope**: **singleton** (one per container) or **prototype** (new on every request).
  - **Constructor injection by reflection:** use the one constructor marked `@Inject`, or the only constructor; each parameter's type (and `@Named`) is a dependency; a `Provider<T>` parameter is a **lazy** dependency.
  - **Validation at start:** every missing binding and every cycle reported at once, plus **captive-dependency** warnings.
  - **Building:** a singleton cache, a runtime guard against a `Provider` called inside a constructor, error messages with the path being built.
  - **Closing:** singletons the container made are closed in the reverse of the order they finished, and one failing `close` doesn't stop the others.
- Get the edge cases right: a cycle through a `Provider` is allowed (nothing is built until `get()`), a class that needs itself is a cycle, two bindings for one key are an error, a qualifier is part of the key, eager singletons are built at start, values you hand in (`bindInstance`) are yours to close.
- Know what interviewers probe: why constructor injection, how Spring and Guice differ on cycles and validation (from memory), what a captive dependency is, and why Dagger generates code instead of using reflection.
- Ready for: "Design a DI container", "Implement Spring's IoC container", "How would you detect circular dependencies?", "Singleton vs prototype scope?", "How does `@Autowired`/`@Inject` work inside?".

**Run:** `javac DiLab.java && java DiLab` on JDK 21 (about 2 s: the demo, six error demos, 3,000 random worlds checked against a second implementation, then 11 planted bugs each re-run on all of them). The timed part uses the lab's classes: `javac DiLab.java DiTimed.java && java DiTimed`.

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Spring, Guice, Dagger and `jakarta.inject` is **from memory**, not checked on the box; the container here is my own small design, not a copy of any of them.
- `DiLab` printed the same output on 6 runs (md5 `c0601925`), and the pasted output is a 7th.
- **Checks inside the lab, on 3,000 random worlds** (3–7 bindings chosen from 9 keys such as `T2` and `T2@b`, 0–3 dependencies each, 25% of them through a `Provider`, 35% prototypes, 20% of singletons eager, 8% of dependencies on a key that may not be bound, a few pointing backwards to make cycles):
  - **The report** at start must equal a second implementation (`Truth`): the same missing pairs, the same keys on cycles, the same number of cycles, the same captive pairs, and exactly one error per missing pair and per cycle (**wrong report**). The truth finds cycles with Warshall's reachability matrix ("can a key reach itself?") and captives with the same matrix closure allowing only prototypes in the middle, not with the container's search.
  - **For each valid world** (1,044 of them), a list of `get` and `Provider.get` calls: every object must have the right key and the right dependencies all the way down, a singleton must be the same object every time, a prototype a new one (**wrong object**); constructor calls per key must equal the truth's own counting simulation (**wrong count**); `close` must close exactly the singletons the truth built, in the reverse of its build order (**wrong close order**); and nothing may throw (**crashed**).
  - **11 planted bugs** must each fail at least one check.
- **Checked by a separate program:** `java DiLab FILE` dumps every world and the container's result; `xcheck.py` recomputes everything in Python with a third formulation (depth-first "reach myself" searches, a search walking only through prototypes, a recursive build) and compares line by line.
- **What I changed after a run:**
  - The first run's correct container **failed 4 worlds**: when a binding listed the same missing key twice (`T4` needs `T2` and `T2` again), it printed the error twice, while the truth counts the pair once. I made the container report each (binding, missing key) pair once, which is what a user wants to read, and re-ran everything: all checks pass and all 11 bugs are still caught.
  - Cosmetic changes after the first run: dependencies print as `Provider<OrderService>` instead of a record's default text, the runtime-cycle message no longer repeats its path, and the demo prints an exception's cause only when the message doesn't already contain it.
  - In `xcheck.py` I removed an unused parameter before its final run; it agreed on both runs.

**What you'll be able to do after this:**
- Write a small DI container from memory: bindings, scopes, constructor injection, providers, validation, closing.
- Explain cycle detection with strongly connected components, and why a `Provider` breaks a cycle.
- Spot captive dependencies and lifecycle bugs in a real Spring or Guice app.

---

## 1. Words you need today
- **Dependency:** an object another object needs to do its job. `OrderService` needs a `Repo`.
- **Dependency injection (DI):** the object **receives** what it needs (usually as constructor parameters) instead of creating it with `new` inside. Analogy: a chef is handed ingredients; they don't run the farm.
- **Container (injector, application context):** the object that knows how to build everything and builds it for you.
- **Composition root:** the one place where the app is wired together (`main`, or the container's configuration).
- **Binding:** one rule in the container: "for key `Repo`, build a `SqlRepo`, singleton".
- **Key:** what a binding answers to: a type name, plus an optional **qualifier**.
- **Qualifier (`@Named`):** a label that tells two bindings of the same type apart: `String@db.url` and `String@mail.host`.
- **Scope:** how long a built object is reused. **Singleton:** one per container, shared by everyone. **Prototype:** new every time someone asks.
- **Provider<T>:** a small object with one method `get()` that asks the container for a `T` **when called**, not when injected. It makes a dependency **lazy**.
- **Eager vs lazy:** an eager singleton is built at start; a lazy one when first asked for.
- **Reflection:** Java code that looks at classes at run time: their constructors, parameter types and annotations, and calls them.
- **Annotation:** a label in code like `@Inject`. **Retention RUNTIME** means reflection can still see it while the program runs.
- **Cycle (circular dependency):** A needs B and B needs A (or A needs A): there's no order to build them in.
- **Strongly connected component (SCC):** a largest group of keys where every key can reach every other one. A group of 2 or more, or a key that needs itself, is a cycle.
- **Captive dependency:** a singleton that holds a prototype. The prototype was meant to be fresh, but this one lives as long as the singleton.
- **Lifecycle:** create, use, close. **Close order:** whoever was built last (the dependents) closes first.

## 2. Requirements
**Functional:**
1. `bind(type, impl, scope)`, `bindEager(type, impl)`, `bindInstance(key, value)`; two bindings for one key are an error.
2. Constructor choice: the one `@Inject` constructor; with none marked, the only constructor; otherwise an error naming the class.
3. Parameters become dependencies by type, plus `@Named`; `Provider<T>` parameters are lazy.
4. `start()` validates everything and reports **all** errors at once: missing bindings (including those only reached through a Provider) and cycles that don't go through a Provider. Captive dependencies are **warnings**, not errors.
5. `get(key)`: singleton → the same object; prototype → a new one. `provider(key)` gives a Provider.
6. Errors while building say what was being built: `while making NeedsBoom -> Boom`.
7. A Provider called inside a constructor that leads back to the object being built is stopped with a clear error, not a stack overflow.
8. `close()` closes container-made singletons that are `AutoCloseable`, in reverse build order, keeps going after a failure, and throws the first failure with the rest attached as suppressed.
9. No `get` before `start` or after `close`.

**Non-functional:** `get` of a singleton is a map lookup (measured at 9.0–9.8 ns here); validation is linear in bindings plus dependencies for errors; single-threaded (section 11 covers threads).

## 3. Entities and responsibilities
| Class | Responsibility |
|---|---|
| `@Inject`, `@Named` | annotations the container reads by reflection (RUNTIME retention) |
| `Provider<T>` | lazy access: `get()` asks the container later |
| `Dep(key, lazy)` | one dependency of a binding |
| `Binding(key, deps, scope, eager, external, make)` | how to make one key; `make` takes the built dependencies and returns the object |
| `fromClass` | reflection: picks the constructor and turns its parameters into `Dep`s |
| `Container` | holds bindings in registration order; `validate`, `start`, `get`, `provider`, `close` |
| `Report` | errors, warnings, and the missing / cycle / captive sets the tests compare |
| `DiException` | a container error that remembers the build path |
| `Truth` | the second implementation used only by the tests |

## 4. The flow
1. **Register:** each `bind` reads the class once with reflection and stores a `Binding`. A duplicate key fails at once.
2. **Start = validate, then build eager singletons:**
   - For each binding, each dependency must be bound (Provider ones too: they would fail later, at the worst moment).
   - Cycles: Tarjan's SCC over the "build now" edges (non-Provider). For each cycle, print one path from its first-registered key back to itself: `A -> B -> A`.
   - Captives: from each singleton, walk non-Provider edges; every prototype reached is held for ever; keep walking **through** prototypes (a prototype's own prototypes are held too) but stop at singletons (they have their own lifetime).
   - Any error → throw one exception listing all of them. Otherwise build eager singletons in registration order.
3. **get(key):**
   - Look up the binding. Singleton already built → return it.
   - Mark the key "in progress" (if it already is → runtime cycle error) and push it on the build path.
   - Build each dependency: a Provider for lazy ones, a recursive `make` for the others.
   - Call `make`, count it, cache it if singleton, and record the build order.
   - On a container error, fill in the path once; always pop the path and clear "in progress".
4. **close():** reverse the build order; close each `AutoCloseable`, collecting failures.

## 5. APIs
```java
Container c = new Container();
c.bind(Repo.class, SqlRepo.class, Scope.SINGLETON);      // key "Repo"
c.bindInstance("String@db.url", "jdbc:pg://db/orders");  // a value you own
c.bindEager(Audit.class, Audit.class);                   // built at start
Report r = c.start();                                    // throws listing every error; returns warnings
OrderService s = c.get(OrderService.class);              // typed get by simple name
Provider<Object> p = c.provider("RequestId");            // lazy
c.close();                                               // reverse order
```

## 6. The key design decisions
| Decision | Choice | Why | Alternative |
|---|---|---|---|
| Injection style | constructors only | objects are complete and can have `final` fields; a missing dependency can't be forgotten | setter or field injection (Spring allows both; they can hide cycles and half-built objects) |
| When to check | everything at `start()` | a wiring mistake should stop deployment, not the first unlucky request | check lazily at first `get` |
| Report | **all** errors at once | fix five problems in one try, not five | stop at the first |
| Cycle detection | Tarjan's SCC, O(V + E) | finds every cycle group in one pass, including self-loops | a DFS with colours (finds one cycle at a time) |
| Provider edges | not edges for cycles | nothing is built until `get()`, so no order is needed | count them (rejects valid designs: 1,317 wrong reports in the planted bug) |
| Captives | warnings | sometimes intended (a stateless prototype); the user decides | errors, or auto-proxies (Spring's scoped proxies, from memory) |
| Close order | reverse build order | a dependent closes before what it uses, so it can still flush through it | reverse topological order (also correct, more work) |
| Instances you bind | not closed | you created them, you own them | close everything |

## 7. The full program
```java
import java.io.*;
import java.lang.annotation.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

// A small dependency-injection container: bindings by type (and @Named qualifier), singleton and prototype scopes, constructor
// injection by reflection, Provider<T> for lazy access, every error found at start, captive-dependency warnings, closing in reverse.
// Checked on 3,000 random worlds against a second implementation (matrix closures and a counting simulation).
public class DiLab {
    static String BUG = "";                                            // the planted bug for this run, "" when correct
    static boolean bug(String b) { return BUG.equals(b); }

    // ---------- the public pieces ----------
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.CONSTRUCTOR) @interface Inject {}
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.PARAMETER) @interface Named { String value(); }
    interface Provider<T> { T get(); }
    enum Scope { SINGLETON, PROTOTYPE }
    record Dep(String key, boolean lazy) { public String toString() { return lazy ? "Provider<" + key + ">" : key; } }  // lazy = inject a Provider
    record Binding(String key, List<Dep> deps, Scope scope, boolean eager, boolean external, Function<Object[], Object> make) {}

    static final class DiException extends RuntimeException {
        String where;                                                   // the path being built when it failed, filled in once
        DiException(String m, Throwable cause) { super(m, cause); }
        @Override public String getMessage() { return super.getMessage() + (where == null ? "" : " (while making " + where + ")"); }
    }

    static final class Report {
        final List<String> errors = new ArrayList<>(), warnings = new ArrayList<>();
        final TreeSet<String> missing = new TreeSet<>(), cycleKeys = new TreeSet<>(), captive = new TreeSet<>();
        int cycles; boolean stop;
        void error(String e) { errors.add(e); if (bug("ERRORS_STOP_AT_FIRST")) stop = true; }
    }

    // ---------- reflection: a class becomes a binding ----------
    static String keyOf(Class<?> type, Named n) { return type.getSimpleName() + (n == null ? "" : "@" + n.value()); }

    static Binding fromClass(String key, Class<?> impl, Scope scope, boolean eager) {
        Constructor<?>[] all = impl.getDeclaredConstructors();
        List<Constructor<?>> marked = new ArrayList<>();
        for (Constructor<?> c : all) if (c.isAnnotationPresent(Inject.class)) marked.add(c);
        Constructor<?> ctor;
        if (marked.size() == 1) ctor = marked.get(0);
        else if (marked.size() > 1) throw new DiException(impl.getSimpleName() + " has " + marked.size() + " @Inject constructors", null);
        else if (all.length == 1) ctor = all[0];
        else throw new DiException(impl.getSimpleName() + " has " + all.length + " constructors and none is marked @Inject", null);
        List<Dep> deps = new ArrayList<>();
        for (Parameter p : ctor.getParameters()) {
            Named n = p.getAnnotation(Named.class);
            if (p.getType() == Provider.class) {
                Type t = ((ParameterizedType) p.getParameterizedType()).getActualTypeArguments()[0];
                deps.add(new Dep(keyOf((Class<?>) t, n), true));
            } else deps.add(new Dep(keyOf(p.getType(), n), false));
        }
        ctor.setAccessible(true);
        return new Binding(key, List.copyOf(deps), scope, eager, false, args -> {
            try { return ctor.newInstance(args); }
            catch (InvocationTargetException e) {
                if (e.getCause() instanceof DiException d) throw d;          // a Provider called inside the constructor failed
                throw new DiException("the constructor of " + impl.getSimpleName() + " threw " + e.getCause(), e.getCause());
            }
            catch (ReflectiveOperationException e) { throw new DiException("cannot call the constructor of " + impl.getSimpleName(), e); }
        });
    }

    // ---------- the container ----------
    static final class Container implements AutoCloseable {
        final Map<String, Binding> bindings = new LinkedHashMap<>();   // registration order is kept: errors and eager starts use it
        final Map<String, Object> singletons = new HashMap<>(), protoCache = new HashMap<>();
        final List<String> createdOrder = new ArrayList<>();           // container-made singletons, in the order they finished
        final List<Object> createdObjs = new ArrayList<>();
        final Map<String, Integer> made = new TreeMap<>();             // how many times each binding's constructor ran
        final ArrayDeque<String> making = new ArrayDeque<>();          // the current construction path (for messages and the guard)
        final Set<String> inProgress = new HashSet<>();
        boolean started, closed;

        void add(Binding b) { if (bindings.putIfAbsent(b.key(), b) != null) throw new DiException("two bindings for " + b.key(), null); }
        void bind(Class<?> type, Class<?> impl, Scope s) { add(fromClass(type.getSimpleName(), impl, s, false)); }
        void bindEager(Class<?> type, Class<?> impl) { add(fromClass(type.getSimpleName(), impl, Scope.SINGLETON, true)); }
        void bindInstance(String key, Object value) { add(new Binding(key, List.of(), Scope.SINGLETON, false, true, a -> value)); }

        Binding lookup(String key) { return bindings.get(bug("QUALIFIER_IGNORED") ? key.split("@")[0] : key); }

        Report validate() {
            Report r = new Report();
            for (Binding b : bindings.values())                          // 1. every dependency must be bound
                for (Dep d : b.deps()) {
                    if (d.lazy() && bug("MISSING_LAZY_SKIPPED")) continue;
                    if (lookup(d.key()) == null && r.missing.add(b.key() + "->" + d.key())) { r.error("missing binding " + d.key() + " needed by " + b.key()); }
                    if (r.stop) return r;
                }
            cycles(r); if (r.stop) return r;                             // 2. no cycle without a Provider in it
            for (Binding s : bindings.values()) {                        // 3. warnings: a singleton that holds a prototype for ever
                if (s.scope() != Scope.SINGLETON) continue;
                ArrayDeque<String> todo = new ArrayDeque<>(); Set<String> seen = new HashSet<>();
                for (Dep d : s.deps()) if (!d.lazy()) todo.push(d.key());
                while (!todo.isEmpty()) {
                    Binding b = lookup(todo.pop());
                    if (b == null || !seen.add(b.key()) || b.scope() != Scope.PROTOTYPE) continue;
                    if (r.captive.add(s.key() + "->" + b.key())) r.warnings.add(s.key() + " (singleton) keeps one " + b.key() + " (prototype) for ever");
                    if (!bug("CAPTIVE_DIRECT_ONLY")) for (Dep d : b.deps()) if (!d.lazy()) todo.push(d.key());
                }
            }
            return r;
        }

        // Tarjan's strongly connected components over the edges that build objects now (Provider edges don't)
        private final Map<String, Integer> index = new HashMap<>(), low = new HashMap<>();
        private final ArrayDeque<String> stack = new ArrayDeque<>(); private final Set<String> onStack = new HashSet<>();
        private int counter;
        List<String> edges(Binding b) {
            List<String> out = new ArrayList<>();
            for (Dep d : b.deps()) if (!d.lazy() || bug("PROVIDER_COUNTED_AS_EDGE")) { Binding t = lookup(d.key()); if (t != null) out.add(t.key()); }
            return out;
        }
        void cycles(Report r) {
            index.clear(); low.clear(); stack.clear(); onStack.clear(); counter = 0;
            for (String k : bindings.keySet()) if (!index.containsKey(k)) { strong(k, r); if (r.stop) return; }
        }
        void strong(String v, Report r) {
            index.put(v, counter); low.put(v, counter); counter++; stack.push(v); onStack.add(v);
            for (String w : edges(bindings.get(v))) {
                if (!index.containsKey(w)) { strong(w, r); if (r.stop) return; low.put(v, Math.min(low.get(v), low.get(w))); }
                else if (onStack.contains(w)) low.put(v, Math.min(low.get(v), index.get(w)));
            }
            if (!low.get(v).equals(index.get(v))) return;
            Set<String> comp = new HashSet<>(); String w;
            do { w = stack.pop(); onStack.remove(w); comp.add(w); } while (!w.equals(v));
            boolean self = edges(bindings.get(v)).contains(v);
            if (comp.size() > 1 || self && !bug("SELF_LOOP_MISSED")) {
                r.cycleKeys.addAll(comp); r.cycles++; r.error("cycle: " + cyclePath(comp));
            }
        }
        String cyclePath(Set<String> comp) {                              // from the first-registered key round to itself, inside comp
            String start = null; for (String k : bindings.keySet()) if (comp.contains(k)) { start = k; break; }
            List<String> path = new ArrayList<>(List.of(start)); Set<String> seen = new HashSet<>();
            return walk(start, start, path, seen) ? String.join(" -> ", path) : start;
        }
        boolean walk(String at, String start, List<String> path, Set<String> seen) {
            for (String w : edges(bindings.get(at))) {
                if (w.equals(start)) { path.add(w); return true; }
                if (comp(w, start) && seen.add(w)) { path.add(w); if (walk(w, start, path, seen)) return true; path.remove(path.size() - 1); }
            }
            return false;
        }
        boolean comp(String w, String start) { return low.containsKey(w) && reaches(w, start); }
        boolean reaches(String a, String b) {
            ArrayDeque<String> q = new ArrayDeque<>(List.of(a)); Set<String> s = new HashSet<>(List.of(a));
            while (!q.isEmpty()) { String x = q.pop(); if (x.equals(b)) return true; for (String y : edges(bindings.get(x))) if (s.add(y)) q.add(y); }
            return false;
        }

        Report start() {
            Report r = validate();
            if (!r.errors.isEmpty()) throw new DiException(r.errors.size() + " error(s): " + String.join("; ", r.errors), null);
            started = true;
            if (!bug("EAGER_IGNORED")) for (Binding b : bindings.values()) if (b.eager()) get(b.key());
            return r;
        }

        Object get(String key) { if (!started || closed) throw new IllegalStateException("container not running"); return make(key); }
        <T> T get(Class<T> type) { return type.cast(get(type.getSimpleName())); }
        Provider<Object> provider(String key) {
            if (bug("PROVIDER_SNAPSHOT")) { Object[] memo = new Object[1]; return () -> memo[0] != null ? memo[0] : (memo[0] = make(key)); }
            return () -> make(key);
        }

        private Object make(String key) {
            Binding b = lookup(key);
            if (b == null) throw new DiException("missing binding " + key, null);
            if (b.scope() == Scope.SINGLETON && !bug("SINGLETON_NOT_CACHED")) { Object o = singletons.get(b.key()); if (o != null) return o; }
            if (b.scope() == Scope.PROTOTYPE && bug("PROTOTYPE_CACHED")) { Object o = protoCache.get(b.key()); if (o != null) return o; }
            if (!inProgress.add(b.key())) {
                List<String> p = new ArrayList<>(making); Collections.reverse(p); p.add(b.key());
                DiException e = new DiException("cycle at runtime: " + b.key() + " is needed while it is being made (a Provider was called inside a constructor)", null);
                e.where = String.join(" -> ", p); throw e;
            }
            making.push(b.key());
            try {
                Object[] args = new Object[b.deps().size()];
                for (int i = 0; i < args.length; i++) { Dep d = b.deps().get(i); args[i] = d.lazy() ? provider(d.key()) : make(d.key()); }
                Object o = b.make().apply(args);
                made.merge(b.key(), 1, Integer::sum);
                if (b.scope() == Scope.SINGLETON) { singletons.put(b.key(), o); if (!b.external()) { createdOrder.add(b.key()); createdObjs.add(o); } }
                else if (bug("PROTOTYPE_CACHED")) protoCache.put(b.key(), o);
                return o;
            } catch (DiException e) {
                if (e.where == null) { List<String> p = new ArrayList<>(making); Collections.reverse(p); e.where = String.join(" -> ", p); }
                throw e;
            } finally { making.pop(); inProgress.remove(b.key()); }
        }

        @Override public void close() {                                   // dependents first: reverse of the order they were made
            if (closed) return; closed = true;
            List<Object> order = new ArrayList<>(createdObjs); if (!bug("CLOSE_IN_CREATION_ORDER")) Collections.reverse(order);
            RuntimeException first = null;
            for (Object o : order)
                if (o instanceof AutoCloseable c) {
                    try { c.close(); }
                    catch (Exception e) { RuntimeException x = new RuntimeException("closing " + o.getClass().getSimpleName() + " failed", e); if (first == null) first = x; else first.addSuppressed(x); }
                }
            if (first != null) throw first;
        }
    }

    // ---------- the demo application ----------
    interface Clock { long now(); }
    static final class FixedClock implements Clock { FixedClock() {} public long now() { return 1_765_000_000L; } }
    interface Repo { String find(int id); }
    static final class SqlRepo implements Repo, AutoCloseable {
        final String url; final Clock clock;
        @Inject SqlRepo(@Named("db.url") String url, Clock clock) { this.url = url; this.clock = clock; System.out.println("    new SqlRepo(" + url + ")"); }
        SqlRepo() { this("none", null); }                                // a second constructor: @Inject says which one to use
        public String find(int id) { return "order " + id + " read at " + clock.now(); }
        public void close() { System.out.println("    close SqlRepo"); }
    }
    static final class RequestId { static int next; final int id = ++next; RequestId() {} }
    static final class Mailer {
        final Provider<OrderService> service;                           // a Provider breaks the OrderService <-> Mailer cycle
        Mailer(Provider<OrderService> service) { this.service = service; System.out.println("    new Mailer"); }
        String confirm(int id) { return "mail: " + service.get().repo.find(id); }
    }
    static final class OrderService implements AutoCloseable {
        final Repo repo; final Mailer mailer; final RequestId rid;
        OrderService(Repo repo, Mailer mailer, RequestId rid) { this.repo = repo; this.mailer = mailer; this.rid = rid; System.out.println("    new OrderService (request id " + rid.id + ")"); }
        public void close() { System.out.println("    close OrderService"); }
    }
    static final class Audit implements AutoCloseable {                 // eager: made at start, before anyone asks
        Audit(Clock c) { System.out.println("    new Audit (eager)"); }
        public void close() { throw new IllegalStateException("disk full"); }
    }
    // error demos
    static final class A { A(B b) {} }
    static final class B { B(A a) {} }
    static final class Two { Two() {} Two(Clock c) {} }
    static final class Boom { Boom() { throw new IllegalArgumentException("bad config"); } }
    static final class NeedsBoom { NeedsBoom(Boom b) {} }
    static final class Eager1 { Eager1(Provider<Eager2> p) { p.get(); } }  // calls its Provider inside the constructor
    static final class Eager2 { Eager2(Eager1 e) {} }

    static Container app() {
        Container c = new Container();
        c.bind(Clock.class, FixedClock.class, Scope.SINGLETON);
        c.bind(Repo.class, SqlRepo.class, Scope.SINGLETON);
        c.bindInstance("String@db.url", "jdbc:pg://db/orders");
        c.bind(Mailer.class, Mailer.class, Scope.SINGLETON);
        c.bind(OrderService.class, OrderService.class, Scope.SINGLETON);
        c.bind(RequestId.class, RequestId.class, Scope.PROTOTYPE);
        c.bindEager(Audit.class, Audit.class);
        return c;
    }
    static void tryIt(String what, Runnable r) {
        try { r.run(); System.out.println("  " + what + ": no error (unexpected)"); }
        catch (RuntimeException e) {
            System.out.println("  " + what + ": " + e.getClass().getSimpleName() + ": " + e.getMessage() + (e.getCause() == null || e.getCause().getMessage() == null || e.getMessage().contains(e.getCause().getMessage()) ? "" : " [cause: " + e.getCause().getMessage() + "]"));
        }
    }
    static void demo() {
        System.out.println("== demo: an order service wired by the container ==");
        Container c = app();
        for (Binding b : c.bindings.values()) System.out.printf("  bind %-14s %-9s deps %s%s%n", b.key(), b.scope(), b.deps(), b.eager() ? " eager" : "");
        System.out.println("  start():");
        Report r = c.start();
        System.out.println("  warnings: " + r.warnings);
        System.out.println("  get(OrderService):");
        OrderService s1 = c.get(OrderService.class);
        OrderService s2 = c.get(OrderService.class);
        System.out.println("  same OrderService both times: " + (s1 == s2));
        System.out.println("  RequestId from get: " + c.get(RequestId.class).id + ", " + c.get(RequestId.class).id + " (new each time); the service still has " + s1.rid.id);
        System.out.println("  " + s1.mailer.confirm(7));
        System.out.println("  Mailer's Provider gives the same service: " + (s1.mailer.service.get() == s1));
        System.out.println("  made: " + c.made + ", created order " + c.createdOrder);
        System.out.println("  close():");
        tryIt("close", c::close);

        System.out.println("\n== errors, all found at start ==");
        Container m = new Container();
        m.bind(Repo.class, SqlRepo.class, Scope.SINGLETON); m.bind(A.class, A.class, Scope.SINGLETON); m.bind(B.class, B.class, Scope.SINGLETON);
        tryIt("missing + cycle", m::start);
        tryIt("ambiguous constructors", () -> new Container().bind(Two.class, Two.class, Scope.SINGLETON));
        tryIt("two bindings", () -> { Container d = new Container(); d.bind(Clock.class, FixedClock.class, Scope.SINGLETON); d.bind(Clock.class, FixedClock.class, Scope.PROTOTYPE); });
        Container k = new Container();
        k.bind(Boom.class, Boom.class, Scope.SINGLETON); k.bind(NeedsBoom.class, NeedsBoom.class, Scope.PROTOTYPE); k.start();
        tryIt("constructor throws", () -> k.get(NeedsBoom.class));
        Container e = new Container();
        e.bind(Eager1.class, Eager1.class, Scope.SINGLETON); e.bind(Eager2.class, Eager2.class, Scope.SINGLETON);
        System.out.println("  Provider cycle passes validate: errors " + e.validate().errors);
        e.start();
        tryIt("Provider called inside a constructor", () -> e.get(Eager1.class));
        tryIt("get after close", () -> { k.close(); k.get(Boom.class); });
    }

    // ---------- random worlds ----------
    static final String[] KEYS = {"T0", "T1", "T2", "T3", "T4", "T0@a", "T1@a", "T2@b", "T3@b"};
    record World(List<Binding> spec, List<String> ops) {}
    static final class Obj implements AutoCloseable {
        final String key; final Object[] deps; final List<String> log;
        Obj(String key, Object[] deps, List<String> log) { this.key = key; this.deps = deps; this.log = log; }
        public void close() { log.add(key); }
    }
    static List<World> worlds(int n, long seed) {
        Random rnd = new Random(seed); List<World> out = new ArrayList<>();
        for (int w = 0; w < n; w++) {
            List<String> keys = new ArrayList<>(List.of(KEYS)); Collections.shuffle(keys, rnd);
            keys = keys.subList(0, 3 + rnd.nextInt(5));
            List<Binding> spec = new ArrayList<>();
            for (int i = 0; i < keys.size(); i++) {
                List<Dep> deps = new ArrayList<>(); int nd = rnd.nextInt(4);
                for (int j = 0; j < nd; j++) {
                    boolean lazy = rnd.nextInt(4) == 0; String t;
                    if (rnd.nextInt(100) < 8) t = KEYS[rnd.nextInt(KEYS.length)];                 // maybe unbound
                    else if (lazy || rnd.nextInt(100) < 6 || i == keys.size() - 1) t = keys.get(rnd.nextInt(keys.size()));  // may point back
                    else t = keys.get(i + 1 + rnd.nextInt(keys.size() - i - 1));                  // forward: no cycle
                    deps.add(new Dep(t, lazy));
                }
                Scope s = rnd.nextInt(100) < 35 ? Scope.PROTOTYPE : Scope.SINGLETON;
                spec.add(new Binding(keys.get(i), List.copyOf(deps), s, s == Scope.SINGLETON && rnd.nextInt(5) == 0, false, null));
            }
            List<String> ops = new ArrayList<>(); int no = 2 + rnd.nextInt(5);
            for (int j = 0; j < no; j++) ops.add((rnd.nextInt(4) == 0 ? "P " : "G ") + keys.get(rnd.nextInt(keys.size())));
            out.add(new World(spec, ops));
        }
        return out;
    }

    // ---------- the truth: written another way ----------
    static final class Truth {
        final TreeSet<String> missing = new TreeSet<>(), cycleKeys = new TreeSet<>(), captive = new TreeSet<>();
        int cycles; final Map<String, Integer> made = new TreeMap<>(); final List<String> order = new ArrayList<>();
        final Map<String, Binding> by = new HashMap<>();
        Truth(World w) {
            List<String> k = new ArrayList<>(); for (Binding b : w.spec()) { k.add(b.key()); by.put(b.key(), b); }
            int n = k.size(); boolean[][] e = new boolean[n][n];
            for (int i = 0; i < n; i++) for (Dep d : w.spec().get(i).deps()) {
                int j = k.indexOf(d.key());
                if (j < 0) missing.add(k.get(i) + "->" + d.key()); else if (!d.lazy()) e[i][j] = true;
            }
            boolean[][] all = copy(e), viaProto = copy(e);              // Warshall: all paths; and paths whose middle nodes are prototypes
            for (int m = 0; m < n; m++) for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
                if (all[i][m] && all[m][j]) all[i][j] = true;
                if (by.get(k.get(m)).scope() == Scope.PROTOTYPE && viaProto[i][m] && viaProto[m][j]) viaProto[i][j] = true;
            }
            for (int i = 0; i < n; i++) if (all[i][i]) cycleKeys.add(k.get(i));
            Set<String> done = new HashSet<>();                          // count components: keys on a cycle that reach each other
            for (int i = 0; i < n; i++) if (all[i][i] && done.add(k.get(i))) { cycles++; for (int j = 0; j < n; j++) if (all[i][j] && all[j][i]) done.add(k.get(j)); }
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++)
                if (by.get(k.get(i)).scope() == Scope.SINGLETON && by.get(k.get(j)).scope() == Scope.PROTOTYPE && viaProto[i][j]) captive.add(k.get(i) + "->" + k.get(j));
            if (!ok()) return;
            Set<String> have = new HashSet<>();
            for (Binding b : w.spec()) if (b.eager()) build(b.key(), have);
            for (String op : w.ops()) { String key = op.substring(2); build(key, have); if (op.charAt(0) == 'P') build(key, have); }
        }
        static boolean[][] copy(boolean[][] a) { boolean[][] c = new boolean[a.length][]; for (int i = 0; i < a.length; i++) c[i] = a[i].clone(); return c; }
        boolean ok() { return missing.isEmpty() && cycleKeys.isEmpty(); }
        void build(String key, Set<String> have) {
            Binding b = by.get(key); boolean single = b.scope() == Scope.SINGLETON;
            if (single && have.contains(key)) return;
            for (Dep d : b.deps()) if (!d.lazy()) build(d.key(), have);
            made.merge(key, 1, Integer::sum);
            if (single) { have.add(key); order.add(key); }
        }
    }

    // ---------- run every world through the container and compare ----------
    static final class Score {
        int worlds, valid, wrongReport, wrongObject, wrongCount, wrongClose, crashed, gets, constructions, errorsSeen, warningsSeen;
        boolean pass() { return wrongReport + wrongObject + wrongCount + wrongClose + crashed == 0; }
        public String toString() { return String.format("wrong report %,d, wrong object %,d, wrong count %,d, wrong close order %,d, crashed %,d -> %s", wrongReport, wrongObject, wrongCount, wrongClose, crashed, pass() ? "pass" : "FAIL"); }
    }
    static Score check(List<World> ws, PrintWriter dump) {
        Score sc = new Score();
        for (World w : ws) {
            sc.worlds++; Truth t = new Truth(w); List<String> closeLog = new ArrayList<>();
            Container c = new Container();
            for (Binding s : w.spec()) c.add(new Binding(s.key(), s.deps(), s.scope(), s.eager(), false, a -> new Obj(s.key(), a, closeLog)));
            String result;
            try {
                Report r = c.validate();
                boolean same = r.missing.equals(t.missing) && r.cycleKeys.equals(t.cycleKeys) && r.captive.equals(t.captive)
                        && r.cycles == t.cycles && r.errors.size() == t.missing.size() + t.cycles && r.warnings.size() == t.captive.size();
                if (!same) sc.wrongReport++;
                sc.errorsSeen += r.errors.size(); sc.warningsSeen += r.warnings.size();
                result = "missing=" + r.missing + " cycles=" + r.cycleKeys + " captive=" + r.captive;
                if (r.errors.isEmpty()) {
                    sc.valid++; c.start();
                    Map<String, Object> single = new HashMap<>(); Set<Object> protos = Collections.newSetFromMap(new IdentityHashMap<>());
                    boolean bad = false;
                    for (String op : w.ops()) {
                        String key = op.substring(2); List<Object> got = new ArrayList<>();
                        if (op.charAt(0) == 'G') got.add(c.get(key)); else { Provider<Object> p = c.provider(key); got.add(p.get()); got.add(p.get()); }
                        for (Object o : got) {
                            sc.gets++;
                            if (!shapeOk(o, key, t)) bad = true;
                            if (t.by.get(key).scope() == Scope.SINGLETON) { Object f = single.putIfAbsent(key, o); if (f != null && f != o) bad = true; }
                            else if (!protos.add(o)) bad = true;
                        }
                    }
                    if (bad) sc.wrongObject++;
                    if (!c.made.equals(t.made)) sc.wrongCount++;
                    for (int v : c.made.values()) sc.constructions += v;
                    c.close();
                    List<String> want = new ArrayList<>(t.order); Collections.reverse(want);
                    if (!closeLog.equals(want)) sc.wrongClose++;
                    result += " made=" + c.made + " closed=" + closeLog;
                }
            } catch (RuntimeException | StackOverflowError e) { sc.crashed++; result = "crash"; }
            if (dump != null) {
                dump.println("W");
                for (Binding b : w.spec()) { StringBuilder sb = new StringBuilder("B " + b.key() + " " + b.scope() + " " + (b.eager() ? 1 : 0)); for (Dep d : b.deps()) sb.append(' ').append(d.lazy() ? "~" : "").append(d.key()); dump.println(sb); }
                dump.println("O " + String.join(",", w.ops()));
                dump.println("R " + result);
            }
        }
        return sc;
    }
    static boolean shapeOk(Object o, String key, Truth t) {
        if (!(o instanceof Obj x) || !x.key.equals(key)) return false;
        List<Dep> deps = t.by.get(key).deps();
        for (int i = 0; i < deps.size(); i++) {
            Dep d = deps.get(i);
            if (d.lazy() ? !(x.deps[i] instanceof Provider) : !shapeOk(x.deps[i], d.key(), t)) return false;
        }
        return true;
    }

    public static void main(String[] args) throws IOException {
        demo();
        List<World> ws = worlds(3000, 113);
        System.out.println("\n== 3,000 random worlds (3-7 bindings, 0-3 dependencies each, 25% via Provider, 35% prototypes) ==");
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        Score ok = check(ws, dump); if (dump != null) dump.close();
        System.out.printf("  valid worlds %,d (the rest have errors: %,d errors found in all); warnings %,d%n", ok.valid, ok.errorsSeen, ok.warningsSeen);
        System.out.printf("  objects handed out %,d, constructor calls %,d%n", ok.gets, ok.constructions);
        System.out.println("  correct container: " + ok);
        String[] bugs = {"SINGLETON_NOT_CACHED", "PROTOTYPE_CACHED", "PROVIDER_COUNTED_AS_EDGE", "SELF_LOOP_MISSED", "MISSING_LAZY_SKIPPED", "ERRORS_STOP_AT_FIRST",
                "CAPTIVE_DIRECT_ONLY", "QUALIFIER_IGNORED", "CLOSE_IN_CREATION_ORDER", "PROVIDER_SNAPSHOT", "EAGER_IGNORED"};
        System.out.println("\nplanted bugs:"); int caught = 0;
        for (String b : bugs) { BUG = b; Score s = check(ws, null); if (!s.pass()) caught++; System.out.printf("  %-25s %s%n", b, s); }
        BUG = ""; System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
== demo: an order service wired by the container ==
  bind Clock          SINGLETON deps []
  bind Repo           SINGLETON deps [String@db.url, Clock]
  bind String@db.url  SINGLETON deps []
  bind Mailer         SINGLETON deps [Provider<OrderService>]
  bind OrderService   SINGLETON deps [Repo, Mailer, RequestId]
  bind RequestId      PROTOTYPE deps []
  bind Audit          SINGLETON deps [Clock] eager
  start():
    new Audit (eager)
  warnings: [OrderService (singleton) keeps one RequestId (prototype) for ever]
  get(OrderService):
    new SqlRepo(jdbc:pg://db/orders)
    new Mailer
    new OrderService (request id 1)
  same OrderService both times: true
  RequestId from get: 2, 3 (new each time); the service still has 1
  mail: order 7 read at 1765000000
  Mailer's Provider gives the same service: true
  made: {Audit=1, Clock=1, Mailer=1, OrderService=1, Repo=1, RequestId=3, String@db.url=1}, created order [Clock, Audit, Repo, Mailer, OrderService]
  close():
    close OrderService
    close SqlRepo
  close: RuntimeException: closing Audit failed [cause: disk full]

== errors, all found at start ==
  missing + cycle: DiException: 3 error(s): missing binding String@db.url needed by Repo; missing binding Clock needed by Repo; cycle: A -> B -> A
  ambiguous constructors: DiException: Two has 2 constructors and none is marked @Inject
  two bindings: DiException: two bindings for Clock
  constructor throws: DiException: the constructor of Boom threw java.lang.IllegalArgumentException: bad config (while making NeedsBoom -> Boom)
  Provider cycle passes validate: errors []
  Provider called inside a constructor: DiException: cycle at runtime: Eager1 is needed while it is being made (a Provider was called inside a constructor) (while making Eager1 -> Eager2 -> Eager1)
  get after close: IllegalStateException: container not running

== 3,000 random worlds (3-7 bindings, 0-3 dependencies each, 25% via Provider, 35% prototypes) ==
  valid worlds 1,044 (the rest have errors: 2,537 errors found in all); warnings 3,395
  objects handed out 5,164, constructor calls 6,000
  correct container: wrong report 0, wrong object 0, wrong count 0, wrong close order 0, crashed 0 -> pass

planted bugs:
  SINGLETON_NOT_CACHED      wrong report 0, wrong object 699, wrong count 927, wrong close order 927, crashed 0 -> FAIL
  PROTOTYPE_CACHED          wrong report 0, wrong object 406, wrong count 605, wrong close order 0, crashed 0 -> FAIL
  PROVIDER_COUNTED_AS_EDGE  wrong report 1,317, wrong object 0, wrong count 0, wrong close order 0, crashed 0 -> FAIL
  SELF_LOOP_MISSED          wrong report 602, wrong object 0, wrong count 47, wrong close order 40, crashed 342 -> FAIL
  MISSING_LAZY_SKIPPED      wrong report 196, wrong object 0, wrong count 77, wrong close order 76, crashed 0 -> FAIL
  ERRORS_STOP_AT_FIRST      wrong report 1,413, wrong object 0, wrong count 0, wrong close order 0, crashed 0 -> FAIL
  CAPTIVE_DIRECT_ONLY       wrong report 351, wrong object 0, wrong count 0, wrong close order 0, crashed 0 -> FAIL
  QUALIFIER_IGNORED         wrong report 2,442, wrong object 240, wrong count 261, wrong close order 218, crashed 112 -> FAIL
  CLOSE_IN_CREATION_ORDER   wrong report 0, wrong object 0, wrong count 0, wrong close order 828, crashed 0 -> FAIL
  PROVIDER_SNAPSHOT         wrong report 0, wrong object 274, wrong count 274, wrong close order 0, crashed 0 -> FAIL
  EAGER_IGNORED             wrong report 0, wrong object 0, wrong count 164, wrong close order 273, crashed 0 -> FAIL
11/11 planted bugs caught
```

## 8. How the built-in pieces work inside
- **`Class.getDeclaredConstructors()`** returns every constructor of the class, any visibility; `getConstructors()` returns only public ones. For a **non-static** nested class the first parameter is the outer object, hidden in source: one reason the lab's classes are `static`.
- **`Constructor.getParameters()`** gives `Parameter` objects: `getType()` is the erased class (`Provider`), `getParameterizedType()` keeps generics (`Provider<OrderService>`, a `ParameterizedType` whose `getActualTypeArguments()[0]` is `OrderService`). Generics in signatures survive erasure as metadata; that's how `Provider<T>` is read.
- **Annotations:** `@Retention(RUNTIME)` keeps them in the class file **and** visible to reflection; the default (CLASS) keeps them in the file but hides them from reflection, so `isAnnotationPresent` would quietly say false. `@Target` limits where they may be written.
- **`setAccessible(true)`** lets reflection call a non-public constructor. Within your own code (the unnamed module) it works; across modules it needs `opens` (from memory).
- **`Constructor.newInstance(args)`** wraps anything the constructor throws in `InvocationTargetException`; the real exception is `getCause()`. The lab unwraps it so the message says "bad config", not "InvocationTargetException".
- **`LinkedHashMap`** keeps insertion order: errors and eager starts follow registration order, which makes output repeatable. **`TreeMap`/`TreeSet`** keep keys sorted, so reports compare and print the same every time.
- **`ArrayDeque`** as a stack (`push`/`pop` at the front) holds the build path; turning it into a list gives newest first, hence the `Collections.reverse`.
- **`IdentityHashMap`** (in the test) compares with `==`, not `equals`: exactly the question "is this the same object?".
- **`addSuppressed`:** an exception can carry others; `close` throws the first failure and attaches later ones, like try-with-resources does.

| Operation | Time | Space |
|---|---|---|
| `bind` (reflection on one class) | O(parameters) | O(parameters) |
| `validate` | O(V + E) for missing and cycles; captives O(S × (V + E)) worst case (S singletons) | O(V + E) |
| `get` singleton built | O(1) average | none |
| `get` building a tree | O(objects built) | O(depth) for the path |
| `close` | O(singletons) | O(singletons) |

## 9. Dry run: the demo
1. **Register:** `Repo → SqlRepo`: two constructors, the `@Inject` one has `(@Named("db.url") String, Clock)`, so its deps are `[String@db.url, Clock]`. `Mailer` has one constructor `(Provider<OrderService>)`: dep `Provider<OrderService>`, lazy.
2. **Validate:** all keys bound. Edges for cycles: `Repo → String@db.url, Clock`; `OrderService → Repo, Mailer, RequestId`; `Audit → Clock`. `Mailer → OrderService` is a Provider edge, so `OrderService → Mailer → OrderService` is **not** a cycle. Captive: `OrderService` (singleton) → `RequestId` (prototype): one warning.
3. **Eager:** `Audit` needs `Clock`: build `Clock` (finished 1st), then `Audit` (2nd).
4. **get(OrderService):** path `OrderService`; dep `Repo` → path `OrderService -> Repo`; `String@db.url` is your instance; `Clock` is cached; `SqlRepo` built (3rd). `Mailer`: its dep is lazy, so it gets a Provider and is built (4th). `RequestId` (prototype, id 1). `OrderService` built (5th).
5. **Again:** cached: the same object. `get(RequestId)` twice: ids 2 and 3; the service still holds 1 (the captive).
6. **Mailer's Provider:** `get()` now asks the container; `OrderService` is cached, so it's the same service.
7. **close:** reverse of `[Clock, Audit, Repo, Mailer, OrderService]`: `OrderService` closes, `Mailer` isn't closeable, `SqlRepo` closes, `Audit` throws "disk full" (recorded, not stopping), `Clock` isn't closeable; then the first failure is thrown.
8. **Errors:** a container with `Repo`, `A`, `B` only: two missing bindings for `Repo` and the cycle `A -> B -> A`, all in one message. `Eager1` calls its Provider in its constructor: validation can't see that (it's code, not wiring), so the runtime guard stops it with the path `Eager1 -> Eager2 -> Eager1`.

## 10. Sizes and speed, measured
```java
import java.util.*;

// How much does the container cost? Times get() for a singleton, a prototype made by reflection, the same prototype made by a
// lambda, and plain `new`; then validate() on 20,000 bindings. Uses DiLab's classes: javac DiLab.java DiTimed.java && java DiTimed
public class DiTimed {
    static final class Dao { Dao() {} }
    static final class Cfg { Cfg() {} }
    static final class Handler { final Dao d; final Cfg c; Handler(Dao d, Cfg c) { this.d = d; this.c = c; } }
    static long sink;
    static double time(int n, Runnable r) {
        double best = Double.MAX_VALUE;
        for (int rep = 0; rep < 7; rep++) { long t = System.nanoTime(); for (int i = 0; i < n; i++) r.run(); best = Math.min(best, (System.nanoTime() - t) / (double) n); }
        return best;
    }
    public static void main(String[] a) {
        DiLab.Container c = new DiLab.Container();
        c.bind(Dao.class, Dao.class, DiLab.Scope.SINGLETON); c.bind(Cfg.class, Cfg.class, DiLab.Scope.SINGLETON);
        c.bind(Handler.class, Handler.class, DiLab.Scope.PROTOTYPE);
        c.add(new DiLab.Binding("Fast", List.of(new DiLab.Dep("Dao", false), new DiLab.Dep("Cfg", false)), DiLab.Scope.PROTOTYPE, false, false,
                x -> new Handler((Dao) x[0], (Cfg) x[1])));
        c.start();
        Dao dao = c.get(Dao.class); Cfg cfg = c.get(Cfg.class);
        int n = 1_000_000;
        double single = time(n, () -> sink += c.get("Dao").hashCode() & 1);
        double refl = time(n, () -> sink += ((Handler) c.get("Handler")).d.hashCode() & 1);
        double lam = time(n, () -> sink += ((Handler) c.get("Fast")).d.hashCode() & 1);
        double plain = time(n, () -> sink += new Handler(dao, cfg).d.hashCode() & 1);
        System.out.printf("get(singleton) %.1f ns, prototype by reflection %.1f ns, prototype by lambda %.1f ns, plain new %.1f ns (best of 7 x 1,000,000)%n", single, refl, lam, plain);
        Random rnd = new Random(7); int m = 20_000;
        DiLab.Container big = new DiLab.Container();
        for (int i = 0; i < m; i++) {
            List<DiLab.Dep> deps = new ArrayList<>();
            for (int j = 0; j < 3 && i + 1 < m; j++) deps.add(new DiLab.Dep("K" + (i + 1 + rnd.nextInt(Math.min(50, m - i - 1))), rnd.nextInt(5) == 0));
            big.add(new DiLab.Binding("K" + i, List.copyOf(deps), rnd.nextInt(3) == 0 ? DiLab.Scope.PROTOTYPE : DiLab.Scope.SINGLETON, false, false, x -> null));
        }
        Thread t = new Thread(null, () -> {
            double best = Double.MAX_VALUE; DiLab.Report r = null;
            for (int rep = 0; rep < 5; rep++) { long s = System.nanoTime(); r = big.validate(); best = Math.min(best, (System.nanoTime() - s) / 1e6); }
            int edges = 0; for (DiLab.Binding b : big.bindings.values()) edges += b.deps().size();
            System.out.printf("validate 20,000 bindings (%,d dependencies): %.1f ms best of 5; errors %d, captive warnings %,d%n", edges, best, r.errors.size(), r.warnings.size());
        }, "v", 512L << 20);
        t.start(); try { t.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
    }
}
```

Real output (JDK 21):

```text
get(singleton) 9.0 ns, prototype by reflection 57.1 ns, prototype by lambda 46.3 ns, plain new 2.2 ns (best of 7 x 1,000,000)
validate 20,000 bindings (59,997 dependencies): 25.9 ms best of 5; errors 0, captive warnings 40,683
```

Across 6 more runs (t1–t6) plus the pasted one:
- **`get` of a built singleton:** 9.0–9.8 ns: a lookup and a few checks.
- **A prototype with two dependencies:** 48.1–67.8 ns by reflection and 46.3–54.4 ns by a lambda: **close** (reflection's fastest runs match the lambda's; its slowest was about a quarter slower), because most of the time goes to the container's own bookkeeping in `make` (the in-progress set, the path, the args array, and the per-key counter in a `TreeMap`), not to `Constructor.newInstance`. The lesson: measure before blaming reflection; on today's JDKs reflective calls are fast after warm-up (from memory, they are compiled to method handles since JDK 18).
- **Plain `new`:** 2.2–2.4 ns, but treat it as a floor, not a fair price: the JIT can see the object never escapes the loop and may skip allocating it.
- **Validate 20,000 bindings:** 25.9–37.6 ms. Missing and cycle checks are linear; the captive walk from every singleton dominates here (40,683 warnings, because a third of the bindings are prototypes).

## 11. Extensibility: likely follow-ups
1. **Threads:** two threads asking for the same singleton must get one object: put `make` for singletons under a lock per key (or one lock, as early Spring did, from memory), or build all singletons eagerly at start, then the cache is read-only.
2. **Request and session scopes:** a scope is just "where the cache lives": a map per request, cleared when it ends. Inject a Provider (or a proxy) into singletons to avoid captives.
3. **Multibindings:** `List<Plugin>` gets every binding of `Plugin`, in registration order.
4. **Interfaces with one implementation:** auto-bind by scanning the classpath (Spring's component scan). Costs start-up time and surprises.
5. **Compile-time DI (Dagger):** generate the wiring code from annotations at build time: no reflection, errors at compile time, start-up as fast as hand-written `new` (from memory).
6. **Post-construct hooks and destroy methods:** call `init()` after building, `close()` before discarding; same order rules.
7. **Child containers:** a lookup falls back to the parent; a child singleton may depend on the parent's, never the reverse.
8. **Overrides for tests:** a test module replaces `Repo` with an in-memory one; with constructor injection plain tests need no container at all.

## 12. Common mistakes
1. **Caching prototypes or not caching singletons:** the planted bugs caught it through object identity and constructor counts (699 and 406 wrong objects).
2. **Counting Provider edges as cycle edges:** rejects valid designs (1,317 wrong reports).
3. **Forgetting self-loops:** a class that needs itself isn't an SCC of size 2; missing it led to 342 crashes at run time (caught only by the runtime guard).
4. **Checking only eager dependencies:** a missing binding behind a Provider explodes at the first `get()`, in production (196 wrong reports).
5. **Stopping at the first error:** users fix problems one restart at a time (1,413 wrong reports).
6. **Captive check that stops at the first prototype:** misses `singleton → prototype → prototype` (351).
7. **Ignoring the qualifier:** `String@db.url` and `String@mail.host` collapse into one (2,442 wrong reports, 112 crashes).
8. **Closing in build order:** the repository closes before the service that still flushes through it (828).
9. **A Provider that remembers its first result:** turns a prototype into a singleton behind your back (274).
10. **Ignoring the eager flag:** start-up "succeeds" and the first request pays, or the background job never starts (164 wrong counts).
11. **Calling a Provider inside a constructor:** wiring looks fine, building loops; guard it at run time.
12. **Field injection everywhere:** objects can exist half-built, fields can't be `final`, tests need reflection.

## 13. Every-corner checklist
- [ ] One `@Inject` constructor; none marked with one constructor; otherwise an error naming the class.
- [ ] Two bindings for one key → an error at `bind`.
- [ ] Qualifier is part of the key; `Provider<T>` read from the generic type; `@Named` on a Provider parameter applies to `T`.
- [ ] Missing bindings: all of them, Provider ones included, each pair once.
- [ ] Cycles: every SCC of size ≥ 2 and every self-loop; Provider edges ignored; one readable path per cycle.
- [ ] Captives: through prototypes, stopping at singletons; warnings, not errors.
- [ ] Eager singletons built at start, in registration order, after validation.
- [ ] Singleton same object; prototype new object; a Provider asks again on every `get()`.
- [ ] Runtime cycle guard; error path filled once; `inProgress` cleared in `finally` (otherwise one failure poisons later gets).
- [ ] Constructor exceptions unwrapped from `InvocationTargetException`.
- [ ] Close in reverse build order, only container-made singletons, keep going on failure, throw first with others suppressed; `close` twice is harmless; no `get` after close.

## 14. Interview questions with answers
1. **What is dependency injection, in one sentence?** Objects receive what they need from outside instead of creating it, so the wiring lives in one place and parts can be swapped (a fake repo in tests).
2. **Why constructor injection?** The object is complete after `new`, fields can be `final`, dependencies are visible in the signature, and a cycle is impossible to hide.
3. **How do you detect circular dependencies?** Build the graph "X needs Y to be built", run Tarjan's SCC (or a DFS with colours): any SCC with two or more nodes, or a node with an edge to itself, is a cycle. O(V + E).
4. **How do you break a cycle you really need?** Inject a `Provider<T>` (or a lazy proxy) on one side; better, extract the shared part into a third class.
5. **Singleton vs prototype?** One per container vs new per request. Singletons must be thread-safe and stateless-ish; prototypes are for per-use state.
6. **What's a captive dependency?** A singleton holding a prototype (or a request-scoped object): it lives far longer than intended; fix with a Provider or a scoped proxy.
7. **How does Spring handle cycles?** From memory: with setter or field injection on singletons it can hand out an early reference to a half-built bean; with constructor injection it fails with `BeanCurrentlyInCreationException`; Spring Boot 2.6+ forbids circular references by default.
8. **Guice vs Spring vs Dagger?** From memory: Guice validates the whole graph when the injector is created and uses reflection; Spring is reflection plus lifecycle, AOP proxies and scanning; Dagger generates plain Java at compile time, so errors are compile errors and there's no reflection at run time.
9. **Why close in reverse order?** The last built depends on earlier ones; closing it first lets it still use them while shutting down.
10. **How would you make it thread-safe?** Eagerly build singletons at start (then the cache is read-only), or lock per key with double-checked creation; never hold a global lock while calling user constructors that might call back.

## 15. Scenario-based questions
1. **"Every request sees the same request id."** A singleton holds a prototype (captive): inject `Provider<RequestId>` and call `get()` per request.
2. **"The app started fine, then crashed on the first checkout with 'no binding for PaymentGateway'."** It was only reachable through a Provider and validation skipped it: validate Provider dependencies too.
3. **"After we added an audit listener, start-up throws StackOverflowError."** A constructor calls a Provider that leads back to itself: add the runtime guard, then move the call out of the constructor.
4. **"Database connections leak at shutdown."** The pool closes before the services that still use it, or prototypes aren't closed by anyone: close in reverse order and give prototypes an owner.
5. **"Tests are slow because each one starts the whole container."** With constructor injection, unit tests can call `new Service(fakeRepo)`; keep the container for a few wiring tests.
6. **"Two `String` settings got mixed up."** Use qualifiers (`@Named("db.url")`), or better, small typed config classes.

## 16. Quick revision
- Binding = key (type + qualifier) → how to make + scope. Singleton cached; prototype new; Provider asks later.
- Constructor: the one `@Inject`, else the only one; parameters are the dependencies.
- At start: every missing binding, every cycle (SCC + self-loops, Provider edges ignored), captive warnings; then eager singletons.
- Building: cache, in-progress guard, path in errors, unwrap `InvocationTargetException`.
- Close in reverse build order, keep going, suppressed failures; only what the container made.

**Independent check (`xcheck.py`):**
```python
# Independent check of DiLab's 3,000 random worlds in Python: missing bindings by a set lookup, cycles by "can this key reach
# itself?" (a depth-first search from each key), captive prototypes by a search that walks only through prototypes, and, for a
# valid world, a recursive build that counts constructor calls and records the order singletons finish. Each world's result line
# must equal the line Java dumped.
import sys
def fmt_set(s): return '[' + ', '.join(sorted(s)) + ']'
def solve(binds, ops):
    keys = [b[0] for b in binds]; by = {b[0]: b for b in binds}
    missing = {f'{k}->{d}' for k, _, _, deps in binds for d, lazy in deps if d not in by}
    now = {k: [d for d, lazy in deps if not lazy and d in by] for k, _, _, deps in binds}   # edges that build objects now
    def reach(a, b):
        seen, todo = set(), list(now[a])
        while todo:
            x = todo.pop()
            if x == b: return True
            if x in seen: continue
            seen.add(x); todo += now[x]
        return False
    cyc = {k for k in keys if reach(k, k)}
    captive = set()
    for s in keys:
        if by[s][1] != 'SINGLETON': continue
        todo, seen = list(now[s]), set()
        while todo:
            x = todo.pop()
            if x in seen or by[x][1] != 'PROTOTYPE': continue
            seen.add(x); captive.add(f'{s}->{x}'); todo += now[x]
    line = f'missing={fmt_set(missing)} cycles={fmt_set(cyc)} captive={fmt_set(captive)}'
    if missing or cyc: return line
    made, have, order = {}, set(), []
    def build(k):
        if by[k][1] == 'SINGLETON' and k in have: return
        for d in now[k]: build(d)
        made[k] = made.get(k, 0) + 1
        if by[k][1] == 'SINGLETON': have.add(k); order.append(k)
    for k, sc, eager, _ in binds:
        if eager: build(k)
    for op in ops:
        kind, k = op.split(' '); build(k)
        if kind == 'P': build(k)
    return line + ' made={' + ', '.join(f'{k}={v}' for k, v in sorted(made.items())) + '} closed=[' + ', '.join(reversed(order)) + ']'
worlds = []; cur = None
for raw in open(sys.argv[1]):
    l = raw.rstrip('\n')
    if l == 'W': cur = {'b': []}; worlds.append(cur)
    elif l.startswith('B '):
        p = l.split(' '); cur['b'].append((p[1], p[2], p[3] == '1', [(x.lstrip('~'), x.startswith('~')) for x in p[4:]]))
    elif l.startswith('O '): cur['o'] = l[2:].split(',')
    elif l.startswith('R '): cur['r'] = l[2:]
eq = sum(solve(w['b'], w['o']) == w['r'] for w in worlds)
valid = sum('made=' in w['r'] for w in worlds)
print(f'worlds {len(worlds)}, valid {valid}, result lines equal {eq}')
print('all equal:', eq == len(worlds))
```
```text
worlds 3000, valid 1044, result lines equal 3000
all equal: True
```
