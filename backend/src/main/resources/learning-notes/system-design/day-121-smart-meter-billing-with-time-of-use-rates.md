# System Design Day 121: Smart Electricity Meter Billing with Time-of-Use Rates, Lost and Late Readings, like the smart meters TANGEDCO, Tata Power or BESCOM are rolling out

**Goal:**
- Design the system end to end: **meters** send their register every 30 minutes over a patchy network (some readings lost, some late by days, some twice); a **head-end** collects them; the **billing service** turns them into energy per half hour, per rate class and per cycle; a **bill run** closes each 30-day cycle 72 hours after it ends; late readings produce **revised bills**.
- Understand the core idea: a meter sends its **running total** (the register), not "energy in the last half hour". So a lost reading costs nothing in the **total**: the next reading still knows it. Only the **split** of that energy between half hours (and so between cheap and expensive hours) has to be estimated. The program checks this on 4.3 million readings: the billed total equals the true total for **every** meter, while the split moves bills by at most ₹32.61 in the messy world.
- Know the trade-offs: send totals vs deltas; estimate gaps evenly vs from a usage profile; close a cycle on time vs wait for stragglers; revise old bills vs carry differences forward; one bill run on the 1st vs staggered cycles.
- Know the numbers: 250,000,000 meters, **12 billion readings a day** (138,888 a second, 416,666 a second in the half-hour burst), 192 GB a day raw or 24 GB compressed, 8.3 million bills a day when staggered.
- Ready for: "Design smart-meter billing", "What if a meter is offline for a week?", "How do you bill time-of-use rates when readings are missing?", "A reading arrives after the bill went out: what now?", "What happens when the register rolls over?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- No real utility, meter or tariff was involved:
  - The rules (30-minute readings, a register in Wh that wraps at 100,000 kWh, peak 06–10 and 18–22, night 22–06, the slabs, the ₹60 fixed charge, ₹1.20/kWh peak surcharge, ₹0.80/kWh night rebate capped at the energy charge, close 72 hours after the cycle, revise old cycles) are **my own example rules**. The slabs only loosely resemble Indian domestic tariffs, **from memory**. What I say about real meters (DLMS/COSEM, head-end systems, RF mesh, NB-IoT), the RDSS scheme and real utilities is **from memory**, not checked on the box.
  - The sizes in the estimates (250 million meters, 16 bytes a reading, 2 bytes compressed, a 10-minute report window) are my assumptions.
- `MtrEst` and `MtrSim` print the same output every run: the same md5 on 6 runs (`473bace5` and `2cf3251a`), and the pasted outputs are a 7th run.
- **The simulation (`MtrSim`), with its checks:** 500 meters × 90 days × 48 readings = **2,160,000 readings per world**, with four kinds of home (small, medium, an AC at night, and a locked or tiny home), 3–10% of registers starting just below the wrap, in two worlds:
  - **Normal:** 0.3% of readings lost, 95% arrive within 5 minutes, 4% within 6 hours, 1% up to about 3 days late; 1% sent twice; 10% of meters go offline once (6 hours to 4 days) and send their backlog when they reconnect, and 1% of those outages lose the backlog.
  - **Messy:** 3% lost, 70% / 20% / 10% (up to about 6 days late), 8% sent twice, 40% of meters have an outage up to 7 days, 15% of those lose the backlog.
  - **The checks:** at each of 4 closing times (3 bill runs and a final settlement) the service's running energy totals for every meter and cycle must equal a **truth** recomputed from scratch from the readings that have arrived, using different code (Java's `LocalDateTime` for the rate class, its own slab code); every cycle's money (bill plus revisions) must equal the truth's rate of that energy; every half hour that has readings on both sides must equal the true Wh; and each meter's billed total must equal its true total up to its last reading.
  - **An independent check:** `xcheck.py` reads the dumped readings and every bill line, and rebuilds all 3,437 bill lines in Python (section 9).
  - **10 planted bugs** must each fail a check.
- **What I changed after a run:**
  - The first version kept each meter's readings in a `TreeMap<Integer, Long>`, and a run took 65 s (all the boxing and tree lookups, times 22 runs). I switched to a plain array indexed by the interval number, with "find the previous received reading" as a short scan; the results were identical and a run takes about 7 s.
  - The first run **missed** the planted bug `NO_REBATE_CAP` in both worlds: no home was small enough for the night rebate to exceed its energy charge. I added the fourth kind of home (a locked or tiny one), which is also realistic; now the bug is caught (1,134 and 999 cycles). The numbers in this note are from the new worlds.
  - `xcheck.py` first compared bill lines in file order and reported 1,498 differences: Python built them meter by meter, Java close by close. It now sorts both the same way; 0 differ.
  - **Kept as found:** `NO_REVISION` is caught only in the messy world (878). In the normal world, no closed cycle ever needed a revision, so the bug can't show there.

---

## 1. The problem
Meena in Chennai has a new smart meter. Her bill says 312 kWh for September, ₹1,002. But the meter was offline for two days when the mobile tower near her flat was down, and 96 readings arrived only on 3 October. Did she pay for energy she didn't use? Did the board lose money? Was her evening AC billed at the peak rate or the night rate?

**The job:** bill every home exactly for the energy it used, at the right rate for **when** it used it, even when readings are lost, late or duplicated; close each bill on time; fix it fairly when late data arrives; and do it for 250 million meters.

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Register** | the meter's running total of energy, like a car's odometer; here in Wh (watt-hours), wrapping at 100,000 kWh |
| **Wh / kWh** | watt-hour / kilowatt-hour (1 kWh = 1,000 Wh = one "unit" on an Indian bill) |
| **Reading** | `(meterId, interval k, register)`: the register at the end of half hour k |
| **Interval** | one half hour, numbered from the start of the period (48 a day) |
| **Measured interval** | a half hour with readings at both its start and its end: its energy is known exactly |
| **Gap / span** | the half hours between two received readings; the total in the span is known, the split is estimated |
| **Time-of-use (TOU) rate** | a price that depends on the time of day: here peak (06–10, 18–22), night (22–06) and normal |
| **Slab** | a price band on the total for the cycle: the first 100 kWh at one price, the next 100 at another, … |
| **Cycle** | the period one bill covers: here 30 days |
| **Grace period** | how long after a cycle ends the bill run waits for late readings: here 72 hours |
| **Revised bill / revision** | an extra line on a later bill that corrects an old cycle after late readings changed its energy |
| **Head-end system (HES)** | the system that talks to the meters and collects readings (from memory, the usual industry name) |
| **MDM** | meter data management: stores, checks and estimates the readings before billing (from memory, the usual name) |
| **Rollover / wrap** | the register passing its largest value and starting again at 0 |
| **Store and forward** | the meter keeps readings it couldn't send and sends them when the link returns |

## 3. Step 1: requirements
**Functional:**
- Collect a reading every 30 minutes from every meter; accept late readings (days late) and duplicates.
- Compute energy per half hour, per rate class and per cycle; bill each cycle with slabs and time-of-use rates.
- Close each cycle 72 hours after it ends and send the bill; if later readings change the cycle, add a revision to the next bill.
- Show customers their usage by half hour, marking estimated half hours.
- Handle register wrap, meter outages, and meters whose backlog is lost.

**Non-functional:**
- 250 million meters; ingest bursts of over 400,000 readings a second.
- Money must be exact and explainable: the sum of all lines for a cycle always equals the rate of that cycle's current energy.
- Idempotent: a reading sent twice, or a bill run that crashes and reruns, changes nothing.
- Readings kept for years (disputes, audits, regulators).

**Out of scope:** prepaid meters and disconnection, net metering for rooftop solar (energy flowing back), meter firmware updates (Day 103), payments.

## 4. Step 2: estimates

```java
// MtrEst: back-of-the-envelope numbers for a national smart-meter billing system (my assumptions, printed with every result)
public class MtrEst {
    static void p(String f, Object... a) { System.out.println(String.format(f, a)); }
    public static void main(String[] x) {
        long meters = 250_000_000L, perDay = 48;                       // one reading every 30 minutes
        long readings = meters * perDay;
        p("readings: %,d meters x %d a day = %,d a day = %,d a second on average", meters, perDay, readings, readings / 86_400);
        p("burst: every meter reports for the same half hour; spread over a 10-minute window = %,d a second (%.1fx the average)", meters / 600, (meters / 600.0) / (readings / 86_400.0));
        long row = 16;                                                  // meter id 8 B + interval 4 B + register 4 B
        p("storage: %d B a reading = %,d GB a day = %,.1f TB a year raw; at about 2 B a reading (register deltas compressed) = %,d GB a day, %,.1f TB a year",
            row, readings * row / 1_000_000_000L, readings * row * 365 / 1e12, readings * 2 / 1_000_000_000L, readings * 2 * 365 / 1e12);
        p("billing: %,d bills a month; staggered over 30 days = %,d a day (%,d a second over 8 working hours)", meters, meters / 30, meters / 30 / (8 * 3600));
        p("billing all on the 1st: %,d bills in 24 h = %,d a second, each reading %,d intervals = %,d interval rows a second", meters, meters / 86_400, 30 * perDay, meters / 86_400 * 30 * perDay);
        long out = 10_000_000L, hours = 4;
        p("outage backlog: %,d meters offline for %d h hold %,d readings; sent within 30 minutes of the link returning = %,d extra a second", out, hours, out * hours * 2, out * hours * 2 / 1800);
        p("register wrap at 100,000 kWh: a home using 3,000 kWh a year wraps every %.0f years; a factory using 1,000,000 kWh a year every %.1f days", 100_000.0 / 3_000, 100_000.0 / 1_000_000 * 365);
        long gapWh = 8 * 150;
        p("a 4-hour gap of 150 Wh per half hour = %,d Wh known exactly in total; only its split between rate classes is estimated", gapWh);
        p("worst split error for that gap if it straddles 06:00 (night -> peak): all %,d Wh in the wrong class = Rs %.2f (Rs 1.20 + Rs 0.80 per kWh)", gapWh, gapWh * 2.0 / 1000);
    }
}
```

Real output (JDK 21):

```text
readings: 250,000,000 meters x 48 a day = 12,000,000,000 a day = 138,888 a second on average
burst: every meter reports for the same half hour; spread over a 10-minute window = 416,666 a second (3.0x the average)
storage: 16 B a reading = 192 GB a day = 70.1 TB a year raw; at about 2 B a reading (register deltas compressed) = 24 GB a day, 8.8 TB a year
billing: 250,000,000 bills a month; staggered over 30 days = 8,333,333 a day (289 a second over 8 working hours)
billing all on the 1st: 250,000,000 bills in 24 h = 2,893 a second, each reading 1,440 intervals = 4,165,920 interval rows a second
outage backlog: 10,000,000 meters offline for 4 h hold 80,000,000 readings; sent within 30 minutes of the link returning = 44,444 extra a second
register wrap at 100,000 kWh: a home using 3,000 kWh a year wraps every 33 years; a factory using 1,000,000 kWh a year every 36.5 days
a 4-hour gap of 150 Wh per half hour = 1,200 Wh known exactly in total; only its split between rate classes is estimated
worst split error for that gap if it straddles 06:00 (night -> peak): all 1,200 Wh in the wrong class = Rs 2.40 (Rs 1.20 + Rs 0.80 per kWh)
```

- **Ingest is the big number:** 12 billion small writes a day. It needs a write-optimised store partitioned by meter id (a time-series or wide-column store; from memory, utilities use both), not one SQL table.
- **The burst comes from the clock:** every meter reads at :00 and :30. Spreading the **sending** over a 10-minute window (each meter adds its own fixed delay) cuts the peak to about 3× the average; the reading's timestamp stays :00.
- **Stagger billing:** 250 million bills on the 1st would be 4.2 million interval rows a second; 30 billing groups of about 8.3 million each spread that over the month.
- **An outage backlog is a smaller burst** (44,444 extra a second for a 10-million-meter outage) if meters wait a random time before sending it.
- **Wrap is real for big customers:** a factory can wrap a 100,000 kWh register every 36.5 days, so the delta must be taken modulo the register size.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `POST /readings` (batch) | head-end | `[{meterId, interval, register}]`; a repeat is a no-op (the key is `(meterId, interval)`) |
| `GET /meters/{id}/usage?from=&to=` | app / portal | energy per half hour, each marked `measured` or `estimated` |
| `POST /internal/bill-run?group=&cycle=` | scheduler | close the cycle for one billing group; safe to rerun |
| `GET /accounts/{id}/bills` | app | bills with their lines: the cycle's charge and any revisions of older cycles |

- **The meter sends the register, never "energy since last time".** A delta lost in transit is gone forever; a register lost in transit is recovered from the next one.
- **The interval number, not the arrival time,** says which half hour a reading belongs to. Arrival time only matters for "was it in before the bill run?".

## 6. Step 4: the data model
- **readings:** key `(meter_id, interval)` → `register`, `received_at`. Partitioned by `meter_id`, clustered by `interval`, so one meter's month is one range scan. Insert-if-absent makes duplicates harmless.
- **interval_energy** (derived, can be rebuilt): `(meter_id, interval)` → `wh`, `measured` (bool). Rewritten for a span whenever a reading arrives inside it.
- **cycle_totals:** `(meter_id, cycle)` → Wh per rate class, updated by the same transaction that rewrites a span (subtract the old estimates, add the new).
- **bill_lines:** `(account, bill_run, cycle)` → `amount`, with a unique key per (account, bill run, cycle) so a rerun can't add a line twice.
- **cycle_charged:** `(meter_id, cycle)` → paise charged so far (the sum of its bill lines).
- **tariffs:** versioned rate tables with validity dates, so an old cycle is always re-rated with **its** tariff.

## 7. Step 5: the high-level design
```text
 meters --(RF mesh / cellular, every 30 min, store and forward)--> [head-end] --batches--> [ingest] --(meterId, k) insert-if-absent--> readings
 ingest --new reading k--> [energy service]: find the received readings before and after k; re-spread the span(s); update interval_energy and cycle_totals
 scheduler (per billing group, cycle end + 72 h) --> [bill run]: for each meter, charge = rate(cycle_totals) - charged; revise closed cycles: rate(now) - charged
 bill run --> bill_lines --> [bill printer / app / SMS]
```
- **Partition everything by meter id:** a meter's readings, energy, totals and charges live on one shard, so a reading's update is one local transaction.
- **The energy service is incremental, the truth is not:** cycle totals are kept up to date reading by reading, but they must always equal what you'd get by recomputing from the stored readings. A nightly job (and the simulation, every close) checks that.
- **Bill runs are idempotent:** the amount is always "what this cycle should cost now − what was charged", so a rerun computes 0 for anything already billed.

## 8. Deep dive: the rules
**A reading `(k, register)` arrives:**
1. If `(meter, k)` is already stored: ignore it (the readings are a set).
2. Find `a`, the received reading before `k` (the install reading counts as interval −1), and `b`, the received reading after `k` if there is one.
3. If `b` exists, the span `(a, b]` had been estimated: **subtract** its old estimates from the cycle totals.
4. Store the reading, then spread `(a, k]` and, if `b` exists, `(k, b]`.

**Spreading a span `(a, b]`:** `d = floorMod(reg[b] − reg[a], 100,000,000)` (the wrap), `n = b − a`; each half hour gets `d / n` Wh, and the **first** `d % n` get one more. So the span's total is exact, and `n = 1` (a measured half hour) gets exactly its energy.

**Rate class of half hour `i`:** by its IST start time: peak 06:00–10:00 and 18:00–22:00, night 22:00–06:00, otherwise normal. Each half hour goes to the cycle it lies in, even if its span crosses a cycle boundary.

**The rate of one cycle (paise):** `6,000 + round((slabs(total) + 120 × peakWh − min(80 × nightWh, slabs(total))) / 1,000)`, where `slabs` charges 0, 235, 470, 630 and 840 paise per kWh for the bands up to 100, 200, 400, 500 kWh and above, counted in milli-paise so nothing is rounded until the end.

**Bill run for cycle `c`** (at its end + 72 h): line = `rate(totals[c]) − charged[c]`; then for every older closed cycle, a revision line if `rate(totals) − charged ≠ 0`. A final settlement does the same for everything.

**Why the totals are exact:** consecutive spans share their end readings, so the sum over all spans telescopes to `reg[last] − reg[install]` (mod the wrap). No reading loss changes that; it only changes how the sum is divided between half hours.

## 9. The simulation: two worlds and ten planted bugs

```java
import java.io.*; import java.time.*; import java.util.*;

// MtrSim: smart-meter billing with time-of-use rates, lost / late / duplicate readings and revised bills, checked against a from-scratch truth
public class MtrSim {
    static final long MOD = 100_000_000L;                 // the register counts Wh and wraps at 100,000 kWh
    static final int DAY = 48, CYC = 30 * DAY, NCYC = 3, NK = NCYC * CYC;   // intervals of 30 minutes; 3 cycles of 30 days
    static final String[] BUGS = {"", "NO_ROLLOVER", "REMAINDER_LOST", "ESTIMATE_AT_LAST", "STALE_SUBTRACT", "BOUNDARY_TO_END",
        "TOU_UTC", "PEAK_END_INCLUSIVE", "SLAB_PER_CLASS", "NO_REBATE_CAP", "NO_REVISION"};
    static int bug = 0; static boolean is(String b) { return BUGS[bug].equals(b); }

    // ---------- the service's rules ----------
    static int cls(int i) {                                // 0 normal, 1 peak (06-10, 18-22), 2 night (22-06), by IST start of the interval
        int m = Math.floorMod(i * 30 - (is("TOU_UTC") ? 330 : 0), 1440), h = m / 60;
        if ((h >= 6 && h < 10) || (h >= 18 && h < 22) || (is("PEAK_END_INCLUSIVE") && (h == 10 || h == 22))) return 1;
        return h >= 22 || h < 6 ? 2 : 0;
    }
    static final long[] SLAB_TOP = {100_000, 200_000, 400_000, 500_000, Long.MAX_VALUE}; static final long[] SLAB_P = {0, 235, 470, 630, 840};
    static long slab(long wh) { long mp = 0, lo = 0; for (int s = 0; s < 5 && wh > lo; s++) { mp += (Math.min(wh, SLAB_TOP[s]) - lo) * SLAB_P[s]; lo = SLAB_TOP[s]; } return mp; }
    static long rate(long[] e) {                           // paise for one cycle: fixed 60 rupees + slabs on the total + peak surcharge - night rebate (capped)
        long energy = is("SLAB_PER_CLASS") ? slab(e[0]) + slab(e[1]) + slab(e[2]) : slab(e[0] + e[1] + e[2]);
        long rebate = e[2] * 80; if (!is("NO_REBATE_CAP")) rebate = Math.min(rebate, energy);
        return 6000 + (energy + e[1] * 120 - rebate + 500) / 1000;
    }
    static final class Meter {                             // reg[k + 1] = register at the end of interval k (reg[0] = the install reading), -1 = not received
        final long[] reg = new long[NK + 1]; final long[] est = new long[NK]; final long[][] sum = new long[NCYC][3];
        final long[] charged = new long[NCYC]; final boolean[] closed = new boolean[NCYC]; int last = -1;
        Meter(long r0) { Arrays.fill(reg, -1); reg[0] = r0; }
        boolean has(int k) { return reg[k + 1] >= 0; }
        void add(int i, long e, int end) { int c = (is("BOUNDARY_TO_END") ? Math.min(end, NK - 1) : i) / CYC; sum[c][cls(i)] += e; }
        void span(int a, int b) {                          // spread the energy between two received readings evenly over the intervals a+1..b
            long d = reg[b + 1] - reg[a + 1]; if (!is("NO_ROLLOVER")) d = Math.floorMod(d, MOD);
            int n = b - a; long base = d / n, rem = d % n;
            for (int i = a + 1; i <= b; i++) {
                long e = is("ESTIMATE_AT_LAST") ? (i == b ? d : 0) : base + (!is("REMAINDER_LOST") && i - a - 1 < rem ? 1 : 0);
                est[i] = e; add(i, e, b);
            }
        }
        void reading(int k, long r) {
            if (has(k)) return;                            // a duplicate: the readings are a set
            int a = k - 1; while (!has(a)) a--;            // the received reading before k (the install reading at -1 always exists)
            int b = -1; if (k < last) { b = k + 1; while (!has(b)) b++; }   // the received reading after k, if any
            if (b >= 0 && !is("STALE_SUBTRACT")) for (int i = a + 1; i <= b; i++) add(i, -est[i], b);
            reg[k + 1] = r; last = Math.max(last, k); span(a, k); if (b >= 0) span(k, b);
        }
    }

    // ---------- the truth: from scratch, its own classes (java.time) and its own rate code ----------
    static final LocalDateTime T0 = LocalDateTime.of(2026, 9, 1, 0, 0);
    static int tcls(int i) { int h = T0.plusMinutes(30L * i).getHour(); return h >= 22 || h < 6 ? 2 : (h >= 6 && h < 10) || (h >= 18 && h < 22) ? 1 : 0; }
    static final int[] TC = new int[NK]; static { for (int i = 0; i < NK; i++) TC[i] = tcls(i); }
    static long trate(long[] e) {
        long t = e[0] + e[1] + e[2], mp = 0;
        long[][] slabs = {{0, 100_000, 0}, {100_000, 200_000, 235}, {200_000, 400_000, 470}, {400_000, 500_000, 630}, {500_000, Long.MAX_VALUE, 840}};
        for (long[] s : slabs) mp += Math.max(0, Math.min(t, s[1]) - s[0]) * s[2];
        long net = mp + 120 * e[1] - Math.min(80 * e[2], mp);
        return 6000 + Math.round(net / 1000.0);            // net >= 0, so Math.round is half-up here
    }
    static long[][] truthSums(int m, int T) {              // every reading that has arrived by T, consecutive pairs, spread evenly
        long[][] s = new long[NCYC][3]; int a = -1; long ra = R0[m];
        for (int k = 0; k < NK; k++) {
            if (first[m][k] > T) continue;
            long rb = reg(m, k), d = ((rb - ra) % MOD + MOD) % MOD; int n = k - a;
            for (int j = 0; j < n; j++) { int i = a + 1 + j; s[i / CYC][TC[i]] += d / n + (j < d % n ? 1 : 0); }
            a = k; ra = rb;
        }
        return s;
    }

    // ---------- the world ----------
    static int M; static long[] R0; static int[][] e; static long[][] cum; static int[][] first;   // true Wh per interval; first arrival minute (MAX = never)
    static long reg(int m, int k) { return (R0[m] + cum[m][k]) % MOD; }
    static long[] events; static int nev;
    static final int[] CLOSE = {33 * 1440, 63 * 1440, 93 * 1440, 104 * 1440};   // cycle end + 72 h grace; the last one settles everything
    static String world;

    static void gen(long seed, int meters, double lost, double[] late, double dup, double outage, double bufLost, double nearWrap) {
        Random r = new Random(seed); M = meters; R0 = new long[M]; e = new int[M][NK]; cum = new long[M][NK]; first = new int[M][NK];
        events = new long[M * NK * 2]; nev = 0;
        for (int m = 0; m < M; m++) {
            int type = r.nextInt(4); long base = type == 3 ? 10 + r.nextInt(20) : 40 + r.nextInt(80);   // type 3: a locked or tiny home
            R0[m] = r.nextDouble() < nearWrap ? MOD - 1 - r.nextInt(30_000) : (long) (r.nextDouble() * 50_000_000);
            long c = 0;
            for (int k = 0; k < NK; k++) {
                int h = (k % DAY) / 2; long w = base + r.nextInt(30);
                if (h >= 6 && h < 9 && type < 3) w += 100 + r.nextInt(300);
                if (h >= 18 && h < 23 && type < 3) w += 200 + r.nextInt(500);
                if (type == 2 && (h >= 22 || h < 2)) w += 500 + r.nextInt(300);   // an AC at night
                if (type == 0) w /= 2;
                e[m][k] = (int) w; c += w; cum[m][k] = c;
            }
            int oS = -1, oE = -1; boolean oLost = false;
            if (r.nextDouble() < outage) { oS = r.nextInt(NK - DAY); oE = Math.min(NK - 1, oS + 12 + r.nextInt(late.length > 3 ? 7 * DAY : 4 * DAY)); oLost = r.nextDouble() < bufLost; }
            for (int k = 0; k < NK; k++) {
                first[m][k] = Integer.MAX_VALUE; int end = 30 * (k + 1);
                if (r.nextDouble() < lost || (k >= oS && k <= oE && oLost)) continue;
                int arr; double u = r.nextDouble();
                if (k >= oS && k <= oE) arr = 30 * (oE + 1) + 1 + r.nextInt(20);              // buffered, sent when the link comes back
                else if (u < late[0]) arr = end + 1 + r.nextInt(4);
                else if (u < late[0] + late[1]) arr = end + 5 + r.nextInt(355);
                else arr = end + 360 + r.nextInt((int) late[2]);
                int copies = r.nextDouble() < dup ? 2 : 1;
                for (int x = 0; x < copies; x++) { int a = arr + x * r.nextInt(120); first[m][k] = Math.min(first[m][k], a); events[nev++] = ((long) a << 32) | ((long) m << 16) | k; }
            }
        }
        long[] ev = Arrays.copyOf(events, nev); Arrays.sort(ev); events = ev;
    }

    static int lastBad; static long linesN, revN, revAbs;
    static List<String> lines = new ArrayList<>();
    // runs the service over the arrivals; returns failed checks: [sums != truth at closes, money != truth rate, measured != true, conservation]
    static long[] run(boolean record) {
        Meter[] ms = new Meter[M]; for (int m = 0; m < M; m++) ms[m] = new Meter(R0[m]);
        long sumBad = 0, moneyBad = 0; int p = 0; linesN = 0; revN = 0; revAbs = 0; if (record) lines.clear();
        for (int ci = 0; ci < CLOSE.length; ci++) {
            int T = CLOSE[ci];
            for (; p < events.length && (events[p] >>> 32) <= T; p++) { long v = events[p]; int m = (int) (v >>> 16 & 0xFFFF), k = (int) (v & 0xFFFF); ms[m].reading(k, reg(m, k)); }
            for (int m = 0; m < M; m++) {
                Meter mt = ms[m];
                for (int c = 0; c < NCYC; c++) {
                    boolean due = c == ci && ci < NCYC;
                    if (!due && !(mt.closed[c] && !is("NO_REVISION")) && !(ci == CLOSE.length - 1 && !mt.closed[c])) continue;
                    long amt = rate(mt.sum[c]) - mt.charged[c];
                    if (amt != 0 || due) { mt.charged[c] += amt; linesN++; if (!due) { revN++; revAbs += Math.abs(amt); } if (record) lines.add(m + "\t" + ci + "\t" + c + "\t" + amt); }
                    mt.closed[c] = true;
                }
                long[][] ts = truthSums(m, T);
                for (int c = 0; c < NCYC; c++) {
                    if (!Arrays.equals(ts[c], mt.sum[c])) sumBad++;
                    if (mt.closed[c] && mt.charged[c] != trate(ts[c])) moneyBad++;
                }
            }
        }
        long measBad = 0, consBad = 0;
        for (int m = 0; m < M; m++) {
            Meter mt = ms[m]; int last = mt.last; long known = 0, tr = 0;
            for (int i = 0; i <= last; i++) { known += mt.est[i]; tr += e[m][i]; if (mt.has(i) && mt.has(i - 1) && mt.est[i] != e[m][i]) measBad++; }
            if (known != tr) consBad++;
        }
        lastMeters = ms;
        return new long[]{sumBad, moneyBad, measBad, consBad};
    }
    static Meter[] lastMeters;

    static void report(String name, long seed, int meters, double lost, double[] late, double dup, double outage, double bufLost, double nearWrap, String dumpFile) throws IOException {
        bug = 0; gen(seed, meters, lost, late, dup, outage, bufLost, nearWrap); world = name;
        long got = 0, never = 0, dups = events.length; int wraps = 0;
        for (int m = 0; m < M; m++) { for (int k = 0; k < NK; k++) if (first[m][k] != Integer.MAX_VALUE) got++; if (R0[m] + cum[m][NK - 1] >= MOD) wraps++; }
        never = (long) M * NK - got; dups -= got;
        long afterClose = 0; for (int m = 0; m < M; m++) for (int k = 0; k < NK; k++) { int c = k / CYC; if (first[m][k] != Integer.MAX_VALUE && first[m][k] > CLOSE[c]) afterClose++; }
        System.out.printf("%n== %s world: %,d meters x %,d readings = %,d; %,d never arrive, %,d duplicate copies, %,d arrive after their cycle closed, %,d registers wrap ==%n",
            name, M, NK, (long) M * NK, never, dups, afterClose, wraps);
        long[] r = run(true);
        System.out.printf("bill lines %,d (revisions %,d, total Rs %,.2f moved by revisions)%n", linesN, revN, revAbs / 100.0);
        System.out.printf("checks: cycle sums vs from-scratch truth at 4 closes %d bad of %,d; money vs truth rate %d bad; measured intervals vs true Wh %d bad; known total vs true total %d bad of %,d meters%n",
            r[0], (long) M * NCYC * 4, r[1], r[2], r[3], M);
        // what estimating costs: final money vs a bill from the TRUE Wh of every interval
        long exact = 0, off = 0, diff = 0, maxd = 0, unbilled = 0;
        for (int m = 0; m < M; m++) {
            Meter mt = lastMeters[m];
            for (int c = 0; c < NCYC; c++) {
                long[] t = new long[3]; boolean allMeasured = true;
                for (int i = c * CYC; i < (c + 1) * CYC; i++) { t[TC[i]] += e[m][i]; if (!(mt.has(i) && mt.has(i - 1))) allMeasured = false; }
                long d = mt.charged[c] - trate(t);
                if (d == 0) exact++; else { off++; diff += d; maxd = Math.max(maxd, Math.abs(d)); }
                if (allMeasured && d != 0) System.out.println("  FULLY MEASURED CYCLE DIFFERS " + m + " " + c);
            }
            for (int i = mt.last + 1; i < NK; i++) unbilled += e[m][i];
        }
        System.out.printf("vs bills from the true Wh: %,d cycles exact, %,d differ (net Rs %,.2f, largest Rs %,.2f); never billed (after the last reading): %,d Wh%n",
            exact, off, diff / 100.0, maxd / 100.0, unbilled);
        if (dumpFile != null) try (PrintWriter w = new PrintWriter(new BufferedWriter(new FileWriter(dumpFile)))) {
            for (int m = 0; m < M; m++) {
                StringBuilder b = new StringBuilder("M\t" + m + "\t" + R0[m] + "\t");
                for (int k = 0; k < NK; k++) if (first[m][k] != Integer.MAX_VALUE) b.append(k).append(':').append(reg(m, k)).append(':').append(first[m][k]).append(',');
                w.println(b);
            }
            for (String l : lines) w.println("L\t" + l);
        }
        long[][] bc = new long[BUGS.length][];
        for (bug = 1; bug < BUGS.length; bug++) { bc[bug] = run(false); }
        StringBuilder b = new StringBuilder("planted bugs (sums / money / measured / conservation):");
        for (int k = 1; k < BUGS.length; k++) b.append(String.format("%n  %-20s %,d / %,d / %,d / %,d%s", BUGS[k], bc[k][0], bc[k][1], bc[k][2], bc[k][3], bc[k][0] + bc[k][1] + bc[k][2] + bc[k][3] == 0 ? "  MISSED" : ""));
        System.out.println(b); bug = 0;
    }

    static void demo() {
        System.out.println("== 1. one meter, by hand (register in Wh; times are IST on day 0) ==");
        M = 1; R0 = new long[]{MOD - 400}; Meter mt = new Meter(R0[0]);
        long[][] steps = {{0, MOD - 300}, {1, MOD - 150}, {9, 1_050}, {13, 1_650}, {13, 1_650}, {5, 400}};
        String[] note = {"00:00-00:30 measured", "00:30-01:00 measured", "gap 01:00-05:00 (8 intervals) + wrap past 99,999,999", "gap 05:00-07:00 crosses 06:00 night -> peak", "duplicate: ignored", "a late reading splits the 01:00-05:00 gap"};
        for (int s = 0; s < steps.length; s++) {
            int k = (int) steps[s][0]; mt.reading(k, steps[s][1]);
            StringBuilder b = new StringBuilder(); for (int i = 0; i <= mt.last; i++) b.append(mt.est[i]).append(i == mt.last ? "" : " ");
            System.out.printf("reading #%d = %,d (%s)%n   per-interval Wh: %s | night %,d peak %,d normal %,d%n", k, steps[s][1], note[s], b, mt.sum[0][2], mt.sum[0][1], mt.sum[0][0]);
        }
        System.out.println("\n== 2. the rate for one cycle (paise; fixed Rs 60 + slabs on the total + Rs 1.20/kWh peak - Rs 0.80/kWh night, rebate capped) ==");
        long[][] cases = {{0, 0, 0}, {50_000, 20_000, 20_000}, {0, 0, 150_000}, {150_000, 60_000, 40_000}, {200_000, 150_000, 250_000}, {99_999, 0, 1}};
        for (long[] c : cases) System.out.printf("normal %,d Wh, peak %,d, night %,d -> Rs %,.2f (truth Rs %,.2f)%n", c[0], c[1], c[2], rate(c) / 100.0, trate(c) / 100.0);
    }

    public static void main(String[] a) throws IOException {
        demo();
        report("normal", 1211, 500, 0.003, new double[]{0.95, 0.04, 3 * 1440}, 0.01, 0.10, 0.01, 0.03, a.length > 0 ? a[0] + ".normal" : null);
        report("messy", 1212, 500, 0.03, new double[]{0.70, 0.20, 6 * 1440, 0}, 0.08, 0.40, 0.15, 0.10, a.length > 0 ? a[0] + ".messy" : null);
    }
}
```

Real output (JDK 21):

```text
== 1. one meter, by hand (register in Wh; times are IST on day 0) ==
reading #0 = 99,999,700 (00:00-00:30 measured)
   per-interval Wh: 100 | night 100 peak 0 normal 0
reading #1 = 99,999,850 (00:30-01:00 measured)
   per-interval Wh: 100 150 | night 250 peak 0 normal 0
reading #9 = 1,050 (gap 01:00-05:00 (8 intervals) + wrap past 99,999,999)
   per-interval Wh: 100 150 150 150 150 150 150 150 150 150 | night 1,450 peak 0 normal 0
reading #13 = 1,650 (gap 05:00-07:00 crosses 06:00 night -> peak)
   per-interval Wh: 100 150 150 150 150 150 150 150 150 150 150 150 150 150 | night 1,750 peak 300 normal 0
reading #13 = 1,650 (duplicate: ignored)
   per-interval Wh: 100 150 150 150 150 150 150 150 150 150 150 150 150 150 | night 1,750 peak 300 normal 0
reading #5 = 400 (a late reading splits the 01:00-05:00 gap)
   per-interval Wh: 100 150 138 138 137 137 163 163 162 162 150 150 150 150 | night 1,750 peak 300 normal 0

== 2. the rate for one cycle (paise; fixed Rs 60 + slabs on the total + Rs 1.20/kWh peak - Rs 0.80/kWh night, rebate capped) ==
normal 0 Wh, peak 0, night 0 -> Rs 60.00 (truth Rs 60.00)
normal 50,000 Wh, peak 20,000, night 20,000 -> Rs 84.00 (truth Rs 84.00)
normal 0 Wh, peak 0, night 150,000 -> Rs 60.00 (truth Rs 60.00)
normal 150,000 Wh, peak 60,000, night 40,000 -> Rs 570.00 (truth Rs 570.00)
normal 200,000 Wh, peak 150,000, night 250,000 -> Rs 2,685.00 (truth Rs 2,685.00)
normal 99,999 Wh, peak 0, night 1 -> Rs 60.00 (truth Rs 60.00)

== normal world: 500 meters x 4,320 readings = 2,160,000; 6,726 never arrive, 21,558 duplicate copies, 10 arrive after their cycle closed, 14 registers wrap ==
bill lines 1,500 (revisions 0, total Rs 0.00 moved by revisions)
checks: cycle sums vs from-scratch truth at 4 closes 0 bad of 6,000; money vs truth rate 0 bad; measured intervals vs true Wh 0 bad; known total vs true total 0 bad of 500 meters
vs bills from the true Wh: 1,151 cycles exact, 349 differ (net Rs -21.30, largest Rs 4.68); never billed (after the last reading): 0 Wh
planted bugs (sums / money / measured / conservation):
  NO_ROLLOVER          56 / 48 / 14 / 14
  REMAINDER_LOST       4,403 / 2,350 / 0 / 500
  ESTIMATE_AT_LAST     1,475 / 1,317 / 0 / 0
  STALE_SUBTRACT       5,498 / 4,500 / 0 / 0
  BOUNDARY_TO_END      32 / 20 / 0 / 0
  TOU_UTC              5,500 / 4,468 / 0 / 0
  PEAK_END_INCLUSIVE   5,500 / 4,500 / 0 / 0
  SLAB_PER_CLASS       0 / 3,366 / 0 / 0
  NO_REBATE_CAP        0 / 1,134 / 0 / 0
  NO_REVISION          0 / 0 / 0 / 0  MISSED

== messy world: 500 meters x 4,320 readings = 2,160,000; 71,219 never arrive, 167,052 duplicate copies, 6,368 arrive after their cycle closed, 58 registers wrap ==
bill lines 1,937 (revisions 437, total Rs 611.96 moved by revisions)
checks: cycle sums vs from-scratch truth at 4 closes 0 bad of 6,000; money vs truth rate 0 bad; measured intervals vs true Wh 0 bad; known total vs true total 0 bad of 500 meters
vs bills from the true Wh: 152 cycles exact, 1,348 differ (net Rs -497.05, largest Rs 32.61); never billed (after the last reading): 2,731 Wh
planted bugs (sums / money / measured / conservation):
  NO_ROLLOVER          232 / 216 / 57 / 58
  REMAINDER_LOST       5,492 / 4,319 / 0 / 500
  ESTIMATE_AT_LAST     5,238 / 4,379 / 0 / 0
  STALE_SUBTRACT       5,493 / 4,500 / 0 / 0
  BOUNDARY_TO_END      367 / 212 / 0 / 0
  TOU_UTC              5,493 / 4,488 / 0 / 0
  PEAK_END_INCLUSIVE   5,491 / 4,500 / 0 / 0
  SLAB_PER_CLASS       0 / 3,501 / 0 / 0
  NO_REBATE_CAP        0 / 999 / 0 / 0
  NO_REVISION          0 / 878 / 0 / 0
```

**Reading the output:**
- **Part 1** follows one meter: a 4-hour gap across the wrap (150 Wh each), a gap across 06:00 (two night and two peak half hours), a duplicate that changes nothing, and a late reading that splits the first gap into 138/137 and 163/162 (the first `d % n` half hours get the extra Wh).
- **Part 2** shows the rate: 90 kWh pays only the fixed charge plus the peak surcharge (the first 100 kWh are free), and 150 kWh used only at night pays ₹60, not less: the ₹120 rebate is capped at the ₹117.50 energy charge.
- **The checks are all 0** in both worlds. The interesting line is "vs bills from the true Wh": in the normal world 1,151 of 1,500 cycles cost exactly what the true half-hourly energy would cost, and the rest are off by at most ₹4.68; in the messy world 1,348 cycles differ, by up to ₹32.61 (net ₹497.05 in the customers' favour over 1,500 bills). That is the whole price of estimating, because the totals are exact.
- **Never billed:** in the messy world, 2,731 Wh used after some meters' last surviving reading. A real system would bill it when the next reading or a manual read comes in.
- **The planted bugs:** each fails at least one check. `NO_ROLLOVER` is caught only on the meters that wrap (14 and 58 meters fail conservation); `BOUNDARY_TO_END` (a span crossing a cycle boundary goes entirely to the later cycle) only in 20 and 212 cycles; `SLAB_PER_CLASS` and `NO_REBATE_CAP` don't change any energy, only money, so only the money check sees them; `NO_REVISION` only in the messy world.

**The independent check** (`xcheck.py`, run on the dump of both worlds):

```python
# Independent re-run of MtrSim's bills from the dumped readings (register + first arrival) and bill lines.
# Different code: Python datetime for the rate class, Fraction-free integer slabs written as a table walk, bills rebuilt line by line.
import sys, datetime
MOD, NK, CYC = 10**8, 4320, 1440; CLOSE = [33 * 1440, 63 * 1440, 93 * 1440, 104 * 1440]
T0 = datetime.datetime(2026, 9, 1)
def klass(i):
    h = (T0 + datetime.timedelta(minutes=30 * i)).hour
    return 1 if 6 <= h < 10 or 18 <= h < 22 else 2 if (h >= 22 or h < 6) else 0
CL = [klass(i) for i in range(NK)]
SL = [(100_000, 0), (200_000, 235), (400_000, 470), (500_000, 630), (10**18, 840)]
def rate(e, cap=True, half_even=False):
    t = sum(e); mp = 0; lo = 0
    for top, p in SL:
        if t > lo: mp += (min(t, top) - lo) * p
        lo = top
    reb = 80 * e[2]; reb = min(reb, mp) if cap else reb
    net = mp + 120 * e[1] - reb
    q, r = divmod(net, 1000)
    return 6000 + (q + (1 if r > 500 or (r == 500 and (not half_even or q % 2)) else 0))
def sums(r0, rd, T):
    s = [[0, 0, 0] for _ in range(3)]; a, ra = -1, r0
    for k, reg, arr in rd:
        if arr > T: continue
        d = (reg - ra) % MOD; n = k - a; q, rem = divmod(d, n)
        for j in range(n):
            i = a + 1 + j; s[i // CYC][CL[i]] += q + (1 if j < rem else 0)
        a, ra = k, reg
    return s
def bills(r0, rd, m, **kw):
    out = []; charged = [0, 0, 0]; closed = [False] * 3
    for ci, T in enumerate(CLOSE):
        s = sums(r0, rd, T)
        for c in range(3):
            due = c == ci and ci < 3
            if not (due or closed[c] or ci == 3): continue
            amt = rate(s[c], **kw) - charged[c]
            if amt or due: charged[c] += amt; out.append(f'{m}\t{ci}\t{c}\t{amt}')
            closed[c] = True
    return out
for f in sys.argv[1:]:
    meters, lines = {}, []
    for l in open(f):
        t = l.rstrip('\n').split('\t')
        if t[0] == 'M':
            rd = sorted((int(k), int(r), int(a)) for k, r, a in (x.split(':') for x in t[3].split(',') if x))
            meters[int(t[1])] = (int(t[2]), rd)
        else: lines.append('\t'.join(t[1:]))
    mine, nocap, even = [], [], []
    for m in sorted(meters):
        r0, rd = meters[m]; mine += bills(r0, rd, m); nocap += bills(r0, rd, m, cap=False); even += bills(r0, rd, m, half_even=True)
    key = lambda l: tuple(map(int, l.split('\t')))[1::-1] + tuple(map(int, l.split('\t')))[2:]   # (close, meter, cycle, amount): the Java order
    lines.sort(key=key)
    diff = lambda xs: (lambda ys: sum(1 for a, b in zip(ys, lines) if a != b) + abs(len(ys) - len(lines)))(sorted(xs, key=key))
    print(f'{f.split(".")[-1]}: {len(meters)} meters, {sum(len(v[1]) for v in meters.values()):,} readings, {len(lines):,} bill lines; python lines differ: {diff(mine)}'
          f' | can it fail? no rebate cap: {diff(nocap)} lines differ, half-even rounding: {diff(even)}')
```

```text
normal: 500 meters, 2,153,274 readings, 1,500 bill lines; python lines differ: 0 | can it fail? no rebate cap: 378 lines differ, half-even rounding: 4
messy: 500 meters, 2,088,781 readings, 1,937 bill lines; python lines differ: 0 | can it fail? no rebate cap: 1237 lines differ, half-even rounding: 8
```

It rebuilds every bill line from the readings and their first arrival times with its own class, slab and rounding code: 0 differ. Two deliberately wrong versions (no rebate cap; half-even rounding) differ on 378/1,237 and 4/8 lines, so the check can fail.

## 10. Deep dive: estimating gaps
- **Even split** (used here): simple, exact in total, explainable on the bill ("estimated: 1,200 Wh over 4 hours, spread evenly"). Its weakness: evening peaks get smeared into cheaper hours, which is why the messy world's net difference favours customers.
- **Profile split** (from memory, common in MDM systems): split the gap's total in proportion to the same half hours on similar days, or a class load profile. More accurate, but harder to explain and must still sum to the exact total.
- **Never invent the total.** If there is **no** reading after the gap yet (the meter is still offline at bill time), don't estimate the energy; bill what is known and let the rest flow into a revision. (Some utilities bill an average and true up later, from memory; that's a product choice.)
- **Mark estimates** on the usage page and on the bill. Disputes are mostly about estimated periods.

## 11. Deep dive: closing a cycle, revisions and fairness
- **Why wait 72 hours:** in the normal world, only 10 of 2.15 million readings arrived after their close, and no revision was needed. Closing at the cycle end with no grace would turn ordinary 5-minute delays at the boundary into revisions.
- **Revision = re-rate the whole old cycle,** not "price the extra energy at today's slab": the old cycle's slabs and tariff apply. The sum of all lines for a cycle then always equals `rate(final energy of that cycle)`, which is exactly what the money check tests.
- **Spans across a cycle boundary** are split by half hour, so each cycle gets the energy of its own half hours. Giving the whole span to one cycle (`BOUNDARY_TO_END`) moves energy between bills and can push one into a higher slab.
- **Small revisions:** a real utility might skip revisions under a few rupees or carry them silently (a product rule; this design always posts them so the money check stays exact).

## 12. Deep dive: wrap, resets and clocks
- **Wrap:** `floorMod(reg[b] − reg[a], size)` is correct as long as one span uses less than one full register (100,000 kWh). For a factory wrapping every 36 days, a span longer than 36 days would be ambiguous: flag it for a manual read.
- **Meter replaced or reset:** a new meter starts at 0, which looks like a wrap of almost the full size. Real systems record the replacement as an event with the old meter's final reading and the new one's first (from memory); never infer it from the numbers.
- **Clock drift:** the meter decides which half hour a reading belongs to. A meter with a wrong clock files energy under the wrong half hour, so time-of-use billing needs meter clock sync (from memory, the head-end does it regularly). This simulation assumes correct meter clocks.

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| A meter offline for days | its readings arrive in a burst later, or never | store and forward with random backoff; spans make totals exact either way |
| Backlog lost | a long gap; the split is estimated | estimate evenly or by profile; mark as estimated |
| Reading delivered twice | nothing | `(meter, interval)` key, insert-if-absent |
| Bill run crashes halfway | some accounts billed, some not | rerun: the amount is `rate − charged`, already-billed accounts get 0 |
| A late reading after the bill | the old cycle's energy changes | a revision line on the next bill |
| Incremental totals drift from the readings (a bug) | wrong bills | a nightly from-scratch recomputation compared with the totals; alarm on any difference |
| Head-end overload at :00 / :30 | lost or late readings | spread sending over 10 minutes; queue between head-end and ingest |
| Tariff changed mid-cycle | which price? | versioned tariffs; split the cycle by validity date (not modelled here) |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `Math.floorMod(x, m)` | the remainder with the sign of `m`: turns a negative register difference after a wrap into the right positive delta |
| `Arrays.fill(a, -1)` | marks every interval "not received" in one call; O(n) |
| `Arrays.sort(long[])` | sorts the arrival events packed as `arrival << 32 | meter << 16 | interval`, so one sort orders them by time; dual-pivot quicksort (backend Day 107), O(n log n) |
| `LocalDateTime.plusMinutes(n).getHour()` | the truth's own way to find the IST hour of a half hour, independent of the service's arithmetic |
| `Random(seed)` | the same worlds on every run |
| `String.format("%,d")` | thousands separators in the report |

## 15. Common mistakes
1. **Meters sending deltas** ("energy since the last message"): one lost message and the energy is gone. Send the register.
2. **Treating a missing reading as zero:** bills the next reading's whole gap as one half hour, and at the wrong rate.
3. **Estimating the total when there's no later reading:** you'll overbill or underbill and must reverse it later. Bill what's known.
4. **Forgetting the wrap:** a negative delta, a negative bill, or a meter flagged as tampered.
5. **Rate class by UTC or by server time:** India is UTC+5:30, so a UTC hour puts 06:00–06:30 in the wrong class (the `TOU_UTC` bug was caught in 4,468 cycles).
6. **Applying slabs per rate class** instead of on the cycle's total: three small slab ladders give a much smaller bill.
7. **Pricing a late reading at the current cycle's slab:** re-rate the old cycle instead.
8. **Incremental totals without subtracting the old estimate** when a span is split: energy counted twice (`STALE_SUBTRACT`, nearly every cycle).
9. **Closing at the cycle end with no grace:** normal network delays become revisions.
10. **Using arrival time to decide the half hour:** a backlog would all land in the reconnect half hour.

## 16. Every-corner checklist
- [ ] Register, not delta; `(meter, interval)` as the key; duplicates ignored.
- [ ] Spans: exact total, `floorMod` for the wrap, remainder handed out deterministically.
- [ ] A reading inside an estimated span: subtract the old estimates, then re-spread both halves.
- [ ] Rate classes by local (IST) start time; boundaries at 06, 10, 18, 22 exactly.
- [ ] Slabs on the cycle total; surcharge and rebate per class; the rebate cap; rounding once, at the end.
- [ ] Spans across cycle boundaries split by half hour.
- [ ] Grace period; revisions re-rate the old cycle; reruns are idempotent.
- [ ] Unknown energy after the last reading is not billed until a reading arrives.
- [ ] Tests: a from-scratch truth at every close, true Wh for measured half hours, conservation per meter, an independent re-run, planted bugs (and worlds where each can show).

## 17. Interview questions with answers
1. **Why should a meter send its register rather than the energy used?** A lost register is recovered from the next one; a lost delta is lost energy.
2. **How do you bill time-of-use rates when readings are missing?** The span's total is exact; split it over its half hours (evenly or by profile), classify each half hour by its local time, and mark it estimated.
3. **What happens when the register rolls over?** Take the difference modulo the register size; it's right as long as a span uses less than one full register.
4. **A reading arrives after the bill was sent. What do you do?** Re-rate the old cycle with its own tariff and post the difference as a revision on the next bill.
5. **How do you make the bill run safe to rerun?** Each line is `rate(current energy) − charged so far`, keyed by (account, run, cycle).
6. **How do you know the incremental totals are right?** Recompute from the stored readings regularly and compare; the simulation does it at every close for every meter.
7. **How do you handle 400,000 readings a second at :00 and :30?** Spread sending over a window, batch at the head-end, partition by meter id, write-optimised storage.
8. **Why wait 72 hours before billing?** So ordinary late readings are in; fewer revisions.
9. **How would you store 12 billion readings a day?** Partition by meter, cluster by interval, compress register deltas (about 2 bytes a reading), tier old months to cheaper storage.
10. **What do you show the customer?** Usage per half hour with estimated periods marked, and bill lines that separate this cycle from revisions of older ones.

## 18. Scenario-based questions
1. **"A meter was offline for 9 days; the customer says the bill is too high."** The total is exact (the register after reconnecting); only its split between rate classes was estimated. Show the estimated span; if the even split put too much into peak hours, a profile split or a goodwill credit is a policy choice.
2. **"After a tower outage, 2 million meters sent their backlog at once and ingest fell over."** Random backoff on reconnect, a queue in front of ingest, and batch inserts; the readings are idempotent, so retries are safe.
3. **"Revisions are confusing customers."** Combine small ones, explain them in words ("38 readings from 28–30 Sep arrived late"), or extend the grace period for groups with poor coverage.
4. **"A factory's bill went negative."** The register wrapped and the delta wasn't taken modulo the register size. Fix with `floorMod` and re-rate the affected cycles.
5. **"The tariff changes on the 15th, mid-cycle."** Version tariffs by validity date and rate each half hour (or each part of the cycle) with the tariff valid then; slabs need a rule (pro-rate the bands, from memory a common approach).
6. **"We want rooftop solar customers."** Two registers (import and export), each with its own spans; billing nets them by the tariff's rules. The span logic is unchanged.

## 19. Practice tasks and quick revision
**Practice:** [day-121-practice-problems.md](day-121-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Tasks:**
1. Replace the even split with a profile split (proportional to the same half hours one week earlier) and measure how much the "vs bills from the true Wh" difference shrinks.
2. Add tariff versions with a change on day 45 and make revisions re-rate with the old tariff.
3. Add meter replacement events and check conservation across the old and new meter.

**Quick revision:**
- Meters send the **register**; spans between received readings have exact totals; only the split is estimated.
- Spread `floorMod(reg[b] − reg[a], size)` over the span, remainder to the first half hours.
- A reading inside a span: subtract old estimates, re-spread both halves; duplicates do nothing.
- Rate class by local start time; slabs on the cycle total; rebate capped; round once.
- Close at cycle end + grace; revisions re-rate the old cycle; every line is `rate − charged`, so reruns are safe.
- Check incremental totals against a from-scratch recomputation.
