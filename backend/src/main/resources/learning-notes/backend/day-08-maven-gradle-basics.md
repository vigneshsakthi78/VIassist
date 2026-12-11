# Backend Day 8: Maven, Gradle and Project Structure (explained, simulated, built by hand)

**Goal:**
- Understand what a build tool does for you: compile, test, package, and fetch the right versions of the libraries you depend on.
- Read a Maven `pom.xml` and a Gradle `build.gradle.kts` and know what every part means: coordinates, dependencies, scopes, plugins, the lifecycle and tasks.
- Know the standard project layout that every Java build tool (and every Spring Boot project on Day 9) expects.
- Understand version conflicts, why "it compiles but crashes with `NoSuchMethodError`" happens, and how Maven and Gradle choose a version.

**How this was verified, honestly:**
- **Maven and Gradle are not installed on this machine, and nothing was downloaded.** Every `pom.xml`, `build.gradle.kts` and `mvn`/`gradle` command below is marked **not run**, and console output shown for them is labelled as illustrative.
- What *was* run: real builds with the JDK's own tools (`javac`, `jar` and `java`, called from Java through `ToolProvider` and `ProcessBuilder`), including the standard layout, manifests, the classpath, a version clash that ends in `NoSuchMethodError`, and two classes with the same name in different jars.
- The algorithms the tools use (Maven's version ordering, nearest-wins and highest-wins conflict resolution, the lifecycle, Gradle's task graph and up-to-date checks) are simulated in small Java programs, run here with their real output, and cross-checked against Python versions in the practice set.
- Each program builds in its own temporary folder and deletes it before it ends.

---

## 1. Simple explanation
> **In one line:** a build tool turns a folder of source code plus a short description file into a tested, packaged program, downloading exactly the library versions the description asks for.
>
> **Picture:** a recipe card plus a kitchen assistant: you write "flour 1.0, eggs 2.3, bake 30 minutes", and the assistant fetches the ingredients from the store, follows the steps in order, and hands you the cake.

Without a build tool you'd type commands like these yourself, in the right order, every time:
1. Download every library jar your code needs, *and every jar those jars need*, in compatible versions.
2. `javac` all main sources with those jars on the classpath.
3. `javac` the test sources, run the tests, and stop if any fail.
4. Copy resources (config files, templates) next to the classes.
5. `jar` everything with a manifest, so it can run with `java -jar`.

**Maven** (1.0 in 2004, XML, `pom.xml`) and **Gradle** (1.0 in 2012 after early releases from 2008, a Kotlin or Groovy script, `build.gradle.kts`) automate exactly this. They also agree on a standard folder layout, so any Java developer can open any project and know where things are. Spring Boot projects (Days 9–10) are always Maven or Gradle projects.

## 2. Key definitions
> **In one line:** about fifteen words cover every build file you'll read: coordinates, repository, dependency, scope, lifecycle, phase, plugin, goal, task, wrapper, BOM.
>
> **Picture:** the vocabulary on a shipping label: sender, address, contents, weight; once you know the words, every label reads the same.

| Word | Meaning |
|---|---|
| Artifact | A file a build produces or uses, usually a `.jar` (plus its `.pom` description) |
| Coordinates (GAV) | `groupId:artifactId:version`, e.g. `com.fasterxml.jackson.core:jackson-databind:2.17.1`: the artifact's unique address |
| Repository | A server or folder of artifacts arranged by coordinates: Maven Central, a company mirror, or the local cache `~/.m2/repository` |
| Dependency | An artifact your code needs, declared by its coordinates |
| Transitive dependency | A dependency of your dependency, pulled in automatically |
| Scope / configuration | When a dependency is on the classpath: compile, runtime, test, provided (Maven) or `implementation`, `runtimeOnly`, `testImplementation`, `compileOnly` (Gradle) |
| Conflict resolution | Picking one version when the tree asks for several: Maven takes the *nearest*, Gradle the *highest* |
| SNAPSHOT | A version still in development, e.g. `1.4.0-SNAPSHOT`; may be re-downloaded and changes over time |
| Lifecycle / phase | Maven's fixed sequence: `validate → compile → test → package → verify → install → deploy`; asking for a phase runs all earlier ones |
| Plugin / goal | Maven's units of work, e.g. the compiler plugin's `compile` goal, bound to a phase |
| Task | Gradle's unit of work (`compileJava`, `test`, `jar`), arranged in a dependency graph |
| Wrapper | `mvnw` / `gradlew`: a script in the project that downloads and runs a fixed tool version, so everyone builds the same way |
| BOM | "Bill of materials": a POM that only lists versions for a family of libraries, so they stay compatible (Spring Boot ships one) |
| Classpath | The ordered list of folders and jars the JVM searches for classes; the first match wins |
| Fat (uber) jar | One jar containing your classes *and* all dependencies; Spring Boot builds one so `java -jar app.jar` just works |

## 3. Building by hand: what `javac`, `jar` and `java -jar` really do
> **In one line:** compiling turns `.java` into `.class` files in package folders, `jar` zips them with a `META-INF/MANIFEST.MF` that names the main class, and `java -jar` reads that manifest to start the program.
>
> **Picture:** writing a letter (source), printing it (class files), then putting it in an envelope with the address on the front (the jar and its manifest).

The commands, as you'd type them in a terminal (shown, not run here):

```bash
# not run: commands to type yourself in your own project folder (they compile into an out folder there)
javac -d out/classes $(find src/main/java -name '*.java')   # compile into package folders
jar --create --file out/app.jar --main-class com.shop.App -C out/classes .   # zip + manifest
java -jar out/app.jar                                        # the manifest says which class to start
```

The same steps from Java, using the JDK's built-in tools through `ToolProvider` (exactly how build tools call the compiler without starting a new process):

```java
import java.nio.file.*;                                                          // files and folders
import java.util.*;                                                              // lists
import java.util.spi.ToolProvider;                                               // javac and jar as libraries
import java.util.zip.ZipFile;                                                    // a jar is a zip

public class BuildByHand {                                                      // compile, package and run a two-class app
    static void deleteTree(Path p) throws Exception {                           // remove a folder and everything in it
        try (var s = Files.walk(p)) { for (Path x : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(x); } // children before parents
    }                                                                           // end deleteTree
    public static void main(String[] args) throws Exception {                   // entry point
        Path root = Files.createTempDirectory("build-by-hand");                 // a scratch project
        try {                                                                   // always clean up
            Path pkg = Files.createDirectories(root.resolve("src/main/java/com/shop")); // package com.shop -> folders com/shop
            Files.writeString(pkg.resolve("Greeter.java"), "package com.shop;\npublic class Greeter { public static String greet(String n) { return \"Hello, \" + n + \"!\"; } }\n"); // a helper class
            Files.writeString(pkg.resolve("App.java"), "package com.shop;\npublic class App { public static void main(String[] a) { System.out.println(Greeter.greet(a.length > 0 ? a[0] : \"world\")); } }\n"); // the main class
            Path classes = root.resolve("out/classes"), jar = root.resolve("out/app.jar"); // outputs
            int javac = ToolProvider.findFirst("javac").orElseThrow().run(System.out, System.err, "-d", classes.toString(), pkg.resolve("Greeter.java").toString(), pkg.resolve("App.java").toString()); // compile
            System.out.println("javac exit code " + javac);                     // 0 = success
            try (var s = Files.walk(classes)) { s.filter(Files::isRegularFile).map(p -> "  " + classes.relativize(p)).sorted().forEach(System.out::println); } // package folders appeared
            int jr = ToolProvider.findFirst("jar").orElseThrow().run(System.out, System.err, "--create", "--file", jar.toString(), "--main-class", "com.shop.App", "-C", classes.toString(), "."); // package
            System.out.println("jar exit code " + jr);                          // 0 = success
            try (ZipFile z = new ZipFile(jar.toFile())) {                       // look inside the jar
                z.stream().map(e -> "  entry " + e.getName()).forEach(System.out::println); // the zip entries
                String mf = new String(z.getInputStream(z.getEntry("META-INF/MANIFEST.MF")).readAllBytes()); // the manifest
                mf.lines().filter(l -> l.startsWith("Main-Class") || l.startsWith("Manifest-Version")).forEach(l -> System.out.println("  manifest: " + l)); // the lines that matter
            }                                                                   // end zip
            String java = ProcessHandle.current().info().command().orElse("java"); // this JVM's java binary
            Process p = new ProcessBuilder(java, "-jar", jar.toString(), "Asha").redirectErrorStream(true).start(); // java -jar app.jar Asha
            System.out.print("java -jar says: " + new String(p.getInputStream().readAllBytes())); // its output
            System.out.println("exit code " + p.waitFor());                     // 0
        } finally { deleteTree(root); }                                         // remove the scratch project
    }                                                                           // end main
}                                                                               // end class
```

```text
javac exit code 0
  com/shop/App.class
  com/shop/Greeter.class
jar exit code 0
  entry META-INF/
  entry META-INF/MANIFEST.MF
  entry com/
  entry com/shop/
  entry com/shop/App.class
  entry com/shop/Greeter.class
  manifest: Manifest-Version: 1.0
  manifest: Main-Class: com.shop.App
java -jar says: Hello, Asha!
exit code 0
```

Three facts to remember from this run:
- **Packages are folders.** `com.shop.App` must be in `com/shop/App.class` inside the jar, or the JVM can't find it.
- **A jar is a zip** with a `META-INF/MANIFEST.MF` text file. `Main-Class` is what makes `java -jar` work. The manifest can also list a `Class-Path` of other jars.
- **The JDK's tools are libraries.** Maven's compiler plugin and Gradle's `compileJava` task call the same compiler through the `javax.tools` / `ToolProvider` API, in the same process.

## 4. The standard project layout (and a mini build tool)
> **In one line:** every Maven and Gradle project uses the same folders (`src/main/java`, `src/main/resources`, `src/test/java`) and puts everything it generates in `target/` (Maven) or `build/` (Gradle), which is never committed to git.
>
> **Picture:** a standard kitchen layout: fridge, stove, sink always in the same places, so any cook can walk in and start.

```text
shop-api/
├── pom.xml                      (Maven)   or   build.gradle.kts + settings.gradle.kts (Gradle)
├── mvnw, .mvn/wrapper/          (Maven wrapper)   or   gradlew, gradle/wrapper/ (Gradle wrapper)
├── src/
│   ├── main/
│   │   ├── java/com/shop/       production code, one folder per package
│   │   └── resources/           application.properties, templates, SQL; copied into the jar as is
│   └── test/
│       ├── java/com/shop/       tests, same packages as the code they test
│       └── resources/           test-only config and data
└── target/  (Maven)  or  build/  (Gradle)   generated: classes, test reports, the jar. Never commit it.
```

Why the same package in `src/test/java`? So tests can call package-private methods, and so tools can find "the test for `TaskService`" by name (`TaskServiceTest`).

The program below is a **50-line build tool**. It follows the convention exactly: compile main → copy resources → compile tests against the main classes → run every `*Test` class → package a jar only if the tests pass. Then it breaks a test and runs again. This is the core of what `mvn package` and `gradle build` do:

```java
import java.io.*;                                                                // IOException, File
import java.lang.reflect.InvocationTargetException;                             // a test method threw
import java.net.*;                                                               // class loading from folders
import java.nio.file.*;                                                          // files
import java.util.*;                                                              // lists
import java.util.spi.ToolProvider;                                               // javac, jar

public class MiniBuild {                                                        // convention over configuration, in miniature
    static List<String> sources(Path dir) throws IOException {                  // every .java file under a folder
        if (!Files.exists(dir)) return List.of();                               // no folder, no sources
        try (var s = Files.walk(dir)) { return s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).sorted().toList(); } // sorted for repeatable output
    }                                                                           // end sources
    static boolean build(Path root) throws Exception {                          // one "mvn package"
        Path out = root.resolve("target"), classes = out.resolve("classes"), testClasses = out.resolve("test-classes"); // Maven's output folders
        ToolProvider javac = ToolProvider.findFirst("javac").orElseThrow();     // the compiler
        List<String> a = new ArrayList<>(List.of("-d", classes.toString())); a.addAll(sources(root.resolve("src/main/java"))); // compile main
        if (javac.run(System.out, System.err, a.toArray(String[]::new)) != 0) { System.out.println("[compile] FAILED"); return false; } // stop on errors
        System.out.println("[compile] " + sources(root.resolve("src/main/java")).size() + " source file(s)"); // progress
        Path res = root.resolve("src/main/resources");                          // resources are copied, not compiled
        if (Files.exists(res)) try (var s = Files.walk(res)) { for (Path p : s.filter(Files::isRegularFile).toList()) { Path t = classes.resolve(res.relativize(p).toString()); Files.createDirectories(t.getParent()); Files.copy(p, t); System.out.println("[resources] " + res.relativize(p)); } } // copy each file
        List<String> t = new ArrayList<>(List.of("-d", testClasses.toString(), "-cp", classes.toString())); t.addAll(sources(root.resolve("src/test/java"))); // tests see main classes
        if (javac.run(System.out, System.err, t.toArray(String[]::new)) != 0) { System.out.println("[test-compile] FAILED"); return false; } // stop
        int failed = 0;                                                         // failing test classes
        try (URLClassLoader cl = new URLClassLoader(new URL[]{testClasses.toUri().toURL(), classes.toUri().toURL()}); var s = Files.walk(testClasses)) { // test classpath: tests first, then main
            for (Path p : s.filter(x -> x.toString().endsWith("Test.class")).sorted().toList()) { // naming convention: *Test
                String name = testClasses.relativize(p).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", ""); // file -> class name
                try { cl.loadClass(name).getMethod("run").invoke(null); System.out.println("[test] PASS " + name); } // each test class has a static run()
                catch (InvocationTargetException e) { failed++; System.out.println("[test] FAIL " + name + ": " + e.getCause().getMessage()); } // assertion failed
            }                                                                   // end tests
        }                                                                       // end class loader
        if (failed > 0) { System.out.println("[package] skipped: " + failed + " test class(es) failed"); return false; } // no jar from red tests
        ToolProvider.findFirst("jar").orElseThrow().run(System.out, System.err, "--create", "--file", out.resolve("app.jar").toString(), "-C", classes.toString(), "."); // package main classes + resources only
        System.out.println("[package] target/app.jar, " + Files.size(out.resolve("app.jar")) / 100 * 100 + "+ bytes"); // done
        return true;                                                            // success
    }                                                                           // end build
    public static void main(String[] args) throws Exception {                   // entry point
        Path root = Files.createTempDirectory("mini-build");                    // a scratch project
        try {                                                                   // always clean up
            Path main = Files.createDirectories(root.resolve("src/main/java/com/shop")), test = Files.createDirectories(root.resolve("src/test/java/com/shop")); // the convention
            Files.createDirectories(root.resolve("src/main/resources"));        // resources folder
            Files.writeString(root.resolve("src/main/resources/app.properties"), "greeting=Hello\n"); // a config file
            Files.writeString(main.resolve("Price.java"), "package com.shop;\npublic class Price { public static long withGst(long paise) { return paise * 118 / 100; } }\n"); // production code
            Files.writeString(test.resolve("PriceTest.java"), "package com.shop;\npublic class PriceTest { public static void run() { if (Price.withGst(10000) != 11800) throw new AssertionError(\"expected 11800 but was \" + Price.withGst(10000)); } }\n"); // its test
            System.out.println("== build 1 =="); System.out.println("result: " + (build(root) ? "BUILD SUCCESS" : "BUILD FAILURE")); // green
            Files.writeString(main.resolve("Price.java"), "package com.shop;\npublic class Price { public static long withGst(long paise) { return paise * 112 / 100; } }\n"); // someone breaks the rate
            try (var s = Files.walk(root.resolve("target"))) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } // "mvn clean"
            System.out.println("== build 2 (after clean, with a bug) =="); System.out.println("result: " + (build(root) ? "BUILD SUCCESS" : "BUILD FAILURE")); // red
        } finally { try (var s = Files.walk(root)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } } // remove the scratch project
    }                                                                           // end main
}                                                                               // end class
```

```text
== build 1 ==
[compile] 1 source file(s)
[resources] app.properties
[test] PASS com.shop.PriceTest
[package] target/app.jar, 900+ bytes
result: BUILD SUCCESS
== build 2 (after clean, with a bug) ==
[compile] 1 source file(s)
[resources] app.properties
[test] FAIL com.shop.PriceTest: expected 11800 but was 11200
[package] skipped: 1 test class(es) failed
result: BUILD FAILURE
```

This is **convention over configuration**: because the folders are standard, the build file doesn't have to say where sources, tests or resources live. A Maven project with no special needs has a `pom.xml` of about 20 lines.

## 5. Maven's `pom.xml`, line by line (not run: Maven isn't installed)
> **In one line:** a POM gives the project its coordinates, lists its dependencies with scopes, sets the Java version, and configures plugins; everything else comes from conventions and the parent POM.
>
> **Picture:** the label on a product box: who made it, what it's called, which version, and what's inside, with the factory's standard instructions printed on the back (the parent).

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0">                     <!-- the root element -->
  <modelVersion>4.0.0</modelVersion>                                     <!-- always 4.0.0 -->
  <groupId>com.shop</groupId>                                            <!-- your organisation, reversed domain -->
  <artifactId>shop-api</artifactId>                                      <!-- this project's name -->
  <version>1.4.0-SNAPSHOT</version>                                      <!-- SNAPSHOT = still in development -->
  <packaging>jar</packaging>                                             <!-- what "package" produces -->

  <properties>                                                           <!-- variables, used as ${...} -->
    <maven.compiler.release>21</maven.compiler.release>                  <!-- compile for Java 21 -->
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>   <!-- never depend on the OS default -->
    <jackson.version>2.17.1</jackson.version>                            <!-- one place to change a version -->
  </properties>

  <dependencies>                                                         <!-- what the code needs -->
    <dependency>                                                         <!-- a JSON library -->
      <groupId>com.fasterxml.jackson.core</groupId>                      <!-- G -->
      <artifactId>jackson-databind</artifactId>                          <!-- A -->
      <version>${jackson.version}</version>                              <!-- V, from the property -->
    </dependency>                                                        <!-- scope defaults to compile -->
    <dependency>                                                         <!-- a database driver -->
      <groupId>org.postgresql</groupId>                                  <!-- G -->
      <artifactId>postgresql</artifactId>                                <!-- A -->
      <version>42.7.3</version>                                          <!-- V -->
      <scope>runtime</scope>                                             <!-- not needed to compile, only to run (JDBC, Day 5) -->
    </dependency>                                                        <!-- end -->
    <dependency>                                                         <!-- the test framework -->
      <groupId>org.junit.jupiter</groupId>                               <!-- G -->
      <artifactId>junit-jupiter</artifactId>                             <!-- A -->
      <version>5.10.2</version>                                          <!-- V -->
      <scope>test</scope>                                                <!-- only for src/test, never in the jar -->
    </dependency>                                                        <!-- end -->
  </dependencies>

  <build>                                                                <!-- plugin settings -->
    <plugins>                                                            <!-- defaults are fine for most -->
      <plugin>                                                           <!-- runs tests in the "test" phase -->
        <groupId>org.apache.maven.plugins</groupId>                      <!-- G -->
        <artifactId>maven-surefire-plugin</artifactId>                   <!-- A -->
        <version>3.2.5</version>                                         <!-- pin plugin versions too -->
      </plugin>                                                          <!-- end -->
    </plugins>                                                           <!-- end -->
  </build>                                                               <!-- end -->
</project>                                                               <!-- end -->
```

The commands you'd use (not run here), with what each does:

| Command | Runs |
|---|---|
| `mvn compile` | `validate`, `compile` |
| `mvn test` | ... up to `test` (compiles and runs the tests) |
| `mvn package` | ... up to `package` (builds `target/shop-api-1.4.0-SNAPSHOT.jar`) |
| `mvn install` | ... up to `install` (copies the jar into `~/.m2/repository` so your other local projects can use it) |
| `mvn clean package` | the `clean` lifecycle (deletes `target/`), then up to `package` |
| `mvn -DskipTests package` | packages without running tests (use sparingly) |
| `mvn dependency:tree` | prints the resolved dependency tree, including what was omitted and why |
| `mvn -o package` | offline: only uses the local cache |

## 6. Versions: semantic versioning, SNAPSHOT and how Maven orders versions
> **In one line:** a version like `2.17.1` means major.minor.patch, `-SNAPSHOT` means "not released yet", and Maven compares versions part by part, with numbers compared as numbers and qualifiers in a fixed order: alpha < beta < milestone < rc < snapshot < release < sp.
>
> **Picture:** house numbers on a long street: 10 comes after 9 even though "1" sorts before "9" as text, and "10A" (a qualifier) comes before "11".

**Semantic versioning** (semver), followed by most libraries:
- **MAJOR** (`3.0.0`): breaking changes; your code may stop compiling or behaving the same.
- **MINOR** (`2.18.0`): new features, backward compatible.
- **PATCH** (`2.17.2`): bug fixes only.

Not every library follows it strictly, which is why tests matter after any upgrade.

**SNAPSHOT:** `1.4.0-SNAPSHOT` means "the code that will become 1.4.0". Its content changes on every build, so a release must never depend on a SNAPSHOT: the same version number would mean different code on different days. The Maven release process replaces `-SNAPSHOT` with a fixed version.

**Ordering is not text ordering.** As strings, `"1.10" < "1.9"`. Maven compares item by item:
1. Lower-case the version, treat every change between digits and letters as a `-` (`1.0rc1` = `1.0-rc-1`), then split it at `-` into groups and each group at `.`.
2. Numbers compare as numbers. Before comparing, trailing "nothing" items (a `0`, or a release qualifier) are dropped at the end of the version and just before each `-`, so `1` = `1.0` = `1.0.0` and `1.0-RC1` = `1-rc-1`. After that, a missing item counts as `0` against a number and as *release* against a qualifier.
3. Qualifiers have a rank: `alpha` (`a`) < `beta` (`b`) < `milestone` (`m`) < `rc` (`cr`) < `snapshot` < *release* (no qualifier; also `ga`, `final`, `release`) < `sp`. Unknown qualifiers come after these, in text order.
4. A number beats any qualifier in the same position (`1.0.1` > `1.0-sp1`).

The program below is a **simplified model** of Maven's `ComparableVersion`: it covers the common cases above, not every edge of the real class:

```java
import java.util.*;                                                              // lists, comparator

public class VersionOrder {                                                     // a simplified Maven version comparator
    static final List<String> RANK = List.of("alpha", "beta", "milestone", "rc", "snapshot", "", "sp"); // known qualifiers, lowest first
    static List<Object> items(String v) {                                       // "1.0-RC1" -> [1, "rc", 1]
        List<Object> out = new ArrayList<>();                                   // Long or String items
        String s = v.toLowerCase(Locale.ROOT).replaceAll("(?<=\\d)(?=[^\\d.-])|(?<=[^\\d.-])(?=\\d)", "-"); // a digit/letter change counts as -
        for (String group : s.split("-")) {                                     // groups between dashes
            List<Object> g = new ArrayList<>();                                 // this group's items
            for (String tok : group.split("\\.")) {                             // items between dots
                if (tok.isEmpty()) continue;                                    // "1..2"
                if (tok.chars().allMatch(Character::isDigit)) g.add(Long.parseLong(tok)); // a number
                else g.add(switch (tok) { case "a" -> "alpha"; case "b" -> "beta"; case "m" -> "milestone"; case "cr" -> "rc"; case "ga", "final", "release" -> ""; default -> tok; }); // aliases
            }                                                                   // end items
            while (!g.isEmpty() && (g.get(g.size() - 1).equals(0L) || g.get(g.size() - 1).equals(""))) g.remove(g.size() - 1); // normalize: drop trailing 0 / release
            out.addAll(g);                                                      // keep the rest
        }                                                                       // end groups
        return out;                                                             // items
    }                                                                           // end items
    static int cmpItem(Object a, Object b) {                                    // compare one position
        if (a instanceof Long x && b instanceof Long y) return Long.compare(x, y); // numbers numerically
        if (a instanceof Long) return 1;                                        // a number beats a qualifier
        if (b instanceof Long) return -1;                                       // ...from either side
        String p = (String) a, q = (String) b;                                  // two qualifiers
        int rp = RANK.indexOf(p), rq = RANK.indexOf(q);                         // known ranks (-1 = unknown)
        if (rp >= 0 && rq >= 0) return Integer.compare(rp, rq);                 // both known
        if (rp >= 0) return -1; if (rq >= 0) return 1;                          // unknown ones come after known ones
        return p.compareTo(q);                                                  // two unknowns: text order
    }                                                                           // end cmpItem
    static int compare(String v1, String v2) {                                  // the whole version
        List<Object> a = items(v1), b = items(v2);                              // items
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {                // position by position
            Object x = i < a.size() ? a.get(i) : (b.get(i) instanceof Long ? (Object) 0L : ""); // pad: 0 against a number, release against a qualifier
            Object y = i < b.size() ? b.get(i) : (a.get(i) instanceof Long ? (Object) 0L : ""); // same for the other side
            int c = cmpItem(x, y); if (c != 0) return c;                        // first difference decides
        }                                                                       // end loop
        return 0;                                                               // equal
    }                                                                           // end compare
    public static void main(String[] args) {                                    // entry point
        List<String> vs = new ArrayList<>(List.of("1.10", "1.9", "1.0", "1", "1.0-SNAPSHOT", "1.0-alpha1", "1.0-beta", "1.0-RC1", "1.0-M2", "1.0-sp1", "1.0.1", "1.0-ga", "2.0.0-rc2", "1.0-foo")); // a mixed bag
        System.out.println("as text:  " + vs.stream().sorted().toList());       // the wrong order
        vs.sort(VersionOrder::compare);                                         // Maven-style order
        System.out.println("as Maven: " + vs);                                  // the right order
        System.out.println("1 == 1.0.0? " + (compare("1", "1.0.0") == 0) + ";  1.0 == 1.0-ga? " + (compare("1.0", "1.0-ga") == 0)); // equalities
        System.out.println("items of 1.0rc1: " + items("1.0rc1") + ", of 1.0.0-RC1: " + items("1.0.0-RC1")); // the split and the normalize step
    }                                                                           // end main
}                                                                               // end class
```

```text
as text:  [1, 1.0, 1.0-M2, 1.0-RC1, 1.0-SNAPSHOT, 1.0-alpha1, 1.0-beta, 1.0-foo, 1.0-ga, 1.0-sp1, 1.0.1, 1.10, 1.9, 2.0.0-rc2]
as Maven: [1.0-alpha1, 1.0-beta, 1.0-M2, 1.0-RC1, 1.0-SNAPSHOT, 1.0, 1, 1.0-ga, 1.0-sp1, 1.0-foo, 1.0.1, 1.9, 1.10, 2.0.0-rc2]
1 == 1.0.0? true;  1.0 == 1.0-ga? true
items of 1.0rc1: [1, rc, 1], of 1.0.0-RC1: [1, rc, 1]
```

**Dry run 1: comparing `1.0-RC1` with `1.0-SNAPSHOT`**

| Step | `1.0-RC1` | `1.0-SNAPSHOT` | Result |
|---|---|---|---|
| Split into groups | `[1, 0]`, `[rc]`, `[1]` | `[1, 0]`, `[snapshot]` | `RC1` becomes `rc-1`, then split at `-` and `.` |
| Normalize | `[1, rc, 1]` | `[1, snapshot]` | the trailing `0` of each group is dropped |
| Position 0 | `1` | `1` | equal numbers |
| Position 1 | `rc` (rank 3) | `snapshot` (rank 4) | rc < snapshot → **`1.0-RC1` is smaller** |

So a SNAPSHOT of 1.0 counts as newer than its release candidates, and the final `1.0` is newer than both. Version **ranges** such as `[1.0,2.0)` ("at least 1.0, below 2.0") use the same ordering. Ranges are legal in Maven but make builds unrepeatable, so most teams pin exact versions.

## 7. Dependencies, transitive dependencies and scopes
> **In one line:** declaring one library pulls in its own dependencies too (transitively), and the scope decides on which classpath each one appears: compiling, running, testing, or none of them in the final jar.
>
> **Picture:** inviting one friend to dinner who brings their partner, who brings their child: you set one place, three people arrive, and some only stay for dessert (scopes).

| Maven scope | Gradle configuration | On the compile classpath? | At runtime? | In tests? | Passed on transitively? | Typical use |
|---|---|---|---|---|---|---|
| `compile` (default) | `implementation` / `api` | yes | yes | yes | yes (Gradle: only `api`) | libraries your code calls (Jackson) |
| `provided` | `compileOnly` | yes | no (the server supplies it) | yes | no | the Servlet API inside Tomcat, Lombok |
| `runtime` | `runtimeOnly` | no | yes | yes | yes | JDBC drivers (code only uses `java.sql`) |
| `test` | `testImplementation` | tests only | no | yes | no | JUnit, Mockito, Testcontainers |
| `import` (in `dependencyManagement`) | `platform(...)` | n/a | n/a | n/a | n/a | importing a BOM's versions |

Two rules that explain many surprises:
- **Gradle's `implementation` hides a dependency from your consumers; `api` exposes it.** If your library's public methods return Jackson types, use `api`. Otherwise use `implementation`, so consumers can't accidentally depend on it and you can change it freely.
- **Don't rely on a transitive dependency you use directly.** If your code imports a class that only arrives through another library, declare it yourself. Otherwise an upgrade of that other library can silently remove it. `mvn dependency:analyze` reports "used undeclared" and "declared unused".

**Optional dependencies and exclusions:** a library can mark a dependency `<optional>true</optional>` (it isn't passed on), and you can cut a transitive dependency with `<exclusions>` (Maven) or `exclude(group = ..., module = ...)` (Gradle), for example to swap one logging backend for another.

## 8. Version conflicts: Maven's nearest-wins vs Gradle's highest-wins
> **In one line:** when the dependency tree asks for two versions of the same library, Maven picks the one **nearest** the root (the first declared on a tie), while Gradle picks the **highest**; either way only one version ends up on the classpath.
>
> **Picture:** two relatives giving you directions: Maven believes whoever is closest to you, Gradle believes whoever has the newest map.

Example tree: `app` needs `A:1.0` and `B:1.0`; `A:1.0` needs `C:1.0`; `B:1.0` needs `D:1.0`, which needs `C:2.0`.

**Dry run 2: resolving `C`**

| Step | Maven (breadth-first, nearest wins) | Gradle (highest wins) |
|---|---|---|
| Depth 1 | `A:1.0` ✓, `B:1.0` ✓ | requests: A 1.0, B 1.0 |
| Depth 2 | `C:1.0` (via A) ✓ first `C` seen; `D:1.0` (via B) ✓ | requests: C 1.0, D 1.0 |
| Depth 3 | `C:2.0` (via D) ✗ omitted: `C` already chosen nearer | requests: C 2.0 |
| Result | **C 1.0**, even though D was built against C 2.0 | **C 2.0**, the highest requested |
| Risk | D calls a method added in C 2.0 → `NoSuchMethodError` at runtime (section 14) | A gets a newer C than it was tested with; fine if C stays backward compatible |

The program simulates both strategies on this tree and on a second one, where choosing a higher version brings in new dependencies (Gradle repeats the selection until nothing changes):

```java
import java.util.*;                                                              // maps, queues

public class ConflictResolution {                                               // Maven nearest-wins vs Gradle highest-wins
    static Map<String, List<String>> repo = new HashMap<>();                    // "A:1.0" -> its dependencies
    static void deps(String gav, String... ds) { repo.put(gav, List.of(ds)); }  // describe one artifact
    static String name(String gav) { return gav.substring(0, gav.indexOf(':')); } // "C:2.0" -> "C"
    static int ver(String gav) { return (int) Math.round(Double.parseDouble(gav.substring(gav.indexOf(':') + 1)) * 10); } // "2.0" -> 20 (simple versions only)
    static Map<String, String> maven(String root) {                             // breadth-first; first seen wins
        Map<String, String> chosen = new LinkedHashMap<>(); Deque<String> q = new ArrayDeque<>(repo.get(root)); // start with direct deps
        while (!q.isEmpty()) {                                                  // level by level
            String g = q.poll();                                                // next node
            if (chosen.containsKey(name(g))) { if (!chosen.get(name(g)).equals(g)) System.out.println("  maven: omitted " + g + " (conflict with " + chosen.get(name(g)) + ")"); continue; } // nearer one already won
            chosen.put(name(g), g); q.addAll(repo.getOrDefault(g, List.of()));  // take it, then visit its children
        }                                                                       // end loop
        return chosen;                                                          // one version per artifact
    }                                                                           // end maven
    static Map<String, String> gradle(String root) {                            // highest requested version, repeated until stable
        Map<String, String> sel = new TreeMap<>();                              // artifact -> selected version
        for (int round = 1; ; round++) {                                        // fixpoint
            Map<String, String> want = new TreeMap<>(); Deque<String> q = new ArrayDeque<>(repo.get(root)); Set<String> seen = new HashSet<>(); // walk the graph with the current selection
            while (!q.isEmpty()) {                                              // every edge
                String g = q.poll();                                            // a requested version
                want.merge(name(g), g, (x, y) -> ver(x) >= ver(y) ? x : y);     // keep the highest request
                String use = sel.getOrDefault(name(g), g);                      // follow the selected version's deps
                if (seen.add(use)) q.addAll(repo.getOrDefault(use, List.of())); // once per node
            }                                                                   // end walk
            if (want.equals(sel)) return sel;                                   // nothing changed: done
            System.out.println("  gradle round " + round + ": " + want.values()); // progress
            sel = want;                                                         // try again with the new selection
        }                                                                       // end rounds
    }                                                                           // end gradle
    public static void main(String[] args) {                                    // entry point
        deps("app", "A:1.0", "B:1.0"); deps("A:1.0", "C:1.0"); deps("B:1.0", "D:1.0"); deps("D:1.0", "C:2.0"); // tree 1 (dry run 2)
        System.out.println("tree 1"); Map<String, String> m = maven("app"); System.out.println("  maven:  " + m.values()); // nearest wins
        System.out.println("  gradle: " + gradle("app").values());              // highest wins
        repo.clear();                                                           // tree 2: a newer version brings a new dependency
        deps("app", "A:1.0", "B:1.0"); deps("A:1.0", "C:1.0"); deps("B:1.0", "C:1.1"); deps("C:1.1", "E:2.0"); deps("C:1.0"); // C 1.1 needs E
        System.out.println("tree 2"); System.out.println("  maven:  " + maven("app").values()); // C 1.0, so no E at all
        System.out.println("  gradle: " + gradle("app").values());              // C 1.1 and therefore E 2.0
    }                                                                           // end main
}                                                                               // end class
```

```text
tree 1
  maven: omitted C:2.0 (conflict with C:1.0)
  maven:  [A:1.0, B:1.0, C:1.0, D:1.0]
  gradle round 1: [A:1.0, B:1.0, C:2.0, D:1.0]
  gradle: [A:1.0, B:1.0, C:2.0, D:1.0]
tree 2
  maven: omitted C:1.1 (conflict with C:1.0)
  maven:  [A:1.0, B:1.0, C:1.0]
  gradle round 1: [A:1.0, B:1.0, C:1.1, E:2.0]
  gradle: [A:1.0, B:1.0, C:1.1, E:2.0]
```

How to take control instead of hoping:
- **Maven:** pin the version in `<dependencyManagement>` (it overrides both direct and transitive versions), or declare the dependency directly at depth 1 (nearest wins). Read `mvn dependency:tree -Dverbose` to see "omitted for conflict".
- **Gradle:** use `constraints { implementation("g:C:2.0") }` or a platform/BOM, `strictly(...)` for hard limits, `failOnVersionConflict()` to make every conflict an error, and `gradle dependencies` / `dependencyInsight --dependency C` to see why a version won.
- **Both:** keep library families aligned with a BOM (for example `jackson-bom`, or Spring Boot's, which manages hundreds of versions so they're known to work together).

## 9. Maven's lifecycle: phases, plugins and goals
> **In one line:** Maven has a fixed list of phases; asking for one runs every phase before it, and each phase does nothing by itself: plugin goals bound to it do the work.
>
> **Picture:** an assembly line with numbered stations: asking for "station 5" means the product passes stations 1 to 4 first, and each station is just a spot where tools (plugins) are fixed.

The default lifecycle (main phases; there are more in-between ones like `process-resources`):

| Phase | Default goal bound to it (for a jar) | What happens |
|---|---|---|
| `validate` | none | the POM is checked |
| `compile` | `resources:resources`, `compiler:compile` | copy resources, compile `src/main/java` |
| `test` | `resources:testResources`, `compiler:testCompile`, `surefire:test` | compile and run unit tests; a failure stops the build |
| `package` | `jar:jar` | build the jar in `target/` |
| `verify` | none by default (`failsafe:verify` if configured) | integration-test checks, quality gates |
| `install` | `install:install` | copy to `~/.m2/repository` |
| `deploy` | `deploy:deploy` | upload to a remote repository |

Separate lifecycles exist for `clean` (delete `target/`) and `site` (documentation). You can also run a goal directly, without the lifecycle: `mvn dependency:tree`.

The simulation shows which goals run for a given command, including a plugin you bind yourself (here, a code-style check bound to `validate`):

```java
import java.util.*;                                                              // lists and maps

public class Lifecycle {                                                        // which goals does "mvn <phases>" run?
    static final List<String> DEFAULT = List.of("validate", "compile", "test", "package", "verify", "install", "deploy"); // main phases, in order
    static final Map<String, List<String>> BINDINGS = new LinkedHashMap<>();    // phase -> goals
    static List<String> run(String... phases) {                                 // like typing "mvn clean package"
        List<String> out = new ArrayList<>();                                   // goals executed
        for (String ph : phases) {                                              // each requested phase
            if (ph.equals("clean")) { out.add("clean:clean"); continue; }       // the clean lifecycle has its own phase
            if (ph.contains(":")) { out.add(ph); continue; }                    // a goal run directly, no lifecycle
            for (String p : DEFAULT.subList(0, DEFAULT.indexOf(ph) + 1)) out.addAll(BINDINGS.getOrDefault(p, List.of())); // every phase up to it
        }                                                                       // end phases
        return out;                                                             // in order
    }                                                                           // end run
    public static void main(String[] args) {                                    // entry point
        BINDINGS.put("compile", List.of("resources:resources", "compiler:compile")); // default bindings for jar packaging
        BINDINGS.put("test", List.of("resources:testResources", "compiler:testCompile", "surefire:test")); // tests
        BINDINGS.put("package", List.of("jar:jar")); BINDINGS.put("install", List.of("install:install")); BINDINGS.put("deploy", List.of("deploy:deploy")); // packaging and publishing
        System.out.println("mvn compile        -> " + run("compile"));          // two goals
        System.out.println("mvn package        -> " + run("package"));          // includes the tests
        System.out.println("mvn clean install  -> " + run("clean", "install")); // clean first
        BINDINGS.put("validate", List.of("checkstyle:check"));                  // your own binding in <executions>
        System.out.println("with checkstyle:   mvn test -> " + run("test"));     // now runs first
        System.out.println("mvn dependency:tree -> " + run("dependency:tree"));  // a goal on its own
    }                                                                           // end main
}                                                                               // end class
```

```text
mvn compile        -> [resources:resources, compiler:compile]
mvn package        -> [resources:resources, compiler:compile, resources:testResources, compiler:testCompile, surefire:test, jar:jar]
mvn clean install  -> [clean:clean, resources:resources, compiler:compile, resources:testResources, compiler:testCompile, surefire:test, jar:jar, install:install]
with checkstyle:   mvn test -> [checkstyle:check, resources:resources, compiler:compile, resources:testResources, compiler:testCompile, surefire:test]
mvn dependency:tree -> [dependency:tree]
```

`mvn install` is often run out of habit, but `mvn verify` is enough to check everything. `install` only matters when *another local project* needs your freshly built jar.

## 10. Gradle: a build script, a task graph and up-to-date checks
> **In one line:** a Gradle build is a graph of tasks with declared inputs and outputs; Gradle runs the tasks needed for what you asked, in dependency order, and skips any task whose inputs and outputs haven't changed since last time.
>
> **Picture:** a to-do list where each item says what it needs first, and a helper who crosses out items whose ingredients haven't changed since yesterday.

The equivalent of section 5's POM in the Kotlin DSL (not run: Gradle isn't installed):

```kotlin
plugins {                                                               // what this build can do
    java                                                                // compileJava, test, jar, ...
    application                                                         // adds "run" and a main class setting
}
group = "com.shop"                                                      // G
version = "1.4.0-SNAPSHOT"                                              // V (the A is the folder or settings name)
java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }     // compile with JDK 21
repositories { mavenCentral() }                                         // where to download from
dependencies {                                                          // configurations instead of scopes
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.1") // compile + runtime, not exposed
    runtimeOnly("org.postgresql:postgresql:42.7.3")                     // runtime only
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")        // tests only
}
application { mainClass = "com.shop.App" }                              // for "gradle run"
tasks.test { useJUnitPlatform() }                                       // run JUnit 5 tests
```

Typical commands (not run): `./gradlew build` (compile, test, jar, checks), `./gradlew test --tests '*PriceTest'`, `./gradlew dependencies`, `./gradlew bootRun` (Spring Boot). Always use the wrapper `./gradlew`, so everyone uses the version pinned in `gradle/wrapper/gradle-wrapper.properties`.

**Dry run 3: `gradle build` on a small task graph**

Edges ("needs"): `build` → `assemble`, `check`; `assemble` → `jar`; `jar` → `classes`; `check` → `test`; `test` → `classes`, `testClasses`; `testClasses` → `classes`; `classes` → `compileJava`, `processResources`.

| Step | Ready tasks (all needs done), alphabetical | Run | Why |
|---|---|---|---|
| 1 | `compileJava`, `processResources` | `compileJava` | first alphabetically |
| 2 | `processResources` | `processResources` | |
| 3 | `classes` | `classes` | both needs done |
| 4 | `jar`, `testClasses` | `jar` | |
| 5 | `assemble`, `testClasses` | `assemble` | |
| 6 | `testClasses` | `testClasses` | |
| 7 | `test` | `test` | |
| 8 | `check` | `check` | |
| 9 | `build` | `build` | everything below it is done |

Real Gradle may order independent tasks differently (and run them in parallel). The guarantee is only "every task after its dependencies". The program does this topological sort (Kahn's algorithm), detects a cycle, and then simulates **up-to-date checks**: each task's fingerprint is a hash of its inputs and its dependencies' fingerprints, so changing one source file reruns exactly the tasks downstream of it:

```java
import java.util.*;                                                              // graphs

public class TaskGraph {                                                        // Gradle-style ordering and incremental builds
    static Map<String, List<String>> needs = new TreeMap<>();                   // task -> tasks it depends on
    static void task(String t, String... ds) { needs.put(t, List.of(ds)); for (String d : ds) needs.putIfAbsent(d, List.of()); } // declare
    static List<String> order(String goal) {                                    // Kahn's algorithm on the tasks reachable from goal
        Set<String> want = new TreeSet<>(); Deque<String> st = new ArrayDeque<>(List.of(goal)); // collect the reachable tasks
        while (!st.isEmpty()) { String t = st.pop(); if (want.add(t)) st.addAll(needs.get(t)); } // depth-first collect
        Map<String, Integer> pending = new TreeMap<>(); for (String t : want) pending.put(t, needs.get(t).size()); // unmet needs per task
        List<String> out = new ArrayList<>(); TreeSet<String> ready = new TreeSet<>(); // result and the ready set (alphabetical)
        pending.forEach((t, n) -> { if (n == 0) ready.add(t); });               // tasks with no needs
        while (!ready.isEmpty()) {                                              // repeatedly run a ready task
            String t = ready.pollFirst(); out.add(t);                           // alphabetical first
            for (String u : want) if (needs.get(u).contains(t) && pending.merge(u, -1, Integer::sum) == 0) ready.add(u); // unlock dependants
        }                                                                       // end loop
        if (out.size() < want.size()) throw new IllegalStateException("cycle among " + want.stream().filter(x -> !out.contains(x)).toList()); // leftovers form a cycle
        return out;                                                             // a valid order
    }                                                                           // end order
    static Map<String, Integer> lastRun = new HashMap<>();                      // task -> fingerprint of its last run
    static void build(String goal, Map<String, String> inputs) {                // run, skipping up-to-date tasks
        Map<String, Integer> fp = new HashMap<>(); List<String> ran = new ArrayList<>(), skipped = new ArrayList<>(); // this build's fingerprints
        for (String t : order(goal)) {                                          // dependency order
            int h = Objects.hash(inputs.getOrDefault(t, ""), needs.get(t).stream().map(fp::get).toList()); // own inputs + upstream fingerprints
            fp.put(t, h);                                                       // remember
            if (Objects.equals(lastRun.get(t), h)) skipped.add(t); else { ran.add(t); lastRun.put(t, h); } // UP-TO-DATE or run
        }                                                                       // end tasks
        System.out.println("  ran " + ran + (skipped.isEmpty() ? "" : ", UP-TO-DATE " + skipped)); // report
    }                                                                           // end build
    public static void main(String[] args) {                                    // entry point
        task("build", "assemble", "check"); task("assemble", "jar"); task("jar", "classes"); task("check", "test"); // the java plugin's graph, simplified
        task("test", "classes", "testClasses"); task("testClasses", "classes"); task("classes", "compileJava", "processResources"); // dry run 3
        System.out.println("gradle build order: " + order("build"));            // the dry run
        System.out.println("gradle jar order:   " + order("jar"));              // only what jar needs
        Map<String, String> in = new HashMap<>(Map.of("compileJava", "Price.java v1", "processResources", "app.properties v1", "testClasses", "PriceTest.java v1")); // file contents (as labels)
        System.out.println("first build:"); build("build", in);                 // everything runs
        System.out.println("nothing changed:"); build("build", in);             // everything skipped
        in.put("testClasses", "PriceTest.java v2"); System.out.println("a test file changed:"); build("build", in); // only the test side
        in.put("processResources", "app.properties v2"); System.out.println("a resource changed:"); build("build", in); // classes and everything after
        task("classes", "compileJava", "processResources", "build");            // someone adds a bad dependency
        try { order("build"); } catch (IllegalStateException e) { System.out.println("cycle detected: " + e.getMessage()); } // Gradle refuses too
    }                                                                           // end main
}                                                                               // end class
```

```text
gradle build order: [compileJava, processResources, classes, jar, assemble, testClasses, test, check, build]
gradle jar order:   [compileJava, processResources, classes, jar]
first build:
  ran [compileJava, processResources, classes, jar, assemble, testClasses, test, check, build]
nothing changed:
  ran [], UP-TO-DATE [compileJava, processResources, classes, jar, assemble, testClasses, test, check, build]
a test file changed:
  ran [testClasses, test, check, build], UP-TO-DATE [compileJava, processResources, classes, jar, assemble]
a resource changed:
  ran [processResources, classes, jar, assemble, testClasses, test, check, build], UP-TO-DATE [compileJava]
cycle detected: cycle among [assemble, build, check, classes, jar, test, testClasses]
```

The up-to-date idea is why a second `gradle build` with no changes takes a second or two. Gradle's **build cache** goes further: it stores task outputs by fingerprint and reuses them across machines (CI and laptops). Maven has had incremental compilation for a long time, but it decides by phase, not per task with fingerprints, so it usually re-runs more than Gradle.

## 11. Maven vs Gradle at a glance
> **In one line:** Maven is declarative, fixed and predictable; Gradle is a programmable task graph that's faster and more flexible; both use the same repositories and layout, and both are first-class for Spring Boot.
>
> **Picture:** a fixed set menu versus cooking to order: one is the same every time, the other adapts but needs a cook who knows the kitchen.

| | Maven | Gradle |
|---|---|---|
| Build file | `pom.xml` (XML, declarative) | `build.gradle.kts` or `build.gradle` (code) |
| Model | fixed lifecycle of phases + plugin goals | graph of tasks with inputs and outputs |
| Conflict resolution | nearest wins (then first declared) | highest wins (with constraints and strict versions) |
| Incremental builds | limited | up-to-date checks, a build cache, a daemon |
| Customisation | write or configure a plugin | a few lines of script (easy to overdo) |
| Learning curve | gentle, very uniform across projects | steeper; projects differ more |
| Wrapper | `mvnw` | `gradlew` |
| Common in | enterprise Java, older projects, many Spring codebases | Android, large multi-module builds, newer projects |
| Spring Boot | `spring-boot-starter-parent`, `spring-boot-maven-plugin` | `org.springframework.boot` plugin + dependency management |

Interview answer in one sentence: *"Both resolve dependencies from Maven repositories and use the same layout; Maven gives a standard, declarative lifecycle, while Gradle gives a faster, incremental task graph with more flexibility, and I'd follow whatever the team already uses."*

## 12. Repositories, caches, wrappers and reproducible builds
> **In one line:** artifacts come from remote repositories into a local cache, every download can be checked with a checksum, and a wrapper plus pinned versions make the same commit build the same way everywhere.
>
> **Picture:** a central warehouse, your own pantry, and a seal on every package so you notice if someone tampered with it.

Where an artifact `com.shop:shop-api:1.4.0` lives:

```text
~/.m2/repository/com/shop/shop-api/1.4.0/shop-api-1.4.0.jar          (Maven's local cache: groupId dots become folders)
~/.m2/repository/com/shop/shop-api/1.4.0/shop-api-1.4.0.pom          (its description, including its dependencies)
https://repo.maven.apache.org/maven2/com/shop/shop-api/1.4.0/...      (Maven Central uses the same path)
~/.gradle/caches/modules-2/files-2.1/com.shop/shop-api/1.4.0/<sha1>/   (Gradle's cache, keyed by checksum)
```

Each artifact on Maven Central comes with `.sha1`/`.md5` (and often `.asc` signature) files. The program shows what verifying a checksum means, on a jar it builds itself, and why a changed jar is detected:

```java
import java.nio.file.*;                                                          // files
import java.security.MessageDigest;                                             // SHA-256
import java.util.*;                                                              // HexFormat, Comparator
import java.util.spi.ToolProvider;                                               // javac, jar

public class Checksums {                                                        // what "verify the checksum" means
    static String sha256(Path p) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))); } // hash of the bytes
    public static void main(String[] args) throws Exception {                   // entry point
        Path d = Files.createTempDirectory("checksums");                        // scratch folder
        try {                                                                   // always clean up
            Files.writeString(d.resolve("Lib.java"), "public class Lib { public static int answer() { return 42; } }\n"); // a tiny library
            ToolProvider.findFirst("javac").orElseThrow().run(System.out, System.err, "-d", d.resolve("c").toString(), d.resolve("Lib.java").toString()); // compile
            Path jar = d.resolve("lib-1.0.jar");                                // the artifact
            ToolProvider.findFirst("jar").orElseThrow().run(System.out, System.err, "--create", "--file", jar.toString(), "--date", "2026-01-01T00:00:00Z", "-C", d.resolve("c").toString(), "."); // fixed timestamps = reproducible
            String published = sha256(jar);                                     // what the repository would publish next to the jar
            System.out.println("published sha256 length " + published.length() + " hex chars"); // 64
            System.out.println("download intact:   " + (sha256(jar).equals(published) ? "checksum OK" : "MISMATCH")); // same bytes
            byte[] b = Files.readAllBytes(jar); b[b.length / 2] ^= 1; Files.write(jar, b); // one bit flipped in transit (or by an attacker)
            System.out.println("one bit changed:   " + (sha256(jar).equals(published) ? "checksum OK" : "MISMATCH, refuse to use it")); // detected
            Path jar2 = d.resolve("again.jar");                                 // rebuild from the same source
            ToolProvider.findFirst("jar").orElseThrow().run(System.out, System.err, "--create", "--file", jar2.toString(), "--date", "2026-01-01T00:00:00Z", "-C", d.resolve("c").toString(), "."); // same inputs, same date
            System.out.println("rebuilt jar:       " + (sha256(jar2).equals(published) ? "byte-for-byte identical (reproducible)" : "different bytes")); // reproducible build
        } finally { try (var s = Files.walk(d)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } } // remove the scratch folder
    }                                                                           // end main
}                                                                               // end class
```

```text
published sha256 length 64 hex chars
download intact:   checksum OK
one bit changed:   MISMATCH, refuse to use it
rebuilt jar:       byte-for-byte identical (reproducible)
```

Without `--date`, every jar has the current time in its zip entries, so two builds of the same code produce different bytes. Maven's `project.build.outputTimestamp` property and Gradle's `isPreserveFileTimestamps = false` exist for exactly this.

Habits for repeatable, safe builds:
- **Commit the wrapper** (`mvnw`, `gradlew` and their small properties files) and pin plugin versions, so a new laptop and CI build identically.
- **Pin dependency versions;** avoid ranges and `LATEST`. Gradle can write a **lockfile** (`gradle dependencies --write-locks`); Maven teams rely on pinned versions and BOMs.
- **Verify downloads:** Gradle's `gradle/verification-metadata.xml` checks checksums and signatures; companies proxy Central through a mirror (Nexus, Artifactory) that scans artifacts.
- **Never commit `target/` or `build/`**, and never commit jars of dependencies.
- **Scan for vulnerable versions** (OWASP Dependency-Check, GitHub Dependabot), and upgrade with tests running.

## 13. Multi-module projects, dependencyManagement, BOMs and starters
> **In one line:** a large project is split into modules that depend on each other inside one build, versions are managed in one place (a parent POM or a BOM), and Spring Boot's starters are just dependencies that bundle a tested set of libraries.
>
> **Picture:** a housing society with one management office: each flat (module) is separate, but water and electricity contracts (versions) are negotiated once for everyone.

```text
shop/                         parent: <packaging>pom</packaging>, lists <modules>, holds <dependencyManagement>
├── shop-domain/              plain Java: records, rules (no Spring)
├── shop-persistence/         JDBC or JPA repositories; depends on shop-domain
├── shop-api/                 controllers; depends on shop-domain and shop-persistence; builds the runnable jar
└── pom.xml
```

Splitting keeps dependencies pointing one way (the API knows the domain, the domain knows nothing about the API), the same rule as Day 7's layers, now enforced by the build. If `shop-domain` tries to import a controller class, compilation fails.

`dependencyManagement` (Maven) declares versions **without adding dependencies**. Child modules then write only `groupId` and `artifactId`:

```xml
<dependencyManagement>                                                   <!-- versions only; adds nothing by itself -->
  <dependencies>                                                         <!-- the managed list -->
    <dependency>                                                         <!-- import a BOM: hundreds of aligned versions -->
      <groupId>org.springframework.boot</groupId>                        <!-- G -->
      <artifactId>spring-boot-dependencies</artifactId>                  <!-- the BOM -->
      <version>3.3.0</version>                                           <!-- one number to upgrade -->
      <type>pom</type>                                                   <!-- it is a POM, not a jar -->
      <scope>import</scope>                                              <!-- copy its managed versions here -->
    </dependency>                                                        <!-- end -->
  </dependencies>                                                        <!-- end -->
</dependencyManagement>                                                  <!-- end -->
```

**Spring Boot starters** (Day 9) are ordinary dependencies with almost no code. `spring-boot-starter-web` pulls in Spring MVC, an embedded Tomcat and Jackson, in versions the Boot team has tested together. Because the Boot BOM manages their versions, you write no version numbers at all:

```xml
<dependency>                                                             <!-- web apps: MVC + Tomcat + Jackson -->
  <groupId>org.springframework.boot</groupId>                            <!-- G -->
  <artifactId>spring-boot-starter-web</artifactId>                       <!-- A; version comes from the BOM -->
</dependency>                                                            <!-- end -->
```

And `spring-boot-maven-plugin` (or the Gradle plugin's `bootJar`) builds the **fat jar**: your classes in `BOOT-INF/classes`, every dependency jar in `BOOT-INF/lib`, and a small launcher as the manifest's `Main-Class` that knows how to load jars nested inside a jar (the plain JVM can't).

## 14. How it works inside: the classpath, version clashes and nested jars
> **In one line:** the JVM loads each class from the **first** classpath entry that has it, checks method calls only when they run, and can't read jars nested inside a jar; those three facts explain `NoSuchMethodError`, "works on my machine" shadowing, and why Spring Boot ships its own launcher.
>
> **Picture:** a librarian who takes the first book with the right title from a list of shelves, never checks whether it's the edition your notes refer to, and can't open a box of books stored on one of those shelves.

A build tool's final product is just a **classpath**: an ordered list of jars. Everything that goes wrong after resolution goes wrong here. This program reproduces the three classic failures with real `javac`, `jar` and `java` runs:

```java
import java.nio.file.*;                                                          // files
import java.util.*;                                                              // lists
import java.util.spi.ToolProvider;                                               // javac, jar

public class ClasspathLab {                                                     // three classpath failures, reproduced
    static Path root;                                                           // scratch folder
    static void javac(String out, String cp, String... files) {                 // compile into a folder
        List<String> a = new ArrayList<>(List.of("-d", root.resolve(out).toString())); if (cp != null) { a.add("-cp"); a.add(cp); } // options
        for (String f : files) a.add(root.resolve(f).toString());               // sources
        if (ToolProvider.findFirst("javac").orElseThrow().run(System.out, System.err, a.toArray(String[]::new)) != 0) throw new IllegalStateException("compile failed"); // stop on errors
    }                                                                           // end javac
    static String jar(String name, String dir) {                                // package a folder
        String j = root.resolve(name).toString();                               // jar path
        ToolProvider.findFirst("jar").orElseThrow().run(System.out, System.err, "--create", "--file", j, "-C", root.resolve(dir).toString(), "."); // zip it
        return j;                                                               // where it is
    }                                                                           // end jar
    static String java(String cp, String main) throws Exception {               // run in a child JVM, return its first output line
        Process p = new ProcessBuilder(ProcessHandle.current().info().command().orElse("java"), "-cp", cp, main).redirectErrorStream(true).start(); // java -cp ... Main
        String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); // all output
        return out.lines().findFirst().orElse("").replaceAll("\\s+at .*", "");   // first line only (skip stack frames)
    }                                                                           // end java
    static void write(String file, String code) throws Exception { Path p = root.resolve(file); Files.createDirectories(p.getParent()); Files.writeString(p, code); } // a source file
    public static void main(String[] args) throws Exception {                   // entry point
        root = Files.createTempDirectory("classpath-lab"); String sep = java.io.File.pathSeparator; // ":" on Linux
        try {                                                                   // always clean up
            // 1. compiled against v2, run with v1 -> NoSuchMethodError
            write("v1/com/money/Fmt.java", "package com.money; public class Fmt { public static String rupees(long p) { return \"Rs \" + p / 100; } }"); // old API
            write("v2/com/money/Fmt.java", "package com.money; public class Fmt { public static String rupees(long p) { return \"Rs \" + p / 100; } public static String rupees(long p, boolean paise) { return \"Rs \" + p / 100 + \".\" + String.format(\"%02d\", p % 100); } }"); // adds an overload
            javac("c1", null, "v1/com/money/Fmt.java"); javac("c2", null, "v2/com/money/Fmt.java"); // build both versions
            String fmt1 = jar("fmt-1.0.jar", "c1"), fmt2 = jar("fmt-2.0.jar", "c2"); // two jars, same class name
            write("app/App.java", "public class App { public static void main(String[] a) { System.out.println(com.money.Fmt.rupees(49950, true)); } }"); // uses the v2 method
            javac("appc", fmt2, "app/App.java");                                 // compiles fine against 2.0
            System.out.println("1) run with fmt-2.0: " + java(root.resolve("appc") + sep + fmt2, "App")); // works
            System.out.println("   run with fmt-1.0: " + java(root.resolve("appc") + sep + fmt1, "App")); // the resolver picked 1.0
            // 2. the same class in two jars -> the first one on the classpath wins
            System.out.println("2) fmt-1.0 first: " + java(root.resolve("appc") + sep + fmt1 + sep + fmt2, "App")); // shadowed by 1.0
            System.out.println("   fmt-2.0 first: " + java(root.resolve("appc") + sep + fmt2 + sep + fmt1, "App")); // order flips the result
            // 3. a jar inside a jar is invisible to the plain JVM
            Files.createDirectories(root.resolve("fat/BOOT-INF/lib")); Files.copy(Path.of(fmt2), root.resolve("fat/BOOT-INF/lib/fmt-2.0.jar")); // nest the dependency
            Files.copy(root.resolve("appc/App.class"), root.resolve("fat/App.class")); // and the app
            String fat = jar("fat.jar", "fat");                                 // one "fat" jar
            System.out.println("3) fat jar with a nested jar: " + java(fat, "App")); // the nested classes can't be found
        } finally { try (var s = Files.walk(root)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); } } // remove the scratch folder
    }                                                                           // end main
}                                                                               // end class
```

```text
1) run with fmt-2.0: Rs 499.50
   run with fmt-1.0: Exception in thread "main" java.lang.NoSuchMethodError: 'java.lang.String com.money.Fmt.rupees(long, boolean)'
2) fmt-1.0 first: Exception in thread "main" java.lang.NoSuchMethodError: 'java.lang.String com.money.Fmt.rupees(long, boolean)'
   fmt-2.0 first: Rs 499.50
3) fat jar with a nested jar: Exception in thread "main" java.lang.NoClassDefFoundError: com/money/Fmt
```

What each result teaches:
1. **`NoSuchMethodError` is a build problem, not a code bug.** The app compiled against `fmt-2.0`, but conflict resolution (section 8) put `fmt-1.0` on the classpath. The JVM checks that a called method exists only when the call runs. Related symptoms: `NoClassDefFoundError` (a class compiled against is missing at runtime), `ClassNotFoundException` (a class loaded by name, such as a JDBC driver, is missing), and `AbstractMethodError` or `IncompatibleClassChangeError` (an interface changed between versions). The fix is always in the build: find who brings the old version (`mvn dependency:tree`, `gradle dependencyInsight`) and pin the right one.
2. **Duplicate classes make the classpath order matter.** Two different jars containing the same class (a renamed fork, a "shaded" copy, an old `-all` jar) mean the winner depends on order, which can differ between your IDE, `mvn test` and the server. The Maven Enforcer plugin's `banDuplicateClasses` rule turns this into a build failure.
3. **The JVM can't load classes from a jar nested in a jar.** Spring Boot's fat jar works because its manifest's `Main-Class` is Boot's own `JarLauncher`, a class loader that reads `BOOT-INF/lib/*.jar` from inside the outer jar, then starts your `Start-Class`. The alternative, "shading" (the Maven Shade plugin or Gradle Shadow), unpacks every dependency into one flat jar, optionally renaming packages to avoid clashes.

How a build tool turns the POM into this classpath, in order:
1. Read the POM and its parents, and apply `dependencyManagement`.
2. Resolve the tree: fetch each `.pom` to learn its dependencies, and apply exclusions, scopes and the conflict rule.
3. Download the chosen jars into the local cache, verifying checksums.
4. Build one classpath per purpose: compile (compile + provided), test (+ test scope), runtime (compile + runtime).
5. Hand that list to `javac` (`-cp`), to the test runner, and to the packager (which copies the runtime jars into a fat jar or a `lib/` folder).

## 15. Common mistakes
> **In one line:** most build pain comes from unpinned versions, wrong scopes, ignored conflicts and committed build output.
>
> **Picture:** a kitchen where nobody labels the jars: it works until the day someone grabs salt instead of sugar.

| Mistake | What goes wrong | Fix |
|---|---|---|
| Version ranges, `LATEST`, or `+` in Gradle (`2.+`) | Builds change without any commit; "it worked yesterday" | Pin exact versions; use a BOM; lock files in Gradle |
| A release depending on a SNAPSHOT | The same release means different code on different days | Release dependencies first, then depend on the fixed version |
| Ignoring conflicts in the tree | `NoSuchMethodError` in production, not in tests | `dependency:tree -Dverbose` / `dependencyInsight`; pin in `dependencyManagement` / constraints |
| JDBC driver in `compile` scope | Code accidentally imports driver classes | `runtime` / `runtimeOnly`; code uses only `java.sql` |
| Test libraries in `compile` scope | JUnit ends up in the production jar | `test` / `testImplementation` |
| Using a class you only get transitively | An upgrade of another library breaks your build | Declare what you import (`dependency:analyze`) |
| Committing `target/`, `build/` or dependency jars | Huge repos, stale classes, merge conflicts | `.gitignore` them; the build recreates them |
| Not committing the wrapper | Each developer and CI uses a different tool version | Commit `mvnw`/`gradlew` and their properties |
| `-DskipTests` as a habit | Broken code gets packaged and deployed | Fix or quarantine slow tests; run them in CI |
| Platform-default encoding | `₹` and `é` corrupted on one OS only | `project.build.sourceEncoding=UTF-8` (JDK 18+ defaults to UTF-8, JEP 400, but set it for older toolchains) |
| Unpinned plugin versions | Tool upgrades change build behaviour silently | Pin plugin versions in the POM / `plugins {}` block |
| Duplicate classes from forks or `-all` jars | Behaviour depends on classpath order | Exclude one; Enforcer `banDuplicateClasses` |

## 16. Every-corner checklist (run through it before you say "done")
> **In one line:** check layout, coordinates, versions, scopes, conflicts, reproducibility and packaging before a build file goes to review.
>
> **Picture:** the checklist on a removal van's clipboard: every box labelled, counted and loaded in order.

- [ ] **Layout:** sources in `src/main/java`, tests in `src/test/java` with the same packages, resources in `src/*/resources`; `target/`/`build/` ignored by git.
- [ ] **Coordinates:** a meaningful `groupId` (reversed domain), `artifactId`, a version that's `-SNAPSHOT` during development and fixed for releases.
- [ ] **Java and encoding:** `maven.compiler.release` / a toolchain set to 21; UTF-8 everywhere.
- [ ] **Dependencies:** every import has a declared dependency; nothing declared but unused; versions pinned or managed by a BOM; no ranges.
- [ ] **Scopes:** drivers at runtime, servlet API provided (when deploying to a server), test libraries in test, `api` vs `implementation` chosen deliberately in libraries.
- [ ] **Conflicts:** the tree inspected; conflicts resolved explicitly; no duplicate classes; known-vulnerable versions upgraded.
- [ ] **Plugins:** versions pinned; tests run in `test`; integration tests in `verify` (Failsafe) if any.
- [ ] **Reproducibility:** the wrapper committed; plugin and tool versions pinned; output timestamps fixed if bytes must match; CI builds from a clean checkout.
- [ ] **Packaging:** the jar runs with `java -jar` (manifest or Boot plugin); config isn't baked in (Day 9: externalised properties); the jar contains no test classes.
- [ ] **Speed:** Gradle build cache / Maven parallel builds (`-T 1C`) considered for big projects; no needless `clean` in CI.

## 17. Interview questions with answers
> **In one line:** build questions test whether you can explain what happens between `git clone` and a running jar, and debug it when it breaks.
>
> **Picture:** a mechanic asked not just to drive the car but to explain the gearbox.

1. **What does Maven do when you run `mvn package`?** It runs every phase of the default lifecycle up to `package`: validate, compile (resources + compiler plugin), test (test compile + Surefire), then package (jar plugin). Each phase executes the plugin goals bound to it, after resolving dependencies from the local cache or remote repositories.
2. **What are Maven coordinates?** `groupId:artifactId:version` (plus optional packaging and classifier). They uniquely identify an artifact and map to a path in a repository.
3. **Explain Maven dependency scopes.** compile (everywhere, transitive), provided (compile and test, supplied at runtime by the container), runtime (not for compiling, needed to run, e.g. JDBC drivers), test (tests only), system (avoid), import (BOMs in `dependencyManagement`).
4. **How does Maven resolve version conflicts? And Gradle?** Maven: nearest definition in the tree wins, ties go to the first declared. Gradle: the highest requested version wins, unless constraints, strict versions or forced versions say otherwise. In both, you should pin important versions explicitly.
5. **What is `dependencyManagement` vs `dependencies`?** `dependencies` adds dependencies to the project. `dependencyManagement` only sets versions (and scopes) for dependencies declared elsewhere, typically in a parent POM or via an imported BOM, so modules stay consistent.
6. **What causes `NoSuchMethodError` and how do you fix it?** The code was compiled against one version of a library, but a different (usually older) version is on the runtime classpath, typically because of conflict resolution or a duplicate class. Find the culprit with `mvn dependency:tree -Dverbose` or `gradle dependencyInsight`, then pin, exclude or align versions with a BOM.
7. **What is a SNAPSHOT?** A development version whose artifact can change; Maven re-checks remote repositories for newer snapshots (daily by default). Releases must not depend on snapshots.
8. **Gradle `implementation` vs `api`?** Both are compile and runtime dependencies of your module. `api` also exposes the dependency on the compile classpath of modules that depend on you; `implementation` hides it, which means fewer recompilations and better encapsulation.
9. **What's the purpose of the Maven/Gradle wrapper?** It pins the build tool version in the repository, downloads it on first use, and makes builds consistent across developers and CI without a global installation.
10. **What is a BOM?** A POM with only `dependencyManagement`, listing compatible versions for a family of artifacts (Spring Boot, Jackson, AWS SDK). Import it and omit versions in your dependencies.
11. **How does a Spring Boot fat jar work?** It contains your classes in `BOOT-INF/classes`, dependency jars in `BOOT-INF/lib`, and a `JarLauncher` as `Main-Class`, which creates a class loader able to read nested jars and then calls your `Start-Class`.
12. **Why is Gradle often faster than Maven?** Per-task up-to-date checks based on input and output fingerprints, a build cache shareable across machines, a long-lived daemon, and fine-grained parallelism. Maven re-runs whole phases more often.
13. **What's the classpath, and why does order matter?** The ordered list of locations the class loader searches. The first location containing a class wins, so duplicates in two jars make behaviour depend on the order.
14. **How do you make builds reproducible?** Pin tool, plugin and dependency versions; commit the wrapper; avoid ranges and snapshots in releases; lock dependencies; fix archive timestamps; build in CI from a clean checkout; verify checksums.

## 18. Scenario-based questions
> **In one line:** build failures you'll meet in the first months of a backend job, and the first thing to check.
>
> **Picture:** the shelf of "known issues" binders in an IT office.

1. **The app runs in the IDE but fails on the server with `NoSuchMethodError` in Jackson.** Two Jackson versions are in play: the server or another library brings an older `jackson-databind`. Run `mvn dependency:tree -Dverbose -Dincludes=com.fasterxml.jackson.core`, import `jackson-bom` (or rely on the Spring Boot BOM), and remove duplicate jars from the server's lib folder.
2. **CI builds fail randomly after nobody changed anything.** Look for version ranges, `+` versions or SNAPSHOT dependencies resolving to new artifacts, and for an unpinned build tool or plugin. Pin them, commit the wrapper and, in Gradle, enable dependency locking.
3. **The production jar is 200 MB and contains JUnit and Mockito.** Test libraries were declared with compile scope (or `implementation`). Move them to `test` / `testImplementation`, and check `jar tf app.jar` or `BOOT-INF/lib` afterwards.
4. **A new developer's build fails with "Unsupported class file major version 65".** Their tool runs on an older JDK than the one the code targets (65 = Java 21). Use a toolchain (Gradle) or set `JAVA_HOME` to JDK 21, and document it. The wrapper doesn't pin the JDK.
5. **A security scan flags a vulnerable transitive library three levels deep.** Find the path with `dependency:tree` or `dependencyInsight`, upgrade the direct dependency if a fixed version exists, otherwise override the transitive version via `dependencyManagement` or constraints, run the tests, and add the scanner to CI.
6. **Two modules each need a different major version of the same library.** One classpath can hold only one version. Options: upgrade the older user, isolate one side in a separate service, or shade (relocate) one copy into a different package. This is why big upgrades are planned per platform (one BOM) rather than per module.
7. **Adding a direct dependency on an older Jackson to "fix a warning" broke a library at runtime with `NoSuchMethodError`.** Maven's nearest-wins rule replaced the newer transitive version. Remove the direct pin or manage the version in `dependencyManagement` (better: import the Spring Boot BOM and let it choose).
8. **The same project resolves Guava 32 in Gradle and Guava 31 in Maven.** Gradle picks the highest requested version, Maven the nearest. Make the version explicit in both (a platform/BOM or `dependencyManagement`) so the builds agree.
9. **A library's consumers fail to compile with "package com.fasterxml.jackson.databind does not exist" after it moved to Gradle.** The library declared Jackson as `implementation`, hiding it from consumers who use Jackson types in its API. Use `api` for dependencies that appear in public signatures.
10. **A nightly build picked up a broken SNAPSHOT of an internal module at 9 am but not at 8 am.** SNAPSHOTs are re-checked once a day per repository. Depend on released versions in CI, or run `mvn -U` deliberately when you want the latest snapshot.
11. **Security asks for proof that the jar in production was built from commit `abc123`.** Builds aren't reproducible because jar entries carry build timestamps. Set `project.build.outputTimestamp`, rebuild the commit, and compare checksums.
12. **A `provided` servlet API dependency works in the IDE but the fat jar fails with `ClassNotFoundException`.** `provided` means "the server supplies it"; a standalone Spring Boot jar has no external server. Use the normal scope (the Boot starters bring the embedded container).

## 19. Practice tasks
> **In one line:** the practice set turns today's algorithms into ten verified Java exercises; the extensions below use real JDK tools.
>
> **Picture:** the workshop exercises after the theory class: small parts first, then a whole assembly.

The [Day 8 practice set](day-08-practice-problems.md) has 10 problems with tested solutions: parsing coordinates, ordering versions, version ranges, nearest-wins and highest-wins resolution, lifecycle phases, a task graph with cycles, up-to-date propagation, classpath shadowing, and reading a jar manifest.

Extensions you can run with only the JDK:
1. Extend section 4's `MiniBuild` with a `lib/` folder: put jars on the compile and test classpath, and write a manifest `Class-Path` so `java -jar` finds them.
2. Write a tool that reads a jar with `java.util.zip` and lists duplicate classes across two or more jars (the Enforcer rule, by hand).
3. Run `jdeps --summary` (installed with the JDK) on the jar from section 3, and explain its output.
4. If you have Maven or Gradle on your own machine: create a project from section 5's POM, run `mvn dependency:tree`, add a library that conflicts with Jackson's version, and fix it with `dependencyManagement`.

## 20. Quick revision
> **In one line:** a build tool resolves coordinates to jars, builds classpaths per purpose, and runs compile → test → package in order; conflicts, scopes and pinned versions decide whether the result runs.
>
> **Picture:** the one-page summary card you read on the bus before the interview.

- **By hand:** `javac -d` (packages become folders) → `jar` (a zip + `META-INF/MANIFEST.MF` with `Main-Class`) → `java -jar`.
- **Layout:** `src/main/java`, `src/main/resources`, `src/test/java`; output in `target/` or `build/`, never committed.
- **Coordinates:** `groupId:artifactId:version`; SNAPSHOT = in development; semver = major.minor.patch.
- **Version order:** numbers numerically, `1` = `1.0`; alpha < beta < milestone < rc < snapshot < release < sp.
- **Scopes:** compile / provided / runtime / test (Gradle: `implementation`, `api`, `compileOnly`, `runtimeOnly`, `testImplementation`).
- **Conflicts:** Maven nearest wins (first declared on a tie), Gradle highest wins; control with `dependencyManagement`, constraints, BOMs.
- **Maven:** fixed lifecycle validate → compile → test → package → verify → install → deploy; phases run plugin goals.
- **Gradle:** a task graph in dependency order; up-to-date checks by fingerprints; a build cache.
- **Inside:** first classpath entry wins; `NoSuchMethodError` = compiled against a newer version than the one running; nested jars need Boot's launcher (or shading).
- **Safety:** wrappers committed, versions pinned, checksums verified, reproducible timestamps.

---

**Next:** [Day 8 practice problems](day-08-practice-problems.md), then [Day 9: Spring Boot concepts, IoC and DI](day-09-spring-boot-ioc-di.md).

## 21. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** the audit only clarified the Maven and Gradle years (1.0 releases; Gradle's first versions came out in 2008) and adds the version-conflict rules that explain most "works on my machine" builds.
>
> **Picture:** two families planning one wedding menu: Maven picks the dish suggested by the closest relative, Gradle picks the fanciest version anyone asked for.

**Fixed in this audit:** "Gradle (2012)" now says 1.0 in 2012 after early releases from 2008, matching how "Maven (2004)" refers to Maven 1.0.

**More corners:**
- **Maven picks the nearest version** in the dependency tree ("nearest definition"); at equal depth, the first declaration in the POM wins. It can pick an *older* version than one a library needs.
- **Gradle picks the highest version** requested anywhere in the graph by default, unless a `strictly` constraint, a platform or `failOnVersionConflict()` says otherwise.
- **`dependencyManagement`** (or a BOM imported with `<scope>import</scope>` and `<type>pom</type>`) pins versions without adding dependencies; Spring Boot's parent and BOM work this way.
- **Scopes and transitivity:** `test` and `provided` dependencies are not passed on to consumers; `runtime` is passed on as runtime. In Gradle, `implementation` hides a dependency from consumers' compile classpath, `api` (from the `java-library` plugin) exposes it.
- **`optional`** dependencies are used to compile the library but aren't pulled into projects that depend on it.
- **SNAPSHOT checks** happen once a day by default (`updatePolicy` daily); `mvn -U` forces a check now.
- **Reproducible jars:** set `project.build.outputTimestamp` in Maven (Gradle: `isPreserveFileTimestamps = false` and `isReproducibleFileOrder = true`) so two builds of the same commit produce byte-identical jars.

**Internals, run on JDK 21:** one dependency graph resolved by both rules. The app depends on `web 1.0` (which needs `json 2.15`) and on `report 1.0` → `pdf 3.0` → `json 2.10`, plus a direct `json 2.12` in the second run.

```java
import java.util.*;                                                             // List, Map, ArrayList

public class ConflictRules {                                                    // Maven nearest-wins vs Gradle highest-wins
    record Req(String path, int depth, String version) {}                       // one request for the json library
    static int[] parse(String v) { return Arrays.stream(v.split("\\.")).mapToInt(Integer::parseInt).toArray(); } // "2.15" -> [2, 15]
    static int cmp(String a, String b) { return Arrays.compare(parse(a), parse(b)); } // numeric version comparison
    static String maven(List<Req> reqs) {                                       // nearest wins, then first declared
        Req best = reqs.get(0);                                                 // start with the first declaration
        for (Req r : reqs) if (r.depth() < best.depth()) best = r;              // strictly nearer replaces it
        return best.version();                                                  // chosen version
    }
    static String gradle(List<Req> reqs) {                                      // highest wins
        String best = reqs.get(0).version();                                    // start anywhere
        for (Req r : reqs) if (cmp(r.version(), best) > 0) best = r.version();  // keep the highest
        return best;                                                            // chosen version
    }
    public static void main(String[] args) {                                    // entry point
        List<Req> graph1 = List.of(new Req("app > web > json", 2, "2.15"),      // web needs 2.15
                                   new Req("app > report > pdf > json", 3, "2.10")); // pdf needs 2.10
        List<Req> graph2 = new ArrayList<>(graph1);                             // same graph
        graph2.add(new Req("app > json (direct)", 1, "2.12"));                  // plus a direct declaration
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Graph | Maven picks | Gradle picks | Who is at risk |"); // header
        System.out.println("|---|---|---|---|");                               // separator
        System.out.println("| web→2.15, report→pdf→2.10 | " + maven(graph1) + " | " + gradle(graph1) + " | nobody (same answer) |"); // run 1
        System.out.println("| plus direct json 2.12 | " + maven(graph2) + " | " + gradle(graph2) + " | Maven: web expects 2.15 APIs |"); // run 2
        System.out.println("2.9 vs 2.10 numeric compare: " + (cmp("2.9", "2.10") < 0 ? "2.10 is newer" : "2.9 is newer")); // not a string compare
    }
}
```

```text
== DR1
| Graph | Maven picks | Gradle picks | Who is at risk |
|---|---|---|---|
| web→2.15, report→pdf→2.10 | 2.15 | 2.15 | nobody (same answer) |
| plus direct json 2.12 | 2.12 | 2.15 | Maven: web expects 2.15 APIs |
2.9 vs 2.10 numeric compare: 2.10 is newer
```

**Dry run 4: the same graph under both rules** (copied from the output above)

| Graph | Maven picks | Gradle picks | Who is at risk |
|---|---|---|---|
| web→2.15, report→pdf→2.10 | 2.15 | 2.15 | nobody (same answer) |
| plus direct json 2.12 | 2.12 | 2.15 | Maven: web expects 2.15 APIs |

Reading it: in the first graph Maven's nearest version (depth 2) happens to be the highest. Adding a direct `json 2.12` makes Maven pick 2.12, which is older than the 2.15 that `web` was compiled against, so a `NoSuchMethodError` can appear at runtime. Gradle still picks 2.15. Versions must be compared numerically: as text, "2.9" would sort after "2.10".

**Dry run 5: which scope reaches a consumer's classpath**

| Declared in the library as | Library compiles with it | Consumer compile classpath | Consumer runtime classpath |
|---|---|---|---|
| Maven `compile` / Gradle `api` | yes | yes | yes |
| Gradle `implementation` | yes | no | yes |
| Maven `runtime` / Gradle `runtimeOnly` | no | no | yes |
| Maven `provided` / Gradle `compileOnly` | yes | no | no |
| Maven `test` / Gradle `testImplementation` | tests only | no | no |
