# Backend Day 58: Diagnosing a Running JVM (thread states as a thread dump shows them, deadlocks found by `ThreadMXBean` and `jcmd Thread.print`, a memory leak found by diffing class histograms, Java Flight Recorder started on a live process with `jcmd JFR.start` and read with `jdk.jfr.consumer`: CPU samples, allocation samples, lock waits and GC, what JFR costs, and fixing what it found)

**Goal:**
- Diagnose a slow, stuck or memory-hungry Java service with tools that ship with every JDK, without restarting it: `jps`, `jcmd`, thread dumps, class histograms and Java Flight Recorder (JFR).
- Read a thread dump: what RUNNABLE, BLOCKED, WAITING and TIMED_WAITING mean, what "waiting to lock" and "parking to wait for" point at, and how a deadlock looks.
- Read a profile correctly: find the first frame in **your** code, tell CPU from allocation from lock waiting, and know what the recording costs.
- Ready for: "The service is at 100% CPU. What do you do?", "Requests hang and nothing is in the logs.", "Memory grows until the pod is killed.", "How do you profile in production?", "What is a thread dump?", "How do you find a deadlock?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK and its own tools (`jcmd`, `jdk.jfr.consumer`), on a box with 8 CPUs that other programs may share. The default collector here is G1 with a 4.2 GB maximum heap (from `jcmd <pid> VM.flags`).
- `Diagnostics` prints the same output every run (the same md5 on 6 runs). Addresses and line numbers in dumps are replaced with `0x…` and dropped, because they change every run.
- `Profile` and `FixCost` are timed. Their ranges come from 7 runs (6 before the build plus the one pasted), with nothing else of mine running.
- The JFR settings quoted below (sampling every 10 ms or 20 ms, lock waits of 10 ms or 20 ms, 300 or 150 allocation samples a second) come from this JDK's own `lib/jfr/profile.jfc` and `default.jfc`, which I read.
- **Things I changed after a run:**
  - My first `Profile` child couldn't be attached to: `jcmd` said "non existent JVM pid". The child had died at once because I passed it the relative class path `.` while starting it in a temporary directory. It now gets the absolute path.
  - In my first working run, JFR recorded only **1** lock wait among four threads that each held one lock for 15 ms in a loop. As I understand it, a thread leaving the lock took it back before the waiters woke, so the others starved, and JFR writes the event only when a waiter finally gets in. I added a 1 ms pause outside the lock; then every run recorded 193–194 waits. A starved thread is invisible to this event until it gets the lock, which is worth knowing when you read a lock profile.
  - The child's last line was unreadable when started with `-XX:StartFlightRecording`, because JFR prints its startup message to standard output. The parent now reads the last line.
  - To check JFR's allocation numbers, the child now counts its own allocated bytes with `ThreadMXBean`. My first attempt read the counter after each thread ended and got -1 (a finished thread has no counter, which I confirmed with a 3-line test), so each thread now adds its own count just before it ends.
- **What the runs showed:**
  - **A thread dump says more than `getState()`:** both show WAITING for `Object.wait` and for a `ReentrantLock`, but the dump says "on object monitor" or "parking" and names the lock's class.
  - **Deadlocks are found for you:** `findMonitorDeadlockedThreads` found only the two `synchronized` threads; `findDeadlockedThreads` found those and the two `ReentrantLock` ones; the dump printed "Found one Java-level deadlock" twice.
  - **A leak shows up as a class whose instance count grows by exactly what you keep:** +100,000 sessions, 10.8 MB that GC can't free.
  - **JFR on a live process pointed at all three planted problems** in every run: a regex compiled on every call and boxed `Long`s each took about half the CPU samples, and 193–194 waits on one lock added up to 8,625–8,665 ms in a 3-second recording. It cost 3.6–12.8% of throughput here.
  - **The fixes** were 4.9–6.4x faster (a precompiled `Pattern`), 24–28x faster (a primitive loop), and 3.8–3.9x more work done (a sleep moved out of a lock).
- Builds on backend [Day 26](day-26-performance-pools-virtual-threads.md) (pools and virtual threads), [Day 30](day-30-observability-slos-tracing.md) (metrics and tracing), [Day 33](day-33-jvm-memory-garbage-collection.md) (heap and GC), [Day 34](day-34-java-memory-model-concurrency.md) (locks) and [Day 38](day-38-regular-expressions.md) (regex cost).

---

## 1. Simple explanation
> **In one line:** metrics tell you **that** a service is slow; a thread dump tells you what every thread is doing **right now**, a class histogram tells you **what fills the heap**, and a flight recording tells you **where the time and the memory went** over a few seconds.
>
> **Picture:** a stuck factory: a photo of every worker (thread dump), a count of what's piled on the floor (histogram), and a CCTV recording of the last minute (JFR).

| Symptom | First tool | What to look for |
|---|---|---|
| Requests hang, CPU low | `jcmd <pid> Thread.print` (2–3 dumps a few seconds apart) | Many threads BLOCKED or WAITING at the same frame; "Found one Java-level deadlock" |
| CPU high | JFR (`jcmd <pid> JFR.start duration=30s filename=x.jfr`) | Execution samples by the first frame in your code |
| Memory grows | `jcmd <pid> GC.class_histogram` twice, minutes apart | A class whose count keeps growing; then a heap dump to see who holds it |
| GC pauses | `-Xlog:gc` or JFR's GC events | Collection count, pause times, allocation rate |
| Slow with no CPU and no lock | JFR socket and file events, thread dump | Threads in socket reads (a missing timeout) |

## 2. Key definitions
> **In one line:** the words on a thread dump and in a profile.
>
> **Picture:** the legend printed under the CCTV screen.

- **`jps` / `jcmd`:** list Java processes and send them diagnostic commands. `jcmd <pid> help` lists them; this JDK has `Thread.print`, `GC.class_histogram`, `GC.heap_dump`, `GC.heap_info`, `VM.flags`, `JFR.start`, `JFR.dump`, `JFR.view` and more. They attach from a separate process, as the same OS user.
- **Thread states:** **RUNNABLE** (running, ready to run, or in native code such as a socket read); **BLOCKED** (waiting to enter a `synchronized` block); **WAITING** (`Object.wait`, `LockSupport.park` under a `java.util.concurrent` lock, `join`); **TIMED_WAITING** (the same with a timeout, or `sleep`).
- **Thread dump:** every thread's name, state and stack, plus the locks it holds ("locked") and waits for ("waiting to lock", "waiting on", "parking to wait for").
- **Deadlock:** threads each holding a lock another one needs, in a cycle; none can ever continue.
- **Class histogram:** instances and shallow bytes per class on the heap. `GC.class_histogram` runs a full GC first, so it counts only live objects.
- **Shallow vs retained size:** an object's own bytes vs everything that would be freed if it were gone.
- **JFR:** a recorder built into the JVM that writes events (CPU samples, allocation samples, lock waits, GC, I/O and more) to a `.jfr` file, meant to be cheap enough for production.
- **Execution sample:** every 10 ms (profile settings) or 20 ms (default settings), the stack of a thread that is running Java code.
- **Allocation sample:** a throttled sample (300/s or 150/s) of allocations, with a weight: roughly how many bytes it stands for.

## 3. Thread dumps, deadlocks and a leak (deterministic)
> **In one line:** five threads in five states, two kinds of deadlock, and a leak, as the JDK's own tools see them.
>
> **Picture:** the photo of every worker, the two pairs stuck in doorways, and the pile on the floor.

The program starts threads that sleep, wait, park on a `ReentrantLock`, block on a monitor and spin, and runs `jcmd` on its own process ID. Then it deadlocks two pairs of threads, one pair with `synchronized` and one with `ReentrantLock`. Finally it keeps 100,000 sessions in a static list and diffs two class histograms.

```java
import java.lang.management.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.locks.*; import java.io.*;
public class Diagnostics {                                                      // what a thread dump, a deadlock detector and a class histogram show
    static String jcmd(String... cmd) throws Exception {                        // jcmd attaches to this very JVM from a separate process
        List<String> c = new ArrayList<>(List.of(System.getProperty("java.home") + "/bin/jcmd", String.valueOf(ProcessHandle.current().pid()))); c.addAll(List.of(cmd));
        Process p = new ProcessBuilder(c).redirectErrorStream(true).start(); String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); return out;
    }
    static String norm(String s) { return s.replaceAll("0x[0-9a-f]+", "0x…").replaceAll("\\(Diagnostics\\.java:\\d+\\)", "(Diagnostics.java)").replaceAll("#\\d+", "#n").trim(); }
    static void waitState(Thread t, Thread.State s) throws InterruptedException { while (t.getState() != s) Thread.sleep(5); }
    static Thread daemon(String name, Runnable r) { Thread t = new Thread(r, name); t.setDaemon(true); t.start(); return t; }
    static final class Session { final int id; final byte[] data = new byte[64]; Session(int id) { this.id = id; } }
    static final List<Session> CACHE = new ArrayList<>();                       // the "leak": a static list nobody trims

    public static void main(String[] a) throws Exception {
        // ---- 1. thread states ----
        Object monitor = new Object(), waitOn = new Object(); ReentrantLock lock = new ReentrantLock(); lock.lock();
        Map<String, Thread> ts = new LinkedHashMap<>();
        synchronized (monitor) {
            ts.put("sleeper", daemon("sleeper", () -> { try { Thread.sleep(60_000); } catch (InterruptedException e) { } }));
            ts.put("waiter", daemon("waiter", () -> { synchronized (waitOn) { try { waitOn.wait(); } catch (InterruptedException e) { } } }));
            ts.put("parker", daemon("parker", () -> { lock.lock(); lock.unlock(); }));
            ts.put("blocked", daemon("blocked", () -> { synchronized (monitor) { } }));
            ts.put("spinner", daemon("spinner", () -> { long x = 0; while (true) x += System.nanoTime() & 1; }));
            waitState(ts.get("sleeper"), Thread.State.TIMED_WAITING); waitState(ts.get("waiter"), Thread.State.WAITING);
            waitState(ts.get("parker"), Thread.State.WAITING); waitState(ts.get("blocked"), Thread.State.BLOCKED);
            String dump = jcmd("Thread.print");
            System.out.println("1) five threads, as Thread.getState() and a thread dump (jcmd <pid> Thread.print) see them:");
            for (var e : ts.entrySet()) {
                String block = Arrays.stream(dump.split("\n\n")).filter(b -> b.startsWith("\"" + e.getKey() + "\"")).findFirst().orElse("");
                String[] lines = block.split("\n"); String state = "", top = "", why = "";
                for (int i = 0; i < lines.length; i++) { String l = lines[i].trim();
                    if (l.startsWith("java.lang.Thread.State:")) { state = l.substring(24); top = i + 1 < lines.length ? lines[i + 1].trim() : ""; }
                    if (why.isEmpty() && (l.startsWith("- waiting") || l.startsWith("- parking"))) why = l; }
                System.out.printf("  %-8s getState %-13s | dump: %s%n           top frame %s%s%n", e.getKey(), e.getValue().getState(), state, norm(top), why.isEmpty() ? "" : "\n           " + norm(why));
            }
        }
        lock.unlock();
        // ---- 2. deadlocks ----
        System.out.println("2) two transfers that take two locks in opposite order:");
        Object accountA = new Object(), accountB = new Object(); CountDownLatch both = new CountDownLatch(2);
        Thread t1 = daemon("transfer-A-to-B", () -> { synchronized (accountA) { both.countDown(); await(both); synchronized (accountB) { } } });
        Thread t2 = daemon("transfer-B-to-A", () -> { synchronized (accountB) { both.countDown(); await(both); synchronized (accountA) { } } });
        waitState(t1, Thread.State.BLOCKED); waitState(t2, Thread.State.BLOCKED);
        ReentrantLock la = new ReentrantLock(), lb = new ReentrantLock(); CountDownLatch both2 = new CountDownLatch(2);
        Thread t3 = daemon("lock-A-then-B", () -> { la.lock(); both2.countDown(); await(both2); lb.lock(); });
        Thread t4 = daemon("lock-B-then-A", () -> { lb.lock(); both2.countDown(); await(both2); la.lock(); });
        waitState(t3, Thread.State.WAITING); waitState(t4, Thread.State.WAITING);
        ThreadMXBean mx = ManagementFactory.getThreadMXBean();
        long[] mon = mx.findMonitorDeadlockedThreads(), all = mx.findDeadlockedThreads();
        System.out.println("  findMonitorDeadlockedThreads (synchronized only): " + names(mx, mon));
        System.out.println("  findDeadlockedThreads (synchronized and java.util.concurrent locks): " + names(mx, all));
        for (ThreadInfo ti : mx.getThreadInfo(all, true, true)) {
            System.out.printf("    %s is %s waiting for %s held by %s%n", ti.getThreadName(), ti.getThreadState(), ti.getLockName().replaceAll("@[0-9a-f]+", ""), ti.getLockOwnerName());
        }
        String dump2 = jcmd("Thread.print"); int found = 0; for (String l : dump2.split("\n")) if (l.startsWith("Found one Java-level deadlock")) found++;
        System.out.println("  the thread dump says \"Found one Java-level deadlock\" " + found + " times; its first cycle:");
        String sect = dump2.substring(dump2.indexOf("Found one Java-level deadlock")); sect = sect.substring(sect.indexOf("\n") + 1);
        for (String l : sect.split("\n")) { if (l.startsWith("Java stack information")) break; if (l.isBlank() || l.startsWith("=")) continue; System.out.println("    " + norm(l)); }
        // ---- 3. a leak, found by diffing class histograms ----
        System.out.println("3) a static list keeps 100,000 sessions: class histogram before and after (jcmd <pid> GC.class_histogram runs a full GC first)");
        Map<String, long[]> before = histo();
        for (int i = 0; i < 100_000; i++) CACHE.add(new Session(i));
        Map<String, long[]> after = histo();
        long[] b = before.getOrDefault("Diagnostics$Session", new long[2]), f = after.get("Diagnostics$Session");
        System.out.printf("  Diagnostics$Session: %,d -> %,d instances, +%,d bytes (%d bytes each, shallow)%n", b[0], f[0], f[1] - b[1], (f[1] - b[1]) / (f[0] - b[0]));
        List<Map.Entry<String, long[]>> grow = new ArrayList<>();
        for (var e : after.entrySet()) { long[] o = before.getOrDefault(e.getKey(), new long[2]); grow.add(Map.entry(e.getKey(), new long[]{e.getValue()[0] - o[0], e.getValue()[1] - o[1]})); }
        grow.sort((x, y) -> Long.compare(y.getValue()[1], x.getValue()[1]));
        System.out.println("  the three classes that grew most, by bytes:");
        long sum = 0;
        for (int i = 0; i < 3; i++) { var g = grow.get(i); sum += g.getValue()[1]; System.out.printf("    %-24s +%,d instances, +%,d bytes%n", g.getKey(), g.getValue()[0], g.getValue()[1]); }
        System.out.printf("  together +%,d bytes (%.1f MB) that GC can't free while the static list holds them%n", sum, sum / 1e6);
    }
    static void await(CountDownLatch l) { try { l.await(); } catch (InterruptedException e) { } }
    static String names(ThreadMXBean mx, long[] ids) { if (ids == null) return "none"; List<String> n = new ArrayList<>(); for (ThreadInfo ti : mx.getThreadInfo(ids)) n.add(ti.getThreadName()); Collections.sort(n); return n.toString(); }
    static Map<String, long[]> histo() throws Exception {                       // class name -> {instances, bytes}
        Map<String, long[]> m = new HashMap<>();
        for (String l : jcmd("GC.class_histogram").split("\n")) { String[] p = l.trim().split("\\s+"); if (p.length >= 4 && p[0].endsWith(":")) m.put(p[3], new long[]{Long.parseLong(p[1]), Long.parseLong(p[2])}); }
        return m;
    }
}
```

Real output (JDK 21):

```text
1) five threads, as Thread.getState() and a thread dump (jcmd <pid> Thread.print) see them:
  sleeper  getState TIMED_WAITING | dump: TIMED_WAITING (sleeping)
           top frame at java.lang.Thread.sleep0(java.base@21.0.13.1/Native Method)
  waiter   getState WAITING       | dump: WAITING (on object monitor)
           top frame at java.lang.Object.wait0(java.base@21.0.13.1/Native Method)
           - waiting on <0x…> (a java.lang.Object)
  parker   getState WAITING       | dump: WAITING (parking)
           top frame at jdk.internal.misc.Unsafe.park(java.base@21.0.13.1/Native Method)
           - parking to wait for  <0x…> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)
  blocked  getState BLOCKED       | dump: BLOCKED (on object monitor)
           top frame at Diagnostics.lambda$main$3(Diagnostics.java)
           - waiting to lock <0x…> (a java.lang.Object)
  spinner  getState RUNNABLE      | dump: RUNNABLE
           top frame at Diagnostics.lambda$main$4(Diagnostics.java)
2) two transfers that take two locks in opposite order:
  findMonitorDeadlockedThreads (synchronized only): [transfer-A-to-B, transfer-B-to-A]
  findDeadlockedThreads (synchronized and java.util.concurrent locks): [lock-A-then-B, lock-B-then-A, transfer-A-to-B, transfer-B-to-A]
    transfer-A-to-B is BLOCKED waiting for java.lang.Object held by transfer-B-to-A
    transfer-B-to-A is BLOCKED waiting for java.lang.Object held by transfer-A-to-B
    lock-A-then-B is WAITING waiting for java.util.concurrent.locks.ReentrantLock$NonfairSync held by lock-B-then-A
    lock-B-then-A is WAITING waiting for java.util.concurrent.locks.ReentrantLock$NonfairSync held by lock-A-then-B
  the thread dump says "Found one Java-level deadlock" 2 times; its first cycle:
    "transfer-A-to-B":
    waiting to lock monitor 0x… (object 0x…, a java.lang.Object),
    which is held by "transfer-B-to-A"
    "transfer-B-to-A":
    waiting to lock monitor 0x… (object 0x…, a java.lang.Object),
    which is held by "transfer-A-to-B"
3) a static list keeps 100,000 sessions: class histogram before and after (jcmd <pid> GC.class_histogram runs a full GC first)
  Diagnostics$Session: 0 -> 100,000 instances, +2,400,000 bytes (24 bytes each, shallow)
  the three classes that grew most, by bytes:
    [B                       +100,399 instances, +8,020,056 bytes
    Diagnostics$Session      +100,000 instances, +2,400,000 bytes
    [Ljava.lang.Object;      +1 instances, +426,856 bytes
  together +10,846,912 bytes (10.8 MB) that GC can't free while the static list holds them
```

**What to read in it:**
- **`getState()` says WAITING for two different things;** the dump tells you which: "on object monitor" with "waiting on" for `Object.wait`, and "parking" with "parking to wait for … ReentrantLock$NonfairSync" for a lock. In a real dump, a pool's idle worker threads also show "parking", inside the queue's `take`: that is normal, not a problem.
- **A BLOCKED thread's top frame is your own code**, at the `synchronized` line, with "waiting to lock <address>". Search the dump for the same address next to "locked" to find who holds it.
- **A spinning thread is RUNNABLE** with your code on top. Take 2–3 dumps a few seconds apart: a thread that is RUNNABLE in the same frame every time is a CPU hot spot.
- **`findMonitorDeadlockedThreads` misses `java.util.concurrent` locks;** use `findDeadlockedThreads`. The dump reported both cycles, with who holds what.
- **The leak:** `Diagnostics$Session` went from 0 to exactly 100,000 instances, 24 bytes each (an object header, an `int` and a reference, as I understand the layout with compressed pointers). Their 64-byte arrays added about 80 bytes each in `[B` (byte arrays; the extra 399 instances are the JVM's own). The list's backing `Object[]` was 1 more instance but 426,856 bytes. A histogram tells you **what** grows; to see **who** holds it, take a heap dump (`jcmd <pid> GC.heap_dump file.hprof`) and open it in a heap analyser such as Eclipse MAT, as I know it. I didn't do that here: it needs a tool I can't install.

## 4. Java Flight Recorder on a live service (timed)
> **In one line:** start a recording on a running JVM, read it with the JFR API, and attribute CPU, allocation and lock waits to your own methods.
>
> **Picture:** turning on the CCTV in a factory that is already running, then rewinding the tape.

The child service runs one thread that checks e-mail addresses with `String.matches` (which compiles the regex on every call), one that sums boxed `Long`s in a `List`, and four that call a `static synchronized` method that sleeps 15 ms. It starts with **no** JFR flags. After 1 s the parent runs `jcmd <pid> JFR.start settings=profile duration=3s filename=live.jfr`, then reads the file with `jdk.jfr.consumer.RecordingFile`. Last, it runs the same service for 2 s with and without `-XX:StartFlightRecording`, 3 pairs alternating, to see what recording costs.

```java
import jdk.jfr.consumer.*; import java.nio.file.*; import java.util.*; import java.util.concurrent.atomic.*; import java.io.*;
public class Profile {                                                          // JFR on a live JVM: where the CPU, the allocations and the lock waits go
    // ---------- the child: a service with three planted problems ----------
    static final AtomicLong VALID = new AtomicLong(); static volatile long sink;
    static boolean slowValidate(String email) { return email.matches("[a-z]+@[a-z]+\\.com"); }   // compiles the regex on every call
    static long sumBoxed(int n) { List<Long> xs = new ArrayList<>(); for (long i = 0; i < n; i++) xs.add(i * 7); long s = 0; for (Long x : xs) s += x; return s; }
    static synchronized void audit() throws InterruptedException { Thread.sleep(15); }        // holds the class's monitor for 15 ms
    static final AtomicLong ALLOC = new AtomicLong();
    static Runnable counted(Runnable r) {                                       // each thread adds up its own allocated bytes before it ends
        return () -> { r.run(); ALLOC.addAndGet(((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes()); };
    }
    static void child(long millis) throws Exception {
        long end = System.currentTimeMillis() + millis; List<Thread> ts = new ArrayList<>();
        ts.add(new Thread(counted(() -> { String[] in = {"ann@shop.com", "bob@mail.com", "not an email", "zoe@x.com"}; int i = 0;
            while (System.currentTimeMillis() < end) if (slowValidate(in[i++ & 3])) VALID.incrementAndGet(); }), "request-cpu"));
        ts.add(new Thread(counted(() -> { while (System.currentTimeMillis() < end) sink += sumBoxed(10_000); }), "report-alloc"));
        for (int w = 1; w <= 4; w++) ts.add(new Thread(counted(() -> { try { while (System.currentTimeMillis() < end) { audit(); Thread.sleep(1); } } catch (InterruptedException e) { } }), "audit-" + w));
        long t0 = System.nanoTime(); for (Thread t : ts) t.start(); for (Thread t : ts) t.join();
        System.out.println(VALID.get() + " " + ALLOC.get() + " " + (System.nanoTime() - t0));
    }
    // ---------- the parent ----------
    static Process start(String java, Path dir, List<String> flags, long millis) throws IOException {
        List<String> c = new ArrayList<>(List.of(java)); c.addAll(flags); c.addAll(List.of("-cp", Path.of(System.getProperty("java.class.path")).toAbsolutePath().toString(), "Profile", "child", String.valueOf(millis)));
        return new ProcessBuilder(c).directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }
    static String appFrame(RecordedStackTrace st) {                            // the first frame in our own code
        if (st == null) return "(no stack)";
        for (RecordedFrame f : st.getFrames()) { String t = f.getMethod().getType().getName(); if (t.startsWith("Profile")) return t + "." + f.getMethod().getName(); }
        return "(JDK only)";
    }
    static <K> List<Map.Entry<K, Double>> top(Map<K, Double> m, int n) { List<Map.Entry<K, Double>> l = new ArrayList<>(m.entrySet()); l.sort((a, b) -> Double.compare(b.getValue(), a.getValue())); return l.subList(0, Math.min(n, l.size())); }
    public static void main(String[] a) throws Exception {
        if (a.length > 0) { child(Long.parseLong(a[1])); return; }
        String java = System.getProperty("java.home") + "/bin/java", jcmd = System.getProperty("java.home") + "/bin/jcmd";
        Path dir = Files.createTempDirectory("jfr"); Path rec = dir.resolve("live.jfr");
        // 1. attach to a running service with no JFR flags and record 3 seconds
        Process p = start(java, dir, List.of(), 5_000); Thread.sleep(1_000);
        Process j = new ProcessBuilder(jcmd, String.valueOf(p.pid()), "JFR.start", "name=diag", "settings=profile", "duration=3s", "filename=" + rec).redirectErrorStream(true).start();
        String said = new String(j.getInputStream().readAllBytes()); j.waitFor();
        String[] own = new String(p.getInputStream().readAllBytes()).trim().split(" "); p.waitFor();
        System.out.println("1) jcmd <pid> JFR.start on a running JVM started without JFR flags: " + (said.contains("Started recording") ? "\"Started recording\"" : said.trim()) + "; file written: " + Files.exists(rec));
        Map<String, Double> cpu = new HashMap<>(), cpuTop = new HashMap<>(), allocBy = new HashMap<>(), allocType = new HashMap<>(), waitBy = new HashMap<>();
        double samples = 0, allocTotal = 0, waits = 0, waitMs = 0, gcs = 0, gcMs = 0; String monitorClass = "";
        for (RecordedEvent e : RecordingFile.readAllEvents(rec)) {
            switch (e.getEventType().getName()) {
                case "jdk.ExecutionSample" -> { samples++; cpu.merge(appFrame(e.getStackTrace()), 1.0, Double::sum);
                    RecordedFrame f = e.getStackTrace().getFrames().get(0); cpuTop.merge(f.getMethod().getType().getName() + "." + f.getMethod().getName(), 1.0, Double::sum); }
                case "jdk.ObjectAllocationSample" -> { double w = e.getLong("weight"); allocTotal += w; allocBy.merge(appFrame(e.getStackTrace()), w, Double::sum); allocType.merge(e.getClass("objectClass").getName(), w, Double::sum); }
                case "jdk.JavaMonitorEnter" -> { waits++; double ms = e.getDuration().toNanos() / 1e6; waitMs += ms; waitBy.merge(e.getThread().getJavaName().replaceAll("\\d+$", "N"), ms, Double::sum); monitorClass = e.getClass("monitorClass").getName(); }
                case "jdk.GarbageCollection" -> { gcs++; gcMs += e.getDuration().toNanos() / 1e6; }
                default -> { }
            }
        }
        System.out.printf("2) CPU: %,.0f execution samples; by the first frame in our code:%n", samples);
        for (var e : top(cpu, 3)) System.out.printf("     %-24s %5.1f%%%n", e.getKey(), 100 * e.getValue() / samples);
        System.out.print("   the hottest frames overall (top of stack) are inside the JDK:");
        for (var e : top(cpuTop, 2)) System.out.print(" " + e.getKey().replaceAll("^java\\.util\\.regex\\.", "regex.") );
        System.out.println();
        double ownRate = Double.parseDouble(own[1]) / (Double.parseDouble(own[2]) / 1e9) / 1e6;
        System.out.printf("3) allocation: JFR's samples, weighted by bytes, add up to %,.0f MB/s over its 3 s; the service's own counter (ThreadMXBean, all 5 s) says %,.0f MB/s. By the first frame in our code:%n", allocTotal / 3e6, ownRate);
        for (var e : top(allocBy, 2)) System.out.printf("     %-24s %5.1f%%%n", e.getKey(), 100 * e.getValue() / allocTotal);
        System.out.print("   by type:"); for (var e : top(allocType, 3)) System.out.printf(" %s %.0f%%", e.getKey(), 100 * e.getValue() / allocTotal); System.out.println();
        System.out.printf("4) lock waits (jdk.JavaMonitorEnter, recorded when a thread waits 10 ms or more): %,.0f waits, %,.0f ms in total, on %s, by %s%n", waits, waitMs, monitorClass, waitBy.keySet());
        System.out.printf("5) GC: %,.0f collections, %.1f ms in total, in 3 s%n", gcs, gcMs);
        // 6. what JFR costs: the same 2-second service with and without a recording, 3 pairs, alternating
        List<Long> off = new ArrayList<>(), on = new ArrayList<>();
        for (int i = 0; i < 3; i++) for (boolean jfr : new boolean[]{false, true}) {
            Process c = start(java, dir, jfr ? List.of("-XX:StartFlightRecording=settings=profile,filename=" + dir.resolve("o" + i + ".jfr")) : List.of(), 2_000);
            String[] lines = new String(c.getInputStream().readAllBytes()).trim().split("\n"); c.waitFor();   // JFR's startup message comes first
            (jfr ? on : off).add(Long.parseLong(lines[lines.length - 1].split(" ")[0]));
        }
        Collections.sort(off); Collections.sort(on);
        System.out.printf("6) validations in 2 s (median of 3): without JFR %,d, with JFR's profile settings %,d (%+.1f%%)%n", off.get(1), on.get(1), 100.0 * (on.get(1) - off.get(1)) / off.get(1));
        try (var s = Files.list(dir)) { s.forEach(f -> f.toFile().delete()); } Files.delete(dir);
    }
}
```

Real output (JDK 21):

```text
1) jcmd <pid> JFR.start on a running JVM started without JFR flags: "Started recording"; file written: true
2) CPU: 434 execution samples; by the first frame in our code:
     Profile.sumBoxed          49.5%
     Profile.slowValidate      49.3%
     Profile.lambda$child$1     1.2%
   the hottest frames overall (top of stack) are inside the JDK: java.util.Arrays.copyOf regex.Pattern.compile
3) allocation: JFR's samples, weighted by bytes, add up to 11,631 MB/s over its 3 s; the service's own counter (ThreadMXBean, all 5 s) says 7,765 MB/s. By the first frame in our code:
     Profile.slowValidate      51.2%
     Profile.sumBoxed          48.8%
   by type: java.lang.Long 28% [Ljava.lang.Object; 21% [Z 20%
4) lock waits (jdk.JavaMonitorEnter, recorded when a thread waits 10 ms or more): 193 waits, 8,665 ms in total, on java.lang.Class, by [audit-N]
5) GC: 42 collections, 70.9 ms in total, in 3 s
6) validations in 2 s (median of 3): without JFR 4,445,440, with JFR's profile settings 3,875,840 (-12.8%)
```

**What 7 runs showed:**
- **Recording started on a live JVM every time,** with no restart and no flags at launch.
- **CPU:** `slowValidate` had 48.3–49.6% of the samples and `sumBoxed` 49.1–50.9%. The hottest **top** frames were always inside the JDK (`Arrays.copyOf` from the growing `ArrayList`, and `Pattern.compile`). That is why you walk down each stack to the first frame in your own code: "`Pattern.compile` is hot" is useless until you see it's called from `String.matches` in `slowValidate`.
- **Allocation:** by the first frame in our code, `slowValidate` had 51.2–53.7% of the sampled bytes and `sumBoxed` the rest. **By type,** the ranking changed from run to run: first place went to `Object[]`, `boolean[]` or `Long` in different runs. So attribute allocation by stack, not by type. JFR's weights added up to 11,631–15,584 MB/s; the service's own `ThreadMXBean` counter said 7,765–10,738 MB/s, so JFR's estimate was 1.40–1.50x the counter. Part of that gap may be that the counter averages the whole 5 s, including the slower first second; I didn't pin down the rest. Treat JFR's allocation weights as an estimate for comparing methods, not an exact total.
- **Lock waits:** 193–194 waits of 10 ms or more on `java.lang.Class` (a `static synchronized` method locks its class object), all by the `audit-N` threads, 8,625–8,665 ms in total in a 3 s recording. More waiting time than wall time means several threads were waiting at once.
- **GC:** 42–58 collections, 61.9–73.5 ms in total in 3 s. Allocation this fast causes many short collections; they were cheap here, but each one is work.
- **Cost:** with the profile settings, validations in 2 s were 3.6–12.8% lower than without JFR (the median of 3 pairs in each run). This service allocates gigabytes a second and is all hot loops, so it's close to a worst case; the default settings record less. Don't assume either number: measure your own service with and without.

## 5. Fixing what the profile found (timed)
> **In one line:** each problem had a one-line fix; measure it.
>
> **Picture:** fixing the three slowest stations on the line, then timing the line again.

```java
import java.util.*; import java.util.concurrent.atomic.*; import java.util.regex.*;
public class FixCost {                                                          // fix what the profile found, and measure each fix
    static volatile long sink;
    static final String[] IN = {"ann@shop.com", "bob@mail.com", "not an email", "zoe@x.com"};
    static final Pattern EMAIL = Pattern.compile("[a-z]+@[a-z]+\\.com");          // compiled once
    static boolean slow(String s) { return s.matches("[a-z]+@[a-z]+\\.com"); }     // compiles on every call
    static boolean fast(String s) { return EMAIL.matcher(s).matches(); }
    static long sumBoxed(int n) { List<Long> xs = new ArrayList<>(); for (long i = 0; i < n; i++) xs.add(i * 7); long s = 0; for (Long x : xs) s += x; return s; }
    static long sumPrimitive(int n) { long s = 0; for (long i = 0; i < n; i++) s += i * 7; return s; }
    interface Op { long run(int i); }
    static double nsPerOp(Op op, int n) {                                       // median of 5 trials after 2 warm-ups
        double[] t = new double[5];
        for (int trial = -2; trial < 5; trial++) { long t0 = System.nanoTime(); long s = 0; for (int i = 0; i < n; i++) s += op.run(i); sink += s;
            if (trial >= 0) t[trial] = (System.nanoTime() - t0) / (double) n; }
        Arrays.sort(t); return t[2];
    }
    static final Object LOCK = new Object();
    static long audits(boolean sleepInside) throws InterruptedException {       // 4 threads for 1 s: how many audits finish?
        AtomicLong done = new AtomicLong(); long end = System.currentTimeMillis() + 1_000; List<Thread> ts = new ArrayList<>();
        for (int w = 0; w < 4; w++) ts.add(new Thread(() -> { try { while (System.currentTimeMillis() < end) {
            if (sleepInside) { synchronized (LOCK) { Thread.sleep(15); done.incrementAndGet(); } }          // the "slow call" holds the lock
            else { Thread.sleep(15); synchronized (LOCK) { done.incrementAndGet(); } } } } catch (InterruptedException e) { } }));   // only the shared update is locked
        for (Thread t : ts) t.start(); for (Thread t : ts) t.join(); return done.get();
    }
    public static void main(String[] a) throws Exception {
        for (String s : IN) if (slow(s) != fast(s)) throw new AssertionError(s);
        if (sumBoxed(10_000) != sumPrimitive(10_000)) throw new AssertionError();
        double rs = nsPerOp(i -> slow(IN[i & 3]) ? 1 : 0, 300_000), rf = nsPerOp(i -> fast(IN[i & 3]) ? 1 : 0, 300_000);
        System.out.printf("1) email check: String.matches %.0f ns, precompiled Pattern %.0f ns (%.1fx faster)%n", rs, rf, rs / rf);
        double bs = nsPerOp(i -> sumBoxed(10_000), 2_000), bp = nsPerOp(i -> sumPrimitive(10_000), 2_000);
        System.out.printf("2) sum of 10,000 values: boxed List<Long> %.1f µs, primitive loop %.1f µs (%.0fx faster)%n", bs / 1e3, bp / 1e3, bs / bp);
        long in = audits(true), out = audits(false);
        System.out.printf("3) 4 threads, 1 s, a 15 ms call each time: sleep inside the lock %d audits, outside it %d audits (%.1fx)%n", in, out, (double) out / in);
    }
}
```

Real output (JDK 21):

```text
1) email check: String.matches 276 ns, precompiled Pattern 49 ns (5.7x faster)
2) sum of 10,000 values: boxed List<Long> 77.1 µs, primitive loop 2.8 µs (28x faster)
3) 4 threads, 1 s, a 15 ms call each time: sleep inside the lock 69 audits, outside it 266 audits (3.9x)
```

**Over 7 runs:**
- **A precompiled `Pattern`:** `String.matches` took 192–276 ns per call against 35–51 ns (4.9–6.4x). The fix is a `static final Pattern`. The same trap hides in `String.split` with a regex longer than one character and in `replaceAll`, as I know them.
- **Primitives instead of boxes:** 60.9–77.1 µs against 2.5–2.8 µs for 10,000 values (24–28x): no `Long` objects, no `ArrayList` growth, nothing for GC.
- **Keep slow calls out of locks:** 4 threads that each needed a 15 ms call finished 69–70 audits in 1 s with the call inside the lock (one at a time, about 1000 ÷ 15) and 264–267 with only the shared update locked (3.8–3.9x, close to 4 threads × 66).

## 6. Where this bites in a backend
> **In one line:** the same few patterns cause most incidents.
>
> **Picture:** the pager's greatest hits.

- **A pool exhausted by a slow dependency:** every request thread sits in a socket read (RUNNABLE, inside the socket's `read`) with no read timeout ([Day 57](day-57-tcp-sockets-in-java.md)). A thread dump shows it in seconds.
- **A lock around I/O:** a `synchronized` cache refresh that calls a remote service, and every caller is BLOCKED on one address.
- **Connection pool waits:** threads WAITING ("parking") inside the pool's borrow method; the pool is too small or connections leak.
- **Unbounded caches and static maps:** the leak in section 3; also listeners never removed, and `ThreadLocal`s on pooled threads.
- **Regex and formatting in hot paths:** `String.format`, `matches`, `split`, and log messages built by concatenation even when the level is off.
- **Virtual threads:** `jcmd <pid> Thread.print` shows platform threads; `jcmd <pid> Thread.dump_to_file` also writes virtual threads, as I know it (the command is in this JDK's `jcmd help`; I didn't run it).

## 7. Java built-ins used today, explained
> **In one line:** the APIs and commands from the three programs.
>
> **Picture:** the toolbox, one drawer at a time.

- **`jcmd <pid> Thread.print`:** the thread dump (`jstack <pid>` gives the same, as I know it). `kill -3 <pid>` makes the JVM print one to its standard output.
- **`ThreadMXBean`** (`ManagementFactory.getThreadMXBean()`): `findDeadlockedThreads`, `getThreadInfo(ids, lockedMonitors, lockedSynchronizers)` with the lock's name and owner. The `com.sun.management` version adds `getCurrentThreadAllocatedBytes`, which is -1 for a thread that has ended.
- **`jcmd <pid> GC.class_histogram`:** live objects per class, after a full GC (a pause, so take care on a big production heap). `GC.heap_dump` writes a full `.hprof` file.
- **Starting JFR:** at launch with `-XX:StartFlightRecording=settings=profile,filename=x.jfr` (add `duration=60s`, or `maxage`/`maxsize` for a continuous ring buffer), or on a live JVM with `jcmd <pid> JFR.start`. `JFR.dump` writes what is buffered so far and `JFR.stop` ends it. The settings are `default` (less detail, lower cost) or `profile` (more detail).
- **Reading a recording:** the `jfr` tool that ships with the JDK (`jfr summary x.jfr`, `jfr print --events jdk.ExecutionSample x.jfr`), JDK Mission Control (a separate download), or `jdk.jfr.consumer.RecordingFile` as in `Profile`. Each `RecordedEvent` has a type, a duration, a thread and a stack trace.
- **`-Xlog:gc`** prints one line per collection with its pause time.

## 8. Common mistakes
> **In one line:** ways to look at the right data and still get it wrong.
>
> **Picture:** reading the CCTV upside down.

- Taking one thread dump. One dump is a moment; take 2–3 a few seconds apart and look for what doesn't move.
- Blaming the top frame (`Arrays.copyOf`, `Pattern.compile`, `HashMap.resize`) instead of the first frame in your code that called it.
- Using `findMonitorDeadlockedThreads` and missing `ReentrantLock` deadlocks.
- Reading idle pool threads ("parking" in `take`) as a problem.
- Ranking allocation by type: the types changed order between my runs; the stacks didn't.
- Expecting a starved thread to show up as a lock wait: the event is written only when the wait ends (section 4's first run).
- Running `GC.class_histogram` or a heap dump on a large production heap at peak: both pause the application while they work.
- Trusting someone else's JFR overhead figure instead of measuring your own service.
- Forgetting that `jcmd` must run as the same OS user as the JVM, and inside the same container.

## 9. Every-corner checklist
> **In one line:** what to say before the interviewer asks.
>
> **Picture:** the incident runbook's first page.

- Which process? `jps -l`, or `jcmd` with no arguments, lists the JVMs.
- Hang: 3 thread dumps 5 s apart; look for BLOCKED and "Found one Java-level deadlock".
- CPU: JFR for 30–60 s with profile settings, or 3 dumps and compare the RUNNABLE stacks.
- Memory: `GC.heap_info`, two histograms minutes apart, then a heap dump; if the process is bigger than the heap, check native memory (`-XX:NativeMemoryTracking=summary` and `jcmd <pid> VM.native_memory`).
- GC: `-Xlog:gc*` or JFR's GC events; the allocation rate is often the real cause.
- Lock waits: JFR's `jdk.JavaMonitorEnter` (synchronized) and `jdk.ThreadPark` (java.util.concurrent), each with a 10 ms (profile) or 20 ms (default) threshold.
- I/O waits: JFR's socket and file read and write events, with the same thresholds.
- Keep a continuous JFR recording (a ring buffer) in production, so you can `JFR.dump` after an incident.

## 10. Interview questions with answers
> **In one line:** short answers, with the numbers from today's runs.
>
> **Picture:** flash cards.

1. **What is a thread dump and when do you take one?** Every thread's state and stack at one moment; for hangs, high CPU and slow requests; take several a few seconds apart.
2. **BLOCKED vs WAITING?** BLOCKED waits to enter a `synchronized` monitor; WAITING waits to be woken (`wait`, `park`, `join`) with no timeout.
3. **How do you find a deadlock?** The thread dump prints "Found one Java-level deadlock" with the cycle; in code, `ThreadMXBean.findDeadlockedThreads`, which also found the `ReentrantLock` cycle that `findMonitorDeadlockedThreads` missed.
4. **How do you prevent one?** One global lock order, `tryLock` with a timeout, or a design with less locking.
5. **CPU is at 100%. What do you do?** Record JFR or take a few thread dumps; group the samples by the first frame in your own code; fix the top one and measure again.
6. **Memory grows until the process is killed.** Compare class histograms over time to find the growing class, then take a heap dump to find who holds it; check native memory if the heap looks fine.
7. **What is JFR, and is it safe in production?** A recorder built into the JVM, designed to run in production. Here, the detailed profile settings cost 3.6–12.8% on an allocation-heavy loop; measure your own service.
8. **How do you profile without a restart?** `jcmd <pid> JFR.start duration=60s filename=x.jfr`, as in section 4.
9. **Why not optimise the top frame?** It's usually a JDK method; the fix is in the caller that uses it badly.
10. **What did today's fixes gain?** A precompiled regex 4.9–6.4x, primitives instead of boxed values 24–28x, and a slow call moved out of a lock 3.8–3.9x more work done.

## 11. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the pager going off.

1. **All requests time out and CPU is near 0.** Three thread dumps: are the request threads BLOCKED on one lock, WAITING in a connection pool, or in socket reads with no timeout?
2. **CPU jumped to 100% after a release.** Record JFR for 60 s and compare the top methods (by your own first frame) with the previous version.
3. **The heap after each full GC keeps rising over a day.** Histograms an hour apart: a class that grows steadily is the leak; a heap dump shows the path from a GC root (often a static map or cache).
4. **p99 latency spikes every few minutes.** GC logs or JFR's GC events: long pauses or many collections. Check the allocation rate before tuning the collector.
5. **Two services deadlock only under load.** A thread dump while stuck names both locks in the cycle; fix the lock order.
6. **The pod is killed for memory, but the heap is only half full.** Native memory: thread stacks, direct buffers, metaspace; turn on native memory tracking.

## 12. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on reading dumps, histograms and profiles; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-58-practice-problems.md](day-58-practice-problems.md).

Quick revision:
- Hang: 2–3 thread dumps; look for BLOCKED, WAITING and "Found one Java-level deadlock".
- CPU: JFR on the live process; group by your first frame, not the top frame.
- Leak: diff class histograms, then take a heap dump.
- `findDeadlockedThreads` (not the monitor-only one) finds `ReentrantLock` cycles too.
- Lock waits are recorded when they end; starved threads stay invisible until then.
- Measure JFR's cost on your own service; the fixes here gave 4.9–6.4x, 24–28x and 3.8–3.9x.
