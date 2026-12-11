# Day 36: Design a Cricket Scoreboard Like Cricbuzz (one innings ball by ball: 6 legal balls an over, wides and no-balls re-bowled with an extra, a free hit after a no-ball, byes and leg byes not charged to the bowler, run outs not credited to the bowler, strike changes on odd runs and at the end of each over, the new batter facing after a dismissal, no bowler bowling two overs in a row, 4 overs per bowler, the innings ending when all out, when the overs run out or when the target is reached, checked against a replaying model on 2,000 random innings, readers checking the card while balls are bowled, a torn-read race shown live, and 8 mutants)

**Goal:** design the core of a live cricket scoreboard the way LLD rounds ask for it ("design Cricbuzz", "design a cricket scoring system", "design a sports scoreboard"): a scorer enters each **delivery** (`1`, `4`, `W`, `Wd+1`, `Nb+2`, `B+1`, `Lb+2`, `Ro+1:ns`); the system keeps the **total, wickets and overs**, each **batter's runs and balls faced**, **extras**, each **bowler's overs, runs conceded and wickets**, who is **on strike**, and when the **innings ends**. Proved with 12 tests (including 2,000 random innings against a model that replays the whole log, and 7 threads reading the card while balls are bowled) and 8 mutants.

**Run:** `java CricketLld.java` on JDK 21 (a few seconds, mostly the mutant runs; the time varies by machine). **Practice set:** [Day 36 practice problems](day-36-practice-problems.md). Related: [Day 12 vending machine](day-12-vending-machine.md) and [Day 18 ATM](day-18-atm.md) (state machines), [Day 14 snake and ladder](day-14-snake-and-ladder.md) and [Day 15 tic-tac-toe](day-15-tic-tac-toe-and-chess-moves.md) (game rules as code), [Day 17 pub-sub](day-17-pub-sub-message-queue.md) (pushing live updates) and [Day 24 undo/redo](day-24-text-editor-undo-redo.md) (an event log you can replay).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). The `ScoreRace` program in §10 was run too; its counts **change every run**. Deliveries are typed in, so every run of the main program is the same. The rules are **simplified from the Laws of Cricket as I know them** (for example, real scoring also has penalty runs, dismissals off wides and no-balls, retired batters, overthrows, and recent law changes about which batter faces after a catch); treat them as the interview's assumptions, and say so.

**One thing learned while building it:** the random test **alone** caught all 8 mutants, but unevenly: `NoSwapAtOverEnd` in 1,948 of 2,000 innings, `FreeHitIgnored` in only 476 and `ChaseNotStopped` in 322, because a free hit needs a no-ball followed by a `W`, and a chase needs a target small enough to reach. The dedicated tests catch all of them every time. Two of my own expected strings in the first test run were wrong (I had the strike after `1, 4, 2, 3` backwards); the model and the random test agreed with the code, which is how I found my mistake rather than a code bug.

---

## 1. Words you need today
> **In one line:** the vocabulary of a cricket scorecard.
>
> **Picture:** the scorer's book in the pavilion: a row of little boxes for each over, a dot for no run, a W for a wicket.

| Word | Meaning |
|---|---|
| Delivery | one ball bowled; legal or not |
| Over | 6 legal deliveries by one bowler |
| Striker / non-striker | the batter facing the ball / the batter at the bowler's end |
| Run | the batters cross once; an odd number of runs swaps who is on strike |
| Wide (`Wd`) | too far from the batter: 1 extra, not a legal ball, not faced; runs taken on it add to wides |
| No-ball (`Nb`) | an illegal delivery: 1 extra, not a legal ball, but faced; runs hit off it go to the batter |
| Free hit | the delivery after a no-ball: the batter can't be out except run out (here), and a wide on it keeps the free hit |
| Bye (`B`) / leg bye (`Lb`) | runs without the bat touching the ball: legal ball, extras, not charged to the bowler |
| Run out (`Ro+n:s`/`ns`) | a batter out while running after n completed runs; not the bowler's wicket |
| Extras | wides, no-balls, byes, leg byes |
| Bowling figures | overs-runs-wickets, e.g. `4.0-28-2` |
| Target | runs needed to win the chase; the innings ends the moment it is reached |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the rule card pinned inside the scorer's book.

**Functional:**
- Start an over with a bowler; refuse the same bowler as the last over, more than 4 overs, or a new bowler mid-over.
- Record deliveries: runs off the bat (0–6), a wicket, wides and no-balls with runs, byes and leg byes, run outs of either batter.
- Keep total, wickets, overs and balls, extras by type, each batter's runs and balls, each bowler's figures, and who is on strike.
- Free hit after a no-ball.
- End the innings at 10 wickets, at the last legal ball of the last over, or when the target is reached; refuse further input.
- Print the scorecard at any time.

**Non-functional:** the card is always consistent (total = batters' runs + extras), even when many readers watch it live; the same deliveries always give the same card.

**Out of scope (say so):** both innings and the match result, DLS, penalty runs, dismissals off wides and no-balls, retirements, substitutes, commentary, and storing or pushing scores to millions of users (that's system design: pub-sub and caching).

## 3. Entities and responsibilities
> **In one line:** an innings that owns batters, bowlers and the current state, with each rule as an overridable hook.
>
> **Picture:** the scorebook, the batting order on the left page, the bowling figures on the right.

| Class | Responsibility |
|---|---|
| `Innings` | the operations; state (runs, wickets, legal balls, extras, striker and non-striker, next batter, current and last bowler, free hit, end reason); the rule hooks |
| `Batter` | name, runs, balls faced, out or not |
| `Bowler` | name, legal balls, runs conceded, wickets |
| `parse(code)` | turns `Nb+2` into (kind, runs) or refuses it |
| rule hooks (`wideIsLegal`, `swapAtOverEnd`, `byesToBowler`, `freeHitProtects`, `runOutToBowler`, `newBatterFaces`, `sameBowlerAllowed`, `stopAtTarget`) | one rule each, so a variant (or a mutant) changes exactly one |

## 4. Class diagram
> **In one line:** one innings, two small classes, a parser and eight hooks.
>
> **Picture:** the two pages of the scorebook and the umpire's signals.

```text
Innings(maxOvers, target)
 │ runs, wkts, legal, wd, nb, b, lb, striker, non, next, cur: Bowler, last: String, freeHit, end
 │ startOver(name) · ball(code) · card()          hooks: wideIsLegal · swapAtOverEnd · byesToBowler · freeHitProtects
 │                                                       runOutToBowler · newBatterFaces · sameBowlerAllowed · stopAtTarget
 ├── List<Batter>  Batter(name, runs, balls, out)
 └── Map<String, Bowler>  Bowler(name, balls, runs, wkts)   (LinkedHashMap: bowlers in the order they first bowled)
```

The innings as a state machine:

```text
            startOver(ok)                 6th legal ball
 NO_BOWLER ───────────────► IN_OVER ──────────────────────► NO_BOWLER (swap ends; same bowler refused next)
                              │  ball(): wide/no-ball stay in the over; free hit set after a no-ball
                              │
                              └── 10 wickets / last ball of the last over / target reached ──► ENDED (everything refused)
```

## 5. APIs
> **In one line:** three calls.
>
> **Picture:** the scorer's pencil, the umpire's signal and the board.

```text
String startOver(String bowler)   // "OK" / SAME_BOWLER / QUOTA / OVER_IN_PROGRESS / ENDED
String ball(String code)          // "9/0 (0.2) FREE_HIT", "25/2 (1.4) END:WON", NO_BOWLER, ENDED, BAD
String card()                     // "25/2 (1.4) END:WON ext=1,1,1,2 | P1 1(2) P2 7(5)+ ... | A 1.0-9-1 B 0.4-13-0"
```

Codes: `0`–`6`, `W`, `Wd`, `Wd+n` (n ≤ 4), `Nb`, `Nb+n` (n ≤ 6), `B+n`, `Lb+n` (1–4), `Ro+n:s`, `Ro+n:ns` (n ≤ 3). In the card, `*` marks the striker, `+` the non-striker, nothing an out batter.

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** the umpire's eight signals.

1. **Wides aren't legal balls** (mutant `WideIsLegal` ends overs early and gives the batter a ball faced).
2. **Ends swap at the end of each over** (mutant `NoSwapAtOverEnd` keeps the same batter on strike for the next over).
3. **Byes and leg byes are not the bowler's runs** (mutant `ByesToBowler` makes the bowler's figures worse).
4. **No dismissal on a free hit, except a run out** (mutant `FreeHitIgnored`). The free hit survives a wide and is renewed by another no-ball.
5. **Run outs aren't the bowler's wicket** (mutant `RunOutToBowler`).
6. **The new batter takes the dismissed batter's place, and after a mid-over dismissal faces the next ball** (mutant `NewBatterAtOtherEnd` sends them to the bowler's end). On the over's last ball, the over-end swap then puts them at the other end. A run out removes a **person**, not an end: after `Ro+1:ns` the non-striker has run to the striker's end, so the new batter comes in there.
7. **No bowler bowls two overs in a row** (mutant `SameBowlerAllowed`); plus a quota of 4 overs (24 legal balls).
8. **The innings stops the moment the target is reached** (mutant `ChaseNotStopped` lets play go on), even on a wide.

Two more choices worth saying aloud: **deliveries are stored as an event log** (the model replays it; undoing a mis-entered ball means removing the last event and replaying), and **a no-ball counts as a ball faced but not a legal ball**, while a wide counts as neither (as I know the scoring convention).

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working scoreboard.

```java
import java.util.*; import java.util.concurrent.*;

// A cricket scoreboard for one innings (rules simplified from the Laws of Cricket as I know them): 6 legal balls an over,
// wides and no-balls re-bowled with 1 extra, a free hit after a no-ball (no dismissal except run out), byes and leg byes
// not charged to the bowler, run outs not credited to the bowler, strike changing on odd runs and at the end of each over,
// a new batter facing after a dismissal, no bowler bowling two overs in a row, 4 overs per bowler, and the innings ending
// when all out, when the overs run out, or when the target is reached. Deliveries are typed in, so every run is the same.
public class CricketLld {
    static final class Batter { final String name; int runs, balls; boolean out; Batter(String n) { name = n; } }
    static final class Bowler { final String name; int balls, runs, wkts; Bowler(String n) { name = n; } }

    static class Innings {
        final int maxOvers; final Integer target; final List<Batter> bat = new ArrayList<>(); final Map<String, Bowler> bowl = new LinkedHashMap<>();
        int runs, wkts, legal, wd, nb, b, lb, striker = 0, non = 1, next = 2; Bowler cur; String last; boolean freeHit; String end;
        Innings(int maxOvers, Integer target) { this.maxOvers = maxOvers; this.target = target; for (int i = 1; i <= 11; i++) bat.add(new Batter("P" + i)); }

        // ----- hooks (each mutant overrides one) -----
        boolean wideIsLegal() { return false; }
        boolean swapAtOverEnd() { return true; }
        boolean byesToBowler() { return false; }
        boolean freeHitProtects() { return true; }
        boolean runOutToBowler() { return false; }
        boolean newBatterFaces() { return true; }                                // after a dismissal mid-over, the new batter takes strike
        boolean sameBowlerAllowed() { return false; }
        boolean stopAtTarget() { return true; }

        synchronized String startOver(String name) {
            if (end != null) return "ENDED";
            if (cur != null) return "OVER_IN_PROGRESS";
            if (name.equals(last) && !sameBowlerAllowed()) return "SAME_BOWLER";
            Bowler bw = bowl.computeIfAbsent(name, Bowler::new); if (bw.balls >= 24) return "QUOTA";   // 4 overs
            cur = bw; return "OK";
        }
        void swap() { int t = striker; striker = non; non = t; }
        void dismiss(int who, boolean credit) {                                   // who: the index of the batter who is out
            bat.get(who).out = true; wkts++; if (credit) cur.wkts++;
            if (wkts == 10) { end = "ALL_OUT"; return; }
            int nw = next++; if (striker == who) striker = nw; else non = nw;
        }
        synchronized String ball(String code) {
            if (end != null) return "ENDED";
            if (cur == null) return "NO_BOWLER";
            boolean legalBall, wasFree = freeHit; int[] r = parse(code); if (r == null) return "BAD";
            int kind = r[0], n = r[1];                                            // 0 bat, 1 wicket, 2 wide, 3 no-ball, 4 bye, 5 leg bye, 6 run out striker, 7 run out non-striker
            Batter s = bat.get(striker);
            switch (kind) {
                case 0 -> { runs += n; s.runs += n; cur.runs += n; s.balls++; legalBall = true; if (n % 2 == 1) swap(); }
                case 1 -> { s.balls++; legalBall = true; if (!(wasFree && freeHitProtects())) dismiss(striker, true); }
                case 2 -> { runs += 1 + n; wd += 1 + n; cur.runs += 1 + n; legalBall = wideIsLegal(); if (n % 2 == 1) swap(); }
                case 3 -> { runs += 1 + n; nb++; s.runs += n; cur.runs += 1 + n; s.balls++; legalBall = false; if (n % 2 == 1) swap(); }
                case 4, 5 -> { runs += n; if (kind == 4) b += n; else lb += n; if (byesToBowler()) cur.runs += n; s.balls++; legalBall = true; if (n % 2 == 1) swap(); }
                default -> { int who = kind == 6 ? striker : non; runs += n; s.runs += n; cur.runs += n; s.balls++; legalBall = true; if (n % 2 == 1) swap(); dismiss(who, runOutToBowler()); }
            }
            freeHit = kind == 3 || (kind == 2 && wasFree);                         // a wide on a free hit keeps it
            if (legalBall) { legal++; cur.balls++; }
            if (end == null && target != null && runs >= target && stopAtTarget()) end = "WON";
            if (legalBall && legal % 6 == 0) {
                last = cur.name; cur = null; if (swapAtOverEnd()) swap();
                if (end == null && legal == maxOvers * 6) end = "OVERS";
            }
            return summary();
        }
        String summary() { return runs + "/" + wkts + " (" + legal / 6 + "." + legal % 6 + ")" + (freeHit && end == null ? " FREE_HIT" : "") + (end != null ? " END:" + end : ""); }
        static int[] parse(String c) {
            try {
                if (c.matches("[0-6]")) return new int[]{0, c.charAt(0) - '0'};
                if (c.equals("W")) return new int[]{1, 0};
                String[] p = c.split("\\+"); int n = p.length > 1 ? Integer.parseInt(p[1].split(":")[0]) : 0;
                return switch (p[0]) {
                    case "Wd" -> n <= 4 ? new int[]{2, n} : null; case "Nb" -> n <= 6 ? new int[]{3, n} : null;
                    case "B" -> n >= 1 && n <= 4 ? new int[]{4, n} : null; case "Lb" -> n >= 1 && n <= 4 ? new int[]{5, n} : null;
                    case "Ro" -> n <= 3 && c.endsWith(":s") ? new int[]{6, n} : n <= 3 && c.endsWith(":ns") ? new int[]{7, n} : null;
                    default -> null; };
            } catch (RuntimeException e) { return null; }
        }
        synchronized String card() {
            StringBuilder sb = new StringBuilder(summary() + " ext=" + wd + "," + nb + "," + b + "," + lb + " |");
            for (int i = 0; i < next; i++) { Batter x = bat.get(i); sb.append(' ').append(x.name).append(' ').append(x.runs).append('(').append(x.balls).append(')').append(x.out ? "" : i == striker ? "*" : "+"); }
            sb.append(" |"); for (Bowler w : bowl.values()) sb.append(' ').append(w.name).append(' ').append(w.balls / 6).append('.').append(w.balls % 6).append('-').append(w.runs).append('-').append(w.wkts);
            return sb.toString();
        }
    }

    // ---------- the slow model: replays the whole log from the start for every question, with its own bookkeeping ----------
    static final class Model {
        final int maxOvers; final Integer target; final List<String[]> log = new ArrayList<>();      // {"O", name} or {"B", code}
        Model(int maxOvers, Integer target) { this.maxOvers = maxOvers; this.target = target; }
        String startOver(String n) { String r = replay(log, new String[]{"O", n}).result; if (r.equals("OK")) log.add(new String[]{"O", n}); return r; }
        String ball(String c) { Replay x = replay(log, new String[]{"B", c}); if (x.accepted) log.add(new String[]{"B", c}); return x.result; }
        String card() { return replay(log, null).card; }
        static final class Replay { String result, card; boolean accepted; }
        Replay replay(List<String[]> events, String[] extra) {
            String[] names = new String[11]; int[] rr = new int[11], bb = new int[11]; boolean[] out = new boolean[11]; for (int i = 0; i < 11; i++) names[i] = "P" + (i + 1);
            int[] ends = {0, 1}; int nxt = 2, tot = 0, w = 0, lg = 0, xwd = 0, xnb = 0, xb = 0, xlb = 0; String bowler = null, prev = null, fin = null; boolean free = false;
            List<String> order = new ArrayList<>(); Map<String, int[]> bs = new HashMap<>();   // {balls, runs, wkts}
            List<String[]> all = new ArrayList<>(events); if (extra != null) all.add(extra); Replay out2 = new Replay(); String res = "";
            for (int e = 0; e < all.size(); e++) {
                String[] ev = all.get(e); boolean isExtra = extra != null && e == all.size() - 1;
                if (ev[0].equals("O")) {
                    if (fin != null) res = "ENDED"; else if (bowler != null) res = "OVER_IN_PROGRESS"; else if (ev[1].equals(prev)) res = "SAME_BOWLER";
                    else { if (!bs.containsKey(ev[1])) { bs.put(ev[1], new int[3]); order.add(ev[1]); } res = bs.get(ev[1])[0] >= 24 ? "QUOTA" : "OK"; if (res.equals("OK")) bowler = ev[1]; }
                    continue;
                }
                if (fin != null) { res = "ENDED"; continue; } if (bowler == null) { res = "NO_BOWLER"; continue; }
                String c = ev[1]; int[] p = Innings.parse(c); if (p == null) { res = "BAD"; continue; }
                if (isExtra) out2.accepted = true;
                int[] bw = bs.get(bowler); int k = p[0], n = p[1]; boolean legalB = !(k == 2 || k == 3), wasFree = free; int st = ends[0], ns = ends[1];   // who stood where at the delivery
                if (k != 2) bb[st]++;
                if (k == 0 || k >= 6) { tot += n; rr[st] += n; bw[1] += n; }
                if (k == 2) { tot += 1 + n; xwd += 1 + n; bw[1] += 1 + n; }
                if (k == 3) { tot += 1 + n; xnb++; rr[st] += n; bw[1] += 1 + n; }
                if (k == 4) { tot += n; xb += n; } if (k == 5) { tot += n; xlb += n; }
                if (n % 2 == 1) { int t = ends[0]; ends[0] = ends[1]; ends[1] = t; }
                int victim = (k == 1 && !wasFree) || k == 6 ? st : k == 7 ? ns : -1;   // a person, not an end: they may have crossed
                if (victim >= 0) { out[victim] = true; w++; if (k == 1) bw[2]++; if (w == 10) fin = "ALL_OUT"; else { if (ends[0] == victim) ends[0] = nxt; else ends[1] = nxt; nxt++; } }
                free = k == 3 || (k == 2 && wasFree);
                if (legalB) { lg++; bw[0]++; }
                if (fin == null && target != null && tot >= target) fin = "WON";
                if (legalB && lg % 6 == 0) { prev = bowler; bowler = null; int t = ends[0]; ends[0] = ends[1]; ends[1] = t; if (fin == null && lg == maxOvers * 6) fin = "OVERS"; }
                res = tot + "/" + w + " (" + lg / 6 + "." + lg % 6 + ")" + (free && fin == null ? " FREE_HIT" : "") + (fin != null ? " END:" + fin : "");
            }
            String sum = tot + "/" + w + " (" + lg / 6 + "." + lg % 6 + ")" + (free && fin == null ? " FREE_HIT" : "") + (fin != null ? " END:" + fin : "");
            StringBuilder sb = new StringBuilder(sum + " ext=" + xwd + "," + xnb + "," + xb + "," + xlb + " |");
            for (int i = 0; i < nxt; i++) sb.append(' ').append(names[i]).append(' ').append(rr[i]).append('(').append(bb[i]).append(')').append(out[i] ? "" : i == ends[0] ? "*" : "+");
            sb.append(" |"); for (String o : order) { int[] x = bs.get(o); sb.append(' ').append(o).append(' ').append(x[0] / 6).append('.').append(x[0] % 6).append('-').append(x[1]).append('-').append(x[2]); }
            out2.result = res; out2.card = sb.toString(); return out2;
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class WideIsLegal extends Innings { WideIsLegal(int o, Integer t) { super(o, t); } boolean wideIsLegal() { return true; } }
    static class NoSwapAtOverEnd extends Innings { NoSwapAtOverEnd(int o, Integer t) { super(o, t); } boolean swapAtOverEnd() { return false; } }
    static class ByesToBowler extends Innings { ByesToBowler(int o, Integer t) { super(o, t); } boolean byesToBowler() { return true; } }
    static class FreeHitIgnored extends Innings { FreeHitIgnored(int o, Integer t) { super(o, t); } boolean freeHitProtects() { return false; } }
    static class RunOutToBowler extends Innings { RunOutToBowler(int o, Integer t) { super(o, t); } boolean runOutToBowler() { return true; } }
    static class NewBatterAtOtherEnd extends Innings { NewBatterAtOtherEnd(int o, Integer t) { super(o, t); } boolean newBatterFaces() { return false; }
        @Override void dismiss(int who, boolean credit) { boolean wasStriker = who == striker; super.dismiss(who, credit); if (wasStriker && end == null) swap(); } }
    static class SameBowlerAllowed extends Innings { SameBowlerAllowed(int o, Integer t) { super(o, t); } boolean sameBowlerAllowed() { return true; } }
    static class ChaseNotStopped extends Innings { ChaseNotStopped(int o, Integer t) { super(o, t); } boolean stopAtTarget() { return false; } }

    interface Factory { Innings make(int overs, Integer target); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static String play(Innings g, String... evs) { String r = ""; for (String e : evs) r = e.startsWith("O:") ? g.startOver(e.substring(2)) : g.ball(e); return r; }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); int overs = 1 + r.nextInt(5); Integer target = r.nextInt(3) == 0 ? 10 + r.nextInt(60) : null;
        Innings g = f.make(overs, target); Model m = new Model(overs, target);
        String[] codes = {"0", "1", "2", "3", "4", "6", "1", "0", "W", "W", "Wd", "Wd+1", "Wd+4", "Nb", "Nb+1", "Nb+4", "B+1", "B+2", "Lb+1", "Ro+0:s", "Ro+1:ns", "Ro+1:s", "Ro+2:ns", "X", "B+0"};
        String[] bowlers = {"A", "B", "C", "D"};
        for (int i = 0; i < 160; i++) {
            String a, b;
            if (r.nextInt(8) == 0 || g.cur == null) { String bw = bowlers[r.nextInt(bowlers.length)]; a = g.startOver(bw); b = m.startOver(bw); }
            else { String c = codes[r.nextInt(codes.length)]; a = g.ball(c); b = m.ball(c); }
            if (!a.equals(b)) return false;
        }
        return g.card().equals(m.card());
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int p0 = passed, f0 = failed;
        { Innings g = f.make(20, null); play(g, "O:A", "1", "4", "2", "3");
          check("runs to the striker; odd runs change the strike", g.card().equals("10/0 (0.4) ext=0,0,0,0 | P1 1(1)* P2 9(3)+ | A 0.4-10-0")); }
        { Innings g = f.make(20, null); play(g, "O:A", "0", "0", "0", "0", "0", "1");
          check("six legal balls end the over: the strike changes and a new bowler is needed", g.ball("1").equals("NO_BOWLER") && g.card().equals("1/0 (1.0) ext=0,0,0,0 | P1 1(6)* P2 0(0)+ | A 1.0-1-0")); }
        { Innings g = f.make(20, null); play(g, "O:A", "Wd", "Wd+1", "0");
          check("a wide isn't a ball faced or a legal ball; runs on a wide count as wides and to the bowler", g.card().equals("3/0 (0.1) ext=3,0,0,0 | P1 0(0)+ P2 0(1)* | A 0.1-3-0")); }
        { Innings g = f.make(20, null); String a = play(g, "O:A", "Nb+4"), w = g.ball("Wd"), out = g.ball("W");
          check("a no-ball gives 1 extra and the runs to the batter, then a free hit that survives a wide; W on it is not out",
              a.equals("5/0 (0.0) FREE_HIT") && w.equals("6/0 (0.0) FREE_HIT") && out.equals("6/0 (0.1)") && g.card().equals("6/0 (0.1) ext=1,1,0,0 | P1 4(2)* P2 0(0)+ | A 0.1-6-0")); }
        { Innings g = f.make(20, null); play(g, "O:A", "B+1", "Lb+4", "Lb+2");
          check("byes and leg byes are legal balls, not charged to the bowler, and odd ones change the strike", g.card().equals("7/0 (0.3) ext=0,0,1,6 | P1 0(1)+ P2 0(2)* | A 0.3-0-0")); }
        { Innings g = f.make(20, null); play(g, "O:A", "1", "W"); String mid = g.card(); play(g, "0", "0", "0", "W");
          check("after a dismissal the new batter faces; on the last ball of the over they end up at the other end",
              mid.equals("1/1 (0.2) ext=0,0,0,0 | P1 1(1)+ P2 0(1) P3 0(0)* | A 0.2-1-1") && g.card().equals("1/2 (1.0) ext=0,0,0,0 | P1 1(1)* P2 0(1) P3 0(4) P4 0(0)+ | A 1.0-1-2")); }
        { Innings g = f.make(20, null); play(g, "O:A", "Ro+1:ns");
          check("a run out isn't the bowler's wicket; the batter is replaced where they were run out", g.card().equals("1/1 (0.1) ext=0,0,0,0 | P1 1(1)+ P2 0(0) P3 0(0)* | A 0.1-1-0")); }
        { Innings g = f.make(20, null); boolean same = play(g, "O:A", "0", "0", "0", "0", "0", "0", "O:A").equals("SAME_BOWLER") && g.startOver("B").equals("OK") && g.startOver("C").equals("OVER_IN_PROGRESS");
          Innings h = f.make(20, null); for (int o = 0; o < 8; o++) { h.startOver(o % 2 == 0 ? "A" : "B"); for (int i = 0; i < 6; i++) h.ball("0"); }
          check("no bowler bowls two overs in a row; 4 overs each at most", same && h.startOver("A").equals("QUOTA") && h.startOver("C").equals("OK")); }
        { Innings g = f.make(20, null); g.startOver("A"); String r = ""; for (int i = 0; i < 6; i++) r = g.ball("W"); g.startOver("B"); for (int i = 0; i < 4; i++) r = g.ball("W");
          check("ten wickets end the innings; nothing more can happen", r.equals("0/10 (1.4) END:ALL_OUT") && g.ball("4").equals("ENDED") && g.startOver("C").equals("ENDED")); }
        { Innings g = f.make(20, 12); String r = play(g, "O:A", "6", "4", "1", "Wd");
          check("reaching the target ends the innings at once, even on a wide", r.equals("12/0 (0.3) END:WON") && g.ball("6").equals("ENDED")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random innings of 160 events match the replaying model", ok); }
        { Innings g = f.make(20, null); ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<Boolean>> fu = new ArrayList<>(); CountDownLatch done = new CountDownLatch(1);
          for (int t = 0; t < 7; t++) fu.add(ex.submit(() -> { boolean ok = true; while (done.getCount() > 0) { String c = g.card(); String[] s = c.split(" "); int tot = Integer.parseInt(s[0].split("/")[0]);
              int sum = 0; String[] ext = s[2].substring(4).split(","); for (String x : ext) sum += Integer.parseInt(x);
              for (int i = 4; !s[i].equals("|"); i += 2) sum += Integer.parseInt(s[i + 1].substring(0, s[i + 1].indexOf('('))); if (sum != tot) ok = false; } return ok; }));
          for (int o = 0; o < 20; o++) { g.startOver(String.valueOf((char) ('A' + o / 8 * 2 + o % 2)));   // A/B, then C/D, then E/F: 4 overs each at most
            for (int i = 0; i < 6; i++) g.ball(i % 3 == 0 ? "Wd" : "1"); }
          done.countDown(); boolean ok = true; for (Future<Boolean> x : fu) try { ok &= x.get(); } catch (Exception e) { ok = false; } ex.shutdown();
          check("7 threads reading the card while balls are bowled always see runs = batters + extras", ok); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        Innings g = new Innings(20, 25);
        System.out.println("demo (a chase of 25 in 20 overs; P1 and P2 open, bowlers A and B):");
        String[][] steps = {{"O:A", "A starts the first over"}, {"1", "P1 takes a single"}, {"4", "P2 hits a four"}, {"Wd", "a wide"}, {"Nb+2", "a no-ball, P2 runs 2"}, {"W", "bowled on the free hit"},
            {"B+1", "a bye"}, {"W", "P1 bowled"}, {"0", "dot"}, {"O:A", "A again?"}, {"O:B", "B bowls the second over"}, {"Ro+1:ns", "P3 run out after 1 run (they crossed)"}, {"6", "six"}, {"Lb+2", "two leg byes"}, {"6", "six to win?"}};
        for (String[] s : steps) System.out.printf("  %-38s %-8s -> %s%n", s[1], s[0], s[0].startsWith("O:") ? g.startOver(s[0].substring(2)) : g.ball(s[0]));
        System.out.println("  card: " + g.card());
        System.out.println("tests on the real design:");
        boolean ok = suite(Innings::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("WideIsLegal", WideIsLegal::new); muts.put("NoSwapAtOverEnd", NoSwapAtOverEnd::new); muts.put("ByesToBowler", ByesToBowler::new); muts.put("FreeHitIgnored", FreeHitIgnored::new);
        muts.put("RunOutToBowler", RunOutToBowler::new); muts.put("NewBatterAtOtherEnd", NewBatterAtOtherEnd::new); muts.put("SameBowlerAllowed", SameBowlerAllowed::new); muts.put("ChaseNotStopped", ChaseNotStopped::new);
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
demo (a chase of 25 in 20 overs; P1 and P2 open, bowlers A and B):
  A starts the first over                O:A      -> OK
  P1 takes a single                      1        -> 1/0 (0.1)
  P2 hits a four                         4        -> 5/0 (0.2)
  a wide                                 Wd       -> 6/0 (0.2)
  a no-ball, P2 runs 2                   Nb+2     -> 9/0 (0.2) FREE_HIT
  bowled on the free hit                 W        -> 9/0 (0.3)
  a bye                                  B+1      -> 10/0 (0.4)
  P1 bowled                              W        -> 10/1 (0.5)
  dot                                    0        -> 10/1 (1.0)
  A again?                               O:A      -> SAME_BOWLER
  B bowls the second over                O:B      -> OK
  P3 run out after 1 run (they crossed)  Ro+1:ns  -> 11/2 (1.1)
  six                                    6        -> 17/2 (1.2)
  two leg byes                           Lb+2     -> 19/2 (1.3)
  six to win?                            6        -> 25/2 (1.4) END:WON
  card: 25/2 (1.4) END:WON ext=1,1,1,2 | P1 1(2) P2 7(5)+ P3 0(1) P4 12(3)* | A 1.0-9-1 B 0.4-13-0
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  WideIsLegal: killed (5 failing tests)
  NoSwapAtOverEnd: killed (3 failing tests)
  ByesToBowler: killed (2 failing tests)
  FreeHitIgnored: killed (2 failing tests)
  RunOutToBowler: killed (2 failing tests)
  NewBatterAtOtherEnd: killed (3 failing tests)
  SameBowlerAllowed: killed (2 failing tests)
  ChaseNotStopped: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** the back of the scoreboard, with the number tiles.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `LinkedHashMap<String, Bowler>` | a hash map plus a linked list in insertion order | a `HashMap` plus a `List` of names | O(1) average |
| `computeIfAbsent(name, Bowler::new)` | creates the bowler on first use, in one call | `get`, then `put` if null | O(1) average |
| `String.matches("[0-6]")` | compiles the pattern on every call ([backend Day 38](../backend/day-38-regular-expressions.md)) | `c.length() == 1 && c.charAt(0) >= '0' && ...` | fine here; precompile in a hot path |
| `switch` expression with `->` | no fall-through; returns a value per case | `if`/`else` chain | O(1) |
| `synchronized` methods | one thread at a time in the innings: each delivery updates many fields as one step, and `card()` reads them as one step | a `ReentrantLock`; an immutable snapshot (§10) | uncontended: cheap |
| `AtomicReference<Score>` (§10) | holds a reference to an immutable record; `set`/`get` are atomic and visible to all threads | a `volatile` field holding the record | O(1); a new object per update |
| `record Score(int runs, int balls)` (§10) | final fields: once built, it can't change, so it is safe to share | a hand-written immutable class | - |
| `volatile int` (§10) | each read sees the latest write of **that** field; two fields are still two separate reads | `AtomicInteger` | O(1) |
| `LongAdder` (§10) | counts in several cells to avoid contention, sums on `sum()` | `AtomicLong` | O(1) |

## 9. Dry run of the demo
> **In one line:** follow the scorebook through the demo, ball by ball.
>
> **Picture:** the scorer filling in the boxes of the first two overs.

| Step | Input | What happens | Score | Striker |
|---|---|---|---|---|
| 1 | `O:A` | A starts over 1 | 0/0 (0.0) | P1 |
| 2 | `1` | P1 +1, odd → swap | 1/0 (0.1) | P2 |
| 3 | `4` | P2 +4 | 5/0 (0.2) | P2 |
| 4 | `Wd` | +1 wide, not a legal ball | 6/0 (0.2) | P2 |
| 5 | `Nb+2` | +1 no-ball, P2 +2 (faced, not legal), even → no swap; free hit next | 9/0 (0.2) FREE_HIT | P2 |
| 6 | `W` | on a free hit: not out, a dot ball | 9/0 (0.3) | P2 |
| 7 | `B+1` | +1 bye, legal, not A's run; odd → swap | 10/0 (0.4) | P1 |
| 8 | `W` | P1 bowled: A's wicket; P3 comes in and faces | 10/1 (0.5) | P3 |
| 9 | `0` | dot; 6th legal ball → over ends, swap | 10/1 (1.0) | P2 |
| 10 | `O:A` | A bowled the last over → refused | | |
| 11 | `O:B` | B starts over 2 | | P2 |
| 12 | `Ro+1:ns` | P2 +1, they cross; P3 (non-striker at the delivery) is run out at the striker's end; P4 comes in there | 11/2 (1.1) | P4 |
| 13 | `6` | P4 +6 | 17/2 (1.2) | P4 |
| 14 | `Lb+2` | +2 leg byes, even | 19/2 (1.3) | P4 |
| 15 | `6` | P4 +6 → 25 ≥ 25: won, innings over | 25/2 (1.4) END:WON | |

A's figures: 1 + 4 + 1 + 3 + 0 + 0 (bye) + 0 + 0 = 9 runs, 1 wicket (the free-hit `W` doesn't count). B: 1 + 6 + 0 (leg byes) + 6 = 13 runs, 0 wickets (the run out isn't B's).

## 10. Concurrency: a live score must never be half-updated
> **In one line:** a reader must see the score before a ball or after it, never in between.
>
> **Picture:** a scoreboard operator changing the runs tile, then the balls tile; a spectator glancing up in between sees a score that never happened.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// A live score read by many threads while one thread updates it. Every ball scores 1, so runs must always equal balls.
// 1) two volatile fields updated one after the other: each read is fresh, but a reader can see one updated and not the other.
// 2) one immutable record swapped in through an AtomicReference: a reader gets either the old score or the new one, whole.
public class ScoreRace {
    static volatile int runs, balls;
    record Score(int runs, int balls) {}
    static final AtomicReference<Score> snap = new AtomicReference<>(new Score(0, 0));
    static final int BALLS = 2_000_000, READERS = 7;
    static long[] run(boolean snapshot) throws Exception {
        runs = 0; balls = 0; snap.set(new Score(0, 0)); AtomicBoolean done = new AtomicBoolean(); ExecutorService ex = Executors.newFixedThreadPool(READERS + 1);
        Future<?>[] rd = new Future<?>[READERS]; LongAdder reads = new LongAdder(), torn = new LongAdder();
        for (int t = 0; t < READERS; t++) rd[t] = ex.submit(() -> { while (!done.get()) { reads.increment();
            if (snapshot) { Score s = snap.get(); if (s.runs() != s.balls()) torn.increment(); }
            else { int b = balls, r = runs; if (r != b) torn.increment(); } } });
        ex.submit(() -> { for (int i = 1; i <= BALLS; i++) { if (snapshot) snap.set(new Score(i, i)); else { runs = i; balls = i; } } done.set(true); }).get();
        for (Future<?> f : rd) f.get(); ex.shutdown(); return new long[]{reads.sum(), torn.sum()};
    }
    public static void main(String[] a) throws Exception {
        for (int round = 1; round <= 5; round++) {
            long[] two = run(false), one = run(true);
            System.out.printf("run %d: two fields: %,d torn of %,d reads (%.1f%%);  snapshot: %,d torn of %,d reads%n", round, two[1], two[0], 100.0 * two[1] / two[0], one[1], one[0]);
        }
    }
}
```

Real output (JDK 21):

```text
run 1: two fields: 104,520 torn of 9,355,061 reads (1.1%);  snapshot: 0 torn of 27,760,499 reads
run 2: two fields: 2,402 torn of 7,848,170 reads (0.0%);  snapshot: 0 torn of 34,684,504 reads
run 3: two fields: 38,620 torn of 7,781,964 reads (0.5%);  snapshot: 0 torn of 36,826,986 reads
run 4: two fields: 43,566 torn of 10,085,057 reads (0.4%);  snapshot: 0 torn of 25,642,453 reads
run 5: two fields: 157,137 torn of 6,336,995 reads (2.5%);  snapshot: 0 torn of 23,450,540 reads
```

- **Two `volatile` fields gave torn reads in every run, by a different amount each time:** across the three batches of 5 runs I made while writing this, plus the pasted one, anywhere from about 0.03% (2,402 of 7.8 million) to 71% of reads saw runs ≠ balls. `volatile` makes each field's latest value visible; it doesn't make two fields change together.
- **The immutable snapshot was never torn** (0 every time): the writer builds a new `Score` and swaps one reference, so a reader holds one whole object.
- **The main design uses `synchronized`** for both `ball()` and `card()`; its test (7 reader threads checking total = batters + extras while 20 overs are bowled) passed. A snapshot published after each ball lets readers skip the lock, which matters when thousands of readers poll one match, as I know it.
- **At system scale (as I know it; not run here):** the scorer's service appends each delivery to a log (one writer per match), builds the new snapshot, and pushes it to subscribers (WebSockets or server-sent events through a pub-sub layer, [System Design Day 14](../system-design/day-14-notification-system.md)); clients that miss updates ask for the latest snapshot with its sequence number.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design bends for common follow-up questions.
>
> **Picture:** extra columns ruled into the scorebook.

- **Undo a mis-entered ball:** keep the deliveries as a log (as the model does) and rebuild the state by replaying all but the last; or store an inverse for each delivery (Command pattern, [Day 24](day-24-text-editor-undo-redo.md)).
- **Two innings and a result:** a `Match` with two `Innings`, the second created with `target = first.runs + 1`; ties and super overs as further innings.
- **Formats:** T20, ODI and Test as a `Format` (overs, bowler quota, free-hit rule, powerplays) passed to the innings; the hooks read it.
- **More dismissal types:** caught, LBW, stumped, hit wicket (credited to the bowler); stumped off a wide; run outs off wides and no-balls; each a small change to `parse` and `dismiss`.
- **Statistics:** strike rate, economy, partnerships, fall of wickets, run rate and required run rate, all derived from the log by listeners (Observer).
- **Commentary and notifications:** each delivery publishes an event with the new snapshot; listeners write commentary or push alerts ("WICKET!").

## 12. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** wrong marks in the scorebook.

1. Counting wides or no-balls as legal balls, so overs end early.
2. Forgetting to swap ends at the end of the over, or swapping on even runs.
3. Charging byes and leg byes to the bowler, or crediting run outs to the bowler.
4. Ignoring the free hit, or ending it after a wide.
5. Putting the new batter at the wrong end, especially after a run out where the batters crossed.
6. Letting the same bowler bowl consecutive overs; no quota.
7. Continuing after the target is reached, or checking it only at the end of an over.
8. Storing only totals, so a wrong entry can't be undone.
9. Reading the score from several fields without a lock or snapshot while it changes.
10. One giant `if` chain for every delivery type with the rules mixed in; keep parsing, scoring and end-of-over handling separate.

## 13. Every-corner checklist
> **In one line:** corners to test before saying "done".
>
> **Picture:** the scorer's checks at the end of each over.

- An over with wides and no-balls (more than 6 deliveries); a wide on the 6th ball (the over continues).
- Odd and even runs off the bat, byes, leg byes, wides with runs, no-balls with runs.
- A no-ball, then a wide, then `W` (still a free hit); two no-balls in a row.
- A dismissal on the first ball, mid-over, and on the last ball of an over.
- A run out of the striker and of the non-striker after 0, 1 and 2 runs.
- The 10th wicket; the last legal ball of the last over; the target reached by a wide, a bye, a single.
- The same bowler twice in a row; a bowler's 5th over; starting an over mid-over.
- Bad codes (`7`, `B+0`, `X`); input after the innings ended.
- Many readers while balls are bowled.

## 14. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How do you model a delivery?** A small value: kind (bat, wicket, wide, no-ball, bye, leg bye, run out) and runs; parsing is separate from scoring.
2. **When does the strike change?** On an odd number of runs actually run (including byes and runs on wides), and at the end of each over.
3. **What is a legal ball?** Anything but a wide or a no-ball; only legal balls count towards the 6 in an over.
4. **What does the bowler get charged?** Runs off the bat, wides and no-balls; not byes or leg byes.
5. **Which wickets go to the bowler?** Bowled, caught, LBW, stumped, hit wicket; not run outs.
6. **Where does the new batter go?** To the dismissed batter's place; after a run out you must know who was out and where they had run to.
7. **How do you support undo?** Keep the delivery log and replay, or store inverse operations.
8. **How do you keep a live card consistent for readers?** Update under a lock and read under it, or publish an immutable snapshot per ball.
9. **How would you support Test, ODI and T20?** A format object with the parameters and rule switches, injected into the innings.
10. **What patterns fit?** State (no bowler / in over / ended), Command (deliveries, undo), Observer (stats, commentary), Strategy (format rules).
11. **How do you test it?** Hand-written cases for each rule, plus random innings compared with a simple replaying model.
12. **How does it scale to millions of viewers?** One writer per match produces snapshots; a pub-sub layer and CDN or WebSocket edges fan them out.

## 15. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the press box's incident log.

1. **A bowler's figures show 2 runs more than the TV graphics.** Byes or leg byes charged to the bowler: fix the rule and recompute from the log.
2. **An over ended after 5 balls.** A wide or no-ball counted as legal: check `legal` handling; replay the innings.
3. **The scorer pressed `W` instead of `Wd`.** Undo the last delivery (log replay) and re-enter.
4. **The app showed "won" but the innings continued.** The target check ran only at the end of overs: check after every delivery, including extras.
5. **Viewers briefly saw 120/3 (14.2) followed by 118/3 (14.2).** Readers saw a half-updated card: publish whole snapshots with a sequence number, and let clients ignore older ones.
6. **A new law changes which batter faces after a catch.** That rule is one hook (`newBatterFaces`): change it per format and date, and keep old matches on the old rule.

## 16. Quick revision
> **In one line:** the scoreboard on one card.
>
> **Picture:** the sticky note on the scorebook.

- Deliveries: bat runs, `W`, `Wd+n`, `Nb+n`, `B+n`, `Lb+n`, `Ro+n:s|ns`; parse first, then score.
- Legal balls: not wides or no-balls; 6 per over; a no-ball is faced, a wide isn't.
- Strike: swap on odd runs and at over end; the new batter takes the dismissed batter's place and faces mid-over.
- Bowler: charged bat runs, wides, no-balls; credited bowled and caught, not run outs; no consecutive overs; 4 overs max.
- Free hit after a no-ball; survives a wide.
- Ends: 10 wickets, last ball of the last over, target reached (any delivery).
- Concurrency: lock both writer and reader, or publish immutable snapshots; two volatile fields still tear (0.03% to 71% of reads here, varying run to run).
- Tests: 12 including 2,000 random innings against a replaying model; the random test alone caught every mutant, unevenly (322–1,948 of 2,000).
