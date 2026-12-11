# Dev Essentials Day 1: Kubernetes Basics for a Working Java Developer: Pods, Deployments, Services, ConfigMaps and Secrets, Probes, and Rolling Updates (with one complete, reviewed set of YAML for a Spring Boot service)

**Goal:**
- Read and write the four objects every Spring Boot service on Kubernetes needs (a **Deployment** that runs it, a **Service** that gives it a stable name, a **ConfigMap** for settings, a **Secret** for passwords), and know which field connects to which.
- Know the probes a Spring Boot app should have and why readiness and liveness must be different.
- Predict a rolling update: how many pods run and how many serve at each step, from `replicas`, `maxSurge` and `maxUnavailable`.
- Know the daily `kubectl` commands and the ten wiring mistakes that break a deployment.
- Ready for: "Explain pods, Deployments and Services", "How does a Service find its pods?", "What's the difference between readiness and liveness?", "How does a rolling update work?", "ConfigMap vs Secret?", "Why is my Service not reaching my pods?".

**How this day relates to the others:** the theory (the control loop, selectors in full, Ingress, the scheduler, the HPA formula) is in [Cloud and DevOps Day 6](../cloud-devops/day-06-kubernetes-core.md) and [Day 7](../cloud-devops/day-07-kubernetes-in-production.md). Today is the hands-on view: one real set of YAML, line by line, the commands you type, and the mistakes reviewers catch. Dev Essentials Day 2 adds autoscaling, resources and troubleshooting for Spring Boot.

**How this was verified, honestly:**
- **There is no Kubernetes cluster, `kubectl` or Docker on this box, and nothing in this note was applied to a cluster.** Every Kubernetes behaviour below (defaults, rounding, what the API server rejects, pod states) is **from memory of the Kubernetes documentation, not run on the box**. Commands are shown in blocks marked `# not run`.
- **What was run on the box (JDK 21.0.13.1 and Python 3.13.5, 9 Dec 2026, IST):**
  - `K8sLab` (Java, no libraries) holds the same app as Java records and reviews its wiring: the good set passes and **10 of 10** broken sets are caught, each with the right message. It also parses quantities and steps rolling updates. Same output on 6 runs (md5 `11d86728`); the pasted output is a 7th.
  - `orders.yaml` (Section 3) was **parsed with PyYAML 6.0.4** (installed into a throwaway virtual environment in `/tmp`, deleted afterwards) and checked by `yamlcheck.py` against the same rules: **13 of 13 checks passed**. That proves the YAML is valid YAML and wired consistently; it does not prove a cluster would accept it.
  - **Independent check of the rollout arithmetic:** `java K8sLab dump` writes 3,000 random rollouts (1–30 replicas, limits as numbers or percentages); `xcheck.py` re-derives the limits and replays each one in Python: **0 of 3,000 differ**, 39 configurations rejected (both limits 0), and every step kept pods ≤ replicas + maxSurge and serving pods ≥ replicas − maxUnavailable. A test of the test changes 50 lines: it reports exactly 50.
  - `printf 's3cr3t' | base64` printed `czNjcjN0`, and decoding gives `s3cr3t` back.
- **The rollout model is my simplification** of the Deployment controller (one "tick" = new pods become ready, then old pods are stopped within the unavailable limit, then new pods are started within the surge limit). Real rollouts depend on readiness timing, `minReadySeconds` and controller resyncs; the two limits it respects are the real ones.
- **What I changed after a run, disclosed:**
  - The first `K8sLab` printed two different outputs over 6 runs. The cause was `Map.of`: its iteration order is randomised per JVM run (Section 9), so `{app=orders, tier=backend}` sometimes printed the other way round. I print labels through a `TreeMap` now; 6 runs then gave one md5.
  - The first quantity parser rejected `1.5Gi`, which Kubernetes accepts (from memory); it now uses `BigDecimal`. The first `resolve` turned `maxSurge: 0, maxUnavailable: 0` into "1 unavailable"; from memory the API server **rejects** both written as 0, and the "use 1" rule is only for percentages that round down to 0. Both fixed before the independent check was written.

---

## 1. Words you need today
> **In one line:** a cluster runs **pods**; a **Deployment** keeps the right number of pods of one version running; a **Service** is a fixed name and address in front of them.
>
> **Picture:** a restaurant chain's head office (the cluster), its kitchens (nodes), cooks (pods), a manager who keeps three cooks on every shift (the Deployment), and one phone number customers call whichever cook answers (the Service).

- **Cluster:** a set of machines (**nodes**) run by Kubernetes. **Control plane:** the brain: the **API server** (everything goes through it), **etcd** (its database), the **scheduler** (picks a node for each pod), the **controllers** (loops that fix differences between what you asked for and what runs).
- **Manifest:** a YAML (or JSON) file describing an object: `apiVersion`, `kind`, `metadata` (name, labels), `spec` (what you want). Kubernetes adds `status` (what is).
- **Pod:** the smallest thing Kubernetes runs: one or more containers sharing an IP address and volumes. Pods are **cattle, not pets**: they get replaced, with a new name and a new IP.
- **Container image:** the packaged app (`registry/name:tag`). **Tag:** a version label; **digest:** an exact content hash (`@sha256:...`).
- **Label:** a key–value tag on an object (`app: orders`). **Selector:** a query on labels (`app=orders`); it is how objects find each other.
- **ReplicaSet:** keeps N identical pods running. **Deployment:** manages ReplicaSets, one per version, and moves pods between them during an update.
- **Service:** a stable virtual IP and DNS name (`orders`, or `orders.<namespace>.svc.cluster.local`) that load-balances to the **endpoints**: the IPs of the ready pods its selector matches.
- **ConfigMap:** non-secret settings as key–value pairs (or whole files). **Secret:** the same shape for sensitive values, stored base64-encoded.
- **Probe:** a check the **kubelet** (the agent on each node) runs against a container: **startup**, **readiness**, **liveness**.
- **Rolling update:** replacing pods a few at a time; **maxSurge:** how many extra pods may exist; **maxUnavailable:** how many may be missing from service.
- **Namespace:** a folder for objects (`dev`, `prod`, `team-a`); names are unique per namespace.
- **kubectl:** the command-line client for the API server.

## 2. The four objects and how they connect
> **In one line:** labels connect the Deployment to its pods and the Service to the same pods; names connect the pods to the ConfigMap and Secret; port names connect the Service and the probes to the container.
>
> **Picture:** a wiring diagram where every wire is a label, a name or a port.

| From | Field | To | If it's wrong |
|---|---|---|---|
| Deployment | `spec.selector.matchLabels` | `spec.template.metadata.labels` | the API server rejects the Deployment |
| Service | `spec.selector` | pod labels | the Service has **no endpoints**; calls time out or are refused |
| Service | `ports[].targetPort` (name or number) | `containerPort` | connections refused, though endpoints exist |
| Probes | `httpGet.port` (name or number) | `containerPort` | every probe fails; pods never get ready (or restart forever) |
| `env[].valueFrom` | `configMapKeyRef` / `secretKeyRef` name + key | ConfigMap / Secret | the pod stays in `CreateContainerConfigError` |
| `volumes[].configMap` | `name`, `items[].key` | ConfigMap | the pod can't start (mount fails) |

**Real-life analogy:** the Service is a WhatsApp group named "orders cooks": the group membership rule is "everyone with the badge `app=orders`". A cook without the badge (a typo in a label) never gets the messages, however hard he works.

## 3. One complete set of YAML for a Spring Boot service
> **In one line:** a ConfigMap, a Secret, a Deployment with probes, resources, env and a mounted config file, and a Service: about 120 lines you will write in every job.
>
> **Picture:** the four forms you fill in to open a new branch of the restaurant.

```yaml
# orders.yaml: everything the "orders" Spring Boot service needs (apply with: kubectl apply -f orders.yaml)
apiVersion: v1
kind: ConfigMap
metadata:
  name: orders-config
data:
  profile: "prod"                          # quoted: plain strings, never numbers or booleans
  application-prod.yaml: |                 # a whole file, mounted into the container below
    server:
      shutdown: graceful
    management:
      endpoint.health.probes.enabled: true
---
apiVersion: v1
kind: Secret
metadata:
  name: orders-secret
type: Opaque
data:
  db-password: czNjcjN0                    # base64 of "s3cr3t": encoded, NOT encrypted
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: orders
  labels:
    app: orders
spec:
  replicas: 3
  revisionHistoryLimit: 10
  selector:
    matchLabels:
      app: orders                          # must match the template's labels below
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxSurge: 25%
      maxUnavailable: 25%
  template:
    metadata:
      labels:
        app: orders
        tier: backend
    spec:
      terminationGracePeriodSeconds: 30
      containers:
        - name: orders
          image: registry.example.com/orders:1.4.2
          ports:
            - name: http
              containerPort: 8080
          env:
            - name: SPRING_PROFILES_ACTIVE
              valueFrom:
                configMapKeyRef:
                  name: orders-config
                  key: profile
            - name: SPRING_DATASOURCE_PASSWORD
              valueFrom:
                secretKeyRef:
                  name: orders-secret
                  key: db-password
            - name: JAVA_TOOL_OPTIONS
              value: "-XX:MaxRAMPercentage=75"
          volumeMounts:
            - name: config
              mountPath: /config               # Spring Boot reads ./config and /config/*.yaml automatically
              readOnly: true
          resources:
            requests:
              cpu: 250m
              memory: 512Mi
            limits:
              cpu: "1"
              memory: 768Mi
          startupProbe:
            httpGet:
              path: /actuator/health/liveness
              port: http
            periodSeconds: 5
            failureThreshold: 24               # up to 2 minutes to start
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: http
            periodSeconds: 10
            failureThreshold: 3
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: http
            periodSeconds: 10
            failureThreshold: 3
          lifecycle:
            preStop:
              exec:
                command: ["sh", "-c", "sleep 10"]  # let endpoints drop the pod before Spring stops
      volumes:
        - name: config
          configMap:
            name: orders-config
            items:
              - key: application-prod.yaml
                path: application-prod.yaml
---
apiVersion: v1
kind: Service
metadata:
  name: orders
spec:
  type: ClusterIP
  selector:
    app: orders
  ports:
    - name: http
      port: 80                             # what clients call: http://orders
      targetPort: http                     # the container port, by name
```

**Line by line, the parts people get wrong:**
- `profile: "prod"`: ConfigMap values must be strings; YAML would read `yes`, `on`, `010` or `22:30` as other types (Section 8).
- `data: db-password: czNjcjN0`: base64 is an **encoding**, not encryption. Anyone who can read the Secret reads the password. Protect Secrets with RBAC (who may read them) and encryption at rest (a cluster setting), or keep the real value in a vault (from memory: AWS Secrets Manager, HashiCorp Vault, the External Secrets operator). `stringData:` lets you write the plain value and Kubernetes encodes it.
- `selector.matchLabels` is **immutable** after creation (from memory): changing it means deleting and re-creating the Deployment.
- `image: ...:1.4.2`: a fixed tag (or a digest). With `:latest` or no tag, `imagePullPolicy` defaults to `Always` and you can't tell which build runs.
- `env` from the ConfigMap and Secret: read **once at container start**. Changing the ConfigMap does not change a running pod's env; you need a restart (`kubectl rollout restart`). A mounted ConfigMap file is updated eventually by the kubelet (not with `subPath`), but Spring Boot reads it only at start unless you add a refresh mechanism.
- `JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=75`: the JVM sizes its heap from the container's memory **limit** (container support has been on by default since JDK 10, from memory); 75% leaves room for metaspace, threads and buffers.
- `resources`: **requests** are what the scheduler reserves (placement); **limits** are the ceiling: above the CPU limit the container is **throttled**, above the memory limit it is **OOMKilled** (exit code 137).
- `startupProbe`: gives a slow-starting app time (here up to 24 × 5 s = 2 minutes) before liveness starts counting.
- `preStop: sleep 10` with `server.shutdown: graceful`: removing a pod from the Service's endpoints and sending it SIGTERM happen at about the same time, so without the sleep a few requests still arrive after Spring has stopped accepting them.
- `targetPort: http`: by name, so changing the container port later needs one edit.

**Checked on the box** (`python yamlcheck.py` in a throwaway virtual environment under `/tmp`, PyYAML 6.0.4):

```text
ok   Deployment selector matches pod labels
ok   Service selector matches pod labels
ok   Service targetPort is a container port
ok   every probe port is a container port
ok   readiness path differs from liveness path
ok   image has a fixed tag
ok   every env key exists
ok   mounted ConfigMap item exists
ok   the Secret decodes to s3cr3t
ok   ConfigMap values are all strings
ok   requests <= limits (cpu)
ok   requests <= limits (memory)
ok   replicas >= 2
13 of 13 checks passed; documents: ConfigMap, Secret, Deployment, Service
YAML 1.1 trap: {'a': True, 'b': True, 'c': False, 'd': 1.1, 'e': 8, 'f': 'yes', 'g': 1350}
```

The last line is the YAML trap from Section 8: unquoted `yes`, `on`, `no`, `1.10`, `010` and `22:30` did not stay strings.

## 4. Pods and their lives
> **In one line:** a pod is created, scheduled, pulls its image, starts its containers, becomes ready, and one day is deleted and replaced, never repaired.
>
> **Picture:** a temporary cook from an agency: if he falls ill, the agency sends a different person with a different badge number.

- **Phases** (from memory): `Pending` (accepted, not yet running: waiting for a node or an image), `Running`, `Succeeded`, `Failed`, `Unknown`. The useful detail is in the container states: `Waiting` with a reason (`ContainerCreating`, `ImagePullBackOff`, `CreateContainerConfigError`, `CrashLoopBackOff`), `Running`, `Terminated` with an exit code.
- **Restart policy:** for Deployments, `Always`: a container that exits is restarted on the same pod, with back-off delays that double up to 5 minutes (`CrashLoopBackOff`).
- **A pod's IP changes** when it is replaced; never hard-code it. Use the Service name.
- **Deleting a pod:** the kubelet sends SIGTERM, waits up to `terminationGracePeriodSeconds` (default 30), then SIGKILL. Spring Boot with `server.shutdown: graceful` finishes in-flight requests in that window.
- **One process per container;** a second container in the same pod (a **sidecar**) is for helpers like a log shipper or a proxy.

## 5. Deployments and rolling updates
> **In one line:** changing the pod template creates a new ReplicaSet; the Deployment moves pods from old to new without going over `replicas + maxSurge` pods or under `replicas − maxUnavailable` serving pods.
>
> **Picture:** changing the cooks on a busy shift: bring in a new cook before sending an old one home, so the kitchen never runs short.

- **What triggers a rollout:** any change to `spec.template` (image, env, labels, resources). Changing `replicas` alone just scales.
- **The limits** (from memory): numbers or percentages of `replicas`; percentages: **maxSurge rounds up, maxUnavailable rounds down**; defaults 25% and 25%. Both written as 0 is rejected (nothing could move); if percentages round both to 0, the controller uses 1 unavailable.
- **Readiness gates the rollout:** a new pod counts as available only after its readiness probe passes (and `minReadySeconds`, default 0). A new version that never gets ready stalls the rollout; old pods keep serving; after `progressDeadlineSeconds` (default 600, from memory) the Deployment reports `Progressing=False`. **It does not roll back by itself.**
- **Rollback:** `kubectl rollout undo deployment/orders` goes back to the previous ReplicaSet (kept up to `revisionHistoryLimit`, default 10).
- **`strategy: Recreate`:** stop all old pods, then start new ones: downtime, but never two versions at once (needed when two versions can't share a database schema).
- **Two versions run side by side during a rolling update**, so the new version must work with the old database schema and the old clients (expand-and-contract migrations).

## 6. Services
> **In one line:** a Service gives one stable name and virtual IP to a changing set of ready pods, chosen by its selector.
>
> **Picture:** the restaurant's phone number: it rings whichever cook is on shift and ready.

- **Types:** `ClusterIP` (default; inside the cluster only), `NodePort` (a port on every node, default range 30000–32767), `LoadBalancer` (asks the cloud for an external load balancer), `ExternalName` (a DNS alias). HTTP from outside usually goes through an **Ingress** or the Gateway API in front of a ClusterIP Service ([Cloud and DevOps Day 6](../cloud-devops/day-06-kubernetes-core.md)).
- **port vs targetPort vs containerPort:** clients call `orders:80` (`port`), which goes to the pod's `targetPort` (here the port named `http`), which is the container's `containerPort: 8080`.
- **Only ready pods are endpoints:** a pod failing readiness is removed from the Service but not restarted.
- **DNS:** inside the same namespace, `http://orders`; from another namespace, `http://orders.<namespace>` or the full `orders.<namespace>.svc.cluster.local`.
- **Load balancing is per connection** (from memory: kube-proxy with iptables or IPVS picks a backend when a connection opens). HTTP keep-alive or gRPC connections stick to one pod; long-lived connections can make the load uneven.

## 7. Probes for Spring Boot
> **In one line:** startup = "has it finished starting?", readiness = "should it get traffic now?", liveness = "is it stuck and should be restarted?".
>
> **Picture:** a cook's first day (startup), "are you free to take an order?" (readiness), and "are you awake at all?" (liveness).

- **Spring Boot Actuator** exposes `/actuator/health/liveness` and `/actuator/health/readiness`. From memory: they are enabled automatically when Spring Boot detects Kubernetes, or with `management.endpoint.health.probes.enabled=true` (as in the ConfigMap above). Readiness goes `OUT_OF_SERVICE` during startup and graceful shutdown.
- **Never point liveness at a check that includes the database.** If the database is slow, every pod fails liveness and is **restarted**, which makes things worse. Put dependencies in readiness (or nowhere), keep liveness about the JVM itself.
- **Defaults** (from memory): `periodSeconds 10`, `timeoutSeconds 1`, `failureThreshold 3`, `successThreshold 1`, `initialDelaySeconds 0`. A 1-second timeout is short for a JVM in a GC pause; raise it if probes flap.
- **Startup probe instead of a long `initialDelaySeconds`:** liveness and readiness don't run until the startup probe succeeds, so a slow start is allowed without making failure detection slow for the rest of the pod's life.
- **Time to detect a hang** ≈ `periodSeconds × failureThreshold` = 30 s with the defaults.

## 8. ConfigMaps, Secrets and the YAML traps
> **In one line:** settings go in ConfigMaps, passwords in Secrets, and every value is a string; YAML's guesses about types are the commonest silent bug.
>
> **Picture:** a form where the clerk "helpfully" rewrites your answer `NO` (Norway's country code) as "false".

- **Env vs files:** `env`/`envFrom` for a few values (read at start); a mounted volume for whole files (`/config/application-prod.yaml`, which Spring Boot loads from `./config` or `/config` automatically, from memory).
- **Size:** at most 1 MiB per ConfigMap or Secret (from memory).
- **YAML 1.1 guesses** (PyYAML, run on the box): `yes`, `on` → true; `no` → false; `1.10` → 1.1; `010` → 8 (octal); `22:30` → 1350 (sexagesimal). **Quote every value that must stay a string.** Kubernetes' own YAML reader is a different library (from memory: it converts YAML to JSON with go-yaml), and newer versions are stricter, but quoting is always safe.
- **Secrets in Git:** never commit plain Secret manifests; base64 is readable by anyone. Use sealed or external secrets (from memory: Sealed Secrets, External Secrets Operator, SOPS).
- **Changing config:** env values need a restart; mounted files update eventually; a common trick is a hash of the config in a pod annotation so that any config change triggers a rollout.

## 9. The lab: review the wiring, parse quantities, step rolling updates
> **In one line:** the same app as Java records, reviewed by the rules a senior engineer applies; then the arithmetic of quantities and rollouts.
>
> **Picture:** a checklist on a clipboard, applied to one good form and ten bad ones.

```java
import java.util.*;

// Dev Essentials Day 1 lab: the wiring between a Deployment, a Service, a ConfigMap and a Secret, checked like a reviewer would;
// Kubernetes quantities; and the rolling-update arithmetic. No cluster here: the objects are Java records, the rules are from memory.
public class K8sLab {
    record Container(String name, String image, Map<String, Integer> ports, String readyPath, String livePath, Object probePort,
                     String cpuReq, String cpuLim, String memReq, String memLim, List<String[]> envFrom) {}
    record Deployment(String name, int replicas, Map<String, String> selector, Map<String, String> podLabels, Container c) {}
    record Service(String name, Map<String, String> selector, int port, Object targetPort) {}
    record App(Deployment d, Service s, Map<String, String> configMap, Map<String, String> secret) {}

    // "500m" -> 500 millicores, "2" -> 2000; "512Mi" -> bytes; returns -1 for nonsense
    static long cpuMilli(String q) { if (q == null) return -1; try { return q.endsWith("m") ? Long.parseLong(q.substring(0, q.length() - 1)) : Math.round(Double.parseDouble(q) * 1000); } catch (NumberFormatException e) { return -1; } }
    static long bytes(String q) {                        // "512Mi", "1.5Gi", "500M", "128974848"; -1 for nonsense or a fraction of a byte
        if (q == null) return -1;
        String[][] suf = {{"Ki", "1024"}, {"Mi", "1048576"}, {"Gi", "1073741824"}, {"k", "1000"}, {"M", "1000000"}, {"G", "1000000000"}, {"", "1"}};
        for (String[] s : suf) if (q.endsWith(s[0])) {
            try { java.math.BigDecimal v = new java.math.BigDecimal(q.substring(0, q.length() - s[0].length())).multiply(new java.math.BigDecimal(s[1]));
                return v.signum() < 0 ? -1 : v.setScale(0, java.math.RoundingMode.CEILING).longValueExact(); }
            catch (NumberFormatException | ArithmeticException e) { return -1; }
        }
        return -1;
    }

    static List<String> review(App a) {
        List<String> p = new ArrayList<>(); Deployment d = a.d(); Container c = d.c(); Service s = a.s();
        if (!d.podLabels().entrySet().containsAll(d.selector().entrySet())) p.add("Deployment selector " + new TreeMap<>(d.selector()) + " doesn't match its pod labels " + new TreeMap<>(d.podLabels()) + " (the API server rejects it)");
        if (!d.podLabels().entrySet().containsAll(s.selector().entrySet())) p.add("Service selector " + new TreeMap<>(s.selector()) + " matches no pod: the Service has no endpoints");
        boolean tp = s.targetPort() instanceof Integer i ? c.ports().containsValue(i) : c.ports().containsKey((String) s.targetPort());
        if (!tp) p.add("Service targetPort " + s.targetPort() + " is not a container port " + c.ports() + ": connections are refused");
        boolean pp = c.probePort() instanceof Integer i ? c.ports().containsValue(i) : c.ports().containsKey((String) c.probePort());
        if (!pp) p.add("probe port " + c.probePort() + " is not a container port: every probe fails");
        if (c.image().endsWith(":latest") || !c.image().contains(":")) p.add("image " + c.image() + " has no fixed tag: you can't tell which build runs, and pull policy becomes Always");
        if (c.readyPath() == null) p.add("no readiness probe: traffic arrives before Spring Boot has started");
        else if (c.readyPath().equals(c.livePath())) p.add("readiness and liveness use the same path " + c.readyPath() + ": a slow database restarts the pod instead of just taking it out of the Service");
        long cr = cpuMilli(c.cpuReq()), cl = cpuMilli(c.cpuLim()), mr = bytes(c.memReq()), ml = bytes(c.memLim());
        if (cr < 0 || mr < 0) p.add("missing or bad requests (cpu " + c.cpuReq() + ", memory " + c.memReq() + "): the scheduler can't place the pod sensibly");
        if (cl >= 0 && cr > cl || ml >= 0 && mr > ml) p.add("a request is above its limit (the API server rejects it)");
        if (ml >= 0 && ml < 256L * 1048576) p.add("memory limit " + c.memLim() + " is too small for a JVM with Spring Boot: OOMKilled (exit code 137)");
        for (String[] e : c.envFrom()) {
            Map<String, String> src = e[1].equals("configMap") ? a.configMap() : a.secret();
            if (!src.containsKey(e[2])) p.add("env " + e[0] + " reads key " + e[2] + " from the " + e[1] + ", which has no such key: the pod stays in CreateContainerConfigError");
        }
        if (d.replicas() < 2) p.add("replicas " + d.replicas() + ": any restart or node drain is downtime");
        return p;
    }

    static App good() {
        Map<String, Integer> ports = new LinkedHashMap<>(); ports.put("http", 8080);
        Container c = new Container("orders", "registry.example.com/orders:1.4.2", ports, "/actuator/health/readiness", "/actuator/health/liveness", "http",
            "250m", "1", "512Mi", "768Mi", List.<String[]>of(new String[]{"SPRING_PROFILES_ACTIVE", "configMap", "profile"}, new String[]{"SPRING_DATASOURCE_PASSWORD", "secret", "db-password"}));
        return new App(new Deployment("orders", 3, Map.of("app", "orders"), Map.of("app", "orders", "tier", "backend"), c),
            new Service("orders", Map.of("app", "orders"), 80, "http"), Map.of("profile", "prod"), Map.of("db-password", "czNjcjN0"));
    }
    static App with(App a, Deployment d, Service s) { return new App(d == null ? a.d() : d, s == null ? a.s() : s, a.configMap(), a.secret()); }
    static Deployment dc(App a, Container c) { return new Deployment(a.d().name(), a.d().replicas(), a.d().selector(), a.d().podLabels(), c); }
    static Container cc(Container c, String image, String ready, String live, Object probePort, String cpuReq, String memReq, String memLim, List<String[]> env) {
        return new Container(c.name(), image, c.ports(), ready, live, probePort, cpuReq, c.cpuLim(), memReq, memLim, env);
    }

    // rolling update: resolve the limits, then step a simple model (my simplification of the Deployment controller, see the lesson)
    static int[] resolve(int replicas, String surge, String unav) {
        int s = surge.endsWith("%") ? (int) Math.ceil(replicas * Integer.parseInt(surge.replace("%", "")) / 100.0) : Integer.parseInt(surge);
        int u = unav.endsWith("%") ? replicas * Integer.parseInt(unav.replace("%", "")) / 100 : Integer.parseInt(unav);
        if (s == 0 && u == 0) {
            if (surge.replace("%", "").equals("0") && unav.replace("%", "").equals("0")) return null;   // both written as 0 (or 0%): rejected
            u = 1;                                           // percentages that round to 0 on both sides: 1 unavailable, so it can move
        }
        return new int[]{s, u};
    }
    static List<int[]> rollout(int n, int surge, int unav) {
        List<int[]> t = new ArrayList<>(); int old = n, ready = 0, starting = 0;
        t.add(new int[]{old, ready, starting});
        while (!(ready == n && old == 0)) {
            ready += starting; starting = 0;                                          // pods started last tick pass readiness now
            int canStop = Math.min(old, old + ready - (n - unav)); if (canStop > 0) old -= canStop;
            int room = n + surge - (old + ready + starting), start = Math.min(room, n - ready - starting); if (start > 0) starting += start;
            t.add(new int[]{old, ready, starting});
            if (t.size() > 1000) throw new IllegalStateException("stuck");
        }
        return t;
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) { dump(); return; }
        System.out.println("== 1. Reviewing the wiring of a Spring Boot app ==");
        App g = good(); Container c = g.d().c();
        System.out.println("the good set: " + (review(g).isEmpty() ? "no problems" : review(g)));
        Object[][] broken = {
            {"Service selector typo", with(g, null, new Service("orders", Map.of("app", "order"), 80, "http"))},
            {"targetPort by number, wrong", with(g, null, new Service("orders", Map.of("app", "orders"), 80, 8081))},
            {"Deployment selector not in labels", with(g, new Deployment("orders", 3, Map.of("app", "orders-v2"), g.d().podLabels(), c), null)},
            {"probe on a port name that doesn't exist", with(g, dc(g, cc(c, c.image(), c.readyPath(), c.livePath(), "management", "250m", "512Mi", "768Mi", c.envFrom())), null)},
            {"image :latest", with(g, dc(g, cc(c, "registry.example.com/orders:latest", c.readyPath(), c.livePath(), "http", "250m", "512Mi", "768Mi", c.envFrom())), null)},
            {"liveness = readiness", with(g, dc(g, cc(c, c.image(), "/actuator/health", "/actuator/health", "http", "250m", "512Mi", "768Mi", c.envFrom())), null)},
            {"no requests", with(g, dc(g, cc(c, c.image(), c.readyPath(), c.livePath(), "http", null, null, "768Mi", c.envFrom())), null)},
            {"128Mi limit, request above it", with(g, dc(g, cc(c, c.image(), c.readyPath(), c.livePath(), "http", "250m", "512Mi", "128Mi", c.envFrom())), null)},
            {"secret key typo", with(g, dc(g, cc(c, c.image(), c.readyPath(), c.livePath(), "http", "250m", "512Mi", "768Mi", List.<String[]>of(new String[]{"SPRING_DATASOURCE_PASSWORD", "secret", "db_password"}))), null)},
            {"one replica", with(g, new Deployment("orders", 1, g.d().selector(), g.d().podLabels(), c), null)},
        };
        int caught = 0;
        for (Object[] b : broken) { List<String> p = review((App) b[1]); if (!p.isEmpty()) caught++; System.out.println("- " + b[0] + ": " + String.join("; ", p)); }
        System.out.println("caught " + caught + " of " + broken.length);

        System.out.println("\n== 2. Quantities ==");
        for (String q : new String[]{"250m", "1", "0.5", "1.5", "2000m"}) System.out.printf("cpu %-6s = %d millicores%n", q, cpuMilli(q));
        for (String q : new String[]{"512Mi", "1Gi", "500M", "1G", "128974848", "1.5Gi", "0.1", "1Mb"}) System.out.printf("memory %-10s = %,d bytes%n", q, bytes(q));

        System.out.println("\n== 3. Rolling updates (old pods, new ready, new starting) ==");
        String[][] cfg = {{"4", "25%", "25%"}, {"10", "25%", "25%"}, {"3", "1", "0"}, {"3", "0", "1"}, {"3", "0", "25%"}, {"3", "0", "0"}, {"5", "100%", "0"}, {"1", "25%", "25%"}};
        for (String[] x : cfg) {
            int n = Integer.parseInt(x[0]); int[] r = resolve(n, x[1], x[2]);
            if (r == null) { System.out.printf("replicas %s, maxSurge %s, maxUnavailable %s -> rejected: both may not be 0%n", x[0], x[1], x[2]); continue; }
            List<int[]> t = rollout(n, r[0], r[1]);
            int maxPods = 0, minAvail = Integer.MAX_VALUE; StringJoiner sj = new StringJoiner(" -> ");
            for (int[] s : t) { maxPods = Math.max(maxPods, s[0] + s[1] + s[2]); minAvail = Math.min(minAvail, s[0] + s[1]); sj.add(s[0] + "/" + s[1] + "/" + s[2]); }
            System.out.printf("replicas %s, maxSurge %s, maxUnavailable %s -> surge %d, unavailable %d; %d ticks, at most %d pods, at least %d serving%n  %s%n",
                x[0], x[1], x[2], r[0], r[1], t.size() - 1, maxPods, minAvail, sj);
        }
    }

    // for xcheck.py: 3,000 random rollouts, one line each: inputs, resolved limits, the whole trace
    static void dump() {
        Random r = new Random(1301); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            int n = 1 + r.nextInt(30); String s = r.nextBoolean() ? r.nextInt(5) + "" : r.nextInt(101) + "%", u = r.nextBoolean() ? r.nextInt(5) + "" : r.nextInt(101) + "%";
            int[] lim = resolve(n, s, u); sb.append(n).append(' ').append(s).append(' ').append(u).append(" |");
            if (lim == null) sb.append(" rejected");
            else { sb.append(' ').append(lim[0]).append(' ').append(lim[1]).append(" |"); for (int[] t : rollout(n, lim[0], lim[1])) sb.append(' ').append(t[0]).append('/').append(t[1]).append('/').append(t[2]); }
            sb.append('\n');
        }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== 1. Reviewing the wiring of a Spring Boot app ==
the good set: no problems
- Service selector typo: Service selector {app=order} matches no pod: the Service has no endpoints
- targetPort by number, wrong: Service targetPort 8081 is not a container port {http=8080}: connections are refused
- Deployment selector not in labels: Deployment selector {app=orders-v2} doesn't match its pod labels {app=orders, tier=backend} (the API server rejects it)
- probe on a port name that doesn't exist: probe port management is not a container port: every probe fails
- image :latest: image registry.example.com/orders:latest has no fixed tag: you can't tell which build runs, and pull policy becomes Always
- liveness = readiness: readiness and liveness use the same path /actuator/health: a slow database restarts the pod instead of just taking it out of the Service
- no requests: missing or bad requests (cpu null, memory null): the scheduler can't place the pod sensibly
- 128Mi limit, request above it: a request is above its limit (the API server rejects it); memory limit 128Mi is too small for a JVM with Spring Boot: OOMKilled (exit code 137)
- secret key typo: env SPRING_DATASOURCE_PASSWORD reads key db_password from the secret, which has no such key: the pod stays in CreateContainerConfigError
- one replica: replicas 1: any restart or node drain is downtime
caught 10 of 10

== 2. Quantities ==
cpu 250m   = 250 millicores
cpu 1      = 1000 millicores
cpu 0.5    = 500 millicores
cpu 1.5    = 1500 millicores
cpu 2000m  = 2000 millicores
memory 512Mi      = 536,870,912 bytes
memory 1Gi        = 1,073,741,824 bytes
memory 500M       = 500,000,000 bytes
memory 1G         = 1,000,000,000 bytes
memory 128974848  = 128,974,848 bytes
memory 1.5Gi      = 1,610,612,736 bytes
memory 0.1        = 1 bytes
memory 1Mb        = -1 bytes

== 3. Rolling updates (old pods, new ready, new starting) ==
replicas 4, maxSurge 25%, maxUnavailable 25% -> surge 1, unavailable 1; 3 ticks, at most 5 pods, at least 3 serving
  4/0/0 -> 3/0/2 -> 1/2/2 -> 0/4/0
replicas 10, maxSurge 25%, maxUnavailable 25% -> surge 3, unavailable 2; 3 ticks, at most 13 pods, at least 8 serving
  10/0/0 -> 8/0/5 -> 3/5/5 -> 0/10/0
replicas 3, maxSurge 1, maxUnavailable 0 -> surge 1, unavailable 0; 4 ticks, at most 4 pods, at least 3 serving
  3/0/0 -> 3/0/1 -> 2/1/1 -> 1/2/1 -> 0/3/0
replicas 3, maxSurge 0, maxUnavailable 1 -> surge 0, unavailable 1; 4 ticks, at most 3 pods, at least 2 serving
  3/0/0 -> 2/0/1 -> 1/1/1 -> 0/2/1 -> 0/3/0
replicas 3, maxSurge 0, maxUnavailable 25% -> surge 0, unavailable 1; 4 ticks, at most 3 pods, at least 2 serving
  3/0/0 -> 2/0/1 -> 1/1/1 -> 0/2/1 -> 0/3/0
replicas 3, maxSurge 0, maxUnavailable 0 -> rejected: both may not be 0
replicas 5, maxSurge 100%, maxUnavailable 0 -> surge 5, unavailable 0; 2 ticks, at most 10 pods, at least 5 serving
  5/0/0 -> 5/0/5 -> 0/5/0
replicas 1, maxSurge 25%, maxUnavailable 25% -> surge 1, unavailable 0; 2 ticks, at most 2 pods, at least 1 serving
  1/0/0 -> 1/0/1 -> 0/1/0
```

**What the run shows:**
- **The 10 broken sets** are the ten mistakes reviewers see most; each gives a message that says what will happen in the cluster (no endpoints, connection refused, `CreateContainerConfigError`, OOMKilled, rejected by the API server).
- **Quantities:** `m` is a thousandth of a CPU; `Mi`/`Gi` are powers of 2, `M`/`G` powers of 10, so `500M` is about 477 `Mi`. A plain number of memory is bytes. `1Mb` is not a valid quantity. (Fractional bytes like `0.1` round up to 1, from memory of the docs; my parser does the same.)
- **Rollouts:** with 4 replicas and the 25% defaults, surge 1 (rounded up) and unavailable 1 (rounded down): never more than 5 pods, never fewer than 3 serving. `maxSurge 1, maxUnavailable 0` is the safe choice for a small service (never below 3 serving, one extra pod at a time). `maxSurge 0, maxUnavailable 25%` with 3 replicas rounds to 0 and 0, so the controller uses 1. `100%` surge doubles the pods for a moment: fastest, costs capacity. One replica with the defaults gets surge 1 and unavailable 0: the old pod serves until the new one is ready.

**The independent check** (`java K8sLab dump > /tmp/rollouts.txt && python3 xcheck.py /tmp/rollouts.txt`):

```python
# independent check of K8sLab's rolling-update arithmetic: re-derive the limits and re-play every rollout in Python, and check the promises
import sys, math
bad = rej = 0; worst = 0
for line in open(sys.argv[1]):
    head, *rest = line.strip().split(' | '); n, s, u = head.split(); n = int(n)
    zero = lambda v: v.rstrip('%') == '0'
    def lim(v, up): return (math.ceil(n * int(v[:-1]) / 100) if up else math.floor(n * int(v[:-1]) / 100)) if v.endswith('%') else int(v)
    surge, unav = lim(s, True), lim(u, False)
    if zero(s) and zero(u): exp = ['rejected']; rej += 1
    else:
        if surge == 0 and unav == 0: unav = 1
        trace = []; old, ready, starting = n, 0, 0; trace.append((old, ready, starting))
        while (old, ready) != (0, n):
            ready, starting = ready + starting, 0
            old -= max(0, min(old, old + ready - (n - unav)))
            starting += max(0, min(n + surge - old - ready, n - ready))
            trace.append((old, ready, starting))
            assert old + ready + starting <= n + surge and old + ready >= n - unav, line   # the two promises of a rolling update
        worst = max(worst, len(trace) - 1)
        exp = [f'{surge} {unav}', ' '.join(f'{a}/{b}/{c}' for a, b, c in trace)]
    bad += rest != exp
print(f'{bad} of 3000 rollouts differ ({rej} rejected configurations); every step kept pods <= replicas + maxSurge and serving >= replicas - maxUnavailable; slowest rollout {worst} ticks')
```

Real output:

```text
$ python3 xcheck.py /tmp/rollouts.txt
0 of 3000 rollouts differ (39 rejected configurations); every step kept pods <= replicas + maxSurge and serving >= replicas - maxUnavailable; slowest rollout 31 ticks

$ python3 xcheck.py /tmp/rollouts-50-changed.txt   # test of the test: 50 lines changed in a copy
50 of 3000 rollouts differ (39 rejected configurations); every step kept pods <= replicas + maxSurge and serving >= replicas - maxUnavailable; slowest rollout 31 ticks
```

**The Java built-ins used, explained:**
- **`Map.of(...)`:** an immutable map. Inside (from memory of OpenJDK's `ImmutableCollections`), `MapN` stores keys in an open-addressing array and **starts its iteration at a position mixed with a random `SALT` chosen once per JVM**, on purpose, so code can't depend on the order. That is exactly why my first output changed between runs. Simple equivalent with a fixed order: `new LinkedHashMap<>()` (insertion order) or `new TreeMap<>()` (sorted, O(log n) a lookup).
- **`entrySet().containsAll(other.entrySet())`:** "every key–value pair of the selector is also in the labels": the equality-based selector rule in one line, O(k) on hash maps.
- **`BigDecimal`:** exact decimal arithmetic for `1.5Gi` = 1.5 × 2³⁰; `setScale(0, CEILING)` rounds a fraction of a byte up; `longValueExact` throws instead of silently overflowing.
- **Records** (`record Container(...)`): immutable data classes with `equals`, `hashCode` and `toString` generated; a pattern like `x instanceof Integer i` tests and casts in one step (used for "port by name or by number").

## 10. kubectl in daily use
> **In one line:** apply, look, describe, read logs, exec, port-forward, roll out, roll back.
>
> **Picture:** a remote control with ten buttons you press every day.

```bash
# not run: there is no cluster here (commands from memory)
kubectl config get-contexts                        # which cluster am I talking to? (check before every apply!)
kubectl config set-context --current --namespace=orders-dev
kubectl apply -f orders.yaml                       # create or update everything in the file
kubectl diff -f orders.yaml                        # what would change, before applying
kubectl get pods -l app=orders -o wide             # pods with node and IP
kubectl get deploy,rs,svc,endpoints                # the whole chain at once
kubectl describe pod orders-7d9c-abcde             # events at the bottom: scheduling, pulls, probe failures
kubectl logs orders-7d9c-abcde                     # current container's logs
kubectl logs orders-7d9c-abcde --previous          # the crashed container before the restart
kubectl logs -f deploy/orders --all-containers     # follow one pod of the Deployment
kubectl exec -it orders-7d9c-abcde -- sh           # a shell inside (if the image has one)
kubectl port-forward svc/orders 8080:80            # call the Service from your laptop: curl localhost:8080
kubectl set image deploy/orders orders=registry.example.com/orders:1.4.3
kubectl rollout status deploy/orders               # waits and reports progress
kubectl rollout history deploy/orders
kubectl rollout undo deploy/orders                 # back to the previous ReplicaSet
kubectl rollout restart deploy/orders              # new pods, same spec (after a ConfigMap change)
kubectl scale deploy/orders --replicas=5
kubectl get secret orders-secret -o jsonpath='{.data.db-password}' | base64 -d   # shows why base64 is not secrecy
kubectl explain deployment.spec.strategy           # the API's own field documentation
```

**The first three things to check when "it doesn't work":** `kubectl get pods` (status and restarts), `kubectl describe pod` (events), `kubectl get endpoints orders` (empty = selector or readiness problem).

## 11. Common mistakes
1. **A Service selector that matches no pods** (a typo, or a label only on the Deployment's own `metadata`): no endpoints.
2. **`targetPort` pointing at the wrong port:** endpoints exist, connections are refused.
3. **The same check for liveness and readiness,** including the database: a slow database restarts every pod.
4. **No readiness probe:** traffic reaches Spring Boot before it has started; errors on every deploy.
5. **`:latest` images:** unclear versions, `Always` pulls, rollbacks that don't roll back.
6. **No requests:** the scheduler packs pods onto one node; noisy neighbours.
7. **A memory limit too small for the JVM,** or no `MaxRAMPercentage`: OOMKilled (137).
8. **A typo in a ConfigMap or Secret key:** `CreateContainerConfigError`.
9. **Unquoted YAML values:** `yes`, `010`, `22:30` change type.
10. **One replica:** every rollout, node drain or crash is downtime.
11. **Thinking base64 Secrets are encrypted,** and committing them to Git.
12. **Changing a ConfigMap and expecting running pods to see new env values.**

## 12. Every-corner checklist
- [ ] Deployment selector ⊆ template labels; Service selector ⊆ template labels.
- [ ] `targetPort` and probe ports match a `containerPort` (prefer names).
- [ ] Startup, readiness and liveness probes; liveness without external dependencies; timeouts above GC pauses.
- [ ] Requests and limits for CPU and memory; JVM sized from the limit.
- [ ] Image with a fixed tag or digest.
- [ ] ConfigMap values quoted; Secrets not in Git in plain form; keys exist.
- [ ] `replicas ≥ 2`; `maxSurge`/`maxUnavailable` chosen; graceful shutdown with `preStop`.
- [ ] New version compatible with the old schema during the rollout.
- [ ] The right `kubectl` context and namespace before `apply`.

## 13. Interview questions with answers
1. **What is a pod?** The smallest deployable unit: one or more containers sharing a network namespace (one IP) and volumes, scheduled together on one node.
2. **Deployment vs ReplicaSet vs pod?** A ReplicaSet keeps N identical pods; a Deployment manages ReplicaSets to roll out new versions and roll back; you almost never create ReplicaSets yourself.
3. **How does a Service find its pods?** By a label selector; the endpoints are the IPs of the matching pods that are **ready**.
4. **ClusterIP, NodePort, LoadBalancer?** Internal virtual IP; a port on every node; an external cloud load balancer in front of the nodes.
5. **Readiness vs liveness?** Readiness failing removes the pod from Services (no restart); liveness failing restarts the container. A startup probe holds both off until the app has started.
6. **How does a rolling update work?** A new ReplicaSet is scaled up and the old one down, within `maxSurge` extra pods and `maxUnavailable` missing ones (25% each by default; surge rounds up, unavailable rounds down); new pods count only once ready.
7. **How do you roll back?** `kubectl rollout undo`, to a ReplicaSet kept in the history.
8. **ConfigMap vs Secret?** Same shape; Secrets are for sensitive data, base64-encoded, can be encrypted at rest and access-controlled separately. Neither is encrypted by base64.
9. **How does a Spring Boot app get its config on Kubernetes?** Env vars from ConfigMaps/Secrets (relaxed binding: `SPRING_DATASOURCE_PASSWORD` → `spring.datasource.password`) or mounted files in `/config`.
10. **What happens when a pod is deleted?** It is removed from endpoints, `preStop` runs, SIGTERM, up to 30 s of grace, then SIGKILL.
11. **Requests vs limits?** Requests reserve capacity for scheduling; limits cap use: CPU is throttled, memory over the limit is killed.
12. **Why do two versions run at once, and why does it matter?** During a rolling update both serve traffic; the database schema and APIs must work for both.

## 14. Scenario-based questions
1. **"The Service exists but calls time out."** `kubectl get endpoints orders`: empty means the selector doesn't match pod labels or no pod is ready.
2. **"Endpoints exist, but `Connection refused`."** `targetPort` points at a port the app isn't listening on (8081 vs 8080), or the app listens on `127.0.0.1` only.
3. **"Pods restart every few minutes under load."** Liveness fails during GC pauses or slow database calls: raise `timeoutSeconds`, remove dependencies from liveness, check for OOMKilled (exit 137) with `describe`.
4. **"Every deploy gives a burst of 502s."** No readiness probe, or no graceful shutdown/`preStop` sleep.
5. **"The rollout is stuck at 1 of 3 new pods."** The new pod never gets ready: `describe` it, read `logs`; `rollout undo` if users are affected; the old pods are still serving.
6. **"We changed the ConfigMap but the app still uses the old value."** Env vars are read at start: `rollout restart`, or put a config hash in the template.
7. **"A pod is stuck in `CreateContainerConfigError`."** A referenced ConfigMap/Secret or key is missing; `describe` names it.
8. **"`ImagePullBackOff`."** Wrong image name or tag, or the registry needs an `imagePullSecret`.
9. **"`Pending` for minutes."** No node has enough free requested CPU/memory, or a node selector/taint doesn't match; `describe` shows the scheduler's reason.
10. **"Someone ran `kubectl apply` against prod by mistake."** Check the context first; separate kubeconfigs or a prompt that shows the context; deploy through CI, not laptops.
11. **"The password is visible in our Git history."** Rotate it now, remove it from the repo, move to sealed or external secrets.
12. **"After an upgrade the new version crashes on the old database."** Rolling updates run both versions: use backward-compatible migrations (add columns first, remove later), or `Recreate` with downtime.

## 15. Practice tasks
**Practice:** [12 problems](day-01-practice-problems.md): 3 estimates (a rollout's duration, pods per node, probe detection time), 3 design questions (zero-downtime deploys for a 2-replica service, config per environment, a schema change during a rollout), and 6 Java problems (resolve the rollout limits, match a selector, step a rollout, parse quantities, a readiness timeline, expand `$(VAR)` in env values).

## 16. Quick revision
- Pod = containers + one IP; replaced, never repaired. Deployment → ReplicaSets → pods.
- Labels and selectors wire everything; Service endpoints = matching **ready** pods.
- `port` → `targetPort` → `containerPort`; name your ports.
- Startup, readiness (traffic), liveness (restart); never put the database in liveness.
- Rolling update: ≤ replicas + maxSurge pods, ≥ replicas − maxUnavailable serving; surge rounds up, unavailable down; 25% defaults.
- ConfigMap/Secret values are strings; base64 is not encryption; env needs a restart.
- Requests = scheduling, limits = ceiling (throttle CPU, kill memory); size the JVM from the limit.

**Revision plan:**
1. Today: write the four objects from memory for a service called `payments`, then compare with Section 3.
2. Tomorrow: replay the 4-replica and 3-replica rollouts from Section 9 by hand.
3. In 3 days: practice problems C2, C3 and C5 again.
4. Re-read the Every-corner checklist before your next real deployment.
