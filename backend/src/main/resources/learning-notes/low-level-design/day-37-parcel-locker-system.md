# Day 37: Design a Parcel Locker System Like Amazon Locker (lockers in three sizes, reserving the smallest free locker that fits and moving up a size when needed, a 30-minute hold for the driver, a pickup code per parcel that is unique among live parcels, 72 hours to collect before the parcel goes back, a courier collecting returns, 5 wrong codes locking the keypad for 15 minutes, a correct code resetting the count, time moved forward by hand so every run is the same, checked against a replaying model on 2,000 random runs, 8 threads reserving at once, a check-then-write race shown live, and 8 mutants)

**Goal:** design the core of a self-service parcel locker the way LLD rounds ask for it ("design Amazon Locker", "design a locker management system", "design a package pickup station"): a driver's app **reserves** a locker for an order, the driver **deposits** the parcel and the customer gets a **code**, the customer **picks up** with the code, holds and parcels **expire**, a courier **collects** expired parcels, and the keypad resists **guessing**. Proved with 12 tests (including 2,000 random runs against a model that replays the whole log, and 8 threads reserving at once) and 8 mutants.

**Run:** `java LockerLld.java` on JDK 21 (a few seconds, mostly the mutant runs; the time varies by machine). **Practice set:** [Day 37 practice problems](day-37-practice-problems.md). Related: [Day 9 seat booking](day-09-bookmyshow-seat-booking.md) and [Day 31 hotel reservation](day-31-hotel-reservation-system.md) (holds that expire), [Day 20 key-value store with TTL](day-20-kv-store-with-ttl.md) (expiry by time), [Day 11 rate limiter](day-11-rate-limiter.md) (limiting attempts), [Day 35 car rental](day-35-car-rental-system.md) (choosing a resource by category) and [Day 5 concurrency](day-05-concurrency-in-lld.md).

**How this was verified:** the full program below was compiled and run with JDK 21 on 6 Dec 2026; its real output is pasted under it (it was also run 6 more times with identical output, the same md5 each time: 12/12 tests passed, all 8 mutants killed). Codes come from a `Random` with a fixed seed and time only moves when the code calls `advance`, so every run of the main program is the same. The `LockerRace` program in §10 was run too; its counts **change every run**. The rules (sizes, 30 minutes, 72 hours, 5 tries, 15 minutes) are typical choices for an interview, **not any company's real policy** as far as I know; say them as assumptions.

**One thing learned while building it:** the random test **alone** caught all 8 mutants, but very unevenly: `NoLockout` in 2,000 of 2,000 runs and `HoldNeverExpires` in 1,999, yet `DuplicateCodes` (two live parcels sharing a code) in only 44. A duplicate needs two parcels live at once **and** an unlucky draw **and** a pickup that hits the overwritten one. The dedicated test (9 parcels, 1-digit codes) catches it: without the uniqueness rule, 9 draws from 10 codes are all different only 10!/10⁹ ≈ 0.36 % of the time, whatever the seed; rare-but-serious bugs need a test built for them.

---

## 1. Words you need today
> **In one line:** the vocabulary of a locker station.
>
> **Picture:** a wall of metal doors of three sizes outside a supermarket, with a touch screen in the middle.

| Word | Meaning |
|---|---|
| Station | one wall of lockers with one keypad or screen |
| Locker | one door, with a size: S, M or L |
| Fits | a parcel fits a locker of its size or bigger |
| Upsize | using a bigger locker when no locker of the parcel's size is free |
| Reservation (hold) | a locker kept for an order until the driver arrives; expires after 30 minutes here |
| Deposit | the driver puts the parcel in; the customer gets a pickup code |
| Pickup code | a short number that opens one locker once |
| Live parcel | deposited and not yet picked up or expired |
| Expiry | after 72 hours here the code stops working and the parcel goes back |
| Return / collect | the courier empties expired lockers |
| Lockout | after 5 wrong codes in a row the keypad refuses all codes for 15 minutes |

## 2. Requirements
> **In one line:** what the interviewer usually expects, and what to leave out.
>
> **Picture:** the instructions printed on the screen.

**Functional:**
- Reserve a locker for an order and a size: the smallest free locker that fits; refuse when full; one locker per order.
- Deposit a reserved order: issue a code that no other live parcel has.
- Pick up with a code: open the locker once and free it.
- Holds expire after 30 minutes; parcels expire after 72 hours; a courier collects expired parcels.
- 5 wrong codes in a row lock the keypad for 15 minutes; a correct code resets the count.
- A status card for the operator.

**Non-functional:** never give one locker to two orders, even when many drivers reserve at once; codes must be hard to guess in practice (6 digits plus the lockout); every rule testable without waiting for real time.

**Out of scope (say so):** choosing the station for an order (that's the order system), notifications (SMS or app), payments, the hardware door controller and its network, temperature-controlled lockers, many stations sharing a back end (an extension in §11).

## 3. Entities and responsibilities
> **In one line:** a station that owns lockers and records, with each rule as an overridable hook.
>
> **Picture:** the station's control box behind the screen.

| Class | Responsibility |
|---|---|
| `Station` | the operations; the lockers (ids, sizes, who occupies each); records by order and by code; the clock; the wrong count and lock time; the rule hooks |
| `Rec` | one order at the station: order id, locker, kind (held / parcel / expired), since when, code |
| `sweep()` | applies the time rules before every operation |
| rule hooks (`allowUpsize`, `pickSmallest`, `holdExpires`, `uniqueCodes`, `parcelsExpire`, `lockout`, `resetOnSuccess`, `freeOnPickup`) | one rule each, so a variant (or a mutant) changes exactly one |

## 4. Class diagram
> **In one line:** one station, one small record class, two maps and eight hooks.
>
> **Picture:** the control box's wiring diagram.

```text
Station(layout "S2,M1,L1", codeDigits, seed)
 │ ids, sizes, occupant[]: order id or null       byOrder: Map<order, Rec>    byCode: Map<code, Rec>
 │ now, wrong, lockedUntil, rnd
 │ reserve(order, size) · deposit(order) · pickup(code) · collect() · status() · advance(minutes)
 │ hooks: allowUpsize · pickSmallest · holdExpires · uniqueCodes · parcelsExpire · lockout · resetOnSuccess · freeOnPickup
 └── Rec(order, locker, kind: HELD|PARCEL|EXPIRED, since, code)
```

A locker as a state machine:

```text
          reserve                 deposit                    pickup(code)
  FREE ─────────────► HELD ─────────────────► PARCEL ──────────────────────► FREE
    ▲                  │ 30 min, no deposit      │ 72 h, not picked up
    └──────────────────┘                         ▼
    ▲                                         EXPIRED ── collect() ──► FREE
    └─────────────────────────────────────────────────────────────────────┘
```

## 5. APIs
> **In one line:** five calls and a clock.
>
> **Picture:** the driver's app, the customer's keypad, the courier's tablet and the operator's screen.

```text
String reserve(String order, char size)   // "S1" / FULL / DUP
String deposit(String order)              // "CODE 431130" / NO_RESERVATION / DUP
String pickup(String code)                // "OPEN S1" / WRONG / LOCKED
String collect()                          // "RETURNS o2,o5" / "RETURNS none"
String status()                           // "t=35 | S1:parcel:o1 S2:free M1:parcel:o2 L1:free | wrong=0"
void   advance(long minutes)              // the clock; production code would read a Clock instead
```

## 6. The key design decisions
> **In one line:** eight rules, each guarded by a test and a mutant.
>
> **Picture:** eight lines of small print on the screen.

1. **Upsize when the size is full** (mutant `NoUpsize` says FULL while a bigger locker is free).
2. **Smallest fitting locker first** (mutant `BiggestFirst` wastes L lockers on small parcels and later turns big parcels away).
3. **Holds expire after 30 minutes** (mutant `HoldNeverExpires` lets a driver who never came block a locker forever).
4. **Codes are unique among live parcels** (mutant `DuplicateCodes` lets one code point at two parcels; the map keeps only the newer one, so the older parcel can never be opened).
5. **Parcels expire after 72 hours** (mutant `ParcelNeverExpires` keeps the locker busy and the code working forever).
6. **5 wrong codes lock the keypad for 15 minutes** (mutant `NoLockout` allows unlimited guessing).
7. **A correct code resets the wrong count** (mutant `WrongCountNotReset` locks out a customer who mistyped a few times over several days).
8. **Pickup frees the locker** (mutant `PickupKeepsLocker` leaves it occupied by nobody).

Two more choices worth saying aloud: **time rules run lazily in `sweep()`** before each operation (no background thread to test or to race with; a real station would also run a timer so expired lockers show up without anyone touching the screen), and **the code is unique only among live parcels**, so codes can be reused later; with 6 digits and a few dozen lockers a collision is rare but must still be prevented.

## 7. The full program
> **In one line:** the whole design, a demo, 12 tests and 8 mutants in one file.
>
> **Picture:** the working station.

```java
import java.util.*; import java.util.concurrent.*;

// A parcel locker station (Amazon Locker style): reserve the smallest free locker that fits, deposit to get a pickup code, pick up with the code,
// holds expire after 30 minutes, parcels after 72 hours (then a courier collects them), 5 wrong codes in a row lock the keypad for 15 minutes.
// Time is a number of minutes moved forward with advance(), so every run is the same. Checked against a model that replays the whole log.
public class LockerLld {
    static final int HOLD = 30, KEEP = 72 * 60, MAX_WRONG = 5, LOCK = 15;
    static final String ORDER = "SML";                                          // sizes, smallest first

    static class Station {
        static final class Rec { final String order; final int locker; int kind; long since; String code; Rec(String o, int l, long t) { order = o; locker = l; since = t; } }   // kind 0 held, 1 parcel, 2 expired
        final List<String> ids = new ArrayList<>(); final List<Character> sizes = new ArrayList<>(); final String[] occupant;
        final Map<String, Rec> byOrder = new HashMap<>(), byCode = new HashMap<>(); final Random rnd; final int digits, codes;
        long now; int wrong; long lockedUntil = Long.MIN_VALUE;
        Station(String layout, int digits, long seed) {                         // layout "S2,M1,L1" -> S1 S2 M1 L1
            for (String p : layout.split(",")) for (int i = 1; i <= Integer.parseInt(p.substring(1)); i++) { ids.add(p.charAt(0) + "" + i); sizes.add(p.charAt(0)); }
            occupant = new String[ids.size()]; this.digits = digits; codes = (int) Math.pow(10, digits); rnd = new Random(seed);
        }
        // ----- rules as hooks: each mutant overrides exactly one -----
        boolean allowUpsize() { return true; }        boolean pickSmallest() { return true; }   boolean holdExpires() { return true; }   boolean uniqueCodes() { return true; }
        boolean parcelsExpire() { return true; }      boolean lockout() { return true; }        boolean resetOnSuccess() { return true; } boolean freeOnPickup() { return true; }

        void sweep() {                                                          // apply time-based rules before every operation
            for (Rec r : new ArrayList<>(byOrder.values())) {
                if (r.kind == 0 && holdExpires() && now - r.since >= HOLD) { byOrder.remove(r.order); occupant[r.locker] = null; }
                else if (r.kind == 1 && parcelsExpire() && now - r.since >= KEEP) { r.kind = 2; byCode.remove(r.code, r); }   // its code stops working; the courier will collect it
            }
        }
        synchronized void advance(long minutes) { now += minutes; sweep(); }
        synchronized String reserve(String order, char size) {
            sweep(); if (byOrder.containsKey(order)) return "DUP";
            int need = ORDER.indexOf(size), best = -1;
            for (int i = 0; i < ids.size(); i++) {
                int s = ORDER.indexOf(sizes.get(i));
                if (occupant[i] != null || s < need || (s > need && !allowUpsize())) continue;
                if (best < 0) best = i;
                else { int b = ORDER.indexOf(sizes.get(best)); if (pickSmallest() ? s < b : s > b) best = i; }   // ties: the first locker in the row
            }
            if (best < 0) return "FULL";
            occupant[best] = order; byOrder.put(order, new Rec(order, best, now)); return ids.get(best);
        }
        synchronized String deposit(String order) {
            sweep(); Rec r = byOrder.get(order); if (r == null) return "NO_RESERVATION"; if (r.kind != 0) return "DUP";
            String c; do c = String.format("%0" + digits + "d", rnd.nextInt(codes)); while (uniqueCodes() && byCode.containsKey(c));   // never two live parcels with one code
            r.kind = 1; r.since = now; r.code = c; byCode.put(c, r); return "CODE " + c;
        }
        synchronized String pickup(String code) {
            sweep();
            if (lockout() && now < lockedUntil) return "LOCKED";
            Rec r = byCode.get(code);
            if (r == null) { wrong++; if (lockout() && wrong >= MAX_WRONG) { lockedUntil = now + LOCK; wrong = 0; } return "WRONG"; }
            byCode.remove(code); byOrder.remove(r.order); if (freeOnPickup()) occupant[r.locker] = null; if (resetOnSuccess()) wrong = 0;
            return "OPEN " + ids.get(r.locker);
        }
        synchronized String collect() {                                         // the courier empties every expired locker
            sweep(); List<Rec> ex = new ArrayList<>(); for (Rec r : byOrder.values()) if (r.kind == 2) ex.add(r);
            ex.sort(Comparator.comparingInt(r -> r.locker)); StringJoiner j = new StringJoiner(",");
            for (Rec r : ex) { byOrder.remove(r.order); occupant[r.locker] = null; j.add(r.order); }
            return "RETURNS " + (j.length() == 0 ? "none" : j.toString());
        }
        synchronized String status() {
            sweep(); StringJoiner j = new StringJoiner(" ");
            for (int i = 0; i < ids.size(); i++) {
                Rec r = occupant[i] == null ? null : byOrder.get(occupant[i]);
                j.add(ids.get(i) + ":" + (occupant[i] == null ? "free" : r == null || r.locker != i ? "stuck" : new String[]{"held", "parcel", "expired"}[r.kind] + ":" + r.order));
            }
            return "t=" + now + " | " + j + " | wrong=" + wrong + (lockout() && now < lockedUntil ? " LOCKED" : "");
        }
    }

    // ---------- the slow model: replays the whole log for every question, with plain arrays and its own Random ----------
    static final class Model {
        final String layout; final int digits; final long seed; final List<String[]> log = new ArrayList<>();
        Model(String layout, int digits, long seed) { this.layout = layout; this.digits = digits; this.seed = seed; }
        String apply(String... ev) { String r = replay(ev); if (!ev[0].equals("S")) log.add(ev); return r; }
        String replay(String[] extra) {
            List<String> id = new ArrayList<>(); List<Integer> sz = new ArrayList<>();
            for (String p : layout.split(",")) for (int i = 1; i <= Integer.parseInt(p.substring(1)); i++) { id.add(p.charAt(0) + "" + i); sz.add("SML".indexOf(p.charAt(0))); }
            int n = id.size(); String[] who = new String[n], code = new String[n]; int[] kind = new int[n]; long[] since = new long[n];
            Random rn = new Random(seed); int pow = (int) Math.pow(10, digits); long t = 0, lockEnd = Long.MIN_VALUE; int bad = 0; String res = "";
            List<String[]> all = new ArrayList<>(log); all.add(extra);
            for (String[] e : all) {
                for (int i = 0; i < n; i++) {                                   // the time rules, applied before each event
                    if (who[i] != null && kind[i] == 0 && t - since[i] >= 30) who[i] = null;
                    else if (who[i] != null && kind[i] == 1 && t - since[i] >= 4320) kind[i] = 2;
                }
                switch (e[0]) {
                    case "A" -> { t += Long.parseLong(e[1]); res = ""; }
                    case "R" -> {
                        int found = -1; for (int i = 0; i < n; i++) if (e[1].equals(who[i])) found = i;
                        if (found >= 0) { res = "DUP"; break; }
                        int need = "SML".indexOf(e[2].charAt(0)), best = -1;
                        for (int s = need; s < 3 && best < 0; s++) for (int i = 0; i < n && best < 0; i++) if (who[i] == null && sz.get(i) == s) best = i;
                        if (best < 0) res = "FULL"; else { who[best] = e[1]; kind[best] = 0; since[best] = t; res = id.get(best); }
                    }
                    case "D" -> {
                        int at = -1; for (int i = 0; i < n; i++) if (e[1].equals(who[i])) at = i;
                        if (at < 0) { res = "NO_RESERVATION"; break; } if (kind[at] != 0) { res = "DUP"; break; }
                        String c;
                        while (true) { c = String.format("%0" + digits + "d", rn.nextInt(pow)); boolean used = false; for (int i = 0; i < n; i++) if (who[i] != null && kind[i] == 1 && c.equals(code[i])) used = true; if (!used) break; }
                        kind[at] = 1; since[at] = t; code[at] = c; res = "CODE " + c;
                    }
                    case "P" -> {
                        if (t < lockEnd) { res = "LOCKED"; break; }
                        int at = -1; for (int i = 0; i < n; i++) if (who[i] != null && kind[i] == 1 && e[1].equals(code[i])) at = i;
                        if (at < 0) { bad++; if (bad >= 5) { lockEnd = t + 15; bad = 0; } res = "WRONG"; }
                        else { who[at] = null; bad = 0; res = "OPEN " + id.get(at); }
                    }
                    case "C" -> { StringJoiner j = new StringJoiner(","); for (int i = 0; i < n; i++) if (who[i] != null && kind[i] == 2) { j.add(who[i]); who[i] = null; } res = "RETURNS " + (j.length() == 0 ? "none" : j.toString()); }
                    case "S" -> { StringJoiner j = new StringJoiner(" "); for (int i = 0; i < n; i++) j.add(id.get(i) + ":" + (who[i] == null ? "free" : new String[]{"held", "parcel", "expired"}[kind[i]] + ":" + who[i]));
                        res = "t=" + t + " | " + j + " | wrong=" + bad + (t < lockEnd ? " LOCKED" : ""); }
                }
            }
            return res;
        }
    }

    // ---------- mutants: each breaks one rule ----------
    static class NoUpsize extends Station { NoUpsize(String l, int d, long s) { super(l, d, s); } boolean allowUpsize() { return false; } }
    static class BiggestFirst extends Station { BiggestFirst(String l, int d, long s) { super(l, d, s); } boolean pickSmallest() { return false; } }
    static class HoldNeverExpires extends Station { HoldNeverExpires(String l, int d, long s) { super(l, d, s); } boolean holdExpires() { return false; } }
    static class DuplicateCodes extends Station { DuplicateCodes(String l, int d, long s) { super(l, d, s); } boolean uniqueCodes() { return false; } }
    static class ParcelNeverExpires extends Station { ParcelNeverExpires(String l, int d, long s) { super(l, d, s); } boolean parcelsExpire() { return false; } }
    static class NoLockout extends Station { NoLockout(String l, int d, long s) { super(l, d, s); } boolean lockout() { return false; } }
    static class WrongCountNotReset extends Station { WrongCountNotReset(String l, int d, long s) { super(l, d, s); } boolean resetOnSuccess() { return false; } }
    static class PickupKeepsLocker extends Station { PickupKeepsLocker(String l, int d, long s) { super(l, d, s); } boolean freeOnPickup() { return false; } }

    interface Factory { Station make(String layout, int digits, long seed); }
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static String code(String r) { return r.startsWith("CODE ") ? r.substring(5) : "none"; }

    static boolean randomRun(Factory f, long seed) {
        Random r = new Random(seed); String[] layouts = {"S2,M1,L1", "S3,M2,L1", "S1,L2", "M2", "S4,M3,L2"}; String lay = layouts[r.nextInt(layouts.length)];
        int digits = 1 + r.nextInt(2); Station g = f.make(lay, digits, seed); Model m = new Model(lay, digits, seed); List<String> issued = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            int x = r.nextInt(20); String a, b;
            if (x < 5) { String o = "o" + r.nextInt(12); char s = "SML".charAt(r.nextInt(3)); a = g.reserve(o, s); b = m.apply("R", o, String.valueOf(s)); }
            else if (x < 9) { String o = "o" + r.nextInt(12); a = g.deposit(o); b = m.apply("D", o); if (a.startsWith("CODE")) issued.add(code(a)); }
            else if (x < 14) { String c = !issued.isEmpty() && r.nextInt(3) > 0 ? issued.get(r.nextInt(issued.size())) : String.format("%0" + digits + "d", r.nextInt((int) Math.pow(10, digits))); a = g.pickup(c); b = m.apply("P", c); }
            else if (x < 18) { long mins = new long[]{1, 5, 14, 29, 30, 60, 600, 4319, 4320}[r.nextInt(9)]; g.advance(mins); a = ""; b = m.apply("A", String.valueOf(mins)); }
            else if (x < 19) { a = g.collect(); b = m.apply("C"); }
            else { a = g.status(); b = m.apply("S"); }
            if (!a.equals(b)) return false;
        }
        return g.status().equals(m.apply("S"));
    }

    static boolean suite(Factory f, boolean loud) {
        quiet = !loud; int p0 = passed, f0 = failed;
        { Station g = f.make("S1,M1,L1", 6, 1);
          String a = g.reserve("o1", 'S'), b = g.reserve("o2", 'S'), c = g.reserve("o3", 'M'), d = g.reserve("o4", 'S');
          check("the smallest free locker that fits; a bigger one when the size is full; FULL when nothing fits", a.equals("S1") && b.equals("M1") && c.equals("L1") && d.equals("FULL")); }
        { Station g = f.make("S2,M1,L1", 6, 1); String a = g.reserve("o1", 'M'), b = g.reserve("o2", 'S');
          check("a medium parcel gets M1, not L1; a small one gets S1, not a bigger locker", a.equals("M1") && b.equals("S1")); }
        { Station g = f.make("S1", 6, 1); g.reserve("o1", 'S'); g.advance(29); String still = g.reserve("o2", 'S'); g.advance(1); String after = g.deposit("o1"), again = g.reserve("o2", 'S');
          check("a hold lasts 30 minutes: at 29 the locker is still taken; at 30 it's free and the late deposit is refused", still.equals("FULL") && after.equals("NO_RESERVATION") && again.equals("S1")); }
        { Station g = f.make("S1,M1", 6, 1); g.reserve("o1", 'S'); String c = code(g.deposit("o1")); String open = g.pickup(c), next = g.reserve("o2", 'S'), reuse = g.pickup(c);
          check("the code opens its locker once; the locker is free again afterwards", open.equals("OPEN S1") && next.equals("S1") && reuse.equals("WRONG")); }
        { Station g = f.make("S9", 1, 7); Set<String> cs = new HashSet<>(); boolean ok = true;
          for (int i = 1; i <= 9; i++) { g.reserve("o" + i, 'S'); cs.add(code(g.deposit("o" + i))); }
          ok = cs.size() == 9;
          Set<String> opened = new HashSet<>(); for (String c : cs) opened.add(g.pickup(c));
          check("live parcels never share a code (1-digit codes, 9 parcels: 9 different codes, each opens a different locker)", ok && opened.size() == 9 && !opened.contains("WRONG")); }
        { Station g = f.make("S1", 6, 1); g.reserve("o1", 'S'); String c = code(g.deposit("o1")); g.advance(KEEP - 1); String before = g.status(); g.advance(1);
          String at = g.status(), pick = g.pickup(c), ret = g.collect(), after = g.reserve("o2", 'S');
          check("a parcel is kept 72 hours: then its code stops working and the courier collects it, freeing the locker",
              before.contains("S1:parcel:o1") && at.contains("S1:expired:o1") && pick.equals("WRONG") && ret.equals("RETURNS o1") && after.equals("S1")); }
        { Station g = f.make("S1", 6, 1); g.reserve("o1", 'S'); String c = code(g.deposit("o1")); String last = "";
          for (int i = 0; i < 5; i++) last = g.pickup("000000".equals(c) ? "111111" : "000000");
          String locked = g.pickup(c); g.advance(15); String open = g.pickup(c);
          check("5 wrong codes in a row lock the keypad for 15 minutes, even for the right code", last.equals("WRONG") && locked.equals("LOCKED") && open.equals("OPEN S1")); }
        { Station g = f.make("S2", 6, 1); g.reserve("o1", 'S'); g.reserve("o2", 'S'); String c1 = code(g.deposit("o1")), c2 = code(g.deposit("o2")); String bad = "999999".equals(c1) || "999999".equals(c2) ? "888888" : "999999";
          for (int i = 0; i < 4; i++) g.pickup(bad); g.pickup(c1); for (int i = 0; i < 4; i++) g.pickup(bad);
          check("a correct code resets the wrong count (4 wrong, 1 right, 4 wrong: not locked)", g.pickup(c2).equals("OPEN S2")); }
        { Station g = f.make("S1,M1", 6, 1);
          boolean ok = g.reserve("o1", 'S').equals("S1") && g.reserve("o1", 'S').equals("DUP") && g.deposit("o9").equals("NO_RESERVATION") && g.deposit("o1").startsWith("CODE ") && g.deposit("o1").equals("DUP");
          check("one locker per order; deposit needs a reservation and happens once", ok); }
        { Station g = f.make("S1,M1,L1", 6, 1); g.reserve("o1", 'S'); g.deposit("o1"); g.reserve("o2", 'L'); g.pickup("123456");
          check("the status card shows each locker, the wrong count and a lock", g.status().equals("t=0 | S1:parcel:o1 M1:free L1:held:o2 | wrong=1")); }
        { boolean ok = true; for (long sd = 1; sd <= 2_000 && ok; sd++) ok = randomRun(f, sd); check("2,000 random runs of 120 operations match the replaying model", ok); }
        { Station g = f.make("S20,M10,L5", 6, 3); ExecutorService ex = Executors.newFixedThreadPool(8); List<Future<List<String>>> fu = new ArrayList<>(); CountDownLatch go = new CountDownLatch(1);
          for (int t = 0; t < 8; t++) { int tt = t; fu.add(ex.submit(() -> { go.await(); List<String> got = new ArrayList<>(); for (int i = 0; i < 10; i++) { String r = g.reserve("t" + tt + "-" + i, 'S'); if (!r.equals("FULL")) got.add(r); } return got; })); }
          go.countDown(); List<String> all = new ArrayList<>(); boolean ok = true; for (Future<List<String>> x : fu) try { all.addAll(x.get()); } catch (Exception e) { ok = false; } ex.shutdown();
          check("8 threads reserving 80 small parcels at once fill all 35 lockers exactly once", ok && all.size() == 35 && new HashSet<>(all).size() == 35); }
        quiet = false; return failed - f0 == 0 && passed - p0 == 12;
    }

    public static void main(String[] args) {
        System.out.println("demo (lockers S1 S2 M1 L1, 6-digit codes, minutes of time moved forward by hand):");
        Station g = new Station("S2,M1,L1", 6, 42); String[] codes = new String[3];
        Object[][] steps = {{"reserve o1 (small)", (Callable<String>) () -> g.reserve("o1", 'S')}, {"reserve o2 (medium)", (Callable<String>) () -> g.reserve("o2", 'M')},
            {"reserve o3 (medium): M1 taken, upsize", (Callable<String>) () -> g.reserve("o3", 'M')}, {"deposit o1", (Callable<String>) () -> { String r = g.deposit("o1"); codes[0] = code(r); return r; }},
            {"deposit o2", (Callable<String>) () -> { String r = g.deposit("o2"); codes[1] = code(r); return r; }}, {"35 minutes pass: o3's hold expires", (Callable<String>) () -> { g.advance(35); return g.status(); }},
            {"deposit o3 now", (Callable<String>) () -> g.deposit("o3")}, {"pick up with o1's code", (Callable<String>) () -> g.pickup(codes[0])},
            {"5 wrong guesses", (Callable<String>) () -> { String r = ""; for (int i = 0; i < 5; i++) r = g.pickup("00000" + i); return r; }}, {"o2's code while locked", (Callable<String>) () -> g.pickup(codes[1])},
            {"72 hours pass", (Callable<String>) () -> { g.advance(KEEP); return g.status(); }}, {"o2's code now", (Callable<String>) () -> g.pickup(codes[1])},
            {"courier collects returns", (Callable<String>) () -> g.collect()}, {"final status", (Callable<String>) () -> g.status()}};
        for (Object[] s : steps) { try { System.out.printf("  %-40s -> %s%n", s[0], ((Callable<?>) s[1]).call()); } catch (Exception e) { throw new RuntimeException(e); } }
        System.out.println("tests on the real design:");
        boolean ok = suite(Station::new, true);
        System.out.println("  " + passed + " passed, " + failed + " failed -> " + (ok ? "ALL PASS" : "BROKEN"));
        System.out.println("mutants (each must be killed):");
        Map<String, Factory> muts = new LinkedHashMap<>();
        muts.put("NoUpsize", NoUpsize::new); muts.put("BiggestFirst", BiggestFirst::new); muts.put("HoldNeverExpires", HoldNeverExpires::new); muts.put("DuplicateCodes", DuplicateCodes::new);
        muts.put("ParcelNeverExpires", ParcelNeverExpires::new); muts.put("NoLockout", NoLockout::new); muts.put("WrongCountNotReset", WrongCountNotReset::new); muts.put("PickupKeepsLocker", PickupKeepsLocker::new);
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
demo (lockers S1 S2 M1 L1, 6-digit codes, minutes of time moved forward by hand):
  reserve o1 (small)                       -> S1
  reserve o2 (medium)                      -> M1
  reserve o3 (medium): M1 taken, upsize    -> L1
  deposit o1                               -> CODE 431130
  deposit o2                               -> CODE 392763
  35 minutes pass: o3's hold expires       -> t=35 | S1:parcel:o1 S2:free M1:parcel:o2 L1:free | wrong=0
  deposit o3 now                           -> NO_RESERVATION
  pick up with o1's code                   -> OPEN S1
  5 wrong guesses                          -> WRONG
  o2's code while locked                   -> LOCKED
  72 hours pass                            -> t=4355 | S1:free S2:free M1:expired:o2 L1:free | wrong=0
  o2's code now                            -> WRONG
  courier collects returns                 -> RETURNS o2
  final status                             -> t=4355 | S1:free S2:free M1:free L1:free | wrong=1
tests on the real design:
  12 passed, 0 failed -> ALL PASS
mutants (each must be killed):
  NoUpsize: killed (3 failing tests)
  BiggestFirst: killed (6 failing tests)
  HoldNeverExpires: killed (2 failing tests)
  DuplicateCodes: killed (2 failing tests)
  ParcelNeverExpires: killed (2 failing tests)
  NoLockout: killed (2 failing tests)
  WrongCountNotReset: killed (2 failing tests)
  PickupKeepsLocker: killed (2 failing tests)
  8/8 mutants killed
```

## 8. How the built-in pieces work inside
> **In one line:** what the library calls used here do inside, with equivalent code and cost.
>
> **Picture:** the inside of the control box.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `HashMap<String, Rec>` (by order, by code) | buckets by hash; `put` with an existing key **replaces** the value | two parallel lists with linear search (the model does this) | O(1) average |
| `Map.remove(key, value)` | removes only if the key still maps to that exact value | `if (map.get(k) == v) map.remove(k)` | O(1) average |
| `new ArrayList<>(map.values())` in `sweep` | a copy, so removing from the map while looping is safe | an `Iterator` with `it.remove()` | O(n) |
| `Random(seed).nextInt(10^d)` | a repeatable pseudo-random sequence | — | O(1); **not** for real codes, see §11 |
| `String.format("%06d", n)` | pads with leading zeros, so `000042` is a valid code | manual padding | O(digits) |
| `synchronized` methods | one thread at a time in the station; check and update happen as one step | a `ReentrantLock`; a CAS per locker (§10) | uncontended: cheap |
| `AtomicReferenceArray.compareAndSet(i, null, me)` (§10) | sets slot i only if it still holds `null`, in one atomic step | a lock around check and write | O(1) |
| `CountDownLatch(1)` | holds all threads at the start line, then releases them together | a `CyclicBarrier` | — |
| `Comparator.comparingInt(r -> r.locker)` | sorts returns by locker position | a hand-written `compare` | O(n log n) |

## 9. Dry run of the demo
> **In one line:** follow the station through the demo.
>
> **Picture:** a day at the locker wall, sped up.

| Step | Call | What happens | Result |
|---|---|---|---|
| 1 | reserve o1, S | S1 is the smallest free fitting locker | `S1` |
| 2 | reserve o2, M | M1 | `M1` |
| 3 | reserve o3, M | M1 taken; no other M; the next size up is L1 | `L1` |
| 4 | deposit o1 | code drawn from the seeded `Random` | `CODE 431130` |
| 5 | deposit o2 | a different code | `CODE 392763` |
| 6 | advance 35 | o3's hold started at minute 0, so at 30 it expired; L1 is free | status |
| 7 | deposit o3 | no reservation any more | `NO_RESERVATION` |
| 8 | pickup 431130 | opens S1 and frees it; the wrong count resets | `OPEN S1` |
| 9 | 5 wrong codes | the 5th locks the keypad until minute 50 (35 + 15) and resets the count | `WRONG` |
| 10 | pickup 392763 | locked: refused without counting | `LOCKED` |
| 11 | advance 4,320 | minute 4,355: o2 was deposited at minute 0, so it has expired; the lock ended at 50 | status |
| 12 | pickup 392763 | the code was removed at expiry | `WRONG` (count 1) |
| 13 | collect | M1 emptied | `RETURNS o2` |
| 14 | status | all free; one wrong attempt on record | status |

## 10. Concurrency: two drivers must never get the same locker
> **In one line:** "is it free?" and "take it" must be one step.
>
> **Picture:** two drivers see the same open door at the same moment and both put a parcel in.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;

// 8 threads grab free lockers from a row of 1,000 at the same moment. "Check, then write" on a plain array lets two threads take the same locker;
// compareAndSet on an AtomicReferenceArray makes the check and the write one step. Counts change every run.
public class LockerRace {
    static final int LOCKERS = 1_000, THREADS = 8;
    static int plain() throws Exception {
        String[] row = new String[LOCKERS]; AtomicInteger wins = new AtomicInteger(); CountDownLatch go = new CountDownLatch(1); ExecutorService ex = Executors.newFixedThreadPool(THREADS);
        for (int t = 0; t < THREADS; t++) { String me = "t" + t; ex.submit(() -> { go.await(); for (int i = 0; i < LOCKERS; i++) if (row[i] == null) { Thread.onSpinWait(); row[i] = me; wins.incrementAndGet(); } return null; }); }
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES); return wins.get() - LOCKERS;   // every win above 1,000 is a locker handed out again (to a 2nd, 3rd... thread)
    }
    static int cas() throws Exception {
        AtomicReferenceArray<String> row = new AtomicReferenceArray<>(LOCKERS); AtomicInteger wins = new AtomicInteger(); CountDownLatch go = new CountDownLatch(1); ExecutorService ex = Executors.newFixedThreadPool(THREADS);
        for (int t = 0; t < THREADS; t++) { String me = "t" + t; ex.submit(() -> { go.await(); for (int i = 0; i < LOCKERS; i++) if (row.get(i) == null && row.compareAndSet(i, null, me)) wins.incrementAndGet(); return null; }); }
        go.countDown(); ex.shutdown(); ex.awaitTermination(1, TimeUnit.MINUTES); return wins.get() - LOCKERS;
    }
    public static void main(String[] a) throws Exception {
        for (int r = 1; r <= 5; r++) System.out.printf("round %d: check-then-write handed out %3d lockers too many; compareAndSet %d too many%n", r, plain(), cas());
    }
}
```

Real output (JDK 21):

```text
round 1: check-then-write handed out 934 lockers too many; compareAndSet 0 too many
round 2: check-then-write handed out 695 lockers too many; compareAndSet 0 too many
round 3: check-then-write handed out 173 lockers too many; compareAndSet 0 too many
round 4: check-then-write handed out 248 lockers too many; compareAndSet 0 too many
round 5: check-then-write handed out   0 lockers too many; compareAndSet 0 too many
```

- **Check-then-write handed out lockers more than once, by a different amount each run:** across the 22 rounds I ran while writing this (including the 5 pasted above), anywhere from 0 to 1,382 extra hand-outs in a row of 1,000 (more than 1,000 is possible because a locker can go to three or more threads) (and in some rounds none at all, which is why such bugs pass casual testing).
- **`compareAndSet` never did** (0 every time): the check and the write are one atomic step per locker.
- **The main design uses `synchronized`** on every operation; its test (8 threads reserving 80 parcels for 35 lockers) passed: exactly 35 distinct lockers handed out.
- **Many stations, one back end (as I know it; not run):** keep reservations in a database with a unique constraint on (station, locker) for live records, or a conditional update (`UPDATE lockers SET order_id = ? WHERE id = ? AND order_id IS NULL`, then check the row count); the station's own controller still serialises the door commands.

## 11. Extensibility: likely follow-ups
> **In one line:** how the design bends for common follow-up questions.
>
> **Picture:** more doors added to the wall.

- **Real codes:** use `SecureRandom` (and 6+ digits), store only a hash of the code, and limit attempts per station **and** per customer account; send the code over the app, not in the order email subject.
- **Many stations:** a `Station` per site behind a service; choose the station when the order is placed, reserve when the parcel leaves the warehouse, and release the reservation if the delivery is cancelled.
- **Returns by customers:** the customer reserves a locker to drop off a return; the same states with the roles reversed (drop-off code for the customer, pickup code for the courier).
- **Extend a pickup:** a customer asks for one more day: move `since` once, with a limit.
- **Dimensions instead of sizes:** store each locker's width, height and depth; a parcel fits if its sorted dimensions fit the sorted locker dimensions; pick the smallest volume that fits.
- **Door faults:** a locker that won't open is marked `OUT_OF_SERVICE`; its parcel is reassigned by staff, and reservations skip it.
- **Notifications:** emit events (`Deposited`, `ExpiringSoon`, `Expired`) to a notification service (Observer).

## 12. Common mistakes
> **In one line:** what interviewers mark down.
>
> **Picture:** doors left open.

1. Choosing the first free locker instead of the smallest that fits (big lockers run out).
2. No upsizing, or upsizing to the largest.
3. Holds that never expire; parcels that never expire.
4. Codes that aren't unique among live parcels, or generated with a predictable `Random`.
5. No limit on wrong attempts; or a limit that never resets.
6. Forgetting to free the locker after pickup or collection.
7. "Is it free?" and "take it" as two separate steps without a lock or atomic update.
8. Background threads for expiry that race with operations, with no way to test them; prefer a clock you can control.
9. Mixing the station's hardware commands into the domain logic; keep a `DoorController` interface.
10. Storing codes in plain text in logs.

## 13. Every-corner checklist
> **In one line:** corners to test before saying "done".
>
> **Picture:** the station's acceptance test.

- All lockers of a size full, a bigger one free; all full.
- A hold at 29 and at 30 minutes; a parcel at 72 h minus 1 minute and at 72 h.
- A deposit after the hold expired; a second deposit; a deposit without a reservation.
- Two parcels live with 1-digit codes (collisions forced).
- A code used twice; a code after expiry.
- 4 wrong, 1 right, 4 wrong; 5 wrong then the right code during and after the lock.
- Collect with nothing expired; with several.
- Many threads reserving at once.

## 14. Interview questions with answers
> **In one line:** short answers for the round.
>
> **Picture:** the whiteboard after the round.

1. **How do you pick a locker?** The smallest free locker that fits; upsize only when the parcel's size is full.
2. **Why holds?** The driver needs a guaranteed door when they arrive; the hold expires so a missed delivery doesn't block it.
3. **How do you generate codes?** `SecureRandom`, 6+ digits, unique among live parcels at the station, stored hashed.
4. **How do you stop guessing?** Lock after 5 wrong tries for 15 minutes, per station and per account; alert on repeated lockouts.
5. **How do you expire things without a thread per locker?** Check time rules on every operation (lazy), plus one periodic sweep; inject the clock so tests control time.
6. **How do you avoid giving a locker twice?** A lock around check-and-take, or an atomic compare-and-set, or a conditional update in the database.
7. **What happens to expired parcels?** The code stops working; they're listed for the courier, who collects them, freeing the lockers.
8. **What patterns fit?** State (locker states), Strategy (locker selection), Observer (notifications), Command (door operations with retries).
9. **How do you test it?** Hand-written cases per rule, a model that replays the log for random runs, and mutants to prove the tests catch each broken rule.
10. **How would you support parcels by dimensions?** Sort the three dimensions of parcel and locker and compare; choose the smallest volume that fits.
11. **What if the door fails to open?** Keep the parcel's record, mark the locker out of service, let support reassign or open it manually.
12. **How does it scale to thousands of stations?** One logical station per site in a service; reservations in a database with a uniqueness rule per locker; hardware talks to its station over a queue.

## 15. Scenario-based questions
> **In one line:** production stories and what to do.
>
> **Picture:** the operations team's incident log.

1. **Large parcels are turned away while small parcels sit in L lockers.** First-free selection instead of smallest-fit: fix the strategy; consider moving parcels only by staff.
2. **A customer's code opened someone else's parcel.** Duplicate codes among live parcels or a predictable generator: enforce uniqueness, switch to `SecureRandom`, audit.
3. **Lockers stay "reserved" for days.** Holds without expiry (or a sweep that stopped): expire holds lazily on every operation and alert when a sweep hasn't run.
4. **A keypad is locked every evening.** Someone is guessing: lockout works; add per-account limits, camera checks, and alert.
5. **Two drivers were told to use the same locker.** A race between check and take across app servers: a conditional update or unique constraint in the database.
6. **Customers say the code "doesn't work" on day 3.** It expired at 72 hours: show the deadline in the app, send a reminder, offer an extension.

## 16. Quick revision
> **In one line:** the locker station on one card.
>
> **Picture:** the sticky note on the control box.

- Reserve: smallest free fitting locker; upsize when full; one per order.
- Hold 30 min; parcel 72 h; expired parcels collected by the courier.
- Code: unique among live parcels; `SecureRandom` and hashed in real life.
- 5 wrong → 15-minute lock; a correct code resets the count.
- Time rules in `sweep()` before every operation; inject the clock.
- Concurrency: check-and-take as one step (lock, CAS, or a conditional update); check-then-write handed out up to 1,382 extra lockers in 22 rounds here.
- Tests: 12 including 2,000 random runs against a replaying model; the random test alone caught every mutant, but `DuplicateCodes` only 44 times in 2,000.
