# Frontend Day 4: JavaScript Core for Java Developers (Types, Equality Traps, Scope, Closures, this)

**Goal:** read and write everyday JavaScript without the traps that catch Java developers: one number type, two kinds of "nothing", `==` versus `===`, truthiness, block scope, closures, and a `this` that depends on how a function is called. Every idea has a runnable JavaScript example and the Java code you would have written.

**Facts used today (from official docs, read without saving):**
- **MDN Web Docs, JavaScript data types:** seven primitive types (string, number, bigint, boolean, undefined, symbol, null) plus objects; `number` is an IEEE 754 double, so integers are exact only up to `Number.MAX_SAFE_INTEGER` (2^53 − 1); `typeof null` is `"object"` for historical reasons.
- **MDN, equality comparisons:** `===` compares without type conversion; `==` converts types first; `Object.is` is like `===` except that `NaN` equals itself and `+0` differs from `-0`; `Map` and `Set` use SameValueZero.
- **MDN, `this`:** in a normal function, `this` is set by how the function is called; arrow functions do not have their own `this` and use the surrounding one; class bodies run in strict mode.
- **MDN, `let`, `const`, `var`:** `let` and `const` are block-scoped and in a temporal dead zone before their declaration; `var` is function-scoped and hoisted as `undefined`.
- **MDN, `Object.groupBy` and `Array.prototype.toSorted`:** both are part of modern JavaScript (available in node v24.22.1, used below).

**How this note was verified:** every JavaScript block was run with node v24.22.1 and its real output is pasted below it; every Java equivalent was compiled with JDK 21.

## 1. Running JavaScript: no main, no class required
> **In one line:** a JavaScript file runs top to bottom; there is no main method, and console.log is System.out.println.
>
> **Picture:** a script read aloud from the first line, rather than a play that starts when the director calls "action".

Node runs a file with `node file.js`; browsers run it from a `<script>` tag. Modern code uses ES modules (`import`/`export`) and strict mode, which turns silent mistakes into errors. Semicolons are optional but most teams keep them (a formatter such as Prettier decides).

**JavaScript:**

```js
console.log("hello from top-level code");
const add = (a, b) => a + b;
console.log("2 + 3 =", add(2, 3));
console.log(typeof add, typeof console, typeof undefinedThing);
```

**Output:**

```text
hello from top-level code
2 + 3 = 5
function object undefined
```

**Java equivalent:**

```java
System.out.println("hello from main"); // Java needs a class and a main method around this
java.util.function.IntBinaryOperator add = (a, b) -> a + b; // a lambda in a typed variable
System.out.println("2 + 3 = " + add.applyAsInt(2, 3)); // 2 + 3 = 5
```

## 2. let, const and var
> **In one line:** use const by default, let when you must reassign, and never var; const freezes the binding, not the object.
>
> **Picture:** a name tag glued to one person (const) versus one you can move to another person (let).

`const list = []` still allows `list.push(1)`, exactly like `final List<Integer> list` in Java. `var` ignores blocks and is hoisted, which causes the classic loop bug in section 11. Using a `let` variable before its line throws a ReferenceError (the temporal dead zone).

**JavaScript:**

```js
const items = [];
items.push("pen");
console.log(items);
try { items = []; } catch (e) { console.log(e.name + ":", e.message); }
if (true) { var leaky = "var ignores blocks"; let sealed = "let stays inside"; }
console.log(leaky, typeof sealed);
console.log(hoisted);
var hoisted = 1;
try { console.log(early); } catch (e) { console.log(e.name + ":", e.message); }
let early = 2;
```

**Output:**

```text
[ 'pen' ]
TypeError: Assignment to constant variable.
var ignores blocks undefined
undefined
ReferenceError: Cannot access 'early' before initialization
```

**Java equivalent:**

```java
final List<String> items = new ArrayList<>(); // final binding, mutable object, like const
items.add("pen"); // allowed
System.out.println(items); // [pen]; reassigning items would not compile
```

## 3. Types: one number type, plus bigint
> **In one line:** all numbers are 64-bit doubles: integer division does not exist, 0.1 + 0.2 is not 0.3, and integers above 2^53 lose precision; use bigint for big exact integers.
>
> **Picture:** one measuring jug for everything, accurate to the millilitre until the quantities get enormous.

There is no `int`, `long` or `float`: `7 / 2` is `3.5` and you write `Math.trunc(7 / 2)` for Java's `7 / 2`. Database ids above 2^53 (for example 64-bit Snowflake ids from a Java backend) must travel as strings in JSON, or they silently change.

**JavaScript:**

```js
console.log(7 / 2, Math.trunc(7 / 2), Math.floor(-7 / 2), -7 % 2);
console.log(0.1 + 0.2, 0.1 + 0.2 === 0.3, Math.abs(0.1 + 0.2 - 0.3) < Number.EPSILON);
console.log(Number.MAX_SAFE_INTEGER, 2 ** 53 + 1, Number.isSafeInteger(2 ** 53));
console.log(JSON.parse('{"id": 1234567890123456789}').id, "<- a 64-bit Java long changed in transit");
console.log(1234567890123456789n + 1n, typeof 10n);
console.log(1 / 0, -1 / 0, 0 / 0, typeof NaN);
```

**Output:**

```text
3.5 3 -4 -1
0.30000000000000004 false true
9007199254740991 9007199254740992 false
1234567890123456800 <- a 64-bit Java long changed in transit
1234567890123456790n bigint
Infinity -Infinity NaN number
```

**Java equivalent:**

```java
System.out.println(7 / 2 + " " + Math.floorDiv(-7, 2) + " " + -7 % 2); // 3 -4 -1: Java has real integer division
System.out.println(0.1 + 0.2); // 0.30000000000000004: same doubles as JavaScript
System.out.println(1234567890123456789L + 1); // 1234567890123456790: exact in a long, unlike a JS number
```

## 4. Strings: immutable UTF-16, with template literals
> **In one line:** strings are immutable sequences of UTF-16 code units like Java Strings; template literals with backticks replace String.format and concatenation.
>
> **Picture:** beads on a string: you never change a bead, you make a new string.

Emoji and many non-Latin characters take two code units, so `.length` counts code units, as in Java. `[...str]` splits by code points. `===` compares string contents (no `.equals` needed), which is one place JavaScript is easier than Java. In the output below, `s.at(-1)` returns only the second half of the emoji (one code unit), so the comparison is false; `[...s].at(-1)` would return the whole emoji.

**JavaScript:**

```js
const name = "Asha", n = 3;
console.log(`${name} has ${n} item${n === 1 ? "" : "s"}`);
const s = "ok👍";
console.log(s.length, [...s].length, s.toUpperCase(), s.at(-1) === "👍");
console.log("a,b,,c".split(","), "  pad ".trim(), "x".repeat(3), "abc".includes("b"));
const a = "java", b = ["ja", "va"].join("");
console.log(a === b);
```

**Output:**

```text
Asha has 3 items
4 3 OK👍 false
[ 'a', 'b', '', 'c' ] pad xxx true
true
```

**Java equivalent:**

```java
String name = "Asha"; int n = 3; // Java
System.out.println("%s has %d item%s".formatted(name, n, n == 1 ? "" : "s")); // Asha has 3 items
String s = "ok\uD83D\uDC4D"; System.out.println(s.length() + " " + s.codePointCount(0, s.length())); // 4 3: same UTF-16 rules
System.out.println("java".equals(String.join("", "ja", "va"))); // true: Java needs equals, JavaScript uses ===
```

## 5. Equality: always use ===
> **In one line:** === compares type and value; == converts types with surprising rules; objects and arrays compare by reference with both.
>
> **Picture:** checking passports (===) versus accepting anyone who says they are roughly the same person (==).

`==` has a whole table of conversions: `"0" == false` is true, `null == undefined` is true, `"" == 0` is true. Use `===` everywhere (linters enforce it), with one accepted exception: `x == null` checks for both null and undefined. `NaN` is not equal to itself; use `Number.isNaN`.

**JavaScript:**

```js
console.log("1" == 1, "1" === 1, "0" == false, "" == 0, null == undefined, null === undefined);
console.log(NaN === NaN, Number.isNaN(NaN), Object.is(NaN, NaN), Object.is(0, -0));
const a = { id: 1 }, b = { id: 1 };
console.log(a === b, a === a, [1, 2] === [1, 2], JSON.stringify(a) === JSON.stringify(b));
const x = undefined;
console.log(x == null, x === null);
```

**Output:**

```text
true false true true true false
false true true false
false true false true
true false
```

**Java equivalent:**

```java
Integer a = 1000, b = 1000; // boxed Integers outside the small cache
System.out.println((a == b) + " " + a.equals(b)); // false true: Java == on objects is reference equality, like JavaScript on objects
System.out.println(Double.isNaN(0.0 / 0.0)); // true: NaN rules are the same IEEE rules
```

## 6. Two kinds of nothing, truthiness, ?? and ?.
> **In one line:** undefined means "never set", null means "set to nothing"; falsy values are false, 0, -0, 0n, "", null, undefined and NaN; ?? and ?. handle missing values safely.
>
> **Picture:** an empty box versus no box at all.

`value || "default"` replaces every falsy value, including a legitimate `0` or `""`; `value ?? "default"` replaces only null and undefined. Optional chaining `user?.address?.city` returns undefined instead of throwing, like a chain of `Optional.map` calls.

**JavaScript:**

```js
const falsy = [false, 0, -0, 0n, "", null, undefined, NaN];
console.log(falsy.map(Boolean));
console.log([[], {}, "0", "false", -1].map(Boolean));
const qty = 0;
console.log(qty || 10, qty ?? 10);
const user = { profile: null };
console.log(user.profile?.city, user.profile?.city ?? "unknown", user.orders?.[0]);
let missing; const obj = {};
console.log(missing, obj.nothing, typeof missing, "nothing" in obj);
```

**Output:**

```text
[
  false, false,
  false, false,
  false, false,
  false, false
]
[ true, true, true, true, true ]
10 0
undefined unknown undefined
undefined undefined undefined false
```

**Java equivalent:**

```java
Map<String, Object> user = new HashMap<>(); user.put("profile", null); // a missing profile
String city = Optional.ofNullable((Map<?, ?>) user.get("profile")).map(p -> (String) p.get("city")).orElse("unknown"); // like user.profile?.city ?? "unknown"
System.out.println(city); // unknown
```

## 7. Type coercion: where JavaScript converts for you
> **In one line:** + with a string concatenates, other arithmetic converts to numbers, and comparisons between strings compare text; convert explicitly with Number() and String().
>
> **Picture:** a cashier who quietly converts currencies without telling you the rate.

Form inputs always give strings, so `"5" + 1` is `"51"`. Convert at the edge with `Number(value)` and check `Number.isNaN`. `Number("")` is `0` and `Number(" 12 ")` is `12`, while `parseInt("12px")` is `12`: decide which one you want.

**JavaScript:**

```js
console.log("5" + 1, "5" - 1, "5" * "2", +"3", -"x");
console.log([] + [], [] + {}, [1, 2] + [3], String([1, [2, 3]]));
console.log("10" < "9", 10 < 9, "10" < 9);
console.log(Number(""), Number(" 12 "), Number("12px"), parseInt("12px"), parseInt("0x1F"), parseFloat("3.5kg"));
console.log(String(null), String(undefined), `${null}`, null + 1, undefined + 1);
```

**Output:**

```text
51 4 10 3 NaN
 [object Object] 1,23 1,2,3
true false false
0 12 NaN 12 31 3.5
null undefined null 1 NaN
```

**Java equivalent:**

```java
System.out.println("5" + 1); // 51: the one coercion Java also does
System.out.println(Integer.parseInt("5") - 1); // 4: Java makes you convert explicitly
try { Integer.parseInt("12px"); } catch (NumberFormatException e) { System.out.println("NumberFormatException"); } // stricter than parseInt
```

## 8. Objects and arrays: literals, spread, destructuring
> **In one line:** objects are dynamic string-keyed maps with literal syntax; spread copies shallowly; destructuring pulls fields out by name or position.
>
> **Picture:** a filing cabinet you can add drawers to at any time.

`{ ...order, status: "PAID" }` creates a new object with one field changed, the JavaScript version of a record's `withStatus`. Spread copies one level only; nested objects are shared. `structuredClone` makes a deep copy.

**JavaScript:**

```js
const order = { id: 7, status: "NEW", items: [{ sku: "pen", qty: 2 }] };
const paid = { ...order, status: "PAID" };
console.log(order.status, paid.status, paid.items === order.items);
const deep = structuredClone(order);
deep.items[0].qty = 99;
console.log(order.items[0].qty, deep.items[0].qty);
const { id, status: state, missing = "default" } = order;
console.log(id, state, missing);
const [first, , third = "none", ...rest] = [1, 2, undefined, 4, 5];
console.log(first, third, rest);
console.log(Object.keys(order), Object.entries({ a: 1, b: 2 }));
```

**Output:**

```text
NEW PAID true
2 99
7 NEW default
1 none [ 4, 5 ]
[ 'id', 'status', 'items' ] [ [ 'a', 1 ], [ 'b', 2 ] ]
```

**Java equivalent:**

```java
record Order(int id, String status, List<String> items) { Order withStatus(String s) { return new Order(id, s, items); } } // records are immutable; "with" methods copy
Order o = new Order(7, "NEW", List.of("pen")); Order paid = o.withStatus("PAID"); // a new object, one field changed
System.out.println(o.status() + " " + paid.status() + " " + (o.items() == paid.items())); // NEW PAID true: also a shallow copy
```

## 9. Array methods: the stream API without .stream()
> **In one line:** map, filter, reduce, find, some, every, flatMap and includes work directly on arrays; sort sorts in place and compares as strings unless you pass a comparator.
>
> **Picture:** a kitchen production line: wash (filter), chop (map), cook into one dish (reduce).

Unlike streams, array methods are eager and return new arrays each time. `sort` and `reverse` mutate the original; `toSorted` and `toReversed` return copies. Default sort compares string forms, so `[10, 9, 1].sort()` gives `[1, 10, 9]`.

**JavaScript:**

```js
const orders = [{ id: 1, total: 120, paid: true }, { id: 2, total: 45, paid: false }, { id: 3, total: 300, paid: true }];
const paidTotals = orders.filter((o) => o.paid).map((o) => o.total);
console.log(paidTotals, paidTotals.reduce((s, x) => s + x, 0));
console.log(orders.find((o) => o.total > 100).id, orders.some((o) => !o.paid), orders.every((o) => o.total > 0));
console.log([[1, 2], [3]].flatMap((x) => x), [1, 2, 3].includes(2), [1, 2, 3].indexOf(5));
const nums = [10, 9, 1];
console.log(nums.toSorted(), nums.toSorted((a, b) => a - b), nums);
nums.sort((a, b) => b - a);
console.log(nums, "<- sort changed the original array");
console.log(Object.groupBy(orders, (o) => (o.paid ? "paid" : "unpaid")).paid.length);
```

**Output:**

```text
[ 120, 300 ] 420
1 true true
[ 1, 2, 3 ] true -1
[ 1, 10, 9 ] [ 1, 9, 10 ] [ 10, 9, 1 ]
[ 10, 9, 1 ] <- sort changed the original array
2
```

**Java equivalent:**

```java
record O(int id, int total, boolean paid) {} // the same data
List<O> orders = List.of(new O(1, 120, true), new O(2, 45, false), new O(3, 300, true)); // input
System.out.println(orders.stream().filter(O::paid).mapToInt(O::total).sum()); // 420
System.out.println(orders.stream().collect(Collectors.groupingBy(O::paid)).get(true).size()); // 2: like Object.groupBy
```

## 10. Functions: declarations, arrows, defaults and rest
> **In one line:** functions are values: declare them with function or as arrow functions, pass them around, give parameters defaults, and collect extra arguments with ...rest.
>
> **Picture:** tools you can lend, borrow and hand to someone else to use later.

JavaScript has no overloading: one function handles optional arguments with defaults. Missing arguments are `undefined` (no compile error), extra ones are ignored. Arrow functions are shorter and do not have their own `this` (section 12).

**JavaScript:**

```js
function greet(name, greeting = "Hello") { return `${greeting}, ${name}`; }
const shout = (s) => s.toUpperCase() + "!";
const sum = (...xs) => xs.reduce((a, b) => a + b, 0);
console.log(greet("Ravi"), greet("Ravi", "Hi"), greet());
console.log(shout(greet("Meena")), sum(), sum(1, 2, 3), sum(...[4, 5]));
const compose = (...fns) => (x) => fns.reduceRight((v, f) => f(v), x);
console.log(compose(shout, greet)("Ola"));
console.log(greet.length, sum.length, typeof greet);
```

**Output:**

```text
Hello, Ravi Hi, Ravi Hello, undefined
HELLO, MEENA! 0 6 9
HELLO, OLA!
1 0 function
```

**Java equivalent:**

```java
static String greet(String name) { return greet(name, "Hello"); } // Java overloads instead of default values
static String greet(String name, String greeting) { return greeting + ", " + name; } // the full version
static int sum(int... xs) { return Arrays.stream(xs).sum(); } // varargs, like ...rest
```

## 11. Scope and closures
> **In one line:** a function remembers the variables of the scope where it was created, even after that scope ended; this is how private state and callbacks work.
>
> **Picture:** a backpack each function carries, packed with the variables that were around when it was made.

A closure is like a Java lambda capturing variables, except JavaScript closures can capture and change `let` variables (Java requires effectively final). The famous bug: `var` in a loop is one shared variable, so every callback sees the final value; `let` creates a fresh binding per iteration.

**JavaScript:**

```js
function makeCounter() {
  let count = 0;
  return { next: () => ++count, peek: () => count };
}
const c1 = makeCounter(), c2 = makeCounter();
c1.next(); c1.next(); c2.next();
console.log(c1.peek(), c2.peek(), c1.count);
const withVar = [], withLet = [];
for (var i = 0; i < 3; i++) withVar.push(() => i);
for (let j = 0; j < 3; j++) withLet.push(() => j);
console.log(withVar.map((f) => f()), withLet.map((f) => f()));
```

**Output:**

```text
2 1 undefined
[ 3, 3, 3 ] [ 0, 1, 2 ]
```

**Java equivalent:**

```java
static Supplier<Integer> makeCounter() { // Java lambdas cannot reassign captured locals
    AtomicInteger count = new AtomicInteger(); // so the state lives in a mutable holder
    return count::incrementAndGet; // the closure keeps the holder alive
} // end makeCounter
```

## 12. this: decided by the call, not the definition
> **In one line:** in a normal function, this is the object before the dot at call time; pull the method out and this is lost; arrow functions use the surrounding this; bind fixes it.
>
> **Picture:** the word "here": its meaning depends on where the speaker stands when saying it.

In Java, `this` always means the instance the method belongs to. In JavaScript, `obj.method()` sets `this` to `obj`, but `const f = obj.method; f()` calls it with `this` undefined (in strict mode and in classes). Passing `obj.method` as a callback (to `setTimeout`, an event listener or `map`) loses `this` the same way.

**JavaScript:**

```js
class Cart {
  constructor() { this.items = []; }
  add(item) { this.items.push(item); return this.items.length; }
  addLater = (item) => this.items.push(item);
}
const cart = new Cart();
console.log(cart.add("pen"));
const detached = cart.add;
try { detached("ink"); } catch (e) { console.log(e.name + ":", e.message); }
const bound = cart.add.bind(cart);
console.log(bound("ink"), ["a", "b"].map(cart.addLater), cart.items);
const plain = { name: "plain", hello() { return this?.name; }, arrow: () => typeof this };
console.log(plain.hello(), (0, plain.hello)(), plain.arrow());
```

**Output:**

```text
1
TypeError: Cannot read properties of undefined (reading 'items')
2 [ 3, 4 ] [ 'pen', 'ink', 'a', 'b' ]
plain undefined object
```

**Java equivalent:**

```java
class Cart { final List<String> items = new ArrayList<>(); int add(String item) { items.add(item); return items.size(); } } // this is always the instance
Cart cart = new Cart(); // one cart
java.util.function.ToIntFunction<String> detached = cart::add; // a method reference binds the receiver, like bind
System.out.println(detached.applyAsInt("pen") + " " + cart.items); // 1 [pen]
```

## 13. Classes: familiar syntax over prototypes
> **In one line:** class, constructor, extends, super, static and #private fields look like Java; underneath, methods live on a prototype object shared by instances.
>
> **Picture:** a rubber stamp: every copy points back to the same stamp design.

Fields are declared without types and can be added at any time. `#balance` is truly private (a syntax error outside the class). There are no interfaces or abstract classes in plain JavaScript; TypeScript adds interfaces (Day 6). `instanceof` checks the prototype chain.

**JavaScript:**

```js
class Account {
  #balance = 0;
  static count = 0;
  constructor(owner) { this.owner = owner; Account.count++; }
  deposit(amount) { if (amount <= 0) throw new RangeError("amount must be positive"); this.#balance += amount; return this; }
  get balance() { return this.#balance; }
  toString() { return `${this.owner}: ${this.#balance}`; }
}
class Savings extends Account {
  constructor(owner, rate) { super(owner); this.rate = rate; }
  toString() { return super.toString() + ` at ${this.rate}%`; }
}
const s = new Savings("Asha", 4).deposit(100).deposit(50);
console.log(String(s), s.balance, Account.count, s instanceof Account);
console.log(Object.getPrototypeOf(s) === Savings.prototype, typeof Savings, s.hasOwnProperty("deposit"));
try { new Account("x").deposit(-1); } catch (e) { console.log(e.name, e.message); }
```

**Output:**

```text
Asha: 150 at 4% 150 1 true
true function false
RangeError amount must be positive
```

**Java equivalent:**

```java
class Account { private int balance; final String owner; Account(String owner) { this.owner = owner; } // the Java original
    Account deposit(int amount) { if (amount <= 0) throw new IllegalArgumentException("amount must be positive"); balance += amount; return this; } // fluent
    int balance() { return balance; } } // getter
```

## 14. Map and Set instead of objects as dictionaries
> **In one line:** Map keeps insertion order, accepts any key type and has a size; Set holds unique values; both compare keys by identity for objects (no equals/hashCode).
>
> **Picture:** a proper address book instead of sticky notes on the fridge.

Plain objects as maps have traps: keys become strings, `"__proto__"` and `"constructor"` are special, and integer-like keys are reordered. In Java, `HashMap` uses `equals` and `hashCode`; JavaScript `Map` uses identity for objects, so two equal-looking objects are two keys. Use a string key (such as an id) when you mean value equality.

**JavaScript:**

```js
const m = new Map([[1, "one"], ["1", "string one"]]);
m.set({ id: 1 }, "a").set({ id: 1 }, "b");
console.log(m.size, m.get(1), m.get("1"), m.get({ id: 1 }));
const obj = {}; obj[1] = "x"; obj["1"] = "y";
console.log(Object.keys(obj), { b: 1, 2: 1, a: 1, 1: 1 });
const seen = new Set(["pen", "ink", "pen"]);
console.log(seen.size, [...seen], seen.has("ink"), new Set([NaN, NaN, 0, -0]).size);
```

**Output:**

```text
4 one string one undefined
[ '1' ] { '1': 1, '2': 1, b: 1, a: 1 }
2 [ 'pen', 'ink' ] true 2
```

**Java equivalent:**

```java
record Key(int id) {} // records have value equals and hashCode
Map<Object, String> m = new HashMap<>(); m.put(new Key(1), "a"); m.put(new Key(1), "b"); // the second put replaces the first
System.out.println(m.size() + " " + m.get(new Key(1))); // 1 b: Java uses equals, JavaScript Map uses identity
```

## 15. Errors: throw anything, catch everything
> **In one line:** there are no checked exceptions; you can throw any value (always throw Error objects), and catch has no type filter, so check with instanceof.
>
> **Picture:** one big net instead of a set of labelled nets.

Write `class NotFoundError extends Error` for your own errors. A `catch` receives everything, so re-throw what you do not handle. `finally` works as in Java. Errors carry `name`, `message`, `stack` and, since ES2022, a `cause`.

**JavaScript:**

```js
class NotFoundError extends Error {
  constructor(what, options) { super(`${what} not found`, options); this.name = "NotFoundError"; }
}
function load(id) {
  try { if (id > 10) throw new RangeError("id too big"); throw new NotFoundError(`order ${id}`); }
  catch (e) {
    if (e instanceof NotFoundError) return `handled: ${e.message}`;
    throw new Error("load failed", { cause: e });
  } finally { console.log("finally for", id); }
}
console.log(load(3));
try { load(42); } catch (e) { console.log(e.message, "| cause:", e.cause.name, e.cause.message); }
try { throw "a plain string"; } catch (e) { console.log(typeof e, e instanceof Error); }
```

**Output:**

```text
finally for 3
handled: order 3 not found
finally for 42
load failed | cause: RangeError id too big
string false
```

**Java equivalent:**

```java
static class NotFoundException extends RuntimeException { NotFoundException(String what) { super(what + " not found"); } } // unchecked, like every JavaScript error
static String load(int id) { try { throw new NotFoundException("order " + id); } catch (NotFoundException e) { return "handled: " + e.getMessage(); } } // typed catch
```

## 16. Modules: import and export
> **In one line:** ES modules (import/export) are the standard in browsers, bundlers and modern Node; CommonJS (require/module.exports) is the older Node style you will still read.
>
> **Picture:** Java packages and imports, with the file as the unit.

```js
// snippet: two files, not run as one block
// prices.js
export const TAX = 0.18;
export function withTax(amount) { return amount * (1 + TAX); }
export default function format(n) { return n.toFixed(2); }
// app.js
import format, { withTax, TAX as rate } from "./prices.js";
console.log(format(withTax(100)), rate);
// older CommonJS style
const { readFileSync } = require("node:fs");
```

**Java equivalent:**

```java
// not run: two Java files shown for comparison
package shop.prices; // the module boundary is the package
public final class Prices { public static final double TAX = 0.18; public static double withTax(double a) { return a * (1 + TAX); } } // exported members are public
```


## 17. Java habits that bite in JavaScript
> **In one line:** twelve reflexes to retrain.
>
> **Picture:** a phrasebook of false friends: words that look the same and mean something else.

| Java habit | JavaScript reality | Do this instead |
|---|---|---|
| == compares primitives | == converts types first | always === |
| int division | 7 / 2 is 3.5 | Math.trunc or Math.floor |
| long ids | numbers above 2^53 lose digits | send ids as strings; bigint for maths |
| null is the only nothing | undefined and null both exist | x == null or ?? for both |
| if (x != null) | if (x) also rejects 0 and "" | compare explicitly or use ?? |
| this is the instance | this depends on the call site | arrow functions, bind, class field arrows |
| lambdas capture final variables | closures capture live variables | let in loops; never var |
| Collections.sort is numeric | default sort compares strings | pass (a, b) => a - b |
| equals and hashCode in maps | Map uses identity for objects | key by id string |
| checked exceptions | nothing forces handling | catch at boundaries; check instanceof |
| copy constructors | spread is shallow | structuredClone for deep copies |
| overloading | last definition wins | default parameters or an options object |

## 18. Scenarios: what would you do?
> **In one line:** twelve bugs reported by real users and their causes.
>
> **Picture:** a bug-triage meeting.

| # | Report | Cause | Fix |
|---|---|---|---|
| 1 | Cart total shows 105 for 10 + 5 | string concatenation from inputs | Number(value) at the edge |
| 2 | Order 1234567890123456789 opens a different order | id lost precision | ids as strings in JSON |
| 3 | Quantity 0 shows as 1 | an OR default: qty, else 1 | qty ?? 1 |
| 4 | Sorting prices puts 100 before 20 | default string sort | numeric comparator |
| 5 | Button click says "cannot read properties of undefined" | method passed as callback lost this | arrow function or bind |
| 6 | All three buttons alert "3" | var in a loop | let |
| 7 | Editing a copy changes the original | shallow spread copy | structuredClone or copy nested parts |
| 8 | A set of objects has duplicates | identity comparison | Map keyed by id |
| 9 | 0.1 + 0.2 shows 0.30000000000000004 | binary doubles | integer paise or cents; toFixed for display |
| 10 | if (user.role == "admin") passes for ["admin"] | array converted to string | === and type checks |
| 11 | Errors vanish silently | empty catch | log, re-throw or show an error |
| 12 | parseInt("08") style surprises | parseInt with odd input | Number() plus Number.isNaN check |

## 19. Interview questions on today
> **In one line:** the questions every JavaScript interview starts with.
>
> **Picture:** the warm-up set in a JavaScript round.

**Q1. == versus ===?**

<details><summary>Answer</summary>

=== compares type and value without conversion; == converts types first; always use === (x == null is the one accepted shortcut).

</details>

**Q2. null versus undefined?**

<details><summary>Answer</summary>

undefined means a value was never assigned; null is an explicit "no value"; typeof null is "object" for historical reasons.

</details>

**Q3. What is a closure?**

<details><summary>Answer</summary>

A function together with the variables of the scope where it was created, which it keeps access to after that scope ends.

</details>

**Q4. let, const, var?**

<details><summary>Answer</summary>

let and const are block-scoped (const cannot be reassigned); var is function-scoped and hoisted; avoid var.

</details>

**Q5. How is this determined?**

<details><summary>Answer</summary>

By the call: obj.f() sets this to obj, a plain call leaves it undefined in strict mode, new sets a new object, bind fixes it, and arrow functions use the outer this.

</details>

**Q6. Why is 0.1 + 0.2 not 0.3?**

<details><summary>Answer</summary>

Numbers are binary IEEE 754 doubles, which cannot represent 0.1 exactly; Java doubles behave the same.

</details>

**Q7. What is hoisting?**

<details><summary>Answer</summary>

Declarations are processed before code runs: function declarations are fully available, var is undefined until assigned, and let and const are in the temporal dead zone.

</details>

**Q8. How do you deep-copy an object?**

<details><summary>Answer</summary>

structuredClone (or a library); spread and Object.assign copy one level only.

</details>

## 20. What to practise next
> **In one line:** solve the Day 4 set, then asynchronous JavaScript.
>
> **Picture:** the grammar is done; next, telling time.

Practice set: [Day 4 practice problems](day-04-practice-problems.md). Previous: [Day 3](day-03-css-layout.md). Next: [Day 5: async JavaScript](day-05-async-javascript.md). Track index: [INDEX](INDEX.md).
