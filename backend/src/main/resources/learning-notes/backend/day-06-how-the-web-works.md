# Backend Day 6: How the Web Works (HTTP methods, status codes, headers, cookies vs tokens, REST design)

**Goal:**
- Know what actually travels between a browser or app and a backend: an HTTP request (method, path, headers, body) and an HTTP response (status code, headers, body).
- Pick the right method and status code for each operation, and use the headers that matter (content type, caching, conditional requests, location).
- Understand how logins are remembered, with cookies and server sessions or with tokens such as JWTs, and the security trade-offs of each.
- Design REST endpoints the way reviewers expect.

This is the layer every Spring controller (Days 9–10) sits on.

**How this was verified, honestly:**
- Every Java program below starts a small server with the JDK's built-in `com.sun.net.httpserver.HttpServer`, bound to **127.0.0.1 only** on a free port chosen by the operating system (port 0). It calls the server with `java.net.http.HttpClient` (or a raw `Socket`), prints what came back, and stops the server in a `finally` block.
- No outside network is used. Each program was compiled and run with JDK 21, and its real output is pasted below. Headers that change on every run, such as `Date`, are left out of the printed output.
- Things that need a real network or certificates (DNS on the internet, TLS handshakes, HTTP/2 and HTTP/3) are explained, not run.

---

## 1. Simple explanation
> **In one line:** a client sends a text message saying *what it wants* (a method such as GET, a path such as `/tasks/7`, some headers and maybe a body), and the server answers with *what happened* (a status code such as 200 or 404, some headers and maybe a body).
>
> **Picture:** ordering at a restaurant counter: you say what you want and how ("one dosa, no onion, to take away"), and the cashier answers with a result ("here you go", "sold out", "pay first") plus the food.

HTTP (HyperText Transfer Protocol) is a **request–response** protocol:
1. The client opens a connection to the server (TCP, usually wrapped in TLS for HTTPS).
2. It sends a **request**: `GET /tasks/7 HTTP/1.1`, then headers such as `Host` and `Accept`, then an optional body.
3. The server sends a **response**: `HTTP/1.1 200 OK`, then headers such as `Content-Type: application/json`, then the body.
4. The connection may be reused for the next request (keep-alive).

HTTP is **stateless**: each request must carry everything the server needs, including who you are. Logins are remembered either with a **cookie** that points at a server-side session, or with a **token** sent in a header (section 10).

**REST** is a style for designing HTTP APIs: URLs name **resources** (`/tasks`, `/tasks/7`), methods say what to do with them, and status codes say how it went.

## 2. Key definitions
> **In one line:** about fifteen words cover nearly every conversation about HTTP APIs.
>
> **Picture:** the labels on a parcel: address, contents, handling instructions and a tracking status.

| Term | Meaning |
|---|---|
| URL | `scheme://host:port/path?query#fragment`, for example `https://api.shop.in:443/tasks?done=false`; the fragment never reaches the server |
| Method (verb) | what to do: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `HEAD`, `OPTIONS` |
| Status code | a 3-digit result: 1xx info, 2xx success, 3xx redirect, 4xx client error, 5xx server error |
| Header | a `Name: value` line of metadata; names are case-insensitive |
| Body | the payload (JSON, HTML, a file); described by `Content-Type` and `Content-Length` |
| Safe method | doesn't change server state (`GET`, `HEAD`, `OPTIONS`) |
| Idempotent method | repeating it has the same effect as doing it once (`GET`, `PUT`, `DELETE`, plus the safe ones); `POST` and `PATCH` are not guaranteed to be |
| Cookie | a small name=value pair the server sets with `Set-Cookie`; the browser sends it back in `Cookie` automatically |
| Session | server-side data (who is logged in) found by a random session id stored in a cookie |
| Token | a credential the client sends explicitly, usually `Authorization: Bearer <token>`; a **JWT** is a signed, self-contained token |
| REST | resource-oriented API design over HTTP: nouns in URLs, methods as verbs, status codes as results |
| Content negotiation | the client says what it accepts (`Accept`), the server says what it sent (`Content-Type`) |
| Conditional request | `If-None-Match` / `If-Match` with an `ETag` version tag: saves bandwidth (304) or prevents lost updates (412) |
| CORS | browser rules for letting a page from one origin call an API on another |
| TLS / HTTPS | encryption and server identity for HTTP; the HTTP messages inside are the same |

## 3. What happens when you open a URL
> **In one line:** the name is turned into an IP address (DNS), a TCP connection is opened, TLS is negotiated for HTTPS, one HTTP request goes out and one response comes back, and the connection is kept for the next request.
>
> **Picture:** posting a letter: look up the address in a directory, walk to the right building, show ID at the gate, hand over the letter, wait for the reply.

**Dry run 1: `GET https://api.shop.in/tasks/7`, step by step** (typical times on a good connection; explained, not run)

| Step | What happens | Who does it | Typical cost |
|---|---|---|---|
| 1 | Parse the URL: scheme `https`, host `api.shop.in`, port 443 (default for https), path `/tasks/7` | client | none |
| 2 | DNS: ask a resolver for `api.shop.in`, get an IP such as `203.0.113.10` (often cached) | OS resolver | 0–50 ms |
| 3 | TCP handshake: SYN, SYN-ACK, ACK | OS network stack | 1 round trip |
| 4 | TLS handshake: agree on keys, server proves its identity with a certificate | TLS library | 1 round trip (TLS 1.3) |
| 5 | Send `GET /tasks/7 HTTP/1.1`, `Host: api.shop.in`, `Accept: application/json`, `Authorization: Bearer …` | HTTP client | tiny |
| 6 | Server routes the request, runs the handler, queries the database | backend | your code: often most of the time |
| 7 | Response `HTTP/1.1 200 OK`, `Content-Type: application/json`, body `{"id":7,...}` | HTTP server | depends on size |
| 8 | Keep the connection open for the next request (`keep-alive`), so steps 2–4 are skipped next time | both | saves 2+ round trips |

Two lessons for backend work: connection reuse matters (that's why HTTP clients and pools keep connections open, just like database pools on Day 5), and your handler time (step 6) is usually where latency comes from.

The program below does steps 1, 3, 5 and 7 for real on this machine, against a local server: it resolves `localhost`, connects, sends a request and reads the response.

```java
import com.sun.net.httpserver.HttpServer;                                       // the JDK's built-in HTTP server
import java.net.*;                                                              // addresses, URI
import java.net.http.*;                                                         // the JDK's HTTP client

public class FirstRequest {                                                     // one request, one response
    public static void main(String[] args) throws Exception {                   // entry point
        InetAddress loop = InetAddress.getByName("localhost");                  // step 2: name -> IP (from /etc/hosts here)
        System.out.println("localhost resolves to " + loop.getHostAddress() + ", loopback: " + loop.isLoopbackAddress()); // never leaves the machine
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // bind 127.0.0.1, port 0 = any free port
        server.createContext("/tasks/7", ex -> {                                 // a handler for one path
            byte[] body = "{\"id\":7,\"title\":\"Buy milk\",\"done\":false}".getBytes(java.nio.charset.StandardCharsets.UTF_8); // JSON as bytes
            ex.getResponseHeaders().set("Content-Type", "application/json");    // say what the body is
            ex.sendResponseHeaders(200, body.length);                           // status line + Content-Length
            ex.getResponseBody().write(body); ex.close();                        // body, then finish the exchange
        });                                                                     // end handler
        server.start();                                                         // listen in background threads
        try {                                                                   // always stop the server
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/tasks/7"); // step 1: the URL
            System.out.println("scheme " + uri.getScheme() + ", path " + uri.getPath()); // its parts
            HttpRequest req = HttpRequest.newBuilder(uri).header("Accept", "application/json").GET().build(); // step 5: the request
            HttpResponse<String> res = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString()); // steps 3, 5, 7
            System.out.println("status " + res.statusCode() + ", version " + res.version()); // the result
            System.out.println("content-type " + res.headers().firstValue("content-type").orElse("?")); // a response header
            System.out.println("body " + res.body());                           // the payload
        } finally {                                                             // even if something failed
            server.stop(0);                                                     // close the port and stop its threads
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```

```text
localhost resolves to 127.0.0.1, loopback: true
scheme http, path /tasks/7
status 200, version HTTP_1_1
content-type application/json
body {"id":7,"title":"Buy milk","done":false}
```

## 4. HTTP messages are just text
> **In one line:** an HTTP/1.1 request is a request line, header lines, a blank line and an optional body, all separated by CRLF (`\r\n`); a response is a status line, headers, a blank line and the body.
>
> **Picture:** a paper form: a title line, labelled boxes, a gap, and then the free-text section.

```text
GET /tasks?done=false HTTP/1.1          <- request line: method, target, version
Host: api.shop.in                       <- required in HTTP/1.1
Accept: application/json                <- what the client can read
Authorization: Bearer eyJhbGciOi...     <- who is asking
                                        <- blank line: headers end here
```

```text
HTTP/1.1 200 OK                         <- status line: version, code, reason phrase
Content-Type: application/json          <- what the body is
Content-Length: 29                      <- how many BYTES follow
                                        <- blank line
[{"id":7,"title":"Buy milk"}]           <- body: exactly 29 bytes
```

To prove it, the program below skips `HttpClient`, opens a plain TCP `Socket` to the local server, types the request by hand, and prints the raw response line by line (`\r` shown as `⏎`). The `Date` header is dropped from the printout because it changes every run.

```java
import com.sun.net.httpserver.HttpServer;                                       // built-in server
import java.io.*;                                                               // streams
import java.net.*;                                                              // sockets
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class RawHttp {                                                          // HTTP by hand over TCP
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/tasks", ex -> {                                   // handler
            String q = ex.getRequestURI().getQuery();                           // the part after '?'
            byte[] body = ("[{\"id\":7,\"title\":\"Buy milk\"}]").getBytes(StandardCharsets.UTF_8); // a JSON array
            ex.getResponseHeaders().set("Content-Type", "application/json");    // body type
            ex.getResponseHeaders().set("X-Seen-Query", q);                     // echo the query so we can see it arrived
            ex.sendResponseHeaders(200, body.length);                           // status + length
            ex.getResponseBody().write(body); ex.close();                        // send
        });                                                                     // end handler
        server.start();                                                         // listen
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), server.getAddress().getPort())) { // a raw TCP connection
            String request = "GET /tasks?done=false HTTP/1.1\r\n"               // request line
                    + "Host: localhost\r\n"                                     // required header
                    + "Accept: application/json\r\n"                            // what we accept
                    + "Connection: close\r\n"                                   // ask the server to close after replying
                    + "\r\n";                                                   // blank line: end of headers (GET has no body)
            s.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII)); // send the bytes
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)); // read the reply
            StringBuilder raw = new StringBuilder();                            // everything received
            int c; while ((c = in.read()) != -1) raw.append((char) c);          // until the server closes
            for (String line : raw.toString().split("\n", -1)) {                // print line by line
                if (line.toLowerCase().startsWith("date:")) continue;           // changes every run
                System.out.println(line.replace("\r", "⏎"));                   // make CR visible
            }                                                                   // end loop
        } finally {                                                             // always
            server.stop(0);                                                     // stop the server
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```

```text
HTTP/1.1 200 OK⏎
Content-type: application/json⏎
X-seen-query: done=false⏎
Content-length: 29⏎
⏎
[{"id":7,"title":"Buy milk"}]
```

What to notice:
- The status line is `HTTP/1.1 200 OK`. The JDK server rewrote our `Content-Type` as `Content-type` and `X-Seen-Query` as `X-seen-query`. That's legal, because header names are case-insensitive, and it's why clients must never compare them case-sensitively (HTTP/2 even sends them all in lower case).
- `Content-length: 29` counts **bytes**, and the body follows right after the blank line (`⏎` on its own) with no line ending of its own.
- Everything else (JSON parsing, routing, cookies) is built on top of this simple format. HTTP/2 and HTTP/3 send the same fields in a binary, multiplexed form (section 14), but the meaning is identical.

## 5. Methods: what each verb means, and safe vs idempotent
> **In one line:** GET reads, POST creates (or triggers an action), PUT replaces at a known URL, PATCH changes part of a resource, DELETE removes; safe means "doesn't change anything", idempotent means "doing it twice leaves the same state as doing it once".
>
> **Picture:** a library desk: *looking at* the catalogue (GET) changes nothing; *returning* a specific book (PUT/DELETE) twice still leaves it returned; *borrowing a new copy* (POST) twice gives you two books.

| Method | Typical use | Body in request? | Safe | Idempotent | Typical success |
|---|---|---|---|---|---|
| `GET /tasks/7` | read one task (or a list, `GET /tasks`) | no | yes | yes | 200 with body |
| `HEAD /tasks/7` | GET without the body (does it exist, how big, what ETag?) | no | yes | yes | 200, headers only |
| `POST /tasks` | create a task; the server picks the id | yes | no | **no** | 201 + `Location: /tasks/8` |
| `PUT /tasks/7` | replace task 7 entirely (or create it at that id) | yes | no | yes | 200 (or 204; 201 if created) |
| `PATCH /tasks/7` | change some fields, e.g. `{"done":true}` | yes | no | not guaranteed | 200 (or 204) |
| `DELETE /tasks/7` | remove task 7 | usually no | no | yes | 204 (a repeat gives 404, but the state is the same) |
| `OPTIONS /tasks` | which methods are allowed (CORS preflight uses this) | no | yes | yes | 204 + `Allow` |

Why idempotency matters: networks fail **after** the server did the work but before the client heard back. Clients, proxies and libraries retry idempotent requests automatically (PUT, DELETE, GET); a retried POST can create a duplicate order, which is why payment APIs accept an `Idempotency-Key` header (Day 4's practice problem 5, and Day 5's mock round 4).

**Dry run 2: what each request does to the store** (the program below runs exactly this sequence)

| # | Request | Store before | Store after | Response |
|---|---|---|---|---|
| 1 | `POST /tasks` `{"title":"Buy milk"}` | {} | {1: Buy milk} | 201, `Location: /tasks/1` |
| 2 | `POST /tasks` `{"title":"Buy milk"}` again | {1} | {1, 2}: a duplicate! | 201, `Location: /tasks/2` |
| 3 | `PUT /tasks/1` `{"title":"Buy oat milk"}` | {1: Buy milk, 2} | {1: Buy oat milk, 2} | 200 |
| 4 | the same PUT again | {1: Buy oat milk, 2} | unchanged | 200 (idempotent) |
| 5 | `DELETE /tasks/2` | {1, 2} | {1} | 204 |
| 6 | the same DELETE again | {1} | {1}: unchanged | 404, but the state is the same as after one DELETE |
| 7 | `GET /tasks` | {1} | {1} | 200 `[{"id":1,"title":"Buy oat milk"}]` |
| 8 | `HEAD /tasks/1` | {1} | {1} | 200, headers only |
| 9 | `PATCH /tasks/1` | {1} | {1} | 405 + `Allow: GET, HEAD, PUT, DELETE` (this server doesn't support PATCH) |

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses, URI
import java.net.http.*;                                                         // HTTP client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.*;                                                             // maps
import java.util.concurrent.atomic.AtomicLong;                                  // id counter

public class MethodsDemo {                                                      // the dry run, for real
    static final Map<Long, String> store = new TreeMap<>();                     // id -> title, sorted by id
    static final AtomicLong nextId = new AtomicLong(1);                         // ids handed out by POST

    static void send(HttpExchange ex, int code, String body) throws java.io.IOException { // write a response
        byte[] b = body.getBytes(StandardCharsets.UTF_8);                       // bytes, not chars
        if (!body.isEmpty()) ex.getResponseHeaders().set("Content-Type", "application/json"); // only when there is a body
        boolean head = ex.getRequestMethod().equals("HEAD");                    // HEAD: same headers as GET, no body
        if (head) ex.getResponseHeaders().set("Content-Length", String.valueOf(b.length)); // what GET would send
        ex.sendResponseHeaders(code, head || b.length == 0 ? -1 : b.length);    // -1 means "no body"
        if (!head && b.length > 0) ex.getResponseBody().write(b);                // the body
        ex.close();                                                             // finish
    }                                                                           // end send
    static String title(HttpExchange ex) throws java.io.IOException {           // tiny "JSON parser" for {"title":"..."}
        String s = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); // read the body
        return s.replaceAll(".*\"title\"\\s*:\\s*\"([^\"]*)\".*", "$1");        // good enough for this demo; Day 7 does it properly
    }                                                                           // end title
    static void handle(HttpExchange ex) throws java.io.IOException {            // one handler for /tasks and /tasks/{id}
        String[] parts = ex.getRequestURI().getPath().split("/");               // "", "tasks", maybe an id
        String m = ex.getRequestMethod();                                       // the verb
        if (parts.length == 2) {                                                // the collection: /tasks
            if (m.equals("GET")) {                                              // list
                StringJoiner j = new StringJoiner(",", "[", "]");                // JSON array
                store.forEach((id, t) -> j.add("{\"id\":" + id + ",\"title\":\"" + t + "\"}")); // each task
                send(ex, 200, j.toString()); return;                            // 200 with the list
            }                                                                   // end GET
            if (m.equals("POST")) {                                             // create
                long id = nextId.getAndIncrement(); store.put(id, title(ex));   // the server picks the id
                ex.getResponseHeaders().set("Location", "/tasks/" + id);        // where the new resource lives
                send(ex, 201, "{\"id\":" + id + "}"); return;                   // 201 Created
            }                                                                   // end POST
            ex.getResponseHeaders().set("Allow", "GET, POST"); send(ex, 405, ""); return; // other verbs on the collection
        }                                                                       // end collection
        long id = Long.parseLong(parts[2]);                                     // the item: /tasks/{id}
        switch (m) {                                                            // by verb
            case "GET", "HEAD" -> {                                             // read (HEAD shares the code)
                if (!store.containsKey(id)) { send(ex, 404, ""); return; }      // no such task
                send(ex, 200, "{\"id\":" + id + ",\"title\":\"" + store.get(id) + "\"}"); // the task
            }                                                                   // end read
            case "PUT" -> { store.put(id, title(ex)); send(ex, 200, ""); }      // replace: same result however often
            case "DELETE" -> send(ex, store.remove(id) != null ? 204 : 404, ""); // 204 the first time, 404 after
            default -> { ex.getResponseHeaders().set("Allow", "GET, HEAD, PUT, DELETE"); send(ex, 405, ""); } // unsupported verb
        }                                                                       // end switch
    }                                                                           // end handle

    public static void main(String[] args) throws Exception {                   // run the nine requests
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost, free port
        server.createContext("/tasks", MethodsDemo::handle); server.start();    // route and start
        HttpClient client = HttpClient.newHttpClient();                         // one client, reused
        String base = "http://127.0.0.1:" + server.getAddress().getPort();      // base URL
        String[][] steps = {{"POST", "/tasks", "{\"title\":\"Buy milk\"}"}, {"POST", "/tasks", "{\"title\":\"Buy milk\"}"}, // 1, 2
            {"PUT", "/tasks/1", "{\"title\":\"Buy oat milk\"}"}, {"PUT", "/tasks/1", "{\"title\":\"Buy oat milk\"}"}, // 3, 4
            {"DELETE", "/tasks/2", ""}, {"DELETE", "/tasks/2", ""}, {"GET", "/tasks", ""}, {"HEAD", "/tasks/1", ""}, {"PATCH", "/tasks/1", "{}"}}; // 5 to 9
        try {                                                                   // always stop the server
            for (int i = 0; i < steps.length; i++) {                            // each step of the dry run
                String[] s = steps[i];                                          // method, path, body
                HttpRequest.BodyPublisher pub = s[2].isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(s[2]); // body or none
                HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(base + s[1])).method(s[0], pub).build(), HttpResponse.BodyHandlers.ofString()); // send it
                String extra = r.headers().firstValue("location").map(v -> " Location: " + v).orElse("") // interesting headers
                        + r.headers().firstValue("allow").map(v -> " Allow: " + v).orElse("") // Allow on 405
                        + (s[0].equals("HEAD") ? " Content-Length: " + r.headers().firstValue("content-length").orElse("?") : ""); // HEAD shows the size only
                System.out.printf("%d %-6s %-9s -> %d%s %s | store %s%n", i + 1, s[0], s[1], r.statusCode(), extra, r.body(), store); // one line per step
            }                                                                   // end loop
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
1 POST   /tasks    -> 201 Location: /tasks/1 {"id":1} | store {1=Buy milk}
2 POST   /tasks    -> 201 Location: /tasks/2 {"id":2} | store {1=Buy milk, 2=Buy milk}
3 PUT    /tasks/1  -> 200  | store {1=Buy oat milk, 2=Buy milk}
4 PUT    /tasks/1  -> 200  | store {1=Buy oat milk, 2=Buy milk}
5 DELETE /tasks/2  -> 204  | store {1=Buy oat milk}
6 DELETE /tasks/2  -> 404  | store {1=Buy oat milk}
7 GET    /tasks    -> 200 [{"id":1,"title":"Buy oat milk"}] | store {1=Buy oat milk}
8 HEAD   /tasks/1  -> 200 Content-Length: 31  | store {1=Buy oat milk}
9 PATCH  /tasks/1  -> 405 Allow: GET, HEAD, PUT, DELETE  | store {1=Buy oat milk}
```

The duplicate in step 2 is the whole point: POST isn't idempotent, so a client that retries a timed-out POST may create two tasks. PUT and DELETE could be repeated safely. Note that "idempotent" is about the **state**, not the response: the second DELETE answers 404, and that's fine.

## 6. Status codes: say exactly what happened
> **In one line:** the first digit is the class (2 success, 3 go elsewhere, 4 the client's fault, 5 the server's fault); pick the most specific code so clients can react without parsing your error text.
>
> **Picture:** traffic lights with extra signs: green "go", amber "go that way instead", red with a sign saying *why* you can't go.

| Code | Name | Use it when | Notes |
|---|---|---|---|
| 200 | OK | a successful GET, PUT or PATCH with a body | |
| 201 | Created | POST created something | add `Location` with the new URL |
| 202 | Accepted | the work was queued, not done yet | return a URL to check progress |
| 204 | No Content | success with no body (DELETE, a PUT that returns nothing) | must not have a body |
| 301 / 308 | Moved Permanently / Permanent Redirect | the URL changed for good | 308 keeps the method and body; 301 may turn POST into GET |
| 302 / 307 | Found / Temporary Redirect | go there this time | 307 keeps the method |
| 303 | See Other | after a POST, "GET the result over there" | the Post/Redirect/Get pattern for web forms |
| 304 | Not Modified | conditional GET: your cached copy is still good | no body (section 7) |
| 400 | Bad Request | malformed JSON, a wrong type, a missing field | say which field |
| 401 | Unauthorized | **not authenticated**: no credentials or bad ones | really means "unauthenticated"; send `WWW-Authenticate` |
| 403 | Forbidden | authenticated, but **not allowed** | logging in again won't help |
| 404 | Not Found | no such resource (also used to hide existence from strangers) | |
| 405 | Method Not Allowed | the URL exists, the verb doesn't | must send `Allow` |
| 406 | Not Acceptable | can't produce any type in `Accept` | section 8 |
| 409 | Conflict | the state conflicts: a duplicate email, a wrong workflow step | |
| 412 | Precondition Failed | `If-Match` ETag didn't match: someone else changed it | optimistic locking over HTTP |
| 415 | Unsupported Media Type | a request body in a type you don't accept | e.g. XML sent to a JSON API |
| 422 | Unprocessable Content | well-formed JSON, but it fails business validation | many APIs use 400 for both; be consistent |
| 429 | Too Many Requests | rate limit hit | add `Retry-After` |
| 500 | Internal Server Error | an unexpected bug | never leak stack traces to clients |
| 502 / 503 / 504 | Bad Gateway / Service Unavailable / Gateway Timeout | a proxy couldn't reach you, you're overloaded or in maintenance, an upstream was too slow | 503 can carry `Retry-After` |

The program below is a tiny server that answers each situation with the right code, and a client that prints what it sees. It also shows two client behaviours worth remembering: Java's `HttpClient` **doesn't follow redirects** unless you ask it to, and a handler that throws must be turned into a 500 by your own code (otherwise the JDK server just drops the connection. I checked: with no safety net the client gets `IOException: HTTP/1.1 header parser received no bytes` instead of any status code).

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.*;                                                             // Map

public class StatusDemo {                                                       // one path per situation
    static void send(HttpExchange ex, int code, String body) throws java.io.IOException { // write a response
        byte[] b = body.getBytes(StandardCharsets.UTF_8);                       // bytes
        if (b.length > 0) ex.getResponseHeaders().set("Content-Type", "application/json"); // JSON error bodies
        ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);            // status + length
        if (b.length > 0) ex.getResponseBody().write(b);                         // body
        ex.close();                                                             // finish
    }                                                                           // end send
    static void route(HttpExchange ex) throws Exception {                       // decide the outcome
        String p = ex.getRequestURI().getPath(), auth = ex.getRequestHeaders().getFirst("Authorization"); // path and credentials
        switch (p) {                                                            // one case per lesson
            case "/ok" -> send(ex, 200, "{\"status\":\"fine\"}");               // success with a body
            case "/admin" -> {                                                  // needs a token AND the admin role
                if (auth == null) { ex.getResponseHeaders().set("WWW-Authenticate", "Bearer"); send(ex, 401, "{\"error\":\"login required\"}"); } // who are you?
                else if (!auth.equals("Bearer admin-token")) send(ex, 403, "{\"error\":\"admins only\"}"); // I know you, but no
                else send(ex, 200, "{\"status\":\"welcome\"}");                 // allowed
            }                                                                   // end admin
            case "/old-home" -> { ex.getResponseHeaders().set("Location", "/ok"); send(ex, 308, ""); } // permanent move
            case "/signup" -> send(ex, 409, "{\"error\":\"email already registered\"}"); // a state conflict
            case "/busy" -> { ex.getResponseHeaders().set("Retry-After", "30"); send(ex, 429, "{\"error\":\"slow down\"}"); } // rate limited
            case "/bug" -> { Object o = null; o.toString(); }                   // a programming error: NullPointerException
            default -> send(ex, 404, "{\"error\":\"no such page\"}");           // unknown path
        }                                                                       // end switch
    }                                                                           // end route
    public static void main(String[] args) throws Exception {                   // try each path
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/", ex -> {                                        // every path
            try { route(ex); }                                                  // normal handling
            catch (Exception e) { send(ex, 500, "{\"error\":\"internal error\"}"); } // the safety net: log e on the server, return a generic 500
        });                                                                     // end handler
        server.start();                                                         // listen
        String base = "http://127.0.0.1:" + server.getAddress().getPort();      // base URL
        HttpClient plain = HttpClient.newHttpClient();                          // default: Redirect.NEVER
        HttpClient follow = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build(); // follows 3xx (not https -> http)
        String[][] calls = {{"/ok", ""}, {"/admin", ""}, {"/admin", "Bearer user-token"}, {"/admin", "Bearer admin-token"}, // auth cases
            {"/old-home", ""}, {"/signup", ""}, {"/busy", ""}, {"/bug", ""}, {"/nope", ""}};                              // the rest
        try {                                                                   // always stop
            for (String[] c : calls) {                                          // each call
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + c[0])); // the request
                if (!c[1].isEmpty()) b.header("Authorization", c[1]);           // optional credentials
                HttpResponse<String> r = plain.send(b.build(), HttpResponse.BodyHandlers.ofString()); // send without following redirects
                Map<String, List<String>> h = r.headers().map();                // response headers (lower-case keys)
                String note = h.containsKey("www-authenticate") ? " WWW-Authenticate: " + h.get("www-authenticate").get(0) : // auth challenge
                              h.containsKey("location") ? " Location: " + h.get("location").get(0) :                          // redirect target
                              h.containsKey("retry-after") ? " Retry-After: " + h.get("retry-after").get(0) : "";               // back-off hint
                System.out.printf("%-9s %-18s -> %d%s %s%n", c[0], c[1].isEmpty() ? "(no auth)" : c[1], r.statusCode(), note, r.body()); // one line each
            }                                                                   // end loop
            HttpResponse<String> r = follow.send(HttpRequest.newBuilder(URI.create(base + "/old-home")).build(), HttpResponse.BodyHandlers.ofString()); // now follow
            System.out.println("/old-home with Redirect.NORMAL -> " + r.statusCode() + " from " + r.uri().getPath() + " " + r.body()); // ended at /ok
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
/ok       (no auth)          -> 200 {"status":"fine"}
/admin    (no auth)          -> 401 WWW-Authenticate: Bearer {"error":"login required"}
/admin    Bearer user-token  -> 403 {"error":"admins only"}
/admin    Bearer admin-token -> 200 {"status":"welcome"}
/old-home (no auth)          -> 308 Location: /ok 
/signup   (no auth)          -> 409 {"error":"email already registered"}
/busy     (no auth)          -> 429 Retry-After: 30 {"error":"slow down"}
/bug      (no auth)          -> 500 {"error":"internal error"}
/nope     (no auth)          -> 404 {"error":"no such page"}
/old-home with Redirect.NORMAL -> 200 from /ok {"status":"fine"}
```

Three rules hide in that output:
- **401 means "who are you?"** and comes with a `WWW-Authenticate` challenge. **403 means "I know who you are, and no."** Mixing them up confuses every client and security tool.
- **A redirect is only a suggestion with a `Location`.** Browsers follow it, `curl` needs `-L`, and Java's `HttpClient` needs `Redirect.NORMAL`.
- **A bug becomes a generic 500.** The details go to the server log, never to the client: stack traces leak class names, library versions and sometimes data.

## 7. Headers that matter: caching, ETags and conditional requests
> **In one line:** `Content-Type`/`Content-Length` describe the body, `Cache-Control` says who may keep a copy and for how long, and an `ETag` version tag lets clients ask "only if it changed" (`If-None-Match` → 304) or "only if nobody else changed it" (`If-Match` → 412).
>
> **Picture:** a library book with an edition number on the spine: "do you have a newer edition than 3?" (no: keep yours), and "replace edition 3 with my corrections" (refused if someone already published edition 4).

| Header | Direction | Example | Meaning |
|---|---|---|---|
| `Content-Type` | both | `application/json; charset=utf-8` | the body's format |
| `Content-Length` | both | `29` | body size in **bytes** |
| `Accept` | request | `application/json, text/csv;q=0.5` | formats the client can read, with preferences |
| `Authorization` | request | `Bearer eyJ…` | credentials |
| `Location` | response | `/tasks/8` | new resource (201) or redirect target (3xx) |
| `Cache-Control` | response | `no-store`, `private, max-age=60`, `public, max-age=31536000, immutable` | who may cache and for how long |
| `ETag` | response | `"v3"` | a version tag of this representation |
| `If-None-Match` | request | `"v3"` | send the body only if the ETag differs, otherwise 304 |
| `If-Match` | request | `"v3"` | change it only if it's still version 3, otherwise 412 |
| `Retry-After` | response | `30` | wait before retrying (429, 503) |
| `X-Request-Id` | both | `7f3a…` | trace one request across services and logs |

Rules of thumb for `Cache-Control`:
- Personal data (`/me`, a cart): `private, no-store`.
- Public lists that change: `public, max-age=60`.
- Versioned static files (`app.3f9a.js`): `public, max-age=31536000, immutable`.

The program below serves one task with an ETag and shows both conditional requests: a cheap 304 revalidation, and a 412 that stops a lost update. It's Day 4's optimistic locking, carried over HTTP.

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class ConditionalDemo {                                                  // ETag, 304 and 412
    static String title = "Buy milk"; static int version = 1;                   // one task and its version
    static String etag() { return "\"v" + version + "\""; }                     // ETags are quoted strings
    static void send(HttpExchange ex, int code, String body) throws java.io.IOException { // write a response
        byte[] b = body.getBytes(StandardCharsets.UTF_8);                       // bytes
        ex.getResponseHeaders().set("ETag", etag());                            // always tell the client the current version
        ex.getResponseHeaders().set("Cache-Control", "private, max-age=0, must-revalidate"); // may keep it, must ask before reuse
        ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);            // 304 and 412 here have no body
        if (b.length > 0) ex.getResponseBody().write(b);                         // body
        ex.close();                                                             // finish
    }                                                                           // end send
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/tasks/1", ex -> {                                 // one resource
            String inm = ex.getRequestHeaders().getFirst("If-None-Match"), im = ex.getRequestHeaders().getFirst("If-Match"); // the conditions
            if (ex.getRequestMethod().equals("GET")) {                          // read
                if (etag().equals(inm)) { send(ex, 304, ""); return; }          // unchanged: no body needed
                send(ex, 200, "{\"title\":\"" + title + "\"}");                 // full body
            } else if (ex.getRequestMethod().equals("PUT")) {                   // replace
                if (im == null) { send(ex, 428, ""); return; }                  // 428 Precondition Required: we insist on If-Match
                if (!etag().equals(im)) { send(ex, 412, ""); return; }          // someone changed it since you read it
                title = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); version++; // apply and bump the version
                send(ex, 200, "{\"title\":\"" + title + "\"}");                 // the new state
            }                                                                   // end PUT
        });                                                                     // end handler
        server.start();                                                         // listen
        HttpClient c = HttpClient.newHttpClient();                              // client
        URI u = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/tasks/1"); // the URL
        try {                                                                   // always stop
            HttpResponse<String> r = c.send(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.ofString()); // first read
            String tag = r.headers().firstValue("etag").orElseThrow();          // remember the version
            System.out.println("GET                       -> " + r.statusCode() + " ETag " + tag + " " + r.body() + " (" + r.body().length() + " bytes)"); // full
            r = c.send(HttpRequest.newBuilder(u).header("If-None-Match", tag).build(), HttpResponse.BodyHandlers.ofString()); // revalidate
            System.out.println("GET If-None-Match " + tag + "  -> " + r.statusCode() + " body '" + r.body() + "'"); // 304: reuse the cached copy
            r = c.send(HttpRequest.newBuilder(u).header("If-Match", tag).PUT(HttpRequest.BodyPublishers.ofString("Buy oat milk")).build(), HttpResponse.BodyHandlers.ofString()); // Asha saves
            System.out.println("PUT If-Match " + tag + " (Asha) -> " + r.statusCode() + " ETag " + r.headers().firstValue("etag").orElse("?") + " " + r.body()); // accepted, now v2
            r = c.send(HttpRequest.newBuilder(u).header("If-Match", tag).PUT(HttpRequest.BodyPublishers.ofString("Buy soy milk")).build(), HttpResponse.BodyHandlers.ofString()); // Ravi saves with the old tag
            System.out.println("PUT If-Match " + tag + " (Ravi) -> " + r.statusCode() + " (current ETag " + r.headers().firstValue("etag").orElse("?") + ")"); // rejected: no lost update
            r = c.send(HttpRequest.newBuilder(u).PUT(HttpRequest.BodyPublishers.ofString("Buy tea")).build(), HttpResponse.BodyHandlers.ofString()); // no condition at all
            System.out.println("PUT without If-Match      -> " + r.statusCode());   // 428: the server requires a precondition
            System.out.println("final title: " + title);                        // Asha's change survived
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
GET                       -> 200 ETag "v1" {"title":"Buy milk"} (20 bytes)
GET If-None-Match "v1"  -> 304 body ''
PUT If-Match "v1" (Asha) -> 200 ETag "v2" {"title":"Buy oat milk"}
PUT If-Match "v1" (Ravi) -> 412 (current ETag "v2")
PUT without If-Match      -> 428
final title: Buy oat milk
```

The 304 saves the body transfer (here a few bytes; for a 2 MB product list it saves a lot). The 412 is the important one for APIs: Ravi's stale edit would otherwise silently overwrite Asha's. That's the same lost update as on Day 4, now prevented at the HTTP layer. Ravi's app should GET again, show the new title, and let him retry.

## 8. Content negotiation, media types and bytes vs characters
> **In one line:** the client lists what it can read in `Accept` (with `q` weights), the server picks one and labels the body with `Content-Type`, answers 406 if it can't produce any of them, and 415 if the *request* body is in a type it doesn't accept; lengths are always in bytes.
>
> **Picture:** a bilingual waiter: you say "Tamil please, English is fine too"; he answers in Tamil and says so; if you only speak French, he tells you he can't help (406); if you hand him a note in French, he can't read it (415).

`Accept: text/csv;q=0.9, application/json` means "JSON preferred (q defaults to 1), CSV is OK". The server compares this with what it can produce (`application/json`, `text/csv`). A missing `Accept` or `*/*` means anything goes.

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class NegotiationDemo {                                                  // Accept, Content-Type, 406, 415
    static String pick(String accept) {                                         // a simple chooser (practice problem 7 does q-values fully)
        if (accept == null || accept.contains("*/*")) return "application/json"; // no preference: our default
        String best = null; double bestQ = 0;                                   // best match so far
        for (String part : accept.split(",")) {                                 // each media range
            String[] f = part.trim().split(";"); double q = 1.0;                // type and parameters; q defaults to 1
            for (int i = 1; i < f.length; i++) if (f[i].trim().startsWith("q=")) q = Double.parseDouble(f[i].trim().substring(2)); // read q
            String type = f[0].trim();                                          // e.g. text/csv
            if ((type.equals("application/json") || type.equals("text/csv")) && q > bestQ) { best = type; bestQ = q; } // one we can make, and better
        }                                                                       // end loop
        return best;                                                            // null = nothing acceptable
    }                                                                           // end pick
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/cities", ex -> {                                  // one resource
            byte[] out; int code; String type;                                  // the response parts
            if (ex.getRequestMethod().equals("POST")) {                         // creating: check the request body type
                String ct = ex.getRequestHeaders().getFirst("Content-Type");    // what the client sent
                boolean json = ct != null && ct.toLowerCase().startsWith("application/json"); // parameters like charset are allowed
                code = json ? 201 : 415; type = "application/json"; out = (json ? "{\"created\":true}" : "{\"error\":\"send application/json\"}").getBytes(StandardCharsets.UTF_8); // accept or refuse
            } else {                                                            // reading: negotiate the response type
                type = pick(ex.getRequestHeaders().getFirst("Accept"));          // choose a format
                if (type == null) { code = 406; type = "application/json"; out = "{\"error\":\"can produce application/json or text/csv\"}".getBytes(StandardCharsets.UTF_8); } // nothing fits
                else { code = 200; out = (type.equals("text/csv") ? "name\nChennai\nBengaluru ₹\n" : "[\"Chennai\",\"Bengaluru ₹\"]").getBytes(StandardCharsets.UTF_8); } // the same data, two formats
            }                                                                   // end GET
            ex.getResponseHeaders().set("Content-Type", type + "; charset=utf-8"); // label the body
            ex.getResponseHeaders().set("Vary", "Accept");                      // caches must key on Accept too
            ex.sendResponseHeaders(code, out.length); ex.getResponseBody().write(out); ex.close(); // send
        });                                                                     // end handler
        server.start();                                                         // listen
        HttpClient c = HttpClient.newHttpClient();                              // client
        URI u = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/cities"); // the URL
        try {                                                                   // always stop
            for (String accept : new String[] {null, "text/csv;q=0.9, application/json", "text/csv, application/json;q=0.5", "application/xml"}) { // four clients
                HttpRequest.Builder b = HttpRequest.newBuilder(u);              // request
                if (accept != null) b.header("Accept", accept);                 // optional Accept
                HttpResponse<String> r = c.send(b.build(), HttpResponse.BodyHandlers.ofString()); // send
                System.out.printf("Accept %-34s -> %d %s | %s%n", accept == null ? "(none)" : accept, r.statusCode(), r.headers().firstValue("content-type").orElse(""), r.body().replace("\n", "\\n")); // what came back
            }                                                                   // end loop
            for (String ct : new String[] {"application/json; charset=utf-8", "application/xml"}) { // two request body types
                HttpResponse<String> r = c.send(HttpRequest.newBuilder(u).header("Content-Type", ct).POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString()); // POST
                System.out.printf("POST Content-Type %-30s -> %d %s%n", ct, r.statusCode(), r.body()); // 201 or 415
            }                                                                   // end loop
            String s = "[\"Chennai\",\"Bengaluru ₹\"]";                         // the JSON body above
            System.out.println("chars " + s.length() + ", UTF-8 bytes " + s.getBytes(StandardCharsets.UTF_8).length + " (₹ takes 3 bytes)"); // why Content-Length must count bytes
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
Accept (none)                             -> 200 application/json; charset=utf-8 | ["Chennai","Bengaluru ₹"]
Accept text/csv;q=0.9, application/json   -> 200 application/json; charset=utf-8 | ["Chennai","Bengaluru ₹"]
Accept text/csv, application/json;q=0.5   -> 200 text/csv; charset=utf-8 | name\nChennai\nBengaluru ₹\n
Accept application/xml                    -> 406 application/json; charset=utf-8 | {"error":"can produce application/json or text/csv"}
POST Content-Type application/json; charset=utf-8 -> 201 {"created":true}
POST Content-Type application/xml                -> 415 {"error":"send application/json"}
chars 25, UTF-8 bytes 27 (₹ takes 3 bytes)
```

The last line shows a classic bug: setting `Content-Length` to `body.length()` (characters) instead of the UTF-8 byte count truncates any response containing ₹, é or emoji. `Vary: Accept` tells caches that the same URL has different bodies per `Accept`.

## 9. Cookies and server-side sessions
> **In one line:** after login the server stores "session abc123 = user Asha" in memory or Redis and sends `Set-Cookie: SID=abc123; HttpOnly; Secure; SameSite=Lax`; the browser automatically sends `Cookie: SID=abc123` with every later request, and the server looks it up.
>
> **Picture:** a cloakroom ticket: the ticket (cookie) is a meaningless number; the coat (your session data) stays behind the counter, and the attendant can throw it away at any time (logout).

| `Set-Cookie` attribute | Meaning | Why it matters |
|---|---|---|
| `HttpOnly` | JavaScript can't read it (`document.cookie`) | a cross-site scripting (XSS) bug can't steal the session |
| `Secure` | sent only over HTTPS | can't be sniffed on public Wi-Fi |
| `SameSite=Lax` (or `Strict`, `None`) | not sent on cross-site POSTs (Lax), or never cross-site (Strict) | blocks most cross-site request forgery (CSRF); `None` requires `Secure` |
| `Path=/`, `Domain=` | which URLs receive it | keep the scope narrow |
| `Max-Age=3600` / `Expires=` | lifetime; without it, a session cookie ends when the browser closes | |

The program logs in, calls `/me` with and without the cookie jar, then logs out. Java's `CookieManager` plays the browser's role: it stores `Set-Cookie` and sends `Cookie` back. The session id is random (from `SecureRandom`), so the program prints facts about it rather than its value.

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses, cookies
import java.net.http.*;                                                         // client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.security.SecureRandom;                                              // unguessable ids
import java.util.*;                                                             // maps
import java.util.concurrent.ConcurrentHashMap;                                  // thread-safe session store

public class SessionDemo {                                                      // login with a cookie
    static final Map<String, String> sessions = new ConcurrentHashMap<>();       // session id -> user (Redis in production)
    static final SecureRandom rnd = new SecureRandom();                         // never java.util.Random for secrets
    static volatile String lastCookieHeader = "";                               // for printing what the client sent
    static String cookie(HttpExchange ex, String name) {                        // read one cookie from the Cookie header
        String h = ex.getRequestHeaders().getFirst("Cookie");                   // browsers send "SID=abc; theme=dark"
        if (h == null) return null;                                             // no cookies at all
        lastCookieHeader = h.replaceAll("SID=\"?[^\";,]+\"?", "SID=<id>");   // remember its shape, value masked
        for (String kv : h.split("[;,]")) {                                     // pairs (old RFC 2965 clients also use commas)
            kv = kv.trim();                                                     // drop spaces
            if (kv.startsWith(name + "=")) return kv.substring(name.length() + 1).replaceAll("^\"|\"$", ""); // ours, without optional quotes
        }                                                                       // $Version, $Path and others are skipped
        return null;                                                            // not sent
    }                                                                           // end cookie
    static void send(HttpExchange ex, int code, String body) throws java.io.IOException { // write a response
        byte[] b = body.getBytes(StandardCharsets.UTF_8); ex.sendResponseHeaders(code, b.length); ex.getResponseBody().write(b); ex.close(); // status, body
    }                                                                           // end send
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/login", ex -> {                                   // POST /login (password check skipped for the demo)
            byte[] raw = new byte[32]; rnd.nextBytes(raw);                      // 256 random bits
            String sid = Base64.getUrlEncoder().withoutPadding().encodeToString(raw); // 43 URL-safe characters
            sessions.put(sid, "asha");                                          // remember who this is
            ex.getResponseHeaders().add("Set-Cookie", "SID=" + sid + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=3600"); // the cloakroom ticket (add Secure on HTTPS)
            send(ex, 200, "logged in");                                         // 200 with a short body
        });                                                                     // end login
        server.createContext("/me", ex -> {                                      // who am I?
            String user = sessions.get(String.valueOf(cookie(ex, "SID")));       // look up the session
            if (user == null) send(ex, 401, "not logged in"); else send(ex, 200, "hello " + user); // answer
        });                                                                     // end me
        server.createContext("/logout", ex -> {                                  // POST /logout
            String sid = cookie(ex, "SID"); if (sid != null) sessions.remove(sid); // delete server-side: the ticket is now worthless
            ex.getResponseHeaders().add("Set-Cookie", "SID=; Path=/; Max-Age=0"); // and ask the browser to forget it
            send(ex, 200, "bye");                                               // done
        });                                                                     // end logout
        server.start();                                                         // listen
        String base = "http://127.0.0.1:" + server.getAddress().getPort();      // base URL
        CookieManager jar = new CookieManager(null, CookiePolicy.ACCEPT_ALL);   // the "browser" cookie store
        HttpClient browser = HttpClient.newBuilder().cookieHandler(jar).build(); // sends cookies automatically
        HttpClient noCookies = HttpClient.newHttpClient();                      // like curl without -b
        try {                                                                   // always stop
            HttpResponse<String> r = browser.send(HttpRequest.newBuilder(URI.create(base + "/login")).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()); // log in
            String setCookie = r.headers().firstValue("set-cookie").orElse("");  // what the server sent
            System.out.println("login -> " + r.statusCode() + ", Set-Cookie attributes: " + setCookie.substring(setCookie.indexOf(';') + 2)); // print without the secret value
            HttpCookie c = jar.getCookieStore().getCookies().get(0);             // what the jar stored
            System.out.println("jar holds " + c.getName() + " (" + c.getValue().length() + " chars), httpOnly=" + c.isHttpOnly() + ", sessions on server: " + sessions.size()); // facts, not the value
            r = browser.send(HttpRequest.newBuilder(URI.create(base + "/me")).build(), HttpResponse.BodyHandlers.ofString()); // with the jar
            System.out.println("/me with cookie    -> " + r.statusCode() + " " + r.body()); // recognised
            System.out.println("the jar sent: Cookie: " + lastCookieHeader);    // Java's CookieManager uses the old RFC 2965 format
            r = noCookies.send(HttpRequest.newBuilder(URI.create(base + "/me")).build(), HttpResponse.BodyHandlers.ofString()); // without
            System.out.println("/me without cookie -> " + r.statusCode() + " " + r.body()); // stateless: no cookie, no identity
            String stolen = c.getValue();                                       // pretend an attacker copied the id before logout
            browser.send(HttpRequest.newBuilder(URI.create(base + "/logout")).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()); // log out
            r = noCookies.send(HttpRequest.newBuilder(URI.create(base + "/me")).header("Cookie", "SID=" + stolen).build(), HttpResponse.BodyHandlers.ofString()); // replay the old id
            System.out.println("/me with the old id after logout -> " + r.statusCode() + " " + r.body() + ", sessions on server: " + sessions.size()); // revoked instantly
            System.out.println("jar after logout: " + jar.getCookieStore().getCookies().size() + " cookies"); // Max-Age=0 removed it
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
login -> 200, Set-Cookie attributes: Path=/; HttpOnly; SameSite=Lax; Max-Age=3600
jar holds SID (43 chars), httpOnly=true, sessions on server: 1
/me with cookie    -> 200 hello asha
the jar sent: Cookie: $Version="1"; SID=<id>;$Path="/";$Domain="127.0.0.1"
/me without cookie -> 401 not logged in
/me with the old id after logout -> 401 not logged in, sessions on server: 0
jar after logout: 0 cookies
```

Two lessons. First, a real-world quirk: Java's `java.net.CookieManager` saw `Max-Age` and switched to the obsolete RFC 2965 format (`$Version="1"; SID=…;$Path=…`), while browsers send just `SID=…`. That's why the server's parser skips `$` attributes and optional quotes: be liberal in what you accept. Second, the last two lines show the big strength of server-side sessions: **logout really works**. The stored session is gone, so even a stolen id is useless. The cost is that every request needs a session lookup, and several servers must share the store (Redis), or use sticky load balancing.

## 10. Tokens and JWTs, and cookies vs tokens
> **In one line:** a token is a credential the client sends explicitly (`Authorization: Bearer …`); a JWT is a token that carries its own claims (who, until when), signed so the server can verify it without a database lookup, which also makes it hard to revoke before it expires.
>
> **Picture:** a cinema wristband vs a cloakroom ticket: the wristband (JWT) shows your seat and expiry printed on it, and any usher can check the hologram (signature) without phoning the box office; but you can't cancel a wristband already on someone's arm.

A JWT is three base64url parts joined by dots: `header.payload.signature`.
- **Header** `{"alg":"HS256","typ":"JWT"}`: how it's signed.
- **Payload (claims)** `{"sub":"asha","role":"user","exp":1767225600}`: who it's for and when it expires (seconds since 1970). It's **encoded, not encrypted**, so anyone can read it; never put secrets in it.
- **Signature** `HMAC-SHA256(secret, header + "." + payload)`: proves the server issued it and nobody changed it. RS256 or ES256 use a private key to sign and a public key to verify, so other services can check tokens without holding the secret.

**Dry run 3: signing and checking a JWT** (the program below prints each step)

| Step | Input | Output |
|---|---|---|
| 1 | header JSON `{"alg":"HS256","typ":"JWT"}` | base64url, no padding → `eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9` |
| 2 | payload JSON `{"sub":"asha","role":"user","exp":1767225600}` | base64url → part 2 |
| 3 | `part1 + "." + part2` with secret `day6-demo-secret` | HMAC-SHA256 → 32 bytes → base64url → part 3 |
| 4 | the client sends `Authorization: Bearer part1.part2.part3` | |
| 5 | the server recomputes the HMAC over `part1.part2`, compares in constant time, then checks `exp` against the clock | valid → user asha |
| 6 | an attacker edits the payload to `"role":"admin"` and re-encodes it | the signature no longer matches → 401 |

```java
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.security.MessageDigest;                                             // constant-time compare
import java.util.Base64;                                                        // base64url
import javax.crypto.Mac;                                                        // HMAC
import javax.crypto.spec.SecretKeySpec;                                         // the key

public class JwtDemo {                                                          // HS256 JWT by hand
    static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();  // JWTs use base64url without '='
    static byte[] hmac(String secret, String data) throws Exception {           // HMAC-SHA256
        Mac mac = Mac.getInstance("HmacSHA256");                                // the algorithm
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")); // the shared secret
        return mac.doFinal(data.getBytes(StandardCharsets.US_ASCII));           // 32 bytes
    }                                                                           // end hmac
    static String sign(String payloadJson, String secret) throws Exception {    // build a token
        String h = B64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)); // part 1
        String p = B64.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8)); // part 2
        return h + "." + p + "." + B64.encodeToString(hmac(secret, h + "." + p)); // part 3
    }                                                                           // end sign
    static String verify(String token, String secret, long now) throws Exception { // returns the payload or a reason
        String[] parts = token.split("\\.");                                    // header, payload, signature
        if (parts.length != 3) return "invalid: not three parts";               // malformed
        byte[] expected = hmac(secret, parts[0] + "." + parts[1]);               // what the signature should be
        byte[] given = Base64.getUrlDecoder().decode(parts[2]);                 // what the client sent
        if (!MessageDigest.isEqual(expected, given)) return "invalid: bad signature"; // constant time: no timing leak
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8); // readable claims
        long exp = Long.parseLong(payload.replaceAll(".*\"exp\":(\\d+).*", "$1")); // the expiry claim (a real library parses JSON)
        if (now >= exp) return "invalid: expired";                              // too late
        return "valid: " + payload;                                             // accepted
    }                                                                           // end verify
    public static void main(String[] args) throws Exception {                   // walk through dry run 3
        String secret = "day6-demo-secret";                                     // in production: 256+ random bits from a vault
        String token = sign("{\"sub\":\"asha\",\"role\":\"user\",\"exp\":1767225600}", secret); // expires 2026-01-01T00:00:00Z
        String[] p = token.split("\\.");                                        // show the parts
        System.out.println("header    " + p[0]);                                // step 1
        System.out.println("payload   " + p[1]);                                // step 2
        System.out.println("signature " + p[2]);                                // step 3
        System.out.println("decoded payload: " + new String(Base64.getUrlDecoder().decode(p[1]), StandardCharsets.UTF_8)); // anyone can read it
        long dec2025 = 1764806400L, jan2026 = 1767225600L;                      // 2025-12-04 and 2026-01-01, UTC
        System.out.println("check on 2025-12-04: " + verify(token, secret, dec2025)); // step 5: OK
        String forged = p[0] + "." + B64.encodeToString("{\"sub\":\"asha\",\"role\":\"admin\",\"exp\":1767225600}".getBytes(StandardCharsets.UTF_8)) + "." + p[2]; // step 6: edited claims, old signature
        System.out.println("forged admin token:  " + verify(forged, secret, dec2025)); // rejected
        System.out.println("wrong secret:        " + verify(token, "guess", dec2025)); // rejected
        System.out.println("check on 2026-01-01: " + verify(token, secret, jan2026)); // expired
    }                                                                           // end main
}                                                                               // end class
```

```text
header    eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9
payload   eyJzdWIiOiJhc2hhIiwicm9sZSI6InVzZXIiLCJleHAiOjE3NjcyMjU2MDB9
signature _tw-E8Y2pTC0a_fdAMJH_LI9TbWv4U72g-Nwcpk3FLw
decoded payload: {"sub":"asha","role":"user","exp":1767225600}
check on 2025-12-04: valid: {"sub":"asha","role":"user","exp":1767225600}
forged admin token:  invalid: bad signature
wrong secret:        invalid: bad signature
check on 2026-01-01: invalid: expired
```

The same token computed independently with Python's `hmac` and `base64` modules:

```python
import base64, hashlib, hmac                                               # standard library only
b64 = lambda b: base64.urlsafe_b64encode(b).rstrip(b"=").decode()          # base64url without padding
h = b64(b'{"alg":"HS256","typ":"JWT"}')                                    # part 1
p = b64(b'{"sub":"asha","role":"user","exp":1767225600}')                  # part 2
s = b64(hmac.new(b"day6-demo-secret", f"{h}.{p}".encode(), hashlib.sha256).digest())  # part 3
print("signature", s)                                                      # must equal the Java signature line
```

```text
signature _tw-E8Y2pTC0a_fdAMJH_LI9TbWv4U72g-Nwcpk3FLw
```

**Cookies vs tokens.** These are two separate questions people often merge: *where* the credential lives (a cookie or the `Authorization` header) and *what* it is (an opaque session id or a self-contained JWT).

| | Cookie + server session | Bearer token (often a JWT) |
|---|---|---|
| Sent by | the browser, automatically | the client code, explicitly |
| Best for | browser web apps on one site | mobile apps, single-page apps calling APIs, service-to-service calls |
| Server state | a session store (memory or Redis) | none needed for JWTs (verify the signature) |
| Logout / revoke | instant: delete the session | hard: wait for `exp`; use short lifetimes plus refresh tokens or a deny-list |
| XSS risk | low with `HttpOnly` | high if stored in `localStorage` (scripts can read it) |
| CSRF risk | yes, the browser attaches it automatically, so use `SameSite` plus CSRF tokens | none from the header itself (nothing is sent automatically) |
| Scaling | needs a shared store | any server with the key can verify |
| Size | a ~40-byte id | often 300–1,000+ bytes on every request |

A common modern pattern combines them: a short-lived access JWT (5–15 minutes) plus a long-lived refresh token in an `HttpOnly; Secure; SameSite` cookie. Revoking the refresh token in the database logs the user out within minutes.

## 11. REST design rules
> **In one line:** URLs are plural nouns for resources (`/tasks`, `/tasks/7`, `/users/3/tasks`), methods are the verbs, query parameters filter, sort and page, status codes report the result, errors share one JSON shape, and breaking changes get a new version.
>
> **Picture:** a well-run warehouse: aisles are labelled by *what's stored* (not by what you do there), every worker uses the same few actions, and every problem slip has the same form.

| Rule | Good | Bad | Why |
|---|---|---|---|
| Nouns, not verbs | `POST /tasks` | `POST /createTask` | the method is already the verb |
| Plural collections | `/tasks`, `/tasks/7` | `/task/7`, `/taskList` | one consistent pattern |
| Nesting only for ownership | `/users/3/tasks` | `/users/3/tasks/7/comments/2/likes` | more than 2 levels is hard to use; prefer `/comments/2` |
| Filter, sort, page with the query | `GET /tasks?done=false&sort=-created&limit=20&cursor=abc` | `GET /tasks/undone/sorted` | combinable, cacheable |
| Right method, right code | `DELETE /tasks/7` → 204 | `GET /tasks/7/delete` → 200 | GET must be safe; crawlers and prefetchers follow links |
| Actions that aren't CRUD | `POST /orders/9/cancel` or `PATCH /orders/9 {"status":"cancelled"}` | `GET /cancelOrder?id=9` | a sub-resource "action" is accepted when no noun fits |
| Consistent JSON | `camelCase` (or `snake_case`) everywhere, ISO-8601 times `2026-12-04T10:15:00Z`, money in minor units or as strings | mixed styles, `"04/12/26"`, floats for money | clients parse it without guessing |
| One error shape | `application/problem+json` (RFC 9457): `type`, `title`, `status`, `detail`, `instance`, plus `errors` | `200 {"success":false}` | errors must be errors at the HTTP level |
| Paging metadata | `{"items":[…],"nextCursor":"abc"}` or a `Link` header | returning 100,000 rows | keyset or cursor paging (Day 3) scales |
| Versioning | `/v1/tasks`, or a header `Accept: application/vnd.shop.v2+json` | silently changing a field's meaning | old clients keep working; add fields freely, never remove or repurpose them |
| Idempotency for POST | `Idempotency-Key: 7c1e…` header, stored with a unique constraint | hoping clients never retry | safe retries for payments and orders |
| Don't leak internals | `{"id":"tsk_7"}`, generic 500 | stack traces, SQL errors, sequential ids that reveal volumes | security and freedom to change |

Richardson's maturity model is a handy vocabulary:
- **Level 0:** one URL, everything POST, as in old SOAP-style APIs.
- **Level 1:** resources.
- **Level 2:** resources, HTTP methods and status codes. This is what most "REST" APIs are.
- **Level 3:** hypermedia (HATEOAS), where responses contain links to the next possible actions. It's rare in practice.

A problem-details error looks like this, produced by the program below:

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class ProblemDemo {                                                      // RFC 9457 problem details
    static String problem(int status, String title, String detail, String instance, String errorsJson) { // build the error body
        return "{\"type\":\"https://api.shop.in/problems/validation\",\"title\":\"" + title + "\",\"status\":" + status // what kind of problem
             + ",\"detail\":\"" + detail + "\",\"instance\":\"" + instance + "\",\"errors\":" + errorsJson + "}"; // details for humans and code
    }                                                                           // end problem
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/v1/tasks", ex -> {                                // POST /v1/tasks
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); // the request JSON
            boolean noTitle = !body.matches(".*\"title\"\\s*:\\s*\"[^\"]+\".*");     // crude check; Day 7 validates properly
            boolean badDue = body.contains("\"due\":\"31/12/2026\"");             // a non-ISO date
            String errors = "[" + (noTitle ? "{\"field\":\"title\",\"message\":\"must not be blank\"}" : "") + (noTitle && badDue ? "," : "") // collect ALL problems,
                          + (badDue ? "{\"field\":\"due\",\"message\":\"use ISO-8601, e.g. 2026-12-31\"}" : "") + "]";                         // not just the first
            byte[] out = problem(400, "Invalid task", "2 fields are invalid", "/v1/tasks", errors).getBytes(StandardCharsets.UTF_8); // one shape for every error
            ex.getResponseHeaders().set("Content-Type", "application/problem+json"); // the registered media type
            ex.sendResponseHeaders(400, out.length); ex.getResponseBody().write(out); ex.close(); // send
        });                                                                     // end handler
        server.start();                                                         // listen
        try {                                                                   // always stop
            HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/tasks")) // POST
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"title\":\"\",\"due\":\"31/12/2026\"}")).build(), HttpResponse.BodyHandlers.ofString()); // two mistakes
            System.out.println(r.statusCode() + " " + r.headers().firstValue("content-type").orElse("")); // status and type
            System.out.println(r.body());                                       // the problem document
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
400 application/problem+json
{"type":"https://api.shop.in/problems/validation","title":"Invalid task","status":400,"detail":"2 fields are invalid","instance":"/v1/tasks","errors":[{"field":"title","message":"must not be blank"},{"field":"due","message":"use ISO-8601, e.g. 2026-12-31"}]}
```

## 12. CORS: when a browser page calls your API from another origin
> **In one line:** browsers block JavaScript on `https://app.shop.in` from reading responses from `https://api.shop.in` unless the API answers with `Access-Control-Allow-Origin`; for non-simple requests (JSON bodies, custom headers, PUT/DELETE) the browser first sends an `OPTIONS` **preflight** asking permission.
>
> **Picture:** a receptionist who phones upstairs before letting a visitor from another company into the meeting room.

- An **origin** is scheme + host + port; `http://localhost:3000` and `http://localhost:8080` are different origins.
- CORS is enforced **by browsers only**. `curl`, Java's `HttpClient` and other servers ignore it, so CORS is not a security wall for your API: authentication is.
- The preflight is `OPTIONS /tasks` with `Origin`, `Access-Control-Request-Method: PUT` and `Access-Control-Request-Headers: content-type, authorization`. The server answers 204 with:
  - `Access-Control-Allow-Origin: https://app.shop.in` (an allow-list, never `*` with credentials);
  - `Access-Control-Allow-Methods`;
  - `Access-Control-Allow-Headers`;
  - optionally `Access-Control-Allow-Credentials: true` and `Access-Control-Max-Age: 600`.
- Spring has `@CrossOrigin` and a global `CorsConfigurationSource`.

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client
import java.util.Set;                                                           // allow-list

public class CorsDemo {                                                         // answering a preflight
    static final Set<String> ALLOWED = Set.of("https://app.shop.in");           // trusted front-end origins
    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // localhost only
        server.createContext("/tasks", ex -> {                                   // the API
            String origin = ex.getRequestHeaders().getFirst("Origin");          // which site's JavaScript is calling
            if (origin != null && ALLOWED.contains(origin)) {                   // only trusted origins get CORS headers
                ex.getResponseHeaders().set("Access-Control-Allow-Origin", origin); // echo the one allowed origin
                ex.getResponseHeaders().set("Vary", "Origin");                  // caches must key on Origin
            }                                                                   // unknown origins get no CORS headers: the browser blocks the read
            if (ex.getRequestMethod().equals("OPTIONS")) {                      // the preflight
                ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE"); // allowed verbs
                ex.getResponseHeaders().set("Access-Control-Allow-Headers", "content-type, authorization"); // allowed request headers
                ex.getResponseHeaders().set("Access-Control-Max-Age", "600");   // the browser may cache this answer for 10 minutes
                ex.sendResponseHeaders(204, -1); ex.close(); return;            // no body
            }                                                                   // end preflight
            ex.sendResponseHeaders(200, 2); ex.getResponseBody().write("[]".getBytes()); ex.close(); // the real response
        });                                                                     // end handler
        server.start();                                                         // listen
        HttpClient c = HttpClient.newHttpClient();                              // plays the browser's network layer
        URI u = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/tasks"); // the API URL
        try {                                                                   // always stop
            for (String origin : new String[] {"https://app.shop.in", "https://evil.example"}) { // a trusted and an untrusted page
                HttpResponse<Void> r = c.send(HttpRequest.newBuilder(u).method("OPTIONS", HttpRequest.BodyPublishers.noBody()) // preflight
                        .header("Origin", origin).header("Access-Control-Request-Method", "PUT").header("Access-Control-Request-Headers", "content-type").build(), HttpResponse.BodyHandlers.discarding()); // what the browser sends
                System.out.println("preflight from " + origin + " -> " + r.statusCode() + ", allow-origin=" + r.headers().firstValue("access-control-allow-origin").orElse("(none: browser blocks)") // the verdict
                        + ", methods=" + r.headers().firstValue("access-control-allow-methods").orElse("-"));  // allowed verbs
            }                                                                   // end loop
            HttpResponse<String> r = c.send(HttpRequest.newBuilder(u).header("Origin", "https://evil.example").build(), HttpResponse.BodyHandlers.ofString()); // a non-browser client
            System.out.println("plain GET from a non-browser client with Origin evil -> " + r.statusCode() + " " + r.body() + " (CORS is not authentication)"); // the server still answered
        } finally { server.stop(0); }                                           // free the port
    }                                                                           // end main
}                                                                               // end class
```

```text
preflight from https://app.shop.in -> 204, allow-origin=https://app.shop.in, methods=GET, POST, PUT, DELETE
preflight from https://evil.example -> 204, allow-origin=(none: browser blocks), methods=GET, POST, PUT, DELETE
plain GET from a non-browser client with Origin evil -> 200 [] (CORS is not authentication)
```

## 13. How it works inside: an HTTP server from a raw socket, keep-alive and threads
> **In one line:** an HTTP server is a loop that accepts TCP connections, reads the request line and headers up to the blank line, reads exactly `Content-Length` body bytes, writes a status line, headers and body, and (with keep-alive) goes back to read the next request on the same connection; real servers run many of these at once on threads.
>
> **Picture:** a post-office counter: take the next person in the queue, read their form up to the signature line, take exactly the number of pages they declared, hand back a stamped reply, and serve the next person, possibly the same customer again.

The program below is a working HTTP/1.1 server in about 40 lines on `ServerSocket`, with no `HttpServer`. It handles `GET` and `POST`, reads bodies by `Content-Length`, supports keep-alive, and answers 400 for garbage. Java's real `HttpClient` talks to it. Then a raw socket sends **two requests on one connection** to show keep-alive, and finally a broken request line.

```java
import java.io.*;                                                               // streams
import java.net.*;                                                              // sockets
import java.net.http.*;                                                         // a real client to test with
import java.nio.charset.StandardCharsets;                                       // UTF-8 and ASCII
import java.util.*;                                                             // maps

public class TinyHttpServer {                                                   // HTTP/1.1 by hand
    static String readLine(InputStream in) throws IOException {                 // read up to CRLF, as ASCII
        StringBuilder sb = new StringBuilder(); int c;                          // the line so far
        while ((c = in.read()) != -1) { if (c == '\n') break; if (c != '\r') sb.append((char) c); } // stop at LF, drop CR
        return c == -1 && sb.length() == 0 ? null : sb.toString();              // null = connection closed
    }                                                                           // end readLine
    static void serve(Socket s) {                                               // one connection, possibly many requests
        try (s; InputStream in = new BufferedInputStream(s.getInputStream()); OutputStream out = s.getOutputStream()) { // closed at the end
            while (true) {                                                      // keep-alive loop
                String requestLine = readLine(in);                              // "GET /path HTTP/1.1"
                if (requestLine == null) return;                                // client closed the connection
                String[] rl = requestLine.split(" ");                           // method, target, version
                Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); // header names are case-insensitive
                for (String h; (h = readLine(in)) != null && !h.isEmpty(); ) { int i = h.indexOf(':'); if (i > 0) headers.put(h.substring(0, i).trim(), h.substring(i + 1).trim()); } // until the blank line
                int status; String body;                                        // what to answer
                if (rl.length != 3 || !rl[2].startsWith("HTTP/")) { status = 400; body = "bad request line"; } // garbage
                else {                                                          // a valid request
                    int len = Integer.parseInt(headers.getOrDefault("Content-Length", "0")); // how many body bytes follow
                    String reqBody = new String(in.readNBytes(len), StandardCharsets.UTF_8); // read EXACTLY that many
                    status = 200; body = rl[0] + " " + rl[1] + (len > 0 ? " body=" + reqBody : "") + " (headers: " + headers.size() + ")"; // echo what we understood
                }                                                               // end valid
                boolean close = status == 400 || "close".equalsIgnoreCase(headers.get("Connection")); // HTTP/1.1 keeps the connection unless told otherwise
                byte[] b = body.getBytes(StandardCharsets.UTF_8);               // response body bytes
                String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Bad Request") + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + b.length + "\r\n" + (close ? "Connection: close\r\n" : "") + "\r\n"; // status line + headers + blank line
                out.write(head.getBytes(StandardCharsets.US_ASCII)); out.write(b); out.flush(); // send
                if (close) return;                                              // end of conversation
            }                                                                   // next request on the same connection
        } catch (IOException e) { /* client went away */ }                      // nothing to do
    }                                                                           // end serve
    public static void main(String[] args) throws Exception {                   // entry point
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress()); // localhost, free port, backlog 50
        Thread acceptor = Thread.ofVirtual().start(() -> {                      // the accept loop
            while (!ss.isClosed()) { try { Socket s = ss.accept(); Thread.ofVirtual().start(() -> serve(s)); } catch (IOException e) { return; } } // one virtual thread per connection
        });                                                                     // end acceptor
        try {                                                                   // always close the server socket
            String base = "http://127.0.0.1:" + ss.getLocalPort();              // base URL
            HttpClient c = HttpClient.newHttpClient();                          // the JDK client
            System.out.println(c.send(HttpRequest.newBuilder(URI.create(base + "/hello?x=1")).build(), HttpResponse.BodyHandlers.ofString()).body()); // GET
            System.out.println(c.send(HttpRequest.newBuilder(URI.create(base + "/tasks")).POST(HttpRequest.BodyPublishers.ofString("{\"title\":\"Chai ☕\"}")).build(), HttpResponse.BodyHandlers.ofString()).body()); // POST with a UTF-8 body
            try (Socket s = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) { // raw: two requests, one connection
                s.getOutputStream().write(("GET /one HTTP/1.1\r\nHost: x\r\n\r\nGET /two HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII)); // pipelined
                String all = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8); // until the server closes
                System.out.println("keep-alive: " + (all.split("HTTP/1.1 200 OK", -1).length - 1) + " responses on one connection; bodies: " + all.replaceAll("(?s)HTTP/1.1.*?\r\n\r\n", "|")); // count and show
            }                                                                   // socket closed
            try (Socket s = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) { // a broken request
                s.getOutputStream().write("HELLO THERE\r\n\r\n".getBytes(StandardCharsets.US_ASCII)); // not HTTP
                System.out.println(new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8).split("\r\n")[0]); // status line only
            }                                                                   // socket closed
        } finally { ss.close(); acceptor.join(); }                              // stop accepting; the accept loop ends
    }                                                                           // end main
}                                                                               // end class
```

```text
GET /hello?x=1 (headers: 5)
POST /tasks body={"title":"Chai ☕"} (headers: 6)
keep-alive: 2 responses on one connection; bodies: |GET /one (headers: 1)|GET /two (headers: 2)
HTTP/1.1 400 Bad Request
```

**Threads decide throughput.** `HttpServer` without an executor runs every handler on its single dispatcher thread, so one slow request delays all the others. The program below sends 20 requests at once to a handler that sleeps 100 ms (standing in for a database call), with three executors. Timings vary between runs, so it prints comparisons. Measured on three runs on this machine: the default took 2,081–2,101 ms, a fixed pool of 4 threads 507 ms (5 rounds of 100 ms), and virtual threads 109–112 ms.

```java
import com.sun.net.httpserver.*;                                                // built-in server
import java.net.*;                                                              // addresses
import java.net.http.*;                                                         // client
import java.util.*;                                                             // lists
import java.util.concurrent.*;                                                  // executors, futures

public class ExecutorDemo {                                                     // how the server's threads change throughput
    static long run(Executor ex) throws Exception {                             // 20 concurrent slow requests, returns ms
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 100); // localhost only
        server.createContext("/slow", h -> { try { Thread.sleep(100); } catch (InterruptedException e) { } h.sendResponseHeaders(204, -1); h.close(); }); // 100 ms of "database"
        server.setExecutor(ex); server.start();                                 // null = the single dispatcher thread
        try {                                                                   // always stop
            HttpClient c = HttpClient.newHttpClient();                          // async-capable client
            URI u = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow"); // the URL
            long t0 = System.nanoTime();                                        // start the clock
            List<CompletableFuture<HttpResponse<Void>>> fs = new ArrayList<>();  // in-flight requests
            for (int i = 0; i < 20; i++) fs.add(c.sendAsync(HttpRequest.newBuilder(u).build(), HttpResponse.BodyHandlers.discarding())); // fire all 20
            for (CompletableFuture<HttpResponse<Void>> f : fs) if (f.get().statusCode() != 204) throw new IllegalStateException(); // wait for all
            return (System.nanoTime() - t0) / 1_000_000;                        // elapsed ms
        } finally { server.stop(0); if (ex instanceof ExecutorService es) es.shutdown(); } // free the port and threads
    }                                                                           // end run
    public static void main(String[] args) throws Exception {                   // compare three executors
        long single = run(null), pool4 = run(Executors.newFixedThreadPool(4)), virt = run(Executors.newVirtualThreadPerTaskExecutor()); // measure
        System.out.println("default executor takes at least 20 x 100 ms (serial): " + (single >= 1900)); // one at a time
        System.out.println("4 threads at least 3x faster than the default: " + (pool4 * 3 < single)); // about 5 rounds of 4
        System.out.println("virtual threads at least 2x faster than 4 threads: " + (virt * 2 < pool4)); // all 20 overlap
    }                                                                           // end main
}                                                                               // end class
```

```text
default executor takes at least 20 x 100 ms (serial): true
4 threads at least 3x faster than the default: true
virtual threads at least 2x faster than 4 threads: true
```

This is the same reason Spring Boot's embedded Tomcat has a pool of 200 threads by default, and why Spring Boot 3.2+ can switch to virtual threads with `spring.threads.virtual.enabled=true`: request handlers spend most of their time waiting on databases and other services.

## 14. HTTP/1.1, HTTP/2, HTTP/3 and TLS (explained, not run)
> **In one line:** HTTP/1.1 sends one request at a time per connection as text; HTTP/2 multiplexes many requests over one TLS connection as binary frames with compressed headers; HTTP/3 does the same over QUIC (UDP) to avoid TCP's head-of-line blocking; HTTPS wraps any of them in TLS for encryption and server identity.
>
> **Picture:** one checkout lane with a single queue (HTTP/1.1), one lane where the cashier interleaves many baskets (HTTP/2), and the same, but a dropped item doesn't stop the whole lane (HTTP/3).

| | HTTP/1.1 | HTTP/2 | HTTP/3 |
|---|---|---|---|
| Format | text | binary frames | binary frames |
| Requests per connection | one at a time (browsers open about 6 connections per host) | many streams at once | many streams at once |
| Header compression | none | HPACK | QPACK |
| Transport | TCP | TCP (TLS in practice) | QUIC over UDP, TLS 1.3 built in |
| A lost packet | delays that connection | delays **all** streams (TCP head-of-line blocking) | delays only its own stream |

**TLS in one paragraph.**
1. The client says hello and lists its ciphers.
2. The server answers with its certificate (its public key, signed by a certificate authority the client trusts).
3. Both derive shared session keys (ECDHE), and from then on everything, including the path, headers and cookies, is encrypted.

Only the server's hostname is visible to an eavesdropper (in SNI, unless ECH is used). In production, TLS usually terminates at a load balancer or reverse proxy (nginx, an AWS ALB), which forwards plain HTTP to your app and adds `X-Forwarded-For` / `X-Forwarded-Proto`. Your app must trust those headers only from the proxy.

Java's `HttpClient` speaks HTTP/2 when the server offers it (`HttpClient.Version.HTTP_2` is the default preference), and fell back to HTTP/1.1 against the local test servers above.

## 15. Common mistakes
> **In one line:** most HTTP bugs are a wrong method or status, a missing header, bytes counted as characters, or security assumptions about cookies, tokens and CORS.
>
> **Picture:** the classic wrong turns on a well-known road: each one has a signpost, if you know to look.

1. **`200 OK` with `{"error":…}` in the body:** clients, monitoring and retries all go by the status code. Use 4xx or 5xx.
2. **GET that changes data** (`GET /tasks/7/delete`): crawlers, link previews and browser prefetching will trigger it. Use DELETE or POST.
3. **401 vs 403 swapped:** 401 means "authenticate first" (with `WWW-Authenticate`), 403 means "you're known and not allowed".
4. **405 without an `Allow` header**, or 404 for a known URL with the wrong verb.
5. **`Content-Length` from `String.length()`:** it must be the UTF-8 byte count (section 8).
6. **Comparing header names case-sensitively:** `content-type` and `Content-Type` are the same header (section 4).
7. **Retrying POST blindly** after a timeout, which creates duplicates. Use an `Idempotency-Key`, or make the operation a PUT to a client-chosen id.
8. **Tokens in `localStorage`** (any XSS can read them), or long-lived JWTs with no way to revoke them.
9. **Session cookies without `HttpOnly`, `Secure` and `SameSite`.**
10. **Thinking CORS protects the API:** only browsers enforce it (section 12). Authenticate every request.
11. **`Access-Control-Allow-Origin: *` with credentials:** browsers reject it. Use an allow-list.
12. **Leaking stack traces or SQL errors in 500 responses.**
13. **Unbounded list endpoints:** always page, with a maximum `limit`.
14. **No `Cache-Control` on personal data:** a shared proxy or CDN may cache someone's account page. Send `private, no-store`.
15. **The default single-threaded `HttpServer` executor in anything real:** one slow request blocks all others (section 13).

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** before shipping an endpoint, walk through method, status, headers, body, auth, errors, limits and retries.
>
> **Picture:** a pilot's pre-flight checklist: boring, quick, and it catches the one thing you forgot.

- [ ] **Method:** GET is safe; PUT/DELETE are idempotent; POST is only for create or actions; HEAD and OPTIONS work, or answer 405 with `Allow`.
- [ ] **Status:** 201 + `Location` on create; 204 means no body; 400/422 for bad input; 401 vs 403 correct; 404 vs 405 correct; 409 for conflicts; 412/428 for preconditions; 429 + `Retry-After`; never 200 for errors.
- [ ] **Headers:** `Content-Type` (with charset) on every body; `Content-Length` in bytes; `Cache-Control` set deliberately; `Vary` when the response depends on `Accept`/`Origin`; `ETag` where updates can race.
- [ ] **Body:** consistent field naming, ISO-8601 times, money in minor units, ids as strings if they may grow, no internal details.
- [ ] **Errors:** one shape (problem+json), all validation errors listed, a generic 500 message, details in the logs with a request id.
- [ ] **Input:** an unknown `Content-Type` → 415, an unsupported `Accept` → 406, a malformed body → 400, size limits, unknown query parameters handled.
- [ ] **Auth:** credentials on every request; cookies are `HttpOnly; Secure; SameSite`; JWT signature, `exp`, `aud`/`iss` checked; short token lifetimes; logout revokes.
- [ ] **Browsers:** a CORS allow-list, CSRF protection for cookie auth, no secrets in URLs (they end up in logs and history).
- [ ] **Limits:** paging with a max `limit`, rate limiting, timeouts on every outgoing call.
- [ ] **Retries:** idempotent methods or idempotency keys, so a retried request never doubles an effect.
- [ ] **Concurrency:** the server's executor sized or virtual; handlers don't hold locks or transactions during slow calls.

## 17. Interview questions with answers
> **In one line:** these come up in almost every backend interview; answer each in two or three sentences.
>
> **Picture:** the standard set of questions at a driving test, asked in a different order each time.

1. **What happens when you type a URL and press Enter?** URL parsing, DNS lookup, TCP handshake, TLS handshake (certificate check, key exchange), then the HTTP request and response, connection reuse, and for a browser, parsing HTML and fetching more resources. Mention caching (DNS, HTTP cache, CDN) and where the latency usually goes (the server handler and database).
2. **PUT vs POST vs PATCH?** POST creates under a collection (the server picks the id) or triggers an action, and isn't idempotent. PUT replaces the whole resource at a known URL and is idempotent. PATCH changes part of a resource (JSON Merge Patch or JSON Patch) and isn't guaranteed idempotent.
3. **What do "safe" and "idempotent" mean? Is DELETE idempotent if the second call returns 404?** Safe means no state change; idempotent means repeating it gives the same state. DELETE is idempotent: the state after two deletes equals the state after one, even though the responses differ.
4. **401 vs 403?** 401: not authenticated (missing or invalid credentials), with a `WWW-Authenticate` challenge. 403: authenticated but not permitted.
5. **When would you return 201, 202 and 204?** 201 when something was created (with `Location`), 202 when work was accepted for later processing (with a status URL), 204 for success without a body (DELETE, or a PUT with nothing to return).
6. **What is an ETag used for?** Cache revalidation (`If-None-Match` → 304, saving bandwidth) and optimistic concurrency (`If-Match` → 412 when someone else changed the resource), which prevents lost updates.
7. **Cookies vs JWT bearer tokens?** Cookies are sent automatically by browsers and usually point at a server session: easy revocation, CSRF risk, `HttpOnly` protects them from XSS. Bearer JWTs are sent explicitly, are stateless and verifiable by any service, have no CSRF risk, are hard to revoke and must be stored carefully. Typical pairing: a short access token plus a refresh token in an `HttpOnly` cookie.
8. **Is a JWT encrypted?** No, a signed JWT (JWS) is only base64url-encoded, so anyone can read the claims. The signature prevents tampering. Use JWE if the content must be secret, and never put passwords or personal data in it.
9. **How do you revoke a JWT?** Short expiry plus refresh tokens that you can revoke server-side, a deny-list of token ids (`jti`) until they expire, or rotating signing keys (which logs everyone out). Every option reintroduces some state.
10. **What is CORS, and does it protect my API?** A browser mechanism that lets a page from one origin read responses from another origin only if the server allows it (with a preflight for non-simple requests). It doesn't protect the API from non-browser clients; authentication does.
11. **What is CSRF and how do you prevent it?** A malicious site makes the victim's browser send a request with their cookies. Prevent it with `SameSite=Lax/Strict` cookies, CSRF tokens (synchronizer or double-submit), checking `Origin`, and not using GET for changes. Bearer tokens in headers aren't vulnerable.
12. **How would you version a REST API?** URL versioning (`/v1/…`, the simplest and most visible) or media-type/header versioning. Make additive changes without a new version, never repurpose fields, and deprecate with notice (a `Sunset` header).
13. **How do you design pagination?** A cursor or keyset (`?limit=20&cursor=…` encoding the last sort key) for large or changing data; offset/limit only for small, stable data. Cap `limit`, return `nextCursor`, and keep the ordering deterministic with a unique tie-breaker.
14. **What makes an API "RESTful"?** Resources identified by URLs, a uniform interface (standard methods and status codes), stateless requests, cacheable responses, a layered system, and (ideally) hypermedia. Most real APIs are Richardson level 2.
15. **HTTP/1.1 vs HTTP/2 vs HTTP/3?** Text and one request at a time per connection; binary multiplexed streams with header compression over one TCP connection; the same over QUIC/UDP without TCP head-of-line blocking.
16. **What does `Content-Length` count, and what if it's wrong?** Bytes of the body. Too small truncates the body, and the leftover bytes corrupt the next response on a keep-alive connection. Too large makes the client wait for bytes that never come. Chunked transfer encoding is used when the length isn't known.

## 18. Scenario-based questions
> **In one line:** real situations where the right answer depends on HTTP details.
>
> **Picture:** the support tickets that land on a backend developer's desk in the first month.

1. **Mobile users report duplicate orders when the network is bad.** The app retries POST `/orders` on timeout. Add a client-generated `Idempotency-Key` header, store it with a unique constraint along with the response, and on a repeat return the stored response instead of creating a new order.
2. **After a deploy, the browser app shows "CORS error" but Postman works.** The API stopped returning `Access-Control-Allow-Origin` for the app's origin, or the preflight `OPTIONS` now hits an auth filter and gets 401. Allow OPTIONS without auth and return the CORS headers from an allow-list.
3. **Two support agents edit the same customer, and one's changes vanish.** That's a lost update. Return an `ETag` (version) on GET, require `If-Match` on PUT/PATCH, answer 412 when it's stale (428 when it's missing), and have the UI reload and merge.
4. **Security review: "JWT stored in localStorage, valid for 30 days".** XSS could steal a month-long credential. Move to a short-lived access token (about 10 minutes) kept in memory, plus a rotating refresh token in an `HttpOnly; Secure; SameSite=Strict` cookie, with revocation on logout and password change.
5. **The `/reports` endpoint sometimes times out behind the load balancer.** The report takes 90 s and the load balancer times out at 60 s, returning 504. Make it asynchronous: `POST /reports` → 202 with `Location: /reports/42`; the client polls `GET /reports/42` until it's done, or gets a webhook.
6. **A CDN served one user's account page to another user.** The response lacked `Cache-Control: private, no-store` and the CDN cached it as public. Mark personal responses private/no-store, add `Vary: Cookie` or `Authorization` where needed, and purge the CDN.
7. **After the API moved to a new domain with a 301, mobile clients' POST `/orders` calls started creating nothing.** Clients followed the 301 with a GET, as RFC 9110 allows. Use 308 for permanent moves of non-GET endpoints (307 for temporary ones), and update the clients.
8. **A security scanner flags "request smuggling" on the old proxy.** The proxy and the backend disagree about where a request ends when it carries both `Content-Length` and `Transfer-Encoding`. Reject such requests at the edge, normalise at one layer, and keep proxy and server patched.
9. **A health-check tool reports "body missing" for `HEAD /orders/7`.** HEAD responses never have a body, even with a `Content-Length`. The tool is wrong; use GET for content checks.
10. **The first API call from a phone in Europe takes 600 ms, later ones 150 ms.** The first call pays TCP and TLS handshakes over a long round trip. Reuse connections, enable TLS 1.3 and session resumption, and serve from a region closer to the users.
11. **A Java client sends `Content-Type` but a Node proxy logs `content-type`, and a homemade filter that matches the exact case breaks.** Header names are case-insensitive, and HTTP/2 lowercases them. Compare names case-insensitively.
12. **Retries of `PATCH /cart` on timeouts sometimes add an item twice.** PATCH isn't idempotent. Make the operation idempotent (set quantity to N instead of "add 1") or require an `Idempotency-Key`.

## 19. Practice tasks
> **In one line:** the practice set turns this day into ten small, verified Java exercises; these extra tasks stretch further.
>
> **Picture:** the exercises at the end of a textbook chapter: first the numbered ones with answers, then a few open projects.

The [Day 6 practice set](day-06-practice-problems.md) has 10 problems with tested solutions: parsing a raw request, decoding query strings, cookies, byte lengths, path templates, `Accept` negotiation, JWTs, conditional GET, Basic auth and a 429 rate limiter.

Open-ended extensions:
1. Extend section 13's `TinyHttpServer` to send chunked responses (`Transfer-Encoding: chunked`) and read chunked request bodies.
2. Add `If-Modified-Since` / `Last-Modified` support to section 7's demo, next to the ETag.
3. Write a client that retries GET and PUT on 503 with exponential backoff and jitter, honours `Retry-After`, and never retries POST without an idempotency key.
4. Use `curl -v` against a public API (on your own machine) and label every line of the output with what you learned today.

## 20. Quick revision
> **In one line:** a request is method + target + headers + body, a response is status + headers + body; choose methods by safety and idempotency, statuses by who's at fault, and cookies or tokens by who sends them and how you revoke them.
>
> **Picture:** the counter at a restaurant: what you order, how you order, what you get back, and how they remember you.

- **Message format:** request line / status line, `Name: value` headers (case-insensitive), a blank line, then the body (`Content-Length` counts bytes).
- **Methods:**
  - GET, HEAD and OPTIONS are safe; PUT and DELETE are idempotent too.
  - POST and PATCH aren't idempotent, so use an `Idempotency-Key` for retries.
  - POST → 201 + `Location`; DELETE → 204.
- **Status codes:** 2xx OK, 3xx go elsewhere (HttpClient doesn't follow by default), 4xx the client's fault (400, 401 vs 403, 404, 405 + `Allow`, 409, 412, 415, 422, 429), 5xx the server's fault (a generic 500 and logs; 502/503/504 from proxies).
- **Headers:** `Content-Type`, `Accept` (406), `Cache-Control`, `ETag` with `If-None-Match` (304) and `If-Match` (412), `Location`, `Retry-After`, `Vary`.
- **Cookies:** a session id with `HttpOnly; Secure; SameSite`; the server stores the session; logout is instant; CSRF needs `SameSite` or tokens.
- **Tokens:** `Authorization: Bearer`. A JWT is `header.payload.signature`, readable by anyone, signed (HS256 or RS256), and checked for signature, `exp`, `iss` and `aud`. Revoking needs short lifetimes and refresh tokens.
- **REST:** plural nouns, methods as verbs, query parameters for filters, sorting and paging, problem+json errors, versioning, never 200 for errors.
- **CORS:** browser-only, with an `OPTIONS` preflight and an origin allow-list; it isn't authentication.
- **Inside:** accept, read lines up to the blank line, read exactly `Content-Length` bytes, respond, keep the connection alive. Throughput depends on threads (measured here: 2.1 s serial vs 0.11 s with virtual threads, for 20 slow requests).

---

**Next:** [Day 6 practice problems](day-06-practice-problems.md), then [Day 7: a mini REST API in plain Java](day-07-mini-rest-api.md).

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 6's HTTP facts matched RFC 9110 (semantics), RFC 9112 (HTTP/1.1), RFC 9113 (HTTP/2) and RFC 9114 (HTTP/3); the audit adds the corners from those RFCs and a model of how many round trips a first request costs.
>
> **Picture:** phoning a new office: the switchboard picks up (TCP), you both agree on a secret language (TLS), and only then can you ask your question (HTTP).

**More corners (from the RFCs):**
- **Safe vs idempotent (RFC 9110 §9.2):** safe = GET, HEAD, OPTIONS, TRACE; idempotent = those plus PUT and DELETE. POST and PATCH are neither, which is why clients may retry a GET on a dropped connection but not a POST.
- **Redirects and methods (§15.4):** for 301 and 302, user agents may change POST to GET (browsers do); 303 always means "GET the new URL"; 307 and 308 must keep the method and body.
- **`Host` is mandatory in HTTP/1.1 (RFC 9112 §3.2):** a request without it, or with two, must get `400 Bad Request`.
- **Both `Content-Length` and `Transfer-Encoding: chunked`** in one message is a request-smuggling smell; RFC 9112 §6.1 lets a server reject it or process it by `Transfer-Encoding` alone, and either way the server must close the connection after responding.
- **No body:** `204 No Content`, `304 Not Modified`, 1xx responses and any response to `HEAD` never carry a body, whatever `Content-Length` says.
- **Header names are case-insensitive (§5.1)**, but HTTP/2 and HTTP/3 require them in lowercase on the wire, so `Content-Type` arrives as `content-type`.
- **Persistent connections:** HTTP/1.1 keeps the connection open by default; `Connection: close` ends it after the response. HTTP/2 multiplexes many streams over one connection, so one slow response no longer blocks the others at the HTTP layer (TCP loss still stalls all of them; HTTP/3 over QUIC fixes that).

**Internals, run on JDK 21:** round trips before the first response byte on a new connection, for a 50 ms round trip (Chennai to Mumbai and back is roughly 20–30 ms; to Europe more like 150 ms). DNS is left out because it is usually cached.

```java
public class FirstByte {                                                        // round trips until the first response byte
    public static void main(String[] args) {                                    // entry point
        int rtt = 50;                                                           // milliseconds per round trip
        String[][] stacks = {                                                   // name, handshake round trips, request round trip
            {"HTTP/1.1 over TCP, no TLS", "1", "1"},                            // SYN/SYN-ACK, then GET
            {"HTTPS, TLS 1.2", "3", "1"},                                       // TCP 1 + TLS 1.2 full handshake 2
            {"HTTPS, TLS 1.3", "2", "1"},                                       // TCP 1 + TLS 1.3 handshake 1
            {"HTTP/3 (QUIC, TLS 1.3 built in)", "1", "1"},                      // transport and crypto in one round trip
            {"HTTP/3 with 0-RTT resumption", "0", "1"}};                        // request rides on the first flight (replay-safe requests only)
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Stack | Handshake RTTs | Request RTT | Time to first byte |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        for (String[] s : stacks) {                                             // each protocol stack
            int hs = Integer.parseInt(s[1]), rq = Integer.parseInt(s[2]);       // parse
            System.out.println("| " + s[0] + " | " + hs + " | " + rq + " | " + (hs + rq) * rtt + " ms |"); // one row
        }
        System.out.println("reused keep-alive connection: " + rtt + " ms");     // no handshake at all
    }
}
```

```text
== DR1
| Stack | Handshake RTTs | Request RTT | Time to first byte |
|---|---|---|---|
| HTTP/1.1 over TCP, no TLS | 1 | 1 | 100 ms |
| HTTPS, TLS 1.2 | 3 | 1 | 200 ms |
| HTTPS, TLS 1.3 | 2 | 1 | 150 ms |
| HTTP/3 (QUIC, TLS 1.3 built in) | 1 | 1 | 100 ms |
| HTTP/3 with 0-RTT resumption | 0 | 1 | 50 ms |
reused keep-alive connection: 50 ms
```

**Dry run 4: time to first byte, new connection, 50 ms RTT** (copied from the output above)

| Stack | Handshake RTTs | Request RTT | Time to first byte |
|---|---|---|---|
| HTTP/1.1 over TCP, no TLS | 1 | 1 | 100 ms |
| HTTPS, TLS 1.2 | 3 | 1 | 200 ms |
| HTTPS, TLS 1.3 | 2 | 1 | 150 ms |
| HTTP/3 (QUIC, TLS 1.3 built in) | 1 | 1 | 100 ms |
| HTTP/3 with 0-RTT resumption | 0 | 1 | 50 ms |

Reading it: on a fresh HTTPS connection with TLS 1.2, three quarters of the wait is handshakes. That's why connection reuse (keep-alive, HTTP client pools, HTTP/2's single connection) matters more than shaving a millisecond off a handler, and why TLS 1.3 and HTTP/3 were designed around fewer round trips. 0-RTT data can be replayed by an attacker, so servers accept it only for safe requests.

**Dry run 5: what a client does with each redirect after a POST**

| Status | Meaning | Next request method | Body re-sent? |
|---|---|---|---|
| 301 Moved Permanently | new permanent URL | GET in browsers (allowed by RFC 9110) | no |
| 302 Found | temporary URL | GET in browsers | no |
| 303 See Other | "look over there" | GET | no |
| 307 Temporary Redirect | temporary URL | POST | yes |
| 308 Permanent Redirect | new permanent URL | POST | yes |
