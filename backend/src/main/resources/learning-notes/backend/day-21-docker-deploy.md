# Backend Day 21: Docker and deployment (images and layers, layered jars, Dockerfiles for Spring Boot, buildpacks, PID 1 and signals, graceful shutdown, JVM memory and CPU in containers, configuration and secrets, liveness, readiness and startup probes, rolling updates, safe database migrations)

**Goal:**
- Package a Spring Boot app as a small, fast-to-rebuild, secure container image, and know what every Dockerfile line costs.
- Understand what happens to the JVM inside a container: signals, memory limits, CPU limits, exit codes.
- Deploy with zero downtime: probes that mean the right thing, graceful shutdown, a preStop delay, rolling updates and database changes that old and new versions can both live with.
- Diagnose the classic deployment failures: restart loops, `OOMKilled`, 502s during every deploy, "works locally, fails in the container".

**How this was verified, honestly:**
- **Docker, Kubernetes, Spring Boot, Maven and Gradle are not installed on this machine, and nothing was downloaded.** Dockerfiles, YAML and Spring snippets are shown for reference only (Spring Java snippets start with `// not run`).
- The rules come from the Spring Boot 4.2 reference ("Efficient Container Images", "Dockerfiles", "Cloud Native Buildpacks", "Graceful Shutdown", "Kubernetes Probes", "Deploying to the Cloud: Kubernetes", "Externalized Configuration"), read on 4 Dec 2026.
- What *was* run with JDK 21: real child JVMs that receive SIGTERM and SIGKILL (shutdown hooks and exit codes), a real HTTP server shut down immediately and gracefully with requests in flight, real JVMs started with different memory and CPU limits to read the heap size and garbage collector the JVM picks, an image layer cache, the environment-variable naming rule, a kubelet probe timeline, a rolling update with and without a preStop delay, a termination budget, and the "deleted secret still in the image" problem. Every program's real output is pasted under it.

---

## 1. Simple explanation
> **In one line:** a container image is a sealed, layered box holding your app, a Java runtime and a tiny operating system; deployment is starting new boxes, checking they're healthy, moving traffic to them and stopping the old ones politely.
>
> **Picture:** moving house with numbered, sealed boxes: anyone can carry them to any house, and if you only changed the books, you only repack the "books" box.

Before containers, "deploy" meant copying a jar to a server that hopefully had the right Java version, the right files and the right settings. A **container image** packs everything the app needs (the OS libraries, the JRE, your jar), so it runs the same on a laptop, in CI and in production. A **container** is a running image: an ordinary Linux process with its own view of files, network and limits on memory and CPU.

Deploying a Spring Boot service usually means:
1. **Build** the jar, then the image (a Dockerfile or buildpacks), tag it with the git commit, and push it to a registry.
2. **Run** it on a platform (Kubernetes, ECS, Cloud Run…) with configuration and secrets supplied from outside.
3. **Check health:** the platform asks "are you alive?" (liveness) and "can you take traffic?" (readiness).
4. **Roll out:** start new copies, wait until they're ready, move traffic, then stop old copies with SIGTERM and give them time to finish requests (graceful shutdown).

Every step has a classic failure, and most of this note is about those.

## 2. Key definitions
> **In one line:** the words you need to read a Dockerfile, a Kubernetes manifest and a deployment incident report.
>
> **Picture:** the removal company's glossary: box, label, manifest, van, checklist.

| Term | Meaning in plain words |
|---|---|
| Image | A read-only, layered file system plus metadata (entrypoint, env, user); identified by a digest (`sha256:…`) and tagged (`orders:4f2a9c1`). |
| Layer | One step's file changes, stored as a tar; layers stack, and unchanged layers are reused from cache. |
| Container | A running image: a process with isolated files and network and limits (cgroups) on memory and CPU. |
| Registry | Where images are pushed and pulled (Docker Hub, ECR, GHCR, Artifactory). |
| Dockerfile | The recipe: `FROM`, `COPY`, `RUN`, `ENTRYPOINT`… each instruction adds a layer or metadata. |
| Multi-stage build | A Dockerfile with a build stage and a slim runtime stage; only the runtime stage ships. |
| Layered jar | A Boot jar with `layers.idx`, so dependencies, loader, snapshots and your code go into separate image layers. |
| Buildpacks | Tools that build an image without a Dockerfile (`./mvnw spring-boot:build-image`, `./gradlew bootBuildImage`). |
| PID 1 | The container's first process; it receives the stop signal and must pass it on (use the exec form of `ENTRYPOINT`). |
| SIGTERM / SIGKILL | "Please stop" (catchable: shutdown hooks run) / "stop now" (not catchable). Exit codes 143 and 137. |
| Graceful shutdown | Stop taking new requests, let in-flight ones finish within a timeout, then exit. On by default in Boot. |
| Liveness probe | "Is the process stuck?" Failing it makes the platform **restart** the container. |
| Readiness probe | "Can it take traffic now?" Failing it **removes** the pod from the load balancer, without restarting it. |
| Startup probe | "Has it finished starting?" Liveness and readiness checks wait until it passes. |
| Rolling update | Replace pods a few at a time (`maxSurge`, `maxUnavailable`), gated by readiness. |
| preStop hook | Runs before SIGTERM; a short sleep gives load balancers time to stop sending traffic. |
| Grace period | `terminationGracePeriodSeconds` (30 s by default): the time from the start of termination to SIGKILL. |
| `OOMKilled` | The kernel killed the container for exceeding its memory limit (exit 137), with no Java `OutOfMemoryError`. |
| Expand/contract | Database change in two releases: add the new structure compatibly, then remove the old one once no version uses it. |

## 3. Packaging and deploying a Spring Boot 4 app (shown, not run)
> **In one line:** a multi-stage Dockerfile that extracts the layered jar, runs as a non-root user and uses the exec form, plus production settings and a Kubernetes Deployment with resources, probes, a preStop sleep and a rolling update strategy.
>
> **Picture:** the packing list, the box labels and the instructions for the van driver.

**The Dockerfile** (the shape from Boot's reference, plus a non-root user):
```dockerfile
# ---- stage 1: split the layered jar ----
FROM bellsoft/liberica-openjre-debian:25-cds AS builder
WORKDIR /builder
ARG JAR_FILE=target/*.jar
COPY ${JAR_FILE} application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# ---- stage 2: the image that ships ----
FROM bellsoft/liberica-openjre-debian:25-cds
RUN useradd --system --uid 10001 app          # never run as root
WORKDIR /application
# least likely to change first: these layers come from cache on most builds
COPY --from=builder /builder/extracted/dependencies/ ./
COPY --from=builder /builder/extracted/spring-boot-loader/ ./
COPY --from=builder /builder/extracted/snapshot-dependencies/ ./
COPY --from=builder /builder/extracted/application/ ./
USER 10001
EXPOSE 8080
# exec form: java is PID 1 and receives SIGTERM directly
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "application.jar"]
```
```text
# .dockerignore: keep the build context small and secrets out of it
.git
target/*
!target/*.jar
*.env
.idea
```

**Or no Dockerfile at all** (Cloud Native Buildpacks; the Paketo Spring Boot buildpack also uses `layers.idx`):
```text
./mvnw spring-boot:build-image -Dspring-boot.build-image.imageName=registry.example.com/orders:4f2a9c1
./gradlew bootBuildImage --imageName=registry.example.com/orders:4f2a9c1
```

**Production settings in `application.yaml`:**
```yaml
server:
  shutdown: graceful                       # the default; "immediate" turns it off
spring:
  lifecycle:
    timeout-per-shutdown-phase: 20s        # in-flight requests get up to 20 s (default 30 s)
  config:
    import: "optional:configtree:/etc/secrets/"   # each mounted file becomes a property
management:
  endpoint:
    health:
      probes:
        enabled: true                      # on automatically when Boot detects Kubernetes
        add-additional-paths: true         # also /livez and /readyz on the main port
      group:
        readiness:
          include: "readinessState,db"     # take traffic only when the database is reachable
```

**The Kubernetes Deployment:**
```yaml
apiVersion: apps/v1
kind: Deployment
metadata: { name: orders }
spec:
  replicas: 4
  strategy:
    type: RollingUpdate
    rollingUpdate: { maxSurge: 1, maxUnavailable: 0 }   # add one new pod at a time, never drop below 4 ready
  selector: { matchLabels: { app: orders } }
  template:
    metadata: { labels: { app: orders } }
    spec:
      terminationGracePeriodSeconds: 45     # > preStop (10) + shutdown phase (20) + margin
      containers:
      - name: orders
        image: registry.example.com/orders:4f2a9c1      # immutable tag = git commit, never "latest"
        ports: [{ containerPort: 8080 }]
        env:
        - { name: SPRING_PROFILES_ACTIVE, value: prod }
        - name: SPRING_DATASOURCE_PASSWORD
          valueFrom: { secretKeyRef: { name: orders-db, key: password } }
        resources:
          requests: { cpu: "500m", memory: "768Mi" }
          limits:   { memory: "768Mi" }                 # heap = 75% of this via MaxRAMPercentage
        startupProbe:
          httpGet: { path: /livez, port: 8080 }
          periodSeconds: 5
          failureThreshold: 24                          # up to 120 s to start
        livenessProbe:
          httpGet: { path: /livez, port: 8080 }
          periodSeconds: 10
          failureThreshold: 3
        readinessProbe:
          httpGet: { path: /readyz, port: 8080 }
          periodSeconds: 5
          failureThreshold: 2
        lifecycle:
          preStop:
            sleep: { seconds: 10 }                      # Kubernetes 1.32+; older: exec ["sh","-c","sleep 10"]
```

**A readiness check that reports a dependency** (liveness must never depend on external systems):
```java
// not run: refuse traffic while a dependency is unreachable
import org.springframework.boot.health.contributor.Health;                    // Boot 4 health API
import org.springframework.boot.health.contributor.HealthIndicator;           // contributor interface
import org.springframework.stereotype.Component;                              // bean

@Component("pricing")                                                         // name used in health groups
class PricingHealth implements HealthIndicator {                              // add "pricing" to the readiness group only
    private final PricingClient client;                                       // HTTP service interface
    PricingHealth(PricingClient client) { this.client = client; }             // injection
    @Override public Health health() {                                        // called by /actuator/health/readiness
        return client.ping() ? Health.up().build() : Health.down().withDetail("pricing", "unreachable").build(); // up or down
    }                                                                         // end health
}                                                                             // end class
```

The rest of the note opens up each of these pieces.

## 4. How it works inside: image layers and the build cache
> **In one line:** each Dockerfile step's cache key depends on the previous layer and the step's inputs, so the first changed step and every step after it are rebuilt; the registry stores layers by content, so only layers with new bytes are pushed; put what changes least first.
>
> **Picture:** a stack of transparent sheets: change a drawing on sheet 2 and every sheet above it has to be redrawn, but the sheets below stay as they are.

How the cache decides:
- Each instruction's cache key is roughly **(parent layer, the instruction text, the checksum of the files it copies)**.
- If the key was seen before, the old layer is reused. If not, the step runs, and since the parent changed, **every later step misses too**.
- Registries and nodes store layers by **content digest**, so a push or pull only transfers **layers whose bytes they don't already have**. A rebuilt step whose output is byte-for-byte identical (same files, same timestamps) produces the same digest and isn't pushed again. `RUN` steps (downloads, compiles) rarely produce identical bytes.

The program models three Dockerfiles over three releases: the first build, a release that changes only our code, and a release that also bumps a library. It counts rebuilt steps (build time) and megabytes to push (layers with new content). It assumes `COPY` of identical files gives identical layers.

```java
import java.util.*;                                                             // collections

public class LayerCache {                                                       // Docker's build cache, simplified
    record Step(String instr, String input, int mb) {}                          // instruction, what it reads, layer size

    static Set<String> cache = new HashSet<>();                                 // build-cache keys (chained on the parent)
    static Set<String> registry = new HashSet<>();                              // layer digests the registry already has (content only)

    static String build(String label, List<Step> steps) {                       // build once, report the cost
        String parent = "base";                                                 // the FROM image
        int rebuilt = 0, pushMb = 0;                                            // cost of this build
        for (Step s : steps) {                                                  // each instruction in order
            String key = parent + " > " + s.instr() + " @ " + s.input();        // parent + instruction + input checksum
            if (cache.add(key)) rebuilt++;                                      // new key: the step runs again
            if (registry.add(s.instr() + " @ " + s.input())) pushMb += s.mb();  // new content: the layer must be pushed
            parent = key;                                                       // the next step builds on this one
        }                                                                       // end steps
        return String.format("%-28s rebuilt %d of %d layers, push %3d MB", label, rebuilt, steps.size(), pushMb); // summary
    }                                                                           // end build

    static List<Step> fat(String deps, String app) {                            // COPY the whole fat jar
        return List.of(new Step("COPY app.jar", deps + app, 80));               // one 80 MB layer: libraries + our code
    }                                                                           // end fat

    static List<Step> layered(String deps, String app) {                        // Boot's four layers
        return List.of(new Step("COPY dependencies", deps, 75),                 // libraries: change rarely
                       new Step("COPY spring-boot-loader", "loader-4.2", 1),    // loader: changes with Boot upgrades
                       new Step("COPY snapshot-dependencies", "none", 0),       // in-house SNAPSHOT libraries
                       new Step("COPY application", app, 4));                   // our classes and resources: every release
    }                                                                           // end layered

    static List<Step> wrongOrder(String deps, String app) {                     // the same layers, app first
        return List.of(new Step("COPY application", app, 4),                    // changes every release...
                       new Step("COPY dependencies", deps, 75),                 // ...so this misses every time
                       new Step("COPY spring-boot-loader", "loader-4.2", 1),    // and so does this
                       new Step("COPY snapshot-dependencies", "none", 0));      // and this
    }                                                                           // end wrongOrder

    public static void main(String[] args) {                                    // entry point
        String[][] releases = {{"libs-v1", "code-v1"}, {"libs-v1", "code-v2"}, {"libs-v2", "code-v3"}}; // (dependencies, our code)
        String[] what = {"first build", "code change only", "library bump + code"}; // labels
        for (String kind : new String[]{"fat jar", "layered jar", "layered, wrong order"}) { // three Dockerfiles
            cache.clear(); registry.clear();                                    // a fresh builder and registry for each style
            System.out.println(kind + ":");                                     // heading
            for (int r = 0; r < 3; r++) {                                       // three releases
                String deps = releases[r][0], app = releases[r][1];             // inputs of this release
                List<Step> steps = kind.equals("fat jar") ? fat(deps, app)      // pick the Dockerfile
                        : kind.equals("layered jar") ? layered(deps, app) : wrongOrder(deps, app); // the others
                System.out.println("  " + build(what[r], steps));               // cost of this release
            }                                                                   // end releases
        }                                                                       // end kinds
    }                                                                           // end main
}                                                                               // end class
```
```text
fat jar:
  first build                  rebuilt 1 of 1 layers, push  80 MB
  code change only             rebuilt 1 of 1 layers, push  80 MB
  library bump + code          rebuilt 1 of 1 layers, push  80 MB
layered jar:
  first build                  rebuilt 4 of 4 layers, push  80 MB
  code change only             rebuilt 1 of 4 layers, push   4 MB
  library bump + code          rebuilt 4 of 4 layers, push  79 MB
layered, wrong order:
  first build                  rebuilt 4 of 4 layers, push  80 MB
  code change only             rebuilt 4 of 4 layers, push   4 MB
  library bump + code          rebuilt 4 of 4 layers, push  79 MB
```

**Dry run: the layered jar, release 2 (code change only)**

| Step | Key = parent + instruction + input | Seen before? | Push |
|---|---|---|---|
| COPY dependencies | base > deps @ libs-v1 | yes | 0 |
| COPY spring-boot-loader | (same parent) > loader @ loader-4.2 | yes | 0 |
| COPY snapshot-dependencies | (same parent) > snapshots @ none | yes | 0 |
| COPY application | (same parent) > app @ code-v2 | **no** | 4 MB |

What it means:
- A fat jar is one layer, so **every release re-pushes and re-pulls 80 MB** onto every node. The layered jar ships **4 MB** for a normal release.
- **Order matters as much as layering.** With the application layer first, its change invalidates the cache for everything above it, so every step runs again on every build. Here the copies are byte-identical, so the registry still only receives 4 MB, but the build does all the work again.
- The cost is real when the invalidated steps are **`RUN` steps**, as when building **inside** Docker: `COPY . .` followed by `RUN mvn package` re-downloads every dependency on each source change and produces new bytes every time. Copy `pom.xml` and download dependencies first, *then* `COPY src` and compile.
- A library bump changes the 75 MB dependencies layer, so that release ships 79 MB either way. Boot puts `-SNAPSHOT` dependencies in their own layer, so in-house libraries under active development don't invalidate the big dependencies layer.

## 5. Writing a good Dockerfile (and the secret that never left)
> **In one line:** multi-stage builds, a slim JRE base pinned to a version, layered copies in the right order, a non-root user, the exec-form entrypoint, a `.dockerignore`, and never a secret in any layer, because deleting it later doesn't remove it.
>
> **Picture:** a removal box with a list of every item ever put in it: taking an item out adds a line "removed", but the original line stays readable.

| Rule | Why |
|---|---|
| Multi-stage: build in one stage, ship a slim runtime stage | compilers, Maven caches and source code don't ship; smaller attack surface |
| JRE, not JDK, as the runtime base; pin the version (`…:25-cds`, or by digest) | smaller image; reproducible builds; no surprise upgrades |
| Layered copies, least-changing first | fast builds, small pushes and pulls (section 4) |
| `USER` a non-root uid | a container breakout or file-write bug doesn't get root |
| Exec form `ENTRYPOINT ["java", …]` | java is PID 1 and receives SIGTERM (section 6) |
| `.dockerignore` | `.git`, local `.env` files and IDE folders stay out of the build context |
| Tag images with the git commit, deploy by tag or digest | the same artefact moves from test to production; easy rollback |
| One process per container | the platform restarts, scales and logs each one properly |
| Logs to stdout/stderr | the platform collects them; no log files filling the container's disk |
| No secrets in the image | anyone who can pull the image can read every layer |

**Why "delete it in a later step" doesn't work:** a layer is a set of file changes. Deleting a file in a later layer adds a *whiteout* marker that hides it in the final view, but the earlier layer, with the file inside, is still part of the image. `docker save` or `docker history` plus a layer extract shows it. The program models this, and the fix (use the secret only in a build stage that doesn't ship, or better, a BuildKit secret mount that never becomes a layer).

```java
import java.util.*;                                                             // collections

public class SecretInLayer {                                                    // layers are additive: a delete only hides
    static Map<String, String> view(List<Map<String, String>> layers) {         // what `ls` shows in the running container
        Map<String, String> fs = new TreeMap<>();                               // merged file system
        for (Map<String, String> layer : layers)                                // bottom to top
            layer.forEach((path, content) -> { if (content == null) fs.remove(path); else fs.put(path, content); }); // null = whiteout
        return fs;                                                              // final view
    }                                                                           // end view

    static void show(String title, List<Map<String, String>> layers) {          // print both views
        System.out.println(title);                                              // heading
        System.out.println("  container sees: " + view(layers).keySet());       // looks clean?
        for (int i = 0; i < layers.size(); i++)                                 // every layer is shipped
            for (var e : layers.get(i).entrySet())                              // its files
                if (e.getValue() != null && e.getKey().contains("npmrc"))       // the token file
                    System.out.println("  but layer " + i + " still contains " + e.getKey() + " = " + e.getValue()); // leaked
    }                                                                           // end show

    public static void main(String[] args) {                                    // entry point
        Map<String, String> l0 = Map.of("/usr/lib/jvm/java", "JRE");             // FROM: the base image
        Map<String, String> l1 = Map.of("/root/.npmrc", "token=ghp_SECRET123"); // COPY .npmrc (to download private packages)
        Map<String, String> l2 = Map.of("/app/app.jar", "jar");                 // RUN build -> app.jar
        Map<String, String> l3 = new HashMap<>(); l3.put("/root/.npmrc", null); // RUN rm /root/.npmrc (a whiteout)
        show("single stage, secret deleted in a later step:", List.of(l0, l1, l2, l3)); // leaks
        Map<String, String> runtimeApp = Map.of("/app/app.jar", "jar");         // COPY --from=builder /app/app.jar
        show("multi-stage, secret only in the builder stage:", List.of(l0, runtimeApp)); // the shipped image never had it
    }                                                                           // end main
}                                                                               // end class
```
```text
single stage, secret deleted in a later step:
  container sees: [/app/app.jar, /usr/lib/jvm/java]
  but layer 1 still contains /root/.npmrc = token=ghp_SECRET123
multi-stage, secret only in the builder stage:
  container sees: [/app/app.jar, /usr/lib/jvm/java]
```

If a secret has ever been pushed in an image layer, treat it as **leaked**: rotate it, then rebuild. Supply secrets at **run time** instead (environment variables from a secret store, or files mounted from a Kubernetes Secret and read with `configtree:`), and use BuildKit's `RUN --mount=type=secret` for build-time credentials.

## 6. PID 1, signals and exit codes
> **In one line:** the platform stops a container by sending SIGTERM to its PID 1 and, after the grace period, SIGKILL; Java runs its shutdown hooks (and Spring closes the context gracefully) only on SIGTERM, and only if java *is* PID 1 or the signal is passed on to it.
>
> **Picture:** a polite knock (SIGTERM) and, if nobody answers in time, the door broken down (SIGKILL); if the doorman (a shell) doesn't pass on the knock, the people inside never hear it.

- **Exec form** `ENTRYPOINT ["java", "-jar", "app.jar"]` makes java PID 1, so it receives the signal itself.
- **Shell form** `ENTRYPOINT java -jar app.jar` runs `/bin/sh -c "java …"`, and **sh is PID 1**. Most shells don't forward SIGTERM to their child, and the kernel ignores signals that PID 1 hasn't installed a handler for. So nothing happens until SIGKILL arrives 30 s later: no graceful shutdown, slow deploys, dropped requests. If you need a wrapper script, end it with `exec java …`, or use a tiny init (`docker run --init`, tini).
- **Exit codes**: 128 + signal number. **143** = SIGTERM (a normal stop), **137** = SIGKILL (grace period exceeded, or the kernel's OOM killer).

The program starts real child JVMs and stops them three ways: SIGTERM to java, SIGKILL to java, and SIGTERM to a shell wrapping java.

```java
import java.nio.file.*;                                                         // temp files
import java.util.*;                                                             // List
import java.util.concurrent.TimeUnit;                                           // waiting

public class Signals {                                                          // what each stop signal does to a JVM
    static final String CHILD = String.join("\n",                             // source of a tiny child app
        "public class Child {",                                                 // the class
        "  public static void main(String[] a) throws Exception {",             // its main
        "    Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println(\"  child: shutdown hook ran (Spring would close the context here)\")));", // like Spring's hook
        "    System.out.println(\"ready\"); System.out.flush();",               // tell the parent it started
        "    Thread.sleep(60_000);",                                            // then just run
        "  }",                                                                  // end main
        "}");                                                                   // end class

    static Path log;                                                            // where the child writes its output

    static Process start(List<String> cmd) throws Exception {                   // start and wait until it's ready
        log = Files.createTempFile("child", ".log");                            // fresh output file
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start(); // output to the file
        while (!Files.readString(log).contains("ready")) Thread.sleep(20);      // wait for the app to start
        return p;                                                               // running
    }                                                                           // end start

    static void rest(Process p) throws Exception {                              // print what the child said after the signal
        p.waitFor(10, TimeUnit.SECONDS);                                        // let it exit
        Files.readString(log).lines().filter(l -> !l.equals("ready")).forEach(System.out::println); // its output
        System.out.println("  exit code: " + p.exitValue());                    // 128 + signal
        Files.deleteIfExists(log);                                              // tidy
    }                                                                           // end rest

    public static void main(String[] args) throws Exception {                   // entry point
        Path dir = Files.createTempDirectory("sig");                            // scratch folder
        Path src = dir.resolve("Child.java"); Files.writeString(src, CHILD);    // child source
        String java = ProcessHandle.current().info().command().orElse("java");  // the same java binary
        try {                                                                   // always clean up
            System.out.println("1) SIGTERM to java (exec form, docker stop / pod deletion):"); // case 1
            Process p1 = start(List.of(java, src.toString())); p1.destroy();    // destroy() sends SIGTERM on Linux
            rest(p1);                                                           // hook runs, exit 143

            System.out.println("2) SIGKILL to java (grace period over, or OOM killer):"); // case 2
            Process p2 = start(List.of(java, src.toString())); p2.destroyForcibly(); // SIGKILL
            rest(p2);                                                           // no hook, exit 137

            System.out.println("3) SIGTERM to a shell that started java (shell-form ENTRYPOINT):"); // case 3
            Process p3 = start(List.of("sh", "-c", java + " " + src + "; echo after")); // sh stays the parent of java
            ProcessHandle javaChild = p3.toHandle().descendants().findFirst().orElseThrow(); // the java process under sh
            p3.destroy(); p3.waitFor(10, TimeUnit.SECONDS);                     // SIGTERM goes to sh only
            Thread.sleep(500);                                                  // give java a moment, in case it was told
            System.out.println("  shell exited: " + !p3.isAlive() + ", java still running and never told: " + javaChild.isAlive()); // orphaned
            javaChild.destroyForcibly();                                        // clean up that exact process
            javaChild.onExit().get(10, TimeUnit.SECONDS);                       // wait until it's gone
            Files.deleteIfExists(log);                                          // tidy
        } finally {                                                             // remove temp files
            Files.deleteIfExists(src); Files.deleteIfExists(dir);               // tidy
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```
```text
1) SIGTERM to java (exec form, docker stop / pod deletion):
  child: shutdown hook ran (Spring would close the context here)
  exit code: 143
2) SIGKILL to java (grace period over, or OOM killer):
  exit code: 137
3) SIGTERM to a shell that started java (shell-form ENTRYPOINT):
  shell exited: true, java still running and never told: true
```

In a container, case 3 is worse than shown: sh is PID 1 there, so it doesn't even exit on SIGTERM. The pod hangs until the grace period ends and SIGKILL takes everything down.

## 7. Graceful shutdown: finishing what's in flight
> **In one line:** on SIGTERM, Boot stops accepting new connections, lets running requests finish for up to `spring.lifecycle.timeout-per-shutdown-phase` (30 s by default), then closes the context; with an immediate shutdown, in-flight requests are cut off.
>
> **Picture:** a shop at closing time: lock the door to new customers, serve the ones already at the till, then turn off the lights.

The Boot reference (checked): graceful shutdown is **enabled by default** for Tomcat, Jetty and Reactor Netty. It runs in the earliest phase of stopping `SmartLifecycle` beans, the servers stop accepting new requests at the network layer, and `server.shutdown=immediate` turns it off.

The program uses the JDK's HTTP server, whose `stop(delay)` does the same thing: close the listening socket, then wait up to `delay` seconds for running handlers before closing connections. Three requests that take 800 ms each are in flight when the shutdown starts, and a fourth request arrives during the grace period.

```java
import com.sun.net.httpserver.HttpServer;                                       // JDK HTTP server
import java.net.InetSocketAddress;                                              // address
import java.net.URI;                                                            // request target
import java.net.http.*;                                                         // HttpClient
import java.util.*;                                                             // collections
import java.util.concurrent.*;                                                  // executors, futures, latch

public class GracefulShutdown {                                                 // immediate vs graceful stop
    static void run(String title, int graceSeconds) throws Exception {          // one experiment
        ExecutorService pool = Executors.newCachedThreadPool();                 // handler threads
        CountDownLatch started = new CountDownLatch(3);                         // all three requests are being handled
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // free localhost port
        server.createContext("/order", ex -> {                                  // a slow endpoint
            started.countDown();                                                // this request is in flight
            try { Thread.sleep(800); byte[] b = "saved".getBytes(); ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); } // work, then answer
            catch (Exception e) { /* connection already closed */ }             // immediate stop cut us off
            finally { ex.close(); }                                             // end the exchange
        });                                                                     // end handler
        server.setExecutor(pool); server.start();                               // serve
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/order"); // where to call
        HttpClient http = HttpClient.newHttpClient();                           // client
        List<CompletableFuture<String>> inFlight = new ArrayList<>();           // three requests
        for (int i = 0; i < 3; i++)                                             // send them
            inFlight.add(http.sendAsync(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString()) // async call
                    .thenApply(r -> r.statusCode() + " " + r.body()).exceptionally(e -> "failed (connection closed)")); // outcome
        started.await();                                                        // all three are inside the handler
        Thread stopper = new Thread(() -> server.stop(graceSeconds));           // SIGTERM arrives: stop the server
        stopper.start(); Thread.sleep(100);                                     // shutdown has begun
        String late;                                                            // a request arriving during shutdown
        try { late = http.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString()).statusCode() + ""; } // try it
        catch (Exception e) { late = "refused (" + e.getClass().getSimpleName() + ")"; } // the listener is closed
        List<String> results = new ArrayList<>();                               // collect
        for (var f : inFlight) results.add(f.get(5, TimeUnit.SECONDS));         // in-flight outcomes
        stopper.join(); pool.shutdownNow();                                     // done
        System.out.println(title);                                              // heading
        System.out.println("  in-flight requests: " + results);                 // finished or cut off
        System.out.println("  new request during shutdown: " + late);           // never accepted
    }                                                                           // end run

    public static void main(String[] args) throws Exception {                   // entry point
        run("immediate shutdown (server.shutdown=immediate):", 0);              // cut off
        run("graceful shutdown with a 3 s grace period:", 3);                   // finished
    }                                                                           // end main
}                                                                               // end class
```
```text
immediate shutdown (server.shutdown=immediate):
  in-flight requests: [failed (connection closed), failed (connection closed), failed (connection closed)]
  new request during shutdown: refused (ConnectException)
graceful shutdown with a 3 s grace period:
  in-flight requests: [200 saved, 200 saved, 200 saved]
  new request during shutdown: refused (ConnectException)
```

**Dry run: graceful shutdown**

| Time (ms) | Event | In flight | New requests |
|---|---|---|---|
| 0 | three requests enter the handler | 3 | accepted |
| ~0 | SIGTERM: stop listening | 3 | refused at the network layer |
| ~100 | a fourth request arrives | 3 | refused |
| ~800 | the three handlers answer 200 | 0 | refused |
| ~800 | nothing left: close connections, close the context | 0 | — |

Things to get right:
- **The grace period must fit inside the platform's.** Kubernetes sends SIGKILL `terminationGracePeriodSeconds` (30 s by default) after termination starts, counting the preStop hook. With a 10 s preStop sleep and a 20 s shutdown phase, raise the pod's grace period to about 45 s (section 13).
- **Long requests and background work**: uploads, report generation, `@Async` tasks and Kafka listeners need their own stopping logic. Boot waits for its task executors only if `spring.task.execution.shutdown.await-termination` is set (Day 19), and Kafka containers stop in their lifecycle phase.
- **Graceful shutdown doesn't stop the load balancer from sending traffic.** That's the job of readiness and the preStop delay (section 12).
- IDE "stop" buttons often kill the process outright, so test shutdown with a real SIGTERM (`kill <pid>` or `docker stop`).

## 8. The JVM inside a container: memory and CPU
> **In one line:** the JVM reads the container's memory and CPU limits; by default the heap is only 25% of the memory limit and with fewer than 2 CPUs it picks the Serial collector, while the container is killed (exit 137, `OOMKilled`) if heap plus everything else outgrows the limit.
>
> **Picture:** a suitcase with a weight limit: the clothes (heap) are only part of it; shoes, toiletries and the case itself (metaspace, thread stacks, buffers) count too.

Facts, measured on this machine's JDK 21 (the program below):
- `UseContainerSupport` is on by default: the JVM sizes itself from the container's cgroup limits, not the host's.
- **`MaxRAMPercentage` defaults to 25**: a 1 GiB container gets a 256 MB heap unless you raise it. 60–75% is common for services.
- **CPU count changes the defaults**: with 1 CPU the JVM picks the **Serial** collector (one GC thread, stop-the-world pauses); with 2 or more CPUs (and about 1.8 GB of memory) it picks **G1**. Thread pools sized from `availableProcessors()` (ForkJoin, Netty, some clients) shrink too.

The program starts real JVMs with `-XX:MaxRAM` (which stands in for a container memory limit here) and `-XX:ActiveProcessorCount` (which stands in for a CPU limit), and reads back the heap size and collector the JVM chose.

```java
import java.util.*;                                                             // List

public class JvmInContainer {                                                   // what the JVM decides for a given limit
    static String probe(String... flags) throws Exception {                     // start a JVM, read its final flags
        String java = ProcessHandle.current().info().command().orElse("java");  // same java binary
        List<String> cmd = new ArrayList<>(List.of(java));                      // command line
        cmd.addAll(List.of(flags)); cmd.addAll(List.of("-XX:+PrintFlagsFinal", "-version")); // print every flag, then exit
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();  // run it
        long heap = 0; String gc = "?";                                         // what we look for
        for (String line : new String(p.getInputStream().readAllBytes()).split("\n")) { // each flag line
            String[] f = line.trim().split("\\s+");                             // type name = value ...
            if (f.length < 4) continue;                                         // not a flag line
            if (f[1].equals("MaxHeapSize")) heap = Long.parseLong(f[3]) / (1024 * 1024); // bytes -> MB
            if (f[1].equals("UseSerialGC") && f[3].equals("true")) gc = "Serial"; // chosen collector
            if (f[1].equals("UseG1GC") && f[3].equals("true")) gc = "G1";       // chosen collector
        }                                                                       // end lines
        p.waitFor();                                                            // finished
        return String.format("max heap %5d MB, GC %s", heap, gc);               // summary
    }                                                                           // end probe

    public static void main(String[] args) throws Exception {                   // entry point
        for (String mem : new String[]{"512m", "1g", "2g"})                     // three memory limits
            System.out.println("limit " + String.format("%-5s", mem + ",") + " 2 CPUs, defaults:            " + probe("-XX:MaxRAM=" + mem, "-XX:ActiveProcessorCount=2")); // 25%
        System.out.println("limit 1g,   2 CPUs, MaxRAMPercentage=75: " + probe("-XX:MaxRAM=1g", "-XX:ActiveProcessorCount=2", "-XX:MaxRAMPercentage=75")); // raised
        System.out.println("limit 1g,   1 CPU,  defaults:            " + probe("-XX:MaxRAM=1g", "-XX:ActiveProcessorCount=1")); // Serial GC
    }                                                                           // end main
}                                                                               // end class
```
```text
limit 512m, 2 CPUs, defaults:            max heap   128 MB, GC G1
limit 1g,   2 CPUs, defaults:            max heap   256 MB, GC G1
limit 2g,   2 CPUs, defaults:            max heap   512 MB, GC G1
limit 1g,   2 CPUs, MaxRAMPercentage=75: max heap   768 MB, GC G1
limit 1g,   1 CPU,  defaults:            max heap   256 MB, GC Serial
```

A caveat about the 512m row: `-XX:MaxRAM` only changes the heap calculation. In a real container the JVM also uses the limit to decide whether it's a "server-class machine" (at least 2 CPUs and about 1.8 GB of memory), so a 512 MiB container picks **Serial** even with 2 CPUs. Set the collector explicitly (`-XX:+UseG1GC`) if you depend on it.

**Where the rest of the memory goes.** The container limit covers the whole process, not just the heap:

| Part | Typical size for a Boot service | Notes |
|---|---|---|
| Heap | `MaxRAMPercentage` × limit | your objects |
| Metaspace | 80–200 MB | class metadata: Spring apps load many classes |
| Thread stacks | up to 1 MB each (`-Xss`) × threads | 200 Tomcat threads plus pools; mostly not touched |
| Code cache | 20–60 MB used (240 MB reserved) | JIT-compiled code |
| Direct buffers, Netty, NIO | 0 to hundreds of MB | grows with I/O; cap with `-XX:MaxDirectMemorySize` |
| GC structures, native libraries, malloc | tens of MB | G1 needs more than Serial |

So with a 768 MiB limit, a 75% heap (576 MB) leaves under 200 MB for everything else, which is tight for a big Spring app. The symptoms:
- a **Java `OutOfMemoryError`** means the *heap* (or metaspace) is full: the JVM throws, logs it and may survive;
- **`OOMKilled` / exit 137 with no Java error** means the *process* exceeded the container limit, and the kernel killed it without warning. Lower the heap percentage, cap direct memory, reduce threads, or raise the limit.

**CPU limits:**
- Set `requests.cpu` honestly. Prefer **no CPU limit, or a limit of at least 2**, for JVMs: startup and JIT compilation are CPU-hungry, and a hard limit of 1 CPU throttles them (slow starts that fail startup probes) and selects Serial GC.
- `-XX:ActiveProcessorCount=N` overrides what the JVM thinks it has.
- **Startup time**: class-data sharing (CDS) and Java 25's AOT cache (Boot's reference shows a Dockerfile that trains one with `-XX:AOTCacheOutput=app.aot -Dspring.context.exit=onRefresh`) cut start times, which helps probes and autoscaling.

## 9. Configuration and secrets in containers
> **In one line:** build one image and configure it per environment from outside: environment variables follow Boot's naming rule, secrets come from a secret store as env vars or mounted files (`configtree:`), and nothing environment-specific is baked into the image.
>
> **Picture:** one model of car shipped to every country; the number plate and the owner's key are added at delivery, not at the factory.

**Boot's environment-variable rule** (reference, checked): to turn a property name into an env var name, **replace dots with underscores, remove dashes, uppercase**. A list index goes between underscores. So `spring.main.log-startup-info` becomes `SPRING_MAIN_LOGSTARTUPINFO`, and `my.service[0].other` becomes `MY_SERVICE_0_OTHER`. Map keys bound from env vars come out lowercase. Boot is more lenient than the documented rule: it also tries a legacy name with dashes as underscores (`SPRING_MAIN_LOG_STARTUP_INFO`) after the documented one, and it reads lower-case variable names too (both checked in Spring Boot's `SystemEnvironmentPropertyMapper` and its tests, 4 Dec 2026). Stick to the documented form so there's only one spelling to grep for.

**Mounted secret files with `configtree:`**: `spring.config.import=optional:configtree:/etc/secrets/` turns every file under the folder into a property. The path below the folder (with `/` read as `.`) is the name and the file's content is the value, so a Kubernetes Secret mounted as files works without env vars (which show up in process listings and crash dumps).

The program applies the env-var rule, and reads a real temporary folder the way a config tree is read.

```java
import java.nio.file.*;                                                         // files for the config tree
import java.util.*;                                                             // TreeMap
import java.util.stream.*;                                                      // walking the folder

public class ContainerConfig {                                                  // env var names and config trees
    static String envName(String property) {                                    // Boot's documented rule
        return property.replace("[", "_").replace("]", "")                      // list index between underscores
                .replace(".", "_").replace("-", "").toUpperCase()               // dots -> _, drop dashes, uppercase
                .replace("__", "_");                                            // "[0]." gives "_0_" not "_0__"
    }                                                                           // end envName

    public static void main(String[] args) throws Exception {                   // entry point
        for (String p : List.of("spring.datasource.url", "spring.main.log-startup-info", // properties...
                                "server.shutdown", "my.service[0].other", "spring.profiles.active")) // properties to map
            System.out.printf("%-30s -> %s%n", p, envName(p));                  // the env var to set

        Path root = Files.createTempDirectory("secrets");                       // stands in for /etc/secrets (a mounted Secret)
        try {                                                                   // always clean up
            Files.createDirectories(root.resolve("spring/datasource"));         // nested folders become dotted names
            Files.writeString(root.resolve("spring/datasource/password"), "s3cr3t"); // one file per key
            Files.writeString(root.resolve("payments.api-key"), "pk_live_123"); // a dotted file name works too
            Map<String, String> props = new TreeMap<>();                        // what configtree: would expose
            try (Stream<Path> files = Files.walk(root)) {                       // every file below the root
                for (Path f : files.filter(Files::isRegularFile).toList())      // regular files only
                    props.put(root.relativize(f).toString().replace('/', '.'), Files.readString(f)); // path -> name, content -> value
            }                                                                   // end walk
            props.forEach((k, v) -> System.out.println("configtree: " + k + " = " + "*".repeat(v.length()))); // never log the value itself
        } finally {                                                             // remove the temp folder
            try (Stream<Path> all = Files.walk(root)) { all.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); } // deepest first
        }                                                                       // end try
    }                                                                           // end main
}                                                                               // end class
```
```text
spring.datasource.url          -> SPRING_DATASOURCE_URL
spring.main.log-startup-info   -> SPRING_MAIN_LOGSTARTUPINFO
server.shutdown                -> SERVER_SHUTDOWN
my.service[0].other            -> MY_SERVICE_0_OTHER
spring.profiles.active         -> SPRING_PROFILES_ACTIVE
configtree: payments.api-key = ***********
configtree: spring.datasource.password = ******
```

**Configuration habits for containers:**
- **Build once, promote the same image** through test, staging and production; only configuration differs. Never bake `application-prod.yaml` passwords into the jar.
- **Precedence** (Day 11): command-line arguments override Java system properties, which override OS environment variables, which override `application*.yaml` files, so an env var in the Deployment wins over the file in the jar. Check with `/actuator/env` (values are sanitised) when unsure.
- **Secrets** come from a secret manager (Vault, AWS Secrets Manager, Kubernetes Secrets with encryption at rest) as env vars or, better, as mounted files. Rotate them without rebuilding the image.
- **Don't log the configuration** at startup: one `log.info("config: {}", props)` leaks every password into the log system.
- **Fail fast on missing configuration**: `@ConfigurationProperties` with `@Validated` and `@NotBlank`, so a pod with a missing setting crashes at startup (and the rollout stops) instead of failing on the first request.

## 10. Liveness, readiness and startup probes
> **In one line:** liveness answers "should I be restarted?", readiness answers "should I get traffic?", and startup answers "am I still starting?"; mixing them up gives restart loops or traffic to pods that can't serve it.
>
> **Picture:** a hospital: liveness is "is the patient's heart beating?" (if not, resuscitate), readiness is "can the patient take visitors?" (if not, keep the door shut but don't resuscitate), and startup is "still in surgery, check back later".

| Probe | Failing it means | Boot endpoint | Should check | Must NOT check |
|---|---|---|---|---|
| Startup | still starting; other probes wait | (use the liveness path) | that the app finished starting | anything slow or external |
| Liveness | **restart the container** | `/actuator/health/liveness` (`/livez`) | the app's own state (`LivenessState`): not deadlocked, not broken | the database, other services, disk space |
| Readiness | **remove from load balancing**, no restart | `/actuator/health/readiness` (`/readyz`) | `ReadinessState`, plus dependencies needed to serve (`include: readinessState,db`) | — |

Boot's reference (checked): in Kubernetes the probe groups are enabled automatically and backed by `ApplicationAvailability`. The app is ready only after startup tasks (including `ApplicationRunner`s) finish, and it reports "refusing traffic" as soon as shutdown begins. **Liveness should not depend on external systems**: if the database blips and liveness includes it, every pod restarts at once, and the outage becomes a cold-start storm. `add-additional-paths=true` serves the probes on the main port, so a broken main server also fails them.

The program simulates the kubelet probing an app that needs 45 s to start: first with only a liveness probe (period 10 s, 3 failures allowed), then with a startup probe in front of it.

```java
public class ProbeTimeline {                                                    // kubelet probes vs a slow-starting app
    static void run(String title, int startupSeconds, boolean startupProbe) {   // simulate 300 s
        System.out.println(title);                                              // heading
        int restarts = 0, containerStart = 0, failures = 0;                     // state
        boolean started = false, ready = false;                                 // startup probe passed / receiving traffic
        for (int t = 0; t <= 300; t++) {                                        // one tick per second
            int age = t - containerStart;                                       // seconds since this container started
            if (age < 0) continue;                                              // waiting out a restart back-off
            boolean up = age >= startupSeconds;                                 // does the app answer yet?
            if (startupProbe && !started) {                                     // startup phase: liveness is not run
                if (age % 5 == 0 && up) { started = true; System.out.printf("  t=%3d startup probe passed%n", t); } // period 5 s
                if (age % 5 == 0 && !up && age / 5 >= 24) { System.out.printf("  t=%3d startup probe failed 24x -> restart%n", t); return; } // 120 s budget
                continue;                                                       // nothing else yet
            }                                                                   // end startup phase
            if (age % 5 == 0 && up && !ready) { ready = true; System.out.printf("  t=%3d readiness passed -> receives traffic%n", t); } // period 5 s
            if (age > 0 && age % 10 == 0) {                                     // liveness every 10 s
                failures = up ? 0 : failures + 1;                               // consecutive failures
                if (failures == 3) {                                            // failureThreshold reached
                    restarts++;                                                 // kill and restart the container
                    int backoff = Math.min(10 * (1 << (restarts - 1)), 300);    // back-off: 10, 20, 40 ... capped at 300 s
                    System.out.printf("  t=%3d liveness failed 3x -> restart #%d (app needs %d s; next start after %d s back-off)%n", // format
                            t, restarts, startupSeconds, backoff);              // the loop
                    containerStart = t + backoff; failures = 0; started = false; // a fresh container later
                }                                                               // end restart
            }                                                                   // end liveness
        }                                                                       // end ticks
        System.out.println("  after 300 s: restarts=" + restarts + ", ever served traffic=" + ready); // outcome
    }                                                                           // end run

    public static void main(String[] args) {                                    // entry point
        run("liveness only (period 10 s, failureThreshold 3), app starts in 45 s:", 45, false); // killed forever
        run("startup probe (period 5 s, 24 failures allowed) + liveness:", 45, true); // starts fine
    }                                                                           // end main
}                                                                               // end class
```
```text
liveness only (period 10 s, failureThreshold 3), app starts in 45 s:
  t= 30 liveness failed 3x -> restart #1 (app needs 45 s; next start after 10 s back-off)
  t= 70 liveness failed 3x -> restart #2 (app needs 45 s; next start after 20 s back-off)
  t=120 liveness failed 3x -> restart #3 (app needs 45 s; next start after 40 s back-off)
  t=190 liveness failed 3x -> restart #4 (app needs 45 s; next start after 80 s back-off)
  t=300 liveness failed 3x -> restart #5 (app needs 45 s; next start after 160 s back-off)
  after 300 s: restarts=5, ever served traffic=false
startup probe (period 5 s, 24 failures allowed) + liveness:
  t= 45 startup probe passed
  t= 50 readiness passed -> receives traffic
  after 300 s: restarts=0, ever served traffic=true
```

**Dry run: liveness only**

| t | Container age | App up? | Liveness result | Consecutive failures | Action |
|---|---|---|---|---|---|
| 10 | 10 | no | fail | 1 | — |
| 20 | 20 | no | fail | 2 | — |
| 30 | 30 | no | fail | 3 | restart #1, back-off 10 s |
| 40–70 | 0–30 | no | fail ×3 | 3 | restart #2 at t=70 |

The app would have been up at age 45, but it never gets there. Fixes: a **startup probe** (Kubernetes runs liveness and readiness only after it passes), or a large `initialDelaySeconds` (cruder, because it delays every start). And make startup faster: lazy initialisation of rarely used beans, a bigger CPU request, CDS or AOT caches.

## 11. Rolling updates and the preStop delay
> **In one line:** a rolling update starts new pods, waits for readiness, then terminates old ones; because load balancers learn about a terminating pod a moment late, a short preStop sleep keeps the pod serving until traffic has moved, which is the difference between zero and hundreds of 502s per deploy.
>
> **Picture:** changing the staff at a busy counter: the new clerk sits down first, and the old clerk keeps serving the people already sent to them for a minute before leaving.

When Kubernetes terminates a pod, two things start **at the same time**:
1. the kubelet runs the **preStop** hook, then sends **SIGTERM** (Boot starts graceful shutdown and stops accepting connections);
2. the control plane removes the pod from the Service's endpoints, and every node's kube-proxy, ingress controller and cloud load balancer **updates a little later** (typically 1–5 s).

Without a preStop delay, (1) wins the race: the pod stops accepting while load balancers still send it requests, which get connection errors (502/503 at the ingress). The Boot reference recommends a preStop `sleep` long enough for routing to stop, and warns not to rely on graceful shutdown alone.

The program rolls 4 pods to a new version at 100 requests per second, with routing updates taking 2 s and new pods needing 20 s to become ready.

```java
import java.util.*;                                                             // collections

public class RollingUpdate {                                                    // Deployment rollout, second by second
    static final class Pod { int created, readyAt, terminatingAt = -1; boolean old; } // one replica

    static String run(int maxSurge, int maxUnavailable, int preStop, int propagation) { // returns a summary
        List<Pod> pods = new ArrayList<>();                                     // all pods, old and new
        for (int i = 0; i < 4; i++) { Pod p = new Pod(); p.old = true; p.readyAt = -100; pods.add(p); } // 4 old pods, all ready
        int toCreate = 4, failed = 0, minServing = 4, t = 0; double served = 0; // rollout state and counters
        for (; t < 400; t++) {                                                  // one tick per second
            final int now = t;                                                  // for lambdas
            long oldLeft = pods.stream().filter(p -> p.old && p.terminatingAt < 0).count(); // old pods not yet terminating
            long readyNew = pods.stream().filter(p -> !p.old && p.readyAt <= now).count(); // new pods ready
            long notReadyNew = pods.stream().filter(p -> !p.old && p.readyAt > now).count(); // new pods starting
            long available = oldLeft + readyNew;                                // pods counted as available
            while (oldLeft > 0 && available > 4 - maxUnavailable) {             // may terminate an old pod?
                Pod o = pods.stream().filter(p -> p.old && p.terminatingAt < 0).findFirst().get(); // pick one
                o.terminatingAt = now; oldLeft--; available--;                  // termination starts
            }                                                                   // end terminations
            while (toCreate > 0 && oldLeft + readyNew + notReadyNew < 4 + maxSurge) { // may create a new pod?
                Pod n = new Pod(); n.created = now; n.readyAt = now + 20; pods.add(n); toCreate--; notReadyNew++; // starts now
            }                                                                   // end creations
            List<Pod> routed = new ArrayList<>();                               // where load balancers send traffic
            int serving = 0;                                                    // pods that can really answer
            for (Pod p : pods) {                                                // each pod this second
                boolean inLb = p.readyAt <= now && (p.terminatingAt < 0 || now < p.terminatingAt + propagation); // LB view lags
                boolean accepting = p.readyAt <= now && (p.terminatingAt < 0 || now < p.terminatingAt + preStop); // stops after preStop
                if (inLb) routed.add(p);                                        // gets a share of traffic
                if (accepting && p.terminatingAt < 0) serving++;                // healthy capacity
            }                                                                   // end pods
            minServing = Math.min(minServing, serving);                         // lowest capacity seen
            for (Pod p : routed) {                                              // split 100 req/s evenly
                double share = 100.0 / routed.size();                           // requests sent to this pod
                if (p.terminatingAt >= 0 && now >= p.terminatingAt + preStop) failed += Math.round(share); // routed but no longer accepting
                else served += share;                                           // answered
            }                                                                   // end routing
            if (toCreate == 0 && oldLeft == 0 && pods.stream().allMatch(p -> p.old || p.readyAt <= now)) break; // rollout complete
        }                                                                       // end ticks
        return String.format("maxSurge=%d maxUnavailable=%d preStop=%ds: rollout %3d s, min serving pods %d, failed requests %d", // format
                maxSurge, maxUnavailable, preStop, t, minServing, failed);      // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // entry point
        System.out.println(run(1, 0, 0, 2));                                    // no preStop: errors on every termination
        System.out.println(run(1, 0, 5, 2));                                    // preStop longer than routing lag: zero errors
        System.out.println(run(0, 1, 5, 2));                                    // no surge: capacity drops to 3
        System.out.println(run(2, 0, 5, 2));                                    // more surge: faster rollout
    }                                                                           // end main
}                                                                               // end class
```
```text
maxSurge=1 maxUnavailable=0 preStop=0s: rollout  80 s, min serving pods 4, failed requests 140
maxSurge=1 maxUnavailable=0 preStop=5s: rollout  80 s, min serving pods 4, failed requests 0
maxSurge=0 maxUnavailable=1 preStop=5s: rollout  80 s, min serving pods 3, failed requests 0
maxSurge=2 maxUnavailable=0 preStop=5s: rollout  40 s, min serving pods 4, failed requests 0
```

What to take from it:
- **preStop sleep > routing lag ⇒ zero failed requests.** The pod keeps answering while load balancers forget it, *then* graceful shutdown begins. 5–10 s is typical.
- **`maxUnavailable: 0`, `maxSurge: 1`** keeps full capacity during the rollout at the cost of one extra pod. `maxUnavailable: 1` saves resources but runs at 3 of 4 pods, which can overload the rest at peak.
- **More surge rolls out faster** (more pods start in parallel), if the cluster has room and the database can take the extra connections.
- Readiness gates everything. A new version that never becomes ready simply **stalls the rollout** while the old pods keep serving, which is why readiness must be real and why `progressDeadlineSeconds` plus an alert matter. Roll back with `kubectl rollout undo`.

## 12. The termination budget: preStop + shutdown ≤ grace period
> **In one line:** the grace period starts when termination starts and includes the preStop hook, so preStop sleep + Boot's shutdown phase timeout + a margin must fit inside `terminationGracePeriodSeconds`, or SIGKILL cuts off the requests you were draining.
>
> **Picture:** a parking meter that starts when you arrive, not when you start shopping: the walk from the car counts too.

```java
public class TerminationBudget {                                                // does graceful shutdown finish before SIGKILL?
    static void check(int preStop, int shutdownPhase, int longestRequest, int grace) { // all in seconds
        int drainEnds = preStop + Math.min(shutdownPhase, longestRequest);      // in-flight requests finish (or the phase times out)
        int exitAt = drainEnds + 2;                                             // closing the context: pools, Kafka, caches (~2 s)
        String verdict = exitAt <= grace ? "clean exit at " + exitAt + " s (exit 143)"           // in time
                : "SIGKILL at " + grace + " s while still shutting down (exit 137)";            // cut off
        String cut = longestRequest > shutdownPhase ? ", requests longer than " + shutdownPhase + " s are cut by Boot" : ""; // phase timeout
        System.out.printf("preStop %2d + phase %2d (longest request %2d), grace %2d -> %s%s%n", // format
                preStop, shutdownPhase, longestRequest, grace, verdict, cut);   // one row
    }                                                                           // end check

    public static void main(String[] args) {                                    // entry point
        check(0, 30, 5, 30);                                                    // defaults, short requests: fine
        check(10, 30, 25, 30);                                                  // preStop added, grace not raised: killed
        check(10, 20, 25, 45);                                                  // phase shortened, grace raised: clean, but long requests cut
        check(10, 20, 8, 45);                                                   // the recommended shape
    }                                                                           // end main
}                                                                               // end class
```
```text
preStop  0 + phase 30 (longest request  5), grace 30 -> clean exit at 7 s (exit 143)
preStop 10 + phase 30 (longest request 25), grace 30 -> SIGKILL at 30 s while still shutting down (exit 137)
preStop 10 + phase 20 (longest request 25), grace 45 -> clean exit at 32 s (exit 143), requests longer than 20 s are cut by Boot
preStop 10 + phase 20 (longest request  8), grace 45 -> clean exit at 20 s (exit 143)
```

**Dry run: row 2 (preStop added, grace period left at 30 s)**

| Seconds after termination starts | What happens |
|---|---|
| 0 | pod marked terminating; preStop `sleep 10` begins; the grace timer starts |
| 10 | preStop ends; SIGTERM; Boot stops accepting and waits for in-flight requests |
| 10–35 | a 25 s request is still running (the phase allows up to 30 s) |
| 30 | **grace period over: SIGKILL**; the request and the context close are cut off (exit 137) |

The rule from Boot's reference: if you raise `spring.lifecycle.timeout-per-shutdown-phase` (or add a preStop sleep), raise `terminationGracePeriodSeconds` to cover preStop + shutdown phase + a few seconds. Requests that can run longer than the phase belong in asynchronous jobs, not in a request thread.

## 13. Database changes during a rolling deploy: expand and contract
> **In one line:** during a rolling update the old and new versions run at the same time against the same database, so every schema change must work for both: add first (expand), switch the code, and remove the old structure only in a later release (contract).
>
> **Picture:** renaming a street: put up the new sign next to the old one, wait until every map is updated, then take the old sign down.

For a few minutes (longer if you roll back), pods of version N and version N+1 share one schema. A migration that renames or drops a column the old code still uses breaks the old pods mid-rollout, and it makes **rollback impossible**, because the old image no longer fits the database.

A naive rename, run for real on SQLite. The new version's migration renames `name` to `full_name`, while the old pods are still running:
```sql
-- db: empty
CREATE TABLE customers (id INTEGER PRIMARY KEY, name TEXT);      -- schema of version N
INSERT INTO customers VALUES (1, 'Asha'), (2, 'Ravi');            -- existing rows
ALTER TABLE customers RENAME COLUMN name TO full_name;            -- version N+1's migration runs at startup
SELECT full_name FROM customers WHERE id = 1;                     -- new pods: fine
SELECT name FROM customers WHERE id = 1;                          -- old pods, still serving traffic: broken
```
```text
full_name
---------
Asha

Error: no such column: name
```

The same change as **expand → migrate → contract**, spread over three releases:
```sql
-- db: empty
CREATE TABLE customers (id INTEGER PRIMARY KEY, name TEXT);      -- version N
INSERT INTO customers VALUES (1, 'Asha'), (2, 'Ravi');            -- existing rows
ALTER TABLE customers ADD COLUMN full_name TEXT;                  -- release N+1 (expand): add, nullable, nothing removed
UPDATE customers SET full_name = name WHERE full_name IS NULL;    -- backfill (in batches on a big table)
INSERT INTO customers(id, name, full_name) VALUES (3, 'Meena', 'Meena'); -- N+1 code writes both columns
SELECT id, name, full_name FROM customers ORDER BY id;            -- old (reads name) and new (reads full_name) both work
ALTER TABLE customers DROP COLUMN name;                           -- release N+2 (contract): only after no running version reads name
SELECT id, full_name FROM customers ORDER BY id;                  -- final shape
```
```text
id  name   full_name
--  -----  ---------
1   Asha   Asha
2   Ravi   Ravi
3   Meena  Meena

id  full_name
--  ---------
1   Asha
2   Ravi
3   Meena
```

**Dry run: who can run against each schema**

| Schema state | Version N (reads/writes `name`) | Version N+1 (writes both, reads `full_name`) | Version N+2 (only `full_name`) |
|---|---|---|---|
| original | ✅ | ❌ (no `full_name`) | ❌ |
| expanded (both columns) | ✅ | ✅ | ✅ |
| contracted (`full_name` only) | ❌ | ❌ (writes `name`) | ✅ |

Each release only moves one step, so at every moment **the running versions and the previous one** (your rollback target) can use the schema.

Rules of thumb:
- **Safe in one release:** add a table, add a nullable column or one with a default, add an index (concurrently on PostgreSQL), widen a type.
- **Needs expand/contract:** rename or drop a column or table, change a type, make a column `NOT NULL`, split a table.
- **Who runs migrations?** Flyway or Liquibase at application startup is simple, and their lock (the schema history table) makes concurrent pods wait for one migrator. But a long migration then holds every new pod in startup (watch the startup probe budget), and a failure leaves pods crash-looping. Many teams run migrations as a **separate step** (a pipeline stage or a Kubernetes Job) before the rollout.
- **Big tables:** backfill in batches; avoid table-rewriting `ALTER`s at peak; test the migration's duration on a production-sized copy.

## 14. Release strategies: rolling, blue/green, canary and rollback
> **In one line:** rolling replaces pods gradually, blue/green switches all traffic between two full environments, and canary sends a small share to the new version and promotes it only if its metrics are as good as the old one's; all of them need a fast, tested rollback.
>
> **Picture:** a restaurant changing its menu: one table at a time (rolling), a second kitchen ready to take over at once (blue/green), or the new dish offered to a few tables first, watching their faces (canary).

| Strategy | How | Good | Cost / risk |
|---|---|---|---|
| Rolling | replace pods a few at a time (section 11) | built into Kubernetes; no extra capacity beyond surge | old and new run together; a bad version reaches everyone gradually |
| Blue/green | deploy "green" next to "blue", test it, switch the router | instant switch and instant rollback | double capacity during the switch; schema must suit both |
| Canary | send 1–10% to the new version, compare metrics, then increase | limits the blast radius; real traffic as the test | needs good metrics and automation (Argo Rollouts, Flagger, a service mesh) |
| Feature flags | ship code switched off, turn it on per user or percentage | separates deploy from release; instant off switch | flag debt; both code paths must be tested |

A canary decision has to be statistical, not "the dashboard looks fine". The program compares a canary with the baseline and refuses to decide on too little traffic:

```java
public class CanaryCheck {                                                      // promote, wait or roll back
    static String decide(long baseReq, long baseErr, long canReq, long canErr, long canP99, long baseP99) { // counts and latencies
        if (canReq < 500) return "WAIT (only " + canReq + " canary requests, need 500)"; // too little data to judge
        double baseRate = 100.0 * baseErr / baseReq, canRate = 100.0 * canErr / canReq; // error percentages
        if (canRate > baseRate * 2 && canRate - baseRate > 0.5)                 // clearly worse (relative and absolute)
            return String.format("ROLL BACK (errors %.2f%% vs %.2f%%)", canRate, baseRate); // stop the release
        if (canP99 > baseP99 * 1.2)                                             // 20% slower at p99
            return "ROLL BACK (p99 " + canP99 + " ms vs " + baseP99 + " ms)";   // latency regression
        return String.format("PROMOTE (errors %.2f%% vs %.2f%%, p99 %d vs %d ms)", canRate, baseRate, canP99, baseP99); // healthy
    }                                                                           // end decide

    public static void main(String[] args) {                                    // entry point
        System.out.println(decide(95_000, 95, 300, 3, 210, 200));               // 1% errors on 300 requests: not enough data
        System.out.println(decide(95_000, 95, 5_000, 6, 205, 200));             // 0.12% vs 0.10%: fine
        System.out.println(decide(95_000, 95, 5_000, 90, 205, 200));            // 1.8% vs 0.1%: broken
        System.out.println(decide(95_000, 95, 5_000, 4, 320, 200));             // errors fine, but much slower
    }                                                                           // end main
}                                                                               // end class
```
```text
WAIT (only 300 canary requests, need 500)
PROMOTE (errors 0.12% vs 0.10%, p99 205 vs 200 ms)
ROLL BACK (errors 1.80% vs 0.10%)
ROLL BACK (p99 320 ms vs 200 ms)
```

**Rollback** must be boring:
- **Images are immutable and tagged with the commit**, so rollback = redeploy the previous tag (`kubectl rollout undo`, or revert the GitOps commit).
- **The database must still suit the previous version** (section 13). A release that can't be rolled back is a release you should split.
- **Configuration is versioned with the release** (or backward compatible), so the old image doesn't meet a new setting it doesn't understand.
- **Practise it**: a rollback you've never run is a guess.

## 15. The pipeline: from commit to production
> **In one line:** build and test once, produce one immutable image tagged with the commit, scan it, deploy that same image to each environment with environment-specific configuration, and gate production on health checks and metrics.
>
> **Picture:** a factory line where one sealed box is inspected, labelled and moved from shelf to shelf; nobody repacks it for each shop.

A typical pipeline:
1. **Build and test**: compile, unit and slice tests, integration tests with Testcontainers (Day 17), and static checks.
2. **Package**: layered jar → image (Dockerfile or buildpacks), tagged `orders:<git-sha>`; generate an SBOM (a list of every library in the image).
3. **Scan**: dependency and image vulnerability scanning; fail on critical issues; optionally sign the image.
4. **Push** to the registry.
5. **Deploy to test/staging** by updating the image tag (GitOps tools such as Argo CD or Flux apply the change from a Git repository); run smoke tests against `/actuator/health` and a few key endpoints.
6. **Promote to production**: the *same* digest, with production configuration; rolling or canary; watch error rate, latency and saturation for the release window; roll back automatically on alarms.

Things that go wrong:
- **`:latest` tags**: two nodes can run different code under the same name, and rollback has no target. Use commit tags or digests.
- **Rebuilding per environment**: what you tested isn't what you shipped.
- **Secrets in the pipeline logs** or in build arguments (`ARG`), which end up in image history.
- **No health gate**: the pipeline is "green" while every pod crash-loops.

## 16. Local development: Docker Compose and Testcontainers
> **In one line:** run the app's dependencies (database, Kafka, Redis) in containers locally, with Boot's Docker Compose support starting them for you, and use Testcontainers so tests run against the real thing.
>
> **Picture:** a practice kitchen with the same ovens as the restaurant, set up with one switch.

```yaml
# compose.yaml next to the project; with spring-boot-docker-compose on the classpath,
# Boot runs "docker compose up" at startup in development and wires the connection details
services:
  postgres:
    image: postgres:17
    environment:
      POSTGRES_DB: shop
      POSTGRES_USER: shop
      POSTGRES_PASSWORD: local-only
    ports: ["5432"]
  kafka:
    image: apache/kafka:4.1.0
    ports: ["9092"]
```
- Boot's Docker Compose support (a development-time dependency) creates **service connections** from the running containers, so you don't copy ports and passwords into `application.yaml`.
- **Testcontainers** with `@ServiceConnection` does the same for tests (Day 17), and the same images can run in CI.
- Keep local, test and production on the **same major versions** of the database and broker. "Works with H2, fails on PostgreSQL" is a classic.

## 17. Common mistakes
> **In one line:** most deployment incidents come from a handful of defaults nobody questioned: shell-form entrypoints, 25% heaps, liveness checks on the database, no preStop delay and migrations that break the old version.
>
> **Picture:** the removal company's list of broken items, nearly always packed the same wrong way.

| Mistake | What happens | Fix |
|---|---|---|
| Fat jar copied as one layer | every release pushes and pulls the whole app | layered jar, extract, copy least-changing first |
| `COPY . .` before resolving dependencies in a build stage | every code change re-downloads dependencies | copy the build file, resolve, then copy sources |
| Shell-form `ENTRYPOINT` or a wrapper script without `exec` | SIGTERM never reaches java; SIGKILL after 30 s; dropped requests | exec form, or `exec java …` in the script, or an init |
| Running as root | a breakout or path-traversal bug owns the container | `USER` a non-root uid |
| Secrets in the image or build args | anyone with pull access can read them, even after `rm` | runtime secrets (env from a secret store, `configtree:` files), BuildKit secret mounts |
| `:latest` tags | unknown code running; no rollback target | commit-sha tags or digests |
| Default heap (25%) | wasted memory, or GC thrash in a small heap | `-XX:MaxRAMPercentage=60..75` |
| Heap = 100% of the limit (`-Xmx` = limit) | `OOMKilled` (137) without a Java error | leave room for metaspace, threads, buffers |
| CPU limit of 1 for a JVM | slow startup, Serial GC, throttling | request realistically; no limit or ≥ 2 |
| Liveness includes the database | a DB blip restarts every pod at once | liveness = the app itself; dependencies in readiness |
| No startup probe for a slow starter | restart loop before it ever starts | startup probe with enough budget |
| No preStop delay | 502s on every deploy and scale-down | preStop sleep longer than routing lag |
| Shutdown phase > grace period | SIGKILL mid-drain | grace ≥ preStop + phase + margin |
| Renaming or dropping columns in one release | old pods break mid-rollout; rollback impossible | expand → migrate → contract |
| Rebuilding the image per environment | production runs untested bytes | build once, promote the same digest |
| Logs to files inside the container | full disk, logs lost on restart | stdout/stderr, collected by the platform |

## 18. Every-corner checklist
> **In one line:** go through these before a service's first production deploy, and after any change to its image, probes or resources.
>
> **Picture:** the van driver's checklist before leaving the depot.

- [ ] Image: multi-stage; JRE base pinned by version or digest; layered jar extracted with `-Djarmode=tools … extract --layers`; copies in order dependencies → loader → snapshots → application.
- [ ] Image: non-root `USER`; exec-form `ENTRYPOINT`; `.dockerignore`; no secrets in any layer or build argument; scanned; SBOM produced.
- [ ] Tags: commit sha (or digest), never `latest`; the same digest goes to every environment.
- [ ] JVM: `MaxRAMPercentage` set deliberately (60–75%); direct memory capped if Netty/NIO-heavy; CPU request realistic; GC choice explicit if it matters.
- [ ] Memory limit tested under load: heap after GC plus non-heap stays well below the limit; alert on restarts with exit 137.
- [ ] Graceful shutdown on (the default); `timeout-per-shutdown-phase` chosen; async executors and listeners stop cleanly.
- [ ] Probes: startup (generous), liveness (the app only, on the main port), readiness (includes needed dependencies); tested by killing a dependency.
- [ ] preStop sleep ≥ routing lag (5–10 s); `terminationGracePeriodSeconds` ≥ preStop + shutdown phase + margin.
- [ ] Rolling strategy: `maxUnavailable: 0`, `maxSurge` ≥ 1, `progressDeadlineSeconds` with an alert; a PodDisruptionBudget for node drains.
- [ ] Configuration from the environment; secrets from a secret store (files via `configtree:` preferred); `@Validated` properties fail fast.
- [ ] Migrations: backward compatible with the previous version (expand/contract); run once (Flyway lock or a separate job); duration tested on production-sized data.
- [ ] Rollback: previous tag redeployable in one command; practised.
- [ ] Logs to stdout in JSON with trace ids (Day 18); metrics and health exposed only where intended.
- [ ] Local and CI use the same database and broker versions (Compose, Testcontainers).

## 19. Interview questions with answers
> **In one line:** interviewers want to hear how a container really runs a JVM and how a deploy avoids dropping requests, with the actual defaults.
>
> **Picture:** the removal company's job interview: "how would you pack this piano, and what happens if the lift breaks?"

1. **What is a container, compared with a VM?** A container is an isolated process sharing the host kernel, with its own file system view (the image), network and resource limits (cgroups). A VM runs a whole guest OS on virtual hardware. Containers start in milliseconds and are much lighter, but share the kernel.
2. **How do image layers and the build cache work?** Each instruction makes a layer; a step's cache key depends on the parent layer and its inputs, so the first changed step and everything after it rebuild. Registries store layers by content digest, so only new bytes are pushed. Put rarely changing things first.
3. **How do you build an efficient Spring Boot image?** Use a layered jar (`layers.idx`), extract it with `java -Djarmode=tools -jar app.jar extract --layers` in a builder stage, and copy dependencies, spring-boot-loader, snapshot-dependencies and application as separate layers onto a JRE base, running as non-root with the exec-form entrypoint. Or use `spring-boot:build-image`/`bootBuildImage` (Paketo buildpacks), which also use the layers.
4. **Why does the exec form of `ENTRYPOINT` matter?** With the exec form java is PID 1 and receives SIGTERM, so shutdown hooks and graceful shutdown run. The shell form makes `/bin/sh` PID 1; it doesn't forward the signal, so the container is SIGKILLed after the grace period.
5. **What do exit codes 137 and 143 mean?** 128 + signal: 143 = SIGTERM (a normal stop), 137 = SIGKILL (the grace period ran out, or the kernel's OOM killer). 137 with `OOMKilled` and no Java `OutOfMemoryError` means the process exceeded the container memory limit.
6. **How does the JVM size its heap in a container?** With container support (on by default) it reads the cgroup limit; `MaxRAMPercentage` defaults to 25%, so set it to about 60–75%. The rest of the limit is needed for metaspace, thread stacks, the code cache, direct buffers and GC structures.
7. **What does Spring Boot's graceful shutdown do?** On context close (SIGTERM), the web server stops accepting new requests at the network layer and waits for in-flight ones up to `spring.lifecycle.timeout-per-shutdown-phase` (30 s default), then the context closes. It's on by default; `server.shutdown=immediate` turns it off.
8. **Liveness vs readiness vs startup probe?** Liveness failing restarts the container, so it must only check the app itself. Readiness failing removes the pod from load balancing and may include needed dependencies. Startup holds off the other probes until the app has started. Boot exposes `/actuator/health/liveness` and `/readiness` (and `/livez`, `/readyz` with `add-additional-paths`).
9. **Why do deployments cause 502s, and how do you prevent them?** On termination, SIGTERM and endpoint removal happen in parallel; load balancers keep sending traffic for a few seconds after the app stops accepting. A preStop sleep longer than that lag, plus graceful shutdown, plus a grace period long enough for both, removes the errors.
10. **Explain `maxSurge` and `maxUnavailable`.** During a rolling update, `maxSurge` is how many extra pods may exist above the desired count, and `maxUnavailable` how many may be missing. `maxSurge: 1, maxUnavailable: 0` keeps full capacity at the cost of one extra pod; readiness gates each step.
11. **How do you change the database schema without downtime?** Expand/contract: add the new structure compatibly, deploy code that writes both and reads the new, backfill, and remove the old structure in a later release when no running version (or rollback target) uses it. Never rename or drop in the same release that stops using the old column.
12. **How should configuration and secrets reach a container?** Build one image and inject configuration per environment: env vars (Boot's rule is dots to underscores, remove dashes, uppercase), config files, and secrets from a secret store, preferably as mounted files read with `spring.config.import=optional:configtree:/path/`. Never bake them into the image.
13. **Rolling vs blue/green vs canary?** Rolling replaces pods gradually. Blue/green runs two full environments and switches traffic at once, giving instant rollback. Canary sends a small share of traffic to the new version and promotes it based on metrics. All require backward-compatible schemas and a practised rollback.
14. **Why not tag images `latest`?** It's mutable, so nodes may run different code under one name, deployments can't tell what changed, and rollback has no target. Tag with the commit sha or deploy by digest, and promote the same image through every environment.
15. **A pod keeps restarting during startup. What do you check?** `kubectl describe pod` (events: liveness failures, `OOMKilled`, exit codes) and the previous container's logs (`kubectl logs --previous`). Usual causes: liveness too strict for the start time (add a startup probe), a memory limit too low for heap plus overhead, missing configuration crashing the app, or a migration failing.

## 20. Scenario-based questions
> **In one line:** real deployment incidents, from the symptom on the dashboard to the root cause and the fix.
>
> **Picture:** the depot's incident book: what broke on the road, why, and what changed in the packing.

1. **Every deploy takes 30 seconds per pod longer than it should, and some requests fail during it.** Clue: the Dockerfile ends with `ENTRYPOINT java -jar app.jar` (shell form); pod events show the container killed after the grace period; app logs never show "Commencing graceful shutdown". Fix: exec form `ENTRYPOINT ["java", "-jar", "app.jar"]` (or `exec` in the script). Prevent: test `docker stop` locally and check that the shutdown log line appears.
2. **Pods restart with exit code 137 a few hours after each deploy, and there's no `OutOfMemoryError` in the logs.** Clue: `kubectl describe` shows `OOMKilled`; the container limit is 1 GiB and `-Xmx900m` was set; native memory tracking shows ~250 MB of non-heap. Fix: heap at about 70% (`-XX:MaxRAMPercentage=70` instead of `-Xmx`), cap direct memory, or raise the limit. Prevent: load test with the production limit and alert on restarts.
3. **The service is slow under load and GC logs show long pauses, though the heap is "only" 256 MB.** Clue: a 1 GiB container with the default `MaxRAMPercentage` of 25%, and a CPU limit of 1, so Serial GC was chosen. Fix: `MaxRAMPercentage=70`, a CPU request/limit of at least 2 (or no limit), and `-XX:+UseG1GC` if needed. Prevent: print the JVM's effective flags at startup in each environment.
4. **The new version never becomes available: pods restart every minute in a loop.** Clue: startup takes 70 s on production CPU (Flyway plus a big context), while liveness starts at 0 s with period 10 and threshold 3. Fix: a startup probe with a generous budget (e.g. period 5, threshold 30), and speed up startup. Prevent: measure start time in the target environment; include the startup probe in the service template.
5. **When the database had a 20-second blip, all 12 pods restarted at once and the outage lasted 10 minutes.** Clue: the liveness probe was `/actuator/health`, which includes the `db` indicator. Fix: liveness on `/actuator/health/liveness` (the app's own state); put `db` in the readiness group only. Prevent: a chaos test that blocks the database and checks that no pod restarts.
6. **Every deploy produces 100–200 HTTP 502s at the ingress.** Clue: errors cluster in the first two seconds after each old pod starts terminating; there's no preStop hook. Fix: `preStop: sleep: {seconds: 10}` and `terminationGracePeriodSeconds` raised to cover preStop plus the shutdown phase. Prevent: a synthetic load test during a test deploy, with an error budget of zero.
7. **Long report downloads fail during deploys, even though graceful shutdown is configured.** Clue: preStop 10 s, `timeout-per-shutdown-phase: 30s`, and the default grace period of 30 s; pods exit with 137. Fix: raise `terminationGracePeriodSeconds` to about 45–50 s, and move very long reports to an async job with a download link. Prevent: a termination budget check in review: preStop + phase + margin ≤ grace.
8. **Halfway through a rollout, the old pods start throwing "column name does not exist".** Clue: the new release's Flyway migration renamed `name` to `full_name`; old pods are still serving. Rolling back would break the new schema too. Fix now: finish the rollout quickly (or restore the column); then redo the change as expand → migrate → contract over releases. Prevent: review every migration for backward compatibility with the previous release.
9. **A security scan finds a GitHub token in the production image, although the Dockerfile deletes `.npmrc`.** Clue: `COPY .npmrc` in one step and `RUN rm .npmrc` in a later one; the token is still in the earlier layer. Fix: rotate the token now; use a BuildKit secret mount (`RUN --mount=type=secret,id=npmrc …`) or a builder stage that doesn't ship. Prevent: secret scanning on images in CI.
10. **Production runs different code than staging, though both use `orders:latest`.** Clue: staging pulled the image yesterday, production today after a new push; nodes cache images with `IfNotPresent`. Fix: tag images with the commit sha and deploy by tag or digest. Prevent: forbid `latest` in deployment manifests (a policy check).
11. **CI image builds take 12 minutes, even for a one-line change.** Clue: the build stage does `COPY . .` then `RUN ./mvnw package`, so the dependency download step's cache is invalidated by every source change. Fix: copy `pom.xml` and the wrapper first, run `./mvnw dependency:go-offline`, then copy `src` and package; use a layered jar for the runtime stage. Prevent: watch build time in CI.
12. **New pods crash-loop with "Failed to configure a DataSource: 'url' attribute is not specified".** Clue: the Deployment sets `SPRING_DATASOURCE-URL` (with a dash). Boot's rule is dots to underscores, dashes removed and uppercase, so the name doesn't map to `spring.datasource.url`, and many shells can't even hold such a variable. Fix: `SPRING_DATASOURCE_URL`. Prevent: generate env names from property names (or use config files), and check `/actuator/env` in staging.
13. **During a node drain, the service went down completely for a minute.** Clue: 2 replicas on the same node, no PodDisruptionBudget, no anti-affinity; the drain evicted both at once. Fix: a PodDisruptionBudget (`minAvailable: 1`), spread pods across nodes (topology spread constraints), and 3 or more replicas for important services. Prevent: include a PDB and spread rules in the service template.
14. **A rollback didn't help: the old version now fails with "No enum constant OrderStatus.PARTIALLY_SHIPPED".** Clue: the new release added a status value and wrote it to rows while it was live; the old code maps the column to a Java enum and can't read the new value. Fix: roll forward with a fix, or ship the old version with a tolerant mapping (unknown value → `UNKNOWN`). Prevent: release "can read the new value" one version before "starts writing it", the same expand/contract idea applied to data and messages.

## 21. Practice tasks
> **In one line:** the practice set turns today's mechanisms into ten verified Java exercises; the extensions grow today's simulations.
>
> **Picture:** packing drills before moving day: practise the awkward boxes before the van arrives.

The [Day 21 practice set](day-21-practice-problems.md) has 10 problems with tested solutions; each was checked against an independent Python version on random inputs.

Extensions you can run with only the JDK:
1. Extend section 4's cache model with `RUN` steps whose output differs every time (downloads), and compare a Dockerfile that copies `pom.xml` first with one that copies everything first.
2. Add a "terminating" readiness state to section 7's server: on shutdown, return 503 on a `/readyz` endpoint for 5 s before closing the listener, and show that a polling "load balancer" stops sending requests in time.
3. Give section 10's kubelet a readiness probe that includes a dependency that flaps, and show that readiness changes route traffic without any restarts.
4. Make section 11's rollout fail: the new version never becomes ready. Show that old pods keep serving with `maxUnavailable: 0`, and that the rollout stalls until a deadline.
5. Write a migration linter: given a list of SQL statements, flag the ones that are unsafe for a rolling deploy (`RENAME COLUMN`, `DROP COLUMN`, `NOT NULL` without a default), and test it against section 13's examples.

## 22. Quick revision
> **In one line:** small layered images, java as PID 1, a heap that leaves room, probes that mean the right thing, a preStop delay, a grace period that fits, and schema changes both versions can live with.
>
> **Picture:** the moving-day card stuck to the fridge.

- **Image:** multi-stage; JRE base pinned; `java -Djarmode=tools -jar app.jar extract --layers`; copy dependencies → spring-boot-loader → snapshot-dependencies → application; non-root; exec form; `.dockerignore`; buildpacks as an alternative (`spring-boot:build-image`, `bootBuildImage`).
- **Cache:** the first changed step and all after it rebuild; registries dedupe by content; copy the build file and resolve dependencies before copying sources.
- **Secrets:** never in layers or `ARG`s (a later `rm` only hides); runtime env from a secret store or files via `configtree:`; BuildKit secret mounts for builds.
- **Signals:** SIGTERM → hooks and graceful shutdown (exit 143); SIGKILL → nothing (137); a shell as PID 1 swallows SIGTERM.
- **JVM:** container support on; heap = 25% by default → `MaxRAMPercentage=60..75`; 1 CPU → Serial GC; 137 + `OOMKilled` = process over the limit, not the heap.
- **Graceful shutdown:** on by default; `spring.lifecycle.timeout-per-shutdown-phase` (30 s); `server.shutdown=immediate` to disable.
- **Probes:** liveness = the app only (restart); readiness = can serve, may include dependencies (no restart); startup = slow starts; `/actuator/health/liveness|readiness`, `/livez`, `/readyz`.
- **Rollout:** `maxSurge: 1, maxUnavailable: 0`; preStop sleep > routing lag; grace (30 s default) ≥ preStop + phase + margin.
- **Database:** expand → migrate → contract; keep the previous version runnable; run migrations once.
- **Release:** commit-sha tags, build once, promote the digest; rolling, blue/green, canary with metric gates; rollback practised.

---

**Next:** [Day 21 practice problems](day-21-practice-problems.md), then [Day 22: master sheet and production scenarios](day-22-master-sheet-production-scenarios.md): every backend topic on a few pages, and end-to-end production incidents that cross several days' material.

## 23. Audit additions (5 Dec 2026): corners, internals and dry runs
> **In one line:** Day 21's numbers matched the references (graceful shutdown on by default with a 30 s phase, `terminationGracePeriodSeconds` 30 s, `MaxRAMPercentage` 25, Serial GC below 2 CPUs or about 1792 MB, rolling-update defaults 25%/25%); the audit adds deployment corners and runs the Kubernetes rounding rules for rolling updates.
>
> **Picture:** renovating a hotel floor by floor: how many extra rooms you may open at once and how many may be closed at once decides how slowly, and how safely, the work goes.

**More corners:**
- **Percentages round differently:** in a Deployment, `maxSurge` as a percentage rounds **up** and `maxUnavailable` rounds **down** (Kubernetes docs, "Rolling Update Deployment"). With 3 replicas and 25%/25%, that's surge 1, unavailable 0.
- **`maxSurge` and `maxUnavailable` can't both be 0.**
- **A pod is "available" only after it's Ready for `minReadySeconds`** (0 by default), so a pod that passes readiness and crashes a second later still counts unless you set it.
- **`progressDeadlineSeconds` (600 s by default)** marks a rollout as failed if it makes no progress; it doesn't roll back by itself (`kubectl rollout undo` or your CD tool does that).
- **Exit codes:** 143 = 128 + 15 (SIGTERM, a normal shutdown), 137 = 128 + 9 (SIGKILL: grace period exceeded or the OOM killer; check `OOMKilled` in `kubectl describe pod`).
- **`-XX:ActiveProcessorCount`** overrides the CPU count the JVM detects; useful when a CPU *limit* of 1 makes the JVM pick Serial GC and size thread pools for one core.
- **Image tags are mutable:** `orders:latest` or even `orders:1.4` can be re-pushed; deploy by digest (`orders@sha256:...`) for an exact, repeatable image.

**Internals, run on JDK 21:** the rounding rules for a rolling update, and the resulting bounds on pod counts during the rollout.

```java
public class RolloutBounds {                                                    // maxSurge / maxUnavailable from percentages
    public static void main(String[] args) {                                    // entry point
        int[][] cases = {{4, 25, 25}, {3, 25, 25}, {10, 25, 25}, {2, 10, 10}, {5, 0, 20}}; // replicas, surge %, unavailable %
        System.out.println("== DR1");                                           // marker for the dry-run table
        System.out.println("| Replicas | Surge % / Unavailable % | maxSurge (rounded up) | maxUnavailable (rounded down) | Pods at most | Available at least |"); // header
        System.out.println("|---|---|---|---|---|---|");                       // separator
        for (int[] c : cases) {                                                 // each configuration
            int r = c[0];                                                       // desired replicas
            int surge = (int) Math.ceil(r * c[1] / 100.0);                      // percentage rounds up
            int unavail = (int) Math.floor(r * c[2] / 100.0);                   // percentage rounds down
            String note = (surge == 0 && unavail == 0) ? " (invalid: both 0)" : ""; // Kubernetes rejects this
            System.out.println("| " + r + " | " + c[1] + "% / " + c[2] + "% | " + surge + " | " + unavail + note + " | " + (r + surge) + " | " + (r - unavail) + " |"); // one row
        }
    }
}
```

```text
== DR1
| Replicas | Surge % / Unavailable % | maxSurge (rounded up) | maxUnavailable (rounded down) | Pods at most | Available at least |
|---|---|---|---|---|---|
| 4 | 25% / 25% | 1 | 1 | 5 | 3 |
| 3 | 25% / 25% | 1 | 0 | 4 | 3 |
| 10 | 25% / 25% | 3 | 2 | 13 | 8 |
| 2 | 10% / 10% | 1 | 0 | 3 | 2 |
| 5 | 0% / 20% | 0 | 1 | 5 | 4 |
```

**Dry run 4: rolling-update bounds for common settings** (copied from the output above)

| Replicas | Surge % / Unavailable % | maxSurge (rounded up) | maxUnavailable (rounded down) | Pods at most | Available at least |
|---|---|---|---|---|---|
| 4 | 25% / 25% | 1 | 1 | 5 | 3 |
| 3 | 25% / 25% | 1 | 0 | 4 | 3 |
| 10 | 25% / 25% | 3 | 2 | 13 | 8 |
| 2 | 10% / 10% | 1 | 0 | 3 | 2 |
| 5 | 0% / 20% | 0 | 1 | 5 | 4 |

Reading it: with the defaults and 4 replicas, Kubernetes may run 5 pods and drop to 3 available, a quarter of capacity gone during the rollout. With 3 replicas the unavailable share rounds down to 0, so the rollout is surge-only. With 2 replicas at 10%/10%, surge rounds up to 1, so it still works. For services that run hot, set `maxUnavailable: 0` and `maxSurge: 1` explicitly and make sure the cluster has room for the extra pod.

**More scenarios:**
15. **A rollout of a 4-replica service caused a latency spike every time.** The defaults let one of four pods be unavailable, and the remaining three ran at 100% CPU. Set `maxUnavailable: 0`, `maxSurge: 1`, and keep enough headroom (or HPA) for rollouts.
16. **Production and staging run different code although both deploy `orders:1.4`.** Someone re-pushed the tag. Deploy by digest and make the registry's tags immutable.
