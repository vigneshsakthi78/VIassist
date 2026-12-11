# Backend Day 10: The Spring MVC Request Flow (DispatcherServlet, simulated in plain Java)

**Goal:**
- Follow one HTTP request through a Spring MVC application: filters, the `DispatcherServlet`, handler mapping, interceptors, argument resolution, your controller method, message conversion, exception handling, and back out.
- Read everyday controller code (`@RestController`, `@GetMapping`, `@PathVariable`, `@RequestParam`, `@RequestBody`, `@Valid`, `ResponseEntity`, `@RestControllerAdvice`) and know which part of the framework handles each annotation.
- Predict the status code of any request: 200/201/204 on success, 400 for bad input, 404 when no route matches, 405 when the path matches but the method doesn't, 406/415 for media types, 500 for bugs, and the handler that produces each one.
- Understand why controllers must be stateless, how filters differ from interceptors, and how to test a controller without starting a server.

**How this was verified, honestly:**
- **Spring is not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework` starts with `// not run: Spring isn't installed`. What it describes comes from the Spring Framework documentation (versions 6 and 7; Spring Boot 3 and 4).
- What *was* run: a small front controller written in plain Java with our own annotations (`@RestController`, `@GetMapping`, `@PostMapping`, `@PathVariable`, `@RequestParam`, `@RequestBody`, `@ExceptionHandler`), reflection, and the JDK's `HttpServer`. Each stage gets its own program, and section 11 combines them into one dispatcher that serves real HTTP requests.
- **Every server binds to 127.0.0.1 on a free port chosen by the OS, and is stopped in a `finally` block inside the same program**, so no process outlives a run.
- The routing, argument-conversion, exception-matching and interceptor-ordering rules are cross-checked against independent Python versions in the practice set.

---

## 1. Simple explanation
> **In one line:** every request enters through one front door, the `DispatcherServlet`, which finds the controller method for the URL, converts the request into that method's arguments, calls it, and turns the return value (or the exception) into an HTTP response.
>
> **Picture:** a hospital reception: every patient checks in at one desk, which looks up the right department (handler mapping), fills in the forms each doctor needs (argument resolvers), sends the patient in, and writes the discharge letter in the patient's language (message converters). If something goes wrong, there's a standard procedure (exception handlers).

On Day 6 and Day 7 you wrote the whole HTTP layer by hand: parsing paths, reading query strings, checking methods, parsing JSON, choosing status codes, catching exceptions. Spring MVC does all of that once, in the framework, and leaves you with methods like this:

```java
// not run: Spring isn't installed
@GetMapping("/orders/{id}")                                                     // route: GET /orders/<something>
OrderDto get(@PathVariable long id) { return service.find(id); }                // id converted from text; the result becomes JSON
```

That one line replaces about 30 lines of Day 7's controller: the path check, the `Long.parseLong` with a 400 on failure, the 405 for other methods, the JSON writing, the `Content-Type` header. The pattern is called a **front controller**: one object receives every request and dispatches it to small handlers.

## 2. Key definitions
> **In one line:** the DispatcherServlet delegates every step to a replaceable strategy object: mappings find handlers, adapters call them, resolvers fill arguments, converters write bodies, exception resolvers handle failures.
>
> **Picture:** a conductor who doesn't play any instrument: each section (strings, brass, percussion) plays its part when cued.

| Term | What it does | Our simulation |
|---|---|---|
| **Servlet container** | Accepts TCP connections, parses HTTP, runs filters and the servlet on a thread from its pool | The JDK's `HttpServer` (Tomcat in Spring Boot) |
| **Filter** | Code around the whole servlet: logging, security, CORS, compression | A wrapper around `dispatch` |
| **`DispatcherServlet`** | The front controller: one servlet for all URLs, running the steps below | `Dispatcher.dispatch(request)` |
| **`HandlerMapping`** | Finds the handler (controller method) for a request; `RequestMappingHandlerMapping` reads `@RequestMapping`/`@GetMapping` | A route table built by reflection |
| **`HandlerInterceptor`** | `preHandle` / `postHandle` / `afterCompletion` around the handler, inside the servlet | A list of interceptors |
| **`HandlerAdapter`** | Knows how to call a kind of handler; `RequestMappingHandlerAdapter` calls annotated methods | `Method.invoke` |
| **`HandlerMethodArgumentResolver`** | Produces one argument: `@PathVariable`, `@RequestParam`, `@RequestHeader`, `@RequestBody`, ... | One resolver per annotation |
| **Type conversion** | Text from the URL or headers → `long`, `int`, `boolean`, enums, dates | A small converter |
| **`HttpMessageConverter`** | Reads a request body into an object and writes a return value into a body, by media type | A tiny JSON reader and writer |
| **`ResponseEntity`** | A return value that carries status, headers and body | A record with the same parts |
| **`HandlerExceptionResolver`** | Turns an exception into a response; `@ExceptionHandler` and `@ControllerAdvice` methods are found this way | A resolver that picks the closest exception type |
| **`ProblemDetail`** | Spring 6+'s representation of RFC 9457 `application/problem+json` errors (Day 6) | A map written as JSON |

## 3. What a real Spring MVC controller looks like (not run: Spring isn't installed)
> **In one line:** annotations on the class and methods describe routes and where each argument comes from; the return value is the response body, and an advice class turns exceptions into error responses.
>
> **Picture:** a restaurant menu with clear rules: each dish (route) lists its ingredients (arguments) and where they come from, and the kitchen's complaints procedure (advice) is printed at the bottom.

```java
package com.shop.orders;                                                        // not run: Spring isn't installed

import jakarta.validation.Valid;                                                // triggers bean validation
import jakarta.validation.constraints.*;                                        // @NotBlank, @Min
import org.springframework.http.*;                                              // ResponseEntity, HttpStatus, ProblemDetail
import org.springframework.web.bind.annotation.*;                               // the MVC annotations
import java.net.URI;                                                            // the Location header
import java.util.List;                                                          // lists

record CreateOrder(@NotBlank String customer, @Min(1) int quantity) { }         // the request body, with constraints
record OrderDto(long id, String customer, int quantity, String status) { }      // the response body

@RestController                                                                 // @Controller + @ResponseBody on every method
@RequestMapping("/orders")                                                      // a prefix for every route below
class OrderController {                                                         // a singleton bean, shared by all requests
    private final OrderService service;                                         // injected (Day 9)
    OrderController(OrderService service) { this.service = service; }           // constructor injection

    @GetMapping("/{id}")                                                        // GET /orders/42
    OrderDto get(@PathVariable long id) { return service.find(id); }            // "42" -> 42L; the result -> JSON, 200

    @GetMapping                                                                 // GET /orders?status=NEW&page=0
    List<OrderDto> list(@RequestParam(defaultValue = "NEW") String status, @RequestParam(defaultValue = "0") int page) { return service.list(status, page); } // optional parameters

    @PostMapping                                                                // POST /orders with a JSON body
    ResponseEntity<OrderDto> create(@Valid @RequestBody CreateOrder body) {     // JSON -> record, then validated
        OrderDto o = service.create(body);                                      // business logic
        return ResponseEntity.created(URI.create("/orders/" + o.id())).body(o); // 201 + Location
    }                                                                           // end create

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)              // DELETE /orders/42 -> 204
    void cancel(@PathVariable long id) { service.cancel(id); }                  // no body
}                                                                               // end class

@RestControllerAdvice                                                           // exception handlers for every controller
class ApiErrors {                                                               // a bean, found by its annotation
    @ExceptionHandler(OrderNotFoundException.class)                             // our own exception
    ProblemDetail notFound(OrderNotFoundException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage()); } // 404 problem+json
}                                                                               // end class
```

Things this code doesn't say but Spring does anyway:
- A request to `/orders/abc` never reaches `get`: converting `"abc"` to `long` fails and Spring answers **400**.
- `PUT /orders/42` matches the path but no method: **405** with an `Allow` header.
- A POST without `Content-Type: application/json` gets **415**; a client that accepts only `text/csv` gets **406**.
- A body failing `@NotBlank` or `@Min` throws `MethodArgumentNotValidException`, answered with **400** and the field errors.
- An exception nobody handles becomes **500** with a generic body; the stack trace goes to the log, not to the client.

## 4. The journey of one request, step by step
> **In one line:** container → filters → DispatcherServlet → handler mapping → interceptors' `preHandle` → argument resolvers → your method → return-value handling and message conversion → `postHandle` → (exception resolvers if anything threw) → `afterCompletion` → filters → container.
>
> **Picture:** a parcel through a sorting centre: the gate scans it (filters), the sorting desk reads the address (mapping), checkpoints stamp it on the way in and out (interceptors), the right van delivers it (your method), and returns follow a fixed procedure (exception handling).

What happens for `POST /orders` with a JSON body, in the order Spring runs it (`DispatcherServlet.doDispatch`):

| # | Step | Who | What can go wrong | Status |
|---|---|---|---|---|
| 1 | Accept the connection, parse the request, pick a thread | Tomcat | Malformed HTTP | 400 (from Tomcat) |
| 2 | Run the filter chain (security, CORS, logging) | `Filter`s | Not authenticated / forbidden | 401 / 403 (Spring Security) |
| 3 | Find the handler for method + path | `HandlerMapping` | No path matches / path matches but not the method | 404 / 405 |
| 4 | Check `consumes`/`produces` against `Content-Type`/`Accept` | `HandlerMapping` | Unsupported body type / unacceptable response type | 415 / 406 |
| 5 | `preHandle` of each interceptor, in order | `HandlerInterceptor`s | One returns `false` | whatever it wrote |
| 6 | Resolve each argument (path variables, parameters, headers, body) | Argument resolvers + converters | Missing parameter, bad number, bad JSON | 400 |
| 7 | Validate `@Valid` arguments | Bean validation | Constraint violations | 400 |
| 8 | Invoke the controller method | `HandlerAdapter` | Your exception | depends on handlers |
| 9 | Handle the return value: write the object as JSON | Return-value handlers + `HttpMessageConverter` | Can't serialise | 500 |
| 10 | `postHandle` of each interceptor, in reverse order (only if no exception) | Interceptors | | |
| 11 | If anything in 5–10 threw: find an exception handler | `HandlerExceptionResolver`s (`@ExceptionHandler`, `@ResponseStatus`, defaults) | Nothing handles it | 500 |
| 12 | `afterCompletion` of each interceptor whose `preHandle` returned `true`, in reverse order, always | Interceptors | | |
| 13 | Back out through the filters; Tomcat writes the response | Filters, Tomcat | | |

The rest of this note builds steps 3 to 12 in plain Java.

## 5. Handler mapping: from method + path to a controller method
> **In one line:** at startup, every annotated method becomes a route (HTTP method + path pattern); per request, the mapping collects the routes whose pattern matches the path, keeps those with the right method, and picks the most specific: 404 if no path matched, 405 if only the method was wrong.
>
> **Picture:** a building directory: first find the floor and room number, then check the door is for visitors; if the room exists but the door is staff-only, the sign tells you which doors you may use.

Spring's `RequestMappingHandlerMapping` does this once at startup by scanning `@Controller` beans. When several patterns match, the one with fewer variables wins, so `/orders/new` beats `/orders/{id}` for the path `/orders/new`. The program builds the route table from our own annotations and resolves a few requests:

```java
import java.lang.annotation.*;                                                  // our annotations
import java.lang.reflect.*;                                                     // methods
import java.util.*;                                                             // collections

public class HandlerMapping {                                                   // RequestMappingHandlerMapping, simplified
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE) @interface RequestMapping { String value(); } // a class-level prefix
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface GetMapping { String value() default ""; } // GET route
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface PostMapping { String value() default ""; } // POST route
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface DeleteMapping { String value() default ""; } // DELETE route

    record Route(String httpMethod, String pattern, Method handler) {           // one entry in the table
        int variables() { return (int) Arrays.stream(pattern.split("/")).filter(s -> s.startsWith("{")).count(); } // how many {vars}
        Map<String, String> match(String path) {                                // null if the pattern doesn't fit
            String[] p = pattern.split("/", -1), s = path.split("/", -1);       // segments (keep empty ones: "/orders/" differs)
            if (p.length != s.length) return null;                              // different depth
            Map<String, String> vars = new LinkedHashMap<>();                   // captured variables
            for (int i = 0; i < p.length; i++) {                                // segment by segment
                if (p[i].startsWith("{") && p[i].endsWith("}") && !s[i].isEmpty()) vars.put(p[i].substring(1, p[i].length() - 1), s[i]); // capture
                else if (!p[i].equals(s[i])) return null;                       // a literal must be equal
            }                                                                   // end segments
            return vars;                                                        // matched
        }                                                                       // end match
    }                                                                           // end Route

    static List<Route> scan(Class<?>... controllers) {                          // build the table at startup
        List<Route> routes = new ArrayList<>();                                 // all routes
        for (Class<?> c : controllers) {                                        // each controller
            String prefix = c.isAnnotationPresent(RequestMapping.class) ? c.getAnnotation(RequestMapping.class).value() : ""; // class prefix
            for (Method m : c.getDeclaredMethods()) {                           // each method
                if (m.isAnnotationPresent(GetMapping.class)) routes.add(new Route("GET", prefix + m.getAnnotation(GetMapping.class).value(), m)); // GET
                if (m.isAnnotationPresent(PostMapping.class)) routes.add(new Route("POST", prefix + m.getAnnotation(PostMapping.class).value(), m)); // POST
                if (m.isAnnotationPresent(DeleteMapping.class)) routes.add(new Route("DELETE", prefix + m.getAnnotation(DeleteMapping.class).value(), m)); // DELETE
            }                                                                   // end methods
        }                                                                       // end controllers
        routes.sort(Comparator.comparing(Route::pattern).thenComparing(Route::httpMethod)); // stable order for printing
        return routes;                                                          // the table
    }                                                                           // end scan

    static String resolve(List<Route> routes, String method, String path) {     // one request
        List<Route> byPath = routes.stream().filter(r -> r.match(path) != null).toList(); // step 1: the path
        if (byPath.isEmpty()) return "404 Not Found";                           // nothing at this path
        List<Route> both = byPath.stream().filter(r -> r.httpMethod().equals(method)).sorted(Comparator.comparingInt(Route::variables)).toList(); // step 2: the method; fewest variables first
        if (both.isEmpty()) return "405 Method Not Allowed, Allow: " + String.join(", ", new TreeSet<>(byPath.stream().map(Route::httpMethod).toList())); // the path exists
        Route best = both.get(0);                                               // the most specific
        return best.handler().getDeclaringClass().getSimpleName() + "." + best.handler().getName() + " " + best.match(path); // handler and variables
    }                                                                           // end resolve

    @RequestMapping("/orders") static class OrderController {                   // a controller
        @GetMapping void list() { }                                             // GET /orders
        @PostMapping void create() { }                                          // POST /orders
        @GetMapping("/{id}") void get() { }                                     // GET /orders/{id}
        @GetMapping("/new") void form() { }                                     // GET /orders/new: a literal
        @DeleteMapping("/{id}") void cancel() { }                               // DELETE /orders/{id}
        @GetMapping("/{id}/items/{line}") void item() { }                       // two variables
    }                                                                           // end class
    static class HealthController { @GetMapping("/health") void health() { } } // no prefix

    public static void main(String[] args) {                                    // entry point
        List<Route> routes = scan(OrderController.class, HealthController.class); // startup
        for (Route r : routes) System.out.printf("route %-6s %-26s -> %s%n", r.httpMethod(), r.pattern(), r.handler().getName()); // the table
        for (String req : List.of("GET /orders/new", "GET /orders/42", "GET /orders/42/items/3", "DELETE /orders", "GET /orders/", "GET /order", "POST /health")) { // requests
            String[] mp = req.split(" ");                                       // method and path
            System.out.printf("%-24s => %s%n", req, resolve(routes, mp[0], mp[1])); // result
        }                                                                       // end requests
    }                                                                           // end main
}                                                                               // end class
```

```text
route GET    /health                    -> health
route GET    /orders                    -> list
route POST   /orders                    -> create
route GET    /orders/new                -> form
route DELETE /orders/{id}               -> cancel
route GET    /orders/{id}               -> get
route GET    /orders/{id}/items/{line}  -> item
GET /orders/new          => OrderController.form {}
GET /orders/42           => OrderController.get {id=42}
GET /orders/42/items/3   => OrderController.item {id=42, line=3}
DELETE /orders           => 405 Method Not Allowed, Allow: GET, POST
GET /orders/             => 404 Not Found
GET /order               => 404 Not Found
POST /health             => 405 Method Not Allowed, Allow: GET
```

**Dry run 1: resolving four requests against the table**

| Request | Routes whose path matches | Matching the method | Chosen | Result |
|---|---|---|---|---|
| `GET /orders/new` | `/orders/new` (0 vars), `/orders/{id}` (1 var; GET and DELETE) | GET `/orders/new`, GET `/orders/{id}` | fewest variables → `/orders/new` | `form` |
| `GET /orders/42` | `/orders/{id}` (GET, DELETE) | GET `/orders/{id}` | the only one | `get`, `id=42` |
| `DELETE /orders` | `/orders` (GET, POST) | none | | **405**, `Allow: GET, POST` |
| `GET /orders/` | none: the trailing slash makes an extra empty segment | | | **404** |

Notes on real Spring:
- Since Spring Framework 6, **`/orders/` does not match `/orders`** (trailing-slash matching is off by default), which is what our segment rule gives. Spring Boot 2 apps matched both, so an upgrade can turn working links into 404s.
- Spring also answers `HEAD` for every `GET` route and `OPTIONS` for every path automatically, and adds them to `Allow`.
- Patterns can also contain `*` (one segment), `**` (the rest of the path) and regular expressions such as `{id:\d+}`; specificity then also counts wildcards.
- Spring Framework 7 adds **API versioning** to mappings (`@GetMapping(path = "/orders", version = "1.1")`), with the version read from a header, a query parameter or the path.

## 6. Argument resolvers and type conversion
> **In one line:** each parameter of the handler method has a resolver chosen by its annotation; the resolver finds the raw text (path variable, query parameter, header, body), and a converter turns it into the parameter's type, answering 400 when it's missing or doesn't convert.
>
> **Picture:** a form-filling clerk: for each box on the doctor's form, they know which document to copy from (ID card, prescription, insurance letter) and how to write it (date format, number), and they send you back if a document is missing.

Real Spring examples (not run):

```java
// not run: Spring isn't installed
@GetMapping("/orders/{id}") OrderDto get(@PathVariable long id) { }            // "/orders/abc" -> 400 (type mismatch)
@GetMapping("/orders") List<OrderDto> list(@RequestParam(defaultValue = "NEW") Status status, @RequestParam(required = false) Integer page) { } // optional and defaulted
@PostMapping("/orders") OrderDto create(@RequestBody CreateOrder body, @RequestHeader("Idempotency-Key") String key) { } // body and header
```

Our resolvers use explicit names in the annotations (`@PathVariable("id")`), because classes compiled without `-parameters` don't keep parameter names (Day 9, section 8). The program resolves the arguments of three handler methods for several requests, and prints either the arguments or the 400 message:

```java
import java.lang.annotation.*;                                                  // our annotations
import java.lang.reflect.*;                                                     // parameters
import java.util.*;                                                             // maps

public class ArgumentResolvers {                                                // HandlerMethodArgumentResolver, simplified
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.PARAMETER) @interface PathVariable { String value(); } // from the path
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.PARAMETER) @interface RequestParam { String value(); boolean required() default true; String defaultValue() default "\n"; } // from the query; "\n" = no default (Spring uses a similar marker)
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.PARAMETER) @interface RequestHeader { String value(); } // from a header
    enum Status { NEW, PAID, SHIPPED }                                          // an enum parameter

    record Request(Map<String, String> pathVars, Map<String, String> query, Map<String, String> headers) { } // what resolvers can read
    static class BadRequest extends RuntimeException { BadRequest(String m) { super(m); } } // becomes 400

    static Object convert(String raw, Class<?> type, String what) {             // text -> the parameter's type (Spring's ConversionService, simplified)
        try {                                                                   // conversion can fail
            if (type == String.class) return raw;                               // as is
            if (type == long.class || type == Long.class) return Long.parseLong(raw.trim()); // numbers
            if (type == int.class || type == Integer.class) return Integer.parseInt(raw.trim()); // numbers
            if (type == boolean.class || type == Boolean.class) {               // Spring accepts several spellings
                String v = raw.trim().toLowerCase(Locale.ROOT);                 // case-insensitive
                if (Set.of("true", "on", "yes", "1").contains(v)) return true;  // true values
                if (Set.of("false", "off", "no", "0").contains(v)) return false; // false values
                throw new IllegalArgumentException("Invalid boolean value '" + raw + "'"); // anything else
            }                                                                   // end boolean
            if (type.isEnum()) { @SuppressWarnings({"unchecked", "rawtypes"}) Object e = Enum.valueOf((Class<Enum>) type, raw.trim()); return e; } // exact constant name
            throw new IllegalStateException("no converter for " + type);        // a bug, not bad input
        } catch (IllegalArgumentException e) {                                  // NumberFormatException is one too
            throw new BadRequest(what + ": failed to convert '" + raw + "' to " + type.getSimpleName()); // MethodArgumentTypeMismatchException -> 400
        }                                                                       // end try
    }                                                                           // end convert

    static Object resolve(Parameter p, Request r) {                             // one argument
        if (p.isAnnotationPresent(PathVariable.class)) { String n = p.getAnnotation(PathVariable.class).value(); return convert(r.pathVars().get(n), p.getType(), "path variable '" + n + "'"); } // always present if the route matched
        if (p.isAnnotationPresent(RequestHeader.class)) {                       // a header
            String n = p.getAnnotation(RequestHeader.class).value(), v = r.headers().get(n.toLowerCase(Locale.ROOT)); // header names are case-insensitive
            if (v == null) throw new BadRequest("Required request header '" + n + "' is not present"); // Spring's wording
            return convert(v, p.getType(), "header '" + n + "'");               // convert
        }                                                                       // end header
        RequestParam rp = p.getAnnotation(RequestParam.class); String v = r.query().get(rp.value()); // a query parameter
        if (v == null && !rp.defaultValue().equals("\n")) v = rp.defaultValue(); // the default applies when missing
        if (v == null) {                                                        // still missing
            if (rp.required()) throw new BadRequest("Required request parameter '" + rp.value() + "' is not present"); // 400
            if (p.getType().isPrimitive()) throw new IllegalStateException("optional '" + rp.value() + "' can't be null as " + p.getType()); // Spring: IllegalStateException -> 500
            return null;                                                        // optional object types get null
        }                                                                       // end missing
        return convert(v, p.getType(), "parameter '" + rp.value() + "'");       // convert
    }                                                                           // end resolve

    static class OrderController {                                              // handler methods to resolve for
        void get(@PathVariable("id") long id) { }                               // GET /orders/{id}
        void list(@RequestParam(value = "status", defaultValue = "NEW") Status status, @RequestParam(value = "page", required = false) Integer page, @RequestParam(value = "urgent", required = false) Boolean urgent) { } // GET /orders
        void cancel(@PathVariable("id") long id, @RequestHeader("Idempotency-Key") String key) { } // DELETE /orders/{id}
        void broken(@RequestParam(value = "limit", required = false) int limit) { } // an optional primitive: a bug
    }                                                                           // end class

    static String call(String method, Request r) {                              // resolve all arguments of one handler
        Method m = Arrays.stream(OrderController.class.getDeclaredMethods()).filter(x -> x.getName().equals(method)).findFirst().orElseThrow(); // the handler
        try { List<Object> args = new ArrayList<>(); for (Parameter p : m.getParameters()) args.add(resolve(p, r)); return method + args; } // all arguments
        catch (BadRequest e) { return "400 " + e.getMessage(); }                // bad input
        catch (IllegalStateException e) { return "500 " + e.getMessage(); }    // a programming error
    }                                                                           // end call

    public static void main(String[] args) {                                    // entry point
        Map<String, String> none = Map.of();                                    // empty maps
        System.out.println(call("get", new Request(Map.of("id", "42"), none, none)));                                 // fine
        System.out.println(call("get", new Request(Map.of("id", "abc"), none, none)));                                // not a number
        System.out.println(call("get", new Request(Map.of("id", "99999999999999999999"), none, none)));               // too big for long
        System.out.println(call("list", new Request(none, none, none)));                                              // defaults and nulls
        System.out.println(call("list", new Request(none, Map.of("status", "PAID", "page", "2", "urgent", "yes"), none))); // all given
        System.out.println(call("list", new Request(none, Map.of("status", "paid"), none)));                          // enum names are case-sensitive
        System.out.println(call("list", new Request(none, Map.of("urgent", "maybe"), none)));                         // not a boolean
        System.out.println(call("cancel", new Request(Map.of("id", "7"), none, Map.of("idempotency-key", "k-1"))));   // header found, any case
        System.out.println(call("cancel", new Request(Map.of("id", "7"), none, none)));                               // header missing
        System.out.println(call("broken", new Request(none, none, none)));                                            // primitive with no value
    }                                                                           // end main
}                                                                               // end class
```

```text
get[42]
400 path variable 'id': failed to convert 'abc' to long
400 path variable 'id': failed to convert '99999999999999999999' to long
list[NEW, null, null]
list[PAID, 2, true]
400 parameter 'status': failed to convert 'paid' to Status
400 parameter 'urgent': failed to convert 'maybe' to Boolean
cancel[7, k-1]
400 Required request header 'Idempotency-Key' is not present
500 optional 'limit' can't be null as int
```

**Dry run 2: `GET /orders?status=PAID&page=2&urgent=yes` → `list(Status status, Integer page, Boolean urgent)`**

| Parameter | Annotation | Raw text | Converter | Value |
|---|---|---|---|---|
| `status` | `@RequestParam("status", defaultValue = "NEW")` | `"PAID"` | `Enum.valueOf(Status, "PAID")` | `PAID` |
| `page` | `@RequestParam("page", required = false)` | `"2"` | `Integer.parseInt` | `2` |
| `urgent` | `@RequestParam("urgent", required = false)` | `"yes"` | boolean spellings: true/on/yes/1 | `true` |

Without any parameters, `status` falls back to its default `NEW`, while `page` and `urgent` become `null`; that's why optional parameters should use object types (`Integer`, not `int`), as the last line shows. Since the conversion happens before your method runs, the controller never sees `"abc"` where it expects a number: the request is rejected with 400 first.

## 7. Return values, message converters and content negotiation
> **In one line:** the return value is handed to the first message converter that can write that type in a media type the client accepts: a `String` goes out as `text/plain`, an object as JSON, a `ResponseEntity` sets status and headers too, and when nothing fits the answer is 406.
>
> **Picture:** a translator's desk with several translators: the receptionist reads which languages the visitor understands, in order of preference, and hands the letter to the first translator who can write one of them.

The common return values of a `@RestController` method:

| Return type | Status | Body |
|---|---|---|
| An object, record, list or map | 200 (or `@ResponseStatus`) | Written by a converter, usually as JSON (Jackson) |
| `String` | 200 | Written as **`text/plain`** by `StringHttpMessageConverter`, which comes before Jackson, not as a JSON string |
| `ResponseEntity<T>` | whatever you set | The body, plus your headers (`Location`, `ETag`, `Cache-Control`) |
| `void` with `@ResponseStatus(NO_CONTENT)` | 204 | none |
| `ProblemDetail` | its status | `application/problem+json` |

The program writes return values with two converters (plain text for `String`, JSON for everything else, by reflection over records) and negotiates with the `Accept` header, preferring higher `q` values:

```java
import java.lang.reflect.RecordComponent;                                       // reading records
import java.util.*;                                                             // collections

public class MessageConverters {                                                // return values -> HTTP responses
    record ResponseEntity(int status, Map<String, String> headers, Object body) { } // status, headers and body together
    record OrderDto(long id, String customer, List<String> items, Status status, Double discount) { } // a response record
    enum Status { NEW, PAID }                                                   // written as its name

    static String json(Object v) {                                              // a tiny JSON writer (what Jackson does, minus everything else)
        if (v == null) return "null";                                           // null
        if (v instanceof String s) { StringBuilder b = new StringBuilder("\""); for (char c : s.toCharArray()) b.append(c == '"' ? "\\\"" : c == '\\' ? "\\\\" : c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c)); return b.append('"').toString(); } // escaped string
        if (v instanceof Number || v instanceof Boolean) return v.toString();   // numbers and booleans as they are
        if (v instanceof Enum<?> e) return json(e.name());                      // enums by name
        if (v instanceof Collection<?> c) { StringJoiner j = new StringJoiner(",", "[", "]"); for (Object o : c) j.add(json(o)); return j.toString(); } // arrays
        if (v instanceof Map<?, ?> m) { StringJoiner j = new StringJoiner(",", "{", "}"); m.forEach((k, x) -> j.add(json(String.valueOf(k)) + ":" + json(x))); return j.toString(); } // objects from maps
        if (v instanceof Record r) {                                            // objects from records, components in declaration order
            StringJoiner j = new StringJoiner(",", "{", "}");                   // the object
            for (RecordComponent c : r.getClass().getRecordComponents()) { try { j.add(json(c.getName()) + ":" + json(c.getAccessor().invoke(r))); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } } // each field
            return j.toString();                                                // done
        }                                                                       // end record
        throw new IllegalArgumentException("can't write " + v.getClass().getSimpleName()); // Jackson would fail too: 500
    }                                                                           // end json

    static List<String> accepted(String accept) {                               // parse Accept, best first
        record MT(String type, double q, int pos) { }                           // one media range
        List<MT> list = new ArrayList<>(); String[] parts = (accept == null ? "*/*" : accept).split(","); // missing = anything
        for (int i = 0; i < parts.length; i++) {                                // each range
            String[] f = parts[i].trim().split(";"); double q = 1.0;            // type and parameters
            for (int k = 1; k < f.length; k++) if (f[k].trim().startsWith("q=")) q = Double.parseDouble(f[k].trim().substring(2)); // the quality value
            if (q > 0) list.add(new MT(f[0].trim().toLowerCase(Locale.ROOT), q, i)); // q=0 means "not acceptable"
        }                                                                       // end ranges
        list.sort(Comparator.comparingDouble((MT m) -> -m.q()).thenComparingInt(MT::pos)); // higher q first, then the client's order
        return list.stream().map(MT::type).toList();                            // types only
    }                                                                           // end accepted

    static boolean fits(String range, String type) { return range.equals("*/*") || range.equals(type) || (range.endsWith("/*") && type.startsWith(range.substring(0, range.length() - 1))); } // wildcard matching

    static String respond(Object returned, String accept) {                     // the return-value handler
        int status = 200; Map<String, String> headers = new TreeMap<>(); Object body = returned; // defaults
        if (returned instanceof ResponseEntity re) { status = re.status(); headers.putAll(re.headers()); body = re.body(); } // unwrap
        if (body == null) return status + " " + headers + " (no body)";         // nothing to convert
        List<String> canWrite = body instanceof String ? List.of("text/plain", "application/json") : List.of("application/json"); // converters in order: String first, then JSON
        for (String range : accepted(accept))                                   // the client's preferences, best first
            for (String type : canWrite)                                        // our converters, in order
                if (fits(range, type)) {                                        // a match
                    headers.put("Content-Type", type);                          // what we're sending
                    String text = type.equals("text/plain") ? (String) body : json(body); // write
                    return status + " " + headers + " " + text;                 // the response
                }                                                               // end match
        return "406 Not Acceptable (can write " + canWrite + ")";               // nothing the client accepts
    }                                                                           // end respond

    public static void main(String[] args) {                                    // entry point
        OrderDto o = new OrderDto(42, "Asha \"A\" Rao", List.of("shoes", "socks"), Status.PAID, null); // a record with a quote, a list, an enum, a null
        System.out.println(respond(o, "application/json"));                     // JSON
        System.out.println(respond(o, null));                                   // no Accept: anything
        System.out.println(respond("pong", "*/*"));                             // a String: text/plain wins
        System.out.println(respond("pong", "application/json"));                // a String as JSON when asked
        System.out.println(respond(o, "text/html, application/*;q=0.5"));       // wildcard with lower quality
        System.out.println(respond(o, "text/csv"));                             // nothing fits
        System.out.println(respond(new ResponseEntity(201, Map.of("Location", "/orders/42"), o), "application/json")); // 201 + Location
        System.out.println(respond(new ResponseEntity(204, Map.of(), null), "*/*")); // no content
        System.out.println(respond(Map.of("count", 3), "application/xml, application/json;q=0.9")); // no XML converter here: the second choice
    }                                                                           // end main
}                                                                               // end class
```

```text
200 {Content-Type=application/json} {"id":42,"customer":"Asha \"A\" Rao","items":["shoes","socks"],"status":"PAID","discount":null}
200 {Content-Type=application/json} {"id":42,"customer":"Asha \"A\" Rao","items":["shoes","socks"],"status":"PAID","discount":null}
200 {Content-Type=text/plain} pong
200 {Content-Type=application/json} "pong"
200 {Content-Type=application/json} {"id":42,"customer":"Asha \"A\" Rao","items":["shoes","socks"],"status":"PAID","discount":null}
406 Not Acceptable (can write [application/json])
201 {Content-Type=application/json, Location=/orders/42} {"id":42,"customer":"Asha \"A\" Rao","items":["shoes","socks"],"status":"PAID","discount":null}
204 {} (no body)
200 {Content-Type=application/json} {"count":3}
```

The request side works the same way in reverse: for `@RequestBody`, Spring picks a converter that can **read** the request's `Content-Type` into the parameter's type. A body sent as `text/plain` to a method expecting JSON gets **415 Unsupported Media Type**; malformed JSON gets **400**. Spring Boot 4 uses Jackson 3 for this (Day 9), and Jackson 3 sorts properties alphabetically and writes dates as ISO-8601 strings by default, so a JSON-comparing test can change after an upgrade.

## 8. Validation: `@Valid` and field errors
> **In one line:** after the body is converted, `@Valid` runs the constraint annotations on its fields and, if any fail, the method isn't called: the client gets 400 with every failing field listed.
>
> **Picture:** a passport office clerk who checks every box of the form before accepting it, and hands back a list of all the mistakes at once.

```java
// not run: Spring isn't installed
record CreateOrder(@NotBlank String customer, @Min(1) @Max(100) int quantity, @Email String email) { } // constraints on the fields
@PostMapping("/orders") OrderDto create(@Valid @RequestBody CreateOrder body) { } // invalid -> MethodArgumentNotValidException -> 400
```

The checks come from Jakarta Bean Validation (Hibernate Validator in Boot, added with `spring-boot-starter-validation`). Our version reads our own annotations from the record's components and collects **all** violations, sorted by field, as Day 7's validator did:

```java
import java.lang.annotation.*;                                                  // our constraint annotations
import java.lang.reflect.RecordComponent;                                       // fields of a record
import java.util.*;                                                             // lists

public class Validation {                                                       // @Valid on a request body, simplified
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface NotBlank { } // not null, not only spaces
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Min { long value(); } // number >= value
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Max { long value(); } // number <= value
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Email { } // a very rough email check

    record CreateOrder(@NotBlank String customer, @Min(1) @Max(100) int quantity, @Email String email) { } // the request body

    static List<String> validate(Record r) throws ReflectiveOperationException { // every violation, sorted by field
        List<String> errors = new ArrayList<>();                                // field: message
        for (RecordComponent c : r.getClass().getRecordComponents()) {          // each field
            Object v = c.getAccessor().invoke(r); String f = c.getName();       // its value
            if (c.isAnnotationPresent(NotBlank.class) && (v == null || v.toString().isBlank())) errors.add(f + ": must not be blank"); // Bean Validation's messages
            if (c.isAnnotationPresent(Min.class) && v instanceof Number n && n.longValue() < c.getAnnotation(Min.class).value()) errors.add(f + ": must be greater than or equal to " + c.getAnnotation(Min.class).value()); // too small
            if (c.isAnnotationPresent(Max.class) && v instanceof Number n && n.longValue() > c.getAnnotation(Max.class).value()) errors.add(f + ": must be less than or equal to " + c.getAnnotation(Max.class).value()); // too big
            if (c.isAnnotationPresent(Email.class) && v != null && !v.toString().matches("[^@\\s]+@[^@\\s]+")) errors.add(f + ": must be a well-formed email address"); // null is allowed: combine with @NotBlank if required
        }                                                                       // end fields
        Collections.sort(errors); return errors;                                // stable order for clients and tests
    }                                                                           // end validate

    static String handle(CreateOrder body) throws ReflectiveOperationException { // what the adapter does before calling the method
        List<String> errors = validate(body);                                   // run the constraints
        if (!errors.isEmpty()) return "400 {\"title\":\"Bad Request\",\"errors\":" + errors + "}"; // the method is never called
        return "201 created order for " + body.customer() + " x" + body.quantity(); // the method ran
    }                                                                           // end handle

    public static void main(String[] args) throws Exception {                   // entry point
        System.out.println(handle(new CreateOrder("Asha", 2, "asha@example.in"))); // valid
        System.out.println(handle(new CreateOrder("  ", 0, "not-an-email")));   // three problems at once
        System.out.println(handle(new CreateOrder(null, 101, null)));           // null customer; null email is allowed
    }                                                                           // end main
}                                                                               // end class
```

```text
201 created order for Asha x2
400 {"title":"Bad Request","errors":[customer: must not be blank, email: must be a well-formed email address, quantity: must be greater than or equal to 1]}
400 {"title":"Bad Request","errors":[customer: must not be blank, quantity: must be less than or equal to 100]}
```

Two more rules from real Spring:
- Without `@Valid` (or `@Validated`) on the parameter, the constraints are **not checked at all**. It's an easy annotation to forget, so write one test that sends an invalid body.
- Since Spring Framework 6.1, constraints directly on simple parameters (`@RequestParam @Min(1) int page`) are checked too ("method validation"); failures raise `HandlerMethodValidationException`, also answered with 400.

## 9. Exception handling: from an exception to a response
> **In one line:** when anything after handler mapping throws, Spring looks for an `@ExceptionHandler` method, first in the same controller and then in `@ControllerAdvice` classes, choosing the handler whose declared exception type is closest to the thrown one; failing that, `@ResponseStatus` or built-in rules decide, and the last resort is a generic 500.
>
> **Picture:** a complaints procedure: the department that caused the problem handles it if it can, otherwise the head office does, and the most specific procedure in the binder wins over the general one.

```java
// not run: Spring isn't installed
@RestControllerAdvice class ApiErrors {                                         // applies to every controller
    @ExceptionHandler(NotFoundException.class) ProblemDetail notFound(NotFoundException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage()); } // 404
    @ExceptionHandler(ShopException.class) ProblemDetail shop(ShopException e) { return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage()); } // 422 for other business errors
}                                                                               // end class
```

The program implements the lookup order with an exception hierarchy where distance matters:

```java
import java.util.*;                                                             // lists, maps
import java.util.function.Function;                                             // handler bodies

public class ExceptionResolution {                                              // HandlerExceptionResolver, simplified
    static class ShopException extends RuntimeException { ShopException(String m) { super(m); } } // our base business exception
    static class NotFoundException extends ShopException { NotFoundException(String m) { super(m); } } // something doesn't exist
    static class OrderNotFoundException extends NotFoundException { OrderNotFoundException(long id) { super("order " + id + " not found"); } } // a specific one
    static class OutOfStockException extends ShopException { OutOfStockException(String m) { super(m); } } // another business error
    static class ResponseStatusException extends RuntimeException { final int status; ResponseStatusException(int s, String m) { super(m); status = s; } } // carries its own status

    record Handler(String where, Class<? extends Throwable> type, Function<Throwable, String> body) { } // an @ExceptionHandler method

    static int distance(Class<?> thrown, Class<?> declared) {                   // superclass steps from thrown to declared, or -1
        int d = 0; for (Class<?> c = thrown; c != null; c = c.getSuperclass(), d++) if (c == declared) return d; // walk up
        return -1;                                                              // not a match
    }                                                                           // end distance

    static String resolve(Throwable ex, List<Handler> controller, List<List<Handler>> advices) { // the lookup order
        for (List<Handler> group : concat(List.of(controller), advices)) {      // 1. the controller's own handlers, 2. each advice in order
            Handler best = null; int bestD = Integer.MAX_VALUE;                 // the closest within this group
            for (Handler h : group) { int d = distance(ex.getClass(), h.type()); if (d >= 0 && d < bestD) { best = h; bestD = d; } } // smallest distance wins
            if (best != null) return best.where() + "@" + best.type().getSimpleName() + " (distance " + bestD + ") -> " + best.body().apply(ex); // found
        }                                                                       // end groups
        if (ex instanceof ResponseStatusException r) return "ResponseStatusException -> " + r.status + " " + r.getMessage(); // 3. an exception carrying its status
        return "default -> 500 {\"title\":\"Internal Server Error\"} (details only in the log: " + ex.getClass().getSimpleName() + ")"; // 4. the safety net
    }                                                                           // end resolve
    static <T> List<T> concat(List<T> a, List<T> b) { List<T> r = new ArrayList<>(a); r.addAll(b); return r; } // join two lists

    public static void main(String[] args) {                                    // entry point
        List<Handler> controller = List.of(new Handler("OrderController", IllegalArgumentException.class, e -> "400 " + e.getMessage())); // local to one controller
        List<Handler> apiErrors = List.of(new Handler("ApiErrors", ShopException.class, e -> "422 " + e.getMessage()),   // general business errors
                                          new Handler("ApiErrors", NotFoundException.class, e -> "404 " + e.getMessage())); // more specific
        List<Handler> fallback = List.of(new Handler("FallbackAdvice", RuntimeException.class, e -> "500 generic")); // a later, catch-all advice
        for (Throwable ex : List.of(new OrderNotFoundException(42), new OutOfStockException("only 1 left"), new IllegalArgumentException("bad sort field"), new ResponseStatusException(409, "version changed"), new NullPointerException())) // five failures
            System.out.printf("%-26s => %s%n", ex.getClass().getSimpleName(), resolve(ex, controller, List.of(apiErrors, fallback))); // with both advices
        System.out.println("without FallbackAdvice:");                         // the catch-all hides everything below it
        for (Throwable ex : List.of(new ResponseStatusException(409, "version changed"), new NullPointerException())) System.out.printf("%-26s => %s%n", ex.getClass().getSimpleName(), resolve(ex, controller, List.of(apiErrors))); // only ApiErrors
    }                                                                           // end main
}                                                                               // end class
```

```text
OrderNotFoundException     => ApiErrors@NotFoundException (distance 1) -> 404 order 42 not found
OutOfStockException        => ApiErrors@ShopException (distance 1) -> 422 only 1 left
IllegalArgumentException   => OrderController@IllegalArgumentException (distance 0) -> 400 bad sort field
ResponseStatusException    => FallbackAdvice@RuntimeException (distance 1) -> 500 generic
NullPointerException       => FallbackAdvice@RuntimeException (distance 1) -> 500 generic
without FallbackAdvice:
ResponseStatusException    => ResponseStatusException -> 409 version changed
NullPointerException       => default -> 500 {"title":"Internal Server Error"} (details only in the log: NullPointerException)
```

**Dry run 3: `OrderNotFoundException(42)` with the controller handler, `ApiErrors`, then `FallbackAdvice`**

| Group | Handler type | Distance from `OrderNotFoundException` | Result |
|---|---|---|---|
| `OrderController` | `IllegalArgumentException` | not a superclass: −1 | no match in this group |
| `ApiErrors` | `ShopException` | Order… → NotFound… → Shop… = 2 | candidate |
| `ApiErrors` | `NotFoundException` | Order… → NotFound… = 1 | **closest: chosen, 404** |
| `FallbackAdvice` | `RuntimeException` | 3, but never consulted: `ApiErrors` already answered | |

What the output teaches:
- Within one class the **closest type** wins, not the first one written.
- Across advice classes, the **first advice with any match** wins, even if a later one is closer, so a catch-all `RuntimeException` handler in an early advice swallows everything. That's why the catch-all advice turned `ResponseStatusException(409)` into a generic 500. In Spring, order advices with `@Order`; a handler for `Exception` belongs in the last one.
- Spring also tries the exception's **cause** if nothing matches the exception itself.
- Never send stack traces or exception class names to clients; log them with a request id and return a problem+json body.

## 10. Filters vs interceptors
> **In one line:** filters wrap the whole servlet and see every request, even ones Spring rejects; interceptors run inside the DispatcherServlet around a chosen handler, can stop a request in `preHandle`, and their `afterCompletion` runs in reverse order even when the handler throws.
>
> **Picture:** airport security at the building entrance (filters: everyone, before anything else) vs gate checks for one flight (interceptors: only passengers for that gate, in a set order).

| | `Filter` (servlet API) | `HandlerInterceptor` (Spring MVC) |
|---|---|---|
| Runs | Around the servlet, for every request (even 404s) | Inside the DispatcherServlet, after a handler is found |
| Knows the handler? | No | Yes (`Object handler`: the controller method) |
| Typical use | Security, CORS, request logging, compression, request ids | Authorisation per route, timing per handler, locale |
| Can stop the request | By not calling `chain.doFilter` | By returning `false` from `preHandle` |
| Order of the "after" part | Code after `chain.doFilter`, reverse order (it's a call stack) | `postHandle` in reverse (only on success), `afterCompletion` in reverse (always, for those whose `preHandle` returned `true`; it receives the exception only if no exception handler resolved it) |

The program runs one filter and three interceptors for four requests and prints the exact order of calls:

```java
import java.util.*;                                                             // lists

public class InterceptorChain {                                                 // HandlerExecutionChain, simplified
    interface Interceptor { default boolean preHandle(String path) { return true; } default void postHandle() { } default void afterCompletion(Exception ex) { } } // the three hooks
    static final List<String> log = new ArrayList<>();                          // what happened, in order

    static Interceptor named(String name, String blockPrefix) {                 // an interceptor that logs, and may block a path
        return new Interceptor() {                                              // anonymous implementation
            public boolean preHandle(String path) { boolean ok = blockPrefix == null || !path.startsWith(blockPrefix); log.add(name + ".pre" + (ok ? "" : "=false")); return ok; } // may stop the chain
            public void postHandle() { log.add(name + ".post"); }               // only after success
            public void afterCompletion(Exception ex) { log.add(name + ".after" + (ex == null ? "" : "(" + ex.getMessage() + ")")); } // always, if pre returned true
        };                                                                      // end anonymous class
    }                                                                           // end named

    static void dispatch(String path, List<Interceptor> chain) {                // DispatcherServlet.doDispatch, simplified
        int passed = -1; RuntimeException unhandled = null;                     // how many preHandle calls returned true; an exception nobody handled
        try {                                                                   // the guarded part
            for (int i = 0; i < chain.size(); i++) { if (!chain.get(i).preHandle(path)) return; passed = i; } // in order; stop on false
            log.add("handler " + path);                                         // the controller method
            if (path.contains("boom")) throw new IllegalStateException("boom"); // a failure an @ExceptionHandler knows
            if (path.contains("crash")) throw new UnsupportedOperationException("crash"); // a failure nobody handles
            for (int i = chain.size() - 1; i >= 0; i--) chain.get(i).postHandle(); // reverse order, success only
        } catch (IllegalStateException e) { log.add("exception resolver -> 500 problem+json"); } // handled: afterCompletion will get null
        catch (RuntimeException e) { unhandled = e; }                           // not handled: afterCompletion gets it, then it propagates
        finally { for (int i = passed; i >= 0; i--) chain.get(i).afterCompletion(unhandled); } // reverse, only those that passed, always
        if (unhandled != null) throw unhandled;                                 // out to the filters and the container
    }                                                                           // end dispatch

    static void filter(String path, List<Interceptor> chain) {                  // a servlet filter around everything
        log.add("filter.before");                                               // before the servlet
        try { dispatch(path, chain); }                                          // the servlet
        catch (RuntimeException e) { log.add("container error page -> 500"); }  // Tomcat (in Boot: the /error endpoint) answers
        finally { log.add("filter.after"); }                                    // after, whatever happened
    }                                                                           // end filter

    public static void main(String[] args) {                                    // entry point
        List<Interceptor> chain = List.of(named("A", null), named("B", "/admin"), named("C", null)); // B blocks /admin
        for (String path : List.of("/orders", "/admin/users", "/orders/boom", "/orders/crash")) { log.clear(); filter(path, chain); System.out.println(path + ": " + String.join(" > ", log)); } // four requests
    }                                                                           // end main
}                                                                               // end class
```

```text
/orders: filter.before > A.pre > B.pre > C.pre > handler /orders > C.post > B.post > A.post > C.after > B.after > A.after > filter.after
/admin/users: filter.before > A.pre > B.pre=false > A.after > filter.after
/orders/boom: filter.before > A.pre > B.pre > C.pre > handler /orders/boom > exception resolver -> 500 problem+json > C.after > B.after > A.after > filter.after
/orders/crash: filter.before > A.pre > B.pre > C.pre > handler /orders/crash > C.after(crash) > B.after(crash) > A.after(crash) > container error page -> 500 > filter.after
```

Reading the four lines:
- `/admin/users`: `B.pre` returned `false`, so `C` and the handler never ran, and only `A` (which had passed) got `afterCompletion`.
- `/orders/boom`: `postHandle` was skipped because the handler threw. An exception handler turned the failure into a response, so `afterCompletion` ran with **no** exception. That's what `DispatcherServlet` does: once an exception has been resolved, it counts as a normal response.
- `/orders/crash`: nothing handled the exception, so every `afterCompletion` received it, and it travelled on out through the filter to the container's error handling.
- In every case `afterCompletion` ran for each interceptor that had passed, so it's where you stop timers and clean up thread-local data, and `postHandle` isn't. Don't rely on its exception argument to detect failures; check the response status instead.

## 11. How it works inside: a whole DispatcherServlet in one program, over real HTTP
> **In one line:** a route table built from annotations, argument resolvers, a JSON reader and writer, validation and exception handlers, all behind one `dispatch(request)` method, which a tiny HTTP adapter calls for every request.
>
> **Picture:** the hospital again, now with every desk staffed: reception (the HTTP adapter) hands each patient's file to the coordinator (`dispatch`), who runs the same checklist every time.

This program puts sections 5 to 9 together. The `Dispatcher` knows nothing about HTTP sockets; a 20-line adapter turns each `HttpExchange` into a `Request` and the `Response` back into bytes, which is the same split as Tomcat (container) and `DispatcherServlet` (framework). The server binds to **127.0.0.1 on a port chosen by the OS**, uses virtual threads, turns off Nagle's algorithm (Day 7's 40 ms stall), and is **stopped in `finally`**. The last request is sent to `dispatch` directly, without HTTP, which is the idea behind `MockMvc` (section 13).

```java
import com.sun.net.httpserver.HttpServer;                                       // the JDK's HTTP server
import java.lang.annotation.*;                                                  // our annotations
import java.lang.reflect.*;                                                     // routes, parameters, records
import java.net.*;                                                              // addresses, URIs
import java.net.http.*;                                                         // the client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.*;                                                             // collections
import java.util.concurrent.*;                                                  // executors, concurrent maps
import java.util.concurrent.atomic.AtomicLong;                                  // ids
import static java.lang.annotation.ElementType.*;                               // TYPE, METHOD, PARAMETER, RECORD_COMPONENT
import static java.lang.annotation.RetentionPolicy.RUNTIME;                     // visible to reflection

public class MiniMvc {                                                          // a tiny Spring MVC
    @Retention(RUNTIME) @Target(TYPE) @interface RequestMapping { String value(); }                // class prefix
    @Retention(RUNTIME) @Target(METHOD) @interface Get { String value() default ""; }              // @GetMapping
    @Retention(RUNTIME) @Target(METHOD) @interface Post { String value() default ""; }             // @PostMapping
    @Retention(RUNTIME) @Target(METHOD) @interface Delete { String value() default ""; }           // @DeleteMapping
    @Retention(RUNTIME) @Target(PARAMETER) @interface PathVariable { String value(); }             // from the path
    @Retention(RUNTIME) @Target(PARAMETER) @interface RequestParam { String value(); String defaultValue(); } // from the query (always with a default here)
    @Retention(RUNTIME) @Target(PARAMETER) @interface RequestBody { }                              // from the JSON body
    @Retention(RUNTIME) @Target(PARAMETER) @interface Valid { }                                    // validate after binding
    @Retention(RUNTIME) @Target(RECORD_COMPONENT) @interface NotBlank { }                          // constraint
    @Retention(RUNTIME) @Target(RECORD_COMPONENT) @interface Min { long value(); }                 // constraint
    @Retention(RUNTIME) @Target(METHOD) @interface ExceptionHandler { Class<? extends Throwable> value(); } // in an advice class

    record Request(String method, String path, Map<String, String> query, Map<String, String> headers, String body) { } // what the container hands over
    record Response(int status, Map<String, String> headers, String body) { }   // what goes back
    record ResponseEntity(int status, Map<String, String> headers, Object body) { } // a controller's explicit response
    static class HttpError extends RuntimeException {                           // a failure that already knows its status
        final int status; final Map<String, String> headers;                    // status and extra headers
        HttpError(int status, String detail, Map<String, String> headers) { super(detail); this.status = status; this.headers = headers; } // full form
        HttpError(int status, String detail) { this(status, detail, Map.of()); } // without headers
    }                                                                           // end class
    static final Map<Integer, String> TITLES = Map.of(400, "Bad Request", 404, "Not Found", 405, "Method Not Allowed", 415, "Unsupported Media Type", 500, "Internal Server Error"); // problem titles

    static String json(Object v) {                                              // section 7's writer
        if (v == null) return "null";                                           // null
        if (v instanceof String s) return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; // strings (no control characters in this demo)
        if (v instanceof Number || v instanceof Boolean) return v.toString();   // as they are
        if (v instanceof Collection<?> c) { StringJoiner j = new StringJoiner(",", "[", "]"); c.forEach(o -> j.add(json(o))); return j.toString(); } // arrays
        if (v instanceof Map<?, ?> m) { StringJoiner j = new StringJoiner(",", "{", "}"); m.forEach((k, x) -> j.add(json(k.toString()) + ":" + json(x))); return j.toString(); } // objects
        StringJoiner j = new StringJoiner(",", "{", "}");                       // a record
        for (RecordComponent c : v.getClass().getRecordComponents()) { try { j.add(json(c.getName()) + ":" + json(c.getAccessor().invoke(v))); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } } // its fields
        return j.toString();                                                    // done
    }                                                                           // end json

    static Map<String, Object> parseFlatJson(String s) {                        // a strict reader for flat objects: strings, integers, booleans, null
        Map<String, Object> m = new LinkedHashMap<>(); int[] i = {0};           // result and cursor
        Runnable ws = () -> { while (i[0] < s.length() && " \t\r\n".indexOf(s.charAt(i[0])) >= 0) i[0]++; }; // skip whitespace
        ws.run(); expect(s, i, '{'); ws.run();                                  // the opening brace
        if (i[0] < s.length() && s.charAt(i[0]) == '}') i[0]++;                 // an empty object
        else while (true) {                                                     // members
            ws.run(); String key = (String) value(s, i); ws.run(); expect(s, i, ':'); ws.run(); // "key":
            if (m.put(key, value(s, i)) != null) throw new HttpError(400, "JSON parse error: duplicate key '" + key + "'"); // Day 7's rule
            ws.run(); if (i[0] < s.length() && s.charAt(i[0]) == ',') { i[0]++; continue; } // another member
            expect(s, i, '}'); break;                                           // the end
        }                                                                       // end members
        ws.run(); if (i[0] != s.length()) throw new HttpError(400, "JSON parse error at position " + i[0]); // nothing may follow
        return m;                                                               // done
    }                                                                           // end parseFlatJson
    static void expect(String s, int[] i, char c) { if (i[0] >= s.length() || s.charAt(i[0]) != c) throw new HttpError(400, "JSON parse error at position " + i[0]); i[0]++; } // one required character
    static Object value(String s, int[] i) {                                    // one value
        if (i[0] >= s.length()) throw new HttpError(400, "JSON parse error at position " + i[0]); // unexpected end
        char c = s.charAt(i[0]);                                                // decides the kind
        if (c == '"') { StringBuilder b = new StringBuilder(); i[0]++; while (i[0] < s.length() && s.charAt(i[0]) != '"') { if (s.charAt(i[0]) == '\\') i[0]++; if (i[0] < s.length()) b.append(s.charAt(i[0]++)); } expect(s, i, '"'); return b.toString(); } // a string (simple escapes)
        for (String lit : List.of("true", "false", "null")) if (s.startsWith(lit, i[0])) { i[0] += lit.length(); return lit.equals("null") ? null : Boolean.valueOf(lit); } // literals
        int start = i[0]; if (c == '-') i[0]++; while (i[0] < s.length() && Character.isDigit(s.charAt(i[0]))) i[0]++; // an integer
        if (i[0] == start || s.substring(start, i[0]).equals("-")) throw new HttpError(400, "JSON parse error at position " + start); // not a value
        return Long.parseLong(s.substring(start, i[0]));                        // as a long
    }                                                                           // end value

    static class Dispatcher {                                                   // the front controller
        record Route(String verb, String[] pattern, Object controller, Method method) { } // one handler
        final List<Route> routes = new ArrayList<>(); final List<Object> advices; // the table; exception advice objects
        Dispatcher(List<Object> controllers, List<Object> advices) {            // "startup": scan the controllers
            this.advices = advices;                                             // keep the advices
            for (Object c : controllers) {                                      // each controller bean
                String prefix = c.getClass().isAnnotationPresent(RequestMapping.class) ? c.getClass().getAnnotation(RequestMapping.class).value() : ""; // its prefix
                for (Method m : c.getClass().getDeclaredMethods()) {            // each method
                    String verb = m.isAnnotationPresent(Get.class) ? "GET" : m.isAnnotationPresent(Post.class) ? "POST" : m.isAnnotationPresent(Delete.class) ? "DELETE" : null; // which mapping
                    if (verb == null) continue;                                 // not a handler
                    String sub = switch (verb) { case "GET" -> m.getAnnotation(Get.class).value(); case "POST" -> m.getAnnotation(Post.class).value(); default -> m.getAnnotation(Delete.class).value(); }; // its path
                    m.setAccessible(true); routes.add(new Route(verb, (prefix + sub).split("/", -1), c, m)); // register
                }                                                               // end methods
            }                                                                   // end controllers
        }                                                                       // end constructor
        static Map<String, String> match(String[] p, String path) {             // section 5's matcher
            String[] s = path.split("/", -1); if (p.length != s.length) return null; Map<String, String> v = new HashMap<>(); // same depth
            for (int k = 0; k < p.length; k++) { if (p[k].startsWith("{") && !s[k].isEmpty()) v.put(p[k].substring(1, p[k].length() - 1), s[k]); else if (!p[k].equals(s[k])) return null; } // capture or compare
            return v;                                                           // matched
        }                                                                       // end match
        Response dispatch(Request r) {                                          // DispatcherServlet.doDispatch
            try {                                                               // every failure goes to handle()
                List<Route> byPath = routes.stream().filter(x -> match(x.pattern(), r.path()) != null).toList(); // mapping, step 1
                if (byPath.isEmpty()) throw new HttpError(404, "No handler for " + r.method() + " " + r.path()); // 404
                Route route = byPath.stream().filter(x -> x.verb().equals(r.method())).min(Comparator.comparingLong(x -> Arrays.stream(x.pattern()).filter(seg -> seg.startsWith("{")).count())) // step 2, most specific
                    .orElseThrow(() -> new HttpError(405, "Request method '" + r.method() + "' is not supported", Map.of("Allow", String.join(", ", new TreeSet<>(byPath.stream().map(Route::verb).toList()))))); // 405 + Allow
                Map<String, String> vars = match(route.pattern(), r.path());    // path variables
                Parameter[] ps = route.method().getParameters(); Object[] args = new Object[ps.length]; // argument resolution
                for (int k = 0; k < ps.length; k++) args[k] = resolve(ps[k], vars, r); // each parameter
                try { return write(route.method().invoke(route.controller(), args)); } // invoke and convert the result
                catch (InvocationTargetException e) { throw e.getCause(); }     // the controller's own exception
            } catch (Throwable t) { return handle(t); }                         // exception resolution
        }                                                                       // end dispatch
        Object resolve(Parameter p, Map<String, String> vars, Request r) {      // section 6's resolvers
            if (p.isAnnotationPresent(PathVariable.class)) { String raw = vars.get(p.getAnnotation(PathVariable.class).value()); try { return Long.parseLong(raw); } catch (NumberFormatException e) { throw new HttpError(400, "Failed to convert path variable '" + p.getAnnotation(PathVariable.class).value() + "' with value '" + raw + "' to long"); } } // only long ids here
            if (p.isAnnotationPresent(RequestParam.class)) return r.query().getOrDefault(p.getAnnotation(RequestParam.class).value(), p.getAnnotation(RequestParam.class).defaultValue()); // strings only here
            String ct = r.headers().getOrDefault("content-type", "");           // @RequestBody
            if (!ct.toLowerCase(Locale.ROOT).startsWith("application/json")) throw new HttpError(415, "Content-Type '" + ct + "' is not supported"); // no reader for it
            if (r.body().isBlank()) throw new HttpError(400, "Required request body is missing"); // empty body
            Map<String, Object> m = parseFlatJson(r.body()); RecordComponent[] cs = p.getType().getRecordComponents(); Object[] vals = new Object[cs.length]; Class<?>[] types = new Class<?>[cs.length]; // bind to a record
            for (int k = 0; k < cs.length; k++) {                               // each field
                Object v = m.get(cs[k].getName()); types[k] = cs[k].getType();  // the JSON value
                if (types[k] == int.class) { if (v != null && !(v instanceof Long)) throw new HttpError(400, "JSON parse error: '" + cs[k].getName() + "' must be a number"); vals[k] = v == null ? 0 : ((Long) v).intValue(); } // numbers (missing -> 0, as Jackson does)
                else { if (v != null && !(v instanceof String)) throw new HttpError(400, "JSON parse error: '" + cs[k].getName() + "' must be a string"); vals[k] = v; } // strings
            }                                                                   // end fields
            try {                                                               // construct and validate
                Object body = p.getType().getDeclaredConstructor(types).newInstance(vals); // the canonical constructor
                if (p.isAnnotationPresent(Valid.class)) {                       // section 8's validation
                    List<String> errors = new ArrayList<>();                    // all violations
                    for (RecordComponent c : cs) { Object v = c.getAccessor().invoke(body); if (c.isAnnotationPresent(NotBlank.class) && (v == null || v.toString().isBlank())) errors.add(c.getName() + ": must not be blank"); if (c.isAnnotationPresent(Min.class) && ((Number) v).longValue() < c.getAnnotation(Min.class).value()) errors.add(c.getName() + ": must be greater than or equal to " + c.getAnnotation(Min.class).value()); } // check
                    if (!errors.isEmpty()) { Collections.sort(errors); throw new HttpError(400, "Validation failed: " + String.join("; ", errors)); } // 400 with every error
                }                                                               // end validation
                return body;                                                    // the argument
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } // a bug in the demo
        }                                                                       // end resolve
        Response write(Object result) {                                         // return-value handling
            Map<String, String> h = new TreeMap<>(); int status = 200; Object body = result; // defaults
            if (result instanceof ResponseEntity re) { status = re.status(); h.putAll(re.headers()); body = re.body(); } // explicit response
            if (body == null) return new Response(status, h, null);             // no body (204)
            h.putIfAbsent("Content-Type", "application/json");                  // JSON unless set
            return new Response(status, h, json(body));                         // write
        }                                                                       // end write
        Response handle(Throwable t) {                                          // section 9's resolution
            for (Object advice : advices) {                                     // advices in order
                Method best = null; int bestD = Integer.MAX_VALUE;              // the closest handler in this advice
                for (Method m : advice.getClass().getDeclaredMethods()) {       // its methods
                    if (!m.isAnnotationPresent(ExceptionHandler.class)) continue; // not a handler
                    int d = 0; Class<?> c = t.getClass(); while (c != null && c != m.getAnnotation(ExceptionHandler.class).value()) { c = c.getSuperclass(); d++; } // distance
                    if (c != null && d < bestD) { best = m; bestD = d; }        // closer
                }                                                               // end methods
                if (best != null) { try { best.setAccessible(true); return write(best.invoke(advice, t)); } catch (ReflectiveOperationException e) { t = e; } } // use it
            }                                                                   // end advices
            int status = t instanceof HttpError e ? e.status : 500;             // known status, or a bug
            Map<String, String> h = new TreeMap<>(t instanceof HttpError e ? e.headers : Map.of()); h.put("Content-Type", "application/problem+json"); // RFC 9457
            Map<String, Object> problem = new LinkedHashMap<>(); problem.put("title", TITLES.get(status)); problem.put("status", status); // the problem body
            if (status != 500) problem.put("detail", t.getMessage());           // never leak details of a 500
            return new Response(status, h, json(problem));                      // the error response
        }                                                                       // end handle
    }                                                                           // end Dispatcher

    record CreateOrder(@NotBlank String customer, @Min(1) int quantity) { }    // request body
    record OrderDto(long id, String customer, int quantity, String status) { } // response body
    static class OrderNotFound extends RuntimeException { OrderNotFound(long id) { super("Order " + id + " not found"); } } // a business exception

    @RequestMapping("/orders") static class OrderController {                   // a stateless controller (the store is thread-safe)
        private final Map<Long, OrderDto> store = new ConcurrentHashMap<>(); private final AtomicLong ids = new AtomicLong(); // in-memory "repository"
        @Post ResponseEntity create(@Valid @RequestBody CreateOrder body) { OrderDto o = new OrderDto(ids.incrementAndGet(), body.customer(), body.quantity(), "NEW"); store.put(o.id(), o); return new ResponseEntity(201, Map.of("Location", "/orders/" + o.id()), o); } // 201 + Location
        @Get("/{id}") OrderDto get(@PathVariable("id") long id) { OrderDto o = store.get(id); if (o == null) throw new OrderNotFound(id); return o; } // 200 or a business exception
        @Get List<OrderDto> list(@RequestParam(value = "status", defaultValue = "NEW") String status) { return store.values().stream().filter(o -> o.status().equals(status)).sorted(Comparator.comparingLong(OrderDto::id)).toList(); } // filtered, sorted
        @Delete("/{id}") ResponseEntity cancel(@PathVariable("id") long id) { if (store.remove(id) == null) throw new OrderNotFound(id); return new ResponseEntity(204, Map.of(), null); } // 204
        @Get("/{id}/boom") OrderDto boom(@PathVariable("id") long id) { String note = null; return new OrderDto(id, note.trim(), 0, "NEW"); } // a bug: NullPointerException
    }                                                                           // end class
    static class ApiErrors {                                                    // a @RestControllerAdvice
        @ExceptionHandler(OrderNotFound.class) ResponseEntity notFound(OrderNotFound e) { return new ResponseEntity(404, Map.of("Content-Type", "application/problem+json"), problem(404, "Not Found", e.getMessage())); } // 404 problem
        static Map<String, Object> problem(int status, String title, String detail) { Map<String, Object> m = new LinkedHashMap<>(); m.put("title", title); m.put("status", status); m.put("detail", detail); return m; } // ordered fields (Map.of order isn't fixed)
    }                                                                           // end class

    public static void main(String[] args) throws Exception {                   // entry point
        Dispatcher dispatcher = new Dispatcher(List.of(new OrderController()), List.of(new ApiErrors())); // "the application context"
        System.setProperty("sun.net.httpserver.nodelay", "true");               // Day 7: avoid the 40 ms Nagle stall (read at the first server start)
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // 127.0.0.1, any free port
        server.createContext("/", ex -> {                                       // the "servlet container" adapter
            try {                                                               // always close the exchange
                URI u = ex.getRequestURI(); Map<String, String> q = new LinkedHashMap<>(); // the query
                if (u.getRawQuery() != null) for (String kv : u.getRawQuery().split("&")) { String[] p = kv.split("=", 2); q.put(URLDecoder.decode(p[0], StandardCharsets.UTF_8), p.length > 1 ? URLDecoder.decode(p[1], StandardCharsets.UTF_8) : ""); } // decoded pairs
                Map<String, String> h = new HashMap<>(); ex.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(Locale.ROOT), v.get(0))); // headers, lower-case names
                Response r = dispatcher.dispatch(new Request(ex.getRequestMethod(), u.getPath(), q, h, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))); // the framework
                r.headers().forEach((k, v) -> ex.getResponseHeaders().set(k, v)); // copy headers
                byte[] b = r.body() == null ? new byte[0] : r.body().getBytes(StandardCharsets.UTF_8); // the body bytes
                ex.sendResponseHeaders(r.status(), b.length == 0 ? -1 : b.length); // -1 = no body
                if (b.length > 0) ex.getResponseBody().write(b);                // write it
            } finally { ex.close(); }                                           // release the connection
        });                                                                     // end adapter
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());        // one virtual thread per request
        server.start();                                                         // listening
        try {                                                                   // always stop the server
            HttpClient client = HttpClient.newHttpClient(); String base = "http://127.0.0.1:" + server.getAddress().getPort(); // the client
            String[][] calls = {                                                // method, path, content type, body
                {"POST", "/orders", "application/json", "{\"customer\":\"Asha\",\"quantity\":2}"}, {"POST", "/orders", "application/json", "{\"customer\":\"Ravi\",\"quantity\":1}"}, // two orders
                {"GET", "/orders/1", null, null}, {"GET", "/orders?status=NEW", null, null}, {"DELETE", "/orders/2", null, null}, {"GET", "/orders", null, null}, // reads and a delete
                {"GET", "/orders/abc", null, null}, {"GET", "/orders/99", null, null}, {"DELETE", "/orders", null, null}, {"GET", "/nope", null, null}, // 400, 404, 405, 404
                {"POST", "/orders", "text/plain", "Asha,2"}, {"POST", "/orders", "application/json", "{\"customer\":\" \",\"quantity\":0}"}, // 415, validation
                {"POST", "/orders", "application/json", "{\"customer\":\"Asha\",\"quantity\":\"two\"}"}, {"POST", "/orders", "application/json", "{\"customer\":\"Asha\",}"}, {"GET", "/orders/1/boom", null, null}}; // bad types, bad JSON, a bug
            for (String[] c : calls) {                                          // each request
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + c[1])); // the URL
                if (c[2] != null) b.header("Content-Type", c[2]);               // body type
                b.method(c[0], c[3] == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(c[3])); // method and body
                HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString()); // send
                StringBuilder hs = new StringBuilder(); for (String name : List.of("Location", "Allow")) resp.headers().firstValue(name).ifPresent(v -> hs.append(" ").append(name).append("=").append(v)); // the interesting headers
                System.out.printf("%-6s %-18s -> %d%s %s%n", c[0], c[1], resp.statusCode(), hs, resp.body().isEmpty() ? "(no body)" : resp.body()); // one line per request
            }                                                                   // end requests
        } finally { server.stop(0); System.out.println("server stopped"); }     // nothing left running
        Response direct = dispatcher.dispatch(new Request("GET", "/orders/1", Map.of(), Map.of(), "")); // no HTTP at all
        System.out.println("direct dispatch, no server: " + direct.status() + " " + direct.body()); // the MockMvc idea
    }                                                                           // end main
}                                                                               // end class
```

```text
POST   /orders            -> 201 Location=/orders/1 {"id":1,"customer":"Asha","quantity":2,"status":"NEW"}
POST   /orders            -> 201 Location=/orders/2 {"id":2,"customer":"Ravi","quantity":1,"status":"NEW"}
GET    /orders/1          -> 200 {"id":1,"customer":"Asha","quantity":2,"status":"NEW"}
GET    /orders?status=NEW -> 200 [{"id":1,"customer":"Asha","quantity":2,"status":"NEW"},{"id":2,"customer":"Ravi","quantity":1,"status":"NEW"}]
DELETE /orders/2          -> 204 (no body)
GET    /orders            -> 200 [{"id":1,"customer":"Asha","quantity":2,"status":"NEW"}]
GET    /orders/abc        -> 400 {"title":"Bad Request","status":400,"detail":"Failed to convert path variable 'id' with value 'abc' to long"}
GET    /orders/99         -> 404 {"title":"Not Found","status":404,"detail":"Order 99 not found"}
DELETE /orders            -> 405 Allow=GET, POST {"title":"Method Not Allowed","status":405,"detail":"Request method 'DELETE' is not supported"}
GET    /nope              -> 404 {"title":"Not Found","status":404,"detail":"No handler for GET /nope"}
POST   /orders            -> 415 {"title":"Unsupported Media Type","status":415,"detail":"Content-Type 'text/plain' is not supported"}
POST   /orders            -> 400 {"title":"Bad Request","status":400,"detail":"Validation failed: customer: must not be blank; quantity: must be greater than or equal to 1"}
POST   /orders            -> 400 {"title":"Bad Request","status":400,"detail":"JSON parse error: 'quantity' must be a number"}
POST   /orders            -> 400 {"title":"Bad Request","status":400,"detail":"JSON parse error at position 19"}
GET    /orders/1/boom     -> 500 {"title":"Internal Server Error","status":500}
server stopped
direct dispatch, no server: 200 {"id":1,"customer":"Asha","quantity":2,"status":"NEW"}
```

Every status in section 4's table appears above, produced by the step that's responsible for it:
- **201 + Location, 200, 204:** the controller's return values, written by the return-value handler.
- **400:** the argument resolvers (`abc` isn't a `long`, `"two"` isn't a number, the trailing comma isn't JSON) and validation (two field errors in one response). The controller never ran for any of them.
- **404:** twice, for two different reasons: `/nope` matched no route (the mapping), while `/orders/99` matched a route and the advice turned `OrderNotFound` into a 404. Clients see the same status, so the `detail` text matters.
- **405 + Allow** from the mapping, **415** from the body reader.
- **500:** the bug in `boom` (a `NullPointerException`) reached the safety net, and the body says nothing about it.
- After `server stopped`, the same request still worked through `dispatch` directly: the framework doesn't need a socket. That's what makes fast controller tests possible.

## 12. Threads: one controller object, many requests at once
> **In one line:** a controller is a singleton, so every request runs the *same object* on its own thread at the same time; any field that a request writes is shared by every user.
>
> **Picture:** one counter clerk with one notepad serving ten windows at once: if the clerk writes "current customer: Asha" on the notepad, the next window overwrites it before Asha's request is finished.

Tomcat takes each request on a thread from its pool (`server.tomcat.threads.max`, default 200) or, with `spring.threads.virtual.enabled=true` on Java 21 and Boot 3.2 or later, on a new virtual thread. Either way, the `OrderController` bean is created once and shared. The rules:
- Fields hold only **collaborators** (services, repositories, configuration), set in the constructor, ideally `final`.
- Per-request data lives in **local variables and parameters**, which belong to one thread's stack.
- Shared mutable state, if it really is needed (a counter, a cache), goes in thread-safe types (`AtomicLong`, `ConcurrentHashMap`), or better, in a proper component outside the controller.

This program makes the bug happen on purpose: two requests run on two threads, with latches forcing the unlucky order. Then it measures what virtual threads change for blocking work.

```java
import java.util.concurrent.*;                                                  // threads, latches, executors
import java.util.concurrent.atomic.AtomicLong;                                  // a thread-safe counter

public class StatelessControllers {                                             // why controllers keep no request data in fields
    static class BadController {                                                // stores request data in a field
        private String currentCustomer;                                         // shared by every request
        String confirm(String customer, CountDownLatch saved, CountDownLatch goOn) throws InterruptedException { // the handler
            currentCustomer = customer;                                         // "remember who's asking"
            saved.countDown(); goOn.await();                                    // the scheduler pauses this thread here
            return "order confirmed for " + currentCustomer;                    // reads the field later
        }                                                                       // end confirm
    }                                                                           // end class
    static class GoodController {                                               // keeps request data in locals
        private final AtomicLong confirmations = new AtomicLong();              // shared on purpose, and thread-safe
        String confirm(String customer, CountDownLatch saved, CountDownLatch goOn) throws InterruptedException { // the same handler
            String who = customer;                                              // a local: this thread's own copy
            saved.countDown(); goOn.await();                                    // the same pause
            confirmations.incrementAndGet();                                    // safe shared counting
            return "order confirmed for " + who;                                // still correct
        }                                                                       // end confirm
    }                                                                           // end class

    interface Handler { String confirm(String customer, CountDownLatch saved, CountDownLatch goOn) throws InterruptedException; } // either controller

    static void race(String label, Handler h) throws Exception {               // two requests, forced interleaving
        CountDownLatch asha = new CountDownLatch(1), ravi = new CountDownLatch(1), release = new CountDownLatch(1); // "saved" signals and the gate
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {          // two request threads
            Future<String> a = pool.submit(() -> h.confirm("Asha", asha, release)); // request 1
            asha.await();                                                       // request 1 has written its data
            Future<String> b = pool.submit(() -> h.confirm("Ravi", ravi, new CountDownLatch(0))); // request 2 runs straight through
            ravi.await(); b.get();                                              // request 2 is finished
            release.countDown();                                                // now request 1 continues
            System.out.println(label + ": Asha sees \"" + a.get() + "\", Ravi sees \"" + b.get() + "\""); // what each user got
        }                                                                       // the pool is closed here
    }                                                                           // end race

    static long tenths(ExecutorService pool, int requests) throws Exception {  // run blocking "requests"; time in tenths of a second
        long start = System.nanoTime();                                         // start the clock
        try (pool) { for (int i = 0; i < requests; i++) pool.submit(() -> { Thread.sleep(50); return null; }); } // each waits 50 ms, like a database call; close() waits for all
        return (System.nanoTime() - start) / 100_000_000;                       // elapsed tenths of a second
    }                                                                           // end tenths

    public static void main(String[] args) throws Exception {                   // entry point
        race("field  ", new BadController()::confirm);                          // the bug
        race("local  ", new GoodController()::confirm);                         // the fix
        long fixed = tenths(Executors.newFixedThreadPool(200), 10_000);     // a Tomcat-sized platform pool
        long virtual = tenths(Executors.newVirtualThreadPerTaskExecutor(), 10_000); // one virtual thread each
        System.out.println("10,000 requests of 50 ms on 200 platform threads take at least 2.5 s: " + (fixed >= 25)); // 10,000 / 200 * 50 ms
        System.out.println("the same on virtual threads takes under 2 s: " + (virtual < 20)); // all wait at the same time
    }                                                                           // end main
}                                                                               // end class
```

```text
field  : Asha sees "order confirmed for Ravi", Ravi sees "order confirmed for Ravi"
local  : Asha sees "order confirmed for Asha", Ravi sees "order confirmed for Ravi"
10,000 requests of 50 ms on 200 platform threads take at least 2.5 s: true
the same on virtual threads takes under 2 s: true
```

What the numbers mean:
- With a field, Asha was told her order was confirmed for **Ravi**. Nothing crashed and nothing was logged; in production this shows up as "users sometimes see someone else's data". It only happens under concurrent load, so it passes every single-user test.
- 200 platform threads can only *wait* on 200 slow calls at once; the 201st request queues. Virtual threads make waiting cheap, so blocking code scales. They don't make CPU work faster, and they don't add database connections: with a pool of 10 connections (HikariCP's default), the 11th request still waits for one. Day 14 returns to this.
- Virtual threads don't fix shared-field bugs. The race above happens on any kind of thread.

## 13. Testing a controller without starting a server
> **In one line:** because `DispatcherServlet` only needs a request object, tests can push fake requests straight into it (`MockMvc`), which checks routing, conversion, validation, JSON and exception handling in milliseconds without opening a port.
>
> **Picture:** testing the hospital's procedures with role-play patients at the reception desk, rather than waiting for real ambulances.

Section 11 ended with exactly this: after the server stopped, `dispatcher.dispatch(new Request(...))` still produced the full response. Spring's testing tools build on that idea:

| Tool | What starts | Use it for |
|---|---|---|
| A plain unit test (`new OrderController(fakeService)`) | Nothing: just Java | The controller's own logic, if it has any (it shouldn't have much) |
| `@WebMvcTest(OrderController.class)` + `MockMvc` / `MockMvcTester` | Only the MVC layer: controllers, advice, converters, filters; your services are replaced with `@MockitoBean` mocks | URLs, status codes, JSON shape, validation errors, exception handlers, security rules |
| `@SpringBootTest` + `@AutoConfigureMockMvc` | The whole application context, still without a real server | A request through real services and (test) database |
| `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `RestTestClient` / `TestRestTemplate` | Everything, with a real server on a random port | Real HTTP: filters registered with the container, compression, the `/error` page |

```java
// not run: Spring isn't installed. A Spring Boot 4 slice test (spring-boot-webmvc-test).
import org.junit.jupiter.api.Test;                                              // JUnit 5
import org.springframework.beans.factory.annotation.Autowired;                  // field injection is fine in tests
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;           // Boot 4 package (Boot 3: org.springframework.boot.test.autoconfigure.web.servlet)
import org.springframework.http.MediaType;                                      // content types
import org.springframework.test.context.bean.override.mockito.MockitoBean;      // replaces the removed @MockBean
import org.springframework.test.web.servlet.assertj.MockMvcTester;              // AssertJ-style MockMvc (Spring 6.2+)
import static org.assertj.core.api.Assertions.assertThat;                       // assertions
import static org.mockito.BDDMockito.given;                                     // stubbing

@WebMvcTest(OrderController.class)                                              // only the web layer, only this controller
class OrderControllerTest {                                                     // the test class
    @Autowired MockMvcTester mvc;                                               // sends fake requests into the DispatcherServlet
    @MockitoBean OrderService orders;                                           // a Mockito mock registered as a bean

    @Test void returnsOrder() {                                                 // the happy path
        given(orders.find(42)).willReturn(new OrderDto(42, "Asha", 2, "NEW"));  // stub the service
        assertThat(mvc.get().uri("/orders/42"))                                 // GET /orders/42
            .hasStatusOk()                                                      // 200
            .bodyJson().extractingPath("$.customer").isEqualTo("Asha");         // JSON field check
    }                                                                           // end test

    @Test void rejectsInvalidBody() {                                           // validation runs before the controller
        assertThat(mvc.post().uri("/orders").contentType(MediaType.APPLICATION_JSON).content("{\"customer\":\"\",\"quantity\":0}")) // a bad body
            .hasStatus(400);                                                    // MethodArgumentNotValidException -> 400
    }                                                                           // end test
}                                                                               // end class
```

What a `@WebMvcTest` does **not** cover, so you don't over-trust it:
- Your real services and database (they're mocks); a `@Transactional` mistake won't show up here.
- Filters registered directly with the servlet container, the real `/error` page, and anything about the network (timeouts, compression, proxies).
- Regular `@Component` and `@ConfigurationProperties` beans aren't scanned in a slice; if the controller needs one, add `@Import` or `@MockitoBean`, otherwise the context fails to start.

## 14. Spring Boot settings that change the request flow
> **In one line:** most of the behaviour in this note has a switch in `application.properties`; knowing the important ones lets you change limits and error output without code.
>
> **Picture:** the hospital's rule book: opening hours, how many patients wait in the corridor, what the discharge letter may reveal.

```properties
# not run: Spring isn't installed. Defaults are shown unless a line says otherwise.
server.port=8080
# 0 = a random free port (used by tests)
server.address=127.0.0.1
# not the default: by default the server listens on every interface
server.servlet.context-path=/shop
# not the default: every URL now starts with /shop
spring.threads.virtual.enabled=true
# not the default (Java 21+, Boot 3.2+): a virtual thread per request
server.tomcat.threads.max=200
# platform request threads, when virtual threads are off
server.tomcat.max-connections=8192
# open connections Tomcat accepts; more wait in the OS queue
server.tomcat.accept-count=100
# the OS queue length when max-connections is reached
server.max-http-request-header-size=8KB
# bigger headers get 400 (a common surprise with large cookies or tokens)
spring.servlet.multipart.max-file-size=1MB
# per uploaded file
spring.servlet.multipart.max-request-size=10MB
# per multipart request
spring.mvc.problemdetails.enabled=true
# not the default: Spring MVC's own exceptions answer with RFC 9457 problem+json
server.error.include-message=never
# keep exception messages out of /error responses
server.error.include-stacktrace=never
# never send stack traces to clients
server.shutdown=graceful
# the default since Boot 3.4: finish in-flight requests on SIGTERM
spring.lifecycle.timeout-per-shutdown-phase=30s
# how long the graceful phase may take
```

Three behaviours that surprise people:
- **The `/error` endpoint.** When an exception escapes Spring MVC (no handler resolved it), or a filter fails, the servlet container forwards to `/error`, and Boot's `BasicErrorController` writes the JSON (`timestamp`, `status`, `error`, `path`) or the "Whitelabel Error Page" for browsers. Your `@RestControllerAdvice` doesn't apply to exceptions thrown in filters, because filters run before the `DispatcherServlet`.
- **The first request is slower.** The `DispatcherServlet` is created when the first request arrives (`spring.mvc.servlet.load-on-startup=-1`), and the JIT compiler hasn't warmed up. Warm up before taking traffic if the first-request latency matters.
- **Shutdown.** With graceful shutdown, a `SIGTERM` (such as `docker stop` or a Kubernetes rollout) stops new requests and waits up to 30 seconds for running ones. A `SIGKILL` (`kill -9`) skips all of it, including `@PreDestroy` methods and closing the connection pool.

## 15. Common mistakes
> **In one line:** most Spring MVC bugs are a wrong status code, a missing `@Valid`, state in a controller, a handler that never matches, or an error response that leaks internals.
>
> **Picture:** the reception desk that sends patients to the wrong ward, skips the triage form, or reads the patient's file aloud in the waiting room.

| Mistake | What goes wrong | Fix |
|---|---|---|
| Forgetting `@Valid` before `@RequestBody` | Constraint annotations on the DTO are never checked; bad data reaches the database | `@Valid @RequestBody CreateOrder body`; test that a bad body returns 400 |
| Forgetting `@RequestBody` | Spring binds the parameter from query parameters instead; every field is `null` | Add `@RequestBody` (or use `@RestController` + DTO parameters on purpose) |
| An optional primitive parameter: `@RequestParam(required = false) int page` | No value → `IllegalStateException` → 500 | `Integer page`, or `defaultValue = "0"` |
| Returning 200 with `{"error": ...}` | Clients, caches, monitoring and retries all think it worked | Real status codes; problem+json bodies |
| 404 for "wrong method" or 400 for "not found" | Clients can't tell their bug from missing data | 405 is the framework's job; 404 for a missing resource; 400/422 for bad input |
| Exception handler for `Exception` that returns `e.getMessage()` | SQL, class names, file paths sent to users | Log the details with a correlation id; return a generic 500 body |
| Catching exceptions in every controller method | Duplicated, inconsistent error formats | One `@RestControllerAdvice` |
| Request data in controller fields | Users see each other's data under load (section 12) | Locals and parameters only; `final` collaborators |
| Two handler methods with the same mapping | Startup fails: "Ambiguous mapping" | Different paths, methods, `params`, `headers` or `produces` |
| Relying on `/orders/` matching `/orders` | 404 since Spring 6 (trailing-slash matching is off) | One canonical URL; redirect in a filter or proxy if needed |
| Returning JPA entities directly | Lazy-loading exceptions, infinite JSON recursion, leaking internal fields, API tied to the table | DTOs (records) mapped from entities (Day 15) |
| Expecting `@RestControllerAdvice` to handle exceptions from filters | Filters run before the `DispatcherServlet`; the container's `/error` handles them | Handle inside the filter, or let `/error` do it |
| Heavy work in an interceptor's `postHandle` | Skipped on exceptions; and with `@ResponseBody` the response is already written | Use `afterCompletion` for cleanup, `ResponseBodyAdvice` to change bodies |
| Blocking calls with no timeout inside a controller | All request threads stuck waiting; the app stops responding | Timeouts on every client call; virtual threads only help waiting, not hung calls |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check the URL, inputs, outputs, errors, threads and tests of every endpoint before review.
>
> **Picture:** the reception desk's end-of-shift checklist: every patient routed, every form complete, nothing confidential left on the counter.

- [ ] **Mapping:** the path and method are unique; no reliance on trailing slashes; path variables are named the same as in the pattern; the most specific route is the intended one.
- [ ] **Inputs:** every `@RequestBody` DTO has `@Valid`; optional parameters are wrapper types or have defaults; enums and dates have a documented format; required headers are declared.
- [ ] **Outputs:** the status is right (201 + `Location` for creation, 204 for no body, 200 otherwise); DTOs, not entities; `produces` set if the endpoint offers more than JSON.
- [ ] **Errors:** each expected failure maps to a status in one advice; responses are problem+json; no stack traces or exception messages from 500s; unknown exceptions logged once with a correlation id.
- [ ] **Media types:** `Content-Type` other than JSON gets 415; `Accept` that can't be met gets 406; a missing body gets 400.
- [ ] **Threads:** the controller has only `final` collaborator fields; no per-request data in fields; every outgoing call has a timeout.
- [ ] **Filters and interceptors:** in the intended order; cleanup in `afterCompletion` or `finally`; nothing assumes `postHandle` runs.
- [ ] **Limits:** request size, header size, upload size and page sizes are bounded.
- [ ] **Tests:** a `@WebMvcTest` per controller covers the happy path, a 400 (validation), a 404 and a 415/406 case; one full-stack test covers the real wiring.
- [ ] **Shutdown and startup:** graceful shutdown is on; the endpoint works after a restart (no in-memory state that matters).

## 17. Interview questions with answers
> **In one line:** Spring MVC questions check that you can trace a request through the framework and explain where each status code comes from.
>
> **Picture:** being asked to walk the examiner through the hospital, desk by desk.

1. **What is the `DispatcherServlet`?** The front controller of Spring MVC: one servlet that receives every request, asks the `HandlerMapping`s for a handler, runs interceptors, calls the handler through a `HandlerAdapter`, converts the result, and resolves exceptions. Boot registers it at `/`.
2. **Walk through a request in Spring MVC.** Container thread → filter chain → `DispatcherServlet` → `HandlerMapping` (by path, method, `consumes`, `produces`, params, headers) → interceptors' `preHandle` → `HandlerAdapter` resolves arguments (path variables, params, headers, the body via an `HttpMessageConverter`, validation) → controller method → return-value handling (message converter picked by `Accept`) → `postHandle` → `afterCompletion` → filters → response. Exceptions go to the `HandlerExceptionResolver`s.
3. **`@Controller` vs `@RestController`?** `@RestController` = `@Controller` + `@ResponseBody` on every method: the return value is written to the body by a message converter instead of being treated as a view name.
4. **How does Spring choose between `/orders/{id}` and `/orders/new`?** It finds every matching pattern and picks the most specific: fewer URI variables and wildcards win, so the literal `/orders/new` beats `/orders/{id}`.
5. **When do you get 404, 405, 406 and 415?** 404: no pattern matches the path. 405: the path matches but not the method (with an `Allow` header). 415: the request's `Content-Type` isn't consumable. 406: nothing producible matches the `Accept` header.
6. **`@PathVariable` vs `@RequestParam` vs `@RequestBody`?** Path segment (identifies the resource, required); query string or form field (filters, options; can be optional with a default); the whole body, converted by an `HttpMessageConverter` (Jackson for JSON).
7. **What happens when a parameter can't be converted?** For `/orders/abc` with a `long id`: `MethodArgumentTypeMismatchException` → 400. A missing required parameter: `MissingServletRequestParameterException` → 400. Unreadable JSON: `HttpMessageNotReadableException` → 400. Validation failure on `@Valid @RequestBody`: `MethodArgumentNotValidException` → 400.
8. **How does content negotiation work?** Spring takes the `Accept` header's media types ordered by quality and specificity, intersects them with what the handler can produce (its `produces`, and the converters that can write the return type), and picks the best. No overlap → 406.
9. **How does global exception handling work?** `@RestControllerAdvice` classes hold `@ExceptionHandler` methods. Spring first looks in the controller that threw, then in advice beans in `@Order`; within one class, the handler for the closest exception type wins. If none matches, `ResponseStatusExceptionResolver` (for `@ResponseStatus` and `ResponseStatusException`) and `DefaultHandlerExceptionResolver` (Spring's own exceptions) try; otherwise the exception reaches the container, which forwards to `/error`.
10. **What's `ProblemDetail`?** Spring's type for RFC 9457 error bodies (`type`, `title`, `status`, `detail`, `instance`, plus extra properties), sent as `application/problem+json`. `ErrorResponse` exceptions and `ResponseEntityExceptionHandler` produce it; `spring.mvc.problemdetails.enabled=true` turns it on for Spring MVC's own exceptions.
11. **Filter vs interceptor?** A filter is a servlet-container component around the whole servlet; it sees every request (static files, `/error`) and can wrap the request/response. An interceptor is Spring MVC's, runs inside the `DispatcherServlet`, knows the chosen handler, and has `preHandle`/`postHandle`/`afterCompletion`. Security is a filter chain; per-handler checks or timing fit interceptors.
12. **Are controllers thread-safe?** They're singletons called by many threads at once, so they're safe only if they're stateless: `final` collaborators, request data in locals. Spring doesn't synchronise anything for you.
13. **What does `ResponseEntity` give you?** Full control of status, headers and body: `ResponseEntity.created(uri).body(dto)` for 201 + `Location`, `noContent().build()` for 204, `ok().eTag(...)` for caching.
14. **How do you test a controller?** `@WebMvcTest(MyController.class)` with `MockMvc` or `MockMvcTester`, services replaced with `@MockitoBean`; it runs the real `DispatcherServlet` without a server. Full-stack tests use `@SpringBootTest`, optionally with a random port and `RestTestClient`/`TestRestTemplate`.
15. **What changes with virtual threads?** `spring.threads.virtual.enabled=true` runs each request on a virtual thread, so thousands of requests can block on I/O without a big pool. Controllers still must be stateless, connection pools still limit concurrency, and CPU-bound work doesn't speed up.
16. **What's new in Spring Framework 7 / Boot 4 for MVC?** Jackson 3 (`tools.jackson` packages) as the default JSON library, first-class API versioning (`@GetMapping(version = "1.1")` with a configured strategy), `RestTestClient` for tests, and the test annotations moved into modules such as `spring-boot-webmvc-test`.

## 18. Scenario-based questions
> **In one line:** request-flow problems you'll meet in a Spring API, and the first thing to check.
>
> **Picture:** the reception desk's incident book.

1. **A new endpoint always returns 404, though the controller is there.** Check that the controller is scanned (in or below the main class's package, has `@RestController`), the full path (class `@RequestMapping` prefix + method path + `server.servlet.context-path`), and trailing slashes. Start with `--debug` or the `mappings` Actuator endpoint, which lists every route.
2. **`POST /orders` returns 415 from one client but works from Postman.** The client sends `Content-Type: text/plain` (or none, or `application/x-www-form-urlencoded`). Set `application/json`; if form posts must be supported, add a separate handler with `consumes`.
3. **Invalid orders (quantity 0) are being saved.** The DTO has `@Min(1)` but the parameter lacks `@Valid`, or `spring-boot-starter-validation` isn't on the class path (then the constraints are just annotations). Add both, and a test that expects 400.
4. **Clients get 500 with a Hibernate message in the body.** An exception handler for `Exception` returns `e.getMessage()`, or `server.error.include-message=always` is set. Return a generic body, log the details with a request id, and map the expected failures (not found, conflict) to their own statuses.
5. **Under load, some users see other users' order numbers.** A controller or service keeps request data in a field (section 12). Find writes to fields outside constructors; move the data to locals or the request.
6. **After moving to Spring Boot 3, `/api/orders/` returns 404 for the mobile app.** Spring 6 turned trailing-slash matching off. Fix the client, or add a redirect/rewrite filter or proxy rule while clients upgrade; don't keep two URLs for ever.
7. **The API stops responding during a slow third-party outage; CPU is idle.** All request threads are blocked in calls without timeouts. Add connect/read timeouts to every client, a circuit breaker (Day 20), and consider virtual threads, which raise the thread limit but don't remove the need for timeouts.
8. **A `@RestControllerAdvice` doesn't catch the error from the JWT filter.** Filter exceptions happen before the `DispatcherServlet`. Handle them in the security chain (an `AuthenticationEntryPoint`/`AccessDeniedHandler`, Day 16), which writes the 401/403 itself.
9. **A file upload endpoint fails with `MaxUploadSizeExceededException` for 5 MB files.** Boot's default multipart limit is 1 MB per file. Fix: `spring.servlet.multipart.max-file-size=20MB` and `max-request-size=25MB`, and a proxy/ingress limit that is at least as big. Prevent: decide limits explicitly and return a clear 413 from your exception handler.
10. **`GET /orders?date=2026-12-04` fails with 400 "Failed to convert value of type String to LocalDate".** No format is known for the parameter. Fix: `@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date`, or set `spring.mvc.format.date=iso`. Prevent: use ISO-8601 everywhere and test one request per parameter type.
11. **A JSON field `orderID` from a partner is always `null` in your DTO.** Jackson matches names exactly by default, and your field is `orderId`. Fix: `@JsonProperty("orderID")` on the field (or a naming strategy for the whole partner client). Prevent: a test that deserialises a real sample payload; consider failing on unknown properties for partner DTOs so mismatches show up.
12. **An endpoint returns 200 with an empty body instead of 404 when the order doesn't exist.** The controller returns `Optional`/`null` and nothing maps "not found". Fix: throw a `NotFoundException` handled by `@RestControllerAdvice` (or `ResponseStatusException(HttpStatus.NOT_FOUND)`), or return `ResponseEntity.of(optional)`. Prevent: slice tests that check 404 for unknown ids.

## 19. Practice tasks
> **In one line:** the practice set turns today's routing, conversion, negotiation, error-handling and ordering rules into ten verified Java exercises; the extensions grow section 11's dispatcher.
>
> **Picture:** reception trainees practising each desk procedure with paper cases before their first real shift.

The [Day 10 practice set](day-10-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on 500 random inputs.

Extensions you can run with only the JDK:
1. Add `consumes`/`produces` to section 11's mappings and make route selection consider them (415/406 come from mapping, not from the reader).
2. Add a `HandlerInterceptor` list to section 11's `Dispatcher` with section 10's ordering rules, and an interceptor that adds an `X-Response-Time` header.
3. Add `@RequestHeader` and `@ResponseStatus` support; make `create` return a plain DTO with `@ResponseStatus(201)`.
4. Add API versioning: read an `API-Version` header and pick between two handlers for the same path.

## 20. Quick revision
> **In one line:** one servlet routes each request by path and method, builds the arguments, calls your method, writes the result with a converter chosen by `Accept`, and turns exceptions into statuses through advices.
>
> **Picture:** the one-page card you read on the bus before the interview.

- **Flow:** filters → `DispatcherServlet` → mapping → `preHandle` → arguments (+ validation) → controller → return value → `postHandle` → `afterCompletion` → filters.
- **Mapping:** most specific pattern wins (literals beat `{vars}`); no path → 404; path but no method → 405 + `Allow`; trailing slash doesn't match since Spring 6.
- **Arguments:** `@PathVariable`, `@RequestParam` (optional → wrapper or default), `@RequestHeader`, `@RequestBody` (JSON via Jackson); conversion failure → 400; `@Valid` failure → 400.
- **Responses:** return a DTO (200) or `ResponseEntity` (201 + `Location`, 204); converter chosen by `Accept` and `produces`; nothing fits → 406; unreadable `Content-Type` → 415.
- **Errors:** controller's `@ExceptionHandler` → advices in order (closest type within one) → `@ResponseStatus`/`ResponseStatusException` → Spring's defaults → `/error`; problem+json; never leak 500 details.
- **Interceptors:** `preHandle` in order (false stops); `postHandle` reverse, success only; `afterCompletion` reverse, always, for those that passed.
- **Threads:** one controller instance for all requests; stateless; virtual threads help waiting, not shared state or connection limits.
- **Tests:** `@WebMvcTest` + `MockMvcTester` + `@MockitoBean` for the web layer; `@SpringBootTest` for the whole app.

---

**Next:** [Day 10 practice problems](day-10-practice-problems.md), then [Day 11: Spring Boot project anatomy and configuration](day-11-spring-boot-config.md).

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 10's defaults matched the Spring Boot and Spring Framework references (graceful shutdown already marked as the default since Boot 3.4); the audit adds dispatcher corners and a model of where a burst of connections waits inside Tomcat.
>
> **Picture:** a restaurant with 200 cooks, a dining hall for 8,192 guests and a pavement where 100 more may stand; everyone after that is turned away at the gate.

**More corners:**
- **Exception resolvers run in order:** `ExceptionHandlerExceptionResolver` (`@ExceptionHandler`, including `@ControllerAdvice`), then `ResponseStatusExceptionResolver` (`@ResponseStatus`, `ResponseStatusException`), then `DefaultHandlerExceptionResolver` (Spring's own exceptions → 400/405/415...). The first one that handles it wins.
- **Interceptors vs filters:** a servlet `Filter` wraps the whole `DispatcherServlet` (it sees requests that never reach a controller, such as 404s for static paths); a `HandlerInterceptor` runs inside it and knows which handler was chosen. `postHandle` is skipped when the handler throws; `afterCompletion` always runs.
- **Path matching:** `PathPatternParser` is the default since Spring Boot 2.6; `**` is allowed only at the end of a pattern, and trailing-slash matching is off since Spring Framework 6 (`/orders/` doesn't match `/orders`).
- **Suffix pattern matching** (`/orders.json`) and path-extension content negotiation are gone in Spring Framework 6; use the `Accept` header.
- **Return types:** `ResponseEntity<T>` sets status and headers; `void` with `@ResponseStatus(NO_CONTENT)` gives an empty 204; returning `null` from a `@RestController` method writes an empty 200 body.
- **Async return types** (`CompletableFuture`, `DeferredResult`, `Callable`) release the Tomcat thread while waiting; on virtual threads (Boot 3.2+, `spring.threads.virtual.enabled=true`) a plain blocking method is usually simpler.

**Internals, run on JDK 21:** where simultaneous connections end up with Tomcat's defaults (`threads.max` 200, `max-connections` 8192, `accept-count` 100), assuming every request takes long enough that all of them overlap.

```java
public class TomcatQueues {                                                     // where a burst of connections waits
    public static void main(String[] args) {                                    // entry point
        int threads = 200, maxConn = 8192, acceptCount = 100;                   // Spring Boot defaults for Tomcat
        int[] bursts = {150, 1_000, 8_292, 9_000};                              // simultaneous connections to try
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Connections | Being served (threads) | Accepted, waiting for a thread | In the OS backlog | Refused or timed out |"); // header
        System.out.println("|---|---|---|---|---|");                           // separator
        for (int n : bursts) {                                                  // each burst size
            int served = Math.min(n, threads);                                  // one request per worker thread
            int accepted = Math.min(n, maxConn);                                // Tomcat accepts up to max-connections
            int waiting = accepted - served;                                    // accepted sockets with no free thread yet
            int backlog = Math.min(n - accepted, acceptCount);                  // the kernel queues up to accept-count more
            int refused = n - accepted - backlog;                               // everything else
            System.out.println("| " + n + " | " + served + " | " + waiting + " | " + backlog + " | " + refused + " |"); // one row
        }
    }
}
```

```text
== DR1
| Connections | Being served (threads) | Accepted, waiting for a thread | In the OS backlog | Refused or timed out |
|---|---|---|---|---|
| 150 | 150 | 0 | 0 | 0 |
| 1000 | 200 | 800 | 0 | 0 |
| 8292 | 200 | 7992 | 100 | 0 |
| 9000 | 200 | 7992 | 100 | 708 |
```

**Dry run 4: a burst of connections against default Tomcat** (copied from the output above)

| Connections | Being served (threads) | Accepted, waiting for a thread | In the OS backlog | Refused or timed out |
|---|---|---|---|---|
| 150 | 150 | 0 | 0 | 0 |
| 1000 | 200 | 800 | 0 | 0 |
| 8292 | 200 | 7992 | 100 | 0 |
| 9000 | 200 | 7992 | 100 | 708 |

Reading it: up to 200 requests run at once; the next 7,992 connections are accepted but wait for a thread (their latency grows, they don't fail); 100 more sit in the kernel's backlog; only beyond 8,292 do clients see failures. On Linux a full backlog usually drops new SYNs, so clients see connect *timeouts* rather than an instant "connection refused". Raising `threads.max` doesn't help if the bottleneck is the 10-connection database pool (Day 22).

**Dry run 5: one request through the dispatcher, with an exception**

| Step | Component | What happens |
|---|---|---|
| 1 | Filters (security, logging) | wrap the call; see the final status on the way out |
| 2 | `HandlerMapping` | `GET /orders/7` → `OrderController.get(Long)` |
| 3 | Interceptor `preHandle` | returns true, so processing continues |
| 4 | Argument resolvers | `"7"` → `Long 7` |
| 5 | Controller | throws `OrderNotFoundException` |
| 6 | `postHandle` | skipped (the handler threw) |
| 7 | `ExceptionHandlerExceptionResolver` | `@ExceptionHandler` in `@RestControllerAdvice` returns a 404 problem detail |
| 8 | `afterCompletion` | runs with the exception, for cleanup and timing |

**More scenarios:**
13. **During a flash sale, clients report connect timeouts though the service's CPU is at 30%.** Requests wait on the 10-connection database pool, so Tomcat's threads are all blocked and the backlog fills. Fix the slow queries and size the pool from Little's law before touching `threads.max`.
14. **A logging interceptor's `postHandle` never logs failed requests.** `postHandle` is skipped when the handler throws. Log in `afterCompletion` (which receives the exception) or in a filter.
