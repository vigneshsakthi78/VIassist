# Backend Day 15: REST API Best Practices (resources and status codes, idempotency, DTOs and mapping, PATCH, pagination, sorting, filtering, versioning, ETags, OpenAPI, JSON conventions)

**Goal:**
- Design URLs, methods and status codes the way experienced API designers do, and know *why* each rule exists.
- Make writes safe to retry (idempotency, `Idempotency-Key`), and protect updates from lost writes with ETags and `If-Match`.
- Keep entities out of your API: DTOs, mapping, mass-assignment protection, and a PATCH that tells "absent" from "null".
- Page, sort and filter large collections correctly: offset vs keyset pagination on a real database, sort whitelists and stable tie-breakers.
- Version an API with Spring Framework 7's built-in API versioning, and describe it with OpenAPI (springdoc).

**How this was verified, honestly:**
- **Spring Boot, Spring Data and springdoc are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework`, `io.swagger` or `tools.jackson` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Spring Framework 7 reference ("API Versioning", "Mapping Requests: API Version", "HTTP Caching"), the Spring Boot 4 reference ("Servlet Web Applications": `spring.mvc.apiversion.*`, Jackson 3), the Spring Data Commons reference ("Web support": `Pageable`, `Sort`, `PagedModel`) and springdoc-openapi's documentation (3.x for Boot 4), all read on 4 Dec 2026, plus the HTTP RFCs (9110 semantics, 9457 problem details, 5789 PATCH, 7396 JSON Merge Patch).
- What *was* run with JDK 21: small plain-Java versions of each mechanism (an idempotency-key store, a reflection binder showing mass assignment, a merge-patch mapper, a sort whitelist, the Spring 7 version-selection rule, an OpenAPI generator), offset vs keyset pagination on **real SQLite** through the teaching JDBC driver from [Day 5](day-05-jdbc.md), and a complete ETag/`If-Match` API on the JDK's HTTP server bound to **127.0.0.1** on an OS-chosen port, stopped in `finally`. In total, 10 programs were run and their real output is pasted under them; 4 Spring/springdoc/MapStruct snippets (and the configuration files) are marked not run.

---

## 1. Simple explanation
> **In one line:** a good REST API is a set of nouns (resources) that clients change with a few standard verbs, answering with honest status codes, so any client can guess how it works and can safely retry when the network fails.
>
> **Picture:** a well-run post office: every counter has a clear sign (the URL), there are only a handful of forms (GET, POST, PUT, PATCH, DELETE), every reply slip uses the same printed codes, and handing in the same numbered form twice never sends two parcels.

Days 6, 7, 10 and 13 showed *how* HTTP and Spring MVC work. Today is about *taste*: the rules that make an API pleasant to use and hard to misuse.

- **URLs name things, methods say what to do.** `POST /orders` creates an order; `POST /createOrder` is a remote procedure call wearing a URL.
- **Status codes are part of the contract.** `201 Created` with a `Location` header, `204 No Content`, `404`, `409 Conflict`, `412 Precondition Failed`, `422`: each tells the client what to do next without reading prose.
- **Networks fail halfway.** A client that never got the response doesn't know if the order was placed. `PUT` and `DELETE` are safe to repeat by definition; `POST` needs an idempotency key.
- **Your database schema is not your API.** Returning JPA entities leaks columns, invites lazy-loading surprises and lets clients set fields they shouldn't. DTOs are the public shape; mapping is the price, and it is worth paying.
- **Lists grow.** Every collection endpoint needs paging, a maximum page size, a stable sort and filters, or it will one day return a million rows.
- **APIs live for years.** Versioning, deprecation headers and an OpenAPI description let you change things without breaking the apps already in your users' pockets.

## 2. Key definitions
> **In one line:** the vocabulary of API design: resources, representations, safety, idempotency, DTOs, pagination styles, versions, validators and contracts.
>
> **Picture:** the glossary page at the back of a building code: short, precise meanings so everyone argues about the same thing.

| Term | Meaning |
|---|---|
| Resource | A thing the API exposes, named by a URL: `/orders/42`, `/orders/42/lines`. |
| Representation | The bytes sent for a resource (usually JSON), chosen by content negotiation (`Accept`, `Content-Type`). |
| Safe method | Doesn't change server state: `GET`, `HEAD`, `OPTIONS`. Crawlers and caches may call it freely. |
| Idempotent method | Repeating it has the same effect on the server as doing it once: `GET`, `PUT`, `DELETE` (and the safe ones). `POST` and `PATCH` are not idempotent by definition. |
| Idempotency key | A client-chosen unique id sent with a `POST` (`Idempotency-Key` header) so the server can recognise a retry and return the first result instead of acting twice. |
| DTO | Data Transfer Object: a class (usually a Java `record`) that is exactly the JSON shape of one request or response, separate from the entity. |
| Mass assignment (over-posting) | A client sets fields it shouldn't (`"role": "ADMIN"`, `"price": 1`) because the server binds JSON straight onto an entity. |
| JSON Merge Patch | RFC 7396 PATCH format: send only the fields to change; `null` means "remove/clear", an absent field means "leave as is". Media type `application/merge-patch+json`. |
| Offset pagination | `?page=3&size=20` → `LIMIT 20 OFFSET 60`. Simple, jumpable, slow for deep pages and unstable when rows are inserted. |
| Keyset (cursor) pagination | "Give me 20 after the last one I saw": `WHERE (created_at, id) < (?, ?) ORDER BY created_at DESC, id DESC LIMIT 20`. Fast and stable, but no "jump to page 50". |
| `Page` vs `Slice` | Spring Data: a `Page` knows the total (runs an extra `count` query); a `Slice` only knows whether there is a next one (fetches `size + 1` rows). |
| Stable sort | A sort whose order is fully determined: always end with a unique column (`id`) so ties can't swap between pages. |
| API version | A label (`1.2`) chosen by the client via path, header, query parameter or media type, which selects behaviour. Spring Framework 7 supports this in `@RequestMapping(version = ...)`. |
| ETag | A validator for one representation's version (`ETag: "v7"`). `If-None-Match` on GET → `304 Not Modified`; `If-Match` on PUT/PATCH/DELETE → `412 Precondition Failed` if it changed. |
| OpenAPI | A machine-readable description (JSON/YAML) of every endpoint, parameter and schema. springdoc generates it from Spring controllers at `/v3/api-docs` and serves Swagger UI at `/swagger-ui.html`. |
| HATEOAS | Responses that carry links to related actions (`"_links": {"cancel": ...}`). The "level 3" of REST maturity; useful, rarely required. |

## 3. A REST controller done right in Spring Boot (not run: Spring isn't installed)
> **In one line:** records for request and response DTOs, `@Valid` on input, a service that returns DTOs, `ResponseEntity` for status codes and headers, `Pageable` with limits, and problem details for errors.
>
> **Picture:** a shop counter with a fixed set of order forms in, printed receipts out, and the stockroom (entities) kept behind a closed door.

```java
// not run
package com.example.shop.order.api;                                             // the API layer: DTOs + controller

import jakarta.validation.Valid;                                                // Bean Validation trigger (Day 13)
import jakarta.validation.constraints.*;                                        // constraints
import java.math.BigDecimal;                                                    // money, never double
import java.net.URI;                                                            // the Location header
import java.time.Instant;                                                       // timestamps in UTC
import java.util.List;                                                          // lists
import org.springframework.data.domain.*;                                       // Pageable, Sort, Page
import org.springframework.data.web.PageableDefault;                            // default page size and sort
import org.springframework.data.web.PagedModel;                                 // stable JSON for pages (Spring Data 3.3+)
import org.springframework.http.*;                                              // ResponseEntity, HttpStatus
import org.springframework.web.bind.annotation.*;                               // the MVC annotations
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;     // build the new resource's URL

record CreateOrderRequest(                                                      // what a client may send: nothing else
        @NotBlank String customerId,                                            // required
        @NotEmpty List<@Valid LineRequest> lines) {}                            // at least one line, each validated
record LineRequest(@NotBlank String sku, @Positive int quantity) {}             // no price: the server decides prices
record OrderResponse(String id, String status, BigDecimal total, Instant createdAt) {} // what a client sees
record OrderSummary(String id, String status, BigDecimal total) {}             // a smaller shape for lists

@RestController                                                                 // JSON in, JSON out
@RequestMapping("/api/orders")                                                  // plural noun, no verbs
class OrderController {                                                         // the HTTP adapter only
    private final OrderService service;                                         // business logic lives elsewhere

    OrderController(OrderService service) { this.service = service; }           // constructor injection

    @PostMapping                                                                // create
    ResponseEntity<OrderResponse> create(@Valid @RequestBody CreateOrderRequest req, // validated body
            @RequestHeader(name = "Idempotency-Key", required = false) String key) { // safe retries (section 5)
        OrderResponse created = service.create(req, key);                       // the service returns a DTO
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()         // /api/orders
                .path("/{id}").buildAndExpand(created.id()).toUri();            // /api/orders/{id}
        return ResponseEntity.created(location).body(created);                  // 201 + Location + body
    }                                                                           // end create

    @GetMapping("/{id}")                                                        // read one
    ResponseEntity<OrderResponse> get(@PathVariable String id) {                // the id from the URL
        OrderResponse o = service.find(id);                                     // throws OrderNotFound -> 404 via advice (Day 13)
        return ResponseEntity.ok().eTag(o.id() + "-" + o.status()).body(o);    // 200 with a validator (section 11)
    }                                                                           // end get

    @GetMapping                                                                 // read many
    PagedModel<OrderSummary> list(@RequestParam(required = false) String status, // optional filter
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) { // defaults
        return new PagedModel<>(service.list(status, pageable));                // {"content": [...], "page": {...}}
    }                                                                           // end list

    @PostMapping("/{id}/cancellation")                                          // an action as a sub-resource
    ResponseEntity<Void> cancel(@PathVariable String id) {                      // no body needed
        service.cancel(id);                                                     // 409 if already shipped (advice)
        return ResponseEntity.noContent().build();                              // 204
    }                                                                           // end cancel

    @DeleteMapping("/{id}")                                                     // delete
    ResponseEntity<Void> delete(@PathVariable String id) {                      // idempotent by definition
        service.delete(id);                                                     // deleting twice is not an error
        return ResponseEntity.noContent().build();                              // 204 both times
    }                                                                           // end delete
}                                                                               // end class
```

```properties
# not run: application.properties for the API above (Spring Boot 4)
# cap what a client can ask for (default 2000)
spring.data.web.pageable.max-page-size=100
# render Page as the stable PagedModel shape everywhere
spring.data.web.pageable.serialization-mode=via-dto
# RFC 9457 problem details for MVC's own errors (Day 13)
spring.mvc.problemdetails.enabled=true
# API versions from a header (section 10)
spring.mvc.apiversion.use.header=API-Version
spring.mvc.apiversion.default=1.0
```

What each choice buys you:
- **Records as DTOs**: immutable, `equals`/`toString` for free, and Jackson 3 (Boot 4's default JSON library, package `tools.jackson`) binds them through their canonical constructor.
- **No price in `LineRequest`**: a client can't set what it shouldn't; the server looks up prices.
- **`ResponseEntity.created(location)`**: the client learns the new URL from the response, not by guessing.
- **`PagedModel`, not `Page`**: Spring Data warns that `PageImpl` is a domain type whose JSON may change between versions; `PagedModel` gives a stable `{"content", "page": {"size", "totalElements", "totalPages", "number"}}` shape.
- **`max-page-size`**: `?size=1000000` is capped. Spring Data's `Pageable` resolver uses `page` (0-based, default 0), `size` (default 20) and `sort=property,asc|desc`.
- **The controller only translates HTTP**: no repository calls, no entity in sight. That's what lets you test it with `@WebMvcTest` (Day 17).

## 4. Designing URLs and choosing status codes
> **In one line:** plural nouns for collections, ids for members, sub-resources for ownership, a sub-resource or a state field for actions, and the most specific honest status code for every outcome.
>
> **Picture:** street addresses: city → street → house number. You never live at "walk-to-the-bakery Street".

**URL rules that hold up:**

| Do | Don't | Why |
|---|---|---|
| `GET /orders`, `POST /orders` | `GET /getOrders`, `POST /orders/create` | The method already says the verb. |
| `GET /orders/42` | `GET /orders?id=42` | A member has its own address (cacheable, linkable). |
| `GET /customers/7/orders` | `GET /orders/byCustomer/7` | Ownership reads as a path; keep nesting to one level. |
| `POST /orders/42/cancellation` or `PATCH /orders/42 {"status":"CANCELLED"}` | `POST /cancelOrder?id=42` | Actions become a resource or a state change. |
| `GET /orders?status=PAID&sort=createdAt,desc` | `GET /orders/paid/sorted-by-date` | Filters, sorting and paging are query parameters. |
| lower-case, hyphens: `/order-lines` | `/orderLines`, `/Order_Lines` | URLs are case-sensitive; hyphens read best. |
| `/api/...` prefix, stable ids (UUID or opaque strings) | exposing auto-increment ids for public resources | Sequential ids leak volume and invite guessing. |

**Status codes you should be able to justify in an interview:**

| Code | When | Client's next step |
|---|---|---|
| 200 OK | Read or update succeeded, body returned | Use the body |
| 201 Created | `POST` created a resource; send `Location` | Follow `Location` if needed |
| 202 Accepted | Work queued (long report, export); send a status URL | Poll the status URL |
| 204 No Content | Success, nothing to return (`DELETE`, actions) | Nothing |
| 301/308 | Resource moved permanently (308 keeps the method) | Update the bookmark |
| 304 Not Modified | Conditional `GET`, nothing changed | Use the cached copy |
| 400 Bad Request | Malformed JSON, wrong type, missing required header/version | Fix the request |
| 401 Unauthorized | Not authenticated (no or bad credentials) | Log in, send a token |
| 403 Forbidden | Authenticated but not allowed | Don't retry; ask for access |
| 404 Not Found | No such resource (or hidden on purpose) | Check the id |
| 405 Method Not Allowed | Path exists, method doesn't; send `Allow` | Use an allowed method |
| 406 / 415 | Can't produce the `Accept` type / can't read the `Content-Type` | Change the header |
| 409 Conflict | State conflict: duplicate unique key, cancelling a shipped order, idempotency key reused with a different body | Re-read, then decide |
| 412 Precondition Failed | `If-Match` ETag no longer current | Re-read, merge, retry |
| 422 Unprocessable Content | Well-formed but semantically invalid (many APIs use 400 for validation; pick one and be consistent) | Fix the values |
| 428 Precondition Required | You require `If-Match` and it was missing | Send `If-Match` |
| 429 Too Many Requests | Rate limited; send `Retry-After` | Wait, then retry |
| 500 / 503 | Server bug / temporarily unavailable (send `Retry-After` on 503) | Retry later (idempotent requests only, or with a key) |

Two rules that prevent most arguments: **4xx means the client can fix it, 5xx means the server must**, and **never return 200 with `{"error": ...}` in the body**, because monitoring, retries, caches and client libraries all read the status code, not your prose.

## 5. Safe retries: idempotency and the `Idempotency-Key` header
> **In one line:** `GET`, `PUT` and `DELETE` can be repeated safely by definition, but a retried `POST` creates a second order unless the client sends a unique key that the server remembers along with the first response.
>
> **Picture:** a numbered raffle ticket at a bakery counter: if you hand in ticket 41 twice, the baker gives you the same bag again instead of baking a second cake.

Why it matters: the client sends `POST /orders`, the server creates order 1, and the response is lost (timeout, mobile network, load balancer reset). The client can't tell "never arrived" from "done but the reply was lost". Retrying is the only sane choice, so the server must make retries harmless.

How the server handles a key (the pattern used by Stripe and described in the IETF `Idempotency-Key` draft):
1. No record of the key → store `{key, fingerprint of the body, IN_PROGRESS}`, do the work, store the response (status and body).
2. Key seen, same body, finished → **replay** the stored response without doing anything.
3. Key seen, **different** body → `409 Conflict` (or 422): the client reused a key by mistake.
4. Key seen, still in progress (the first request is still running) → `409 Conflict`; the client retries a bit later.
5. Keys expire after a while (24 hours is common), and the record is written in the **same transaction** as the order, so a crash can't leave one without the other.

```java
import java.util.*;                                                             // collections

public class IdempotencyKeys {                                                  // a POST endpoint that tolerates retries
    record Resp(int status, String body) {}                                     // what the client receives
    record KeyRecord(String fingerprint, Resp response) {}                      // response == null: still in progress

    static Map<String, String> orders = new LinkedHashMap<>();                  // the orders table: id -> body
    static Map<String, KeyRecord> keys = new HashMap<>();                       // the idempotency table
    static int nextId = 1;                                                      // id generator

    static Resp create(String body) {                                           // the real work
        String id = "o" + nextId++;                                             // a new id
        orders.put(id, body);                                                   // insert
        return new Resp(201, "{\"id\":\"" + id + "\"," + body.substring(1));    // 201 with the new order
    }                                                                           // end create

    static Resp post(String key, String body, boolean crashBeforeFinishing) {   // POST /orders
        if (key == null) return create(body);                                   // no key: every call creates
        KeyRecord rec = keys.get(key);                                          // seen before?
        if (rec != null) {                                                      // yes
            if (!rec.fingerprint().equals(body)) return new Resp(409, "key reused with a different body"); // a client bug
            if (rec.response() == null) return new Resp(409, "a request with this key is still in progress"); // concurrent retry
            return new Resp(rec.response().status(), rec.response().body() + " (replayed)"); // the stored answer
        }                                                                       // end seen
        keys.put(key, new KeyRecord(body, null));                               // claim the key: IN_PROGRESS
        if (crashBeforeFinishing) return new Resp(0, "(still running)");        // simulate a slow first request
        Resp r = create(body);                                                  // do the work once
        keys.put(key, new KeyRecord(body, r));                                  // remember the answer (same transaction in real life)
        return r;                                                               // the first answer
    }                                                                           // end post

    static Resp put(String id, String body) {                                   // PUT /orders/{id}: replace
        boolean existed = orders.containsKey(id);                               // created or replaced?
        orders.put(id, body);                                                   // the same end state every time
        return new Resp(existed ? 200 : 201, body);                             // status may differ, state doesn't
    }                                                                           // end put

    static void show(String label, Resp r) {                                    // one line per call
        System.out.printf("%-38s -> %d %s | orders=%s%n", label, r.status(), r.body(), orders.keySet()); // status, body, table
    }                                                                           // end show

    public static void main(String[] args) {                                    // entry point
        String pen = "{\"item\":\"pen\",\"qty\":1}", ink = "{\"item\":\"ink\",\"qty\":2}"; // two request bodies
        show("POST no key (response lost)", post(null, pen, false));           // the first attempt
        show("POST no key (client retries)", post(null, pen, false));          // duplicate order!
        orders.clear(); nextId = 1;                                             // start again, with keys this time
        show("POST key=k1 (response lost)", post("k1", pen, false));           // creates o1
        show("POST key=k1 (client retries)", post("k1", pen, false));          // replayed, nothing created
        show("POST key=k1 with a different body", post("k1", ink, false));     // 409
        show("POST key=k2 (first still running)", post("k2", ink, true));      // claims k2, doesn't finish
        show("POST key=k2 (impatient retry)", post("k2", ink, false));         // 409 in progress
        show("PUT /orders/o9 (first time)", put("o9", ink));                   // created
        show("PUT /orders/o9 (retry)", put("o9", ink));                        // same state
    }                                                                           // end main
}                                                                               // end class
```

```text
POST no key (response lost)            -> 201 {"id":"o1","item":"pen","qty":1} | orders=[o1]
POST no key (client retries)           -> 201 {"id":"o2","item":"pen","qty":1} | orders=[o1, o2]
POST key=k1 (response lost)            -> 201 {"id":"o1","item":"pen","qty":1} | orders=[o1]
POST key=k1 (client retries)           -> 201 {"id":"o1","item":"pen","qty":1} (replayed) | orders=[o1]
POST key=k1 with a different body      -> 409 key reused with a different body | orders=[o1]
POST key=k2 (first still running)      -> 0 (still running) | orders=[o1]
POST key=k2 (impatient retry)          -> 409 a request with this key is still in progress | orders=[o1]
PUT /orders/o9 (first time)            -> 201 {"item":"ink","qty":2} | orders=[o1, o9]
PUT /orders/o9 (retry)                 -> 200 {"item":"ink","qty":2} | orders=[o1, o9]
```

**Dry run** of the key-`k1` calls (the table rows are the two dictionaries after each call):

| Call | `keys.get("k1")` before | Branch | `keys["k1"]` after | `orders` after | Response |
|---|---|---|---|---|---|
| 1st `POST k1 pen` | none | claim, create, store | `{pen, 201 o1}` | `o1` | 201 `{"id":"o1",...}` |
| retry `POST k1 pen` | `{pen, 201 o1}` | same body, finished → replay | unchanged | `o1` | 201 same body + "(replayed)" |
| `POST k1 ink` | `{pen, 201 o1}` | different body | unchanged | `o1` | 409 key reused |

The corners to remember:
- **Store the response, not just "seen"**: the retry must get the same `201` and the same id, or the client can't continue.
- **Fingerprint the body** so a reused key with a different request is an error, not a silent wrong replay.
- **Claim the key before doing the work** (a unique row inserted first). Two concurrent retries then can't both create an order: the second one hits the unique constraint and gets `409`.
- **`PUT` is idempotent in effect, not in status**: the first call may answer `201`, the retry `200`, but the stored order is identical. `DELETE` likewise: `204` then `204` or `404`; both are fine, as long as nothing else is deleted.
- **`PATCH` can be idempotent** (`{"status": "PAID"}`) or not (`{"op": "increment", "qty": 1}`); don't promise what the format can't keep.

## 6. DTOs vs entities: why the API gets its own classes
> **In one line:** binding JSON straight onto an entity lets clients set fields they must not touch, and serialising an entity leaks columns and triggers lazy loading; a DTO per use case fixes all three.
>
> **Picture:** a hotel guest form asks for your name and dates. It does not have a box for "room rate" or "manager approval", even though the hotel's own records do.

Four problems appear the day you expose an entity:
1. **Mass assignment (over-posting).** A binder copies *every* JSON field that matches a property. If `User` has `role` and `credit`, a client can send them.
2. **Leaking.** `passwordHash`, internal flags, audit columns and soft-delete markers end up in responses.
3. **Lazy loading in the view.** Jackson calls every getter; a lazy collection either runs N queries (open-in-view) or throws `LazyInitializationException` (Day 14).
4. **Coupling.** Renaming a column renames a JSON field and breaks every client. A DTO lets the schema and the API change separately.

The program below uses a deliberately naive reflection binder (what "bind JSON to the entity" amounts to) and an explicit DTO mapping:

```java
import java.lang.reflect.*;                                                     // reflection
import java.util.*;                                                             // collections

public class MassAssignment {                                                   // over-posting and leaking, then the DTO fix
    static class User {                                                         // the entity: everything the database stores
        String name = "Asha"; String email = "asha@shop.in";                    // profile fields
        String role = "CUSTOMER"; int credit = 0;                               // fields only the server may change
        String passwordHash = "$2a$10$abc...";                                  // a secret
    }                                                                           // end User

    record UpdateProfileRequest(String name, String email) {}                   // the only fields a client may send
    record UserResponse(String name, String email) {}                           // the only fields a client may see

    static void bindEverything(Object target, Map<String, Object> json) throws Exception { // the naive binder
        for (Map.Entry<String, Object> e : json.entrySet()) {                   // each JSON field
            Field f = target.getClass().getDeclaredField(e.getKey());           // a matching property? (throws if not)
            f.set(target, e.getValue());                                        // copy it, whatever it is
        }                                                                       // end fields
    }                                                                           // end bindEverything

    static String toJson(Object o) throws Exception {                           // a naive serialiser: every field, sorted
        Field[] fs = o.getClass().getDeclaredFields();                          // all fields
        Arrays.sort(fs, Comparator.comparing(Field::getName));                  // a fixed order
        StringJoiner j = new StringJoiner(",", "{", "}");                       // the object
        for (Field f : fs) j.add("\"" + f.getName() + "\":\"" + f.get(o) + "\""); // name: value
        return j.toString();                                                    // done
    }                                                                           // end toJson

    public static void main(String[] args) throws Exception {                   // entry point
        Map<String, Object> attack = new LinkedHashMap<>();                     // what a curious client sends
        attack.put("name", "Asha K"); attack.put("role", "ADMIN"); attack.put("credit", 100000); // a normal change plus two extras

        User u1 = new User();                                                   // entity binding
        bindEverything(u1, attack);                                             // PUT /users/me with the entity as @RequestBody
        System.out.println("entity binding, stored:   role=" + u1.role + " credit=" + u1.credit); // promoted!
        System.out.println("entity as response:       " + toJson(u1));          // the hash leaks

        User u2 = new User();                                                   // DTO binding
        UpdateProfileRequest req = new UpdateProfileRequest((String) attack.get("name"), (String) attack.get("email")); // Jackson fills only these
        if (req.name() != null) u2.name = req.name();                           // explicit mapping: name
        if (req.email() != null) u2.email = req.email();                        // explicit mapping: email
        System.out.println("DTO binding, stored:      role=" + u2.role + " credit=" + u2.credit); // untouched
        System.out.println("DTO as response:          " + new UserResponse(u2.name, u2.email)); // only public fields
    }                                                                           // end main
}                                                                               // end class
```

```text
entity binding, stored:   role=ADMIN credit=100000
entity as response:       {"credit":"100000","email":"asha@shop.in","name":"Asha K","passwordHash":"$2a$10$abc...","role":"ADMIN"}
DTO binding, stored:      role=CUSTOMER credit=0
DTO as response:          UserResponse[name=Asha K, email=asha@shop.in]
```

In Spring the "extra fields" in a DTO request are simply ignored by default (Spring's Jackson setup turns `FAIL_ON_UNKNOWN_PROPERTIES` off for the mapper behind `@RequestBody`), which is exactly what you want here; turn it on (`spring.jackson.deserialization.fail-on-unknown-properties=true`) if you'd rather reject typos with a 400.

**How many DTOs?** One per *use case shape*, not one per entity: `CreateOrderRequest`, `OrderResponse`, `OrderSummary` (lists), `CancelOrderRequest`. Reusing one "OrderDto" for create, update and read slowly reintroduces every problem above (an `id` the client sets on create, a `status` it sets on update).

## 7. Mapping, and a PATCH that knows "absent" from "null"
> **In one line:** write mappers as small explicit functions (or generate them with MapStruct), and for partial updates use JSON Merge Patch, where an absent field means "keep" and `null` means "clear"; a "copy if not null" mapper can't clear anything.
>
> **Picture:** correcting a form with a pen: leaving a box alone keeps the old answer, drawing a line through it erases it. A mapper that only sees "box filled or not" can never erase.

**Mapping options:**

| Option | Good | Watch out |
|---|---|---|
| Hand-written static methods (`OrderMapper.toResponse(order)`) | Obvious, debuggable, no magic | Boilerplate; a new field can be forgotten (a test catches it) |
| MapStruct (`@Mapper interface OrderMapper { OrderResponse toResponse(Order o); }`) | Generated at compile time, plain Java, fast; warns about unmapped target fields | An annotation processor; complex rules end up in annotations |
| ModelMapper / reflection mappers | Little code | Runtime reflection, silent surprises (wrong field matched by name), slow |
| Constructor/record projections from JPA (`select new ...OrderSummary(o.id, ...)`) | Reads only the columns needed: also fixes N+1 for lists | Only for reads |

```java
// not run
import org.mapstruct.*;                                                         // MapStruct annotations

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR) // a Spring bean; fail the build on a forgotten field
interface OrderMapper {                                                         // MapStruct writes the implementation
    OrderResponse toResponse(Order order);                                      // same-named properties are copied
    @Mapping(target = "customerName", source = "customer.name")                 // a nested source
    OrderSummary toSummary(Order order);                                        // a smaller shape
}                                                                               // end mapper
```

**PATCH formats.** `PUT` replaces the whole resource (missing fields become empty), so partial updates use `PATCH`:
- **JSON Merge Patch** (RFC 7396, `application/merge-patch+json`): send a partial object. Absent = keep, `null` = remove, an object = merge recursively, anything else (including arrays) = replace.
- **JSON Patch** (RFC 6902, `application/json-patch+json`): a list of operations (`add`, `remove`, `replace`, `move`, `copy`, `test`). More precise (it can edit one array element and `test` a value first), more work for clients.

The common bug: binding the PATCH body into a DTO and copying fields that are non-null. Then `{"phone": null}` ("remove my phone") and `{}` ("change nothing") look identical. The program applies the RFC 7396 algorithm to a document and compares it with that mapper:

```java
import java.util.*;                                                             // collections

public class MergePatch {                                                       // RFC 7396 vs "copy if not null"
    @SuppressWarnings("unchecked")                                              // JSON objects are maps here
    static Object merge(Object target, Object patch) {                          // the RFC's MergePatch(Target, Patch)
        if (!(patch instanceof Map)) return patch;                              // not an object: replace (arrays too)
        Map<String, Object> result = target instanceof Map ? new LinkedHashMap<>((Map<String, Object>) target) : new LinkedHashMap<>(); // start from target
        for (Map.Entry<String, Object> e : ((Map<String, Object>) patch).entrySet()) { // each patch member
            if (e.getValue() == null) result.remove(e.getKey());                // null: remove the member
            else result.put(e.getKey(), merge(result.get(e.getKey()), e.getValue())); // otherwise merge recursively
        }                                                                       // end members
        return result;                                                          // the patched document
    }                                                                           // end merge

    @SuppressWarnings("unchecked")                                              // same shapes
    static Map<String, Object> copyIfNotNull(Map<String, Object> target, Map<String, Object> patch) { // the common bug
        Map<String, Object> result = new LinkedHashMap<>(target);               // start from target
        for (Map.Entry<String, Object> e : patch.entrySet()) if (e.getValue() != null) result.put(e.getKey(), e.getValue()); // nulls ignored
        return result;                                                          // nested objects replaced, nulls lost
    }                                                                           // end copyIfNotNull

    static Map<String, Object> obj(Object... kv) {                              // a tiny JSON object builder
        Map<String, Object> m = new LinkedHashMap<>();                          // keeps key order
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]); // key, value pairs (null allowed)
        return m;                                                               // the object
    }                                                                           // end obj

    public static void main(String[] args) {                                    // entry point
        Map<String, Object> customer = obj("name", "Asha", "phone", "98400", "tags", List.of("vip", "early"), // the stored document
                "address", obj("city", "Chennai", "pin", "600001"));            // with a nested object
        List<Map<String, Object>> patches = List.of(obj(), obj("phone", null),  // nothing; remove the phone
                obj("address", obj("pin", "600040")), obj("tags", List.of("vip"))); // change one nested field; replace an array
        for (Map<String, Object> p : patches) {                                 // each PATCH body
            System.out.println("PATCH " + p);                                   // the request
            System.out.println("  merge patch:     " + merge(customer, p));     // RFC 7396
            System.out.println("  copy-if-not-null: " + copyIfNotNull(customer, p)); // the bug
        }                                                                       // end patches
    }                                                                           // end main
}                                                                               // end class
```

```text
PATCH {}
  merge patch:     {name=Asha, phone=98400, tags=[vip, early], address={city=Chennai, pin=600001}}
  copy-if-not-null: {name=Asha, phone=98400, tags=[vip, early], address={city=Chennai, pin=600001}}
PATCH {phone=null}
  merge patch:     {name=Asha, tags=[vip, early], address={city=Chennai, pin=600001}}
  copy-if-not-null: {name=Asha, phone=98400, tags=[vip, early], address={city=Chennai, pin=600001}}
PATCH {address={pin=600040}}
  merge patch:     {name=Asha, phone=98400, tags=[vip, early], address={city=Chennai, pin=600040}}
  copy-if-not-null: {name=Asha, phone=98400, tags=[vip, early], address={pin=600040}}
PATCH {tags=[vip]}
  merge patch:     {name=Asha, phone=98400, tags=[vip], address={city=Chennai, pin=600001}}
  copy-if-not-null: {name=Asha, phone=98400, tags=[vip], address={city=Chennai, pin=600001}}
```

Read the output row by row:
- `{}`: both leave the document alone. Fine.
- `{"phone": null}`: merge patch removes the phone; copy-if-not-null keeps it. **The client can never clear a field.**
- `{"address": {"pin": ...}}`: merge patch keeps `city`; copy-if-not-null replaces the whole address and **loses the city**.
- `{"tags": ["vip"]}`: both replace the array. Merge patch can't edit one element; that's what JSON Patch (RFC 6902) is for.

In Spring, accept merge patches by reading the body as a JSON tree (`@RequestBody JsonNode patch` with `consumes = "application/merge-patch+json"`), merge it onto the DTO's current JSON, validate the **result** with `Validator`, then map it to the entity. Or model each field as three states (absent / null / value), for example with `Optional<String>` fields or `JsonNullable` from openapi-generator's helper library.

## 8. Pagination on a real database: offset vs keyset
> **In one line:** `LIMIT/OFFSET` is easy and lets users jump to page 50, but it repeats or skips rows when data changes between requests and gets slower the deeper you go; keyset pagination ("the next 20 after this one") is stable and fast, at the cost of jumping.
>
> **Picture:** reading a queue of people by counting "skip the first 20" while new people keep joining at the front, versus remembering "I stopped after the man in the red hat".

Spring Data offers both:
- `Page<T> findByStatus(String s, Pageable p)`: `LIMIT ? OFFSET ?` **plus** a `select count(...)` for the total. The count can cost more than the page on big tables.
- `Slice<T>`: fetches `size + 1` rows to know whether a next page exists, no count.
- `Window<T>` with `ScrollPosition.keyset()` (Spring Data 3.1+): keyset scrolling built in, for example `repository.findFirst20ByStatusOrderByCreatedAtDescIdDesc(status, position)`.

The program runs both styles on real SQLite. Page 1 is read, then a new order arrives (or one is deleted), then page 2 is read:

```java
import java.sql.*;                                                              // JDBC
import java.util.*;                                                             // lists

public class Pagination {                                                       // offset vs keyset when data changes
    static Connection con;                                                      // one connection

    static List<String> query(String sql, Object... p) throws SQLException {    // run a query, return "id@time" strings
        List<String> out = new ArrayList<>();                                   // results
        try (PreparedStatement ps = con.prepareStatement(sql)) {                // prepare
            for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);       // bind
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getInt(1) + "@" + rs.getString(2)); } // each row
        }                                                                       // close
        return out;                                                             // the page
    }                                                                           // end query

    static void exec(String sql) throws SQLException { try (Statement st = con.createStatement()) { st.executeUpdate(sql); } } // a write

    static void reset() throws SQLException {                                   // 10 orders, two with the same time
        exec("DROP TABLE IF EXISTS orders");                                    // fresh
        exec("CREATE TABLE orders (id INTEGER PRIMARY KEY, created_at TEXT NOT NULL)"); // the table
        exec("CREATE INDEX idx_orders_created ON orders (created_at, id)");     // supports the sort and the keyset
        for (int i = 1; i <= 10; i++) exec("INSERT INTO orders VALUES (" + i + ", '10:" + String.format("%02d", i == 6 ? 5 : i) + "')"); // 6 ties with 5
    }                                                                           // end reset

    static final String OFFSET = "SELECT id, created_at FROM orders ORDER BY created_at DESC, id DESC LIMIT 3 OFFSET ?"; // offset style
    static final String KEYSET = "SELECT id, created_at FROM orders WHERE (created_at, id) < (?, ?) ORDER BY created_at DESC, id DESC LIMIT 3"; // keyset style
    static final String FIRST = "SELECT id, created_at FROM orders ORDER BY created_at DESC, id DESC LIMIT 3"; // page 1 for keyset

    public static void main(String[] args) throws Exception {                   // entry point
        con = DriverManager.getConnection("jdbc:minisqlite::memory:");          // real SQLite
        for (String change : List.of("INSERT INTO orders VALUES (11, '10:11')", "DELETE FROM orders WHERE id = 9")) { // a new order, a deleted one
            System.out.println("between page 1 and page 2: " + change);         // the scenario
            reset(); List<String> p1 = query(OFFSET, 0); exec(change);          // offset: page 1, then the change
            System.out.println("  offset  page1=" + p1 + " page2=" + query(OFFSET, 3)); // page 2 by counting
            reset(); List<String> k1 = query(FIRST); exec(change);              // keyset: page 1, then the change
            String[] last = k1.get(2).split("@");                               // the last row the client saw
            System.out.println("  keyset  page1=" + k1 + " page2=" + query(KEYSET, last[1], Integer.parseInt(last[0]))); // page 2 after it
        }                                                                       // end scenarios
        reset();                                                                // the tie: rows 5 and 6 share 10:05
        System.out.println("tie at 10:05, keyset after 7@10:07: " + query(KEYSET, "10:07", 7) + " then after 6@10:05: " + query(KEYSET, "10:05", 6)); // id breaks the tie
        for (String sql : List.of(OFFSET.replace("?", "5000"), KEYSET.replace("?, ?", "'10:05', 6"))) { // how SQLite runs each
            List<String> plan = new ArrayList<>();                              // plan lines
            try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("EXPLAIN QUERY PLAN " + sql)) { while (rs.next()) plan.add(rs.getString(4)); } // the detail column
            System.out.println((sql.contains("OFFSET") ? "plan offset: " : "plan keyset: ") + plan); // print
        }                                                                       // end plans
        con.close();                                                            // done
    }                                                                           // end main
}                                                                               // end class
```

```text
between page 1 and page 2: INSERT INTO orders VALUES (11, '10:11')
  offset  page1=[10@10:10, 9@10:09, 8@10:08] page2=[8@10:08, 7@10:07, 6@10:05]
  keyset  page1=[10@10:10, 9@10:09, 8@10:08] page2=[7@10:07, 6@10:05, 5@10:05]
between page 1 and page 2: DELETE FROM orders WHERE id = 9
  offset  page1=[10@10:10, 9@10:09, 8@10:08] page2=[6@10:05, 5@10:05, 4@10:04]
  keyset  page1=[10@10:10, 9@10:09, 8@10:08] page2=[7@10:07, 6@10:05, 5@10:05]
tie at 10:05, keyset after 7@10:07: [6@10:05, 5@10:05, 4@10:04] then after 6@10:05: [5@10:05, 4@10:04, 3@10:03]
plan offset: [SCAN orders USING COVERING INDEX idx_orders_created]
plan keyset: [SEARCH orders USING COVERING INDEX idx_orders_created (created_at<?)]
```

**Dry run** of the keyset query for page 2 after the insert (the client's cursor is `8@10:08`):

| Row (id@time) | `(created_at, id) < ('10:08', 8)`? | Taken? |
|---|---|---|
| 11@10:11 | no ('10:11' > '10:08') | no |
| 10@10:10, 9@10:09 | no | no |
| 8@10:08 | no (equal, not less) | no |
| 7@10:07 | yes | 1st |
| 6@10:05 | yes | 2nd |
| 5@10:05 | yes ('10:05' equal, 5 < 6 decides) | 3rd, then `LIMIT 3` stops |

What the output proves:
- **Offset, insert:** order 8 appears on both pages (the new row pushed everything down by one).
- **Offset, delete:** order 7 is never shown (everything moved up by one).
- **Keyset:** page 2 always continues right after the last row seen, whatever changed in front of it.
- **Ties:** `created_at` alone isn't unique (5 and 6 share 10:05). Sorting by `created_at, id` and putting **both** in the cursor makes the order total, so no row can be skipped or repeated at a tie.
- **Plans:** both read the index in order, but the offset query still walks and throws away 5,000 entries before returning 3; the keyset query *searches* the index straight to the cursor. That's why deep offset pages get slower and keyset pages don't.

**API shape for keyset:** return an opaque cursor, not the raw values, so you can change the encoding later:

```json
{
  "content": [ { "id": "7" }, { "id": "6" }, { "id": "5" } ],
  "next": "/api/orders?size=3&after=eyJ0IjoiMTA6MDUiLCJpZCI6NX0"
}
```

The cursor is Base64 of `{"t":"10:05","id":5}`; sign it (HMAC) or validate it if clients mustn't craft their own. **Rule of thumb:** offset for admin tables with page numbers and small data; keyset for feeds, infinite scroll, exports and anything large or fast-changing. Always cap `size` (`spring.data.web.pageable.max-page-size`).

## 9. Sorting and filtering without surprises
> **In one line:** accept sort fields only from a whitelist mapped to real columns, always append a unique tie-breaker, and turn filters into bound parameters, never into SQL text.
>
> **Picture:** a restaurant that lets you choose the order of courses from the menu, not write your own instructions into the kitchen's order book.

Spring Data parses `?sort=createdAt,desc&sort=id` into a `Sort` but, as its reference documentation says, the property names are passed on **as is, without validation**. A client can sort by a property you never meant to expose (`passwordHash`, an unindexed column that makes the database scan) or trigger a 500 with an unknown name. The program parses sort parameters the way Spring's resolver does (`property(,property)*(,asc|desc)?`, one or more `sort` parameters), checks them against a whitelist, maps API names to columns, and appends `id`:

```java
import java.util.*;                                                             // collections

public class SortWhitelist {                                                    // safe ORDER BY from ?sort= parameters
    static final Map<String, String> ALLOWED = new LinkedHashMap<>();           // API name -> column
    static {                                                                    // the whitelist
        ALLOWED.put("createdAt", "created_at"); ALLOWED.put("total", "total");  // sortable fields
        ALLOWED.put("customerName", "customer_name"); ALLOWED.put("id", "id");  // more sortable fields
    }                                                                           // end whitelist

    static String orderBy(List<String> sortParams) {                            // all sort= values in request order
        List<String> parts = new ArrayList<>(); Set<String> used = new HashSet<>(); // ORDER BY items, columns seen
        for (String param : sortParams) {                                       // e.g. "createdAt,total,desc"
            List<String> tokens = new ArrayList<>(Arrays.asList(param.split(","))); // property, property, direction?
            String dir = "ASC";                                                 // Spring's default direction
            String lastTok = tokens.get(tokens.size() - 1).toLowerCase();       // a direction at the end?
            if (lastTok.equals("asc") || lastTok.equals("desc")) { dir = lastTok.toUpperCase(); tokens.remove(tokens.size() - 1); } // take it
            for (String prop : tokens) {                                        // each property in this parameter
                String col = ALLOWED.get(prop.trim());                          // whitelisted?
                if (col == null) return "400 Bad Request: cannot sort by '" + prop + "' (allowed: " + ALLOWED.keySet() + ")"; // reject
                if (used.add(col)) parts.add(col + " " + dir);                  // first mention wins
            }                                                                   // end properties
        }                                                                       // end params
        if (parts.isEmpty()) { parts.add("created_at DESC"); used.add("created_at"); } // the default sort
        if (!used.contains("id")) parts.add("id " + (parts.get(0).endsWith("DESC") ? "DESC" : "ASC")); // the tie-breaker
        return "ORDER BY " + String.join(", ", parts);                          // safe SQL: only known column names
    }                                                                           // end orderBy

    public static void main(String[] args) {                                    // entry point
        List<List<String>> requests = List.of(List.of(), List.of("total,desc"), List.of("customerName", "createdAt,desc"), // default, one, two
                List.of("total,createdAt,desc"), List.of("id,asc", "total"), List.of("passwordHash"), // shared direction, explicit id, a secret
                List.of("total; DROP TABLE orders--,desc"));                    // an injection attempt
        for (List<String> r : requests) System.out.println("sort=" + r + " -> " + orderBy(r)); // one line each
    }                                                                           // end main
}                                                                               // end class
```

```text
sort=[] -> ORDER BY created_at DESC, id DESC
sort=[total,desc] -> ORDER BY total DESC, id DESC
sort=[customerName, createdAt,desc] -> ORDER BY customer_name ASC, created_at DESC, id ASC
sort=[total,createdAt,desc] -> ORDER BY total DESC, created_at DESC, id DESC
sort=[id,asc, total] -> ORDER BY id ASC, total ASC
sort=[passwordHash] -> 400 Bad Request: cannot sort by 'passwordHash' (allowed: [createdAt, total, customerName, id])
sort=[total; DROP TABLE orders--,desc] -> 400 Bad Request: cannot sort by 'total; DROP TABLE orders--' (allowed: [createdAt, total, customerName, id])
```

**Filtering** follows the same idea: a fixed set of named filters, each bound as a parameter.
- Simple equality and ranges: `?status=PAID&createdFrom=2026-12-01&minTotal=500` → `@RequestParam` (or a small record bound with `@ModelAttribute`), validated (Day 13), passed to a derived query or a `Specification`.
- Optional filters with Spring Data JPA: build a `Specification<Order>` from only the parameters present (`where(hasStatus(s)).and(createdAfter(d))`), or use Query by Example. Never concatenate a parameter into JPQL.
- Text search: `?q=` with a prefix `LIKE 'abc%'` (can use an index), or a full-text index; `LIKE '%abc%'` scans the table.
- Multiple values: `?status=PAID&status=SHIPPED` binds to `List<String>` and becomes `status in (?)`.
- Document every filter and its format in OpenAPI (section 12); unknown filter names are usually ignored, but rejecting them with a 400 catches client typos early.

## 10. Versioning: Spring Framework 7's built-in API versions
> **In one line:** never break existing clients; add fields freely, and when a change is incompatible, serve it under a new version, chosen by a header, path segment, query parameter or media type, which Spring 7 can now route with `@GetMapping(version = "1.2")`.
>
> **Picture:** a phone charger shop that keeps the old plug on the shelf next to the new one, labelled, until nobody asks for it.

**What breaks a client (needs a new version):** removing or renaming a field, changing a type (`"total": 12.5` → `"total": "12.50"`), making an optional request field required, changing a status code or an error format, changing the meaning of a value. **What doesn't (no new version):** adding a response field (clients must ignore unknown fields), adding an optional request field, adding an endpoint, adding an enum value *if* clients were told to expect new ones.

**Where the version goes:**

| Strategy | Example | Good | Bad |
|---|---|---|---|
| Path | `/api/v2/orders` | Visible, easy to route and cache, easy to test in a browser | The URL of "the same order" changes |
| Header | `API-Version: 1.2` | Clean URLs | Invisible in links; caches need `Vary: API-Version` |
| Query parameter | `/api/orders?version=1.2` | Easy to try | Mixes with filters; caching as for path |
| Media type | `Accept: application/json;version=1.2` | "Proper" content negotiation | Hardest for clients and tools |

**Spring Framework 7 / Spring Boot 4** added first-class support. Configure where the version comes from, then map methods by version:

```java
// not run
@RestController                                                                 // JSON controller
@RequestMapping("/account/{id}")                                                // one path, several versions
class AccountController {                                                       // the example from the Spring reference
    @GetMapping                       Account getAccount()     { return null; } // (1) any version, lowest priority
    @GetMapping(version = "1.1")      Account getAccount1_1()  { return null; } // (2) exactly 1.1
    @GetMapping(version = "1.2+")     Account getAccount1_2()  { return null; } // (3) 1.2 and supported versions above (baseline)
    @GetMapping(version = "1.5")      Account getAccount1_5()  { return null; } // (4) exactly 1.5
}                                                                               // end class
```

```properties
# not run: Spring Boot 4 configuration
# read the version from this header
spring.mvc.apiversion.use.header=API-Version
# used when the request has no version (otherwise a version is required: 400)
spring.mvc.apiversion.default=1.0
# versions accepted besides those declared in mappings
spring.mvc.apiversion.supported=1.0,1.3
```

The rules, from the reference documentation ("Mapping Requests: API Version" and "API Versioning"):
- Versions are parsed by `SemanticApiVersionParser` into major.minor.patch (missing parts are 0, so `1.5` = `1.5.0`).
- A request version that isn't **supported** (declared in a mapping or configured) → `InvalidApiVersionException` → 400. A missing version when one is required → `MissingApiVersionException` → 400.
- Among the versioned mappings at or below the request version, the **highest** one is considered and supersedes the rest. If it is fixed and not equal to the request, there's no match → `NotAcceptableApiVersionException` → 400. An unversioned mapping only wins when no versioned mapping is at or below the request.
- `ApiVersionDeprecationHandler` (`StandardApiVersionDeprecationHandler`) can add `Deprecation`, `Sunset` and `Link` headers (RFC 9745, RFC 8594) to responses for old versions.

The program implements exactly these rules, so you can test your understanding on the reference's own example:

```java
import java.util.*;                                                             // collections

public class ApiVersions {                                                      // Spring 7's version selection, simulated
    record V(int major, int minor, int patch) implements Comparable<V> {        // a parsed semantic version
        static V parse(String s) {                                              // "1.5" -> 1.5.0
            String[] p = s.split("\\.");                                        // parts
            return new V(Integer.parseInt(p[0]), p.length > 1 ? Integer.parseInt(p[1]) : 0, p.length > 2 ? Integer.parseInt(p[2]) : 0); // missing parts are 0
        }                                                                       // end parse
        public int compareTo(V o) { return Comparator.comparingInt(V::major).thenComparingInt(V::minor).thenComparingInt(V::patch).compare(this, o); } // order
        public String toString() { return major + "." + minor + "." + patch; }  // print
    }                                                                           // end V

    record Mapping(String name, String version) {}                              // a method and its version attribute (null = none)

    static String select(List<Mapping> ms, Set<V> supported, String raw, String defaultVersion) { // pick a handler
        if (raw == null) raw = defaultVersion;                                  // the configured default
        if (raw == null) return "400 MissingApiVersionException";               // a version is required
        V req = V.parse(raw);                                                   // parse it
        if (!supported.contains(req)) return "400 InvalidApiVersionException (" + req + " not supported)"; // validation
        Mapping best = null; V bestV = null;                                    // highest versioned mapping <= request
        for (Mapping m : ms) {                                                  // each mapping
            if (m.version() == null) continue;                                  // unversioned: considered last
            V mv = V.parse(m.version().replace("+", ""));                       // its version
            if (mv.compareTo(req) <= 0 && (bestV == null || mv.compareTo(bestV) > 0)) { best = m; bestV = mv; } // the highest so far
        }                                                                       // end mappings
        if (best != null) {                                                     // a versioned candidate supersedes the rest
            boolean baseline = best.version().endsWith("+");                    // "1.2+" matches 1.2 and above
            if (baseline || bestV.equals(req)) return best.name();              // it matches
            return "400 NotAcceptableApiVersionException (" + best.name() + " is fixed at " + bestV + ")"; // superseded, no match
        }                                                                       // end versioned
        for (Mapping m : ms) if (m.version() == null) return m.name();          // the unversioned fallback
        return "404 no handler";                                                // nothing at all
    }                                                                           // end select

    public static void main(String[] args) {                                    // entry point
        List<Mapping> ms = List.of(new Mapping("(1) getAccount", null), new Mapping("(2) getAccount1_1", "1.1"), // the reference's mappings
                new Mapping("(3) getAccount1_2", "1.2+"), new Mapping("(4) getAccount1_5", "1.5")); // continued
        Set<V> supported = new HashSet<>();                                     // declared + configured versions
        for (String s : List.of("1.1", "1.2", "1.5", "1.0", "1.3", "1.6")) supported.add(V.parse(s)); // 1.0, 1.3, 1.6 configured
        Arrays.asList("1.3", "1.5", "1.6", "1.1", "1.2", "1.0", "1.4", "1", null).forEach(r -> // the requests (null: header missing)
                System.out.printf("API-Version: %-5s -> %s%n", r, select(ms, supported, r, null))); // no default configured
        System.out.println("missing header, default 1.0 -> " + select(ms, supported, null, "1.0")); // with spring.mvc.apiversion.default
    }                                                                           // end main
}                                                                               // end class
```

```text
API-Version: 1.3   -> (3) getAccount1_2
API-Version: 1.5   -> (4) getAccount1_5
API-Version: 1.6   -> 400 NotAcceptableApiVersionException ((4) getAccount1_5 is fixed at 1.5.0)
API-Version: 1.1   -> (2) getAccount1_1
API-Version: 1.2   -> (3) getAccount1_2
API-Version: 1.0   -> (1) getAccount
API-Version: 1.4   -> 400 InvalidApiVersionException (1.4.0 not supported)
API-Version: 1     -> (1) getAccount
API-Version: null  -> 400 MissingApiVersionException
missing header, default 1.0 -> (1) getAccount
```

Lines to explain in an interview: **1.3** goes to the `1.2+` baseline; **1.5** to the exact `1.5`; **1.6** fails because `1.5` (fixed) supersedes `1.2+` and doesn't match (the reference's own example). **1.0** and **1** (= 1.0.0) fall back to the unversioned method because no versioned mapping is at or below them. **1.4** isn't supported at all.

**Deprecating a version:** announce it, send `Deprecation` and `Sunset` headers on every response of the old version, watch the metrics until traffic is near zero (Day 18), then remove it. Keep at most two or three live versions.

## 11. ETags and conditional requests: caching and safe concurrent updates
> **In one line:** an ETag is a version stamp on a response; clients send it back with `If-None-Match` to get a cheap `304 Not Modified`, and with `If-Match` on updates so a stale write fails with `412` instead of silently overwriting someone else's change.
>
> **Picture:** a shared document with a revision number in the corner. "Only save my edit if it's still revision 7", and if someone saved revision 8 meanwhile, you're told to look again.

This is optimistic locking (Day 14's `@Version`) carried over HTTP: the entity's version becomes the ETag. Spring's `ResponseEntity.ok().eTag(version)` handles `If-None-Match` for GET automatically (304), and `WebRequest.checkNotModified(etag)` gives 412 for conditional `PUT`/`PATCH`/`DELETE`. `ShallowEtagHeaderFilter` can add ETags computed from the response bytes, which saves bandwidth but not server work, and can't protect updates.

The program is a complete API on the JDK's HTTP server, bound to **127.0.0.1** on a port the operating system picks, stopped in `finally`. Two clients edit the same order:

```java
import com.sun.net.httpserver.*;                                                // the JDK's HTTP server
import java.net.*;                                                              // addresses, URIs
import java.net.http.*;                                                         // the JDK's HTTP client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.concurrent.*;                                                  // the server's executor

public class ETags {                                                            // GET with If-None-Match, PUT with If-Match
    static int version = 1; static String body = "{\"id\":1,\"status\":\"NEW\"}"; // the one stored order

    static void send(HttpExchange ex, int status, String etag, String text) throws java.io.IOException { // write a response
        if (etag != null) ex.getResponseHeaders().set("ETag", etag);            // the validator
        byte[] b = text.getBytes(StandardCharsets.UTF_8);                       // the body bytes
        if (status == 304) { ex.sendResponseHeaders(304, -1); ex.close(); return; } // 304 has no body
        ex.sendResponseHeaders(status, b.length); ex.getResponseBody().write(b); ex.close(); // headers, body, done
    }                                                                           // end send

    static void handle(HttpExchange ex) throws java.io.IOException {            // /api/orders/1
        String etag = "\"v" + version + "\"";                                   // current ETag (quoted, as HTTP requires)
        if (ex.getRequestMethod().equals("GET")) {                              // read
            String inm = ex.getRequestHeaders().getFirst("If-None-Match");      // the client's cached ETag
            if (etag.equals(inm)) send(ex, 304, etag, "");                      // unchanged: no body
            else send(ex, 200, etag, body);                                     // full response
        } else if (ex.getRequestMethod().equals("PUT")) {                       // replace
            String im = ex.getRequestHeaders().getFirst("If-Match");            // the version the client edited
            String newBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); // the new state
            if (im == null) send(ex, 428, null, "{\"title\":\"If-Match required\"}"); // we insist on conditional updates
            else if (!im.equals(etag)) send(ex, 412, etag, "{\"title\":\"Precondition Failed\",\"detail\":\"order changed, current version " + version + "\"}"); // stale
            else { version++; body = newBody; send(ex, 200, "\"v" + version + "\"", body); } // apply, new ETag
        } else send(ex, 405, null, "");                                         // anything else
    }                                                                           // end handle

    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // 127.0.0.1, any free port
        ExecutorService pool = Executors.newFixedThreadPool(2);                 // request threads
        server.createContext("/api/orders/1", ETags::handle); server.setExecutor(pool); server.start(); // serve
        try {                                                                   // the client side
            HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(); // a plain HTTP/1.1 client
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/orders/1"); // the resource
            String[][] steps = {                                                // who, method, conditional header, value, body
                {"Alice", "GET", null, null, null}, {"Alice", "GET", "If-None-Match", "\"v1\"", null}, // read, revalidate
                {"Alice", "PUT", "If-Match", "\"v1\"", "{\"id\":1,\"status\":\"PAID\"}"}, // Alice saves
                {"Bob", "PUT", "If-Match", "\"v1\"", "{\"id\":1,\"status\":\"CANCELLED\"}"}, // Bob edited the old copy
                {"Bob", "GET", "If-None-Match", "\"v1\"", null},                // Bob re-reads
                {"Bob", "PUT", "If-Match", "\"v2\"", "{\"id\":1,\"status\":\"CANCELLED\"}"}, // Bob decides again, on v2
                {"Eve", "PUT", null, null, "{\"id\":1,\"status\":\"NEW\"}"}};   // an unconditional write
            for (String[] s : steps) {                                          // each request
                HttpRequest.Builder b = HttpRequest.newBuilder(uri);            // the request
                if (s[2] != null) b.header(s[2], s[3]);                         // the conditional header
                b.method(s[1], s[4] == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(s[4])); // method and body
                HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString()); // send it
                System.out.printf("%-5s %-3s %-22s -> %d ETag=%s %s%n", s[0], s[1], s[2] == null ? "" : s[2] + ": " + s[3], // the request
                        r.statusCode(), r.headers().firstValue("ETag").orElse("-"), r.body()); // the response
            }                                                                   // end steps
        } finally {                                                             // always stop
            server.stop(0); pool.shutdownNow();                                 // nothing left listening
            System.out.println("server stopped");                               // confirm
        }                                                                       // end finally
    }                                                                           // end main
}                                                                               // end class
```

```text
Alice GET                        -> 200 ETag="v1" {"id":1,"status":"NEW"}
Alice GET If-None-Match: "v1"    -> 304 ETag="v1" 
Alice PUT If-Match: "v1"         -> 200 ETag="v2" {"id":1,"status":"PAID"}
Bob   PUT If-Match: "v1"         -> 412 ETag="v2" {"title":"Precondition Failed","detail":"order changed, current version 2"}
Bob   GET If-None-Match: "v1"    -> 200 ETag="v2" {"id":1,"status":"PAID"}
Bob   PUT If-Match: "v2"         -> 200 ETag="v3" {"id":1,"status":"CANCELLED"}
Eve   PUT                        -> 428 ETag=- {"title":"If-Match required"}
server stopped
```

**Dry run** of Bob's three requests (server state before each):

| Request | Server `version` | ETag compared | Result | Why |
|---|---|---|---|---|
| `PUT If-Match: "v1"` | 2 (Alice saved) | `"v1"` vs `"v2"` | 412 | Bob edited a stale copy: Alice's PAID is protected |
| `GET If-None-Match: "v1"` | 2 | `"v1"` vs `"v2"` | 200 + body | his cached copy is old, so the full body comes back |
| `PUT If-Match: "v2"` | 2 | equal | 200, version 3 | a deliberate decision on the current state |

Without `If-Match`, Bob's first PUT would have succeeded and Alice's payment status would be lost: the lost update from Day 14, now between two browser tabs. Requiring the header (`428 Precondition Required`) makes forgetting it impossible.

Two more caching headers worth knowing:
- `Cache-Control: max-age=60` lets clients reuse a response for 60 seconds without asking; `no-store` for personal or secret data; `private` for "browser yes, shared proxy no". In Spring: `ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(60)))`.
- `Vary: Accept, API-Version` tells caches which request headers change the response, or one client's version gets served to another.

## 12. Documenting the contract with OpenAPI
> **In one line:** an OpenAPI document lists every path, parameter, request body, response and schema in JSON or YAML; springdoc builds it from your controllers at runtime, and clients, tests and gateways can be generated from it.
>
> **Picture:** the printed menu with every dish, its ingredients and allergens, written from what the kitchen actually cooks rather than from memory.

**springdoc-openapi** is the usual choice: version **3.x for Spring Boot 4** (2.x was for Boot 3). One dependency, no configuration:

```xml
<!-- not run: pom.xml -->
<dependency>
  <groupId>org.springdoc</groupId>
  <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
  <version>3.2.1</version>
</dependency>
```

Then `GET /v3/api-docs` returns the OpenAPI JSON (`/v3/api-docs.yaml` for YAML) and `/swagger-ui.html` shows an interactive page. springdoc reads `@RequestMapping` methods, parameter types, records and Bean Validation constraints (`@NotNull`, `@Size`, `@Min`, `@Max` become `required`, `minLength`, `minimum` and so on). Annotations from `io.swagger.v3.oas.annotations` add what code can't say:

```java
// not run
import io.swagger.v3.oas.annotations.Operation;                                 // describes one endpoint
import io.swagger.v3.oas.annotations.responses.ApiResponse;                     // documents one status code
import io.swagger.v3.oas.annotations.tags.Tag;                                  // groups endpoints in the UI

@Tag(name = "Orders")                                                           // a group in Swagger UI
@RestController @RequestMapping("/api/orders")                                  // the controller
class DocumentedOrderController {                                               // documented endpoints
    @Operation(summary = "Place an order", description = "Send Idempotency-Key to make retries safe.") // what and how
    @ApiResponse(responseCode = "201", description = "Created; Location points to the order") // success
    @ApiResponse(responseCode = "409", description = "Idempotency key reused with a different body") // a documented error
    @PostMapping ResponseEntity<OrderResponse> create(@Valid @RequestBody CreateOrderRequest req) { return null; } // the method
}                                                                               // end class
```

**Code-first vs contract-first:** code-first (springdoc) keeps the document in sync with the code automatically. Contract-first means writing `openapi.yaml` before the code and generating interfaces and DTOs (openapi-generator); it suits public APIs and several teams agreeing a contract up front. Either way, check the document in CI: diff it against the last release to catch breaking changes (tools such as openapi-diff), and keep `/v3/api-docs` and Swagger UI off in production or behind authentication (`springdoc.api-docs.enabled=false`, `springdoc.swagger-ui.enabled=false`) if the API isn't public.

How a generator turns your types into a schema, in miniature (records read with reflection; `@Required` stands in for `@NotNull`):

```java
import java.lang.annotation.*;                                                  // a custom annotation
import java.lang.reflect.*;                                                     // reflection
import java.math.BigDecimal;                                                    // money
import java.util.*;                                                             // collections

public class MiniOpenApi {                                                      // records -> OpenAPI schemas
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Required {} // stands in for @NotNull
    record LineRequest(@Required String sku, @Required int quantity) {}         // a nested request type
    record CreateOrderRequest(@Required String customerId, @Required List<LineRequest> lines, String note) {} // the body
    record OrderResponse(String id, String status, BigDecimal total, java.time.Instant createdAt) {} // the response

    static String type(Type t, Set<Class<?>> pending) {                         // Java type -> JSON Schema fragment
        if (t instanceof ParameterizedType p && p.getRawType() == List.class)   // a list
            return "{\"type\":\"array\",\"items\":" + type(p.getActualTypeArguments()[0], pending) + "}"; // its items
        Class<?> c = (Class<?>) t;                                              // a plain class
        if (c == String.class) return "{\"type\":\"string\"}";                  // text
        if (c == int.class || c == Integer.class || c == long.class) return "{\"type\":\"integer\"}"; // whole numbers
        if (c == BigDecimal.class) return "{\"type\":\"number\"}";              // decimals
        if (c == java.time.Instant.class) return "{\"type\":\"string\",\"format\":\"date-time\"}"; // ISO-8601
        pending.add(c);                                                         // a record: describe it separately
        return "{\"$ref\":\"#/components/schemas/" + c.getSimpleName() + "\"}"; // and point to it
    }                                                                           // end type

    static String schema(Class<?> rec, Set<Class<?>> pending) {                 // one record's schema
        StringJoiner props = new StringJoiner(","), req = new StringJoiner(","); // properties, required names
        for (RecordComponent rc : rec.getRecordComponents()) {                  // components, in declaration order
            props.add("\"" + rc.getName() + "\":" + type(rc.getGenericType(), pending)); // name: type
            if (rc.isAnnotationPresent(Required.class)) req.add("\"" + rc.getName() + "\""); // required?
        }                                                                       // end components
        return "{\"type\":\"object\",\"properties\":{" + props + "}" + (req.length() > 0 ? ",\"required\":[" + req + "]" : "") + "}"; // the object
    }                                                                           // end schema

    public static void main(String[] args) {                                    // entry point
        Set<Class<?>> pending = new LinkedHashSet<>(List.of(CreateOrderRequest.class, OrderResponse.class)); // start from the endpoint types
        Set<Class<?>> done = new LinkedHashSet<>();                             // described already
        System.out.println("paths: POST /api/orders  requestBody=#/components/schemas/CreateOrderRequest  201=#/components/schemas/OrderResponse"); // the operation
        while (!done.containsAll(pending)) {                                    // until every referenced record is described
            for (Class<?> c : new ArrayList<>(pending)) {                       // a snapshot (pending may grow)
                if (done.add(c)) System.out.println("schemas." + c.getSimpleName() + " = " + schema(c, pending)); // describe it once
            }                                                                   // end snapshot
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
paths: POST /api/orders  requestBody=#/components/schemas/CreateOrderRequest  201=#/components/schemas/OrderResponse
schemas.CreateOrderRequest = {"type":"object","properties":{"customerId":{"type":"string"},"lines":{"type":"array","items":{"$ref":"#/components/schemas/LineRequest"}},"note":{"type":"string"}},"required":["customerId","lines"]}
schemas.OrderResponse = {"type":"object","properties":{"id":{"type":"string"},"status":{"type":"string"},"total":{"type":"number"},"createdAt":{"type":"string","format":"date-time"}}}
schemas.LineRequest = {"type":"object","properties":{"sku":{"type":"string"},"quantity":{"type":"integer"}},"required":["sku","quantity"]}
```

The same idea, done properly, is what springdoc does with every controller method: path + method → an operation, `@RequestBody` type → a request schema, return type → a response schema, constraints → `required`/`minLength`/`minimum`, and nested records → `$ref` components.

## 13. JSON conventions: money, ids, dates, enums and nulls
> **In one line:** pick one convention per question and apply it everywhere: camelCase names, money as a decimal string or integer minor units, big ids as strings, UTC timestamps in ISO-8601 with an offset, enums as strings, and a documented rule for null vs absent.
>
> **Picture:** a country that picks one side of the road: it matters less which side than that everyone drives on the same one.

The traps are invisible in Java and appear only in the client, often in JavaScript, where every number is a 64-bit double:

```java
import java.math.BigDecimal;                                                    // exact decimals
import java.time.*;                                                             // dates and times

public class JsonPitfalls {                                                     // what a client actually receives
    enum Status { NEW, PAID, SHIPPED }                                          // an enum in the API

    public static void main(String[] args) {                                    // entry point
        double a = 0.1, b = 0.2;                                                // prices as double
        System.out.println("double total:       " + (a + b));                   // binary floating point
        System.out.println("BigDecimal total:   " + new BigDecimal("0.10").add(new BigDecimal("0.20"))); // exact, keeps the scale
        System.out.println("minor units:        " + (10 + 20) + " paise");       // integers are exact too

        long id = 9_007_199_254_740_993L;                                       // a 64-bit id (2^53 + 1), e.g. a Snowflake id
        System.out.println("long id in Java:    " + id);                        // fine in Java
        System.out.println("same id in JS:      " + (long) (double) id);        // what JSON.parse gives a browser (a double)

        LocalDateTime local = LocalDateTime.of(2026, 12, 4, 20, 30);            // no zone: 8:30 PM where?
        Instant instant = local.atZone(ZoneId.of("Asia/Kolkata")).toInstant();  // the real moment
        System.out.println("LocalDateTime:      " + local + "  (ambiguous)");   // what a careless API sends
        System.out.println("Instant (UTC):      " + instant);                   // unambiguous
        System.out.println("OffsetDateTime:     " + instant.atOffset(ZoneOffset.ofHoursMinutes(5, 30))); // unambiguous and readable

        System.out.println("enum as ordinal:    " + Status.PAID.ordinal() + "  (breaks when someone inserts a value)"); // fragile
        System.out.println("enum as string:     \"" + Status.PAID.name() + "\""); // stable
    }                                                                           // end main
}                                                                               // end class
```

```text
double total:       0.30000000000000004
BigDecimal total:   0.30
minor units:        30 paise
long id in Java:    9007199254740993
same id in JS:      9007199254740992
LocalDateTime:      2026-12-04T20:30  (ambiguous)
Instant (UTC):      2026-12-04T15:00:00Z
OffsetDateTime:     2026-12-04T20:30+05:30
enum as ordinal:    1  (breaks when someone inserts a value)
enum as string:     "PAID"
```

**The convention sheet:**

| Question | Choose | Why |
|---|---|---|
| Field names | `camelCase` (Jackson's default for Java properties) | Matches JavaScript; one style everywhere |
| Money | `"total": "1499.50"` with `"currency": "INR"`, or `"totalMinor": 149950` | No floating-point rounding; currency is explicit |
| Big ids (`long` > 2^53) | strings: `"id": "9007199254740993"` | JavaScript silently rounds big integers |
| Timestamps | `Instant`/`OffsetDateTime` as ISO-8601: `"2026-12-04T15:00:00Z"` | Unambiguous; Jackson writes ISO-8601 strings for `java.time` by default |
| Dates without time | `LocalDate`: `"2026-12-04"` | A birthday has no zone |
| Enums | strings; tell clients to tolerate unknown values | Adding a value then doesn't break them |
| Null vs absent | Either omit nulls (`@JsonInclude(NON_NULL)` / `spring.jackson.default-property-inclusion=non_null`) or always send them; document it | Clients and PATCH semantics depend on it (section 7) |
| Empty collections | `[]`, never `null` | Clients can loop without checks |
| Top level | an object (`{"content": [...]}`), not a bare array | Room to add paging fields later without breaking anyone |

**Content negotiation:** clients send `Accept: application/json`; Spring picks a message converter that can produce it, or answers **406**. A request body with an unsupported `Content-Type` gets **415**. Problem details (Day 13) are sent as `application/problem+json`.

## 14. Long-running work, rate limits and bulk operations
> **In one line:** answer slow work with `202 Accepted` and a status URL instead of holding the connection open, protect the API with a rate limiter that answers `429` and `Retry-After`, and make bulk endpoints report per-item results.
>
> **Picture:** a dry cleaner gives you a ticket instead of making you wait at the counter, serves a limited number of customers per minute, and itemises which shirts were done.

**202 and polling** (exports, reports, video processing):

```text
POST /api/reports {"month":"2026-11"}        -> 202 Accepted, Location: /api/reports/jobs/77
GET  /api/reports/jobs/77                    -> 200 {"status":"RUNNING","progress":40}
GET  /api/reports/jobs/77                    -> 200 {"status":"DONE","result":"/api/reports/77.csv"}   (or 303 See Other to the result)
GET  /api/reports/77.csv                     -> 200 text/csv
```

The work runs in a queue or an `@Async` executor (Day 19), the job's state lives in a table, and clients poll with back-off or get a webhook. Long requests that block a thread for minutes exhaust the server's thread pool and get cut by load balancer timeouts (often 60 seconds).

**Rate limiting.** The usual algorithm is a **token bucket**: a bucket holds up to `capacity` tokens and refills at `rate` per second; each request takes one, and an empty bucket means `429 Too Many Requests` with `Retry-After`. It allows short bursts but caps the average. In production this lives in the API gateway (Day 20) or a library such as Bucket4j, keyed by API key or user, with Redis when there are several instances. The core is a few lines, shown here with a fake clock so the output is exact:

```java
import java.util.*;                                                             // lists

public class TokenBucket {                                                      // capacity 3, refill 1 token per second
    final double capacity, perSecond; double tokens; long lastMillis;           // configuration and state

    TokenBucket(double capacity, double perSecond) { this.capacity = capacity; this.perSecond = perSecond; this.tokens = capacity; } // starts full

    String tryRequest(long nowMillis) {                                         // one incoming request at time "now"
        tokens = Math.min(capacity, tokens + (nowMillis - lastMillis) / 1000.0 * perSecond); // refill for the time that passed
        lastMillis = nowMillis;                                                 // remember when we last looked
        if (tokens >= 1) { tokens -= 1; return String.format("200 OK  (tokens left %.1f)", tokens); } // allowed
        long waitMs = (long) Math.ceil((1 - tokens) / perSecond * 1000);        // time until one whole token exists
        return "429 Too Many Requests, Retry-After: " + (long) Math.ceil(waitMs / 1000.0) + "s"; // rejected (the header is in whole seconds)
    }                                                                           // end tryRequest

    public static void main(String[] args) {                                    // entry point
        TokenBucket b = new TokenBucket(3, 1);                                  // burst of 3, then 1 per second
        for (long t : List.of(0L, 100L, 200L, 300L, 400L, 1500L, 1600L, 5000L, 5001L, 5002L, 5003L)) // request times in ms
            System.out.printf("t=%4dms -> %s%n", t, b.tryRequest(t));           // one line per request
    }                                                                           // end main
}                                                                               // end class
```

```text
t=   0ms -> 200 OK  (tokens left 2.0)
t= 100ms -> 200 OK  (tokens left 1.1)
t= 200ms -> 200 OK  (tokens left 0.2)
t= 300ms -> 429 Too Many Requests, Retry-After: 1s
t= 400ms -> 429 Too Many Requests, Retry-After: 1s
t=1500ms -> 200 OK  (tokens left 0.5)
t=1600ms -> 429 Too Many Requests, Retry-After: 1s
t=5000ms -> 200 OK  (tokens left 2.0)
t=5001ms -> 200 OK  (tokens left 1.0)
t=5002ms -> 200 OK  (tokens left 0.0)
t=5003ms -> 429 Too Many Requests, Retry-After: 1s
```

The burst of three passes, the 4th and 5th get `429`; by 1.5 s one token has refilled; after a 3.4 s pause the bucket is full again (0.6 + 3.4 = 4 tokens, capped at 3), so exactly three more pass at 5.000 to 5.002 s and the fourth is refused. Send `RateLimit` headers (or the common `X-RateLimit-Remaining`) so well-behaved clients slow down before they hit the wall.

**Bulk operations:** `POST /api/orders/bulk` with 500 items should say which ones failed, not fail as one. Either make it all-or-nothing in one transaction (and say so), or return `200`/`207` with a per-item result list (`[{"index": 3, "status": 409, "detail": "duplicate sku"}]`). Cap the batch size, and accept large imports as a `202` job.

## 15. Common mistakes
> **In one line:** most API bugs are contract bugs: a wrong status code, an entity in the response, an unbounded list, a retry that charges twice, or a "small" field rename.
>
> **Picture:** the classic road-sign mistakes: a sign that says "Stop" but means "slow down", or a speed limit nobody can read.

| Mistake | What happens | Fix |
|---|---|---|
| `200 OK` with `{"error": "..."}` | Monitoring sees no errors; clients and retries misbehave | Real 4xx/5xx with problem details |
| Verbs in URLs (`/getOrders`, `/deleteOrder?id=`) | Unpredictable API; `GET` with side effects gets triggered by crawlers and prefetchers | Nouns + methods; actions as sub-resources |
| Returning JPA entities | Leaks secrets, lazy-loading errors, schema changes break clients | Response DTOs |
| Binding requests onto entities | Mass assignment (`role`, `price`, `id`) | Request DTOs per use case |
| PATCH with "copy if not null" | Fields can never be cleared; nested objects get replaced | JSON Merge Patch, or three-state fields |
| No idempotency for `POST` payments/orders | Retries after timeouts create duplicates | `Idempotency-Key` stored with the response |
| Unbounded list endpoints | One day a request returns a million rows and the heap explodes | Paging with a max size |
| Offset paging for feeds or exports | Duplicates and gaps while data changes; slow deep pages | Keyset/cursor paging |
| Sort without a unique tie-breaker | Rows swap between pages at ties | Append `id` to every sort |
| Sorting by any client-supplied property | Exposes hidden fields, 500s on typos, full scans | Whitelist mapped to columns |
| Money as `double` | `0.30000000000000004` | `BigDecimal` as a string, or minor units |
| 64-bit ids as JSON numbers | JavaScript rounds them | Strings |
| `LocalDateTime` in responses | Nobody knows the zone | `Instant`/`OffsetDateTime` |
| Renaming/removing a field "because nobody uses it" | Somebody did | Additive changes; new version for breaking ones |
| No concurrency control on updates | Lost updates between two users | ETag + `If-Match` (or `@Version` in the body) |
| Returning `Page` directly | Unstable JSON shape (Spring Data warns) | `PagedModel` or your own page DTO |
| Swagger UI open in production | Free reconnaissance for attackers | Disable or protect it |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** a review list for every new endpoint: shape, status codes, safety, retries, paging, concurrency, versioning, docs and tests.
>
> **Picture:** a pilot's pre-flight checklist: boring, short, and the reason the plane lands.

- [ ] URL is a plural noun (+ id); no verbs; nesting at most one level; lower-case with hyphens.
- [ ] The method matches the effect: `GET` changes nothing; `PUT` replaces; `PATCH` is partial; `DELETE` is idempotent.
- [ ] Request and response are DTOs (records); no entity crosses the controller boundary; no secrets in responses.
- [ ] Unknown request fields: ignored or rejected, deliberately.
- [ ] Input validated (`@Valid`, Day 13); errors are problem details with the right 4xx; no stack traces.
- [ ] Success codes: `201` + `Location` for creates, `204` for empty responses, `202` + status URL for slow work.
- [ ] `POST` that creates money or orders accepts an `Idempotency-Key`; the key is stored with the response, fingerprinted, and claimed before the work.
- [ ] PATCH semantics are defined (merge patch or JSON Patch); clearing a field works; the result is validated.
- [ ] Lists: paged with a default and a maximum size; `PagedModel` or a page DTO; keyset for large or fast-changing data.
- [ ] Sorting: whitelisted fields, a default sort, a unique tie-breaker; filters are bound parameters.
- [ ] Updates are protected against lost updates (ETag/`If-Match` → `412`, or `@Version` → `409`).
- [ ] Caching headers are deliberate: `Cache-Control`, `ETag`, `Vary` (including the version header).
- [ ] Money, ids, timestamps, enums follow the convention sheet; empty lists are `[]`.
- [ ] The change is additive, or it ships as a new API version with deprecation headers on the old one.
- [ ] Rate limits and payload size limits exist (gateway or app); `429` carries `Retry-After`.
- [ ] OpenAPI shows the endpoint with every status code, and the document is diffed in CI.
- [ ] Tests: `@WebMvcTest` for status codes, headers and JSON shape (Day 17), including the error cases.

## 17. Interview questions with answers
> **In one line:** REST questions check that you can justify methods, status codes, idempotency, DTOs, paging, versioning and concurrency control with concrete examples, not slogans.
>
> **Picture:** explaining the post office's rules to a new clerk: what each form is for, and what goes wrong without it.

1. **What makes an API "RESTful" in practice?** Resources named by URLs, a uniform interface (standard methods with standard meanings), stateless requests (each carries its own credentials and context), cacheable responses with explicit headers, and representations such as JSON. Hypermedia links (HATEOAS) are the strict last step; most production "REST" APIs stop before it, and that's fine if you say so.
2. **Safe vs idempotent?** Safe: no state change (`GET`, `HEAD`, `OPTIONS`). Idempotent: doing it N times has the same effect as once (`PUT`, `DELETE`, plus the safe ones). `POST` is neither; `PATCH` is not guaranteed to be. The status code may differ on a repeat (`201` then `200`, `204` then `404`); the server state must not.
3. **`PUT` vs `PATCH` vs `POST`?** `POST` creates under a collection (the server picks the id) or triggers a process. `PUT` replaces the resource at a known URL completely (it may also create it, if the client chooses ids). `PATCH` changes part of it, in a declared format (merge patch or JSON Patch).
4. **How do you make order creation safe to retry?** An `Idempotency-Key` header: the server claims the key in a unique row before doing the work, stores the response with a fingerprint of the request, replays the response for a retry with the same body, returns `409` for the same key with a different body or while the first attempt is still running, and expires keys after a day. The key row and the order commit in the same transaction.
5. **Why not return JPA entities from controllers?** Leaked fields (password hashes, internal flags), lazy-loading exceptions or N+1 during serialisation, bidirectional relations causing infinite recursion, and the database schema becoming the public contract. Inputs bound to entities allow mass assignment. DTOs per use case fix all of it.
6. **400 vs 422, 401 vs 403, 404 vs 410?** 400 = malformed (bad JSON, wrong type); 422 = well-formed but semantically invalid (many teams use 400 for both; consistency matters more). 401 = not authenticated; 403 = authenticated but not allowed. 404 = not found (also used to hide existence); 410 = gone for good.
7. **When do you return 201, 202 and 204?** 201 after creating, with `Location`; 202 when work was accepted but not done yet, with a status URL; 204 for success with no body (delete, actions).
8. **Offset vs keyset pagination?** Offset (`LIMIT/OFFSET`) supports page numbers but repeats or skips rows when data changes and slows down for deep pages because skipped rows are still read. Keyset (`WHERE (created_at, id) < (?, ?)`) continues after the last row seen, uses the index directly and is stable; it can't jump to page N. In Spring Data: `Page` (with count), `Slice` (size + 1), `Window` with keyset `ScrollPosition`.
9. **Why add `id` to every sort?** Without a unique last sort key, rows with equal values have no defined order and can swap between page requests, so one row appears twice and another never. The keyset cursor must include the same columns.
10. **Is `?sort=` from Spring Data safe?** It's parsed into `Sort` but the property names are not validated against your model (the Spring Data reference says so). Whitelist and map them, or a client can sort by hidden properties, cause errors, or force slow queries.
11. **How do you version an API, and what does Spring 7 add?** Prefer additive changes; for breaking ones, a version in the path, a header, a query parameter or a media type parameter. Spring Framework 7 resolves the version (`spring.mvc.apiversion.use.header=API-Version`), validates it against supported versions (400 if unsupported or missing), and maps it with `@GetMapping(version = "1.1")` or a baseline `"1.2+"`; the highest mapping at or below the request version wins. It can also send `Deprecation` and `Sunset` headers.
12. **How do ETags prevent lost updates?** The server sends `ETag: "v7"`; the client updates with `If-Match: "v7"`; if the resource changed meanwhile, the server answers `412 Precondition Failed` instead of overwriting. Requiring the header (`428`) stops clients from skipping the check. With `If-None-Match` on `GET`, the same ETag gives `304 Not Modified` and saves bandwidth.
13. **How do you handle a partial update that must be able to clear a field?** JSON Merge Patch: absent = keep, `null` = clear, objects merge recursively. A DTO with "copy if not null" can't tell absent from null; use a JSON tree or three-state fields, and validate the merged result.
14. **Where does OpenAPI fit?** It's the machine-readable contract: springdoc 3.x (Boot 4) generates it from controllers at `/v3/api-docs` with Swagger UI at `/swagger-ui.html`; teams generate clients from it, test against it, and diff it in CI to catch breaking changes. Contract-first generates server stubs from a hand-written spec instead.
15. **How should money and timestamps appear in JSON?** Money as a decimal string with a currency, or integer minor units, never a binary double. Timestamps as ISO-8601 instants or offsets (`2026-12-04T15:00:00Z`), never zone-less local times. 64-bit ids as strings for JavaScript clients.
16. **How do you design a long-running endpoint?** Accept with `202` and `Location: /jobs/{id}`, run the work asynchronously with its state in a table, let clients poll with back-off (or get a webhook), and return the result URL when done. Don't hold a request thread for minutes.

## 18. Scenario-based questions
> **In one line:** API problems from real projects, and the first thing to check.
>
> **Picture:** the post office's complaints book: what the customer saw, where the clerk looks, what changes.

1. **Customers were charged twice during a network incident.** The mobile app retried `POST /payments` after timeouts. Add `Idempotency-Key` (generated once per checkout attempt on the device), claim it in a unique row before charging, store and replay the response, and pass the same key on to the payment provider (most support one).
2. **A customer's phone number can't be removed through the app.** The PATCH handler copies non-null DTO fields, so `{"phone": null}` is ignored. Switch to merge-patch semantics (absent vs null), validate the merged result, and add a test for clearing.
3. **The admin "all orders" page gets slower every month; page 5,000 takes 4 seconds.** Deep `OFFSET` reads and discards 100,000 rows, and `Page` runs a full `count(*)` each time. Use keyset pagination for deep browsing (or cap the page number), use `Slice` where totals aren't needed, and index `(created_at, id)`.
4. **Users of the infinite-scroll feed see the same post twice.** Offset paging while new posts arrive pushes items onto the next page. Switch to a cursor (`after=<created_at,id>`), with `id` as the tie-breaker.
5. **A security review finds `passwordHash` in a JSON response.** A controller returns the `User` entity. Return a response DTO; add a test that asserts the JSON has exactly the expected fields; check other endpoints (and logs) for the same leak.
6. **After a release, the Android app crashes on the order screen.** A field was renamed from `total` to `amount`, or an enum value was added that the app didn't expect. Restore `total` (send both during a transition), version the breaking change, add an OpenAPI diff to CI, and require clients to tolerate unknown enum values.
7. **Two support agents edit the same ticket; one agent's changes keep disappearing.** No concurrency control: last write wins. Return an ETag (the entity's `@Version`), require `If-Match` on `PUT`/`PATCH`, answer `412` on mismatch, and let the UI show "changed by someone else, reload".
8. **A partner's integration hammers `GET /products` 50 times a second and slows everyone down.** Add per-key rate limiting at the gateway (token bucket, `429` + `Retry-After`), `Cache-Control` and ETags on product responses so they can revalidate cheaply, and offer a delta endpoint or webhooks for changes.
9. **A `GET /reports?month=` request times out at the load balancer after 60 seconds.** Make it a job: `POST /reports` → `202` with a status URL, generate the report asynchronously, store the file, and serve it from a result URL (or object storage).
10. **`?sort=internalScore` reveals the order of a hidden ranking.** The sort property isn't whitelisted. Map allowed API names to columns, reject the rest with `400`, and add a test for a forbidden property.
11. **After a deploy, clients get 406 Not Acceptable for `/reports/42`.** The client sends `Accept: application/pdf` but the endpoint only produces JSON (or the reverse after someone added `produces`). Fix: support the media type or tell the client to ask for JSON. Prevent: contract tests with the clients' real headers.
12. **A list endpoint returns 2 MB of JSON and mobile users complain.** It returns full objects with nested collections for every item. Fix: a summary DTO for lists, pagination, and gzip compression (`server.compression.enabled=true`). Prevent: set a response-size budget per endpoint and measure it.

## 19. Practice tasks
> **In one line:** the practice set turns today's API rules into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** a trainee clerk working through the tricky counter cases before the festival rush.

The [Day 15 practice set](day-15-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK and the teaching driver:
1. Add expiry to section 5's idempotency store (keys older than 24 hours of a fake clock are forgotten) and a fingerprint that ignores JSON key order.
2. Extend section 8 into a `Slice`: fetch `size + 1` rows and return `hasNext` without a count query; then encode the keyset cursor as Base64 JSON and decode it on the next request.
3. Add `ShallowEtagHeaderFilter`-style ETags to section 11's server (an MD5 of the response bytes) and show that `304` saves bytes but the handler still runs.
4. Combine sections 10 and 11: route `API-Version: 1` and `2` on the JDK server to two handlers that return different JSON for the same order, and add `Deprecation` and `Sunset` headers to version 1.
5. Implement JSON Patch (RFC 6902) `add`, `remove`, `replace` and `test` over the maps from section 7, and show `test` preventing a stale change.

## 20. Quick revision
> **In one line:** nouns and standard methods, honest status codes, idempotent retries, DTOs instead of entities, bounded and stable lists, additive changes or new versions, ETags against lost updates, and an OpenAPI contract.
>
> **Picture:** the post office's laminated card by the counter: forms, codes, tickets, queue rules.

- **URLs and methods:** plural nouns + ids; filters/sort/paging in the query; actions as sub-resources or state changes; `GET` safe; `PUT`/`DELETE` idempotent; `POST` neither.
- **Status codes:** 201 + `Location`, 202 + status URL, 204; 400/401/403/404/405/409/412/415/422/428/429; never 200 with an error body.
- **Retries:** `Idempotency-Key` → claim first, store the response with a fingerprint, replay; 409 for a reused key or one still in progress.
- **DTOs:** request DTOs stop mass assignment; response DTOs stop leaks and lazy loading; one per use case; MapStruct or hand-written mappers.
- **PATCH:** merge patch (absent keep, null clear, objects merge, arrays replace) or JSON Patch; validate the result.
- **Paging:** `page` 0-based, `size` default 20, cap it; `PagedModel` for stable JSON; offset repeats/skips and slows deep down; keyset `(created_at, id) < (?, ?)` is stable and fast.
- **Sorting:** whitelist → columns, default sort, `id` tie-breaker; Spring's `Sort` isn't validated for you.
- **Versioning:** additive by default; Spring 7: `spring.mvc.apiversion.*`, `@GetMapping(version = "1.1")`, baseline `"1.2+"`, highest at or below wins, 400 for missing/unsupported/no match; deprecation headers.
- **Concurrency and caching:** ETag + `If-None-Match` → 304; `If-Match` → 412; require it with 428; `Cache-Control`, `Vary`.
- **JSON:** camelCase, money as decimal string or minor units, big ids as strings, ISO-8601 instants, enums as strings, `[]` not null.
- **Docs:** springdoc 3.x → `/v3/api-docs`, `/swagger-ui.html`; diff the contract in CI; hide it in production if private.

---

**Next:** [Day 15 practice problems](day-15-practice-problems.md), then [Day 16: Spring Security](day-16-security.md): the filter chain, authentication vs authorization, password hashing, JWTs, and CORS/CSRF.

## 21. How it works inside (audit addition, 5 Dec 2026): evaluating conditional requests
> **In one line:** when a request carries several `If-*` headers, RFC 9110 §13.2.2 fixes the order a server checks them in, and that order decides between 200, 304 and 412.
>
> **Picture:** airport security lanes in a fixed order: passport first, then boarding pass, then bag check; failing an early lane means you never reach the later ones.

This note had no internals section; the audit adds one, checked against RFC 9110 ("Evaluation of Preconditions" and "Comparison").

**The order (RFC 9110 §13.2.2):**
1. `If-Match` present: if no current ETag matches (strong comparison), answer **412**.
2. Else, `If-Unmodified-Since` present: if the resource changed after that date, **412**.
3. `If-None-Match` present: if an ETag matches (weak comparison), answer **304** for GET/HEAD, **412** for other methods.
4. Else, for GET/HEAD with `If-Modified-Since`: if not changed since then, **304**.
5. Otherwise perform the method normally.

**More corners:**
- **`If-None-Match: *` on `PUT`** means "create only if it doesn't exist yet": 412 if the resource exists. It's the HTTP way to stop two clients from creating the same resource.
- **`If-Match: *`** means "only if it exists" (412 for a missing resource), useful for update-only PUTs.
- **Strong vs weak:** `If-Match` uses strong comparison, so `W/"v3"` never matches; `If-None-Match` uses weak comparison, so `W/"v3"` and `"v3"` match.
- **`304` carries no body** but must repeat the headers a `200` would have sent that affect caching (`ETag`, `Cache-Control`, `Vary`, `Expires`, `Date`).
- **Dates have one-second resolution**, so two updates within a second can't be told apart by `Last-Modified`; ETags don't have this gap.
- **Spring's `ShallowEtagHeaderFilter`** hashes the response body after the controller runs: it saves bandwidth on 304s but not server work, and it can't protect `PUT`s (use version-based ETags and `@Version` for that).

```java
import java.util.*;                                                             // List, Arrays

public class Preconditions {                                                    // RFC 9110 §13.2.2 evaluation order
    static String current = "\"v3\"";                                           // the resource's current strong ETag
    static boolean strongMatch(String header) {                                 // If-Match comparison
        if (header.equals("*")) return true;                                    // any current representation
        return Arrays.stream(header.split(",")).map(String::trim).anyMatch(t -> !t.startsWith("W/") && t.equals(current)); // weak tags never match strongly
    }
    static boolean weakMatch(String header) {                                   // If-None-Match comparison
        if (header.equals("*")) return true;                                    // any current representation
        return Arrays.stream(header.split(",")).map(String::trim).map(t -> t.startsWith("W/") ? t.substring(2) : t).anyMatch(current::equals); // ignore the W/ prefix
    }
    static int evaluate(String method, String ifMatch, String ifNoneMatch) {    // dates left out to keep it short
        if (ifMatch != null && !strongMatch(ifMatch)) return 412;               // step 1
        if (ifNoneMatch != null && weakMatch(ifNoneMatch))                      // step 3
            return method.equals("GET") || method.equals("HEAD") ? 304 : 412;   // 304 only for safe reads
        return method.equals("PUT") ? 204 : 200;                                // step 5: perform the method
    }
    public static void main(String[] args) {                                    // entry point
        String[][] reqs = {{"GET", null, "\"v3\""}, {"GET", null, "W/\"v3\""}, {"GET", null, "\"v2\""}, // revalidation cases
                           {"PUT", "\"v3\"", null}, {"PUT", "\"v2\"", null}, {"PUT", "W/\"v3\"", null}, // update cases
                           {"PUT", null, "*"}, {"PUT", "\"v3\"", "\"v3\""}};                          // create-only and both headers
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Method | If-Match | If-None-Match | Status |");   // header
        System.out.println("|---|---|---|---|");                               // separator
        for (String[] r : reqs)                                                 // each request
            System.out.println("| " + r[0] + " | " + (r[1] == null ? "-" : "`" + r[1] + "`") + " | " + (r[2] == null ? "-" : "`" + r[2] + "`") + " | " + evaluate(r[0], r[1], r[2]) + " |"); // one row
    }
}
```

```text
== DR1
| Method | If-Match | If-None-Match | Status |
|---|---|---|---|
| GET | - | `"v3"` | 304 |
| GET | - | `W/"v3"` | 304 |
| GET | - | `"v2"` | 200 |
| PUT | `"v3"` | - | 204 |
| PUT | `"v2"` | - | 412 |
| PUT | `W/"v3"` | - | 412 |
| PUT | - | `*` | 412 |
| PUT | `"v3"` | `"v3"` | 412 |
```

**Dry run 4: requests against a resource whose ETag is `"v3"`** (copied from the output above)

| Method | If-Match | If-None-Match | Status |
|---|---|---|---|
| GET | - | `"v3"` | 304 |
| GET | - | `W/"v3"` | 304 |
| GET | - | `"v2"` | 200 |
| PUT | `"v3"` | - | 204 |
| PUT | `"v2"` | - | 412 |
| PUT | `W/"v3"` | - | 412 |
| PUT | - | `*` | 412 |
| PUT | `"v3"` | `"v3"` | 412 |

Reading it: a GET with the current tag (strong or weak) gets 304; an old tag gets the full 200. A PUT with the current strong tag succeeds; with an old tag or a weak tag it gets 412, so the client must re-read. `If-None-Match: *` on a PUT fails because the resource exists (create-only semantics). With both headers, `If-Match` passes and then `If-None-Match` matches, so a non-GET gets 412.

**Dry run 5: the same GET, three times, with a cache**

| Request | Client sends | Server work | Response |
|---|---|---|---|
| 1st GET | nothing | load, serialise | 200, `ETag: "v3"`, body |
| 2nd GET | `If-None-Match: "v3"` | compare version only | 304, no body |
| after an update to v4 | `If-None-Match: "v3"` | load, serialise | 200, `ETag: "v4"`, body |

**More scenarios:**
13. **Two admins both "create" the same coupon code with `PUT /coupons/DIWALI` and the second silently overwrites the first.** Require `If-None-Match: *` for creation; the second request then gets 412 and can decide what to do.
14. **Mobile clients never get 304s, though the server sets ETags.** The API sends weak ETags and a proxy strips `If-None-Match`, or each response computes a different ETag (a timestamp inside the body). Base the ETag on the entity version and check the proxy's header rules.
