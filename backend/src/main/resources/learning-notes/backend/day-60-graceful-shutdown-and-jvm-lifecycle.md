# Backend Day 60: Graceful Shutdown and the JVM Lifecycle (how a Java process ends and what runs when it does: normal exit, `System.exit`, an uncaught exception, `halt`, daemon and non-daemon threads, SIGTERM, SIGKILL, slow and broken shutdown hooks, each tried in a real child JVM; what `shutdown`, `shutdownNow` and `close` do to an `ExecutorService`'s queued and running tasks; and an HTTP server stopped three ways while clients keep calling it)

**Goal:**
- Know exactly what runs when a JVM stops: `finally` blocks, shutdown hooks, nothing at all, and which exit code the orchestrator sees.
- Stop a service without failing the requests it has already accepted: stop taking new work, let in-flight work finish within a deadline, release resources in reverse order, then exit.
- Know the thread-pool calls: `shutdown`, `shutdownNow`, `awaitTermination`, `close`, and why a task that ignores interrupts defeats all of them.
- Ready for: "What happens when Kubernetes stops your pod?", "Does `finally` run on `System.exit`?", "What's exit code 137?", "How do you shut down a thread pool properly?", "Why did our deploys cause a burst of 502s?", "Our pod always takes 30 s to stop. Why?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Signals were sent with `Process.destroy()` (SIGTERM on Linux) and `destroyForcibly()` (SIGKILL), as the JDK documents them for Unix, as I know it.
- `Lifecycle` starts 12 child JVMs and reports what each printed and its exit code. Its output was the same on 6 runs (md5 `8ae7b445`); the pasted output is a 7th. Times are printed in coarse buckets ("under 1.5 s", "about 3 s") so they don't change between runs.
- `ExecShutdown` uses real threads and real time but coordinates them with a latch and prints times in buckets; its output was the same on 6 runs (md5 `9869aa28`), and the pasted output is a 7th.
- `Drain` uses real threads, sockets and time; its ranges come from 7 runs (6 before the build plus the one pasted).
- What I say about Kubernetes, Spring Boot and load balancers is as I know them; none of them was run.
- **Things I changed after a run:**
  - My first `Lifecycle` read each child's output through a pipe. Every child stopped by a signal then seemed to print only "ready", as if no hook ran, although the slow hook's 3 s delay showed it had. The cause: `Process.destroy()` closes the parent's ends of the child's pipes, so later output was lost. I redirected the child's output to files and read them after it exited; the hooks' lines then appeared.
  - In that first version, a child kept alive by a non-daemon thread was killed with SIGKILL after 5 s, which hid what a polite stop does. It now gets SIGTERM first (and SIGKILL only if it is still alive 5 s later).
- **What the runs showed:**
  - **SIGTERM runs shutdown hooks but not `finally` blocks:** the main thread, asleep inside `try`, never reached its `finally`; the hook ran and the exit code was 143 (128 + 15). SIGKILL (137) and `halt` ran neither.
  - **`System.exit` skips `finally` too:** exit code 3, the hook ran, the `finally` didn't. An uncaught exception in `main` did run `finally`, then the hook, with exit code 1.
  - **A hook decides how long shutdown takes, and can make it hang:** a 3 s hook delayed exit by about 3 s; a SIGKILL 1 s after SIGTERM cut it off mid-way; a hook that called `System.exit` never finished, and the JVM stayed up until it was killed 5 s later.
  - **`shutdownNow` interrupts; it doesn't stop:** it returned the 4 queued tasks and interrupted the 2 running ones, but a task that ignored interrupts kept the pool from terminating within the 1 s wait.
  - **Waiting for in-flight requests decides whether they fail:** `HttpServer.stop(0)` failed 8 requests that were already being handled (their handlers kept running after `stop` returned); `stop(3)` returned after 138–146 ms, when they had finished, and failed none.
- Builds on backend [Day 21](day-21-docker-deploy.md) (containers, probes and rolling updates), [Day 26](day-26-performance-pools-virtual-threads.md) (thread pools), [Day 29](day-29-resilience-patterns.md) (timeouts and retries), [Day 34](day-34-java-memory-model-concurrency.md) (interrupts), [Day 55](day-55-packaging-and-running-java.md) (running Java) and [Day 59](day-59-backpressure-and-bounded-queues.md) (load shedding).

---

## 1. Simple explanation
> **In one line:** a process can be asked to stop (SIGTERM), told to stop at once (SIGKILL), or stop itself; a graceful shutdown uses the time between "asked" and "killed" to finish what it started and refuse what it hasn't.
>
> **Picture:** closing a restaurant: lock the front door, let the people already eating finish, wash up, turn off the lights. If the landlord cuts the power, nobody finishes.

| How the JVM ends | `finally` in the running thread | Shutdown hooks | Exit code (seen today) |
|---|---|---|---|
| `main` returns, no non-daemon threads left | yes | yes | 0 |
| `System.exit(3)` | no | yes | 3 |
| uncaught exception in `main` | yes | yes | 1 |
| SIGTERM (`kill`, `docker stop`, Kubernetes) | no (unless the thread is woken) | yes | 143 |
| SIGKILL (`kill -9`, grace period over, out of memory killer) | no | no | 137 |
| `Runtime.halt(5)` | no | no | 5 |

**The rule that explains it all:** hooks are the only code guaranteed a chance to run on a polite stop, and nothing runs on a forced one, so design for both: clean up in hooks (or in the framework's lifecycle, which uses a hook), and keep state on disk consistent so a kill loses only work in progress.

## 2. Key definitions
> **In one line:** the words used whenever services start and stop.
>
> **Picture:** the restaurant's closing-time vocabulary.

- **Signal:** a message from the operating system to a process. **SIGTERM (15):** "please stop"; the JVM starts its shutdown sequence. **SIGKILL (9):** the process is removed at once; it can't be caught. **SIGINT (2):** Ctrl+C, which the JVM handles like SIGTERM, as I know it (not tried today).
- **Exit code:** 0 for success; a program's own code from `System.exit(n)`; 128 + n when killed by signal n (143 for SIGTERM, 137 for SIGKILL), as shells and container runtimes report it.
- **Shutdown hook:** a `Thread` registered with `Runtime.addShutdownHook`; the JVM starts all hooks when it begins shutting down and waits for them to finish. Their order is not specified.
- **Daemon thread:** a thread that doesn't keep the JVM alive. The JVM exits when only daemon threads remain.
- **Graceful shutdown:** stop accepting new work, finish in-flight work within a deadline, release resources, exit. **Drain:** the "finish in-flight work" part.
- **Grace period:** how long the orchestrator waits after SIGTERM before SIGKILL (30 s by default in Kubernetes, as I know it).
- **Readiness:** whether an instance should receive traffic. Failing it during shutdown takes the instance out of the load balancer.
- **Interrupt:** a flag set on a thread (`Thread.interrupt()`); blocking calls like `sleep` and `take` throw `InterruptedException` when it is set. Code that never blocks or checks the flag can't be interrupted.

## 3. How a JVM ends (12 child JVMs)
> **In one line:** start a child JVM per case, stop it in a different way, and read back what it printed and its exit code.
>
> **Picture:** twelve restaurants closed twelve ways, with a note-taker inside each.

Each child registers one shutdown hook that prints "hook started" and "hook finished", then prints "ready" and does its case inside `try { ... } finally { print "finally ran" }`. The parent waits for "ready", then (for the signal cases) waits 300 ms and sends the signal. Children write to files, because `destroy()` closes the pipes (see "Things I changed").

```java
import java.io.*; import java.util.*; import java.util.concurrent.*;
public class Lifecycle {                                                        // how a JVM ends: each case runs in a child JVM and the parent reports what ran
    static void say(String s) { System.out.println(s); System.out.flush(); }
    static void child(String mode) throws Exception {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            say("hook started");
            try {
                if (mode.equals("slow-hook") || mode.equals("slow-hook-killed")) Thread.sleep(3_000);
                if (mode.equals("exit-in-hook")) System.exit(9);
                if (mode.equals("hook-throws")) throw new IllegalStateException("boom in hook");
            } catch (InterruptedException e) { say("hook interrupted"); }
            say("hook finished");
        }));
        try {
            say("ready");
            switch (mode) {
                case "return" -> {}
                case "exit-3" -> System.exit(3);
                case "throw" -> throw new RuntimeException("uncaught in main");
                case "halt-5" -> Runtime.getRuntime().halt(5);
                case "non-daemon-thread", "daemon-thread" -> { Thread t = new Thread(() -> { try { Thread.sleep(60_000); } catch (InterruptedException e) {} }); t.setDaemon(mode.equals("daemon-thread")); t.start(); }
                default -> Thread.sleep(60_000);                                // wait to be signalled
            }
            say("main finished");
        } finally { say("finally ran"); }
    }
    static String parent(String mode) throws Exception {
        File out = File.createTempFile("life-" + mode, ".out"), err = File.createTempFile("life-" + mode, ".err");   // files, because destroy() closes the parent's pipes
        Process p = new ProcessBuilder("java", "-cp", System.getProperty("java.class.path"), "Lifecycle", "child", mode).redirectOutput(out).redirectError(err).start();
        while (p.isAlive() && !new String(java.nio.file.Files.readAllBytes(out.toPath())).contains("ready")) Thread.sleep(10);
        long t0 = System.nanoTime(); String action = "";
        switch (mode) {
            case "sigterm", "slow-hook", "exit-in-hook", "hook-throws" -> { Thread.sleep(300); p.destroy(); action = "SIGTERM"; }
            case "sigkill" -> { Thread.sleep(300); p.destroyForcibly(); action = "SIGKILL"; }
            case "slow-hook-killed" -> { Thread.sleep(300); p.destroy(); Thread.sleep(1_000); p.destroyForcibly(); action = "SIGTERM, SIGKILL 1 s later"; }
        }
        if (!p.waitFor(5, TimeUnit.SECONDS)) {
            if (action.isEmpty()) { action = "alive after 5 s: SIGTERM"; p.destroy(); if (!p.waitFor(5, TimeUnit.SECONDS)) { action += ", alive 5 s more: SIGKILL"; p.destroyForcibly(); p.waitFor(); } }
            else { action += "; alive 5 s later: SIGKILL"; p.destroyForcibly(); p.waitFor(); }
        }
        double secs = (System.nanoTime() - t0) / 1e9;
        List<String> lines = java.nio.file.Files.readAllLines(out.toPath()); String stderr = java.nio.file.Files.readString(err.toPath());
        out.delete(); err.delete();
        String when = secs < 1.5 ? "under 1.5 s" : String.format("about %.0f s", secs);
        return String.format("%-18s %-38s exit %3d after %-11s printed %s; stderr: %s", mode, action.isEmpty() ? "(nothing sent)" : action, p.exitValue(), when,
            String.join(", ", lines), stderr.contains("Exception") ? "a stack trace" : stderr.isBlank() ? "nothing" : "other text");
    }
    public static void main(String[] a) throws Exception {
        if (a.length > 0) { child(a[1]); return; }
        System.out.println("each line: a child JVM with one shutdown hook, a try/finally around main's work, and what the parent did");
        for (String m : List.of("return", "exit-3", "throw", "halt-5", "daemon-thread", "non-daemon-thread", "sigterm", "sigkill", "slow-hook", "slow-hook-killed", "hook-throws", "exit-in-hook"))
            System.out.println("  " + parent(m));
    }
}
```

Real output (JDK 21):

```text
each line: a child JVM with one shutdown hook, a try/finally around main's work, and what the parent did
  return             (nothing sent)                         exit   0 after under 1.5 s printed ready, main finished, finally ran, hook started, hook finished; stderr: nothing
  exit-3             (nothing sent)                         exit   3 after under 1.5 s printed ready, hook started, hook finished; stderr: nothing
  throw              (nothing sent)                         exit   1 after under 1.5 s printed ready, finally ran, hook started, hook finished; stderr: a stack trace
  halt-5             (nothing sent)                         exit   5 after under 1.5 s printed ready; stderr: nothing
  daemon-thread      (nothing sent)                         exit   0 after under 1.5 s printed ready, main finished, finally ran, hook started, hook finished; stderr: nothing
  non-daemon-thread  alive after 5 s: SIGTERM               exit 143 after about 5 s   printed ready, main finished, finally ran, hook started, hook finished; stderr: nothing
  sigterm            SIGTERM                                exit 143 after under 1.5 s printed ready, hook started, hook finished; stderr: nothing
  sigkill            SIGKILL                                exit 137 after under 1.5 s printed ready; stderr: nothing
  slow-hook          SIGTERM                                exit 143 after about 3 s   printed ready, hook started, hook finished; stderr: nothing
  slow-hook-killed   SIGTERM, SIGKILL 1 s later             exit 137 after under 1.5 s printed ready, hook started; stderr: nothing
  hook-throws        SIGTERM                                exit 143 after under 1.5 s printed ready, hook started; stderr: a stack trace
  exit-in-hook       SIGTERM; alive 5 s later: SIGKILL      exit 137 after about 5 s   printed ready, hook started; stderr: nothing
```

**What it shows:**
- **`return`** and **`daemon-thread`:** everything runs, in order: main's work, `finally`, then the hook; exit 0. The daemon thread asleep for 60 s didn't keep the JVM alive.
- **`non-daemon-thread`:** main finished and its `finally` ran, but the JVM stayed up for 5 s because a normal thread was still sleeping. Forgetting `setDaemon(true)` (or a pool's threads, which are non-daemon by default) is the classic "my program doesn't exit". SIGTERM then ran the hook and the exit code was 143.
- **`exit-3`:** `System.exit` starts the shutdown sequence from inside `try`, and never returns, so `finally` didn't run; the hook did.
- **`throw`:** an uncaught exception unwinds the stack (so `finally` ran), prints a stack trace, and the JVM exits with 1 after the hooks.
- **`halt-5`:** `Runtime.halt` skips everything; only the exit code says what happened.
- **`sigterm`:** the hook ran; `finally` didn't. The main thread was asleep in `Thread.sleep` and nobody interrupted it; the JVM ran the hooks and then stopped. If cleanup must happen, put it in a hook (or have the hook interrupt the worker and wait for it).
- **`sigkill`:** nothing ran; exit 137. This is also what a container gets when it uses more memory than its limit, or when the grace period runs out.
- **`slow-hook`:** a 3 s hook delayed the exit by about 3 s. **`slow-hook-killed`:** with SIGKILL 1 s after SIGTERM, the hook started and never finished. Hooks share the grace period with everything else.
- **`hook-throws`:** the exception was printed and the hook ended, but the JVM still completed its shutdown and exited with 143, like a plain SIGTERM. Other hooks, if any, would still run.
- **`exit-in-hook`:** a hook that calls `System.exit` never finished, and the JVM stayed up until the parent killed it 5 s later. Calling `exit` during shutdown waits for the shutdown in progress, which is waiting for this hook, as I understand the documented behaviour. Never call `System.exit` from a hook (or from code a hook calls).

## 4. Stopping a thread pool
> **In one line:** `shutdown` stops new tasks and lets queued ones run; `shutdownNow` also returns the queued tasks and interrupts the running ones; neither can stop a task that ignores interrupts.
>
> **Picture:** closing the kitchen: stop taking orders and cook what's on the rail (`shutdown`), or bin the order slips and shout "stop" at the cooks (`shutdownNow`); a cook wearing headphones keeps cooking.

A pool of 2 threads gets 6 tasks of 300 ms each (they sleep, so an interrupt wakes them); the stop call happens when 2 are running and 4 are queued. "Stubborn" replaces one task with a 1.5 s busy loop that never checks the interrupt flag.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class ExecShutdown {                                                     // what each way of stopping an ExecutorService does to queued and running tasks
    static String run(String how) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(2); AtomicInteger finished = new AtomicInteger(), interrupted = new AtomicInteger(); CountDownLatch bothRunning = new CountDownLatch(2);
        AtomicBoolean stubbornStop = new AtomicBoolean();
        Runnable polite = () -> { bothRunning.countDown(); try { Thread.sleep(300); finished.incrementAndGet(); } catch (InterruptedException e) { interrupted.incrementAndGet(); } };
        Runnable stubborn = () -> { bothRunning.countDown(); long end = System.nanoTime() + 1_500_000_000L; while (System.nanoTime() < end && !stubbornStop.get()) { } finished.incrementAndGet(); };   // ignores interrupts
        if (how.contains("stubborn")) ex.submit(stubborn); else ex.submit(polite);
        for (int i = 0; i < 5; i++) ex.submit(polite);                          // 1 + 5 tasks on 2 threads: 2 run, 4 wait in the queue
        bothRunning.await(); long t0 = System.nanoTime(); String extra = "";
        boolean rejected = false;
        switch (how) {
            case "shutdown()" -> ex.shutdown();
            case "shutdownNow()" -> extra = ", returned " + ex.shutdownNow().size() + " queued tasks";
            case "shutdownNow(), stubborn task" -> extra = ", returned " + ex.shutdownNow().size() + " queued tasks";
            case "close()" -> ex.close();
        }
        try { ex.submit(polite); } catch (RejectedExecutionException e) { rejected = true; }
        boolean terminated = ex.awaitTermination(1, TimeUnit.SECONDS);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        String r = String.format("%-30s finished %d, interrupted %d%s; new task rejected: %s; terminated within 1 s of awaiting: %s; elapsed %s",
            how, finished.get(), interrupted.get(), extra, rejected, terminated, ms < 450 ? "under 0.45 s" : ms < 1_100 ? "0.45-1.1 s" : "over 1.1 s");
        stubbornStop.set(true); ex.awaitTermination(5, TimeUnit.SECONDS);
        return r;
    }
    public static void main(String[] a) throws Exception {
        System.out.println("a pool of 2 threads; 6 tasks of 300 ms (sleeping, so interruptible); 2 are running when we stop it");
        for (String how : List.of("shutdown()", "shutdownNow()", "shutdownNow(), stubborn task", "close()")) System.out.println("  " + run(how));
    }
}
```

Real output (JDK 21):

```text
a pool of 2 threads; 6 tasks of 300 ms (sleeping, so interruptible); 2 are running when we stop it
  shutdown()                     finished 6, interrupted 0; new task rejected: true; terminated within 1 s of awaiting: true; elapsed 0.45-1.1 s
  shutdownNow()                  finished 0, interrupted 2, returned 4 queued tasks; new task rejected: true; terminated within 1 s of awaiting: true; elapsed under 0.45 s
  shutdownNow(), stubborn task   finished 0, interrupted 1, returned 4 queued tasks; new task rejected: true; terminated within 1 s of awaiting: false; elapsed 0.45-1.1 s
  close()                        finished 6, interrupted 0; new task rejected: true; terminated within 1 s of awaiting: true; elapsed 0.45-1.1 s
```

**What it shows:**
- **`shutdown()`** finished all 6 tasks (in the 0.45–1.1 s bucket; three rounds of 300 ms is 0.9 s) and rejected a new one at once (`RejectedExecutionException`).
- **`shutdownNow()`** returned the 4 queued tasks as a list (they never ran, so you must decide what to do with them: run them elsewhere, save them, or log them), and interrupted the 2 running ones, which ended at once.
- **A stubborn task wins:** with the busy loop running, `shutdownNow` interrupted the other task but the pool did not terminate within the 1 s `awaitTermination`. Long-running loops must check `Thread.currentThread().isInterrupted()` (or a stop flag) to be stoppable.
- **`close()`** (on `ExecutorService` since JDK 19) is `shutdown` plus waiting until everything has finished; it finished all 6 and blocked until they were done (the same 0.45–1.1 s bucket). It suits try-with-resources; it is not a deadline.
- **The usual pattern:** `shutdown()`, then `awaitTermination(deadline)`, then `shutdownNow()` if it didn't finish, then a short `awaitTermination` again and log whatever is still running.

## 5. Draining an HTTP server (timed)
> **In one line:** close the listening socket, let in-flight requests finish within a deadline, and tell late callers to go elsewhere; stopping at once fails the requests you had already accepted.
>
> **Picture:** lock the front door but let the diners finish; a host at the door tells new arrivals the restaurant next door is open.

The JDK's built-in `HttpServer` with a handler that takes 200 ms, and 8 client threads sending requests one after another for 2 s (pausing 20 ms after an error or a 503). Shutdown begins at 1 s, three ways:
- **`stop(0)`:** close at once.
- **`stop(3)`:** close the listening socket, then wait up to 3 s for running handlers.
- **Drain, then `stop(3)`:** answer new requests with 503 and `Connection: close` for 300 ms (the time a load balancer needs to notice), then `stop(3)`.

"Sent before" are requests sent before shutdown began; "sent after" includes requests to a server that has closed its socket. A warm-up trial runs first and isn't printed.

```java
import com.sun.net.httpserver.*; import java.net.*; import java.net.http.*; import java.time.Duration; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class Drain {                                                            // shutting down an HTTP server while clients keep calling it (timed; numbers vary run to run)
    static final int WORK_MS = 200, CLIENTS = 8;
    static String trial(String how) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); ExecutorService pool = Executors.newFixedThreadPool(16);
        AtomicBoolean draining = new AtomicBoolean(); AtomicInteger inFlight = new AtomicInteger();
        server.createContext("/", ex -> {
            if (draining.get()) { ex.getResponseHeaders().add("Connection", "close"); ex.sendResponseHeaders(503, -1); ex.close(); return; }   // tell the caller to go elsewhere
            inFlight.incrementAndGet();
            try { Thread.sleep(WORK_MS); byte[] b = "ok".getBytes(); ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { ex.close(); inFlight.decrementAndGet(); }
        });
        server.setExecutor(pool); server.start(); int port = server.getAddress().getPort();
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
        AtomicLong shutdownAt = new AtomicLong(Long.MAX_VALUE); long t0 = System.nanoTime();
        AtomicInteger okBefore = new AtomicInteger(), cutBefore = new AtomicInteger(), okAfter = new AtomicInteger(), unavailable = new AtomicInteger(), refused = new AtomicInteger();
        Thread[] ts = new Thread[CLIENTS];
        for (int i = 0; i < CLIENTS; i++) { ts[i] = new Thread(() -> {
            while (System.nanoTime() - t0 < 2_000_000_000L) {
                long sent = System.nanoTime(); boolean before = sent < shutdownAt.get();
                try {
                    HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).timeout(Duration.ofSeconds(3)).build(), HttpResponse.BodyHandlers.ofString());
                    if (r.statusCode() == 503) { unavailable.incrementAndGet(); try { Thread.sleep(20); } catch (InterruptedException e) {} }
                    else if (before) okBefore.incrementAndGet(); else okAfter.incrementAndGet();
                } catch (Exception e) {
                    if (before) cutBefore.incrementAndGet(); else refused.incrementAndGet();
                    try { Thread.sleep(20); } catch (InterruptedException ie) {}
                }
            } }); ts[i].start(); }
        Thread.sleep(1_000);
        long s0 = System.nanoTime(); shutdownAt.set(s0); int inFlightAtStart = inFlight.get();
        switch (how) {
            case "stop(0)" -> server.stop(0);
            case "stop(3)" -> server.stop(3);
            case "drain, then stop(3)" -> { draining.set(true); Thread.sleep(300); server.stop(3); }   // 300 ms: time for a load balancer to notice
        }
        long stopMs = (System.nanoTime() - s0) / 1_000_000; int leftRunning = inFlight.get();
        pool.shutdown(); pool.awaitTermination(5, TimeUnit.SECONDS);
        for (Thread t : ts) t.join();
        return String.format("%-20s shutdown took %,5d ms; in flight when it began %d, still running when it returned %d | sent before: ok %,4d, failed %,3d | sent after: ok %,3d, 503 %,4d, failed %,5d",
            how, stopMs, inFlightAtStart, leftRunning, okBefore.get(), cutBefore.get(), okAfter.get(), unavailable.get(), refused.get());
    }
    public static void main(String[] a) throws Exception {
        System.out.printf("%d clients call a server whose handler takes %d ms, for 2 s; shutdown starts at 1 s%n", CLIENTS, WORK_MS);
        trial("stop(3)");                                                       // warm-up, not printed
        for (String how : List.of("stop(0)", "stop(3)", "drain, then stop(3)")) System.out.println("  " + trial(how));
    }
}
```

Real output (JDK 21):

```text
8 clients call a server whose handler takes 200 ms, for 2 s; shutdown starts at 1 s
  stop(0)              shutdown took     0 ms; in flight when it began 8, still running when it returned 8 | sent before: ok   32, failed   8 | sent after: ok   0, 503    0, failed   376
  stop(3)              shutdown took   138 ms; in flight when it began 8, still running when it returned 0 | sent before: ok   40, failed   0 | sent after: ok   0, 503    0, failed   336
  drain, then stop(3)  shutdown took   300 ms; in flight when it began 8, still running when it returned 0 | sent before: ok   40, failed   0 | sent after: ok   0, 503   48, failed   264
```

**What 7 runs showed:**
- **`stop(0)` failed requests it had already accepted:** 8 failed among those sent before shutdown, in every run, and 8 handlers were still running when `stop` returned. Those handlers did their work (imagine a payment) but the client saw an error, so it will retry: the work is done twice unless the operation is idempotent.
- **`stop(3)` waited for them:** it returned after 138–146 ms, once the handlers had finished, with 0 failed among requests sent before shutdown in every run. It waits only as long as needed, not the full 3 s.
- **Draining turned late requests into 503s:** 47–48 requests got a quick 503 they can retry elsewhere, instead of an error after a connection attempt, and in-flight requests still finished (0 failed). Its shutdown took 300 ms in every run: the 300 ms drain wait, after which `stop(3)` found no handler still running.
- **Requests sent after the socket closed failed in every design** (376 with `stop(0)`, 328–336 with `stop(3)`, 261–272 when draining first). That is the real problem in production: the load balancer keeps sending traffic for a while after shutdown begins. The fix is not in the server: fail readiness and wait before closing the socket (section 6), so traffic has gone elsewhere when the socket closes.
- **The pool is separate:** `HttpServer.stop` doesn't stop the executor you gave it; the program shuts it down afterwards. Forget that and its non-daemon threads keep the JVM alive (section 3).

## 6. The whole sequence in production
> **In one line:** fail readiness, wait for the load balancer, stop accepting, drain, stop background work, flush, close pools, exit, all inside the grace period.
>
> **Picture:** the restaurant's closing checklist, timed against the landlord's watch.

**What happens when Kubernetes stops a pod, as I know it:**
1. The pod is marked terminating; at the same time, its endpoints start being removed from Services and load balancers, which takes a few seconds to reach everyone.
2. A `preStop` hook runs if configured (often `sleep 5–10`), so traffic stops arriving before the app begins to shut down.
3. SIGTERM is sent to the container's main process (PID 1). If PID 1 is a shell script that doesn't pass signals on, Java never gets it (use `exec java ...`).
4. The app shuts down gracefully. If it is still running when the grace period (30 s by default, counted from the start, including `preStop`) ends, it gets SIGKILL: exit 137.

**Inside the app, in order:**

| Step | Why | Example |
|---|---|---|
| Fail readiness / return 503 | late requests go elsewhere | flip a flag; health endpoint returns 503 |
| Stop accepting connections | no new work | `HttpServer.stop(n)`; Spring Boot's `server.shutdown=graceful` |
| Drain in-flight requests (deadline) | don't fail accepted work | `stop(3)` returned when handlers finished |
| Stop consumers and schedulers | no new background work | pause Kafka consumers; commit offsets of finished messages |
| Flush buffers | don't lose accepted data | async log appenders, metrics, batched writes |
| Close pools and clients (reverse of start order) | release connections cleanly | DB pool, HTTP clients, executors |
| Exit 0 | the orchestrator sees success | let `main` return, or `System.exit(0)` outside hooks |

- **Budget the deadline:** each step gets part of the grace period, and the total must end before SIGKILL with a margin; a step that overruns is skipped, not waited for forever (the `exit-in-hook` case shows what "forever" looks like).
- **Spring Boot**, as I know it, does this with `server.shutdown=graceful` and `spring.lifecycle.timeout-per-shutdown-phase` (30 s by default), stopping `SmartLifecycle` beans in reverse phase order from its own shutdown hook.
- **Idempotency covers the rest:** a SIGKILL or a crash will happen eventually; work in progress must be safe to redo (Day 48's webhooks and the idempotency keys of LLD Day 46).

## 7. Java built-ins used today, explained
> **In one line:** the JDK pieces the three programs use.
>
> **Picture:** the tools on the closing-time checklist.

- **`Runtime.addShutdownHook(Thread)`:** registers a thread the JVM starts at shutdown. Hooks run concurrently, in no set order; keep them short, and don't register or remove hooks, or call `System.exit`, from inside one.
- **`System.exit(n)` / `Runtime.halt(n)`:** start the shutdown sequence and never return / stop at once with no hooks.
- **`Process.destroy()` / `destroyForcibly()`:** on Linux they send SIGTERM / SIGKILL, and they close the parent's pipes to the child (which cost me the first version of `Lifecycle`). `Process.waitFor(timeout)` and `exitValue()` read the result; a process killed by signal n reports 128 + n.
- **`ProcessBuilder.redirectOutput(File)`:** writes a child's output to a file, which survives the child and the parent's `destroy()`.
- **`ExecutorService.shutdown / shutdownNow / awaitTermination / close`:** section 4. `shutdownNow` returns the tasks that never started.
- **`com.sun.net.httpserver.HttpServer`:** the JDK's small HTTP server; `stop(delay)` closes the listening socket and waits up to `delay` seconds for running handlers. Its executor is yours to shut down.
- **`java.net.http.HttpClient`:** the client side of `Drain`, with a connect timeout and a per-request timeout.

## 8. Common mistakes
> **In one line:** shutdowns that lose work, hang, or never happen.
>
> **Picture:** restaurants that close badly.

- Cleaning up in `finally` and expecting it to run on SIGTERM or `System.exit`.
- A start script that runs Java as a child of a shell, so SIGTERM never reaches the JVM and every stop ends in SIGKILL after the full grace period.
- Closing the listening socket before the load balancer has stopped sending traffic (the "failed after" column).
- `stop(0)` or `shutdownNow()` first, so accepted requests or queued tasks are lost.
- Loops that never check for interrupts, so `shutdownNow` can't stop them.
- A non-daemon thread or an unclosed executor that keeps the JVM alive after `main` returns.
- `System.exit` inside a shutdown hook (it hangs), or slow network calls in hooks with no timeout.
- Committing a consumer's offsets for messages not yet processed, or not committing processed ones before exit.

## 9. Every-corner checklist
> **In one line:** what to check before saying "it shuts down gracefully".
>
> **Picture:** the closing checklist, ticked.

- Does the JVM actually receive SIGTERM (PID 1, `exec`)?
- Readiness fails first; enough delay for load balancers (or `preStop`).
- In-flight requests drain with a deadline shorter than the grace period.
- Long requests (uploads, streams, WebSockets) have their own limit or are told to reconnect.
- Background consumers stop, finish or hand back their current work, and commit progress.
- Executors: `shutdown`, wait, `shutdownNow`, wait, log stragglers.
- Buffers flushed; pools closed in reverse order of start.
- Hooks are short, have timeouts, and never call `System.exit`.
- Everything is safe to redo after a SIGKILL.
- Exit code: 0 for a clean stop; something else (and a log line) if the deadline was missed.

## 10. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **Does `finally` run on `System.exit`?** No: exit 3, the hook ran, `finally` didn't. It does run for an uncaught exception (exit 1).
2. **What do exit codes 137 and 143 mean?** Killed by SIGKILL (128 + 9) and by SIGTERM (128 + 15).
3. **What runs on SIGTERM?** Shutdown hooks, concurrently; not `finally` in threads that are still blocked. SIGKILL runs nothing.
4. **How long can shutdown take?** As long as the slowest hook: a 3 s hook delayed exit by 3 s; the orchestrator's SIGKILL at the end of the grace period cuts it off.
5. **`shutdown` vs `shutdownNow`?** `shutdown` runs the queued tasks; `shutdownNow` returns them (4 here) and interrupts running ones, which only works if they respond to interrupts.
6. **How do you shut down an HTTP server without failing requests?** Fail readiness, wait for the load balancer, then stop with a drain deadline; `stop(0)` failed 8 accepted requests, `stop(3)` none.
7. **Why do deploys cause 502s?** The instance closes its socket while load balancers still send to it; fail readiness and delay before stopping.
8. **Why doesn't my program exit after `main`?** A non-daemon thread is alive, often an executor's; shut the executor down or use daemon threads.
9. **Can a shutdown hook call `System.exit`?** No: here the hook never finished and the JVM hung until killed.
10. **What if the process is killed anyway?** Make work idempotent and state consistent on disk, so redoing it after a restart is safe.

## 11. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the deploy channel on a busy afternoon.

1. **"Every pod takes exactly 30 s to stop."** SIGTERM isn't reaching the JVM (a shell as PID 1) or a non-daemon thread keeps it alive; Kubernetes then waits the full grace period and sends SIGKILL (exit 137 in the pod's status).
2. **"Each deploy produces a burst of 502s."** The app closes its socket before the load balancer stops routing to it; add readiness failure and a `preStop` delay.
3. **"After a deploy, some orders were processed twice."** In-flight requests were cut (as with `stop(0)`), the work had been done, and clients retried; drain properly and make the operation idempotent.
4. **"Kafka consumers re-process thousands of messages after every restart."** Offsets aren't committed on shutdown; commit processed offsets in the shutdown path and stop polling first.
5. **"Logs from the last seconds before a crash are missing."** An async appender's buffer wasn't flushed; flush it in a hook, and accept that SIGKILL loses it.
6. **"Shutdown hangs until SIGKILL."** A hook blocks: a network call without a timeout, a lock held by a stopped thread, or `System.exit` in a hook.

## 12. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on exit codes, draining, pools and shutdown order; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-60-practice-problems.md](day-60-practice-problems.md).

Quick revision:
- SIGTERM: hooks run, `finally` in blocked threads doesn't, exit 143. SIGKILL: nothing, 137.
- `System.exit` skips `finally`; never call it from a hook.
- Hooks share the grace period; slow hooks get cut off.
- Pools: `shutdown`, wait, `shutdownNow`, wait; loops must check interrupts.
- HTTP: fail readiness, wait, stop accepting, drain with a deadline.
- Make work idempotent, because SIGKILL will happen.
