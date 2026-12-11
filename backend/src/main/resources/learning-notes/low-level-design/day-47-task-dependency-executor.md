# Day 47: Design a Task Dependency Executor (the core of a build tool like make or Gradle, or of a CI pipeline: tasks with dependencies, refused up front when a name is unknown or a cycle means some tasks could never start; a fixed number of workers that start the longest remaining chain first; retries, and everything downstream skipped when a task finally fails; cached tasks that are up to date unless a dependency ran; a model on 2,000 random graphs; 8 mutants; and real threads where counting down "dependencies left" with a plain int lost up to 8,692 of 10,000 tasks, while an atomic countdown ran every task exactly once)

**Goal:** design the engine that runs a graph of tasks: `compile` needs `codegen`, `test` needs `compile`, `package` needs `test` and `integration-test`, while `docs` and `lint` can run any time. Interviewers ask it as "design a build system", "design a CI pipeline runner", "design a workflow engine", or "schedule jobs with dependencies". The questions that sink candidates: **how do you detect a cycle and report it usefully**, **when exactly does a dependent become ready**, what happens **downstream of a failure**, how **incremental builds** decide what to skip, and how the countdown stays correct **when many workers finish at once**.

**Run:** `java TaskGraphLld.java` on JDK 21 (about 1–2 s) and `java DagRace.java` (about 1–2 s; its numbers change every run). **Practice set:** [Day 47 practice problems](day-47-practice-problems.md). Related: [Day 26 job scheduler](day-26-job-scheduler.md) (time-based jobs), [Day 5 concurrency](day-05-concurrency-in-lld.md), [Day 41 connection pool](day-41-connection-pool.md) (a fixed number of workers); system design [Day 19 distributed job scheduler](../system-design/day-19-distributed-job-scheduler.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `TaskGraphLld` was run 6 more times with identical output (md5 `f78b823a…` each time: 12/12 tests passed, all 8 mutants killed). It uses simulated time units, not real time, so it's deterministic. `DagRace` uses real threads; its ranges come from 7 runs. How real build tools behave is described as I know it, not run.

**Three things learned while building it:**
- **One of my own test expectations was wrong, and the scheduler was right.** I expected a 1-unit task to run before a 2-unit one on a single worker; the critical-path rule started the longer one first, as designed. The test was rewritten (§9), and it now catches the `WorkerLeak` mutant it was meant for.
- **Skipping cycle detection didn't just leave tasks waiting; it crashed.** The `CycleMiss` mutant hit a `StackOverflowError` while computing critical-path priorities, which recurse along the graph. Validation must come before anything walks the graph.
- **The unsafe countdown lost thousands of tasks, but not every time.** With a plain `int[]`, two workers finishing dependencies of the same task at the same moment can both read 2 and both write 1, so the task never starts, and nothing after it does either: 0–8,692 tasks never ran. In 1 of 7 runs it lost none, so a passing race test proved nothing.

---

## 1. Words you need today
> **In one line:** the vocabulary of dependency graphs.
>
> **Picture:** a recipe: you can't ice the cake before it's baked, but you can whip the cream while it's in the oven.

| Word | Meaning |
|---|---|
| Task | a unit of work with a name, a duration and the names of the tasks it needs |
| Dependency | "B needs A": A must finish successfully before B starts |
| Dependent | the other direction: B is a dependent of A |
| DAG | a directed graph without cycles; a valid build graph is one |
| Topological order | an order where every task comes after all its dependencies |
| Kahn's algorithm | repeatedly take a task with no unfinished dependencies; what's never taken waits on a cycle |
| In-degree / countdown | how many dependencies a task still waits for |
| Critical path | the longest chain of work from a task to the end; it bounds the total time |
| Makespan | the time from the first start to the last finish |
| Up to date | a cached task whose inputs didn't change: it doesn't need to run |
| Skipped | not run because something it needs failed |

## 2. Requirements
> **In one line:** run everything that can run, as early as possible, never before its dependencies, and explain what didn't run.
>
> **Picture:** the kitchen's rules for a busy evening.

**Functional:**
- Add tasks with dependencies, a duration, and whether they are cached.
- Refuse the graph before running if a dependency name is unknown (`ERR unknown dependency X of Y`) or a cycle means some tasks could never start (`ERR cycle: N tasks can never start: …`, naming them all).
- Run with W workers: a task becomes ready when **all its dependencies finished successfully** (or are up to date); ready tasks start on free workers, the longest remaining chain first, then by name.
- Retry a failing task up to R times; when it finally fails, mark everything downstream SKIPPED and keep running everything else.
- A cached task is UP_TO_DATE (no worker, no time) unless one of its dependencies actually ran in this build.
- Report each task's status, start, end and attempts, and the makespan.

**Non-functional:**
- Deterministic results (tests and builds that can be reproduced).
- Correct with real worker threads finishing at the same moment (§10).

**Out of scope (say so):** computing whether inputs changed (hashing files), distributed workers, remote caches.

## 3. Entities and responsibilities
> **In one line:** a task description, an executor that validates, plans and runs, and a report.
>
> **Picture:** recipe cards, the head chef, and the order board.

| Class | Responsibility |
|---|---|
| `Task` | name, duration, dependency names, how many attempts fail (tests only), cached or not |
| `Executor` | holds the tasks; `validate`, priorities, the run loop, release, skip, up-to-date checks |
| `Status` | PENDING, UP_TO_DATE, DONE, FAILED, SKIPPED |
| `model` (tests only) | the same rules, simulated one time unit at a time with arrays, written differently |
| Mutants (tests only) | subclasses that each break one rule through one hook |

## 4. The flow of a run
> **In one line:** validate, compute priorities, then loop: settle up-to-date tasks, start ready ones, advance to the next finish.
>
> **Picture:** the head chef's routine, repeated until the board is clear.

```text
 run()
   validate: unknown names? ── yes ─► ERR unknown dependency
             Kahn's algorithm leaves tasks? ── yes ─► ERR cycle: N tasks can never start
   countdown[t] = number of dependencies; ready = tasks with countdown 0
   loop:
     settle: a ready cached task whose dependencies didn't run ─► UP_TO_DATE, release its dependents
     while a worker is free: start the ready task with the longest chain (then by name)
     nothing running? ─► stop
     now = the next finish time; for each task finishing now:
        failed attempt ── attempts left ─► back to ready
                      └── none left ─► FAILED, all dependents (transitively) ─► SKIPPED
        success ─► DONE, release: countdown[d]--, when 0 ─► ready
```

## 5. APIs
> **In one line:** add tasks, run, read the report.
>
> **Picture:** the order board after service.

| Call | Result |
|---|---|
| `new Executor(workers, retries)` | an empty graph |
| `add(new Task(name, duration, failures, cached, deps…))` | one task |
| `run()` | `name STATUS start-end xAttempts, … \| makespan M`, or an `ERR …` line |

## 6. The key design decisions
> **In one line:** validate first, release on finish, prioritise the critical path, contain failures, and propagate "dirty".
>
> **Picture:** the head chef's rules, each with its reason.

| # | Decision | Why |
|---|---|---|
| 1 | Refuse unknown dependency names | a typo (`lbi` for `lib`) must not make `app` run without its library (`UnknownDepIgnored`) |
| 2 | Detect cycles with Kahn's algorithm before running, and name every stuck task | otherwise those tasks wait forever, or the priority calculation recurses forever (`CycleMiss` crashed) |
| 3 | Release dependents when a task **finishes**, not when it starts | a test must not start while its code is still compiling (`StartOnStart`) |
| 4 | Skip everything downstream of a final failure, transitively | otherwise grandchildren wait forever and the build never ends cleanly (`SkipDirectOnly`) |
| 5 | Retries means extra attempts: R retries = R + 1 attempts | an off-by-one fails builds that were promised one more try (`RetryOffByOne`) |
| 6 | Up to date only if no dependency ran | a fresh `codegen` makes the cached `compile` stale (`StaleCache`) |
| 7 | Free the worker on every outcome, including failure | a leaked worker shrinks the pool for the rest of the build (`WorkerLeak`) |
| 8 | Start the longest remaining chain first | it shortens the makespan; starting by name left the long chain for last (`NameOrder`) |

## 7. The full program
> **In one line:** the executor, its 8 mutants, the model, 12 tests and the kill table, in one file.
>
> **Picture:** the whole kitchen handbook with its exam.

```java
import java.util.*;

public class TaskGraphLld {                                                     // a build-tool task executor: dependencies, workers, retries, skips, up-to-date checks
    enum Status { PENDING, UP_TO_DATE, DONE, FAILED, SKIPPED }

    static class Task {
        final String name; final int duration; final List<String> deps; final int failures; final boolean cached;
        Task(String name, int duration, int failures, boolean cached, String... deps) { this.name = name; this.duration = duration; this.failures = failures; this.cached = cached; this.deps = List.of(deps); }
    }

    static class Executor {
        final Map<String, Task> tasks = new TreeMap<>();
        final int workers, maxRetries;
        Executor(int workers, int maxRetries) { this.workers = workers; this.maxRetries = maxRetries; }
        void add(Task t) { tasks.put(t.name, t); }

        // hooks: each mutant breaks exactly one
        boolean checkUnknownDeps() { return true; }
        boolean detectCycles() { return true; }
        boolean releaseOnFinish() { return true; }                               // dependents wait for the finish, not the start
        boolean skipTransitively() { return true; }
        int attemptsAllowed() { return maxRetries + 1; }
        boolean dirtyPropagates() { return true; }                               // a task whose dependency ran must run too
        boolean freeWorkerOnFailure() { return true; }
        boolean criticalPathFirst() { return true; }

        final Map<String, Status> status = new TreeMap<>();
        final Map<String, Integer> start = new HashMap<>(), end = new HashMap<>(), attempts = new HashMap<>(), remaining = new HashMap<>();
        final Map<String, List<String>> dependents = new HashMap<>();
        final Map<String, Integer> prio = new HashMap<>();
        final Set<String> ran = new HashSet<>();                                 // tasks that actually executed (not up to date)

        String validate() {
            if (checkUnknownDeps()) for (Task t : tasks.values()) for (String d : t.deps) if (!tasks.containsKey(d)) return "ERR unknown dependency " + d + " of " + t.name;
            if (detectCycles()) {                                                // Kahn: whatever never reaches 0 waits on a cycle
                Map<String, Integer> indeg = new HashMap<>(); Deque<String> q = new ArrayDeque<>();
                for (Task t : tasks.values()) { int n = 0; for (String d : t.deps) if (tasks.containsKey(d)) n++; indeg.put(t.name, n); if (n == 0) q.add(t.name); }
                Map<String, List<String>> out = new HashMap<>(); for (Task t : tasks.values()) for (String d : t.deps) out.computeIfAbsent(d, k -> new ArrayList<>()).add(t.name);
                int seen = 0; while (!q.isEmpty()) { String x = q.poll(); seen++; for (String y : out.getOrDefault(x, List.of())) if (indeg.merge(y, -1, Integer::sum) == 0) q.add(y); }
                if (seen < tasks.size()) { List<String> stuck = new ArrayList<>(); for (var e : indeg.entrySet()) if (e.getValue() > 0) stuck.add(e.getKey()); Collections.sort(stuck);
                    return "ERR cycle: " + stuck.size() + " tasks can never start: " + String.join(", ", stuck); }
            }
            return null;
        }

        int priority(String n) {                                                 // the longest chain of work from this task to the end, its own duration included
            Integer p = prio.get(n); if (p != null) return p;
            int best = 0; for (String d : dependents.getOrDefault(n, List.of())) best = Math.max(best, priority(d));
            p = tasks.get(n).duration + best; prio.put(n, p); return p;
        }

        String run() {
            String err = validate(); if (err != null) return err;
            for (Task t : tasks.values()) { status.put(t.name, Status.PENDING); attempts.put(t.name, 0); int n = 0;
                for (String d : t.deps) if (tasks.containsKey(d)) { dependents.computeIfAbsent(d, k -> new ArrayList<>()).add(t.name); n++; }
                remaining.put(t.name, n); }
            Comparator<String> order = criticalPathFirst() ? Comparator.comparingInt((String n) -> -priority(n)).thenComparing(n -> n) : Comparator.naturalOrder();
            TreeSet<String> ready = new TreeSet<>(order);
            PriorityQueue<String[]> running = new PriorityQueue<>((a, b) -> a[1].equals(b[1]) ? a[0].compareTo(b[0]) : Integer.compare(Integer.parseInt(a[1]), Integer.parseInt(b[1])));
            for (Task t : tasks.values()) if (remaining.get(t.name) == 0) ready.add(t.name);
            int now = 0, busy = 0, leaked = 0;
            while (true) {
                settleUpToDate(ready);
                while (!ready.isEmpty() && busy + leaked < workers) {            // start as many as there are free workers, most urgent first
                    String n = ready.pollFirst(); busy++;
                    attempts.merge(n, 1, Integer::sum); if (!start.containsKey(n)) start.put(n, now);
                    running.add(new String[]{n, String.valueOf(now + tasks.get(n).duration)});
                    if (!releaseOnFinish() && attempts.get(n) == 1) release(n, ready);
                }
                if (running.isEmpty()) break;
                now = Integer.parseInt(running.peek()[1]);
                while (!running.isEmpty() && Integer.parseInt(running.peek()[1]) == now) {
                    String n = running.poll()[0]; Task t = tasks.get(n); busy--;
                    if (attempts.get(n) <= t.failures) {                          // this attempt failed
                        if (attempts.get(n) < attemptsAllowed()) { ready.add(n); continue; }
                        status.put(n, Status.FAILED); end.put(n, now); ran.add(n);
                        if (!freeWorkerOnFailure()) leaked++;
                        skipDependents(n, ready);
                    } else { status.put(n, Status.DONE); end.put(n, now); ran.add(n); if (releaseOnFinish()) release(n, ready); }
                }
            }
            StringJoiner out = new StringJoiner(", "); int makespan = 0;
            for (String n : status.keySet()) {
                Status s = status.get(n); String x = n + " " + s;
                if (s == Status.DONE || s == Status.FAILED) { x += " " + start.get(n) + "-" + end.get(n) + " x" + attempts.get(n); makespan = Math.max(makespan, end.get(n)); }
                out.add(x);
            }
            return out + " | makespan " + makespan;
        }

        void release(String n, TreeSet<String> ready) {
            for (String d : dependents.getOrDefault(n, List.of())) if (remaining.merge(d, -1, Integer::sum) == 0 && status.get(d) == Status.PENDING) ready.add(d);
        }
        void skipDependents(String n, TreeSet<String> ready) {
            Deque<String> q = new ArrayDeque<>(dependents.getOrDefault(n, List.of()));
            while (!q.isEmpty()) { String d = q.poll(); if (status.get(d) != Status.PENDING) continue; status.put(d, Status.SKIPPED); ready.remove(d);
                if (skipTransitively()) q.addAll(dependents.getOrDefault(d, List.of())); }
        }
        void settleUpToDate(TreeSet<String> ready) {                             // cached tasks whose dependencies didn't run finish at once, without a worker
            boolean changed = true;
            while (changed) { changed = false;
                for (String n : new ArrayList<>(ready)) { Task t = tasks.get(n); if (!t.cached || attempts.get(n) > 0) continue;
                    boolean depRan = false; for (String d : t.deps) if (ran.contains(d)) depRan = true;
                    if (dirtyPropagates() && depRan) continue;
                    ready.remove(n); status.put(n, Status.UP_TO_DATE); release(n, ready); changed = true; } }
        }
    }

    static class UnknownDepIgnored extends Executor { UnknownDepIgnored(int w, int r) { super(w, r); } boolean checkUnknownDeps() { return false; } }
    static class CycleMiss extends Executor { CycleMiss(int w, int r) { super(w, r); } boolean detectCycles() { return false; } }
    static class StartOnStart extends Executor { StartOnStart(int w, int r) { super(w, r); } boolean releaseOnFinish() { return false; } }
    static class SkipDirectOnly extends Executor { SkipDirectOnly(int w, int r) { super(w, r); } boolean skipTransitively() { return false; } }
    static class RetryOffByOne extends Executor { RetryOffByOne(int w, int r) { super(w, r); } int attemptsAllowed() { return maxRetries; } }
    static class StaleCache extends Executor { StaleCache(int w, int r) { super(w, r); } boolean dirtyPropagates() { return false; } }
    static class WorkerLeak extends Executor { WorkerLeak(int w, int r) { super(w, r); } boolean freeWorkerOnFailure() { return false; } }
    static class NameOrder extends Executor { NameOrder(int w, int r) { super(w, r); } boolean criticalPathFirst() { return false; } }
    interface Factory { Executor make(int workers, int retries); }

    // the model: the same rules, simulated one time unit at a time with plain arrays and fixpoints
    static String model(List<Task> list, int workers, int maxRetries) {
        int n = list.size(); String[] name = new String[n]; Map<String, Integer> id = new HashMap<>();
        List<Task> ts = new ArrayList<>(list); ts.sort(Comparator.comparing(t -> t.name));
        for (int i = 0; i < n; i++) { name[i] = ts.get(i).name; id.put(name[i], i); }
        for (Task t : ts) for (String d : t.deps) if (!id.containsKey(d)) return "ERR unknown dependency " + d + " of " + t.name;
        boolean[] possible = new boolean[n]; boolean grew = true;                // a task can start if all its dependencies can: grow the set until it stops
        while (grew) { grew = false; for (int i = 0; i < n; i++) if (!possible[i]) { boolean ok = true; for (String d : ts.get(i).deps) ok &= possible[id.get(d)]; if (ok) { possible[i] = grew = true; } } }
        List<String> stuck = new ArrayList<>(); for (int i = 0; i < n; i++) if (!possible[i]) stuck.add(name[i]);
        if (!stuck.isEmpty()) return "ERR cycle: " + stuck.size() + " tasks can never start: " + String.join(", ", stuck);
        int[] chain = new int[n];                                                // longest path to the end: relax until nothing changes
        for (int i = 0; i < n; i++) chain[i] = ts.get(i).duration;
        boolean ch = true; while (ch) { ch = false; for (int i = 0; i < n; i++) for (String d : ts.get(i).deps) { int j = id.get(d); if (ts.get(j).duration + chain[i] > chain[j]) { chain[j] = ts.get(j).duration + chain[i]; ch = true; } } }
        String[] st = new String[n]; Arrays.fill(st, "PENDING"); int[] s = new int[n], e = new int[n], att = new int[n], left = new int[n]; Arrays.fill(s, -1); Arrays.fill(left, -1);
        boolean[] ranArr = new boolean[n];
        for (int t = 0; ; t++) {
            for (int i = 0; i < n; i++) if (left[i] == 0) {                       // attempts ending now
                left[i] = -1;
                if (att[i] <= ts.get(i).failures) { if (att[i] <= maxRetries) continue; st[i] = "FAILED"; e[i] = t; ranArr[i] = true; }
                else { st[i] = "DONE"; e[i] = t; ranArr[i] = true; }
            }
            boolean again = true;
            while (again) { again = false;
                for (int i = 0; i < n; i++) if (st[i].equals("PENDING")) {
                    boolean bad = false; for (String d : ts.get(i).deps) { String x = st[id.get(d)]; if (x.equals("FAILED") || x.equals("SKIPPED")) bad = true; }
                    if (bad) { st[i] = "SKIPPED"; again = true; continue; }
                    boolean depsDone = true, depRan = false; for (String d : ts.get(i).deps) { int j = id.get(d); if (!st[j].equals("DONE") && !st[j].equals("UP_TO_DATE")) depsDone = false; if (ranArr[j]) depRan = true; }
                    if (depsDone && ts.get(i).cached && att[i] == 0 && !depRan) { st[i] = "UP_TO_DATE"; again = true; }
                } }
            int busy = 0; for (int i = 0; i < n; i++) if (left[i] > 0) busy++;
            List<Integer> cand = new ArrayList<>();
            for (int i = 0; i < n; i++) if (st[i].equals("PENDING") && left[i] < 0) { boolean ok = true; for (String d : ts.get(i).deps) { String x = st[id.get(d)]; if (!x.equals("DONE") && !x.equals("UP_TO_DATE")) ok = false; } if (ok) cand.add(i); }
            cand.sort((a, b) -> chain[a] != chain[b] ? chain[b] - chain[a] : name[a].compareTo(name[b]));
            for (int i : cand) { if (busy >= workers) break; busy++; att[i]++; if (s[i] < 0) s[i] = t; left[i] = ts.get(i).duration; }
            boolean any = false; for (int i = 0; i < n; i++) if (left[i] > 0) any = true;
            if (!any) break;
            for (int i = 0; i < n; i++) if (left[i] > 0) left[i]--;
        }
        StringJoiner out = new StringJoiner(", "); int mk = 0;
        for (int i = 0; i < n; i++) { String x = name[i] + " " + st[i]; if (st[i].equals("DONE") || st[i].equals("FAILED")) { x += " " + s[i] + "-" + e[i] + " x" + att[i]; mk = Math.max(mk, e[i]); } out.add(x); }
        return out + " | makespan " + mk;
    }

    static List<Task> randomGraph(Random r) {
        int n = 2 + r.nextInt(9); List<Task> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<String> deps = new ArrayList<>();
            for (int j = 0; j < i; j++) if (r.nextInt(3) == 0) deps.add("t" + j);
            if (r.nextInt(40) == 0) deps.add("t" + (i + 1 + r.nextInt(3)));       // occasionally a later task: maybe a cycle, maybe unknown
            if (r.nextInt(60) == 0) deps.add("missing");
            int fails = r.nextInt(5) == 0 ? 1 + r.nextInt(3) : 0;
            l.add(new Task("t" + i, 1 + r.nextInt(4), fails, r.nextInt(3) == 0, deps.toArray(new String[0])));
        }
        return l;
    }
    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); List<Task> g = randomGraph(r); int w = 1 + r.nextInt(3), retries = r.nextInt(3);
        Executor x = f.make(w, retries); for (Task t : g) x.add(t);
        return x.run().equals(model(g, w, retries));
    }

    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static String exec(Factory f, int w, int r, Task... ts) { Executor x = f.make(w, r); for (Task t : ts) x.add(t); return x.run(); }
    static Task t(String n, int d, String... deps) { return new Task(n, d, 0, false, deps); }
    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed;
        check("a chain runs in order: compile, then test, then package", exec(f, 4, 0, t("compile", 3), t("test", 2, "compile"), t("package", 1, "test"))
            .equals("compile DONE 0-3 x1, package DONE 5-6 x1, test DONE 3-5 x1 | makespan 6"));
        check("independent tasks run side by side on free workers", exec(f, 2, 0, t("a", 2), t("b", 2), t("c", 2)).equals("a DONE 0-2 x1, b DONE 0-2 x1, c DONE 2-4 x1 | makespan 4"));
        check("a task waits until every dependency has finished, not just started", exec(f, 2, 0, t("lib", 4), t("app", 1, "lib")).equals("app DONE 4-5 x1, lib DONE 0-4 x1 | makespan 5"));
        check("an unknown dependency is refused before anything runs", exec(f, 2, 0, t("app", 1, "lbi")).equals("ERR unknown dependency lbi of app"));
        check("a cycle is refused, naming every task that could never start", exec(f, 2, 0, t("a", 1, "c"), t("b", 1, "a"), t("c", 1, "b"), t("d", 1, "a"), t("e", 1))
            .equals("ERR cycle: 4 tasks can never start: a, b, c, d"));
        check("a failing task is retried up to the limit and then succeeds", exec(f, 1, 2, new Task("flaky", 2, 2, false), t("after", 1, "flaky")).equals("after DONE 6-7 x1, flaky DONE 0-6 x3 | makespan 7"));
        check("after the last retry fails, everything downstream is skipped, the rest still runs", exec(f, 2, 1, new Task("gen", 1, 5, false), t("compile", 1, "gen"), t("test", 1, "compile"), t("docs", 3))
            .equals("compile SKIPPED, docs DONE 0-3 x1, gen FAILED 0-2 x2, test SKIPPED | makespan 3"));
        check("a failed task gives its worker back", exec(f, 1, 0, new Task("bad", 3, 1, false), t("other", 2)).equals("bad FAILED 0-3 x1, other DONE 3-5 x1 | makespan 5"));
        check("cached tasks whose inputs didn't change are up to date, without a worker", exec(f, 1, 0, new Task("fetch", 5, 0, true), new Task("compile", 3, 0, true, "fetch"), t("test", 2, "compile"))
            .equals("compile UP_TO_DATE, fetch UP_TO_DATE, test DONE 0-2 x1 | makespan 2"));
        check("a cached task must run again when a dependency ran", exec(f, 1, 0, t("gen", 1), new Task("compile", 3, 0, true, "gen"), new Task("lint", 1, 0, true))
            .equals("compile DONE 1-4 x1, gen DONE 0-1 x1, lint UP_TO_DATE | makespan 4"));
        check("with one free worker, the start of the longest chain goes first", exec(f, 1, 0, t("a", 1), t("z", 1), t("z2", 5, "z"))
            .equals("a DONE 6-7 x1, z DONE 0-1 x1, z2 DONE 1-6 x1 | makespan 7"));
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random graphs (fan-in, retries, failures, caches, cycles, unknown names, 1-3 workers) match the model", ok); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo: a small build, 2 workers, 1 retry; fetch is cached, codegen fails once, integration-test fails twice");
        Executor x = new Executor(2, 1);
        x.add(new Task("fetch", 2, 0, true)); x.add(new Task("codegen", 2, 1, false, "fetch")); x.add(new Task("compile", 4, 0, false, "codegen"));
        x.add(new Task("lint", 1, 0, false)); x.add(new Task("unit-test", 3, 0, false, "compile")); x.add(new Task("integration-test", 2, 2, false, "compile"));
        x.add(new Task("package", 1, 0, false, "unit-test", "integration-test")); x.add(new Task("docs", 3, 0, false));
        String res = x.run();
        for (String part : res.split(", | \\| ")) System.out.println("  " + part);
        System.out.println("  critical-path priorities: " + new TreeMap<>(x.prio));
        System.out.println("tests on the real design:");
        boolean ok = suite(Executor::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("UnknownDepIgnored", UnknownDepIgnored::new); muts.put("CycleMiss", CycleMiss::new); muts.put("StartOnStart", StartOnStart::new); muts.put("SkipDirectOnly", SkipDirectOnly::new);
        muts.put("RetryOffByOne", RetryOffByOne::new); muts.put("StaleCache", StaleCache::new); muts.put("WorkerLeak", WorkerLeak::new); muts.put("NameOrder", NameOrder::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (Throwable e2) { survived = false; threw = e2.getClass().getSimpleName(); }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + ", then a test threw " + threw + ")" : "killed (" + fails + " failing tests)"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { boolean same; try { same = randomRun(mu.getValue(), sd); } catch (Throwable e3) { same = false; } if (!same) bad++; }
            alone.append(String.format("  %-20s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Executor::new, sd)) realBad++;
        System.out.println("  real design          fails " + realBad + " of 2,000 random runs");
    }
}
```

Real output (JDK 21):

```text
demo: a small build, 2 workers, 1 retry; fetch is cached, codegen fails once, integration-test fails twice
  codegen DONE 0-4 x2
  compile DONE 4-8 x1
  docs DONE 0-3 x1
  fetch UP_TO_DATE
  integration-test FAILED 8-12 x2
  lint DONE 3-4 x1
  package SKIPPED
  unit-test DONE 8-11 x1
  makespan 12
  critical-path priorities: {codegen=10, compile=8, docs=3, fetch=12, integration-test=3, lint=1, package=1, unit-test=4}
tests on the real design:
  PASS a chain runs in order: compile, then test, then package
  PASS independent tasks run side by side on free workers
  PASS a task waits until every dependency has finished, not just started
  PASS an unknown dependency is refused before anything runs
  PASS a cycle is refused, naming every task that could never start
  PASS a failing task is retried up to the limit and then succeeds
  PASS after the last retry fails, everything downstream is skipped, the rest still runs
  PASS a failed task gives its worker back
  PASS cached tasks whose inputs didn't change are up to date, without a worker
  PASS a cached task must run again when a dependency ran
  PASS with one free worker, the start of the longest chain goes first
  PASS 2,000 random graphs (fan-in, retries, failures, caches, cycles, unknown names, 1-3 workers) match the model
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  UnknownDepIgnored: killed (2 failing tests)
  CycleMiss: killed (1 failing test, then a test threw StackOverflowError)
  StartOnStart: killed (3 failing tests)
  SkipDirectOnly: killed (2 failing tests)
  RetryOffByOne: killed (3 failing tests)
  StaleCache: killed (2 failing tests)
  WorkerLeak: killed (2 failing tests)
  NameOrder: killed (2 failing tests)
  8/8 mutants killed
random runs alone (no hand-written test):
  UnknownDepIgnored    fails 269 of 2,000 random runs
  CycleMiss            fails 68 of 2,000 random runs
  StartOnStart         fails 843 of 2,000 random runs
  SkipDirectOnly       fails 205 of 2,000 random runs
  RetryOffByOne        fails 576 of 2,000 random runs
  StaleCache           fails 696 of 2,000 random runs
  WorkerLeak           fails 248 of 2,000 random runs
  NameOrder            fails 459 of 2,000 random runs
  real design          fails 0 of 2,000 random runs
```

## 8. How the built-in pieces work inside
> **In one line:** the JDK parts the design leans on.
>
> **Picture:** what's in the kitchen drawers.

| Built-in | Inside, as I know it | Used for |
|---|---|---|
| `TreeSet` with a `Comparator` | a red-black tree; `pollFirst` takes the smallest in O(log n) | the ready set, ordered by (−priority, name) |
| `PriorityQueue` | a binary heap | running tasks by finish time |
| `ArrayDeque` | a growable circular array | Kahn's queue, the skip walk |
| `HashMap.merge(k, -1, Integer::sum)` | read, change and write one entry in one call (not atomic across threads) | the countdown in the single-threaded executor |
| `AtomicIntegerArray.decrementAndGet` | a compare-and-swap loop on one element | the countdown with real threads (§10) |
| `synchronized` | a monitor lock | the locked countdown in §10 |
| `ExecutorService` / `newFixedThreadPool` | worker threads taking jobs from one queue | §10 |
| `CountDownLatch` | waits until a counter reaches 0 | waiting for the build to end in §10 |
| `Thread.onSpinWait` | a hint inside a busy loop | 20 µs of fake work in §10 |

## 9. Dry run of the demo
> **In one line:** follow the two workers through the demo.
>
> **Picture:** the order board, time unit by time unit.

Priorities (longest chain to the end): fetch 12, codegen 10, compile 8, unit-test 4, docs 3, integration-test 3, lint 1, package 1.

| t | What happens | Worker 1 | Worker 2 |
|---|---|---|---|
| 0 | fetch is cached and has no dependencies: UP_TO_DATE, codegen becomes ready; ready = codegen, docs, lint | codegen (attempt 1) | docs |
| 2 | codegen's first attempt fails; 1 retry allowed: back to ready | codegen (attempt 2) | docs |
| 3 | docs done | codegen | lint |
| 4 | codegen done (x2), lint done; compile ready | compile | (idle) |
| 8 | compile done; unit-test and integration-test ready | unit-test | integration-test (attempt 1) |
| 10 | integration-test fails, retried | unit-test | integration-test (attempt 2) |
| 11 | unit-test done | (idle) | integration-test |
| 12 | integration-test fails again, no retries left: FAILED; package SKIPPED | | |

Makespan 12. The "worked out" columns are my reading of the rules; the program prints only the final line per task, which matches.

The test I got wrong first: `bad` (1 unit, fails) and `other` (2 units) on one worker. I expected `bad` first; the rule starts `other` first (its chain is longer), so `bad` failing at the end showed nothing about leaked workers. Making `bad` 3 units long puts it first, and then `WorkerLeak` leaves `other` waiting forever.

## 10. Concurrency: many workers finishing at once
> **In one line:** "decrement the countdown and start the task if it reached 0" must be one atomic step, so that exactly one finishing dependency starts it.
>
> **Picture:** four cooks each crossing off one ingredient on the same card at the same moment; if two read "2 left" and both write "1 left", the dish is never started.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class DagRace {
    // a layered build graph: LAYERS x WIDTH tasks; each task after the first layer needs FAN_IN tasks of the layer before
    static final int LAYERS = 40, WIDTH = 250, FAN_IN = 4, N = LAYERS * WIDTH; static final long WORK_NS = 20_000;
    static int[][] deps = new int[N][], dependents;
    static void build(long seed) {
        Random r = new Random(seed); List<List<Integer>> out = new ArrayList<>(); for (int i = 0; i < N; i++) out.add(new ArrayList<>());
        for (int i = 0; i < N; i++) {
            int layer = i / WIDTH; if (layer == 0) { deps[i] = new int[0]; continue; }
            Set<Integer> s = new TreeSet<>(); while (s.size() < FAN_IN) s.add((layer - 1) * WIDTH + r.nextInt(WIDTH));
            deps[i] = s.stream().mapToInt(Integer::intValue).toArray(); for (int d : deps[i]) out.get(d).add(i);
        }
        dependents = new int[N][]; for (int i = 0; i < N; i++) dependents[i] = out.get(i).stream().mapToInt(Integer::intValue).toArray();
    }
    static void spin() { long end = System.nanoTime() + WORK_NS; while (System.nanoTime() < end) Thread.onSpinWait(); }

    interface Countdown { boolean lastOne(int task); }                          // true for exactly one caller: the one that brought the count to 0
    static String run(String name, int threads, java.util.function.Function<int[], Countdown> design) throws Exception {
        int[] initial = new int[N]; for (int i = 0; i < N; i++) initial[i] = deps[i].length;
        Countdown cd = design.apply(initial);
        AtomicIntegerArray runs = new AtomicIntegerArray(N), finished = new AtomicIntegerArray(N);
        AtomicInteger early = new AtomicInteger(), outstanding = new AtomicInteger(); CountDownLatch quiet = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        class Job implements Runnable { final int t; Job(int t) { this.t = t; }
            public void run() {
                runs.incrementAndGet(t);
                for (int d : deps[t]) if (finished.get(d) == 0) { early.incrementAndGet(); break; }   // started before a dependency finished
                spin(); finished.set(t, 1);
                for (int d : dependents[t]) if (cd.lastOne(d)) { outstanding.incrementAndGet(); pool.execute(new Job(d)); }
                if (outstanding.decrementAndGet() == 0) quiet.countDown();
            } }
        long t0 = System.nanoTime();
        outstanding.addAndGet(WIDTH); for (int i = 0; i < WIDTH; i++) pool.execute(new Job(i));
        boolean done = quiet.await(60, TimeUnit.SECONDS); long ms = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown(); pool.awaitTermination(10, TimeUnit.SECONDS);
        int never = 0, twice = 0; for (int i = 0; i < N; i++) { if (runs.get(i) == 0) never++; if (runs.get(i) > 1) twice++; }
        return String.format("  %-34s %d threads: never ran %,5d | ran twice %,4d | started early %,4d | %,5d ms%s", name, threads, never, twice, early.get(), ms, done ? "" : " (timed out)");
    }

    public static void main(String[] a) throws Exception {
        build(47);
        System.out.printf("%,d tasks in %d layers of %d, each needing %d of the layer before; %d us of work each%n", N, LAYERS, WIDTH, FAN_IN, WORK_NS / 1000);
        System.out.printf("one thread would need about %,d ms of work; the longest chain is %d tasks = %.1f ms%n", N * WORK_NS / 1_000_000, LAYERS, LAYERS * WORK_NS / 1e6);
        java.util.function.Function<int[], Countdown> plain = init -> t -> --init[t] == 0;                       // read, subtract, write: three steps
        java.util.function.Function<int[], Countdown> atomic = init -> { AtomicIntegerArray c = new AtomicIntegerArray(init); return t -> c.decrementAndGet(t) == 0; };
        java.util.function.Function<int[], Countdown> locked = init -> { Object lock = new Object(); return t -> { synchronized (lock) { return --init[t] == 0; } }; };
        for (int w = 0; w < 2; w++) { run("warm-up", 8, atomic); run("warm-up", 8, locked); }
        System.out.println("8 threads, each design:");
        System.out.println(run("plain int[] countdown", 8, plain));
        System.out.println(run("AtomicIntegerArray.decrementAndGet", 8, atomic));
        System.out.println(run("synchronized countdown", 8, locked));
        System.out.println("AtomicIntegerArray countdown, more threads:");
        for (int th : new int[]{1, 2, 4, 8}) System.out.println(run("atomic", th, atomic));
    }
}
```

Real output (JDK 21):

```text
10,000 tasks in 40 layers of 250, each needing 4 of the layer before; 20 us of work each
one thread would need about 200 ms of work; the longest chain is 40 tasks = 0.8 ms
8 threads, each design:
  plain int[] countdown              8 threads: never ran 8,231 | ran twice    0 | started early    0 |     8 ms
  AtomicIntegerArray.decrementAndGet 8 threads: never ran     0 | ran twice    0 | started early    0 |    39 ms
  synchronized countdown             8 threads: never ran     0 | ran twice    0 | started early    0 |    33 ms
AtomicIntegerArray countdown, more threads:
  atomic                             1 threads: never ran     0 | ran twice    0 | started early    0 |   202 ms
  atomic                             2 threads: never ran     0 | ran twice    0 | started early    0 |   106 ms
  atomic                             4 threads: never ran     0 | ran twice    0 | started early    0 |    58 ms
  atomic                             8 threads: never ran     0 | ran twice    0 | started early    0 |    33 ms
```

Over 7 runs:

| Design (8 threads) | Never ran (of 10,000) | Ran twice | Started early | Time |
|---|---|---|---|---|
| plain `int[]` countdown | 0–8,692 | 0 | 0 | 5–30 ms |
| `AtomicIntegerArray.decrementAndGet` | 0 | 0 | 0 | 33–40 ms |
| `synchronized` countdown | 0 | 0 | 0 | 30–33 ms |

| Threads (atomic countdown) | 1 | 2 | 4 | 8 |
|---|---|---|---|---|
| Time | 202–209 ms | 103–106 ms | 52–58 ms | 28–34 ms |

- **Lost updates cascade.** `--remaining[d]` is a read, a subtraction and a write; two workers can interleave and one decrement is lost. The task then never reaches 0, and every task that needs it waits forever. That's why one race could strand most of the graph.
- **"Fast" was a lie:** when it lost tasks, the plain design finished in 5–8 ms because it did almost nothing; in the run where it lost none it took 30 ms, like the safe designs.
- **Both safe designs** ran every task exactly once and never started a task early. With 20 µs of work per task, the lock costs nothing measurable; with tiny tasks the atomic version would scale better, as I know it.
- **Scaling:** 1 thread needed about 200 ms (10,000 × 20 µs); 8 threads about 28–34 ms, close to the 25 ms of perfect sharing. The longest chain (40 × 20 µs = 0.8 ms) isn't the limit here; the total work is.
- **Never "ran twice" in my runs:** that needs two workers both reading 1 and both writing 0; it's possible, but rarer than a lost decrement.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up changes one part.
>
> **Picture:** requests from the build team.

| Follow-up | Change |
|---|---|
| Real up-to-date checks | hash each task's input files and its dependencies' outputs; up to date if the hash matches the last successful run (Gradle and Bazel work this way, as I know them) |
| A remote cache | look up the input hash in a shared store and download outputs instead of running |
| Resource limits | tasks declare resources (e.g. "uses the database"); a task starts only if a worker and its resources are free |
| Keep going vs fail fast | a flag: on the first final failure, either stop starting new tasks or skip only downstream (as here) |
| Timeouts | a running task over its limit is cancelled and counts as a failed attempt |
| Distributed workers | the executor becomes a coordinator; workers lease tasks; a lost lease puts the task back to ready |

## 12. Common mistakes
> **In one line:** each of these has broken somebody's build.
>
> **Picture:** the build team's incident board.

1. Not validating names, so a typo silently drops a dependency.
2. Reporting "cycle detected" without saying which tasks.
3. Walking the graph recursively before checking for cycles (`CycleMiss`: stack overflow).
4. Releasing dependents when a task starts, or when it is merely submitted.
5. Skipping only direct dependents of a failure.
6. Off-by-one retries.
7. Treating cached tasks as up to date even when a dependency ran.
8. Not freeing the worker on failure or exceptions (use `finally`).
9. A plain counter shared between worker threads (§10).
10. Running ready tasks in name or arrival order when workers are scarce.

## 13. Every-corner checklist
> **In one line:** go through this before you say "done".
>
> **Picture:** the pre-flight card.

- [ ] Unknown names and cycles refused before running, with every affected task named.
- [ ] Ready only when all dependencies finished successfully or are up to date.
- [ ] Ready tasks ordered by critical path, then a stable tie-break.
- [ ] Retries = extra attempts; final failure skips everything downstream; others continue.
- [ ] Up-to-date decided after dependencies, and "a dependency ran" makes it dirty.
- [ ] Workers freed in `finally`.
- [ ] Atomic countdown (or one lock) with real threads; exactly one starter per task.
- [ ] Tests: chain, parallel, wait-for-finish, unknown, cycle, retry, skip, worker leak, cache, dirty, priority, random graphs against a model, a thread race run several times.

## 14. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** the interview room.

1. **How do you find the order?** Kahn's algorithm: keep a countdown of unfinished dependencies; run whatever reaches 0.
2. **How do you detect cycles?** If Kahn's algorithm can't take every task, the rest wait on a cycle (or on a task that does); name them.
3. **When does a task become ready?** When all its dependencies finished successfully or are up to date.
4. **What happens on a failure?** Retry up to the limit; then mark the task failed, skip everything downstream, and keep running independent work.
5. **Which ready task first?** The one with the longest remaining chain of work, because that chain bounds the total time.
6. **How do incremental builds work?** A task is up to date if its inputs (and its dependencies' outputs) are unchanged; if a dependency ran, it must run too.
7. **How do you make it thread-safe?** An atomic decrement of each dependent's countdown; whoever brings it to 0 submits it, so it starts exactly once.
8. **How fast can it go?** At best max(total work / workers, longest chain).
9. **How do you test it?** A model on random graphs with failures and caches, hand tests for each rule, mutants, and a thread race run many times.
10. **How would you distribute it?** A coordinator with the graph and countdowns; workers lease tasks; outputs go to shared storage; a lease that expires puts the task back.

## 15. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the build team's chat.

1. **"The build hangs at 97% with idle workers."** A lost countdown decrement (§10), or a skipped task whose dependents weren't skipped.
2. **"Tests ran against old code."** Dependents released on start, or a cached task considered up to date after its dependency ran.
3. **"After one flaky failure, the build got slower and slower."** Workers not freed on failure.
4. **"The build says 'cycle' but nobody knows where."** Report every stuck task (or the cycle path).
5. **"Our 8-worker build is barely faster than 4."** The critical path dominates; look at the longest chain and split it.
6. **"The app was built without its library."** An unknown dependency name was ignored.
7. **"A failed lint task stopped the deploy, but the docs still built."** That's the design: only downstream tasks are skipped; make deploy depend on lint if that's wanted.

## 16. Quick revision
> **In one line:** the sticky note.
>
> **Picture:** the card in your pocket.

- Validate names; Kahn's algorithm for order and cycles; name the stuck tasks.
- Ready = all dependencies DONE or UP_TO_DATE; release on finish.
- Longest chain first; free workers on every outcome.
- Retries = extra attempts; final failure skips downstream transitively.
- Up to date unless a dependency ran.
- Threads: atomic countdown; exactly one starter; run the race many times.
