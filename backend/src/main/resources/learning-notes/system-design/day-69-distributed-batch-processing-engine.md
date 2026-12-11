# System Design Day 69: A Distributed Batch Processing Engine (MapReduce-style: how a daily job reads 10 TB on 200 machines in about an hour: 74,506 map tasks in 24 waves, a shuffle of 200 GB to 10 TB depending on combiners, and why 10,000 reducers make 745 million tiny segments; stragglers: with two slow machines and 0.5% of attempts 10x slow, 2,000 tasks took 734.9 s on average without speculation and 407.4 s with backups past 1.5x the median, for 29.9 extra attempts; skew: a Zipf key distribution put 20.40x the average load on one reducer, a combiner brought it to 1.12x, salting the 10 hottest keys to 3.93x, and range boundaries from a 10,000-record sample to 1.24x; and, timed, counting 5 million records in 239–279 ms by sorting, 185–215 ms with a HashMap, and 7.6–9.9 ms with an array)

**Goal:**
- Design the engine that runs batch jobs over files too big for one machine: **splits** and **map tasks** scheduled near their data, **partitioning** and the **shuffle**, **combiners**, **reducers**, re-running failed tasks, **speculative execution** against stragglers, **skew** handling, and an **output commit** that makes a job's result appear exactly once.
- Know the trade-offs: task size against scheduling overhead, the number of reducers against segment size, speculation against wasted work, and hash against range partitioning.
- Ready for: "Design MapReduce" (or "a Spark-like engine"), "How does the shuffle work?", "One reducer takes hours: why, and what do you do?", "What happens when a machine dies mid-job?", "How do you make sure a job's output isn't written twice?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. No cluster was involved: the task times, machine speeds, failure rates and network numbers are assumptions fed to arithmetic and simulations. What I say about Hadoop MapReduce, Spark, the MapReduce and LATE papers, and HDFS is as I know them.
- `BatchEstimates`, `StragglerSim` and `SkewSim` print the same output every run: the same md5 on 6 runs (`b466873d`, `b8509ea2` and `81c3e7a0`), and the pasted output is a 7th. Their randomness is seeded.
- `ShuffleBench` times in-memory reduce-side work; its numbers are ranges over 7 runs (6 before the build plus the one pasted). Its counts and checksums don't depend on timing and were the same in every run.
- **What I changed after a run:** the first `StragglerSim` cut the policy names to fit the column, which hid the machine-failure rows' labels; I widened the column. In `SkewSim` the unsalted row said "1 salts"; it now says "no salting". Neither change touched a number.
- **What the runs showed:**
  - **Scale:** 10 TB in 128 MiB splits is 74,506 map tasks; on 3,200 slots that is 24 waves, about 54 s of map time if every task took 2.24 s. A shuffle is 10,000 GB with no reduction of the data, 3,000 GB at 30%, and 200 GB with a combiner, which is 57 s, 17 s and 1 s of network at 70% of 10 Gbit/s per machine.
  - **Segments:** each map writes one segment per reducer, so 10,000 reducers make 745,060,000 segments of about 4 KB.
  - **Stragglers:** without speculation the mean job took 734.9 s (p95 1,838 s) against a lower bound of 300 s. Backups past 3x, 1.5x and 1.1x the median took 439.4, 407.4 and 395.5 s, for 16.0, 29.9 and 86.8 extra attempts a job. A machine dying at 120 s cost 16.6 re-run attempts without speculation and was absorbed with it (408.2 s).
  - **Skew:** the largest of 100 reducers got 1.02x the mean load with uniform keys and 20.40x with Zipf s = 1.2. A combiner cut the shuffled records to 43.2% and the largest reducer to 1.12x. Salting the top 10 keys into 10 or 100 parts gave 3.93x and 2.52x. Range boundaries from samples of 100, 1,000, 10,000 and 100,000 records gave 4.06x, 1.86x, 1.24x and 1.15x; equal-width ranges gave 99.56x.
  - **Timed:** counting 5,000,000 records took 239–279 ms by sorting, 185–215 ms with a `HashMap` and 7.6–9.9 ms with an `int[]`; merging 100 sorted runs took 167–199 ms with a heap against 82–112 ms by concatenating and sorting again.
- It builds on [Day 19](day-19-distributed-job-scheduler.md) (scheduling jobs in time), [Day 53](day-53-workflow-orchestration-engine.md) (chaining jobs), [Day 54](day-54-cluster-scheduler.md) (placing tasks on machines), [Day 61](day-61-object-storage-service.md) (where input and output live), [Day 26](day-26-ad-click-aggregation.md) (pre-aggregation) and backend [Day 44](../backend/day-44-batch-processing.md) (one-machine batch jobs that survive crashes) and [Day 64](../backend/day-64-processing-data-larger-than-memory.md) (external sort).

---

## 1. The problem
> **In one line:** a computation over more data than one machine can read in time, written as simple functions, with the engine handling the machines, the network and the failures.
>
> **Picture:** a national census: thousands of counters each tally one district, then the tallies are sorted by region and added up by a few clerks.

Every night a company wants answers over all of yesterday's data: clicks per ad, revenue per merchant, a search index, a training set. One machine reading 10 TB at 500 MB/s needs 5.5 hours. Two hundred machines can do it in minutes, but then something always goes wrong: a machine dies, a disk is slow, one key has half the data. A batch engine lets the programmer write two functions, **map** (one record → key/value pairs) and **reduce** (one key and all its values → output), and does the rest: splitting, placing, moving data, retrying, and committing the result once.

## 2. Key definitions
> **In one line:** the words of a batch job.
>
> **Picture:** the census office's forms and roles.

- **Job:** one run of a program over an input; it has **stages** (map, reduce; in Spark-like engines, a chain of them).
- **Split:** a byte range of the input given to one map task, usually one storage block (128 MiB).
- **Task / attempt:** a unit of work (map task 17); an **attempt** is one try at it. A task can have several attempts: retries, and speculative backups.
- **Partitioner:** decides which reducer gets a key: `hash(key) mod R`, or ranges for a sorted output.
- **Shuffle:** moving map output to reducers: maps sort and write partitioned output to local disk; reducers fetch their partition from every map and merge.
- **Combiner:** a reduce run on a map's own output before the shuffle (local pre-aggregation); only valid when the reduce is associative and commutative.
- **Straggler:** a task much slower than its peers (bad disk, noisy neighbour, skewed input).
- **Speculative execution:** running a backup attempt of a slow task elsewhere and taking whichever finishes first.
- **Skew:** some keys or partitions with far more data than others.
- **Locality:** running a map on the machine (or rack) that stores its split.
- **Output committer:** the protocol that makes exactly one attempt's output per task, and the whole job's output, visible.

## 3. Step 1: requirements
> **In one line:** run any map/reduce program over petabytes, finish in a predictable time despite failures, and produce each output exactly once.
>
> **Picture:** the census rules: count everyone once, finish by the deadline, whatever happens to the counters.

**Functional:**
- Submit a job: input paths, the map and reduce code, the number of reducers, a partitioner, an optional combiner, an output path.
- Track progress per stage and task; kill a job; retry failed tasks automatically, and fail the job after a task fails N times.
- Write the output atomically: either the whole result appears at the output path, or nothing.
- Chain jobs (or stages in one job) and pass intermediate data between them.

**Non-functional (assumed):**
- 200 machines × 16 slots, 10 Gbit/s each; a 10 TB daily job should finish in about an hour.
- Machines fail (about once in 3 years each); disks get slow; the job must still finish, and in roughly the same time.
- The scheduler (the job master) can be restarted without losing the job.
- Map and reduce functions are deterministic, or at least their output is acceptable from any one attempt.

## 4. Step 2: estimates
> **In one line:** reading is parallel and cheap; the shuffle and the slowest task decide the time.
>
> **Picture:** the census timetable: counting is quick, collecting the forms is slow, and the last district decides when the report goes out.

```java
public class BatchEstimates {                                                   // back-of-envelope numbers for a daily batch job over 10 TB of logs on 200 machines
    static String gb(double bytes) { return String.format("%,.1f GB", bytes / 1e9); }
    public static void main(String[] a) {
        double input = 10e12, split = 128 * 1024 * 1024.0; int nodes = 200, slotsPerNode = 16, slots = nodes * slotsPerNode;
        long maps = (long) Math.ceil(input / split);
        System.out.println("1. tasks and waves");
        System.out.printf("  input 10 TB in 128 MiB splits = %,d map tasks | %d machines x %d slots = %,d slots | %d waves of maps%n", maps, nodes, slotsPerNode, slots, (maps + slots - 1) / slots);
        double mapRate = 60e6;                                                  // bytes a second one map task reads and parses (an assumption)
        double perTask = split / mapRate;
        System.out.printf("  one map task at 60 MB/s: %.2f s | map phase if every task is equal: %.0f s (%.1f min)%n", perTask, Math.ceil((double) maps / slots) * perTask, Math.ceil((double) maps / slots) * perTask / 60);
        System.out.printf("  aggregate read rate needed for that: %.1f GB/s, %.0f MB/s per machine (local disks: no network if the task runs where its block is)%n", slots * mapRate / 1e9, slotsPerNode * mapRate / 1e6);
        System.out.println("2. the shuffle");
        double[] ratios = { 1.0, 0.3, 0.02 }; String[] what = { "map output as large as its input (no combiner, e.g. a sort)", "map output 30% of input (projecting a few fields)", "map output 2% (a combiner pre-aggregates counts)" };
        double nicBytes = 10e9 / 8 * 0.7;                                       // 10 Gbit/s per machine, 70% usable
        for (int i = 0; i < 3; i++) {
            double sh = input * ratios[i], cross = sh * (nodes - 1) / nodes;     // with R reducers spread over all machines, all but 1/n of it crosses the network
            System.out.printf("  %-60s shuffle %s, %s over the network, %.0f s at 10 Gbit/s x 70%% per machine%n", what[i], gb(sh), gb(cross), cross / nodes / nicBytes);
        }
        int[] reducers = { 100, 1_000, 10_000 };
        for (int r : reducers) {
            double segs = (double) maps * r, perSeg = input * 0.3 / segs;
            System.out.printf("  R = %,6d reducers: %,.0f map-output segments of %,.0f bytes on average; each reducer fetches %,d segments and reads %s%n", r, segs, perSeg, maps, gb(input * 0.3 / r));
        }
        System.out.println("3. output and storage");
        double out = input * 0.3 * 0.25;
        System.out.printf("  output 25%% of the shuffle = %s, x3 replicas = %s written | intermediate data on local disks, not replicated: %s%n", gb(out), gb(out * 3), gb(input * 0.3));
        System.out.println("4. failures over one run");
        double mtbfDays = 3 * 365, runHours = 1.0;
        System.out.printf("  a machine failing once in 3 years, %d machines, a 1-hour job: %.3f failures expected per run, %.1f a month of daily runs%n", nodes, nodes * runHours / (mtbfDays * 24), nodes * runHours / (mtbfDays * 24) * 30);
        double lostMaps = (double) maps / nodes;
        System.out.printf("  one machine lost mid-shuffle: its %,.0f finished map outputs (on its local disk) must be re-run, %.1f%% of the map work%n", lostMaps, 100.0 / nodes);
        System.out.println("5. the cost of a straggler");
        double tail = perTask * 10;
        System.out.printf("  one map task 10x slow (a bad disk): %.1f s against %.2f s; the reduce phase can't finish until every map is done, so the job waits on the slowest of %,d%n", tail, perTask, maps);
        double pSlow = 0.001;
        System.out.printf("  if each task is slow with probability 0.1%%: P(no slow task among %,d) = %.3g, so a job without speculation almost always has stragglers%n", maps, Math.pow(1 - pSlow, maps));
    }
}
```

Real output (JDK 21):

```text
1. tasks and waves
  input 10 TB in 128 MiB splits = 74,506 map tasks | 200 machines x 16 slots = 3,200 slots | 24 waves of maps
  one map task at 60 MB/s: 2.24 s | map phase if every task is equal: 54 s (0.9 min)
  aggregate read rate needed for that: 192.0 GB/s, 960 MB/s per machine (local disks: no network if the task runs where its block is)
2. the shuffle
  map output as large as its input (no combiner, e.g. a sort)  shuffle 10,000.0 GB, 9,950.0 GB over the network, 57 s at 10 Gbit/s x 70% per machine
  map output 30% of input (projecting a few fields)            shuffle 3,000.0 GB, 2,985.0 GB over the network, 17 s at 10 Gbit/s x 70% per machine
  map output 2% (a combiner pre-aggregates counts)             shuffle 200.0 GB, 199.0 GB over the network, 1 s at 10 Gbit/s x 70% per machine
  R =    100 reducers: 7,450,600 map-output segments of 402,652 bytes on average; each reducer fetches 74,506 segments and reads 30.0 GB
  R =  1,000 reducers: 74,506,000 map-output segments of 40,265 bytes on average; each reducer fetches 74,506 segments and reads 3.0 GB
  R = 10,000 reducers: 745,060,000 map-output segments of 4,027 bytes on average; each reducer fetches 74,506 segments and reads 0.3 GB
3. output and storage
  output 25% of the shuffle = 750.0 GB, x3 replicas = 2,250.0 GB written | intermediate data on local disks, not replicated: 3,000.0 GB
4. failures over one run
  a machine failing once in 3 years, 200 machines, a 1-hour job: 0.008 failures expected per run, 0.2 a month of daily runs
  one machine lost mid-shuffle: its 373 finished map outputs (on its local disk) must be re-run, 0.5% of the map work
5. the cost of a straggler
  one map task 10x slow (a bad disk): 22.4 s against 2.24 s; the reduce phase can't finish until every map is done, so the job waits on the slowest of 74,506
  if each task is slow with probability 0.1%: P(no slow task among 74,506) = 4.23e-33, so a job without speculation almost always has stragglers
```

What it says:
- **Tasks:** 74,506 maps in 24 waves. Each task of a few seconds means the master schedules over a thousand tasks a second at the start of a wave. Tasks shorter than that waste time on start-up, so splits are not made much smaller than a block.
- **Reading:** 192 GB/s in aggregate, 960 MB/s per machine, possible only if the tasks read local disks; that is why the scheduler places maps where their blocks are.
- **Shuffle:** at 30% of the input it moves 2,985 GB across the network, 17 s of every machine's link if perfectly spread, which it never is. A combiner turns it into 1 s. Shrinking map output is the biggest lever.
- **Reducers:** few reducers make huge partitions (30 GB each with 100), and many make tiny segments. With 10,000 reducers each map writes 10,000 segments of 4 KB, and every reducer opens 74,506 of them: 745 million small random reads. Pick R so each reducer gets about 1–4 GB, and consider merging map outputs per machine before the fetch.
- **Failures:** a machine failure per run is rare (0.008), but over a month of daily runs one is likely (0.2) and a bigger cluster or longer job makes it routine. Losing a machine loses its map outputs too (0.5% of the maps here), because they sit on its local disk.
- **Stragglers are certain:** with 74,506 tasks, even a 0.1% chance of a slow task makes at least one slow task practically guaranteed (the chance of none is 4.23 × 10^−33).

## 5. Step 3: the API
> **In one line:** a job is a program plus a description of its data; the engine returns a handle to watch.
>
> **Picture:** the census form that tells each counter what to count and where to send it.

```text
POST /jobs        { name, jar_or_image, input: ["s3://logs/2026-12-06/*"], output: "s3://reports/2026-12-06/clicks",
                    map_class, reduce_class, combiner_class?, partitioner: "hash" | { range: "sample" }, reducers: 1000,
                    max_attempts: 4, speculation: { enabled: true, after_multiple_of_median: 1.5 } }      → 202 { job_id }
GET  /jobs/{id}   → { state, stages: [ { name, tasks: { pending, running, done, failed }, progress } ], counters, started, ended }
POST /jobs/{id}:kill
GET  /jobs/{id}/tasks/{t}/attempts → [ { attempt_id, machine, state, progress, started, ended, error } ]
```

The programmer's side is two functions: `map(key, value, emit)` and `reduce(key, Iterable<value>, emit)`, plus an optional `combine` with the reduce's signature. The output path must not exist; the job creates it only when it commits.

## 6. Step 4: the data model
> **In one line:** the master keeps the job, its tasks and attempts, and where each map output lives.
>
> **Picture:** the census office's wall chart of districts, counters and finished tallies.

| Table (in the master, checkpointed) | Key | Main fields |
|---|---|---|
| jobs | job_id | spec, state (running, committing, succeeded, failed, killed), stage, counters |
| tasks | job_id, stage, task | split (path, offset, length) or partition, state, attempts so far, committed attempt |
| attempts | attempt_id | task, machine, state (running, succeeded, failed, killed), progress 0–1, started, ended |
| map_outputs | job_id, map task | machine and port holding the output, size per partition (so reducers know what to fetch) |
| machines | machine_id | slots free, health, recent task failures (to stop scheduling on a bad machine) |

Map outputs are on the mappers' local disks, not in shared storage: writing 3 TB of intermediate data three times into a replicated file system would cost more than recomputing the rare lost map.

## 7. Step 5: the high-level design
> **In one line:** a master hands out tasks; workers run maps that write partitioned, sorted output locally; reducers pull, merge and write the final output through a committer.
>
> **Picture:** the counters, the sorting room, and the clerks who add up each region.

```text
 input files (block storage / object store)
      │ splits (one per block)
      ▼
 job master ──► scheduler: place map attempts near their blocks; track progress; back up stragglers; re-run failures
      │                                  ▲ heartbeats (progress, free slots)
      ▼                                  │
 workers: map attempt ─► combiner ─► partition + sort in memory ─► spill to local disk ─► merge spills ─► one file, R segments + index
                                                                                                │ HTTP fetch of segment r from every map
                                                                                                ▼
          reduce attempt r ─► fetch all segments ─► merge sort ─► reduce(key, values) ─► temp output ─► commit (rename) ─► output path
```

- **Map side:** a map attempt reads its split, applies the combiner when it spills, and writes one file with R sorted segments and an index.
- **Reduce side:** reducer r fetches segment r from every map (starting while maps still run), merges them into one sorted stream, and calls reduce once per key.
- **The master** knows every attempt and every map output's location. It re-runs a failed attempt, re-runs finished maps whose machine died while reducers still need them, and launches backups for stragglers near the end of a stage.
- **Commit:** each attempt writes to its own temporary directory; the first successful attempt of a task is committed by a rename, and the job commits when every task has (section 11).

## 8. Deep dive: stragglers and speculative execution
> **In one line:** a stage ends when its slowest task ends, so near the end the engine runs a second copy of anything that is clearly slow and takes the first to finish.
>
> **Picture:** the last few districts still counting; the office sends a second counter to each, and whichever finishes first is used.

```java
import java.util.*;

public class StragglerSim {                                                     // a map phase of 2,000 tasks on 50 machines x 4 slots: stragglers, speculative backups, and a machine that dies
    static final int MACH = 50, SLOTS = 4, TASKS = 2000;
    static class Att { int task, mach; double start, end; Att(int t, int m, double s, double e) { task = t; mach = m; start = s; end = e; } }
    // policy: spec = 0 for none, else launch a backup when an attempt has run longer than spec x the median finished duration
    static double[] run(long seed, double spec, int dieAt) {
        Random r = new Random(seed);
        double[] speed = new double[MACH]; Arrays.fill(speed, 1.0); speed[r.nextInt(MACH)] = 1 / 6.0; int s2; do s2 = r.nextInt(MACH); while (speed[s2] < 1); speed[s2] = 1 / 6.0;   // two machines with a bad disk: 6x slower
        double[] work = new double[TASKS]; for (int i = 0; i < TASKS; i++) work[i] = 30 * Math.exp(0.25 * r.nextGaussian());   // median 30 s
        Deque<Integer> pending = new ArrayDeque<>(); for (int i = 0; i < TASKS; i++) pending.add(i);
        boolean[] done = new boolean[TASKS], backedUp = new boolean[TASKS]; int[] doneOn = new int[TASKS]; int left = TASKS;
        List<Att> running = new ArrayList<>(); int[] busy = new int[MACH]; boolean[] dead = new boolean[MACH];
        List<Double> finished = new ArrayList<>(); double slotSec = 0; int attempts = 0;
        double t = 0;
        while (left > 0) {
            if (dieAt > 0 && t == dieAt) {                                      // machine 0 dies: its attempts and the map outputs on its disk are gone
                dead[0] = true; busy[0] = 0;
                for (Iterator<Att> it = running.iterator(); it.hasNext(); ) { Att x = it.next(); if (x.mach == 0) { slotSec += t - x.start; it.remove(); boolean other = false; for (Att y : running) other |= y.task == x.task; if (!other && !done[x.task]) { pending.addFirst(x.task); backedUp[x.task] = false; } } }
                for (int i = 0; i < TASKS; i++) if (done[i] && doneOn[i] == 0) { done[i] = false; left++; pending.addFirst(i); backedUp[i] = false; }
            }
            for (Iterator<Att> it = running.iterator(); it.hasNext(); ) {        // finish attempts due by t; the first attempt of a task wins, its twin is killed
                Att x = it.next();
                if (x.end <= t) { it.remove(); busy[x.mach]--; slotSec += x.end - x.start; if (!done[x.task]) { done[x.task] = true; doneOn[x.task] = x.mach; left--; finished.add(x.end - x.start); } }
            }
            for (Iterator<Att> it = running.iterator(); it.hasNext(); ) { Att x = it.next(); if (done[x.task]) { it.remove(); busy[x.mach]--; slotSec += t - x.start; } }
            double med = Double.NaN;
            if (spec > 0 && pending.isEmpty() && finished.size() >= 20) { List<Double> f = new ArrayList<>(finished); Collections.sort(f); med = f.get(f.size() / 2); }
            for (int m = 0; m < MACH; m++) {
                while (!dead[m] && busy[m] < SLOTS) {
                    Integer task = null;
                    if (!pending.isEmpty()) task = pending.poll();
                    else if (!Double.isNaN(med)) {                              // the oldest-running attempt past the threshold, not on this machine, not already backed up
                        Att best = null;
                        for (Att x : running) if (!backedUp[x.task] && x.mach != m && t - x.start > spec * med && (best == null || x.start < best.start)) best = x;
                        if (best != null) { task = best.task; backedUp[task] = true; }
                    }
                    if (task == null) break;
                    double slow = r.nextDouble() < 0.005 ? 10 : 1;              // 0.5% of attempts hit a transient 10x slowdown
                    running.add(new Att(task, m, t, t + work[task] * slow / speed[m])); busy[m]++; attempts++;
                }
            }
            t += 1;
        }
        return new double[]{ t - 1, attempts - TASKS, slotSec };
    }
    public static void main(String[] a) {
        int trials = 200; double ideal = 0; Random w = new Random(1);
        System.out.println("2,000 map tasks (median 30 s), 50 machines x 4 slots, two machines 6x slow, 0.5% of attempts 10x slow; " + trials + " trials each, 1 s steps");
        System.out.printf("  %-52s %9s %8s %8s %15s %10s%n", "policy", "mean (s)", "p95 (s)", "max (s)", "extra attempts", "slot-time");
        double base = 0;
        for (double spec : new double[]{ 0, 3.0, 1.5, 1.1 }) {
            for (int die : new int[]{ 0, 120 }) {
                if (die > 0 && spec != 0 && spec != 1.5) continue;
                double[] ms = new double[trials]; double extra = 0, ss = 0;
                for (int i = 0; i < trials; i++) { double[] x = run(1000 + i, spec, die); ms[i] = x[0]; extra += x[1]; ss += x[2]; }
                Arrays.sort(ms); double mean = Arrays.stream(ms).average().getAsDouble();
                if (spec == 0 && die == 0) base = ss / trials;
                String name = (spec == 0 ? "no speculation" : "backup past " + spec + "x the median") + (die > 0 ? ", machine dies at 120 s" : "");
                System.out.printf("  %-52s %9.1f %8.0f %8.0f %15.1f %9.1f%%%n", name, mean, ms[(int) (trials * 0.95) - 1], ms[trials - 1], extra / trials, 100 * (ss / trials) / base);
            }
        }
        System.out.printf("  lower bound with no stragglers at all: 2,000 x 30 s / 200 slots = %.0f s (10 waves)%n", 2000 * 30.0 / 200);
    }
}
```

Real output (JDK 21):

```text
2,000 map tasks (median 30 s), 50 machines x 4 slots, two machines 6x slow, 0.5% of attempts 10x slow; 200 trials each, 1 s steps
  policy                                                mean (s)  p95 (s)  max (s)  extra attempts  slot-time
  no speculation                                           734.9     1838     2204             0.0     100.0%
  no speculation, machine dies at 120 s                    761.0     1801     2729            16.6     100.8%
  backup past 3.0x the median                              439.4      537      621            16.0      98.6%
  backup past 1.5x the median                              407.4      534      744            29.9      98.5%
  backup past 1.5x the median, machine dies at 120 s       408.2      527      739            45.9      99.2%
  backup past 1.1x the median                              395.5      502      616            86.8      99.0%
  lower bound with no stragglers at all: 2,000 x 30 s / 200 slots = 300 s (10 waves)
```

What it shows:
- **Without speculation the tail decides everything:** the mean was 734.9 s against a 300 s lower bound, and the p95 was 1,838 s. A task that lands on a 6x-slow machine, or hits a transient 10x slowdown, runs for 180–1,800 s, and the stage waits for it.
- **Backups fix most of it:**
  - **Past 3x the median:** 439.4 s on average (p95 537 s) for 16.0 extra attempts out of 2,000 (0.8%).
  - **Past 1.5x:** 407.4 s, for 29.9 extra attempts.
  - **Past 1.1x:** 395.5 s, but 86.8 extra attempts. The last few percent of speed cost almost three times the extra work.
- **Total slot time went slightly down (98.5–99.0%):** killing a straggler early saves more slot time than its backup costs. On a busy shared cluster with other jobs waiting, as I know it, aggressive speculation hurts them, which is why engines cap the number of backups and launch them only when slots are free.
- **Backups launch only when no task is pending** and at least 20 tasks have finished, so there is a median to compare with. Each backup avoids the original's machine. Here a backup may still land on the other slow machine; the LATE scheduler's ideas (rank tasks by estimated time left, and don't place backups on slow machines), as I know them, address exactly that (practice C4).
- **A machine dying at 120 s** cost 16.6 re-run attempts on average: its running attempts plus every finished map output on its disk. Without speculation the mean rose to 761.0 s (the two rows don't see identical stragglers, because slow attempts are drawn per attempt). With speculation it was 408.2 s, the same as without the failure.
- **What the master needs for this:** progress reports from every attempt (in heartbeats), the distribution of finished durations, and the freedom to kill attempts. Tasks must be idempotent, because two attempts of the same task may both finish (section 11).

## 9. Deep dive: skew, combiners and partitioning
> **In one line:** hash partitioning balances keys, not records; a hot key lands on one reducer whatever you do, unless you shrink it with a combiner or split it with salting.
>
> **Picture:** one region with half the country's population, handed to a single clerk.

```java
import java.util.*;

public class SkewSim {                                                          // a word count over Zipf-distributed keys: reducer load under hash partitioning, combiners, salting hot keys, and range partitions from a sample
    static int zipf(Random r, double[] cdf) { int i = Arrays.binarySearch(cdf, r.nextDouble()); return i >= 0 ? i : -i - 1; }
    static double[] cdf(int n, double s) { double[] c = new double[n]; double sum = 0; for (int i = 0; i < n; i++) { sum += 1 / Math.pow(i + 1, s); c[i] = sum; } for (int i = 0; i < n; i++) c[i] /= sum; c[n - 1] = 1; return c; }
    static int part(int key, int salt, int R) { return Math.floorMod(Integer.hashCode(key * 31 + salt) * 0x9E3779B9, R); }
    public static void main(String[] a) {
        int N = 2_000_000, K = 100_000, R = 100, MAPS = 200;
        System.out.println("1. reducer load: 2,000,000 records, 100,000 distinct keys, 100 reducers, hash partitioning");
        for (double s : new double[]{ 0.0, 0.8, 1.0, 1.2 }) {
            Random r = new Random(69); double[] c = cdf(K, s); long[] load = new long[R]; int[] keyCount = new int[K];
            for (int i = 0; i < N; i++) { int k = zipf(r, c); keyCount[k]++; load[part(k, 0, R)]++; }
            long max = Arrays.stream(load).max().getAsLong();
            System.out.printf("  Zipf s = %.1f: hottest key %,9d records (%5.2f%%) | largest reducer %,9d, %5.2fx the mean %,d%n", s, keyCount[0], 100.0 * keyCount[0] / N, max, max / (N / (double) R), N / R);
        }
        System.out.println("2. combiners (s = 1.0, 200 map tasks of 10,000 records each)");
        { Random r = new Random(69); double[] c = cdf(K, 1.0); long pairs = 0; long[] load = new long[R];
          for (int m = 0; m < MAPS; m++) { Map<Integer, Integer> local = new HashMap<>(); for (int i = 0; i < N / MAPS; i++) local.merge(zipf(r, c), 1, Integer::sum); pairs += local.size(); for (int k : local.keySet()) load[part(k, 0, R)]++; }
          long max = Arrays.stream(load).max().getAsLong();
          System.out.printf("  records shuffled: %,d without a combiner, %,d with one (%.1f%%) | largest reducer now receives %,d, %.2fx the mean%n", N, pairs, 100.0 * pairs / N, max, max / (pairs / (double) R)); }
        System.out.println("3. salting a non-combinable job (s = 1.2, each record must reach a reducer, e.g. a join or collecting values)");
        for (int salts : new int[]{ 1, 10, 100 }) {
            Random r = new Random(69); double[] c = cdf(K, 1.2); long[] load = new long[R]; int[] cnt = new int[K];
            for (int i = 0; i < N; i++) cnt[zipf(r, c)]++;
            Integer[] order = new Integer[K]; for (int i = 0; i < K; i++) order[i] = i; Arrays.sort(order, (x, y) -> cnt[y] - cnt[x]);
            Set<Integer> hot = new HashSet<>(); for (int i = 0; i < 10; i++) hot.add(order[i]);   // the 10 hottest keys, found by a sample in practice
            Random r2 = new Random(70);
            for (int k = 0; k < K; k++) for (int j = 0; j < cnt[k]; j++) load[part(k, hot.contains(k) ? r2.nextInt(salts) : 0, R)]++;
            long max = Arrays.stream(load).max().getAsLong();
            System.out.printf("  %-28s largest reducer %,9d, %5.2fx the mean%s%n", salts == 1 ? "no salting:" : "top 10 keys in " + salts + " salts:", max, max / (N / (double) R), salts == 1 ? "" : " | a second step merges up to " + salts + " partial results per hot key");
        }
        System.out.println("4. range partitioning for a global sort: boundaries from a random sample");
        { Random r = new Random(69); long[] keys = new long[N]; for (int i = 0; i < N; i++) keys[i] = (long) (Math.exp(r.nextGaussian() * 2) * 1000);   // skewed values: lognormal
          for (int sample : new int[]{ 100, 1_000, 10_000, 100_000 }) {
              Random rs = new Random(sample); long[] smp = new long[sample]; for (int i = 0; i < sample; i++) smp[i] = keys[rs.nextInt(N)]; Arrays.sort(smp);
              long[] cut = new long[R - 1]; for (int i = 1; i < R; i++) cut[i - 1] = smp[(int) ((long) i * sample / R)];
              long[] load = new long[R]; for (long k : keys) { int p = Arrays.binarySearch(cut, k); p = p >= 0 ? p : -p - 1; load[p]++; }
              long max = Arrays.stream(load).max().getAsLong(), min = Arrays.stream(load).min().getAsLong();
              System.out.printf("  sample %,7d: largest range %,7d (%.2fx the mean), smallest %,6d%n", sample, max, max / (N / (double) R), min);
          }
          long[] load = new long[R]; long lo = Arrays.stream(keys).min().getAsLong(), hi = Arrays.stream(keys).max().getAsLong();
          for (long k : keys) load[(int) Math.min(R - 1, (k - lo) * R / (hi - lo + 1))]++;
          System.out.printf("  equal-width ranges over [min, max] instead: largest %,d (%.2fx the mean), %d of 100 ranges empty%n", Arrays.stream(load).max().getAsLong(), Arrays.stream(load).max().getAsLong() / (N / (double) R), Arrays.stream(load).filter(x -> x == 0).count()); }
    }
}
```

Real output (JDK 21):

```text
1. reducer load: 2,000,000 records, 100,000 distinct keys, 100 reducers, hash partitioning
  Zipf s = 0.0: hottest key        26 records ( 0.00%) | largest reducer    20,331,  1.02x the mean 20,000
  Zipf s = 0.8: hottest key    44,001 records ( 2.20%) | largest reducer    65,010,  3.25x the mean 20,000
  Zipf s = 1.0: hottest key   165,259 records ( 8.26%) | largest reducer   185,355,  9.27x the mean 20,000
  Zipf s = 1.2: hottest key   392,413 records (19.62%) | largest reducer   408,070, 20.40x the mean 20,000
2. combiners (s = 1.0, 200 map tasks of 10,000 records each)
  records shuffled: 2,000,000 without a combiner, 863,678 with one (43.2%) | largest reducer now receives 9,672, 1.12x the mean
3. salting a non-combinable job (s = 1.2, each record must reach a reducer, e.g. a join or collecting values)
  no salting:                  largest reducer   408,070, 20.40x the mean
  top 10 keys in 10 salts:     largest reducer    78,642,  3.93x the mean | a second step merges up to 10 partial results per hot key
  top 10 keys in 100 salts:    largest reducer    50,348,  2.52x the mean | a second step merges up to 100 partial results per hot key
4. range partitioning for a global sort: boundaries from a random sample
  sample     100: largest range  81,288 (4.06x the mean), smallest    369
  sample   1,000: largest range  37,113 (1.86x the mean), smallest  9,866
  sample  10,000: largest range  24,829 (1.24x the mean), smallest 14,448
  sample 100,000: largest range  23,037 (1.15x the mean), smallest 18,099
  equal-width ranges over [min, max] instead: largest 1,991,175 (99.56x the mean), 62 of 100 ranges empty
```

What it shows:
- **Hash partitioning is fine for uniform keys** (1.02x the mean) and bad for Zipf-like ones. At s = 1.2 the hottest key alone had 19.62% of the records, so its reducer got 20.40x the mean, and the reduce stage would take about 20 times as long as a balanced one. Real keys (users, URLs, products, countries) are often Zipf-like.
- **A combiner is the first fix:** with local pre-aggregation each map sends one record per distinct key it saw. The shuffle shrank to 43.2% of the records, and the largest reducer to 1.12x. It works only for associative, commutative reductions: sums, counts, max, min, and averages as (sum, count) pairs (practice C3).
- **Salting, for reductions that can't combine** (joins, collecting all values): add a random suffix 0..k−1 to each hot key, so its records spread over k reducers, then merge the k partial results in a second step.
  - With the top 10 keys in 10 salts, the largest reducer fell from 20.40x to 3.93x the mean; with 100 salts, to 2.52x.
  - The rest is the long tail of less hot keys: salting only the top 10 leaves the 11th hottest alone. Finding the hot keys needs a sample or yesterday's statistics.
  - As I know it, Spark's adaptive execution splits skewed partitions automatically at run time.
- **Range partitioning** (needed for a globally sorted output, as in TeraSort) takes its boundaries from a sample.
  - With one sample per range (100 for 100 reducers), the largest range got 4.06x the mean; 1,000 samples gave 1.86x, 10,000 gave 1.24x, and 100,000 gave 1.15x.
  - Equal-width ranges over [min, max] put 99.56% of the data in one range and left 62 empty, because the values were lognormal.
  - Sample at least about 100 records per reducer.

## 10. Deep dive: the shuffle, timed
> **In one line:** maps sort and spill, reducers merge; in memory a hash table or an array beats sorting, but on disk the sorted merge is what lets data far bigger than memory flow through.
>
> **Picture:** clerks sorting the forms into region trays as they count, so each regional clerk only has to merge trays that are already in order.

```java
import java.util.*;

public class ShuffleBench {                                                     // the reduce side of a word count, timed: sort then count runs, a HashMap, and a counting array; and merging 100 sorted map outputs
    static int[] data(int n, int k) {
        Random r = new Random(69); double[] c = new double[k]; double sum = 0; for (int i = 0; i < k; i++) { sum += 1.0 / (i + 1); c[i] = sum; } for (int i = 0; i < k; i++) c[i] /= sum; c[k - 1] = 1;
        int[] d = new int[n]; for (int i = 0; i < n; i++) { int j = Arrays.binarySearch(c, r.nextDouble()); d[i] = (j >= 0 ? j : -j - 1) * 7919 % k; } return d;   // Zipf s = 1, hot keys scattered over the key space
    }
    static long sink;
    static long[] bySort(int[] d) { int[] s = d.clone(); Arrays.sort(s); long distinct = 0, best = 0, run = 0; for (int i = 0; i < s.length; i++) { run = i > 0 && s[i] == s[i - 1] ? run + 1 : 1; if (run == 1) distinct++; best = Math.max(best, run); } return new long[]{ distinct, best }; }
    static long[] byHash(int[] d) { Map<Integer, Integer> m = new HashMap<>(); for (int x : d) m.merge(x, 1, Integer::sum); long best = 0; for (int v : m.values()) best = Math.max(best, v); return new long[]{ m.size(), best }; }
    static long[] byArray(int[] d, int k) { int[] c = new int[k]; for (int x : d) c[x]++; long distinct = 0, best = 0; for (int v : c) { if (v > 0) distinct++; best = Math.max(best, v); } return new long[]{ distinct, best }; }
    static long mergeHeap(int[][] runs) {                                       // k-way merge: a heap of (value, run) heads
        PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> Long.compare(x[0], y[0])); int[] pos = new int[runs.length];
        for (int i = 0; i < runs.length; i++) pq.add(new long[]{ runs[i][0], i });
        long check = 0, n = 0, prev = Long.MIN_VALUE;
        while (!pq.isEmpty()) { long[] h = pq.poll(); int i = (int) h[1]; if (h[0] < prev) throw new AssertionError(); prev = h[0]; check += h[0] * (++n % 7); if (++pos[i] < runs[i].length) { h[0] = runs[i][pos[i]]; pq.add(h); } }
        return check;
    }
    static long mergeSort(int[][] runs) { int tot = 0; for (int[] r : runs) tot += r.length; int[] all = new int[tot]; int p = 0; for (int[] r : runs) { System.arraycopy(r, 0, all, p, r.length); p += r.length; } Arrays.sort(all); long check = 0, n = 0; for (int x : all) check += x * (++n % 7); return check; }
    public static void main(String[] a) {
        int n = 5_000_000, k = 100_000; int[] d = data(n, k);
        int[][] runs = new int[100][]; for (int i = 0; i < 100; i++) { runs[i] = Arrays.copyOfRange(d, i * 50_000, (i + 1) * 50_000); Arrays.sort(runs[i]); }
        double[] ms = new double[5]; long[][] res = new long[3][]; long[] chk = new long[2];
        for (int round = 0; round < 2; round++) {                               // round 2 is printed
            long t0 = System.nanoTime(); res[0] = bySort(d); ms[0] = (System.nanoTime() - t0) / 1e6;
            t0 = System.nanoTime(); res[1] = byHash(d); ms[1] = (System.nanoTime() - t0) / 1e6;
            t0 = System.nanoTime(); res[2] = byArray(d, k); ms[2] = (System.nanoTime() - t0) / 1e6;
            t0 = System.nanoTime(); chk[0] = mergeHeap(runs); ms[3] = (System.nanoTime() - t0) / 1e6;
            t0 = System.nanoTime(); chk[1] = mergeSort(runs); ms[4] = (System.nanoTime() - t0) / 1e6;
        }
        System.out.printf("counting 5,000,000 records over 100,000 keys (Zipf s = 1): %,d distinct, hottest %,d, the same three ways: %s%n", res[0][0], res[0][1], Arrays.equals(res[0], res[1]) && Arrays.equals(res[1], res[2]));
        System.out.printf("  sort, then count runs           %7.1f ms%n  HashMap<Integer, Integer>.merge %7.1f ms%n  int[] of counts (dense keys)    %7.1f ms%n", ms[0], ms[1], ms[2]);
        System.out.printf("merging 100 sorted runs of 50,000 (checksums equal: %s)%n  k-way merge with a heap         %7.1f ms%n  concatenate and sort again      %7.1f ms%n", chk[0] == chk[1], ms[3], ms[4]);
    }
}
```

Real output (JDK 21):

```text
counting 5,000,000 records over 100,000 keys (Zipf s = 1): 99,733 distinct, hottest 413,581, the same three ways: true
  sort, then count runs             239.4 ms
  HashMap<Integer, Integer>.merge   186.9 ms
  int[] of counts (dense keys)        7.6 ms
merging 100 sorted runs of 50,000 (checksums equal: true)
  k-way merge with a heap           166.6 ms
  concatenate and sort again         81.8 ms
```

Over 7 runs:
- **Aggregating 5,000,000 records:**
  - Sorting and counting runs took 239–279 ms and a `HashMap<Integer, Integer>` 185–215 ms; the `HashMap` was faster in 7 of 7 runs. It pays for a hash per record, boxing, and a table of 99,733 entries, which probably fits poorly in the CPU cache.
  - An `int[]` of counts took 7.6–9.9 ms, at least 19 times faster than the `HashMap`, but it works only for dense integer keys.
  - **The lesson for engines:** hash aggregation in memory where it fits (as I know it, Spark and most SQL engines do this, and fall back to sorting and spilling when memory runs out), and sorting where data must be spilled or the output must be ordered.
- **Merging 100 sorted runs of 50,000:** a heap merge took 167–199 ms, and concatenating and sorting again took 82–112 ms. In memory the primitive sort wins, because the heap moves boxed `long[]` objects. A reducer doesn't have its input in memory, though: it streams 74,506 segments from disk and network, and a k-way merge reads each one sequentially, holds only one record per run, and starts emitting before the last run arrives.
- **What a real shuffle adds, as I know Hadoop's:**
  - **Map side:** a circular in-memory buffer that is sorted by (partition, key) and spilled when 80% full; the spills are merged into one file per map with an index of segment offsets.
  - **Reduce side:** parallel fetch threads, merging in memory and on disk, and the reduce starting only when every map has finished (it can't see a key's values until all maps have reported).
  - **Push-based shuffles** (as I know them, in newer Spark) merge segments on the way to cut the small-segment problem from section 4.

## 11. Deep dive: committing output exactly once
> **In one line:** every attempt writes privately; the master lets exactly one attempt per task commit, and the job's output appears by one final rename or manifest.
>
> **Picture:** each counter fills in a draft form; only the one the office accepts is copied into the register, and the register is published once complete.

- **Why it's needed:** retries and speculation mean two attempts of a task can both write output, and a crashed job can leave half its files. Readers must never see duplicates or a partial result.
- **The protocol** (the classic file output committer, as I know it):
  1. Each attempt writes to `output/_temporary/<attempt>/`.
  2. When an attempt finishes, it asks the master "may I commit task t?". The master says yes to the first and no to all others (practice C5), and the winner renames its directory to `output/_temporary/<task>/`.
  3. When every task has committed, the job commit moves everything into `output/` and writes `_SUCCESS`. Downstream jobs wait for `_SUCCESS` (or a manifest), never for files to appear.
- **On object stores** rename isn't atomic or cheap (it is a copy, as I know S3), so engines use committers that write a manifest listing the files, or multipart uploads completed only at commit. Table formats such as Iceberg and Delta make the commit one atomic metadata swap.
- **Side effects:** a task that writes to an external system (a database, an API) bypasses the committer, so a retry duplicates the writes. Make those writes idempotent (a key per record), or move them to a separate step after the commit.

## 12. Consistency: determinism and re-execution
> **In one line:** the engine's fault tolerance is "run it again", which is only correct if running it again gives an acceptable answer.
>
> **Picture:** recounting a district gives the same tally, as long as nobody counts by the time of day.

- **Deterministic functions:** a re-run map must produce the same output, because reducers may have fetched the first attempt's output and fetch the rest from the second. Random numbers need a seed derived from the task, not the clock; iteration over a hash map must not decide the output order where order matters.
- **Lineage:** a lost map output is recomputed from its input split, which is still in durable storage. Spark generalises this: lost partitions are recomputed from the chain of stages that produced them, as I know it.
- **When a map must be re-run:** its machine died, and some reducer that hasn't yet fetched its segment still needs it. If every reducer already fetched it, it doesn't need re-running (practice C6). If a reducer reports fetch failures from a live machine, the master may decide the output is corrupt and re-run the map.
- **The master itself:** it checkpoints job state (done tasks and committed outputs); after a restart, it reloads them and re-runs what was in flight. Running attempts may be lost, never committed work.

## 13. Failures and changes
> **In one line:** what breaks in practice, and what the engine does.
>
> **Picture:** the census office's contingency plan.

- **A worker dies:** its attempts are re-run elsewhere, and its completed map outputs too, if still needed (16.6 attempts per failure in the simulation).
- **A task fails repeatedly** (bad record, out of memory): after `max_attempts` the job fails. Optionally skip bad records after a few failures and report them (backend Day 44's skip policy).
- **A machine is slow or flaky:** blacklist it for the job after several task failures; speculation covers the slowness.
- **A hot key** (section 9): combiner, salting, or a dedicated path for the top keys.
- **Too many small files** in the input: combine them into larger splits (practice C1's planner), or the master drowns in tiny tasks.
- **A job much bigger than usual:** the number of reducers must scale with the data; adaptive engines pick it after the map stage from the measured partition sizes, as I know Spark's adaptive query execution.
- **Changing the code of a running pipeline:** jobs are runs of immutable versions; the next run picks up the new version, and a failed run can be re-run with the old one over the same input.

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the programs used.
>
> **Picture:** the tools on the census clerk's desk.

- **`Random` with a seed, `nextGaussian`, `Math.exp`:** lognormal task times and reproducible simulations.
- **`Arrays.binarySearch`:** sampling from a cumulative distribution (Zipf), and finding a key's range among sorted boundaries.
- **`Math.floorMod`:** a partition index that is never negative.
- **`Arrays.sort(int[])`, `HashMap.merge`:** the two ways to aggregate.
- **`PriorityQueue` with a comparator:** the k-way merge of sorted runs.
- **`ArrayDeque`, `Iterator.remove`:** the pending queue and removing finished attempts while scanning.

## 15. Common mistakes
> **In one line:** the batch-engine bugs that reach production.
>
> **Picture:** the census forms that got counted twice or lost.

1. **No combiner** on an aggregation: shuffling 2,000,000 records where 863,678 would do.
2. **A combiner on a non-associative function:** averaging averages (practice C3).
3. **Ignoring skew:** one reducer with 20x the load, so the job is 20x slower than it needs to be.
4. **Far too many reducers:** millions of tiny segments and files; or far too few, so reducers spill and run for hours.
5. **No speculation, or unlimited speculation:** a 2x slower job, or a cluster full of duplicate work.
6. **Non-deterministic map functions:** re-runs and backups give reducers inconsistent data.
7. **Writing directly to the final output path:** a failed or retried job leaves duplicates or a partial result.
8. **Side effects in tasks** (sending emails, writing to a database) without idempotency.
9. **Downstream jobs starting when files appear** instead of on `_SUCCESS` or a manifest.
10. **Equal-width ranges for a sorted output:** 99.56% of the data in one range here.
11. **Splitting small files one task each:** the master schedules millions of tasks that each run for milliseconds.
12. **Assuming map outputs are durable:** they live on local disks and disappear with the machine.

## 16. Every-corner checklist
> **In one line:** what to check in any batch-job design.
>
> **Picture:** the census office's checklist before publishing.

- Input: split sizes, small files combined, splittable compression (gzip isn't, as I know it).
- Map output size: a combiner where the reduce allows it, projection of only needed fields, compression.
- Reducers: about 1–4 GB each; skew measured (largest partition against the mean).
- Partitioner: hash for aggregation, sampled ranges for sorted output; hot keys handled.
- Speculation: when it starts, how many backups, where they may run.
- Failure: max attempts, blacklisting, map re-runs on machine loss, master checkpointing.
- Output: attempt directories, one commit per task, a job-level commit marker.
- Determinism of user code; idempotency of any side effect.
- Observability: per-task duration distribution, bytes per partition, spill counts, fetch failures.

## 17. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards with a census map on the back.

1. **How does MapReduce work?** Maps turn input splits into key/value pairs, the shuffle groups pairs by key across machines (partition, sort, fetch, merge), and reduces process each key's values.
2. **Why put maps near the data?** Reading 10 TB needs 192 GB/s here; local disks give it, the network can't.
3. **What is a combiner?** A reduce run on each map's output before the shuffle; it shrank the shuffle to 43.2% of the records here. Only for associative, commutative operations.
4. **What is the shuffle's cost?** Network and disk: 3 TB moved at 30% output, and with many reducers millions of small segment reads.
5. **What is a straggler, and what do you do?** A task far slower than its peers; run a backup copy past about 1.5x the median and take the first to finish. That cut 734.9 s to 407.4 s here.
6. **Why not always speculate early?** Backups at 1.1x cost 86.8 extra attempts against 29.9 at 1.5x, for 12 s.
7. **One reducer takes hours. Why?** Skew: a hot key on one reducer (20.40x the mean here). Use a combiner, salting with a second merge step, or split the partition adaptively.
8. **How do you produce a globally sorted output?** Range partitioning with boundaries from a sample: 10,000 samples gave 1.24x the mean, against 4.06x with 100.
9. **A machine dies mid-job. What happens?** Its running attempts and its finished map outputs still needed by reducers are re-run elsewhere.
10. **How do you avoid duplicate output?** Attempts write to temporary paths; one attempt per task commits; the job commits with one marker or manifest.
11. **Why must map functions be deterministic?** Re-runs and backups replace outputs that reducers may have partly fetched.
12. **MapReduce or Spark?** Spark keeps intermediate data in memory across many stages and recomputes lost partitions from lineage. MapReduce writes everything to disk between jobs, which is simpler and slower for multi-stage work, as I know them.

## 18. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the census office's incident book.

1. **A nightly job used to take 40 minutes and now takes 3 hours; one reducer is at 99% for 2 hours.** A new hot key (a bot, a default value like `null` or "unknown"). Filter or salt it; check for default values first.
2. **Job time varies from 30 to 90 minutes with the same input.** Stragglers on bad machines. Enable speculation, and blacklist machines with repeated slow tasks.
3. **Downstream reports sometimes double-count a day.** A job retried after partly writing output, or a reader started before the commit. Use a committer and `_SUCCESS`.
4. **The master is slow and the job spends minutes "scheduling".** Millions of tiny input files, one task each. Combine small files into larger splits.
5. **A rerun of a failed job gives slightly different totals.** A non-deterministic map (random sampling without a fixed seed, the current time). Seed from the task id, take time from the data.
6. **Reducers report many fetch failures and maps are re-run over and over.** A sick machine serving map output, or too many tiny segments overloading the shuffle service. Blacklist it, reduce R, or merge segments on the map side.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the census clerk's homework and pocket card.

- **Practice:** [Day 69 practice problems](day-69-practice-problems.md): estimates (tasks, shuffle, reducers), design questions, and 6 Java problems (a split planner, range partitioning from a sample, combiners that stay correct, choosing which tasks to back up, an output commit protocol, and which maps to re-run after a machine dies).
- **Quick revision:**
  - Split → map → (combine) → partition, sort, spill → fetch, merge → reduce → commit.
  - Maps near data; map output on local disk; reducers about 1–4 GB each.
  - Combiner only for associative, commutative reductions; averages as (sum, count).
  - Stragglers: backups past about 1.5x the median, only when slots are free, never on the same machine.
  - Skew: measure the largest partition; combine, salt, or split adaptively; sample for ranges.
  - Failures: re-run attempts; re-run lost map outputs still needed; deterministic tasks.
  - Output: attempt directories, one commit per task, one job commit marker.
