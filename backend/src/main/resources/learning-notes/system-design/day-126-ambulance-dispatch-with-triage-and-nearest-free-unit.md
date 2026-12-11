# System Design Day 126: An Emergency Ambulance Dispatch Service: Triage P1/P2/P3, the Nearest Free Ambulance by Road Time, a Priority Queue When None Is Free, a P1 Call Taking an Ambulance from a P3 Call, and the Nearest Hospital with a Free Bay, like India's 108

**Goal:**
- Design the system end to end. People phone an emergency number. A **call taker** asks a few questions and gives the call a **priority** (P1 = life-threatening, P2 = serious, P3 = can wait). The system sends the **nearest free ambulance** (a **unit**), measured in **road minutes**, not straight-line kilometres. When nothing is free, calls wait in a **priority queue**. A P1 call may **take** a unit that is on its way to a P3 call. After treatment at the scene, the unit takes the patient to the **nearest hospital with a free emergency bay**, hands over, and drives back to its base, where it can be sent again **while it is still driving**.
- Understand the core idea in three parts:
  - **Response time** (call to arrival at the scene) is what saves lives, and it is mostly **distance**, then **waiting** when the fleet is busy.
  - **Priority** decides who waits when there aren't enough units; it can't make a unit appear.
  - **One unit, one job:** the dispatcher must never send a unit to two calls, and must never lose a call.
- Know the trade-offs, measured in the lab: priority queue vs first-come-first-served; preemption vs none; "nearest" vs "first free unit in the list"; returning units free vs not; bays checked vs ignored.
- Know the numbers:
  - A state of 8 crore people: 30,000 calls a day, 8,000 dispatches, **5.6 a minute** (13.7 at the evening peak). Traffic is small; **the hard part is correct, fast decisions and enough units in the right places**.
  - Little's law: 8,000 trips × 90 minutes / 1,440 = **500 units busy on average**, 1,000 units for 50% busy, but **1,235 busy at once** at the peak rate: a fleet sized for the average queues every evening.
  - In the lab (12 units, 30 days, 3,404 calls): P1 mean response **47.1 min** with nearest + priority, **37.0** with preemption, **97.9** first-come-first-served, **59.3** "first free unit by id".
- Ready for: "Design an ambulance dispatch system", "How do you find the nearest ambulance?", "What if no ambulance is free?", "How do you stop one ambulance being sent twice?", "How many ambulances do we need?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real dispatch data was used.** The rules are **my own lab rules**, a simplification of how such services work as I remember it (from memory): the priority names, the scene times (15/12/10 minutes), a 15-minute handover, a bay held 120 minutes, and the 15-minute "good response" line are my assumptions. 108 is India's emergency ambulance number in many states; how its software works inside is not known to me, so this is **a design of my own, not a description of 108**. The state-size inputs of the estimates are assumptions too.
- **The map** is a 40 × 40 km grid; a unit drives 2 minutes per km on an L-shaped route (x first, then y). Real roads need a road graph and traffic; the grid keeps the lab small and exact.
- `AmbEst` and `AmbSim` print the same output every run: the same md5 on 6 runs (`3c571d61` and `ec70243d`). The pasted outputs are a 7th run.
- **The simulation (`AmbSim`), with its checks:** a tiny world (2 units, 2 hospitals with 1 bay each, 5 calls, every step traced) and a full world (12 units, 5 hospitals with 4 bays, 30 days, 3,404 calls: 0.05 calls a minute, 3.5 times that from 18:00 to 22:00). The same calls run under 4 policies.
  - **An independent ledger** replays the event log with its own state (its own unit status, its own position rule, its own bay counts) and checks:
    - a unit is sent only when the ledger says it is free (or it was just taken from a P3 call in the same minute)
    - the "from" position is where the ledger says the unit is, and the travel time is 2 × the road distance
    - no free unit is nearer, by (travel, id) (by id for `LOWEST_ID`)
    - inside a minute, calls are sent in (priority, call time, id) order (call time, id for FIFO), using the **original** call time
    - a preemption happens only when no unit is free, takes a unit on its way to a **P3** call that hasn't arrived, and puts that call back in the queue
    - arrival = sent + travel; leaving = arrival + scene time; the hospital is the nearest with a free bay, or the nearest of all if none is free (counted)
    - at the end of every minute, the queue the ledger expects equals the dispatcher's queue, and **no unit is free while a call waits**
    - **nothing lost:** every call is finished, on its way, or waiting
  - **0 failed checks** in 258,538 for all 4 policies. **10 planted bugs** must each fail a check, and all 10 do.
- **An independent check:** `xcheck.py` reads the dumped world and Java's answers and re-runs the whole `NEAREST_PREEMPT` policy in plain Python (dicts for units, `min` with tuple keys, its own route rule). It compares every call's unit, dispatch minute, scene minute, hospital and free minute: **0 of 3,404 differ**. A test of the test changes the free minute on 100 random calls in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - **The first full world was overloaded:** 0.11 calls a minute all day kept every unit busy 100% of the time, and P3 calls waited **9,000 minutes on average**. That world only shows a broken service. I lowered the rate and added an evening peak (above), so the fleet copes on average and queues build at the peak, which is the interesting case.
  - **A planted bug that couldn't fail:** my first `UNIT_USED_TWICE_IN_A_MINUTE` skipped the "already sent this minute" set, but a unit that was sent is no longer free anyway, so it **never** happened (0 failed checks). The bug now treats a unit sent this minute as still free (the real mistake: marking units busy only at the end of the loop). It fails 617 checks.
  - **A weak spot:** with the lighter load, `PREEMPTED_CALL_LOSES_ITS_PLACE` (the taken-from P3 call goes to the back of the queue) fails only **7** checks, and it failed **0** before the evening peak existed: it needs another P3 call waiting with a call time in between. The lesson: **a rule is tested only where the load makes it matter.**
  - I relabelled the bug heading and the "units busy" column (it counts minutes on calls, sent to free, not the drive home) before the final run.

---

## 1. The problem
> **In one line:** send the right ambulance, to the right call, in the right order, and never send one ambulance to two places.
>
> **Picture:** a control room with a big wall map: dots for ambulances, flashing pins for calls, and one person deciding which dot goes to which pin, minute after minute.

A patient's chance depends on minutes. The dispatcher's job each minute: look at the waiting calls, most urgent first; for each, find the free unit that can get there soonest; if none is free and the call is life-threatening, consider taking a unit from a call that can wait. Then follow every unit through its trip, and pick a hospital that can actually take the patient.

## 2. Key definitions
- **Call:** one request for help, with a place, a time and a priority.
- **Triage / priority:** sorting calls by urgency. **P1** life-threatening, **P2** serious, **P3** can wait (my lab's three levels).
- **Unit:** one ambulance with its crew and a **base** (where it waits).
- **Response time:** from the call to the unit reaching the scene. The **90th percentile** (p90): 90% of calls were reached within this time.
- **Free:** idle at base, or **returning** to base (it can turn around).
- **Preemption:** taking a unit away from a lower-priority call that it hasn't reached yet.
- **Bay:** an emergency bed at a hospital; the lab holds one per patient for 120 minutes after arrival.
- **Overflow:** no hospital has a free bay; the patient goes to the nearest hospital anyway (and waits there).
- **Little's law:** the average number busy = arrival rate × time each one takes.
- **AVL:** automatic vehicle location, the GPS pings each unit sends (from memory, the usual term).

## 3. Step 1: requirements
**Functional:**
- Take a call: caller number, location (from the phone or the call taker), complaint, priority.
- Dispatch: choose a unit, notify the crew, track it to the scene, to the hospital and back.
- Queue calls when nothing is free; re-prioritise; allow a P1 to take a unit from a P3 call.
- Choose a hospital with a free bay; tell the hospital the patient is coming.
- Show supervisors the live map and the queue; report response times per priority and per district.

**Non-functional:**
- **Fast:** a dispatch decision in under a second; the call taker shouldn't wait for the computer.
- **Correct:** one unit, one job; no call lost, ever, even when a server dies mid-decision.
- **Available:** 24 × 7; when the system is down, the control room must keep working on paper and radio, and the system must catch up afterwards.
- **Auditable:** every decision kept with who, when and why (complaints and inquiries happen).

**Out of scope today:** the medical triage questions themselves, crew rosters, fuel and maintenance, billing.

## 4. Step 2: estimates
```java
// System Design Day 126 estimates (all inputs are stated assumptions for a state of about 8 crore people, not published figures)
public class AmbEst {
    public static void main(String[] a) {
        double callsDay = 30_000, needUnit = 8_000, tripMin = 90, targetBusy = 0.5, peakFactor = 3.5, peakShare = 4.0 / 24;
        System.out.printf("calls: %,.0f a day = %.2f a second on average; %,.0f need an ambulance%n", callsDay, callsDay / 86_400, needUnit);
        double avgPerMin = needUnit / 1440, peakPerMin = needUnit / (20 + 4 * peakFactor) / 60 * peakFactor;
        System.out.printf("dispatches: %.1f a minute on average, %.1f a minute in the evening peak (3.5x for 4 hours)%n", avgPerMin, peakPerMin);
        double busy = needUnit * tripMin / 1440;                             // Little's law: units busy at once = arrival rate x time per trip
        System.out.printf("Little's law: %,.0f units busy on average; for 50%% busy: %,.0f units; at the peak rate %,.0f busy at once%n", busy, busy / targetBusy, peakPerMin * tripMin);
        double units = busy / targetBusy, pingSec = 10, pingBytes = 200;
        System.out.printf("GPS: %,.0f units x one ping per %.0f s = %.0f writes a second, %.1f GB a day (%.0f bytes each)%n", units, pingSec, units / pingSec, units / pingSec * 86_400 * pingBytes / 1e9, pingBytes);
        double handleMin = 2, shiftMin = 8 * 60 * 0.8;
        System.out.printf("call takers: %,.0f calls x %.0f min = %,.0f minutes a day = %.0f agent shifts (8 h, 80%% on calls); at the peak %.0f at once%n",
            callsDay, handleMin, callsDay * handleMin, callsDay * handleMin / shiftMin, callsDay / (20 + 4 * peakFactor) / 60 * peakFactor * handleMin);
        double recBytes = 2_000;
        System.out.printf("records: %,.0f a day x %.0f bytes = %.0f MB a day, %.1f GB a year (kept for audits)%n", callsDay, recBytes, callsDay * recBytes / 1e6, callsDay * recBytes * 365 / 1e9);
    }
}
```

Real output (JDK 21):

```text
calls: 30,000 a day = 0.35 a second on average; 8,000 need an ambulance
dispatches: 5.6 a minute on average, 13.7 a minute in the evening peak (3.5x for 4 hours)
Little's law: 500 units busy on average; for 50% busy: 1,000 units; at the peak rate 1,235 busy at once
GPS: 1,000 units x one ping per 10 s = 100 writes a second, 1.7 GB a day (200 bytes each)
call takers: 30,000 calls x 2 min = 60,000 minutes a day = 156 agent shifts (8 h, 80% on calls); at the peak 103 at once
records: 30,000 a day x 2000 bytes = 60 MB a day, 21.9 GB a year (kept for audits)
```

**What the numbers say:**
- **Traffic is tiny:** 0.35 calls a second, 100 GPS writes a second. One database with a replica handles it; this is not a scaling problem.
- **The fleet is the real number:** Little's law gives 500 units busy on average; with 1,000 units the evening peak still needs 1,235 at once, so calls queue every evening unless units are added for the peak or trips get shorter (closer bases, faster handovers).
- **People too:** 156 call-taker shifts a day, about 103 at once at the peak.
- **History is small:** 22 GB a year of call records.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `POST /calls` `{phone, lat, lon, complaint, priority}` | call taker | creates the call, returns its id; the dispatcher picks it up at once |
| `PATCH /calls/{id}` `{priority}` | call taker, supervisor | re-triage; the queue order changes |
| `POST /units/{id}/location` `{lat, lon, at}` | ambulance tablet, every 10 s | AVL ping; idempotent by (unit, at) |
| `POST /units/{id}/status` `{status, callId, at}` | crew | `AT_SCENE`, `LEFT_SCENE`, `AT_HOSPITAL`, `FREE`; checked against the expected next state |
| `POST /dispatches/{id}/accept` | crew | the crew confirms; no confirmation in 60 s → the dispatcher re-sends to the next unit (from memory, a common rule) |
| `GET /hospitals/bays?near=lat,lon` | dispatcher | free bays, nearest first |
| `GET /board` (WebSocket) | supervisors | live units, calls and queue |

## 6. Step 4: the data model
- **`call`** (`id`, `created_at`, `lat`, `lon`, `priority`, `status` WAITING/ASSIGNED/AT_SCENE/TRANSPORTING/DONE/CANCELLED, `version`).
- **`unit`** (`id`, `base`, `status` IDLE/TO_SCENE/AT_SCENE/TO_HOSPITAL/HANDOVER/RETURNING, `current_call`, `last_lat`, `last_lon`, `last_ping_at`, `version`).
- **`assignment`** (`call_id`, `unit_id`, `sent_at`, `ended_at`, `end_reason` DONE/PREEMPTED/DECLINED): the history, append-only; **a unique index on `unit_id` where `ended_at is null`** means one open assignment per unit, enforced by the database.
- **`hospital_bay_hold`** (`hospital_id`, `call_id`, `until`), and `hospital` (`id`, `lat`, `lon`, `bays`).
- **`event`** (append-only log of every state change, with the actor): the audit trail and the source for reports.

## 7. Step 5: the high-level design
- **Call intake service:** call takers' screens; writes `call` rows and a "new call" event.
- **Dispatch engine:** **one leader per region** (a district or a city), so one process decides for a region at a time. Each minute (and on every new call or status change) it reads the waiting calls and the free units **of its region** from memory, decides, and writes the assignment with a conditional update.
- **Location service:** receives AVL pings, keeps the latest position per unit in memory (and a cache), and writes the history to a time-series store.
- **Routing service:** road travel times between points (a road graph with time-of-day speeds; the lab's grid stands in for it).
- **Hospital service:** bays per hospital, updated by the hospitals and by our holds.
- **Crew app:** receives the job, sends status changes and pings, works offline and syncs later.
- **Supervisor board:** live map over WebSockets; reports from the event log.
- **Why one decider per region:** two dispatchers choosing at the same time could both pick unit 7. A single leader per region (a lease, [HLD Day 38](day-38-distributed-lock-leader-election.md)) plus the database's unique open-assignment index makes a double send impossible even during a failover.

## 8. Deep dive: the rules
- **Order of a minute:** first every unit's state changes that are due (reach the scene, leave it, reach the hospital, finish the handover, reach base), then new calls join the queue, then dispatch.
- **Dispatch order:** calls by (priority, call time, id). A call taken from a unit keeps its **original** call time, so it doesn't lose its place.
- **Nearest:** smallest road travel time from where the unit is **now**, ties by unit id. Idle units are at base; **returning** units are somewhere on the road home and can turn around.
- **Preemption:** only for a P1 call, only when no unit is free, only from a unit on its way to a **P3** call (not one already treating a patient). The nearest such unit is taken, and the P3 call goes back to the queue (from the next minute).
- **Hospital:** when leaving the scene, the nearest hospital (travel, id) with a free bay; the bay is held from then until arrival + 120 minutes. None free: the nearest hospital, counted as overflow.
- **Route:** 2 minutes per km, x first, then y; a unit's position at minute t is how far it has driven along that route.

## 9. The simulation: a tiny world, the full world, ten planted bugs
```java
import java.io.*; import java.util.*;
// System Design Day 126: an ambulance dispatch simulation (lab rules, simplified). A tiny traced world, the full world under 4 policies,
// every run checked by an independent ledger that replays the event log, then 10 planted bugs. Run: java AmbSim [dumpFile]
public class AmbSim {
    static int BUG = 0;
    static final String[] BUGS = {"", "QUEUE_IGNORES_PRIORITY", "UNIT_USED_TWICE_IN_A_MINUTE", "BAYS_IGNORED", "STRAIGHT_LINE_DISTANCE", "RETURNING_NOT_FREE",
        "PREEMPTS_P2_TOO", "PREEMPTED_CALL_LOSES_ITS_PLACE", "ARRIVES_ONE_MINUTE_LATE", "BAYS_NEVER_RELEASED", "P3_DROPPED_WHEN_NONE_FREE"};
    static final int PER_KM = 2, HANDOVER = 15, BAY_HOLD = 120; static final int[] SCENE = {0, 15, 12, 10};
    static final String[] POLICY = {"NEAREST", "NEAREST_PREEMPT", "FIFO_NEAREST", "LOWEST_ID"};
    static final int IDLE = 0, TO_SCENE = 1, ON_SCENE = 2, TO_HOSP = 3, HANDING = 4, RETURNING = 5;
    record Call(int id, int t, int x, int y, int prio) {}
    static final class Unit { int id, bx, by, state, fx, fy, tx, ty, t0, until, call = -1, hosp = -1; }
    static int travel(int ax, int ay, int bx, int by) { return PER_KM * (Math.abs(ax - bx) + Math.abs(ay - by)); }
    static int[] pos(Unit u, int t) {                                       // along the L-shaped route: x first, then y
        if (u.state == IDLE) return new int[] {u.bx, u.by};
        int steps = (t - u.t0) / PER_KM, dx = Math.abs(u.tx - u.fx), dy = Math.abs(u.ty - u.fy), sx = Math.min(steps, dx), sy = Math.min(steps - sx, dy);
        return new int[] {u.fx + Integer.signum(u.tx - u.fx) * sx, u.fy + Integer.signum(u.ty - u.fy) * sy};
    }
    static final class World {
        final int[][] bases, hosp; final int bays; final List<Call> calls; final int policy; final List<int[]> log = new ArrayList<>(); final boolean trace;
        final Unit[] u; final List<List<Integer>> bayEnds = new ArrayList<>(); final List<Integer> queue = new ArrayList<>(); final int[] origT;
        final int[] dispT, sceneT, hospOf, freeT, unitOf; int preempts, overflows; StringBuilder tr = new StringBuilder();
        World(int[][] bases, int[][] hosp, int bays, List<Call> calls, int policy, boolean trace) {
            this.bases = bases; this.hosp = hosp; this.bays = bays; this.calls = calls; this.policy = policy; this.trace = trace;
            u = new Unit[bases.length]; for (int i = 0; i < u.length; i++) { u[i] = new Unit(); u[i].id = i; u[i].bx = bases[i][0]; u[i].by = bases[i][1]; }
            for (int h = 0; h < hosp.length; h++) bayEnds.add(new ArrayList<>());
            int n = calls.size(); origT = new int[n]; dispT = new int[n]; sceneT = new int[n]; hospOf = new int[n]; freeT = new int[n]; unitOf = new int[n];
            Arrays.fill(dispT, -1); Arrays.fill(sceneT, -1); Arrays.fill(hospOf, -1); Arrays.fill(freeT, -1); Arrays.fill(unitOf, -1);
            for (Call c : calls) origT[c.id] = c.t;
        }
        void ev(int... e) { log.add(e); }
        void say(int t, String s) { if (trace) tr.append(String.format("  %3d  %s%n", t, s)); }
        int freeBays(int h, int t) { int busy = 0; for (int e : bayEnds.get(h)) if (BUG == 9 || e > t) busy++; return bays - busy; }
        void route(Unit x, int t, int tx, int ty) { int[] p = pos(x, t); x.fx = p[0]; x.fy = p[1]; x.tx = tx; x.ty = ty; x.t0 = t; }
        void advance(Unit x, int t) {
            while (x.state != IDLE && x.until <= t) {
                Call c = x.call >= 0 ? calls.get(x.call) : null;
                if (x.state == TO_SCENE) { x.state = ON_SCENE; sceneT[c.id] = x.until; ev(1, x.until, x.id, c.id); say(x.until, "unit " + x.id + " reaches call " + c.id); x.until += SCENE[c.prio]; }
                else if (x.state == ON_SCENE) {
                    int best = -1, bestAny = -1;
                    for (int h = 0; h < hosp.length; h++) {
                        int d = travel(c.x, c.y, hosp[h][0], hosp[h][1]);
                        if (bestAny < 0 || d < travel(c.x, c.y, hosp[bestAny][0], hosp[bestAny][1])) bestAny = h;
                        if ((BUG == 3 || freeBays(h, x.until) > 0) && (best < 0 || d < travel(c.x, c.y, hosp[best][0], hosp[best][1]))) best = h;
                    }
                    int over = best < 0 ? 1 : 0; if (best < 0) { best = bestAny; overflows++; }
                    int d = travel(c.x, c.y, hosp[best][0], hosp[best][1]); int leave = x.until;
                    x.fx = c.x; x.fy = c.y; x.tx = hosp[best][0]; x.ty = hosp[best][1]; x.t0 = leave; x.state = TO_HOSP; x.until = leave + d; x.hosp = best; hospOf[c.id] = best;
                    bayEnds.get(best).add(leave + d + BAY_HOLD); ev(2, leave, x.id, c.id, best, d, over); say(leave, "unit " + x.id + " leaves with call " + c.id + " for hospital " + best + (over == 1 ? " (no free bay anywhere)" : ""));
                }
                else if (x.state == TO_HOSP) { x.state = HANDING; ev(3, x.until, x.id); x.until += HANDOVER; }
                else if (x.state == HANDING) {
                    int t1 = x.until; freeT[x.call] = t1; ev(4, t1, x.id, x.call); say(t1, "unit " + x.id + " free at hospital " + x.hosp + ", heading home");
                    x.fx = hosp[x.hosp][0]; x.fy = hosp[x.hosp][1]; x.tx = x.bx; x.ty = x.by; x.t0 = t1; x.call = -1;
                    x.state = RETURNING; x.until = t1 + travel(x.fx, x.fy, x.bx, x.by);
                }
                else { x.state = IDLE; ev(5, x.until, x.id); }
            }
        }
        boolean free(Unit x) { return x.state == IDLE || (BUG != 5 && x.state == RETURNING); }
        void assign(Unit x, Call c, int t, int how) {
            int[] p = pos(x, t); int d = travel(p[0], p[1], c.x, c.y);
            route(x, t, c.x, c.y); x.state = TO_SCENE; x.until = t + d + (BUG == 8 ? 1 : 0); x.call = c.id; dispT[c.id] = t; unitOf[c.id] = x.id;
            ev(0, t, x.id, c.id, p[0], p[1], d, how); say(t, "unit " + x.id + " sent to call " + c.id + " (P" + c.prio + ") from (" + p[0] + "," + p[1] + "), " + d + " min" + (how == 1 ? ", taken from a P3 call" : ""));
            advance(x, t);
        }
        void run(int minutes) {
            int ci = 0;
            for (int t = 0; t < minutes; t++) {
                for (Unit x : u) advance(x, t);
                while (ci < calls.size() && calls.get(ci).t == t) { Call c = calls.get(ci++); queue.add(c.id); say(t, "call " + c.id + " P" + c.prio + " at (" + c.x + "," + c.y + ")"); }
                List<Integer> order = new ArrayList<>(queue);
                Comparator<Integer> byTime = Comparator.comparingInt(i -> origT[i]);
                order.sort(policy == 2 || BUG == 1 ? byTime.thenComparingInt(i -> i) : Comparator.<Integer>comparingInt(i -> calls.get(i).prio()).thenComparing(byTime).thenComparingInt(i -> i));
                Set<Integer> taken = new HashSet<>(); List<Integer> requeue = new ArrayList<>();
                for (int id : order) {
                    Call c = calls.get(id); Unit best = null; int bestD = 0; long bestE = 0;
                    for (Unit x : u) {
                        if (BUG == 2 ? !(free(x) || taken.contains(x.id)) : !(free(x) && !taken.contains(x.id))) continue;   // bug 2: a unit sent this minute still looks free
                        int[] p = pos(x, t); int d = travel(p[0], p[1], c.x, c.y); long e = (long) (p[0] - c.x) * (p[0] - c.x) + (long) (p[1] - c.y) * (p[1] - c.y);
                        if (best == null || (policy != 3 && (BUG == 4 ? e < bestE : d < bestD))) { best = x; bestD = d; bestE = e; }
                    }
                    if (best != null) { taken.add(best.id); queue.remove((Integer) id); assign(best, c, t, 0); continue; }
                    if (policy == 1 && c.prio() == 1) {
                        Unit v = null; int vd = 0;
                        for (Unit x : u) if (x.state == TO_SCENE && !taken.contains(x.id) && calls.get(x.call).prio() >= (BUG == 6 ? 2 : 3)) {
                            int[] p = pos(x, t); int d = travel(p[0], p[1], c.x, c.y); if (v == null || d < vd) { v = x; vd = d; }
                        }
                        if (v != null) {
                            int victim = v.call; dispT[victim] = -1; unitOf[victim] = -1; requeue.add(victim); preempts++; if (BUG == 7) origT[victim] = t;
                            ev(6, t, v.id, victim); say(t, "call " + victim + " loses unit " + v.id + " to P1 call " + id + "; back in the queue");
                            taken.add(v.id); queue.remove((Integer) id); assign(v, c, t, 1); continue;
                        }
                    }
                    if (BUG == 10 && c.prio() == 3) queue.remove((Integer) id);
                }
                queue.addAll(requeue);
                int[] w = new int[queue.size() + 2]; w[0] = 7; w[1] = t; for (int i = 0; i < queue.size(); i++) w[i + 2] = queue.get(i); ev(w);
            }
        }
    }

    // ===== the independent ledger: replays the event log with its own state and checks every rule =====
    static long CHECKS;
    static int ledger(World w, int minutes) {
        int n = w.calls.size(), units = w.bases.length, fail = 0; boolean prio = w.policy != 2;
        boolean[] busy = new boolean[units]; int[] fx = new int[units], fy = new int[units], tx = new int[units], ty = new int[units], t0 = new int[units], cur = new int[units];
        int[] dT = new int[n], travelOf = new int[n], arr = new int[n], leaveT = new int[n], legT = new int[n], hOf = new int[n], doneT = new int[n], arrHosp = new int[units];
        Arrays.fill(cur, -1); Arrays.fill(doneT, -1); Arrays.fill(dT, -1); Arrays.fill(arr, -1);
        for (int i = 0; i < units; i++) { fx[i] = tx[i] = w.bases[i][0]; fy[i] = ty[i] = w.bases[i][1]; }
        List<List<Integer>> bayEnds = new ArrayList<>(); for (int h = 0; h < w.hosp.length; h++) bayEnds.add(new ArrayList<>());
        Set<Integer> waiting = new TreeSet<>(); int ci = 0, lastT = -1; long[] lastKey = null; int preemptedUnit = -1;
        java.util.function.BiFunction<Integer, Integer, int[]> at = (i, t) -> {       // the ledger's own position rule
            int s = (t - t0[i]) / PER_KM, ddx = tx[i] - fx[i], ddy = ty[i] - fy[i], sx = Math.min(s, Math.abs(ddx)), sy = Math.min(s - sx, Math.abs(ddy));
            return new int[] {fx[i] + Integer.signum(ddx) * sx, fy[i] + Integer.signum(ddy) * sy}; };
        for (int[] e : w.log) {
            int t = e[1];
            while (ci < n && w.calls.get(ci).t() <= t) waiting.add(w.calls.get(ci++).id());
            if (t != lastT) { lastT = t; lastKey = null; }
            CHECKS++;
            switch (e[0]) {
                case 0 -> {
                    int i = e[2], c = e[3]; Call cl = w.calls.get(c); int[] p = at.apply(i, t);
                    boolean ok = waiting.contains(c) && (!busy[i] || (e[7] == 1 && preemptedUnit == i)) && p[0] == e[4] && p[1] == e[5] && e[6] == travel(p[0], p[1], cl.x(), cl.y());
                    long[] key = prio ? new long[] {cl.prio(), cl.t(), c} : new long[] {cl.t(), c};
                    if (lastKey != null && Arrays.compare(key, lastKey) < 0) ok = false;
                    lastKey = key;
                    for (int j = 0; j < units; j++) if (!busy[j] && j != i) {
                        if (e[7] == 1) ok = false;                                  // a preemption only when nothing is free
                        int[] q = at.apply(j, t); int d = travel(q[0], q[1], cl.x(), cl.y());
                        if (w.policy == 3 ? j < i : (d < e[6] || (d == e[6] && j < i))) ok = false;
                    }
                    if (!ok) fail++;
                    waiting.remove(c); busy[i] = true; cur[i] = c; dT[c] = t; travelOf[c] = e[6]; fx[i] = p[0]; fy[i] = p[1]; tx[i] = cl.x(); ty[i] = cl.y(); t0[i] = t; preemptedUnit = -1;
                }
                case 6 -> { int i = e[2], v = e[3]; if (!(w.calls.get(v).prio() == 3 && cur[i] == v && arr[v] < 0)) fail++; waiting.add(v); dT[v] = -1; preemptedUnit = i; }
                case 1 -> { int c = e[3]; if (t != dT[c] + travelOf[c] || cur[e[2]] != c) fail++; arr[c] = t; }
                case 2 -> {
                    int c = e[3], h = e[4]; Call cl = w.calls.get(c); boolean ok = t == arr[c] + SCENE[cl.prio()] && e[5] == travel(cl.x(), cl.y(), w.hosp[h][0], w.hosp[h][1]);
                    int best = -1, bestAny = -1;
                    for (int k = 0; k < w.hosp.length; k++) {
                        int d = travel(cl.x(), cl.y(), w.hosp[k][0], w.hosp[k][1]); long used = bayEnds.get(k).stream().filter(x -> x > t).count();
                        if (bestAny < 0 || d < travel(cl.x(), cl.y(), w.hosp[bestAny][0], w.hosp[bestAny][1])) bestAny = k;
                        if (used < w.bays && (best < 0 || d < travel(cl.x(), cl.y(), w.hosp[best][0], w.hosp[best][1]))) best = k;
                    }
                    if (h != (best >= 0 ? best : bestAny) || (e[6] == 1) != (best < 0)) ok = false;
                    if (!ok) fail++;
                    bayEnds.get(h).add(t + e[5] + BAY_HOLD); leaveT[c] = t; legT[c] = e[5]; hOf[c] = h;
                }
                case 3 -> { int c = cur[e[2]]; if (c < 0 || t != leaveT[c] + legT[c]) fail++; arrHosp[e[2]] = t; }
                case 4 -> {
                    int i = e[2], c = e[3]; if (cur[i] != c || t != arrHosp[i] + HANDOVER) fail++;
                    doneT[c] = t; busy[i] = false; cur[i] = -1; fx[i] = w.hosp[hOf[c]][0]; fy[i] = w.hosp[hOf[c]][1]; tx[i] = w.bases[i][0]; ty[i] = w.bases[i][1]; t0[i] = t;
                }
                case 5 -> { int i = e[2]; if (busy[i] || t != t0[i] + travel(fx[i], fy[i], tx[i], ty[i])) fail++; fx[i] = tx[i]; fy[i] = ty[i]; }
                case 7 -> {                                                        // end of the minute: nothing free while someone waits
                    Set<Integer> q = new TreeSet<>(); for (int k = 2; k < e.length; k++) q.add(e[k]);
                    boolean anyFree = false; for (int j = 0; j < units; j++) anyFree |= !busy[j];
                    if (!q.equals(waiting) || (!waiting.isEmpty() && anyFree)) fail++;
                }
            }
        }
        for (int c = 0; c < ci; c++) { CHECKS++; if (!(doneT[c] >= 0 || waiting.contains(c) || dT[c] >= 0)) fail++; }   // nothing lost
        return fail;
    }

    static List<Call> makeCalls(Random r, int minutes, double p, int size) {
        List<Call> l = new ArrayList<>();
        for (int t = 0; t < minutes; t++) { int hour = t % 1440 / 60; double q0 = hour >= 18 && hour < 22 ? p * PEAK : p; while (r.nextDouble() < q0) { double q = r.nextDouble(); l.add(new Call(l.size(), t, r.nextInt(size), r.nextInt(size), q < 0.2 ? 1 : q < 0.6 ? 2 : 3)); } }
        return l;
    }
    static int[][] points(Random r, int k, int size) { int[][] a = new int[k][]; for (int i = 0; i < k; i++) a[i] = new int[] {r.nextInt(size), r.nextInt(size)}; return a; }
    static String stats(World w, int minutes) {
        StringBuilder sb = new StringBuilder();
        for (int p = 1; p <= 3; p++) {
            List<Integer> rt = new ArrayList<>(); int in15 = 0;
            for (Call c : w.calls) if (c.prio() == p && w.sceneT[c.id()] >= 0) { int v = w.sceneT[c.id()] - c.t(); rt.add(v); if (v <= 15) in15++; }
            Collections.sort(rt); double mean = rt.stream().mapToInt(x -> x).average().orElse(0);
            sb.append(String.format(" P%d %5.1f/%3d/%5.1f%%", p, mean, rt.isEmpty() ? 0 : rt.get((int) Math.ceil(0.9 * rt.size()) - 1), 100.0 * in15 / Math.max(1, rt.size())));
        }
        return sb.toString();
    }
    static final int SIZE = 40, MIN = 30 * 1440; static final double PEAK = 3.5;   // calls per minute: 0.05, and 3.5 times that from 18:00 to 22:00
    public static void main(String[] args) throws Exception {
        System.out.println("== 1. A tiny world, traced (2 units, 2 hospitals with 1 bay each, NEAREST_PREEMPT) ==");
        List<Call> tiny = List.of(new Call(0, 0, 5, 0, 3), new Call(1, 1, 1, 1, 2), new Call(2, 2, 0, 6, 1), new Call(3, 30, 9, 9, 2), new Call(4, 31, 9, 8, 2));
        World tw = new World(new int[][] {{0, 0}, {10, 10}}, new int[][] {{4, 4}, {9, 0}}, 1, tiny, 1, true); tw.run(200); System.out.print(tw.tr);
        System.out.println("  ledger: failed checks " + ledger(tw, 200));
        Random r = new Random(126); int[][] bases = points(r, 12, SIZE), hosp = points(r, 5, SIZE); List<Call> calls = makeCalls(r, MIN, 0.05, SIZE);
        System.out.printf("%n== 2. The full world: 12 units, 5 hospitals with 4 bays, 30 days, %,d calls (P1 %d, P2 %d, P3 %d) ==%n", calls.size(),
            calls.stream().filter(c -> c.prio() == 1).count(), calls.stream().filter(c -> c.prio() == 2).count(), calls.stream().filter(c -> c.prio() == 3).count());
        System.out.println("  response time (call to scene, minutes) per priority: mean / 90th percentile / share within 15 min");
        int failed = 0; World keep = null;
        for (int p = 0; p < 4; p++) {
            World w = new World(bases, hosp, 4, calls, p, false); w.run(MIN); int f = ledger(w, MIN); failed += f;
            long busyMin = 0; for (Call c : calls) if (w.freeT[c.id()] >= 0) busyMin += w.freeT[c.id()] - w.dispT[c.id()];
            System.out.printf("  %-16s%s | preemptions %d, no free bay %d, units busy %.0f%%, failed checks %d%n", POLICY[p], stats(w, MIN), w.preempts, w.overflows, 100.0 * busyMin / (12.0 * MIN), f);
            if (p == 1) keep = w;
        }
        System.out.printf("  ledger checks: %,d, failed: %d%n", CHECKS, failed);
        System.out.println("\n== 3. Planted bugs (each must fail a ledger check, all under NEAREST_PREEMPT) ==");
        int caught = 0;
        for (BUG = 1; BUG < BUGS.length; BUG++) {
            int f = 0; for (int p : new int[] {1}) { World w = new World(bases, hosp, 4, calls, p, false); w.run(MIN); f += ledger(w, MIN); }
            caught += f > 0 ? 1 : 0; System.out.printf("  %-32s failed checks: %,d%n", BUGS[BUG], f);
        }
        BUG = 0; System.out.println("caught " + caught + " of " + (BUGS.length - 1));
        if (args.length > 0) try (PrintWriter pw = new PrintWriter(args[0], "UTF-8")) {
            for (int[] b : bases) pw.println("U " + b[0] + " " + b[1]); for (int[] h : hosp) pw.println("H " + h[0] + " " + h[1] + " 4");
            for (Call c : calls) pw.println("C " + c.id() + " " + c.t() + " " + c.x() + " " + c.y() + " " + c.prio() + " " + keep.unitOf[c.id()] + " " + keep.dispT[c.id()] + " " + keep.sceneT[c.id()] + " " + keep.hospOf[c.id()] + " " + keep.freeT[c.id()]);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. A tiny world, traced (2 units, 2 hospitals with 1 bay each, NEAREST_PREEMPT) ==
    0  call 0 P3 at (5,0)
    0  unit 0 sent to call 0 (P3) from (0,0), 10 min
    1  call 1 P2 at (1,1)
    1  unit 1 sent to call 1 (P2) from (10,10), 36 min
    2  call 2 P1 at (0,6)
    2  call 0 loses unit 0 to P1 call 2; back in the queue
    2  unit 0 sent to call 2 (P1) from (1,0), 14 min, taken from a P3 call
   16  unit 0 reaches call 2
   30  call 3 P2 at (9,9)
   31  unit 0 leaves with call 2 for hospital 0
   31  call 4 P2 at (9,8)
   37  unit 1 reaches call 1
   49  unit 1 leaves with call 1 for hospital 1
   58  unit 0 free at hospital 0, heading home
   58  unit 0 sent to call 3 (P2) from (4,4), 20 min
   78  unit 0 reaches call 3
   82  unit 1 free at hospital 1, heading home
   82  unit 1 sent to call 4 (P2) from (9,0), 16 min
   90  unit 0 leaves with call 3 for hospital 1 (no free bay anywhere)
   98  unit 1 reaches call 4
  110  unit 1 leaves with call 4 for hospital 1 (no free bay anywhere)
  123  unit 0 free at hospital 1, heading home
  123  unit 0 sent to call 0 (P3) from (9,0), 8 min
  131  unit 0 reaches call 0
  141  unit 0 leaves with call 0 for hospital 1 (no free bay anywhere)
  141  unit 1 free at hospital 1, heading home
  164  unit 0 free at hospital 1, heading home
  ledger: failed checks 0

== 2. The full world: 12 units, 5 hospitals with 4 bays, 30 days, 3,404 calls (P1 657, P2 1408, P3 1339) ==
  response time (call to scene, minutes) per priority: mean / 90th percentile / share within 15 min
  NEAREST          P1  47.1/100/ 18.8% P2  63.1/143/ 18.5% P3 160.7/397/ 18.5% | preemptions 0, no free bay 6, units busy 64%, failed checks 0
  NEAREST_PREEMPT  P1  37.0/ 82/ 23.8% P2  57.8/125/ 18.7% P3 165.4/400/ 19.1% | preemptions 169, no free bay 9, units busy 62%, failed checks 0
  FIFO_NEAREST     P1  97.9/229/ 17.6% P2  94.3/222/ 18.5% P3  97.0/226/ 18.6% | preemptions 0, no free bay 8, units busy 63%, failed checks 0
  LOWEST_ID        P1  59.3/104/  6.9% P2  82.3/158/  4.1% P3 204.9/447/  3.4% | preemptions 0, no free bay 10, units busy 72%, failed checks 0
  ledger checks: 258,538, failed: 0

== 3. Planted bugs (each must fail a ledger check, all under NEAREST_PREEMPT) ==
  QUEUE_IGNORES_PRIORITY           failed checks: 96
  UNIT_USED_TWICE_IN_A_MINUTE      failed checks: 617
  BAYS_IGNORED                     failed checks: 1,138
  STRAIGHT_LINE_DISTANCE           failed checks: 137
  RETURNING_NOT_FREE               failed checks: 44,564
  PREEMPTS_P2_TOO                  failed checks: 209
  PREEMPTED_CALL_LOSES_ITS_PLACE   failed checks: 7
  ARRIVES_ONE_MINUTE_LATE          failed checks: 3,381
  BAYS_NEVER_RELEASED              failed checks: 3,370
  P3_DROPPED_WHEN_NONE_FREE        failed checks: 42,072
caught 10 of 10
```

**The tiny world:** a few lines show every rule:
- Minute 2: P1 call 2 arrives and both units are busy; unit 0 is on its way to **P3** call 0, so it is taken (it has driven 1 km, from (0,0) to (1,0)), and call 0 goes back to the queue.
- Minute 58: unit 0 finishes its handover at hospital 0 and is sent to call 3 **from the hospital**, while it is "returning".
- Minutes 90 and 110: hospital 1's only bay and hospital 0's only bay are both held, so the patients go to the nearest hospital anyway ("no free bay anywhere").
- Call 0, the P3 call that lost its unit, is reached at minute 131: it waited behind two P2 calls.

**The full world (the same 3,404 calls under 4 policies):**
- **NEAREST** (priority queue, nearest free unit): P1 47.1 minutes on average, P3 160.7. Only about 19% of calls of any priority are reached within 15 minutes, because the map is big for 12 units: **distance, not the queue, sets most response times.**
- **NEAREST_PREEMPT:** P1 mean drops to **37.0** (p90 100 → 82) with 169 preemptions; P3 rises slightly (160.7 → 165.4). This is the trade-off: P3 patients pay a few minutes so P1 patients gain ten.
- **FIFO_NEAREST** (first come, first served): everyone waits about the same, **P1 97.9 minutes**. Without priority the evening queue hurts the most urgent patients as much as anyone.
- **LOWEST_ID** (the first free unit in the list, not the nearest): P1 59.3 and only 6.9% within 15 minutes; units are busy 72% instead of 62–64%, because they drive farther. **Choosing the nearest unit is worth more than any queue rule.**

**The planted bugs** (all run under `NEAREST_PREEMPT`):
- `RETURNING_NOT_FREE` (44,564 failed checks): units driving home are ignored, so calls wait while a unit passes by.
- `P3_DROPPED_WHEN_NONE_FREE` (42,072): calls vanish from the queue; the conservation and queue checks catch it.
- `ARRIVES_ONE_MINUTE_LATE` (3,381) and `BAYS_NEVER_RELEASED` (3,370): timing and hospital choices no longer match the ledger.
- `BAYS_IGNORED` (1,138): patients sent to full hospitals. `UNIT_USED_TWICE_IN_A_MINUTE` (617): one unit, two calls. `PREEMPTS_P2_TOO` (209). `STRAIGHT_LINE_DISTANCE` (137): straight-line distance picks a unit that is farther by road. `QUEUE_IGNORES_PRIORITY` (96). `PREEMPTED_CALL_LOSES_ITS_PLACE` (7, the weak spot above).

**The independent Python check** (run on the dump of the same full world):

```python
# Independent check for System Design Day 126: re-runs the FULL NEAREST_PREEMPT policy in Python on the dumped world and compares every call
import sys
U, H, C, J = [], [], [], {}
for line in open(sys.argv[1]):
    f = line.split()
    if f[0] == 'U': U.append((int(f[1]), int(f[2])))
    elif f[0] == 'H': H.append((int(f[1]), int(f[2]), int(f[3])))
    else: C.append(tuple(map(int, f[1:6]))); J[int(f[1])] = tuple(map(int, f[6:]))
SCENE, HAND, HOLD, MIN = {1: 15, 2: 12, 3: 10}, 15, 120, 30 * 1440
def tt(a, b): return 2 * (abs(a[0] - b[0]) + abs(a[1] - b[1]))
def where(u, t):                                        # u = dict with a route: start point, end point, start time (x first, then y)
    if u['s'] == 'idle': return u['base']
    (x0, y0), (x1, y1) = u['a'], u['b']; k = (t - u['t0']) // 2
    mx = min(k, abs(x1 - x0)); my = min(k - mx, abs(y1 - y0))
    sg = lambda v: (v > 0) - (v < 0)
    return (x0 + sg(x1 - x0) * mx, y0 + sg(y1 - y0) * my)
units = [{'id': i, 'base': b, 's': 'idle', 'end': 0, 'call': None} for i, b in enumerate(U)]
bays = [[] for _ in H]; res = {c[0]: [-1, -1, -1, -1, -1] for c in C}   # unit, dispatch, scene, hospital, free
waiting, nxt = [], 0
def step(u, t):
    while u['s'] != 'idle' and u['end'] <= t:
        s, e = u['s'], u['end']
        if s == 'go': res[u['call']][2] = e; u['s'], u['end'] = 'scene', e + SCENE[CALL[u['call']][4]]
        elif s == 'scene':
            p = CALL[u['call']][2:4]
            ok = [h for h in range(len(H)) if sum(1 for z in bays[h] if z > e) < H[h][2]]
            pick = min(ok or range(len(H)), key=lambda h: (tt(p, H[h]), h)); d = tt(p, H[pick])
            res[u['call']][3] = pick; bays[pick].append(e + d + HOLD); u.update(s='ride', end=e + d, a=p, b=H[pick][:2], t0=e, h=pick)
        elif s == 'ride': u['s'], u['end'] = 'hand', e + HAND
        elif s == 'hand':
            res[u['call']][4] = e; hp = H[u['h']][:2]; u.update(s='home', end=e + tt(hp, u['base']), a=hp, b=u['base'], t0=e, call=None)
        else: u['s'] = 'idle'
CALL = {c[0]: c for c in C}
def send(u, c, t):
    p = where(u, t); d = tt(p, CALL[c][2:4]); u.update(s='go', end=t + d, a=p, b=CALL[c][2:4], t0=t, call=c); res[c][0], res[c][1] = u['id'], t; step(u, t)
for t in range(MIN):
    for u in units: step(u, t)
    while nxt < len(C) and C[nxt][1] == t: waiting.append(C[nxt][0]); nxt += 1
    used, back = set(), []
    for c in sorted(waiting, key=lambda c: (CALL[c][4], CALL[c][1], c)):
        free = [u for u in units if u['s'] in ('idle', 'home') and u['id'] not in used]
        if free:
            u = min(free, key=lambda u: (tt(where(u, t), CALL[c][2:4]), u['id'])); used.add(u['id']); waiting.remove(c); send(u, c, t); continue
        if CALL[c][4] == 1:
            vic = [u for u in units if u['s'] == 'go' and u['id'] not in used and CALL[u['call']][4] == 3]
            if vic:
                u = min(vic, key=lambda u: (tt(where(u, t), CALL[c][2:4]), u['id'])); old = u['call']; res[old][0] = res[old][1] = -1; back.append(old)
                used.add(u['id']); waiting.remove(c); send(u, c, t)
    waiting += back
diff = sum(tuple(res[c]) != J[c] for c in res)
print(f'calls: {len(C):,}; every call compared (unit, dispatch minute, scene minute, hospital, free minute); differ from Java: {diff}')
done = [c for c in res if res[c][2] >= 0 and CALL[c][4] == 1]
print(f'P1 mean response recomputed in Python: {sum(res[c][2] - CALL[c][1] for c in done) / len(done):.1f} min over {len(done)} calls')
```

Real output:

```text
calls: 3,404; every call compared (unit, dispatch minute, scene minute, hospital, free minute); differ from Java: 0
P1 mean response recomputed in Python: 37.0 min over 656 calls
test of the test (the free minute changed on 100 random calls of a copy): differ from Java: 100
```

## 10. Deep dive: never one unit for two calls
- **In one process:** mark a unit taken the moment it is chosen, not at the end of the loop (the planted bug `UNIT_USED_TWICE_IN_A_MINUTE` is exactly that mistake).
- **In the database:** one open assignment per unit (a partial unique index), and the unit row updated with `UPDATE unit SET status = 'TO_SCENE', current_call = ?, version = version + 1 WHERE id = ? AND version = ? AND status IN ('IDLE', 'RETURNING')`. Zero rows updated means someone else got there first: choose again.
- **Across servers:** one dispatch leader per region with a lease and a fencing token, so a paused old leader can't write after a new one took over ([HLD Day 38](day-38-distributed-lock-leader-election.md)).
- **With people:** the crew must accept; a unit that doesn't answer in time is released and the call re-sent, and the crew's late "accept" is refused by the version check.

## 11. Deep dive: finding the nearest unit
- **Road time, not distance:** the planted bug `STRAIGHT_LINE_DISTANCE` shows that straight-line distance picks the wrong unit (137 checks). Real systems use a road graph with time-of-day speeds (from memory, often precomputed travel times between grid cells).
- **Candidates first:** with hundreds of units, take the free units in nearby cells (a geohash or grid index, [HLD Day 25](day-25-proximity-service.md)), then ask routing for exact times for only those, say the nearest 10 by straight line.
- **Positions go stale:** a ping every 10 s at 30 km/h is 80 m; fine. A unit that stops pinging for 2 minutes is shown as "position unknown" and asked by radio.
- **Where units wait matters most:** the lab's 19% within 15 minutes is a coverage problem. Real services move idle units to cover gaps ("dynamic repositioning", from memory) and place bases where calls come from.

## 12. Deep dive: when nothing is free
- **The queue is a priority queue** by (priority, original call time). Keep the original time on re-queue (`PREEMPTED_CALL_LOSES_ITS_PLACE`).
- **Preemption is a policy decision:** it helps P1 (47.1 → 37.0) and costs P3 a little; limit it to units that haven't reached their patient, and tell the P3 caller.
- **Mutual aid:** a region with a long queue may borrow free units from the next region; that needs a cross-region request so the two leaders don't both decide for the same unit.
- **Escalate:** a P1 call waiting more than a few minutes pages a supervisor (fire service, police, private ambulances).

## 13. Failures
- **Dispatch leader dies:** the lease expires; a standby takes over and rebuilds its view from the database (waiting calls, open assignments, last positions). Decisions already written survive; one in flight is retried, and the unique index stops a double send.
- **Database down:** the control room switches to paper and radio; the crew app queues status changes offline; afterwards, the events are entered and replayed in order.
- **Crew app offline:** the dispatcher calls the crew by radio; the app syncs when it reconnects, and the server keeps the newest status by event time.
- **GPS wrong or missing:** fall back to the last known position plus the planned route, and flag it.
- **Hospital bay data stale:** the hospital confirms by phone for P1 patients; the bay hold expires on its own.
- **A call taker enters the wrong place:** a map check (is the point on a road? inside the region?) and the caller's phone location as a second opinion.

## 14. Java built-ins used today, explained
- **`record Call(...)`:** an immutable data class with `equals`, `hashCode`, `toString` (Backend Day 54).
- **`Comparator.comparingInt(...).thenComparing(...)`:** the dispatch order as a chain of keys.
- **`TreeSet<Integer>`** in the ledger: the waiting calls, compared with the dispatcher's queue each minute.
- **`Integer.signum`:** the direction of each step on the route.
- **`java.util.Random(126)`:** the same calls every run, so the 4 policies see identical work and the output is reproducible.
- **`BiFunction<Integer, Integer, int[]>`:** the ledger's own position rule as a small function.

## 15. Common mistakes
1. **Nearest by straight line** instead of road time.
2. **Ignoring returning units:** a unit driving past the call isn't used (`RETURNING_NOT_FREE`).
3. **First-come-first-served:** P1 patients wait behind P3 ones (P1 97.9 vs 47.1 minutes in the lab).
4. **Marking a unit busy too late,** so one unit gets two calls.
5. **Re-queuing a preempted call as new,** so it loses its place.
6. **Sending patients to full hospitals,** or holding bays forever.
7. **Sizing the fleet for the average:** the evening peak needs more units than the average says (1,235 busy at once vs 1,000).
8. **Treating it as a scaling problem:** the traffic is tiny; the work is correctness and coverage.
9. **No paper fallback:** the control room must work when the system doesn't.

## 16. Every-corner checklist
- [ ] A call whose place is a unit's base (travel 0): reached the same minute.
- [ ] Two calls at the same minute and priority: by call time, then id.
- [ ] A unit freed at a hospital can be sent straight from there.
- [ ] Preemption only for P1, only when nothing is free, only from a unit on its way to a P3 call.
- [ ] The preempted call keeps its original time.
- [ ] No free bay anywhere: nearest hospital, counted.
- [ ] Ties in travel time: by unit id (deterministic, testable).
- [ ] No unit free while a call waits, at the end of every minute.
- [ ] Every call ends finished, on its way, or waiting: none lost.
- [ ] A crew that never accepts: released and re-sent.
- [ ] Positions older than 2 minutes flagged.

## 17. Interview questions with answers
1. **How do you pick the ambulance?** The free unit (idle or returning) with the smallest road travel time from its current position; candidates from a spatial index, exact times from routing; ties by id.
2. **What if none is free?** A priority queue by (priority, original call time); P1 may take a unit on its way to a P3 call; supervisors get paged if a P1 waits.
3. **How do you avoid double dispatch?** One decider per region (lease + fencing), a conditional update on the unit's version and status, and a unique open assignment per unit.
4. **How many ambulances?** Little's law: dispatches a minute × minutes per trip = units busy; size for the peak, not the average, and for coverage (response time), not only utilisation.
5. **What's the hardest part?** Coverage and correctness, not traffic: 6 decisions a minute for a whole state.
6. **How do you choose a hospital?** The nearest with a free bay, with a hold until arrival; overflow goes to the nearest and is reported.
7. **What if the system goes down?** Paper and radio, the crew app queues offline, and the events are replayed afterwards.
8. **How do you measure success?** Response time per priority (mean and p90), share within the target, calls waiting, and lost calls (must be zero).

## 18. Scenario-based questions
1. **"Evening P1 response times double."** The fleet is sized for the average: add peak-shift units, reposition idle units towards busy areas, and cut handover times at hospitals.
2. **"Two ambulances arrived at the same call, and another call got none."** A double assignment or a duplicate call; check the unique index and the version check, and merge duplicate calls by place and time.
3. **"A unit was sent across the city while another was 2 km away."** Stale GPS (the near one looked far) or straight-line candidates that missed a unit on the far side of a river; check ping ages and the routing step.
4. **"Hospitals complain of patients arriving to full emergency rooms."** Bay data is stale or ignored; confirm bays for P1, expire holds, and show overflow on the board.
5. **"A P3 caller waited 3 hours."** Preemption plus a long evening queue; cap how many times a call can be preempted, and escalate P3 calls after a waiting limit.

## 19. Practice tasks and quick revision
**Practice:** [day-126-practice-problems.md](day-126-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Tasks:**
1. Add a fifth policy that repositions an idle unit towards the area with the most waiting calls, and compare P1 response times.
2. Make the evening peak 5× and find the smallest fleet that keeps the P1 mean under 30 minutes.
3. Replace the grid with a small road graph and Dijkstra travel times (java-dsa graphs), and check that "nearest" changes.

**Quick revision:**
- Per minute: state changes, new calls, then dispatch by (priority, original call time, id).
- Nearest = road time from where the unit is now; idle and returning units are free.
- P1 may take a unit on its way to a P3 call; the P3 call keeps its place.
- Hospital: nearest with a free bay, held until arrival + 120; else nearest, counted.
- One unit, one job: mark taken at once, conditional update, unique open assignment, one leader per region.
- Little's law sizes the fleet; size for the peak (1,235 at once vs 1,000).
- Lab: P1 47.1 → 37.0 with preemption; 97.9 FIFO; 59.3 "first free by id".
- Related: matching riders and drivers in [HLD Day 16](day-16-ride-sharing.md); nearby search in [HLD Day 25](day-25-proximity-service.md); a live clinic queue in [HLD Day 117](day-117-doctor-appointments-and-live-clinic-queue.md); leader election in [HLD Day 38](day-38-distributed-lock-leader-election.md).
