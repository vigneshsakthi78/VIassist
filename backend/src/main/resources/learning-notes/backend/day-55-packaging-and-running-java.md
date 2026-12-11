# Backend Day 55: Packaging and Running Java (executable jars and manifests, the classpath where the first jar silently wins, `NoSuchMethodError` from a version clash, class loaders that hold two versions of one class, fat jars that drop plugins, the module system's exports, opens, services and split packages, automatic modules, jdeps, jlink runtime images measured, and JVM start-up timed with and without class data sharing)

**Goal:**
- Know what actually happens between `mvn package` and a running JVM: what a jar is, how the JVM finds classes, why dependency conflicts show up as strange errors at runtime, what the module system enforces, and how to make an image smaller and start faster.
- Know what interviewers probe: the classpath against the module path, `ClassNotFoundException` against `NoClassDefFoundError` against `NoSuchMethodError`, class loader delegation, fat jars and shading, `module-info.java` keywords, `--add-opens`, jlink, and start-up tuning with CDS.
- Ready for: "How does the JVM find a class?", "Two versions of a library are on the classpath: what happens?", "What is `NoSuchMethodError` telling you?", "Why did a plugin disappear in the fat jar?", "What does `opens` do?", "How would you shrink a Java Docker image?", "How do you make a Java service start faster?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1, Debian's OpenJDK build) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Each one builds its own small projects in a fresh temp directory with the real `javac`, `jar`, `jdeps` and `jlink` (through `java.util.spi.ToolProvider`), starts real JVMs with `ProcessBuilder`, and deletes the directory at the end; the temp path is printed as `$TMP`. No Maven, Gradle, Spring Boot or Docker was run; what I say about them is as I know them.
- `PackagingBasics` and `Modules` print the same output every run; each gave the same md5 on 6 runs after one fix: the JVM names the two modules of a split package in either order from run to run, so `Modules` sorts the pair before printing.
- `StartupAndImages` is timed: each start-up figure is the median of 9 launches of a whole JVM after one warm-up, and the ranges come from 7 runs (6 before the build plus the one pasted). My first 6 runs overlapped other runs of mine, so I discarded them and ran 6 more alone.
- **Two things I changed after measuring:**
  - My first start-up app built a `java.net.http.HttpClient`, and every launch took about 500 ms against about 50 ms for hello-world, which hid everything else. A separate probe showed building the client took about 155 ms inside the program, yet the whole process took about 510 ms; I didn't find where the rest went, so I took the client out of the app and make no claim about it beyond those two numbers.
  - `jlink --generate-cds-archive` printed dozens of `[warning][cds]` lines about `java.util.logging` classes missing from a 3-module image, straight to the console. It still worked, but I create the image's archive with `bin/java -Xshare:dump` instead, which does the same job, as I understand it, and lets the program capture its output.
- **Three things a run showed me:**
  - **The classpath picks the first match and tells nobody.** With `lib-1.0.jar` before `lib-2.0.jar` the app printed version 1.0; swapped, 2.0. Code compiled against 2.0 but run with 1.0 first died with `NoSuchMethodError` on a method only 2.0 has.
  - **A fat jar built by copying files over each other lost a plugin.** Both plugin jars had `META-INF/services/com.acme.Plugin`; after unzipping both into one folder, `ServiceLoader` found `[B]` instead of `[A, B]`. Concatenating the two service files brought A back.
  - **A small jlink image was about as fast without a CDS archive as the full JDK with one.** The app took 81.3–85.3 ms from a 3-module image with no archive (within 5 ms of the full JDK in every run) and 64.4–68.2 ms with its own archive, against 79.4–83.2 ms on the full JDK with its default archive and 100.3–109.2 ms with sharing turned off.
- Builds on backend [Day 8](day-08-maven-gradle-basics.md) (Maven and Gradle), [Day 21](day-21-docker-deploy.md) (Docker images), [Day 50](day-50-generics-reflection-annotations.md) (reflection, class loading), [Day 33](day-33-jvm-memory-garbage-collection.md) (the JVM), [Day 53](day-53-exceptions-and-error-handling.md) (errors), [Day 26](day-26-performance-pools-virtual-threads.md) (start-up and scaling).

---

## 1. Simple explanation
> **In one line:** a jar is a zip of classes; the JVM finds each class by asking class loaders, which search the classpath in order or the module path by name; jlink builds a JDK containing only what your app needs.
>
> **Picture:** a library with a shelf list. On the classpath, the librarian walks the shelves left to right and hands you the first book with the right title, even if a newer edition sits further along. On the module path, each book belongs to a named section that says which chapters visitors may read. jlink is a travelling library holding just the sections you'll use.

| You want | Use | Watch out for |
|---|---|---|
| `java -jar app.jar` to work | `Main-Class` (and maybe `Class-Path`) in `META-INF/MANIFEST.MF` | `-cp` is ignored with `-jar` |
| one deployable file | a fat jar (or Spring Boot's nested jars) | duplicate files: service files, `module-info.class`, signatures |
| one version of each library | the build tool's dependency tree and conflict rules | the classpath silently takes the first copy |
| two versions side by side | separate class loaders (plugins, app servers) | same name, different class: `ClassCastException` |
| hide internals from other code | `module-info.java` with `exports` | reflection needs `opens` (or `--add-opens`) |
| a smaller runtime | `jdeps --print-module-deps` + `jlink` | the image is per OS and CPU |
| faster start-up | CDS archives (default, application, or in the image) | archives must match the JDK build and the class path |

## 2. Key definitions
- **Jar:** a zip file with classes, resources and `META-INF/MANIFEST.MF`. `Main-Class` makes it runnable; `Class-Path` lists other jars relative to it.
- **Classpath:** an ordered list of directories and jars. The application class loader searches it in order; the first match wins.
- **Class loader:** finds the bytes for a class and defines it. Standard loaders delegate to their parent first (bootstrap → platform → application). A class's identity is its name **plus** its loader.
- **`ClassNotFoundException`:** code asked for a class by name (`Class.forName`, `loadClass`) and no loader found it. **`NoClassDefFoundError`:** the class was there when the calling code was compiled but isn't now (or its static initialiser failed earlier). **`NoSuchMethodError`:** the class is there, but not the method the caller was compiled against: a version mismatch.
- **Module:** a named set of packages with a `module-info.class` saying what it `requires`, which packages it `exports` (public types usable by others), which it `opens` (deep reflection allowed), and which services it `uses` or `provides`.
- **Module path:** where named modules are found; resolution fails at start-up if a required module is missing or two modules contain the same package (a split package).
- **Automatic module:** a plain jar on the module path; its name comes from `Automatic-Module-Name` in the manifest or from the file name, and it exports everything.
- **ServiceLoader:** finds implementations of an interface: from `provides` in modules, or from `META-INF/services/<interface>` files on the classpath.
- **jdeps / jlink:** jdeps lists the modules (or packages) a jar needs; jlink builds a runtime image containing only those modules.
- **CDS (class data sharing):** a memory-mapped archive of already-parsed classes the JVM loads at start-up instead of parsing class files. The JDK ships a default archive for its own classes; an application archive adds yours.

## 3. Jars, the classpath and class loaders
> **In one line:** build a library in two versions and an app, then watch what the JVM picks.
>
> **Picture:** two editions of one book on the shelf, and a reader who gets whichever the librarian reaches first.

```java
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;

public class PackagingBasics {                                                  // jars, manifests, the classpath, and class loaders, all built for real in a temp dir
    static Path tmp;
    static String tool(String name, String... args) {                           // run javac / jar in this JVM and return what it printed
        StringWriter w = new StringWriter(); PrintWriter pw = new PrintWriter(w);
        int rc = ToolProvider.findFirst(name).orElseThrow().run(pw, pw, args); pw.flush();
        return (rc == 0 ? "" : "[exit " + rc + "] ") + clean(w.toString());
    }
    static String java(String... args) throws Exception {                       // run another JVM, return its output (stdout + stderr)
        List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString())); cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(tmp.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()); p.waitFor();
        return clean(out);
    }
    static String clean(String s) { return s.replace(tmp.toString(), "$TMP").strip(); }
    static void write(String rel, String src) throws IOException { Path p = tmp.resolve(rel); Files.createDirectories(p.getParent()); Files.writeString(p, src); }
    static String first(String s, int n) { return String.join(" / ", s.lines().limit(n).toList()); }

    public static void main(String[] args) throws Exception {
        tmp = Files.createTempDirectory("b55pack");
        try {
            // 1. an executable jar: Main-Class in the manifest
            write("app/src/com/acme/app/Main.java", """
                package com.acme.app;
                public class Main { public static void main(String[] a) { System.out.println("hello from " + Main.class.getName() + ", version " + com.acme.lib.Util.version()); } }
                """);
            write("lib1/src/com/acme/lib/Util.java", "package com.acme.lib;\npublic class Util { public static String version() { return \"1.0\"; } }\n");
            write("lib2/src/com/acme/lib/Util.java", "package com.acme.lib;\npublic class Util { public static String version() { return \"2.0\"; }\n  public static String greet(String n) { return \"hi \" + n; } }\n");
            System.out.println("1. jar and manifest");
            tool("javac", "-d", tmp.resolve("lib1/cls").toString(), tmp.resolve("lib1/src/com/acme/lib/Util.java").toString());
            tool("javac", "-d", tmp.resolve("lib2/cls").toString(), tmp.resolve("lib2/src/com/acme/lib/Util.java").toString());
            tool("jar", "--create", "--file", tmp.resolve("lib-1.0.jar").toString(), "-C", tmp.resolve("lib1/cls").toString(), ".");
            tool("jar", "--create", "--file", tmp.resolve("lib-2.0.jar").toString(), "-C", tmp.resolve("lib2/cls").toString(), ".");
            System.out.println("  javac app against lib-2.0: " + (tool("javac", "-cp", tmp.resolve("lib-2.0.jar").toString(), "-d", tmp.resolve("app/cls").toString(), tmp.resolve("app/src/com/acme/app/Main.java").toString()).isEmpty() ? "ok" : "FAILED"));
            write("manifest.txt", "Main-Class: com.acme.app.Main\nClass-Path: lib-2.0.jar\n");
            tool("jar", "--create", "--file", tmp.resolve("app.jar").toString(), "--manifest", tmp.resolve("manifest.txt").toString(), "-C", tmp.resolve("app/cls").toString(), ".");
            System.out.println("  jar --list app.jar: " + tool("jar", "--list", "--file", tmp.resolve("app.jar").toString()).lines().toList());
            System.out.println("  java -jar app.jar                       -> " + java("-jar", "app.jar"));
            System.out.println("  java -cp lib-1.0.jar -jar app.jar       -> " + java("-cp", "lib-1.0.jar", "-jar", "app.jar") + "   (-cp is ignored with -jar)");
            Files.move(tmp.resolve("lib-2.0.jar"), tmp.resolve("lib-2.0.jar.away"));
            System.out.println("  java -jar app.jar, lib-2.0.jar missing  -> " + first(java("-jar", "app.jar"), 1));
            Files.move(tmp.resolve("lib-2.0.jar.away"), tmp.resolve("lib-2.0.jar"));

            // 2. the classpath: first match wins, silently
            System.out.println("2. two versions of one library on the classpath");
            String app = tmp.resolve("app/cls").toString(), sep = File.pathSeparator;
            System.out.println("  -cp app:lib-1.0.jar:lib-2.0.jar -> " + java("-cp", app + sep + "lib-1.0.jar" + sep + "lib-2.0.jar", "com.acme.app.Main"));
            System.out.println("  -cp app:lib-2.0.jar:lib-1.0.jar -> " + java("-cp", app + sep + "lib-2.0.jar" + sep + "lib-1.0.jar", "com.acme.app.Main"));
            write("app2/src/com/acme/app/Greeter.java", "package com.acme.app;\npublic class Greeter { public static void main(String[] a) { System.out.println(com.acme.lib.Util.greet(\"ana\")); } }\n");
            tool("javac", "-cp", tmp.resolve("lib-2.0.jar").toString(), "-d", tmp.resolve("app2/cls").toString(), tmp.resolve("app2/src/com/acme/app/Greeter.java").toString());
            String a2 = tmp.resolve("app2/cls").toString();
            System.out.println("  compiled against 2.0, run with 2.0 first -> " + java("-cp", a2 + sep + "lib-2.0.jar" + sep + "lib-1.0.jar", "com.acme.app.Greeter"));
            System.out.println("  compiled against 2.0, run with 1.0 first -> " + first(java("-cp", a2 + sep + "lib-1.0.jar" + sep + "lib-2.0.jar", "com.acme.app.Greeter"), 1));

            // 3. class loaders: the same class name, two loaders, two different classes
            System.out.println("3. class loaders");
            try (URLClassLoader l1 = new URLClassLoader(new URL[]{tmp.resolve("lib-1.0.jar").toUri().toURL()}, null);
                 URLClassLoader l2 = new URLClassLoader(new URL[]{tmp.resolve("lib-2.0.jar").toUri().toURL()}, null)) {
                Class<?> c1 = l1.loadClass("com.acme.lib.Util"), c2 = l2.loadClass("com.acme.lib.Util");
                System.out.println("  loader 1: " + c1.getMethod("version").invoke(null) + ", loader 2: " + c2.getMethod("version").invoke(null) + " (both versions in one JVM)");
                System.out.println("  same name: " + c1.getName().equals(c2.getName()) + ", same class: " + (c1 == c2));
                Object o = c2.getDeclaredConstructor().newInstance();
                try { c1.cast(o); System.out.println("  cast worked"); } catch (ClassCastException e) { System.out.println("  cast from loader 2 to loader 1: ClassCastException: " + clean(e.getMessage())); }
                System.out.println("  String's loader: " + String.class.getClassLoader() + " (the bootstrap loader); this program's: " + PackagingBasics.class.getClassLoader().getClass().getSimpleName());
                System.out.println("  l1 asked for java.lang.String gets the JDK's: " + (l1.loadClass("java.lang.String") == String.class));
            }

            // 4. a fat jar: extracting plugin jars into one directory, and the service files that collide
            System.out.println("4. a fat jar merges jars, and duplicate files collide");
            write("api/src/com/acme/Plugin.java", "package com.acme;\npublic interface Plugin { String name(); }\n");
            write("pa/src/com/acme/a/PluginA.java", "package com.acme.a;\npublic class PluginA implements com.acme.Plugin { public String name() { return \"A\"; } }\n");
            write("pb/src/com/acme/b/PluginB.java", "package com.acme.b;\npublic class PluginB implements com.acme.Plugin { public String name() { return \"B\"; } }\n");
            write("host/src/com/acme/Host.java", "package com.acme;\nimport java.util.*;\npublic class Host { public static void main(String[] a) { List<String> n = new ArrayList<>();\n"
                + "  for (Plugin p : ServiceLoader.load(Plugin.class)) n.add(p.name()); System.out.println(\"plugins found: \" + n); } }\n");
            tool("javac", "-d", tmp.resolve("api/cls").toString(), tmp.resolve("api/src/com/acme/Plugin.java").toString(), tmp.resolve("host/src/com/acme/Host.java").toString());
            for (String x : new String[]{"a", "b"}) {
                String up = x.toUpperCase();
                tool("javac", "-cp", tmp.resolve("api/cls").toString(), "-d", tmp.resolve("p" + x + "/cls").toString(), tmp.resolve("p" + x + "/src/com/acme/" + x + "/Plugin" + up + ".java").toString());
                write("p" + x + "/cls/META-INF/services/com.acme.Plugin", "com.acme." + x + ".Plugin" + up + "\n");
                tool("jar", "--create", "--file", tmp.resolve("plugin-" + x + ".jar").toString(), "-C", tmp.resolve("p" + x + "/cls").toString(), ".");
            }
            String api = tmp.resolve("api/cls").toString();
            System.out.println("  -cp api:plugin-a.jar:plugin-b.jar  -> " + java("-cp", api + sep + "plugin-a.jar" + sep + "plugin-b.jar", "com.acme.Host"));
            Path fat = tmp.resolve("fat"); Files.createDirectories(fat);
            for (String x : new String[]{"a", "b"})                               // unzip each jar into one folder, later files replacing earlier ones
                try (var z = new java.util.zip.ZipFile(tmp.resolve("plugin-" + x + ".jar").toFile())) {
                    for (var e : Collections.list(z.entries())) {
                        Path out = fat.resolve(e.getName()); if (e.isDirectory()) { Files.createDirectories(out); continue; }
                        Files.createDirectories(out.getParent()); try (InputStream in = z.getInputStream(e)) { Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING); }
                    }
                }
            tool("jar", "--create", "--file", tmp.resolve("fat-naive.jar").toString(), "-C", fat.toString(), ".");
            System.out.println("  fat jar, files copied over each other -> " + java("-cp", api + sep + "fat-naive.jar", "com.acme.Host")
                + "   (its service file: " + Files.readString(fat.resolve("META-INF/services/com.acme.Plugin")).strip() + ")");
            Files.writeString(fat.resolve("META-INF/services/com.acme.Plugin"), "com.acme.a.PluginA\ncom.acme.b.PluginB\n");
            tool("jar", "--create", "--file", tmp.resolve("fat-merged.jar").toString(), "-C", fat.toString(), ".");
            System.out.println("  fat jar, service files concatenated   -> " + java("-cp", api + sep + "fat-merged.jar", "com.acme.Host"));
        } finally {
            try (var w = Files.walk(tmp)) { w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
        System.out.println("temp dir removed: " + !Files.exists(tmp));
    }
}
```

Real output (JDK 21):

```text
1. jar and manifest
  javac app against lib-2.0: ok
  jar --list app.jar: [META-INF/, META-INF/MANIFEST.MF, com/, com/acme/, com/acme/app/, com/acme/app/Main.class]
  java -jar app.jar                       -> hello from com.acme.app.Main, version 2.0
  java -cp lib-1.0.jar -jar app.jar       -> hello from com.acme.app.Main, version 2.0   (-cp is ignored with -jar)
  java -jar app.jar, lib-2.0.jar missing  -> Exception in thread "main" java.lang.NoClassDefFoundError: com/acme/lib/Util
2. two versions of one library on the classpath
  -cp app:lib-1.0.jar:lib-2.0.jar -> hello from com.acme.app.Main, version 1.0
  -cp app:lib-2.0.jar:lib-1.0.jar -> hello from com.acme.app.Main, version 2.0
  compiled against 2.0, run with 2.0 first -> hi ana
  compiled against 2.0, run with 1.0 first -> Exception in thread "main" java.lang.NoSuchMethodError: 'java.lang.String com.acme.lib.Util.greet(java.lang.String)'
3. class loaders
  loader 1: 1.0, loader 2: 2.0 (both versions in one JVM)
  same name: true, same class: false
  cast from loader 2 to loader 1: ClassCastException: Cannot cast com.acme.lib.Util to com.acme.lib.Util
  String's loader: null (the bootstrap loader); this program's: AppClassLoader
  l1 asked for java.lang.String gets the JDK's: true
4. a fat jar merges jars, and duplicate files collide
  -cp api:plugin-a.jar:plugin-b.jar  -> plugins found: [A, B]
  fat jar, files copied over each other -> plugins found: [B]   (its service file: com.acme.b.PluginB)
  fat jar, service files concatenated   -> plugins found: [A, B]
temp dir removed: true
```

- **`java -jar` uses only the manifest:** the jar's `Class-Path: lib-2.0.jar` decided the version, and `-cp lib-1.0.jar` on the same command line was ignored. With `lib-2.0.jar` missing, the app started and failed at the first use: `NoClassDefFoundError`, not at launch.
- **Order decides, silently:** the same app printed 1.0 or 2.0 depending only on which jar came first. Nothing warned that two copies of `com.acme.lib.Util` were present. Build tools pick one version per library (Maven takes the nearest declaration in the dependency tree, Gradle the highest version, as I know them), and two different libraries that both contain the same class (shading, renamed artifacts) slip past both.
- **`NoSuchMethodError` means "compiled against a different version":** `Greeter` was compiled against 2.0, which has `greet`; at runtime 1.0 came first and has no `greet`. The fix is one version of the library, not a code change.
- **Two loaders, two classes:** each `URLClassLoader` (with a `null` parent, so it doesn't ask the application loader first) defined its own `com.acme.lib.Util`; the names were equal, the classes weren't, and a cast between them failed with "Cannot cast com.acme.lib.Util to com.acme.lib.Util". This is how app servers and plugin systems keep versions apart, and why objects can't cross between them without a shared interface from a common parent loader.
- **Delegation keeps the JDK's classes unique:** even the isolated loader got the JDK's own `java.lang.String` (from the bootstrap loader, shown as `null`).
- **Fat jars collide on identical paths:** two jars each had `META-INF/services/com.acme.Plugin`; unzipping both into one folder kept only the second, and `ServiceLoader` lost plugin A. Fat-jar tools need a merge rule for service files (the Maven Shade plugin's `ServicesResourceTransformer`, as I know it); Spring Boot avoids the problem by keeping each dependency as a nested jar.

## 4. The module system
> **In one line:** modules make "public" mean "public to modules I export to", checked by the compiler and the JVM.
>
> **Picture:** sections of the library with a sign at the door listing the chapters visitors may read, and a separate sign for who may look in the back office.

```java
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;

public class Modules {                                                          // the module system for real: module-info, exports, opens, services, jdeps
    static Path tmp;
    static String tool(String name, String... args) {
        StringWriter w = new StringWriter(); PrintWriter pw = new PrintWriter(w);
        int rc = ToolProvider.findFirst(name).orElseThrow().run(pw, pw, args); pw.flush();
        return (rc == 0 ? "" : "[exit " + rc + "] ") + clean(w.toString());
    }
    static String java(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString())); cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(tmp.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()); p.waitFor(); return clean(out);
    }
    static String clean(String s) { return s.replace(tmp.toString(), "$TMP").strip(); }
    static void write(String rel, String src) throws IOException { Path p = tmp.resolve(rel); Files.createDirectories(p.getParent()); Files.writeString(p, src); }
    static String t(String rel) { return tmp.resolve(rel).toString(); }
    static String firstLines(String s, int n) { return String.join("\n      ", s.lines().limit(n).toList()); }

    public static void main(String[] args) throws Exception {
        tmp = Files.createTempDirectory("b55mod");
        try {
            write("src/com.acme.core/module-info.java", "module com.acme.core {\n  exports com.acme.core.api;\n  uses com.acme.core.api.Codec;\n}\n");
            write("src/com.acme.core/com/acme/core/api/Codec.java", "package com.acme.core.api;\npublic interface Codec { String name(); String encode(String s); }\n");
            write("src/com.acme.core/com/acme/core/api/Codecs.java", """
                package com.acme.core.api;
                import java.util.*;
                public final class Codecs { public static List<String> names() { List<String> n = new ArrayList<>();
                    for (Codec c : ServiceLoader.load(Codec.class)) n.add(c.name() + ":" + c.encode("hi")); Collections.sort(n); return n; } }
                """);
            write("src/com.acme.core/com/acme/core/internal/Secret.java", "package com.acme.core.internal;\npublic class Secret { private String key = \"s3cr3t\"; public static String hint() { return \"internal\"; } }\n");
            write("src/com.acme.caesar/module-info.java", "module com.acme.caesar {\n  requires com.acme.core;\n  provides com.acme.core.api.Codec with com.acme.caesar.Rot13;\n}\n");
            write("src/com.acme.caesar/com/acme/caesar/Rot13.java", """
                package com.acme.caesar;
                public class Rot13 implements com.acme.core.api.Codec { public String name() { return "rot13"; }
                  public String encode(String s) { StringBuilder b = new StringBuilder(); for (char c : s.toCharArray()) b.append(c >= 'a' && c <= 'z' ? (char) ('a' + (c - 'a' + 13) % 26) : c); return b.toString(); } }
                """);
            write("src/com.acme.app/module-info.java", "module com.acme.app {\n  requires com.acme.core;\n}\n");
            write("src/com.acme.app/com/acme/app/Main.java", """
                package com.acme.app;
                public class Main { public static void main(String[] a) throws Exception {
                  System.out.println("codecs: " + com.acme.core.api.Codecs.names());
                  Class<?> c = Class.forName("com.acme.core.internal.Secret");
                  var f = c.getDeclaredField("key");
                  try { f.setAccessible(true); System.out.println("read private field: " + f.get(c.getDeclaredConstructor().newInstance())); }
                  catch (RuntimeException e) { System.out.println(e.getClass().getSimpleName() + ": " + e.getMessage()); } } }
                """);
            System.out.println("1. compile three modules (core exports api, hides internal; caesar provides a Codec; app requires core)");
            String rc = tool("javac", "-d", t("mods"), "--module-source-path", t("src"), "-m", "com.acme.core,com.acme.caesar,com.acme.app");
            System.out.println("  javac: " + (rc.isEmpty() ? "ok" : rc));
            System.out.println("2. run on the module path");
            System.out.println("  with caesar on the path:\n      " + firstLines(java("-p", t("mods"), "-m", "com.acme.app/com.acme.app.Main"), 3));
            System.out.println("  with --add-opens com.acme.core/com.acme.core.internal=com.acme.app:\n      "
                + firstLines(java("--add-opens", "com.acme.core/com.acme.core.internal=com.acme.app", "-p", t("mods"), "-m", "com.acme.app/com.acme.app.Main"), 3));
            System.out.println("  the same classes on the classpath (no module rules):\n      "
                + firstLines(java("-cp", t("mods/com.acme.core") + File.pathSeparator + t("mods/com.acme.caesar") + File.pathSeparator + t("mods/com.acme.app"), "com.acme.app.Main"), 3)
                + "\n      (codecs empty: on the classpath, ServiceLoader reads META-INF/services files, and module-info's provides line counts for nothing)");

            System.out.println("3. using a package that is not exported is a compile error");
            write("src2/com.acme.bad/module-info.java", "module com.acme.bad {\n  requires com.acme.core;\n}\n");
            write("src2/com.acme.bad/com/acme/bad/Peek.java", "package com.acme.bad;\npublic class Peek { String h = com.acme.core.internal.Secret.hint(); }\n");
            System.out.println("  " + firstLines(tool("javac", "-d", t("mods2"), "-p", t("mods"), "--module-source-path", t("src2"), "-m", "com.acme.bad"), 2));
            write("src3/com.acme.lazy/module-info.java", "module com.acme.lazy {\n}\n");
            write("src3/com.acme.lazy/com/acme/lazy/Use.java", "package com.acme.lazy;\npublic class Use { Object c = com.acme.core.api.Codecs.names(); }\n");
            System.out.println("  forgetting 'requires':\n      " + firstLines(tool("javac", "-d", t("mods3"), "-p", t("mods"), "--module-source-path", t("src3"), "-m", "com.acme.lazy"), 2));

            System.out.println("4. a split package: two modules may not both contain com.acme.core.api");
            write("src4/com.acme.dup/module-info.java", "module com.acme.dup {\n  exports com.acme.core.api;\n}\n");
            write("src4/com.acme.dup/com/acme/core/api/Extra.java", "package com.acme.core.api;\npublic class Extra {}\n");
            tool("javac", "-d", t("mods4"), "--module-source-path", t("src4"), "-m", "com.acme.dup");
            String split = firstLines(java("-p", t("mods") + File.pathSeparator + t("mods4"), "--add-modules", "com.acme.dup", "-m", "com.acme.app/com.acme.app.Main"), 2);
            var m = java.util.regex.Pattern.compile("in both module (\\S+) and module (\\S+)").matcher(split);
            if (m.find()) { String x = m.group(1), y = m.group(2); split = m.replaceFirst("in both module " + (x.compareTo(y) < 0 ? x : y) + " and module " + (x.compareTo(y) < 0 ? y : x)); }
            System.out.println("  " + split + "\n      (the JVM names the two modules in either order from run to run; sorted here)");

            System.out.println("5. an ordinary jar on the module path becomes an automatic module named from its file name");
            write("plain/src/org/util/Strings.java", "package org.util;\npublic class Strings { public static String up(String s) { return s.toUpperCase(); } }\n");
            tool("javac", "-d", t("plain/cls"), t("plain/src/org/util/Strings.java"));
            Files.createDirectories(tmp.resolve("auto"));
            tool("jar", "--create", "--file", t("auto/string-utils-3.2.1.jar"), "-C", t("plain/cls"), ".");
            System.out.println("  " + firstLines(java("-p", t("auto"), "--describe-module", "string.utils"), 4));

            System.out.println("6. jdeps: what the app module needs");
            System.out.println("  " + firstLines(tool("jdeps", "--module-path", t("mods"), "-s", "-m", "com.acme.app"), 3));
            System.out.println("  " + firstLines(tool("jdeps", "--module-path", t("mods"), "--print-module-deps", "-m", "com.acme.caesar"), 1) + "   (--print-module-deps for caesar, ready for jlink)");
            System.out.println("7. the JDK itself is modules: " + java("--list-modules").lines().count() + " in this runtime; java.base exports "
                + ModuleLayer.boot().findModule("java.base").orElseThrow().getDescriptor().exports().stream().filter(e -> !e.isQualified()).count() + " packages to everyone");
        } finally {
            try (var w = Files.walk(tmp)) { w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
        System.out.println("temp dir removed: " + !Files.exists(tmp));
    }
}
```

Real output (JDK 21):

```text
1. compile three modules (core exports api, hides internal; caesar provides a Codec; app requires core)
  javac: ok
2. run on the module path
  with caesar on the path:
      codecs: [rot13:uv]
      InaccessibleObjectException: Unable to make field private java.lang.String com.acme.core.internal.Secret.key accessible: module com.acme.core does not "opens com.acme.core.internal" to module com.acme.app
  with --add-opens com.acme.core/com.acme.core.internal=com.acme.app:
      codecs: [rot13:uv]
      read private field: s3cr3t
  the same classes on the classpath (no module rules):
      codecs: []
      read private field: s3cr3t
      (codecs empty: on the classpath, ServiceLoader reads META-INF/services files, and module-info's provides line counts for nothing)
3. using a package that is not exported is a compile error
  [exit 1] $TMP/src2/com.acme.bad/com/acme/bad/Peek.java:2: error: package com.acme.core.internal is not visible
      public class Peek { String h = com.acme.core.internal.Secret.hint(); }
  forgetting 'requires':
      [exit 1] $TMP/src3/com.acme.lazy/com/acme/lazy/Use.java:2: error: package com.acme.core.api is not visible
      public class Use { Object c = com.acme.core.api.Codecs.names(); }
4. a split package: two modules may not both contain com.acme.core.api
  Error occurred during initialization of boot layer
      java.lang.LayerInstantiationException: Package com.acme.core.api in both module com.acme.core and module com.acme.dup
      (the JVM names the two modules in either order from run to run; sorted here)
5. an ordinary jar on the module path becomes an automatic module named from its file name
  string.utils@3.2.1 file://$TMP/auto/string-utils-3.2.1.jar automatic
      requires java.base mandated
      contains org.util
6. jdeps: what the app module needs
  com.acme.app -> com.acme.core
      com.acme.app -> java.base
  com.acme.core,java.base   (--print-module-deps for caesar, ready for jlink)
7. the JDK itself is modules: 69 in this runtime; java.base exports 54 packages to everyone
temp dir removed: true
```

- **`exports` is checked twice:** using `com.acme.core.internal` from another module was a compile error ("package … is not visible"), and so was using an exported package without `requires`. The class was `public`; on the module path that isn't enough.
- **Reflection needs `opens`:** `setAccessible(true)` on a private field of a non-opened package threw `InaccessibleObjectException`. `--add-opens com.acme.core/com.acme.core.internal=com.acme.app` on the command line allowed it. Frameworks that read private fields (JPA providers, serialisers, mocking libraries) need `opens` for your packages, which is why you see `opens com.acme.model;` in modular apps and `--add-opens java.base/…` flags around older libraries.
- **Services:** `provides com.acme.core.api.Codec with com.acme.caesar.Rot13` in one module and `uses` in another let `ServiceLoader` find it, with no `META-INF/services` file. The same classes run from the classpath found **no** codec, because there the `provides` line is ignored and only service files count. A library meant for both needs both.
- **Split packages fail at start-up:** two modules containing `com.acme.core.api` stopped the JVM before `main` with `LayerInstantiationException`. On the classpath the same split would start and pick classes from whichever jar came first.
- **Automatic modules:** `string-utils-3.2.1.jar` became module `string.utils` (dashes to dots, the version dropped), requiring only `java.base` and containing `org.util`. A name taken from a file name can change when the file is renamed, which is why libraries set `Automatic-Module-Name`.
- **jdeps** reported `com.acme.app -> com.acme.core` and `-> java.base`, and `--print-module-deps` gave `com.acme.core,java.base` for the codec module: exactly the list jlink needs.
- **The JDK itself** is 69 modules here; `java.base` exports 54 packages to everyone and keeps the rest (such as `jdk.internal.*`) for itself.

## 5. Runtime images and start-up (timed)
> **In one line:** build images with jlink, then launch the same app 9 times in each setup and take the median.
>
> **Picture:** the travelling library, and a stopwatch on how long it takes to open its doors.

The app is small but realistic at start-up: it parses strings, groups with streams into a `TreeMap`, formats an `OffsetDateTime`, compiles a regex and gets a `java.util.logging` logger, so it needs `java.base` and `java.logging`. Each start-up time is the wall clock of a whole JVM process, from `ProcessBuilder.start` to exit. Ranges over 7 runs:

```java
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;

public class StartupAndImages {                                                 // jlink runtime images and JVM start-up time, measured (numbers change every run)
    static Path tmp; static final int LAUNCHES = 9;
    static String tool(String name, String... args) {
        StringWriter w = new StringWriter(); PrintWriter pw = new PrintWriter(w);
        int rc = ToolProvider.findFirst(name).orElseThrow().run(pw, pw, args); pw.flush();
        if (rc != 0) throw new IllegalStateException(name + " failed: " + w);
        return w.toString();
    }
    static void write(String rel, String src) throws IOException { Path p = tmp.resolve(rel); Files.createDirectories(p.getParent()); Files.writeString(p, src); }
    static String t(String rel) { return tmp.resolve(rel).toString(); }
    static long size(Path dir) throws IOException { try (var s = Files.walk(dir)) { return s.filter(Files::isRegularFile).mapToLong(p -> p.toFile().length()).sum(); } }
    static String run(List<String> cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(tmp.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes()); if (p.waitFor() != 0) throw new IllegalStateException(cmd + " -> " + out); return out;
    }
    static double medianMs(List<String> cmd) throws Exception {                 // wall-clock time of a whole JVM launch; median of LAUNCHES after one warm-up
        run(cmd); double[] ms = new double[LAUNCHES];
        for (int i = 0; i < LAUNCHES; i++) { long t0 = System.nanoTime(); run(cmd); ms[i] = (System.nanoTime() - t0) / 1e6; }
        Arrays.sort(ms); return ms[LAUNCHES / 2];
    }
    public static void main(String[] args) throws Exception {
        tmp = Files.createTempDirectory("b55img");
        try {
            String javaHome = System.getProperty("java.home"), jdkJava = Path.of(javaHome, "bin", "java").toString();
            write("src/com.acme.hello/module-info.java", "module com.acme.hello {\n  requires java.logging;\n}\n");
            write("src/com.acme.hello/com/acme/hello/Main.java", """
                package com.acme.hello;
                import java.time.*; import java.time.format.*; import java.util.*; import java.util.regex.*; import java.util.stream.*;
                public class Main { record Line(String user, int n) {}
                  public static void main(String[] a) {                     // a small "real" start-up: parse, format, group, log
                    List<Line> ls = Stream.of("ana=3", "bo=5", "ana=4").map(s -> s.split("=")).map(p -> new Line(p[0], Integer.parseInt(p[1]))).toList();
                    Map<String, Integer> sum = ls.stream().collect(Collectors.groupingBy(Line::user, TreeMap::new, Collectors.summingInt(Line::n)));
                    String when = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(OffsetDateTime.of(2026, 12, 6, 9, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30)));
                    boolean ok = Pattern.compile("^[a-z]+=\\\\d+$").matcher("ana=3").matches();
                    java.util.logging.Logger log = java.util.logging.Logger.getLogger("hello"); log.fine("started");   // FINE is below the default level: nothing printed
                    System.out.println(sum + " " + when + " " + ok + " " + log.getName()); } }
                """);
            write("src/com.acme.tiny/module-info.java", "module com.acme.tiny {\n}\n");
            write("src/com.acme.tiny/com/acme/tiny/Hi.java", "package com.acme.tiny;\npublic class Hi { public static void main(String[] a) { System.out.println(\"hi\"); } }\n");
            tool("javac", "-d", t("mods"), "--module-source-path", t("src"), "-m", "com.acme.hello,com.acme.tiny");
            Files.createDirectories(tmp.resolve("jars"));                       // application CDS needs jars, not class directories, on the path
            tool("jar", "--create", "--file", t("jars/hello.jar"), "-C", t("mods/com.acme.hello"), ".");
            tool("jar", "--create", "--file", t("jars/tiny.jar"), "-C", t("mods/com.acme.tiny"), ".");
            String mp = t("jars");
            System.out.println("app output: " + run(List.of(jdkJava, "-p", mp, "-m", "com.acme.hello/com.acme.hello.Main")).strip());
            long classes = run(List.of(jdkJava, "-Xlog:class+load=info", "-p", mp, "-m", "com.acme.hello/com.acme.hello.Main")).lines().filter(l -> l.contains("class,load")).count();
            System.out.printf("classes loaded by the app: %,d%n", classes);

            long t0 = System.nanoTime();
            tool("jlink", "--module-path", mp, "--add-modules", "com.acme.hello", "--output", t("img"), "--strip-debug", "--no-header-files", "--no-man-pages");
            long jlinkMs = (System.nanoTime() - t0) / 1_000_000;
            tool("jlink", "--module-path", mp, "--add-modules", "com.acme.hello", "--output", t("img-cds"), "--strip-debug", "--no-header-files", "--no-man-pages");
            run(List.of(t("img-cds/bin/java"), "-Xshare:dump"));               // writes the image's own default CDS archive (what --generate-cds-archive does)
            tool("jlink", "--module-path", mp, "--add-modules", "com.acme.hello", "--output", t("img-zip"), "--strip-debug", "--no-header-files", "--no-man-pages", "--compress", "zip-6");
            tool("jlink", "--module-path", mp, "--add-modules", "com.acme.tiny", "--output", t("img-tiny"), "--strip-debug", "--no-header-files", "--no-man-pages");
            String mods = run(List.of(t("img/bin/java"), "--list-modules")).lines().map(l -> l.replaceAll("@.*", "")).reduce((x, y) -> x + ", " + y).orElse("");
            System.out.println("image sizes (bytes of files):");
            System.out.printf("  this JDK's java.home                     %,7.1f MB%n", size(Path.of(javaHome)) / 1e6);
            System.out.printf("  jlink image for the app                  %,7.1f MB  (modules: %s; jlink took %,d ms)%n", size(tmp.resolve("img")) / 1e6, mods, jlinkMs);
            System.out.printf("  same, plus its own CDS archive           %,7.1f MB%n", size(tmp.resolve("img-cds")) / 1e6);
            System.out.printf("  same, --compress zip-6 (no CDS)          %,7.1f MB%n", size(tmp.resolve("img-zip")) / 1e6);
            System.out.printf("  jlink image for hello-world (java.base)  %,7.1f MB%n", size(tmp.resolve("img-tiny")) / 1e6);
            System.out.printf("  of the hello-world image: lib/modules %,.1f MB, lib/server/libjvm.so %,.1f MB; of java.home: jmods %,.1f MB (only jlink needs them)%n",
                Files.size(tmp.resolve("img-tiny/lib/modules")) / 1e6, Files.size(tmp.resolve("img-tiny/lib/server/libjvm.so")) / 1e6, size(Path.of(javaHome, "jmods")) / 1e6);
            System.out.println("  CDS archive present: full JDK " + Files.exists(Path.of(javaHome, "lib/server/classes.jsa")) + ", app image " + Files.exists(tmp.resolve("img/lib/server/classes.jsa"))
                + ", app image after -Xshare:dump " + Files.exists(tmp.resolve("img-cds/lib/server/classes.jsa")));

            List<String> app = List.of("-p", mp, "-m", "com.acme.hello/com.acme.hello.Main");
            run(concat(List.of(jdkJava, "-XX:ArchiveClassesAtExit=" + t("app.jsa")), app));   // a training run writes an application CDS archive
            System.out.printf("application CDS archive: %,.1f MB%n", Files.size(tmp.resolve("app.jsa")) / 1e6);
            System.out.println("start-up, median of " + LAUNCHES + " launches after one warm-up (whole process, ms):");
            String[][] cfg = {
                {"full JDK, default CDS archive", ""}, {"full JDK, -Xshare:off (no CDS)", "-Xshare:off"}, {"full JDK + application CDS archive", "-XX:SharedArchiveFile=" + t("app.jsa")}};
            for (String[] c : cfg) {
                List<String> cmd = new ArrayList<>(List.of(jdkJava)); if (!c[1].isEmpty()) cmd.add(c[1]); cmd.addAll(app);
                System.out.printf("  %-40s %6.1f ms%n", c[0], medianMs(cmd));
            }
            System.out.printf("  %-40s %6.1f ms%n", "jlink image, no CDS archive", medianMs(List.of(t("img/bin/java"), "-m", "com.acme.hello/com.acme.hello.Main")));
            System.out.printf("  %-40s %6.1f ms%n", "jlink image with its own CDS archive", medianMs(List.of(t("img-cds/bin/java"), "-m", "com.acme.hello/com.acme.hello.Main")));
            System.out.printf("  %-40s %6.1f ms%n", "jlink image, --compress zip-6", medianMs(List.of(t("img-zip/bin/java"), "-m", "com.acme.hello/com.acme.hello.Main")));
            System.out.printf("  %-40s %6.1f ms%n", "hello-world, full JDK", medianMs(List.of(jdkJava, "-p", mp, "-m", "com.acme.tiny/com.acme.tiny.Hi")));
        } finally {
            try (var w = Files.walk(tmp)) { w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
        System.out.println("temp dir removed: " + !Files.exists(tmp));
    }
    static List<String> concat(List<String> a, List<String> b) { List<String> r = new ArrayList<>(a); r.addAll(b); return r; }
}
```

Real output (JDK 21):

```text
app output: {ana=7, bo=5} 2026-12-06T09:00:00+05:30 true hello
classes loaded by the app: 1,137
image sizes (bytes of files):
  this JDK's java.home                       299.9 MB
  jlink image for the app                     55.0 MB  (modules: com.acme.hello, java.base, java.logging; jlink took 1,359 ms)
  same, plus its own CDS archive              68.2 MB
  same, --compress zip-6 (no CDS)             40.9 MB
  jlink image for hello-world (java.base)     54.8 MB
  of the hello-world image: lib/modules 26.0 MB, lib/server/libjvm.so 27.1 MB; of java.home: jmods 85.1 MB (only jlink needs them)
  CDS archive present: full JDK true, app image false, app image after -Xshare:dump true
application CDS archive: 0.4 MB
start-up, median of 9 launches after one warm-up (whole process, ms):
  full JDK, default CDS archive              82.3 ms
  full JDK, -Xshare:off (no CDS)            106.5 ms
  full JDK + application CDS archive         67.0 ms
  jlink image, no CDS archive                82.4 ms
  jlink image with its own CDS archive       68.2 ms
  jlink image, --compress zip-6             105.8 ms
  hello-world, full JDK                      47.3 ms
temp dir removed: true
```

| Setup | Size | Start-up (median of 9) |
|---|---|---|
| full JDK, default CDS archive | 299.9 MB | 79.4–83.2 ms |
| full JDK, `-Xshare:off` | same | 100.3–109.2 ms |
| full JDK + application CDS archive (0.4 MB) | same | 65.0–72.5 ms |
| jlink image (3 modules), no archive | 55.0 MB | 81.3–85.3 ms |
| jlink image + its own CDS archive | 68.2 MB | 64.4–68.2 ms |
| jlink image, `--compress zip-6` | 40.9 MB | 105.1–107.8 ms |
| hello-world on the full JDK (for scale) | – | 47.0–49.2 ms |

- **CDS is a large share of start-up here:** turning sharing off cost 22%–32% over the default archive; adding an application archive (one training run with `-XX:ArchiveClassesAtExit`) saved 12%–20% against the default. The app loaded 1,137 classes; with an archive most of them are mapped from it instead of being parsed and verified.
- **A jlink image without an archive was about as fast as the full JDK with one:** 81.3–85.3 against 79.4–83.2 ms, within 5 ms in every run, although the image had no `classes.jsa` (checked: `false`). My guess, not measured separately: with only 3 modules, the module graph the JVM resolves at start-up is tiny, while the full JDK without an archive resolves all 69. With its own archive the image took 64.4–68.2 ms, close to the full JDK plus an application archive (65.0–72.5 ms, within 9 ms in every run); which of the two was faster changed from run to run.
- **Compression trades start-up for size:** `--compress zip-6` saved 14.1 MB on disk and cost 24%–29% at every start-up, because classes are inflated when loaded.
- **Most of a small image is the JVM itself:** a `java.base`-only image was 54.8 MB, of which `lib/server/libjvm.so` was 27.1 MB and the `modules` file 26.0 MB. On this Debian build `libjvm.so` seems to carry its symbols (as far as I can tell from its size; I didn't inspect it); jlink's `--strip-native-debug-symbols` targets that, as I know it, and I didn't try it. The full `java.home` (299.9 MB) includes 85.1 MB of `jmods` that only jlink needs.
- **jlink is quick:** building the app's image took 1,202–1,359 ms.
- **These are the numbers of a tiny app.** Frameworks load thousands more classes, so CDS saves more absolute time there (Spring Boot documents CDS support from 3.3, as I know it); none of that was run here.

## 6. Where this bites in a backend
> **In one line:** the places packaging decides whether production works.
>
> **Picture:** the library's books arriving at other buildings.

- **Dependency conflicts:** `NoSuchMethodError`, `NoClassDefFoundError` or `AbstractMethodError` after adding a dependency almost always mean two versions of one library. Read the tree (`mvn dependency:tree`, `gradle dependencies`, as I know them), pin one version (a BOM or dependency management), and add an enforcer rule for duplicate classes.
- **Shading:** a library that bundles a renamed copy of its own dependency (`com.google.common` → `org.foo.shaded.guava`) avoids clashing with yours; the cost is bigger jars and duplicated code.
- **Spring Boot's jar** keeps dependencies as nested jars under `BOOT-INF/lib` with its own launcher class loader, so service files don't collide; a "shaded" fat jar needs merge rules. Layered jars put rarely-changing dependencies in a lower Docker layer, as I know them.
- **Docker images:** a multi-stage build with `jdeps --print-module-deps` and `jlink` gives a runtime of tens of MB instead of a full JDK; the image must be built for the same OS and CPU it runs on.
- **`--add-opens` flags** in start scripts mean a library reflects into JDK internals; keep the list short and know which library needs each one.
- **Start-up in autoscaling and serverless:** CDS archives (and, beyond what was run here, GraalVM native images or CRaC checkpoints, as I know them) cut cold-start time; measure with the real app, as this lesson's tiny app shows only the shape.
- **Plugin systems** (report engines, payment connectors) load each plugin in its own class loader and share only interfaces from the parent; leaking a plugin's object into a static cache keeps its loader alive and leaks its classes.

## 7. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the librarian's tools.

| Built-in | What it does | Used for |
|---|---|---|
| `java.util.spi.ToolProvider.findFirst("javac" / "jar" / "jdeps" / "jlink")` | runs a JDK tool inside the current JVM and returns its exit code | building everything without shell commands |
| `ProcessBuilder(...).redirectErrorStream(true)` | starts a separate process, merging its stderr into stdout | running each test in a fresh JVM |
| `System.getProperty("java.home")` | the running JDK's directory | finding `bin/java` and `jmods` |
| `URLClassLoader(urls, null)` | a class loader over jars, here with no parent but the bootstrap loader | loading two versions of one class |
| `Class.forName`, `getDeclaredField`, `setAccessible` | reflection; `setAccessible` is checked against `opens` | the `InaccessibleObjectException` demo |
| `ServiceLoader.load(Plugin.class)` | finds providers from `provides` or `META-INF/services` | plugins and codecs |
| `ModuleLayer.boot().findModule("java.base")` + `getDescriptor().exports()` | the running module graph and a module's exports | counting `java.base`'s exported packages |
| `java.util.zip.ZipFile` | reads a jar's entries | the naive fat-jar merge |
| `Files.createTempDirectory`, `Files.walk` | a temp directory, deleted afterwards | every program cleans up after itself |
| `-Xlog:class+load`, `-Xshare:off`, `-XX:ArchiveClassesAtExit`, `-XX:SharedArchiveFile`, `-Xshare:dump` | JVM flags for class-load logging and CDS | counting classes and building archives |

## 8. Common mistakes
> **In one line:** the slips that break a deploy.
>
> **Picture:** the warning signs in the library.

- **Adding `-cp` to a `java -jar` command** and expecting it to count: it's ignored.
- **Letting two versions of a library onto the classpath:** the first wins, and the other code fails later with `NoSuchMethodError`.
- **Treating `NoSuchMethodError` as a code bug:** it's a packaging bug.
- **Building a fat jar without merging `META-INF/services`:** plugins disappear (`[A, B]` became `[B]`).
- **Casting objects across class loaders:** same name, different class, `ClassCastException`.
- **Thinking `public` means public on the module path:** packages must be exported, and reflection needs `opens`.
- **Shipping only `provides` (or only a service file) in a library used both ways:** one of the two paths finds nothing.
- **Splitting one package across two jars:** fine on the classpath until the module path refuses to start.
- **Relying on an automatic module name taken from a file name:** rename the jar and the `requires` breaks.
- **Compressing a jlink image for a latency-sensitive service** without measuring: it cost 24%–29% per start here.
- **Forgetting that a jlink image is per platform:** an image built on macOS doesn't run in a Linux container.

## 9. Every-corner checklist
> **In one line:** what to check before you say "it's packaged".
>
> **Picture:** the shipping checklist.

- [ ] `java -jar` works from a clean directory; the manifest has `Main-Class` (and `Class-Path` or nested jars).
- [ ] One version of each library; duplicate classes checked in the build.
- [ ] Service files merged in any fat jar; plugin count checked at start-up.
- [ ] Modules: exports minimal, `opens` only for packages frameworks reflect on, no split packages, `Automatic-Module-Name` in libraries.
- [ ] `jdeps --print-module-deps` matches the jlink `--add-modules` list.
- [ ] The image runs on the target OS and CPU; CDS archive generated for the image.
- [ ] Start-up measured as whole-process time on the real app, several launches, median.

## 10. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **How does the JVM find a class?** It asks a class loader, which first asks its parent (bootstrap → platform → application); the application loader searches the classpath in order, or the module that owns the package on the module path.
2. **Two versions of a library are on the classpath: what happens?** The first one listed wins for every class it contains, silently; code compiled against the other may fail with `NoSuchMethodError` or `NoClassDefFoundError`.
3. **`ClassNotFoundException` vs `NoClassDefFoundError`?** The first is thrown when code asks for a class by name and it isn't found; the second when a class that existed at compile time is missing (or failed to initialise) when code that uses it runs.
4. **What does `NoSuchMethodError` mean?** The class exists but not with the method the caller was compiled against: a version mismatch.
5. **Can one JVM hold two versions of a class?** Yes, in two class loaders; they are different classes, and casting between them fails.
6. **Why do fat jars break plugins?** Each library's `META-INF/services` file has the same path, and a naive merge keeps only one; merge them or keep nested jars.
7. **`exports` vs `opens`?** `exports` allows compile-time and runtime access to public types; `opens` allows deep reflection (private members), which frameworks need.
8. **What is a split package?** One package in two modules; the module system refuses to start.
9. **What is an automatic module?** A plain jar on the module path, named from its manifest or file name, exporting everything.
10. **How do you shrink a Java container image?** `jdeps --print-module-deps`, then `jlink --add-modules … --strip-debug --no-man-pages --no-header-files` in a multi-stage build; here 3 modules gave 55.0 MB against 299.9 MB for the full JDK.
11. **How do you make a Java service start faster?** Measure first; then class data sharing (an application archive saved 12%–20% here), fewer classes loaded at start-up, lazy initialisation, and beyond that native images or checkpoint/restore, as I know them.
12. **Is jlink's compression free?** No: it saved 14.1 MB and cost 24%–29% at each start here.

## 11. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"After adding a reporting library, startup fails with `NoSuchMethodError` in Jackson."** Two Jackson versions; the reporting library brought an older one that comes first. Read the dependency tree, pin one version, exclude the other.
2. **"Our payment connectors work in the IDE but not in the fat jar."** Service files overwrote each other; add a services merge rule, or ship nested jars.
3. **"A `ClassCastException` says `Cannot cast X to X`."** Two class loaders defined X (a plugin, a hot reload, a test framework). Share the interface from a common parent loader.
4. **"After moving to modules, Hibernate can't read our entities."** The entity package isn't opened; add `opens com.acme.model;` (to the framework's module if you want to be strict).
5. **"Our container image is 450 MB and cold start is slow in autoscaling."** jlink a runtime with only the needed modules, add a CDS archive for the app, and measure start-up on the real service.
6. **"A library works on the classpath but the module path won't start: package in both modules."** A split package between two jars; merge them, or keep that pair on the classpath until the library fixes it.

## 12. Practice tasks and quick revision
> **In one line:** do these, then read the sticky note.
>
> **Picture:** the warm-up laps and the note on the monitor.

1. In `PackagingBasics`, give `Main` a dependency on `lib-1.0` only and run it with 2.0: does it still work? (Adding methods is compatible; removing them isn't.)
2. In `Modules`, change `opens` instead of using `--add-opens`: add `opens com.acme.core.internal to com.acme.app;` and rerun.
3. In `StartupAndImages`, add `java.sql` to the app's `requires` and see how the image size and start-up change.
4. Write a `ServiceLoader` host that prints which jar each plugin came from (`getProtectionDomain().getCodeSource()`).

**Practice:** [Day 55 practice problems](day-55-practice-problems.md): 12 Java problems checked against independent Python versions.

**Quick revision:**
- Jar = zip + manifest; `-jar` ignores `-cp`.
- Classpath: first match wins, silently; `NoSuchMethodError` = version clash.
- Class identity = name + loader; parents first.
- Fat jars: merge `META-INF/services`.
- Modules: `requires`, `exports` (types), `opens` (reflection), `uses`/`provides`; no split packages.
- jdeps → jlink; images are per platform.
- CDS: default archive on, application archive faster still; compression costs start-up.
