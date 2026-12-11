# Dev Essentials Day 2: Kubernetes for Spring Boot Apps: Requests and Limits, the JVM in a Container, the Horizontal Pod Autoscaler, Graceful Shutdown, and Troubleshooting with kubectl

**Goal:**
- Choose **requests and limits** for a Spring Boot service and predict what each one does: where the pod is scheduled, when it is throttled, and when it is killed. Then size the **JVM** to fit inside them.
- Read and write a **HorizontalPodAutoscaler** (HPA). Predict its decisions from its formula, tolerance, policies and stabilisation window, and say why it reacts late to a spike and later still when traffic drops.
- Shut a Spring Boot pod down without dropping requests: `preStop`, graceful shutdown, the grace period and a PodDisruptionBudget.
- Troubleshoot the usual failures (`Pending`, `CrashLoopBackOff`, `OOMKilled`, `ImagePullBackOff`, not ready, slow) with a fixed sequence of `kubectl` commands.
- Ready for: "Requests vs limits?", "What are QoS classes?", "Why was my pod OOMKilled when the heap was fine?", "Should you set CPU limits?", "How does the HPA decide?", "Why doesn't it scale down?", "How do you shut down gracefully?", "A pod is in CrashLoopBackOff: what do you do?".

**How this day relates to the others:** [Day 1](day-01-kubernetes-basics-for-java-developers.md) has the objects, probes and rolling updates. [Cloud and DevOps Day 7](../cloud-devops/day-07-kubernetes-in-production.md) has the production theory: HPA, VPA, cluster autoscaling and PDBs. Today is the Spring Boot view: the numbers to put in the YAML, the JVM settings that go with them, and the commands to run when something breaks.

**How this was verified, honestly:**
- **There is no Kubernetes cluster, `kubectl`, Docker or Prometheus on this box.** Every Kubernetes and JVM-in-container behaviour below is **from memory of the Kubernetes, OpenJDK and Spring Boot documentation, not run on the box**. That covers HPA defaults, QoS rules, CFS throttling, back-off timings, `availableProcessors` and the shutdown order. Commands are shown in blocks marked `# not run`.
- **What was run on the box (JDK 21.0.13.1 and Python 3.13.5, 9 Dec 2026, IST):**
  - `K8sOps` is one Java file with no libraries. It computes HPA decisions, simulates a traffic spike tick by tick, assigns QoS classes, computes wall time under a CPU quota, budgets JVM memory inside a limit and lists back-off delays. It gave the same output on 6 runs (md5 `4036a1ff`); the pasted output is a 7th run.
  - `orders-prod.yaml` and `application-k8s.yaml` (Section 7) were **parsed with PyYAML 6.0.4**, installed into a throwaway virtual environment in `/tmp` and deleted afterwards. `yamlcheck.py` then checked them: **15 of 15 checks passed**. A broken copy with three typical review mistakes fails exactly those **3**. This shows the YAML is well formed and consistent with itself. It does not show that a cluster would accept it.
  - **Independent check of the HPA simulation:** `java K8sOps dump` writes 3,000 random scenarios (seed 1302). `xcheck.py` replays each one in Python with a different pod model, using fractions for the arithmetic: **0 of 3,000 differ**. It also checks three promises at every step: the count stays inside `[min, max]`, scale-up never exceeds the policy, and scale-down never goes below a recommendation still in the window. A test of the test changes 50 lines, and the check reports exactly **50**.
- **The simulation is my simplification.** It has one CPU metric and 15 s ticks. A pod's usage is capped at 2 × its request, and a new pod is ready after a fixed number of ticks. Unready pods count as 0% usage, which is what the HPA does when it is deciding whether to scale up (from memory). Real HPAs also have metric delays (the metrics pipeline reports usage averaged over a window, and lags) and handle missing metrics in a special way.
- **What I changed after a run, disclosed:**
  - The first memory budget counted the **full 1 MiB of stack per thread**, which made every limit look far too small. A thread reserves 1 MiB of address space, but only the pages it touches use real memory (from memory: usually tens to a few hundred KiB). The budget now assumes about **256 KiB** per thread. That number is an assumption, so measure your own app with Native Memory Tracking (Section 3).
  - The first QoS function compared values **as written**, so `1` and `1000m` counted as different values. It now compares amounts. I added that case to the output.

---

## 1. Words you need today
> **In one line:** a **request** is what the scheduler reserves for the pod, a **limit** is the ceiling the kernel enforces, and the **HPA** changes the number of pods to keep average usage near a target.
>
> **Picture:** a hostel. The request is the bed you booked, which decides which room you get. The limit is the warden's rule. Take too much CPU (the shared bathroom) and you wait your turn. Take too much memory (bring a fridge) and you are thrown out.

- **Request:** a resource amount per container (`cpu: 500m`, `memory: 1Gi`). The **scheduler** places a pod only on a node whose free *requested* capacity fits it.
- **Limit:** the most a container may use. For CPU, the kernel **throttles** it: it pauses the container until the next period. For memory, the kernel **kills** it: that is **OOMKilled**, exit code 137.
- **Millicores (`m`):** a thousandth of a CPU; `500m` = half a CPU. **Mi / Gi:** powers of 1024 bytes.
- **CFS quota:** how Linux enforces CPU limits. CFS (the Completely Fair Scheduler) gives the container a quota of CPU time per **period** (100 ms by default). With `limit: 500m`, the quota is 50 ms of CPU time per 100 ms.
- **cgroup:** the Linux feature that groups a container's processes and applies the limits. The JVM reads it to learn its limits.
- **QoS class:** Guaranteed, Burstable or BestEffort. Kubernetes derives it from requests and limits, and it decides who is evicted first when a node runs short of memory.
- **Eviction:** the kubelet removing a pod because its node is under pressure (memory, disk). This is different from an OOM kill inside a limit.
- **HPA:** the HorizontalPodAutoscaler. Every 15 s it sets `replicas` from metrics. **VPA:** the VerticalPodAutoscaler, which suggests or sets requests. **Cluster autoscaler:** adds or removes nodes.
- **Utilization:** for the HPA, usage as a percentage of the **request**, not of the limit or the node.
- **Stabilisation window:** the HPA looks back over this period and, when scaling down, uses the **highest** recommendation it made in it (300 s by default).
- **Graceful shutdown:** finishing in-flight requests before exiting. **Grace period:** `terminationGracePeriodSeconds` (30 s by default), after which the kubelet sends SIGKILL.
- **PodDisruptionBudget (PDB):** "keep at least N pods (or at most M unavailable) during **voluntary** disruptions": node drains and cluster upgrades. Crashes and deploys don't count.
- **NMT (Native Memory Tracking):** a JVM feature that reports memory per area (heap, metaspace, threads, code cache and so on).

## 2. Requests, limits and QoS
> **In one line:** requests decide **where** a pod goes and who gets CPU when the node is busy; limits decide **when** it is throttled (CPU) or killed (memory); together they set the QoS class.
>
> **Picture:** a train ticket. The reserved seat (the request) is yours however full the train gets. You can stand in the empty aisle (above the request) until someone needs it. The guard (the limit) puts you off the train at the next station if you take too much.

| | Request | Limit |
|---|---|---|
| CPU | the scheduler's reservation, and your share of CPU when the node is busy (CPU weight) | a CFS quota: above it the container **waits** (throttled), and nothing is killed |
| Memory | the scheduler's reservation, and the eviction order under node pressure | above it the container is **OOMKilled** (exit 137) |
| Not set | request = limit if only the limit is set; otherwise 0, so the pod can land anywhere | no ceiling (up to the node, or a namespace default from a `LimitRange`) |

**QoS classes** (from memory of the docs; the lab computes them in Section 8):
- **Guaranteed:** every container has CPU and memory limits, and its requests equal its limits. A request left out defaults to its limit. These pods are evicted last, and their kernel OOM score is lowest (`oom_score_adj` −997).
- **BestEffort:** no container has any request or limit. These pods are evicted first.
- **Burstable:** everything else, such as a memory request below its limit, or one container with values and one without.

**The CPU limit debate.** Many teams set **no CPU limit** for latency-sensitive Java services. They set a CPU request (for scheduling and fair sharing) and a **memory limit equal to the memory request**. A CPU limit throttles the JVM exactly when it is busiest: at startup (JIT compilation, class loading) and during garbage collection, when many threads burn CPU at once (Section 4). The cost of having no CPU limit is a noisy neighbour on the node, and the pod is only Burstable, not Guaranteed. If your platform requires CPU limits, set them well above the request, and give the JVM a processor count that matches (Section 3). **Memory is different:** always set a memory limit, because memory can't be throttled, only taken back by killing.

## 3. The JVM inside a container
> **In one line:** the JVM reads the container's limits. Its heap is a **percentage of the memory limit** (`MaxRAMPercentage`, 25% by default), and the rest of the limit must hold everything that is not heap.
>
> **Picture:** a suitcase with a weight limit (the container limit). The heap is the biggest bag inside, but the toiletries, shoes and charger (the non-heap memory) must fit too. A heap of 100% of the limit means the zip won't close.

- **Container support** (from memory; on by default since JDK 10 and backported to 8u191) reads the cgroup's memory limit and CPU quota.
- **Heap:** `-XX:MaxRAMPercentage=60` (or 70–75 for small, simple apps) sizes the heap from the limit, so the YAML and the JVM can't drift apart the way a fixed `-Xmx` can. Set it in `JAVA_TOOL_OPTIONS`. The JVM prints "Picked up JAVA_TOOL_OPTIONS" at startup, which shows it was read.
- **Non-heap memory** (rough Spring Boot figures, from memory; measure your own):
  - **Metaspace:** class metadata, about 80–150 MiB for a Spring Boot app.
  - **Code cache:** JIT-compiled code, about 30–60 MiB in use.
  - **Thread stacks:** 1 MiB reserved per thread, much less actually touched.
  - **Direct buffers:** Netty, NIO.
  - **GC structures**, plus native libraries and the C heap (`malloc`).
- **Measure it:** start with `-XX:NativeMemoryTracking=summary`, then run `jcmd 1 VM.native_memory summary` inside the pod. That gives a table per area. Container memory as Kubernetes sees it is shown by `kubectl top pod`, which is the cgroup's usage including the page cache that is counted against the pod.
- **Two different "out of memory"s:**
  - `java.lang.OutOfMemoryError: Java heap space` is the **JVM's** decision. The heap is full and the process may keep limping along. Use `-XX:+ExitOnOutOfMemoryError` so the pod restarts cleanly instead.
  - **OOMKilled (137)** is the **kernel's** decision. The whole process used more than the limit, usually because of non-heap memory or a heap percentage set too high. There is no stack trace. You see `Last State: Terminated, Reason: OOMKilled` in `kubectl describe pod`.
- **CPUs:** `Runtime.getRuntime().availableProcessors()` is derived from the CPU **limit** (rounded up). From memory, since JDK 19 CPU shares (requests) are no longer used for this. With no limit, the JVM sees all the node's CPUs. That number sizes the GC threads, the common `ForkJoinPool` and many thread pools. Pin it with `-XX:ActiveProcessorCount=2` if it is wrong for you. With 1 CPU, the JVM chooses **Serial GC** instead of G1 (from memory: G1 needs at least 2 CPUs and 1,792 MiB of memory to be chosen automatically). Set `-XX:+UseG1GC` explicitly if you want G1.

## 4. CPU throttling, step by step
> **In one line:** with a CPU limit, a container gets `limit × 100 ms` of CPU time per 100 ms period. Once it has used that, **all** its threads stop until the next period, even when the node is idle.
>
> **Picture:** a canteen token worth 50 ms of food every 100 ms. Eat fast with 4 spoons and the token is gone in 12.5 ms, and then you sit and wait 87.5 ms however hungry you are.

- `limit: 500m` gives a quota of 50 ms per period. One thread doing 150 ms of work runs 50 ms, waits 50 ms, runs 50 ms, waits 50 ms, then runs its last 50 ms. That is **250 ms of wall time for 150 ms of work**.
- **Many threads use the quota faster.** Four GC threads at 500m use the 50 ms quota in 12.5 ms of wall time and then all stop. A 200 ms burst of CPU work takes 313 ms instead of 50 ms (computed in Section 8). This is the classic cause of p99 latency spikes in a JVM that has a CPU limit and many threads.
- **How to see it** (from memory): the cgroup's `cpu.stat` counts `nr_throttled` and `throttled_usec`. Run `kubectl exec ... -- cat /sys/fs/cgroup/cpu.stat` on cgroup v2. Prometheus has `container_cpu_cfs_throttled_periods_total`.
- **Startup:** Spring Boot's start (class loading, JIT, bean creation) is CPU-heavy, and a tight limit can turn a 20 s start into 60 s. This is one reason for a generous **startup probe** (Day 1).
- The lab's model assumes the work starts exactly at the beginning of a period and is perfectly parallel. Real timing depends on where in the period the work starts.

## 5. The Horizontal Pod Autoscaler
> **In one line:** every 15 s the HPA computes `desired = ceil(current × currentMetric / target)`, does nothing if the ratio is within 10% of 1, limits how fast it moves, and when scaling down uses the highest recommendation from the last 5 minutes.
>
> **Picture:** a restaurant manager who opens more counters as soon as the queue grows, but closes counters only after the hall has been quiet for five minutes, because customers come in waves.

**The formula** (from memory of the HPA docs):
- `desiredReplicas = ceil(currentReplicas × currentUtilization / targetUtilization)`. For example, 4 pods at 90% with a 60% target gives ceil(6.0) = **6**.
- **Tolerance:** if `|current/target − 1| ≤ 0.1`, nothing changes. 64% against 60% is a ratio of 1.067, so there is no change. 67% gives 1.117, so ceil(4 × 67 / 60) = ceil(4.47) = **5**.
- **Utilization is a percentage of the request.** A pod with no CPU request has no utilization, and the HPA reports the metric as unknown. If requests are set too low, utilization reads 300% and the HPA jumps to `maxReplicas`.
- **Several metrics** (CPU, memory, custom): the HPA computes a count for each and takes the **largest**.
- **Clamped** to `[minReplicas, maxReplicas]`. Setting `minReplicas` to 0 needs a feature gate, or KEDA.
- **Unready and starting pods:** when deciding whether to scale **up**, pods that are not ready yet count as 0% usage, so a burst of new, still-starting pods doesn't make the HPA panic again. Pods with **missing** metrics count as 100% when scaling down and 0% when scaling up. The aim is to move cautiously in both directions.

**`behavior`** (autoscaling/v2; the defaults, from memory):
- `scaleUp`: stabilisation 0 s. Policies: at most +100% **or** +4 pods per 15 s, whichever is larger (`selectPolicy: Max`).
- `scaleDown`: stabilisation 300 s, policy 100% per 15 s. So after five quiet minutes it may drop straight to the recommendation.
- You can slow scale-down further (`Percent 50 per 60 s`) or turn it off (`selectPolicy: Disabled`).

**Custom metrics for Spring Boot:** Micrometer exposes `/actuator/prometheus`. A Prometheus Adapter (or KEDA) turns a metric into a Kubernetes metric the HPA can use. Good metrics for this:
- **requests per second per pod**, for HTTP services;
- **Kafka consumer lag**, for consumers, capped by the **partition count**, because extra consumers beyond it sit idle;
- **queue depth**.

CPU is a poor metric for I/O-bound services, which wait on the database at 20% CPU while users wait too.

**HPA vs VPA:** the HPA changes the number of pods; the VPA changes their requests. Don't let both act on the same CPU or memory metric, because they fight each other. Use the VPA in "recommend only" mode to choose requests.

**HPA and the Deployment:** remove `replicas:` from the Deployment YAML once an HPA manages it. Otherwise every `kubectl apply` resets the count to the YAML's number, for example from 9 back to 3 in the middle of a peak.

## 6. Spring Boot on Kubernetes: probes, shutdown, disruptions
> **In one line:** Actuator gives you liveness and readiness endpoints. Graceful shutdown plus a short `preStop` sleep lets the pod finish in-flight requests while the Service stops sending new ones, all inside the grace period.
>
> **Picture:** a shop closing for the night. Take the "open" sign down first (readiness and endpoint removal), wait a moment for people already walking in, serve everyone inside, then lock up before the landlord's deadline (the grace period).

**What happens when a pod is deleted** (from memory; the order matters):
1. The pod is marked *Terminating*. **In parallel**, it is removed from the Service's endpoints, and the kubelet starts `preStop`.
2. Removing the endpoint takes a moment to reach every node's kube-proxy, every Ingress controller and every client that caches connections. A `preStop` sleep of 5–10 s covers that delay.
3. After `preStop`, the kubelet sends SIGTERM. With `server.shutdown: graceful`, Spring Boot stops accepting new requests and waits up to `spring.lifecycle.timeout-per-shutdown-phase` for in-flight ones. Then it closes the application context: pools, Kafka consumers and `@PreDestroy` methods.
4. If the process is still alive when `terminationGracePeriodSeconds` (counted from the start) runs out, the kubelet sends SIGKILL.
5. **So:** grace period > preStop + Spring's shutdown timeout + a margin. That is 45 > 10 + 30 in Section 7.

**Probes with Actuator:**
- `management.endpoint.health.probes.enabled: true` turns on `/actuator/health/liveness` and `/actuator/health/readiness`. These are enabled automatically when Spring Boot detects Kubernetes.
- While shutting down, Spring marks readiness as `REFUSING_TRAFFIC`.
- Readiness may include the database. Liveness never should (Day 1).
- Expose the probes on the main port. A separate management port can pass while the main connector is broken.

**PodDisruptionBudget:** `minAvailable: 2` with `minReplicas: 3` lets a node drain evict one pod at a time. A PDB equal to the replica count blocks every drain, and cluster upgrades get stuck.

**Spread:** use `topologySpreadConstraints` over zones (or `podAntiAffinity` over nodes) so that one node or zone failure doesn't take out every replica.

## 7. A production-ready set of YAML
> **In one line:** the Day 1 Deployment, plus sized resources, JVM flags, a graceful shutdown, an HPA and a PDB.
>
> **Picture:** the Day 1 car with seat belts, airbags and cruise control fitted.

`orders-prod.yaml`:

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: orders
  labels: {app: orders}
spec:
  # no "replicas:" here: the HPA owns the count, and kubectl apply would reset it
  revisionHistoryLimit: 5
  selector:
    matchLabels: {app: orders}
  strategy:
    type: RollingUpdate
    rollingUpdate: {maxSurge: 1, maxUnavailable: 0}
  template:
    metadata:
      labels: {app: orders}
    spec:
      terminationGracePeriodSeconds: 45      # > preStop sleep (10) + Spring's shutdown phase (30)
      topologySpreadConstraints:
        - maxSkew: 1
          topologyKey: topology.kubernetes.io/zone
          whenUnsatisfiable: ScheduleAnyway
          labelSelector:
            matchLabels: {app: orders}
      containers:
        - name: orders
          image: registry.example.com/orders:1.4.2
          ports:
            - {name: http, containerPort: 8080}
          env:
            - name: JAVA_TOOL_OPTIONS
              value: "-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
            - name: SPRING_PROFILES_ACTIVE
              value: "k8s"
          resources:
            requests: {cpu: "500m", memory: "1Gi"}
            limits: {memory: "1Gi"}            # memory limit = request; no CPU limit (see Section 4)
          startupProbe:
            httpGet: {path: /actuator/health/liveness, port: http}
            periodSeconds: 5
            failureThreshold: 24               # up to 120 s to start
          readinessProbe:
            httpGet: {path: /actuator/health/readiness, port: http}
            periodSeconds: 5
            failureThreshold: 3
          livenessProbe:
            httpGet: {path: /actuator/health/liveness, port: http}
            periodSeconds: 10
            timeoutSeconds: 3
            failureThreshold: 3
          lifecycle:
            preStop:
              exec: {command: ["sh", "-c", "sleep 10"]}
---
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: orders
spec:
  scaleTargetRef: {apiVersion: apps/v1, kind: Deployment, name: orders}
  minReplicas: 3
  maxReplicas: 12
  metrics:
    - type: Resource
      resource:
        name: cpu
        target: {type: Utilization, averageUtilization: 60}
  behavior:
    scaleUp:
      stabilizationWindowSeconds: 0
      policies:
        - {type: Percent, value: 100, periodSeconds: 15}
        - {type: Pods, value: 4, periodSeconds: 15}
      selectPolicy: Max
    scaleDown:
      stabilizationWindowSeconds: 300
      policies:
        - {type: Percent, value: 50, periodSeconds: 60}
---
apiVersion: policy/v1
kind: PodDisruptionBudget
metadata:
  name: orders
spec:
  minAvailable: 2
  selector:
    matchLabels: {app: orders}
```

`application-k8s.yaml` (the Spring side; with `SPRING_PROFILES_ACTIVE=k8s` it is loaded as `application-k8s.yaml` from the jar or `/config`):

```yaml
server:
  shutdown: graceful                   # stop taking new requests, finish the ones in flight
spring:
  lifecycle:
    timeout-per-shutdown-phase: 30s    # how long Spring waits for them
management:
  endpoint:
    health:
      probes:
        enabled: true                  # /actuator/health/liveness and /readiness
      group:
        readiness:
          include: "readinessState,db"   # readiness may check the database; liveness must not
  endpoints:
    web:
      exposure:
        include: "health,prometheus"
```

**Parsed and checked on the box** (`yamlcheck.py` with PyYAML 6.0.4; then the same checks on a copy with `replicas: 3` added, the grace period at 30 and `minAvailable: 3`):

```text
PASS the HPA targets this Deployment
PASS the Deployment has no replicas field (the HPA owns it)
PASS minReplicas <= maxReplicas
PASS a CPU request exists (Utilization is a % of it)
PASS memory request = memory limit
PASS MaxRAMPercentage is set from the limit
PASS every probe port is a named container port
PASS liveness and readiness use different endpoints
PASS liveness checks no database
PASS grace period 45 s > preStop + Spring shutdown = 40 s
PASS Spring graceful shutdown is on
PASS the PDB selects the pods
PASS PDB minAvailable < HPA minReplicas (a drain can proceed)
PASS scale-down waits 300 s, scale-up waits 0 s
PASS maxUnavailable 0 with maxSurge 1
15 of 15 checks passed; PyYAML 6.0.4
the trap: unquoted 30s stays a string: '30s' | unquoted 1h30m too: '1h30m' | but 1:30 becomes 90
--- the broken copy ---
PASS the HPA targets this Deployment
FAIL the Deployment has no replicas field (the HPA owns it)
PASS minReplicas <= maxReplicas
PASS a CPU request exists (Utilization is a % of it)
PASS memory request = memory limit
PASS MaxRAMPercentage is set from the limit
PASS every probe port is a named container port
PASS liveness and readiness use different endpoints
PASS liveness checks no database
FAIL grace period 30 s > preStop + Spring shutdown = 40 s
PASS Spring graceful shutdown is on
PASS the PDB selects the pods
FAIL PDB minAvailable < HPA minReplicas (a drain can proceed)
PASS scale-down waits 300 s, scale-up waits 0 s
PASS maxUnavailable 0 with maxSurge 1
12 of 15 checks passed; PyYAML 6.0.4
```

**Reading it:**
- No `replicas` field, so the HPA owns the count. `maxSurge: 1, maxUnavailable: 0` means deploys never go below the current count.
- **Memory request = limit = 1Gi**, and the heap is 60% of that, about 614 MiB, leaving about 400 MiB for non-heap memory. The pod is **Burstable** because there is no CPU limit (Section 2). Add `limits.cpu: 500m` to make it Guaranteed, at the cost of throttling.
- `ExitOnOutOfMemoryError` turns a broken heap into a clean restart.
- The startup probe allows up to 24 × 5 = 120 s to start. After that, liveness takes over.
- In the HPA, CPU at 60% of the 500m request leaves headroom for spikes while new pods start. Scale-up may add 100% or 4 pods every 15 s. Scale-down waits 5 minutes, then removes at most half the pods per minute.
- The PDB's `minAvailable: 2` is below `minReplicas: 3`, so drains can proceed.
- In the YAML trap line, `30s` stays a string (good: Spring parses it as a `Duration`), but an unquoted `1:30` becomes the number 90 in YAML 1.1 parsers like PyYAML. Quote times and durations.

## 8. The lab: HPA decisions, a traffic spike, QoS, throttling, memory budgets and back-off
> **In one line:** the numbers behind Sections 2–6, computed instead of guessed.
>
> **Picture:** a flight simulator for the decisions you would otherwise learn during an incident.

```java
import java.math.BigDecimal;
import java.util.*;

// Dev Essentials Day 2 lab: the arithmetic behind running a Spring Boot service on Kubernetes.
// HPA (formula, tolerance, limits, scale-down stabilisation, slow-starting pods), QoS classes,
// CPU throttling under a CFS quota, a JVM memory budget inside a limit, and CrashLoopBackOff delays.
// All Kubernetes and JVM rules here are from memory of their documentation, simplified; nothing ran on a cluster.
public class K8sOps {
    // ---------- HPA ----------
    // one HPA decision on the CPU metric: utilisation is % of the pods' CPU request, averaged over all pods
    static int recommend(int pods, int utilPct, int targetPct, int min, int max) {
        if (Math.abs(utilPct - targetPct) * 10 <= targetPct) return pods;                 // within the 10% tolerance: no change
        int raw = (pods * utilPct + targetPct - 1) / targetPct;                            // ceil(pods * util / target)
        return Math.max(min, Math.min(max, raw));
    }

    record Tick(int pods, int ready, int util, boolean overloaded) {}

    // simulate one HPA every 15 s tick. demand[t] = total CPU (millicores) users need at tick t.
    // new pods become ready after startTicks ticks; a pod may use up to 2x its request (its limit).
    static List<Tick> simulate(int[] demand, int request, int target, int min, int max, int startTicks, int window) {
        List<Integer> ages = new ArrayList<>(); for (int i = 0; i < min; i++) ages.add(startTicks);   // start with min ready pods
        Deque<Integer> recent = new ArrayDeque<>(); List<Tick> out = new ArrayList<>();
        for (int d : demand) {
            int p = ages.size(), ready = (int) ages.stream().filter(a -> a >= startTicks).count();
            long used = Math.min((long) d, (long) ready * 2 * request);                   // ready pods serve, capped at their limits
            int util = (int) (used * 100 / ((long) p * request));                         // unready pods count as 0% (as HPA does when scaling up)
            boolean over = d > (long) ready * 2 * request;
            out.add(new Tick(p, ready, util, over));
            int rec = recommend(p, util, target, min, max);
            recent.addLast(rec); if (recent.size() > window) recent.removeFirst();
            int next;
            if (rec > p) next = Math.min(rec, Math.max(2 * p, p + 4));                   // scale-up policy: at most double, or +4
            else if (rec < p) next = Math.min(p, Collections.max(recent));                 // scale-down: the highest recommendation in the window
            else next = p;
            next = Math.max(min, Math.min(max, next));
            for (int i = 0; i < ages.size(); i++) ages.set(i, ages.get(i) + 1);           // a tick passes
            ages.sort(Comparator.reverseOrder());                                           // oldest (ready) first
            while (ages.size() > next) ages.remove(ages.size() - 1);                       // remove the youngest (unready) first
            while (ages.size() < next) ages.add(0);
        }
        return out;
    }

    // ---------- QoS ----------
    // container spec: "cpuReq/cpuLim/memReq/memLim", "-" = not set. A missing request defaults to the limit.
    static String qos(String... containers) {
        boolean any = false, guaranteed = true;
        for (String c : containers) {
            String[] f = c.split("/");
            for (String v : f) if (!v.equals("-")) any = true;
            for (int k = 0; k < 2; k++) {
                String req = f[2 * k], lim = f[2 * k + 1];
                if (lim.equals("-")) guaranteed = false;
                else if (!req.equals("-") && qty(req).compareTo(qty(lim)) != 0) guaranteed = false;   // compare amounts, not spellings
            }
        }
        return !any ? "BestEffort" : guaranteed ? "Guaranteed" : "Burstable";
    }

    // a quantity as a number: "500m" = 0.5, "1" = 1, "1Gi" = 2^30, "1024Mi" = 2^30, "1G" = 10^9
    static BigDecimal qty(String v) {
        String[] suf = {"Ki", "Mi", "Gi", "k", "M", "G", "m"};
        BigDecimal[] mul = {BigDecimal.valueOf(1024), BigDecimal.valueOf(1L << 20), BigDecimal.valueOf(1L << 30),
            BigDecimal.valueOf(1000), BigDecimal.valueOf(1_000_000), BigDecimal.valueOf(1_000_000_000), new BigDecimal("0.001")};
        for (int i = 0; i < suf.length; i++)
            if (v.endsWith(suf[i])) return new BigDecimal(v.substring(0, v.length() - suf[i].length())).multiply(mul[i]);
        return new BigDecimal(v);
    }

    // ---------- CPU throttling ----------
    // wall-clock ms to finish workMs of CPU work spread over `threads` threads, under a CFS quota of limitMilli per 100 ms period
    static long wallMs(int limitMilli, long workMs, int threads) {
        long quota = limitMilli / 10;                                                     // ms of CPU per 100 ms period
        long perPeriod = Math.min(quota, 100L * threads);
        long full = (workMs - 1) / perPeriod, rest = workMs - full * perPeriod;          // full periods, then the rest in the last one
        return full * 100 + (rest + threads - 1) / threads;                               // the last part runs on all threads at once
    }

    // ---------- JVM memory budget ----------
    static String budget(int limitMi, int pct, int threads, int metaMi, int codeMi, int directMi) {
        int heap = limitMi * pct / 100, total = heap + metaMi + codeMi + directMi + threads / 4 + 20;   // ~256 KiB of each thread's 1 MiB stack actually touched, ~20 MiB GC/JVM misc (both assumed)
        int head = limitMi - total;
        String v = head < 0 ? "OOMKilled risk" : head * 10 < limitMi ? "tight" : "OK";
        return String.format("limit %5d Mi, MaxRAMPercentage %2d -> heap %4d Mi + metaspace %d + code %d + direct %d + %d stacks + 20 misc = %4d Mi, headroom %5d Mi: %s",
            limitMi, pct, heap, metaMi, codeMi, directMi, threads / 4, total, head, v);
    }

    // ---------- CrashLoopBackOff ----------
    // delays before each restart, given how long each run lasted; 10 s doubling to 300 s, reset after a 600 s clean run
    static List<Integer> backoff(int... runs) {
        List<Integer> out = new ArrayList<>(); int delay = 10;
        for (int r : runs) { if (r >= 600) delay = 10; out.add(delay); delay = Math.min(300, delay * 2); }
        return out;
    }

    public static void main(String[] a) {
        if (a.length > 0 && a[0].equals("dump")) { dump(); return; }
        System.out.println("== 1. HPA decisions (target 60% CPU, min 2, max 10) ==");
        int[][] cases = {{4, 90}, {4, 64}, {4, 67}, {4, 30}, {3, 200}, {10, 95}, {2, 5}};
        for (int[] c : cases)
            System.out.printf("  %2d pods at %3d%% -> %2d pods%s%n", c[0], c[1], recommend(c[0], c[1], 60, 2, 10),
                Math.abs(c[1] - 60) * 10 <= 60 ? "  (within tolerance, no change)" : "");

        System.out.println("\n== 2. A traffic spike, one line per 15 s tick (request 500m, target 60%, min 2, max 12, pods ready after 2 ticks, 20-tick window) ==");
        int[] demand = new int[44];
        for (int t = 0; t < 44; t++) demand[t] = t < 4 ? 500 : t < 16 ? 3600 : t < 18 ? 1800 : 400;
        List<Tick> run = simulate(demand, 500, 60, 2, 12, 2, 20);
        for (int t = 0; t < run.size(); t++) {
            Tick k = run.get(t);
            if (t < 22 || t > 36 || t % 4 == 0)
                System.out.printf("  t=%3ds demand %4dm  pods %2d ready %2d  util %3d%%%s%n", t * 15, demand[t], k.pods(), k.ready(), k.util(), k.overloaded() ? "  OVERLOADED" : "");
        }
        System.out.println("  the same spike with a 1-tick window (no stabilisation):");
        List<Tick> nostab = simulate(demand, 500, 60, 2, 12, 2, 1);
        StringBuilder sb = new StringBuilder("  pods per tick:");
        for (Tick k : nostab) sb.append(' ').append(k.pods());
        System.out.println(sb);
        sb = new StringBuilder("  20-tick window:");
        for (Tick k : run) sb.append(' ').append(k.pods());
        System.out.println(sb);

        System.out.println("\n== 3. QoS classes (cpuReq/cpuLim/memReq/memLim, - = not set) ==");
        String[][] pods = {{"500m/500m/1Gi/1Gi"}, {"-/500m/-/1Gi"}, {"250m/1/1Gi/1Gi"}, {"500m/-/1Gi/1Gi"}, {"-/-/-/-"}, {"500m/500m/1Gi/1Gi", "-/-/-/-"}, {"-/-/64Mi/-"}, {"1/1000m/1Gi/1024Mi"}};
        for (String[] p : pods) System.out.printf("  %-38s -> %s%n", String.join(" + ", p), qos(p));

        System.out.println("\n== 4. CPU throttling: wall time for CPU work under a limit (100 ms CFS period) ==");
        int[][] th = {{1000, 50, 1}, {1000, 150, 1}, {500, 150, 1}, {500, 200, 4}, {2000, 200, 4}, {1000, 400, 8}, {250, 30, 1}};
        for (int[] c : th)
            System.out.printf("  limit %4dm, %3d ms of CPU on %d thread(s) -> %3d ms wall (%s)%n", c[0], c[1], c[2], wallMs(c[0], c[1], c[2]),
                wallMs(c[0], c[1], c[2]) > (c[1] + c[2] - 1) / c[2] ? "throttled" : "not throttled");

        System.out.println("\n== 5. JVM memory budget inside the container limit ==");
        System.out.println("  " + budget(512, 75, 200, 120, 48, 32));
        System.out.println("  " + budget(1024, 75, 200, 120, 48, 32));
        System.out.println("  " + budget(1024, 60, 200, 120, 48, 32));
        System.out.println("  " + budget(2048, 75, 250, 130, 48, 64));
        System.out.println("  " + budget(1024, 25, 200, 120, 48, 32));

        System.out.println("\n== 6. CrashLoopBackOff: delay before each restart ==");
        System.out.println("  crashes after 5 s every time:       " + backoff(5, 5, 5, 5, 5, 5, 5, 5));
        System.out.println("  runs 700 s once, then crashes again: " + backoff(5, 5, 5, 700, 5, 5));
        int sum = 0; for (int d : backoff(5, 5, 5, 5, 5, 5, 5, 5, 5, 5)) sum += d;
        System.out.println("  10 quick crashes spend " + sum + " s waiting (" + sum / 60 + " min " + sum % 60 + " s)");
    }

    // 3,000 random HPA simulations for the independent Python check
    static void dump() {
        Random r = new Random(1302); StringBuilder sb = new StringBuilder();
        for (int s = 0; s < 3000; s++) {
            int req = 100 * (1 + r.nextInt(10)), target = 30 + r.nextInt(61), min = 1 + r.nextInt(3), max = min + r.nextInt(15);
            int start = r.nextInt(4), window = 1 + r.nextInt(25), n = 20 + r.nextInt(60);
            int[] d = new int[n]; int level = r.nextInt(3000);
            for (int t = 0; t < n; t++) { if (r.nextInt(8) == 0) level = r.nextInt(8000); d[t] = level; }
            sb.append(req).append(' ').append(target).append(' ').append(min).append(' ').append(max).append(' ').append(start).append(' ').append(window).append(" |");
            for (int x : d) sb.append(' ').append(x);
            sb.append(" |");
            for (Tick k : simulate(d, req, target, min, max, start, window)) sb.append(' ').append(k.pods()).append('/').append(k.ready()).append('/').append(k.util()).append(k.overloaded() ? "!" : "");
            sb.append('\n');
        }
        System.out.print(sb);
    }
}
```

Real output (JDK 21):

```text
== 1. HPA decisions (target 60% CPU, min 2, max 10) ==
   4 pods at  90% ->  6 pods
   4 pods at  64% ->  4 pods  (within tolerance, no change)
   4 pods at  67% ->  5 pods
   4 pods at  30% ->  2 pods
   3 pods at 200% -> 10 pods
  10 pods at  95% -> 10 pods
   2 pods at   5% ->  2 pods

== 2. A traffic spike, one line per 15 s tick (request 500m, target 60%, min 2, max 12, pods ready after 2 ticks, 20-tick window) ==
  t=  0s demand  500m  pods  2 ready  2  util  50%
  t= 15s demand  500m  pods  2 ready  2  util  50%
  t= 30s demand  500m  pods  2 ready  2  util  50%
  t= 45s demand  500m  pods  2 ready  2  util  50%
  t= 60s demand 3600m  pods  2 ready  2  util 200%  OVERLOADED
  t= 75s demand 3600m  pods  6 ready  2  util  66%  OVERLOADED
  t= 90s demand 3600m  pods  6 ready  2  util  66%  OVERLOADED
  t=105s demand 3600m  pods  6 ready  6  util 120%
  t=120s demand 3600m  pods 12 ready  6  util  60%
  t=135s demand 3600m  pods 12 ready  6  util  60%
  t=150s demand 3600m  pods 12 ready 12  util  60%
  t=165s demand 3600m  pods 12 ready 12  util  60%
  t=180s demand 3600m  pods 12 ready 12  util  60%
  t=195s demand 3600m  pods 12 ready 12  util  60%
  t=210s demand 3600m  pods 12 ready 12  util  60%
  t=225s demand 3600m  pods 12 ready 12  util  60%
  t=240s demand 1800m  pods 12 ready 12  util  30%
  t=255s demand 1800m  pods 12 ready 12  util  30%
  t=270s demand  400m  pods 12 ready 12  util   6%
  t=285s demand  400m  pods 12 ready 12  util   6%
  t=300s demand  400m  pods 12 ready 12  util   6%
  t=315s demand  400m  pods 12 ready 12  util   6%
  t=360s demand  400m  pods 12 ready 12  util   6%
  t=420s demand  400m  pods 12 ready 12  util   6%
  t=480s demand  400m  pods 12 ready 12  util   6%
  t=540s demand  400m  pods  6 ready  6  util  13%
  t=555s demand  400m  pods  6 ready  6  util  13%
  t=570s demand  400m  pods  2 ready  2  util  40%
  t=585s demand  400m  pods  2 ready  2  util  40%
  t=600s demand  400m  pods  2 ready  2  util  40%
  t=615s demand  400m  pods  2 ready  2  util  40%
  t=630s demand  400m  pods  2 ready  2  util  40%
  t=645s demand  400m  pods  2 ready  2  util  40%
  the same spike with a 1-tick window (no stabilisation):
  pods per tick: 2 2 2 2 2 6 6 6 12 12 12 12 12 12 12 12 12 6 6 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2 2
  20-tick window: 2 2 2 2 2 6 6 6 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 12 6 6 2 2 2 2 2 2

== 3. QoS classes (cpuReq/cpuLim/memReq/memLim, - = not set) ==
  500m/500m/1Gi/1Gi                      -> Guaranteed
  -/500m/-/1Gi                           -> Guaranteed
  250m/1/1Gi/1Gi                         -> Burstable
  500m/-/1Gi/1Gi                         -> Burstable
  -/-/-/-                                -> BestEffort
  500m/500m/1Gi/1Gi + -/-/-/-            -> Burstable
  -/-/64Mi/-                             -> Burstable
  1/1000m/1Gi/1024Mi                     -> Guaranteed

== 4. CPU throttling: wall time for CPU work under a limit (100 ms CFS period) ==
  limit 1000m,  50 ms of CPU on 1 thread(s) ->  50 ms wall (not throttled)
  limit 1000m, 150 ms of CPU on 1 thread(s) -> 150 ms wall (not throttled)
  limit  500m, 150 ms of CPU on 1 thread(s) -> 250 ms wall (throttled)
  limit  500m, 200 ms of CPU on 4 thread(s) -> 313 ms wall (throttled)
  limit 2000m, 200 ms of CPU on 4 thread(s) ->  50 ms wall (not throttled)
  limit 1000m, 400 ms of CPU on 8 thread(s) -> 313 ms wall (throttled)
  limit  250m,  30 ms of CPU on 1 thread(s) -> 105 ms wall (throttled)

== 5. JVM memory budget inside the container limit ==
  limit   512 Mi, MaxRAMPercentage 75 -> heap  384 Mi + metaspace 120 + code 48 + direct 32 + 50 stacks + 20 misc =  654 Mi, headroom  -142 Mi: OOMKilled risk
  limit  1024 Mi, MaxRAMPercentage 75 -> heap  768 Mi + metaspace 120 + code 48 + direct 32 + 50 stacks + 20 misc = 1038 Mi, headroom   -14 Mi: OOMKilled risk
  limit  1024 Mi, MaxRAMPercentage 60 -> heap  614 Mi + metaspace 120 + code 48 + direct 32 + 50 stacks + 20 misc =  884 Mi, headroom   140 Mi: OK
  limit  2048 Mi, MaxRAMPercentage 75 -> heap 1536 Mi + metaspace 130 + code 48 + direct 64 + 62 stacks + 20 misc = 1860 Mi, headroom   188 Mi: tight
  limit  1024 Mi, MaxRAMPercentage 25 -> heap  256 Mi + metaspace 120 + code 48 + direct 32 + 50 stacks + 20 misc =  526 Mi, headroom   498 Mi: OK

== 6. CrashLoopBackOff: delay before each restart ==
  crashes after 5 s every time:       [10, 20, 40, 80, 160, 300, 300, 300]
  runs 700 s once, then crashes again: [10, 20, 40, 10, 20, 40]
  10 quick crashes spend 1810 s waiting (30 min 10 s)
```

**What the run shows:**
- **HPA decisions:**
  - 64% is inside the tolerance, so there is no change. 67% is just outside it, so the HPA adds a pod.
  - 30% halves the count, down to the minimum of 2.
  - 200% on 3 pods asks for 10, and `maxReplicas` caps it.
  - 5% stays at `minReplicas`.
- **The spike:**
  - Demand jumps from 500m to 3,600m at t = 60 s. With 2 pods each capped at 1 CPU (its limit), the service is **overloaded for 45 s**, from t = 60 s to t = 90 s.
  - At t = 75 s, the 4 new pods are not ready, count as 0%, and pull the average down to 66%. That is inside the tolerance, so the HPA waits until they are ready (t = 105 s), sees 120%, and goes to 12 pods.
  - **Lesson:** startup time is part of your scaling speed. Keep a safety margin with the target (60%, not 90%) and a sensible `minReplicas`, or scale ahead of known peaks.
- **Scale-down:**
  - With the 20-tick (300 s) window, the 12 pods stay for **5 minutes after the traffic dropped**. Without the window, the count follows every dip.
  - The window is the guard against **flapping**: scaling down, then straight back up, paying the Spring Boot startup each time.
- **QoS:** leaving out the request gives a Guaranteed pod (the request defaults to the limit). A CPU request below its CPU limit, or no CPU limit at all (the production YAML's choice), gives Burstable. One container with no values makes the whole pod Burstable. `1` and `1000m` are the same amount.
- **Throttling:** with 500m, 150 ms of work takes 250 ms. Four threads with 200 ms of work take 313 ms where 50 ms would do. The same work with a 2-CPU limit isn't throttled at all.
- **Memory:**
  - 75% of 1Gi leaves only about 256 MiB for about 270 MiB of non-heap memory, a **risk of OOMKilled** even though the heap is fine.
  - 60% fits with 140 MiB of headroom.
  - 75% of 2Gi is "tight" (less than 10% headroom).
  - 25% (the default) wastes memory: the heap is only 256 MiB.
- **Back-off:** the delays double from 10 s to a cap of 300 s, so a pod that keeps crashing restarts only every 5 minutes. **10 quick crashes spend 30 minutes waiting.** After a clean run of 10 minutes or more, the delay resets (from memory; newer Kubernetes versions are tuning these numbers).

**The independent check** (`java K8sOps dump > /tmp/hpa.txt && python3 xcheck.py /tmp/hpa.txt`, then the test of the test):

```python
# independent check of K8sOps's HPA simulation: re-play every scenario in Python with a different pod model
# (each pod is the tick at which it becomes ready; recommendations kept in a plain list) and check the promises
import sys, math
from fractions import Fraction
bad = n = over = 0; held = 0
for line in open(sys.argv[1]):
    head, dem, got = line.strip().split(' | '); req, target, lo, hi, start, window = map(int, head.split()); dem = list(map(int, dem.split()))
    readyAt = [-start] * lo; recs = []; out = []
    for t, d in enumerate(dem):
        p = len(readyAt); ready = sum(1 for r in readyAt if t - r >= start)
        cap = ready * 2 * req; used = min(d, cap); util = math.floor(Fraction(100 * used, p * req))
        out.append(f'{p}/{ready}/{util}' + ('!' if d > cap else '')); over += d > cap
        if abs(Fraction(util, target) - 1) <= Fraction(1, 10): rec = p
        else: rec = min(hi, max(lo, math.ceil(Fraction(p * util, target))))
        recs.append(rec); win = recs[-window:]
        if rec > p: nxt = min(rec, max(2 * p, p + 4))
        elif rec < p: nxt = min(p, max(win)); held += nxt > rec
        else: nxt = p
        nxt = min(hi, max(lo, nxt))
        assert lo <= nxt <= hi and nxt <= max(2 * p, p + 4)                     # the promises: inside [min, max], scale-up policy respected
        if nxt < p: assert all(r <= nxt for r in win)                           # never below a recommendation made inside the window
        readyAt.sort()                                                          # oldest first; the youngest pods go first on scale-down
        readyAt = readyAt[:nxt] + [t + 1] * (nxt - len(readyAt))               # a pod created now has age 0 at the next tick
    bad += got.split() != out; n += 1
print(f'{bad} of {n} simulations differ; {over} overloaded ticks; scale-down held back by the window {held} times; every step stayed inside [min, max] and the scale-up policy, and never went below a recommendation still in the window')

# testtest.py
# test of the test: change one number in the Java output of 50 random lines; xcheck.py must report exactly 50
import random, subprocess, sys
R = random.Random(2); L = open(sys.argv[1]).read().split('\n')[:-1]
for i in R.sample(range(len(L)), 50):
    h, d, g = L[i].split(' | '); g = g.split(); j = R.randrange(len(g)); a, b, c = g[j].rstrip('!').split('/'); g[j] = g[j].replace(f'/{c}', f'/{int(c) + 1}', 1); L[i] = ' | '.join([h, d, ' '.join(g)])
open('/tmp/d02dump2.txt', 'w').write('\n'.join(L) + '\n')
print(subprocess.run(['python3', 'xcheck.py', '/tmp/d02dump2.txt'], capture_output=True, text=True).stdout.split(';')[0], '(50 lines were changed)')
```

Real output:

```text
0 of 3000 simulations differ; 39055 overloaded ticks; scale-down held back by the window 20692 times; every step stayed inside [min, max] and the scale-up policy, and never went below a recommendation still in the window
50 of 3000 simulations differ (50 lines were changed)
```

**The Java built-ins used, explained:**
- **`ArrayDeque` as a sliding window:** `addLast` the newest recommendation and `removeFirst` once it holds more than `window` items. `Collections.max(recent)` is O(window). A monotonic deque would make it O(1) amortised, but a window of 20 doesn't need it.
- **Integer ceiling:** `(a + b - 1) / b` for non-negative numbers, used for the HPA formula and the throttling arithmetic, with no floating point. The Python check uses `Fraction` and `math.ceil` instead, so a rounding mistake on either side would show up as a mismatch.
- **`BigDecimal.compareTo`:** compares `1` and `1000m` (0.001 × 1000 = 1.000) as equal. `equals` would say they are different, because their scales differ.
- **`(long)` casts:** `ready * 2 * request` can exceed `int` in larger scenarios, so the multiplication is done in `long`.

## 9. Troubleshooting with kubectl
> **In one line:** status, then `describe` (its events), then `logs --previous`, then metrics. Most failures name themselves in one of those four.
>
> **Picture:** a doctor's order: look at the patient, read the chart, ask what happened last night, then run the tests.

| What you see | Usually means | Next command (not run) |
|---|---|---|
| `Pending` | no node has enough free **requested** CPU/memory, or a node selector, taint, affinity or PVC doesn't match | `kubectl describe pod` → "0/6 nodes are available: 3 Insufficient memory..." |
| `ImagePullBackOff` / `ErrImagePull` | wrong image or tag, or a private registry without `imagePullSecrets` | `describe pod` (events show the pull error) |
| `CreateContainerConfigError` | a missing ConfigMap, Secret or key | `describe pod` names it |
| `CrashLoopBackOff`, exit 1 | the app failed at startup: bad config, the DB unreachable, a missing bean | `kubectl logs <pod> --previous` (the log of the run that crashed) |
| `CrashLoopBackOff`, exit 137, `OOMKilled` | above the memory **limit** | `describe pod` (Last State), then the memory budget (Section 3) |
| exit 137 without `OOMKilled` | SIGKILL from outside: liveness failed, or the grace period ran out | `describe pod` events: "Liveness probe failed" |
| exit 143 | SIGTERM, a normal shutdown | usually fine; check why it was stopped |
| `Running` but `0/1 READY` | the readiness probe fails | `describe pod` (probe events), `kubectl exec` + `curl localhost:8080/actuator/health/readiness` |
| restarts every few minutes under load | liveness timeouts during GC or throttling | the probe settings, `cpu.stat` throttling, GC logs |
| `Evicted` | the node ran out of memory or disk; BestEffort and Burstable pods go first | `kubectl get events`, `describe node` (conditions) |
| slow, but no errors | CPU throttling, too few pods, a slow downstream service | `kubectl top pod`, throttling metrics, `kubectl get hpa` |

```bash
# not run: the daily troubleshooting commands
kubectl get pods -l app=orders -o wide                 # status, restarts, node, IP
kubectl describe pod orders-7d9f-abcde                 # events at the bottom: scheduling, pulls, probes, kills
kubectl logs orders-7d9f-abcde --previous              # the log of the crashed container
kubectl logs deploy/orders -f --since=10m              # follow one pod of the Deployment
kubectl get events --sort-by=.lastTimestamp            # the namespace's recent history
kubectl top pod -l app=orders --containers             # CPU and memory now (needs metrics-server)
kubectl get hpa orders -w                              # TARGETS (current/target), MINPODS, MAXPODS, REPLICAS, watching
kubectl describe hpa orders                            # its conditions and recent scaling decisions
kubectl exec -it orders-7d9f-abcde -- sh               # a shell inside (if the image has one)
kubectl exec orders-7d9f-abcde -- jcmd 1 Thread.print  # a thread dump of the JVM (PID 1 in most images)
kubectl exec orders-7d9f-abcde -- jcmd 1 GC.heap_info
kubectl port-forward pod/orders-7d9f-abcde 8080:8080   # call the pod's actuator from your laptop
kubectl debug -it orders-7d9f-abcde --image=busybox --target=orders   # an ephemeral debug container for distroless images
kubectl rollout status deploy/orders ; kubectl rollout history deploy/orders ; kubectl rollout undo deploy/orders
```

**A runbook for "the new version is failing" (in order):**
1. `kubectl rollout status`. If users are affected, run `rollout undo` first and investigate afterwards.
2. `get pods` and `describe` for the status and events.
3. `logs --previous` for the stack trace.
4. Compare the old and new: the image, env, ConfigMap and resources (`kubectl diff -f`, or the Git diff).
5. Write down what happened and add a check (to CI or to the checklist) so it can't happen the same way again.

## 10. Common mistakes
1. **No CPU request:** HPA utilization is unknown, and the scheduler packs pods badly.
2. **Requests copied from another service:** utilization reads 300% (requests too low) or the nodes sit idle (requests too high). Size requests from real usage, for example the VPA's recommendation or the p95 of `kubectl top`.
3. **`-Xmx` equal to the memory limit**, or `MaxRAMPercentage=90`: OOMKilled with a healthy heap.
4. **A low CPU limit on a JVM:** slow starts, GC throttling and p99 spikes.
5. **Keeping `replicas:` in the YAML alongside an HPA:** `apply` resets the count during a peak.
6. **Scaling a Kafka consumer beyond its partition count:** the extra pods sit idle.
7. **Expecting the HPA to absorb a sudden spike instantly:** it reacts after metrics plus startup, typically 1–3 minutes.
8. **No graceful shutdown or `preStop`:** 502s on every deploy and scale-down.
9. **A grace period shorter than preStop + the shutdown timeout:** SIGKILL in the middle of a request.
10. **A PDB that equals the replica count:** node drains never finish.
11. **Reading only `kubectl logs` of a crash-looping pod:** you see the new, empty run. Use `--previous`.
12. **Treating exit 137 as "the app crashed":** it is a kill, either OOM or a failed liveness probe. `describe` tells you which.

## 11. Every-corner checklist
- [ ] CPU and memory requests from measured usage; a memory limit = the memory request; a CPU limit only if required, and then generous.
- [ ] `MaxRAMPercentage` (about 60–70) with the non-heap memory measured by NMT; `ExitOnOutOfMemoryError`.
- [ ] `availableProcessors` checked (log it at startup); `ActiveProcessorCount` set if needed; the GC chosen explicitly.
- [ ] HPA: a metric that tracks load (CPU for CPU-bound work; RPS or lag otherwise); a target with headroom; `minReplicas ≥ 2`; `maxReplicas` within the downstream capacity (database connections: max pods × pool size).
- [ ] No `replicas:` in the Deployment once the HPA exists.
- [ ] Startup, readiness and liveness probes from Actuator; graceful shutdown; `preStop` sleep; grace period large enough.
- [ ] PDB below `minReplicas`; spread over zones.
- [ ] Dashboards and alerts for restarts, OOMKilled, throttling, HPA at max, and pending pods.

## 12. Interview questions with answers
1. **Requests vs limits?** Requests are reserved and used for scheduling and CPU sharing. Limits are ceilings: CPU over the limit is throttled; memory over the limit gets the container killed (OOMKilled, 137).
2. **What are QoS classes?** Guaranteed (requests = limits for both CPU and memory, in every container), Burstable (anything set but not Guaranteed), BestEffort (nothing set). They set the eviction order and the OOM score.
3. **Why OOMKilled when the heap was fine?** The container limit covers the whole process: heap plus metaspace, code cache, thread stacks, direct buffers and native memory. Lower `MaxRAMPercentage` or raise the limit, and measure with NMT.
4. **Should you set CPU limits on a Java service?** Often not. Throttling hurts GC and startup. Use requests for fairness and a memory limit for safety. If CPU limits are required, set them generously and align `ActiveProcessorCount`.
5. **How does the HPA decide?** `ceil(current × metric / target)`, skipped within a 10% tolerance, the largest result over all metrics, clamped to min/max, and limited by the `behavior` policies; for scale-down, the highest recommendation of the last 300 s.
6. **Why doesn't it scale down right away?** The scale-down stabilisation window (300 s by default) prevents flapping.
7. **Why is the HPA slow during a spike?** The metrics lag, it checks only every 15 s, new pods need time to start, and unready pods count as 0%. Use headroom in the target, a higher `minReplicas`, faster startup, or scale ahead of known peaks.
8. **HPA vs VPA vs cluster autoscaler?** The HPA changes the pod count, the VPA changes the requests, and the cluster autoscaler changes the node count. The cluster autoscaler adds nodes when pods are `Pending`.
9. **How does a Spring Boot pod shut down gracefully?** It leaves the endpoints and runs preStop (a sleep) in parallel. Then SIGTERM; Spring's graceful shutdown finishes in-flight requests within its timeout and closes the context; all of it inside the grace period, or SIGKILL.
10. **What is a PDB for?** To limit voluntary disruptions (drains, upgrades): "keep at least N available". It doesn't protect against crashes or deploys.
11. **A pod is in CrashLoopBackOff: what do you do?** `describe` (the exit code and reason), `logs --previous` (the stack trace), then check config, Secrets and dependencies. Exit 137 points to memory or liveness; exit 1 to an app error. The restarts back off up to 5 minutes.
12. **How do you autoscale a Kafka consumer?** Scale on consumer lag (KEDA or a Prometheus adapter), with `maxReplicas` no higher than the partition count. Expect a rebalance at every scale event.

## 13. Scenario-based questions
1. **"After moving to Kubernetes, p99 latency doubled at the same traffic."** CPU throttling. Check `nr_throttled`, then remove or raise the CPU limit, or reduce the GC and pool threads.
2. **"Pods are OOMKilled every few hours; the heap graphs look fine."** The memory outside the heap is growing (direct buffers, threads, metaspace from class-loader leaks). Use NMT, lower the heap percentage, and look for a native leak.
3. **"The HPA is stuck at maxReplicas and the service is still slow."** The bottleneck is downstream, usually the database. More pods only add connections. Check the pool waits and slow queries, and lower `maxReplicas` to what the database can serve.
4. **"`kubectl get hpa` shows `<unknown>/60%`."** There is no CPU request, metrics-server is missing, or the pods are not ready yet.
5. **"Every Friday at 6 pm we get errors for 2 minutes."** A known peak and a slow scale-up. Pre-scale with a scheduled `minReplicas` change (a CronJob or KEDA's cron scaler), or keep more headroom.
6. **"The count goes 3 → 8 → 3 → 8 every few minutes."** Flapping. Raise the scale-down window, use a steadier metric, or set the target further from the usual load.
7. **"A deploy goes fine, but scaling down causes 502s."** Scale-down deletes pods too, so graceful shutdown and preStop apply. Check for a missing preStop, or a grace period shorter than the shutdown.
8. **"The cluster upgrade has been stuck for an hour."** A PDB with `minAvailable` equal to the replicas, or a single-replica service with `minAvailable: 1`. Change the PDB or add a replica.
9. **"A pod is `Pending`: `Insufficient cpu`, though the nodes are at 15% CPU."** Scheduling uses **requests**, not usage. The requests are too large: right-size them.
10. **"The app shows `availableProcessors() = 1` and runs Serial GC."** The CPU limit is 1 (or less). Raise it, or set `-XX:ActiveProcessorCount` and `-XX:+UseG1GC` explicitly.
11. **"After raising `maxReplicas` to 40, the database hits its connection limit."** 40 pods × a pool of 20 = 800 connections. Make the pool smaller or use a connection proxy, and set `maxReplicas` from the database's limit.
12. **"The crash-looping pod's logs are empty."** You are reading the current run. Use `--previous`, and `describe` for the exit code. If the app dies before logging, check `JAVA_TOOL_OPTIONS` and the entrypoint.

## 14. Practice tasks
**Practice:** [12 problems](day-02-practice-problems.md):
- **3 estimates:** an HPA's reaction to a spike, a JVM memory budget, GC throttling.
- **3 design questions:** right-size a service from its metrics, autoscale a Kafka consumer, a troubleshooting runbook for a bad deploy.
- **6 Java problems:** an HPA decision, scale-down stabilisation, a QoS class, CPU throttling, a JVM memory verdict, and CrashLoopBackOff delays.

## 15. Quick revision
- Request = reservation (scheduling, CPU share). Limit = ceiling (CPU throttled, memory killed with 137).
- Guaranteed (requests = limits, everything set), Burstable, BestEffort (nothing set).
- Heap = `MaxRAMPercentage` × the limit; the non-heap memory must fit in the rest. Heap OOM ≠ OOMKilled.
- A CPU limit means `limit × 100 ms` per 100 ms period; many threads use it up quickly.
- HPA: `ceil(n × cur / target)`, 10% tolerance, the largest over all metrics, clamped; scale-up fast, scale-down after 300 s.
- Startup time is part of scaling speed; unready pods count as 0%.
- Shutdown: leave the endpoints + preStop, SIGTERM, graceful drain, then SIGKILL at the grace period.
- Troubleshoot: `get` → `describe` → `logs --previous` → `top`/metrics.

**Revision plan:**
1. Today: compute the HPA's decision for 5 pods at 85% with a 60% target, and the heap for a 1.5Gi limit at 65%. Then check both with the lab.
2. Tomorrow: write the troubleshooting table in Section 9 from memory.
3. In 3 days: practice problems C2, C4 and C5 again.
4. Before your next production deploy: run through the Every-corner checklist.
