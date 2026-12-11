# System Design Day 54: A Cluster Scheduler (container orchestration like Kubernetes or Borg: sizing 10,000 machines and 400,000 containers; why 75% CPU does not survive a zone loss; six placement strategies, where spreading left 0 machines able to take a 32-core job and packing left 157; replicas packed into one zone taking down 528 of 1,000 services against 0 when spread; preemption bringing back 400 of 400 high-priority replicas against 0; heartbeat thresholds from 51,140 false deaths a day to 0; scoring every node against a sample, timed)

**Goal:**
- Design the system that decides which machine runs each container, keeps the desired number running through failures and deploys, and shares a fleet between teams: the Kubernetes, Borg, Nomad and Mesos family.
- Know the choices that matter: **how a container is placed** (filter, then score: pack, spread, balance), **how failures are contained** (zones, racks, spread constraints), **how failures are detected** (heartbeats and timeouts), **who wins when capacity runs out** (priorities, preemption, quotas), **how the control plane converges** (desired state and reconciliation loops), and **how fast the scheduler must be** (scoring a sample instead of every node).
- Ready for: "Design Kubernetes", "Design a job scheduler for a data centre", "How do you place containers on machines?", "How do you survive a zone failure?", "What happens when a node stops sending heartbeats?", "How do priorities and preemption work?", "How does the scheduler scale to 10,000 nodes?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Fleet sizes, container sizes and rates are assumptions. The placement, failure and scoring programs are small simulations I wrote to show the mechanisms; they are not Kubernetes or Borg code, and what I say about those systems is as I know them. None of them was run.
- `SchedEstimates`, `Placement` and `FailureDomains` print the same output every run; each gave the same md5 on 7 runs. Their container streams, sampling and heartbeat losses come from seeded random generators.
- `SchedCost` measures real time; its ranges come from 7 runs (6 before the build plus the one pasted). Its placement counts, fallbacks and empty machines were the same in all 7 runs, because its random choices are seeded too.
- **Things I changed after a run:**
  - My first `SchedEstimates` said one thread scoring every node (50 placements/s) was "below the deploy rate"; it is just above the 44.4/s a big deploy needs. The note now says so.
  - My first container mix asked for about 1 core per 2.65 GB, while the machines have 1 core per 4 GB, so every strategy ran out of CPU at 99.7% and the strategies barely differed. I changed the mix to about 1 core per 4.3 GB (more memory-heavy caches), close to the machines' shape, which is where placement matters.
  - My first preemption experiment printed "restored 400 of 400" from arithmetic, not from a simulation. It now actually reschedules each displaced replica, onto a free slot or by evicting one batch task, and counts what happened.
- **Three things a run showed me:**
  - **Spreading and packing optimise different failures.** Packing replicas onto the fullest machines put every replica of 528 of 1,000 services in one zone; spreading across zones and racks meant no single rack or zone took a majority of any service. But spreading left 0 machines able to take a 32-core job at 60% full, against 157 when packing.
  - **Priorities need preemption.** With the cluster full of batch work, a zone failure displaced 400 high-priority replicas: 0 came back without preemption, 400 with it (400 batch tasks evicted).
  - **A full scan was cheaper than I assumed, and a sample was still 8.2–8.3x faster:** 55.29–56.01 µs per placement for 10,000 nodes against 6.65–6.84 µs for a 5% sample, with the same number of containers placed.
- Builds on system design [Day 2](day-02-scalability-basics.md) (scaling), [Day 19](day-19-distributed-job-scheduler.md) (job scheduling: when to run; today is where to run), [Day 24](day-24-distributed-key-value-store.md) (the replicated store for cluster state), [Day 38](day-38-distributed-lock-leader-election.md) (leader election for the scheduler and controllers), [Day 51](day-51-load-balancer.md) (health checks); backend [Day 26](../backend/day-26-performance-pools-virtual-threads.md) (sizing), [Day 21](../backend/day-21-docker-deploy.md) (containers).

---

## 1. The problem
> **In one line:** thousands of teams want to run containers, and one system must decide which machine runs each, keep the right number running when machines die, and roll out new versions without downtime.
>
> **Picture:** a port's harbour master with a huge yard of berths: ships (containers) of different sizes arrive all day, each needs a berth with enough length and depth, some must not dock next to each other, and when a pier collapses its ships must be moved at once.

- **Place:** run a container on a machine with enough CPU, memory (and GPU, disk, ports) for it, respecting constraints (zone, hardware, "not next to that one").
- **Keep running:** if a container or machine dies, start a replacement elsewhere.
- **Change safely:** roll out new versions gradually, stop if they fail, and never take too many replicas down at once.
- **Share fairly:** teams have quotas; production beats batch when space runs out.
- **Use the fleet well:** machines are expensive; idle and stranded capacity is waste.

## 2. Key definitions
- **Node:** one machine (VM or physical) that runs containers, with an agent (Kubernetes's kubelet, Borg's Borglet, as I know them).
- **Pod / task / container:** the unit that is placed; it declares **requests** (what it is guaranteed) and maybe **limits** (what it may use).
- **Desired state:** what should run ("6 replicas of checkout v42"), stored in the control plane's database.
- **Controller / reconciliation loop:** a process that compares desired state with actual state and acts to close the gap, forever.
- **Scheduler:** the component that picks a node for each unplaced pod: **filter** (which nodes can take it) then **score** (which is best).
- **Bin packing:** fitting items of several sizes into bins; with two resources (CPU and memory) it is a 2-dimensional version, hard to solve exactly, so schedulers use heuristics.
- **Stranded capacity:** free CPU on a machine with no free memory (or the reverse); it exists but no container can use it.
- **Failure domain:** a set of machines that can fail together: a rack (one power supply or switch), a zone (a building or data centre).
- **Spread constraint / anti-affinity:** rules that keep replicas apart (different machines, racks, zones).
- **Priority and preemption:** higher-priority pods may evict lower-priority ones when there is no room.
- **Quota:** the most a team may request in total.
- **Disruption budget:** how many replicas of a service may be down at once for voluntary changes (deploys, maintenance).

## 3. Step 1: requirements
> **In one line:** agree on the scale, the guarantees and what is out of scope.
>
> **Picture:** the harbour's rule book, agreed before the first ship arrives.

**Functional:**
- Submit a workload (a service with N replicas, a batch job, a cron job) with resource requests and constraints; scale it; update it; delete it.
- Place every pod on a node that fits and satisfies its constraints, or keep it pending with a reason.
- Replace pods that die and pods on nodes that die.
- Roll out new versions with a disruption budget, pause on failures, roll back.
- Priorities, preemption and per-team quotas.
- See what runs where and why a pod is pending.

**Non-functional:**
- **Scale:** 10,000 nodes and 400,000 running containers per cluster (sized below).
- **Placement latency:** a pod placed within a second when there is room; bursts of tens of thousands after a zone failure handled in minutes.
- **Availability:** the control plane survives the loss of any one server or zone; running containers keep running even if the control plane is down.
- **Efficiency:** high utilisation, little stranded capacity, but enough headroom to survive a zone loss.

**Out of scope:** building container images, the network and storage plugins themselves, service discovery beyond a mention.

## 4. Step 2: estimates
> **In one line:** turn "10,000 machines" into placements per second, heartbeat load, state size, scoring cost and failure rates.
>
> **Picture:** counting berths, ships per hour and how many ships a collapsed pier would strand.

```java
public class SchedEstimates {                                                   // sizing a cluster scheduler: every input below is an assumption
    static void row(String what, String value, String how) { System.out.printf("%-44s %-22s %s%n", what, value, how); }
    public static void main(String[] a) {
        long machines = 10_000, cores = 64, memGb = 256;                        // the fleet
        long containers = 400_000; double avgCores = 1.2, avgMemGb = 4.5;        // what runs on it
        System.out.println("assumptions: 10,000 machines of 64 cores and 256 GB; 400,000 running containers averaging 1.2 cores and 4.5 GB");
        System.out.println("             containers live 3 days on average; deploys replace 10% of them in a 15-minute window at peak");
        System.out.println("             heartbeats every 10 s, 4 KB each; 2 KB per container spec; scoring one node takes 2 us");
        System.out.println();
        double cpuUse = containers * avgCores / (machines * cores), memUse = containers * avgMemGb / (machines * memGb);
        row("requested CPU / fleet CPU", String.format("%.1f%%", 100 * cpuUse), "400,000 x 1.2 / (10,000 x 64)");
        row("requested memory / fleet memory", String.format("%.1f%%", 100 * memUse), "400,000 x 4.5 / (10,000 x 256)");
        row("containers per machine", String.format("%.0f", (double) containers / machines), "400,000 / 10,000");
        double steadyPerSec = containers / (3 * 86_400.0);                       // Little's law: arrivals = open / lifetime
        row("steady placements/s", String.format("%.2f", steadyPerSec), "400,000 / (3 days x 86,400 s)");
        double deployPerSec = containers * 0.10 / (15 * 60.0);
        row("placements/s during a big deploy", String.format("%.1f", deployPerSec), "40,000 replaced in 900 s");
        long hbPerSec = machines / 10;
        row("heartbeats/s", String.format("%,d", hbPerSec), "10,000 machines / 10 s");
        row("heartbeat bandwidth", String.format("%.1f MB/s", hbPerSec * 4.0 / 1000), "1,000/s x 4 KB");
        row("cluster state (container specs)", String.format("%.1f GB", containers * 2.0 / 1e6), "400,000 x 2 KB: fits in memory");
        double scoreAllMs = machines * 2 / 1000.0;
        row("scoring every node, per placement", String.format("%.0f ms", scoreAllMs), "10,000 x 2 us");
        row("placements/s, one thread, score all", String.format("%.0f", 1000 / scoreAllMs), "barely above the 44.4 a deploy needs");
        row("placements/s, score a 5% sample", String.format("%,.0f", 1000 / (scoreAllMs * 0.05)), "500 nodes x 2 us = 1 ms");
        double mtbfDays = 3 * 365, failPerDay = machines / mtbfDays;
        row("machine failures/day (MTBF 3 years)", String.format("%.1f", failPerDay), "10,000 / 1,095 days");
        row("containers to reschedule per failure", String.format("%.0f", (double) containers / machines), "one machine's share");
        row("one rack (40 machines) failing", String.format("%,d containers", 40 * containers / machines), "at once: the scheduler's burst");
        row("one zone (1/3 of the fleet) failing", String.format("%,d containers", containers / 3), "needs spare capacity elsewhere");
        double afterZone = cpuUse * 3 / 2;
        row("CPU requested / remaining after a zone loss", String.format("%.1f%%", 100 * afterZone), "above 100%: the lost zone's work does not fit");
        row("highest CPU use that survives a zone loss", String.format("%.1f%%", 100 * 2 / 3.0), "2 of 3 zones must hold everything");
        row("machines to add to survive a zone loss", String.format("%,.0f", Math.ceil(machines * (cpuUse / (2 / 3.0)) - machines)), "10,000 x 75% / 66.7% - 10,000");
    }
}
```

Real output (JDK 21):

```text
assumptions: 10,000 machines of 64 cores and 256 GB; 400,000 running containers averaging 1.2 cores and 4.5 GB
             containers live 3 days on average; deploys replace 10% of them in a 15-minute window at peak
             heartbeats every 10 s, 4 KB each; 2 KB per container spec; scoring one node takes 2 us

requested CPU / fleet CPU                    75.0%                  400,000 x 1.2 / (10,000 x 64)
requested memory / fleet memory              70.3%                  400,000 x 4.5 / (10,000 x 256)
containers per machine                       40                     400,000 / 10,000
steady placements/s                          1.54                   400,000 / (3 days x 86,400 s)
placements/s during a big deploy             44.4                   40,000 replaced in 900 s
heartbeats/s                                 1,000                  10,000 machines / 10 s
heartbeat bandwidth                          4.0 MB/s               1,000/s x 4 KB
cluster state (container specs)              0.8 GB                 400,000 x 2 KB: fits in memory
scoring every node, per placement            20 ms                  10,000 x 2 us
placements/s, one thread, score all          50                     barely above the 44.4 a deploy needs
placements/s, score a 5% sample              1,000                  500 nodes x 2 us = 1 ms
machine failures/day (MTBF 3 years)          9.1                    10,000 / 1,095 days
containers to reschedule per failure         40                     one machine's share
one rack (40 machines) failing               1,600 containers       at once: the scheduler's burst
one zone (1/3 of the fleet) failing          133,333 containers     needs spare capacity elsewhere
CPU requested / remaining after a zone loss  112.5%                 above 100%: the lost zone's work does not fit
highest CPU use that survives a zone loss    66.7%                  2 of 3 zones must hold everything
machines to add to survive a zone loss       1,250                  10,000 x 75% / 66.7% - 10,000
```

- **The steady rate is tiny; bursts size the scheduler:** containers living 3 days need only 1.54 placements/s, but a big deploy needs 44.4/s and a rack failure 1,600 placements at once. A zone failure displaces 133,333 containers.
- **State fits in memory:** 0.8 GB of container specs. The control plane can keep the whole cluster in memory and use a replicated store (etcd for Kubernetes, as I know it) as the durable copy.
- **Heartbeats are modest:** 1,000/s and 4 MB/s for 10,000 nodes every 10 s.
- **Scoring every node is the scheduler's cost:** at an assumed 2 µs per node (filter and score plugins), 20 ms per placement, 50/s on one thread: just enough for a deploy, not for a zone failure. Scoring a 5% sample gives 1,000/s. In section 10 my own scoring function was much cheaper than 2 µs per node, but real plugins do more.
- **The headroom number:** at 75% CPU requested, losing one of three zones needs 112.5% of what is left. To survive a zone loss, requests must stay under 66.7% of the fleet, or you add 1,250 machines (or accept that low-priority work will not come back; section 11).

## 5. Step 3: the API
> **In one line:** a declarative API: clients write the desired state; controllers make it true.
>
> **Picture:** the harbour's order book: you write "keep 6 ships of this kind docked", not "dock this ship at berth 14".

```text
PUT  /namespaces/{ns}/deployments/{name}     desired state: image, replicas, requests, constraints, priority
GET  /namespaces/{ns}/pods?watch=true&resourceVersion=N   a stream of changes after version N
POST /namespaces/{ns}/pods/{name}/binding    scheduler only: bind a pod to a node
PUT  /nodes/{node}/status                    node agent: heartbeat, capacity, running pods
POST /namespaces/{ns}/pods/{name}/eviction   evict, honouring the disruption budget
GET  /namespaces/{ns}/pods/{name}/events     why it is pending, preempted, restarted
```

- **Declarative and idempotent:** a client can resend the same desired state safely; the API stores it with a version number.
- **Watch, not poll:** controllers, schedulers and agents subscribe to changes after a version and keep a local cache, as Kubernetes's informers do, as I know it.
- **Optimistic concurrency:** every update carries the version it read; a stale write is rejected and retried, so two controllers never silently overwrite each other.
- **Binding is a separate step:** the scheduler only writes "pod P goes to node N"; the node's agent sees it and starts the container.

## 6. Step 4: the data model
> **In one line:** a versioned key-value store of objects (nodes, pods, workloads), each with a desired part and an observed part.
>
> **Picture:** one index card per berth and per ship, with "what should be" on the front and "what is" on the back.

| Object | Key fields | Written by |
|---|---|---|
| Workload (deployment, job) | name, image, replicas, requests, constraints, priority, version | users, CI |
| Pod | workload, requests, priority, node (empty until bound), phase, conditions | controllers (create), scheduler (node), agent (phase) |
| Node | capacity, allocatable, labels (zone, rack, hardware), taints, last heartbeat, conditions | agent, node controller |
| Quota | team, CPU and memory allowed, used | admins, admission |
| Disruption budget | selector, max unavailable | service owners |

- **One replicated store** (Raft-based, Day 38) holds every object with a global version number; the API servers are stateless in front of it.
- **Desired and observed are separate fields,** so a controller can see both and close the gap.
- **The scheduler's view is a cache** built from the watch stream, plus its own "assumed" placements not yet confirmed.

## 7. Step 5: the high-level design
> **In one line:** an API server over a replicated store; a scheduler and many controllers watching it; an agent on every node; nothing talks to anything except through the API.
>
> **Picture:** the harbour office with one big order book; clerks (controllers) each watch one kind of entry; the berth master (scheduler) assigns berths; a foreman on every pier (agent) does the docking and reports back.

```text
 users / CI ──► API servers (stateless, many) ◄──► replicated store (3 or 5 members, Raft)
                    ▲      ▲            ▲
          watch +   │      │ watch +    │ watch + status
          bind      │      │ create     │
              scheduler  controllers   node agents (one per machine) ──► container runtime
             (leader +   (deployment,     heartbeat every 10 s
              standbys)   node, job...)
```

- **Flow for a new deployment:** the user writes the desired state → the deployment controller creates 6 pods (no node yet) → the scheduler sees unplaced pods, filters and scores nodes, writes a binding → each node's agent sees its new pod and starts it → it reports "running".
- **Flow for a dead node:** heartbeats stop → after a timeout the node controller marks the node not ready → after a further grace period it evicts its pods → the workload controller sees too few running and creates replacements → the scheduler places them.
- **Everything is a loop:** if any step fails or a message is lost, the next pass of the loop sees the gap again and retries. That is why the system converges without a central coordinator.
- **Leader election** (Day 38) for the scheduler and each controller: one active, standbys ready.

## 8. Deep dive: placing containers
> **In one line:** filter the nodes that fit, then score them; packing keeps whole machines free, spreading keeps load even, balancing CPU against memory leaves less stranded.
>
> **Picture:** parking cars of different sizes: fill one row tightly and keep whole rows free for coaches, or spread cars evenly so every row has space for a car but none for a coach.

```java
import java.util.*;
public class Placement {                                                        // bin-packing strategies on a 2-resource cluster (deterministic: seeded)
    static final int MACHINES = 500, CPU = 64_000, MEM = 256_000;               // millicores and MB
    static final int[][] KINDS = {{2_000, 4_000}, {1_000, 32_000}, {8_000, 8_000}, {500, 1_000}};   // web, cache (memory-heavy), batch (CPU-heavy), small
    static final String[] KIND_NAMES = {"web 2c/4G", "cache 1c/32G", "batch 8c/8G", "small 0.5c/1G"};
    static final double[] MIX = {0.30, 0.25, 0.20, 0.25};
    interface Strategy { int pick(int[] cpuFree, int[] memFree, int c, int m, Random r); }
    static boolean fits(int[] cf, int[] mf, int i, int c, int m) { return cf[i] >= c && mf[i] >= m; }
    static double used(int[] cf, int[] mf, int i, int c, int m) { return ((CPU - cf[i] + c) / (double) CPU + (MEM - mf[i] + m) / (double) MEM) / 2; }   // average allocated fraction after placing
    static double imbalance(int[] cf, int[] mf, int i, int c, int m) { return Math.abs((CPU - cf[i] + c) / (double) CPU - (MEM - mf[i] + m) / (double) MEM); }
    static int best(int[] cf, int[] mf, int c, int m, int[] candidates, Comparator<Integer> better) {
        int pick = -1; for (int i : candidates) if (fits(cf, mf, i, c, m) && (pick < 0 || better.compare(i, pick) < 0)) pick = i; return pick;
    }
    static int[] all() { int[] x = new int[MACHINES]; for (int i = 0; i < MACHINES; i++) x[i] = i; return x; }
    static int[] sample(Random r, int k) { int[] x = new int[k]; for (int i = 0; i < k; i++) x[i] = r.nextInt(MACHINES); return x; }
    static final String[] NAMES = {"first fit", "spread (least allocated)", "pack (most allocated)", "pack + balance cpu/memory", "pack, 5% random sample", "pack, best of 2 random"};
    static Strategy strategy(int s) {
        return switch (s) {
            case 0 -> (cf, mf, c, m, r) -> { for (int i = 0; i < MACHINES; i++) if (fits(cf, mf, i, c, m)) return i; return -1; };
            case 1 -> (cf, mf, c, m, r) -> best(cf, mf, c, m, all(), Comparator.comparingDouble(i -> used(cf, mf, i, c, m)));
            case 2 -> (cf, mf, c, m, r) -> best(cf, mf, c, m, all(), Comparator.comparingDouble(i -> -used(cf, mf, i, c, m)));
            case 3 -> (cf, mf, c, m, r) -> best(cf, mf, c, m, all(), Comparator.comparingDouble(i -> imbalance(cf, mf, i, c, m) - used(cf, mf, i, c, m)));
            case 4 -> (cf, mf, c, m, r) -> { int p = best(cf, mf, c, m, sample(r, MACHINES / 20), Comparator.comparingDouble(i -> -used(cf, mf, i, c, m))); return p >= 0 ? p : best(cf, mf, c, m, all(), Comparator.comparingDouble(i -> -used(cf, mf, i, c, m))); };
            default -> (cf, mf, c, m, r) -> { int p = best(cf, mf, c, m, sample(r, 2), Comparator.comparingDouble(i -> -used(cf, mf, i, c, m))); return p >= 0 ? p : best(cf, mf, c, m, all(), Comparator.comparingDouble(i -> -used(cf, mf, i, c, m))); };
        };
    }
    static int kind(Random r) { double x = r.nextDouble(), acc = 0; for (int k = 0; k < KINDS.length; k++) { acc += MIX[k]; if (x < acc) return k; } return KINDS.length - 1; }
    public static void main(String[] a) {
        System.out.printf("cluster: %d machines x 64 cores / 256 GB; containers: %s (mix 30/25/20/25%%)%n", MACHINES, String.join(", ", KIND_NAMES));
        System.out.println("A. place containers from the same seeded stream until the first one that fits nowhere:");
        System.out.printf("  %-27s %9s %7s %7s %14s %14s  %s%n", "strategy", "placed", "cpu", "memory", "stranded cpu", "stranded mem", "first rejected");
        for (int s = 0; s < NAMES.length; s++) {
            int[] cf = new int[MACHINES], mf = new int[MACHINES]; Arrays.fill(cf, CPU); Arrays.fill(mf, MEM);
            Random stream = new Random(54), r = new Random(7); Strategy st = strategy(s); int placed = 0, rejected; long cpuUsed = 0, memUsed = 0;
            while (true) {
                int k = kind(stream), c = KINDS[k][0], m = KINDS[k][1], i = st.pick(cf, mf, c, m, r);
                if (i < 0) { rejected = k; break; }
                cf[i] -= c; mf[i] -= m; placed++; cpuUsed += c; memUsed += m;
            }
            long strandedCpu = 0, strandedMem = 0;                               // free on one resource, unusable for lack of the other
            for (int i = 0; i < MACHINES; i++) { if (mf[i] < 1_000) strandedCpu += cf[i]; if (cf[i] < 500) strandedMem += mf[i]; }
            System.out.printf("  %-27s %,9d %6.1f%% %6.1f%% %10.1f cores %9.1f GB  %s%n", NAMES[s], placed, 100.0 * cpuUsed / ((long) CPU * MACHINES), 100.0 * memUsed / ((long) MEM * MACHINES), strandedCpu / 1000.0, strandedMem / 1000.0, KIND_NAMES[rejected]);
        }
        System.out.println("B. fill to 60% of CPU from the same stream, then ask: how many machines are empty, and how many could take a 32-core / 128 GB job?");
        for (int s = 0; s < NAMES.length; s++) {
            int[] cf = new int[MACHINES], mf = new int[MACHINES]; Arrays.fill(cf, CPU); Arrays.fill(mf, MEM);
            Random stream = new Random(54), r = new Random(7); Strategy st = strategy(s); long cpuUsed = 0, target = (long) (0.6 * CPU * MACHINES);
            while (cpuUsed < target) { int k = kind(stream), i = st.pick(cf, mf, KINDS[k][0], KINDS[k][1], r); if (i < 0) break; cf[i] -= KINDS[k][0]; mf[i] -= KINDS[k][1]; cpuUsed += KINDS[k][0]; }
            int empty = 0, bigFits = 0; for (int i = 0; i < MACHINES; i++) { if (cf[i] == CPU && mf[i] == MEM) empty++; if (cf[i] >= 32_000 && mf[i] >= 128_000) bigFits++; }
            System.out.printf("  %-27s empty machines %3d   machines that fit the big job %3d%n", NAMES[s], empty, bigFits);
        }
    }
}
```

Real output (JDK 21):

```text
cluster: 500 machines x 64 cores / 256 GB; containers: web 2c/4G, cache 1c/32G, batch 8c/8G, small 0.5c/1G (mix 30/25/20/25%)
A. place containers from the same seeded stream until the first one that fits nowhere:
  strategy                       placed     cpu  memory   stranded cpu   stranded mem  first rejected
  first fit                      10,788   87.3%   92.6%     4030.0 cores    9492.0 GB  cache 1c/32G
  spread (least allocated)       10,799   87.3%   92.7%     1652.0 cores    4636.0 GB  batch 8c/8G
  pack (most allocated)          10,788   87.3%   92.6%     4030.0 cores    9492.0 GB  cache 1c/32G
  pack + balance cpu/memory      10,980   88.9%   94.1%     3463.0 cores    7508.0 GB  cache 1c/32G
  pack, 5% random sample         10,916   88.3%   93.6%     3665.0 cores    8078.0 GB  batch 8c/8G
  pack, best of 2 random         10,972   88.8%   94.1%     3157.0 cores    7372.0 GB  batch 8c/8G
B. fill to 60% of CPU from the same stream, then ask: how many machines are empty, and how many could take a 32-core / 128 GB job?
  first fit                   empty machines 156   machines that fit the big job 157
  spread (least allocated)    empty machines   0   machines that fit the big job   0
  pack (most allocated)       empty machines 156   machines that fit the big job 157
  pack + balance cpu/memory   empty machines 128   machines that fit the big job 168
  pack, 5% random sample      empty machines 120   machines that fit the big job 165
  pack, best of 2 random      empty machines   2   machines that fit the big job 155
```

What the run shows:
- **A. Until the first rejection,** the strategies placed between 10,788 and 10,980 containers, with 87.3–88.9% of CPU and 92.6–94.1% of memory requested. Balancing CPU against memory placed the most (10,980), and the best of 2 random nodes did nearly as well (10,972). "Stranded" here means free cores on machines with under 1 GB of memory left, and free memory on machines with under half a core left.
- **First fit and pack gave identical results.** On identical machines, first fit fills machine 0, then machine 1, which is packing. They would differ with machines of different sizes.
- **B. At 60% of CPU,** packing left 156 machines completely empty and 157 able to take a 32-core / 128 GB job; spreading left 0 empty and 0 able to take it. That is the real cost of spreading: big jobs can't be placed although the total free space is huge. Empty machines are also what a cluster autoscaler can turn off.
- **The best of 2 random choices** placed well (A) but left only 2 machines empty (B): two random candidates rarely include an empty machine to keep empty.
- **Real schedulers mix several scores** with weights (Kubernetes scores fit, balance, spread and affinity, as I know it), and filter first on hard constraints (resources, taints, node selectors, ports).

## 9. Deep dive: failure domains, preemption and detecting dead machines
> **In one line:** spread replicas across racks and zones, let important work evict unimportant work when space runs out, and declare a machine dead only after several missed heartbeats.
>
> **Picture:** not storing all the spare tyres in one garage; letting the ambulance take the parking space; not calling a missing ship lost after one late radio check.

```java
import java.util.*;
public class FailureDomains {                                                   // where replicas land decides what a rack or zone failure takes down (deterministic: seeded)
    static final int ZONES = 3, RACKS = 10, PER_RACK = 20, MACHINES = ZONES * RACKS * PER_RACK, SLOTS = 16;
    static final int SERVICES = 1000, REPLICAS = 6;
    static int zone(int m) { return m / (RACKS * PER_RACK); } static int rack(int m) { return m / PER_RACK; }
    // place every service's replicas; returns machine per replica. Both designs keep replicas of one service on different machines.
    static int[][] place(boolean spread, int[] free) {
        int[][] where = new int[SERVICES][REPLICAS];
        for (int s = 0; s < SERVICES; s++) {
            int[] perZone = new int[ZONES], perRack = new int[ZONES * RACKS]; Set<Integer> used = new HashSet<>();
            for (int r = 0; r < REPLICAS; r++) {
                int pick = -1;
                for (int m = 0; m < MACHINES; m++) {
                    if (free[m] == 0 || used.contains(m)) continue;
                    if (pick < 0) { pick = m; continue; }
                    if (spread) {                                               // fewest of this service in the zone, then in the rack, then the fullest machine
                        int c = Integer.compare(perZone[zone(m)], perZone[zone(pick)]); if (c == 0) c = Integer.compare(perRack[rack(m)], perRack[rack(pick)]); if (c == 0) c = Integer.compare(free[m], free[pick]);
                        if (c < 0) pick = m;
                    } else if (free[m] < free[pick]) pick = m;                  // pack: the fullest machine with room
                }
                where[s][r] = pick; free[pick]--; used.add(pick); perZone[zone(pick)]++; perRack[rack(pick)]++;
            }
        }
        return where;
    }
    static String outage(int[][] where, boolean byZone) {
        int domains = byZone ? ZONES : ZONES * RACKS, worstMajority = 0, worstAll = 0; long sumMajority = 0;
        for (int d = 0; d < domains; d++) {
            int majority = 0, all = 0;
            for (int[] w : where) { int lost = 0; for (int m : w) if ((byZone ? zone(m) : rack(m)) == d) lost++; if (lost > REPLICAS / 2) majority++; if (lost == REPLICAS) all++; }
            worstMajority = Math.max(worstMajority, majority); worstAll = Math.max(worstAll, all); sumMajority += majority;
        }
        return String.format("lose a majority: worst %4d, average %7.1f | lose every replica: worst %4d", worstMajority, sumMajority / (double) domains, worstAll);
    }
    public static void main(String[] a) {
        System.out.printf("A. %d zones x %d racks x %d machines (%d slots each); %,d services x %d replicas, never two on one machine%n", ZONES, RACKS, PER_RACK, SLOTS, SERVICES, REPLICAS);
        for (boolean spread : new boolean[]{false, true}) {
            int[] free = new int[MACHINES]; Arrays.fill(free, SLOTS); int[][] w = place(spread, free);
            int machinesUsed = 0; for (int f : free) if (f < SLOTS) machinesUsed++;
            System.out.printf("  %-30s machines used %d%n", spread ? "spread across zones and racks" : "pack (fullest machine first)", machinesUsed);
            System.out.println("    one rack fails (each of 30): services " + outage(w, false));
            System.out.println("    one zone fails (each of 3):  services " + outage(w, true));
        }
        System.out.println("B. a zone fails with the cluster full: 1,200 high-priority replicas (200 services x 6, spread across zones) plus low-priority batch tasks in every other slot");
        for (boolean preempt : new boolean[]{false, true}) {
            int[] free = new int[MACHINES], batchOn = new int[MACHINES]; Arrays.fill(free, SLOTS);
            List<Set<Integer>> servicesOn = new ArrayList<>(); for (int m = 0; m < MACHINES; m++) servicesOn.add(new HashSet<>());
            int[][] high = new int[200][REPLICAS];
            for (int s = 0; s < 200; s++) { int[] perZone = new int[ZONES];
                for (int r = 0; r < REPLICAS; r++) { int pick = -1;
                    for (int m = 0; m < MACHINES; m++) { if (free[m] == 0 || servicesOn.get(m).contains(s)) continue;
                        if (pick < 0 || perZone[zone(m)] < perZone[zone(pick)] || (perZone[zone(m)] == perZone[zone(pick)] && free[m] > free[pick])) pick = m; }
                    high[s][r] = pick; free[pick]--; servicesOn.get(pick).add(s); perZone[zone(pick)]++; } }
            for (int m = 0; m < MACHINES; m++) { batchOn[m] = free[m]; free[m] = 0; }       // batch takes every slot left
            int displaced = 0, restored = 0, evicted = 0, batchLost = 0;
            for (int m = 0; m < MACHINES; m++) if (zone(m) == 0) batchLost += batchOn[m];
            for (int s = 0; s < 200; s++) for (int r = 0; r < REPLICAS; r++) {
                if (zone(high[s][r]) != 0) continue;
                displaced++; int pick = -1;
                for (int m = 0; m < MACHINES && pick < 0; m++)                      // a free slot first
                    if (zone(m) != 0 && free[m] > 0 && !servicesOn.get(m).contains(s)) pick = m;
                if (pick < 0 && preempt)
                    for (int m = 0; m < MACHINES && pick < 0; m++)                  // else evict one batch task from a machine without this service
                        if (zone(m) != 0 && batchOn[m] > 0 && !servicesOn.get(m).contains(s)) { pick = m; batchOn[m]--; free[m]++; evicted++; }
                if (pick < 0) continue;
                free[pick]--; servicesOn.get(pick).add(s); restored++;
            }
            int batchLeft = 0; for (int m = 0; m < MACHINES; m++) if (zone(m) != 0) batchLeft += batchOn[m];
            System.out.printf("  %-19s high-priority displaced %,d, restored %,d | batch lost with the zone %,d, evicted %,d, still running %,d%n",
                preempt ? "with preemption:" : "without preemption:", displaced, restored, batchLost, evicted, batchLeft);
        }
        System.out.println("C. declaring a machine dead after k missed heartbeats (every 10 s), 600 healthy machines for 1 day, random loss of each heartbeat:");
        for (double loss : new double[]{0.01, 0.05}) {
            StringBuilder sb = new StringBuilder(String.format("  loss %2.0f%%:", loss * 100));
            for (int k : new int[]{1, 2, 3, 5}) {
                Random r = new Random(5400 + k + (int) (loss * 1000)); long falseDead = 0;
                for (int m = 0; m < MACHINES; m++) { int run = 0; for (int beat = 0; beat < 8_640; beat++) { if (r.nextDouble() < loss) { if (++run == k) falseDead++; } else run = 0; } }
                sb.append(String.format("  k=%d: %,6d false deaths (detects a real crash in %d-%d s)", k, falseDead, (k - 1) * 10, k * 10));
            }
            System.out.println(sb);
        }
    }
}
```

Real output (JDK 21):

```text
A. 3 zones x 10 racks x 20 machines (16 slots each); 1,000 services x 6 replicas, never two on one machine
  pack (fullest machine first)   machines used 378
    one rack fails (each of 30): services lose a majority: worst   64, average    33.3 | lose every replica: worst   48
    one zone fails (each of 3):  services lose a majority: worst  528, average   333.3 | lose every replica: worst  528
  spread across zones and racks  machines used 378
    one rack fails (each of 30): services lose a majority: worst    0, average     0.0 | lose every replica: worst    0
    one zone fails (each of 3):  services lose a majority: worst    0, average     0.0 | lose every replica: worst    0
B. a zone fails with the cluster full: 1,200 high-priority replicas (200 services x 6, spread across zones) plus low-priority batch tasks in every other slot
  without preemption: high-priority displaced 400, restored 0 | batch lost with the zone 2,800, evicted 0, still running 5,600
  with preemption:    high-priority displaced 400, restored 400 | batch lost with the zone 2,800, evicted 400, still running 5,200
C. declaring a machine dead after k missed heartbeats (every 10 s), 600 healthy machines for 1 day, random loss of each heartbeat:
  loss  1%:  k=1: 51,140 false deaths (detects a real crash in 0-10 s)  k=2:    528 false deaths (detects a real crash in 10-20 s)  k=3:      8 false deaths (detects a real crash in 20-30 s)  k=5:      0 false deaths (detects a real crash in 40-50 s)
  loss  5%:  k=1: 246,515 false deaths (detects a real crash in 0-10 s)  k=2: 12,229 false deaths (detects a real crash in 10-20 s)  k=3:    585 false deaths (detects a real crash in 20-30 s)  k=5:      2 false deaths (detects a real crash in 40-50 s)
```

What the run shows:
- **A. Pack against spread with the same 378 machines:** packing ignored racks and zones, so one zone held every replica of 528 of the 1,000 services, and a single rack failure could take a majority of 64 services. Spreading (fewest replicas of the service in the zone, then the rack) kept every rack and zone failure from taking a majority of any service. Kubernetes's topology spread constraints do this with a maximum skew, as I know it.
- **B. A full cluster loses a zone:** 400 high-priority replicas lost their machines. Every surviving slot was held by batch work, so without preemption 0 came back. With preemption, each displaced replica evicted one batch task on a machine without that service, and all 400 came back; 5,200 batch tasks kept running and 2,800 died with the zone. Batch work must be written to be evicted (checkpoints, retries).
- **C. Heartbeats:** with 1% of heartbeats lost at random, declaring a machine dead after one miss gave 51,140 false deaths a day across 600 healthy machines; after 3 misses, 8; after 5, 0. With 5% loss, 3 misses still gave 585 and 5 misses gave 2. Each extra miss adds 10 s to detecting a real crash. Real controllers wait tens of seconds and then a further grace period before evicting pods, as I know it.

## 10. Deep dive: how fast the scheduler must be (timed)
> **In one line:** scoring every node is fine at 1,000 nodes and slow at 10,000; scoring a random sample keeps placement fast with little loss in quality.
>
> **Picture:** finding a parking space by checking every space in a huge car park, or by checking 50 random ones and taking the best.

```java
import java.util.*;
public class SchedCost {                                                        // timed: scoring every node against scoring a sample, on 10,000 nodes
    static final int N = 10_000, CPU = 64_000, MEM = 256_000;
    static final int[][] KINDS = {{2_000, 4_000}, {1_000, 32_000}, {8_000, 8_000}, {500, 1_000}}; static final double[] MIX = {0.30, 0.25, 0.20, 0.25};
    static int kind(Random r) { double x = r.nextDouble(), acc = 0; for (int k = 0; k < 4; k++) { acc += MIX[k]; if (x < acc) return k; } return 3; }
    static double score(int[] cf, int[] mf, int i, int c, int m) {              // pack, balanced: higher is better
        double cu = (CPU - cf[i] + c) / (double) CPU, mu = (MEM - mf[i] + m) / (double) MEM; return (cu + mu) / 2 - Math.abs(cu - mu);
    }
    // returns {placements done, fallbacks to a full scan, empty machines, ns elapsed}
    static long[] run(int sample, int count) {
        int[] cf = new int[N], mf = new int[N]; Arrays.fill(cf, CPU); Arrays.fill(mf, MEM);
        Random stream = new Random(54), r = new Random(9); long fallbacks = 0, placed = 0; long t0 = System.nanoTime();
        for (int n = 0; n < count; n++) {
            int k = kind(stream), c = KINDS[k][0], m = KINDS[k][1], pick = -1; double best = -9;
            if (sample > 0) for (int s = 0; s < sample; s++) { int i = r.nextInt(N); if (cf[i] >= c && mf[i] >= m) { double sc = score(cf, mf, i, c, m); if (sc > best) { best = sc; pick = i; } } }
            if (pick < 0) { if (sample > 0) fallbacks++; for (int i = 0; i < N; i++) if (cf[i] >= c && mf[i] >= m) { double sc = score(cf, mf, i, c, m); if (sc > best) { best = sc; pick = i; } } }
            if (pick < 0) break;
            cf[pick] -= c; mf[pick] -= m; placed++;
        }
        long ns = System.nanoTime() - t0; long empty = 0; for (int i = 0; i < N; i++) if (cf[i] == CPU) empty++;
        return new long[]{placed, fallbacks, empty, ns};
    }
    public static void main(String[] a) {
        int count = 120_000;                                                    // about 55% of the fleet's CPU
        int[] samples = {0, 500, 100, 2}; String[] names = {"score all 10,000 nodes", "score a 5% sample (500)", "score 100 random nodes", "best of 2 random nodes"};
        for (int w = 0; w < 2; w++) for (int s : samples) run(s, 20_000);          // warm-up
        double[][] us = new double[4][5]; long[][] last = new long[4][];
        for (int rep = 0; rep < 5; rep++) for (int k = 0; k < 4; k++) { long[] x = run(samples[k], count); last[k] = x; us[k][rep] = x[3] / 1000.0 / x[0]; }
        System.out.printf("%,d placements on %,d nodes, median of 5 trials:%n", count, N);
        for (int k = 0; k < 4; k++) { double[] y = us[k].clone(); Arrays.sort(y);
            System.out.printf("  %-26s %8.2f us per placement | placed %,d, full-scan fallbacks %,d, empty machines left %,d%n", names[k], y[2], last[k][0], last[k][1], last[k][2]); }
        double[] all = us[0].clone(), smp = us[1].clone(); Arrays.sort(all); Arrays.sort(smp);
        System.out.printf("  score all vs 5%% sample: %.1fx slower%n", all[2] / smp[2]);
    }
}
```

Real output (JDK 21):

```text
120,000 placements on 10,000 nodes, median of 5 trials:
  score all 10,000 nodes        55.29 us per placement | placed 120,000, full-scan fallbacks 0, empty machines left 3,547
  score a 5% sample (500)        6.65 us per placement | placed 120,000, full-scan fallbacks 0, empty machines left 4,484
  score 100 random nodes         1.37 us per placement | placed 120,000, full-scan fallbacks 0, empty machines left 4,218
  best of 2 random nodes         0.24 us per placement | placed 120,000, full-scan fallbacks 363, empty machines left 51
  score all vs 5% sample: 8.3x slower
```

Ranges over 7 runs:

| Strategy | µs per placement (7 runs) | Placed | Full-scan fallbacks | Empty machines left |
|---|---|---|---|---|
| score all 10,000 nodes | 55.29–56.01 | 120,000 | 0 | 3,547 |
| score a 5% sample (500) | 6.65–6.84 | 120,000 | 0 | 4,484 |
| score 100 random nodes | 1.37–1.41 | 120,000 | 0 | 4,218 |
| best of 2 random nodes | 0.24–0.25 | 120,000 | 363 | 51 |

- **Scoring all 10,000 nodes was 8.2–8.3x slower than a 5% sample,** for the same number of containers placed.
- **My scoring function is cheap:** about 5.5–5.6 ns per node (arithmetic on two arrays), far below the 2 µs assumed in section 4. Real scheduler plugins (affinity, spread, volumes) cost much more per node, which is why Kubernetes scores only a percentage of nodes in large clusters, as I know it.
- **Sampling did not hurt here:** the 5% sample and the 100-node sample both left more empty machines than the full scan (4,484 and 4,218 against 3,547). I didn't expect that. My guess at why, which I didn't test further: my score subtracts a CPU/memory imbalance penalty, so the full scan may prefer a balanced, emptier machine to a fuller one, while a random sample, which rarely contains an empty machine, keeps filling the fuller ones. This is about my scoring function, not a general law.
- **Best of 2 is the fastest and keeps placing well,** but left almost no machines empty, and needed a full scan when both candidates were full (363 times).

## 11. Priorities, preemption and quotas
> **In one line:** priorities decide who gets space when it runs out; quotas decide who may ask for how much; preemption makes the first one real.
>
> **Picture:** the harbour's rule that navy ships take precedence, plus a monthly berth allowance per shipping line.

- **Priority bands:** production services, then batch, then best-effort. Borg used priority bands along these lines, as I know it.
- **Preemption:** when a high-priority pod can't be placed, the scheduler picks a node where evicting the fewest, lowest-priority pods makes room, evicts them (gracefully, with a termination period) and binds. Section 9 showed 400 of 400 restored with it and 0 without.
- **Respect disruption budgets** when choosing victims where possible; never preempt across equal priorities, or two teams evict each other forever.
- **Quotas** at admission: a team's total requests can't exceed its share, so one team can't fill the cluster. Lower-priority work may borrow unused quota but is first to go.
- **Overcommit:** requests are guarantees; limits can be above them. Batch can be packed on top of production's unused headroom, and is throttled or killed when production needs it.

## 12. The control plane: reconciliation and watches
> **In one line:** every controller runs "observe, compare, act" forever, from a watched cache, so lost messages and crashes heal on the next pass.
>
> **Picture:** a thermostat: it doesn't remember what it did; it compares the room with the setting and acts, again and again.

- **Level-triggered, not edge-triggered:** a controller acts on the difference between desired and actual state, not on "an event happened". If it misses an event, the next pass still sees the difference.
- **Watches with versions:** a controller lists everything once, then watches changes after that version. If it falls too far behind, it lists again.
- **Idempotent actions:** "ensure 6 pods exist" can run twice safely. Creating pods uses names or owner references so a retry doesn't create 12.
- **Scaling the control plane:** API servers are stateless and scale out; the store is the bottleneck (writes go through Raft), so keep objects small, avoid hot keys and rate-limit clients. Status heartbeats can go to a lighter object, as Kubernetes's node leases do, as I know it.
- **Scheduler throughput:** the scheduler keeps "assumed" placements in its cache so it can place the next pod before the binding is confirmed; if the binding fails, it forgets the assumption and retries.

## 13. Rolling updates and disruption budgets
> **In one line:** replace replicas a few at a time, wait for each to be healthy, and never let voluntary changes take more replicas down than the budget allows.
>
> **Picture:** repainting a bridge lane by lane while traffic keeps flowing.

- **Rolling update:** start new replicas (max surge), wait until ready, stop old ones (max unavailable); pause automatically if new replicas fail their health checks; roll back to the previous version.
- **Disruption budget:** "at most 1 of 6 checkout replicas down for voluntary reasons". Node drains (maintenance, upgrades) and preemption ask before evicting; involuntary failures don't ask, which is why spread (section 9) still matters.
- **Canaries:** a deploy can stop at 1 replica (or 1%) and compare its error rate before continuing.
- **Draining a node:** mark it unschedulable, evict its pods within their budgets, then maintain it.

## 14. Security and multi-tenancy
> **In one line:** authenticate every component, authorise every API call, and isolate tenants on shared machines.
>
> **Picture:** badges for every clerk and foreman, and fences between shipping lines' cargo.

- **Mutual TLS** between agents, API servers and the store; agents may only read their own pods and secrets.
- **Role-based access control** per namespace; admission checks (quotas, image policies, no privileged containers).
- **Secrets** encrypted at rest in the store and delivered only to nodes running pods that use them.
- **Isolation:** containers share a kernel; for untrusted tenants use sandboxed runtimes or separate node pools (taints and tolerations).
- **Audit log** of every write to the API.

## 15. Failures
> **In one line:** design for every component to fail, including the control plane itself.
>
> **Picture:** the harbour keeps working when the office's phones are down: ships already docked stay docked.

| Failure | What happens | Mitigation |
|---|---|---|
| One machine dies | Its pods are replaced after the timeout (section 9: 3–5 misses) | Spare capacity; replicas on different machines |
| A rack or zone dies | Many pods at once; may not fit | Spread replicas; headroom below 66.7% for a zone (section 4); preemption |
| Network partition of a node | Node looks dead but its pods may still run | Don't start replacements for single-copy stateful pods until the node is fenced; tolerate duplicates for stateless ones |
| Scheduler crash | New pods wait; running pods unaffected | Standby takes over via leader election |
| Store loses quorum | No changes possible; running pods keep running | 3 or 5 members across zones; backups |
| A bad config pushed to every node | Mass failure | Roll out agent and config changes gradually, like apps |
| Thundering herd after an outage | Every node and controller reconnects at once | Jittered backoff; rate limits on the API |
| Flapping heartbeats | Pods moved back and forth | Several misses before acting (section 9), plus a grace period |

## 16. Java built-ins used today, explained
> **In one line:** the programs use plain arrays for speed, collections for bookkeeping, and seeded randomness for repeatable results.
>
> **Picture:** the tools on the harbour master's desk.

| Built-in | Used for | Note |
|---|---|---|
| `int[]` per resource | Free CPU and memory per machine | Much faster to scan than objects |
| `new Random(seed)` | Container streams, samples, heartbeat loss | Same seed, same output: md5-stable runs |
| `Random.nextInt(n)` | Sampling machines | With replacement: a sample may repeat a machine |
| `HashSet` | Services already on a machine | Anti-affinity checks |
| `Comparator.comparingDouble` | Scoring strategies | Lower is better unless negated |
| `System.nanoTime` | Timing placements | Monotonic; median of 5 trials |
| `String.format("%,d")` | Readable numbers | Thousands separators |

## 17. Common mistakes
> **In one line:** the traps that make a cluster look fine until a bad day.
>
> **Picture:** the harbour that ran smoothly until the first storm.

- Running at 75–80% utilisation and assuming a zone loss will fit (it needs 112.5% of what is left at 75%).
- Spreading everything, then wondering why a 32-core job stays pending with half the cluster free.
- Packing replicas without spread constraints: one zone took every replica of 528 services in my run.
- Priorities without preemption: high-priority work waited behind batch, 0 of 400 restored.
- Declaring a node dead after one missed heartbeat: thousands of false deaths a day.
- Starting a replacement for a stateful single-copy pod before the old node is fenced: two writers.
- Scoring every node in a 10,000-node cluster with expensive plugins.
- Requests far above real use (waste) or far below (noisy neighbours and evictions).
- Edge-triggered controllers that miss an event and never recover.

## 18. Every-corner checklist
> **In one line:** questions to answer before you call the design done.
>
> **Picture:** the harbour inspector's clipboard.

- [ ] Headroom: does the fleet survive losing the largest failure domain (a zone)? At what utilisation?
- [ ] Placement: filter then score; which scores, with which weights? Pack, spread or balance, and why?
- [ ] Spread constraints for replicas across machines, racks and zones.
- [ ] Big jobs: is there a way to keep whole machines free (packing, reservations)?
- [ ] Priorities, preemption rules, and which work may be evicted.
- [ ] Quotas per team; overcommit policy.
- [ ] Failure detection: heartbeat interval, misses, grace period; fencing for stateful work.
- [ ] Scheduler throughput for the worst burst (a zone failure), and how it scores large clusters.
- [ ] Control plane: replicated store, stateless API servers, leader election, watches with versions.
- [ ] Rolling updates, disruption budgets, canaries, rollback.
- [ ] Security: mTLS, RBAC, admission, secrets, isolation.
- [ ] Observability: pending pods and why, utilisation, stranded capacity, evictions.

## 19. Interview questions with answers
> **In one line:** the questions that come up when designing a cluster scheduler.
>
> **Picture:** the interviewer drawing racks on the whiteboard.

1. **How does the scheduler choose a node?** Filter the nodes that satisfy hard constraints and have the resources, then score the rest (fit, balance, spread, affinity) and take the best; then bind.
2. **Pack or spread?** Packing keeps whole machines free (157 machines could take a 32-core job at 60% full, against 0 when spreading) and saves money; spreading limits what one failure takes. Use packing for resources and spread constraints for replicas of one service.
3. **How do you survive a zone failure?** Spread replicas across zones (0 services lost a majority in my run, against 528 lost entirely when packed), keep requests below 66.7% with 3 zones, and use priorities so important work comes back first.
4. **How do priorities and preemption work?** A high-priority pod that doesn't fit evicts lower-priority pods on a node where that makes room; without it, 0 of 400 displaced high-priority replicas came back in my run.
5. **How do you detect a dead machine?** Heartbeats with a timeout of several intervals: 1 miss gave 51,140 false deaths a day at 1% loss, 3 misses 8, 5 misses 0. Then a grace period before moving its pods.
6. **What if the node isn't dead, only partitioned?** Its pods may still run. Stateless ones can be replaced (briefly two copies); stateful single-copy ones must wait for fencing, or they would have two writers.
7. **How does the scheduler scale to 10,000 nodes?** Keep the cluster in memory, score a sample instead of every node (8.2–8.3x faster in my run with the same placements), keep assumed placements in the cache, and run filters in parallel.
8. **Why a declarative API with reconciliation loops?** Lost messages and crashes heal on the next pass, and many controllers can work independently through one store.
9. **What is stranded capacity?** Free CPU on a machine with no free memory, or the reverse. Balancing CPU against memory in the score reduced it and placed the most containers in my run.
10. **How do you deploy without downtime?** Rolling updates with surge and unavailability limits, readiness checks, disruption budgets, canaries and automatic rollback.

## 20. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the pager going off at the harbour.

1. **A 48-core ML job has been pending for an hour, though the cluster is 50% free.** Free space is spread thinly. Check the scoring strategy (spread), use packing or a reservation, or a dedicated node pool.
2. **One zone went down and checkout lost all its replicas.** Replicas had no zone spread constraint. Add topology spread, then check every critical service.
3. **After a zone outage, batch jobs are back but some production services are not.** No preemption, or production had the same priority as batch. Set priority classes and enable preemption.
4. **Pods keep moving between nodes every few minutes.** Heartbeats are flapping (network loss) and the timeout is too short. Require several misses and add a grace period.
5. **The scheduler takes 2 s per pod in a 15,000-node cluster.** Expensive plugins scored on every node. Score a percentage of nodes, cache plugin results, profile the slowest plugin.
6. **A node lost its network for 2 minutes and the database had two primaries.** A replacement started before the old one was fenced. Use leases or fencing for stateful workloads.

## 21. Quick revision
> **In one line:** six lines to read before the interview.
>
> **Picture:** the harbour master's cue card.

- Filter, then score, then bind; the API is declarative and every controller is a reconciliation loop.
- Pack for resources (keeps whole machines free), spread for replicas (survives racks and zones).
- With 3 zones, keep requests under 66.7% or accept that low-priority work won't come back.
- Priorities need preemption; batch must tolerate eviction.
- Declare a machine dead after several missed heartbeats, then a grace period; fence stateful work.
- At 10,000 nodes, score a sample, not every node.

Practice: [day-54-practice-problems.md](day-54-practice-problems.md).
