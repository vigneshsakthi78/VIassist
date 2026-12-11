# Dev Essentials Day 13: GraphQL (schema and types, queries, arguments, aliases, variables, fragments, directives, unions, mutations, how execution works, null bubbling and partial errors, the N+1 problem and DataLoader, hostile queries and limits, caching, security, and GraphQL in Spring Boot)

**Goal:**
- Understand **GraphQL**: one endpoint where the **client says exactly which fields it wants**, checked against a typed **schema**, answered by **resolvers**.
- Read and write schemas (types, non-null `!`, lists, enums, input types, unions, interfaces) and queries (arguments, aliases, variables, fragments, `@include`/`@skip`, `__typename`).
- Know how an engine executes a query (field collection, merging, resolvers, completion), how **errors and nulls** work (HTTP 200 with an `errors` list; null bubbles to the nearest nullable field), and what validation rejects.
- Fix the **N+1 problem** with batching (DataLoader), and protect a server from deep and huge queries.
- Ready for: "GraphQL vs REST?", "What is a resolver?", "What is the N+1 problem in GraphQL and how do you fix it?", "How are errors returned?", "How do you cache GraphQL?", "How do you secure it against expensive queries?", "Query vs mutation vs subscription?", "What are fragments for?".

**How this relates to the others:** [Day 12](day-12-grpc-and-protobuf.md) is gRPC, the other alternative to REST; [Day 10](day-10-sql-tuning-with-explain.md) explains why many small queries hurt (the N+1 problem in Section 6 is the same issue as in JPA); the [backend track](../backend/INDEX.md) covers REST and JPA's N+1.

**How this was verified, honestly:**
- **The real reference engine:** **graphql-core 3.3.2** (the Python port of graphql-js, the reference implementation), installed in a throwaway virtual environment under `/tmp` and deleted afterwards. The schema is `dms.graphql` below; resolvers serve 3 vessels and 8 documents from memory and **log every "database" call**, so the N+1 counts are real counts.
- `gqllab.py`: 8 sections of real queries, errors, validation, introspection and hostile queries; same output on 6 runs (md5 `2a005f5f`); the pasted output is a 7th run.
- `GqlLab` is one Java file with **no libraries**: a lexer, a parser, field collection with fragments, directives and merging, execution with resolvers, and a depth count. Same output on 6 runs (md5 `15bf1f97`); the pasted output is a 7th run.
- **Independent check** (`xcheck.py`, seed 2313): **3,000 random valid queries** (named and inline fragments, directives, aliases, repeated keys that must merge, unions, input objects, nulls), run by Java and by **real graphql-core**: the JSON data, the number of resolver calls and the query depth were compared: **0 differ**. A test of the test spoils 30 answers and it counts exactly **30**.
- **Not run on the box, from memory:** Spring for GraphQL, graphql-java and its instrumentations, Apollo, federation, persisted queries, subscriptions over WebSockets, and HTTP caching details. Those parts are labelled.
- **What I changed after a run, disclosed:**
  - The first `gqllab.py` run crashed in Section 7: my introspection query didn't nest `ofType` deep enough for `[String!]!` (4 levels); I added a level. In the same run the search and mutation resolvers didn't log a call (they showed 0 DB calls); I added the log lines.
  - The first `xcheck.py` generator recursed forever (fragments inside fragments); I gave each query a budget of 4 fragments. It also generates some queries that the real engine rejects (164: "Fragment 'F0' is never used", because a union selection keeps only some of its generated parts); they are skipped, counted and named in the output, which is itself a lesson: **unused fragments are a validation error**.
  - I moved `gqllab.py`'s demo into a `main()` so `xcheck.py` could import its schema and resolvers; the demo output didn't change (same md5 before and after).

---

## 1. Words you need today
> **In one line:** a GraphQL server publishes a **schema** (what can be asked), clients send a **query** (what they want this time), and **resolvers** (functions per field) fetch the answer, shaped exactly like the query.
>
> **Picture:** a restaurant where you don't order "combo 3" (REST's fixed responses) but tick the exact items on a menu; the kitchen (resolvers) prepares each ticked item, and the plate comes back laid out like your ticks.

- **GraphQL:** a query language for APIs and a runtime that answers it (from Facebook, 2012 internally, open since 2015, from memory). Usually served at **one endpoint** (`POST /graphql`).
- **Schema / SDL (Schema Definition Language):** the typed description of the API (`type Doc { id: Int! ... }`).
- **Object type**, **field**, **scalar** (`Int`, `Float`, `String`, `Boolean`, `ID`, plus custom scalars like `DateTime`), **enum**, **input type** (an object you can pass as an argument), **union** (one of several object types), **interface** (shared fields that object types implement).
- **`!` (non-null):** the field never returns null; `[Doc!]!` = a non-null list of non-null documents.
- **Operation:** `query` (read), `mutation` (write, root fields run one after another), `subscription` (a stream of events, usually over WebSockets).
- **Selection set:** the `{ ... }` of fields you ask for; every object field needs one, every scalar field must not have one.
- **Argument:** `doc(id: 101)`. **Alias:** `a: doc(id: 101)` renames the result key. **Variable:** `$id`, declared in the operation and sent as JSON beside the query.
- **Fragment:** a reusable named selection (`fragment Card on Doc { id title }`, used as `...Card`); **inline fragment:** `... on Vessel { name }`, used for unions and interfaces.
- **Directive:** an annotation on a field or fragment: `@include(if: $x)`, `@skip(if: $x)`, `@deprecated` in the schema.
- **Resolver:** the function that produces one field's value from its parent object, arguments and context. **Default resolver:** reads the property with the field's name.
- **Introspection:** querying the schema itself through `__schema`, `__type` and `__typename`.
- **N+1 problem:** one query for a list, then one more query per item for a related field. **DataLoader:** a per-request helper that collects keys and loads them in one batch.
- **Validation:** checks a query against the schema before running it (unknown fields, missing arguments, wrong types, conflicting fields, unused fragments...).

## 2. GraphQL vs REST (and gRPC)
> **In one line:** REST gives fixed resources at many URLs; GraphQL gives one typed graph where each client takes exactly the shape it needs, at the cost of harder caching and the need to guard against expensive queries.
>
> **Picture:** REST is a set of ready-made lunch boxes; GraphQL is a buffet with a plate you fill yourself, which is great until someone piles the whole buffet on one plate.

| | REST | GraphQL | gRPC (Day 12) |
|---|---|---|---|
| Endpoints | many URLs | one (`/graphql`) | one per method (`/pkg.Service/Method`) |
| Response shape | fixed by the server | chosen by the client | fixed by the `.proto` |
| Over-fetching (fields you don't need) | common | none | some |
| Under-fetching (extra round trips) | common (`/docs`, then `/vessels/1`...) | none: nested fields in one request | per method |
| Types | optional (OpenAPI) | always (the schema) | always (`.proto`) |
| HTTP caching | easy (GET + URL) | hard (POST, one URL): needs persisted queries or client caches | none |
| Errors | HTTP status codes | HTTP 200 + an `errors` list (Section 5) | status codes in trailers |
| Versioning | `/v1`, `/v2` | evolve one schema, `@deprecated` old fields | new package |
| Best for | public APIs, simple CRUD, caching | many different clients (web, mobile, partners) over one rich data graph, a BFF | internal service-to-service |

- **Use GraphQL** when several frontends need different slices of the same data (a web portal shows a document with its vessel and approvals; a mobile app shows only titles) and you don't want a new REST endpoint for every screen.
- **Don't** use it for file uploads and downloads (use a URL, [Day 3](day-03-aws-essentials-for-backend-developers.md) presigned S3), simple internal services, or heavily cached public content.

## 3. The schema
> **In one line:** types and fields with `!` for "never null", lists in brackets, enums, inputs for arguments, unions for "one of these"; `Query` and `Mutation` are the entry points.
>
> **Picture:** the menu card: every dish (field), what it comes with (its type), which ones are always served (`!`), and the options you may choose (arguments).

The schema used all day (`dms.graphql`):

```graphql
"A ship in the fleet"
type Vessel {
  id: Int!
  name: String!
  imo: String                       # nullable: not every vessel has one recorded
  docs(status: Status): [Doc!]!
}
"A certificate or drawing in the DMS"
type Doc {
  id: Int!
  title: String!
  status: Status!
  pages: Int
  tags: [String!]!
  vessel: Vessel!
}
enum Status { DRAFT APPROVED EXPIRED }
union SearchResult = Doc | Vessel
input DocFilter { status: Status, minPages: Int = 0 }
type Query {
  doc(id: Int!): Doc
  docs(first: Int = 10, filter: DocFilter): [Doc!]!
  vessel(id: Int!): Vessel
  vessels: [Vessel!]!
  search(text: String!): [SearchResult!]!
}
type Mutation {
  approveDoc(id: Int!): Doc
}
```

- **Nullability is a design decision.** `imo: String` may be null (real: Kochi Pearl has none). `title: String!` promises a value; if its resolver fails, the null travels up (Section 5). The usual advice (from memory): make fields **nullable by default** unless you are sure, because a non-null field that fails takes its parent down with it.
- **Arguments can have defaults:** `docs(first: Int = 10)`; input fields too (`minPages: Int = 0`).
- **Lists:** `[Doc!]!` never null and never contains null; `[Doc]` may be null and may contain nulls.
- **Interfaces (not in this schema):** `interface Node { id: ID! }` and `type Doc implements Node`: clients query `node(id:)` and use `... on Doc`. **Custom scalars:** `scalar DateTime` with your own serialisation.
- **Evolution:** add fields freely (clients only get what they ask for) and mark old ones `@deprecated(reason: "use sizeBytes")`. For **output** fields, nullable → non-null is safe for clients and non-null → nullable is breaking (clients may not handle null); for **arguments and input fields** it is the opposite: a new required (`!`) argument breaks every old query, a new optional one is safe. Changing a field's type is breaking. Tools such as GraphQL Inspector compare schemas in CI (from memory).
- **Introspection** returns this schema to tools (GraphiQL, code generators); real output in Section 7 of the session.

## 4. Queries: arguments, aliases, variables, fragments, directives
> **In one line:** the response mirrors the query: every field you ask for appears under its name (or alias), in the order you asked, and nothing else.
>
> **Picture:** a form you hand in with blank lines; it comes back with the same lines filled in.

Real results (Sections 1–3 of the session):
- `{ doc(id: 101) { title status pages } }` → `{"doc": {"title": "Safety certificate", "status": "APPROVED", "pages": 12}}`: three fields asked, three returned.
- `doc(id: 999)` → `{"doc": null}` and **no error**: "not found" is a null for a nullable field.
- **Aliases** fetch the same field twice: `a: doc(id: 101) { title } b: doc(id: 104) { title }`; on a nested field: `approved: docs(status: APPROVED)` and `expired: docs(status: EXPIRED)`.
- **Without an alias the engine refuses** two `doc` fields with different arguments under the same key (real validation error: "Fields 'a' conflict because they have differing arguments").
- **Variables** keep the query text fixed: `query One($id: Int!, $withTags: Boolean!) { doc(id: $id) { title tags @include(if: $withTags) } }` with `{"id": 105, "withTags": false}` returned only `title`. Fixed query text is what makes persisted queries and server-side query caches possible, and it avoids building queries by string concatenation (an injection risk).
- **Fragments merge:** `{ doc(id: 101) { title ...Card } } fragment Card on Doc { id title vessel { name } }` returned `title, id, vessel`: `title` appears **once**, in the position of its first appearance.
- **Unions:** `search(text: "star")` returns `[SearchResult!]!`; you must say what you want from each type with `... on Doc` / `... on Vessel`, and `__typename` tells the client which one it got.

**Dry run: how the engine executes** `{ doc(id: 101) { title ...Card } } fragment Card on Doc { id title vessel { name } }` (this is what both graphql-core and `GqlLab` do):
1. **Parse** the text into a tree (an AST), then **validate** it against the schema (fields exist, arguments typed, fragments used, no conflicts). Invalid → errors, no resolver runs.
2. **Collect fields** of the root selection set for type `Query`: one response key, `doc`.
3. **Resolve** `Query.doc` with `id = 101` → the resolver runs (`SELECT doc 101`) and returns the row.
4. **Complete** the value: the type is `Doc` (an object), so collect the sub-fields: `title`, then the spread `...Card` expands in place to `id`, `title`, `vessel`. `title` is already a key, so it is **merged** (one entry, the first position). Keys: `title, id, vessel`.
5. Resolve each: `title` and `id` with the default resolver (read the property), `vessel` with its resolver (`SELECT vessel 1`), then complete `vessel` with its sub-selection `{ name }`.
6. Build the JSON in key order; collect any errors with their **path**.

## 5. Errors, nulls and partial results
> **In one line:** a GraphQL response can contain **both** `data` and `errors`; an error in a field makes that field null, and if the field is non-null the null moves up to the nearest parent that may be null.
>
> **Picture:** a broken egg in a gift box: if the box is allowed to arrive with a gap, only the egg slot is empty; if the box promised "complete", the whole box is sent back empty.

Real results (Section 5 of the session; the `title` resolver fails for document 105):
- `{ doc(id: 105) { id title } }` → `"data": {"doc": null}` plus an error with `"path": ["doc", "title"]`. `title` is `String!`, so it can't be null; the null moves up to `doc`, which is nullable.
- `{ docs(first: 8) { id title } }` → **`"data": null`**. The error at `["docs", 4, "title"]` (the 5th document) nulls the `Doc!` item, the list `[Doc!]!` can't hold a null, `docs` itself is non-null, so **the whole response loses its data** because of one document.
- A mutation's business error: `approveDoc(id: 102)` (an expired document) → `"approveDoc": null` and an error with `"extensions": {"code": "FAILED_PRECONDITION"}`: `extensions` is where you put machine-readable codes.
- **Validation errors** (Section 6 of the session) come back before any resolver runs: unknown field `owner`, missing `id`, `"101"` for an `Int`, a missing selection set, conflicting aliases, an unknown enum value `SIGNED`, a nullable variable `Int` used where `Int!` is required.
- **HTTP status:** GraphQL-over-HTTP servers usually answer **200** even with errors (from memory: the newer GraphQL-over-HTTP spec allows 4xx for requests that fail validation with the `application/graphql-response+json` type). So **monitoring by HTTP status sees nothing**: count the `errors` entries and their codes.
- **Two styles for business errors:** (1) errors with `extensions.code` (simple); (2) **errors as data**: a union result such as `union ApproveResult = Doc | NotFound | Expired` so the client must handle each case (clearer, typed). Both are common.

## 6. The N+1 problem and DataLoader
> **In one line:** resolvers run per field per object, so "8 documents and each one's vessel" naively makes 1 + 8 database calls; a DataLoader collects the 8 vessel ids and loads them in one call.
>
> **Picture:** a waiter who walks to the kitchen once per guest for water, versus one who takes everyone's order and makes one trip.

Real counts (Section 4 of the session, graphql-core):

| Query | Resolver calls | Calls |
|---|---|---|
| `docs(first: 8) { id vessel { name } }` | 1 + 8 | `SELECT docs`, then `SELECT vessel 1`, `1`, `2`, `3`, `2`, `3`, `1`, `3` (vessel 1 three times!) |
| the same with a DataLoader | **2** | `SELECT docs`, `SELECT vessels WHERE id IN (1, 2, 3)` |
| `vessels { docs { vessel { name } } }` | 12 | 1 + 3 + 8 |

- **How DataLoader works:** `load(key)` doesn't query; it remembers the key and returns a promise/future. When the engine has gathered all fields of the current level (one "tick" of the event loop in JavaScript and Python; a dispatch point in graphql-java), the loader calls your **batch function** once with all keys (deduplicated: 3 ids, not 8), and resolves every future. It also **caches per request**, so the same key isn't loaded twice in one request. The lab's tiny `Loader` class does exactly this with `asyncio`.
- **The batch function must return results in the order of the keys**, one per key (a missing row → null), or the wrong vessel goes to the wrong document. This is the classic DataLoader bug.
- **Don't share a DataLoader between requests** (its cache would leak data between users and go stale); create one per request.
- In **Spring for GraphQL** (from memory): `@BatchMapping` on a controller method `Map<Doc, Vessel> vessel(List<Doc> docs)` does the batching for you; or register a `DataLoader` with `BatchLoaderRegistry`.
- Same idea as JPA's N+1 (`@OneToMany` lazy loading in a loop); the JPA fixes are `JOIN FETCH` and `@BatchSize`. In GraphQL you usually can't join up front because you don't know which fields will be asked.

## 7. Hostile and expensive queries
> **In one line:** clients choose the shape, so one query can ask for an enormous amount: limit depth, complexity, list sizes and time, and on public APIs accept only known queries.
>
> **Picture:** an all-you-can-eat buffet needs a plate size, otherwise one guest empties it.

Real growth (Section 8 of the session; `vessels { docs { vessel { docs { ... } } } }` nested n times):

| n | depth | resolver calls | response |
|---|---|---|---|
| 1 | 4 | 12 | 366 B |
| 2 | 6 | 42 | 1,112 B |
| 3 | 8 | 126 | 3,222 B |
| 4 | 10 | 366 | 9,296 B |

With 3 vessels and 8 documents the calls triple at every step; with 1,000 vessels one small query could make millions of calls.
- **Depth limit** (for example 10): reject before execution. graphql-core has no built-in limit (the lab counts depth itself); graphql-java has `MaxQueryDepthInstrumentation` and `MaxQueryComplexityInstrumentation`, from memory.
- **Complexity/cost limit:** give each field a cost (lists cost `first × child cost`) and reject queries over a budget. Require `first`/`last` arguments on lists, with a maximum (pagination: **cursor-based connections** with `edges`, `node`, `pageInfo { hasNextPage endCursor }` is the usual pattern).
- **Timeouts** per request, and rate limiting by cost, not by request count.
- **Persisted queries / an allow-list** for your own apps: the client sends a hash, the server runs only queries it knows (from memory: Apollo's "automatic persisted queries" sends the hash first and the text only once). This also makes GET requests and CDN caching possible.
- **Introspection** is often turned off in production for public APIs (it reveals the whole schema); keep it on for internal tools.
- **Batching attacks:** many operations in one HTTP request, or hundreds of aliases (`a1: login(...) a2: login(...)`) to brute-force; limit aliases and operations per request.

## 8. Authorisation, caching and other production concerns (from memory, not run on the box)
- **Authorise per field or per object**, not per endpoint: there is only one endpoint. Do it in the business layer (or resolvers) with the user from the request context; `@PreAuthorize` on Spring service methods works.
- **Caching:** HTTP caches can't help with POSTs to one URL. Options: client caches that normalise objects by `__typename` + `id` (Apollo Client, Relay), persisted queries over GET with `Cache-Control`, server-side caching inside resolvers or DataLoaders, and response caching for anonymous traffic.
- **Subscriptions:** `subscription { docApproved { id } }` over WebSockets (the `graphql-ws` protocol) or server-sent events; they need sticky connections and a pub/sub backbone (Redis, Kafka) when you run several pods.
- **Federation:** several services each own part of one graph (Apollo Federation, `@key` directives); a router plans the sub-queries. Useful for big organisations; a lot of moving parts for small ones.
- **File uploads:** not part of the spec; use a presigned URL and send the key in a mutation.
- **Observability:** log the operation name (require clients to name operations), per-field timings, and the error codes in `extensions`.

## 9. GraphQL in Spring Boot (from memory, not run on the box)
> **In one line:** Spring for GraphQL (built on graphql-java) maps schema fields to annotated controller methods and handles the HTTP endpoint, batching and errors.
>
> **Picture:** the same restaurant, but the kitchen staff are your existing Spring services.

```java
// src/main/resources/graphql/dms.graphqls holds the schema; this controller is NOT run on the box
@Controller
public class DocGraphQlController {
    private final DocService docs; private final VesselService vessels;
    DocGraphQlController(DocService docs, VesselService vessels) { this.docs = docs; this.vessels = vessels; }

    @QueryMapping                                    // Query.doc(id: Int!): Doc
    public Doc doc(@Argument int id) { return docs.find(id).orElse(null); }   // null -> "doc": null

    @QueryMapping
    public List<Doc> docs(@Argument Integer first, @Argument DocFilter filter) { return docs.search(filter, first == null ? 10 : first); }

    @BatchMapping                                    // Doc.vessel for a whole list at once: no N+1
    public Map<Doc, Vessel> vessel(List<Doc> list) {
        Map<Integer, Vessel> byId = vessels.findAllById(list.stream().map(Doc::vesselId).distinct().toList());
        return list.stream().collect(Collectors.toMap(d -> d, d -> byId.get(d.vesselId())));
    }

    @MutationMapping
    public Doc approveDoc(@Argument int id) { return docs.approve(id); }      // throws DocExpiredException

    @GraphQlExceptionHandler                         // turn a domain exception into a GraphQL error with a code
    public GraphQLError expired(DocExpiredException e) {
        return GraphQLError.newError().errorType(ErrorType.BAD_REQUEST).message(e.getMessage()).build();
    }
}
```
- Dependencies: `spring-boot-starter-graphql` plus `spring-boot-starter-web` (or WebFlux); `spring.graphql.graphiql.enabled=true` gives a browser IDE at `/graphiql`; the endpoint is `/graphql`.
- **Schema-first:** Spring for GraphQL checks at startup that schema fields map to controller methods or properties (schema mapping inspection, from memory).
- Testing: `HttpGraphQlTester` / `GraphQlTester` send a query document and assert paths (`.path("doc.title").entity(String.class).isEqualTo(...)`).
- Other Java options: the Netflix **DGS** framework (`@DgsComponent`, `@DgsQuery`, code generation), or plain graphql-java.

## 10. The lab: a tiny GraphQL engine in Java

```java
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Dev Essentials Day 13: a tiny GraphQL engine (no libraries) for the dms.graphql schema: lexer, parser, field collection
// with fragments, directives and merging, execution with resolvers, null handling, and a query-depth count.
// java GqlLab.java        -> the demo;   java GqlLab.java batch -> stdin: one query per line, stdout: "calls depth json"
public class GqlLab {
    // ---------- data (the same rows as data.py) ----------
    record Vessel(int id, String name, String imo) {}
    record Doc(int id, String title, String status, Integer pages, List<String> tags, int vesselId) {}
    static final List<Vessel> VESSELS = List.of(new Vessel(1, "MV Chennai Star", "9312345"), new Vessel(2, "MV Kochi Pearl", null), new Vessel(3, "MV Tuticorin", "9400001"));
    static final List<Doc> DOCS = List.of(
            new Doc(101, "Safety certificate", "APPROVED", 12, List.of("safety", "imo"), 1), new Doc(102, "Load line certificate", "EXPIRED", 4, List.of("load"), 1),
            new Doc(103, "Engine drawing", "DRAFT", null, List.of(), 2), new Doc(104, "Crew list", "APPROVED", 2, List.of("crew"), 3),
            new Doc(105, "Ballast water plan", "APPROVED", 30, List.of("ballast", "imo"), 2), new Doc(106, "Hull survey", "DRAFT", 18, List.of("survey"), 3),
            new Doc(107, "Radio licence", "EXPIRED", 1, List.of("radio"), 1), new Doc(108, "Garbage plan", "APPROVED", 6, List.of(), 3));
    static int calls;                                   // "database" calls made by resolvers (the N+1 counter)
    static Map<Integer, Vessel> prefetched = null;      // the batch mode's DataLoader-style cache

    // ---------- lexer ----------
    static List<String> lex(String s) {
        List<String> t = new ArrayList<>(); int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == ',') { i++; continue; }               // commas are insignificant in GraphQL
            if (c == '#') { while (i < s.length() && s.charAt(i) != '\n') i++; continue; }
            if (s.startsWith("...", i)) { t.add("..."); i += 3; continue; }
            if ("{}():!$@=[]".indexOf(c) >= 0) { t.add(String.valueOf(c)); i++; continue; }
            if (c == '"') { int j = s.indexOf('"', i + 1); t.add(s.substring(i, j + 1)); i = j + 1; continue; }
            int j = i; while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_' || s.charAt(j) == '-')) j++;
            if (j == i) throw new IllegalArgumentException("unexpected " + c);
            t.add(s.substring(i, j)); i = j;
        }
        return t;
    }

    // ---------- parser ----------
    sealed interface Sel permits Field, Spread, Inline {}
    record Field(String alias, String name, Map<String, Object> args, List<Sel> sels, Boolean cond) implements Sel {}   // cond: null = no directive
    record Spread(String name, Boolean cond) implements Sel {}
    record Inline(String on, List<Sel> sels, Boolean cond) implements Sel {}
    static List<String> tk; static int p;
    static String next() { return tk.get(p++); }
    static String peek() { return p < tk.size() ? tk.get(p) : ""; }
    static void expect(String s) { if (!next().equals(s)) throw new IllegalArgumentException("expected " + s); }
    static Map<String, List<Sel>> frags;
    static List<Sel> parse(String q) {
        tk = lex(q); p = 0; frags = new HashMap<>(); List<Sel> op = null;
        while (p < tk.size()) {
            if (peek().equals("fragment")) { next(); String n = next(); expect("on"); next(); frags.put(n, selSet()); }
            else { if (peek().equals("query")) { next(); if (!peek().equals("{")) next(); } op = selSet(); }
        }
        return op;
    }
    static List<Sel> selSet() {
        expect("{"); List<Sel> out = new ArrayList<>();
        while (!peek().equals("}")) {
            if (peek().equals("...")) {
                next();
                if (peek().equals("on")) { next(); String on = next(); Boolean c = directives(); out.add(new Inline(on, selSet(), c)); }
                else if (peek().equals("{") || peek().equals("@")) { Boolean c = directives(); out.add(new Inline(null, selSet(), c)); }
                else { String n = next(); out.add(new Spread(n, directives())); }
                continue;
            }
            String a = next(), n = a;
            if (peek().equals(":")) { next(); n = next(); }
            Map<String, Object> args = new LinkedHashMap<>();
            if (peek().equals("(")) { next(); while (!peek().equals(")")) { String k = next(); expect(":"); args.put(k, value()); } next(); }
            Boolean c = directives();
            out.add(new Field(a, n, args, peek().equals("{") ? selSet() : null, c));
        }
        next(); return out;
    }
    static Object value() {
        String t = next();
        if (t.equals("{")) { Map<String, Object> m = new LinkedHashMap<>(); while (!peek().equals("}")) { String k = next(); expect(":"); m.put(k, value()); } next(); return m; }
        if (t.startsWith("\"")) return t.substring(1, t.length() - 1);
        if (t.equals("true") || t.equals("false")) return Boolean.parseBoolean(t);
        if (t.equals("null")) return null;
        if (Character.isDigit(t.charAt(0)) || t.charAt(0) == '-') return Integer.parseInt(t);
        return t;                                                                    // an enum value such as APPROVED
    }
    static Boolean directives() {                                                    // @include(if: b) / @skip(if: b); several are ANDed
        Boolean keep = null;
        while (peek().equals("@")) {
            next(); String d = next(); expect("("); expect("if"); expect(":"); boolean b = Boolean.parseBoolean(next()); expect(")");
            boolean k = d.equals("include") ? b : !b; keep = keep == null ? k : keep && k;
        }
        return keep;
    }

    // ---------- execution ----------
    static String typeOf(Object o) { return o instanceof Doc ? "Doc" : "Vessel"; }
    // CollectFields: response key -> the fields with that key, in first-seen order (a LinkedHashMap keeps that order)
    static Map<String, List<Field>> collect(String type, List<Sel> sels, Map<String, List<Field>> into) {
        for (Sel s : sels) {
            switch (s) {
                case Field f -> { if (f.cond() == null || f.cond()) into.computeIfAbsent(f.alias(), k -> new ArrayList<>()).add(f); }
                case Spread sp -> { if (sp.cond() == null || sp.cond()) collect(type, frags.get(sp.name()), into); }
                case Inline in -> { if ((in.cond() == null || in.cond()) && (in.on() == null || in.on().equals(type) || in.on().equals("SearchResult"))) collect(type, in.sels(), into); }
            }
        }
        return into;
    }
    static Object resolve(Object parent, Field f) {
        Map<String, Object> a = f.args();
        if (parent == null) switch (f.name()) {                                      // root Query fields
            case "doc" -> { calls++; return DOCS.stream().filter(d -> d.id() == (Integer) a.get("id")).findFirst().orElse(null); }
            case "docs" -> { calls++; int first = (Integer) a.getOrDefault("first", 10); @SuppressWarnings("unchecked") Map<String, Object> fl = (Map<String, Object>) a.getOrDefault("filter", Map.of());
                int min = (Integer) fl.getOrDefault("minPages", 0); Object st = fl.get("status");
                return DOCS.stream().filter(d -> (st == null || d.status().equals(st)) && (d.pages() == null ? 0 : d.pages()) >= min).limit(first).toList(); }
            case "vessel" -> { calls++; return VESSELS.stream().filter(v -> v.id() == (Integer) a.get("id")).findFirst().orElse(null); }
            case "vessels" -> { calls++; return VESSELS; }
            case "search" -> { calls++; String t = ((String) a.get("text")).toLowerCase(Locale.ROOT); List<Object> r = new ArrayList<>();
                for (Doc d : DOCS) if (d.title().toLowerCase(Locale.ROOT).contains(t)) r.add(d);
                for (Vessel v : VESSELS) if (v.name().toLowerCase(Locale.ROOT).contains(t)) r.add(v); return r; }
        }
        if (f.name().equals("__typename")) return typeOf(parent);
        if (parent instanceof Doc d) return switch (f.name()) {
            case "id" -> d.id(); case "title" -> d.title(); case "status" -> d.status(); case "pages" -> d.pages(); case "tags" -> d.tags();
            case "vessel" -> { if (prefetched != null) yield prefetched.get(d.vesselId()); calls++; yield VESSELS.get(d.vesselId() - 1); }
            default -> throw new IllegalArgumentException("Cannot query field '" + f.name() + "' on type 'Doc'.");
        };
        Vessel v = (Vessel) parent;
        return switch (f.name()) {
            case "id" -> v.id(); case "name" -> v.name(); case "imo" -> v.imo();
            case "docs" -> { calls++; Object st = f.args().get("status"); yield DOCS.stream().filter(x -> x.vesselId() == v.id() && (st == null || x.status().equals(st))).toList(); }
            default -> throw new IllegalArgumentException("Cannot query field '" + f.name() + "' on type 'Vessel'.");
        };
    }
    static void execute(Object parent, String type, List<Sel> sels, StringBuilder out) {
        out.append('{'); boolean first = true;
        for (var e : collect(type, sels, new LinkedHashMap<>()).entrySet()) {
            Field f = e.getValue().get(0); List<Sel> sub = new ArrayList<>();
            for (Field g : e.getValue()) if (g.sels() != null) sub.addAll(g.sels());   // merge the sub-selections of same-key fields
            if (!first) out.append(','); first = false;
            json(out.append('"').append(e.getKey()).append("\":"), resolve(parent, f), sub);
        }
        out.append('}');
    }
    static void json(StringBuilder out, Object v, List<Sel> sub) {
        if (v == null) out.append("null");
        else if (v instanceof List<?> l) {
            if (prefetched == null && batch && !l.isEmpty() && l.get(0) instanceof Doc) {     // DataLoader idea: one query for all the vessels this list needs
                calls++; prefetched = new HashMap<>(); for (Object o : l) { Doc d = (Doc) o; prefetched.put(d.vesselId(), VESSELS.get(d.vesselId() - 1)); }
            }
            out.append('['); for (int i = 0; i < l.size(); i++) { if (i > 0) out.append(','); json(out, l.get(i), sub); } out.append(']');
        }
        else if (v instanceof Doc || v instanceof Vessel) execute(v, typeOf(v), sub, out);
        else if (v instanceof String s) out.append('"').append(s.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        else out.append(v);
    }
    static boolean batch = false;
    static int depth(List<Sel> sels) {                                               // the deepest field nesting, fragments expanded
        int best = 0;
        for (Sel s : sels) best = Math.max(best, switch (s) {
            case Field f -> 1 + (f.sels() == null ? 0 : depth(f.sels()));
            case Spread sp -> depth(frags.get(sp.name()));
            case Inline in -> depth(in.sels());
        });
        return best;
    }
    static String run(String q) {
        calls = 0; prefetched = null; List<Sel> op = parse(q); StringBuilder sb = new StringBuilder();
        execute(null, "Query", op, sb); return calls + " " + depth(op) + " " + sb;
    }

    public static void main(String[] a) throws IOException {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        if (a.length > 0) {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)); String l; StringBuilder sb = new StringBuilder();
            while ((l = r.readLine()) != null) { try { sb.append(run(l)); } catch (RuntimeException e) { sb.append("error: ").append(e.getMessage()); } sb.append('\n'); }
            out.print(sb); return;
        }
        String[] qs = {
            "{ doc(id: 101) { title status pages } }",
            "{ doc(id: 999) { title } }",
            "{ doc(id: 103) { title pages tags vessel { name imo } } }",
            "{ docs(filter: {status: APPROVED, minPages: 5}) { id title pages } }",
            "{ a: doc(id: 101) { title } b: doc(id: 104) { title } }",
            "{ vessel(id: 1) { name approved: docs(status: APPROVED) { id } expired: docs(status: EXPIRED) { id } } }",
            "query { doc(id: 101) { title ...Card } } fragment Card on Doc { id title vessel { name } }",
            "{ doc(id: 105) { title tags @include(if: false) id @skip(if: false) } }",
            "{ search(text: \"star\") { __typename ... on Doc { title } ... on Vessel { name imo } } }",
            "{ doc(id: 101) { vessel { name } vessel { id } v: vessel { imo } } }",
            "{ docs(first: 8) { id vessel { name } } }",
            "{ vessels { docs { vessel { name } } } }"};
        out.println("== 1. the same queries as gqllab.py (output: resolver calls, depth, JSON data) ==");
        for (String q : qs) out.println("  " + q + "\n    -> " + run(q));
        out.println("== 2. batching: collect the vessel ids of a whole list, load them in one call ==");
        batch = true; out.println("  " + qs[10] + "\n    -> " + run(qs[10])); batch = false;
        out.println("== 3. depth grows with nesting; the call count grows faster ==");
        for (int n = 1; n <= 4; n++) { String q = "{ vessels { " + "docs { vessel { ".repeat(n) + "name" + " } }".repeat(n) + " } }"; String r = run(q);
            out.printf("  %d x (docs { vessel }): calls %s, depth %s, response %,d bytes%n", n, r.split(" ")[0], r.split(" ")[1], r.substring(r.indexOf('{', 0)).length()); }
        out.println("== 4. the lexer: commas and comments are ignored ==");
        out.println("  " + lex("{ doc(id: 101,) { title, # a comment\n pages } }"));
    }
}
```

Real output (JDK 21):

```text
== 1. the same queries as gqllab.py (output: resolver calls, depth, JSON data) ==
  { doc(id: 101) { title status pages } }
    -> 1 2 {"doc":{"title":"Safety certificate","status":"APPROVED","pages":12}}
  { doc(id: 999) { title } }
    -> 1 2 {"doc":null}
  { doc(id: 103) { title pages tags vessel { name imo } } }
    -> 2 3 {"doc":{"title":"Engine drawing","pages":null,"tags":[],"vessel":{"name":"MV Kochi Pearl","imo":null}}}
  { docs(filter: {status: APPROVED, minPages: 5}) { id title pages } }
    -> 1 2 {"docs":[{"id":101,"title":"Safety certificate","pages":12},{"id":105,"title":"Ballast water plan","pages":30},{"id":108,"title":"Garbage plan","pages":6}]}
  { a: doc(id: 101) { title } b: doc(id: 104) { title } }
    -> 2 2 {"a":{"title":"Safety certificate"},"b":{"title":"Crew list"}}
  { vessel(id: 1) { name approved: docs(status: APPROVED) { id } expired: docs(status: EXPIRED) { id } } }
    -> 3 3 {"vessel":{"name":"MV Chennai Star","approved":[{"id":101}],"expired":[{"id":102},{"id":107}]}}
  query { doc(id: 101) { title ...Card } } fragment Card on Doc { id title vessel { name } }
    -> 2 3 {"doc":{"title":"Safety certificate","id":101,"vessel":{"name":"MV Chennai Star"}}}
  { doc(id: 105) { title tags @include(if: false) id @skip(if: false) } }
    -> 1 2 {"doc":{"title":"Ballast water plan","id":105}}
  { search(text: "star") { __typename ... on Doc { title } ... on Vessel { name imo } } }
    -> 1 2 {"search":[{"__typename":"Vessel","name":"MV Chennai Star","imo":"9312345"}]}
  { doc(id: 101) { vessel { name } vessel { id } v: vessel { imo } } }
    -> 3 3 {"doc":{"vessel":{"name":"MV Chennai Star","id":1},"v":{"imo":"9312345"}}}
  { docs(first: 8) { id vessel { name } } }
    -> 9 3 {"docs":[{"id":101,"vessel":{"name":"MV Chennai Star"}},{"id":102,"vessel":{"name":"MV Chennai Star"}},{"id":103,"vessel":{"name":"MV Kochi Pearl"}},{"id":104,"vessel":{"name":"MV Tuticorin"}},{"id":105,"vessel":{"name":"MV Kochi Pearl"}},{"id":106,"vessel":{"name":"MV Tuticorin"}},{"id":107,"vessel":{"name":"MV Chennai Star"}},{"id":108,"vessel":{"name":"MV Tuticorin"}}]}
  { vessels { docs { vessel { name } } } }
    -> 12 4 {"vessels":[{"docs":[{"vessel":{"name":"MV Chennai Star"}},{"vessel":{"name":"MV Chennai Star"}},{"vessel":{"name":"MV Chennai Star"}}]},{"docs":[{"vessel":{"name":"MV Kochi Pearl"}},{"vessel":{"name":"MV Kochi Pearl"}}]},{"docs":[{"vessel":{"name":"MV Tuticorin"}},{"vessel":{"name":"MV Tuticorin"}},{"vessel":{"name":"MV Tuticorin"}}]}]}
== 2. batching: collect the vessel ids of a whole list, load them in one call ==
  { docs(first: 8) { id vessel { name } } }
    -> 2 3 {"docs":[{"id":101,"vessel":{"name":"MV Chennai Star"}},{"id":102,"vessel":{"name":"MV Chennai Star"}},{"id":103,"vessel":{"name":"MV Kochi Pearl"}},{"id":104,"vessel":{"name":"MV Tuticorin"}},{"id":105,"vessel":{"name":"MV Kochi Pearl"}},{"id":106,"vessel":{"name":"MV Tuticorin"}},{"id":107,"vessel":{"name":"MV Chennai Star"}},{"id":108,"vessel":{"name":"MV Tuticorin"}}]}
== 3. depth grows with nesting; the call count grows faster ==
  1 x (docs { vessel }): calls 12, depth 4, response 339 bytes
  2 x (docs { vessel }): calls 42, depth 6, response 1,027 bytes
  3 x (docs { vessel }): calls 126, depth 8, response 2,973 bytes
  4 x (docs { vessel }): calls 366, depth 10, response 8,575 bytes
== 4. the lexer: commas and comments are ignored ==
  [{, doc, (, id, :, 101, ), {, title, pages, }, }]
```

**Reading the output:** each line is `resolver calls`, `depth`, then the JSON `data`. Every result equals graphql-core's in `gqllab.py` (and 3,000 random queries agree below). Two lines show **merging**: the fragment query returns `title` once; `vessel { name } vessel { id }` becomes one `vessel` with both fields (but an alias `v:` stays separate). The batch line shows 2 calls instead of 9. Section 3 has the same call counts as the real engine (12, 42, 126, 366); its byte counts are smaller only because Java writes compact JSON and Python's `json.dumps` adds spaces.

**How the lab works:**
- `lex` splits the text into tokens; **commas are ignored** in GraphQL (they are "insignificant", like whitespace), and `#` starts a comment.
- `parse` is a **recursive descent parser**: `selSet` reads `{`, then fields (`alias: name(args) @directives { ... }`), fragment spreads (`...Name`) and inline fragments (`... on Type { }`), until `}`.
- `collect` is the spec's **CollectFields**: it walks the selections, applies `@include`/`@skip`, expands fragments whose type condition matches the object's type, and groups fields by **response key** (alias or name) in a `LinkedHashMap`, so the first appearance fixes the order and repeated keys merge.
- `execute` resolves each key once, merging the sub-selections of all fields with that key; `json` completes lists and objects recursively.
- The batch mode imitates a DataLoader in the simplest way: when it completes a list of documents it loads all their vessels with one call (a real DataLoader is more general: it batches per tick, per key type, and deduplicates).
- **Limits of the lab:** no validation (it trusts the query), no variables, no errors and null bubbling, no interfaces. The real engine does all of those; the lab is for understanding the execution order.
- **Cost:** parsing is O(q) for a query of q tokens; execution is O(result size × selections per object), which is exactly why depth and list limits matter.

**Java inside: `LinkedHashMap` and `computeIfAbsent`** (the lab's field grouping). Inside JDK 21 (read from the OpenJDK jdk21u sources): `LinkedHashMap` extends `HashMap`; its entries extend `HashMap.Node` with two extra links, `before` and `after`, and the map keeps `head` and `tail`. `HashMap.putVal` creates new entries through `newNode`, which `LinkedHashMap` overrides to call `linkNodeAtEnd(p)`, so every new key is appended to a doubly linked list; iteration walks that list from `head`, so keys come out in **insertion order** (or access order if `accessOrder` is true, which is how LRU caches are built with `removeEldestEntry`). Re-putting an existing key doesn't move it. `computeIfAbsent(k, f)` hashes `k`, looks in its bucket, and only if absent calls `f` and inserts. Time **O(1) average** per call (O(log n) worst case in a bucket that became a tree), space O(n) plus two references per entry. A simple equivalent:

```java
static final class OrderedMap<K, V> {                         // same iteration order as LinkedHashMap (insertion order)
    private final Map<K, V> map = new HashMap<>(); private final List<K> order = new ArrayList<>();
    V computeIfAbsent(K k, java.util.function.Function<K, V> f) {
        V v = map.get(k); if (v == null) { v = f.apply(k); map.put(k, v); order.add(k); } return v;
    }
    List<K> keys() { return order; }                          // O(1) per insert; remove would cost O(n) here, O(1) in LinkedHashMap
}
```

**The independent check** (`xcheck.py`, run with the real engine):

```python
# Independent check of GqlLab.java against the REAL graphql-core engine (run with /tmp/d12venv/bin/python)
# random valid queries (aliases, arguments, input objects, named and inline fragments, @include/@skip, repeated keys that must merge,
# unions, nulls) -> Java "calls depth json" vs graphql-core's data + its resolver call count + a depth walk of graphql-core's AST
# xcheck.py damage -> test of the test: spoils every 100th Java answer, the check must count exactly those
import sys, random, json, subprocess, tempfile, shutil
from graphql import parse, validate, graphql_sync
import gqllab
R = random.Random(2313); N = 3000; DAMAGE = len(sys.argv) > 1
def cond(): return R.choice(['', '', '', ' @include(if: true)', ' @include(if: false)', ' @skip(if: true)', ' @skip(if: false)'])
class G:
    def __init__(self): self.frags = {}; self.n = 0; self.budget = 4     # at most 4 fragments/inline fragments per query
    def spend(self):
        self.budget -= 1; return self.budget >= 0
    def alias(self): self.n += 1; return f'k{self.n}: '
    def doc(self, d):
        items = []
        for _ in range(R.randint(1, 5)):
            r = R.random()
            if r < .5: items.append(R.choice(['id', 'title', 'status', 'pages', 'tags', '__typename']) + cond())
            elif r < .7 and d < 4: items.append(R.choice(['', 'vessel: ']) .replace('vessel: ', self.alias()) + 'vessel' + cond() + ' { ' + self.vessel(d + 1) + ' }')
            elif r < .85 and self.spend(): items.append('... on Doc' + cond() + ' { ' + self.doc(d) + ' }' if R.random() < .7 else '...' + cond() + ' { ' + self.doc(d) + ' }')
            elif self.spend(): items.append('...' + self.frag('Doc', d) + cond())
            else: items.append('id')
        return ' '.join(items)
    def vessel(self, d):
        items = []
        for _ in range(R.randint(1, 4)):
            r = R.random()
            if r < .55: items.append(R.choice(['id', 'name', 'imo', '__typename']) + cond())
            elif r < .75 and d < 4:
                a = R.choice(['', '(status: APPROVED)', '(status: DRAFT)', '(status: EXPIRED)'])
                items.append((self.alias() if a else '') + 'docs' + a + cond() + ' { ' + self.doc(d + 1) + ' }')
            elif r < .9 and self.spend(): items.append('... on Vessel { ' + self.vessel(d) + ' }')
            elif self.spend(): items.append('...' + self.frag('Vessel', d) + cond())
            else: items.append('name')
        return ' '.join(items)
    def frag(self, t, d):
        name = f'F{len(self.frags)}'; self.frags[name] = None
        self.frags[name] = f'fragment {name} on {t} {{ ' + (self.doc(d) if t == 'Doc' else self.vessel(d)) + ' }'
        return name
    def query(self):
        roots = []
        for _ in range(R.randint(1, 3)):
            r = R.random()
            if r < .3: roots.append(f'{self.alias()}doc(id: {R.choice([101, 103, 105, 108, 999])}){cond()} {{ {self.doc(1)} }}')
            elif r < .55:
                args = [f'first: {R.randint(0, 9)}'] if R.random() < .6 else []
                if R.random() < .5: args.append('filter: {' + ' '.join(x for x in [R.choice(['', 'status: APPROVED', 'status: DRAFT', 'status: EXPIRED']), R.choice(['', f'minPages: {R.randint(0, 20)}'])] if x) + '}')
                roots.append(f'{self.alias()}docs' + (f'({", ".join(args)})' if args else '') + f' {{ {self.doc(1)} }}')
            elif r < .7: roots.append(f'{self.alias()}vessel(id: {R.randint(1, 4)}) {{ {self.vessel(1)} }}')
            elif r < .85: roots.append(f'{self.alias()}vessels {{ {self.vessel(1)} }}')
            else:
                inner = ' '.join(R.sample(['__typename', '... on Doc { ' + self.doc(1) + ' }', '... on Vessel { ' + self.vessel(1) + ' }'], R.randint(1, 3)))
                roots.append(f'{self.alias()}search(text: "{R.choice(["star", "plan", "MV", "cert", "zz", "e"])}") {{ {inner} }}')
        return ('query ' if R.random() < .3 else '') + '{ ' + ' '.join(roots) + ' } ' + ' '.join(self.frags.values())
qs, exp, invalid, why = [], [], 0, {}
schema0, _ = gqllab.make()
while len(qs) < N:
    q = G().query()
    errs = validate(schema0, parse(q))
    if errs: invalid += 1; m = errs[0].message; why[m] = why.get(m, 0) + 1; continue   # keep only queries the real engine accepts
    s, db = gqllab.make(); r = graphql_sync(s, q); assert not r.errors, r.errors
    doc = parse(q); frags = {d.name.value: d for d in doc.definitions if d.kind == 'fragment_definition'}
    dep = gqllab.depth(doc.definitions[0].selection_set, frags)
    qs.append(q); exp.append(f'{len(db["log"])} {dep} ' + json.dumps(r.data, separators=(',', ':'), ensure_ascii=False))
d = tempfile.mkdtemp(); subprocess.run(['javac', '-Xlint:none', '-d', d, 'GqlLab.java'], check=True)
got = subprocess.run(['java', '-cp', d, 'GqlLab', 'batch'], input='\n'.join(qs) + '\n', capture_output=True, text=True, check=True).stdout.split('\n')[:N]
got = [('X' + g if DAMAGE and i % 100 == 7 else g) for i, g in enumerate(got)]
bad = [i for i in range(N) if got[i] != exp[i]]
skipped = ', '.join(f'{v} x "{k}"' for k, v in sorted(why.items()))
print(f'{N} random valid queries ({invalid} generated queries that graphql-core validation rejected were skipped: {skipped}): '
      f'Java vs REAL graphql-core (data, resolver calls, depth): {len(bad)} differ' + (f'\n  first: {qs[bad[0]]}\n  java {got[bad[0]]}\n  real {exp[bad[0]]}' if bad and not DAMAGE else ''))
cov = lambda w: sum(w in q for q in qs)
print(f'  coverage: {cov("fragment ")} with named fragments, {cov("... on")} with inline fragments, {sum("@include(if: false)" in q or "@skip(if: true)" in q for q in qs)} with a selection dropped by a directive, '
      f'{cov("search(")} with a union, {sum(e.split(" ", 2)[2].count("null") > 0 for e in exp)} with a null in the result, max depth {max(int(e.split()[1]) for e in exp)}, max calls {max(int(e.split()[0]) for e in exp)}')
shutil.rmtree(d)
```

Real output (the second block is the same script run with `damage`, which spoils every 100th Java answer):

```text
3000 random valid queries (164 generated queries that graphql-core validation rejected were skipped: 156 x "Fragment 'F0' is never used.", 7 x "Fragment 'F1' is never used.", 1 x "Fragment 'F2' is never used."): Java vs REAL graphql-core (data, resolver calls, depth): 0 differ
  coverage: 2235 with named fragments, 2437 with inline fragments, 2835 with a selection dropped by a directive, 681 with a union, 1331 with a null in the result, max depth 5, max calls 77

3000 random valid queries (164 generated queries that graphql-core validation rejected were skipped: 156 x "Fragment 'F0' is never used.", 7 x "Fragment 'F1' is never used.", 1 x "Fragment 'F2' is never used."): Java vs REAL graphql-core (data, resolver calls, depth): 30 differ
  coverage: 2235 with named fragments, 2437 with inline fragments, 2835 with a selection dropped by a directive, 681 with a union, 1331 with a null in the result, max depth 5, max calls 77
```

## 11. The real GraphQL session

`gqllab.py` (data in `data.py`: the same 3 vessels and 8 documents as the Java lab):

```python
# Dev Essentials Day 13: GraphQL on the REAL reference engine (graphql-core, the Python port of graphql-js)
# run: /tmp/d12venv/bin/python gqllab.py
import asyncio, json, copy
import graphql
from graphql import build_schema, graphql_sync, parse, validate, GraphQLError
import data

SDL = open('dms.graphql').read()
def make(batch=False, redact=None):
    db = {'docs': copy.deepcopy(data.DOCS), 'vessels': {v['id']: dict(v) for v in data.VESSELS}, 'log': []}
    s = build_schema(SDL); Q, M, D, V = (s.type_map[n] for n in ('Query', 'Mutation', 'Doc', 'Vessel'))
    def q_doc(_, info, id): db['log'].append(f'SELECT doc {id}'); return next((d for d in db['docs'] if d['id'] == id), None)
    def q_docs(_, info, first=10, filter=None):
        f = filter or {}; db['log'].append('SELECT docs')
        out = [d for d in db['docs'] if (not f.get('status') or d['status'] == f['status']) and (d['pages'] or 0) >= f.get('minPages', 0)]
        return out[:first]
    def q_vessel(_, info, id): db['log'].append(f'SELECT vessel {id}'); return db['vessels'].get(id)
    def q_vessels(_, info): db['log'].append('SELECT vessels'); return list(db['vessels'].values())
    def q_search(_, info, text):
        t = text.lower(); db['log'].append('SEARCH ' + text); return [d for d in db['docs'] if t in d['title'].lower()] + [v for v in db['vessels'].values() if t in v['name'].lower()]
    def d_vessel(doc, info):
        if not batch: db['log'].append(f'SELECT vessel {doc["vesselId"]}'); return db['vessels'][doc['vesselId']]
        return loader.load(doc['vesselId'])
    def d_title(doc, info):
        if redact and doc['id'] == redact: raise GraphQLError('title is redacted for this user')
        return doc['title']
    def v_docs(v, info, status=None): db['log'].append(f'SELECT docs of vessel {v["id"]}'); return [d for d in db['docs'] if d['vesselId'] == v['id'] and (status is None or d['status'] == status)]
    def m_approve(_, info, id):
        db['log'].append(f'UPDATE doc {id}'); d = next((d for d in db['docs'] if d['id'] == id), None)
        if d is None: return None
        if d['status'] == 'EXPIRED': raise GraphQLError('an expired document cannot be approved', extensions={'code': 'FAILED_PRECONDITION'})
        d['status'] = 'APPROVED'; return d
    for t, f, r in [(Q, 'doc', q_doc), (Q, 'docs', q_docs), (Q, 'vessel', q_vessel), (Q, 'vessels', q_vessels), (Q, 'search', q_search),
                    (D, 'vessel', d_vessel), (D, 'title', d_title), (V, 'docs', v_docs), (M, 'approveDoc', m_approve)]: t.fields[f].resolve = r
    s.type_map['SearchResult'].resolve_type = lambda obj, info, t: 'Doc' if 'title' in obj else 'Vessel'
    class Loader:                                   # a tiny DataLoader: collect keys during one tick, then one batched SELECT
        def __init__(self): self.keys, self.fut = [], None
        def load(self, k):
            if self.fut is None:
                self.fut = asyncio.get_running_loop().create_future(); asyncio.get_running_loop().call_soon(self.dispatch)
            self.keys.append(k); fut = self.fut
            async def get(): return (await fut)[k]
            return get()
        def dispatch(self):
            ks = sorted(set(self.keys)); db['log'].append(f'SELECT vessels WHERE id IN {tuple(ks)}'); f = self.fut
            self.keys, self.fut = [], None; f.set_result({k: db['vessels'][k] for k in ks})
    loader = Loader()
    return s, db
def out(r): return json.dumps({k: v for k, v in [('data', r.data), ('errors', [e.formatted for e in r.errors] if r.errors else None)] if v is not None or k == 'data'}, ensure_ascii=False)
def run(title, q, variables=None, **kw):
    s, db = make(**{k: v for k, v in kw.items() if k in ('batch', 'redact')})
    r = asyncio.run(graphql.graphql(s, q, variable_values=variables)) if kw.get('batch') else graphql_sync(s, q, variable_values=variables)
    print(f'-- {title}\n   query: {" ".join(q.split())}' + (f'\n   variables: {json.dumps(variables)}' if variables else ''))
    print('   result:', out(r)); print(f'   resolver DB calls: {len(db["log"])} {db["log"]}')

def depth(sel, frags, d=0):
    if sel is None: return d
    return max((depth(x.selection_set, frags, d + 1) if x.kind == 'field' else depth(frags[x.name.value].selection_set, frags, d) if x.kind == 'fragment_spread' else depth(x.selection_set, frags, d) for x in sel.selections), default=d)
def main():
    print('graphql-core', graphql.__version__)
    print('== 1. ask for exactly the fields you need ==')
    run('one document, three fields', '{ doc(id: 101) { title status pages } }')
    run('a missing document is null, not an error', '{ doc(id: 999) { title } }')
    run('nested: a document and its vessel', '{ doc(id: 103) { title pages tags vessel { name imo } } }')
    print('== 2. arguments, input objects, enums, defaults, aliases ==')
    run('input object filter + default first', '{ docs(filter: {status: APPROVED, minPages: 5}) { id title pages } }')
    run('aliases: the same field twice with different arguments', '{ a: doc(id: 101) { title } b: doc(id: 104) { title } }')
    run('an argument on a nested field', '{ vessel(id: 1) { name approved: docs(status: APPROVED) { id } expired: docs(status: EXPIRED) { id } } }')
    print('== 3. variables, directives, fragments, __typename, unions ==')
    run('variables and @include', 'query One($id: Int!, $withTags: Boolean!) { doc(id: $id) { title tags @include(if: $withTags) } }', {'id': 105, 'withTags': False})
    run('a named fragment, merged with an overlapping field', 'query { doc(id: 101) { title ...Card } } fragment Card on Doc { id title vessel { name } }')
    run('a union with inline fragments', '{ search(text: "star") { __typename ... on Doc { title } ... on Vessel { name imo } } }')
    run('a union, two kinds of result', '{ search(text: "plan") { __typename ... on Doc { id } } }')
    print('== 4. the N+1 problem, and batching ==')
    run('docs and each vessel: N+1 queries', '{ docs(first: 8) { id vessel { name } } }')
    run('the same with a DataLoader', '{ docs(first: 8) { id vessel { name } } }', batch=True)
    run('nesting multiplies: vessels -> docs -> vessel', '{ vessels { docs { vessel { name } } } }')
    print('== 5. errors: HTTP 200 with an "errors" list; null bubbles up to the nearest nullable field ==')
    run('a resolver error on a non-null field of a nullable parent', '{ doc(id: 105) { id title } }', redact=105)
    run('the same error inside [Doc!]! under a non-null root field: data becomes null', '{ docs(first: 8) { id title } }', redact=105)
    run('a business error from a mutation, with extensions', 'mutation { approveDoc(id: 102) { id status } }')
    run('a successful mutation', 'mutation { approveDoc(id: 103) { id status } }')
    print('== 6. validation: rejected before any resolver runs ==')
    s, _ = make()
    for q in ['{ doc(id: 101) { title owner } }', '{ doc { title } }', '{ doc(id: "101") { title } }', '{ doc(id: 101) }',
              '{ a: doc(id: 101) { title } a: doc(id: 102) { title } }', '{ docs(filter: {status: SIGNED}) { id } }', 'query($x: Int) { doc(id: $x) { id } }']:
        errs = validate(s, parse(q)); print(f'   {" ".join(q.split()):<58} -> ' + ' | '.join(e.message for e in errs))
    print('== 7. introspection: the schema describes itself ==')
    r = graphql_sync(s, '{ __type(name: "Doc") { kind fields { name type { kind name ofType { kind name ofType { kind name ofType { kind name } } } } } } }')
    def tname(t): return (tname(t['ofType']) + '!' if t['kind'] == 'NON_NULL' else '[' + tname(t['ofType']) + ']') if t.get('kind') in ('NON_NULL', 'LIST') else t['name']
    print('   Doc:', ', '.join(f"{f['name']}: {tname(f['type'])}" for f in r.data['__type']['fields']))
    r = graphql_sync(s, '{ __schema { queryType { name } mutationType { name } types { name } } }')
    print('   root types:', r.data['__schema']['queryType']['name'], r.data['__schema']['mutationType']['name'], '| user types:', sorted(t['name'] for t in r.data['__schema']['types'] if not t['name'].startswith('__') and t['name'] not in ('Int', 'String', 'Boolean', 'Float', 'ID')))
    print('== 8. a hostile query: depth and size grow without limit ==')
    for n in (1, 2, 3, 4):
        q = '{ vessels { ' + 'docs { vessel { ' * n + 'name' + ' } }' * n + ' } }'
        s, db = make(); r = graphql_sync(s, q); doc = parse(q)
        size = len(json.dumps(r.data)); print(f'   {n} x (docs {{ vessel }}): depth {depth(doc.definitions[0].selection_set, {})}, resolver DB calls {len(db["log"])}, response {size:,} bytes')

if __name__ == '__main__': main()
```

Real output (graphql-core 3.3.2, 9 Dec 2026):

```text
graphql-core 3.3.2
== 1. ask for exactly the fields you need ==
-- one document, three fields
   query: { doc(id: 101) { title status pages } }
   result: {"data": {"doc": {"title": "Safety certificate", "status": "APPROVED", "pages": 12}}}
   resolver DB calls: 1 ['SELECT doc 101']
-- a missing document is null, not an error
   query: { doc(id: 999) { title } }
   result: {"data": {"doc": null}}
   resolver DB calls: 1 ['SELECT doc 999']
-- nested: a document and its vessel
   query: { doc(id: 103) { title pages tags vessel { name imo } } }
   result: {"data": {"doc": {"title": "Engine drawing", "pages": null, "tags": [], "vessel": {"name": "MV Kochi Pearl", "imo": null}}}}
   resolver DB calls: 2 ['SELECT doc 103', 'SELECT vessel 2']
== 2. arguments, input objects, enums, defaults, aliases ==
-- input object filter + default first
   query: { docs(filter: {status: APPROVED, minPages: 5}) { id title pages } }
   result: {"data": {"docs": [{"id": 101, "title": "Safety certificate", "pages": 12}, {"id": 105, "title": "Ballast water plan", "pages": 30}, {"id": 108, "title": "Garbage plan", "pages": 6}]}}
   resolver DB calls: 1 ['SELECT docs']
-- aliases: the same field twice with different arguments
   query: { a: doc(id: 101) { title } b: doc(id: 104) { title } }
   result: {"data": {"a": {"title": "Safety certificate"}, "b": {"title": "Crew list"}}}
   resolver DB calls: 2 ['SELECT doc 101', 'SELECT doc 104']
-- an argument on a nested field
   query: { vessel(id: 1) { name approved: docs(status: APPROVED) { id } expired: docs(status: EXPIRED) { id } } }
   result: {"data": {"vessel": {"name": "MV Chennai Star", "approved": [{"id": 101}], "expired": [{"id": 102}, {"id": 107}]}}}
   resolver DB calls: 3 ['SELECT vessel 1', 'SELECT docs of vessel 1', 'SELECT docs of vessel 1']
== 3. variables, directives, fragments, __typename, unions ==
-- variables and @include
   query: query One($id: Int!, $withTags: Boolean!) { doc(id: $id) { title tags @include(if: $withTags) } }
   variables: {"id": 105, "withTags": false}
   result: {"data": {"doc": {"title": "Ballast water plan"}}}
   resolver DB calls: 1 ['SELECT doc 105']
-- a named fragment, merged with an overlapping field
   query: query { doc(id: 101) { title ...Card } } fragment Card on Doc { id title vessel { name } }
   result: {"data": {"doc": {"title": "Safety certificate", "id": 101, "vessel": {"name": "MV Chennai Star"}}}}
   resolver DB calls: 2 ['SELECT doc 101', 'SELECT vessel 1']
-- a union with inline fragments
   query: { search(text: "star") { __typename ... on Doc { title } ... on Vessel { name imo } } }
   result: {"data": {"search": [{"__typename": "Vessel", "name": "MV Chennai Star", "imo": "9312345"}]}}
   resolver DB calls: 1 ['SEARCH star']
-- a union, two kinds of result
   query: { search(text: "plan") { __typename ... on Doc { id } } }
   result: {"data": {"search": [{"__typename": "Doc", "id": 105}, {"__typename": "Doc", "id": 108}]}}
   resolver DB calls: 1 ['SEARCH plan']
== 4. the N+1 problem, and batching ==
-- docs and each vessel: N+1 queries
   query: { docs(first: 8) { id vessel { name } } }
   result: {"data": {"docs": [{"id": 101, "vessel": {"name": "MV Chennai Star"}}, {"id": 102, "vessel": {"name": "MV Chennai Star"}}, {"id": 103, "vessel": {"name": "MV Kochi Pearl"}}, {"id": 104, "vessel": {"name": "MV Tuticorin"}}, {"id": 105, "vessel": {"name": "MV Kochi Pearl"}}, {"id": 106, "vessel": {"name": "MV Tuticorin"}}, {"id": 107, "vessel": {"name": "MV Chennai Star"}}, {"id": 108, "vessel": {"name": "MV Tuticorin"}}]}}
   resolver DB calls: 9 ['SELECT docs', 'SELECT vessel 1', 'SELECT vessel 1', 'SELECT vessel 2', 'SELECT vessel 3', 'SELECT vessel 2', 'SELECT vessel 3', 'SELECT vessel 1', 'SELECT vessel 3']
-- the same with a DataLoader
   query: { docs(first: 8) { id vessel { name } } }
   result: {"data": {"docs": [{"id": 101, "vessel": {"name": "MV Chennai Star"}}, {"id": 102, "vessel": {"name": "MV Chennai Star"}}, {"id": 103, "vessel": {"name": "MV Kochi Pearl"}}, {"id": 104, "vessel": {"name": "MV Tuticorin"}}, {"id": 105, "vessel": {"name": "MV Kochi Pearl"}}, {"id": 106, "vessel": {"name": "MV Tuticorin"}}, {"id": 107, "vessel": {"name": "MV Chennai Star"}}, {"id": 108, "vessel": {"name": "MV Tuticorin"}}]}}
   resolver DB calls: 2 ['SELECT docs', 'SELECT vessels WHERE id IN (1, 2, 3)']
-- nesting multiplies: vessels -> docs -> vessel
   query: { vessels { docs { vessel { name } } } }
   result: {"data": {"vessels": [{"docs": [{"vessel": {"name": "MV Chennai Star"}}, {"vessel": {"name": "MV Chennai Star"}}, {"vessel": {"name": "MV Chennai Star"}}]}, {"docs": [{"vessel": {"name": "MV Kochi Pearl"}}, {"vessel": {"name": "MV Kochi Pearl"}}]}, {"docs": [{"vessel": {"name": "MV Tuticorin"}}, {"vessel": {"name": "MV Tuticorin"}}, {"vessel": {"name": "MV Tuticorin"}}]}]}}
   resolver DB calls: 12 ['SELECT vessels', 'SELECT docs of vessel 1', 'SELECT vessel 1', 'SELECT vessel 1', 'SELECT vessel 1', 'SELECT docs of vessel 2', 'SELECT vessel 2', 'SELECT vessel 2', 'SELECT docs of vessel 3', 'SELECT vessel 3', 'SELECT vessel 3', 'SELECT vessel 3']
== 5. errors: HTTP 200 with an "errors" list; null bubbles up to the nearest nullable field ==
-- a resolver error on a non-null field of a nullable parent
   query: { doc(id: 105) { id title } }
   result: {"data": {"doc": null}, "errors": [{"message": "title is redacted for this user", "locations": [{"line": 1, "column": 21}], "path": ["doc", "title"]}]}
   resolver DB calls: 1 ['SELECT doc 105']
-- the same error inside [Doc!]! under a non-null root field: data becomes null
   query: { docs(first: 8) { id title } }
   result: {"data": null, "errors": [{"message": "title is redacted for this user", "locations": [{"line": 1, "column": 23}], "path": ["docs", 4, "title"]}]}
   resolver DB calls: 1 ['SELECT docs']
-- a business error from a mutation, with extensions
   query: mutation { approveDoc(id: 102) { id status } }
   result: {"data": {"approveDoc": null}, "errors": [{"message": "an expired document cannot be approved", "locations": [{"line": 1, "column": 12}], "path": ["approveDoc"], "extensions": {"code": "FAILED_PRECONDITION"}}]}
   resolver DB calls: 1 ['UPDATE doc 102']
-- a successful mutation
   query: mutation { approveDoc(id: 103) { id status } }
   result: {"data": {"approveDoc": {"id": 103, "status": "APPROVED"}}}
   resolver DB calls: 1 ['UPDATE doc 103']
== 6. validation: rejected before any resolver runs ==
   { doc(id: 101) { title owner } }                           -> Cannot query field 'owner' on type 'Doc'.
   { doc { title } }                                          -> Argument 'Query.doc(id:)' of type 'Int!' is required, but it was not provided.
   { doc(id: "101") { title } }                               -> Int cannot represent non-integer value: "101"
   { doc(id: 101) }                                           -> Field 'doc' of type 'Doc' must have a selection of subfields. Did you mean 'doc { ... }'?
   { a: doc(id: 101) { title } a: doc(id: 102) { title } }    -> Fields 'a' conflict because they have differing arguments. Use different aliases on the fields to fetch both if this was intentional.
   { docs(filter: {status: SIGNED}) { id } }                  -> Value 'SIGNED' does not exist in 'Status' enum.
   query($x: Int) { doc(id: $x) { id } }                      -> Variable '$x' of type 'Int' used in position expecting type 'Int!'.
== 7. introspection: the schema describes itself ==
   Doc: id: Int!, title: String!, status: Status!, pages: Int, tags: [String!]!, vessel: Vessel!
   root types: Query Mutation | user types: ['Doc', 'DocFilter', 'Mutation', 'Query', 'SearchResult', 'Status', 'Vessel']
== 8. a hostile query: depth and size grow without limit ==
   1 x (docs { vessel }): depth 4, resolver DB calls 12, response 366 bytes
   2 x (docs { vessel }): depth 6, resolver DB calls 42, response 1,112 bytes
   3 x (docs { vessel }): depth 8, resolver DB calls 126, response 3,222 bytes
   4 x (docs { vessel }): depth 10, resolver DB calls 366, response 9,296 bytes
```

## 12. Common mistakes
- Making everything non-null (`!`): one failing field then wipes out its parents, even the whole `data` (Section 5).
- Resolving related objects one by one (N+1) instead of batching with a DataLoader or `@BatchMapping`.
- A DataLoader batch function that returns results in a different order than the keys, or one DataLoader shared across requests.
- No depth, cost or page-size limits on a public endpoint; lists without `first`.
- Monitoring only HTTP status codes (errors come with 200).
- Building query strings by concatenation instead of variables.
- Authorising at the endpoint instead of per field/object.
- Expecting HTTP caching to work for POST `/graphql`.
- Exposing internal database entities as the schema (every column becomes public API); design the schema for clients.
- Leaving introspection open on a public API by accident, or turning it off and breaking your own tooling.
- Anonymous operations: name them (`query DocCard { ... }`) so logs and metrics mean something.
- Breaking changes: removing a field without `@deprecated` first, or adding a required argument.

## 13. Every-corner checklist
- [ ] I can write a schema with object types, `!`, lists, enums, inputs with defaults, unions and interfaces, and say what each nullability choice means.
- [ ] I can write queries with arguments, aliases, variables, named and inline fragments, `@include`/`@skip` and `__typename`.
- [ ] I can explain execution: parse, validate, collect fields (with merging), resolve, complete.
- [ ] I can predict the response when a non-null field fails (null bubbling) and explain `data` + `errors` + `path` + `extensions`.
- [ ] I can name the main validation errors.
- [ ] I can explain and fix N+1 with DataLoader (batching, per-request cache, key order).
- [ ] I can protect an endpoint: depth, cost, pagination, timeouts, persisted queries, alias limits, introspection policy.
- [ ] I can sketch a Spring for GraphQL controller with `@QueryMapping`, `@BatchMapping`, `@MutationMapping` and an exception handler.
- [ ] I can choose between REST, GraphQL and gRPC for a given client.

## 14. Interview questions with answers
1. **GraphQL vs REST?** One endpoint and a typed schema where the client picks fields (no over- or under-fetching) vs many fixed resources that cache well over HTTP.
2. **What is a resolver?** A function per field that returns its value from the parent object, arguments and context; default resolvers read a property of the same name.
3. **Query vs mutation vs subscription?** Read; write (top-level fields executed in order); a stream of events, usually over WebSockets.
4. **What is the N+1 problem in GraphQL and the fix?** A list resolver plus one call per item for a nested field; DataLoader batches the keys of one level into one call and caches per request (`@BatchMapping` in Spring).
5. **How are errors returned?** An `errors` array (message, locations, path, extensions) next to `data`, usually with HTTP 200; partial data is normal.
6. **What happens when a non-null field's resolver fails?** The field can't be null, so the null propagates to the nearest nullable ancestor; if there is none, `data` is null.
7. **What are fragments for?** Reusing selections (often one per UI component) and selecting type-specific fields on unions and interfaces.
8. **What are aliases for?** Fetching the same field with different arguments in one query, and renaming keys.
9. **How do you secure a GraphQL API?** Authentication on the request, authorisation per field/object, depth and cost limits, pagination limits, timeouts, persisted queries for first-party clients, alias/batch limits, introspection policy.
10. **How do you cache GraphQL?** Normalised client caches by type and id, persisted queries over GET with HTTP caching, DataLoader and service-level caches on the server.
11. **How do you version a GraphQL API?** Usually you don't: add fields, deprecate old ones with `@deprecated`, remove them after usage drops (track field usage).
12. **Why use variables instead of putting values in the query?** Query text stays constant (cacheable, persistable, loggable), types are checked, and there is no string-building injection.

## 15. Scenario-based questions
1. **The DMS portal page shows 50 documents with vessel names and takes 2 s; the logs show 51 SQL queries.** N+1: add a DataLoader/`@BatchMapping` for `Doc.vessel` (one `WHERE id IN (...)`); check with the SQL log that it becomes 2 queries.
2. **One bad document makes the whole document list disappear in the app.** A non-null field failed inside `[Doc!]!` and the null bubbled to the root; make the item or the failing field nullable, and fix the resolver.
3. **Security finds that a 10-level nested query takes the API down.** Add depth (e.g. 8) and cost limits, require `first` with a maximum on lists, set request timeouts; for the mobile app use persisted queries.
4. **The mobile team wants document titles only; the web team wants full details with approvals.** GraphQL fits: one schema, each client selects its fields; fragments per screen component.
5. **A mutation `approveDoc` sometimes fails for business reasons and the UI shows "Something went wrong".** Return a typed result (`union ApproveResult = Doc | Expired | NotFound`) or an error with `extensions.code`, and handle each case in the UI.
6. **Grafana shows 0% errors but users report failures.** GraphQL returns 200 with `errors`; add metrics on error counts by `extensions.code` and operation name.
7. **A partner wants to integrate with the DMS.** A REST API with OpenAPI (or GraphQL with persisted queries and strict limits); partners prefer simple, cacheable, documented endpoints.
8. **The `docs` field returns 20,000 items for one vessel.** Cursor pagination (`docs(first: 50, after: $cursor)` returning a connection with `pageInfo`), with a maximum `first`.
9. **Two users see each other's data after adding caching.** A DataLoader or cache shared across requests; make loaders per request and include the user in any shared cache key.
10. **You need live updates when a document is approved.** A subscription over WebSockets with a pub/sub (Redis/Kafka) between pods, or simple polling/SSE if updates are rare.

## 16. Practice tasks
- In `gqllab.py`, make `Doc.title` nullable (`title: String`) and rerun Section 5: where does the null stop now?
- Write a query that returns each vessel with its approved and expired document counts using aliases.
- Add `first` to `Vessel.docs` and a depth limit of 6 to the lab's `run`, rejecting deeper queries.
- Change `GqlLab`'s batch mode so it also batches `Vessel.docs` and count the calls for `vessels { docs { vessel { name } } }`.
- The practice set: [day-13-practice-problems.md](day-13-practice-problems.md).

## 17. Quick revision
- GraphQL = typed schema + client-chosen selection + resolvers; one endpoint; the response mirrors the query.
- `!` = non-null; `[T!]!` = non-null list of non-null items; nullable by default is safer.
- Arguments, aliases (same field, different args), variables (fixed query text), fragments (reuse, unions), `@include`/`@skip`, `__typename`.
- Execution: parse → validate → collect fields (merge by response key) → resolve → complete.
- Errors: `data` + `errors` (message, path, extensions), HTTP 200; a failed non-null field nulls its nearest nullable ancestor.
- N+1: DataLoader batches per level, dedupes, caches per request, returns in key order.
- Limits: depth, cost, `first` maximums, timeouts, persisted queries, alias limits.
- Spring: `@QueryMapping`, `@MutationMapping`, `@SchemaMapping`, `@BatchMapping`, `@GraphQlExceptionHandler`.
- **Next:** Day 14, Spring WebFlux and reactive programming.
