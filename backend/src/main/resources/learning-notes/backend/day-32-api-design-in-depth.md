# Backend Day 32: API design in depth (resources, methods and status codes, offset vs keyset pagination measured on 100,000 rows while data changes, signed opaque cursors, idempotency keys tested over real HTTP with a timeout and a retry, ETags and conditional requests tested over real HTTP: lost updates, 412, 428 and 304, error bodies as problem details, versioning and evolving an API without breaking clients, Spring support as I know it)

**Goal:**
- Design HTTP APIs that stay correct when **networks fail, clients retry, data changes while someone pages through it, and two people edit the same thing**.
- Know the four tools that handle those cases: **keyset pagination with opaque cursors**, **idempotency keys**, **ETags with conditional requests**, and a **stable error format**; plus how to change an API without breaking existing clients.
- Be able to answer the usual interview questions: "Which methods are idempotent?", "Offset or cursor?", "How do you stop double payments?", "How do you prevent lost updates?", "How do you version an API?".

**How this was verified, honestly:**
- **No Spring, no database and no API gateway are used on this machine; nothing was installed.** Spring's support is described from memory, as I know it, and marked "not run". Statements about the HTTP standards (RFC 9110 for methods and conditional requests, RFC 9457 for problem details) are from memory, not re-read online today.
- What *was* run with JDK 21 (21.0.13.1) on 6 Dec 2026, with real outputs pasted: offset vs keyset paging over 100,000 rows in a sorted map with a counter of rows stepped over, while posts are added or deleted between pages; signed cursor tokens (HMAC-SHA256) being edited, reused and expired; and **two real HTTP servers** on `127.0.0.1` (the JDK's built-in `HttpServer`) called by the JDK's `HttpClient`: a payments endpoint with a slow first reply, a client timeout and a retry; and a document endpoint with ETags.
- The HTTP demos depend on timing (a 400 ms slow reply against a 150 ms client timeout, a second click 50 ms after the first). The margins are wide and the output was identical in every run while writing this, but on a very overloaded machine a timing-based demo could print something different.
- Builds on [Day 6](day-06-how-the-web-works.md) (HTTP), [Day 7](day-07-mini-rest-api.md) (a small REST API), [Day 13](day-13-validation-and-errors.md) (validation and errors) and [Day 4](day-04-transactions-and-isolation.md) (lost updates).

---

## 1. Simple explanation
> **In one line:** a good API gives the same answer however many times a request arrives, never loses someone's change, and lets clients page through moving data without gaps.
>
> **Picture:** a careful post office: if you hand in the same registered letter twice because you weren't sure, it's sent once; if two people try to change the same address card, the second is told "this card changed, look again"; and the queue numbers don't shift when someone leaves.

- **Networks fail in the middle.** A client that times out doesn't know whether the server did the work. Retrying must be safe: **idempotency**.
- **People edit at the same time.** Without a check, the last write silently wins: a **lost update**. ETags and `If-Match` turn that into a clear "412, read again".
- **Data moves while you page.** "Page 3" by offset shifts when rows are added or deleted: duplicates and gaps. **Keyset** paging ("after this id") doesn't.
- **APIs live for years.** Clients you don't control must keep working: add, don't change; version when you must.

## 2. Key definitions
> **In one line:** the words of API design interviews.
>
> **Picture:** labels on the post office counters.

| Term | Meaning |
|---|---|
| Resource | a thing with an address: `/orders/42` |
| Safe method | doesn't change anything on the server: `GET`, `HEAD`, `OPTIONS` |
| Idempotent method | doing it twice has the same effect as once: `GET`, `PUT`, `DELETE` (and the safe ones); `POST` and `PATCH` are not by default |
| Idempotency key | a client-chosen id sent with a `POST` (`Idempotency-Key: k-100`) so the server can recognise a retry |
| Offset pagination | `?limit=100&offset=200` |
| Keyset / cursor pagination | `?limit=100&after=<last key>`, usually as an **opaque cursor** (`?cursor=...`) |
| ETag | a version tag of a resource's current state, sent in a response header |
| `If-None-Match` | "send it only if it changed" → `304 Not Modified` if not |
| `If-Match` | "change it only if it's still this version" → `412 Precondition Failed` if not |
| `428 Precondition Required` | the server insists on `If-Match` |
| Lost update | two read-modify-write cycles overlap and one change disappears |
| Problem details | a standard JSON error body (`type`, `title`, `status`, `detail`, `instance`), media type `application/problem+json` |
| Breaking change | a change that makes an existing client fail (removing or renaming a field, changing a type or meaning) |
| Tolerant reader | a client that ignores fields it doesn't know |

## 3. Resources, methods and status codes
> **In one line:** nouns in URLs, verbs as methods, and status codes that tell the client what to do next.
>
> **Picture:** the post office's signs: which counter for what, and what each coloured slip means.

| Method | Use | Safe | Idempotent | Typical success |
|---|---|---|---|---|
| `GET /orders/42` | read | yes | yes | 200 (304 if unchanged) |
| `POST /orders` | create, or run an action | no | **no** (make it so with a key, §5) | 201 + `Location`, or 202 for async work |
| `PUT /orders/42` | replace the whole resource | no | yes | 200 / 204 |
| `PATCH /orders/42` | change part of it | no | not by default | 200 / 204 |
| `DELETE /orders/42` | remove | no | yes (the second one may return 404, but the state is the same) | 204 |

| Code | Meaning | What the client should do |
|---|---|---|
| 400 | malformed request | fix the request |
| 401 / 403 | not authenticated / not allowed | log in / give up |
| 404 | no such resource | stop |
| 409 | conflicts with the current state (e.g. a request with this key is in progress) | wait and retry, or resolve |
| 412 | `If-Match` failed: the resource changed | read again, merge, retry |
| 422 | well-formed but invalid (validation, a reused key with a new body) | fix the data |
| 428 | `If-Match` required | read first, then send it |
| 429 | rate limited | wait `Retry-After` |
| 500 / 503 | server error / unavailable | retry later with backoff (only safe or idempotent requests) |

- **Actions that aren't CRUD** (`cancel`, `refund`): `POST /orders/42/cancel`, or model a resource (`POST /refunds`). Both are common; be consistent.
- **Long work:** return `202 Accepted` with a status URL (`/jobs/7`) the client polls, or a webhook.

## 4. Pagination: offset vs keyset, and cursors
> **In one line:** offset paging reads more rows on every page and shifts when data changes; keyset paging seeks straight to "after the last one I saw".
>
> **Picture:** reading a long list of names: offset is "skip the first 300 names" (you still count past them, and if someone is added at the top you see one name twice); keyset is "start after Kumar".

```java
import java.util.*;

// Offset vs keyset (cursor) pagination over a newest-first feed, with a counter of rows the "database" has to step over.
public class Pagination {
    static long touched;
    static TreeMap<Long, String> rows = new TreeMap<>(Comparator.reverseOrder());          // id -> data, newest (biggest id) first, like an index on id
    static List<Long> offsetPage(int offset, int limit) {                                  // SELECT ... ORDER BY id DESC LIMIT limit OFFSET offset
        List<Long> out = new ArrayList<>(); int i = 0;
        for (Long id : rows.keySet()) { touched++; if (i++ < offset) continue; out.add(id); if (out.size() == limit) break; }   // the skipped rows are still read
        return out;
    }
    static List<Long> keysetPage(Long after, int limit) {                                  // SELECT ... WHERE id < :after ORDER BY id DESC LIMIT limit
        List<Long> out = new ArrayList<>();
        for (Long id : (after == null ? rows : rows.tailMap(after, false)).keySet()) { touched++; out.add(id); if (out.size() == limit) break; }   // seek, then read only the page
        return out;
    }
    static void fill(int n) { rows.clear(); for (long id = 1; id <= n; id++) rows.put(id, "post " + id); }

    public static void main(String[] a) {
        int n = 100_000, limit = 100;
        fill(n); touched = 0; int pages = 0;
        for (int off = 0; ; off += limit) { List<Long> p = offsetPage(off, limit); if (p.isEmpty()) break; pages++; }
        long offTouched = touched;
        touched = 0; Long after = null;
        while (true) { List<Long> p = keysetPage(after, limit); if (p.isEmpty()) break; after = p.get(p.size() - 1); }
        System.out.printf("reading all %,d rows, %d per page (%,d pages), nothing changing:%n", n, limit, pages);
        System.out.printf("  offset : %,d rows stepped over in total (page k reads k x %d rows)%n", offTouched, limit);
        System.out.printf("  keyset : %,d rows read in total (each page reads only its own rows)%n", touched);
        System.out.printf("  last page alone: offset reads %,d rows, keyset reads %d%n", n, limit);

        for (String churn : new String[]{"insert", "delete"}) for (String mode : new String[]{"offset", "keyset"}) {
            fill(n); Random r = new Random(32); long nextId = n + 1;
            Set<Long> atStart = new HashSet<>(rows.keySet()); Map<Long, Integer> seen = new HashMap<>(); Set<Long> deleted = new HashSet<>(); List<Long> shown = new ArrayList<>();
            int off = 0; after = null;
            while (true) {
                List<Long> p = mode.equals("offset") ? offsetPage(off, limit) : keysetPage(after, limit);
                if (p.isEmpty()) break;
                for (Long id : p) { seen.merge(id, 1, Integer::sum); shown.add(id); }
                off += limit; after = p.get(p.size() - 1);
                if (churn.equals("insert")) for (int k = 0; k < 3; k++) { rows.put(nextId, "post " + nextId); nextId++; }   // new posts arrive at the top while the user scrolls
                else for (int k = 0; k < 2; k++) { Long victim = shown.get(r.nextInt(shown.size())); if (rows.remove(victim) != null) deleted.add(victim); }   // posts the user already saw get deleted
            }
            long dups = seen.values().stream().filter(c -> c > 1).count();
            long missed = atStart.stream().filter(id -> !deleted.contains(id) && !seen.containsKey(id)).count();
            System.out.printf("%s paging while %s between pages:%n", mode, churn.equals("insert") ? "3 new posts are added at the top" : "2 already-shown posts are deleted");
            System.out.printf("  shown twice: %,d posts; never shown (but never deleted): %,d posts%n", dups, missed);
        }
    }
}
```

Real output (JDK 21):

```text
reading all 100,000 rows, 100 per page (1,000 pages), nothing changing:
  offset : 50,150,000 rows stepped over in total (page k reads k x 100 rows)
  keyset : 100,000 rows read in total (each page reads only its own rows)
  last page alone: offset reads 100,000 rows, keyset reads 100
offset paging while 3 new posts are added at the top between pages:
  shown twice: 3,090 posts; never shown (but never deleted): 0 posts
keyset paging while 3 new posts are added at the top between pages:
  shown twice: 0 posts; never shown (but never deleted): 0 posts
offset paging while 2 already-shown posts are deleted between pages:
  shown twice: 0 posts; never shown (but never deleted): 1,910 posts
keyset paging while 2 already-shown posts are deleted between pages:
  shown twice: 0 posts; never shown (but never deleted): 0 posts
```

What it shows:
- **Cost:** to read all 100,000 rows in pages of 100, offset paging stepped over **50,150,000** rows (page k skips k × 100 rows first), keyset only **100,000**. The last page alone: 100,000 rows vs 100. In a database, `OFFSET` really reads and throws away the skipped rows; a keyset query (`WHERE id < :last ORDER BY id DESC LIMIT 100`) seeks in the index.
- **Correctness while data changes:** with 3 new posts added at the top between pages, offset paging showed **3,090 posts twice**; with 2 already-shown posts deleted between pages, it **never showed 1,910 posts** that still existed. Keyset paging showed **0 duplicates and 0 gaps** in both cases.
- **Keyset needs a unique, ordered key.** Sorting by `created_at`? Use `(created_at, id)` as the key: `WHERE (created_at, id) < (:t, :id)`, with an index on both, so ties don't cause skips.
- **What keyset gives up:** "jump to page 57" and an exact total count. Most feeds and APIs don't need them (show "next" and maybe an approximate count).

**Opaque cursors.** Don't expose `after=98231&sort=...` for clients to build; give them a **token** and accept it back. A signed token lets you change its contents later and stops clients from editing it:

```java
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Opaque page tokens: the last key, the sort and an expiry, signed with HMAC-SHA256 so clients can't forge or edit them.
public class Cursors {
    static final byte[] SECRET = "server-side-secret-not-a-real-one".getBytes(StandardCharsets.UTF_8);
    static String hmac(String s) {
        try { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(SECRET, "HmacSHA256"));
              return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(m.doFinal(s.getBytes(StandardCharsets.UTF_8)), 16)); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
    static String encode(long lastId, String sort, long expiresAt) {
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(("after=" + lastId + ";sort=" + sort + ";exp=" + expiresAt).getBytes(StandardCharsets.UTF_8));
        return payload + "." + hmac(payload);
    }
    static String decode(String token, String sort, long now) {
        String[] p = token.split("\\.");
        if (p.length != 2) return "400 malformed token";
        if (!java.security.MessageDigest.isEqual(hmac(p[0]).getBytes(StandardCharsets.UTF_8), p[1].getBytes(StandardCharsets.UTF_8))) return "400 bad signature";   // constant-time compare
        Map<String, String> f = new TreeMap<>();
        for (String kv : new String(Base64.getUrlDecoder().decode(p[0]), StandardCharsets.UTF_8).split(";")) { String[] x = kv.split("="); f.put(x[0], x[1]); }
        if (!f.get("sort").equals(sort)) return "400 token was made for sort=" + f.get("sort");
        if (now > Long.parseLong(f.get("exp"))) return "400 token expired";
        return "ok, continue after id " + f.get("after");
    }

    public static void main(String[] a) {
        long now = 1_800_000_000L;                                                            // a fixed clock (seconds) so the output never changes
        String t = encode(98_231, "created_desc", now + 3_600);
        System.out.println("token for 'after id 98231, newest first, valid 1 hour': " + t + " (" + t.length() + " chars)");
        System.out.println("decoded by the server            : " + decode(t, "created_desc", now));
        String payload = t.split("\\.")[0];
        String decodedText = new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8);
        System.out.println("what a curious client can read   : " + decodedText + "  (opaque is not secret: don't put private data in it)");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(decodedText.replace("98231", "5").getBytes(StandardCharsets.UTF_8));
        System.out.println("client edits after=5, keeps sig   : " + decode(forgedPayload + "." + t.split("\\.")[1], "created_desc", now));
        System.out.println("same token with sort=price_asc    : " + decode(t, "price_asc", now));
        System.out.println("same token two hours later        : " + decode(t, "created_desc", now + 7_200));
        System.out.println("garbage                           : " + decode("hello", "created_desc", now));
        String unsigned = Base64.getUrlEncoder().withoutPadding().encodeToString("after=5;sort=created_desc".getBytes(StandardCharsets.UTF_8));
        System.out.println("without a signature, anyone can make: " + unsigned + " -> the server would trust after=5");
    }
}
```

Real output (JDK 21):

```text
token for 'after id 98231, newest first, valid 1 hour': YWZ0ZXI9OTgyMzE7c29ydD1jcmVhdGVkX2Rlc2M7ZXhwPTE4MDAwMDM2MDA.ofDepT3KfJLfQ1iQuBcdAw (82 chars)
decoded by the server            : ok, continue after id 98231
what a curious client can read   : after=98231;sort=created_desc;exp=1800003600  (opaque is not secret: don't put private data in it)
client edits after=5, keeps sig   : 400 bad signature
same token with sort=price_asc    : 400 token was made for sort=created_desc
same token two hours later        : 400 token expired
garbage                           : 400 malformed token
without a signature, anyone can make: YWZ0ZXI9NTtzb3J0PWNyZWF0ZWRfZGVzYw -> the server would trust after=5
```

- The token is base64 of `after=...;sort=...;exp=...` plus an **HMAC** signature. Editing `after` fails (**bad signature**); using it with another sort fails; an old token **expires**.
- **Opaque is not secret:** anyone can base64-decode the payload. Don't put private data in it (or encrypt it).
- The signature is compared with `MessageDigest.isEqual`, a constant-time comparison, so response timing doesn't leak how many characters matched.

## 5. Idempotency keys: safe retries for POST
> **In one line:** the client sends a unique key with each logical request; the server stores the first result under that key and returns it for every retry.
>
> **Picture:** a receipt number on a money order: if you hand in the same receipt twice, the clerk shows you the first stamp instead of sending money again.

```java
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

// A real HTTP server for POST /payments, a client with a timeout that retries, and Idempotency-Key handling.
public class Idempotency {
    record Saved(String bodyHash, int status, String body) {}
    static final Map<String, Object> keys = new ConcurrentHashMap<>();                        // key -> "IN_PROGRESS" or Saved
    static final AtomicInteger charges = new AtomicInteger();
    static volatile int slowMs = 0;

    static void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String key = ex.getRequestHeaders().getFirst("Idempotency-Key"); String hash = sha(body);
        if (key != null) {
            Object prev = keys.putIfAbsent(key, "IN_PROGRESS");                               // atomic: only one request owns a new key
            if (prev instanceof Saved s) {
                if (!s.bodyHash().equals(hash)) { send(ex, 422, problem("key-reused", "This Idempotency-Key was used with a different request body"), "application/problem+json"); return; }
                ex.getResponseHeaders().add("Idempotent-Replayed", "true"); send(ex, s.status(), s.body(), "application/json"); return;
            }
            if (prev != null) { send(ex, 409, problem("in-progress", "A request with this Idempotency-Key is still being processed"), "application/problem+json"); return; }
        }
        int n = charges.incrementAndGet();                                                    // the card is charged here
        sleep(slowMs);                                                                        // a slow provider: the reply is late
        String resp = "{\"paymentId\":\"pay_" + n + "\",\"status\":\"charged\"}";
        if (key != null) keys.put(key, new Saved(hash, 201, resp));
        send(ex, 201, resp, "application/json");
    }
    static String problem(String type, String detail) { return "{\"type\":\"https://example.com/problems/" + type + "\",\"title\":\"" + type + "\",\"detail\":\"" + detail + "\"}"; }
    static void send(HttpExchange ex, int code, String body, String type) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8); ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(code, b.length); try (OutputStream o = ex.getResponseBody()) { o.write(b); }
    }
    static String sha(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 16); } catch (Exception e) { throw new RuntimeException(e); } }
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    static HttpClient client = HttpClient.newHttpClient(); static URI uri;
    static String post(String key, String body, long timeoutMs) {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(timeoutMs)).POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) b.header("Idempotency-Key", key);
        try { HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
              return r.statusCode() + (r.headers().firstValue("Idempotent-Replayed").isPresent() ? " (replayed)" : "") + " " + r.body(); }
        catch (HttpTimeoutException e) { return "TIMEOUT (no reply within " + timeoutMs + " ms)"; }
        catch (Exception e) { return "ERROR " + e; }
    }
    static String postRetrying(String key, String body) {                                    // the client's retry policy: one retry after a timeout
        String first = post(key, body, 150);
        System.out.println("    try 1: " + first);
        if (!first.startsWith("TIMEOUT")) return first;
        sleep(500);                                                                           // back off; the first request has finished by now
        String second = post(key, body, 2_000);
        System.out.println("    try 2: " + second);
        return second;
    }

    public static void main(String[] a) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/payments", Idempotency::handle);
        server.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        server.start(); uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/payments");

        slowMs = 400;
        System.out.println("1. no key; the first reply takes 400 ms, the client gives up at 150 ms and retries:");
        postRetrying(null, "{\"amount\":500,\"card\":\"tok_1\"}");
        System.out.println("   charges so far: " + charges.get() + "  <- the customer paid twice");

        charges.set(0);
        System.out.println("2. the same, with Idempotency-Key: k-100:");
        postRetrying("k-100", "{\"amount\":500,\"card\":\"tok_1\"}");
        System.out.println("   charges: " + charges.get() + "  <- the retry got the saved answer");

        charges.set(0);
        System.out.println("3. a double click: two requests with key k-200, the second 50 ms after the first:");
        ExecutorService pool = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
        Future<String> f1 = pool.submit(() -> post("k-200", "{\"amount\":900}", 2_000));
        sleep(50);
        Future<String> f2 = pool.submit(() -> post("k-200", "{\"amount\":900}", 2_000));
        System.out.println("    first : " + f1.get()); System.out.println("    second: " + f2.get());
        System.out.println("    later : " + post("k-200", "{\"amount\":900}", 2_000));
        System.out.println("   charges: " + charges.get());

        slowMs = 0;
        System.out.println("4. a client bug reuses key k-100 for a different amount:");
        System.out.println("    " + post("k-100", "{\"amount\":5000,\"card\":\"tok_1\"}", 2_000));
        server.stop(0);
    }
}
```

Real output (JDK 21):

```text
1. no key; the first reply takes 400 ms, the client gives up at 150 ms and retries:
    try 1: TIMEOUT (no reply within 150 ms)
    try 2: 201 {"paymentId":"pay_2","status":"charged"}
   charges so far: 2  <- the customer paid twice
2. the same, with Idempotency-Key: k-100:
    try 1: TIMEOUT (no reply within 150 ms)
    try 2: 201 (replayed) {"paymentId":"pay_1","status":"charged"}
   charges: 1  <- the retry got the saved answer
3. a double click: two requests with key k-200, the second 50 ms after the first:
    first : 201 {"paymentId":"pay_1","status":"charged"}
    second: 409 {"type":"https://example.com/problems/in-progress","title":"in-progress","detail":"A request with this Idempotency-Key is still being processed"}
    later : 201 (replayed) {"paymentId":"pay_1","status":"charged"}
   charges: 1
4. a client bug reuses key k-100 for a different amount:
    422 {"type":"https://example.com/problems/key-reused","title":"key-reused","detail":"This Idempotency-Key was used with a different request body"}
```

What it shows:
1. **Without a key:** the server charged the card, but its reply took 400 ms; the client gave up at 150 ms and retried. **Two charges**. Neither side did anything "wrong": that's what timeouts do.
2. **With `Idempotency-Key: k-100`:** the retry got the **saved response** (`pay_1`, marked replayed) and there was **one charge**.
3. **A double click:** the second request arrived while the first was still running. The server's `putIfAbsent` let only one own the key; the second got **409** ("still being processed"); a later retry got the saved answer. **One charge.**
4. **The same key with a different body** is a client bug: **422** with a problem-details body. Comparing a hash of the body catches it.

How to build it for real:
- Store `(key, user, request hash, status, response, created_at)` in the **same database transaction** as the work (or with a state machine: `IN_PROGRESS` → `DONE`), so a crash can't leave "charged but no saved response". A unique constraint on `(user, key)` does what `putIfAbsent` does here.
- **Scope keys per client/user**, and expire them (24 hours is common, as I know Stripe documents).
- Calls to **other** services inside the request must be idempotent too: pass a key derived from yours (e.g. `k-100:charge`) to the payment provider.
- `PUT` and `DELETE` are idempotent by design; you need keys for `POST` (and non-idempotent `PATCH`).

## 6. ETags and conditional requests
> **In one line:** an ETag names the version a client read; `If-Match` makes a write fail if someone changed it since, and `If-None-Match` avoids re-sending unchanged data.
>
> **Picture:** the address card has a stamp number; the clerk only accepts your change if the stamp is still the one you saw.

```java
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

// A real HTTP server for one document: ETag on GET, 304 for If-None-Match, 412 for a stale If-Match, 428 when If-Match is required but missing.
public class ETags {
    static String doc = "title=Trip plan;items=tickets";
    static boolean requireIfMatch = false;
    static long bodyBytesSent = 0;

    static String etag(String s) { try { return "\"" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 12) + "\""; } catch (Exception e) { throw new RuntimeException(e); } }
    static synchronized void handle(HttpExchange ex) throws IOException {                      // synchronized: the check and the write happen together
        String tag = etag(doc);
        if (ex.getRequestMethod().equals("GET")) {
            if (tag.equals(ex.getRequestHeaders().getFirst("If-None-Match"))) { ex.getResponseHeaders().add("ETag", tag); ex.sendResponseHeaders(304, -1); ex.close(); return; }
            send(ex, 200, doc, tag); return;
        }
        String ifMatch = ex.getRequestHeaders().getFirst("If-Match");
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (ifMatch == null && requireIfMatch) { send(ex, 428, "If-Match is required", null); return; }
        if (ifMatch != null && !ifMatch.equals(tag)) { send(ex, 412, "the document changed; current ETag " + tag, null); return; }
        doc = body; send(ex, 200, doc, etag(doc));
    }
    static void send(HttpExchange ex, int code, String body, String tag) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8); if (tag != null) ex.getResponseHeaders().add("ETag", tag);
        ex.sendResponseHeaders(code, b.length); try (OutputStream o = ex.getResponseBody()) { o.write(b); } bodyBytesSent += b.length;
    }

    static HttpClient client = HttpClient.newHttpClient(); static URI uri;
    record Resp(int code, String etag, String body) { public String toString() { return code + (etag == null ? "" : " ETag " + etag) + (body.isEmpty() ? "" : " " + body); } }
    static Resp call(String method, String body, String header, String value) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri);
        b = method.equals("GET") ? b.GET() : b.PUT(HttpRequest.BodyPublishers.ofString(body));
        if (header != null) b.header(header, value);
        HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.headers().firstValue("ETag").orElse(null), r.body());
    }

    public static void main(String[] a) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/docs/1", ETags::handle);
        server.setExecutor(Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        server.start(); uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/docs/1");

        System.out.println("1. lost update: Ana and Ben both read, both write, no If-Match:");
        Resp ana = call("GET", "", null, null), ben = call("GET", "", null, null);
        System.out.println("   both read: " + ana);
        System.out.println("   Ana PUT  : " + call("PUT", ana.body() + ",hotel", null, null));
        System.out.println("   Ben PUT  : " + call("PUT", ben.body() + ",visa", null, null));
        System.out.println("   now      : " + call("GET", "", null, null).body() + "   <- Ana's hotel is gone, nobody was told");

        doc = "title=Trip plan;items=tickets";
        System.out.println("2. the same with If-Match:");
        ana = call("GET", "", null, null); ben = call("GET", "", null, null);
        System.out.println("   Ana PUT  : " + call("PUT", ana.body() + ",hotel", "If-Match", ana.etag()));
        Resp b2 = call("PUT", ben.body() + ",visa", "If-Match", ben.etag());
        System.out.println("   Ben PUT  : " + b2);
        Resp fresh = call("GET", "", null, null);
        System.out.println("   Ben reads again and merges: " + call("PUT", fresh.body() + ",visa", "If-Match", fresh.etag()));

        requireIfMatch = true;
        System.out.println("3. server now requires If-Match; a client that forgets it:");
        System.out.println("   PUT      : " + call("PUT", "title=oops", null, null));
        requireIfMatch = false;

        System.out.println("4. polling a 10,000-byte document 20 times:");
        doc = "x".repeat(10_000); bodyBytesSent = 0; String known = null; int full = 0, notModified = 0;
        for (int i = 0; i < 20; i++) {
            Resp r = known == null ? call("GET", "", null, null) : call("GET", "", "If-None-Match", known);
            if (r.code() == 200) { full++; known = r.etag(); } else if (r.code() == 304) notModified++;
        }
        System.out.printf("   with If-None-Match: %d full responses, %d x 304, %,d body bytes sent (without it: %,d)%n", full, notModified, bodyBytesSent, 20 * 10_000);
        server.stop(0);
    }
}
```

Real output (JDK 21):

```text
1. lost update: Ana and Ben both read, both write, no If-Match:
   both read: 200 ETag "f956a7e38a57" title=Trip plan;items=tickets
   Ana PUT  : 200 ETag "c1a5383dd70f" title=Trip plan;items=tickets,hotel
   Ben PUT  : 200 ETag "d68c1100ef12" title=Trip plan;items=tickets,visa
   now      : title=Trip plan;items=tickets,visa   <- Ana's hotel is gone, nobody was told
2. the same with If-Match:
   Ana PUT  : 200 ETag "c1a5383dd70f" title=Trip plan;items=tickets,hotel
   Ben PUT  : 412 the document changed; current ETag "c1a5383dd70f"
   Ben reads again and merges: 200 ETag "79998c6a02bf" title=Trip plan;items=tickets,hotel,visa
3. server now requires If-Match; a client that forgets it:
   PUT      : 428 If-Match is required
4. polling a 10,000-byte document 20 times:
   with If-None-Match: 1 full responses, 19 x 304, 10,000 body bytes sent (without it: 200,000)
```

What it shows:
1. **Lost update:** Ana and Ben read the same version; Ana added "hotel", Ben added "visa"; both got 200; **Ana's hotel was gone** and nobody was told.
2. **With `If-Match`:** Ben's write got **412 Precondition Failed** with the current ETag; he read again, merged, and wrote `tickets,hotel,visa`. Nothing lost.
3. **`428 Precondition Required`:** the server can insist on `If-Match`, so a forgetful client can't overwrite blindly.
4. **Caching:** polling a 10,000-byte document 20 times with `If-None-Match` sent **1 full response and 19 × 304** with no body: 10,000 body bytes instead of 200,000.

Details worth saying:
- The ETag here is a hash of the content; a **version number column** (`"v7"`) works just as well and is what JPA's `@Version` gives you. The check and the write must be **atomic** (here a `synchronized` handler; in SQL `UPDATE ... WHERE id = ? AND version = ?` and check the row count, [Day 4](day-04-transactions-and-isolation.md)).
- **Strong vs weak** ETags: `W/"..."` means "equivalent, not byte-identical": fine for caching, not for `If-Match`.
- For `PATCH` with JSON Patch or merge patch, `If-Match` still protects against overlapping edits.

## 7. Errors: one format everywhere
> **In one line:** use the right status code and a consistent JSON body, so clients can handle errors with code, not string matching.
>
> **Picture:** every rejection slip at the post office has the same boxes: what kind of problem, a short title, details, and which form.

```json
{
  "type": "https://api.example.com/problems/insufficient-funds",
  "title": "Insufficient funds",
  "status": 422,
  "detail": "Balance 300.00 is less than 500.00",
  "instance": "/payments/pay_91",
  "errors": [{"field": "amount", "message": "must not exceed the balance"}]
}
```

- This is the **problem details** format (RFC 9457, which replaced RFC 7807, as I know it), served as `application/problem+json`. `type` is a stable identifier clients can switch on; extra fields (`errors`) are allowed.
- **Don't leak internals** (stack traces, SQL) in `detail`; log them with a correlation id and return the id.
- **Validation:** return all field errors at once, not one per round trip.
- **Retryable or not** should be clear from the status: 409/429/503 may be retried; 400/422 should not.

## 8. Versioning and evolving an API
> **In one line:** prefer changes that don't break anyone; when you must break, run old and new versions side by side and give a deadline.
>
> **Picture:** a new form at the post office that still accepts the old form's boxes, with a notice: "old form accepted until March".

| Change | Breaking? |
|---|---|
| add an optional request field, a response field, a new endpoint | no (if clients are tolerant readers) |
| add a new enum value in a response | **often yes**: clients with a `switch` may fail; document that new values can appear |
| remove or rename a field, change a type, make an optional field required | yes |
| change a default, a meaning, or an error code | yes, even though the schema looks the same |

- **Ways to version:** in the path (`/v2/orders`, simple and visible, most common), in a header (`Accept: application/vnd.example.v2+json` or a custom `API-Version` header), or by date (`Stripe-Version: 2024-06-20` style, as I know Stripe does). Pick one and keep it.
- **Deprecate politely:** announce, add `Deprecation` and `Sunset` headers (as I know the RFCs describe), measure who still calls the old version, then remove.
- **Contract tests** (OpenAPI schemas, consumer-driven contracts) catch breaking changes in CI before clients do ([Day 17](day-17-testing.md)).

## 9. In Spring (as I know it, not run)
> **In one line:** Spring has building blocks for most of this; idempotency keys you build yourself.
>
> **Picture:** the post office's ready-made stamps.

```java
// not run: shapes as I know them from Spring Framework 6 / Spring Boot 3
@GetMapping("/docs/{id}")
ResponseEntity<Doc> get(@PathVariable long id) {
    Doc d = repo.findById(id).orElseThrow();
    return ResponseEntity.ok().eTag("\"v" + d.getVersion() + "\"").body(d);              // the ETag from a @Version column
}
@PutMapping("/docs/{id}")
ResponseEntity<Doc> put(@PathVariable long id, @RequestHeader("If-Match") String ifMatch, @RequestBody Doc in) {
    // compare ifMatch with the current version; on mismatch throw -> 412; JPA's @Version also throws OptimisticLockException
}
@ExceptionHandler(InsufficientFunds.class)
ProblemDetail funds(InsufficientFunds e) {                                               // ProblemDetail renders application/problem+json
    ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    p.setType(URI.create("https://api.example.com/problems/insufficient-funds")); return p;
}
```

- `ShallowEtagHeaderFilter` computes ETags from the response body and returns 304 for `If-None-Match` (saves bandwidth, not server work).
- `spring.mvc.problemdetails.enabled=true` makes Spring's own errors use problem details (config, not run).
- Spring Data: `Pageable` / `Page` is offset paging (and runs a count query); `Slice` skips the count; newer versions add keyset scrolling (`ScrollPosition`, `Window`), as I know them.
- Idempotency keys: a filter or aspect that reads `Idempotency-Key`, plus a table with a unique constraint, as in §5.

## 10. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the post office's machines.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `TreeMap.tailMap(k, false)` | a view of keys after k in the tree's order; iterating it starts with a descent to k | an index seek in a database | O(log n) to start, O(1) per next |
| `com.sun.net.httpserver.HttpServer` | a small HTTP/1.1 server in the JDK; handlers run on the executor you set | Tomcat/Jetty without the servlet API | - |
| `setExecutor(... t.setDaemon(true) ...)` | daemon threads don't keep the JVM alive at exit | calling `shutdown()` on the pool | - |
| `HttpClient.send(req.timeout(150 ms))` | sends and waits; throws `HttpTimeoutException` if no response in time, **but the server may still finish the work** | a socket read timeout | - |
| `ConcurrentHashMap.putIfAbsent` | atomic "insert if missing" on one key (locks only that bin) | a unique constraint + insert | O(1) |
| `MessageDigest.getInstance("SHA-256")` | a cryptographic hash; any change in input changes the output | - | O(length) |
| `Mac.getInstance("HmacSHA256")` | a keyed hash: only someone with the secret can make a valid tag | signing | O(length) |
| `MessageDigest.isEqual(a, b)` | compares all bytes without stopping early (constant time) | `Arrays.equals` (stops at the first difference) | O(length) |
| `Base64.getUrlEncoder().withoutPadding()` | base64 with `-` and `_` instead of `+` and `/`, no `=`: safe in URLs | percent-encoding | O(length) |
| `HexFormat.of().formatHex(bytes)` | bytes to lowercase hex (Java 17+) | `String.format("%02x", b)` in a loop | O(length) |

## 11. Common mistakes
> **In one line:** the API bugs that show up in production.
>
> **Picture:** the post office's complaints box.

1. Retrying `POST` (in clients, gateways or message consumers) without idempotency keys: double orders and payments.
2. Storing the idempotency record outside the transaction that does the work.
3. Not checking that a reused key has the same request body.
4. Read-modify-write without `If-Match` or a version check: lost updates.
5. `OFFSET` pagination on big or fast-changing tables: slow deep pages, duplicates and gaps.
6. Keyset on a non-unique column (`created_at` alone): rows with equal timestamps are skipped.
7. Cursors clients can read and edit (`after=123`) and then rely on, so you can never change them.
8. 200 OK with `{"error": ...}` in the body; or 500 for validation errors.
9. Renaming or removing fields, or adding enum values, without a version or notice.
10. Trusting the client's timeout as proof that nothing happened.

## 12. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the inspector's clipboard at the post office.

- Which endpoints are retried (by clients, proxies, queues)? Are they idempotent, or do they take a key?
- Where is the idempotency record stored, scoped and expired? What happens on a concurrent duplicate?
- Which resources are edited by more than one person? ETag/version and `If-Match` (or 428)?
- Pagination: keyset with a unique key and index? Opaque, signed cursors? Max page size?
- Errors: status codes, problem details, no internals, all validation errors at once?
- Versioning: strategy, tolerant readers, deprecation headers, contract tests?
- Caching: ETags and `Cache-Control` for reads?

## 13. Interview questions with answers
> **In one line:** short answers for the API round.
>
> **Picture:** the whiteboard round.

1. **Which methods are idempotent?** GET, HEAD, OPTIONS, PUT, DELETE; POST and PATCH are not by default.
2. **How do you make POST safe to retry?** An `Idempotency-Key` stored with the result, atomically with the work; replay the saved response; 409 while in progress; 422 for the same key with a different body.
3. **Offset or cursor pagination?** Cursor (keyset) for large or changing data: constant cost per page and no duplicates or gaps; offset only for small, static lists or when you need page numbers.
4. **How do you keyset-paginate on a non-unique column?** Add a tie-breaker: `(created_at, id)` in the order, the where clause and the index.
5. **What is an ETag used for?** Caching (`If-None-Match` → 304) and optimistic concurrency (`If-Match` → 412).
6. **How do you prevent lost updates in an API?** Version or ETag on read, `If-Match` on write, an atomic compare-and-update in the database.
7. **201 vs 200 vs 202?** Created (with `Location`) / done / accepted for later processing.
8. **400 vs 422?** Unparseable or malformed vs well-formed but invalid; be consistent.
9. **How do you version an API?** Prefer additive changes; when breaking, a new version in the path or a header, run both, deprecate with dates.
10. **What is a good error response?** The right status code plus problem details with a stable `type`, no internals, and field errors.
11. **Why make cursors opaque and signed?** So clients can't build or edit them and you can change their contents later.
12. **What happens if a client times out?** It doesn't know whether the work happened; the retry must be idempotent.

## 14. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the post office's incident log.

1. **Customers were charged twice during a network blip.** The mobile app retried `POST /payments` after a timeout; add idempotency keys stored with the payment.
2. **A double-click created two orders.** Generate the key once per checkout screen (not per click), and return 409 or the saved answer for the second.
3. **Edits to a shared document disappear.** Last write wins; add ETags with `If-Match` and 412, and make the UI re-read and merge.
4. **The admin "all orders" page times out on page 5,000.** Deep `OFFSET`; switch to keyset with a cursor.
5. **Users scrolling a feed see the same post twice.** Offset paging while new posts arrive; keyset on `(created_at, id)`.
6. **After a deploy, an old Android app crashes.** A new enum value appeared in a response; clients must treat unknown values as "other", and the server should version such changes.
7. **Mobile data usage is high for a polling screen.** No ETags; add `If-None-Match` and 304 (or push instead of polling).
8. **Someone edited the cursor to read other users' rows.** The cursor was plain base64 and trusted; sign it and check access on every request anyway.

## 15. Practice tasks
> **In one line:** the 12-problem set is [day-32-practice-problems.md](day-32-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Status codes for situations, idempotency of method sequences, offset vs keyset pages under changes, keyset with ties, cursor signing and checks, an idempotency-key store, retries with backoff and a budget, ETag conditional requests, merge patch, breaking-change detection, problem-details validation, and `Link` header pagination.

## 16. Quick revision
> **In one line:** API design on one card.
>
> **Picture:** the sticky note on the post office counter.

- GET/PUT/DELETE idempotent; POST needs an `Idempotency-Key` stored atomically with the work (replay, 409 in progress, 422 on a different body).
- Keyset pagination on a unique key (`(created_at, id)`), opaque signed cursors; offset is slow and shifts.
- ETag + `If-Match` → 412 on a stale write (428 to require it); `If-None-Match` → 304.
- Problem details for errors; the right status codes; no internals.
- Evolve additively; tolerant readers; version and deprecate with dates when you must break.
