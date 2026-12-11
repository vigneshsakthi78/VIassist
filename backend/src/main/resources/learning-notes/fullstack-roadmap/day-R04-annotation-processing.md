# Day R04: Compile-Time Java (Annotation Processing, How Lombok and MapStruct Work, a Generic Repository)

> **Who this is for:** a Java developer who uses Lombok, MapStruct and Spring Data every day but has never seen *where* the generated code comes from, and wants to build a generic repository the way Spring Data does.
> **Goal for today:**
> - Write a real annotation processor (`AbstractProcessor`) that generates a class at compile time.
> - Understand processing rounds, the `Filer`, the `Messager` (compile errors with line numbers) and `-proc:none`.
> - Know exactly how Lombok differs (it edits your class) from normal processors and MapStruct (they only add new files).
> - Build a generic `CrudRepository<T, ID>` + `InMemoryRepository<T, ID>` and see generics, bounded types and wildcards (PECS) in practice.
>
> **How this file was checked.** Everything marked **(real output)** was run on the box on 9 Dec 2026 with **OpenJDK 21.0.13** (`javac --release 21`) and **Lombok 1.18.38** (the jar from the Maven cache used in earlier days). No build tool: plain `javac`, to see every flag. Anything marked **(from memory, not run on the box)** was not run. MapStruct wasn't available on the box, so its part is from memory.
>
> **Fixes after the first run (disclosed):** my first `javac` of the app ran before I had created the `-s out/gen` directory. It printed the same three round notes; I created the directory and ran it again, and the output below is from that second run. The practice P1 Python model needed one fix (see the practice file).

---

## 0. The big picture

**One line:** an annotation processor is a plug-in that `javac` runs **while compiling**. It reads your annotated code and can write **new** source files, which `javac` then compiles in the same build.

**Analogy:** a port's paperwork office. You hand in a cargo form with a stamp ("dangerous goods"). Before the ship sails, a clerk sees the stamp and writes the extra forms for you. You never write them by hand, and they always match the original.

```
your .java files ─► javac parses ─► round 1: processors see @GenerateRepository ─► Filer writes VesselRepository.java
                                    round 2: javac parses the NEW files, processors run again (nothing new)
                                    round 3: processingOver = true ─► javac compiles everything to .class
```

**New terms**
- **Annotation processor:** a class implementing `javax.annotation.processing.Processor` (usually extending `AbstractProcessor`) that `javac` loads and calls.
- **Round:** one pass of processing. Generated files are processed in the next round, until a round generates nothing.
- **Element:** a piece of your program as `javac` sees it (package, class, method, field, record component). **TypeMirror:** a type (`String`, `int`, `List<Dog>`).
- **Filer:** the API to create new source/class/resource files. **Messager:** the API to report notes, warnings and errors attached to an element (they appear as normal compile errors).
- **Retention:** `SOURCE` (gone after compiling: our annotations), `CLASS` (in the .class, not visible to reflection), `RUNTIME` (visible to reflection: Spring's annotations).
- **Service file:** `META-INF/services/javax.annotation.processing.Processor`, a text file with the processor's class name, so `javac` finds it on the processor path automatically.

---

## 1. A real processor: `@GenerateRepository`

**Goal:** write `@GenerateRepository` on an entity with one `@Id` field, and get `XxxRepository` generated: a typed repository with no hand-written code.

```java
@Retention(RetentionPolicy.SOURCE) @Target(ElementType.TYPE)  public @interface GenerateRepository {}
@Retention(RetentionPolicy.SOURCE) @Target(ElementType.FIELD) public @interface Id {}

@SupportedAnnotationTypes("demo.ap.GenerateRepository")
@SupportedSourceVersion(SourceVersion.RELEASE_21)
public class RepositoryProcessor extends AbstractProcessor {
  private int round = 0;
  @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment env) {
    round++;
    processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE, "round " + round + ": annotations=" + annotations
        + " rootElements=" + env.getRootElements().size() + " processingOver=" + env.processingOver());
    for (Element e : env.getElementsAnnotatedWith(GenerateRepository.class)) {
      if (e.getKind() != ElementKind.RECORD && e.getKind() != ElementKind.CLASS) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "@GenerateRepository only works on a class or record", e); continue; }
      TypeElement type = (TypeElement) e;
      List<VariableElement> ids = new ArrayList<>();
      for (Element m : type.getEnclosedElements())
        if ((m.getKind() == ElementKind.FIELD || m.getKind() == ElementKind.RECORD_COMPONENT) && m.getAnnotation(Id.class) != null) ids.add((VariableElement) m);
      if (ids.size() != 1) { processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "expected exactly one @Id field, found " + ids.size(), type); continue; }
      VariableElement id = ids.get(0);
      String pkg = processingEnv.getElementUtils().getPackageOf(type).getQualifiedName().toString();
      String name = type.getSimpleName() + "Repository", entity = type.getSimpleName().toString();
      String idType = box(id.asType()), idName = id.getSimpleName().toString();
      String accessor = e.getKind() == ElementKind.RECORD ? idName + "()" : idName;
      try (Writer w = processingEnv.getFiler().createSourceFile(pkg + "." + name, type).openWriter()) {
        w.write("package " + pkg + ";\n\n");
        w.write("// GENERATED by RepositoryProcessor in round " + round + ". Do not edit.\n");
        w.write("public final class " + name + " extends demo.model.InMemoryRepository<" + entity + ", " + idType + "> {\n");
        w.write("  @Override protected " + idType + " idOf(" + entity + " e) { return e." + accessor + "; }\n");
        w.write("}\n");
      } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
    return true;   // claim the annotation: no other processor sees it
  }
  private String box(TypeMirror t) { return switch (t.getKind()) { case INT -> "Integer"; case LONG -> "Long"; default -> t.toString(); }; }
}
```
The entities:
```java
@GenerateRepository public record Vessel(@Id String imo, String name, int teu) {}
@GenerateRepository public class Port { @Id long code; String name; ... }
```

### 1.1 Building it (real commands and output)
```
javac --release 21 -d out/proc proc/demo/ap/*.java            # 1. compile the processor
cp -r proc/META-INF out/proc/                                  #    + the service file
javac --release 21 -cp out/proc -processorpath out/proc -s out/gen -d out/app app/demo/model/*.java
Note: round 1: annotations=[demo.ap.GenerateRepository] rootElements=5 processingOver=false
Note: round 2: annotations=[] rootElements=2 processingOver=false
Note: round 3: annotations=[] rootElements=0 processingOver=true
```
- **Round 1:** the 5 source files; our annotation is present → we generate 2 files.
- **Round 2:** the 2 **generated** files are the new root elements. They have no `@GenerateRepository`, so `annotations` is empty (the processor is still called because it was called before).
- **Round 3:** nothing new → `processingOver=true` (the place for "write a summary file" work).
- `-processorpath` = where processors are loaded from. `-s` = where generated sources go (Maven uses `target/generated-sources/annotations`).

The generated files (**real**, in `out/gen/demo/model/`):
```java
package demo.model;

// GENERATED by RepositoryProcessor in round 1. Do not edit.
public final class VesselRepository extends demo.model.InMemoryRepository<Vessel, java.lang.String> {
  @Override protected java.lang.String idOf(Vessel e) { return e.imo(); }
}
```
```java
package demo.model;

// GENERATED by RepositoryProcessor in round 1. Do not edit.
public final class PortRepository extends demo.model.InMemoryRepository<Port, Long> {
  @Override protected Long idOf(Port e) { return e.code; }
}
```
Note `long` → `Long`: generics can't use primitives, so the processor **boxes** the id type.

Using a class that didn't exist before compiling (**real output**):
```
count=3 findById(9454448)=Vessel[imo=9454448, name=MSC Anna, teu=19200]
findAll (sorted by id) = [Vessel[imo=9321483, name=Emma Maersk, teu=15550], Vessel[imo=9454448, name=MSC Anna, teu=19200], Vessel[imo=9811000, name=Ever Given, teu=20124]]
teu>16000 by teu desc, page 0 size 1 = [Vessel[imo=9811000, name=Ever Given, teu=20124]]
ports=[Port[600001,Chennai]]
deleteById twice: true false
```

### 1.2 Real compile errors from the processor
```java
@GenerateRepository public record Bad(@Id String a, @Id String b) {}
@GenerateRepository interface Nope {}
```
```
Note: round 1: annotations=[demo.ap.GenerateRepository] rootElements=4 processingOver=false
bad/demo/model/Bad.java:4: error: expected exactly one @Id field, found 2
public record Bad(@Id String a, @Id String b) {}
       ^
bad/demo/model/Bad.java:6: error: @GenerateRepository only works on a class or record
interface Nope {}
^
Note: round 2: annotations=[] rootElements=0 processingOver=true
2 errors
```
The error points at the exact element: that's `Messager.printMessage(kind, msg, element)`. This is how MapStruct says "Unmapped target property" and how Dagger reports missing bindings: at compile time, not at runtime.

### 1.3 Turning processing off (real output)
```
javac --release 21 -proc:none -cp out/proc -d out/np app/demo/model/*.java
app/demo/model/Main.java:5: error: cannot find symbol
    VesselRepository repo = new VesselRepository();             // a class that did not exist before compilation
    ^
  symbol:   class VesselRepository
  location: class Main
```
The same error appears when an IDE doesn't run processors (IntelliJ: *Enable annotation processing*), or when Maven's `maven-compiler-plugin` has a different `annotationProcessorPaths` list than you think. Note: from JDK 23, `javac` no longer runs processors found on the plain classpath unless you ask (`-proc:full` or a processor path). **(JDK 23 change from memory, not run on the box)**

### 1.4 What a processor can and can't do
| Can | Can't (with the public API) |
|---|---|
| read any element, annotation and type in the sources being compiled | **change** an existing class (add a getter to `Vessel`) |
| generate new source, class and resource files (`Filer`) | read method **bodies** (only signatures) |
| report errors/warnings with positions (`Messager`) | run at runtime: it's gone after compiling |
| run in several rounds | generate a file with the same name twice (`FilerException`) |

**Inside `javac` (simplified):** `JavacProcessingEnvironment` finds processors via `ServiceLoader`, then loops: `discover annotations in the new roots → call each processor whose @SupportedAnnotationTypes match → parse the files the Filer created → repeat`. Equivalent pseudo-code:
```java
Set<Element> roots = parse(sourceFiles); boolean last = false;
while (true) {
  for (Processor p : processors) p.process(annotationsIn(roots) ∩ p.supported(), new RoundEnv(roots, last));
  if (last) break;
  roots = parse(filer.newSourceFilesThisRound());
  if (roots.isEmpty()) last = true;      // one final round with processingOver() = true
}
compile(allSources);
```
Cost: one extra parse + attribution per round; processors should be fast because they run on every build (and in the IDE on every keystroke for incremental builds).

---

## 2. How Lombok and MapStruct use this

### 2.1 Lombok edits your class (real output)
```java
import lombok.*;
@Data @Builder
public class Berth { private final String code; private int lengthM; }
```
```
javac --release 21 -cp lombok-1.18.38.jar -processorpath lombok-1.18.38.jar -d out/lb lb/Berth.java
javap -p -cp out/lb Berth
public class Berth {
  private final java.lang.String code;
  private int lengthM;
  Berth(java.lang.String, int);
  public static Berth$BerthBuilder builder();
  public java.lang.String getCode();
  public int getLengthM();
  public void setLengthM(int);
  public boolean equals(java.lang.Object);
  protected boolean canEqual(java.lang.Object);
  public int hashCode();
  public java.lang.String toString();
}
```
And `lb/` still contains only `Berth.java`: **no generated source file**. Lombok's getters went straight into `Berth.class`. It does that by casting the public API objects to `javac`'s internal classes (`JCTree`) and **editing the syntax tree** before code generation, which is outside the official API. That's why:
- Lombok needs an IDE plug-in (the IDE must see methods that aren't in the source),
- new JDK versions sometimes break Lombok until it's updated,
- `delombok` exists to write out the real source.
Also note `@Builder` made the all-args constructor **package-private** (`Berth(java.lang.String, int)` above has no `public`).

### 2.2 MapStruct generates a normal class (from memory, not run on the box)
```java
@Mapper(componentModel = "spring")
public interface BookingMapper { BookingDto toDto(Booking b); }
```
MapStruct's processor writes `BookingMapperImpl.java` into `target/generated-sources/annotations`, with plain getter/setter calls (no reflection, so it's fast) and `@Component` on it. Unmapped target properties produce a **compile-time warning or error** (`unmappedTargetPolicy = ReportingPolicy.ERROR`). Ordering trap: when Lombok and MapStruct are used together, `lombok-mapstruct-binding` must be on the processor path so MapStruct sees Lombok's getters (they're added in the same round).

### 2.3 Compile time vs runtime (Spring)
| | Annotation processor (compile time) | Reflection / proxies (runtime) |
|---|---|---|
| Examples | Lombok, MapStruct, Dagger, Micronaut, `spring-boot-configuration-processor` (R9), Hibernate's JPA metamodel (`Vessel_`) | Spring DI, Spring Data repositories, `@Transactional` proxies, Jackson |
| Errors found | while compiling | at startup or on first call |
| Startup cost | none | scanning + proxy creation |
| Retention needed | SOURCE is enough | RUNTIME |

Spring Data creates repository implementations **at runtime** with a JDK proxy (`SimpleJpaRepository` behind it). Spring AOT / GraalVM native images move some of this work to build time. **(Spring Data and AOT internals from memory, not run on the box)**

---

## 3. The generic repository exercise

**One line:** write the CRUD logic once for any entity type `T` and id type `ID`; each entity only says how to get its id.

```java
public interface CrudRepository<T, ID> {
  T save(T e); Optional<T> findById(ID id); List<T> findAll(); boolean deleteById(ID id); long count();
}

public abstract class InMemoryRepository<T, ID extends Comparable<ID>> implements CrudRepository<T, ID> {
  private final Map<ID, T> store = new TreeMap<>();                       // sorted by id: deterministic findAll
  protected abstract ID idOf(T entity);
  @Override public T save(T e) { store.put(Objects.requireNonNull(idOf(e), "id"), e); return e; }
  @Override public Optional<T> findById(ID id) { return Optional.ofNullable(store.get(id)); }
  @Override public List<T> findAll() { return List.copyOf(store.values()); }
  @Override public boolean deleteById(ID id) { return store.remove(id) != null; }
  @Override public long count() { return store.size(); }
  public List<T> findBy(Predicate<? super T> where, Comparator<? super T> order, int page, int size) {
    return store.values().stream().filter(where).sorted(order).skip((long) page * size).limit(size).collect(Collectors.toList());
  }
}
```
**Design notes, child-simple**
- **`T`, `ID`** are type parameters: placeholders filled in per use (`<Vessel, String>`).
- **`ID extends Comparable<ID>`** is a **bounded type**: only id types that can be compared, because `TreeMap` sorts keys. `String`, `Long`, `UUID` qualify.
- **The template method pattern:** the abstract class does all the work and asks the subclass one question (`idOf`). The processor writes that one method.
- **`Predicate<? super T>` and `Comparator<? super T>`**: a comparator for *any supertype* of `Vessel` (e.g. a `Comparator<Object>` by `toString`) also works. That's **PECS**: Producer `extends`, Consumer `super`. The predicate and comparator *consume* `T`s, so `super`.
- **`List.copyOf`** returns an unmodifiable snapshot, so callers can't change the store through it.
- **`save` = insert or update**, like Spring Data's `save`: the same id replaces the old value.
- **Complexity:** `TreeMap` is a red-black tree: `save`, `findById`, `deleteById` are O(log n); `findAll` is O(n); `findBy` is O(n log n) because of the sort. Spring Data JPA instead turns `findBy...` into SQL with `ORDER BY ... LIMIT ... OFFSET` (R12), so the database does it.

### 3.1 Type erasure: what the JVM really sees (from memory, not run on the box)
After compiling, `InMemoryRepository<T, ID extends Comparable<ID>>` becomes `Object` for `T` and `Comparable` for `ID` (the erasure of a type variable is its first bound). The generated `VesselRepository.idOf(Vessel)` returning `String` gets a **bridge method** `Comparable idOf(Object)` that casts and calls it. That's why you can't do `new T()` or `T.class` inside the generic class: the type isn't there at runtime. Spring Data finds `Vessel` and `String` by reading the **generic superclass** of your repository interface through reflection (`ResolvableType`), which *is* kept in the class file's `Signature` attribute.

---

## 4. Gotchas (quick list)
1. A processor can't modify existing classes; only Lombok does, through internal APIs.
2. Generated code is invisible to the IDE if annotation processing is off in the IDE.
3. `-proc:none` (or missing `annotationProcessorPaths`) → "cannot find symbol" for generated classes.
4. JDK 23+ doesn't run classpath processors by default (from memory).
5. Retention `SOURCE` annotations are gone at runtime: Spring can't see them.
6. Generating the same file twice throws `FilerException`; generate once per element.
7. Processors run on every incremental compile: keep them fast and deterministic.
8. Lombok + MapStruct need the binding on the processor path, in the right order.
9. Generics can't hold primitives: box `long` → `Long`.
10. `List<? extends Dog>` can't accept `add(new Dog())` (see practice P1).

## 5. Interview questions and answers
1. **What is an annotation processor?** A `javac` plug-in that inspects annotated source during compilation and can generate new files or report errors.
2. **What are processing rounds?** Each round processes the newest sources; generated files are processed in the next round; a final round has `processingOver() == true`.
3. **How is a processor registered?** `META-INF/services/javax.annotation.processing.Processor`, or `-processor` / `annotationProcessorPaths` in Maven.
4. **How does Lombok work, and why is it controversial?** It edits `javac`'s internal AST to add methods to your class, beyond the public API, so it needs IDE plug-ins and updates for new JDKs.
5. **How does MapStruct differ from ModelMapper?** MapStruct generates plain Java at compile time (fast, errors at compile time). ModelMapper uses reflection at runtime.
6. **Compile-time vs runtime code generation?** Processors (no startup cost, early errors) vs reflection/proxies/bytecode at runtime (flexible, slower startup).
7. **Explain PECS.** If a generic parameter only produces values for you (you read), use `? extends T`. If it only consumes values (you write), use `? super T`.
8. **What is type erasure?** Generic types are checked at compile time and replaced by their bounds in bytecode; bridge methods keep overriding working.
9. **How would you build a generic repository?** An interface `CrudRepository<T, ID>`, an abstract base with the storage logic, and one per-entity piece (the id accessor), written by hand or generated.
10. **Why `ID extends Comparable<ID>`?** The store sorts ids; the bound makes the compiler reject id types that can't be compared.

## 6. Scenario questions
1. **"The build works in Maven but IntelliJ shows red errors for `VesselMapperImpl`."** Enable annotation processing in the IDE, or delegate the build to Maven.
2. **"After upgrading the JDK, Lombok fails with an `IllegalAccessError` in javac."** Upgrade Lombok to a version that supports that JDK.
3. **"We want compile-time errors when a DTO field isn't mapped."** MapStruct with `unmappedTargetPolicy = ERROR`, or your own processor that checks names.
4. **"We have 40 entities with copy-pasted DAO code."** A generic base repository + a small per-entity part, or Spring Data interfaces.
5. **"A colleague's processor generates a file twice and the build fails."** Track which elements were handled; generate only in the round where the element first appears.

## 7. Revision summary
- Processors run inside `javac`, in rounds: 3 rounds in our build (generate, re-process generated files, final).
- `Filer` writes new files, `Messager` reports real compile errors at the element.
- Lombok edits the class itself (javap showed getters, equals, builder, and no generated source). MapStruct generates `XImpl` classes.
- `-proc:none` → "cannot find symbol" for generated classes.
- Generic repository: `InMemoryRepository<T, ID extends Comparable<ID>>` + one generated `idOf`; `TreeMap` O(log n); PECS on `Predicate<? super T>`.

Practice: [day-R04-practice.md](day-R04-practice.md). Backend index: [INDEX-backend.md](INDEX-backend.md).
