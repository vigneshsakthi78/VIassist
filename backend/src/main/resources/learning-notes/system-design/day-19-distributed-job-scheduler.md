# System Design Day 19: Design a distributed job scheduler, like cron for a whole company or a delayed-task service (requirements, estimates, API, data model, cron schedules and next fire times, finding due jobs with time buckets, leases with heartbeats and fencing tokens, missed runs and catch-up policies, overlapping runs, spreading load with jitter and back-off, idempotent runs, dependencies, fairness, time zones and failures)

**Goal:**
- Design the service that runs millions of jobs at the right time: recurring ones ("every day at 02:00") and one-off delayed ones ("send this reminder in 3 days"), on a fleet of workers, without losing a run or running one twice by accident.
- Work through what makes it hard: finding what's due right now among millions, workers that crash mid-job, schedulers that go down and miss runs, runs that overlap, everyone choosing midnight, retries that pile up, and clocks and time zones.
- Size it and know which guarantees are realistic: at least once, made safe by idempotency.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, next fire times, due-bucket scans, lease timelines, catch-up decisions, overlap policies, jitter spreads, back-off schedules and run deduplication were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **the Kubernetes documentation on CronJob** (schedules use five cron fields; `concurrencyPolicy` is `Allow` by default, or `Forbid` (skip the new run while the previous one is running) or `Replace`; `startingDeadlineSeconds` skips a run that can't start within the deadline; with more than 100 missed schedules the controller records a warning and starts only the most recent missed one; the controller checks every 10 seconds, so deadlines under 10 seconds may never be met; a CronJob creates a Job approximately once per schedule time, sometimes two or none, so Jobs should be idempotent; a `timeZone` field is stable since v1.27) and **the Amazon SQS documentation on visibility timeout** (a received message stays in the queue but is hidden from other consumers for the visibility timeout, 30 seconds by default; if it isn't deleted in time it becomes visible again; the timeout can be extended with `ChangeMessageVisibility`, up to 12 hours from first receipt; delivery is at least once even within the timeout; dead-letter queues hold messages that keep failing).
- Job counts and durations in the examples are assumptions for practice, stated where they're used.

---

## 1. The problem
> **In one line:** let teams register jobs with a schedule (cron expression, fixed delay or a one-off time), run each one on a worker at the right time, retry failures, record every run, and keep working when schedulers or workers fail.
>
> **Picture:** a huge station clock with an office behind it: every job is a card filed by the minute it's due; clerks pull the cards for this minute, hand them to porters, and check the porters come back.

A single machine with crontab is a single point of failure, can't run a million jobs, and silently skips runs while it's down. The hard parts are **finding due jobs fast among millions**, **handing each run to exactly one worker at a time even when workers die**, deciding **what to do about missed or overlapping runs**, and making duplicate runs **harmless**, because exactly-once delivery isn't achievable across failures.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the station office glossary.

| Term | Meaning in plain words |
|---|---|
| Job | A registered task with a schedule and a payload (what to run). |
| Run | One execution of a job for one scheduled time. |
| Cron expression | Five fields (minute, hour, day of month, month, day of week) describing when to run. |
| Next fire time | The next moment a job's schedule says it should run. |
| Lease (visibility timeout) | Time a worker may hold a run before others may take it over. |
| Heartbeat | A worker's periodic "still working" that extends its lease. |
| Fencing token | An increasing number given with each lease; writes with an old number are rejected. |
| Misfire / missed run | A scheduled time that passed without a run starting (scheduler down, workers busy). |
| Jitter | A small random or hashed delay that spreads runs out in time. |
| Dead-letter queue (DLQ) | Where runs go after too many failed attempts, for a human to look at. |

## 3. Step 1: requirements
> **In one line:** register, update, pause and delete jobs with cron, interval or one-off schedules; start each run within a few seconds of its time; retry with back-off; record history; at-least-once runs with idempotency keys; tens of millions of jobs and close to a billion runs a day.
>
> **Picture:** the station office's promise: every card pulled on time, every porter checked, every journey logged.

**Functional:**
1. Create, update, pause, resume and delete jobs: cron expression with a time zone, fixed interval, or one-off time (delayed task).
2. Run each due job on a worker (call an HTTP endpoint, publish a message, or start a container).
3. Retries with exponential back-off and a maximum, then a dead-letter queue and an alert.
4. Policies per job: what to do with missed runs (catch up, run latest once, or skip after a deadline) and with overlapping runs (allow, forbid, replace).
5. Run history and status (queued, running, succeeded, failed, timed out); manual "run now".
6. Optional dependencies (run B after A succeeds) and priorities.

**Non-functional:**
- **Timeliness:** start within about 1 to 5 seconds of the scheduled time at normal load.
- **Reliability:** no lost runs; at-least-once execution; duplicates possible, so runs carry an idempotency key.
- **Availability:** schedulers and workers fail independently without stopping the system.
- **Scale:** 50 million recurring jobs, 200 million one-off tasks a day, 700 million runs a day.
- **Fairness:** one tenant's burst can't starve others.

**Out of scope:** the jobs' own logic; a full workflow engine (only simple dependencies).

## 4. Step 2: estimates
> **In one line:** about 8,100 runs a second on average, but schedules bunch up at the top of the hour, so up to 2.9 million runs can be due in the same second unless they're spread; job definitions are small (50 GB), run history is the bulk (140 GB a day).
>
> **Picture:** the station is calm most of the minute, then everyone's train leaves at exactly 09:00, and the platform overflows.

Assumptions: 50 million recurring jobs averaging 10 runs a day; 200 million one-off tasks a day; 10% of each hour's runs are scheduled for the first second of the hour (people love `0 * * * *`); job definitions 1 KB; a run record 200 bytes kept 30 days.

```java
public class Estimate {                                                         // scheduler sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double recurring = 50e6 * 10, oneOff = 200e6, runs = recurring + oneOff; // runs per day
        System.out.printf("runs: %,.0f/day = %,.0f/s average%n", runs, runs / 86_400); // smooth rate
        double perHour = runs / 24;                                             // runs in an average hour
        System.out.printf("top-of-hour spike: %,.0f runs/hour, 10%% due in second 0 = %,.0f in one second%n", perHour, perHour * 0.10); // the herd
        System.out.printf("definitions: %.0f GB; history: %.0f GB/day, 30 days = %.1f TB%n", 50e6 * 1_000 / 1e9, runs * 200 / 1e9, runs * 200 * 30 / 1e12); // storage
        System.out.printf("spread over 60 s: %,.0f runs/s in the first minute of each hour%n", perHour * 0.10 / 60); // with jitter
    }                                                                           // end main
}                                                                               // end class
```

```text
runs: 700,000,000/day = 8,102/s average
top-of-hour spike: 29,166,667 runs/hour, 10% due in second 0 = 2,916,667 in one second
definitions: 50 GB; history: 140 GB/day, 30 days = 4.2 TB
spread over 60 s: 48,611 runs/s in the first minute of each hour
```

What the numbers decide: the average rate is easy, but the **top-of-the-hour herd** is the real design load, so we **spread runs with jitter** (and encourage users to pick odd minutes). Finding due jobs must be **an index lookup by time**, never a scan of 50 million rows. History is append-only and large, so it goes to a **time-partitioned store** separate from the hot scheduling table.

## 5. Step 3: the API
> **In one line:** CRUD for jobs with a schedule, policies and a target; endpoints to trigger, pause and inspect runs; workers claim, heartbeat and complete runs through a small internal API.
>
> **Picture:** forms for filing cards, a "run now" bell, and the porters' sign-out and sign-in sheet.

```text
POST /v1/jobs   {name, schedule: {cron: "0 2 * * *", tz: "Asia/Kolkata"} | {every: "15m"} | {at: "2026-12-08T09:00:00Z"},
                 target: {http: "https://billing/internal/renew"} | {queue: "emails"}, payload,
                 retry: {max: 6, base: "30s", cap: "10m"}, misfire: "run_latest" | "catch_up" | {skip_after: "8h"},
                 concurrency: "forbid" | "allow" | "replace", timeout: "15m", priority, tenant}
  -> 201 {job_id, next_run_at}
PATCH /v1/jobs/{id}  {schedule | paused: true | ...}        DELETE /v1/jobs/{id}
POST /v1/jobs/{id}/run-now        GET /v1/jobs/{id}/runs?limit=20
Internal (workers):
POST /v1/runs/claim  {worker, capacity}  -> [{run_id, job_id, scheduled_for, lease_until, fencing_token, attempt}]
POST /v1/runs/{id}/heartbeat {token}     -> {lease_until}     (409 if the lease was lost)
POST /v1/runs/{id}/complete  {token, status, output}          (rejected if the token is stale)
```

## 6. Step 4: the data model
> **In one line:** a jobs table with each job's next run time, an index or time buckets to find due runs, a runs table with status, lease and fencing token, run history partitioned by day, and a dead-letter table.
>
> **Picture:** the card cabinet, the minute-by-minute tray, the porters' sign-out sheet, the logbook, and the "problem" box.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Jobs | Sharded SQL | `job_id → {tenant, schedule, tz, target, policies, paused, next_run_at, version}` | Source of truth |
| Due index | Same shard, or time buckets | `(shard, minute bucket) → job ids` or an index on `next_run_at` | Pulled by schedulers each tick |
| Runs | Sharded SQL | `run_id = (job_id, scheduled_for) → {status, attempt, worker, lease_until, token}` | Unique per scheduled time |
| Run history | Time-partitioned store | per day | 140 GB/day, kept 30 days |
| Ready queue | Kafka or SQS per priority/tenant | run messages | Workers pull from it |
| Dead letters | SQL table + alert | `run_id → last error` | Human follow-up |

The run's key, **(job id, scheduled time)**, is unique, so two schedulers that both try to create the 02:00 run for a job create **one** row; that same key is the run's idempotency key for downstream effects.

## 7. Step 5: the high-level design
> **In one line:** job definitions live in a sharded database; schedulers, each owning some shards, pull due jobs every second, create run rows and push them to ready queues, and compute the next fire time; workers pull runs, hold leases with heartbeats, and report results; a reaper re-queues runs whose leases expired; history and metrics flow to storage and dashboards.
>
> **Picture:** clerks each responsible for a few drawers pull this minute's cards, write a sign-out slip, put it on the porters' shelf and refile the card for its next time; porters sign out a slip, wave every few minutes, and sign back in; a supervisor re-shelves any slip whose porter stopped waving.

```text
 users / services ─► Job API ─► Jobs DB (sharded by job id: definitions, next_run_at, due index)
                                   ▲    │ each tick (1 s): "due now" for my shards
                                   │    ▼
            Coordinator (shard ownership leases in ZooKeeper/etcd) ─► Schedulers (one owner per shard)
                                                                         │ create run (job, scheduled_for) uniquely,
                                                                         │ set next_run_at, push to ready queue
                                                                         ▼
                          Ready queues (per priority / tenant) ─► Workers (claim, lease, heartbeat, run, complete)
                                                                         │                     │
                     Reaper (expired leases ─► requeue or retry with back-off; too many ─► DLQ)  │
                                                                                               ▼
                                                       Run history (partitioned by day) · metrics · alerts
```

Each shard has **exactly one scheduler owner** at a time, enforced by a lease in a coordination service; if a scheduler dies, its lease expires and another takes over its shards, and the unique run key makes any overlap at the handover harmless.

## 8. Deep dive: cron schedules and the next fire time
> **In one line:** a cron expression is a set of allowed values per field; the scheduler stores each job's next fire time and, after every run, computes the next one strictly after it, in the job's own time zone.
>
> **Picture:** a timetable that says "every quarter hour" or "09:30, 13:30, 17:30"; after each departure the clerk writes the next departure time on the card.

A small cron reader for the minute and hour fields (`*`, `*/n`, `a-b`, `a-b/n`, lists), daily jobs only, asked at 23:40 for the next three fire times:

```java
import java.util.*;                                                             // sets, joiners

public class NextFire {                                                         // minute and hour fields of cron
    static Set<Integer> field(String f, int max) {                              // allowed values 0..max
        Set<Integer> s = new TreeSet<>();                                       // result
        for (String part : f.split(",")) {                                      // each comma part
            String[] st = part.split("/"); int step = st.length > 1 ? Integer.parseInt(st[1]) : 1; // optional step
            int lo = 0, hi = max;                                               // "*" means the whole range
            if (!st[0].equals("*")) { String[] r = st[0].split("-"); lo = Integer.parseInt(r[0]); hi = r.length > 1 ? Integer.parseInt(r[1]) : (st.length > 1 ? max : lo); } // a, a-b, a/n
            for (int v = lo; v <= hi; v += step) s.add(v);                      // add the values
        }                                                                       // end parts
        return s;                                                               // allowed set
    }                                                                           // end field

    public static void main(String[] args) {                                    // next three runs after 23:40
        int now = 23 * 60 + 40;                                                 // minutes since midnight, day 0
        for (String cron : new String[]{"0 2 * * *", "*/15 * * * *", "30 9-17/4 * * *", "0,30 * * * *", "45 23 * * *"}) { // expressions
            String[] f = cron.split(" "); Set<Integer> mins = field(f[0], 59), hours = field(f[1], 23); // the two fields
            StringJoiner out = new StringJoiner(", "); int t = now, found = 0;   // answers
            while (found < 3) {                                                 // walk minute by minute (fine for a demo)
                t++; int m = t % 1440;                                          // next minute; time of day
                if (mins.contains(m % 60) && hours.contains(m / 60)) { out.add((t / 1440 > 0 ? "+" + t / 1440 + "d " : "") + String.format("%02d:%02d", m / 60, m % 60)); found++; } // a match
            }                                                                   // end walk
            System.out.printf("%-16s -> %s%n", cron, out);                      // one line per job
        }                                                                       // end expressions
    }                                                                           // end main
}                                                                               // end class
```

```text
0 2 * * *        -> +1d 02:00, +2d 02:00, +3d 02:00
*/15 * * * *     -> 23:45, +1d 00:00, +1d 00:15
30 9-17/4 * * *  -> +1d 09:30, +1d 13:30, +1d 17:30
0,30 * * * *     -> +1d 00:00, +1d 00:30, +1d 01:00
45 23 * * *      -> 23:45, +1d 23:45, +2d 23:45
```

**Dry run (`*/15 * * * *` from 23:40):**

| Minute checked | Minute field in {0, 15, 30, 45}? | Hour field (any)? | Fire? |
|---|---|---|---|
| 23:41 … 23:44 | no | yes | no |
| 23:45 | yes | yes | **1st: 23:45** |
| +1d 00:00 | yes | yes | **2nd** |
| +1d 00:15 | yes | yes | **3rd** |

- **Store the next fire time, not the expression's meaning:** the due index is just `next_run_at`, so finding due jobs is a range query on one column; after each run compute the next time strictly after the scheduled time (not after "now", or a slow run shifts the schedule).
- **Real implementations jump** field by field instead of minute by minute, and handle day-of-month, month and day-of-week (in classic cron, if both day fields are restricted, a day matching either one counts).
- **Time zones and daylight saving:** compute in the job's time zone (Kubernetes added a stable `timeZone` field in v1.27). When clocks jump forward, 02:30 may not exist that day; when they fall back, 01:30 happens twice. Pick a rule (run once, at the first occurrence) and test it; UTC schedules avoid the problem.

## 9. Deep dive: finding due jobs fast
> **In one line:** each scheduler owns some shards and, every tick, reads only the jobs whose next run time has passed (an index or a time bucket), up to a batch size; if due jobs exceed what it can dispatch, they wait for the next tick, so capacity shows up directly as lateness.
>
> **Picture:** each clerk opens only this minute's tray in his own drawers; if the tray has more cards than he can carry in one trip, the rest wait for his next trip.

Nine jobs split over 2 shards (job number mod 2); each shard's scheduler ticks every `tick` seconds and dispatches up to `batch` due jobs, oldest first:

```java
import java.util.*;                                                             // lists, maps

public class DueBuckets {                                                       // batch size vs lateness
    static void run(int batch, int every) {                                     // one simulation: capacity and tick
        int[] due = {0, 0, 0, 0, 5, 12, 12, 25, 31};                            // next run time (s) of j1..j9
        boolean[] done = new boolean[due.length]; int worst = 0, total = 0;     // dispatched flags, lateness stats
        StringBuilder log = new StringBuilder();                                // what happened
        for (int tick = 0; tick <= 40; tick += every) {                         // scheduler ticks
            for (int shard = 0; shard < 2; shard++) {                           // each shard's owner
                int taken = 0;                                                  // dispatched this tick
                for (int j = 0; j < due.length && taken < batch; j++) {         // oldest first (already sorted)
                    if (!done[j] && (j + 1) % 2 == shard && due[j] <= tick) {   // mine and due
                        done[j] = true; taken++; int late = tick - due[j];      // dispatch it
                        worst = Math.max(worst, late); total += late;           // stats
                        log.append(String.format(" j%d@%d(+%d)", j + 1, tick, late)); // job@tick(+late)
                    }                                                           // end due check
                }                                                               // end jobs
            }                                                                   // end shards
        }                                                                       // end ticks
        System.out.printf("batch %d, tick %2d s:%s | worst %d s, total %d s late%n", batch, every, log, worst, total); // summary
    }                                                                           // end run

    public static void main(String[] args) {                                    // compare capacities
        run(1, 10);                                                             // too small
        run(2, 10);                                                             // enough capacity, coarse tick
        run(2, 1);                                                              // enough capacity, fine tick
    }                                                                           // end main
}                                                                               // end class
```

```text
batch 1, tick 10 s: j2@0(+0) j1@0(+0) j4@10(+10) j3@10(+10) j6@20(+8) j5@20(+15) j8@30(+5) j7@30(+18) j9@40(+9) | worst 18 s, total 75 s late
batch 2, tick 10 s: j2@0(+0) j4@0(+0) j1@0(+0) j3@0(+0) j5@10(+5) j6@20(+8) j7@20(+8) j8@30(+5) j9@40(+9) | worst 9 s, total 35 s late
batch 2, tick  1 s: j2@0(+0) j4@0(+0) j1@0(+0) j3@0(+0) j5@5(+0) j6@12(+0) j7@12(+0) j8@25(+0) j9@31(+0) | worst 0 s, total 0 s late
```

- **Never scan everything:** with an index on `next_run_at` (or a bucket table keyed by minute), each tick reads only due rows; 50 million jobs cost nothing when only 8,000 are due a second.
- **Two knobs:** batch size is capacity (batch 1 left jobs up to 18 s late); once capacity is enough, the remaining lateness comes from the tick (a 10-second tick still leaves up to 9 s; a 1-second tick removes it).
- **Lateness is the health signal:** measure "dispatched at minus scheduled for" per shard; if it grows, add schedulers or shards, raise the batch size, or spread schedules.
- **Lots of one-off timers:** for millions of short delays, an in-memory **timing wheel** (a ring of slots, one per second, each holding the timers due then) gives constant-time insert and expiry; durable storage still holds the truth so a restart can rebuild the wheel.
- **Push to a queue, don't run in the scheduler:** the scheduler only creates run rows and enqueues them; workers do the work, so a slow job never delays the clock.

## 10. Deep dive: leases, heartbeats and fencing tokens
> **In one line:** a worker claims a run with a lease (like SQS's visibility timeout), extends it with heartbeats while working, and loses it if it goes silent, so another worker can take over; every lease carries a higher fencing token, and writes with an old token are rejected, so a worker that wakes up late can't overwrite the new owner's result.
>
> **Picture:** a porter signs out a parcel for 30 minutes and phones in every 10; if he stops phoning, the parcel is handed to someone else with a new numbered slip, and the office refuses any delivery note with an old slip number.

Lease 30 seconds; worker A stalls (a long garbage-collection pause or a network cut) and comes back after B has taken over:

```java
public class Lease {                                                            // one run, two workers
    static String owner = null; static long leaseUntil = -1, token = 0;         // the run's lease state

    static String act(long t, String w, String op, long tok) {                  // one event
        if (op.equals("claim")) {                                               // try to take the run
            if (owner != null && t < leaseUntil) return "refused: held by " + owner + " until " + leaseUntil; // still leased
            owner = w; token++; leaseUntil = t + 30; return "granted token " + token + ", lease until " + leaseUntil; // new owner
        }                                                                       // end claim
        if (tok != token || t >= leaseUntil) return "REJECTED (token " + tok + ", current " + token + (t >= leaseUntil && tok == token ? ", lease expired" : "") + ")"; // stale or expired
        if (op.equals("heartbeat")) { leaseUntil = t + 30; return "lease extended to " + leaseUntil; } // keep it
        owner = null; return "result accepted";                                 // complete
    }                                                                           // end act

    public static void main(String[] args) {                                    // the timeline
        String[] ev = {"0 A claim 0", "10 A heartbeat 1", "20 A heartbeat 1", "40 B claim 0", "55 B claim 0", // A stalls after 20
                       "60 A heartbeat 1", "61 A complete 1", "65 B heartbeat 2", "80 B complete 2"}; // A wakes up late
        for (String e : ev) { String[] p = e.split(" "); System.out.printf("t=%-3s %s %-9s -> %s%n", p[0], p[1], p[2], act(Long.parseLong(p[0]), p[1], p[2], Long.parseLong(p[3]))); } // replay
    }                                                                           // end main
}                                                                               // end class
```

```text
t=0   A claim     -> granted token 1, lease until 30
t=10  A heartbeat -> lease extended to 40
t=20  A heartbeat -> lease extended to 50
t=40  B claim     -> refused: held by A until 50
t=55  B claim     -> granted token 2, lease until 85
t=60  A heartbeat -> REJECTED (token 1, current 2)
t=61  A complete  -> REJECTED (token 1, current 2)
t=65  B heartbeat -> lease extended to 95
t=80  B complete  -> result accepted
```

**Dry run:**

| t | Who | Action | Lease state after | Why |
|---|---|---|---|---|
| 0 | A | claim | A, token 1, until 30 | free |
| 10, 20 | A | heartbeat | until 40, then 50 | still working |
| 40 | B | claim | refused | A's lease runs to 50 |
| 55 | B | claim | B, token 2, until 85 | A went silent; lease expired at 50 |
| 60, 61 | A | heartbeat, complete | unchanged | token 1 is stale: rejected |
| 65, 80 | B | heartbeat, complete | done | token 2 is current |

- **Heartbeat well inside the lease** (every third of it), and set the lease near the job's normal duration: too short and healthy workers lose runs; too long and a crash delays the retry. SQS's default is 30 seconds and it can be extended up to 12 hours from first receipt.
- **The token must be checked where the effect happens:** the runs table (`UPDATE … WHERE run_id = ? AND token = ?`) and, ideally, the downstream system too; otherwise a stalled worker can still send the email after losing its lease.
- **Even so, the job may run twice** (A may have done half its work before stalling), which is why runs must be idempotent (section 14).

## 11. Deep dive: missed runs and catch-up policies
> **In one line:** when the scheduler was down or workers were saturated, decide per job what to do with the scheduled times that passed: run them all (catch up), run only the latest one, or skip runs older than a deadline; running them all after a long outage is a self-inflicted stampede.
>
> **Picture:** the office reopens after a power cut with a pile of cards whose times have passed; some journeys are still worth making, most only once, and some not at all.

Two scenarios from the Kubernetes CronJob documentation's style of examples: an every-minute job with the scheduler down from 08:29 until 10:21, and a backup at 02:00 and 14:00 with the scheduler down from 01:50 until 09:30 (or 10:30), with an 8-hour deadline:

```java
import java.util.*;                                                             // lists

public class MissedRuns {                                                       // what to run after an outage
    static String hm(int m) { return String.format("%02d:%02d", m / 60, m % 60); } // minutes -> HH:MM

    static void decide(String name, List<Integer> sched, int down, int back, String policy, int deadline) { // one case
        List<Integer> missed = new ArrayList<>();                               // times in (down, back]
        for (int s : sched) if (s > down && s <= back) missed.add(s);           // passed while down
        String out;                                                             // the decision
        if (missed.isEmpty()) out = "nothing missed";                           // lucky
        else if (policy.equals("catch_up")) out = "run all " + missed.size() + " now (" + hm(missed.get(0)) + " .. " + hm(missed.get(missed.size() - 1)) + ")"; // stampede
        else {                                                                  // run_latest or skip_after
            int latest = missed.get(missed.size() - 1);                         // most recent missed time
            if (policy.equals("skip_after") && back - latest > deadline) out = "skip " + hm(latest) + " (" + (back - latest) + " min late > " + deadline + "), wait for the next time"; // too late
            else out = "run once for " + hm(latest) + " (" + missed.size() + " missed, " + (missed.size() - 1) + " dropped)"; // one run
        }                                                                       // end policies
        System.out.printf("%-14s %-10s back %s: %s%n", name, policy, hm(back), out); // one line
    }                                                                           // end decide

    public static void main(String[] args) {                                    // the cases
        List<Integer> everyMin = new ArrayList<>(); for (int m = 8 * 60 + 30; m < 24 * 60; m++) everyMin.add(m); // from 08:30
        for (String p : new String[]{"catch_up", "run_latest"}) decide("every minute", everyMin, 8 * 60 + 29, 10 * 60 + 21, p, 0); // long outage
        List<Integer> backup = List.of(2 * 60, 14 * 60);                        // twice a day
        decide("backup", backup, 110, 9 * 60 + 30, "skip_after", 480);         // back in time
        decide("backup", backup, 110, 10 * 60 + 30, "skip_after", 480);        // too late
    }                                                                           // end main
}                                                                               // end class
```

```text
every minute   catch_up   back 10:21: run all 112 now (08:30 .. 10:21)
every minute   run_latest back 10:21: run once for 10:21 (112 missed, 111 dropped)
backup         skip_after back 09:30: run once for 02:00 (1 missed, 0 dropped)
backup         skip_after back 10:30: skip 02:00 (510 min late > 480), wait for the next time
```

- **Pick the policy by meaning:** a report for each hour may need every missed hour (catch up, but rate-limited); a cache refresh only needs the latest; a backup taken 9 hours late is pointless, so skip after a deadline, as in Kubernetes' own example of allowing a twice-daily backup to start up to 8 hours late.
- **Kubernetes' rule:** with more than 100 missed schedules, the CronJob controller records a `TooManyMissedTimes` warning and starts only the most recent one; and since it checks every 10 seconds, a starting deadline under 10 seconds may never be met.
- **Catching up safely:** enqueue missed runs with a limit (say 10 a minute per job) and lower priority, so the recovery doesn't crush workers and downstream services.

## 12. Deep dive: overlapping runs
> **In one line:** when a run is still going at the next scheduled time, a policy decides: allow both (default in Kubernetes), forbid the new one (skip it), or replace the old one (stop it and start the new one); each has a failure mode, so pick per job.
>
> **Picture:** the 10:10 train hasn't left the platform when the 10:20 is due: squeeze both in, cancel the 10:20, or send the 10:10 away half-loaded.

A job scheduled every 10 minutes; the runs take 5, 25, 5, 5, 15 and 5 minutes. A run is "still running" at time t if start ≤ t < end; the log shows each run's planned start and end, so a killed run never reaches its planned end:

```java
import java.util.*;                                                             // lists, joiners

public class Overlap {                                                          // Allow, Forbid, Replace
    public static void main(String[] args) {                                    // six scheduled runs
        int[] at = {0, 10, 20, 30, 40, 50}, dur = {5, 25, 5, 5, 15, 5};         // schedule (min) and run length
        for (String policy : new String[]{"Allow", "Forbid", "Replace"}) {      // each policy
            List<int[]> running = new ArrayList<>(); StringJoiner log = new StringJoiner(" "); // {start, end, index}; events
            int maxConc = 0, skipped = 0, killed = 0, completed = 0;            // counters
            for (int i = 0; i < at.length; i++) {                               // each scheduled time
                int t = at[i];                                                  // now
                for (Iterator<int[]> it = running.iterator(); it.hasNext(); ) { int[] r = it.next(); if (r[1] <= t) { completed++; it.remove(); } } // finished ones
                if (!running.isEmpty() && policy.equals("Forbid")) { skipped++; log.add("skip@" + t); continue; } // previous still running
                if (!running.isEmpty() && policy.equals("Replace")) { for (int[] r : running) log.add("kill#" + r[2] + "@" + t); killed += running.size(); running.clear(); } // stop it
                running.add(new int[]{t, t + dur[i], i}); log.add("#" + i + ":" + t + "-" + (t + dur[i])); // start this run
                maxConc = Math.max(maxConc, running.size());                    // peak overlap
            }                                                                   // end schedule
            completed += running.size();                                        // the rest finish
            System.out.printf("%-7s %s | completed %d, skipped %d, killed %d, max at once %d%n", policy, log, completed, skipped, killed, maxConc); // summary
        }                                                                       // end policies
    }                                                                           // end main
}                                                                               // end class
```

```text
Allow   #0:0-5 #1:10-35 #2:20-25 #3:30-35 #4:40-55 #5:50-55 | completed 6, skipped 0, killed 0, max at once 2
Forbid  #0:0-5 #1:10-35 skip@20 skip@30 #4:40-55 skip@50 | completed 3, skipped 3, killed 0, max at once 1
Replace #0:0-5 #1:10-35 kill#1@20 #2:20-25 #3:30-35 #4:40-55 kill#4@50 #5:50-55 | completed 4, skipped 0, killed 2, max at once 1
```

**Dry run (the moments that differ):**

| Time | Still running | Allow | Forbid | Replace |
|---|---|---|---|---|
| 20 | #1 (10–35) | start #2 alongside | skip | kill #1, start #2 |
| 30 | Allow/Forbid: #1 | start #3 alongside | skip | (#1 gone) start #3 |
| 50 | #4 (40–55) | start #5 alongside | skip | kill #4, start #5 |

- **Allow** can pile up runs if each is slower than the interval (and two runs may fight over the same data).
- **Forbid** keeps one at a time but silently drops runs; Kubernetes counts those as missed, and with a starting deadline may still start one when the previous finishes.
- **Replace** keeps the latest, but a job that always takes longer than its interval never completes (#1 and #4 were killed): watch for "killed" counts.
- **Implement with a per-job lock or a check on the runs table** ("any run of this job in status running?") inside the same transaction that creates the new run.

## 13. Deep dive: spreading load with jitter and back-off
> **In one line:** spread runs scheduled for the same instant by a stable hash of the job id within a window, and retry failures with exponentially growing, capped delays (plus jitter) up to a limit, then send them to a dead-letter queue.
>
> **Picture:** instead of everyone leaving the office at 17:00 sharp, each person gets a fixed minute between 17:00 and 17:59; and a porter who finds a door locked comes back after 30 seconds, then a minute, then two, never more than ten, and after six tries leaves a note for the manager.

6,000 jobs scheduled for second 0 of the hour, spread over 60 seconds by a multiplicative hash of the job id; then one failing run's retry schedule (base 30 s, doubling, cap 600 s, 6 retries):

```java
public class Spread {                                                           // jitter and back-off
    public static void main(String[] args) {                                    // two demonstrations
        int jobs = 6_000; int[] perSecond = new int[60];                        // jobs and a histogram
        for (long id = 1; id <= jobs; id++) perSecond[(int) ((id * 2654435761L % 4294967296L) % 60)]++; // stable offset per job
        int min = Integer.MAX_VALUE, max = 0; for (int c : perSecond) { min = Math.min(min, c); max = Math.max(max, c); } // spread quality
        System.out.printf("no jitter: %,d runs in second 0; hashed over 60 s: %d to %d per second (ideal %d)%n", jobs, min, max, jobs / 60); // flattened
        long base = 30, cap = 600, at = 0;                                      // back-off settings; time of the failure
        for (int attempt = 1; attempt <= 6; attempt++) {                        // retries
            long delay = Math.min(cap, base << (attempt - 1));                  // 30, 60, 120, ... capped
            at += delay;                                                        // when it runs
            System.out.printf("retry %d after %4d s, at t=%5d s%n", attempt, delay, at); // the schedule
        }                                                                       // end retries
        System.out.println("still failing -> dead-letter queue + alert");       // give up
    }                                                                           // end main
}                                                                               // end class
```

```text
no jitter: 6,000 runs in second 0; hashed over 60 s: 98 to 102 per second (ideal 100)
retry 1 after   30 s, at t=   30 s
retry 2 after   60 s, at t=   90 s
retry 3 after  120 s, at t=  210 s
retry 4 after  240 s, at t=  450 s
retry 5 after  480 s, at t=  930 s
retry 6 after  600 s, at t= 1530 s
still failing -> dead-letter queue + alert
```

- **Stable jitter:** hashing the job id gives each job the same offset every hour, so its runs stay evenly spaced, and the spike (2.9 million runs in one second in our estimate) becomes about 48,600 a second over the first minute.
- **Back-off with jitter for retries:** many runs failing together (a downstream outage) would otherwise retry in lockstep; add a random part (for example a random delay between half and all of the computed delay).
- **Caps and limits:** a cap stops delays growing to hours; a maximum number of attempts plus a dead-letter queue stops endless retries (SQS's documentation recommends DLQs for messages that keep failing).
- **Separate "failed" from "timed out":** a timeout might mean the work actually happened, so the retry must be idempotent.

## 14. Deep dive: idempotent runs
> **In one line:** exactly-once execution isn't possible across crashes and network failures, so aim for at-least-once delivery with effects applied once: the run key (job id, scheduled time) is unique when runs are created and is the idempotency key for every side effect.
>
> **Picture:** two clerks both write a slip for the same 02:00 departure, but the slip book refuses a second slip with the same number; and the destination stamps each slip number only once, however many porters show up with it.

Two schedulers overlap during a shard handover, and a worker's run is retried after its lease expired:

```java
import java.util.*;                                                             // sets

public class RunKeys {                                                          // duplicates made harmless
    public static void main(String[] args) {                                    // what actually arrives
        String[] ev = {"S1 create job7@02:00", "S2 create job7@02:00", "S1 create job8@02:00", // S2 took over the shard
                       "W1 effect job7@02:00", "W2 effect job7@02:00", "W3 effect job8@02:00", // W2 retried after W1's lease expired
                       "S2 create job7@03:00", "W2 effect job7@03:00"};                  // the next hour
        int runsNaive = 0, effectsNaive = 0; Set<String> runs = new HashSet<>(), effects = new HashSet<>(); // two worlds
        for (String e : ev) {                                                   // each event
            String[] p = e.split(" ");                                          // who, action, run key
            if (p[1].equals("create")) { runsNaive++; System.out.printf("%-26s naive: new run row | keyed: %s%n", e, runs.add(p[2]) ? "new run row" : "duplicate key, ignored"); } // unique run key
            else { effectsNaive++; System.out.printf("%-26s naive: effect applied | keyed: %s%n", e, effects.add(p[2]) ? "effect applied" : "already applied, skipped"); } // idempotent effect
        }                                                                       // end events
        System.out.printf("naive: %d runs, %d effects | keyed: %d runs, %d effects%n", runsNaive, effectsNaive, runs.size(), effects.size()); // totals
    }                                                                           // end main
}                                                                               // end class
```

```text
S1 create job7@02:00       naive: new run row | keyed: new run row
S2 create job7@02:00       naive: new run row | keyed: duplicate key, ignored
S1 create job8@02:00       naive: new run row | keyed: new run row
W1 effect job7@02:00       naive: effect applied | keyed: effect applied
W2 effect job7@02:00       naive: effect applied | keyed: already applied, skipped
W3 effect job8@02:00       naive: effect applied | keyed: effect applied
S2 create job7@03:00       naive: new run row | keyed: new run row
W2 effect job7@03:00       naive: effect applied | keyed: effect applied
naive: 4 runs, 4 effects | keyed: 3 runs, 3 effects
```

- **Unique run key:** a unique constraint on (job id, scheduled time) makes run creation idempotent, so scheduler overlaps and retries are harmless; Kubernetes, for comparison, admits a CronJob may create two Jobs or none for one schedule time and asks for idempotent Jobs.
- **Pass the key downstream:** the job's target (an API, an email sender, a payment) receives the run key as its idempotency key (Day 17's pattern), so a second delivery doesn't repeat the effect.
- **Make the job itself safe:** "set the report for 2026-12-05 to X" (an overwrite) is naturally idempotent; "add 1 to a counter" is not.

## 15. Deep dive: dependencies, fairness, high availability, time and operations
> **In one line:** run dependent jobs from a DAG when their parents succeed, give tenants and priorities separate queues with quotas, keep one scheduler owner per shard through coordination-service leases, trust one clock (the database's), and watch lateness, queue depth, failures and the dead-letter queue.
>
> **Picture:** some journeys wait for a connecting train, express trains have their own platform, every drawer has exactly one clerk, the office follows one master clock, and the board shows any train running late.

- **Dependencies:** a workflow is a DAG of tasks; a task's run is created when all its parents' runs for the same logical date have succeeded (this is what workflow schedulers such as Apache Airflow do); a failed parent blocks children and alerts.
- **Fairness and priorities:** separate ready queues per priority and per large tenant; workers pull with weighted fair sharing; per-tenant quotas on concurrent runs and runs per minute stop one team's 10-million-job backfill from starving everyone.
- **Scheduler high availability:** shard ownership is a lease in etcd or ZooKeeper (Day 5's consensus and fencing ideas); a scheduler that loses its lease stops immediately; the new owner continues from `next_run_at`, and the unique run key absorbs any overlap.
- **Clocks:** schedulers use the database's time (or a well-synchronised clock with a safety margin) rather than each machine's own, so skew doesn't fire jobs early; Kubernetes' "too many missed start times" warning even suggests checking clock skew.
- **Time zones and DST:** store the schedule with its zone, compute fire times in that zone, and define what happens to skipped and repeated local times.
- **Updates and deletes:** changing a schedule recomputes `next_run_at`; deleting or pausing a job stops new runs but lets running ones finish (or cancels them if asked); versions on job rows stop lost updates.
- **Observability:** lateness percentiles per shard, ready-queue depth, runs per state, failure and retry rates, dead-letter size, and per-tenant usage; alert when lateness or dead letters grow.
- **Failures:** a crashed worker's runs come back when their leases expire; a crashed scheduler's shards move to another owner; a database failover pauses scheduling briefly, and the missed-run policy decides what happens to times that passed; a whole region failing needs the jobs database replicated to another region and a policy on which side owns the shards.

## 16. Common mistakes
> **In one line:** the usual slips are one cron box with no failover, scanning every job each tick, running jobs inside the scheduler, leases without fencing, catching up hundreds of missed runs at once, and assuming exactly-once.
>
> **Picture:** one clerk with one clock, reading every card in the cabinet each minute, carrying parcels himself, and never checking whose slip is current.

1. **A single crontab machine** as the company scheduler: one failure stops every job and nobody notices the missed runs.
2. **Scanning all jobs every tick** instead of an index or buckets on `next_run_at`.
3. **Running the work inside the scheduler process**, so one slow job delays every other job's start.
4. **Computing the next fire time from "now"** instead of from the scheduled time, so the schedule drifts after slow runs.
5. **Leases without heartbeats**, so long jobs lose their lease and run twice; or leases far longer than needed, so crashed runs wait ages to retry.
6. **No fencing tokens**, so a stalled worker overwrites the result of the worker that replaced it (section 10: A's late writes were rejected only because of the token).
7. **Catching up every missed run after an outage** (112 runs at once in section 11) instead of choosing run-latest or skip-after per job.
8. **Allowing overlap for jobs that touch the same data**, or Replace for jobs that always run longer than their interval (they never finish).
9. **Everyone at second 0 of the hour** with no jitter (2.9 million runs in one second in the estimate).
10. **Retries without back-off, cap or limit**, hammering a struggling service forever; no dead-letter queue.
11. **Believing in exactly-once** and skipping the unique run key and idempotent effects.
12. **Each machine's own clock and time zone** deciding when jobs fire, so skew and daylight-saving changes fire jobs early, late or twice.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call a job scheduler designed.
>
> **Picture:** the station office's opening checklist.

- [ ] Requirements: schedule types (cron with time zone, interval, one-off), targets, retries, policies for missed and overlapping runs, history, dependencies, priorities, timeliness target?
- [ ] Estimates: jobs, runs per day and per second, the top-of-the-hour spike, definition and history storage?
- [ ] API: job CRUD, pause and resume, run now, run history; worker claim, heartbeat and complete with tokens?
- [ ] Data model: jobs with `next_run_at`, due index or buckets, runs keyed by (job, scheduled time), history partitions, ready queues, dead letters?
- [ ] Scheduling: next fire time computed from the scheduled time, in the job's zone, with DST rules?
- [ ] Finding due work: per-shard owners, tick length, batch size, lateness metric, timing wheels for short timers?
- [ ] Execution: ready queues, workers pulling, leases with heartbeats, fencing tokens checked where effects happen?
- [ ] Missed runs: catch up (rate-limited), run latest, or skip after a deadline, per job?
- [ ] Overlap: allow, forbid or replace, enforced atomically when creating a run?
- [ ] Load: stable jitter for popular times, exponential back-off with jitter and caps, maximum attempts, dead-letter queue?
- [ ] Correctness: unique run keys, idempotency keys passed downstream, idempotent job design?
- [ ] Operations: shard ownership leases, one trusted clock, fairness and quotas, dependencies, metrics and alerts, region failover?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How does the scheduler find jobs that are due?**
Each job row stores its next run time, indexed (or placed in per-minute buckets). Every tick, each shard's scheduler reads the rows whose time has passed, up to a batch size, creates runs and pushes them to a queue, then sets the next run time.

**Q2. How do you avoid two schedulers firing the same job?**
Each shard has one owner at a time, held by a lease in etcd or ZooKeeper. In case of overlap at a handover, the run key (job id, scheduled time) is unique, so the second insert fails harmlessly.

**Q3. What happens when a worker crashes mid-job?**
It stops heartbeating, its lease expires, and the run becomes available again (like an SQS message after its visibility timeout). Another worker picks it up with a higher fencing token, so any late write from the old worker is rejected.

**Q4. Why fencing tokens if you already have leases?**
A worker can pause (garbage collection, network) past its lease without knowing it. When it wakes it still thinks it owns the run; the token check at the database or the downstream service is what stops its stale writes.

**Q5. Can you guarantee exactly-once execution?**
Not across crashes and networks. We guarantee at-least-once and make effects happen once: unique run keys, idempotency keys passed to downstream systems, and idempotent job logic. Kubernetes says the same about CronJobs.

**Q6. What do you do with runs missed during an outage?**
A per-job policy: catch up all of them (rate-limited), run only the latest, or skip anything older than a deadline. Kubernetes starts only the most recent one if more than 100 were missed, and supports a starting deadline.

**Q7. What if a run is still going when the next one is due?**
Allow both, forbid the new one, or replace the old one, chosen per job. Forbid is safest for jobs that touch the same data; Replace suits jobs where only the latest matters, as long as they can finish within the interval.

**Q8. How do you handle the midnight spike?**
Spread runs with a stable jitter (a hash of the job id within a window), encourage odd minutes, scale workers for the peak, and give big tenants quotas so their runs queue behind their own limits.

**Q9. How do retries work?**
Exponential back-off with a cap and jitter (30 s, 60 s, 120 s… up to 10 minutes), a maximum number of attempts, then a dead-letter queue and an alert. Timeouts are retried too, so jobs must be idempotent.

**Q10. How do you handle time zones and daylight saving?**
Store the schedule with its time zone and compute fire times in it; define what happens to local times skipped or repeated by clock changes; use UTC where possible.

**Q11. How do you support dependencies?**
Model a workflow as a DAG; create a task's run when all its parents' runs for the same logical date succeed; failed parents block children and alert.

**Q12. How do you know the scheduler is healthy?**
Lateness (started at minus scheduled for) per shard, ready-queue depth, failure and retry rates, dead-letter size, and per-tenant usage, with alerts when lateness or dead letters grow.

## 19. Scenario-based questions
> **In one line:** real situations and the fix to reach for.
>
> **Picture:** the station office's incident log.

1. **The cron server died on Friday and nobody noticed until Monday.** Single machine, no alerting; a replicated scheduler with shard leases, plus alerts on missed runs and lateness.
2. **Every job starts 40 seconds late at the top of the hour.** The herd at second 0; stable jitter, more workers at the peak, quotas.
3. **A report job ran twice and emailed customers twice.** Duplicate runs after a lease expiry; idempotency key (job, scheduled time) passed to the email service.
4. **A stalled worker overwrote the newer result.** No fencing; check the token in the runs table and downstream.
5. **After a 2-hour outage the scheduler fired 120 runs of the same job.** Catch-up policy; run-latest or skip-after-deadline, rate-limited catch-up only where every run matters.
6. **A sync job runs every 5 minutes but takes 8, and runs pile up.** Allow policy; forbid overlap or fix the job; alert on overlap.
7. **A job under Replace never completes.** It always runs longer than its interval; change the interval or the policy.
8. **Daily jobs ran an hour early after a clock change.** Schedules computed in the server's zone; store the zone per job and handle DST explicitly.
9. **One team's backfill of 10 million runs delayed everyone.** No fairness; per-tenant queues, quotas and lower priority for backfills.
10. **A downstream outage turned into a retry storm.** No back-off or jitter; exponential back-off with jitter, caps and a circuit breaker.
11. **Some jobs fire a few seconds early.** Clock skew between scheduler machines; use the database's time or a synchronised clock with a margin.
12. **The jobs table query takes 3 seconds each tick.** Full scans; an index or buckets on `next_run_at`, and shards.
13. **A failing job retried forever and filled the logs.** No maximum attempts; limit retries and send to a dead-letter queue with an alert.
14. **Product wants "remind me in 3 days" for 200 million users.** One-off delayed tasks: store with their due time in buckets or a timing wheel backed by the database, the same lease and idempotency rules, and spread the due times.

## 20. Practice tasks
> **In one line:** change the programs above and predict the result before running them.
>
> **Picture:** practice shifts in the station office.

1. In `Estimate`, assume only 2% of each hour's runs are due in second 0. How many runs land in that second?
2. In `NextFire`, ask from 09:31 for "*/20 8-10 * * *". What are the next three times?
3. In `DueBuckets`, add a run with batch 3 and a 5-second tick. What's the worst lateness?
4. In `Lease`, make the lease 60 seconds. Is B's claim at t = 55 granted?
5. In `MissedRuns`, give the backup a 12-hour deadline. What happens when the scheduler is back at 10:30?
6. In `Overlap`, change the second run's length from 25 to 15 minutes. What changes for Forbid and Replace?
7. In `Spread`, cap the back-off at 300 seconds. When does the sixth retry run?
8. In `RunKeys`, add "S1 create job8@02:00" again at the end. What do the naive and keyed counts become?
9. Practice set: `day-19-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the station office's pocket card.

- Requirements: cron (with time zone), interval and one-off jobs; start within seconds; retries; missed-run and overlap policies; history; at-least-once with idempotency.
- Estimates: 700 million runs a day = 8,102/s average; 2.9 million due in second 0 of an hour without jitter (48,611/s spread over a minute); 50 GB of definitions; 140 GB of history a day.
- Scheduling: store `next_run_at`; compute the next time from the scheduled time in the job's zone; DST rules.
- Due work: per-shard owners, index or minute buckets, batch size (capacity) and tick (granularity) both cause lateness; timing wheels for short timers.
- Execution: ready queues, workers with leases and heartbeats (SQS: 30 s default, up to 12 h), fencing tokens checked where effects happen.
- Missed runs: catch up, run latest, or skip after a deadline (Kubernetes starts only the latest after more than 100 missed; it checks every 10 s).
- Overlap: Allow (Kubernetes' default), Forbid, Replace; each has a failure mode.
- Load: stable hashed jitter; back-off 30, 60, 120, 240, 480, 600 s, then a dead-letter queue.
- Correctness: unique run key (job, scheduled time) as the idempotency key; exactly-once effects, at-least-once delivery.
- Operations: shard leases in etcd/ZooKeeper, the database's clock, DAG dependencies, fairness and quotas, lateness and dead-letter alerts.

---

**Next:** [Quiz 1: Days 1–5](revision/quiz-01.md): the building blocks (estimation, scaling, caching, databases, consistency) tested without the notes, then quizzes 2 to 4, four mock interviews, the master sheet and the scenario bank.
