# Backend Day 41: Java `HttpClient` in practice (one shared client and connection reuse, the surprise 40 ms per request from Nagle + delayed ACK, connect timeout vs request timeout and what the request timeout does NOT cover, retries with backoff, jitter and `Retry-After`, which requests are safe to retry, the lost-response double charge and the `Idempotency-Key` fix, `sendAsync` fan-out, limiting concurrency with a `Semaphore`, `orTimeout` and fallbacks, gzip that is not unzipped for you, charsets in `Content-Type`, streaming bodies with `ofLines`/`ofInputStream`)

**Goal:**
- Call other services from Java without the classic bugs: hanging forever, charging a customer twice, opening a new connection for every call, a retry storm, `�` in text, a 1 MB gzip body read as garbage.
- Know exactly what each timeout covers, because the answer surprised me when I ran it.
- Ready for: "Why share one `HttpClient`?", "What's the difference between `connectTimeout` and `timeout`?", "Which requests can you retry?", "What is an idempotency key?", "How do you call 20 services in parallel but at most 5 at a time?", "Does `orTimeout` cancel the request?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, no libraries. Each starts its own tiny HTTP server (`com.sun.net.httpserver`, part of the JDK) on `127.0.0.1` and talks only to it; nothing goes to the internet.
- `Retries` and `Bodies` printed the same output on repeated runs (same md5, 3 and 6 runs). `Timeouts` prints times **rounded to 100 ms**; its rounded output was identical on 3 runs, but a slow machine could tip a value to the next 100.
- `Pooling` and `Async` measure time, so **their numbers change on every run**. Ranges over several runs are in §3 and §5; read the ratios, not the milliseconds. Loopback has almost no network delay, so a real network adds its round-trip time to every number.
- The server here is the JDK's simple test server, not Tomcat or Netty. The Nagle finding in §3 is real for **this server**; whether your production server sets `TCP_NODELAY` is **as I know it** (most do). Spring `RestClient`/`WebClient`, Apache and OkHttp notes are **as I know them, not run**.
- Builds on backend [Day 26](day-26-performance-pools-virtual-threads.md) (pools), [Day 35](day-35-serialization-formats-compression.md) (compression), [Day 39](day-39-text-encodings-unicode-utf8.md) (charsets) and [Day 40](day-40-java-io-nio.md) (streams).

---

## 1. Simple explanation
> **In one line:** an HTTP client is a phone that can keep the line open between calls; you decide how long to wait for an answer, when to call back, and you must make sure that calling back twice doesn't buy the thing twice.
>
> **Picture:** ordering at a shop by phone. Keeping the line open (connection reuse) saves dialling every time. If the shop goes quiet you hang up after a while (timeout). If the line drops after you said "one pizza", you don't know if they heard you; so you say "this is order #77" (idempotency key) and they won't make it twice.

- **One `HttpClient` for the whole app.** It holds a pool of open connections and its own threads. Make it once and share it; it's thread-safe.
- **Two different timeouts.** `connectTimeout` (on the builder) is for opening the connection. `timeout` (on each request) is, in my runs, for getting the **response headers**, not the whole body.
- **Retry only what's safe to repeat.** GET, PUT and DELETE are meant to be idempotent (doing them twice = doing them once). POST is not, unless the server supports an idempotency key.
- **Wait smart between retries:** grow the wait (backoff), randomise it (jitter), and obey `Retry-After` when the server sends it.
- **`sendAsync`** returns a `CompletableFuture`, so you can fire many calls and wait for all; limit how many at once so you don't flood the other service.
- **Bodies are bytes.** gzip is not unzipped for you; the charset comes from `Content-Type`; big bodies can be streamed.

## 2. Key definitions
> **In one line:** the vocabulary of calling other services.
>
> **Picture:** the labels on a phone: dial, hold, redial, hang up.

| Term | Meaning |
|---|---|
| `HttpClient` | the JDK's HTTP client (Java 11+); immutable, thread-safe, holds a connection pool and an executor |
| `HttpRequest` / `HttpResponse<T>` | one request (URI, method, headers, body publisher, timeout) and its answer with a body of type `T` |
| `BodyHandler` | decides how the response body is read: `ofString`, `ofByteArray`, `ofInputStream`, `ofLines`, `discarding` |
| Keep-alive / connection reuse | leaving the TCP connection open after a response so the next request skips the connect |
| Connection pool | the client's set of idle open connections, reused per host and port |
| `connectTimeout` | how long to wait for the TCP (and TLS) connection to open |
| Request `timeout` | how long to wait for the response; in my JDK 21 runs it stopped once the headers arrived |
| Idempotent | doing it twice has the same effect as once (GET, PUT, DELETE by the HTTP rules; POST is not) |
| Idempotency key | a unique id the client sends with a POST; the server remembers it and replays the first answer instead of doing the work again |
| Backoff | waiting longer after each failed try (for example 100, 200, 400 ms) |
| Jitter | a random part of the wait, so many clients don't retry at the same instant |
| `Retry-After` | a response header (seconds or a date) saying when to try again; sent with 429 and 503 |
| 429 / 503 | "too many requests" / "service unavailable": the server is telling you to slow down or come back |
| Nagle's algorithm | TCP holds back a small write until the previous one is acknowledged, to send fewer packets |
| Delayed ACK | the receiver waits up to about 40 ms (on Linux, as I know it) before acknowledging, hoping to piggy-back |
| `TCP_NODELAY` | a socket option that turns Nagle off, so small writes go out at once |
| Fan-out | sending one request to many services (or many requests) in parallel and combining the answers |
| `orTimeout` | a `CompletableFuture` method: fail the future with `TimeoutException` if not done in time |

## 3. One shared client, connection reuse and the 40 ms surprise
> **In one line:** a shared client reuses one open connection, a new client per request opens a new connection every time; and on this test server the reused connection was 15 times **slower** until Nagle was turned off.
>
> **Picture:** two people talking politely: "you first", "no, you first". Each waits for the other for a moment, every single time.

The server records the client's source port for every request. One port means one TCP connection.

```java
import com.sun.net.httpserver.*; import java.net.*; import java.net.http.*; import java.util.*; import java.util.concurrent.*;

// Connection reuse. The server records the client's source port for each request: one port = one TCP connection.
// Run with no arguments: it runs itself twice, with the JDK test server's TCP_NODELAY off (default) and on.
// One shared HttpClient keeps connections alive and reuses them; a new client per request opens a new connection every time.
public class Pooling {
    static final Set<Integer> ports = ConcurrentHashMap.newKeySet();
    public static void main(String[] a) throws Exception {
        if (a.length == 0) {   // run both modes, each in its own JVM, because the server reads the property only once
            String java = ProcessHandle.current().info().command().orElse("java");
            for (String mode : List.of("off", "nodelay")) {
                Process p = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "Pooling", mode).redirectErrorStream(true).start();
                System.out.print(new String(p.getInputStream().readAllBytes())); p.waitFor(); System.out.println();
            }
            return;
        }
        boolean nodelay = a.length > 0 && a[0].equals("nodelay");
        if (nodelay) System.setProperty("sun.net.httpserver.nodelay", "true");   // must be set before the first HttpServer is created
        System.out.println("server TCP_NODELAY: " + (nodelay ? "on" : "off (JDK HttpServer default)"));
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/", x -> { ports.add(x.getRemoteAddress().getPort()); x.getRequestBody().readAllBytes(); byte[] b = "ok".getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        s.setExecutor(Executors.newFixedThreadPool(16)); s.start();
        URI u = URI.create("http://127.0.0.1:" + s.getAddress().getPort() + "/"); HttpRequest req = HttpRequest.newBuilder(u).version(HttpClient.Version.HTTP_1_1).build();
        int n = 200;

        HttpClient shared = HttpClient.newHttpClient();
        for (int i = 0; i < 20; i++) shared.send(req, HttpResponse.BodyHandlers.ofString());   // warm-up
        ports.clear(); long t = System.nanoTime();
        for (int i = 0; i < n; i++) shared.send(req, HttpResponse.BodyHandlers.ofString());
        long sharedMs = (System.nanoTime() - t) / 1_000_000; int sharedPorts = ports.size();

        ports.clear(); t = System.nanoTime(); List<HttpClient> keep = new ArrayList<>();
        for (int i = 0; i < n; i++) { HttpClient c = HttpClient.newHttpClient(); keep.add(c); c.send(req, HttpResponse.BodyHandlers.ofString()); }
        long freshMs = (System.nanoTime() - t) / 1_000_000; int freshPorts = ports.size();
        for (HttpClient c : keep) c.close();   // HttpClient is AutoCloseable since JDK 21
        int threads = Thread.getAllStackTraces().keySet().stream().filter(th -> th.getName().startsWith("HttpClient")).toList().size();

        ports.clear(); t = System.nanoTime();
        List<CompletableFuture<HttpResponse<String>>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) fs.add(shared.sendAsync(req, HttpResponse.BodyHandlers.ofString()));
        fs.forEach(CompletableFuture::join);
        long parMs = (System.nanoTime() - t) / 1_000_000; int parPorts = ports.size();

        System.out.println("1) " + n + " sequential requests, ONE shared client:  connections used = " + sharedPorts + "   TIME " + sharedMs + " ms");
        System.out.println("2) " + n + " sequential requests, NEW client each:   connections used = " + freshPorts + "   TIME " + freshMs + " ms");
        System.out.println("   HttpClient-named threads still alive after close(): " + threads);
        System.out.println("3) " + n + " requests fired at once, ONE shared client: connections used = " + (parPorts > 1 ? "more than 1" : "1") + " (COUNT " + parPorts + ")   TIME " + parMs + " ms");
        System.out.println("   (HTTP/1.1 sends one request at a time per connection, so parallel requests open extra connections; they go back to the pool afterwards)");
        s.stop(0); System.exit(0);
    }
}
```

Real output (JDK 21):

```text
server TCP_NODELAY: off (JDK HttpServer default)
1) 200 sequential requests, ONE shared client:  connections used = 1   TIME 8867 ms
2) 200 sequential requests, NEW client each:   connections used = 200   TIME 527 ms
   HttpClient-named threads still alive after close(): 4
3) 200 requests fired at once, ONE shared client: connections used = more than 1 (COUNT 185)   TIME 61 ms
   (HTTP/1.1 sends one request at a time per connection, so parallel requests open extra connections; they go back to the pool afterwards)

server TCP_NODELAY: on
1) 200 sequential requests, ONE shared client:  connections used = 1   TIME 158 ms
2) 200 sequential requests, NEW client each:   connections used = 200   TIME 501 ms
   HttpClient-named threads still alive after close(): 4
3) 200 requests fired at once, ONE shared client: connections used = more than 1 (COUNT 186)   TIME 1023 ms
   (HTTP/1.1 sends one request at a time per connection, so parallel requests open extra connections; they go back to the pool afterwards)
```

**Ranges over all my runs, including the pasted one (times vary; yours will differ):**

| Measurement (200 requests to `127.0.0.1`) | Server default (Nagle on), 16 runs | `TCP_NODELAY` on, 13 runs |
|---|---|---|
| sequential, one shared client (1 connection) | 8,867–8,955 ms (about 44 ms a call) | 152–184 ms (under 1 ms a call) |
| sequential, new client per call (200 connections) | 498–594 ms | 492–567 ms |
| all at once, one shared client | 51–68 ms, but 1,026 ms in 1 run | 28–37 ms, but 1,023–1,043 ms in 2 runs |
| connections used by the burst | 157–198 | 95–193 |

What happened:
- **Reuse works:** one shared client used **1 connection** for 200 sequential calls; a new client per call used **200**.
- **But reuse was slow (about 44 ms a call) with the server's default settings.** That's close to Linux's delayed-ACK time. The JDK test server writes the response headers and the body as two small writes; with Nagle on, the second small write waits for the client's ACK, and the client delays its ACK. A fresh connection starts in "quick ACK" mode (as I know it), so it didn't hit the wait. With `TCP_NODELAY` on (`-Dsun.net.httpserver.nodelay=true`) the shared client did 200 calls in about 150–185 ms, under 1 ms a call, about **3 times faster than a new client per call**.
- **Lesson:** if a service shows suspiciously steady ~40 ms latencies on a fast network, suspect Nagle + delayed ACK. Production servers (Tomcat, Netty, Undertow) set `TCP_NODELAY` by default, as I know them; check yours.
- **Parallel calls open more connections:** 200 calls at once used about 95–198 connections, because HTTP/1.1 carries one request at a time per connection. HTTP/2 would multiplex them over one connection (not run here: the test server speaks only HTTP/1.1).
- **3 of 29 runs took about 1 s** for the parallel burst (one of them is the pasted run). My guess, not proven: 200 connects at once overflowed the listen queue and one connect was retried after the 1 s SYN retry timer. Bursts of new connections are expensive; a warm pool avoids them.
- `HttpClient` is `AutoCloseable` since JDK 21; `close()` waits for its work to finish. A few threads named `HttpClient...` were still alive right after closing 200 clients (4–5 in my runs); they wound down afterwards. Creating clients per request also creates threads per request.

## 4. Timeouts: what they cover and what they don't
> **In one line:** set a `connectTimeout` and a request `timeout` always; but the request timeout stopped at the headers in my runs, so a slow body needs its own guard.
>
> **Picture:** a waiter. The timeout is "if no one even greets me within a minute I leave". It says nothing about how slowly the food comes once they've greeted you.

```java
import com.sun.net.httpserver.HttpServer; import java.net.*; import java.net.http.*; import java.time.Duration; import java.util.concurrent.*;

// Timeouts with java.net.http.HttpClient against a tiny local server (localhost only). TIMES VARY a little every run.
public class Timeouts {
    static long ms(long t0) { return (System.nanoTime() - t0) / 1_000_000; }
    static String round(long ms) { return "~" + (Math.round(ms / 100.0) * 100) + " ms"; }       // rounded to 100 ms: the exact number changes per run
    public static void main(String[] a) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/fast", x -> { byte[] b = "ok".getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        s.createContext("/slow", x -> { try { Thread.sleep(2_000); } catch (InterruptedException e) { } byte[] b = "late".getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
        s.createContext("/trickle", x -> {                                       // headers at once, then the body very slowly
            x.sendResponseHeaders(200, 0); var o = x.getResponseBody();
            try { for (int i = 0; i < 6; i++) { o.write('.'); o.flush(); Thread.sleep(400); } } catch (Exception e) { } x.close(); });
        s.setExecutor(Executors.newCachedThreadPool()); s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort();
        HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

        long t = System.nanoTime(); var r = c.send(HttpRequest.newBuilder(URI.create(base + "/slow")).build(), HttpResponse.BodyHandlers.ofString());
        System.out.println("1) /slow with NO request timeout: waited for the answer: " + r.statusCode() + " \"" + r.body() + "\" after " + round(ms(t)));
        t = System.nanoTime();
        try { c.send(HttpRequest.newBuilder(URI.create(base + "/slow")).timeout(Duration.ofMillis(500)).build(), HttpResponse.BodyHandlers.ofString()); }
        catch (HttpTimeoutException e) { System.out.println("2) /slow with .timeout(500 ms): " + e.getClass().getSimpleName() + " (\"" + e.getMessage() + "\") after " + round(ms(t))); }
        t = System.nanoTime();
        try { var rr = c.send(HttpRequest.newBuilder(URI.create(base + "/trickle")).timeout(Duration.ofMillis(1_000)).build(), HttpResponse.BodyHandlers.ofString());
              System.out.println("3) /trickle (2.4 s of body) with .timeout(1 s): got " + rr.statusCode() + " body \"" + rr.body() + "\" after " + round(ms(t))); }
        catch (HttpTimeoutException e) { System.out.println("3) /trickle (2.4 s of body) with .timeout(1 s): " + e.getClass().getSimpleName() + " after " + round(ms(t))); }
        t = System.nanoTime();
        var rs = c.send(HttpRequest.newBuilder(URI.create(base + "/trickle")).timeout(Duration.ofMillis(1_000)).build(), HttpResponse.BodyHandlers.ofInputStream());
        String hdr = "status " + rs.statusCode() + " after " + round(ms(t)); int n = 0; try (var in = rs.body()) { while (in.read() >= 0) n++; }
        System.out.println("4) same with BodyHandlers.ofInputStream(): " + hdr + "; then read " + n + " body bytes, finished after " + round(ms(t)) + " (the timeout only covered the headers)");
        ServerSocket closed = new ServerSocket(0, 1, InetAddress.getLoopbackAddress()); int port = closed.getLocalPort(); closed.close();   // a port with nobody listening
        t = System.nanoTime();
        try { c.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), HttpResponse.BodyHandlers.ofString()); }
        catch (ConnectException e) { System.out.println("5) a port nobody listens on: " + e.getClass().getSimpleName() + " after " + round(ms(t)) + " (refused at once: connectTimeout is for hosts that don't answer at all)"); }
        s.stop(0); System.exit(0);
    }
}
```

Real output (JDK 21):

```text
1) /slow with NO request timeout: waited for the answer: 200 "late" after ~2100 ms
2) /slow with .timeout(500 ms): HttpTimeoutException ("request timed out") after ~500 ms
3) /trickle (2.4 s of body) with .timeout(1 s): got 200 body "......" after ~2400 ms
4) same with BodyHandlers.ofInputStream(): status 200 after ~0 ms; then read 6 body bytes, finished after ~2400 ms (the timeout only covered the headers)
5) a port nobody listens on: ConnectException after ~0 ms (refused at once: connectTimeout is for hosts that don't answer at all)
```

What the runs show (times are rounded to 100 ms and vary a little):
1. **No timeout = wait as long as the server takes.** The default request has no timeout; a stuck server would hang the calling thread forever.
2. **`.timeout(500 ms)`** threw `HttpTimeoutException` after about 500 ms.
3. **The surprise:** a server that sent its headers at once and then **trickled** the body over 2.4 s was **not** stopped by a 1 s timeout, even with `ofString`. On JDK 21 the request timeout ended when the headers arrived. Docs and other JDK versions may describe this differently; trust a test like this one.
4. With `ofInputStream` the status came back at once and reading the body took the full 2.4 s.
5. A port nobody listens on fails at once with `ConnectException` (the OS refuses). `connectTimeout` matters for hosts that don't answer at all (a firewall that drops packets), which can't be shown on loopback.

**To cap the whole call,** wrap it: `client.sendAsync(...).orTimeout(2, SECONDS)` (see §5; this completes the future, it does not stop the transfer), or read with `ofInputStream` and stop when your own deadline passes. **Pick values from the other service's p99 latency,** plus a margin, and keep the total under your own caller's deadline.

## 5. Async fan-out, limiting concurrency and fallbacks
> **In one line:** `sendAsync` lets you send many calls at once; the total time is the slowest call, so limit the number in flight and give each a deadline and a fallback.
>
> **Picture:** sending 20 friends to 20 shops at once instead of going yourself 20 times; you're home when the slowest friend returns.

The server takes 200 ms per call, except id 13, which takes 3 s on purpose, and counts how many calls are inside it at once.

```java
import com.sun.net.httpserver.*; import java.net.*; import java.net.http.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// sendAsync fan-out against a server where every call takes 200 ms, except id 13, which takes 3 s on purpose (one slow dependency). The server counts how many calls are inside it at once (peak).
public class Async {
    static final AtomicInteger inside = new AtomicInteger(), peak = new AtomicInteger();
    public static void main(String[] a) throws Exception {
        System.setProperty("sun.net.httpserver.nodelay", "true");
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 100);
        s.createContext("/item", x -> {
            int now = inside.incrementAndGet(); peak.accumulateAndGet(now, Math::max);
            try { Thread.sleep(x.getRequestURI().getQuery().equals("id=13") ? 3_000 : 200); } catch (InterruptedException e) { }
            inside.decrementAndGet();
            byte[] b = ("item " + x.getRequestURI().getQuery()).getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close();
        });
        s.setExecutor(Executors.newCachedThreadPool()); s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort() + "/item?id=";
        HttpClient c = HttpClient.newHttpClient(); int n = 20;
        System.out.println("each call takes 200 ms, except id 13 = 3,000 ms; ideal sequential = 19*200 + 3,000 = 6,800 ms");
        c.send(HttpRequest.newBuilder(URI.create(base + "0")).build(), HttpResponse.BodyHandlers.ofString());   // warm-up

        peak.set(0); long t = System.nanoTime();
        for (int i = 1; i <= n; i++) c.send(HttpRequest.newBuilder(URI.create(base + i)).build(), HttpResponse.BodyHandlers.ofString());
        System.out.println("1) " + n + " calls one after another: peak inside server = " + peak.get() + "   TIME " + ms(t) + " ms");

        peak.set(0); t = System.nanoTime(); List<CompletableFuture<String>> fs = new ArrayList<>();
        for (int i = 1; i <= n; i++) fs.add(c.sendAsync(HttpRequest.newBuilder(URI.create(base + i)).build(), HttpResponse.BodyHandlers.ofString()).thenApply(HttpResponse::body));
        CompletableFuture.allOf(fs.toArray(new CompletableFuture[0])).join();
        System.out.println("2) " + n + " calls all at once (sendAsync + allOf): peak inside server = " + peak.get() + "   TIME " + ms(t) + " ms (= the slowest call); results in request order: " + fs.get(0).join() + " .. " + fs.get(n - 1).join());

        peak.set(0); t = System.nanoTime(); Semaphore gate = new Semaphore(5); fs.clear();
        for (int i = 1; i <= n; i++) {
            gate.acquire();   // blocks the submitting thread once 5 are in flight
            fs.add(c.sendAsync(HttpRequest.newBuilder(URI.create(base + i)).build(), HttpResponse.BodyHandlers.ofString()).thenApply(HttpResponse::body).whenComplete((r, e) -> gate.release()));
        }
        CompletableFuture.allOf(fs.toArray(new CompletableFuture[0])).join();
        System.out.println("3) " + n + " calls, at most 5 in flight (Semaphore): peak inside server = " + peak.get() + "   TIME " + ms(t) + " ms");

        t = System.nanoTime(); fs.clear();
        for (int i = 10; i <= 15; i++) fs.add(c.sendAsync(HttpRequest.newBuilder(URI.create(base + i)).build(), HttpResponse.BodyHandlers.ofString()).thenApply(HttpResponse::body)
                .orTimeout(1, TimeUnit.SECONDS).exceptionally(e -> "FALLBACK(" + e.getClass().getSimpleName() + ")"));
        List<String> got = fs.stream().map(CompletableFuture::join).toList();
        System.out.println("4) ids 10..15, id 13 takes 3 s, orTimeout(1 s) + exceptionally: " + got + "   TIME " + ms(t) + " ms");
        System.out.println("   orTimeout completes the FUTURE; it does not cancel the HTTP exchange. id 13 still in server now: " + (inside.get() > 0 ? "yes" : "no"));
        Thread.sleep(2_500);   // let the slow handler finish before stopping
        s.stop(0); System.exit(0);
    }
    static long ms(long t) { return (System.nanoTime() - t) / 1_000_000; }
}
```

Real output (JDK 21):

```text
each call takes 200 ms, except id 13 = 3,000 ms; ideal sequential = 19*200 + 3,000 = 6,800 ms
1) 20 calls one after another: peak inside server = 1   TIME 6877 ms
2) 20 calls all at once (sendAsync + allOf): peak inside server = 20   TIME 3014 ms (= the slowest call); results in request order: item id=1 .. item id=20
3) 20 calls, at most 5 in flight (Semaphore): peak inside server = 5   TIME 3410 ms
4) ids 10..15, id 13 takes 3 s, orTimeout(1 s) + exceptionally: [item id=10, item id=11, item id=12, FALLBACK(TimeoutException), item id=14, item id=15]   TIME 1004 ms
   orTimeout completes the FUTURE; it does not cancel the HTTP exchange. id 13 still in server now: yes
```

**Ranges over 10 runs, including the pasted one:**

| Measurement (20 calls, one takes 3 s) | Range over 10 runs |
|---|---|
| one after another | 6,873–6,882 ms |
| all at once (`sendAsync` + `allOf`) | 3,012–3,016 ms |
| at most 5 in flight (`Semaphore`) | 3,409–3,411 ms |
| ids 10–15 with `orTimeout(1 s)` | 1,004–1,005 ms |

- **Sequential = the sum** (19 × 200 + 3,000 = 6,800 ms ideal). **All at once = the slowest** (about 3,000 ms): one slow dependency sets the time for the whole page.
- **The `Semaphore` kept at most 5 calls inside the server** and still finished in about 3.4 s, because the other calls flowed around the slow one. This protects the other service (and your own connection count) with little cost.
- **`orTimeout(1 s)` + `exceptionally`** returned the 5 good answers and a fallback for id 13 after about 1 s.
- **`orTimeout` does not cancel the HTTP exchange:** id 13 was still running inside the server afterwards. `CompletableFuture.cancel` doesn't stop it either, as I know it; the request keeps its connection until it ends or the request `timeout` fires. So set a request `timeout` too.
- `allOf` returns no values; read each future afterwards (they are done, so `join` doesn't block). Results stay in request order because the list is in request order.

## 6. Retries: when, how long to wait, and the double charge
> **In one line:** retry only calls that are safe to repeat, wait longer and a bit randomly each time, obey `Retry-After`, and make POSTs safe with an idempotency key.
>
> **Picture:** if the shop says "busy, call back in a minute", call back in a minute; and if the line dropped after you ordered, give your order number when you call back so they don't bake two pizzas.

```java
import com.sun.net.httpserver.*; import java.io.IOException; import java.net.*; import java.net.http.*; import java.time.Duration; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// Retrying safely. A local server that fails on purpose: 503s, 429 with Retry-After, and a payment endpoint that charges and then drops the
// connection before answering (the response is lost). Counts are deterministic; the backoff sleeps are short and seeded.
public class Retries {
    static final AtomicInteger flakyCalls = new AtomicInteger(), limitedCalls = new AtomicInteger();
    static final Map<String, Integer> charges = new ConcurrentHashMap<>(); static final Map<String, String> seenKeys = new ConcurrentHashMap<>();
    static final AtomicInteger dropNext = new AtomicInteger();
    static void reply(HttpExchange x, int code, String body, String... headers) throws IOException {
        for (int i = 0; i < headers.length; i += 2) x.getResponseHeaders().add(headers[i], headers[i + 1]);
        byte[] b = body.getBytes(); x.sendResponseHeaders(code, b.length); x.getResponseBody().write(b); x.close();
    }
    // retry GETs (and POSTs that carry an Idempotency-Key) on 429/503 and on I/O errors; exponential backoff with full jitter, honouring Retry-After
    static HttpResponse<String> send(HttpClient c, HttpRequest req, int maxAttempts, Random rnd, List<String> log) throws Exception {
        boolean safe = req.method().equals("GET") || req.headers().firstValue("Idempotency-Key").isPresent();
        for (int attempt = 1; ; attempt++) {
            try {
                HttpResponse<String> r = c.send(req, HttpResponse.BodyHandlers.ofString());
                if ((r.statusCode() == 503 || r.statusCode() == 429) && safe && attempt < maxAttempts) {
                    long wait = r.headers().firstValue("Retry-After").map(v -> Long.parseLong(v) * 1000).orElse((long) (rnd.nextDouble() * Math.min(1_000, 50L << attempt)));
                    log.add("attempt " + attempt + ": " + r.statusCode() + ", wait " + (r.headers().firstValue("Retry-After").isPresent() ? "Retry-After " + wait + " ms" : "jittered backoff"));
                    Thread.sleep(wait); continue;
                }
                log.add("attempt " + attempt + ": " + r.statusCode()); return r;
            } catch (IOException e) {
                log.add("attempt " + attempt + ": " + e.getClass().getSimpleName());
                if (!safe || attempt >= maxAttempts) throw e;
                Thread.sleep((long) (rnd.nextDouble() * Math.min(1_000, 50L << attempt)));
            }
        }
    }
    public static void main(String[] a) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/flaky", x -> { if (flakyCalls.incrementAndGet() <= 2) reply(x, 503, "busy"); else reply(x, 200, "data"); });
        s.createContext("/limited", x -> { if (limitedCalls.incrementAndGet() == 1) reply(x, 429, "slow down", "Retry-After", "1"); else reply(x, 200, "ok"); });
        s.createContext("/pay", x -> {
            String key = x.getRequestHeaders().getFirst("Idempotency-Key"), user = new String(x.getRequestBody().readAllBytes());
            if (key != null && seenKeys.containsKey(key)) { reply(x, 200, seenKeys.get(key) + " (replayed, not charged again)"); return; }
            int n = charges.merge(user, 1, Integer::sum); String receipt = "charged " + user + " #" + n;
            if (key != null) seenKeys.put(key, receipt);
            if (dropNext.getAndDecrement() > 0) { x.getResponseBody().close(); x.close(); return; }   // charged, but the answer never arrives
            reply(x, 200, receipt);
        });
        s.setExecutor(Executors.newCachedThreadPool()); s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort(); HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build(); Random rnd = new Random(41);

        List<String> log = new ArrayList<>(); var r = send(c, HttpRequest.newBuilder(URI.create(base + "/flaky")).build(), 4, rnd, log);
        System.out.println("1) GET /flaky (fails twice): " + log + " -> \"" + r.body() + "\"");
        log.clear(); long t = System.nanoTime(); r = send(c, HttpRequest.newBuilder(URI.create(base + "/limited")).build(), 4, rnd, log);
        System.out.println("2) GET /limited (429, Retry-After: 1): " + log + " -> \"" + r.body() + "\", waited at least " + ((System.nanoTime() - t) / 1_000_000 >= 1_000 ? "1,000 ms" : "LESS THAN 1 s?"));
        log.clear(); dropNext.set(1);
        try { send(c, HttpRequest.newBuilder(URI.create(base + "/pay")).POST(HttpRequest.BodyPublishers.ofString("asha")).build(), 4, rnd, log); }
        catch (IOException e) { System.out.println("3) POST /pay WITHOUT a key, response lost: " + log + " -> not retried (POST is not safe to repeat); charges for asha: " + charges.get("asha") + " (the client doesn't know it was charged)"); }
        log.clear(); dropNext.set(1);
        var naive = HttpRequest.newBuilder(URI.create(base + "/pay")).POST(HttpRequest.BodyPublishers.ofString("ravi")).build();
        for (int i = 0; i < 3; i++) { try { log.add(c.send(naive, HttpResponse.BodyHandlers.ofString()).body()); break; } catch (IOException e) { log.add(e.getClass().getSimpleName()); } }
        System.out.println("4) POST /pay, a naive loop that retries anything: " + log + " -> charges for ravi: " + charges.get("ravi") + "  <- DOUBLE CHARGE");
        log.clear(); dropNext.set(1);
        r = send(c, HttpRequest.newBuilder(URI.create(base + "/pay")).header("Idempotency-Key", UUID.nameUUIDFromBytes("order-77".getBytes()).toString()).POST(HttpRequest.BodyPublishers.ofString("meena")).build(), 4, rnd, log);
        System.out.println("5) POST /pay WITH an Idempotency-Key, response lost: " + log + " -> \"" + r.body() + "\"; charges for meena: " + charges.get("meena"));
        s.stop(0); System.exit(0);
    }
}
```

Real output (JDK 21):

```text
1) GET /flaky (fails twice): [attempt 1: 503, wait jittered backoff, attempt 2: 503, wait jittered backoff, attempt 3: 200] -> "data"
2) GET /limited (429, Retry-After: 1): [attempt 1: 429, wait Retry-After 1000 ms, attempt 2: 200] -> "ok", waited at least 1,000 ms
3) POST /pay WITHOUT a key, response lost: [attempt 1: IOException] -> not retried (POST is not safe to repeat); charges for asha: 1 (the client doesn't know it was charged)
4) POST /pay, a naive loop that retries anything: [IOException, charged ravi #2] -> charges for ravi: 2  <- DOUBLE CHARGE
5) POST /pay WITH an Idempotency-Key, response lost: [attempt 1: IOException, attempt 2: 200] -> "charged meena #1 (replayed, not charged again)"; charges for meena: 1
```

- **1:** a GET that failed twice with 503 succeeded on the 3rd try after two jittered waits.
- **2:** the server said 429 with `Retry-After: 1`; the client waited at least 1 s, not its own shorter backoff.
- **3:** a POST whose **response was lost** (the server charged, then the connection dropped). The client can't tell "not done" from "done but no answer". The safe client refused to retry and reported an error, and the charge still happened. Telling the user "failed" here is also wrong; the honest answer is "unknown, check later".
- **4: the double charge.** A naive loop that retries anything sent the POST again and the customer was **charged twice** (`charged ravi #2`).
- **5: the fix.** The same POST with an `Idempotency-Key` (a fixed id for "order 77") was retried; the server saw the key, **replayed the first receipt** and charged once.

**How to retry well:**
- Retry on connection errors, timeouts, 429, 502, 503, 504. Don't retry 400, 401, 403, 404, 409, 422: they will fail the same way again.
- Cap the attempts (3–4) **and** the total time; a retry must not outlive the caller's deadline.
- Backoff with jitter: `wait = random(0, min(cap, base × 2^attempt))` ("full jitter").
- Retry at **one** layer only. If the gateway, the client library and your code each retry 3 times, one failure becomes 27 calls (3 × 3 × 3).
- A retry budget or a circuit breaker stops retry storms when the other side is down (see [HLD Day 37](../system-design/day-37-feature-flags-remote-config.md) for a reconnect storm measured in numbers).
- The server must store the key **with** the result, atomically, and keep it long enough (hours to days); a second request with the same key while the first is still running should wait or get 409 (as I know common practice, not run here).

## 7. Bodies: gzip, charsets and streaming
> **In one line:** the body is bytes; you ask for gzip and unzip it yourself, the charset comes from `Content-Type`, and you can read lines as they arrive.
>
> **Picture:** a parcel. It may be vacuum-packed (gzip) and you must open it; the label says what language the letter is in (charset); and a long letter can be read page by page as pages arrive.

```java
import com.sun.net.httpserver.*; import java.io.*; import java.net.*; import java.net.http.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.concurrent.atomic.*; import java.util.zip.*;

// Response bodies: compression, charsets, and streaming. All against a local server.
public class Bodies {
    public static void main(String[] a) throws Exception {
        System.setProperty("sun.net.httpserver.nodelay", "true");
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        String text = "café ".repeat(2_000);   // 10,000 chars, compresses very well
        s.createContext("/gz", x -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(); try (var g = new GZIPOutputStream(bo)) { g.write(text.getBytes(StandardCharsets.UTF_8)); }
            byte[] b = bo.toByteArray(); boolean wants = Optional.ofNullable(x.getRequestHeaders().getFirst("Accept-Encoding")).orElse("").contains("gzip");
            if (wants) x.getResponseHeaders().add("Content-Encoding", "gzip"); else b = text.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8"); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close();
        });
        s.createContext("/latin1", x -> {   // bytes in ISO-8859-1
            byte[] b = "café".getBytes(StandardCharsets.ISO_8859_1); String ct = x.getRequestURI().getQuery();
            x.getResponseHeaders().add("Content-Type", ct.equals("labelled") ? "text/plain; charset=iso-8859-1" : "text/plain");
            x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close();
        });
        s.createContext("/lines", x -> {   // 5 lines, 300 ms apart
            x.sendResponseHeaders(200, 0); OutputStream o = x.getResponseBody();
            for (int i = 1; i <= 5; i++) { o.write(("event " + i + "\n").getBytes()); o.flush(); try { Thread.sleep(300); } catch (InterruptedException e) { } }
            x.close();
        });
        s.start(); String base = "http://127.0.0.1:" + s.getAddress().getPort();
        HttpClient c = HttpClient.newHttpClient();

        var plain = c.send(HttpRequest.newBuilder(URI.create(base + "/gz")).build(), HttpResponse.BodyHandlers.ofByteArray());
        System.out.println("1) default request (HttpClient adds no Accept-Encoding): reply compressed? " + plain.headers().firstValue("Content-Encoding").isPresent() + "; body bytes = " + plain.body().length + " (10,000 chars; each é is 2 bytes in UTF-8)");
        var gz = c.send(HttpRequest.newBuilder(URI.create(base + "/gz")).header("Accept-Encoding", "gzip").build(), HttpResponse.BodyHandlers.ofString());
        System.out.println("2) asked for gzip, read with ofString: Content-Encoding = " + gz.headers().firstValue("Content-Encoding").orElse("-") + "; text starts with \"café\"? " + gz.body().startsWith("café") + " (HttpClient does NOT unzip for you)");
        var gzb = c.send(HttpRequest.newBuilder(URI.create(base + "/gz")).header("Accept-Encoding", "gzip").build(), HttpResponse.BodyHandlers.ofInputStream());
        String un; try (var in = new GZIPInputStream(gzb.body())) { un = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        System.out.println("3) same, unzipped by hand with GZIPInputStream: wire bytes = " + gzb.headers().firstValueAsLong("Content-Length").orElse(-1) + ", text chars = " + un.length() + ", equal to original? " + un.equals(text));

        var lab = c.send(HttpRequest.newBuilder(URI.create(base + "/latin1?labelled")).build(), HttpResponse.BodyHandlers.ofString());
        var unl = c.send(HttpRequest.newBuilder(URI.create(base + "/latin1?unlabelled")).build(), HttpResponse.BodyHandlers.ofString());
        System.out.println("4) Latin-1 bytes, Content-Type says charset=iso-8859-1: \"" + lab.body() + "\"");
        System.out.println("5) Latin-1 bytes, Content-Type has NO charset (ofString assumes UTF-8): \"" + unl.body() + "\" last char U+" + String.format("%04X", (int) unl.body().charAt(unl.body().length() - 1)));

        final long t0 = System.nanoTime(); List<String> seen = new ArrayList<>();
        var ln = c.send(HttpRequest.newBuilder(URI.create(base + "/lines")).build(), HttpResponse.BodyHandlers.ofLines());
        ln.body().forEach(l -> seen.add(l + " @" + (System.nanoTime() - t0) / 100_000_000 * 100 + "ms"));
        System.out.println("6) ofLines while the server is still writing: " + seen);
        long t = System.nanoTime();
        var whole = c.send(HttpRequest.newBuilder(URI.create(base + "/lines")).build(), HttpResponse.BodyHandlers.ofString());
        System.out.println("7) ofString on the same endpoint: first line available only at ~" + (System.nanoTime() - t) / 100_000_000 * 100 + " ms (" + whole.body().lines().count() + " lines)");
        var d = c.send(HttpRequest.newBuilder(URI.create(base + "/gz")).build(), HttpResponse.BodyHandlers.discarding());
        System.out.println("8) discarding(): status " + d.statusCode() + ", body = " + d.body());
        s.stop(0); System.exit(0);
    }
}
```

Real output (JDK 21):

```text
1) default request (HttpClient adds no Accept-Encoding): reply compressed? false; body bytes = 12000 (10,000 chars; each é is 2 bytes in UTF-8)
2) asked for gzip, read with ofString: Content-Encoding = gzip; text starts with "café"? false (HttpClient does NOT unzip for you)
3) same, unzipped by hand with GZIPInputStream: wire bytes = 62, text chars = 10000, equal to original? true
4) Latin-1 bytes, Content-Type says charset=iso-8859-1: "café"
5) Latin-1 bytes, Content-Type has NO charset (ofString assumes UTF-8): "caf�" last char U+FFFD
6) ofLines while the server is still writing: [event 1 @0ms, event 2 @300ms, event 3 @600ms, event 4 @900ms, event 5 @1200ms]
7) ofString on the same endpoint: first line available only at ~1500 ms (5 lines)
8) discarding(): status 200, body = null
```

- **1–3:** `HttpClient` sends no `Accept-Encoding` by default and **doesn't unzip**. When asked for gzip, the 12,000-byte text came as 62 bytes, and `ofString` gave garbage. Wrap `ofInputStream` in `GZIPInputStream` when `Content-Encoding: gzip`.
- **4–5:** with `charset=iso-8859-1` in `Content-Type`, `ofString` decoded `café` correctly; without a charset it assumed UTF-8 and the `é` became `U+FFFD` (�). Fix the server's header, or decode the bytes yourself with the right charset.
- **6–7:** `ofLines` gave each line as it arrived (0, 300, 600 … ms); `ofString` gave nothing until the end (about 1,500 ms). Stream big or long-lived bodies (exports, server-sent events) instead of buffering them.
- **8:** `discarding()` reads and throws away the body; use it when only the status matters, so the connection can go back to the pool.
- An `ofInputStream` body **must be closed or read to the end**; otherwise the connection can't be reused (as I know it).

## 8. Spring and production (as I know them, not run)
> **In one line:** frameworks wrap the same ideas; set the same timeouts and retry rules there.
>
> **Picture:** the same phone with a fancier case.

- **Spring `RestClient` (6.1+) / `RestTemplate`** use a request factory (JDK `HttpClient`, Apache, Jetty, Reactor Netty); set connect and read timeouts on the factory. **`WebClient`** is the reactive client; timeouts via `.timeout(...)` or Netty options.
- **Resilience4j** gives `Retry` (with backoff and jitter), `CircuitBreaker`, `Bulkhead` (the `Semaphore` idea) and `TimeLimiter` (the `orTimeout` idea).
- **Apache HttpClient 5 and OkHttp** have explicit pool sizes per route; the JDK client has no public per-host limit, so use a `Semaphore` (§5) if you need one.
- **HTTP/2** (JDK client default is to try it on HTTPS): many requests on one connection, so parallel calls don't open 200 connections.
- **Observability:** log the method, host, status, attempt number and time for every call; propagate a trace id header.

## 9. Java built-ins used today, explained
> **In one line:** every API used in the programs.
>
> **Picture:** the buttons on the phone.

| Built-in | What it does here |
|---|---|
| `HttpClient.newHttpClient()` / `newBuilder().connectTimeout(d).build()` | creates a client; share one per app |
| `HttpRequest.newBuilder(uri).timeout(d).header(k, v).POST(BodyPublishers.ofString(s)).build()` | builds a request; `GET` is the default |
| `.version(HttpClient.Version.HTTP_1_1)` | force HTTP/1.1 |
| `client.send(req, handler)` | blocking call; throws `IOException`, `HttpTimeoutException`, `ConnectException` |
| `client.sendAsync(req, handler)` | returns `CompletableFuture<HttpResponse<T>>` |
| `BodyHandlers.ofString / ofByteArray / ofInputStream / ofLines / discarding` | how the body is read (§7) |
| `response.headers().firstValue(name)` / `firstValueAsLong` | read a header as `Optional` |
| `client.close()` (JDK 21) | shut a client down |
| `CompletableFuture.allOf(...)`, `thenApply`, `whenComplete`, `orTimeout`, `exceptionally`, `join` | combine, transform, clean up, deadline, fallback, wait |
| `Semaphore.acquire / release` | at most N in flight |
| `GZIPInputStream` / `GZIPOutputStream` | unzip / zip a stream |
| `UUID.nameUUIDFromBytes(bytes)` | a stable id from a business key (same order → same key) |
| `HttpServer.create(addr, backlog)`, `createContext`, `sendResponseHeaders(code, len)` | the JDK's test server; `len` 0 = chunked, −1 = no body |
| `HttpExchange.getRemoteAddress().getPort()` | the client's source port, used to count connections |
| `ProcessBuilder` | `Pooling` runs itself twice in fresh JVMs |
| `-Dsun.net.httpserver.nodelay=true` | turns on `TCP_NODELAY` for the JDK test server (an internal, unsupported property) |

## 10. Common mistakes
> **In one line:** the bugs that page people at night.
>
> **Picture:** the classic ways a phone order goes wrong.

1. **A new `HttpClient` per request:** a new connection, TLS handshake and threads every time.
2. **No timeouts:** one stuck service ties up all your threads.
3. **Believing the request timeout covers the body:** a trickling body ran past it in §4.
4. **Retrying POSTs without an idempotency key:** double charges, duplicate orders.
5. **Retrying 4xx errors:** they won't change.
6. **Retries without jitter or a cap:** synchronised retry storms that keep the other service down.
7. **Retrying at every layer:** 3 × 3 × 3 = 27 calls.
8. **Ignoring `Retry-After`.**
9. **Unbounded fan-out:** 1,000 parallel calls to a service sized for 50.
10. **Thinking `orTimeout` or `cancel` stops the request:** the work goes on.
11. **Reading a gzip body with `ofString`.**
12. **Assuming UTF-8 when the header says otherwise,** or when it says nothing and the bytes are Latin-1.
13. **Not closing `ofInputStream` bodies:** the connection is never reused.
14. **Treating "no response" as "failed":** the work may have happened.

## 11. Every-corner checklist
> **In one line:** tick these before shipping a client.
>
> **Picture:** the pre-flight checklist.

- [ ] One shared client per app (or per very different config).
- [ ] `connectTimeout` set; request `timeout` set from the other side's p99; a whole-call deadline if bodies are big or slow.
- [ ] Total time (all retries) under the caller's deadline.
- [ ] Retries only for idempotent calls or calls with an idempotency key; only on retryable errors; capped; backoff with jitter; `Retry-After` honoured.
- [ ] One retry layer; a retry budget or circuit breaker.
- [ ] Fan-out limited (`Semaphore`, bulkhead); each call has a fallback or a clear error.
- [ ] gzip handled if you ask for it; charset read from `Content-Type`.
- [ ] Big bodies streamed; streams closed; unused bodies discarded.
- [ ] "Unknown outcome" handled for writes (look up the result by key later).
- [ ] Every call logged with status, attempt and time; trace id sent.
- [ ] Servers you own set `TCP_NODELAY` (watch for steady ~40 ms latencies).

## 12. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **Why share one `HttpClient`?** It pools connections and threads and is thread-safe; one per request opened 200 connections for 200 calls in §3.
2. **`connectTimeout` vs request `timeout`?** Connect = opening the connection. Request = waiting for the response; in my JDK 21 runs it ended when the headers arrived, so a slow body wasn't covered.
3. **Which requests can be retried?** Idempotent ones (GET, PUT, DELETE, HEAD) on retryable errors; POST only with an idempotency key.
4. **What is an idempotency key?** A unique id per logical operation; the server stores it with the result and returns the stored result for repeats.
5. **Why jitter?** So many clients that failed together don't retry together.
6. **What does `Retry-After` mean?** The server's "come back after N seconds"; wait at least that long.
7. **How do you call 20 services, at most 5 at once?** `sendAsync` + a `Semaphore` acquired before each send and released in `whenComplete`.
8. **What is the total time of a parallel fan-out?** The slowest call's time; one 3 s dependency made all 20 calls take 3 s.
9. **Does `orTimeout` cancel the HTTP call?** No; it completes the future exceptionally, and the exchange continues.
10. **Does `HttpClient` decompress gzip?** No (in my run); request it with `Accept-Encoding` and unzip with `GZIPInputStream`.
11. **What if the response is lost after a POST?** The outcome is unknown; retry with the same idempotency key or look the result up; never just report "failed".
12. **Steady 40 ms latency on a fast LAN?** Nagle + delayed ACK; set `TCP_NODELAY` on the sender.

## 13. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** a fire drill.

1. **Customers were charged twice during a payment-provider hiccup.** A retry wrapper retried POSTs after timeouts. Add an idempotency key per order, retry only with it, and refund the duplicates using the provider's records.
2. **A dependency hangs and all 200 request threads are stuck.** No request timeout. Add timeouts from its p99, a bulkhead and a circuit breaker; return a fallback.
3. **Latency is always ~41 ms for a tiny internal call.** Nagle + delayed ACK on the server; enable `TCP_NODELAY` and recheck.
4. **After an outage, the service can't recover: it gets 10× normal traffic.** Clients retry instantly and in sync. Add exponential backoff with jitter, a retry budget, and honour `Retry-After`.
5. **An export download times out at the gateway but the client timeout never fires.** The client's request timeout ended with the headers; stream the body and add your own overall deadline.
6. **Imported names show `�`.** The partner sends Latin-1 without a charset; decode with ISO-8859-1 or get the header fixed.
7. **Thousands of sockets in `TIME_WAIT` on the client host.** A new client (or connection) per call; share one client.

## 14. Practice tasks and quick revision
> **In one line:** do the practice set, then keep this card.
>
> **Picture:** the sticky note on the phone.

**Practice:** [Day 41 practice problems](day-41-practice-problems.md): 12 problems that implement HTTP-client logic by hand (a backoff schedule with a cap and a deadline, a `Retry-After` parser, a retry decision table, an idempotency-key store, a connection pool simulator, a fan-out time calculator with a concurrency limit, a header parser for charset, chunked-encoding decoding, and more), each checked against an independent Python reference.

**Quick revision:**
- One client, shared. Connect timeout + request timeout + a whole-call deadline.
- Request timeout = until headers (in my JDK 21 run).
- Retry: idempotent or keyed only; retryable codes only; capped; backoff + jitter; obey `Retry-After`; one layer.
- Lost response = unknown outcome; idempotency key fixes the double charge.
- Fan-out time = slowest call; limit in-flight with a `Semaphore`; `orTimeout` doesn't cancel.
- gzip: ask and unzip yourself. Charset: from `Content-Type`. Stream big bodies; close streams.
- Steady ~40 ms = Nagle + delayed ACK.
