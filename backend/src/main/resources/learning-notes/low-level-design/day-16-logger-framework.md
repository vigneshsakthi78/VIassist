# Day 16: Design a Logger Framework

**Goal:** design a small logging library in the style of Log4j, Logback and `java.util.logging`: ordered levels, a tree of named loggers that inherit levels, pluggable appenders and formatters, lazy messages, additivity, failure isolation, and an asynchronous appender with a bounded queue. Proved with 13 tests (one multi-threaded) and 6 mutants.

**Run:** `java LoggerFrameworkLld.java` on JDK 21. **Practice set:** [Day 16 practice problems](day-16-practice-problems.md).

---

## 1. Words you need today
> **In one line:** logging vocabulary used by every Java logging library.
>
> **Picture:** a ship's logbook with sections for each department.

| Word | Meaning |
|---|---|
| log record (event) | one message with its time, level, logger name and thread |
| level | importance: DEBUG < INFO < WARN < ERROR; a logger set to INFO drops DEBUG |
| logger | a named object you call (`log.info(...)`); names form a tree by dots: `shop.db` is a child of `shop` |
| effective level | a logger's own level, or the nearest ancestor's if it has none |
| appender | a destination: console, file, network, in-memory list |
| formatter (layout) | turns a record into text using a pattern like `%t [%level] %logger - %msg` |
| additivity | whether a record also goes to the parent loggers' appenders |
| lazy message | a `Supplier<String>` built only if the level is enabled, so disabled logs cost almost nothing |
| async appender | callers put records on a queue; a background thread writes them |
| back-pressure / drop policy | what happens when the queue is full: block the caller, or drop and count |
| registry | the manager that returns the same logger for the same name |
| SLF4J | a logging facade: code uses one API, the backend (Logback, Log4j) is chosen at deploy time |

## 2. Requirements
> **In one line:** let application code log cheaply, and let operators decide what is kept and where it goes.
>
> **Picture:** a mixing desk where each channel has its own volume knob.

**Questions to ask:** Which levels? Per-package levels? Which destinations? Format configurable? Thread-safe? Async? What if the disk is full? Runtime level changes? Structured (JSON) logs?

**Functional (agreed):**

1. Levels DEBUG, INFO, WARN, ERROR; root defaults to INFO.
2. Loggers by name, one instance per name, organised as a dot tree; levels inherit; changing a parent's level affects existing children.
3. Each logger has appenders; appenders have their own threshold and formatter.
4. Records propagate to ancestors' appenders unless additivity is off.
5. Messages are lazy: nothing is built for a disabled level.
6. A failing appender never breaks the caller or other appenders; failures are counted.
7. An async appender with a bounded queue that never blocks callers (drops and counts when full) and flushes on close.

**Non-functional:** thread-safe; disabled logging is near zero cost; records from one thread stay in order; no lines mixed together.

**Out of scope:** files with rotation, JSON, MDC context, configuration files (practice set).

## 3. Entities and responsibilities
> **In one line:** loggers decide *whether*, appenders decide *where*, formatters decide *how it looks*.
>
> **Picture:** a newsroom: reporters (loggers), editors (levels), printing presses (appenders), typesetters (formatters).

| Class | Responsibility |
|---|---|
| `Level` | ordered enum |
| `LogRecord` | immutable event data |
| `Logger` | name, parent, optional level, additivity, appenders; `log(level, supplier)` |
| `LogManager` | registry, root logger, clock, safe appending |
| `Appender` | interface `append(record)`, `close()` |
| `ListAppender` | in-memory destination (stands in for console or file) with a threshold and formatter |
| `AsyncAppender` | bounded queue + worker thread in front of another appender (decorator) |
| `Formatter` / `PatternFormatter` | strategy turning records into text |

## 4. Class diagram
> **In one line:** loggers form a tree and hold appenders; appenders use formatters; the async appender wraps another appender.
>
> **Picture:** a family tree whose members each own a few printers.

```mermaid
classDiagram
    class Level {
        <<enumeration>>
        DEBUG
        INFO
        WARN
        ERROR
    }
    class LogRecord {
        +time
        +level
        +logger
        +thread
        +message
    }
    class Logger {
        +name
        +level
        +additive
        +effectiveLevel() Level
        +log(level, supplier)
    }
    class LogManager {
        +root
        +get(name) Logger
        -safeAppend(appender, record)
    }
    class Appender {
        <<interface>>
        +append(record)
        +close()
    }
    class ListAppender {
        +threshold
    }
    class AsyncAppender {
        -BlockingQueue queue
        +start()
    }
    class Formatter {
        <<interface>>
        +format(record) String
    }
    class PatternFormatter
    LogManager o-- Logger
    Logger --> Logger : parent
    Logger o-- Appender
    Appender <|.. ListAppender
    Appender <|.. AsyncAppender
    AsyncAppender --> Appender : wraps
    ListAppender --> Formatter
    Formatter <|.. PatternFormatter
    Logger ..> LogRecord : creates
```

## 5. APIs
> **In one line:** a one-line call for developers, a few setters for operators.
>
> **Picture:** the front of a radio (volume) and the back (wiring).

| Call | Meaning |
|---|---|
| `manager.get("shop.db")` | the logger for that name (created with its parents if needed) |
| `log.info("text")`, `log.debug(...)` | log at a level |
| `log.log(Level.DEBUG, () -> expensive())` | lazy message |
| `logger.level = Level.WARN` | set or change a level at runtime |
| `logger.appenders.add(a)`, `logger.additive = false` | wiring |
| `new AsyncAppender(cap, target).start()` / `close()` | async delivery and flush |

## 6. What happens on one log call
> **In one line:** check the level, build the record once, walk up the tree delivering to appenders.
>
> **Picture:** a letter passed up the management chain, copied to each manager's printers.

```mermaid
sequenceDiagram
    participant C as caller
    participant L as Logger shop.pay
    participant P as Logger shop
    participant R as root
    participant A as appenders
    C->>L: error(card declined)
    L->>L: effective level? (own or inherited)
    L->>L: build LogRecord once
    L->>A: own appenders (none here)
    L->>P: additive? walk up
    P->>A: shop appenders (none here)
    P->>R: walk up
    R->>A: console (all), errors (ERROR only)
```

**Key decisions:**

- **Two filters:** the logger's effective level (cheap, first) and each appender's threshold (so one file can hold only errors).
- **Inheritance by lookup, not by copying:** `effectiveLevel()` walks up each time, so a runtime change on a parent applies immediately to all children (the last test).
- **Registry:** `computeIfAbsent` creates parents first and guarantees one instance per name, even with many threads.
- **Async appender as a decorator:** any appender can be made asynchronous without changing it.
- **Failure isolation:** logging must never crash the application.

## 7. The full program
> **In one line:** the framework, a demo with per-package levels and two appenders, 13 tests and 6 mutants.
>
> **Picture:** a tiny Logback on one page.

```java
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // queues, executors
import java.util.function.*;                                   // Supplier, Predicate

public class LoggerFrameworkLld {                              // Day 16: a small logging framework (levels, hierarchy, appenders, formatters, async)
    enum Level { DEBUG, INFO, WARN, ERROR }                    // ordered: a logger set to INFO accepts INFO, WARN, ERROR
    record LogRecord(long time, Level level, String logger, String thread, String message) {} // one event, immutable

    interface Formatter { String format(LogRecord r); }       // strategy: how a record becomes text
    static class PatternFormatter implements Formatter {       // supports %t %level %logger %thread %msg
        final String pattern; PatternFormatter(String p) { pattern = p; } // e.g. "%t [%level] %logger - %msg"
        public String format(LogRecord r) { return pattern.replace("%level", r.level().name()).replace("%logger", r.logger()).replace("%thread", r.thread()).replace("%t", String.valueOf(r.time())).replace("%msg", r.message()); } // %thread before %t; the message goes in last so text like "50%t" inside it is never substituted
    }

    interface Appender { void append(LogRecord r); default void close() { } } // where records go (console, file, network)
    static class ListAppender implements Appender {            // stands in for console/file so tests can read the output
        final List<String> lines = Collections.synchronizedList(new ArrayList<>()); final Formatter fmt; final Level threshold; // output, format, own minimum level
        ListAppender(Formatter f, Level threshold) { fmt = f; this.threshold = threshold; } // configure
        public void append(LogRecord r) { if (r.level().compareTo(threshold) >= 0) lines.add(fmt.format(r)); } // filter, format, write
    }
    static class AsyncAppender implements Appender {           // decouples callers from slow I/O with a bounded queue and one worker
        final BlockingQueue<LogRecord> queue; final Appender target; final LongAdderLite dropped = new LongAdderLite(); // queue, real appender, drop count
        Thread worker; volatile boolean closing;               // background thread
        AsyncAppender(int capacity, Appender target) { queue = new ArrayBlockingQueue<>(capacity); this.target = target; } // bounded: memory stays limited
        void start() { worker = new Thread(this::drain, "log-worker"); worker.start(); } // started explicitly so tests are deterministic
        public void append(LogRecord r) { if (!queue.offer(r)) dropped.inc(); } // never blocks the caller; drops when full
        void drain() { try { while (!closing || !queue.isEmpty()) { LogRecord r = queue.poll(10, TimeUnit.MILLISECONDS); if (r != null) target.append(r); } } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // deliver in order
        public void close() { closing = true; try { if (worker != null) worker.join(5000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } } // flush remaining records, then stop
    }
    static class LongAdderLite { private long n; synchronized void inc() { n++; } synchronized long get() { return n; } } // tiny thread-safe counter

    static class Logger {                                      // a named node in the logger tree
        final String name; final Logger parent; final LogManager manager; // identity and tree
        Level level;                                           // null = inherit from the parent
        boolean additive = true;                               // also send to parent appenders?
        final List<Appender> appenders = new CopyOnWriteArrayList<>(); // safe to iterate while others add
        Logger(String name, Logger parent, LogManager m) { this.name = name; this.parent = parent; manager = m; } // created by the manager only
        Level effectiveLevel() { for (Logger l = this; l != null; l = l.parent) if (l.level != null) return l.level; return Level.INFO; } // nearest explicit level
        boolean enabled(Level lv) { return lv.compareTo(effectiveLevel()) >= 0; } // the cheap check done first
        void log(Level lv, Supplier<String> msg) {             // lazy message: built only if enabled
            if (!enabled(lv)) return;                          // fast path: nothing allocated
            LogRecord r = new LogRecord(manager.clock.getAsLong(), lv, name, Thread.currentThread().getName(), msg.get()); // build once
            for (Logger l = this; l != null; l = l.additive ? l.parent : null) for (Appender a : l.appenders) manager.safeAppend(a, r); // walk up while additive
        }
        void debug(String m) { log(Level.DEBUG, () -> m); } void info(String m) { log(Level.INFO, () -> m); } // convenience
        void warn(String m) { log(Level.WARN, () -> m); } void error(String m) { log(Level.ERROR, () -> m); } // convenience
    }

    static class LogManager {                                  // registry: one logger per name (a per-application singleton in real life)
        final Map<String, Logger> loggers = new ConcurrentHashMap<>(); final Logger root; // all loggers and the root
        LongSupplier clock = System::currentTimeMillis; int appenderErrors; // injectable clock; failures counted, never thrown
        LogManager() { root = new Logger("root", null, this); root.level = Level.INFO; } // root defaults to INFO
        Logger get(String name) {                              // "app.db.pool" -> parent "app.db" -> "app" -> root
            return loggers.computeIfAbsent(name, n -> new Logger(n, n.contains(".") ? get(n.substring(0, n.lastIndexOf('.'))) : root, this)); // create parents first
        }
        synchronized void safeAppend(Appender a, LogRecord r) { try { a.append(r); } catch (RuntimeException e) { appenderErrors++; } } // one broken appender must not break logging
    }

    // ---------- kit and mutants ----------
    static class Kit { LogManager manager() { LogManager m = make(); m.clock = () -> 1000; return m; } LogManager make() { return new LogManager(); } } // fixed clock
    static class StrictLevel extends Kit { @Override LogManager make() { return new LogManager() { @Override Logger get(String n) { return loggers.computeIfAbsent(n, x -> new Logger(x, root, this) { @Override boolean enabled(Level lv) { return lv.compareTo(effectiveLevel()) > 0; } }); } }; } } // bug: > drops the logger's own level
    static class NoInheritance extends Kit { @Override LogManager make() { return new LogManager() { @Override Logger get(String n) { return loggers.computeIfAbsent(n, x -> new Logger(x, root, this) { @Override Level effectiveLevel() { return level != null ? level : Level.DEBUG; } }); } }; } } // bug: ignores parents
    static class EagerMessage extends Kit { @Override LogManager make() { return new LogManager() { @Override Logger get(String n) { return loggers.computeIfAbsent(n, x -> new Logger(x, n.contains(".") ? get(n.substring(0, n.lastIndexOf('.'))) : root, this) { @Override void log(Level lv, Supplier<String> m) { String s = m.get(); super.log(lv, () -> s); } }); } }; } } // bug: builds the message first
    static class AdditivityIgnored extends Kit { @Override LogManager make() { return new LogManager() { @Override Logger get(String n) { return loggers.computeIfAbsent(n, x -> new Logger(x, n.contains(".") ? get(n.substring(0, n.lastIndexOf('.'))) : root, this) { @Override void log(Level lv, Supplier<String> m) { additive = true; super.log(lv, m); } }); } }; } } // bug: flag ignored
    static class FailureStopsChain extends Kit { @Override LogManager make() { return new LogManager() { @Override synchronized void safeAppend(Appender a, LogRecord r) { a.append(r); } }; } } // bug: exceptions escape
    static class NewLoggerEachCall extends Kit { @Override LogManager make() { return new LogManager() { @Override Logger get(String n) { Logger l = new Logger(n, root, this); loggers.put(n, l); return l; } }; } } // bug: no registry

    // ---------- test driver ----------
    static final Formatter F = new PatternFormatter("[%level] %logger - %msg"); // short format for tests
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static {                                                   // one test per rule
        TESTS.put("root defaults to INFO: DEBUG dropped, INFO kept", k -> { LogManager m = k.manager(); ListAppender a = new ListAppender(F, Level.DEBUG); m.root.appenders.add(a); Logger l = m.get("app"); l.debug("d"); l.info("i"); return a.lines.equals(List.of("[INFO] app - i")); }); // inherited from root
        TESTS.put("child inherits the parent's level; own level overrides", k -> { LogManager m = k.manager(); ListAppender a = new ListAppender(F, Level.DEBUG); m.root.appenders.add(a); m.get("app").level = Level.WARN; m.get("app.db").level = Level.DEBUG; m.get("app.web").info("w"); m.get("app.db").debug("q"); return a.lines.equals(List.of("[DEBUG] app.db - q")); }); // web inherits WARN
        TESTS.put("the same name gives the same logger", k -> { LogManager m = k.manager(); return m.get("app.db") == m.get("app.db") && m.get("app.db").parent == m.get("app"); }); // registry + tree
        TESTS.put("an appender's own threshold filters", k -> { LogManager m = k.manager(); ListAppender all = new ListAppender(F, Level.DEBUG), errors = new ListAppender(F, Level.ERROR); m.root.appenders.add(all); m.root.appenders.add(errors); Logger l = m.get("app"); l.warn("w"); l.error("e"); return all.lines.size() == 2 && errors.lines.equals(List.of("[ERROR] app - e")); }); // two outputs
        TESTS.put("pattern formatter fills every field", k -> { LogManager m = k.manager(); ListAppender a = new ListAppender(new PatternFormatter("%t %thread [%level] %logger: %msg"), Level.DEBUG); m.root.appenders.add(a); m.get("pay").error("declined"); return a.lines.get(0).equals("1000 " + Thread.currentThread().getName() + " [ERROR] pay: declined"); }); // exact text
        TESTS.put("a message containing %t is not substituted", k -> { LogManager m = k.manager(); ListAppender a = new ListAppender(new PatternFormatter("%t %msg"), Level.DEBUG); m.root.appenders.add(a); m.get("x").info("save 50%t now"); return a.lines.equals(List.of("1000 save 50%t now")); }); // user text is data, not pattern
        TESTS.put("a disabled level never builds the message", k -> { LogManager m = k.manager(); int[] built = { 0 }; m.get("app").log(Level.DEBUG, () -> { built[0]++; return "expensive"; }); return built[0] == 0; }); // lazy
        TESTS.put("additivity off keeps records away from parent appenders", k -> { LogManager m = k.manager(); ListAppender root = new ListAppender(F, Level.DEBUG), audit = new ListAppender(F, Level.DEBUG); m.root.appenders.add(root); Logger l = m.get("audit"); l.appenders.add(audit); l.additive = false; l.info("login"); return audit.lines.size() == 1 && root.lines.isEmpty(); }); // separate file
        TESTS.put("a failing appender does not stop the others", k -> { LogManager m = k.manager(); ListAppender ok = new ListAppender(F, Level.DEBUG); m.root.appenders.add(r -> { throw new IllegalStateException("disk full"); }); m.root.appenders.add(ok); m.get("app").info("still here"); return ok.lines.size() == 1 && m.appenderErrors == 1; }); // isolation
        TESTS.put("async appender delivers everything in order on close", k -> { LogManager m = k.manager(); ListAppender sink = new ListAppender(F, Level.DEBUG); AsyncAppender as = new AsyncAppender(100, sink); as.start(); m.root.appenders.add(as); Logger l = m.get("app"); for (int i = 0; i < 50; i++) l.info("m" + i); as.close(); return sink.lines.size() == 50 && sink.lines.get(49).equals("[INFO] app - m49"); }); // flush
        TESTS.put("async appender drops instead of blocking when full", k -> { LogManager m = k.manager(); ListAppender sink = new ListAppender(F, Level.DEBUG); AsyncAppender as = new AsyncAppender(2, sink); m.root.appenders.add(as); for (int i = 0; i < 5; i++) m.get("app").info("m" + i); as.start(); as.close(); return as.dropped.get() == 3 && sink.lines.equals(List.of("[INFO] app - m0", "[INFO] app - m1")); }); // worker not started yet: 2 fit
        TESTS.put("4 threads x 500 records: none lost, none mangled", k -> { LogManager m = k.manager(); ListAppender a = new ListAppender(F, Level.DEBUG); m.root.appenders.add(a); Logger l = m.get("load"); ExecutorService ex = Executors.newFixedThreadPool(4); for (int t = 0; t < 4; t++) { int id = t; ex.submit(() -> { for (int i = 0; i < 500; i++) l.info("t" + id + "-" + i); }); } ex.shutdown(); try { ex.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException e) { return false; } return a.lines.size() == 2000 && a.lines.stream().allMatch(s -> s.matches("\\[INFO\\] load - t\\d-\\d+")); }); // thread safety
        TESTS.put("a level set later applies to existing children", k -> { LogManager m = k.manager(); ListAppender a = new ListAppender(F, Level.DEBUG); m.root.appenders.add(a); Logger c = m.get("svc.cache"); c.debug("before"); m.get("svc").level = Level.DEBUG; c.debug("after"); return a.lines.equals(List.of("[DEBUG] svc.cache - after")); }); // runtime change
    }
    static int failures(Kit kit, boolean print) {              // run all
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = good
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        LogManager m = new Kit().manager();                    // fixed clock 1000
        ListAppender console = new ListAppender(new PatternFormatter("%t [%level] %logger - %msg"), Level.DEBUG); // everything
        ListAppender errors = new ListAppender(new PatternFormatter("ALERT %logger: %msg"), Level.ERROR); // only errors
        m.root.appenders.add(console); m.root.appenders.add(errors); // attach to root
        m.get("shop").level = Level.INFO; m.get("shop.db").level = Level.DEBUG; // per-package levels
        m.get("shop.cart").debug("cart opened");               // dropped: inherits INFO
        m.get("shop.cart").info("item added");                 // kept
        m.get("shop.db").debug("SELECT * FROM item");          // kept: db is DEBUG
        m.get("shop.pay").error("card declined");              // both appenders
        System.out.println("demo console appender:");          // show
        console.lines.forEach(s -> System.out.println("  " + s)); // three lines
        System.out.println("demo error appender:");            // show
        errors.lines.forEach(s -> System.out.println("  " + s)); // one line
        System.out.println("tests on the real design:");       // checks
        int bad = failures(new Kit(), true);                   // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // buggy kits
        mutants.put("level check uses > instead of >=", new StrictLevel()); // 1
        mutants.put("no level inheritance", new NoInheritance()); // 2
        mutants.put("message built before the level check", new EagerMessage()); // 3
        mutants.put("additivity flag ignored", new AdditivityIgnored()); // 4
        mutants.put("appender failure escapes", new FailureStopsChain()); // 5
        mutants.put("new logger on every get", new NewLoggerEachCall()); // 6
        for (var e : mutants.entrySet()) {                     // each
            int f = failures(e.getValue(), false);             // count
            System.out.println("  " + e.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo console appender:
  1000 [INFO] shop.cart - item added
  1000 [DEBUG] shop.db - SELECT * FROM item
  1000 [ERROR] shop.pay - card declined
demo error appender:
  ALERT shop.pay: card declined
tests on the real design:
  pass  root defaults to INFO: DEBUG dropped, INFO kept
  pass  child inherits the parent's level; own level overrides
  pass  the same name gives the same logger
  pass  an appender's own threshold filters
  pass  pattern formatter fills every field
  pass  a message containing %t is not substituted
  pass  a disabled level never builds the message
  pass  additivity off keeps records away from parent appenders
  pass  a failing appender does not stop the others
  pass  async appender delivers everything in order on close
  pass  async appender drops instead of blocking when full
  pass  4 threads x 500 records: none lost, none mangled
  pass  a level set later applies to existing children
  13/13 passed
mutants (each must be killed by at least one test):
  level check uses > instead of >=: killed by 10 test(s)
  no level inheritance: killed by 5 test(s)
  message built before the level check: killed by 1 test(s)
  additivity flag ignored: killed by 1 test(s)
  appender failure escapes: killed by 1 test(s)
  new logger on every get: killed by 3 test(s)
```

## 8. Dry run of the demo
> **In one line:** four calls, three kept by the console appender, one by the error appender.
>
> **Picture:** four letters sorted into two trays.

Levels: root INFO, `shop` INFO, `shop.db` DEBUG. Appenders on root: console (threshold DEBUG), errors (threshold ERROR).

| Call | Effective level | Kept by logger? | Console | Errors |
|---|---|---|---|---|
| `shop.cart.debug("cart opened")` | INFO (from shop) | no | — | — |
| `shop.cart.info("item added")` | INFO | yes | yes | no (below ERROR) |
| `shop.db.debug("SELECT ...")` | DEBUG (own) | yes | yes | no |
| `shop.pay.error("card declined")` | INFO (from shop) | yes | yes | yes |

## 9. Extensibility: likely follow-ups
> **In one line:** new destinations, formats and context plug in through the same interfaces.
>
> **Picture:** new printers and new fonts for the same newsroom.

| Follow-up | Change |
|---|---|
| rolling file appender | rotate by size or date; keep N files (practice set) |
| JSON / structured logs | a `JsonFormatter`; key-value fields on the record (practice set) |
| MDC (request id in every line) | a thread-local map copied into each record (practice set) |
| configuration file | parse levels and appenders at startup; watch for changes |
| sampling / rate limiting noisy logs | a filter in front of appenders (Day 11 limiter) |
| remote shipping (ELK, Loki) | a network appender behind an async appender |
| facade (SLF4J style) | code depends on an interface; this framework is one backend |

## 10. Concurrency
> **In one line:** many threads log at once, so the registry, the appenders and the async queue must be thread-safe, and slow I/O must not block request threads.
>
> **Picture:** many reporters handing notes to one typist through an in-tray.

- **Registry:** `ConcurrentHashMap.computeIfAbsent` gives one logger per name even under races.
- **Appender lists:** `CopyOnWriteArrayList` lets threads iterate while configuration adds appenders (rare writes, frequent reads).
- **Writes:** `safeAppend` is `synchronized`, so lines never interleave; the 4-thread test checks 2000 intact lines.
- **Async:** callers only `offer` to an `ArrayBlockingQueue` (never blocks); one worker preserves order; `close()` drains before stopping. The full-queue test is deterministic because the worker starts after the records are offered.
- **Trade-off:** dropping keeps the app fast but loses logs under bursts; blocking keeps logs but can slow requests. Many libraries drop DEBUG/INFO first and block (or never drop) for ERROR.

## 11. Common mistakes
> **In one line:** logging bugs that interviewers look for.
>
> **Picture:** a log file with half-lines and missing errors.

- Building expensive messages before checking the level (string concatenation in `debug(...)`).
- Copying the parent's level into the child at creation time, so later changes are ignored.
- Creating a new logger per call (no registry), losing configuration.
- Unsynchronized writes mixing lines from different threads.
- An appender exception propagating into business code.
- Unbounded async queues (out-of-memory under bursts) or forgetting to flush on shutdown.
- Duplicated lines because additivity sends records to both child and root appenders unintentionally.
- Substituting pattern tokens inside the user's message.

## 12. Every-corner checklist
> **In one line:** tick before saying "done".
>
> **Picture:** the release checklist for a logging library.

- [ ] Level order and the boundary (a logger at INFO accepts INFO).
- [ ] Inheritance, override, runtime change.
- [ ] One logger per name; parent links correct.
- [ ] Appender thresholds; multiple appenders.
- [ ] Formatter fields; user text not substituted.
- [ ] Lazy messages.
- [ ] Additivity on and off.
- [ ] Appender failure isolated and counted.
- [ ] Async: order, flush on close, bounded queue, drop count.
- [ ] Multi-threaded stress: no lost or mixed lines.

## 13. Interview questions with answers
> **In one line:** logger-framework questions.
>
> **Picture:** the interviewer opening a 2 GB log file.

1. **What are the main components?** Logger (whether), Appender (where), Formatter (how), LogManager (registry and configuration).
2. **How does level inheritance work?** A logger without its own level uses the nearest ancestor's; computed on each call so changes apply at once.
3. **Why use a `Supplier<String>`?** The message is built only when the level is enabled, saving CPU and garbage.
4. **What is additivity?** Sending a record to ancestors' appenders as well; turn it off for a separate audit log.
5. **Which patterns appear?** Singleton/registry (manager), strategy (formatter), decorator (async appender), chain of responsibility (walking up the tree), observer-like fan-out to appenders.
6. **How do you make logging thread-safe?** Concurrent registry, copy-on-write appender lists, synchronized or single-writer output.
7. **Why an async appender?** Disk or network writes are slow; callers should not wait for them.
8. **What happens when the async queue is full?** Choose: drop and count, block, or drop low levels only. Never grow without bound.
9. **How do you avoid losing logs on shutdown?** `close()` drains the queue; register a shutdown hook.
10. **What if an appender throws?** Catch, count, maybe report to stderr; never propagate to the caller.
11. **How do you add a request id to every line?** MDC: a thread-local map copied into each record; clear it at the end of the request.
12. **Why do libraries use a facade like SLF4J?** Application and libraries share one API while the backend is chosen once.
13. **How would you rotate files?** A rolling appender closes the current file at a size or time boundary and opens a new one, deleting the oldest.
14. **How do you test a logger?** In-memory appenders, a fixed clock, and checks on exact lines; a multi-threaded stress test for safety.

## 14. Scenario-based questions
> **In one line:** production situations involving logs.
>
> **Picture:** an on-call engineer searching logs at 3 am.

1. **"CPU is high and the profiler shows string building in debug calls."** Use lazy suppliers or `isDebugEnabled()` guards.
2. **"We set `com.shop` to DEBUG but `com.shop.db` stays quiet."** Levels copied at creation instead of inherited; or the child has an explicit level.
3. **"Every error appears twice."** Appender attached to both child and root with additivity on.
4. **"Requests slowed down when the log disk filled."** Synchronous file appender; put it behind an async appender and handle failures.
5. **"Logs from two threads are mixed on one line."** Unsynchronized writer.
6. **"After a crash, the last minutes of logs are missing."** Async queue not flushed; add a shutdown hook and flush ERROR synchronously.
7. **"We cannot trace one user's request across services."** Add a trace id via MDC and propagate it in headers.
8. **"The logging service bill doubled."** Sample noisy INFO logs, raise levels, drop DEBUG in production.

## 15. Quick revision
> **In one line:** the logger framework on one screen.
>
> **Picture:** loggers in a tree, printers hanging off them.

- Logger decides whether (effective level, lazy message); appender decides where (threshold); formatter decides how.
- Tree by dots; inheritance by lookup; one logger per name.
- Additivity walks up; failures isolated; async = bounded queue + one worker + flush on close.
- Practice: [Day 16 practice problems](day-16-practice-problems.md).
