# Day 47: Optional, Immutability and Records (saying "maybe", objects that never change, and data classes in one line)

## 1. Simple explanation
> **In one line:** `Optional` makes "there might be no value" visible in a method's return type, immutable objects can't change after they are built, and records are one-line classes for plain data that are immutable by default.
>
> **Picture:** three habits of a careful librarian. **Optional** is a box that is either holding a book or clearly labelled "empty", so nobody reaches into an empty box. **Immutability** is a printed book: once printed it never changes, so a thousand readers can share it safely. A **record** is the library card: a fixed set of fields (title, author, year) with no surprises.

All three fight the same enemies: `NullPointerException`, objects changed behind your back, and pages of boilerplate.

```java
Optional<User> u = repo.findByEmail("a@b.com");          // the TYPE says: there may be no user
String name = u.map(User::name).orElse("guest");          // you are forced to decide what "no user" means

record Point(int x, int y) {}                             // a full immutable class: constructor, getters, equals, hashCode, toString
Point p = new Point(1, 2);                                // p.x() is 1, and nothing can ever change it
List<String> tags = List.of("java", "dsa");               // an unmodifiable list: add() throws
```

| Idea | What it is | Example |
|---|---|---|
| **Optional** | A container holding one value or nothing, used as a **return type** | `Optional<User> findById(long id)` |
| **Immutable object** | All its state is fixed at construction | `String`, `Integer`, `LocalDate`, `BigDecimal`, records with immutable components |
| **Unmodifiable collection** | A collection whose methods refuse changes | `List.of(...)`, `List.copyOf(...)`, `Map.of(...)` |
| **Record** (Java 16) | A transparent, immutable carrier of data | `record Money(String currency, long cents) {}` |

Where you meet them at work: repository methods returning `Optional` (Spring Data's `findById`), DTOs and API responses as records, configuration values, map keys, value objects like `Money` or `EmailAddress`, and everything shared between threads (Day 48), where immutability removes whole classes of bugs.

## 2. Key definitions
> **In one line:** the words used on this topic, each with a plain meaning and an example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Optional** | A box with 0 or 1 values; never null itself | `Optional.of(x)`, `Optional.empty()` |
| **Present / empty** | The box has a value / has none | `opt.isPresent()`, `opt.isEmpty()` (Java 11) |
| **Value-based class** | A class whose instances should be compared only with `equals`, never `==` or locked on | `Optional`, `Integer`, `LocalDate` |
| **Immutable** | State can't change after construction, through any path | `String` |
| **Shallowly immutable** | The fields can't be reassigned, but objects they point to may still change | a record holding an `ArrayList` |
| **Deeply immutable** | Nothing reachable from the object can change | a record of `String`s and `List.copyOf` lists |
| **Defensive copy** | Copying a mutable input/output so outsiders can't change your state | `this.items = List.copyOf(items);` |
| **Unmodifiable view** | A read-only window onto a collection that **can** still change underneath | `Collections.unmodifiableList(list)` |
| **Record component** | One of the values in a record's header | `x` and `y` in `record Point(int x, int y)` |
| **Canonical constructor** | The record's constructor taking all components in order | `new Point(1, 2)` |
| **Compact constructor** | A canonical constructor without a parameter list, used to validate or normalise | `Point { if (x < 0) throw ...; }` |
| **Accessor** | The method a record generates for a component (no `get` prefix) | `p.x()` |
| **Record pattern** (Java 21) | Taking a record apart inside `instanceof` or `switch` | `if (o instanceof Point(int x, int y))` |
| **Safe publication** | Making an object visible to other threads only once it is fully built | `final` fields guarantee it for immutable objects |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Null** | "Nothing here": a reference that points to no object | `String s = null;` |
| **NullPointerException (NPE)** | The crash you get when you use a null as if it were an object | `s.length()` when `s` is null |
| **Wrapper / box** | An object that holds another value inside it | `Optional<String>`, `Integer` |
| **Supplier** | A small function with no input that makes a value when asked | `() -> loadDefault()` |
| **Lazy** | Done only when really needed | `orElseGet` builds the default only when empty |
| **Eager** | Done right away, needed or not | `orElse(build())` always calls `build()` |
| **Mutable** | Can be changed after it is made | `ArrayList`, `StringBuilder`, `Date` |
| **Reassign** | Point a variable at a different object | `x = y;` (stopped by `final`) |
| **Snapshot** | A copy frozen at one moment; later changes to the original do not show | `List.copyOf(list)` |
| **Wither** | A method that returns a copy with one field changed | `course.withTitle("Java 2")` |
| **Normalise** | Turn different spellings of the same value into one form | `" Ana@X.com "` → `"ana@x.com"` |
| **Boilerplate** | Repetitive code you have to write but that says nothing new | hand-written `equals`/`hashCode`/`toString` |
| **Bootstrap method** | A helper the JVM calls once, the first time an `invokedynamic` runs, to decide what code to link | `ObjectMethods.bootstrap` for records |
| **`invokedynamic`** | A bytecode call whose target is chosen at run time by a bootstrap method | record `equals`/`hashCode`/`toString`, lambdas (Day 45) |
| **Escape analysis** | The JIT noticing an object never leaves a method, so it can skip creating it | a short `Optional` chain inside one method |
| **Sealed interface** | An interface that lists exactly which types may implement it | `sealed interface Shape permits Circle, Square` |
| **Exhaustive switch** | A switch that covers every possible case, so no `default` is needed | a switch over all `Shape` records |
| **Guard (`when`)** | An extra yes/no test on a `case` | `case Point(var x, var y) when x == 0` |
| **Autoboxing** | Java turning an `int` into an `Integer` for you | `Integer a = 127;` calls `Integer.valueOf(127)` |
| **Integer cache** | Ready-made `Integer` boxes for −128..127, reused every time | `Integer.valueOf(5) == Integer.valueOf(5)` is true |
| **DTO** | "Data transfer object": a plain bag of values passed between layers | `record UserDto(String name, String email)` |
| **Entity (JPA)** | A class mapped to a database table and managed by a framework | `@Entity class User` |

## 3. Optional: create, read, transform
> **In one line:** create with `of`/`ofNullable`/`empty`, transform with `map`/`flatMap`/`filter` (which skip themselves on an empty box), and leave the box with `orElse`/`orElseGet`/`orElseThrow`/`ifPresent`.
>
> **Picture:** a parcel moving through a sorting office. Every station (`map`, `filter`) works only if there is something in the parcel; an empty parcel slides straight to the end, where the last clerk decides what to hand out instead (`orElse`).

```java
Optional<String> a = Optional.of("java");                    // must not be null: Optional.of(null) throws NPE at once
Optional<String> b = Optional.ofNullable(map.get("key"));    // null becomes empty: the bridge from old null-returning APIs
Optional<String> c = Optional.empty();                       // explicitly nothing

int len = a.map(String::length).orElse(0);                   // transform if present, else a default: 4
String up = b.filter(s -> !s.isBlank())                      // keep only non-blank values
             .map(String::toUpperCase)                       // transform
             .orElseGet(() -> loadDefault());                // the supplier runs only if empty (lazy)
String must = a.orElseThrow(() -> new NotFoundException("no key")); // empty -> your exception
a.ifPresent(System.out::println);                            // run only if present
a.ifPresentOrElse(System.out::println, () -> log("missing")); // Java 9: both branches
Optional<String> d = c.or(() -> Optional.of("fallback"));    // Java 9: another Optional as the fallback
Stream<String> s = a.stream();                               // Java 9: 0 or 1 elements, handy with flatMap
```

`map` vs `flatMap`: use `flatMap` when the function **already returns an Optional**, otherwise you get `Optional<Optional<T>>`.
```java
Optional<User> user = findUser(id);                          // maybe a user
Optional<Address> addr = user.flatMap(User::address);        // address() returns Optional<Address>: flatMap flattens
Optional<String> city = addr.map(Address::city);             // city() returns a plain String: map wraps it
```

**Dry run: `opt.map(String::trim).filter(s -> !s.isEmpty()).map(String::length).orElse(-1)` for three inputs**

| Step | `Optional.of("  hi ")` | `Optional.of("   ")` | `Optional.empty()` |
|---|---|---|---|
| `map(String::trim)` | Optional["hi"] | Optional[""] | empty (map skipped) |
| `filter(!isEmpty)` | Optional["hi"] (kept) | **empty** (rejected) | empty (skipped) |
| `map(String::length)` | Optional[2] | empty (skipped) | empty (skipped) |
| `orElse(-1)` | **2** | **-1** | **-1** |

**Corners (checked on JDK 21):**
- `Optional.of(null)` throws `NullPointerException`; use `ofNullable` when the value may be null.
- `get()` and `orElseThrow()` on an empty Optional throw `NoSuchElementException: No value present`. Prefer `orElseThrow()` (Java 10): the name admits it can throw.
- If the function in `map` returns null, the result is **empty**, not an Optional holding null: `Optional.of("a").map(s -> null)` prints `Optional.empty`.
- `orElse(x)` evaluates `x` **always**, even when a value is present (Day 45, practice problem 7). Use `orElseGet` when the default is expensive or has side effects.
- Two Optionals are `equals` when both are empty or both hold equal values.
- An `Optional` variable can itself be null, and then `opt.isPresent()` throws NPE. **Never return null from a method declared to return Optional.**

## 4. Optional: good uses and bad uses
> **In one line:** use `Optional` as the **return type** of a method that may have no result; don't use it for fields, parameters, collections or as a replacement for every null.
>
> **Picture:** a "maybe" sticker on a parcel's label. It's useful on the outgoing parcel (the return value), but you wouldn't stick it on every shelf (fields) or demand customers bring one (parameters).

| Use | Good? | Why | Instead |
|---|---|---|---|
| Return type of `findX(...)` | **yes** | the caller can't forget the "not found" case | |
| Field (`private Optional<String> nickname`) | no | not `Serializable`, extra object per field, frameworks don't expect it | a nullable field + an accessor returning `Optional.ofNullable(nickname)` |
| Method parameter (`void send(Optional<String> cc)`) | no | callers can still pass null, and it's clumsy to call | an overload `send()` / `send(String cc)`, or a nullable parameter |
| `Optional<List<T>>` | no | two kinds of "nothing" (empty Optional, empty list) | return an empty list |
| Elements of a collection (`List<Optional<T>>`) | no | noise | filter the missing ones out |
| `Optional<Integer>` in hot numeric code | meh | boxing | `OptionalInt`, `OptionalLong`, `OptionalDouble` |
| `if (opt.isPresent()) { x = opt.get(); }` | no | just a null check with extra steps | `map`/`orElse`/`ifPresent` |
| Map key or a value you lock on | no | value-based class: identity isn't meaningful | the value itself |

Brian Goetz (Java's language architect) has said the intention was "a limited mechanism for library method return types where there needed to be a clear way to represent 'no result'". That sentence is a good interview answer.

## 5. Immutability: what, why and how
> **In one line:** an immutable object's state is fixed when it is built, so it can be shared freely between methods and threads, used safely as a map key, and reasoned about without asking "who else changed it?".
>
> **Picture:** a printed book vs a whiteboard. Many people can read a printed book at once without coordinating; a shared whiteboard needs rules about who may write, and a careless reader can wipe it.

**Why it matters (the interview list):**
1. **Thread safety for free:** no writes after construction means no data races and no locks (Day 48).
2. **Safe hash keys:** an immutable key's `hashCode` never changes, so it can't get lost in a `HashMap` (Day 44's lost-key dry run).
3. **Caching and sharing:** `String` literals are pooled, `Integer.valueOf(-128..127)` is cached; one instance can serve everyone.
4. **No defensive copies needed when passing them around**, and no "temporal coupling" bugs (calling setters in the wrong order).
5. **Failure atomicity:** an operation either produces a new object or fails; the old one is never left half-changed.

The cost: a new object for every change (`s = s + "x"` creates a new String). Usually cheap; in hot loops use a mutable builder (`StringBuilder`) locally and freeze the result.

**The rules for an immutable class** (rules 1 to 4 follow *Effective Java*, Item 17 "Minimize mutability"; rule 5 matters for threads):
1. No setters, or any other method that changes state.
2. Make the class `final` (or the constructor private with factories), so a subclass can't add mutable behaviour.
3. Make all fields `private final`.
4. Make **defensive copies** of mutable inputs in the constructor and of mutable outputs in getters (or store unmodifiable copies).
5. Don't let `this` escape during construction (don't register it with listeners inside the constructor).

```java
public final class Course {                                     // rule 2: final
    private final String title;                                 // rule 3: private final
    private final List<String> students;                        // a mutable type, so rule 4 applies

    public Course(String title, List<String> students) {  // the constructor starts
        this.title = Objects.requireNonNull(title);             // validate at the door
        this.students = List.copyOf(students);                  // rule 4: copy IN (also rejects null elements)
    }
    public String title() { return title; }                     // Strings are immutable: safe to return
    public List<String> students() { return students; }         // already unmodifiable: safe to return
    public Course withTitle(String newTitle) {                  // "change" = return a NEW object ("wither")
        return new Course(newTitle, students);                  // the original stays exactly as it was
    }
}
```

**`final` is not immutable.** `final List<String> list = new ArrayList<>();` stops you from **reassigning** `list`, but `list.add("x")` works fine. `final` protects the variable (the arrow); immutability protects the object (the thing it points to).

**Dry run: how a "final" class still leaks mutable state without a defensive copy**

| Step | Code | Caller's list `m` | Object's internal list | Problem? |
|---|---|---|---|---|
| 1 | `m = new ArrayList<>(List.of("a"))` | [a] | – | |
| 2 | `t = new Team("t", m)` (no copy) | [a] | **the same list** as `m` | shared! |
| 3 | `m.add("b")` | [a, b] | [a, b] | changed from outside |
| 4 | `t.members().add("c")` | [a, b, c] | [a, b, c] | changed through the getter |
| 4' | with `List.copyOf` in the constructor instead | [a, b, c] | [a]: copied at step 2, never changes | `add` throws `UnsupportedOperationException` |

(The section 8 program runs exactly these steps with records.)

## 6. Unmodifiable views vs unmodifiable copies
> **In one line:** `Collections.unmodifiableList(list)` is a read-only **window** that still shows later changes to `list`; `List.copyOf(list)` and `List.of(...)` are frozen **snapshots**.
>
> **Picture:** a shop window vs a photograph. You can't touch the goods through the window, but the shopkeeper can still rearrange them behind it. A photograph never changes.

| | `Collections.unmodifiableList(l)` | `List.copyOf(l)` / `List.of(...)` | `stream.toList()` |
|---|---|---|---|
| Can you call `add`? | no (`UnsupportedOperationException`) | no | no |
| Sees later changes to `l`? | **yes** (it's a view) | no (a copy) | no |
| null elements | allowed | **NPE** | allowed |
| Cost | O(1), wraps | O(n) copy (but `copyOf` of an already unmodifiable `List.of` list returns **the same object**) | O(n) |
| Use for | returning internal state cheaply when you control all writes | constructors, value objects, constants | results of a pipeline |

**Dry run: view vs copy**

| Step | `base` | `view = unmodifiableList(base)` | `copy = List.copyOf(base)` |
|---|---|---|---|
| start | [x] | [x] | [x] |
| `base.add("y")` | [x, y] | **[x, y]** (sees it) | [x] (doesn't) |
| `view.add("z")` | – | throws | – |

Checked on JDK 21 by the section 8 program. Also: `Map.of` and `Set.of` reject duplicate keys/elements with `IllegalArgumentException`, and their iteration order is deliberately randomised between JVM runs.

## 7. Records: data classes in one line
> **In one line:** `record Point(int x, int y) {}` declares a final class with private final fields, a canonical constructor, accessors `x()` and `y()`, and value-based `equals`, `hashCode` and `toString`, all generated by the compiler.
>
> **Picture:** a pre-printed form. You name the boxes (the components) once; the printer adds the "fill in" rules, the photocopy-comparison rule (`equals`) and the summary line (`toString`) for free, and nobody can add a box later.

```java
record Point(int x, int y) {}                                   // the whole class

Point p = new Point(1, 2);                                      // canonical constructor
p.x();                                                          // 1: accessor, no "get" prefix
p.equals(new Point(1, 2));                                      // true: compares components, not identity
p.toString();                                                   // "Point[x=1, y=2]"
```

**What you may and may not put in a record:**
```java
record Range(int lo, int hi) implements Comparable<Range> {     // may implement interfaces (never extend: it already extends Record)
    static final Range EMPTY = new Range(0, 0);                 // static fields: allowed
    Range {                                                     // compact constructor: no parameter list
        if (lo > hi) throw new IllegalArgumentException(lo + " > " + hi); // validate
    }                                                           // the fields are assigned automatically AFTER this body
    Range(int single) { this(single, single); }                 // other constructors must delegate to the canonical one
    int length() { return hi - lo; }                            // instance methods: allowed
    static Range of(int a, int b) { return new Range(Math.min(a, b), Math.max(a, b)); } // static factories: allowed
    public int compareTo(Range o) { return Integer.compare(lo, o.lo); } // interface methods
    // int cached;                                              // instance fields: NOT allowed ("field declaration must be static")
    // void setLo(int v) { this.lo = v; }                       // NOT allowed ("cannot assign a value to final variable lo")
}
```

**Compact constructors can also normalise:** assign to the **parameter**, and the compiler copies it into the field at the end.
```java
record Email(String value) {  // a record with one component
    Email {  // compact constructor: no parameter list
        value = value.trim().toLowerCase();                     // reassigns the parameter, not the field
        if (!value.contains("@")) throw new IllegalArgumentException("bad email: " + value); // then validate
    }                                                           // here javac adds: this.value = value;
}
```

**Dry run: what runs for `new Email("  Ana@X.com ")`**

| Step | `value` (parameter) | `this.value` (field) |
|---|---|---|
| enter the compact constructor | "  Ana@X.com " | not set yet |
| `value = value.trim().toLowerCase()` | "ana@x.com" | not set yet |
| the `contains("@")` check | "ana@x.com" passes | not set yet |
| the implicit `this.value = value;` at the end | "ana@x.com" | **"ana@x.com"** |

**Records are only shallowly immutable.** `record Team(String name, List<String> members)` keeps whatever list you pass, so the caller (or anyone calling `members().add(...)`) can still change it: the dry run in section 5. Fix it in the compact constructor: `Team { members = List.copyOf(members); }`.

**The array trap:** `record Arr(int[] a)` gets `equals` that compares the array **references**, and `toString` prints `Arr[a=[I@49097b5d]`. Two records holding equal arrays are not equal. Override `equals`, `hashCode` and `toString` with `Arrays.equals`/`Arrays.hashCode`/`Arrays.toString`, or use a `List<Integer>`.

**Record patterns (Java 21)** take a record apart in one step:
```java
Object o = new Point(1, 2);                                     // some object
if (o instanceof Point(int x, int y) && x < y)                  // type test + deconstruction + condition
    System.out.println(x + "," + y);                            // x and y are ready to use: prints 1,2
String where = switch (o) {                                     // pattern matching for switch
    case Point(var x, var y) when x == 0 -> "on the y axis";    // a guard with "when"
    case Point(var x, var y) -> "at " + x + "," + y;            // any other point
    default -> "not a point";                                   // everything else
};
```

**When to use a record:** DTOs and API payloads, value objects (`Money`, `Range`, `Email`), map keys and set elements (correct `equals`/`hashCode` for free), returning several values from a method, local records for intermediate results in a stream pipeline, and sealed hierarchies of data (`sealed interface Shape permits Circle, Square`).
**When not to:** JPA/Hibernate entities (they need a no-argument constructor, mutable fields and proxies), classes that need inheritance, and classes whose state must change.

## 8. How it works inside: what javac generates for a record, Optional's one field, and final-field safety
> **In one line:** a record compiles to a `final` class extending `java.lang.Record` with `private final` fields and a `Record` attribute listing its components; its `toString`, `hashCode` and `equals` are a single `invokedynamic` each, linked at run time by `ObjectMethods.bootstrap`.
>
> **Picture:** the pre-printed form is ordinary paper underneath: the printer (javac) just adds the standard boxes and rules, and a stamp (the `Record` attribute) saying "this is a form", so tools like reflection and serialization can read it.

`javap -p P.class` for `public record P(int x, int y) {}` (JDK 21, run on 4 Dec 2026):
```
public final class P extends java.lang.Record {
  private final int x;
  private final int y;
  public P(int, int);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int x();
  public int y();
}
```
And inside `toString`, `hashCode` and `equals` (`javap -c -v`):
```
1: invokedynamic #16,  0             // InvokeDynamic #0:toString:(LP;)Ljava/lang/String;
1: invokedynamic #20,  0             // InvokeDynamic #0:hashCode:(LP;)I
2: invokedynamic #24,  0             // InvokeDynamic #0:equals:(LP;Ljava/lang/Object;)Z
BootstrapMethods:
  0: #43 REF_invokeStatic java/lang/runtime/ObjectMethods.bootstrap:(...)
```

What this tells you:
- **`final class … extends java.lang.Record`:** that's why a record can't extend anything and can't be extended.
- **`private final` fields:** components can't be reassigned (shallow immutability).
- **One `invokedynamic` per method:** instead of generating bytecode for comparing each field, javac asks `ObjectMethods.bootstrap` at first call to build a method handle that compares/hashes/prints the components. This keeps class files small, and the JDK can improve the implementation without recompiling your code. The exact hash formula is **not specified**: never persist record hash codes.
- **The `Record` attribute** lists the components; reflection exposes it as `Class.isRecord()` and `getRecordComponents()`. Serialization of a record always goes through the canonical constructor, so its validation also runs on deserialised data (unlike normal classes).
- **`Optional`** is just a final class with one field, `private final T value` (null means empty), and a shared `EMPTY` instance. Each `Optional.of(x)` allocates a small object; the JIT's escape analysis often removes it in hot code, but that's why it isn't meant for fields or huge collections.
- **Final-field safety (JLS 17.5):** if an object's fields are `final` and `this` didn't escape during construction, every thread that sees a reference to the object sees the fully initialised field values, even without `volatile` or locks. That is the memory-model reason immutable objects are thread-safe (Day 48).

The runnable program below checks all of this, plus the traps from sections 3 to 7.

```java
import java.util.*;                                                     // List, Arrays, Collections, Optional
import java.lang.reflect.*;                                             // Modifier

public class RecordsInside {  // shows what records and Optional really do
    record Point(int x, int y) {                                        // a record with validation
        Point { if (x < 0) throw new IllegalArgumentException("x < 0: " + x); } // compact constructor
    }
    record Team(String name, List<String> members) {}                   // shallowly immutable
    record SafeTeam(String name, List<String> members) {                // deeply immutable for Strings
        SafeTeam { members = List.copyOf(members); }                    // defensive copy at the door
    }
    record Arr(int[] a) {}                                              // the array trap

    public static void main(String[] args) {  // the program starts here
        // 1. What javac generated, seen through reflection
        System.out.println("1. isRecord " + Point.class.isRecord()       // a Record attribute exists
            + ", superclass " + Point.class.getSuperclass().getName()    // java.lang.Record
            + ", final " + Modifier.isFinal(Point.class.getModifiers())); // can't be extended
        System.out.println("   components " + Arrays.toString(Point.class.getRecordComponents())); // [int x, int y]
        System.out.println("   fields " + Arrays.toString(Point.class.getDeclaredFields()).replace("RecordsInside$", "")); // private final

        // 2. Generated equals, hashCode, toString; compact-constructor validation
        Point p = new Point(1, 2);                                      // canonical constructor
        System.out.println("2. " + p + " equals " + p.equals(new Point(1, 2)) // value equality
            + ", same hash " + (p.hashCode() == new Point(1, 2).hashCode())); // consistent hashCode
        try { new Point(-1, 0); }                                       // invalid
        catch (IllegalArgumentException e) { System.out.println("   rejected: " + e.getMessage()); } // validation ran

        // 3. Shallow immutability (the section 5 dry run)
        List<String> m = new ArrayList<>(List.of("a"));                 // the caller's mutable list
        Team t = new Team("t", m);                                      // no copy
        SafeTeam s = new SafeTeam("s", m);                              // copied
        m.add("b");                                                     // change from outside...
        t.members().add("c");                                           // ...and through the accessor
        System.out.println("3. Team " + t.members() + ", SafeTeam " + s.members()); // only Team changed
        try { s.members().add("x"); }                                   // the copy refuses changes
        catch (UnsupportedOperationException e) { System.out.println("   SafeTeam.add: UnsupportedOperationException"); } // as expected

        // 4. The array trap
        System.out.println("4. Arr equal arrays -> equals " + new Arr(new int[]{1}).equals(new Arr(new int[]{1}))); // false: references compared

        // 5. View vs copy (the section 6 dry run)
        List<String> base = new ArrayList<>(List.of("x"));              // a mutable list
        List<String> view = Collections.unmodifiableList(base);         // a read-only window
        List<String> copy = List.copyOf(base);                          // a frozen snapshot
        base.add("y");                                                  // change the original
        System.out.println("5. view " + view + ", copy " + copy + ", copyOf(copy) is the same object: " + (List.copyOf(copy) == copy)); // window sees it

        // 6. Optional traps (section 3)
        System.out.println("6. map to null -> " + Optional.of("a").map(x -> null)); // empty, not Optional[null]
        try { Optional.empty().orElseThrow(); }                         // empty
        catch (NoSuchElementException e) { System.out.println("   orElseThrow: " + e.getMessage()); } // "No value present"
        try { Optional.of(null); }                                      // of(null)
        catch (NullPointerException e) { System.out.println("   Optional.of(null): NullPointerException"); } // use ofNullable
        System.out.println("   Optional is Serializable: " + java.io.Serializable.class.isAssignableFrom(Optional.class)); // false: not for fields

        // 7. Record patterns (Java 21)
        Object o = p;                                                   // static type Object
        String where = switch (o) {                                     // pattern matching for switch
            case Point(var x, var y) when x == 0 -> "on the y axis";    // guarded pattern
            case Point(var x, var y) -> "at " + x + "," + y;            // record pattern
            default -> "not a point";                                   // anything else
        };
        System.out.println("7. " + where);                              // at 1,2

        // 8. Cached immutable values: why == on boxed numbers lies
        Integer a1 = 127, a2 = 127, b1 = 128, b2 = 128;                 // autoboxing uses Integer.valueOf
        System.out.println("8. 127 == 127: " + (a1 == a2) + ", 128 == 128: " + (b1 == b2) + ", equals: " + b1.equals(b2)); // cache covers -128..127
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
1. isRecord true, superclass java.lang.Record, final true
   components [int x, int y]
   fields [private final int Point.x, private final int Point.y]
2. Point[x=1, y=2] equals true, same hash true
   rejected: x < 0: -1
3. Team [a, b, c], SafeTeam [a]
   SafeTeam.add: UnsupportedOperationException
4. Arr equal arrays -> equals false
5. view [x, y], copy [x], copyOf(copy) is the same object: true
6. map to null -> Optional.empty
   orElseThrow: No value present
   Optional.of(null): NullPointerException
   Optional is Serializable: false
7. at 1,2
8. 127 == 127: true, 128 == 128: false, equals: true
```

What the output shows:
- **1:** the compiler really produced a `final` subclass of `java.lang.Record` with `private final` fields and a component list.
- **2:** value equality and a consistent hash come for free; the compact constructor's check runs on every construction.
- **3:** `Team` was changed from outside and through its accessor; `SafeTeam` kept its snapshot and refuses changes.
- **4:** arrays inside records compare by reference.
- **5:** the view shows the later `add`; the copy doesn't; copying an already unmodifiable list returns the same object (no work).
- **6:** `map` to null gives empty; `orElseThrow()` says "No value present"; `Optional` isn't `Serializable`.
- **7:** record patterns deconstruct in the `case` itself.
- **8:** boxed `Integer`s from −128 to 127 are cached immutable objects, so `==` happens to work for 127 and fails for 128. Always use `equals`.

## 9. Cost summary
> **In one line:** these tools cost a little memory and a few allocations and save hours of debugging; only in very hot loops do the allocations matter.
>
> **Picture:** buying a lock for your bike: a small fixed cost that removes a large, unpredictable one.

| What | Time | Memory | Note |
|---|---|---|---|
| `Optional.of(x)` / `map` / `filter` | O(1) each | one small object per step (often removed by escape analysis) | use `OptionalInt` etc. for primitives |
| `Optional.empty()` | O(1) | none (a shared instance) | |
| Record construction | O(number of components) + your validation | the fields only | same as a hand-written class |
| Record `equals`/`hashCode` | O(components) (+ the components' own costs) | none | first call links the `invokedynamic` once |
| `List.copyOf(list)` | O(n) (O(1) if already an unmodifiable `List.of`/`copyOf` list) | O(n) | rejects nulls |
| `Collections.unmodifiableList(list)` | O(1) | one wrapper | a view: sees later changes |
| A "wither" (`withTitle`) | O(fields) | a new object | the old one stays valid |
| Immutable `String` concatenation in a loop | O(n²) total | many temporary strings | use `StringBuilder`, then `toString()` |

## 10. Common mistakes
> **In one line:** the Optional, immutability and record bugs that show up in code reviews again and again.
>
> **Picture:** the "wet floor" signs of the codebase: each marks a spot where someone already slipped.

1. **Returning `null` from a method declared to return `Optional`.** The caller's `opt.isPresent()` throws NPE. Return `Optional.empty()`.
2. **`opt.get()` without checking**, or `if (opt.isPresent()) opt.get()`: use `orElse`, `orElseThrow`, `map`, `ifPresent`.
3. **`Optional.of(maybeNull)`**: NPE right there; use `ofNullable`.
4. **`orElse(expensiveCall())`**: the call always runs; use `orElseGet`.
5. **Optional fields, parameters and `Optional<List<T>>`**: use nullable fields with Optional getters, overloads, and empty lists.
6. **Thinking `final` makes an object immutable**: it only stops reassignment of the variable.
7. **No defensive copy** of a mutable list/array/Date passed into a constructor or returned from a getter, in classes **and** records.
8. **Using `Collections.unmodifiableList` as if it were a snapshot**: it's a view of a list that can still change.
9. **Arrays as record components**: `equals` compares references.
10. **Records for JPA entities**: entities need a no-argument constructor and mutable state.
11. **Assigning `this.x = ...` inside a compact constructor**: it doesn't compile; assign to the parameter `x = ...` instead.
12. **Comparing boxed values or Optionals with `==`**: value-based classes must be compared with `equals`.
13. **Mutable objects as `HashMap` keys** (Day 44): use immutable keys, such as records of immutable components.

## 11. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review code that uses Optional, value objects or records.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **null in, Optional out** | `ofNullable` for possibly-null values; never return a null Optional | `Optional.ofNullable(map.get(k))` |
| **Empty path** | every `Optional` chain ends in a decision for "empty" | `orElse`, `orElseThrow(() -> new NotFound(id))` |
| **Laziness** | expensive or side-effecting defaults use `orElseGet` | `orElseGet(this::loadDefault)` |
| **map vs flatMap** | `flatMap` when the function returns an Optional | `user.flatMap(User::address)` |
| **Mutable components** | lists, arrays, `Date`s copied in, and unmodifiable out | `List.copyOf`, `array.clone()` |
| **Validation** | compact constructor rejects bad states (nulls, ranges) | `Objects.requireNonNull(name)` |
| **Normalisation** | trim/lowercase/sort in the compact constructor if equality depends on it | `email = email.toLowerCase()` |
| **equals/hashCode** | arrays or mutable components break them | override with `Arrays.equals`, or use lists |
| **Views vs copies** | does the caller expect a snapshot? | `List.copyOf` instead of `unmodifiableList` |
| **null elements** | `List.of`/`copyOf` throw NPE on nulls; `Map.of` rejects duplicate keys | filter nulls first |
| **Identity** | never `==`, `synchronized` or identity hash maps on value-based objects | `Optional`, `Integer`, `LocalDate` |
| **Frameworks** | JPA entities, some serialization tools need setters / no-arg constructors | use records for DTOs, classes for entities |
| **Threads** | immutable objects with final fields are safe to share; `this` must not escape the constructor | don't register listeners in constructors |

### More corners (checked in the runnable sections below)
- **Inside a compact constructor the fields are not set yet:** calling `this.value()` there returns `null`; the fields are assigned only when the body ends (13b, trace 3).
- **A `return` inside a compact constructor** does not compile ("invalid compact constructor"); throw or let the body finish (13b, trace 2).
- **An accessor you write yourself must be `public` and return exactly the component type**, or javac says "invalid accessor method" (13b, trace 2).
- **Record `equals` compares `double`/`float` components like `Double.compare`:** `D(NaN).equals(D(NaN))` is true, `D(0.0).equals(D(-0.0))` is false, the opposite of `==` (13b, trace 6).
- **`List.of(1).contains(null)` throws NPE:** the `List.of` family refuses even to be asked about null. `Collections.unmodifiableList` happily holds nulls (13b, trace 5).
- **`List.copyOf` of a view makes a real copy;** only an already unmodifiable `List.of`/`copyOf` list comes back as the same object (13b, trace 5).
- **`Optional.empty()` is one shared object,** so `empty() == empty()` is true; but two `Optional.of(1)` are different objects. Compare Optionals with `equals` (13b, trace 4).
- **A switch over a sealed interface throws NPE for `null`** unless it has `case null` (13b, trace 8).
- **`record R(...) extends B`** is a syntax error ("'{' expected"), not a friendly message: records already extend `java.lang.Record` (13b, trace 2).

## 12. Interview questions with answers
> **In one line:** the questions interviewers ask most on this topic, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why was `Optional` added, and where should you use it?** To make "no result" explicit in method return types instead of returning null. Use it as a return type; avoid it in fields, parameters and collections.
2. **`orElse` vs `orElseGet`?** `orElse(value)` always evaluates its argument; `orElseGet(supplier)` calls the supplier only when empty. Use `orElseGet` for expensive defaults.
3. **`map` vs `flatMap` on Optional?** `map` wraps the function's result (null becomes empty); `flatMap` expects the function to return an Optional and doesn't wrap again.
4. **What's wrong with `if (opt.isPresent()) return opt.get();`?** Nothing breaks, but it's a null check in disguise. `return opt.orElse(...)` or `opt.map(...)` says the same thing without the risk of a bare `get()`.
5. **How do you make a class immutable?** No setters; a `final` class; `private final` fields; defensive copies of mutable inputs and outputs; don't leak `this` from the constructor.
6. **Why are immutable objects thread-safe?** No thread can change their state, so there are no data races, and the memory model guarantees that `final` fields are seen fully initialised by every thread once construction finishes (if `this` didn't escape).
7. **Is a `final` field holding an `ArrayList` immutable?** No. The reference can't change, but the list's contents can. Store `List.copyOf(...)`.
8. **`Collections.unmodifiableList` vs `List.copyOf`?** The first is a read-only view: changes to the original show through. `copyOf` makes an unmodifiable snapshot and rejects nulls.
9. **What does a record generate?** A final class extending `java.lang.Record`, with private final fields, a canonical constructor, accessors named after the components, and `equals`/`hashCode`/`toString` based on all components.
10. **Can records have extra fields, constructors or methods?** Static fields, any methods, interfaces, nested types and extra constructors (which must call the canonical one) are allowed. Instance fields and `extends` are not.
11. **What is a compact constructor?** A canonical constructor without a parameter list, used for validation and normalisation; the fields are assigned automatically at its end from the (possibly reassigned) parameters.
12. **Are records immutable?** Shallowly: the fields can't be reassigned, but a mutable component like a `List` can still change. Copy it in the compact constructor.
13. **Records vs Lombok `@Value`?** Records are a language feature (no annotation processor), always final, have accessor names without `get`, and work with record patterns. Lombok offers builders and more customisation.

14. **Which record methods does javac mark `final`?** The generated `toString`, `hashCode` and `equals` are `public final`; the accessors are just `public`. The whole class is `final` too (13b, trace 1).
15. **How are a record's `equals`/`hashCode`/`toString` implemented?** Not as ordinary Java code: each is an `invokedynamic` linked once by `java.lang.runtime.ObjectMethods.bootstrap`, which builds the method from the component list (13b, trace 1).
16. **What does `this.value()` return inside a compact constructor?** `null` (or 0 for primitives): the fields are assigned only after the body ends, from the possibly changed parameters (13b, trace 3).
17. **Is `new D(Double.NaN).equals(new D(Double.NaN))` true for `record D(double v)`?** Yes. Records compare `double` components like `Double.compare`, so NaN equals NaN and 0.0 does not equal −0.0 (13b, trace 6).
18. **Why does `List.of(1).contains(null)` throw?** The immutable `List.of` lists reject null everywhere, even in queries, to catch bugs early (13b, trace 5).
19. **Can you write `return` in a compact constructor?** No. It does not compile, because the automatic field assignments at the end must always run (13b, trace 2).
20. **When does `List.copyOf` not copy?** When its argument is already an unmodifiable list made by `List.of`/`List.copyOf`; then it returns the same object. A `Collections.unmodifiableList` view is copied (13b, trace 5).
21. **What does a `switch` over a sealed interface do with null?** Throws `NullPointerException`, unless you add `case null` (13b, trace 8).

## 13. Scenario-based questions
> **In one line:** real work situations where Optional, immutability or records fix a bug or prevent one.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **`userRepo.findById(id).get()` throws `NoSuchElementException` in production for deleted users.** Replace it with `findById(id).orElseThrow(() -> new UserNotFoundException(id))` and map that exception to HTTP 404.
2. **A cache returns a `Config` object, and one request "temporarily" changes a setting on it, which leaks into every other request.** Make `Config` immutable (a record of immutable values) and give it `withX(...)` methods that return modified copies.
3. **A `Set<Order>` sometimes "loses" orders after their status changes.** `Order`'s hashCode includes the mutable status, so the order sits in the wrong bucket after the change. Use an immutable key (the order id, or a record of id fields), or remove, change and re-add.
4. **A DTO `record ReportRequest(List<String> columns)` is validated, but later code adds columns to the caller's list and the report changes after validation.** Copy in the compact constructor: `columns = List.copyOf(columns);`.
5. **A legacy method returns null for "not found", and NPEs keep appearing at call sites.** Add an `Optional`-returning version (`findX`), using `Optional.ofNullable(legacy())` internally, migrate callers, and deprecate the old one.
6. **Two `Pixel(int[] rgb)` records with the same colour aren't found in a `HashSet`.** Array components compare by reference. Use three `int` components, or override `equals`/`hashCode` with `Arrays.equals`/`Arrays.hashCode`.
7. **A team wants to turn all JPA entities into records.** Keep entities as classes (JPA needs a no-arg constructor, setters/field access and proxies); use records for DTOs and projections at the API boundary.
8. **A service shares a `SimpleDateFormat` between threads and dates come out garbled.** `SimpleDateFormat` is mutable and not thread-safe. Use the immutable `DateTimeFormatter` (java.time), which can be a shared constant.

9. **"After moving `Measurement(double value)` to a record, two NaN readings now count as duplicates in a `HashSet`."**
   Record equality uses `Double.compare` rules, so NaN equals NaN (and 0.0 differs from −0.0). If you need `==` rules, write `equals`/`hashCode` yourself, or reject NaN in the compact constructor (13b, trace 6).
10. **"A new validation in a compact constructor logs `this.email()` and the log shows null."**
    Fields are set after the body ends. Log the parameter `email` instead (13b, trace 3).
11. **"A check `allowed.contains(input)` crashes with NPE when `input` is null, but only since `allowed` became `List.of(...)`."**
    The `List.of` family refuses null even in `contains`. Check `input != null` first, or use a `Set` built with `new HashSet<>(...)` if nulls must be asked about (13b, trace 5).
12. **"A team returns early from a compact constructor when an optional field is missing, and the build breaks."**
    `return` is not allowed there. Use `if (field == null) field = DEFAULT;` and let the body finish (13b, trace 2).
13. **"An `if (opt == Optional.empty())` check works in tests but fails when someone writes `Optional.ofNullable(x).filter(...)`."**
    It only works by luck because `empty()` is shared. Use `opt.isEmpty()` (13b, trace 4).
14. **"A pricing switch over `sealed interface Discount` crashes with NPE for customers without a discount."**
    The value was null. Add `case null -> NO_DISCOUNT` or make the field an `Optional`-returning getter (13b, trace 8).
15. **"Two cached `Integer` user IDs compared with `==` match for small test IDs and fail for real IDs."**
    The cache covers only −128..127. Compare with `equals`, or use `int` (13b, trace 7).

## 13b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small runs that prove what records, Optional and the immutable collections really do.
>
> **Picture:** a science lab: instead of trusting the textbook, you do the experiment and look at the result.

Eight small runs that check this note's claims on the real JDK. Trace 1 and 2 call javac as a library in memory (no files written) and read the compiled record with reflection; the rest use ordinary records declared in the program.

```java
import java.io.*;                                              // ByteArrayOutputStream
import java.lang.reflect.*;                                    // Method, Modifier, RecordComponent
import java.net.URI;                                           // names for in-memory sources
import java.util.*;                                            // collections, Optional
import javax.tools.*;                                          // javac as a library

public class Day47Trace {                                      // eight small runs that check the note's claims
    static Map<String, byte[]> classes = new TreeMap<>();      // class files from the last in-memory compile
    static String compile(String src) {                        // compiles one source in memory; "ok" or the first error
        classes.clear();                                       // forget earlier output
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); // javac and its messages
        JavaFileObject f = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) { @Override public CharSequence getCharContent(boolean b) { return src; } }; // source in memory
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(dc, null, null)) { @Override public JavaFileObject getJavaFileForOutput(Location l, String n, JavaFileObject.Kind k, FileObject s) { // class files go to memory
            return new SimpleJavaFileObject(URI.create("mem:///" + n + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream() { @Override public void close() { classes.put(n, toByteArray()); } }; } }; } }; // keep the bytes
        boolean ok = jc.getTask(null, fm, dc, List.of("-Xlint:none", "-proc:none"), null, List.of(f)).call(); // compile
        if (ok) return "ok";                                   // compiled
        String m = dc.getDiagnostics().get(0).getMessage(Locale.ROOT); return "error: " + m.lines().findFirst().orElse(m); } // first line of the first error
    static Class<?> load(String name) throws Exception {       // loads a class from the in-memory bytes
        ClassLoader cl = new ClassLoader(Day47Trace.class.getClassLoader()) { @Override protected Class<?> findClass(String n) throws ClassNotFoundException { byte[] b = classes.get(n); if (b == null) throw new ClassNotFoundException(n); return defineClass(n, b, 0, b.length); } }; // a tiny loader
        return cl.loadClass(name); }                           // the class
    static boolean bytesContain(byte[] b, String s) { return new String(b, java.nio.charset.StandardCharsets.ISO_8859_1).contains(s); } // a crude constant-pool search

    record Email(String value) { static String seen; Email { seen = String.valueOf(this.value()); value = value.trim().toLowerCase(); if (!value.contains("@")) throw new IllegalArgumentException("bad email: " + value); } } // compact constructor that peeks at the field
    record D(double v) {}                                      // a double component
    record Arr(int[] a) {}                                     // an array component
    record Team(String name, List<String> members) {}          // shallow
    record SafeTeam(String name, List<String> members) { SafeTeam { members = List.copyOf(members); } } // copied in
    sealed interface Shape permits Circle, Square {}           // a closed family
    record Circle(double r) implements Shape {}                // one member
    record Square(double side) implements Shape {}             // another member
    record Line(Point a, Point b) {}                           // nested records
    record Point(int x, int y) {}                              // a point
    static double area(Shape s) { return switch (s) { case Circle c -> Math.PI * c.r() * c.r(); case Square q -> q.side() * q.side(); }; } // no default needed
    static int calls;                                          // counts default builds
    static String make() { calls++; return "default"; }        // an expensive default

    public static void main(String[] args) throws Exception {  // runs the traces in order
        System.out.println("== 1. what javac generates for record P(int x, int y) {}"); // section 8
        System.out.println("compile: " + compile("record P(int x, int y) {}") + ", class files " + classes.keySet()); // one class
        Class<?> P = load("P"); System.out.println("  " + Modifier.toString(P.getModifiers()) + " class P extends " + P.getSuperclass().getName() + ", isRecord " + P.isRecord()); // final, extends Record
        for (Field fl : P.getDeclaredFields()) System.out.println("  field: " + Modifier.toString(fl.getModifiers()) + " " + fl.getType() + " " + fl.getName()); // private final
        for (String m : new String[]{"toString", "hashCode", "equals", "x", "y"}) for (Method me : P.getDeclaredMethods()) if (me.getName().equals(m)) System.out.println("  method: " + Modifier.toString(me.getModifiers()) + " " + me.getReturnType().getSimpleName() + " " + m); // public final for the three
        System.out.println("  components " + Arrays.toString(P.getRecordComponents()) + "; class file mentions ObjectMethods: " + bytesContain(classes.get("P"), "java/lang/runtime/ObjectMethods")); // the bootstrap

        System.out.println("== 2. what a record may and may not contain (javac)"); // section 7
        String[][] rows = {                                    // label, source
            {"instance field", "record R(int lo) { int cached; }"}, // not allowed
            {"static field", "record R(int lo) { static int count; }"}, // allowed
            {"setter assigning lo", "record R(int lo) { void setLo(int v) { this.lo = v; } }"}, // final
            {"this.lo = lo in compact ctor", "record R(int lo) { R { this.lo = lo; } }"}, // not allowed
            {"extends a class", "class B {} record R(int lo) extends B {}"}, // not allowed
            {"implements Comparable", "record R(int lo) implements Comparable<R> { public int compareTo(R o) { return Integer.compare(lo, o.lo); } }"}, // allowed
            {"extra ctor not delegating", "record R(int lo, int hi) { R(int s) { } }"}, // must call this(...)
            {"extra ctor delegating", "record R(int lo, int hi) { R(int s) { this(s, s); } }"}, // allowed
            {"accessor that is not public", "record R(int lo) { int lo() { return lo; } }"}, // must be public
            {"accessor with another type", "record R(int lo) { public long lo() { return lo; } }"}, // must match
            {"return in compact ctor", "record R(int lo) { R { if (lo < 0) return; } }"}, // not allowed
            {"subclass of a record", "record R(int lo) {} class S extends R { S() { super(1); } }"}, // records are final
            {"switch on sealed, a case missing", "sealed interface S permits A, B {} record A() implements S {} record B() implements S {} class U { int f(S s) { return switch (s) { case A a -> 1; }; } }"}, // not exhaustive
        };
        for (String[] r : rows) System.out.printf("  %-34s %s%n", r[0], compile(r[1])); // compile each

        System.out.println("== 3. the compact constructor: normalise, validate, then the fields are set"); // section 7 dry run
        Email e = new Email("  Ana@X.com "); System.out.println("  new Email(\"  Ana@X.com \") -> " + e + "; this.value() inside the body was " + Email.seen); // null: not assigned yet
        try { new Email("nobody"); } catch (IllegalArgumentException ex) { System.out.println("  new Email(\"nobody\") -> " + ex.getMessage()); } // rejected

        System.out.println("== 4. Optional corners");                // section 3
        System.out.println("  of(\"a\").map(s -> null) = " + Optional.of("a").map(s -> null) + "; empty() == empty(): " + (Optional.empty() == Optional.empty()) + "; of(1).equals(of(1)): " + Optional.of(1).equals(Optional.of(1))); // empty, shared, equal
        calls = 0; Optional.of("v").orElse(make()); int eager = calls; calls = 0; Optional.of("v").orElseGet(Day47Trace::make); System.out.println("  present value: orElse built the default " + eager + " time(s), orElseGet " + calls); // 1 vs 0
        try { Optional.of(null); } catch (NullPointerException ex) { System.out.println("  Optional.of(null): NullPointerException"); } // use ofNullable
        System.out.println("  ofNullable(null).or(() -> of(\"fb\")) = " + Optional.ofNullable(null).or(() -> Optional.of("fb")) + "; of(\"x\").stream().count() = " + Optional.of("x").stream().count() + "; OptionalInt.empty().orElse(-1) = " + OptionalInt.empty().orElse(-1)); // Java 9 helpers

        System.out.println("== 5. views, copies and the List.of family"); // section 6
        List<String> base = new ArrayList<>(List.of("x")); List<String> view = Collections.unmodifiableList(base), copy = List.copyOf(base); base.add("y"); // change the original
        System.out.println("  view " + view + ", copy " + copy + "; copyOf(copy) same object: " + (List.copyOf(copy) == copy) + "; copyOf(view) same object: " + (List.copyOf(view) == view)); // view vs snapshot
        try { List.copyOf(Arrays.asList("a", null)); } catch (NullPointerException ex) { System.out.println("  List.copyOf with a null: NullPointerException"); } // no nulls
        try { List.of(1).contains(null); System.out.println("  List.of(1).contains(null): false"); } catch (NullPointerException ex) { System.out.println("  List.of(1).contains(null): NullPointerException (even asking is refused)"); } // a surprise
        try { Map.of("k", 1, "k", 2); } catch (IllegalArgumentException ex) { System.out.println("  Map.of with a duplicate key: " + ex.getMessage()); } // rejected
        System.out.println("  Collections.unmodifiableList(Arrays.asList(\"a\", null)) = " + Collections.unmodifiableList(Arrays.asList("a", null))); // nulls fine in a view

        System.out.println("== 6. record equals for doubles and arrays"); // section 7
        System.out.println("  D(NaN).equals(D(NaN)) = " + new D(Double.NaN).equals(new D(Double.NaN)) + " (while NaN == NaN is " + (Double.NaN == Double.NaN) + ")"); // Double.compare rules
        System.out.println("  D(0.0).equals(D(-0.0)) = " + new D(0.0).equals(new D(-0.0)) + " (while 0.0 == -0.0 is " + (0.0 == -0.0) + ")"); // also Double.compare rules
        System.out.println("  Arr([1,2]).equals(Arr([1,2])) = " + new Arr(new int[]{1, 2}).equals(new Arr(new int[]{1, 2})) + ", toString " + new Arr(new int[]{1}).toString().replaceAll("@[0-9a-f]+", "@...")); // references

        System.out.println("== 7. shallow vs deep immutability");   // section 5 dry run
        List<String> m = new ArrayList<>(List.of("a")); Team t = new Team("t", m); SafeTeam s = new SafeTeam("s", m); m.add("b"); t.members().add("c"); // the steps from the table
        String sAdd; try { s.members().add("z"); sAdd = "added"; } catch (UnsupportedOperationException ex) { sAdd = "UnsupportedOperationException"; } // the safe one
        System.out.println("  caller " + m + ", Team " + t.members() + ", SafeTeam " + s.members() + ", SafeTeam add -> " + sAdd); // shared vs copied
        Integer a1 = 127, a2 = 127, b1 = 128, b2 = 128; System.out.println("  Integer 127 == 127: " + (a1 == a2) + ", 128 == 128: " + (b1 == b2)); // the cache

        System.out.println("== 8. record patterns and sealed switches"); // section 7
        Object o = new Line(new Point(0, 1), new Point(2, 3)); // nested records
        if (o instanceof Line(Point(var x1, var y1), Point(var x2, var y2))) System.out.println("  nested pattern: from " + x1 + "," + y1 + " to " + x2 + "," + y2); // deconstruct both levels
        System.out.printf("  area(Circle 1) = %.4f, area(Square 2) = %.1f (switch without default)%n", area(new Circle(1)), area(new Square(2))); // exhaustive
        try { area(null); } catch (NullPointerException ex) { System.out.println("  area(null): NullPointerException (a switch rejects null unless it has case null)"); } // null
    }
}
```
```text
== 1. what javac generates for record P(int x, int y) {}
compile: ok, class files [P]
  final class P extends java.lang.Record, isRecord true
  field: private final int x
  field: private final int y
  method: public final String toString
  method: public final int hashCode
  method: public final boolean equals
  method: public int x
  method: public int y
  components [int x, int y]; class file mentions ObjectMethods: true
== 2. what a record may and may not contain (javac)
  instance field                     error: field declaration must be static
  static field                       ok
  setter assigning lo                error: cannot assign a value to final variable lo
  this.lo = lo in compact ctor       error: cannot assign a value to final variable lo
  extends a class                    error: '{' expected
  implements Comparable              ok
  extra ctor not delegating          error: constructor is not canonical, so its first statement must invoke another constructor of class R
  extra ctor delegating              ok
  accessor that is not public        error: invalid accessor method in record R
  accessor with another type         error: invalid accessor method in record R
  return in compact ctor             error: invalid compact constructor in record <init>
  subclass of a record               error: cannot inherit from final R
  switch on sealed, a case missing   error: the switch expression does not cover all possible input values
== 3. the compact constructor: normalise, validate, then the fields are set
  new Email("  Ana@X.com ") -> Email[value=ana@x.com]; this.value() inside the body was null
  new Email("nobody") -> bad email: nobody
== 4. Optional corners
  of("a").map(s -> null) = Optional.empty; empty() == empty(): true; of(1).equals(of(1)): true
  present value: orElse built the default 1 time(s), orElseGet 0
  Optional.of(null): NullPointerException
  ofNullable(null).or(() -> of("fb")) = Optional[fb]; of("x").stream().count() = 1; OptionalInt.empty().orElse(-1) = -1
== 5. views, copies and the List.of family
  view [x, y], copy [x]; copyOf(copy) same object: true; copyOf(view) same object: false
  List.copyOf with a null: NullPointerException
  List.of(1).contains(null): NullPointerException (even asking is refused)
  Map.of with a duplicate key: duplicate key: k
  Collections.unmodifiableList(Arrays.asList("a", null)) = [a, null]
== 6. record equals for doubles and arrays
  D(NaN).equals(D(NaN)) = true (while NaN == NaN is false)
  D(0.0).equals(D(-0.0)) = false (while 0.0 == -0.0 is true)
  Arr([1,2]).equals(Arr([1,2])) = false, toString Arr[a=[I@...]
== 7. shallow vs deep immutability
  caller [a, b, c], Team [a, b, c], SafeTeam [a], SafeTeam add -> UnsupportedOperationException
  Integer 127 == 127: true, 128 == 128: false
== 8. record patterns and sealed switches
  nested pattern: from 0,1 to 2,3
  area(Circle 1) = 3.1416, area(Square 2) = 4.0 (switch without default)
  area(null): NullPointerException (a switch rejects null unless it has case null)
```
**What to notice:**
- Trace 1: the generated class is `final`, extends `java.lang.Record`, has `private final` fields, `public final` `toString`/`hashCode`/`equals`, plain `public` accessors, and its class file names the `ObjectMethods` bootstrap.
- Trace 2: thirteen rules from section 7, each with javac's real message. Allowed: static fields, interfaces, delegating constructors.
- Trace 3: the input was trimmed and lowercased before the fields were set; `this.value()` was still null inside the body.
- Trace 4: `map` to null gave empty; `orElse` built its default once even though a value was present, `orElseGet` never did.
- Trace 5: the view saw `y`, the copy did not; `copyOf` of a copy is free; `List.of(1).contains(null)` threw.
- Trace 6: record equality treats NaN as equal to itself and 0.0 as different from −0.0; arrays compare by reference.
- Trace 7: the same steps as the table in section 5: `Team` changed twice from outside, `SafeTeam` kept `[a]`.
- Trace 8: a nested record pattern took both points apart; the sealed switch needed no `default` and threw on null.

## 13c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** six of today's built-ins written as plain code, and checked against the JDK on 500 random cases each.
>
> **Picture:** taking a toy apart and putting it back together: once you have rebuilt it, it holds no mystery.

Section 8 explained what these tools do inside. Here are six of them written as plain code and compared with the JDK on 500 random inputs each (including nulls, NaN, −0.0, duplicate keys and numbers on both sides of the Integer cache edge).

```java
import java.util.*;                                            // Optional, List, Map, Random
import java.util.function.*;                                   // Function, Supplier

@SuppressWarnings("removal") public class Day47Builtins {                                 // rebuilds six built-ins in plain code and compares them with the JDK
    static Random rnd = new Random(47);                        // fixed seed: same run every time

    static final class MyOptional<T> {                         // a tiny Optional: one field that may be null
        static final MyOptional<?> EMPTY = new MyOptional<>(null); // one shared empty box
        final T value;                                         // null means empty
        private MyOptional(T v) { value = v; }                 // only the factories below create boxes
        static <T> MyOptional<T> of(T v) { return new MyOptional<>(Objects.requireNonNull(v)); } // null is refused
        @SuppressWarnings("unchecked") static <T> MyOptional<T> ofNullable(T v) { return v == null ? (MyOptional<T>) EMPTY : new MyOptional<>(v); } // null becomes empty
        <R> MyOptional<R> map(Function<T, R> f) { return value == null ? ofNullable(null) : ofNullable(f.apply(value)); } // a null result becomes empty
        MyOptional<T> filter(Predicate<T> p) { return value != null && p.test(value) ? this : ofNullable(null); } // keep or drop
        T orElse(T other) { return value != null ? value : other; } // the default was already built by the caller
        T orElseGet(Supplier<T> s) { return value != null ? value : s.get(); } // the default is built only when needed
        @Override public String toString() { return value == null ? "Optional.empty" : "Optional[" + value + "]"; } // same text as the JDK
    }

    static final class PointClass {                            // what record P(int x, double d, String s) means, written by hand
        private final int x; private final double d; private final String s; // private final fields
        PointClass(int x, double d, String s) { this.x = x; this.d = d; this.s = s; } // canonical constructor
        @Override public boolean equals(Object o) { return o instanceof PointClass p && x == p.x && Double.compare(d, p.d) == 0 && Objects.equals(s, p.s); } // doubles compare like Double.compare
        @Override public int hashCode() { int h = 0; h = 31 * h + Integer.hashCode(x); h = 31 * h + Double.hashCode(d); h = 31 * h + Objects.hashCode(s); return h; } // the formula this JDK happens to use
        @Override public String toString() { return "P[x=" + x + ", d=" + d + ", s=" + s + "]"; } // Name[comp=value, ...]
    }
    record P(int x, double d, String s) {}                     // the real record

    static <T> List<T> myCopyOf(List<T> in) { List<T> out = new ArrayList<>(in.size()); for (T t : in) out.add(Objects.requireNonNull(t)); return Collections.unmodifiableList(out); } // copy, refuse nulls, lock
    static final class MyView<T> extends AbstractList<T> {     // an unmodifiable view: reads go to the original list
        final List<T> base; MyView(List<T> b) { base = b; }    // keeps a reference, copies nothing
        @Override public T get(int i) { return base.get(i); }  // AbstractList.add/set/remove already throw UnsupportedOperationException
        @Override public int size() { return base.size(); }    // always the current size
    }
    static <K, V> Map<K, V> myMapOf(List<K> keys, List<V> vals) { Map<K, V> m = new HashMap<>(); for (int i = 0; i < keys.size(); i++) { K k = Objects.requireNonNull(keys.get(i)); V v = Objects.requireNonNull(vals.get(i)); if (m.put(k, v) != null) throw new IllegalArgumentException("duplicate key: " + k); } return Collections.unmodifiableMap(m); } // nulls and duplicates refused
    static final Integer[] CACHE = new Integer[256];           // boxes for -128..127, built once
    static { for (int i = 0; i < 256; i++) CACHE[i] = new Integer(i - 128); } // fill the cache
    static Integer myValueOf(int i) { return (i >= -128 && i <= 127) ? CACHE[i + 128] : new Integer(i); } // cached or new
    static String tryRun(Supplier<Object> s) { try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getSimpleName(); } } // a value or the exception name

    public static void main(String[] args) {                   // 500 random cases per built-in
        int op = 0, rc = 0, co = 0, vw = 0, mo = 0, vo = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            String in = rnd.nextInt(4) == 0 ? null : "s" + rnd.nextInt(20); int lim = rnd.nextInt(20); // maybe null input, a filter limit
            Optional<String> jo = Optional.ofNullable(in).map(v -> v.length() > 2 ? v : null).filter(v -> Integer.parseInt(v.substring(1)) < lim); // JDK chain
            MyOptional<String> mine = MyOptional.ofNullable(in).map(v -> v.length() > 2 ? v : null).filter(v -> Integer.parseInt(v.substring(1)) < lim); // same chain
            int[] c1 = {0}, c2 = {0}; String a = jo.orElseGet(() -> { c1[0]++; return "d"; }), b = mine.orElseGet(() -> { c2[0]++; return "d"; }); // count default builds
            if (jo.toString().equals(mine.toString()) && a.equals(b) && c1[0] == c2[0] && jo.orElse("e").equals(mine.orElse("e")) && tryRun(() -> Optional.of(in)).equals(tryRun(() -> MyOptional.of(in)).replace("MyOptional", "Optional"))) op++; // all agree
            int x = rnd.nextInt(3); double d = new double[]{0.0, -0.0, Double.NaN, 1.5}[rnd.nextInt(4)]; String s = rnd.nextBoolean() ? null : "k" + rnd.nextInt(2); // tricky values
            int x2 = rnd.nextInt(3); double d2 = new double[]{0.0, -0.0, Double.NaN, 1.5}[rnd.nextInt(4)]; String s2 = rnd.nextBoolean() ? null : "k" + rnd.nextInt(2); // a second point
            P r1 = new P(x, d, s), r2 = new P(x2, d2, s2); PointClass p1 = new PointClass(x, d, s), p2 = new PointClass(x2, d2, s2); // record and hand-written twins
            if (r1.equals(r2) == p1.equals(p2) && r1.hashCode() == p1.hashCode() && r1.toString().equals(p1.toString())) rc++; // equals, hashCode, toString
            List<String> src = new ArrayList<>(); for (int i = 0, n = rnd.nextInt(6); i < n; i++) src.add(rnd.nextInt(8) == 0 ? null : "v" + i); // some nulls
            String jc = tryRun(() -> List.copyOf(src)), mc = tryRun(() -> myCopyOf(src)); String ja = tryRun(() -> List.copyOf(src).add("z")), ma = tryRun(() -> myCopyOf(src).add("z")); // copy and try to change
            if (jc.equals(mc) && ja.equals(ma)) co++;              // same result or same exception
            List<Integer> base = new ArrayList<>(); List<Integer> jv = Collections.unmodifiableList(base); MyView<Integer> mv = new MyView<>(base); boolean same = true; // two views of one list
            for (int i = 0; i < 10; i++) { if (rnd.nextBoolean() || base.isEmpty()) base.add(rnd.nextInt(9)); else base.remove(rnd.nextInt(base.size())); same &= jv.equals(mv) && jv.size() == mv.size(); } // change the original, both views follow
            if (same && tryRun(() -> jv.add(1)).equals(tryRun(() -> mv.add(1)))) vw++; // both refuse writes
            int n = rnd.nextInt(5); List<String> ks = new ArrayList<>(), vs = new ArrayList<>(); for (int i = 0; i < n; i++) { ks.add(rnd.nextInt(10) == 0 ? null : "k" + rnd.nextInt(6)); vs.add("v" + i); } // keys may repeat or be null
            String jm = tryRun(() -> { Object[] e = new Object[2 * n]; for (int i = 0; i < n; i++) { e[2 * i] = ks.get(i); e[2 * i + 1] = vs.get(i); } return switch (n) { case 0 -> Map.of(); case 1 -> Map.of(e[0], e[1]); case 2 -> Map.of(e[0], e[1], e[2], e[3]); case 3 -> Map.of(e[0], e[1], e[2], e[3], e[4], e[5]); default -> Map.of(e[0], e[1], e[2], e[3], e[4], e[5], e[6], e[7]); }; }); // JDK Map.of
            String mm = tryRun(() -> myMapOf(ks, vs)); boolean bothMaps = !jm.endsWith("Exception") && !mm.endsWith("Exception"); // results
            if (bothMaps ? new TreeMap<>(parse(jm)).equals(new TreeMap<>(parse(mm))) : jm.equals(mm)) mo++; // same map (order ignored) or same exception
            int v = rnd.nextBoolean() ? rnd.nextInt(400) - 200 : rnd.nextInt(); // around the cache edge, or anything
            if ((Integer.valueOf(v) == Integer.valueOf(v)) == (myValueOf(v) == myValueOf(v)) && myValueOf(v).equals(Integer.valueOf(v))) vo++; // same identity behaviour
        }
        System.out.println("Optional (ofNullable/map/filter/orElse/orElseGet/of): " + op + "/" + T); // results
        System.out.println("record equals/hashCode/toString: " + rc + "/" + T); // results
        System.out.println("List.copyOf: " + co + "/" + T);      // results
        System.out.println("Collections.unmodifiableList view: " + vw + "/" + T); // results
        System.out.println("Map.of: " + mo + "/" + T);           // results
        System.out.println("Integer.valueOf cache: " + vo + "/" + T); // results
    }
    static Map<String, String> parse(String m) { Map<String, String> out = new HashMap<>(); String body = m.substring(1, m.length() - 1); if (!body.isEmpty()) for (String kv : body.split(", ")) { String[] p = kv.split("="); out.put(p[0], p[1]); } return out; } // "{a=1, b=2}" back into a map
}
```
```text
Optional (ofNullable/map/filter/orElse/orElseGet/of): 500/500
record equals/hashCode/toString: 500/500
List.copyOf: 500/500
Collections.unmodifiableList view: 500/500
Map.of: 500/500
Integer.valueOf cache: 500/500
```
| Built-in | The plain code inside | Time | Extra space |
|---|---|---|---|
| `Optional` | one field that may be null; one shared EMPTY; `map` wraps with `ofNullable` | O(1) per step | O(1) per step |
| Record `equals`/`hashCode`/`toString` | compare components one by one (`Double.compare` for doubles); `h = 31 * h + hash(c)` on this JDK | O(components) | O(1) |
| `List.copyOf` | copy into a new array, refuse nulls, lock | O(n) | O(n) |
| `Collections.unmodifiableList` | a wrapper whose `get`/`size` call the original; writes throw | O(1) to make | O(1) |
| `Map.of` | refuse null keys/values, refuse duplicate keys, lock | O(n) | O(n) |
| `Integer.valueOf` | an array of 256 ready boxes for −128..127, `new Integer` otherwise | O(1) | 256 boxes once |

**Worth remembering:** the exact record `hashCode` formula is not promised by the spec; it only matched here, on JDK 21. Rely on "equal records have equal hash codes", never on the number.

## 14. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make Optional, immutable design and records second nature.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Refactor a null-returning `findUser(String email)` to return `Optional<User>`, and rewrite its five callers with `map`/`orElse`/`orElseThrow`.
2. Write an immutable `Money(String currency, long cents)` record with validation, `plus`/`minus` that reject different currencies, and a static `ZERO(currency)`.
3. Write an immutable `Matrix` class holding an `int[][]` with defensive copies in and out, and prove with a test that callers can't change it.
4. Model a sealed `Shape` hierarchy of records (`Circle`, `Rect`, `Triangle`) and compute areas with a pattern-matching `switch` that has no `default`.
5. Implement a persistent (immutable) stack: `push` returns a new stack sharing the old one's nodes.
6. The [Day 47 practice set](day-47-practice-problems.md): 10 problems on Optional chains, value objects, immutable updates and records.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Optional** = a return type for "maybe no result". `of` (non-null) / `ofNullable` / `empty`; `map`, `flatMap`, `filter`, `or`; finish with `orElse`, `orElseGet` (lazy), `orElseThrow`, `ifPresent(OrElse)`. Never null, never a field or parameter, never `Optional<List>`.
- **Immutable class:** final class, private final fields, no setters, defensive copies, no `this` escape. Thread-safe and a safe map key. `final` ≠ immutable.
- **Collections:** `List.of`/`copyOf` = frozen snapshot (no nulls); `unmodifiableList` = read-only view that still changes underneath.
- **Record:** final, extends `Record`, private final fields, canonical constructor, accessors `x()`, `equals`/`hashCode`/`toString` from all components via `invokedynamic` + `ObjectMethods`. Compact constructor validates and normalises. Shallowly immutable; arrays break `equals`. Record patterns in `instanceof`/`switch` (Java 21).

---

**Next:** [Day 47 practice problems](day-47-practice-problems.md), then [Day 48: concurrency basics](day-48-concurrency-basics.md).
