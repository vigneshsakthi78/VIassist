# System Design Day 36: Design an Online Code Judge Like LeetCode or Codeforces (requirements, estimates for 3 million submissions a day and a 30,000-player contest, the submission pipeline, sandboxing untrusted code, a 2-hour contest simulated second by second where a pool sized for the average leaves the end rush waiting up to about 13 minutes while autoscaling with a 3-minute delay still waits 81 s at p99 and booking capacity ahead brings that to 0 s for 754 worker-hours instead of 1,203, one user flooding the queue (FIFO: normal users wait a median 353 s; round robin: 0 s), test plans where stopping at the first failure saves more than half the CPU and splitting tests over 4 machines cuts the time to a verdict from 6.78 s to 2.00 s, verdicts and leaderboards, caching, failures and cheating)

**Goal:**
- Design a service that runs strangers' code safely and fairly: accept a submission, compile and run it against hidden tests inside a sandbox, and return a verdict (Accepted, Wrong Answer, Time Limit Exceeded, …) within seconds, everyday and during contests.
- Be able to explain the hard parts: **isolation** (the code is hostile until proven otherwise), **capacity for spikes** (contests start and end on the clock), **fairness** (one user or script must not starve everyone), **repeatable timing** (the same code must get the same verdict), and **the contest leaderboard**.
- Ready for: "Design LeetCode", "Design an online judge / coding contest platform", "How do you run untrusted code safely?", "How do you handle 30,000 people submitting in the last 15 minutes?", "How do you make time limits fair?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, no libraries, and printed the same output on 3 runs each (same md5). Three are **simulations with fixed seeds** and made-up traffic (arrival rates, judging times, how wrong answers fail), so their numbers are exact and repeatable for those assumptions but describe a toy, not LeetCode's real traffic. Use them for directions and ratios, not for sizes.
- The estimates program only multiplies stated assumptions; change them and rerun.
- Sandboxing (containers, namespaces, cgroups, seccomp, gVisor, Firecracker) and what real judges do are described **as I know them, not run here**; nothing in this lesson executed untrusted code.
- Two fixes made while building it: the first contest simulation counted a worker's second twice when it finished a job and stayed idle (worker-hours came out about 1.6x too high; corrected and rechecked against 600 workers × 2 hours ≈ 1,200); and the first test-plan program compared only accept/reject, which every plan got right by construction, so it now also checks whether the user sees the same "failed on test N".
- Builds on [Day 6](day-06-message-queues-event-driven.md) (queues), [Day 7](day-07-rate-limiting.md) (rate limiting), [Day 19](day-19-distributed-job-scheduler.md) (job scheduling), [Day 22](day-22-leaderboard-and-trending-top-k.md) (leaderboards) and [Day 15](day-15-file-storage.md) (storing blobs).

---

## 1. The problem
> **In one line:** take a stranger's program, run it against secret tests on your machines without letting it harm anything, and tell them within seconds whether it is right and fast enough.
>
> **Picture:** an exam hall where each student hands in a machine instead of an answer sheet; the examiner switches each machine on inside a locked glass box, feeds it the secret questions, and times it with a stopwatch.

- **Every submission is untrusted code:** it may loop forever, eat memory, fork thousands of processes, read files, or call the network.
- **Load is spiky and scheduled:** a contest starts and ends at known times, and everyone submits in the same minutes.
- **Verdicts must be repeatable:** the same code must not pass on Monday and fail on Tuesday because the machine was busy.

## 2. Key definitions
> **In one line:** the vocabulary of judges.
>
> **Picture:** the exam rules pinned outside the hall.

| Term | Meaning |
|---|---|
| Submission | one attempt: user, problem, language, source code |
| Test case | an input file and its expected output (or a checker); hidden from users |
| Verdict | AC (accepted), WA (wrong answer), TLE (time limit exceeded), MLE (memory), RE (runtime error), CE (compile error) |
| Checker | a program that decides if an output is correct when many answers are valid (floating point, any valid path) |
| Sandbox | an isolated environment that limits what the code can do and use |
| cgroup | a Linux feature that limits CPU, memory and process count for a group of processes |
| Namespace | a Linux feature that gives a process its own view of files, network, process ids |
| seccomp | a Linux filter on which system calls a process may make |
| Judge worker | a machine or container that compiles and runs submissions |
| Warm pool | workers started in advance, so a burst doesn't wait for machines to boot |
| Fair queuing | serving users in turn, so one user's backlog doesn't block others |
| Penalty time | in ICPC-style contests, time of each accepted problem plus a fixed penalty per wrong attempt |
| Rejudge | running stored submissions again after a test or checker is fixed |

## 3. Step 1: requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the contest rules on the first page of the problem set.

**Functional:**
- Browse problems; submit code in several languages; see the verdict, per-test results for samples, time and memory used.
- Contests: start and end times, registration, a live leaderboard (score and penalty), freezing it in the last hour (as some contests do).
- Submission history; rejudging after a test fix; plagiarism checks after a contest.

**Non-functional:** verdict in a few seconds normally (p99 under ~10 s outside contests is a reasonable target, an assumption); during contests no submission waits minutes; **no code ever escapes the sandbox**; the same code gets the same verdict; the leaderboard is correct at the end even if it lags a few seconds live.

**Out of scope (say so):** the problem-writing tools, discussion forums, an in-browser IDE with live execution (it reuses the same sandbox), interviews and video, payments.

## 4. Step 2: estimates
> **In one line:** storage is small; the work is CPU, and it arrives in spikes you can see coming.
>
> **Picture:** a cinema: popcorn sales are small all day and enormous five minutes before the big show.

```java
// Back-of-the-envelope numbers for an online judge. Every input is an assumption stated here; change them and rerun.
public class JudgeEstimates {
    public static void main(String[] a) {
        double users = 20e6, dau = 1e6, subsPerDay = 3e6, cpuSec = 6;           // registered users, daily active, submissions/day, CPU seconds per submission (compile + tests)
        double avg = subsPerDay / 86_400;
        System.out.printf("everyday: %,.0f submissions/day = %,.1f per second on average; x%.0f busy hour = %,.0f/s%n", subsPerDay, avg, 3.0, avg * 3);
        System.out.printf("  CPU busy at that rate (Little's law: cores = rate x seconds each): %,.0f cores; at 70%% target use: %,.0f cores%n", avg * 3 * cpuSec, Math.ceil(avg * 3 * cpuSec / 0.7));
        double players = 30_000, each = 8, minutes = 120, endRush = 3;
        double cAvg = players * each / (minutes * 60);
        System.out.printf("contest: %,.0f players x %.0f submissions in %.0f min = %,.0f submissions, %,.1f/s on average, about %,.0f/s in a %.0fx end rush%n", players, each, minutes, players * each, cAvg, cAvg * endRush, endRush);
        System.out.printf("  cores busy: average %,.0f, end rush %,.0f; plus the everyday load on top%n", cAvg * cpuSec, cAvg * endRush * cpuSec);
        double codeKB = 2, keepYears = 5;
        System.out.printf("storage: source code %,.0f KB x %,.0f/day x 365 x %.0f years = %,.1f TB (compresses well)%n", codeKB, subsPerDay, keepYears, codeKB * 1e3 * subsPerDay * 365 * keepYears / 1e12);
        double problems = 5_000, testMB = 50;
        System.out.printf("test data: %,.0f problems x %.0f MB = %,.0f GB: small enough to cache on every judge machine%n", problems, testMB, problems * testMB / 1e3);
        double resultB = 200;
        double queued = 3;                                                     // assumed seconds waiting in the queue at the rush
        System.out.printf("verdict rows: %,.0f B x %,.0f/day = %,.1f GB/day%n", resultB, subsPerDay, resultB * subsPerDay / 1e9);
        System.out.printf("status polling: at the rush %,.0f/s x (%.0f s judging + %.0f s queued) = %,.0f submissions in flight; each polling once a second = %,.0f reads/s (push instead to avoid it)%n", cAvg * endRush, cpuSec, queued, cAvg * endRush * (cpuSec + queued), cAvg * endRush * (cpuSec + queued));
    }
}
```

Real output (JDK 21):

```text
everyday: 3,000,000 submissions/day = 34.7 per second on average; x3 busy hour = 104/s
  CPU busy at that rate (Little's law: cores = rate x seconds each): 625 cores; at 70% target use: 893 cores
contest: 30,000 players x 8 submissions in 120 min = 240,000 submissions, 33.3/s on average, about 100/s in a 3x end rush
  cores busy: average 200, end rush 600; plus the everyday load on top
storage: source code 2 KB x 3,000,000/day x 365 x 5 years = 11.0 TB (compresses well)
test data: 5,000 problems x 50 MB = 250 GB: small enough to cache on every judge machine
verdict rows: 200 B x 3,000,000/day = 0.6 GB/day
status polling: at the rush 100/s x (6 s judging + 3 s queued) = 900 submissions in flight; each polling once a second = 900 reads/s (push instead to avoid it)
```

- **CPU is the cost:** at an assumed 6 CPU-seconds per submission, the everyday busy hour needs about 625 busy cores, and a contest's end rush another 600. That's Little's law: cores busy = submissions per second × seconds each.
- **Storage is not the problem:** 11 TB of source code over 5 years and 250 GB of test data, small enough to cache test data on every judge machine.
- **Status polling adds up:** if every submission in flight polls every second, the rush alone makes about 900 reads/s. Push the verdict (WebSocket or server-sent events) or poll with backoff.

## 5. Step 3: the API
> **In one line:** submit, then watch; contest calls on the side.
>
> **Picture:** the hand-in tray and the results board.

```text
POST /v1/submissions            {problemId, language, source, contestId?}  -> 202 {submissionId}   (Idempotency-Key header)
GET  /v1/submissions/{id}                                                  -> {status: QUEUED|COMPILING|RUNNING|DONE, verdict?, testsPassed, timeMs, memoryKb}
GET  /v1/submissions/{id}/events                                           -> server-sent events with status changes
GET  /v1/problems/{id}                                                     -> statement, limits, sample tests
GET  /v1/contests/{id}/leaderboard?cursor=&limit=50                        -> rows {rank, user, solved, penalty, perProblem}
POST /v1/admin/problems/{id}/rejudge    {since?}                           -> 202 {jobId}
```

`202 Accepted` and an id, because judging is asynchronous; the idempotency key stops a double-click from judging twice.

## 6. Step 4: the data model
> **In one line:** submissions and verdicts in a database, source and test files in blob storage, standings in an in-memory sorted structure.
>
> **Picture:** the hand-in register (database), the filing cabinet of papers (blob store) and the scoreboard (memory).

```text
problems     (id, title, time_limit_ms, memory_mb, checker, tests_version)
tests        (problem_id, tests_version, idx, input_blob, output_blob, weight)     -- files in blob storage, cached on workers
submissions  (id, user_id, problem_id, contest_id, language, source_blob, created_at, status, verdict, failed_test, time_ms, memory_kb, judge_id, tests_version)
contests     (id, start_at, end_at, freeze_at, rules)
standings    (contest_id, user_id, solved, penalty, per_problem_json)               -- also kept in a sorted set for the live board
```

- **`tests_version` on each submission** records which tests judged it, so a rejudge after a test fix is explicit and auditable.
- **Source in blob storage** (or a compressed column): rows stay small; plagiarism checks read the blobs in batch.
- **The live leaderboard** is a sorted set keyed by (solved desc, penalty asc) ([Day 22](day-22-leaderboard-and-trending-top-k.md)); the database row is the truth it can be rebuilt from.

## 7. Step 5: the high-level design
> **In one line:** an API that stores the submission and enqueues it, a scheduler that hands work to sandboxed judge workers, and a results path that updates the submission, the user and the leaderboard.
>
> **Picture:** a hand-in desk, a dispatcher with a queue of envelopes, rows of glass-boxed test benches, and a runner carrying results to the scoreboard.

```text
client ─► API ─► submissions DB (status QUEUED) ─► queue (per-user fair, contest priority) ─► scheduler ─► judge workers (warm pool, autoscaled)
  ▲                                                                                                         │  each: compile → run tests in sandbox
  │                                                                                                         │  test data cached locally from blob storage
  └── push / poll ◄── results service ◄── verdict events ◄───────────────────────────────────────────────────┘
                          │
                          ├─► submissions DB (verdict), user stats
                          └─► contest standings (sorted set) ─► leaderboard API (cached for a few seconds)
```

- **Write path:** store first (the source and a `QUEUED` row), then enqueue, so a lost queue message can be found and re-enqueued by a sweeper ([Day 19](day-19-distributed-job-scheduler.md)).
- **Workers pull work** and acknowledge only after the verdict is stored; a worker that dies mid-run lets the message reappear (at-least-once), and the judge is idempotent per submission id.
- **Contest and everyday traffic** can share workers with priorities, or use separate pools so a contest can't be slowed by practice traffic (and vice versa).

## 8. Deep dive: sandboxing untrusted code (as I know it, not run)
> **In one line:** layers of locks, each assuming the one before it may fail.
>
> **Picture:** a glass box inside a locked room inside a guarded building.

- **Process limits:** CPU time and wall time limits, memory limit, max processes (stops fork bombs), max output size, max open files (cgroups and rlimits).
- **Isolation:** a fresh container or micro-VM per submission (or per batch) with its own file system (read-only except a small temp directory), no network namespace, an unprivileged user; seccomp to block dangerous system calls.
- **Stronger boundaries:** a user-space kernel such as gVisor or micro-VMs such as Firecracker add a second wall between the code and the host kernel, at some start-up and speed cost, as I know them.
- **Throw it away:** never reuse a sandbox between users; a fresh one per submission costs start-up time, so keep a warm pool of ready ones.
- **Compilers are attack surface too:** compile inside the sandbox with the same limits (template bombs, huge outputs, compile-time file includes such as `#include "/etc/passwd"`).
- **Output is untrusted:** limit its size, never interpret it as HTML in the UI, and compare it in the checker, which itself runs with limits.

## 9. Deep dive: capacity for contests
> **In one line:** autoscaling reacts after the queue has already grown; capacity you book for a known event doesn't.
>
> **Picture:** a restaurant that only calls extra cooks when the queue reaches the door, versus one that books them for Saturday night.

```java
import java.util.*;

// A 2-hour contest, simulated second by second with a fixed seed: submissions arrive (slow start, end rush), wait in one FIFO queue, and are judged
// by a pool of workers. Three ways to size the pool: fixed for the average, fixed for the peak, and autoscaling that reacts to load after a delay.
public class ContestQueue {
    static final int T = 7200, MEAN = 6;                                        // seconds in the contest; mean judging time in seconds
    static double rate(int t) {                                                 // submissions per second at second t
        double m = t / 60.0, base = 33.3;
        double f = m < 10 ? 0.15 + 0.085 * m : m >= 105 ? 2.6 : 1.0;           // people read problems first; a rush in the last 15 minutes
        return base * f * (1 + 0.25 * Math.sin(t / 300.0));                     // plus slow waves (problems getting solved in bursts)
    }
    record Job(int arrive, int service) {}
    static List<Job> jobs(long seed) {
        Random r = new Random(seed); List<Job> js = new ArrayList<>();
        for (int t = 0; t < T; t++) { double lam = rate(t); int n = 0; double p = Math.exp(-lam), s = p, u = r.nextDouble(); while (u > s) { n++; p *= lam / n; s += p; }   // Poisson count
            for (int i = 0; i < n; i++) js.add(new Job(t, Math.max(1, (int) Math.round(-MEAN * Math.log(1 - r.nextDouble()) * 0.5 + MEAN * 0.5)))); }
        return js;
    }
    interface Sizer { int size(int t, double recentRate, int queue); }
    static String run(String name, List<Job> js, Sizer sizer, int lag) {
        int[] left = new int[5000]; int active = 0; ArrayDeque<Job> q = new ArrayDeque<>(); int next = 0; long workerSec = 0; int maxQ = 0;
        List<Integer> waits = new ArrayList<>(), rush = new ArrayList<>(), early = new ArrayList<>(); int[] target = new int[T + 100000]; double recent = 0;
        int done = 0, t = 0;
        while (done < js.size()) {
            int arrivedNow = 0; while (next < js.size() && js.get(next).arrive == t) { q.add(js.get(next++)); arrivedNow++; }
            recent = recent * (59.0 / 60) + arrivedNow / 60.0;                 // a smoothed rate over about the last minute
            target[t + lag] = sizer.size(t, recent, q.size());                 // the decision takes effect `lag` seconds later
            int want = t < lag ? sizer.size(0, rate(0), 0) : target[t];
            active = Math.max(want, 1);
            for (int w = 0; w < left.length; w++) {
                if (w < active || left[w] > 0) workerSec++;                     // a running worker costs money, busy or idle; a removed one until it finishes
                if (left[w] > 0) { left[w]--; if (left[w] == 0) done++; }
                if (left[w] == 0 && w < active && !q.isEmpty()) { Job j = q.poll(); waits.add(t - j.arrive); if (j.arrive >= 105 * 60) rush.add(t - j.arrive); else if (j.arrive < 15 * 60) early.add(t - j.arrive); left[w] = j.service; }
            }
            maxQ = Math.max(maxQ, q.size()); t++;
        }
        Collections.sort(waits); Collections.sort(rush); Collections.sort(early);
        return String.format("%-39s p50 %3d s  p99 %4d s (first 15 min %4d, rush %4d)  max %4d s  queue max %,6d  worker-hours %,5.0f", name, waits.get(waits.size() / 2), waits.get(waits.size() * 99 / 100), early.get(early.size() * 99 / 100), rush.get(rush.size() * 99 / 100), waits.get(waits.size() - 1), maxQ, workerSec / 3600.0);
    }
    public static void main(String[] a) {
        for (long seed : new long[]{1, 2}) {
            List<Job> js = jobs(seed); double mean = js.stream().mapToInt(Job::service).average().orElse(0);
            System.out.printf("seed %d: %,d submissions, mean judging time %.2f s%n", seed, js.size(), mean);
            System.out.println("  " + run("fixed 250 (average + 25%)", js, (t, r, q) -> 250, 0));
            System.out.println("  " + run("fixed 600 (sized for the rush)", js, (t, r, q) -> 600, 0));
            System.out.println("  " + run("fixed 700", js, (t, r, q) -> 700, 0));
            for (int lag : new int[]{60, 180, 600})
                System.out.println("  " + run("autoscale, " + lag + " s to add workers", js, (t, r, q) -> (int) Math.ceil(r * MEAN * 1.3 + q / 30.0) + 20, lag));
            System.out.println("  " + run("autoscale 180 s + 650 booked at 95 min", js, (t, r, q) -> Math.max((int) Math.ceil(r * MEAN * 1.3 + q / 30.0) + 20, t >= 95 * 60 ? 650 : 0), 180));
            System.out.println("  " + run("  + 300 booked for the whole contest", js, (t, r, q) -> Math.max((int) Math.ceil(r * MEAN * 1.3 + q / 30.0) + 20, t >= 95 * 60 ? 650 : 300), 180));
        }
    }
}
```

Real output (JDK 21):

```text
seed 1: 275,362 submissions, mean judging time 5.98 s
  fixed 250 (average + 25%)               p50   0 s  p99  778 s (first 15 min    1, rush  795)  max  801 s  queue max 33,495  worker-hours   557
  fixed 600 (sized for the rush)          p50   0 s  p99    1 s (first 15 min    0, rush    2)  max    2 s  queue max    166  worker-hours 1,203
  fixed 700                               p50   0 s  p99    0 s (first 15 min    0, rush    0)  max    0 s  queue max      0  worker-hours 1,404
  autoscale, 60 s to add workers          p50   0 s  p99   30 s (first 15 min   17, rush   31)  max   32 s  queue max  3,093  worker-hours   631
  autoscale, 180 s to add workers         p50   0 s  p99   81 s (first 15 min   81, rush   82)  max   83 s  queue max  7,779  worker-hours   633
  autoscale, 600 s to add workers         p50  11 s  p99  362 s (first 15 min  365, rush  237)  max  365 s  queue max 17,584  worker-hours   653
  autoscale 180 s + 650 booked at 95 min  p50   0 s  p99   73 s (first 15 min   81, rush    0)  max   82 s  queue max  2,161  worker-hours   679
    + 300 booked for the whole contest    p50   0 s  p99    0 s (first 15 min    0, rush    0)  max    1 s  queue max     12  worker-hours   754
seed 2: 275,407 submissions, mean judging time 5.98 s
  fixed 250 (average + 25%)               p50   0 s  p99  795 s (first 15 min    1, rush  813)  max  820 s  queue max 34,206  worker-hours   558
  fixed 600 (sized for the rush)          p50   0 s  p99    2 s (first 15 min    0, rush    2)  max    3 s  queue max    237  worker-hours 1,204
  fixed 700                               p50   0 s  p99    0 s (first 15 min    0, rush    0)  max    0 s  queue max      0  worker-hours 1,404
  autoscale, 60 s to add workers          p50   0 s  p99   31 s (first 15 min   20, rush   32)  max   33 s  queue max  3,283  worker-hours   631
  autoscale, 180 s to add workers         p50   0 s  p99   81 s (first 15 min   79, rush   82)  max   82 s  queue max  7,973  worker-hours   633
  autoscale, 600 s to add workers         p50   9 s  p99  365 s (first 15 min  367, rush  239)  max  368 s  queue max 18,013  worker-hours   655
  autoscale 180 s + 650 booked at 95 min  p50   0 s  p99   73 s (first 15 min   79, rush    0)  max   80 s  queue max  2,195  worker-hours   679
    + 300 booked for the whole contest    p50   0 s  p99    0 s (first 15 min    0, rush    0)  max    1 s  queue max      4  worker-hours   754
```

- **A pool sized for the average fails the rush:** 250 workers kept up for most of the contest (p99 1 s in the first 15 minutes), but in the end rush the queue reached about 33,000–34,000 submissions and the p99 wait was 778–795 s across the two seeds. Players in the last minutes of a contest would get verdicts after it ended.
- **A pool sized for the peak works and costs about twice as much:** 600 workers gave p99 waits of 1–2 s for about 1,203 worker-hours; 700 gave 0 s for 1,404.
- **Autoscaling is only as good as its delay:** with 60 s to add workers, p99 was 30–31 s; with 180 s, 81 s; with 600 s, 362–365 s, all for about 631–655 worker-hours. Each rise in load (the start, the slow waves, the rush) waited for the new workers.
- **Book what you know is coming:** autoscaling plus 650 workers booked from minute 95 removed the rush waits (rush p99 0 s), but the start and the waves still waited (p99 73 s). Adding a booked floor of 300 for the whole contest brought the p99 to 0 s and the longest queue to 4–12, for 754 worker-hours: about 63 % of the fixed-600 cost.
- **In practice (as I know it):** keep a warm pool, scale ahead of scheduled contests from registrations (players × expected submissions), let autoscaling handle what you didn't predict, and shed or delay non-contest work (practice submissions, rejudges, plagiarism jobs) during the rush.

## 10. Deep dive: fairness when one user floods the queue
> **In one line:** a single FIFO queue lets the noisiest user decide everyone's wait; per-user fairness or limits fix it, with different costs.
>
> **Picture:** one person at the bank counter with 1,500 cheques, and everyone else behind them with one each.

```java
import java.util.*;

// One user (or a script) floods the judge with 1,500 submissions in the first minute while 200 normal users submit 3 each over 10 minutes.
// 16 workers, judging takes 2-10 s. How long do the normal users wait under four queue policies? Fixed seed, simulated second by second.
public class FairQueue {
    record Job(int user, int arrive, int service) {}
    static final int WORKERS = 16, SPAM = 0;
    static List<Job> jobs() {
        Random r = new Random(36); List<Job> js = new ArrayList<>();
        for (int i = 0; i < 1500; i++) js.add(new Job(SPAM, r.nextInt(60), 2 + r.nextInt(9)));
        for (int u = 1; u <= 200; u++) for (int k = 0; k < 3; k++) js.add(new Job(u, r.nextInt(600), 2 + r.nextInt(9)));
        js.sort(Comparator.comparingInt(Job::arrive)); return js;
    }
    interface Policy { boolean offer(Job j, int t); Job take(int[] inflight); }
    static class Fifo implements Policy { ArrayDeque<Job> q = new ArrayDeque<>(); public boolean offer(Job j, int t) { q.add(j); return true; } public Job take(int[] f) { return q.poll(); } }
    static class RoundRobin implements Policy {                                 // one queue per user; serve users in turn
        Map<Integer, ArrayDeque<Job>> q = new HashMap<>(); ArrayDeque<Integer> turn = new ArrayDeque<>();
        public boolean offer(Job j, int t) { ArrayDeque<Job> d = q.computeIfAbsent(j.user, k -> new ArrayDeque<>()); if (d.isEmpty()) turn.add(j.user); d.add(j); return true; }
        public Job take(int[] f) { Integer u = turn.poll(); if (u == null) return null; ArrayDeque<Job> d = q.get(u); Job j = d.poll(); if (!d.isEmpty()) turn.add(u); return j; }
    }
    static class CapInFlight implements Policy {                                // FIFO, but at most 2 of a user's jobs judged at once
        List<Job> q = new LinkedList<>();
        public boolean offer(Job j, int t) { q.add(j); return true; }
        public Job take(int[] f) { for (Iterator<Job> it = q.iterator(); it.hasNext(); ) { Job j = it.next(); if (f[j.user] < 2) { it.remove(); return j; } } return null; }
    }
    static class RateLimited extends Fifo {                                     // FIFO plus a token bucket per user: 10 at once, then 1 every 6 s
        double[] tokens = new double[201]; int[] last = new int[201]; { Arrays.fill(tokens, 10); }
        public boolean offer(Job j, int t) { tokens[j.user] = Math.min(10, tokens[j.user] + (t - last[j.user]) / 6.0); last[j.user] = t; if (tokens[j.user] < 1) return false; tokens[j.user]--; return super.offer(j, t); }
    }
    static String run(String name, Policy p) {
        List<Job> js = jobs(); int[] left = new int[WORKERS]; Job[] cur = new Job[WORKERS]; int[] inflight = new int[201]; int next = 0, rejected = 0, finished = 0, spamLast = 0, accepted = 0;
        List<Integer> normal = new ArrayList<>();
        for (int t = 0; finished < accepted || next < js.size(); t++) {
            while (next < js.size() && js.get(next).arrive == t) { Job j = js.get(next++); if (p.offer(j, t)) accepted++; else rejected++; }
            for (int w = 0; w < WORKERS; w++) {
                if (left[w] > 0 && --left[w] == 0) { finished++; inflight[cur[w].user]--; if (cur[w].user == SPAM) spamLast = t; }
                if (left[w] == 0) { Job j = p.take(inflight); if (j != null) { cur[w] = j; left[w] = j.service; inflight[j.user]++; if (j.user != SPAM) normal.add(t - j.arrive); } }
            }
        }
        Collections.sort(normal);
        return String.format("%-28s normal users: p50 wait %4d s, p99 %4d s, max %4d s | flooder: last result at %5d s, %,5d rejected", name, normal.get(normal.size() / 2), normal.get(normal.size() * 99 / 100), normal.get(normal.size() - 1), spamLast, rejected);
    }
    public static void main(String[] a) {
        System.out.println("1,500 flood jobs in the first 60 s + 600 normal jobs over 600 s; 16 workers; judging 2-10 s (mean 6 s)");
        System.out.println(run("one FIFO queue", new Fifo()));
        System.out.println(run("round robin per user", new RoundRobin()));
        System.out.println(run("FIFO, max 2 in flight/user", new CapInFlight()));
        System.out.println(run("FIFO + rate limit 10/min", new RateLimited()));
    }
}
```

Real output (JDK 21):

```text
1,500 flood jobs in the first 60 s + 600 normal jobs over 600 s; 16 workers; judging 2-10 s (mean 6 s)
one FIFO queue               normal users: p50 wait  353 s, p99  519 s, max  526 s | flooder: last result at   594 s,     0 rejected
round robin per user         normal users: p50 wait    0 s, p99    2 s, max    3 s | flooder: last result at   797 s,     0 rejected
FIFO, max 2 in flight/user   normal users: p50 wait    0 s, p99    0 s, max    0 s | flooder: last result at  4524 s,     0 rejected
FIFO + rate limit 10/min     normal users: p50 wait    0 s, p99    0 s, max    0 s | flooder: last result at    65 s, 1,481 rejected
```

- **One FIFO queue:** normal users waited a median of 353 s (p99 519 s) behind the flood.
- **Round robin per user** (one queue per user, serve users in turn): normal users waited 0 s median, 3 s at most, and the flooder still finished at 797 s, roughly the 790 s that 2,100 jobs averaging 6 s need on 16 workers. Nobody's capacity was wasted.
- **A cap of 2 in flight per user** protected normal users completely, but workers sat idle while the flood waited: the flooder's last result came at 4,524 s. Simple, but it wastes capacity when the system is quiet.
- **A rate limit** (a token bucket: 10 at once, then 1 every 6 s) rejected 1,481 of the 1,500 flood submissions at the door ([Day 7](day-07-rate-limiting.md)). Best against scripts and abuse; tell the user why (429 with Retry-After).
- **Use more than one:** a per-user rate limit at the API, fair queuing in the scheduler, and contest submissions in their own higher-priority queue.

## 11. Deep dive: running the tests of one submission
> **In one line:** stop at the first failure, run the cheap tests that catch most mistakes first, and split big test sets across machines when time to verdict matters.
>
> **Picture:** a driving test that ends at the first serious mistake, with the easy checks done before the long motorway drive.

```java
import java.util.*;

// One problem with 40 tests: small ones first, then big ones (test i takes 0.02 s x 1.12^i, so the last few dominate). 10,000 made-up submissions:
// 35% pass everything; wrong answers usually fail an early test; too-slow solutions fail the first big test they reach. Fixed seed.
// Compare running every test, stopping at the first failure, ordering tests by how often they failed before, and splitting tests over 4 machines.
public class TestPlan {
    static final int N = 40; static final double[] cost = new double[N];
    static { for (int i = 0; i < N; i++) cost[i] = 0.02 * Math.pow(1.12, i); }
    record Sub(boolean[] fails) {}
    static List<Sub> subs(long seed, int n) {
        Random r = new Random(seed); List<Sub> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            boolean[] f = new boolean[N]; double x = r.nextDouble();
            if (x < 0.35) { }                                                   // accepted
            else if (x < 0.80) { int first = Math.min(N - 1, (int) (-6 * Math.log(1 - r.nextDouble()))); for (int i = first; i < N; i++) f[i] = r.nextDouble() < 0.7; f[first] = true; }   // wrong answer
            else if (x < 0.95) { int from = 28 + r.nextInt(8); for (int i = from; i < N; i++) f[i] = true; }   // too slow: every big test from some size on
            else { f[r.nextInt(N)] = true; }                                    // one tricky corner case
            out.add(new Sub(f));
        }
        return out;
    }
    static double[] stats(List<Sub> s, int[] order, boolean stop, int machines) {
        double cpu = 0, wall = 0; long sameVerdict = 0, sameTest = 0, failing = 0;
        for (Sub x : s) {
            double c = 0, w; boolean failed = false; int reported = -1;
            if (machines == 1) {
                for (int i : order) { c += cost[i]; if (x.fails[i]) { if (!failed) reported = i; failed = true; if (stop) break; } }
                w = c;
            } else {                                                            // tests dealt round-robin to machines; each stops at its own first failure; the others are told to stop
                double[] m = new double[machines]; double firstFail = Double.MAX_VALUE;
                for (int k = 0; k < order.length; k++) { int i = order[k], mm = k % machines; if (m[mm] >= firstFail) continue; m[mm] += cost[i]; if (x.fails[i]) { failed = true; if (m[mm] < firstFail) { firstFail = m[mm]; reported = i; } } }
                double end = 0; for (double v : m) end = Math.max(end, Math.min(v, firstFail)); w = end;
                for (double v : m) c += Math.min(v, firstFail);
            }
            int lowest = -1; for (int i = N - 1; i >= 0; i--) if (x.fails[i]) lowest = i; if ((lowest >= 0) == failed) sameVerdict++;
            if (lowest >= 0) { failing++; if (reported == lowest) sameTest++; }
            cpu += c; wall += w;
        }
        return new double[]{cpu / s.size(), wall / s.size(), sameVerdict, sameTest, failing};
    }
    public static void main(String[] a) {
        double all = 0; for (double c : cost) all += c;
        System.out.printf("40 tests: the first takes %.3f s, the last %.2f s; all 40 together %.2f s; the last 10 are %.0f%% of it%n", cost[0], cost[N - 1], all, 100 * Arrays.stream(cost, 30, N).sum() / all);
        List<Sub> history = subs(7, 10_000), today = subs(8, 10_000);
        int[] failCount = new int[N]; for (Sub s : history) for (int i = 0; i < N; i++) if (s.fails[i]) { failCount[i]++; break; }   // which test failed FIRST in past submissions
        int[] natural = new int[N]; for (int i = 0; i < N; i++) natural[i] = i;
        Integer[] byFail = new Integer[N]; for (int i = 0; i < N; i++) byFail[i] = i;
        Arrays.sort(byFail, (x, y) -> Double.compare(failCount[y] / cost[y], failCount[x] / cost[x]));   // most first-failures per second of cost first
        int[] smart = Arrays.stream(byFail).mapToInt(Integer::intValue).toArray();
        System.out.println("order by past first-failures per second of cost starts with tests " + Arrays.toString(Arrays.copyOf(smart, 8)));
        Object[][] plans = {{"run all 40, in order", natural, false, 1}, {"stop at first failure", natural, true, 1}, {"stop + order by past failures", smart, true, 1},
            {"stop, in order, 4 machines", natural, true, 4}, {"stop + past order, 4 machines", smart, true, 4}};
        for (Object[] p : plans) {
            double[] st = stats(today, (int[]) p[1], (boolean) p[2], (int) p[3]);
            System.out.printf("%-31s CPU each %5.2f s, time to verdict %5.2f s, same accept/reject %,.0f of 10,000, same \"failed on test N\" %,.0f of %,.0f%n", p[0], st[0], st[1], st[2], st[3], st[4]);
        }
    }
}
```

Real output (JDK 21):

```text
40 tests: the first takes 0.020 s, the last 1.66 s; all 40 together 15.34 s; the last 10 are 69% of it
order by past first-failures per second of cost starts with tests [0, 1, 2, 3, 4, 5, 6, 7]
run all 40, in order            CPU each 15.34 s, time to verdict 15.34 s, same accept/reject 10,000 of 10,000, same "failed on test N" 6,451 of 6,451
stop at first failure           CPU each  6.78 s, time to verdict  6.78 s, same accept/reject 10,000 of 10,000, same "failed on test N" 6,451 of 6,451
stop + order by past failures   CPU each  6.35 s, time to verdict  6.35 s, same accept/reject 10,000 of 10,000, same "failed on test N" 5,889 of 6,451
stop, in order, 4 machines      CPU each  7.02 s, time to verdict  2.00 s, same accept/reject 10,000 of 10,000, same "failed on test N" 6,451 of 6,451
stop + past order, 4 machines   CPU each  6.70 s, time to verdict  1.96 s, same accept/reject 10,000 of 10,000, same "failed on test N" 5,962 of 6,451
```

- **Big tests dominate:** with test i costing 0.02 s × 1.12^i, the last 10 of 40 tests are 69 % of the 15.34 s total. That shape (a few large tests) is typical of contest problems, as I know them.
- **Stopping at the first failure** cut the average CPU from 15.34 s to 6.78 s with exactly the same accept/reject verdicts, because about 65 % of these submissions fail (6,451 of 10,000) and most fail early.
- **Ordering by past first-failures per second of cost** saved a little more (6.35 s), but changed which test the user is told they failed in 562 of 6,451 failing submissions (5,889 matched). Contest rules often promise "failed on test N" in a fixed order, so reorder only where the order isn't shown, or report the lowest failing test you found.
- **Splitting the tests round-robin over 4 machines** cut the time to a verdict from 6.78 s to 2.00 s for slightly more CPU (7.02 s), because machines run a little past the first failure before they hear about it. It's worth it for long test sets and for contests, as long as each machine's timings are equally reliable.
- **Timing fairness (as I know it):** pin each run to dedicated cores, don't run other tests on the same core, measure CPU time rather than wall time, use the same machine type for a problem, and run a slow verdict again before reporting TLE when it's close to the limit.

## 12. Verdicts, leaderboards and rejudges
> **In one line:** a verdict is an event; the leaderboard is a projection of those events and can always be rebuilt.
>
> **Picture:** the referee's notebook is the truth; the scoreboard is copied from it.

- **Verdict events** (`submissionId, user, problem, verdict, time`) go to a stream; consumers update the submission row, user statistics and contest standings, each idempotently by submission id.
- **ICPC-style scoring:** solved count, then total penalty (minutes to each accepted problem + a penalty for each earlier wrong attempt on it), as I know the rules; a sorted set gives rank queries in O(log n) ([Day 22](day-22-leaderboard-and-trending-top-k.md)).
- **Freeze:** in the last hour the public board stops changing (submissions still judged); the final board is revealed after the contest.
- **Rejudge** after a broken test: enqueue the affected submissions at low priority with the new `tests_version`, recompute standings from verdict events, and keep the old verdicts for audit.

## 13. Caching
> **In one line:** cache what's read a lot and changes rarely; never cache verdicts by source code across users without care.
>
> **Picture:** photocopies of the question papers on every desk.

- **Test data on each worker's local disk,** keyed by `(problem, tests_version)`; a new version invalidates by key, not by time.
- **Compiled checkers and language images** pre-installed in the worker image.
- **Problem statements and leaderboards** behind a CDN or cache for a few seconds; leaderboards are expensive to compute and everyone reloads them.
- **Identical resubmissions** (same user, same code, same tests version) can return the earlier verdict; across users this leaks information (and helps cheaters test code), so as I know it judges don't do it, or only for internal deduplication.

## 14. Failures
> **In one line:** what breaks, and what the user sees.
>
> **Picture:** the incident board in the judges' room.

| Failure | What happens | Handling |
|---|---|---|
| A worker crashes mid-run | the message isn't acknowledged | it reappears after a visibility timeout; judging is idempotent by submission id |
| The queue loses a message | a submission stays QUEUED | a sweeper re-enqueues rows QUEUED for longer than N minutes |
| A worker is slow (noisy neighbour, throttled CPU) | false TLEs | health checks with a calibration program; drain slow machines; rerun close TLEs elsewhere |
| A sandbox escape is found | worst case: the host is compromised | defence in depth, unprivileged users, no secrets on workers, rebuild workers often, separate network |
| A broken test or checker | wrong verdicts for many users | rejudge with a new tests_version; announce it in the contest |
| The leaderboard store fails | the live board stops | rebuild from verdict events; the contest itself continues |
| Thundering herd at contest start | statement pages and the API overloaded | pre-warm caches; serve statements from a CDN; stagger polling |

## 15. Java built-ins used today, explained
> **In one line:** what the programs lean on.
>
> **Picture:** the toolbox under the judges' desk.

| Built-in | What it does | Cost / watch out |
|---|---|---|
| `Random(seed)` | a repeatable sequence of random numbers | same seed, same contest |
| Poisson counts by inversion (`Math.exp(-λ)`, summing probabilities) | how many submissions arrive in one second | fine for small λ; for large λ use a normal approximation |
| `-mean * Math.log(1 - u)` | an exponential random time | `1 - u` avoids `log(0)` |
| `ArrayDeque` | the FIFO queue | O(1) at both ends |
| `HashMap<Integer, ArrayDeque<Job>>` plus a deque of users | round-robin fair queuing | O(1) per take; a user re-enters the turn queue only while they have work |
| `LinkedList` with an `Iterator` | the in-flight cap scans for the first eligible job | O(n) per take; real schedulers keep per-user queues instead |
| `Collections.sort` then index | percentiles (p50 = middle, p99 = 99 % position) | O(n log n); exact for these sizes |
| `Arrays.sort(Integer[], comparator)` | ordering tests by failures per second of cost | boxed array needed for a comparator |
| lambdas as an interface (`Sizer`, `Policy`) | swap the sizing rule or queue policy per run | the Strategy pattern in two lines |

## 16. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** cracks in the glass box.

1. Running the code in the API server, or in a container you reuse between users.
2. Only a time limit: no memory, process, output or file limits.
3. Synchronous judging inside the HTTP request.
4. One FIFO queue for everyone; no per-user limits.
5. Sizing for the average; relying only on reactive autoscaling for scheduled contests.
6. Measuring wall time on shared, busy machines, so verdicts change from run to run.
7. Running all tests after a failure; never thinking about test order or splitting.
8. Computing the leaderboard with a full database query on every page load.
9. No `tests_version`, so rejudges are guesswork.
10. Polling every second from every client during the rush.
11. Caching verdicts by code across users.

## 17. Every-corner checklist
> **In one line:** questions to answer before saying "done".
>
> **Picture:** the judges' pre-contest checklist.

- What can the code do: files, network, processes, memory, output, time? Each limited?
- What if the compiler hangs or produces a 10 GB binary?
- What if a worker dies after running the code but before storing the verdict?
- What happens to submissions in the queue when the contest ends?
- How many workers at the start, the waves and the end rush; how long to add more?
- What does one user with a script do to everyone else?
- Is a verdict the same on every run? What about a run close to the time limit?
- How is the leaderboard rebuilt? What does a rejudge change?
- How do clients learn the verdict without hammering the API?

## 18. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **Why asynchronous judging?** Judging takes seconds and spikes; a queue absorbs bursts and lets workers scale independently.
2. **How do you run untrusted code safely?** A fresh sandbox per submission: namespaces or a micro-VM, cgroups for CPU, memory and processes, seccomp, no network, read-only files, unprivileged user, output limits.
3. **How do you size for a contest?** Players × submissions per player × CPU-seconds each, with the end rush; book capacity ahead and keep autoscaling for surprises.
4. **Why not only autoscale?** It reacts after the queue grows; in the simulation a 3-minute delay meant p99 waits of 81 s.
5. **How do you stop one user starving others?** Rate limit at the API, round-robin per user in the scheduler.
6. **How do you make time limits fair?** Dedicated cores, CPU time, the same hardware per problem, calibration, rerun near-limit TLEs.
7. **How do you cut judging cost?** Stop at the first failure (more than half the CPU saved in the simulation), cheap tests first, cache test data locally.
8. **How do you get verdicts faster for big test sets?** Split tests across machines and stop all when one fails.
9. **How is the leaderboard built?** From verdict events into a sorted set by (solved, penalty); rebuildable; cached for seconds; frozen near the end.
10. **What happens if a worker dies mid-run?** The queue redelivers; judging is idempotent by submission id.
11. **How do you handle a wrong test discovered mid-contest?** Fix it with a new tests_version, rejudge affected submissions, recompute standings, announce.
12. **How do you detect cheating?** After the contest, compare submissions (token-based similarity, as I know it), look at timing patterns; act after review, not automatically.

## 19. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the incident board.

1. **"Verdicts are taking 10 minutes" in the last 15 minutes of a contest.** The pool was sized for the average: add workers now (and shed practice traffic); next time book capacity from registrations before the end rush.
2. **A user's solution passes, then gets TLE on the same code.** Timing noise: busy or throttled machines. Pin cores, measure CPU time, calibrate workers, rerun near-limit TLEs.
3. **One account submits every few seconds with a script.** Rate limit per user and per IP; fair queuing so others don't notice; review the account.
4. **A security researcher reads `/etc/hosts` from a submission.** The file system isn't locked down: read-only minimal image, no host mounts; check for other escapes; rebuild workers; add a regression test submission.
5. **The leaderboard page brings the database down at the contest start.** Every view runs a full ranking query: keep standings in a sorted set, cache the top pages for a few seconds.
6. **A problem's test 17 had a wrong answer for 40 minutes.** Fix it as a new tests_version, rejudge affected submissions at low priority, recompute penalties, publish a note.

## 20. Practice tasks
> **In one line:** do the practice set.
>
> **Picture:** the past papers.

**Practice:** [Day 36 practice problems](day-36-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems.

## 21. Quick revision
> **In one line:** the judge on one card.
>
> **Picture:** the sticky note on the judges' desk.

- Store, enqueue, judge in a fresh sandbox, push the verdict; idempotent by submission id.
- Sandbox: no network, read-only files, unprivileged, cgroups (CPU, memory, processes), seccomp, output limits, compile inside it too.
- Capacity = rate × CPU-seconds each (Little's law). Contests: book ahead (a floor plus the rush) and autoscale for surprises. In the simulation: average-sized pool p99 778–795 s; autoscale with a 3-minute delay 81 s; booked floor + rush 0 s at 63 % of the peak-sized cost.
- Fairness: rate limit at the API, round robin per user in the scheduler (median wait 353 s → 0 s in the flood simulation).
- Tests: stop at the first failure (15.34 → 6.78 s CPU); cheap, likely-to-fail tests first if the order isn't shown; split across machines for speed (6.78 → 2.00 s to verdict).
- Fair timing: CPU time, dedicated cores, same hardware, rerun near-limit TLEs.
- Leaderboard: a sorted set from verdict events; rebuildable; cached; frozen near the end. Rejudge with a new tests_version.
