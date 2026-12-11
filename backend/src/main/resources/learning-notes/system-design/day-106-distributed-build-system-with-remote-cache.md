# System Design Day 106: A Distributed Build System with a Remote Cache and Remote Execution, like Bazel with a remote cache, Gradle's build cache, Turborepo or Nx (give 2,500 engineers and 8,000 CI builds a day **builds that only redo what changed**: every action is named by a digest of **all** its inputs, results live in an **action cache** and a **content-addressed store** shared by everyone, missing work runs on a pool of remote workers in critical-path order, and the cache must never hand out a wrong result)

**Goal:**
- Design the system end to end: a **build client** that turns the build graph into actions, an **action cache** (action key → result), a **content-addressable store (CAS)** for every file by its digest, a **remote execution** service (scheduler + sandboxed workers), and the rules that keep it correct: **hermetic actions**, keys that cover every input, **ABI jars for early cutoff**, **never caching failures**, **checking that blobs still exist**, and **only trusted machines writing**.
- Understand where the speed comes from: on 300 simulated commits a shared cache cut executed actions to **3.0%** of a no-cache CI, an ordinary commit's build from **8.6 to 2.2 minutes** on 64 workers, and a developer's first build on a fresh checkout from **1,630 actions to 0**.
- Understand where the danger comes from: a key that misses one input (the compiler flags, the dependencies, a config file) **silently serves wrong outputs** to everyone; the simulation's planted bugs did so for up to 185,134 action results.
- Know the numbers: about 125 CPU-hours for one full build of a 30,000-target repository, 1,250 executor cores on average for CI with the cache (41,667 without), 43,000 cache lookups a second, 11 TB a day into the CAS, and what hashing, lookups and scheduling cost in Java.
- Ready for: "Design a distributed build system", "How does Bazel's remote cache work?", "Why are hermetic builds important?", "How do you keep a build cache correct?", "How do you schedule a DAG on N machines?", "Why did our cache hit rate drop to zero?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real build system, repository or cache was involved:
  - The sizes and rates in the estimates are my assumptions.
  - The build graph, the commits, the developers, the durations and the flaky tests in the simulation are generated from seeds.
  - What I say about named systems (Bazel and its Remote Execution API with the `ActionCache`, `ContentAddressableStorage`, `ByteStream` and `Execution` services; Bazel's interface jars; `--remote_download_minimal`, "build without the bytes"; Gradle's build cache and compile avoidance; Turborepo and Nx hashing task inputs; remote execution services such as BuildBuddy, EngFlow and Buildbarn) is as I know it from their public documentation and talks. I didn't run any of them here; check current documentation before quoting details.
- `BuildEstimates` and `BuildSim` print the same output every run: the same md5 on 6 runs (`694cec69` and `03c26cae`), and the pasted outputs are a 7th run.
- `BuildBench` times hashing, key building, lookups and the simulation's own build and scheduler (best of 5 or 20 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`BuildSim`), with its checks:** one generated build graph of 1,200 library compiles in 10 layers (3,069 source files), 400 test runs and 30 binary links, and a history of 300 commits on main. Each world builds **every target** at each step, keeps the action cache and the CAS in memory, and computes each action's key from its inputs:
  1. **CI on fresh machines:** every commit built with no cache, with a shared remote cache, and with the cache but without ABI jars; the executed actions of every build scheduled on 64 workers (critical path first, and first-come first-served) and on 8.
  2. **Developers:** CI builds all of main, then 40 developers each check out a main commit and build 5 times, adding one edit per build: with only their own disk cache, or also reading the shared cache.
  3. **Hostile inputs:** 15 libraries embed a timestamp in their jars, 10 read a config file, and developer 7 has a broken compiler; developers build each new commit before CI does.
  4. **A small cache:** the CAS limited to 1%, 3% and 10% of what the unlimited one held, evicting the least recently used blobs, with CI and the 40 developers.
  - **The checks:** every action's output equals what a **clean build** of the same sources would produce; no action is executed whose result was still in a cache the build could read (wasted work); no cached test failure is ever served; no build fails to fetch a blob; every schedule starts an action only after all its inputs finished and never runs more than W at once.
  - **An independent check:** `xcheck.py` reads the graph and the commits from a dump mode of the same program and **re-runs every build of every world in Python**, with no hashing at all: each key and each output is a tuple of its inputs, interned to a small integer, so two keys are equal only if every input is equal. It compares the executed actions of every build, the counters, the evictions and every schedule (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - **My first small-cache world never evicted anything that mattered:** with CI alone, each build touches all the blobs it needs, so even a cache at 3% kept the working set and showed "0 entries with a blob missing". I added the 40 developers (who check out older commits) and a 1% cache (smaller than one build's outputs); now the eviction costs show, and the planted bug `CAS_NOT_CHECKED` is caught.
  - **The planted bug `DEVS_WRITE_CACHE` was not caught at first:** developers built only after CI had built every commit, so the broken compiler never produced a key anyone else needed. The hostile world now lets developers build a new commit **before** CI does, which is when a poisoned write matters.
  - The cold build's line printed one "lower bound"; it now prints both bounds (the longest chain, 6.5 minutes, and total work / 64, 8.6 minutes), because the larger one hid the smaller.
  - `xcheck.py` compared a "wasted executions" counter that the Python never computes (0 by construction); I removed it from the comparison rather than show a trivially equal number.
  - One estimates line was reworded and one was removed.

**What you'll be able to do after this:**
- Design a remote cache and remote execution service, and explain exactly what goes into an action key and why.
- Find the cause of a cache hit rate of zero, of a wrong artifact served from cache, and of slow builds despite many workers.
- Size the executor pool, the cache and the network for a monorepo.

---

## 1. The problem
A big repository (a monorepo of 30,000 targets) takes **125 CPU-hours** to build and test from scratch. Yet a typical commit changes 2 or 3 files. If every CI run and every engineer rebuilt everything, CI alone would need about 42,000 cores. The goal is to **do each piece of work once, for everyone**, and to run the remaining work on many machines at once, without ever producing a different result from a clean build.

> **Picture:** a huge shared kitchen where every recipe card says exactly which ingredients (by batch number) and which oven settings it uses. Before cooking, a cook looks the card up in a shared pantry book: if anyone has cooked that exact card before, the dish is taken from the pantry; otherwise it's cooked, and the result is shelved under that card for the next cook. A card that forgets to mention an ingredient lets someone take the wrong dish.

**How it works in one paragraph:** the build tool (Bazel, Gradle, Buck2, Pants, Turborepo) knows the graph of targets. Each target becomes one or more **actions**: run this command, in this environment, on these input files, producing these output files. An action's **key** is a digest of the command line, the environment, the toolchain and the digests of every input file. Before running an action, the client asks the **action cache** for the key; on a hit it gets the digests of the outputs, which live in the **CAS**, and downloads them only if needed. On a miss, the action runs (locally, or on a **remote executor** that fetches the inputs from the CAS), and the result is stored. Because outputs are named by content, an action whose inputs didn't change gets the same key everywhere: on CI, on every laptop, on every branch.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Action** | One command with declared inputs and outputs (compile a library, run a test, link a binary) |
| **Digest** | A content hash plus size (SHA-256 in Bazel's API); equal digests mean equal bytes |
| **Action key** | The digest of everything that can change the output: command, environment, platform, toolchain, input digests |
| **Action cache (AC)** | A map from action key to the action's result: exit code and output digests |
| **CAS** | Content-addressable storage: a map from digest to bytes (sources, outputs, logs) |
| **Hermetic action** | One whose output depends only on its declared inputs (no network, no clock, no undeclared files) |
| **Deterministic action** | One that produces the same bytes from the same inputs (no timestamps, random ids or ordering of a hash set) |
| **ABI jar / interface jar** | A jar of only the public signatures; dependents compile against it, so an implementation-only change doesn't rebuild them |
| **Early cutoff** | Stopping a rebuild wave when an action's output is unchanged although its inputs changed |
| **Remote execution** | Running actions on a pool of workers that fetch inputs from the CAS and write outputs back |
| **Critical path** | The longest chain of dependent work in the graph: no number of workers can build faster |
| **Build without the bytes** | Downloading only the outputs the user asked for; intermediate outputs stay in the CAS |

## 3. Step 1: requirements
**Functional:**
- Look up an action result by key; store a result (trusted writers only).
- Store and fetch blobs by digest; tell a client which of a list of digests are missing (so it uploads only those).
- Execute an action remotely: fetch inputs, run in a sandbox, store outputs, return the result; stream progress.
- Record each build (targets, actions, hits, timings, failures) for dashboards and debugging.

**Non-functional:**
- **Correctness above all:** a hit must give exactly what executing the action would give. A slow build is an annoyance; a wrong binary is an incident.
- **Speed:** cache lookups in a few milliseconds, batched; a typical CI build in minutes, a developer's incremental build in seconds.
- **Scale (section 4):** 40,000+ lookups a second on average, 10+ TB a day of new blobs, thousands of executor cores.
- **Availability:** if the cache is down, builds fall back to local execution (slower, still correct).
- **Security:** only CI (or the remote executors themselves) may write results; anyone's laptop could hold a modified compiler.
- **Cost:** keep hot data on fast storage, age out the rest; don't download what nobody needs.

**Out of scope:** writing the build rules themselves, dependency resolution from Maven Central (Day 8), release and deploy (Day 68).

## 4. Step 2: estimates
> **In one line:** a full build of 125 CPU-hours makes a shared cache mandatory: with it, CI needs about 1,250 cores on average instead of 41,667; the cache answers about 43,000 lookups a second and takes in about 11 TB a day.
>
> **Picture:** the platform team's capacity spreadsheet, with each assumption in its own cell.

```java
// Step 2 estimates for Day 106: the inputs are my assumptions, printed with each answer.
public class BuildEstimates {
    static void p(String q, String a) { System.out.printf("  %-88s %s%n", q, a); }
    public static void main(String[] args) {
        double targets = 30_000, actions = 45_000, avgSec = 10, engineers = 2_500, ciBuilds = 8_000, devBuildsPerDay = 30, executedShare = 0.03;
        double outMB = 1.0, peak = 3;
        System.out.println("== The repository and the people (assumptions) ==");
        p("targets; actions in a full build (compiles, tests, links); average action time", String.format("%,.0f; %,.0f; %.0f s", targets, actions, avgSec));
        p("engineers; CI builds a day (pull requests and main); developer builds a day each", String.format("%,.0f; %,.0f; %.0f", engineers, ciBuilds, devBuildsPerDay));
        double fullCpuH = actions * avgSec / 3600;
        System.out.println("== Work ==");
        p("one full build from scratch", String.format("%,.0f CPU-hours (%.1f hours on a 16-core laptop)", fullCpuH, fullCpuH / 16));
        p("CI without a cache: every build is a full build", String.format("%,.0f CPU-hours a day = %,.0f cores busy all day", ciBuilds * fullCpuH, ciBuilds * fullCpuH / 24));
        double ciCpuH = ciBuilds * fullCpuH * executedShare;
        p("CI with a shared cache, 3% of actions executed (simulation: 3.0% overall, 2.4% on ordinary commits)", String.format("%,.0f CPU-hours a day = %,.0f cores on average, %,.0f at a 3x peak", ciCpuH, ciCpuH / 24, ciCpuH / 24 * peak));
        double devCpuH = engineers * devBuildsPerDay * actions * 0.002 * avgSec / 3600;
        p("developer builds with the shared cache (0.2% executed: a few edited targets)", String.format("%,.0f CPU-hours a day", devCpuH));
        System.out.println("== Cache traffic ==");
        double lookups = (ciBuilds + engineers * devBuildsPerDay) * actions;
        p("action-cache lookups a day (every action of every build asks once)", String.format("%,.0f = %,.0f/s on average, %,.0f/s at peak", lookups, lookups / 86400, lookups / 86400 * peak));
        double written = ciBuilds * actions * executedShare * outMB / 1e6;
        p("bytes written to the CAS a day by CI (executed actions x 1 MB of outputs)", String.format("%.1f TB", written));
        p("kept 14 days hot, before deduplication of identical outputs", String.format("%.0f TB", written * 14));
        double perBuild = actions * outMB / 1e3;
        p("downloading every output of a full build (all cache hits) to a laptop", String.format("%.0f GB: at 100 MB/s, %.0f minutes", perBuild, perBuild * 1e3 / 100 / 60));
        p("downloading only the final outputs (\"build without the bytes\": 2% of the bytes)", String.format("%.1f GB: %.0f s", perBuild * 0.02, perBuild * 0.02 * 1e3 / 100));
        System.out.println("== Remote execution ==");
        double workers = ciCpuH / 24 * peak * 1.25;
        p("executor cores for CI at peak with 25% headroom", String.format("%,.0f", workers));
    }
}
```

Real output (JDK 21):

```text
== The repository and the people (assumptions) ==
  targets; actions in a full build (compiles, tests, links); average action time           30,000; 45,000; 10 s
  engineers; CI builds a day (pull requests and main); developer builds a day each         2,500; 8,000; 30
== Work ==
  one full build from scratch                                                              125 CPU-hours (7.8 hours on a 16-core laptop)
  CI without a cache: every build is a full build                                          1,000,000 CPU-hours a day = 41,667 cores busy all day
  CI with a shared cache, 3% of actions executed (simulation: 3.0% overall, 2.4% on ordinary commits) 30,000 CPU-hours a day = 1,250 cores on average, 3,750 at a 3x peak
  developer builds with the shared cache (0.2% executed: a few edited targets)             18,750 CPU-hours a day
== Cache traffic ==
  action-cache lookups a day (every action of every build asks once)                       3,735,000,000 = 43,229/s on average, 129,688/s at peak
  bytes written to the CAS a day by CI (executed actions x 1 MB of outputs)                10.8 TB
  kept 14 days hot, before deduplication of identical outputs                              151 TB
  downloading every output of a full build (all cache hits) to a laptop                    45 GB: at 100 MB/s, 8 minutes
  downloading only the final outputs ("build without the bytes": 2% of the bytes)          0.9 GB: 9 s
== Remote execution ==
  executor cores for CI at peak with 25% headroom                                          4,688
```

- **Work:** 45,000 actions of 10 s each is 125 CPU-hours: 7.8 hours on a 16-core laptop. Without a cache, 8,000 CI builds a day are a million CPU-hours.
- **With a cache:** 3% executed (the simulation's measured average) brings CI to 30,000 CPU-hours a day, about 1,250 cores on average and 3,750 at a 3× daytime peak; with 25% headroom, a pool of about 4,700 cores.
- **Developers** add 18,750 CPU-hours a day even at 0.2% executed per build: 75,000 builds a day of a few edited targets each. On laptops that is time people wait; on remote executors it is shared capacity.
- **Lookups:** every action of every build asks the action cache once: 3.7 billion a day, 43,000 a second on average, 130,000 at peak. Clients batch them, and a lookup is a key-value read.
- **Bytes:** CI writes about 11 TB a day of outputs (151 TB over 14 days before deduplication).
- **Downloads:** fetching every output of a full build is 45 GB, 8 minutes at 100 MB/s. Downloading only the final outputs (2% of the bytes) takes 9 s. With remote execution, intermediate files never need to leave the data centre.

## 5. Step 3: the API
The shape follows Bazel's Remote Execution API (gRPC), as I know it; Gradle's HTTP build cache is a simpler `GET`/`PUT` by key.

```text
ActionCache.GetActionResult(instance, action_digest) -> ActionResult | NOT_FOUND
ActionCache.UpdateActionResult(instance, action_digest, ActionResult)     // trusted clients only
ContentAddressableStorage.FindMissingBlobs(instance, [digest]) -> [digest]  // which of these do you lack?
ContentAddressableStorage.BatchUpdateBlobs / BatchReadBlobs                  // many small blobs per call
ByteStream.Write("uploads/{uuid}/blobs/{hash}/{size}") / Read("blobs/{hash}/{size}")   // big blobs, resumable
Execution.Execute(instance, action_digest, skip_cache_lookup) -> stream Operation(ExecuteResponse)
Execution.WaitExecution(operation_name) -> stream Operation                  // re-attach after a disconnect
Capabilities.GetCapabilities(instance) -> digest functions, limits, supported features
```

- **Action** = digest of a `Command` (arguments, environment variables, output paths), digest of the **input root** (a Merkle tree of `Directory` messages: each directory lists files by name and digest and subdirectories by digest), platform properties (OS, CPU, container image) and a timeout.
- **ActionResult** = exit code, output files and directories (paths and digests), digests of stdout and stderr, and execution metadata (worker, timings).
- **Why a Merkle tree for inputs:** two actions sharing a directory of 10,000 files share its digest; the client uploads a changed subtree only, and the server can check a whole input root with one digest.
- **Uploads before execution:** the client calls `FindMissingBlobs` for all input digests, uploads only the missing ones, then calls `Execute`.
- **Build events:** a separate stream (Bazel's Build Event Protocol, as I know it) reports targets, test results and timings to a results UI.

## 6. Step 4: the data model
| Store | Key | Value | Size and notes |
|---|---|---|---|
| Action cache | action digest (32 bytes) | `ActionResult` (~0.5–5 KB) | billions of lookups a day; small values, fits a KV store (Redis, Bigtable, a sharded RocksDB) |
| CAS | blob digest (hash + size) | bytes, from 0 to GBs | 10+ TB a day; object storage (S3/GCS) for capacity, an SSD tier in front for hot blobs; deduplicated by construction |
| Blob metadata | digest | last access time, size, reference count or generation | drives eviction; can live next to the blob or in a table |
| Execution queue | operation id | action digest, platform, priority, state, worker | per-platform queues; operations kept for minutes to hours |
| Build records | build id | targets, action list with hit/miss/timing, logs' digests | for dashboards and "why was this slow?"; days to months |
| Access policy | instance + principal | read / write | CI service accounts write; humans read |

- **AC entries point into the CAS.** The two can disagree after eviction: an AC entry whose outputs are gone is useless. Clients (or the server) must check that the outputs exist before treating it as a hit (the simulation's `CAS_NOT_CHECKED` bug).
- **Partitioning:** both stores shard by digest (uniformly random, so no hot shards by design); the busiest blobs (compilers, the JDK, core libraries) are read by every action and benefit from per-node caches.
- **Instances (namespaces):** separate caches per repository or per trust level, so a test instance can't poison production builds.

## 7. Step 5: the high-level design
```text
 developer laptops / CI runners (Bazel client: graph -> actions -> keys)
            |  gRPC (lookups, uploads, executes), auth
            v
   +-------------------- load balancer --------------------+
   |                                                        |
 cache frontends (stateless)                       execution service
   |        |                                       |  scheduler: per-platform queues, priorities,
   |        v                                       |  critical-path hints, retries, deduplication
   |   action cache (sharded KV, replicated)        v
   |                                          executor pool (thousands of cores)
   v                                            each worker: local CAS cache on SSD,
 CAS: SSD tier (hot) -> object storage (cold)   sandbox (container / namespaces), no network
            ^                                           |
            +--------- outputs uploaded -----------------+
 build event service -> results UI, metrics (hit rate, critical path, flaky tests)
```

- **The client** does the expensive thinking: it analyses the graph, computes keys bottom-up (an action's key needs the digests of its inputs, which are outputs of earlier actions), and decides per action: cache hit, remote execute, or local.
- **Cache frontends** are stateless gRPC servers in front of the KV store and the CAS; they batch, authenticate, and enforce "only CI writes".
- **The execution service** queues actions per platform, deduplicates identical actions in flight (two builds asking for the same key wait for one execution), and dispatches to workers. Workers keep a local cache of hot blobs (the JDK, compilers, core libraries), so an action's inputs are usually already there.
- **Sandboxing** on workers is what makes actions hermetic: only declared inputs are visible, no network, a fixed environment and clock-independent tools.
- **The build event service** stores per-build records: which actions missed and why (a key diff between two builds is the most useful debugging tool).

## 8. Deep dive: action keys, hermeticity and early cutoff
**The key must include everything that can change the output, and nothing else:**
- the command line (compiler flags: the simulation's flag change at commit 150 rebuilt all 1,630 actions, correctly);
- the environment variables passed to the action, and the platform (OS, CPU architecture, container image);
- the toolchain (the compiler binary's digest, not just its name: a laptop with a patched `javac` must not share keys with CI);
- every input file's **content digest**, including the outputs of dependencies.
- **Missing one input** is the worst bug a build cache can have: results computed for different inputs are served as if they matched. In the simulation, `KEY_IGNORES_FLAGS` served 121,185 wrong results after the flag change, `KEY_OWN_SOURCES_ONLY` (dependencies left out) 185,134, and `UNDECLARED_INPUT` (a config file read but not declared) 13,300.
- **Including something irrelevant** (a timestamp, the absolute path of the checkout, the machine name, a file's modification time) makes keys differ for identical work: the hit rate collapses. `MTIME_KEYS` (keys from file times, new on every fresh CI checkout) executed 474,110 actions whose results were already in the cache.

**Hermetic and deterministic:**
- **Hermetic** (only declared inputs) is about correctness; sandboxes enforce it by hiding everything else.
- **Deterministic** (same inputs give the same bytes) is about efficiency: a jar with a build timestamp is different every time it is rebuilt, so its dependents' keys change too. In the simulation, 15 libraries with timestamps cost **52 extra executions** over 300 commits (15,143 vs 15,091), because each rebuild of one of them also rebuilt its direct dependents; small here, but in real repositories timestamps in widely used artifacts are a classic cause of low hit rates. Fixes: tools that strip timestamps and sort entries (reproducible builds), fixed `SOURCE_DATE_EPOCH`, zip entries with a fixed time.

**Early cutoff with ABI jars:**
- If library A changes only inside a method body, its full jar changes but its public API doesn't. Dependents that compile against A need only the API.
- So a compile action's key includes the **ABI jars** of its dependencies (Bazel's interface jars, Gradle's compile avoidance, as I know them); only tests and links, which run the code, use the full jars.
- In the simulation, 80% of changes are implementation-only. Without ABI jars, CI executed **26,645** actions instead of 14,888 (1.8×). The planted bug `NO_EARLY_CUTOFF` is the same thing, caught by the "wasted executions" check: 11,757 executions repeated a compile with exactly the same source files and dependency APIs as an earlier one whose result was in the cache.
- Early cutoff also happens naturally for deterministic actions: if an action re-runs and produces the same bytes, its dependents' keys are unchanged.

## 9. The simulation: CI, developers, hostile inputs and a small cache
> **In one line:** a shared cache executed 3.0% of the actions a no-cache CI did and served developers' fresh checkouts entirely from cache; keys that miss an input, caches that hand out failures or missing blobs, untrusted writers and broken schedulers are each caught by a check.
>
> **Picture:** a time-lapse of the shared kitchen over 300 days: a few cards cooked each day, everything else taken from the pantry.

```java
import java.io.*;
import java.util.*;

// System Design Day 106: a distributed build system with a remote cache (action cache + CAS) and remote execution, simulated.
public class BuildSim {
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return BUGS.contains(b); }
    static long mix(long z) { z += 0x9e3779b97f4a7c15L; z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }
    static final class Hs { long h = 0x51ed2701L; Hs add(long x) { h = mix(h ^ x); return this; } }

    // ---------------- the build graph: libraries (compile), tests (run), binaries (link) ----------------
    static final int LIBS = 1200, TESTS = 400, BINS = 30, LAYERS = 10, N = LIBS + TESTS + BINS;
    static int[][] files = new int[LIBS][], deps = new int[LIBS][], closure = new int[BINS][], preds = new int[N][], succs = new int[N][];
    static int[] testLib = new int[TESTS], dur = new int[N]; static long[] sizeFull = new long[LIBS], sizeAbi = new long[LIBS], sizeOut = new long[N];
    static int nFiles; static boolean[] nondet = new boolean[LIBS], readsCfg = new boolean[LIBS];
    static void makeGraph() {
        Random r = new Random(1061);
        for (int i = 0; i < LIBS; i++) {
            int L = i * LAYERS / LIBS; TreeSet<Integer> d = new TreeSet<>();
            if (L > 0) for (int k = 1 + r.nextInt(5); k > 0; k--) {
                if (r.nextInt(10) < 3) d.add(r.nextInt(10));                  // the 10 core libraries everyone uses
                else { int lo = Math.max(0, L - 3) * LIBS / LAYERS, hi = L * LIBS / LAYERS; d.add(lo + r.nextInt(hi - lo)); }
            }
            deps[i] = d.stream().mapToInt(x -> x).toArray();
            files[i] = new int[1 + r.nextInt(4)]; for (int k = 0; k < files[i].length; k++) files[i][k] = nFiles++;
            double u = r.nextDouble(); dur[i] = 2000 + (int) (40000 * u * u * u);
            sizeFull[i] = 20_000 + (long) (2_000_000 * Math.pow(r.nextDouble(), 2)); sizeAbi[i] = 5_000 + (long) (200_000 * Math.pow(r.nextDouble(), 2));
        }
        for (int t = 0; t < TESTS; t++) { testLib[t] = r.nextInt(LIBS); dur[LIBS + t] = 5000 + (int) (200000 * Math.pow(r.nextDouble(), 4)); sizeOut[LIBS + t] = 10_000 + r.nextInt(50_000); }
        for (int b = 0; b < BINS; b++) {
            TreeSet<Integer> c = new TreeSet<>(); Deque<Integer> st = new ArrayDeque<>();
            for (int k = 2 + r.nextInt(5); k > 0; k--) st.push(7 * LIBS / LAYERS + r.nextInt(3 * LIBS / LAYERS));
            while (!st.isEmpty()) { int x = st.pop(); if (c.add(x)) for (int d : deps[x]) st.push(d); }
            closure[b] = c.stream().mapToInt(x -> x).toArray(); dur[LIBS + TESTS + b] = 20000 + r.nextInt(40000); sizeOut[LIBS + TESTS + b] = 50_000_000 + r.nextInt(100_000_000);
        }
        List<Integer> ids = new ArrayList<>(); for (int i = 0; i < LIBS; i++) ids.add(i);
        Collections.shuffle(ids, r); for (int k = 0; k < 15; k++) nondet[ids.get(k)] = true; for (int k = 15; k < 25; k++) readsCfg[ids.get(k)] = true;
        List<List<Integer>> sc = new ArrayList<>(); for (int a = 0; a < N; a++) sc.add(new ArrayList<>());
        for (int a = 0; a < N; a++) {
            int[] p;
            if (a < LIBS) p = deps[a];
            else if (a < LIBS + TESTS) { int l = testLib[a - LIBS]; TreeSet<Integer> s = new TreeSet<>(); s.add(l); for (int d : deps[l]) s.add(d); p = s.stream().mapToInt(x -> x).toArray(); }
            else p = closure[a - LIBS - TESTS];
            preds[a] = p; for (int x : p) sc.get(x).add(a);
        }
        for (int a = 0; a < N; a++) succs[a] = sc.get(a).stream().mapToInt(x -> x).toArray();
    }

    // ---------------- the source tree and its history ----------------
    static final int COMMITS = 300, FLAG_COMMIT = 150; static final int[] CFG_COMMITS = {60, 180, 240};
    static int[][] verAt = new int[COMMITS][], apiAt = new int[COMMITS][]; static int[] flagsAt = new int[COMMITS], cfgAt = new int[COMMITS];
    static int[] changesAt = new int[COMMITS], apiChangesAt = new int[COMMITS];
    static void makeHistory() {
        Random r = new Random(1062); int[] ver = new int[nFiles], api = new int[nFiles]; int flags = 0, cfg = 0;
        for (int c = 0; c < COMMITS; c++) {
            if (c > 0) for (int k = 1 + r.nextInt(4); k > 0; k--) {
                double u = r.nextDouble(); int lib = u < 0.15 ? r.nextInt(10) : u < 0.85 ? LIBS / 2 + r.nextInt(LIBS / 2) : r.nextInt(LIBS);
                int f = files[lib][r.nextInt(files[lib].length)]; ver[f]++; changesAt[c]++;
                if (r.nextInt(5) == 0) { api[f]++; apiChangesAt[c]++; }
            }
            if (c == FLAG_COMMIT) flags++;
            for (int x : CFG_COMMITS) if (c == x) cfg++;
            verAt[c] = ver.clone(); apiAt[c] = api.clone(); flagsAt[c] = flags; cfgAt[c] = cfg;
        }
    }
    static final class Tree { int[] ver, api; int flags, cfg; Tree(int c) { ver = verAt[c].clone(); api = apiAt[c].clone(); flags = flagsAt[c]; cfg = cfgAt[c]; } }

    // ---------------- caches: the action cache (key -> outputs) and the content-addressed store (digest -> blob) ----------------
    static final class Entry { long full, abi, semFull, semAbi; boolean fail; long[] blobs; long[] sizes; }
    static final class Cache {
        final HashMap<Long, Entry> ac = new HashMap<>(); final LinkedHashMap<Long, Long> cas = new LinkedHashMap<>(16, 0.75f, true);
        final long cap; final boolean withCas; long used, evictedBytes; int invalidated; final HashMap<Long, Long> correctToUsed = new HashMap<>();
        Cache(long cap, boolean withCas) { this.cap = cap; this.withCas = withCas; }
        boolean allPresent(Entry e) { if (!withCas) return true; for (long b : e.blobs) if (!cas.containsKey(b)) return false; return true; }
        void touch(Entry e) { if (withCas) for (long b : e.blobs) cas.get(b); }
        void put(long key, long correct, Entry e) {
            ac.put(key, e); correctToUsed.put(correct, key);
            if (!withCas) return;
            for (int i = 0; i < e.blobs.length; i++) {
                if (cas.containsKey(e.blobs[i])) { cas.get(e.blobs[i]); continue; }
                cas.put(e.blobs[i], e.sizes[i]); used += e.sizes[i];
                while (used > cap) { Iterator<Map.Entry<Long, Long>> it = cas.entrySet().iterator(); Map.Entry<Long, Long> old = it.next(); used -= old.getValue(); evictedBytes += old.getValue(); it.remove(); }
            }
        }
        boolean validHit(long key) { Entry e = ac.get(key); return e != null && allPresent(e); }
    }

    // ---------------- one world's run: settings and counters ----------------
    static final class Ctx {
        boolean nondetOn, cfgOn; int salt; int[] testRuns = new int[TESTS];
        long executions, hits, wrong, wasted, servedFail, fetchFailed, failedBuilds, execMs;
        List<int[]> executedPerBuild = new ArrayList<>();
    }
    static boolean flaky(int t, int n) { return Long.remainderUnsigned(mix(0xF1A4L ^ (t * 1_000_003L + n)), 1000) < 20; }

    // the clean build: what every output should be (semantic digests, no timestamps, no cache)
    static long[] clean(Tree s, boolean cfgOn) {
        long[] semFull = new long[LIBS], semAbi = new long[LIBS], out = new long[N];
        for (int i = 0; i < LIBS; i++) {
            Hs a = new Hs().add(4).add(s.flags).add(i); for (int f : files[i]) a.add(s.api[f]); semAbi[i] = a.h;
            Hs h = new Hs().add(3).add(s.flags).add(i); for (int f : files[i]) h.add(s.ver[f]); if (cfgOn && readsCfg[i]) h.add(s.cfg);
            for (int d : deps[i]) h.add(semAbi[d]); semFull[i] = h.h; out[i] = semFull[i] ^ semAbi[i] * 31;
        }
        for (int a = LIBS; a < N; a++) { Hs h = new Hs().add(a < LIBS + TESTS ? 6 : 8); for (int p : preds[a]) h.add(semFull[p]); out[a] = h.h; }
        return out;
    }

    static final class Build { boolean[] exec = new boolean[N]; int executed; }
    // build every target of tree s; local (a developer's disk cache) may be null; shared is the remote cache
    static Build build(Ctx ctx, Tree s, Cache local, Cache shared, boolean writeShared, boolean poisoned, int buildIdx, boolean checkWrong) {
        long[] full = new long[LIBS], abi = new long[LIBS], semFull = new long[LIBS], semAbi = new long[LIBS], semOut = new long[N];
        Build B = new Build(); boolean fetchFail = false;
        for (int a = 0; a < N; a++) {
            long correct, used; Hs c = new Hs(), u = new Hs();
            if (a < LIBS) {
                c.add(1).add(s.flags).add(a); u.add(1); if (!bug("KEY_IGNORES_FLAGS")) u.add(s.flags); u.add(a);
                for (int f : files[a]) { c.add(s.ver[f]); u.add(s.ver[f]); }
                if (ctx.cfgOn && readsCfg[a]) { c.add(s.cfg); if (!bug("UNDECLARED_INPUT")) u.add(s.cfg); }
                for (int d : deps[a]) { c.add(abi[d]); if (!bug("KEY_OWN_SOURCES_ONLY")) u.add(bug("NO_EARLY_CUTOFF") ? full[d] : abi[d]); }
            } else {
                int tag = a < LIBS + TESTS ? 5 : 7; c.add(tag).add(s.flags).add(a); u.add(tag); if (!bug("KEY_IGNORES_FLAGS")) u.add(s.flags); u.add(a);
                for (int p : preds[a]) { c.add(full[p]); u.add(full[p]); }
            }
            correct = c.h; used = bug("MTIME_KEYS") ? mix(u.h ^ (buildIdx + 1) * 0x9E37L) : u.h;
            Entry e = null;
            if (local != null && local.validHit(used)) e = local.ac.get(used);
            else if (shared != null && shared.ac.containsKey(used)) {
                Entry x = shared.ac.get(used);
                if (shared.allPresent(x)) { e = x; shared.touch(x); }
                else if (bug("CAS_NOT_CHECKED")) { fetchFail = true; ctx.fetchFailed++; e = x; }
                else shared.invalidated++;
            }
            if (e != null) {
                ctx.hits++; if (e.fail) ctx.servedFail++;
                if (a < LIBS) { full[a] = e.full; abi[a] = e.abi; semFull[a] = e.semFull; semAbi[a] = e.semAbi; semOut[a] = e.semFull ^ e.semAbi * 31; } else semOut[a] = e.semFull;
                continue;
            }
            // a miss: execute the action
            for (Cache k : new Cache[]{local, shared}) if (k != null && k.correctToUsed.containsKey(correct) && k.validHit(k.correctToUsed.get(correct))) { ctx.wasted++; break; }
            ctx.executions++; ctx.execMs += dur[a]; B.exec[a] = true; B.executed++;
            Entry n = new Entry();
            if (a < LIBS) {
                Hs sa = new Hs().add(4).add(s.flags).add(a); for (int f : files[a]) sa.add(s.api[f]);
                Hs sf = new Hs().add(3).add(s.flags).add(a); for (int f : files[a]) sf.add(s.ver[f]); if (ctx.cfgOn && readsCfg[a]) sf.add(s.cfg);
                for (int d : deps[a]) sf.add(semAbi[d]);
                long sA = sa.h, sF = sf.h; if (poisoned) { sA = mix(sA ^ 0xBADL); sF = mix(sF ^ 0xBADL); }
                long fA = sA, fF = sF;
                if (ctx.nondetOn && nondet[a]) { int st = ++ctx.salt; fA = mix(sA ^ st); fF = mix(sF ^ st); }   // a timestamp baked into the jar
                full[a] = fF; abi[a] = fA; semFull[a] = sF; semAbi[a] = sA; semOut[a] = sF ^ sA * 31;
                n.full = fF; n.abi = fA; n.semFull = sF; n.semAbi = sA; n.blobs = new long[]{fF, fA}; n.sizes = new long[]{sizeFull[a], sizeAbi[a]};
            } else {
                Hs h = new Hs().add(a < LIBS + TESTS ? 6 : 8); for (int p : preds[a]) h.add(semFull[p]); semOut[a] = h.h; n.semFull = h.h;
                if (a < LIBS + TESTS) { int t = a - LIBS; n.fail = flaky(t, ctx.testRuns[t]++); }
                n.blobs = new long[]{mix(correct ^ (n.fail ? 0x7E57FA11L : 0x7E579A55L))}; n.sizes = new long[]{sizeOut[a]};
            }
            if (n.fail && !bug("CACHE_FAILED_TESTS")) continue;            // never cache a failure: it may be a flake
            if (local != null) local.put(used, correct, n);
            if (shared != null && writeShared) shared.put(used, correct, n);
        }
        if (checkWrong) { long[] cl = clean(s, ctx.cfgOn); for (int a = 0; a < N; a++) if (semOut[a] != cl[a]) ctx.wrong++; }
        if (fetchFail) ctx.failedBuilds++;
        int[] ex = new int[B.executed]; int k = 0; for (int a = 0; a < N; a++) if (B.exec[a]) ex[k++] = a; ctx.executedPerBuild.add(ex);
        return B;
    }

    // ---------------- remote execution: list scheduling of the executed actions on W workers ----------------
    static long[] bottom(boolean[] exec) {                // the longest chain of executed work from each action to the end
        long[] bl = new long[N];
        for (int a = N - 1; a >= 0; a--) { long m = 0; for (int x : succs[a]) m = Math.max(m, bl[x]); bl[a] = m + (exec[a] ? dur[a] : 0); }
        return bl;
    }
    static final class Sched { long makespan, lower, cpBound, workBound; long[] start, finish; int violations; }
    static Sched schedule(boolean[] exec, int W, boolean cp) {
        long[] bl = bottom(exec), finish = new long[N], start = new long[N], readyAt = new long[N]; int[] left = new int[N];
        Arrays.fill(start, -1); for (int a = 0; a < N; a++) left[a] = preds[a].length;
        PriorityQueue<Integer> ready = new PriorityQueue<>(cp ? (x, y) -> bl[x] != bl[y] ? Long.compare(bl[y], bl[x]) : Integer.compare(x, y)
                                                              : (x, y) -> readyAt[x] != readyAt[y] ? Long.compare(readyAt[x], readyAt[y]) : Integer.compare(x, y));
        PriorityQueue<Integer> running = new PriorityQueue<>((x, y) -> finish[x] != finish[y] ? Long.compare(finish[x], finish[y]) : Integer.compare(x, y));
        Deque<Integer> done = new ArrayDeque<>(); long now = 0, work = 0, maxBl = 0;
        for (int a = 0; a < N; a++) { maxBl = Math.max(maxBl, bl[a]); if (exec[a]) work += dur[a]; }
        for (int a = 0; a < N; a++) if (left[a] == 0) { if (exec[a]) { readyAt[a] = 0; ready.add(a); } else { finish[a] = 0; done.add(a); } }
        int freeW = W;
        while (true) {
            while (!done.isEmpty()) {                           // release successors; cache hits pass straight through
                int x = done.poll();
                for (int y : succs[x]) if (--left[y] == 0) { if (exec[y]) { readyAt[y] = now; ready.add(y); } else { finish[y] = now; done.add(y); } }
            }
            while ((bug("SCHED_OVERCOMMIT") ? freeW >= 0 : freeW > 0) && !ready.isEmpty()) {
                int x = ready.poll(); start[x] = now; finish[x] = now + dur[x]; running.add(x); freeW--;
                if (bug("SCHED_IGNORES_DEPS")) for (int y : succs[x]) if (--left[y] == 0) { if (exec[y]) { readyAt[y] = now; ready.add(y); } else { finish[y] = now; done.add(y); } }
            }
            if (!done.isEmpty()) continue;
            if (running.isEmpty()) break;
            now = finish[running.peek()];
            while (!running.isEmpty() && finish[running.peek()] == now) { int x = running.poll(); freeW++; if (!bug("SCHED_IGNORES_DEPS")) done.add(x); }
        }
        Sched S = new Sched(); S.start = start; S.finish = finish;
        for (int a = 0; a < N; a++) S.makespan = Math.max(S.makespan, finish[a]);
        S.cpBound = maxBl; S.workBound = (work + W - 1) / W; S.lower = Math.max(maxBl, S.workBound);
        // checks: every executed action starts after all its inputs are finished; never more than W running at once
        List<long[]> ev = new ArrayList<>();
        for (int a = 0; a < N; a++) {
            if (exec[a]) { ev.add(new long[]{start[a], 1}); ev.add(new long[]{finish[a], -1}); }
            for (int p : preds[a]) if (exec[a] && start[a] < finish[p]) S.violations++;
        }
        ev.sort((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
        int run = 0; for (long[] e : ev) { run += e[1]; if (run > W) S.violations++; }
        if (S.makespan < S.lower) S.violations++;
        return S;
    }

    static String f(long v) { return String.format("%,d", v); }
    static String min(double ms) { return String.format("%.1f", ms / 60000.0); }

    // ---------------- the worlds ----------------
    static final class WorldCI { Ctx none = new Ctx(), remote = new Ctx(), noAbi = new Ctx(); Cache cache; long[] mk64 = new long[COMMITS], mkFifo = new long[COMMITS], mk8 = new long[COMMITS], lower = new long[COMMITS]; int schedViol; long noneMk, noneLower, coldCp, coldWork; long[][] starts = new long[COMMITS][]; }
    static WorldCI runCI(boolean report) {
        WorldCI w = new WorldCI(); w.cache = new Cache(Long.MAX_VALUE, true);
        boolean[] all = new boolean[N]; Arrays.fill(all, true); Sched sn = schedule(all, 64, true); w.noneMk = sn.makespan; w.noneLower = sn.lower; w.schedViol += sn.violations;
        w.none.executions = (long) N * COMMITS;
        for (int c = 0; c < COMMITS; c++) {
            Build b = build(w.remote, new Tree(c), null, w.cache, true, false, c, true);
            Sched s = schedule(b.exec, 64, true); if (c == 0) { w.coldCp = s.cpBound; w.coldWork = s.workBound; }
            Sched sf = schedule(b.exec, 64, false), s8 = schedule(b.exec, 8, true);
            w.mk64[c] = s.makespan; w.mkFifo[c] = sf.makespan; w.mk8[c] = s8.makespan; w.lower[c] = s.lower; w.schedViol += s.violations + sf.violations + s8.violations;
            long[] st = new long[b.executed]; int k = 0; for (int a = 0; a < N; a++) if (b.exec[a]) st[k++] = s.start[a]; w.starts[c] = st;
        }
        return w;
    }
    static Ctx runNoAbi() {                              // the same history with dependents keyed on full jars (no early cutoff)
        BUGS.add("NO_EARLY_CUTOFF"); Ctx x = new Ctx(); Cache k = new Cache(Long.MAX_VALUE, true);
        for (int c = 0; c < COMMITS; c++) build(x, new Tree(c), null, k, true, false, c, true);
        BUGS.remove("NO_EARLY_CUTOFF"); return x;
    }
    static final int DEVS = 40, DEV_BUILDS = 5, POISONED_DEV = 7;
    static int[] devBase = new int[DEVS]; static int[][] devFile = new int[DEVS][DEV_BUILDS], devApi = new int[DEVS][DEV_BUILDS];
    static void makeDevs() {
        Random r = new Random(1063);
        for (int d = 0; d < DEVS; d++) {
            devBase[d] = 50 + r.nextInt(COMMITS - 50);
            for (int k = 1; k < DEV_BUILDS; k++) { int lib = r.nextInt(10) == 0 ? r.nextInt(LIBS) : LIBS / 2 + r.nextInt(LIBS / 2); devFile[d][k] = files[lib][r.nextInt(files[lib].length)]; devApi[d][k] = r.nextInt(5) == 0 ? 1 : 0; }
        }
    }
    static Tree devTree(int d, int k) {
        Tree t = new Tree(devBase[d]);
        for (int j = 1; j <= k; j++) { t.ver[devFile[d][j]] = 1_000_000 + d * 100 + j; if (devApi[d][j] == 1) t.api[devFile[d][j]] = 1_000_000 + d * 100 + j; }
        return t;
    }
    static final class WorldDevs { Ctx ci = new Ctx(), local = new Ctx(), shared = new Ctx(); long[][] execLocal = new long[DEV_BUILDS][1], execShared = new long[DEV_BUILDS][1]; Cache cache; }
    // CI builds main (writing the shared cache), then each developer builds 5 times: pristine checkout, then one more edit each time
    static WorldDevs runDevs(boolean nondetOn, boolean cfgOn, boolean poisonOn, Cache cacheOverride, boolean devsFirst) {
        WorldDevs w = new WorldDevs(); w.cache = cacheOverride != null ? cacheOverride : new Cache(Long.MAX_VALUE, true);
        for (Ctx x : new Ctx[]{w.ci, w.local, w.shared}) { x.nondetOn = nondetOn; x.cfgOn = cfgOn; }
        if (!devsFirst) for (int c = 0; c < COMMITS; c++) build(w.ci, new Tree(c), null, w.cache, true, false, c, true);
        for (int mode = 0; mode < 2; mode++) {
            Ctx x = mode == 0 ? w.local : w.shared;
            Cache[] disk = new Cache[DEVS]; for (int d = 0; d < DEVS; d++) disk[d] = new Cache(Long.MAX_VALUE, false);
            for (int c = 0; c < COMMITS; c++) {
                // devsFirst: developers who pulled commit c build it before CI does; otherwise CI has already built all of main
                if (mode == 1 && devsFirst && c > 0) build(w.ci, new Tree(c - 1), null, w.cache, true, false, c - 1, true);
                for (int d = 0; d < DEVS; d++) {
                    if (devBase[d] != c) continue;
                    boolean poisoned = poisonOn && d == POISONED_DEV;
                    for (int k = 0; k < DEV_BUILDS; k++) {
                        long before = x.executions;
                        build(x, devTree(d, k), disk[d], mode == 0 ? null : w.cache, mode == 1 && bug("DEVS_WRITE_CACHE"), poisoned, COMMITS + d * DEV_BUILDS + k, !poisoned);
                        (mode == 0 ? w.execLocal : w.execShared)[k][0] += x.executions - before;
                    }
                }
            }
            if (mode == 1 && devsFirst) build(w.ci, new Tree(COMMITS - 1), null, w.cache, true, false, COMMITS - 1, true);
        }
        return w;
    }
    static final class WorldSmall { double[] pct = {0.01, 0.03, 0.10}; WorldDevs[] w = new WorldDevs[3]; long totalBytes; }
    static WorldSmall runSmall(long totalBytes) {
        WorldSmall s = new WorldSmall(); s.totalBytes = totalBytes;
        for (int i = 0; i < 3; i++) s.w[i] = runDevs(false, false, false, new Cache((long) (totalBytes * s.pct[i]), true), false);
        return s;
    }
    public static void main(String[] args) throws Exception {
        String dump = args.length > 0 ? args[0] : null;
        makeGraph(); makeHistory(); makeDevs();
        int edges = 0, maxDeps = 0; for (int a = 0; a < N; a++) { edges += preds[a].length; maxDeps = Math.max(maxDeps, preds[a].length); }
        int coreFan = 0; for (int i = 0; i < 10; i++) coreFan += succs[i].length;
        long totalChanges = 0, totalApi = 0; for (int c = 0; c < COMMITS; c++) { totalChanges += changesAt[c]; totalApi += apiChangesAt[c]; }
        System.out.println("== 1. The graph and the history ==");
        System.out.printf("%,d actions: %,d library compiles in %d layers (%,d source files), %,d test runs, %,d binary links; %,d input edges; the 10 core libraries feed %,d actions%n", N, LIBS, LAYERS, nFiles, TESTS, BINS, edges, coreFan);
        System.out.printf("%d commits on main: %,d file changes, %,d of them API changes (20%%); compiler flags change at commit %d%n", COMMITS, totalChanges, totalApi, FLAG_COMMIT);
        long allWork = 0; for (int a = 0; a < N; a++) allWork += dur[a];
        System.out.printf("one full build: %,d actions, %s CPU-minutes of work%n", N, min(allWork));

        System.out.println();
        System.out.println("== 2. CI on fresh machines: every commit builds every target ==");
        WorldCI ci = runCI(true); Ctx noAbi = runNoAbi();
        long[] mk = ci.mk64.clone(); Arrays.sort(mk);
        long execRemote = ci.remote.executions, incr = 0, incrN = 0; for (int c = 1; c < COMMITS; c++) if (c != FLAG_COMMIT) { incr += ci.remote.executedPerBuild.get(c).length; incrN++; }
        System.out.printf("no cache: %,d actions executed (%,d per build), each build %s min on 64 workers (lower bound %s)%n", ci.none.executions, N, min(ci.noneMk), min(ci.noneLower));
        System.out.printf("remote cache: %,d actions executed (%.1f%% of no cache); hit rate %.1f%%%n", execRemote, 100.0 * execRemote / ci.none.executions, 100.0 * ci.remote.hits / (ci.remote.hits + ci.remote.executions));
        System.out.printf("  commit 0 (cold cache): %,d executed | commit %d (flags changed): %,d executed | the other %d commits: %.1f executed on average%n", ci.remote.executedPerBuild.get(0).length, FLAG_COMMIT, ci.remote.executedPerBuild.get(FLAG_COMMIT).length, incrN, (double) incr / incrN);
        double s64 = 0, sF = 0, s8 = 0; long worseF = 0; for (int c = 1; c < COMMITS; c++) if (c != FLAG_COMMIT) { s64 += ci.mk64[c]; sF += ci.mkFifo[c]; s8 += ci.mk8[c]; if (ci.mkFifo[c] > ci.mk64[c]) worseF++; }
        System.out.printf("  incremental builds on 64 workers: average %s min, median %s, max %s (critical path first); FIFO order %s min (slower on %d builds); on 8 local cores %s min%n",
            min(s64 / incrN), min(mk[COMMITS / 2]), min(mk[COMMITS - 1]), min(sF / incrN), worseF, min(s8 / incrN));
        System.out.printf("  cold and flag-change builds: %s and %s min on 64 workers; lower bounds for the cold build: longest chain %s min, total work / 64 = %s min%n", min(ci.mk64[0]), min(ci.mk64[FLAG_COMMIT]), min(ci.coldCp), min(ci.coldWork));
        System.out.printf("without ABI jars (dependents keyed on full jars, no early cutoff): %,d executed, %.1fx the remote-cache run (this is planted bug NO_EARLY_CUTOFF below)%n", noAbi.executions, (double) noAbi.executions / execRemote);
        System.out.printf("checks: outputs differing from a clean build %d | executions of an action whose result was in the cache %d | cached failures served %d | schedule violations %d%n", ci.remote.wrong, ci.remote.wasted, ci.remote.servedFail, ci.schedViol);
        long flakyRuns = 0; for (int[] ex : ci.remote.executedPerBuild) for (int a : ex) if (a >= LIBS && a < LIBS + TESTS) flakyRuns++;
        int failedTests = 0; for (int t = 0; t < TESTS; t++) for (int n = 0; n < ci.remote.testRuns[t]; n++) if (flaky(t, n)) failedTests++;
        System.out.printf("tests: %,d test executions, %d flaky failures, none cached (re-run on the next build)%n", flakyRuns, failedTests);
        long totalBytes = ci.cache.used;
        System.out.printf("remote cache contents after 300 commits: %,d action entries, %,d blobs, %.1f GB%n", ci.cache.ac.size(), ci.cache.cas.size(), totalBytes / 1e9);

        System.out.println();
        System.out.println("== 3. Developers: 40 people, 5 builds each (a fresh checkout of a main commit, then one more edit per build) ==");
        WorldDevs dv = runDevs(false, false, false, null, false);
        for (int k = 0; k < DEV_BUILDS; k++)
            System.out.printf("build %d (%d edits): local disk cache only %,8.1f actions executed per developer | with the shared remote cache %,7.1f%n", k + 1, k, dv.execLocal[k][0] / (double) DEVS, dv.execShared[k][0] / (double) DEVS);
        System.out.printf("CPU time on laptops: %s CPU-hours local only vs %s with the shared cache%n", String.format("%.1f", dv.local.execMs / 3.6e6), String.format("%.1f", dv.shared.execMs / 3.6e6));
        System.out.printf("checks: outputs differing from a clean build %d | wasted executions %d | developers write nothing to the shared cache%n", dv.local.wrong + dv.shared.wrong + dv.ci.wrong, dv.local.wasted + dv.shared.wasted + dv.ci.wasted);

        System.out.println();
        System.out.println("== 4. Hostile inputs: 15 libraries embed a timestamp, 10 read a config file, developer 7 has a broken compiler; developers build each new commit before CI does ==");
        WorldDevs hs = runDevs(true, true, true, null, true), hsStrip = runDevs(false, true, true, null, true);
        System.out.printf("timestamps in jars: CI executed %,d actions vs %,d with timestamps stripped (+%,d); developers %,d vs %,d%n", hs.ci.executions, hsStrip.ci.executions, hs.ci.executions - hsStrip.ci.executions, hs.shared.executions, hsStrip.shared.executions);
        int ndDependents = 0; { boolean[] seen = new boolean[N]; Deque<Integer> q = new ArrayDeque<>(); for (int i = 0; i < LIBS; i++) if (nondet[i]) q.add(i); while (!q.isEmpty()) { int x = q.poll(); for (int y : succs[x]) if (!seen[y]) { seen[y] = true; q.add(y); } } for (boolean b : seen) if (b) ndDependents++; }
        System.out.printf("  every time one of the 15 is rebuilt its ABI jar changes, so its direct dependents miss too (%,d actions depend on them directly or indirectly)%n", ndDependents);
        System.out.printf("config file declared as an input: the 10 libraries rebuild at the 3 config commits; outputs differing from a clean build %d%n", hs.ci.wrong + hsStrip.ci.wrong);
        System.out.printf("developer 7's broken compiler: outputs differing from a clean build in anyone else's build %d (only CI writes the shared cache)%n", hs.shared.wrong + hs.local.wrong + hsStrip.shared.wrong + hsStrip.local.wrong);
        System.out.printf("checks: wasted executions %d | cached failures served %d%n", hs.ci.wasted + hs.shared.wasted + hs.local.wasted + hsStrip.ci.wasted + hsStrip.shared.wasted + hsStrip.local.wasted, hs.ci.servedFail + hs.shared.servedFail + hsStrip.ci.servedFail + hsStrip.shared.servedFail);

        System.out.println();
        System.out.println("== 5. A remote cache too small: the CAS keeps the least recently used blobs (LRU), the action cache keeps all entries; CI and the 40 developers of section 3 ==");
        WorldSmall sm = runSmall(totalBytes); long ws = 0; for (int i = 0; i < LIBS; i++) ws += sizeFull[i] + sizeAbi[i]; for (int a = LIBS; a < N; a++) ws += sizeOut[a];
        System.out.printf("the unlimited cache held %.1f GB; one build's outputs are %.1f GB; unlimited: CI executed %,d, developers %,d%n", totalBytes / 1e9, ws / 1e9, dv.ci.executions, dv.shared.executions);
        for (int i = 0; i < 3; i++) { WorldDevs w = sm.w[i];
            System.out.printf("CAS at %2.0f%% (%5.1f GB): CI executed %,6d | developers %,6d | %,5d action entries found with a blob missing, re-executed | %.0f GB evicted | failed builds %d | wrong outputs %d%n",
                100 * sm.pct[i], w.cache.cap / 1e9, w.ci.executions, w.shared.executions, w.cache.invalidated, w.cache.evictedBytes / 1e9, w.ci.failedBuilds + w.shared.failedBuilds, w.ci.wrong + w.shared.wrong); }
        boolean allOk = ci.remote.wrong + ci.remote.wasted + ci.remote.servedFail + ci.schedViol == 0 && dv.local.wrong + dv.shared.wrong + dv.local.wasted + dv.shared.wasted == 0
            && hs.ci.wrong + hs.shared.wrong + hsStrip.shared.wrong + hs.ci.wasted == 0 && sm.w[0].ci.failedBuilds + sm.w[0].shared.failedBuilds + sm.w[0].ci.wrong + sm.w[0].shared.wrong + sm.w[1].shared.wrong + sm.w[2].shared.wrong == 0;
        System.out.println("all checks pass: " + allOk);

        if (dump != null) dumpAll(dump, ci, dv, hs, hsStrip, sm);

        System.out.println();
        System.out.println("== 6. Planted bugs (each run on the world that exercises it) ==");
        String[][] bugs = {{"KEY_IGNORES_FLAGS", "ci"}, {"KEY_OWN_SOURCES_ONLY", "ci"}, {"NO_EARLY_CUTOFF", "ci"}, {"MTIME_KEYS", "ci"}, {"CACHE_FAILED_TESTS", "ci"}, {"SCHED_IGNORES_DEPS", "ci"}, {"SCHED_OVERCOMMIT", "ci"},
            {"UNDECLARED_INPUT", "hostile"}, {"DEVS_WRITE_CACHE", "hostile"}, {"CAS_NOT_CHECKED", "small"}};
        int caught = 0;
        for (String[] b : bugs) {
            BUGS.clear(); BUGS.add(b[0]); String what;
            if (b[1].equals("ci")) { WorldCI w = runCI(false); what = String.format("wrong outputs %,d | wasted executions %,d | cached failures served %,d | schedule violations %,d", w.remote.wrong, w.remote.wasted, w.remote.servedFail, w.schedViol);
                if (w.remote.wrong + w.remote.wasted + w.remote.servedFail + w.schedViol > 0) caught++; }
            else if (b[1].equals("hostile")) { WorldDevs w = runDevs(false, true, true, null, true); long wr = w.ci.wrong + w.shared.wrong + w.local.wrong; what = String.format("wrong outputs %,d (CI %,d, developers %,d)", wr, w.ci.wrong, w.shared.wrong + w.local.wrong); if (wr > 0) caught++; }
            else { WorldSmall w = runSmall(totalBytes); WorldDevs x = w.w[0]; long fb = x.ci.failedBuilds + x.shared.failedBuilds; what = String.format("failed builds %,d with %,d failed fetches (CAS at 1%%)", fb, x.ci.fetchFailed + x.shared.fetchFailed); if (fb > 0) caught++; }
            System.out.printf("%-22s %s%n", b[0], what);
        }
        BUGS.clear();
        System.out.println("caught " + caught + " of " + bugs.length);
    }

    static void dumpAll(String dir, WorldCI ci, WorldDevs dv, WorldDevs hs, WorldDevs hsStrip, WorldSmall sm) throws IOException {
        try (PrintWriter p = new PrintWriter(new BufferedWriter(new FileWriter(dir + "/graph.txt")))) {
            p.println(LIBS + " " + TESTS + " " + BINS + " " + nFiles);
            for (int i = 0; i < LIBS; i++) p.println("L " + i + " " + join(files[i]) + " | " + join(deps[i]) + " | " + dur[i] + " " + sizeFull[i] + " " + sizeAbi[i] + " " + (nondet[i] ? 1 : 0) + " " + (readsCfg[i] ? 1 : 0));
            for (int t = 0; t < TESTS; t++) p.println("T " + t + " " + testLib[t] + " " + dur[LIBS + t] + " " + sizeOut[LIBS + t]);
            for (int b = 0; b < BINS; b++) p.println("B " + b + " " + join(closure[b]) + " | " + dur[LIBS + TESTS + b] + " " + sizeOut[LIBS + TESTS + b]);
            for (int c = 0; c < COMMITS; c++) {                 // only what changed since the previous commit
                StringBuilder sb = new StringBuilder("C " + c + " " + flagsAt[c] + " " + cfgAt[c]);
                for (int f = 0; f < nFiles; f++) { int pv = c == 0 ? 0 : verAt[c - 1][f], pa = c == 0 ? 0 : apiAt[c - 1][f]; if (verAt[c][f] != pv || apiAt[c][f] != pa) sb.append(' ').append(f).append(':').append(verAt[c][f]).append(':').append(apiAt[c][f]); }
                p.println(sb);
            }
            for (int d = 0; d < DEVS; d++) { StringBuilder sb = new StringBuilder("D " + d + " " + devBase[d]); for (int k = 1; k < DEV_BUILDS; k++) sb.append(' ').append(devFile[d][k]).append(':').append(devApi[d][k]); p.println(sb); }
        }
        try (PrintWriter p = new PrintWriter(new BufferedWriter(new FileWriter(dir + "/results.txt")))) {
            dumpCtx(p, "ci", ci.remote);
            for (int c = 0; c < COMMITS; c++) p.println("S " + c + " " + ci.mk64[c] + " " + ci.mkFifo[c] + " " + ci.mk8[c] + " " + ci.lower[c] + " " + join(ci.starts[c]));
            p.println("NONE " + ci.noneMk + " " + ci.noneLower);
            dumpCtx(p, "dev_ci", dv.ci); dumpCtx(p, "dev_local", dv.local); dumpCtx(p, "dev_shared", dv.shared);
            dumpCtx(p, "h_ci", hs.ci); dumpCtx(p, "h_local", hs.local); dumpCtx(p, "h_shared", hs.shared);
            dumpCtx(p, "hs_ci", hsStrip.ci); dumpCtx(p, "hs_local", hsStrip.local); dumpCtx(p, "hs_shared", hsStrip.shared);
            for (int i = 0; i < 3; i++) { dumpCtx(p, "small" + i + "_ci", sm.w[i].ci); dumpCtx(p, "small" + i + "_shared", sm.w[i].shared); p.println("CAP " + i + " " + sm.w[i].cache.cap + " " + sm.w[i].cache.invalidated + " " + sm.w[i].cache.evictedBytes); }
        }
    }
    static void dumpCtx(PrintWriter p, String name, Ctx x) {
        p.println("RUN " + name + " " + x.executions + " " + x.hits + " " + x.wrong + " " + x.wasted + " " + x.servedFail + " " + x.salt);
        for (int[] ex : x.executedPerBuild) p.println("E " + join(ex));
    }
    static String join(int[] a) { StringBuilder sb = new StringBuilder(); for (int x : a) { if (sb.length() > 0) sb.append(','); sb.append(x); } return sb.length() == 0 ? "-" : sb.toString(); }
    static String join(long[] a) { StringBuilder sb = new StringBuilder(); for (long x : a) { if (sb.length() > 0) sb.append(','); sb.append(x); } return sb.length() == 0 ? "-" : sb.toString(); }
}
```

Real output (JDK 21):

```text
== 1. The graph and the history ==
1,630 actions: 1,200 library compiles in 10 layers (3,069 source files), 400 test runs, 30 binary links; 10,197 input edges; the 10 core libraries feed 1,589 actions
300 commits on main: 762 file changes, 168 of them API changes (20%); compiler flags change at commit 150
one full build: 1,630 actions, 551.4 CPU-minutes of work

== 2. CI on fresh machines: every commit builds every target ==
no cache: 489,000 actions executed (1,630 per build), each build 8.6 min on 64 workers (lower bound 8.6)
remote cache: 14,888 actions executed (3.0% of no cache); hit rate 97.0%
  commit 0 (cold cache): 1,630 executed | commit 150 (flags changed): 1,630 executed | the other 298 commits: 39.0 executed on average
  incremental builds on 64 workers: average 2.2 min, median 2.3, max 8.6 (critical path first); FIFO order 2.2 min (slower on 9 builds); on 8 local cores 3.5 min
  cold and flag-change builds: 8.6 and 8.6 min on 64 workers; lower bounds for the cold build: longest chain 6.5 min, total work / 64 = 8.6 min
without ABI jars (dependents keyed on full jars, no early cutoff): 26,645 executed, 1.8x the remote-cache run (this is planted bug NO_EARLY_CUTOFF below)
checks: outputs differing from a clean build 0 | executions of an action whose result was in the cache 0 | cached failures served 0 | schedule violations 0
tests: 5,941 test executions, 118 flaky failures, none cached (re-run on the next build)
remote cache contents after 300 commits: 14,770 action entries, 17,338 blobs, 375.8 GB

== 3. Developers: 40 people, 5 builds each (a fresh checkout of a main commit, then one more edit per build) ==
build 1 (0 edits): local disk cache only  1,630.0 actions executed per developer | with the shared remote cache     0.0
build 2 (1 edits): local disk cache only     12.4 actions executed per developer | with the shared remote cache     4.3
build 3 (2 edits): local disk cache only      3.7 actions executed per developer | with the shared remote cache     3.5
build 4 (3 edits): local disk cache only      3.6 actions executed per developer | with the shared remote cache     3.5
build 5 (4 edits): local disk cache only      4.3 actions executed per developer | with the shared remote cache     4.3
CPU time on laptops: 377.1 CPU-hours local only vs 5.7 with the shared cache
checks: outputs differing from a clean build 0 | wasted executions 0 | developers write nothing to the shared cache

== 4. Hostile inputs: 15 libraries embed a timestamp, 10 read a config file, developer 7 has a broken compiler; developers build each new commit before CI does ==
timestamps in jars: CI executed 15,143 actions vs 15,091 with timestamps stripped (+52); developers 3,104 vs 3,099
  every time one of the 15 is rebuilt its ABI jar changes, so its direct dependents miss too (175 actions depend on them directly or indirectly)
config file declared as an input: the 10 libraries rebuild at the 3 config commits; outputs differing from a clean build 0
developer 7's broken compiler: outputs differing from a clean build in anyone else's build 0 (only CI writes the shared cache)
checks: wasted executions 0 | cached failures served 0

== 5. A remote cache too small: the CAS keeps the least recently used blobs (LRU), the action cache keeps all entries; CI and the 40 developers of section 3 ==
the unlimited cache held 375.8 GB; one build's outputs are 4.1 GB; unlimited: CI executed 14,888, developers 623
CAS at  1% (  3.8 GB): CI executed 489,000 | developers 53,296 | 526,781 action entries found with a blob missing, re-executed | 1228 GB evicted | failed builds 0 | wrong outputs 0
CAS at  3% ( 11.3 GB): CI executed 14,888 | developers 45,404 | 44,778 action entries found with a blob missing, re-executed | 365 GB evicted | failed builds 0 | wrong outputs 0
CAS at 10% ( 37.6 GB): CI executed 14,888 | developers 43,058 | 42,433 action entries found with a blob missing, re-executed | 338 GB evicted | failed builds 0 | wrong outputs 0
all checks pass: true

== 6. Planted bugs (each run on the world that exercises it) ==
KEY_IGNORES_FLAGS      wrong outputs 121,185 | wasted executions 0 | cached failures served 0 | schedule violations 0
KEY_OWN_SOURCES_ONLY   wrong outputs 185,134 | wasted executions 0 | cached failures served 0 | schedule violations 0
NO_EARLY_CUTOFF        wrong outputs 0 | wasted executions 11,757 | cached failures served 0 | schedule violations 0
MTIME_KEYS             wrong outputs 0 | wasted executions 474,110 | cached failures served 0 | schedule violations 0
CACHE_FAILED_TESTS     wrong outputs 0 | wasted executions 0 | cached failures served 1,696 | schedule violations 0
SCHED_IGNORES_DEPS     wrong outputs 0 | wasted executions 0 | cached failures served 0 | schedule violations 24,171
SCHED_OVERCOMMIT       wrong outputs 0 | wasted executions 0 | cached failures served 0 | schedule violations 23,138
UNDECLARED_INPUT       wrong outputs 13,300 (CI 7,605, developers 5,695)
DEVS_WRITE_CACHE       wrong outputs 10,622 (CI 6,818, developers 3,804)
CAS_NOT_CHECKED        failed builds 498 with 400,520 failed fetches (CAS at 1%)
caught 10 of 10
```

**What the output shows:**
- **The graph (section 1):** 1,630 actions with 10,197 input edges; the 10 core libraries feed 1,589 actions (directly or through tests and links), so a change to their **API** rebuilds most of the graph, while a change to their implementation doesn't.
- **CI (section 2):**
  - Without a cache every build executes 1,630 actions and takes 8.6 minutes on 64 workers; 300 builds execute 489,000 actions.
  - With the shared cache: **14,888 executed (3.0%)**, a 97.0% hit rate. The cold first build and the flag change at commit 150 rebuild everything (1,630 each); an ordinary commit executes **39.0 actions on average**.
  - Ordinary builds take **2.2 minutes on average** on 64 workers (the median of all 300 builds is 2.3; the slowest, 8.6, include the cold and flag-change builds); on 8 local cores 3.5 minutes. Scheduling the critical path first beat first-come first-served on only 9 builds, and by little: with few actions per build, the order rarely matters. It matters for big builds and when workers are scarce (section 10).
  - The cold build can't go below its **longest chain, 6.5 minutes**, nor below **total work / 64 = 8.6 minutes**; the scheduler reached 8.6, the larger bound. More workers would help only down to 6.5.
  - Tests: 5,941 test executions with **118 flaky failures**; none was cached, so each was retried on the next build.
  - After 300 commits the cache holds 14,770 action entries and 17,338 blobs, 375.8 GB (mostly the 30 binaries of 50–150 MB, relinked whenever anything below them changes).
- **Developers (section 3):**
  - A fresh checkout with only a local disk cache executes all **1,630** actions; with the shared cache, **0**: CI has built every main commit.
  - After that, each edit costs about 3.5–4.3 actions either way: the edited library, its dependents if the API changed, and the tests and links above it. The local-only second build costs 12.4 because the first build's flaky test failures weren't cached and run again.
  - Over 200 builds: **377.1 CPU-hours on laptops without the shared cache, 5.7 with it**.
- **Hostile inputs (section 4):**
  - Timestamps cost 52 extra CI executions (175 actions depend on the 15 libraries).
  - Declaring the config file as an input makes the 10 libraries that read it rebuild at the 3 config commits, and every output matches a clean build.
  - Developer 7's broken compiler affected **no one else**, because only CI writes the shared cache. The planted bug `DEVS_WRITE_CACHE` lets developers write: CI then served **6,818 poisoned results** and other developers 3,804.
- **A small cache (section 5):**
  - One build's outputs are 4.1 GB. At **1% (3.8 GB)**, less than one build, the cache thrashes: blobs are evicted before the next build reads them, so every CI build re-executes everything (489,000, the same as no cache) and 526,781 action entries are found pointing at missing blobs.
  - At 3% and 10% CI is unaffected (it only needs the latest outputs), but **developers on older commits** pay: 45,404 and 43,058 executions instead of 623, because their commits' outputs were evicted. Size the cache for the range of commits people actually check out, not just for CI.
  - In every case the client noticed the missing blobs and re-executed: **0 failed builds, 0 wrong outputs**. With `CAS_NOT_CHECKED`, 498 builds failed on 400,520 missing blobs.
- **The planted bugs (section 6), all caught:**
  - Four **correctness** bugs serve wrong results: `KEY_IGNORES_FLAGS`, `KEY_OWN_SOURCES_ONLY`, and in the hostile world `UNDECLARED_INPUT` and `DEVS_WRITE_CACHE`. The counts include actions that were built correctly but from wrong inputs (a wrong library makes its dependents wrong too).
  - Two **efficiency** bugs are caught by the "wasted executions" check: `NO_EARLY_CUTOFF` and `MTIME_KEYS`.
  - `CACHE_FAILED_TESTS` served 1,696 cached failures: a flaky failure, once cached, fails every later build with the same inputs.
  - `SCHED_IGNORES_DEPS` (starting an action when its inputs have started, not finished) and `SCHED_OVERCOMMIT` (W + 1 actions at once) break the schedule checks.

**The independent check with Python** (`xcheck.py`, run on 8 Dec 2026):

```python
# Independent Python check for System Design Day 106 (BuildSim).
# Usage: java BuildSim DIR > out.txt ; python3 xcheck.py DIR
# Re-runs every build of the dumped worlds from the graph and the history alone. No hashing: every key and every output is a
# tuple, interned to a small integer the first time it is seen (so two keys are equal only if all their inputs are equal).
# Compares the executed actions of every build, the counters, the cache evictions and the schedules with the Java run.
import sys, heapq
from collections import OrderedDict
from multiprocessing import Pool
M = (1 << 64) - 1
def mix(z):
    z = (z + 0x9e3779b97f4a7c15) & M; z = ((z ^ (z >> 30)) * 0xbf58476d1ce4e5b9) & M; z = ((z ^ (z >> 27)) * 0x94d049bb133111eb) & M; return z ^ (z >> 31)
def flaky(t, n): return mix(0xF1A4 ^ (t * 1_000_003 + n)) % 1000 < 20

D = sys.argv[1] if len(sys.argv) > 1 else '.'
G = open(D + '/graph.txt').read().split('\n'); LIBS, TESTS, BINS, NF = map(int, G[0].split()); N = LIBS + TESTS + BINS
files, deps, dur, size, nondet, cfgr, preds = [], [], [0] * N, {}, [], [], [None] * N
testlib, commits, devs = [], [], []
def ints(s): return [] if s == '-' else list(map(int, s.split(',')))
for line in G[1:]:
    if not line: continue
    p = line.split()
    if p[0] == 'L':
        i = int(p[1]); files.append(ints(p[2])); deps.append(ints(p[4])); dur[i] = int(p[6]); size[i] = (int(p[7]), int(p[8])); nondet.append(p[9] == '1'); cfgr.append(p[10] == '1'); preds[i] = deps[i]
    elif p[0] == 'T':
        t = int(p[1]); a = LIBS + t; testlib.append(int(p[2])); dur[a] = int(p[3]); size[a] = (int(p[4]),); preds[a] = sorted({testlib[t], *deps[testlib[t]]})
    elif p[0] == 'B':
        a = LIBS + TESTS + int(p[1]); preds[a] = ints(p[2]); dur[a] = int(p[4]); size[a] = (int(p[5]),)
    elif p[0] == 'C': commits.append((int(p[2]), int(p[3]), [tuple(map(int, x.split(':'))) for x in p[4:]]))
    elif p[0] == 'D': devs.append((int(p[2]), [tuple(map(int, x.split(':'))) for x in p[3:]]))
succs = [[] for _ in range(N)]
for a in range(N):
    for x in preds[a]: succs[x].append(a)
TREES = []; ver, api = [0] * NF, [0] * NF
for flags, cfg, ch in commits:
    for f, v, ap in ch: ver[f], api[f] = v, ap
    TREES.append((tuple(ver), tuple(api), flags, cfg))
def dev_tree(d, k):
    base, ed = devs[d]; v, ap, fl, cf = TREES[base]; v, ap = list(v), list(ap)
    for j in range(1, k + 1):
        f, isapi = ed[j - 1]; v[f] = 1_000_000 + d * 100 + j
        if isapi: ap[f] = 1_000_000 + d * 100 + j
    return (tuple(v), tuple(ap), fl, cf)

class Cache:
    def __init__(s, cap=None, cas=True): s.ac, s.cas, s.cap, s.withcas, s.used, s.evicted, s.inval = {}, OrderedDict(), cap, cas, 0, 0, 0
    def present(s, e): return (not s.withcas) or all(b in s.cas for b, _ in e['blobs'])
    def touch(s, e):
        if s.withcas:
            for b, _ in e['blobs']: s.cas.move_to_end(b)
    def put(s, k, e):
        s.ac[k] = e
        if not s.withcas: return
        for b, sz in e['blobs']:
            if b in s.cas: s.cas.move_to_end(b); continue
            s.cas[b] = sz; s.used += sz
            while s.cap is not None and s.used > s.cap:
                _, z = s.cas.popitem(last=False); s.used -= z; s.evicted += z

class Run:
    def __init__(s, nondet_on=False, cfg_on=False):
        s.nd, s.cf, s.salt, s.runs = nondet_on, cfg_on, 0, [0] * TESTS
        s.executions = s.hits = s.wrong = s.served = 0; s.per_build = []
I = {}
def iid(t): return I.setdefault(t, len(I))

def clean(tree, cfg_on):
    v, ap, fl, cf = tree; sa, sf, out = [0] * LIBS, [0] * LIBS, [0] * N
    for i in range(LIBS):
        sa[i] = iid(('sa', fl, i, tuple(ap[f] for f in files[i])))
        sf[i] = iid(('sf', fl, i, tuple(v[f] for f in files[i]), cf if cfg_on and cfgr[i] else None, tuple(sa[d] for d in deps[i])))
        out[i] = (sf[i], sa[i])
    for a in range(LIBS, N): out[a] = iid(('ts' if a < LIBS + TESTS else 'bs', tuple(sf[p] for p in preds[a])))
    return out

def build(R, tree, local, shared, write_shared, poisoned, check):
    v, ap, fl, cf = tree; full, abi, sF, sA, sem = [0] * LIBS, [0] * LIBS, [0] * LIBS, [0] * LIBS, [0] * N; ex = []
    for a in range(N):
        if a < LIBS: key = iid(('c', fl, a, tuple(v[f] for f in files[a]), cf if R.cf and cfgr[a] else None, tuple(abi[d] for d in deps[a])))
        else: key = iid(('t' if a < LIBS + TESTS else 'b', fl, a, tuple(full[p] for p in preds[a])))
        e = None
        if local is not None and key in local.ac: e = local.ac[key]
        elif shared is not None and key in shared.ac:
            x = shared.ac[key]
            if shared.present(x): e = x; shared.touch(x)
            else: shared.inval += 1
        if e is not None:
            R.hits += 1; R.served += e['fail']
            if a < LIBS: full[a], abi[a], sF[a], sA[a] = e['out']; sem[a] = (sF[a], sA[a])
            else: sem[a] = e['sem']
            continue
        R.executions += 1; ex.append(a); e = {'fail': False}
        if a < LIBS:
            sa = iid(('sa', fl, a, tuple(ap[f] for f in files[a])))
            sf = iid(('sf', fl, a, tuple(v[f] for f in files[a]), cf if R.cf and cfgr[a] else None, tuple(sA[d] for d in deps[a])))
            if poisoned: sa, sf = iid(('poison', sa)), iid(('poison', sf))
            fa, ff = sa, sf
            if R.nd and nondet[a]: R.salt += 1; fa, ff = iid(('stamp', sa, R.salt)), iid(('stamp', sf, R.salt))
            full[a], abi[a], sF[a], sA[a] = ff, fa, sf, sa; sem[a] = (sf, sa)
            e['out'] = (ff, fa, sf, sa); e['blobs'] = [(ff, size[a][0]), (fa, size[a][1])]
        else:
            sem[a] = e['sem'] = iid(('ts' if a < LIBS + TESTS else 'bs', tuple(sF[p] for p in preds[a])))
            if a < LIBS + TESTS: t = a - LIBS; e['fail'] = flaky(t, R.runs[t]); R.runs[t] += 1
            e['blobs'] = [(iid(('out', key, e['fail'])), size[a][0])]
        if e['fail']: continue
        if local is not None: local.put(key, e)
        if shared is not None and write_shared: shared.put(key, e)
    if check:
        cl = clean(tree, R.cf); R.wrong += sum(sem[a] != cl[a] for a in range(N))
    R.per_build.append(ex)

def sched(exec_set, W, cp):
    ex = [False] * N
    for a in exec_set: ex[a] = True
    bl = [0] * N
    for a in range(N - 1, -1, -1): bl[a] = max((bl[x] for x in succs[a]), default=0) + (dur[a] if ex[a] else 0)
    left = [len(preds[a]) for a in range(N)]; start, fin = [None] * N, [0] * N; ready = []; running = []; free = W; now = 0; seq = 0
    def release(a, t):
        stack = [a]
        while stack:
            x = stack.pop()
            for y in succs[x]:
                left[y] -= 1
                if left[y] == 0:
                    if ex[y]: heapq.heappush(ready, ((-bl[y], y) if cp else (t, y)))
                    else: fin[y] = t; stack.append(y)
    for a in range(N):
        if not preds[a]:
            if ex[a]: heapq.heappush(ready, ((-bl[a], a) if cp else (0, a)))
    for a in range(N):
        if not preds[a] and not ex[a]: release(a, 0)
    while True:
        while free > 0 and ready:
            _, x = heapq.heappop(ready); start[x] = now; fin[x] = now + dur[x]; heapq.heappush(running, (fin[x], x)); free -= 1
        if not running: break
        now = running[0][0]; batch = []
        while running and running[0][0] == now: batch.append(heapq.heappop(running)[1]); free += 1
        for x in batch: release(x, now)
    return max(fin), [start[a] for a in exec_set]

def runs_of(name, lines):                               # the Java RUN line and its E lines
    for i, l in enumerate(lines):
        if l.startswith('RUN ' + name + ' '):
            vals = list(map(int, l.split()[2:])); E = []
            for m in lines[i + 1:]:
                if not m.startswith('E '): break
                E.append(ints(m.split()[1]))
            return vals, E
def compare(name, R, lines):
    vals, E = runs_of(name, lines); vals = vals[:3] + vals[4:]; mine = [R.executions, R.hits, R.wrong, R.served, R.salt]
    same = sum(x == y for x, y in zip(R.per_build, E))
    return f'{name:11s} builds {len(E):4d}, executed lists equal {same:4d}/{len(E)} | counters (executed, hits, wrong, cached failures, stamps) {"equal" if mine == vals else "DIFFER " + str(mine) + " vs " + str(vals)}: {mine[0]:,} executed, {mine[2]} wrong'

def devs_world(nd, cf, poison, cap, devs_first):
    ci, loc, sh = Run(nd, cf), Run(nd, cf), Run(nd, cf); cache = Cache(cap)
    if not devs_first:
        for c in range(len(TREES)): build(ci, TREES[c], None, cache, True, False, True)
    for mode in (0, 1):
        R = loc if mode == 0 else sh; disks = [Cache(None, False) for _ in devs]
        for c in range(len(TREES)):
            if mode == 1 and devs_first and c > 0: build(ci, TREES[c - 1], None, cache, True, False, True)
            for d, (base, _) in enumerate(devs):
                if base != c: continue
                p = poison and d == 7
                for k in range(5): build(R, dev_tree(d, k), disks[d], cache if mode == 1 else None, False, p, not p)
        if mode == 1 and devs_first: build(ci, TREES[-1], None, cache, True, False, True)
    return ci, loc, sh, cache

def job(which):
    lines = open(D + '/results.txt').read().split('\n'); out = []
    if which == 'ci':
        R = Run(); cache = Cache(None)
        for c in range(len(TREES)): build(R, TREES[c], None, cache, True, False, True)
        out.append(compare('ci', R, lines))
        S = {int(l.split()[1]): l.split()[2:] for l in lines if l.startswith('S ')}; ok = okst = 0
        for c, ex in enumerate(R.per_build):
            m64, st = sched(ex, 64, True); mf, _ = sched(ex, 64, False); m8, _ = sched(ex, 8, True)
            ok += [m64, mf, m8] == list(map(int, S[c][:3])); okst += st == ints(S[c][4])
        allm, _ = sched(list(range(N)), 64, True); nl = [l for l in lines if l.startswith('NONE')][0].split()
        out.append(f'schedules: makespans (64 workers critical path first, 64 FIFO, 8 critical path first) equal on {ok}/{len(R.per_build)} builds; start times equal on {okst}/{len(R.per_build)}; no-cache build {allm} ms vs Java {nl[1]}')
        out.append(f'cache after CI: {len(cache.ac):,} action entries, {len(cache.cas):,} blobs, {cache.used / 1e9:.1f} GB')
    elif which == 'dev':
        ci, loc, sh, _ = devs_world(False, False, False, None, False)
        out += [compare('dev_ci', ci, lines), compare('dev_local', loc, lines), compare('dev_shared', sh, lines)]
    elif which in ('h', 'hs'):
        ci, loc, sh, _ = devs_world(which == 'h', True, True, None, True)
        out += [compare(which + '_ci', ci, lines), compare(which + '_local', loc, lines), compare(which + '_shared', sh, lines)]
    else:
        i = int(which[-1]); cap = int([l for l in lines if l.startswith(f'CAP {i} ')][0].split()[2]); jl = [l for l in lines if l.startswith(f'CAP {i} ')][0].split()
        ci, loc, sh, cache = devs_world(False, False, False, cap, False)
        out += [compare(f'small{i}_ci', ci, lines), compare(f'small{i}_shared', sh, lines),
                f'  CAS cap {cap / 1e9:.1f} GB: entries with a blob missing {cache.inval:,} (Java {int(jl[3]):,}), bytes evicted {cache.evicted:,} (Java {int(jl[4]):,})']
    return which, out

if __name__ == '__main__':
    order = ['ci', 'dev', 'h', 'hs', 'small0', 'small1', 'small2']
    with Pool(7) as p: res = dict(p.map(job, order))
    print(f'graph: {N:,} actions, {sum(len(x) for x in preds):,} edges; {len(TREES)} commits rebuilt from their file changes; {len(devs)} developers')
    for w in order:
        for l in res[w]: print(l)
```

Output:

```text
graph: 1,630 actions, 10,197 edges; 300 commits rebuilt from their file changes; 40 developers
ci          builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 14,888 executed, 0 wrong
schedules: makespans (64 workers critical path first, 64 FIFO, 8 critical path first) equal on 300/300 builds; start times equal on 300/300; no-cache build 518253 ms vs Java 518253
cache after CI: 14,770 action entries, 17,338 blobs, 375.8 GB
dev_ci      builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 14,888 executed, 0 wrong
dev_local   builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 66,159 executed, 0 wrong
dev_shared  builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 623 executed, 0 wrong
h_ci        builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 15,143 executed, 0 wrong
h_local     builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 66,159 executed, 0 wrong
h_shared    builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 3,104 executed, 0 wrong
hs_ci       builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 15,091 executed, 0 wrong
hs_local    builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 66,159 executed, 0 wrong
hs_shared   builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 3,099 executed, 0 wrong
small0_ci   builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 489,000 executed, 0 wrong
small0_shared builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 53,296 executed, 0 wrong
  CAS cap 3.8 GB: entries with a blob missing 526,781 (Java 526,781), bytes evicted 1,228,285,941,097 (Java 1,228,285,941,097)
small1_ci   builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 14,888 executed, 0 wrong
small1_shared builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 45,404 executed, 0 wrong
  CAS cap 11.3 GB: entries with a blob missing 44,778 (Java 44,778), bytes evicted 364,663,332,061 (Java 364,663,332,061)
small2_ci   builds  300, executed lists equal  300/300 | counters (executed, hits, wrong, cached failures, stamps) equal: 14,888 executed, 0 wrong
small2_shared builds  200, executed lists equal  200/200 | counters (executed, hits, wrong, cached failures, stamps) equal: 43,058 executed, 0 wrong
  CAS cap 37.6 GB: entries with a blob missing 42,433 (Java 42,433), bytes evicted 338,310,859,436 (Java 338,310,859,436)
```

- A second implementation that never hashes (every key is the tuple of its inputs, interned to an integer) executed **exactly the same actions in every one of the 3,900 builds** of the 7 dumped runs: the same 14,888 in CI, the same 623 for developers with the shared cache, the same 52 extra ones with timestamps, the same evictions to the byte.
- Its clean builds agree that every output was right (0 wrong in every run), and it found the same number of action entries with missing blobs.
- Its scheduler produced the same makespans for all 300 builds in all three settings and the same start time for every executed action.

## 10. Deep dive: remote execution and scheduling
- **List scheduling:** whenever a worker is free, start the ready action with the highest priority. With **critical-path priority** (the longest remaining chain of work below the action, "bottom level"), long chains start early and the build ends sooner; with first-come first-served, a long chain can start late and finish last.
- **Lower bounds:** a build can't finish faster than its **longest chain** or than **total work / workers**. The simulation's cold build: 6.5 and 8.6 minutes, and the scheduler achieved 8.6 on 64 workers. Adding workers helps until the chain dominates; after that only shortening the chain helps (splitting big targets, removing needless dependencies, faster compilers for the actions on it).
- **Incremental builds** have few actions (39 on average in the simulation), so the order rarely matters (FIFO was slower on 9 of 300 builds); what matters is **latency per action**: queueing, fetching inputs, starting the sandbox. Keep workers warm with local blob caches and pre-pulled images.
- **Deduplication:** two builds asking for the same action at the same time should wait for one execution (the execution service keys in-flight operations by action digest).
- **Priorities and fairness:** interactive developer builds before batch CI; per-team quotas so one team's huge build can't starve everyone (Day 105's fair queues).
- **Retries:** an executor crash is retried elsewhere (actions are idempotent: same inputs, same outputs); a test that fails is **not** cached, and flaky tests are tracked and quarantined rather than retried forever.
- **Local fallback:** if remote execution is unavailable, the client runs actions locally; the results are still valid, so correctness never depends on the remote service.

## 11. Deep dive: the costs, timed
> **In one line:** hashing is the main client-side cost (SHA-256 at about 1,587–1,765 MB/s, so file digests must be cached); an action key from 200 input digests takes 24–34 µs, a cache lookup tens of nanoseconds in memory, and simulating a fully cached build of 1,630 actions 274–704 µs.
>
> **Picture:** the price list of the build tool's bookkeeping: cheap per item, but multiplied by every file and every action.

```java
import java.security.MessageDigest;
import java.util.*;

// Day 106, timed: the costs inside a build cache. Uses BuildSim's graph and scheduler.
public class BuildBench {
    static long sink;
    static double best(Runnable r, int reps) { double b = Double.MAX_VALUE; for (int i = 0; i < reps; i++) { long t = System.nanoTime(); r.run(); b = Math.min(b, System.nanoTime() - t); } return b; }
    public static void main(String[] a) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256"); byte[] mb = new byte[1 << 20], small = new byte[4096]; new Random(1).nextBytes(mb); new Random(2).nextBytes(small);
        for (int w = 0; w < 50; w++) { sha.digest(mb); sha.digest(small); }
        double tMb = best(() -> { for (int i = 0; i < 20; i++) sink += sha.digest(mb)[0]; }, 5) / 20, tSmall = best(() -> { for (int i = 0; i < 2000; i++) sink += sha.digest(small)[0]; }, 5) / 2000;
        System.out.printf("SHA-256 of a 1 MiB file: %.0f us (%.0f MB/s) | of a 4 KiB file: %.1f us%n", tMb / 1e3, (1 << 20) / tMb * 1e3, tSmall / 1e3);
        // an action key from 200 input digests: sort by path, hash path + digest pairs (a flattened input tree)
        String[] paths = new String[200]; byte[][] dig = new byte[200][]; for (int i = 0; i < 200; i++) { paths[i] = "src/main/java/com/acme/pkg" + (i % 17) + "/File" + i + ".java"; dig[i] = sha.digest(paths[i].getBytes()); }
        Runnable key = () -> { Integer[] ix = new Integer[200]; for (int i = 0; i < 200; i++) ix[i] = i; Arrays.sort(ix, Comparator.comparing(i -> paths[i]));
            for (int i : ix) { sha.update(paths[i].getBytes()); sha.update(dig[i]); } sha.update("javac -release 21 -g".getBytes()); sink += sha.digest()[0]; };
        for (int w = 0; w < 2000; w++) key.run();
        double tKey = best(() -> { for (int i = 0; i < 1000; i++) key.run(); }, 5) / 1000;
        System.out.printf("an action key from 200 inputs (sort paths, hash path+digest pairs, the command line): %.1f us%n", tKey / 1e3);
        // the action cache as a HashMap of 1M hex keys
        HashMap<String, Integer> ac = new HashMap<>(); String[] keys = new String[1_000_000]; Random r = new Random(3);
        for (int i = 0; i < keys.length; i++) { keys[i] = Long.toHexString(r.nextLong()) + Long.toHexString(r.nextLong()); ac.put(keys[i], i); }
        int[] probe = new int[1_000_000]; for (int i = 0; i < probe.length; i++) probe[i] = r.nextInt(keys.length);
        for (int w = 0; w < 3; w++) for (int i : probe) sink += ac.get(keys[i]);
        double tAc = best(() -> { for (int i : probe) sink += ac.get(keys[i]); }, 5) / probe.length;
        System.out.printf("action-cache lookup in a HashMap of 1,000,000 entries (random keys): %.0f ns%n", tAc);
        LinkedHashMap<Long, Long> lru = new LinkedHashMap<>(16, 0.75f, true); for (long i = 0; i < 1_000_000; i++) lru.put(i, i);
        long[] lk = new long[1_000_000]; for (int i = 0; i < lk.length; i++) lk[i] = r.nextInt(1_000_000);
        for (int w = 0; w < 3; w++) for (long k : lk) sink += lru.get(k);
        double tLru = best(() -> { for (long k : lk) sink += lru.get(k); }, 5) / lk.length;
        System.out.printf("LRU touch (LinkedHashMap in access order, 1,000,000 blobs): %.0f ns%n", tLru);
        BuildSim.makeGraph(); BuildSim.makeHistory();
        BuildSim.Tree tr = new BuildSim.Tree(0); BuildSim.Cache cache = new BuildSim.Cache(Long.MAX_VALUE, true); BuildSim.Ctx ctx = new BuildSim.Ctx();
        BuildSim.build(ctx, tr, null, cache, true, false, 0, false);
        for (int w = 0; w < 20; w++) BuildSim.build(ctx, tr, null, cache, true, false, 0, false);
        double tBuild = best(() -> BuildSim.build(ctx, tr, null, cache, true, false, 0, false), 20);
        boolean[] all = new boolean[BuildSim.N]; Arrays.fill(all, true);
        for (int w = 0; w < 20; w++) BuildSim.schedule(all, 64, true);
        double tSched = best(() -> sink += BuildSim.schedule(all, 64, true).makespan, 20);
        System.out.printf("the simulation: keys and cache lookups for all 1,630 actions of a fully cached build %.0f us (%.0f ns per action) | scheduling 1,630 actions on 64 workers %.0f us%n", tBuild / 1e3, tBuild / BuildSim.N, tSched / 1e3);
        if (sink == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
SHA-256 of a 1 MiB file: 661 us (1587 MB/s) | of a 4 KiB file: 2.6 us
an action key from 200 inputs (sort paths, hash path+digest pairs, the command line): 26.0 us
action-cache lookup in a HashMap of 1,000,000 entries (random keys): 60 ns
LRU touch (LinkedHashMap in access order, 1,000,000 blobs): 151 ns
the simulation: keys and cache lookups for all 1,630 actions of a fully cached build 330 us (203 ns per action) | scheduling 1,630 actions on 64 workers 1397 us
```

- **SHA-256:** 1,587–1,765 MB/s for 1 MiB files, 2.3–2.9 µs for a 4 KiB file. Hashing a 5 GB checkout from scratch would take seconds of CPU, so build tools keep file digests in memory and re-hash only files whose metadata changed (Bazel's file system watching and digest cache, as I know it). This is the one place where modification times are fine: as a hint to re-hash, never as part of a key.
- **An action key** from 200 sorted input digests plus the command line: 24–34 µs. 45,000 actions take about a second or two of client CPU: cheap next to the build.
- **Action-cache lookup** in an in-memory `HashMap` of a million entries: 47–60 ns; in production it is a network round trip of a millisecond, which is why clients batch and pipeline lookups.
- **LRU bookkeeping** (`LinkedHashMap` in access order, a million blobs): 124–176 ns per touch.
- **The simulation itself:** keys and lookups for a fully cached build of 1,630 actions in 274–704 µs (168–432 ns per action); list scheduling of a full build on 64 workers in 1,222–1,903 µs.

## 12. Deep dive: the cache: storage, eviction, consistency and trust
- **Two tiers:** an SSD tier for recent and hot blobs (most reads are for the last few days' commits), object storage for capacity. The action cache is small enough to keep fully on fast storage.
- **Eviction:** LRU by blob (or by age) is the common choice. **Evicting a blob doesn't remove the AC entries that point at it**, so either the server checks outputs exist before returning an AC hit (and drops the entry if not), or the client checks with `FindMissingBlobs`; both are cheap compared with a failed build. The simulation's 1% cache found 526,781 such entries and re-executed them correctly.
- **Size the cache by the working set:** at least several builds' worth of outputs (below one build it thrashes: 489,000 executions at 1%), plus the commits developers really use. Measure the hit rate per user group, not only for CI.
- **Consistency:** blobs are immutable and named by content, so caching them anywhere (worker SSDs, regional replicas, CDN-like edge caches) is safe without invalidation. The AC is a "last writer wins" map; for a correct, deterministic action every writer writes the same result, so races are harmless.
- **Trust:** a cache entry is a promise that executing the key gives this result. Only machines you control may make that promise: CI runners or the remote executors, with their toolchains pinned. Developers read; their laptops may write to a separate, personal instance. The simulation's poisoned compiler spread to 10,622 results when developers could write.
- **Integrity:** verify a blob's digest on upload (the server hashes it) and optionally on download; reject an AC update whose outputs aren't in the CAS.
- **Multi-region:** a cache per region close to the executors and CI; replicate the AC (small) more eagerly than the CAS (big, fetched on demand).

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| Cache unavailable | Lookups fail | Client falls back to local execution; builds slower, still correct; circuit breaker so builds don't wait on timeouts |
| Blob evicted after the AC hit | Download fails mid-build | Check outputs exist before accepting a hit; on a failed download, re-execute the action |
| Corrupted blob | Wrong bytes | Server verifies digests on upload; clients may verify on download |
| Executor crashes or is preempted | Operation lost | Scheduler retries on another worker; `WaitExecution` re-attaches the client |
| Non-hermetic action | Wrong results served to everyone | Sandboxes, declared inputs, key diffs on suspicious results; purge entries by key prefix or instance |
| Non-deterministic outputs | Low hit rate, cascades of rebuilds | Reproducible-build tooling; a check that rebuilds sampled actions twice and compares digests |
| Poisoned writes | Wrong results for others | Writes only from CI or executors; per-trust-level instances |
| Flaky test | Random failures | Never cache failures; track flakiness per test, quarantine |
| Thundering herd after a core change | Thousands of builds miss at once | Deduplicate in-flight actions by key; autoscale executors; CI builds main first so others hit |
| Hot blob (the JDK) | One shard overloaded | Per-worker local caches, replication of popular blobs |

## 14. Java built-ins used today, explained
| Built-in | What it does | Note |
|---|---|---|
| `MessageDigest.getInstance("SHA-256")` | Content digests for keys and blobs | Not thread-safe: one per thread, or `clone()` |
| `HashMap<Long, Entry>` | The simulation's action cache | Keys are 64-bit digests; the real one uses 32-byte SHA-256 |
| `LinkedHashMap(cap, 0.75f, true)` | Access-order map: the CAS's LRU | `get` moves an entry to the end; `containsKey` does not |
| `Iterator.remove()` on `entrySet()` | Evicts the eldest entry | Or override `removeEldestEntry` for a fixed count |
| `PriorityQueue` with a comparator | Ready actions by bottom level or ready time; running actions by finish time | Ties broken by index so runs are reproducible |
| `ArrayDeque` | Releasing successors of finished actions | Faster than `Stack` |
| `TreeSet` | Sorted, de-duplicated dependency lists | Sorted inputs make keys independent of discovery order |
| `Long.remainderUnsigned` | The flaky-test draw from a hash | Unsigned modulo of a 64-bit hash |

## 15. Common mistakes
1. **Keys that miss an input:** flags, toolchain, environment, dependencies, a config file read at run time. Wrong results, silently, for everyone (up to 185,134 in the simulation).
2. **Keys that include noise:** timestamps, absolute paths, machine names, file modification times; the hit rate goes to zero (474,110 wasted executions with `MTIME_KEYS`).
3. **Outputs that embed timestamps,** so rebuilds never cut off.
4. **Compiling against full jars** instead of ABI jars: every implementation change rebuilds all dependents (1.8× the work).
5. **Caching test failures:** one flake fails every later build until the inputs change.
6. **Treating an AC entry as a hit without its blobs** after eviction: failed builds (498 in the simulation).
7. **Letting laptops write the shared cache:** one broken toolchain poisons everyone.
8. **Sizing the cache for CI only:** developers on older commits lose their hits.
9. **Downloading every output** to every machine: gigabytes per build; download only what's needed.
10. **Adding workers to a build limited by its critical path,** instead of shortening the chain.

## 16. Every-corner checklist
- [ ] The key covers command, env, platform, toolchain digest, and all input digests (including dependency outputs).
- [ ] Nothing machine-specific or time-specific in keys or outputs.
- [ ] Undeclared inputs impossible: sandboxed actions, no network.
- [ ] ABI jars (or equivalent) for compile actions; full jars for tests and links.
- [ ] Failures are never cached; flaky tests are tracked.
- [ ] AC hits checked against the CAS; failed downloads re-execute.
- [ ] Only CI and executors write; developers read (or write to their own instance).
- [ ] Cache sized for several builds and for the commits people check out; hit rate monitored per group.
- [ ] Remote execution: critical-path priority, deduplication of in-flight actions, retries, local fallback.
- [ ] A key diff tool for "why did this miss?" and a purge tool for "this result is wrong".

## 17. Interview questions with answers
1. **What is an action key?** A digest of the command, environment, platform, toolchain and the digests of all inputs; equal keys mean the action would produce the same result.
2. **Why separate an action cache from a CAS?** The AC maps "this work" to "these outputs" (small entries); the CAS stores bytes by content, deduplicated across actions, builds and users, and safe to cache anywhere.
3. **What makes a remote cache unsafe?** Non-hermetic actions (undeclared inputs), keys missing inputs, and untrusted writers. Each serves a result computed from different inputs.
4. **What is early cutoff and how do you get it?** Not rebuilding dependents when an output is unchanged; compile against ABI jars so implementation-only changes don't change dependents' inputs, and make actions deterministic.
5. **Why not cache failed tests?** A failure may be a flake; caching it makes it fail every build with the same inputs.
6. **How do you schedule a build DAG on N workers?** List scheduling with critical-path priority; the build can't beat max(longest chain, total work / N).
7. **Why did our hit rate drop to zero after moving CI to containers?** Something machine- or checkout-specific entered the keys: absolute paths, timestamps, file times, a different toolchain path. Diff two keys for the same action.
8. **How do you handle eviction?** LRU by blob, and validate AC hits against the CAS; size for the working set.
9. **What is "build without the bytes"?** Leaving intermediate outputs in the CAS and downloading only the requested ones; it cuts gigabytes of downloads per build.
10. **Why does remote execution need sandboxing?** To enforce hermeticity (only declared inputs, no network), which is what makes sharing results safe.

## 18. Scenario-based questions
1. **"A release binary contained an old version of a library."** A cache hit for a key that didn't include something that changed (a generated file not declared, a toolchain update). Find the action, diff its key inputs against a clean build, fix the declaration, purge the bad entries.
2. **"CI hit rate fell from 95% to 10% overnight."** Something new in every key or every output: a build stamp, a new environment variable passed through, a toolchain path with a version directory. Compare the keys of the same action from two builds.
3. **"Builds are no faster with 500 workers than with 100."** The critical path dominates, or workers spend their time fetching inputs. Look at the critical path report; split long chains; warm worker caches.
4. **"A developer's broken compiler caused CI failures for a day."** Developers could write to the shared cache. Make writes CI-only; purge entries written by that user.
5. **"Developers on release branches never get cache hits."** Their commits' outputs were evicted (or never built by CI). Build release branches in CI too, give them a longer retention, or size the cache larger.
6. **"After moving to remote execution, a test passes locally but fails remotely."** It depends on something undeclared that exists on laptops (a file, a network service, the time zone). Declare it or remove the dependency; the sandbox did its job.

## 19. Practice tasks and quick revision
**Practice:** [day-106-practice-problems.md](day-106-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: action keys over a dependency graph, early cutoff with ABI digests, LRU eviction with AC validation, critical-path list scheduling, deduplicating in-flight executions, and the key diff that explains a miss.

**Tasks:**
1. Add regional caches to the simulation: two regions, each with its own CAS, and measure cross-region downloads.
2. Add in-flight deduplication: several CI builds of the same commit at once, and count executions with and without it.
3. Replace the LRU with "evict blobs not used by the last K commits" and compare the developers' executions.
4. Model download time (bytes / bandwidth) for cache hits and compare "download everything" with "only final outputs".
5. Write the key diff tool: for an action that missed, list the inputs whose digests differ from the most recent cached entry for the same target.

**Quick revision:**
- Action key = digest(command, env, platform, toolchain, input digests); AC: key → outputs; CAS: digest → bytes.
- Hermetic (declared inputs only) for correctness; deterministic (same bytes) for hit rate.
- ABI jars give early cutoff: 1.8× fewer actions in the simulation.
- Never cache failures; validate AC hits against the CAS; only trusted machines write.
- Schedule by critical path; the floor is max(longest chain, work / workers).
- Size the cache for several builds and for the commits people use; download only what's needed.
