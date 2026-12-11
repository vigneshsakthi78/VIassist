# Cloud and DevOps Day 7: Kubernetes in Production

**Goal:** take a Spring Boot Deployment from "it runs" to "it survives real life": probes that tell Kubernetes the truth, CPU and memory requests and limits that schedule well and don't get the pod killed, an autoscaler that adds and removes pods sensibly, rolling updates that never drop requests, and a calm, repeatable way to debug `CrashLoopBackOff`, `OOMKilled`, `Pending` and stuck rollouts. There's no cluster here and nothing is installed, so `kubectl` commands are marked `# not run`. Probe timing, scheduling, the HPA, rollouts, termination and restart back-off are rebuilt as JDK 21 programs, and one sandbox session triages a saved `kubectl get pods` listing with real `awk`.

**Facts used today:** read on 2026-12-05 from the official Kubernetes documentation, no copies kept. Probe fields (Pod API reference): `periodSeconds` defaults to 10, `timeoutSeconds` to 1, `failureThreshold` to 3, `successThreshold` to 1 (and must be 1 for liveness and startup probes). Pods get a graceful termination period of 30 seconds by default. Restarted containers wait with an exponential back-off of 10 s, 20 s, 40 s, … capped at 300 s, and the back-off resets after a container runs for 10 minutes without trouble. The HPA computes `desiredReplicas = ceil(currentReplicas × currentMetric / desiredMetric)`, skips scaling when the ratio is within a tolerance of 0.1, and by default looks back over a 300-second stabilisation window before scaling down (none for scaling up). From the Deployment page: a rollout is reported as not progressing after `progressDeadlineSeconds` (600 by default).

## 1. Words you need today
> **In one line:** probes report a container's health, requests and limits set its CPU and memory budget, the HPA changes the replica count from metrics, and the rollout settings decide how pods are replaced; when something goes wrong, events, logs and exit codes say why.
>
> **Picture:** a hospital ward: regular check-ups (probes), a bed and meal plan per patient (requests and limits), extra staff called in at busy times (autoscaling), shift handovers done one bed at a time (rolling updates), and the patient chart that explains every incident (events and logs).

| Word | Meaning in one line | Example |
|---|---|---|
| Startup probe | "Has the app finished starting?" Other probes wait until it passes | `/actuator/health/liveness`, up to 5 minutes |
| Readiness probe | "Should this pod get traffic now?" Failing removes it from Service endpoints | `/actuator/health/readiness` |
| Liveness probe | "Is it stuck beyond repair?" Failing restarts the container | `/actuator/health/liveness` |
| Request | The CPU and memory the scheduler reserves for the container | `cpu: 500m`, `memory: 1Gi` |
| Limit | The most it may use: CPU is throttled, memory over the limit is killed | `memory: 1Gi` |
| QoS class | Guaranteed, Burstable or BestEffort, from requests and limits | decides eviction order |
| HPA | HorizontalPodAutoscaler: sets replicas from metrics | 3–20 replicas at 60% CPU |
| PDB | PodDisruptionBudget: how many pods voluntary disruptions may take down | `minAvailable: 2` |
| CrashLoopBackOff | The container keeps exiting; restarts wait longer each time | `RESTARTS 7` |
| OOMKilled | The container passed its memory limit and the kernel killed it | exit code 137 |

## 2. Probes: startup, readiness and liveness
> **In one line:** the startup probe protects slow starters, the readiness probe controls traffic, and the liveness probe restarts a stuck container; a probe fails after `failureThreshold` misses in a row, checked every `periodSeconds`, so its reaction time is roughly period × threshold.
>
> **Picture:** a theatre: the stage manager waits until the actor is in costume (startup), only sends them on stage when they're ready for the scene (readiness), and calls a doctor only if they collapse (liveness).

| Probe | Question | On failure | Typical Spring Boot target |
|---|---|---|---|
| startup | finished starting? | after the threshold: container restarted; liveness and readiness wait for it | `/actuator/health/liveness` with a big `failureThreshold` |
| readiness | can it serve traffic now? | removed from Service endpoints (not restarted) | `/actuator/health/readiness` |
| liveness | broken beyond self-repair? | container restarted | `/actuator/health/liveness` |

```yaml
          ports:
            - name: http
              containerPort: 8080
          startupProbe:
            httpGet: { path: /actuator/health/liveness, port: http }
            periodSeconds: 10
            failureThreshold: 30          # up to 300 s to start
          readinessProbe:
            httpGet: { path: /actuator/health/readiness, port: http }
            periodSeconds: 5
            failureThreshold: 3           # out of rotation within about 15 s
          livenessProbe:
            httpGet: { path: /actuator/health/liveness, port: http }
            periodSeconds: 10
            timeoutSeconds: 2
            failureThreshold: 3           # restart after about 30 s of being stuck
```

Spring Boot exposes these groups when it detects Kubernetes (or with `management.endpoint.health.probes.enabled=true`). **Liveness must stay cheap and local:** never check the database in liveness, or a database blip restarts every pod at once and turns a small outage into a big one. Readiness may include things the pod truly can't serve without, and Spring sets readiness to refusing traffic during graceful shutdown.

This program plays the classic mistake: an app that needs 45 s to start, with only a liveness probe:

```java
public class ProbeTimeline {                                                    // when does a slow starter get killed?
    static void run(String label, int startSec, boolean startupProbe, int startupThreshold) { // one configuration
        int period = 10, threshold = 3;                                         // liveness defaults: every 10 s, 3 misses
        if (startupProbe) {                                                     // the startup probe runs first
            for (int t = period, fails = 0; ; t += period) {                    // check every 10 s
                if (t >= startSec) { System.out.printf("%-30s startup probe passes at %d s, liveness starts after it%n", label, t); return; } // app is up
                if (++fails == startupThreshold) { System.out.printf("%-30s killed by the startup probe at %d s%n", label, t); return; } // gave up
            }                                                                   // end startup checks
        }                                                                       // end startup probe
        int fails = 0;                                                          // liveness misses in a row
        for (int t = period; t <= 600; t += period) {                           // liveness checks from 10 s
            if (t >= startSec) { System.out.printf("%-30s liveness passes at %d s%n", label, t); return; } // up in time
            if (++fails == threshold) { System.out.printf("%-30s restarted at %d s, before it ever started: crash loop%n", label, t); return; } // killed
        }                                                                       // end liveness checks
    }                                                                           // end run

    public static void main(String[] args) {                                    // the same 45-second app
        run("liveness only, 45 s start", 45, false, 0);                         // the mistake
        run("startup probe x30, 45 s start", 45, true, 30);                     // the fix
        run("liveness only, 25 s start", 25, false, 0);                         // a fast app gets away with it
        run("startup probe x30, 400 s start", 400, true, 30);                   // even the fix has a budget
    }                                                                           // end main
}                                                                               // end class
```

```text
liveness only, 45 s start      restarted at 30 s, before it ever started: crash loop
startup probe x30, 45 s start  startup probe passes at 50 s, liveness starts after it
liveness only, 25 s start      liveness passes at 30 s
startup probe x30, 400 s start killed by the startup probe at 300 s
```

**Dry run of "liveness only, 45 s start":**

| Check at | App up (t ≥ 45)? | Misses in a row | Result |
|---|---|---|---|
| 10 s | no | 1 | keep going |
| 20 s | no | 2 | keep going |
| 30 s | no | 3 = threshold | restart: the app never reaches 45 s |

Each restart starts the 45 seconds again, so it fails forever, and the back-off grows (section 8). The startup probe gives a generous budget (30 × 10 s = 300 s) only to startup; once it passes, the strict liveness settings apply. The old fix, a long `initialDelaySeconds` on liveness, delays failure detection for the pod's whole life and still breaks when startup gets slower.

## 3. Requests and limits
> **In one line:** the scheduler places pods by their *requests* (a reservation, not a cap); at run time a CPU limit throttles the container, while going over the memory limit gets it killed (OOMKilled, exit 137).
>
> **Picture:** booking a restaurant table: the booking (request) decides whether you get in; the kitchen may serve you more if it's quiet, but exceed the house limit on drinks (memory) and you're shown the door.

```yaml
          resources:
            requests:
              cpu: 500m                   # half a core reserved for scheduling
              memory: 1Gi
            limits:
              memory: 1Gi                 # same as the request: no surprise OOM from neighbours
              # no CPU limit: use spare CPU instead of being throttled (a common choice)
```

| | CPU | Memory |
|---|---|---|
| Request | scheduling reservation; a share of CPU under contention | scheduling reservation |
| Limit | hard cap per 100 ms period: the container is throttled (slow, not killed) | hard cap: above it the kernel kills the container (OOMKilled) |
| Unit | `1` = one core, `500m` = half a core | `Mi`, `Gi` (powers of two) |
| JVM link | `ActiveProcessorCount` from the limit (GC threads, pools) | heap = `MaxRAMPercentage` of the limit (Day 4) |

The scheduler only looks at requests. This program places pods on two nodes first-fit by CPU and memory requests (allocatable is a node's capacity minus what the system reserves):

```java
import java.util.*;                                                             // lists

public class Binpack {                                                          // scheduling by requests
    record Pod(String name, int cpuMilli, int memMi) {}                         // a pod's requests

    public static void main(String[] args) {                                    // two nodes, five pods
        String[] nodes = {"node-a", "node-b"};                                  // node names
        int[] freeCpu = {3500, 3500}, freeMem = {14336, 14336};                 // allocatable: 3.5 cores, 14 GiB each
        List<Pod> pods = List.of(new Pod("orders-1", 1000, 2048), new Pod("orders-2", 1000, 2048), // three orders pods
            new Pod("orders-3", 1000, 2048), new Pod("search-1", 2000, 8192),   // and a big search pod
            new Pod("report-1", 2000, 1024));                                   // a report job that needs 2 cores
        for (Pod p : pods) {                                                    // schedule in order
            int placed = -1;                                                    // chosen node
            for (int n = 0; n < nodes.length && placed < 0; n++)                // first node that fits
                if (freeCpu[n] >= p.cpuMilli() && freeMem[n] >= p.memMi()) placed = n; // both requests must fit
            if (placed < 0) { System.out.printf("%-9s Pending: 0/2 nodes have %dm CPU and %d Mi free%n", p.name(), p.cpuMilli(), p.memMi()); continue; } // unschedulable
            freeCpu[placed] -= p.cpuMilli(); freeMem[placed] -= p.memMi();      // reserve
            System.out.printf("%-9s -> %s (left %4dm CPU, %5d Mi)%n", p.name(), nodes[placed], freeCpu[placed], freeMem[placed]); // placement
        }                                                                       // end pods
        System.out.printf("free in total: %dm CPU, %d Mi, yet report-1 (2000m) fits on no single node%n", freeCpu[0] + freeCpu[1], freeMem[0] + freeMem[1]); // fragmentation
    }                                                                           // end main
}                                                                               // end class
```

```text
orders-1  -> node-a (left 2500m CPU, 12288 Mi)
orders-2  -> node-a (left 1500m CPU, 10240 Mi)
orders-3  -> node-a (left  500m CPU,  8192 Mi)
search-1  -> node-b (left 1500m CPU,  6144 Mi)
report-1  Pending: 0/2 nodes have 2000m CPU and 1024 Mi free
free in total: 2000m CPU, 14336 Mi, yet report-1 (2000m) fits on no single node
```

There's 2,000m of CPU free in total, but split 500m + 1,500m across the two nodes, so the 2,000m pod stays `Pending` (fragmentation). The cluster autoscaler (or Karpenter on AWS) adds a node when pods are Pending for lack of room. Requests set too high waste money; set too low, pods get crammed onto nodes and fight for CPU. Start from measured usage (p95 CPU, peak memory) plus headroom.

**CPU limits and Java:** a CPU limit of 500m means 50 ms of CPU time per 100 ms period. A JVM starting up, or running a GC burst, can use several cores; with a low limit it gets throttled and startup can take several times longer, which then trips probes. Many teams set CPU requests but no CPU limit for latency-sensitive services, and always set a memory limit.

## 4. QoS classes and eviction
> **In one line:** requests equal to limits for every resource in every container makes a pod Guaranteed; some requests make it Burstable; none makes it BestEffort; when a node runs short of memory, the kubelet evicts BestEffort first, then Burstable pods using the most above their requests.
>
> **Picture:** an overbooked flight: passengers without a ticket go first, then those who brought far more luggage than they paid for, and fully paid passengers stay on.

| QoS class | Rule | Eviction under node memory pressure |
|---|---|---|
| Guaranteed | every container has CPU and memory limits equal to its requests | last |
| Burstable | at least one request or limit set, not Guaranteed | by how far usage exceeds requests |
| BestEffort | no requests or limits at all | first |

Eviction (the node under pressure removes a pod; the ReplicaSet recreates it elsewhere) is different from OOMKilled (one container passed its own limit; it restarts in place). For important services: memory request = memory limit, and a realistic CPU request.

## 5. The Horizontal Pod Autoscaler
> **In one line:** the HPA sets replicas to `ceil(current × currentMetric ÷ target)`, does nothing when the ratio is within 10% of 1, scales up at once, and before scaling down takes the highest recommendation of the last 5 minutes so a brief dip doesn't remove pods.
>
> **Picture:** a shop manager who calls in staff the moment queues form, but waits a while after the rush before sending anyone home.

```yaml
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: orders
spec:
  scaleTargetRef: { apiVersion: apps/v1, kind: Deployment, name: orders }
  minReplicas: 3
  maxReplicas: 10
  metrics:
    - type: Resource
      resource:
        name: cpu
        target: { type: Utilization, averageUtilization: 60 }   # 60% of the CPU *request*
```

CPU utilisation is measured against the pod's **request**, so an HPA on CPU needs CPU requests set. This program feeds a load curve (in cores of demand, each pod requesting 1 core) through the HPA rules, one sample per minute:

```java
import java.util.*;                                                             // lists

public class HpaSim {                                                           // HorizontalPodAutoscaler rules
    public static void main(String[] args) {                                    // one sample per minute
        double[] load = {1.8, 1.8, 4.5, 6.0, 6.0, 3.0, 2.0, 2.0, 2.0, 2.0, 2.0, 2.0}; // CPU demand in cores
        int min = 3, max = 10, cur = 3; double target = 60;                     // HPA settings, starting replicas
        Deque<Integer> window = new ArrayDeque<>();                             // recommendations of the last 5 minutes (300 s)
        for (int t = 0; t < load.length; t++) {                                 // each minute
            double util = load[t] / cur * 100;                                  // average utilisation of the requests
            double ratio = util / target;                                       // how far from the target
            int rec = Math.abs(ratio - 1) <= 0.1 ? cur : (int) Math.ceil(cur * ratio); // tolerance, else the formula
            rec = Math.max(min, Math.min(max, rec));                            // clamp to min and max
            window.addLast(rec); if (window.size() > 5) window.removeFirst();   // keep 5 minutes of recommendations
            int next = rec > cur ? rec : Collections.max(window);               // up: now; down: the highest in the window
            System.out.printf("min %2d: load %.1f, %2d pods, util %5.1f%%, recommend %2d -> %2d pods%n", t, load[t], cur, util, rec, next); // one line
            cur = next;                                                         // apply
        }                                                                       // end minutes
    }                                                                           // end main
}                                                                               // end class
```

```text
min  0: load 1.8,  3 pods, util  60.0%, recommend  3 ->  3 pods
min  1: load 1.8,  3 pods, util  60.0%, recommend  3 ->  3 pods
min  2: load 4.5,  3 pods, util 150.0%, recommend  8 ->  8 pods
min  3: load 6.0,  8 pods, util  75.0%, recommend 10 -> 10 pods
min  4: load 6.0, 10 pods, util  60.0%, recommend 10 -> 10 pods
min  5: load 3.0, 10 pods, util  30.0%, recommend  5 -> 10 pods
min  6: load 2.0, 10 pods, util  20.0%, recommend  4 -> 10 pods
min  7: load 2.0, 10 pods, util  20.0%, recommend  4 -> 10 pods
min  8: load 2.0, 10 pods, util  20.0%, recommend  4 -> 10 pods
min  9: load 2.0, 10 pods, util  20.0%, recommend  4 ->  5 pods
min 10: load 2.0,  5 pods, util  40.0%, recommend  4 ->  4 pods
min 11: load 2.0,  4 pods, util  50.0%, recommend  4 ->  4 pods
```

**Dry run of minute 2** (3 pods, load 4.5 cores):

| Step | Working | Result |
|---|---|---|
| utilisation | 4.5 ÷ 3 × 100 | 150% |
| ratio | 150 ÷ 60 | 2.5 (outside 0.9–1.1) |
| formula | ceil(3 × 2.5) | 8 |
| clamp and direction | 3 ≤ 8 ≤ 10, and 8 > 3 | scale up to 8 at once |

The load fell to 3.0 at minute 5, but pods only came down at minute 9 (when the high recommendations had left the 5-minute window). Real HPAs also wait for metrics from new pods and ignore pods that aren't ready yet, and new pods need time to start: scale on a metric that rises *before* you're overloaded, keep `minReplicas` high enough for a sudden spike, and make startup fast. For queue-driven work, scale on queue length (KEDA or external metrics) rather than CPU.

## 6. Rolling updates with readiness
> **In one line:** during a rollout, new pods only count once they're ready, old pods are removed only while enough ready pods remain, and a new version that never gets ready leaves the rollout stuck with the old pods still serving, until `progressDeadlineSeconds` marks it failed.
>
> **Picture:** swapping the cars of a train while it runs: a new carriage is coupled and checked before an old one is uncoupled; if the new one fails inspection, the old ones keep the train running.

This program rolls 4 replicas with `maxSurge: 1` and `maxUnavailable: 0` in 10-second ticks: once with a good version that's ready 30 s after creation, once with a bad one that never gets ready:

```java
public class RolloutSim {                                                       // a Deployment rollout in 10 s ticks
    static void roll(String label, int readyAfter) {                            // readyAfter < 0: never ready
        int replicas = 4, maxTotal = replicas + 1, minReady = replicas;         // maxSurge 1, maxUnavailable 0
        int old = 4; java.util.List<Integer> created = new java.util.ArrayList<>(); // old ready pods, creation times of new pods
        System.out.println(label);                                              // heading
        for (int t = 0; t <= 600; t += 10) {                                    // up to the progress deadline
            int newReady = 0;                                                   // new pods ready by now
            for (int c : created) if (readyAfter >= 0 && t - c >= readyAfter) newReady++; // count them
            int removable = Math.max(0, old + newReady - minReady);             // old pods we can drop and keep 4 ready
            old -= Math.min(removable, old);                                    // scale the old ReplicaSet down
            while (old + created.size() < maxTotal && created.size() < replicas) created.add(t); // surge new pods
            if (t % (readyAfter < 0 ? 200 : 30) == 0 || old == 0) System.out.printf("  t=%3d s: old %d, new %d (%d ready)%n", t, old, created.size(), newReady); // progress line
            if (old == 0 && newReady == replicas) { System.out.println("  rollout complete at " + t + " s"); return; } // done
        }                                                                       // end ticks
        System.out.println("  t=600 s: ProgressDeadlineExceeded, old pods still serving: roll back"); // stuck
    }                                                                           // end roll

    public static void main(String[] args) {                                    // two versions
        roll("good version (ready after 30 s)", 30);                            // a healthy release
        roll("bad version (never ready)", -1);                                  // a broken release
    }                                                                           // end main
}                                                                               // end class
```

```text
good version (ready after 30 s)
  t=  0 s: old 4, new 1 (0 ready)
  t= 30 s: old 3, new 2 (1 ready)
  t= 60 s: old 2, new 3 (2 ready)
  t= 90 s: old 1, new 4 (3 ready)
  t=120 s: old 0, new 4 (4 ready)
  rollout complete at 120 s
bad version (never ready)
  t=  0 s: old 4, new 1 (0 ready)
  t=200 s: old 4, new 1 (0 ready)
  t=400 s: old 4, new 1 (0 ready)
  t=600 s: old 4, new 1 (0 ready)
  t=600 s: ProgressDeadlineExceeded, old pods still serving: roll back
```

With `maxUnavailable: 0`, the broken release cost nothing: users kept being served by 4 old pods while one new pod failed its readiness probe. That only works if the readiness probe really fails for a broken app. `kubectl rollout status` exits with an error after the deadline, which is what a CI/CD pipeline should check before declaring a deploy done (Day 8), followed by `kubectl rollout undo`.

## 7. Graceful termination without dropped requests
> **In one line:** when a pod is deleted, two things start at the same time: the kubelet runs the `preStop` hook and then sends SIGTERM, while the endpoint removal spreads to kube-proxy and ingress controllers; a short `preStop` sleep keeps the pod serving until no one is sending it new requests, all inside `terminationGracePeriodSeconds` (30 s by default).
>
> **Picture:** closing a shop counter: first take the "open" sign off the street map, wait until people already walking over have arrived, then lock up after serving the queue.

| Step | What happens |
|---|---|
| 1 | Pod marked Terminating; removal from EndpointSlices starts (takes a moment to reach every node and the ingress) |
| 2 | `preStop` hook runs (for example `sleep 5`) |
| 3 | SIGTERM to the container's process 1 (Java, if exec form, Day 4); Spring stops accepting new requests and finishes in-flight ones |
| 4 | after `terminationGracePeriodSeconds` from step 1, SIGKILL if still running |

```yaml
    spec:
      terminationGracePeriodSeconds: 45
      containers:
        - name: app
          lifecycle:
            preStop:
              sleep: { seconds: 5 }       # newer Kubernetes; older: exec: { command: ["sh", "-c", "sleep 5"] }
          env:
            - name: SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE
              value: 30s
```

This program counts requests that hit a pod after it stopped accepting but before traffic stopped arriving (endpoint removal takes 3 s; a request arrives every 0.5 s):

```java
public class TerminationRace {                                                  // dropped requests during pod shutdown
    static void run(double preStopSec, double drainSec, int graceSec) {         // one configuration
        double removalLag = 3.0, gap = 0.5;                                     // endpoints update after 3 s; arrivals every 0.5 s
        int failed = 0;                                                         // requests refused
        for (double t = 0; t < removalLag; t += gap)                            // traffic still arrives until removal
            if (t >= preStopSec) failed++;                                      // SIGTERM already sent: new requests refused
        double needed = preStopSec + drainSec;                                  // time until the app has exited
        System.out.printf("preStop %.0f s: %d requests refused, needs %4.1f s of a %d s grace period%s%n", // result
            preStopSec, failed, needed, graceSec, needed > graceSec ? " -> SIGKILL cuts in-flight work" : ""); // budget check
    }                                                                           // end run

    public static void main(String[] args) {                                    // three choices
        run(0, 8, 30);                                                          // no preStop
        run(2, 8, 30);                                                          // too short
        run(5, 8, 30);                                                          // longer than the removal lag
        run(5, 30, 30);                                                         // long drain: the grace period is too short
    }                                                                           // end main
}                                                                               // end class
```

```text
preStop 0 s: 6 requests refused, needs  8.0 s of a 30 s grace period
preStop 2 s: 2 requests refused, needs 10.0 s of a 30 s grace period
preStop 5 s: 0 requests refused, needs 13.0 s of a 30 s grace period
preStop 5 s: 0 requests refused, needs 35.0 s of a 30 s grace period -> SIGKILL cuts in-flight work
```

The rule: preStop sleep longer than endpoint propagation (5–10 s is common), the app's shutdown phase after that, and `terminationGracePeriodSeconds` greater than preStop plus shutdown. Spring's `server.shutdown=graceful` is the default in recent Boot versions; check `spring.lifecycle.timeout-per-shutdown-phase` fits inside the grace period.

## 8. CrashLoopBackOff
> **In one line:** a container that keeps exiting is restarted with waits of 10 s, 20 s, 40 s … up to 5 minutes; `CrashLoopBackOff` is that waiting state, not a cause; the cause is in `kubectl logs --previous`, the exit code and the pod's events.
>
> **Picture:** a car that stalls every time you start it: waiting longer between attempts doesn't fix it; the dashboard light (exit code) and the mechanic's notes (logs) do.

This program prints the restart timeline of a container that crashes 5 s after each start:

```java
public class Backoff {                                                          // kubelet restart back-off
    public static void main(String[] args) {                                    // crash 5 s after every start
        int t = 0, delay = 10, restarts = 0, runFor = 5;                        // clock, next wait, restarts so far, seconds until each crash
        StringBuilder first = new StringBuilder();                              // the first few restart times
        while (true) {                                                          // start, crash, wait, repeat
            t += runFor;                                                        // runs, then crashes
            if (t + delay > 3600) break;                                        // stop counting after one hour
            t += delay; restarts++;                                             // wait out the back-off, then restart
            if (restarts <= 8) first.append(restarts == 1 ? "" : ", ").append(t); // record early restarts
            delay = Math.min(delay * 2, 300);                                   // double, capped at 5 minutes
        }                                                                       // end loop
        System.out.println("restart times (s): " + first + ", ...");            // the pattern
        System.out.println("restarts in the first hour: " + restarts);          // total
        System.out.println("after the cap: one restart every " + (300 + runFor) + " s"); // steady state
    }                                                                           // end main
}                                                                               // end class
```

```text
restart times (s): 15, 40, 85, 170, 335, 640, 945, 1250, ...
restarts in the first hour: 15
after the cap: one restart every 305 s
```

| Clue | Likely cause | Next step |
|---|---|---|
| Exit code 1, a stack trace in `logs --previous` | app failed at startup: bad config, missing env var or Secret, DB unreachable | fix the config; check the ConfigMap and Secret names |
| Exit code 137, `Reason: OOMKilled` | memory limit too low for heap plus non-heap (Day 4) | raise the limit or lower `MaxRAMPercentage` |
| Exit code 137, not OOMKilled, probe failures in events | liveness probe killed it (too strict, or no startup probe) | add a startup probe; relax liveness |
| Exit code 0 | the process finished (wrong command, a one-shot program) | check `command`/`args`; use a Job for one-off work |
| Exit code 126 or 127 | command not executable or not found | the image's entrypoint and paths |
| `CreateContainerConfigError` (not a crash loop) | a referenced ConfigMap or Secret key doesn't exist | create it or fix the reference |

## 9. The debugging toolkit
> **In one line:** status tells you *where* it's stuck, `describe` and events tell you *why* Kubernetes is unhappy, `logs --previous` tells you why the app died, and `kubectl debug` gets you a shell next to a container that has none.
>
> **Picture:** a doctor's routine: look at the patient (status), read the chart (events), ask what happened (logs), then examine closely (debug).

| Status | Stuck where | First look |
|---|---|---|
| `Pending` | not scheduled: no node fits the requests, taints, affinity, or an unbound volume | `describe pod` events: "0/3 nodes are available: Insufficient cpu" |
| `ContainerCreating` (long) | volumes mounting, image pulling, Secrets missing | events |
| `ImagePullBackOff` / `ErrImagePull` | wrong image name or tag, or no registry access | events; registry permissions |
| `CreateContainerConfigError` | a ConfigMap or Secret (or key) it references doesn't exist | events |
| `CrashLoopBackOff` | the container keeps exiting | `logs --previous`, exit code (section 8) |
| `Running` but `0/1` ready | readiness probe failing | events; call the readiness endpoint |
| `OOMKilled` in last state | memory limit | memory graphs; limit vs heap |
| `Terminating` for a long time | finalizers, or a slow shutdown | `describe`; grace period |

```bash
# not run: there is no cluster here
kubectl get pods -n shop -l app=orders                      # status, ready count, restarts
kubectl describe pod orders-7d9f8c6b5-x2kq4 -n shop         # events, last state, exit code, probe failures
kubectl logs orders-7d9f8c6b5-x2kq4 -n shop --previous      # logs of the container that just crashed
kubectl get events -n shop --sort-by=.lastTimestamp         # everything that happened recently
kubectl top pods -n shop                                    # live CPU and memory (needs metrics-server)
kubectl rollout status deploy/orders -n shop --timeout=5m   # did the rollout finish?
kubectl debug -it orders-7d9f8c6b5-x2kq4 -n shop --image=busybox:1.36 --target=app   # ephemeral debug container
kubectl get hpa orders -n shop                              # current vs target metric, replicas
```

When a namespace has dozens of pods, filter the listing. This sandbox session saves a typical `kubectl get pods` output and finds the pods that need attention with real `awk` (anything not Running, not fully ready, or restarting a lot; recent kubectl prints restarts like `7 (2m ago)`):

```bash
# sandbox: triage a saved kubectl get pods listing
printf 'NAME                      READY   STATUS             RESTARTS      AGE\n' > pods.txt   # header line
printf 'orders-7d9f8c6b5-x2kq4    1/1     Running            0             3d\n' >> pods.txt   # healthy
printf 'orders-7d9f8c6b5-p8z2m    0/1     Running            0             40s\n' >> pods.txt  # running, not ready
printf 'payments-5c6d7b8f9-k1l2   0/1     CrashLoopBackOff   7 (2m ago)    18m\n' >> pods.txt  # crash loop
printf 'search-6f7g8h9j0-q3w4     1/1     Running            12 (1h ago)   2d\n' >> pods.txt   # restarting a lot
printf 'report-28431-abcde        0/1     Pending            0             5m\n' >> pods.txt   # not scheduled
awk 'NR > 1 { split($2, r, "/"); if ($3 != "Running" || r[1] != r[2] || $4 + 0 > 3) print $1, $2, $3, "restarts=" $4 }' pods.txt   # needs attention
```

```text
orders-7d9f8c6b5-p8z2m 0/1 Running restarts=0
payments-5c6d7b8f9-k1l2 0/1 CrashLoopBackOff restarts=7
search-6f7g8h9j0-q3w4 1/1 Running restarts=12
report-28431-abcde 0/1 Pending restarts=0
```

## 10. Disruption budgets and spreading pods
> **In one line:** a PodDisruptionBudget stops voluntary disruptions (node drains, cluster upgrades) from taking too many pods at once, and topology spread constraints keep replicas on different nodes and zones so one failure doesn't take them all.
>
> **Picture:** never letting the whole team take holiday the same week, and never seating them all in one room in case of a fire alarm.

```yaml
apiVersion: policy/v1
kind: PodDisruptionBudget
metadata:
  name: orders
spec:
  minAvailable: 2                     # a drain waits rather than go below 2 ready pods
  selector:
    matchLabels: { app: orders }
---
# in the Deployment's pod template spec:
      topologySpreadConstraints:
        - maxSkew: 1
          topologyKey: topology.kubernetes.io/zone
          whenUnsatisfiable: ScheduleAnyway
          labelSelector:
            matchLabels: { app: orders }
```

| Setting | Protects against | Watch out for |
|---|---|---|
| PDB `minAvailable` / `maxUnavailable` | drains and upgrades removing too many pods | `minAvailable` equal to replicas blocks every drain |
| Spread across zones | losing a whole availability zone | needs at least as many replicas as zones |
| Spread across nodes (or pod anti-affinity) | one node failing | `DoNotSchedule` can leave pods Pending |
| At least 2–3 replicas | everything above | one replica means every disruption is an outage |

PDBs don't protect against involuntary disruptions (a node crashing); only replicas spread across failure domains do.

## 11. Common mistakes
> **In one line:** most production Kubernetes incidents come from probes that lie or overreact, resources guessed instead of measured, shutdowns that drop requests, and rollouts nobody watches.
>
> **Picture:** a smoke alarm that goes off for toast, and stays silent for a real fire.

| Mistake | What goes wrong | Do this instead |
|---|---|---|
| Liveness probe checks the database | a database blip restarts every pod at once | liveness = the app's own health only |
| No startup probe for a slow starter | killed before it ever starts: a crash loop | a startup probe with a generous budget |
| Long `initialDelaySeconds` on liveness instead | slow failure detection for the pod's whole life | startup probe, strict liveness |
| Readiness probe identical to liveness | either restarts for things a restart can't fix, or traffic to pods that can't serve | readiness for "can serve", liveness for "stuck" |
| No requests | BestEffort pods, first evicted, bad scheduling, no CPU HPA | requests from measured usage |
| Memory limit below heap plus non-heap | OOMKilled under load (exit 137) | limit sized from Day 4's budget |
| Tight CPU limits on JVMs | throttled startup and GC, probe failures | CPU requests, no or generous CPU limits |
| HPA on CPU without CPU requests | the HPA can't compute utilisation | set requests |
| `minReplicas: 1` | every restart, drain or spike is an outage | at least 2–3, spread over zones |
| No preStop sleep | 502s during every rollout | preStop 5–10 s, graceful shutdown, grace period above both |
| PDB `minAvailable` equal to replicas | node drains and upgrades hang | leave room for at least one disruption |
| Not checking `rollout status` in CI | broken deploys reported as successful | fail the pipeline on rollout timeout, then undo |

## 12. Every-corner checklist
> **In one line:** twelve questions before a Deployment goes to production.
>
> **Picture:** a pre-flight checklist read out loud, item by item.

1. Is there a startup probe with enough budget for the slowest realistic start?
2. Does readiness reflect "can serve traffic", and does liveness check only the app itself?
3. Are probe timeouts realistic (not the 1 s default for a slow endpoint)?
4. Are CPU and memory requests based on measured usage, with memory limit = request?
5. Does the JVM heap plus non-heap fit the memory limit?
6. Is there an HPA with sensible min, max and target, and do metrics exist for it?
7. Are rollout settings (`maxSurge`, `maxUnavailable`) chosen for capacity and speed?
8. Is there a preStop sleep, graceful shutdown, and a grace period longer than both?
9. Do CI/CD steps wait for `rollout status` and roll back on failure?
10. Is there a PDB that allows at least one disruption?
11. Are replicas spread across nodes and zones?
12. Do you know the first three commands to run for Pending, CrashLoopBackOff and OOMKilled?

## 13. Interview questions with answers
> **In one line:** ten questions that keep coming up, each with a short, complete answer.
>
> **Picture:** flashcards in your pocket on the way to the interview.

1. **Liveness vs readiness vs startup probes?** Startup: has it finished starting (others wait); readiness: should it get traffic (failure removes it from endpoints); liveness: is it stuck (failure restarts it).
2. **What are the probe defaults?** Period 10 s, timeout 1 s, failure threshold 3, success threshold 1, initial delay 0.
3. **Requests vs limits?** Requests are what the scheduler reserves; limits cap usage: CPU is throttled, memory over the limit is OOMKilled.
4. **What are QoS classes?** Guaranteed (requests = limits for all), Burstable (some set), BestEffort (none); they decide eviction order under node pressure.
5. **How does the HPA decide replicas?** `ceil(current × currentMetric ÷ target)`, skipped within a 0.1 tolerance, clamped to min and max; scale-down uses the highest recommendation of a 5-minute window.
6. **What is CrashLoopBackOff?** The state of a container that keeps exiting, restarted with exponential back-off (10 s doubling to 5 minutes); the cause is in previous logs and the exit code.
7. **How do you debug a Pending pod?** `kubectl describe pod`: events say why no node fits (insufficient CPU or memory, taints, affinity, volume binding).
8. **How do you avoid dropped requests during rollouts?** Readiness probes, `maxUnavailable: 0` or low, preStop sleep, graceful shutdown, grace period long enough.
9. **What happens when a new version never becomes ready?** The rollout stalls with old pods still serving; after `progressDeadlineSeconds` (600) it's marked as failed; roll back.
10. **What does a PodDisruptionBudget do?** Limits how many pods voluntary disruptions (drains, upgrades) may take down at once.

## 14. Scenario-based questions
> **In one line:** real situations, each with the steps you'd take, in order.
>
> **Picture:** the on-call engineer's notebook of "what I did last time".

1. **A new service goes into CrashLoopBackOff only in the cluster; logs show it was still starting.** The liveness probe kills it before startup finishes. Add a startup probe (for example 30 × 10 s) and keep liveness strict.
2. **Every pod restarted at once during a 30-second database failover.** The liveness probe included the database. Remove dependencies from liveness; keep them, if at all, in readiness.
3. **Pods are OOMKilled every few hours at a 1 GiB limit.** Heap plus non-heap exceeds it, or memory leaks. Check `MaxRAMPercentage`, Native Memory Tracking, thread counts; raise the limit or reduce heap; fix leaks.
4. **p99 latency is poor although average CPU is 30%.** CPU throttling from a low CPU limit during bursts (check `container_cpu_cfs_throttled_periods_total`). Raise or remove the CPU limit; keep requests.
5. **A new pod stays Pending with "Insufficient cpu" although the cluster looks half empty.** Requests are fragmented across nodes, or requests are inflated. Right-size requests; let the cluster autoscaler add nodes.
6. **The HPA never scales although traffic doubled.** It has no CPU requests to compute utilisation, or metrics-server is missing, or `maxReplicas` is reached. `kubectl describe hpa` shows which.
7. **After a traffic spike the HPA keeps 10 pods for five minutes.** That's the default scale-down stabilisation window. Fine for cost in most cases; shorten it with `behavior.scaleDown.stabilizationWindowSeconds` if needed.
8. **Each deploy causes a handful of 502s.** Pods stop accepting before endpoints are updated. Add a preStop sleep of 5–10 s, graceful shutdown, and a grace period longer than both.
9. **A deploy "succeeded" in CI but users see errors from the new version.** CI didn't wait for rollout status and readiness passed although the app was broken. Make readiness meaningful, gate CI on `rollout status`, add smoke tests and automatic undo.
10. **A rollout hangs with one new pod not ready for ten minutes.** The new version fails readiness. Read its events and logs, `kubectl rollout undo`, fix and redeploy; old pods kept serving thanks to `maxUnavailable: 0`.
11. **A cluster upgrade is stuck draining a node.** A PDB with `minAvailable` equal to the replica count blocks eviction. Scale up first or relax the PDB to allow one disruption.
12. **All replicas went down when one zone failed.** They were all scheduled in one zone. Add topology spread constraints across zones and enough replicas.
13. **A pod shows `CreateContainerConfigError`.** It references a Secret or ConfigMap key that doesn't exist (often a typo or a different namespace). Create it or fix the reference.
14. **The app takes 2 minutes to start under a 500m CPU limit but 25 s on a laptop.** CPU throttling during JIT and class loading. Give more CPU at startup (higher limit or none), use CDS/AOT caching, and size the startup probe for the real time.

## 15. Practice tasks
> **In one line:** short exercises to do with the programs above.
>
> **Picture:** practice scales before playing a piece.

1. In `ProbeTimeline`, what's the longest startup that survives liveness-only with the defaults?
2. In `Binpack`, change `report-1` to 1,500m. Where does it go?
3. In `HpaSim`, set the load to 2.0 at minute 2 instead of 4.5. Does the HPA act (remember the tolerance)?
4. In `RolloutSim`, use `maxSurge: 2`. How long does the good rollout take?
5. In `TerminationRace`, set the removal lag to 8 s. What preStop do you need now?
6. In `Backoff`, make the container run 700 s before crashing. What happens to the delay (the reset rule isn't in the program: add it)?
7. Then do the [Day 7 practice set](day-07-practice-problems.md).

## 16. Quick revision
> **In one line:** the whole day in ten lines.
>
> **Picture:** the sticky note on your monitor.

- Startup protects slow starts; readiness controls traffic; liveness restarts stuck apps (never check dependencies).
- Probe defaults: period 10 s, timeout 1 s, failure threshold 3; reaction ≈ period × threshold.
- Requests schedule; CPU limits throttle; memory limits kill (OOMKilled, 137); set memory limit = request.
- QoS: Guaranteed, Burstable, BestEffort; evictions start with BestEffort.
- HPA: `ceil(current × metric ÷ target)`, tolerance 0.1, up at once, down after a 300 s window; CPU % of requests.
- Rollouts count only ready pods; a never-ready version stalls with old pods serving; deadline 600 s; then undo.
- Termination: endpoint removal and preStop/SIGTERM race; preStop sleep 5–10 s; grace period (30 s default) above preStop + shutdown.
- CrashLoopBackOff: 10 s doubling to 300 s, reset after 10 minutes up; read `logs --previous` and the exit code.
- Pending → describe events; ImagePullBackOff → image or registry; CreateContainerConfigError → missing ConfigMap/Secret.
- PDB for drains, spread across zones for failures, at least 2–3 replicas.

---

**Next:** [Day 7 practice set](day-07-practice-problems.md), then [Day 8: CI/CD for a Spring Boot app](day-08-ci-cd.md).
