# Backend Day 50: Generics, Reflection and Annotations: how frameworks see your code (type erasure shown at run time, heap pollution that blew up one line after the bad insert, the generic types that reflection can still read and the super type token trick, a bridge method the compiler added, nine snippets compiled in memory with the JDK's compiler to show PECS and generic-array rules, a validator, a JSON writer and a constructor-injection container written with reflection, a JDK proxy that started 0 transactions for 5 self-calls, and the cost of a reflective call measured against a direct call, a MethodHandle and LambdaMetafactory)

**Goal:**
- Understand what generics are at compile time and what is left of them at run time, so `ClassCastException` far from its cause, `TypeReference`, and "can't create a generic array" stop being mysteries.
- Know how Spring, Jackson, Hibernate and JUnit read your classes: reflection to find constructors, fields and annotations; proxies to wrap your beans; method handles or generated code to call you fast.
- Ready for: "What is type erasure?", "Explain PECS", "Why does `@Transactional` not work when I call the method from the same class?", "How does Jackson know the element type of a `List<Order>`?", "Is reflection slow?", "What does `@Retention` do?", "How does dependency injection pick a constructor?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK. Spring, Jackson and Hibernate were **not run**; what they do is described as I know it.
- `Erasure` compiles nine small snippets **in memory with the JDK's own compiler** (`javax.tools.ToolProvider`), so every "this does not compile" below is a real compiler message, not my memory.
- `Erasure` and `Frameworks` print the same output every run; each gave the same md5 on 3 runs. `ReflectTimed` is timed; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Three things a run showed me:**
  - **Heap pollution fails late, in the wrong place.** A raw `List` let `42` into a `List<String>` with only a warning; the `ClassCastException` came on the line that read it. `Collections.checkedList` refused the same insert immediately.
  - **The proxy didn't see self-calls.** `proxy.placeAll(5)` called `this.place(i)` 5 times and started **0** transactions; calling through the proxy started 5. This is the `@Transactional` surprise, rebuilt in 30 lines.
  - **Reflection was slower, but not by much in absolute terms:** Method.invoke took 1.77–2.22 ns per call against 0.25 ns for a direct call (where the JIT inlined the call into the loop, so 0.25 ns is mostly loop cost). A `MethodHandle` in a `static final` field and a `LambdaMetafactory` lambda were both as fast as the direct call; the same handle in a plain field was 1.72–2.08 ns.
- Builds on backend [Day 9](day-09-spring-boot-ioc-di.md) (IoC and DI), [Day 12](day-12-beans-and-proxies.md) (beans and proxies), [Day 13](day-13-validation-and-errors.md) (validation), [Day 34](day-34-java-memory-model-concurrency.md) (the JIT and memory model).

---

## 1. Simple explanation
> **In one line:** generics are checked by the compiler and then mostly erased; frameworks recover what they need from declarations, annotations and reflection.
>
> **Picture:** a parcel labelled "books only". The sorting machine (the compiler) checks the label when you pack it; the van (the JVM) just sees a parcel. A note glued to the shelf (a field's declared type) still says "books", and anyone can read it later.

| You write | The compiler checks | At run time there is | Who reads it later |
|---|---|---|---|
| `List<String> names` | only `String`s go in, a `String` comes out | an `ArrayList` of `Object` references; casts inserted where you read | reflection can read the field's declared type |
| `@NotBlank String name` | that the annotation exists and fits the target | an annotation object, if `@Retention(RUNTIME)` | a validator, through reflection |
| `@Transactional void place()` | nothing special | your class, wrapped by a proxy at startup | the proxy, on calls that pass through it |
| `new TypeReference<List<Order>>() {}` | a subclass with a concrete type argument | an anonymous class whose superclass keeps `List<Order>` | Jackson, to know the element type |

## 2. Key definitions
> **In one line:** the words you need for this topic.
>
> **Picture:** the label on each drawer.

| Term | Meaning |
|---|---|
| Type parameter / argument | `T` in `class Box<T>` / `String` in `Box<String>` |
| Type erasure | the compiler removes type arguments and replaces `T` by its bound (`Object`, or `Comparable` for `T extends Comparable<T>`), inserting casts |
| Raw type | using `List` without `<...>`; switches off checking (warnings only) |
| Heap pollution | a variable of type `List<String>` refers to a list that holds a non-`String` |
| Wildcard | `?`: `List<?>` (unknown), `List<? extends Number>` (some subtype), `List<? super Integer>` (some supertype) |
| PECS | "Producer extends, consumer super": read from `? extends`, write to `? super` |
| Invariance | `List<Integer>` is **not** a `List<Number>`, even though `Integer` is a `Number` |
| Reifiable type | a type fully known at run time: `String`, `List<?>`, `int[]`, raw `List`; `List<String>` is not reifiable |
| Bridge method | a synthetic method the compiler adds so erased signatures still override (`compareTo(Object)` calling `compareTo(Box)`) |
| Super type token | a subclass like `new TypeRef<Map<String, Integer>>() {}` whose generic superclass keeps the type argument |
| Reflection | inspecting and calling classes, constructors, methods and fields at run time (`java.lang.reflect`) |
| Retention | how long an annotation lives: `SOURCE` (compiler only), `CLASS` (class file, the default), `RUNTIME` (readable by reflection) |
| `@Inherited` | a class annotation that subclasses also report; not for interfaces, not for methods |
| Dynamic proxy | an object created at run time that implements interfaces and sends every call to an `InvocationHandler` |
| `MethodHandle` | a typed, directly executable reference to a method (`java.lang.invoke`); the JIT can inline it when it's a constant |
| `LambdaMetafactory` | the bootstrap that lambdas use; can build an interface implementation that calls a given method |

## 3. Erasure, heap pollution and what reflection still sees
> **In one line:** at run time a `List<String>` is just a list; only declarations remember the type arguments.
>
> **Picture:** the parcel van that only sees parcels, and the shelf note that still says "books".

```java
import java.lang.reflect.*;
import java.util.*;
import javax.tools.*;
import java.net.URI;

public class Erasure {
    static Map<String, List<Integer>> scores = new HashMap<>();                  // the field's generic type stays in the class file
    static abstract class TypeRef<T> {                                           // the "super type token" trick (Jackson's TypeReference, Spring's ParameterizedTypeReference)
        final Type type = ((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[0];
    }
    static class Box implements Comparable<Box> { final int v; Box(int v) { this.v = v; } public int compareTo(Box o) { return Integer.compare(v, o.v); } }
    static <T> List<T> emptyOf(Class<T> type) { return new ArrayList<>(); }

    // compile a snippet in memory with the JDK's own compiler and return its first error, or "compiles"
    static String compile(String body) {
        String src = "import java.util.*; class S { void f() { " + body + " } }";
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>();
        JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///S.java"), JavaFileObject.Kind.SOURCE) { public CharSequence getCharContent(boolean b) { return src; } };
        StandardJavaFileManager fm = jc.getStandardFileManager(dc, null, null);
        boolean ok = jc.getTask(null, new ForwardingJavaFileManager<>(fm) {
            public JavaFileObject getJavaFileForOutput(Location l, String c, JavaFileObject.Kind k, FileObject s) {
                return new SimpleJavaFileObject(URI.create("mem:///" + c + ".class"), k) { public java.io.OutputStream openOutputStream() { return new java.io.ByteArrayOutputStream(); } }; }
        }, dc, List.of("-Xlint:unchecked", "-proc:none"), null, List.of(file)).call();
        List<String> msgs = new ArrayList<>();
        for (Diagnostic<?> d : dc.getDiagnostics()) msgs.add(d.getKind() + ": " + d.getMessage(Locale.ROOT).split("\n")[0]);
        return (ok ? "compiles" : "does not compile") + (msgs.isEmpty() ? "" : " | " + msgs.get(0));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] a) throws Exception {
        System.out.println("1) erasure: one class at run time");
        List<String> s = new ArrayList<>(); List<Integer> i = new ArrayList<>();
        System.out.println("  List<String> and List<Integer> have the same class: " + (s.getClass() == i.getClass()) + " (" + s.getClass().getName() + ")");
        System.out.println("  emptyOf(String.class) needs the Class object because T is gone at run time: " + emptyOf(String.class));
        System.out.println("2) heap pollution: a raw type lets an Integer into a List<String>; the error appears later, elsewhere");
        List raw = s; raw.add(42);                                               // only an unchecked warning
        System.out.println("  size " + s.size() + ", s.get(0) as Object: " + ((List<?>) s).get(0));
        try { String first = s.get(0); System.out.println(first); } catch (ClassCastException e) { System.out.println("  String first = s.get(0) -> ClassCastException: " + e.getMessage().replaceAll(" \\(.*", "")); }
        System.out.println("  safe copy with a check at insert time: " + Collections.checkedList(new ArrayList<String>(), String.class).getClass().getSimpleName());
        try { List<String> c = Collections.checkedList(new ArrayList<>(), String.class); ((List) c).add(42); } catch (ClassCastException e) { System.out.println("  checkedList refused the Integer at once: " + e.getMessage()); }
        System.out.println("3) what reflection still sees");
        System.out.println("  field scores, raw type:     " + Erasure.class.getDeclaredField("scores").getType().getName());
        System.out.println("  field scores, generic type: " + Erasure.class.getDeclaredField("scores").getGenericType());
        Type t = new TypeRef<Map<String, List<Integer>>>() {}.type;
        System.out.println("  TypeRef<Map<String, List<Integer>>>: " + t + " (a " + t.getClass().getInterfaces()[0].getSimpleName() + ")");
        System.out.println("  a local List<String>'s object: no trace; only declarations (fields, methods, superclasses) keep type arguments");
        System.out.println("4) bridge methods the compiler added to Box implements Comparable<Box>:");
        List<String> ms = new ArrayList<>();
        for (Method m : Box.class.getDeclaredMethods()) ms.add("  " + m.getName() + "(" + m.getParameterTypes()[0].getSimpleName() + ")" + (m.isBridge() ? " bridge, synthetic=" + m.isSynthetic() : ""));
        Collections.sort(ms); ms.forEach(System.out::println);
        System.out.println("5) the compiler's verdicts (compiled in memory with javax.tools):");
        String[][] snippets = {
            {"List<? extends Number> xs = new ArrayList<Integer>(); xs.add(1);", "add to ? extends"},
            {"List<? extends Number> xs = new ArrayList<Integer>(); Number n = xs.isEmpty() ? null : xs.get(0);", "read from ? extends"},
            {"List<? super Integer> xs = new ArrayList<Number>(); xs.add(1);", "add to ? super"},
            {"List<? super Integer> xs = new ArrayList<Number>(); Integer n = xs.get(0);", "read Integer from ? super"},
            {"List<Number> xs = new ArrayList<Integer>();", "List<Number> = ArrayList<Integer>"},
            {"List<String>[] arr = new List<String>[3];", "generic array creation"},
            {"List<?>[] arr = new List<?>[3];", "array of List<?>"},
            {"Object o = new ArrayList<String>(); boolean b = o instanceof List<String>;", "instanceof List<String> from Object"},
            {"List raw = new ArrayList(); raw.add(1); List<String> ls = raw;", "raw to generic"},
        };
        for (String[] sn : snippets) System.out.printf("  %-38s %s%n", sn[1], compile(sn[0]));
    }
}
```

Real output (JDK 21):

```text
1) erasure: one class at run time
  List<String> and List<Integer> have the same class: true (java.util.ArrayList)
  emptyOf(String.class) needs the Class object because T is gone at run time: []
2) heap pollution: a raw type lets an Integer into a List<String>; the error appears later, elsewhere
  size 1, s.get(0) as Object: 42
  String first = s.get(0) -> ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String
  safe copy with a check at insert time: CheckedRandomAccessList
  checkedList refused the Integer at once: Attempt to insert class java.lang.Integer element into collection with element type class java.lang.String
3) what reflection still sees
  field scores, raw type:     java.util.Map
  field scores, generic type: java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>
  TypeRef<Map<String, List<Integer>>>: java.util.Map<java.lang.String, java.util.List<java.lang.Integer>> (a ParameterizedType)
  a local List<String>'s object: no trace; only declarations (fields, methods, superclasses) keep type arguments
4) bridge methods the compiler added to Box implements Comparable<Box>:
  compareTo(Box)
  compareTo(Object) bridge, synthetic=true
5) the compiler's verdicts (compiled in memory with javax.tools):
  add to ? extends                       does not compile | ERROR: incompatible types: int cannot be converted to capture#1 of ? extends java.lang.Number
  read from ? extends                    compiles
  add to ? super                         compiles
  read Integer from ? super              does not compile | ERROR: incompatible types: capture#1 of ? super java.lang.Integer cannot be converted to java.lang.Integer
  List<Number> = ArrayList<Integer>      does not compile | ERROR: incompatible types: java.util.ArrayList<java.lang.Integer> cannot be converted to java.util.List<java.lang.Number>
  generic array creation                 does not compile | ERROR: generic array creation
  array of List<?>                       compiles
  instanceof List<String> from Object    does not compile | ERROR: java.lang.Object cannot be safely cast to java.util.List<java.lang.String>
  raw to generic                         compiles | MANDATORY_WARNING: unchecked call to add(E) as a member of the raw type java.util.List
```

- **One class:** `List<String>` and `List<Integer>` are both `java.util.ArrayList` at run time. That's why `emptyOf(Class<T> type)` style APIs take a `Class` object: inside the method `T` is just `Object`.
- **Heap pollution, step by step:** `List raw = s;` (no check, raw type) → `raw.add(42)` (unchecked warning only) → `s.size()` is 1 → reading it as `Object` prints `42` → `String first = s.get(0)` fails with `ClassCastException`, because the compiler inserted a cast to `String` there. In a real program the insert and the read can be in different modules and hours apart. `Collections.checkedList` checks each insert instead, so it failed at the bad line.
- **What survives:** a field's (or method's, or superclass's) generic type is stored in the class file as a signature, and `getGenericType()` returned `java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>`. An object's own type arguments are not stored anywhere.
- **Super type token:** `new TypeRef<Map<String, List<Integer>>>() {}` creates an anonymous subclass; its declared superclass is `TypeRef<Map<String, List<Integer>>>`, which reflection reads as a `ParameterizedType`. As I know it, Jackson's `TypeReference` and Spring's `ParameterizedTypeReference` use exactly this to deserialize a `List<Order>` (not run).
- **Bridge methods:** `Box implements Comparable<Box>` declares `compareTo(Box)`, but after erasure the interface method is `compareTo(Object)`. The compiler added `compareTo(Object)` itself (`isBridge()` true, `isSynthetic()` true), which casts and calls yours. Frameworks that scan methods must skip bridges or they see each method twice.

## 4. Wildcards and PECS, checked by the compiler
> **In one line:** read from `? extends T`, write to `? super T`, and remember that `List<Integer>` is not a `List<Number>`.
>
> **Picture:** a fruit basket labelled "some kind of fruit": you can take a fruit out, but you can't put an apple in, because it might be the banana basket. A basket labelled "anything that holds apples or more" accepts an apple, but what comes out is only "something".

The nine verdicts printed in section 3, as a dry run of the compiler's reasoning:

| Snippet | Verdict | Why |
|---|---|---|
| `List<? extends Number> xs; xs.add(1)` | does not compile | the list might be a `List<Double>`; nothing (except `null`) is safe to add |
| `Number n = xs.get(0)` on `? extends Number` | compiles | whatever it holds is some `Number` |
| `List<? super Integer> xs; xs.add(1)` | compiles | the list holds `Integer` or a supertype, so an `Integer` always fits |
| `Integer n = xs.get(0)` on `? super Integer` | does not compile | it might be a `List<Object>`; you only get `Object` back |
| `List<Number> xs = new ArrayList<Integer>()` | does not compile | invariance: otherwise you could add a `Double` to the `Integer` list |
| `new List<String>[3]` | does not compile ("generic array creation") | arrays check element types at run time and can't check `<String>` |
| `new List<?>[3]` | compiles | `List<?>` is reifiable |
| `o instanceof List<String>` from `Object` | does not compile | can't be checked at run time (since Java 16 it's allowed when the compiler can prove it safe, as I know it; this one isn't) |
| raw `List` assigned to `List<String>` | compiles, with an unchecked warning | the door heap pollution comes through |

- **PECS in the JDK:** `Collections.copy(List<? super T> dest, List<? extends T> src)`: read from the producer, write to the consumer. `Comparator<? super T>` in `sort` lets a `Comparator<Number>` sort a `List<Integer>`.
- **Rule of thumb:** use wildcards in parameters, not in return types. A caller should get a concrete type back.

## 5. Annotations: retention, inheritance and a validator
> **In one line:** an annotation is data attached to code; it only matters if something reads it, and reflection can read it only with `RUNTIME` retention.
>
> **Picture:** sticky notes on files. Some are torn off before filing (`SOURCE`), some stay in the box in the basement (`CLASS`), some stay on the desk where anyone can read them (`RUNTIME`).

```java
import java.lang.annotation.*;
import java.lang.reflect.*;
import java.util.*;

public class Frameworks {
    // ---- annotations: what is kept, what is inherited
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface NotBlank {}
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Range { int min(); int max(); }
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.RECORD_COMPONENT) @interface Json { String value(); }
    @Retention(RetentionPolicy.CLASS) @interface ClassOnly {}                    // kept in the .class file, not visible to reflection
    @interface DefaultRetention {}                                               // no @Retention means CLASS
    @Retention(RetentionPolicy.RUNTIME) @Inherited @interface Audited {}
    @Retention(RetentionPolicy.RUNTIME) @interface NotInherited {}
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface Transactional {}

    @ClassOnly @DefaultRetention @Audited @NotInherited static class Base { @Transactional public void save() {} }
    static class Child extends Base { @Override public void save() {} }
    @Audited interface Marked {}
    static class Impl implements Marked {}

    record SignUp(@NotBlank @Json("user_name") String name, @Range(min = 13, max = 120) int age, String email) {}

    static List<String> validate(Record r) throws Exception {
        List<String> out = new ArrayList<>();
        for (RecordComponent c : r.getClass().getRecordComponents()) {
            Object v = c.getAccessor().invoke(r);
            if (c.isAnnotationPresent(NotBlank.class) && (v == null || v.toString().isBlank())) out.add(c.getName() + ": must not be blank");
            Range rg = c.getAnnotation(Range.class);
            if (rg != null && ((int) v < rg.min() || (int) v > rg.max())) out.add(c.getName() + ": must be " + rg.min() + ".." + rg.max() + ", was " + v);
        }
        return out;
    }
    static String toJson(Record r) throws Exception {
        StringJoiner j = new StringJoiner(", ", "{", "}");
        for (RecordComponent c : r.getClass().getRecordComponents()) {
            Json n = c.getAnnotation(Json.class); Object v = c.getAccessor().invoke(r);
            j.add("\"" + (n != null ? n.value() : c.getName()) + "\": " + (v instanceof String ? "\"" + v + "\"" : v));
        }
        return j.toString();
    }

    // ---- a tiny constructor-injection container
    static class Clock {}
    static class Repo { final Clock clock; Repo(Clock c) { clock = c; } }
    static class Service { final Repo repo; final Clock clock; Service(Repo r, Clock c) { repo = r; clock = c; } }
    static class A { A(B b) {} }
    static class B { B(A a) {} }
    static class Container {
        final Map<Class<?>, Object> singletons = new HashMap<>(); final List<String> log = new ArrayList<>();
        <T> T get(Class<T> type) throws Exception { return type.cast(get(type, new ArrayDeque<>())); }
        Object get(Class<?> type, Deque<Class<?>> path) throws Exception {
            if (singletons.containsKey(type)) return singletons.get(type);
            if (path.contains(type)) { StringJoiner sj = new StringJoiner(" -> "); boolean on = false;
                for (Iterator<Class<?>> it = path.descendingIterator(); it.hasNext(); ) { Class<?> c = it.next(); if (c == type) on = true; if (on) sj.add(c.getSimpleName()); }
                throw new IllegalStateException("cycle: " + sj.add(type.getSimpleName())); }
            path.push(type);
            Constructor<?> k = type.getDeclaredConstructors()[0]; Object[] args = new Object[k.getParameterCount()];
            for (int i = 0; i < args.length; i++) args[i] = get(k.getParameterTypes()[i], path);
            path.pop();
            Object o = k.newInstance(args); singletons.put(type, o); log.add(type.getSimpleName()); return o;
        }
    }

    // ---- a proxy that opens a "transaction" around @Transactional methods, like Spring's JDK proxies
    interface Orders { void placeAll(int n); void place(int i); }
    static class OrdersImpl implements Orders {
        Orders self;                                                             // set when we "inject the proxy into itself"
        public void placeAll(int n) { for (int i = 0; i < n; i++) (self != null ? self : this).place(i); }
        @Transactional public void place(int i) {}
    }
    static int txStarted = 0;
    static Orders proxy(OrdersImpl target) {
        return (Orders) Proxy.newProxyInstance(Orders.class.getClassLoader(), new Class<?>[]{Orders.class}, (p, m, args) -> {
            boolean tx = target.getClass().getMethod(m.getName(), m.getParameterTypes()).isAnnotationPresent(Transactional.class);
            if (tx) txStarted++;
            return m.invoke(target, args);
        });
    }

    public static void main(String[] a) throws Exception {
        System.out.println("1) retention and inheritance (getAnnotations() at run time)");
        System.out.println("  Base:  " + names(Base.class.getAnnotations()));
        System.out.println("  Child: " + names(Child.class.getAnnotations()) + "  (only @Inherited ones come down from a superclass)");
        System.out.println("  Impl:  " + names(Impl.class.getAnnotations()) + "  (@Inherited does nothing through interfaces)");
        System.out.println("  Base.save @Transactional: " + Base.class.getMethod("save").isAnnotationPresent(Transactional.class) + ", Child.save (overrides): " + Child.class.getMethod("save").isAnnotationPresent(Transactional.class));
        System.out.println("2) a validator and a JSON writer driven by annotations on record components");
        for (SignUp s : List.of(new SignUp("asha", 30, "a@x.in"), new SignUp(" ", 9, null), new SignUp("li", 200, "l@x.cn"))) System.out.println("  " + s + " -> " + validate(s) + " " + toJson(s));
        System.out.println("3) constructor injection by type");
        Container c = new Container(); Service svc = c.get(Service.class);
        System.out.println("  created in order " + c.log + "; one Clock shared: " + (svc.clock == svc.repo.clock));
        try { new Container().get(A.class); } catch (IllegalStateException e) { System.out.println("  A needs B needs A -> " + e.getMessage()); }
        System.out.println("4) a proxy and self-invocation (the classic @Transactional surprise)");
        OrdersImpl impl = new OrdersImpl(); Orders o = proxy(impl);
        txStarted = 0; o.place(1); System.out.println("  proxy.place(1): transactions started = " + txStarted);
        txStarted = 0; o.placeAll(5); System.out.println("  proxy.placeAll(5), which calls this.place 5 times: transactions = " + txStarted + " (the calls never pass the proxy)");
        impl.self = o; txStarted = 0; o.placeAll(5); System.out.println("  same, calling through an injected self proxy: transactions = " + txStarted);
        System.out.println("  proxy class: " + (o.getClass().getSimpleName().startsWith("$Proxy") ? "$ProxyN" : o.getClass().getSimpleName()) + ", is OrdersImpl: " + (o instanceof OrdersImpl) + ", is Orders: " + (o instanceof Orders));
    }
    static List<String> names(Annotation[] as) { List<String> l = new ArrayList<>(); for (Annotation x : as) l.add("@" + x.annotationType().getSimpleName()); Collections.sort(l); return l; }
}
```

Real output (JDK 21):

```text
1) retention and inheritance (getAnnotations() at run time)
  Base:  [@Audited, @NotInherited]
  Child: [@Audited]  (only @Inherited ones come down from a superclass)
  Impl:  []  (@Inherited does nothing through interfaces)
  Base.save @Transactional: true, Child.save (overrides): false
2) a validator and a JSON writer driven by annotations on record components
  SignUp[name=asha, age=30, email=a@x.in] -> [] {"user_name": "asha", "age": 30, "email": "a@x.in"}
  SignUp[name= , age=9, email=null] -> [name: must not be blank, age: must be 13..120, was 9] {"user_name": " ", "age": 9, "email": null}
  SignUp[name=li, age=200, email=l@x.cn] -> [age: must be 13..120, was 200] {"user_name": "li", "age": 200, "email": "l@x.cn"}
3) constructor injection by type
  created in order [Clock, Repo, Service]; one Clock shared: true
  A needs B needs A -> cycle: A -> B -> A
4) a proxy and self-invocation (the classic @Transactional surprise)
  proxy.place(1): transactions started = 1
  proxy.placeAll(5), which calls this.place 5 times: transactions = 0 (the calls never pass the proxy)
  same, calling through an injected self proxy: transactions = 5
  proxy class: $ProxyN, is OrdersImpl: false, is Orders: true
```

- **Retention:** `Base` carried four annotations, but `getAnnotations()` returned only the two with `RUNTIME`. `@ClassOnly` (`CLASS`) and `@DefaultRetention` (no `@Retention`, so `CLASS` by default) were invisible. Forgetting `@Retention(RUNTIME)` on your own annotation is the classic "my aspect never runs".
- **Inheritance:** `Child` got `@Audited` (`@Inherited`) but not `@NotInherited`; `Impl` got nothing from its `@Audited` interface; and the overriding `Child.save()` did **not** have `@Transactional`. As I know it, Spring compensates with its own merged-annotation search (`AnnotatedElementUtils`, `AnnotationUtils.findAnnotation`) that also looks at interfaces and overridden methods (not run).
- **Validator dry run** for `SignUp(" ", 9, null)`: component `name` has `@NotBlank`, value `" "` is blank → violation; `age` has `@Range(13, 120)`, 9 < 13 → violation; `email` has no annotation → skipped. Result: 2 violations. Bean Validation (Hibernate Validator) does this with many more rules, as I know it.
- **JSON writer:** `@Json("user_name")` renamed the field; the others used the record component name. Jackson's `@JsonProperty` works the same way in spirit. Records help: `getRecordComponents()` returns components in declaration order, while `getDeclaredMethods()` has no guaranteed order.

## 6. Dependency injection and proxies
> **In one line:** a container reads constructors by reflection and builds the graph; a proxy sits in front of your object and adds behaviour to calls that go through it.
>
> **Picture:** a restaurant kitchen: the head chef (container) reads each recipe (constructor), gets the ingredients first, and makes each sauce once for everybody. The waiter (proxy) adds the bill to every order he carries, but not to snacks the cook makes for himself.

- **Container dry run** for `get(Service)`: not built yet, path `[]` → push `Service`; its constructor needs `Repo`, `Clock`. `get(Repo)`: push `Repo`, needs `Clock` → `get(Clock)`: no parameters → create `Clock` (log `[Clock]`). Create `Repo` (`[Clock, Repo]`). Back in `Service`: `Clock` is now a singleton → reuse. Create `Service` (`[Clock, Repo, Service]`). The run confirmed the order and one shared `Clock`.
- **Cycle:** `A(B)` and `B(A)`: path `[A, B]` then `A` again → error `cycle: A -> B -> A`. As I know it, Spring Boot 2.6+ refuses circular references by default and prints a similar chain; field injection hid cycles in older apps.
- **The proxy:** `Proxy.newProxyInstance` built a `$ProxyN` class implementing `Orders` (not an `OrdersImpl`: `instanceof OrdersImpl` was false, the reason Spring complains when you inject the implementation class of a JDK-proxied bean). Each call goes to the handler, which looks up `@Transactional` on the target's method and counts a transaction.
- **Self-invocation:** `placeAll` runs inside the real object, so `this.place(i)` is a plain Java call that never touches the proxy: **0** transactions for 5 calls. Calling through the proxy (an injected "self") gave 5. Real fixes, as I know them: move the method into another bean, inject the bean into itself lazily, or use AspectJ weaving instead of proxies.
- **JDK proxy vs class proxy:** JDK proxies need an interface. As I know it, Spring uses CGLIB (or ByteBuddy-style generated subclasses) when there is no interface, which is why `final` classes and `final` methods can't be proxied (not run here).

## 7. What a reflective call costs (timed)
> **In one line:** a reflective call costs a couple of nanoseconds more than a direct one; it matters inside hot loops, not for a call per request.
>
> **Picture:** calling a friend directly against asking the receptionist to look up the extension and put you through.

```java
import java.lang.invoke.*;
import java.lang.reflect.*;
import java.util.function.IntUnaryOperator;

// Cost per call of the ways a framework can call your method. 20 million calls each, best of 3 rounds after warm-up.
public class ReflectTimed {
    public interface Op { int apply(int x); }
    public static class Target implements Op { public int apply(int x) { return x * 31 + 7; } }
    static final Target T = new Target();
    static final MethodHandle MH_FINAL;                                          // a constant handle: the JIT can inline through it
    static MethodHandle mhField;                                                 // the same handle in a plain field
    static final Method M; static final Method M_ACC;
    static final IntUnaryOperator LAMBDA; static final Op PROXY;
    static {
        try {
            M = Target.class.getMethod("apply", int.class);
            M_ACC = Target.class.getMethod("apply", int.class); M_ACC.setAccessible(true);
            MethodHandles.Lookup lk = MethodHandles.lookup();
            MH_FINAL = lk.findVirtual(Target.class, "apply", MethodType.methodType(int.class, int.class)).bindTo(T);
            mhField = MH_FINAL;
            CallSite cs = LambdaMetafactory.metafactory(lk, "applyAsInt", MethodType.methodType(IntUnaryOperator.class, Target.class),
                MethodType.methodType(int.class, int.class), lk.findVirtual(Target.class, "apply", MethodType.methodType(int.class, int.class)), MethodType.methodType(int.class, int.class));
            LAMBDA = (IntUnaryOperator) cs.getTarget().invokeExact(T);
            PROXY = (Op) Proxy.newProxyInstance(Op.class.getClassLoader(), new Class<?>[]{Op.class}, (p, m, args) -> m.invoke(T, args));
        } catch (Throwable e) { throw new ExceptionInInitializerError(e); }
    }
    static final int N = 20_000_000;
    interface Body { long run() throws Throwable; }
    static void time(String name, Body b) throws Throwable {
        long best = Long.MAX_VALUE, sum = 0;
        for (int r = 0; r < 5; r++) { long t0 = System.nanoTime(); sum = b.run(); long t = System.nanoTime() - t0; if (r >= 2) best = Math.min(best, t); }
        System.out.printf("  %-40s %6.2f ns/call   (checksum %d)%n", name, best / (double) N, sum);
    }
    public static void main(String[] a) throws Throwable {
        long t0 = System.nanoTime(); Method cold = Class.forName("java.util.concurrent.ConcurrentSkipListMap").getMethod("size"); long lookup = System.nanoTime() - t0;
        System.out.printf("first lookup of a method on a class not used before: %.1f us (class loading included)%n", lookup / 1000.0);
        System.out.println("20,000,000 calls each:");
        time("direct call t.apply(x)", () -> { long s = 0; for (int i = 0; i < N; i++) s += T.apply(i); return s; });
        time("Method.invoke (boxing, access check)", () -> { long s = 0; for (int i = 0; i < N; i++) s += (Integer) M.invoke(T, i); return s; });
        time("Method.invoke after setAccessible(true)", () -> { long s = 0; for (int i = 0; i < N; i++) s += (Integer) M_ACC.invoke(T, i); return s; });
        time("MethodHandle in a static final field", () -> { long s = 0; for (int i = 0; i < N; i++) s += (int) MH_FINAL.invokeExact(i); return s; });
        time("MethodHandle in a plain static field", () -> { long s = 0; for (int i = 0; i < N; i++) s += (int) mhField.invokeExact(i); return s; });
        time("LambdaMetafactory IntUnaryOperator", () -> { long s = 0; for (int i = 0; i < N; i++) s += LAMBDA.applyAsInt(i); return s; });
        time("java.lang.reflect.Proxy -> Method.invoke", () -> { long s = 0; for (int i = 0; i < N; i++) s += PROXY.apply(i); return s; });
    }
}
```

Real output (JDK 21):

```text
first lookup of a method on a class not used before: 412.4 us (class loading included)
20,000,000 calls each:
  direct call t.apply(x)                     0.25 ns/call   (checksum 6199999830000000)
  Method.invoke (boxing, access check)       2.17 ns/call   (checksum 6199999830000000)
  Method.invoke after setAccessible(true)    2.50 ns/call   (checksum 6199999830000000)
  MethodHandle in a static final field       0.25 ns/call   (checksum 6199999830000000)
  MethodHandle in a plain static field       1.72 ns/call   (checksum 6199999830000000)
  LambdaMetafactory IntUnaryOperator         0.25 ns/call   (checksum 6199999830000000)
  java.lang.reflect.Proxy -> Method.invoke   3.42 ns/call   (checksum 6199999830000000)
```

Ranges over 7 runs (6 before the build plus the one above):

| Way of calling | ns per call | Note |
|---|---|---|
| direct `t.apply(x)` | 0.25 in every run | the JIT inlined it, so this is mostly the loop |
| `MethodHandle` in a `static final` field | 0.25 in every run | a constant handle is inlined like a direct call |
| `LambdaMetafactory` lambda | 0.25 in every run | it's a real class implementing the interface |
| `Method.invoke` | 1.77–2.22 | boxing of the `int` argument and result, plus the reflective dispatch |
| `Method.invoke` after `setAccessible(true)` | 1.92–2.78 | no faster here: the method was already public |
| `MethodHandle` in a plain field | 1.72–2.08 | not a constant, so the JIT can't inline through it |
| JDK `Proxy` → `Method.invoke` | 3.14–3.52 | handler call, an `Object[]` for the arguments, then reflection |
| first lookup on a class not used before | 412.4–491.0 µs | mostly class loading, once |

- **Read it right:** 2 ns over a direct call is nothing next to a 1 ms database query; a framework calling your controller by reflection once per request doesn't matter. It matters when a serializer calls getters millions of times, which is why, as I know it, serializers cache their lookups and some generate code or use method handles.
- **`setAccessible(true)` didn't make it faster** in these runs (1.92–2.78 against 1.77–2.22). As I know it, since JDK 18 core reflection is built on method handles (JEP 416), and the old advice "setAccessible for speed" came from earlier JDKs. I didn't run an older JDK to compare.
- **Cache the `Method`, never look it up per call:** the first lookup cost 412.4–491.0 µs including class loading; repeated lookups are cheaper but still allocate (each `getMethod` returns a copy, as I know it).
- **Cold vs warm:** these numbers are after warm-up (best of 3 rounds after 2). Framework startup is the cold case: thousands of classes scanned once, which is why, as I know it, Spring AOT and GraalVM native images move that work to build time.

## 8. Where frameworks use this
> **In one line:** almost everything "magic" in a Java backend is reflection, annotations, proxies or generated code.
>
> **Picture:** the machinery behind the stage.

All as I know it, not run:

| Framework feature | Mechanism |
|---|---|
| Spring component scan and `@Autowired` | reads class files for annotations, picks a constructor, resolves parameters by type (and generic type: it can inject `Repository<Order>` distinctly from `Repository<User>` using the declared signature) |
| `@Transactional`, `@Cacheable`, `@Async` | a proxy around the bean: JDK proxy for interfaces, generated subclass otherwise; self-calls bypass it |
| Jackson | reads getters, fields, record components and `@JsonProperty`; `TypeReference` for generic targets; caches serializers per type |
| Hibernate / JPA | reads `@Entity`, `@Id`, `@Column`; sets fields by reflection; lazy loading through generated proxies (why `getClass()` on an entity can show a proxy class) |
| JUnit 5 | finds `@Test` methods by reflection and invokes them; extensions by annotation |
| Bean Validation | `@NotNull`, `@Size`, `@Email` on fields and parameters, read at run time |
| Lombok, MapStruct, Dagger | annotation **processors**: they run in the compiler and generate code, so there is no reflection at run time |

## 9. Java built-ins used today, explained
> **In one line:** the JDK parts behind the three programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `Class.getDeclaredField(..).getGenericType()` | the declared generic type of a field | reading `Map<String, List<Integer>>` |
| `Class.getGenericSuperclass()`, `ParameterizedType.getActualTypeArguments()` | the superclass with its type arguments | the super type token |
| `Method.isBridge()`, `isSynthetic()` | marks compiler-generated methods | finding the bridge |
| `Collections.checkedList(list, type)` | a wrapper that checks every insert | catching heap pollution at the bad line |
| `ToolProvider.getSystemJavaCompiler()` | the JDK's compiler as an API | compiling snippets in memory |
| `DiagnosticCollector`, `SimpleJavaFileObject`, `ForwardingJavaFileManager` | collect messages; source from a string; class output kept in memory | the compile checks |
| `@Retention`, `@Target`, `@Inherited` | meta-annotations | defining annotations |
| `getAnnotations()`, `getAnnotation(type)`, `isAnnotationPresent(type)` | read annotations | validator, JSON names, proxy |
| `Class.getRecordComponents()`, `RecordComponent.getAccessor()` | record components in order and their accessor | validator and JSON writer |
| `getDeclaredConstructors()`, `Constructor.newInstance(args)` | find and call constructors | the DI container |
| `Proxy.newProxyInstance(loader, interfaces, handler)` | a run-time class implementing interfaces | the transaction proxy |
| `Method.invoke(target, args)`, `setAccessible(true)` | reflective call; suppress access checks | timed |
| `MethodHandles.lookup().findVirtual(..)`, `bindTo`, `invokeExact` | typed method handles | timed |
| `LambdaMetafactory.metafactory(..)` | build a functional-interface object that calls a method | timed |

## 10. Common mistakes
> **In one line:** each of these is a real bug or a real outage.
>
> **Picture:** the incident board.

1. **Raw types in new code.** They silence the compiler; the `ClassCastException` shows up later in someone else's code (section 3).
2. **Ignoring unchecked warnings.** Each one is a place where heap pollution can enter. Fix it, or prove it safe and use `@SuppressWarnings("unchecked")` on the smallest scope with a comment.
3. **Custom annotation without `@Retention(RUNTIME)`.** Reflection can't see it; the aspect or validator silently does nothing (section 5).
4. **Expecting `@Inherited` on interfaces or methods.** It works only for class annotations from superclasses (section 5).
5. **Calling a `@Transactional` / `@Cacheable` method from the same class** and expecting the proxy to act: 0 of 5 here (section 6).
6. **Injecting the implementation class of a JDK-proxied bean.** The proxy isn't an instance of it.
7. **Making proxied classes or methods `final`.** Subclass proxies can't override them (as I know it).
8. **Looking up `Method` objects on every call.** Cache them; better, cache a `MethodHandle` in a `static final` field.
9. **Assuming `getDeclaredMethods()` order.** It's unspecified; sort if you print or compare.
10. **Treating `List<Number>` as a supertype of `List<Integer>`.** Use `List<? extends Number>` for reading.
11. **Exposing wildcards in return types.** Callers get an awkward capture type.
12. **Frameworks that see each method twice** because they don't skip bridge methods.

## 11. Every-corner checklist
> **In one line:** go through this when you write a generic API or a framework-style feature.
>
> **Picture:** the pre-flight card.

- [ ] No raw types; zero unchecked warnings, or each one justified on the smallest scope.
- [ ] Parameters use PECS wildcards; return types are concrete.
- [ ] If a method must know `T` at run time, it takes a `Class<T>` or a type token.
- [ ] Defensive collections from untrusted code are `Collections.checked...` or copied with checks.
- [ ] Every custom annotation has `@Retention` and `@Target`.
- [ ] Inheritance of annotations is tested, including interfaces and overrides.
- [ ] Proxied beans: methods that need the aspect are called through the proxy; not `final`; injected by interface if JDK proxies are used.
- [ ] Reflective lookups are done once and cached; hot paths use method handles or generated code.
- [ ] Bridge and synthetic methods are filtered when scanning.
- [ ] Cycles in the dependency graph fail fast with the full path in the message.

## 12. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **What is type erasure?** The compiler checks generic types, then removes type arguments, replaces type variables with their bounds and inserts casts. At run time `List<String>` and `List<Integer>` are the same class.
2. **Why can't you write `new T()` or `new List<String>[10]`?** `T` isn't known at run time, and arrays check element types at run time but can't check `<String>`. Pass a `Class<T>` or a `Supplier<T>`; use `List<List<String>>` instead of an array.
3. **Explain PECS.** Producer extends, consumer super: read from `List<? extends T>`, write to `List<? super T>`. `Collections.copy(dest super, src extends)`.
4. **Is `List<Integer>` a `List<Number>`?** No: generics are invariant, otherwise you could add a `Double` into an `Integer` list. Arrays are covariant and fail at run time with `ArrayStoreException` instead.
5. **What is heap pollution?** A variable of a parameterized type refers to an object of another parameterization, via raw types or unchecked casts; the error appears where the value is read.
6. **How does Jackson deserialize a `List<Order>` if generics are erased?** Through a super type token: `new TypeReference<List<Order>>() {}` is a subclass whose declared superclass keeps `List<Order>`, readable by reflection.
7. **What is a bridge method?** A synthetic method the compiler adds so an erased signature still overrides, like `compareTo(Object)` delegating to `compareTo(Box)`.
8. **What does `@Retention` control?** Whether the annotation is dropped by the compiler (`SOURCE`), kept in the class file only (`CLASS`, the default), or visible to reflection (`RUNTIME`).
9. **Why doesn't `@Transactional` work for a call inside the same class?** The transaction is added by a proxy; `this.method()` doesn't pass through it.
10. **JDK proxy vs CGLIB?** JDK proxies implement interfaces only; subclass proxies (CGLIB/ByteBuddy, as I know it) extend the class, so they can't handle `final`.
11. **Is reflection slow?** A reflective call cost about 2 ns against 0.25 ns here, after warm-up. It matters in hot loops and at startup (scanning), not for one call per request. Cache lookups; use `MethodHandle`s for hot paths.
12. **How does constructor injection choose what to pass?** It reads the constructor's parameter types (and generic types), finds or builds a bean for each, singletons shared, and fails on missing beans, ambiguity or cycles.
13. **Annotation processor vs reflection?** A processor runs inside the compiler and generates code (Lombok, MapStruct, as I know it); reflection reads annotations at run time.

## 13. Scenario-based questions
> **In one line:** symptoms you might see, and the first thing to check.
>
> **Picture:** the on-call phone.

1. **`ClassCastException: Integer cannot be cast to String` in a place that only reads a `List<String>`.** Heap pollution: search for raw types and unchecked casts where the list is filled; wrap it in `Collections.checkedList` temporarily to catch the bad insert.
2. **A data change wasn't rolled back after an exception.** Was the `@Transactional` method called from the same class? Is it `private` or `final`? Is the exception checked (as I know it, rollback is only for unchecked exceptions by default)?
3. **Your custom `@Audit` annotation's aspect never fires.** Check `@Retention(RUNTIME)`; check whether it's on an interface method while the aspect looks on the class.
4. **Jackson returns a `List<LinkedHashMap>` instead of `List<Order>`.** The target type was erased (`List.class`); pass a `TypeReference<List<Order>>`.
5. **Startup takes 40 seconds after adding a library.** Classpath scanning of many classes; narrow the scan packages, check for reflection-heavy initialization, consider AOT (as I know it).
6. **`BeanNotOfRequiredTypeException` / "is a $Proxy" when injecting.** You injected the implementation class of a JDK-proxied bean; inject the interface, or switch to class-based proxies.
7. **A serializer profile shows `Method.invoke` and `getMethod` at the top.** Lookups per call; cache per class, or use method handles or generated accessors.
8. **"The dependencies of some of the beans form a cycle".** Read the printed chain; break it by extracting a third bean or an event, not by switching to field injection.

## 14. Practice tasks and quick revision
> **In one line:** do the problems, then keep the card.
>
> **Picture:** the training ground and the sticky note.

**Practice:** [Day 50 practice problems](day-50-practice-problems.md): 12 problems that implement these rules by hand.

**Quick revision:**
- Erasure: types checked at compile time, gone at run time; casts inserted where you read; raw types let pollution in; it fails where it's read.
- Survives: declared types of fields, methods, superclasses → `getGenericType()`, super type tokens.
- PECS: read from `? extends`, write to `? super`; generics are invariant; no generic arrays.
- Annotations: `RUNTIME` to be seen; `@Inherited` only class-to-subclass; overrides lose method annotations.
- Proxies: only calls through the proxy get the aspect; JDK proxies need interfaces; no `final`.
- Cost: reflective call ≈ 2 ns, proxy ≈ 3 ns, constant method handle ≈ direct; cache lookups.
