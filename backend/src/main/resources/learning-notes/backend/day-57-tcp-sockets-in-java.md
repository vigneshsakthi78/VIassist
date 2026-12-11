# Backend Day 57: TCP Sockets in Java (a byte stream with no message boundaries, reads that return part of a message, length-prefixed framing with `readFully`, half-close with `shutdownOutput`, read timeouts that leave the socket usable, refused connections, writes to a closed peer, the accept backlog, resets from `SO_LINGER 0`, the 40 ms Nagle and delayed-ACK stall, one-byte writes against buffers, connection reuse, and 2,000 connections served by platform threads, virtual threads and one NIO selector)

**Goal:**
- Know what a TCP socket promises (bytes in order, or an error) and what it doesn't (messages, timing, knowing the peer read your data), and write socket code that survives that.
- Know what socket operations cost: small writes, unbuffered streams, new connections, and a thread per connection.
- Ready for: "Why did my two messages arrive as one?", "What is TCP_NODELAY and when do you set it?", "Why does every request take 40 ms?", "What's the difference between a connect timeout and a read timeout?", "What does `Connection reset` mean?", "Thread per connection, virtual threads, or NIO?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1, Debian's OpenJDK build) on Linux on 6 Dec 2026, over the loopback interface (127.0.0.1), using only the JDK, on a box with 8 CPUs that other programs may share. Loopback has no packet loss and almost no delay, so real networks only make the costs below larger.
- `SocketBasics` prints the same output every run (the same md5 on 6 runs). It prints no ports or times, only results; where a result depends on timing (data has "arrived" after a 200 ms pause), the pause is long enough that it never varied in my runs.
- `SocketCost` is timed: each figure is the median of 5 trials after 2 warm-ups, and the ranges come from 7 runs. `ManyConnections` prints 2 timed rounds after a warm-up round, so its ranges cover 14 rounds. Nothing else of mine ran at the same time.
- **Things I changed after a run:**
  - My first `SocketCost` sent 4 MB one byte at a time, 7 times per run, and took 44 s; that case now sends 1 MB (and the others 16 MB). MB/s doesn't depend on the size.
  - My first `ManyConnections` measured "threads while all clients are connected" after a 200 ms pause, but the clients had already finished and hung up, so it reported 6 and 13 platform threads instead of 2,000. The clients now wait on a second latch until the count is taken. I also added the JVM's platform-thread count, because the "server threads" count alone made virtual threads look as heavy as platform ones.
- **Three things a run showed me:**
  - **Two small writes cost 40 ms:** a 4-byte header and a 100-byte body written separately took 43.400–43.671 ms per round trip, against 0.029–0.052 ms as one write and 0.038–0.057 ms with `TCP_NODELAY` (836–1,487x slower).
  - **A new connection per request** cost 101.9–125.8 µs against 14.1–17.9 µs on a reused one (7.0–8.1x), even on loopback with no TLS.
  - **2,000 idle connections:** thread per connection held 2,019 JVM platform threads; virtual threads held 19 for the same 2,000 connections.
- Builds on backend [Day 6](day-06-how-the-web-works.md) (TCP and HTTP), [Day 26](day-26-performance-pools-virtual-threads.md) (pools and virtual threads), [Day 40](day-40-java-io-nio.md) (streams, buffers and NIO), [Day 41](day-41-java-httpclient-timeouts-retries.md) (timeouts and retries over HTTP), [Day 45](day-45-real-time-push.md) (long-lived connections).

---

## 1. Simple explanation
> **In one line:** a TCP socket is a pair of byte pipes, one each way: what you write comes out at the other end in order or the connection fails, but how it is cut into reads, when it is sent, and whether the other program read it are not promised.
>
> **Picture:** a pneumatic tube between two offices that carries sand, not envelopes: the sand arrives in order, but the other side scoops out whatever has arrived, and it can't tell where one of your "letters" ended unless you mark it.

| You want | Use | Watch out for |
|---|---|---|
| Messages over TCP | A length prefix (or a delimiter) plus `readFully` | One `read` is not one message |
| Low latency for small request/response | One write per message, or `setTcpNoDelay(true)` | Two small writes with Nagle on can wait about 40 ms |
| Not to hang forever | `connect(addr, timeoutMs)` and `setSoTimeout(ms)` | Both are off (infinite) by default |
| To say "I'm done sending" but still read | `shutdownOutput()` | `close()` closes both directions |
| Fast bulk writes | A buffer or big arrays | `write(int)` on a socket stream is one system call per byte |
| Many connections | Virtual threads (simple code) or NIO (one thread) | A platform thread per connection costs an OS thread each |

## 2. Key definitions
> **In one line:** a handful of words: the stream, framing, half-close, timeouts, reset, backlog, Nagle and delayed ACK.
>
> **Picture:** the labels on the tube system's control panel.

- **Byte stream:** TCP delivers bytes in order without loss or duplication, or reports an error. It keeps no record of how you grouped them into writes.
- **Framing:** your own rule for where a message ends: a length prefix (4 bytes saying how many follow), a delimiter (a newline), or a fixed size.
- **Half-close:** `shutdownOutput()` sends FIN: the peer's reads return -1 (end of stream) while data can still flow the other way.
- **Connect timeout:** how long `connect` waits for the handshake. **Read timeout** (`SO_TIMEOUT`): how long one `read` waits for any byte; it throws `SocketTimeoutException` and leaves the socket open.
- **Reset (RST):** an abrupt end. The peer sees `Connection reset`, and unread data is thrown away.
- **Backlog:** the queue of connections the kernel has completed but the program hasn't `accept`ed yet.
- **Nagle's algorithm:** while sent data is still unacknowledged, the sender holds back further small segments and sends them together later. On by default; `TCP_NODELAY` turns it off.
- **Delayed ACK:** the receiver waits a little (tens of milliseconds on Linux, as I know it) before acknowledging, hoping to piggyback the ACK on a reply.
- **Selector (NIO):** one thread asks the OS which of many non-blocking sockets are ready to read or write, and serves those.

## 3. What TCP promises, and what it doesn't
> **In one line:** ten experiments on loopback: boundaries vanish, reads come in pieces, frames fix it, half-close works, timeouts don't kill the socket, and closed peers answer with refusals and resets.
>
> **Picture:** a test bench with two ends of the same tube and a stopwatch.

```java
import java.io.*; import java.net.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.concurrent.*;
public class SocketBasics {                                                     // what TCP promises and what it doesn't, shown on loopback
    static final InetAddress LO = InetAddress.getLoopbackAddress();
    interface IO { void run(Socket client, Socket server) throws Exception; }
    static void pair(String title, IO body) throws Exception {               // one connected pair of sockets per experiment
        try (ServerSocket ss = new ServerSocket(0, 50, LO); Socket c = new Socket(LO, ss.getLocalPort()); Socket s = ss.accept()) {
            System.out.println("== " + title); body.run(c, s);
        }
    }
    static String str(byte[] b, int n) { return n < 0 ? "EOF(-1)" : "\"" + new String(b, 0, n, StandardCharsets.US_ASCII) + "\" (" + n + " bytes)"; }
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); } }

    public static void main(String[] a) throws Exception {
        pair("1. two writes, one read: TCP is a byte stream, not messages", (c, s) -> {
            OutputStream o = c.getOutputStream(); o.write("hello".getBytes()); o.write("world".getBytes()); o.flush();
            sleep(200); byte[] b = new byte[1024];                              // both writes have arrived before the read
            System.out.println("  writer: write(\"hello\"), write(\"world\")");
            System.out.println("  reader: read(buf[1024]) -> " + str(b, s.getInputStream().read(b)));
        });
        pair("2. one write, small reads: a read returns at most what fits", (c, s) -> {
            c.getOutputStream().write("abcdefgh".getBytes()); sleep(200);
            InputStream in = s.getInputStream(); byte[] b = new byte[3]; List<String> got = new ArrayList<>();
            for (int i = 0; i < 3; i++) got.add(str(b, in.read(b)));
            System.out.println("  writer: write(\"abcdefgh\")  reader: three read(buf[3]) -> " + String.join(", ", got));
        });
        pair("3. a read returns what has arrived so far, not the whole message", (c, s) -> {
            OutputStream o = c.getOutputStream(); InputStream in = s.getInputStream(); byte[] b = new byte[1024];
            o.write("PART1-".getBytes()); sleep(200);
            System.out.println("  writer sends \"PART1-\", waits 200 ms, then \"PART2\"");
            System.out.println("  first read(buf[1024])  -> " + str(b, in.read(b)));
            o.write("PART2".getBytes()); System.out.println("  second read(buf[1024]) -> " + str(b, in.read(b)));
        });
        pair("4. length-prefixed frames survive a writer that sends one byte at a time", (c, s) -> {
            String[] msgs = {"order:42", "", "pay:€9.99"};
            Thread w = new Thread(() -> { try {
                ByteArrayOutputStream buf = new ByteArrayOutputStream(); DataOutputStream d = new DataOutputStream(buf);
                for (String m : msgs) { byte[] p = m.getBytes(StandardCharsets.UTF_8); d.writeInt(p.length); d.write(p); }
                OutputStream o = c.getOutputStream(); for (byte x : buf.toByteArray()) { o.write(x); o.flush(); }   // the worst case: 1 byte per write
                c.shutdownOutput();
            } catch (IOException e) { throw new UncheckedIOException(e); } }); w.start();
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            for (int i = 0; ; i++) {
                int len; try { len = in.readInt(); } catch (EOFException e) { System.out.println("  then EOFException at a frame boundary: the stream ended cleanly"); break; }
                byte[] p = new byte[len]; in.readFully(p);                     // readFully loops until all len bytes are in
                System.out.println("  frame " + (i + 1) + ": length " + len + " -> \"" + new String(p, StandardCharsets.UTF_8) + "\"");
            }
            w.join();
        });
        pair("5. half-close: shutdownOutput sends EOF but the socket can still read", (c, s) -> {
            c.getOutputStream().write("request".getBytes()); c.shutdownOutput();
            InputStream sin = s.getInputStream(); byte[] b = new byte[64]; String req = new String(sin.readAllBytes());  // reads until EOF
            System.out.println("  server read until EOF: \"" + req + "\", next read -> " + str(b, sin.read(b)));
            s.getOutputStream().write(("reply to " + req).getBytes()); s.close();
            System.out.println("  client still reads the reply: \"" + new String(c.getInputStream().readAllBytes()) + "\"");
            try { c.getOutputStream().write(1); System.out.println("  client write after shutdownOutput: no error"); }
            catch (IOException e) { System.out.println("  client write after shutdownOutput -> " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        });
        pair("6. a read timeout throws, and the connection is still usable afterwards", (c, s) -> {
            s.setSoTimeout(300); InputStream in = s.getInputStream(); byte[] b = new byte[64]; long t0 = System.nanoTime();
            try { in.read(b); } catch (SocketTimeoutException e) {
                long ms = (System.nanoTime() - t0) / 1_000_000;
                System.out.println("  read with soTimeout 300 ms -> SocketTimeoutException: " + e.getMessage() + (ms >= 290 && ms < 1000 ? " (after 300-1000 ms)" : " (after " + ms + " ms!)"));
            }
            c.getOutputStream().write("late".getBytes()); System.out.println("  same socket, next read -> " + str(b, in.read(b)) + ", isClosed=" + s.isClosed());
        });
        System.out.println("== 7. connecting to a port nobody listens on");
        int dead; try (ServerSocket tmp = new ServerSocket(0, 1, LO)) { dead = tmp.getLocalPort(); }      // a port that was just freed
        try (Socket x = new Socket()) { x.connect(new InetSocketAddress(LO, dead), 1000); System.out.println("  connected?!"); }
        catch (IOException e) { System.out.println("  -> " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        pair("8. writing to a peer that has closed", (c, s) -> {
            s.close(); sleep(200); OutputStream o = c.getOutputStream(); byte[] chunk = new byte[1000];
            List<String> r = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                try { o.write(chunk); r.add("write " + i + " ok"); } catch (IOException e) { r.add("write " + i + " -> " + e.getClass().getSimpleName() + ": " + e.getMessage()); break; }
                sleep(200);
            }
            System.out.println("  " + String.join("; ", r));
            System.out.println("  the first write after the close succeeded: it only reached the kernel; the peer answered it with a reset");
        });
        System.out.println("== 9. a server that never calls accept(): how many connects succeed?");
        for (int backlog : new int[]{1, 4}) {
            try (ServerSocket ss = new ServerSocket(0, backlog, LO)) {
                List<Socket> open = new ArrayList<>(); int ok = 0, timedOut = 0;
                for (int i = 0; i < backlog + 4; i++) {
                    Socket x = new Socket(); open.add(x);
                    try { x.connect(new InetSocketAddress(LO, ss.getLocalPort()), 300); ok++; } catch (SocketTimeoutException e) { timedOut++; }
                }
                System.out.println("  backlog " + backlog + ": " + ok + " of " + (backlog + 4) + " connects completed, " + timedOut + " timed out after 300 ms");
                for (Socket x : open) x.close();
            }
        }
        pair("10. close with SO_LINGER 0 sends a reset instead of a normal end", (c, s) -> {
            c.getOutputStream().write("unread".getBytes()); s.setSoLinger(true, 0); sleep(100); s.close();   // s never read "unread"
            sleep(200); byte[] b = new byte[64];
            try { System.out.println("  peer read -> " + str(b, c.getInputStream().read(b))); }
            catch (IOException e) { System.out.println("  peer read -> " + e.getClass().getSimpleName() + ": " + e.getMessage()); }
        });
    }
}
```

Real output (JDK 21):

```text
== 1. two writes, one read: TCP is a byte stream, not messages
  writer: write("hello"), write("world")
  reader: read(buf[1024]) -> "helloworld" (10 bytes)
== 2. one write, small reads: a read returns at most what fits
  writer: write("abcdefgh")  reader: three read(buf[3]) -> "abc" (3 bytes), "def" (3 bytes), "gh" (2 bytes)
== 3. a read returns what has arrived so far, not the whole message
  writer sends "PART1-", waits 200 ms, then "PART2"
  first read(buf[1024])  -> "PART1-" (6 bytes)
  second read(buf[1024]) -> "PART2" (5 bytes)
== 4. length-prefixed frames survive a writer that sends one byte at a time
  frame 1: length 8 -> "order:42"
  frame 2: length 0 -> ""
  frame 3: length 11 -> "pay:€9.99"
  then EOFException at a frame boundary: the stream ended cleanly
== 5. half-close: shutdownOutput sends EOF but the socket can still read
  server read until EOF: "request", next read -> EOF(-1)
  client still reads the reply: "reply to request"
  client write after shutdownOutput -> SocketException: Socket output is shutdown
== 6. a read timeout throws, and the connection is still usable afterwards
  read with soTimeout 300 ms -> SocketTimeoutException: Read timed out (after 300-1000 ms)
  same socket, next read -> "late" (4 bytes), isClosed=false
== 7. connecting to a port nobody listens on
  -> ConnectException: Connection refused (connect failed)
== 8. writing to a peer that has closed
  write 1 ok; write 2 -> SocketException: Broken pipe
  the first write after the close succeeded: it only reached the kernel; the peer answered it with a reset
== 9. a server that never calls accept(): how many connects succeed?
  backlog 1: 2 of 5 connects completed, 3 timed out after 300 ms
  backlog 4: 5 of 8 connects completed, 3 timed out after 300 ms
== 10. close with SO_LINGER 0 sends a reset instead of a normal end
  peer read -> SocketException: Connection reset
```

What the experiments show:
- **1 and 2:** two writes came out as one 10-byte read, and one 8-byte write came out as three reads. Code that treats one `read` as one message works in a test and breaks under load, when more data piles up between reads.
- **3:** a read returns as soon as some bytes have arrived. `read` returning fewer bytes than you asked for is normal, not an error.
- **4:** the fix for 1–3: each message goes out as its length and then its bytes, and the reader uses `readInt` and `readFully`, which loop until they have exactly that many bytes. It worked even when the writer sent one byte per write. The length counts UTF-8 bytes (11 for `pay:€9.99`, because `€` takes 3), not characters. An `EOFException` exactly at a frame boundary means the stream ended cleanly; one in the middle of a frame would mean a cut-off message.
- **5:** `shutdownOutput` let the server read the request until end of stream (the classic "read until EOF" protocol) while the client still read the reply. Writing after `shutdownOutput` throws at once.
- **6:** after `SocketTimeoutException` the same socket read the late data. A read timeout is your decision about waiting, not a broken connection.
- **7:** connecting to a closed port on the same machine failed at once with `Connection refused`. Across a network, a firewall that drops packets makes `connect` hang instead, which is why a connect timeout matters.
- **8:** after the peer closed, the first `write` returned normally, and only the next one failed (`Broken pipe`). As I understand it, the first write only copies data into the kernel; the closed peer answers it with a reset, and the write after that fails. So a successful `write` never proves the peer received or read the data; only a reply does.
- **9:** with nobody calling `accept`, backlog 1 completed 2 connections and backlog 4 completed 5; the rest timed out instead of being refused. As I know it, Linux holds up to backlog + 1 completed connections and then drops new handshakes, so clients retry and hang rather than fail fast.
- **10:** closing with `SO_LINGER 0` while unread data was waiting sent a reset, and the peer's read threw `Connection reset` instead of seeing a clean end of stream.

## 4. What socket operations cost (timed)
> **In one line:** small writes can stall 40 ms, a new connection costs several times a request on an open one, and unbuffered byte writes are a system call each.
>
> **Picture:** a courier who waits for a full bag before leaving, a toll booth at every new road, and a clerk who mails each letter of a word separately.

```java
import java.io.*; import java.net.*; import java.util.*;
public class SocketCost {                                                       // timed: Nagle + delayed ACK, buffering, and connection reuse on loopback
    static final InetAddress LO = InetAddress.getLoopbackAddress();
    static double median(double[] x) { double[] y = x.clone(); Arrays.sort(y); return y[y.length / 2]; }

    // A request/response server: read a 4-byte length plus that many bytes, answer with 10 bytes, repeat until EOF.
    static ServerSocket echoServer(boolean noDelay) throws IOException {
        ServerSocket ss = new ServerSocket(0, 200, LO);
        Thread t = new Thread(() -> {
            while (!ss.isClosed()) {
                try { Socket s = ss.accept(); s.setTcpNoDelay(noDelay);
                    Thread h = new Thread(() -> { try (s) {
                        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream())); OutputStream out = s.getOutputStream();
                        byte[] reply = new byte[10];
                        while (true) { int n; try { n = in.readInt(); } catch (EOFException e) { return; } in.readFully(new byte[n]); out.write(reply); }
                    } catch (IOException e) { } }); h.setDaemon(true); h.start();
                } catch (IOException e) { return; }
            }
        }); t.setDaemon(true); t.start(); return ss;
    }
    // ms per round trip for `n` requests of a 4-byte header and a 100-byte body, sent as one write or as two
    static double roundTrips(int port, boolean twoWrites, boolean noDelay, int n) throws IOException {
        try (Socket c = new Socket(LO, port)) {
            c.setTcpNoDelay(noDelay); OutputStream o = c.getOutputStream(); InputStream in = c.getInputStream();
            byte[] head = {0, 0, 0, 100}, body = new byte[100], all = new byte[104], r = new byte[10]; System.arraycopy(head, 0, all, 0, 4);
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                if (twoWrites) { o.write(head); o.write(body); } else o.write(all);
                for (int got = 0; got < 10; ) got += in.read(r, got, 10 - got);
            }
            return (System.nanoTime() - t0) / 1e6 / n;
        }
    }
    static double newConnectionEach(int port, int n) throws IOException {      // ms per request when every request opens its own connection
        byte[] all = new byte[104]; all[3] = 100; byte[] r = new byte[10]; long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) try (Socket c = new Socket(LO, port)) {
            c.setTcpNoDelay(true); c.getOutputStream().write(all); InputStream in = c.getInputStream();
            for (int got = 0; got < 10; ) got += in.read(r, got, 10 - got);
        }
        return (System.nanoTime() - t0) / 1e6 / n;
    }
    // MB/s to a reader that discards the data: 1 MB written one byte at a time (slow, so less), or 16 MB through a 64 KB buffer or in 64 KB writes
    static double bulk(String how) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 5, LO)) {
            Thread sink = new Thread(() -> { try (Socket s = ss.accept()) { s.getInputStream().transferTo(OutputStream.nullOutputStream()); } catch (IOException e) { } });
            sink.start(); int total = how.equals("byte") ? 1 << 20 : 16 << 20; long t0;
            try (Socket c = new Socket(LO, ss.getLocalPort())) {
                OutputStream raw = c.getOutputStream(); t0 = System.nanoTime();
                switch (how) {
                    case "byte" -> { for (int i = 0; i < total; i++) raw.write(i); }
                    case "buffered" -> { OutputStream b = new BufferedOutputStream(raw, 1 << 16); for (int i = 0; i < total; i++) b.write(i); b.flush(); }
                    default -> { byte[] chunk = new byte[1 << 16]; for (int i = 0; i < total; i += chunk.length) raw.write(chunk); }
                }
                c.shutdownOutput(); sink.join();
            }
            return total / 1e6 / ((System.nanoTime() - t0) / 1e9);
        }
    }
    public static void main(String[] a) throws Exception {
        ServerSocket fast = echoServer(true), plain = echoServer(false);
        String[] names = {"one write, Nagle on (default)", "two writes, Nagle on (default)", "two writes, TCP_NODELAY on"};
        boolean[][] cfg = {{false, false}, {true, false}, {true, true}};
        double[][] rt = new double[3][5];
        for (int w = 0; w < 2; w++) for (int k = 0; k < 3; k++) roundTrips(plain.getLocalPort(), cfg[k][0], cfg[k][1], 20);   // warm-up
        for (int rep = 0; rep < 5; rep++) for (int k = 0; k < 3; k++) rt[k][rep] = roundTrips(plain.getLocalPort(), cfg[k][0], cfg[k][1], 50);
        System.out.println("request/response, 50 round trips per trial, median of 5 trials (server has Nagle on, as by default):");
        for (int k = 0; k < 3; k++) System.out.printf("  %-32s %8.3f ms per round trip%n", names[k], median(rt[k]));
        System.out.printf("  two writes vs one write: %.0fx slower%n", median(rt[1]) / median(rt[0]));
        double[] reuse = new double[5], fresh = new double[5];
        for (int w = 0; w < 2; w++) { roundTrips(fast.getLocalPort(), false, true, 200); newConnectionEach(fast.getLocalPort(), 200); }
        for (int rep = 0; rep < 5; rep++) { reuse[rep] = roundTrips(fast.getLocalPort(), false, true, 2000); fresh[rep] = newConnectionEach(fast.getLocalPort(), 2000); }
        System.out.println("2,000 requests per trial, median of 5 trials:");
        System.out.printf("  one connection reused        %8.1f us per request%n", median(reuse) * 1000);
        System.out.printf("  a new connection each time   %8.1f us per request (%.1fx)%n", median(fresh) * 1000, median(fresh) / median(reuse));
        String[] how = {"byte", "buffered", "chunks"}; String[] hn = {"write(int) one byte at a time", "through a 64 KB BufferedOutputStream", "write(byte[64 KB])"};
        double[][] bw = new double[3][5];
        for (int w = 0; w < 2; w++) for (String h : how) bulk(h);
        for (int rep = 0; rep < 5; rep++) for (int k = 0; k < 3; k++) bw[k][rep] = bulk(how[k]);
        System.out.println("bulk send (1 MB one byte at a time, 16 MB otherwise), median of 5 trials:");
        for (int k = 0; k < 3; k++) System.out.printf("  %-38s %9.1f MB/s%n", hn[k], median(bw[k]));
        System.out.printf("  buffered vs one byte at a time: %.0fx faster%n", median(bw[1]) / median(bw[0]));
        fast.close(); plain.close();
    }
}
```

Real output (JDK 21):

```text
request/response, 50 round trips per trial, median of 5 trials (server has Nagle on, as by default):
  one write, Nagle on (default)       0.047 ms per round trip
  two writes, Nagle on (default)     43.440 ms per round trip
  two writes, TCP_NODELAY on          0.038 ms per round trip
  two writes vs one write: 927x slower
2,000 requests per trial, median of 5 trials:
  one connection reused            14.1 us per request
  a new connection each time      101.9 us per request (7.2x)
bulk send (1 MB one byte at a time, 16 MB otherwise), median of 5 trials:
  write(int) one byte at a time                1.1 MB/s
  through a 64 KB BufferedOutputStream        70.3 MB/s
  write(byte[64 KB])                        4730.4 MB/s
  buffered vs one byte at a time: 62x faster
```

Ranges over 7 runs:

| Case | Range over 7 runs |
|---|---|
| one write per request (Nagle on) | 0.029–0.052 ms per round trip |
| two writes per request (Nagle on) | 43.400–43.671 ms per round trip |
| two writes, `TCP_NODELAY` on | 0.038–0.057 ms per round trip |
| two writes vs one write | 836–1,487x slower |
| one connection reused | 14.1–17.9 µs per request |
| a new connection per request | 101.9–125.8 µs per request (7.0–8.1x) |
| `write(int)` one byte at a time | 1.0–1.3 MB/s |
| through a 64 KB `BufferedOutputStream` | 70.2–70.7 MB/s (56–68x faster than one byte at a time) |
| `write(byte[64 KB])` | 4,730.4–5,093.8 MB/s |

Why:
- **The 40 ms stall:** the client wrote the 4-byte header, which went out at once. The 100-byte body then waited, because Nagle holds a small segment while earlier data is unacknowledged. The server can't reply until it has the whole request, so it had no reply to piggyback an ACK on, and delayed its ACK. Both sides waited until the delayed-ACK timer fired. That is my reading of the kernel's behaviour, and the measured ~43 ms fits Linux's delayed-ACK timer as I know it. One write per message, or `TCP_NODELAY`, removes the wait. Most HTTP clients and servers set `TCP_NODELAY`, as I know it.
- **New connections:** each costs a handshake (one round trip), a new socket on both sides, and a close; with TLS on a real network add more round trips. This is why HTTP keep-alive and connection pools exist.
- **One byte at a time:** each `write(int)` on a socket's stream became its own system call. A `BufferedOutputStream` collects bytes and makes one call per 64 KB, but its single-byte `write` is still a method call per byte, which is why writing arrays (4,730.4–5,093.8 MB/s) was far faster than buffered single bytes (70.2–70.7 MB/s).

## 5. Serving 2,000 connections three ways (timed)
> **In one line:** thread per connection works but costs an OS thread per client; virtual threads keep the same simple code with a handful of OS threads; one selector thread serves everyone but does all the work itself.
>
> **Picture:** a restaurant with a waiter per table, with waiters who sit down when nothing is happening, and with one waiter running between all tables.

```java
import java.io.*; import java.net.*; import java.nio.*; import java.nio.channels.*; import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class ManyConnections {                                                  // timed: 2,000 open connections served three ways
    static final InetAddress LO = InetAddress.getLoopbackAddress();
    static final int CLIENTS = 2000, ROUNDS = 10;
    static final AtomicInteger serverThreads = new AtomicInteger(), peakThreads = new AtomicInteger();
    static void count(int d) { int n = serverThreads.addAndGet(d); peakThreads.accumulateAndGet(n, Math::max); }

    // each request is 8 bytes (a long); the reply is the same long plus 1
    static void serveBlocking(Socket s) {
        count(1);
        try (s) { DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream())); DataOutputStream out = new DataOutputStream(s.getOutputStream());
            while (true) { long v; try { v = in.readLong(); } catch (EOFException e) { return; } out.writeLong(v + 1); out.flush(); }
        } catch (IOException e) { } finally { count(-1); }
    }
    static Closeable threadPerConnection(ServerSocket ss, boolean virtual) {
        Thread acceptor = Thread.ofPlatform().daemon().start(() -> {
            while (true) { Socket s; try { s = ss.accept(); } catch (IOException e) { return; }
                if (virtual) Thread.ofVirtual().start(() -> serveBlocking(s)); else Thread.ofPlatform().daemon().stackSize(256 << 10).start(() -> serveBlocking(s)); }
        });
        return ss;
    }
    static Closeable selector(ServerSocketChannel ss) throws IOException {      // one thread, non-blocking sockets, a selector saying which are ready
        Selector sel = Selector.open(); ss.configureBlocking(false); ss.register(sel, SelectionKey.OP_ACCEPT);
        Thread t = Thread.ofPlatform().daemon().start(() -> { count(1);
            try { while (sel.isOpen()) { sel.select();
                for (Iterator<SelectionKey> it = sel.selectedKeys().iterator(); it.hasNext(); ) { SelectionKey k = it.next(); it.remove();
                    if (k.isAcceptable()) { SocketChannel c = ss.accept(); if (c == null) continue; c.configureBlocking(false);
                        c.register(sel, SelectionKey.OP_READ, new ByteBuffer[]{ByteBuffer.allocate(8), ByteBuffer.allocate(8 * ROUNDS)}); continue; }
                    SocketChannel c = (SocketChannel) k.channel(); ByteBuffer[] b = (ByteBuffer[]) k.attachment();
                    if (k.isReadable()) {
                        if (c.read(b[0]) < 0) { k.cancel(); c.close(); continue; }
                        if (!b[0].hasRemaining()) { b[0].flip(); b[1].putLong(b[0].getLong() + 1); b[0].clear(); }   // a read may bring part of a request
                    }
                    if (b[1].position() > 0 || k.isWritable()) {
                        b[1].flip(); c.write(b[1]); b[1].compact();                // a write may send only part of the reply
                        k.interestOps(b[1].position() > 0 ? SelectionKey.OP_READ | SelectionKey.OP_WRITE : SelectionKey.OP_READ);
                    }
                }
            } } catch (IOException | ClosedSelectorException e) { } finally { count(-1); }
        });
        return () -> { sel.close(); ss.close(); };
    }
    static String clients(int port) throws Exception {                          // 2,000 clients on virtual threads: all connect, then all talk at once
        CountDownLatch connected = new CountDownLatch(CLIENTS), go = new CountDownLatch(1); AtomicLong wrong = new AtomicLong(), replies = new AtomicLong();
        int held, platform; long t0;
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < CLIENTS; i++) { long id = i * 1000L; ex.submit(() -> {
                try (Socket s = new Socket(LO, port)) {
                    s.setTcpNoDelay(true); connected.countDown(); go.await();             // hold the connection open until every client is in
                    DataOutputStream out = new DataOutputStream(s.getOutputStream()); DataInputStream in = new DataInputStream(s.getInputStream());
                    for (int r = 0; r < ROUNDS; r++) { out.writeLong(id + r); out.flush(); if (in.readLong() != id + r + 1) wrong.incrementAndGet(); else replies.incrementAndGet(); }
                } return null; }); }
            connected.await(); Thread.sleep(500); held = serverThreads.get(); platform = java.lang.management.ManagementFactory.getThreadMXBean().getThreadCount();   // OS-level threads; virtual ones aren't counted
            t0 = System.nanoTime(); go.countDown();
        }
        double ms = (System.nanoTime() - t0) / 1e6;
        return String.format("%,d correct, %d wrong | while 2,000 idle connections are open: server threads %,d, JVM platform threads %,d | talking phase %,.0f ms", replies.get(), wrong.get(), held, platform, ms);
    }
    public static void main(String[] a) throws Exception {
        String[] names = {"platform thread per connection", "virtual thread per connection", "one selector thread (NIO)"};
        for (int round = 0; round < 3; round++) {                                // round 0 is a warm-up and is not printed
            for (int k = 0; k < 3; k++) {
                serverThreads.set(0); peakThreads.set(0); Closeable srv; int port;
                if (k < 2) { ServerSocket ss = new ServerSocket(0, 4096, LO); port = ss.getLocalPort(); srv = threadPerConnection(ss, k == 1); }
                else { ServerSocketChannel ch = ServerSocketChannel.open(); ch.bind(new InetSocketAddress(LO, 0), 4096); port = ((InetSocketAddress) ch.getLocalAddress()).getPort(); srv = selector(ch); }
                String r = clients(port); srv.close(); Thread.sleep(300);
                if (round > 0) System.out.printf("round %d  %-31s %s%n", round, names[k], r);
            }
        }
    }
}
```

Real output (JDK 21):

```text
round 1  platform thread per connection  20,000 correct, 0 wrong | while 2,000 idle connections are open: server threads 2,000, JVM platform threads 2,019 | talking phase 90 ms
round 1  virtual thread per connection   20,000 correct, 0 wrong | while 2,000 idle connections are open: server threads 2,000, JVM platform threads 19 | talking phase 58 ms
round 1  one selector thread (NIO)       20,000 correct, 0 wrong | while 2,000 idle connections are open: server threads 1, JVM platform threads 19 | talking phase 157 ms
round 2  platform thread per connection  20,000 correct, 0 wrong | while 2,000 idle connections are open: server threads 2,000, JVM platform threads 2,019 | talking phase 70 ms
round 2  virtual thread per connection   20,000 correct, 0 wrong | while 2,000 idle connections are open: server threads 2,000, JVM platform threads 19 | talking phase 56 ms
round 2  one selector thread (NIO)       20,000 correct, 0 wrong | while 2,000 idle connections are open: server threads 1, JVM platform threads 19 | talking phase 123 ms
```

Over 7 runs (14 rounds), every round got 20,000 correct replies and 0 wrong ones. While 2,000 idle connections were open:
- **Platform thread per connection:** 2,019 JVM platform threads; talking phase 65–103 ms.
- **Virtual thread per connection:** 2,000 virtual threads but only 19 JVM platform threads; talking phase 55–70 ms.
- **One selector thread:** 1 server thread, 19 JVM platform threads; talking phase 116–157 ms; the slowest of the three in 14 of 14 rounds.

Why:
- A platform thread is an OS thread with its own stack (I gave each 256 KB here). 2,000 worked here; tens of thousands of OS threads is where memory and scheduling usually give out, as I know it. A blocked virtual thread gives its carrier thread back, so blocking `read` costs little, as I know it.
- The selector design has one thread doing every read and write in turn, so the 2,000 talking clients queued behind it. Real NIO servers (Netty, for example) run one selector per core, as I know it.
- The selector code must handle what blocking streams hide: a read may bring half a request (it keeps a buffer per connection), and a write may send half a reply (it keeps the rest and asks for `OP_WRITE`). That bookkeeping is the price of NIO.

## 6. Where this bites in a backend
> **In one line:** missing timeouts, assumed message boundaries, small writes, and connections opened per request.
>
> **Picture:** the incident board after a week of on-call.

- **A thread pool full of stuck reads:** a downstream service stopped answering; with no read timeout, every request thread waited forever. Set connect and read timeouts on every client (JDBC drivers, Redis clients, raw sockets).
- **Messages glued together in production:** a custom protocol read one `read` as one message; it passed tests, then failed when traffic made messages arrive together. Use a length prefix and `readFully`.
- **Every call takes 40 ms:** a client wrote header and body separately with Nagle on. Write once, or set `TCP_NODELAY`.
- **Ports run out:** a client opened a connection per request; closed connections linger in TIME_WAIT on the side that closes first, as I know it, and the client ran out of local ports. Reuse connections.
- **"It said sent":** a write succeeded, the peer crashed, and the data was lost. Use acknowledgements at the application level for anything that matters.
- **A load balancer reset:** an idle connection was dropped by a middlebox and the next request saw `Connection reset`. Use keep-alive or idle timeouts shorter than the middlebox's, and retry idempotent requests on a fresh connection.

## 7. Java built-ins used today, explained
> **In one line:** the classic blocking `Socket` API, the data streams for framing, and NIO channels with a selector.
>
> **Picture:** the toolbox for the tube system: pipes, measuring cups, and a switchboard.

| Built-in | What it does | Note |
|---|---|---|
| `new ServerSocket(port, backlog, addr)` | Listens; port 0 picks a free one | The backlog is a hint to the kernel |
| `ServerSocket.accept()` | Blocks until a connection is ready | Returns a new `Socket` per client |
| `new Socket()` + `connect(addr, ms)` | Connects with a timeout | `new Socket(host, port)` has no timeout |
| `setSoTimeout(ms)` | A timeout for each blocking read | 0 means wait forever (the default) |
| `setTcpNoDelay(true)` | Turns Nagle off | Per socket, each side separately |
| `setSoLinger(true, 0)` | `close` sends a reset | Throws away unsent data |
| `shutdownOutput()` | Sends FIN; reads still work | `shutdownInput()` is the other half |
| `DataInputStream.readFully` / `readInt` | Loops until exactly n bytes are read | Throws `EOFException` if the stream ends first |
| `InputStream.readAllBytes` | Reads until end of stream | Only for peers that half-close or close |
| `BufferedOutputStream` | Collects writes | Remember `flush()` |
| `ServerSocketChannel`, `SocketChannel`, `Selector` | Non-blocking sockets and readiness | `configureBlocking(false)` before `register` |
| `Thread.ofVirtual()` / `Executors.newVirtualThreadPerTaskExecutor()` | A virtual thread per task | Java 21 |

## 8. Common mistakes
> **In one line:** trusting `read`, trusting `write`, and trusting the defaults.
>
> **Picture:** three traps on the same corridor.

- Treating one `read` as one message, or ignoring its return value (it may be fewer bytes than asked, or -1).
- Using `new Socket(host, port)` and no `setSoTimeout`: both wait forever by default.
- Writing a header and a body in separate small writes with Nagle on.
- Calling `write(int)` on a raw socket stream in a loop.
- Forgetting `flush()` on a buffered stream, so the request never leaves.
- Using `close()` when the protocol needs "end of request" but the reply still has to come back (use `shutdownOutput`).
- Taking a successful `write` as proof of delivery.
- Opening a connection per request.
- In NIO: assuming a read brings a whole message or a write sends the whole buffer; forgetting `it.remove()` on selected keys.
- Encoding a length as the number of characters instead of the number of bytes.

## 9. Every-corner checklist
> **In one line:** check these before shipping any code that touches a socket.
>
> **Picture:** the pre-flight card for a connection.

- [ ] Connect timeout and read timeout set, and their values documented.
- [ ] Framing defined: a length prefix with a maximum size, or a delimiter with a maximum line length.
- [ ] A frame length checked before allocating (a corrupt 2 GB length must not allocate 2 GB).
- [ ] `readFully` (or a loop) wherever a fixed number of bytes is expected.
- [ ] End of stream in the middle of a frame treated as an error; at a boundary, as a clean close.
- [ ] One write per message, or `TCP_NODELAY` for request/response protocols.
- [ ] Streams buffered and flushed.
- [ ] Connections reused, with a pool limit and an idle timeout.
- [ ] `Connection reset` and timeouts handled: retry only idempotent requests.
- [ ] Sockets closed in `finally` or try-with-resources.
- [ ] Thread model chosen: virtual threads for blocking code, NIO for very many mostly idle connections with an event-loop framework.

## 10. Interview questions with answers
> **In one line:** the questions that come up about TCP from a Java backend developer.
>
> **Picture:** the interviewer drawing two boxes and a line between them.

1. **Is TCP message-oriented?** No. It is a byte stream: my two writes arrived as one read, and one write as three reads. You need framing.
2. **What is the difference between a connect timeout and a read timeout?** Connect timeout limits the handshake; read timeout (`SO_TIMEOUT`) limits each wait for data and leaves the socket open, as the experiment showed.
3. **What is Nagle's algorithm, and when do you turn it off?** It holds small segments while data is unacknowledged. Combined with delayed ACK, two small writes per request cost 43.400–43.671 ms per round trip in my runs. Turn it off (`TCP_NODELAY`) for request/response protocols, or write each message once.
4. **What does `Connection reset` mean?** The peer (or something in between) ended the connection abruptly: it closed with unread data, closed with `SO_LINGER 0`, crashed, or a middlebox dropped the connection.
5. **Does a successful `write` mean the peer received the data?** No. My first write after the peer closed succeeded; only the next one failed.
6. **What happens if the server is slow to call `accept`?** Connections wait in the backlog; when it is full, new handshakes go unanswered and clients hang until their connect timeout. In my run, with nobody calling `accept`, backlog 1 completed 2 connections and backlog 4 completed 5.
7. **How do you frame messages?** A length prefix with `writeInt` and `readInt` plus `readFully`, counting bytes, with a maximum length check.
8. **What is half-close for?** Saying "my request is complete" while still reading the reply, as in the experiment.
9. **Thread per connection, virtual threads, or NIO?** Thread per connection is simple but costs an OS thread per client (2,019 platform threads for 2,000 connections). Virtual threads keep blocking code with few OS threads (19). NIO serves many connections with few threads but needs partial-read and partial-write bookkeeping; frameworks such as Netty hide it.
10. **Why reuse connections?** A new connection per request cost 7.0–8.1x more per request even on loopback, and closed connections leave TIME_WAIT entries that can use up client ports.

## 11. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the pager going off.

1. **p99 latency is exactly 40 ms higher than p50 for one client.** Look for small writes per request with Nagle on (header and body written separately); write once or set `TCP_NODELAY`.
2. **After a database failover, all request threads hang.** Clients have no read timeout and are waiting on connections to the dead primary. Add connect and read timeouts, and a pool validation or idle timeout.
3. **A custom protocol works in tests but fails at peak with "bad message".** The reader assumes one read is one message. Add a length prefix and `readFully`.
4. **A client gets "Cannot assign requested address" at high load.** It opens a connection per request and runs out of local ports to TIME_WAIT. Pool connections.
5. **Every morning the first request fails with `Connection reset`.** An idle connection was dropped overnight by a firewall or load balancer. Use an idle timeout shorter than the middlebox's, validate before use, and retry idempotent requests once.
6. **A server with 20,000 mostly idle WebSocket clients runs out of memory with a thread per connection.** Move to virtual threads (same code), or an NIO framework.

## 12. Practice tasks and quick revision
> **In one line:** the practice set has 12 Java problems on framing, timeouts and socket behaviour; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-57-practice-problems.md](day-57-practice-problems.md).

Quick revision:
- TCP is a byte stream: frame messages with a length prefix and `readFully`.
- `read` may return fewer bytes, or -1; a timeout leaves the socket usable.
- A successful `write` proves nothing about delivery; only a reply does.
- Set connect and read timeouts; the defaults wait forever.
- Write each message once or set `TCP_NODELAY`: two small writes cost about 40 ms.
- Reuse connections; use virtual threads or NIO for many of them.
