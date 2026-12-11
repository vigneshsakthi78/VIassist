# Backend Day 13: Validation and Global Exception Handling (Bean Validation, @Valid, groups, custom constraints, @ControllerAdvice, ProblemDetail)

**Goal:**
- Validate every request with Jakarta Bean Validation: know each built-in constraint **exactly** (especially what it says about `null` and empty strings), cascade into nested objects and lists, use groups, and write your own constraints, including cross-field ones.
- Know **where** Spring runs validation and which exception you get in each case: `MethodArgumentNotValidException`, `HandlerMethodValidationException` (Spring 6.1+), or `ConstraintViolationException`.
- Turn every error, from validation failures to business rules to bugs, into **one consistent response format**: RFC 9457 `ProblemDetail` (`application/problem+json`), produced by one `@RestControllerAdvice`.
- Never leak stack traces or internal details, and log each kind of error at the right level.

**How this was verified, honestly:**
- **Spring and Hibernate Validator are not installed on this machine, and nothing was downloaded.** Every snippet that imports `org.springframework` or `jakarta.validation` starts with `// not run` and was only checked for comments, not compiled.
- The rules come from the Jakarta Bean Validation specification, Hibernate Validator's documented behaviour, and the Spring Framework 7 reference pages "Validation" and "Error Responses" (read again on 4 Dec 2026).
- What *was* run with JDK 21: a small Bean Validation engine written with real Java annotations and reflection (built-in constraints, cascading, groups, custom and class-level constraints, message interpolation), an exception-to-`ProblemDetail` resolver, and a complete mini API on a real HTTP server bound to `127.0.0.1` (port picked by the OS, stopped in `finally`) that validates JSON and returns problem details. In total, 9 programs were run and their real output is pasted under them; 8 snippets are marked not run.
- The rules are cross-checked against independent Python versions in the practice set.

---

## 1. Simple explanation
> **In one line:** validation checks that incoming data makes sense *before* your business code runs, and global exception handling makes sure that every failure, expected or not, reaches the client as one clear, consistent error response.
>
> **Picture:** a passport desk at an airport: the officer checks every field of your form against fixed rules and hands back a list of everything that's wrong (validation), and whatever goes wrong anywhere in the airport, you get the same kind of printed notice with a reference number, never a shouting mechanic (global error handling).

Two jobs, done once, centrally:
- **Validation** answers "is this request well-formed?": the name isn't blank, the quantity is between 1 and 100, the email looks like an email, the end date is after the start date. You declare these rules as annotations on your DTOs (`@NotBlank`, `@Min(1)`), and Spring runs them before your controller method.
- **Error handling** answers "what does the client see when something fails?": a 400 with every invalid field, a 404 for a missing order, a 409 for a conflict, and a 500 that says "something went wrong, reference abc-123" without the stack trace. One `@RestControllerAdvice` turns every exception into the same JSON shape.

Validation errors are the **client's** fault (4xx) and are expected; bugs are **your** fault (5xx) and must be logged loudly but described vaguely to the client.

## 2. Key definitions
> **In one line:** a handful of standard names from the Jakarta specification and from Spring; each one is a real interface, annotation or class.
>
> **Picture:** the passport desk's vocabulary: rule book, officer, stamped rejection slip, standard notice form.

| Term | Meaning |
|---|---|
| **Jakarta Bean Validation** | The standard (`jakarta.validation`, version 3.x for Spring Boot 3/4) for declaring rules as annotations. **Hibernate Validator** is the implementation Boot uses; `spring-boot-starter-validation` brings it in |
| **Constraint** | An annotation such as `@NotNull`, `@Size(max = 50)`, `@Email`, or your own `@Sku`, placed on a field, record component, parameter, return value, class, or a type argument (`List<@NotBlank String>`) |
| **`ConstraintValidator`** | The class that checks one constraint for one type: `isValid(value, context)` |
| **`Validator`** | The engine: `validator.validate(object)` returns a set of `ConstraintViolation`s (property path, message, invalid value) |
| **`@Valid`** | Not a constraint: it means "also validate inside this object" (cascading). On a controller parameter it triggers validation of the argument |
| **`@Validated`** | Spring's variant of `@Valid` that can name **groups**; on a class it switches on AOP-based method validation |
| **Group** | A marker interface (`OnCreate`) that selects a subset of constraints; constraints without a group are in `Default` |
| **`MethodArgumentNotValidException`** | Spring MVC's 400 when a single `@Valid @RequestBody` (or `@ModelAttribute`) object fails |
| **`HandlerMethodValidationException`** | Spring MVC's (6.1+) exception when **method validation** fails: constraints placed directly on controller parameters (`@RequestParam @Min(1) int page`) |
| **`ConstraintViolationException`** | The Jakarta exception from AOP method validation (`@Validated` on a class, outside MVC's built-in support); unhandled, it becomes a **500** |
| **`ProblemDetail`** | Spring's class for an RFC 9457 "problem details" body: `type`, `title`, `status`, `detail`, `instance`, plus your own fields; sent as `application/problem+json` |
| **`@RestControllerAdvice`** | A bean whose `@ExceptionHandler` methods apply to all controllers; `ResponseEntityExceptionHandler` is a base class that already handles every Spring MVC exception |

## 3. Validation in a real Spring Boot application (not run: Spring isn't installed)
> **In one line:** add the validation starter, put constraints on a request record, mark the controller parameter `@Valid`, and Spring answers 400 before your method runs if anything is wrong.
>
> **Picture:** the airline's check-in form with the rules printed next to each box, and an officer who reads them before letting you through.

```xml
<!-- not run: pom.xml excerpt -->
<dependency>                                                                   <!-- Bean Validation: jakarta.validation API + Hibernate Validator -->
    <groupId>org.springframework.boot</groupId>                                <!-- Boot manages the version -->
    <artifactId>spring-boot-starter-validation</artifactId>                    <!-- not included in the web starter: add it yourself -->
</dependency>                                                                  <!-- end dependency -->
```

```java
// not run: Spring isn't installed
package com.shop.order;                                                         // below the main class

import jakarta.validation.Valid;                                                // cascade / trigger validation
import jakarta.validation.constraints.*;                                        // the built-in constraints
import org.springframework.http.*;                                              // ResponseEntity, HttpStatus
import org.springframework.web.bind.annotation.*;                               // web annotations
import java.util.List;                                                          // order lines

record OrderLine(@NotBlank String sku,                                          // required, not just spaces
                 @Min(1) @Max(100) int quantity) {}                             // a primitive: never null

record CreateOrderRequest(                                                      // the request body
    @NotBlank @Size(max = 50) String customer,                                  // required, at most 50 characters
    @NotNull @Email String email,                                               // @Email alone accepts null AND ""
    @NotEmpty @Size(max = 20) List<@Valid OrderLine> lines,                     // at least one line; validate each line inside
    @Pattern(regexp = "[A-Z]{4}\\d{2}") String coupon) {}                       // optional: null passes, "" fails

@RestController                                                                 // JSON in, JSON out
@RequestMapping("/orders")                                                      // base path
class OrderController {                                                         // no class-level @Validated (section 8)
    @PostMapping                                                                // POST /orders
    ResponseEntity<String> create(@Valid @RequestBody CreateOrderRequest req) { // @Valid: validate before the method runs
        return ResponseEntity.status(HttpStatus.CREATED).body("created for " + req.customer()); // only valid data gets here
    }                                                                           // end create

    @GetMapping                                                                 // GET /orders?page=0&size=20
    List<String> list(@RequestParam(defaultValue = "0") @Min(0) int page,       // a constraint on a parameter: method validation
                      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) { // limits the page size
        return List.of();                                                       // pretend to page through orders
    }                                                                           // end list
}                                                                               // end class
```

What the client gets for `POST /orders` with `{"customer":" ","email":"","lines":[],"coupon":""}` when Boot's problem details are enabled (`spring.mvc.problemdetails.enabled=true`):

```text
HTTP/1.1 400 Bad Request
Content-Type: application/problem+json

{"type":"about:blank","title":"Bad Request","status":400,"detail":"Invalid request content.","instance":"/orders"}
```

The default body says *that* the request was invalid but not *which* fields. Section 10 adds the field list, which is what every real API does. (Spring Framework 7.1 stops filling `instance` with the request path, because RFC 9457 means it to identify the specific occurrence.)

## 4. The built-in constraints, exactly
> **In one line:** every built-in constraint except the `@Not...` family treats `null` as **valid**, so "required" always needs `@NotNull`, `@NotEmpty` or `@NotBlank` in addition to the format rule.
>
> **Picture:** each rule on the form only checks a box that has something written in it; only the "must be filled in" rule complains about an empty box.

| Constraint | Valid when | `null` | `""` | `"  "` |
|---|---|---|---|---|
| `@NotNull` | not null | ✗ | ✓ | ✓ |
| `@NotEmpty` | not null and length/size > 0 (strings, collections, maps, arrays) | ✗ | ✗ | ✓ |
| `@NotBlank` | not null and at least one non-whitespace character (strings only) | ✗ | ✗ | ✗ |
| `@Size(min, max)` | length/size within the bounds (inclusive) | ✓ | depends on `min` | depends |
| `@Min(v)` / `@Max(v)` | number ≥ v / ≤ v (integer types and `BigDecimal`; not `double`, because of rounding) | ✓ | – | – |
| `@Positive` / `@PositiveOrZero` / `@Negative...` | > 0 / ≥ 0 / ... | ✓ | – | – |
| `@Email` | a well-formed address (loose check: something `@` something) | ✓ | **✓** | ✗ |
| `@Pattern(regexp)` | the **whole** string matches | ✓ | only if the pattern matches `""` | depends |
| `@Past` / `@Future` / `...OrPresent` | a date/time before/after now | ✓ | – | – |
| `@Digits(integer, fraction)` | at most that many digits before/after the point | ✓ | – | – |
| `@AssertTrue` / `@AssertFalse` | the boolean is true / false | ✓ | – | – |

Hibernate Validator's default English messages are short and fixed: `must not be null`, `must not be blank`, `size must be between 1 and 50`, `must be greater than or equal to 1`, `must be a well-formed email address`, `must match "[A-Z]{4}\d{2}"`.

The same rules in a small working validator. It reads real annotations on a record with reflection, the way Hibernate Validator does, and reports violations as `path: message`, sorted:

```java
import java.lang.annotation.*;                                                  // our constraint annotations
import java.lang.reflect.RecordComponent;                                       // reading record fields
import java.util.*;                                                             // lists, sets
import java.util.regex.Pattern;                                                 // @Pattern

public class MiniValidator {                                                    // Bean Validation's core idea in one file
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface NotNull {} // must not be null
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface NotEmpty {} // not null, not empty
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface NotBlank {} // not null, not only spaces
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Size { int min() default 0; int max() default Integer.MAX_VALUE; } // length bounds
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Min { long value(); } // lower bound
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Max { long value(); } // upper bound
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Email {} // loose email check
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Pattern_ { String regexp(); } // whole-string regex

    record OrderRequest(@NotBlank @Size(max = 10) String customer,              // required, short
                        @NotNull @Email String email,                           // required and well-formed
                        @Min(1) @Max(100) Integer quantity,                     // optional, but bounded if present
                        @Pattern_(regexp = "[A-Z]{4}\\d{2}") String coupon,     // optional code
                        @NotEmpty List<String> tags) {}                         // at least one tag

    static int length(Object v) {                                               // size of a string or collection
        return v instanceof CharSequence s ? s.length() : ((Collection<?>) v).size(); // the two cases we support
    }                                                                           // end length

    static List<String> validate(Object bean) throws Exception {                // returns "path: message" lines
        List<String> out = new ArrayList<>();                                   // violations
        for (RecordComponent rc : bean.getClass().getRecordComponents()) {      // every field, in declaration order
            Object v = rc.getAccessor().invoke(bean);                           // its value
            String p = rc.getName();                                            // the property path
            if (rc.isAnnotationPresent(NotNull.class) && v == null) out.add(p + ": must not be null"); // @NotNull
            if (rc.isAnnotationPresent(NotEmpty.class) && (v == null || length(v) == 0)) out.add(p + ": must not be empty"); // @NotEmpty
            if (rc.isAnnotationPresent(NotBlank.class) && (v == null || v.toString().trim().isEmpty())) out.add(p + ": must not be blank"); // @NotBlank
            if (v == null) continue;                                            // every other constraint accepts null
            Size size = rc.getAnnotation(Size.class);                           // @Size
            if (size != null && (length(v) < size.min() || length(v) > size.max())) out.add(p + ": size must be between " + size.min() + " and " + size.max()); // out of bounds
            Min min = rc.getAnnotation(Min.class);                              // @Min
            if (min != null && ((Number) v).longValue() < min.value()) out.add(p + ": must be greater than or equal to " + min.value()); // too small
            Max max = rc.getAnnotation(Max.class);                              // @Max
            if (max != null && ((Number) v).longValue() > max.value()) out.add(p + ": must be less than or equal to " + max.value()); // too big
            if (rc.isAnnotationPresent(Email.class) && !v.toString().isEmpty() && !v.toString().matches("[^@\\s]+@[^@\\s]+")) out.add(p + ": must be a well-formed email address"); // "" passes!
            Pattern_ pat = rc.getAnnotation(Pattern_.class);                    // @Pattern
            if (pat != null && !Pattern.compile(pat.regexp()).matcher(v.toString()).matches()) out.add(p + ": must match \"" + pat.regexp() + "\""); // whole string
        }                                                                       // end components
        Collections.sort(out);                                                  // a stable order (Hibernate Validator returns a Set)
        return out;                                                             // all of them, not just the first
    }                                                                           // end validate

    public static void main(String[] args) throws Exception {                   // entry point
        List<OrderRequest> requests = List.of(                                  // five requests
            new OrderRequest("ana", "ana@shop.in", 2, "SAVE10", List.of("gift")), // fine... or is it?
            new OrderRequest("ana", "ana@shop.in", 2, "SAVE12", List.of("gift")), // a valid coupon
            new OrderRequest("   ", "", null, null, List.of()),                  // blanks and empties
            new OrderRequest(null, null, 0, "", null),                          // nulls
            new OrderRequest("Anastasia Ivanova", "ana at shop", 101, "save12", List.of("x"))); // format errors
        for (int i = 0; i < requests.size(); i++) {                             // validate each one
            List<String> v = validate(requests.get(i));                         // the violations
            System.out.println("request " + (i + 1) + ": " + (v.isEmpty() ? "valid" : v.size() + " violations")); // summary
            for (String line : v) System.out.println("  " + line);              // each violation
        }                                                                       // end loop
    }                                                                           // end main
}                                                                               // end class
```

```text
request 1: valid
request 2: valid
request 3: 2 violations
  customer: must not be blank
  tags: must not be empty
request 4: 5 violations
  coupon: must match "[A-Z]{4}\d{2}"
  customer: must not be blank
  email: must not be null
  quantity: must be greater than or equal to 1
  tags: must not be empty
request 5: 4 violations
  coupon: must match "[A-Z]{4}\d{2}"
  customer: size must be between 0 and 10
  email: must be a well-formed email address
  quantity: must be less than or equal to 100
```

**Dry run 1: request 3, field by field**

| Field | Value | Constraints | Checks | Violations |
|---|---|---|---|---|
| `customer` | `"   "` | `@NotBlank @Size(max=10)` | blank → violation; `@Size`: length 3 ≤ 10, fine | 1 |
| `email` | `""` | `@NotNull @Email` | not null; `@Email` accepts `""` | **0** |
| `quantity` | `null` | `@Min(1) @Max(100)` | null is valid for both | 0 |
| `coupon` | `null` | `@Pattern` | null is valid | 0 |
| `tags` | `[]` | `@NotEmpty` | empty → violation | 1 |

Three lessons from the output:
- **Requests 1 and 2 are valid** even though `quantity` could have been missing: `@Min`/`@Max` say nothing about `null`. If a field is required, say so with `@NotNull`.
- **Request 3's `email` is `""` and passes**, because `@Email` treats the empty string as valid. Use `@NotBlank @Email` for a required address.
- **Request 4's `coupon` is `""` and fails** `@Pattern`, while `null` (request 3) passes. An "optional" field that a front end sends as `""` needs `@Pattern(regexp = "^$|[A-Z]{4}\\d{2}")` or a conversion of `""` to `null`.

## 5. Nested objects and lists: `@Valid` cascades, container elements get their own constraints
> **In one line:** constraints inside a nested object are checked only if the field is marked `@Valid`; list elements are validated with `List<@Valid Line>` (objects) or `List<@NotBlank String>` (values), and each violation's path shows exactly where it is (`lines[1].quantity`).
>
> **Picture:** the passport officer checks the main form, and opens the attached sheets (children's details) only if the form says "see attached"; each mistake is reported with its sheet and line number.

```java
// not run: Spring isn't installed
record Address(@NotBlank String city, @Pattern(regexp = "\\d{6}") String pin) {} // an Indian PIN code: six digits
record Line(@NotBlank String sku, @Min(1) int quantity) {}                      // one order line
record Order(@NotNull @Valid Address address,                                   // @NotNull: required; @Valid: check inside
             @NotEmpty List<@Valid Line> lines,                                 // check every line
             List<@NotBlank @Size(max = 10) String> tags) {}                    // constraints on each element
```

A working version. It cascades with `@Valid` on fields and on type arguments (read through `getAnnotatedType()`, the same reflection API Hibernate Validator uses) and builds Hibernate Validator's property paths:

```java
import java.lang.annotation.*;                                                  // annotations
import java.lang.reflect.*;                                                     // records and annotated types
import java.util.*;                                                             // collections

public class Cascade {                                                          // @Valid cascading and container elements
    @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.RECORD_COMPONENT, ElementType.TYPE_USE}) @interface Valid {} // cascade marker
    @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.RECORD_COMPONENT, ElementType.TYPE_USE}) @interface NotBlank {} // a value constraint
    @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.RECORD_COMPONENT, ElementType.TYPE_USE}) @interface NotNull {} // required
    @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.RECORD_COMPONENT, ElementType.TYPE_USE}) @interface Min { long value(); } // lower bound

    record Address(@NotBlank String city) {}                                    // nested object
    record Line(@NotBlank String sku, @Min(1) int quantity) {}                  // list element object
    record Order(@NotNull @Valid Address address,                               // cascade into the address
                 List<@Valid Line> lines,                                       // cascade into each line
                 List<@NotBlank String> tags,                                   // check each tag
                 @Valid Address billing) {}                                     // optional: null isn't checked

    static void checkValue(Object v, AnnotatedElement a, String path, List<String> out) { // the constraints on one value
        if (a.isAnnotationPresent(NotNull.class) && v == null) out.add(path + ": must not be null"); // @NotNull
        if (a.isAnnotationPresent(NotBlank.class) && (v == null || v.toString().isBlank())) out.add(path + ": must not be blank"); // @NotBlank
        Min min = a.getAnnotation(Min.class);                                   // @Min
        if (min != null && v != null && ((Number) v).longValue() < min.value()) out.add(path + ": must be greater than or equal to " + min.value()); // too small
    }                                                                           // end checkValue

    static void validate(Object bean, String prefix, List<String> out, Set<Object> visiting) throws Exception { // one object, recursively
        if (!visiting.add(bean)) return;                                        // cycle guard (Hibernate Validator does the same)
        for (RecordComponent rc : bean.getClass().getRecordComponents()) {      // each component
            Object v = rc.getAccessor().invoke(bean);                           // its value
            String path = prefix + rc.getName();                                // e.g. "address" or "lines[1].sku"
            checkValue(v, rc, path, out);                                       // constraints on the component itself
            if (v == null) continue;                                            // nothing to cascade into
            if (rc.isAnnotationPresent(Valid.class)) validate(v, path + ".", out, visiting); // @Valid on the field
            if (rc.getAnnotatedType() instanceof AnnotatedParameterizedType pt && v instanceof List<?> list) { // List<...>
                AnnotatedType element = pt.getAnnotatedActualTypeArguments()[0]; // the annotated element type
                for (int i = 0; i < list.size(); i++) {                         // each element
                    Object e = list.get(i);                                     // the element
                    checkValue(e, element, path + "[" + i + "].<list element>", out); // List<@NotBlank String>
                    if (element.isAnnotationPresent(Valid.class) && e != null) validate(e, path + "[" + i + "].", out, visiting); // List<@Valid Line>
                }                                                               // end elements
            }                                                                   // end list
        }                                                                       // end components
    }                                                                           // end validate

    public static void main(String[] args) throws Exception {                   // entry point
        Order bad = new Order(new Address(" "),                                 // a blank city
            List.of(new Line("A-1", 2), new Line("", 0)),                       // the second line is wrong twice
            Arrays.asList("gift", " ", null),                                   // a blank tag and a null tag
            null);                                                              // no billing address: fine
        List<String> out = new ArrayList<>();                                   // violations
        validate(bad, "", out, Collections.newSetFromMap(new IdentityHashMap<>())); // identity-based cycle guard
        Collections.sort(out);                                                  // stable order
        out.forEach(System.out::println);                                       // print them
        List<String> none = new ArrayList<>();                                  // a request without the address
        validate(new Order(null, List.of(), List.of(), null), "", none, Collections.newSetFromMap(new IdentityHashMap<>())); // null address
        System.out.println("without address: " + none);                         // only @NotNull reports it
    }                                                                           // end main
}                                                                               // end class
```

```text
address.city: must not be blank
lines[1].quantity: must be greater than or equal to 1
lines[1].sku: must not be blank
tags[1].<list element>: must not be blank
tags[2].<list element>: must not be blank
without address: [address: must not be null]
```

What to remember:
- Without `@Valid`, a nested object's constraints are **silently ignored**. This is the most common validation bug in real code.
- `@Valid` on a `null` field does nothing; add `@NotNull` if the nested object is required.
- Paths are what you show the client: `lines[1].quantity` tells the front end exactly which input to highlight. Container element violations end in `.<list element>` in Hibernate Validator; many APIs rewrite that to `tags[1]`.
- `@Valid` on a list of 10,000 lines validates 10,000 objects. Put `@Size(max = ...)` on large collections so a hostile client can't make you do unbounded work.

## 6. Groups: different rules for create and update
> **In one line:** a constraint can belong to one or more groups; `@Validated(OnCreate.class)` checks only that group's constraints, and constraints without `groups` belong to `Default`, which is skipped unless you ask for it.
>
> **Picture:** the same form used for a new passport and a renewal: some boxes are required only for new applicants, and the officer is told which checklist to use.

```java
// not run: Spring isn't installed
interface OnCreate {}                                                           // a group is just a marker interface
interface OnUpdate {}                                                           // another one

record ProductDto(@Null(groups = OnCreate.class)                                // the server assigns the id on create
                  @NotNull(groups = OnUpdate.class) Long id,                    // and it's required on update
                  @NotBlank(groups = {OnCreate.class, OnUpdate.class}) String name, // required in both
                  @PositiveOrZero BigDecimal price) {}                          // Default group only!

@RestController                                                                 // two endpoints, two checklists
class ProductController {                                                       // Spring's @Validated takes groups
    @PostMapping("/products") void create(@Validated(OnCreate.class) @RequestBody ProductDto p) { } // OnCreate only
    @PutMapping("/products/{id}") void update(@Validated({OnUpdate.class, Default.class}) @RequestBody ProductDto p) { } // OnUpdate + Default
}                                                                               // end class
```

The trap is in `create`: `price` has no `groups`, so it's in `Default`, and `@Validated(OnCreate.class)` doesn't check it. A negative price is accepted on create. Section 7's program shows it happening. Fixes: list `Default.class` too, or make your groups extend `Default` (`interface OnCreate extends Default {}`), or use separate DTOs for create and update, which is usually clearer.

`@GroupSequence({Cheap.class, Expensive.class})` validates groups in order and stops at the first group with violations, which is useful for skipping an expensive check (a database lookup) when basic checks already failed.

## 7. Custom constraints, class-level (cross-field) rules and messages
> **In one line:** a custom constraint is an annotation marked `@Constraint(validatedBy = ...)` plus a `ConstraintValidator` class; put it on a field for one value, or on the class for rules that compare fields, and use message templates with `{attribute}` placeholders.
>
> **Picture:** the airport adds its own rule to the form ("booking reference: two letters, four digits") and a rule about two boxes together ("return date after departure date").

```java
// not run: Spring isn't installed
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER, ElementType.TYPE_USE}) // where it can go
@Retention(RetentionPolicy.RUNTIME)                                             // read at runtime
@Constraint(validatedBy = SkuValidator.class)                                   // who checks it
@interface Sku {                                                                // a reusable rule
    String message() default "must be a SKU like {prefix}-1234";                // {prefix} is filled from the attribute
    String prefix() default "SKU";                                              // a custom attribute
    Class<?>[] groups() default {};                                             // required by the specification
    Class<? extends Payload>[] payload() default {};                            // required by the specification
}                                                                               // end annotation

class SkuValidator implements ConstraintValidator<Sku, String> {                // the check for String values
    private String prefix;                                                      // read from the annotation
    @Override public void initialize(Sku a) { prefix = a.prefix(); }            // once per annotation use
    @Override public boolean isValid(String v, ConstraintValidatorContext c) {  // per value
        return v == null || v.matches(prefix + "-\\d{4}");                      // null is valid: combine with @NotNull if required
    }                                                                           // end isValid
}                                                                               // end class

@DateRange(message = "end must be after start")                                 // a class-level constraint
record Booking(@NotNull LocalDate start, @NotNull LocalDate end) {}             // compares two fields
```

A working version of all three ideas: groups (including the `Default` trap), a custom field constraint found through a `@Constraint(validatedBy = ...)` meta-annotation, a class-level constraint, and message templates:

```java
import java.lang.annotation.*;                                                  // annotations
import java.lang.reflect.*;                                                     // reflection
import java.time.LocalDate;                                                     // dates
import java.util.*;                                                             // collections

public class CustomRules {                                                      // groups + custom + class-level constraints
    interface Default {} interface OnCreate {} interface OnUpdate {}            // groups (Jakarta's Default is jakarta.validation.groups.Default)
    interface Check<A extends Annotation> { boolean isValid(A a, Object value, Object bean); } // our ConstraintValidator
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.ANNOTATION_TYPE) @interface Constraint { Class<? extends Check<?>> validatedBy(); } // the meta-annotation

    @Retention(RetentionPolicy.RUNTIME) @Constraint(validatedBy = NotNullCheck.class) @interface NotNull { String message() default "must not be null"; Class<?>[] groups() default {}; } // built-in style
    @Retention(RetentionPolicy.RUNTIME) @Constraint(validatedBy = NullCheck.class) @interface Null { String message() default "must be null"; Class<?>[] groups() default {}; } // must be absent
    @Retention(RetentionPolicy.RUNTIME) @Constraint(validatedBy = PositiveOrZeroCheck.class) @interface PositiveOrZero { String message() default "must be greater than or equal to 0"; Class<?>[] groups() default {}; } // no negatives
    @Retention(RetentionPolicy.RUNTIME) @Constraint(validatedBy = SkuCheck.class) @interface Sku { String message() default "must be a SKU like {prefix}-1234"; String prefix() default "SKU"; Class<?>[] groups() default {}; } // custom
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE) @Constraint(validatedBy = DateRangeCheck.class) @interface DateRange { String message() default "end must be after start"; Class<?>[] groups() default {}; } // class-level

    static class NotNullCheck implements Check<NotNull> { public boolean isValid(NotNull a, Object v, Object b) { return v != null; } } // the checks
    static class NullCheck implements Check<Null> { public boolean isValid(Null a, Object v, Object b) { return v == null; } } // the value must be absent
    static class PositiveOrZeroCheck implements Check<PositiveOrZero> { public boolean isValid(PositiveOrZero a, Object v, Object b) { return v == null || ((Number) v).doubleValue() >= 0; } } // null is valid
    static class SkuCheck implements Check<Sku> { public boolean isValid(Sku a, Object v, Object b) { return v == null || v.toString().matches(a.prefix() + "-\\d{4}"); } } // uses an attribute
    static class DateRangeCheck implements Check<DateRange> {                   // sees the whole object
        public boolean isValid(DateRange a, Object v, Object b) {               // v is the bean itself
            Booking k = (Booking) v;                                            // the record
            return k.start() == null || k.end() == null || k.end().isAfter(k.start()); // nulls are the field rules' job
        }                                                                       // end isValid
    }                                                                           // end DateRangeCheck

    record Product(@Null(groups = OnCreate.class) @NotNull(groups = OnUpdate.class) Long id, // group-specific rules
                   @Sku(prefix = "SHOE", groups = {OnCreate.class, OnUpdate.class}) String sku, // custom, two groups
                   @PositiveOrZero Double price) {}                             // Default group only
    @DateRange record Booking(@NotNull LocalDate start, @NotNull LocalDate end) {} // a cross-field rule

    static String interpolate(Annotation a) throws Exception {                  // "{prefix}" -> the attribute's value
        String msg = (String) a.annotationType().getMethod("message").invoke(a); // the template
        for (Method m : a.annotationType().getDeclaredMethods())                // every attribute
            if (m.getParameterCount() == 0 && m.getReturnType() == String.class) msg = msg.replace("{" + m.getName() + "}", (String) m.invoke(a)); // fill it in
        return msg;                                                             // the final message
    }                                                                           // end interpolate

    @SuppressWarnings({"unchecked", "rawtypes"})                                // generic reflection
    static void check(Annotation a, Object value, Object bean, String path, Set<Class<?>> groups, List<String> out) throws Exception { // one annotation
        Constraint c = a.annotationType().getAnnotation(Constraint.class);      // is it a constraint?
        if (c == null) return;                                                  // no: ignore it
        Class<?>[] declared = (Class<?>[]) a.annotationType().getMethod("groups").invoke(a); // its groups
        Set<Class<?>> own = declared.length == 0 ? Set.of(Default.class) : Set.of(declared); // none listed means Default
        if (Collections.disjoint(own, groups)) return;                          // not in the requested groups
        Check check = c.validatedBy().getDeclaredConstructor().newInstance();   // the validator class
        if (!check.isValid(a, value, bean)) out.add((path.isEmpty() ? "(object)" : path) + ": " + interpolate(a)); // a violation
    }                                                                           // end check

    static List<String> validate(Object bean, Class<?>... groups) throws Exception { // Validator.validate(bean, groups...)
        Set<Class<?>> g = groups.length == 0 ? Set.of(Default.class) : Set.of(groups); // no groups means Default
        List<String> out = new ArrayList<>();                                   // violations
        for (Annotation a : bean.getClass().getAnnotations()) check(a, bean, bean, "", g, out); // class-level constraints
        for (RecordComponent rc : bean.getClass().getRecordComponents())        // field constraints
            for (Annotation a : rc.getAnnotations()) check(a, rc.getAccessor().invoke(bean), bean, rc.getName(), g, out); // each annotation
        Collections.sort(out);                                                  // stable order
        return out;                                                             // done
    }                                                                           // end validate

    public static void main(String[] args) throws Exception {                   // entry point
        Product p = new Product(7L, "SHOE-12", -5.0);                           // an id on create, a bad SKU, a negative price
        System.out.println("create (OnCreate):          " + validate(p, OnCreate.class)); // the price isn't checked!
        System.out.println("create (OnCreate, Default): " + validate(p, OnCreate.class, Default.class)); // now it is
        System.out.println("update (OnUpdate):          " + validate(new Product(null, "SHOE-1234", 10.0), OnUpdate.class)); // id required
        System.out.println("plain validate():           " + validate(p));       // Default only
        System.out.println("booking backwards:          " + validate(new Booking(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 4)))); // cross-field
        System.out.println("booking missing end:        " + validate(new Booking(LocalDate.of(2026, 12, 10), null))); // field rule only
    }                                                                           // end main
}                                                                               // end class
```

```text
create (OnCreate):          [id: must be null, sku: must be a SKU like SHOE-1234]
create (OnCreate, Default): [id: must be null, price: must be greater than or equal to 0, sku: must be a SKU like SHOE-1234]
update (OnUpdate):          [id: must not be null]
plain validate():           [price: must be greater than or equal to 0]
booking backwards:          [(object): end must be after start]
booking missing end:        [end: must not be null]
```

Rules that follow:
- **A class-level violation has an empty path** (`(object)` above), so a client can't tell which field to highlight. In a real `ConstraintValidator`, build the violation on a field instead: `context.disableDefaultConstraintViolation(); context.buildConstraintViolationWithTemplate(msg).addPropertyNode("end").addConstraintViolation();`.
- **Return `true` for `null`** in custom validators and let `@NotNull` decide whether the value is required; that keeps rules composable.
- **Validators are created by Spring** (`SpringConstraintValidatorFactory`), so a `ConstraintValidator` can have constructor-injected beans, for example a repository for "SKU exists". Keep such database checks rare: they run on every request, and the real guarantee belongs in a database constraint.
- **Messages:** `{min}`-style placeholders take annotation attributes; `${validatedValue}` (an expression) shows the rejected value. Put shared texts in `ValidationMessages.properties` (`shop.sku.invalid=must be a SKU like {prefix}-1234`) and refer to them as `message = "{shop.sku.invalid}"`; Spring also resolves them through its `MessageSource` for other languages. Be careful about echoing `${validatedValue}`: it can reflect user input back into responses and logs.

## 8. Where Spring validates, and which exception you get
> **In one line:** `@Valid @RequestBody` alone gives `MethodArgumentNotValidException`; a constraint written directly on any controller parameter switches the whole method to built-in method validation and gives `HandlerMethodValidationException`; a class-level `@Validated` uses an AOP proxy instead and gives `ConstraintViolationException`, which is a 500 unless you handle it.
>
> **Picture:** three different officers can check your form (the desk officer, the gate officer, the security guard), and each one hands you a differently titled rejection slip; your help desk must recognise all three.

From the Spring Framework 7 reference, "Validation" (Spring MVC annotated controllers), with Boot's defaults:

| Controller method looks like | Who validates | Exception | Default status |
|---|---|---|---|
| `create(@Valid @RequestBody OrderDto dto)` | The argument resolver, one object | `MethodArgumentNotValidException` | 400 |
| `create(@Valid @RequestBody OrderDto dto, BindingResult result)` | Same, but errors go into `result` | none: your method runs and must check `result.hasErrors()` | your choice |
| `list(@RequestParam @Min(1) int size)` (a constraint **on a parameter**) | Built-in **method validation** (Spring 6.1+) for all parameters, including nested `@Valid` ones | `HandlerMethodValidationException` | 400 (500 for a constraint on the return value) |
| `create(@NotNull @Valid @RequestBody OrderDto dto)` | Method validation (because `@NotNull` is a constraint) | `HandlerMethodValidationException` | 400 |
| class annotated `@Validated` + `list(@RequestParam @Min(1) int size)` | An AOP proxy (`MethodValidationPostProcessor`); MVC's built-in method validation steps aside | `ConstraintViolationException` | **500** unless handled |
| `@Service @Validated` class, `place(@Valid OrderDto dto)` | An AOP proxy around the service | `ConstraintViolationException` | **500** unless handled |
| malformed JSON, or `"quantity": "two"` | Jackson, before validation | `HttpMessageNotReadableException` | 400 |
| `/orders/abc` for `@PathVariable long id` | Type conversion, before validation | `MethodArgumentTypeMismatchException` | 400 |

So a global error handler must cover **both** `MethodArgumentNotValidException` and `HandlerMethodValidationException` (the docs say so explicitly) and, if you validate in services, `ConstraintViolationException` too. Spring's advice is to remove class-level `@Validated` from controllers to use the built-in support.

The table as a decision function, applied to six controller signatures:

```java
import java.util.*;                                                             // lists

public class WhichException {                                                   // Spring MVC 6.1+/7 validation paths
    record Signature(String name, boolean classValidated, boolean validBody, boolean bindingResult, // how the method is declared
                     boolean constraintOnParam, boolean bodyValid, boolean paramValid, String failure) {} // and what goes wrong

    static String outcome(Signature s) {                                        // which exception, which status
        if (s.failure().equals("json")) return "HttpMessageNotReadableException -> 400"; // Jackson fails first
        if (s.failure().equals("type")) return "MethodArgumentTypeMismatchException -> 400"; // conversion fails first
        if (s.classValidated() && s.constraintOnParam() && !s.paramValid()) return "ConstraintViolationException -> 500 unless handled"; // the AOP proxy
        if (!s.classValidated() && s.constraintOnParam() && (!s.paramValid() || !s.bodyValid())) return "HandlerMethodValidationException -> 400"; // built-in method validation
        if (s.validBody() && !s.bodyValid()) return s.bindingResult() ? "no exception: the method checks BindingResult" : "MethodArgumentNotValidException -> 400"; // one object
        return "method runs -> 200";                                            // everything was valid
    }                                                                           // end outcome

    public static void main(String[] args) {                                    // entry point
        List<Signature> cases = List.of(                                        // six situations
            new Signature("@Valid @RequestBody, bad body", false, true, false, false, false, true, "none"), // the classic
            new Signature("same + BindingResult", false, true, true, false, false, true, "none"), // errors handed to you
            new Signature("@RequestParam @Min(1), size=0", false, false, false, true, true, false, "none"), // method validation
            new Signature("@Min param ok, @Valid body bad", false, true, false, true, false, true, "none"), // method validation covers nested @Valid
            new Signature("class @Validated, size=0", true, false, false, true, true, false, "none"), // the AOP path
            new Signature("malformed JSON", false, true, false, false, true, true, "json")); // before validation
        for (Signature s : cases) System.out.printf("%-34s -> %s%n", s.name(), outcome(s)); // one line each
    }                                                                           // end main
}                                                                               // end class
```

```text
@Valid @RequestBody, bad body      -> MethodArgumentNotValidException -> 400
same + BindingResult               -> no exception: the method checks BindingResult
@RequestParam @Min(1), size=0      -> HandlerMethodValidationException -> 400
@Min param ok, @Valid body bad     -> HandlerMethodValidationException -> 400
class @Validated, size=0           -> ConstraintViolationException -> 500 unless handled
malformed JSON                     -> HttpMessageNotReadableException -> 400
```

## 9. One error format for everything: RFC 9457 problem details
> **In one line:** every error response should be a `ProblemDetail`: a JSON object with `type`, `title`, `status`, `detail` and `instance`, plus your own fields such as `errors` or `traceId`, sent as `application/problem+json`.
>
> **Picture:** a standard incident form: every department fills in the same boxes (what kind of problem, a short title, the status, the details, a reference), so whoever reads it knows where to look.

| Field | Meaning | Example |
|---|---|---|
| `type` | A URI identifying the **kind** of problem; `about:blank` (the default) means "nothing beyond the status code" | `https://api.shop.example/problems/out-of-stock` |
| `title` | A short, human-readable summary of the kind; the same for every occurrence (defaults to the status's reason phrase) | `Out of stock` |
| `status` | The HTTP status code, repeated in the body | `409` |
| `detail` | An explanation of **this** occurrence | `Only 2 of SHOE-1234 left, 5 requested` |
| `instance` | A URI identifying this occurrence | `/orders/42` (Spring ≤ 7.0 filled in the request path) |
| extensions | Any other fields, written at the top level | `"errors": [...]`, `"traceId": "8f3a..."` |

Why a standard and not your own `{"error": "..."}`: clients (and API gateways, and Spring's own `RestClient`, which can decode a `ProblemDetail`) can handle every error the same way; `type` gives a stable value for program logic (never parse `detail` text); `title` and `detail` are for humans.

A small writer that produces the exact JSON shape, with extension members at the top level, the way Spring's Jackson mix-in renders `ProblemDetail.getProperties()`:

```java
import java.util.*;                                                             // maps and lists

public class ProblemJson {                                                      // a ProblemDetail and its JSON form
    static final Map<Integer, String> REASON = Map.of(400, "Bad Request", 404, "Not Found", 409, "Conflict", 500, "Internal Server Error"); // reason phrases

    static String quote(String s) {                                             // a JSON string
        StringBuilder b = new StringBuilder("\"");                              // opening quote
        for (char c : s.toCharArray()) {                                        // escape each character
            if (c == '"' || c == '\\') b.append('\\').append(c);                // quote and backslash
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));     // control characters
            else b.append(c);                                                   // everything else as is
        }                                                                       // end loop
        return b.append('"').toString();                                        // closing quote
    }                                                                           // end quote

    static String value(Object v) {                                             // any JSON value we use
        if (v == null) return "null";                                           // null
        if (v instanceof Number || v instanceof Boolean) return v.toString();   // numbers and booleans
        if (v instanceof List<?> l) { StringJoiner j = new StringJoiner(",", "[", "]"); for (Object o : l) j.add(value(o)); return j.toString(); } // arrays
        if (v instanceof Map<?, ?> m) { StringJoiner j = new StringJoiner(",", "{", "}"); m.forEach((k, x) -> j.add(quote(k.toString()) + ":" + value(x))); return j.toString(); } // objects
        return quote(v.toString());                                             // strings
    }                                                                           // end value

    static String problem(int status, String type, String title, String detail, String instance, Map<String, Object> extensions) { // build one
        Map<String, Object> m = new LinkedHashMap<>();                          // the standard fields first, in a fixed order
        m.put("type", type == null ? "about:blank" : type);                     // default type
        m.put("title", title == null ? REASON.get(status) : title);             // default title: the reason phrase
        m.put("status", status);                                                // the code
        if (detail != null) m.put("detail", detail);                            // optional
        if (instance != null) m.put("instance", instance);                      // optional
        m.putAll(extensions);                                                   // extensions at the top level
        return value(m);                                                        // the JSON text
    }                                                                           // end problem

    static Map<String, Object> fieldError(String field, String message) {       // an ordered {"field":..,"message":..}
        Map<String, Object> m = new LinkedHashMap<>();                          // Map.of would iterate in a random order per JVM
        m.put("field", field); m.put("message", message);                       // fixed order
        return m;                                                               // done
    }                                                                           // end fieldError

    public static void main(String[] args) {                                    // entry point
        System.out.println(problem(404, null, null, "Order 42 not found", "/orders/42", Map.of())); // a plain 404
        Map<String, Object> ext = new LinkedHashMap<>();                        // validation errors as an extension
        ext.put("errors", List.of(fieldError("lines[1].quantity", "must be greater than or equal to 1"), // one error
                                  fieldError("email", "must be a well-formed email address"))); // another
        System.out.println(problem(400, "https://api.shop.example/problems/validation", "Invalid request", "2 fields are invalid", null, ext)); // a 400
        System.out.println(problem(500, null, null, "Something went wrong. Reference: 7f3c2a", null, Map.of("traceId", "7f3c2a"))); // a 500 that leaks nothing
        System.out.println(problem(409, null, "Out of stock", "Requested 5 of \"SHOE-1234\"", null, Map.of())); // quotes escaped
    }                                                                           // end main
}                                                                               // end class
```

```text
{"type":"about:blank","title":"Not Found","status":404,"detail":"Order 42 not found","instance":"/orders/42"}
{"type":"https://api.shop.example/problems/validation","title":"Invalid request","status":400,"detail":"2 fields are invalid","errors":[{"field":"lines[1].quantity","message":"must be greater than or equal to 1"},{"field":"email","message":"must be a well-formed email address"}]}
{"type":"about:blank","title":"Internal Server Error","status":500,"detail":"Something went wrong. Reference: 7f3c2a","traceId":"7f3c2a"}
{"type":"about:blank","title":"Out of stock","status":409,"detail":"Requested 5 of \"SHOE-1234\""}
```

## 10. One `@RestControllerAdvice` for the whole API
> **In one line:** extend `ResponseEntityExceptionHandler` so Spring's own exceptions get correct statuses and problem bodies, add `@ExceptionHandler` methods for your business exceptions and validation details, and finish with a catch-all that logs the bug and returns a vague 500.
>
> **Picture:** one help desk for the whole airport, with a binder of standard answers per problem type and a rule: anything not in the binder goes to the duty manager, and the passenger gets a reference number.

```java
// not run: Spring isn't installed
@RestControllerAdvice                                                           // applies to every controller
class ApiErrors extends ResponseEntityExceptionHandler {                        // Spring's 4xx/5xx mapping, as ProblemDetail
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class); // SLF4J (Day 18)

    @Override                                                                   // @Valid @RequestBody failures
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, // the exception
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {   // Spring passes these in
        ProblemDetail pd = ex.getBody();                                        // Spring's 400 problem
        pd.setTitle("Invalid request");                                         // our wording
        pd.setProperty("errors", ex.getBindingResult().getFieldErrors().stream() // every field error
            .map(e -> Map.of("field", e.getField(), "message", e.getDefaultMessage())).toList()); // field + message
        return ResponseEntity.badRequest().body(pd);                            // 400 with details
    }                                                                           // end handleMethodArgumentNotValid

    @Override                                                                   // constraints on parameters (Spring 6.1+)
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex, // the exception
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {   // Spring passes these in
        ProblemDetail pd = ex.getBody();                                        // Spring's problem
        pd.setProperty("errors", ex.getParameterValidationResults().stream()    // grouped by parameter
            .flatMap(r -> r.getResolvableErrors().stream().map(e ->             // each error
                Map.of("field", r.getMethodParameter().getParameterName(), "message", e.getDefaultMessage()))).toList()); // parameter + message
        return ResponseEntity.status(status).body(pd);                          // usually 400
    }                                                                           // end handleHandlerMethodValidationException

    @ExceptionHandler(OrderNotFoundException.class)                             // a business "not found"
    ProblemDetail notFound(OrderNotFoundException ex) {                         // returning ProblemDetail is enough
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage()); // 404
    }                                                                           // end notFound

    @ExceptionHandler(OutOfStockException.class)                                // a business rule
    ProblemDetail outOfStock(OutOfStockException ex) {                          // a typed problem
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage()); // 409
        pd.setType(URI.create("https://api.shop.example/problems/out-of-stock")); // stable value for clients
        pd.setProperty("sku", ex.sku());                                        // useful extra data
        return pd;                                                              // done
    }                                                                           // end outOfStock

    @ExceptionHandler(ConstraintViolationException.class)                       // service-layer validation
    ProblemDetail violations(ConstraintViolationException ex) {                 // would otherwise be a 500
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request"); // 400
        pd.setProperty("errors", ex.getConstraintViolations().stream()          // each violation
            .map(v -> Map.of("field", v.getPropertyPath().toString(), "message", v.getMessage())).toList()); // path + message
        return pd;                                                              // done
    }                                                                           // end violations

    @ExceptionHandler(Exception.class)                                          // the last resort: real bugs
    ProblemDetail unexpected(Exception ex, HttpServletRequest req) {            // anything else
        String ref = UUID.randomUUID().toString().substring(0, 8);              // a reference the client can quote
        log.error("Unhandled error ref={} {} {}", ref, req.getMethod(), req.getRequestURI(), ex); // full stack trace, server side only
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong. Reference: " + ref); // vague on purpose
        pd.setProperty("reference", ref);                                       // also as a field
        return pd;                                                              // 500
    }                                                                           // end unexpected
}                                                                               // end class
```

Because this class extends `ResponseEntityExceptionHandler`, Spring's own exceptions (`HttpRequestMethodNotSupportedException`, `HttpMessageNotReadableException`, type mismatches, ...) are handled by its `@ExceptionHandler` for those types, which is **more specific** than `Exception`. That avoids the Day 10 trap where a catch-all turned every 400/405/415 into a 500. With Boot's `spring.mvc.problemdetails.enabled=true` you get a handler like this one for Spring's exceptions automatically (with order 0); if you write your own as above, leave the property off.

How the handler is chosen: within one advice, the handler for the **closest superclass** of the thrown exception wins; advices are tried in `@Order` order (the first advice that has any matching handler wins, even if a later advice has a closer one). A simulation of the closest-type rule, with a small business exception hierarchy:

```java
import java.util.*;                                                             // maps and lists

public class MiniAdvice {                                                       // ExceptionHandlerMethodResolver's "closest type" rule
    static class ShopException extends RuntimeException { ShopException(String m) { super(m); } } // the base of business errors
    static class NotFoundException extends ShopException { NotFoundException(String m) { super(m); } } // a family
    static class OrderNotFoundException extends NotFoundException { OrderNotFoundException(long id) { super("Order " + id + " not found"); } } // a specific one
    static class OutOfStockException extends ShopException { OutOfStockException(String sku) { super("No stock for " + sku); } } // a rule
    static class PaymentDeclinedException extends ShopException { PaymentDeclinedException() { super("Card declined"); } } // no own handler

    static final Map<Class<?>, Integer> HANDLERS = new LinkedHashMap<>();       // @ExceptionHandler type -> status
    static {                                                                    // the advice's handlers
        HANDLERS.put(Exception.class, 500);                                     // the catch-all
        HANDLERS.put(ShopException.class, 422);                                 // any business error
        HANDLERS.put(NotFoundException.class, 404);                             // anything "not found"
        HANDLERS.put(OutOfStockException.class, 409);                           // a conflict
    }                                                                           // end handlers

    static int depth(Class<?> thrown, Class<?> handled) {                       // how many superclass steps apart
        int d = 0;                                                              // start at the thrown type
        for (Class<?> c = thrown; c != null; c = c.getSuperclass(), d++) if (c == handled) return d; // walk up
        return -1;                                                              // not a superclass
    }                                                                           // end depth

    static String resolve(Exception ex) {                                       // pick the handler
        Class<?> best = null; int bestDepth = Integer.MAX_VALUE;                // the closest so far
        for (Class<?> h : HANDLERS.keySet()) {                                  // every handler
            int d = depth(ex.getClass(), h);                                    // distance
            if (d >= 0 && d < bestDepth) { best = h; bestDepth = d; }           // closer wins
        }                                                                       // end loop
        int status = HANDLERS.get(best);                                        // its status
        String detail = status == 500 ? "Something went wrong" : ex.getMessage(); // never leak details of bugs
        return String.format("%-24s -> handler %-18s (distance %d) -> %d %s", ex.getClass().getSimpleName(), best.getSimpleName(), bestDepth, status, detail); // one line
    }                                                                           // end resolve

    public static void main(String[] args) {                                    // entry point
        for (Exception ex : List.of(new OrderNotFoundException(42), new OutOfStockException("SHOE-1234"), new PaymentDeclinedException(), // business errors
                new IllegalStateException("cache map is null at line 88"), new NotFoundException("Customer 7 not found"))) // a bug, and a family member
            System.out.println(resolve(ex));                                    // one line each
    }                                                                           // end main
}                                                                               // end class
```

```text
OrderNotFoundException   -> handler NotFoundException  (distance 1) -> 404 Order 42 not found
OutOfStockException      -> handler OutOfStockException (distance 0) -> 409 No stock for SHOE-1234
PaymentDeclinedException -> handler ShopException      (distance 1) -> 422 Card declined
IllegalStateException    -> handler Exception          (distance 2) -> 500 Something went wrong
NotFoundException        -> handler NotFoundException  (distance 0) -> 404 Customer 7 not found
```

**Dry run 2: `OrderNotFoundException`**

| Handler type | Superclass steps from `OrderNotFoundException` | Candidate? |
|---|---|---|
| `Exception` | OrderNotFound → NotFound → Shop → RuntimeException → Exception: 4 | yes |
| `ShopException` | 2 | yes |
| `NotFoundException` | **1** | yes, the closest → 404 |
| `OutOfStockException` | not a superclass | no |

And the bug (`IllegalStateException`) reaches only the `Exception` handler: a 500 whose detail is "Something went wrong", while the real message ("cache map is null at line 88") goes only to the server log.

## 11. How it works inside: a whole validating API with problem details, over real HTTP
> **In one line:** parse the body, convert types, validate every field, run the business code, and route every exception through one resolver that writes `application/problem+json`; that's all Spring MVC plus your advice does, and here it is in one file.
>
> **Picture:** a small airport with one desk that does everything in the same order every time: read the form, check each box, process it, and answer every problem with the same notice form.

The program starts the JDK's built-in HTTP server on `127.0.0.1` with port `0` (the operating system picks a free port), sends nine requests with `java.net.http.HttpClient`, prints each response, and stops the server in `finally`. Error references are numbered instead of random so the output is repeatable:

```java
import com.sun.net.httpserver.*;                                                // the JDK's HTTP server
import java.io.*;                                                               // streams
import java.net.*;                                                              // addresses and URIs
import java.net.http.*;                                                         // the HTTP client
import java.nio.charset.StandardCharsets;                                       // UTF-8
import java.util.*;                                                             // collections
import java.util.concurrent.*;                                                  // executors

public class ProblemApi {                                                       // validation + one advice, end to end
    static class ApiException extends RuntimeException {                        // an error that knows its status
        final int status; final String title; final List<Map<String, Object>> errors; // what the problem body needs
        ApiException(int status, String title, String detail, List<Map<String, Object>> errors) { super(detail); this.status = status; this.title = title; this.errors = errors; } // constructor
    }                                                                           // end ApiException

    static Map<String, Object> parseJson(String s) {                            // a flat JSON object: strings, integers, null
        Map<String, Object> m = new LinkedHashMap<>();                          // the fields in order
        String t = s.trim();                                                    // ignore outer spaces
        if (!t.startsWith("{") || !t.endsWith("}")) throw new ApiException(400, "Bad Request", "Malformed JSON request", List.of()); // not an object
        String body = t.substring(1, t.length() - 1).trim();                    // inside the braces
        if (body.isEmpty()) return m;                                           // {}
        for (String pair : body.split(",")) {                                   // simple: no commas inside strings in this demo
            String[] kv = pair.split(":", 2);                                   // key and value
            if (kv.length != 2 || !kv[0].trim().matches("\"[^\"]*\"")) throw new ApiException(400, "Bad Request", "Malformed JSON request", List.of()); // broken pair
            String key = kv[0].trim().replace("\"", ""), v = kv[1].trim();      // clean both
            if (v.equals("null")) m.put(key, null);                             // null
            else if (v.matches("\"[^\"]*\"")) m.put(key, v.substring(1, v.length() - 1)); // a string
            else if (v.matches("-?\\d+")) m.put(key, Long.parseLong(v));        // an integer
            else throw new ApiException(400, "Bad Request", "Malformed JSON request", List.of()); // anything else
        }                                                                       // end pairs
        return m;                                                               // the object
    }                                                                           // end parseJson

    static Map<String, Object> err(String field, String message) {              // one field error, in a fixed order
        Map<String, Object> e = new LinkedHashMap<>(); e.put("field", field); e.put("message", message); return e; // field, message
    }                                                                           // end err

    static void validate(Map<String, Object> o) {                               // the DTO's constraints
        List<Map<String, Object>> errors = new ArrayList<>();                   // all violations, not just the first
        Object c = o.get("customer"), e = o.get("email"), q = o.get("quantity"), s = o.get("sku"); // the fields
        if (!(c instanceof String cs) || cs.isBlank()) errors.add(err("customer", "must not be blank")); // @NotBlank
        if (e == null || e.toString().isBlank()) errors.add(err("email", "must not be blank")); // @NotBlank
        else if (!e.toString().matches("[^@\\s]+@[^@\\s]+")) errors.add(err("email", "must be a well-formed email address")); // @Email
        if (q != null && !(q instanceof Long)) errors.add(err("quantity", "must be a number")); // type conversion
        else if (q == null) errors.add(err("quantity", "must not be null"));    // @NotNull
        else if ((Long) q < 1 || (Long) q > 100) errors.add(err("quantity", "must be between 1 and 100")); // @Min/@Max
        if (s == null || !s.toString().matches("SHOE-\\d{4}")) errors.add(err("sku", "must be a SKU like SHOE-1234")); // custom @Sku
        if (!errors.isEmpty()) {                                                // the 400
            errors.sort(Comparator.comparing(x -> x.get("field").toString()));  // stable order
            throw new ApiException(400, "Invalid request", errors.size() + " field(s) are invalid", errors); // MethodArgumentNotValidException
        }                                                                       // end if
    }                                                                           // end validate

    static final Map<Long, String> ORDERS = new ConcurrentHashMap<>(Map.of(1L, "ana: 2 x SHOE-1234")); // the "database"
    static long nextId = 2; static int nextRef = 1;                             // ids and error references

    static String handle(String method, String path, String body, Map<String, String> headers) { // the "controllers"
        if (path.equals("/orders")) {                                           // the collection
            if (!method.equals("POST")) { headers.put("Allow", "POST"); throw new ApiException(405, "Method Not Allowed", "Method '" + method + "' is not supported.", List.of()); } // 405
            Map<String, Object> o = parseJson(body);                            // 1. read the body
            validate(o);                                                        // 2. validate
            if (o.get("sku").equals("SHOE-0000")) throw new ApiException(409, "Out of stock", "No stock for SHOE-0000", List.of()); // 3. a business rule
            long id = nextId++;                                                 // 4. the business code
            ORDERS.put(id, o.get("customer") + ": " + o.get("quantity") + " x " + o.get("sku")); // save it
            headers.put("Location", "/orders/" + id);                           // where it lives
            return "201 {\"id\":" + id + "}";                                   // created
        }                                                                       // end collection
        if (path.startsWith("/orders/")) {                                      // one order
            String raw = path.substring(8);                                     // the id text
            if (!raw.matches("\\d+")) throw new ApiException(400, "Bad Request", "Method parameter 'id': Failed to convert value \"" + raw + "\" to required type 'long'", List.of()); // type mismatch
            String order = ORDERS.get(Long.parseLong(raw));                     // look it up
            if (order == null) throw new ApiException(404, "Not Found", "Order " + raw + " not found", List.of()); // not found
            return "200 {\"order\":\"" + order + "\"}";                         // found
        }                                                                       // end one order
        if (path.equals("/boom")) return "200 " + ORDERS.get(999L).length();  // a real bug: NullPointerException
        throw new ApiException(404, "Not Found", "No endpoint " + method + " " + path, List.of()); // no route
    }                                                                           // end handle

    static String problem(int status, String title, String detail, List<Map<String, Object>> errors, String ref) { // the ProblemDetail JSON
        StringBuilder b = new StringBuilder("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status + ",\"detail\":\"" + detail.replace("\"", "\\\"") + "\""); // standard fields
        if (!errors.isEmpty()) {                                                // the errors extension
            StringJoiner j = new StringJoiner(",", ",\"errors\":[", "]");       // a JSON array
            for (Map<String, Object> e : errors) j.add("{\"field\":\"" + e.get("field") + "\",\"message\":\"" + e.get("message") + "\"}"); // each error
            b.append(j);                                                        // add it
        }                                                                       // end errors
        if (ref != null) b.append(",\"reference\":\"").append(ref).append("\""); // the 500's reference
        return b.append("}").toString();                                        // done
    }                                                                           // end problem

    public static void main(String[] args) throws Exception {                   // entry point
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0); // 127.0.0.1, any free port
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());        // one virtual thread per request
        server.createContext("/", ex -> {                                       // one handler: the DispatcherServlet's job
            Map<String, String> headers = new LinkedHashMap<>();                // response headers
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); // the request body
            int status; String json; String type = "application/json";          // the response
            try {                                                               // the controller call
                String r = handle(ex.getRequestMethod(), ex.getRequestURI().getPath(), body, headers); // "201 {...}"
                status = Integer.parseInt(r.substring(0, 3)); json = r.substring(4); // split
            } catch (ApiException e) {                                          // an expected error (the advice's specific handlers)
                status = e.status; json = problem(e.status, e.title, e.getMessage(), e.errors, null); type = "application/problem+json"; // 4xx
            } catch (RuntimeException e) {                                      // a bug (the catch-all handler)
                String ref = String.format("ref-%04d", nextRef++);              // a reference for the client
                System.out.println("  [server log] ERROR ref=" + ref + " " + ex.getRequestMethod() + " " + ex.getRequestURI() + ": " + e); // the details stay here
                status = 500; json = problem(500, "Internal Server Error", "Something went wrong. Reference: " + ref, List.of(), ref); type = "application/problem+json"; // vague 500
            }                                                                   // end try
            headers.forEach((k, v) -> ex.getResponseHeaders().add(k, v));       // extra headers
            ex.getResponseHeaders().add("Content-Type", type);                  // JSON or problem JSON
            byte[] out = json.getBytes(StandardCharsets.UTF_8);                 // the body
            ex.sendResponseHeaders(status, out.length);                         // status line + headers
            try (OutputStream os = ex.getResponseBody()) { os.write(out); }     // body, then close
        });                                                                     // end handler
        server.start();                                                         // listen
        try (HttpClient client = HttpClient.newHttpClient()) {                  // the test client
            String base = "http://127.0.0.1:" + server.getAddress().getPort();  // the chosen port
            String[][] calls = {                                                // method, path, body
                {"POST", "/orders", "{\"customer\":\"bo\",\"email\":\"bo@shop.in\",\"quantity\":3,\"sku\":\"SHOE-1234\"}"}, // valid
                {"POST", "/orders", "{\"customer\":\" \",\"email\":\"bo at shop\",\"quantity\":0,\"sku\":\"shoe\"}"}, // four errors
                {"POST", "/orders", "{\"customer\":\"bo\",\"email\":\"bo@shop.in\",\"quantity\":\"two\",\"sku\":\"SHOE-1234\"}"}, // a wrong type
                {"POST", "/orders", "{\"customer\": bo}"},                      // malformed JSON
                {"POST", "/orders", "{\"customer\":\"bo\",\"email\":\"bo@shop.in\",\"quantity\":1,\"sku\":\"SHOE-0000\"}"}, // a business rule
                {"GET", "/orders/2", ""}, {"GET", "/orders/abc", ""}, {"DELETE", "/orders", ""}, {"GET", "/boom", ""}}; // reads, a mismatch, 405, a bug
            for (String[] c : calls) {                                          // send each one
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(base + c[1])).header("Content-Type", "application/json"); // the request
                rb.method(c[0], c[2].isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(c[2])); // method and body
                HttpResponse<String> r = client.send(rb.build(), HttpResponse.BodyHandlers.ofString()); // send, wait
                String extra = r.headers().firstValue("Location").map(l -> " Location: " + l).orElse("") + r.headers().firstValue("Allow").map(a -> " Allow: " + a).orElse(""); // useful headers
                System.out.println(c[0] + " " + c[1] + " -> " + r.statusCode() + " " + r.headers().firstValue("Content-Type").orElse("") + extra); // status line
                System.out.println("  " + r.body());                            // body
            }                                                                   // end calls
        } finally {                                                             // always stop the server
            server.stop(0);                                                     // close the socket now
            ((ExecutorService) server.getExecutor()).shutdown();                // and the executor
            System.out.println("server stopped");                               // proof
        }                                                                       // end finally
    }                                                                           // end main
}                                                                               // end class
```

```text
POST /orders -> 201 application/json Location: /orders/2
  {"id":2}
POST /orders -> 400 application/problem+json
  {"type":"about:blank","title":"Invalid request","status":400,"detail":"4 field(s) are invalid","errors":[{"field":"customer","message":"must not be blank"},{"field":"email","message":"must be a well-formed email address"},{"field":"quantity","message":"must be between 1 and 100"},{"field":"sku","message":"must be a SKU like SHOE-1234"}]}
POST /orders -> 400 application/problem+json
  {"type":"about:blank","title":"Invalid request","status":400,"detail":"1 field(s) are invalid","errors":[{"field":"quantity","message":"must be a number"}]}
POST /orders -> 400 application/problem+json
  {"type":"about:blank","title":"Bad Request","status":400,"detail":"Malformed JSON request"}
POST /orders -> 409 application/problem+json
  {"type":"about:blank","title":"Out of stock","status":409,"detail":"No stock for SHOE-0000"}
GET /orders/2 -> 200 application/json
  {"order":"bo: 3 x SHOE-1234"}
GET /orders/abc -> 400 application/problem+json
  {"type":"about:blank","title":"Bad Request","status":400,"detail":"Method parameter 'id': Failed to convert value \"abc\" to required type 'long'"}
DELETE /orders -> 405 application/problem+json Allow: POST
  {"type":"about:blank","title":"Method Not Allowed","status":405,"detail":"Method 'DELETE' is not supported."}
  [server log] ERROR ref=ref-0001 GET /boom: java.lang.NullPointerException: Cannot invoke "String.length()" because the return value of "java.util.Map.get(Object)" is null
GET /boom -> 500 application/problem+json
  {"type":"about:blank","title":"Internal Server Error","status":500,"detail":"Something went wrong. Reference: ref-0001","reference":"ref-0001"}
server stopped
```

What each response shows:
- **All four errors in one 400**, sorted by field, so the user fixes everything in one go.
- **`"quantity":"two"` is a type error**, reported as a field error here; in Spring, Jackson fails first and you get an `HttpMessageNotReadableException` 400 with a generic detail ("Failed to read request"). Map it in your advice if clients need the field name (Jackson's `InvalidFormatException` has the path).
- **Malformed JSON, a type mismatch, 404, 405 (with `Allow`) and 409** each get the same body shape with the right status.
- **The bug returns a 500 with only a reference**; the `NullPointerException` text appears only in the server log, tagged with the same reference so support can find it.

**Dry run 3: request 2, `{"customer":" ","email":"bo at shop","quantity":0,"sku":"shoe"}`**

| Step | What happens | Result so far |
|---|---|---|
| Read body | `parseJson`: four pairs, all strings except `quantity` (a `Long` 0) | an object with 4 fields |
| `customer` | `" "` is a `String` but `isBlank()` | error 1: must not be blank |
| `email` | not blank; `bo at shop` has no `@` → regex fails | error 2: well-formed email |
| `quantity` | a `Long`, not null, `0 < 1` | error 3: between 1 and 100 |
| `sku` | `shoe` doesn't match `SHOE-\d{4}` | error 4: SKU like SHOE-1234 |
| End of `validate` | 4 errors, sorted by field name → throw `ApiException(400, ...)` | the business code never runs |
| Handler | catches `ApiException` → `problem(...)` with an `errors` array | `400 application/problem+json` |

The order id counter isn't touched, which is why the next successful order would still get id 3, not 4.

## 12. Messages and languages: where the text in an error comes from
> **In one line:** a constraint's message is a template like `{jakarta.validation.constraints.Min.message}` or `{order.quantity.min}`; the interpolator looks the key up in your message files for the request's language, then fills `{value}`-style parameters from the annotation.
>
> **Picture:** a form letter with blanks. The office picks the letter in your language, then writes your numbers into the blanks.

Where the text comes from:
- **Hibernate Validator's own files** hold the defaults ("must not be blank"), in many languages.
- **`ValidationMessages.properties`** on the classpath is plain Jakarta Validation's place for your own keys.
- **In Spring Boot**, the auto-configured validator also reads Spring's `MessageSource` (`messages.properties`, `messages_fr.properties`, ...), so your keys can live there with the rest of your app's text.
- **Problem detail text** can come from the same `MessageSource`: `ResponseEntityExceptionHandler` looks up `problemDetail.title.<exception class name>` and `problemDetail.<exception class name>` (detail).
- **The language** is the request's `Accept-Language` header (Spring's `LocaleResolver`), with fallback: `fr-CA` → `fr` → the default file.

Real code (not run):

```java
// not run
public record CreateOrderRequest(                                               // the DTO
        @Min(value = 1, message = "{order.quantity.min}") int quantity) {}      // a key, in braces
```

```properties
# messages.properties (the default language)
order.quantity.min=Quantity must be at least {value}
problemDetail.title.org.springframework.web.bind.MethodArgumentNotValidException=Invalid request
# messages_fr.properties
order.quantity.min=La quantité doit être au moins {value}
```

The lookup, run as plain Java:

```java
import java.util.*;                                                             // maps and lists

public class Interpolate {                                                      // how a message template becomes text
    static final Map<String, Map<String, String>> FILES = Map.of(               // language -> key -> text
        "", Map.of("order.quantity.min", "Quantity must be at least {value}",   // the default file
                   "jakarta.validation.constraints.NotBlank.message", "must not be blank"), // a built-in default
        "fr", Map.of("order.quantity.min", "La quantité doit être au moins {value}")); // French has one key

    static String lookup(String key, String lang) {                             // fr-CA -> fr -> default
        List<String> chain = new ArrayList<>();                                 // the languages to try
        if (lang.contains("-")) chain.add(lang.substring(0, lang.indexOf('-'))); // drop the country: fr-CA -> fr
        else if (!lang.isEmpty()) chain.add(lang);                              // just the language
        chain.add("");                                                          // the default file last
        for (String l : chain) {                                                // try each file
            String t = FILES.getOrDefault(l, Map.of()).get(key);                // the text, if this file has it
            if (t != null) return t;                                            // first hit wins
        }                                                                       // end loop
        return "{" + key + "}";                                                 // not found: the raw key shows (a common bug)
    }                                                                           // end lookup

    static String interpolate(String template, Map<String, Object> attrs, String lang) { // the whole job
        String text = template;                                                 // start from the template
        if (text.matches("\\{[a-zA-Z.]+\\}")) text = lookup(text.substring(1, text.length() - 1), lang); // a {key}: look it up
        for (Map.Entry<String, Object> a : attrs.entrySet()) text = text.replace("{" + a.getKey() + "}", String.valueOf(a.getValue())); // fill {value} etc.
        return text;                                                            // the final message
    }                                                                           // end interpolate

    public static void main(String[] args) {                                    // entry point
        Map<String, Object> min = Map.of("value", 1L);                          // @Min(1)'s attributes
        System.out.println(interpolate("{order.quantity.min}", min, "en"));     // no en file -> default
        System.out.println(interpolate("{order.quantity.min}", min, "fr-CA"));  // fr-CA -> fr
        System.out.println(interpolate("{jakarta.validation.constraints.NotBlank.message}", Map.of(), "fr")); // fr lacks it -> default
        System.out.println(interpolate("{order.qty.min}", min, "en"));          // a typo in the key
        System.out.println(interpolate("Need at least {value} pairs", min, "en")); // a literal message, still filled
    }                                                                           // end main
}                                                                               // end class
```

```text
Quantity must be at least 1
La quantité doit être au moins 1
must not be blank
{order.qty.min}
Need at least 1 pairs
```

The typo case is the one to remember: a wrong key doesn't fail at startup. The user sees `{order.qty.min}` in the error, so test your messages.

## 13. Error safety and logging: what to show, what to hide, what to log
> **In one line:** clients get a status, a clear detail for 4xx and a vague detail plus a reference for 5xx; stack traces, SQL and class names stay in the server log, at WARN for client mistakes you care about and ERROR for your bugs.
>
> **Picture:** a shop counter: the customer hears "sorry, that item is out of stock" or "something went wrong, here is your ticket number"; the manager's notebook in the back has the full story.

Boot's `/error` page (when no advice handles the exception) is controlled by these properties. Leave them at the safe defaults in production:

```properties
# the defaults in Spring Boot: shown here so you know them
server.error.include-message=never
server.error.include-binding-errors=never
server.error.include-stacktrace=never
server.error.include-exception=false
server.error.whitelabel.enabled=true
# opt in to ProblemDetail bodies for Spring MVC's own exceptions (default false)
spring.mvc.problemdetails.enabled=true
```

The rules:
- **Never put a stack trace, SQL, a file path, a class name or an internal host in a response.** They help attackers and confuse users.
- **4xx details may be specific** ("quantity must be between 1 and 100"); they describe the client's own input. Don't echo secrets back, though (a password field's value).
- **5xx details must be vague** and carry a reference (a trace id) that is also in the log line.
- **Log levels:** 400/404 are usually DEBUG or INFO (clients make mistakes all day; ERROR would flood the alerts); 409 and 401/403 spikes may be WARN; every 5xx is ERROR with the stack trace.
- **Log once.** Log in the advice, not in every layer that rethrows, or one bug becomes five log entries.
- **A correlation id** (from a header like `X-Request-Id` or the tracing system) goes in the logging MDC so every line from one request can be found together; put the same id in the 500 body.

The decision, run as plain Java (the MDC is a `ThreadLocal`, just like SLF4J's):

```java
import java.util.*;                                                             // lists

public class ErrorLogPolicy {                                                   // which level, what the client sees
    static final ThreadLocal<String> MDC = new ThreadLocal<>();                 // SLF4J's MDC is a ThreadLocal map

    static String level(int status) {                                           // the log level for a status
        if (status >= 500) return "ERROR";                                      // our bug: alert someone
        if (status == 401 || status == 403 || status == 409) return "WARN";     // worth watching for spikes
        return "DEBUG";                                                         // ordinary client mistakes
    }                                                                           // end level

    static String clientDetail(int status, String internal) {                   // what goes in the response
        return status >= 500 ? "Something went wrong. Reference: " + MDC.get() : internal; // hide 5xx internals
    }                                                                           // end clientDetail

    public static void main(String[] args) throws Exception {                   // entry point
        Object[][] cases = {{"req-a1", 400, "quantity must be between 1 and 100"}, // a client mistake
                            {"req-b2", 409, "No stock for SHOE-0000"},          // a business conflict
                            {"req-c3", 500, "SQLException: relation \"orders\" does not exist"}}; // a server failure
        for (Object[] c : cases) {                                              // one request each
            Thread t = Thread.ofVirtual().start(() -> {                         // each request on its own thread
                MDC.set((String) c[0]);                                         // the filter sets the id first
                try {                                                           // the request
                    int status = (int) c[1]; String internal = (String) c[2];   // what happened
                    System.out.println("log    " + level(status) + " [" + MDC.get() + "] " + status + " " + internal); // full story, with id
                    System.out.println("client " + status + " " + clientDetail(status, internal)); // the safe version
                } finally {                                                     // always
                    MDC.remove();                                               // clear it: threads are reused in pools
                }                                                               // end finally
            });                                                                 // end thread
            t.join();                                                           // keep the output in order
        }                                                                       // end loop
        System.out.println("after: MDC on main = " + MDC.get());                // never set here
    }                                                                           // end main
}                                                                               // end class
```

```text
log    DEBUG [req-a1] 400 quantity must be between 1 and 100
client 400 quantity must be between 1 and 100
log    WARN [req-b2] 409 No stock for SHOE-0000
client 409 No stock for SHOE-0000
log    ERROR [req-c3] 500 SQLException: relation "orders" does not exist
client 500 Something went wrong. Reference: req-c3
after: MDC on main = null
```

The `finally { MDC.remove(); }` matters: with a thread pool, a leftover id would be stamped on the next, unrelated request's log lines.

## 14. Testing validation and error responses
> **In one line:** test the constraints with a plain `Validator` (fast, no Spring), and test the HTTP contract (status, content type, `errors` array) with a web slice test.
>
> **Picture:** check each lock on its own at the bench, then check the whole door once it's fitted.

A plain validator test (not run; needs `hibernate-validator` and JUnit):

```java
// not run
class CreateOrderRequestTest {                                                  // no Spring needed
    static Validator validator = Validation.buildDefaultValidatorFactory().getValidator(); // the real engine

    @Test                                                                       // one case
    void quantityZeroFails() {                                                  // the edge value
        var req = new CreateOrderRequest("bo", "bo@shop.in", List.of(new Line("SHOE-1234", 0))); // quantity 0
        var violations = validator.validate(req);                               // run all constraints
        assertThat(violations).extracting(v -> v.getPropertyPath().toString())  // the paths
                              .containsExactly("lines[0].quantity");            // exactly this one
    }                                                                           // end test
}                                                                               // end class
```

A web slice test (not run; `@WebMvcTest` loads only the MVC layer: controllers, advice, converters, validation):

```java
// not run
@WebMvcTest(OrderController.class)                                              // just the web layer
class OrderControllerTest {                                                     // the HTTP contract
    @Autowired MockMvcTester mvc;                                               // Spring 6.2+ AssertJ-style MockMvc
    @MockitoBean OrderService service;                                          // a fake service (Spring 6.2+; replaces Boot's deprecated @MockBean)

    @Test                                                                       // one case
    void invalidBodyGives400Problem() {                                         // the contract
        assertThat(mvc.post().uri("/orders").contentType(MediaType.APPLICATION_JSON) // the request
                      .content("{\"customer\":\"\",\"email\":\"x\",\"lines\":[]}")) // a bad body
            .hasStatus(HttpStatus.BAD_REQUEST)                                  // 400
            .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)                 // problem JSON (needs your advice or problemdetails.enabled)
            .bodyJson().extractingPath("$.errors[*].field").asArray()           // the field list
            .contains("customer", "email");                                     // both reported
        verifyNoInteractions(service);                                          // the service never ran
    }                                                                           // end test
}                                                                               // end class
```

What to cover:
- **Edges:** exactly the min and max, one below and one above, null, empty, blank (`" "`), and a wrong type.
- **Nested paths:** an error inside a list must report `lines[1].quantity`, which proves `@Valid` is on the field.
- **That the service is not called** when validation fails.
- **One test per exception handler**, including the catch-all: assert that the 500 body does **not** contain the exception message.

## 15. Common mistakes
> **In one line:** most validation bugs are a missing `@Valid` (nothing is checked), a null that slips past `@Size`/`@Email`/`@Pattern`, or a group that silently drops the Default rules; most error-handling bugs leak internals or give each endpoint its own error shape.
>
> **Picture:** a security guard who checks the front door carefully while the side door is propped open.

| Mistake | What goes wrong | Fix |
|---|---|---|
| `@RequestBody` without `@Valid` | No validation at all; bad data reaches the service | `@Valid @RequestBody` (section 3) |
| A nested object or list without `@Valid` on the field | Its constraints are never checked | `@Valid` on the field, or `List<@Valid Line>` (section 5) |
| `@Size(min = 1)` or `@Email` alone on a required field | `null` passes: only `@NotNull`/`@NotBlank`/`@NotEmpty` reject null | Add `@NotNull` or `@NotBlank` |
| `@NotNull` on a `String` that must have text | `""` and `"  "` pass | `@NotBlank` |
| `@Min` on a primitive `int` that the client may omit | Jackson sets 0, so the error says "must be ≥ 1" instead of "required" | Use `Integer` + `@NotNull`, or accept it knowingly |
| `@Validated(OnCreate.class)` with constraints that have no group | The Default rules are skipped | Make `OnCreate` extend `Default`, or list both groups (section 6) |
| `@Pattern(regexp = "\\d+")` expecting a "contains" match | It must match the whole string | Write the full pattern, or use `.*` deliberately |
| Class-level `@Validated` on a controller in Spring 6.1+ | Method validation goes through the AOP proxy instead and raises `ConstraintViolationException`, which becomes a 500 unless you handle it | Remove it; built-in method validation raises `HandlerMethodValidationException` (section 8) |
| Handling only `MethodArgumentNotValidException` | `@RequestParam @Min` errors become 500s | Handle `HandlerMethodValidationException` too, or extend `ResponseEntityExceptionHandler` |
| Returning `e.getMessage()` for every exception | SQL, class names and file paths reach the client | Vague 500 detail + reference; full details only in the log (section 13) |
| `@ExceptionHandler(Exception.class)` in a controller-local class only | Other controllers keep the default format | One `@RestControllerAdvice` for the API |
| Two advice classes handling the same exception | Which one wins depends on order; results change between builds | One owner per exception, or `@Order` explicitly |
| Error bodies built with `Map.of` | Field order differs between runs (and clients diff responses in tests) | `ProblemDetail` properties, a record, or a `LinkedHashMap` |
| A typo in a message key | The user sees `{order.qty.min}` | A test that asserts the message text (section 12) |
| Validating in the service with `if` checks *and* annotations | The rules drift apart | Annotations for shape; the service for business rules (stock, ownership) |
| Logging every 4xx at ERROR | Alert fatigue; real failures get missed | DEBUG/INFO for 400/404, ERROR for 5xx |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check every input, every rule, every exception path and every response body before the endpoint goes to review.
>
> **Picture:** a pilot's preflight walk-around: every surface touched, nothing assumed.

- [ ] **Inputs:** every `@RequestBody` has `@Valid`; every nested object and list element that has constraints has `@Valid`; path and query parameters carry constraints directly.
- [ ] **Required vs optional:** every required field has `@NotNull`/`@NotBlank`/`@NotEmpty`; optional fields still get `@Size`/`@Pattern` so a present value is checked.
- [ ] **Types:** wrapper types where "missing" must differ from 0 or false; dates parsed in one agreed format.
- [ ] **Ranges and sizes:** min, max, list sizes and string lengths match the database columns, so a value that passes validation can't fail on insert.
- [ ] **Groups:** create and update rules are tested separately; any custom group extends `Default` or the Default rules are listed.
- [ ] **Custom rules:** each custom validator returns `true` for `null` (leave null to `@NotNull`), is stateless and thread-safe, and has its own unit test.
- [ ] **Cross-field rules:** class-level constraints report on a named field (`addPropertyNode`) when the UI needs to highlight it.
- [ ] **Exceptions:** the advice handles `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` (service-level), `HttpMessageNotReadableException`, type mismatch, 404/405/415, your own business exceptions, and a final `Exception` catch-all.
- [ ] **One shape:** every error is `application/problem+json` with `type`, `title`, `status`, `detail`, and the same extension names (`errors`, `reference`).
- [ ] **Safety:** no stack traces, SQL or class names in bodies; `server.error.include-*` left at `never`; a 5xx body has a reference that appears in the log.
- [ ] **Logging:** one log line per error, at the right level, with the correlation id; MDC cleared in `finally`.
- [ ] **Messages:** keys exist in every language file you ship; a test checks at least one translated message.
- [ ] **Tests:** edge values on both sides of every limit, nested paths, the service not called on a 400, and the 500 body not containing the exception text.

## 17. Interview questions with answers
> **In one line:** validation questions check that you know where validation runs, what `null` does, cascading and groups; error questions check one format, the right status codes and what never to leak.
>
> **Picture:** walking an interviewer through the airport desk: what's checked, in what order, and what the passenger is told.

1. **What's the difference between `@Valid` and `@Validated`?** `@Valid` (Jakarta) triggers validation and cascades into nested objects; it has no groups. `@Validated` (Spring) accepts validation groups and, on a class, turns on AOP method validation for that bean (used on services).
2. **`@NotNull` vs `@NotEmpty` vs `@NotBlank`?** `@NotNull`: not null (`""` passes). `@NotEmpty`: not null and length/size > 0 (strings, collections, maps, arrays). `@NotBlank`: strings only, not null and at least one non-whitespace character.
3. **Does `@Size(min = 3)` reject null?** No. Every constraint except the `@Not*` ones treats null as valid; combine it with `@NotNull` if the field is required.
4. **How do you validate a nested object or a list of objects?** Put `@Valid` on the field (or on the type argument: `List<@Valid Line>`); without it, the nested constraints are ignored. Error paths look like `lines[1].quantity`.
5. **What are validation groups and what's the Default trap?** Groups are marker interfaces that select which constraints run (for example `OnCreate`, `OnUpdate`). When you validate with a specific group, constraints that have no group (the Default group) are skipped, unless your group extends `Default`.
6. **How do you write a custom constraint?** An annotation with `@Constraint(validatedBy = ...)`, `message`, `groups` and `payload`, plus a `ConstraintValidator<A, T>` whose `isValid` returns `true` for null. For cross-field rules, put the annotation on the class and validate the whole object.
7. **Which exceptions does Spring MVC raise for validation failures?** `MethodArgumentNotValidException` for a `@Valid` `@RequestBody`/`@ModelAttribute`; `HandlerMethodValidationException` (Spring 6.1+) when constraints sit directly on method parameters such as `@RequestParam @Min(1)`; `ConstraintViolationException` from AOP method validation (a `@Validated` service). All map to 400.
8. **What is `ProblemDetail`?** Spring's model of RFC 9457 "problem details": a JSON body with `type`, `title`, `status`, `detail`, `instance` and custom properties, sent as `application/problem+json`. `ResponseEntityExceptionHandler` produces it for Spring MVC's own exceptions; `ErrorResponseException` lets your own exceptions carry one.
9. **`@ControllerAdvice` vs `@RestControllerAdvice`?** The second adds `@ResponseBody`, so handler return values are written as the body (JSON). Both apply to all controllers unless limited with `basePackages`, `assignableTypes` or `annotations`.
10. **If two `@ExceptionHandler` methods match, which one runs?** Within one advice, the handler whose declared exception type is closest to the thrown type (fewest superclass steps). Across advice classes, the first advice in `@Order` order that can handle it wins, even if a later one is more specific.
11. **Which status codes do you use for errors?** 400 invalid input; 401 not authenticated; 403 authenticated but not allowed; 404 not found; 405 wrong method; 409 a conflict with current state (duplicate, version clash, out of stock); 415 wrong content type; 422 is sometimes used for semantic validation errors (pick one and be consistent); 500 your bug; 503 a dependency is down.
12. **What must an error response never contain?** Stack traces, SQL, internal class names, file paths, hostnames, and secrets. For 5xx, return a generic detail and a reference id; log the full exception with the same id.
13. **What happens to an exception no advice handles?** It propagates to the servlet container, which forwards to Boot's `/error` (`BasicErrorController`); with the default `server.error.include-*` settings, the body shows only timestamp, status, error and path.
14. **Where do constraint messages come from, and how do you translate them?** The `message` attribute: literal text or a `{key}` looked up in `ValidationMessages.properties` or, in Boot, Spring's `messages*.properties`, in the request's language (`Accept-Language`). Parameters like `{value}` and `{min}` are filled from the annotation.
15. **Should business rules be bean validation constraints?** Shape rules yes (required, length, format, ranges, cross-field date order). Rules that need the database or other services (stock, uniqueness, ownership) belong in the service and should raise a business exception mapped to 409/403/404.

## 18. Scenario-based questions
> **In one line:** validation and error-handling problems from real projects, and the first thing to check.
>
> **Picture:** the airport desk's incident notebook.

1. **Orders with negative quantities reach the database although the DTO has `@Min(1)`.** The quantity is inside `List<Line> lines` and the field lacks `@Valid`, so line constraints never run. Add `@Valid` (or `List<@Valid Line>`) and a test with a bad nested line that expects the `lines[0].quantity` path.
2. **After adding `OnUpdate` groups, `PUT` accepts an empty `customer` name.** `@Validated(OnUpdate.class)` runs only `OnUpdate` constraints; `@NotBlank` has no group (Default) and is skipped. Make `interface OnUpdate extends Default {}` or validate with both groups.
3. **`GET /orders?page=-1` returns 500 in production but 400 in a teammate's branch.** Production's advice handles only `MethodArgumentNotValidException`; parameter-level `@Min` raises `HandlerMethodValidationException` (or `ConstraintViolationException` if the controller has class-level `@Validated`). Handle both, or extend `ResponseEntityExceptionHandler`, and remove class-level `@Validated` from controllers.
4. **A penetration test report shows a 500 response containing `org.postgresql.util.PSQLException: ERROR: duplicate key value violates unique constraint "users_email_key"`.** The catch-all returns `e.getMessage()`. Return a generic 500 with a reference; map `DataIntegrityViolationException` on that constraint to a 409 "email already registered"; better, check uniqueness in the service first and keep the constraint as the final guard.
5. **The mobile app crashes on some errors because the body shape differs.** Some errors come from your advice (problem JSON), others from Boot's `/error` (timestamp/error/path), others from a filter writing plain text. Route everything to one format: enable `spring.mvc.problemdetails.enabled` or extend `ResponseEntityExceptionHandler`, write problem JSON in filters (security's entry point and access-denied handler, Day 16), and add a contract test per status code.
6. **The on-call engineer can't find the log line for a customer's "Reference: 7f3c2a".** The reference in the body isn't the one in the logs (random UUID generated in the handler, never logged), or the MDC is cleared before logging. Use the request's trace or correlation id from the MDC in both places, and log in the same handler that builds the body.
7. **Error messages show up in English for French users, but only for some fields.** Those fields use literal messages (`message = "Quantity too small"`) instead of keys, or the key is missing from `messages_fr.properties` and falls back to the default file. Use keys everywhere and a test that checks every key exists in every language file.
8. **A `@Valid` on a service method parameter does nothing.** Method validation needs the class to be annotated `@Validated` (so Spring creates a validating proxy), and the call must come through the proxy. Fix: add `@Validated` on the service class; the failure is a `ConstraintViolationException` (handle it as 400 if it comes from client input). Prevent: validate at the controller boundary and keep service checks for invariants.
9. **Empty strings pass validation for a required name.** `@NotNull` allows `""` and `"   "`. Fix: `@NotBlank` for text (`@NotEmpty` for collections). Prevent: a parameterised test with null, empty and blank values for every required field.
10. **A date-of-birth in the future is accepted.** No constraint checks it. Fix: `@Past` (or `@PastOrPresent`) on the field, and for rules that use "today", a custom validator that takes an injected `Clock`. Prevent: list every business rule as a test case.
11. **Malformed JSON returns 500 instead of 400.** The `HttpMessageNotReadableException` from Jackson isn't handled, or a catch-all `Exception` handler turns it into 500. Fix: extend `ResponseEntityExceptionHandler` (it already maps it to 400) or handle it explicitly. Prevent: a test that posts `{"quantity": "abc"}` and broken JSON.
12. **A cross-field rule (end date after start date) shows the error on no field, and the front end can't display it.** A class-level constraint reports on the object. Fix: in the custom validator, use `context.buildConstraintViolationWithTemplate(...).addPropertyNode("endDate")` so the error is attached to a field. Prevent: agree on the error format with the front-end team.

## 19. Practice tasks
> **In one line:** the practice set turns today's validation and error rules into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** a trainee at the desk working through a stack of tricky sample forms before the first real passenger.

The [Day 13 practice set](day-13-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on 500 random inputs.

Extensions you can run with only the JDK:
1. Add groups to section 11's API: `PUT /orders/{id}` validates with an `OnUpdate` group where `sku` is optional, and show the Default trap by leaving `customer`'s rule ungrouped.
2. Give section 9's `ProblemJson` a `parse` method and round-trip every response from section 11 through it, asserting that `status` in the body equals the HTTP status.
3. Add an `Accept-Language` header to section 11's client and make the server pick messages through section 12's `lookup`, with `fr-CA` falling back to `fr`.
4. Add a correlation id to section 11: read `X-Request-Id` (or generate one), put it in a `ThreadLocal`, echo it in a response header, and use it as the 500's reference.

## 20. Quick revision
> **In one line:** validate shape at the edge with annotations and `@Valid`, keep business rules in the service, and answer every error in one safe `application/problem+json` format from one advice.
>
> **Picture:** one desk, one checklist, one notice form, and a back-office notebook for the details.

- **Turn it on:** `spring-boot-starter-validation`; `@Valid @RequestBody`; constraints directly on `@PathVariable`/`@RequestParam`.
- **Null:** only `@NotNull`/`@NotEmpty`/`@NotBlank` reject null; everything else passes it.
- **Strings:** `@NotNull` lets `""` through; `@NotBlank` doesn't. `@Email` accepts `""`. `@Pattern` must match the whole string.
- **Nesting:** `@Valid` on the field or type argument; paths like `lines[1].quantity`.
- **Groups:** `@Validated(OnCreate.class)`; ungrouped constraints are Default and are skipped unless `OnCreate extends Default`.
- **Custom:** `@Constraint(validatedBy = ...)` + `ConstraintValidator`; return `true` for null; class-level for cross-field rules.
- **Exceptions:** `MethodArgumentNotValidException` (body), `HandlerMethodValidationException` (parameters, 6.1+), `ConstraintViolationException` (AOP on services); all → 400.
- **Format:** RFC 9457 `ProblemDetail`: `type`, `title`, `status`, `detail`, `instance` + extensions; `application/problem+json`.
- **Advice:** one `@RestControllerAdvice` extending `ResponseEntityExceptionHandler`; the closest exception type wins; a catch-all for 500.
- **Statuses:** 400 input, 401/403 auth, 404 missing, 405/415 protocol, 409 state conflict, 500 bug, 503 dependency down.
- **Safety:** 4xx specific, 5xx vague + reference; `server.error.include-*=never`; full details only in the log, once, with the correlation id.

---

**Next:** [Day 13 practice problems](day-13-practice-problems.md), then [Day 14: JPA, Hibernate and transactions](day-14-jpa-and-transactions.md): entities and the persistence context, lazy vs eager loading and the N+1 problem, and `@Transactional` propagation and rollback traps.

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 13's constraint rules matched the Jakarta Validation spec and Hibernate Validator's sources; the audit adds the text corners that slip past `@NotBlank`, `@Size` and `@Pattern`, measured on JDK 21 with the same string calls the validators make.
>
> **Picture:** a bouncer who checks the guest list by counting letters: a name written with fancy double-width letters looks twice as long, and a guest in an invisible cloak still counts as "someone".

**More corners:**
- **`@NotBlank` uses `String.isBlank()`** (Hibernate Validator's `NotBlankValidator`), which relies on `Character.isWhitespace`. A non-breaking space (`U+00A0`) is *not* whitespace there, so `"\u00A0"` passes `@NotBlank`. Normalise input (`strip()` doesn't help either; replace `\p{Z}` characters) if names arrive from copy-paste.
- **`@Size` counts UTF-16 `char`s** (`CharSequence.length()`), so one emoji such as 👍 counts as 2. A `@Size(max = 20)` display name rejects 11 emoji.
- **`@Pattern` must match the whole value** (the validator calls `Matcher.matches()`), so `^` and `$` are unnecessary; `\d` matches only ASCII 0–9 unless the pattern uses `(?U)`, so Devanagari digits fail a `\d{10}` phone check.
- **`@Email` accepts `a@b`** (no dot needed in the domain) and doesn't check that the mailbox exists; add `@Pattern` or verify by sending a link.
- **`null` passes every constraint except `@NotNull`, `@NotEmpty` and `@NotBlank`**, so `@Size(min = 3)` alone allows a missing field.
- **`@Validated` on a service class** throws `ConstraintViolationException`, which Spring MVC doesn't map, so the client sees 500 unless you handle it; controller method parameters with constraints throw `HandlerMethodValidationException` (Spring Framework 6.1+), mapped to 400.
- **Error order is not guaranteed** by Bean Validation; sort field errors (by field, then code) before returning them, or clients and tests become flaky.

**Internals, run on JDK 21:** the exact checks the validators perform, on tricky inputs.

```java
import java.util.regex.*;                                                       // Pattern, Matcher

public class TextCorners {                                                      // what @NotBlank, @Size and @Pattern really see
    public static void main(String[] args) {                                    // entry point
        String[][] inputs = {{"Asha", "plain name"}, {"\u00A0", "one non-breaking space"}, {" \t", "space and tab"}, // test values
                             {"👍👍👍", "three emoji"}, {"9840012345", "ASCII phone"}, {"९८४००१२३४५", "Devanagari digits"}}; // more values
        Pattern phone = Pattern.compile("\\d{10}");                             // @Pattern(regexp = "\\d{10}")
        Pattern phoneU = Pattern.compile("(?U)\\d{10}");                        // same with Unicode classes
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Input | length() (@Size) | code points | isBlank() (@NotBlank fails?) | \\d{10} matches() | (?U)\\d{10} |"); // header
        System.out.println("|---|---|---|---|---|---|");                       // separator
        for (String[] in : inputs) {                                            // each input
            String s = in[0];                                                   // the value
            System.out.println("| " + in[1] + " | " + s.length() + " | " + s.codePointCount(0, s.length()) + " | " + s.isBlank() // counts and blankness
                + " | " + phone.matcher(s).matches() + " | " + phoneU.matcher(s).matches() + " |"); // regex checks
        }
        System.out.println("find() vs matches() on 'x9840012345y': " + phone.matcher("x9840012345y").find() + " vs " + phone.matcher("x9840012345y").matches()); // why the validator uses matches()
    }
}
```

```text
== DR1
| Input | length() (@Size) | code points | isBlank() (@NotBlank fails?) | \d{10} matches() | (?U)\d{10} |
|---|---|---|---|---|---|
| plain name | 4 | 4 | false | false | false |
| one non-breaking space | 1 | 1 | false | false | false |
| space and tab | 2 | 2 | true | false | false |
| three emoji | 6 | 3 | false | false | false |
| ASCII phone | 10 | 10 | false | true | true |
| Devanagari digits | 10 | 10 | false | false | true |
find() vs matches() on 'x9840012345y': true vs false
```

**Dry run 4: tricky strings through the validators' own checks** (copied from the output above)

| Input | length() (@Size) | code points | isBlank() (@NotBlank fails?) | \d{10} matches() | (?U)\d{10} |
|---|---|---|---|---|---|
| plain name | 4 | 4 | false | false | false |
| one non-breaking space | 1 | 1 | false | false | false |
| space and tab | 2 | 2 | true | false | false |
| three emoji | 6 | 3 | false | false | false |
| ASCII phone | 10 | 10 | false | true | true |
| Devanagari digits | 10 | 10 | false | false | true |

Reading it: the non-breaking space is not blank, so it slips past `@NotBlank`; the space-and-tab string is caught. Three emoji are 3 characters to a person but 6 to `@Size`. The Devanagari phone number fails `\d` unless the pattern opts into Unicode classes, and `matches()` (what `@Pattern` uses) rejects surrounding junk that `find()` would accept.

**More scenarios:**
13. **Support finds customers whose name looks empty in the admin screen, though the field has `@NotBlank`.** The names are a single non-breaking space pasted from a document. Normalise Unicode spaces before validating (`replaceAll("\\p{Z}+", " ").strip()`), or add a `@Pattern` that requires a letter.
14. **Users from a Hindi-language keyboard can't save their phone number.** The keyboard sends Devanagari digits and `\d{10}` accepts only ASCII digits. Convert digits with `Character.digit(c, 10)` before validating, or use `(?U)` and normalise before storing.
