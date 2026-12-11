# Backend Day 7: Build a Mini REST API in Plain Java (CRUD for "tasks", JSON by hand, validation, errors, layers)

**Goal:**
- Build a small but honest REST API for a `tasks` resource with nothing but the JDK: create, read, list, replace, partly update and delete.
- Write the JSON reader and writer by hand, so the conversion between text and objects is no longer magic.
- Validate input and report *every* problem at once, in one consistent error format (`application/problem+json`).
- Split the code into **controller → service → repository**, the same three layers every Spring Boot app uses (Days 9–10).
- Test it with the hand-made test harness (our own `@Test`, from java-dsa Day 53) and with two random checks against Python.

**Where the code lives:**
- `backend/rest-lab/TasksApi.java`: the whole API in one file (about 370 lines, every line commented).
- `backend/rest-lab/TasksApiTest.java`: 25 tests on the hand-made harness.
- From the `backend` folder, run the tests with `javac -d out rest-lab/TasksApi.java rest-lab/TasksApiTest.java && java -cp out TasksApiTest`.
- Start the server with `java rest-lab/TasksApi.java` (it listens on `http://127.0.0.1:8080/tasks`; stop it with Ctrl+C).

**How this was verified, honestly:**
- Every program below was compiled and run with JDK 21 against the real `TasksApi.java`, and its real output is pasted under it. Servers bind to **127.0.0.1 only**, on a free port (port 0), and are stopped in a `finally` block.
- The JSON parser was compared with Python's `json` module on 15,000 random documents (valid and broken): all agreed.
- The whole API was compared with a Python model of the rules on 20,696 random requests in 900 random sequences (including HEAD and OPTIONS): every status code, header and body matched. Four deliberately planted bugs were each caught (section 14).
- Nothing was downloaded: no Spring, no Jackson, no JUnit.

---

## 1. Simple explanation
> **In one line:** a REST API is a set of URLs (resources) that answer the standard HTTP methods with JSON, and inside it the code is split into three layers: one that speaks HTTP, one that knows the rules, and one that stores data.
>
> **Picture:** a restaurant: the waiter (controller) takes the order and brings the plate, the chef (service) decides how dishes are made and refuses impossible orders, and the store room (repository) only keeps ingredients.

Day 6 explained the language of the web. Today we build something that speaks it:
1. The resource is **tasks**. `/tasks` is the collection and `/tasks/7` is one task.
2. The methods do the usual things: `POST /tasks` creates, `GET` reads, `PUT` replaces, `PATCH` changes some fields, `DELETE` removes.
3. Bodies are **JSON**. We turn text into Java maps and lists (parsing) and back (writing) with our own small code.
4. Bad input gets a **400** with a list of *all* the problems, not just the first, in the standard `problem+json` shape.
5. Two people editing the same task can't silently overwrite each other: every task has a **version**, sent as an `ETag`, and updates can say `If-Match` (Day 6, section 7).

Why build it by hand when Spring exists? Because every Spring annotation you'll meet on Days 9–10 automates one of the parts you write here. Once you've written them yourself, `@RestController`, `@Valid`, `@ControllerAdvice` and Jackson become shortcuts you understand, not spells.

## 2. Key definitions
> **In one line:** a handful of words (resource, representation, layer, DTO, validation, problem details, idempotency, optimistic locking) cover everything in today's code.
>
> **Picture:** the labels on the stations of a kitchen: once you can name them, you can follow any order through the room.

| Word | Meaning here |
|---|---|
| Resource | A thing with a URL: the collection `/tasks` or one task `/tasks/7` |
| Representation | The JSON text that describes a resource at one moment: `{"id":7,"title":"Buy milk",...}` |
| CRUD | Create, Read, Update, Delete, mapped to POST, GET, PUT/PATCH and DELETE |
| Controller | The layer that reads HTTP (method, path, headers, body) and writes HTTP; no business rules |
| Service | The layer with the rules: validation, defaults, what may change; knows nothing about HTTP |
| Repository | The layer that stores and finds data (a map today, a database with JDBC from Day 5 later) |
| DTO | Data Transfer Object: the shape sent over the wire, which may differ from the stored shape |
| Validation | Checking input against the rules and listing every failure |
| Problem details | RFC 9457's standard error body: `type`, `title`, `status`, `detail`, `instance`, plus our `errors` list |
| ETag / version | A label for one version of a resource; ours is `"v3"` for version 3 |
| Optimistic locking | Allow everyone to edit, but refuse to save if the version changed since you read it (412) |
| Merge patch | RFC 7396: send only the fields to change; `null` means "remove this field" |
| Keyset paging | "Give me the next 20 after id 40" instead of "skip 40 rows", so pages stay correct while data changes |

## 3. The API contract (what clients can rely on)
> **In one line:** before any code, write down every URL, method, status code and body, because that table is the promise the code must keep.
>
> **Picture:** a restaurant menu: customers order from the menu, and the kitchen may change how it cooks as long as the menu stays true.

| Request | Success | Body on success | Typical errors |
|---|---|---|---|
| `GET /tasks?done=&after=&limit=` | 200 | `{"items":[...],"next":"/tasks?after=N&limit=L"}` or `"next":null` | 400 bad query parameter |
| `POST /tasks` | 201 + `Location` + `ETag` | the new task | 400 malformed or invalid, 413 too big, 415 not JSON |
| `GET /tasks/{id}` | 200 + `ETag`, or 304 if `If-None-Match` matches | the task | 404 |
| `PUT /tasks/{id}` (optional `If-Match`) | 200 + new `ETag` | the replaced task | 400, 404, 412 version changed, 415 |
| `PATCH /tasks/{id}` (optional `If-Match`) | 200 + new `ETag` | the changed task | 400, 404, 412, 415 |
| `DELETE /tasks/{id}` | 204 | none | 404 |
| `HEAD` on any GET URL | same status and headers as GET | none (but `Content-Length` says how big the GET body is) | same as GET |
| `OPTIONS /tasks` or `/tasks/{id}` | 204 + `Allow` | none | 404 for unknown URLs |
| any other method on these URLs | 405 + `Allow` | problem | |
| any other URL under `/tasks` | 404 | problem | |

A task looks like this. `id` and `version` are set by the server, `priority` and `due` are optional (`null` when absent):

```text
{"id":1,"title":"Buy milk","done":false,"priority":2,"due":"2026-12-31","version":1}
```

The rules for each field:

| Field | Rule | Error message |
|---|---|---|
| `title` | required string; trimmed; not blank; at most 100 characters | `is required`, `must be a string`, `must not be blank`, `must be at most 100 characters` |
| `done` | `true` or `false`; defaults to `false` | `must be true or false` |
| `priority` | a whole number 1–5, or `null` | `must be a whole number from 1 to 5` |
| `due` | a real date `YYYY-MM-DD`, or `null` | `must be a date like 2026-12-31` |
| anything else | not allowed (catches typos such as `titel`) | `unknown field` |
| `title`/`done` set to `null` in a PATCH | not allowed | `cannot be removed` |

## 4. Layering: controller → service → repository
> **In one line:** each layer has one job and only talks to the layer below it, so you can change storage, rules or HTTP details without touching the others.
>
> **Picture:** a relay race: each runner covers their own stretch and hands over the baton; nobody runs someone else's lap.

| Layer | Class in `TasksApi.java` | Knows about | Must not know about | Spring equivalent (Days 9–10) |
|---|---|---|---|---|
| Controller | `TaskController implements HttpHandler` | URLs, methods, headers, status codes, JSON text | how tasks are stored | `@RestController` |
| Service | `TaskService` | the rules: validation, defaults, merging, versions | HTTP: no `HttpExchange`, no status codes in its logic | `@Service` |
| Repository | `TaskRepository` interface + `InMemoryTaskRepository` | storing and finding `Task` objects | rules, HTTP | `@Repository` / Spring Data |
| Wiring | `TasksApi.start(port)` | which objects to create and connect | | the Spring container (IoC, Day 9) |

The wiring is four lines. Each object receives what it needs through its constructor. That's **dependency injection** by hand, and Day 9 shows Spring doing exactly this for you:

```java
TaskRepository repo = new InMemoryTaskRepository();                     // storage
TaskService service = new TaskService(repo);                            // rules, given the storage
TaskController controller = new TaskController(service);               // HTTP, given the rules
server.createContext("/tasks", controller);                             // every URL starting with /tasks goes to the controller
```

**One exception that bends the rule:** the service throws `ApiException`, which carries an HTTP status. That's a pragmatic shortcut used in many real codebases. The stricter version throws domain exceptions (`TaskNotFound`, `ValidationFailed`) and lets the controller map them to status codes, which is exactly what Spring's `@ControllerAdvice` does on Day 10.

**Dry run 1: `POST /tasks` with `{"title":"  Buy milk ","priority":2}` through the layers**

| Step | Layer | What happens | State after |
|---|---|---|---|
| 1 | JDK server | Reads the request line, headers and body; picks the `/tasks` context | an `HttpExchange` is ready |
| 2 | Controller `route` | Path is exactly `/tasks`, method `POST` → the create branch | |
| 3 | Controller `body` | `Content-Type` is `application/json` ✓; reads at most 64 KB + 1 byte; 32 bytes ✓ | raw text |
| 4 | `Json.parse` | Text → `{title="  Buy milk ", priority=2}` (a `LinkedHashMap`, 2 is a `Long`) | Java map |
| 5 | Service `create` | `asObject` ✓; `validate(m, false)`: no unknown fields, title trims to "Buy milk" (8 chars) ✓, priority 2 in 1–5 ✓ | errors = [] |
| 6 | Service `fromMap` | Builds `Task(0, "Buy milk", false, 2, null, 0)`: title trimmed, done defaults to false | a Task with no id yet |
| 7 | Repository `insert` | `seq` 0 → 1; stores `Task(1, "Buy milk", false, 2, null, 1)` | rows = {1} |
| 8 | Controller | Sets `Location: /tasks/1`, `ETag: "v1"`; writes 201 with `task.toJson()` | response sent |

If step 5 had found problems, the service would throw `ApiException(400, ...)` with the full list. The controller's `handle` catches it and writes a problem body: no `if (error) return` chains anywhere.

**The service works without HTTP (that is the point of the layer):**

This program never starts a server. It calls the service directly, the way a unit test or a batch job would:

```java
import java.util.*;                                                              // List, Map

public class LayersDemo {                                                       // the service without any HTTP
    public static void main(String[] args) {                                    // entry point
        TasksApi.TaskService service = new TasksApi.TaskService(new TasksApi.InMemoryTaskRepository()); // wire by hand
        TasksApi.Task t = service.create(TasksApi.Json.parse("{\"title\":\"  Buy milk \",\"priority\":2}")); // dry run 1
        System.out.println("created: " + TasksApi.Json.write(t.toJson()));      // the stored task
        try {                                                                   // now a bad one
            service.create(TasksApi.Json.parse("{\"titel\":\"x\",\"priority\":9}")); // typo + out of range
        } catch (TasksApi.ApiException e) {                                     // the service's error
            System.out.println("status " + e.status + ", " + e.getMessage());   // 400 and a summary
            for (Map<String, Object> err : e.errors) System.out.println("  " + err.get("field") + ": " + err.get("message")); // every problem
        }                                                                       // end catch
        System.out.println("list: " + service.list(null, 0, 20).items().size() + " task(s)"); // only the good one was saved
    }                                                                           // end main
}                                                                               // end class
```

```text
created: {"id":1,"title":"Buy milk","done":false,"priority":2,"due":null,"version":1}
status 400, 3 fields are invalid
  titel: unknown field
  title: is required
  priority: must be a whole number from 1 to 5
list: 1 task(s)
```

The bad request produced **three** errors at once: the typo, the missing title (because of the typo) and the priority. A client fixes everything in one round trip.

## 5. JSON by hand: a parser and a writer in about 110 lines
> **In one line:** a JSON parser is a cursor walking through the text: the first character tells you what comes next (`{` object, `[` array, `"` string, a digit or `-` number, `t`/`f`/`n` literal), and each kind has a small function that eats exactly its characters.
>
> **Picture:** reading a train timetable with your finger: at each spot you know from the first symbol whether it's a station name, a time or a platform, and you move your finger past it.

The parser turns JSON text into plain Java objects:

| JSON | Java |
|---|---|
| `{...}` | `LinkedHashMap<String,Object>` (keeps the key order) |
| `[...]` | `ArrayList<Object>` |
| `"text"` | `String` |
| `42`, `-7` | `Long` (or `Double` if it doesn't fit in a long) |
| `2.5`, `1e3` | `Double` |
| `true`/`false` | `Boolean` |
| `null` | `null` |

The heart of it is `value()`, which looks at one character and hands over to the right function. This is the real code from `TasksApi.java`:

```java
private Object value() {                                                // dispatch on the first character
    if (i >= s.length()) throw err("unexpected end of input");          // nothing left
    char c = s.charAt(i);                                               // look ahead
    if (c == '{') return object();                                      // object
    if (c == '[') return array();                                       // array
    if (c == '"') return string();                                      // string
    if (c == '-' || (c >= '0' && c <= '9')) return number();            // number
    if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }        // literal
    if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }      // literal
    if (s.startsWith("null", i)) { i += 4; return null; }                // literal
    throw err("unexpected '" + c + "'");                                // anything else
}                                                                       // end value
```

`object()` loops over `"key" : value` pairs separated by commas. It also rejects **duplicate keys**. The JSON standard leaves duplicates undefined, and different parsers keep the first or the last one. If a gateway checks the first `"role"` and your service uses the last, that difference is a real security hole, so the safe choice is to refuse:

```java
int at = i; String k = string(); ws();                          // the key
if (m.containsKey(k)) throw new JsonException("duplicate key \"" + k + "\"", at); // ambiguous input: reject
if (i >= s.length() || s.charAt(i) != ':') throw err("expected ':'"); // separator
i++; ws(); m.put(k, value()); ws();                             // the value
```

What the parser is strict about (each is a real JSON rule, and each was checked against Python's `json`):
- no trailing commas: `[1,]` and `{"a":1,}` are errors;
- no leading zeros: `01` is an error, but `0` and `0.5` are fine;
- `1.` and `.5` and `1e` are errors (digits are required after `.` and `e`);
- control characters (code below 32, such as a raw tab) must be escaped inside strings;
- only `\" \\ \/ \b \f \n \r \t \uXXXX` escapes exist; `\x` is an error;
- nothing may follow the value except whitespace: `{"a":1}}` is an error;
- `NaN`, `Infinity`, single quotes and unquoted keys are JavaScript, not JSON.

**Dry run 2: parsing `{"a":[1,-2.5],"b":"x\"y"}` (25 characters, positions 0–24)**

| Position | Sees | Function | Action | Result so far |
|---|---|---|---|---|
| 0 | `{` | `value` → `object` | new map, `i`=1 | `{}` |
| 1 | `"` | `string` | reads `a`, stops after the quote at 3, `i`=4 | key `a` |
| 4 | `:` | `object` | separator ✓, `i`=5 | |
| 5 | `[` | `value` → `array` | new list, `i`=6 | `[]` |
| 6 | `1` | `number` | digits `1`; no `.` or `e` → integral → `Long 1`, `i`=7 | `[1]` |
| 7 | `,` | `array` | more elements, `i`=8 | |
| 8 | `-` | `number` | minus, digit `2`, then `.` → fraction `5` → `Double -2.5`, `i`=12 | `[1, -2.5]` |
| 12 | `]` | `array` | end of array, `i`=13 | `{a=[1, -2.5]}` |
| 13 | `,` | `object` | more members, `i`=14 | |
| 14 | `"` | `string` | reads `b`, `i`=17 | key `b` |
| 17 | `:` | `object` | separator, `i`=18 | |
| 18 | `"` | `string` | `x`, then `\` at 20 → escape `"` → appends `"`, then `y`, closing quote at 23, `i`=24 | `x"y` |
| 24 | `}` | `object` | end of object, `i`=25 | `{a=[1, -2.5], b=x"y}` |
| 25 | end | `parse` | `i` equals the length → no trailing junk ✓ | done |

The **writer** goes the other way. It is recursive over maps, lists and simple values, and it must escape the same characters the parser un-escapes. It writes Unicode such as `₹` or `😀` as is (UTF-8 on the wire, Day 6 section 8) and writes other control characters as `\u00XX`.

```java
import java.util.*;                                                              // Map, List

public class JsonDemo {                                                         // the hand-made JSON in action
    public static void main(String[] args) {                                    // entry point
        Object v = TasksApi.Json.parse("{\"a\":[1,-2.5],\"b\":\"x\\\"y\"}");     // dry run 2
        Map<?, ?> m = (Map<?, ?>) v;                                             // it is an object
        System.out.println(m + "  types: " + ((List<?>) m.get("a")).get(0).getClass().getSimpleName() + ", " + ((List<?>) m.get("a")).get(1).getClass().getSimpleName()); // Long and Double
        System.out.println("written back: " + TasksApi.Json.write(v));          // round trip
        System.out.println("escapes: " + TasksApi.Json.write(List.of("tab\there", "line\nbreak", "bell\u0007", "₹ 😀"))); // controls escaped, Unicode kept
        String[] bad = {"[1,]", "01", "{\"a\":1,\"a\":2}", "{\"a\":1}}", "\"raw\ttab\"", "{'a':1}", "NaN", ""}; // broken inputs
        for (String b : bad) {                                                  // try each
            try { TasksApi.Json.parse(b); System.out.println("accepted?! " + b); } // must not happen
            catch (TasksApi.JsonException e) { System.out.printf("%-16s -> %s%n", b.replace("\t", "\\t").isEmpty() ? "(empty)" : b.replace("\t", "\\t"), e.getMessage()); } // the error and where
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
{a=[1, -2.5], b=x"y}  types: Long, Double
written back: {"a":[1,-2.5],"b":"x\"y"}
escapes: ["tab\there","line\nbreak","bell\u0007","₹ 😀"]
[1,]             -> unexpected ']' at position 3
01               -> unexpected '1' at position 1
{"a":1,"a":2}    -> duplicate key "a" at position 7
{"a":1}}         -> unexpected '}' at position 7
"raw\ttab"       -> control character in string at position 4
{'a':1}          -> expected a string key at position 1
NaN              -> unexpected 'N' at position 0
(empty)          -> unexpected end of input at position 0
```

## 6. Domain and repository: an immutable Task and a store with a version check
> **In one line:** the domain object is an immutable `record`, and the repository only stores and finds them, but its `replace` refuses to save over a version it didn't expect, which is what makes optimistic locking work.
>
> **Picture:** a library card catalogue where each card has an edition number: you can only file a new card if you hand back the edition you took out.

```java
record Task(long id, String title, boolean done, Integer priority, String due, long version) { // immutable value
    Map<String, Object> toJson() {                                          // the public representation
        Map<String, Object> m = new LinkedHashMap<>();                      // stable field order
        m.put("id", id); m.put("title", title); m.put("done", done);        // always present
        m.put("priority", priority); m.put("due", due); m.put("version", version); // may be null
        return m;                                                           // done
    }                                                                       // end toJson
    String etag() { return "\"v" + version + "\""; }                        // HTTP version tag
}                                                                           // end Task
```

Why these choices:
- **`record`**: immutable, so a `Task` handed to the controller can't be changed behind the repository's back. A change makes a new `Task`.
- **`Integer priority`, not `int`**: `null` means "no priority". With `int` you'd have to invent a magic 0.
- **`String due`**: it's already validated as a real ISO date, and keeping the text avoids time-zone surprises. A bigger app would store `LocalDate`.
- **`toJson()` decides the public shape**: if storage grows a column (say `ownerId`), it doesn't leak to clients unless `toJson` adds it. That's the DTO idea from section 2.

The repository interface has five methods. The in-memory version uses a `TreeMap` (sorted by id, which keyset paging needs) and `synchronized` methods, so 50 parallel requests can't corrupt it (test `http_parallelPostsGetDistinctIds`):

```java
public synchronized Task replace(Task t, long expectedVersion) {        // optimistic update
    Task cur = rows.get(t.id());                                        // current row
    if (cur == null) throw ApiException.notFound(t.id());               // gone
    if (cur.version() != expectedVersion) throw ApiException.preconditionFailed(cur); // someone else changed it
    Task saved = new Task(t.id(), t.title(), t.done(), t.priority(), t.due(), cur.version() + 1); // bump the version
    rows.put(saved.id(), saved); return saved;                          // store
}                                                                       // end replace
```

With a database (Day 5), the same compare-and-set is one statement: `UPDATE tasks SET title=?, done=?, version=version+1 WHERE id=? AND version=?`. If it updates 0 rows, the version was stale. Day 4 showed why this check-and-write must happen in one atomic step.

```java
public class RepoDemo {                                                         // the version check without HTTP
    public static void main(String[] args) {                                    // entry point
        TasksApi.InMemoryTaskRepository repo = new TasksApi.InMemoryTaskRepository(); // empty store
        TasksApi.Task t = repo.insert(new TasksApi.Task(0, "Draft report", false, null, null, 0)); // id 1, version 1
        System.out.println("inserted " + t);                                   // record's toString
        TasksApi.Task a = repo.replace(new TasksApi.Task(1, "Draft report", true, null, null, 0), 1); // Asha read v1 → ok
        System.out.println("Asha saved " + a.etag());                          // now v2
        try { repo.replace(new TasksApi.Task(1, "Final report", false, 3, null, 0), 1); } // Ravi also read v1 → stale
        catch (TasksApi.ApiException e) { System.out.println("Ravi got " + e.status + ": " + e.getMessage() + ", ETag " + e.headers.get("ETag")); } // 412
        System.out.println("stored " + repo.findById(1).orElseThrow());       // Asha's change survived
    }                                                                           // end main
}                                                                               // end class
```

```text
inserted Task[id=1, title=Draft report, done=false, priority=null, due=null, version=1]
Asha saved "v2"
Ravi got 412: the task was changed by someone else; current version is 2, ETag "v2"
stored Task[id=1, title=Draft report, done=true, priority=null, due=null, version=2]
```

## 7. Validation: check everything, report everything
> **In one line:** validate every field against its rule, collect all the failures into a list, and only then decide; never stop at the first problem.
>
> **Picture:** a form checker at a passport office who marks every mistake on your form in red at once, instead of sending you back to the queue for each one.

`validate(map, partial)` returns a list of `{"field":…,"message":…}` maps. The same method serves three operations:

| Operation | `partial` | Title | Fields not sent |
|---|---|---|---|
| POST (create) | false | required | get defaults: `done=false`, `priority=null`, `due=null` |
| PUT (replace) | false | required | reset to defaults (PUT replaces the whole task) |
| PATCH (merge) | true | checked only if sent; `null` → `cannot be removed` | keep their current values |

The order of checks is fixed (unknown fields sorted by name, then title, done, priority, due), so the error list is predictable. Clients and tests can rely on it.

Details that bite if you skip them:
- **Trim before checking blank and length.** `"   "` is blank, and `" Buy milk "` is stored as `"Buy milk"`.
- **Length is counted in `char`s (UTF-16 units)**: `"😀"` counts as 2. The model check in section 14 uses the same rule; if you promise "100 characters" to users, say which kind (Day 6 section 8).
- **Types are exact.** `"priority": "3"` (a string) and `2.5` are rejected; only a JSON whole number 1–5 passes. `2.0` is a `Double`, so it's rejected too, which is a deliberate, documented choice.
- **Dates must exist.** The shape `\d{4}-\d{2}-\d{2}` is checked first, then `LocalDate.parse`, so `2026-02-29` fails (2026 isn't a leap year) and `2028-02-29` passes.
- **Unknown fields are errors**, which catches `titel` typos and clients sending `id` or `version` and expecting them to be applied.

```java
import java.util.*;                                                              // Map, List

public class ValidationDemo {                                                   // the rules on a table of inputs
    public static void main(String[] args) {                                    // entry point
        String[] inputs = {                                                     // one per line
            "{\"title\":\"Buy milk\"}",                                         // fine
            "{\"title\":\"   \"}",                                              // blank
            "{\"title\":\"" + "x".repeat(101) + "\"}",                           // too long
            "{\"title\":\"" + "😀".repeat(51) + "\"}",                           // 51 emoji = 102 chars
            "{\"title\":7,\"done\":\"yes\"}",                                   // wrong types
            "{\"title\":\"a\",\"priority\":\"3\",\"due\":\"2026-02-29\"}",       // string priority, impossible date
            "{\"title\":\"a\",\"priority\":2.0,\"due\":\"2028-02-29\"}",         // 2.0 is a Double; 2028 is a leap year
            "{\"id\":5,\"version\":9}"                                          // server-owned fields
        };                                                                      // end inputs
        for (String in : inputs) {                                              // validate each as a create
            List<Map<String, Object>> errs = TasksApi.TaskService.validate((Map<String, Object>) TasksApi.Json.parse(in), false); // the rules
            String shown = in.codePointCount(0, in.length()) > 40 ? in.substring(0, in.offsetByCodePoints(0, 37)) + "..." : in; // shorten by code points: substring(0, 37) could cut an emoji in half
            System.out.println(shown + " -> " + (errs.isEmpty() ? "valid" : errs.stream().map(e -> e.get("field") + ": " + e.get("message")).toList())); // result
        }                                                                       // end loop
        System.out.println("PATCH {\"title\":null,\"priority\":null} -> " + TasksApi.TaskService.validate((Map<String, Object>) TasksApi.Json.parse("{\"title\":null,\"priority\":null}"), true)); // partial rules
    }                                                                           // end main
}                                                                               // end class
```

```text
{"title":"Buy milk"} -> valid
{"title":"   "} -> [title: must not be blank]
{"title":"xxxxxxxxxxxxxxxxxxxxxxxxxxx... -> [title: must be at most 100 characters]
{"title":"😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀😀... -> [title: must be at most 100 characters]
{"title":7,"done":"yes"} -> [title: must be a string, done: must be true or false]
{"title":"a","priority":"3","due":"20... -> [priority: must be a whole number from 1 to 5, due: must be a date like 2026-12-31]
{"title":"a","priority":2.0,"due":"20... -> [priority: must be a whole number from 1 to 5]
{"id":5,"version":9} -> [id: unknown field, version: unknown field, title: is required]
PATCH {"title":null,"priority":null} -> [{field=title, message=cannot be removed}]
```

## 8. Errors: one shape for every failure (problem+json)
> **In one line:** every error, from a typo in a field to an unknown URL, comes back as the same JSON shape with the right status code, so clients write one error handler instead of twenty.
>
> **Picture:** a hospital's standard incident form: whatever went wrong, the same boxes are filled in (what, how serious, where, details), so anyone can read any report.

RFC 9457 ("Problem Details for HTTP APIs") defines the shape, sent with `Content-Type: application/problem+json`:

```text
{"type":"about:blank","title":"Invalid task","status":400,"detail":"2 fields are invalid","instance":"/tasks","errors":[{"field":"title","message":"is required"},{"field":"priority","message":"must be a whole number from 1 to 5"}]}
```

| Member | Meaning |
|---|---|
| `type` | A URL that documents this kind of error; `about:blank` means "just the status code" |
| `title` | A short, fixed summary for this kind of error |
| `status` | The HTTP status again, for logs and clients that lose headers |
| `detail` | The explanation for *this* occurrence |
| `instance` | The path that failed |
| `errors` | Our extension: the field errors (RFC 9457 allows extra members) |

How exceptions become responses: one `try/catch` in `handle` does it all.

| Thrown | Where | Status | Title |
|---|---|---|---|
| `ApiException.validation(errs)` | service | 400 | Invalid task |
| `ApiException.badRequest(...)` | controller/service: body not an object, bad query, bad If-Match | 400 | Bad request |
| `JsonException` | parser | 400 | Malformed JSON (detail has the position) |
| `ApiException.notFound(id)` / `noRoute(path)` | service / controller | 404 | Not found |
| `ApiException.methodNotAllowed(allow)` | controller | 405 + `Allow` | Method not allowed |
| `ApiException.preconditionFailed(cur)` | repository | 412 + current `ETag` | Precondition failed |
| `ApiException.tooLarge()` | controller | 413 | Payload too large |
| `ApiException.unsupportedMedia(ct)` | controller | 415 | Unsupported media type |
| any other exception (a bug) | anywhere | 500 | Internal error ("something went wrong"; the real exception goes to the log only) |

Why 400 and not 422 for validation? Both are common. 422 ("Unprocessable Content") says "the JSON was fine, but the values break the rules", and Spring's default for `@Valid` failures is 400. Pick one, document it, and use it everywhere.

The program sends one bad request of each kind to a real server on 127.0.0.1:

```java
import java.net.URI;                                                             // addresses
import java.net.http.*;                                                          // HttpClient

public class ErrorsDemo {                                                       // one request per error kind
    static HttpClient c = HttpClient.newHttpClient();                           // shared client
    static void call(String base, String method, String path, String type, String body) throws Exception { // send and print
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)); // request
        if (type != null) b.header("Content-Type", type);                       // declared type
        HttpResponse<String> r = c.send(b.build(), HttpResponse.BodyHandlers.ofString()); // send
        String extra = r.headers().firstValue("Allow").map(a -> "  Allow: " + a).orElse(""); // 405 hint
        System.out.println(method + " " + path + " -> " + r.statusCode() + extra + "\n  " + r.body()); // result
    }                                                                           // end call
    public static void main(String[] args) throws Exception {                   // entry point
        var server = TasksApi.start(0);                                         // 127.0.0.1, free port
        String base = "http://127.0.0.1:" + server.getAddress().getPort();      // where it listens
        try {                                                                   // always stop
            call(base, "POST", "/tasks", "application/json", "{\"title\":\"a\",\"done\":1"); // malformed
            call(base, "POST", "/tasks", "application/json", "[1,2]");          // not an object
            call(base, "POST", "/tasks", "text/plain", "{\"title\":\"a\"}");    // wrong type
            call(base, "POST", "/tasks", "application/json", "{\"title\":\"" + "x".repeat(70_000) + "\"}"); // too big
            call(base, "GET", "/tasks/42", null, null);                         // missing
            call(base, "GET", "/tasks/abc", null, null);                        // not a task URL
            call(base, "DELETE", "/tasks", null, null);                         // wrong method
        } finally { server.stop(0); }                                           // stop the server
    }                                                                           // end main
}                                                                               // end class
```

```text
POST /tasks -> 400
  {"type":"about:blank","title":"Malformed JSON","status":400,"detail":"expected ',' or '}' at position 21","instance":"/tasks"}
POST /tasks -> 400
  {"type":"about:blank","title":"Bad request","status":400,"detail":"the body must be a JSON object","instance":"/tasks"}
POST /tasks -> 415
  {"type":"about:blank","title":"Unsupported media type","status":415,"detail":"send application/json, not text/plain","instance":"/tasks"}
POST /tasks -> 413
  {"type":"about:blank","title":"Payload too large","status":413,"detail":"the body must be at most 65536 bytes","instance":"/tasks"}
GET /tasks/42 -> 404
  {"type":"about:blank","title":"Not found","status":404,"detail":"task 42 does not exist","instance":"/tasks/42"}
GET /tasks/abc -> 404
  {"type":"about:blank","title":"Not found","status":404,"detail":"no resource at /tasks/abc","instance":"/tasks/abc"}
DELETE /tasks -> 405  Allow: GET, HEAD, POST, OPTIONS
  {"type":"about:blank","title":"Method not allowed","status":405,"detail":"allowed: GET, HEAD, POST, OPTIONS","instance":"/tasks"}
```

Every error has the same members, and nothing internal leaks: no stack trace, no class names, no SQL.

## 9. The controller: HTTP in, HTTP out, nothing else
> **In one line:** the controller matches the path and method, reads and checks the body, calls one service method, and turns the result (or the exception) into a status code, headers and JSON.
>
> **Picture:** a receptionist who checks your appointment slip, sends you to the right doctor, and hands you the doctor's note on the way out, but never examines you.

The routing for one task, from the real code:

```java
if (!path.matches("/tasks/[1-9][0-9]{0,17}")) throw ApiException.noRoute(path); // the context matches any "/tasks..." prefix, so check exactly
long id = Long.parseLong(path.substring(7));                        // the id
switch (m) {                                                        // by method
    case "GET" -> { Task t = service.get(id); if (t.etag().equals(ex.getRequestHeaders().getFirst("If-None-Match"))) { ex.getResponseHeaders().set("ETag", t.etag()); ex.sendResponseHeaders(304, -1); ex.close(); return; } json(ex, 200, t.toJson(), t.etag()); } // 200 or 304
    case "PUT" -> { Task t = service.replace(id, body(ex, "application/json"), ifMatch(ex)); json(ex, 200, t.toJson(), t.etag()); } // replace
    case "PATCH" -> { Task t = service.patch(id, body(ex, "application/merge-patch+json"), ifMatch(ex)); json(ex, 200, t.toJson(), t.etag()); } // partial update
    case "DELETE" -> { service.delete(id); ex.sendResponseHeaders(204, -1); ex.close(); } // 204
    case "OPTIONS" -> options(ex, ALLOW_ITEM);                     // 204 + Allow
    default -> throw ApiException.methodNotAllowed(ALLOW_ITEM);     // 405
}                                                                   // end switch
```

Things worth noticing:
1. **`createContext("/tasks", ...)` is a prefix match.** The JDK sends `/tasks`, `/tasks/7`, `/tasksx` and `/tasks/7/extra` all to this handler, so the controller checks the exact shape itself. The id regex `[1-9][0-9]{0,17}` refuses `0`, leading zeros (`/tasks/01`) and numbers too big for a `long`, so there's no `NumberFormatException` to catch.
2. **HEAD is GET without the body.** The first line of `route` turns `HEAD` into `GET`, and `send()` drops the body but keeps `Content-Length` (HTTP requires HEAD wherever GET works). An earlier version of this lab forgot this and answered `HEAD` with 405. The JDK even logged a warning about it. Random testing found the gap, and a test now covers it.
3. **`body()` checks before parsing:**
   - the `Content-Type` must be JSON → otherwise 415;
   - at most 64 KB is read (`readNBytes(MAX_BODY + 1)`; one extra byte tells "too big" from "exactly the limit") → otherwise 413;
   - then the text is parsed → `JsonException` becomes 400.

   Never call `readAllBytes()` on a request body from the internet: anyone could send gigabytes.
4. **Order of checks is part of the contract.** For `PUT`: media type (415) → JSON syntax (400) → `If-Match` shape (400) → is it an object (400) → field validation (400) → does the task exist (404) → is the version current (412). The Python model in section 14 encodes exactly this order, and all 20,696 random requests agreed with it.
5. **No business rule lives here.** "Title is required" or "PATCH can't remove done" would be wrong in the controller. They belong in the service, so a CLI or a message queue consumer gets the same rules.

One small but expensive detail lives in `start()`:

```java
System.setProperty("sun.net.httpserver.nodelay", "true");              // TCP_NODELAY: without it every response with a body waits ~40 ms (Nagle + delayed ACK); read once, before the first server
```

Without this line, every response with a body took about 46–51 ms on this machine, even on localhost. With it, responses take about 3 ms. Section 14 measures this and explains why.

## 10. A whole client session, end to end
> **In one line:** create, read, list, revalidate, replace, patch and delete one task, and watch the status codes, ETags and bodies change exactly as the contract promised.
>
> **Picture:** a test drive along a fixed route that passes every kind of junction: you see how the car handles each one.

```java
import java.net.URI;                                                             // addresses
import java.net.http.*;                                                          // HttpClient

public class SessionDemo {                                                      // the full CRUD cycle over real HTTP
    static HttpClient c = HttpClient.newHttpClient();                           // one client
    static String base;                                                         // http://127.0.0.1:PORT
    static void call(String method, String path, String body, String... headers) throws Exception { // send and print one line or two
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)); // request
        if (body != null) b.header("Content-Type", "application/json");         // JSON bodies
        for (int i = 0; i < headers.length; i += 2) b.setHeader(headers[i], headers[i + 1]); // extra headers
        HttpResponse<String> r = c.send(b.build(), HttpResponse.BodyHandlers.ofString()); // send
        StringBuilder h = new StringBuilder();                                  // interesting headers only
        for (String name : new String[]{"Location", "ETag", "Content-Length", "Allow"}) r.headers().firstValue(name).filter(v -> !name.equals("Content-Length") || method.equals("HEAD")).ifPresent(v -> h.append("  ").append(name).append(": ").append(v)); // show them
        System.out.println(method + " " + path + (headers.length > 0 ? " [" + headers[0] + ": " + headers[1] + "]" : "") + " -> " + r.statusCode() + h); // request and status
        if (!r.body().isEmpty()) System.out.println("   " + r.body());           // body, if any
    }                                                                           // end call
    public static void main(String[] args) throws Exception {                   // entry point
        var server = TasksApi.start(0); base = "http://127.0.0.1:" + server.getAddress().getPort(); // 127.0.0.1 only
        try {                                                                   // always stop
            call("POST", "/tasks", "{\"title\":\"Buy milk\",\"priority\":2}");   // create
            call("POST", "/tasks", "{\"title\":\"Call Ravi\",\"due\":\"2026-12-10\"}"); // another
            call("GET", "/tasks", null);                                        // list
            call("GET", "/tasks/1", null);                                      // one
            call("HEAD", "/tasks/1", null);                                     // headers only
            call("GET", "/tasks/1", null, "If-None-Match", "\"v1\"");           // still current? 304
            call("PUT", "/tasks/1", "{\"title\":\"Buy oat milk\",\"done\":true}", "If-Match", "\"v1\""); // replace: priority not sent → null
            call("PATCH", "/tasks/2", "{\"done\":true,\"due\":null}");           // merge patch: due removed
            call("DELETE", "/tasks/1", null);                                   // delete
            call("GET", "/tasks/1", null);                                      // gone
            call("OPTIONS", "/tasks", null);                                    // what works here?
        } finally { server.stop(0); }                                           // stop the server
    }                                                                           // end main
}                                                                               // end class
```

```text
POST /tasks -> 201  Location: /tasks/1  ETag: "v1"
   {"id":1,"title":"Buy milk","done":false,"priority":2,"due":null,"version":1}
POST /tasks -> 201  Location: /tasks/2  ETag: "v1"
   {"id":2,"title":"Call Ravi","done":false,"priority":null,"due":"2026-12-10","version":1}
GET /tasks -> 200
   {"items":[{"id":1,"title":"Buy milk","done":false,"priority":2,"due":null,"version":1},{"id":2,"title":"Call Ravi","done":false,"priority":null,"due":"2026-12-10","version":1}],"next":null}
GET /tasks/1 -> 200  ETag: "v1"
   {"id":1,"title":"Buy milk","done":false,"priority":2,"due":null,"version":1}
HEAD /tasks/1 -> 200  ETag: "v1"  Content-Length: 76
GET /tasks/1 [If-None-Match: "v1"] -> 304  ETag: "v1"
PUT /tasks/1 [If-Match: "v1"] -> 200  ETag: "v2"
   {"id":1,"title":"Buy oat milk","done":true,"priority":null,"due":null,"version":2}
PATCH /tasks/2 -> 200  ETag: "v2"
   {"id":2,"title":"Call Ravi","done":true,"priority":null,"due":null,"version":2}
DELETE /tasks/1 -> 204
GET /tasks/1 -> 404
   {"type":"about:blank","title":"Not found","status":404,"detail":"task 1 does not exist","instance":"/tasks/1"}
OPTIONS /tasks -> 204  Allow: GET, HEAD, POST, OPTIONS
```

Read the output like a reviewer:
- `POST` gave **201** with `Location` and `ETag: "v1"`; the client never chose the id.
- `HEAD` gave the same `ETag` and a `Content-Length` matching the GET body, but no body.
- The conditional `GET` gave **304** with no body, which saves bandwidth when nothing changed.
- `PUT` replaced the *whole* task. `priority` wasn't sent, so it became `null`. That's correct PUT behaviour and a classic surprise (section 11).
- `PATCH` changed only `done` and removed `due` (merge patch: `null` deletes).
- `DELETE` gave **204** with no body, and then the task was gone (404).

## 11. PUT vs PATCH, and stopping lost updates with ETag/If-Match
> **In one line:** PUT sends the whole new task and PATCH sends only the changes; either way, sending `If-Match` with the version you read makes the server refuse (412) if someone else saved first.
>
> **Picture:** two people editing a shared document offline: without version numbers, whoever syncs last silently erases the other's work; with them, the second person is told "this changed, look again".

| | PUT | PATCH (merge patch, RFC 7396) |
|---|---|---|
| Body | the complete task (minus `id`/`version`) | only the fields to change |
| Missing field | reset to its default (`done=false`, `priority=null`) | left unchanged |
| `null` | allowed for optional fields (`priority`, `due`) | means "remove": allowed for `priority`/`due`, error for `title`/`done` |
| Idempotent? | yes: the same PUT twice gives the same state | merge patch with fixed values is idempotent in practice, but HTTP doesn't promise it for PATCH in general |
| Content-Type | `application/json` | `application/merge-patch+json` (we also accept `application/json`) |
| Typical bug | the client sends a partial body and wipes fields | the client can't tell "not sent" from "set to null" in a typed DTO |

Without `If-Match`, the server uses "last write wins": it compares against the version it just read, so the save always succeeds. With `If-Match: "v1"`, it compares against the version the *client* read.

**Dry run 3: Asha and Ravi edit task 1 (title "Draft report", version 1)**

| Time | Who | Request | Server check | Response | Stored |
|---|---|---|---|---|---|
| t1 | Asha | `GET /tasks/1` | | 200, `ETag: "v1"` | v1 "Draft report", done=false |
| t2 | Ravi | `GET /tasks/1` | | 200, `ETag: "v1"` | v1 |
| t3 | Asha | `PATCH {"done":true}` + `If-Match: "v1"` | stored v1 = expected v1 ✓ | 200, `ETag: "v2"` | v2 done=true |
| t4 | Ravi | `PATCH {"title":"Final report"}` + `If-Match: "v1"` | stored v2 ≠ expected v1 ✗ | **412**, `ETag: "v2"` | v2 (unchanged) |
| t5 | Ravi | `GET /tasks/1` | | 200, `ETag: "v2"`, sees done=true | v2 |
| t6 | Ravi | `PATCH {"title":"Final report"}` + `If-Match: "v2"` | v2 = v2 ✓ | 200, `ETag: "v3"` | v3 "Final report", done=true |

Both changes survive. Without `If-Match`, Ravi's step t4 would succeed. With a PATCH that only touches `title`, that's harmless here, but with a PUT of his stale copy it would silently reset `done` to `false`, a **lost update** (Day 4).

```java
import java.net.URI;                                                             // addresses
import java.net.http.*;                                                          // HttpClient

public class LostUpdateDemo {                                                   // dry run 3, then the same race without If-Match
    static HttpClient c = HttpClient.newHttpClient();                           // one client
    static String base;                                                         // server address
    static HttpResponse<String> send(String method, String path, String body, String ifMatch) throws Exception { // one request
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)); // request
        if (body != null) b.header("Content-Type", "application/json");         // JSON
        if (ifMatch != null) b.header("If-Match", ifMatch);                     // the version we read
        return c.send(b.build(), HttpResponse.BodyHandlers.ofString());         // send
    }                                                                           // end send
    static void show(String who, HttpResponse<String> r) { System.out.println(who + " -> " + r.statusCode() + " ETag " + r.headers().firstValue("ETag").orElse("-") + (r.statusCode() == 200 ? "  " + r.body() : "")); } // one line
    public static void main(String[] args) throws Exception {                   // entry point
        var server = TasksApi.start(0); base = "http://127.0.0.1:" + server.getAddress().getPort(); // 127.0.0.1
        try {                                                                   // always stop
            send("POST", "/tasks", "{\"title\":\"Draft report\"}", null);       // task 1, v1
            show("t3 Asha PATCH done, If-Match v1 ", send("PATCH", "/tasks/1", "{\"done\":true}", "\"v1\"")); // succeeds
            show("t4 Ravi PATCH title, If-Match v1", send("PATCH", "/tasks/1", "{\"title\":\"Final report\"}", "\"v1\"")); // 412
            show("t6 Ravi retries with v2        ", send("PATCH", "/tasks/1", "{\"title\":\"Final report\"}", "\"v2\"")); // succeeds
            System.out.println("--- the same race with PUT and no If-Match ---"); // the dangerous version
            send("POST", "/tasks", "{\"title\":\"Draft report\"}", null);       // task 2, v1; both read it now
            show("Asha PUT done=true             ", send("PUT", "/tasks/2", "{\"title\":\"Draft report\",\"done\":true}", null)); // saved
            show("Ravi PUT his stale copy        ", send("PUT", "/tasks/2", "{\"title\":\"Final report\",\"done\":false}", null)); // also saved
            System.out.println("Asha's done=true was silently lost: " + send("GET", "/tasks/2", null, null).body()); // the damage
        } finally { server.stop(0); }                                           // stop the server
    }                                                                           // end main
}                                                                               // end class
```

```text
t3 Asha PATCH done, If-Match v1  -> 200 ETag "v2"  {"id":1,"title":"Draft report","done":true,"priority":null,"due":null,"version":2}
t4 Ravi PATCH title, If-Match v1 -> 412 ETag "v2"
t6 Ravi retries with v2         -> 200 ETag "v3"  {"id":1,"title":"Final report","done":true,"priority":null,"due":null,"version":3}
--- the same race with PUT and no If-Match ---
Asha PUT done=true              -> 200 ETag "v2"  {"id":2,"title":"Draft report","done":true,"priority":null,"due":null,"version":2}
Ravi PUT his stale copy         -> 200 ETag "v3"  {"id":2,"title":"Final report","done":false,"priority":null,"due":null,"version":3}
Asha's done=true was silently lost: {"id":2,"title":"Final report","done":false,"priority":null,"due":null,"version":3}
```

Stricter APIs make `If-Match` **mandatory** for PUT and PATCH and answer **428 Precondition Required** when it's missing. That's one of the practice tasks.

## 12. Lists: filtering, keyset paging and query strings
> **In one line:** `GET /tasks?done=false&limit=3` returns at most 3 matching tasks plus a ready-made `next` link that continues *after the last id seen*, so pages stay correct even when tasks are added or deleted in between.
>
> **Picture:** a bookmark in a book: you continue from the bookmark, not from "page 40", so if someone tears out a page you neither skip nor repeat a chapter.

| Parameter | Rule | Default | Error |
|---|---|---|---|
| `done` | `true` or `false` | no filter | 400 `done must be true or false` |
| `after` | a whole number ≥ 0: only ids greater than this | 0 | 400 `after must be a whole number from 0 to any size` |
| `limit` | 1–100 | 20 | 400 `limit must be a whole number from 1 to 100` |

The service code is three lines: filter, take `limit`, and if more remain, the cursor is the last id on the page:

```java
List<Task> matching = repo.findAll().stream().filter(t -> done == null || t.done() == done).filter(t -> t.id() > after).toList(); // keyset: ids after the cursor
List<Task> page = matching.subList(0, Math.min(limit, matching.size())); // at most limit
Long next = matching.size() > limit ? page.get(page.size() - 1).id() : null; // more? then the cursor is the last id
```

In SQL (Day 2–3) the same page is `SELECT ... WHERE done = ? AND id > ? ORDER BY id LIMIT ?`. With an index on `(done, id)` that's a quick range scan, however deep the page. `OFFSET 100000` reads and throws away 100,000 rows first.

**Offset vs keyset when data changes:** the client reads page 1 (ids 1–3), then someone deletes task 2. Offset paging asks for "skip 3, take 3" and now skips task 4 forever. Keyset paging asks for "after id 3" and still gets 4, 5, 6.

```java
import java.net.URI;                                                             // addresses
import java.net.http.*;                                                          // HttpClient
import java.util.*;                                                              // Map, List

public class PagingDemo {                                                       // follow the next links; compare with offset paging
    static HttpClient c = HttpClient.newHttpClient();                           // one client
    static String base;                                                         // server address
    static HttpResponse<String> send(String method, String path, String body) throws Exception { // one request
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)); // request
        if (body != null) b.header("Content-Type", "application/json");         // JSON
        return c.send(b.build(), HttpResponse.BodyHandlers.ofString());         // send
    }                                                                           // end send
    static List<Object> ids(String json) {                                      // the ids on a page, via our own parser
        List<Object> out = new ArrayList<>();                                   // collected
        for (Object t : (List<?>) ((Map<?, ?>) TasksApi.Json.parse(json)).get("items")) out.add(((Map<?, ?>) t).get("id")); // each item's id
        return out;                                                             // ids
    }                                                                           // end ids
    public static void main(String[] args) throws Exception {                   // entry point
        var server = TasksApi.start(0); base = "http://127.0.0.1:" + server.getAddress().getPort(); // 127.0.0.1
        try {                                                                   // always stop
            for (int i = 1; i <= 8; i++) send("POST", "/tasks", "{\"title\":\"T" + i + "\",\"done\":" + (i % 3 == 0) + "}"); // ids 1-8; 3 and 6 are done
            String url = "/tasks?done=false&limit=2";                           // open tasks, 2 per page
            while (url != null) {                                               // follow next until null
                String body = send("GET", url, null).body();                    // one page
                Object next = ((Map<?, ?>) TasksApi.Json.parse(body)).get("next"); // the link
                System.out.println(url + " -> ids " + ids(body) + ", next " + next); // what we got
                url = (String) next;                                            // continue
            }                                                                   // end loop
            System.out.println("--- delete task 2 after reading page 1 (limit=3) ---"); // the moving-data case
            System.out.println("page 1: " + ids(send("GET", "/tasks?limit=3", null).body())); // 1, 2, 3
            send("DELETE", "/tasks/2", null);                                   // someone deletes 2
            System.out.println("keyset page 2 (after=3): " + ids(send("GET", "/tasks?after=3&limit=3", null).body())); // 4, 5, 6
            List<Object> all = ids(send("GET", "/tasks?limit=100", null).body()); // everything now
            System.out.println("offset page 2 (skip 3) would be: " + all.subList(3, Math.min(6, all.size())) + "  <- task 4 skipped"); // what OFFSET 3 returns
            System.out.println("after=+3 -> " + send("GET", "/tasks?after=+3", null).statusCode() + ", after=%2B3 -> " + send("GET", "/tasks?after=%2B3", null).statusCode()); // '+' means space in a query
        } finally { server.stop(0); }                                           // stop the server
    }                                                                           // end main
}                                                                               // end class
```

```text
/tasks?done=false&limit=2 -> ids [1, 2], next /tasks?done=false&after=2&limit=2
/tasks?done=false&after=2&limit=2 -> ids [4, 5], next /tasks?done=false&after=5&limit=2
/tasks?done=false&after=5&limit=2 -> ids [7, 8], next null
--- delete task 2 after reading page 1 (limit=3) ---
page 1: [1, 2, 3]
keyset page 2 (after=3): [4, 5, 6]
offset page 2 (skip 3) would be: [5, 6, 7]  <- task 4 skipped
after=+3 -> 400, after=%2B3 -> 200
```

The last line is a trap the random tests caught in *my own Python model*, not in the server. In a query string, `+` means a **space** (form encoding), so `after=+3` arrives as `" 3"` and is rightly rejected. A literal plus must be sent as `%2B`. The Java side was right; the model was wrong and had to be fixed.

Other list features real APIs add (and how they'd fit here):
- **Sorting:** `?sort=-priority,id` with an allow-list of sortable fields. Always end with a unique field (`id`) so the order is stable, and put the sort key into the cursor.
- **Opaque cursors:** base64 of `{"after":3}` instead of a raw id, so you can change the paging scheme later (a practice task).
- **Total counts:** `COUNT(*)` on every page is expensive on big tables, so many APIs omit it or estimate it.

## 13. Tests on the hand-made harness
> **In one line:** 25 tests in three groups (JSON, service without HTTP, real HTTP on localhost) run on our own `@Test`/`@BeforeEach`/`@AfterEach` annotations, with a fresh server per test so no test can leak state into another.
>
> **Picture:** a car inspection line with three stations: the parts on a bench, the engine on a stand, then the whole car on a test track.

JUnit isn't installed (and we don't download it), so `TasksApiTest.java` carries its own tiny version, the same idea as java-dsa Day 53:

```java
@Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface Test { }       // like JUnit's @Test
@Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface BeforeEach { } // like @BeforeEach
@Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface AfterEach { }  // like @AfterEach
HttpServer server; String base; final HttpClient http = HttpClient.newHttpClient(); // per-test state
@BeforeEach void startServer() throws Exception { server = TasksApi.start(0); base = "http://127.0.0.1:" + server.getAddress().getPort(); } // free port on localhost
@AfterEach void stopServer() { server.stop(0); }                            // always stopped, even after a failure
```

The runner finds methods with `@Test` by reflection, sorts them by name (a stable order), creates a **new instance per test** (JUnit does the same, so fields never carry over), runs before → test → after (after even when the test fails), prints PASS/FAIL, and exits with code 1 if anything failed, so a build script can stop.

| Group | Tests | What they pin down |
|---|---|---|
| `json_*` | 4 | nested values, escapes and surrogate pairs, error positions, exact writer output + round trip |
| `service_*` | 5 | defaults and trimming, all five errors at once, merge-patch nulls, stale version, cursor paging |
| `http_*` | 16 | 201 + Location + ETag, 304, 204 then 404, 404 problem, HEAD, 413, paging links, malformed JSON position, OPTIONS, 50 parallel POSTs, PATCH merge, 412, unknown paths, 415, 405 + Allow, bad query |

Two examples of the style. Each test checks one behaviour, and its name says what:

```java
@Test void service_reportsAllErrorsAtOnce() {                               // not just the first
    TasksApi.ApiException e = throwsEx(TasksApi.ApiException.class, () -> svc().create(TasksApi.Json.parse("{\"titel\":\"x\",\"done\":\"yes\",\"priority\":9,\"due\":\"2026-02-30\"}"))); // four mistakes
    eq(400, e.status); eq("[titel: unknown field, title: is required, done: must be true or false, priority: must be a whole number from 1 to 5, due: must be a date like 2026-12-31]", e.errors.stream().map(x -> x.get("field") + ": " + x.get("message")).toList().toString()); // five errors
}                                                                           // end test
@Test void http_parallelPostsGetDistinctIds() throws Exception {            // thread safety
    List<CompletableFuture<HttpResponse<String>>> fs = new ArrayList<>();   // in-flight requests
    for (int i = 0; i < 50; i++) fs.add(http.sendAsync(HttpRequest.newBuilder(URI.create(base + "/tasks")).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"title\":\"T\"}")).build(), HttpResponse.BodyHandlers.ofString())); // 50 at once
    Set<String> locations = new HashSet<>(); for (CompletableFuture<HttpResponse<String>> f : fs) locations.add(header(f.get(), "location")); // collect
    eq(50, locations.size());                                               // no duplicates, none lost
}                                                                           // end test
```

Run from the `backend` folder:

```bash
# not run: commands to type yourself in your own project folder (they compile into an out folder there)
javac -d out rest-lab/TasksApi.java rest-lab/TasksApiTest.java   # compile both
java -cp out TasksApiTest                                        # run; exit code 0 = all green
```

The real output (JDK 21, the whole run takes about 1.4 seconds):

```text
PASS http_badQueryParameterIs400
PASS http_conditionalGetReturns304
PASS http_deleteIs204Then404
PASS http_getMissingIs404Problem
PASS http_headIsGetWithoutBody
PASS http_hugeBodyIs413
PASS http_listPagesWithNextLink
PASS http_malformedJsonIs400WithPosition
PASS http_optionsListsAllowedMethods
PASS http_parallelPostsGetDistinctIds
PASS http_patchMergesFields
PASS http_postCreates201WithLocationAndEtag
PASS http_putWithStaleIfMatchIs412
PASS http_unknownPathsAre404
PASS http_wrongContentTypeIs415
PASS http_wrongMethodIs405WithAllow
PASS json_decodesEscapesAndUnicode
PASS json_parsesNestedValues
PASS json_rejectsBadInputWithPosition
PASS json_writesAndRoundTrips
PASS service_createsWithDefaults
PASS service_pagesWithCursor
PASS service_patchClearsOptionalButNotRequired
PASS service_reportsAllErrorsAtOnce
PASS service_staleVersionIsRejected
25 passed, 0 failed
```

What these tests *don't* prove: they check the cases someone thought of. Section 14 adds random testing for the cases nobody thought of, and it found two real issues (HEAD returning 405, and the 40 ms Nagle stall).

## 14. How it works inside: testing against a model, mutants, and the 40 ms stall
> **In one line:** compare the code with an independent, simpler description of the same rules on thousands of random inputs, plant bugs to prove the comparison can catch them, and measure, because the slowest part may be a socket setting rather than your code.
>
> **Picture:** checking a calculator by redoing random sums on paper, then deliberately breaking a key to make sure your checking would have noticed.

**1. Round-trip property: `parse(write(x))` must equal `x`.** This runs entirely in Java: random nested values go in, and the writer and parser must agree on every one:

```java
import java.util.*;                                                              // Random, collections

public class RoundTripDemo {                                                    // a property test for the JSON code
    static Random r = new Random(42);                                           // fixed seed: the same run every time
    static String str() {                                                       // a nasty random string
        String pool = "aZ \"\\/\n\t\u0001\u001fé₹😀";                           // quotes, escapes, controls, Unicode
        StringBuilder b = new StringBuilder(); int[] cps = pool.codePoints().toArray(); // whole code points, so no half emoji
        for (int i = r.nextInt(6); i > 0; i--) b.appendCodePoint(cps[r.nextInt(cps.length)]); // up to 5 code points
        return b.toString();                                                    // done
    }                                                                           // end str
    static Object value(int depth) {                                            // a random JSON value
        int k = depth > 3 ? r.nextInt(5) : r.nextInt(7);                        // no deep nesting forever
        switch (k) {                                                            // pick a kind
            case 0: return null;                                                // null
            case 1: return r.nextBoolean();                                     // boolean
            case 2: return r.nextLong();                                        // any long, including negatives
            case 3: return Math.round(r.nextDouble() * 1e6) / 1e3;              // a decimal such as 123.456
            case 4: return str();                                               // string
            case 5: { List<Object> l = new ArrayList<>(); for (int i = r.nextInt(4); i > 0; i--) l.add(value(depth + 1)); return l; } // array
            default: { Map<String, Object> m = new LinkedHashMap<>(); for (int i = r.nextInt(4); i > 0; i--) m.put(str() + i, value(depth + 1)); return m; } // object, unique keys
        }                                                                       // end switch
    }                                                                           // end value
    public static void main(String[] args) {                                    // entry point
        int trials = 20_000, ok = 0; long chars = 0;                            // counters
        for (int t = 0; t < trials; t++) {                                      // many random values
            Object v = value(0); String text = TasksApi.Json.write(v); chars += text.length(); // write
            if (Objects.equals(v, TasksApi.Json.parse(text))) ok++;             // parse back and compare
            else System.out.println("MISMATCH: " + text);                       // would show a counterexample
        }                                                                       // end loop
        System.out.println(ok + "/" + trials + " values survived write -> parse unchanged (" + chars + " characters of JSON)"); // result
    }                                                                           // end main
}                                                                               // end class
```

```text
20000/20000 values survived write -> parse unchanged (298726 characters of JSON)
```

A round trip only proves the writer and parser agree *with each other*. Both could share a misunderstanding of JSON. So the parser was also compared with **Python's `json` module** on 15,000 random documents (3 seeds × 5,000). About a quarter were deliberately broken (trailing commas, a deleted quote, `NaN`, duplicate keys and so on). The result: **15,000/15,000 agreed**. Every valid document was re-written identically, and every broken one was rejected by both.

The first run reported 2 differences, and both were in my *test harness*, not the parser. A mutation had cut a `\ud83d\ude00` escape in half, leaving a lone surrogate (half an emoji). Both parsers accepted it, but Java's `getBytes(UTF_8)` (and even `UTF_16BE`) silently turns a lone surrogate into `?` or `U+FFFD`. Printing the raw `char` codes in hex made the comparison lossless. Lesson: when a test fails, suspect the test's plumbing too.

**2. Model-based testing of the whole API.** A Python script (`scratch/backend/d07/model.py`, about 200 lines) describes the rules independently: a dictionary of tasks, a counter, and one function per endpoint with the same validation order, messages and status codes. Then:
1. It generates 300 random sequences of 5–40 requests: valid and invalid POSTs, PUTs and PATCHes with good, stale or malformed `If-Match`, GETs with `If-None-Match`, list queries with odd parameters, DELETE, HEAD, OPTIONS, wrong methods and wrong URLs.
2. A small Java client replays each sequence against a **fresh** `TasksApi` server on 127.0.0.1.
3. The script compares status, `ETag`, `Location`, `Allow` and the exact body for every request. Only the position text inside "Malformed JSON" details is masked, since part 1 already covers the parser.

| Seed | Requests | Match | Differ |
|---|---|---|---|
| 1 | 6,846 | 6,846 | 0 |
| 2 | 6,746 | 6,746 | 0 |
| 3 | 7,104 | 7,104 | 0 |

The mix per run was roughly 820 × 200, 570 × 201, 250 × 204, 20 × 304, 3,200 × 400, 1,580 × 404, 60 × 405, 50 × 412 and 320 × 415. Errors dominate on purpose, because that's where bugs hide.

What the comparison found along the way:
- **`+` in a query string is a space.** The model read `after=+2` as 2, but Java's `URLDecoder` (correctly) made it `" 2"` and answered 400. That was a model bug, fixed in the model.
- **HEAD answered 405.** HTTP says HEAD must work wherever GET does. That was a server bug, fixed in `TasksApi` with two new tests, and the model now sends HEAD and OPTIONS too.
- **The generator was too gentle at first** (see mutant c below).

**3. Mutants: does the check actually catch bugs?** A test suite that never fails is suspicious. I planted one bug at a time in a *copy* of `TasksApi.java` and re-ran 100 sequences:

| Mutant | Planted bug | Differences found |
|---|---|---|
| a | keyset uses `id >= after` instead of `>` (repeats the last item of the previous page) | 7 |
| b | `replace` forgets to bump the version | 39 |
| c | PATCH ignores `null` instead of clearing the field | 0 at first → 6 after the generator sent more `{"priority":null}` patches |
| d | HEAD handled as its own method again | 43 |

Mutant c is the important one. The first generator almost never sent `null` to a task that *had* a priority, so the bug was invisible. Random testing is only as good as its generator, and mutants are how you find out.

**4. The 40 ms stall: Nagle's algorithm meets delayed ACK.** During model testing, 1,163 requests took **49.5 s**, about 43 ms each, on localhost. With `-Dsun.net.httpserver.nodelay=true` the same run took **4.0 s**. Measured per request:

| Request (40 each) | Default | `nodelay=true` |
|---|---|---|
| POST create | 51.4 ms | 9.3 ms |
| GET one task | 47.0 ms | 3.3 ms |
| GET 404 | 47.4 ms | 3.2 ms |
| GET list | 46.5 ms | 3.1 ms |
| DELETE 404 | 46.2 ms | 2.9 ms |
| GET → 304 (no body) | 3.6 ms | |

Why: the JDK server writes the response **headers** and the **body** as two small writes. **Nagle's algorithm** (on by default for TCP) holds a small packet back while an earlier one is still unacknowledged. The client uses **delayed ACK** (it waits up to about 40 ms, hoping to piggyback the ACK on data). So the body waits for an ACK that is itself waiting. The bodyless 304 proves it: with no second write, there's no stall. `TCP_NODELAY` turns Nagle off for the socket. The JDK server reads the `sun.net.httpserver.nodelay` property once, when the first server starts, which is why `TasksApi.start` sets it before creating anything.

This program shows the effect with a plain JDK server, so it doesn't depend on the lab. It runs the same measurement in two child JVMs, one with the property and one without, and prints a classification rather than raw milliseconds, because exact times vary by machine:

```java
import com.sun.net.httpserver.HttpServer;                                       // plain JDK server
import java.net.*;                                                               // addresses
import java.net.http.*;                                                          // HttpClient
import java.util.*;                                                              // List

public class NagleDemo {                                                        // measures with and without TCP_NODELAY
    public static void main(String[] args) throws Exception {                   // parent or child
        if (args.length > 0) { child(); return; }                               // child mode: measure and print
        for (boolean nodelay : new boolean[]{false, true}) {                    // two runs
            List<String> cmd = new ArrayList<>(List.of(Path.java(), "-cp", System.getProperty("java.class.path"))); // same JDK, same classes
            if (nodelay) cmd.add("-Dsun.net.httpserver.nodelay=true");           // the switch
            cmd.addAll(List.of("NagleDemo", "child"));                          // run the child
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start(); // start it
            String[] ms = new String(p.getInputStream().readAllBytes()).trim().split(" "); p.waitFor(); // "withBody noBody"
            double body = Double.parseDouble(ms[0]), none = Double.parseDouble(ms[1]); // averages in ms
            System.out.printf("%-14s with body: %-5s  without body: %s%n", nodelay ? "nodelay=true" : "default", body >= 25 ? "SLOW" : "fast", none >= 25 ? "SLOW" : "fast"); // classification
        }                                                                       // end loop
    }                                                                           // end main
    static void child() throws Exception {                                      // one JVM, one setting
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // 127.0.0.1, free port
        s.createContext("/body", ex -> { byte[] b = "{\"ok\":true}".getBytes(); ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close(); }); // headers, then body
        s.createContext("/none", ex -> { ex.sendResponseHeaders(204, -1); ex.close(); }); // headers only
        s.start();                                                              // running
        try {                                                                   // always stop
            HttpClient c = HttpClient.newHttpClient(); String base = "http://127.0.0.1:" + s.getAddress().getPort(); // client
            StringBuilder out = new StringBuilder();                            // results
            for (String path : new String[]{"/body", "/none"}) {                // both kinds
                c.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()); // warm up
                long t0 = System.nanoTime(); int n = 30;                        // timer
                for (int i = 0; i < n; i++) c.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()); // keep-alive requests
                out.append((System.nanoTime() - t0) / 1e6 / n).append(' ');     // average ms
            }                                                                   // end loop
            System.out.println(out.toString().trim());                          // "withBody noBody"
        } finally { s.stop(0); }                                                // stop the server
    }                                                                           // end child
    static final class Path { static String java() { return ProcessHandle.current().info().command().orElse("java"); } } // this JVM's java binary
}                                                                               // end class
```

```text
default        with body: SLOW   without body: fast
nodelay=true   with body: fast   without body: fast
```

The general lessons:
- **Measure before you optimise.** No amount of tuning `TaskService` would have found this; the time was spent waiting in the network stack.
- **Localhost isn't free of TCP behaviour.** Loopback still runs TCP with its ACK rules.
- **Real servers (Tomcat, Netty, Jetty) set `TCP_NODELAY` by default**, which is one reason they feel faster than a naive server. When an HTTP call takes ~40 ms for no reason, suspect Nagle plus delayed ACK first.

## 15. Common mistakes
> **In one line:** most bugs in hand-made (and framework) REST APIs are the same dozen: wrong status codes, partial validation, leaky errors, unbounded input and lost updates.
>
> **Picture:** the potholes on a road you drive every day: once you know where they are, you steer around them without thinking.

| Mistake | What goes wrong | Fix used today |
|---|---|---|
| Returning 200 with `{"error":...}` | Clients, proxies and monitoring think it worked | Real status codes + problem+json |
| Stopping at the first validation error | The client needs one round trip per mistake | Collect every error, then throw once |
| Business rules in the controller | A CLI or queue consumer skips them | Rules in `TaskService` only |
| Exposing the storage object directly | Every new column leaks into the API | `toJson()` decides the public shape |
| `readAllBytes()` on the request body | One client can exhaust memory | `readNBytes(MAX_BODY + 1)` → 413 |
| Trusting `Content-Type` blindly, or ignoring it | Form posts parsed as JSON, odd errors | 415 unless JSON (or merge-patch for PATCH) |
| PUT treated as "update what was sent" | Fields silently kept, or silently wiped, against the contract | PUT = full replace with defaults; PATCH = merge |
| No version check on updates | Lost updates when two clients edit | `ETag` + `If-Match` → 412 |
| Offset paging on changing data | Items skipped or repeated between pages | Keyset `after=id` and a `next` link |
| Accepting duplicate JSON keys | Two parsers can disagree about the value: a security bug | Reject them |
| Stack traces or SQL in error bodies | Leaks internals to attackers | Generic 500; details in the log only |
| Forgetting HEAD and OPTIONS | Breaks HTTP's rules (HEAD must work where GET does) | HEAD = GET minus body; OPTIONS → 204 + `Allow` |
| Length checks with `String.length()` | An emoji counts as 2; cutting at a fixed index splits it | Decide the unit; cut by code points |
| `+` in query strings | It decodes to a space | Encode a literal plus as `%2B` |
| Leaving Nagle on in a small server | ~40 ms extra per response | `TCP_NODELAY` (the JDK property) |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check routes, input, rules, output, concurrency, limits and tests for every endpoint, not just the happy path.
>
> **Picture:** a pre-flight checklist taped next to the keyboard.

- [ ] **Routes:** exact path matching (prefix contexts!), ids validated by shape, 404 for unknown URLs, 405 + `Allow` for wrong methods, HEAD and OPTIONS work.
- [ ] **Input:** `Content-Type` checked (415), body size capped (413), JSON syntax errors → 400 with a position, body must be an object, duplicate keys rejected.
- [ ] **Validation:** unknown fields, required fields, types (string vs number vs boolean), ranges, real dates, trimming, length units; all errors reported at once in a fixed order.
- [ ] **PUT vs PATCH:** PUT replaces with defaults; PATCH merges; `null` meaning documented; required fields can't be removed.
- [ ] **Output:** 201 + `Location` + `ETag` on create; 204 means no body; `Content-Type` with charset; a stable field order; no internal fields.
- [ ] **Errors:** one problem+json shape; 500 hides details and logs one line; the order of checks is defined and tested.
- [ ] **Concurrency:** the repository is thread-safe; versions bump on every save; `If-Match` → 412 with the current `ETag`; 50 parallel creates give 50 distinct ids.
- [ ] **Lists:** filters validated, `limit` capped, keyset cursor, `next` link (and `null` on the last page).
- [ ] **Server:** bound to 127.0.0.1 in development, `TCP_NODELAY` on, an executor chosen deliberately (virtual threads here), stopped cleanly.
- [ ] **Tests:** unit (JSON, service), HTTP (every status code in the contract), random/model tests, and at least one planted bug to prove the tests can fail.

## 17. Interview questions with answers
> **In one line:** these test whether you understand what a framework does for you; answer with today's code in mind.
>
> **Picture:** a mechanic's apprenticeship exam: not "which button", but "what happens inside when you press it".

1. **Why separate controller, service and repository?** Each has one reason to change: HTTP details, business rules, storage. The service can be tested and reused without HTTP (a CLI, a queue consumer), and the repository can switch from memory to JDBC to JPA without touching the rules. Spring formalises this as `@RestController`, `@Service` and `@Repository`.
2. **Where does validation belong?** Syntax and transport checks (media type, size, JSON syntax) belong in the controller. Business validation belongs in the service, so every entry point gets it. Database constraints (unique, not null, foreign keys) stay as the last line of defence for races.
3. **PUT vs PATCH, and what does `null` mean in each?** PUT replaces the whole resource: missing fields get defaults, and it's idempotent. A JSON Merge Patch sends only the changes: a missing field is untouched and `null` removes the field. JSON Patch (RFC 6902) is the alternative: a list of operations (`add`, `remove`, `replace`, `test`).
4. **How do you prevent lost updates in a REST API?** Optimistic locking: a version per resource, sent as an `ETag`; clients send `If-Match`; the server saves only if the version still matches (in SQL, `UPDATE ... WHERE id=? AND version=?`), otherwise 412. It can be required with 428.
5. **400 vs 422 for validation errors?** 400 is "bad request" in general. 422 says the syntax was fine but the content breaks the rules. Both are accepted; consistency and a structured error body matter more. Spring's default for `@Valid` failures is 400.
6. **What should a 500 response contain?** A generic message, maybe a request or correlation id, and nothing internal. The exception with its stack trace goes to the logs.
7. **How would you implement pagination for a large, changing table?** Keyset/cursor paging: `WHERE (sort_key, id) > (?, ?) ORDER BY sort_key, id LIMIT ?` with an index. Return an opaque `next` cursor, cap `limit`, and avoid `OFFSET` on deep pages (slow, and items shift when data changes).
8. **How does JSON become a Java object in Spring?** An `HttpMessageConverter` (Jackson's `MappingJackson2HttpMessageConverter`) reads the body using the `Content-Type` and maps it to the parameter type of the `@RequestBody`. Today's `Json.parse` + `validate` + `fromMap` is that step done by hand.
9. **Why reject duplicate keys in JSON?** The spec doesn't define which value wins, and parsers differ (first vs last). If a gateway and a service disagree, an attacker can smuggle values past checks. Jackson can be configured to reject them (`STRICT_DUPLICATE_DETECTION`).
10. **Is POST idempotent? How do you make creates safe to retry?** No: two POSTs create two resources. Use an `Idempotency-Key` header stored with the response (a practice problem), or let the client choose the id and use `PUT /tasks/{uuid}`.
11. **How do you test a REST API?** Unit-test the service and the parsing; run HTTP tests against a real server on a random local port (Spring: `@SpringBootTest(webEnvironment = RANDOM_PORT)` or `MockMvc`); add contract tests; add property or model-based tests for the rules; plant a bug once to check the suite would catch it.
12. **What's the difference between 404 and 405 for `/tasks`?** 404: no resource at that URL. 405: the URL exists but doesn't support that method, and the response must list what it does support in `Allow`.
13. **Why did responses take 40 ms on localhost, and how would you diagnose it?** Nagle's algorithm on the server delays the second small write (the body) until the first is ACKed, while the client delays its ACK by up to 40 ms. Diagnose by timing bodyless vs body responses, or with a packet capture; fix with `TCP_NODELAY`.
14. **What is a DTO and why not return the entity?** A Data Transfer Object is the public shape of the API. Returning entities leaks internal fields, couples the API to the schema, and with JPA can trigger lazy-loading or infinite recursion in serialisation.

## 18. Scenario-based questions
> **In one line:** situations from real projects where today's design choices decide the outcome.
>
> **Picture:** the incident channel on a Monday morning.

1. **A mobile client sends `{"title":"x","priority":null}` with PUT and complains the due date vanished.** That's correct PUT semantics: fields not sent reset. Either the client must send the whole task, or it should use PATCH with only the changed fields. Document this in the API contract table.
2. **Support reports "my changes disappeared" after two people edited the same task.** Clients don't send `If-Match`, so the server falls back to last write wins. Make `If-Match` mandatory for PUT/PATCH (428 when missing), and have the UI reload and show a merge prompt on 412.
3. **A client pages through `/tasks?offset=...` while another process archives old tasks, and some tasks are never processed.** Offset paging skips items when earlier rows disappear. Switch to keyset paging (`after=lastId`) and follow the server's `next` link.
4. **A load test shows 45 ms per request even for trivial GETs on the same host.** Bodyless responses are fast and responses with a body are slow, which is the Nagle + delayed-ACK signature. Enable `TCP_NODELAY` (`-Dsun.net.httpserver.nodelay=true` for the JDK server; mainstream servers do it by default).
5. **Security finds that `{"role":"user","role":"admin"}` passes the gateway check but the service grants admin.** The two JSON parsers handle duplicate keys differently. Reject duplicates in every parser (Jackson: `STRICT_DUPLICATE_DETECTION`), and validate in the service, not only at the edge.
6. **An attacker sends a 2 GB request body and the service runs out of memory.** The body was read fully before any check. Cap the size: the web server's max request size, plus `readNBytes(limit + 1)` → 413 in custom code. Also cap JSON nesting depth.
7. **A client library retries `POST /tasks` and can't find the new task's id in the 201 response.** The API returns an empty body and no `Location`. Return `Location: /tasks/{id}` (and the created task as the body).
8. **An API gateway turns every 405 into a 500 because the response "violates the spec".** The service returned 405 without an `Allow` header. Add it; frameworks such as Spring do this for you.
9. **A partner integration gets 412 on every update even though they echo back the ETag.** The server sends a weak ETag (`W/"..."`), and `If-Match` uses strong comparison, so it never matches. Send strong ETags for resources that clients update.
10. **A nightly job paging with `offset` skips some tasks whenever the archiver runs at the same time.** Rows deleted before the current offset shift everything forward. Switch to keyset paging (`WHERE id > :last ORDER BY id LIMIT n`).
11. **A client sends `?status=open&status=done` and gets only done tasks.** The server keeps the last value. Decide the contract (OR is common), implement it, and document it, or return 400 for duplicates.
12. **A front-end shows "undefined" for errors after the backend moved to RFC 9457.** The client read a custom `message` field. Map `title` and `detail` (and an `errors` extension for field errors) and ignore unknown members.

## 19. Practice tasks
> **In one line:** the practice set has ten verified exercises on today's building blocks; the extensions below grow the lab itself.
>
> **Picture:** the workbench exercises after a woodworking demo: first the guided pieces, then your own project.

The [Day 7 practice set](day-07-practice-problems.md) has 10 problems with tested solutions: JSON string escaping, a flat JSON parser, payload validation, RFC 7396 merge patch, opaque cursors, a sort allow-list, query filters, a route table with 404/405, an idempotency-key store, and `If-Match` sequences with 412/428.

Extensions to `rest-lab/TasksApi.java` (copy it first):
1. Make `If-Match` mandatory for PUT and PATCH and answer 428 Precondition Required when it's missing. Add tests for both.
2. Add a `JdbcTaskRepository` using Day 5's code (`UPDATE ... WHERE id=? AND version=?`, checking the update count). The service and controller shouldn't change at all, which is the test that the layering works.
3. Add `?sort=priority,-id` with an allow-list, and put the sort key into an opaque cursor.
4. Add `Idempotency-Key` support to `POST /tasks`: the same key and same body return the stored response; the same key with a different body → 422.
5. Add a request log line (method, path, status, milliseconds) using a `Filter` on the `HttpContext`. That's the shape of Spring's interceptors (Day 10).

## 20. Quick revision
> **In one line:** a REST API is a contract (URLs, methods, status codes, JSON shapes) kept by three layers, protected by validation, versions and limits, and proven by tests that can fail.
>
> **Picture:** the one-page summary card you read on the bus before the interview.

- **Layers:** controller (HTTP only) → service (rules, validation; no HTTP) → repository (storage); wired by constructor injection in `start()` (Spring does it on Day 9).
- **JSON by hand:** a cursor parser that dispatches on the first character; strict about commas, leading zeros, escapes and control characters; rejects duplicate keys; the writer escapes `" \ ` and controls. Verified: 20,000 round trips and 15,000 documents vs Python.
- **Validation:** collect every error, in a fixed order; trim; exact types; real dates; unknown fields are errors; PATCH can't null `title`/`done`.
- **Errors:** problem+json (`type`, `title`, `status`, `detail`, `instance`, `errors`); 400 / 404 / 405 + `Allow` / 412 + `ETag` / 413 / 415 / 500 generic.
- **Status codes:** 201 + `Location` + `ETag`, 200, 204, 304 on `If-None-Match`, HEAD = GET minus body, OPTIONS = 204 + `Allow`.
- **PUT vs PATCH:** full replace with defaults vs merge patch where `null` removes; `If-Match` → 412 stops lost updates.
- **Lists:** `done` filter, keyset `after`, capped `limit`, a `next` link; `+` in a query is a space.
- **Testing:** 25 harness tests; a model check (20,696 requests, 0 differences); mutants prove the check can fail; a weak generator hid one bug.
- **Performance:** Nagle + delayed ACK costs ~40 ms per response with a body; `TCP_NODELAY` fixes it.

---

**Next:** [Day 7 practice problems](day-07-practice-problems.md), then [Day 8: Maven, Gradle and project structure](day-08-maven-gradle-basics.md).

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 7's status codes and headers matched RFC 9110 and RFC 9457 (problem details); the audit adds API-contract corners and a run that shows offset paging skipping rows while keyset paging doesn't.
>
> **Picture:** reading a queue of numbered tickets while people at the front leave: "skip the first 3" lands somewhere new each time, "start after ticket 3" doesn't.

**More corners:**
- **`201 Created` should carry `Location`** with the new resource's URL (RFC 9110 §15.3.2); clients and tests can follow it instead of guessing the id.
- **`application/problem+json` (RFC 9457, which replaced RFC 7807)** defines `type`, `title`, `status`, `detail` and `instance`; extra members such as `errors` are allowed and clients must ignore ones they don't know.
- **`405 Method Not Allowed` must include an `Allow` header** listing the methods the resource supports (RFC 9110 §15.5.6).
- **`415 Unsupported Media Type` vs `406 Not Acceptable`:** 415 is "I can't read what you sent" (`Content-Type`); 406 is "I can't produce what you asked for" (`Accept`).
- **`412 Precondition Failed` vs `428 Precondition Required`:** 412 when `If-Match` doesn't match; 428 (RFC 6585) when the server demands `If-Match` and the client sent none.
- **Weak ETags (`W/"v3"`)** mean "semantically equal"; `If-Match` requires the strong comparison, so a weak ETag never satisfies it (RFC 9110 §13.1.1).
- **Duplicate query parameters** (`?status=open&status=done`) are legal; decide whether they mean OR, the last one wins, or `400`, and document it.

**Internals, run on JDK 21:** two clients page through 10 tasks, 3 per page, while an archiver deletes tasks 1 and 2 between page 1 and page 2.

```java
import java.util.*;                                                             // List, ArrayList, TreeSet
import java.util.stream.*;                                                      // Collectors

public class PagingUnderDeletes {                                               // offset vs keyset paging while rows disappear
    public static void main(String[] args) {                                    // entry point
        TreeSet<Integer> tasks = new TreeSet<>();                               // task ids, sorted like ORDER BY id
        for (int i = 1; i <= 10; i++) tasks.add(i);                             // ids 1..10
        int size = 3, offset = 0; Integer after = null;                         // page size, offset cursor, keyset cursor
        List<Integer> seenOffset = new ArrayList<>(), seenKeyset = new ArrayList<>(); // what each client processed
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Page | Tasks left | Offset client gets | Keyset client gets |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        for (int page = 1; page <= 4; page++) {                                 // four page requests each
            List<Integer> all = new ArrayList<>(tasks);                         // current table contents
            List<Integer> byOffset = all.stream().skip(offset).limit(size).toList(); // LIMIT 3 OFFSET n
            final Integer cursor = after;                                       // effectively final copy for the lambda
            List<Integer> byKeyset = all.stream().filter(id -> cursor == null || id > cursor).limit(size).toList(); // WHERE id > ? LIMIT 3
            System.out.println("| " + page + " | " + all.size() + " | " + byOffset + " | " + byKeyset + " |"); // one row
            seenOffset.addAll(byOffset); seenKeyset.addAll(byKeyset);           // process the pages
            offset += size;                                                     // next offset
            if (!byKeyset.isEmpty()) after = byKeyset.get(byKeyset.size() - 1); // next keyset cursor = last id seen
            if (page == 1) { tasks.remove(1); tasks.remove(2); }               // the archiver runs after page 1
        }
        List<Integer> missed = IntStream.rangeClosed(3, 10).boxed().filter(id -> !seenOffset.contains(id)).toList(); // tasks still present but never seen
        System.out.println("offset client never saw: " + missed);              // skipped rows
        System.out.println("keyset client saw every remaining task: " + seenKeyset.containsAll(IntStream.rangeClosed(3, 10).boxed().toList())); // true
    }
}
```

```text
== DR1
| Page | Tasks left | Offset client gets | Keyset client gets |
|---|---|---|---|
| 1 | 10 | [1, 2, 3] | [1, 2, 3] |
| 2 | 8 | [6, 7, 8] | [4, 5, 6] |
| 3 | 8 | [9, 10] | [7, 8, 9] |
| 4 | 8 | [] | [10] |
offset client never saw: [4, 5]
keyset client saw every remaining task: true
```

**Dry run 4: paging while tasks 1 and 2 are archived after page 1** (copied from the output above)

| Page | Tasks left | Offset client gets | Keyset client gets |
|---|---|---|---|
| 1 | 10 | [1, 2, 3] | [1, 2, 3] |
| 2 | 8 | [6, 7, 8] | [4, 5, 6] |
| 3 | 8 | [9, 10] | [7, 8, 9] |
| 4 | 8 | [] | [10] |

Reading it: after the delete, "skip 3" jumps over two tasks that slid forward into the already-read range, so the offset client never processes them. The keyset client asks for "ids after the last one I saw", which doesn't depend on how many rows came before. Keyset paging needs a unique, ordered key (add `id` as a tie-breaker when sorting by date).

**Dry run 5: picking the error status for a bad request**

| Request problem | Status | Must include |
|---|---|---|
| `DELETE /tasks` (collection doesn't allow it) | 405 | `Allow: GET, POST` |
| Body is `text/plain` | 415 | the accepted types in `detail` (and `Accept-Post`/`Accept-Patch` if you use them) |
| `Accept: application/xml` only | 406 | nothing extra, a problem body is fine |
| `PUT` without `If-Match` when it's required | 428 | how to get the ETag |
| `PUT` with a stale `If-Match` | 412 | nothing extra; the client re-reads |
