# Day R1: Class Loading End to End

**Track:** Fullstack roadmap, backend gaps (Month 1: JVM). Practice: [day-R01-practice.md](day-R01-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).

**What this day fixes (from [../roadmap-coverage.md](../roadmap-coverage.md), M1):** the three built-in class loaders, parent delegation step by step, writing a custom ClassLoader (`findClass`/`defineClass`), loading → linking (verify, prepare, resolve) → initialization seen with `-Xlog`, class-loader leaks on redeploy (the WildFly problem), all five runtime data areas, and the JVM architecture diagram.

**How this was checked:** every *Real output* block came from small programs compiled and run on the box with **OpenJDK 21.0.13** (HotSpot, 64-bit server VM), in `/tmp/rb/r01` (removed afterwards). The delegation, linking and initialization demos printed the same md5 on two runs each. The metaspace numbers in section 8 come from one run and change slightly from run to run. Anything not run says **from memory, not run on the box**.

**One-line summary of the day:** a class becomes usable in three steps (load the bytes, link them, run static initializers); loaders ask their parent first; a class's identity is its name **plus** its loader; and a loader (with all its classes) can only be garbage-collected when nothing reachable points into it.

---

## Contents
1. The JVM architecture diagram and the five runtime data areas
2. The three built-in class loaders (real run)
3. Parent delegation step by step (real run with a logging loader)
4. Writing a custom ClassLoader
5. Loading → linking → initialization (real runs: ClassFormatError, VerifyError, `-Xlog:class+init`)
6. When exactly is a class initialized? (real run of 10 cases)
7. Class identity: same name, different loader (real ClassCastException)
8. Class-loader leaks on redeploy (real metaspace and unload numbers)
9. Child-first loaders, WildFly modules, context class loader, ServiceLoader
10. Built-in explained: `ClassLoader.loadClass` (the real algorithm) and its cost
11. Common mistakes and gotchas
12. Interview Q&A
13. Scenario questions
14. Revision summary

---

## 1. JVM architecture and the five runtime data areas

**One line:** `.class` files go into the class-loader subsystem, their data lands in shared memory areas (heap and metaspace), each thread gets its own stack, PC register and native stack, and the execution engine (interpreter + JIT + GC) runs it all.

**Analogy: a restaurant.** The class loader is the **receiving dock** that checks and unpacks deliveries (recipes). The **recipe library** (method area / metaspace) keeps one copy of every recipe. The **dining hall** (heap) holds every dish being made (objects), shared by all cooks. Each **cook** (thread) has a personal **order pad** (Java stack: one sheet per method call), a **bookmark** showing which recipe step they're on (PC register), and a pad for outside help (native method stack). The **head chef** (execution engine) reads recipes slowly at first (interpreter), memorises the popular ones (JIT compiler), and a cleaner clears finished dishes (garbage collector).

```text
            .java ──javac──▶ .class (bytecode)
                                 │
┌────────────────────────────────▼──────────────────────────────────────────────┐
│ CLASS LOADER SUBSYSTEM                                                        │
│   Loading:  Bootstrap ◀─parent── Platform ◀─parent── Application ◀── custom    │
│   Linking:  verify → prepare (static fields = defaults) → resolve (lazy)      │
│   Initialization: run <clinit> (static blocks + static field initializers)    │
└────────────────────────────────┬──────────────────────────────────────────────┘
                                 ▼
┌──────────────────────── RUNTIME DATA AREAS ───────────────────────────────────┐
│ Shared by all threads:                 │ One per thread:                      │
│  • Heap (objects, arrays; GC'd;        │  • Java stack (frames: locals,       │
│    young/old generations)              │    operand stack, frame data)        │
│  • Method area = Metaspace in HotSpot  │  • PC register (current bytecode     │
│    (class metadata, method bytecode,   │    address; undefined in native code)│
│    runtime constant pool; native mem)  │  • Native method stack (C frames     │
│  • (Code cache for JIT-compiled code,  │    for JNI calls)                    │
│     HotSpot-specific)                  │                                      │
└────────────────────────────────┬──────────────────────────────────────────────┘
                                 ▼
┌──────────────── EXECUTION ENGINE ────────────────┐   ┌──────────────────────┐
│ Interpreter → C1 → C2 (tiered JIT, Day R2)       │◀─▶│ JNI → native libs     │
│ Garbage collector (G1 by default)                │   │ (libc, libzip, ...)   │
└──────────────────────────────────────────────────┘   └──────────────────────┘
```

**The five runtime data areas (JVM spec names), defined:**

| Area | Per | Holds | Error when full |
|---|---|---|---|
| **Heap** | JVM (shared) | all objects and arrays; static field *values* live with the `Class` mirror object on the heap in HotSpot | `OutOfMemoryError: Java heap space` |
| **Method area** (HotSpot: **Metaspace**, native memory since Java 8; before that PermGen) | JVM (shared) | class metadata: fields, methods, bytecode, the **runtime constant pool** | `OutOfMemoryError: Metaspace` |
| **Java stack** | thread | one **frame** per method call: local variables array, operand stack, reference to the constant pool, return address | `StackOverflowError` (or OOM if a new thread can't get a stack) |
| **PC register** | thread | address of the bytecode instruction being executed; undefined while running a native method | never |
| **Native method stack** | thread | C frames when Java calls native code (JNI); in HotSpot it's the same thread stack as the Java stack | `StackOverflowError` |

**Terms:**
- **Bytecode:** the JVM's instruction set in `.class` files (`iconst_1`, `ireturn`, `invokevirtual`...).
- **Constant pool:** a table in each class file of symbolic references (class names, method names and types, string literals). At runtime it becomes the **runtime constant pool** in metaspace.
- **Frame:** the working space of one method call; created on call, discarded on return.
- **CDS (Class Data Sharing):** HotSpot ships a pre-parsed archive of common JDK classes; in the logs below they appear as `source: shared objects file` and load faster.

## 2. The three built-in class loaders

**One line:** Bootstrap loads the core JDK (`java.base`), Platform loads the other JDK modules (`java.sql`...), Application loads your classpath, and each one's parent is the one before it.

**Real output (`Loaders.java`):**

```text
String        -> null
java.sql.Connection -> jdk.internal.loader.ClassLoaders$PlatformClassLoader@330bedb4
Loaders (ours) -> jdk.internal.loader.ClassLoaders$AppClassLoader@639fee48
chain: app = jdk.internal.loader.ClassLoaders$AppClassLoader@639fee48
chain: platform = jdk.internal.loader.ClassLoaders$PlatformClassLoader@330bedb4
chain: (bootstrap, shown as null)
module of String: java.base, of Connection: java.sql, of Loaders: unnamed module @2b193f2d
context loader of main thread == app loader: true
```

| Loader | Implemented in | Loads | `getClassLoader()` shows |
|---|---|---|---|
| **Bootstrap** | C++ inside the JVM | `java.base` and other core modules (`java.lang.*`, `java.util.*`) | `null` |
| **Platform** (Java 9+; was "Extension" loader in Java 8 with `jre/lib/ext`) | Java (`ClassLoaders$PlatformClassLoader`) | other JDK modules like `java.sql`, `java.xml.crypto` | `platform` |
| **Application / System** | Java (`ClassLoaders$AppClassLoader`) | your `-cp` / `--module-path` | `app` |

`String.class.getClassLoader()` is `null` because the bootstrap loader isn't a Java object.

**Real output (`-Xlog:class+load=info`, lines picked from the log, excerpt):**

```text
[0.013s][info][class,load] java.lang.Object source: shared objects file
[0.013s][info][class,load] java.lang.String source: shared objects file
[0.028s][info][class,load] Loaders source: file:/tmp/rb/r01/demo/
[0.036s][info][class,load] java.sql.Connection source: jrt:/java.sql
```

- `shared objects file` = from the CDS archive.
- `jrt:/java.sql` = from the JDK's runtime image (`lib/modules`), module `java.sql`.
- `file:/tmp/rb/r01/demo/` = from the classpath.
- This tiny program loaded **641 classes** with CDS on and **676** with `-Xshare:off` (real counts of log lines). The JVM loads hundreds of classes before your `main` runs; that is part of startup time.

## 3. Parent delegation step by step

**One line:** before loading a class itself, a loader asks its parent, which asks its parent, up to bootstrap; only if no ancestor can load it does the loader look in its own place.

**Analogy:** a junior clerk asked for a form first asks the senior clerk, who asks the head office. Only if head office and seniors don't have it does the junior make one. That way everyone uses the **official** `java.lang.String`, and nobody can sneak in a fake one from their own folder.

**Why delegation exists:**
1. **Security:** core classes can't be replaced by a classpath or plugin jar.
2. **Consistency:** one `java.lang.Object` for the whole JVM, so types match everywhere.
3. **No duplicates:** a class loaded by a parent is shared by all children.

**Real output (`Delegation.java`, D1–D3 and D5).** `LoggingLoader` (section 4) prints every decision. `plugins/` holds `Greeter.class`, which is **not** on the classpath:

```text
== D1 load Greeter through a custom loader (parent-first)
  plugin-1: ask parent (app) for Greeter
  plugin-1: parent can't find Greeter, calling my findClass
  plugin-1: defineClass(Greeter, 1417 bytes)
  plugin-1: ask parent (app) for java.util.function.Supplier
  plugin-1: parent found java.util.function.Supplier (loader=bootstrap)
  plugin-1: ask parent (app) for java.lang.Object
  plugin-1: parent found java.lang.Object (loader=bootstrap)
loaded, not yet initialized. Now newInstance():
  plugin-1: ask parent (app) for java.lang.System
  plugin-1: parent found java.lang.System (loader=bootstrap)
  plugin-1: ask parent (app) for java.lang.Class
  plugin-1: parent found java.lang.Class (loader=bootstrap)
  plugin-1: ask parent (app) for java.lang.ClassLoader
  plugin-1: parent found java.lang.ClassLoader (loader=bootstrap)
  plugin-1: ask parent (app) for java.lang.invoke.StringConcatFactory
  plugin-1: parent found java.lang.invoke.StringConcatFactory (loader=bootstrap)
  plugin-1: ask parent (app) for java.io.PrintStream
  plugin-1: parent found java.io.PrintStream (loader=bootstrap)
  [Greeter static init, loader=plugin-1]
get() = Vanakkam from plugin-1

== D2 ask for java.lang.String through the same loader
  plugin-1: ask parent (app) for java.lang.String
  plugin-1: parent found java.lang.String (loader=bootstrap)

== D3 ask for Greeter again
  plugin-1: Greeter already loaded

== D5 a class that isn't anywhere
  plugin-1: ask parent (app) for NoSuchPlugin
  plugin-1: parent can't find NoSuchPlugin, calling my findClass
ClassNotFoundException: NoSuchPlugin
```

**Dry run of D1, step by step:**
1. `loadClass("Greeter")` on plugin-1 → `findLoadedClass` = no.
2. Ask parent `app` → app asks platform → platform asks bootstrap → nobody has `Greeter` → `ClassNotFoundException` comes back down.
3. plugin-1 calls its own `findClass` → reads 1,417 bytes → `defineClass`.
4. Defining `Greeter` needs its **superclass and interfaces** right away (`Object`, `Supplier`): the JVM asks plugin-1 (the *defining loader*) for them, and delegation finds them in bootstrap.
5. `loadClass` returns: the class is **loaded but not initialized** (no static-init line yet).
6. `newInstance()` initializes it. While its static block and constructor run, each **new** symbolic reference (`System`, `Class`, `ClassLoader`, `StringConcatFactory`, `PrintStream`) is resolved the first time that instruction executes: that's **lazy resolution**, visible as the loader being asked one by one.
7. D3: the second request is answered by `findLoadedClass` (the loader's cache) with no delegation at all.

## 4. Writing a custom ClassLoader

**One line:** extend `ClassLoader`, override **`findClass`** to turn a name into bytes and call `defineClass`; leave `loadClass` alone unless you really need a different delegation order.

**Why people write them:** plugin systems, hot reload in dev tools, app servers (one loader per deployment), loading classes from a database/network/encrypted jar, bytecode instrumentation, isolation of library versions.

The real loader used in sections 3 and 7 (it overrides `loadClass` **only to log**; the logic is the JDK's parent-first default):

```java
public class LoggingLoader extends ClassLoader {
  private final Path dir;
  public LoggingLoader(String name, Path dir, ClassLoader parent) { super(name, parent); this.dir = dir; }

  @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
    synchronized (getClassLoadingLock(name)) {
      Class<?> c = findLoadedClass(name);                                   // 1. already loaded by me?
      if (c != null) { System.out.println("  " + getName() + ": " + name + " already loaded"); return c; }
      try {
        System.out.println("  " + getName() + ": ask parent (" + getParent().getName() + ") for " + name);
        c = getParent().loadClass(name);                                     // 2. parent first
        System.out.println("  " + getName() + ": parent found " + name + " (loader=" + (c.getClassLoader() == null ? "bootstrap" : c.getClassLoader().getName()) + ")");
      } catch (ClassNotFoundException e) {
        System.out.println("  " + getName() + ": parent can't find " + name + ", calling my findClass");
        c = findClass(name);                                                 // 3. only then myself
      }
      if (resolve) resolveClass(c);
      return c;
    }
  }

  @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
    Path f = dir.resolve(name.replace('.', '/') + ".class");
    try {
      byte[] bytes = Files.readAllBytes(f);
      System.out.println("  " + getName() + ": defineClass(" + name + ", " + bytes.length + " bytes)");
      return defineClass(name, bytes, 0, bytes.length);                      // bytes -> Class
    } catch (IOException e) { throw new ClassNotFoundException(name); }
  }
}
```

**Key methods:**
- `loadClass(name)`: the public entry; implements delegation (template method).
- `findClass(name)`: **your** hook: find the bytes. Default throws `ClassNotFoundException`.
- `defineClass(name, bytes, off, len)`: hands bytes to the JVM: parses the class file (format checks) and creates the `Class` object. It's `final`; only the JVM can make classes.
- `findLoadedClass(name)`: the loader's cache of classes it was the **initiating** loader for.
- `getClassLoadingLock(name)`: per-class-name lock for **parallel-capable** loaders (register with `ClassLoader.registerAsParallelCapable()` in a static block), so two threads loading different classes don't block each other.
- `resolveClass(c)`: links the class now instead of lazily (rarely needed).

**Defining vs initiating loader:** the *defining* loader is the one that called `defineClass` (`Greeter` → plugin-1; `String` → bootstrap). The *initiating* loader is the one you called `loadClass` on (for `String` via plugin-1, plugin-1 is an initiating loader but bootstrap is the defining loader).

## 5. Loading → linking → initialization

**One line:** loading turns bytes into a class structure, linking checks and prepares it, initialization runs its static code, each step happening as late as allowed.

**Terms (JVM spec chapter 5):**
- **Loading:** find the binary representation (bytes) and create the class in the method area plus a `java.lang.Class` object on the heap. Errors: `ClassNotFoundException` (via `loadClass`), `NoClassDefFoundError` (the JVM needed it while running other code), `ClassFormatError` (bad bytes).
- **Linking:**
  - **Verification:** the bytecode verifier proves the code is type-safe: no stack underflow, the right types on the operand stack, no jumps into the middle of instructions. Uses the `StackMapTable` attribute (Java 7+ type-checking verifier). Error: `VerifyError`.
  - **Preparation:** allocate static fields and set them to **default values** (0, `false`, `null`); no Java code runs.
  - **Resolution:** turn symbolic references in the constant pool (`"java/io/PrintStream"`) into direct references. HotSpot does this **lazily**, at the first use of each reference (seen in section 3). Errors: `NoSuchMethodError`, `NoSuchFieldError`, `IllegalAccessError`, `IncompatibleClassChangeError` (usually: compiled against one jar version, running with another).
- **Initialization:** run the class's `<clinit>` method: the static field initializers and `static {}` blocks **in source order**. Happens at most once per class per loader, under a lock. Errors: `ExceptionInInitializerError` the first time, then `NoClassDefFoundError: Could not initialize class X` on every later use.

**Real output (`Linking.java`): a class file with a broken magic number, and one with a broken instruction.** I took the compiled `Bad.class` (`static int one() { return 1; }`) and changed bytes with a script: the first 4 bytes from `CAFEBABE` to `CAFEBABF`, and, in another copy, the `ireturn` opcode (0xAC) after `iconst_1` to `areturn` (0xB0, "return an object reference"):

```text
== L1 wrong magic number (CAFEBABF): fails while LOADING (parsing)
java.lang.ClassFormatError: Incompatible magic value 3405691583 in class file Bad
== L2 ireturn changed to areturn: loads fine, fails at VERIFICATION (linking)
defineClass returned class Bad (loaded, not linked yet)
java.lang.VerifyError: Bad type on operand stack | Exception Details: |   Location: |     Bad.one()I @1: areturn |   Reason: |     Type integer (current frame, stack[0]) is not assignable to reference type
== L3 the good class works
one() = 1
```

(The `|` characters join the first lines of the multi-line VerifyError message; that's my printing, not the JVM's.) What it shows: `defineClass` accepted the broken-instruction class (loading succeeded) and the error appeared only when the method was first used, at **verification**. The verifier found an `int` on the operand stack where `areturn` needs a reference. Without the verifier, the JVM would treat the number 1 as a memory address.

**Real output (`-Xlog:class+init=info` with the program's own lines, filtered to cases I5 and I6 of section 6):**

```text
I5 read Child.p through the subclass name (p is declared in Parent)
[0.042s][info][class,init] Start class verification for: Init$Parent
[0.042s][info][class,init] End class verification for: Init$Parent
[0.042s][info][class,init] 405 Initializing 'Init$Parent' (0x00007f07e0000a08) by thread "main"
  init Parent
I6 read Child.BOXED
[0.042s][info][class,init] Start class verification for: Init$Child
[0.042s][info][class,init] End class verification for: Init$Child
[0.042s][info][class,init] 406 Initializing 'Init$Child' (0x00007f07e0000c10) by thread "main"
  init Child
```

Verification (part of linking) happens just before initialization, and HotSpot links lazily: in I5 the field reference `Child.p` resolved to `Parent`'s field, so only `Parent` was verified and initialized; `Child` was verified only in I6, when it was about to be initialized. (A first version of this paragraph said `Child` was already verified in I5. I re-ran with the program's own lines in the log to check, and that was wrong; corrected.)

**Preparation, seen from Java (case I10 below):**

```java
static class Order { static int a = b(); static int B = 5; static int b() { return B; } }
```

Real output: `Order.a = 0, Order.B = 5`. Preparation set both to 0; `<clinit>` then ran `a = b()` while `B` was still 0, then `B = 5`. Static initializers run top to bottom.

## 6. When exactly is a class initialized? (real run)

**One line:** a class is initialized on its first **active use**: `new`, a static method call, reading/writing a non-constant static field, `Class.forName(name)` (default), reflection that needs it, or initializing a subclass. Everything else (just mentioning it) only loads it.

**Real output (`Init.java`, 10 cases):**

```text
I1 read Child.CONST (compile-time constant)
  value 42
I2 new Child[3] (array type only)
  length 3
I3 Child.class literal
  got Child
I4 Class.forName("Init$Holder", false, loader)
  loaded, no init line above
I5 read Child.p through the subclass name (p is declared in Parent)
  init Parent
  value 1
I6 read Child.BOXED
  init Child
  value 7
I7 new Square() (implements Shape)
  init Square
I8 read Shape.SIDES
  init Shape (interface)
  value 4
I9 Class.forName("Init$Holder") (initialize=true)
  init Holder
I10 static field order: a = b() runs before B = 5 is assigned
  Order.a = 0, Order.B = 5
```

| Case | Initializes? | Why |
|---|---|---|
| I1 `static final int CONST = 42` | no | compile-time constant: `javac` copied 42 into the caller; `Child` isn't even touched |
| I2 `new Child[3]` | no | creates an array class `[LInit$Child;`, not a `Child` |
| I3 `Child.class` | no | just loads |
| I4 `forName(n, false, l)` | no | the `false` means "don't initialize" |
| I5 `Child.p` (declared in `Parent`) | only `Parent` | the field belongs to `Parent`; `Child` is not verified or initialized yet (see the log in section 5) |
| I6 `Child.BOXED` (`static final Integer`) | yes (`Parent` was already done) | an `Integer` isn't a compile-time constant, so it's a real field read |
| I7 `new Square()` | `Square` only | initializing a class does **not** initialize its interfaces (unless they have default methods) |
| I8 `Shape.SIDES` | `Shape` | the interface field needs its initializer to run |
| I9 `forName(n)` | yes | default is `initialize=true`: this is why `Class.forName("com.mysql.cj.jdbc.Driver")` used to register drivers |

**Gotcha from I1:** if you change a `public static final int` constant in a library, every caller compiled against the old value keeps the old number until it is recompiled.

**The "holder" idiom (lazy, thread-safe singleton) relies on this:**

```java
class Config {
  private static class Holder { static final Config INSTANCE = new Config(); }   // created on first getInstance()
  static Config getInstance() { return Holder.INSTANCE; }
}
```

The JVM's per-class initialization lock makes it thread-safe with no `synchronized` in your code. Practice P2 simulates the full initialization order (superclass first, in-progress classes skipped) and was checked against the real JVM on 400 generated programs.

## 7. Class identity: same name, different loader

**One line:** at runtime a class is identified by **(fully qualified name, defining loader)**, so the same `.class` file loaded by two loaders gives two different, incompatible types.

**Real output (D4):**

```text
== D4 a second loader defines Greeter again: same name, different class
  plugin-2: ask parent (app) for Greeter
  plugin-2: parent can't find Greeter, calling my findClass
  plugin-2: defineClass(Greeter, 1417 bytes)
  ...
g1 == g2 ? false   g1.getName().equals(g2.getName()) ? true
  ...
  [Greeter static init, loader=plugin-2]
ClassCastException: Cannot cast Greeter to Greeter
```

(Excerpt: the `...` lines are the same delegation lines as in D1.) Two loaders, two `Class` objects, two separate static initializations (each has its own static fields), and a `ClassCastException` whose message names the same class twice.

**Where you meet this in real life:** "ClassCastException: com.foo.User cannot be cast to com.foo.User" in WildFly/Tomcat when the same jar is in two deployments or in both the server's modules and your WAR; objects stored in a shared cache by one deployment and read by another; Spring DevTools' restart loader vs the base loader (from memory, not run on the box).

## 8. Class-loader leaks on redeploy (real run)

**One line:** a loader can be garbage-collected only when no object of any of its classes, none of its classes, and the loader itself are reachable; one stray reference from a long-lived place keeps every class of the old deployment in metaspace.

**Analogy:** you can only demolish an old building when nobody is still inside. One worker left in a room (a reference from a long-lived thread) keeps the whole building standing.

**What keeps a loader alive:** every object → its `Class` → its defining `ClassLoader` → all classes it defined (and their static fields). So one live object pins the whole deployment.

**Real output (`Unload.java`):** "redeploy" the plugin 500 times, each time with a new loader:

```text
U1 'redeploy' the plugin 500 times, keeping NO reference to old loaders
  metaspace before 625 KB, after loading 2716 KB, after GC 1348 KB; classes unloaded by GC: 500
U2 same, but each 'deployment' leaves its object in a ThreadLocal of the long-lived main thread (leak)
  metaspace after loading 2922 KB, after GC 2922 KB; classes unloaded by GC: 0
U3 call tl.remove() on every ThreadLocal, then GC
  metaspace after GC 1627 KB; classes unloaded by GC: 500
```

With `-Xlog:class+unload=info` the JVM logs each one (first two lines, excerpt):

```text
[0.168s][info][class,unload] unloading class Greeter 0x00007f8f5413e800
[0.168s][info][class,unload] unloading class Greeter 0x00007f8f5413e000
```

**Reading it:**
- U1: nothing referenced the old loaders → GC unloaded all 500 `Greeter` classes and metaspace dropped.
- U2: each object sat in a `ThreadLocal` value of the `main` thread (the thread's `ThreadLocalMap` holds the value strongly). The thread lives forever, so 0 classes were unloaded and metaspace stayed at 2,922 KB. On a server, the "main thread" is a **pooled request thread**, which outlives every deployment.
- U3: `remove()` broke the chain → all 500 unloaded.

**Classic leak sources on app servers:**
1. `ThreadLocal`s set on pooled threads and never removed (the demo).
2. JDBC drivers registered in `DriverManager` (a JDK class holds the driver object → the webapp loader). Deregister on undeploy.
3. Threads started by the app and not stopped (a thread's context class loader is the webapp loader).
4. Static caches in parent-loaded libraries holding app objects; `java.beans.Introspector` caches; shutdown hooks; JMX MBeans not unregistered; logging frameworks holding appenders.

**After 10 redeploys** you get `OutOfMemoryError: Metaspace`. Diagnose with a heap dump: find the old `ClassLoader` instances that should be dead and follow "path to GC roots" in Eclipse MAT. `-Xlog:class+unload` and `jcmd <pid> VM.classloader_stats` (from memory, not run on the box) show whether unloading happens. Limit damage with `-XX:MaxMetaspaceSize`.

## 9. Child-first loaders, WildFly modules, context loader, ServiceLoader

**Child-first (parent-last):** a web app loader (Tomcat's `WebappClassLoader`) looks in `WEB-INF/classes` and `WEB-INF/lib` **before** the parent, so each WAR can use its own library versions. It still delegates `java.*` (and the servlet API) to the parent first; the JVM refuses to define `java.*` classes from a custom loader (`SecurityException: Prohibited package name`, from memory, not run on the box). Practice P1 implements both orders and was checked against real loaders on 500 random loader trees.

**WildFly / JBoss Modules (from memory, not run on the box):** not a tree but a **graph** of modules. Each module (`module.xml` under `modules/`) lists its jars and its dependencies; a deployment sees only the modules it depends on (implicit ones like `javax.api`, or declared in `jboss-deployment-structure.xml` / `MANIFEST.MF Dependencies:`). That's how the server keeps its own Hibernate away from yours, and the cause of "class X not found" when a dependency isn't declared.

**Thread context class loader (TCCL):** `Thread.currentThread().getContextClassLoader()`. Library code loaded by a parent loader (JNDI, JAXP, JDBC `DriverManager`, `ServiceLoader`, Hibernate) can't see your app's classes through delegation (delegation only goes **up**). So servers set the TCCL to the deployment's loader on every request thread, and frameworks load your classes through it. Real output above: on a plain `main` thread the TCCL is the app loader.

**ServiceLoader:** finds implementations listed in `META-INF/services/<interface name>` (or `provides ... with` in `module-info.java`) using the TCCL by default. JDBC 4 drivers register this way, which is why `Class.forName("...Driver")` is no longer needed.

## 10. Built-in explained: `ClassLoader.loadClass` and its cost

The JDK's real algorithm (OpenJDK `java.lang.ClassLoader`, simplified; my logging loader in section 4 is the same code with prints):

```java
protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
  synchronized (getClassLoadingLock(name)) {
    Class<?> c = findLoadedClass(name);                 // per-loader cache lookup (hash table in the JVM)
    if (c == null) {
      try {
        if (parent != null) c = parent.loadClass(name, false);
        else c = findBootstrapClassOrNull(name);         // the top of the chain
      } catch (ClassNotFoundException e) { /* parent couldn't: fall through */ }
      if (c == null) c = findClass(name);                // my own lookup
    }
    if (resolve) resolveClass(c);
    return c;
  }
}
```

**Cost:** a first-time load walks the parent chain of depth d → O(d) calls plus the cost of reading and parsing the bytes (O(size of the class file)) and verifying (roughly linear in bytecode size). A repeated request is O(1) average: a hash lookup in `findLoadedClass`. Every failed parent lookup builds a `ClassNotFoundException` with a stack trace, which is why deep custom hierarchies with many misses can slow startup. Space: one entry per (initiating loader, class) in the JVM's dictionary plus the class metadata in metaspace.

**Practice P1** builds this as a recursive "who defines class X when asked through loader L" function and P3 turns section 8 into a reachability problem (BFS over references, with the implicit loader → classes edges).

## 11. Common mistakes and gotchas

1. **`ClassNotFoundException` vs `NoClassDefFoundError`:** the first is a checked exception from an explicit `loadClass`/`forName`; the second is an Error when the JVM needed a class while running code that compiled fine (missing jar at runtime, or a class whose static init failed earlier: "Could not initialize class X").
2. **Overriding `loadClass` instead of `findClass`:** easy to break delegation and load your own copy of something the parent already has → identity problems (section 7).
3. **Same jar in two loaders:** `X cannot be cast to X` (real D4).
4. **Static init that throws:** first use gives `ExceptionInInitializerError`, every later use `NoClassDefFoundError`; the class is unusable until the loader is discarded.
5. **Changing a `public static final` primitive/String constant without recompiling callers** (real I1: constants are copied).
6. **Thinking `Class.forName(name)` only loads:** it initializes (real I9). Use `forName(name, false, loader)` to just load (real I4).
7. **Static initialization order:** a static field read before its initializer runs sees the default value (real I10: `Order.a = 0`).
8. **Leaks via ThreadLocal on pooled threads** (real U2) → `OutOfMemoryError: Metaspace` after redeploys.
9. **Assuming interfaces are initialized with their implementing class:** they aren't (real I7) unless they declare default methods.
10. **Circular static initialization between classes:** one class sees the other half-initialized (Practice P2 shows the exact order); a cycle across two threads can **deadlock** on the init locks.
11. **Using the wrong loader in framework code:** `Class.forName(name)` uses the caller's loader; in libraries, try the TCCL.
12. **Expecting `-verbose:class` to show initialization:** it shows loading; use `-Xlog:class+init` for init/verification.

## 12. Interview Q&A

**Q1. Name the class loaders and their parents.**
Bootstrap (native, loads `java.base` etc., shown as `null`) ← Platform (other JDK modules, Java 9+; "Extension" in Java 8) ← Application/System (classpath) ← your custom loaders. Each delegates to its parent first.

**Q2. What is parent delegation and why?**
A loader asks its parent before trying itself. It protects core classes from being replaced, guarantees one copy of shared classes, and keeps types consistent across the JVM.

**Q3. How do you write a custom class loader?**
Extend `ClassLoader`, pass a parent to `super(name, parent)`, override `findClass` to get bytes and call `defineClass`. Override `loadClass` only for a different delegation order (child-first). Register as parallel-capable if it will be used concurrently.

**Q4. Explain loading, linking and initialization.**
Loading: bytes → class in metaspace + `Class` object. Linking: verification (bytecode type safety), preparation (statics = defaults), resolution (symbolic → direct references, lazily in HotSpot). Initialization: `<clinit>` runs static initializers in source order on first active use, once, under a lock.

**Q5. When is a class initialized?**
First active use: `new`, static method call, non-constant static field access, `Class.forName(name)`, some reflection, initialization of a subclass, or being the main class. Not for compile-time constants, array creation, `X.class`, or `forName(name, false, loader)`.

**Q6. Can two classes with the same fully qualified name exist in one JVM?**
Yes, if different loaders define them. They are different runtime types; casting between them throws `ClassCastException` (real: "Cannot cast Greeter to Greeter").

**Q7. What are the runtime data areas?**
Heap and method area (Metaspace) shared; Java stack, PC register and native method stack per thread. Plus the code cache in HotSpot.

**Q8. What causes `OutOfMemoryError: Metaspace` after redeployments, and how do you find it?**
Old deployment class loaders stay reachable (ThreadLocals on pooled threads, JDBC drivers in `DriverManager`, unstopped threads, static caches in shared libraries), so their classes are never unloaded. Take a heap dump, find old loader instances, follow the path to GC roots; fix by removing ThreadLocals, deregistering drivers, stopping threads.

**Q9. Why do app servers use child-first loading?**
So each application can bundle its own library versions without conflicting with the server's or other apps'. `java.*` and server API classes still come from the parent.

**Q10. What is the thread context class loader for?**
Letting code loaded by a parent loader (JDBC, JNDI, ServiceLoader, frameworks) load classes from the application's loader, which delegation alone can't reach because it only goes upward.

**Q11. `ClassNotFoundException` vs `NoClassDefFoundError`?**
See gotcha 1: explicit lookup failed vs the JVM couldn't find (or couldn't initialize) a class that existed at compile time.

**Q12. Where do static variables live?**
In HotSpot (Java 8+), static field values are stored with the class's `java.lang.Class` mirror object on the heap; class metadata (method bytecode, field descriptors) lives in Metaspace.

## 13. Scenario questions

**S1. After the 8th redeploy on WildFly, the server dies with `OutOfMemoryError: Metaspace`.**
Old deployment loaders are pinned. Heap dump → look for several instances of the deployment's `ModuleClassLoader`; path to GC roots usually ends in a `ThreadLocalMap` of a pooled thread, `DriverManager`, a timer thread or a static cache. Fix the reference (real U2/U3 shows the effect of `remove()`), and set `-XX:MaxMetaspaceSize` so it fails fast.

**S2. "java.lang.ClassCastException: com.solverminds.Vessel cannot be cast to com.solverminds.Vessel".**
Two loaders defined `Vessel`: the jar is in two deployments, or in both a server module and the WAR, or an object crossed deployments through a shared cache/JNDI. Keep one copy (shared module, `provided` scope) or pass data as DTOs/JSON between deployments.

**S3. A plugin system must load vendor plugins at runtime and unload them on update.**
One `URLClassLoader` (or custom loader) per plugin version with the app loader as parent; plugin API interfaces live in the parent so both sides share the types; on update, drop all references to the old plugin objects, close the loader (`URLClassLoader.close()`), and verify unloading with `-Xlog:class+unload`.

**S4. After upgrading a library, production throws `NoSuchMethodError: com.x.Util.parse(Ljava/lang/String;)V`.**
Code compiled against one version, running against another (resolution failed at link time). Check `mvn dependency:tree` for two versions, and which jar actually loaded the class (`-Xlog:class+load` shows the source jar).

**S5. Startup is slow; the team wants to know how many classes load before the app is ready.**
`-Xlog:class+load` (count lines, like the 641 vs 676 here), check what loads from CDS (`shared objects file`), and consider AppCDS (`-XX:ArchiveClassesAtExit` then `-XX:SharedArchiveFile`, from memory, not run on the box) to archive application classes too.

## 14. Revision summary

- **Architecture:** class loader subsystem → runtime data areas (heap, method area/Metaspace shared; Java stack, PC register, native stack per thread; code cache) → execution engine (interpreter, JIT, GC) ↔ JNI.
- **Loaders:** Bootstrap (`null`, `java.base`) ← Platform (`java.sql`) ← App (classpath) ← custom; real output shows each.
- **Delegation:** `findLoadedClass` → parent → `findClass`; superclass/interfaces resolved at define time, other references lazily at first use (real D1).
- **Custom loader:** override `findClass`, call `defineClass`; `loadClass` only for child-first.
- **Phases:** loading (`ClassFormatError`, real) → linking: verify (`VerifyError`, real), prepare (defaults; real `Order.a = 0`), resolve (lazy) → initialization (`<clinit>`, once, locked).
- **Init triggers:** `new`, static call, non-constant static field, `forName(name)`, subclass init. Not: compile-time constants, arrays, `X.class`, `forName(n, false, l)` (real 10 cases).
- **Identity:** (name, defining loader); same bytes in two loaders → `Cannot cast Greeter to Greeter` (real).
- **Leaks:** any live object pins its loader and all its classes; ThreadLocal on a long-lived thread kept 500 classes (real), `remove()` freed them (real).
- **Servers:** child-first web loaders (still parent-first for `java.*`), WildFly module graph, TCCL for frameworks, ServiceLoader via `META-INF/services`.
