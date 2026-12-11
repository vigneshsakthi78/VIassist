# System Design Day 68: A Continuous Deployment System with Progressive Rollouts (how 400 services ship 1,000 releases a day to 20,000 instances without big outages: a canary of 1% for 5 minutes caught a build with twice the errors only 22.4% of the time, a 5% canary for 30 minutes 100%, and a fixed "over 1%" threshold 49.8%; re-testing every minute caught it in 2.4 minutes on average but failed 0.9% of good builds instead of about 0.1%; a rolling update with maxUnavailable 25 left 75 of 100 instances for 200 s when 80 were needed, maxSurge 25 kept all 100 and was faster; a crash-looping build with no readiness gate took all 100 instances down, with a gate it stalled at 90; killing an instance without draining failed 519.7 requests, draining after deregistration 0.004; and, timed, a full reconcile of 200,000 instances took 0.47–0.77 ms)

**Goal:**
- Design the system that takes a built artifact and puts it into production for every service of a company: release plans, **progressive rollouts** (canary, then waves by zone and region), **automated canary analysis**, health gates, **automatic rollback**, rolling updates with **maxUnavailable** and **maxSurge**, **blue/green**, connection **draining**, deploy locks and freeze windows, and the controller that drives it all.
- Know the trade-offs: speed against blast radius, sample size against bake time, false alarms against missed bad builds, and capacity during a rollout.
- Ready for: "Design a deployment system", "How does a canary decide a build is bad?", "How long should a canary run?", "Rolling update, blue/green or canary?", "Why did our deploy cause an outage?", "How do you roll back safely?".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Nothing was deployed anywhere: the traffic, error rates, start and drain times are assumptions fed to simulations. What I say about Kubernetes, Spinnaker and Kayenta, Argo Rollouts and load balancers is as I know them.
- `DeployEstimates`, `CanarySim` and `RolloutSim` print the same output every run: the same md5 on 6 runs (`3b5f533a`, `e0bd6079` and `f76c9785`), and the pasted output is a 7th. Their randomness is seeded.
- `DeployBench` times a controller's bookkeeping in memory; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Its counts (actions, stale and unhealthy instances) don't depend on timing and were the same in every run.
- **What I changed after a run:**
  - My first `CanarySim` assumed 10,000 requests a second. At that traffic every canary caught everything, which teaches nothing about sizing, so I lowered it to 1,000.
  - It also drew error counts with a normal approximation; it now draws exact binomial counts (geometric gaps between failures).
  - I first wrote today's topic as a time-series database, but [Day 28](day-28-metrics-monitoring.md) already covers that, Gorilla compression included, so I dropped it before writing anything up.
- **What the runs showed:**
  - **Scale:** 400 services × 2.5 releases a day = 1,000 deploys a day, about 2 a minute in working hours. Pulling only changed image layers is 1.0 TB a day against 15.0 TB for full images. A four-wave rollout with bakes takes about 95 minutes.
  - **Canary analysis (1,000 requests/s, 0.5% errors, 2,000 trials a cell, fail when z > 3):** a build with 2× the errors was caught 22.4% of the time by a 1% canary for 5 minutes, 99.8% for 30 minutes, and every time by a 5% canary from 15 minutes on. A build with 1.3× the errors needed a 5% canary for 60 minutes (99.8%) or 25% for 15 minutes (99.9%). Good builds failed 0.0–0.4% of the time.
  - **Peeking and thresholds:** testing after every minute of a 30-minute, 5% canary caught the 2× build after 2.4 minutes on average, but failed 0.9% of good builds (12.5% with z > 2). A fixed rule "fail above 1% errors" never caught the 1.3× build and caught the 2× build 49.8% of the time.
  - **Blast radius:** a 2× build rolled out all at once cost about 7,500 extra failed requests before rollback; a 5% canary failed at the end of its bake, 480 (16× fewer).
  - **Rolling updates (100 instances, 80 needed):** maxUnavailable 1 took 5,000 s; 10 took 500 s at 90 working; 25 took 200 s with all 200 s below the 80 needed; maxSurge 25 took 181 s with all 100 working throughout.
  - **A build that never becomes ready:** with a readiness gate the rollout stalled with 90 of 100 working (maxUnavailable 10) or 100 (maxSurge 10); without one it "finished" in 500 s with 0 working.
  - **Draining:** killing an instance at once failed 519.7 requests a stop; deregistering and killing after 5 s, 20.69; deregistering, waiting 5 s and draining 20 s, 0.004.
  - **Timed:** a full reconcile of 200,000 instances took 0.47–0.77 ms; applying one change to kept counts took 13.9–17.3 ns.
- It builds on [Day 51](day-51-load-balancer.md) (draining and health checks at the load balancer), [Day 63](day-63-service-discovery-and-health-checking.md) (readiness and deregistration), [Day 37](day-37-feature-flags-remote-config.md) (flags that decouple deploy from release), [Day 56](day-56-experimentation-ab-testing-platform.md) (the statistics of comparing two groups), [Day 54](day-54-cluster-scheduler.md) (where instances run), [Day 38](day-38-distributed-lock-leader-election.md) (deploy locks and one active controller) and [Day 61](day-61-object-storage-service.md) (where artifacts live); [Day 9](day-09-observability-reliability.md) covers the metrics the gates read.

---

## 1. The problem
> **In one line:** most outages start with a change, so the system that ships changes decides how big each mistake gets.
>
> **Picture:** a ship's crew changing one sail at a time in the wind, checking the boat still sails before touching the next.

A company of hundreds of services releases all day. Each release is a chance to break production: a bug, a bad config, a dependency that behaves differently under real traffic. You can't make releases risk-free, but you can make each bad one small: expose it to a little traffic first, measure it against the old version, stop and roll back on its own when it's worse, and keep enough capacity serving while instances are replaced. The deployment system is the machinery for that, run the same way for every team.

## 2. Key definitions
> **In one line:** the words of a release.
>
> **Picture:** the labels on the crew's sail-change checklist.

- **Artifact:** the immutable thing deployed (a container image by digest, a binary); a **release** is an artifact plus its config, with a version.
- **Rollout:** moving instances from the old release to the new one. **Wave:** one step of a rollout (a canary, a zone, a region). **Bake time:** how long a wave runs before the next starts.
- **Canary:** a small share of instances or traffic on the new release, compared with a **baseline**: the old release, same size, same time.
- **Health gate:** a check that must pass before the next wave: readiness, error rate, latency, saturation, business metrics.
- **Rolling update:** replace instances in batches. **maxUnavailable:** how many may be out of service at once; **maxSurge:** how many extra may be started above the normal count.
- **Blue/green:** run a full copy of the new release beside the old, then switch traffic at once (and back, to roll back).
- **Readiness:** an instance says it can take traffic; **liveness:** it is still alive. A **progress deadline** stops a rollout that makes no progress.
- **Draining:** stop sending new requests to an instance, let in-flight ones finish, then stop it.
- **Rollback:** go back to the last good release; **roll forward:** ship a fix instead.

## 3. Step 1: requirements
> **In one line:** every team ships many times a day, a bad release reaches few users, and nobody has to watch dashboards for it to stop.
>
> **Picture:** the harbour master's rules for every ship that leaves.

**Functional:**
- Define a release plan per service: waves, bake times, gates, and who may approve.
- Run rollouts: pick instances, replace them, check gates, continue, pause, or roll back automatically.
- Compare canary with baseline on metrics and decide pass or fail.
- Roll back to the previous release in one action; keep a history of who deployed what, when.
- Deploy locks per service, freeze windows (holidays, incidents), and emergency fixes that skip bakes with approval.

**Non-functional (assumed):**
- 400 services, 20,000 instances in 3 regions with 3 zones each; 2.5 releases per service a day.
- A bad release that doubles errors reaches at most about 5% of traffic before rollback.
- No rollout ever drops serving capacity below what the load needs.
- The deploy system is itself highly available, and if it's down, running services are unaffected.

## 4. Step 2: estimates
> **In one line:** the volume is modest; time is the scarce resource, because every bake adds minutes to every release.
>
> **Picture:** the harbour's timetable of departures.

```java
public class DeployEstimates {                                                  // back-of-envelope numbers for a company-wide deployment system; every input is an assumption
    public static void main(String[] a) {
        int services = 400, instances = 20_000; double deploysPerServiceDay = 2.5;
        double deploys = services * deploysPerServiceDay;
        System.out.printf("deploys: %d services x %.1f a day = %,.0f a day; in an 8 h working day about %.0f an hour, %.1f a minute%n", services, deploysPerServiceDay, deploys, deploys / 8, deploys / 8 / 60);
        double perService = (double) instances / services, image = 300, changed = 20;   // MB: a full image, and the layers a typical release changes
        System.out.printf("artifacts: an average service runs %.0f instances; pulling a %.0f MB image to all of them is %.1f GB, only the changed %.0f MB layers %.1f GB%n", perService, image, perService * image / 1e3, changed, perService * changed / 1e3);
        System.out.printf("  per day: %.1f TB of full images, or %.1f TB of changed layers; a 200-instance service pulling full images over a 10 Gbit/s registry: %.0f s%n", deploys * perService * image / 1e6, deploys * perService * changed / 1e6, 200 * image * 8 / 10_000);
        int[] bake = { 30, 15, 15, 15 }; String[] wave = { "canary 5% in one zone", "the rest of that zone", "the rest of that region", "the other 2 regions" };
        int total = 0; System.out.println("a staged rollout (each wave takes ~5 min to roll, then bakes):");
        for (int i = 0; i < 4; i++) { total += 5 + bake[i]; System.out.printf("  wave %d: %-24s roll 5 min + bake %2d min  -> %3d min so far%n", i + 1, wave[i], bake[i], total); }
        System.out.printf("  one deploy takes about %d min; at %.1f deploys a day a service is rolling %.0f%% of an 8 h day, so releases must not queue behind each other%n", total, deploysPerServiceDay, 100.0 * total * deploysPerServiceDay / 480);
        System.out.printf("controller load: %,d instances reporting state every 10 s = %,.0f updates/s; %,.0f deploys a day change about %,.0f instances each%n", instances, instances / 10.0, deploys, perService);
        System.out.printf("blue/green for a 200-instance service: 200 extra instances during the switch (2x its capacity cost for the rollout); a rolling update with maxSurge 10%% needs 20 extra%n");
    }
}
```

Real output (JDK 21):

```text
deploys: 400 services x 2.5 a day = 1,000 a day; in an 8 h working day about 125 an hour, 2.1 a minute
artifacts: an average service runs 50 instances; pulling a 300 MB image to all of them is 15.0 GB, only the changed 20 MB layers 1.0 GB
  per day: 15.0 TB of full images, or 1.0 TB of changed layers; a 200-instance service pulling full images over a 10 Gbit/s registry: 48 s
a staged rollout (each wave takes ~5 min to roll, then bakes):
  wave 1: canary 5% in one zone    roll 5 min + bake 30 min  ->  35 min so far
  wave 2: the rest of that zone    roll 5 min + bake 15 min  ->  55 min so far
  wave 3: the rest of that region  roll 5 min + bake 15 min  ->  75 min so far
  wave 4: the other 2 regions      roll 5 min + bake 15 min  ->  95 min so far
  one deploy takes about 95 min; at 2.5 deploys a day a service is rolling 49% of an 8 h day, so releases must not queue behind each other
controller load: 20,000 instances reporting state every 10 s = 2,000 updates/s; 1,000 deploys a day change about 50 instances each
blue/green for a 200-instance service: 200 extra instances during the switch (2x its capacity cost for the rollout); a rolling update with maxSurge 10% needs 20 extra
```

What it says:
- **About 2 deploys a minute** at peak working hours: the control plane is not a throughput problem, and the controller's state (20,000 instances reporting every 10 s, 2,000 updates a second) fits in one machine's memory.
- **Artifacts:** pull only changed layers (1.0 TB a day against 15.0 TB), cache images per region, and pre-pull before a wave starts so a wave doesn't wait 48 s on the registry.
- **Time:** one staged rollout takes about 95 minutes, and a service at 2.5 releases a day is rolling half of the working day. Releases can't queue behind long bakes: either batch changes into one release, or let a new release replace one still baking.
- **Capacity:** blue/green doubles a service's capacity for the switch; a rolling update with 10% surge needs 10% more.

## 5. Step 3: the API
> **In one line:** declare what you want; the system moves the world towards it and reports where it is.
>
> **Picture:** a sailing order pinned at the mast, and the log of what was done.

```text
POST /services/{svc}/releases          { artifact_digest, config_version, notes }          → 201 { release_id }
POST /services/{svc}/rollouts          { release_id, plan_id, reason }                     → 202 { rollout_id }   (fails if locked or frozen)
GET  /rollouts/{id}                    → { state, wave, instances: { old, new, ready }, gates: [ { name, verdict, detail } ] }
POST /rollouts/{id}:pause | :resume | :rollback | :promote   (promote skips the rest of a bake; audited)
PUT  /services/{svc}/plan              { waves: [ { scope, percent, bake_min, gates } ], max_unavailable, max_surge }
POST /services/{svc}/lock              { reason, until }          POST /freezes { scope, from, to, reason }
```

Agents on each host (or the cluster's own controller) pull their desired state: `GET /hosts/{h}/desired → [ { svc, release_id, digest } ]`. They report status back. Rollouts are declarative and idempotent: asking twice does nothing twice.

## 6. Step 4: the data model
> **In one line:** releases are immutable, rollouts are state machines, and instances report actual state.
>
> **Picture:** the ship's register, the voyage log and the crew's roll call.

| Table | Key | Main fields |
|---|---|---|
| releases | release_id | service, artifact digest, config version, created by, created at |
| plans | service | waves (scope, percent, bake, gates), max_unavailable, max_surge, progress deadline |
| rollouts | rollout_id | service, from/to release, state (pending, rolling, baking, paused, rolled back, done), current wave, started/ended |
| gate_results | rollout_id, wave, gate | verdict, metric values, the test statistic, decided at |
| instances | instance_id | service, zone, release running, ready, last report |
| locks, freezes | scope | reason, owner, until |
| audit | time, id | who did what to which rollout |

One rule keeps it sane: a service has at most one active rollout. A newer rollout supersedes the old one, which stops where it is.

## 7. Step 5: the high-level design
> **In one line:** a control plane decides waves and verdicts; per-cluster controllers move instances; agents report back.
>
> **Picture:** a harbour master's office, a pilot on each dock, and a lookout on every ship.

```text
 CI ──► artifact registry (images by digest, regional mirrors)
          │
 engineer / pipeline ──► deploy API ──► rollout orchestrator (one active leader) ──► plans, rollouts, gates DB
                                         │               ▲
                                         ▼               │ verdicts
                              per-cluster controllers   canary analysis ◄── metrics store (error rate, latency, saturation)
                              (reconcile desired vs actual: maxUnavailable, maxSurge, readiness, draining)
                                         │
                                         ▼
                              instances / agents ──► load balancer and service discovery (register, deregister)
```

- The **orchestrator** walks a rollout through its waves. For each wave it writes the desired release for that wave's instances, waits for them to be ready, bakes, asks canary analysis for a verdict, and continues or rolls back.
- **Per-cluster controllers** do the instance work (as a Kubernetes Deployment controller does, as I know it): they replace instances within maxUnavailable and maxSurge and only count ready ones.
- **Canary analysis** compares canary and baseline metrics over the bake, with a statistical test per metric (section 8).
- **The data plane never depends on the deploy system:** if the orchestrator is down, nothing changes and services keep running; rollouts just pause.

## 8. Deep dive: how long a canary must run
> **In one line:** a canary is a statistical test; its size and bake time decide what it can see.
>
> **Picture:** tasting a pot of soup with one spoon against a ladle: the spoon can't tell slightly too salty from fine.

```java
import java.util.*;

public class CanarySim {                                                        // does a canary catch a bad build, and how often does it fail a good one?
    static long binom(Random r, long n, double p) {                             // an exact binomial count: jump from failure to failure by geometric gaps
        double lq = Math.log1p(-p); long pos = -1, k = 0;
        while (true) { pos += 1 + (long) Math.floor(Math.log(1 - r.nextDouble()) / lq); if (pos >= n) return k; k++; }
    }
    static double z(long ec, long eb, long n) {                                 // one-sided two-proportion z, canary against baseline, same size
        double pp = (ec + eb) / (2.0 * n); return pp == 0 ? 0 : ((double) (ec - eb) / n) / Math.sqrt(pp * (1 - pp) * 2.0 / n);
    }
    public static void main(String[] a) {
        double rps = 1_000, p0 = 0.005; int trials = 2_000;                     // 1,000 requests/s, 0.5% errors on the current build
        double[] p1s = { 0.005, 0.0065, 0.010 };                                // the new build: as good, 1.3x the errors, 2x the errors
        Random r = new Random(68);
        System.out.println("canary against a baseline of the same size, 1,000 requests/s, 0.5% errors; fail if z > 3; 2,000 trials a cell");
        System.out.printf("  %-6s %-7s %9s | %16s | %19s | %17s%n", "canary", "bake", "requests", "good build fails", "1.3x errors caught", "2x errors caught");
        for (double f : new double[]{ 0.01, 0.05, 0.25 }) for (int min : new int[]{ 5, 15, 30, 60 }) {
            long n = Math.round(rps * f * 60 * min); int[] fail = new int[3];
            for (int k = 0; k < 3; k++) for (int t = 0; t < trials; t++) if (z(binom(r, n, p1s[k]), binom(r, n, p0), n) > 3) fail[k]++;
            System.out.printf("  %-6s %-7s %,9d | %15.1f%% | %18.1f%% | %16.1f%%%n", (int) (f * 100) + "%", min + " min", n, 100.0 * fail[0] / trials, 100.0 * fail[1] / trials, 100.0 * fail[2] / trials);
        }
        System.out.println("peeking: the same test after every minute of a 30 min, 5% canary; fail at the first z > 3, or z > 2");
        for (double thr : new double[]{ 3, 2 }) {
            int[] fail = new int[3]; long per = Math.round(rps * 0.05 * 60), minutes2x = 0;
            for (int k = 0; k < 3; k++) for (int t = 0; t < trials; t++) {
                long ec = 0, eb = 0;
                for (int m = 1; m <= 30; m++) { ec += binom(r, per, p1s[k]); eb += binom(r, per, p0); if (z(ec, eb, per * m) > thr) { fail[k]++; if (k == 2) minutes2x += m; break; } }
            }
            System.out.printf("  z > %.0f: good build fails %.1f%% | 1.3x errors caught %.1f%% | 2x errors caught %.1f%%, after %.1f min on average%n", thr, 100.0 * fail[0] / trials, 100.0 * fail[1] / trials, 100.0 * fail[2] / trials, (double) minutes2x / fail[2]);
        }
        System.out.println("a fixed rule instead: fail if the canary's error rate is over 1% (5% canary, 30 min)");
        long n = Math.round(rps * 0.05 * 60 * 30); int[] fail = new int[3];
        for (int k = 0; k < 3; k++) for (int t = 0; t < trials; t++) if ((double) binom(r, n, p1s[k]) / n > 0.01) fail[k]++;
        System.out.printf("  good build fails %.1f%% | 1.3x errors caught %.1f%% | 2x errors caught %.1f%%%n", 100.0 * fail[0] / trials, 100.0 * fail[1] / trials, 100.0 * fail[2] / trials);
        System.out.println("extra failed requests from a 2x-error build before it is rolled back (expected values):");
        double extra = (0.010 - p0) * rps;                                      // extra errors a second with the whole fleet on the bad build
        double bigBang = extra * (10 + 5 + 10) * 60;                            // 10 min to roll out, 5 min until the global alert fires, 10 min to roll back
        double canary = extra * 0.05 * (30 + 2) * 60;                           // 5% for a 30 min bake, then 2 min to pull the canary
        System.out.printf("  all at once (10 min out + 5 min to alert + 10 min back): %,.0f | a 5%% canary failed at the end of a 30 min bake: %,.0f (%.0fx fewer)%n", bigBang, canary, bigBang / canary);
    }
}
```

Real output (JDK 21):

```text
canary against a baseline of the same size, 1,000 requests/s, 0.5% errors; fail if z > 3; 2,000 trials a cell
  canary bake     requests | good build fails |  1.3x errors caught |  2x errors caught
  1%     5 min       3,000 |             0.0% |                1.2% |             22.4%
  1%     15 min      9,000 |             0.1% |                4.6% |             83.6%
  1%     30 min     18,000 |             0.1% |               12.2% |             99.8%
  1%     60 min     36,000 |             0.1% |               37.0% |            100.0%
  5%     5 min      15,000 |             0.1% |                9.1% |             98.5%
  5%     15 min     45,000 |             0.2% |               48.0% |            100.0%
  5%     30 min     90,000 |             0.1% |               88.7% |            100.0%
  5%     60 min    180,000 |             0.3% |               99.8% |            100.0%
  25%    5 min      75,000 |             0.2% |               79.4% |            100.0%
  25%    15 min    225,000 |             0.1% |               99.9% |            100.0%
  25%    30 min    450,000 |             0.1% |              100.0% |            100.0%
  25%    60 min    900,000 |             0.1% |              100.0% |            100.0%
peeking: the same test after every minute of a 30 min, 5% canary; fail at the first z > 3, or z > 2
  z > 3: good build fails 0.9% | 1.3x errors caught 92.3% | 2x errors caught 100.0%, after 2.4 min on average
  z > 2: good build fails 12.5% | 1.3x errors caught 99.6% | 2x errors caught 100.0%, after 1.5 min on average
a fixed rule instead: fail if the canary's error rate is over 1% (5% canary, 30 min)
  good build fails 0.0% | 1.3x errors caught 0.0% | 2x errors caught 49.8%
extra failed requests from a 2x-error build before it is rolled back (expected values):
  all at once (10 min out + 5 min to alert + 10 min back): 7,500 | a 5% canary failed at the end of a 30 min bake: 480 (16x fewer)
```

What it shows:
- **Small canaries see little.** With 1,000 requests a second, a 1% canary for 5 minutes sees 3,000 requests, about 15 errors on the old build. Doubling the error rate was caught only 22.4% of the time. Size the canary by requests, not percent: 90,000 requests (5% for 30 min) caught the 2× build every time and the 1.3× build 88.7% of the time.
- **Subtle regressions need far more traffic:** 1.3× errors needed 180,000–225,000 requests (5% for 60 minutes, or 25% for 15) to be caught 99.8–99.9% of the time. A low-traffic service can't detect small changes in a canary at all, and should lean on longer bakes and later waves.
- **Compare with a baseline, not a threshold.** "Fail above 1%" never caught the 1.3× build and caught the 2× build only half the time (49.8%), because 1% *was* its true rate. A baseline of the same size, at the same time, also cancels out traffic changes that affect both.
- **Peeking costs false alarms.** Re-testing every minute caught a 2× build in 2.4 minutes instead of 30, but good builds failed 0.9% of the time instead of about 0.1%, and 12.5% at z > 2. Either use a stricter threshold for repeated looks (sequential tests), or accept the false-alarm rate knowingly: a wrongly failed canary costs a retry; a missed bad build costs an incident.
- **Blast radius:** a 2× build that went everywhere at once cost about 7,500 extra failed requests; caught at the end of a 5% canary's bake, 480.

As I know them, Spinnaker's Kayenta and Argo Rollouts' analysis work this way: a canary and a baseline started together, and a statistical comparison per metric.

## 9. Deep dive: replacing instances without losing capacity
> **In one line:** count only ready instances, keep enough of them, and never let "started" mean "working".
>
> **Picture:** changing the wheels of a bus while it's driving, one at a time, and only taking a wheel off once its replacement holds weight.

```java
import java.util.*;

public class RolloutSim {                                                       // a rolling update, second by second: capacity, a build that never gets ready, and draining
    static final int OLD = 0, START = 1, NEW = 2, DRAIN = 3;
    // n instances; maxUnavailable u and maxSurge s as in a Kubernetes Deployment (as I know it); a new instance is ready 30 s after it starts
    // (never, if the build is bad); an old one stops serving at once when picked and is gone 20 s later; ready = what the gate believes
    static int[] roll(int n, int u, int s, boolean bad, boolean gate, int deadline, int load, int cap) {
        List<int[]> pods = new ArrayList<>(); for (int i = 0; i < n; i++) pods.add(new int[]{ OLD, 0 });
        int minWorking = n, over = 0, t = 0;
        for (; t < deadline; t++) {
            for (Iterator<int[]> it = pods.iterator(); it.hasNext(); ) {
                int[] p = it.next(); p[1]++;
                if (p[0] == START && p[1] >= 30 && (!bad || !gate)) p[0] = NEW;          // without a gate, "started" counts as ready even for a bad build
                if (p[0] == DRAIN && p[1] >= 20) it.remove();
            }
            int old = 0, fresh = 0, ready = 0; for (int[] p : pods) { if (p[0] == OLD) old++; if (p[0] == START || p[0] == NEW) fresh++; if (p[0] == OLD || p[0] == NEW) ready++; }
            if (old == 0 && fresh == n && ready == n) break;
            int start = Math.min(n - fresh, n + s - pods.size()); for (int i = 0; i < start; i++) pods.add(new int[]{ START, 0 });
            int kill = Math.min(old, ready - (n - u));
            for (int[] p : pods) if (kill > 0 && p[0] == OLD) { p[0] = DRAIN; p[1] = 0; kill--; }
            int working = 0; for (int[] p : pods) if (p[0] == OLD || (p[0] == NEW && !bad)) working++;
            minWorking = Math.min(minWorking, working); if (working * cap < load) over++;
        }
        int working = 0; for (int[] p : pods) if (p[0] == OLD || (p[0] == NEW && !bad)) working++;
        return new int[]{ t, minWorking, over, working };
    }
    public static void main(String[] a) {
        int n = 100, cap = 100, load = 8_000;                                   // 100 instances of 100 requests/s each, 8,000 requests/s of load: 80 must be working
        System.out.println("A. rolling 100 instances to a good build; 80 must be working to carry the load");
        System.out.printf("  %-26s %10s %12s %22s%n", "maxUnavailable / maxSurge", "duration", "min working", "seconds below 80");
        for (int[] us : new int[][]{ { 1, 0 }, { 10, 0 }, { 25, 0 }, { 0, 10 }, { 10, 10 }, { 0, 25 } }) {
            int[] r = roll(n, us[0], us[1], false, true, 100_000, load, cap);
            System.out.printf("  %-26s %8d s %12d %22d%n", us[0] + " / " + us[1], r[0], r[1], r[2]);
        }
        System.out.println("B. a build that crashes on start, 10-minute progress deadline");
        for (Object[] c : new Object[][]{ { 10, 0, true, "readiness gate, 10 / 0" }, { 0, 10, true, "readiness gate, 0 / 10" }, { 10, 0, false, "no gate (started = done), 10 / 0" } }) {
            int[] r = roll(n, (int) c[0], (int) c[1], true, (boolean) c[2], 600, load, cap);
            System.out.printf("  %-34s after %4d s: %3d of 100 working, lowest %3d, %3d s below 80%s%n", c[3], r[0], r[3], r[1], r[2], r[0] < 600 ? " (the rollout finished)" : " (stalled: roll back)");
        }
        System.out.println("C. stopping one instance that serves 100 requests/s (durations log-normal, median 100 ms), 1,000 stops");
        Random rnd = new Random(6868); long[] dropped = new long[3]; long served = 0;  // served = requests that overlap the stop window
        for (int stop = 0; stop < 1_000; stop++) {
            double t = 0;                                                       // arrivals from -60 s to +30 s; SIGTERM at 0
            while (t < 90) {
                t += -Math.log(1 - rnd.nextDouble()) / 100; double at = t - 60, end = at + Math.exp(Math.log(0.1) + 1.2 * rnd.nextGaussian());
                if (end < 0 && at < 0) continue;
                served++;
                if (at < 5 && end > 0) dropped[0]++;                            // killed at 0; the load balancer keeps sending for 5 s
                if (at < 5 && end > 5) dropped[1]++;                            // deregister at 0, kill at 5 s when the LB has stopped sending
                if (at < 5 && end > 25) dropped[2]++;                           // deregister at 0, the LB stops sending by 5 s, drain to 25 s, then kill
            }
        }
        System.out.printf("  failed requests a stop: killed at once %.1f | deregistered, killed after 5 s %.2f | deregistered, 5 s + 20 s drain, then killed %.3f%n", dropped[0] / 1_000.0, dropped[1] / 1_000.0, dropped[2] / 1_000.0);
        System.out.printf("  (%,d requests were running at the SIGTERM or arrived in the 30 s after it, over the 1,000 stops)%n", served);
    }
}
```

Real output (JDK 21):

```text
A. rolling 100 instances to a good build; 80 must be working to carry the load
  maxUnavailable / maxSurge    duration  min working       seconds below 80
  1 / 0                          5000 s           99                      0
  10 / 0                          500 s           90                      0
  25 / 0                          200 s           75                    200
  0 / 10                          481 s          100                      0
  10 / 10                         250 s           90                      0
  0 / 25                          181 s          100                      0
B. a build that crashes on start, 10-minute progress deadline
  readiness gate, 10 / 0             after  600 s:  90 of 100 working, lowest  90,   0 s below 80 (stalled: roll back)
  readiness gate, 0 / 10             after  600 s: 100 of 100 working, lowest 100,   0 s below 80 (stalled: roll back)
  no gate (started = done), 10 / 0   after  500 s:   0 of 100 working, lowest   0, 400 s below 80 (the rollout finished)
C. stopping one instance that serves 100 requests/s (durations log-normal, median 100 ms), 1,000 stops
  failed requests a stop: killed at once 519.7 | deregistered, killed after 5 s 20.69 | deregistered, 5 s + 20 s drain, then killed 0.004
  (3,020,325 requests were running at the SIGTERM or arrived in the 30 s after it, over the 1,000 stops)
```

What it shows:
- **maxUnavailable is a capacity decision.** With 80 of 100 instances needed, 25 unavailable is faster than 10 (200 s against 500 s), but the service was short of capacity for the whole 200 s. Set it from the headroom you really have: here at most 20.
- **maxSurge buys both:** 25 extra instances finished in 181 s with all 100 working. It costs spare quota or capacity for the duration of the rollout.
- **Readiness gates contain bad builds.** A build that crashes on start never became ready; the gated rollout stalled with 90 working (or 100 with surge only), and the progress deadline triggered rollback. Without a gate, "started" counted as done and the rollout "finished" with 0 working instances.
- **Drain, in this order:** deregister from the load balancer, wait until it has stopped sending (5 s here), let in-flight requests finish (20 s here), then stop the process. Killed at once, 519.7 requests failed a stop, most of them arriving in the 5 s the load balancer still sent traffic; killed after deregistration with no drain, 20.69; drained, 0.004. At 1,000 deploys a day of 50 instances each, that's the difference between about 26 million failed requests a day and 200 (as arithmetic from these numbers).

## 10. Deep dive: waves, blast radius and rollback
> **In one line:** expand in steps that each fail small, and make going back the easiest action.
>
> **Picture:** a new recipe served first at one table, then one room, then the whole restaurant.

- **Waves follow failure domains:** canary in one zone → that zone → that region → the others. A bad release then hits one zone before one region, and one region before the world. Regions go in sequence, never in parallel.
- **Bake times cover what metrics can't see quickly:** memory leaks, daily batch jobs, cache expiry. The first wave bakes longest (30 minutes in the estimate); later waves are shorter.
- **Rollback must be cheap and safe:**
  - Keep the previous release's artifact cached and its config versioned.
  - Make database changes backwards-compatible (expand, migrate, contract) so the old code still runs against the new schema.
  - Roll back with the same machinery, but with shorter bakes.
  - Flags (Day 37) let you turn a feature off without a deploy at all.
- **Blue/green** makes the switch and the rollback instant (move traffic back) at the cost of double capacity during the switch; it suits services with few, large instances or a hard cutover.
- **Automatic rollback is the default.** A failed gate, a stalled wave or a missed progress deadline all roll back without a human; humans can pause, promote, or override with an audited reason.

## 11. Deep dive: the controller's reconcile loop (timed)
> **In one line:** reconcile from a full view regularly, react to events in between.
>
> **Picture:** the pilot walks the whole dock every few minutes, and answers each ship's horn at once in between.

```java
import java.util.*;

public class DeployBench {                                                      // a deploy controller's reconcile: full scans of every instance against handling only the changes
    record Inst(int service, int version, boolean healthy) { }
    public static void main(String[] a) {
        int services = 400, n = 200_000; Random r = new Random(68);
        int[] desired = new int[services]; for (int s = 0; s < services; s++) desired[s] = 1 + r.nextInt(3);
        Inst[] actual = new Inst[n]; for (int i = 0; i < n; i++) { int s = i % services; actual[i] = new Inst(s, r.nextInt(100) < 95 ? desired[s] : desired[s] - 1, r.nextInt(1_000) != 0); }
        int[][] events = new int[1_000][]; for (int k = 0; k < events.length; k++) { int i = r.nextInt(n); events[k] = new int[]{ i, r.nextInt(2) == 0 ? desired[i % services] : desired[i % services] - 1, r.nextInt(50) != 0 ? 1 : 0 }; }
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            Inst[] cur = actual.clone(); int loops = 20; long actions = 0; long t0 = System.nanoTime();
            for (int l = 0; l < loops; l++) {                                   // full scan: count, per service, instances to replace and unhealthy ones
                int[] stale = new int[services], sick = new int[services];
                for (Inst x : cur) { if (x.version() != desired[x.service()]) stale[x.service()]++; if (!x.healthy()) sick[x.service()]++; }
                for (int s = 0; s < services; s++) actions += Math.min(stale[s], 10) + sick[s];   // replace up to maxUnavailable 10 a service, restart the sick
            }
            double fullMs = (System.nanoTime() - t0) / 1e6 / loops;
            cur = actual.clone(); int[] stale = new int[services], sick = new int[services];   // event-driven: keep the counts and adjust them per change
            for (Inst x : cur) { if (x.version() != desired[x.service()]) stale[x.service()]++; if (!x.healthy()) sick[x.service()]++; }
            int reps = 2_000; long touched = 0; t0 = System.nanoTime();
            for (int rep = 0; rep < reps; rep++) for (int[] e : events) {
                Inst o = cur[e[0]]; int s = o.service();
                if (o.version() != desired[s]) stale[s]--; if (!o.healthy()) sick[s]--;
                Inst x = new Inst(s, e[1], e[2] == 1); cur[e[0]] = x;
                if (x.version() != desired[s]) stale[s]++; if (!x.healthy()) sick[s]++;
                touched++;
            }
            double evNs = (System.nanoTime() - t0) / (double) touched;
            int st = 0, sk = 0; for (int s = 0; s < services; s++) { st += stale[s]; sk += sick[s]; }
            int st2 = 0, sk2 = 0; for (Inst x : cur) { if (x.version() != desired[x.service()]) st2++; if (!x.healthy()) sk2++; }
            if (round == 0) continue;
            System.out.printf("%,d instances of %d services; %,d actions per full loop%n", n, services, actions / loops);
            System.out.printf("  full reconcile scan        %7.2f ms a loop  (%,.0f instances/ms)%n", fullMs, n / fullMs);
            System.out.printf("  event-driven update        %7.1f ns a change%n", evNs);
            System.out.printf("  after %,d changes the kept counts match a rescan: %b (%,d stale, %,d unhealthy)%n", touched, st == st2 && sk == sk2, st, sk);
        }
    }
}
```

Real output (JDK 21):

```text
200,000 instances of 400 services; 4,213 actions per full loop
  full reconcile scan           0.47 ms a loop  (425,074 instances/ms)
  event-driven update           14.2 ns a change
  after 2,000,000 changes the kept counts match a rescan: true (10,365 stale, 225 unhealthy)
```

What it shows:
- **A full scan is cheap in memory:** 0.47–0.77 ms for 200,000 instances, so the CPU never limits a level-triggered controller ("look at everything, fix the difference"). The real costs are reading state from the API and the cluster, and the actions themselves.
- **Events are cheaper still:** 13.9–17.3 ns a change, so one full scan costs about as much as 27,000 changes. Controllers react to watch events for speed and resync from a full list now and then to repair anything an event missed. The counts kept from 2,000,000 changes matched a rescan exactly; in a real system a lost or reordered event is exactly what the periodic resync is for.

## 12. Consistency: one rollout at a time, and safe concurrency
> **In one line:** one leader drives rollouts, one rollout per service, and every step is idempotent.
>
> **Picture:** only one harbour master gives orders, and an order repeated is not obeyed twice.

- **One active orchestrator** (leader election, Day 38), with fencing tokens, so two leaders never drive the same rollout after a failover.
- **One active rollout per service**, enforced by the rollouts table. A newer release supersedes; a lock or freeze blocks new ones.
- **Desired state, not commands:** controllers converge on "service X runs release R in zone Z", so a retried or duplicated step has no extra effect.
- **Gate verdicts are recorded with their inputs:** the metric values and statistic stored with the verdict, so a decision can be explained and audited later.
- **Shared dependencies:** a config or a library change that reaches many services at once gets its own staged rollout across services, because otherwise one bad change starts many rollouts at the same moment.

## 13. Failures and changes
> **In one line:** what breaks, and what the system does.
>
> **Picture:** the harbour's storm plan.

- **The orchestrator dies mid-rollout:** a new leader reads the rollout's state and continues from the current wave; desired state already written stays.
- **The metrics store is down:** gates can't decide; the rollout pauses (never passes on missing data).
- **A bad release slipped through all waves:** one-action rollback to the previous release with short bakes; alert the owner; post-incident, tighten gates.
- **A region is having an incident:** freeze rollouts there automatically; emergency fixes need an approval and follow a shorter plan.
- **The registry is slow:** pre-pull images before a wave starts; regional mirrors; rollouts wait rather than time out instances.
- **A rollout stalls (never ready):** progress deadline, then rollback (section 9).
- **Rolling out the deploy system itself:** with an older copy of itself kept able to roll it back.

## 14. Java built-ins used today, explained
> **In one line:** the few JDK pieces behind the programs.
>
> **Picture:** the tools in the harbour master's drawer.

- `Math.log1p(-p)` and `Math.log(1 - u)`: the geometric gap between failures, for exact binomial counts without drawing every request.
- `Random.nextGaussian()`: log-normal request durations (`exp` of a normal).
- `ArrayList` with an `Iterator.remove()`: removing drained instances while stepping through the list.
- `record Inst(...)` and arrays of counters per service: the controller's view.
- `System.nanoTime()` and a warm-up round before the timed one.

## 15. Common mistakes
> **In one line:** the deploy designs that turn one bug into an outage.
>
> **Picture:** the crew's list of sails that tore.

1. A canary sized by percent instead of requests: too few to see anything on a quiet service.
2. A fixed error threshold instead of a comparison with a baseline.
3. Re-checking the canary every minute with the same threshold, and calling every failure real.
4. Treating "process started" as "ready".
5. maxUnavailable larger than the capacity headroom.
6. Killing instances before the load balancer has stopped sending to them.
7. Rolling all regions at once, or zones in parallel.
8. Schema changes the previous release can't run against, so rollback breaks.
9. Rollback that needs a human to notice and decide.
10. Gates that pass when metrics are missing.
11. A deploy system the running services depend on.
12. One global change (config, library) rolled to every service at the same time.

## 16. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the harbour master's inspection before a ship leaves.

- Waves by zone and region, with bake times, and the first wave sized by requests.
- Canary against a same-size baseline, one test per metric, a threshold that accounts for repeated looks.
- Readiness, liveness and a progress deadline; maxUnavailable from real headroom; maxSurge where capacity allows.
- Draining order: deregister, wait, drain, stop.
- Automatic rollback; previous artifacts cached; expand-migrate-contract schema changes.
- One leader, one rollout per service, idempotent desired state, audited overrides.
- Locks, freezes, emergency path with approval.
- The data plane runs without the deploy system.

## 17. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards in the harbour master's pocket.

1. **Canary, rolling update or blue/green?** A rolling update replaces instances; a canary is its first small wave with a comparison; blue/green switches all at once with instant rollback, at double capacity.
2. **How does a canary decide?** Compare canary and baseline of the same size, per metric, with a statistical test; here z > 3 on error rates.
3. **How big and how long?** Big enough in requests to see the change you care about: a 2× error rate was caught 22.4% of the time with 3,000 requests, every time with 45,000; 1.3× needed about 180,000.
4. **Why not a fixed threshold?** It misses regressions below it: "over 1%" never caught 1.3× errors and caught 2× (exactly 1%) half the time.
5. **Can you stop the canary early?** Yes, but repeated looks raise false alarms: 0.9% of good builds failed against about 0.1%; use a stricter or sequential threshold.
6. **What's maxUnavailable for?** The capacity you can lose during a rollout: 25 of 100 with 80 needed left the service short for 200 s.
7. **What's maxSurge for?** Extra instances so none go out of service: 181 s with all 100 working.
8. **What stops a crash-looping build?** Readiness gates and a progress deadline: stalled at 90 working instead of 0.
9. **How do you stop instances safely?** Deregister, wait for the LB, drain, stop: 0.004 failed requests a stop against 519.7.
10. **How do you make rollback safe?** Same machinery, cached artifacts, and schema changes the old code can run with.
11. **What if the deploy system is down?** Rollouts pause; services keep running. Nothing in the data plane calls it.
12. **Full reconcile or events?** Both: events for speed, periodic full resync for correctness; a full scan of 200,000 instances took 0.47–0.77 ms here.

## 18. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the harbour's incident book.

1. **A release passed its canary and then raised errors everywhere.** The canary was too small to see it (a 1% canary for 5 minutes); size it by requests or bake longer.
2. **Good releases fail canaries every few days.** Repeated checks with a loose threshold, or a threshold without a baseline; use z > 3 or a sequential test and a same-size baseline.
3. **Every deploy causes a short latency spike and some 502s.** Instances stopped before the load balancer stopped sending; deregister, wait, drain.
4. **A deploy took the service down although the canary was fine.** maxUnavailable above the headroom, or a later wave in all regions at once.
5. **A crash-looping build reached every instance.** Readiness wasn't checked; "started" counted as done.
6. **Rollback made things worse.** The new release had changed the schema in a way the old code can't read; expand-migrate-contract.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the harbour master's homework and pocket card.

- **Practice:** [Day 68 practice problems](day-68-practice-problems.md): estimates (A1–A3), design answers (B1–B3), and six coding tasks checked against Python (C1–C6).
- **Quick revision:**
  - Size canaries in requests; compare with a same-size baseline.
  - Peeking needs a stricter threshold.
  - Count ready, not started; set a progress deadline.
  - maxUnavailable ≤ headroom; maxSurge when you can.
  - Deregister, wait, drain, stop.
  - Waves by zone, then region, one at a time; automatic rollback.
