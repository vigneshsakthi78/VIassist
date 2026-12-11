# Day 43: Generics (type parameters, bounded types, wildcards and PECS, type erasure)

## 1. Simple explanation
> **In one line:** generics let you write a class or method once with a placeholder type `T`, and the compiler fills in the real type and checks every use, so wrong types are caught **before** the program runs.
>
> **Picture:** labelled storage boxes. A plain box (`List`) holds anything, so when you reach in you might pull out a sock when you expected a spoon. A box labelled "spoons only" (`List<Spoon>`) is checked at the door: nobody can put a sock in, and you never need to look at what you pulled out.

Before Java 5, collections held `Object`:
```java
List names = new ArrayList();          // a raw list: holds anything
names.add("Ana");                      // fine
names.add(42);                         // also "fine": nobody stops it
String s = (String) names.get(1);      // compiles, then ClassCastException at run time
```
With generics:
```java
List<String> names = new ArrayList<>(); // only Strings allowed
names.add("Ana");                       // fine
names.add(42);                          // compile error: the bug never reaches production
String s = names.get(0);                // no cast needed
```

| Feature | What it gives you | Example |
|---|---|---|
| **Generic class** | One class, many element types | `Box<T>`, `ArrayList<E>`, `HashMap<K, V>` |
| **Generic method** | One method, any type, inferred per call | `static <T> T first(List<T> list)` |
| **Bounded type** | "any T, as long as it can do X" | `<T extends Comparable<T>>` |
| **Wildcard** | "a list of some type I don't need to name" | `List<?>`, `List<? extends Number>` |
| **Type erasure** | Generics exist only at compile time; old bytecode keeps working | `List<String>` and `List<Integer>` are both `ArrayList` at run time |

Where you meet it at work: every collection (`Map<String, List<Order>>`), APIs like `Optional<T>`, `CompletableFuture<T>` and `ResponseEntity<T>`, Spring's `JpaRepository<User, Long>`, and utility methods (`<T> List<T> paginate(List<T> all, int page)`).

## 2. Key definitions
> **In one line:** the generics vocabulary interviewers expect you to use precisely.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning | Example |
|------|---------------|---------|
| **Type parameter** | The placeholder name in a declaration | `T` in `class Box<T>` |
| **Type argument** | The real type given at the use site | `String` in `Box<String>` |
| **Parameterized type** | A generic type with its arguments filled in | `List<String>` |
| **Raw type** | A generic type used **without** arguments (legacy; unsafe) | `List list = new ArrayList();` |
| **Diamond** `<>` | Let the compiler infer the arguments of `new` | `Map<String, Integer> m = new HashMap<>();` |
| **Generic method** | A method with its own type parameters, declared before the return type | `static <T> void swap(T[] a, int i, int j)` |
| **Bounded type parameter** | A parameter limited to subtypes of something | `<T extends Number>` |
| **Wildcard** `?` | An unknown type at a use site | `List<?>` |
| **Upper-bounded wildcard** | "some subtype of X": you can **read** X out | `List<? extends Number>` |
| **Lower-bounded wildcard** | "some supertype of X": you can **put** X in | `List<? super Integer>` |
| **PECS** | **P**roducer **E**xtends, **C**onsumer **S**uper | `copy(List<? super T> dst, List<? extends T> src)` |
| **Invariant** | `List<A>` and `List<B>` are unrelated even if A extends B | `List<Integer>` is **not** a `List<Number>` |
| **Covariant** | If A extends B, then A[] is a B[] (arrays only) | `Number[] n = new Integer[3];` compiles |
| **Type erasure** | The compiler removes type arguments, replacing T by its bound (or Object) | `T get()` becomes `Object get()` in bytecode |
| **Bridge method** | A hidden method javac adds so overriding still works after erasure | `compareTo(Object)` calling `compareTo(String)` |
| **Reifiable type** | A type fully known at run time | `String`, `List<?>`, `int[]`; not `List<String>` |
| **Heap pollution** | A variable of `List<String>` that actually holds non-Strings | via raw types or unchecked casts |

**Naming convention:** `T` type, `E` element, `K` key, `V` value, `R` result, `N` number, `S`, `U` for second and third types.

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Placeholder** | A name that stands in for a real thing you fill in later | `T` in `Box<T>` |
| **Infer / inference** | The compiler works out the type by itself from the clues | `new Box<>("hi")` → `Box<String>` |
| **Type witness** | Writing the type argument yourself when inference can't | `Collections.<String>emptyList()` |
| **Subtype / supertype** | A child type / a parent type | `Integer` is a subtype of `Number` |
| **Producer** | Something you only take things out of | a list you only read |
| **Consumer** | Something you only put things into | a list you only add to |
| **Capture** | The compiler's private name for one unknown `?` | `capture#1 of ?` in an error |
| **Autoboxing** | Java wrapping an `int` in an `Integer` object for you | `list.add(5)` stores `Integer.valueOf(5)` |
| **Integer cache** | Ready-made `Integer` objects for −128..127, shared by everyone | `Integer.valueOf(127) == Integer.valueOf(127)` is true |
| **checkcast** | The bytecode instruction that checks a cast at run time | inserted for `String s = list.get(0)` |
| **Synthetic** | Made by the compiler, not written by you | a bridge method |
| **Descriptor** | The erased signature the JVM uses to find a method | `(Ljava/util/List;)Ljava/lang/String;` |
| **Signature attribute** | Extra class-file data that keeps the full generic type | `List<String>` for a field |
| **Reflection** | Code that looks at classes, fields and methods while running | `m.isBridge()` |
| **Super type token** | An anonymous subclass used to capture a full generic type | `new TypeReference<List<User>>() {}` |
| **Anonymous class** | A class with no name, made and used in one expression | `new Comparator<String>() { ... }` |
| **ClassCastException** | Thrown when an object is not the type a cast says | an `Integer` read as a `String` |
| **ArrayStoreException** | Thrown when you store the wrong type into an array | `Object[] a = new Integer[1]; a[0] = "x";` |
| **Legacy code** | Old code written before a feature existed | pre-2004 code with raw `List` |
| **Unchecked warning** | The compiler saying "I can't check this cast for you" | `(List<String>) obj` |

## 3. Generic classes and generic methods
> **In one line:** put `<T>` after a class name to make a generic class, or before a method's return type to make a generic method; the compiler infers T from the arguments.
>
> **Picture:** a cookie cutter with a slot for the shape: you choose star or heart when you use it, and every cookie from that use is the same shape.

```java
public class Box<T> {                          // T is chosen by whoever creates a Box
    private T value;                           // a field of type T
    public Box(T value) { this.value = value; } // the constructor takes a T
    public T get() { return value; }           // returns a T: no cast needed by callers
    public <R> Box<R> map(java.util.function.Function<? super T, ? extends R> f) { // a generic method inside a generic class
        return new Box<>(f.apply(value));      // R is inferred from f
    }
}

Box<String> b = new Box<>("hello");            // diamond: T = String is inferred
Box<Integer> len = b.map(String::length);      // R = Integer
int n = len.get();                             // auto-unboxing, no cast: n = 5
```

**Generic methods** have their own type parameters, independent of any class:
```java
static <T> T firstOrDefault(List<T> list, T fallback) {   // <T> before the return type
    return list.isEmpty() ? fallback : list.get(0);        // works for any element type
}
String s = firstOrDefault(List.of("a", "b"), "none");      // T = String, inferred
List<Integer> e = Collections.<Integer>emptyList();      // an explicit type argument (rarely needed)
```

**Dry run: how the compiler infers T** in `List<Integer> li = ...; firstOrDefault(li, 0L)`:

| Step | Constraint | Result |
|---|---|---|
| 1 | `li` is a `List<Integer>`, and lists are invariant, so `List<T>` = `List<Integer>` | equality constraint: T = Integer |
| 2 | `0L` boxes to a `Long`, which must be a `T` | lower bound: T ⊇ Long |
| 3 | No T is exactly Integer **and** a supertype of Long | **compile error**: "inference variable T has incompatible bounds: equality constraints: Integer, lower bounds: Long" |

The surprise: `firstOrDefault(List.of(1, 2), 0L)` **compiles**. `List.of(1, 2)` is itself a generic call, so its element type is inferred together with T: T only needs to be a supertype of both Integer and Long, and the compiler picks a type like `Number & Comparable<...>`. Inference looks at the arguments, nested generic calls **and** the target type (`String s = ...`).

**Generics and primitives:** type arguments must be reference types. `List<int>` doesn't compile; use `List<Integer>` (autoboxing, Day 7). For big numeric work, boxing costs memory and time. That's why `IntStream`, `int[]` and libraries like fastutil exist.

**Static members:** a static field or method can't use the class's `T` (there is one static copy shared by `Box<String>` and `Box<Integer>`). A static method can declare its **own** `<T>`.

## 4. Bounded types: "any T that can do X"
> **In one line:** `<T extends Bound>` restricts T to subtypes of Bound, which lets you call Bound's methods on T.
>
> **Picture:** a job advert: "any driver, as long as they have a licence". You don't care who they are, but you're allowed to ask them to drive.

```java
static <T extends Comparable<? super T>> T max(Collection<? extends T> items) { // T must be comparable to itself (or a parent)
    Iterator<? extends T> it = items.iterator();   // read Ts out of the producer
    T best = it.next();                            // throws NoSuchElementException if empty
    while (it.hasNext()) {                         // look at the rest
        T x = it.next();                           // the next candidate
        if (x.compareTo(best) > 0) best = x;       // allowed only because T extends Comparable
    }
    return best;                                   // the largest element
}
```
That is almost exactly the signature of `Collections.max`. Why so complicated?
- `T extends Comparable<T>` would reject classes that inherit `compareTo` from a parent. For example, `java.sql.Timestamp` extends `Date`, which implements `Comparable<Date>`, not `Comparable<Timestamp>`. `Comparable<? super T>` accepts them.
- `Collection<? extends T>` lets you pass a `List<Integer>` when T is inferred as `Number`-something, or more simply, any producer of T.

**Multiple bounds:** `<T extends Number & Comparable<T>>`. A class (at most one) comes first, then any number of interfaces, joined with `&`. The erasure uses the **first** bound (`Number`).

**Recursive bound** (seen in `Enum<E extends Enum<E>>` and builders): `class Node<T extends Comparable<T>>` means "T can compare itself to other Ts".

**Bounds are for declarations only:** `class Box<T extends Number>` is fine. At a use site you write wildcards instead: `Box<? extends Number>`. And there is no `<T super X>` for type parameters; `super` exists only for wildcards.

## 5. Invariance, wildcards and PECS
> **In one line:** `List<Integer>` is **not** a `List<Number>`. Use `? extends T` when you only **read** Ts out (a producer) and `? super T` when you only **put** Ts in (a consumer).
>
> **Picture:** a fruit basket rule. A "basket of apples" is not a "basket of fruit", because someone holding a "basket of fruit" label could drop a banana into your apple basket. But you may safely **take fruit out** of an apple basket (`? extends Fruit`), and you may safely **put an apple into** any basket meant for fruit or food (`? super Apple`).

**Why invariance?** If `List<Integer>` were a `List<Number>`, this would compile:
```java
List<Integer> ints = new ArrayList<>();      // a list of Integers
List<Number> nums = ints;                    // (not allowed) pretend it's a list of Numbers
nums.add(3.14);                              // a Double goes into the Integer list
Integer x = ints.get(0);                     // ClassCastException: the type system would have lied
```
Arrays **are** covariant, and they pay for it at run time:
```java
Number[] nums = new Integer[2];              // compiles: arrays are covariant
nums[0] = 3.14;                              // compiles, but throws ArrayStoreException at run time
```
Arrays remember their element type at run time and check every store. Generic lists can't (erasure, section 6), so the compiler must forbid it up front.

**The three wildcards:**

| Declaration | What can be assigned to it | Read gives | Can add |
|---|---|---|---|
| `List<Number>` | only `List<Number>` | `Number` | `Number`, `Integer`, `Double`... |
| `List<? extends Number>` | `List<Number>`, `List<Integer>`, `List<Double>` | `Number` | **nothing** (only `null`) |
| `List<? super Integer>` | `List<Integer>`, `List<Number>`, `List<Object>` | only `Object` | `Integer` (and its subtypes) |
| `List<?>` | any list | only `Object` | **nothing** (only `null`) |

**Dry run (checked with javac on JDK 21):**

| Statement | Result | Reason |
|---|---|---|
| `List<Number> d = listOfInteger;` | ❌ | invariance |
| `List<? extends Number> d = listOfInteger;` | ✅ | Integer is a subtype of Number |
| `List<? super Integer> d = listOfNumber;` | ✅ | Number is a supertype of Integer |
| `listExtendsNumber.add(anInteger);` | ❌ | it might really be a `List<Double>` |
| `listSuperNumber.add(anInteger);` | ✅ | whatever it is, it accepts Numbers, so Integers too |
| `Number n = listExtendsInteger.get(0);` | ✅ | everything in it is at least an Integer |
| `Integer i = listSuperInteger.get(0);` | ❌ | it might be a `List<Object>` holding Strings |
| `Object o = listSuperInteger.get(0);` | ✅ | everything is an Object |
| `Number[] a = integerArray;` | ✅ (compiles) | arrays are covariant; stores are checked at run time |
| `listOfUnknown.add(anObject);` | ❌ | `List<?>` accepts only `null` |

**PECS: Producer Extends, Consumer Super.** Look at what the parameter does **for your method**:
```java
// From java.util.Collections:
public static <T> void copy(List<? super T> dest, List<? extends T> src) // src produces Ts, dest consumes Ts

static double sum(Collection<? extends Number> nums) {   // a producer: we only read
    double s = 0;                                        // running total
    for (Number n : nums) s += n.doubleValue();          // reading as Number is always safe
    return s;                                            // works for List<Integer>, Set<Double>, ...
}

static void fillWithOnes(List<? super Integer> out, int n) { // a consumer: we only write
    for (int i = 0; i < n; i++) out.add(1);              // adding Integers is always safe
}                                                        // works for List<Integer>, List<Number>, List<Object>
```
- Both reading and writing a T? Use plain `List<T>`.
- Return types: **don't** use wildcards in return types. Callers would be stuck with a `List<? extends X>` they can't add to.
- `Comparator<? super T>` is the most common consumer: a `Comparator<Object>` (or `Comparator<Number>`) can sort a `List<Integer>`. That's why `sort(List<T>, Comparator<? super T>)` is declared that way.

**Wildcard capture.** A method taking `List<?>` can't add even the elements it just read, because the compiler doesn't know they have "the same unknown type". The standard fix is a private generic helper that gives the unknown type a name:
```java
public static void swapFirstTwo(List<?> list) { swapHelper(list); }  // public API: any list
private static <T> void swapHelper(List<T> list) {                   // T "captures" the unknown type
    T first = list.get(0);                                            // read a T
    list.set(0, list.get(1));                                         // write a T: allowed now
    list.set(1, first);                                               // write a T
}
```

## 6. Type erasure: generics vanish at run time
> **In one line:** the compiler checks your generic types, then **erases** them: `T` becomes its bound (or `Object`), and casts are inserted where values come out. The JVM never sees `List<String>`.
>
> **Picture:** a stage play with a script supervisor. During rehearsals (compile time) the supervisor makes sure every actor says the right lines. On the night (run time) the supervisor has gone home; the actors just perform, and nobody checks the script any more.

What javac does to `Box<T>` (from section 3):

| Source | After erasure |
|---|---|
| `class Box<T>` | `class Box` |
| `private T value;` | `private Object value;` |
| `T get()` | `Object get()` |
| `class NumBox<T extends Number>` with `T get()` | `Number get()` (the **first** bound) |
| `String s = box.get();` | `String s = (String) box.get();` (a `checkcast` instruction) |
| `List<String>` and `List<Integer>` | both just `List`: `a.getClass() == b.getClass()` is `true` |

Why Java does it: **backward compatibility** (2004). Code compiled before generics, and libraries using raw types, kept working without changes, and no new bytecode instructions were needed. C# chose the opposite ("reified" generics, where `List<int>` really exists at run time).

**Consequences you must know (each is an interview favourite):**

| You can't... | Because | Workaround |
|---|---|---|
| `new T()` | T is unknown at run time | pass a `Supplier<T>` or `Class<T>` (`cls.getDeclaredConstructor().newInstance()`) |
| `new T[n]` | the array needs its real element type | `(T[]) new Object[n]` kept private inside the class, an `Object[]` with a cast on each read (what `ArrayList` really does), or `Array.newInstance(cls, n)` |
| `new List<String>[10]` | generic array creation is unsafe | `List<List<String>>`, or `List<String>[] a = new List[10];` with a warning |
| `x instanceof List<String>` when `x` is an `Object` | the type argument is gone, so the check can't be done | `x instanceof List<?>`, then check the elements (Java 16+ does allow it when `x` is already a `Collection<String>`, because then nothing unchecked is needed) |
| `catch (T e)`, or a generic exception class | the JVM's catch needs a real class | none: exceptions can't be generic |
| a `static T field` | one static copy is shared by every `Box<X>` | make the method generic instead |
| overload `f(List<String>)` and `f(List<Integer>)` | both erase to `f(List)`: "name clash: same erasure" | different method names |
| `List<int>` | erasure needs `Object`; `int` isn't one | `List<Integer>`, or `int[]` / `IntStream` |

**Bridge methods.** `class Name implements Comparable<Name> { public int compareTo(Name o) {...} }` erases `Comparable`'s method to `compareTo(Object)`. Without help, `Name` wouldn't override it, so javac adds a hidden **bridge** method:
```
public int compareTo(Object o) { return compareTo((Name) o); }   // synthetic, generated by javac
```
You can see it with `javap` or reflection (`m.isBridge()`). It's also why calling `compareTo` through a raw `Comparable` with the wrong type throws `ClassCastException` **inside** the bridge.

**What survives erasure:** generic information in **declarations** is kept in class files as metadata (the `Signature` attribute). Reflection can read it: `Field.getGenericType()` gives `java.util.List<java.lang.String>`. Libraries like Jackson and Gson use this through "super type tokens" (`new TypeReference<List<User>>() {}`). An anonymous subclass records its generic superclass, which survives.

## 7. Raw types, heap pollution and varargs
> **In one line:** raw types and unchecked casts turn off the compiler's checks, and the `ClassCastException` then appears far away from the real bug.
>
> **Picture:** a mislabelled jar in the pantry. Someone puts salt in the sugar jar (an unchecked add). Nothing goes wrong until days later, when you bake a cake and it tastes terrible, and by then you have no idea who did it.

```java
List<String> names = new ArrayList<>();                   // a proper List<String>
List raw = names;                                         // raw type: warning "unchecked", but it compiles
raw.add(42);                                              // heap pollution: an Integer inside a List<String>
// ... 500 lines later ...
String s = names.get(0);                                  // ClassCastException HERE, far from the real bug
```
- **Unchecked warnings** (`-Xlint:unchecked`) are the compiler saying "I can no longer guarantee this". Treat them as errors in new code.
- **Finding the culprit:** wrap the list with `Collections.checkedList(names, String.class)` during debugging. It checks each `add` at run time and throws at the **bad add**, not at the later read.
- **Generic varargs:** `static <T> List<T> listOf(T... items)` creates a `T[]` that is really an `Object[]`, so the compiler warns "possible heap pollution". If the method only reads the array and never stores into it or lets it escape, annotate it with `@SafeVarargs` (allowed on constructors and on static, final and private methods), as `List.of` and `Arrays.asList` do.
- **`List<Object>` vs `List<?>` vs raw `List`:** `List<Object>` accepts adds of anything but only `List<Object>` can be assigned to it; `List<?>` accepts any list but no adds; raw `List` accepts everything, with no checks at all. Prefer `List<?>` for "any list, read-only".

## 8. How it works inside: checkcast, bridge methods, and what reflection still sees
> **In one line:** after erasure, `list.get(0)` returns `Object` and javac inserts a `checkcast`; overriding is kept working by synthetic bridge methods; and generic **declarations** survive as metadata that reflection can read.
>
> **Picture:** a parcel depot that strips the labels off parcels before loading the lorry (erasure), but keeps the delivery list in the office (signature metadata). The driver checks each parcel only when it is handed over at the door (`checkcast`).

**1. The cast you don't write.** `static String first(List<String> names) { return names.get(0); }` compiles to (`javap -c`, JDK 21):
```
       2: invokeinterface #7,  2   // InterfaceMethod java/util/List.get:(I)Ljava/lang/Object;
       7: checkcast     #13        // class java/lang/String
      10: areturn
```
`List.get` returns `Object` in the bytecode. The `checkcast` is where a polluted list finally throws `ClassCastException`: at the **read**, not at the bad write.

**2. The method signature still says `List<String>`.** The descriptor used for calls is `(Ljava/util/List;)Ljava/lang/String;`, which is erased, but the class file also keeps a `Signature` attribute with the full generic type, for compilers and reflection.

**3. Run it yourself.**
```java
import java.lang.reflect.*;                                            // Method, Field, ParameterizedType, Type
import java.util.*;                                                     // List, ArrayList, Collections

public class GenericsInside {  // the whole program: GenericsInside
    record Name(String v) implements Comparable<Name> {                 // overrides compareTo(Name)...
        public int compareTo(Name o) { return v.compareTo(o.v); }       // ...so javac adds a bridge compareTo(Object)
    }
    static class NumBox<T extends Number> {                             // bounded type parameter
        T value;                                                        // erases to Number, the bound
        T get() { return value; }                                       // erases to Number get()
    }
    static abstract class TypeRef<T> {                                  // a "super type token"
        final Type type = ((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[0]; // read T from the subclass
    }
    static List<String> names = new ArrayList<>();                      // a generic field

    public static void main(String[] args) throws Exception {  // the program starts here
        List<String> a = new ArrayList<>();                             // two differently parameterized lists...
        List<Integer> b = new ArrayList<>();                            // ...
        System.out.println("same class at run time: " + (a.getClass() == b.getClass())); // true: erasure

        for (Method m : Name.class.getDeclaredMethods())                // every method javac put in Name
            if (m.getName().equals("compareTo"))                        // just the compareTo ones
                System.out.println("compareTo(" + m.getParameterTypes()[0].getSimpleName() + ") bridge=" + m.isBridge()); // the real one and the bridge

        System.out.println("NumBox.get returns " + NumBox.class.getDeclaredMethod("get").getReturnType().getSimpleName()); // Number
        System.out.println("field type kept as: " + GenericsInside.class.getDeclaredField("names").getGenericType()); // full generic type
        System.out.println("token: " + new TypeRef<Map<String, List<Integer>>>() {}.type); // the anonymous subclass remembers T

        List raw = names;                                               // raw alias: the compiler stops checking
        raw.add(42);                                                    // heap pollution: no error here
        try { String s = names.get(0); }                                // the hidden checkcast fails...
        catch (ClassCastException e) { System.out.println("CCE at the READ: " + e.getMessage().split(" \\(")[0]); } // ...far from the bug

        List<String> safe = Collections.checkedList(new ArrayList<>(), String.class); // run-time checked view
        try { ((List) safe).add(42); }                                  // the same bad add...
        catch (ClassCastException e) { System.out.println("checkedList catches the WRITE: " + e.getMessage()); } // ...is caught at once

        Object[] arr = new Integer[1];                                  // covariant arrays compile
        try { arr[0] = "x"; }                                           // the array knows its element type...
        catch (ArrayStoreException e) { System.out.println("ArrayStoreException: " + e.getMessage()); } // ...and checks every store
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
same class at run time: true
compareTo(Name) bridge=false
compareTo(Object) bridge=true
NumBox.get returns Number
field type kept as: java.util.List<java.lang.String>
token: java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>
CCE at the READ: class java.lang.Integer cannot be cast to class java.lang.String
checkedList catches the WRITE: Attempt to insert class java.lang.Integer element into collection with element type class java.lang.String
ArrayStoreException: java.lang.String
```

What the output shows:
- One `ArrayList` class serves every element type.
- `Name` has **two** `compareTo` methods; the `Object` one is the synthetic bridge.
- A bounded `T` erases to its bound (`Number`).
- Declarations keep their full generic types for reflection, which is how JSON libraries know to build a `List<User>`.
- Heap pollution blows up at the read. `checkedList` moves the error to the write, where the bug is.
- Arrays check stores at run time; generics check at compile time.

## 9. Cost summary
> **In one line:** generics cost nothing at run time except the inserted casts and the boxing of primitives.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs.

| Thing | Run-time cost | Notes |
|---|---|---|
| Type checking, inference, wildcards | **zero** | all done by javac |
| Inserted `checkcast` | about free | one type check per read, usually optimised by the JIT |
| Bridge method call | about free | the JIT inlines it |
| Boxing (`List<Integer>`) | real: a 16-byte object per value plus a 4 to 8-byte reference | 10⁶ ints: about 4 MB as `int[]`, about 20 MB as `ArrayList<Integer>` |
| `Collections.checkedList` | one `isInstance` per add | debugging aid |
| Reflection on generic signatures | slow-ish, done once | cache the results |

## 10. Common mistakes
> **In one line:** the generics mistakes that show up in code reviews and interviews, with the fix.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Expecting `List<Integer>` to be a `List<Number>`.** Fix: accept `List<? extends Number>` in the method.
2. **Adding to a `List<? extends T>`.** It's read-only (except `null`). Fix: `List<? super T>` or `List<T>`.
3. **Raw types** (`List list = new ArrayList();`), usually by forgetting `<>`. Fix: always parameterize; turn on `-Xlint:unchecked`.
4. **Wildcards in return types**, which make the result awkward for every caller. Fix: return `List<T>`.
5. **`new T()` or `new T[n]`.** Fix: pass `Supplier<T>` / `Class<T>`, or use `(T[]) new Object[n]` privately.
6. **Overloading by type argument** (`process(List<String>)` and `process(List<Integer>)`): "same erasure". Fix: different names.
7. **`instanceof List<String>`** on an `Object`: doesn't compile ("cannot be safely cast"). Fix: `instanceof List<?>`. Since Java 16 it does compile when the variable is already a `Collection<String>`.
8. **Ignoring unchecked warnings** after a cast like `(List<String>) obj`: the cast checks only `List`. Fix: check elements, or redesign so the cast isn't needed.
9. **`T extends Comparable<T>` where `Comparable<? super T>` is needed**, which rejects subclasses of comparable classes.
10. **`Integer` comparisons with `==`** inside generic code (`a.get(i) == b.get(i)`): it compares references, and fails above 127. Fix: `equals` or `Objects.equals` (Day 7).
11. **`List.remove(int)` vs `remove(Object)`** on a `List<Integer>`: `list.remove(1)` removes **index** 1. Fix: `list.remove(Integer.valueOf(1))`.

## 11. Every-corner checklist (run through it before you say "done")
> **In one line:** run through these corners whenever you write or review generic code.
>
> **Picture:** a pilot's pre-landing checklist: short, boring, and it prevents crashes.

| Corner | What to check | Example |
|---|---|---|
| **Producer or consumer?** | Read only → `extends`; write only → `super`; both → `T` | `copy(List<? super T>, List<? extends T>)` |
| **Empty collection** | `max` / `first` on an empty list | `Collections.max(empty)` throws `NoSuchElementException` |
| **null elements** | `List<?>` accepts `null` adds; `compareTo` on null throws NPE | `Comparator.nullsFirst(...)` |
| **Primitives** | boxing cost and `==` on `Integer` | `List<Integer>` with 10⁶ items |
| **Arrays of generics** | can't create `new T[]` or `new List<String>[]` | `ArrayList` uses `Object[]` |
| **Static context** | no class `T` in static fields or methods | `static <T> ...` |
| **Inference failures** | mixed argument types, empty-list literals, chained calls | add a type witness: `Collections.<String>emptyList()` |
| **Erasure clash** | overloads that erase to the same signature | rename |
| **Raw types from old APIs** | wrap the result once, with a checked conversion | `Collections.checkedList` while debugging |
| **Unchecked casts** | `(T) obj` checks nothing at run time | keep it in one private, documented place |
| **Serialization / JSON** | `List<User>` needs a type token to deserialize | `new TypeReference<List<User>>() {}` |
| **Recursive bounds** | `Enum<E extends Enum<E>>`, self-typed builders | `<T extends Comparable<? super T>>` |

### More corners (checked in the runnable sections below)
- **All 10 rows of the section 5 table** were compiled by javac inside a program; every ✅ and ❌ is right, and `listOfUnknown.add(null)` compiles (13b, trace 1).
- **The inference dry run:** javac gives exactly "incompatible bounds, equality constraints: Integer, lower bounds: Long", and the `List.of(1, 2)` version compiles (13b, trace 2).
- **`instanceof List<String>`** fails on an `Object` but compiles on a `Collection<String>` (Java 16+) (13b, trace 3).
- **A polluted list only throws where a cast is needed:** `Object o = names.get(0)` is fine, `names.get(0).length()` throws (13b, trace 4).
- **Covariant return types** also get a bridge method, not only generic interfaces (13b, trace 5).
- **`Collections.copy`** needs a destination at least as long as the source; it overwrites the front only (13b, trace 6).
- **`list.remove(1)`** on a `List<Integer>` removes index 1, not the value 1 (13b, trace 8).

## 12. Interview questions with answers
> **In one line:** generics questions you'll be asked, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What problem do generics solve?** Compile-time type safety and no casts for code that works with many types. Errors that used to be run-time `ClassCastException`s become compile errors.
2. **What is type erasure?** javac checks the types, then replaces type parameters with their bounds (or Object) and inserts casts. At run time `List<String>` and `List<Integer>` are the same class. It was chosen for backward compatibility.
3. **Why is `List<Integer>` not a subtype of `List<Number>`?** Otherwise you could add a `Double` through the `List<Number>` reference into the Integer list. Generics are invariant; arrays are covariant and check stores at run time (`ArrayStoreException`).
4. **Explain PECS.** Producer Extends, Consumer Super: use `? extends T` for a parameter you read Ts from, and `? super T` for one you write Ts into. Example: `Collections.copy(List<? super T> dest, List<? extends T> src)`.
5. **Difference between `List<?>`, `List<Object>` and `List`?** `List<?>`: any list, read as Object, no adds. `List<Object>`: only a `List<Object>` can be assigned, but you can add anything. Raw `List`: no checking at all (legacy).
6. **Why can't you create `new T()` or `new T[]`?** T is erased, so the run time doesn't know which class to create. Pass a `Class<T>` or `Supplier<T>`, or use `Array.newInstance`.
7. **What is a bridge method?** A synthetic method javac generates so that a class overriding a generic method still overrides it after erasure, for example `compareTo(Object)` that casts and calls `compareTo(Name)`.
8. **Can you overload `void f(List<String>)` and `void f(List<Integer>)`?** No: both erase to `f(List)` ("name clash: same erasure").
9. **What does `<T extends Comparable<? super T>>` mean?** T must be comparable to T or to one of T's supertypes, which lets classes that inherit `compareTo` from a parent qualify.
10. **What is heap pollution?** A parameterized-type variable that refers to an object of a different parameterization, usually through raw types, unchecked casts or generic varargs. It causes `ClassCastException`s far from the cause.
11. **How do frameworks like Jackson know the element type of `List<User>` despite erasure?** Generic types in declarations (fields, method signatures, superclasses) are kept as metadata. A super type token, an anonymous subclass of `TypeReference<List<User>>`, records the full type in its superclass signature.
12. **Can a generic class extend `Exception`?** No. The JVM's catch mechanism needs a concrete class, so generic subclasses of Throwable are forbidden.

13. **Does every read from a polluted `List<String>` throw?** No. javac inserts a cast only where a `String` is needed. `Object o = list.get(0)` and `list.size()` work; `list.get(0).length()` throws (13b, trace 4).
14. **When is `x instanceof List<String>` allowed?** Since Java 16, when the compiler can prove it safe, for example when `x` is a `Collection<String>`. On an `Object` it is an error, "cannot be safely cast" (13b, trace 3).
15. **Besides generics, what else makes javac write a bridge method?** A covariant return type: `Dog self()` overriding `Animal self()` gets a bridge `Animal self()` that calls it (13b, trace 5).
16. **Why can't a method taking `List<?>` do `l.set(0, l.get(0))`?** Each `?` use gets its own capture, so the compiler can't tell the read and the write are the same type. A private `<T>` helper gives it one name (13b, trace 7).
17. **Which element does `Collections.max` return when two are equal?** The first one it saw, because it only replaces on a strictly larger value (13c).

## 13. Scenario-based questions
> **In one line:** real work situations where getting generics right saves bugs or time.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A utility `double total(List<Number> amounts)` can't be called with a `List<BigDecimal>` or `List<Integer>`.** Change it to `List<? extends Number>`, a producer. Then also consider `BigDecimal` precision: summing `doubleValue()` loses money precision, so offer a `BigDecimal`-specific overload or a generic reducer.
2. **A `ClassCastException: Integer cannot be cast to String` appears in a report service, but the list is declared `List<String>`.** Heap pollution: some legacy code wrote into it through a raw type or an unchecked cast. Wrap the list with `Collections.checkedList(list, String.class)` in a test or staging environment to make it fail at the bad write, then fix that code.
3. **A teammate wrote a generic cache with `T[] items = new T[100];` and it doesn't compile.** Use `List<T>`, or `@SuppressWarnings("unchecked") T[] items = (T[]) new Object[100];` kept private and never returned as `T[]` (returning it would throw `ClassCastException` at the caller).
4. **A JSON client returns `List<LinkedHashMap>` instead of `List<Order>`.** The generic type was erased: `mapper.readValue(json, List.class)`. Use `mapper.readValue(json, new TypeReference<List<Order>>() {})`.
5. **You design `sortBy(List<T> items, Comparator<T> cmp)`, and users can't pass a `Comparator<Object>` for a `List<String>`.** Declare `Comparator<? super T>`. A comparator is a consumer of Ts.
6. **Two overloaded methods `save(List<User>)` and `save(List<Order>)` fail to compile.** Same erasure. Rename them (`saveUsers`, `saveOrders`), or make one generic `save(List<? extends Entity>)` if the logic is shared.
7. **A numeric pipeline uses `List<Double>` for 50 million values and runs out of memory.** Boxing costs about 2.5× the memory of `double[]`: a 16-byte `Double` plus a 4-byte reference is 20 bytes per value against 8, so about 1 GB instead of 400 MB (more while the `ArrayList` grows). Use `double[]` or `DoubleStream`, or a primitive collection library.
8. **A repository interface needs "find by id" for many entities with different id types.** `interface Repository<T, ID> { Optional<T> findById(ID id); List<T> findAll(); }` and `class UserRepository implements Repository<User, Long>`. This is exactly how Spring Data's `CrudRepository<T, ID>` works.

9. **"A debug log line `log.debug("first: {}", names.get(0))` works, but the next line `names.get(0).trim()` crashes."**
   The list is polluted. The log call takes an `Object`, so no cast is made; `trim()` needs a `String`, so the hidden cast fails. Find the bad writer with `Collections.checkedList` (13b, trace 4).
10. **"After upgrading to Java 17, a reviewer asks why `if (items instanceof List<String> l)` now compiles."**
    `items` is declared as `Collection<String>`, so the check can't be unsafe. Java 16 allowed this case; on an `Object` it still fails (13b, trace 3).
11. **"A report's sort works with a `Comparator<Object>` for strings, but a teammate's version with `Comparator<CharSequence>` does not compile."**
    Their `sortBy` takes `Comparator<T>`. Change it to `Comparator<? super T>`, like `List.sort` (13b, trace 6).
12. **"A batch job removes the wrong items from a `List<Integer>` of ids."**
    `ids.remove(id)` with an `int` calls `remove(int index)`. Use `ids.remove(Integer.valueOf(id))`, or a `Set<Integer>` (13b, trace 8).

## 13b. Step-by-step traces you can run (JDK 21)
> **In one line:** eight small programs that check the wildcard table, inference, the erasure limits, heap pollution, bridges, PECS and boxing against the real JDK.
>
> **Picture:** a test drive: the rules in the note are the manual, and these runs take the car out on the road to prove them.

Eight small runs. Traces 1, 2, 3 and 7 hand code snippets to the real Java compiler from inside the program (`javax.tools.JavaCompiler`, class files kept in memory, nothing written to disk) and print what it says. The others show erasure, bridge methods, PECS and boxing at run time.

```java
import java.io.*;                                              // ByteArrayOutputStream for in-memory class files
import java.lang.reflect.*;                                    // Method, for the bridge trace
import java.net.URI;                                           // names for in-memory source files
import java.util.*;                                            // lists, sets, comparators
import javax.tools.*;                                          // the compiler, run inside this program

public class Day43Trace {                                      // eight small runs that check the generics rules
    static String compile(String body) {                       // compile one snippet in memory; return "compiles" or the first error
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); // javac as a library
        DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); // collects error messages
        String src = "import java.util.*;\nclass T {\n" + body + "\n}"; // wrap the snippet in a class
        JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) { // source held in a String
            @Override public CharSequence getCharContent(boolean ignore) { return src; } }; // javac asks for the text here
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(dc, null, null)) { // class files go to memory, not disk
            @Override public JavaFileObject getJavaFileForOutput(Location l, String name, JavaFileObject.Kind k, FileObject sib) { // javac asks where to write a .class file
                return new SimpleJavaFileObject(URI.create("mem:///" + name + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream(); } }; } }; // a throwaway buffer
        boolean ok = jc.getTask(null, fm, dc, List.of("-Xlint:none"), null, List.of(file)).call(); // run javac
        if (ok) return "compiles";                             // no errors
        return "error: " + dc.getDiagnostics().get(0).getMessage(Locale.ROOT).split("\n")[0]; // first error, first line
    }
    static String reason(String body) {                        // the "reason:" part of javac's message, joined on one line
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>(); String src = "import java.util.*;\nclass T {\n" + body + "\n}"; // same set-up as compile()
        JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) { @Override public CharSequence getCharContent(boolean ignore) { return src; } }; // source held in a String
        JavaFileManager fm = new ForwardingJavaFileManager<>(jc.getStandardFileManager(dc, null, null)) { @Override public JavaFileObject getJavaFileForOutput(Location l, String name, JavaFileObject.Kind k, FileObject sib) { return new SimpleJavaFileObject(URI.create("mem:///" + name + k.extension), k) { @Override public OutputStream openOutputStream() { return new ByteArrayOutputStream(); } }; } }; // class files to memory
        if (jc.getTask(null, fm, dc, List.of("-Xlint:none"), null, List.of(file)).call()) return "compiles"; // no error at all
        String msg = dc.getDiagnostics().get(0).getMessage(Locale.ROOT); int at = msg.indexOf("reason:"); return (at < 0 ? msg : msg.substring(at)).replaceAll("\\s+", " ").trim(); // keep the reason
    }
    static final String VARS = "List<Integer> listOfInteger = null; List<Number> listOfNumber = null; List<? extends Number> listExtendsNumber = null; List<? super Number> listSuperNumber = null; List<? extends Integer> listExtendsInteger = null; List<? super Integer> listSuperInteger = null; Integer[] integerArray = null; List<?> listOfUnknown = null; Integer anInteger = 1; Object anObject = 1;"; // the variables the section 5 table uses
    static <T> T firstOrDefault(List<T> list, T fallback) { return list.isEmpty() ? fallback : list.get(0); } // from section 3
    record Name(String v) implements Comparable<Name> { public int compareTo(Name o) { return v.compareTo(o.v); } } // javac adds a bridge
    static class Animal { Animal self() { return this; } }     // a parent method
    static class Dog extends Animal { @Override Dog self() { return this; } } // a covariant return also needs a bridge
    static <T> void swapHelper(List<T> list) { T first = list.get(0); list.set(0, list.get(1)); list.set(1, first); } // captures the unknown type

    @SuppressWarnings({"unchecked", "rawtypes"})               // traces 4 and 5 pollute a list on purpose
    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: the section 5 table, checked by javac"); // header
        String[] stmts = {"List<Number> d = listOfInteger;", "List<? extends Number> d = listOfInteger;", "List<? super Integer> d = listOfNumber;", "listExtendsNumber.add(anInteger);", "listSuperNumber.add(anInteger);", "Number n = listExtendsInteger.get(0);", "Integer i = listSuperInteger.get(0);", "Object o = listSuperInteger.get(0);", "Number[] a = integerArray;", "listOfUnknown.add(anObject);", "listOfUnknown.add(null);"}; // the rows, plus the null add
        for (String s : stmts) System.out.println("  " + s + " -> " + compile("void f() { " + VARS + " " + s + " }").replaceAll("\\s+", " ")); // one line each

        System.out.println("Trace 2: the section 3 inference dry run"); // header
        String fod = "static <T> T firstOrDefault(List<T> list, T fallback) { return list.isEmpty() ? fallback : list.get(0); } "; // the method again
        System.out.println("  firstOrDefault(li, 0L) with li a List<Integer> -> " + compile(fod + "void f(List<Integer> li) { firstOrDefault(li, 0L); }")); // the headline
        System.out.println("    " + reason(fod + "void f(List<Integer> li) { firstOrDefault(li, 0L); }")); // and the reason javac gives
        System.out.println("  firstOrDefault(List.of(1, 2), 0L) -> " + compile(fod + "void f() { Object x = firstOrDefault(List.of(1, 2), 0L); }")); // compiles
        System.out.println("  at run time: firstOrDefault(List.of(1, 2), 0L) = " + firstOrDefault(List.of(1, 2), 0L) + ", firstOrDefault(List.of(), 0L) = " + firstOrDefault(List.of(), 0L) + " (" + firstOrDefault(List.of(), 0L).getClass().getSimpleName() + ")"); // what comes back

        System.out.println("Trace 3: the section 6 'you can't' table, checked by javac"); // header
        String[][] rows = {{"new T()", "static class B<X> { X make() { return new X(); } }"}, {"new T[n]", "static class B<X> { X[] make(int n) { return new X[n]; } }"}, {"(T[]) new Object[n]", "static class B<X> { @SuppressWarnings(\"unchecked\") X[] a = (X[]) new Object[4]; }"}, // rows
            {"new List<String>[10]", "Object a = new List<String>[10];"}, {"Object x instanceof List<String>", "boolean f(Object x) { return x instanceof List<String>; }"}, {"Collection<String> c instanceof List<String>", "boolean f(Collection<String> c) { return c instanceof List<String>; }"}, // the instanceof pair
            {"generic exception class", "static class E<X> extends Exception {}"}, {"static T field", "static class B<X> { static X shared; }"}, {"overload f(List<String>) and f(List<Integer>)", "void f(List<String> a) {} void f(List<Integer> b) {}"}, {"List<int>", "List<int> a;"}}; // more rows
        for (String[] r : rows) System.out.println("  " + r[0] + " -> " + compile(r[1])); // one line each

        System.out.println("Trace 4: heap pollution: which reads throw?"); // header
        List<String> names = new ArrayList<>(); ((List) names).add(42); // an Integer inside a List<String>
        String[] how = {"Object o = names.get(0)", "names.size()", "String.valueOf((Object) names.get(0))", "somePrintStream.print(names.get(0)) [print(String) is chosen]", "names.get(0).length()", "String s = names.get(0)"}; // six reads
        for (int k = 0; k < how.length; k++) { String res; try { switch (k) { case 0 -> { Object o = names.get(0); res = "no cast, fine: " + o; } case 1 -> res = "fine: " + names.size(); case 2 -> res = "fine: " + String.valueOf((Object) names.get(0)); case 3 -> { PrintStream ps = new PrintStream(new ByteArrayOutputStream()); ps.print(names.get(0)); res = "fine"; } case 4 -> res = "fine: " + names.get(0).length(); default -> { String s = names.get(0); res = "fine: " + s; } } } catch (ClassCastException e) { res = "ClassCastException"; } System.out.println("  " + how[k] + " -> " + res); } // only reads that need a String cast fail

        System.out.println("Trace 5: bridge methods");       // header
        for (Class<?> c : new Class<?>[]{Name.class, Dog.class}) for (Method m : c.getDeclaredMethods()) if (m.getName().equals("compareTo") || m.getName().equals("self")) System.out.println("  " + c.getSimpleName() + "." + m.getName() + "(" + (m.getParameterCount() == 0 ? "" : m.getParameterTypes()[0].getSimpleName()) + ") returns " + m.getReturnType().getSimpleName() + ", bridge=" + m.isBridge()); // real and bridge
        try { Comparable raw = new Name("a"); raw.compareTo("b"); } catch (ClassCastException e) { System.out.println("  raw compareTo(\"b\") -> ClassCastException thrown in " + e.getStackTrace()[0].getMethodName() + " (the bridge's cast)"); } // the bridge casts

        System.out.println("Trace 6: PECS in the JDK");      // header
        List<Object> dest = new ArrayList<>(List.of("x", "y", "z", "w")); List<Integer> src = List.of(1, 2, 3); Collections.copy(dest, src); // dest consumes, src produces
        System.out.println("  Collections.copy(List<Object> [x, y, z, w], List<Integer> [1, 2, 3]) -> " + dest); // overwrites the front only
        try { Collections.copy(new ArrayList<Object>(List.of("x")), src); } catch (IndexOutOfBoundsException e) { System.out.println("  copy into a shorter list -> " + e.getMessage()); } // dest must be big enough
        List<String> words = new ArrayList<>(List.of("pear", "fig", "banana")); Comparator<Object> byText = Comparator.comparing(Object::toString); words.sort(byText.thenComparing(Comparator.comparingInt(o -> o.toString().length()))); // a Comparator<Object> sorts Strings
        System.out.println("  List<String>.sort(Comparator<Object>) -> " + words); // Comparator<? super String>

        System.out.println("Trace 7: wildcard capture, checked by javac"); // header
        System.out.println("  void f(List<?> l) { l.set(0, l.get(0)); } -> " + compile("void f(List<?> l) { l.set(0, l.get(0)); }").replaceAll("\\s+", " ")); // capture#1 vs capture#2
        System.out.println("  with a private <T> helper -> " + compile("void f(List<?> l) { h(l); } <X> void h(List<X> l) { l.set(0, l.get(0)); }")); // the helper names the type
        List<?> any = new ArrayList<>(List.of("a", "b", "c")); swapHelper(any); System.out.println("  swapFirstTwo([a, b, c]) -> " + any); // it runs

        System.out.println("Trace 8: boxing traps in generic code"); // header
        List<Integer> a = List.of(127, 128), b = new ArrayList<>(List.of(127, 128)); // equal values in two lists
        System.out.println("  a.get(0) == b.get(0) (127): " + (a.get(0) == b.get(0)) + ", a.get(1) == b.get(1) (128): " + (a.get(1) == b.get(1)) + ", equals: " + a.get(1).equals(b.get(1))); // the cache covers -128..127
        List<Integer> nums = new ArrayList<>(List.of(5, 3, 1)); nums.remove(1); List<Integer> nums2 = new ArrayList<>(List.of(5, 3, 1)); nums2.remove(Integer.valueOf(1)); // index vs value
        System.out.println("  [5, 3, 1].remove(1) -> " + nums + ", remove(Integer.valueOf(1)) -> " + nums2); // different methods
    }
}
```
```text
Trace 1: the section 5 table, checked by javac
  List<Number> d = listOfInteger; -> error: incompatible types: java.util.List<java.lang.Integer> cannot be converted to java.util.List<java.lang.Number>
  List<? extends Number> d = listOfInteger; -> compiles
  List<? super Integer> d = listOfNumber; -> compiles
  listExtendsNumber.add(anInteger); -> error: incompatible types: java.lang.Integer cannot be converted to capture#1 of ? extends java.lang.Number
  listSuperNumber.add(anInteger); -> compiles
  Number n = listExtendsInteger.get(0); -> compiles
  Integer i = listSuperInteger.get(0); -> error: incompatible types: capture#1 of ? super java.lang.Integer cannot be converted to java.lang.Integer
  Object o = listSuperInteger.get(0); -> compiles
  Number[] a = integerArray; -> compiles
  listOfUnknown.add(anObject); -> error: incompatible types: java.lang.Object cannot be converted to capture#1 of ?
  listOfUnknown.add(null); -> compiles
Trace 2: the section 3 inference dry run
  firstOrDefault(li, 0L) with li a List<Integer> -> error: method firstOrDefault in class T cannot be applied to given types;
    reason: inference variable T has incompatible bounds equality constraints: java.lang.Integer lower bounds: java.lang.Long
  firstOrDefault(List.of(1, 2), 0L) -> compiles
  at run time: firstOrDefault(List.of(1, 2), 0L) = 1, firstOrDefault(List.of(), 0L) = 0 (Long)
Trace 3: the section 6 'you can't' table, checked by javac
  new T() -> error: unexpected type
  new T[n] -> error: generic array creation
  (T[]) new Object[n] -> compiles
  new List<String>[10] -> error: generic array creation
  Object x instanceof List<String> -> error: java.lang.Object cannot be safely cast to java.util.List<java.lang.String>
  Collection<String> c instanceof List<String> -> compiles
  generic exception class -> error: a generic class may not extend java.lang.Throwable
  static T field -> error: non-static type variable X cannot be referenced from a static context
  overload f(List<String>) and f(List<Integer>) -> error: name clash: f(java.util.List<java.lang.Integer>) and f(java.util.List<java.lang.String>) have the same erasure
  List<int> -> error: unexpected type
Trace 4: heap pollution: which reads throw?
  Object o = names.get(0) -> no cast, fine: 42
  names.size() -> fine: 1
  String.valueOf((Object) names.get(0)) -> fine: 42
  somePrintStream.print(names.get(0)) [print(String) is chosen] -> ClassCastException
  names.get(0).length() -> ClassCastException
  String s = names.get(0) -> ClassCastException
Trace 5: bridge methods
  Name.compareTo(Name) returns int, bridge=false
  Name.compareTo(Object) returns int, bridge=true
  Dog.self() returns Dog, bridge=false
  Dog.self() returns Animal, bridge=true
  raw compareTo("b") -> ClassCastException thrown in compareTo (the bridge's cast)
Trace 6: PECS in the JDK
  Collections.copy(List<Object> [x, y, z, w], List<Integer> [1, 2, 3]) -> [1, 2, 3, w]
  copy into a shorter list -> Source does not fit in dest
  List<String>.sort(Comparator<Object>) -> [banana, fig, pear]
Trace 7: wildcard capture, checked by javac
  void f(List<?> l) { l.set(0, l.get(0)); } -> error: incompatible types: java.lang.Object cannot be converted to capture#1 of ?
  with a private <T> helper -> compiles
  swapFirstTwo([a, b, c]) -> [b, a, c]
Trace 8: boxing traps in generic code
  a.get(0) == b.get(0) (127): true, a.get(1) == b.get(1) (128): false, equals: true
  [5, 3, 1].remove(1) -> [5, 1], remove(Integer.valueOf(1)) -> [5, 3]
```
**What to notice:**
- Trace 1: javac agrees with every row of the section 5 table. Its errors name the unknown type `capture#1 of ? extends Number`.
- Trace 2: the headline is "cannot be applied to given types"; the reason line is the incompatible-bounds message. With an empty list the result is the `Long` fallback.
- Trace 3: all the "you can't" rows fail, `(T[]) new Object[n]` compiles (with a warning), and `instanceof List<String>` depends on the variable's type.
- Trace 4: the list holds an `Integer`, yet three reads work. Only reads that need a `String` hit the hidden cast.
- Trace 5: `Name` and `Dog` each have two methods with the same name; the extra one is the bridge. A raw call with a `String` fails inside the bridge's cast.
- Trace 6: `Collections.copy` takes a `List<Object>` destination and a `List<Integer>` source, exactly PECS.
- Trace 7: the capture error goes away as soon as a helper names the type.
- Trace 8: `==` on `Integer` works for 127 and fails for 128; `remove(1)` and `remove(Integer.valueOf(1))` remove different elements.

## 13c. More built-ins, rebuilt and checked (JDK 21)
> **In one line:** six generic library methods, each written in simple code with the same signature and compared with the JDK on 500 random cases.
>
> **Picture:** taking a toy apart and building your own copy: if yours behaves the same every time, you understand how it works.

Section 8 looked inside the cast, the bridge and the signature metadata. Here are the generic library methods the note and its practice set use, each rebuilt with the same signature and compared with the JDK on 500 random cases, including nulls, ties and a destination that is too short.

```java
import java.util.*;                                            // collections and comparators

public class Day43Builtins {                                   // generic built-ins Day 43 relies on, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(4343);                      // fixed seed
    static <T extends Comparable<? super T>> T myMax(Collection<? extends T> c) { Iterator<? extends T> it = c.iterator(); T best = it.next(); while (it.hasNext()) { T x = it.next(); if (x.compareTo(best) > 0) best = x; } return best; } // Collections.max: first of the largest
    static <T> void myCopy(List<? super T> dest, List<? extends T> src) { if (src.size() > dest.size()) throw new IndexOutOfBoundsException("Source does not fit in dest"); for (int i = 0; i < src.size(); i++) dest.set(i, src.get(i)); } // Collections.copy
    static <E> boolean myCheckedAdd(List<E> list, Class<E> type, Object o) { if (o != null && !type.isInstance(o)) throw new ClassCastException("Attempt to insert " + o.getClass() + " element into collection with element type " + type); @SuppressWarnings("unchecked") E e = (E) o; return list.add(e); } // checkedList's add
    static <T> int myNullsFirst(Comparator<? super T> c, T a, T b) { if (a == null) return b == null ? 0 : -1; if (b == null) return 1; return c.compare(a, b); } // Comparator.nullsFirst
    static int myFrequency(Collection<?> c, Object o) { int n = 0; for (Object x : c) if (Objects.equals(x, o)) n++; return n; } // Collections.frequency
    static <E> void mySwap(List<E> l, int i, int j) { l.set(i, l.set(j, l.get(i))); } // Collections.swap: set returns the old value

    static List<Integer> randList(int maxLen, boolean nulls) { List<Integer> l = new ArrayList<>(); int n = rnd.nextInt(maxLen + 1); for (int i = 0; i < n; i++) l.add(nulls && rnd.nextInt(5) == 0 ? null : rnd.nextInt(21) - 10); return l; } // small values, so ties happen

    public static void main(String[] args) {                   // 500 random cases per built-in
        int mx = 0, cp = 0, ck = 0, nf = 0, fr = 0, sw = 0, T = 500, ties = 0; // agreements, and how often max had a tie
        for (int t = 0; t < T; t++) {                          // one round
            List<Integer> l = randList(8, false); if (l.isEmpty()) l.add(0); Integer jm = Collections.max(l), mm = myMax(l); if (jm == mm) mx++; if (Collections.frequency(l, jm) > 1) ties++; // same object, not just the same value
            List<Integer> src = randList(6, false); List<Number> d1 = new ArrayList<>(Collections.nCopies(rnd.nextInt(7), (Number) 99)), d2 = new ArrayList<>(d1); String r1, r2; // dest may be too short
            try { Collections.copy(d1, src); r1 = d1.toString(); } catch (IndexOutOfBoundsException e) { r1 = e.getMessage(); } try { myCopy(d2, src); r2 = d2.toString(); } catch (IndexOutOfBoundsException e) { r2 = e.getMessage(); } if (r1.equals(r2)) cp++; // copy
            Object o = switch (rnd.nextInt(4)) { case 0 -> "s"; case 1 -> 7; case 2 -> null; default -> 2.5; }; List<String> real = Collections.checkedList(new ArrayList<>(), String.class); List<String> mine = new ArrayList<>(); String c1, c2; // one add of a random type
            try { @SuppressWarnings({"unchecked", "rawtypes"}) boolean b = ((List) real).add(o); c1 = "added " + real; } catch (ClassCastException e) { c1 = e.getMessage(); } try { myCheckedAdd(mine, String.class, o); c2 = "added " + mine; } catch (ClassCastException e) { c2 = e.getMessage(); } if (c1.equals(c2)) ck++; // checkedList
            List<Integer> n1 = randList(8, true), n2 = new ArrayList<>(n1); n1.sort(Comparator.nullsFirst(Comparator.<Integer>naturalOrder())); n2.sort((a, b) -> myNullsFirst(Comparator.<Integer>naturalOrder(), a, b)); if (n1.equals(n2)) nf++; // nullsFirst
            List<Integer> f = randList(10, true); Integer q = rnd.nextBoolean() ? null : rnd.nextInt(21) - 10; if (Collections.frequency(f, q) == myFrequency(f, q)) fr++; // frequency, null-aware
            List<Integer> s1 = randList(6, true); if (s1.size() < 1) s1.add(1); List<Integer> s2 = new ArrayList<>(s1); int i = rnd.nextInt(s1.size()), j = rnd.nextInt(s1.size()); Collections.swap(s1, i, j); mySwap(s2, i, j); if (s1.equals(s2)) sw++; // swap, also i == j
        }
        System.out.println("Collections.max (same object): " + mx + "/" + T + " (" + ties + " had a tie for the largest)"); // results
        System.out.println("Collections.copy: " + cp + "/" + T); // results
        System.out.println("Collections.checkedList add: " + ck + "/" + T); // results
        System.out.println("Comparator.nullsFirst sort: " + nf + "/" + T); // results
        System.out.println("Collections.frequency: " + fr + "/" + T); // results
        System.out.println("Collections.swap: " + sw + "/" + T); // results
        List<Integer> big = new ArrayList<>(List.of(1000, 1000)); System.out.println("max of [new 1000, new 1000] is the first one: " + (Collections.max(big) == big.get(0))); // ties keep the first
    }
}
```
```text
Collections.max (same object): 500/500 (49 had a tie for the largest)
Collections.copy: 500/500
Collections.checkedList add: 500/500
Comparator.nullsFirst sort: 500/500
Collections.frequency: 500/500
Collections.swap: 500/500
max of [new 1000, new 1000] is the first one: true
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Collections.max(c)` | walks the iterator and keeps the first of the largest; `<T extends Object & Comparable<? super T>>` | O(n) | O(1) |
| `Collections.copy(dest, src)` | throws `IndexOutOfBoundsException("Source does not fit in dest")` if src is longer, else `dest.set(i, src.get(i))` | O(n) | O(1) |
| `Collections.checkedList(l, type)` | a wrapper whose `add` calls `type.isInstance` first (null is allowed) | O(1) per add | O(1) |
| `Comparator.nullsFirst(c)` | nulls before everything, then `c` | O(1) per compare | O(1) |
| `Collections.frequency(c, o)` | counts with `equals` (or `== null` for a null `o`) | O(n) | O(1) |
| `Collections.swap(l, i, j)` | `l.set(i, l.set(j, l.get(i)))`: `set` returns the old value | O(1) for `ArrayList` | O(1) |

**Worth remembering:** the real `Collections.max` signature is `<T extends Object & Comparable<? super T>>`. The extra `Object &` makes the erased return type `Object`, as it was before generics, so old compiled code kept working.

## 14. Practice tasks (LeetCode-style and coding exercises)
> **In one line:** exercises that make generic signatures automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Write `static <T extends Comparable<? super T>> T max(Collection<? extends T> c)` and test it with `List<Integer>`, `Set<String>` and a subclass of a comparable class.
2. Write a generic `Pair<A, B>` record with `static <A, B> Pair<A, B> of(A a, B b)`, and sort a `List<Pair<String, Integer>>` by the second value, then the first.
3. Implement a generic `ArrayStack<E>` backed by `E[]` (the `(E[]) new Object[n]` trick), with resizing.
4. Write `static <T> void copy(List<? super T> dst, List<? extends T> src)` and explain each wildcard.
5. Use a super type token to print the full generic type of `Map<String, List<Integer>>` at run time.
6. The [Day 43 practice set](day-43-practice-problems.md): 10 problems, including one checked against javac itself.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- **Generic class** `class Box<T>`; **generic method** `static <T> T f(...)`; the diamond `<>` infers the arguments; no primitives as type arguments.
- **Bounds:** `<T extends A & B>` (a class first); erasure uses the first bound; `super` only for wildcards.
- **Invariance:** `List<Integer>` is not a `List<Number>`; arrays are covariant and throw `ArrayStoreException`.
- **PECS:** read from `? extends T`, write into `? super T`, both → `T`; no wildcards in return types; `Comparator<? super T>`.
- **Erasure:** T → bound/Object plus `checkcast`; no `new T()`, `new T[]`, `instanceof List<String>` on an `Object`, static T, overloads with the same erasure, or generic exceptions; bridge methods keep overriding working.
- **Safety:** raw types and unchecked casts cause heap pollution that fails later at a read; use `checkedList` to find the writer; `@SafeVarargs` for read-only generic varargs.

---

**Next:** [Day 43 practice problems](day-43-practice-problems.md), then [Day 44: the Collections Framework](day-44-collections-framework.md).
