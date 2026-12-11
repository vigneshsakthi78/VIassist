# Day 49: JVM Memory and Garbage Collection (heap, stack, metaspace, object layout, GC generations, G1/ZGC, leaks, OutOfMemoryError, heap and thread dumps)

## 1. Simple explanation
> **In one line:** the JVM splits its memory into areas with different jobs (a heap for objects, one stack per thread for method calls, metaspace for class information), and a garbage collector (GC) automatically frees heap objects that nothing can reach any more.
>
> **Picture:** a big office building. The **heap** is the shared warehouse where every box (object) is stored. Each worker (thread) has a personal **desk** (stack) with a pile of sticky notes, one per task in progress (stack frames); a note may say "the box I need is on shelf 42" (a reference). **Metaspace** is the library of blueprints (classes). The **garbage collector** is the cleaning crew: at night it starts from every desk, follows every "shelf 42" note, and throws away any box nobody points to.

```java
public class Office {                                   // the class's blueprint lives in METASPACE
    static List<String> registry = new ArrayList<>();  // the static field's list lives on the HEAP (a GC root keeps it alive)
    void work() {                                       // each call pushes a FRAME on the calling thread's STACK
        int count = 3;                                  // a local primitive: stored in the frame itself
        String name = new String("box");                // the reference is in the frame; the String object is on the heap
        registry.add(name);                             // now the heap list points to it: it outlives this frame
    }                                                   // the frame is popped; `count` disappears at once
}
```

| Idea | What it is | Example |
|---|---|---|
| **Heap** | Shared memory for all objects and arrays; managed by the GC | `new ArrayList<>()` |
| **Stack** | Per-thread memory for method frames: locals, parameters, return addresses | `int count` inside `work()` |
| **Metaspace** | Native memory for class metadata (methods, fields, bytecode) | the `Office` class itself |
| **Garbage** | An object no live reference chain reaches any more | a String only a finished method pointed to |
| **GC root** | A starting point the GC trusts: stack locals, static fields, JNI refs, live threads | `registry` above |
| **Garbage collector** | The JVM component that finds garbage and reuses its memory | G1 (the default), ZGC |
| **OutOfMemoryError** | The JVM couldn't get memory for something, even after GC | `java.lang.OutOfMemoryError: Java heap space` |

Where you meet it at work: choosing `-Xms`/`-Xmx` for a WildFly or Spring Boot server, an `OutOfMemoryError` in `server.log` at 3 AM, a server that slows down because GC is running all the time, a container killed for using too much memory, Metaspace errors after many redeploys, and interview questions like "stack vs heap?", "how does GC work?" and "how would you find a memory leak?".

## 2. Key definitions
> **In one line:** the words used when talking about JVM memory, each with a plain meaning and an example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Young generation** | The heap area where new objects are born; collected often and fast | Eden + two Survivor spaces |
| **Eden** | Where `new` puts almost every object | a temporary `StringBuilder` |
| **Survivor spaces (S0, S1)** | Where objects that survived a young GC wait; they are copied between S0 and S1 | a request's session object |
| **Old (tenured) generation** | Where long-lived objects end up after surviving several young GCs | a cache, a connection pool |
| **Promotion (tenuring)** | Moving an object from young to old | after 15 survived GCs by default (`-XX:MaxTenuringThreshold`) |
| **Minor / young GC** | A collection of only the young generation | `[gc] GC(3) Pause Young (Normal)` in the log |
| **Major / full GC** | A collection of the whole heap (often the slowest) | `Pause Full (G1 Compaction Pause)` |
| **Stop-the-world (STW) pause** | Every application thread is paused while the GC works | a 200 ms pause = 200 ms of no requests served |
| **Concurrent phase** | GC work done while application threads keep running | G1's concurrent marking, almost all of ZGC |
| **Throughput vs latency** | Throughput: % of time NOT in GC. Latency: how long each pause is | batch jobs want throughput; APIs want short pauses |
| **Shallow size** | The bytes of one object itself | an `ArrayList` object: 24 bytes |
| **Retained size** | The bytes that would be freed if this object were collected (it and everything only it keeps alive) | the list plus its array plus its elements |
| **Heap dump** | A snapshot file (`.hprof`) of every object in the heap | `jmap -dump:live,format=b,file=heap.hprof <pid>` |
| **Thread dump** | A text snapshot of every thread's stack and state | `jstack <pid>`, `kill -3 <pid>` |
| **Memory leak (Java)** | Objects that are no longer needed but are still reachable, so GC can't free them | a static map that only grows |
| **Compressed oops** | 32-bit references on a 64-bit JVM (for heaps up to about 32 GB) to save memory | on by default |
| **TLAB** | Thread-Local Allocation Buffer: a private slice of Eden per thread, so `new` needs no lock | a pointer bump |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Heap** | The big shared room where every object made with `new` lives | `new ArrayList<>()` goes here |
| **Stack (thread stack)** | Each thread's own pile of method calls; each call adds a frame on top | `main` calls `load`, which calls `parse` |
| **Frame** | One method call's box on the stack: its local variables and where to return | `count` and `name` inside `register()` |
| **Local variable** | A variable declared inside a method; it lives in that call's frame | `int count = 0;` |
| **Reference** | An arrow that points to an object; the variable holds the arrow, not the object | `String s = "hi";` (s is the arrow) |
| **GC root** | A starting point the garbage collector always treats as alive | a local in a running method, a static field |
| **Reachable** | You can get to the object by following arrows from some root | root → list → element |
| **Mark** | The GC walks from the roots and ticks every object it reaches | ticked = keep |
| **Sweep / compact** | Free everything not ticked; compacting also slides the survivors together | like closing gaps on a shelf |
| **Metaspace** | Native memory (outside the heap) that holds class metadata | method code, field names |
| **Native memory** | Memory the JVM takes from the OS outside the heap | thread stacks, direct buffers |
| **Object header** | The hidden bytes at the start of every object (mark word + class pointer) | 12 bytes with compressed class pointers |
| **Padding / alignment** | Empty bytes added so every object size is a multiple of 8 | 15 bytes of data → 16-byte object |
| **Field gap filling** | The JVM puts small fields into empty holes left by bigger ones | a `byte` placed at offset 12, before a `long` at 16 |
| **Region (G1)** | G1 splits the heap into equal tiles; each tile is Eden, Survivor, Old or Humongous at a time | 2 MB regions on this box |
| **Humongous object** | In G1, an object of at least half a region; it gets whole regions of its own | a 5 MB `byte[]` |
| **Allocation rate** | How many MB of new objects the app makes per second | 500 MB/s in a busy loop |
| **Weakly reachable** | The only arrows left to it are weak references | a `WeakHashMap` key nobody else holds |
| **ReferenceQueue** | A queue where the JVM drops reference objects once their target is collected (or about to be) | `q.remove()` gives back the `PhantomReference` |
| **Cleaner** | The modern way to run clean-up code after an object is gone (instead of `finalize()`) | `cleaner.register(obj, () -> free(ptr))` |
| **ThreadLocal** | A variable with a separate value for each thread | `user.set("alice")` only on this thread |
| **Pooled thread** | A thread a pool keeps and reuses for many tasks instead of ending it | a WildFly worker thread |
| **Classloader** | The object that loads classes for an application; it keeps all those classes alive | one per deployed WAR |
| **Histogram (class histogram)** | A table of "class, how many objects, how many bytes" | `jcmd <pid> GC.class_histogram` |
| **MXBean** | A built-in Java object that reports live numbers about the JVM | `GarbageCollectorMXBean.getCollectionCount()` |
| **Commit (memory)** | The OS promises the JVM some memory; real pages are given when first touched | `-Xms2g` commits 2 GB at start-up |
| **Pre-touch** | Writing to every page at start-up so the OS really hands it over | `-XX:+AlwaysPreTouch` |

## 3. The JVM memory map: where everything lives
> **In one line:** objects and arrays go on the heap, method calls and their local variables go on the calling thread's stack, class information goes in metaspace, and compiled code, thread stacks and direct buffers use other native memory.
>
> **Picture:** the office again: the warehouse (heap) is shared and cleaned by the crew; desks (stacks) are personal and clean themselves when a task ends; the blueprint library (metaspace) grows when new kinds of boxes are designed.

| Area | What lives there | Shared? | Size flag | Error when full |
|---|---|---|---|---|
| **Heap** | every object and array, including static fields' **values**, String pool | all threads | `-Xms` (start), `-Xmx` (max) | `OutOfMemoryError: Java heap space` |
| **Thread stack** | one frame per active method call: locals, parameters, partial results | one per thread | `-Xss` (default 1 MB on 64-bit Linux) | `StackOverflowError` |
| **Metaspace** | class metadata: methods, fields, bytecode, constant pools | all threads | `-XX:MaxMetaspaceSize` (unlimited by default) | `OutOfMemoryError: Metaspace` |
| **Code cache** | machine code produced by the JIT compiler | all threads | `-XX:ReservedCodeCacheSize` | a warning; the JIT stops compiling |
| **Direct memory** | `ByteBuffer.allocateDirect`, NIO, Netty buffers | all threads | `-XX:MaxDirectMemorySize` | `OutOfMemoryError: Direct buffer memory` |
| **Native / other** | GC data structures, JIT compiler, threads themselves, JNI | process | (none) | the OS kills the process, or `unable to create native thread` |

**Dry run: where each value lives while `work()` runs (from the code in section 1)**

| Line | Stack frame of `work()` | Heap | Metaspace |
|---|---|---|---|
| enter `work()` | new frame: `this` → the Office object | Office object, `registry` list (already there) | `Office` class |
| `int count = 3;` | `count = 3` (the value itself) | unchanged | unchanged |
| `String name = new String("box");` | `name` → address of a new String | new String object (+ its byte[]) | unchanged |
| `registry.add(name);` | unchanged | the list's array now also points to the String | unchanged |
| return | **frame popped**: `count` and `name` gone | the String stays: `registry` (a static, so a GC root) still reaches it | unchanged |

**Corners:**
- **"Primitives on the stack, objects on the heap" is only half true.** A primitive **field** of an object lives inside that object on the heap. Only **local** primitives and local **references** live in the frame.
- **Static fields** are part of the class's `Class` object. In HotSpot their values have lived on the heap, inside that `Class` object, since Java 7 (not Java 8, as many blogs say). Java 8 only moved the class *metadata* (method code, field names) from PermGen to Metaspace. Static fields are GC roots for as long as the class is loaded.
- **The String pool** (interned literals) has been on the heap since Java 7, so `intern()` can't cause a PermGen error any more.
- **PermGen is gone** (Java 8 replaced it with Metaspace in native memory). Old flags like `-XX:MaxPermSize` are ignored with a warning. You'll still see them in old WildFly/JBoss `standalone.conf` files.
- **Escape analysis:** if the JIT proves an object never leaves a method, it can skip the heap allocation entirely (scalar replacement). So "every `new` hits the heap" is the model, not a promise.
- **Process memory > `-Xmx`.** A JVM with `-Xmx2g` typically uses 2.3 to 3 GB of RAM: heap + metaspace + code cache + thread stacks (200 threads × 1 MB) + GC structures + direct buffers. Size containers with that in mind; on Linux containers prefer `-XX:MaxRAMPercentage=75`.

## 4. Object layout: what an object costs in bytes
> **In one line:** every object starts with a 12-byte header (on a normal 64-bit JVM), then its fields, and the total is rounded up to a multiple of 8; arrays add a 4-byte length.
>
> **Picture:** shipping boxes. Every box, even an empty one, has a label (the header: who owns it, its type, its lock state, its GC age), the contents (fields), and packing foam so the box fits the standard shelf size (padding to 8 bytes).

The rules on a 64-bit HotSpot JVM with compressed references (the default for heaps under about 32 GB):

| Part | Bytes | What it holds |
|---|---|---|
| **Mark word** | 8 | identity hash code, GC age (4 bits, so at most 15), lock state |
| **Class pointer** | 4 | which class this object is (compressed) |
| **Array length** (arrays only) | 4 | the number of elements |
| **Fields** | `long`/`double` 8, `int`/`float` 4, `short`/`char` 2, `byte`/`boolean` 1, reference 4 | the object's data |
| **Padding** | 0 to 7 | rounds the total up to a multiple of 8 |

**Dry run: sizes measured on JDK 21 with a class histogram (section 11 prints them)**

| Object | Header | Fields | Raw total | Rounded to 8 |
|---|---|---|---|---|
| `new Object()` | 12 | none | 12 | **16** |
| `class P1 { int x; }` | 12 | 4 | 16 | **16** |
| `class P2 { int x, y; }` | 12 | 4 + 4 | 20 | **24** |
| `class PL { long x; }` | 12 | the long can't start at 12 (not 8-aligned), so it goes at 16 | 24 | **24** |
| `class PLI { long x; int y; }` | 12 | the int fills the gap at 12, the long sits at 16 | 24 | **24** (the same as PL!) |
| `Integer` | 12 | int 4 | 16 | **16** |
| `Long` | 12 | long at 16 | 24 | **24** |
| `String` | 12 | hash 4 + coder 1 + hashIsZero 1 + value ref 4 | 22 | **24** (+ its `byte[]`) |
| `byte[5]` | 12 + 4 length | 5 | 21 | **24** |
| `int[10]` | 16 | 40 | 56 | **56** |
| `Object[100000]` | 16 | 4 × 100000 | 400016 | **400016** |

So `"hello"` costs 24 (String) + 24 (`byte[]`, Latin-1 since Java 9's compact strings) = **48 bytes** for 5 characters, and an `Integer` costs 16 bytes plus a 4-byte reference wherever it's stored, against 4 bytes for an `int`. That's why `ArrayList<Integer>` of a million numbers uses about 20 MB while `int[]` uses 4 MB (Day 44's boxing cost).

**Corners:**
- **Field order in the source doesn't matter:** the JVM reorders fields to minimise gaps (bigger types first, then fills holes), as `PLI` shows.
- **Inheritance:** a subclass's fields come after the parent's; since JDK 15 the JVM can also fill gaps left by the parent.
- **Over 32 GB heaps** lose compressed references: every reference doubles from 4 to 8 bytes (the header stays at 12 bytes on JDK 15+, because class pointers stay compressed separately). A 31 GB heap can hold more objects than a 33 GB heap. Stay under about 31 GB or go well above.
- **Measuring:** a class histogram (`jcmd <pid> GC.class_histogram` or `jmap -histo`) shows `#instances` and `#bytes` per class, so bytes ÷ instances = the exact shallow size. The JOL library (`org.openjdk.jol`) prints exact field offsets.
- **Collections cost more than their elements:** a `HashMap` entry is a 32-byte `HashMap$Node` plus the key and the value objects, plus a slot in the table array.

## 5. How garbage collection works: reachability and generations
> **In one line:** the GC starts at the roots, marks every object it can reach by following references, and everything left unmarked is garbage; because most objects die young, the heap is split into a young area collected often and an old area collected rarely.
>
> **Picture:** the cleaning crew starts from every desk (roots), follows the "shelf 42" notes, and puts a green sticker on every box it reaches. Boxes without a sticker are thrown away. Since most boxes are pizza boxes thrown out the same day, the crew cleans the "new arrivals" area every hour and the long-term storage only once a month.

**The three basic steps:**
1. **Mark:** walk the object graph from the roots (stack locals of all threads, static fields, JNI references, the threads themselves, monitors in use) and mark everything reachable.
2. **Sweep:** treat unmarked memory as free.
3. **Compact (or copy):** slide or copy live objects together so free memory is one big block. That keeps allocation a simple pointer bump and avoids fragmentation.

**Reachability, not reference counting.** Java does **not** count references. Two objects that point only to each other (a cycle) but aren't reachable from any root are both garbage. That's why a cycle can't leak in Java, unlike naive reference counting.

**The generational hypothesis:** most objects die very young (temporary strings, iterators, request DTOs). So:
- New objects go into **Eden** (inside a thread's TLAB: allocation is a pointer bump, a few nanoseconds).
- When Eden fills, a **young GC** copies the few live objects to a **Survivor** space and empties Eden in one go. The cost depends on the **live** objects, not the garbage, so dead objects are free to collect.
- An object that survives enough young GCs (its age reaches the tenuring threshold, at most 15) is **promoted** to the **old generation**.
- The old generation is collected less often (by a concurrent cycle in G1, or a full GC when it fills).

**Dry run: one long-lived object L and short-lived objects through young GCs (tenuring threshold 2)**

| Event | Eden | Survivor S0 | Survivor S1 | Old | Notes |
|---|---|---|---|---|---|
| allocate L, a, b, c | L a b c | | | | everything starts in Eden |
| young GC #1 (only L still referenced) | (empty) | L (age 1) | | | a, b, c are never copied: zero cost |
| allocate d, e, f | d e f | L (1) | | | |
| young GC #2 (L and e alive) | (empty) | | L (2), e (1) | | survivors are copied S0 → S1 |
| allocate g, h | g h | | L (2), e (1) | | |
| young GC #3 (L alive, e dead) | (empty) | | | **L** | L reached age 2: **promoted** |

**Corners:**
- **`System.gc()` is only a request.** The JVM may ignore it (`-XX:+DisableExplicitGC`), and with G1 it normally triggers a full, stop-the-world collection. Never call it in production code.
- **Old-to-young references** would force a young GC to scan the whole old generation. The JVM avoids that with a **card table** / **remembered sets**: a write barrier records which old-area cards point into the young area.
- **Large objects** (in G1, at least half a region) skip Eden and go straight into **humongous** regions in the old generation. Many huge arrays can cause early full GCs.
- **Premature promotion:** if survivors don't fit in the Survivor space, they're promoted early, filling the old generation with medium-lived objects. That's a classic cause of frequent old-generation collections.
- **Finalizers are deprecated** (Java 18 marked them for removal). An object with `finalize()` needs at least two GC cycles to be freed. Use try-with-resources or `java.lang.ref.Cleaner`.

## 6. The collectors: Serial, Parallel, G1, ZGC (at a simple level)
> **In one line:** all collectors find garbage the same way (reachability), but they differ in how much work they do while your threads are paused: Serial and Parallel pause for everything, G1 pauses briefly and does most marking concurrently, and ZGC does almost everything concurrently with pauses under a millisecond.
>
> **Picture:** cleaning a restaurant. **Serial**: close the restaurant, one cleaner does everything. **Parallel**: close it, but ten cleaners work at once. **G1**: keep it open, clean a few tables at a time during short breaks, picking the dirtiest tables first. **ZGC**: cleaners work between the diners while they eat; diners only pause for a moment when a cleaner reaches their table.

| Collector | Flag | How it works | Pauses | Best for |
|---|---|---|---|---|
| **Serial** | `-XX:+UseSerialGC` | one GC thread, stop-the-world for young and old | long on big heaps | tiny heaps, 1-CPU containers, CLI tools |
| **Parallel** | `-XX:+UseParallelGC` | many GC threads, still stop-the-world | shorter than Serial, but grows with the heap | batch jobs where throughput matters more than pauses |
| **G1** (default since Java 9) | `-XX:+UseG1GC` | heap split into equal **regions** (1 to 32 MB, picked from the heap size; 2 MB for a 4 GB heap, verified); young GCs copy live objects out of Eden regions; concurrent marking finds old regions that are mostly garbage; **mixed** GCs then collect those first ("garbage first") | targets `-XX:MaxGCPauseMillis` (default 200 ms) | general servers with 2 to 32 GB heaps (WildFly, Spring Boot) |
| **ZGC** (production since 15; generational since 21) | `-XX:+UseZGC` (Java 21: add `-XX:+ZGenerational`) | marks, moves and remaps objects concurrently, using coloured pointers and load barriers | typically under 1 ms, regardless of heap size | low-latency services, very large heaps (up to 16 TB) |
| **Shenandoah** | `-XX:+UseShenandoahGC` | concurrent compaction (Red Hat's design) | a few ms | the same goals as ZGC; in some OpenJDK builds |

**G1 in one picture:** the heap is a grid of regions, each labelled Eden, Survivor, Old, Humongous or Free. A young GC evacuates (copies) the live objects from all Eden and Survivor regions into fresh regions. When the old generation passes about 45 % of the heap (`-XX:InitiatingHeapOccupancyPercent`), a concurrent marking cycle measures how much garbage each old region holds, and the following mixed GCs evacuate the regions with the most garbage first, as many as fit in the pause target. If the old generation still fills up, G1 falls back to a **full GC**, which is the slow event you want to avoid.

**Corners:**
- **The default isn't always G1.** If the JVM sees fewer than 2 CPUs or less than about 1.8 GB of RAM (common in small containers), it picks **Serial**. Check with `java -XX:+PrintFlagsFinal -version | grep Use.*GC` or the first line of the GC log.
- **Default heap sizes:** max heap = 1/4 of RAM (4 GB on this 16 GB box, verified), initial heap = 1/64 of RAM. Servers usually set `-Xms` = `-Xmx` so the heap never has to grow or shrink.
- **A smaller pause target isn't free:** a lower `MaxGCPauseMillis` means more, smaller collections and lower throughput.
- **More heap ≠ faster.** A bigger heap means fewer GCs, but each full GC is longer with Serial or Parallel. With G1 or ZGC, the extra space mainly buys headroom.
- **Tune last.** First fix allocation hot spots and leaks, then pick a collector, then size the heap; change one flag at a time and compare GC logs.

## 7. Reference types: strong, soft, weak, phantom
> **In one line:** a normal reference keeps an object alive; a soft reference lets the GC free it when memory is tight; a weak reference lets the GC free it at the next collection; a phantom reference only tells you after it's gone.
>
> **Picture:** four ways to keep a book. **Strong**: you hold it in your hands. **Soft**: it's on your desk, but the cleaner may take it when the room gets crowded. **Weak**: it's on your desk with a "take me" sticker; the cleaner takes it on the next round. **Phantom**: you just get a note saying "your book was recycled".

| Type | Class | Collected when | Typical use |
|---|---|---|---|
| **Strong** | a plain field or variable | never, while reachable | everything normal |
| **Soft** | `SoftReference<T>` | only when the JVM needs memory (before an OOM is thrown) | memory-sensitive caches (but a bounded cache like Caffeine is usually better) |
| **Weak** | `WeakReference<T>`, `WeakHashMap` (weak **keys**) | at the next GC that finds it only weakly reachable | metadata attached to objects you don't own, canonical maps, listeners |
| **Phantom** | `PhantomReference<T>` + `ReferenceQueue`, or `Cleaner` | queued once no strong, soft or weak path is left (and any old-style `finalize()` has already run); `get()` always returns null | cleaning up native resources after the object is gone |

**Corners:**
- **`WeakHashMap` weakens the keys, not the values.** If a value strongly refers back to its own key, the entry can never be collected.
- **String literals and small boxed numbers** (`Integer` −128 to 127) are strongly held by the JVM's pools, so a `WeakHashMap` keyed by them never shrinks.
- **Soft references make memory use unpredictable:** the heap stays full until GC pressure, which looks like a leak in monitoring and causes long GC cycles. Prefer a size- or time-bounded cache.
- **`ThreadLocal`** stores values in a map inside each Thread, whose keys are weak references to the ThreadLocal object but whose values are strong. In a thread pool, that value lives as long as the thread, so always call `remove()` (section 8).

## 8. Memory leaks in Java: still reachable, never needed
> **In one line:** Java leaks aren't forgotten `free()` calls; they're objects you no longer need that something still references, so the GC must keep them forever.
>
> **Picture:** a warehouse where someone keeps writing "do not throw away" on every box "just in case". The cleaning crew obeys, and one day there's no room for new deliveries.

| Leak pattern | Why it leaks | Fix |
|---|---|---|
| **A static collection that only grows** (`static Map<String, Session> CACHE`) | a static field is a GC root; entries are never removed | evict (`LinkedHashMap.removeEldestEntry`, Caffeine with a size or TTL), or don't make it static |
| **`ThreadLocal` in a thread pool** (WildFly worker threads, Tomcat) | pool threads never die, so the value lives forever, and the next request on that thread may even see the old user's data | `try { tl.set(x); ... } finally { tl.remove(); }` |
| **Listeners / callbacks never unregistered** | the event source holds the listener, which holds its whole screen or service | unregister in `close()`/`@PreDestroy`, or use weak listeners |
| **Classloader leak on redeploy** | a JDBC driver, thread or ThreadLocal from the old deployment still references a class, which pins its classloader, which pins **every** class of that app | deregister drivers, stop threads and remove ThreadLocals on undeploy; restart instead of hot redeploying many times |
| **Unclosed resources** (streams, connections, `ResultSet`) | native memory and pooled connections are held until finalisation, which may never happen | try-with-resources (Day 42) |
| **Non-static inner classes, anonymous classes and lambdas** that outlive their creator | an inner or anonymous class that **uses** the outer object keeps a hidden `this$0` field pointing to it (since JDK 18, javac leaves that field out when the class never uses the outer object; section 16b, trace 1, shows this). A lambda holds the outer object only if it uses `this`, a field or an instance method | use static nested classes; don't capture `this` needlessly |
| **Mutable keys in a HashMap** (Day 44) | after a key's hashCode changes, its entry can't be found or removed | use immutable keys (records) |
| **Huge, long-lived sublist views** | a `subList` view keeps the entire backing list alive. (`substring` used to do the same with a String's chars, but it has made a copy since Java 7 update 6, so it no longer leaks) | copy what you keep: `new ArrayList<>(list.subList(a, b))` |
| **Session state that grows** (HTTP sessions with big objects, long timeouts) | thousands of sessions × megabytes each | keep sessions small; shorter timeouts |

**Dry run: a ThreadLocal leak on a pool of 2 worker threads (requests R1 to R4)**

| Request | Thread | Code | Value stored in that thread's map | Problem |
|---|---|---|---|---|
| R1 (user alice) | worker-1 | `CTX.set(alice)`, no `remove()` | worker-1 → alice | |
| R2 (user bob) | worker-2 | `CTX.set(bob)`, no `remove()` | worker-2 → bob | |
| R3 (anonymous) | worker-1 | reads `CTX.get()` without setting it | worker-1 → **alice** | R3 sees alice's data: a **security bug** |
| R4 (user carol, 50 MB report) | worker-2 | `CTX.set(report)`, no `remove()` | worker-2 → 50 MB report | kept until the thread dies, which in a pool is **never** |

**How you notice a leak:** after every full GC (or G1 mixed cycle), the **lowest** point of the heap ("used after GC") keeps rising over hours or days, then GCs get more frequent, then `OutOfMemoryError`. A sawtooth that returns to the same floor is healthy, however high the peaks are.

## 9. OutOfMemoryError types: read the message after the colon
> **In one line:** `OutOfMemoryError` is a family of errors, and the text after the colon tells you which memory area ran out, which decides where to look.
>
> **Picture:** a "storage full" alarm in the office: it matters whether the warehouse, the blueprint library, or the desk supply ran out, because each has a different fix.

| Message | Which memory | Typical causes | First things to do |
|---|---|---|---|
| `Java heap space` | heap | a leak; a genuinely big data set (loading a whole table or file); `-Xmx` too small | heap dump (`-XX:+HeapDumpOnOutOfMemoryError`), open it in Eclipse MAT, look at the dominator tree |
| `GC overhead limit exceeded` | heap (Parallel GC) | over 98 % of time spent in GC while freeing under 2 %: the heap is almost full of live data | the same as heap space; this is the early warning version |
| `Metaspace` | class metadata | classloader leaks after many redeploys; generated classes (proxies, Groovy scripts, lambdas in loops of new classloaders) | count loaded classes (`jcmd <pid> VM.classloader_stats`, `jstat -class`); restart instead of redeploying; fix the leaking reference |
| `Compressed class space` | the part of metaspace for class pointers (1 GB by default) | the same as Metaspace with very many classes | the same |
| `unable to create native thread` | OS threads (not the heap!) | too many threads (an unbounded pool, a thread per request); the OS or container process limit (`ulimit -u`, `pids.max`) | thread dump: who creates threads? bound the pools |
| `Direct buffer memory` (Java 8 to 11); on JDK 21: `Cannot reserve 262144 bytes of direct buffer memory (allocated: …, limit: …)` (verified) | off-heap NIO buffers | `ByteBuffer.allocateDirect` without reuse; Netty/NIO libraries; `-XX:MaxDirectMemorySize` too small | find the allocator; reuse buffers |
| `Requested array size exceeds VM limit` | heap | trying to make an array of about `Integer.MAX_VALUE` elements | a bug in size calculation |
| `Java heap space` right after start-up | heap | the default heap (1/4 of RAM, or tiny in a container) is too small | set `-Xmx` explicitly |

**Corners:**
- **`StackOverflowError` is not an OutOfMemoryError.** It means one thread's stack is full, almost always due to unbounded recursion (Days 18 and 45). The stack trace repeats the same frames. A bigger `-Xss` only helps for legitimately deep (but bounded) recursion.
- **Catching `OutOfMemoryError` rarely helps.** Any thread may get it (even an innocent one that allocated the last byte), and the application may be left half-updated. Log, dump, and let the process restart: `-XX:+ExitOnOutOfMemoryError` or `-XX:+CrashOnOutOfMemoryError`.
- **Messages change between Java versions.** The direct-memory message was reworded (see the table), and `unable to create native thread` now continues with `: possibly out of memory or process/resource limits reached`. Match on stable phrases such as `direct buffer memory`, not on the whole line.
- **The container OOM killer is different:** if the **process** exceeds its memory limit, Linux kills it with signal 9 (`OOMKilled`, exit code 137) and there is **no** Java error and no heap dump. That means non-heap memory or `-Xmx` set too close to the limit.
- **A heap dump is the size of the used heap.** An 8 GB heap gives a file of up to 8 GB, and writing it pauses the JVM. Point `-XX:HeapDumpPath` to a disk with space.

## 10. Reading GC logs, thread dumps and heap dumps (with WildFly in mind)
> **In one line:** a GC log tells you how often and how long the JVM pauses and whether the heap floor is rising; a thread dump tells you what every thread is doing right now; a heap dump tells you which objects fill the heap and who keeps them alive.
>
> **Picture:** three tools a doctor uses. The GC log is the **heart-rate chart** over time, the thread dump is an **X-ray** of one moment, and the heap dump is a full **body scan**: slow and heavy, but it shows exactly where the problem sits.

**Turning them on (put these in WildFly's `bin/standalone.conf` `JAVA_OPTS`, or `standalone.conf.bat` on Windows):**
```
-Xms2g -Xmx2g -XX:MetaspaceSize=256m -XX:MaxMetaspaceSize=512m
-Xlog:gc*:file=/opt/wildfly/standalone/log/gc.log:time,uptime,level,tags:filecount=5,filesize=20m
-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/opt/wildfly/dumps
-XX:+ExitOnOutOfMemoryError
```
(Java 8 used `-XX:+PrintGCDetails -Xloggc:gc.log` instead of `-Xlog`; you'll still meet both. Check the JVM version first: the WildFly boot log prints it near the top of `server.log`.)

**A GC log: real lines from a JDK 21 run with `-Xmx64m -Xlog:gc`**
```
[0.002s][info][gc] Using G1
[0.135s][info][gc] GC(0) Pause Young (Concurrent Start) (G1 Humongous Allocation) 28M->5M(64M) 1.045ms
[0.150s][info][gc] GC(29) Concurrent Mark Cycle
[0.152s][info][gc] GC(29) Pause Remark 49M->49M(64M) 0.220ms
[0.155s][info][gc] GC(30) Pause Young (Prepare Mixed) (G1 Humongous Allocation) 61M->31M(64M) 0.355ms
[0.157s][info][gc] GC(31) Pause Young (Mixed) (G1 Humongous Allocation) 61M->35M(64M) 0.587ms
```

| Part | Meaning |
|---|---|
| `[0.135s]` | time since JVM start (add `time` to the decorators for wall-clock time) |
| `GC(0)` | the collection's sequence number; concurrent cycles keep one number across several lines |
| `Pause Young (Normal / Concurrent Start / Prepare Mixed / Mixed)` | a stop-the-world young collection; *Concurrent Start* also kicks off marking; *Mixed* also collects some old regions |
| `(G1 Humongous Allocation)` | the **cause**: here, 1 MB arrays counted as humongous (at least half of a 1 MB region in a 64 MB heap) |
| `28M->5M(64M)` | heap used **before → after** this GC (heap committed) |
| `1.045ms` | the pause length: the number your users feel |
| `Pause Full (...)` | (not seen here) the whole heap, stop-the-world: investigate every one |

**How to read a GC log quickly:**
1. Is the GC healthy? Pauses within your target, and the time in GC under about 5 %.
2. Look at the **after** numbers (`->5M`, `->31M`, `->35M`): if the floor after each mixed or full GC keeps rising over hours, you have a **leak**. (The rising floor in the excerpt is the program keeping every tenth 1 MB array on purpose.)
3. `Pause Full`, `to-space exhausted` or `Evacuation Failure` means the heap is too small or there is a leak.
4. Very frequent young GCs mean a high allocation rate: profile the allocation (JFR, async-profiler) before adding heap.

**A thread dump: real lines from `jstack <pid>` on JDK 21**
```
"report-worker-1" #20 [1447537] daemon prio=5 os_prio=0 cpu=0.28ms elapsed=1.68s tid=0x00007f1f280f5900 nid=1447537 waiting on condition
   java.lang.Thread.State: TIMED_WAITING (sleeping)
	at java.lang.Thread.sleep(java.base@21.0.13.1/Thread.java:509)
	at Busy.lambda$main$0(Busy.java:6)
	- locked <0x00000000ffd00a60> (a java.lang.Object)

"report-worker-2" #21 [1447538] daemon prio=5 os_prio=0 cpu=0.44ms elapsed=1.58s tid=0x00007f1f280f76e0 nid=1447538 waiting for monitor entry
   java.lang.Thread.State: BLOCKED (on object monitor)
	at Busy.lambda$main$1(Busy.java:7)
	- waiting to lock <0x00000000ffd00a60> (a java.lang.Object)
```

| What to look at | What it tells you |
|---|---|
| the thread **name** (`report-worker-2`, `default task-12` in WildFly/Undertow) | which pool and which kind of work |
| `java.lang.Thread.State` | RUNNABLE (working or in native I/O), BLOCKED (waiting for a lock), WAITING / TIMED_WAITING (idle or sleeping) |
| `- locked <0x...ffd00a60>` and `- waiting to lock <0x...ffd00a60>` | **match the addresses**: worker-1 holds the lock that worker-2 is waiting for |
| the top frames of RUNNABLE threads | where the CPU is going (a hot loop, regex, JSON parsing) |
| `nid` | the OS thread id: match it to `top -H -p <pid>` to find the thread burning CPU (JDK 19+ print it in decimal; older JDKs print hex, `nid=0x5a3`) |
| `Found one Java-level deadlock:` | printed at the end of the dump when the JVM detects a lock cycle (Day 48) |

**How to take one:** `jstack <pid>` or `jcmd <pid> Thread.print` (run as the same OS user as the server), or `kill -3 <pid>`, which prints the dump to the JVM's **stdout**. For WildFly started as a service, that usually means `console.log` or the service's journal, not `server.log`. **Take 3 dumps about 5 to 10 seconds apart:** a thread stuck in the same frame in all three is really stuck; one that moves is just busy.

**A heap dump:** `jcmd <pid> GC.heap_dump /tmp/heap.hprof` (or `jmap -dump:live,format=b,file=heap.hprof <pid>`; `live` runs a full GC first), or automatically through `-XX:+HeapDumpOnOutOfMemoryError`. Open it in **Eclipse MAT** (or VisualVM, IntelliJ):
- **Leak Suspects report:** MAT's automatic guess, often right.
- **Dominator tree:** objects sorted by **retained** size. The top entries are what to free. A `HashMap` retaining 1.5 GB in a 2 GB heap is your answer.
- **Path to GC roots** (excluding weak references): **why** an object is still alive, for example `static CACHE` in `SessionRegistry` → `HashMap` → `Node[]` → your objects.
- **Histogram:** instance counts per class. Compare two dumps taken an hour apart: the class that keeps growing is the leak.
- A quick live check without a full dump: `jcmd <pid> GC.class_histogram | head -20` (section 11 runs the same command in-process).

**Typical WildFly `server.log` lines and what they point to (illustrative):**

| Log line (shortened) | Points to |
|---|---|
| `ERROR [io.undertow.request] ... java.lang.OutOfMemoryError: Java heap space` | a heap leak or a huge request (export, report): get the heap dump |
| `java.lang.OutOfMemoryError: Metaspace` after the 10th redeploy of the same WAR | a classloader leak: restart, then find what pins the old deployment |
| `java.lang.OutOfMemoryError: unable to create native thread` | thread explosion: thread dump; count threads by name prefix |
| `WARN [com.arjuna.ats.arjuna] ... TransactionReaper ... timeout` together with long GC pauses in `gc.log` | GC pauses causing transaction timeouts: check the pause lengths at the same timestamps |
| `IJ000453: Unable to get managed connection for java:/jdbc/AppDS` | the JDBC pool is exhausted: a thread dump shows threads WAITING in the pool, and often a slow query or an unclosed connection |

**Corners:**
- **Line up the timestamps:** a slow request at 10:42:13 in `server.log` and a 4-second `Pause Full` at 10:42:10 in `gc.log` tell one story. Log GC with wall-clock time (`time` decorator) so they can be compared.
- **A heap dump contains secrets** (passwords, tokens, customer data in strings). Handle it like production data: restricted access, delete after analysis.
- **`jmap -dump:live` triggers a full GC**, and writing the dump pauses the JVM for seconds to minutes on big heaps: take it off the load balancer first if you can.
- **Permission errors:** `jcmd`/`jstack` must run as the same user as the JVM and with the same `/tmp` (containers!). In Kubernetes, use `kubectl exec` into the pod.

## 11. How it works inside: watching memory, sizes, GC and failures on the real JVM
> **In one line:** two programs make sections 3 to 9 visible on JDK 21: the first lists the JVM's memory areas, measures real object sizes, counts young GCs and shows weak references and cycles being collected; the second triggers a StackOverflowError, two kinds of OutOfMemoryError and a ThreadLocal leak, and survives all of them.
>
> **Picture:** a glass-walled engine: instead of believing the manual, you watch the pistons move.

What the JVM does underneath:
- **`new`** bumps a pointer inside the thread's TLAB in Eden (no lock); only when the TLAB is full does the thread get a new one, and only when Eden is full does a young GC run.
- **The platform MXBeans** (`ManagementFactory.getMemoryPoolMXBeans()`, `getGarbageCollectorMXBeans()`) read the same counters that `jstat`, VisualVM and monitoring agents (Prometheus JMX exporter, Dynatrace) show.
- **The `DiagnosticCommand` MBean** runs the same commands as `jcmd` from inside the process, so `gcClassHistogram` gives the class histogram (instances and bytes per class).
- **A young GC** copies only the live objects; the garbage in Eden is reclaimed without being touched.

```java
// JVMFLAGS: -Xmx64m -XX:+UseG1GC
import java.lang.management.*;                                   // ManagementFactory, MemoryPoolMXBean, GarbageCollectorMXBean
import java.lang.ref.*;                                          // WeakReference, SoftReference
import java.util.*;                                              // List, ArrayList, Map, HashMap
import java.util.function.*;                                     // IntFunction
import javax.management.*;                                       // ObjectName, MBeanServer

public class MemoryInside {  // measures memory, sizes and GC on the real JVM
    static class P1 { int x; }                                   // header 12 + int 4 = 16
    static class P2 { int x, y; }                                // 12 + 8 = 20 -> 24
    static class PL { long x; }                                  // the long must be 8-aligned -> 24
    static class PLI { long x; int y; }                          // the int fills the gap at offset 12 -> still 24
    static class Node { Node other; }                            // used to build a cycle
    static final List<Object> KEEP = new ArrayList<>();          // a static field: a GC root

    static Map<String, long[]> histogram() throws Exception {    // class name -> {instances, bytes}, like jcmd GC.class_histogram
        String txt = (String) ManagementFactory.getPlatformMBeanServer().invoke( // call the diagnostic command in-process
            new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram", // the MBean and the command
            new Object[]{null}, new String[]{String[].class.getName()}); // no extra arguments
        Map<String, long[]> m = new HashMap<>();                 // parsed result
        for (String line : txt.split("\n")) {                    // lines look like "  12:   100000   1600000  MemoryInside$P1"
            String[] p = line.trim().split("\\s+");              // num:, instances, bytes, class name
            if (p.length >= 4 && p[0].endsWith(":")) m.put(p[3], new long[]{Long.parseLong(p[1]), Long.parseLong(p[2])}); // keep it
        }
        return m;                                                // done
    }

    static void size(String label, String cls, IntFunction<Object> make) throws Exception { // measured shallow size of one object
        int n = 100_000;                                         // many instances smooth out noise
        Map<String, long[]> before = histogram();                // counts before
        Object[] hold = new Object[n];                           // keep them alive during the measurement
        for (int i = 0; i < n; i++) hold[i] = make.apply(i);     // create n objects
        Map<String, long[]> after = histogram();                 // counts after
        long[] b = before.getOrDefault(cls, new long[2]), a = after.get(cls); // the class's two rows
        System.out.printf("   %-28s %3d bytes%n", label, (a[1] - b[1]) / (a[0] - b[0])); // bytes per new instance
        KEEP.add(hold); KEEP.remove(hold);                       // touch hold so it stays live until here
    }

    public static void main(String[] args) throws Exception {  // the program starts here; reflection and MBean calls may throw
        System.out.println("1. memory areas of this JVM:");      // section 3
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) { // every pool
            long max = p.getUsage().getMax();                    // -1 means "no limit"
            System.out.printf("   %-6s %-32s max %s%n", p.getType() == MemoryType.HEAP ? "heap" : "native", p.getName(), max < 0 ? "unlimited" : (max >> 20) + " MB"); // one line each
        }
        System.out.print("   collectors:");                      // section 6
        for (GarbageCollectorMXBean g : ManagementFactory.getGarbageCollectorMXBeans()) System.out.print(" [" + g.getName() + "]"); // G1's beans
        System.out.println();                                    // end of line

        System.out.println("2. measured shallow sizes (class histogram, 100,000 instances each):"); // section 4
        size("new Object()", "java.lang.Object", i -> new Object());            // 16
        size("class P1 { int x; }", "MemoryInside$P1", i -> new P1());          // 16
        size("class P2 { int x, y; }", "MemoryInside$P2", i -> new P2());       // 24
        size("class PL { long x; }", "MemoryInside$PL", i -> new PL());         // 24
        size("class PLI { long x; int y; }", "MemoryInside$PLI", i -> new PLI()); // 24
        size("Integer (outside the cache)", "java.lang.Integer", i -> Integer.valueOf(1000 + i)); // 16
        size("Long", "java.lang.Long", i -> Long.valueOf(1000L + i));           // 24
        size("String", "java.lang.String", i -> new String("hello"));           // 24 (+ the shared byte[])

        System.out.println("3. young GCs: allocate 300,000 short-lived 1,000-byte arrays in a 64 MB heap"); // section 5
        GarbageCollectorMXBean young = ManagementFactory.getGarbageCollectorMXBeans().get(0); // "G1 Young Generation"
        long gcBefore = young.getCollectionCount();              // young GCs so far
        long sink = 0;                                           // stops the JIT from removing the loop
        for (int i = 0; i < 300_000; i++) { byte[] tmp = new byte[1000]; sink += tmp.length; } // about 286 MB, each array dead at once
        System.out.println("   young GCs during the loop: " + (young.getCollectionCount() - gcBefore) + " (allocated " + (sink >> 20) + " MB, never ran out)"); // garbage is cheap

        System.out.println("4. reachability (section 5) and reference types (section 7):"); // GC behaviour
        Node a = new Node(), b = new Node();                     // two objects...
        a.other = b; b.other = a;                                // ...pointing at each other: a cycle
        WeakReference<Node> watchCycle = new WeakReference<>(a); // lets us see when a is collected
        a = null; b = null;                                      // no root reaches the cycle any more
        WeakReference<byte[]> weak = new WeakReference<>(new byte[1024]); // only weakly reachable
        SoftReference<byte[]> soft = new SoftReference<>(new byte[1024]); // only softly reachable
        byte[] strong = new byte[1024];                          // strongly reachable from this frame
        System.gc();                                             // a request; G1 does a full GC here
        System.out.println("   cycle collected: " + (watchCycle.get() == null) + ", weak cleared: " + (weak.get() == null) + ", soft cleared: " + (soft.get() == null) + ", strong kept: " + (strong.length == 1024)); // true true false true

        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage(); // heap numbers right now
        System.out.println("5. heap now: used " + (heap.getUsed() >> 20) + " MB, committed " + (heap.getCommitted() >> 20) + " MB, max " + (heap.getMax() >> 20) + " MB"); // the -Xmx64m limit
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. memory areas of this JVM:
   native CodeHeap 'non-nmethods'          max 5 MB
   native Metaspace                        max unlimited
   native CodeHeap 'profiled nmethods'     max 117 MB
   native Compressed Class Space           max 1024 MB
   heap   G1 Eden Space                    max unlimited
   heap   G1 Old Gen                       max 64 MB
   heap   G1 Survivor Space                max unlimited
   native CodeHeap 'non-profiled nmethods' max 117 MB
   collectors: [G1 Young Generation] [G1 Concurrent GC] [G1 Old Generation]
2. measured shallow sizes (class histogram, 100,000 instances each):
   new Object()                  16 bytes
   class P1 { int x; }           16 bytes
   class P2 { int x, y; }        24 bytes
   class PL { long x; }          24 bytes
   class PLI { long x; int y; }  24 bytes
   Integer (outside the cache)   16 bytes
   Long                          24 bytes
   String                        24 bytes
3. young GCs: allocate 300,000 short-lived 1,000-byte arrays in a 64 MB heap
   young GCs during the loop: 10 (allocated 286 MB, never ran out)
4. reachability (section 5) and reference types (section 7):
   cycle collected: true, weak cleared: true, soft cleared: false, strong kept: true
5. heap now: used 2 MB, committed 14 MB, max 64 MB
```

What the output shows:
- **Part 1:** G1 names its heap pools *Eden Space*, *Survivor Space* and *Old Gen*; Metaspace has no limit by default ("unlimited"), while *Compressed Class Space* is capped at 1 GB. The code cache is split into three segments. The collectors appear as two beans (young and old), plus one for concurrent GC work.
- **Part 2:** the sizes match the table in section 4 exactly, including `PLI` being no bigger than `PL`.
- **Part 3:** 286 MB of garbage went through a 64 MB heap with only 10 cheap young GCs. Dead objects cost nothing to collect.
- **Part 4:** the unreachable cycle was collected (Java doesn't count references), the weak reference was cleared, and the soft one survived because memory wasn't tight.

The second program makes things fail on purpose:

```java
// JVMFLAGS: -Xmx32m
import java.util.*;                                              // List, ArrayList
import java.util.concurrent.*;                                   // ExecutorService, Executors

public class FailuresInside {  // makes each kind of memory failure really happen
    static int depth = 0;                                        // how deep the recursion got
    static void down() { depth++; down(); }                      // unbounded recursion
    static final ThreadLocal<String> USER = new ThreadLocal<>(); // per-thread "current user"

    public static void main(String[] args) throws Exception {  // the program starts here; reflection and MBean calls may throw
        try { down(); }                                          // fills this thread's stack
        catch (StackOverflowError e) { System.out.println("1. StackOverflowError on main after " + depth + " frames"); } // default -Xss
        depth = 0;                                               // reset
        Thread big = new Thread(null, () -> { try { down(); } catch (StackOverflowError e) { } }, "big-stack", 64L << 20); // a 64 MB stack
        big.start(); big.join();                                 // run it
        System.out.println("   with a 64 MB stack: " + depth + " frames (deeper, but still not infinite)"); // more room, same bug

        List<byte[]> hoard = new ArrayList<>();                  // a "leak": everything stays reachable
        try { while (true) hoard.add(new byte[1 << 20]); }       // 1 MB at a time
        catch (OutOfMemoryError e) {                             // the heap is full of LIVE data
            int mb = hoard.size();                               // how much we held
            hoard = null;                                        // drop the leak so we can keep going
            System.out.println("2. " + e + " after holding " + mb + " MB (-Xmx32m)"); // the message after the colon matters
        }
        try { int[] huge = new int[Integer.MAX_VALUE]; System.out.println(huge.length); } // about 8 GB in one array
        catch (OutOfMemoryError e) { System.out.println("3. " + e); } // a different OOM message
        System.out.println("   still alive after both errors: " + (Runtime.getRuntime().freeMemory() > 0)); // the JVM survived

        ExecutorService pool = Executors.newFixedThreadPool(1);  // one pooled thread, reused for every request
        pool.submit(() -> USER.set("alice")).get();              // request 1 sets the user and forgets remove()
        String seen = pool.submit(() -> USER.get()).get();       // request 2 (anonymous) on the SAME thread
        System.out.println("4. request 2 sees user = " + seen + " (ThreadLocal leak)"); // alice!
        pool.submit(() -> { try { USER.set("bob"); } finally { USER.remove(); } }).get(); // the right way
        System.out.println("   after set + remove(): " + pool.submit(() -> USER.get()).get()); // null
        pool.shutdown();                                         // let the JVM exit
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. StackOverflowError on main after 21405 frames
   with a 64 MB stack: 4187788 frames (deeper, but still not infinite)
2. java.lang.OutOfMemoryError: Java heap space after holding 15 MB (-Xmx32m)
3. java.lang.OutOfMemoryError: Requested array size exceeds VM limit
   still alive after both errors: true
4. request 2 sees user = alice (ThreadLocal leak)
   after set + remove(): null
```

What the output shows:
- **Part 1:** the default 1 MB stack held about 22,000 frames of this tiny method (the count changes with the JIT and with frame size: methods with more locals get fewer frames). A 64 MB stack gave far more depth, but the recursion still failed. A bigger `-Xss` doesn't fix unbounded recursion.
- **Part 2:** the heap filled up with **reachable** data, so GC couldn't help: `Java heap space`. Only 15 arrays of 1 MB fit in a 32 MB heap because each one is **humongous**: with 1 MB G1 regions, a 1 MB array plus its 16-byte header needs two regions, so half the space is wasted (section 5's corner). Catching it worked here only because we could drop the whole hoard. In a real server you'd dump and restart.
- **Part 3:** asking for one impossible array gives a **different** message (`Requested array size exceeds VM limit`): the JVM refused before trying.
- **Part 4:** the pooled thread kept alice's value for the next request: a memory leak and a data leak in one line. `finally { USER.remove(); }` fixes both.

## 12. Cost summary
> **In one line:** the numbers worth remembering about memory and GC, so you can estimate before you measure.
>
> **Picture:** a price list on the wall: you don't need to ask the cost of every item when the common ones are printed.

| Thing | Cost (64-bit HotSpot, compressed references) |
|---|---|
| allocating a small object (`new` in a TLAB) | a few nanoseconds (a pointer bump) |
| empty object / `Integer` / `Long` / `String` (without its array) | 16 / 16 / 24 / 24 bytes |
| a reference | 4 bytes (8 above about 32 GB of heap) |
| array header | 16 bytes; `int[n]` = 16 + 4n rounded to 8 |
| `HashMap` entry | 32 bytes for the node + key + value + 4 in the table |
| young GC | proportional to **live** young objects; usually 1 to 50 ms |
| full GC (Serial/Parallel/G1 fallback) | proportional to the live heap: about 0.5 to 1 s per GB is a rough guide |
| ZGC pause | under 1 ms, independent of heap size |
| one platform thread | about 1 MB of reserved stack (`-Xss`) plus OS structures |
| JVM process RAM | about `-Xmx` + 0.3 to 1 GB (metaspace, code cache, stacks, GC data, direct buffers) |
| heap dump | file ≈ used heap; seconds to minutes of pause while writing |

## 13. Common mistakes
> **In one line:** the memory and GC mistakes seen again and again in production and in interview answers.
>
> **Picture:** the "wet floor" signs of the warehouse: each marks a spot where someone already slipped.

1. **Saying "primitives live on the stack":** only **local** primitives do; fields live inside their object on the heap.
2. **Saying Java GC uses reference counting:** it uses **reachability** from roots, so cycles are collected.
3. **Calling `System.gc()`** to "free memory": it triggers a full GC (a long pause) and doesn't fix leaks.
4. **Raising `-Xmx` to fix a leak:** it just delays the crash and makes the heap dump bigger.
5. **Setting `-Xmx` equal to the container limit:** the non-heap memory pushes the process over and Linux kills it (exit 137) with no Java error.
6. **Static maps used as caches without eviction:** the most common Java leak. Use a bounded cache.
7. **`ThreadLocal.set` without `remove()` in pooled threads:** a leak and a data leak between users.
8. **Ignoring the message after `OutOfMemoryError:`:** heap, Metaspace, native thread and direct memory have different causes and fixes.
9. **Catching `OutOfMemoryError` and carrying on:** the application may be in a broken state. Dump, log and restart.
10. **Running without GC logs or `HeapDumpOnOutOfMemoryError`:** after the crash there's nothing to analyse.
11. **Taking a single thread dump:** one snapshot can't tell stuck from busy. Take three, 5 to 10 seconds apart.
12. **Confusing shallow and retained size** in MAT: a small `HashMap` object can retain gigabytes.
13. **Finalizers for cleanup:** slow, unpredictable, deprecated. Use try-with-resources or `Cleaner`.
14. **Copying old JVM flags forever** (`-XX:MaxPermSize`, `-XX:+UseConcMarkSweepGC`, removed in Java 14): they are ignored or stop the JVM from starting.
15. **Hot redeploying the same WAR dozens of times** on WildFly or Tomcat and being surprised by `Metaspace` errors.

## 14. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you size, tune or debug a JVM, or review code that holds objects for a long time.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Heap size** | `-Xms`/`-Xmx` set explicitly, with room left for non-heap memory | `-Xms2g -Xmx2g` on a 3 GB container |
| **Collector** | Which one is really running (first line of the GC log)? | `Using G1` vs `Using Serial` in a small container |
| **Diagnostics on** | GC log with wall-clock time, heap dump on OOM, a dump path with free disk | `-Xlog:gc*:file=...`, `-XX:HeapDumpPath` |
| **Growing structures** | Every long-lived collection has a bound or an eviction rule | Caffeine `maximumSize`, `removeEldestEntry` |
| **ThreadLocals** | Every `set` has a `remove()` in `finally` | request context, security context |
| **Listeners and threads** | Unregistered and stopped on shutdown or undeploy | `@PreDestroy`, `ServletContextListener` |
| **Resources** | try-with-resources for streams, connections, statements | Day 42 |
| **Recursion depth** | Can input make it unbounded or very deep? | an iterative version, or an explicit stack |
| **Large allocations** | Whole files, whole tables, huge arrays loaded at once? | stream them (Day 50), page through results |
| **OOM type** | Read the message after the colon before acting | `Metaspace` ≠ `Java heap space` |
| **Leak test** | Heap "used after GC" over hours under steady load | a flat floor is healthy |
| **Thread count** | Bounded pools; thread count stable under load | `unable to create native thread` |
| **Containers** | `MaxRAMPercentage`, or `-Xmx` at about 75 % of the limit | exit code 137 = the OS killed the process |

### More corners (checked in the runnable sections below)
- **An inner or anonymous class keeps the outer object only if it uses it.** Since JDK 18, javac leaves the hidden `this$0` field out when the class body never touches the outer object; a static nested class never has it (16b, trace 1).
- **A lambda that doesn't mention `this`, a field or an instance method captures nothing;** one that reads a field holds the whole outer object (16b, trace 1).
- **Small fields share an object's gaps.** `class Flags { boolean a, b, c; }` is 16 bytes, and a subclass's `byte` can sit in a gap left by its parent, so `Ch extends Pa` costs no extra bytes (16b, trace 2).
- **`PhantomReference.get()` returns null even while the object is alive;** you only learn about the object through the queue (16b, trace 3).
- **`WeakHashMap` keys that are string literals or small `Integer`s never go away,** and an entry whose value points back to its key stays for ever (16b, trace 3; 16c, check 5).
- **`System.gc()` does not clear a `SoftReference` while there is plenty of free heap;** soft references are cleared only under memory pressure (16b, trace 3).
- **A ThreadLocal value set in a pool thread is still there for the next task** on that thread until `remove()` is called (16b, trace 4).
- **`InheritableThreadLocal` copies the value only when a thread is created,** so pooled threads, made earlier, keep an old copy (16b, trace 4).
- **Stack depth is not a fixed number of calls.** Bigger frames (more locals) fit fewer times; a thread created with a bigger stack size goes deeper (16b, trace 5).
- **`new int[Integer.MAX_VALUE]` fails at once with "Requested array size exceeds VM limit",** even with a huge heap; an array bigger than `-Xmx` fails with "Java heap space". Either way the JVM keeps running (16b, trace 6).
- **With no `-Xmx`, the max heap is about 1/4 of RAM** (16b, trace 8).
- **`new HashMap<>()` has no table at all until the first `put`,** and then the table is a power of two that doubles once size passes 3/4 of it (16c, check 6).

## 15. Interview questions with answers
> **In one line:** the JVM memory questions interviewers ask most, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Stack vs heap?** Each thread has its own stack of frames holding local variables, parameters and return addresses; it's freed automatically when a method returns, and overflowing it gives `StackOverflowError`. The heap is shared by all threads and holds every object and array; the GC manages it, and running out gives `OutOfMemoryError: Java heap space`.
2. **What is Metaspace, and what happened to PermGen?** Metaspace (Java 8+) stores class metadata in native memory and grows by default without limit; PermGen was a fixed-size heap area for the same data, which caused `PermGen space` errors. Metaspace errors still happen with classloader leaks.
3. **How does the GC decide what is garbage?** Anything not reachable from GC roots (thread stacks, static fields, JNI references, active monitors) by following references. Unreachable cycles are garbage too.
4. **Explain generational GC.** Most objects die young, so new objects go into Eden; young GCs copy the few survivors into Survivor spaces and free Eden in one go; objects that survive several collections are promoted to the old generation, which is collected less often.
5. **What is a stop-the-world pause?** A phase where all application threads are paused so the GC can work safely. Modern collectors (G1, ZGC) shorten pauses by doing most of the work concurrently.
6. **G1 vs ZGC?** G1, the default, divides the heap into regions, aims for a pause target (200 ms by default), and collects the regions with the most garbage first. ZGC does marking and compaction concurrently, with sub-millisecond pauses even on huge heaps, at some cost in CPU and throughput.
7. **Can Java have memory leaks?** Yes: objects that are still referenced but no longer needed, such as growing static caches, ThreadLocals in pools, unregistered listeners, or classloaders pinned after redeploy.
8. **How would you find a memory leak?** Confirm it in GC logs or monitoring (the heap floor after GC keeps rising), take a heap dump (or two, some time apart), open it in Eclipse MAT, check the dominator tree and the leak suspects report, follow the path to GC roots of the biggest retainers, then fix the code that holds the references.
9. **Name some OutOfMemoryError types.** Java heap space, GC overhead limit exceeded, Metaspace, unable to create native thread, Direct buffer memory, Requested array size exceeds VM limit. Each points to a different memory area.
10. **Shallow vs retained size?** Shallow is the object's own bytes; retained is everything that would be freed if it were collected (the object plus whatever only it keeps alive).
11. **How big is an `Integer` vs an `int`?** An `int` is 4 bytes; an `Integer` object is 16 bytes (12-byte header + 4-byte value) plus a 4-byte reference to it.
12. **Strong, soft, weak, phantom references?** Strong keeps an object alive; soft is cleared only under memory pressure; weak is cleared at the next GC; phantom is used for post-mortem cleanup and always returns null from `get()`.
13. **What is in a thread dump, and when do you take one?** Every thread's name, state and stack, plus the locks held and awaited. Take several when the application hangs, is slow, or uses high CPU, to find blocked threads, deadlocks and hot code.
14. **Why should `-Xms` equal `-Xmx` on servers?** The heap never resizes (no growth pauses, predictable memory), and the whole heap is committed (promised by the OS) at start-up, so a box that can't give that much fails early instead of under load. Real RAM pages are still handed out lazily as the heap gets used, unless you also add `-XX:+AlwaysPreTouch`, which touches every page at start-up.

15. **Does an inner class always keep its outer object alive?** No. Since JDK 18, javac leaves the hidden `this$0` field out when the inner class never uses the outer object. One that does use it (or an anonymous class that reads an outer field) still holds it (16b, trace 1).
16. **When does a lambda keep the enclosing object alive?** Only when its body uses `this`, an instance field or an instance method. A lambda that uses only its parameters and locals captures nothing from the outer object (16b, trace 1).
17. **How big is `class Flags { boolean a, b, c; }` on a 64-bit JVM with compressed pointers?** 16 bytes: a 12-byte header plus 3 one-byte fields = 15, rounded up to 16 (16b, trace 2).
18. **How big is an `Object[5]`?** 16 bytes of header and length, plus 5 × 4-byte references = 36, rounded up to 40 (16b, trace 2; 16c, check 2).
19. **Why does `PhantomReference.get()` always return null?** So that nobody can bring the object back to life. You only learn it is gone when the reference shows up in its `ReferenceQueue` (16b, trace 3).
20. **Will `System.gc()` clear a `SoftReference`?** Not when there is plenty of free heap. Soft references are cleared when memory is short, and always before an `OutOfMemoryError` (16b, trace 3).
21. **Why can a `WeakHashMap` keyed by small `Integer`s never shrink?** `Integer.valueOf` caches -128 to 127, so those key objects are always strongly reachable from the cache (16b, trace 3; 16c, check 5).
22. **Does `InheritableThreadLocal` help in a thread pool?** Not really. The value is copied only when a thread is created, and pool threads were created earlier, so they keep whatever they inherited then (16b, trace 4).
23. **Why can two recursive methods overflow at different depths with the same `-Xss`?** Each frame's size depends on its locals and operands, and the JIT changes frame sizes too, so "how many calls fit" is not a fixed number (16b, trace 5).
24. **Which OutOfMemoryError can you get on a nearly empty heap?** `Requested array size exceeds VM limit` (an array near `Integer.MAX_VALUE` elements), or `Java heap space` for one single allocation bigger than `-Xmx` (16b, trace 6).
25. **What is the default max heap when no `-Xmx` is given?** About 1/4 of physical RAM (or of the container limit), set by `MaxRAMPercentage = 25` (16b, trace 8).
26. **How much memory does an empty `new HashMap<>()` use for its table?** None yet; the table is made on the first `put` with 16 slots, and it doubles when the size goes past 3/4 of the slots (16c, check 6).

## 16. Scenario-based questions
> **In one line:** real server situations where memory or GC causes trouble, and the answer you'd give in an interview.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A WildFly server becomes slower every day and crashes with `OutOfMemoryError: Java heap space` after about a week; a restart "fixes" it.** That's the classic leak pattern. Check `gc.log`: the heap after each GC rises day by day. Take a heap dump (or let `-XX:+HeapDumpOnOutOfMemoryError` write one), open it in MAT, look at the dominator tree: for example, a static `ConcurrentHashMap` of user sessions that are never removed. Add eviction or a TTL, and alert on the heap floor.
2. **After the 8th redeploy of the same WAR without restarting WildFly, deployment fails with `OutOfMemoryError: Metaspace`.** Each redeploy loads every class again in a new classloader, and something (a JDBC driver registered in `DriverManager`, a thread started by the app, a ThreadLocal) still references the old classloader, so it is never freed. In production, restart instead of redeploying; then find and fix the pinning reference (MAT: duplicate classes, path to GC roots of the old `ModuleClassLoader`).
3. **The application pauses for 3 to 4 seconds every few minutes, and transactions time out at the same moments.** Line up `server.log` and `gc.log`: the pauses are `Pause Full`. Causes: the old generation fills (a leak or a heap that's too small), humongous allocations, or an explicit `System.gc()` call (RMI's distributed GC once did this hourly). Fix the cause, then consider G1 tuning or ZGC.
4. **A Kubernetes pod restarts with `OOMKilled` (exit code 137), but there is no OutOfMemoryError in the logs and no heap dump.** The **process** exceeded the container limit: `-Xmx` was set equal to the limit, leaving no room for metaspace, threads and direct buffers. Set `-XX:MaxRAMPercentage=75` (or `-Xmx` at about 75 % of the limit) and check native memory with `-XX:NativeMemoryTracking=summary` plus `jcmd <pid> VM.native_memory`.
5. **CPU is at 100 % on one core and the application hardly responds.** Find the hot thread with `top -H -p <pid>`, take a few thread dumps, and match the thread id with `nid`. If the hot threads are GC threads, the heap is almost full (see the GC log); if it's an application thread, its top frames show the loop (often a regex, a busy-wait, or a corrupted `HashMap` under concurrent writes, Day 48).
6. **A report export throws `OutOfMemoryError: Java heap space` only for large customers.** It isn't a leak: the code loads all rows (and builds the whole file) in memory. Stream the rows with a JDBC fetch size, write the output incrementally (Day 50), or page through the data; raise `-Xmx` only if the working set really needs it.
7. **Logs show `unable to create native thread` during a traffic spike.** The heap is fine; the app creates a thread per request (or uses a `newCachedThreadPool`), and the OS or container process limit was reached. Count threads by name prefix in a thread dump, switch to bounded pools (Day 48) or virtual threads, and check `ulimit -u`.
8. **A developer adds `-Xmx16g` to "fix" frequent GCs on a 4 GB service.** Ask why GC is frequent: a high allocation rate (temporary objects in a hot loop) or a leak. A larger heap may hide a leak for longer and, with older collectors, make each full GC longer. Measure first (GC log, JFR allocation profiling), fix the cause, then size the heap to the live data set plus headroom.

9. **A heap dump shows thousands of `MyService$1` listener objects, each holding a whole `MyService` with its caches.** `$1` is an anonymous class, and it uses the outer object, so it keeps a hidden `this$0`. The event source still holds every listener. Unregister the listener in `close()`, or make it a static nested class that holds only what it needs (16b, trace 1).
10. **A cache built on `WeakHashMap<String, Report>` never shrinks, even after users log out.** The keys are string literals (or interned strings), which the class keeps alive, or each `Report` holds its own key. Use a bounded cache (Caffeine `maximumSize` / `expireAfterAccess`) instead of relying on weak keys (16b, trace 3).
11. **Users occasionally see another user's name on a page after a deploy that added a `ThreadLocal<User>`.** The filter calls `set` but never `remove`, so the next request on the same pool thread reads the old value. Put `remove()` in a `finally` block (16b, trace 4).
12. **A batch job dies with `OutOfMemoryError: Requested array size exceeds VM limit` on a machine with 64 GB of heap.** Something tries to make one array with about 2 billion elements (often a `StringBuilder` or `ByteArrayOutputStream` that keeps doubling). Stream the data in chunks instead of building one giant array (16b, trace 6).
13. **A service with no `-Xmx` uses 4 GB of heap on a 16 GB laptop but only 512 MB in a 2 GB container, and is slow there.** The default max heap is 1/4 of the memory the JVM sees. Set `-XX:MaxRAMPercentage=75` (or an explicit `-Xmx`) for containers (16b, trace 8).
14. **A recursive JSON walker works in tests but throws `StackOverflowError` on one deeply nested customer file.** Recursion depth follows the input. Rewrite it with an explicit stack (Problem 8), or run it on a dedicated thread created with a bigger stack size (16b, trace 5).

## 16b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small runs that make hidden references, object sizes, reference types, ThreadLocals, stack depth, OOM messages and GC counters visible on the real JVM.
>
> **Picture:** a science lab: instead of trusting the textbook, you do the experiment and look at the result.

Eight small runs that check this note's claims on the real JDK 21, with no extra flags. Trace 1 calls javac as a library in memory (no files written). Trace 2 measures sizes with the same class histogram that `jcmd GC.class_histogram` prints, called from inside the program. Every thread this program starts is joined or shut down, so it always ends. The output was the same in three runs on this box.

```java
import java.io.*;                                              // ByteArrayOutputStream
import java.lang.management.*;                                 // ManagementFactory, MXBeans
import java.lang.ref.*;                                        // Weak, Soft, Phantom references
import java.lang.reflect.*;                                    // Field
import java.net.URI;                                           // names for in-memory sources
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // a one-thread pool
import javax.management.*;                                     // ObjectName
import javax.tools.*;                                          // javac as a library

public class Day49Trace {                                      // eight small runs that check the note's claims
    static Map<String, byte[]> classes = new TreeMap<>();      // class files from the last in-memory compile
    static void compile(String src) {                          // compiles one source in memory
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); // javac
        JavaFileObject f = new SimpleJavaFileObject(URI.create("string:///Outer.java"), JavaFileObject.Kind.SOURCE) { @Override public CharSequence getCharContent(boolean b) { return src; } }; // source in memory
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(null, null, null)) { @Override public JavaFileObject getJavaFileForOutput(Location l, String n, JavaFileObject.Kind k, FileObject s) { // class files go to memory
            return new SimpleJavaFileObject(URI.create("mem:///" + n + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream() { @Override public void close() { classes.put(n, toByteArray()); } }; } }; } }; // keep the bytes
        if (!jc.getTask(null, fm, null, List.of("-proc:none"), null, List.of(f)).call()) throw new IllegalStateException("compile failed"); } // compile or stop
    static final ClassLoader MEM = new ClassLoader(Day49Trace.class.getClassLoader()) { @Override protected Class<?> findClass(String n) throws ClassNotFoundException { byte[] b = classes.get(n); if (b == null) throw new ClassNotFoundException(n); return defineClass(n, b, 0, b.length); } }; // loads the in-memory classes
    static String fields(String cls) throws Exception { List<String> out = new ArrayList<>(); for (Field fl : MEM.loadClass(cls).getDeclaredFields()) out.add(fl.getName()); return out.toString(); } // the fields javac generated
    static Map<String, long[]> histogram() throws Exception {  // class name -> {instances, bytes}, like jcmd GC.class_histogram
        String txt = (String) ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram", new Object[]{null}, new String[]{String[].class.getName()}); // in-process jcmd
        Map<String, long[]> m = new HashMap<>(); for (String line : txt.split("\n")) { String[] p = line.trim().split("\\s+"); if (p.length >= 4 && p[0].endsWith(":")) m.put(p[3], new long[]{Long.parseLong(p[1]), Long.parseLong(p[2])}); } return m; } // parse the rows
    static long size(String cls, java.util.function.IntFunction<Object> make) throws Exception { int n = 20_000; Map<String, long[]> b = histogram(); Object[] hold = new Object[n]; for (int i = 0; i < n; i++) hold[i] = make.apply(i); Map<String, long[]> a = histogram(); long[] x = b.getOrDefault(cls, new long[2]), y = a.get(cls); long r = (y[1] - x[1]) / (y[0] - x[0]); if (hold.length == 0) System.out.print(""); return r; } // bytes per new instance
    static class Pa { long a; byte b; }                        // parent: byte at 12, long at 16
    static class Ch extends Pa { byte c; }                     // child: c can go in the parent's gap at 13
    static class Flags { boolean a, b, c; }                    // three booleans: 1 byte each
    static int shallow(int n) { return n == 0 ? 0 : 1 + shallow(n - 1); } // small frames
    static int depthSmall = 0, depthBig = 0;                   // measured depths
    static void small() { depthSmall++; small(); }             // a tiny frame
    static void big() { long a = depthBig, b = a + 1, c = b + 1, d = c + 1, e = d + 1, f = e + 1, g = f + 1, h = g + 1; depthBig++; big(); if (a + b + c + d + e + f + g + h == 0) System.out.print(""); } // eight long locals per frame

    public static void main(String[] args) throws Exception {  // runs the traces in order
        System.out.println("== 1. which hidden references does javac 21 generate? (in-memory compile + reflection)"); // section 8 leak table
        compile("public class Outer { int v = 1; class UsesOuter { int f() { return v; } } class IgnoresOuter { int f() { return 2; } } static class Nested { } public Runnable noThis() { return () -> System.out.print(\"\"); } public Runnable usesThis() { return () -> System.out.print(v); } Object anon() { return new Object() { }; } Object anonUses() { return new Object() { int g() { return v; } }; } }"); // six kinds of inner code
        System.out.println("  inner class that uses the outer field: " + fields("Outer$UsesOuter")); // this$0
        System.out.println("  inner class that never uses it:        " + fields("Outer$IgnoresOuter")); // JDK 18+ may drop this$0
        System.out.println("  static nested class:                   " + fields("Outer$Nested")); // none
        System.out.println("  anonymous class that never uses it:     " + fields("Outer$1") + "; one that uses v: " + fields("Outer$2")); // [] vs [this$0]
        Object outer = MEM.loadClass("Outer").getConstructor().newInstance(); Runnable r1 = (Runnable) outer.getClass().getDeclaredMethod("noThis").invoke(outer), r2 = (Runnable) outer.getClass().getDeclaredMethod("usesThis").invoke(outer); // two lambdas
        System.out.println("  lambda without this: captured fields " + r1.getClass().getDeclaredFields().length + "; lambda using a field: captured fields " + r2.getClass().getDeclaredFields().length + " (it holds the Outer object)"); // 0 vs 1

        System.out.println("== 2. more measured shallow sizes (class histogram)"); // section 4
        System.out.println("  class Flags { boolean a, b, c; }: " + size("Day49Trace$Flags", i -> new Flags()) + " bytes (12 + 3 = 15 -> 16)"); // 16
        System.out.println("  class Pa { long a; byte b; }: " + size("Day49Trace$Pa", i -> new Pa()) + "; class Ch extends Pa { byte c; }: " + size("Day49Trace$Ch", i -> new Ch()) + " (the child's byte fits in the parent's gap)"); // 24 and 24
        System.out.println("  ArrayList: " + size("java.util.ArrayList", i -> new ArrayList<>()) + "; HashMap$Node: " + size("java.util.HashMap$Node", i -> { HashMap<Integer, Integer> m = new HashMap<>(); m.put(i, i); return m; }) + "; Boolean objects are shared (Boolean.valueOf), so new ones are rare"); // 24 and 32
        System.out.println("  Flags[0]: " + size("[LDay49Trace$Flags;", i -> new Flags[0]) + ", Flags[5]: " + size("[LDay49Trace$Flags;", i -> new Flags[5]) + " (16 + 5*4 = 36 -> 40), Pa[3]: " + size("[LDay49Trace$Pa;", i -> new Pa[3]) + " (16 + 12 = 28 -> 32)"); // arrays of our own types, so no other code adds noise

        System.out.println("== 3. reference types");             // section 7
        ReferenceQueue<Object> q = new ReferenceQueue<>(); Object victim = new Object(); PhantomReference<Object> ph = new PhantomReference<>(victim, q); // a phantom reference
        System.out.println("  PhantomReference.get() while the object is alive: " + ph.get()); // always null
        victim = null; System.gc(); Reference<?> got = q.remove(2_000); System.out.println("  after System.gc(): enqueued " + (got == ph) + ", and get() still " + ph.get()); // enqueued
        WeakHashMap<Object, String> whm = new WeakHashMap<>(); Object k1 = new Object(); whm.put(k1, "kept"); whm.put(new Object(), "dropped"); whm.put("literal", "pinned by the string pool"); whm.put(Integer.valueOf(100), "pinned by the Integer cache"); whm.put(Integer.valueOf(100_000), "dropped too"); // five entries
        Object selfKey = new Object(); Object[] valueRefersToKey = {selfKey}; WeakHashMap<Object, Object[]> loop = new WeakHashMap<>(); loop.put(selfKey, valueRefersToKey); selfKey = null; valueRefersToKey = null; // a value that points at its own key
        for (int i = 0; i < 3 && (whm.size() > 3 || !loop.isEmpty()); i++) { System.gc(); Thread.sleep(50); } // a few GCs
        System.out.println("  WeakHashMap after GC: " + new TreeSet<>(whm.values()) + "; entry whose value refers to its key still there: " + (loop.size() == 1) + (k1 != null ? "" : "")); // the leak in the corner
        SoftReference<byte[]> soft = new SoftReference<>(new byte[1 << 20]); System.gc(); System.out.println("  SoftReference after System.gc() with plenty of free heap: cleared " + (soft.get() == null)); // kept

        System.out.println("== 4. ThreadLocal in a pool, and its relatives"); // sections 7 and 8
        ThreadLocal<String> user = new ThreadLocal<>(); ExecutorService one = Executors.newSingleThreadExecutor(); one.submit(() -> user.set("alice")).get(); // forgets remove()
        System.out.println("  next task on the same pooled thread sees: " + one.submit(user::get).get() + "; main thread sees: " + user.get()); // alice / null
        one.submit(user::remove).get(); System.out.println("  after remove(): " + one.submit(user::get).get()); one.shutdown(); one.awaitTermination(2, TimeUnit.SECONDS); // null
        ThreadLocal<StringBuilder> buf = ThreadLocal.withInitial(StringBuilder::new); System.out.println("  withInitial gives each thread its own object: " + (buf.get() != CompletableFuture.supplyAsync(buf::get).get())); // different objects
        InheritableThreadLocal<String> tenant = new InheritableThreadLocal<>(); tenant.set("acme"); String[] childSaw = {null}; Thread child = new Thread(() -> childSaw[0] = tenant.get()); child.start(); child.join(); // copied at creation
        System.out.println("  InheritableThreadLocal: a new child thread sees '" + childSaw[0] + "' (copied when the thread is created, so pooled threads keep the old copy)"); // acme

        System.out.println("== 5. stack depth depends on frame size"); // section 9 corner
        try { small(); } catch (StackOverflowError e) { } try { big(); } catch (StackOverflowError e) { } // fill the stack twice
        System.out.println("  frames with no locals vs eight long locals: the big frames fit fewer times: " + (depthBig < depthSmall) + " (exact counts change with the JIT)"); // true
        int[] inThread = {0}; Thread t = new Thread(null, () -> inThread[0] = shallow(200_000), "deep", 256L << 20); t.start(); t.join(); System.out.println("  shallow(200,000) on a thread with a 256 MB stack: " + inThread[0]); // fine

        System.out.println("== 6. OutOfMemoryError messages that need no full heap"); // section 9
        try { int[] a = new int[Integer.MAX_VALUE]; System.out.println(a.length); } catch (OutOfMemoryError e) { System.out.println("  new int[Integer.MAX_VALUE]: " + e.getMessage()); } // over the VM limit
        try { long[] a = new long[Integer.MAX_VALUE - 8]; System.out.println(a.length); } catch (OutOfMemoryError e) { System.out.println("  new long[Integer.MAX_VALUE - 8] (16 GB, more than -Xmx): " + e.getMessage()); } // bigger than the heap
        System.out.println("  still running: true");               // the JVM survived both

        System.out.println("== 7. which GC bean counts what");      // sections 5 and 6
        List<GarbageCollectorMXBean> gcs = ManagementFactory.getGarbageCollectorMXBeans(); long y0 = gcs.get(0).getCollectionCount(), o0 = gcs.get(2).getCollectionCount(); // young and old beans
        long sink = 0; for (int i = 0; i < 2_000_000; i++) { byte[] tmp = new byte[256]; sink += tmp.length; } long y1 = gcs.get(0).getCollectionCount(), o1 = gcs.get(2).getCollectionCount(); // churn
        System.gc(); long o2 = gcs.get(2).getCollectionCount(); // an explicit full GC
        System.out.println("  " + gcs.get(0).getName() + " counted the churn: " + (y1 > y0) + " (" + (sink >> 20) + " MB allocated); " + gcs.get(2).getName() + " during the churn: +" + (o1 - o0) + ", after System.gc(): +" + (o2 - o1)); // young yes, full via System.gc

        System.out.println("== 8. default sizes on this box (no -Xmx given)"); // section 6 corner
        long ram = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize(); long max = Runtime.getRuntime().maxMemory(); // RAM and max heap
        System.out.printf("  max heap / RAM = %.2f (about 1/4); collector %s; CPUs %d%n", (double) max / ram, gcs.get(0).getName().startsWith("G1") ? "G1" : gcs.get(0).getName(), Runtime.getRuntime().availableProcessors()); // 0.25
        System.out.println("  compressed class space max: " + (ManagementFactory.getMemoryPoolMXBeans().stream().filter(p -> p.getName().equals("Compressed Class Space")).findFirst().get().getUsage().getMax() >> 20) + " MB; Metaspace max: " + (ManagementFactory.getMemoryPoolMXBeans().stream().filter(p -> p.getName().equals("Metaspace")).findFirst().get().getUsage().getMax() < 0 ? "unlimited" : "limited")); // 1024 and unlimited
    }
}
```
```text
== 1. which hidden references does javac 21 generate? (in-memory compile + reflection)
  inner class that uses the outer field: [this$0]
  inner class that never uses it:        []
  static nested class:                   []
  anonymous class that never uses it:     []; one that uses v: [this$0]
  lambda without this: captured fields 0; lambda using a field: captured fields 1 (it holds the Outer object)
== 2. more measured shallow sizes (class histogram)
  class Flags { boolean a, b, c; }: 16 bytes (12 + 3 = 15 -> 16)
  class Pa { long a; byte b; }: 24; class Ch extends Pa { byte c; }: 24 (the child's byte fits in the parent's gap)
  ArrayList: 24; HashMap$Node: 32; Boolean objects are shared (Boolean.valueOf), so new ones are rare
  Flags[0]: 16, Flags[5]: 40 (16 + 5*4 = 36 -> 40), Pa[3]: 32 (16 + 12 = 28 -> 32)
== 3. reference types
  PhantomReference.get() while the object is alive: null
  after System.gc(): enqueued true, and get() still null
  WeakHashMap after GC: [kept, pinned by the Integer cache, pinned by the string pool]; entry whose value refers to its key still there: true
  SoftReference after System.gc() with plenty of free heap: cleared false
== 4. ThreadLocal in a pool, and its relatives
  next task on the same pooled thread sees: alice; main thread sees: null
  after remove(): null
  withInitial gives each thread its own object: true
  InheritableThreadLocal: a new child thread sees 'acme' (copied when the thread is created, so pooled threads keep the old copy)
== 5. stack depth depends on frame size
  frames with no locals vs eight long locals: the big frames fit fewer times: true (exact counts change with the JIT)
  shallow(200,000) on a thread with a 256 MB stack: 200000
== 6. OutOfMemoryError messages that need no full heap
  new int[Integer.MAX_VALUE]: Requested array size exceeds VM limit
  new long[Integer.MAX_VALUE - 8] (16 GB, more than -Xmx): Java heap space
  still running: true
== 7. which GC bean counts what
  G1 Young Generation counted the churn: true (488 MB allocated); G1 Old Generation during the churn: +0, after System.gc(): +1
== 8. default sizes on this box (no -Xmx given)
  max heap / RAM = 0.25 (about 1/4); collector G1; CPUs 8
  compressed class space max: 1024 MB; Metaspace max: unlimited
```
**What to notice:**
- Trace 1: only the inner and anonymous classes that **use** `v` have a `this$0` field; JDK 18+ javac drops it from the ones that don't. The lambda that reads `v` captured 1 field (the `Outer` object); the one that doesn't captured nothing.
- Trace 2: three booleans fit in 16 bytes; the child's `byte` went into the gap the parent left, so `Ch` is still 24 bytes. Reference arrays are `align8(16 + 4 × length)`.
- Trace 3: the phantom reference was queued after `System.gc()`, and `get()` was null both before and after. In the `WeakHashMap`, only the entries whose keys were still held survived: our `k1`, the string literal and the cached `Integer` 100. `Integer` 100,000 and the new `Object` went away, and the entry whose value pointed at its own key stayed. The soft reference was not cleared with plenty of free heap.
- Trace 4: the forgotten `remove()` showed `alice` to the next task; the child thread got a copy of `acme` when it was created.
- Trace 5: frames with eight `long` locals overflowed sooner; a thread created with a 256 MB stack went 200,000 calls deep without trouble.
- Trace 6: both errors came from one allocation each, with the heap almost empty, and the program carried on.
- Trace 7: the young collector counted the 488 MB of short-lived arrays; the old (full) collector counted nothing until `System.gc()` asked for one.
- Trace 8: on this box (15 GB RAM, 8 CPUs), the default max heap is 0.25 of RAM and the collector is G1; the compressed class space is capped at 1 GB, while Metaspace has no cap unless you set `-XX:MaxMetaspaceSize`.

## 16c. Built-ins rebuilt in plain code, checked 500 times each
> **In one line:** six memory rules written as simple Java and compared with the real JVM on 500 random cases each.
>
> **Picture:** taking a clock apart and rebuilding it with your own hands: if it ticks the same, you understood it.

Sections 4, 5, 7 and 8 described what the JVM does inside. Here are six of those rules written as plain code and compared with the real JVM on 500 random cases each: random classes with 0 to 8 fields of every type, reference arrays of length 0 to 299, object graphs with cycles, ThreadLocal use across three pool threads and `main`, WeakHashMap keys of five kinds, and HashMaps with and without an initial capacity. Sizes are measured with the class histogram, so nothing is guessed.

```java
import java.io.*;                                              // ByteArrayOutputStream
import java.lang.management.*;                                 // ManagementFactory
import java.lang.ref.*;                                        // WeakReference
import java.net.URI;                                           // in-memory source names
import java.util.*;                                            // collections
import java.util.concurrent.*;                                 // executors
import javax.management.*;                                     // ObjectName
import javax.tools.*;                                          // javac as a library

public class Day49Builtins {                                   // six simple models checked 500 times each against the real JVM
    static Map<String, byte[]> classes = new HashMap<>();      // compiled class files
    static void compile(String name, String src) {             // compiles one source file in memory
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); // javac
        JavaFileObject f = new SimpleJavaFileObject(URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) { @Override public CharSequence getCharContent(boolean b) { return src; } }; // source in memory
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(null, null, null)) { @Override public JavaFileObject getJavaFileForOutput(Location l, String n, JavaFileObject.Kind k, FileObject s) { // output to memory
            return new SimpleJavaFileObject(URI.create("mem:///" + n + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream() { @Override public void close() { classes.put(n, toByteArray()); } }; } }; } }; // keep bytes
        if (!jc.getTask(null, fm, null, List.of("-proc:none"), null, List.of(f)).call()) throw new IllegalStateException("compile failed"); } // compile or stop
    static final ClassLoader MEM = new ClassLoader(Day49Builtins.class.getClassLoader()) { @Override protected Class<?> findClass(String n) throws ClassNotFoundException { byte[] b = classes.get(n); if (b == null) throw new ClassNotFoundException(n); return defineClass(n, b, 0, b.length); } }; // loader for them
    static Map<String, long[]> histogram() throws Exception {  // class -> {instances, bytes} of live objects
        String txt = (String) ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram", new Object[]{null}, new String[]{String[].class.getName()}); // jcmd GC.class_histogram, in process
        Map<String, long[]> m = new HashMap<>(); for (String line : txt.split("\n")) { String[] p = line.trim().split("\\s+"); if (p.length >= 4 && p[0].endsWith(":")) m.put(p[3], new long[]{Long.parseLong(p[1]), Long.parseLong(p[2])}); } return m; } // parse rows
    static long align8(long x) { return (x + 7) / 8 * 8; }      // round up to a multiple of 8
    static final String[] TYPES = {"long", "double", "int", "float", "short", "char", "byte", "boolean", "Object"}; // field types
    static final int[] BYTES = {8, 8, 4, 4, 2, 2, 1, 1, 4};    // their sizes (references are 4 bytes with compressed oops)
    static long modelObject(int[] sizes) {                     // simple layout model: 12-byte header, big fields at 8-aligned offsets, small ones fill the gap at 12
        long big = 0, small = 0; for (int s : sizes) if (s == 8) big++; else small += s; // count 8-byte fields and the rest
        if (big == 0) return align8(12 + small);               // no 8-byte fields: just add up
        long fill = Math.min(4, small);                        // up to 4 small bytes go into the gap at 12..15
        return align8(16 + 8 * big + (small - fill)); }        // the rest follow the longs

    static long[] rows(String... names) throws Exception { Map<String, long[]> h = histogram(); long[] out = new long[names.length * 2]; for (int i = 0; i < names.length; i++) { long[] r = h.getOrDefault(names[i], new long[2]); out[2 * i] = r[0]; out[2 * i + 1] = r[1]; } return out; } // only the rows we need, so the big map is garbage
    static class Node { Node[] out = new Node[3]; }           // a graph node with up to 3 arrows
    static class MyThreadLocal<T> {                            // ThreadLocal rebuilt: one map entry per thread
        final Map<Thread, T> values = new ConcurrentHashMap<>(); final java.util.function.Supplier<T> init; // per-thread values and the initial value
        MyThreadLocal(java.util.function.Supplier<T> init) { this.init = init; } // remember the supplier
        T get() { Thread t = Thread.currentThread(); if (!values.containsKey(t)) { T v = init.get(); if (v != null) values.put(t, v); return v; } return values.get(t); } // first get runs init
        void set(T v) { values.put(Thread.currentThread(), v); } // this thread only
        void remove() { values.remove(Thread.currentThread()); } } // next get runs init again
    static int modelCapacity(int initial, int puts) {          // HashMap table length after some distinct puts (0 = no table yet)
        int cap = 0; if (initial >= 0) { cap = 1; while (cap < initial) cap *= 2; } // tableSizeFor: next power of two (0 -> 1)
        int table = 0, size = 0; for (int i = 0; i < puts; i++) { if (table == 0) table = initial >= 0 ? cap : 16; size++; if (size > (int) (table * 0.75)) table *= 2; } // lazy table, double when over 3/4
        return table; }                                        // 0 means no table yet
    static int pass1 = 0, pass2 = 0, pass3 = 0, pass4 = 0, pass5 = 0, pass6 = 0; // pass counters
    public static void main(String[] args) throws Exception {  // runs all six checks
        Random rnd = new Random(49);                           // fixed seed: same cases each run
        StringBuilder src = new StringBuilder("public class Gen {\n"); int[][] fieldSizes = new int[500][]; // 500 generated classes
        for (int c = 0; c < 500; c++) { int n = rnd.nextInt(9); fieldSizes[c] = new int[n]; src.append("public static class C").append(c).append(" {"); for (int i = 0; i < n; i++) { int t = rnd.nextInt(TYPES.length); fieldSizes[c][i] = BYTES[t]; src.append(' ').append(TYPES[t]).append(" f").append(i).append(';'); } src.append(" }\n"); } // random fields
        src.append("}\n"); compile("Gen", src.toString());     // one compile for all 500
        Class<?>[] gen = new Class<?>[500]; for (int c = 0; c < 500; c++) gen[c] = MEM.loadClass("Gen$C" + c); // load them
        int per = 200; Object[][] hold = new Object[500][per]; Object[][] arrays = new Object[500][]; int[] arrLen = new int[500]; // instances and arrays to measure
        Map<String, long[]> before = histogram();              // baseline (generated classes have none yet)
        for (int c = 0; c < 500; c++) { for (int i = 0; i < per; i++) hold[c][i] = gen[c].getDeclaredConstructor().newInstance(); arrLen[c] = rnd.nextInt(300); arrays[c] = new Object[per]; for (int i = 0; i < per; i++) arrays[c][i] = java.lang.reflect.Array.newInstance(gen[c], arrLen[c]); } // make objects and arrays
        Map<String, long[]> after = histogram();               // live objects now
        for (int c = 0; c < 500; c++) { long[] row = after.get("Gen$C" + c); if (row != null && row[0] == per && row[1] / per == modelObject(fieldSizes[c])) pass1++; } // check 1: object size
        for (int c = 0; c < 500; c++) { long[] row = after.get("[LGen$C" + c + ";"); if (row != null && row[0] == per && row[1] / per == align8(16 + 4L * arrLen[c])) pass2++; } // check 2: array size
        if (hold.length + arrays.length + before.size() == 0) System.out.print(""); // keep everything alive until here
        System.out.println("check 1 object size = model(12-byte header, fields, gap fill, align 8): " + pass1 + "/500"); // result 1
        System.out.println("check 2 reference array size = align8(16 + 4*length): " + pass2 + "/500"); // result 2
        hold = null; arrays = null;                            // let them go

        // check 3: an object is collected exactly when no path leads to it from a root (weak references cleared after a full GC)
        List<Node> roots = new ArrayList<>(); List<List<WeakReference<Node>>> refs = new ArrayList<>(); List<boolean[]> expectAlive = new ArrayList<>(); // all 500 graphs at once
        for (int g = 0; g < 500; g++) { int n = 5 + rnd.nextInt(26); Node[] nodes = new Node[n]; for (int i = 0; i < n; i++) nodes[i] = new Node(); // make nodes
            int[][] edges = new int[n][3]; for (int i = 0; i < n; i++) for (int k = 0; k < 3; k++) { edges[i][k] = rnd.nextInt(4) == 0 ? rnd.nextInt(n) : -1; if (edges[i][k] >= 0) nodes[i].out[k] = nodes[edges[i][k]]; } // random arrows, cycles allowed
            boolean[] alive = new boolean[n]; Deque<Integer> stack = new ArrayDeque<>(); for (int i = 0; i < n; i++) if (rnd.nextInt(6) == 0) { roots.add(nodes[i]); alive[i] = true; stack.push(i); } // random roots
            while (!stack.isEmpty()) for (int nx : edges[stack.pop()]) if (nx >= 0 && !alive[nx]) { alive[nx] = true; stack.push(nx); } // the mark phase, by hand
            List<WeakReference<Node>> wr = new ArrayList<>(); for (Node x : nodes) wr.add(new WeakReference<>(x)); refs.add(wr); expectAlive.add(alive); } // watch every node
        System.gc(); System.gc();                              // full collections
        for (int g = 0; g < 500; g++) { boolean ok = true; for (int i = 0; i < refs.get(g).size(); i++) ok &= (refs.get(g).get(i).get() != null) == expectAlive.get(g)[i]; if (ok) pass3++; } // compare
        if (roots.size() < 0) System.out.print("");            // roots stay alive until here
        System.out.println("check 3 collected = not reachable from a root (cycles too): " + pass3 + "/500"); // result 3

        // check 4: ThreadLocal behaves like a map from thread to value
        ExecutorService[] workers = {Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor(), Executors.newSingleThreadExecutor()}; // three pooled threads
        for (int trial = 0; trial < 500; trial++) { int[] counter = {0}; boolean withInit = rnd.nextBoolean(); // fresh pair each trial
            ThreadLocal<Integer> real = withInit ? ThreadLocal.withInitial(() -> -1) : new ThreadLocal<>(); MyThreadLocal<Integer> mine = new MyThreadLocal<>(withInit ? () -> -1 : () -> null); // same starting rule
            boolean ok = true; for (int op = 0; op < 20; op++) { int w = rnd.nextInt(4), kind = rnd.nextInt(3), v = rnd.nextInt(100); // worker 3 = main thread
                Callable<Boolean> step = () -> { if (kind == 0) { real.set(v); mine.set(v); return true; } if (kind == 1) { real.remove(); mine.remove(); return true; } return Objects.equals(real.get(), mine.get()); }; // same op on both
                ok &= w == 3 ? step.call() : workers[w].submit(step).get(); counter[0]++; } // run on that thread
            if (ok) pass4++; }                                  // all gets agreed
        for (ExecutorService e : workers) { e.shutdown(); e.awaitTermination(5, TimeUnit.SECONDS); } // stop my pool threads
        System.out.println("check 4 ThreadLocal = per-thread map with optional initial value: " + pass4 + "/500"); // result 4

        // check 5: a WeakHashMap entry survives GC only if its key is strongly reachable some other way
        String[] literals = {"red", "green", "blue"}; List<Object> strong = new ArrayList<>(); List<WeakHashMap<Object, Object>> maps = new ArrayList<>(); List<Set<Integer>> expect = new ArrayList<>(); // 500 maps
        for (int m = 0; m < 500; m++) { WeakHashMap<Object, Object> map = new WeakHashMap<>(); Set<Integer> keep = new TreeSet<>(); // one trial
            for (int id = 0; id < 8; id++) { int kind = rnd.nextInt(5); Object key; boolean survives; // pick a key kind
                if (kind == 0) { key = new Object(); survives = rnd.nextBoolean(); if (survives) strong.add(key); } // plain object, maybe held
                else if (kind == 1) { key = literals[rnd.nextInt(3)]; survives = true; } // a string literal: the class keeps it alive
                else if (kind == 2) { int v = rnd.nextInt(400) - 200; key = Integer.valueOf(v); survives = v >= -128 && v <= 127; } // small Integers are cached
                else if (kind == 3) { key = new StringBuilder("sb" + id); survives = false; } // nobody holds it
                else { key = new Object(); survives = true; } // the value will point back at the key
                if (map.containsKey(key)) continue;            // same literal or Integer twice: skip
                map.put(key, kind == 4 ? new Object[]{key, id} : id); if (survives) keep.add(id); } // value is the id (or key + id)
            maps.add(map); expect.add(keep); }                 // remember the expectation
        System.gc(); System.gc();                              // full collections
        for (int m = 0; m < 500; m++) { Set<Integer> got = new TreeSet<>(); for (Object v : maps.get(m).values()) got.add(v instanceof Integer i ? i : (Integer) ((Object[]) v)[1]); // ids still in the map
            if (got.equals(expect.get(m))) pass5++; }          // compare with the rule
        if (strong.size() < 0) System.out.print("");           // strong keys stay alive until here
        System.out.println("check 5 WeakHashMap keeps only keys held elsewhere (literals, cached Integers, self-referencing values): " + pass5 + "/500"); // result 5

        // check 6: HashMap table length (lazy, powers of two, doubles past 3/4 full)
        int copies = 40;                                       // equal maps per case
        for (int t = 0; t < 500; t++) { int initial = rnd.nextBoolean() ? -1 : rnd.nextInt(1000), puts = rnd.nextInt(3) == 0 ? rnd.nextInt(14) : rnd.nextInt(2000); // a random case
            long[] prev = rows("[Ljava.util.HashMap$Node;", "java.util.HashMap$Node"); // baseline just before this case
            List<Map<Integer, Integer>> batch = new ArrayList<>(); for (int c = 0; c < copies; c++) { Map<Integer, Integer> hm = initial < 0 ? new HashMap<>() : new HashMap<>(initial); for (int i = 0; i < puts; i++) hm.put(i * 7919, i); batch.add(hm); } // 40 equal maps
            long[] now = rows("[Ljava.util.HashMap$Node;", "java.util.HashMap$Node"); int cap = modelCapacity(initial, puts); // measure and predict
            double tableBytes = (now[1] - prev[1]) / (double) copies, nodes = (now[2] - prev[2]) / (double) copies; long want = cap == 0 ? 0 : align8(16 + 4L * cap); // per map
            if (Math.abs(tableBytes - want) <= 2 + want * 0.02 && Math.abs(nodes - puts) <= 1) pass6++; // small noise from the JDK's own maps
            if (batch.size() < 0) System.out.print(""); }      // the batch stays alive until measured, then goes
        System.out.println("check 6 HashMap table = lazy power of two, doubling when size > 3/4 of it: " + pass6 + "/500"); // result 6
        System.out.println("all checks: " + (pass1 + pass2 + pass3 + pass4 + pass5 + pass6) + "/3000"); // total
    }
}
```
```text
check 1 object size = model(12-byte header, fields, gap fill, align 8): 500/500
check 2 reference array size = align8(16 + 4*length): 500/500
check 3 collected = not reachable from a root (cycles too): 500/500
check 4 ThreadLocal = per-thread map with optional initial value: 500/500
check 5 WeakHashMap keeps only keys held elsewhere (literals, cached Integers, self-referencing values): 500/500
check 6 HashMap table = lazy power of two, doubling when size > 3/4 of it: 500/500
all checks: 3000/3000
```
| Built-in | The plain code inside | Time | Extra space |
|---|---|---|---|
| object layout | 12-byte header; 8-byte fields at 8-aligned offsets; up to 4 bytes of small fields fill the gap at 12; round up to 8 | fixed when the class loads | the object itself |
| array layout | 16 bytes (header + length) + length × element size, rounded up to 8 | O(n) to zero the elements | that many bytes |
| GC marking | walk the arrows from every root with a stack; whatever is not ticked is freed, cycles included | O(live objects + arrows) | O(depth of the walk) |
| `ThreadLocal.get/set/remove` | a small map per thread (here: one map keyed by thread); the first `get` runs the initial-value supplier | O(1) expected | one entry per thread that used it |
| `WeakHashMap` | keys held through weak references; after GC, entries whose key was collected are dropped on the next call | O(1) expected per call, plus clean-up | O(entries) |
| `HashMap` table | no table until the first `put`; then 16 slots (or the next power of two above the initial capacity); doubles when size > 3/4 of slots | O(1) expected per put; O(n) for each doubling | `align8(16 + 4 × slots)` for the table + 32 bytes per entry |

**Worth remembering:** the HashMap table and the gap filling explain why "estimate memory" interview answers are about powers of two and rounding to 8, not just adding field sizes. A `HashMap` with 13 entries already has 32 slots.

## 17. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make memory and GC behaviour something you've seen, not just read about.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Run the two programs in section 11 with `-XX:+UseSerialGC`, `-XX:+UseParallelGC` and `-XX:+UseZGC`, and compare the pool names and the GC counts.
2. Write a program with a static `HashMap` that grows by 1,000 entries per second. Run it with `-Xmx64m -Xlog:gc`, watch the floor rise, take a heap dump with `jcmd <pid> GC.heap_dump`, and find the map in Eclipse MAT's dominator tree.
3. Take three thread dumps of a program where two threads deadlock (Day 48) and find the "Found one Java-level deadlock" section.
4. Convert a recursive DFS (Day 25) into an iterative one with an explicit stack, and show that the recursive version throws `StackOverflowError` on a 100,000-node path while the iterative one doesn't.
5. Build an LRU cache with `LinkedHashMap.removeEldestEntry` (Day 44) and show that memory stays flat under a million inserts.
6. The [Day 49 practice set](day-49-practice-problems.md): 10 problems that model object sizes, reachability, generations, retained sizes, GC logs, OOM types and thread dumps.

## 18. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Areas:** heap (objects, shared, `-Xmx`), stacks (frames, per thread, `-Xss`, StackOverflowError), metaspace (classes, native, unlimited by default), code cache, direct memory. Process RAM > `-Xmx`.
- **Layout:** 12-byte header + fields, padded to 8; arrays +4 length; `Integer` 16, `Long` 24, `String` 24 + its array; references 4 bytes below about 32 GB.
- **GC:** reachability from roots (cycles are collected); mark, sweep, compact/copy; Eden → Survivors → Old (age up to 15); young GCs cost only the live objects.
- **Collectors:** Serial (tiny), Parallel (throughput), G1 (default, regions, pause target, mixed GCs), ZGC (concurrent, sub-ms).
- **References:** strong, soft (cleared under pressure), weak (next GC), phantom (cleanup).
- **Leaks:** static collections, ThreadLocals in pools, listeners, classloaders on redeploy, unclosed resources. Sign: the heap floor rises.
- **OOM:** read the message: heap space, GC overhead, Metaspace, native thread, direct buffer, array size. Container exit 137 = killed by the OS.
- **Dumps:** GC log (pauses, before→after, causes), thread dump (states, locks, 3 snapshots), heap dump (MAT: dominator tree, retained size, path to GC roots).

---

**Next:** [Day 49 practice problems](day-49-practice-problems.md), then [Day 50: Java I/O and NIO](day-50-java-io-nio.md).
