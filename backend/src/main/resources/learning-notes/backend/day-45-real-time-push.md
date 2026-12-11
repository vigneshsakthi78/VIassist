# Backend Day 45: Real-time push from a Java backend (short polling, long polling, Server-Sent Events and WebSockets compared on the same 15 events; the 40 ms that Nagle's algorithm added to every long-poll answer from the JDK's HttpServer; the SSE wire format and a parser for it; resuming with Last-Event-ID, and what happens without it or when the server has forgotten; the WebSocket handshake and frames written by hand and checked against the RFC's examples; a hand-written WebSocket server that the JDK's own client talks to; heartbeats; and four ways to queue for a slow client)

**Goal:**
- Choose between polling, long polling, SSE and WebSockets from measured delay, request counts and what each one needs from the network, instead of from habit.
- Know the wire formats well enough to debug them: an SSE stream line by line, a WebSocket frame byte by byte.
- Make a push stream survive reconnects without losing or repeating events, and keep one slow client from eating the server's memory.
- Ready for: "How would you push live scores to a browser?", "SSE or WebSocket?", "What happens when the connection drops?", "Why does our long poll always take 40 ms?", "How does a WebSocket connection start?", "One client is slow and the server runs out of memory; why?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK: `com.sun.net.httpserver.HttpServer` as the HTTP server, a plain `ServerSocket` for the WebSocket server, and `java.net.http.HttpClient` and `java.net.http.WebSocket` as the clients, all on 127.0.0.1. No browser, no Spring, no proxy was involved, so browser and proxy behaviour below is **as I know it, not run**.
- Four programs print the same output every run: `WsFrames`, `WsServer` (real sockets, but every step waits for the previous answer), `SseResume` (real HTTP) and `SlowClient` (a simulation in 1 ms steps). Each gave the same md5 on at least 3 runs (6 for `WsServer` and `SseResume`).
- `Push` measures real delays and changes every run; its ranges come from 7 runs (6 before the build plus the one pasted). Loopback delays are far smaller than over a real network; the **differences between methods** are the point.
- **Three things a run showed me:**
  - **Long polling took 44 ms per answer, every time, while SSE took about 1 ms.** The JDK's HttpServer writes the response headers and the body in separate small writes, and with Nagle's algorithm on, the second write waits for the client's ACK, which Linux delays by about 40 ms (my reading of the cause; the measurement is in §4). Re-running with `-Dsun.net.httpserver.nodelay=true` (TCP_NODELAY on the server's sockets) brought long polling down to about 2 ms without any other change.
  - **My SSE parser lost the last event of a stream.** It held back a `\r` at the end of the buffer to see whether `\n` followed, and when the stream ended there it never processed it. It now has an end-of-stream step (§5).
  - **My WebSocket server read the handshake with a `BufferedReader`, then the frames with a new stream.** That works only because the client waits for the `101` before sending; any read-ahead would have swallowed frame bytes. It now reads both from one buffered stream. Also, the run order of two close messages differed in 1 of 4 runs until each close waited for its answer.
- Builds on backend [Day 6](day-06-how-the-web-works.md) (HTTP), [Day 26](day-26-performance-pools-virtual-threads.md) (virtual threads), [Day 39](day-39-text-encodings-unicode-utf8.md) (UTF-8), [Day 41](day-41-java-httpclient-timeouts-retries.md) (HttpClient), [Day 44](day-44-batch-processing.md) (backpressure); system design [Day 39](../system-design/day-39-live-comments-reactions.md) uses these at scale.

---

## 1. Simple explanation
> **In one line:** HTTP is "ask, then get an answer"; to send news the moment it happens, the client either keeps asking (polling), asks and waits (long polling), opens one answer that never ends (SSE), or turns the connection into a two-way pipe (WebSocket).
>
> **Picture:** waiting for a parcel. Polling is checking the doorstep every 10 minutes. Long polling is standing at the door until the courier comes, then going back to stand there again. SSE is a letterbox the courier keeps dropping notes into. A WebSocket is a phone call you both keep open.

- **Short polling:** simple and works everywhere; costs requests even when nothing happens, and the delay is up to the polling interval.
- **Long polling:** the server holds the request until there is news or a timeout; near-instant delivery, one request per batch of news.
- **SSE:** one HTTP response that stays open; the server writes `data:` lines as news happens; the browser reconnects by itself and tells the server the last id it saw. Server to client only.
- **WebSocket:** an HTTP request that "upgrades" to a two-way message protocol with its own frames. Needed when the client also sends a lot (chat, games, collaborative editing).
- **Whatever you pick:** handle reconnects without loss, send heartbeats so idle connections aren't cut, and decide what to do when a client can't keep up.

## 2. Key definitions
> **In one line:** the words in every real-time design review.
>
> **Picture:** the labels on the cables behind the scoreboard.

| Term | Meaning |
|---|---|
| Short polling | the client asks at a fixed interval, "anything new since id N?" |
| Long polling | the server holds the request open until there is news or a timeout, then the client asks again at once |
| SSE (Server-Sent Events) | `Content-Type: text/event-stream`; a never-ending response of text events; `EventSource` in browsers |
| Event id / `Last-Event-ID` | each SSE event can carry an `id:`; on reconnect the browser sends the last one in a `Last-Event-ID` header |
| `retry:` | an SSE field telling the client how many ms to wait before reconnecting |
| WebSocket | RFC 6455: an upgraded TCP connection carrying framed messages both ways |
| Handshake | `GET` with `Upgrade: websocket` and `Sec-WebSocket-Key`; the server answers `101 Switching Protocols` with `Sec-WebSocket-Accept` |
| Frame | FIN bit, opcode (1 text, 2 binary, 0 continuation, 8 close, 9 ping, 10 pong), mask bit, length, optional mask key, payload |
| Masking | every client-to-server frame is XORed with a random 4-byte key (to stop cache-poisoning attacks on proxies, as I know the reason) |
| Heartbeat | a small message (SSE comment `: ping`, WebSocket ping) so idle connections stay open and dead ones are noticed |
| Nagle's algorithm | TCP holds back a small write while an earlier one is unacknowledged, to send fewer packets; `TCP_NODELAY` turns it off |
| Delayed ACK | the receiver waits briefly (up to about 40 ms on Linux, as I know it) before acknowledging, hoping to piggyback the ACK |
| Fan-out | sending one event to many connected clients |
| Conflation | keeping only the latest pending update per key for a slow client |

## 3. Choosing a method
> **In one line:** server-to-client news: SSE; two-way chatter: WebSocket; rare updates or hostile networks: polling.
>
> **Picture:** a notice board, a radio, and a phone call.

| | Short polling | Long polling | SSE | WebSocket |
|---|---|---|---|---|
| Direction | client asks | client asks | server → client | both ways |
| Delay | up to the interval | about one round trip | about one write | about one write |
| Requests when idle | one per interval | one per timeout | none (heartbeats) | none (pings) |
| Reconnect and resume | each request carries "since id" | same | built in (`Last-Event-ID`) | you build it |
| Through proxies | always | usually | usually; buffering proxies break it (disable buffering) | needs `Upgrade` support |
| Binary data | via encoding | via encoding | text only | yes |
| Browser API | `fetch` | `fetch` | `EventSource` | `WebSocket` |
| Connections per browser | normal | one held | one held each; HTTP/1.1 limits about 6 per host, HTTP/2 multiplexes (as I know it) | one each |

## 4. Measured: the same 15 events, four ways
> **In one line:** SSE and long polling deliver in milliseconds; short polling's delay is about half its interval; and a default JDK HttpServer adds about 40 ms to every long-poll answer.
>
> **Picture:** four couriers given the same 15 parcels on the same schedule.

The publisher creates 15 events with seeded gaps of 50–250 ms, except one quiet gap of 1.3 s before event 8 (longer than the long-poll timeout of 1 s). Delay is measured from publishing to the client having the event, in the same JVM.

```java
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class Push {                                                             // the same 15 events delivered by short polling, long polling and SSE; timings change every run
    static final int N = 15; static final long[] GAPS = new long[N];
    static { Random r = new Random(45); for (int i = 0; i < N; i++) GAPS[i] = 50 + r.nextInt(200); GAPS[7] = 1_300; }   // one long quiet gap (event 8) longer than the long-poll timeout
    static final List<Long> pubAt = new ArrayList<>(); static final Object lock = new Object(); static final AtomicInteger requests = new AtomicInteger();

    static String after(int k) { StringBuilder s = new StringBuilder(); synchronized (lock) { for (int i = k; i < pubAt.size(); i++) s.append(i + 1).append('\n'); } return s.toString(); }
    static void reply(HttpExchange ex, int code, String body) throws IOException { byte[] b = body.getBytes(StandardCharsets.UTF_8); ex.sendResponseHeaders(code, code == 204 ? -1 : b.length); if (code != 204) ex.getResponseBody().write(b); ex.close(); }
    static int param(HttpExchange ex) { String q = ex.getRequestURI().getQuery(); return q == null ? 0 : Integer.parseInt(q.substring(q.indexOf('=') + 1)); }

    public static void main(String[] args) throws Exception {
        HttpServer srv = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        srv.setExecutor(Executors.newVirtualThreadPerTaskExecutor());           // a waiting long poll or SSE stream costs a virtual thread, not a platform thread
        srv.createContext("/poll", ex -> { requests.incrementAndGet(); String b = after(param(ex)); reply(ex, b.isEmpty() ? 204 : 200, b); });
        srv.createContext("/long", ex -> { requests.incrementAndGet(); int k = param(ex); long end = System.currentTimeMillis() + 1_000;
            synchronized (lock) { try { while (pubAt.size() <= k && pubAt.size() < N) { long w = end - System.currentTimeMillis(); if (w <= 0) break; lock.wait(w); } } catch (InterruptedException e) { } }
            String b = after(k); reply(ex, b.isEmpty() ? 204 : 200, b); });
        srv.createContext("/sse", ex -> { requests.incrementAndGet(); ex.getResponseHeaders().add("Content-Type", "text/event-stream"); ex.sendResponseHeaders(200, 0); OutputStream o = ex.getResponseBody(); int sent = 0;
            try { while (sent < N) { synchronized (lock) { while (pubAt.size() <= sent) lock.wait(); } while (sent < pubAt.size()) { sent++; o.write(("id: " + sent + "\ndata: e" + sent + "\n\n").getBytes()); } o.flush(); } } catch (InterruptedException e) { }
            ex.close(); });
        srv.start(); String base = "http://127.0.0.1:" + srv.getAddress().getPort(); HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

        boolean child = args.length > 0;
        System.out.println(child ? "the same with -Dsun.net.httpserver.nodelay=true (TCP_NODELAY on the server's sockets: no Nagle delay):" : "JDK HttpServer with default settings:");
        String[] modes = child ? new String[]{"warm-up", "short poll every 100 ms", "long poll (1 s timeout)", "SSE (one stream)"} : new String[]{"warm-up", "short poll every 100 ms", "short poll every 500 ms", "long poll (1 s timeout)", "SSE (one stream)"};
        for (String mode : modes) {
            synchronized (lock) { pubAt.clear(); } requests.set(0); long[] got = new long[N + 1]; int[] empty = {0};
            Thread pub = new Thread(() -> { try { for (int i = 0; i < N; i++) { Thread.sleep(GAPS[i]); synchronized (lock) { pubAt.add(System.nanoTime()); lock.notifyAll(); } } } catch (InterruptedException e) { } });
            Thread cli = new Thread(() -> { try {
                int have = 0;
                if (mode.startsWith("SSE")) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(http.send(HttpRequest.newBuilder(URI.create(base + "/sse")).build(), HttpResponse.BodyHandlers.ofInputStream()).body()));
                    String l; while (have < N && (l = r.readLine()) != null) if (l.startsWith("id: ")) { have = Integer.parseInt(l.substring(4)); got[have] = System.nanoTime(); }
                } else {
                    boolean lng = mode.startsWith("long"); long every = mode.contains("100") ? 100 : 500;
                    while (have < N) {
                        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(base + (lng ? "/long" : "/poll") + "?after=" + have)).build(), HttpResponse.BodyHandlers.ofString()); long now = System.nanoTime();
                        if (r.statusCode() == 204) empty[0]++; else for (String x : r.body().split("\n")) { int id = Integer.parseInt(x); got[id] = now; have = Math.max(have, id); }
                        if (!lng && have < N) Thread.sleep(every);
                    }
                } } catch (Exception e) { throw new RuntimeException(e); } });
            long t0 = System.nanoTime(); pub.start(); cli.start(); pub.join(); cli.join(30_000); long total = (System.nanoTime() - t0) / 1_000_000;
            if (mode.equals("warm-up")) continue;
            double sum = 0, max = 0; for (int i = 1; i <= N; i++) { double d = (got[i] - pubAt.get(i - 1)) / 1e6; sum += d; max = Math.max(max, d); }
            System.out.printf("  %-24s %d/%d events, delay avg %6.1f ms, max %6.1f ms, %3d HTTP requests (%d empty), %,d ms%n", mode, N, N, sum / N, max, requests.get(), empty[0], total);
        }
        srv.stop(0);
        if (!child) {                                                           // the property is read once, when the server starts, so run again in a fresh JVM
            String cp = System.getProperty("java.class.path", ""), java = ProcessHandle.current().info().command().orElse("java");
            List<String> cmd = new ArrayList<>(List.of(java, "-Dsun.net.httpserver.nodelay=true"));
            if (!cp.isEmpty() && new File(cp.split(File.pathSeparator)[0], "Push.class").exists()) cmd.addAll(List.of("-cp", cp, "Push", "child")); else cmd.addAll(List.of("Push.java", "child"));
            Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start(); System.out.print(new String(pr.getInputStream().readAllBytes())); pr.waitFor();
        }
        System.exit(0);
    }
}
```

Real output (JDK 21):

```text
JDK HttpServer with default settings:
  short poll every 100 ms  15/15 events, delay avg   63.6 ms, max  102.8 ms,  37 HTTP requests (24 empty), 3,717 ms
  short poll every 500 ms  15/15 events, delay avg  262.1 ms, max  502.1 ms,   9 HTTP requests (3 empty), 4,036 ms
  long poll (1 s timeout)  15/15 events, delay avg   45.4 ms, max   49.0 ms,  16 HTTP requests (1 empty), 3,729 ms
  SSE (one stream)         15/15 events, delay avg    1.4 ms, max    3.2 ms,   1 HTTP requests (0 empty), 3,678 ms
the same with -Dsun.net.httpserver.nodelay=true (TCP_NODELAY on the server's sockets: no Nagle delay):
  short poll every 100 ms  15/15 events, delay avg   55.2 ms, max  105.0 ms,  37 HTTP requests (23 empty), 3,737 ms
  long poll (1 s timeout)  15/15 events, delay avg    2.4 ms, max    2.6 ms,  16 HTTP requests (1 empty), 3,679 ms
  SSE (one stream)         15/15 events, delay avg    1.7 ms, max    4.1 ms,   1 HTTP requests (0 empty), 3,678 ms
```

Ranges over 7 runs (6 before the build plus the one pasted above):

| Method | Default server: average delay | With `nodelay=true` | HTTP requests (empty) |
|---|---|---|---|
| Short poll every 100 ms | 52.6–63.6 ms | 55.1–68.0 ms | 37 (23–24) |
| Short poll every 500 ms | 258.9–262.1 ms | (not re-run) | 9 (3) |
| Long poll, 1 s timeout | **43.7–45.4 ms** | **1.8–2.4 ms** | 16 (1) |
| SSE, one stream | 1.1–1.6 ms | 1.2–2.1 ms | 1 |

- **Short polling's delay is about half the interval** (an event waits on average half an interval for the next poll), and most of its requests come back empty: with a 100 ms interval about two thirds of them did.
- **Long polling** used one request per event plus one that timed out during the 1.3 s gap. It is as fast as SSE once Nagle is out of the way.
- **The 40 ms:** with the default settings, every long-poll answer took about 44 ms and SSE took about 1 ms. The SSE stream sends its headers once at the start, then one write per event; each long-poll answer is a header write followed by a small body write, and the body write waited for an ACK that the client delayed. Setting `sun.net.httpserver.nodelay=true` removed it. In production servers (Netty, Tomcat, Jetty) `TCP_NODELAY` is commonly on by default, as I know it; check yours if every small response takes about 40 ms.
- **Virtual threads:** the server used `Executors.newVirtualThreadPerTaskExecutor()`, so a held long poll or an open SSE stream parks a cheap virtual thread instead of holding a platform thread. With a fixed pool of 200 platform threads, 200 waiting long polls would stop the server answering anything else.

## 5. SSE: the wire format, a parser, and resuming
> **In one line:** lines of `field: value`, a blank line ends an event, and the `id` you last saw is your bookmark for the reconnect.
>
> **Picture:** a ticker tape with numbered messages; when the tape tears, you tell the operator the last number you read.

```java
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class SseResume {                                                        // Server-Sent Events: the wire format, a parser, and resuming after a dropped connection
    static final class Parser {                                                 // the field rules as I read the WHATWG spec
        String data = null, type = "", lastId = ""; long retry = -1; final List<String> events = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        void line(String l) {
            if (l.isEmpty()) {                                                  // a blank line dispatches the event
                if (data != null) events.add("id=" + lastId + " event=" + (type.isEmpty() ? "message" : type) + " data=" + data.replace("\n", "\\n"));
                data = null; type = ""; return;
            }
            if (l.startsWith(":")) return;                                      // a comment (often used as a heartbeat)
            int c = l.indexOf(':'); String f = c < 0 ? l : l.substring(0, c), v = c < 0 ? "" : l.substring(c + 1);
            if (v.startsWith(" ")) v = v.substring(1);                          // only ONE leading space is removed
            switch (f) {
                case "data" -> data = data == null ? v : data + "\n" + v;      // several data lines join with \n
                case "event" -> type = v;
                case "id" -> { if (!v.contains("\0")) lastId = v; }             // kept for the next events too, and sent back as Last-Event-ID
                case "retry" -> { if (!v.isEmpty() && v.chars().allMatch(Character::isDigit)) retry = Long.parseLong(v); }
                default -> { }                                                  // unknown fields are ignored
            }
        }
        void endOfStream() {                                                    // a lone \r held back at the very end is a line end too; a half-received event is dropped
            if (buf.length() > 0 && buf.charAt(buf.length() - 1) == '\r') line(buf.substring(0, buf.length() - 1));
            buf.setLength(0); data = null; type = "";
        }
        void feed(String chunk) {                                               // bytes arrive in arbitrary pieces; lines end with \n, \r\n or \r
            buf.append(chunk); int i;
            while (true) {
                int n = buf.indexOf("\n"), r = buf.indexOf("\r"); if (n < 0 && r < 0) return;
                if (r >= 0 && (n < 0 || r < n)) { if (r == buf.length() - 1) return; i = r; line(buf.substring(0, i)); buf.delete(0, buf.charAt(i + 1) == '\n' ? i + 2 : i + 1); }
                else { i = n; line(buf.substring(0, i)); buf.delete(0, i + 1); }
            }
        }
    }

    static final List<String> published = new ArrayList<>();                   // event i (1-based) = published.get(i - 1)
    static int keep = 100, firstCut = 5; static boolean firstConnection = true; static final List<String> serverLog = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        System.out.println("parsing tricky input, fed in odd-sized pieces:");
        String wire = ": heartbeat\n\nretry: 1500\nid: 7\nevent: score\ndata: {\"home\":2,\n data:\"away\":1}\n\ndata:  two spaces\r\n\r\nid: 8\ndata\n\nid: 9\n\nevent: ignored-no-data\n\ndata: last\rretry: soon\r\r";
        Parser p = new Parser(); for (int i = 0; i < wire.length(); i += 7) p.feed(wire.substring(i, Math.min(wire.length(), i + 7)));
        List<String> beforeEnd = new ArrayList<>(p.events); p.endOfStream();
        System.out.println("  (" + beforeEnd.size() + " events before end of stream, " + p.events.size() + " after: the last one ends with a lone \\r)");
        for (String e : p.events) System.out.println("  " + e);
        System.out.println("  last id " + p.lastId + ", retry " + p.retry + " ms (\"retry: soon\" ignored)");

        for (int i = 1; i <= 10; i++) published.add("price " + (100 + i));
        HttpServer srv = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        srv.createContext("/prices", ex -> {
            String lei = ex.getRequestHeaders().getFirst("Last-Event-ID"); int from = lei == null ? 0 : Integer.parseInt(lei);
            int oldest = Math.max(1, published.size() - keep + 1);              // the server keeps only the last `keep` events
            ex.getResponseHeaders().add("Content-Type", "text/event-stream"); ex.getResponseHeaders().add("Cache-Control", "no-cache");
            ex.sendResponseHeaders(200, 0); OutputStream o = ex.getResponseBody();
            StringBuilder sb = new StringBuilder("retry: 50\n\n");
            if (from > 0 && from + 1 < oldest) { sb.append("event: reset\ndata: missed events ").append(from + 1).append("-").append(oldest - 1).append(", reload the page\n\n"); from = oldest - 1; }
            int to = firstConnection ? Math.min(firstCut, published.size()) : published.size();
            serverLog.add("request with Last-Event-ID " + (lei == null ? "(none)" : lei) + " -> sending " + (from + 1) + ".." + to + (firstConnection ? ", then dropping the connection" : ""));
            firstConnection = false;
            for (int i = from + 1; i <= to; i++) sb.append("id: ").append(i).append("\ndata: ").append(published.get(i - 1)).append("\n\n");
            o.write(sb.toString().getBytes(StandardCharsets.UTF_8)); o.flush(); ex.close();
        });
        srv.start(); URI uri = URI.create("http://127.0.0.1:" + srv.getAddress().getPort() + "/prices"); HttpClient http = HttpClient.newHttpClient();

        for (String mode : new String[]{"resume with Last-Event-ID", "reconnect without it", "resume after the server forgot"}) {
            firstConnection = true; serverLog.clear(); keep = mode.startsWith("resume after") ? 3 : 100;
            List<Integer> ids = new ArrayList<>(); List<String> other = new ArrayList<>(); Parser c = new Parser(); long waited = 0;
            for (int conn = 0; conn < 2; conn++) {
                if (conn == 1 && mode.startsWith("resume after")) for (int i = 11; i <= 14; i++) published.add("price " + (100 + i));   // more events while the client was away
                HttpRequest.Builder rb = HttpRequest.newBuilder(uri).header("Accept", "text/event-stream");
                if (conn == 1 && !mode.startsWith("reconnect without")) rb.header("Last-Event-ID", c.lastId);
                if (conn == 1) waited += c.retry;                                // a browser waits `retry` ms before reconnecting
                HttpResponse<InputStream> r = http.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
                int before = c.events.size(); c.feed(new String(r.body().readAllBytes(), StandardCharsets.UTF_8)); c.endOfStream();
                for (String e : c.events.subList(before, c.events.size())) { if (e.contains("event=message")) ids.add(Integer.parseInt(e.substring(3, e.indexOf(' ')))); else other.add(e); }
            }
            Set<Integer> seen = new HashSet<>(); int dup = 0; for (int x : ids) if (!seen.add(x)) dup++; int missing = 0; for (int i = 1; i <= published.size(); i++) if (!seen.contains(i)) missing++;
            System.out.println(mode + ":");
            for (String l : serverLog) System.out.println("  server: " + l);
            for (String o2 : other) System.out.println("  client got: " + o2);
            System.out.println("  client ids " + ids + " -> duplicates " + dup + ", missing " + missing + " of " + published.size() + ", waited " + waited + " ms (retry) before reconnecting");
            while (published.size() > 10) published.remove(published.size() - 1);
        }
        srv.stop(0);
    }
}
```

Real output (JDK 21):

```text
parsing tricky input, fed in odd-sized pieces:
  (3 events before end of stream, 4 after: the last one ends with a lone \r)
  id=7 event=score data={"home":2,
  id=7 event=message data= two spaces
  id=8 event=message data=
  id=9 event=message data=last
  last id 9, retry 1500 ms ("retry: soon" ignored)
resume with Last-Event-ID:
  server: request with Last-Event-ID (none) -> sending 1..5, then dropping the connection
  server: request with Last-Event-ID 5 -> sending 6..10
  client ids [1, 2, 3, 4, 5, 6, 7, 8, 9, 10] -> duplicates 0, missing 0 of 10, waited 50 ms (retry) before reconnecting
reconnect without it:
  server: request with Last-Event-ID (none) -> sending 1..5, then dropping the connection
  server: request with Last-Event-ID (none) -> sending 1..10
  client ids [1, 2, 3, 4, 5, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10] -> duplicates 5, missing 0 of 10, waited 50 ms (retry) before reconnecting
resume after the server forgot:
  server: request with Last-Event-ID (none) -> sending 1..5, then dropping the connection
  server: request with Last-Event-ID 5 -> sending 12..14
  client got: id=5 event=reset data=missed events 6-11, reload the page
  client ids [1, 2, 3, 4, 5, 12, 13, 14] -> duplicates 0, missing 6 of 14, waited 50 ms (retry) before reconnecting
```

What the parser shows (rules as I read the WHATWG spec; the output is from the run):
- `data: {"home":2,` then ` data:"away":1}`: the second line **starts with a space**, so its field name is ` data`, unknown, and ignored. The event has only the first line. That's a real bug source when someone pretty-prints JSON over SSE: send each line with its own `data:` prefix, no indentation before it.
- `data:  two spaces`: only **one** space after the colon is removed.
- A line `data` with no colon is the field `data` with an empty value, so `id: 8` + `data` dispatches an event with empty data. `id: 9` alone dispatches nothing but still moves the last id to 9.
- `retry: soon` is ignored (digits only); comments (`: heartbeat`) are ignored, which is exactly why they make good heartbeats.
- `\r`, `\n` and `\r\n` all end lines, and bytes arrive in arbitrary pieces (the parser was fed 7 characters at a time), so a lone `\r` at the end of the buffer must wait for the next piece, and be processed at the end of the stream.

What resuming shows:
- **With `Last-Event-ID`:** 10 of 10 events, no duplicates, after waiting the server's `retry: 50`.
- **Without it:** the server can't know where the client stopped and sends everything again: 5 duplicates. (A server that sent only new events would lose them instead.)
- **When the server has forgotten** (it keeps only the last 3 events and 4 more arrived while the client was away): resuming can't fill the gap, so the server says so with an `event: reset`, and the client reloads a snapshot. 6 events were never delivered as events, and that's the honest outcome: the page must refetch the state.

## 6. WebSocket: the handshake and frames by hand
> **In one line:** a hash proves the handshake, and every frame is a two-byte header, an optional longer length, a mask on client frames, and the payload.
>
> **Picture:** a secret handshake at the door, then envelopes with a size written on the front.

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public class WsFrames {                                                          // the WebSocket handshake and frame format (RFC 6455), by hand
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";       // a fixed string from the RFC
    static String accept(String key) throws Exception {                         // the server proves it understood the WebSocket handshake
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
    }
    static byte[] encode(boolean fin, int opcode, byte[] payload, byte[] mask) {  // mask == null: server to client (never masked); client to server must be masked
        ByteArrayOutputStream o = new ByteArrayOutputStream(); int n = payload.length;
        o.write((fin ? 0x80 : 0) | opcode);
        int m = mask != null ? 0x80 : 0;
        if (n <= 125) o.write(m | n);
        else if (n <= 0xFFFF) { o.write(m | 126); o.write(n >>> 8); o.write(n & 0xFF); }      // 16-bit length
        else { o.write(m | 127); for (int s = 56; s >= 0; s -= 8) o.write((int) ((long) n >>> s) & 0xFF); }   // 64-bit length
        if (mask != null) { o.writeBytes(mask); for (int i = 0; i < n; i++) o.write(payload[i] ^ mask[i % 4]); } else o.writeBytes(payload);
        return o.toByteArray();
    }
    record Frame(boolean fin, int opcode, boolean masked, byte[] payload, int headerBytes) {}
    static Frame decode(byte[] b) {
        int i = 0; boolean fin = (b[i] & 0x80) != 0; int op = b[i++] & 0x0F; boolean masked = (b[i] & 0x80) != 0; long n = b[i++] & 0x7F;
        if (n == 126) { n = ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF); i += 2; }
        else if (n == 127) { n = 0; for (int k = 0; k < 8; k++) n = (n << 8) | (b[i++] & 0xFF); }
        byte[] mk = null; if (masked) { mk = Arrays.copyOfRange(b, i, i + 4); i += 4; }
        byte[] p = Arrays.copyOfRange(b, i, i + (int) n); if (masked) for (int k = 0; k < p.length; k++) p[k] ^= mk[k % 4];
        return new Frame(fin, op, masked, p, i);
    }
    static String hex(byte[] b, int max) { StringBuilder s = new StringBuilder(); for (int i = 0; i < Math.min(max, b.length); i++) s.append(String.format("%02x ", b[i])); return s.toString().trim() + (b.length > max ? " ..." : ""); }

    public static void main(String[] a) throws Exception {
        System.out.println("handshake:");
        System.out.println("  key dGhlIHNhbXBsZSBub25jZQ== -> Sec-WebSocket-Accept " + accept("dGhlIHNhbXBsZSBub25jZQ==") + "   (the RFC's example answer is s3pPLMBiTxaQ9kYGzzhZRbK+xOo=)");
        System.out.println("frames:");
        byte[] hello = "Hello".getBytes(StandardCharsets.UTF_8), mask = {0x37, (byte) 0xfa, 0x21, 0x3d};
        System.out.println("  text \"Hello\", server to client (no mask):  " + hex(encode(true, 1, hello, null), 20) + "   (RFC: 81 05 48 65 6c 6c 6f)");
        byte[] cm = encode(true, 1, hello, mask);
        System.out.println("  text \"Hello\", client to server (masked):   " + hex(cm, 20) + "   (RFC: 81 85 37 fa 21 3d 7f 9f 4d 51 58)");
        Frame f = decode(cm); System.out.println("  decoded: fin=" + f.fin() + " opcode=" + f.opcode() + " masked=" + f.masked() + " text=\"" + new String(f.payload(), StandardCharsets.UTF_8) + "\"");
        System.out.println("header size by payload length (server frame / client frame):");
        for (int n : new int[]{0, 125, 126, 65_535, 65_536, 1_000_000}) {
            byte[] p = new byte[n]; Frame s = decode(encode(true, 2, p, null)), c = decode(encode(true, 2, p, mask));
            System.out.printf("  %,9d bytes -> %2d / %2d header bytes, first bytes %s%n", n, s.headerBytes(), c.headerBytes(), hex(encode(true, 2, p, null), 4));
        }
        System.out.println("a message in three fragments (FIN only on the last; continuation opcode 0):");
        String[] parts = {"Hel", "lo, ", "world"}; ByteArrayOutputStream wire = new ByteArrayOutputStream();
        for (int i = 0; i < 3; i++) wire.writeBytes(encode(i == 2, i == 0 ? 1 : 0, parts[i].getBytes(StandardCharsets.UTF_8), null));
        byte[] w = wire.toByteArray(); int off = 0; StringBuilder msg = new StringBuilder();
        while (off < w.length) { Frame g = decode(Arrays.copyOfRange(w, off, w.length)); System.out.println("  fin=" + g.fin() + " opcode=" + g.opcode() + " payload=\"" + new String(g.payload(), StandardCharsets.UTF_8) + "\""); msg.append(new String(g.payload(), StandardCharsets.UTF_8)); off += g.headerBytes() + g.payload().length; }
        System.out.println("  reassembled: \"" + msg + "\"");
        System.out.println("control frames:");
        byte[] close = {0x03, (byte) 0xE8, 'b', 'y', 'e'};                        // close code 1000 (normal) + a reason
        Frame cf = decode(encode(true, 8, close, null)); System.out.println("  close: " + hex(encode(true, 8, close, null), 20) + " -> code " + (((cf.payload()[0] & 0xFF) << 8) | (cf.payload()[1] & 0xFF)) + " reason \"" + new String(cf.payload(), 2, cf.payload().length - 2, StandardCharsets.UTF_8) + "\"");
        System.out.println("  ping \"hb\": " + hex(encode(true, 9, "hb".getBytes(), null), 20) + "; the pong echoes it: " + hex(encode(true, 10, "hb".getBytes(), null), 20));
        System.out.println("UTF-8 text: length is in bytes, not characters:");
        String s = "Goal! ⚽ 2–1"; byte[] u = s.getBytes(StandardCharsets.UTF_8);
        System.out.println("  \"" + s + "\" is " + s.length() + " chars, " + u.length + " bytes -> length byte " + String.format("%02x", encode(true, 1, u, null)[1]));
    }
}
```

Real output (JDK 21):

```text
handshake:
  key dGhlIHNhbXBsZSBub25jZQ== -> Sec-WebSocket-Accept s3pPLMBiTxaQ9kYGzzhZRbK+xOo=   (the RFC's example answer is s3pPLMBiTxaQ9kYGzzhZRbK+xOo=)
frames:
  text "Hello", server to client (no mask):  81 05 48 65 6c 6c 6f   (RFC: 81 05 48 65 6c 6c 6f)
  text "Hello", client to server (masked):   81 85 37 fa 21 3d 7f 9f 4d 51 58   (RFC: 81 85 37 fa 21 3d 7f 9f 4d 51 58)
  decoded: fin=true opcode=1 masked=true text="Hello"
header size by payload length (server frame / client frame):
          0 bytes ->  2 /  6 header bytes, first bytes 82 00
        125 bytes ->  2 /  6 header bytes, first bytes 82 7d 00 00 ...
        126 bytes ->  4 /  8 header bytes, first bytes 82 7e 00 7e ...
     65,535 bytes ->  4 /  8 header bytes, first bytes 82 7e ff ff ...
     65,536 bytes -> 10 / 14 header bytes, first bytes 82 7f 00 00 ...
  1,000,000 bytes -> 10 / 14 header bytes, first bytes 82 7f 00 00 ...
a message in three fragments (FIN only on the last; continuation opcode 0):
  fin=false opcode=1 payload="Hel"
  fin=false opcode=0 payload="lo, "
  fin=true opcode=0 payload="world"
  reassembled: "Hello, world"
control frames:
  close: 88 05 03 e8 62 79 65 -> code 1000 reason "bye"
  ping "hb": 89 02 68 62; the pong echoes it: 8a 02 68 62
UTF-8 text: length is in bytes, not characters:
  "Goal! ⚽ 2–1" is 11 chars, 15 bytes -> length byte 0f
```

- **The handshake answer** is base64(SHA-1(key + a fixed GUID)); the program reproduces the RFC's example exactly. It only proves the server understood WebSocket; it's not security (use `wss://` and normal authentication for that).
- **The header grows with the payload:** 2 bytes up to 125 bytes of payload, 4 bytes up to 65,535, 10 bytes beyond; client frames add a 4-byte mask key. Lengths count **bytes**: `"Goal! ⚽ 2–1"` is 11 Java chars but 15 UTF-8 bytes.
- **Fragmentation:** a message can be split into frames; only the last has FIN set, and the later ones use opcode 0.
- **Control frames** (close 8, ping 9, pong 10) carry at most 125 bytes and can arrive between the fragments of a message. A close carries a 2-byte code (1000 = normal) and an optional reason.

## 7. A WebSocket server the JDK client talks to
> **In one line:** about 60 lines of server on a plain socket is enough for the JDK's real client: echo, broadcast, ping/pong, big messages, fragments, UTF-8 and the close handshake.
>
> **Picture:** building a telephone exchange from parts and calling it from a real phone.

```java
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

public class WsServer {                                                         // a tiny WebSocket server on a plain ServerSocket, tested with the JDK's own WebSocket client
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    static final List<Conn> conns = new CopyOnWriteArrayList<>(); static final List<String> serverLog = Collections.synchronizedList(new ArrayList<>());

    static final class Conn {
        final Socket s; final InputStream in; final OutputStream out; final String name;
        Conn(Socket s, String name) throws IOException { this.s = s; in = new BufferedInputStream(s.getInputStream()); out = s.getOutputStream(); this.name = name; }
        synchronized void send(int opcode, byte[] p) throws IOException {        // server frames are never masked; one lock so two threads never interleave frames
            ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(0x80 | opcode); int n = p.length;
            if (n <= 125) o.write(n); else if (n <= 0xFFFF) { o.write(126); o.write(n >>> 8); o.write(n & 0xFF); } else { o.write(127); for (int sh = 56; sh >= 0; sh -= 8) o.write((int) ((long) n >>> sh) & 0xFF); }
            o.writeBytes(p); out.write(o.toByteArray()); out.flush();
        }
        int[] hdr = new int[1];
        byte[] readFrame() throws IOException {                                 // returns the payload; hdr[0] = fin bit << 8 | opcode
            int b0 = in.read(), b1 = in.read(); if (b0 < 0 || b1 < 0) throw new EOFException();
            if ((b1 & 0x80) == 0) throw new IOException("client frame not masked");   // RFC: the server must close the connection
            long n = b1 & 0x7F; if (n == 126) n = (in.read() << 8) | in.read(); else if (n == 127) { n = 0; for (int k = 0; k < 8; k++) n = (n << 8) | in.read(); }
            byte[] mk = in.readNBytes(4), p = in.readNBytes((int) n); for (int k = 0; k < p.length; k++) p[k] ^= mk[k % 4];
            hdr[0] = (b0 & 0x80) << 1 | (b0 & 0x0F); return p;
        }
    }

    static String readLine(InputStream in) throws IOException {                // one header line, up to CRLF, byte by byte
        StringBuilder b = new StringBuilder(); int ch;
        while ((ch = in.read()) >= 0) { if (ch == '\n') break; if (ch != '\r') b.append((char) ch); }
        return ch < 0 && b.length() == 0 ? null : b.toString();
    }
    static void serve(Socket s, int id) {
        try {
            Conn c = new Conn(s, "c" + id); Map<String, String> h = new HashMap<>(); String line = readLine(c.in), first = line;   // headers and frames from ONE buffered stream: a separate reader could swallow frame bytes
            while ((line = readLine(c.in)) != null && !line.isEmpty()) { int k = line.indexOf(':'); h.put(line.substring(0, k).trim().toLowerCase(), line.substring(k + 1).trim()); }
            if (!"websocket".equalsIgnoreCase(h.get("upgrade")) || h.get("sec-websocket-key") == null) { s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".getBytes()); s.close(); return; }
            String acc = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((h.get("sec-websocket-key") + GUID).getBytes(StandardCharsets.US_ASCII)));
            s.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + acc + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            conns.add(c); serverLog.add("c" + id + " upgraded (" + first + ", version " + h.get("sec-websocket-version") + ")");
            ByteArrayOutputStream msg = new ByteArrayOutputStream(); int frames = 0;
            while (true) {
                byte[] p = c.readFrame(); int op = c.hdr[0] & 0x0F; boolean fin = (c.hdr[0] & 0x100) != 0;
                if (op == 9) { c.send(10, p); continue; }                         // ping -> pong with the same payload
                if (op == 10) continue;
                if (op == 8) { serverLog.add(c.name + " closed with code " + (p.length >= 2 ? ((p[0] & 0xFF) << 8 | (p[1] & 0xFF)) : 1005)); c.send(8, p.length >= 2 ? Arrays.copyOf(p, 2) : p); conns.remove(c); s.close(); return; }
                msg.writeBytes(p); frames++; if (!fin) continue;                  // continuation frames until FIN
                String text = msg.toString(StandardCharsets.UTF_8); int nf = frames; msg.reset(); frames = 0;
                if (text.startsWith("broadcast:")) { for (Conn o : conns) o.send(1, text.substring(10).getBytes(StandardCharsets.UTF_8)); }
                else c.send(1, ("echo: " + (text.length() > 40 ? text.length() + " chars in " + nf + " frame(s)" : text)).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) { serverLog.add("connection " + id + " ended: " + e.getMessage()); }
    }

    static final class Client implements WebSocket.Listener {                 // collects whole messages (the JDK may deliver a message in parts)
        final BlockingQueue<String> got = new LinkedBlockingQueue<>(); final StringBuilder part = new StringBuilder();
        public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) { part.append(d); if (last) { got.add(part.toString()); part.setLength(0); } w.request(1); return null; }
        public CompletionStage<?> onPong(WebSocket w, ByteBuffer m) { got.add("pong " + StandardCharsets.UTF_8.decode(m)); w.request(1); return null; }
        public CompletionStage<?> onClose(WebSocket w, int code, String reason) { got.add("closed by server, code " + code); return null; }
        String next() throws InterruptedException { String s = got.poll(5, TimeUnit.SECONDS); return s == null ? "(nothing within 5 s)" : s; }
    }

    public static void main(String[] args) throws Exception {
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress()); int port = ss.getLocalPort();
        Thread acceptor = new Thread(() -> { int id = 1; try { while (true) { Socket s = ss.accept(); int i = id++; Thread t = new Thread(() -> serve(s, i)); t.setDaemon(true); t.start(); } } catch (IOException e) { } });
        acceptor.setDaemon(true); acceptor.start();
        HttpClient http = HttpClient.newHttpClient(); URI uri = URI.create("ws://127.0.0.1:" + port + "/live");
        Client a = new Client(), b = new Client(), c = new Client();
        WebSocket wa = http.newWebSocketBuilder().buildAsync(uri, a).get(5, TimeUnit.SECONDS);
        System.out.println("1. the JDK client connected (handshake accepted)");
        wa.sendText("hello", true).get(); System.out.println("2. A sends \"hello\"            -> A gets: " + a.next());
        WebSocket wb = http.newWebSocketBuilder().buildAsync(uri, b).get(5, TimeUnit.SECONDS), wc = http.newWebSocketBuilder().buildAsync(uri, c).get(5, TimeUnit.SECONDS);
        wa.sendText("broadcast:goal! 2-1", true).get();
        System.out.println("3. B and C connect; A sends broadcast:goal! 2-1 -> A: " + a.next() + " | B: " + b.next() + " | C: " + c.next());
        wa.sendPing(ByteBuffer.wrap("hb-1".getBytes())).get(); System.out.println("4. A sends a ping \"hb-1\"       -> A gets: " + a.next());
        String big = "x".repeat(70_000); wa.sendText(big, true).get(); System.out.println("5. A sends 70,000 chars       -> A gets: " + a.next());
        wa.sendText("Hel", false).get(); wa.sendText("lo, ", false).get(); wa.sendText("world", true).get();
        System.out.println("6. A sends one message in 3 parts -> A gets: " + a.next());
        String uni = "Goal! ⚽ 2–1"; wa.sendText(uni, true).get(); System.out.println("7. A sends \"" + uni + "\"     -> A gets: " + a.next());
        wa.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(); System.out.println("8. A closes with 1000 \"bye\"   -> A gets: " + a.next());
        wb.sendText("broadcast:B is still here", true).get(); System.out.println("9. B broadcasts after A left  -> B: " + b.next() + " | C: " + c.next() + " | A: " + (a.got.poll(300, TimeUnit.MILLISECONDS) == null ? "(nothing: A is gone)" : "unexpected"));
        Socket raw = new Socket(InetAddress.getLoopbackAddress(), port);       // a plain HTTP request without the Upgrade header
        raw.getOutputStream().write("GET /live HTTP/1.1\r\nHost: x\r\n\r\n".getBytes()); System.out.println("10. a plain HTTP GET (no Upgrade) -> " + new BufferedReader(new InputStreamReader(raw.getInputStream())).readLine()); raw.close();
        wb.sendClose(1000, "").get(); b.next(); wc.sendClose(1000, "").get(); c.next();   // one at a time, so the log order is the same every run
        System.out.println("server log:"); List<String> log; synchronized (serverLog) { log = new ArrayList<>(serverLog); } for (String l : log) System.out.println("  " + l);
    }
}
```

Real output (JDK 21):

```text
1. the JDK client connected (handshake accepted)
2. A sends "hello"            -> A gets: echo: hello
3. B and C connect; A sends broadcast:goal! 2-1 -> A: goal! 2-1 | B: goal! 2-1 | C: goal! 2-1
4. A sends a ping "hb-1"       -> A gets: pong hb-1
5. A sends 70,000 chars       -> A gets: echo: 70000 chars in 5 frame(s)
6. A sends one message in 3 parts -> A gets: echo: Hello, world
7. A sends "Goal! ⚽ 2–1"     -> A gets: echo: Goal! ⚽ 2–1
8. A closes with 1000 "bye"   -> A gets: closed by server, code 1000
9. B broadcasts after A left  -> B: B is still here | C: B is still here | A: (nothing: A is gone)
10. a plain HTTP GET (no Upgrade) -> HTTP/1.1 400 Bad Request
server log:
  c1 upgraded (GET /live HTTP/1.1, version 13)
  c2 upgraded (GET /live HTTP/1.1, version 13)
  c3 upgraded (GET /live HTTP/1.1, version 13)
  c1 closed with code 1000
  c2 closed with code 1000
  c3 closed with code 1000
```

- **The 70,000-character message arrived as 5 frames.** The JDK client splits large messages (the frame size is its choice; I didn't look up its buffer size), so a server that ignores continuation frames would have broken on the first big message.
- **Broadcast** uses a `CopyOnWriteArrayList` of connections (cheap to iterate while others join or leave) and a lock per connection for writes, so two threads never interleave the bytes of two frames on one socket.
- **The server must refuse unmasked client frames** (it closes the connection); and a plain `GET` without `Upgrade` gets a `400`.
- **Don't write your own in production.** Use the server's WebSocket support (Jakarta WebSocket in Tomcat or Jetty, Spring's WebSocket support, Netty, or Undertow, as I know them). Writing one here is to understand what they do: handshake, framing, masking, fragments, ping/pong, close.

## 8. Slow clients: four ways to queue
> **In one line:** a server that queues without limit for a slow client runs out of memory; bound the queue and choose what to give up: old messages, the connection, or intermediate values.
>
> **Picture:** a newsagent saving papers for a customer on holiday: keep them all, keep the last 200, cancel the order, or keep only today's paper per title.

```java
import java.util.*;

public class SlowClient {                                                      // one slow client, four ways to queue for it (a simulation in 1 ms steps; the same output every run)
    record Msg(int key, int version, long sentAt) {}
    public static void main(String[] args) {
        int keys = 20; long sendEvery = 20, readEveryX3 = 100, end = 60_000, drainUntil = 120_000, freezeFrom = 30_000, freezeTo = 40_000; int bytesPerMsg = 200; int unboundedPeak = 0;
        System.out.println("the server sends 50 updates/s for 60 s (prices for 20 symbols); the client reads 30/s and freezes from 30 s to 40 s (a train in a tunnel)");
        for (String policy : new String[]{"unbounded queue", "bounded 200, drop oldest", "bounded 200, disconnect", "latest value per key"}) {
            ArrayDeque<Msg> q = new ArrayDeque<>(); LinkedHashMap<Integer, Msg> latest = new LinkedHashMap<>();   // the last policy keeps one pending message per key
            int[] serverVer = new int[keys], clientVer = new int[keys]; int sent = 0, delivered = 0, dropped = 0, replaced = 0, maxQ = 0; long maxDelay = 0, disconnectedAt = -1, readCredit = 0;
            for (long t = 1; t <= drainUntil; t++) {
                if (t <= end && t % sendEvery == 0 && disconnectedAt < 0) {
                    int k = sent % keys; serverVer[k]++; Msg m = new Msg(k, serverVer[k], t); sent++;
                    switch (policy) {
                        case "unbounded queue" -> q.add(m);
                        case "bounded 200, drop oldest" -> { if (q.size() == 200) { q.poll(); dropped++; } q.add(m); }
                        case "bounded 200, disconnect" -> { if (q.size() == 200) { disconnectedAt = t; q.clear(); } else q.add(m); }
                        default -> { if (latest.remove(k) != null) replaced++; latest.put(k, m); }      // replace the pending update for this symbol (and move it to the back)
                    }
                }
                int size = policy.startsWith("latest") ? latest.size() : q.size(); maxQ = Math.max(maxQ, size);
                boolean frozen = t >= freezeFrom && t < freezeTo; if (!frozen) readCredit += 3;   // 3 credits per ms, 100 per message = 30 messages/s
                while (readCredit >= readEveryX3 && size > 0) {
                    readCredit -= readEveryX3; Msg m;
                    if (policy.startsWith("latest")) { Integer k0 = latest.keySet().iterator().next(); m = latest.remove(k0); } else m = q.poll();
                    delivered++; clientVer[m.key()] = Math.max(clientVer[m.key()], m.version()); maxDelay = Math.max(maxDelay, t - m.sentAt());
                    size = policy.startsWith("latest") ? latest.size() : q.size();
                }
                if (size == 0) readCredit = Math.min(readCredit, readEveryX3);  // an idle reader doesn't bank credit
            }
            if (policy.startsWith("unbounded")) unboundedPeak = maxQ;
            int stale = 0; for (int k = 0; k < keys; k++) if (clientVer[k] != serverVer[k]) stale++;
            System.out.printf("  %-26s sent %,d, delivered %,d, dropped %,d, replaced %,d, peak queue %,d (about %,d KB at %d bytes each), worst delay %.1f s, symbols stale at the end %d of %d%s%n",
                policy, sent, delivered, dropped, replaced, maxQ, maxQ * bytesPerMsg / 1024, bytesPerMsg, maxDelay / 1000.0, stale, keys, disconnectedAt >= 0 ? ", disconnected at " + disconnectedAt / 1000.0 + " s" : "");
        }
        System.out.printf("if 10,000 clients were this slow at once, the unbounded queues alone would hold %,d MB (10,000 x %,d messages x %d bytes)%n", 10_000L * unboundedPeak * bytesPerMsg / 1_000_000, unboundedPeak, bytesPerMsg);
    }
}
```

Real output (JDK 21):

```text
the server sends 50 updates/s for 60 s (prices for 20 symbols); the client reads 30/s and freezes from 30 s to 40 s (a train in a tunnel)
  unbounded queue            sent 3,000, delivered 3,000, dropped 0, replaced 0, peak queue 1,501 (about 293 KB at 200 bytes each), worst delay 50.0 s, symbols stale at the end 0 of 20
  bounded 200, drop oldest   sent 3,000, delivered 1,699, dropped 1,301, replaced 0, peak queue 200 (about 39 KB at 200 bytes each), worst delay 6.6 s, symbols stale at the end 0 of 20
  bounded 200, disconnect    sent 500, delivered 299, dropped 0, replaced 0, peak queue 200 (about 39 KB at 200 bytes each), worst delay 4.0 s, symbols stale at the end 20 of 20, disconnected at 10.0 s
  latest value per key       sent 3,000, delivered 1,519, dropped 0, replaced 1,481, peak queue 20 (about 3 KB at 200 bytes each), worst delay 0.6 s, symbols stale at the end 0 of 20
if 10,000 clients were this slow at once, the unbounded queues alone would hold 3,002 MB (10,000 x 1,501 messages x 200 bytes)
```

Note that the client reads 30 a second while the server sends 50, so its queue grows by 20 a second **even before** the 10-second freeze.

| Policy | Memory per slow client | What the client loses | Good for |
|---|---|---|---|
| Unbounded | grows without limit (1,501 messages here) | nothing, but news is 50 s late | never, for push |
| Bounded, drop oldest | fixed | old messages (1,301 here) | feeds where recent matters, with gaps acceptable |
| Bounded, disconnect | fixed | the connection; it must reconnect and resync | streams where every message matters (resume from a log) |
| Latest value per key (conflation) | one per key (20 here) | intermediate values only; the latest is always delivered | prices, scores, positions, presence |

Conflation delivered fewer messages than the unbounded queue but kept every symbol current, with a worst delay of 0.6 s instead of 50 s.

## 9. Heartbeats, timeouts and reconnects
> **In one line:** something on the path will cut an idle connection, so send a small message regularly, notice a silent peer, and reconnect with backoff and jitter.
>
> **Picture:** a lighthouse that flashes every 15 seconds so ships know it's still there.

- **Why:** load balancers and proxies close idle connections (60 s is a common default for load balancer idle timeouts, as I know it). Send a heartbeat comfortably below that: every 15–30 s.
- **SSE:** a comment line `: ping`; the client ignores it. **WebSocket:** a ping frame; the other side must answer with a pong carrying the same payload (the run's step 4).
- **Detecting a dead peer:** no pong (or no data) for two or three heartbeat intervals means the connection is gone even if TCP hasn't noticed.
- **Reconnect with backoff and jitter** (Day 29): after a server deploy, every client reconnects at once; random delays spread the load. SSE's `retry:` lets the server set the base delay.
- **Deploys:** draining a server cuts its streams; clients resume from their last id on another server, which needs the event log to be shared (Redis streams, Kafka, a database table), not kept in one server's memory.

## 10. Real systems (as I know them, not run)
> **In one line:** what the frameworks and infrastructure give you.
>
> **Picture:** the factory-made versions of today's parts.

- **Spring:** `SseEmitter` (Spring MVC) or `Flux<ServerSentEvent>` (WebFlux) for SSE; `@EnableWebSocket` with a `WebSocketHandler`, or STOMP over WebSocket with a message broker, for WebSockets.
- **Jakarta WebSocket** (`@ServerEndpoint`) in Tomcat, Jetty and others.
- **Nginx in front of SSE:** turn proxy buffering off for the stream (for example the `X-Accel-Buffering: no` response header) or events arrive in bursts; raise the read timeout above your heartbeat.
- **Scaling out:** each server holds its own connections; an event must reach all servers (Redis pub/sub, Kafka) and each server fans out to its own clients. Sticky sessions are needed for long polling only if state lives in one server's memory.
- **Managed services** (API gateways with WebSocket support, Pusher, Ably, Firebase): they hold the connections; your backend publishes events to them.

## 11. Java built-ins used today, explained
> **In one line:** what each JDK piece does and costs.
>
> **Picture:** the toolbox.

| Built-in | What it does inside | Cost / caveat |
|---|---|---|
| `HttpServer.create` + `createContext` | a small HTTP/1.1 server in the JDK (`jdk.httpserver` module); one handler per path | fine for tools and tests; not a production web server |
| `sendResponseHeaders(200, 0)` | length 0 means chunked: the body can be written in pieces for as long as you like (how SSE works) | `-1` means no body; a positive number is a fixed length |
| `sun.net.httpserver.nodelay` | a system property that sets `TCP_NODELAY` on the server's sockets | read when the server starts; implementation-specific, not a standard API |
| `Executors.newVirtualThreadPerTaskExecutor()` | one virtual thread per task; blocking parks it cheaply | ideal for many held connections |
| `HttpClient` + `BodyHandlers.ofInputStream()` | gives the body as a stream you can read while it arrives | needed for SSE; `ofString()` would wait for the end |
| `java.net.http.WebSocket` + `Listener` | the JDK WebSocket client; `onText` may deliver one message in parts (`last` flag); call `request(1)` for more | the listener must not block for long |
| `ServerSocket` / `Socket` | plain TCP | you write the protocol |
| `MessageDigest.getInstance("SHA-1")` + `Base64` | the handshake hash | SHA-1 is fine here: it's a protocol check, not security |
| `CopyOnWriteArrayList` | copies the array on every change; iteration never throws | good for lists read far more often than changed (connections) |
| `synchronized` send per connection | one frame at a time per socket | without it two threads can interleave frame bytes |
| `LinkedHashMap` (conflation) | remove + put moves a key to the back; the first key is the oldest pending | O(1) |

## 12. Common mistakes
> **In one line:** the bugs that show up in real push systems.
>
> **Picture:** a scoreboard that freezes during the final.

1. **No resume:** reconnects lose or repeat events because events have no ids.
2. **Keeping the replay buffer in one server's memory**: a deploy or a different server loses it.
3. **No heartbeats:** idle connections cut by a load balancer at 60 s; clients think they're connected.
4. **Unbounded per-client queues:** one slow phone eats the heap (3 GB for 10,000 such clients in §8's arithmetic).
5. **Blocking a platform thread per connection** with a fixed pool: the server stops answering.
6. **Pretty-printed JSON over SSE** with leading spaces on `data` lines: half the event vanishes.
7. **A proxy that buffers the SSE response**: events arrive in bursts or at the end.
8. **Ignoring continuation frames** or assuming `onText` gives whole messages.
9. **Two threads writing to one WebSocket** without a lock: corrupted frames.
10. **Using WebSockets where SSE would do**: more code for reconnects, auth and proxies, for no gain.
11. **Every client reconnecting at the same moment** after a deploy (no jitter).
12. **Short polling every second "because it's simple"** for 100,000 clients: 100,000 requests a second, mostly empty.

## 13. Every-corner checklist
> **In one line:** tick these before shipping a live feature.
>
> **Picture:** the pre-match checklist.

- [ ] Method chosen for the direction of traffic (SSE for server → client).
- [ ] Every event has an id; reconnect resumes from it; a gap too old is reported (reset + snapshot).
- [ ] Replay buffer shared between servers, with a stated size or age.
- [ ] Heartbeats below every idle timeout; dead peers detected.
- [ ] Reconnect with backoff and jitter.
- [ ] Per-client queue bounded, with a policy: drop oldest, disconnect, or conflate.
- [ ] Held connections don't hold platform threads.
- [ ] Small responses don't wait 40 ms (TCP_NODELAY).
- [ ] Proxies don't buffer the stream; timeouts above the heartbeat.
- [ ] WebSocket: continuation frames, ping/pong, close codes, one writer per socket, `wss://` and auth on the handshake.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **SSE or WebSocket?** SSE for server-to-client updates (simpler, plain HTTP, built-in resume); WebSocket when the client sends a lot too.
2. **How does long polling work?** The server holds the request until there's news or a timeout; the client immediately asks again.
3. **How do you avoid losing events on reconnect?** Ids on every event; the client sends the last id; the server replays from a shared log; if the gap is too old, send a reset and the client reloads.
4. **How does a WebSocket connection start?** An HTTP GET with `Upgrade: websocket` and a random key; the server replies 101 with base64(SHA-1(key + GUID)).
5. **Why are client frames masked?** So a client can't craft bytes that a confused proxy would cache as an HTTP response, as I know the reason.
6. **What's a heartbeat for?** Keeping idle connections open through proxies and detecting dead peers.
7. **What do you do with a slow client?** Bound its queue, and drop oldest, disconnect, or keep only the latest per key.
8. **How do you scale to a million connections?** Many servers each holding connections (virtual threads or an event loop), a pub/sub bus between them, and per-client bounded queues.
9. **Why would every small response take 40 ms?** Nagle's algorithm plus delayed ACK when a response is written in two small pieces; turn on TCP_NODELAY.
10. **What does `retry:` do?** Tells the SSE client how long to wait before reconnecting.
11. **Can SSE send binary?** No, text only; base64 it or use WebSocket.
12. **What's the cost of short polling?** Requests when nothing happens, and a delay of about half the interval on average.

## 15. Scenario-based questions
> **In one line:** real incidents and what you'd do.
>
> **Picture:** the on-call channel during a cup final.

1. **"Live scores freeze after exactly one minute of no goals."** An idle timeout on the load balancer; send heartbeats every 15–30 s.
2. **"After a deploy, users see the same goal twice."** Reconnects without `Last-Event-ID`, or a server that replays from the start; use ids and resume.
3. **"Memory climbs during big matches until the servers restart."** Unbounded per-client queues for slow mobile clients; bound and conflate.
4. **"Our long-poll endpoint always takes 40 ms more than the database query."** Nagle and delayed ACK; set TCP_NODELAY.
5. **"Events arrive in bursts of 30 every few seconds."** A buffering proxy in front of SSE; disable buffering for the stream.
6. **"The chat breaks when someone pastes a long message."** The server ignores continuation frames; handle fragmentation.
7. **"Thousands of reconnects per second right after each deploy."** No jitter; randomise the reconnect delay and raise `retry:`.

## 16. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 45 practice problems](day-45-practice-problems.md): 12 problems that implement these rules by hand.

**Quick revision:**
- Polling: delay ≈ half the interval; long poll: one request per event batch; SSE: one stream, server → client; WebSocket: two-way frames.
- SSE: `field: value`, blank line ends an event, one leading space removed, `id` → `Last-Event-ID`, `retry:` in ms, `:` comments as heartbeats.
- WebSocket: accept = base64(SHA-1(key + GUID)); 2/4/10-byte headers; client frames masked; FIN + continuation; close 1000; ping → pong.
- Resume from a shared log; reset + snapshot if too old.
- Heartbeats below idle timeouts; reconnect with jitter.
- Slow clients: bounded queue + drop oldest / disconnect / conflate.
- 40 ms on small responses: TCP_NODELAY.
