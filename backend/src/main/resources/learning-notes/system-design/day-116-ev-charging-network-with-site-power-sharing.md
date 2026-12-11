# System Design Day 116: An EV Charging Network with Site Power Sharing, Bookings and Offline Chargers, like Tata Power EZ Charge, Statiq or ChargePoint (a site's **grid connection** is smaller than the sum of its chargers, so a **controller** shares it **max-min fairly** ("water-filling"); limit commands take seconds to land, so it sends **decreases first** and an **increase only when every limit that might still be in force fits**, with **one command in flight per charger**; a charger it can't reach keeps its **last limit**, an idle one may start a car at its **default limit**, so both are **budgeted**; bookings are **half-open intervals** with a **no-show grace**; walk-ins may not take a charger that is **booked before they leave**; bills come from the **start and stop meter readings**, and idle fees from the **time an event happened**, not when it arrived)

**Goal:**
- Design the system end to end: chargers talk to a **central system** over a long-lived connection (OCPP in real networks, from memory); a **site controller** decides each charger's power limit; drivers find, book or check in to a charger in an **app**; sessions are billed from the charger's meter.
- Understand the core rules: an online car gets `min(its cap, a level L)` where `L` is the largest level whose total fits; an offline charger is budgeted at the highest limit it might still have; an idle online charger at its default 10 kW; a limit may go **up** only if the sum of every charger's "might still be" limit, with the new value, is at most the grid; a booking `[s, e)` overlaps `[s2, e2)` only if `s < e2 && s2 < e`; an unclaimed booking is released 900 s after its start.
- Know the trade-offs: sharing equally against sharing fairly; deciding centrally (exact, needs the network) against a safe default on the charger (works offline, wastes power); holding a booked charger empty against serving walk-ins; billing from meter readings against adding up power samples.
- Know the numbers: a site of 8 × 50 kW = 400 kW of chargers on a 150 kW connection is **2.67 × oversubscribed**; 50,000 chargers send **833 heartbeats a second** and **250 meter readings a second**, **2.59 GB a day**; sharing the power among 8 cars costs about 105–116 ns.
- Ready for: "Design an EV charging network", "How do you share a site's power among chargers?", "What if a charger is offline?", "How do bookings work if drivers don't turn up?", "How do you bill a session when the charger was offline?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real charger, network or operator was involved:
  - The site (8 chargers of 50 kW, a 150 kW connection), the 10 kW default limit, the 1–3 s command delay, the 60 s heartbeat timeout, the 900 s booking grace, the prices (Rs 20 a kWh, Rs 5 an idle minute after 10 minutes) are **my own example rules**. What I say about OCPP, ISO 15118, real operators and real chargers is from memory, not checked on the box.
  - The sizes in the estimates are my assumptions (50,000 chargers, 30% busy, 2 million app users); I didn't check any of them.
  - The drivers, cars, bookings and offline windows come from seeds.
- `EvEst` and `EvSim` print the same output every run: the same md5 on 6 runs (`e2d344ef` and `2b4a52df`), and the pasted outputs are a 7th run.
- `EvBench` times three ways to share the power. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`EvSim`), with its checks:** one site, **second by second for a day** (plus 4 hours for the last uploads). 80 walk-ins asking for 20 to 80 minutes, 70 booking requests on a 15-minute grid (30 minutes to 2 hours; 7% of booked drivers never come, 15% come after the grace); cars that accept 7.4 to 150 kW and need 5 to 40 kWh. Chargers go **offline** (normal day: 0 or 1 time each for 5 to 30 minutes; flaky network: 2 to 4 times for up to 2 hours), keep charging, buffer their events and upload them on reconnect, sometimes **twice**. Every limit command takes 1, 2 or 3 s to land; the controller notices a lost charger 60 s after it went quiet.
  - **The checks:**
    - **Every second:** the sum of the **real** limits of all 8 chargers, and the sum of the real power drawn, against the 150 kW grid.
    - **At every quiet second** (the controller has nothing in flight and its view of who is online is right): every charging session's real limit against a **truth** computed from the real state by a different method (bisection on the level).
    - **Stuck seconds:** quiet in every other way, but some limit still not at its target.
    - **Every booking and walk-in decision** against a truth that works out every interval's end again from what happened (used, finished, or released after the grace).
    - **Every bill** against the real meter and the real times.
  - Two worlds: a **normal day** and a **flaky network**.
  - **An independent check:** `xcheck.py` reads the dump and redoes, in Python, every quiet allocation, the limit sum of every second, every bill (from the deduplicated events) and every booking and walk-in decision (section 9).
  - **12 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - In the first run 72 of 128 walk-ins were turned away: the site was simply full all day. I cut walk-ins from 110 to 80 and their stays from 20–120 to 20–80 minutes, and the energy a car needs from 5–60 to 5–40 kWh; now 42 of 110 requests are turned away on the normal day (some requests are booked drivers who came too late).
  - `NO_GRACE_RELEASE` (a correct controller, only bookings changed) showed **10,810 wrong limits** in the flaky world. That pointed at the check, not the controller: a charger went offline while an increase to it was still travelling. The controller (rightly) budgeted it at the higher value, because it can't know whether the command landed; the truth used the limit the charger had when it went offline. A second with a command still in flight, **even to an offline charger**, is no longer "quiet". After that, 0 in both correct worlds.
  - My twelfth bug was `TWO_IN_FLIGHT` (sending a new command before the last one is acknowledged). It wasn't caught: commands that overtook each other were simply corrected a few seconds later. I replaced it with `INFLIGHT_NOT_COUNTED` (budgeting a charger at its acknowledged limit and forgetting an increase still on its way), which is the real danger. It is caught only **0 times and 1 time**: it needs a second increase decided while the first is still travelling, and the budget check rarely lets that through. I left it like that; it's a real, rare bug.
  - `IDLE_FEE_BY_ARRIVAL` (idle fees counted from when the "car full" event **arrived**) is caught only in the flaky world (6 bills): on the normal day no car got full during an offline window and stayed long enough to pay idle fees.
  - My first text for the demo's last line said 3,333 W a car was "the price of not being able to reach" the offline chargers. Writing the practice set showed that is wrong: such a state breaks the budget rule, so I rewrote that line of section 9.
  - `xcheck.py` agreed on its first run. To make sure it can disagree, I ran it with three wrong rules (section 9): equal shares without handing on the leftover differ on 205 and 183 allocations, bills from the last meter reading on 54 and 52 bills, touching bookings counted as overlapping on 11 and 14 decisions.

**What you'll be able to do after this:**
- Design any "share a fixed capacity among changing users" system: chargers on a grid connection, bandwidth on a link, CPU among tenants.
- Explain why commands must be ordered, why unreachable devices keep their budget, and why billing comes from meter readings.
- Design bookings on shared resources with no-shows and walk-ins, and test them against a from-scratch truth.

---

## 1. The problem
Arjun pulls into a highway charging site at 18:00. There are 8 chargers of 50 kW, but the site's connection to the grid is only 150 kW: if all 8 cars took 50 kW, the main breaker would trip and every car would stop. Four cars are charging; one is a small car that can only take 11 kW. How much should each charger give now? And when Arjun plugs in, who gives up power, and in what order, if each "change your limit" message takes a couple of seconds to land and the charger in bay 3 lost its mobile connection ten minutes ago?

**In one line:** never let the limits add up to more than the grid, share what is left fairly, keep serving cars when the network is down, keep booked chargers for the people who booked them, and bill exactly what each car took.

**Picture:** a mother cutting one birthday cake for children who can each eat a different amount. She first gives the small eaters what they can eat, then splits the rest equally among the others. A child who has run out to play still has his plate kept for him, because she can't ask him how much he ate. And she takes cake away from one plate before putting it on another, so the cake never runs out.

## 2. Key definitions
- **Charger (EVSE):** the box with the cable. Here each can give up to 50 kW.
- **Grid connection (site capacity):** the most power the whole site may draw: 150 kW here.
- **Oversubscription:** more charger power than grid power (400 kW on 150 kW). Normal, because not all cars charge hard at once.
- **Load management / smart charging:** changing each charger's limit so the total stays within the grid.
- **Limit (charging profile):** the most power a charger may give right now. In OCPP it is a "charging profile" (from memory).
- **Car cap:** the most a car can take (a small car 7.4 or 11 kW; a big one 150 kW). The useful cap of a session is `min(50 kW, car cap)`, but never below the default 10 kW.
- **Default limit:** the 10 kW a charger uses on its own for a new car, before the controller says anything. 8 × 10 = 80 kW is always safe.
- **Max-min fair sharing (water-filling):** raise everyone's share together like water filling a tank of steps; a car that is full at its cap stops rising, the others keep rising, until the power runs out.
- **Level `L`:** the height the water reaches: each car gets `min(cap, L)`.
- **Command latency:** a new limit takes 1–3 s to reach the charger and take effect.
- **In flight:** a command sent but not yet acknowledged.
- **Budget of a charger:** the highest limit it **might** be using now: the acknowledged one, or the one in flight if higher.
- **Heartbeat timeout:** the controller treats a charger as offline 60 s after it went quiet.
- **Offline charger:** keeps its last limit, charges, keeps its events, uploads them on reconnect.
- **Session (transaction):** one car's charge, from plug-in to unplug, with a transaction id.
- **Meter reading:** the charger's energy counter, in Wh, which only goes up.
- **Booking (reservation):** a charger kept for one driver over `[start, end)`.
- **Half-open interval `[s, e)`:** includes `s`, excludes `e`; so `[10:00, 11:00)` and `[11:00, 12:00)` touch but don't overlap.
- **Grace / no-show:** a booked driver who hasn't come 900 s after the start loses the booking; the charger is free again.
- **Walk-in:** a driver without a booking who asks the app for a charger and says how long they'll stay.
- **Idle fee:** money for staying plugged in after the car is full (Rs 5 a full minute after 10 minutes here).

## 3. Step 1: requirements
**Functional:**
- Drivers see free chargers, book one, check in, charge, and get a bill.
- The site controller sets each charger's limit as cars come, fill up and leave.
- Chargers keep charging and recording when offline, and upload later.
- Bookings: accepted only if the charger is free over the whole interval; released after the grace if nobody comes.
- Bills: energy from meter readings, plus idle fees.

**Non-functional:**
- **Safety first:** the sum of limits that might be in force is **never** above the grid, even while commands travel and chargers are unreachable.
- **Fair and full:** when nothing is changing, the power is shared max-min fairly and nothing usable is wasted.
- **Keeps working offline:** a charger without network still charges, safely.
- **Exact bills:** what was delivered, whatever order or how many times the events arrive.
- **Fast decisions in the app:** booking and walk-in answers in well under a second.

**Out of scope today:** payments and wallets (Days 17 and 88), roaming between networks (OCPI, from memory), choosing where to build sites, battery storage and solar at the site, time-of-day tariffs, and charger firmware updates (Day 103).

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for an EV charging network (all inputs are my assumptions)
public class EvEst {
    public static void main(String[] args) {
        long chargers = 50_000, sites = 8_000, busyPct = 30, sessionsPerChargerDay = 6, appUsers = 2_000_000, appReadsPerUserDay = 10, meterBytes = 120;
        double hb = chargers / 60.0, meter = chargers * busyPct / 100.0 / 60.0;
        long sessions = chargers * sessionsPerChargerDay;
        double reads = appUsers * appReadsPerUserDay / 86_400.0;
        System.out.printf("chargers %,d at %,d sites; heartbeats every 60 s: %,.0f a second%n", chargers, sites, hb);
        System.out.printf("meter values every 60 s from the %d%% busy: %,.0f a second, %,.2f GB a day at %d bytes each%n", busyPct, meter, meter * 86_400 * meterBytes / 1e9, meterBytes);
        System.out.printf("sessions: %,d a day (%,.1f a second); availability reads: %,.0f a second on average, %,.0f at a 5x peak%n", sessions, sessions / 86_400.0, reads, reads * 5);
        int perSite = 8, kw = 50, grid = 150;
        System.out.printf("one site: %d x %d kW = %d kW of chargers on a %d kW connection: %.2fx oversubscribed%n", perSite, kw, perSite * kw, grid, perSite * kw / (double) grid);
        System.out.printf("  all 8 busy: an equal share is %.2f kW each; the default limit 10 kW x 8 = 80 kW is always safe%n", grid / 8.0);
        System.out.printf("  a 40 kWh need at 50 kW takes %d min, at 18.75 kW %d min%n", 40 * 60 / 50, Math.round(40 * 60 / 18.75));
        long cmdsPerChange = 8, changesPerSiteHour = 12;
        System.out.printf("limit commands: about %,d a second for the network (%d changes an hour a site x up to %d chargers)%n", sites * changesPerSiteHour * cmdsPerChange / 3600, changesPerSiteHour, cmdsPerChange);
    }
}
```

Real output (JDK 21):

```text
chargers 50,000 at 8,000 sites; heartbeats every 60 s: 833 a second
meter values every 60 s from the 30% busy: 250 a second, 2.59 GB a day at 120 bytes each
sessions: 300,000 a day (3.5 a second); availability reads: 231 a second on average, 1,157 at a 5x peak
one site: 8 x 50 kW = 400 kW of chargers on a 150 kW connection: 2.67x oversubscribed
  all 8 busy: an equal share is 18.75 kW each; the default limit 10 kW x 8 = 80 kW is always safe
  a 40 kWh need at 50 kW takes 48 min, at 18.75 kW 128 min
limit commands: about 213 a second for the network (12 changes an hour a site x up to 8 chargers)
```

- **The central system's load is modest:** 833 heartbeats and 250 meter readings a second, a few GB a day. Any partitioned queue and database handles it.
- **Connections are the hard part:** 50,000 chargers each keep a connection open; the servers that hold them must survive reconnect storms after a mobile network outage (thousands of chargers reconnecting and uploading at once).
- **The site decision is local and tiny:** 8 chargers, a few changes an hour. It can run in the cloud, or on a small site computer so a broken internet connection doesn't break sharing (section 12).
- **Oversubscription decides the user experience:** all 8 busy, a fair share is 18.75 kW, and a 40 kWh charge takes 128 minutes instead of 48. Show drivers the expected power, not just "free".

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| charger connection (OCPP-style, from memory) | charger ↔ central system | `BootNotification`, `Heartbeat`, `StartTransaction`, `MeterValues`, `StatusNotification` (car full), `StopTransaction`; the server sends `SetChargingProfile` (a limit for one transaction) |
| `GET /sites/{id}/availability` | app | free chargers now, and the expected power |
| `POST /bookings` | app | `{site, start, end, idempotencyKey}` → a charger, or "full" |
| `POST /checkins` | app | a booked driver: claims the booking; a walk-in: `{site, stayMinutes}` → a charger, or "no charger free for that long" |
| `GET /sessions/{tx}` | app | energy so far, power now, bill so far |

- **Every event has an id** made on the charger (charger + a counter it never reuses), so uploads can be repeated safely.
- **Every event has the time it happened** on the charger's clock; the server also notes when it **arrived**. Bills use the first.

## 6. Step 4: the data model
- **chargers:** `charger_id`, `site`, `max_w`, `online`, `last_seen`, `acked_limit`, `inflight_limit`, `inflight_tx`.
- **sessions:** `tx`, `charger`, `start_time`, `meter_start_wh`, `full_time`, `stop_time`, `meter_stop_wh`, `car_cap_w`.
- **events** (append-only): `event_id` (primary key: deduplication), `charger`, `kind`, `event_time`, `arrived_at`, `tx`, `wh`.
- **occupancy:** `charger`, `start`, `end`, `kind` (`booking` or `walkin`), `booking_id`, `claimed_at`, `departed_at`. An index on `(charger, start)` finds overlaps.
- **bills:** `tx`, `energy_wh`, `idle_minutes`, `amount`.

## 7. Step 5: the high-level design
```text
 app --book/check in--> [booking service] --occupancy rows--> [DB]
                              | assigns a charger, starts the session
                              v
 chargers <==connection==> [connection servers] --events (dedupe by id)--> [event store] --> [billing]
     ^                              |
     | SetChargingProfile           v  car arrived / full / left; charger online / offline
     +------------------------ [site controller: one per site, one thread]
                                   budgets: online sessions max(acked, in flight); idle 10 kW; offline: last budget
                                   water-fill the rest; decreases now, increases when everything fits
```
- **One controller per site, one decision at a time:** all its state (8 chargers) fits in memory; it is the only writer of limits for its site, so no two decisions race.
- **The charger is the last line of defence:** its default limit for a new car is the slice the controller kept for it, so even a car plugged in while the charger is offline can't break the budget.

## 8. Deep dive: the rules
**Sharing:** sort the charging sessions by cap; with `R` watts and `k` sessions left, a session whose cap fits in `R / k` gets its cap; the rest all get `L = R / k` (rounded down to a watt).

| Charger state | Budgeted as |
|---|---|
| online, charging a car | `max(acknowledged limit, limit in flight)` |
| online, car full | the default 10 kW (a full car needs nothing more) |
| online, idle | 10 kW: a car may plug in at any second and start at the default |
| offline (or not heard from for 60 s) | `max(acknowledged, in flight)`: it may still be using either |

Power to share = `150,000 − the budgets of everything that is not an online charging session`.

**Sending:** for each charging session whose target differs from its acknowledged limit, and with **nothing in flight** for that charger:
- a **decrease**: send now;
- an **increase**: send only if `the sum of every other charger's budget + the new value ≤ 150,000`; otherwise wait for the decreases to land.

**Dry run** (before Arjun: four cars with caps 11, 22, 50 and 50 kW, four idle chargers budgeted at 10 kW each, so 150 − 40 = 110 kW to share: 11 + 22 + 38.5 + 38.5):
1. 18:00:00 Arjun plugs into an idle charger; it starts at the default 10 kW, which was already budgeted. Now three chargers are idle (30 kW) and five cars share 120 kW: 11 and 22 kW in full, and the other 87 kW split three ways, **29 kW** each. Targets: the two big cars 38.5 → 29 kW (decreases), Arjun 10 → 29 kW (an increase).
2. 18:00:00 the two decreases are sent. Arjun's increase would make the budgets 11 + 22 + 38.5 + 38.5 + 29 + 30 = 169 kW: it waits.
3. 18:00:02 both decreases are acknowledged. The budgets with Arjun's new value are now 11 + 22 + 29 + 29 + 29 + 30 = **150 kW**: the increase is sent, and lands at 18:00:04.

At no second did the real limits add up to more than 150 kW, and from 18:00:04 everything is fair again.

**Bookings:** `[s, e)` fits on a charger if, for every interval on it, `s < e2 && s2 < e` is false. A walk-in staying `d` seconds fits if no interval overlaps `[now, now + d)`. An unclaimed booking's interval shrinks to `[s, s + 900)` at `s + 900`.

**Bills:** `2 paise × (stop Wh − start Wh) + 500 paise × max(0, unplug time − full time − 600 s) / 60` (whole minutes).

**Edge cases:**
- A small car (7.4 kW) is still given 10 kW, the default: giving it less would let its charger jump **up** to the default if the car leaves and another plugs in while it is offline.
- All three numbers can be below the level: then everyone gets their cap and power is left over. That's fine; nothing usable is wasted.
- A charger goes offline right after an increase was sent: the controller doesn't know if it landed, so it keeps the **higher** value in the budget until the charger reconnects and reports its limit.

## 9. The simulation: two worlds and twelve planted bugs
`EvSim` runs both worlds, checks every second and at every decision, and then reruns both worlds with each planted bug. `java EvSim /tmp/s116dump.txt` also writes the inputs and decisions for `xcheck.py`.

```java
import java.io.*; import java.util.*;

// One charging site: 8 chargers of 50 kW behind a 150 kW grid connection. A controller shares the power (max-min fair, "water-filling"),
// sends limit commands that take 1-3 s to apply, budgets idle and offline chargers safely, and serves bookings and walk-ins.
// Every second the real limits and draws are checked against the grid; at quiet seconds the limits are checked against a separate truth;
// every booking and walk-in decision is checked against a from-scratch truth; every bill against the real meter.
public class EvSim {
    enum Bug { NONE, NO_REDISTRIBUTE, OFFLINE_NOT_RESERVED, OFFLINE_FAILSAFE_ONLY, NO_WAIT_FOR_DECREASES, INFLIGHT_NOT_COUNTED, FULL_CAR_KEEPS_SHARE,
               IDLE_NOT_RESERVED, BILL_LAST_METER, IDLE_FEE_BY_ARRIVAL, WALKIN_IGNORES_BOOKINGS, NO_GRACE_RELEASE, BOOKING_INCLUSIVE }
    static Bug BUG = Bug.NONE;
    static final int N = 8, CMAX = 50_000, GRID = 150_000, F = 10_000;          // watts; F = the default limit a charger uses on its own
    static final int GRACE = 900, HB = 60, IDLE_GRACE = 600, END = 86_400, HORIZON = END + 4 * 3600;
    static final int[] CARS = {7_400, 11_000, 22_000, 50_000, 100_000, 150_000};
    static PrintWriter dump;

    // ---------- the two allocation methods ----------
    static int[] fill(int[] cap, long avail) {                                // the controller's: sort, give small caps in full, split the rest
        int n = cap.length; Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingInt((Integer i) -> cap[i]).thenComparingInt(i -> i));
        int[] a = new int[n]; long R = avail; int k = n;
        for (int p = 0; p < n; p++) {
            int i = idx[p];
            if (BUG == Bug.NO_REDISTRIBUTE) { a[i] = (int) Math.min(cap[i], avail / n); continue; }
            if ((long) cap[i] * k <= R) { a[i] = cap[i]; R -= cap[i]; k--; }
            else { int lam = (int) (R / k); for (int q = p; q < n; q++) a[idx[q]] = lam; break; }
        }
        return a;
    }
    static int[] truthFill(int[] cap, long avail) {                           // the truth's: the largest level L with sum(min(cap, L)) <= avail
        int lo = 0, hi = 0; for (int c : cap) hi = Math.max(hi, c);
        while (lo < hi) { int mid = (int) (((long) lo + hi + 1) / 2); long s = 0; for (int c : cap) s += Math.min(c, mid); if (s <= avail) lo = mid; else hi = mid - 1; }
        int[] a = new int[cap.length]; for (int i = 0; i < cap.length; i++) a[i] = Math.min(cap[i], lo); return a;
    }

    // ---------- the world ----------
    static final class Driver { int id; boolean booked; int arrive, stay, carMax; long needJ; int reqT, start, end; int bookingId = -1; }
    static final class Session { int tx, driver, charger, startT, carMax, fullT = -1, stopT = -1, booking = -1; long needJ, gotJ, startJ, stopJ; }
    static final class Ev { int id, c, kind, t, tx, wh, cap; Ev(int id, int c, int kind, int t, int tx, int wh, int cap) { this.id = id; this.c = c; this.kind = kind; this.t = t; this.tx = tx; this.wh = wh; this.cap = cap; } }
    static final int START = 0, METER = 1, FULL = 2, STOP = 3;
    static final class Charger { boolean online = true; int limit = F, limitAtOffline; Session s; long meterJ; List<Ev> buffer = new ArrayList<>(); int offSince = -1; }
    static final class Cmd { int c, value, tx, at; Cmd(int c, int value, int tx, int at) { this.c = c; this.value = value; this.tx = tx; this.at = at; } }
    // the controller's view of a charger
    static final class View { boolean online = true; int applied = F, inflight = -1, tx = -1, cap; boolean full; }
    static final class Bill { int startWh, lastWh = -1, stopWh = -1, fullT = -1, fullArr = -1, stopT = -1; }
    // an occupancy interval: a booking or a walk-in, [s, e)
    static final class Occ { int c, s, e, e0, booking = -1; boolean claimed, departed; int departT; }

    static final class World {
        String name; int[][] offline = new int[N][]; double dupP; List<Driver> drivers = new ArrayList<>();
        Map<Integer, List<int[]>> offAt = new HashMap<>(), onAt = new HashMap<>();
    }
    static World make(String name, long seed, boolean flaky) {
        World w = new World(); w.name = name; Random r = new Random(seed); w.dupP = flaky ? 0.25 : 0.1;
        for (int c = 0; c < N; c++) {
            List<int[]> win = new ArrayList<>(); int k = flaky ? 2 + r.nextInt(3) : (r.nextBoolean() ? 1 : 0);
            for (int i = 0; i < k; i++) { int s = 3600 + r.nextInt(END - 7200), len = 300 + r.nextInt(flaky ? 6900 : 1500); win.add(new int[]{s, s + len}); }
            win.sort(Comparator.comparingInt(x -> x[0])); int last = -1;
            for (int[] x : win) if (x[0] > last + 60) { w.offAt.computeIfAbsent(x[0], q -> new ArrayList<>()).add(new int[]{c}); w.onAt.computeIfAbsent(x[1], q -> new ArrayList<>()).add(new int[]{c}); last = x[1]; }
        }
        int id = 0;
        for (int i = 0; i < 80; i++) {
            Driver d = new Driver(); d.id = id++; d.arrive = 5 * 3600 + r.nextInt(18 * 3600); d.stay = 1200 + r.nextInt(3600);
            d.carMax = CARS[r.nextInt(CARS.length)]; d.needJ = (5_000L + r.nextInt(35_000)) * 3600; w.drivers.add(d);
        }
        for (int i = 0; i < 70; i++) {
            Driver d = new Driver(); d.id = id++; d.booked = true; d.reqT = r.nextInt(19 * 3600);
            int st = d.reqT + 600 + r.nextInt(4 * 3600); d.start = Math.max(7 * 3600, (st + 899) / 900 * 900); d.end = d.start + 900 * (2 + r.nextInt(7));
            if (d.end > END) { d.start -= d.end - END; d.end = END; }
            if (d.start < d.reqT + 60) { id--; continue; }
            double u = r.nextDouble();
            d.arrive = u < 0.07 ? -1 : u < 0.85 ? d.start + r.nextInt(GRACE) : d.start + GRACE + r.nextInt(600);
            if (d.arrive >= 0) { int leave = Math.max(d.arrive + 60, d.end - r.nextInt(1200)); d.stay = Math.min(leave, d.end) - d.arrive; }
            d.carMax = CARS[r.nextInt(CARS.length)]; d.needJ = (5_000L + r.nextInt(35_000)) * 3600; w.drivers.add(d);
        }
        return w;
    }

    // ---------- one run ----------
    static long[] run(World w, long cmdSeed, boolean print) {
        Random cr = new Random(cmdSeed);
        Charger[] ch = new Charger[N]; View[] v = new View[N]; for (int c = 0; c < N; c++) { ch[c] = new Charger(); v[c] = new View(); }
        Map<Integer, Bill> bills = new HashMap<>(); Set<Integer> seen = new HashSet<>(); List<Session> sessions = new ArrayList<>();
        List<Cmd> cmds = new ArrayList<>(); List<Occ> occ = new ArrayList<>();          // the system's intervals
        Map<Integer, Occ> byBooking = new HashMap<>();
        Map<Integer, List<Driver>> arrivals = new TreeMap<>(), requests = new TreeMap<>();
        for (Driver d : w.drivers) { if (d.arrive >= 0) arrivals.computeIfAbsent(d.arrive, q -> new ArrayList<>()).add(d); if (d.booked) requests.computeIfAbsent(d.reqT, q -> new ArrayList<>()).add(d); }
        Map<Integer, List<Session>> departures = new HashMap<>();
        int[] evId = {0}; int txSeq = 0;
        long limitOver = 0, drawOver = 0, maxLimitSum = 0, quiet = 0, checked = 0, wrongAlloc = 0, stuck = 0, bookWrong = 0, walkWrong = 0, blocked = 0;
        long walkins = 0, turnedAway = 0, reqs = 0, accepted = 0, noShows = 0, late = 0, dups = 0, sent = 0, lost = 0, offWindows = 0, energyJ = 0;

        java.util.function.BiConsumer<Ev, Integer> deliver = (ev, arr) -> {
            if (dump != null) dump.println("E " + arr + " " + ev.id + " " + ev.c + " " + ev.kind + " " + ev.t + " " + ev.tx + " " + ev.wh);
            if (!seen.add(ev.id)) return;                                              // a re-sent event: already handled
            View x = v[ev.c]; Bill b = bills.computeIfAbsent(ev.tx, q -> new Bill());
            switch (ev.kind) {
                case START -> { b.startWh = ev.wh; x.tx = ev.tx; x.cap = Math.max(F, Math.min(CMAX, ev.cap)); x.full = false; }
                case METER -> b.lastWh = ev.wh;
                case FULL -> { b.fullT = ev.t; b.fullArr = arr; if (x.tx == ev.tx) x.full = true; }
                case STOP -> { b.stopWh = ev.wh; b.stopT = ev.t; if (x.tx == ev.tx) { x.tx = -1; x.full = false; x.applied = F; } }
            }
        };
        java.util.function.Consumer<Ev> emit = ev -> { if (ch[ev.c].online) deliver.accept(ev, ev.t); else ch[ev.c].buffer.add(ev); };

        for (int t = 0; t < HORIZON; t++) {
            // a. connectivity
            for (int[] x : w.offAt.getOrDefault(t, List.of())) { Charger c = ch[x[0]]; c.online = false; c.offSince = t; c.limitAtOffline = c.limit; offWindows++; }
            for (int[] x : w.onAt.getOrDefault(t, List.of())) {
                int c = x[0]; Charger g = ch[c]; g.online = true; g.offSince = -1;
                boolean dup = cr.nextDouble() < w.dupP;
                for (int rep = 0; rep < (dup ? 2 : 1); rep++) for (Ev ev : g.buffer) { if (ev.t + 600 < t && rep == 0) late++; if (rep == 1) dups++; deliver.accept(ev, t); }
                g.buffer.clear(); v[c].online = true; v[c].applied = g.limit; v[c].inflight = -1;    // reconnect: the charger reports its limit
            }
            // b. heartbeat timeout
            for (int c = 0; c < N; c++) if (!ch[c].online && t - ch[c].offSince == HB) v[c].online = false;
            // c. commands due
            for (Iterator<Cmd> it = cmds.iterator(); it.hasNext(); ) {
                Cmd m = it.next(); if (m.at != t) continue; it.remove(); Charger g = ch[m.c];
                if (!g.online) { lost++; continue; }
                if (g.s != null && g.s.tx == m.tx) { g.limit = m.value; if (dump != null) dump.println("L " + t + " " + m.c + " " + g.limit); v[m.c].applied = m.value; }
                if (v[m.c].inflight == m.value) v[m.c].inflight = -1;
            }
            // d. departures
            for (Session s : departures.getOrDefault(t, List.of())) {
                Charger g = ch[s.charger]; s.stopT = t; s.stopJ = g.meterJ; g.s = null; g.limit = F; if (dump != null) dump.println("L " + t + " " + s.charger + " " + F);
                emit.accept(new Ev(evId[0]++, s.charger, STOP, t, s.tx, (int) (g.meterJ / 3600), 0));
                if (s.booking >= 0) { Occ o = byBooking.get(s.booking); o.departed = true; o.departT = t; o.e = t; if (dump != null) dump.println("D " + t + " " + s.booking); }
            }
            // e. no-show release
            for (Occ o : occ) if (o.booking >= 0 && !o.claimed && o.s + GRACE == t) { noShows++; if (BUG != Bug.NO_GRACE_RELEASE) o.e = Math.min(o.e, o.s + GRACE); }
            // f. arrivals
            for (Driver d : arrivals.getOrDefault(t, List.of())) {
                int c = -1; Occ mine = d.bookingId >= 0 ? byBooking.get(d.bookingId) : null;
                if (mine != null && t < mine.s + GRACE) {
                    if (ch[mine.c].s != null) { blocked++; mine = null; }
                    else { c = mine.c; mine.claimed = true; if (dump != null) dump.println("C " + t + " " + d.bookingId); }
                } else mine = null;
                if (c < 0) {                                                              // a walk-in (or a booked driver who lost the booking)
                    walkins++; int want = truthWalkin(occ, t, d.stay, ch); int got = -1;
                    for (int q = 0; q < N && got < 0; q++) {
                        if (ch[q].s != null) continue; boolean ok = true;
                        for (Occ o : occ) if (o.c == q && (BUG == Bug.WALKIN_IGNORES_BOOKINGS ? (o.s <= t && t < o.e) : (t < o.e && o.s < t + d.stay))) { ok = false; break; }
                        if (ok) got = q;
                    }
                    if (got != want) walkWrong++;
                    if (dump != null) dump.println("W " + t + " " + d.stay + " " + got);
                    if (got < 0) { turnedAway++; continue; }
                    c = got; Occ o = new Occ(); o.c = c; o.s = t; o.e = o.e0 = t + d.stay; occ.add(o);
                }
                Session s = new Session(); s.tx = txSeq++; s.driver = d.id; s.charger = c; s.startT = t; s.carMax = d.carMax; s.needJ = d.needJ; s.startJ = ch[c].meterJ;
                s.booking = mine != null ? d.bookingId : -1; ch[c].s = s; sessions.add(s);
                departures.computeIfAbsent(t + d.stay, q -> new ArrayList<>()).add(s);
                emit.accept(new Ev(evId[0]++, c, START, t, s.tx, (int) (ch[c].meterJ / 3600), d.carMax));
            }
            // g. booking requests
            for (Driver d : requests.getOrDefault(t, List.of())) {
                reqs++; int want = truthBook(occ, t, d.start, d.end), got = -1;
                for (int q = 0; q < N && got < 0; q++) {
                    boolean ok = true;
                    for (Occ o : occ) if (o.c == q && (BUG == Bug.BOOKING_INCLUSIVE ? (d.start <= o.e && o.s <= d.end) : (d.start < o.e && o.s < d.end))) { ok = false; break; }
                    if (ok) got = q;
                }
                if (got != want) bookWrong++;
                if (dump != null) dump.println("R " + t + " " + d.id + " " + d.start + " " + d.end + " " + got);
                if (got >= 0) { accepted++; Occ o = new Occ(); o.c = got; o.s = d.start; o.e = o.e0 = d.end; o.booking = d.id; occ.add(o); byBooking.put(d.id, o); d.bookingId = d.id; }
            }
            // h. physics
            long limSum = 0, draw = 0;
            for (int c = 0; c < N; c++) {
                Charger g = ch[c]; limSum += g.limit; Session s = g.s; if (s == null) continue;
                if (s.fullT < 0) {
                    long e = Math.min(Math.min(g.limit, s.carMax), s.needJ - s.gotJ); s.gotJ += e; g.meterJ += e; draw += e; energyJ += e;
                    if (s.gotJ >= s.needJ) { s.fullT = t; emit.accept(new Ev(evId[0]++, c, FULL, t, s.tx, (int) (g.meterJ / 3600), 0)); }
                }
                if (t % 60 == 0) emit.accept(new Ev(evId[0]++, c, METER, t, s.tx, (int) (g.meterJ / 3600), 0));
            }
            maxLimitSum = Math.max(maxLimitSum, limSum); if (limSum > GRID) limitOver++; if (draw > GRID) drawOver++;
            // i. the controller
            int[] budget = new int[N]; long reserve = 0; List<Integer> act = new ArrayList<>();
            for (int c = 0; c < N; c++) {
                View x = v[c]; int up = BUG == Bug.INFLIGHT_NOT_COUNTED ? x.applied : Math.max(x.applied, x.inflight);
                if (!x.online) budget[c] = BUG == Bug.OFFLINE_NOT_RESERVED ? 0 : BUG == Bug.OFFLINE_FAILSAFE_ONLY ? F : up;
                else if (x.tx < 0) budget[c] = BUG == Bug.IDLE_NOT_RESERVED ? 0 : F;
                else { budget[c] = up; act.add(c); continue; }
                reserve += budget[c];
            }
            int[] caps = new int[act.size()]; for (int i = 0; i < caps.length; i++) { View x = v[act.get(i)]; caps[i] = x.full && BUG != Bug.FULL_CAR_KEEPS_SHARE ? F : x.cap; }
            int[] target = fill(caps, GRID - reserve); boolean settled = true;
            for (int c = 0; c < N; c++) if (v[c].inflight >= 0) settled = false;          // a command still travelling, even to a charger now offline
            for (int i = 0; i < caps.length; i++) {
                int c = act.get(i); View x = v[c]; int tg = target[i];
                if (tg == x.applied && x.inflight < 0) continue;
                settled = false;
                if (x.inflight >= 0) continue;                                                       // one command at a time per charger
                if (tg > x.applied && BUG != Bug.NO_WAIT_FOR_DECREASES) {
                    long sum = 0; for (int q = 0; q < N; q++) sum += q == c ? Math.max(tg, budget[q]) : budget[q];
                    if (sum > GRID) continue;                                                         // wait until the decreases have landed
                }
                if (tg == x.applied) continue;
                cmds.add(new Cmd(c, tg, x.tx, t + 1 + cr.nextInt(3))); x.inflight = tg; budget[c] = BUG == Bug.INFLIGHT_NOT_COUNTED ? x.applied : Math.max(x.applied, tg); sent++;
            }
            // j. quiet seconds: compare with the truth computed from the real state
            boolean agree = true; for (int c = 0; c < N; c++) if (v[c].online != ch[c].online) agree = false;
            if (agree && settled) {
                quiet++; List<Integer> ra = new ArrayList<>(); long rres = 0;
                for (int c = 0; c < N; c++) { Charger g = ch[c]; if (!g.online) rres += g.limitAtOffline; else if (g.s == null) rres += F; else ra.add(c); }
                int[] rc = new int[ra.size()]; for (int i = 0; i < rc.length; i++) { Session s = ch[ra.get(i)].s; rc[i] = s.fullT >= 0 ? F : Math.max(F, Math.min(CMAX, s.carMax)); }
                int[] tr = truthFill(rc, GRID - rres); checked += rc.length;
                for (int i = 0; i < rc.length; i++) if (ch[ra.get(i)].limit != tr[i]) wrongAlloc++;
                if (dump != null) { StringBuilder sb = new StringBuilder("Q " + t + " " + (GRID - rres)); for (int i = 0; i < rc.length; i++) sb.append(' ').append(rc[i]).append(':').append(ch[ra.get(i)].limit);
                    String q = sb.substring(sb.indexOf(" ", 2)); if (!q.equals(dumpLastQ)) { dump.println(sb); dumpLastQ = q; } }   // only when it changed
            } else if (agree) { boolean anyInflight = false; for (int c = 0; c < N; c++) if (v[c].inflight >= 0) anyInflight = true; if (!anyInflight) stuck++; }
        }
        // bills
        long billWrong = 0, billed = 0;
        for (Session s : sessions) {
            int truth = bill((int) (s.stopJ / 3600) - (int) (s.startJ / 3600), s.fullT, s.stopT);
            Bill b = bills.get(s.tx); int wh = (BUG == Bug.BILL_LAST_METER ? (b.lastWh >= 0 ? b.lastWh : b.startWh) : b.stopWh) - b.startWh;
            int got = bill(wh, BUG == Bug.IDLE_FEE_BY_ARRIVAL ? b.fullArr : b.fullT, b.stopT); billed += got;
            if (got != truth) billWrong++;
            if (dump != null) dump.println("S " + s.tx + " " + s.startJ + " " + s.stopJ + " " + s.fullT + " " + s.stopT + " " + got);
        }
        if (print) {
            System.out.printf("%s: %d sessions, %,d kWh delivered, %d walk-in requests (%d turned away), %d booking requests (%d accepted, %d no-shows),%n", w.name, sessions.size(), energyJ / 3_600_000, walkins, turnedAway, reqs, accepted, noShows);
            System.out.printf("  %d offline windows, %d events uploaded over 10 min late, %d re-sent, %d limit commands (%d lost); highest sum of limits %,d W of %,d%n", offWindows, late, dups, sent, lost, maxLimitSum, GRID);
            System.out.printf("  billed Rs %,.2f; quiet seconds %,d (%,d limits checked)%n", billed / 100.0, quiet, checked);
        }
        return new long[]{limitOver, drawOver, wrongAlloc, stuck, billWrong, bookWrong, walkWrong, blocked};
    }
    static String dumpLastQ = null;
    static int bill(int wh, int fullT, int stopT) { int idleMin = fullT < 0 ? 0 : Math.max(0, stopT - fullT - IDLE_GRACE) / 60; return 2 * wh + 500 * idleMin; }  // paise: Rs 20/kWh, Rs 5 a full idle minute

    // the truths, from scratch: every interval's effective end is worked out again from what happened
    static int effEnd(Occ o, int now) {
        if (o.booking < 0) return o.e0;                                            // a walk-in: the stay it asked for
        if (o.departed) return o.departT;                                          // a booking used and finished
        if (o.claimed) return o.e0;                                                // in use: the whole booking
        return now >= o.s + GRACE ? o.s + GRACE : o.e0;                            // a no-show is released after the grace
    }
    static int truthWalkin(List<Occ> occ, int t, int stay, Charger[] ch) {
        for (int q = 0; q < N; q++) {
            if (ch[q].s != null) continue; boolean ok = true;
            for (Occ o : occ) if (o.c == q && t < effEnd(o, t) && o.s < t + stay) { ok = false; break; }
            if (ok) return q;
        }
        return -1;
    }
    static int truthBook(List<Occ> occ, int t, int s, int e) {
        for (int q = 0; q < N; q++) {
            boolean ok = true;
            for (Occ o : occ) if (o.c == q && s < effEnd(o, t) && o.s < e) { ok = false; break; }
            if (ok) return q;
        }
        return -1;
    }

    public static void main(String[] args) throws IOException {
        System.out.println("== the allocation rule (water-filling), by hand ==");
        int[][] demo = {{10_000, 11_000, 22_000, 50_000, 50_000}, {50_000, 50_000, 50_000, 50_000}, {10_000, 50_000}};
        long[] av = {110_000, 150_000, 150_000};
        for (int i = 0; i < demo.length; i++) System.out.println("  caps " + Arrays.toString(demo[i]) + ", " + av[i] + " W to share -> " + Arrays.toString(fill(demo[i], av[i])) + " (truth " + Arrays.toString(truthFill(demo[i], av[i])) + ")");
        System.out.println("  3 offline chargers last at 40,000 W each, 2 idle: 150,000 - 120,000 - 20,000 = 10,000 W left for 3 cars -> " + Arrays.toString(fill(new int[]{50_000, 50_000, 50_000}, 10_000)));
        System.out.println("== bookings are half-open: [10:00, 11:00) and [11:00, 12:00) touch but don't overlap ==");
        System.out.println("  10:00-11:00 vs 11:00-12:00 overlap? " + (36000 < 43200 && 39600 < 39600) + "; 10:00-11:00 vs 10:45-11:30 overlap? " + (36000 < 41400 && 38700 < 39600));
        System.out.println("  a bill: 23,456 Wh, full at 10:00:00, unplugged at 10:25:59 -> " + bill(23_456, 36_000, 36_000 + 1559) + " paise (15 idle minutes after the 10-minute grace)");

        World[] ws = {make("normal day", 116_001, false), make("flaky network", 116_002, true)};
        String[] names = {"limit-sum over grid (s)", "draw over grid (s)", "wrong limits", "stuck seconds", "wrong bills", "wrong booking decisions", "wrong walk-in decisions", "booked drivers blocked"};
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        for (World w : ws) {
            dumpLastQ = null;
            if (dump != null) dump.println("WORLD " + w.name);
            long[] r = run(w, 7_116, true); StringBuilder sb = new StringBuilder("  checks:");
            for (int i = 0; i < r.length; i++) sb.append(i == 0 ? " " : ", ").append(names[i]).append(' ').append(r[i]);
            System.out.println(sb);
        }
        if (dump != null) { dump.close(); dump = null; }
        System.out.println("== planted bugs (normal day / flaky network; only the checks that failed) ==");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; BUG = b; StringBuilder sb = new StringBuilder(); boolean any = false;
            for (World w : ws) {
                long[] r = run(w, 7_116, false); StringBuilder p = new StringBuilder();
                for (int i = 0; i < r.length; i++) if (r[i] != 0) { p.append(p.length() > 0 ? ", " : "").append(names[i]).append(' ').append(r[i]); any = true; }
                sb.append(sb.length() > 0 ? " / " : "").append(p.length() > 0 ? p : "nothing");
            }
            if (any) caught++;
            System.out.println("  " + b + ": " + sb);
        }
        BUG = Bug.NONE;
        System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== the allocation rule (water-filling), by hand ==
  caps [10000, 11000, 22000, 50000, 50000], 110000 W to share -> [10000, 11000, 22000, 33500, 33500] (truth [10000, 11000, 22000, 33500, 33500])
  caps [50000, 50000, 50000, 50000], 150000 W to share -> [37500, 37500, 37500, 37500] (truth [37500, 37500, 37500, 37500])
  caps [10000, 50000], 150000 W to share -> [10000, 50000] (truth [10000, 50000])
  3 offline chargers last at 40,000 W each, 2 idle: 150,000 - 120,000 - 20,000 = 10,000 W left for 3 cars -> [3333, 3333, 3333]
== bookings are half-open: [10:00, 11:00) and [11:00, 12:00) touch but don't overlap ==
  10:00-11:00 vs 11:00-12:00 overlap? false; 10:00-11:00 vs 10:45-11:30 overlap? true
  a bill: 23,456 Wh, full at 10:00:00, unplugged at 10:25:59 -> 54412 paise (15 idle minutes after the 10-minute grace)
normal day: 104 sessions, 1,581 kWh delivered, 110 walk-in requests (42 turned away), 70 booking requests (55 accepted, 19 no-shows),
  4 offline windows, 15 events uploaded over 10 min late, 0 re-sent, 396 limit commands (0 lost); highest sum of limits 150,000 W of 150,000
  billed Rs 37,354.22; quiet seconds 99,985 (326,154 limits checked)
  checks: limit-sum over grid (s) 0, draw over grid (s) 0, wrong limits 0, stuck seconds 0, wrong bills 0, wrong booking decisions 0, wrong walk-in decisions 0, booked drivers blocked 0
flaky network: 96 sessions, 1,516 kWh delivered, 103 walk-in requests (51 turned away), 70 booking requests (58 accepted, 14 no-shows),
  24 offline windows, 539 events uploaded over 10 min late, 35 re-sent, 419 limit commands (0 lost); highest sum of limits 150,000 W of 150,000
  billed Rs 35,224.50; quiet seconds 98,795 (274,316 limits checked)
  checks: limit-sum over grid (s) 0, draw over grid (s) 0, wrong limits 0, stuck seconds 0, wrong bills 0, wrong booking decisions 0, wrong walk-in decisions 0, booked drivers blocked 0
== planted bugs (normal day / flaky network; only the checks that failed) ==
  NO_REDISTRIBUTE: wrong limits 141498 / wrong limits 128442
  OFFLINE_NOT_RESERVED: limit-sum over grid (s) 846, draw over grid (s) 841, wrong limits 2262 / limit-sum over grid (s) 19586, draw over grid (s) 494, wrong limits 54960
  OFFLINE_FAILSAFE_ONLY: limit-sum over grid (s) 843, draw over grid (s) 314, wrong limits 2262 / limit-sum over grid (s) 6686, wrong limits 31472
  NO_WAIT_FOR_DECREASES: limit-sum over grid (s) 67, draw over grid (s) 5 / limit-sum over grid (s) 52, draw over grid (s) 6
  INFLIGHT_NOT_COUNTED: nothing / limit-sum over grid (s) 1
  FULL_CAR_KEEPS_SHARE: wrong limits 154249 / wrong limits 119189
  IDLE_NOT_RESERVED: limit-sum over grid (s) 30160, draw over grid (s) 9, wrong limits 73778 / limit-sum over grid (s) 28311, draw over grid (s) 15, wrong limits 78071
  BILL_LAST_METER: wrong bills 54 / wrong bills 52
  IDLE_FEE_BY_ARRIVAL: nothing / wrong bills 6
  WALKIN_IGNORES_BOOKINGS: wrong walk-in decisions 40, booked drivers blocked 26 / wrong walk-in decisions 41, booked drivers blocked 31
  NO_GRACE_RELEASE: wrong walk-in decisions 41 / wrong booking decisions 1, wrong walk-in decisions 49
  BOOKING_INCLUSIVE: wrong booking decisions 14 / wrong booking decisions 14
caught 12 of 12
```

**Reading the output:**
- **The demo:** five caps sharing 110 kW give 10, 11 and 22 kW in full and 33.5 kW to the two big cars; four big cars on 150 kW get 37.5 kW each; and three offline chargers holding 40 kW each with two idle ones leave only 10 kW for three cars. The formula gives 3,333 W each, **below the default**: that state can't happen under the rules, because the budgets would already have added up to more than the grid before those chargers went offline (3 × 40 + 2 × 10 + 3 × 10 = 170 kW). It is there to show what the invariant protects you from; the practice set's C3 reports such a state as "over budget".
- **Normal day:** 104 sessions, 1,581 kWh; 42 of 110 walk-in requests turned away; 55 of 70 bookings accepted, 19 no-shows. The highest sum of real limits was exactly **150,000 W**, never more. About 100,000 quiet seconds with 326,154 limits checked: **0 wrong**, 0 stuck, 0 wrong bills, 0 wrong booking or walk-in decisions, 0 booked drivers blocked.
- **Flaky network:** 24 offline windows, 539 events uploaded more than 10 minutes late, 35 re-sent; still all zeros.
- **Each bug and what caught it:**
  - `NO_REDISTRIBUTE`: an equal share capped at each car's cap, the leftover never handed on: wrong limits at most quiet seconds.
  - `OFFLINE_NOT_RESERVED`, `OFFLINE_FAILSAFE_ONLY`: an offline charger budgeted at 0 or at the default instead of its last limit: the grid **is** exceeded (in limits, and in real power).
  - `NO_WAIT_FOR_DECREASES`: increases sent with the decreases: for 1 to 3 seconds at a time the limits add up to more than the grid.
  - `INFLIGHT_NOT_COUNTED`: weak (0 and 1), see the header.
  - `FULL_CAR_KEEPS_SHARE`: a full car keeps its share: the others get less than fair.
  - `IDLE_NOT_RESERVED`: idle chargers budgeted at 0: every new car starts at 10 kW on top of a full budget.
  - `BILL_LAST_METER`: energy from the last minute-by-minute reading instead of the stop reading: up to a minute of energy missing.
  - `IDLE_FEE_BY_ARRIVAL`: idle time counted from when the event arrived: only offline chargers show it (flaky world).
  - `WALKIN_IGNORES_BOOKINGS`: a walk-in is put on a charger booked before they leave; booked drivers then find it taken (26 and 31).
  - `NO_GRACE_RELEASE`: a no-show's charger stays held for the whole booking: walk-ins turned away for nothing.
  - `BOOKING_INCLUSIVE`: `<=` instead of `<`: back-to-back bookings refused (14 and 14).

**The independent check** in Python reads the dump and redoes four things with other methods: shares by repeated rounds, limit sums from the change log, bills from the deduplicated events, decisions from the intervals:

```python
# Independent check from EvSim's dump, in Python: (1) every quiet allocation re-shared by repeated rounds of "give everyone under the
# equal share their cap"; (2) the sum of all limits, second by second, against the grid; (3) every bill from the deduplicated events and
# from the real meter; (4) every booking and walk-in decision replayed from the intervals.
import sys
GRID, F, GRACE, IDLE_GRACE = 150_000, 10_000, 900, 600
SENS = sys.argv[2] if len(sys.argv) > 2 else ''          # 'share', 'lastmeter' or 'inclusive': a deliberately wrong rule, to see that the check can fail

def share(caps, avail):
    if SENS == 'share': return [min(c, avail // len(caps)) for c in caps] if caps else []
    left, out, R = set(range(len(caps))), [0] * len(caps), avail
    while left:
        s = R // len(left); small = [i for i in left if caps[i] <= s]
        if not small:
            for i in left: out[i] = s
            break
        for i in small: out[i] = caps[i]; R -= caps[i]; left.remove(i)
    return out

def bill(wh, full, stop): return 2 * wh + 500 * ((max(0, stop - full - IDLE_GRACE) // 60) if full >= 0 else 0)

worlds, cur = [], None
for line in open(sys.argv[1]):
    p = line.split()
    if p[0] == 'WORLD': cur = {'name': ' '.join(p[1:]), 'lines': []}; worlds.append(cur)
    else: cur['lines'].append(p)
for w in worlds:
    qd = qbad = 0; lim = [F] * 8; byT = {}; seen = set(); ev = {}; sb = sb2 = ns = 0; dec = dbad = 0; occ = []; byb = {}
    for p in w['lines']:
        k = p[0]
        if k == 'Q':
            caps = [int(x.split(':')[0]) for x in p[3:]]; got = [int(x.split(':')[1]) for x in p[3:]]; qd += 1; qbad += share(caps, int(p[2])) != got
        elif k == 'L': byT.setdefault(int(p[1]), []).append((int(p[2]), int(p[3])))
        elif k == 'E':
            i = int(p[2])
            if i in seen: continue
            seen.add(i); kind, t, tx, wh = int(p[4]), int(p[5]), int(p[6]), int(p[7]); b = ev.setdefault(tx, {})
            if kind == 0: b['start'] = wh
            elif kind == 1: b['last'] = wh
            elif kind == 2: b['full'] = t
            else: b['stop'], b['stopT'] = wh, t
        elif k == 'S':
            tx, sJ, eJ, full, stop, jb = map(int, p[1:]); ns += 1; b = ev[tx]
            truth = bill(eJ // 3600 - sJ // 3600, full, stop)
            wh = (b.get('last', b['start']) if SENS == 'lastmeter' else b['stop']) - b['start']
            sb += truth != jb; sb2 += bill(wh, b.get('full', -1), b['stopT']) != jb
        elif k in 'RW':
            t = int(p[1])
            def eff(o):
                if o['b'] < 0: return o['e']
                if o.get('dep') is not None: return o['dep']
                if o.get('claimed'): return o['e']
                return o['s'] + GRACE if t >= o['s'] + GRACE else o['e']
            if k == 'R': s, e, got = int(p[3]), int(p[4]), int(p[5])
            else: s, e, got = t, t + int(p[2]), int(p[3])
            lo = (lambda o: s <= eff(o) and o['s'] <= e) if SENS == 'inclusive' and k == 'R' else (lambda o: (s if k == 'R' else t) < eff(o) and o['s'] < e)
            want = next((c for c in range(8) if not any(o['c'] == c and lo(o) for o in occ)), -1)
            dec += 1; dbad += want != got
            if got >= 0:
                o = {'c': got, 's': s, 'e': e, 'b': int(p[2]) if k == 'R' else -1}; occ.append(o)
                if k == 'R': byb[o['b']] = o
        elif k == 'C': byb[int(p[2])]['claimed'] = True
        elif k == 'D': byb[int(p[2])]['dep'] = int(p[1])
    mx = over = 0
    for t in sorted(byT):
        for c, v in byT[t]: lim[c] = v
        s = sum(lim); mx = max(mx, s); over += s > GRID
    print(f"{w['name']}: allocations {qd:,} re-shared, differing {qbad}; limit sums: highest {mx:,} W, seconds over the grid {over}; "
          f"bills {ns}: Java vs real meter differ {sb}, Java vs Python from events differ {sb2}; booking and walk-in decisions {dec}, differing {dbad}")
```

```text
normal day: allocations 258 re-shared, differing 0; limit sums: highest 150,000 W, seconds over the grid 0; bills 104: Java vs real meter differ 0, Java vs Python from events differ 0; booking and walk-in decisions 180, differing 0
flaky network: allocations 234 re-shared, differing 0; limit sums: highest 150,000 W, seconds over the grid 0; bills 96: Java vs real meter differ 0, Java vs Python from events differ 0; booking and walk-in decisions 173, differing 0
-- with a wrong rule each (to see that the check can fail):
[share] normal day: allocations 258 re-shared, differing 205; limit sums: highest 150,000 W, seconds over the grid 0; bills 104: Java vs real meter differ 0, Java vs Python from events differ 0; booking and walk-in decisions 180, differing 0
[share] flaky network: allocations 234 re-shared, differing 183; limit sums: highest 150,000 W, seconds over the grid 0; bills 96: Java vs real meter differ 0, Java vs Python from events differ 0; booking and walk-in decisions 173, differing 0
[lastmeter] normal day: allocations 258 re-shared, differing 0; limit sums: highest 150,000 W, seconds over the grid 0; bills 104: Java vs real meter differ 0, Java vs Python from events differ 54; booking and walk-in decisions 180, differing 0
[lastmeter] flaky network: allocations 234 re-shared, differing 0; limit sums: highest 150,000 W, seconds over the grid 0; bills 96: Java vs real meter differ 0, Java vs Python from events differ 52; booking and walk-in decisions 173, differing 0
[inclusive] normal day: allocations 258 re-shared, differing 0; limit sums: highest 150,000 W, seconds over the grid 0; bills 104: Java vs real meter differ 0, Java vs Python from events differ 0; booking and walk-in decisions 180, differing 11
[inclusive] flaky network: allocations 234 re-shared, differing 0; limit sums: highest 150,000 W, seconds over the grid 0; bills 96: Java vs real meter differ 0, Java vs Python from events differ 0; booking and walk-in decisions 173, differing 14
```

## 10. Deep dive: sharing the power, and why the order of commands matters
- **Equal is not fair:** an equal 30 kW for five cars wastes 19 kW on the 11 kW car. Max-min fairness gives every car as much as possible **subject to** no car being able to get more without taking from a car that has less.
- **Why decreases first:** each charger obeys a new limit 1–3 s after it is sent. If an increase lands before a decrease, both old and new values are in force for a moment, and the breaker sees the sum (`NO_WAIT_FOR_DECREASES`: 67 and 52 seconds over).
- **Why count the command in flight:** the controller can't see whether a command has landed until it is acknowledged; until then the charger might use either value. Budgeting the higher one is the only safe choice (`INFLIGHT_NOT_COUNTED`).
- **Why one command at a time per charger:** two commands to one charger can overtake each other on the way; the charger would end up with the older one. Waiting for the acknowledgement keeps the order.
- **What "settled" means:** nothing in flight, the controller's view right, and every limit at its target. In the correct runs 99,985 (normal day) and 98,795 (flaky network) of the 100,800 simulated seconds were settled, and every limit then matched the truth.

## 11. Deep dive: computing the shares, timed
Three ways to share among `n` sessions:

```java
import java.util.*;
// Three ways to share a site's power among n sessions, timed: sort + one pass, bisection on the level, and 100 W steps round-robin
public class EvBench {
    static int[] sorted(int[] cap, long avail) {
        int n = cap.length; Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingInt((Integer i) -> cap[i]).thenComparingInt(i -> i));
        int[] a = new int[n]; long R = avail; int k = n;
        for (int p = 0; p < n; p++) { int i = idx[p]; if ((long) cap[i] * k <= R) { a[i] = cap[i]; R -= cap[i]; k--; } else { int lam = (int) (R / k); for (int q = p; q < n; q++) a[idx[q]] = lam; break; } }
        return a;
    }
    static int[] bisect(int[] cap, long avail) {
        int lo = 0, hi = 0; for (int c : cap) hi = Math.max(hi, c);
        while (lo < hi) { int mid = (int) (((long) lo + hi + 1) / 2); long s = 0; for (int c : cap) s += Math.min(c, mid); if (s <= avail) lo = mid; else hi = mid - 1; }
        int[] a = new int[cap.length]; for (int i = 0; i < cap.length; i++) a[i] = Math.min(cap[i], lo); return a;
    }
    static int[] steps(int[] cap, long avail) {                       // hand out 100 W at a time to everyone not yet at its cap
        int[] a = new int[cap.length]; long R = avail; boolean moved = true;
        while (moved) { moved = false; for (int i = 0; i < cap.length; i++) if (a[i] + 100 <= cap[i] && R >= 100 * (long) cap.length) { a[i] += 100; R -= 100; moved = true; } if (R < 100L * cap.length) break; }
        return a;
    }
    public static void main(String[] args) {
        Random r = new Random(116); int[] CARS = {10_000, 11_000, 22_000, 50_000};
        for (int n : new int[]{8, 100, 1000}) {
            int[][] caps = new int[64][n]; long[] av = new long[64];
            for (int j = 0; j < 64; j++) { long s = 0; for (int i = 0; i < n; i++) { caps[j][i] = CARS[r.nextInt(4)]; s += caps[j][i]; } av[j] = s / 2; }
            boolean same = true; for (int j = 0; j < 64; j++) same &= Arrays.equals(sorted(caps[j], av[j]), bisect(caps[j], av[j]));
            System.out.printf("n = %,d sessions (sort and bisection agree on 64 cases: %b)%n", n, same);
            for (int m = 0; m < 3; m++) {
                String name = m == 0 ? "sort + one pass" : m == 1 ? "bisection on the level" : "100 W steps (approximate)"; long sink = 0, best = Long.MAX_VALUE;
                for (int round = 0; round < 6; round++) {                      // round 0 warms the JIT up; the best of rounds 1-5 is printed
                    long t0 = System.nanoTime(), ops = 0;
                    while (System.nanoTime() - t0 < 150_000_000L) { int j = (int) (ops & 63); int[] a = m == 0 ? sorted(caps[j], av[j]) : m == 1 ? bisect(caps[j], av[j]) : steps(caps[j], av[j]); sink += a[0]; ops++; }
                    if (round > 0) best = Math.min(best, (System.nanoTime() - t0) / ops);
                }
                if (sink == 42) System.out.print("");
                System.out.printf("  %-24s %,12d ns per allocation (best of 5 rounds of 150 ms)%n", name, best);
            }
        }
    }
}
```

Real output (JDK 21):

```text
n = 8 sessions (sort and bisection agree on 64 cases: true)
  sort + one pass                   110 ns per allocation (best of 5 rounds of 150 ms)
  bisection on the level            124 ns per allocation (best of 5 rounds of 150 ms)
  100 W steps (approximate)        1,088 ns per allocation (best of 5 rounds of 150 ms)
n = 100 sessions (sort and bisection agree on 64 cases: true)
  sort + one pass                 5,273 ns per allocation (best of 5 rounds of 150 ms)
  bisection on the level            298 ns per allocation (best of 5 rounds of 150 ms)
  100 W steps (approximate)       11,285 ns per allocation (best of 5 rounds of 150 ms)
n = 1,000 sessions (sort and bisection agree on 64 cases: true)
  sort + one pass                70,984 ns per allocation (best of 5 rounds of 150 ms)
  bisection on the level          2,594 ns per allocation (best of 5 rounds of 150 ms)
  100 W steps (approximate)      101,696 ns per allocation (best of 5 rounds of 150 ms)
```

- **For a site of 8,** all three take nanoseconds to about a microsecond: choose the clearest.
- **Sort + one pass** (105–116 / 4,987–5,815 / 63,952–73,819 ns for 8 / 100 / 1,000): O(n log n). Here it sorts boxed `Integer` indexes with a comparator, which is most of its cost at 100 and 1,000.
- **Bisection on the level** (124–144 / 298–335 / 2,563–2,874 ns): about 16 passes over a plain `int[]`, which the JIT runs very fast; the fastest at 100 and 1,000, and the easiest to prove (it **is** the definition: the largest level that fits).
- **100 W steps** (993–1,287 / 11,285–15,143 / 98,387–113,840 ns): hands out power in small steps; slow and only approximate (it stops within a step of the right answer). Don't.
- A depot of 1,000 chargers re-sharing on every change is still only microseconds of work: the costs are the commands and their delays, not the arithmetic.

## 12. Deep dive: offline chargers and the default limit
- **What a charger does without the network:** keeps the last limit it was given for the running session, and uses its **default** for a new car (in OCPP, a default profile can be set ahead of time, from memory). The controller sets the default to the slice it has kept for that charger (10 kW here).
- **What the controller does:** after 60 s of silence it stops sharing with that charger, but keeps its whole budget reserved. The others get less until it comes back. That is the price of safety (`OFFLINE_NOT_RESERVED`, `OFFLINE_FAILSAFE_ONLY` both exceed the grid).
- **Why the default must be the floor:** if a car could be given less than the default, a charger whose car leaves would jump **up** to the default on the next car; so every session gets at least 10 kW and the budget only ever goes down when a car leaves.
- **Reconnecting:** the charger uploads its buffered events in order (a duplicate upload is harmless: events are kept by id) and reports its present limit; anything the controller had in flight to it is forgotten.
- **Where to run the controller:** in the cloud it fails when the site's internet does, and then every charger falls back to its default (80 kW in all, safe but slow). A small site computer keeps sharing during an internet outage; many operators do one or the other (from memory).

## 13. Failures
| Failure | What happens | What saves you |
|---|---|---|
| A charger loses its connection | the controller can't change its limit | it keeps its budget; the charger keeps its limit or uses its default |
| A command is lost | the charger keeps its old limit | the higher of old and new stays budgeted until it reconnects and reports |
| Commands overtake each other | the wrong limit wins | one command in flight per charger |
| Increase before decrease | the breaker trips | decreases first; increases only when everything fits |
| A whole site's internet goes down | no sharing from the cloud | every charger at its default (80 kW in all), or a site computer |
| Events uploaded twice | double energy? | events kept by id; bills from start and stop readings |
| Events uploaded hours late | idle fee and bill wrong? | times taken from the events, not their arrival |
| A booked driver doesn't come | the charger stands empty | released 900 s after the start |
| A walk-in stays too long | the booked driver finds it taken | walk-ins only where nothing is booked before they leave; idle fees; the app finds the booked driver another charger |
| The controller crashes | limits stay as they are | a new controller starts by reading every charger's limit and budgeting it |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `Arrays.sort(Integer[], Comparator.comparingInt(...).thenComparingInt(...))` | sessions sorted by cap, ties by index |
| `(long) cap * k <= R` | the comparison done in `long`, so it can't overflow |
| `Math.min` / `Math.max` | caps, budgets, the default floor |
| `HashSet<Integer>.add` | `false` for an event id already handled: deduplication |
| `TreeMap` | drivers by arrival second, in time order |
| `Iterator.remove()` | dropping a command from the list once it lands |
| `java.util.function.BiConsumer` / `Consumer` | the "deliver an event" and "emit an event" steps as small functions |
| `int e0` in `Occ` | the truth keeps each interval's original end, so it can work the end out again from what happened |
| `Random(seed)` | the same world every run |

## 15. Common mistakes
1. **Sharing equally** instead of max-min fairly (`NO_REDISTRIBUTE`).
2. **Sending all new limits at once** (`NO_WAIT_FOR_DECREASES`).
3. **Budgeting only acknowledged limits** (`INFLIGHT_NOT_COUNTED`).
4. **Forgetting unreachable chargers** (`OFFLINE_NOT_RESERVED`) or budgeting them at the default (`OFFLINE_FAILSAFE_ONLY`).
5. **Treating idle chargers as 0 W** (`IDLE_NOT_RESERVED`): a car can plug in any second.
6. **Leaving a full car its share** (`FULL_CAR_KEEPS_SHARE`).
7. **Closed intervals for bookings** (`BOOKING_INCLUSIVE`).
8. **Holding a no-show's charger** for the whole booking (`NO_GRACE_RELEASE`).
9. **Letting walk-ins onto booked chargers** (`WALKIN_IGNORES_BOOKINGS`).
10. **Billing from the last periodic reading** (`BILL_LAST_METER`), or from arrival times (`IDLE_FEE_BY_ARRIVAL`).
11. **Testing sharing only when nothing is changing:** the overloads happen in the seconds between commands.

## 16. Every-corner checklist
- [ ] Sum of budgets ≤ grid at every second, including commands in flight and offline chargers.
- [ ] Decreases before increases; one command in flight per charger.
- [ ] Offline chargers at their highest possible limit; idle chargers at the default; the default is the floor.
- [ ] Shares: small caps in full, the rest equal; `long` arithmetic; ties broken the same way.
- [ ] Bookings half-open; back-to-back allowed; released at start + 900 s.
- [ ] Walk-ins: nothing on the charger over `[now, now + stay)`.
- [ ] Events deduplicated by id; bills from start and stop readings; times from the events.
- [ ] Tests: real limits every second, a separate truth at quiet seconds, every decision, every bill.

## 17. Interview questions with answers
1. **How do you share 150 kW among 8 chargers of 50 kW?** Max-min fair: give cars whose cap is below the equal share their cap, split the rest equally among the others, recursively; a full car gets only the default.
2. **What's the danger when changing limits?** Commands take time; if an increase lands before a decrease, the total briefly exceeds the grid. Decrease first; increase only when every limit that might be in force, with the new one, fits.
3. **A charger is offline. What do you do?** Keep its last limit (or a command in flight, if higher) in the budget and share the rest among the others; it keeps charging with its own limit or default.
4. **Why a default limit on the charger?** So a car plugged in while the charger can't reach the server still charges, at a power that was already budgeted.
5. **How do bookings work with no-shows?** Half-open intervals; a booking is held from its start for a grace (900 s here) and released if nobody claims it.
6. **How do walk-ins and bookings live together?** A walk-in says how long they'll stay and gets only a charger with nothing booked before then; idle fees push them out on time.
7. **How do you bill a session if the charger was offline?** From its start and stop meter readings, in the events it uploads later, deduplicated by id; idle time from the event times.
8. **How fast is the sharing computation?** Microseconds even for 1,000 chargers (2,563–2,874 ns by bisection here); the real latency is the commands.
9. **Where does the controller run?** One per site, single-threaded; in the cloud for simplicity, or on a site computer to keep sharing when the internet fails.
10. **How would you test it?** Simulate second by second with command delays and offline chargers; check real limits against the grid every second, compare quiet seconds with a separate truth, plant bugs.

## 18. Scenario-based questions
1. **"The main breaker tripped twice last week at 18:00."** Look for increases sent before decreases landed, or a charger budgeted at 0 while offline; replay the command log against the limit sums second by second.
2. **"Drivers complain of 3 kW charging during a mobile network outage."** Three chargers went offline holding big budgets; the others shared what was left. Lower the budget the controller gives each session when the network is unreliable, or add a site computer.
3. **"A booked driver arrived and the charger was taken."** A walk-in overstayed or was placed wrongly; check that walk-ins are only placed when nothing is booked before they leave, and move the booked driver to another free charger.
4. **"Idle fees went up hugely after an outage."** Idle time counted from when the "full" event arrived; use the event time.
5. **"The operator wants to add a 200 kWh battery at the site."** The battery is another source: the grid limit becomes `grid + battery discharge power` while the battery has charge; the controller adds it to the power to share.
6. **"A fleet wants guaranteed 30 kW for its vans at night."** Give those sessions a priority or a minimum before water-filling the rest; check that the guaranteed sum plus all defaults still fits the grid.

## 19. Practice tasks and quick revision
**Practice:** [Day 116 practice problems](day-116-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems (sharing the power, which commands may be sent now, the budget of a site, booking on half-open intervals, placing a walk-in, and a bill from charger events).

**Tasks:**
1. Add **priorities**: fleet sessions get their cap first. What does max-min fairness mean now?
2. Make the default limit **per charger** (the controller sets it ahead of time). What changes when a charger goes offline?
3. Add a **queue** for walk-ins when the site is full. Who gets the next free charger, and how long is it held?

**Quick revision:**
- Small caps in full, the rest equal: water-filling; full cars get the default.
- Budget = what might be in force: acknowledged or in flight, whichever is higher; offline keeps it; idle = default.
- Decreases now; increases when everything fits; one command in flight per charger.
- Bookings `[s, e)`; released at `s + 900`; walk-ins only where nothing is booked before they leave.
- Bills from start and stop readings, events deduplicated by id, times from the events.
