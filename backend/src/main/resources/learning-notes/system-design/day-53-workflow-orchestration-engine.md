# System Design Day 53: A Workflow Orchestration Engine (durable execution like Temporal, Cadence or AWS Step Functions: sizing 20 million order workflows a day; event histories and replay; 831 lost activity reports that became 831 double charges without an idempotency key and 0 with one; workflow code that sent 42,079 emails for 10,000 orders; a coin flip that broke 9,034 of 10,000 workflows; a deploy that broke all 1,000 sleeping orders until it was versioned; retries that made 11.4 million calls or a 3.4-hour herd; timers and replay timed)

**Goal:**
- Design an engine that runs long, multi-step business processes (an order: reserve stock, charge, wait for the warehouse, ship, email) so that each process finishes correctly even when workers crash, services fail and code is redeployed in the middle: the Temporal, Cadence, AWS Step Functions, Azure Durable Functions and Netflix Conductor family.
- Know the choices that matter: **how progress is made durable** (an event history and replay, or a stored state machine), **how steps are retried** (backoff, jitter, limits, idempotency), **how waiting is cheap** (durable timers), **how failures are undone** (sagas and compensation), **how the engine scales** (sharded histories, task queues, workers), and **how code changes safely** (versioning).
- Ready for: "Design a workflow engine", "Design an order pipeline that survives crashes", "How do you guarantee each step runs exactly once?", "How do you wait 30 days in a workflow?", "What happens when you deploy new workflow code?", "Sagas against two-phase commit?", "How should retries back off?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic, sizes and rates are assumptions. `DurableReplay` is a tiny engine I wrote to show the mechanism (history, replay, crashes, versioning); it is not Temporal's code, and what I say about real engines (Temporal, Cadence, Step Functions) is as I know them. None of them was run.
- `WfEstimates`, `DurableReplay` and `RetryStorm` print the same output every run; each gave the same md5 on 6 runs. Their crashes, coin flips and jitter come from seeded random generators.
- `WfCost` measures real time; its ranges come from 7 runs (6 before the build plus the one pasted). Its counts were the same in all 7. The 2,000-step replay row is measured first and was noisy (72.5–211.4 ms), so the growth claim uses the 4,000 → 8,000 → 16,000 rows only.
- **Three things I changed after a run:**
  - In my first versioning demo, both code paths returned the same result, so in-flight orders seemed to have taken the new path. I made each path return its own name: in-flight orders took the old path, new orders the new one.
  - My first `RetryStorm` had only steady arrivals, and there full jitter made **more** calls than plain exponential backoff (665,259 against 461,034), because arrivals were already spread out and jitter halves the average wait. Jitter is for synchronised retries, so I added a second experiment where 30,000 workflows start in the same second.
  - My timer comparison assumed scanning all timers would be slow. In memory, scanning 1,000,000 timers took only 0.3–0.4 ms per simulated second, about 1 s of CPU per hour. The cost of scanning is in a database (reading every row every second), which I didn't measure, so the lesson says that instead.
- **Three things a run showed me:**
  - **Durable execution gives at-least-once activities, not exactly-once.** With 2% of activity reports lost, 10,000 orders made 40,831 payment calls: 831 real double effects without an idempotency key, 0 with one (831 de-duplicated).
  - **Workflow code must be deterministic.** A coin flip in the code broke 9,034 of 10,000 workflows on replay. Recorded once as a side effect, 0 broke. Adding a step to the code broke all 1,000 sleeping orders until the change was guarded by a version marker.
  - **Jitter matters when retries line up.** 30,000 workflows that failed in the same second and backed off without jitter came back in waves of 30,000 and finished after 12,063 s (3.4 hours); with full jitter, after 355 s.
- Builds on system design [Day 6](day-06-message-queues-event-driven.md) (queues, sagas), [Day 17](day-17-payment-system.md) (payments, idempotency), [Day 19](day-19-distributed-job-scheduler.md) (job scheduling, which left a full workflow engine out of scope), [Day 24](day-24-distributed-key-value-store.md) (partitioned storage), [Day 38](day-38-distributed-lock-leader-election.md) (shard ownership); backend [Day 29](../backend/day-29-resilience-patterns.md) (retries and backoff) and [Day 31](../backend/day-31-event-sourcing-cqrs.md) (event sourcing).

---

## 1. The problem
> **In one line:** a business process takes many steps across many services and may last days, and every one of those steps must happen once, in order, even when anything can crash at any moment.
>
> **Picture:** a ship's logbook. Every order given and every report received is written down in ink. If the captain is replaced mid-voyage, the new one reads the log from the first page and knows exactly where the ship is and what to do next, without repeating an order that was already carried out.

- **Run long processes:** seconds (a payment) to months (a subscription, a loan).
- **Survive crashes:** of the workers running the code, of the engine's own servers, of the services being called.
- **Never lose or double a step:** charge once, ship once, email once (or prove it's harmless to repeat).
- **Wait cheaply:** "wait 2 days for the warehouse" must not hold a thread or a connection.
- **Undo on failure:** if shipping fails after the charge, refund.
- **See and fix:** what is every order doing right now, and why is this one stuck?

## 2. Key definitions
- **Workflow:** the code (or state machine) describing the process; a **workflow execution** is one run of it, with an ID like `order-9123`.
- **Activity:** one step that touches the outside world (charge a card, call an API). It runs on a worker, can fail, and is retried.
- **Event history:** the durable, append-only list of everything that happened to one execution: started, activity scheduled, activity completed, timer fired, and so on.
- **Replay:** rebuilding a workflow's state by running its code from the start against its history; recorded results are returned instead of running activities again.
- **Determinism:** the workflow code must issue the same commands in the same order on every replay; anything random, time-based or external has to go through the engine.
- **Workflow task / decision:** one run of the workflow code that ends with new commands (schedule an activity, start a timer, complete).
- **Durable timer:** a timer stored by the engine, not a sleeping thread.
- **Task queue:** where the engine puts workflow and activity tasks for workers to poll.
- **Idempotency key:** an ID sent with a request so the receiver can recognise and ignore repeats.
- **Saga:** a sequence of local steps, each with a compensating step that undoes it, used instead of a distributed transaction.
- **Continue-as-new:** ending an execution and starting a fresh one with the same ID and a carried-over state, to keep histories short.
- **Versioning:** a recorded marker that lets old executions keep the old code path while new ones take the new path.

## 3. Step 1: requirements
> **In one line:** agree on what the engine guarantees and how big it gets.
>
> **Picture:** the logbook's rules, agreed before the ship leaves port.

**Functional:**
- Start a workflow with an ID and input; reject or return the existing one if the ID is already running (idempotent start).
- Run activities with timeouts and retry policies; run timers from seconds to a year.
- Send signals into a running workflow (for example "warehouse confirmed") and query its state.
- Cancel and terminate; compensations run on failure.
- List and search executions (by status, type, custom attributes) and show each one's history.

**Non-functional:**
- **No lost progress:** once the engine accepts an event, it survives the loss of any single server.
- **At-least-once activities;** exactly-once effects when activities are idempotent.
- **Throughput:** 20 million workflows a day, 3x peak (sized below); timers precise to about a second.
- **Latency:** a workflow task dispatched within tens of milliseconds of being due.
- **Isolation:** one tenant's surge doesn't starve others.

**Out of scope:** the business logic itself; a visual workflow designer.

## 4. Step 2: estimates
> **In one line:** turn "20 million orders a day" into events, writes, storage, timers, workers and shards.
>
> **Picture:** counting the pages the logbooks will fill.

```java
public class WfEstimates {                                                      // back-of-envelope sizing for a workflow engine; every input is an assumption
    public static void main(String[] args) {
        long perDay = 20_000_000;            // order workflows started per day
        double peak = 3.0;                   // peak hour / average
        int activities = 6;                  // reserve, charge, fraud check, ship, notify, loyalty
        int timers = 1;                      // e.g. "wait up to 2 days for the warehouse"
        double openDays = 2.0;               // average time a workflow stays open (waiting for shipping)
        int eventBytes = 400;                // average history event, payload included
        int retentionDays = 7;               // closed histories kept for debugging and audit
        double activitySec = 0.2;            // average activity run time on a worker
        int slotsPerWorker = 100;            // concurrent activity slots per worker process

        int tasks = activities + timers + 1;                                    // workflow tasks: one at start and one after each result
        int events = 2 + 3 * activities + 2 * timers + 3 * tasks;               // started+completed, scheduled/started/completed per activity, timer started/fired, 3 per task
        int writes = tasks + activities + timers;                               // one persistence transaction per task, per activity result, per timer firing
        double avgPerSec = perDay / 86_400.0;
        System.out.printf("workflows: %,d/day = %,.0f/s on average, %,.0f/s at peak%n", perDay, avgPerSec, avgPerSec * peak);
        System.out.printf("per workflow: %d workflow tasks, %d history events, %d persistence writes, %,.1f KB of history%n", tasks, events, writes, events * eventBytes / 1000.0);
        System.out.printf("history events: %,.0f/s average, %,.0f/s peak; persistence writes: %,.0f/s average, %,.0f/s peak%n", avgPerSec * events, avgPerSec * events * peak, avgPerSec * writes, avgPerSec * writes * peak);
        double open = perDay * openDays;
        System.out.printf("open workflows at any time: %,.0f (Little's law: %,d/day x %.1f days), each with up to %d timer -> %,.0f timers stored%n", open, perDay, openDays, timers, open * timers);
        double histGB = events * (double) eventBytes * (open + perDay * retentionDays) / 1e9;
        System.out.printf("history storage: (%,.0f open + %,d closed kept %d days) x %,.1f KB = %,.0f GB, x3 replicas = %,.1f TB%n", open, perDay * retentionDays, retentionDays, events * eventBytes / 1000.0, histGB, histGB * 3 / 1000);
        double actPeak = avgPerSec * activities * peak;
        double slots = actPeak * activitySec;
        System.out.printf("activity tasks: %,.0f/s at peak x %.1f s each = %,.0f busy slots (Little's law) -> %,.0f workers at %d slots, %,.0f with 2x headroom%n", actPeak, activitySec, slots, Math.ceil(slots / slotsPerWorker), slotsPerWorker, Math.ceil(2 * slots / slotsPerWorker));
        double shardWrites = 500;            // writes/s one history shard (one owner, one DB partition) handles comfortably
        double needShards = avgPerSec * writes * peak / shardWrites;
        System.out.printf("history shards: %,.0f peak writes/s / %,.0f per shard = %,.1f -> pick a fixed count well above it (e.g. 512), because the count can't change later in many engines%n", avgPerSec * writes * peak, shardWrites, needShards);
        System.out.printf("one 'stuck' history: a workflow looping once a minute for a year writes %,d events = %,.1f MB; replaying it on every task is why long loops use continue-as-new%n", 3 * 3 * 60 * 24 * 365, 3 * 3 * 60 * 24 * 365 * (double) eventBytes / 1e6);
    }
}
```

Real output (JDK 21):

```text
workflows: 20,000,000/day = 231/s on average, 694/s at peak
per workflow: 8 workflow tasks, 46 history events, 15 persistence writes, 18.4 KB of history
history events: 10,648/s average, 31,944/s peak; persistence writes: 3,472/s average, 10,417/s peak
open workflows at any time: 40,000,000 (Little's law: 20,000,000/day x 2.0 days), each with up to 1 timer -> 40,000,000 timers stored
history storage: (40,000,000 open + 140,000,000 closed kept 7 days) x 18.4 KB = 3,312 GB, x3 replicas = 9.9 TB
activity tasks: 4,167/s at peak x 0.2 s each = 833 busy slots (Little's law) -> 9 workers at 100 slots, 17 with 2x headroom
history shards: 10,417 peak writes/s / 500 per shard = 20.8 -> pick a fixed count well above it (e.g. 512), because the count can't change later in many engines
one 'stuck' history: a workflow looping once a minute for a year writes 4,730,400 events = 1,892.2 MB; replaying it on every task is why long loops use continue-as-new
```

- **Writes, not reads, size the store:** 15 persistence writes per workflow make 10,417 writes/s at peak. A history shard owned by one server, writing to one database partition, at 500 writes/s each, needs about 21 shards; engines fix the shard count when the cluster is created (Temporal's `numHistoryShards`, as I know it), so pick a number many times larger (512, 4,096) and spread shards over servers.
- **Open workflows are the big number:** Little's law with 2 days open gives 40 million open executions and as many timers. That's why timers must live in storage, not in memory or threads.
- **History is modest per workflow (18.4 KB) but adds up:** 3.3 TB, 9.9 TB with 3 replicas, for open plus 7 days of closed histories. Large payloads (documents, images) go to object storage, with only a reference in the history.
- **Workers are cheap here:** 833 busy activity slots at peak, 17 workers at 100 slots with 2x headroom. The real limit is often the downstream services the activities call.
- **Long loops are the danger:** a workflow looping once a minute for a year would write 4.7 million events (1.9 GB). Every cache miss replays the whole history, so long-running loops must continue-as-new (section 10).

## 5. Step 3: the API
> **In one line:** a small API for clients and a polling API for workers.
>
> **Picture:** the window where orders are handed in, and the door where crews collect their jobs.

| Call | Who | What |
|---|---|---|
| `POST /workflows {type, id, input, taskQueue}` | client | start; the same `id` while running returns the existing run |
| `POST /workflows/{id}/signals/{name}` | client | deliver an event into a running workflow |
| `GET /workflows/{id}/query/{name}` | client | read state from the workflow without changing it |
| `POST /workflows/{id}/cancel` | client | ask the workflow to cancel (it can run compensations) |
| `GET /workflows/{id}/history` | client, UI | the event history |
| `PollWorkflowTask(queue)` → task + history (or the new events only) | worker | long poll for workflow code to run |
| `RespondWorkflowTaskCompleted(token, commands)` | worker | the commands the code issued |
| `PollActivityTask(queue)` / `RespondActivityCompleted(token, result)` / `RecordHeartbeat(token)` | worker | run one activity, report or heartbeat |

Workers **pull** tasks (long polling), so the engine never needs to reach into worker networks, and slow workers simply take less work.

## 6. Step 4: the data model
> **In one line:** one history per execution, a mutable summary next to it, and queues of due work.
>
> **Picture:** the logbook itself, a whiteboard with the ship's current position, and an alarm clock.

| Table | Key | Holds |
|---|---|---|
| `executions` | (shard, workflow_id, run_id) | status, next event ID, pending activities and timers (the "mutable state"), a version for optimistic locking |
| `history_events` | (shard, workflow_id, run_id, event_id) | the append-only events |
| `timers` | (shard, fire_at, workflow_id, timer_id) | durable timers, read in time order |
| `transfer_tasks` | (shard, task_id) | "push this task to that queue" records, written in the same transaction as the events |
| `visibility` | indexed by status, type, start time, custom attributes | list and search (often a search index, updated asynchronously) |

- **Everything for one execution lives in one shard,** chosen by `hash(workflow_id) % shards`, so one transaction can append events, update the mutable state and enqueue tasks together. This is the transactional outbox pattern inside the engine.
- **Optimistic locking on `next_event_id`:** two servers that both think they own a shard can't both append; the second write fails.

## 7. Step 5: the high-level design
> **In one line:** a frontend, history services that own shards, matching services that hold task queues, and workers that poll.
>
> **Picture:** the harbour office (frontend), clerks who each own a shelf of logbooks (history), a dispatcher's board (matching), and crews who come for jobs (workers).

```text
 clients ──► Frontend (auth, rate limits, routing by workflow id)
                  │
                  ▼
     History service: owns shards (leases, Day 38), appends events,
     keeps mutable state, fires timers, writes transfer tasks
          │                      ▲
          ▼                      │ RespondWorkflowTask / ActivityCompleted
     Matching service: task queues ◄── long polls ── Workers (your code:
          │                                          workflow + activities)
          ▼
     Persistence: Cassandra / MySQL / Postgres (histories, timers, tasks)
     Visibility: a search index (list and filter executions)
```

### A dry run: one order
1. The client starts `order-9123`. The history service owning its shard writes `WorkflowStarted` and a transfer task "workflow task for queue `orders`" in one transaction.
2. Matching hands the task to a polling worker with the history. The worker runs the code until it needs `charge(...)`; it responds with "schedule activity `charge`".
3. The history service appends `ActivityScheduled` and a transfer task for the activity queue. An activity worker charges the card and reports the result; `ActivityCompleted` is appended, and a new workflow task is created.
4. The workflow code runs again (from the top on a fresh worker, or continuing from its cached state on the same worker), gets the recorded charge result instantly, and reaches `sleep(2 days)`: `TimerStarted` and a row in `timers`.
5. Two days later the timer fires, `TimerFired` is appended, and the code continues to `ship` and `email`, then completes.

## 8. Deep dive: durable execution and replay
> **In one line:** run the engine's mechanism for real: one order's history, then crashes, non-determinism and a deploy.
>
> **Picture:** the new captain reading the logbook from page one, and what goes wrong if the log and the orders disagree.

`DurableReplay` is a small engine: workflow code calls `ctx.activity`, `ctx.sleep`, `ctx.sideEffect` and `ctx.getVersion`; each workflow task runs the code **from the top** against the history; a call with a recorded result returns it at once, and the first call without one records a new command and stops the run.

```java
import java.util.*;
import java.util.function.*;

public class DurableReplay {                                                    // a tiny durable-execution engine: history, replay, crashes
    record Ev(String type, int id, String name, String value, long at) {        // one history event; id links a command to its result
        public String toString() { return String.format("%6ds %-18s #%d %s%s", at, type, id, name, value.isEmpty() ? "" : " = " + value); }
    }
    static final class Block extends RuntimeException { Block() { super(null, null, false, false); } }   // "nothing more to do until a result arrives"
    static final class NonDeterminism extends RuntimeException { NonDeterminism(String m) { super(m, null, false, false); } }

    static final class Ctx {                                                    // what workflow code sees; rebuilt from history on every workflow task
        final List<Ev> hist; final List<Ev> cmds = new ArrayList<>(); final List<Ev> newCmds = new ArrayList<>();
        int next = 0, seq = 0; long now;
        Ctx(List<Ev> hist) {
            this.hist = hist;
            for (Ev e : hist) if (e.type.equals("ActivityScheduled") || e.type.equals("TimerStarted") || e.type.equals("SideEffect") || e.type.equals("Marker")) cmds.add(e);
            now = hist.get(hist.size() - 1).at;
        }
        Ev result(String type, int id) { for (Ev e : hist) if (e.type.equals(type) && e.id == id) return e; return null; }
        Ev expect(String type, String name) {                                   // the next command in history must be the one the code issues now
            int id = ++seq;
            if (next < cmds.size()) {
                Ev h = cmds.get(next++);
                if (!h.type.equals(type) || !h.name.equals(name)) throw new NonDeterminism("history has " + h.type + " " + h.name + " where the code issued " + type + " " + name);
                return h;
            }
            return null;                                                        // new territory: the caller records a new command
        }
        String activity(String name, String input) {
            Ev h = expect("ActivityScheduled", name);
            if (h == null) { newCmds.add(new Ev("ActivityScheduled", seq, name, input, now)); throw new Block(); }
            Ev done = result("ActivityCompleted", h.id);
            if (done == null) throw new Block();
            return done.value;
        }
        void sleep(long seconds) {
            Ev h = expect("TimerStarted", "sleep");
            if (h == null) { newCmds.add(new Ev("TimerStarted", seq, "sleep", Long.toString(seconds), now)); throw new Block(); }
            if (result("TimerFired", h.id) == null) throw new Block();
        }
        String sideEffect(String name, Supplier<String> f) {                    // run once, record, and replay the recorded value
            Ev h = expect("SideEffect", name);
            if (h != null) return h.value;
            String v = f.get(); Ev e = new Ev("SideEffect", seq, name, v, now); newCmds.add(e); cmds.add(e); next++;
            return v;
        }
        int getVersion(String change, int max) {                                // old histories keep the old path; new ones record the new version
            if (next < cmds.size() && cmds.get(next).type.equals("Marker") && cmds.get(next).name.equals(change)) { ++seq; return Integer.parseInt(cmds.get(next++).value); }
            if (next < cmds.size()) return 0;                                   // replaying a history written before the change existed
            ++seq; Ev e = new Ev("Marker", seq, change, Integer.toString(max), now); newCmds.add(e); cmds.add(e); next++;
            return max;
        }
    }

    interface Workflow { String run(Ctx ctx); }

    static final class Payments {                                               // the outside world: counts every real side effect
        final Map<String, String> byKey = new HashMap<>(); long effects = 0, deduped = 0; final boolean idempotent;
        Payments(boolean idempotent) { this.idempotent = idempotent; }
        String call(String key, String name) {
            if (idempotent && byKey.containsKey(key)) { deduped++; return byKey.get(key); }
            effects++; String r = name + "-ok"; byKey.put(key, r); return r;
        }
    }

    static final class Stats { long workflowTasks, replayedEvents, activityRuns, crashesAfterEffect, crashesInTask, nonDeterminism, completed; }

    // run one workflow to completion; crashA = chance an activity's worker dies after the effect but before reporting, crashW = chance a workflow task is lost
    static List<Ev> execute(String wfId, Workflow wf, Payments pay, Random rnd, double crashA, double crashW, Stats st, List<Ev> start) {
        List<Ev> hist = start != null ? start : new ArrayList<>(List.of(new Ev("WorkflowStarted", 0, wfId, "", 0)));
        while (true) {
            Ctx ctx = new Ctx(hist); st.workflowTasks++; st.replayedEvents += hist.size();
            String result = null; boolean blocked = false;
            try { result = wf.run(ctx); }
            catch (Block b) { blocked = true; }
            catch (NonDeterminism nd) { st.nonDeterminism++; hist.add(new Ev("WorkflowTaskFailed", 0, nd.getMessage(), "", ctx.now)); return hist; }
            if (rnd.nextDouble() < crashW) { st.crashesInTask++; continue; }    // the task's commands were never saved: run it again from history
            long t = ctx.now;
            hist.addAll(ctx.newCmds);
            if (!blocked) { hist.add(new Ev("WorkflowCompleted", 0, "result", result, t)); st.completed++; return hist; }
            for (Ev c : ctx.newCmds) {                                          // dispatch what the code asked for
                if (c.type.equals("ActivityScheduled")) {
                    String r;
                    while (true) {
                        st.activityRuns++;
                        r = pay.call(wfId + "/" + c.id, c.name);                 // the idempotency key: workflow id + activity id
                        t += 1 + rnd.nextInt(3);
                        if (rnd.nextDouble() < crashA) { st.crashesAfterEffect++; t += 10; continue; }   // effect done, report lost: retried after a timeout
                        break;
                    }
                    hist.add(new Ev("ActivityCompleted", c.id, c.name, r, t));
                } else if (c.type.equals("TimerStarted")) {
                    t += Long.parseLong(c.value); hist.add(new Ev("TimerFired", c.id, "sleep", "", t));
                }
            }
        }
    }

    static Workflow order(boolean emailFromWorkflowCode, long[] directEmails) {
        return ctx -> {
            ctx.activity("reserve", "sku-42");
            String charge = ctx.activity("charge", "49.00");
            if (emailFromWorkflowCode) directEmails[0]++;                       // WRONG: a side effect in workflow code runs on every replay
            ctx.sleep(3600);
            String ship = ctx.activity("ship", "order");
            ctx.activity("email", "receipt");
            return charge + "," + ship;
        };
    }

    static void line(String label, Stats st, Payments pay, int n) {
        System.out.printf("%-38s tasks %,7d  events replayed %,9d  activity runs %,6d  real effects %,6d (expected %,d)  deduplicated %,4d%n",
            label, st.workflowTasks, st.replayedEvents, st.activityRuns, pay.effects, 4L * n, pay.deduped);
    }

    public static void main(String[] args) {
        System.out.println("-- 1. one order workflow, no failures: the whole history --");
        Stats s0 = new Stats(); long[] em0 = {0};
        List<Ev> h = execute("order-1", order(false, em0), new Payments(true), new Random(1), 0, 0, s0, null);
        h.forEach(e -> System.out.println("  " + e));
        System.out.println("  " + h.size() + " events, " + s0.workflowTasks + " workflow tasks; the code ran from the top " + s0.workflowTasks + " times and replayed " + s0.replayedEvents + " events in all");

        System.out.println("-- 2. 10,000 orders with crashes: 2% of activity runs lose their report, 5% of workflow tasks are lost --");
        int N = 10_000;
        for (boolean idem : new boolean[]{false, true}) {
            Stats st = new Stats(); Payments pay = new Payments(idem); Random rnd = new Random(7); long[] em = {0};
            for (int i = 0; i < N; i++) execute("order-" + i, order(true, em), pay, rnd, 0.02, 0.05, st, null);
            line(idem ? "activity service with idempotency key" : "activity service without a key", st, pay, N);
            System.out.printf("%-38s completed %,d  lost reports %,d  lost workflow tasks %,d  emails sent from workflow code %,d (one per order would be %,d)%n", "", st.completed, st.crashesAfterEffect, st.crashesInTask, em[0], N);
        }

        System.out.println("-- 3. non-deterministic workflow code: a coin flip on each run --");
        for (boolean recorded : new boolean[]{false, true}) {
            Stats st = new Stats(); Payments pay = new Payments(true); Random world = new Random(11); Random rnd = new Random(3);
            Workflow coupon = ctx -> {
                boolean lucky = recorded ? ctx.sideEffect("coin", () -> Boolean.toString(world.nextBoolean())).equals("true") : world.nextBoolean();
                if (lucky) ctx.activity("applyCoupon", "10%");
                ctx.activity("charge", "49.00");
                ctx.sleep(60);
                ctx.activity("ship", "order");
                return "ok";
            };
            for (int i = 0; i < N; i++) execute("c-" + i, coupon, pay, rnd, 0, 0, st, null);
            System.out.printf("%-42s completed %,6d  failed with non-determinism %,6d%n", recorded ? "coin flip recorded with sideEffect" : "coin flip in workflow code (like Math.random)", st.completed, st.nonDeterminism);
        }

        System.out.println("-- 4. deploying new code while 1,000 orders sleep: v2 adds a fraud check after charge --");
        for (boolean versioned : new boolean[]{false, true}) {
            Stats st = new Stats(); Payments pay = new Payments(true); Random rnd = new Random(5);
            Workflow v1 = ctx -> { ctx.activity("reserve", "sku"); ctx.activity("charge", "49"); ctx.sleep(3600); ctx.activity("ship", "o"); return "v1"; };
            Workflow v2 = ctx -> {
                ctx.activity("reserve", "sku"); ctx.activity("charge", "49");
                boolean fraud = !versioned || ctx.getVersion("fraud-check", 1) >= 1;
                if (fraud) ctx.activity("fraudCheck", "o");
                ctx.sleep(3600); ctx.activity("ship", "o"); return fraud ? "path-with-fraud-check" : "old-path";
            };
            List<List<Ev>> sleeping = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {                                    // run v1 up to the timer, then "deploy"
                List<Ev> hist = new ArrayList<>(List.of(new Ev("WorkflowStarted", 0, "o" + i, "", 0)));
                for (int k = 0; k < 3; k++) { Ctx c = new Ctx(hist); try { v1.run(c); } catch (Block b) { } hist.addAll(c.newCmds);
                    for (Ev e : c.newCmds) if (e.type.equals("ActivityScheduled")) hist.add(new Ev("ActivityCompleted", e.id, e.name, "ok", e.at + 1)); }
                sleeping.add(hist);
            }
            Map<String, Integer> results = new TreeMap<>();
            for (int i = 0; i < 1000; i++) { List<Ev> hist = sleeping.get(i); Ev timer = null; for (Ev e : hist) if (e.type.equals("TimerStarted")) timer = e;
                hist.add(new Ev("TimerFired", timer.id, "sleep", "", timer.at + 3600));
                List<Ev> out = execute("o" + i, v2, pay, rnd, 0, 0, st, hist); Ev last = out.get(out.size() - 1);
                results.merge(last.type.equals("WorkflowCompleted") ? "completed " + last.value : "failed: " + last.name, 1, Integer::sum); }
            Stats fresh = new Stats(); List<Ev> nw = execute("new-1", v2, pay, rnd, 0, 0, fresh, null);
            System.out.println("  " + (versioned ? "with getVersion: " : "no versioning:   ") + results + "; a new order after the deploy: " + nw.get(nw.size() - 1).value + ", fraud check ran: " + nw.stream().anyMatch(e -> e.name.equals("fraudCheck")));
        }
    }
}
```

Real output (JDK 21):

```text
-- 1. one order workflow, no failures: the whole history --
       0s WorkflowStarted    #0 order-1
       0s ActivityScheduled  #1 reserve = sku-42
       2s ActivityCompleted  #1 reserve = reserve-ok
       2s ActivityScheduled  #2 charge = 49.00
       4s ActivityCompleted  #2 charge = charge-ok
       4s TimerStarted       #3 sleep = 3600
    3604s TimerFired         #3 sleep
    3604s ActivityScheduled  #4 ship = order
    3605s ActivityCompleted  #4 ship = ship-ok
    3605s ActivityScheduled  #5 email = receipt
    3608s ActivityCompleted  #5 email = email-ok
    3608s WorkflowCompleted  #0 result = charge-ok,ship-ok
  12 events, 6 workflow tasks; the code ran from the top 6 times and replayed 36 events in all
-- 2. 10,000 orders with crashes: 2% of activity runs lose their report, 5% of workflow tasks are lost --
activity service without a key         tasks  63,078  events replayed   378,566  activity runs 40,831  real effects 40,831 (expected 40,000)  deduplicated    0
                                       completed 10,000  lost reports 831  lost workflow tasks 3,078  emails sent from workflow code 42,079 (one per order would be 10,000)
activity service with idempotency key  tasks  63,078  events replayed   378,566  activity runs 40,831  real effects 40,000 (expected 40,000)  deduplicated  831
                                       completed 10,000  lost reports 831  lost workflow tasks 3,078  emails sent from workflow code 42,079 (one per order would be 10,000)
-- 3. non-deterministic workflow code: a coin flip on each run --
coin flip in workflow code (like Math.random) completed    966  failed with non-determinism  9,034
coin flip recorded with sideEffect         completed 10,000  failed with non-determinism      0
-- 4. deploying new code while 1,000 orders sleep: v2 adds a fraud check after charge --
  no versioning:   {failed: history has TimerStarted sleep where the code issued ActivityScheduled fraudCheck=1000}; a new order after the deploy: path-with-fraud-check, fraud check ran: true
  with getVersion: {completed old-path=1000}; a new order after the deploy: path-with-fraud-check, fraud check ran: true
```

- **The history is the state:** 12 events for one order. The code ran from the top 6 times, once per workflow task, and replayed 36 events in total; nothing about the order lives anywhere else.
- **Lost reports mean repeated activities:** 2% of activity runs did the work and then lost the report (the worker died, or the network did). The engine can't tell "never ran" from "ran, report lost", so after a timeout it runs the activity again: 40,831 runs for 40,000 steps. Without an idempotency key that was 831 double effects (double charges, double shipments). With the key `workflowId/activityId`, the payment service returned the first result: 40,000 real effects and 831 de-duplicated.
- **Lost workflow tasks are harmless, if the code is pure:** 3,078 workflow tasks were lost and simply re-run from the history. But a side effect written directly in workflow code (here, sending an email) ran on every replay: 42,079 emails for 10,000 orders. Every effect belongs in an activity.
- **Non-determinism breaks replay:** a coin flip in the code (like `Math.random()` or `LocalDateTime.now()`) gave a different branch on replay, and the code issued `charge` where the history said `applyCoupon`: 9,034 of 10,000 workflows failed; 966 got lucky on every replay. Recorded once with `sideEffect`, the value is replayed from history: 0 failures. Real SDKs give you `Workflow.currentTimeMillis()`, `Workflow.newRandom()`, and side-effect helpers for this, as I know them.
- **Deploys are replays too:** v2 added a fraud check after the charge. All 1,000 orders sleeping in v1 failed when their timer fired, because the replay of v2 issued `fraudCheck` where the history had `TimerStarted`. With `getVersion("fraud-check")`, histories written before the change replay the old path (all 1,000 completed `old-path`) and new orders record the marker and run the check.

## 9. Deep dive: retries, backoff and jitter
> **In one line:** a payment API goes down; compare retry policies by how many calls they make and how long everyone waits.
>
> **Picture:** a crowd at a closed shop door: everyone knocking every second, everyone coming back at exactly the same times, or everyone coming back at random times.

Each second, the API serves at most 150 calls (none while it's down); a workflow whose call isn't served retries after its policy's delay:

```java
import java.util.*;

public class RetryStorm {                                                       // 60,000 workflows, one payment call each, a 5-minute outage
    static int ARRIVE_PER_SEC, ARRIVE_UNTIL, DOWN_FROM, DOWN_TO; static final int CAP = 150, HORIZON = 20_000;

    interface Policy { int delay(int attempt, Random r); }                      // seconds to wait after failed attempt number `attempt`

    static void run(String name, Policy p, int maxAttempts, long seed) {
        Random r = new Random(seed);
        List<List<Integer>> due = new ArrayList<>(); for (int t = 0; t < HORIZON; t++) due.add(new ArrayList<>());
        int n = ARRIVE_PER_SEC * ARRIVE_UNTIL; int[] arrived = new int[n], attempts = new int[n]; List<Integer> lat = new ArrayList<>();
        long calls = 0, failedCalls = 0; int failedWf = 0, peakAfter = 0, last = 0, peakDown = 0;
        int id = 0;
        for (int t = 0; t < HORIZON; t++) {
            if (t < ARRIVE_UNTIL) for (int k = 0; k < ARRIVE_PER_SEC; k++) { arrived[id] = t; due.get(t).add(id++); }
            List<Integer> now = due.get(t);
            if (now.isEmpty()) continue;
            Collections.shuffle(now, r);
            calls += now.size();
            boolean down = t >= DOWN_FROM && t < DOWN_TO;
            if (down) peakDown = Math.max(peakDown, now.size());
            if (t >= DOWN_TO && t < DOWN_TO + 60) peakAfter = Math.max(peakAfter, now.size());
            for (int i = 0; i < now.size(); i++) {
                int w = now.get(i); attempts[w]++;
                if (!down && i < CAP) { lat.add(t - arrived[w]); last = t; continue; }   // served
                failedCalls++;
                if (attempts[w] >= maxAttempts) { failedWf++; last = t; continue; }       // give up: compensate
                int d = Math.max(1, p.delay(attempts[w], r));
                if (t + d < HORIZON) due.get(t + d).add(w); else failedWf++;
            }
        }
        Collections.sort(lat);
        System.out.printf("%-34s calls %,9d  failed calls %,9d  peak calls/s during outage %,6d  in the minute after %,6d  done at %,6d s  wait p50 %,5d s p99 %,5d s  gave up %,6d%n",
            name, calls, failedCalls, peakDown, peakAfter, last, lat.get(lat.size() / 2), lat.get((int) (lat.size() * 0.99)), failedWf);
    }

    static final Policy FIXED = (a, r) -> 1;
    static final Policy EXP = (a, r) -> (int) Math.min(60, 1L << Math.min(a - 1, 20));
    static final Policy JITTER = (a, r) -> r.nextInt((int) Math.min(60, 1L << Math.min(a - 1, 20)) + 1);

    static void setup(int perSec, int until, int downFrom, int downTo) {
        ARRIVE_PER_SEC = perSec; ARRIVE_UNTIL = until; DOWN_FROM = downFrom; DOWN_TO = downTo;
        System.out.printf("%,d workflows arrive at %,d/s for %d s; the payment API serves %d calls/s and is down from %d s to %d s; every call that isn't served fails%n",
            perSec * until, perSec, until, CAP, downFrom, downTo);
    }

    public static void main(String[] args) {
        System.out.println("-- A. steady arrivals and a 5-minute outage --");
        setup(100, 600, 60, 360);
        run("retry every 1 s, forever", FIXED, Integer.MAX_VALUE, 1);
        run("exponential 1,2,4..60 s, no jitter", EXP, Integer.MAX_VALUE, 1);
        run("exponential, full jitter", JITTER, Integer.MAX_VALUE, 1);
        run("exponential, full jitter, 8 tries", JITTER, 8, 1);
        run("exponential, full jitter, 20 tries", JITTER, 20, 1);
        System.out.println("-- B. a herd: 30,000 workflows start in the same second (a midnight batch) and the API is down for 2 minutes --");
        setup(30_000, 1, 0, 120);
        run("retry every 1 s, forever", FIXED, Integer.MAX_VALUE, 1);
        run("exponential 1,2,4..60 s, no jitter", EXP, Integer.MAX_VALUE, 1);
        run("exponential, full jitter", JITTER, Integer.MAX_VALUE, 1);
    }
}
```

Real output (JDK 21):

```text
-- A. steady arrivals and a 5-minute outage --
60,000 workflows arrive at 100/s for 600 s; the payment API serves 150 calls/s and is down from 60 s to 360 s; every call that isn't served fails
retry every 1 s, forever           calls 11,400,000  failed calls 11,340,000  peak calls/s during outage 30,000  in the minute after 30,100  done at    719 s  wait p50   161 s p99   579 s  gave up      0
exponential 1,2,4..60 s, no jitter calls   461,034  failed calls   401,034  peak calls/s during outage  1,000  in the minute after  1,055  done at    754 s  wait p50   123 s p99   603 s  gave up      0
exponential, full jitter           calls   665,259  failed calls   605,259  peak calls/s during outage  1,611  in the minute after  1,571  done at    760 s  wait p50   158 s p99   599 s  gave up      0
exponential, full jitter, 8 tries  calls   275,950  failed calls   242,361  peak calls/s during outage    861  in the minute after    798  done at    599 s  wait p50     0 s p99    94 s  gave up 26,411
exponential, full jitter, 20 tries calls   627,200  failed calls   573,342  peak calls/s during outage  1,629  in the minute after  1,592  done at    715 s  wait p50   111 s p99   478 s  gave up  6,142
-- B. a herd: 30,000 workflows start in the same second (a midnight batch) and the API is down for 2 minutes --
30,000 workflows arrive at 30,000/s for 1 s; the payment API serves 150 calls/s and is down from 0 s to 120 s; every call that isn't served fails
retry every 1 s, forever           calls 6,615,000  failed calls 6,585,000  peak calls/s during outage 30,000  in the minute after 30,000  done at    319 s  wait p50   220 s p99   318 s  gave up      0
exponential 1,2,4..60 s, no jitter calls 3,225,000  failed calls 3,195,000  peak calls/s during outage 30,000  in the minute after 30,000  done at 12,063 s  wait p50 6,123 s p99 12,003 s  gave up      0
exponential, full jitter           calls   397,128  failed calls   367,128  peak calls/s during outage 30,000  in the minute after  1,036  done at    355 s  wait p50   220 s p99   332 s  gave up      0
```

- **Retrying every second is a denial-of-service attack on yourself:** 11.4 million calls for 60,000 workflows, with 30,000 calls a second hitting an API that serves 150.
- **Exponential backoff cut calls 25x** (461,034) in experiment A. Full jitter made *more* calls there (665,259), because the arrivals were already spread out and jitter halves the average wait; it didn't make anything faster either.
- **But when retries line up, jitter is everything:** in experiment B, 30,000 workflows failed in the same second. Without jitter they came back together every time: 30,000 calls in a second, 150 served, the rest pushed to the next 60 s wave, until the last finished at 12,063 s (3.4 hours, p50 6,123 s). With full jitter the same backoff finished at 355 s and made 8x fewer calls. Real failures are often synchronised (a deploy, a dependency restart, a batch at midnight), so use jitter.
- **A retry limit must outlast the outage, or it turns an outage into failures:** with 8 tries (at most 1+2+4+8+16+32+60 = 123 s of waiting in all), 26,411 of 60,000 workflows gave up and ran their compensations, during a 5-minute outage. 20 tries still gave up on 6,142, because after the API came back it served 150 calls/s to a much larger crowd, and losers kept failing with "too busy". For workflows, retry with a time limit (`scheduleToClose`, hours or days) instead of a small attempt count, and separate "not now" errors (retry) from "never" errors (declined card: fail at once).

## 10. Deep dive: timers and long histories (timed)
> **In one line:** time three ways to fire timers, and replaying a long workflow with and without a worker cache.
>
> **Picture:** an alarm clock that checks every alarm each second, one that keeps them in order, and a wall of 86,400 pigeonholes, one per second of the day.

Ranges over 7 runs:

```java
import java.util.*;

public class WfCost {                                                           // timed: timer stores, and replaying long histories
    static long sink;
    interface Job { long run(); }
    static double ms(Job j, int reps) {                                         // median of reps timed runs after 2 warm-ups
        for (int i = 0; i < 2; i++) sink += j.run();
        double[] t = new double[reps];
        for (int i = 0; i < reps; i++) { long s = System.nanoTime(); sink += j.run(); t[i] = (System.nanoTime() - s) / 1e6; }
        Arrays.sort(t); return t[reps / 2];
    }

    static final int TIMERS = 1_000_000, DAY = 86_400, HOUR = 3_600;
    static int[] dueAt = new int[TIMERS];

    static long scanTicks(int ticks) {                                          // "SELECT ... WHERE fire_at <= now AND NOT fired" with no index: look at every timer
        boolean[] fired = new boolean[TIMERS]; long n = 0;
        for (int now = 0; now < ticks; now++) for (int i = 0; i < TIMERS; i++) if (!fired[i] && dueAt[i] <= now) { fired[i] = true; n++; }
        return n;
    }
    static long heapHour() {                                                    // a min-heap by due time (what an index on fire_at gives you)
        PriorityQueue<Long> pq = new PriorityQueue<>(TIMERS);
        for (int i = 0; i < TIMERS; i++) pq.add(((long) dueAt[i] << 20) | i);
        long n = 0;
        for (int now = 0; now < HOUR; now++) while (!pq.isEmpty() && (pq.peek() >> 20) <= now) { pq.poll(); n++; }
        return n;
    }
    static long wheelHour() {                                                   // one bucket per second: insert and fire are O(1) per timer
        int[] head = new int[DAY]; Arrays.fill(head, -1); int[] nxt = new int[TIMERS];
        for (int i = 0; i < TIMERS; i++) { nxt[i] = head[dueAt[i]]; head[dueAt[i]] = i; }
        long n = 0;
        for (int now = 0; now < HOUR; now++) for (int i = head[now]; i != -1; i = nxt[i]) n++;
        return n;
    }

    static long replayFromScratch(int steps) {                                  // no worker cache: each new step replays the whole history
        int[] hist = new int[steps]; long visited = 0;
        for (int k = 0; k < steps; k++) {
            HashMap<Integer, Integer> results = new HashMap<>();
            for (int e = 0; e < k; e++) { results.put(e, hist[e]); visited++; }   // rebuild state from every event so far
            int acc = 0; for (int e = 0; e < k; e++) acc += results.get(e);     // re-run the workflow code up to here
            hist[k] = acc % 7 + 1;                                              // the new step's result is appended
        }
        return visited;
    }
    static long replaySticky(int steps) {                                       // the worker keeps the workflow's state: apply only the new event
        int[] hist = new int[steps]; HashMap<Integer, Integer> results = new HashMap<>(); long visited = 0; int acc = 0;
        for (int k = 0; k < steps; k++) {
            if (k > 0) { results.put(k - 1, hist[k - 1]); acc += hist[k - 1]; visited++; }
            hist[k] = acc % 7 + 1;
        }
        return visited;
    }

    public static void main(String[] args) {
        Random r = new Random(42); for (int i = 0; i < TIMERS; i++) dueAt[i] = r.nextInt(DAY);
        System.out.println("-- A. 1,000,000 timers due at random seconds over a day; fire the first hour's --");
        long expect = Arrays.stream(dueAt).filter(d -> d < HOUR).count();
        double scan20 = ms(() -> scanTicks(20), 3);
        double heap = ms(WfCost::heapHour, 5), wheel = ms(WfCost::wheelHour, 5);
        System.out.printf("timers due in the first hour: %,d; heap fired %,d, wheel fired %,d%n", expect, heapHour(), wheelHour());
        System.out.printf("scan every timer each second: %.1f ms per second of simulated time (20 seconds simulated) -> %.0f s of work per hour if extrapolated%n", scan20 / 20, scan20 / 20 * HOUR / 1000);
        System.out.printf("min-heap: %.1f ms for the hour (inserting 1,000,000 included); one-bucket-per-second wheel: %.1f ms (%.1fx faster than the heap)%n", heap, wheel, heap / wheel);

        System.out.println("-- B. replaying a workflow that runs N steps, one event per step --");
        System.out.printf("%-8s %-22s %-22s %-14s %-10s%n", "N", "from scratch: ms", "events visited", "sticky: ms", "visited");
        double prev = 0; List<String> growth = new ArrayList<>();
        for (int n : new int[]{2_000, 4_000, 8_000, 16_000}) {
            double a = ms(() -> replayFromScratch(n), 3), b = ms(() -> replaySticky(n), 5);
            System.out.printf("%-8d %-22.1f %,-22d %-14.3f %,-10d%n", n, a, replayFromScratch(n), b, replaySticky(n));
            if (prev > 0) growth.add(String.format("%.1fx", a / prev)); prev = a;
        }
        System.out.println("doubling N multiplied the from-scratch time by " + String.join(", ", growth) + " (quadratic would be 4x)");
        System.out.println("(sink " + (sink != 0) + ")");
    }
}
```

Real output (JDK 21):

```text
-- A. 1,000,000 timers due at random seconds over a day; fire the first hour's --
timers due in the first hour: 41,634; heap fired 41,634, wheel fired 41,634
scan every timer each second: 0.3 ms per second of simulated time (20 seconds simulated) -> 1 s of work per hour if extrapolated
min-heap: 53.9 ms for the hour (inserting 1,000,000 included); one-bucket-per-second wheel: 3.5 ms (15.6x faster than the heap)
-- B. replaying a workflow that runs N steps, one event per step --
N        from scratch: ms       events visited         sticky: ms     visited   
2000     117.3                  1,999,000              0.268          1,999     
4000     132.6                  7,998,000              0.326          3,999     
8000     543.7                  31,996,000             0.150          7,999     
16000    2279.9                 127,992,000            0.237          15,999    
doubling N multiplied the from-scratch time by 1.1x, 4.1x, 4.2x (quadratic would be 4x)
(sink true)
```

| | Time |
|---|---|
| scan all 1,000,000 timers, per simulated second | 0.3–0.4 ms |
| min-heap, insert 1,000,000 and fire the first hour (41,634) | 53.9–61.3 ms |
| one bucket per second, the same work | 3.5–4.0 ms (14.9–16.2x faster than the heap) |
| replay from scratch, N = 4,000 / 8,000 / 16,000 steps | 131.0–148.5 / 530.7–593.8 / 2,171.9–2,279.9 ms |
| sticky cache, any N here | 0.146–0.335 ms |

- **In memory, every approach was fast;** the scan took 0.3–0.4 ms per second. In a database the same scan reads every timer row every second, which is why engines keep timers in a table ordered by fire time (`(shard, fire_at)`) and read only the next few seconds, plus an in-memory queue of the timers about to fire, as I know them. The bucket wheel (Kafka and Netty use hierarchical versions, as I know them) was 14.9–16.2x faster than the heap in memory.
- **Replay from scratch is quadratic in history length:** each new step re-reads every earlier event, so N steps visit N(N−1)/2 events (127,992,000 for 16,000 steps), and doubling N multiplied the time by 3.7–4.3x. A worker that keeps the workflow's state in memory between tasks (Temporal's "sticky" execution, as I know it) applies only the new events: 0.146–0.335 ms for any N here.
- **The cache is an optimisation, not a guarantee:** a worker restart, a deploy or cache pressure forces a full replay, so history length still matters. Engines cap it (Temporal warns at about 10,000 events and fails at about 50,000, as I know it); long-running loops call **continue-as-new** to start a fresh history with the current state.

## 11. Sagas and compensation
> **In one line:** no distributed transaction; each step has an undo, and the workflow runs the undos in reverse if a later step fails for good.
>
> **Picture:** a travel agent who books flight, hotel and car, and cancels the earlier bookings if the car can't be booked.

- **Order saga:** reserve stock (undo: release), charge (undo: refund), ship (undo: none after dispatch; open a return instead). The workflow keeps a stack of compensations and runs them in reverse on a permanent failure.
- **Compensations are activities too:** retried, idempotent, and sometimes they fail; then the workflow escalates (a human task, an alert).
- **Not all steps can be undone:** an email can't be unsent; put irreversible steps last, after everything that can fail.
- **Why not two-phase commit:** it holds locks across services for the whole transaction and needs every participant to support it; sagas give up isolation (others can see the reserved stock before the charge) in exchange for availability ([Day 6](day-06-message-queues-event-driven.md)).

## 12. Sharding, task queues and workers
> **In one line:** histories are sharded by workflow ID; tasks flow through queues that workers poll.
>
> **Picture:** clerks each owning a shelf of logbooks, and a board where crews pick up jobs.

- **Shard ownership:** each history shard has exactly one owner at a time, by lease ([Day 38](day-38-distributed-lock-leader-election.md)) plus fencing with the shard's range ID, so a paused old owner can't write.
- **Matching:** task queues are partitioned too (several partitions per busy queue); a task is handed directly to a waiting poller when one is waiting ("sync match"), otherwise stored.
- **Worker scaling:** by queue backlog and schedule-to-start latency, not CPU; separate queues for slow or rate-limited activities (a payment provider allowing 100 calls/s gets its own queue with a rate limit).
- **Heartbeats:** long activities (a 30-minute video encode) heartbeat progress; if heartbeats stop, the engine retries elsewhere, resuming from the last recorded progress.
- **Multi-tenancy:** namespaces with their own rate limits and quotas at the frontend, so one tenant's backlog doesn't slow the shared history and matching services.

## 13. Versioning and deploys
> **In one line:** any change to workflow code is a change to how old histories replay.
>
> **Picture:** changing the rules of the logbook while ships are at sea.

- **Safe:** changing activity code (activities aren't replayed); changing timeouts; adding a new workflow type.
- **Unsafe without a guard:** adding, removing or reordering activity calls, timers or side effects in workflow code; changing branches that depend on data.
- **Guards:** a version marker (`getVersion`, `patched`, as I know them) per change, as in section 8; or **worker versioning**, which pins each execution to the build it started on and drains old workers when their executions finish.
- **Test it:** replay production histories against the new code in CI (SDKs provide replayers, as I know them) before deploying.

## 14. Security and privacy
> **In one line:** histories hold every input and result, so they hold personal data.
>
> **Picture:** the logbook is a sensitive document.

- **Encrypt payloads on the client** (a data converter that encrypts before sending, as I know Temporal's), so the engine stores ciphertext; keys stay with the application.
- **Retention:** closed histories deleted after N days; legal holds for audited processes.
- **Namespaces and authorisation:** who can start, signal, query, cancel and read histories, per namespace.
- **Secrets never in inputs:** pass references (a vault path), not card numbers or tokens.

## 15. Failures
> **In one line:** what breaks and what the engine does.
>
> **Picture:** the storms the logbook was designed for.

| Failure | What happens |
|---|---|
| a workflow worker dies mid-task | the task times out and goes to another worker, which replays the history |
| an activity worker dies after the effect | the activity is retried after its timeout: idempotency keys make it harmless |
| a history server dies | its shards' leases expire and other servers take them; in-flight writes fail their optimistic lock check |
| the database is slow | task dispatch slows; frontends shed load with rate limits; workers back off |
| a downstream API is down | activities back off with jitter until `scheduleToClose`; then the workflow compensates |
| bad workflow code deployed | non-determinism errors put affected workflow tasks into retry; roll back the workers, the executions are not lost |
| a timer storm (millions due at midnight) | timers are read in order and dispatched under rate limits; add jitter to scheduled starts |

## 16. Java built-ins used today, explained
> **In one line:** the JDK parts behind the programs.
>
> **Picture:** the shipwright's tools.

| Built-in | What it does | Used for |
|---|---|---|
| `record Ev(...)` | an immutable event with generated `equals`/`toString` | history events |
| `RuntimeException(msg, null, false, false)` | an exception without a stack trace, cheap to throw | `Block` (stop the run) and `NonDeterminism` |
| `Supplier<String>` | a deferred computation | `sideEffect` runs it only the first time |
| `Random(seed)`, `Collections.shuffle(list, rnd)` | reproducible randomness | crashes, coin flips, jitter, who gets served first |
| `PriorityQueue<Long>` with `(due << 20) \| id` | a min-heap of packed longs | the heap timer store |
| `int[] head, nxt` linked lists | buckets without objects | the per-second timer wheel |
| `HashMap<Integer, Integer>` | results by event ID | replay state |
| `System.nanoTime()` | a monotonic clock | the timings |

## 17. Common mistakes
> **In one line:** the slips that lose or double work.
>
> **Picture:** blots in the logbook.

- **Side effects in workflow code:** 42,079 emails for 10,000 orders.
- **`Math.random()`, `now()`, UUIDs, reading config or calling services inside workflow code:** non-determinism; 9,034 of 10,000 failed.
- **Activities without idempotency keys:** at-least-once becomes 831 double charges.
- **Changing workflow code without versioning:** all 1,000 in-flight orders failed.
- **Retrying without backoff, or backing off without jitter:** 11.4 million calls, or a 3.4-hour herd.
- **Small attempt limits on workflows:** 26,411 of 60,000 gave up during a 5-minute outage.
- **Unbounded loops in one execution:** quadratic replay; use continue-as-new.
- **Big payloads in histories:** store them elsewhere and pass references.
- **Treating "the workflow timed out" as "the activity didn't run":** it may have run; check or compensate.

## 18. Every-corner checklist
> **In one line:** what to cover in an interview answer.
>
> **Picture:** the pre-voyage checklist.

- [ ] History as the source of truth; replay; determinism rules.
- [ ] One shard per execution: events, mutable state and tasks in one transaction.
- [ ] Activities: timeouts (schedule-to-start, start-to-close, heartbeat, schedule-to-close), retry policy with jittered backoff, idempotency keys.
- [ ] Durable timers ordered by fire time; continue-as-new for long loops.
- [ ] Signals, queries, cancellation; sagas with compensations in reverse.
- [ ] Task queues, sync match, worker scaling on backlog, rate-limited queues.
- [ ] Versioning and replay tests before deploys.
- [ ] Visibility search, retention, payload encryption, namespaces and quotas.

## 19. Interview questions with answers
> **In one line:** short answers you can say out loud.
>
> **Picture:** flashcards.

1. **How does a workflow survive a crash?** Every command and result is appended to a durable history; a new worker replays the code against it and continues from where it stopped.
2. **Is each activity executed exactly once?** No, at least once: a result can be lost after the work is done, so the activity is retried. Exactly-once effects need idempotent activities (keys); here 831 lost reports became 831 duplicates without keys and 0 with them.
3. **Why must workflow code be deterministic?** Replay must issue the same commands in the same order to match the history; otherwise the engine can't tell which recorded result belongs to which call.
4. **How do you wait 30 days?** A durable timer: a row ordered by fire time; no thread waits. When it fires, the workflow task runs.
5. **What happens when you deploy new workflow code?** Running executions replay with the new code; changes in command order break them unless guarded by version markers or pinned to the old workers.
6. **Saga or two-phase commit?** Saga: local transactions plus compensations; no cross-service locks, at the cost of isolation.
7. **How should retries back off?** Exponentially with full jitter, bounded by total time rather than a small attempt count; don't retry permanent errors.
8. **How do you scale the engine?** Shard histories by workflow ID with single-owner leases; partition task queues; scale workers on backlog.
9. **Why are long histories a problem?** Each uncached replay reads them all; total replay work grows quadratically (16,000 steps visited 128 million events); use continue-as-new.
10. **Signals vs queries?** A signal is a durable event appended to the history that can change the workflow; a query reads state and isn't recorded.
11. **Step Functions vs Temporal?** A JSON state machine run by AWS against workflow-as-code with replay in your own workers, as I know them; the trade-off is control and expressiveness against operations.
12. **How do you find stuck workflows?** Visibility queries by status and age, schedule-to-start latency alerts, and pending-activity details with last failure.

## 20. Scenario-based questions
> **In one line:** the "what would you do" round.
>
> **Picture:** a fire drill.

1. **"Some customers were charged twice last night."** Lost activity reports retried without an idempotency key; pass `workflowId/activityId` (or a business key) to the payment provider and look up before charging.
2. **"After this morning's deploy, thousands of workflows show non-determinism errors."** The workflow code changed command order; roll back the workers, add a version marker for the change, replay production histories in CI, redeploy.
3. **"The payment provider was down 10 minutes and 40% of orders were cancelled."** Retry limits were too small; switch to a time limit of hours, jittered backoff, and distinguish permanent errors.
4. **"Our engine's database CPU is at 90% and most writes are for one workflow type."** A long loop or a chatty workflow; check its history length, batch steps, continue-as-new, and move polling into an activity with its own timer.
5. **"Every night at midnight the payment API falls over."** Millions of scheduled workflows start in the same second; add jitter to start times and a rate-limited task queue for payment activities.
6. **"Design a 30-day free-trial flow."** Start a workflow on signup, a durable 27-day timer, a reminder email activity, a 3-day timer, then charge; a signal for "cancelled" ends it early; the trial ID is the workflow ID, so starting twice is a no-op.

## 21. Quick revision
- History = source of truth; replay = re-run code, return recorded results.
- Workflow code deterministic; effects in activities; random/time via the engine.
- Activities are at-least-once; idempotency keys make effects once.
- Version markers for code changes; replay tests in CI.
- Backoff with full jitter; limits by time; don't retry "never".
- Timers in storage ordered by fire time; continue-as-new for long histories.
- Shard by workflow ID, one owner; task queues and polling workers.
- Sagas: compensations in reverse; irreversible steps last.

**Practice:** [Day 53 practice problems](day-53-practice-problems.md): 3 estimates, 3 designs with model answers, and 6 Java problems checked against independent Python versions.
