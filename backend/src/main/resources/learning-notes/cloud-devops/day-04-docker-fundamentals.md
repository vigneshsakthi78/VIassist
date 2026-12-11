# Cloud and DevOps Day 4: Docker Fundamentals

**Goal:** understand what a Docker image really is (a stack of read-only layers, each one a tar file named by its SHA-256), what a container is (a process with a thin writable layer on top), how the build cache decides what to rebuild, and how to write a small, fast-building, well-behaved Dockerfile for a Spring Boot app with a multi-stage build and Spring Boot's layered jar. Docker isn't installed on this box and nothing is downloaded, so every `docker` command is shown and marked `# not run`. The ideas are rebuilt as small JDK 21 programs, and two sandbox sessions use real `tar`, `sha256sum` and `java` inside the learning folder.

**Facts used today:** read on 2026-12-05 from official sources, no copies kept. From the Docker documentation: `docker stop` sends SIGTERM to the container's main process and SIGKILL after a grace period, which defaults to 10 seconds for Linux containers; once a layer's cache is invalidated, every layer after it is rebuilt too; the shell form of `ENTRYPOINT` runs under `/bin/sh -c`, which does not pass signals, so the app doesn't get the SIGTERM; and multi-stage builds copy files between stages with `COPY --from`. From the Spring Boot reference: the layered jar's four default layers are `dependencies`, `spring-boot-loader`, `snapshot-dependencies` and `application`, extracted with `java -Djarmode=tools -jar app.jar extract --layers --destination extracted`. The JVM's container defaults (`UseContainerSupport` on, `MaxRAMPercentage` 25) were read from the JDK 21 installed here with `-XX:+PrintFlagsFinal` (section 9 shows the real output).

## 1. Words you need today
> **In one line:** an image is a read-only template made of layers, a container is a running process started from an image with its own writable layer, a Dockerfile is the recipe and a registry is where images are stored and shared.
>
> **Picture:** a ready-meal factory: the recipe card (Dockerfile), the sealed frozen meal (image), the meal heating on your plate (container), and the supermarket freezer where meals wait (registry).

| Word | Meaning in one line | Example |
|---|---|---|
| Image | Read-only stack of layers plus settings (entrypoint, env, user) | `shop/orders:1.4.2` |
| Layer | One tar file of filesystem changes, named by its SHA-256 | the layer that adds `/app/lib` |
| Container | A process started from an image, with a writable layer on top | `orders-1` running on port 8080 |
| Dockerfile | The text recipe that builds an image, one instruction per step | `FROM`, `COPY`, `RUN`, `ENTRYPOINT` |
| Build context | The files sent to the builder (the folder you build from) | `.` minus what `.dockerignore` excludes |
| Registry | A server that stores images | Docker Hub, Amazon ECR, GitHub Container Registry |
| Tag | A movable name for an image | `1.4.2`, `latest` |
| Digest | The fixed SHA-256 id of an image's manifest | `sha256:3f1c...` |
| Base image | The image your `FROM` starts from | `eclipse-temurin:21-jre` |
| Multi-stage build | Several `FROM` stages; only the last one becomes the image | build with Maven, run with a JRE |

**Container vs virtual machine:** a VM boots its own kernel on virtual hardware; a container is an ordinary Linux process on the host's kernel, fenced off with namespaces (its own view of processes, network and files) and cgroups (limits on CPU and memory). That's why containers start in milliseconds and why a container's memory limit is something the JVM must notice (section 9).

## 2. Images and layers: content-addressed tar files
> **In one line:** each layer is a tar of the files a build step added or changed, named by the SHA-256 of its bytes, so identical layers are stored once and shared by every image that uses them.
>
> **Picture:** a library that shelves books by a fingerprint of their text: two people donating the same book add only one copy.

The program below gives each layer an id from the SHA-256 of its contents, then stores two images that share a base OS and a JRE layer. It counts the space with and without sharing:

```java
import java.nio.charset.StandardCharsets;                                       // bytes of a string
import java.security.MessageDigest;                                             // SHA-256
import java.util.*;                                                             // maps and lists

public class LayerStore {                                                       // a tiny model of an image store
    record Layer(String content, int sizeMb) {                                  // a layer: what it holds and its size
        String id() throws Exception {                                          // the layer's id comes from its content
            byte[] h = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)); // hash the bytes
            return "sha256:" + HexFormat.of().formatHex(h).substring(0, 12);    // shortened for printing
        }                                                                       // end id
    }                                                                           // end Layer

    public static void main(String[] args) throws Exception {                   // build two images
        Layer os = new Layer("debian base files", 28);                         // shared base OS layer
        Layer jre = new Layer("temurin 21 jre", 120);                          // shared Java runtime layer
        Layer orders = new Layer("orders.jar v1", 25);                         // app layer of image 1
        Layer payments = new Layer("payments.jar v1", 25);                     // app layer of image 2
        Map<String, List<Layer>> images = new LinkedHashMap<>();                // image name -> its layers, bottom first
        images.put("orders:1", List.of(os, jre, orders));                       // image 1
        images.put("payments:1", List.of(os, jre, payments));                   // image 2
        Map<String, Integer> store = new LinkedHashMap<>();                     // layer id -> size: each id stored once
        int naive = 0;                                                          // space if every image kept its own copy
        for (var e : images.entrySet()) {                                       // each image
            System.out.println(e.getKey());                                     // the image name
            for (Layer l : e.getValue()) {                                      // each layer, bottom to top
                boolean had = store.containsKey(l.id());                        // already stored?
                store.put(l.id(), l.sizeMb());                                  // store it (no-op if present)
                naive += l.sizeMb();                                            // count it for the no-sharing case
                System.out.printf("  %s %4d MB %s%n", l.id(), l.sizeMb(), had ? "already stored" : "new"); // report
            }                                                                   // end layers
        }                                                                       // end images
        int shared = store.values().stream().mapToInt(Integer::intValue).sum(); // space with sharing
        System.out.printf("without sharing %d MB, with sharing %d MB, saved %d MB%n", naive, shared, naive - shared); // totals
    }                                                                           // end main
}                                                                               // end class
```

```text
orders:1
  sha256:a3605b22e7f3   28 MB new
  sha256:1933233fe6f8  120 MB new
  sha256:fc3644945ed5   25 MB new
payments:1
  sha256:a3605b22e7f3   28 MB already stored
  sha256:1933233fe6f8  120 MB already stored
  sha256:e067392318a3   25 MB new
without sharing 346 MB, with sharing 198 MB, saved 148 MB
```

The same holds when you push or pull: a registry and a host only transfer layers they don't have yet. That is why a shared base image across services pays off, and why a small top layer (only your code) makes deploys fast.

A layer really is just a tar archive. This sandbox session builds two "layers" with real `tar`, made reproducible with a fixed time, owner and file order, and shows that the same content gives the same digest and one changed byte gives a new one:

```bash
# sandbox: a layer is a tar file and its id is the SHA-256 of the bytes
mkdir -p v1/app v2/app                                      # two versions of the same folder
printf 'hello\n' > v1/app/a.txt                             # version 1 of the file
printf 'hello\n' > v2/app/a.txt                             # an identical copy
chmod 755 v1/app v2/app && chmod 644 v1/app/a.txt v2/app/a.txt   # same permissions in both
T='--sort=name --mtime=2026-01-01T00:00Z --owner=0 --group=0 --numeric-owner --format=gnu'   # reproducible tar options
tar $T -C v1 -cf layer1.tar app                             # pack version 1
tar $T -C v2 -cf layer2.tar app                             # pack the identical copy
printf 'hello!\n' > v2/app/a.txt                            # change one character
tar $T -C v2 -cf layer3.tar app                             # pack the changed version
sha256sum layer1.tar layer2.tar layer3.tar | cut -c1-16,65- # first 16 hex digits and the file name
tar -tvf layer1.tar                                         # what's inside: a folder and a file
```

```text
b3bc52e274ef0020  layer1.tar
b3bc52e274ef0020  layer2.tar
6d2e439efe077fdc  layer3.tar
drwxr-xr-x 0/0               0 2026-01-01 00:00 app/
-rw-r--r-- 0/0               6 2026-01-01 00:00 app/a.txt
```

Layers 1 and 2 have the same id, so a registry would store and send them once; layer 3 differs by one byte and gets a completely new id. (Real images also compress layers and list them in a JSON manifest, and the manifest's own SHA-256 is the image digest.)

## 3. Union filesystem and copy-on-write
> **In one line:** the container sees all layers merged into one tree, the top layer wins, a deletion is only a "whiteout" marker in a higher layer, and changing a file copies it up into the container's writable layer first.
>
> **Picture:** a stack of transparent sheets on an overhead projector: you see through to lower sheets unless a higher one covers a spot, and painting over a spot on the top sheet never erases the sheet below.

Three rules that matter in practice:

- **Deleting in a later step doesn't shrink the image.** `RUN rm big.tar` adds a whiteout; the bytes still sit in the earlier layer and are still downloaded. Delete in the same `RUN` that created the file, or use a multi-stage build.
- **The writable layer dies with the container.** Anything written inside a container (logs, uploads) is gone after `docker rm` unless it's on a volume (Day 5).
- **Secrets copied in an early layer stay in the image** even if a later layer deletes them; anyone who pulls the image can read the old layer.

This program merges layers top-down, handles a whiteout, and does a copy-on-write edit in the container layer:

```java
import java.util.*;                                                             // maps and lists

public class Overlay {                                                          // merged view of image layers
    static final String WHITEOUT = "<deleted>";                                 // marker a higher layer uses to hide a file
    record Entry(String content, int sizeMb) {}                                 // a file's content and size

    static Entry lookup(List<Map<String, Entry>> layers, String path) {         // find the visible version of a file
        for (int i = layers.size() - 1; i >= 0; i--) {                          // search from the top layer down
            Entry e = layers.get(i).get(path);                                  // does this layer mention the path?
            if (e != null) return e.content().equals(WHITEOUT) ? null : e;      // first mention wins; a whiteout hides it
        }                                                                       // end search
        return null;                                                            // no layer has it
    }                                                                           // end lookup

    public static void main(String[] args) {                                    // build an image and run a container
        Map<String, Entry> base = new LinkedHashMap<>();                        // layer 1: the base image
        base.put("/etc/app.conf", new Entry("port=80", 1));                     // a default config
        base.put("/bin/sh", new Entry("shell", 2));                             // a shell
        Map<String, Entry> step2 = new LinkedHashMap<>();                       // layer 2: RUN download
        step2.put("/tmp/tools.tar", new Entry("build tools", 200));            // a big download
        Map<String, Entry> step3 = new LinkedHashMap<>();                       // layer 3: RUN rm /tmp/tools.tar
        step3.put("/tmp/tools.tar", new Entry(WHITEOUT, 0));                   // only a marker
        Map<String, Entry> container = new LinkedHashMap<>();                   // the container's writable layer
        List<Map<String, Entry>> stack = new ArrayList<>(List.of(base, step2, step3, container)); // bottom to top

        Entry conf = lookup(stack, "/etc/app.conf");                            // the app wants to edit its config
        container.put("/etc/app.conf", new Entry("port=8080", conf.sizeMb()));  // copy-up: the edited copy goes on top
        container.put("/var/log/app.log", new Entry("started", 1));            // a log written at run time

        for (String p : List.of("/etc/app.conf", "/tmp/tools.tar", "/bin/sh", "/var/log/app.log")) { // what the container sees
            Entry e = lookup(stack, p);                                         // visible version
            System.out.printf("%-17s %s%n", p, e == null ? "(not visible)" : e.content()); // print it
        }                                                                       // end loop
        System.out.println("base layer still has /etc/app.conf = " + base.get("/etc/app.conf").content()); // lower layer untouched
        int image = 0;                                                          // bytes in the read-only image layers
        for (Map<String, Entry> l : stack.subList(0, 3)) for (Entry e : l.values()) image += e.sizeMb(); // add up layers 1 to 3
        System.out.println("image size " + image + " MB although tools.tar is not visible"); // the deleted file still costs space
    }                                                                           // end main
}                                                                               // end class
```

```text
/etc/app.conf     port=8080
/tmp/tools.tar    (not visible)
/bin/sh           shell
/var/log/app.log  started
base layer still has /etc/app.conf = port=80
image size 203 MB although tools.tar is not visible
```

**Dry run of `lookup` for `/etc/app.conf` after the edit** (the stack has 4 layers, index 0 at the bottom):

| Step | Layer checked | Mentions the path? | Result |
|---|---|---|---|
| 1 | 3 (container) | yes: `port=8080` | not a whiteout, return it |
| - | 2, 1, 0 | not checked | the base copy `port=80` stays hidden but unchanged |

**And for `/tmp/tools.tar`:** layer 3 (container) doesn't mention it; layer 2 (`RUN rm`) has the whiteout, so the answer is "not visible" and layer 1's 200 MB copy is never reached, yet it's still part of the image.

## 4. Dockerfile instructions
> **In one line:** a Dockerfile is a list of instructions run top to bottom; `FROM` picks the base, `COPY` and `RUN` add layers, and `ENV`, `EXPOSE`, `USER`, `ENTRYPOINT` and `CMD` only record settings.
>
> **Picture:** a recipe card: "start from this dough, add these, bake this long, serve like this".

| Instruction | What it does | Adds a filesystem layer? | Tip |
|---|---|---|---|
| `FROM image AS name` | starts a stage from a base image | uses the base's layers | pin a version (`21-jre`), not `latest` |
| `WORKDIR /app` | sets (and creates) the working folder | tiny | use it instead of `RUN cd` |
| `COPY src dest` | copies files from the build context | yes | copy what changes least first |
| `COPY --from=build a b` | copies from an earlier stage | yes | the heart of multi-stage builds |
| `RUN cmd` | runs a command at build time | yes | chain and clean up in the same `RUN` |
| `ENV KEY=value` | sets an environment variable for later steps and at run time | no (metadata) | never put secrets here |
| `ARG NAME` | a build-time variable | no | visible in image history: no secrets |
| `EXPOSE 8080` | documents the port | no | it doesn't publish anything; `-p` does |
| `USER app` | runs later steps and the container as that user | no | don't run as root |
| `ENTRYPOINT ["java","-jar","app.jar"]` | the program the container runs | no | use the exec (JSON) form |
| `CMD ["--spring.profiles.active=prod"]` | default arguments (or default command) | no | overridden by `docker run image args` |
| `HEALTHCHECK CMD ...` | a command Docker runs to judge health | no | Kubernetes ignores it and uses probes (Day 7) |

**ENTRYPOINT vs CMD:** the container runs `ENTRYPOINT` + `CMD`. With `ENTRYPOINT ["java","-jar","app.jar"]` and `CMD ["--server.port=8080"]`, `docker run img --server.port=9090` replaces only the `CMD` part. **Exec form vs shell form:** `ENTRYPOINT ["java","-jar","app.jar"]` starts Java directly as process 1; `ENTRYPOINT java -jar app.jar` starts `/bin/sh -c "java -jar app.jar"`, so the shell is process 1 and, as the Docker docs say, it doesn't pass signals on (section 8 shows what that costs).

## 5. The build cache
> **In one line:** each instruction's result is cached; a step is reused only if the step and everything before it are unchanged (for `COPY`, the copied files' contents too), and the first changed step forces every later step to run again.
>
> **Picture:** a row of dominoes: knock over number 3 and 4, 5 and 6 fall too, but 1 and 2 stay standing.

So order steps from "changes least" to "changes most": the base image, then the dependency list (`pom.xml`), then downloading dependencies, then the source code, then compiling. This program builds a Spring Boot project twice with two Dockerfile orderings and two kinds of change:

```java
import java.util.*;                                                             // lists and sets

public class BuildCache {                                                       // which steps re-run after a change
    record Step(String instr, Set<String> inputs, int seconds) {}               // instruction, files it reads, time to run

    static int build(String label, List<Step> steps, Set<String> changed) {     // simulate a rebuild after a change
        boolean broken = false;                                                 // has the cache chain broken yet?
        int total = 0;                                                          // seconds spent
        StringBuilder sb = new StringBuilder();                                 // HIT/RUN per step
        for (Step s : steps) {                                                  // top to bottom
            if (!broken && !Collections.disjoint(s.inputs(), changed)) broken = true; // first step that reads a changed file
            sb.append(broken ? " RUN" : " hit");                                // after the break everything runs
            if (broken) total += s.seconds();                                   // pay for the steps that run
        }                                                                       // end steps
        System.out.printf("%-22s%s -> %3d s%n", label, sb, total);              // one line per build
        return total;                                                           // seconds
    }                                                                           // end build

    public static void main(String[] args) {                                    // compare two Dockerfiles
        Set<String> all = Set.of("pom.xml", "src/Order.java");                  // every file in the context
        List<Step> naive = List.of(                                             // copy everything, then build
            new Step("FROM maven", Set.of(), 0),                                // base image (already pulled)
            new Step("COPY . .", all, 1),                                       // reads every file
            new Step("RUN mvn package", all, 180));                             // downloads dependencies and compiles
        List<Step> ordered = List.of(                                           // dependencies first, code last
            new Step("FROM maven", Set.of(), 0),                                // base image
            new Step("COPY pom.xml .", Set.of("pom.xml"), 1),                  // only the dependency list
            new Step("RUN mvn dependency:go-offline", Set.of("pom.xml"), 150), // download dependencies
            new Step("COPY src ./src", Set.of("src/Order.java"), 1),           // the code
            new Step("RUN mvn -o package", all, 30));                           // compile and package, offline
        for (String change : List.of("src/Order.java", "pom.xml")) {            // a code change, then a dependency change
            System.out.println("changed " + change);                            // heading
            build("  copy-everything", naive, Set.of(change));                  // the naive order
            build("  dependencies-first", ordered, Set.of(change));             // the better order
        }                                                                       // end changes
    }                                                                           // end main
}                                                                               // end class
```

```text
changed src/Order.java
  copy-everything      hit RUN RUN -> 181 s
  dependencies-first   hit hit hit RUN RUN ->  31 s
changed pom.xml
  copy-everything      hit RUN RUN -> 181 s
  dependencies-first   hit RUN RUN RUN RUN -> 182 s
```

**Dry run of the dependencies-first build after editing `src/Order.java`:**

| Step | Inputs | Changed input? | Chain broken? | Result | Seconds |
|---|---|---|---|---|---|
| FROM maven | none | no | no | hit | 0 |
| COPY pom.xml | pom.xml | no | no | hit | 0 |
| RUN go-offline | pom.xml | no | no | hit | 0 |
| COPY src | src/Order.java | yes | yes, from here | RUN | 1 |
| RUN mvn -o package | all | (already broken) | yes | RUN | 30 |

Total 31 s instead of 181 s: most of the build time is dependency download, and it now happens only when `pom.xml` changes. Two more cache facts from the Docker docs: a `RUN` step isn't re-run just because the outside world changed (`RUN apt-get update` stays cached until you build with `--no-cache` or change an earlier step), and a `.dockerignore` that leaves out `target/`, `.git/` and IDE files stops unrelated files from breaking the `COPY` cache (section 10).

## 6. A Dockerfile for a Spring Boot app
> **In one line:** build the jar in a Maven stage, extract Spring Boot's four layers in a second stage, and copy them into a slim JRE image in dependency-first order, run as a non-root user with an exec-form `ENTRYPOINT`.
>
> **Picture:** a bakery kitchen (Maven, JDK, sources) that sends only the finished loaves, sorted by how often they change, to the small shop counter (the JRE image).

The naive version works but is slow to rebuild, big, and runs as root:

```dockerfile
# naive: one stage, everything in the final image
FROM maven:3.9-eclipse-temurin-21
WORKDIR /app
COPY . .
RUN mvn -q package -DskipTests
ENTRYPOINT java -jar target/orders.jar
```

Its problems: Maven, the JDK and the source code ship to production; any file change re-downloads every dependency (section 5); the shell-form `ENTRYPOINT` hides SIGTERM from Java (section 8); and it runs as root.

The better version, following the layout in the Spring Boot reference:

```dockerfile
# stage 1: build the jar, dependencies first for caching
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src ./src
RUN mvn -q -o package -DskipTests

# stage 2: split the jar into Spring Boot's layers
FROM eclipse-temurin:21-jre AS extract
WORKDIR /x
COPY --from=build /src/target/orders.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# stage 3: the runtime image, least-changing layer first
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=extract /x/extracted/dependencies/ ./
COPY --from=extract /x/extracted/spring-boot-loader/ ./
COPY --from=extract /x/extracted/snapshot-dependencies/ ./
COPY --from=extract /x/extracted/application/ ./
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "application.jar"]
```

Why four `COPY` steps? You change your own code many times a day, snapshot dependencies sometimes, and released dependencies rarely. Each `COPY` is its own layer, so after a code change only the small `application` layer is new, and only it gets pushed to the registry and pulled by every server. This program counts the bytes moved per deploy:

```java
import java.util.*;                                                             // maps

public class SpringLayers {                                                     // bytes pushed and pulled per deploy
    public static void main(String[] args) {                                    // compare one fat-jar layer with four layers
        Map<String, Double> mb = new LinkedHashMap<>();                         // layer -> size in MB
        mb.put("dependencies", 56.0);                                           // released libraries (Spring, Jackson, ...)
        mb.put("spring-boot-loader", 0.4);                                      // the launcher classes
        mb.put("snapshot-dependencies", 0.0);                                   // none in this project
        mb.put("application", 1.6);                                             // our classes and resources
        double fat = mb.values().stream().mapToDouble(Double::doubleValue).sum(); // a fat jar is one layer with all of it
        int nodes = 10, deploysPerDay = 20;                                     // servers pulling each new image, deploys a day
        for (String change : List.of("application", "dependencies")) {          // a code change, then a library upgrade
            double layered = mb.get(change) + (change.equals("application") ? 0 : mb.get("application")); // the changed layers
            System.out.printf("%s change: fat jar %.1f MB, layered %.1f MB per pull%n", change, fat, layered); // per pull
            if (change.equals("application"))                                   // code changes happen all day
                System.out.printf("  per day (%d nodes x %d deploys): fat %.0f MB, layered %.0f MB%n", // daily traffic
                    nodes, deploysPerDay, fat * nodes * deploysPerDay, layered * nodes * deploysPerDay); // totals
        }                                                                       // end changes
    }                                                                           // end main
}                                                                               // end class
```

```text
application change: fat jar 58.0 MB, layered 1.6 MB per pull
  per day (10 nodes x 20 deploys): fat 11600 MB, layered 320 MB
dependencies change: fat jar 58.0 MB, layered 57.6 MB per pull
```

(A library upgrade usually changes your code too, so both layers move; that's rare, so the daily saving stands.) Another route with no Dockerfile at all: `mvn spring-boot:build-image` uses Cloud Native Buildpacks to produce a layered, non-root image; it needs a running Docker daemon, so it isn't run here.

## 7. Multi-stage builds
> **In one line:** a multi-stage build has several `FROM` stages; only the last becomes the image, so compilers, build tools, caches and source code stay behind, and `COPY --from` carries across just the output.
>
> **Picture:** moving house: you pack in a messy garage full of tape and boxes, but only the sealed boxes go on the lorry.

| What | Single stage | Multi-stage |
|---|---|---|
| JDK and Maven in the image | yes | no, only a JRE |
| Source code and `~/.m2` cache | yes | no |
| Image size | biggest (build image + project) | runtime base + the app |
| Attack surface | compilers, shells, build tools | only what the app needs |
| Rebuild speed | depends on order | each stage cached on its own |

Things worth knowing:

- **Stages are named** with `FROM ... AS build` and referenced with `COPY --from=build`. You can also copy from any image: `COPY --from=busybox:1.36 /bin/wget /usr/local/bin/`.
- **Build one stage only** with `docker build --target build .`, handy for running tests in the build stage in CI (Day 8).
- **Unused stages are skipped** by BuildKit (the default builder): building the final stage only builds the stages it depends on.
- **Secrets used in a build stage don't leak into the final image** if they're never copied, but `ARG` values and `RUN` commands are visible in the image history of the stage that has them. For credentials (a private Maven repository password) use BuildKit secret mounts, `RUN --mount=type=secret,id=m2 ...`, which never write the secret into any layer.

Choosing the runtime base:

| Base | Good for | Watch out for |
|---|---|---|
| `eclipse-temurin:21-jre` | the default for Spring Boot | a full Ubuntu userland: more packages to patch |
| `eclipse-temurin:21-jdk` | when you need `jcmd`, `jfr` tools inside | bigger; usually only for debugging images |
| Alpine-based JRE | small size | musl libc: check native libraries and DNS behaviour |
| Distroless Java | smallest attack surface, no shell | no shell to `exec` into; debug with ephemeral containers (Day 7) |
| `jlink` custom runtime | only the JDK modules the app uses | you maintain the module list |

## 8. Running containers: lifecycle, ports and signals
> **In one line:** `docker run` creates and starts a container from an image; `-p host:container` publishes a port; `docker stop` sends SIGTERM to process 1 and SIGKILL after 10 seconds, so the app must be process 1 and shut down within the grace period.
>
> **Picture:** a shop closing time: the manager says "closing in 10 minutes" (SIGTERM), customers at the till are served and the door is locked to new ones; at the deadline security clears the building (SIGKILL), finished or not.

```bash
# not run: Docker isn't installed here and these would start real containers
docker build -t shop/orders:1.0.0 .                         # build the image from the Dockerfile in this folder
docker images shop/orders                                   # list local images and their sizes
docker history shop/orders:1.0.0                            # one row per layer: size and the instruction that made it
docker run -d --name orders -p 8080:8080 -e SPRING_PROFILES_ACTIVE=prod --memory=1g shop/orders:1.0.0   # start in the background
docker ps                                                   # running containers, ports, status
docker logs -f orders                                       # follow the app's stdout and stderr
docker exec -it orders sh                                   # a shell inside the running container (if it has one)
docker inspect orders --format '{{.State.ExitCode}} {{.State.OOMKilled}}'   # why did it stop?
docker stop --time 30 orders                                # SIGTERM, then SIGKILL after 30 s instead of 10
docker rm orders                                            # delete the stopped container and its writable layer
```

| State | How you get there | Note |
|---|---|---|
| created | `docker create` | filesystem prepared, process not started |
| running | `docker start` or `docker run` | process 1 is your app |
| paused | `docker pause` | processes frozen (cgroup freezer) |
| exited | process 1 ended, or `docker stop` | writable layer kept until `docker rm` |
| removed | `docker rm` | writable layer gone |

**Ports:** inside the container the app must listen on `0.0.0.0:8080`, not `127.0.0.1`, or the published port reaches nothing (the container's loopback is its own). `-p 8080:8080` maps the host's port 8080 to the container's; `-p 127.0.0.1:8080:8080` publishes only to the host itself. `EXPOSE` publishes nothing; it only documents.

**Exit codes you'll see:**

| Code | Meaning | Usual cause |
|---|---|---|
| 0 | clean exit | the program finished |
| 1 | the app failed | an exception at startup (bad config, port in use) |
| 137 | 128 + 9: killed by SIGKILL | the stop grace period ran out, or the out-of-memory killer (`OOMKilled: true`) |
| 143 | 128 + 15: ended by SIGTERM | a normal `docker stop` the JVM handled |
| 125, 126, 127 | Docker itself failed, command not executable, command not found | a typo in `ENTRYPOINT`, missing file |

**Why exec form matters.** Process 1 in a Linux PID namespace ignores signals it has no handler for, and `/bin/sh -c` neither handles nor forwards SIGTERM. With a shell-form `ENTRYPOINT`, Java never hears the stop request: it keeps taking requests until SIGKILL cuts everything at the deadline. This program plays out one `docker stop` three ways, with four requests in flight (0.5, 2, 4 and 12 s left) and two new ones arriving at 3 s and 9 s:

```java
import java.util.*;                                                             // lists

public class StopSignal {                                                       // what happens during docker stop
    static void stop(String label, boolean javaGetsSigterm, double graceSec) {  // one way of stopping
        double[] inFlight = {0.5, 2, 4, 12};                                    // seconds left on requests already running
        double[][] arrivals = {{3, 1}, {9, 3}};                                 // new requests: arrival time, duration
        int done = 0, cut = 0, rejected = 0;                                    // outcomes
        double lastEnd = 0;                                                     // when the last accepted request finishes
        List<Double> ends = new ArrayList<>();                                  // finish time of every accepted request
        for (double r : inFlight) ends.add(r);                                  // in-flight requests keep running either way
        for (double[] a : arrivals) {                                           // new requests during the grace period
            if (javaGetsSigterm) rejected++;                                    // graceful shutdown: no new work accepted
            else ends.add(a[0] + a[1]);                                         // Java doesn't know: it accepts them
        }                                                                       // end arrivals
        for (double e : ends) {                                                 // did each accepted request finish in time?
            if (e <= graceSec) { done++; lastEnd = Math.max(lastEnd, e); }      // finished before the deadline
            else cut++;                                                         // killed mid-request
        }                                                                       // end ends
        boolean exitsByItself = javaGetsSigterm && cut == 0;                    // all work done, so the JVM exits cleanly
        double exitAt = exitsByItself ? lastEnd : graceSec;                     // otherwise SIGKILL at the deadline
        int code = exitsByItself ? 143 : 137;                                   // 128+15 or 128+9
        System.out.printf("%-26s done %d, rejected %d, cut %d, exit at %4.1f s, code %d%n", // one line per case
            label, done, rejected, cut, exitAt, code);                          // values
    }                                                                           // end stop

    public static void main(String[] args) {                                    // three setups
        stop("exec form, grace 10 s", true, 10);                                // ENTRYPOINT ["java", ...], default timeout
        stop("exec form, grace 30 s", true, 30);                                // plus docker stop --time 30
        stop("shell form, grace 10 s", false, 10);                              // ENTRYPOINT java ... (sh is process 1)
    }                                                                           // end main
}                                                                               // end class
```

```text
exec form, grace 10 s      done 3, rejected 2, cut 1, exit at 10.0 s, code 137
exec form, grace 30 s      done 4, rejected 2, cut 0, exit at 12.0 s, code 143
shell form, grace 10 s     done 4, rejected 0, cut 2, exit at 10.0 s, code 137
```

Read it like this: with exec form, Spring's graceful shutdown stops taking new requests at once (the load balancer sends them elsewhere) and finishes the old ones, but the 12 s request still dies if the grace period is only 10 s. Give the container a grace period longer than your slowest request plus shutdown work (`docker stop --time`, `--stop-timeout`, or in Kubernetes `terminationGracePeriodSeconds`, Day 7). With shell form, the JVM never hears the request, so the stop always takes the full 10 s and always ends in SIGKILL. If you need a script before Java starts, end the script with `exec java ...` so Java replaces the shell as process 1, or run with `docker run --init`, which adds a tiny init process that forwards signals.

## 9. The JVM inside a container: memory and CPU
> **In one line:** the JVM reads the container's cgroup limits (`UseContainerSupport`, on by default), sizes the maximum heap at `MaxRAMPercentage` of the limit (25% by default), and the rest of the limit must hold metaspace, thread stacks, code cache and direct buffers, or the kernel kills the container with exit code 137.
>
> **Picture:** a suitcase with a weight limit: the clothes (heap) are only part of it; the shoes, toiletries and the case itself (non-heap memory) count too.

These are the real defaults of the JDK 21 installed on this box:

```bash
# sandbox: the JVM's container-related defaults, read from this JDK
java -XX:+PrintFlagsFinal -version 2>/dev/null > flags.txt                     # every JVM flag with its value
grep -E ' (UseContainerSupport|MaxRAMPercentage|InitialRAMPercentage|ActiveProcessorCount) ' flags.txt | awk '{print $2, "=", $4}'   # name = value
```

```text
ActiveProcessorCount = -1
InitialRAMPercentage = 1.562500
MaxRAMPercentage = 25.000000
UseContainerSupport = true
```

So in a container with a 1 GiB limit the default maximum heap is only 256 MiB. Most teams set `-XX:MaxRAMPercentage` to 60–75 and check that the non-heap part fits. `ActiveProcessorCount = -1` means "work it out from the cgroup CPU limit", which sizes GC threads and the common fork-join pool. This program tries a few limits and percentages with a 250 MB non-heap budget (metaspace 120, code cache 40, thread stacks 50, direct buffers and other 40):

```java
public class HeapFit {                                                          // does heap + non-heap fit the container limit?
    static void check(int limitMb, double percent) {                            // one container size and heap percentage
        double heap = limitMb * percent / 100;                                  // what -XX:MaxRAMPercentage gives
        double nonHeap = 120 + 40 + 50 + 40;                                    // metaspace + code cache + stacks + other
        double total = heap + nonHeap;                                          // worst-case resident memory
        double headroom = limitMb - total;                                      // what's left under the limit
        String verdict = headroom < 0 ? "OOMKilled (exit 137) under load"       // over the limit: the kernel kills it
            : headroom < limitMb * 0.10 ? "tight: less than 10% headroom"       // fits, barely
            : percent <= 25 ? "fits, but most memory is unused"                 // the default wastes memory
            : "ok";                                                             // sensible
        System.out.printf("limit %4d MB, %2.0f%% -> heap %6.1f, total %6.1f, headroom %6.1f: %s%n", // one line
            limitMb, percent, heap, total, headroom, verdict);                  // values
    }                                                                           // end check

    public static void main(String[] args) {                                    // the cases
        check(512, 25);                                                         // small container, default
        check(512, 75);                                                         // small container, big heap
        check(1024, 25);                                                        // 1 GiB, default
        check(1024, 70);                                                        // 1 GiB, common setting
        check(1024, 80);                                                        // 1 GiB, too greedy
        check(2048, 75);                                                        // 2 GiB, common setting
    }                                                                           // end main
}                                                                               // end class
```

```text
limit  512 MB, 25% -> heap  128.0, total  378.0, headroom  134.0: fits, but most memory is unused
limit  512 MB, 75% -> heap  384.0, total  634.0, headroom -122.0: OOMKilled (exit 137) under load
limit 1024 MB, 25% -> heap  256.0, total  506.0, headroom  518.0: fits, but most memory is unused
limit 1024 MB, 70% -> heap  716.8, total  966.8, headroom   57.2: tight: less than 10% headroom
limit 1024 MB, 80% -> heap  819.2, total 1069.2, headroom  -45.2: OOMKilled (exit 137) under load
limit 2048 MB, 75% -> heap 1536.0, total 1786.0, headroom  262.0: ok
```

The Dockerfile in section 6 uses 70%: with a 1 GiB limit that's tight for this budget, so either give the container about 1.25 GiB or drop to 60–65%. Measure real non-heap use with Native Memory Tracking (`-XX:NativeMemoryTracking=summary`, then `jcmd <pid> VM.native_memory summary`) instead of guessing.

Two different failures look alike from far away: **`java.lang.OutOfMemoryError: Java heap space`** is the JVM's own heap being full (the container keeps running unless the app dies), while **exit code 137 with `OOMKilled: true`** means the whole process went over the container limit and the kernel killed it, no stack trace, no log line. The first says "heap too small or a leak"; the second says "heap plus non-heap too big for the limit".

## 10. Image hygiene: context, tags, users and size
> **In one line:** send a small build context with `.dockerignore`, deploy by version tag or digest rather than `latest`, run as a non-root user, keep one process per container, and log to stdout.
>
> **Picture:** packing a carry-on: leave the junk at home, label the bag clearly, and don't hand the keys to strangers.

A `.dockerignore` for a Maven project:

```gitignore
# .dockerignore: files never sent to the builder
.git/
target/
.idea/
*.iml
*.log
node_modules/
.env
```

This program measures a project folder with and without those rules (simple prefix and suffix patterns), and checks whether a file change would still break the `COPY . .` cache:

```java
import java.util.*;                                                             // maps and lists

public class ContextSize {                                                      // what .dockerignore saves
    static boolean ignored(String path, List<String> rules) {                   // does any rule match this path?
        for (String r : rules) {                                                // each rule
            if (r.endsWith("/") && path.startsWith(r)) return true;             // a folder rule: everything under it
            if (r.startsWith("*") && path.endsWith(r.substring(1))) return true; // a suffix rule like *.log
            if (path.equals(r)) return true;                                    // an exact file
        }                                                                       // end rules
        return false;                                                           // nothing matched: it's sent
    }                                                                           // end ignored

    public static void main(String[] args) {                                    // a typical project folder
        Map<String, Double> files = new LinkedHashMap<>();                      // path -> size in MB
        files.put("pom.xml", 0.01);                                             // build file
        files.put("src/main/java/Order.java", 2.0);                             // all sources, lumped together
        files.put("target/orders.jar", 58.0);                                   // last local build output
        files.put(".git/objects/pack/p.pack", 120.0);                           // repository history
        files.put("app.log", 40.0);                                             // a local log file
        files.put(".idea/workspace.xml", 3.0);                                  // IDE settings
        files.put(".env", 0.01);                                                // local secrets
        List<String> rules = List.of(".git/", "target/", ".idea/", "*.iml", "*.log", "node_modules/", ".env"); // the rules above
        double all = 0, sent = 0;                                               // sizes
        for (var e : files.entrySet()) {                                        // each file
            all += e.getValue();                                                // counts without rules
            if (!ignored(e.getKey(), rules)) sent += e.getValue();              // counts with rules
        }                                                                       // end files
        System.out.printf("context without .dockerignore %.2f MB, with it %.2f MB%n", all, sent); // the saving
        for (String changed : List.of("app.log", "target/orders.jar", "src/main/java/Order.java", ".env")) { // local edits
            boolean breaks = !ignored(changed, rules);                          // only sent files affect COPY . .
            System.out.printf("  %-26s %s%n", changed, breaks ? "breaks the COPY cache" : "ignored, cache kept"); // result
        }                                                                       // end edits
    }                                                                           // end main
}                                                                               // end class
```

```text
context without .dockerignore 223.02 MB, with it 2.01 MB
  app.log                    ignored, cache kept
  target/orders.jar          ignored, cache kept
  src/main/java/Order.java   breaks the COPY cache
  .env                       ignored, cache kept
```

The rest of the checklist:

- **Tags move, digests don't.** `orders:1.4.2` can be overwritten; `orders@sha256:...` always means the same bytes. Tag every build with the version or Git commit and deploy that tag (or the digest); never deploy `latest`.
- **Run as non-root** (`USER app`): if the app is broken into, the attacker isn't root inside the container. Day 5 adds read-only filesystems and dropped capabilities.
- **One process per container, logs to stdout.** Let Docker or Kubernetes collect stdout; don't write log files inside the container (they fill the writable layer and vanish with it).
- **Configuration from outside:** the same image runs in every environment with environment variables or mounted files (Spring reads `SPRING_PROFILES_ACTIVE`, `SPRING_DATASOURCE_URL`); never bake secrets into an image.
- **Smaller is safer and faster:** fewer packages means fewer CVEs to patch and faster pulls; Day 5 covers scanning.

## 11. Common mistakes
> **In one line:** most Docker pain comes from cache-busting step order, fat images, shell-form entrypoints, unset memory settings, secrets in layers and `latest` tags.
>
> **Picture:** packing the fridge on top of the eggs, then wondering why breakfast is ruined.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| `COPY . .` before downloading dependencies | every code change re-downloads all dependencies | copy `pom.xml`, download, then copy `src` |
| Single-stage image with Maven and JDK | huge image, build tools in production | multi-stage: build stage plus JRE runtime |
| Shell-form `ENTRYPOINT java -jar app.jar` | SIGTERM never reaches Java; every stop ends in SIGKILL | exec form `["java","-jar","app.jar"]`, or `exec` in scripts |
| `RUN rm` of a big file in a later step | the image stays just as big | delete in the same `RUN`, or leave it in a build stage |
| Default `MaxRAMPercentage` (25%) | most of the container's memory unused | set 60–75% and check the non-heap budget |
| Heap percentage too high | OOMKilled with exit 137 and no log | leave room for metaspace, stacks, buffers |
| Secrets in `ENV`, `ARG` or a copied file | anyone with the image can read them | inject at run time; BuildKit secret mounts at build time |
| Deploying `latest` | you can't tell or roll back what's running | version or commit tags, or digests |
| Running as root | a break-in gets root inside the container | `USER` with a fixed non-root uid |
| No `.dockerignore` | huge context, `.git` and `.env` sent, cache broken by logs | ignore `.git/`, `target/`, logs, IDE files, `.env` |
| App bound to `127.0.0.1` inside the container | the published port connects to nothing | bind to `0.0.0.0` (Spring's default) |
| Grace period shorter than the slowest request | requests cut at every deploy | grace period longer than shutdown work |

## 12. Every-corner checklist
> **In one line:** twelve questions before you call a Dockerfile done.
>
> **Picture:** the pre-flight checklist a pilot reads aloud even after a thousand flights.

1. Is the base image pinned to a version (and ideally rebuilt regularly for patches)?
2. Is it multi-stage, with only a JRE and the app in the final stage?
3. Are steps ordered from least to most frequently changing (`pom.xml` before `src`)?
4. Does the final stage copy Spring Boot's layers in order (dependencies, loader, snapshots, application)?
5. Is `ENTRYPOINT` in exec form, so Java is process 1 and gets SIGTERM?
6. Is graceful shutdown on, and is the grace period longer than the slowest request?
7. Is `MaxRAMPercentage` set, and does heap plus non-heap fit the memory limit?
8. Does the container run as a non-root user?
9. Is there a `.dockerignore` that excludes `.git/`, `target/`, logs and `.env`?
10. Are there no secrets in any layer, `ENV` or `ARG`?
11. Does the app log to stdout and take all configuration from the environment?
12. Is every image tagged with a version or commit, and deployed by that tag or digest?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **Image vs container?** An image is a read-only stack of layers plus settings; a container is a running process created from an image with its own writable layer on top.
2. **Container vs VM?** A VM runs its own kernel on virtual hardware; a container is a process on the host kernel isolated by namespaces and limited by cgroups, so it's lighter and starts faster.
3. **What is a layer?** A tar of the filesystem changes one build step made, identified by its SHA-256; identical layers are stored and transferred once.
4. **How does the build cache work?** Each step is reused if it and all steps before it are unchanged (including copied files' contents); the first changed step and everything after it re-run.
5. **Why multi-stage builds?** To build with heavy tools in one stage and ship only the output in a slim final stage: smaller, safer, faster to pull.
6. **ENTRYPOINT vs CMD?** `ENTRYPOINT` is the program; `CMD` gives default arguments (or a default command) that `docker run` arguments replace.
7. **Exec form vs shell form?** Exec form runs the program directly as process 1, so it receives signals; shell form wraps it in `/bin/sh -c`, which doesn't pass signals on.
8. **What does exit code 137 mean?** Killed by SIGKILL (128 + 9): either the stop grace period expired or the kernel's OOM killer hit the memory limit.
9. **How does the JVM size its heap in a container?** It reads the cgroup memory limit and uses `MaxRAMPercentage` of it (25% by default) for the maximum heap.
10. **How do you make Spring Boot images rebuild and deploy fast?** Dependencies-first build order, the layered jar extracted into four `COPY` steps so only the small application layer changes, and a shared base image.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **Every CI build takes 4 minutes even for a one-line change.** The Dockerfile copies everything before `mvn package`, so the dependency download never caches. Copy `pom.xml`, run `dependency:go-offline`, then copy `src`; add a `.dockerignore`.
2. **The image is 900 MB.** It's single-stage with Maven, the JDK and `~/.m2`. Use a multi-stage build with a JRE base; check `docker history` for big layers such as a download deleted in a later step.
3. **Containers take exactly 10 seconds to stop and logs show no shutdown messages.** Java never got SIGTERM: shell-form `ENTRYPOINT` or a start script without `exec`. Switch to exec form or `exec java ...`.
4. **Pods restart with exit code 137 and `OOMKilled: true`, but the heap graph looks fine.** Heap plus non-heap exceeds the limit. Lower `MaxRAMPercentage` or raise the limit; measure non-heap with Native Memory Tracking.
5. **The app uses only a quarter of a 4 GiB container and GC runs constantly.** Default `MaxRAMPercentage` of 25% gives a 1 GiB heap. Set it to 70–75%.
6. **A security review finds an AWS key in an old image layer.** It was copied in and deleted later, but the layer keeps it. Rotate the key at once, rebuild without it, delete the old image tags, and use run-time injection or BuildKit secret mounts.
7. **Production runs a different build than you expected.** Someone pushed a new `latest`. Deploy immutable version or commit tags (or digests) and make registries refuse tag overwrites.
8. **`docker run -p 8080:8080` works for the container but curl from the host gets "connection reset".** The app inside listens on `127.0.0.1`. Bind to `0.0.0.0` (check `server.address`).
9. **A few requests fail with 502 at every deploy.** Containers are killed mid-request: the grace period is shorter than the slowest request, or SIGTERM doesn't arrive. Use exec form, Spring graceful shutdown, and a longer grace period (`--stop-timeout`, later `terminationGracePeriodSeconds`).
10. **Building the image sends a 2 GB context and takes ages before the first step.** `.git` and `target` are in the context. Add a `.dockerignore`.
11. **The build fails with "Could not resolve dependencies" for a private Maven repository.** The build stage has no credentials. Pass them with a BuildKit secret mount (`RUN --mount=type=secret,id=m2,target=/root/.m2/settings.xml mvn ...`), not `ARG` or `COPY`.
12. **The image works on your laptop (Apple silicon) but fails on the servers with "exec format error".** It was built for arm64 and the servers are amd64. Build for the right platform (`docker buildx build --platform linux/amd64`) or publish a multi-platform image.
13. **After a base image update, a native library crashes on startup.** The new base switched to Alpine (musl) or dropped a package. Pin the base version, test base updates in CI, and choose a glibc-based image if native libraries need it.
14. **A container's disk keeps growing until the node fills up.** The app writes logs to a file inside the container's writable layer. Log to stdout and let the platform collect logs; use volumes for real data (Day 5).

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `LayerStore`, add a third image that uses a different JRE layer. How much does sharing save now?
2. In `Overlay`, add a step that deletes `/bin/sh` with a whiteout. What does the container see, and does the image get smaller?
3. In `BuildCache`, add a `COPY src/main/resources` step before `COPY src`. Which steps re-run after editing only `application.yml`?
4. In `StopSignal`, find the smallest grace period where exec form ends with code 143.
5. In `HeapFit`, find the largest whole percentage that leaves at least 10% headroom in a 1024 MB container.
6. Write the `.dockerignore` and the three-stage Dockerfile from memory, then compare with sections 6 and 10.
7. Then do the [Day 4 practice set](day-04-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- An image is read-only layers plus settings; a container is a process with a writable layer on top.
- A layer is a tar named by its SHA-256; identical layers are stored and transferred once.
- Top layer wins; a deletion is a whiteout; deleting later never shrinks the image.
- The first changed step and every step after it re-run: copy `pom.xml` and download dependencies before copying `src`.
- Multi-stage: build with Maven and JDK, ship only a JRE and the app; `COPY --from` moves the output.
- Spring Boot layered jar: `dependencies`, `spring-boot-loader`, `snapshot-dependencies`, `application`, copied in that order.
- Exec-form `ENTRYPOINT` so Java is process 1; `docker stop` is SIGTERM, then SIGKILL after 10 s.
- Exit 137 = SIGKILL (timeout or OOM), 143 = SIGTERM handled.
- The JVM reads the cgroup limit; the default heap is 25% of it; set `MaxRAMPercentage` and leave room for non-heap.
- `.dockerignore`, version tags or digests, non-root user, logs to stdout, config from the environment.

---

**Next:** [Day 4 practice set](day-04-practice-problems.md), then [Day 5: Docker Compose, volumes, networking and image security](day-05-docker-compose-and-security.md).
