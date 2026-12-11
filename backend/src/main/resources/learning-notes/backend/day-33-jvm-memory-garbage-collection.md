# Backend Day 33: JVM memory and garbage collection (heap, stacks, metaspace and what the JVM picks by default, what an object really costs measured on 1,000,000 elements, how collectors find garbage, Serial vs Parallel vs G1 vs ZGC on the same workload with pauses measured, a memory leak run to OutOfMemoryError with a heap dump, inspecting a live JVM with jcmd, soft/weak/phantom references and Cleaner, a ThreadLocal left behind in a pool, stack depth vs -Xss)

**Goal:**
- Understand **where a Java program's memory goes** (heap, thread stacks, metaspace, code cache) and **how the garbage collector frees it**, well enough to read a GC log, pick a collector and size a heap.
- Know **what objects cost** (why a `HashMap<Integer,Integer>` of a million entries is about 70 MB, not 8 MB) and how to **find a memory leak** in production.
- Be ready for the usual interview questions: "How does GC work?", "Young vs old generation?", "G1 or ZGC?", "How do you find a memory leak?", "Strong, soft, weak, phantom?", "What causes `OutOfMemoryError`?".

**How this was verified, honestly:**
- Everything below was run with JDK 21 (21.0.13.1) on 6 Dec 2026 on this machine (8 CPUs, about 16 GB RAM), nothing installed. JVM flags are part of each experiment, so every program starts **child JVMs** with the flags shown and reports what they print.
- **Timings and pauses vary** between runs and machines; I ran the timing programs several times and give the ranges I saw. Sizes per object were identical in every run. Statements about JVM internals I didn't measure (object header layout, collector algorithms, defaults in other versions) are from memory, marked "as I know it"; tuning flags not run here are marked "not run".
- Builds on [Day 21](day-21-docker-deploy.md) (container memory limits), [Day 26](day-26-performance-pools-virtual-threads.md) (threads and pools) and [Day 18](day-18-actuator-logging.md) (metrics).

---

## 1. Simple explanation
> **In one line:** the JVM gives every `new` object a place on the heap, and the garbage collector regularly finds the objects nothing can reach any more and reuses their space.
>
> **Picture:** a classroom where children leave toys everywhere; a helper walks around, keeps every toy someone is still holding (or is tied by string to a toy someone holds), and puts all the others back in the box.

- **Reachable = alive.** Start from the "roots" (local variables of running threads, static fields, and a few others); everything you can reach by following references is kept; everything else is garbage, however big.
- **Most objects die young.** Request-scoped objects live for milliseconds. Collectors exploit that by collecting a small "young" area often and the big "old" area rarely.
- **Collecting can pause your program.** Simple collectors stop all threads while they work ("stop the world"); modern ones (G1, ZGC) do most of the work while your threads keep running.
- **A memory leak in Java** is not forgotten `free()`: it's objects that are still **reachable** but never used again (a cache that never evicts, a listener never removed, a `ThreadLocal` never cleared).

## 2. Key definitions
> **In one line:** the words of JVM memory interviews.
>
> **Picture:** labels on the cupboards of the classroom.

| Term | Meaning |
|---|---|
| Heap | where objects live; size limits `-Xms` (initial) and `-Xmx` (max) |
| Thread stack | each thread's local variables and call frames; size `-Xss`; outside the heap |
| Metaspace | class metadata (outside the heap, grows as classes load) |
| Code cache | compiled machine code from the JIT |
| GC roots | starting points: thread stacks, static fields, JNI references, and others |
| Young generation (eden + survivors) | where new objects are allocated; collected often ("minor"/"young" GC) |
| Old generation (tenured) | objects that survived several young GCs; collected rarely ("major"/"full"/"mixed") |
| Stop-the-world (STW) pause | all application threads stopped at a **safepoint** while the GC works |
| Concurrent | GC work done while application threads run |
| Throughput | the share of time not spent in GC |
| Latency / pause time | how long each pause stops the application |
| Live set | the memory reachable at a moment; the heap must be comfortably bigger |
| Heap dump | a file with every object in the heap (`.hprof`) |
| Strong / soft / weak / phantom reference | normal reference / cleared when memory is short / cleared at the next GC / only tells you an object is gone |

## 3. Where memory lives and what the JVM picks
> **In one line:** with no flags the JVM sizes the heap at a quarter of RAM and picks G1 on a machine like this; flags change both.
>
> **Picture:** the size of the toy box and which helper you get depend on the size of the classroom.

```java
import java.lang.management.*; import java.util.*; import java.io.*;

// What heap size and which collector does the JVM pick, and what memory areas does it have?
// Each case runs in a child JVM with different flags (the flags are the experiment).
public class JvmDefaults {
    public static class Child {
        public static void main(String[] a) {
            long mb = 1024 * 1024;
            List<String> gcs = new ArrayList<>(); for (GarbageCollectorMXBean g : ManagementFactory.getGarbageCollectorMXBeans()) gcs.add(g.getName());
            System.out.printf("max heap %,d MB; collectors: %s%n", Runtime.getRuntime().maxMemory() / mb, String.join(" + ", gcs));
            if (a.length > 0) for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans())
                System.out.printf("      %-8s %s%n", p.getType() == MemoryType.HEAP ? "heap" : "non-heap", p.getName());
        }
    }
    static String child(String... flags) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java")));
        cmd.addAll(Arrays.asList(flags)); cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "JvmDefaults$Child"));
        if (flags.length > 0 && flags[flags.length - 1].equals("-Dpools")) cmd.add("pools");
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); return out.stripTrailing();
    }
    public static void main(String[] a) throws Exception {
        System.out.printf("this machine: %d CPUs, %,d MB RAM seen by the JVM%n", Runtime.getRuntime().availableProcessors(),
            ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize() / (1024 * 1024));
        String[][] cases = {
            {"no flags (the defaults)", "-Dpools"},
            {"-Xmx256m", "-Xmx256m"},
            {"-XX:MaxRAMPercentage=50", "-XX:MaxRAMPercentage=50"},
            {"-XX:+UseSerialGC", "-XX:+UseSerialGC", "-Dpools"},
            {"-XX:+UseParallelGC", "-XX:+UseParallelGC"},
            {"-XX:+UseZGC", "-XX:+UseZGC"},
            {"-XX:+UseZGC -XX:+ZGenerational", "-XX:+UseZGC", "-XX:+ZGenerational"},
            {"-XX:ActiveProcessorCount=1", "-XX:ActiveProcessorCount=1"}};
        for (String[] c : cases) System.out.printf("%-32s -> %s%n", c[0], child(Arrays.copyOfRange(c, 1, c.length)));
    }
}
```

Real output (JDK 21):

```text
this machine: 8 CPUs, 16,002 MB RAM seen by the JVM
no flags (the defaults)          -> max heap 4,002 MB; collectors: G1 Young Generation + G1 Concurrent GC + G1 Old Generation
      non-heap CodeHeap 'non-nmethods'
      non-heap Metaspace
      non-heap CodeHeap 'profiled nmethods'
      non-heap Compressed Class Space
      heap     G1 Eden Space
      heap     G1 Old Gen
      heap     G1 Survivor Space
      non-heap CodeHeap 'non-profiled nmethods'
-Xmx256m                         -> max heap 256 MB; collectors: G1 Young Generation + G1 Concurrent GC + G1 Old Generation
-XX:MaxRAMPercentage=50          -> max heap 8,004 MB; collectors: G1 Young Generation + G1 Concurrent GC + G1 Old Generation
-XX:+UseSerialGC                 -> max heap 3,868 MB; collectors: Copy + MarkSweepCompact
      non-heap CodeHeap 'non-nmethods'
      non-heap Metaspace
      heap     Tenured Gen
      non-heap CodeHeap 'profiled nmethods'
      heap     Eden Space
      heap     Survivor Space
      non-heap Compressed Class Space
      non-heap CodeHeap 'non-profiled nmethods'
-XX:+UseParallelGC               -> max heap 3,557 MB; collectors: PS MarkSweep + PS Scavenge
-XX:+UseZGC                      -> max heap 4,002 MB; collectors: ZGC Cycles + ZGC Pauses
-XX:+UseZGC -XX:+ZGenerational   -> max heap 4,002 MB; collectors: ZGC Minor Cycles + ZGC Minor Pauses + ZGC Major Cycles + ZGC Major Pauses
-XX:ActiveProcessorCount=1       -> max heap 3,868 MB; collectors: Copy + MarkSweepCompact
```

- **Default max heap: 4,002 MB = 25 % of the 16,002 MB this JVM saw** (`MaxRAMPercentage=25` by default). In a container the JVM reads the container's memory limit instead of the host's (as I know it, since JDK 10), so a 2 GB container gets a 512 MB heap unless you set `-XX:MaxRAMPercentage` or `-Xmx` (see [Day 21](day-21-docker-deploy.md)).
- **The collector is chosen by machine size:** G1 here, but with `-XX:ActiveProcessorCount=1` the JVM chose **Serial** (`Copy + MarkSweepCompact`) by itself. As I know it, the JVM falls back to Serial when it sees fewer than 2 CPUs or less than about 1.8 GB; small containers often get Serial without anyone noticing.
- **Memory pools:** G1 has Eden, Survivor and Old Gen on the heap; Metaspace, Compressed Class Space and three code-heap pools are outside it. Serial's pools are called Eden Space, Survivor Space and Tenured Gen.
- Serial and Parallel reported a smaller max heap (3,868 and 3,557 MB) for the same RAM; as I understand it, `Runtime.maxMemory()` leaves out one survivor space for those collectors, and Parallel sizes its generations differently.
- **ZGC in JDK 21** has two modes: the original (`ZGC Cycles`, `ZGC Pauses`) and **generational** with `-XX:+ZGenerational` (minor and major cycles), which as I know it became the default in a later release.

## 4. What an object really costs
> **In one line:** every object carries a 12-byte header and is rounded up to 8 bytes, every reference costs 4 bytes, so boxed values and node-based collections cost 5–18× the raw data.
>
> **Picture:** each toy comes in its own box with a label, and the box is bigger than the toy.

```java
import java.util.*; import java.io.*;

// How many bytes does one element really cost? Used heap (after a full GC) with 1,000,000 values minus used heap with 0,
// each measured in a fresh child JVM with the simple Serial collector (steadier numbers; a fixed start-up offset cancels out).
public class Footprint {
    static long used() { for (int i = 0; i < 3; i++) System.gc(); Runtime r = Runtime.getRuntime(); return r.totalMemory() - r.freeMemory(); }
    static Object keep;
    public static class Child {
        static Object build(int k, int n) {
            switch (k) {
                case 0: { int[] x = new int[n]; for (int i = 0; i < n; i++) x[i] = 1000 + i; return x; }
                case 1: { Integer[] x = new Integer[n]; for (int i = 0; i < n; i++) x[i] = 1000 + i; return x; }
                case 2: { List<Integer> x = new ArrayList<>(); for (int i = 0; i < n; i++) x.add(1000 + i); return x; }
                case 3: { List<Integer> x = new LinkedList<>(); for (int i = 0; i < n; i++) x.add(1000 + i); return x; }
                case 4: { Map<Integer, Integer> x = new HashMap<>(); for (int i = 0; i < n; i++) x.put(1000 + i, 1000 + i); return x; }
                case 5: { Set<Integer> x = new HashSet<>(); for (int i = 0; i < n; i++) x.add(1000 + i); return x; }
                default: { String[] x = new String[n]; for (int i = 0; i < n; i++) x[i] = "v" + (100000 + i); return x; }
            }
        }
        public static void main(String[] a) {                                  // one container per fresh JVM: nothing else is alive
            int k = Integer.parseInt(a[0]), n = Integer.parseInt(a[1]);
            keep = build(k, n); System.out.print(used());                       // used heap with the container alive
        }
    }
    static final String[] NAMES = {"int[]", "Integer[]", "ArrayList<Integer>", "LinkedList<Integer>", "HashMap<Integer,Integer>", "HashSet<Integer>", "String[] of 7-char strings"};
    static long child(int k, int n, String... flags) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java")));
        cmd.addAll(Arrays.asList(flags)); cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "Footprint$Child", "" + k, "" + n));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); return Long.parseLong(out.trim());
    }
    static double perElem(int k, String... extra) throws Exception {          // (heap with 1,000,000) - (heap with 0), two fresh JVMs
        List<String> f = new ArrayList<>(List.of("-XX:+UseSerialGC", "-Xmx1g", "-Xms1g")); f.addAll(Arrays.asList(extra)); String[] fl = f.toArray(new String[0]);
        return (child(k, 1_000_000, fl) - child(k, 0, fl)) / 1e6;
    }
    public static void main(String[] a) throws Exception {
        System.out.printf("%-28s %22s %22s%n", "1,000,000 values in", "compressed refs", "-XX:-UseCompressedOops");
        for (int k = 0; k < NAMES.length; k++)
            System.out.printf("%-28s %15.1f B/elem %15.1f B/elem%n", NAMES[k], perElem(k), perElem(k, "-XX:-UseCompressedOops"));
    }
}
```

Real output (JDK 21):

```text
1,000,000 values in                 compressed refs -XX:-UseCompressedOops
int[]                                    4.0 B/elem             4.0 B/elem
Integer[]                               20.0 B/elem            24.0 B/elem
ArrayList<Integer>                      20.9 B/elem            25.7 B/elem
LinkedList<Integer>                     40.0 B/elem            56.0 B/elem
HashMap<Integer,Integer>                72.4 B/elem            88.8 B/elem
HashSet<Integer>                        56.4 B/elem            72.8 B/elem
String[] of 7-char strings              52.1 B/elem            64.2 B/elem
```

How the numbers add up (the arithmetic matches exactly; the header and field sizes are as I know HotSpot's layout on 64-bit JVMs with default settings):
- **`int[]`: 4 bytes** per element: just the data.
- **`Integer[]`: 20 = 4** (a compressed reference) **+ 16** (an `Integer`: 12-byte header + 4-byte int). `ArrayList<Integer>` is the same plus spare capacity (it grows by 1.5×): 20.9.
- **`LinkedList<Integer>`: 40 = 24** (a node: header + 3 references) **+ 16** (the `Integer`).
- **`HashMap<Integer,Integer>`: 72.4 = 32** (a node: header, hash, key, value, next, rounded to 8) **+ 16 + 16** (key and value `Integer`s) **+ 8.4** (a table of 2,097,152 slots × 4 bytes, shared by 1,000,000 entries). `HashSet` reuses one shared dummy value: 56.4.
- **A 7-character string: 52 = 4** (the reference) **+ 24** (the `String` object) **+ 24** (its `byte[]`: a 16-byte header + 7 bytes, rounded to 24; Latin-1 text uses 1 byte per character).
- **Without compressed references** (`-XX:-UseCompressedOops`, as heaps above about 32 GB force), references take 8 bytes: `Integer[]` 24, `LinkedList` 56, `HashMap` 88.8. That's why a 31 GB heap can hold more than a 33 GB one, as the usual advice goes.
- **Rule of thumb:** for big data sets, primitive arrays (or primitive-collection libraries) beat boxed collections by 5×–18×.

**A measuring lesson:** my first version measured all seven containers one after another in one JVM and got nonsense (−1.7 bytes for `int[]`, 0.9 for `ArrayList`): objects from earlier cases were still reachable when I took the next "before" reading, and the very first reading carried a fixed offset. Measuring each container in a fresh JVM and subtracting a run with 0 elements fixed it. "Used heap" numbers are only meaningful after a full GC and with nothing else alive.

## 5. How collectors find garbage, and how they differ
> **In one line:** all collectors keep what's reachable from the roots; they differ in whether your threads stop while they do it.
>
> **Picture:** the helper can tidy while the children freeze (quick but everyone waits), or tidy around them while they keep playing (no waiting, more effort).

Steps every tracing collector does (as I know them):
1. **Mark:** start from the roots and mark every reachable object.
2. **Sweep or copy:** reclaim the unmarked space; young collections usually **copy** survivors to a survivor space or the old generation (which also compacts them).
3. **Compact:** move objects together so big allocations find room (otherwise the heap fragments).

| Collector | Flag | How it works (as I know it) | Good for |
|---|---|---|---|
| Serial | `-XX:+UseSerialGC` | one thread, everything stop-the-world | small heaps, 1 CPU, tools |
| Parallel | `-XX:+UseParallelGC` | many threads, everything stop-the-world | batch jobs: the best throughput |
| G1 (default) | `-XX:+UseG1GC` | heap split into regions (2 MB here); young collections stop the world; old regions marked concurrently and collected a few at a time ("mixed"); aims for a pause goal (`MaxGCPauseMillis`, 200 ms by default) | general servers |
| ZGC | `-XX:+UseZGC` | marking and moving done concurrently using coloured pointers and load barriers; pauses well under a millisecond | large heaps, latency-sensitive services |

The same workload (a 250 MB cache with random replacements plus about 2 GB of short-lived garbage, 1 GB heap) under each collector; pauses are read from `-Xlog:safepoint`, so they're measured the same way for all five:

```java
import java.lang.management.*; import java.util.*; import java.util.regex.*;

// The same allocation-heavy workload under five collectors, each in a child JVM with a 1 GB heap.
// Workload: a 250 MB "cache" whose entries are replaced at random (objects that live a while and get old),
// plus about 2 GB of short-lived garbage (the typical request-scoped objects). Pauses come from -Xlog:safepoint
// (every stop-the-world pause is a safepoint), so they are measured the same way for every collector.
public class GcCollectors {
    public static class Child {
        public static void main(String[] a) {
            long t0 = System.nanoTime(); Object[] cache = new Object[250_000]; Random r = new Random(33); long sum = 0;
            for (int i = 0; i < cache.length; i++) cache[i] = new byte[1000];
            for (int i = 0; i < 20_000_000; i++) {
                byte[] tmp = new byte[64 + (i & 127)]; sum += tmp.length;                 // dies at once
                if ((i & 31) == 0) cache[r.nextInt(cache.length)] = new byte[1000];       // replaces an old entry
            }
            System.out.printf("RESULT %d %d%n", (System.nanoTime() - t0) / 1_000_000, sum);
        }
    }
    public static void main(String[] a) throws Exception {
        String[][] cases = {{"Serial", "-XX:+UseSerialGC"}, {"Parallel", "-XX:+UseParallelGC"}, {"G1 (default)", "-XX:+UseG1GC"},
                            {"ZGC", "-XX:+UseZGC"}, {"ZGC generational", "-XX:+UseZGC", "-XX:+ZGenerational"}};
        Pattern total = Pattern.compile("Total: (\\d+) ns");
        System.out.printf("%-17s %9s %8s %12s %13s%n", "collector", "run (ms)", "pauses", "total pause", "longest pause");
        for (String[] c : cases) {
            java.nio.file.Path log = java.nio.file.Files.createTempFile("safepoints", ".log"); java.nio.file.Files.delete(log);   // the JVM creates it (an existing file would be rotated)
            List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xmx1g", "-Xms1g", "-Xlog:safepoint:file=" + log));
            cmd.addAll(Arrays.asList(c).subList(1, c.length)); cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "GcCollectors$Child"));
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            int n = 0; long sumNs = 0, maxNs = 0; String ms = "?";
            for (String line : new String(p.getInputStream().readAllBytes()).split("\n")) if (line.startsWith("RESULT")) ms = line.split(" ")[1];
            p.waitFor();
            for (String line : java.nio.file.Files.readAllLines(log)) {
                Matcher m = total.matcher(line);
                if (line.contains("Safepoint \"") && m.find()) { long ns = Long.parseLong(m.group(1)); n++; sumNs += ns; maxNs = Math.max(maxNs, ns); }
            }
            java.nio.file.Files.deleteIfExists(log);
            System.out.printf("%-17s %9s %8d %9.1f ms %10.2f ms%n", c[0], ms, n, sumNs / 1e6, maxNs / 1e6);
        }
        System.out.println("(times vary from run to run and machine to machine; compare the shape, not the digits)");
    }
}
```

Real output (JDK 21):

```text
collector          run (ms)   pauses  total pause longest pause
Serial                  735        3     489.5 ms     186.29 ms
Parallel                273        3      78.1 ms      34.37 ms
G1 (default)            485       12     292.8 ms      42.33 ms
ZGC                     316        9       0.9 ms       0.12 ms
ZGC generational        365       19       1.8 ms       0.14 ms
(times vary from run to run and machine to machine; compare the shape, not the digits)
```

What I saw across 8 runs (the pasted one is one of them):
- **Serial:** 3 pauses, the longest **136–194 ms**, about 380–550 ms of pause in total, the slowest run.
- **Parallel:** also 3 pauses, the longest **31–47 ms** (8 GC threads instead of 1), and the fastest run overall (273–325 ms): best **throughput**.
- **G1:** 12–13 shorter pauses, the longest **40–52 ms**, well inside its 200 ms goal; more total pause than Parallel on this small, allocation-heavy test.
- **ZGC (both modes):** 7–23 pauses, **all under half a millisecond** (the longest 0.11–0.40 ms), about 1–2 ms in total. The collecting still costs CPU, done by GC threads alongside your threads. As I know it, ZGC can also make threads wait if they allocate faster than it can free ("allocation stalls"), which this log doesn't count.
- **Pick by goal:** throughput → Parallel; balanced default → G1; strict tail latency or a very big heap → ZGC (generational in JDK 21+). Measure on your workload: these numbers are from one synthetic test.

## 6. Memory leaks and OutOfMemoryError: finding them
> **In one line:** a leak is reachable garbage; prove it with a heap dump or a class histogram, then find who holds it.
>
> **Picture:** toys tied by string to a child who left long ago: the helper can't put them away because they still look "held".

```java
import java.util.*; import java.nio.file.*;

// A classic leak: a "cache" that only grows. Three child JVMs, each with a 64 MB heap:
// 1. the leak runs until OutOfMemoryError and writes a heap dump; 2. a live leaking JVM is inspected with
// `jcmd <pid> GC.class_histogram` (what tools show you in production); 3. the same traffic with a bounded LRU cache.
public class LeakHunt {
    record Session(String id, byte[] data) {}                                    // about 1 KB per session
    static final Map<String, Session> CACHE = new HashMap<>();                   // never evicts: the bug
    static final int MAX = 10_000;
    static final Map<String, Session> LRU = new LinkedHashMap<>(16, 0.75f, true) {   // access order: the eldest is the least recently used
        @Override protected boolean removeEldestEntry(Map.Entry<String, Session> e) { return size() > MAX; } };

    public static class Leak { public static void main(String[] a) {
        for (int i = 0; ; i++) { CACHE.put("s" + i, new Session("s" + i, new byte[1024])); if (i % 5_000 == 0) System.out.println("requests " + i); } } }
    public static class LiveLeak { public static void main(String[] a) throws Exception {
        for (int i = 0; i < 30_000; i++) CACHE.put("s" + i, new Session("s" + i, new byte[1024]));
        System.out.println("READY"); System.out.flush(); Thread.sleep(60_000); } }
    public static class Bounded { public static void main(String[] a) {
        for (int i = 0; i < 1_000_000; i++) LRU.put("s" + i, new Session("s" + i, new byte[1024]));
        System.gc(); Runtime r = Runtime.getRuntime();
        System.out.printf("1,000,000 requests served; cache size %,d; heap used after GC about %d MB%n", LRU.size(), (r.totalMemory() - r.freeMemory()) >> 20); } }

    static Process start(String cls, String... flags) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xmx64m"));
        cmd.addAll(Arrays.asList(flags)); cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "LeakHunt$" + cls));
        return new ProcessBuilder(cmd).redirectErrorStream(true).start();
    }
    public static void main(String[] a) throws Exception {
        Path dir = Files.createTempDirectory("leak");
        Process p = start("Leak", "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + dir);
        String last = "", oom = "", dump = "";
        for (String l : new String(p.getInputStream().readAllBytes()).split("\n")) {
            if (l.startsWith("requests")) last = l; else if (l.contains("OutOfMemoryError") && oom.isEmpty()) oom = l.trim(); else if (l.startsWith("Dumping heap")) dump = "Dumping heap to <tmp>/" + l.substring(l.lastIndexOf('/') + 1).replaceAll("\\d+", "<pid>");
        }
        int code = p.waitFor();
        System.out.println("1. unbounded cache: last progress line \"" + last + "\", exit code " + code);
        System.out.println("   " + oom.replaceAll("thread \"main\" ", "thread main "));
        System.out.println("   " + dump);
        try (var files = Files.list(dir)) { for (Path f : files.toList()) { System.out.printf("   heap dump written: %d MB (about the size of the full heap)%n", Files.size(f) >> 20); Files.delete(f); } }
        Files.delete(dir);

        Process live = start("LiveLeak");
        var in = new java.io.BufferedReader(new java.io.InputStreamReader(live.getInputStream())); String l;
        while ((l = in.readLine()) != null && !l.equals("READY")) { }
        Process j = new ProcessBuilder("jcmd", "" + live.pid(), "GC.class_histogram").redirectErrorStream(true).start();
        List<String> rows = new String(j.getInputStream().readAllBytes()).lines().toList(); j.waitFor();
        live.destroy(); live.waitFor();
        System.out.println("2. jcmd <pid> GC.class_histogram on a live JVM holding 30,000 sessions (top rows):");
        int shown = 0;
        for (String r : rows) { if (r.trim().startsWith("num") || r.trim().startsWith("---")) { System.out.println("   " + r.trim()); continue; }
            if (r.trim().matches("\\d+:\\s+\\d+.*") && shown++ < 6) System.out.println("   " + r.trim().replaceAll("\\s+", " ")); }

        Process b = start("Bounded");
        System.out.println("3. bounded LRU (10,000 entries): " + new String(b.getInputStream().readAllBytes()).trim() + ", exit code " + b.waitFor());
    }
}
```

Real output (JDK 21):

```text
1. unbounded cache: last progress line "requests 50000", exit code 1
   java.lang.OutOfMemoryError: Java heap space
   Dumping heap to <tmp>/java_pid<pid>.hprof ...
   heap dump written: 70 MB (about the size of the full heap)
2. jcmd <pid> GC.class_histogram on a live JVM holding 30,000 sessions (top rows):
   num     #instances         #bytes  class name (module)
   -------------------------------------------------------
   1: 98095 32993904 [B (java.base@21.0.13.1)
   2: 68014 1632336 java.lang.String (java.base@21.0.13.1)
   3: 31017 992544 java.util.HashMap$Node (java.base@21.0.13.1)
   4: 30000 720000 LeakHunt$Session
   5: 264 286272 [Ljava.util.HashMap$Node; (java.base@21.0.13.1)
   6: 1511 186880 java.lang.Class (java.base@21.0.13.1)
3. bounded LRU (10,000 entries): 1,000,000 requests served; cache size 10,000; heap used after GC about 12 MB, exit code 0
```

1. **The leak:** a static `HashMap` caching one 1 KB session per request, never evicting. With a 64 MB heap it died after about 50,000 requests (the last progress line printed was 50,000 in all 4 runs) with `java.lang.OutOfMemoryError: Java heap space`; **`-XX:+HeapDumpOnOutOfMemoryError` wrote a 70 MB `.hprof` file**, the evidence you open later in a heap analyser (Eclipse MAT, VisualVM, or IntelliJ, as I know them; not run here) to see that one `HashMap` retains almost everything.
2. **On a live process**, `jcmd <pid> GC.class_histogram` lists classes by count and bytes without stopping it for long: 98,095 `byte[]` (32.9 MB: the 30,000 session buffers plus the strings' bytes), 68,014 `String`s, 31,017 `HashMap$Node`s, and exactly **30,000 `LeakHunt$Session`**. A class count that only grows over time is the signal. (`jmap -histo` and `jcmd <pid> GC.heap_dump file.hprof` are related; not run here.)
3. **The fix:** a bounded LRU (`LinkedHashMap` in access order with `removeEldestEntry`) served **1,000,000 requests** in the same 64 MB heap with about 12–13 MB used after GC. In production use a real cache with size and time limits (Caffeine, as I know it).

Common leak sources: caches without bounds or expiry; listeners and callbacks registered but never removed; `ThreadLocal`s on pooled threads (§7); static collections; sessions kept too long; unclosed resources holding buffers; class-loader leaks on redeploy (metaspace grows).

Kinds of `OutOfMemoryError` (the message tells you which memory ran out; as I know them): `Java heap space` (live set too big or a leak), `GC overhead limit exceeded` (Parallel spends nearly all its time in GC), `Metaspace` (too many classes), `Direct buffer memory` (NIO buffers outside the heap), `unable to create native thread` (too many threads or a process limit), `Requested array size exceeds VM limit`.

## 7. Soft, weak and phantom references, Cleaner, and ThreadLocal
> **In one line:** special references let the GC clear an object you point to: weak at the next GC, soft only when memory is short, phantom just to tell you it's gone.
>
> **Picture:** a toy held by a thread (weak) goes back in the box at the next tidy-up; one held by a rubber band (soft) only when the box is full; a ghost tag (phantom) just tells you the toy was put away.

```java
import java.lang.ref.*; import java.util.*; import java.util.concurrent.*;

// Strong, soft, weak and phantom references, WeakHashMap, Cleaner, and a ThreadLocal left behind in a pool.
// Run in a child JVM with a 32 MB heap so "memory is short" happens quickly. System.gc() is only a request;
// with the default G1 collector it ran a full collection every time in my runs.
public class References {
    public static class Child {
        public static void main(String[] a) throws Exception {
            Object strongObj = new byte[1_000_000];
            WeakReference<byte[]> weak = new WeakReference<>(new byte[1_000_000]);
            SoftReference<byte[]> soft = new SoftReference<>(new byte[1_000_000]);
            System.gc();
            System.out.println("after System.gc(): strong kept=" + (strongObj != null) + ", weak cleared=" + (weak.get() == null) + ", soft cleared=" + (soft.get() == null));
            List<byte[]> hog = new ArrayList<>(); boolean oom = false;
            try { while (true) hog.add(new byte[1_000_000]); } catch (OutOfMemoryError e) { oom = true; hog = null; }
            System.out.println("after filling the heap until OutOfMemoryError (" + oom + "): soft cleared=" + (soft.get() == null) + "  (soft references go before an OOM is thrown)");

            Map<Object, String> wm = new WeakHashMap<>(); Object k1 = new Object(), k2 = new Object();
            wm.put(k1, "session-1"); wm.put(k2, "session-2"); k2 = null; System.gc();
            int right = wm.size(); long t0 = System.nanoTime();
            while (wm.size() > 1 && System.nanoTime() - t0 < 2_000_000_000L) Thread.sleep(10);   // stale entries leave once the reference is enqueued
            System.out.println("WeakHashMap after dropping one key and a GC: size " + right + " right away, size " + wm.size() + " a moment later (the entry for the unreachable key is gone)");

            ReferenceQueue<Object> q = new ReferenceQueue<>(); Object res = new Object();
            PhantomReference<Object> ph = new PhantomReference<>(res, q);
            System.out.println("PhantomReference.get() is always " + ph.get());
            res = null; System.gc();
            System.out.println("phantom reference enqueued after GC: " + (q.remove(2_000) == ph) + " (the object is gone; time to free outside resources)");

            Cleaner cleaner = Cleaner.create(); CountDownLatch cleaned = new CountDownLatch(1);
            Object owner = new Object(); cleaner.register(owner, cleaned::countDown);   // the action must not refer to owner
            owner = null; System.gc();
            System.out.println("Cleaner action ran after the owner became unreachable: " + cleaned.await(2, TimeUnit.SECONDS));

            ExecutorService pool = Executors.newFixedThreadPool(1); ThreadLocal<String> user = new ThreadLocal<>();
            pool.submit(() -> user.set("ana")).get();                                  // request 1 forgets to clean up
            String seen = pool.submit(() -> String.valueOf(user.get())).get();          // request 2 on the same pooled thread
            pool.submit(user::remove).get();
            String after = pool.submit(() -> String.valueOf(user.get())).get();
            pool.shutdown();
            System.out.println("ThreadLocal in a pool: the next request saw user=" + seen + "; after remove(): " + after);
        }
    }
    public static void main(String[] a) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xmx32m", "-cp", System.getProperty("java.class.path"), "References$Child"));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        System.out.print(new String(p.getInputStream().readAllBytes())); System.out.println("exit code " + p.waitFor());
    }
}
```

Real output (JDK 21):

```text
after System.gc(): strong kept=true, weak cleared=true, soft cleared=false
after filling the heap until OutOfMemoryError (true): soft cleared=true  (soft references go before an OOM is thrown)
WeakHashMap after dropping one key and a GC: size 2 right away, size 1 a moment later (the entry for the unreachable key is gone)
PhantomReference.get() is always null
phantom reference enqueued after GC: true (the object is gone; time to free outside resources)
Cleaner action ran after the owner became unreachable: true
ThreadLocal in a pool: the next request saw user=ana; after remove(): null
exit code 0
```

- **Weak** was cleared by the next `System.gc()`; **soft** survived it and was cleared only when the heap filled up, before the `OutOfMemoryError` was thrown.
- **`WeakHashMap`** drops an entry once its key is unreachable, but lazily: right after the GC it still said 2 (in all 5 runs I tried) and 1 a moment later, once the reference had been queued and the map had cleaned up. Note: the **key** must be unreachable; a value that refers to its key keeps the entry forever.
- **Phantom references and `Cleaner`** replace `finalize()` (deprecated for removal) for releasing outside resources after an object is gone. The cleaning action must not refer to the object itself, or it never becomes unreachable.
- **`ThreadLocal` on a pool:** the next request on the same pooled thread saw the previous user's value, `ana`. That's both a leak (values live as long as the thread) and a security bug. Always `remove()` in a `finally` (or a filter), as frameworks do for request context.
- **Soft references as a cache are risky:** they all get cleared together under memory pressure, causing a sudden storm of reloads; a bounded cache is more predictable.

## 8. Thread stacks and StackOverflowError
> **In one line:** each thread's stack is a fixed-size area outside the heap; deep recursion overflows it.
>
> **Picture:** a stack of plates on a tray: the tray size (`-Xss`) decides how many plates fit.

```java
import java.util.*;

// Thread stacks live outside the heap; -Xss sets their size. How deep can a simple recursion go before
// StackOverflowError? Each case runs in a child JVM; the depth varies a little between runs (JIT timing).
public class StackDepth {
    static int depth = 0;
    static void down() { depth++; down(); }
    public static class Child { public static void main(String[] a) {
        try { down(); } catch (StackOverflowError e) { System.out.print(depth); }
    } }
    public static void main(String[] a) throws Exception {
        for (String xss : new String[]{"-Xss256k", "-Xss1m", "-Xss4m"}) {
            List<String> cmd = List.of(ProcessHandle.current().info().command().orElse("java"), xss, "-cp", System.getProperty("java.class.path"), "StackDepth$Child");
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            long d = Long.parseLong(new String(p.getInputStream().readAllBytes()).trim()); p.waitFor();
            System.out.printf("%-9s -> StackOverflowError after %,d calls%n", xss, d);
        }
    }
}
```

Real output (JDK 21):

```text
-Xss256k  -> StackOverflowError after 2,969 calls
-Xss1m    -> StackOverflowError after 22,574 calls
-Xss4m    -> StackOverflowError after 100,491 calls
```

- In 5 runs: **256 KB → 2,219–3,003 calls, 1 MB (the usual default on 64-bit Linux, as I know it) → 21,924–22,577, 4 MB → about 101,000.** Not proportional: as I understand it, early calls run in the interpreter with bigger frames and later ones in smaller JIT-compiled frames, so results also vary run to run.
- **Every platform thread reserves its stack**: 1,000 threads × 1 MB of stack is 1 GB of address space (committed only as used, as I know it). Virtual threads keep their stacks on the heap and grow as needed ([Day 26](day-26-performance-pools-virtual-threads.md)).
- Fix deep recursion with iteration (an explicit stack) rather than a bigger `-Xss`.

## 9. Sizing and tuning (as I know it, not run)
> **In one line:** size the heap from the live set, pick the collector by goal, log GC always, and change one flag at a time.
>
> **Picture:** choose the toy box size by how many toys are really in use, then watch how often the helper has to tidy.

```text
# not run: common production flags as I know them (JDK 17/21)
-Xms2g -Xmx2g                         # equal: no resizing; or -XX:MaxRAMPercentage=75 in containers
-XX:+UseG1GC -XX:MaxGCPauseMillis=100 # a pause goal, not a promise
-XX:+UseZGC -XX:+ZGenerational        # JDK 21 low-latency choice
-Xlog:gc*:file=gc.log:time,uptime,level,tags:filecount=5,filesize=20m   # always keep GC logs
-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/dumps               # evidence when it dies
-XX:+ExitOnOutOfMemoryError           # let the orchestrator restart a broken JVM
-XX:MaxMetaspaceSize=256m  -Xss512k   # caps for metaspace and thread stacks
```

- **Heap size:** measure the live set after a full GC under load (old generation after collection), then give it 2–4× room; too small → frequent GCs and OOM, too big → longer full GCs (for non-concurrent collectors) and wasted RAM.
- **Container memory = heap + metaspace + stacks + code cache + direct buffers + GC overhead**, so `-Xmx` equal to the container limit gets the process killed by the kernel (OOM-killed, exit 137) rather than a Java `OutOfMemoryError`.
- **Watch:** GC pause time and frequency, allocation rate, old-gen usage after GC (a rising floor = leak), via `jstat -gcutil <pid> 1000`, Micrometer's `jvm.gc.*` and `jvm.memory.*` metrics ([Day 18](day-18-actuator-logging.md)), and JFR (`jcmd <pid> JFR.start`), as I know them.
- **Reduce allocation first:** fewer temporary objects, primitive arrays, streaming instead of loading everything, reused buffers. The cheapest GC is the one that doesn't run.

## 10. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the classroom cupboards.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Runtime.maxMemory / totalMemory / freeMemory` | the max heap, the heap reserved now, and the free part of it | `MemoryMXBean.getHeapMemoryUsage()` | O(1) |
| `ManagementFactory.getGarbageCollectorMXBeans()` | one bean per collector with counts and accumulated time | `jstat -gc` | O(1) |
| `getMemoryPoolMXBeans()` | eden, survivor, old, metaspace, code heaps with usage and limits | `jcmd <pid> GC.heap_info` | O(1) |
| `System.gc()` | a **request** for a full collection; the JVM may ignore it (`-XX:+DisableExplicitGC`) | - | a full GC |
| `ProcessBuilder` + `ProcessHandle.current().info().command()` | starts a child process; the current JVM's own `java` path | `Runtime.exec` | a new JVM: ~0.1–0.3 s |
| `WeakReference / SoftReference / PhantomReference` + `ReferenceQueue` | the GC clears them by its rules and queues them for you | - | - |
| `WeakHashMap` | entries hold their keys weakly; stale entries removed when the map is next used | `Map` + manual cleanup | O(1) |
| `Cleaner.create().register(obj, action)` | runs `action` on a cleaner thread after `obj` becomes phantom reachable | `finalize()` (deprecated) | - |
| `LinkedHashMap(16, 0.75f, true)` + `removeEldestEntry` | access order; the eldest (least recently used) is removed when the method returns true | a hash map + doubly linked list | O(1) |
| `ThreadLocal` | a value per thread, stored in the thread's own map | passing a context object | O(1) |
| `jcmd <pid> GC.class_histogram` | attaches to a running JVM and counts live objects per class (after a full GC, as I know it) | a heap dump analysis | seconds on big heaps |
| `-XX:+HeapDumpOnOutOfMemoryError` | writes an `.hprof` file of the whole heap when the first OOM happens | `jcmd GC.heap_dump` | about heap-size bytes on disk |

## 11. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the broken toys in the classroom's lost-and-found.

1. Thinking Java can't leak: reachable-but-unused objects are leaks.
2. Setting `-Xmx` equal to the container limit (the kernel kills the process).
3. Running in a small container without noticing the JVM chose Serial.
4. Calling `System.gc()` in production code to "fix" memory.
5. Caches with no size limit; soft-reference caches that all clear at once.
6. Not clearing `ThreadLocal`s on pooled threads.
7. Huge boxed collections where primitive arrays would do.
8. Tuning flags at random instead of reading GC logs and changing one thing at a time.
9. Benchmarking memory with one "before/after" in a busy JVM.
10. Using `finalize()`; or a `Cleaner` action that refers to its own object.
11. Ignoring "old gen after GC keeps rising" until the OOM.
12. No heap dump on OOM, so the evidence disappears with the restart.

## 12. Every-corner checklist
> **In one line:** questions to ask before you call a service's memory "fine".
>
> **Picture:** the helper's checklist before going home.

- Heap size set explicitly or by percentage, with room for non-heap memory in the container?
- Which collector is actually in use (check the GC log's first line)?
- GC logs on, with rotation? Heap dump on OOM, and somewhere to keep it?
- Old-generation usage after GC flat over days?
- Caches bounded by size and time? Listeners removed? `ThreadLocal`s cleared?
- Pause times within the latency budget at p99? Allocation rate known?
- Thread count bounded (stacks)? Metaspace stable across redeploys?
- Big in-memory data sets sized with real per-object costs?

## 13. Interview questions with answers
> **In one line:** short answers for the JVM round.
>
> **Picture:** the whiteboard round.

1. **How does the GC decide what to free?** Anything not reachable from GC roots (thread stacks, statics, JNI); reference counting isn't used, so cycles are collected.
2. **Why generations?** Most objects die young; collecting the young area often is cheap because few survive, and survivors are copied (compacted) once they've lived long enough.
3. **What is a stop-the-world pause?** All application threads stopped at a safepoint while the GC does part of its work.
4. **Serial, Parallel, G1, ZGC?** One thread STW; many threads STW, best throughput; regions with pause goals, the default; concurrent with sub-millisecond pauses.
5. **When would you pick ZGC?** Large heaps or tight latency (p99) budgets, accepting some extra CPU.
6. **How do you find a memory leak?** Watch old-gen after GC rise; take class histograms over time or a heap dump; find the dominator (what retains the memory) and its GC root path.
7. **What's the difference between soft, weak and phantom references?** Cleared under memory pressure; at the next GC; never readable, only queued after collection for cleanup.
8. **What causes `OutOfMemoryError`?** Heap, metaspace, direct memory, native threads, or array size; the message says which.
9. **How big is an `Integer`?** 16 bytes (12-byte header + 4), plus a 4-byte reference: 5× an `int`.
10. **What are compressed oops?** 32-bit references scaled by 8, addressing up to about 32 GB, saving memory; turned off for bigger heaps.
11. **How do you size the heap in Kubernetes?** `MaxRAMPercentage` around 50–75 %, leaving room for non-heap memory; measure the live set.
12. **What is a `ThreadLocal` leak?** Values stay on pooled threads after the request; remove them in `finally`.
13. **Why not call `System.gc()`?** It forces a full GC (a long pause for some collectors) and can be disabled; fix the cause instead.
14. **What is a safepoint?** A point where a thread's state is known so the JVM can stop it for GC or other VM work.

## 14. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the classroom's incident notebook.

1. **The pod restarts with exit code 137, no Java error.** The container's memory limit was hit (heap + non-heap); lower `-Xmx`/`MaxRAMPercentage` or raise the limit.
2. **Memory grows for a week, then OOM.** A leak: compare class histograms a day apart; the growing class leads to an unbounded cache or listener list.
3. **p99 latency spikes every few minutes.** Long GC pauses (check GC logs): reduce allocation, give the heap room, or move to G1 with a pause goal or to ZGC.
4. **A batch job is slow and the GC log shows 40 % time in GC.** Heap too small for the live set; raise it, or switch to Parallel for throughput.
5. **After 20 redeploys on the same app server, `Metaspace` OOM.** A class-loader leak (a thread or static holding the old app's classes).
6. **A user saw another user's data.** A `ThreadLocal` not cleared on a pooled thread.
7. **Loading 50 million IDs into a `HashSet<Long>` needs 4 GB.** Boxed objects: use a primitive set or a sorted `long[]` with binary search.
8. **A service in a 1-CPU container has long pauses.** The JVM chose Serial; give it more CPUs or choose a collector explicitly.

## 15. Practice tasks
> **In one line:** the 12-problem set is [day-33-practice-problems.md](day-33-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Object sizes from field lists, a mark phase from roots, a copying young GC, promotion by age, a mark-compact pass, the live set and heap sizing, reading GC log lines, finding the leak in histogram snapshots, an LRU cache, weak-key cleanup, a G1-style region choice, and container memory budgets.

## 16. Quick revision
> **In one line:** JVM memory on one card.
>
> **Picture:** the sticky note on the classroom door.

- Heap (objects) + stacks (`-Xss`) + metaspace + code cache + direct memory; default heap = 25 % of RAM (container-aware).
- Reachable from roots = alive; young collected often, old rarely; STW pauses vs concurrent work.
- Serial (small), Parallel (throughput), G1 (default, pause goal), ZGC (sub-ms pauses).
- `Integer` 16 B + 4 B reference; `HashMap` entry ≈ 72 B with boxed keys and values; prefer primitives for big data.
- Leaks = reachable garbage: unbounded caches, listeners, ThreadLocals; prove with histograms and heap dumps.
- Weak (next GC), soft (memory short), phantom/Cleaner (cleanup after death).
- Always: GC logs, heap dump on OOM, room for non-heap memory in containers.
