# Backend Day 54: Records, Sealed Types and Pattern Matching in Java 21 (what a record writes for you and what it doesn't, compact constructors that validate and normalise, shallow immutability and array components, sealed interfaces with exhaustive switches, record patterns and guards, null in a switch, the compiler errors that protect you, a MatchException after separate compilation, composite map keys timed with good and bad hash codes, a switch against a virtual call, and an order state machine with a sealed Result mapped to HTTP)

**Goal:**
- Use Java 21's modern data features the way a backend needs them: records for DTOs, value objects, map keys and events; sealed interfaces for "one of these few kinds" (states, results, commands); and pattern matching to take them apart safely.
- Know what interviewers probe: what a record generates, whether records are immutable, how to validate in a record, records against Lombok and JPA entities, what `sealed` buys over an enum or an open interface, exhaustive switches, record patterns, guards, null handling, and performance.
- Ready for: "What is a record?", "Are records immutable?", "Can a record be a JPA entity?", "Why sealed interfaces?", "Is a pattern switch slower than polymorphism?", "How do you model a result without exceptions?", "What happens when you add a new subtype?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. No Spring, Jackson or JPA was run; what I say about them is as I know them.
- `RecordsAndSealed` and `DomainModeling` print the same output every run; each gave the same md5 on 3 runs. `RecordsAndSealed` runs the real `javac` from inside itself (through `javax.tools.ToolProvider`), so the compiler errors shown are the compiler's own words.
- `ModernJavaCost` is timed; its ranges come from 7 runs (6 before the build plus the one pasted). Each number is the best of 5 rounds after warm-up rounds, in a hand-written loop, not JMH; treat them as sizes.
- **A surprise that changed this lesson:** I timed record keys against String keys expecting records to win, and String keys were 2.4–3.4× faster. The cause was the hash code, not records: the record's generated `hashCode` for two small ints (31 × region + month) gave only 31,931 distinct values for 632,420 distinct keys, and a `Long` key's hash (the two halves XORed) gave 1,024. I added a record with a better `hashCode` and printed the distinct hash counts, so the table now shows the real cause.
- **Three things a run showed me:**
  - **A record with an array inside isn't a value.** Two `Bytes(byte[]{1, 2})` were not equal, because the generated `equals` compares the array references; overriding `equals`/`hashCode` with `Arrays.equals`/`Arrays.hashCode` fixed it.
  - **The compiler's exhaustiveness check stops at the class file.** A switch compiled against `permits Sq, Ci` threw `java.lang.MatchException` when a new `Tri` was added and only the interface was recompiled.
  - **The default record hash can be slow as a map key.** With 31,931 distinct hash codes, record keys took 669–761 ms for a million merges and gets; the same record with `hashCode` = region × 65,537 + month took 325–368 ms.
- Builds on backend [Day 50](day-50-generics-reflection-annotations.md) (generics), [Day 51](day-51-collections-and-streams.md) (hash maps, `equals`/`hashCode`), [Day 53](day-53-exceptions-and-error-handling.md) (exceptions vs results, HTTP mapping), [Day 13](day-13-validation-and-errors.md) (validation), [Day 35](day-35-serialization-formats-compression.md) (serialisation), [Day 31](day-31-event-sourcing-cqrs.md) (events).

---

## 1. Simple explanation
> **In one line:** a record is a class that is just its data; a sealed interface is a closed list of kinds; pattern matching asks "which kind is this, and what's inside?" in one step.
>
> **Picture:** a set of printed forms. A record is a form whose boxes are fixed and filled once. A sealed interface is the rule "an application is one of these three forms, no others". Pattern matching is the clerk who looks at a form, knows which one it is, and reads its boxes in one glance; if a fourth form type appears, the clerk's checklist won't print until it covers it.

| You want | Use | Avoid |
|---|---|---|
| a DTO, value object, event or map key | `record` | a class with hand-written `equals`/`hashCode` (or Lombok) |
| validation or normalising | a compact constructor | setters, or validating at every use |
| a record holding a list | `List.copyOf` in the constructor | storing the caller's mutable list |
| a fixed set of kinds with different data | `sealed interface` + records | an enum with nullable fields, or an open hierarchy |
| behaviour per kind, outside the types | `switch` with type and record patterns | `instanceof` chains with casts, visitors |
| expected failures in a domain method | a sealed `Result` type | exceptions for normal outcomes |

## 2. Key definitions
> **In one line:** the words used below.
>
> **Picture:** the labels on the forms.

| Term | Meaning |
|---|---|
| Record | `record P(int x, int y) {}`: a final class with private final fields, a canonical constructor, accessors `x()`, and `equals`/`hashCode`/`toString` from the components |
| Component | one of the record's declared fields (`x`, `y`) |
| Canonical constructor | the constructor taking every component, in order |
| Compact constructor | `P { … }`: the canonical constructor without the parameter list; it can check and reassign the parameters before they are stored |
| Sealed class/interface | `sealed interface S permits A, B`: only the listed types may extend it; each must be `final`, `sealed` or `non-sealed` (records are final) |
| Type pattern | `case Circle c` / `o instanceof Circle c`: test the type and bind a variable |
| Record pattern | `case Rect(double w, double h)`: test the type and take the components out (Java 21) |
| Guard | `case Rect r when r.w() == r.h()`: an extra condition on a case |
| Exhaustive switch | a switch that covers every possible value; for a sealed type, every permitted subtype, with no `default` needed |
| Dominance | a case that can never match because an earlier case matches everything it would; a compile error |
| `MatchException` | thrown when an exhaustive switch meets a value it didn't know about (a type added after it was compiled) |

## 3. What Java really does
> **In one line:** records generate the boring parts and nothing else; sealed types and pattern switches move "did I handle every case?" from code review to the compiler.
>
> **Picture:** the rules printed on the back of each form, with what happens when you break each one.

```java
import java.net.*;
import java.nio.file.*;
import java.util.*;
import javax.tools.*;

public class RecordsAndSealed {
    record Point(int x, int y) {}
    record Email(String value) {
        Email {                                                                 // compact constructor: runs before the fields are set
            Objects.requireNonNull(value, "email");
            value = value.strip().toLowerCase(Locale.ROOT);
            if (value.indexOf('@') < 1) throw new IllegalArgumentException("not an email: " + value);
        }
    }
    record TeamShallow(String name, List<String> members) {}
    record Team(String name, List<String> members) { Team { members = List.copyOf(members); } }
    record Bytes(byte[] data) {}
    record BytesFixed(byte[] data) {
        @Override public boolean equals(Object o) { return o instanceof BytesFixed b && Arrays.equals(data, b.data); }
        @Override public int hashCode() { return Arrays.hashCode(data); }
        @Override public String toString() { return "BytesFixed" + Arrays.toString(data); }
    }
    sealed interface Shape permits Circle, Square, Rect {}
    record Circle(double r) implements Shape {}
    record Square(double side) implements Shape {}
    record Rect(double w, double h) implements Shape {}
    static double area(Shape s) {
        return switch (s) {                                                     // no default: the compiler checks every permitted type is covered
            case Circle c -> Math.PI * c.r() * c.r();
            case Square(double side) -> side * side;                            // a record pattern takes the components apart
            case Rect(double w, double h) when w == h -> w * w;                 // a guard
            case Rect(double w, double h) -> w * h;
        };
    }
    static String describe(Object o) {
        return switch (o) {
            case null -> "null";
            case Integer i when i < 0 -> "negative int " + i;
            case Integer i -> "int " + i;
            case String str -> "string of length " + str.length();
            case Point(var x, var y) -> "point at " + x + "," + y;
            default -> "something else: " + o.getClass().getSimpleName();
        };
    }
    static String noNullCase(Object o) { return switch (o) { case String s -> "string"; default -> "other"; }; }

    // ---- compile small sources with the JDK's own compiler and print the first error
    static String compile(Path out, String cp, Map<String, String> sources) throws Exception {
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); DiagnosticCollector<JavaFileObject> dc = new DiagnosticCollector<>();
        List<JavaFileObject> files = new ArrayList<>();
        for (var e : sources.entrySet())
            files.add(new SimpleJavaFileObject(URI.create("string:///" + e.getKey() + ".java"), JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean b) { return e.getValue(); } });
        List<String> opts = new ArrayList<>(List.of("-d", out.toString(), "-proc:none")); if (cp != null) opts.addAll(List.of("-cp", cp));
        boolean ok = jc.getTask(null, null, dc, opts, null, files).call();
        if (ok) return "compiles";
        Diagnostic<? extends JavaFileObject> d = dc.getDiagnostics().stream().filter(x -> x.getKind() == Diagnostic.Kind.ERROR).findFirst().orElseThrow();
        return "error: " + d.getMessage(Locale.ENGLISH).split("\n")[0];
    }

    public static void main(String[] args) throws Exception {
        System.out.println("1) a record writes equals, hashCode, toString and accessors for you");
        Point p = new Point(1, 2), q = new Point(1, 2);
        System.out.println("   " + p + "  equals: " + p.equals(q) + "  same hashCode: " + (p.hashCode() == q.hashCode()) + "  same object: " + (p == q) + "  x(): " + p.x());

        System.out.println("2) a compact constructor validates and normalises");
        Set<Email> set = new HashSet<>(List.of(new Email("  Ann@Example.com"), new Email("ann@example.COM ")));
        System.out.println("   two spellings -> " + set.size() + " distinct: " + set);
        try { new Email("no-at-sign"); } catch (IllegalArgumentException e) { System.out.println("   refused: " + e.getMessage()); }

        System.out.println("3) records are only shallowly immutable");
        List<String> src = new ArrayList<>(List.of("ann", "bob"));
        TeamShallow ts = new TeamShallow("core", src); Team t = new Team("core", src); src.add("eve");
        System.out.println("   after the caller adds eve: shallow " + ts.members() + ", copied " + t.members());
        try { t.members().add("x"); } catch (UnsupportedOperationException e) { System.out.println("   copied list refuses add: UnsupportedOperationException"); }
        try { new Team("x", Arrays.asList("a", null)); } catch (NullPointerException e) { System.out.println("   List.copyOf refuses a null member: NullPointerException"); }

        System.out.println("4) an array component compares by reference");
        System.out.println("   Bytes[1,2] equals Bytes[1,2]: " + new Bytes(new byte[]{1, 2}).equals(new Bytes(new byte[]{1, 2}))
            + "; with Arrays.equals overridden: " + new BytesFixed(new byte[]{1, 2}).equals(new BytesFixed(new byte[]{1, 2})));
        System.out.println("   toString of the plain one: " + new Bytes(new byte[]{1, 2}).toString().replaceAll("@[0-9a-f]+", "@<hash>"));

        System.out.println("5) a sealed interface and a switch with record patterns and a guard");
        for (Shape s : List.of(new Circle(1), new Square(3), new Rect(2, 2), new Rect(2, 5))) System.out.printf("   %-26s area %.4f%n", s, area(s));

        System.out.println("6) pattern matching on Object, and null");
        for (Object o : Arrays.asList(-3, 7, "hello", new Point(4, 5), 2.5, null)) System.out.println("   " + describe(o));
        try { noNullCase(null); } catch (NullPointerException e) { System.out.println("   a switch without 'case null' given null: NullPointerException"); }

        System.out.println("7) what the compiler refuses (javac run from inside this program)");
        Path dir = Files.createTempDirectory("b54");
        String shapes = "sealed interface S permits A, B {} record A(int v) implements S {} record B(int v) implements S {} ";
        System.out.println("   switch missing a permitted type: " + compile(dir, null, Map.of("T1", shapes + "class T1 { int f(S s) { return switch (s) { case A a -> 1; }; } }")));
        System.out.println("   a case after a broader one:      " + compile(dir, null, Map.of("T2", shapes + "class T2 { int f(Object o) { return switch (o) { case CharSequence c -> 1; case String s -> 2; default -> 3; }; } }")));
        System.out.println("   assigning a record field:        " + compile(dir, null, Map.of("T3", "record T3(int x) { void set() { this.x = 5; } }")));
        System.out.println("   a record extending a class:      " + compile(dir, null, Map.of("T4", "class Base {} record T4(int x) extends Base {}")));
        System.out.println("   implementing a sealed interface: " + compile(dir, null, Map.of("T5", shapes + "record T5(int v) implements S {}")));
        System.out.println("   a permitted class not final:     " + compile(dir, null, Map.of("T6", "sealed interface P permits T6 {} class T6 implements P {}")));

        System.out.println("8) a new permitted type, but the switch was compiled before it existed");
        Path lib = Files.createTempDirectory("b54lib");
        String v1 = "public sealed interface Shape2 permits Sq, Ci {}";
        System.out.println("   v1 compile: " + compile(lib, null, Map.of("Shape2", v1, "Sq", "public record Sq(int s) implements Shape2 {}", "Ci", "public record Ci(int r) implements Shape2 {}",
            "Area", "public class Area { public static String of(Shape2 s) { return switch (s) { case Sq q -> \"square\"; case Ci c -> \"circle\"; }; } }")));
        System.out.println("   v2 compile (Shape2 and Tri only): " + compile(lib, lib.toString(), Map.of("Shape2", "public sealed interface Shape2 permits Sq, Ci, Tri {}", "Tri", "public record Tri(int b) implements Shape2 {}")));
        try (URLClassLoader cl = new URLClassLoader(new URL[]{lib.toUri().toURL()}, null)) {
            Class<?> area = cl.loadClass("Area"), shape = cl.loadClass("Shape2"), tri = cl.loadClass("Tri");
            Object triangle = tri.getConstructor(int.class).newInstance(3);
            try { area.getMethod("of", shape).invoke(null, triangle); }
            catch (java.lang.reflect.InvocationTargetException e) { System.out.println("   Area.of(new Tri(3)) threw " + e.getCause().getClass().getName()); }
        }
        for (Path d : List.of(dir, lib)) try (var w = Files.walk(d)) { w.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); }
    }
}
```

Real output (JDK 21):

```text
1) a record writes equals, hashCode, toString and accessors for you
   Point[x=1, y=2]  equals: true  same hashCode: true  same object: false  x(): 1
2) a compact constructor validates and normalises
   two spellings -> 1 distinct: [Email[value=ann@example.com]]
   refused: not an email: no-at-sign
3) records are only shallowly immutable
   after the caller adds eve: shallow [ann, bob, eve], copied [ann, bob]
   copied list refuses add: UnsupportedOperationException
   List.copyOf refuses a null member: NullPointerException
4) an array component compares by reference
   Bytes[1,2] equals Bytes[1,2]: false; with Arrays.equals overridden: true
   toString of the plain one: Bytes[data=[B@<hash>]
5) a sealed interface and a switch with record patterns and a guard
   Circle[r=1.0]              area 3.1416
   Square[side=3.0]           area 9.0000
   Rect[w=2.0, h=2.0]         area 4.0000
   Rect[w=2.0, h=5.0]         area 10.0000
6) pattern matching on Object, and null
   negative int -3
   int 7
   string of length 5
   point at 4,5
   something else: Double
   null
   a switch without 'case null' given null: NullPointerException
7) what the compiler refuses (javac run from inside this program)
   switch missing a permitted type: error: the switch expression does not cover all possible input values
   a case after a broader one:      error: this case label is dominated by a preceding case label
   assigning a record field:        error: cannot assign a value to final variable x
   a record extending a class:      error: '{' expected
   implementing a sealed interface: error: class is not allowed to extend sealed class: S (as it is not listed in its 'permits' clause)
   a permitted class not final:     error: sealed, non-sealed or final modifiers expected
8) a new permitted type, but the switch was compiled before it existed
   v1 compile: compiles
   v2 compile (Shape2 and Tri only): compiles
   Area.of(new Tri(3)) threw java.lang.MatchException
```

**What the output shows:**
- **1–2:** `Point[x=1, y=2]` is the generated `toString`; equal components give equal records and equal hash codes. The compact constructor turned `"  Ann@Example.com"` and `"ann@example.COM "` into the same email, so the set kept 1, and rejected `no-at-sign`.
- **3:** `final` fields don't make the list inside immutable. The shallow record showed `eve` after the caller changed its own list; `List.copyOf` made a private, unmodifiable copy (and refuses nulls).
- **4:** the generated `equals` uses `equals` on each component, and an array's `equals` is reference equality. Its `toString` is `[B@…`, useless in logs.
- **5–6:** the `area` switch has no `default`; a record pattern took `Square` and `Rect` apart; the guard turned `Rect(2, 2)` into the square branch. `case null` handled `null`; without it a switch throws `NullPointerException`, as switches always have.
- **7:** each error came from `javac` itself. A record can't `extend` anything (it already extends `java.lang.Record`), and javac reports that as a syntax error (`'{' expected`), not a friendly message.
- **8:** the exhaustive switch was compiled when only `Sq` and `Ci` existed. The compiler added a hidden default that throws `MatchException`, which is what `Tri` hit. Recompiling `Area` would have turned this into a compile error instead.

## 4. Performance: map keys and dispatch (timed)
> **In one line:** a record is as fast as the class you would have written; the hash code you give it decides how fast a map is; a pattern switch costs about the same as a virtual call.
>
> **Picture:** the same forms filed in a cabinet: what slows filing down is how many forms land in the same drawer, not what the forms are made of.

```java
import java.util.*;

public class ModernJavaCost {
    record Key(int region, int month) {}
    record SpreadKey(int region, int month) { @Override public int hashCode() { return region * 65_537 + month; } }   // a hash with no collisions here
    static final class HandKey {                                                // what people wrote before records
        final int region, month; HandKey(int r, int m) { region = r; month = m; }
        @Override public boolean equals(Object o) { return o instanceof HandKey k && k.region == region && k.month == month; }
        @Override public int hashCode() { return 31 * region + month; }
    }
    sealed interface Shape permits Circle, Square, Rect { double area(); }
    record Circle(double r) implements Shape { public double area() { return 3.0 * r * r; } }
    record Square(double s) implements Shape { public double area() { return s * s; } }
    record Rect(double w, double h) implements Shape { public double area() { return w * h; } }
    static double bySwitch(Shape s) { return switch (s) { case Circle c -> 3.0 * c.r() * c.r(); case Square q -> q.s() * q.s(); case Rect(double w, double h) -> w * h; }; }
    static double byInstanceof(Shape s) {
        if (s instanceof Circle c) return 3.0 * c.r() * c.r();
        if (s instanceof Square q) return q.s() * q.s();
        Rect r = (Rect) s; return r.w() * r.h();
    }

    static final int N = 1_000_000, REGIONS = 1_000, MONTHS = 1_000;
    static long[] mapTimes(int[] rs, int[] ms) {
        long[] t = new long[5], sum = new long[5]; int[] size = new int[5];
        long t0 = System.nanoTime(); Map<Key, Integer> a = new HashMap<>();
        for (int i = 0; i < N; i++) a.merge(new Key(rs[i], ms[i]), 1, Integer::sum);
        for (int i = 0; i < N; i++) sum[0] += a.get(new Key(rs[i], ms[i])); t[0] = System.nanoTime() - t0; size[0] = a.size();
        t0 = System.nanoTime(); Map<HandKey, Integer> b = new HashMap<>();
        for (int i = 0; i < N; i++) b.merge(new HandKey(rs[i], ms[i]), 1, Integer::sum);
        for (int i = 0; i < N; i++) sum[1] += b.get(new HandKey(rs[i], ms[i])); t[1] = System.nanoTime() - t0; size[1] = b.size();
        t0 = System.nanoTime(); Map<String, Integer> c = new HashMap<>();
        for (int i = 0; i < N; i++) c.merge(rs[i] + "|" + ms[i], 1, Integer::sum);
        for (int i = 0; i < N; i++) sum[2] += c.get(rs[i] + "|" + ms[i]); t[2] = System.nanoTime() - t0; size[2] = c.size();
        t0 = System.nanoTime(); Map<Long, Integer> d = new HashMap<>();
        for (int i = 0; i < N; i++) d.merge(((long) rs[i] << 32) | ms[i], 1, Integer::sum);
        for (int i = 0; i < N; i++) sum[3] += d.get(((long) rs[i] << 32) | ms[i]); t[3] = System.nanoTime() - t0; size[3] = d.size();
        t0 = System.nanoTime(); Map<SpreadKey, Integer> e = new HashMap<>();
        for (int i = 0; i < N; i++) e.merge(new SpreadKey(rs[i], ms[i]), 1, Integer::sum);
        for (int i = 0; i < N; i++) sum[4] += e.get(new SpreadKey(rs[i], ms[i])); t[4] = System.nanoTime() - t0; size[4] = e.size();
        for (int i = 1; i < 5; i++) if (sum[i] != sum[0] || size[i] != size[0]) throw new AssertionError("maps disagree");
        return t;
    }
    static long[] dispatchTimes(Shape[] shapes) {
        long[] t = new long[3]; double s1 = 0, s2 = 0, s3 = 0;
        long t0 = System.nanoTime(); for (Shape s : shapes) s1 += s.area(); t[0] = System.nanoTime() - t0;
        t0 = System.nanoTime(); for (Shape s : shapes) s2 += bySwitch(s); t[1] = System.nanoTime() - t0;
        t0 = System.nanoTime(); for (Shape s : shapes) s3 += byInstanceof(s); t[2] = System.nanoTime() - t0;
        if (s1 != s2 || s2 != s3) throw new AssertionError("sums disagree");
        return t;
    }
    public static void main(String[] args) {
        Random rnd = new Random(54); int[] rs = new int[N], ms = new int[N];
        for (int i = 0; i < N; i++) { rs[i] = rnd.nextInt(REGIONS); ms[i] = rnd.nextInt(MONTHS); }
        for (int w = 0; w < 2; w++) mapTimes(rs, ms);                         // warm-up: let the JIT compile everything first
        long[] best = new long[5]; Arrays.fill(best, Long.MAX_VALUE);
        for (int k = 0; k < 5; k++) { long[] t = mapTimes(rs, ms); for (int i = 0; i < 5; i++) best[i] = Math.min(best[i], t[i]); }
        System.out.printf("composite map keys, %,d merges + %,d gets (best of 5 after warm-up):%n", N, N);
        Set<Object> keys = new HashSet<>(); Set<Integer> hk = new HashSet<>(), hh = new HashSet<>(), hs = new HashSet<>(), hl = new HashSet<>(), hx = new HashSet<>();
        for (int i = 0; i < N; i++) { Key k = new Key(rs[i], ms[i]); keys.add(k); hk.add(k.hashCode()); hh.add(new HandKey(rs[i], ms[i]).hashCode());
            hs.add((rs[i] + "|" + ms[i]).hashCode()); hl.add(Long.hashCode(((long) rs[i] << 32) | ms[i])); hx.add(new SpreadKey(rs[i], ms[i]).hashCode()); }
        String[] names = {"record Key(region, month)", "hand-written key class", "String key region + \"|\" + month", "long key (region << 32) | month", "record with hashCode region*65,537+month"};
        int[] distinct = {hk.size(), hh.size(), hs.size(), hl.size(), hx.size()};
        for (int i = 0; i < 5; i++) System.out.printf("  %-40s %5d ms   %,7d distinct hash codes for %,d distinct keys%n", names[i], best[i] / 1_000_000, distinct[i], keys.size());

        Shape[] shapes = new Shape[10_000_000];
        for (int i = 0; i < shapes.length; i++) shapes[i] = switch (rnd.nextInt(3)) { case 0 -> new Circle(rnd.nextInt(10)); case 1 -> new Square(rnd.nextInt(10)); default -> new Rect(rnd.nextInt(10), rnd.nextInt(10)); };
        for (int w = 0; w < 3; w++) dispatchTimes(shapes);
        long[] bd = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE};
        for (int k = 0; k < 5; k++) { long[] t = dispatchTimes(shapes); for (int i = 0; i < 3; i++) bd[i] = Math.min(bd[i], t[i]); }
        System.out.printf("area of %,d shapes of 3 random types (best of 5 after warm-up):%n", shapes.length);
        String[] dn = {"virtual method s.area()", "switch with type patterns", "if-instanceof chain"};
        for (int i = 0; i < 3; i++) System.out.printf("  %-40s %5d ms%n", dn[i], bd[i] / 1_000_000);
    }
}
```

Real output (JDK 21):

```text
composite map keys, 1,000,000 merges + 1,000,000 gets (best of 5 after warm-up):
  record Key(region, month)                  761 ms    31,931 distinct hash codes for 632,420 distinct keys
  hand-written key class                     726 ms    31,931 distinct hash codes for 632,420 distinct keys
  String key region + "|" + month            282 ms   632,420 distinct hash codes for 632,420 distinct keys
  long key (region << 32) | month           1038 ms     1,024 distinct hash codes for 632,420 distinct keys
  record with hashCode region*65,537+month   340 ms   632,420 distinct hash codes for 632,420 distinct keys
area of 10,000,000 shapes of 3 random types (best of 5 after warm-up):
  virtual method s.area()                    123 ms
  switch with type patterns                   84 ms
  if-instanceof chain                         76 ms
```

Ranges over 7 runs (best of 5 rounds each):

| 1,000,000 merges + 1,000,000 gets | Time | Distinct hash codes (632,420 keys) |
|---|---|---|
| record `Key(region, month)` | 669–761 ms | 31,931 |
| hand-written class, `31 * region + month` | 680–736 ms | 31,931 |
| `String` key `region + "\|" + month` | 207–310 ms | 632,420 |
| `Long` key `(region << 32) \| month` | 940–1,064 ms | 1,024 |
| record with `hashCode` = region × 65,537 + month | 325–368 ms | 632,420 |

| 10,000,000 shapes, 3 random types | Time |
|---|---|
| virtual method `s.area()` | 120–126 ms |
| `switch` with type patterns | 79–87 ms |
| `if`/`instanceof` chain | 71–80 ms |

- **Records cost what a hand-written class costs:** the same hash formula gave the same times (669–761 against 680–736 ms).
- **The hash decides:** a record's generated hash is 31 × h + the next component's hash (as I know `ObjectMethods` builds it). For small ints that collides: about 20 keys per hash code, so HashMap buckets fill up and, as I know HashMap, turn into trees once a bucket holds 8 or more. `Long.hashCode` XORs the two halves, so `(region << 32) | month` hashed to `region ^ month`: only 1,024 values and the slowest map. Overriding `hashCode` to spread the values (or using a key with a good hash, like the `String` here) fixed it.
- **Dispatch:** the virtual call was the slowest in all 7 runs (120–126 ms), and the switch (79–87 ms) and the `instanceof` chain (71–80 ms) were close. As I know it, an interface call that sees three receiver types is "megamorphic", which the JIT doesn't inline, while the switch becomes a few type checks it can; with one or two types the virtual call is usually inlined and the gap closes. At 7–13 ns per call, none of the three is worth choosing for speed; choose by design (section 5).
- **Allocation:** every `get` above builds a new key object; escape analysis may remove some of that, as I know it, but don't count on it in hot loops.

## 5. Modelling a domain: states, events and results
> **In one line:** a sealed state type carries only the data each state has, a switch over (state, event) pairs is the whole state machine, and a sealed result maps to HTTP exhaustively.
>
> **Picture:** the order desk's wall chart: rows are states, columns are events, each cell says "go here" or "refuse, because".

```java
import java.util.*;

public class DomainModeling {
    // ---- an order's states and events as sealed types; each state carries only the data it has
    sealed interface State permits Pending, Paid, Shipped, Cancelled {}
    record Pending(int amount) implements State {}
    record Paid(int amount, String paymentId) implements State {}
    record Shipped(int amount, String paymentId, String tracking) implements State {}
    record Cancelled(String reason, boolean refunded) implements State {}
    sealed interface Event permits Pay, Ship, Cancel {}
    record Pay(String paymentId) implements Event {}
    record Ship(String tracking) implements Event {}
    record Cancel(String reason) implements Event {}
    record Step(State state, Event event) {}

    sealed interface Result<T> permits Ok, NotFound, Invalid, Conflict {}       // a result type instead of exceptions for expected outcomes
    record Ok<T>(T value) implements Result<T> {}
    record NotFound<T>(String what) implements Result<T> {}
    record Invalid<T>(String field, String why) implements Result<T> {}
    record Conflict<T>(String why) implements Result<T> {}

    static Result<State> apply(State s, Event e) {
        return switch (new Step(s, e)) {                                        // one switch over (state, event) pairs, taken apart by record patterns
            case Step(Pending p, Pay(String id)) when id.isBlank() -> new Invalid<>("paymentId", "blank");
            case Step(Pending(int amt), Pay(String id)) -> new Ok<>(new Paid(amt, id));
            case Step(Pending p, Cancel(String why)) -> new Ok<>(new Cancelled(why, false));
            case Step(Paid(int amt, String id), Ship(String tr)) -> new Ok<>(new Shipped(amt, id, tr));
            case Step(Paid p, Cancel(String why)) -> new Ok<>(new Cancelled(why, true));   // paid, so the cancel refunds
            case Step(Shipped sh, Cancel c) -> new Conflict<>("already shipped " + sh.tracking() + "; start a return instead");
            case Step(Cancelled c, Event ev) -> new Conflict<>("order is cancelled");
            case Step(State st, Event ev) -> new Conflict<>(ev.getClass().getSimpleName().toLowerCase() + " not allowed when " + st.getClass().getSimpleName().toLowerCase());
        };
    }
    static int status(Result<?> r) {                                            // exhaustive: a new Result type won't compile until it gets a status
        return switch (r) { case Ok<?> o -> 200; case NotFound<?> n -> 404; case Invalid<?> i -> 400; case Conflict<?> c -> 409; };
    }
    static String body(Result<?> r) {
        return switch (r) {
            case Ok<?>(var v) -> v.toString();
            case NotFound<?>(var what) -> "{\"error\":\"not_found\",\"what\":\"" + what + "\"}";
            case Invalid<?>(var f, var why) -> "{\"error\":\"invalid\",\"field\":\"" + f + "\",\"why\":\"" + why + "\"}";
            case Conflict<?>(var why) -> "{\"error\":\"conflict\",\"why\":\"" + why + "\"}";
        };
    }

    public static void main(String[] args) {
        System.out.println("every (state, event) pair, as HTTP status and body:");
        List<State> states = List.of(new Pending(500), new Paid(500, "pay_1"), new Shipped(500, "pay_1", "TRK9"), new Cancelled("customer", false));
        List<Event> events = List.of(new Pay("pay_2"), new Pay(" "), new Ship("TRK7"), new Cancel("changed mind"));
        for (State s : states) for (Event e : events) {
            Result<State> r = apply(s, e);
            System.out.printf("  %-52s + %-29s -> %d %s%n", s, e, status(r), body(r));
        }
        System.out.println("a whole order, one event at a time (a rejected event leaves the state unchanged):");
        Map<String, State> orders = new LinkedHashMap<>(Map.of("o1", new Pending(250)));
        List<String[]> script = List.of(new String[]{"o1", "ship", "T1"}, new String[]{"o1", "pay", "p9"}, new String[]{"o1", "pay", "p10"},
            new String[]{"o1", "ship", "T1"}, new String[]{"o1", "cancel", "late"}, new String[]{"o2", "pay", "p1"});
        for (String[] c : script) {
            State cur = orders.get(c[0]);
            Result<State> r = cur == null ? new NotFound<>("order " + c[0]) : apply(cur, switch (c[1]) { case "pay" -> new Pay(c[2]); case "ship" -> new Ship(c[2]); default -> new Cancel(c[2]); });
            if (r instanceof Ok<State>(State next)) orders.put(c[0], next);
            System.out.printf("  %s %-6s %-4s -> %d   now %s%n", c[0], c[1], c[2], status(r), orders.getOrDefault(c[0], null));
        }
    }
}
```

Real output (JDK 21):

```text
every (state, event) pair, as HTTP status and body:
  Pending[amount=500]                                  + Pay[paymentId=pay_2]          -> 200 Paid[amount=500, paymentId=pay_2]
  Pending[amount=500]                                  + Pay[paymentId= ]              -> 400 {"error":"invalid","field":"paymentId","why":"blank"}
  Pending[amount=500]                                  + Ship[tracking=TRK7]           -> 409 {"error":"conflict","why":"ship not allowed when pending"}
  Pending[amount=500]                                  + Cancel[reason=changed mind]   -> 200 Cancelled[reason=changed mind, refunded=false]
  Paid[amount=500, paymentId=pay_1]                    + Pay[paymentId=pay_2]          -> 409 {"error":"conflict","why":"pay not allowed when paid"}
  Paid[amount=500, paymentId=pay_1]                    + Pay[paymentId= ]              -> 409 {"error":"conflict","why":"pay not allowed when paid"}
  Paid[amount=500, paymentId=pay_1]                    + Ship[tracking=TRK7]           -> 200 Shipped[amount=500, paymentId=pay_1, tracking=TRK7]
  Paid[amount=500, paymentId=pay_1]                    + Cancel[reason=changed mind]   -> 200 Cancelled[reason=changed mind, refunded=true]
  Shipped[amount=500, paymentId=pay_1, tracking=TRK9]  + Pay[paymentId=pay_2]          -> 409 {"error":"conflict","why":"pay not allowed when shipped"}
  Shipped[amount=500, paymentId=pay_1, tracking=TRK9]  + Pay[paymentId= ]              -> 409 {"error":"conflict","why":"pay not allowed when shipped"}
  Shipped[amount=500, paymentId=pay_1, tracking=TRK9]  + Ship[tracking=TRK7]           -> 409 {"error":"conflict","why":"ship not allowed when shipped"}
  Shipped[amount=500, paymentId=pay_1, tracking=TRK9]  + Cancel[reason=changed mind]   -> 409 {"error":"conflict","why":"already shipped TRK9; start a return instead"}
  Cancelled[reason=customer, refunded=false]           + Pay[paymentId=pay_2]          -> 409 {"error":"conflict","why":"order is cancelled"}
  Cancelled[reason=customer, refunded=false]           + Pay[paymentId= ]              -> 409 {"error":"conflict","why":"order is cancelled"}
  Cancelled[reason=customer, refunded=false]           + Ship[tracking=TRK7]           -> 409 {"error":"conflict","why":"order is cancelled"}
  Cancelled[reason=customer, refunded=false]           + Cancel[reason=changed mind]   -> 409 {"error":"conflict","why":"order is cancelled"}
a whole order, one event at a time (a rejected event leaves the state unchanged):
  o1 ship   T1   -> 409   now Pending[amount=250]
  o1 pay    p9   -> 200   now Paid[amount=250, paymentId=p9]
  o1 pay    p10  -> 409   now Paid[amount=250, paymentId=p9]
  o1 ship   T1   -> 200   now Shipped[amount=250, paymentId=p9, tracking=T1]
  o1 cancel late -> 409   now Shipped[amount=250, paymentId=p9, tracking=T1]
  o2 pay    p1   -> 404   now null
```

- **Each state has only its own data:** `Paid` has a payment id and `Pending` doesn't, so "shipped without a payment id" can't even be built. With one class and nullable fields, it could.
- **One switch is the state machine:** `switch (new Step(state, event))` with record patterns reads like the wall chart. Order matters: the blank-payment guard comes before the general `Pending` + `Pay` case, so a blank id on a pending order is 400, while any `Pay` on a paid order is 409.
- **The catch-all has a cost:** the last case (`Step(State st, Event ev)`) makes the switch exhaustive for all pairs, but it also means a new event type would silently fall into "not allowed". Listing pairs explicitly gets the compiler's help back, at the price of a longer switch.
- **A sealed `Result` beats exceptions for expected outcomes:** `status()` and `body()` must handle all four kinds, and adding a fifth (say `Forbidden`) stops the build until both do. Exceptions stay for the unexpected (Day 53).
- **The order log:** a rejected event (ship before pay, a second pay, cancel after shipping) returned 409 and left the state as it was; an unknown order was 404.

## 6. Where this bites in a backend
> **In one line:** the places records and sealed types meet frameworks.
>
> **Picture:** the forms meeting the filing systems of other departments.

- **JSON:** Jackson maps records through the canonical constructor and accessors (2.12 and later, as I know it). Validation in the compact constructor runs on every deserialisation, which is usually what you want; throw a clear exception the error handler maps to 400.
- **Polymorphic JSON for sealed types** needs type information (`@JsonTypeInfo` / `@JsonSubTypes` in Jackson, as I know it); the JSON doesn't know the Java type otherwise.
- **JPA entities can't be records:** entities need a no-argument constructor, mutable state and usually proxies, and records are final with final fields. Use records for DTOs and projections (Spring Data can return records from queries, as I know it), and keep entities as classes.
- **Records as map keys and cache keys:** good, if the components are immutable and the hash is good (section 4). Never put a mutable list or an array inside a key.
- **`toString` leaks:** a record prints every component, so `User[email=…, passwordHash=…]` lands in logs. Override `toString` for records holding secrets or personal data.
- **Serialization:** `java.io.Serializable` records are deserialised through the canonical constructor, so the validation runs (safer than classes, as I know it).
- **Versioning sealed types across services:** a new permitted type in a shared library breaks switches compiled against the old one at runtime (`MatchException`, section 3). Recompile consumers, or keep a `default` where the code must survive unknown types.

## 7. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the toolbox.

| Built-in | What it does | Used for |
|---|---|---|
| `record` | generates fields, constructor, accessors, `equals`, `hashCode`, `toString` | every data type today |
| compact constructor `R { … }` | runs before the fields are assigned; can reassign parameters | normalising emails, copying lists |
| `List.copyOf(c)` | an unmodifiable copy; refuses null elements; returns `c` itself if already unmodifiable | defensive copies |
| `sealed … permits …` | closes a hierarchy to the listed types | shapes, states, events, results |
| `switch` with patterns, `when`, `case null` | type tests, deconstruction, guards, explicit null | area, describe, the state machine |
| `instanceof` with a pattern | `o instanceof BytesFixed b && …` | `equals` without a cast |
| `Arrays.equals` / `Arrays.hashCode` | content-based equality for arrays | fixing the array record |
| `javax.tools.ToolProvider.getSystemJavaCompiler()` | the `javac` inside the JDK, callable from Java | showing real compile errors |
| `DiagnosticCollector`, `SimpleJavaFileObject` | collect compiler messages; a source file held in a string | the same |
| `URLClassLoader` | loads classes from a directory at runtime | the `MatchException` demo |
| `HashMap.merge(k, 1, Integer::sum)` | insert or combine in one call | counting by composite key |

## 8. Common mistakes
> **In one line:** the slips that make records and sealed types lie.
>
> **Picture:** the warning signs on the forms desk.

- **Storing the caller's list in a record:** it changed after construction (`[ann, bob, eve]`). Copy it with `List.copyOf`.
- **An array component:** `equals` was false for equal contents. Use a `List`, or override `equals`/`hashCode`/`toString`.
- **Assuming records are deeply immutable:** only the references are final.
- **A record as a JPA entity:** it won't work; use a class for the entity and records for DTOs.
- **Secrets in record components:** the generated `toString` prints them.
- **A `default` on a switch over a sealed type:** it hides the compile error you want when a new type is added.
- **A catch-all pattern that swallows new cases** (section 5): same problem, in pattern form.
- **Forgetting `case null`:** the switch throws `NullPointerException`.
- **Weak hash codes on hot keys:** 31,931 hash codes for 632,420 keys, and a map 2.4–3.4× slower than with String keys.
- **Shipping a new permitted type without recompiling its users:** `MatchException` at runtime.
- **Using a sealed hierarchy where an enum would do:** if the kinds carry no different data, an enum is simpler.

## 9. Every-corner checklist
> **In one line:** what to check before you say "done".
>
> **Picture:** the pre-flight checklist.

- [ ] Records for data carriers; components immutable (copy collections, no arrays).
- [ ] Compact constructor: null checks, normalising, invariants, clear messages.
- [ ] `toString` overridden for records holding secrets.
- [ ] Map/cache keys: a hash that spreads (count distinct hashes if in doubt).
- [ ] Sealed interfaces for closed sets of kinds; no `default` in their switches.
- [ ] `case null` where null can reach the switch.
- [ ] Guards and case order checked (the compiler catches dominance, not every order bug).
- [ ] Results: a sealed type for expected outcomes; exceptions for the unexpected.
- [ ] JSON: polymorphic type info for sealed types; validation errors mapped to 400.
- [ ] Shared libraries: consumers recompiled when a permitted type is added.

## 10. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **What is a record?** A final class whose state is its components: private final fields, a canonical constructor, accessors, and `equals`/`hashCode`/`toString` built from the components.
2. **Are records immutable?** Shallowly: the fields are final, but a component can point to a mutable object. Copy collections in the compact constructor; avoid arrays.
3. **How do you validate a record?** In a compact constructor: check and normalise the parameters before they are stored.
4. **Can a record extend a class or be extended?** No to both: it already extends `java.lang.Record` and is final. It can implement interfaces.
5. **Records vs Lombok `@Value`?** Records are in the language, with no annotation processor, and work with pattern matching; Lombok offers builders and more options.
6. **Can a record be a JPA entity?** No; entities need a no-argument constructor and mutable, proxyable state. Use records for DTOs and projections.
7. **What does `sealed` give you?** A closed list of subtypes, so the compiler can check a switch covers them all, and nobody outside can add a type.
8. **Sealed interface vs enum?** An enum has a fixed set of instances with the same fields; a sealed type has a fixed set of types, each with its own data.
9. **What is a record pattern?** `case Rect(double w, double h)`: a type test plus taking the components out, and it can nest.
10. **What happens when you add a subtype?** Source compiled against it fails until switches cover it; old class files throw `MatchException` at runtime.
11. **Is a pattern switch slower than a virtual call?** Not meaningfully: for 10 million calls the switch took 79–87 ms and the virtual call 120–126 ms here. Choose by design: methods on the types for behaviour that belongs to them, switches for operations kept outside them.
12. **How do records behave as map keys?** Like any key: equal components give equal keys; the default hash for small ints collides (31,931 hash codes for 632,420 keys here), so override `hashCode` for hot maps.

## 11. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"An order DTO changed after we validated it."** The record kept the caller's list; copy it with `List.copyOf` in the compact constructor.
2. **"Our cache misses for keys that look identical."** A record key with an array (reference equality), or a component whose `equals` is identity. Use lists or value types.
3. **"After upgrading the shared library, the payments service throws `MatchException`."** A new permitted type was added and the service wasn't recompiled. Recompile it and handle the new type.
4. **"Passwords appeared in the logs."** A record's `toString` printed them. Override `toString`, or keep secrets out of logged records.
5. **"A grouping job got slow when we switched to a `Long` composite key."** `Long.hashCode` XORs the halves: only 1,024 distinct hashes here. Use a record with a spreading `hashCode`, or mix the bits.
6. **"Someone added a new order state and the API returned 'not allowed' for everything in it."** A catch-all case absorbed it. Remove catch-alls on sealed types so the compiler lists the missing pairs.

## 12. Practice tasks and quick revision
> **In one line:** do these, then read the sticky note.
>
> **Picture:** the warm-up laps and the note on the monitor.

1. Add `Refund` as an event to `DomainModeling` and make it valid only for `Cancelled(…, false)` after a payment; see which cases the compiler asks for if you remove the catch-all.
2. Give `Email` a static factory `Email.parse(String)` that returns a `Result<Email>` instead of throwing.
3. In `ModernJavaCost`, try `Objects.hash(region, month)` and `Long.hashCode(region * 1_000_003L + month)` as hash codes and count distinct values.
4. Write `record Money(long cents, String currency)` with a compact constructor that rejects unknown currencies, and an `add` that refuses mixed currencies.

**Practice:** [Day 54 practice problems](day-54-practice-problems.md): 12 Java problems checked against independent Python versions.

**Quick revision:**
- Record = data + generated `equals`/`hashCode`/`toString`/accessors; final; shallowly immutable.
- Compact constructor validates and normalises; `List.copyOf` for collections; no arrays.
- Sealed = closed set of types; switch over it without `default`; `case null` if needed.
- Record patterns and guards take data apart; case order matters.
- New permitted type: compile error in source, `MatchException` in old class files.
- Map keys: the hash decides speed; records hash 31 × h + next.
- Results as sealed types for expected outcomes; exceptions for the unexpected.
