# Day 69: Design a Saga Orchestrator: Durable Log, Idempotent Steps, Compensation and the Pivot (how an order runs as four local transactions in four services, reserve stock, charge the card, create the shipment, send the confirmation, with no distributed transaction: the orchestrator writes every decision to a log before acting, so recovery after a crash is the same code as normal running; every request carries an idempotency key per saga and step; a failure before the pivot undoes the finished steps in reverse order, including the one whose answer never came; an undo that arrives before its action leaves a tombstone; and after the pivot the saga only goes forward; 12 tests, 9 planted bugs plus three harmless-looking variants, a model check on 2,000 random runs with up to 30% loss, duplicates, late messages and 6,317 orchestrator crashes; and, timed, 4.56–5.51 µs a saga for 100,000 sagas in one process)

**Goal:**
- Design the orchestrator behind a multi-service business operation (an order, a booking, a money transfer) as a **saga**: a sequence of local transactions, each with a **compensating** action, driven by one **orchestrator** that survives crashes.
- Know what interviewers probe:
  - why every step needs an **idempotency key** that stays the same across retries and crashes;
  - why a **timeout is not a failure** you can ignore (the step may have happened);
  - why compensation must cover the step with the unknown outcome;
  - why a participant must remember an undo that arrived **before** its action (a tombstone);
  - what the **pivot** is, and why the steps after it are retried instead of compensated;
  - why the log is written **before** acting.
- Ready for: "Design a saga for an order", "Saga or two-phase commit?", "What if the payment service times out?", "What if the orchestrator crashes in the middle?", "Orchestration or choreography?", "How do you make compensation safe?".

**Run:** `java SagaLab.java` on JDK 21 (under a second: the tests, the 9 mutants against the tests and against 2,000 random runs each, the real design, and the three harmless variants). The timed part: `javac SagaLab.java SagaTimed.java && java SagaTimed` (about 3 s; its times change every run).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- The services, the network and the durable log are simulated in one process. A request can be lost, its response lost, delivered late (after the orchestrator gave up), or delivered twice. A crash throws away the call in progress; the log and the services' state survive, as a database and the other services would.
- What I say about real frameworks (Temporal, AWS Step Functions, Axon, Eventuate) and the original sagas paper is as I know them; none of them ran today.
- `SagaLab` printed the same output on 6 runs (md5 `19c42c2e`), and the pasted output is a 7th; every random choice comes from a seeded `Random`. Its 12 tests passed, all 9 planted bugs (mutants) were killed by the tests, and the real design failed 0 of 2,000 random runs.
- **The model check:**
  - **Each random run:** 3 to 8 orders with random quantities, prices and bad addresses; loss of 0% to 30% (split between lost requests, lost responses and late deliveries); up to 10% duplicates; a crash chance of up to 5% at every crash point (each log write and each call), at most 20 crashes a run; and late messages delivered at random moments and at the end.
  - **It then checks:**
    - every saga ended;
    - a completed saga's four effects each happened exactly once;
    - an aborted saga left no effect at all (every service's net count for it is 0);
    - stock, money, shipments and confirmations add up.
- `SagaTimed` runs the real design on 10,000 and 100,000 sagas, with and without faults. Its counts (completed, crashes, records, calls) are the same in every run; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **What I simplified, on purpose:**
  - The orchestrator handles one saga step at a time, and the sagas are interleaved at random.
  - Retries have no backoff delay.
  - A crash loses nothing but the call in progress.
  - The four services are counters with idempotency tables.
- **Things I changed after a run:**
  - **Fault scripts:** my first tests scripted faults by call position ("the 4th call loses its request"). Three mutants survived because the faults landed on the wrong call: the duplicate on the charge's undo instead of the stock's, the crash before the charge was sent instead of after, and the lost refunds on the shipment's undo. The harmless variants that change the order of undos failed those tests for the same reason. Faults are now scripted per step ("the next undo of reserve is duplicated").
  - **Removing finished sagas:** I first removed them from the middle of a list. That is O(n) each time and too slow for 100,000 sagas, so I changed it to swap-remove. That reordered the sagas in test 12, which then failed; the tests now keep the order and only the random runs swap.

---

## 1. Words you need today
> **In one line:** the vocabulary of long-running transactions.
>
> **Picture:** a travel agent booking a flight, a hotel and a car by phone, one after another, with a list of how to cancel each.

- **Saga:** a sequence of local transactions T1…Tn, each committed in its own service, with compensations C1…Cn; either all of T1…Tn happen, or the ones that happened are undone (as I know it, from Garcia-Molina and Salem, 1987).
- **Compensation:** a new action that semantically undoes a step (a refund, not a rollback); it must be idempotent and must succeed eventually.
- **Orchestration:** one orchestrator tells each service what to do. **Choreography:** services react to each other's events with no central driver.
- **Idempotency key:** an id sent with a request so the service applies it at most once; here `saga:step`.
- **Pivot:** the step after which the saga can only go forward. Steps after it must be retriable until they succeed.
- **Tombstone:** a marker a service keeps when an undo arrives for an action it never saw, so the late action is refused.
- **Durable log:** the orchestrator's record of each saga (start, begin, done, failed, undo, undone, end), written before each action.
- **Ambiguous outcome:** a timeout; the step may or may not have happened.

## 2. Requirements
> **In one line:** an order either fully happens or leaves no trace, despite lost messages and crashes.
>
> **Picture:** the agent's promise: either the whole trip is booked, or nothing is charged.

**Functional:**
- Run an order as reserve → charge → ship → confirm.
- If a step before the pivot fails, undo every step that may have happened, then end the saga as aborted.
- After shipping, the saga can't be undone: confirm is retried until it succeeds.
- Survive crashes of the orchestrator at any point; resume from the log.

**Non-functional:**
- Exactly-once *effects* over an at-least-once network.
- No effect without a record in the log; no record of an ending without the effects behind it.
- Throughput of thousands of sagas a second per orchestrator; recovery that scans the log quickly.

## 3. Entities and responsibilities
> **In one line:** a log that remembers, an orchestrator that decides, services that apply once.
>
> **Picture:** the agent's notebook, the agent, and the airline, hotel and car desks.

| Entity | Responsibility |
|---|---|
| `World.log` / `bySaga` | the durable log of records `{saga, type, step}`, and an index per saga |
| `step(s)` | read saga s's records, decide the one next thing to do, log it, do it |
| `call(undo, step, s)` | one request through the lossy network, with the saga's idempotency key |
| `act` / `undo` | a service applying an action or its compensation at most once, with tombstones |
| `runAll` | drive all sagas, interleaved, through crashes; deliver late messages |
| `check()` | all-or-nothing per saga, and conservation of stock and money |

## 4. The flow
> **In one line:** log, call, log the answer; on failure, undo backwards; after the pivot, only forward.
>
> **Picture:** the agent ticks each booking in the notebook before and after phoning.

```text
start ─► begin:reserve ─► call ─► done:reserve ─► begin:charge ─► call ─► done:charge ─► begin:ship ─► call ─► done:ship ═► (pivot)
                            │                                       │                                     │
                    refused │ or 3 timeouts               refused / │ 3 timeouts                  refused /│ 3 timeouts
                            ▼                                       ▼                                     ▼
                       undo every begun step, last first: undo:ship → undo:charge → undo:reserve ─► END-ABORT
(pivot) ═► begin:confirm ─► call, retried until it answers ─► done:confirm ─► END-OK
```

A crash anywhere leaves the log as it was. The next `step(s)` reads it and continues:
- a `begin` without `done` is called again, with the same key;
- an `undo` without `undone` is sent again;
- an ended saga is left alone.

## 5. APIs
> **In one line:** the few calls that carry the whole design.
>
> **Picture:** the agent's phone script.

```java
boolean step(int s)                     // do the next thing for saga s; false when it has ended
int     call(boolean undo, int step, int s)   // OK, FAIL (refused) or TIMEOUT
int     act(int step, int s, String key)      // service side: apply once, or repeat the first answer
int     undo(int step, int s, String key)     // service side: undo once; tombstone if the action never came
String  key(int s, int step)            // "s:step": the same on every retry and after every crash
void    runAll(Random pick)             // drive everything; crashes are caught and the loop goes on
String  check()                         // null if every invariant holds
```

## 6. The key design decisions
> **In one line:** log first, one key per step, timeouts are failures to undo, tombstones, reverse undo, and forward-only after the pivot.
>
> **Picture:** the agent's rules for every phone call.

1. **Every decision is made from the log.** `step` rebuilds the saga's state from its records each time, so there is no separate recovery code: after a crash the same function picks up. The orchestrator keeps nothing in memory that matters.
2. **One idempotency key per saga and step,** never per attempt.
   - A repeated action returns the first answer: test 4 (a lost response, retried) charged once.
   - A key that changes after a crash (a mutant) charged twice in test 8, and failed 1,160 random runs.
   - A service without dedup (a mutant) failed 1,706.
3. **A timeout means "maybe".** After 3 timeouts the step is logged as given up, and the undo covers it.
   - Counting a timeout as success (a mutant) completed sagas whose charge never happened: 25 runs.
   - Undoing only confirmed steps (a mutant) left a charge that happened but never answered: test 6, and 126 runs.
4. **Undo before action leaves a tombstone.** In test 5 the charge request arrived after its undo. The service had remembered the undo, so it refused the late charge. Forgetting it (a mutant) charged an aborted order: 12 runs, the rarest bug to hit by chance, because it needs a late request that outlives the whole saga.
5. **Undos are idempotent and retried until they succeed.**
   - A repeated undo that refunds again (a mutant) failed 422 runs.
   - Giving up an undo after 3 tries (a mutant) failed test 9, but only 1 random run, because 3 losses in a row at under 30% loss are rare. It is exactly the kind of bug that slips past testing and shows up in production.
6. **The pivot.** After shipping, nothing is undone: confirm is retried until it answers.
   - Giving up and aborting after the pivot (a mutant) cancelled sagas whose confirmation had been sent: 44 runs.
   - Ending the saga before the last step "because the email will go out anyway" (a mutant) completed sagas without one: 511 runs.
7. **Reverse order, and the refused step:** neither matters *here*. Undoing in forward order, or skipping the undo of a refused step, passed every test and run (section 7), because these four services don't depend on each other's state and a refused step changed nothing. With dependent steps (cancel the shipment before releasing the stock it holds) the order matters, so keep reverse order as the rule.
8. **Log `begin` before sending.** Logging it after sending was also harmless here. If the orchestrator crashes between the send and the record, recovery sends again with the same key, and the step dedups. An abort can only follow a `failed` record, which this code writes after `begin`. In a design where something else can abort a saga (a timeout sweeper, an operator), a step sent but never logged would be missed by the undo, so logging first is the safe rule.

## 7. The full program
> **In one line:** services, network, log, orchestrator, tests, mutants, model check and harmless variants, in one file.
>
> **Picture:** the agent's notebook with every rule tried out.

```java
import java.util.*;
import java.util.function.*;

public class SagaLab {                                                          // an orchestrated saga: a durable log, idempotent steps, compensation, a pivot; 12 tests, 9 mutants, a model check
    static final int OK = 0, FAIL = 1, TIMEOUT = 2;                             // what a call returns to the orchestrator
    static final int APPLIED = 1, REFUSED = 2, UNDONE = 3, TOMBSTONE = 4;       // what a participant remembers per idempotency key
    static final int START = 0, BEGIN = 1, DONE = 2, FAILED_BIZ = 3, FAILED_GAVE_UP = 4, CBEGIN = 5, CDONE = 6, END_OK = 7, END_ABORT = 8;
    static final String[] STEP = { "reserve", "charge", "ship", "confirm" };   // 0-2 can be undone; confirm (an email) can't: it comes after the pivot
    static final class Crash extends RuntimeException { Crash() { super(null, null, false, false); } }
    static class World {
        final long[] value = { 10, 100, 0, 0 }, initial = value.clone();     // stock units, balance, shipments, confirmations
        final List<Map<String, Integer>> mem = new ArrayList<>(); final long[][] net;   // net[p][saga] = applies - undos, for the checks
        final int[] qty, price; final boolean[] badAddress; final int sagas;
        final List<int[]> log = new ArrayList<>(); final List<List<int[]>> bySaga = new ArrayList<>();   // the durable log, and an index of it per saga
        final Map<String, Deque<String>> script = new HashMap<>(); final List<Object[]> late = new ArrayList<>();   // tests: faults for the next calls of one step, e.g. "undo:reserve" -> [dup]
        Random net0; double pDropReq, pDropResp, pDelay, pDup, pCrash; int crashAt = -1, points, crashes, maxCrashes = 20, epoch;
        long calls, records;
        World(int[] qty, int[] price, boolean[] badAddress) {
            this.qty = qty; this.price = price; this.badAddress = badAddress; sagas = qty.length; net = new long[4][sagas];
            for (int p = 0; p < 4; p++) mem.add(new HashMap<>());
            for (int s = 0; s < sagas; s++) bySaga.add(new ArrayList<>());
        }
        // ---- hooks the mutants and variants override ----
        boolean actionDedup() { return true; }
        boolean compDedup() { return true; }
        boolean tombstone() { return true; }
        boolean compensateUnconfirmed() { return true; }
        boolean timeoutIsFailure() { return true; }
        boolean retryAfterPivot() { return true; }
        boolean endAfterLastStep() { return true; }
        boolean keyPerStep() { return true; }
        boolean retryCompensation() { return true; }
        boolean reverseOrder() { return true; }
        boolean compensateRefused() { return true; }
        boolean logBeforeSend() { return true; }
        // ---- crash points and the network ----
        void point() {
            points++;
            if (crashes < maxCrashes && (points == crashAt || (pCrash > 0 && net0.nextDouble() < pCrash))) { crashes++; epoch++; throw new Crash(); }
        }
        void append(int s, int type, int step) { point(); int[] r = { s, type, step }; log.add(r); bySaga.get(s).add(r); records++; point(); }
        String key(int s, int step) { return keyPerStep() ? s + ":" + step : s + ":" + step + ":" + epoch; }
        String fault(boolean undo, int step) {
            Deque<String> q = script.get((undo ? "undo:" : "act:") + STEP[step]);
            if (q != null && !q.isEmpty()) return q.poll();
            if (net0 == null) return "ok";
            double u = net0.nextDouble();
            if ((u -= pDropReq) < 0) return "dropReq";
            if ((u -= pDropResp) < 0) return "dropResp";
            if ((u -= pDelay) < 0) return "delay";
            if ((u -= pDup) < 0) return "dup";
            return "ok";
        }
        int call(boolean undo, int step, int s) {                               // one request and its response, through a lossy network
            point(); calls++; String k = key(s, step), f = fault(undo, step);
            if (f.equals("dropReq")) return TIMEOUT;
            if (f.equals("delay")) { late.add(new Object[]{ undo, step, s, k }); return TIMEOUT; }
            int r = undo ? undo(step, s, k) : act(step, s, k);
            if (f.equals("dup")) late.add(new Object[]{ undo, step, s, k });
            return f.equals("dropResp") ? TIMEOUT : r;
        }
        void deliverLate(int i) { Object[] m = late.remove(i); if ((boolean) m[0]) undo((int) m[1], (int) m[2], (String) m[3]); else act((int) m[1], (int) m[2], (String) m[3]); }
        // ---- the participants ----
        long amount(int step, int s) { return step == 0 ? -qty[s] : step == 1 ? -price[s] : 1; }
        int act(int step, int s, String k) {
            Integer st = mem.get(step).get(k);
            if (st != null && !(st == APPLIED && !actionDedup())) return st == APPLIED ? OK : FAIL;   // a repeat gets the first answer; after an undo or a tombstone: refused
            boolean refuse = (step == 0 && value[0] < qty[s]) || (step == 1 && value[1] < price[s]) || (step == 2 && badAddress[s]);
            if (refuse) { mem.get(step).put(k, REFUSED); return FAIL; }
            value[step] += amount(step, s); net[step][s]++; mem.get(step).put(k, APPLIED); return OK;
        }
        int undo(int step, int s, String k) {
            Integer st = mem.get(step).get(k);
            if (st == null) { if (tombstone()) mem.get(step).put(k, TOMBSTONE); return OK; }   // undo before the action arrived: remember it, refuse the action later
            if (st == APPLIED || (st == UNDONE && !compDedup())) { value[step] -= amount(step, s); net[step][s]--; mem.get(step).put(k, UNDONE); }
            return OK;
        }
        // ---- the orchestrator: every decision is made from the log, so recovery is the same code ----
        boolean step(int s) {                                                   // do the next thing for saga s; false when it has ended
            List<int[]> L = bySaga.get(s);
            if (L.isEmpty()) { append(s, START, -1); return true; }
            boolean[] begun = new boolean[4], done = new boolean[4], refused = new boolean[4], cdone = new boolean[4]; boolean comp = false;
            for (int[] r : L) switch (r[1]) {
                case BEGIN -> begun[r[2]] = true; case DONE -> done[r[2]] = true;
                case FAILED_BIZ -> { refused[r[2]] = true; comp = true; } case FAILED_GAVE_UP, CBEGIN -> comp = true;
                case CDONE -> cdone[r[2]] = true; case END_OK, END_ABORT -> { return false; }
            }
            if (!comp) {
                int i = 0; while (i < 4 && done[i]) i++;
                if (i == 4) { append(s, END_OK, -1); return true; }
                if (i == 3 && !endAfterLastStep()) { append(s, END_OK, -1); call(false, 3, s); return false; }   // "the email will go out anyway"
                if (!begun[i] && logBeforeSend()) append(s, BEGIN, i);
                int r = TIMEOUT, tries = i == 3 && retryAfterPivot() ? 10_000 : 3;    // after the pivot: retry until it works
                for (int t = 0; t < tries && r == TIMEOUT; t++) r = call(false, i, s);
                if (!begun[i] && !logBeforeSend()) append(s, BEGIN, i);
                if (r == OK || (r == TIMEOUT && !timeoutIsFailure())) append(s, DONE, i);
                else append(s, r == FAIL ? FAILED_BIZ : FAILED_GAVE_UP, i);
                return true;
            }
            for (int x = 0; x < 3; x++) {
                int j = reverseOrder() ? 2 - x : x;
                boolean needs = (compensateUnconfirmed() ? begun[j] : done[j]) && !cdone[j] && !(refused[j] && !compensateRefused());
                if (!needs) continue;
                append(s, CBEGIN, j);
                int r = TIMEOUT; for (int t = 0; r == TIMEOUT && t < (retryCompensation() ? 10_000 : 3); t++) r = call(true, j, s);
                append(s, CDONE, j); return true;
            }
            append(s, END_ABORT, -1); return true;
        }
        void runAll(Random pick) {                                              // drive every saga to its end, interleaved; a crash loses nothing but the call in progress
            List<Integer> open = new ArrayList<>(); for (int s = 0; s < sagas; s++) open.add(s);
            while (!open.isEmpty()) {
                int idx = pick == null ? 0 : pick.nextInt(open.size()), s = open.get(idx);
                try { if (!step(s)) { if (pick == null) open.remove(0); else { open.set(idx, open.get(open.size() - 1)); open.remove(open.size() - 1); } } } catch (Crash c) { }   // tests: in order; random runs: swap-remove, O(1)
                if (pick != null && !late.isEmpty() && pick.nextInt(4) == 0) deliverLate(pick.nextInt(late.size()));
            }
            while (!late.isEmpty()) deliverLate(late.size() - 1);
        }
        int ending(int s) { for (int[] r : bySaga.get(s)) if (r[1] == END_OK || r[1] == END_ABORT) return r[1]; return -1; }
        String check() {                                                        // the invariants: all or nothing per saga, and conservation
            long okQty = 0, okPrice = 0, ok = 0;
            for (int s = 0; s < sagas; s++) {
                int e = ending(s); if (e < 0) return "saga " + s + " never ended";
                for (int p = 0; p < 4; p++) {
                    long want = e == END_OK ? 1 : 0;
                    if (net[p][s] != want) return "saga " + s + " " + (e == END_OK ? "completed" : "aborted") + " but " + STEP[p] + " applied " + net[p][s] + " times net";
                }
                if (e == END_OK) { ok++; okQty += qty[s]; okPrice += price[s]; }
            }
            if (value[0] != initial[0] - okQty || value[1] != initial[1] - okPrice || value[2] != ok || value[3] != ok) return "totals don't add up: " + Arrays.toString(value);
            if (value[0] < 0 || value[1] < 0) return "went negative";
            return null;
        }
        String trace(int s) { StringJoiner j = new StringJoiner(" "); for (int[] r : bySaga.get(s)) j.add(new String[]{ "start", "begin", "done", "refused", "gave-up", "undo", "undone", "END-OK", "END-ABORT" }[r[1]] + (r[2] >= 0 ? ":" + STEP[r[2]] : "")); return j.toString(); }
    }
    interface Factory { World make(int[] q, int[] p, boolean[] b); }
    static final Factory REAL = World::new;
    static final Map<String, Factory> MUTANTS = new LinkedHashMap<>(), HARMLESS = new LinkedHashMap<>();
    static {
        MUTANTS.put("a repeated action applies again", (q, p, b) -> new World(q, p, b) { boolean actionDedup() { return false; } });
        MUTANTS.put("a repeated undo undoes again", (q, p, b) -> new World(q, p, b) { boolean compDedup() { return false; } });
        MUTANTS.put("undo of an unseen action forgotten", (q, p, b) -> new World(q, p, b) { boolean tombstone() { return false; } });
        MUTANTS.put("only confirmed steps undone", (q, p, b) -> new World(q, p, b) { boolean compensateUnconfirmed() { return false; } });
        MUTANTS.put("timeouts counted as success", (q, p, b) -> new World(q, p, b) { boolean timeoutIsFailure() { return false; } });
        MUTANTS.put("gives up after the pivot (aborts)", (q, p, b) -> new World(q, p, b) { boolean retryAfterPivot() { return false; } });
        MUTANTS.put("ends before the last step", (q, p, b) -> new World(q, p, b) { boolean endAfterLastStep() { return false; } });
        MUTANTS.put("a new key after a crash", (q, p, b) -> new World(q, p, b) { boolean keyPerStep() { return false; } });
        MUTANTS.put("an undo given up after 3 tries", (q, p, b) -> new World(q, p, b) { boolean retryCompensation() { return false; } });
        HARMLESS.put("undo in forward order", (q, p, b) -> new World(q, p, b) { boolean reverseOrder() { return false; } });
        HARMLESS.put("refused step not undone", (q, p, b) -> new World(q, p, b) { boolean compensateRefused() { return false; } });
        HARMLESS.put("log BEGIN after sending", (q, p, b) -> new World(q, p, b) { boolean logBeforeSend() { return false; } });
    }
    static int passed, failed; static boolean quiet;
    static void expect(String name, boolean ok, String detail) { if (ok) passed++; else failed++; if (!quiet) System.out.printf("  %-58s %s%n", name, ok ? "PASS" : "FAIL " + detail); }
    static World one(Factory f, int qty, int price, boolean bad, String... faults) {   // faults like "act:charge:dropResp", in order per step
        World w = f.make(new int[]{ qty }, new int[]{ price }, new boolean[]{ bad });
        for (String x : faults) { int c = x.lastIndexOf(':'); w.script.computeIfAbsent(x.substring(0, c), k -> new ArrayDeque<>()).add(x.substring(c + 1)); }
        return w;
    }
    static String v(World w) { return Arrays.toString(w.value); }
    static void suite(Factory f) {
        World w = one(f, 2, 30, false); w.runAll(null);
        expect("1. happy path: all four steps, once each", w.ending(0) == END_OK && v(w).equals("[8, 70, 1, 1]"), v(w));
        w = one(f, 20, 30, false); w.runAll(null);
        expect("2. out of stock: aborted, nothing changed", w.ending(0) == END_ABORT && v(w).equals("[10, 100, 0, 0]"), v(w) + " " + w.trace(0));
        w = one(f, 2, 200, false); w.runAll(null);
        expect("3. card declined: stock given back", w.ending(0) == END_ABORT && v(w).equals("[10, 100, 0, 0]"), v(w));
        w = one(f, 2, 30, false, "act:charge:dropResp"); w.runAll(null);
        expect("4. charge response lost, retried: charged once", w.ending(0) == END_OK && v(w).equals("[8, 70, 1, 1]"), v(w));
        w = one(f, 2, 30, false, "act:charge:delay", "act:charge:dropReq", "act:charge:dropReq"); w.runAll(null);
        expect("5. charge never answered, arrives after the undo: refused", w.ending(0) == END_ABORT && v(w).equals("[10, 100, 0, 0]"), v(w) + " " + w.trace(0));
        w = one(f, 2, 30, false, "act:charge:dropResp", "act:charge:dropResp", "act:charge:dropResp"); w.runAll(null);
        expect("6. charged, every answer lost: the undo refunds it", w.ending(0) == END_ABORT && v(w).equals("[10, 100, 0, 0]"), v(w));
        w = one(f, 2, 200, false, "undo:reserve:dup"); w.runAll(null);
        expect("7. the stock undo delivered twice: given back once", w.ending(0) == END_ABORT && v(w).equals("[10, 100, 0, 0]"), v(w));
        w = one(f, 2, 30, false); w.crashAt = 11; w.runAll(null);                // point 11: the charge was applied, DONE not yet logged
        expect("8. crash after the charge, before DONE: charged once", w.ending(0) == END_OK && v(w).equals("[8, 70, 1, 1]") && w.crashes == 1, v(w) + " crashes " + w.crashes);
        w = one(f, 2, 30, true, "undo:charge:dropReq", "undo:charge:dropReq", "undo:charge:dropReq"); w.runAll(null);
        expect("9. bad address; the refund lost 3 times, retried: refunded", w.ending(0) == END_ABORT && v(w).equals("[10, 100, 0, 0]"), v(w) + " " + w.trace(0));
        w = one(f, 2, 30, false, "act:confirm:dropReq", "act:confirm:dropReq", "act:confirm:dropReq", "act:confirm:dropReq", "act:confirm:dropReq"); w.runAll(null);
        expect("10. confirm lost 5 times after the pivot: retried, completed", w.ending(0) == END_OK && v(w).equals("[8, 70, 1, 1]"), v(w) + " " + w.trace(0));
        w = one(f, 2, 30, false, "act:confirm:dropReq"); w.runAll(null);
        expect("11. confirm lost once: the saga waits for it", w.ending(0) == END_OK && v(w).equals("[8, 70, 1, 1]"), v(w));
        w = f.make(new int[]{ 4, 5, 3 }, new int[]{ 10, 10, 10 }, new boolean[3]); w.runAll(null);
        expect("12. three orders, stock for two: the third aborts", w.ending(0) == END_OK && w.ending(1) == END_OK && w.ending(2) == END_ABORT && v(w).equals("[1, 80, 2, 2]"), v(w));
    }
    static String randomRun(Factory f, long seed, long[] acc) {
        Random r = new Random(seed); int n = 3 + r.nextInt(6); int[] q = new int[n], p = new int[n]; boolean[] b = new boolean[n];
        for (int i = 0; i < n; i++) { q[i] = 1 + r.nextInt(4); p[i] = 10 + r.nextInt(31); b[i] = r.nextInt(10) == 0; }
        World w = f.make(q, p, b); w.net0 = new Random(seed * 31 + 7);
        double loss = r.nextDouble() * 0.3; w.pDropReq = loss / 3; w.pDropResp = loss / 3; w.pDelay = loss / 3; w.pDup = r.nextDouble() * 0.1; w.pCrash = r.nextDouble() * 0.05;
        w.runAll(new Random(seed * 17 + 3));
        String bad = w.check();
        if (acc != null) { acc[0] += n; for (int s = 0; s < n; s++) if (w.ending(s) == END_OK) acc[1]++; acc[2] += w.crashes; acc[3] += w.calls; acc[4] += w.records; }
        return bad;
    }
    public static void main(String[] a) {
        System.out.println("real design, 12 tests:"); suite(REAL); System.out.println("  " + passed + " passed, " + failed + " failed");
        System.out.println("mutants (each must fail at least one test):"); quiet = true; int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : MUTANTS.entrySet()) {
            int ps = passed, fl = failed; passed = failed = 0; suite(mu.getValue()); int fails = failed; passed = ps; failed = fl;
            if (fails > 0) killed++;
            System.out.printf("  %-38s %s%n", mu.getKey(), fails > 0 ? "killed by " + fails + " test" + (fails > 1 ? "s" : "") : "SURVIVED");
            int bad = 0; String first = null; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(mu.getValue(), sd, null); if (v != null) { bad++; if (first == null) first = "seed " + sd + ": " + v; } }
            alone.append(String.format("  %-38s fails %,5d of 2,000 random runs; first: %s%n", mu.getKey(), bad, first == null ? "-" : first));
        }
        System.out.println("  " + killed + "/" + MUTANTS.size() + " mutants killed");
        System.out.println("random runs (3-8 orders, up to 30% loss, duplicates, late messages, orchestrator crashes), checked at the end:"); System.out.print(alone);
        long[] st = new long[5]; int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) { String v = randomRun(REAL, sd, st); if (v != null) { realBad++; System.out.println("  seed " + sd + ": " + v); } }
        System.out.println("  real design                            fails " + realBad + " of 2,000 random runs");
        System.out.printf("  what the 2,000 runs exercised: %,d orders (%,d completed, %,d aborted), %,d orchestrator crashes, %,d calls, %,d log records%n", st[0], st[1], st[0] - st[1], st[2], st[3], st[4]);
        System.out.println("variants that look like bugs but pass everything (so not counted as mutants):");
        for (var mu : HARMLESS.entrySet()) {
            int ps = passed, fl = failed; passed = failed = 0; suite(mu.getValue()); int fails = failed; passed = ps; failed = fl;
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) if (randomRun(mu.getValue(), sd, null) != null) bad++;
            System.out.printf("  %-38s %d failing tests, fails %d of 2,000 random runs%n", mu.getKey(), fails, bad);
        }
    }
}
```

Real output (JDK 21):

```text
real design, 12 tests:
  1. happy path: all four steps, once each                   PASS
  2. out of stock: aborted, nothing changed                  PASS
  3. card declined: stock given back                         PASS
  4. charge response lost, retried: charged once             PASS
  5. charge never answered, arrives after the undo: refused  PASS
  6. charged, every answer lost: the undo refunds it         PASS
  7. the stock undo delivered twice: given back once         PASS
  8. crash after the charge, before DONE: charged once       PASS
  9. bad address; the refund lost 3 times, retried: refunded PASS
  10. confirm lost 5 times after the pivot: retried, completed PASS
  11. confirm lost once: the saga waits for it               PASS
  12. three orders, stock for two: the third aborts          PASS
  12 passed, 0 failed
mutants (each must fail at least one test):
  a repeated action applies again        killed by 3 tests
  a repeated undo undoes again           killed by 1 test
  undo of an unseen action forgotten     killed by 1 test
  only confirmed steps undone            killed by 2 tests
  timeouts counted as success            killed by 2 tests
  gives up after the pivot (aborts)      killed by 1 test
  ends before the last step              killed by 2 tests
  a new key after a crash                killed by 1 test
  an undo given up after 3 tries         killed by 1 test
  9/9 mutants killed
random runs (3-8 orders, up to 30% loss, duplicates, late messages, orchestrator crashes), checked at the end:
  a repeated action applies again        fails 1,706 of 2,000 random runs; first: seed 1: saga 2 completed but ship applied 3 times net
  a repeated undo undoes again           fails   422 of 2,000 random runs; first: seed 5: saga 6 aborted but reserve applied -1 times net
  undo of an unseen action forgotten     fails    12 of 2,000 random runs; first: seed 28: saga 2 aborted but charge applied 1 times net
  only confirmed steps undone            fails   126 of 2,000 random runs; first: seed 34: saga 1 aborted but ship applied 1 times net
  timeouts counted as success            fails    25 of 2,000 random runs; first: seed 48: saga 0 completed but charge applied 0 times net
  gives up after the pivot (aborts)      fails    44 of 2,000 random runs; first: seed 9: saga 1 aborted but confirm applied 1 times net
  ends before the last step              fails   511 of 2,000 random runs; first: seed 3: saga 2 completed but confirm applied 0 times net
  a new key after a crash                fails 1,160 of 2,000 random runs; first: seed 5: saga 6 aborted but reserve applied 1 times net
  an undo given up after 3 tries         fails     1 of 2,000 random runs; first: seed 297: saga 2 aborted but reserve applied 1 times net
  real design                            fails 0 of 2,000 random runs
  what the 2,000 runs exercised: 10,994 orders (6,037 completed, 4,957 aborted), 6,317 orchestrator crashes, 47,665 calls, 101,001 log records
variants that look like bugs but pass everything (so not counted as mutants):
  undo in forward order                  0 failing tests, fails 0 of 2,000 random runs
  refused step not undone                0 failing tests, fails 0 of 2,000 random runs
  log BEGIN after sending                0 failing tests, fails 0 of 2,000 random runs
```

What the output says:
- **Every mutant is killed by the tests,** and every one also fails random runs. The first failure names the broken invariant: an effect applied the wrong number of times net (0 for a completed saga, 1 for an aborted one, 3, or −1).
- **How often chance finds each bug varies 1,700-fold:** from 1,706 runs (no dedup) down to 1 (an undo given up after 3 tries). The tests aim at each rule on purpose; random runs alone would have needed far more seeds to catch the rare ones.
- **The real design fails none** over 10,994 orders (6,037 completed, 4,957 aborted), 6,317 orchestrator crashes, 47,665 calls and 101,001 log records.
- **The three harmless variants** passed every test and run, for the reasons in section 6, items 7 and 8.

## 8. How the built-in pieces work inside
> **In one line:** the JDK pieces the simulation leans on.
>
> **Picture:** the agent's desk drawer.

- **A `RuntimeException` without a stack trace** (`super(null, null, false, false)`): `Crash` is thrown thousands of times; skipping the stack trace keeps it cheap.
- **`HashMap<String, Integer>` per service:** the idempotency table, key → applied, refused, undone or tombstone.
- **`Map<String, Deque<String>>`:** the tests' fault scripts, one queue per call type and step.
- **Anonymous subclasses overriding hooks:** each mutant and variant is one overridden method, so the real code is the same everywhere.
- **Swap-remove on an `ArrayList`:** O(1) removal when order doesn't matter (the random runs).
- **`BitSet`:** the recovery scan's set of open sagas in `SagaTimed`.

## 9. Dry run of two tests
> **In one line:** a request that arrives after its undo, and a crash between the effect and the record.
>
> **Picture:** the airline confirms a booking the agent already cancelled; the agent faints mid-call.

**Test 5 (the charge arrives after its undo):**
- Reserve succeeds.
- The first charge request is delayed (it sits in the network), and the next two are lost. After 3 timeouts the orchestrator logs `gave-up:charge`.
- The undo walks back over the begun steps. Ship never began; charge did, so `undo:charge` goes out. The payment service has never seen key `0:1`, so it stores a tombstone and answers OK. Then `undo:reserve` returns the stock.
- At the end the delayed charge arrives, finds the tombstone, and is refused. Balance: 100.
- With the "forgotten" mutant, the undo stored nothing and the late charge applied. The test sees balance 70 and fails.

**Test 8 (a crash after the charge, before `done`):** crash points count every log write and call.
- Points 1–2 are `start`, 3–4 `begin:reserve`, 5 its call, 6–7 `done:reserve`, 8–9 `begin:charge`, and 10 the charge call, which applies.
- Point 11, just before `done:charge` is written, crashes.
- The next `step(0)` sees `begin:charge` without `done`, and calls again with key `0:1`. The service returns the first answer, and the balance stays 70.
- With the "new key after a crash" mutant, the key becomes `0:1:1`, the service charges again, and the balance is 40.

## 10. Concurrency and time: throughput and recovery, timed
> **In one line:** the orchestrator's own work is microseconds a saga; the cost in production is the log writes and the network.
>
> **Picture:** the agent writes fast; the phone calls are what take the time.

```java
import java.util.*;

public class SagaTimed {                                                        // how fast the orchestrator drives sagas in one process, and how big recovery's job is (uses SagaLab's World)
    public static void main(String[] a) {
        for (int round = 0; round < 2; round++) {                               // round 0 warms up the JIT; round 1 is printed
            for (int n : new int[]{ 10_000, 100_000 }) for (boolean faults : new boolean[]{ false, true }) {
                Random r = new Random(69); int[] q = new int[n], p = new int[n]; boolean[] b = new boolean[n];
                for (int i = 0; i < n; i++) { q[i] = 1 + r.nextInt(4); p[i] = 10 + r.nextInt(31); b[i] = r.nextInt(50) == 0; }
                SagaLab.World w = new SagaLab.World(q, p, b); w.value[0] = w.initial[0] = 1_000_000_000L; w.value[1] = w.initial[1] = 1_000_000_000L;
                w.net0 = new Random(70); if (faults) { w.pDropReq = w.pDropResp = w.pDelay = 0.10 / 3; w.pDup = 0.02; w.pCrash = 0.005; w.maxCrashes = Integer.MAX_VALUE; }
                long t0 = System.nanoTime(); w.runAll(new Random(71)); double ms = (System.nanoTime() - t0) / 1e6;
                String bad = w.check(); int done = 0; for (int s = 0; s < n; s++) if (w.ending(s) == SagaLab.END_OK) done++;
                t0 = System.nanoTime(); BitSet open = new BitSet(n); for (int[] rec : w.log) { if (rec[1] == SagaLab.START) open.set(rec[0]); else if (rec[1] >= SagaLab.END_OK) open.clear(rec[0]); }
                double scanMs = (System.nanoTime() - t0) / 1e6;
                if (round == 0) continue;
                System.out.printf("%,7d sagas, %-35s | %6.1f ms, %5.2f us a saga | %,d completed | %.2f records and %.2f calls a saga | %,d crashes | invariants %s | recovery scan of %,d records %.2f ms, %d open%n",
                    n, faults ? "10% loss, 2% duplicates, crashes" : "no faults", ms, ms * 1e3 / n, done, (double) w.records / n, (double) w.calls / n, w.crashes, bad == null ? "hold" : bad, w.log.size(), scanMs, open.cardinality());
            }
        }
    }
}
```

Real output (JDK 21):

```text
 10,000 sagas, no faults                           |   17.9 ms,  1.79 us a saga | 9,824 completed | 10.07 records and 4.04 calls a saga | 0 crashes | invariants hold | recovery scan of 100,704 records 0.96 ms, 0 open
 10,000 sagas, 10% loss, 2% duplicates, crashes    |   22.1 ms,  2.21 us a saga | 9,792 completed | 10.07 records and 4.50 calls a saga | 1,254 crashes | invariants hold | recovery scan of 100,696 records 1.84 ms, 0 open
100,000 sagas, no faults                           |  532.6 ms,  5.33 us a saga | 98,039 completed | 10.08 records and 4.04 calls a saga | 0 crashes | invariants hold | recovery scan of 1,007,844 records 17.44 ms, 0 open
100,000 sagas, 10% loss, 2% duplicates, crashes    |  683.6 ms,  6.84 us a saga | 97,764 completed | 10.08 records and 4.51 calls a saga | 12,444 crashes | invariants hold | recovery scan of 1,007,947 records 18.44 ms, 0 open
```

Over 7 runs (the counts were the same in every run):
- **The orchestrator's in-process work:** 1.45–2.07 µs a saga at 10,000 sagas without faults, 1.95–2.28 with faults; 4.56–5.51 and 5.68–7.71 at 100,000 (bigger hash tables, more garbage). A real orchestrator waits on 10 log writes and 4 network round trips a saga, so its throughput is set by those, not by this code.
- **Records and calls:** 10.07–10.08 log records a saga. Faults raise the calls from 4.04 to 4.50–4.51 a saga (retries), but not the records: a retry writes nothing new.
- **Crashes cost nothing extra:** 12,444 crashes in 100,000 faulty sagas, and every invariant held. A crash is just a step that runs again.
- **Recovery's job:** scanning 1,007,844 records to find open sagas took 8.38–17.44 ms (15.76–24.85 ms for the faulty run's 1,007,947), and 0 were open. A real log would keep a checkpoint or an index of open sagas so that recovery never scans everything.

**Concurrency in a real orchestrator:**
- Many sagas run at once, but one saga's steps never do: shard sagas by id across workers, or take a lease per saga (LLD [Day 50](day-50-lease-lock-with-fencing-tokens.md)), so two orchestrator instances never drive the same saga.
- Log writes per saga are ordered (one partition per saga id).
- Services must handle concurrent duplicates of the same key atomically (a unique constraint on the key).

## 11. Extensibility: likely follow-ups
> **In one line:** what changes when the interviewer pushes further.
>
> **Picture:** the agent's harder trips.

- **Parallel steps:** reserve and charge in parallel. Each still has a key and an undo, and the saga waits for both before the pivot.
- **Timeouts per saga:** a deadline after which an open saga is aborted by a sweeper. This is where logging `begin` before sending becomes essential (section 6, item 8).
- **Human steps:** an approval step with a long timeout, modelled as a step whose "call" waits for an event.
- **Choreography instead:** each service emits events and the next reacts. There is no central log; the saga's state is spread over the services, which makes it harder to see and to change. As I know them, Temporal and Step Functions push teams towards orchestration for this reason.
- **Retries with backoff and jitter,** and a dead-letter queue for undos that keep failing. An undo must eventually succeed, so a human has to see it.
- **Versioning sagas:** a deploy while sagas are in flight; old sagas finish on the old definition.

## 12. Common mistakes
> **In one line:** the saga bugs that lose money or stock.
>
> **Picture:** the trips the agent got wrong.

1. An idempotency key per attempt instead of per step.
2. Services without dedup on the action or the undo.
3. Treating a timeout as failure *and* not undoing the step.
4. Treating a timeout as success.
5. Undo that arrives first, with no tombstone; the late action then applies.
6. Undo given up after a few tries.
7. Compensating after the pivot, or a non-compensable step before it.
8. Ending the saga before its last step is confirmed.
9. Logging after acting, with anything that can abort a saga on its own.
10. Two orchestrator instances driving the same saga.
11. A compensation that isn't a real inverse (refunding a different amount, releasing different stock).
12. Recovery code separate from normal code, tested only by the first real crash.

## 13. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the agent's checklist before closing a trip.

- Every step: action, undo, key per saga and step, what "refused" and "timeout" mean.
- The pivot is named; the steps after it are retriable until they succeed.
- Undo covers every begun step, including ambiguous ones; services keep tombstones.
- Undos are idempotent and retried until done; a dead-letter path for humans.
- The log is written before acting; recovery is the same code as running.
- One driver per saga (lease or shard); log ordered per saga.
- Invariants are written down and checked: all or nothing, conservation.

## 14. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards in the agent's pocket.

1. **Saga or two-phase commit?** A saga when the steps live in different services and can't hold locks for long; it gives all-or-nothing effects, not isolation. 2PC (LLD Day 62) when a short, locked, atomic commit is possible and the participants support it.
2. **What if payment times out?** Retry with the same key; after a few tries, treat it as failed and undo it as well, because it may have happened: test 6.
3. **What if the undo arrives before the action?** The service keeps a tombstone and refuses the action later: test 5.
4. **What if the orchestrator crashes?** It resumes from the log, resending the in-flight step with the same key: test 8, and 6,317 crashes in the model check with no failure.
5. **Why the same key after a crash?** A new key charged twice (test 8) and failed 1,160 random runs.
6. **What's a pivot?** The step after which the saga only goes forward; later steps are retried until they succeed (test 10).
7. **Do compensations need to be in reverse order?** When steps depend on each other, yes. Here they didn't, and forward order passed everything; keep reverse as the rule.
8. **Can a compensation fail?** It may fail for a while; it is retried until it succeeds. Giving up after 3 tries failed test 9.
9. **What isolation do sagas give?** None between sagas: another saga can see a reserved-then-released item. Use semantic locks (a "pending" state), commutative updates, or re-checks.
10. **Orchestration or choreography?** Orchestration for anything with more than a few steps: one place to see and change the flow.
11. **How do you test it?** Invariants plus fault injection: loss, duplicates, late messages and crashes at every point. Here, 2,000 random runs and 12 targeted tests.
12. **How fast is it?** The orchestration logic took 4.56–5.51 µs a saga here; the log writes and network round trips dominate in production.

## 15. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the agent's complaints file.

1. **Customers were charged twice after an orchestrator restart.** Keys were generated per attempt; make them per saga and step.
2. **Some cancelled orders were still charged.** The payment request arrived after its undo, with no tombstone; store one.
3. **Stock slowly leaks: reserved, never sold, never released.** Undo covered only confirmed steps; cover begun ones.
4. **Orders marked complete never got their email.** The saga ended before the last step was confirmed; wait for it.
5. **A refund went out twice.** The undo wasn't idempotent; record undone keys.
6. **Shipped orders were marked cancelled.** The saga compensated after the pivot; retry forward instead.

## 16. Quick revision
> **In one line:** the rules on one card.
>
> **Picture:** the agent's notebook cover.

- Log before acting; decide from the log; recovery = running.
- One key per saga and step.
- Timeout = maybe: undo it too.
- Tombstones for early undos.
- Undos idempotent and retried until done.
- After the pivot, only forward.
- Practice: [Day 69 practice problems](day-69-practice-problems.md).
