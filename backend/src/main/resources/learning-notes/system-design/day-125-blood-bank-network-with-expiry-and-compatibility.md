# System Design Day 125: A Blood Bank Network with Expiry and Compatibility: ABO/Rh Rules, First-Expiry-First-Out, Emergencies First, O- Kept Back, and Sharing Stock Between Nearby Banks, like India's e-RaktKosh

**Goal:**
- Design the system end to end. Donors give blood at **blood banks**. Each bag (a **unit**) gets a group, a component and an **expiry day**. Hospitals send **requests** ("2 units of A+ red cells, emergency"). The network picks units that are **compatible**, **not expired**, **oldest-expiry first**, from the own bank first and then from **nearby banks** within a travel limit. Expired units are thrown away and counted. The scale is lakhs of bags in stock and tens of thousands of donations a day across thousands of banks.
- Understand the core idea in three parts:
  - **Compatibility:** not every group can take every group. O- can give to everyone, AB+ can take from everyone. The rule is a small table (27 of 64 pairs are allowed).
  - **First-expiry-first-out (FEFO):** always hand out the bag that expires soonest. Waste is the enemy, because red cells last 42 days and platelets only **5**.
  - **Sharing:** one bank alone runs short often. A network that can move bags between nearby banks runs short far less.
- Know the trade-offs:
  - FEFO vs "newest first" (LIFO), measured.
  - Sharing between banks vs each bank alone, measured.
  - Keeping O- back for O- patients vs giving it to anyone, measured.
  - All-or-nothing allocation vs partial.
  - How far is "nearby": transport time vs waste.
- Know the numbers:
  - 1.3 crore donations a year = 35,616 a day = about 9 per bank a day.
  - About 5 million bags in stock, about 1.5 GB as rows: it fits in one database's memory.
  - 116 searches a second at peak, and under 1 write a second for issues on average. **The hard part is correctness and waste, not traffic.**
  - In the lab: sharing cuts short requests from **15.50%** to **0.44%**. FEFO instead of LIFO saves **2,389** red-cell bags out of 36,056. Platelets waste **54%** even with FEFO.
- Ready for: "Design a blood bank management system", "How do you pick which bag to issue?", "How do you stop the same bag going to two patients?", "How do you find blood nearby?", "Why is so much blood wasted?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST). They use only the JDK. The box has 8 CPUs that other programs may share.
- No real blood bank data was used:
  - **The compatibility table** for red cells (O gives to all, A to A and AB, B to B and AB, AB only to AB; Rh- gives to both, Rh+ only to Rh+) is the standard red-cell table as I remember it (from memory). I used the **same table for platelets** to keep the lab small. Real platelet and plasma rules are different (plasma is the other way round, from memory).
  - **The shelf lives** (red cells 42 days, platelets 5 days) are the usual numbers as I remember them (from memory). Real banks also have plasma (frozen, about a year), testing before release, and a few days lost before a bag is ready. The lab skips those.
  - **The group shares** (O+ 36%, B+ 32%, A+ 22%, AB+ 7%, each negative group under 1%) are rounded numbers for India from memory.
  - **The national sizes** in the estimates (1.3 crore donations a year, 4,000 banks, 70% split into components) are my assumptions, near public figures I remember. e-RaktKosh is India's national blood bank portal; how it works inside is not known to me, so this is **a design of my own, not a description of e-RaktKosh**.
- `BloodEst` and `BloodSim` print the same output every run: the same md5 on 6 runs (`b635b8db` and `58a8fb71`). The pasted outputs are a 7th run.
- **The simulation (`BloodSim`), with its checks:** a tiny world (3 banks, 6 days, every step traced) and a full world (20 banks on a 10 × 10 map, 180 days, 47,051 bags donated, 12,674 requests). Four of the banks are "big hospitals" with three times the requests. 10% of requests are emergencies. The same events are run under 4 policies.
  - The checks build **their own ledger** from the events and check every log line against it:
    - every bag is used or expired at most once
    - it is used inside its shelf life
    - the component matches, and the group is allowed by a **second compatibility rule written from the table** (the code uses bits; both agree on 64 of 64 pairs)
    - O- goes to other groups only in an emergency
    - a bag from another bank is within 60 minutes
    - emergencies are served before routine requests each day
    - a short request takes nothing, and a filled one gets exactly what it asked for
    - **conservation:** donated = used + expired + left on the shelf
    - inside each filled request, bags from one bank and group come oldest-expiry first
  - **0 failed checks** for all 4 policies. **10 planted bugs** must each fail a check, and all 10 do.
- **An independent check:** `xcheck.py` reads the dumped banks, donations, requests and Java's decisions, and replays the whole FULL policy in plain Python. It is built differently: compatibility from the group names (strings, not bits), the donor order from a Python sort key, the stock as sorted lists with `bisect` (Java uses `TreeSet`), and the nearby banks from a sorted comprehension. It compares all 10,280 expiries and all 12,674 decisions plus the final stock (section 9). A **test of the test** changes 100 decisions in a copy, and the check must find exactly 100.
- **What I changed after a run:**
  - **The planted bug `COMPAT_REVERSED` was not caught at first** (0 failed checks). The cause was in the lab, not the checks: the donor order was built once when the class loaded, before the bug switch was set, so the bug never ran. Now the reversed table is built separately and the bug picks it inside `run`. It fails 1,398 checks.
  - **The planted bug `TRAVEL_LIMIT_IGNORED` was not caught at first.** The map was 10 × 10 at 3 minutes a step, so the farthest two banks were 54 minutes apart: the 60-minute limit never mattered. I changed it to 5 minutes a step (farthest 90 minutes). The bug now fails 10 checks. This was a good lesson: **a limit that never binds is not tested.**
  - **The LIFO policy showed 4,610 "failed checks" at first,** because the FEFO-order check was applied to the policy that is LIFO on purpose. LIFO now shows 0 failed checks and its 4,611 order breaks are in their own column.
  - I cut the tiny world from 8 days to 6 to keep the trace short.
  - **A weak spot I kept:** `EXPIRE_NOT_LOGGED` (bags vanish without an expiry record) fails only **2** checks, one conservation check per world. That is enough to catch it, but it shows that one conservation sum is a thin net. `xcheck.py` would catch it line by line.

---

## 1. The problem
> **In one line:** get the right bag of blood to the right patient before it expires, never give a dangerous group, never promise one bag to two patients, and waste as little as possible.
>
> **Picture:** a fridge of milk cartons with dates on them. You always take the carton with the **nearest date** first, or the old ones go sour at the back. Now imagine 8 kinds of milk, where some people can drink only some kinds, and 20 fridges in a town that can lend to each other if the walk is short.

Blood is given free by donors, it cannot be made, and it does not last. Hospitals in one city can have too little of one group while a bank 20 minutes away throws the same group away because it expired. A shared, live view of stock fixes much of that.

## 2. Key definitions
- **Unit (bag):** one donation or one component of it, with an id, a group, a component, the day it was collected and its **expiry day**. In the lab, a bag is usable while `day < expiry`.
- **Component:** whole blood is split into **red cells** (RBC, 42 days in the lab), **platelets** (PLT, 5 days) and plasma (frozen, not in the lab).
- **ABO group:** O, A, B or AB, from the A and B markers on red cells. **Rh:** + or −.
- **Compatible:** a donor group a patient can safely receive. Red cells: the donor must not have a marker the patient lacks.
- **Universal donor:** O- (no markers). **Universal recipient:** AB+.
- **FEFO:** first-expiry-first-out: issue the bag with the earliest expiry first. **LIFO:** last-in-first-out, the newest first (the bad policy in the lab).
- **Issue / allocation:** reserving bags for a request. **All-or-nothing:** a request is filled fully or not at all.
- **Transfer:** a bag issued to a request at a different bank.
- **Wastage:** bags that expired on the shelf, as a share of bags donated.
- **Crossmatch:** the lab test that mixes the donor's and patient's blood before a transfusion (from memory). The system reserves; the crossmatch confirms. The lab does not model it.

## 3. Step 1: requirements
**Functional:**
1. Register a donation: donor, bank, group, component, collected day, expiry. (Testing and release are a status on the bag.)
2. Search stock: "A+ red cells near hospital X" returns banks and counts, compatible groups included.
3. Request: hospital, group, component, units, emergency or routine. Answer: filled with these bag ids, or short.
4. Issue rules: compatible only, not expired, FEFO, own bank first then nearby banks by travel time, exact group first, O- only for O- patients or emergencies, all-or-nothing.
5. Expire bags daily (or at the exact hour), and record each one.
6. Reports: stock by group, near-expiry lists (to move bags before they go bad), wastage, shortages.

**Non-functional:**
- **Correctness above everything:** a wrong group can kill. Two patients must never be promised one bag.
- **Availability:** hospitals need answers at 3 a.m.; each bank must keep working if the national system is down (from memory, real banks keep local systems).
- **Freshness:** stock counts within seconds, because a bag issued in one place must disappear from search everywhere.
- **Audit:** every bag's whole life (vein to vein) kept for years.
- **Privacy:** donor and patient health data are protected; the public search shows counts, never names.
- **Scale:** small in traffic (section 4), large in rules.

## 4. Step 2: estimates
```java
// Estimates for System Design Day 125 (all inputs are my assumptions, stated in the lesson)
public class BloodEst {
    public static void main(String[] a) {
        long unitsYear = 13_000_000, centres = 4_000; double split = 0.7, compPerSplit = 3;
        System.out.println("1. Volume (one national network)");
        double day = unitsYear / 365.0;
        System.out.printf("  %,d donations a year = %,.0f a day = %.1f per centre a day%n", unitsYear, day, day / centres);
        double comps = unitsYear * (split * compPerSplit + (1 - split));
        System.out.printf("  %.0f%% split into %.0f components (red cells, plasma, platelets): %,.0f component bags a year, %,.0f a day%n", split * 100, compPerSplit, comps, comps / 365);
        System.out.println("2. Stock on the shelf (Little's law: stock = arrivals a day x days on the shelf)");
        double rbcDay = day, pltDay = day * split, plasmaDay = day * split;
        System.out.printf("  red cells: %,.0f a day x ~14 days = %,.0f bags; platelets: %,.0f a day x ~3 days = %,.0f; plasma: %,.0f a day x ~180 days = %,.0f%n", rbcDay, rbcDay * 14, pltDay, pltDay * 3, plasmaDay, plasmaDay * 180);
        double stock = rbcDay * 14 + pltDay * 3 + plasmaDay * 180;
        System.out.printf("  about %,.0f bags in stock; at 300 bytes a row that is %.0f MB: one database holds it in memory%n", stock, stock * 300 / 1e6);
        System.out.println("3. Records kept (every bag: donor, tests, movements, issue, transfusion)");
        double bytesPerBag = 2_000;
        System.out.printf("  %,.0f bags a year x %.0f KB of history = %.0f GB a year; 10 years: %.0f GB%n", comps, bytesPerBag / 1e3, comps * bytesPerBag / 1e9, comps * bytesPerBag * 10 / 1e9);
        System.out.println("4. Traffic");
        double searches = 1_000_000;
        System.out.printf("  %,.0f stock searches a day (public 'where is O- near me' + hospitals): %.0f/s average, %.0f/s at a 10x peak%n", searches, searches / 86400, searches * 10 / 86400);
        double issues = comps * 0.8 / 365;
        System.out.printf("  issues (writes that must not double-book a bag): %,.0f a day = %.1f/s average; even 50x is %.0f/s%n", issues, issues / 86400, issues * 50 / 86400);
        System.out.println("5. Waste: the number that matters");
        double pltWaste = 0.2;
        System.out.printf("  if %.0f%% of platelets expire: %,.0f bags a year thrown away; each 1%% of red cells saved = %,.0f bags a year%n", pltWaste * 100, pltDay * 365 * pltWaste, rbcDay * 365 * 0.01);
    }
}
```

Real output (JDK 21):

```text
1. Volume (one national network)
  13,000,000 donations a year = 35,616 a day = 8.9 per centre a day
  70% split into 3 components (red cells, plasma, platelets): 31,200,000 component bags a year, 85,479 a day
2. Stock on the shelf (Little's law: stock = arrivals a day x days on the shelf)
  red cells: 35,616 a day x ~14 days = 498,630 bags; platelets: 24,932 a day x ~3 days = 74,795; plasma: 24,932 a day x ~180 days = 4,487,671
  about 5,061,096 bags in stock; at 300 bytes a row that is 1518 MB: one database holds it in memory
3. Records kept (every bag: donor, tests, movements, issue, transfusion)
  31,200,000 bags a year x 2 KB of history = 62 GB a year; 10 years: 624 GB
4. Traffic
  1,000,000 stock searches a day (public 'where is O- near me' + hospitals): 12/s average, 116/s at a 10x peak
  issues (writes that must not double-book a bag): 68,384 a day = 0.8/s average; even 50x is 40/s
5. Waste: the number that matters
  if 20% of platelets expire: 1,820,000 bags a year thrown away; each 1% of red cells saved = 130,000 bags a year
```

**What the numbers say:**
- **Traffic is tiny:** 116 searches a second at a 10× peak, and issues under 1 a second on average. One relational database with a replica handles it. Do not shard for traffic.
- **Stock fits in memory:** about 5 million bags, about 1.5 GB as rows (mostly plasma, which lasts long).
- **History is modest:** 62 GB a year of bag histories.
- **Waste is the real number:** if 20% of platelets expire, that is 18 lakh bags a year thrown away. Every design choice below is judged by **short requests and waste**.

## 5. Step 3: the API
```text
POST /donations                     {donorId, bankId, group, component, collectedAt}        -> {unitId, expiresAt}
POST /units/{unitId}/release        (after tests pass; only released bags can be issued)
GET  /stock?group=A+&component=RBC&near=hospitalId&maxMinutes=60
                                    -> [{bankId, minutes, counts by donor group, earliest expiry}]
POST /requests                      {requestId (idempotency key), hospitalId, group, component, units, emergency}
                                    -> {status: FILLED, units:[{unitId, bankId, group, expiresAt}]} or {status: SHORT, found:n}
POST /units/{unitId}/transfused     {patientRef}        POST /units/{unitId}/returned   (unused, cold chain kept)
GET  /reports/wastage?from=&to=     GET /units/near-expiry?bankId=&days=2
```
- `requestId` makes the request **idempotent**: a retry after a timeout returns the same bags, not a second set.
- The search answer includes **compatible groups**, but the hospital asks for its patient's group; the server picks donor groups by the rules. Clients never choose "O- please" by themselves.

## 6. Step 4: the data model
- `unit(unit_id PK, bank_id, group, component, collected_at, expires_at, status, request_id NULL, version)`: status is TESTING, AVAILABLE, RESERVED, ISSUED, TRANSFUSED, EXPIRED or DISCARDED.
- **The key index:** `(bank_id, component, group, status, expires_at, unit_id)`. "Available A- red cells at bank 7, earliest first" is a range scan on it. This is FEFO as an index.
- `request(request_id PK, hospital_id, group, component, units, emergency, status, created_at)`.
- `unit_event(unit_id, at, type, from_status, to_status, actor)`: append-only history for audit.
- `bank(bank_id, location, ...)` and a precomputed `travel(bank_id, other_bank_id, minutes)` table: with thousands of banks, only pairs within the limit are kept.
- `donor(...)` with health data kept apart, and joined only by people allowed to.
- In the lab: `stock[bank][component × 8 + group]` is a `TreeSet<Unit>` sorted by (expiry, id): the same index in memory.

## 7. Step 5: the high-level design
```text
 Donation desk ─▶ Donation svc ─▶ (tests) ─▶ release ─┐
                                                      ▼
 Hospital app ─▶ API gateway ─▶ Request svc ──▶ Stock DB (primary) ──▶ replicas ─▶ Search svc ◀─ public portal
                                   │   one transaction:                   │
                                   │   pick bags FEFO, mark RESERVED      └─▶ change events ─▶ near-expiry alerts,
                                   ▼                                                           reports, wastage
                             Transport / courier                Expiry job (hourly): AVAILABLE and expires_at <= now -> EXPIRED
```
- **Search** reads replicas (a second stale is fine). **Issue** always goes to the primary in one transaction (section 10).
- **Each bank** can run on a local copy of its own stock if the network is down, and sync later (section 13).

## 8. Deep dive: the rules
**Compatibility as bits:** give each group 3 bits: A marker, B marker, Rh marker. O- = 000, AB+ = 111. A donor is allowed when the donor's markers are a subset of the patient's markers: `(donor & ~patient) == 0`. The lab's `compatible(r, d)` does this, and `slowCompatible` checks it from the table words. Both agree on 64 of 64 pairs, 27 allowed.

**The donor order (who to try first):**
1. **The exact group first.** Using the patient's own group keeps the "flexible" groups for others.
2. Then the other allowed groups, **O- last**, because O- is the only group an O- patient can take, and the only safe choice in an emergency when the group is unknown.
3. O- goes to a non-O- patient **only in an emergency**.

**FEFO:** within one bank and group, take the earliest expiry first. With 5-day platelets this is the difference between using a bag and throwing it away.

**Order of search:** own bank first (no transport), then nearby banks by (travel minutes, bank id), only within 60 minutes. Inside each bank, the donor order above.
- **A choice worth saying in an interview:** the lab goes **bank first, then group**. So a B+ patient at bank 0 got bank 0's O+ before bank 1's B+ (tiny world, day 1, request 7). The other order (group first, then bank) saves O+ but moves more bags. Neither is "right"; it is a trade-off between transport and keeping flexible groups.

**Each day, in this order:** expire, then add the day's donations, then serve requests: emergencies first, then by request id. All-or-nothing: if the plan is short, take nothing.

## 9. The simulation: a tiny world, the full world, ten planted bugs
```java
import java.io.*;
import java.util.*;

// System Design Day 125: a blood bank network. Units with expiry, ABO/Rh compatibility, FEFO, emergencies first, all-or-nothing allocation
// across banks within 60 minutes. A tiny traced world, the full world under 4 policies, checks from an independent ledger, 10 planted bugs.
public class BloodSim {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    static final String[] G = {"O-", "O+", "A-", "A+", "B-", "B+", "AB-", "AB+"};
    static final double[] SHARE = {1.0, 36, 0.6, 22, 0.9, 32, 0.5, 7};     // per cent of people (example numbers, from memory, rounded)
    static final int RBC = 0, PLT = 1; static final int[] LIFE = {42, 5};  // shelf life in days
    static final String[] COMP = {"RBC", "PLT"};
    // can a donor of group d give to a recipient of group r? ABO: the donor's antigens must be a subset of the recipient's; Rh: negative gives to both
    static boolean compatible(int r, int d) {
        int ra = r / 2, da = d / 2;                                          // 0 = O, 1 = A, 2 = B, 3 = AB (bits: A = 1, B = 2)
        boolean abo = (da & ~ra) == 0, rh = d % 2 == 0 || r % 2 == 1;
        return abo && rh;
    }
    // donor preference for each recipient: exact first, then same Rh, then the rest; O- last
    static final int[][] PREF = new int[8][], PREF_REVERSED = new int[8][];   // the second is the table read the wrong way round (a planted bug)
    static {
        for (int x = 0; x < 16; x++) {
            int r = x % 8; List<Integer> l = new ArrayList<>();
            for (int d = 7; d >= 0; d--) if (x < 8 ? compatible(r, d) : compatible(d, r)) l.add(d);
            final int rr = r; l.sort(Comparator.comparingInt((Integer d) -> d == rr ? 0 : 1).thenComparingInt(d -> d == 0 ? 1 : 0).thenComparingInt(d -> -d));
            (x < 8 ? PREF : PREF_REVERSED)[r] = l.stream().mapToInt(Integer::intValue).toArray();
        }
    }
    record Unit(int id, int bank, int group, int comp, int collected, int expiry) {}
    record Req(int id, int bank, int group, int comp, int units, boolean emergency, int day) {}
    record Bank(int x, int y) {}
    static int travel(Bank a, Bank b) { return 5 * (Math.abs(a.x - b.x) + Math.abs(a.y - b.y)); }

    enum Policy { FULL, LIFO, LOCAL_ONLY, O_NEG_FREE }
    static final class World {
        final List<Bank> banks; final List<List<Unit>> donations = new ArrayList<>(); final List<List<Req>> requests = new ArrayList<>();
        World(List<Bank> b) { banks = b; }
    }
    static int poisson(Random r, double mean) { double l = Math.exp(-mean), p = 1; int k = 0; do { k++; p *= r.nextDouble(); } while (p > l); return k - 1; }
    static int pick(Random r, double[] w) { double s = 0; for (double x : w) s += x; double u = r.nextDouble() * s; for (int i = 0; i < w.length; i++) { u -= w[i]; if (u < 0) return i; } return w.length - 1; }
    static World make(long seed, int nb, int days, double don, double req) {
        Random r = new Random(seed); List<Bank> banks = new ArrayList<>();
        for (int i = 0; i < nb; i++) banks.add(new Bank(r.nextInt(10), r.nextInt(10)));
        World w = new World(banks); int uid = 0, rid = 0;
        for (int day = 0; day < days; day++) {
            List<Unit> du = new ArrayList<>(); List<Req> dr = new ArrayList<>();
            for (int b = 0; b < nb; b++) {
                int n = poisson(r, don);
                for (int i = 0; i < n; i++) {
                    int g = pick(r, SHARE);
                    du.add(new Unit(uid++, b, g, RBC, day, day + LIFE[RBC]));
                    if (r.nextDouble() < 0.3) du.add(new Unit(uid++, b, g, PLT, day, day + (bug("PLATELET_42_DAYS") ? LIFE[RBC] : LIFE[PLT])));
                }
                int m = poisson(r, req * (b < Math.max(1, nb / 5) ? 3 : 1));     // the first fifth of the banks sit in big hospitals
                for (int i = 0; i < m; i++) dr.add(new Req(rid++, b, pick(r, SHARE), r.nextDouble() < 0.85 ? RBC : PLT, 1 + r.nextInt(4), r.nextDouble() < 0.1, day));
            }
            w.donations.add(du); w.requests.add(dr);
        }
        return w;
    }

    // ---------- the system ----------
    static final class Result { long expired, filled, shortReq, shortUnits, unitsUsed, transfers, oNegToOthers, oNegShortForONeg; final List<String> log = new ArrayList<>(); }
    static Result run(World w, Policy pol, boolean keepLog, StringBuilder trace) {
        int nb = w.banks.size(); Result res = new Result();
        Comparator<Unit> fefo = Comparator.comparingInt(Unit::expiry).thenComparingInt(Unit::id);
        List<List<TreeSet<Unit>>> stock = new ArrayList<>();                 // stock[bank][comp * 8 + group]
        for (int b = 0; b < nb; b++) { List<TreeSet<Unit>> l = new ArrayList<>(); for (int k = 0; k < 16; k++) l.add(new TreeSet<>(fefo)); stock.add(l); }
        List<List<Integer>> near = new ArrayList<>();
        for (int b = 0; b < nb; b++) {
            final int bb = b; List<Integer> l = new ArrayList<>(); l.add(b);
            if (pol != Policy.LOCAL_ONLY) {
                List<Integer> o = new ArrayList<>(); for (int c = 0; c < nb; c++) if (c != b && (bug("TRAVEL_LIMIT_IGNORED") || travel(w.banks.get(b), w.banks.get(c)) <= 60)) o.add(c);
                o.sort(Comparator.comparingInt((Integer c) -> travel(w.banks.get(bb), w.banks.get(c))).thenComparingInt(c -> c)); l.addAll(o);
            }
            near.add(l);
        }
        for (int day = 0; day < w.donations.size(); day++) {
            for (int b = 0; b < nb; b++) for (TreeSet<Unit> s : stock.get(b))     // 1. expire (a unit is usable while day < expiry)
                while (!s.isEmpty() && (bug("EXPIRED_USED") ? s.first().expiry() < day : s.first().expiry() <= day)) {
                    Unit u = s.pollFirst(); if (!bug("EXPIRE_NOT_LOGGED")) { res.expired++; if (keepLog) res.log.add("X " + u.id() + " " + day); }
                    if (trace != null) trace.append(String.format("  day %d: unit %d (%s %s, bank %d) expired%n", day, u.id(), G[u.group()], COMP[u.comp()], u.bank()));
                }
            for (Unit u : w.donations.get(day)) { stock.get(u.bank()).get(u.comp() * 8 + u.group()).add(u); if (trace != null) trace.append(String.format("  day %d: unit %d donated at bank %d: %s %s, usable until day %d%n", day, u.id(), u.bank(), G[u.group()], COMP[u.comp()], u.expiry() - 1)); }
            List<Req> rq = new ArrayList<>(w.requests.get(day));
            if (!bug("NO_EMERGENCY_FIRST")) rq.sort(Comparator.comparing((Req q) -> !q.emergency()).thenComparingInt(Req::id));
            for (Req q : rq) {
                List<Unit> plan = new ArrayList<>();
                outer:
                for (int b : near.get(q.bank())) for (int g : (bug("COMPAT_REVERSED") ? PREF_REVERSED : PREF)[q.group()]) {
                    if (g == 0 && q.group() != 0 && !q.emergency() && pol != Policy.O_NEG_FREE && !bug("O_NEG_FOR_ANYONE")) continue;   // O- kept for O- patients and emergencies
                    TreeSet<Unit> s = stock.get(b).get(q.comp() * 8 + g);
                    Iterator<Unit> it = pol == Policy.LIFO || bug("LIFO_PICK") ? s.descendingIterator() : s.iterator();
                    while (it.hasNext() && plan.size() < q.units()) plan.add(it.next());
                    if (plan.size() == q.units()) break outer;
                }
                boolean ok = plan.size() == q.units();
                if (ok || bug("PARTIAL_ALLOCATION")) for (Unit u : plan) { if (!bug("DOUBLE_ALLOCATE")) stock.get(u.bank()).get(u.comp() * 8 + u.group()).remove(u); }
                if (ok) { res.filled++; res.unitsUsed += plan.size(); for (Unit u : plan) { if (u.bank() != q.bank()) res.transfers++; if (u.group() == 0 && q.group() != 0) res.oNegToOthers++; } }
                else { res.shortReq++; res.shortUnits += q.units(); if (q.group() == 0) res.oNegShortForONeg++; if (bug("PARTIAL_ALLOCATION")) res.unitsUsed += plan.size(); }
                if (keepLog) { StringBuilder sb = new StringBuilder((ok ? "F " : "S ") + q.id()); if (ok || bug("PARTIAL_ALLOCATION")) for (Unit u : plan) sb.append(' ').append(u.id()); res.log.add(sb.toString()); }
                if (trace != null) trace.append(String.format("  day %d: request %d at bank %d, %s %s x%d%s -> %s%s%n", day, q.id(), q.bank(), G[q.group()], COMP[q.comp()], q.units(), q.emergency() ? " EMERGENCY" : "",
                    ok ? "FILLED with " : "SHORT (" + plan.size() + " found, nothing taken)", ok ? plan.stream().map(u -> u.id() + "(" + G[u.group()] + ", bank " + u.bank() + ", exp " + u.expiry() + ")").reduce((a, c) -> a + " " + c).orElse("") : ""));
            }
        }
        long left = 0; for (List<TreeSet<Unit>> l : stock) for (TreeSet<Unit> s : l) left += s.size();
        res.log.add("L " + left);
        return res;
    }

    // ---------- the checks: an independent ledger built from the events, then every log line checked against it ----------
    static long check(World w, Result r, Policy pol, boolean print) {
        Map<Integer, Unit> units = new HashMap<>(); for (List<Unit> l : w.donations) for (Unit u : l) units.put(u.id(), u);
        Map<Integer, Req> reqs = new HashMap<>(); for (List<Req> l : w.requests) for (Req q : l) reqs.put(q.id(), q);
        Set<Integer> gone = new HashSet<>(); long fails = 0, expired = 0, used = 0; String[] why = new String[1];
        Map<Integer, Integer> usedDay = new HashMap<>(); int lastDay = -1; boolean seenRoutine = false;
        for (String line : r.log) {
            String[] t = line.split(" "); String bad = null;
            if (t[0].equals("X")) { int id = Integer.parseInt(t[1]), day = Integer.parseInt(t[2]); Unit u = units.get(id); expired++;
                if (!gone.add(id)) bad = "unit " + id + " expired after it was gone";
                else if (day != u.expiry() && day > u.expiry()) bad = "unit " + id + " expired late"; }
            else if (t[0].equals("F") || t[0].equals("S")) {
                Req q = reqs.get(Integer.parseInt(t[1]));
                if (q.day() != lastDay) { lastDay = q.day(); seenRoutine = false; }
                if (!q.emergency()) seenRoutine = true; else if (seenRoutine) bad = "emergency " + q.id() + " after a routine request";
                if (t[0].equals("S") && t.length > 2) bad = "short request " + q.id() + " took units";
                if (t[0].equals("F") && t.length - 2 != q.units()) bad = "request " + q.id() + " got " + (t.length - 2) + " of " + q.units();
                for (int k = 2; k < t.length && bad == null; k++) {
                    Unit u = units.get(Integer.parseInt(t[k])); used++;
                    if (!gone.add(u.id())) bad = "unit " + u.id() + " used twice";
                    else if (!(u.collected() <= q.day() && q.day() < u.collected() + LIFE[u.comp()])) bad = "unit " + u.id() + " used outside its shelf life";
                    else if (u.comp() != q.comp()) bad = "wrong component";
                    else if (!slowCompatible(q.group(), u.group())) bad = "unit " + G[u.group()] + " given to " + G[q.group()];
                    else if (u.group() == 0 && q.group() != 0 && !q.emergency() && pol != Policy.O_NEG_FREE) bad = "O- to a routine " + G[q.group()] + " patient";
                    else if (u.bank() != q.bank() && (pol == Policy.LOCAL_ONLY || travel(w.banks.get(u.bank()), w.banks.get(q.bank())) > 60)) bad = "unit from too far";
                }
            }
            if (bad != null) { fails++; if (print && fails <= 5) System.out.println("  FAIL " + bad); }
        }
        long donated = units.size(), left = Long.parseLong(r.log.get(r.log.size() - 1).split(" ")[1]);
        if (donated != used + expired + left) { fails++; if (print) System.out.println("  FAIL conservation: donated " + donated + " != used " + used + " + expired " + expired + " + left " + left); }
        return fails;
    }
    static boolean slowCompatible(int r, int d) {                         // written from the table, not from bits
        String rg = G[r], dg = G[d]; String ra = rg.substring(0, rg.length() - 1), da = dg.substring(0, dg.length() - 1);
        boolean abo = da.equals("O") || da.equals(ra) || ra.equals("AB");
        return abo && (dg.endsWith("-") || rg.endsWith("+"));
    }
    // FEFO order inside each filled request: units from the same bank and group must come oldest-expiry first (the full FEFO replay is xcheck.py)
    static long fefoCheck(World w, Result r) {
        Map<Integer, Unit> units = new HashMap<>(); for (List<Unit> l : w.donations) for (Unit u : l) units.put(u.id(), u);
        long fails = 0;
        for (String line : r.log) if (line.startsWith("F ")) {
            String[] t = line.split(" ");
            for (int k = 3; k < t.length; k++) { Unit a = units.get(Integer.parseInt(t[k - 1])), b = units.get(Integer.parseInt(t[k]));
                if (a.bank() == b.bank() && a.group() == b.group() && a.expiry() > b.expiry()) fails++; }   // within one bank and group, expiries never go down
        }
        return fails;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. The compatibility table (recipient row, donor columns) and the donor preference ==");
        StringBuilder h = new StringBuilder("        "); for (String g : G) h.append(String.format("%-4s", g)); System.out.println(h);
        for (int rr = 0; rr < 8; rr++) { StringBuilder row = new StringBuilder(String.format("  %-5s ", G[rr])); for (int d = 0; d < 8; d++) row.append(String.format("%-4s", compatible(rr, d) ? "yes" : ".")); row.append(" pref:"); for (int d : PREF[rr]) row.append(' ').append(G[d]); System.out.println(row); }
        int agree = 0; for (int rr = 0; rr < 8; rr++) for (int d = 0; d < 8; d++) if (compatible(rr, d) == slowCompatible(rr, d)) agree++;
        System.out.println("bit rule = table rule on " + agree + " of 64 pairs; compatible pairs: " + Arrays.stream(PREF).mapToInt(a -> a.length).sum());

        System.out.println("\n== 2. A tiny world: 3 banks, 6 days, traced ==");
        World tiny = make(7, 3, 6, 1.2, 0.9); StringBuilder tr = new StringBuilder();
        Result rt = run(tiny, Policy.FULL, true, tr); System.out.print(tr);
        System.out.printf("banks at %s; travel 0-1 %d, 0-2 %d, 1-2 %d minutes; checks failed: %d, FEFO order failures: %d%n", tiny.banks, travel(tiny.banks.get(0), tiny.banks.get(1)), travel(tiny.banks.get(0), tiny.banks.get(2)), travel(tiny.banks.get(1), tiny.banks.get(2)), check(tiny, rt, Policy.FULL, true), fefoCheck(tiny, rt));

        System.out.println("\n== 3. The full world: 20 banks, 180 days, the same events under 4 policies ==");
        World full = make(125, 20, 180, 10, 2.5);
        long don = full.donations.stream().mapToLong(List::size).sum(), rbc = full.donations.stream().flatMap(List::stream).filter(u -> u.comp() == RBC).count();
        long nreq = full.requests.stream().mapToLong(List::size).sum(), dem = full.requests.stream().flatMap(List::stream).mapToLong(Req::units).sum();
        System.out.printf("donated %,d units (%,d red cells, %,d platelets); %,d requests for %,d units (%,d emergencies)%n", don, rbc, don - rbc, nreq, dem, full.requests.stream().flatMap(List::stream).filter(Req::emergency).count());
        System.out.println("  policy       filled  short  short%  expired  wasted%  RBC exp  PLT exp  transfers  O- to others  O- patients short  checks failed  FEFO order breaks");
        Result fullRes = null;
        for (Policy p : Policy.values()) {
            Result r = run(full, p, true, null); if (p == Policy.FULL) fullRes = r;
            Map<Integer, Unit> um = new HashMap<>(); for (List<Unit> l : full.donations) for (Unit u : l) um.put(u.id(), u);
            long rx = r.log.stream().filter(s -> s.startsWith("X ")).filter(s -> um.get(Integer.parseInt(s.split(" ")[1])).comp() == RBC).count();
            System.out.printf("  %-11s %7d %6d %6.2f%% %8d %7.2f%% %8d %8d %10d %13d %18d %14d %18d%n", p, r.filled, r.shortReq, 100.0 * r.shortReq / nreq, r.expired, 100.0 * r.expired / don, rx, r.expired - rx, r.transfers, r.oNegToOthers, r.oNegShortForONeg, check(full, r, p, true) + (p == Policy.LIFO ? 0 : fefoCheck(full, r)), fefoCheck(full, r));
        }

        System.out.println("\n== 4. Planted bugs (each must make a check fail, on the tiny world or the full one) ==");
        String[] bugs = {"COMPAT_REVERSED", "EXPIRED_USED", "DOUBLE_ALLOCATE", "LIFO_PICK", "NO_EMERGENCY_FIRST", "O_NEG_FOR_ANYONE", "PARTIAL_ALLOCATION", "TRAVEL_LIMIT_IGNORED", "EXPIRE_NOT_LOGGED", "PLATELET_42_DAYS"};
        int caught = 0;
        for (String bg : bugs) {
            BUG = bg; long n = 0;
            for (World wd : new World[] {make(7, 3, 6, 1.2, 0.9), make(125, 20, 180, 10, 2.5)}) { Result r = run(wd, Policy.FULL, true, null); n += check(wd, r, Policy.FULL, false) + fefoCheck(wd, r); }
            BUG = ""; if (n > 0) caught++; System.out.printf("  %-22s failed checks: %,d%s%n", bg, n, n > 0 ? "" : "  NOT CAUGHT");
        }
        System.out.println("caught " + caught + " of " + bugs.length);

        if (args.length > 0) try (PrintWriter pw = new PrintWriter(args[0])) {     // the dump: banks, events, and the FULL policy's log
            for (Bank b : full.banks) pw.println("B " + b.x() + " " + b.y());
            for (int d = 0; d < full.donations.size(); d++) { for (Unit u : full.donations.get(d)) pw.println("D " + u.id() + " " + u.bank() + " " + u.group() + " " + u.comp() + " " + u.collected() + " " + u.expiry());
                for (Req q : full.requests.get(d)) pw.println("R " + q.id() + " " + q.bank() + " " + q.group() + " " + q.comp() + " " + q.units() + " " + (q.emergency() ? 1 : 0) + " " + q.day()); }
            for (String s : fullRes.log) pw.println("LOG " + s);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. The compatibility table (recipient row, donor columns) and the donor preference ==
        O-  O+  A-  A+  B-  B+  AB- AB+ 
  O-    yes .   .   .   .   .   .   .    pref: O-
  O+    yes yes .   .   .   .   .   .    pref: O+ O-
  A-    yes .   yes .   .   .   .   .    pref: A- O-
  A+    yes yes yes yes .   .   .   .    pref: A+ A- O+ O-
  B-    yes .   .   .   yes .   .   .    pref: B- O-
  B+    yes yes .   .   yes yes .   .    pref: B+ B- O+ O-
  AB-   yes .   yes .   yes .   yes .    pref: AB- B- A- O-
  AB+   yes yes yes yes yes yes yes yes  pref: AB+ AB- B+ B- A+ A- O+ O-
bit rule = table rule on 64 of 64 pairs; compatible pairs: 27

== 2. A tiny world: 3 banks, 6 days, traced ==
  day 0: unit 0 donated at bank 0: O+ RBC, usable until day 41
  day 0: unit 1 donated at bank 0: O+ RBC, usable until day 41
  day 0: unit 2 donated at bank 1: B- RBC, usable until day 41
  day 0: unit 3 donated at bank 1: B- PLT, usable until day 4
  day 0: unit 4 donated at bank 1: B+ RBC, usable until day 41
  day 0: unit 5 donated at bank 2: O+ RBC, usable until day 41
  day 0: request 2 at bank 0, A+ RBC x3 EMERGENCY -> FILLED with 0(O+, bank 0, exp 42) 1(O+, bank 0, exp 42) 5(O+, bank 2, exp 42)
  day 0: request 0 at bank 0, A+ RBC x1 -> SHORT (0 found, nothing taken)
  day 0: request 1 at bank 0, B+ RBC x4 -> SHORT (2 found, nothing taken)
  day 0: request 3 at bank 0, O- RBC x4 -> SHORT (0 found, nothing taken)
  day 0: request 4 at bank 1, A+ PLT x2 -> SHORT (0 found, nothing taken)
  day 0: request 5 at bank 2, O+ PLT x2 -> SHORT (0 found, nothing taken)
  day 1: unit 6 donated at bank 0: O+ RBC, usable until day 42
  day 1: unit 7 donated at bank 1: B+ RBC, usable until day 42
  day 1: unit 8 donated at bank 1: B+ PLT, usable until day 5
  day 1: request 6 at bank 0, O+ RBC x2 -> SHORT (1 found, nothing taken)
  day 1: request 7 at bank 0, B+ RBC x2 -> FILLED with 6(O+, bank 0, exp 43) 4(B+, bank 1, exp 42)
  day 1: request 8 at bank 0, AB+ RBC x4 -> SHORT (2 found, nothing taken)
  day 1: request 9 at bank 2, O+ RBC x2 -> SHORT (0 found, nothing taken)
  day 1: request 10 at bank 2, A+ RBC x2 -> SHORT (0 found, nothing taken)
  day 2: unit 9 donated at bank 0: AB+ RBC, usable until day 43
  day 2: unit 10 donated at bank 1: AB+ RBC, usable until day 43
  day 2: unit 11 donated at bank 1: AB+ PLT, usable until day 6
  day 2: unit 12 donated at bank 2: O+ RBC, usable until day 43
  day 2: unit 13 donated at bank 2: O+ RBC, usable until day 43
  day 2: request 11 at bank 0, A+ RBC x4 -> SHORT (2 found, nothing taken)
  day 2: request 12 at bank 0, B+ RBC x1 -> FILLED with 7(B+, bank 1, exp 43)
  day 2: request 13 at bank 1, A+ RBC x2 -> FILLED with 12(O+, bank 2, exp 44) 13(O+, bank 2, exp 44)
  day 2: request 14 at bank 1, O+ RBC x1 -> SHORT (0 found, nothing taken)
  day 3: request 15 at bank 0, B+ RBC x4 EMERGENCY -> SHORT (1 found, nothing taken)
  day 3: request 20 at bank 2, B- PLT x3 EMERGENCY -> SHORT (1 found, nothing taken)
  day 3: request 16 at bank 0, B+ RBC x2 -> SHORT (1 found, nothing taken)
  day 3: request 17 at bank 0, B+ PLT x1 -> FILLED with 8(B+, bank 1, exp 6)
  day 3: request 18 at bank 1, O+ RBC x3 -> SHORT (0 found, nothing taken)
  day 3: request 19 at bank 1, O+ PLT x3 -> SHORT (0 found, nothing taken)
  day 4: unit 14 donated at bank 0: O+ RBC, usable until day 45
  day 4: unit 15 donated at bank 0: AB+ RBC, usable until day 45
  day 4: unit 16 donated at bank 0: A+ RBC, usable until day 45
  day 4: unit 17 donated at bank 1: O+ RBC, usable until day 45
  day 4: unit 18 donated at bank 1: A+ RBC, usable until day 45
  day 4: unit 19 donated at bank 1: A+ PLT, usable until day 8
  day 4: unit 20 donated at bank 2: O+ RBC, usable until day 45
  day 4: unit 21 donated at bank 2: B+ RBC, usable until day 45
  day 4: request 23 at bank 1, O+ RBC x3 EMERGENCY -> FILLED with 17(O+, bank 1, exp 46) 14(O+, bank 0, exp 46) 20(O+, bank 2, exp 46)
  day 4: request 21 at bank 0, B+ RBC x1 -> FILLED with 2(B-, bank 1, exp 42)
  day 4: request 22 at bank 0, B+ RBC x1 -> FILLED with 21(B+, bank 2, exp 46)
  day 5: unit 3 (B- PLT, bank 1) expired
  day 5: unit 22 donated at bank 0: O+ RBC, usable until day 46
  day 5: unit 23 donated at bank 1: B+ RBC, usable until day 46
  day 5: unit 24 donated at bank 1: O+ RBC, usable until day 46
  day 5: request 24 at bank 0, O+ RBC x3 -> SHORT (2 found, nothing taken)
  day 5: request 25 at bank 0, B+ RBC x2 -> FILLED with 22(O+, bank 0, exp 47) 23(B+, bank 1, exp 47)
  day 5: request 26 at bank 1, B+ RBC x1 -> FILLED with 24(O+, bank 1, exp 47)
  day 5: request 27 at bank 1, B+ RBC x3 -> SHORT (0 found, nothing taken)
  day 5: request 28 at bank 1, A+ RBC x2 -> FILLED with 18(A+, bank 1, exp 46) 16(A+, bank 0, exp 46)
banks at [Bank[x=6, y=4], Bank[x=5, y=4], Bank[x=0, y=4]]; travel 0-1 5, 0-2 30, 1-2 25 minutes; checks failed: 0, FEFO order failures: 0

== 3. The full world: 20 banks, 180 days, the same events under 4 policies ==
donated 47,051 units (36,056 red cells, 10,995 platelets); 12,674 requests for 31,833 units (1,241 emergencies)
  policy       filled  short  short%  expired  wasted%  RBC exp  PLT exp  transfers  O- to others  O- patients short  checks failed  FEFO order breaks
  FULL          12618     56   0.44%    10280   21.85%     4307     5973       7385            56                 12              0                  0
  LIFO          12615     59   0.47%    12685   26.96%     6696     5989       7762            56                 13              0               4611
  LOCAL_ONLY    10709   1965  15.50%    14057   29.88%     7199     6858          0            47                 75              0                  0
  O_NEG_FREE    12601     73   0.58%    10289   21.87%     4340     5949       7220           258                 55              0                  0

== 4. Planted bugs (each must make a check fail, on the tiny world or the full one) ==
  COMPAT_REVERSED        failed checks: 1,398
  EXPIRED_USED           failed checks: 11,851
  DOUBLE_ALLOCATE        failed checks: 20,671
  LIFO_PICK              failed checks: 4,611
  NO_EMERGENCY_FIRST     failed checks: 1,228
  O_NEG_FOR_ANYONE       failed checks: 201
  PARTIAL_ALLOCATION     failed checks: 41
  TRAVEL_LIMIT_IGNORED   failed checks: 10
  EXPIRE_NOT_LOGGED      failed checks: 2
  PLATELET_42_DAYS       failed checks: 1,637
caught 10 of 10
```

**The tiny world:** read a few lines to see every rule:
- Day 0, request 2 (an emergency) is served before request 0 although its id is higher.
- Request 1 (B+ × 4) found 2 bags and **took nothing**: all-or-nothing.
- Day 5: unit 3, a platelet bag from day 0, expires. It was never asked for in time.

**The full world (the same events under 4 policies):**
- **FULL** (sharing, FEFO, O- kept back): 0.44% of requests short, 21.85% of bags wasted. Red cells waste **11.9%** (4,307 of 36,056); platelets waste **54.3%** (5,973 of 10,995). In this world 30% of donations make a platelet bag but only 15% of requests ask for platelets, so platelets are over-made on purpose to show how fast 5-day stock goes bad.
- **LIFO** (newest first): 2,389 more red-cell bags expire (6,696 vs 4,307), and shortages hardly change (59 vs 56). Newest-first leaves old bags at the back to die. Platelets barely change (5,989 vs 5,973) because with 5 days there is little "back" to hide in.
- **LOCAL_ONLY** (no sharing): **15.50%** of requests short instead of 0.44%, and **more** waste (29.88%). One bank has too much of a group while another has too little. Sharing fixes both at once.
- **O_NEG_FREE** (O- to anyone): 258 O- bags went to other groups (56 under FULL, all emergencies), and **55 O- patients were short instead of 12**. Keeping O- back costs almost nothing for others (73 vs 56 short in total, mostly the O- patients themselves).

**The planted bugs:**
- `COMPAT_REVERSED` reads the table backwards, so an O- patient gets anything (1,398 failed checks).
- `EXPIRED_USED` uses `<` instead of `<=` when expiring: bags are kept, and issued, on their expiry day (11,851).
- `DOUBLE_ALLOCATE` forgets to remove issued bags: the same bag goes to two patients (20,671).
- `NO_EMERGENCY_FIRST` serves by id only (1,228). `PARTIAL_ALLOCATION` takes bags for requests it cannot fill (41).
- `PLATELET_42_DAYS` gives platelets the red-cell shelf life (1,637): the shelf-life check uses the table, not the bag's own stored expiry, so it catches a wrong expiry written at donation.

**The independent Python check** (run on the dump of the same full world):

```python
# Independent check for System Design Day 125: re-run the FULL policy on the dumped events with Python's own code and compare every log line
import sys, bisect
G = ['O-', 'O+', 'A-', 'A+', 'B-', 'B+', 'AB-', 'AB+']; LIFE = [42, 5]
def ok(r, d):                                                         # from the table: O gives to all, A to A/AB, B to B/AB, AB to AB; Rh- to both
    ra, da = G[r][:-1], G[d][:-1]
    return (da == 'O' or da == ra or ra == 'AB') and (G[d][-1] == '-' or G[r][-1] == '+')
def pref(r):                                                          # exact, then the others (O- last), higher group index first
    ds = [d for d in range(8) if ok(r, d)]
    return sorted(ds, key=lambda d: (d != r, d == 0, -d))
banks, donations, requests, log = [], {}, {}, []
for line in open(sys.argv[1]):
    t = line.split()
    if t[0] == 'B': banks.append((int(t[1]), int(t[2])))
    elif t[0] == 'D': u = tuple(map(int, t[1:])); donations.setdefault(u[4], []).append(u)
    elif t[0] == 'R': q = tuple(map(int, t[1:])); requests.setdefault(q[6], []).append(q)
    else: log.append(' '.join(t[1:]))
tr = lambda a, b: 5 * (abs(banks[a][0] - banks[b][0]) + abs(banks[a][1] - banks[b][1]))
near = [[b] + sorted((c for c in range(len(banks)) if c != b and tr(b, c) <= 60), key=lambda c: (tr(b, c), c)) for b in range(len(banks))]
stock = {}; out = []; days = max(donations) + 1
for day in range(days):
    for key in sorted(stock):                                         # expire everything with expiry <= day
        s = stock[key]
        while s and s[0][0] <= day: e, uid = s.pop(0); out.append(f'X {uid} {day}')
    for (uid, b, g, c, col, exp) in donations.get(day, []): bisect.insort(stock.setdefault((b, c, g), []), (exp, uid))
    for (rid, b, g, c, n, em, d) in sorted(requests.get(day, []), key=lambda q: (not q[5], q[0])):
        plan = []
        for bb in near[b]:
            for dg in pref(g):
                if dg == 0 and g != 0 and not em: continue
                for item in stock.get((bb, c, dg), []):
                    if len(plan) == n: break
                    plan.append((bb, c, dg, item))
                if len(plan) == n: break
            if len(plan) == n: break
        if len(plan) == n:
            for (bb, c2, dg, item) in plan: stock[(bb, c2, dg)].remove(item)
            out.append('F ' + str(rid) + ''.join(f' {item[1]}' for *_, item in plan))
        else: out.append(f'S {rid}')
out.append(f'L {sum(len(s) for s in stock.values())}')
# Java expires bank by bank, component by component, group by group; compare expiry lines as a set per day, the rest in order
def norm(lines):
    xs = sorted(l for l in lines if l[0] == 'X'); rest = [l for l in lines if l[0] != 'X']; return xs, rest
jx, jr = norm(log); px, pr = norm(out)
dx = len(set(jx) ^ set(px)); dr = sum(a != b for a, b in zip(jr, pr)) + abs(len(jr) - len(pr))
print(f'expiry lines: {len(jx)} in Java, {len(px)} in Python, {dx} differ')
print(f'request decisions and the final stock: {len(jr)} lines, {dr} differ')
print('total differ:', dx + dr)
```

Real output:

```text
expiry lines: 10280 in Java, 10280 in Python, 0 differ
request decisions and the final stock: 12675 lines, 0 differ
total differ: 0
test of the test (100 request decisions changed in a copy): total differ: 100
```

## 10. Deep dive: never one bag for two patients
- **The danger:** two hospitals ask for the last A- bag at the same moment. Both read "1 available", both promise it.
- **The fix: claim in one transaction.** Pick the rows and change their status in one step:
  `SELECT unit_id FROM unit WHERE bank_id=? AND component=? AND group=? AND status='AVAILABLE' AND expires_at > now() ORDER BY expires_at, unit_id LIMIT ? FOR UPDATE SKIP LOCKED`, then `UPDATE ... SET status='RESERVED', request_id=?`. `SKIP LOCKED` lets two requests take **different** bags instead of waiting (from memory, PostgreSQL and MySQL 8 both have it).
- **All-or-nothing across banks:** collect the plan across banks inside one transaction (one database, so no distributed transaction). If the plan is short, roll back.
- **Reservations expire:** a RESERVED bag not picked up in, say, 4 hours goes back to AVAILABLE. This is the same "hold with a timeout" as seats in [System Design Day 27](day-27-ticket-booking.md) and checkout holds in [System Design Day 114](day-114-dark-store-stock-and-checkout-holds.md).
- **Idempotency:** `requestId` is the primary key of `request`. A retry finds the row and returns the same bags.
- The lab's `DOUBLE_ALLOCATE` bug failed 20,671 checks: every later request could take an already-issued bag.

## 11. Deep dive: expiry, FEFO and waste
- **Expire by query, not by memory:** a bag is usable while `now < expires_at`. Searches and issues **filter on `expires_at`** as well as on status, so a slow expiry job can never let an expired bag out. The job only tidies status and records the waste.
- **The off-by-one:** "expires on day 42" must mean one rule everywhere. The lab says usable while `day < expiry`, so the bag is gone **on** the expiry day. `EXPIRED_USED` (`<` instead of `<=`) failed 11,851 checks.
- **Near-expiry moves:** a daily list of bags expiring in 1–2 days. Offer them first to the nearby banks with demand (a "push" before they go bad). FEFO across banks, not only inside one.
- **Platelets are the hard case:** 5 days, so collect to demand. The lab's 54% platelet waste is what over-collecting looks like.
- **Do not reward hoarding:** each bank keeping a big safety stock of every group means more expiry. A shared view lets each bank keep less.

## 12. Deep dive: finding blood nearby
- **Precompute pairs:** banks do not move. Keep `travel(bank, other, minutes)` only for pairs within the limit (with thousands of banks and a 60-minute limit, each bank has tens of neighbours, not thousands).
- **Real travel time, not straight-line distance:** traffic and roads matter; refresh the table from a maps service now and then. The lab uses grid steps × 5 minutes.
- **Search:** for a hospital, read its neighbour list, then one indexed count per (bank, allowed group). Results cached for a few seconds. For moving users ("near me"), the grid or geohash search of [System Design Day 25](day-25-proximity-service.md) finds the banks first.
- **Test the limit:** the lab's first map never had a pair farther than 54 minutes, so the 60-minute rule did nothing and its bug went unnoticed. Always make sure some data lies beyond each limit.

## 13. Failures
- **The national system is down:** each bank keeps a local copy of its own stock and keeps issuing locally. It cannot promise other banks' bags. On reconnect it sends its events (append-only, with ids, so they apply once).
- **A bag is found damaged or a test comes back positive after release:** mark it DISCARDED, find who received bags from the same donation via `unit_event`, and alert (a "lookback", from memory).
- **A reservation is never picked up:** the hold timeout returns it.
- **Two banks report the same bag id:** ids carry the bank code, so they are unique by construction.
- **Clock problems:** expiry compares against the database's clock, one clock for everyone.
- **A wrong group entered at donation:** nothing in software can find it alone; that is why the crossmatch exists. The system can flag a donor whose group differs from earlier donations.

## 14. Java built-ins used today, explained
- **`TreeSet<Unit>` with `Comparator.comparingInt(Unit::expiry).thenComparingInt(Unit::id)`:** a sorted set; `first()`/`pollFirst()` give the earliest expiry. The id tie-break matters: a `TreeSet` treats two items that compare equal as **the same** item and drops the second, so two bags with the same expiry would vanish without it.
- **`descendingIterator()`:** walks the set from newest expiry down; that one call is the whole LIFO policy.
- **`Iterator` + labelled `break outer`:** stop all the nested loops (banks, groups, bags) as soon as the plan is full.
- **`List.sort(Comparator.comparing((Req q) -> !q.emergency()).thenComparingInt(Req::id))`:** `false` sorts before `true`, so `!emergency` puts emergencies first.
- **Bit operations:** `(d & ~r) == 0` is "every bit of d is also in r".
- **`record`:** `Unit`, `Req` and `Bank` are records: fields, `equals`, `hashCode` and `toString` for free.

## 15. Common mistakes
1. **Reading the table the wrong way round** (donor vs recipient). Name the arguments `recipient, donor` and test O- recipient → only O-.
2. **Expiry off by one.** Pick "usable while now < expires_at" and use it in every query.
3. **Read, then write** without a lock or a conditional update: two patients, one bag.
4. **Newest first** (or "any order"): old bags die at the back.
5. **Giving O- freely** because it is "universal": O- patients then go short.
6. **Partial issues** nobody asked for: a request for 4 units gets 2 and the 2 are stuck.
7. **A `TreeSet` without a tie-break:** bags with the same expiry silently disappear.
8. **Searching all banks in the country** instead of nearby ones: the bag arrives too late.
9. **Showing donor details in the public search.**
10. **A limit or rule that the test data never reaches:** it looks tested but is not (the lab's first map).

## 16. Every-corner checklist
- [ ] The compatibility table matches on all 64 pairs, written two different ways.
- [ ] Usable while `now < expires_at`, in search, issue and expiry alike.
- [ ] FEFO index on (bank, component, group, status, expires_at, id).
- [ ] Exact group first, O- last, O- to others only in emergencies.
- [ ] Emergencies before routine; all-or-nothing; idempotent request ids.
- [ ] Claim in one transaction (`FOR UPDATE SKIP LOCKED` or a conditional update); reservations time out.
- [ ] Nearby = real minutes within a limit, and the test data has pairs beyond the limit.
- [ ] Conservation: donated = used + expired + discarded + on the shelf, per bank, every day.
- [ ] Near-expiry list and push to neighbours.
- [ ] Each bank works offline for its own stock.
- [ ] Full bag history kept; donor data separate.

## 17. Interview questions with answers
1. **Who can give to whom?** Red cells: the donor must not have a marker (A, B, Rh) the patient lacks. O- gives to all, AB+ takes from all.
2. **Why FEFO?** Bags expire. Earliest-first uses them before they go bad. In the lab, LIFO threw away 2,389 more red-cell bags.
3. **Why share between banks?** Shortages and surpluses happen at different banks at the same time. In the lab, sharing cut short requests from 15.50% to 0.44% and also cut waste.
4. **How do you stop double issue?** Pick and reserve in one transaction with row locks (`SKIP LOCKED`), plus idempotent request ids.
5. **Why not give O- to anyone?** O- patients can take only O-. In the lab, O- patients short went from 12 to 55.
6. **How do you expire bags?** By filtering on `expires_at` in every query; a job tidies status and records the waste.
7. **What scale is this?** Small: about 1 issue a second and 116 searches a second at peak. One database with replicas.
8. **What is the hardest number?** Platelet waste: 5-day shelf life.
9. **What if the network is down?** Each bank issues from its own local stock and syncs later.
10. **How do you search nearby?** Precomputed neighbour lists by travel minutes, then indexed counts per allowed group.

## 18. Scenario-based questions
1. **"A trauma patient arrives, group unknown."** Emergency request for O- red cells (O- is allowed for emergencies); the system serves it before routine requests.
2. **"Bank X throws away 30% of its platelets."** Check its collection against its demand, push near-expiry platelets to neighbours, collect platelets to order.
3. **"Two hospitals got the same bag id."** The issue step is not atomic. Look for a read-then-write without a lock; add `FOR UPDATE SKIP LOCKED` or a conditional `UPDATE ... WHERE status='AVAILABLE'` and check the row count.
4. **"Rural hospitals keep running short."** Raise their travel limit or add scheduled transport runs; measure with the simulation before changing the rule.
5. **"Add plasma."** A third component with a long shelf life and its own (reversed) compatibility table, which is why the rule must be per component.

## 19. Practice tasks and quick revision
**Practice:** [day-125-practice-problems.md](day-125-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Related:** stock with holds in [System Design Day 114](day-114-dark-store-stock-and-checkout-holds.md); holds with timeouts in [System Design Day 27](day-27-ticket-booking.md); nearby search in [System Design Day 25](day-25-proximity-service.md); a FEFO practice problem in [Low-Level Design Day 33's practice](../low-level-design/day-33-practice-problems.md).

**Tasks:**
1. Try "group first, then bank" and compare transfers and O+ use with the lab's "bank first".
2. Add near-expiry pushes: each day, move bags with 1 day left to the neighbour with the most demand for that group, and measure waste.
3. Add plasma with its reversed table and a 365-day shelf life.

**Quick revision:**
- Allowed if `(donor & ~patient) == 0` with bits A, B, Rh; 27 of 64 pairs.
- Each day: expire, add donations, serve emergencies first, then routine; all-or-nothing.
- Own bank first, then neighbours within the limit by minutes; exact group first, O- last and only for emergencies.
- FEFO = an index on expiry. Claim in one transaction. Usable while now < expiry.

