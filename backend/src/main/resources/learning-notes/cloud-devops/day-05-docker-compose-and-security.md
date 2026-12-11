# Cloud and DevOps Day 5: Docker Compose, Volumes, Networking and Image Security

**Goal:** run a Spring Boot app with its database and cache as one Compose project; know how containers find each other by name, which ports are really open, where data survives (and where it silently disappears), how startup order and health checks work, how configuration and secrets get in, and how to make an image and a container hard to attack. Docker isn't installed here and nothing is downloaded, so every `docker` and `docker compose` command is marked `# not run`. Compose's rules are rebuilt as small JDK 21 programs, and two sandbox sessions use real `bash` and `sha256sum` inside the learning folder.

**Facts used today:** read on 2026-12-05 from the official Docker documentation, no copies kept. `depends_on` accepts the conditions `service_started`, `service_healthy` and `service_completed_successfully`. `docker compose up` creates a network named `<project>_default`, attaches every service, and each service is reachable by its service name through Docker's internal DNS; container IP addresses change when containers are recreated. `HEALTHCHECK` defaults: interval 30 s, timeout 30 s, start period 0 s, start interval 5 s, retries 3, and failures during the start period don't count. `docker compose down` removes containers and networks but not named volumes (`-v` removes them) and anonymous volumes aren't reattached by the next `up`. Compose interpolation supports `${VAR}`, `${VAR:-default}`, `${VAR-default}`, `${VAR:?error}`, `${VAR?error}`, `${VAR:+alt}` and `$$` for a literal dollar sign. Compose secrets are mounted as files at `/run/secrets/<name>`.

## 1. Words you need today
> **In one line:** Compose describes several containers (services), the networks that connect them and the volumes that keep their data, in one YAML file you start with one command.
>
> **Picture:** a stage manager's sheet for a play: who's on stage (services), which doors connect which rooms (networks), and which props survive between performances (volumes).

| Word | Meaning in one line | Example |
|---|---|---|
| Compose file | YAML describing services, networks, volumes | `compose.yaml` |
| Project | One running copy of a Compose file, named after the folder by default | `shop` |
| Service | One kind of container in the project | `app`, `db`, `cache` |
| Network | A virtual network; containers on it can reach each other by name | `shop_default` |
| Published port | A host port forwarded to a container port | `8080:8080` |
| Named volume | Docker-managed storage that outlives containers | `pgdata:/var/lib/postgresql/data` |
| Bind mount | A host folder mounted into a container | `./config:/app/config:ro` |
| tmpfs | Memory-backed scratch space | `/tmp` in a read-only container |
| Health check | A command that decides if a container is healthy | `pg_isready` |
| Image scanning | Matching an image's packages against known vulnerabilities (CVEs) | Docker Scout, Trivy |

## 2. A Compose file for a Spring Boot app
> **In one line:** one file starts the app, PostgreSQL and Redis with their ports, volumes, health checks and settings; the app reaches the database at `db:5432` because the service name is the hostname.
>
> **Picture:** a seating plan with everyone's name on the chair: you find the database by its name card, not by counting seats.

```yaml
# compose.yaml
services:
  app:
    build: .
    image: shop/orders:dev
    ports:
      - "8080:8080"                       # host 8080 -> container 8080
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://db:5432/shop
      SPRING_DATASOURCE_USERNAME: shop
      SPRING_DATASOURCE_PASSWORD_FILE: /run/secrets/db_password
      SPRING_DATA_REDIS_HOST: cache
    secrets:
      - db_password
    depends_on:
      db:
        condition: service_healthy        # wait until pg_isready succeeds
      cache:
        condition: service_started
    restart: unless-stopped
  db:
    image: postgres:16
    environment:
      POSTGRES_DB: shop
      POSTGRES_USER: shop
      POSTGRES_PASSWORD_FILE: /run/secrets/db_password
    secrets:
      - db_password
    volumes:
      - pgdata:/var/lib/postgresql/data   # named volume: survives down/up
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U shop -d shop"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 30s
  cache:
    image: redis:7
volumes:
  pgdata:
secrets:
  db_password:
    file: ./secrets/db_password.txt
```

Things to notice: the database has **no `ports:`**, so it's reachable from the app (same network) but not from the host or the internet; the password lives in a file, not in the YAML; and the app waits for a *healthy* database, not just a started one. (The official `postgres` image reads `POSTGRES_PASSWORD_FILE`; for Spring itself see section 6 on reading secrets from files.)

```bash
# not run: Docker isn't installed here and these would start real containers
docker compose up -d                                        # build if needed, create network and volumes, start everything
docker compose ps                                           # services, state, health, ports
docker compose logs -f app                                  # follow one service's logs
docker compose exec db psql -U shop -d shop                 # a psql shell inside the db container
docker compose up -d --build app                            # rebuild and replace only the app
docker compose config                                       # the final file after variables and overrides are applied
docker compose down                                         # remove containers and the network; named volumes stay
docker compose down -v                                      # also delete named volumes: the database is gone
```

## 3. Startup order and health checks
> **In one line:** `depends_on` only orders container *starts* unless you add `condition: service_healthy`, which waits for the dependency's health check to pass; health checks run every interval, and failures during the start period don't count.
>
> **Picture:** a relay race: the next runner should go when the baton arrives (healthy), not when the previous runner merely leaves the blocks (started).

| Condition | The dependent service starts when... | Use it for |
|---|---|---|
| `service_started` (the short form `depends_on: [db]`) | the dependency's container has started | things that retry on their own |
| `service_healthy` | the dependency's health check has passed | databases, brokers |
| `service_completed_successfully` | the dependency ran and exited with code 0 | one-off jobs: migrations, seed data |

Even with `service_healthy`, the app should still retry its connections: the database can restart later, and in Kubernetes there is no `depends_on` at all (Day 7). Spring Boot's connection pool (HikariCP) fails fast at startup by default, so a missing database means a crashed app and a restart.

This program models a health check (checks take no time; the first check runs one start interval after start during a start period, otherwise one interval after start) and finds when a dependency becomes healthy or unhealthy:

```java
public class HealthStart {                                                      // when does a container turn healthy?
    static void run(String label, int readyAt, int interval, int startPeriod, int startInterval, int retries) { // one setup
        int t = startPeriod > 0 ? startInterval : interval;                     // time of the first check
        int fails = 0, checks = 0;                                              // counted failures, checks run
        while (true) {                                                          // one check per loop
            checks++;                                                           // run a check at time t
            if (t >= readyAt) {                                                 // the service is ready now: the check passes
                System.out.printf("%-34s healthy at %3d s after %d check%s%n", label, t, checks, checks == 1 ? "" : "s"); // done
                return;                                                         // stop
            }                                                                   // end success
            if (t > startPeriod) fails++;                                       // failures in the start period don't count
            if (fails == retries) {                                             // too many failures in a row
                System.out.printf("%-34s UNHEALTHY at %3d s after %d checks%n", label, t, checks); // given up
                return;                                                         // stop
            }                                                                   // end failure
            t += t < startPeriod ? startInterval : interval;                    // next check time
        }                                                                       // end loop
    }                                                                           // end run

    public static void main(String[] args) {                                    // PostgreSQL ready 14 s after start
        run("interval 10, start 30/5, retries 5", 14, 10, 30, 5, 5);            // the Compose file in section 2
        run("Docker defaults (30 s, no start)", 14, 30, 0, 5, 3);               // nothing set: first check at 30 s
        run("broken db, interval 10, start 30/5", Integer.MAX_VALUE, 10, 30, 5, 5); // never ready
    }                                                                           // end main
}                                                                               // end class
```

```text
interval 10, start 30/5, retries 5 healthy at  15 s after 3 checks
Docker defaults (30 s, no start)   healthy at  30 s after 1 check
broken db, interval 10, start 30/5 UNHEALTHY at  80 s after 11 checks
```

**Dry run of the first setup** (ready at 14 s, start period 30 s, start interval 5 s):

| Check | Time t | t ≥ 14? | t > 30 (counts)? | Fails | Next t |
|---|---|---|---|---|---|
| 1 | 5 | no | no | 0 | 5 < 30, so 5 + 5 = 10 |
| 2 | 10 | no | no | 0 | 10 + 5 = 15 |
| 3 | 15 | yes | - | - | healthy at 15 s |

With Docker's defaults the app would wait until the first check at 30 s even though the database was ready at 14 s; with a short start interval it starts at 15 s. And a broken database is declared unhealthy only after the start period plus five counted failures, at 80 s, so the app (with `service_healthy`) never starts and `docker compose up` reports the dependency failed.

## 4. Networking in Compose
> **In one line:** every service joins `<project>_default` and finds the others by service name; `ports:` opens a door from the host, while containers on the same network talk on the container port without any `ports:`; `localhost` inside a container means that container only.
>
> **Picture:** an office building: colleagues ring each other by extension name (service name) on the internal phone system, but only numbers on the switchboard (published ports) can be called from outside.

| You want to reach | From | Use | Needs `ports:`? |
|---|---|---|---|
| `db` | `app` in the same project | `db:5432` | no |
| `app` | your laptop's browser | `localhost:8080` | yes, `8080:8080` |
| `db` | your laptop's DBeaver | `localhost:5432` | yes, ideally `127.0.0.1:5432:5432` |
| something on the host | a container | `host.docker.internal` (Docker Desktop; on Linux add `extra_hosts: ["host.docker.internal:host-gateway"]`) | no |
| `app` | another Compose project | a shared external network, then `app:8080` | no |

Two classic mistakes: `jdbc:postgresql://localhost:5432/shop` inside the app container (that's the app container itself, so "connection refused"), and publishing the database with `5432:5432`, which on a server listens on every interface. To fence services apart, give them separate networks: the proxy and app share `frontend`, the app and database share `backend`, and the proxy can't reach the database at all.

```java
import java.util.*;                                                             // maps and sets

public class Reach {                                                            // who can talk to whom in a Compose project
    public static void main(String[] args) {                                    // two networks and a published port
        Map<String, Set<String>> nets = new LinkedHashMap<>();                  // service -> networks it joins
        nets.put("proxy", Set.of("frontend"));                                  // the edge
        nets.put("app", Set.of("frontend", "backend"));                         // in the middle: joins both
        nets.put("db", Set.of("backend"));                                      // only the backend
        Map<String, String> published = Map.of("proxy", "443");                 // only the proxy has ports:
        List<String> names = new ArrayList<>(nets.keySet());                    // services in order
        System.out.printf("%-8s", "from\\to");                                  // header cell
        for (String to : names) System.out.printf("%-8s", to);                  // column headers
        System.out.println();                                                   // end header
        for (String from : names) {                                             // each row
            System.out.printf("%-8s", from);                                    // row header
            for (String to : names) {                                           // each column
                boolean same = from.equals(to);                                 // itself (localhost)
                boolean shared = !Collections.disjoint(nets.get(from), nets.get(to)); // any common network?
                System.out.printf("%-8s", same ? "self" : shared ? "yes" : "no"); // reachable by name?
            }                                                                   // end columns
            System.out.println();                                               // end row
        }                                                                       // end rows
        for (String s : names)                                                  // what the outside world can reach
            System.out.printf("from the host: %-5s %s%n", s, published.containsKey(s) ? "port " + published.get(s) : "not reachable"); // ports
    }                                                                           // end main
}                                                                               // end class
```

```text
from\to proxy   app     db      
proxy   self    yes     no      
app     yes     self    yes     
db      no      yes     self    
from the host: proxy port 443
from the host: app   not reachable
from the host: db    not reachable
```

## 5. Volumes, bind mounts and tmpfs: where data survives
> **In one line:** a container's writable layer dies with the container; a named volume survives `down` and `up` until you delete it (`down -v`); a bind mount is a host folder you manage; tmpfs lives in memory and vanishes on stop.
>
> **Picture:** a hotel room (container layer, cleaned when you check out), a left-luggage locker with your name on it (named volume), your own suitcase you bring in (bind mount), and a whiteboard wiped every night (tmpfs).

| Kind | Syntax (Compose) | Lives where | Survives `down`? | Good for | Watch out for |
|---|---|---|---|---|---|
| Container layer | (nothing) | inside the container | no | nothing important | data loss on recreate |
| Named volume | `pgdata:/var/lib/postgresql/data` | Docker's storage area | yes (`down -v` deletes) | databases, uploads | backups are your job |
| Anonymous volume | `/var/lib/data` alone | Docker's storage area, random name | kept, but not reattached by the next `up` | throwaway | silent "empty database" |
| Bind mount | `./config:/app/config:ro` | a host path | yes (it's your folder) | config, source code in dev | host paths, permissions, uid mismatch |
| tmpfs | `tmpfs: [/tmp]` | memory | no | scratch space in read-only containers | counts against memory |

This program follows three kinds of data through the commands people actually run:

```java
import java.util.*;                                                             // maps

public class DataLife {                                                         // what survives each Compose command
    public static void main(String[] args) {                                    // three places to keep data
        Map<String, Boolean> alive = new LinkedHashMap<>();                     // place -> data still there?
        alive.put("container layer", true);                                     // files written inside the container
        alive.put("anonymous volume", true);                                    // a volume with a random name
        alive.put("named volume", true);                                        // pgdata
        String[] cmds = {"restart", "up --build (recreate)", "down + up", "down -v + up"}; // commands in order
        for (String c : cmds) {                                                 // apply each command
            switch (c) {                                                        // its effect
                case "restart" -> { }                                           // same container: everything stays
                case "up --build (recreate)" -> {                               // a new container replaces the old one
                    alive.put("container layer", false);                        // the old writable layer is gone
                }                                                               // (Compose re-attaches the old anonymous volume on recreate)
                case "down + up" -> {                                           // containers removed, new ones created
                    alive.put("container layer", false);                        // gone
                    alive.put("anonymous volume", false);                       // kept on disk but not reattached: looks empty
                }                                                               // end down + up
                default -> alive.replaceAll((k, v) -> false);                   // down -v deletes named volumes too
            }                                                                   // end switch
            System.out.printf("after %-22s %s%n", c + ":", alive);              // the state after this command
            alive.replaceAll((k, v) -> true);                                   // write fresh data before the next experiment
        }                                                                       // end commands
    }                                                                           // end main
}                                                                               // end class
```

```text
after restart:               {container layer=true, anonymous volume=true, named volume=true}
after up --build (recreate): {container layer=false, anonymous volume=true, named volume=true}
after down + up:             {container layer=false, anonymous volume=false, named volume=true}
after down -v + up:          {container layer=false, anonymous volume=false, named volume=false}
```

The lesson: anything you'd miss goes on a named volume (or a managed database in the cloud, Day 9), and `down -v` is the "delete my data" command. In production, back up volumes like any disk.

## 6. Configuration, `.env` files and secrets
> **In one line:** `environment:` sets variables inside the container; `${VAR}` in the Compose file is filled in from your shell or a `.env` file before anything starts; secrets are mounted as files at `/run/secrets/<name>` so they don't show up in `docker inspect`, process listings or logs.
>
> **Picture:** a form with blanks (`${VAR}`), filled in from your notes (`.env`) before it's handed over; passwords go in a sealed envelope (a secret file), not written on the form.

Compose's interpolation rules are the shell's rules. This sandbox session shows them with real `bash`, which Compose borrowed the syntax from:

```bash
# sandbox: the ${VAR...} forms Compose supports, shown with real bash
unset TAG                                                   # TAG not set at all
EMPTY=''                                                    # set but empty
PORT=9090                                                   # set to a value
echo "1 ${TAG:-dev} ${EMPTY:-dev} ${PORT:-8080}"            # :- default if unset OR empty
echo "2 ${TAG-dev} [${EMPTY-dev}] ${PORT-8080}"             # - default only if unset
echo "3 [${TAG:+on}] [${EMPTY:+on}] ${PORT:+on}"            # :+ replacement only if set and non-empty
( : "${TAG:?TAG must be set}" ) 2>&1 | sed 's/^.*TAG:/TAG:/' || true   # :? stops with an error
echo "4 cost is \$5"                                        # a literal dollar (Compose writes it as \$\$)
```

```text
1 dev dev 9090
2 dev [] 9090
3 [] [] on
TAG: TAG must be set
4 cost is $5
```

The same rules as a small Java resolver, the way Compose fills in `image: shop/orders:${TAG:-dev}`:

```java
import java.util.*;                                                             // maps
import java.util.regex.*;                                                       // finding ${...}

public class Interpolate {                                                      // a mini Compose variable resolver
    static String fill(String s, Map<String, String> env) {                     // replace every ${...} in s
        Matcher m = Pattern.compile("\\$\\$|\\$\\{(\\w+)(:?[-?+])?([^}]*)\\}").matcher(s); // $$ or ${NAME op word}
        StringBuilder out = new StringBuilder();                                // result
        while (m.find()) {                                                      // each match
            String rep;                                                         // its replacement
            if (m.group().equals("$$")) rep = "$";                              // literal dollar
            else {                                                              // a variable
                String v = env.get(m.group(1)), op = m.group(2), word = m.group(3); // value (null if unset), operator, word
                boolean colon = op != null && op.startsWith(":");               // ':' also treats empty as unset
                boolean unset = v == null || (colon && v.isEmpty());            // the test the operator uses
                if (op == null) rep = v == null ? "" : v;                       // ${VAR}: empty if unset (Compose warns)
                else if (op.endsWith("-")) rep = unset ? word : v;              // default
                else if (op.endsWith("+")) rep = unset ? "" : word;             // alternative
                else if (unset) throw new IllegalStateException("required variable " + m.group(1) + ": " + word); // ?: error
                else rep = v;                                                   // required and present
            }                                                                   // end variable
            m.appendReplacement(out, Matcher.quoteReplacement(rep));            // copy text before + replacement
        }                                                                       // end matches
        m.appendTail(out);                                                      // the rest
        return out.toString();                                                  // filled string
    }                                                                           // end fill

    public static void main(String[] args) {                                    // a few lines of a Compose file
        Map<String, String> env = new HashMap<>(Map.of("EMPTY", "", "DB_HOST", "db")); // shell + .env values
        String[] lines = {"image: shop/orders:${TAG:-dev}", "image: shop/orders:${EMPTY-dev}", // :- vs -
            "url: jdbc:postgresql://${DB_HOST}:5432/shop", "debug: ${DB_HOST:+on}", "price: $$5", // plain, :+, $$
            "password: ${DB_PASSWORD:?set it in .env}"};                        // required
        for (String l : lines) {                                                // each line
            try { System.out.println(fill(l, env)); }                           // filled line
            catch (IllegalStateException e) { System.out.println("ERROR " + e.getMessage()); } // what compose up would print
        }                                                                       // end lines
    }                                                                           // end main
}                                                                               // end class
```

```text
image: shop/orders:dev
image: shop/orders:
url: jdbc:postgresql://db:5432/shop
debug: on
price: $5
ERROR required variable DB_PASSWORD: set it in .env
```

**Where values come from,** highest priority first: variables set in your shell, then the project's `.env` file. `.env` feeds interpolation only; to pass a whole file of variables into a container use `env_file:`. Never commit `.env` files with real secrets (add them to `.gitignore` and `.dockerignore`).

**Secrets into Spring Boot:** environment variables are easy but leak (they appear in `docker inspect`, `/proc/<pid>/environ`, crash dumps and accidental `env` logging). Better: mount the secret file and let Spring read it. Two ways: a config tree, `spring.config.import=optional:configtree:/run/secrets/`, which turns the file `/run/secrets/db_password` into the property `db_password` (map it with `spring.datasource.password=${db_password}`); or a start script that reads the file into the variable just before `exec java`. In the cloud the same idea comes from Kubernetes Secrets or AWS Secrets Manager (Days 6 and 13).

## 7. Image security: what attackers use and how to shut it
> **In one line:** keep the image small and patched, prove it's the image you built, run it as a non-root user with a read-only filesystem, no extra Linux capabilities and no privilege escalation, and never put secrets in it.
>
> **Picture:** a shop that keeps little stock on the shelves, checks the seal on every delivery, gives staff only the keys they need, and keeps the safe's code out of the shop window.

| Risk | What an attacker does | Defence |
|---|---|---|
| Known vulnerabilities (CVEs) in OS packages or jars | exploits a published bug | small base image, rebuild often, scan in CI and fail on fixable CRITICAL/HIGH |
| Tampered or swapped image | a moved tag points at a malicious image | pull by digest, sign images, allow only your registry |
| Running as root | breaks out more easily, writes anywhere | `USER 10001` in the Dockerfile, `user:` in Compose |
| Writable root filesystem | drops tools or web shells into the container | `read_only: true` plus `tmpfs` for `/tmp` |
| Linux capabilities | raw network access, changing file owners | `cap_drop: [ALL]`, add back only what's needed (usually nothing for Java) |
| Privilege escalation via setuid binaries | becomes root inside | `security_opt: ["no-new-privileges:true"]` |
| Secrets in layers, `ENV` or `ARG` | reads them from the image | run-time secret files; BuildKit secret mounts |
| `privileged: true` or the Docker socket mounted | full control of the host | never, except for tightly controlled infrastructure tools |
| Unneeded tools (`curl`, shells, package managers) | live off the land | distroless or minimal images |
| Exposed ports | reaches the database or admin endpoints directly | publish only the edge; bind admin ports to localhost |

A hardened version of the app service:

```yaml
  app:
    image: registry.example.com/shop/orders@sha256:4e1b...   # pinned by digest
    user: "10001:10001"
    read_only: true
    tmpfs:
      - /tmp                                                  # Spring Boot and Tomcat need a writable temp dir
    cap_drop: [ALL]
    security_opt:
      - no-new-privileges:true
    mem_limit: 1g
    pids_limit: 200
    ports:
      - "127.0.0.1:8080:8080"                                 # only the local reverse proxy can reach it
```

**Why pin by digest?** A tag is a movable pointer; a digest is the SHA-256 of the image manifest, so if one byte changes, the digest changes. This sandbox session plays out the idea with files: record the hashes of what you tested, then refuse to run something that doesn't match:

```bash
# sandbox: digests catch a swapped artifact, tags don't
mkdir -p registry                                           # a pretend registry folder
printf 'orders build 41\n' > registry/orders-1.4.2.tar      # what CI built and tested
sha256sum registry/orders-1.4.2.tar > approved.sha256       # record its digest at release time
sha256sum -c approved.sha256                                # deploy-time check: matches
printf 'orders build 41 + miner\n' > registry/orders-1.4.2.tar   # someone overwrites the same "tag"
sha256sum -c approved.sha256 2>/dev/null || echo 'digest mismatch: refusing to deploy'   # the check catches it
```

```text
registry/orders-1.4.2.tar: OK
registry/orders-1.4.2.tar: FAILED
digest mismatch: refusing to deploy
```

## 8. Scanning images and gating builds
> **In one line:** a scanner lists the image's packages (an SBOM) and matches their versions against vulnerability databases; CI should fail when a CRITICAL or HIGH finding has a fixed version available, and everything else gets tracked, not ignored.
>
> **Picture:** a food inspector with a list of recalled batches: any item on the shelf whose batch number is on the recall list (and has a replacement) must go.

```bash
# not run: these tools aren't installed here and would download vulnerability databases
docker scout cves shop/orders:1.4.2                         # Docker's scanner: CVEs by package and severity
trivy image --severity CRITICAL,HIGH --ignore-unfixed --exit-code 1 shop/orders:1.4.2   # fail the build on fixable serious findings
syft shop/orders:1.4.2 -o spdx-json > sbom.json             # write a software bill of materials
cosign sign registry.example.com/shop/orders@sha256:4e1b...   # sign the image by digest
```

This program does the matching and the gate decision: it compares dotted versions number by number (so `2.10.1` is newer than `2.9.0`, which plain string comparison gets wrong) and fails the build only for fixable CRITICAL or HIGH findings:

```java
import java.util.*;                                                             // lists

public class CveGate {                                                          // match packages to advisories and decide
    static int cmp(String a, String b) {                                        // compare dotted versions numerically
        String[] x = a.split("\\."), y = b.split("\\.");                        // the parts
        for (int i = 0; i < Math.max(x.length, y.length); i++) {                // part by part
            int p = i < x.length ? Integer.parseInt(x[i]) : 0;                  // missing parts count as 0
            int q = i < y.length ? Integer.parseInt(y[i]) : 0;                  // same for b
            if (p != q) return Integer.compare(p, q);                           // first difference decides
        }                                                                       // end parts
        return 0;                                                               // equal
    }                                                                           // end cmp

    record Advisory(String id, String pkg, String fixedIn, String severity) {}  // fixedIn "-" means no fix yet

    public static void main(String[] args) {                                    // an image's packages and some advisories
        Map<String, String> installed = new LinkedHashMap<>();                  // package -> version in the image
        installed.put("jackson-databind", "2.9.10");                            // an old Jackson
        installed.put("tomcat-embed-core", "10.1.30");                          // embedded Tomcat
        installed.put("openssl", "3.0.13");                                     // OS package
        installed.put("zlib", "1.3.1");                                         // OS package
        List<Advisory> db = List.of(                                            // pretend vulnerability database
            new Advisory("CVE-A", "jackson-databind", "2.10.1", "CRITICAL"),    // fixed in 2.10.1
            new Advisory("CVE-B", "tomcat-embed-core", "10.1.25", "HIGH"),      // already fixed in what we have
            new Advisory("CVE-C", "openssl", "3.0.15", "HIGH"),                 // fixable
            new Advisory("CVE-D", "zlib", "-", "MEDIUM"),                       // no fix released yet
            new Advisory("CVE-E", "openssl", "-", "CRITICAL"));                 // critical, but no fix yet
        boolean fail = false;                                                   // the gate decision
        for (Advisory a : db) {                                                 // check each advisory
            String have = installed.get(a.pkg());                               // our version
            boolean affected = a.fixedIn().equals("-") || cmp(have, a.fixedIn()) < 0; // older than the fix, or no fix exists
            if (!affected) { System.out.printf("%s %-17s %-8s %s: not affected%n", a.id(), a.pkg(), have, a.severity()); continue; } // fine
            boolean fixable = !a.fixedIn().equals("-");                         // can we upgrade?
            boolean blocks = fixable && (a.severity().equals("CRITICAL") || a.severity().equals("HIGH")); // the gate rule
            fail |= blocks;                                                     // any blocker fails the build
            System.out.printf("%s %-17s %-8s %s: %s%n", a.id(), a.pkg(), have, a.severity(), // report the finding
                blocks ? "BLOCKS (upgrade to " + a.fixedIn() + ")" : fixable ? "track" : "no fix yet: track and mitigate"); // its outcome
        }                                                                       // end advisories
        System.out.println("gate: " + (fail ? "FAIL" : "PASS"));                // the build result
        System.out.println("string compare says 2.9.10 < 2.10.1? " + ("2.9.10".compareTo("2.10.1") < 0)); // why numeric compare matters
    }                                                                           // end main
}                                                                               // end class
```

```text
CVE-A jackson-databind  2.9.10   CRITICAL: BLOCKS (upgrade to 2.10.1)
CVE-B tomcat-embed-core 10.1.30  HIGH: not affected
CVE-C openssl           3.0.13   HIGH: BLOCKS (upgrade to 3.0.15)
CVE-D zlib              1.3.1    MEDIUM: no fix yet: track and mitigate
CVE-E openssl           3.0.13   CRITICAL: no fix yet: track and mitigate
gate: FAIL
string compare says 2.9.10 < 2.10.1? false
```

**Dry run of `cmp("2.9.10", "2.10.1")`:**

| Part i | x[i] | y[i] | Equal? | Result |
|---|---|---|---|---|
| 0 | 2 | 2 | yes | go on |
| 1 | 9 | 10 | no | 9 < 10, return negative: 2.9.10 is older, so it's affected |

String comparison looks at characters: `'9'` > `'1'`, so it wrongly calls 2.9.10 newer and would hide a CRITICAL finding.

Practical rules: rebuild images weekly even without code changes so base-image patches arrive; fix with the smallest upgrade (Spring Boot's dependency management usually brings patched versions with a Boot patch release); for "no fix yet" findings, check whether the vulnerable code path is used and add mitigations; and record accepted risks with an expiry date instead of silencing the scanner forever.

## 9. Compose for local development and tests
> **In one line:** Compose shines on laptops and in CI: start the real database and broker your app needs, layer environment-specific changes with override files and profiles, and let Spring Boot or Testcontainers start them for you.
>
> **Picture:** a rehearsal room with the real instruments, so opening night holds no surprises.

| Feature | What it does | Example |
|---|---|---|
| `compose.override.yaml` | merged automatically on top of `compose.yaml` | dev-only bind mounts and debug ports |
| `-f a.yaml -f b.yaml` | merge files in order, later wins | `-f compose.yaml -f compose.ci.yaml` |
| `profiles: [tools]` | a service starts only when its profile is asked for | `docker compose --profile tools up` for pgAdmin |
| `service_completed_successfully` | run a one-off job first | Flyway migrations before the app |
| Spring Boot `spring-boot-docker-compose` | the app runs `docker compose up` at startup and wires connection details automatically | `./mvnw spring-boot:run` with a `compose.yaml` |
| Testcontainers | tests start throwaway containers through the Docker API | `@Container PostgreSQLContainer` in integration tests |

Compose is not a production orchestrator for many machines: it has no scheduling across hosts, no rolling updates with health-based rollback, no self-healing beyond restart policies. For that, Kubernetes (Days 6 and 7) or a managed container service (Day 10).

## 10. Debugging Compose projects
> **In one line:** most problems are one of: wrong hostname (`localhost`), a dependency not ready, a port not published or already taken, a volume holding old data, or a variable that wasn't set.
>
> **Picture:** the stage manager's checklist when an actor misses a cue: right door, right time, right prop.

| Symptom | Likely cause | Check |
|---|---|---|
| `Connection refused` to `localhost:5432` from the app | `localhost` is the app container | use `db:5432` |
| `UnknownHostException: db` | the services aren't on a shared network, or a typo | `docker compose config`, the `networks:` of both services |
| App exits at startup, works after a restart | the database wasn't ready | `condition: service_healthy` plus a real health check |
| `port is already allocated` | another process or project uses the host port | change the host side: `18080:8080` |
| Database "forgets" data | anonymous volume, or someone ran `down -v` | a named volume; check `docker volume ls` |
| Database ignores the new password | the init scripts only run on an empty data volume | change the password with SQL, or recreate the volume deliberately |
| A variable comes out empty | not in the shell or `.env`, or `.env` is in another folder | `docker compose config` shows the filled-in file |
| `permission denied` writing to a bind mount | the container's uid differs from the host folder's owner | match `user:` to the folder owner, or use a named volume |

```bash
# not run: these need Docker and a running project
docker compose config                                       # the merged, filled-in configuration
docker compose ps --format 'table {{.Service}}\t{{.State}}\t{{.Health}}'   # state and health per service
docker compose exec app getent hosts db                     # what does "db" resolve to inside the app container?
docker compose logs --since 10m db                          # the database's recent logs
docker volume ls                                            # which volumes exist (and which are anonymous)
docker network inspect shop_default                         # which containers are on the default network
```

## 11. Common mistakes
> **In one line:** most Compose and container-security trouble comes from `localhost` confusion, "started" mistaken for "ready", data in the wrong place, secrets in plain sight and containers with far more power than they need.
>
> **Picture:** giving every guest a master key and then wondering who moved the furniture.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| `localhost` in a connection string inside a container | connection refused: that's the container itself | the service name, `db:5432` |
| Short-form `depends_on` for a database | the app starts before the database accepts connections | `condition: service_healthy` and connection retries |
| No health check, or Docker's 30 s default interval | slow or no readiness signal | a real check with a start period and short start interval |
| Database data in the container layer or an anonymous volume | data gone after recreate or `down` | a named volume, with backups |
| `docker compose down -v` out of habit | the database is deleted | plain `down`; `-v` only when you mean it |
| Publishing the database port on a server | the database is open to the network | no `ports:`, or `127.0.0.1:5432:5432` for local tools |
| Passwords in `environment:` or committed `.env` | visible in `docker inspect`, logs, Git history | secret files at `/run/secrets`, `.env` in `.gitignore` |
| Running as root with a writable filesystem | an attacker can install tools and persist | `user:`, `read_only: true`, `tmpfs: /tmp` |
| `privileged: true` or mounting `/var/run/docker.sock` | anyone in the container controls the host | never for application containers |
| Ignoring scanner output, or failing on every finding | either real risk ships or teams disable the scanner | fail on fixable CRITICAL/HIGH, track the rest with expiry dates |
| Comparing versions as strings | 2.9.10 looks newer than 2.10.1 | compare numerically, part by part |
| Treating Compose as a production cluster | no rolling updates, no multi-host scheduling | Kubernetes or a managed container service |

## 12. Every-corner checklist
> **In one line:** twelve questions before you call a Compose setup and its images done.
>
> **Picture:** walking round the house at night checking every door and window.

1. Does every service talk to others by service name, never `localhost`?
2. Do stateful dependencies have real health checks, and do dependents use `service_healthy`?
3. Does the app still retry connections if a dependency restarts later?
4. Is every piece of data you'd miss on a named volume, and is it backed up?
5. Are only edge services published, and admin or database ports bound to `127.0.0.1` if at all?
6. Are secrets delivered as files (or a secret manager), never in the image, YAML or Git?
7. Does `docker compose config` show every variable filled in as expected?
8. Does each container run as a non-root uid with a read-only root filesystem and `tmpfs` where needed?
9. Are all capabilities dropped and `no-new-privileges` set?
10. Are memory and process limits set?
11. Are images pinned by version and digest, signed or at least from your own registry?
12. Does CI scan every image and fail on fixable CRITICAL/HIGH findings, with images rebuilt regularly?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **What does Docker Compose do?** It defines and runs a multi-container application from one YAML file: services, networks, volumes, secrets, started with `docker compose up`.
2. **How do containers in a Compose project find each other?** They join the project's default network and resolve each other by service name through Docker's internal DNS.
3. **`ports` vs container-to-container traffic?** `ports:` maps a host port to a container port for outside access; containers on the same network reach each other on the container port without it.
4. **Volume vs bind mount?** A named volume is Docker-managed storage that outlives containers; a bind mount maps a host path into the container and depends on the host's folder layout and permissions.
5. **Does `depends_on` wait for a database to be ready?** Not by default; it orders starts. With `condition: service_healthy` it waits for the dependency's health check to pass.
6. **What survives `docker compose down`?** Named volumes and external resources; containers and the default network are removed. `down -v` also removes named volumes.
7. **How do you pass secrets to containers?** As files mounted at `/run/secrets/<name>` (Compose or Swarm secrets, Kubernetes Secrets, a cloud secret manager), not baked into images or plain environment variables.
8. **Name five container hardening settings.** Non-root user, read-only root filesystem, drop all capabilities, `no-new-privileges`, memory and pid limits (plus no privileged mode and no Docker socket).
9. **What does an image scanner do and how do you use it in CI?** It inventories packages and matches versions to known CVEs; fail the build on fixable CRITICAL/HIGH findings and track the rest.
10. **Why pin images by digest?** A tag can be moved to different content; a digest is the content's hash, so you always run exactly the image you tested.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **`docker compose up` and the app crashes with "Connection to localhost:5432 refused".** The JDBC URL points at the app container itself. Use `jdbc:postgresql://db:5432/shop`.
2. **The app crashes on the first `up`, then works when restarted.** It started before PostgreSQL was ready. Add a `pg_isready` health check with a start period and `condition: service_healthy`; keep connection retries in the app.
3. **After `docker compose down` and `up`, the local database is empty.** The data was in an anonymous volume (or the container layer). Declare a named volume for `/var/lib/postgresql/data`.
4. **A teammate ran `down -v` and lost the seeded test data.** Named volumes were deleted. Make seeding repeatable (a migration or seed job with `service_completed_successfully`) and back up volumes that matter.
5. **The database password changed in `.env` but PostgreSQL still accepts only the old one.** The image applies `POSTGRES_PASSWORD` only when initialising an empty volume. Change it with `ALTER USER`, or recreate the volume on purpose.
6. **`docker compose up` fails: "port is already allocated".** Another project or a local PostgreSQL uses the host port. Change the host side (`15432:5432`) or stop the other service.
7. **A security audit finds the staging database reachable from the internet.** The Compose file publishes `5432:5432`, which binds every interface. Remove `ports:` (the app reaches it over the network) or bind to `127.0.0.1`; check firewall rules too.
8. **`docker inspect` on a production container shows the database password.** It was set with `environment:`. Move it to a secret file read by Spring's config tree or the start script; rotate the exposed password.
9. **CI fails because the scanner found a CRITICAL CVE in `jackson-databind`.** Find the fixed version, upgrade (often by bumping the Spring Boot patch version), rebuild and rescan; if no fix exists, assess reachability, mitigate, and record a time-limited exception.
10. **The app fails after adding `read_only: true` with "Unable to create tempDir".** Tomcat needs a writable temporary directory. Add `tmpfs: [/tmp]` (and any other path the app writes to).
11. **A container can still `ping` and change file ownership after hardening.** Capabilities weren't dropped. Add `cap_drop: [ALL]` and add back only what's proven necessary.
12. **The same tag deployed on two servers behaves differently.** The tag was overwritten between pulls. Deploy by digest, make the registry's tags immutable, and record which digest runs where.
13. **A container on Linux can't reach a service running on the host at `host.docker.internal`.** That name exists by default only on Docker Desktop. Add `extra_hosts: ["host.docker.internal:host-gateway"]`.
14. **Writing to a bind-mounted folder fails with "permission denied" in a non-root container.** The container's uid doesn't own the host folder. Set `user:` to the folder owner's uid, change the folder owner, or use a named volume.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `HealthStart`, keep Docker's defaults but set a start period of 30 s. When does the database turn healthy now?
2. In `Reach`, put `db` on `frontend` too. Which new path appears, and why is it a bad idea?
3. In `DataLife`, add a bind mount. After which commands does its data survive?
4. In `Interpolate`, set `TAG` to an empty string. What do `${TAG:-dev}` and `${TAG-dev}` give?
5. In `CveGate`, change the gate to also block MEDIUM findings with a fix. Does the result change?
6. Write a hardened Compose service for the app from memory, then compare with section 7.
7. Then do the [Day 5 practice set](day-05-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Compose = services + networks + volumes + secrets in one YAML; `docker compose up -d` starts it.
- Services find each other by name on `<project>_default`; `localhost` is the container itself.
- `ports:` opens a host port; container-to-container traffic needs none.
- `depends_on` orders starts; `condition: service_healthy` waits for a passing health check; apps should still retry.
- Health checks: interval, timeout, retries, start period (failures don't count), start interval; defaults are 30 s, 30 s, 3, 0 s, 5 s.
- Named volumes survive `down`; `down -v` deletes them; anonymous volumes aren't reattached; bind mounts are host folders.
- `${VAR:-default}`, `${VAR-default}`, `${VAR:?error}`, `${VAR:+alt}`, `$$`; shell beats `.env`.
- Secrets as files at `/run/secrets/<name>`; Spring reads them with `configtree:`.
- Harden: non-root, read-only + tmpfs, `cap_drop: [ALL]`, `no-new-privileges`, limits, digests, no privileged, no Docker socket.
- Scan in CI, fail on fixable CRITICAL/HIGH, compare versions numerically, rebuild images regularly.

---

**Next:** [Day 5 practice set](day-05-practice-problems.md), then [Day 6: Kubernetes core](day-06-kubernetes-core.md).
