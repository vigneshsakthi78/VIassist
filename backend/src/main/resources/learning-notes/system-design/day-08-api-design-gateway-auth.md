# System Design Day 8: API design, API gateways and auth at scale (REST resources, methods and status codes, idempotency keys, offset vs cursor pagination, versioning, REST vs gRPC vs GraphQL, the N+1 problem, what a gateway does, sessions vs tokens, JWTs from the inside, OAuth 2.0 with PKCE, refresh token rotation, object-level authorization)

**Goal:**
- Design clean, safe-to-retry APIs: resources, methods, status codes, idempotency keys, pagination and versioning.
- Choose between REST, gRPC and GraphQL for a given job, and see the bytes and queries each one costs.
- Explain what an API gateway does on every request, and build a tiny one.
- Understand authentication at scale from the inside: sessions, JWTs (built and broken by hand), OAuth 2.0 with PKCE, refresh token rotation, and authorization checks on every object.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21, with real outputs pasted under it; the JWT, PKCE and protobuf bytes were recomputed in Python with its own `hmac`, `hashlib` and `base64` modules.
- Facts were read from primary sources on 5 Dec 2026 (IST): **RFC 9110** section 9.2.2 ("PUT, DELETE, and safe request methods are idempotent"); **RFC 7519** (JWT; `exp`: the token "MUST NOT be accepted" on or after that time, with "some small leeway, usually no more than a few minutes" allowed for clock skew); **RFC 7636** appendix B (the PKCE example: verifier `dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk` gives challenge `E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM`; clients able to use `S256` "MUST use" it); **RFC 9700** (OAuth 2.0 Security Best Current Practice, January 2025: clients "SHOULD NOT use the implicit grant"; the password grant "MUST NOT be used"; refresh token rotation, where reuse of an old refresh token makes the server revoke the active one); the **OWASP API Security Top 10 (2023)** (API1:2023 is Broken Object Level Authorization); and **Stripe's API docs on idempotent requests** (keys up to 255 characters, V4 UUIDs suggested; the status code and body of the first request are saved and replayed, including 500 errors; keys can be removed after they're at least 24 hours old; a reused key with different parameters is an error).

---

## 1. Simple explanation
> **In one line:** an API is a contract between programs; a good one is predictable, safe to retry, cheap to page through, able to change without breaking clients, and checks who is calling and what they may touch on every request.
>
> **Picture:** a restaurant menu and waiter: the menu says what you can order and how, the waiter checks your table number, and ordering the same dish twice by mistake shouldn't bring two plates.

Every large system is a set of APIs:
- **Public APIs** (Stripe, GitHub) are used by programs you don't control, so changes must never break them.
- **Internal APIs** between services carry most of the traffic and need speed and clear contracts.
- **The API gateway** sits in front of them all and handles the shared jobs: routing, authentication, rate limits, logging.
- **Auth** answers two questions on every request: **who are you?** (authentication) and **may you do this to this object?** (authorization).

## 2. Key definitions
> **In one line:** the vocabulary of APIs and auth.
>
> **Picture:** the key on a building plan, read before walking the corridors.

| Term | Meaning in plain words |
|---|---|
| Resource | A thing the API exposes, named by a URL: `/orders/42`. |
| Safe method | Doesn't change anything on the server (GET, HEAD, OPTIONS). |
| Idempotent method | Sending it twice has the same effect as once (safe methods, PUT, DELETE; not POST, not PATCH in general). |
| Idempotency key | A unique id the client sends with a POST so the server can recognise a retry and replay the first result. |
| Pagination | Returning a big list in pages; **offset** (`?page=3`) or **cursor** (`?after=<last id>`). |
| gRPC | Remote calls over HTTP/2 with Protocol Buffers: compact binary messages and generated clients. |
| GraphQL | One endpoint where the client sends a query naming exactly the fields it wants. |
| API gateway | The front door that routes requests and handles auth, limits, TLS and logging for all services. |
| Authentication (authN) | Proving who the caller is. |
| Authorization (authZ) | Deciding whether that caller may do this action on this object. |
| Session | Server-side login state; the browser holds only a random session id in a cookie. |
| JWT | A signed, self-contained token: `header.payload.signature`, readable by anyone, unforgeable without the key. |
| OAuth 2.0 | A standard for letting an app act on a user's behalf with an access token, without seeing their password. |
| PKCE | "Pixie": a one-time secret proving that the app redeeming a login code is the one that started the login. |
| Refresh token | A long-lived token used only to get new short-lived access tokens. |

## 3. REST basics: resources, methods and status codes
> **In one line:** name things as nouns (`/users/7/orders`), use the method for the action, and reply with a status code that tells the client what happened and whether retrying can help.
>
> **Picture:** a library: shelves are resources, "borrow", "return" and "look" are methods, and the librarian's reply slip says done, not found, or come back later.

| Method | Meaning | Safe? | Idempotent? | Example |
|---|---|---|---|---|
| GET | Read | yes | yes | `GET /orders/42` |
| POST | Create, or run an action | no | **no** (unless you add an idempotency key) | `POST /orders` |
| PUT | Replace the whole resource | no | yes | `PUT /users/7/address` |
| PATCH | Change some fields | no | not guaranteed (`{"balance": +10}` isn't) | `PATCH /users/7` |
| DELETE | Remove | no | yes (second delete: already gone) | `DELETE /orders/42` |

Status codes clients act on:

| Code | Meaning | Should the client retry? |
|---|---|---|
| 200 / 201 / 204 | OK / created / done with no body | no need |
| 400 | Malformed request | no: fix the request |
| 401 | Not authenticated (missing or bad token) | after logging in again or refreshing the token |
| 403 | Authenticated, but not allowed | no |
| 404 | Not found (also used to hide objects you may not see) | no |
| 409 | Conflict (version mismatch, request already in progress) | maybe, after re-reading |
| 422 | Valid syntax, invalid content | no |
| 429 | Rate limited | yes, after `Retry-After` |
| 500 / 502 / 503 / 504 | Server, upstream, overloaded, timeout | yes, with backoff (and an idempotency key for POST) |

Good habits: plural nouns, nested only one level (`/users/7/orders`, then `/orders/42`), filters as query parameters (`?status=paid`), timestamps in UTC ISO 8601, money as integer minor units (`amount: 1999, currency: "INR"`), and one error shape everywhere (`{"error": {"code": "card_declined", "message": "...", "request_id": "..."}}`).

## 4. Idempotency keys: making POST safe to retry
> **In one line:** the client generates a unique key per operation and sends it with the POST; the server stores the first result under that key and replays it for any retry, so a timeout never causes a double charge.
>
> **Picture:** a cloakroom ticket: show the same ticket twice and you get the same coat back, not a second coat.

The problem: the client sends "charge ₹500", the server charges the card, and the response is lost (timeout). The client can't tell whether the charge happened. Retrying without protection may charge twice; not retrying may lose the order.

The program builds the server side: keys map to the stored request fingerprint and response; a retry with the same key replays; the same key with different parameters is rejected; a retry while the first is still running gets 409.

```java
import java.util.*;                                                             // maps and lists

public class IdempotencyKeys {                                                  // server-side idempotency keys for POST /charges
    record Saved(String params, String status, String body) {}                  // what we store per key: request fingerprint, response
    static Map<String, Saved> keys = new HashMap<>();                           // key -> saved result (Redis or a DB table in real life)
    static Set<String> running = new HashSet<>();                               // keys whose first request is still being processed
    static int charges = 0;                                                     // how many real charges happened

    static String post(String key, String params) {                             // handle POST /charges with an Idempotency-Key header
        Saved s = keys.get(key);                                                // seen this key before?
        if (s != null && !s.params().equals(params)) return "422 key reused with different parameters"; // misuse: refuse
        if (s != null) return s.status() + " " + s.body() + " (replayed)";      // a retry: replay, don't charge again
        if (running.contains(key)) return "409 a request with this key is still in progress"; // concurrent duplicate
        running.add(key);                                                       // claim the key before doing the work
        charges++;                                                              // the real side effect: charge the card
        Saved result = new Saved(params, "201", "{id: ch_" + charges + ", " + params + "}"); // the response
        keys.put(key, result); running.remove(key);                             // store the result, release the claim
        return result.status() + " " + result.body();                           // first response
    }                                                                           // end post

    public static void main(String[] args) {                                    // a lost response and its retries
        System.out.println("1 " + post("k-7f3a", "amount=500"));                // first try: charged, but imagine the response is lost
        System.out.println("2 " + post("k-7f3a", "amount=500"));                // the client retries with the same key
        System.out.println("3 " + post("k-7f3a", "amount=900"));                // a bug reuses the key for another charge
        System.out.println("4 " + post("k-91bc", "amount=500"));                // a genuinely new charge has a new key
        running.add("k-c2d0");                                                  // pretend k-c2d0's first request is mid-flight
        System.out.println("5 " + post("k-c2d0", "amount=300"));                // its retry arrives at the same moment
        System.out.println("real charges: " + charges);                         // only the two genuine charges happened
    }                                                                           // end main
}                                                                               // end class
```

```text
1 201 {id: ch_1, amount=500}
2 201 {id: ch_1, amount=500} (replayed)
3 422 key reused with different parameters
4 201 {id: ch_2, amount=500}
5 409 a request with this key is still in progress
real charges: 2
```

**Dry run:**

| Call | Key | Stored before? | Running? | Action | Charges after |
|---|---|---|---|---|---|
| 1 | k-7f3a | no | no | claim, charge, store 201 | 1 |
| 2 | k-7f3a | yes, same params | – | replay the stored 201 | 1 |
| 3 | k-7f3a | yes, **different** params | – | 422, nothing done | 1 |
| 4 | k-91bc | no | no | charge, store | 2 |
| 5 | k-c2d0 | no | **yes** | 409, nothing done | 2 |

In production:
- **Claim atomically:** "insert key if absent" in one step (`SET key ... NX` in Redis, or a unique index in the database), otherwise two simultaneous retries both charge.
- **Store the result in the same transaction as the side effect** where you can (the charge row and the key row commit together), so a crash can't leave a charge without a saved key.
- **Expire keys** after a while (Stripe may remove them after 24 hours); clients must retry within that time.
- **Scope keys per account**, so two customers can't collide.
- **Save errors too:** Stripe replays even a 500 for the same key, so a retry never runs half-finished work twice; validation failures aren't saved, because nothing ran.

## 5. Pagination: offset vs cursor
> **In one line:** offset pagination (`LIMIT 20 OFFSET 40`) is simple but slows down on deep pages and shows duplicates or skips when rows are added; cursor pagination (`WHERE id < last_seen LIMIT 20`) is fast at any depth and stable.
>
> **Picture:** reading a busy noticeboard by "skip the first 40 notices" (new ones pinned at the top push you back) vs "continue after the notice I last read".

The program pages through a newest-first feed of 9 posts, 3 per page. After page 1 is read, two new posts arrive.

```java
import java.util.*;                                                             // lists

public class Pagination {                                                       // offset vs cursor while new items arrive
    static List<Integer> feed = new ArrayList<>();                              // post ids, newest first

    static List<Integer> byOffset(int offset, int limit) {                      // LIMIT limit OFFSET offset
        return new ArrayList<>(feed.subList(Math.min(offset, feed.size()), Math.min(offset + limit, feed.size()))); // a slice
    }                                                                           // end byOffset

    static List<Integer> byCursor(Integer after, int limit) {                   // WHERE id < after ORDER BY id DESC LIMIT limit
        List<Integer> page = new ArrayList<>();                                 // the result
        for (int id : feed) if ((after == null || id < after) && page.size() < limit) page.add(id); // walk from the cursor
        return page;                                                            // ids are unique and ordered, so this is stable
    }                                                                           // end byCursor

    public static void main(String[] args) {                                    // two readers, same feed
        for (int id = 9; id >= 1; id--) feed.add(id);                           // posts 9..1, newest first
        List<Integer> o1 = byOffset(0, 3), c1 = byCursor(null, 3);              // page 1 for both readers
        feed.add(0, 10); feed.add(0, 11);                                       // two new posts arrive at the top
        List<Integer> o2 = byOffset(3, 3), c2 = byCursor(c1.get(c1.size() - 1), 3); // page 2: offset 3 vs after the last id seen
        System.out.println("offset page 1 " + o1 + "  page 2 " + o2);           // 8 and 7 shown again
        System.out.println("cursor page 1 " + c1 + "  page 2 " + c2);           // continues exactly after 7
        System.out.println("cost to reach item 1,000,000: offset reads 1,000,020 rows, cursor reads 20 via the index"); // depth cost
    }                                                                           // end main
}                                                                               // end class
```

```text
offset page 1 [9, 8, 7]  page 2 [8, 7, 6]
cursor page 1 [9, 8, 7]  page 2 [6, 5, 4]
cost to reach item 1,000,000: offset reads 1,000,020 rows, cursor reads 20 via the index
```

**Dry run:**

| Step | Feed (newest first) | Offset reader | Cursor reader |
|---|---|---|---|
| Page 1 | 9 8 7 6 5 4 3 2 1 | skip 0, take 3: 9 8 7 | from the top, take 3: 9 8 7; cursor = 7 |
| New posts | 11 10 9 8 7 6 5 4 3 2 1 | – | – |
| Page 2 | same | skip 3 (11 10 9), take 3: **8 7** again, then 6 | ids < 7, take 3: 6 5 4 |

The offset reader sees duplicates (and, when items are deleted, skips some); the cursor reader never does. The database also has to walk past every skipped row for an offset, so page 50,000 is slow, while a cursor uses the index to jump straight to the spot.

Cursor details:
- The cursor must follow a **unique, ordered** key. If you sort by `created_at`, ties are common, so use `(created_at, id)` together: `WHERE (created_at, id) < (:t, :id)`.
- Return it as an **opaque** string (base64 of the values), so clients don't build or edit cursors and you can change the format later: `{"data": [...], "next_cursor": "eyJ0IjoxNzM..."}`.
- The cost: no "jump to page 37", and total counts become separate (and often approximate) queries.

## 6. Versioning and changing an API without breaking clients
> **In one line:** additive changes (new optional fields, new endpoints) are safe if clients ignore unknown fields; removing or renaming fields, changing types or meanings breaks clients and needs a new version and a long deprecation.
>
> **Picture:** adding a new dish to a menu upsets nobody; removing the dish half the customers order every day needs months of warning.

| Change | Safe? | Why |
|---|---|---|
| Add an optional response field | yes | Tolerant clients ignore unknown fields |
| Add an optional request parameter with a default | yes | Old clients don't send it and get the old behaviour |
| Add a new endpoint | yes | Nobody calls it yet |
| Add a new enum value | **risky** | Old clients with a `switch` may crash on an unknown value |
| Make an optional field required | no | Old clients don't send it |
| Remove or rename a field | no | Old clients read it |
| Change a type (`"amount": "19.99"` → `1999`) | no | Old clients parse it the old way |
| Change the meaning or default behaviour | no | Old clients silently get wrong results |

Ways to version:
- **In the URL:** `/v1/orders`, `/v2/orders`. Obvious and easy to route at the gateway; the most common choice for public APIs.
- **In a header:** `Stripe-Version: 2024-06-20` style, where each account is pinned to the version it started with and upgrades when ready; precise, but invisible in URLs.
- **No versions, only additive changes:** common for internal gRPC and GraphQL APIs (GraphQL deprecates fields with `@deprecated` and watches usage).

Deprecation in practice: announce, add a `Deprecation`/`Sunset` header, measure who still calls the old version (per API key), contact them, and only then switch it off. Keep two versions at most if you can: each one is code to maintain.

## 7. REST vs gRPC vs GraphQL
> **In one line:** REST (JSON over HTTP) for public and browser APIs, gRPC (binary Protocol Buffers over HTTP/2) for fast internal service-to-service calls, GraphQL when many different clients need different shapes of the same data.
>
> **Picture:** a printed letter anyone can read (JSON), a compressed telegram both sides have a codebook for (protobuf), and a shopping list where you write exactly what you want (GraphQL).

| | REST + JSON | gRPC + protobuf | GraphQL |
|---|---|---|---|
| Message format | Text JSON, self-describing | Binary, needs the `.proto` schema | JSON responses |
| Contract | OpenAPI (optional) | `.proto` file, clients generated | Schema with types, required |
| Transport | HTTP/1.1 or 2 | HTTP/2 (streams, multiplexing) | Usually HTTP POST to `/graphql` |
| Streaming | Server-sent events, WebSockets | Built in, both directions | Subscriptions |
| Caching | Easy (GET URLs, CDNs) | Hard | Hard (one POST URL) |
| Browsers | Native | Needs gRPC-Web proxy | Native |
| Best for | Public APIs, simple CRUD | Internal microservices, low latency, mobile on poor networks | Many clients with different screens, aggregation |
| Watch out for | Over-fetching, many round trips | Debugging binary, schema discipline | N+1 queries, expensive queries, caching |

Why protobuf is small: it sends **field numbers instead of names** and **variable-length integers** (small numbers take 1 byte). The program encodes the same record both ways, by hand, following the protobuf wire format.

```java
import java.io.ByteArrayOutputStream;                                           // byte buffer
import java.nio.charset.StandardCharsets;                                       // UTF-8

public class ProtoBytes {                                                       // {id:150, name:"Ann", age:30} as JSON and as protobuf
    static void varint(ByteArrayOutputStream b, int v) {                        // protobuf variable-length integer
        while (v >= 0x80) { b.write((v & 0x7F) | 0x80); v >>>= 7; }             // 7 bits per byte, top bit = "more follows"
        b.write(v);                                                             // last byte, top bit clear
    }                                                                           // end varint

    public static void main(String[] args) {                                    // message Person { int32 id = 1; string name = 2; int32 age = 3; }
        String json = "{\"id\":150,\"name\":\"Ann\",\"age\":30}";               // the JSON version
        ByteArrayOutputStream b = new ByteArrayOutputStream();                  // the protobuf version
        b.write(1 << 3 | 0); varint(b, 150);                                    // tag = field 1, wire type 0 (varint); then 150
        byte[] name = "Ann".getBytes(StandardCharsets.UTF_8);                   // the string's bytes
        b.write(2 << 3 | 2); varint(b, name.length); b.write(name, 0, name.length); // field 2, wire type 2 (length-delimited)
        b.write(3 << 3 | 0); varint(b, 30);                                     // field 3, varint 30
        StringBuilder hex = new StringBuilder();                                // show the bytes
        for (byte x : b.toByteArray()) hex.append(String.format("%02x ", x));   // two hex digits each
        System.out.println("JSON     " + json.getBytes(StandardCharsets.UTF_8).length + " bytes: " + json); // 32 bytes
        System.out.println("protobuf " + b.size() + " bytes: " + hex.toString().trim()); // 10 bytes
        System.out.println("150 as a varint: 150 = 1 0010110 in binary -> 96 01 (low 7 bits first, with the more-bit set)"); // how 150 became 2 bytes
    }                                                                           // end main
}                                                                               // end class
```

```text
JSON     32 bytes: {"id":150,"name":"Ann","age":30}
protobuf 10 bytes: 08 96 01 12 03 41 6e 6e 18 1e
150 as a varint: 150 = 1 0010110 in binary -> 96 01 (low 7 bits first, with the more-bit set)
```

The JSON repeats every field name in every message; protobuf sends `08` (field 1, integer) instead of `"id":`. On millions of internal calls per second, a third of the bytes and much cheaper parsing add up. The price: without the schema the bytes are meaningless, so the `.proto` file becomes the contract, and **field numbers must never be reused** (renaming a field is safe; renumbering breaks everyone).

## 8. The N+1 problem (and DataLoader)
> **In one line:** fetching a list and then one query per item to get related data makes 1 + N queries; batching the related lookups into one query makes it 2, whatever N is.
>
> **Picture:** a waiter walking to the kitchen once per guest to ask about their dessert, instead of taking all the dessert orders in one trip.

It happens with ORMs (lazy loading) and especially in GraphQL, where each field has its own resolver. The query `{ posts(last: 10) { title author { name } } }` naturally runs one query for the posts and then the `author` resolver once per post.

```java
import java.util.*;                                                             // maps and lists

public class NPlusOne {                                                         // naive resolvers vs a batching loader
    static Map<Integer, String> users = new TreeMap<>(Map.of(1, "Asha", 2, "Ben", 3, "Chen")); // the users table
    static int[][] posts = {{101, 1}, {102, 2}, {103, 1}, {104, 3}, {105, 2}, {106, 1}, {107, 3}, {108, 2}, {109, 1}, {110, 3}}; // {post id, author id}
    static int queries = 0;                                                     // database round trips

    static String userById(int id) { queries++; return users.get(id); }         // SELECT ... WHERE id = ?   (one trip)

    static Map<Integer, String> usersByIds(Collection<Integer> ids) {           // SELECT ... WHERE id IN (...)  (one trip)
        queries++; Map<Integer, String> m = new TreeMap<>();                    // count it once
        for (int id : ids) m.put(id, users.get(id));                            // all requested users
        return m;                                                               // id -> name
    }                                                                           // end usersByIds

    public static void main(String[] args) {                                    // resolve 10 posts with their authors
        queries = 1;                                                            // the posts query itself
        for (int[] p : posts) userById(p[1]);                                   // naive: one query per post's author
        System.out.println("naive:   " + queries + " queries for " + posts.length + " posts"); // 1 + N
        queries = 1;                                                            // again, with batching
        Set<Integer> wanted = new TreeSet<>();                                  // DataLoader collects keys during one tick
        for (int[] p : posts) wanted.add(p[1]);                                 // authors 1, 2, 3 (duplicates merged)
        Map<Integer, String> loaded = usersByIds(wanted);                       // one batched query
        System.out.println("batched: " + queries + " queries, loaded authors " + loaded); // 2, whatever N is
    }                                                                           // end main
}                                                                               // end class
```

```text
naive:   11 queries for 10 posts
batched: 2 queries, loaded authors {1=Asha, 2=Ben, 3=Chen}
```

Fixes: a **DataLoader** (batch and de-duplicate all keys requested in one tick, plus a per-request cache), eager loading with a join in an ORM, or a dedicated endpoint for the screen. GraphQL servers also need **query cost limits** (maximum depth, maximum fields, cost points per field), because a client can write one query asking for friends of friends of friends.

## 9. The API gateway: one front door
> **In one line:** a gateway terminates TLS, gives each request an id, authenticates it, applies rate limits, routes it to the right service (longest matching path), and logs and measures it, so services don't each re-implement these jobs.
>
> **Picture:** a hotel reception: checks your booking, gives you a key card, tells you which floor, and writes it in the book; the rooms don't each have their own reception.

A gateway's jobs, in the usual order: TLS → request id → authentication → rate limit → routing → request/response transformation → retries and timeouts towards the service → logs, metrics and traces. Many add caching, request size limits, CORS and IP allow-lists. A **BFF (backend for frontend)** is a gateway specialised for one client (mobile, web) that also aggregates several service calls into one response.

The program is a tiny gateway with a token check, a per-key limit of 3 requests and longest-prefix routing.

```java
import java.util.*;                                                             // maps and lists

public class Gateway {                                                          // auth, rate limit and routing in one front door
    static Map<String, String> tokens = new TreeMap<>(Map.of("t-asha", "asha", "t-ben", "ben")); // valid tokens -> user
    static Map<String, String> routes = new TreeMap<>(Map.of("/api/orders", "orders-svc", "/api/orders/admin", "admin-svc", "/api", "legacy-svc")); // path prefix -> service
    static Map<String, Integer> used = new TreeMap<>();                         // requests per user in this window
    static int nextId = 1;                                                      // request ids

    static String route(String path) {                                          // longest matching prefix wins
        String best = null;                                                     // best match so far
        for (String p : routes.keySet())                                        // try every prefix
            if ((path.equals(p) || path.startsWith(p + "/")) && (best == null || p.length() > best.length())) best = p; // whole path segments only
        return best == null ? null : routes.get(best);                          // the service, or none
    }                                                                           // end route

    static String handle(String token, String path) {                           // one request through the gateway
        String id = "req-" + nextId++;                                          // a request id for logs and traces
        String user = tokens.get(token);                                        // authenticate
        if (user == null) return id + " 401 unauthenticated";                   // no valid token: stop here, services never see it
        int n = used.merge(user, 1, Integer::sum);                              // count this request for the user
        if (n > 3) return id + " 429 rate limited (" + user + ")";              // over the limit
        String svc = route(path);                                               // pick the backend
        if (svc == null) return id + " 404 no route";                           // nothing matches
        return id + " 200 -> " + svc + " " + path + " user=" + user;            // forwarded with the user identity attached
    }                                                                           // end handle

    public static void main(String[] args) {                                    // a few requests
        System.out.println(handle("t-asha", "/api/orders/42"));                 // orders service
        System.out.println(handle("t-asha", "/api/orders/admin/refunds"));      // the longer prefix wins
        System.out.println(handle("t-asha", "/api/ordersXYZ"));                 // not a whole segment of /api/orders: falls back to /api
        System.out.println(handle("bogus", "/api/orders/1"));                   // bad token
        System.out.println(handle("t-ben", "/health"));                         // no route
        System.out.println(handle("t-ben", "/api/users/7"));                    // second request for ben
        System.out.println(handle("t-ben", "/api/users/8"));                    // third: still allowed
        System.out.println(handle("t-ben", "/api/users/9"));                    // fourth: over the limit of 3
    }                                                                           // end main
}                                                                               // end class
```

```text
req-1 200 -> orders-svc /api/orders/42 user=asha
req-2 200 -> admin-svc /api/orders/admin/refunds user=asha
req-3 200 -> legacy-svc /api/ordersXYZ user=asha
req-4 401 unauthenticated
req-5 404 no route
req-6 200 -> legacy-svc /api/users/7 user=ben
req-7 200 -> legacy-svc /api/users/8 user=ben
req-8 429 rate limited (ben)
```

Things to notice:
- The bad token is rejected **at the edge**, before any service spends work on it.
- Ben's `/health` request got a 404 but still counted towards his limit, because counting happens before routing; that's why his fourth request was limited. Decide deliberately whether unroutable requests count (counting them stops scanners for free).
- `/api/ordersXYZ` doesn't match `/api/orders` because prefixes match whole path segments; naive `startsWith` would send it to the orders service (a classic routing bug).
- The gateway forwards the **verified identity** (a header like `X-User-Id`, or the validated token) to services, which must accept it only from the gateway (mutual TLS or a private network), never from the outside.
- Keep business logic out of the gateway: it should be thin, fast and boring. Common products: AWS API Gateway, Kong, Envoy, NGINX, Apigee.
- The gateway is on every request's path, so it must scale horizontally, have no single instance, and add only a millisecond or two.

## 10. Who are you? Sessions vs tokens
> **In one line:** a session keeps login state on the server and gives the browser a random id; a token (usually a JWT) carries the signed claims itself, so any service can check it without a lookup, but it can't easily be taken back before it expires.
>
> **Picture:** a cloakroom ticket (meaningless number; the attendant looks up your coat) vs a signed visitor badge (shows your name and expiry; any guard can read it, but a lost badge works until it expires).

| | Server-side session | Self-contained token (JWT) |
|---|---|---|
| What the client holds | Random id in an `HttpOnly; Secure; SameSite` cookie | Signed token (cookie or `Authorization: Bearer`) |
| Check per request | Look up the id in a session store (Redis) | Verify the signature and expiry locally |
| Log out / revoke | Delete the session: instant | Hard: wait for expiry, or keep a denylist of token ids |
| Scale | Shared store on every request (~0.5 ms, easy to shard) | No shared state for checks |
| Size | ~32-byte cookie | Often 300 bytes to 1 KB+ per request |
| Best for | Browser apps on one site | Service-to-service calls, mobile, third-party APIs (OAuth) |

Sizing a session store: 10 million active sessions × about 200 bytes = **2 GB**, which fits in one Redis primary with replicas. Sessions are not "unscalable"; they're one fast lookup.

The common hybrid: **short-lived access tokens** (5–15 minutes, JWT, checked locally by every service) plus a **long-lived refresh token** (stored server-side, revocable) to get new ones. Revoking a user takes at most one access-token lifetime, or instantly with a small denylist of token ids (`jti`) kept until they expire.

## 11. JWTs from the inside: build one, then try to break it
> **In one line:** a JWT is `base64url(header).base64url(payload).base64url(signature)`; anyone can read it, but only someone with the key can make a signature that matches; the server must check the signature, pin the algorithm and check the expiry.
>
> **Picture:** a glass envelope with a wax seal: everyone can read the letter inside, but any change breaks the seal.

The program builds an HS256 token (HMAC-SHA256 with a shared secret), verifies it, and tries four attacks or edge cases: changing the role, the `alg: none` trick, an expired token, and a token just past expiry but inside the allowed clock-skew leeway.

```java
import javax.crypto.Mac;                                                        // HMAC
import javax.crypto.spec.SecretKeySpec;                                         // the key
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.security.MessageDigest;                                             // constant-time compare
import java.util.Base64;                                                        // base64url
import java.util.regex.*;                                                       // read the exp claim

public class Jwt {                                                              // HS256 JWT: sign, verify, attack
    static final byte[] KEY = "demo-secret-do-not-use-in-prod-32b".getBytes(StandardCharsets.UTF_8); // shared secret (from a vault in real life)
    static final String HEADER = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";        // the only header we accept
    static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();  // base64url without '=' padding
    static final Base64.Decoder DEC = Base64.getUrlDecoder();                   // and back

    static String b64(String s) { return ENC.encodeToString(s.getBytes(StandardCharsets.UTF_8)); } // text -> base64url

    static byte[] hmac(String data) throws Exception {                          // HMAC-SHA256 over header.payload
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(KEY, "HmacSHA256")); // set up with the key
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));              // 32-byte signature
    }                                                                           // end hmac

    static String sign(String payload) throws Exception {                       // build a token
        String body = b64(HEADER) + "." + b64(payload);                         // header.payload
        return body + "." + ENC.encodeToString(hmac(body));                     // .signature
    }                                                                           // end sign

    static String verify(String token, long now) throws Exception {             // check a token at time 'now' (seconds)
        String[] p = token.split("\\.", -1);                                    // three parts, keep empty ones
        if (p.length != 3) return "reject: not three parts";                    // malformed
        String header = new String(DEC.decode(p[0]), StandardCharsets.UTF_8);   // read the header
        if (!header.equals(HEADER)) return "reject: unexpected header/alg " + header; // pin the algorithm: never trust the token's choice
        byte[] given = DEC.decode(p[2]);                                        // the signature it carries
        if (!MessageDigest.isEqual(given, hmac(p[0] + "." + p[1]))) return "reject: bad signature"; // constant-time comparison
        String payload = new String(DEC.decode(p[1]), StandardCharsets.UTF_8);  // only now trust the claims
        Matcher m = Pattern.compile("\"exp\":(\\d+)").matcher(payload);         // find exp
        if (!m.find()) return "reject: no exp";                                 // require an expiry
        long exp = Long.parseLong(m.group(1)), leeway = 60;                     // allow 60 s of clock skew
        if (now >= exp + leeway) return "reject: expired " + (now - exp) + " s ago"; // too old
        return "accept " + payload;                                             // valid
    }                                                                           // end verify

    public static void main(String[] args) throws Exception {                   // build, then attack
        String payload = "{\"sub\":\"asha\",\"role\":\"user\",\"exp\":1767225600}"; // claims; exp = 1 Jan 2026 00:00 UTC
        String token = sign(payload);                                           // the real token
        System.out.println("token: " + token);                                  // readable by anyone
        String[] p = token.split("\\.");                                        // its parts
        System.out.println("1 valid:      " + verify(token, 1767225000L));      // 10 minutes before expiry
        String evil = p[0] + "." + b64(payload.replace("user", "admin")) + "." + p[2]; // change the role, keep the old signature
        System.out.println("2 tampered:   " + verify(evil, 1767225000L));       // seal broken
        String none = b64("{\"alg\":\"none\",\"typ\":\"JWT\"}") + "." + b64(payload.replace("user", "admin")) + "."; // alg none, no signature
        System.out.println("3 alg none:   " + verify(none, 1767225000L));       // pinned algorithm refuses it
        System.out.println("4 expired:    " + verify(token, 1767225700L));      // 100 s after exp, beyond the 60 s leeway
        System.out.println("5 in leeway:  " + verify(token, 1767225630L));      // 30 s after exp, still inside the leeway
    }                                                                           // end main
}                                                                               // end class
```

```text
token: eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiJhc2hhIiwicm9sZSI6InVzZXIiLCJleHAiOjE3NjcyMjU2MDB9.BBEsaK7G8ayrY-tcSWxgPJcWs0VznV0L3AwlJrpG-Kc
1 valid:      accept {"sub":"asha","role":"user","exp":1767225600}
2 tampered:   reject: bad signature
3 alg none:   reject: unexpected header/alg {"alg":"none","typ":"JWT"}
4 expired:    reject: expired 100 s ago
5 in leeway:  accept {"sub":"asha","role":"user","exp":1767225600}
```

**Dry run of verification for the tampered token:**

| Step | What happens | Result |
|---|---|---|
| Split | header, payload (now says `admin`), old signature | 3 parts |
| Header | `{"alg":"HS256","typ":"JWT"}` equals the pinned header | continue |
| Recompute | HMAC-SHA256(key, header + "." + new payload) | a completely different 32 bytes |
| Compare | given signature vs recomputed, in constant time | **mismatch: reject** |
| Claims | never read | – |

Rules that matter:
- **Pin the algorithm on the server.** Libraries that obeyed the token's own `alg` header accepted `none` (no signature) or were tricked into using a public key as an HMAC secret.
- **Verify before reading claims**, and compare signatures in constant time (`MessageDigest.isEqual`) so timing doesn't leak them.
- **Check `exp`, `iss` (who issued it) and `aud` (who it's for)**: a token for the billing service shouldn't work on the admin service. RFC 7519 allows a small leeway, "usually no more than a few minutes", for clock skew.
- **Don't put secrets in the payload:** it's only base64, not encrypted. Paste `p[1]` into any decoder and you'll see the role and expiry.
- **HS256 vs RS256/ES256:** with HMAC every verifier holds the secret and could mint tokens; with RSA or ECDSA only the auth server holds the private key, and services verify with the public key, published at a JWKS URL and rotated by key id (`kid`). Use asymmetric keys when many services verify.

## 12. OAuth 2.0 and PKCE: "log in with..." safely
> **In one line:** OAuth lets an app get an access token for a user without seeing their password: the user logs in at the authorization server, the app receives a one-time code, and swaps it (plus a PKCE secret only it knows) for tokens.
>
> **Picture:** a hotel valet key: the owner hands the attendant a key that only starts the car and opens no boot, and only to the person holding the matching claim ticket.

The authorization code flow with PKCE (for web, mobile and single-page apps):
1. The app creates a random **code_verifier** and sends its SHA-256 hash, the **code_challenge**, with the login redirect.
2. The user logs in and consents **at the authorization server** (the app never sees the password).
3. The server redirects back with a short-lived, one-time **authorization code**.
4. The app sends the code **plus the original verifier** to the token endpoint.
5. The server hashes the verifier; only if it matches the challenge from step 1 does it issue the **access token** (and refresh token).

An attacker who steals the code from a redirect (a malicious app registered for the same URL scheme, logs, browser history) can't use it without the verifier, which never left the app. RFC 9700 says clients should not use the old **implicit** flow (tokens in the URL) and must not use the **password** grant. The program reproduces RFC 7636's own example.

```java
import java.nio.charset.StandardCharsets;                                       // ASCII bytes
import java.security.MessageDigest;                                             // SHA-256
import java.util.Base64;                                                        // base64url

public class Pkce {                                                             // RFC 7636 appendix B, recomputed
    static String challenge(String verifier) throws Exception {                 // S256: base64url(sha256(verifier))
        byte[] h = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)); // hash the verifier's ASCII
        return Base64.getUrlEncoder().withoutPadding().encodeToString(h);       // 43 characters
    }                                                                           // end challenge

    public static void main(String[] args) throws Exception {                   // the RFC's numbers
        int[] octets = {116, 24, 223, 180, 151, 153, 224, 37, 79, 250, 96, 125, 216, 173, 187, 186, 22, 212, 37, 77, 105, 214, 191, 240, 91, 88, 5, 88, 83, 132, 141, 121}; // 32 random bytes from the RFC
        byte[] raw = new byte[octets.length];                                   // as Java bytes
        for (int i = 0; i < raw.length; i++) raw[i] = (byte) octets[i];         // copy (values over 127 wrap, same bits)
        String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(raw); // step 1: the secret
        String sent = challenge(verifier);                                      // what goes in the login redirect
        System.out.println("verifier  " + verifier);                            // stays in the app
        System.out.println("challenge " + sent);                                // public
        System.out.println("matches RFC 7636: " + sent.equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")); // check against the RFC
        System.out.println("app redeems code with the right verifier:  " + challenge(verifier).equals(sent)); // tokens issued
        System.out.println("thief redeems the stolen code with a guess: " + challenge("guessed-verifier-0000000000000000000000000").equals(sent)); // refused
    }                                                                           // end main
}                                                                               // end class
```

```text
verifier  dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk
challenge E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM
matches RFC 7636: true
app redeems code with the right verifier:  true
thief redeems the stolen code with a guess: false
```

Other OAuth pieces worth naming: the **client credentials** grant for service-to-service calls (no user involved), **scopes** to limit what a token may do (`orders:read`), the **state** parameter (or PKCE) against cross-site request forgery on the redirect, exact **redirect URI** matching, and **OpenID Connect**, which adds an `id_token` (a JWT about who logged in) on top of OAuth.

## 13. Refresh tokens and rotation
> **In one line:** each time a refresh token is used, the server issues a new one and invalidates the old; if an old one is ever used again, someone has a stolen copy, so the server revokes the whole chain.
>
> **Picture:** a single-use bus pass that's swapped for a fresh one at every ride; if a pass that was already swapped turns up, the company cancels every pass in that chain.

RFC 9700 describes this: the server can't tell whether the attacker or the real client presented the old token, so it revokes the active one, and the real user simply logs in again.

```java
import java.util.*;                                                             // maps and sets

public class RefreshRotation {                                                  // rotation with reuse detection
    static Map<String, String> family = new HashMap<>();                        // refresh token -> login session ("family") it belongs to
    static Set<String> used = new HashSet<>(), revoked = new HashSet<>();       // swapped tokens, revoked families
    static int next = 1;                                                        // token counter (random 256-bit values in real life)

    static String login(String fam) { String t = "rt-" + next++; family.put(t, fam); return t; } // first refresh token of a session

    static String refresh(String t) {                                           // swap a refresh token for a new pair
        String fam = family.get(t);                                             // which session is this?
        if (fam == null) return "invalid";                                      // unknown token
        if (revoked.contains(fam)) return "revoked: log in again";              // the whole family is dead
        if (used.contains(t)) { revoked.add(fam); return "REUSE of " + t + ": family " + fam + " revoked"; } // a stolen copy is in play
        used.add(t);                                                            // this token is spent
        String n = "rt-" + next++; family.put(n, fam);                          // its replacement
        return "ok: new access token + " + n;                                   // normal refresh
    }                                                                           // end refresh

    public static void main(String[] args) {                                    // a phone app, and a thief who copied a token
        String r1 = login("phone");                                             // rt-1 after login
        System.out.println("app   refresh " + r1 + ": " + refresh(r1));         // rt-1 -> rt-2
        String stolen = "rt-2";                                                 // malware copies rt-2
        System.out.println("app   refresh rt-2: " + refresh("rt-2"));           // the app refreshes first: rt-2 -> rt-3
        System.out.println("thief refresh " + stolen + ": " + refresh(stolen)); // rt-2 again: reuse detected
        System.out.println("app   refresh rt-3: " + refresh("rt-3"));           // the real app is also logged out
        System.out.println("thief refresh rt-3: " + refresh("rt-3"));           // and so is the thief, for good
    }                                                                           // end main
}                                                                               // end class
```

```text
app   refresh rt-1: ok: new access token + rt-2
app   refresh rt-2: ok: new access token + rt-3
thief refresh rt-2: REUSE of rt-2: family phone revoked
app   refresh rt-3: revoked: log in again
thief refresh rt-3: revoked: log in again
```

The stolen token worked for nobody, and the breach became visible (alert on reuse events). Refresh tokens are **stored hashed** on the server, bound to the client, and have an absolute lifetime (for example 30 days) plus an idle timeout. With rotation, two quick refreshes in parallel (two browser tabs) can look like reuse; servers often allow the just-replaced token for a few seconds of grace.

## 14. May you touch this object? Authorization at scale
> **In one line:** authentication says who you are; authorization must check, on every request, that this user may do this action on this particular object, because the most common API hole is changing an id in the URL and getting someone else's data.
>
> **Picture:** a hotel key card that opens the building, but should open only your room; a door that opens for any guest's card is the bug.

OWASP ranks **broken object level authorization** (BOLA, also called IDOR) first in its API Security Top 10 (2023). The program shows a handler without the ownership check and with it.

```java
import java.util.*;                                                             // maps

public class ObjectAuth {                                                       // GET /orders/{id} with and without an ownership check
    record Order(int id, String owner, String tenant, int amount) {}            // an order row
    static Map<Integer, Order> orders = new TreeMap<>(Map.of(                   // the table
        41, new Order(41, "asha", "acme", 1200),                                // Asha's order
        42, new Order(42, "ben", "acme", 900),                                  // Ben's order, same company
        43, new Order(43, "chen", "globex", 5000)));                            // another company's order

    static String naive(String user, int id) {                                  // trusts the id in the URL
        Order o = orders.get(id);                                               // fetch by id
        return o == null ? "404" : "200 " + o;                                  // anyone logged in can read any order
    }                                                                           // end naive

    static String checked(String user, String tenant, String role, int id) {    // checks the object against the caller
        Order o = orders.get(id);                                               // fetch by id
        if (o == null || !o.tenant().equals(tenant)) return "404";              // other tenants' data: pretend it doesn't exist
        boolean allowed = o.owner().equals(user) || role.equals("support");     // owner, or a support role within the tenant
        return allowed ? "200 " + o : "404";                                    // 404 rather than 403, so ids can't be probed
    }                                                                           // end checked

    public static void main(String[] args) {                                    // Asha changes the id in the URL
        System.out.println("naive   asha 41: " + naive("asha", 41));            // her own order
        System.out.println("naive   asha 42: " + naive("asha", 42));            // Ben's order: leaked
        System.out.println("naive   asha 43: " + naive("asha", 43));            // another company's order: leaked
        System.out.println("checked asha 42: " + checked("asha", "acme", "customer", 42)); // blocked
        System.out.println("checked asha 43: " + checked("asha", "acme", "customer", 43)); // blocked
        System.out.println("checked dev  42: " + checked("dev", "acme", "support", 42));   // support staff of the same tenant: allowed
        System.out.println("checked dev  43: " + checked("dev", "acme", "support", 43));   // but not across tenants
    }                                                                           // end main
}                                                                               // end class
```

```text
naive   asha 41: 200 Order[id=41, owner=asha, tenant=acme, amount=1200]
naive   asha 42: 200 Order[id=42, owner=ben, tenant=acme, amount=900]
naive   asha 43: 200 Order[id=43, owner=chen, tenant=globex, amount=5000]
checked asha 42: 404
checked asha 43: 404
checked dev  42: 200 Order[id=42, owner=ben, tenant=acme, amount=900]
checked dev  43: 404
```

Scaling authorization:
- **Put the check next to the data access**, in one shared function (or in the query itself: `WHERE id = ? AND tenant_id = ?`), never only in the UI or the gateway, which doesn't know who owns order 42.
- **Models:** RBAC (roles: admin, support, customer), ABAC (rules on attributes: same tenant, same region, amount under ₹10,000), and ReBAC (relationships, as in Google's Zanzibar: "user is an editor of folder that contains doc"), used for sharing in Google Drive-like products.
- **Central policy engines** (OPA, Cedar, Zanzibar-style services such as SpiceDB) keep rules in one place; services ask "can user X do Y on Z?" and cache answers briefly.
- **Unguessable ids** (UUIDs) make probing harder, but they're never a substitute for the check.
- **Service-to-service:** services authenticate each other with mutual TLS (often via a service mesh) or client-credential tokens, and each service still checks what the calling service may do.

## 15. Common mistakes
> **In one line:** most API and auth bugs are missing checks (object ownership, signature algorithm, expiry), unsafe retries, and contracts that break clients.
>
> **Picture:** a building with a great front door, but every office door inside left unlocked.

1. **No object-level authorization:** checking that the user is logged in, not that order 42 is theirs (OWASP's number one API risk).
2. **POST without idempotency keys** on payments and orders, so a timeout plus a retry double-charges.
3. **Non-atomic idempotency claims:** two simultaneous retries both "see no key" and both run.
4. **Offset pagination on large, changing lists:** slow deep pages, duplicates and skips.
5. **Breaking changes without a version:** renaming fields, changing types, new enum values crashing old clients.
6. **Trusting the JWT's `alg` header**, not checking `exp`, `aud` or `iss`, or putting secrets in the readable payload.
7. **Long-lived access tokens with no revocation plan** (a stolen token works for days).
8. **Implicit flow or the password grant** instead of authorization code + PKCE.
9. **Refresh tokens stored in plain text, never rotated.**
10. **The N+1 query problem** in ORMs and GraphQL resolvers; no query cost limits.
11. **Business logic in the gateway**, or services trusting identity headers that could come from outside.
12. **Inconsistent errors:** a different shape per endpoint, 200 with `{"error": ...}`, no request id to quote to support.

## 16. Every-corner checklist
> **In one line:** questions to answer before you call an API designed.
>
> **Picture:** a pilot's walk-around before take-off.

- [ ] Resources and URLs named as nouns; methods used for their meaning; consistent status codes and one error shape with a request id?
- [ ] Which operations are retried, and do all non-idempotent ones take an idempotency key (atomic claim, stored result, expiry, scoped per account)?
- [ ] Pagination by opaque cursor on a unique ordered key; page size caps; how totals are shown?
- [ ] Versioning strategy, compatibility rules (additive only), deprecation and sunset process with usage per client?
- [ ] REST, gRPC or GraphQL, and why? Schema as the contract (OpenAPI, `.proto`, GraphQL SDL)?
- [ ] N+1 avoided (batching, joins); GraphQL depth and cost limits?
- [ ] Gateway: TLS, request ids, authentication, rate limits, routing by whole path segments, timeouts, logs, metrics and traces; no business logic?
- [ ] Sessions or tokens? Access-token lifetime, refresh rotation, revocation path, logout everywhere?
- [ ] JWT checks: pinned algorithm, signature, `exp` with small leeway, `iss`, `aud`; keys rotated via `kid`/JWKS?
- [ ] OAuth: authorization code + PKCE (S256), exact redirect URIs, scopes, client credentials for services?
- [ ] Authorization on every object access (tenant and owner in the query), RBAC/ABAC/ReBAC model, central policy?
- [ ] Service-to-service identity (mutual TLS, service tokens) and least privilege?
- [ ] Security limits: login and OTP limits, request size limits, input validation?

## 17. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Which HTTP methods are idempotent?**
GET, HEAD, OPTIONS (safe ones), PUT and DELETE, per RFC 9110. POST isn't; PATCH isn't guaranteed. For POSTs that must be retried, use idempotency keys.

**Q2. How do idempotency keys work?**
The client sends a unique key (a UUID) per operation. The server atomically claims it, does the work, stores the response under it, and replays that response for retries; a reused key with different parameters is rejected; keys expire (Stripe: after at least 24 hours).

**Q3. Offset or cursor pagination?**
Cursor for large or changing lists: stable (no duplicates or skips) and fast at any depth because it seeks by index. Offset only for small, static lists or when users need page numbers.

**Q4. REST vs gRPC vs GraphQL?**
REST for public and browser APIs and caching; gRPC for internal low-latency calls with typed contracts and streaming (the record went from 32 bytes of JSON to 10 of protobuf); GraphQL when varied clients need different shapes, with care for N+1 and query cost.

**Q5. How do you evolve an API?**
Additive changes only within a version; clients ignore unknown fields; breaking changes go to a new version (URL or header); deprecate with headers, usage tracking and outreach before sunset.

**Q6. What does an API gateway do?**
TLS, request ids, authentication, rate limiting, routing, transformations, timeouts, and observability for all services in one place; it stays thin and horizontally scaled.

**Q7. Sessions or JWTs?**
Sessions: random id, state in a store, instant revocation, one lookup (10M sessions ≈ 2 GB). JWTs: verified locally, no lookup, hard to revoke. Common answer: short-lived JWT access tokens plus revocable, rotating refresh tokens.

**Q8. How do you validate a JWT?**
Pin the expected algorithm, verify the signature in constant time, then check `exp` (small leeway), `iss`, `aud`. Never trust the token's own `alg`; never put secrets in the payload.

**Q9. Why PKCE?**
The app hashes a random verifier into a challenge at login, and must present the verifier to redeem the code; a stolen code alone is useless. It's required practice for public clients (mobile, single-page apps) and recommended for all.

**Q10. How do you revoke access quickly with JWTs?**
Short access-token lifetimes (5–15 minutes), refresh token rotation with server-side revocation, and a denylist of `jti`s for urgent cases, kept only until each token's expiry.

**Q11. What's BOLA/IDOR and how do you prevent it?**
Changing an object id in the request to access someone else's data. Check ownership and tenant on every data access, ideally in the query (`WHERE id = ? AND tenant_id = ?`), and return 404 for objects the caller may not see.

**Q12. How do services authenticate each other?**
Mutual TLS (often via a service mesh, with short-lived certificates) or OAuth client-credentials tokens; plus authorization of which service may call which endpoint.

## 18. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for API trouble.

1. **Customers were charged twice after a network blip.** POST without idempotency keys; add client-generated keys, an atomic claim and stored responses, and make the SDK retry with the same key.
2. **Two retries with the same key arrived together and both charged.** The claim wasn't atomic; use `SET NX` or a unique constraint, and return 409 to the second while the first runs.
3. **An infinite-scroll feed shows the same posts twice.** Offset pagination with new posts arriving; switch to a cursor on `(created_at, id)`.
4. **Page 10,000 of the admin order list takes 8 seconds.** Deep `OFFSET`; use keyset/cursor pagination, or filters that narrow the set.
5. **A mobile app version from two years ago crashes after a release.** A breaking change (a new enum value or removed field); add tolerant parsing to clients, keep the API additive, and test against old client versions.
6. **The product page makes 14 API calls on a slow mobile network.** Add a BFF or GraphQL layer that aggregates them into one response.
7. **The GraphQL endpoint's database load jumped 10× after a new screen.** N+1 resolvers; add DataLoader batching, and query cost limits.
8. **Internal services spend 30% of CPU parsing JSON.** Move hot internal paths to gRPC/protobuf.
9. **A security researcher read other customers' invoices by changing the number in the URL.** BOLA; add ownership and tenant checks at the data layer for every endpoint, add tests for cross-tenant access, and audit the logs.
10. **A JWT library upgrade let a token with `"alg":"none"` through.** Pin algorithms in configuration; add tests with tampered, `none`, wrong-key and expired tokens.
11. **An employee left, but their token kept working for 12 hours.** Long-lived access tokens; shorten to 10 minutes, revoke refresh tokens at offboarding, add a `jti` denylist for emergencies.
12. **A user's laptop was infected and their refresh token copied.** Rotation with reuse detection revokes the family on first reuse, alerts, and forces re-login.
13. **Users of your "Log in with" integration on Android had codes intercepted by a malicious app.** Use the authorization code flow with PKCE (S256); exact redirect URIs; never the implicit flow.
14. **The gateway sends `/api/ordersexport` to the orders service by mistake.** Prefix matching on raw strings; match whole path segments and add routing tests.

## 19. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `IdempotencyKeys`, add an expiry: keys older than 24 "hours" (a fake clock) are removed, and show what a late retry does.
2. In `Pagination`, delete post 8 between pages instead of adding posts. What does each reader miss?
3. In `ProtoBytes`, encode id = 300 and age = 1. How many bytes does each varint take?
4. In `NPlusOne`, make 1,000 posts by 50 authors. Count queries both ways.
5. In `Gateway`, add a route `/api/orders/{id}/invoice` to a billing service. Does longest-prefix routing still work?
6. In `Jwt`, add `aud` and reject tokens meant for another service.
7. In `Jwt`, sign a token with a different secret and verify it with the real one.
8. In `Pkce`, generate your own 32 random bytes with `SecureRandom` and confirm the challenge length is always 43.
9. In `RefreshRotation`, add a 5-second grace period for the just-replaced token. When does reuse detection still trigger?
10. In `ObjectAuth`, write the check as a single query condition and add an "admin of all tenants" role.
11. Practice set: `day-08-practice-problems.md`.

## 20. Quick revision
> **In one line:** the whole day in a few lines.
>
> **Picture:** the back of a postcard.

- Nouns for resources, methods for actions; GET/PUT/DELETE are idempotent, POST isn't; one error shape with a request id.
- Idempotency keys: atomic claim, stored response replayed, different parameters rejected, expiry (Stripe: 24 h or more).
- Cursor pagination: stable and fast at any depth; offset showed 8 and 7 twice after two new posts.
- Additive changes only; version breaking changes; deprecate with usage tracking.
- REST for public, gRPC for internal (32 → 10 bytes), GraphQL for varied clients; batch away N+1 (11 queries → 2).
- Gateway: TLS, ids, auth, limits, routing by whole segments, observability; no business logic.
- Sessions revoke instantly; JWTs verify locally. Use short access tokens and rotating refresh tokens.
- JWT: pin the algorithm, verify the signature in constant time, check exp/iss/aud; the payload is readable.
- OAuth: authorization code + PKCE (S256); no implicit flow, no password grant.
- Authorize every object access by owner and tenant; return 404 to hide what isn't yours.

---

**Next:** [Day 9: observability and reliability](day-09-observability-reliability.md): metrics, logs and traces, SLIs, SLOs and error budgets, timeouts and retries, circuit breakers, bulkheads and graceful degradation.
