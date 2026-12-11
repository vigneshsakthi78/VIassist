# Day 38: Design a Traffic Signal Controller (one crossroads with two roads, green for at least 10 s and at most 40 s while the other road waits, staying green while nobody waits elsewhere, ending green early when the green road has emptied, yellow 3 s and all-red 2 s on every change, a pedestrian button with 7 s WALK and 10 s flashing DON'T WALK, emergency-vehicle preemption that never skips yellow or all-red, a safety checker that reads only the lights, a replaying model on 2,000 random runs, sensor threads losing millions of car counts with a plain `int`, and 8 mutants)

**Goal:** design the core of an actuated traffic signal the way LLD rounds ask for it ("design a traffic light system", "design a traffic signal controller for an intersection"): a **state machine** of green, yellow and all-red phases that reacts to **car sensors**, a **pedestrian button** and an **emergency vehicle**, while **never** showing two conflicting roads open. Proved with 12 tests (including 2,000 random runs against a model that replays the whole log, and a safety checker on every second) and 8 mutants.

**Run:** `java SignalLld.java` on JDK 21 (a second or two, mostly the mutant runs; the time varies by machine). **Practice set:** [Day 38 practice problems](day-38-practice-problems.md). Related: [Day 7 elevator](day-07-elevator-system.md) (a controller reacting to requests), [Day 12 vending machine](day-12-vending-machine.md) (the State pattern), [Day 26 job scheduler](day-26-job-scheduler.md) (time-driven rules), [Day 37 parcel locker](day-37-parcel-locker-system.md) (time moved by hand) and [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). Time moves only when the code calls `tick()`, so every run is the same. The `SensorRace` program in §10 was run too; its counts **change every run**. The timings (10/40 s green, 3 s yellow, 2 s all-red, 7 + 10 s for pedestrians) are typical-looking choices for an interview. **Real signals are timed by traffic engineers from road speed, width and local rules**, as I know it; say yours are assumptions.

**Two things learned while building it:**
- **The safety checker alone is not enough.** I ran the 2,000 random runs with only the checker that reads the lights (never two roads open, yellow exactly 3 s, all-red exactly 2 s, no green straight to red). It caught `NoYellow` 1,995 times, `NoAllRed` 1,994 times and `PreemptSkipsYellow` 883 times, and **0 times** each of the other 5 mutants (too-short greens, starving a road, cutting the pedestrian's time, not holding for the ambulance). Those are timing and fairness rules, so a light sequence can look perfectly safe while breaking them. With the replaying model added, the random test caught every mutant: from 279 runs of 2,000 (`NoMaxGreen`) up to 1,995.
- **My first tests were wrong, not the design:** three failed on the real controller. Two compared against `"NS:G (G 0s)"` while the status line reads `"NS:G EW:R (G 0s)"`. The third started the safety checker in the middle of a trace, where it assumed north-south was green. Fixing the tests, not the code, was right here, because the 2,000 random runs against the model had already passed.

---

## 1. Words you need today
> **In one line:** the vocabulary of a signalised crossroads.
>
> **Picture:** a crossroads with a pole on each corner, loops cut into the road before the stop line, and a push button for walkers.

| Word | Meaning |
|---|---|
| Approach / road | here two: north-south (NS) and east-west (EW); they conflict, so only one may be open |
| Phase | what the lights show now: green for one road, yellow for one road, or all-red |
| Minimum green | the shortest green, so drivers who just started moving aren't caught (10 s here) |
| Maximum green | the longest green while the other road waits (40 s here), so nobody starves |
| Gap-out | ending a green early because no more cars are waiting on it (after the minimum) |
| Max-out | ending a green because it reached the maximum while the other road waits |
| Rest in green | staying green when nobody waits on the other road |
| Yellow (amber) | "stop if you safely can": 3 s here |
| All-red (clearance) | both roads red for a moment so the last cars clear the box: 2 s here |
| Detector | a sensor (loop in the road, camera) that reports a car waiting |
| Pedestrian call | the button: the next green of that road starts with WALK (7 s) then flashing DON'T WALK (10 s) |
| Preemption | an emergency vehicle takes priority: the current green ends safely and its road goes green and stays green |
| Conflict | two movements that would cross, here NS and EW |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the timing sheet taped inside the controller cabinet.

**Functional:**
- Cycle between NS and EW: green → yellow (3 s) → all-red (2 s) → the other road's green.
- Green lasts at least 10 s; ends when the green road is empty and someone waits on the other road (gap-out), or at 40 s if the other road waits (max-out); otherwise stays green.
- Cars report themselves; one car crosses per green second (a simplification).
- Pedestrian buttons: served in the next green of that road with 7 s WALK and 10 s flashing; that green lasts at least 17 s.
- Emergency preemption: the other road's green ends at once (through yellow and all-red); the emergency road stays green until cleared.
- A status card per second.

**Non-functional:** **never** two roads open at once and never a skipped yellow or all-red, whatever the inputs; sensor events from many threads must not be lost; every rule testable without waiting for real time.

**Out of scope (say so):** turn arrows and more than two phases (an extension), coordination with neighbouring signals ("green waves"), the hardware conflict monitor, timing calculations from road speed, and a central traffic-management system.

## 3. Entities and responsibilities
> **In one line:** one controller that owns the phase, the timer, the queues, the button calls and the emergency, with each rule as an overridable hook.
>
> **Picture:** the controller cabinet on the corner.

| Class / method | Responsibility |
|---|---|
| `Controller` | the state (phase, road, seconds in phase, clock), the inputs (`carArrives`, `pressButton`, `emergency`, `clearEmergency`), `tick()`, `status()` |
| `tick()` | one second: discharge one car on green, then decide whether to change phase |
| `startGreen(road)` | enters green and takes that road's button call, if any, for WALK |
| rule hooks (`minGreen`, `maxOut`, `yellow`, `allRed`, `restInGreen`, `pedExtends`, `preemptViaYellow`, `holdForEmergency`) | one rule each, so a variant (or a mutant) changes exactly one |
| `Model` | a separate implementation with a six-stage table that replays the whole log |
| `safety(trace)` | reads only the lights, second by second, and reports the first unsafe moment |

## 4. Class diagram and the state machine
> **In one line:** one class, eight hooks, and a six-state cycle with a shortcut for emergencies.
>
> **Picture:** the controller's wiring diagram, and the cycle chart on the cabinet door.

```text
Controller
 │ phase: G|Y|R   dir: 0 NS / 1 EW   timer   now   queue[2]   ped[2]   walkThisGreen   emergency (-1 or road)   crossed
 │ carArrives(d) · pressButton(d) · emergency(d) · clearEmergency() · tick() · run(seconds) · status()
 │ hooks: minGreen · maxOut · yellow · allRed · restInGreen · pedExtends · preemptViaYellow · holdForEmergency
 ├── Model (replays the log with stages 0..5)
 └── 8 mutant subclasses, one hook each
```

```text
           gap-out (≥ min, empty, other waits) / max-out (≥ 40, other waits) / emergency on EW
  NS GREEN ───────────────────────────────────────────────────────────────► NS YELLOW ─3 s─► ALL-RED ─2 s─┐
     ▲   (stays here while nobody waits on EW, or while the emergency is on NS)                             │
     │                                                                                                      ▼
  ALL-RED ◄─2 s─ EW YELLOW ◄──────────────────────────────────────────────────────────────────────── EW GREEN
  (after all-red, an active emergency picks the next green road; otherwise the other road)
```

## 5. APIs
> **In one line:** four inputs, a clock and a status card.
>
> **Picture:** the loop detectors, the push buttons, the ambulance's transmitter, and the engineer's laptop.

```text
void   carArrives(int road)        // a detector reports a car (0 = NS, 1 = EW)
void   pressButton(int road)       // a pedestrian wants to cross alongside that road
void   emergency(int road)         // an emergency vehicle approaches on that road
void   clearEmergency()
void   tick()                      // one second; production code would be driven by a timer or a Clock
String status()                    // "t=37 NS:G EW:R (G 7s) walk=NS:FLASH queue=0,0 button=-,-"
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines on the timing sheet.

1. **Minimum green 10 s** (mutant `NoMinGreen` ends a green after 1 s when the road is empty, which is unsafe for cars that just started moving and wasteful because every change costs 5 s of yellow and all-red).
2. **Maximum green 40 s while the other road waits** (mutant `NoMaxGreen` lets a busy road keep the green forever and starves the other).
3. **Yellow 3 s** (mutant `NoYellow` goes straight from green to red).
4. **All-red 2 s** (mutant `NoAllRed` opens the other road while the last car may still be in the box).
5. **Rest in green** (mutant `AlwaysCycle` keeps switching to an empty road, making the busy road wait 5 s of clearance plus a 10 s green for nobody).
6. **A pedestrian's green lasts WALK + flashing = 17 s** (mutant `WalkCutShort` can end the green while someone is still crossing).
7. **Preemption goes through yellow and all-red** (mutant `PreemptSkipsYellow` turns the cross road red instantly, which causes the crash the ambulance would then have to attend).
8. **The emergency road holds the green** (mutant `NoEmergencyHold` lets max-out switch away while the ambulance is still coming).

Two more choices worth saying aloud: **rules run inside `tick()`**, one second at a time, with no background threads to race with (a real controller is driven by a hardware clock); and **every input is `synchronized`** with the tick, so a sensor report can never be lost or seen half-applied (§10 shows what happens without that).

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working controller.

```java
import java.util.*; import java.util.concurrent.*;

// A traffic signal controller for one crossroads (north-south and east-west): green at least 10 s and at most 40 s when the other road waits,
// it stays green while nobody waits on the other road, yellow 3 s and all-red 2 s on every change, a pedestrian button that gives a 7 s WALK and
// 10 s of flashing DON'T WALK, and emergency-vehicle preemption that never skips yellow or all-red. Time moves one second per tick(), so every
// run is the same. Checked against a model that replays the whole log.
public class SignalLld {
    static final int MIN_GREEN = 10, MAX_GREEN = 40, YELLOW = 3, ALL_RED = 2, WALK = 7, FLASH = 10;
    static final String[] DIR = {"NS", "EW"};

    static class Controller {
        char phase = 'G'; int dir = 0, timer = 0; long now = 0;                 // phase G/Y/R; dir = road served by G or Y (for R: the road that just ended)
        final int[] queue = new int[2]; final boolean[] ped = new boolean[2]; boolean walkThisGreen; int emergency = -1, crossed = 0;
        // ----- rules as hooks: each mutant overrides exactly one -----
        int minGreen() { return MIN_GREEN; }          boolean maxOut() { return true; }        int yellow() { return YELLOW; }          int allRed() { return ALL_RED; }
        boolean restInGreen() { return true; }        boolean pedExtends() { return true; }    boolean preemptViaYellow() { return true; } boolean holdForEmergency() { return true; }

        synchronized void carArrives(int d) { queue[d]++; }
        synchronized void pressButton(int d) { ped[d] = true; }
        synchronized void emergency(int d) { emergency = d; }
        synchronized void clearEmergency() { emergency = -1; }
        synchronized void tick() {
            now++; timer++;
            if (phase == 'G' && queue[dir] > 0) { queue[dir]--; crossed++; }      // one car crosses per green second
            int other = 1 - dir;
            switch (phase) {
                case 'G' -> {
                    if (emergency >= 0 && emergency != dir) { if (preemptViaYellow()) toPhase('Y', dir); else toPhase('R', dir); return; }   // cut the green short, safely
                    if (emergency == dir && holdForEmergency()) return;          // keep the emergency vehicle's road green
                    int need = walkThisGreen && pedExtends() ? Math.max(minGreen(), WALK + FLASH) : minGreen();
                    boolean crossWaits = queue[other] > 0 || ped[other];
                    if (!crossWaits && restInGreen()) return;                    // nobody waits on the other road: stay green
                    boolean gapOut = timer >= need && queue[dir] == 0, maxedOut = maxOut() && timer >= MAX_GREEN && crossWaits;
                    if (gapOut || maxedOut) { if (yellow() > 0) toPhase('Y', dir); else toPhase('R', dir); }
                }
                case 'Y' -> { if (timer >= yellow()) { if (allRed() > 0) toPhase('R', dir); else startGreen(next()); } }
                case 'R' -> { if (timer >= allRed()) startGreen(next()); }
            }
        }
        int next() { return emergency >= 0 ? emergency : 1 - dir; }
        void toPhase(char p, int d) { phase = p; dir = d; timer = 0; }
        void startGreen(int d) { toPhase('G', d); walkThisGreen = ped[d]; ped[d] = false; }
        synchronized void run(int seconds) { for (int i = 0; i < seconds; i++) tick(); }
        String light(int d) { return phase == 'R' || d != dir ? "R" : String.valueOf(phase); }
        String walk() {
            if (phase != 'G' || !walkThisGreen) return "-";
            return DIR[dir] + (timer < WALK ? ":WALK" : timer < WALK + FLASH ? ":FLASH" : ":DONT");
        }
        synchronized String status() {
            return "t=" + now + " NS:" + light(0) + " EW:" + light(1) + " (" + phase + " " + timer + "s) walk=" + walk() + " queue=" + queue[0] + "," + queue[1]
                    + " button=" + (ped[0] ? "NS" : "-") + "," + (ped[1] ? "EW" : "-") + (emergency >= 0 ? " EMERGENCY " + DIR[emergency] : "");
        }
    }

    // ---------- the slow model: replays the whole log second by second with a six-stage cycle table ----------
    static final class Model {
        final List<String[]> log = new ArrayList<>();
        String apply(String... ev) { String r = replay(ev); if (!ev[0].equals("S")) log.add(ev); return r; }
        String replay(String[] extra) {
            // stages: 0 NS green, 1 NS yellow, 2 all-red after NS, 3 EW green, 4 EW yellow, 5 all-red after EW
            int stage = 0, inStage = 0, em = -1; long t = 0; int[] q = new int[2]; boolean[] btn = new boolean[2]; boolean walking = false; String res = "";
            List<String[]> all = new ArrayList<>(log); all.add(extra);
            for (String[] e : all) {
                switch (e[0]) {
                    case "C" -> q[Integer.parseInt(e[1])]++;
                    case "B" -> btn[Integer.parseInt(e[1])] = true;
                    case "E" -> em = Integer.parseInt(e[1]);
                    case "X" -> em = -1;
                    case "T" -> {
                        for (int s = Integer.parseInt(e[1]); s > 0; s--) {
                            t++; inStage++; int road = stage / 3, kind = stage % 3;   // kind 0 green, 1 yellow, 2 all-red
                            if (kind == 0 && q[road] > 0) q[road]--;
                            int nextStage = stage;
                            if (kind == 0) {
                                int min = walking ? 17 : 10; boolean waits = q[1 - road] > 0 || btn[1 - road];
                                if (em == 1 - road) nextStage = stage + 1;
                                else if (em == road) nextStage = stage;
                                else if (waits && ((inStage >= min && q[road] == 0) || inStage >= 40)) nextStage = stage + 1;
                            } else if (kind == 1 && inStage >= 3) nextStage = stage + 1;
                            else if (kind == 2 && inStage >= 2) { int to = em >= 0 ? em : 1 - road; nextStage = to * 3; walking = btn[to]; btn[to] = false; }
                            if (nextStage != stage) { stage = nextStage % 6; inStage = 0; }
                        }
                    }
                    case "S" -> {
                        int road = stage / 3, kind = stage % 3; char ph = "GYR".charAt(kind);
                        String ns = kind == 2 || road != 0 ? "R" : String.valueOf(ph), ew = kind == 2 || road != 1 ? "R" : String.valueOf(ph);
                        String w = kind != 0 || !walking ? "-" : DIR[road] + (inStage < 7 ? ":WALK" : inStage < 17 ? ":FLASH" : ":DONT");
                        res = "t=" + t + " NS:" + ns + " EW:" + ew + " (" + ph + " " + inStage + "s) walk=" + w + " queue=" + q[0] + "," + q[1]
                                + " button=" + (btn[0] ? "NS" : "-") + "," + (btn[1] ? "EW" : "-") + (em >= 0 ? " EMERGENCY " + DIR[em] : "");
                    }
                }
            }
            return res;
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class NoMinGreen extends Controller { int minGreen() { return 1; } }
    static class NoMaxGreen extends Controller { boolean maxOut() { return false; } }
    static class NoYellow extends Controller { int yellow() { return 0; } }
    static class NoAllRed extends Controller { int allRed() { return 0; } }
    static class AlwaysCycle extends Controller { boolean restInGreen() { return false; } }
    static class WalkCutShort extends Controller { boolean pedExtends() { return false; } }
    static class PreemptSkipsYellow extends Controller { boolean preemptViaYellow() { return false; } }
    static class NoEmergencyHold extends Controller { boolean holdForEmergency() { return false; } }

    interface Factory { Controller make(); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }

    // the safety rules every second must obey, whatever the inputs: checked on the real lights, not on internal fields
    static String safety(List<String> trace) {
        String prevNs = "G", prevEw = "R"; int yellowRun = 0, redRun = 0;
        for (String s : trace) {
            String ns = s.substring(s.indexOf("NS:") + 3, s.indexOf("NS:") + 4), ew = s.substring(s.indexOf("EW:") + 3, s.indexOf("EW:") + 4);
            if (!ns.equals("R") && !ew.equals("R")) return "both roads open";
            if ((prevNs.equals("G") && ns.equals("R")) || (prevEw.equals("G") && ew.equals("R"))) return "green straight to red";
            boolean y = ns.equals("Y") || ew.equals("Y"), allRed = ns.equals("R") && ew.equals("R");
            if (y) yellowRun++; else { if (yellowRun > 0 && yellowRun != YELLOW) return "yellow lasted " + yellowRun + " s"; yellowRun = 0; }
            if (allRed) redRun++; else { if (redRun > 0 && redRun != ALL_RED) return "all-red lasted " + redRun + " s"; redRun = 0; }
            if ((prevNs.equals("Y") && ns.equals("R") || prevEw.equals("Y") && ew.equals("R")) && !allRed) return "no all-red";
            if ((ns.equals("G") && !prevEw.equals("R")) || (ew.equals("G") && !prevNs.equals("R"))) return "green while the other road was still open";
            prevNs = ns; prevEw = ew;
        }
        return "ok";
    }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); Controller c = f.make(); Model m = new Model(); List<String> trace = new ArrayList<>();
        int rateNs = r.nextInt(4), rateEw = r.nextInt(4);                        // 0 = no traffic, up to a car most seconds
        for (int i = 0; i < 150; i++) {
            int x = r.nextInt(20); String a, b;
            if (x < 8) { int d = r.nextInt(10) < 5 + rateNs - rateEw ? 0 : 1; if (r.nextInt(4) < (d == 0 ? rateNs : rateEw)) { c.carArrives(d); m.apply("C", "" + d); } a = b = ""; }
            else if (x < 9) { int d = r.nextInt(2); c.pressButton(d); m.apply("B", "" + d); a = b = ""; }
            else if (x < 10 && r.nextInt(4) == 0) { int d = r.nextInt(2); c.emergency(d); m.apply("E", "" + d); a = b = ""; }
            else if (x < 11) { c.clearEmergency(); m.apply("X"); a = b = ""; }
            else if (x < 18) { int s = new int[]{1, 1, 2, 3, 5, 9, 15}[r.nextInt(7)]; for (int k = 0; k < s; k++) { c.tick(); trace.add(c.status()); } m.apply("T", "" + s); a = b = ""; }
            else { a = c.status(); b = m.apply("S"); }
            if (!a.equals(b)) return false;
        }
        return c.status().equals(m.apply("S")) && safety(trace).equals("ok");
    }
    static List<String> trace(Controller c, int seconds) { List<String> t = new ArrayList<>(); for (int i = 0; i < seconds; i++) { c.tick(); t.add(c.status()); } return t; }
    static int firstSecond(List<String> t, String what) { for (int i = 0; i < t.size(); i++) if (t.get(i).contains(what)) return i + 1; return -1; }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int p0 = passed, f0 = failed;
        { Controller c = f.make(); c.run(100); check("with no traffic anywhere it rests: north-south stays green for 100 s", c.status().startsWith("t=100 NS:G EW:R (G 100s)")); }
        { Controller c = f.make(); c.carArrives(1); List<String> t = trace(c, 16);
          check("a car waiting east-west, none north-south: green ends after exactly 10 s, yellow 3 s, all-red 2 s, east-west green at second 15",
              firstSecond(t, "NS:Y") == 10 && firstSecond(t, "NS:R EW:R") == 13 && firstSecond(t, "EW:G") == 15); }
        { Controller c = f.make(); c.carArrives(1); for (int s = 0; s < 60; s++) { c.carArrives(0); c.carArrives(0); c.tick(); if (c.status().contains("NS:Y")) break; }
          check("2 cars a second on north-south cannot hold the green past 40 s while east-west waits", c.status().startsWith("t=40 NS:Y")); }
        { Controller c = f.make(); c.carArrives(1); for (int i = 0; i < 15; i++) c.carArrives(0); List<String> t = trace(c, 20);
          check("cars on the green road keep it green past the minimum until they've crossed (15 cars, 1 per second: yellow at 15, not 10)",
              firstSecond(t, "NS:Y") == 15 && t.get(1).contains("queue=13,1")); }
        { Controller c = f.make(); c.carArrives(1); List<String> t = trace(c, 15); c.carArrives(0); t.addAll(trace(c, 40));     // traced from t = 0, so no run is cut off at the start
          check("every change shows yellow for 3 s and all-red for 2 s, and never two open roads", safety(t).equals("ok") && firstSecond(t, "EW:Y") == 25 && t.get(28).contains("NS:R EW:R") && t.get(29).contains("NS:G")); }
        { Controller c = f.make(); c.carArrives(1); c.run(15); c.run(20); check("after serving east-west with nobody waiting north-south, east-west stays green", c.status().contains("EW:G (G 20s)")); }
        { Controller c = f.make(); c.carArrives(1); c.run(15); c.pressButton(0); c.run(15); String start = c.status(); c.carArrives(1); List<String> t = trace(c, 30);
          check("the button gives the next north-south green 7 s WALK then 10 s FLASH, and that green lasts 17 s, not 10",
              start.contains("NS:G EW:R (G 0s) walk=NS:WALK") && firstSecond(t, "walk=NS:FLASH") == 7 && firstSecond(t, "NS:Y") == 17); }
        { Controller c = f.make(); c.carArrives(1); c.carArrives(0); c.run(3); c.emergency(1); List<String> t = trace(c, 8);
          check("an ambulance on east-west during a 3 s old north-south green: yellow next second, 3 s yellow, 2 s all-red, then east-west green",
              t.get(0).contains("NS:Y") && t.get(3).contains("NS:R EW:R") && t.get(5).contains("EW:G") && safety(t).equals("ok")); }
        { Controller c = f.make(); c.carArrives(1); c.emergency(0); for (int s = 0; s < 80; s++) { c.carArrives(1); c.tick(); }
          check("an ambulance on the green road holds the green as long as it needs, past 40 s", c.status().contains("NS:G EW:R (G 80s)")); }
        { Controller c = f.make(); for (int i = 0; i < 5; i++) c.carArrives(0); c.carArrives(1); c.run(3); boolean a = c.status().contains("queue=2,1"); c.run(12);
          check("one car crosses per green second; the status card shows lights, timer, walk, queues and buttons",
              a && c.status().equals("t=15 NS:R EW:G (G 0s) walk=- queue=0,1 button=-,-")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random runs of 150 operations match the replaying model and keep every safety rule", ok); }
        { Controller c = f.make(); ExecutorService ex = Executors.newFixedThreadPool(9); CountDownLatch go = new CountDownLatch(1); List<Future<?>> fu = new ArrayList<>();
          for (int t = 0; t < 8; t++) { int d = t % 2; fu.add(ex.submit(() -> { go.await(); for (int i = 0; i < 10_000; i++) c.carArrives(d); return null; })); }
          fu.add(ex.submit(() -> { go.await(); for (int i = 0; i < 2_000; i++) c.tick(); return null; }));
          go.countDown(); boolean ok = true; for (Future<?> x : fu) try { x.get(); } catch (Exception e) { ok = false; } ex.shutdown();
          String s = c.status(); int q = Integer.parseInt(s.split("queue=")[1].split(",")[0]) + Integer.parseInt(s.split("queue=")[1].split(",")[1].split(" ")[0]);
          check("8 sensor threads adding 80,000 cars while the clock ticks 2,000 s: no car lost (queued + crossed = 80,000)", ok && q + c.crossed == 80_000); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        System.out.println("demo (seconds moved forward by hand):");
        Controller g = new Controller();
        Object[][] steps = {{"start", (Callable<String>) g::status},
            {"2 cars arrive east-west, 2 north-south", (Callable<String>) () -> { g.carArrives(1); g.carArrives(1); g.carArrives(0); g.carArrives(0); return g.status(); }},
            {"5 s later", (Callable<String>) () -> { g.run(5); return g.status(); }},
            {"5 s later: 10 s of green, NS empty, EW waits", (Callable<String>) () -> { g.run(5); return g.status(); }},
            {"3 s later: yellow over, all-red", (Callable<String>) () -> { g.run(3); return g.status(); }},
            {"2 s later: all-red over", (Callable<String>) () -> { g.run(2); return g.status(); }},
            {"button pressed north-south; 10 s later", (Callable<String>) () -> { g.pressButton(0); g.run(10); return g.status(); }},
            {"5 s later: NS green with WALK", (Callable<String>) () -> { g.run(5); return g.status(); }},
            {"7 s later: flashing DON'T WALK", (Callable<String>) () -> { g.run(7); return g.status(); }},
            {"11 s later: crossing time over", (Callable<String>) () -> { g.run(11); return g.status(); }},
            {"ambulance east-west; 1 s later", (Callable<String>) () -> { g.emergency(1); g.run(1); return g.status(); }},
            {"5 s later", (Callable<String>) () -> { g.run(5); return g.status(); }},
            {"cars keep coming north-south for 60 s", (Callable<String>) () -> { for (int i = 0; i < 60; i++) { g.carArrives(0); g.tick(); } return g.status(); }},
            {"ambulance gone; 1 s later", (Callable<String>) () -> { g.clearEmergency(); g.run(1); return g.status(); }}};
        for (Object[] s : steps) { try { System.out.printf("  %-46s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        System.out.println("tests on the real design:");
        boolean ok = suite(Controller::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("NoMinGreen", NoMinGreen::new); muts.put("NoMaxGreen", NoMaxGreen::new); muts.put("NoYellow", NoYellow::new); muts.put("NoAllRed", NoAllRed::new);
        muts.put("AlwaysCycle", AlwaysCycle::new); muts.put("WalkCutShort", WalkCutShort::new); muts.put("PreemptSkipsYellow", PreemptSkipsYellow::new); muts.put("NoEmergencyHold", NoEmergencyHold::new);
        int killed = 0;
        for (var m : muts.entrySet()) {
            int p = passed, fl = failed; boolean survived;
            try { survived = suite(m.getValue(), false); } catch (RuntimeException e2) { survived = false; }
            int fails = failed - fl; passed = p; failed = fl; if (!survived) killed++;
            System.out.println("  " + m.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing tests)"));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
    }
}
```

Real output (JDK 21):

```text
demo (seconds moved forward by hand):
  start                                          -> t=0 NS:G EW:R (G 0s) walk=- queue=0,0 button=-,-
  2 cars arrive east-west, 2 north-south         -> t=0 NS:G EW:R (G 0s) walk=- queue=2,2 button=-,-
  5 s later                                      -> t=5 NS:G EW:R (G 5s) walk=- queue=0,2 button=-,-
  5 s later: 10 s of green, NS empty, EW waits   -> t=10 NS:Y EW:R (Y 0s) walk=- queue=0,2 button=-,-
  3 s later: yellow over, all-red                -> t=13 NS:R EW:R (R 0s) walk=- queue=0,2 button=-,-
  2 s later: all-red over                        -> t=15 NS:R EW:G (G 0s) walk=- queue=0,2 button=-,-
  button pressed north-south; 10 s later         -> t=25 NS:R EW:Y (Y 0s) walk=- queue=0,0 button=NS,-
  5 s later: NS green with WALK                  -> t=30 NS:G EW:R (G 0s) walk=NS:WALK queue=0,0 button=-,-
  7 s later: flashing DON'T WALK                 -> t=37 NS:G EW:R (G 7s) walk=NS:FLASH queue=0,0 button=-,-
  11 s later: crossing time over                 -> t=48 NS:G EW:R (G 18s) walk=NS:DONT queue=0,0 button=-,-
  ambulance east-west; 1 s later                 -> t=49 NS:Y EW:R (Y 0s) walk=- queue=0,0 button=-,- EMERGENCY EW
  5 s later                                      -> t=54 NS:R EW:G (G 0s) walk=- queue=0,0 button=-,- EMERGENCY EW
  cars keep coming north-south for 60 s          -> t=114 NS:R EW:G (G 60s) walk=- queue=60,0 button=-,- EMERGENCY EW
  ambulance gone; 1 s later                      -> t=115 NS:R EW:Y (Y 0s) walk=- queue=60,0 button=-,-
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  NoMinGreen: killed (7 failing tests)
  NoMaxGreen: killed (2 failing tests)
  NoYellow: killed (9 failing tests)
  NoAllRed: killed (7 failing tests)
  AlwaysCycle: killed (3 failing tests)
  WalkCutShort: killed (2 failing tests)
  PreemptSkipsYellow: killed (2 failing tests)
  NoEmergencyHold: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** the inside of the cabinet.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `synchronized` methods | one thread at a time in the controller; reads after a write see it (happens-before) | a `ReentrantLock` around each method | uncontended: cheap |
| `switch` on a `char` with `->` arms | jumps to one arm, no fall-through | `if / else if` | O(1) |
| Hook methods overridden by subclasses | virtual calls; the JIT often inlines them | a `Rules` object passed in (Strategy) | about free once compiled |
| `List<String>` trace + `contains` | the safety checker and tests read the status text | parsing into fields | O(length) per check |
| `ExecutorService` + `CountDownLatch(1)` | starts 9 threads, holds them at a start line, releases together | raw `Thread`s and a `CyclicBarrier` | — |
| `AtomicInteger.incrementAndGet()` (§10) | a compare-and-set loop on one memory word | `synchronized` around `count++` | O(1); contended CAS retries |
| `LongAdder.increment()` (§10) | spreads counts over several cells per thread group and adds them on `sum()` | one counter per thread, summed | faster under heavy contention; `sum()` is O(cells) |

## 9. Dry run of the demo
> **In one line:** follow the crossroads through the demo.
>
> **Picture:** one minute at the junction, sped up.

| Step | What happens | Status after |
|---|---|---|
| start | NS green at t = 0, nobody anywhere | `NS:G (G 0s)` |
| 2 cars each way | queues 2 and 2 | `queue=2,2` |
| 5 s | NS discharges 1 car per second: empty by t = 2; EW waits, but the minimum is 10 s | `NS:G (G 5s) queue=0,2` |
| 5 s more | t = 10: minimum reached, NS empty, EW waiting → gap-out | `NS:Y (Y 0s)` |
| 3 s | yellow over at t = 13 | `NS:R EW:R (R 0s)` |
| 2 s | all-red over at t = 15 | `EW:G (G 0s)` |
| button NS, 10 s | EW empty by t = 17; at EW's 10 s (t = 25) NS waits (button) → gap-out | `EW:Y`, `button=NS,-` |
| 5 s | yellow and all-red, NS green at t = 30, takes the button call | `NS:G (G 0s) walk=NS:WALK` |
| 7 s | WALK over at 7 s | `walk=NS:FLASH` |
| 11 s | 18 s of green: walker time over; nobody waits on EW, so NS rests in green | `walk=NS:DONT` |
| ambulance EW, 1 s | NS green ends at once, through yellow | `NS:Y (Y 0s) EMERGENCY EW` |
| 5 s | 3 s yellow + 2 s all-red, then EW green at t = 54 | `EW:G (G 0s)` |
| 60 cars NS in 60 s | EW holds green for the ambulance, past 40 s | `EW:G (G 60s) queue=60,0` |
| ambulance gone, 1 s | EW empty, NS waiting, over the minimum → gap-out | `EW:Y` |

## 10. Concurrency: sensors must never lose a car
> **In one line:** `count++` is three steps (read, add, write), and two threads doing it at once lose updates.
>
> **Picture:** two people counting cars on the same tally sheet by reading the number, adding one in their head and writing it back: half the cars disappear.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// 8 loop-detector threads each report 1,000,000 cars into one counter at the same time. "count++" on a plain int is read, add, write:
// two threads can read the same value and one car is lost. AtomicInteger and LongAdder make the update one step. Counts change every run.
public class SensorRace {
    static final int THREADS = 8, EACH = 1_000_000;
    static int plain;
    static void run(Runnable inc) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(THREADS); CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < THREADS; t++) ex.submit(() -> { go.await(); for (int i = 0; i < EACH; i++) inc.run(); return null; });
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES);
    }
    public static void main(String[] a) throws Exception {
        long expected = (long) THREADS * EACH;
        for (int r = 1; r <= 5; r++) {
            plain = 0; run(() -> plain++);
            AtomicInteger at = new AtomicInteger(); run(at::incrementAndGet);
            LongAdder ad = new LongAdder(); run(ad::increment);
            System.out.printf("round %d: plain int lost %,9d of %,d cars; AtomicInteger lost %d; LongAdder lost %d%n", r, expected - plain, expected, expected - at.get(), expected - ad.sum());
        }
    }
}
```

Real output (JDK 21):

```text
round 1: plain int lost 5,756,470 of 8,000,000 cars; AtomicInteger lost 0; LongAdder lost 0
round 2: plain int lost 6,715,542 of 8,000,000 cars; AtomicInteger lost 0; LongAdder lost 0
round 3: plain int lost 6,754,284 of 8,000,000 cars; AtomicInteger lost 0; LongAdder lost 0
round 4: plain int lost 6,743,097 of 8,000,000 cars; AtomicInteger lost 0; LongAdder lost 0
round 5: plain int lost 6,679,113 of 8,000,000 cars; AtomicInteger lost 0; LongAdder lost 0
```

- **A plain `int` lost millions of 8,000,000 counts, a different number each run:** across the 22 rounds I ran while writing this (including the 5 pasted above), between 4,104,508 and 6,957,891 lost (51–87%). Losses this large are partly because, without synchronisation, the JIT is allowed to keep the counter in a register for many iterations and write it back later, as I know it; the Java memory model gives no guarantee at all here.
- **`AtomicInteger` and `LongAdder` lost nothing** in every round. `LongAdder` is built for many writers and rare reads (a statistics counter); `AtomicInteger` when you need the exact value at each step.
- **The main design uses `synchronized`** on every method; its test (8 sensor threads adding 80,000 cars while a ninth thread ticks 2,000 s) passed: queued + crossed = 80,000 exactly.
- **Real controllers (as I know them; not run):** detector inputs are sampled by the controller on its own clock, so the "threads" are hardware channels; the lesson still applies to any server software that counts events from many threads.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design bends for common follow-up questions.
>
> **Picture:** more heads added to the signal pole.

- **More phases (turn arrows, a four-way junction):** replace the two roads with a list of phases and a **conflict table** (which movements may be open together); the cycle becomes a ring of phases, each with its own min/max and detectors, and the safety checker tests the conflict table instead of "two roads".
- **Fixed-time plans by time of day:** a `TimingPlan` (min, max, yellow, all-red per phase) chosen by a schedule; the hooks become fields of the plan (Strategy).
- **Coordination (green waves):** a common cycle length and an offset per junction so platoons meet greens; needs a shared clock.
- **Detector faults:** a stuck "car waiting" sensor makes its road always call; a dead one starves it. Fall back to "recall" (serve the road every cycle) when a detector reports nothing for too long.
- **Hardware safety:** as I know it, real cabinets have a separate conflict monitor that forces all-way flashing red if it ever sees conflicting greens, independent of the controller software. Keep that idea: the safety checker here is a software version of it.
- **Logging and replay:** record every input and phase change with a timestamp; the replaying model is exactly how you'd debug an incident report.

## 12. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** wrong lights on the pole.

1. A fixed cycle that ignores sensors, or a sensor-only design without min and max greens.
2. Going from green straight to red, or from yellow straight to the other green (no all-red).
3. Letting one road keep the green forever while the other waits.
4. Ending a green during the pedestrian's crossing time.
5. Emergency preemption that skips yellow or all-red.
6. Not holding the green for the emergency vehicle.
7. Cycling to an empty road every time.
8. Unsynchronised counters and flags updated by sensor threads.
9. Background timers that race with inputs and can't be tested; prefer a tick you control.
10. Testing only the happy cycle; no invariant checker over random inputs.

## 13. Every-corner checklist
> **In one line:** corners to test before saying "done".
>
> **Picture:** the commissioning checklist for a new junction.

- No traffic at all (rest), traffic only on the green road, only on the red road.
- A car arriving exactly at the 10 s and the 40 s marks.
- A continuous stream on both roads (max-out every time).
- A button press during the road's own green (served next time) and during the other road's green.
- An emergency during green, yellow, all-red, and for the road that is already green.
- An emergency cleared and set again in the same cycle; two emergencies on different roads (the last one wins here; real systems need a priority rule).
- Many sensor threads at once.

## 14. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **What pattern fits?** State (phases), with the timing rules as a Strategy/plan; Observer for sensors and the display.
2. **Why minimum green?** Drivers who just started must not be caught by a yellow, and each change costs yellow + all-red time.
3. **Why maximum green?** So a busy road can't starve the other.
4. **What is gap-out?** Ending a green early when its road is empty and someone waits elsewhere.
5. **Why all-red?** To let the last vehicle clear the junction before the other road starts.
6. **How do pedestrians fit?** A call served at the next green of that road, with WALK and flashing DON'T WALK; the green can't end before both finish.
7. **How does preemption work safely?** End the conflicting green through yellow and all-red, then hold the emergency road green until cleared.
8. **How do you prove it never shows conflicting greens?** A checker on every second of random runs, reading only the lights; in hardware, a conflict monitor.
9. **Why is that checker not enough?** It can't see timing and fairness rules; here it missed 5 of 8 mutants, which a replaying model caught.
10. **How do you handle sensor events from many threads?** Synchronise the controller (or use atomic counters and a single-threaded tick that drains them).
11. **How do you test time-based behaviour?** Move time by hand with `tick()`; never `sleep`.
12. **How would you add turn arrows?** A list of phases with a conflict table; the same state machine with more states.

## 15. Scenario-based questions
> **In one line:** field reports and what to do.
>
> **Picture:** the traffic engineer's complaint log.

1. **"The side street waits forever at rush hour."** No max-out, or the main road's detector is stuck on: enforce the maximum; check the detector.
2. **"The light changed to red with no yellow when the fire engine came."** Preemption skipped the clearance: always go through yellow and all-red.
3. **"Cars from the main road were still in the junction when the side road went green."** All-red missing or too short for the junction's width: add or lengthen it.
4. **"The light keeps changing for an empty road at night."** No rest in green, or a faulty detector calling: rest in green; flag detectors that call constantly.
5. **"Pedestrians get the red hand halfway across."** The green ended before WALK + clearance: enforce the pedestrian minimum.
6. **"The car counts on the dashboard are far too low."** Unsynchronised counters across sensor threads: use atomics or synchronise.

## 16. Quick revision
> **In one line:** the controller on one card.
>
> **Picture:** the sticky note inside the cabinet door.

- Green ≥ 10 s; gap-out when the green road is empty and the other waits; max-out at 40 s if the other waits; otherwise rest in green.
- Every change: yellow 3 s, all-red 2 s; never skipped, not even for emergencies.
- Button: the next green of that road gives 7 s WALK + 10 s flashing, so at least 17 s of green.
- Emergency: cut the other road's green safely, hold the emergency road green until cleared.
- `synchronized` inputs and tick; a plain `int` lost 4.1–7.0 million of 8,000,000 counts here.
- Tests: 12 including 2,000 random runs against a replaying model and a light-only safety checker; the checker alone caught only the 3 safety mutants, the model caught the other 5.
