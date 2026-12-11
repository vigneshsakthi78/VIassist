# Day R10: Jackson and OpenAPI (ObjectMapper Settings, java.time, Polymorphism, Views, Mix-ins, springdoc, Contract-First)

> **Who this is for:** a Spring Boot developer whose JSON "just works" until a date comes out as `[2026,12,24]`, a new field breaks a client, or Swagger shows a field the API never returns.
> **Goal for today:**
> - Know exactly what Spring Boot changes in Jackson.
> - Control dates, unknown fields, nulls, enums, big numbers and polymorphic types.
> - Hide fields per audience with views.
> - Annotate classes you can't edit with mix-ins.
> - Publish an OpenAPI document with springdoc, and know where it lies.
> - Generate code from a contract (contract-first).
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026:
> - JDK 21.0.13, **Spring Boot 3.5.16** with **Jackson 2.21.4**.
> - **springdoc-openapi 2.8.17** (swagger-core 2.2.47, swagger-ui 5.32.2).
> - **openapi-generator-maven-plugin 7.28.0**.
>
> All jars came from Maven Central. Real Spring Boot apps were started on local ports and called with `curl`. Anything marked **(from memory, not run on the box)** was not run.
>
> **Fixes after the first run (disclosed):**
> 1. In the first Jackson demo run, "read without mix-in" printed only `LegacyPoint@5e2a3040`, which proved nothing. I changed it to print the field values and added the plain-mapper line.
> 2. The first SNAKE_CASE example used a class with no camelCase names. I switched it to `BookingResponse`.
>
> I re-ran the whole demo after both changes. All other lines were unchanged.

---

## 0. The big picture

**One line:** Jackson turns Java objects into JSON and back. Spring MVC calls it for every `@RequestBody` and every returned object. springdoc reads your controllers *and asks Jackson-like questions* to describe the JSON in an OpenAPI document.

**Analogy:** Jackson is a translator at the port gate: Java on one side, JSON on the other. The `ObjectMapper` is the translator's rule book (date format, what to do with words it doesn't know). OpenAPI is the printed phrase book you give to visitors. If the phrase book and the translator disagree, visitors get confused. This happens more often than you think (sections 8.4 and 8.5).

```
HTTP body ──► MappingJackson2HttpMessageConverter ──► ObjectMapper.readValue ──► BookingRequest ──► @Valid ──► controller
controller return ──► ObjectMapper.writeValue ──► HTTP body
springdoc ──► reads @RestController + types (through swagger-core's ModelResolver) ──► /v3/api-docs (JSON) ──► Swagger UI
```

**New terms**
- **ObjectMapper**: the main Jackson object. It holds the configuration and caches serializers. It is thread-safe after configuration, so you create one and share it.
- **Serializer / deserializer**: the code that writes or reads one type.
- **Module**: a bundle of serializers/deserializers, e.g. `JavaTimeModule` for `java.time`.
- **Feature**: an on/off switch, e.g. `DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES`.
- **OpenAPI**: a standard (JSON/YAML) description of a REST API: paths, parameters, request and response schemas.
- **springdoc**: a library that generates an OpenAPI document from Spring MVC code at runtime and serves Swagger UI.
- **Code-first / contract-first**: write the Java and generate the document, or write the document and generate the Java.

---

## 1. What Spring Boot changes in Jackson (the most important table today)

**One line:** a plain `new ObjectMapper()` and the one Spring Boot injects behave differently, and most "it works in the app but not in my test" bugs come from this.

**Real output** (feature flags read from both mappers):
```
WRITE_DATES_AS_TIMESTAMPS:     plain=true boot=false
WRITE_DURATIONS_AS_TIMESTAMPS: plain=true boot=false
FAIL_ON_UNKNOWN_PROPERTIES:    plain=true boot=false
DEFAULT_VIEW_INCLUSION:        plain=true boot=false
FAIL_ON_EMPTY_BEANS:           plain=true boot=true
Boot modules: [Jdk8Module, jackson-module-parameter-names, jackson-datatype-jsr310, JsonMixinModule, JsonComponentModule]
```

What each line means:
- **Dates as ISO strings**, not numbers (`JacksonAutoConfiguration` disables `WRITE_DATES_AS_TIMESTAMPS`).
- **Unknown JSON fields are ignored.** This comes from Spring's `Jackson2ObjectMapperBuilder` default.
- **Fields without a `@JsonView` are hidden when a view is active** (`DEFAULT_VIEW_INCLUSION` off, also from `Jackson2ObjectMapperBuilder`).
- **Modules** for `Optional` (Jdk8), constructor parameter names, `java.time`, plus Boot's own `@JsonMixin` and `@JsonComponent` support.

**How to change it in Boot**, three ways from smallest to biggest:
1. **Properties** (from memory, not run on the box, except naming, which was run in section 8.5):
   ```yaml
   spring.jackson:
     property-naming-strategy: SNAKE_CASE
     default-property-inclusion: non_null
     deserialization:
       fail-on-unknown-properties: true
     serialization:
       write-dates-as-timestamps: false
     time-zone: Asia/Kolkata
   ```
2. **A `Jackson2ObjectMapperBuilderCustomizer` bean.** It adds to Boot's settings and keeps everything else (from memory, not run on the box):
   ```java
   @Bean Jackson2ObjectMapperBuilderCustomizer longsAsStrings() {
     return b -> b.serializerByType(Long.class, ToStringSerializer.instance);
   }
   ```
3. **Your own `@Bean ObjectMapper`.** This replaces Boot's mapper completely, and with it every default in the table above. Do this only if you really mean it.

**Gotcha: tests.** A unit test that does `new ObjectMapper()` tests a *different* mapper from production. Inject the real one with `@JsonTest` or `@Autowired ObjectMapper`, or build it with `Jackson2ObjectMapperBuilder.json().build()`, which is close but not identical to Boot's (from memory, not run on the box).

---

## 2. java.time: dates and instants

**One line:** without `JavaTimeModule`, Jackson refuses `LocalDate`. With the module but timestamps on, you get arrays and epoch numbers. With timestamps off (Boot's default) you get ISO-8601 strings.

**Real output** (`record Voyage(String code, LocalDate eta, Instant updated, BigDecimal cost)`):
```
plain new ObjectMapper()             -> InvalidDefinitionException: Java 8 date/time type `java.time.LocalDate` not supported by default: add Module "com.fasterxml.jackson.datatype:jackson-datatype-jsr310" to enable handling ...
plain + JavaTimeModule               -> {"code":"MSC-2041","eta":[2026,12,24],"updated":1796801400.000000000,"cost":1500.50}
plain + module, timestamps off       -> {"code":"MSC-2041","eta":"2026-12-24","updated":"2026-12-09T07:30:00Z","cost":1500.50}
Spring Boot's ObjectMapper           -> {"code":"MSC-2041","eta":"2026-12-24","updated":"2026-12-09T07:30:00Z","cost":1500.50}
Boot reads "2026-12-24" + offset ts  -> Voyage[code=X, eta=2026-12-24, updated=2026-12-09T07:30:00Z, cost=1]
Boot reads bad date                  -> InvalidFormatException: Cannot deserialize value of type `java.time.LocalDate` from String "24-12-2026": ... could not be parsed at index 0
```
**Dry run of the 4th line of input:** `"updated":"2026-12-09T13:00:00+05:30"`. `InstantDeserializer` parses an offset date-time. 13:00 at +05:30 is 07:30 UTC, so the `Instant` is `2026-12-09T07:30:00Z`. An `Instant` has no zone, so it always prints in UTC with `Z`.

**Which type to use in an API:**
| Java type | JSON | Use for |
|---|---|---|
| `LocalDate` | `"2026-12-24"` | a calendar date (ETA day, birthday) |
| `LocalDateTime` | `"2026-12-24T10:15:00"` (no zone!) | avoid in APIs: the receiver can't know the zone |
| `Instant` | `"2026-12-09T07:30:00Z"` | a moment in time (audit fields) |
| `OffsetDateTime` | `"2026-12-09T13:00:00+05:30"` | a moment *and* the offset the user saw |
| `ZonedDateTime` | offset string; the zone id is lost unless configured | rarely; prefer `OffsetDateTime` in JSON |

**Custom format for one field:** `@JsonFormat(shape = STRING, pattern = "dd-MM-yyyy") LocalDate eta` (from memory, not run on the box). With that annotation, "24-12-2026" would parse.

**Gotchas**
- `spring.jackson.time-zone` affects `java.util.Date`/`Calendar` formatting, and *adjusting* `OffsetDateTime`/`ZonedDateTime` only when `ADJUST_DATES_TO_CONTEXT_TIME_ZONE` is on (the default). It never changes an `Instant` (from memory, not run on the box).
- `java.util.Date` prints as epoch millis by default in a plain mapper. Boot prints ISO with `+00:00` (from memory, not run on the box).

---

## 3. Unknown, missing and null fields

**One line:** with Boot, unknown fields are ignored and missing fields become `null`/`0`. A plain mapper fails on unknown fields. You choose the strictness per class or globally.

**Real output:**
```
plain, Voyage + unknown field        -> UnrecognizedPropertyException: Unrecognized field "draft" (class demo.Model$Voyage), not marked as ignorable (4 known properties: "eta", "updated", "code", "cost")
Boot, Voyage + unknown field         -> Voyage[code=X, eta=null, updated=null, cost=null]
plain, @JsonIgnoreProperties(ignoreUnknown) -> Port[unlocode=INMAA, name=Chennai]
missing field -> null                -> Voyage[code=X, eta=null, updated=null, cost=null]
null into primitive long (default)   -> Shipment[id=0, status=DELAYED]
null into primitive, FAIL_ON_NULL_FOR_PRIMITIVES -> MismatchedInputException: Cannot map `null` into type `long` ...
```

**Why lenient is the right default for APIs (Postel's rule):** if the server adds a field next month, old clients that ignore unknown fields keep working. A strict client breaks on every additive change.

**Where strictness helps:** config files, and internal message contracts where a typo (`"contaners"`) silently becoming `null` would hide a bug. Use `@JsonIgnoreProperties(ignoreUnknown = false)` on that class, or a separate strict `ObjectMapper`.

**Required fields:** Jackson does **not** enforce "required" on its own. `@JsonProperty(required = true)` is only checked for creator (constructor/record) parameters, and only when `FAIL_ON_MISSING_CREATOR_PROPERTIES` is on (from memory, not run on the box). The normal Spring way is Bean Validation: `@NotNull` plus `@Valid`, as in section 8.

**Writing nulls:**
```
Berth with null note (@JsonInclude NON_NULL) -> {"id":"B7"}
Voyage with nulls, mapper NON_NULL           -> {"code":"X"}
```
Inclusion options:
- `NON_NULL` skips nulls.
- `NON_EMPTY` also skips `""`, empty collections and `Optional.empty()`.
- `NON_DEFAULT` also skips `0` and `false`. Be careful: then clients can't tell 0 from "missing".

---

## 4. Enums, big numbers and money

**Real output:**
```
enum with @JsonProperty              -> {"id":9007199254740993,"status":"on-time"}
unknown enum value                   -> InvalidFormatException: Cannot deserialize value of type `demo.Model$Status` from String "LOST": not one of the values accepted for Enum class: [DELAYED, on-time]
unknown enum, READ_UNKNOWN_ENUM_VALUES_AS_NULL -> Shipment[id=1, status=null]
long as string (for JavaScript)      -> {"id":"9007199254740993","status":"DELAYED"}
JS Number(9007199254740993) would be -> 9007199254740992 (precision lost)
BigDecimal 1.10 round trip           -> 1.10
double 0.1+0.2 as JSON               -> 0.30000000000000004
```
**What these show:**
- **Enums** are written with `name()` unless you use `@JsonProperty("on-time")` on the constant or `@JsonValue` on a method. Unknown values fail by default. `READ_UNKNOWN_ENUM_VALUES_AS_NULL` or `READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE` (with `@JsonEnumDefaultValue`) make clients survive new values.
- **Large longs**: a JavaScript number is a double, with 53 bits of precision. Any id above 2^53 = 9,007,199,254,740,992 changes silently in the browser: `…993` becomes `…992`. That last line is my Java check of the same double conversion, since a browser was not run. If an Angular client will read 64-bit ids, send them as strings (`ToStringSerializer`).
- **Money**: use `BigDecimal`. The scale is kept (1.10 stays 1.10) and there is no binary rounding error. Never use `double` for money. Optionally set `JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN` to avoid `1E+3` (from memory, not run on the box).

---

## 5. Polymorphic types: one field, many shapes

**One line:** `@JsonTypeInfo` + `@JsonSubTypes` add a type id property (here `"kind"`) when writing and use it to pick the subclass when reading.

```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind")
@JsonSubTypes({ @JsonSubTypes.Type(value = FuelCost.class, name = "fuel"), @JsonSubTypes.Type(value = PortCost.class, name = "port") })
public sealed interface Cost permits FuelCost, PortCost { BigDecimal amount(); }
public record FuelCost(BigDecimal amount, double tonnes) implements Cost {}
public record PortCost(BigDecimal amount, String port) implements Cost {}
```
**Real output:**
```
write List<Cost>                     -> [{"kind":"fuel","amount":1200.50,"tonnes":40.5},{"kind":"port","amount":300,"port":"INMAA"}]
read back                            -> [FuelCost[amount=1200.50, tonnes=40.5], PortCost[amount=300, port=INMAA]]
missing kind                         -> InvalidTypeIdException: Could not resolve subtype of [simple type, class demo.Model$Cost]: missing type id property 'kind'
unknown kind                         -> InvalidTypeIdException: Could not resolve type id 'canal' as a subtype of `demo.Model$Cost`: known type ids = [fuel, port]
write List<Cost> WITHOUT TypeReference -> [{"amount":1200.50,"tonnes":40.5},{"amount":300,"port":"INMAA"}]
```
**The last line is a real trap.** `writeValueAsString(list)` sees a `List<Object>` at runtime (type erasure). So Jackson writes each element as its concrete record, which has no `@JsonTypeInfo`, and **the `kind` disappears**. Use `writerFor(new TypeReference<List<Cost>>(){})`, or wrap the list in a class with a typed field `List<Cost> costs`. In Spring MVC, a controller returning `List<Cost>` is fine because Spring passes the generic return type.

**How reading works inside** (simplified):
1. `AsPropertyTypeDeserializer` reads tokens until it finds `"kind"`. Any earlier properties are buffered in a `TokenBuffer`, so `"kind"` does not have to come first. It still costs a little memory, which is why `"kind"` first is faster.
2. The id is looked up in a map `{"fuel" → FuelCost, "port" → PortCost}` (`TypeNameIdResolver`).
3. The buffered tokens plus the rest are replayed into `FuelCost`'s deserializer.

**What happens with a missing or unknown id** depends on `defaultImpl` and two features. This was checked on all 1,280 real combinations in practice P2:
| Situation | No `defaultImpl` | With `defaultImpl = Z` |
|---|---|---|
| Missing or unknown id, `FAIL_ON_INVALID_SUBTYPE` on (default) | `InvalidTypeIdException` | `Z` |
| Missing or unknown id, `FAIL_ON_INVALID_SUBTYPE` off | `null` (no error!) | `Z` |
| Then, with `FAIL_ON_UNKNOWN_PROPERTIES` on | – | fails if the JSON has fields `Z` doesn't know |

**Security: never use `Id.CLASS` or default typing on untrusted input.** `@JsonTypeInfo(use = Id.CLASS)` or `activateDefaultTyping(...)` lets the JSON name *any* class on the classpath. That has caused many remote-code-execution CVEs ("gadget" classes). Use `Id.NAME` with an explicit list. If you must use class names, configure a `PolymorphicTypeValidator` allow-list (from memory, not run on the box).

**Alternative without annotations on the interface:** Jackson 2.12+ supports `@JsonTypeInfo(use = Id.DEDUCTION)`, which picks the subtype from which fields are present (from memory, not run on the box).

---

## 6. `@JsonView`: one class, several audiences

**One line:** tag fields with marker interfaces. When writing "with view V", only fields whose view is V or a parent of V are written.

```java
public static class Views { public interface Public {} public interface Internal extends Public {} }
public static class Crew {
  @JsonView(Views.Public.class)   public String name;
  @JsonView(Views.Internal.class) public String passport;
  public String rank;              // no view
}
```
**Real output:**
```
no view                              -> {"name":"Ravi","passport":"P1234567","rank":"Chief Officer"}
Boot, view Public                    -> {"name":"Ravi"}
Boot, view Internal                  -> {"name":"Ravi","passport":"P1234567"}
plain (DEFAULT_VIEW_INCLUSION on), Public -> {"name":"Ravi","rank":"Chief Officer"}
```
**Dry run, "Boot, view Public":**
- `name` has view Public. Is Public assignable to Public? Yes → write it.
- `passport` has view Internal. Is Public an Internal? No → skip it.
- `rank` has no view, and `DEFAULT_VIEW_INCLUSION` is false in Boot → skip it.

In the plain mapper, `rank` *is* written because the default there is true. That is the same class giving two different answers.

**In Spring MVC:** put `@JsonView(Views.Public.class)` on the controller method. The real `GET /api/bookings/crew` returned `{"name":"Ravi"}`.

**When not to use views:** when public and internal responses really differ in structure. Separate DTO records are clearer and safer: you can't forget a view annotation and leak a passport number.

---

## 7. Mix-ins and other ways to control classes you can't edit

**One line:** a mix-in is an abstract class whose annotations Jackson pretends are on the real target class. It is useful for third-party or generated classes.

```java
public abstract static class LegacyPointMixIn {
  @JsonCreator LegacyPointMixIn(@JsonProperty("latitude") double lat, @JsonProperty("longitude") double lon, @JsonProperty("secret") String s) {}
  @JsonProperty("latitude") abstract double getLat();
  @JsonProperty("longitude") abstract double getLon();
  @JsonIgnore abstract String getSecret();
}
ObjectMapper mixed = boot.copy().addMixIn(LegacyPoint.class, LegacyPointMixIn.class);
```
**Real output:**
```
LegacyPoint without mix-in           -> {"lat":13.08,"lon":80.27,"secret":"s3cr3t"}
LegacyPoint with mix-in              -> {"latitude":13.08,"longitude":80.27}
read with mix-in                     -> 1.5,2.5
read without mix-in (Boot)           -> 1.5,2.5 secret=null
read without mix-in (plain mapper)   -> InvalidDefinitionException: Cannot construct instance of `demo.Model$LegacyPoint` (no Creators, like default constructor, exist): cannot deserialize from Object value (no delegate- or property-based Creator)
```
**Surprise worth understanding (the last two lines).** `LegacyPoint` has only a 3-argument constructor and no annotations.
- **Boot's mapper** includes `ParameterNamesModule`, and the Boot Maven parent compiles with `-parameters`. So Jackson could read the constructor parameter names `lat`, `lon`, `secret` and use that single constructor as the creator, with the missing `secret` set to `null`.
- **The plain mapper** has no way to know the names, so it fails.

**Gotcha.** The same class can deserialize in the app but fail in a library built without `-parameters`. Records always work, because their component names are kept in the class file.

**In Spring Boot**, annotate the mix-in with `@JsonMixin(LegacyPoint.class)` and Boot registers it through `JsonMixinModule` (from memory, not run on the box).

**Other tools for the same job:**
- `@JsonComponent` for a custom `JsonSerializer`/`JsonDeserializer`, registered by Boot.
- `SimpleModule.addSerializer(...)`, as with `ToStringSerializer` for longs in section 4.
- `@JsonAlias("old_name")` accepts old names on read.
- `@JsonUnwrapped` flattens a nested object.
- `@JsonAnySetter`/`@JsonAnyGetter` keep unknown fields in a `Map`.

### 7.1 Naming strategies and the tree model (real output)
```
SNAKE_CASE                           -> {"booking_id":"BK-1","voyage_code":"MSC-2041","containers":3,"total":10}
tree.at("/voyage/legs/1/port")       -> SGSIN
convertValue(Map -> Port)            -> Port[unlocode=SGSIN, name=Singapore]
```
**`SNAKE_CASE` does not split acronyms, but `KEBAB_CASE` does** (both checked on 3,000 random names against real Jackson in practice P1):
- `HTMLParser` → `htmlparser` in snake case, but `html-parser` in kebab case.
- `userID` → `user_id`.

Why: `SnakeCaseStrategy` has its own loop that adds `_` only before an upper-case letter that follows a non-upper-case one. Kebab and dot case share `translateLowerCaseWithSeparator`, which treats the last capital of a run as the start of a new word. If you rename a field to an acronym, check the JSON name.

- `readTree` gives a `JsonNode` tree. `at("/a/b/0")` uses JSON Pointer (RFC 6901). It is good for one or two fields from a big payload.
- `convertValue` converts between types in memory without writing a string: Map ↔ POJO.

### 7.2 How serialization works inside, with equivalent simple code
On the first `writeValue(obj)`:
1. `SerializerProvider.findValueSerializer(obj.getClass())` → the cache misses, so `BeanSerializerFactory` *introspects* the class. It finds getters, fields and annotations, applies the naming strategy and the views, and builds a `BeanSerializer` holding an array of `BeanPropertyWriter`s, one per property.
2. That serializer is cached (a `ConcurrentHashMap`-like `SerializerCache` keyed by type), so later calls skip step 1. **This is why you must reuse one `ObjectMapper`**: a new mapper per request repeats the expensive introspection every time.
3. Writing = for each `BeanPropertyWriter`: get the value (method handle or reflection), then call the value's serializer, which writes to a streaming `JsonGenerator` (tokens straight to the output buffer, no intermediate tree).

My own equivalent code, to show the idea (not Jackson's source):
```java
class TinyJson {
  private final Map<Class<?>, List<Method>> cache = new ConcurrentHashMap<>();
  String write(Object o) throws Exception {
    if (o == null) return "null";
    if (o instanceof String s) return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    if (o instanceof Number || o instanceof Boolean) return o.toString();
    List<Method> getters = cache.computeIfAbsent(o.getClass(), c -> Arrays.stream(c.getMethods())   // introspect once per class
        .filter(m -> m.getParameterCount() == 0 && m.getName().startsWith("get") && !m.getName().equals("getClass"))
        .sorted(Comparator.comparing(Method::getName)).toList());
    StringJoiner sj = new StringJoiner(",", "{", "}");
    for (Method g : getters) sj.add('"' + Character.toLowerCase(g.getName().charAt(3)) + g.getName().substring(4) + "\":" + write(g.invoke(o)));
    return sj.toString();
  }
}
```
**Complexity:**
- Introspection is O(methods) once per class.
- Each write is O(size of the object graph).
- The real Jackson also handles cycles (you get an error unless you use `@JsonManagedReference`/`@JsonIdentityInfo`), escapes, and streams instead of building strings.

**Thread safety:**
- `ObjectMapper` is safe to share *after* configuration. Changing it while in use is not safe.
- `ObjectReader`/`ObjectWriter` (from `readerFor`, `writerWithView`, …) are immutable and fully thread-safe. They are the right way to get "a slightly different mapper" per call.
- `copy()` makes an independent mapper. The demo used it so each experiment didn't change Boot's shared bean.

---

## 8. springdoc-openapi (code-first)

**One line:** add `springdoc-openapi-starter-webmvc-ui`. It scans your `@RestController`s at startup and serves `/v3/api-docs` (JSON), `/v3/api-docs.yaml` and Swagger UI at `/swagger-ui.html`.

### 8.1 Setup (real)
```xml
<dependency>
  <groupId>org.springdoc</groupId><artifactId>springdoc-openapi-starter-webmvc-ui</artifactId><version>2.8.17</version>
</dependency>
```
- **Versions:** springdoc 2.8.x is the line for Spring Boot 3.x. On Maven Central the latest line was 3.2.1, which targets Spring Boot 4 (my reading of the release line, not tested here).
- **Real startup log:** `SpringDoc /v3/api-docs endpoint is enabled by default. To disable it in production, set the property 'springdoc.api-docs.enabled=false'` and the same for `/swagger-ui.html`.
- **Real HTTP:**
  - `GET /swagger-ui.html` → `302` to `/swagger-ui/index.html`.
  - That page → `200 text/html`.
  - `/v3/api-docs/swagger-config` → `{"configUrl":"/v3/api-docs/swagger-config",...,"url":"/v3/api-docs",...}`.
  - With `springdoc.api-docs.path=/openapi`, the document moved to `/openapi`, and `/v3/api-docs` returned `404`.

### 8.2 Annotating (the controller that was run)
```java
@RestController @RequestMapping("/api/bookings") @Tag(name = "Bookings", description = "Container bookings on a voyage")
class BookingController {
  @PostMapping
  @Operation(summary = "Create a booking")
  @ApiResponse(responseCode = "201", description = "Created")
  @ApiResponse(responseCode = "400", description = "Validation failed")
  ResponseEntity<BookingResponse> create(@Valid @RequestBody BookingRequest r) { ... }

  @GetMapping("/{id}") @Operation(summary = "Get a booking by id")
  BookingResponse get(@PathVariable String id, @RequestParam(defaultValue = "false") boolean withCosts) { ... }
}

@Schema(description = "A booking request")
public record BookingRequest(
    @NotBlank @Size(max = 12) @Schema(example = "MSC-2041") String voyageCode,
    @NotNull @Min(1) @Max(500) Integer containers,
    @Email String contact,
    @NotNull List<Cost> costs) {}
```

### 8.3 What it generated (real `/v3/api-docs`, excerpts)
```json
"openapi": "3.1.0",
"BookingRequest": { "type": "object", "description": "A booking request",
  "properties": {
    "voyageCode": { "type": "string", "example": "MSC-2041", "maxLength": 12, "minLength": 0 },
    "containers": { "type": "integer", "format": "int32", "maximum": 500, "minimum": 1 },
    "contact":    { "type": "string", "format": "email" },
    "costs":      { "type": "array", "items": { "$ref": "#/components/schemas/Cost" } } },
  "required": [ "containers", "costs", "voyageCode" ] },
"Cost": { "discriminator": { "propertyName": "kind" },
  "oneOf": [ { "$ref": "#/components/schemas/FuelCost" }, { "$ref": "#/components/schemas/PortCost" } ],
  "properties": { "kind": { "type": "string" } }, "required": [ "kind" ] },
"FuelCost": { "allOf": [ { "$ref": "#/components/schemas/Cost" },
  { "type": "object", "properties": { "amount": { "type": "number" }, "tonnes": { "type": "number", "format": "double" } } } ] },
"withCosts" query param: { "required": false, "schema": { "type": "boolean", "default": false } }
```
**What springdoc read from where:**
- `@NotBlank`/`@NotNull` → `required`.
- `@Size(max)` → `maxLength`, plus `minLength: 0` because the default min is 0.
- `@Min`/`@Max` → `minimum`/`maximum`.
- `@Email` → `format: email`.
- `@Schema(example)` → `example`.
- `@Tag` → `tags`.
- `@Operation(summary)` → `summary`.
- The method name → `operationId`.
- `@RequestParam(defaultValue)` → `default`.
- `@JsonTypeInfo` + `@Schema(oneOf, discriminatorProperty)` → `oneOf` + `discriminator`.

**Real things it got wrong or left out. Know these before you trust a generated doc:**
1. **The 400 response is documented with the success body.** `@ApiResponse(responseCode = "400", description = ...)` without `content` inherited the method's return type, so the doc says a 400 returns a `BookingResponse`. The real 400 body was the Boot error JSON (8.4). Fix: `@ApiResponse(responseCode = "400", content = @Content(schema = @Schema(implementation = ProblemDetail.class)))` (from memory, not run on the box).
2. **`@Positive double tonnes` did not appear** as a minimum in the `FuelCost` schema. I did not find out why. Don't assume every constraint is documented: check the output.
3. **Media type `*/*`** for responses, because the methods don't declare `produces`. Add `produces = MediaType.APPLICATION_JSON_VALUE` if clients generate code from the doc.
4. **The view mismatch.** For `@JsonView(Views.Public.class)` on `GET /crew`, springdoc generated a schema `Crew_Public` with properties **`name` and `rank`**. The real response was **`{"name":"Ravi"}`** because Boot has `DEFAULT_VIEW_INCLUSION` off. So the document promises a `rank` field that never comes. (springdoc has its own view-inclusion setting; I did not try it, so this is from memory, not run on the box.)
5. **The naming-strategy mismatch** (8.5).

### 8.4 Validation errors (real output)
```
POST valid    -> {"bookingId":"BK-1","voyageCode":"MSC-2041","containers":3,"total":1500.50} 201
POST invalid  -> {"timestamp":"2026-12-09T07:39:52.657+00:00","status":400,"error":"Bad Request","path":"/api/bookings"} 400
POST unknown kind -> (same shape) 400; log: HttpMessageNotReadableException: JSON parse error: Could not resolve type id 'canal' as a subtype of `demo.Model$Cost`: known type ids = [fuel, port]
with spring.mvc.problemdetails.enabled=true:
POST invalid  -> {"type":"about:blank","title":"Bad Request","status":400,"detail":"Invalid request content.","instance":"/api/bookings"} 400 application/problem+json
```
The server log listed all 3 field errors: `voyageCode` must not be blank, `containers` must be ≤ 500, `contact` must be a well-formed email. But **neither error body tells the client which fields failed**. Add a `@RestControllerAdvice` that maps `MethodArgumentNotValidException` to a `ProblemDetail` with a `errors` list, and document that in OpenAPI (from memory, not run on the box).

### 8.5 The naming-strategy trap and its fix (real output)
With `spring.jackson.property-naming-strategy=SNAKE_CASE`:
```
POST {"voyage_code":"MSC-1",...}  -> {"booking_id":"BK-1","voyage_code":"MSC-1","containers":2,"total":5} 201
POST {"voyageCode":"MSC-1",...}   -> 400   (voyage_code missing → @NotBlank fails; voyageCode ignored as unknown)
springdoc BookingResponse properties: ['bookingId', 'voyageCode', 'containers', 'total']   ← the doc is still camelCase!
```
swagger-core describes models with **its own** Jackson mapper, which doesn't know Boot's settings. Fix (real):
```java
@Bean io.swagger.v3.core.jackson.ModelResolver modelResolver(ObjectMapper om) { return new io.swagger.v3.core.jackson.ModelResolver(om); }
```
After the fix:
```
BookingResponse: ['booking_id', 'voyage_code', 'containers', 'total']
BookingRequest:  ['voyage_code', 'containers', 'contact', 'costs'] required ['containers', 'costs', 'voyage_code']
```

### 8.6 Production settings (from memory, not run on the box)
```yaml
springdoc:
  api-docs.enabled: ${API_DOCS:false}     # or keep it on behind auth
  swagger-ui.enabled: ${API_DOCS:false}
  packages-to-scan: com.mack.api
  paths-to-match: /api/**
```
With Spring Security, permit `/v3/api-docs/**`, `/swagger-ui/**` and `/swagger-ui.html` only where you want them. A global `@SecurityScheme` adds the JWT "Authorize" button.

---

## 9. Contract-first with openapi-generator (real)

**One line:** write `port-api.yaml` first, generate a Java **interface** and models at build time, and implement the interface. The contract can't drift from the code, because the code is generated from it.

```yaml
paths:
  /ports/{code}:
    get:
      operationId: getPort
      tags: [ports]
      parameters:
        - { name: code, in: path, required: true, schema: { type: string, pattern: '^[A-Z]{5}$' } }
      responses:
        '200': { description: OK, content: { application/json: { schema: { $ref: '#/components/schemas/Port' } } } }
        '404': { description: Not found }
components:
  schemas:
    Port: { type: object, required: [code, name],
            properties: { code: { type: string, example: INMAA }, name: { type: string, maxLength: 60 }, berths: { type: integer, minimum: 0 } } }
```
Plugin configuration (the build ran in about 5.6 s):
- `generatorName=spring`
- `interfaceOnly=true`, `useSpringBoot3=true`, `useTags=true`, `skipDefaultInterface=true`
- `openApiNullable=false`, `documentationProvider=none`, `annotationLibrary=none`

**It generated** `demo/api/PortsApi.java`, `demo/api/ApiUtil.java` and `demo/model/Port.java`. The interface, cut down (real):
```java
@Validated
public interface PortsApi {
    String PATH_GET_PORT = "/ports/{code}";
    @RequestMapping(method = RequestMethod.GET, value = PortsApi.PATH_GET_PORT, produces = { "application/json" })
    @Valid ResponseEntity<Port> getPort(@Pattern(regexp = "^[A-Z]{5}$") @PathVariable("code") String code);
}
```
The model has `@NotNull` on `code` and `name`, `@Size(max = 60)` on `name`, `@Min(0)` on `berths`, `@JsonProperty` on every getter, and a constructor taking the required fields.

You write only the body:
```java
@RestController
static class PortsController implements PortsApi {
  @Override public ResponseEntity<Port> getPort(String code) {
    return "INMAA".equals(code) ? ResponseEntity.ok(new Port("INMAA", "Chennai").berths(24)) : ResponseEntity.notFound().build();
  }
}
```
**Real calls:**
```
GET /ports/INMAA -> {"code":"INMAA","name":"Chennai","berths":24} 200
GET /ports/SGSIN ->  404
GET /ports/inmaa -> {"timestamp":"...","status":500,"error":"Internal Server Error","path":"/ports/inmaa"} 500
                    log: jakarta.validation.ConstraintViolationException: getPort.code: must match "^[A-Z]{5}$"
```
**Real trap:** the pattern *is* enforced, but as a **500**, because the generated interface has class-level `@Validated`. Spring's `MethodValidationPostProcessor` throws `ConstraintViolationException`, which MVC does not map to 400 by default. Add `@ExceptionHandler(ConstraintViolationException.class)` returning 400 (from memory, not run on the box).

**Also from the build:** my first pom listed `jackson-databind-nullable`. It isn't needed with `openApiNullable=false`, and it wasn't in the local repository for the offline build, so I removed it. Disclosed.

### Code-first vs contract-first
| | Code-first (springdoc) | Contract-first (openapi-generator) |
|---|---|---|
| Source of truth | Java code | the YAML file |
| Speed to start | fastest | slower: design the YAML first |
| Drift risk | the doc can lie (8.3 items 1, 4, 5) | the server can't drift; a missing operation is a compile error |
| Parallel work | the frontend waits for a running backend | the frontend generates an Angular client from the same YAML on day 1 |
| Review | review Java diffs | review the API design as a YAML diff (API-first governance) |
| Pain points | annotation clutter | generator quirks, generated code style, regeneration on every build |

**Rule of thumb:**
- For public or partner APIs, or many teams sharing a contract, go contract-first.
- For an internal service owned by one team, code-first is fine, but test the generated doc in CI (for example, diff `/v3/api-docs` against a committed copy).

---

## 10. Gotchas (quick list)

1. `new ObjectMapper()` ≠ Boot's mapper. It differs in dates, unknown fields, views and modules (table in section 1).
2. Your own `@Bean ObjectMapper` drops all of Boot's defaults. Prefer a `Jackson2ObjectMapperBuilderCustomizer`.
3. Without `WRITE_DATES_AS_TIMESTAMPS=false`, dates come out as arrays and numbers.
4. `LocalDateTime` in an API has no zone. Use `Instant` or `OffsetDateTime`.
5. `writeValueAsString(List<Subtype>)` loses the `@JsonTypeInfo` id (type erasure). Use `writerFor(TypeReference)`.
6. `FAIL_ON_INVALID_SUBTYPE=false` turns a bad type id into a **silent `null`**.
7. `Id.CLASS` or default typing on untrusted JSON is a remote-code-execution risk.
8. In Boot, fields without a view are hidden under `@JsonView`. springdoc still documents them.
9. springdoc ignores `spring.jackson.property-naming-strategy` unless you pass Boot's mapper into a `ModelResolver` bean.
10. `SNAKE_CASE` keeps acronyms together (`HTMLParser` → `htmlparser`); `KEBAB_CASE` splits them (`html-parser`).
11. A long id above 2^53 changes in JavaScript. Send it as a string.
12. Generated contract-first interfaces turn `@Pattern` failures on path variables into 500 unless you map `ConstraintViolationException`.

---

## 11. Interview questions and answers

**Q1. How does Spring Boot configure Jackson, and how do you customise it safely?**
`JacksonAutoConfiguration` builds the `ObjectMapper` through `Jackson2ObjectMapperBuilder`:
- It registers the well-known modules and `spring.jackson.*` properties.
- It turns off timestamps for dates and fails on unknown properties = false.

Customise with properties or a `Jackson2ObjectMapperBuilderCustomizer`. Declaring your own `ObjectMapper` bean replaces all of it.

**Q2. Why is `ObjectMapper` expensive to create and safe to share?**
It caches the serializers and deserializers it builds by introspecting classes. After configuration it is read-only, so it is thread-safe. Use `ObjectReader`/`ObjectWriter` for per-call variations.

**Q3. Explain `@JsonTypeInfo` options.**
- `use`: `NAME` (logical names, safe), `CLASS` (FQCN, dangerous), `DEDUCTION` (picked from the fields present).
- `include`: `PROPERTY`, `EXISTING_PROPERTY`, `WRAPPER_OBJECT`, `WRAPPER_ARRAY`, `EXTERNAL_PROPERTY`.
- `defaultImpl` handles a missing or unknown id.

**Q4. How would you send different fields to admins and normal users?**
Separate DTOs (best), or `@JsonView` with a view chosen per endpoint, or dynamically with `MappingJacksonValue.setSerializationView`. Remember Boot's `DEFAULT_VIEW_INCLUSION=false`.

**Q5. What is a mix-in?**
An abstract class or interface whose Jackson annotations are applied to another class: `addMixIn(Target, MixIn)` or `@JsonMixin` in Boot. Use it for third-party and generated classes.

**Q6. How do you keep API clients compatible when you add fields or enum values?**
- Clients ignore unknown properties.
- For enums: `READ_UNKNOWN_ENUM_VALUES_AS_NULL` or using a default value.
- Server side: only additive changes in a version. Use `@JsonAlias` for renamed fields. A new major version for breaking changes.

**Q7. springdoc vs springfox?**
Springfox is unmaintained and doesn't support Spring Boot 3. springdoc supports Boot 3 (2.x line) and OpenAPI 3.1 (the real doc said `"openapi": "3.1.0"`), and it reads Bean Validation and Jackson annotations.

**Q8. Code-first vs contract-first?** See the table in section 9. The deciding questions are who consumes the API and whether the frontend and backend need to work in parallel.

**Q9. Why might Swagger show a field the API never returns?**
springdoc uses its own model resolver and settings. Views (`DEFAULT_VIEW_INCLUSION`), naming strategy, and custom serializers can all differ from the runtime mapper. Wire Boot's `ObjectMapper` into a `ModelResolver`, and diff the doc against real responses in tests.

**Q10. How do you serialize `BigDecimal` and 64-bit ids for a JavaScript client?**
`BigDecimal` as a number keeps its scale, but a JS client still parses it as a double. For exact money in JS, send strings or minor units (paise). 64-bit ids go as strings via `ToStringSerializer`.

---

## 12. Scenario questions

1. **After a library upgrade, all `LocalDate` fields in a Kafka message come out as `[2026,12,24]`.**
   The producer builds its own `new ObjectMapper().registerModule(new JavaTimeModule())` without disabling timestamps. Inject Boot's mapper, or disable `WRITE_DATES_AS_TIMESTAMPS`.
2. **A partner sends a new enum value `"DIVERTED"` and every message fails.**
   The default is an `InvalidFormatException`. Enable `READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE` with an `UNKNOWN` constant marked `@JsonEnumDefaultValue`, and alert on it.
3. **The Angular team says booking id `9007199254740993` shows as `…992`.**
   That is double precision in JS. Serialize ids as strings, globally or with `@JsonSerialize(using = ToStringSerializer.class)`.
4. **Swagger shows `voyageCode`, but the API only accepts `voyage_code`.**
   A naming strategy is configured in Boot, but springdoc uses its own mapper. Add the `ModelResolver` bean (real fix in section 8.5).
5. **A security review flags `@JsonTypeInfo(use = Id.CLASS)` on a request DTO.**
   Switch to `Id.NAME` with `@JsonSubTypes`. If you can't, add a `PolymorphicTypeValidator` allow-list for your own package.
6. **The mobile team wants the API now, but the backend needs 3 weeks.**
   Go contract-first. Agree the YAML, generate mock servers and clients, generate the Spring interface, and implement it later.

---

## 13. Revision summary

- **Boot's mapper differs from `new ObjectMapper()`:** ISO dates, ignore unknown fields, views exclude unannotated fields, modules for jsr310, Jdk8 and parameter names.
- **Customise** with `spring.jackson.*` or a `Jackson2ObjectMapperBuilderCustomizer`; your own `ObjectMapper` bean replaces everything.
- **Types to use:** `Instant`/`OffsetDateTime` for moments, `LocalDate` for days, `BigDecimal` for money, strings for ids above 2^53.
- **Polymorphism:** `@JsonTypeInfo(NAME)` + `@JsonSubTypes`. A missing or unknown id → exception, or `defaultImpl`, or a silent null. Never use `Id.CLASS` on untrusted input. `writerFor(TypeReference)` for lists.
- **Views** (`@JsonView`) and **mix-ins** (`addMixIn`, `@JsonMixin`). The naming strategies differ on acronyms.
- **springdoc** generates `/v3/api-docs` and Swagger UI from controllers and validation annotations. It can lie: a 400 with the success schema, views, naming. Fix naming with a `ModelResolver(om)` bean.
- **Contract-first:** openapi-generator `interfaceOnly`, implement the interface, and map `ConstraintViolationException` to 400.

Practice: [day-R10-practice.md](day-R10-practice.md).
