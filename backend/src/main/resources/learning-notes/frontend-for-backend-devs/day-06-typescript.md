# Frontend Day 6: TypeScript for Java Developers (Types, Interfaces, Generics, Narrowing)

**Goal:** use TypeScript to get back the safety you are used to from Java, while understanding the big difference: TypeScript types are **structural** and are **erased** before the code runs. Every idea has a TypeScript example and the Java you would have written.

**Facts used today (from official docs, read without saving):**
- **TypeScript Handbook (typescriptlang.org):** TypeScript is a typed superset of JavaScript; the compiler `tsc` checks types and emits JavaScript; types are erased and do not exist at runtime; type compatibility is structural ("if it has the right shape, it fits"); `strict` mode turns on `strictNullChecks` and `noImplicitAny`, among others. The current major version is TypeScript 7.0.
- **Handbook, Narrowing:** `typeof`, `instanceof`, `in`, equality checks, truthiness checks, user-defined type guards (`x is T`) and discriminated unions narrow a union type; the `never` type makes exhaustiveness checks possible.
- **Handbook, Utility Types:** `Partial`, `Required`, `Readonly`, `Pick`, `Omit`, `Record`, `ReturnType` and others are built in.
- **Node.js documentation, Modules: TypeScript:** Node v24.22.1 runs `.ts` files directly by stripping erasable type syntax; it does not type-check, and syntax that needs code generation (such as `enum`, `namespace` with values, and constructor parameter properties) is not supported by default.

**How this note was verified:** every TypeScript block was run with node v24.22.1 using its built-in type stripping, and the real output is pasted below it. Important: node removes the types without checking them. The blocks were written to pass `tsc --strict`, but `tsc` itself was **not run**, because installing the `typescript` package is not allowed on this machine. Blocks that show a deliberate compile error are marked "not run" and quote the error message you would see. Every Java equivalent was compiled with JDK 21.

## 1. What TypeScript is: JavaScript plus erased types
> **In one line:** TypeScript adds type annotations to JavaScript; the compiler checks them and removes them, so at runtime it is plain JavaScript.
>
> **Picture:** scaffolding around a building: essential while building, gone when people move in.

Java keeps types at runtime (classes, `instanceof`, reflection; only generics are erased). TypeScript erases **all** types, so you cannot ask at runtime "is this a `User`?" unless you write the check yourself (section 10). The workflow: `tsc --noEmit` (or your editor) checks types; a bundler such as Vite or node's type stripping just removes them.

**TypeScript:**

```ts
type Money = number;
function addTax(amount: Money, rate: number = 0.18): Money {
  return Math.round(amount * (1 + rate) * 100) / 100;
}
const total: Money = addTax(100);
console.log(total, typeof total);
interface User { id: number; name: string }
const u: User = { id: 1, name: "Asha" };
console.log(u, Object.keys(u), "<- no trace of the User type at runtime");
```

**Output:**

```text
118 number
{ id: 1, name: 'Asha' } [ 'id', 'name' ] <- no trace of the User type at runtime
```

**Java equivalent:**

```java
record User(long id, String name) {} // a real runtime class
User u = new User(1, "Asha"); // typed
System.out.println(u + " " + (u instanceof User)); // Java can check the type at runtime; TypeScript cannot
```

## 2. Basic types and inference
> **In one line:** number, string, boolean, arrays, tuples, null and undefined; most types are inferred, so annotate function signatures and let locals infer.
>
> **Picture:** labels on jars: you only write a label where the contents are not obvious.

`let n = 5` is inferred as `number`, like Java's `var`. `const s = "a"` is the literal type `"a"`. Arrays are `number[]` or `Array<number>`; tuples are fixed-length typed arrays such as `[string, number]` (Java would use a record). `any` switches checking off; `unknown` is the safe "anything" that must be narrowed before use. In the run below, `anything.toFixed` compiles only because of `any`; strings have no `toFixed`, so the value is `undefined` at runtime.

**TypeScript:**

```ts
let count = 5;
const label = "orders";
const prices: number[] = [120, 300];
const pair: [string, number] = ["pen", 2];
let anything: any = "text";
anything = anything.toFixed;
let safe: unknown = JSON.parse('{"x": 1}');
if (typeof safe === "object" && safe !== null && "x" in safe) console.log("narrowed unknown:", safe.x);
console.log(count + 1, label.toUpperCase(), prices.length, pair[0], typeof anything);
```

**Output:**

```text
narrowed unknown: 1
6 ORDERS 2 pen undefined
```

**Java equivalent:**

```java
var count = 5; // inferred int, like let count = 5
final List<Integer> prices = List.of(120, 300); // number[]
record Pair(String item, int qty) {} // Java has no tuples; a record plays that role
Object safe = "text"; // like unknown: you must check before using it
if (safe instanceof String s) System.out.println(s.length()); // pattern matching narrows, like TypeScript
```

## 3. Interfaces, type aliases and structural typing
> **In one line:** an interface or type alias describes a shape; any object with that shape fits, whether or not it says "implements": this is structural typing.
>
> **Picture:** a socket that accepts any plug with the right pins, whoever made it.

In Java, `class A implements Shape` is required before an `A` counts as a `Shape` (nominal typing). In TypeScript, an object literal, a class instance or a parsed JSON value all fit `Shape` if they have the members. Optional properties use `?`; `readonly` blocks reassignment at compile time only. Object literals passed directly get an extra "excess property" check; objects in variables do not.

**TypeScript:**

```ts
interface Point { readonly x: number; readonly y: number; label?: string }
type Named = { name: string };
function describe(p: Point): string { return `(${p.x}, ${p.y})${p.label ? " " + p.label : ""}`; }
class Pixel { x: number; y: number; color = "red"; constructor(x: number, y: number) { this.x = x; this.y = y; } }
const fromJson = JSON.parse('{"x": 3, "y": 4}') as Point;
const extra = { x: 1, y: 2, z: 99 };
console.log(describe({ x: 0, y: 0, label: "origin" }), describe(new Pixel(5, 6)), describe(fromJson), describe(extra));
const both: Point & Named = { x: 1, y: 1, name: "corner" };
console.log(both.name);
```

**Output:**

```text
(0, 0) origin (5, 6) (3, 4) (1, 2)
corner
```

**Java equivalent:**

```java
interface Point { int x(); int y(); } // nominal: only classes that say implements Point count
record Pixel(int x, int y) implements Point {} // must declare it
Point p = new Pixel(5, 6); // fits because of the implements clause, not because of the shape
System.out.println(p.x() + "," + p.y()); // 5,6
```

## 4. Union and literal types instead of enums
> **In one line:** a union type says "one of these"; literal unions such as "NEW" | "PAID" replace most enums and cost nothing at runtime.
>
> **Picture:** a menu with a fixed list of dishes: anything not on the list is rejected at the counter.

`type Status = "NEW" | "PAID" | "SHIPPED"` gives autocomplete and typo checks with plain strings at runtime, which matches the JSON a Spring API sends. For a list of values at runtime, use an `as const` array or object and derive the type from it. TypeScript `enum` exists but generates code, so node's type stripping refuses it and many teams avoid it.

**TypeScript:**

```ts
const STATUSES = ["NEW", "PAID", "SHIPPED"] as const;
type Status = (typeof STATUSES)[number];
function next(s: Status): Status { return s === "NEW" ? "PAID" : "SHIPPED"; }
function isStatus(x: string): x is Status { return (STATUSES as readonly string[]).includes(x); }
const fromApi = "PAID";
console.log(next("NEW"), next(fromApi), isStatus("PAID"), isStatus("paid"));
const HttpStatus = { OK: 200, NOT_FOUND: 404 } as const;
type HttpCode = (typeof HttpStatus)[keyof typeof HttpStatus];
const code: HttpCode = HttpStatus.NOT_FOUND;
console.log(code, Object.keys(HttpStatus));
```

**Output:**

```text
PAID SHIPPED true false
404 [ 'OK', 'NOT_FOUND' ]
```

**Java equivalent:**

```java
enum Status { NEW, PAID, SHIPPED } // a real runtime type in Java
Status next = Status.valueOf("NEW") == Status.NEW ? Status.PAID : Status.SHIPPED; // valueOf parses JSON strings
System.out.println(next + " " + Arrays.toString(Status.values())); // PAID [NEW, PAID, SHIPPED]
```

## 5. Narrowing and discriminated unions
> **In one line:** inside an if that checks typeof, instanceof, in or a "kind" field, TypeScript narrows the union to the matching member; a never check makes a switch exhaustive.
>
> **Picture:** a sorting office: after reading the label, the clerk knows exactly which kind of parcel is in hand.

A discriminated union gives every member a literal `kind` (or `type`) field. Switching on it narrows each branch, exactly like Java 21's sealed interfaces with pattern matching in `switch`. Assigning the leftover value to `never` in the default branch makes the compiler complain when someone adds a new member and forgets a case.

**TypeScript:**

```ts
type Shape =
  | { kind: "circle"; r: number }
  | { kind: "rect"; w: number; h: number }
  | { kind: "tri"; b: number; h: number };
function area(s: Shape): number {
  switch (s.kind) {
    case "circle": return Math.round(Math.PI * s.r * s.r * 100) / 100;
    case "rect": return s.w * s.h;
    case "tri": return (s.b * s.h) / 2;
    default: { const unreachable: never = s; throw new Error("unknown shape " + JSON.stringify(unreachable)); }
  }
}
function fmt(x: string | number | Date | null): string {
  if (x === null) return "none";
  if (typeof x === "number") return x.toFixed(1);
  if (x instanceof Date) return x.toISOString().slice(0, 10);
  return x.trim();
}
console.log(area({ kind: "circle", r: 1 }), area({ kind: "rect", w: 2, h: 3 }), area({ kind: "tri", b: 3, h: 3 }));
console.log(fmt(null), fmt(2), fmt(new Date(Date.UTC(2030, 0, 15))), fmt("  ok  "));
```

**Output:**

```text
3.14 6 4.5
none 2.0 2030-01-15 ok
```

**Java equivalent:**

```java
sealed interface Shape permits Circle, Rect {} // closed set of members
record Circle(double r) implements Shape {} // one member
record Rect(double w, double h) implements Shape {} // another member
static double area(Shape s) { return switch (s) { case Circle c -> Math.PI * c.r() * c.r(); case Rect r -> r.w() * r.h(); }; } // exhaustive switch, no default needed
```

## 6. Function types, optional parameters and overloads
> **In one line:** parameters and return types are annotated; ? marks an optional parameter; function types are written (a: A) => B; overloads are several signatures over one body.
>
> **Picture:** a job description: what you hand in, what you get back.

There is no method overloading by different bodies as in Java: you write overload signatures and one implementation that checks its arguments. A function type `(item: T) => boolean` replaces Java's `Predicate<T>`. `void` means "the return value is ignored".

**TypeScript:**

```ts
type Predicate<T> = (item: T) => boolean;
function count<T>(items: T[], keep: Predicate<T>): number { return items.filter(keep).length; }
function greet(name: string, greeting?: string): string { return `${greeting ?? "Hello"}, ${name}`; }
function parse(x: string): number;
function parse(x: string[]): number[];
function parse(x: string | string[]): number | number[] { return Array.isArray(x) ? x.map(Number) : Number(x); }
const log: (msg: string) => void = (msg) => console.log("log:", msg);
log(greet("Ravi"));
console.log(count([3, 8, 12], (n) => n > 5), greet("Meena", "Hi"), parse("42"), parse(["1", "2"]));
```

**Output:**

```text
log: Hello, Ravi
2 Hi, Meena 42 [ 1, 2 ]
```

**Java equivalent:**

```java
static long count(List<Integer> items, Predicate<Integer> keep) { return items.stream().filter(keep).count(); } // Predicate<T>
static int parse(String x) { return Integer.parseInt(x); } // overload 1: its own body
static int[] parse(String[] x) { return Arrays.stream(x).mapToInt(Integer::parseInt).toArray(); } // overload 2: another body
```

## 7. Generics: functions and constraints
> **In one line:** generic type parameters work like Java's, with extends for constraints and keyof for "a key of this type"; there are no wildcards, and inference usually fills them in.
>
> **Picture:** a labelled box that promises: whatever type goes in, the same type comes out.

`function first<T>(xs: T[]): T | undefined` is `static <T> Optional<T> first(List<T> xs)`. `K extends keyof T` lets a function accept only real property names, which Java cannot express without reflection. Because TypeScript types are erased, you cannot write `new T()` or `x instanceof T`; pass a function or a class value instead, as Java code passes a `Class<T>`.

**TypeScript:**

```ts
function first<T>(xs: T[]): T | undefined { return xs[0]; }
function pluck<T, K extends keyof T>(items: T[], key: K): T[K][] { return items.map((i) => i[key]); }
function longest<T extends { length: number }>(a: T, b: T): T { return a.length >= b.length ? a : b; }
function groupBy<T, K extends string>(items: T[], keyOf: (t: T) => K): Record<K, T[]> {
  const out = {} as Record<K, T[]>;
  for (const it of items) (out[keyOf(it)] ??= []).push(it);
  return out;
}
const orders = [{ id: 1, status: "NEW", total: 120 }, { id: 2, status: "PAID", total: 300 }, { id: 3, status: "NEW", total: 50 }];
console.log(first(orders)?.id, first([]), pluck(orders, "total"), longest("java", "ts"), longest([1, 2], [3]));
console.log(groupBy(orders, (o) => o.status));
```

**Output:**

```text
1 undefined [ 120, 300, 50 ] java [ 1, 2 ]
{
  NEW: [
    { id: 1, status: 'NEW', total: 120 },
    { id: 3, status: 'NEW', total: 50 }
  ],
  PAID: [ { id: 2, status: 'PAID', total: 300 } ]
}
```

**Java equivalent:**

```java
static <T> Optional<T> first(List<T> xs) { return xs.stream().findFirst(); } // generic method
static <T extends CharSequence> T longest(T a, T b) { return a.length() >= b.length() ? a : b; } // bounded type parameter, like extends { length }
static <T, K> Map<K, List<T>> groupBy(List<T> items, Function<T, K> keyOf) { return items.stream().collect(Collectors.groupingBy(keyOf)); } // groupingBy
```

## 8. Generic types: ApiResponse<T> and Result<T, E>
> **In one line:** generic interfaces and unions model API envelopes and success-or-error results, so callers must handle both cases.
>
> **Picture:** a parcel form with a "contents" field whose type the sender fills in.

A Spring controller often returns an envelope such as `{ data, error }`. In TypeScript, model it as a discriminated union so `data` can be used only after checking `ok`. Classes can be generic too; use `#field` (real runtime privacy) or `private` (compile-time only). Avoid constructor parameter properties (`constructor(private x: number)`): they generate code, so node's type stripping refuses them.

**TypeScript:**

```ts
type Result<T, E = string> = { ok: true; value: T } | { ok: false; error: E };
interface Page<T> { items: T[]; page: number; total: number }
function parsePositive(s: string): Result<number> {
  const n = Number(s);
  return Number.isInteger(n) && n > 0 ? { ok: true, value: n } : { ok: false, error: `not a positive integer: "${s}"` };
}
class TypedCache<K, V> {
  #map = new Map<K, V>();
  readonly limit: number;
  constructor(limit: number = 2) { this.limit = limit; }
  set(k: K, v: V): this { this.#map.set(k, v); if (this.#map.size > this.limit) this.#map.delete(this.#map.keys().next().value as K); return this; }
  get(k: K): V | undefined { return this.#map.get(k); }
}
for (const s of ["12", "-3", "abc"]) { const r = parsePositive(s); console.log(r.ok ? `value ${r.value}` : `error ${r.error}`); }
const page: Page<string> = { items: ["a", "b"], page: 0, total: 2 };
console.log(page.items.length, new TypedCache<string, number>().set("a", 1).set("b", 2).set("c", 3).get("a"));
```

**Output:**

```text
value 12
error not a positive integer: "-3"
error not a positive integer: "abc"
2 undefined
```

**Java equivalent:**

```java
sealed interface Result<T> permits Ok, Err {} // Result as a sealed interface
record Ok<T>(T value) implements Result<T> {} // success
record Err<T>(String error) implements Result<T> {} // failure
record Page<T>(List<T> items, int page, long total) {} // like Spring Data's Page<T>
```

## 9. Utility types: Partial, Pick, Omit, Record and friends
> **In one line:** built-in type functions derive new types from existing ones: Partial makes every field optional, Pick and Omit select fields, Record builds a map type, ReturnType reads a function's result type.
>
> **Picture:** a photocopier with settings: same document, some fields blanked or highlighted.

They replace a lot of Java DTO boilerplate: a PATCH body is `Partial<User>`, a create request is `Omit<User, "id">`, a public view is `Pick<User, "id" | "name">`. They exist only at compile time; the runtime code below just shows the shapes that fit them.

**TypeScript:**

```ts
interface User { id: number; name: string; email: string; role: "admin" | "user" }
type CreateUser = Omit<User, "id">;
type PatchUser = Partial<CreateUser>;
type PublicUser = Pick<User, "id" | "name">;
type CountByRole = Record<User["role"], number>;
const created: CreateUser = { name: "Asha", email: "asha@example.com", role: "user" };
const patch: PatchUser = { email: "new@example.com" };
const user: User = { id: 7, ...created, ...patch };
const view: PublicUser = { id: user.id, name: user.name };
const counts: CountByRole = { admin: 0, user: 1 };
function makeUser() { return { id: 1, name: "x" }; }
type Made = ReturnType<typeof makeUser>;
const m: Made = makeUser();
const frozen: Readonly<User> = Object.freeze(user);
console.log(user, view, counts, m, Object.isFrozen(frozen));
```

**Output:**

```text
{ id: 7, name: 'Asha', email: 'new@example.com', role: 'user' } { id: 7, name: 'Asha' } { admin: 0, user: 1 } { id: 1, name: 'x' } true
```

**Java equivalent:**

```java
record User(long id, String name, String email, String role) {} // the full entity
record CreateUser(String name, String email, String role) {} // Java needs a separate DTO per shape
record PatchUser(Optional<String> name, Optional<String> email) {} // and Optional fields for partial updates
```

## 10. unknown at the boundary: type guards and runtime validation
> **In one line:** data from fetch, JSON or localStorage is unknown at runtime; check it with a type guard (x is T) or a schema library before trusting the type.
>
> **Picture:** a customs desk: the passport says "User", but someone still checks the photo.

`response.json()` returns `any`, and writing `as User` only silences the compiler. A type guard is a function returning `x is User` that really checks the fields. Libraries such as Zod generate both the check and the type from one schema, much like Bean Validation annotations on a Java DTO. Practice problem P3 builds a tiny validator.

**TypeScript:**

```ts
interface User { id: number; name: string; tags: string[] }
function isUser(x: unknown): x is User {
  if (typeof x !== "object" || x === null) return false;
  const o = x as Record<string, unknown>;
  return typeof o.id === "number" && typeof o.name === "string" && Array.isArray(o.tags) && o.tags.every((t) => typeof t === "string");
}
function assertUser(x: unknown): asserts x is User { if (!isUser(x)) throw new TypeError("not a User: " + JSON.stringify(x)); }
const good: unknown = JSON.parse('{"id": 1, "name": "Asha", "tags": ["vip"]}');
const bad: unknown = JSON.parse('{"id": "1", "name": "Asha"}');
console.log(isUser(good), isUser(bad));
const lied = bad as User;
console.log("as User compiled fine, but id is a", typeof lied.id, "and tags is", lied.tags);
try { assertUser(bad); } catch (e) { console.log((e as Error).message); }
assertUser(good);
console.log(good.tags.join(","));
```

**Output:**

```text
true false
as User compiled fine, but id is a string and tags is undefined
not a User: {"id":"1","name":"Asha"}
vip
```

**Java equivalent:**

```java
record UserDto(Long id, String name, List<String> tags) { UserDto { Objects.requireNonNull(id, "id"); Objects.requireNonNull(name, "name"); tags = List.copyOf(tags); } } // a compact constructor validates at the boundary; Spring would add @Valid
```

## 11. null, undefined and strictNullChecks
> **In one line:** with strict mode, null and undefined are not part of every type: string means a real string, and string | null forces a check before use.
>
> **Picture:** a form where "optional" fields are clearly marked, so nobody assumes they are filled.

This is the feature Java developers miss most: no `NullPointerException` surprises, because `user.address.city` will not compile when `address` may be undefined. Use `?.`, `??` or an explicit check. The non-null assertion `x!` tells the compiler "trust me" and is the TypeScript version of calling `Optional.get()` without checking.

**TypeScript:**

```ts
interface Address { city: string }
interface Customer { name: string; address?: Address; phone: string | null }
function city(c: Customer): string { return c.address?.city ?? "unknown"; }
function phoneDigits(c: Customer): number { return c.phone === null ? 0 : c.phone.replace(/[^0-9]/g, "").length; }
const a: Customer = { name: "Asha", phone: "+91 98765 43210" };
const b: Customer = { name: "Ravi", address: { city: "Chennai" }, phone: null };
console.log(city(a), city(b), phoneDigits(a), phoneDigits(b));
try { console.log(a.address!.city); } catch (e) { console.log("the ! assertion lied:", (e as Error).constructor.name); }
```

**Output:**

```text
unknown Chennai 12 0
the ! assertion lied: TypeError
```

**Java equivalent:**

```java
record Customer(String name, Optional<String> city, String phone) {} // Java marks absence with Optional or @Nullable
Customer a = new Customer("Asha", Optional.empty(), null); // nothing stops the null phone in Java
System.out.println(a.city().orElse("unknown")); // like ?. plus ??
try { System.out.println(a.phone().length()); } catch (NullPointerException e) { System.out.println("NPE: TypeScript strict mode would have refused to compile this"); } // the classic NPE
```

## 12. Classes, interfaces and abstract classes
> **In one line:** classes work like Java classes with fields, constructors, implements and extends; private is compile-time only, #private is enforced at runtime.
>
> **Picture:** the same blueprint language, with a different building inspector.

`implements` is optional for compatibility (structure decides), but writing it documents intent and gets an early error. `abstract` classes and methods exist. `protected` and `private` are checked only by the compiler; `#field` is real privacy. Prefer plain functions and object types for data; use classes for behaviour with state. The last line of the output shows that the `protected` field `sent` is an ordinary property at runtime, while `#secretKey` does not appear at all.

**TypeScript:**

```ts
interface Notifier { send(to: string, msg: string): string }
abstract class BaseNotifier implements Notifier {
  protected sent = 0;
  abstract channel(): string;
  send(to: string, msg: string): string { this.sent++; return `[${this.channel()}] to ${to}: ${msg} (#${this.sent})`; }
}
class EmailNotifier extends BaseNotifier { channel(): string { return "email"; } }
class SmsNotifier extends BaseNotifier {
  #secretKey = "placeholder-key";
  channel(): string { return "sms"; }
  keyLength(): number { return this.#secretKey.length; }
}
const all: Notifier[] = [new EmailNotifier(), new SmsNotifier()];
for (const n of all) console.log(n.send("user@example.com", "Your order shipped"));
const sms = new SmsNotifier();
console.log(sms.keyLength(), (sms as unknown as Record<string, unknown>)["sent"], Object.keys(sms));
```

**Output:**

```text
[email] to user@example.com: Your order shipped (#1)
[sms] to user@example.com: Your order shipped (#1)
15 0 [ 'sent' ]
```

**Java equivalent:**

```java
interface Notifier { String send(String to, String msg); } // contract
abstract static class BaseNotifier implements Notifier { protected int sent; abstract String channel(); public String send(String to, String msg) { sent++; return "[" + channel() + "] to " + to + ": " + msg; } } // template method
static class EmailNotifier extends BaseNotifier { String channel() { return "email"; } } // concrete class
```

## 13. as versus satisfies
> **In one line:** as overrides the compiler (a cast that is never checked at runtime); satisfies checks a value against a type while keeping its precise inferred type.
>
> **Picture:** as is signing "I checked it" without looking; satisfies is letting the inspector look and keeping your own detailed notes.

A Java cast throws `ClassCastException` when wrong; a TypeScript `as` never throws, so it can hide bugs. Use `as` only after a real check (or for `as const`). `satisfies` is ideal for configuration objects: the compiler validates the keys and values, and you keep literal types for autocomplete.

**TypeScript:**

```ts
type Route = { path: string; auth: boolean };
const routes = {
  home: { path: "/", auth: false },
  admin: { path: "/admin", auth: true },
} satisfies Record<string, Route>;
const key: keyof typeof routes = "admin";
console.log(routes[key].path, Object.keys(routes));
const n = "42" as unknown as number;
console.log(typeof n, "<- as changed nothing at runtime");
```

**Output:**

```text
/admin [ 'home', 'admin' ]
string <- as changed nothing at runtime
```

**Java equivalent:**

```java
Object o = "42"; // a String in an Object variable
try { Integer n = (Integer) o; } catch (ClassCastException e) { System.out.println("Java casts are checked at runtime"); } // TypeScript as is never checked
```

## 14. Mapped, conditional and template literal types
> **In one line:** type-level functions: mapped types transform every property, conditional types choose a type with extends ? :, and template literal types build string types such as "on" + Capitalize<Event>.
>
> **Picture:** a mail-merge template that produces a new form from an old one.

You will mostly read these in library types rather than write them. They have no Java equivalent: Java generics cannot compute new types. The runtime code shows values that fit the computed types.

**TypeScript:**

```ts
type Flags<T> = { [K in keyof T]: boolean };
type NonNull<T> = T extends null | undefined ? never : T;
type EventName = "click" | "submit";
type Handler = `on${Capitalize<EventName>}`;
type ElementOf<T> = T extends (infer U)[] ? U : never;
interface Form { email: string; age: number }
const dirty: Flags<Form> = { email: true, age: false };
const h: Handler = "onSubmit";
const x: NonNull<string | null> = "present";
const e: ElementOf<number[]> = 3;
console.log(dirty, h, x, e);
```

**Output:**

```text
{ email: true, age: false } onSubmit present 3
```

**Java equivalent:**

```java
Map<String, Boolean> dirty = Map.of("email", true, "age", false); // Java falls back to a map with string keys
System.out.println(dirty.get("email")); // no compile-time link to the Form fields
```

## 15. tsconfig and strict mode
> **In one line:** one JSON file sets the language level and the checks; always use "strict": true in new code.
>
> **Picture:** the compiler flags you pass to javac, written down once.

The most important options: `strict` (turns on null checks and no implicit `any`), `target` (output JavaScript version), `module` and `moduleResolution` (how imports are found), `noEmit` (only check; let Vite build), and `jsx` (for React files). A typical Vite plus React project ships something like this:

```json
{
  "compilerOptions": {
    "target": "ES2022",
    "module": "ESNext",
    "moduleResolution": "bundler",
    "jsx": "react-jsx",
    "strict": true,
    "noUncheckedIndexedAccess": true,
    "noEmit": true,
    "skipLibCheck": true
  },
  "include": ["src"]
}
```

Checking types happens in the editor and in CI with the compiler (shown, not run here):

```bash
# not run: needs the typescript package, which is not installed on this machine
npx tsc --noEmit          # check types for the whole project, write no files
npx tsc --noEmit --watch  # keep checking while you edit
```

What `tsc` would print for two classic mistakes (quoted from the compiler's well-known messages; not run here):

```ts
// not run: tsc would report these errors
const id: number = "7";
// error TS2322: Type 'string' is not assignable to type 'number'.
function city(c: { address?: { city: string } }) { return c.address.city; }
// error TS18048: 'c.address' is possibly 'undefined'.
```

**Java equivalent:**

```java
// not run: javac flags play the same role as tsconfig options
// javac --release 21 -Xlint:all -Werror Main.java  (language level, all warnings, warnings as errors)
```


## 16. Typing a fetch call end to end
> **In one line:** type the API response once, validate it at the edge, and the rest of the app gets checked types; generics keep the helper reusable.
>
> **Picture:** a translator at the border who also checks documents.

This is the shape you will use on Day 10 with a Spring Boot API. The helper is generic in the result type and takes a guard function, so a wrong response becomes a clear error instead of `undefined` deep inside a component. (The Response objects stand in for real network calls.)

**TypeScript:**

```ts
interface Link { code: string; url: string; clicks: number }
const isLink = (x: unknown): x is Link => typeof x === "object" && x !== null && typeof (x as Link).code === "string" && typeof (x as Link).url === "string" && typeof (x as Link).clicks === "number";
async function getJson<T>(res: Response, guard: (x: unknown) => x is T): Promise<T> {
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body: unknown = await res.json();
  if (!guard(body)) throw new Error("unexpected response shape");
  return body;
}
const ok = new Response(JSON.stringify({ code: "abc", url: "https://example.com", clicks: 3 }));
const wrong = new Response(JSON.stringify({ code: "abc", target: "https://example.com" }));
getJson(ok, isLink).then((l) => console.log(l.code, l.clicks + 1));
getJson(wrong, isLink).catch((e: Error) => console.log("rejected:", e.message));
getJson(new Response("{}", { status: 500 }), isLink).catch((e: Error) => console.log("rejected:", e.message));
```

**Output:**

```text
rejected: HTTP 500
abc 4
rejected: unexpected response shape
```

**Java equivalent:**

```java
record Link(String code, String url, int clicks) {} // Jackson maps JSON to this record and fails on wrong types
// var link = new ObjectMapper().readValue(json, Link.class); // runtime-checked mapping (Jackson not on this classpath)
```

## 17. Java habits that bite in TypeScript
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends.

| Java habit | TypeScript reality | Do this instead |
|---|---|---|
| types exist at runtime | all types are erased | write runtime checks at the boundary |
| casts are checked | as is never checked | type guards; as only after a check |
| implements decides compatibility | shape decides compatibility | use brands for ids that must not mix |
| enum for fixed values | enum generates code; strippers refuse it | literal unions and as const objects |
| overloads with separate bodies | one body behind several signatures | unions or optional parameters |
| null checks by discipline | strictNullChecks enforces them | turn on strict; avoid the ! assertion |
| new T() with reflection | impossible: T is erased | pass a factory function |
| wildcards ? extends T | no wildcards | plain type parameters and constraints |
| private is enforced | private is compile-time only | #field for real privacy |
| DTO class per shape | derive shapes with utility types | Omit, Pick and Partial |
| Object as a catch-all | any switches checking off | unknown, then narrow |
| sealed plus switch | discriminated unions plus never | a kind field and an exhaustive switch |

## 18. Scenarios: what would you do?
> **In one line:** twelve TypeScript situations from real projects.
>
> **Picture:** a code review checklist.

| # | Situation | Problem | Fix |
|---|---|---|---|
| 1 | res.json() as User, then crash on user.tags.map | as checks nothing | type guard or schema validation |
| 2 | A new order status breaks a screen silently | switch without exhaustiveness | never check in default |
| 3 | userId passed where orderId was expected | both are plain number | branded types |
| 4 | any spreads through the codebase | implicit any from untyped JSON | strict mode and unknown |
| 5 | Node refuses to run a .ts file with an enum | enum is not erasable | literal union or as const object |
| 6 | PATCH form needs every field typed again | duplicate DTO | Partial of the create type |
| 7 | Possibly undefined error on an array index | noUncheckedIndexedAccess | check the element or use at() with ?? |
| 8 | A config object accepts a typo key | type widened to string keys | satisfies with a Record type |
| 9 | Long ids lose digits from the backend | number type hides precision loss | type ids as string |
| 10 | Date fields are strings at runtime | JSON has no Date type | type as string and parse explicitly |
| 11 | The build passes with type errors | the bundler only strips types | tsc --noEmit in CI |
| 12 | Generic helper returns any | missing type parameter | declare <T> and return T |

## 19. Interview questions on today
> **In one line:** common TypeScript questions for full-stack roles.
>
> **Picture:** the type-system round.

**Q1. interface versus type?**

<details><summary>Answer</summary>

Both describe shapes; interfaces can be reopened and extended with extends; type aliases can also name unions, tuples and computed types. Pick one style per codebase.

</details>

**Q2. any versus unknown?**

<details><summary>Answer</summary>

any disables checking; unknown accepts anything but must be narrowed before use, so it is the safe choice for untrusted data.

</details>

**Q3. What is structural typing?**

<details><summary>Answer</summary>

Compatibility is decided by the members a value has, not by declared names; Java is nominal.

</details>

**Q4. What is a discriminated union?**

<details><summary>Answer</summary>

A union whose members share a literal field (kind or type); checking it narrows to one member.

</details>

**Q5. What does never mean?**

<details><summary>Answer</summary>

A type with no values: the result of a function that always throws, or what is left after all cases are handled.

</details>

**Q6. Why can TypeScript not check API responses?**

<details><summary>Answer</summary>

Types are erased at compile time; runtime data must be checked with code such as type guards or a schema library.

</details>

**Q7. What does strict mode turn on?**

<details><summary>Answer</summary>

strictNullChecks, noImplicitAny, strictFunctionTypes and other checks; it should be on for all new code.

</details>

**Q8. as versus satisfies?**

<details><summary>Answer</summary>

as overrides the inferred type without checking; satisfies validates against a type and keeps the precise inferred type.

</details>

## 20. What to practise next
> **In one line:** solve the Day 6 set, then build user interfaces with React.
>
> **Picture:** the language is done; next, the screen.

Practice set: [Day 6 practice problems](day-06-practice-problems.md). Previous: [Day 5](day-05-async-javascript.md). Next: [Day 7: React fundamentals](day-07-react-fundamentals.md). Track index: [INDEX](INDEX.md).
