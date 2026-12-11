# Day 105: Design a Fair Scheduler for a Multi-Tenant Job Queue (share one worker pool between tenants by **weight**, measured in **work done**, not jobs; build **deficit round robin** with a quantum per tenant and a deficit counter, and **weighted fair queuing** with virtual finish tags in a priority queue; keep jobs in order within each tenant, never idle while work waits, and bound how unfair it can ever get)

**Goal:**
- Design the piece that sits in front of a shared worker pool (a CI farm, a GPU cluster, a database's query queue, an API gateway) so that one tenant's flood of jobs can't starve the others:
  - **Fair by work, not by job count:** a tenant submitting 40-unit jobs and one submitting 1-unit jobs should get the same work per unit of weight, not the same number of jobs.
  - **Weights:** a tenant with weight 4 gets 4 times the work of a tenant with weight 1 while both have jobs waiting.
  - **Deficit round robin (DRR):** tenants take turns; each turn adds `quantum × weight` to the tenant's deficit; the tenant runs jobs from the front of its queue while the next job's cost fits in the deficit; an empty tenant leaves the round and **loses** its leftover deficit.
  - **Weighted fair queuing (WFQ), self-clocked:** each job gets a virtual finish tag `max(V, tenant's last tag) + cost / weight`; the job with the smallest tag runs next; V is the tag of the job now running.
  - **FIFO within a tenant**, **work conserving** (never idle while any job waits), and every job exactly once.
- Get the edge cases right: a job bigger than one quantum, a tenant that goes quiet and comes back, a burst of 60 jobs at once, a tenant whose queue empties mid-turn, and a one-job-at-a-time `next()` API.
- Know what interviewers probe: why round robin by jobs is unfair, why strict priority starves, what DRR's deficit is for, why the deficit is reset when a tenant goes idle, what V does in WFQ, and the O(1) versus O(log n) trade-off.
- Ready for: "Design a job scheduler shared by many customers", "How do you stop a noisy neighbour?", "Implement weighted round robin", "What is deficit round robin?", "How does fair queuing work?".

**Run:** `javac FairLab.java && java FairLab` on JDK 21 (about 2 s: a traced example, long-run shares of four schedulers, 4 random worlds for each fair scheduler, then 9 planted bugs each re-run on the worlds). The timed part uses the lab's classes: `javac FairLab.java FairTimed.java && java FairTimed` (about 20 s; times change on every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. DRR is from Shreedhar and Varghese (1995) and self-clocked fair queuing from Golestani (1994), as I know them; the fairness bound I check against is my own derivation (section 6), not a quoted constant.
- `FairLab` printed the same output on 6 runs (md5 `9cc89444`), and the pasted output is a 7th.
- **Checks inside the lab**, on 4 seeded worlds (6 tenants with weights 1, 1, 2, 2, 3, 4 and different job sizes, 1 to 40 cost units; offered load 0.9, 1.0, 1.1 and 1.3 of a server that does 40 cost units per tick; two tenants that sometimes dump 60 jobs at once; 10,000 ticks of arrivals, then drained):
  - every job dispatched exactly once, and none left at the end;
  - jobs of one tenant dispatched in submission order;
  - the scheduler never returns "nothing" while jobs wait;
  - **bounded unfairness:** for every pair of tenants and every stretch of time in which both had jobs waiting, the change in `served_i / w_i − served_j / w_j` stays within 160 cost units.
- **Checked by a separate program:** `xcheck.py` replays a dump of every enqueue and dispatch in Python, runs its own DRR and its own self-clocked WFQ written from the rules, requires the exact same dispatch sequence, and repeats the four checks with its own code (section 7).
- **Things I changed after a run:**
  - **The long-run share table first showed DRR giving B (weight 2) 20.8% instead of 28.6%.** DRR was right; my test kept only 5 jobs queued per tenant, so B (small jobs, quantum 40) emptied its queue mid-turn, left the round and lost its deficit, which is exactly what DRR should do with a tenant that isn't backlogged. The test now keeps 50 jobs queued, so all three tenants really are always backlogged, and both fair schedulers give 14.3 / 28.6 / 57.1%.
  - **The bound:** I first wrote the DRR bound as 2Q + 3Max in a comment. Re-deriving it carefully (section 6) gives 3Q + 2Max = 140; the check uses 160, which is above both that and twice SCFQ's textbook bound (2 × 80). The number checked never changed; only the comment did.
  - The drain after the arrivals stopped was first allowed 200,000 ticks; a scheduler that strands jobs (the planted bug `DROPPED_WHEN_BROKE`) then spun for all of them. It's now 20,000 ticks, which only changes that bug's idle count.
  - **`xcheck.py` first stopped replaying a world at the first dispatch that differed from its own scheduler**, so for the planted bugs it reported "never dispatched" for jobs that the Java had in fact dispatched. It now stops comparing at the first difference but keeps running its own checks to the end; its counts then matched the lab's exactly (for example 32,452 out-of-order dispatches for `SMALLEST_FIRST`, 4,341 + 7,023 + 9,009 + 12,079 in the lab).

**What you'll be able to do after this:**
- Write DRR and self-clocked WFQ from memory, with a one-job-at-a-time `next()`.
- Explain why the deficit exists, why it's reset, and what bounds the unfairness.
- Answer "how do you share a worker pool fairly between customers?" with the right structure in the first five minutes.

---

## 1. Words you need today
> **In one line:** tenants submit jobs with a cost; a fair scheduler decides whose job runs next so that work, divided by weight, stays level between tenants that are waiting.
>
> **Picture:** a shared kitchen with one stove and several families. Each family has a queue of dishes; some dishes take 3 minutes, some 40. The stove timetable should give each family time in proportion to its size, not one dish each.

| Word | Meaning |
|---|---|
| **Tenant** | One customer (or team, or flow) with its own queue of jobs |
| **Cost** | How much work a job is: CPU seconds, bytes, tokens. Fairness is measured in cost, not in job count |
| **Weight** | A tenant's share: weight 4 should get 4 times the work of weight 1 while both are waiting |
| **Backlogged** | Has at least one job waiting. Fairness only promises anything between backlogged tenants |
| **Work conserving** | Never idle while some job waits (the opposite of a hard per-tenant cap) |
| **Quantum** | In DRR, the work credit a tenant of weight 1 gets per turn (here 20) |
| **Deficit** | In DRR, the tenant's unused credit carried to its next turn; reset to 0 when its queue empties |
| **Virtual finish tag** | In WFQ, the "time" at which the job would finish in an ideal weighted share; smallest tag runs first |
| **V (virtual time)** | In self-clocked WFQ, the tag of the job now running; new arrivals of an idle tenant start from V |
| **Lag** | How far apart two tenants' weighted service drifted over a stretch where both were waiting |

## 2. Requirements
> **In one line:** share one server by weight, in work, between tenants that have work, without idling, reordering or losing jobs.

**Functional:**
- `enqueue(job)` with a tenant and a cost; `next()` returns the job to run now, or nothing if no job waits.
- Each tenant has a weight; while two tenants are backlogged, their work per unit of weight stays within a fixed bound of each other, forever.
- Jobs of one tenant run in submission order.
- Every job runs exactly once; `next()` returns a job whenever any job waits.
- A tenant that was idle doesn't get credit for the time it was idle.

**Non-functional:**
- `next()` in O(1) (DRR) or O(log tenants) (WFQ), even with 100,000 tenants (section 10).
- Deterministic and testable: no wall clock and no threads in the core; ties broken by a sequence number.
- Single-threaded core; a real system puts a lock or a single dispatcher thread around it (section 11).

## 3. Entities and responsibilities
> **In one line:** one interface, two fair implementations, two unfair ones to compare, and a world that drives them.

| Class | Responsibility |
|---|---|
| `Job` | A record: id (increasing in submission order), tenant, cost |
| `Scheduler` | `enqueue(Job)`, `next()` |
| `Drr` | Per-tenant `ArrayDeque` queues, a deficit per tenant, a ring (`ArrayDeque<Integer>`) of backlogged tenants, a "topped up this turn" flag |
| `Wfq` | A `PriorityQueue` of tagged jobs ordered by (finish tag, sequence), the last tag per tenant, V |
| `RoundRobinPerJob`, `StrictPriority` | The two obvious designs, kept to show why they fail |
| `world(...)` | Generates arrivals, runs the server at 40 cost units per tick, and checks the four properties as it goes |

## 4. The flow
> **In one line:** DRR: top up the front tenant once per turn, run its jobs while they fit, then rotate. WFQ: tag on arrival, pop the smallest tag.

```text
DRR.enqueue(job)
  tenant not in the ring -> append it at the back
  append job to the tenant's queue
DRR.next()
  loop while the ring is not empty:
    t = front of ring
    if t's turn just started: deficit[t] += quantum * weight[t]
    head = first job of t
    if head.cost <= deficit[t]:
        remove it, deficit[t] -= cost
        if t's queue is now empty: deficit[t] = 0, remove t from the ring   (idle tenants keep no credit)
        return head                                                          (t's turn continues on the next call)
    else: t's turn ends: move t to the back, keep its deficit
  return nothing

WFQ.enqueue(job)
  start  = max(V, lastFinish[tenant])        (an idle tenant starts from "now", not from its old tag)
  finish = start + cost * L / weight          (L = 12, so the division is exact for weights 1-4)
  lastFinish[tenant] = finish; push (finish, seq++, job)
WFQ.next()
  pop the smallest (finish, seq); V = its finish; return its job
```

## 5. APIs
```java
interface Scheduler {
    void enqueue(Job j);
    Job next();                 // null when no job waits
}
record Job(long id, int tenant, int cost) {}
final class Drr implements Scheduler { Drr(int quantum, int[] weight); }
final class Wfq implements Scheduler { Wfq(int[] weight); }
```
- `next()` returns **one** job. DRR's textbook loop serves a whole turn at once; with a one-job API the "turn" must be remembered between calls (the `topped` flag). Forgetting that is a real bug (`TOPUP_EVERY_CALL`, section 7).
- Costs are known at enqueue. When they aren't (a query whose run time you learn afterwards), charge the actual cost when the job finishes: DRR subtracts it from the deficit (which may go negative), WFQ adds it to the tenant's next tag (section 11).

## 6. The key design decisions
> **In one line:** count work, not jobs; carry credit only while busy; tag with virtual time; and know the bound.

1. **Why not round robin by job?** With one job per tenant per turn, a tenant with 40-unit jobs gets 40 times the work of a tenant with 1-unit jobs. In section 2 of the output, C (40-unit jobs) took 78.3% instead of its 57.1%, and A and B (weights 1 and 2) got the same ~10.9%.
2. **Why not strict priority?** The highest class always goes first, so lower classes get nothing while it's busy: A and B got 0.0%. Priority is right for latency classes with a small, bounded top class; it's not a way to share.
3. **The deficit makes DRR fair in work with O(1) per job.** A job bigger than the credit waits for the next turn, keeping the credit; over k turns a tenant gets k × quantum × weight, give or take one job. The quantum should be at least the largest job's cost / weight, or a big job needs several turns (fine, just slower to start: in the traced example C7 waited 3 turns).
4. **Reset the deficit when the queue empties.** Otherwise a tenant that sends one small job per turn banks the unused credit and later spends it in a burst. That's the planted bug `DEFICIT_KEPT_WHEN_IDLE`: lag up to 272 cost units against 75.5 for the correct code.
5. **WFQ's V gives a returning tenant "now", not its old tags.** Without `max(V, lastFinish)`, a tenant idle for a long time comes back with tags far in the past and runs alone until it catches up (`WFQ_IGNORES_VIRTUAL_TIME`: lag up to 307).
6. **The bound.** For DRR, take any stretch in which tenants i and j both wait. They are both in the ring the whole time, so their turns alternate and the counts of turns (whole or cut by the stretch's ends) differ by at most one. A tenant's service over consecutive turns is (turns × quantum × weight) plus the deficit at the start minus the deficit at the end, and a deficit left by a backlogged tenant is always less than its next job's cost, so below Max. The worst case is i getting one more turn than j, j's two end turns being cut to nothing, and deficits of up to Max on each side: divided by the weights, that's at most **3Q + 2Max = 140** cost units with Q = 20 and Max = 40. Golestani's bound for self-clocked fair queuing is Max/w_i + Max/w_j (80 here); because I count a job as served when it is dispatched rather than as it runs, I allow twice that. The check uses 160 for both. The worst lag measured: 75.5 (DRR) and 59.5 (WFQ).
7. **DRR or WFQ?** DRR is O(1) per job with two deques and a counter; it's what Linux's `fq_codel` and many network switches use. WFQ is O(log n) with a heap but serves in a smoother order (lower lag: 53.0–59.5 against 61.5–75.5 here), which matters for latency. Both give the same long-run shares.

## 7. The full program
```java
import java.util.*;

// Day 105: a fair scheduler for a multi-tenant job queue. Deficit round robin (DRR) and self-clocked weighted fair queuing (SCFQ),
// checked on random worlds against definitions: each job once, FIFO per tenant, never idle while work waits, bounded unfairness.
public class FairLab {
    record Job(long id, int tenant, int cost) {}

    interface Scheduler { void enqueue(Job j); Job next(); }

    static String BUG = "";                          // the planted bug being tested, or "" for the correct code
    static boolean bug(String b) { return BUG.equals(b); }
    static final int L = 12;                         // lcm of the weights 1..4, so cost * L / weight is a whole number

    // ---------- Deficit round robin ----------
    static final class Drr implements Scheduler {
        final int quantum; final int[] weight; final ArrayDeque<Job>[] queue; final long[] deficit;
        final boolean[] topped, active, servedThisTurn; final ArrayDeque<Integer> ring = new ArrayDeque<>();
        StringBuilder trace;                         // the demo prints what happens inside
        @SuppressWarnings("unchecked")
        Drr(int quantum, int[] weight) {
            this.quantum = quantum; this.weight = weight.clone(); int n = weight.length;
            queue = new ArrayDeque[n]; for (int i = 0; i < n; i++) queue[i] = new ArrayDeque<>();
            deficit = new long[n]; topped = new boolean[n]; active = new boolean[n]; servedThisTurn = new boolean[n];
        }
        public void enqueue(Job j) {
            int t = j.tenant();
            if (!active[t]) { active[t] = true; ring.addLast(t); }     // a newly busy tenant joins at the back of the round
            queue[t].addLast(j);
        }
        public Job next() {
            while (!ring.isEmpty()) {
                int t = ring.peekFirst();
                if (!topped[t] || bug("TOPUP_EVERY_CALL")) {          // once per turn: add the tenant's quantum
                    deficit[t] += (long) quantum * (bug("QUANTUM_NOT_WEIGHTED") ? 1 : weight[t]); topped[t] = true;
                    if (trace != null) trace.append(String.format("  turn %c: deficit %d%n", 'A' + t, deficit[t]));
                }
                Job head = queue[t].peekFirst();
                if (bug("SMALLEST_FIRST")) for (Job j : queue[t]) if (j.cost() < head.cost()) head = j;
                if (head.cost() <= deficit[t] || (bug("OVERSIZE_FORGIVEN") && !servedThisTurn[t])) {
                    queue[t].remove(head); deficit[t] = Math.max(0, deficit[t] - head.cost()); servedThisTurn[t] = true;
                    if (trace != null) trace.append(String.format("    serve %c%d (cost %d), deficit left %d%n", 'A' + t, head.id(), head.cost(), deficit[t]));
                    if (queue[t].isEmpty()) {                         // idle tenants keep no credit
                        if (!bug("DEFICIT_KEPT_WHEN_IDLE")) deficit[t] = 0;
                        topped[t] = false; servedThisTurn[t] = false; active[t] = false; ring.pollFirst();
                        if (trace != null) trace.append(String.format("    %c is empty: leaves the round, deficit %d%n", 'A' + t, deficit[t]));
                    }
                    return head;
                }
                if (trace != null) trace.append(String.format("    head %c%d costs %d > deficit %d: turn ends, deficit kept%n", 'A' + t, head.id(), head.cost(), deficit[t]));
                topped[t] = false; servedThisTurn[t] = false; ring.pollFirst();
                if (bug("DROPPED_WHEN_BROKE")) active[t] = false; else ring.addLast(t);
            }
            return null;
        }
    }

    // ---------- Self-clocked weighted fair queuing ----------
    static final class Wfq implements Scheduler {
        record Tagged(long finish, long seq, Job job) {}
        final int[] weight; final long[] lastFinish; long virtualTime, globalLast, seq;
        final PriorityQueue<Tagged> pq = new PriorityQueue<>(Comparator.comparingLong(Tagged::finish).thenComparingLong(Tagged::seq));
        Wfq(int[] weight) { this.weight = weight.clone(); lastFinish = new long[weight.length]; }
        public void enqueue(Job j) {
            int t = j.tenant();
            long start = bug("WFQ_IGNORES_VIRTUAL_TIME") ? lastFinish[t] : bug("WFQ_GLOBAL_LAST_FINISH") ? Math.max(virtualTime, globalLast) : Math.max(virtualTime, lastFinish[t]);
            long finish = start + (long) j.cost() * (bug("WFQ_UNWEIGHTED") ? L : L / weight[t]);
            lastFinish[t] = finish; globalLast = finish; pq.add(new Tagged(finish, seq++, j));
        }
        public Job next() {
            Tagged e = pq.poll(); if (e == null) return null;
            virtualTime = e.finish();                // self-clocked: virtual time is the tag of the job now in service
            return e.job();
        }
    }

    // ---------- Simple schedulers for comparison ----------
    static final class RoundRobinPerJob implements Scheduler {   // one job per tenant per turn, whatever it costs
        final Drr d; RoundRobinPerJob(int n) { int[] w = new int[n]; Arrays.fill(w, 1); d = new Drr(1_000_000, w); }
        public void enqueue(Job j) { d.enqueue(j); }
        public Job next() { Job j = d.next(); if (j != null && !d.queue[j.tenant()].isEmpty()) { int t = d.ring.pollFirst(); d.topped[t] = false; d.deficit[t] = 0; d.ring.addLast(t); } return j; }
    }
    static final class StrictPriority implements Scheduler {      // the highest weight always first
        final int[] weight; final ArrayDeque<Job>[] q;
        @SuppressWarnings("unchecked") StrictPriority(int[] w) { weight = w; q = new ArrayDeque[w.length]; for (int i = 0; i < w.length; i++) q[i] = new ArrayDeque<>(); }
        public void enqueue(Job j) { q[j.tenant()].add(j); }
        public Job next() { int best = -1; for (int t = 0; t < q.length; t++) if (!q[t].isEmpty() && (best < 0 || weight[t] > weight[best])) best = t; return best < 0 ? null : q[best].poll(); }
    }

    // ---------- A world: tenants submit jobs, a server does CAP cost units per tick ----------
    static final int[] WEIGHT = {1, 1, 2, 2, 3, 4};
    static final int[][] COST = {{1, 3}, {10, 40}, {1, 40}, {1, 5}, {1, 20}, {20, 40}};
    static final double[] DEMAND = {0.05, 0.30, 0.20, 0.05, 0.15, 0.25};    // share of the offered load
    static final int CAP = 40, Q = 20, MAXCOST = 40, TICKS = 10_000;
    static StringBuilder dump;

    record Result(long jobs, long done, long costDone, long maxLagL, long boundL, String failures, long[] served) {}

    static Result world(long seed, double load, double burstProb, boolean wfq) {
        Random r = new Random(seed); int n = WEIGHT.length;
        Scheduler s = wfq ? new Wfq(WEIGHT) : new Drr(Q, WEIGHT);
        long nextId = 1, budget = 0; long[] served = new long[n], lastId = new long[n]; int[] queued = new int[n]; int totalQueued = 0;
        Set<Long> seen = new HashSet<>(); Map<Long, Job> waiting = new HashMap<>();
        long[][] lo = new long[n][n], hi = new long[n][n]; long maxLag = 0; long jobs = 0;
        List<String> fail = new ArrayList<>(); int dupes = 0, fifo = 0, idle = 0, unknown = 0;
        if (dump != null) dump.append(String.format("W %d %s%n", seed, wfq ? "wfq" : "drr"));
        for (int tick = 0; ; tick++) {
            boolean arrivals = tick < TICKS;
            if (!arrivals && totalQueued == 0) break;
            if (tick > TICKS + 20_000) break;                 // a scheduler that strands jobs never drains
            if (arrivals) for (int t = 0; t < n; t++) {
                double mean = (COST[t][0] + COST[t][1]) / 2.0, rate = DEMAND[t] * load * CAP / mean;
                int k = (int) rate + (r.nextDouble() < rate - (int) rate ? 1 : 0);
                if ((t == 0 || t == 3) && r.nextDouble() < burstProb) k += 60;      // bursty tenants
                for (int i = 0; i < k; i++) {
                    Job j = new Job(nextId++, t, COST[t][0] + r.nextInt(COST[t][1] - COST[t][0] + 1));
                    jobs++; if (queued[j.tenant()] == 0) for (int o = 0; o < n; o++) if (o != t && queued[o] > 0) {   // a pair becomes jointly backlogged
                        int a = Math.min(t, o), b = Math.max(t, o); long d = served[a] * (L / WEIGHT[a]) - served[b] * (L / WEIGHT[b]); lo[a][b] = hi[a][b] = d;
                    }
                    queued[t]++; totalQueued++; waiting.put(j.id(), j); s.enqueue(j);
                    if (dump != null) dump.append(String.format("E %d %d %d%n", j.id(), t, j.cost()));
                }
            }
            budget += CAP;
            while (budget > 0) {
                Job j = s.next();
                if (j == null) { if (totalQueued > 0) idle++; if (dump != null) dump.append("N\n"); budget = 0; break; }
                if (dump != null) dump.append(String.format("D %d%n", j.id()));
                if (!waiting.containsKey(j.id())) { if (seen.contains(j.id())) dupes++; else unknown++; continue; }
                waiting.remove(j.id()); seen.add(j.id()); int t = j.tenant();
                if (j.id() < lastId[t]) fifo++; lastId[t] = j.id();
                served[t] += j.cost(); budget -= j.cost();
                for (int o = 0; o < n; o++) if (o != t && queued[o] > 0) {            // the pair was jointly backlogged before this dispatch
                    int a = Math.min(t, o), b = Math.max(t, o); long d = served[a] * (L / WEIGHT[a]) - served[b] * (L / WEIGHT[b]);
                    lo[a][b] = Math.min(lo[a][b], d); hi[a][b] = Math.max(hi[a][b], d); maxLag = Math.max(maxLag, hi[a][b] - lo[a][b]);
                }
                queued[t]--; totalQueued--;
            }
        }
        long bound = 160L * L;                          // 160 cost units (x L): above DRR's 3Q + 2Max = 140 and twice SCFQ's Max/w_i + Max/w_j = 2 x 80
        if (dupes > 0) fail.add("dispatched twice " + dupes);
        if (unknown > 0) fail.add("unknown job " + unknown);
        if (fifo > 0) fail.add("out of order within a tenant " + fifo);
        if (idle > 0) fail.add("idle while jobs waited " + idle);
        if (!waiting.isEmpty()) fail.add("never dispatched " + waiting.size());
        if (maxLag > bound) fail.add(String.format("unfair: lag %.1f > %.1f", maxLag / (double) L, bound / (double) L));
        long costDone = Arrays.stream(served).sum();
        return new Result(jobs, seen.size(), costDone, maxLag, bound, String.join(", ", fail), served);
    }

    static final long[] SEEDS = {1051, 1052, 1053, 1054};
    static final double[] LOADS = {0.9, 1.0, 1.1, 1.3};
    static final String[] NAMES = {"steady", "full", "over", "flood"};

    static String runWorlds(boolean wfq, boolean print) {
        StringBuilder bad = new StringBuilder(); int failing = 0;
        for (int w = 0; w < 4; w++) {
            Result res = world(SEEDS[w], LOADS[w], 0.004, wfq);
            if (print) System.out.printf("  %s %-6s (load %.1f): %,d jobs, %,d dispatched (%,d cost units); worst lag %.2f (bound %.1f); %s%n",
                wfq ? "WFQ" : "DRR", NAMES[w], LOADS[w], res.jobs(), res.done(), res.costDone(), res.maxLagL() / (double) L, res.boundL() / (double) L,
                res.failures().isEmpty() ? "checks: all pass" : "FAIL [" + res.failures() + "]");
            if (!res.failures().isEmpty()) { failing++; bad.append(String.format(" %s: [%s]", NAMES[w], res.failures())); }
        }
        return failing + " of 4" + (bad.length() > 0 ? ":" + bad : "");
    }

    static String shares(String name, Scheduler s, int[] w, long seed) {
        Random r = new Random(seed); long id = 1; long[] got = new long[w.length]; long total = 0;
        for (int round = 0; round < 2_000; round++) {
            for (int t = 0; t < w.length; t++) while (countQueued(s, t) < 50) s.enqueue(new Job(id++, t, t == 2 ? 40 : 1 + r.nextInt(10)));
            for (int k = 0; k < 10; k++) { Job j = s.next(); got[j.tenant()] += j.cost(); total += j.cost(); }
        }
        StringJoiner sj = new StringJoiner(", ");
        for (int t = 0; t < w.length; t++) sj.add(String.format("%c (weight %d) %.1f%%", 'A' + t, w[t], 100.0 * got[t] / total));
        return String.format("  %-38s %s", name, sj);
    }
    static final Map<Scheduler, int[]> PENDING = new IdentityHashMap<>();
    static int countQueued(Scheduler s, int t) { return PENDING.computeIfAbsent(s, k -> new int[8])[t]; }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("dump")) {
            BUG = args.length > 1 ? args[1] : ""; dump = new StringBuilder();
            runWorlds(false, false); runWorlds(true, false); System.out.print(dump); return;
        }
        System.out.println("== 1. DRR step by step: quantum 4; A weight 1, B weight 2, C weight 1 ==");
        Drr d = new Drr(4, new int[]{1, 2, 1}); d.trace = new StringBuilder();
        int[][] script = {{0, 3}, {0, 3}, {0, 3}, {1, 5}, {1, 1}, {1, 6}, {2, 9}};
        long id = 1; for (int[] x : script) d.enqueue(new Job(id++, x[0], x[1]));
        StringJoiner order = new StringJoiner(" ");
        for (Job j; (j = d.next()) != null; ) order.add(String.format("%c%d", 'A' + j.tenant(), j.id()));
        System.out.print(d.trace); System.out.println("  dispatch order: " + order);

        System.out.println("\n== 2. Long-run shares: 3 tenants always backlogged, weights 1, 2, 4; C's jobs cost 40, the others 1-10 ==");
        int[] w3 = {1, 2, 4};
        Scheduler[] ss = {new Drr(Q, w3), new Wfq(w3), new RoundRobinPerJob(3), new StrictPriority(w3)};
        String[] sn = {"deficit round robin (quantum 20 x weight)", "self-clocked WFQ", "round robin, one job per turn", "strict priority by weight"};
        for (int i = 0; i < ss.length; i++) {
            Scheduler inner = ss[i]; int[] cnt = new int[8];
            Scheduler counted = new Scheduler() {
                public void enqueue(Job j) { cnt[j.tenant()]++; inner.enqueue(j); }
                public Job next() { Job j = inner.next(); if (j != null) cnt[j.tenant()]--; return j; }
            };
            PENDING.put(counted, cnt); System.out.println(shares(sn[i], counted, w3, 7));
        }
        System.out.println("  (fair shares by weight: A 14.3%, B 28.6%, C 57.1%)");

        System.out.println("\n== 3. Random worlds: 6 tenants, weights 1, 1, 2, 2, 3, 4; 40 cost units per tick for 10,000 ticks, then drained ==");
        String a = runWorlds(false, true), b = runWorlds(true, true);
        System.out.println("  lag = the largest change in (served_i / w_i - served_j / w_j) over any stretch where both i and j had jobs waiting, in cost units");

        System.out.println("\n== 4. Planted bugs (each must fail at least one world) ==");
        String[] drrBugs = {"QUANTUM_NOT_WEIGHTED", "DEFICIT_KEPT_WHEN_IDLE", "OVERSIZE_FORGIVEN", "DROPPED_WHEN_BROKE", "SMALLEST_FIRST", "TOPUP_EVERY_CALL"};
        String[] wfqBugs = {"WFQ_IGNORES_VIRTUAL_TIME", "WFQ_UNWEIGHTED", "WFQ_GLOBAL_LAST_FINISH"};
        int caught = 0, total = 0;
        for (String[] group : new String[][]{drrBugs, wfqBugs}) for (String bg : group) {
            BUG = bg; String res = runWorlds(group == wfqBugs, false); BUG = ""; total++;
            boolean c = !res.startsWith("0 of 4"); if (c) caught++;
            System.out.printf("  %-26s worlds failing %s%s%n", bg, res, c ? "" : "  NOT CAUGHT");
        }
        System.out.printf("  %d/%d planted bugs caught%n", caught, total);
    }
}
```

Real output (JDK 21):

```text
== 1. DRR step by step: quantum 4; A weight 1, B weight 2, C weight 1 ==
  turn A: deficit 4
    serve A1 (cost 3), deficit left 1
    head A2 costs 3 > deficit 1: turn ends, deficit kept
  turn B: deficit 8
    serve B4 (cost 5), deficit left 3
    serve B5 (cost 1), deficit left 2
    head B6 costs 6 > deficit 2: turn ends, deficit kept
  turn C: deficit 4
    head C7 costs 9 > deficit 4: turn ends, deficit kept
  turn A: deficit 5
    serve A2 (cost 3), deficit left 2
    head A3 costs 3 > deficit 2: turn ends, deficit kept
  turn B: deficit 10
    serve B6 (cost 6), deficit left 4
    B is empty: leaves the round, deficit 0
  turn C: deficit 8
    head C7 costs 9 > deficit 8: turn ends, deficit kept
  turn A: deficit 6
    serve A3 (cost 3), deficit left 3
    A is empty: leaves the round, deficit 0
  turn C: deficit 12
    serve C7 (cost 9), deficit left 3
    C is empty: leaves the round, deficit 0
  dispatch order: A1 B4 B5 A2 B6 A3 C7

== 2. Long-run shares: 3 tenants always backlogged, weights 1, 2, 4; C's jobs cost 40, the others 1-10 ==
  deficit round robin (quantum 20 x weight) A (weight 1) 14.3%, B (weight 2) 28.6%, C (weight 4) 57.1%
  self-clocked WFQ                       A (weight 1) 14.3%, B (weight 2) 28.6%, C (weight 4) 57.1%
  round robin, one job per turn          A (weight 1) 10.9%, B (weight 2) 10.8%, C (weight 4) 78.3%
  strict priority by weight              A (weight 1) 0.0%, B (weight 2) 0.0%, C (weight 4) 100.0%
  (fair shares by weight: A 14.3%, B 28.6%, C 57.1%)

== 3. Random worlds: 6 tenants, weights 1, 1, 2, 2, 3, 4; 40 cost units per tick for 10,000 ticks, then drained ==
  DRR steady (load 0.9): 36,808 jobs, 36,808 dispatched (372,480 cost units); worst lag 61.50 (bound 160.0); checks: all pass
  DRR full   (load 1.0): 39,154 jobs, 39,154 dispatched (407,806 cost units); worst lag 72.00 (bound 160.0); checks: all pass
  DRR over   (load 1.1): 42,706 jobs, 42,706 dispatched (456,321 cost units); worst lag 71.50 (bound 160.0); checks: all pass
  DRR flood  (load 1.3): 49,599 jobs, 49,599 dispatched (530,465 cost units); worst lag 75.50 (bound 160.0); checks: all pass
  WFQ steady (load 0.9): 36,808 jobs, 36,808 dispatched (372,480 cost units); worst lag 53.00 (bound 160.0); checks: all pass
  WFQ full   (load 1.0): 39,154 jobs, 39,154 dispatched (407,806 cost units); worst lag 55.00 (bound 160.0); checks: all pass
  WFQ over   (load 1.1): 42,706 jobs, 42,706 dispatched (456,321 cost units); worst lag 59.00 (bound 160.0); checks: all pass
  WFQ flood  (load 1.3): 49,599 jobs, 49,599 dispatched (530,465 cost units); worst lag 59.50 (bound 160.0); checks: all pass
  lag = the largest change in (served_i / w_i - served_j / w_j) over any stretch where both i and j had jobs waiting, in cost units

== 4. Planted bugs (each must fail at least one world) ==
  QUANTUM_NOT_WEIGHTED       worlds failing 4 of 4: steady: [unfair: lag 1309.8 > 160.0] full: [unfair: lag 13060.8 > 160.0] over: [unfair: lag 84269.0 > 160.0] flood: [unfair: lag 97690.5 > 160.0]
  DEFICIT_KEPT_WHEN_IDLE     worlds failing 4 of 4: steady: [unfair: lag 254.0 > 160.0] full: [unfair: lag 200.5 > 160.0] over: [unfair: lag 175.0 > 160.0] flood: [unfair: lag 272.0 > 160.0]
  OVERSIZE_FORGIVEN          worlds failing 3 of 4: full: [unfair: lag 276.0 > 160.0] over: [unfair: lag 1345.5 > 160.0] flood: [unfair: lag 13387.0 > 160.0]
  DROPPED_WHEN_BROKE         worlds failing 4 of 4: steady: [idle while jobs waited 23531, never dispatched 1548, unfair: lag 392.5 > 160.0] full: [idle while jobs waited 22355, never dispatched 1978, unfair: lag 329.5 > 160.0] over: [idle while jobs waited 21061, never dispatched 2892, unfair: lag 2291.5 > 160.0] flood: [idle while jobs waited 20169, never dispatched 5487, unfair: lag 16307.5 > 160.0]
  SMALLEST_FIRST             worlds failing 4 of 4: steady: [out of order within a tenant 4341] full: [out of order within a tenant 7023] over: [out of order within a tenant 9009] flood: [out of order within a tenant 12079]
  TOPUP_EVERY_CALL           worlds failing 4 of 4: steady: [unfair: lag 426.0 > 160.0] full: [unfair: lag 714.0 > 160.0] over: [unfair: lag 766.0 > 160.0] flood: [unfair: lag 514.5 > 160.0]
  WFQ_IGNORES_VIRTUAL_TIME   worlds failing 4 of 4: steady: [unfair: lag 283.0 > 160.0] full: [unfair: lag 307.0 > 160.0] over: [unfair: lag 287.5 > 160.0] flood: [unfair: lag 268.0 > 160.0]
  WFQ_UNWEIGHTED             worlds failing 4 of 4: steady: [unfair: lag 1259.8 > 160.0] full: [unfair: lag 13044.0 > 160.0] over: [unfair: lag 84290.0 > 160.0] flood: [unfair: lag 97699.5 > 160.0]
  WFQ_GLOBAL_LAST_FINISH     worlds failing 4 of 4: steady: [unfair: lag 3222.0 > 160.0] full: [unfair: lag 94582.0 > 160.0] over: [unfair: lag 118576.0 > 160.0] flood: [unfair: lag 138648.5 > 160.0]
  9/9 planted bugs caught
```

**The Python re-check** (`xcheck.py`): it runs `java FairLab dump [BUG]`, which prints every enqueue (`E id tenant cost`), dispatch (`D id`) and empty answer (`N`) of all 8 world runs, then replays them with its own schedulers and checks:

```python
# Independent re-check of FairLab: replays `java FairLab dump [BUG]` with its own DRR and SCFQ written from the rules,
# and its own checks (each job once, FIFO per tenant, no idling while jobs wait, lag over joint backlog <= 160 cost units).
import subprocess, sys
from collections import deque
import heapq
W = [1, 1, 2, 2, 3, 4]; Q = 20; L = 12; BOUND = 160 * L

class DRR:
    def __init__(s): s.q = [deque() for _ in W]; s.d = [0] * len(W); s.ring = deque(); s.fresh = True
    def add(s, j):
        if not s.q[j[1]]: s.ring.append(j[1]) if j[1] not in s.ring else None
        s.q[j[1]].append(j)
    def next(s):
        while s.ring:
            t = s.ring[0]
            if s.fresh: s.d[t] += Q * W[t]; s.fresh = False          # the front tenant's turn starts: one quantum
            j = s.q[t][0]
            if j[2] <= s.d[t]:
                s.q[t].popleft(); s.d[t] -= j[2]
                if not s.q[t]: s.d[t] = 0; s.ring.popleft(); s.fresh = True
                return j
            s.ring.rotate(-1); s.fresh = True
        return None

class SCFQ:
    def __init__(s): s.h = []; s.v = 0; s.last = [0] * len(W); s.n = 0
    def add(s, j):
        f = max(s.v, s.last[j[1]]) + j[2] * L // W[j[1]]; s.last[j[1]] = f; heapq.heappush(s.h, (f, s.n, j)); s.n += 1
    def next(s):
        if not s.h: return None
        f, _, j = heapq.heappop(s.h); s.v = f; return j

def check_world(kind, ev):
    sch = DRR() if kind == 'drr' else SCFQ(); jobs = {}; waiting = [0] * len(W); served = [0] * len(W); last = [0] * len(W)
    done = set(); runs = {}; worst = 0; v = {}; disp = 0
    def note(k, msg): v[k] = v.get(k, 0) + 1
    for e in ev:
        if e[0] == 'E':
            j = (int(e[1]), int(e[2]), int(e[3])); jobs[j[0]] = j; waiting[j[1]] += 1
            if sch is not None: sch.add(j)
        elif e[0] == 'N':
            if sum(waiting): note('idle while jobs waited', 0)
            if sch is not None and sch.next() is not None: note('differs from the rules', 0); sch = None
        else:
            i = int(e[1]); disp += 1
            if sch is not None:                                           # compare with my own scheduler until the first difference
                mine = sch.next()
                if mine is None or mine[0] != i: note('differs from the rules', 0); sch = None
            if i in done or i not in jobs: note('dispatched twice or unknown', 0); continue
            t = jobs[i][1]; done.add(i)
            if i < last[t]: note('out of order within a tenant', 0)
            last[t] = i
            before = [w > 0 for w in waiting]
            served[t] += jobs[i][2]; waiting[t] -= 1
            for o in range(len(W)):
                if o == t or not before[o]: continue
                a, b = min(t, o), max(t, o)
                d_after = served[a] * (L // W[a]) - served[b] * (L // W[b])
                d_before = d_after + (jobs[i][2] * (L // W[t]) * (1 if t == b else -1))
                lo, hi = runs.get((a, b), (d_before, d_before)); lo, hi = min(lo, d_after), max(hi, d_after); runs[(a, b)] = (lo, hi); worst = max(worst, hi - lo)
            for o in range(len(W)):                                       # a pair's stretch ends when either side runs dry
                if waiting[o] == 0: [runs.pop(k) for k in list(runs) if o in k]
    missing = len(jobs) - len(done)
    if missing: v['never dispatched'] = missing
    if worst > BOUND: v['unfair'] = 1
    return disp, worst, v

def run(bug):
    out = subprocess.run(['java', '-cp', sys.argv[1], 'FairLab', 'dump'] + ([bug] if bug else []), capture_output=True, text=True, check=True).stdout.split('\n')
    worlds, cur = [], None
    for line in out:
        if not line: continue
        p = line.split()
        if p[0] == 'W': cur = (p[2], []); worlds.append(cur)
        else: cur[1].append(p)
    total = 0; agg = {}; worst = 0
    for kind, ev in worlds:
        d, w, v = check_world(kind, ev); total += d; worst = max(worst, w)
        for k, n in v.items(): agg[k] = agg.get(k, 0) + n
    viol = '; '.join(f'{k} {n}' for k, n in sorted(agg.items())) or 'no violations'
    print(f'{bug or "correct":26s} {len(worlds)} worlds, {total:,} dispatches replayed, worst lag {worst / L:.1f}: {viol}')

print('Python', sys.version.split()[0])
for b in ['', 'QUANTUM_NOT_WEIGHTED', 'DEFICIT_KEPT_WHEN_IDLE', 'OVERSIZE_FORGIVEN', 'DROPPED_WHEN_BROKE', 'SMALLEST_FIRST', 'TOPUP_EVERY_CALL', 'WFQ_IGNORES_VIRTUAL_TIME', 'WFQ_UNWEIGHTED', 'WFQ_GLOBAL_LAST_FINISH']: run(b)
```

```text
Python 3.13.5
correct                    8 worlds, 336,534 dispatches replayed, worst lag 75.5: no violations
QUANTUM_NOT_WEIGHTED       8 worlds, 336,534 dispatches replayed, worst lag 97690.5: differs from the rules 4; unfair 4
DEFICIT_KEPT_WHEN_IDLE     8 worlds, 336,534 dispatches replayed, worst lag 272.0: differs from the rules 4; unfair 4
OVERSIZE_FORGIVEN          8 worlds, 336,534 dispatches replayed, worst lag 13387.0: differs from the rules 4; unfair 3
DROPPED_WHEN_BROKE         8 worlds, 324,629 dispatches replayed, worst lag 16307.5: differs from the rules 4; idle while jobs waited 87116; never dispatched 11905; unfair 4
SMALLEST_FIRST             8 worlds, 336,534 dispatches replayed, worst lag 63.5: differs from the rules 4; out of order within a tenant 32452
TOPUP_EVERY_CALL           8 worlds, 336,534 dispatches replayed, worst lag 766.0: differs from the rules 4; unfair 4
WFQ_IGNORES_VIRTUAL_TIME   8 worlds, 336,534 dispatches replayed, worst lag 307.0: differs from the rules 4; unfair 4
WFQ_UNWEIGHTED             8 worlds, 336,534 dispatches replayed, worst lag 97699.5: differs from the rules 4; unfair 4
WFQ_GLOBAL_LAST_FINISH     8 worlds, 336,534 dispatches replayed, worst lag 138648.5: differs from the rules 4; unfair 4
```

- The correct code: 336,534 dispatches, every one equal to what the Python schedulers chose, no violations, worst lag 75.5 (the same as the lab's).
- Every planted bug differs from the rules in all 4 of its scheduler's worlds, and the Python's own checks reproduce the lab's findings: the same worst lags (97,690.5, 272.0, 13,387.0, …), 32,452 reorderings for `SMALLEST_FIRST`, and 11,905 jobs never dispatched for `DROPPED_WHEN_BROKE`.
- `OVERSIZE_FORGIVEN` is unfair in 3 worlds, not 4: at load 0.9 its extra job per turn didn't add up to 160 cost units in any stretch (my reading: the big-job tenants' queues empty too often at that load for the surplus to build up). The other checks can't see it, because it breaks only fairness.

## 8. How the built-in pieces work inside
> **In one line:** two `ArrayDeque`s and a `PriorityQueue` do all the work; records keep the data honest.

- **`ArrayDeque`** is a circular array with head and tail indexes: `addLast`, `pollFirst` and `peekFirst` are O(1) and allocation-free until it grows (doubling). It's the ring of tenants and each tenant's queue. `remove(Object)` is O(n): only the planted bug `SMALLEST_FIRST` uses it.
- **`PriorityQueue`** is a binary heap in an array: `add` and `poll` are O(log n) sift-up and sift-down; `peek` is O(1). Its iteration order is **not** sorted. Ties must be broken explicitly, here by a sequence number (`thenComparingLong(Tagged::seq)`), or two equal tags could come out in either order, and the Python replay couldn't match.
- **`Comparator.comparingLong(...).thenComparingLong(...)`** builds the comparator without boxing.
- **Records** (`Job`, `Tagged`, `Result`) give `equals`, `hashCode` and `toString` for free; `Job` equality by value is why `remove(head)` removes the right job (ids are unique).
- **`Random(seed)`** makes each world repeatable; the same seed gives the same arrivals to DRR and WFQ, which is why their job counts in section 3 of the output match exactly.

## 9. Dry run: the demo
> **In one line:** quantum 4; A (weight 1) has 3 jobs of 3, B (weight 2) has jobs of 5, 1 and 6, C (weight 1) has one job of 9.

1. **Turn A:** deficit 0 + 4 = 4. A1 (3) fits, 1 left; A2 (3) doesn't: the turn ends and A keeps 1.
2. **Turn B:** 0 + 8 = 8. B4 (5) fits, 3 left; B5 (1) fits, 2 left; B6 (6) doesn't: B keeps 2.
3. **Turn C:** 4. C7 costs 9: nothing runs, C keeps 4.
4. **Turn A:** 1 + 4 = 5. A2 runs, 2 left; A3 doesn't fit.
5. **Turn B:** 2 + 8 = 10. B6 runs; B's queue is empty, so B leaves the round **and its 4 left over is dropped**.
6. **Turn C:** 4 + 4 = 8. Still short of 9.
7. **Turn A:** 2 + 4 = 6. A3 runs; A is empty, leaves.
8. **Turn C:** 8 + 4 = 12. C7 runs at last.

Order: A1 B4 B5 A2 B6 A3 C7. Work done: A 9, B 12, C 9. B, with weight 2, got its 12 in two turns; C's big job needed three turns of credit, which is the price of a job bigger than its quantum.

**The long-run shares** (section 2 of the output): with all three always backlogged, both fair schedulers give exactly the weight shares (14.3 / 28.6 / 57.1%); round robin by job hands C 78.3% because its jobs are big; strict priority gives C everything.

**The random worlds** (section 3): all 8 runs pass. DRR's worst lag is 61.5–75.5 cost units, WFQ's 53.0–59.5, both well under 160, and no stretch ever drifted further whatever the load.

## 10. Sizes and speed, measured
```java
import java.util.*;

// Day 105, timed: the cost of one dispatch with every tenant backlogged, for 10, 1,000 and 100,000 tenants.
// Each dispatch is followed by one enqueue for the same tenant, so the queues never drain. Best of 5; times vary run to run.
public class FairTimed {
    static long sink;
    interface S { void enqueue(FairLab.Job j); FairLab.Job next(); }
    static final class Scan implements S {                         // SCFQ tags, but the next tenant found by scanning every queue head
        final long[] last; final ArrayDeque<long[]>[] q; long v; final int[] w;
        @SuppressWarnings("unchecked") Scan(int[] w) { this.w = w; last = new long[w.length]; q = new ArrayDeque[w.length]; for (int i = 0; i < w.length; i++) q[i] = new ArrayDeque<>(); }
        public void enqueue(FairLab.Job j) { int t = j.tenant(); long f = Math.max(v, last[t]) + (long) j.cost() * 12 / w[t]; last[t] = f; q[t].add(new long[]{f, j.id(), j.cost()}); }
        public FairLab.Job next() {
            int best = -1; long bf = Long.MAX_VALUE;
            for (int t = 0; t < q.length; t++) { long[] h = q[t].peekFirst(); if (h != null && h[0] < bf) { bf = h[0]; best = t; } }
            long[] h = q[best].pollFirst(); v = h[0]; return new FairLab.Job(h[1], best, (int) h[2]);
        }
    }
    static double time(String kind, int n, int dispatches) {
        double best = Double.MAX_VALUE;
        for (int rep = 0; rep < 5; rep++) {
            int[] w = new int[n]; Random r = new Random(5); for (int i = 0; i < n; i++) w[i] = 1 + r.nextInt(4);
            FairLab.Scheduler drr = null, wfq = null; S scan = null;
            if (kind.equals("drr")) drr = new FairLab.Drr(20, w); else if (kind.equals("wfq")) wfq = new FairLab.Wfq(w); else scan = new Scan(w);
            long id = 1; int[] costs = new int[1024]; for (int i = 0; i < costs.length; i++) costs[i] = 1 + r.nextInt(40);
            for (int t = 0; t < n; t++) for (int k = 0; k < 2; k++) { FairLab.Job j = new FairLab.Job(id++, t, costs[(int) (id & 1023)]); if (drr != null) drr.enqueue(j); else if (wfq != null) wfq.enqueue(j); else scan.enqueue(j); }
            long t0 = System.nanoTime();
            for (int k = 0; k < dispatches; k++) {
                FairLab.Job j = drr != null ? drr.next() : wfq != null ? wfq.next() : scan.next(); sink += j.cost();
                FairLab.Job nj = new FairLab.Job(id++, j.tenant(), costs[(int) (id & 1023)]);
                if (drr != null) drr.enqueue(nj); else if (wfq != null) wfq.enqueue(nj); else scan.enqueue(nj);
            }
            best = Math.min(best, (System.nanoTime() - t0) / (double) dispatches);
        }
        return best;
    }
    public static void main(String[] a) {
        System.out.println("== ns per dispatch (plus one enqueue), every tenant backlogged, best of 5 ==");
        for (int n : new int[]{10, 1_000, 100_000}) {
            double d = time("drr", n, 2_000_000), w = time("wfq", n, 2_000_000), s = time("scan", n, n >= 100_000 ? 2_000 : n >= 1_000 ? 100_000 : 2_000_000);
            System.out.printf("  %,7d tenants: DRR %.1f ns; WFQ with a PriorityQueue %.1f ns; WFQ scanning every tenant %.1f ns%n", n, d, w, s);
        }
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
== ns per dispatch (plus one enqueue), every tenant backlogged, best of 5 ==
       10 tenants: DRR 34.4 ns; WFQ with a PriorityQueue 65.1 ns; WFQ scanning every tenant 34.9 ns
    1,000 tenants: DRR 34.7 ns; WFQ with a PriorityQueue 175.0 ns; WFQ scanning every tenant 2131.9 ns
  100,000 tenants: DRR 37.9 ns; WFQ with a PriorityQueue 588.0 ns; WFQ scanning every tenant 744499.0 ns
(sink true)
```

Over 7 runs (6 before the build, plus the pasted one):
- **DRR** costs 31.3–36.0 ns per dispatch with 10 tenants, 32.7–35.9 with 1,000 and 34.5–37.9 with 100,000: flat, as O(1) should be.
- **WFQ with a `PriorityQueue`**: 64.7–70.4, 173–195 and 554–625 ns: it grows with log n and with cache misses once the heap no longer fits in cache.
- **WFQ by scanning every tenant's head**: 30.6–34.9 ns with 10 tenants (faster than the heap: with 10 tenants a scan is cheap and has no heap to maintain), 2,072–2,132 with 1,000, and 710,219–751,113 ns with 100,000. Never scan.
- Memory: DRR keeps 3 small numbers per tenant plus the jobs; WFQ keeps one heap entry per waiting job.

## 11. Extensibility: likely follow-ups
1. **Unknown costs:** charge after the job finishes. DRR: subtract the actual cost and allow a negative deficit (the tenant skips turns until it's paid back). WFQ: add the actual cost to the tenant's next tag.
2. **Hierarchy:** fair between organisations, then between teams inside each: a DRR whose "tenants" are themselves DRR schedulers (YARN's Fair Scheduler organises its queues as such a hierarchy, as I know it).
3. **Caps and guarantees:** a minimum share (reserve) and a maximum (limit) per tenant: a limit makes the scheduler non-work-conserving on purpose; implement it as a token bucket that removes a tenant from the ring while it's over its limit (LLD Day 11).
4. **Concurrency:** many producers, many workers. One lock around `enqueue`/`next` is fine up to millions of operations a second (section 10: tens of ns); beyond that, shard tenants across dispatchers.
5. **Per-tenant queue limits:** bound each queue and reject (429) or shed the oldest when it's full, so one tenant can't use all the memory.
6. **Latency classes:** strict priority for a small interactive class, fair queuing inside the batch class.
7. **Weights that change:** DRR takes a new weight at the tenant's next turn; WFQ applies it to new tags only.

## 12. Common mistakes
1. **Fair by job count.** Big-job tenants win (78.3% in the demo).
2. **Strict priority as "fairness".** Starvation (0.0%).
3. **Keeping the deficit across idle periods** (`DEFICIT_KEPT_WHEN_IDLE`): banked credit becomes a burst.
4. **Topping up on every `next()` call** (`TOPUP_EVERY_CALL`): with a one-job API the front tenant never yields while its jobs fit.
5. **Letting an oversized job through and forgiving the debt** (`OVERSIZE_FORGIVEN`): "at least one job per turn" turns DRR back into round robin by job.
6. **Dropping a tenant from the ring when its head job doesn't fit** (`DROPPED_WHEN_BROKE`): its jobs are stranded until it submits again; the lab counted 11,905 never dispatched.
7. **Choosing the smallest job of a tenant** (`SMALLEST_FIRST`): breaks the tenant's order; fair, but wrong.
8. **Unweighted quantum or tags** (`QUANTUM_NOT_WEIGHTED`, `WFQ_UNWEIGHTED`): weights ignored, lag grows without limit (97,690 cost units).
9. **WFQ without `max(V, last)`** or with one global last tag (`WFQ_GLOBAL_LAST_FINISH`, which makes it first-come-first-served).
10. **Ties without a sequence number** in the heap: nondeterministic order, untestable.

## 13. Every-corner checklist
- [ ] A job bigger than quantum × weight (waits for several turns, keeps its deficit).
- [ ] A tenant whose queue empties mid-turn (leaves, deficit 0).
- [ ] A tenant that comes back after being idle (back of the ring; WFQ tags from V).
- [ ] A burst of many jobs from one tenant (others keep their share).
- [ ] A single tenant (gets everything; work conserving).
- [ ] `next()` with nothing waiting (null) and with jobs waiting (never null).
- [ ] Equal tags in WFQ (order by sequence).
- [ ] Weights 1 and 4 together (L = 12 keeps cost × L / weight exact).
- [ ] Every job exactly once, FIFO within each tenant.
- [ ] Lag between any two backlogged tenants bounded.

## 14. Interview questions with answers
1. **Why measure fairness in work rather than jobs?** Jobs differ in size; equal job counts give big-job tenants most of the server. Fairness is about the resource consumed.
2. **What is the deficit in DRR?** Unused credit from earlier turns: a tenant whose next job didn't fit keeps its credit, so over time it gets exactly quantum × weight per turn, give or take one job.
3. **Why reset it when the queue empties?** A tenant shouldn't bank credit while it has nothing to send; otherwise it bursts later at others' expense.
4. **How do you choose the quantum?** At least the largest job cost (per unit of weight), so every backlogged tenant runs at least one job per turn; much larger makes turns long and lumpy.
5. **What does V do in self-clocked fair queuing?** It's the tag of the job in service; a tenant that was idle starts its new tags from V, so it's treated as arriving now.
6. **DRR or WFQ?** DRR: O(1), simple, slightly lumpier. WFQ: O(log n), smoother (lower lag), better for latency. Both give weighted shares in the long run.
7. **What does "work conserving" mean and when don't you want it?** Never idle while work waits. You give it up deliberately when you enforce per-tenant caps (paid tiers, cost limits).
8. **How do you handle unknown job costs?** Charge after completion: negative deficits in DRR, later tags in WFQ.
9. **How do you test a fair scheduler?** Random worlds with weights, sizes and bursts, checking definitions: exactly once, FIFO per tenant, no idling, and the lag between any two backlogged tenants within a bound.

## 15. Scenario-based questions
1. **"One customer's nightly batch makes everyone's CI jobs wait an hour."** The queue is first-come-first-served. Put a fair scheduler per tenant in front of the workers (DRR with weights by plan).
2. **"After moving to round robin, a team with huge integration tests still dominates."** Round robin by job. Charge by cost (runner minutes): DRR with a deficit.
3. **"A tenant that's quiet all day gets a big burst through at once in the evening and slows everyone."** The deficit (or WFQ tag) isn't reset on idle. Reset it when the tenant's queue empties.
4. **"Some jobs sit in the queue forever although workers are idle."** A tenant was removed from the ring with jobs still queued (or never re-added). Re-add a tenant whenever its queue becomes non-empty, and test "never idle while jobs wait".
5. **"Gold customers should get 4×, but they get the same as everyone."** The quantum (or tag increment) ignores the weight.
6. **"Our scheduler takes milliseconds per decision with 50,000 tenants."** It scans every tenant. Use DRR (O(1)) or a heap (O(log n)).

## 16. Quick revision
- Fair = work per weight, between backlogged tenants.
- DRR: ring of busy tenants; once per turn deficit += Q × w; run head while cost ≤ deficit; empty → leave and deficit = 0; else rotate.
- One-job `next()`: remember the turn (a `topped` flag).
- SCFQ: finish = max(V, last[t]) + cost × L / w; pop the smallest (finish, seq); V = popped finish.
- Bound: DRR 3Q + 2Max; SCFQ Max/w_i + Max/w_j (plus one job when counting at dispatch).
- DRR O(1); heap WFQ O(log n); scanning O(n): 710,219–751,113 ns per decision at 100,000 tenants.
- Test: exactly once, FIFO per tenant, never idle while work waits, bounded lag.
