# Day 26: Design a Job Scheduler (delayed jobs in a priority queue ordered by time, priority and submit order, retries with exponential backoff as a Strategy, dependencies with a cascade skip when a parent dies, fixed-rate and fixed-delay recurring jobs that skip missed slots, cancellation by lazy deletion, idempotency keys, a lock that is never held while a task runs, checked against a scan-everything model on 2,000 random workloads)

**Goal:** design the core of an in-process job scheduler the way LLD rounds expect: jobs run **at or after their time**, ties go to **higher priority, then earlier submission**; failures are **retried with growing waits** up to a limit and then the job is **DEAD**; a job can **depend on** others and runs only after they all succeed (if one dies, every job below it is **SKIPPED**); **recurring** jobs run at a fixed rate (on a grid, skipping slots they missed) or with a fixed delay (counted from the end of the last run); jobs can be **cancelled** before they start; the same **idempotency key** can't create two jobs while one is in flight; and **workers run tasks outside the lock**. Proved with 15 tests (including 2,000 random workloads compared with a slow model and 8 worker threads) and 8 mutants.

**Run:** `java JobSchedulerLld.java` on JDK 21 (about 1 second). **Practice set:** [Day 26 practice problems](day-26-practice-problems.md). Related: [Day 3 design patterns](day-03-design-patterns-for-lld.md) (Strategy, State), [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 11 rate limiter](day-11-rate-limiter.md), [Day 17 pub-sub queue](day-17-pub-sub-message-queue.md) (retries and dead letters), [Day 25 auction](day-25-online-auction-system.md) (injected clock, model test).

**How this was verified:** the full program below was compiled and run with JDK 21 on 5 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output: 15/15 tests passed, all 8 mutants killed). The `SchedulerSims` program in §8 was also run. Time in the program is **virtual** (milliseconds that the scheduler moves forward itself), so every run is the same. The library behaviour mentioned for `ScheduledThreadPoolExecutor`, Quartz and cron is as I know it; check the docs of the version you use.

---

## 1. Words you need today
> **In one line:** the scheduling vocabulary this design uses.
>
> **Picture:** a school timetable on the wall, a bell, and a monitor who ticks off each lesson.

| Word | Meaning |
|---|---|
| job | a unit of work with an id, a time to run, a priority and a task |
| runAt | the earliest time the job may start |
| priority | among jobs due at the same time, the higher number goes first |
| attempt / try | one execution of the task; a failure may lead to another attempt |
| backoff | the wait before the next attempt; **exponential** = 100, 200, 400 ... ms up to a cap |
| jitter | a random part of the wait so many clients don't retry at the same instant |
| DEAD | failed on every allowed attempt (a "dead letter") |
| dependency | job B depends on A: B may start only after A **succeeded** |
| cascade skip | A died or was cancelled, so B (and everything below B) is marked SKIPPED |
| fixed rate | runs planned at start, start + p, start + 2p ... (a grid) |
| fixed delay | the next run starts d after the previous run **finished** |
| missed slot | a grid time that passed while the previous run was still going |
| lazy deletion | leave a cancelled job's queue entry in place and ignore it when it reaches the top |
| idempotency key | a caller-chosen key; a second submit with the same key returns the first job |
| worker | a thread that claims a due job, runs it and reports the result |
| head-of-line blocking | a slow job keeps a worker busy, so jobs behind it start late |

## 2. Requirements
> **In one line:** agree on the rules before the classes.
>
> **Picture:** the rules pinned next to the timetable.

Functional:
- Submit a job: id, priority, delay, schedule (once, fixed rate n times, fixed delay n times), max attempts, backoff, dependencies, optional idempotency key, a task.
- Run each job at or after `runAt`; among due jobs: earliest `runAt`, then higher priority, then earlier submission.
- A failure (returns `false` or throws) is retried after `backoff(attempt)` while attempts remain; then DEAD.
- Dependencies: wait (WAITING) until all parents SUCCEEDED; if a parent is DEAD, CANCELLED or SKIPPED, the job becomes SKIPPED, and so on down the chain.
- Recurring jobs: fixed rate keeps the grid and skips missed slots; fixed delay counts from the end of the previous run. A failed occurrence (after its retries) is given up and the series continues; the last one decides the final state.
- Cancel a job that hasn't started; report whether it worked.
- Same idempotency key while the first job is still in flight → the first job's id, no new job.

Non-functional:
- Many worker threads; each job attempt is claimed by exactly one worker.
- A slow task must not block submits, cancels or other workers (no lock while a task runs).
- Deterministic tests: time is virtual and injected, not `System.currentTimeMillis()`.

Out of scope (say so): persistence across restarts and many machines (in §10 and §11), cron expressions (a parser in front of `FixedRate`), timeouts that kill a running task.

## 3. Entities and responsibilities
> **In one line:** each class has one job.
>
> **Picture:** the timetable, the bell, the lesson cards and the monitor.

| Class | Responsibility |
|---|---|
| `Scheduler` | owns all jobs, the queue, the virtual clock and the lock; submit, cancel, claim, complete, a single-threaded `runUntil` |
| `Spec` (record) | what the caller asks for: id, priority, delay, schedule, attempts, backoff, deps, key, cost, task |
| `Job` | the live state: State, runAt, slot, attempt, occurrence, waiting-on set, dependents, a ticket number |
| `Entry` (record) | one queue entry (runAt, priority, seq, job, ticket); stale when the job's ticket moved on |
| `Schedule` (sealed: `Once`, `FixedRate`, `FixedDelay`) | Strategy for the next occurrence |
| `Backoff` (Strategy) | the wait after a failed attempt |
| `Task` | the work: `run(id, occurrence, attempt)` → success or failure |
| `State` (enum) | WAITING → SCHEDULED → RUNNING → SUCCEEDED / DEAD, or CANCELLED / SKIPPED |

## 4. Class diagram
> **In one line:** one scheduler, many jobs, one queue of entries pointing at jobs.
>
> **Picture:** one timetable with many cards, and a stack of sticky notes saying "card X at 10:00".

```text
Scheduler 1 ──── * Job ──── 1 Spec ──── 1 Schedule (sealed: Once | FixedRate(period, times) | FixedDelay(delay, times))
   │ queue: PriorityQueue<Entry> (runAt asc, priority desc, seq asc)        └── 1 Backoff (Strategy)   └── 1 Task
   │ jobs: Map<id, Job>   byKey: Map<key, Job>   lock: ReentrantLock   now (virtual ms)   open (jobs not final)
Job: state, runAt, slot, attempt, occurrence, ticket   waitingOn: Set<id>   dependents: List<Job>  (a DAG: parents must exist first)
Entry(runAt, priority, seq, job, ticket)   valid only if job.state == SCHEDULED and ticket == job.ticket
```

## 5. APIs
> **In one line:** five methods carry the whole flow.
>
> **Picture:** the buttons on the monitor's desk.

```text
String  submit(Spec)               -> the job id (or the in-flight job's id for a repeated idempotency key); refuses unknown deps, recurring jobs with deps
boolean cancel(id)                 -> true if it was WAITING or SCHEDULED (then its dependents are SKIPPED)
Job     claimDue(untilTime)        -> the best due job, now RUNNING (null if none due)   (used by worker threads)
void    complete(job, ok)          -> retry, next occurrence, SUCCEEDED (release dependents) or DEAD (skip dependents)
void    runUntil(t)                -> single-threaded: claim, run, complete until nothing is due by t
```

## 6. The key design decisions
> **In one line:** seven choices carry the whole design.
>
> **Picture:** seven rules on the monitor's card.

1. **One `PriorityQueue` ordered by (runAt, −priority, seq).** The head is always the next job to run; the submit sequence number makes the order total, so two runs never differ.
2. **Lazy deletion with tickets.** Cancelling or re-planning a job doesn't search the heap (O(n)); it bumps the job's `ticket` or state, and old entries are thrown away when they reach the top (mutant `RunsCancelled` shows a missing check).
3. **Claim and complete under the lock; run the task outside it.** The lock protects only quick in-memory changes, so a 10-minute task doesn't stop anyone (test 15).
4. **Dependencies must already exist.** `submit` refuses an unknown parent, so a cycle can never be built; the jobs form a DAG by construction. Each job keeps a `waitingOn` set and each parent a list of dependents, so releasing is O(children), not a scan.
5. **A dead parent skips its descendants at once.** Otherwise they would stay WAITING forever and the scheduler would never be "done" (mutant `NoCascade`).
6. **Fixed rate plans from the slot, not from the clock.** `next = slot + period`; if that is already in the past, jump ahead by whole periods and log the missed slots. Planning from "now" drifts (mutant `RateDrifts`); running every missed slot causes a burst (mutant `CatchUpBurst`).
7. **Retry policy as a Strategy.** `exponential(100, 1000)` by default; with many clients add jitter (§8). The attempt counter stops at `maxAttempts` exactly (mutant `OneTryTooMany`).

## 7. The full program
> **In one line:** the whole design, a demo, 15 tests and 8 mutants in one file.
>
> **Picture:** the working timetable on the wall.

```java
import java.util.*;                                                      // PriorityQueue, HashMap, ArrayList, Random ...
import java.util.concurrent.*;                                           // ExecutorService, CountDownLatch
import java.util.concurrent.atomic.*;                                    // AtomicInteger, AtomicLong
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.*;                                             // Supplier

public class JobSchedulerLld {
    // ---------- the vocabulary ----------
    enum State { WAITING, SCHEDULED, RUNNING, SUCCEEDED, DEAD, CANCELLED, SKIPPED }
    interface Task { boolean run(String id, int occurrence, int attempt); }   // true = success; false or an exception = failure
    interface Backoff { long delay(int failedAttempt); }                    // Strategy: how long to wait before the next try
    static Backoff exponential(long base, long cap) { return a -> Math.min(cap, base << Math.min(a - 1, 30)); } // base, 2 base, 4 base ... up to cap
    sealed interface Schedule permits Once, FixedRate, FixedDelay {}        // Strategy: when the next occurrence runs
    record Once() implements Schedule {}
    record FixedRate(long period, int times) implements Schedule {}        // planned at start + k x period; missed slots are skipped
    record FixedDelay(long delay, int times) implements Schedule {}        // the next one starts `delay` after the previous one finished
    record Spec(String id, int priority, long delay, Schedule schedule, int maxAttempts, Backoff backoff, List<String> deps, String key, long cost, Task task) {
        static Spec once(String id, int priority, long delay, List<String> deps, Task t) { return new Spec(id, priority, delay, new Once(), 3, exponential(100, 1_000), deps, null, 0, t); }
        Spec with(Schedule s, long cost) { return new Spec(id, priority, delay, s, maxAttempts, backoff, deps, key, cost, task); }
        Spec tries(int n) { return new Spec(id, priority, delay, schedule, n, backoff, deps, key, cost, task); }
        Spec key(String k) { return new Spec(id, priority, delay, schedule, maxAttempts, backoff, deps, k, cost, task); }
    }
    static final class Job {
        final Spec spec; final long seq; final Set<String> waitingOn = new HashSet<>(); final List<Job> dependents = new ArrayList<>();
        State state; long runAt, slot, startedAt; int attempt = 0, occurrence = 1, ticket = 0;
        Job(Spec s, long seq) { spec = s; this.seq = seq; }
        int times() { return spec.schedule() instanceof FixedRate r ? r.times() : spec.schedule() instanceof FixedDelay d ? d.times() : 1; }
    }
    record Entry(long runAt, int priority, long seq, Job job, int ticket) {}   // one queue entry; stale ones are skipped (lazy deletion)

    // ---------- the scheduler: every state change under one lock, tasks run outside it ----------
    static class Scheduler {
        final Map<String, Job> jobs = new HashMap<>(); final Map<String, Job> byKey = new HashMap<>();
        final PriorityQueue<Entry> queue = new PriorityQueue<>(order());
        final List<String> log = new ArrayList<>(); final ReentrantLock lock = new ReentrantLock();
        long now = 0, seq = 0; int open = 0;                                // open = jobs not yet in a final state

        Comparator<Entry> order() { return Comparator.comparingLong(Entry::runAt).thenComparing(Comparator.comparingInt(Entry::priority).reversed()).thenComparingLong(Entry::seq); }
        long retryDelay(Job j) { return j.spec.backoff().delay(j.attempt); }
        boolean mayRetry(Job j) { return j.attempt < j.spec.maxAttempts(); }
        boolean gateOnDeps() { return true; }
        boolean valid(Entry e) { return e.job().state == State.SCHEDULED && e.ticket() == e.job().ticket; }
        long nextFixedRate(Job j, long period) {                            // the next planned slot after the one that just ran
            long next = j.slot + period;
            if (next < now) { long k = (now - next + period - 1) / period; next += k * period; log.add(now + " " + j.spec.id() + " skipped " + k + " missed slot(s)"); }
            return next;
        }
        void skipDependents(Job j) {                                       // a dependency can never succeed: its dependents never run
            for (Job d : j.dependents) if (d.state == State.WAITING) { d.state = State.SKIPPED; open--; log.add(now + " " + d.spec.id() + " SKIPPED (needs " + j.spec.id() + ")"); skipDependents(d); }
        }

        String submit(Spec s) {
            lock.lock();
            try {
                if (s.key() != null && byKey.containsKey(s.key())) { Job old = byKey.get(s.key()); if (!terminal(old.state)) return old.spec.id(); } // dedupe while in flight
                if (jobs.containsKey(s.id())) throw new IllegalArgumentException("duplicate id " + s.id());
                if (!(s.schedule() instanceof Once) && !s.deps().isEmpty()) throw new IllegalArgumentException("recurring jobs can't have dependencies");
                if (s.maxAttempts() < 1) throw new IllegalArgumentException("maxAttempts < 1");
                Job j = new Job(s, ++seq); boolean doomed = false;
                for (String d : s.deps()) {
                    Job dj = jobs.get(d); if (dj == null) throw new IllegalArgumentException("unknown dependency " + d); // deps must exist first: no cycles possible
                    if (!gateOnDeps() || dj.state == State.SUCCEEDED) continue;
                    if (dj.state == State.DEAD || dj.state == State.CANCELLED || dj.state == State.SKIPPED) doomed = true;
                    else { j.waitingOn.add(d); dj.dependents.add(j); }
                }
                jobs.put(s.id(), j); if (s.key() != null) byKey.put(s.key(), j);
                j.runAt = j.slot = now + s.delay(); open++;
                if (doomed) { j.state = State.SKIPPED; open--; log.add(now + " " + s.id() + " SKIPPED (a dependency already failed)"); }
                else if (j.waitingOn.isEmpty()) enqueue(j); else j.state = State.WAITING;
                return s.id();
            } finally { lock.unlock(); }
        }
        static boolean terminal(State s) { return s == State.SUCCEEDED || s == State.DEAD || s == State.CANCELLED || s == State.SKIPPED; }
        void enqueue(Job j) { j.state = State.SCHEDULED; j.ticket++; queue.add(new Entry(j.runAt, j.spec.priority(), j.seq, j, j.ticket)); }

        boolean cancel(String id) {
            lock.lock();
            try {
                Job j = jobs.get(id); if (j == null || (j.state != State.SCHEDULED && j.state != State.WAITING)) return false; // running or finished: too late
                j.state = State.CANCELLED; open--; log.add(now + " " + id + " CANCELLED"); skipDependents(j); return true; // its queue entry is now stale
            } finally { lock.unlock(); }
        }

        Job claimDue(long until) {                                         // take the best due job and mark it RUNNING
            lock.lock();
            try {
                while (!queue.isEmpty() && !valid(queue.peek())) queue.poll();   // drop cancelled and superseded entries
                if (queue.isEmpty() || queue.peek().runAt() > until) return null;
                Entry e = queue.poll(); Job j = e.job(); now = Math.max(now, e.runAt());
                j.state = State.RUNNING; j.attempt++; j.startedAt = now; return j;
            } finally { lock.unlock(); }
        }
        void complete(Job j, boolean ok) {
            lock.lock();
            try {
                now = Math.max(now, j.startedAt + j.spec.cost());
                log.add(j.startedAt + " " + j.spec.id() + "#" + j.occurrence + " try " + j.attempt + (ok ? " ok" : " FAIL"));
                if (!ok && mayRetry(j)) { j.runAt = now + retryDelay(j); enqueue(j); return; }
                if (!ok && j.occurrence == j.times()) { j.state = State.DEAD; open--; log.add(now + " " + j.spec.id() + " DEAD after " + j.attempt + " tries"); skipDependents(j); return; }
                if (j.occurrence < j.times()) {                            // a recurring job: plan the next occurrence (a failed one is given up, the series goes on)
                    j.occurrence++; j.attempt = 0;
                    j.runAt = j.slot = j.spec.schedule() instanceof FixedRate r ? nextFixedRate(j, r.period()) : now + ((FixedDelay) j.spec.schedule()).delay();
                    enqueue(j); return;
                }
                j.state = State.SUCCEEDED; open--;
                for (Job d : j.dependents) {
                    d.waitingOn.remove(j.spec.id());
                    if (d.waitingOn.isEmpty() && d.state == State.WAITING) { d.runAt = Math.max(d.runAt, now); enqueue(d); }
                }
            } finally { lock.unlock(); }
        }
        static boolean runSafely(Job j) { try { return j.spec.task().run(j.spec.id(), j.occurrence, j.attempt); } catch (RuntimeException ex) { return false; } }
        void runUntil(long t) {                                            // single-threaded driver in virtual time
            for (Job j; (j = claimDue(t)) != null; ) complete(j, runSafely(j));
            lock.lock(); try { now = Math.max(now, t); } finally { lock.unlock(); }
        }
        State state(String id) { lock.lock(); try { return jobs.get(id).state; } finally { lock.unlock(); } }
    }

    // ---------- mutants: each breaks one rule ----------
    static class IgnoresPriority extends Scheduler { Comparator<Entry> order() { return Comparator.comparingLong(Entry::runAt).thenComparingLong(Entry::seq); } }
    static class NoBackoff extends Scheduler { long retryDelay(Job j) { return 0; } }
    static class OneTryTooMany extends Scheduler { boolean mayRetry(Job j) { return j.attempt <= j.spec.maxAttempts(); } }
    static class IgnoresDeps extends Scheduler { boolean gateOnDeps() { return false; } }
    static class NoCascade extends Scheduler { void skipDependents(Job j) {} }
    static class RateDrifts extends Scheduler { long nextFixedRate(Job j, long period) { return now + period; } }
    static class CatchUpBurst extends Scheduler { long nextFixedRate(Job j, long period) { return j.slot + period; } }
    static class RunsCancelled extends Scheduler { boolean valid(Entry e) { return e.ticket() == e.job().ticket && e.job().state != State.RUNNING; } }

    // ---------- a slow, obviously-right model: scan every job at every step ----------
    static final class MJob { String id; int prio, max, times, attempt, occ = 1; long seq, runAt, slot, cost, period, delay; char kind; List<String> deps; State st; }
    static boolean outcome(long seed, String id, int occ, int attempt) { return new Random(seed * 1_000_003L + id.hashCode() * 31L + occ * 7L + attempt).nextInt(10) >= 3; }
    static final class Model {
        final List<MJob> js = new ArrayList<>(); final List<String> log = new ArrayList<>(); long now = 0, seq = 0; final long seed;
        Model(long seed) { this.seed = seed; }
        MJob get(String id) { for (MJob m : js) if (m.id.equals(id)) return m; return null; }
        void settle() {                                                   // repeat until nothing changes: release or skip waiting jobs
            for (boolean ch = true; ch; ) { ch = false;
                for (MJob m : js) if (m.st == State.WAITING) {
                    boolean bad = false, all = true;
                    for (String d : m.deps) { State s = get(d).st; if (s == State.DEAD || s == State.CANCELLED || s == State.SKIPPED) bad = true; if (s != State.SUCCEEDED) all = false; }
                    if (bad) { m.st = State.SKIPPED; ch = true; } else if (all) { m.st = State.SCHEDULED; m.runAt = Math.max(m.runAt, now); ch = true; }
                }
            }
        }
        void submit(MJob m) { m.seq = ++seq; m.runAt = m.slot = now + m.delay; m.st = m.deps.isEmpty() ? State.SCHEDULED : State.WAITING; js.add(m); settle(); }
        void cancel(String id) { MJob m = get(id); if (m.st == State.SCHEDULED || m.st == State.WAITING) { m.st = State.CANCELLED; settle(); } }
        void runUntil(long t) {
            while (true) {
                MJob best = null;
                for (MJob m : js) if (m.st == State.SCHEDULED && m.runAt <= t && (best == null || m.runAt < best.runAt || m.runAt == best.runAt && (m.prio > best.prio || m.prio == best.prio && m.seq < best.seq))) best = m;
                if (best == null) break;
                MJob m = best; now = Math.max(now, m.runAt); long start = now; m.attempt++;
                boolean ok = outcome(seed, m.id, m.occ, m.attempt); now = start + m.cost;
                log.add(start + " " + m.id + "#" + m.occ + " try " + m.attempt + (ok ? " ok" : " FAIL"));
                if (!ok && m.attempt < m.max) { m.runAt = now + Math.min(1_000, 100L << (m.attempt - 1)); continue; }
                if (m.occ < m.times) {
                    m.occ++; m.attempt = 0;
                    if (m.kind == 'R') { long next = m.slot + m.period; while (next < now) next += m.period; m.slot = next; } else m.slot = now + m.delay;
                    m.runAt = m.slot; continue;
                }
                m.st = ok ? State.SUCCEEDED : State.DEAD; settle();
            }
            now = Math.max(now, t);
        }
    }
    static boolean randomRun(Supplier<Scheduler> mk, long seed) {
        Random r = new Random(seed); Scheduler s = mk.get(); Model m = new Model(seed); List<String> ids = new ArrayList<>(); long t = 0;
        for (int step = 0; step < 25; step++) {
            int what = r.nextInt(10);
            if (what < 5) {                                               // submit a job
                String id = "j" + ids.size(); int prio = r.nextInt(3), max = 1 + r.nextInt(3); long delay = r.nextInt(4) * 250L, cost = r.nextInt(3) * 400L;
                char kind = r.nextInt(4) == 0 ? 'R' : r.nextInt(5) == 0 ? 'D' : 'O'; int times = kind == 'O' ? 1 : 2 + r.nextInt(3); long per = 500 + r.nextInt(3) * 250L;
                List<String> deps = new ArrayList<>(); if (kind == 'O') for (String d : ids) if (r.nextInt(4) == 0 && deps.size() < 2) deps.add(d);
                Schedule sch = kind == 'R' ? new FixedRate(per, times) : kind == 'D' ? new FixedDelay(per, times) : new Once();
                long sd = seed; s.submit(new Spec(id, prio, delay, sch, max, exponential(100, 1_000), deps, null, cost, (x, occ, att) -> outcome(sd, x, occ, att)));
                MJob mj = new MJob(); mj.id = id; mj.prio = prio; mj.max = max; mj.times = times; mj.delay = kind == 'D' ? per : delay; mj.cost = cost; mj.period = per; mj.kind = kind; mj.deps = deps;
                if (kind == 'D') { mj.delay = delay; m.submit(mj); mj.delay = per; } else m.submit(mj);
                ids.add(id);
            } else if (what < 6 && !ids.isEmpty()) { String id = ids.get(r.nextInt(ids.size())); s.cancel(id); m.cancel(id); }
            else { t += r.nextInt(1_500); s.runUntil(t); m.runUntil(t); }
        }
        s.runUntil(Long.MAX_VALUE / 4); m.runUntil(Long.MAX_VALUE / 4);
        List<String> runs = new ArrayList<>(); for (String l : s.log) if (l.contains(" try ")) runs.add(l);
        if (!runs.equals(m.log)) return false;
        for (String id : ids) if (s.state(id) != m.get(id).st) return false;
        return true;
    }

    // ---------- tests ----------
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static Task okTask = (id, o, a) -> true, failTask = (id, o, a) -> false;
    static boolean suite(Supplier<Scheduler> mk, boolean verbose) {
        int p0 = passed, f0 = failed; quiet = !verbose;
        { Scheduler s = mk.get(); List<String> order = new ArrayList<>(); Task rec = (id, o, a) -> order.add(id);   // 1: same time: higher priority first, then submit order
          s.submit(Spec.once("low", 0, 100, List.of(), rec)); s.submit(Spec.once("high", 5, 100, List.of(), rec)); s.submit(Spec.once("early", 0, 50, List.of(), rec)); s.submit(Spec.once("high2", 5, 100, List.of(), rec));
          s.runUntil(1_000); check("time, then priority, then submit order", order.equals(List.of("early", "high", "high2", "low"))); }
        { Scheduler s = mk.get(); s.submit(Spec.once("a", 0, 500, List.of(), okTask));                  // 2: not before its time
          s.runUntil(499); boolean before = s.state("a") == State.SCHEDULED; s.runUntil(500); check("runs at runAt, not before", before && s.state("a") == State.SUCCEEDED); }
        { Scheduler s = mk.get(); s.submit(Spec.once("flaky", 0, 0, List.of(), (id, o, a) -> a >= 3));     // 3: retries with exponential backoff: 0, +100, +200
          s.runUntil(10_000); check("backoff 100 then 200", s.log.equals(List.of("0 flaky#1 try 1 FAIL", "100 flaky#1 try 2 FAIL", "300 flaky#1 try 3 ok")) && s.state("flaky") == State.SUCCEEDED); }
        { Scheduler s = mk.get(); s.submit(Spec.once("bad", 0, 0, List.of(), failTask).tries(3));          // 4: exactly maxAttempts tries, then DEAD
          s.runUntil(10_000); check("dead after 3 tries", s.state("bad") == State.DEAD && s.log.stream().filter(l -> l.contains(" try ")).count() == 3); }
        { Scheduler s = mk.get(); s.submit(Spec.once("boom", 0, 0, List.of(), (id, o, a) -> { throw new IllegalStateException("x"); }).tries(1)); // 5: an exception is a failure
          s.runUntil(10); check("exception = failure", s.state("boom") == State.DEAD); }
        { Scheduler s = mk.get(); List<String> order = new ArrayList<>(); Task rec = (id, o, a) -> order.add(id); // 6: dependencies run after their parents, even with higher priority
          s.submit(Spec.once("extract", 0, 100, List.of(), rec)); s.submit(Spec.once("load", 9, 0, List.of("extract"), rec));
          s.runUntil(50); boolean waiting = s.state("load") == State.WAITING; s.runUntil(1_000);
          check("dependency first", waiting && order.equals(List.of("extract", "load"))); }
        { Scheduler s = mk.get(); s.submit(Spec.once("bad", 0, 0, List.of(), failTask).tries(1));          // 7: a dead parent skips the whole chain
          s.submit(Spec.once("child", 0, 0, List.of("bad"), okTask)); s.submit(Spec.once("grandchild", 0, 0, List.of("child"), okTask));
          s.runUntil(100); check("cascade skip", s.state("child") == State.SKIPPED && s.state("grandchild") == State.SKIPPED && s.open == 0); }
        { Scheduler s = mk.get(); AtomicInteger runs = new AtomicInteger(); s.submit(Spec.once("x", 0, 100, List.of(), (id, o, a) -> runs.incrementAndGet() > 0)); // 8: cancel
          boolean c1 = s.cancel("x"); s.runUntil(1_000); check("cancelled never runs", c1 && runs.get() == 0 && s.state("x") == State.CANCELLED && !s.cancel("x")); }
        { Scheduler s = mk.get(); s.submit(Spec.once("beat", 0, 0, List.of(), okTask).with(new FixedRate(1_000, 4), 300)); // 9: fixed rate keeps the grid
          s.runUntil(10_000); check("fixed rate at 0, 1000, 2000, 3000", s.log.equals(List.of("0 beat#1 try 1 ok", "1000 beat#2 try 1 ok", "2000 beat#3 try 1 ok", "3000 beat#4 try 1 ok"))); }
        { Scheduler s = mk.get(); s.submit(Spec.once("slow", 0, 0, List.of(), okTask).with(new FixedRate(1_000, 3), 2_500)); // 10: a slow run skips missed slots
          s.runUntil(10_000); check("missed slots skipped", s.log.equals(List.of("0 slow#1 try 1 ok", "2500 slow skipped 2 missed slot(s)", "3000 slow#2 try 1 ok", "5500 slow skipped 2 missed slot(s)", "6000 slow#3 try 1 ok"))); }
        { Scheduler s = mk.get(); s.submit(Spec.once("gc", 0, 0, List.of(), okTask).with(new FixedDelay(1_000, 3), 500)); // 11: fixed delay counts from the end
          s.runUntil(10_000); check("fixed delay 0, 1500, 3000", s.log.equals(List.of("0 gc#1 try 1 ok", "1500 gc#2 try 1 ok", "3000 gc#3 try 1 ok"))); }
        { Scheduler s = mk.get(); String a = s.submit(Spec.once("mail-1", 0, 100, List.of(), okTask).key("order-42")); // 12: idempotency key while in flight
          String b = s.submit(Spec.once("mail-2", 0, 100, List.of(), okTask).key("order-42"));
          boolean badDep = false; try { s.submit(Spec.once("y", 0, 0, List.of("nope"), okTask)); } catch (IllegalArgumentException e) { badDep = true; }
          check("dedupe by key and unknown deps refused", a.equals("mail-1") && b.equals("mail-1") && s.jobs.size() == 1 && badDep); }
        boolean allRandom = true;                                          // 13: 2,000 random workloads against the model
        for (long seed = 0; seed < 2_000 && allRandom; seed++) allRandom = randomRun(mk, seed);
        check("2,000 random workloads match the model", allRandom);
        { Scheduler s = mk.get(); int n = 400; AtomicIntegerArray runs = new AtomicIntegerArray(n), done = new AtomicIntegerArray(n); AtomicBoolean orderOk = new AtomicBoolean(true); // 14: 8 workers
          for (int i = 0; i < n; i++) { int id = i; List<String> deps = i % 10 == 0 ? List.of() : List.of("t" + (i - 1));   // 40 chains of 10
            s.submit(new Spec("t" + i, i % 3, 0, new Once(), 5, exponential(1, 4), deps, null, 0, (x, o, a) -> {
                if (id % 10 != 0 && done.get(id - 1) == 0) orderOk.set(false);
                if (a == 1 && id % 7 == 0) return false;                     // some fail once and are retried
                if (runs.incrementAndGet(id) > 1) orderOk.set(false); done.set(id, 1); return true; })); }
          try (ExecutorService ex = Executors.newFixedThreadPool(8)) {
              long deadline = System.nanoTime() + 10_000_000_000L;          // a safety stop so a broken scheduler can't hang the test
              for (int w = 0; w < 8; w++) ex.submit(() -> { while (System.nanoTime() < deadline) { s.lock.lock(); int left = s.open; s.lock.unlock(); if (left == 0) return;
                  Job j = s.claimDue(Long.MAX_VALUE); if (j == null) { Thread.onSpinWait(); continue; } s.complete(j, Scheduler.runSafely(j)); } });
          }
          int total = 0; for (int i = 0; i < n; i++) total += runs.get(i);
          check("8 workers: each job succeeds once, parents first", orderOk.get() && total == n && s.open == 0); }
        { Scheduler s = mk.get(); CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1); // 15: the lock isn't held while a task runs
          s.submit(Spec.once("long", 0, 0, List.of(), (x, o, a) -> { inside.countDown(); try { release.await(); } catch (InterruptedException e) { return false; } return true; }));
          Thread worker = new Thread(() -> s.runUntil(0)); worker.start(); boolean free = false;
          try { inside.await(); free = s.lock.tryLock(1, TimeUnit.SECONDS); if (free) s.lock.unlock(); s.submit(Spec.once("other", 0, 0, List.of(), okTask)); release.countDown(); worker.join(); } catch (InterruptedException e) { }
          check("lock free while a task runs", free && s.state("long") == State.SUCCEEDED); }
        quiet = false;
        return failed - f0 == 0 && passed - p0 == 15;
    }

    public static void main(String[] args) {
        Scheduler s = new Scheduler();
        System.out.println("demo: a nightly pipeline plus recurring jobs on ONE worker, in virtual milliseconds");
        s.submit(Spec.once("extract", 1, 0, List.of(), (id, o, a) -> a >= 2));                       // fails once, then works
        s.submit(Spec.once("transform", 1, 0, List.of("extract"), okTask));
        s.submit(Spec.once("load", 1, 0, List.of("transform"), okTask));
        s.submit(Spec.once("charge", 5, 0, List.of(), failTask).tries(3));                           // always fails
        s.submit(Spec.once("receipt", 5, 0, List.of("charge"), okTask));
        s.submit(Spec.once("heartbeat", 0, 0, List.of(), okTask).with(new FixedRate(1_000, 4), 100));
        s.submit(Spec.once("report", 0, 0, List.of(), okTask).with(new FixedRate(1_000, 3), 1_500)); // slower than its period
        s.submit(Spec.once("cleanup", 0, 0, List.of(), okTask).with(new FixedDelay(1_000, 3), 300));
        s.submit(Spec.once("typo", 0, 5_000, List.of(), okTask)); s.cancel("typo");
        s.runUntil(20_000);
        s.log.forEach(l -> System.out.println("  " + l));
        System.out.print("  final:"); for (Job j : s.jobs.values().stream().sorted(Comparator.comparingLong(j -> j.seq)).toList()) System.out.print(" " + j.spec.id() + "=" + j.state); System.out.println();
        System.out.println("tests on the real design:");
        boolean ok = suite(Scheduler::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Supplier<Scheduler>> muts = new LinkedHashMap<>();
        muts.put("IgnoresPriority", IgnoresPriority::new); muts.put("NoBackoff", NoBackoff::new); muts.put("OneTryTooMany", OneTryTooMany::new); muts.put("IgnoresDeps", IgnoresDeps::new);
        muts.put("NoCascade", NoCascade::new); muts.put("RateDrifts", RateDrifts::new); muts.put("CatchUpBurst", CatchUpBurst::new); muts.put("RunsCancelled", RunsCancelled::new);
        int killed = 0;
        for (var m : muts.entrySet()) { int p = passed, fl = failed; boolean survived; try { survived = suite(m.getValue(), false); } catch (RuntimeException e) { survived = false; } int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++; System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)")); }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo: a nightly pipeline plus recurring jobs on ONE worker, in virtual milliseconds
  0 typo CANCELLED
  0 charge#1 try 1 FAIL
  0 extract#1 try 1 FAIL
  0 heartbeat#1 try 1 ok
  100 report#1 try 1 ok
  1600 report skipped 1 missed slot(s)
  1600 cleanup#1 try 1 ok
  1900 charge#1 try 2 FAIL
  1900 extract#1 try 2 ok
  1900 heartbeat#2 try 1 ok
  2000 transform#1 try 1 ok
  2000 load#1 try 1 ok
  2000 heartbeat#3 try 1 ok
  2100 report#2 try 1 ok
  3600 report skipped 1 missed slot(s)
  3600 charge#1 try 3 FAIL
  3600 charge DEAD after 3 tries
  3600 receipt SKIPPED (needs charge)
  3600 cleanup#2 try 1 ok
  3900 heartbeat#4 try 1 ok
  4000 report#3 try 1 ok
  5500 cleanup#3 try 1 ok
  final: extract=SUCCEEDED transform=SUCCEEDED load=SUCCEEDED charge=DEAD receipt=SKIPPED heartbeat=SUCCEEDED report=SUCCEEDED cleanup=SUCCEEDED typo=CANCELLED
tests on the real design:
  15 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  IgnoresPriority: killed (2 failing tests)
  NoBackoff: killed (2 failing tests)
  OneTryTooMany: killed (3 failing tests)
  IgnoresDeps: killed (4 failing tests)
  NoCascade: killed (2 failing tests)
  RateDrifts: killed (3 failing tests)
  CatchUpBurst: killed (2 failing tests)
  RunsCancelled: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the school bell.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `PriorityQueue` with a `Comparator` | a binary heap in an array; `add` puts the item at the end and swaps it up, `poll` moves the last item to the top and swaps it down | a sorted list with binary search and shifting | `add`/`poll` O(log n), `peek` O(1), `remove(x)` O(n) (why we use lazy deletion) |
| `Comparator.comparingLong(Entry::runAt).thenComparing(...reversed()).thenComparingLong(Entry::seq)` | builds `(a, b) -> { int c = Long.compare(a.runAt(), b.runAt()); if (c != 0) return c; c = Integer.compare(b.priority(), a.priority()); return c != 0 ? c : Long.compare(a.seq(), b.seq()); }` | that lambda written by hand | O(1) per compare |
| `sealed interface Schedule permits ...` + `instanceof FixedRate r` | the compiler knows the only three kinds; the pattern tests the type and binds `r` in one step | `if (s instanceof FixedRate) { FixedRate r = (FixedRate) s; ... }` | O(1) |
| `ReentrantLock` / `tryLock(1, SECONDS)` | a CAS on a state field; waiting threads are parked in a queue; `tryLock` with a timeout gives up instead of waiting forever | `synchronized` (no timeout possible) | uncontended: a few ns |
| `AtomicIntegerArray.incrementAndGet(i)` | a CAS loop on one array slot | `synchronized` around `a[i]++` | O(1) |
| `CountDownLatch` | a counter; `await` parks until it reaches 0 | a `wait`/`notifyAll` loop on a counter | O(1) |
| `ExecutorService` in try-with-resources | `close()` (JDK 19+) waits for submitted tasks to finish | `shutdown()` + `awaitTermination(...)` | — |
| `Thread.onSpinWait()` | a hint to the CPU that this is a busy-wait loop (on x86 a `PAUSE` instruction, as I know it) | an empty loop body | O(1) |
| `ScheduledThreadPoolExecutor` (not used, the library version) | a delay queue (a heap by time) and a pool of workers; `scheduleAtFixedRate` plans from the previous planned time, `scheduleWithFixedDelay` from the end of the run; as far as I know, if a fixed-rate run takes longer than the period, the next ones start late (never at the same time) and there is no built-in "skip missed" option | this design's `FixedRate` / `FixedDelay` | O(log n) per schedule |

Two things the design tests can't show, simulated (`SchedulerSims`): **why retries need jitter**, and **why one worker is not enough** when a slow job shares it with a fast one:

```java
import java.util.*;                                                      // PriorityQueue, Random, TreeMap

public class SchedulerSims {
    // Part 1: 1,000 clients fail at t = 0; the server is down until 5 s and then serves 200 requests per 100 ms.
    // Requests beyond that fail (overload) and are retried by each client's policy. Who recovers fastest?
    interface Policy { long delay(int failedAttempt, Random r); }
    static void storm(String name, Policy p) {
        Random r = new Random(7); PriorityQueue<long[]> q = new PriorityQueue<>(Comparator.comparingLong(x -> x[0])); // {time, client, attempt}
        for (int c = 0; c < 1_000; c++) q.add(new long[]{0, c, 1});
        TreeMap<Long, Integer> perBucket = new TreeMap<>(); long attempts = 0, lastOk = 0, rejected = 0; int done = 0;
        while (!q.isEmpty()) {
            long[] e = q.poll(); long bucket = e[0] / 100; attempts++;
            int used = perBucket.merge(bucket, 1, Integer::sum);
            if (e[0] >= 5_000 && used <= 200) { done++; lastOk = Math.max(lastOk, e[0]); continue; }  // served
            if (e[0] >= 5_000) rejected++;                                                     // the server was up but overloaded
            q.add(new long[]{e[0] + p.delay((int) e[2], r), e[1], e[2] + 1});                  // failed: retry later
        }
        int peak = perBucket.tailMap(50L).values().stream().mapToInt(Integer::intValue).max().orElse(0);   // buckets from 5,000 ms on
        System.out.printf("  %-27s all %,d served by %,6d ms; %,5d attempts in all; after recovery: %,4d rejected, peak %,4d requests in one 100 ms%n", name, done, lastOk, attempts, rejected, peak);
    }
    // Part 2: one heartbeat every 100 ms (10 ms of work) and one report every 1,000 ms (1,500 ms of work), fixed rate, for 60 s.
    static void pool(int workers) {
        long[] free = new long[workers]; PriorityQueue<long[]> q = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1])); // {slot, kind}
        q.add(new long[]{0, 0}); q.add(new long[]{0, 1});
        long lateSum = 0, lateMax = 0, beats = 0, skipped = 0;
        while (!q.isEmpty()) {
            long[] e = q.poll(); if (e[0] >= 60_000) continue;
            int w = 0; for (int i = 1; i < workers; i++) if (free[i] < free[w]) w = i;         // the worker that is free first
            long start = Math.max(e[0], free[w]), cost = e[1] == 0 ? 10 : 1_500, period = e[1] == 0 ? 100 : 1_000; free[w] = start + cost;
            if (e[1] == 0) { long late = start - e[0]; lateSum += late; lateMax = Math.max(lateMax, late); beats++; }
            long next = e[0] + period; while (next < free[w]) { next += period; if (e[1] == 0) skipped++; }  // skip missed slots
            q.add(new long[]{next, e[1]});
        }
        System.out.printf("  %d worker(s): heartbeats run %,d of 600, skipped %,d, lateness avg %,d ms, max %,d ms%n", workers, beats, skipped, lateSum / beats, lateMax);
    }
    public static void main(String[] args) {
        System.out.println("retry storm (1,000 clients, server back at 5,000 ms, 200 requests per 100 ms):");
        storm("fixed 1,000 ms", (a, r) -> 1_000);
        storm("exponential 100 ms x 2^n", (a, r) -> Math.min(10_000, 100L << Math.min(a - 1, 20)));
        storm("exponential + full jitter", (a, r) -> 1 + (long) (r.nextDouble() * Math.min(10_000, 100L << Math.min(a - 1, 20))));
        System.out.println("head-of-line blocking (heartbeat 100 ms / 10 ms work, report 1,000 ms / 1,500 ms work, 60 s):");
        pool(1); pool(2); pool(4);
    }
}
```

Real output (JDK 21):

```text
retry storm (1,000 clients, server back at 5,000 ms, 200 requests per 100 ms):
  fixed 1,000 ms              all 1,000 served by  9,000 ms; 8,000 attempts in all; after recovery: 2,000 rejected, peak 1,000 requests in one 100 ms
  exponential 100 ms x 2^n    all 1,000 served by 42,700 ms; 9,000 attempts in all; after recovery: 2,000 rejected, peak 1,000 requests in one 100 ms
  exponential + full jitter   all 1,000 served by 14,636 ms; 8,308 attempts in all; after recovery:    0 rejected, peak   29 requests in one 100 ms
head-of-line blocking (heartbeat 100 ms / 10 ms work, report 1,000 ms / 1,500 ms work, 60 s):
  1 worker(s): heartbeats run 180 of 600, skipped 420, lateness avg 235 ms, max 1,410 ms
  2 worker(s): heartbeats run 600 of 600, skipped 0, lateness avg 0 ms, max 0 ms
  4 worker(s): heartbeats run 600 of 600, skipped 0, lateness avg 0 ms, max 0 ms
```

What it shows:
- **Retry storm.** With a fixed wait or a plain exponential wait, all 1,000 clients stay in step: they hit the recovering server **1,000 at a time**, 2,000 requests are rejected after it is already back, and plain exponential is the slowest (the last group waits until 42.7 s, because the waits have grown long by then). With **full jitter** (`random(0, exponential)`), the peak after recovery is 29 requests per 100 ms and nothing is rejected; it finishes later than fixed 1 s here, but it never overloads the server, which is what matters when the server is fragile. (A smaller cap or "decorrelated jitter" finishes sooner; the point is breaking the lockstep.)
- **Head-of-line blocking.** With one worker, the 1,500 ms report takes the only worker, so 420 of 600 heartbeats are skipped and the rest are up to 1.4 s late. A second worker removes the problem completely. Real schedulers separate slow and fast jobs into **different pools or queues** for the same reason.

## 9. Dry run of the demo
> **In one line:** follow the demo's log by hand; one worker, tasks take their `cost` in virtual ms.
>
> **Picture:** the monitor ticking the timetable minute by minute.

Jobs: `extract` (p1, fails once) → `transform` → `load`; `charge` (p5, always fails, 3 tries) → `receipt`; `heartbeat` fixed rate 1,000 × 4 (100 ms of work); `report` fixed rate 1,000 × 3 (1,500 ms of work); `cleanup` fixed delay 1,000 × 3 (300 ms); `typo` cancelled at once.

| Start | Job | Why it is next | After it |
|---|---|---|---|
| 0 | charge try 1 FAIL | all at 0; priority 5 is highest | retry at 0 + 100 = 100 |
| 0 | extract try 1 FAIL | priority 1 | retry at 100 |
| 0 | heartbeat #1 | priority 0, submitted before report | clock 100; next slot 1,000 |
| 100 | report #1 | its runAt 0 is earlier than the retries' 100 | clock 1,600; slot 1,000 already passed → skip 1, next 2,000 |
| 1,600 | cleanup #1 | runAt 0 | clock 1,900; next = end + 1,000 = 2,900 |
| 1,900 | charge try 2 FAIL | runAt 100, p5 | retry at 1,900 + 200 = 2,100 |
| 1,900 | extract try 2 ok | runAt 100, p1 | transform released at 1,900 |
| 1,900 | heartbeat #2 | runAt 1,000 | clock 2,000; next 2,000 (not missed: equal to now) |
| 2,000 | transform, load, heartbeat #3 | transform 1,900; then at 2,000: load (p1) before heartbeat (p0, seq 6) and report (seq 7) | — |
| 2,100 | report #2 | runAt 2,000 | clock 3,600; skip 1 (3,000), next 4,000 |
| 3,600 | charge try 3 FAIL | runAt 2,100 | **DEAD** → receipt **SKIPPED** |
| 3,600 | cleanup #2, heartbeat #4, report #3, cleanup #3 | in runAt order 2,900, 3,000, 4,000, 4,900 | all final |

The single worker is the reason heartbeats and the cleanup start late: that is §8's head-of-line blocking in miniature.

## 10. Concurrency
> **In one line:** short critical sections, a single claim per attempt, and nothing slow inside the lock.
>
> **Picture:** one monitor holds the timetable; teachers come to the desk, take a card, and teach in their own room.

- Test 14: **8 worker threads** run 400 jobs in 40 chains of 10 (every 7th fails once and is retried). Each job succeeds exactly once and never before its parent.
- `claimDue` changes the state to RUNNING under the lock, so two workers can't take the same attempt; a stale entry (cancelled, re-planned) is skipped inside the same lock.
- The task runs **outside** the lock (test 15 proves another thread can take the lock while a task is blocked).
- Idle workers spin here (`onSpinWait`) to keep the code short; a real pool waits on a `Condition` signalled by `submit`/`complete`, with `awaitNanos(untilNextRunAt)` so it wakes exactly when the head job becomes due.
- Across machines: store jobs in a table and claim with `UPDATE jobs SET state='RUNNING', owner=?, lease_until=? WHERE id=? AND state='SCHEDULED'` (or `SELECT ... FOR UPDATE SKIP LOCKED`); a worker that dies loses its **lease**, and the job is retried. That makes execution **at least once**, so tasks must be idempotent.

## 11. Extensibility: likely follow-ups
> **In one line:** where each new rule plugs in.
>
> **Picture:** spare hooks on the timetable board.

| Follow-up | Change |
|---|---|
| Cron expressions ("every weekday at 9:00") | a `CronSchedule` that computes the next time after a given time; same place as `FixedRate` |
| Timeouts | the worker runs the task in a `Future` and calls `get(timeout)`; on timeout it reports failure (and interrupts the task) |
| Persistence and restarts | a jobs table with state, run_at, attempt, lease; on start, load SCHEDULED and expired-lease RUNNING jobs |
| Many machines | lease-based claiming (§10), or one leader that hands out work; partition jobs by id hash for scale |
| Rate limits per job type | a token bucket ([Day 11](day-11-rate-limiter.md)) checked in `claimDue`; if empty, re-plan the job a little later |
| Separate pools | one queue per pool (slow, fast, critical); each worker group claims from its own queue |
| Pause / resume a series | a PAUSED state that `claimDue` skips; resume re-plans from the next slot |
| A dead-letter view | keep DEAD jobs with their last error; a "retry now" button resets the attempt count |
| Misfire policy (like Quartz, as I know it) | a policy per job: skip missed slots (here), run once now, or run all missed |

## 12. Common mistakes
> **In one line:** the ways schedulers go wrong.
>
> **Picture:** the school's complaint box.

1. **Ignoring priority among due jobs.** Urgent work waits behind batch work (mutant `IgnoresPriority`).
2. **Retrying immediately.** A failing dependency gets hammered; use backoff (mutant `NoBackoff`) and jitter.
3. **Off-by-one in attempts.** "3 tries" must mean 3 runs, not 4 (mutant `OneTryTooMany`).
4. **Starting a job before its parents finished** (mutant `IgnoresDeps`).
5. **Forgetting the dependents of a dead job.** They wait forever and "all done" never comes (mutant `NoCascade`).
6. **Planning fixed-rate runs from the finish time.** The grid drifts later every run (mutant `RateDrifts`).
7. **Running every missed slot after a delay.** A burst of identical runs (mutant `CatchUpBurst`).
8. **Cancel that only flips a flag nobody checks.** The cancelled job runs anyway (mutant `RunsCancelled`).
9. **Holding the lock while the task runs.** One slow task freezes the whole scheduler.
10. **Assuming exactly-once.** A crash after the work but before `complete` runs it again; make tasks idempotent.
11. **`Thread.sleep` in tests.** Slow and flaky; use a virtual clock.

## 13. Every-corner checklist
> **In one line:** the questions to answer before saying "done".
>
> **Picture:** the monitor's checklist before the bell.

- Two jobs due at the same time with the same priority; a job due exactly at `until`.
- A task that throws; one that fails on every try; `maxAttempts` = 1.
- A dependency on an unknown id, on a job already SUCCEEDED, on a job already DEAD.
- Cancel before start, while running (refused), after finishing (refused), twice.
- Fixed rate when the run is shorter, equal to and longer than the period; fixed delay with zero work.
- The same idempotency key while in flight and after the first job finished.
- Many workers; an empty queue; a queue whose head is far in the future.
- What happens on restart, and who runs a job whose worker died?

## 14. Interview questions with answers
> **In one line:** short answers that show you've thought it through.
>
> **Picture:** the whiteboard round.

1. **Which data structure holds the jobs?** A min-heap (`PriorityQueue`) by (runAt, −priority, seq); the head is the next job, O(log n) per change.
2. **How do you cancel in a heap?** Lazy deletion: mark the job and ignore its entry when it reaches the top; a ticket number makes re-planned entries stale too.
3. **Fixed rate vs fixed delay?** Fixed rate keeps a grid (start + k × period) and must decide what to do with missed slots; fixed delay waits d after each finish and never overlaps or bursts.
4. **How do retries work?** After a failure: if attempts remain, re-plan at now + backoff(attempt); otherwise DEAD. Exponential backoff with jitter avoids retry storms.
5. **How do you run dependencies?** Each job has a set of parents it waits on; when a parent succeeds it removes itself and releases the child when the set is empty; when a parent dies, children are SKIPPED recursively.
6. **How do you prevent cycles?** Require parents to exist at submit time (a DAG by construction), or run a topological sort (Kahn's algorithm) on the batch and refuse it if not all nodes are emitted.
7. **Which patterns?** Strategy (backoff, schedule), State (the job states), Command (the task object), Observer if you add notifications.
8. **How do workers avoid running the same job twice?** Claiming changes the state to RUNNING under the lock (in a database: a conditional update or `SKIP LOCKED`).
9. **Why not hold the lock during the task?** It serialises everything behind the slowest task; only state changes need the lock.
10. **Exactly once?** Not across crashes: you get at least once with leases; make tasks idempotent (idempotency keys, upserts).
11. **How do you test time?** A virtual clock moved by the scheduler or the test; never `sleep`.
12. **How do you scale?** Partition jobs by id; each partition has one owner or lease-based claiming; separate pools for slow and fast jobs.

## 15. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **A nightly job ran twice after a deploy.** The old and new instances both claimed it. Use a lease with a conditional update so only one claim succeeds, and make the job idempotent.
2. **After a 10-minute outage of the payments API, it fell over again the moment it came back.** All clients retried in step. Add jitter and a cap; consider a circuit breaker.
3. **Heartbeats were late every evening at 6.** The daily report shares their worker pool. Give slow jobs their own pool.
4. **A recurring job ran 30 times in a row after the laptop woke from sleep.** Catch-up of missed slots; choose "skip missed" (or "run once") as the misfire policy.
5. **A pipeline never finishes; one step is stuck in WAITING.** Its parent died but the child was not skipped; cascade skips and an alert on DEAD jobs.
6. **Users double-click "send invoice" and get two emails.** Submit with an idempotency key such as `invoice-42`.
7. **The scheduler is slow with 5 million cancelled jobs in the heap.** Lazy deletion leaves garbage; rebuild the heap when stale entries exceed half of it, or use an indexed heap with O(log n) removal.
8. **A job that runs every hour drifted to 10 past the hour over a week.** It was planned from the finish time; plan from the slot.

## 16. Quick revision
> **In one line:** the scheduler on one card.
>
> **Picture:** the sticky note on the monitor's desk.

- Heap by (runAt, −priority, seq); claim under the lock, run outside it, complete under the lock.
- Fail → retry at now + backoff(attempt) while attempts < max, else DEAD; add jitter for many clients.
- Dependencies: a DAG by construction; release when all parents succeed; skip the subtree when one dies.
- Fixed rate: next = slot + period, skip missed slots; fixed delay: next = end + delay.
- Cancel by lazy deletion; idempotency keys stop duplicate submits.
- At least once across crashes → idempotent tasks; virtual time in tests.
