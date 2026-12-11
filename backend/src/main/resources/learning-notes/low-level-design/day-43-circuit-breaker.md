# Day 43: Design a Circuit Breaker (Resilience4j-style: CLOSED, OPEN and HALF_OPEN; a sliding window of the last N calls with a minimum before any decision; failure-rate and slow-call thresholds where "at the threshold" opens; a timed open state that turns half-open exactly on time; a fixed number of trial calls decided only when all have finished; ignored outcomes; late results ignored by a generation number; a list model on 2,000 random runs; 8 mutants plus one equivalent mutant; and real threads at the half-open gate)

**Goal:** design the small state machine that stops a service from hammering a dependency that is already down. Interviewers ask it as "design a circuit breaker", "make calls to a flaky payment API safe", or as a follow-up to a rate limiter (Day 11). Libraries such as Resilience4j (Java), Polly (.NET) and the old Netflix Hystrix do this, as I know them. The states are easy to draw; the questions that sink candidates are the **exact rules**: how many calls before deciding, does exactly 50% open it, what counts as slow, how many trial calls, and what happens to a result that comes back after the state already changed.

**Run:** `java CircuitBreakerLld.java` on JDK 21 (about 2 s, mostly random runs) and `java BreakerRace.java` (about 4 s; its numbers change every run). **Practice set:** [Day 43 practice problems](day-43-practice-problems.md). Related: [Day 11 rate limiter](day-11-rate-limiter.md), [Day 41 connection pool](day-41-connection-pool.md) (another gate with a limit), [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** both programs were compiled and run with JDK 21 on 6 Dec 2026; their real output is pasted under them. `CircuitBreakerLld` was run 6 more times with identical output (md5 `2c7d76c6…` each time: 12/12 tests passed, all 8 mutants killed). Its times are plain numbers on a fake clock, so every run is the same. `BreakerRace` uses real threads; its ranges come from 7 runs. The rules follow Resilience4j's documented behaviour as I know it (count-based window, minimum number of calls, "equal or greater" thresholds, permitted calls in half-open); I didn't run Resilience4j itself, so treat the library comparison as "as I know it".

**Three things learned while building it:**
- **One of my mutants could never fail.** `KeepWindowOnOpen` (don't clear the window when opening) passed all 12 tests and all 2,000 random runs, because the window is cleared again when the breaker closes after recovery, and nothing reads it in between. Two clears, either one enough. I kept it in the program as a printed "equivalent mutant" and replaced it with an off-by-one at the end of the open wait (`LateHalfOpen`), which the tests and 759 of 2,000 random runs catch. It even shows itself in its error: "rejected: open, retry in 0 ms".
- **The breaker opened one call earlier than the demo's label said.** I wrote the demo step as "5 calls fail", but after 4 good calls the 4th failure makes 4 of 8 = 50%, which is "at the threshold", so the 5th caller was rejected. The demo now prints each of the 5 results.
- **A race that a barrier hides.** Sixteen threads released by a `CyclicBarrier` broke the "at most 3 trial calls" rule in only 0–3 of 10,000 rounds, because a barrier wakes threads one after another. Six threads spinning on one shared flag broke it in 1,983–1,999 of 2,000 rounds, letting all 6 through at once in some rounds. My first spinning version used 16 threads on this 8-core box and took about 96 s per strategy, because spinning threads starve each other when there are more of them than cores.

---

## 1. Words you need today
> **In one line:** the vocabulary of circuit breakers.
>
> **Picture:** the fuse box in a house: when too much goes wrong, a switch flips and cuts the power until someone tries it again.

| Word | Meaning |
|---|---|
| Dependency | the other service you call (a payment API, a database) |
| Circuit breaker | a wrapper that stops calling a dependency that keeps failing |
| CLOSED | normal: calls go through, results are counted |
| OPEN | tripped: calls are refused at once, without calling the dependency |
| HALF_OPEN | testing: a few trial calls go through to see if the dependency is back |
| Sliding window (count-based) | the last N counted calls; the oldest drops out when a new one arrives |
| Minimum number of calls | no decision until the window has at least this many calls |
| Failure rate | failed calls ÷ calls in the window |
| Slow call | a call longer than the slow limit, even if it succeeded |
| Wait duration | how long the breaker stays OPEN before trying again |
| Trial calls (permitted calls in half-open) | how many calls half-open lets through |
| Ignored outcome | an error that says nothing about the dependency's health (a 404, a declined card); not counted at all |
| Permit | the ticket a caller gets before calling; the result is reported with it |
| Generation | a number that changes on every state change; a permit from an older generation is stale |
| Fail fast | refuse at once instead of waiting for a timeout |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the electrician's rule card on the fuse box door.

**Functional:**
- `acquire(now)`: in CLOSED, give a permit; in OPEN, refuse with the time left; in HALF_OPEN, give a permit only while fewer than `trials` have been given.
- `finish(permit, now, ms, outcome)`: outcome `ok`, `fail` or `ignore`; a call is slow if `ms` > the slow limit.
- CLOSED: count the call in a window of the last `window` calls; once the window has at least `minCalls` calls, open if the failure rate **or** the slow rate is **at or above** its threshold. Opening clears the window.
- OPEN: after exactly `waitMs`, turn HALF_OPEN (checked lazily on the next call).
- HALF_OPEN: when all `trials` trial calls have finished, open again if the trials' failure or slow rate is at or above the threshold, else close with an empty window. An ignored trial gives its slot back.
- A result whose permit was given in an earlier state is ignored.

**Non-functional:** every call takes the time, so tests and the model are exact; clear error strings; the same answers on every run; safe under real threads (§10).

**Out of scope (say so):** time-based windows (calls in the last 60 s; in the practice set), retries and backoff (a separate layer, §11), bulkheads, distributed breakers shared by many servers, and metrics export.

## 3. Entities and responsibilities
> **In one line:** a config, one class with the state machine, and a ring buffer.
>
> **Picture:** a rule card, a switch with three positions, and a strip of 10 boxes, each ticked "ok", "failed" or "slow".

| Class | Owns | Doesn't own |
|---|---|---|
| `Cfg` (record) | the seven numbers; refuses bad combinations (minimum larger than the window) | state |
| `Breaker` | state, generation, open time, the ring buffer and its counts, half-open trial counts, permits, rejected and opened counters | calling the dependency, retries |
| `Model` (tests only) | every counted call in a list; window, rates and decisions re-derived from the list each time | anything in production |

## 4. Class diagram and the data flow
> **In one line:** every call goes through `acquire` and `finish`, and both first check the clock.
>
> **Picture:** a turnstile that checks the clock, then the switch position, then lets you through or not.

```text
Breaker ──owns──► Cfg(failPct, slowPct, slowMs, window, minCalls, waitMs, trials)
        ──owns──► ring: boolean[] rFail, rSlow + head, n, nFail, nSlow       last `window` calls, O(1) per call
        ──owns──► permits: HashMap<id, generation>
acquire(now):  time(now) [OPEN and now ≥ openedAt + wait → HALF_OPEN, gen++]
               OPEN → "rejected: open, retry in X ms"
               HALF_OPEN and issued = trials → "rejected: half-open, trials busy"
               else issue permit (id → gen)
finish(id, now, ms, outcome):  time(now) → permit's gen ≠ gen → "ignored (stale)"
               ignore → (HALF_OPEN: give the slot back) → "not counted"
               HALF_OPEN: count trial → all done? → over threshold ? OPEN : CLOSED (empty window), gen++
               CLOSED: record in ring → n ≥ minCalls and (fail% ≥ or slow% ≥) → OPEN (clear window), gen++
```

```text
            failures ≥ threshold                     wait is over
  CLOSED ─────────────────────────► OPEN ───────────────────────────► HALF_OPEN
     ▲      (after minCalls calls)    ▲                                    │
     │                                └──── trials bad (≥ threshold) ──────┤
     └─────────────────────── trials good (all finished) ──────────────────┘
```

## 5. APIs
> **In one line:** two calls per use, plus a status line.
>
> **Picture:** take a ticket at the turnstile, hand it back on the way out.

```java
String acquire(long now)                                  // "permit 7" / "rejected: open, retry in 4999 ms" / "rejected: half-open, trials busy"
String finish(long id, long now, long ms, String outcome) // "CLOSED (calls 4, failed 1, slow 0)" / "OPEN (until 5023)" / "ignored (stale) / ..." / "not counted / ..."
String show()                                             // the state line
String stats()                                            // "state=CLOSED rejected=3 opened=1 in-flight=0"
```

A time earlier than the last call throws `IllegalStateException("time went backwards")`; an unknown or already finished permit throws `IllegalArgumentException("unknown permit 9")`; a bad outcome or a bad config throws `IllegalArgumentException`.

**Why two calls and not `call(Supplier)`?** A wrapper like `breaker.run(() -> pay())` is nicer for users and is what libraries offer, as I know them, but it hides the time between start and end. With two calls the tests can finish calls out of order and late, which is exactly where the bugs are (§6, decision 6).

## 6. The key design decisions
> **In one line:** decide on enough calls, at the threshold, with a fixed number of trials, and ignore anything from an older state.
>
> **Picture:** a doctor who doesn't diagnose from one cough, who sends you home only after all three test results are back, and who ignores lab results from last month.

1. **A minimum before any decision.** One failure out of one call is 100%; opening on that would trip the breaker on every blip. With `minCalls` 5, four failures out of four stay closed and the fifth opens (test 3). The `NoMinimum` mutant breaks this and fails 7 of the 12 tests.
2. **"At the threshold" opens.** 2 failures in 4 calls is 50%, and with a threshold of 50% the breaker opens (test 2, and in the demo, 4 of 8). Resilience4j describes its threshold as "equal or greater", as I know it. Compare with whole numbers, `bad × 100 ≥ pct × total`, so there is no rounding. The `StrictThreshold` mutant uses `>`.
3. **Slow calls count too.** A dependency that answers in 3 s instead of 100 ms is "up" but useless, and it ties up your threads. Slow means **strictly longer** than the limit: exactly 1,000 ms isn't slow, 1,001 ms is (test 7). A call can be both failed and slow (the demo's timeouts are both). The `SlowAtLimit` mutant uses `≥`.
4. **The wait ends exactly on time, checked lazily.** No timer thread: each `acquire` and `finish` first checks `now ≥ openedAt + waitMs`. At 5,099 the answer is "retry in 1 ms", at 5,100 a trial goes through (test 4). The `LateHalfOpen` mutant uses `>` and says "retry in 0 ms".
5. **A fixed number of trials, decided when all are back.** Half-open admits 3 trial calls; a 4th caller is refused while they run (test 5). The decision waits for the third result: ok, ok, fail is 33% (closes); fail, ok, fail is 67% (opens again with a new timer) (test 6). The `UnlimitedTrials` mutant lets everyone through, which can flood a dependency that is just coming back; `DecideOnFirstTrial` closes after one good answer.
6. **Generations make late results harmless.** A call that started while CLOSED may finish after the breaker opened, or even after it turned half-open. Its result says nothing about the trials, so each permit stores the generation it was issued in, and a result from an older generation is ignored (test 9, and the demo's call from t=10). The `AcceptStale` mutant counts them: a late failure from before the outage can then fail a half-open trial round.
7. **Ignored outcomes are neither good nor bad.** A 404 or a declined card means the dependency worked. Counting them as failures (`CountIgnored`) opens the breaker when customers mistype; counting them as successes would hide an outage behind a flood of 404s. In half-open an ignored trial gives its slot back, so the 3 trials are 3 real answers (test 8).
8. **A fresh window after a state change.** The window describes the current CLOSED period only. My program clears it on opening **and** on closing; the equivalent-mutant check shows that either one alone is enough.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests, 8 mutants, the random-run counts and the equivalent mutant in one file.
>
> **Picture:** the working fuse box with its test bench.

```java
import java.util.*; import java.util.concurrent.Callable;
public class CircuitBreakerLld {                                                // a circuit breaker (Resilience4j-style) on a fake clock
    enum State { CLOSED, OPEN, HALF_OPEN }
    record Cfg(int failPct, int slowPct, long slowMs, int window, int minCalls, long waitMs, int trials) {
        Cfg { if (window < 1 || minCalls < 1 || minCalls > window || trials < 1 || waitMs < 0 || failPct < 1 || failPct > 100 || slowPct < 1 || slowPct > 100)
                throw new IllegalArgumentException("bad config"); }
        static Cfg standard() { return new Cfg(50, 50, 1_000, 10, 5, 5_000, 3); }   // fail or slow rate 50%, slow = over 1 s, last 10 calls, at least 5, open 5 s, 3 trials
    }
    interface Factory { Breaker make(Cfg c); }

    static class Breaker {
        final Cfg c; State state = State.CLOSED; long openedAt, lastNow = Long.MIN_VALUE; int gen = 0;   // gen changes on every state change
        final boolean[] rFail, rSlow; int head = 0, n = 0, nFail = 0, nSlow = 0;  // the ring buffer of the last `window` counted calls
        int issued = 0, done = 0, tFail = 0, tSlow = 0;                          // half-open trial bookkeeping
        final Map<Long, Integer> permits = new HashMap<>(); long nextId = 0; int rejected = 0, opened = 0;
        Breaker(Cfg c) { this.c = c; rFail = new boolean[c.window()]; rSlow = new boolean[c.window()]; }

        // ---- hooks: one rule each (the tests' mutants override them) ----
        boolean countsIgnored() { return false; }                               // an ignored outcome (e.g. a 404) is neither success nor failure
        boolean needsMinimum() { return true; }                                  // no decision before minCalls calls
        boolean over(int bad, int total, int pct) { return bad * 100L >= (long) pct * total; }   // "at or above" the threshold opens
        boolean isSlow(long ms) { return ms > c.slowMs(); }                      // slow = strictly longer than slowMs
        boolean dropsStale() { return true; }                                    // results of permits from an earlier state are ignored
        boolean limitsTrials() { return true; }                                  // half-open admits only `trials` calls
        boolean waitsForAllTrials() { return true; }                             // decide only when every trial has finished
        boolean clearsOnOpen() { return true; }                                  // opening empties the window
        boolean waitOver(long now) { return now >= openedAt + c.waitMs(); }        // the wait ends AT openedAt + waitMs

        void time(long now) {
            if (now < lastNow) throw new IllegalStateException("time went backwards"); lastNow = now;
            if (state == State.OPEN && waitOver(now)) { state = State.HALF_OPEN; gen++; issued = done = tFail = tSlow = 0; }   // lazy: checked on every call
        }
        void open(long now) {
            state = State.OPEN; openedAt = now; gen++; opened++;
            if (clearsOnOpen()) clearWindow();
        }
        void clearWindow() { Arrays.fill(rFail, false); Arrays.fill(rSlow, false); head = n = nFail = nSlow = 0; }
        void record(boolean fail, boolean slow) {
            if (n == c.window()) { if (rFail[head]) nFail--; if (rSlow[head]) nSlow--; } else n++;   // the oldest call drops out
            rFail[head] = fail; rSlow[head] = slow; if (fail) nFail++; if (slow) nSlow++; head = (head + 1) % c.window();
        }
        String acquire(long now) {
            time(now);
            if (state == State.OPEN) { rejected++; return "rejected: open, retry in " + (openedAt + c.waitMs() - now) + " ms"; }
            if (state == State.HALF_OPEN) { if (limitsTrials() && issued >= c.trials()) { rejected++; return "rejected: half-open, trials busy"; } issued++; }
            long id = ++nextId; permits.put(id, gen); return "permit " + id;
        }
        String finish(long id, long now, long ms, String outcome) {
            if (!outcome.equals("ok") && !outcome.equals("fail") && !outcome.equals("ignore")) throw new IllegalArgumentException("bad outcome " + outcome);
            time(now); Integer g = permits.remove(id);
            if (g == null) throw new IllegalArgumentException("unknown permit " + id);
            if (g != gen && dropsStale()) return "ignored (stale) / " + show();
            boolean ignore = outcome.equals("ignore") && !countsIgnored(), fail = !ignore && !outcome.equals("ok"), slow = !ignore && isSlow(ms);
            if (state == State.HALF_OPEN) {
                if (ignore) { issued--; return "not counted / " + show(); }       // the trial slot is given back
                done++; if (fail) tFail++; if (slow) tSlow++;
                boolean all = done >= c.trials();
                if (all || !waitsForAllTrials()) {
                    int base = waitsForAllTrials() ? c.trials() : done;
                    if (over(tFail, base, c.failPct()) || over(tSlow, base, c.slowPct())) open(now);
                    else { state = State.CLOSED; gen++; clearWindow(); }
                }
                return show();
            }
            if (state != State.CLOSED || ignore) return (ignore ? "not counted / " : "") + show();
            record(fail, slow);
            if ((!needsMinimum() || n >= c.minCalls()) && (over(nFail, n, c.failPct()) || over(nSlow, n, c.slowPct()))) open(now);
            return show();
        }
        String show() {
            return switch (state) {
                case CLOSED -> "CLOSED (calls " + n + ", failed " + nFail + ", slow " + nSlow + ")";
                case OPEN -> "OPEN (until " + (openedAt + c.waitMs()) + ")";
                case HALF_OPEN -> "HALF_OPEN (trials " + done + "/" + c.trials() + " done, " + issued + " issued)";
            };
        }
        String stats() { return "state=" + state + " rejected=" + rejected + " opened=" + opened + " in-flight=" + permits.size(); }
    }

    // ---- mutants: each breaks one rule ----
    static class CountIgnored extends Breaker { CountIgnored(Cfg c) { super(c); } boolean countsIgnored() { return true; } }
    static class NoMinimum extends Breaker { NoMinimum(Cfg c) { super(c); } boolean needsMinimum() { return false; } }
    static class StrictThreshold extends Breaker { StrictThreshold(Cfg c) { super(c); } boolean over(int b, int t, int p) { return b * 100L > (long) p * t; } }
    static class SlowAtLimit extends Breaker { SlowAtLimit(Cfg c) { super(c); } boolean isSlow(long ms) { return ms >= c.slowMs(); } }
    static class AcceptStale extends Breaker { AcceptStale(Cfg c) { super(c); } boolean dropsStale() { return false; } }
    static class UnlimitedTrials extends Breaker { UnlimitedTrials(Cfg c) { super(c); } boolean limitsTrials() { return false; } }
    static class DecideOnFirstTrial extends Breaker { DecideOnFirstTrial(Cfg c) { super(c); } boolean waitsForAllTrials() { return false; } }
    static class LateHalfOpen extends Breaker { LateHalfOpen(Cfg c) { super(c); } boolean waitOver(long now) { return now > openedAt + c.waitMs(); } }
    static class KeepWindowOnOpen extends Breaker { KeepWindowOnOpen(Cfg c) { super(c); } boolean clearsOnOpen() { return false; } }   // equivalent: see main

    // ---- the model: keeps every counted call in a list and re-derives everything from it ----
    static final class Model {
        final Cfg c; String st = "CLOSED"; long until, last = Long.MIN_VALUE; int epoch = 0, rejected = 0, opened = 0;
        List<int[]> calls = new ArrayList<>(); List<int[]> trials = new ArrayList<>(); int trialSlots = 0;   // int[]{fail, slow}
        Map<Long, Integer> out = new TreeMap<>(); long ids = 0;
        Model(Cfg c) { this.c = c; }
        List<int[]> win() { return calls.subList(Math.max(0, calls.size() - c.window()), calls.size()); }
        static int sum(List<int[]> l, int k) { int s = 0; for (int[] x : l) s += x[k]; return s; }
        void tick(long now) {
            if (now < last) throw new IllegalStateException("time went backwards"); last = now;
            if (st.equals("OPEN") && now - until >= 0) { st = "HALF_OPEN"; epoch++; trials = new ArrayList<>(); trialSlots = 0; }
        }
        void goOpen(long now) { st = "OPEN"; until = now + c.waitMs(); epoch++; opened++; calls = new ArrayList<>(); }
        boolean bad(List<int[]> l) { int t = l.size(); return 100 * sum(l, 0) >= c.failPct() * t || 100 * sum(l, 1) >= c.slowPct() * t; }
        String acquire(long now) {
            tick(now);
            if (st.equals("OPEN")) { rejected++; return "rejected: open, retry in " + (until - now) + " ms"; }
            if (st.equals("HALF_OPEN")) { if (trialSlots == c.trials()) { rejected++; return "rejected: half-open, trials busy"; } trialSlots++; }
            out.put(++ids, epoch); return "permit " + ids;
        }
        String finish(long id, long now, long ms, String o) {
            if (!List.of("ok", "fail", "ignore").contains(o)) throw new IllegalArgumentException("bad outcome " + o);
            tick(now); Integer e = out.remove(id);
            if (e == null) throw new IllegalArgumentException("unknown permit " + id);
            if (e != epoch) return "ignored (stale) / " + show();
            if (o.equals("ignore")) { if (st.equals("HALF_OPEN")) trialSlots--; return "not counted / " + show(); }
            int[] r = {o.equals("fail") ? 1 : 0, ms > c.slowMs() ? 1 : 0};
            if (st.equals("HALF_OPEN")) {
                trials.add(r);
                if (trials.size() == c.trials()) { if (bad(trials)) goOpen(now); else { st = "CLOSED"; epoch++; calls = new ArrayList<>(); } }
            } else { calls.add(r); if (win().size() >= c.minCalls() && bad(win())) goOpen(now); }
            return show();
        }
        String show() {
            if (st.equals("OPEN")) return "OPEN (until " + until + ")";
            if (st.equals("HALF_OPEN")) return "HALF_OPEN (trials " + trials.size() + "/" + c.trials() + " done, " + trialSlots + " issued)";
            List<int[]> w = win(); return "CLOSED (calls " + w.size() + ", failed " + sum(w, 0) + ", slow " + sum(w, 1) + ")";
        }
        String stats() { return "state=" + st + " rejected=" + rejected + " opened=" + opened + " in-flight=" + out.size(); }
    }

    static String err(Callable<String> k) { try { return k.call(); } catch (Exception e) { return "ERR " + e.getMessage(); } }
    static int passed = 0, failed = 0; static boolean quiet = false;
    static void check(String name, boolean ok) { if (ok) passed++; else failed++; if (!quiet) System.out.println("  " + (ok ? "PASS " : "FAIL ") + name); }
    static long id(String permit) { return Long.parseLong(permit.substring(7)); }
    static String call(Breaker b, long t, long ms, String o) { String p = b.acquire(t); return p.startsWith("permit") ? b.finish(id(p), t, ms, o) : p; }   // acquire + finish at once

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); int w = 2 + r.nextInt(7);
        Cfg c = new Cfg(new int[]{25, 50, 50, 60, 100}[r.nextInt(5)], new int[]{50, 100}[r.nextInt(2)], 1_000, w, 1 + r.nextInt(w), new long[]{100, 500}[r.nextInt(2)], 1 + r.nextInt(3));
        Breaker b = f.make(c); Model m = new Model(c); List<Long> held = new ArrayList<>(); long now = 0; long[] durs = {10, 400, 999, 1_000, 1_001, 3_000};
        int ops = 20 + r.nextInt(80);
        for (int k = 0; k < ops; k++) {
            double x = r.nextDouble(); String a, z;
            if (x < .25) now += r.nextInt(4) == 0 ? c.waitMs() : r.nextInt(60);  // sometimes jump exactly one wait
            final long t = now;
            if (x < .45) { a = err(() -> b.acquire(t)); z = err(() -> m.acquire(t)); if (!a.equals(z)) return false; if (a.startsWith("permit")) held.add(id(a)); }
            else if (x < .93 && !held.isEmpty()) {
                long p = held.remove(r.nextInt(held.size())); long ms = durs[r.nextInt(durs.length)];
                String o = r.nextInt(10) == 0 ? "ignore" : r.nextInt(100) < 40 ? "fail" : "ok";
                a = err(() -> b.finish(p, t, ms, o)); z = err(() -> m.finish(p, t, ms, o));
            }
            else if (x < .96) { long p = r.nextInt(5) + 1; a = err(() -> b.finish(p + 1_000, t, 5, "ok")); z = err(() -> m.finish(p + 1_000, t, 5, "ok")); }
            else { long back = now - 1 - r.nextInt(3); a = err(() -> b.acquire(back)); z = err(() -> m.acquire(back)); if (now > 0 && !a.equals("ERR time went backwards")) return false; }
            if (!a.equals(z) || !b.stats().equals(m.stats()) || !b.show().equals(m.show())) return false;
        }
        return true;
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int f0 = failed; Cfg std = Cfg.standard();
        { Breaker b = f.make(new Cfg(50, 50, 1_000, 4, 4, 5_000, 3)); String s1 = call(b, 1, 10, "fail"); call(b, 2, 10, "ok"); call(b, 3, 10, "ok"); String s4 = call(b, 4, 10, "ok"), s5 = call(b, 5, 10, "ok");
          check("happy path and sliding window: 1 failure in 4 calls (25%) stays closed; a 5th call pushes the failure out of the last 4",
              s1.equals("CLOSED (calls 1, failed 1, slow 0)") && s4.equals("CLOSED (calls 4, failed 1, slow 0)") && s5.equals("CLOSED (calls 4, failed 0, slow 0)")); }
        { Breaker b = f.make(new Cfg(50, 50, 1_000, 10, 4, 5_000, 3)); call(b, 1, 10, "ok"); call(b, 2, 10, "fail"); call(b, 3, 10, "ok"); String s = call(b, 4, 10, "fail");
          check("exactly at the threshold opens: 2 failures in 4 calls is 50%, and 50% means open", s.equals("OPEN (until 5004)")); }
        { Breaker b = f.make(std); String s = ""; for (int i = 1; i <= 4; i++) s = call(b, i, 10, "fail"); String s5 = call(b, 5, 10, "fail");
          check("no decision before the minimum: 4 failures out of 4 stay closed (minimum 5); the 5th opens", s.equals("CLOSED (calls 4, failed 4, slow 0)") && s5.equals("OPEN (until 5005)")); }
        { Breaker b = f.make(std); for (int i = 1; i <= 5; i++) call(b, 100, 10, "fail"); String r1 = b.acquire(2_000), r2 = b.acquire(5_099), p = b.acquire(5_100);
          check("open rejects with the time left, and lets a trial through exactly when the wait is over (100 + 5,000 = 5,100)",
              r1.equals("rejected: open, retry in 3100 ms") && r2.equals("rejected: open, retry in 1 ms") && p.equals("permit 6") && b.show().equals("HALF_OPEN (trials 0/3 done, 1 issued)")); }
        { Breaker b = f.make(std); for (int i = 1; i <= 5; i++) call(b, 0, 10, "fail"); String a = b.acquire(5_000), bb = b.acquire(5_000), cc = b.acquire(5_000), d = b.acquire(5_001);
          check("half-open admits exactly 3 trial calls; a 4th caller is rejected while they run", a.startsWith("permit") && bb.startsWith("permit") && cc.startsWith("permit") && d.equals("rejected: half-open, trials busy") && b.rejected == 1); }
        { Breaker b = f.make(std); for (int i = 1; i <= 5; i++) call(b, 0, 10, "fail"); long x = id(b.acquire(5_000)), y = id(b.acquire(5_000)), z = id(b.acquire(5_000));
          String s1 = b.finish(x, 5_010, 10, "ok"), s2 = b.finish(y, 5_020, 10, "ok"), s3 = b.finish(z, 5_030, 10, "fail");
          Breaker e = f.make(std); for (int i = 1; i <= 5; i++) call(e, 0, 10, "fail"); long u = id(e.acquire(5_000)), v = id(e.acquire(5_000)), q = id(e.acquire(5_000));
          e.finish(u, 5_010, 10, "fail"); e.finish(v, 5_020, 10, "ok"); String s6 = e.finish(q, 5_030, 10, "fail");
          check("half-open decides only after all 3 trials: ok, ok, fail (33%) closes at the 3rd; fail, ok, fail (67%) opens again with a new timer",
              s1.equals("HALF_OPEN (trials 1/3 done, 3 issued)") && s2.equals("HALF_OPEN (trials 2/3 done, 3 issued)") && s3.equals("CLOSED (calls 0, failed 0, slow 0)") && s6.equals("OPEN (until 10030)")); }
        { Breaker b = f.make(std); String s = ""; for (int i = 1; i <= 5; i++) s = call(b, i, 1_000, "ok"); String t1 = s; for (int i = 6; i <= 10; i++) s = call(b, i, 1_001, "ok");
          check("slow calls: exactly 1,000 ms is not slow; 5 successful calls of 1,001 ms in the last 10 reach 50% slow and open the breaker",
              t1.equals("CLOSED (calls 5, failed 0, slow 0)") && s.equals("OPEN (until 5010)")); }
        { Breaker b = f.make(std); String s = ""; for (int i = 1; i <= 6; i++) s = call(b, i, 10, "ignore");
          Breaker h = f.make(std); for (int i = 1; i <= 5; i++) call(h, 0, 10, "fail"); long a = id(h.acquire(5_000)); h.acquire(5_000); h.acquire(5_000); String full = h.acquire(5_000);
          String freed = h.finish(a, 5_001, 10, "ignore"), again = h.acquire(5_002);
          check("ignored outcomes (like a 404) count as nothing; in half-open an ignored trial gives its slot back",
              s.equals("not counted / CLOSED (calls 0, failed 0, slow 0)") && full.startsWith("rejected") && freed.equals("not counted / HALF_OPEN (trials 0/3 done, 2 issued)") && again.startsWith("permit")); }
        { Breaker b = f.make(std); long late = id(b.acquire(1)); for (int i = 2; i <= 6; i++) call(b, i, 10, "fail"); b.acquire(5_006); String s = b.finish(late, 5_007, 9_000, "fail");
          check("a late result from before the breaker opened is ignored, even after it turned half-open", s.equals("ignored (stale) / HALF_OPEN (trials 0/3 done, 1 issued)")); }
        { Breaker b = f.make(std); for (int i = 1; i <= 5; i++) call(b, 0, 10, "fail"); for (int i = 0; i < 3; i++) call(b, 5_000, 10, "ok"); String s = call(b, 5_001, 10, "fail");
          String s2 = ""; for (int i = 0; i < 3; i++) s2 = call(b, 5_002, 10, "ok");
          check("after recovery the window starts empty: one failure is 1 of 1 calls, under the minimum, so it stays closed", s.equals("CLOSED (calls 1, failed 1, slow 0)") && s2.equals("CLOSED (calls 4, failed 1, slow 0)")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd);
          check("2,000 random runs (random configs, calls finishing out of order, waits that end exactly on time, slow calls, ignored and stale results, bad input) match the list model", ok); }
        { Breaker b = f.make(std); long p = id(b.acquire(10)); String a = b.finish(p, 11, 5, "ok");
          check("bad input is refused: time going backwards, an unknown permit, finishing a permit twice, a bad outcome, minimum calls larger than the window",
              err(() -> b.acquire(9)).equals("ERR time went backwards") && err(() -> b.finish(99, 12, 5, "ok")).equals("ERR unknown permit 99") && err(() -> b.finish(p, 12, 5, "ok")).equals("ERR unknown permit 1")
              && err(() -> b.finish(1, 12, 5, "maybe")).equals("ERR bad outcome maybe") && err(() -> f.make(new Cfg(50, 50, 1_000, 4, 5, 10, 1)).show()).equals("ERR bad config") && a.startsWith("CLOSED")); }
        quiet = false; return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("demo: a shop calling a payment service (time in ms; standard config: last 10 calls, at least 5, 50% fails or 50% slow over 1,000 ms, open 5 s, 3 trials):");
        Breaker g = new Breaker(Cfg.standard()); long[] p = new long[1];
        Object[][] steps = {
            {"t=0..3: 4 calls ok", (Callable<String>) () -> { String s = ""; for (int i = 0; i < 4; i++) s = call(g, i, 120, "ok"); return s; }},
            {"t=10: a call starts (permit kept)", (Callable<String>) () -> { String s = g.acquire(10); p[0] = id(s); return s; }},
            {"t=20..24: 5 calls, each times out", (Callable<String>) () -> { StringBuilder s = new StringBuilder(); for (int i = 20; i < 25; i++) s.append(i > 20 ? " | " : "").append(call(g, i, 2_000, "fail")); return s.toString(); }},
            {"t=25: next caller", (Callable<String>) () -> g.acquire(25)},
            {"t=900: the call from t=10 ends, failed", (Callable<String>) () -> g.finish(p[0], 900, 890, "fail")},
            {"t=5023: a caller (wait just over)", (Callable<String>) () -> { String s = g.acquire(5_023); p[0] = id(s); return s + " / " + g.show(); }},
            {"t=5025..5026: two more trials", (Callable<String>) () -> g.acquire(5_025) + ", " + g.acquire(5_026)},
            {"t=5027: a 4th caller", (Callable<String>) () -> g.acquire(5_027)},
            {"t=5100: the trials end ok, ok, fail", (Callable<String>) () -> g.finish(p[0], 5_100, 100, "ok") + " -> " + g.finish(p[0] + 1, 5_100, 100, "ok") + " -> " + g.finish(p[0] + 2, 5_100, 100, "fail")},
            {"t=5200: a card is declined (ignored)", (Callable<String>) () -> call(g, 5_200, 80, "ignore")},
            {"stats", (Callable<String>) g::stats}};
        for (Object[] s : steps) { try { System.out.printf("  %-38s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        System.out.println("tests on the real design:");
        boolean ok = suite(Breaker::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("CountIgnored", CountIgnored::new); muts.put("NoMinimum", NoMinimum::new); muts.put("StrictThreshold", StrictThreshold::new); muts.put("SlowAtLimit", SlowAtLimit::new);
        muts.put("AcceptStale", AcceptStale::new); muts.put("UnlimitedTrials", UnlimitedTrials::new); muts.put("DecideOnFirstTrial", DecideOnFirstTrial::new); muts.put("LateHalfOpen", LateHalfOpen::new);
        int killed = 0; StringBuilder alone = new StringBuilder();
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String threw = null;
            try { survived = suite(mu.getValue(), false); } catch (RuntimeException e2) { survived = false; threw = e2.toString(); }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : threw != null ? "killed (" + fails + " failing tests, then a test threw: " + threw + ")" : "killed (" + fails + " failing tests)"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { boolean same; try { same = randomRun(mu.getValue(), sd); } catch (RuntimeException e3) { same = false; } if (!same) bad++; }
            alone.append(String.format("  %-18s fails %,d of 2,000 random runs%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random runs alone (no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Breaker::new, sd)) realBad++;
        System.out.println("  real design        fails " + realBad + " of 2,000 random runs");
        int ps = passed, fl = failed; boolean surv = suite(KeepWindowOnOpen::new, false); int kf = failed - fl; passed = ps; failed = fl;
        int kb = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(KeepWindowOnOpen::new, sd)) kb++;
        System.out.println("an equivalent mutant: KeepWindowOnOpen (don't clear the window when opening) " + (surv ? "passes all tests" : "fails " + kf + " tests") + " and fails " + kb + " of 2,000 random runs,");
        System.out.println("  because closing after recovery clears the window again and nothing reads it in between");
    }
}
```

Real output (JDK 21):

```text
demo: a shop calling a payment service (time in ms; standard config: last 10 calls, at least 5, 50% fails or 50% slow over 1,000 ms, open 5 s, 3 trials):
  t=0..3: 4 calls ok                     -> CLOSED (calls 4, failed 0, slow 0)
  t=10: a call starts (permit kept)      -> permit 5
  t=20..24: 5 calls, each times out      -> CLOSED (calls 5, failed 1, slow 1) | CLOSED (calls 6, failed 2, slow 2) | CLOSED (calls 7, failed 3, slow 3) | OPEN (until 5023) | rejected: open, retry in 4999 ms
  t=25: next caller                      -> rejected: open, retry in 4998 ms
  t=900: the call from t=10 ends, failed -> ignored (stale) / OPEN (until 5023)
  t=5023: a caller (wait just over)      -> permit 10 / HALF_OPEN (trials 0/3 done, 1 issued)
  t=5025..5026: two more trials          -> permit 11, permit 12
  t=5027: a 4th caller                   -> rejected: half-open, trials busy
  t=5100: the trials end ok, ok, fail    -> HALF_OPEN (trials 1/3 done, 3 issued) -> HALF_OPEN (trials 2/3 done, 3 issued) -> CLOSED (calls 0, failed 0, slow 0)
  t=5200: a card is declined (ignored)   -> not counted / CLOSED (calls 0, failed 0, slow 0)
  stats                                  -> state=CLOSED rejected=3 opened=1 in-flight=0
tests on the real design:
  PASS happy path and sliding window: 1 failure in 4 calls (25%) stays closed; a 5th call pushes the failure out of the last 4
  PASS exactly at the threshold opens: 2 failures in 4 calls is 50%, and 50% means open
  PASS no decision before the minimum: 4 failures out of 4 stay closed (minimum 5); the 5th opens
  PASS open rejects with the time left, and lets a trial through exactly when the wait is over (100 + 5,000 = 5,100)
  PASS half-open admits exactly 3 trial calls; a 4th caller is rejected while they run
  PASS half-open decides only after all 3 trials: ok, ok, fail (33%) closes at the 3rd; fail, ok, fail (67%) opens again with a new timer
  PASS slow calls: exactly 1,000 ms is not slow; 5 successful calls of 1,001 ms in the last 10 reach 50% slow and open the breaker
  PASS ignored outcomes (like a 404) count as nothing; in half-open an ignored trial gives its slot back
  PASS a late result from before the breaker opened is ignored, even after it turned half-open
  PASS after recovery the window starts empty: one failure is 1 of 1 calls, under the minimum, so it stays closed
  PASS 2,000 random runs (random configs, calls finishing out of order, waits that end exactly on time, slow calls, ignored and stale results, bad input) match the list model
  PASS bad input is refused: time going backwards, an unknown permit, finishing a permit twice, a bad outcome, minimum calls larger than the window
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  CountIgnored: killed (2 failing tests)
  NoMinimum: killed (7 failing tests)
  StrictThreshold: killed (3 failing tests)
  SlowAtLimit: killed (2 failing tests)
  AcceptStale: killed (2 failing tests)
  UnlimitedTrials: killed (3 failing tests)
  DecideOnFirstTrial: killed (3 failing tests)
  LateHalfOpen: killed (2 failing tests, then a test threw: java.lang.NumberFormatException: For input string: "d: open, retry in 0 ms")
  8/8 mutants killed
random runs alone (no hand-written test):
  CountIgnored       fails 1,271 of 2,000 random runs
  NoMinimum          fails 1,191 of 2,000 random runs
  StrictThreshold    fails 1,051 of 2,000 random runs
  SlowAtLimit        fails 1,212 of 2,000 random runs
  AcceptStale        fails 1,275 of 2,000 random runs
  UnlimitedTrials    fails 1,249 of 2,000 random runs
  DecideOnFirstTrial fails 975 of 2,000 random runs
  LateHalfOpen       fails 759 of 2,000 random runs
  real design        fails 0 of 2,000 random runs
an equivalent mutant: KeepWindowOnOpen (don't clear the window when opening) passes all tests and fails 0 of 2,000 random runs,
  because closing after recovery clears the window again and nothing reads it in between
```

## 8. How the built-in pieces work inside
> **In one line:** what the Java pieces used here do, with equivalent code and cost.
>
> **Picture:** the parts inside the fuse box.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `record Cfg(...)` with a compact constructor | an immutable class; the block `Cfg { ... }` runs before the fields are set, so bad values are refused at creation | a final class with a checking constructor | O(1) |
| `enum State` | three objects created once; `switch` on them compiles to a jump on their `ordinal()` | int constants with names | O(1) |
| `switch (state) { case CLOSED -> ... }` (switch expression) | returns a value; the compiler complains if an enum constant is missing | an if-else chain | O(1) |
| `boolean[]` ring + `head = (head + 1) % window` | a fixed array reused in a circle; the slot at `head` is the oldest when full | a queue with `poll` and `offer` | O(1) per call, O(window) memory |
| `Arrays.fill(arr, false)` | a loop writing every slot | `for (...) arr[i] = false` | O(window) |
| `HashMap<Long, Integer>` (permits) | buckets by hash; `remove` returns the old value or `null` | an array indexed by id | O(1) average |
| `List.subList(from, to)` (model) | a view of part of the list, not a copy; changes show through | copying the range | O(1) to make |
| `CyclicBarrier(n, action)` (§10) | the last thread to arrive runs `action`, then wakes all n; it can be reused for the next round | a counter with `wait`/`notifyAll` | each trip wakes threads one after another |
| `Thread.onSpinWait()` (§10) | a hint to the CPU that this is a busy-wait loop (the x86 `PAUSE` instruction, as I know it) | an empty loop | O(1); burns a core |
| `AtomicInteger.compareAndSet(k, k + 1)` (§10) | one CPU instruction (compare-and-swap): set only if the value is still k | a tiny lock | O(1); retried on contention |
| `AtomicInteger.accumulateAndGet(x, Math::max)` (§10) | a CAS loop applying the function | lock, read, max, write | O(1) + retries |

## 9. Dry run of the demo
> **In one line:** the demo's story, line by line.
>
> **Picture:** five seconds in the life of a shop whose payment provider has an outage.

| Time (ms) | Action | Rule at work | Result |
|---|---|---|---|
| 0–3 | 4 calls ok (120 ms) | counted in the window | CLOSED, 4 calls, 0 failed |
| 10 | a call starts | permit 5, generation 0 | still running |
| 20–22 | 3 calls time out (2,000 ms) | failed and slow; 5–7 calls, under 50% | CLOSED (calls 7, failed 3, slow 3) |
| 23 | 4th timeout | 4 of 8 = 50% ≥ 50% and 8 ≥ 5 | **OPEN until 5,023**, window cleared, generation 1 |
| 24, 25 | two callers | fail fast | "retry in 4999 ms", "4998 ms" |
| 900 | the call from t=10 ends, failed | permit from generation 0 | ignored (stale) |
| 5,023 | a caller | wait over exactly now, HALF_OPEN, generation 2 | permit 10 (trial 1 of 3) |
| 5,025–5,026 | two more callers | trials 2 and 3 | permits 11, 12 |
| 5,027 | a 4th caller | all 3 trial slots taken | rejected |
| 5,100 | trials end ok, ok, fail | decide after the 3rd: 1 of 3 = 33% < 50% | **CLOSED**, empty window, generation 3 |
| 5,200 | a declined card | ignored outcome | not counted |

Notice that the breaker refused 3 callers in total and turned the outage into fast "try later" answers, instead of 2-second timeouts for everyone.

## 10. Concurrency: the half-open gate and the counters under real threads
> **In one line:** "look, then take" lets too many trial calls through when threads really arrive together; plain counters lose most results; a lock or a compare-and-set is exact.
>
> **Picture:** three tickets on a counter and six hands grabbing at the same moment: each hand saw a ticket, so six people think they got one.

```java
import java.util.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class BreakerRace {                                                      // real threads: the half-open gate and the result counters
    interface Gate { boolean enter(); void reset(); }
    static final int LIMIT = 3, THREADS = 16, ROUNDS = 10_000;
    static volatile long sink;
    static class CheckThenAct implements Gate {                                 // the obvious code: look, then take
        volatile int issued; long[] started = new long[64];
        public boolean enter() { if (issued < LIMIT) { int k = issued; started[k & 63] = System.nanoTime(); issued = k + 1; return true; } return false; }   // records the trial's start time in between
        public void reset() { issued = 0; }
    }
    static class Locked implements Gate {
        int issued;
        public synchronized boolean enter() { if (issued < LIMIT) { issued++; return true; } return false; }
        public synchronized void reset() { issued = 0; }
    }
    static class CasLoop implements Gate {
        final AtomicInteger issued = new AtomicInteger();
        public boolean enter() { for (;;) { int k = issued.get(); if (k >= LIMIT) return false; if (issued.compareAndSet(k, k + 1)) return true; } }
        public void reset() { issued.set(0); }
    }
    static class IncrementThenGiveBack implements Gate {
        final AtomicInteger issued = new AtomicInteger(); final AtomicInteger peak = new AtomicInteger();
        public boolean enter() { int k = issued.incrementAndGet(); peak.accumulateAndGet(k, Math::max); if (k <= LIMIT) return true; issued.decrementAndGet(); return false; }
        public void reset() { issued.set(0); }
    }
    static void gate(String name, Gate g) throws Exception {
        AtomicInteger admitted = new AtomicInteger(); int[] hist = new int[THREADS + 1];
        CyclicBarrier bar = new CyclicBarrier(THREADS, () -> { hist[admitted.getAndSet(0)]++; g.reset(); });
        Thread[] ts = new Thread[THREADS]; long t0 = System.nanoTime();
        for (int i = 0; i < THREADS; i++) { ts[i] = new Thread(() -> { try { bar.await(); for (int r = 0; r < ROUNDS; r++) { if (g.enter()) admitted.incrementAndGet(); bar.await(); } } catch (Exception e) { throw new RuntimeException(e); } }); ts[i].start(); }
        for (Thread t : ts) t.join();
        long ms = (System.nanoTime() - t0) / 1_000_000; hist[0]--;                // the first trip only started the threads
        int over = 0, max = 0, under = 0; for (int k = 0; k <= THREADS; k++) { if (k > LIMIT) over += hist[k]; if (hist[k] > 0) max = k; if (k < LIMIT) under += hist[k]; }
        System.out.printf("  %-26s rounds with more than %d trials: %,6d of %,d (max %d in one round), fewer than %d: %,d, %,5d ms%n", name, LIMIT, over, ROUNDS, max, LIMIT, under, ms);
        if (g instanceof IncrementThenGiveBack ig) System.out.printf("  %-26s (its counter went as high as %d for a moment, though it never admitted more than %d)%n", "", ig.peak.get(), LIMIT);
    }
    static volatile int round = -1; static final AtomicInteger arrived = new AtomicInteger(), admittedS = new AtomicInteger(); static final int SPIN_THREADS = 6, SPIN_ROUNDS = 2_000;   // fewer threads than the 8 cores, or spinning starves
    static void spinGate(String name, Gate g) throws Exception {                 // threads spin on one volatile round number, so they really start together
        int[] hist = new int[SPIN_THREADS + 1]; round = -1; arrived.set(0); admittedS.set(0); Thread[] ts = new Thread[SPIN_THREADS]; long t0 = System.nanoTime();
        for (int i = 0; i < SPIN_THREADS; i++) { ts[i] = new Thread(() -> { for (int r = 0; r < SPIN_ROUNDS; r++) { while (round < r) Thread.onSpinWait(); if (g.enter()) admittedS.incrementAndGet(); arrived.incrementAndGet(); } }); ts[i].start(); }
        for (int r = 0; r < SPIN_ROUNDS; r++) { round = r; while (arrived.get() < SPIN_THREADS) Thread.onSpinWait(); hist[admittedS.getAndSet(0)]++; arrived.set(0); g.reset(); }
        for (Thread t : ts) t.join(); long ms = (System.nanoTime() - t0) / 1_000_000;
        int over = 0, max = 0; for (int k = 0; k <= SPIN_THREADS; k++) { if (k > LIMIT) over += hist[k]; if (hist[k] > 0) max = k; }
        System.out.printf("  %-26s rounds with more than %d trials: %,6d of %,d (max %d in one round), %,5d ms%n", name, LIMIT, over, SPIN_ROUNDS, max, ms);
    }
    static class Counts { int n, fail; synchronized void addSync(boolean f) { n++; if (f) fail++; } void addPlain(boolean f) { n++; if (f) fail++; } }
    static void counters(String name, boolean sync) throws Exception {
        Counts c = new Counts(); int per = 250_000, th = 8; Thread[] ts = new Thread[th]; long t0 = System.nanoTime();
        for (int i = 0; i < th; i++) { ts[i] = new Thread(() -> { for (int k = 0; k < per; k++) { boolean f = (k & 1) == 0; if (sync) c.addSync(f); else c.addPlain(f); } }); ts[i].start(); }
        for (Thread t : ts) t.join(); long ms = (System.nanoTime() - t0) / 1_000_000; long total = (long) per * th;
        System.out.printf("  %-26s calls counted %,9d of %,d (%.1f%% lost), failures %,9d of %,d, failure rate %.2f%% (true 50.00%%), %,4d ms%n", name, c.n, total, 100.0 * (total - c.n) / total, c.fail, total / 2, 100.0 * c.fail / c.n, ms);
    }
    public static void main(String[] a) throws Exception {
        System.out.println("half-open gate, limit " + LIMIT + ": " + THREADS + " threads arrive together, " + String.format("%,d", ROUNDS) + " rounds:");
        gate("check then act (volatile)", new CheckThenAct()); gate("synchronized", new Locked()); gate("AtomicInteger CAS loop", new CasLoop()); gate("increment, then give back", new IncrementThenGiveBack());
        System.out.println("the same with " + SPIN_THREADS + " threads that spin on a shared round number instead of sleeping in a barrier, " + String.format("%,d", SPIN_ROUNDS) + " rounds:");
        spinGate("check then act (volatile)", new CheckThenAct()); spinGate("synchronized", new Locked()); spinGate("AtomicInteger CAS loop", new CasLoop()); spinGate("increment, then give back", new IncrementThenGiveBack());
        System.out.println("counting results: 8 threads x 250,000 results, every second one a failure:");
        counters("plain int fields", false); counters("synchronized", true);
    }
}
```

Real output (JDK 21):

```text
half-open gate, limit 3: 16 threads arrive together, 10,000 rounds:
  check then act (volatile)  rounds with more than 3 trials:      0 of 10,000 (max 3 in one round), fewer than 3: 0,   721 ms
  synchronized               rounds with more than 3 trials:      0 of 10,000 (max 3 in one round), fewer than 3: 0,   868 ms
  AtomicInteger CAS loop     rounds with more than 3 trials:      0 of 10,000 (max 3 in one round), fewer than 3: 0,   736 ms
  increment, then give back  rounds with more than 3 trials:      0 of 10,000 (max 3 in one round), fewer than 3: 0,   720 ms
                             (its counter went as high as 13 for a moment, though it never admitted more than 3)
the same with 6 threads that spin on a shared round number instead of sleeping in a barrier, 2,000 rounds:
  check then act (volatile)  rounds with more than 3 trials:  1,983 of 2,000 (max 6 in one round),     6 ms
  synchronized               rounds with more than 3 trials:      0 of 2,000 (max 3 in one round),    34 ms
  AtomicInteger CAS loop     rounds with more than 3 trials:      0 of 2,000 (max 3 in one round),    22 ms
  increment, then give back  rounds with more than 3 trials:      0 of 2,000 (max 3 in one round),     9 ms
counting results: 8 threads x 250,000 results, every second one a failure:
  plain int fields           calls counted   416,046 of 2,000,000 (79.2% lost), failures   214,815 of 1,000,000, failure rate 51.63% (true 50.00%),  125 ms
  synchronized               calls counted 2,000,000 of 2,000,000 (0.0% lost), failures 1,000,000 of 1,000,000, failure rate 50.00% (true 50.00%),  562 ms
```

Results over 7 runs (6 before the build plus the one pasted above):

| Design | 16 threads, barrier, 10,000 rounds: rounds over 3 | 6 threads spinning, 2,000 rounds: rounds over 3 (max in a round) | Time (spin) |
|---|---|---|---|
| check then act on a `volatile int` | 0–3 (max 4 in a round) | 1,983–1,999 (max 6) | 4–11 ms |
| `synchronized` | 0 in all 7 | 0 in all 7 | 12–34 ms |
| `AtomicInteger` CAS loop | 0 in all 7 | 0 in all 7 | 14–39 ms |
| increment, then give back | 0 in all 7 (counter peaked at 11–16) | 0 in all 7 | 9–24 ms |

The barrier rounds took 657–868 ms per design over 10,000 rounds, mostly waking threads.

| Counting 2,000,000 results (half failures), 8 threads | Counted | Failure rate seen | Time |
|---|---|---|---|
| plain `int` fields, no lock | 78.6–87.2% lost | 49.66%–53.81% (31.71% and 42.64% in two development runs) | 80–147 ms |
| `synchronized` | all, in all 7 | 50.00% | 562–760 ms |

- **Why check-then-act breaks.** `if (issued < 3) { ...; issued = k + 1; }`: six threads can all read 2 (or 0) before any of them writes. `volatile` makes each read and write visible, but it doesn't make the pair one step. With threads that really start together, almost every round admitted too many, up to all 6.
- **Why the barrier hid it.** A `CyclicBarrier` wakes the waiting threads one after another, so each thread usually finished its 3-line check before the next one woke. A test like that passes for years, then a burst of real traffic after an outage (exactly when half-open happens) lets 6 or 16 calls hit a dependency that can barely stand up.
- **The fixes.** One lock around check and take (`synchronized`), or a compare-and-set loop that only takes if the count is still what it read. "Increment, then give back" is also exact for admission, but its counter briefly reads up to 11–16, so anything that reads the counter for metrics or decisions must not trust it.
- **Counters.** `n++` is read, add, write; two threads that read the same value both write value + 1. Here 78.6–87.2% of the results were lost. The failure rate computed from what was left stayed at 49.66–53.81% in these 7 runs, close to the true 50% because both counters lost about the same share; two runs during development, with the same counting code, showed 42.64% and 31.71%. With most of the counts gone and the rate off by up to 18 points, a breaker opens late, or by accident.
- **The main `Breaker` is not thread-safe by itself.** Make `acquire` and `finish` `synchronized` (each is a few field updates, so the lock is held very briefly), or keep the state in one `AtomicReference` to an immutable snapshot and update it with CAS. Resilience4j uses lock-free state transitions, as I know it.

## 11. Extensibility: likely follow-ups
> **In one line:** where the next requirement plugs in.
>
> **Picture:** spare switches in the fuse box.

- **Time-based window:** count calls in the last 60 s instead of the last N: buckets per second in a ring of 60, each with (calls, failed, slow); drop buckets older than 60 s on every call. (Practice C1.)
- **Retries with backoff:** a separate layer **outside** the breaker: retry only on a refused call or a failure that is safe to retry, with exponential backoff and jitter, and never retry a call the breaker refused within its wait (it will be refused again). (Practice C3.)
- **Fallbacks:** when refused, return a cached value or a default ("payment pending, we'll email you"); the breaker returns a reason so the caller can choose.
- **Per-endpoint breakers:** one breaker per dependency and endpoint (`payments/charge` vs `payments/refund`), in a map; one bad endpoint shouldn't block the others.
- **Manual controls:** `forceOpen()` for maintenance, `disable()`, `reset()`; each changes the generation so late results are ignored.
- **Events and metrics:** emit a state-change event with the rates that caused it; dashboards and alerts read those.
- **Many servers:** each server usually keeps its own breaker; sharing state through Redis adds a dependency to the thing that protects you from dependencies. Say why you'd share it before doing it.

## 12. Common mistakes
> **In one line:** the bugs that show up in real breakers.
>
> **Picture:** a fuse box that trips when the kettle boils, or never trips at all.

1. **No minimum number of calls:** one failure at 3 am opens the breaker.
2. **`>` vs `≥` at the threshold**, left unspecified, so two services disagree on exactly 50%.
3. **Ignoring slow calls:** the dependency "works" in 10 s and your thread pool is full.
4. **Counting 4xx client errors as failures:** customer typos trip the breaker.
5. **Unlimited calls in half-open:** the recovering service gets the full load at once and falls over again.
6. **Deciding half-open on the first answer:** one lucky call closes the breaker.
7. **Counting late results from before the state change** (no generation): a slow call from the outage fails the recovery test.
8. **A timer thread per breaker** instead of a lazy time check: thousands of threads, and tests that need real sleeping.
9. **Check-then-act on the trial counter** under threads (§10).
10. **Plain counters shared by threads:** most results lost (§10).
11. **Retries inside the breaker, or retrying refused calls at once:** it multiplies the load on a dependency that is down.
12. **One breaker for all endpoints:** one bad endpoint blocks the healthy ones.

## 13. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the electrician's checklist before switching the power back on.

- [ ] Window: last N counted calls; the oldest drops out; ignored calls don't enter it.
- [ ] No decision before `minCalls`; thresholds use `≥`, compared with whole numbers.
- [ ] Slow = strictly longer than the limit; a call can be failed and slow.
- [ ] OPEN → HALF_OPEN exactly at `openedAt + waitMs`, checked on every call.
- [ ] Half-open: exactly `trials` permits; decide after all of them; an ignored trial gives its slot back.
- [ ] Every state change bumps the generation; results from older permits are ignored.
- [ ] Opening (or closing) starts an empty window.
- [ ] Time can't go backwards; unknown and double-finished permits refused; bad config refused.
- [ ] Under threads: check and take in one step; counters under the same lock or atomic.
- [ ] Retries live outside; refused calls aren't retried within the wait.

## 14. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **What problem does a circuit breaker solve?** It stops sending calls to a dependency that is failing, so your threads don't pile up waiting for timeouts and the dependency gets room to recover.
2. **What are the three states?** CLOSED (normal, counting), OPEN (refuse at once), HALF_OPEN (let a few trial calls through to test).
3. **How do you decide to open?** Over a sliding window, once there are enough calls, the failure rate or slow-call rate is at or above a threshold.
4. **Count-based or time-based window?** Count-based (last 100 calls) is simple and works for steady traffic; time-based (last 60 s) behaves better when traffic varies a lot. Both are common.
5. **Why a minimum number of calls?** So a single failure at low traffic doesn't open it.
6. **What counts as a failure?** Timeouts, connection errors, 5xx. Not 4xx client errors, not business errors like a declined card.
7. **Why count slow calls?** A slow dependency ties up threads as badly as a dead one.
8. **How does it recover?** After the wait, half-open lets a fixed number of trial calls through; if enough succeed it closes, otherwise it opens again for another wait.
9. **What about a call that finishes after the state changed?** Ignore it: each permit carries the generation it was issued in.
10. **How do you make it thread-safe?** Check and take in one step (a lock or CAS); counters updated under the same lock or atomically. A `volatile` check-then-act isn't enough (§10).
11. **Circuit breaker vs retry vs rate limiter?** Retry repeats one call; a rate limiter caps your outgoing rate; a breaker stops calling when the other side is unhealthy. They are layered: retry outside the breaker, the rate limiter where you need it.
12. **How did you test it?** A hand case for each rule, a separately written list model compared on 2,000 random runs with random configs and out-of-order results, 8 mutants (plus one that turned out to be equivalent), and a real-thread race.

## 15. Scenario-based questions
> **In one line:** real complaints and what you'd do.
>
> **Picture:** the on-call channel during an outage.

1. **"The breaker opened at 3 am with one failed call."** No minimum number of calls, or a minimum larger than the traffic; set a minimum and consider a time-based window.
2. **"Customers typing wrong card numbers took payments offline."** Declines counted as failures; make them ignored outcomes.
3. **"Payments recovered at 10:05 but we kept refusing until 10:20."** The wait is too long, or half-open trials keep failing because a late result from the outage was counted (no generation check).
4. **"When the provider came back, it fell over again within a second."** Half-open let everyone through (unlimited trials, or a racy trial counter, §10).
5. **"The dashboard says 40% failures, the provider says 80%."** Counters updated without a lock lost results (§10), or ignored outcomes were counted as successes.
6. **"Our threads were all stuck even though the breaker was CLOSED."** The dependency was slow, not failing; add slow-call counting and a client timeout, so a slow dependency trips the breaker instead of filling the thread pool.
7. **"Refund calls are blocked because charge calls are failing."** One breaker for the whole dependency; use one per endpoint.

## 16. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the sticky note on the fuse box.

- CLOSED → OPEN when, after `minCalls`, fail% or slow% ≥ threshold (whole-number compare).
- Slow = longer than the limit. Ignored outcomes don't count.
- OPEN → HALF_OPEN exactly when the wait ends, checked lazily.
- HALF_OPEN: N trials, decide when all are back; ignored trial frees its slot.
- Generation on every change; stale results ignored. Fresh window after a change.
- Threads: check and take in one step; counters under the same lock.
