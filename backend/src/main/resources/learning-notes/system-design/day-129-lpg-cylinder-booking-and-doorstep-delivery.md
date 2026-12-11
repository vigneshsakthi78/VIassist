# System Design Day 129: LPG Cylinder Refill Booking and Doorstep Delivery: Single and Double Cylinder Connections, the 15-Day Booking Gap, the Yearly Subsidised Quota, the Distributor's Godown and Daily Truck, the Delivery Code (DAC), Nobody at Home, a Bottling-Plant Strike, Diverters, and FIFO vs No-Gas-First (like Indane, Bharat Gas or HP Gas booking)

**Goal:**
- Design the system end to end. A household with an **LPG connection** (a registered right to buy cooking-gas cylinders) **books a refill** by IVRS call, SMS, WhatsApp or app. The booking goes to its **distributor** (the local agency with a **godown**, a fireproof store), which gets **trucks** of full cylinders from a **bottling plant**, sends **delivery boys** door to door, swaps a full cylinder for the empty one, and confirms the delivery with a **DAC** (delivery authentication code: a one-time code sent to the household's phone at booking). A subsidy, if any, goes to the household's bank account afterwards.
- Understand the core idea in three parts:
  - **The queue is the product:** demand arrives every day, supply arrives by truck (not on Sundays, not during a strike), and delivery slots are limited. Every design choice is a choice about who waits in the queue, and for how long.
  - **Rules stop leakage:** a domestic cylinder is cheaper than a commercial one, so some connections **divert** cylinders to restaurants. A **minimum gap** between bookings (here 15 days from the last delivery) and a **yearly quota** of subsidised cylinders cap what one connection can draw, at the price of refusing a few genuine heavy users.
  - **Order matters when supply is short:** serving bookings first-come-first-served (FIFO) is fair to the clock; serving **households that have no gas at all** first is fair to the kitchen, because a double-cylinder household still has its spare.
- Know the trade-offs, measured in the lab: no gap vs a 15-day gap; FIFO vs no-gas-first; what a 7-day strike does to the queue.
- Know the numbers:
  - A national scale of 32 crore connections at 6.5 refills a year: **57 lakh refills a day**, about **228 a day per distributor** (3.8 delivery boys each), bookings at **132 a second** (peak about 400); with a 2-day wait, Little's law gives **456 open bookings per distributor**.
  - In the lab (one distributor, 1,200 households, 120 days, a truck of 40 except Sundays and a 7-day strike, 50 attempts a day): the 15-day gap cut diverters' cylinders from **711 to 336**, the mean wait from **4.93 to 0.74 days** (p90 from 10 to 2), and normal households' days without gas from **10,973 to 1,816**; serving no-gas households first cut those days again to **692** (−62%), while the slowest booking waited 11 days instead of 4 (double-cylinder households wait behind).
- Ready for: "Design LPG cylinder booking and delivery", "How do you stop diversion to commercial use?", "Who should get today's cylinders?", "How do you confirm a delivery really happened?", "What happens during a supply strike?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real oil-company data was used.** The rules are **my own lab rules**, a simplification of Indian LPG practice as I remember it (from memory, not checked against any oil company's documents): a booking is refused within **15 days of the last delivery**; a truck of 40 cylinders arrives every day except Sunday; 50 delivery attempts a day; a household that isn't at home uses up an attempt and stays in the queue; a double-cylinder household books as soon as its first cylinder runs out; 3% of connections are diverters whose cylinders "last" 4–6 days. The estimates' inputs (connections, refills a year, distributors) are assumptions, stated in the program.
- `GasEst` and `GasSim` print the same output every run: the same md5 on 6 runs (`424f327c` and `22a57b49`). The pasted outputs are a 7th run.
- **The simulation (`GasSim`), with its checks:** a tiny world (5 households, 21 days, a truck of 1, every event printed) and a full world (1,200 households: 403 double, 42 diverters, the rest single; 120 days; a strike on days 50–56). The same world runs under 3 policies.
  - **An independent ledger** replays the event log with its own state (its own cylinders per household, its own queue and its own godown count) and checks:
    - a cylinder runs out exactly on its day, and the spare (if any) is used at once
    - every household that may book does, exactly once a day at most; a refusal happens exactly when the gap rule says so
    - a truck arrives exactly on non-Sunday, non-strike days, with 40 cylinders
    - the day's attempts are exactly the first ones of the ledger's own queue order (FIFO, or no-gas-first), at most 50, and stop only at the cap, at an empty godown or at the end of the queue; "not at home" happens exactly when the household is away
    - the end-of-day godown count, open bookings and households without gas equal the ledger's own; the godown never goes below zero
  - **0 failed checks** in 1,384,577 for the 3 policies and the tiny world. **10 planted bugs** must each fail a check, and all 10 do.
- **An independent check:** `xcheck.py` reads the dumped world and re-runs all 3 policies in plain Python (dictionaries per household, one tuple sort per day). It compares every delivery and the whole metrics row: **0 of 12,074 deliveries differ, 0 of 3 rows differ**. A test of the test moves 100 random deliveries one day later in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - My first tiny world was random, had far more stock than demand and showed nothing worth learning; I set its 5 households by hand (a heavy user, a double connection with a short spare, a household that is away, a diverter).
  - Two ledger checks were first written with a clumsy extra condition ("unless the household had an attempt today"); I rewrote them to check at the right moment instead (who may book is checked at the start of the delivery step; a cylinder whose day has passed must have run out). Both versions passed on the correct run; the planted bugs were all caught by both. The simulation didn't change.
  - The first ledger also needed the queue order "at the start of the delivery step"; I made it take a snapshot there before the code compiled. The Python check agreed on its first run.

---

## 1. The problem
Most Indian kitchens cook on LPG (liquefied petroleum gas) from a 14.2 kg cylinder. When it runs out, the family books a refill and waits. A distributor serves a few thousand households from one godown; full cylinders come from a bottling plant by truck; delivery boys carry them door to door. The system must take bookings from crores of households, tell each distributor whom to serve today, prove each delivery, and stop domestic cylinders leaking into commercial kitchens.

**Real-life analogy:** a ration shop on a busy day. There is a queue, a limited stock that came in this morning's lorry, a register with your card's quota, and the shopkeeper decides whether to serve in arrival order or let the old lady who has nothing at home go first.

## 2. Key definitions
- **LPG connection:** a household's registration with a distributor; it says how many cylinders the household may hold.
- **Single cylinder connection (SBC) / double (DBC):** one cylinder, or two (one in use, one full spare). From memory, the official abbreviations are SBC and DBC.
- **Refill:** one full cylinder exchanged for an empty one.
- **Booking:** a request for a refill; it waits in the distributor's queue until delivered.
- **Booking gap:** the minimum days between the last delivery and the next booking (15 in the lab).
- **Quota:** the number of subsidised cylinders a connection gets a year (from memory, 12 a year was the rule for many years); beyond it, the full market price.
- **Godown:** the distributor's fireproof store of full and empty cylinders.
- **Bottling plant:** where cylinders are filled; it sends trucks to distributors.
- **Attempt:** one visit by a delivery boy; it may succeed or find nobody at home.
- **DAC (delivery authentication code):** a one-time code sent to the household at booking; the delivery boy enters it to mark the delivery done, proving the household was there.
- **Diversion:** using or selling a domestic cylinder for commercial use (restaurants, tea stalls), where cylinders cost more.
- **Backlog:** open bookings not yet delivered.
- **Days without gas:** household-days ending with no cylinder in use. The lab's main pain metric.

## 3. Step 1: requirements
**Functional:**
- Book a refill by IVRS, SMS, WhatsApp or app; refuse it with a clear reason (too soon, open booking already, connection blocked); return a booking number and send the DAC.
- Show each distributor its queue, its godown stock and today's delivery plan; let delivery boys mark each attempt (delivered with the DAC, or not at home).
- Enforce the booking gap and the yearly quota; price beyond-quota cylinders at the full price.
- Pay any subsidy to the bank account after delivery; reconcile godown stock with trucks and deliveries.
- Flag suspicious connections (diversion patterns) for inspection.

**Non-functional:**
- **Correct counts:** every cylinder is in the godown, in a delivery boy's vehicle, or at a household; stock never goes negative in the books.
- **Exactly once:** a booking is delivered once; a DAC works once; the subsidy is paid once.
- **Available on bad networks:** delivery boys work in lanes with weak signal; the app must queue attempts offline with their times.
- **Fair and explainable:** a household can see its place in the queue and why it was refused.

## 4. Step 2: estimates
```java
public class GasEst {   // back-of-envelope numbers for national LPG refill booking and delivery (all inputs are assumptions, stated; from memory, not official figures)
    public static void main(String[] a) {
        double connections = 32e7, refillsPerYear = 6.5, distributors = 25_000, deliveriesPerBoy = 60, peak = 3;
        double perDay = connections * refillsPerYear / 365;
        System.out.printf("refills a day: %,.0f lakh (%,.0f crore connections x %.1f refills a year / 365)%n", perDay / 1e5, connections / 1e7, refillsPerYear);
        double perDist = perDay / distributors;
        System.out.printf("per distributor: %,.0f deliveries a day = %.1f delivery boys at %.0f a day each%n", perDist, perDist / deliveriesPerBoy, deliveriesPerBoy);
        System.out.printf("bookings (IVRS, SMS, WhatsApp, app) over 12 hours: %,.0f a second, peak %,.0f a second%n", perDay / 43200, perDay / 43200 * peak);
        double waitDays = 2.0;
        System.out.printf("Little's law, open bookings: %,.0f lakh nationally, %,.0f per distributor (%.1f days of wait)%n", perDay * waitDays / 1e5, perDist * waitDays, waitDays);
        double eventsPerRefill = 6, bytes = 400;   // booked, confirmed (SMS with the DAC), out for delivery, attempt(s), delivered, subsidy credited
        System.out.printf("events: %,.0f lakh a day; storage %,.0f GB a day at %.0f bytes; 8 years: %,.0f TB%n", perDay * eventsPerRefill / 1e5, perDay * eventsPerRefill * bytes / 1e9, bytes, perDay * eventsPerRefill * bytes * 365 * 8 / 1e12);
        double sms = 3;   // booking confirmation with the DAC, out for delivery, delivered
        System.out.printf("SMS: %,.0f lakh a day (%.0f per refill)%n", perDay * sms / 1e5, sms);
        double subsidyShare = 0.30, subsidy = 300;   // households that still get a subsidy transfer, rupees per cylinder (assumption)
        System.out.printf("subsidy transfers: %,.0f lakh a day, Rs %,.0f crore a day, Rs %,.0f crore a year%n", perDay * subsidyShare / 1e5, perDay * subsidyShare * subsidy / 1e7, perDay * subsidyShare * subsidy * 365 / 1e7);
        double stockDays = 3, kgPerCyl = 14.2;
        System.out.printf("distributor godown for %.0f days of stock: %,.0f cylinders = %,.1f tonnes of LPG%n", stockDays, perDist * stockDays, perDist * stockDays * kgPerCyl / 1000);
        double diverters = 0.03, divertPerMonth = 6, normalPerMonth = refillsPerYear / 12;
        System.out.printf("if %.0f%% of connections diverted %.0f cylinders a month instead of %.2f, demand would rise by %.0f%%; a 15-day gap caps them at 2 a month (+%.0f%%)%n",
            diverters * 100, divertPerMonth, normalPerMonth, diverters * (divertPerMonth - normalPerMonth) / normalPerMonth * 100, diverters * (2 - normalPerMonth) / normalPerMonth * 100);
    }
}
```

Real output (JDK 21):

```text
refills a day: 57 lakh (32 crore connections x 6.5 refills a year / 365)
per distributor: 228 deliveries a day = 3.8 delivery boys at 60 a day each
bookings (IVRS, SMS, WhatsApp, app) over 12 hours: 132 a second, peak 396 a second
Little's law, open bookings: 114 lakh nationally, 456 per distributor (2.0 days of wait)
events: 342 lakh a day; storage 14 GB a day at 400 bytes; 8 years: 40 TB
SMS: 171 lakh a day (3 per refill)
subsidy transfers: 17 lakh a day, Rs 51 crore a day, Rs 18,720 crore a year
distributor godown for 3 days of stock: 684 cylinders = 9.7 tonnes of LPG
if 3% of connections diverted 6 cylinders a month instead of 0.54, demand would rise by 30%; a 15-day gap caps them at 2 a month (+8%)
```

**What the numbers say:**
- Bookings are small and slow (a few hundred a second at peak nationally): any regular database handles them. The hard parts are correctness, the queue order, and fraud.
- Little's law: open bookings = arrival rate × wait. Halving the wait halves the queue a distributor must manage.
- A 3% diverter share sounds tiny but adds **30%** to demand if unchecked; the gap rule caps it at **+8%**.

## 5. Step 3: the API
- `POST /bookings {consumerId, channel, idempotencyKey}` → `201 {bookingId, dacSentTo, position}` or `409 {reason: "TOO_SOON", nextAllowed: "2026-12-21"}` / `409 {reason: "OPEN_BOOKING"}`.
- `GET /bookings/{id}` → status, position in the queue, expected day.
- `GET /distributors/{id}/plan?date=` → today's ordered delivery list (policy applied), godown stock.
- `POST /attempts {bookingId, boyId, result: DELIVERED|NOT_HOME, dac?, at, deviceEventId}` → idempotent on `deviceEventId`.
- `POST /trucks {distributorId, count, challanNo}` → godown stock += count.
- `POST /inspections/flags` (internal) → diversion suspects for a field visit.

## 6. Step 4: the data model
- `connection(consumer_id PK, distributor_id, cylinders_allowed, status, last_delivery_date, quota_year, quota_used)`.
- `booking(booking_id PK, consumer_id, booked_at, status OPEN|DELIVERED|CANCELLED, dac_hash, delivered_at)`; a **partial unique index** on `consumer_id WHERE status='OPEN'` makes "one open booking" a database rule.
- `attempt(device_event_id PK, booking_id, boy_id, at, result)`.
- `stock_movement(id PK, distributor_id, at, delta, reason TRUCK|DELIVERY|RETURN|ADJUST, ref)`: the godown count is the sum; never stored as a bare number that can drift.
- `subsidy_payment(booking_id PK, amount, status)`: the primary key makes the payment exactly once.

## 7. Step 5: the high-level design
- **Booking service:** channels (IVRS, SMS, WhatsApp, app) call one API; it checks the open-booking rule, the gap and the quota inside one transaction, writes the booking, and emits `BookingCreated`.
- **Notification service:** sends the booking SMS with the DAC (stored hashed, like an OTP; see [HLD Day 93](day-93-phone-verification-and-otp-service.md)).
- **Distributor service:** the queue and the godown ledger per distributor; builds today's plan by the policy; delivery boys' app downloads the plan, records attempts offline and syncs.
- **Supply service:** truck dispatches from bottling plants; a strike or plant outage is a supply event that changes each distributor's expected arrivals.
- **Subsidy service:** consumes `Delivered` events and pays to the bank account, exactly once.
- **Fraud analytics:** daily batch over deliveries per connection; flags patterns for inspection.

## 8. Deep dive: the rules
- A cylinder runs out on its day; a double household switches to the spare at once.
- A household books when it holds fewer full cylinders than its connection allows and has no open booking; with the gap rule it is **refused** while `today − lastDelivery < 15` and asks again the next day.
- A truck of 40 comes each day except Sunday (day 6, 13, …) and strike days 50–56.
- The day's queue is sorted by the policy: **FIFO** = (booking day, household id); **no-gas-first** = (has gas? 1 : 0, booking day, household id).
- Up to 50 attempts a day; each attempt uses a slot even when nobody is at home (then the booking stays); the day stops at 50 attempts or an empty godown.
- A delivered cylinder goes into use at once if the household had no gas, otherwise it becomes the spare.

## 9. The simulation: a tiny world, the full world, ten planted bugs
```java
import java.util.*; import java.io.*;
public class GasSim {   // LPG refill booking and delivery at one distributor: a tiny traced world, a full world under 3 policies, an independent ledger, planted bugs
    static String BUG = "";                                   // a planted bug's name, or "" for the correct simulation
    // ---- the world (the same for every policy) ----
    int n, days, truck, cap, stock0, strikeA, strikeB; int[] conn, emptyDay0; boolean[] divert; int[][] dur;
    static boolean home(int h, int d) { return (h * 7 + d * 13) % 10 != 0; }       // about 1 attempt in 10 finds nobody at home
    static boolean truckDay(int d, int a, int b) { return d % 7 != 6 && !(d >= a && d <= b); }   // no truck on Sundays (day 6, 13, ...) or strike days
    static GasSim world(long seed, int n, int days, int truck, int cap, int stock0, int sa, int sb, int divPct, int dblPct) {
        GasSim w = new GasSim(); Random r = new Random(seed); w.n = n; w.days = days; w.truck = truck; w.cap = cap; w.stock0 = stock0; w.strikeA = sa; w.strikeB = sb;
        w.conn = new int[n]; w.emptyDay0 = new int[n]; w.divert = new boolean[n]; w.dur = new int[n][40];
        for (int h = 0; h < n; h++) {
            w.divert[h] = r.nextInt(100) < divPct; w.conn[h] = w.divert[h] || r.nextInt(100) < dblPct ? 2 : 1;
            for (int k = 0; k < 40; k++) w.dur[h][k] = w.divert[h] ? 4 + r.nextInt(3) : 20 + r.nextInt(36);   // days one cylinder lasts
            w.emptyDay0[h] = r.nextInt(w.dur[h][0]); }                                        // the cylinder in use at day 0 runs out on this day
        return w; }
    // ---- one run under a policy ----
    record Res(List<String> log, String row, List<int[]> deliveries) {}
    Res run(boolean rule, boolean emptyFirst, boolean trace) {
        int[] spare = new int[n], emptyDay = emptyDay0.clone(), next = new int[n], last = new int[n], booked = new int[n]; boolean[] inUse = new boolean[n], open = new boolean[n];
        for (int h = 0; h < n; h++) { spare[h] = conn[h] - 1; inUse[h] = true; next[h] = 1; last[h] = -1000; }
        int stock = stock0, refused = 0, failed = 0, maxBacklog = 0, delivered = 0, toDiv = 0; long gasless = 0, gaslessNormal = 0; List<Integer> waits = new ArrayList<>();
        List<String> log = new ArrayList<>(); List<int[]> dl = new ArrayList<>();
        for (int d = 0; d < days; d++) {
            for (int h = 0; h < n; h++) if (inUse[h] && emptyDay[h] == d) {                  // 1. a cylinder runs out; switch to the spare if there is one
                inUse[h] = false; log.add("E " + d + " " + h);
                if (spare[h] > 0 && !BUG.equals("SPARE_NOT_USED")) { spare[h]--; inUse[h] = true; emptyDay[h] = d + dur[h][next[h]++]; log.add("S " + d + " " + h); } }
            for (int h = 0; h < n; h++) {                                                       // 2. book when holding fewer full cylinders than the connection allows
                int held = (inUse[h] ? 1 : 0) + spare[h];
                if ((open[h] && !BUG.equals("DOUBLE_BOOK")) || held >= conn[h]) continue;
                if (open[h] && BUG.equals("DOUBLE_BOOK") && d % 10 != 0) continue;
                boolean tooSoon = BUG.equals("GAP_OFF_BY_ONE") ? d - last[h] <= 15 : d - last[h] < 15;
                if (rule && tooSoon) { refused++; log.add("R " + d + " " + h); continue; }
                open[h] = true; booked[h] = d; log.add("B " + d + " " + h); }
            if (truckDay(d, strikeA, strikeB) || (BUG.equals("TRUCK_ON_SUNDAY") && d % 7 == 6)) { stock += truck; log.add("T " + d + " " + truck); }   // 3. the truck from the bottling plant
            List<Integer> q = new ArrayList<>(); for (int h = 0; h < n; h++) if (open[h]) q.add(h);   // 4. deliveries, in the policy's order
            final boolean ef = emptyFirst && !BUG.equals("PRIORITY_IGNORED");
            q.sort(Comparator.<Integer>comparingInt(h -> ef ? (inUse[h] ? 1 : 0) : 0).thenComparingInt(h -> booked[h]).thenComparingInt(h -> h));
            int attempts = 0;
            for (int h : q) {
                if (attempts == cap || (stock == 0 && !BUG.equals("STOCK_NEGATIVE"))) break;
                if (!home(h, d) && !BUG.equals("ABSENT_DELIVERED")) { if (!BUG.equals("CAP_IGNORED")) attempts++; failed++; log.add("A " + d + " " + h); continue; }
                attempts++; stock--; open[h] = false; last[h] = d; delivered++; if (divert[h]) toDiv++; waits.add(d - booked[h]); log.add("D " + d + " " + h); dl.add(new int[]{d, h});
                if (!inUse[h]) { inUse[h] = true; emptyDay[h] = d + dur[h][next[h]++] - (BUG.equals("SHORT_CYLINDER") ? 1 : 0); } else spare[h]++; }
            int backlog = 0, gl = 0; for (int h = 0; h < n; h++) { if (open[h]) backlog++; if (!inUse[h]) { gl++; if (!divert[h]) gaslessNormal++; } }   // 5. end of day
            if (BUG.equals("GASLESS_WRONG")) gl = Math.max(0, gl - 1);
            gasless += gl; maxBacklog = Math.max(maxBacklog, backlog); log.add("M " + d + " " + stock + " " + backlog + " " + gl); }
        Collections.sort(waits); double mean = waits.stream().mapToInt(x -> x).average().orElse(0); int p90 = waits.isEmpty() ? 0 : waits.get((int) Math.ceil(0.9 * waits.size()) - 1);
        String row = String.format("%-17s %9d %8d %8d %7d %6.2f %4d %4d %8d %9d %10d %6d", (emptyFirst ? "NO_GAS_FIRST" : "FIFO") + (rule ? "+GAP15" : ""), delivered, toDiv, refused, failed, mean, p90,
            waits.isEmpty() ? 0 : waits.get(waits.size() - 1), maxBacklog, gasless, gaslessNormal, stock);
        return new Res(log, row, dl); }
    // ---- the independent ledger: replays the log with its own state and checks every rule ----
    static int fails, checks;
    static void ok(boolean c, String what) { checks++; if (!c) { if (fails < 3 && BUG.isEmpty()) System.out.println("  FAILED: " + what); fails++; } }
    static boolean[] snapUse, snapOpen;
    static void ledger(GasSim w, List<String> log, boolean rule, boolean emptyFirst) {
        int n = w.n; int[] spare = new int[n], ed = w.emptyDay0.clone(), nx = new int[n], last = new int[n], bk = new int[n]; boolean[] use = new boolean[n], open = new boolean[n];
        for (int h = 0; h < n; h++) { spare[h] = w.conn[h] - 1; use[h] = true; nx[h] = 1; last[h] = -1000; }
        int stock = w.stock0, i = 0;
        for (int d = 0; d < w.days; d++) {
            snapUse = null; snapOpen = null;
            Set<Integer> emptied = new HashSet<>(), switched = new HashSet<>(), decided = new HashSet<>(); List<Integer> attempts = new ArrayList<>(); boolean truck = false; int[] m = null;
            for (; i < log.size(); i++) { String[] e = log.get(i).split(" "); int day = Integer.parseInt(e[1]), x = Integer.parseInt(e[2]); if (day != d) break;
                if ((e[0].equals("A") || e[0].equals("D") || e[0].equals("M")) && snapUse == null) { snapUse = use.clone(); snapOpen = open.clone();
                    for (int h = 0; h < n; h++) ok(decided.contains(h) || open[h] || (use[h] ? 1 : 0) + spare[h] >= w.conn[h], "everyone who may book did " + d + " " + h); }
                switch (e[0]) {
                    case "E" -> { ok(use[x] && ed[x] == d && attempts.isEmpty(), "empty only on its day " + log.get(i)); use[x] = false; emptied.add(x); }
                    case "S" -> { ok(!use[x] && spare[x] > 0 && emptied.contains(x), "switch " + log.get(i)); spare[x]--; use[x] = true; ed[x] = d + w.dur[x][nx[x]++]; switched.add(x); }
                    case "R", "B" -> { int held = (use[x] ? 1 : 0) + spare[x]; ok(!open[x] && held < w.conn[x] && decided.add(x), "booking allowed " + log.get(i));
                        ok(e[0].equals("R") == (rule && d - last[x] < 15), "the gap rule " + log.get(i)); if (e[0].equals("B")) { open[x] = true; bk[x] = d; } }
                    case "T" -> { ok(!truck && x == w.truck && truckDay(d, w.strikeA, w.strikeB), "truck " + log.get(i)); truck = true; stock += x; }
                    case "A", "D" -> { ok(open[x] && stock > 0, "attempt " + log.get(i)); attempts.add(x); ok(e[0].equals("A") == !home(x, d), "home or not " + log.get(i));
                        if (e[0].equals("D")) { stock--; open[x] = false; last[x] = d; if (!use[x]) { use[x] = true; ed[x] = d + w.dur[x][nx[x]++]; } else spare[x]++; } }
                    case "M" -> m = new int[]{x, Integer.parseInt(e[3]), Integer.parseInt(e[4])};
                } }
            for (int h = 0; h < n; h++) { ok(!(use[h] && ed[h] <= d), "a cylinder that should run out by today did " + d + " " + h);
                ok(!(emptied.contains(h) && !switched.contains(h) && spare[h] > 0), "the spare was used " + d + " " + h); }
            ok(truck == truckDay(d, w.strikeA, w.strikeB), "truck day " + d);
            // the attempts must be exactly the first k of the ledger's own order (taken from the snapshot at the start of the delivery step),
            // and stop only at the cap, at zero stock, or when the queue is empty
            final boolean[] u0 = snapUse; final int[] b0 = bk; List<Integer> q = new ArrayList<>(); for (int h = 0; h < n; h++) if (snapOpen[h]) q.add(h);
            q.sort((p, r) -> { int a1 = emptyFirst && u0[p] ? 1 : 0, a2 = emptyFirst && u0[r] ? 1 : 0; return a1 != a2 ? a1 - a2 : b0[p] != b0[r] ? b0[p] - b0[r] : p - r; });
            ok(attempts.size() <= w.cap, "attempts within capacity " + d);
            ok(attempts.equals(q.subList(0, Math.min(attempts.size(), q.size()))), "delivery order " + d);
            ok(attempts.size() == w.cap || stock == 0 || attempts.size() == q.size(), "stopped for a reason " + d);
            int backlog = 0, gl = 0; for (int h = 0; h < n; h++) { if (open[h]) backlog++; if (!use[h]) gl++; }
            ok(m != null && m[0] == stock && m[1] == backlog && m[2] == gl, "end-of-day stock, backlog, households without gas " + d);
            ok(stock >= 0, "stock never negative " + d); } }
    static final String HEAD = String.format("%-17s %9s %8s %8s %7s %6s %4s %4s %8s %9s %10s %6s", "policy", "delivered", "diverter", "refused", "absent", "wait", "p90", "max", "backlog", "no-gas", "no-gas(n)", "stock");
    public static void main(String[] a) throws Exception {
        GasSim tiny = world(7, 5, 21, 1, 2, 1, 99, 99, 0, 0);            // 5 households, 21 days, a truck of 1, 2 attempts a day, stock 1; then set by hand:
        int[] tc = {1, 2, 1, 1, 2}, te = {1, 2, 2, 3, 0}; int[][] td = {{4, 30}, {3, 30}, {30, 30}, {30, 30}, {4, 4}}; boolean[] tv = {false, false, false, false, true};
        for (int h = 0; h < 5; h++) { tiny.conn[h] = tc[h]; tiny.emptyDay0[h] = te[h]; tiny.divert[h] = tv[h]; Arrays.fill(tiny.dur[h], td[h][1]); tiny.dur[h][1] = td[h][0]; }
        System.out.println("== tiny world: 5 households, 21 days, a truck of 1 a day (none on Sundays: days 6, 13, 20), 2 attempts a day, stock 1, FIFO + 15-day gap");
        for (int h = 0; h < 5; h++) System.out.println("  household " + h + ": " + (tiny.conn[h] == 2 ? "double" : "single") + (tiny.divert[h] ? " (a diverter)" : "") + ", first cylinder runs out on day " + tiny.emptyDay0[h] + ", next lasts " + Arrays.toString(Arrays.copyOf(tiny.dur[h], 3)));
        Res t = tiny.run(true, false, true); StringBuilder sb = new StringBuilder(); int cd = -1;
        for (String s : t.log()) { String[] e = s.split(" "); if (e[0].equals("M")) { System.out.println("  day " + e[1] + ":" + (sb.length() > 0 ? sb : " -") + " | stock " + e[2] + ", open " + e[3] + ", no gas " + e[4]); sb.setLength(0); continue; }
            sb.append(" ").append(switch (e[0]) { case "E" -> "h" + e[2] + " empty"; case "S" -> "h" + e[2] + "->spare"; case "B" -> "h" + e[2] + " books"; case "R" -> "h" + e[2] + " refused";
                case "T" -> "truck+" + e[2]; case "A" -> "h" + e[2] + " not home"; default -> "h" + e[2] + " DELIVERED"; }); }
        System.out.println(HEAD); System.out.println(t.row());
        GasSim w = world(12921, 1200, 120, 40, 50, 150, 50, 56, 3, 35);
        int div = 0, dbl = 0; for (int h = 0; h < w.n; h++) { if (w.divert[h]) div++; else if (w.conn[h] == 2) dbl++; }
        System.out.println("== full world: 1,200 households (" + dbl + " double, " + div + " diverters, the rest single), 120 days, truck 40 a day except Sundays and the strike (days 50-56), 50 attempts a day, stock 150");
        System.out.println(HEAD);
        boolean[][] pol = {{false, false}, {true, false}, {true, true}}; Res[] rs = new Res[3];
        for (int p = 0; p < 3; p++) { rs[p] = w.run(pol[p][0], pol[p][1], false); System.out.println(rs[p].row()); }
        fails = 0; checks = 0;
        for (int p = 0; p < 3; p++) { ledger(w, rs[p].log(), pol[p][0], pol[p][1]); }
        ledger(tiny, t.log(), true, false);
        System.out.printf("ledger: %,d checks, %d failed%n", checks, fails);
        String[] bugs = {"SPARE_NOT_USED", "DOUBLE_BOOK", "GAP_OFF_BY_ONE", "TRUCK_ON_SUNDAY", "PRIORITY_IGNORED", "STOCK_NEGATIVE", "ABSENT_DELIVERED", "CAP_IGNORED", "SHORT_CYLINDER", "GASLESS_WRONG"};
        int caught = 0;
        for (String b : bugs) { BUG = b; fails = 0; checks = 0;
            for (int p = 0; p < 3; p++) { Res r = w.run(pol[p][0], pol[p][1], false); ledger(w, r.log(), pol[p][0], pol[p][1]); }
            BUG = ""; if (fails > 0) caught++; System.out.printf("  planted bug %-17s failed checks: %,d%n", b, fails); }
        System.out.println("planted bugs caught: " + caught + " of " + bugs.length);
        if (a.length > 0) {   // dump the world and every policy's deliveries for xcheck.py
            try (PrintWriter o = new PrintWriter(a[0])) { o.println(w.n + " " + w.days + " " + w.truck + " " + w.cap + " " + w.stock0 + " " + w.strikeA + " " + w.strikeB);
                for (int h = 0; h < w.n; h++) { StringBuilder s = new StringBuilder(w.conn[h] + " " + (w.divert[h] ? 1 : 0) + " " + w.emptyDay0[h]); for (int k : w.dur[h]) s.append(' ').append(k); o.println(s); }
                for (int p = 0; p < 3; p++) { o.println("P " + rs[p].row()); StringBuilder s = new StringBuilder(); for (int[] x : rs[p].deliveries()) s.append(x[0]).append(':').append(x[1]).append(' '); o.println(s.toString().trim()); } } }
    }
}
```

Real output (JDK 21):

```text
== tiny world: 5 households, 21 days, a truck of 1 a day (none on Sundays: days 6, 13, 20), 2 attempts a day, stock 1, FIFO + 15-day gap
  household 0: single, first cylinder runs out on day 1, next lasts [30, 4, 30]
  household 1: double, first cylinder runs out on day 2, next lasts [30, 3, 30]
  household 2: single, first cylinder runs out on day 2, next lasts [30, 30, 30]
  household 3: single, first cylinder runs out on day 3, next lasts [30, 30, 30]
  household 4: double (a diverter), first cylinder runs out on day 0, next lasts [4, 4, 4]
  day 0: h4 empty h4->spare h4 books truck+1 h4 DELIVERED | stock 1, open 0, no gas 0
  day 1: h0 empty h0 books truck+1 h0 DELIVERED | stock 1, open 0, no gas 0
  day 2: h1 empty h1->spare h2 empty h1 books h2 books truck+1 h1 DELIVERED h2 not home | stock 1, open 1, no gas 1
  day 3: h3 empty h3 books truck+1 h2 DELIVERED h3 not home | stock 1, open 1, no gas 1
  day 4: h4 empty h4->spare h4 refused truck+1 h3 DELIVERED | stock 1, open 0, no gas 0
  day 5: h0 empty h1 empty h1->spare h0 refused h1 refused h4 refused truck+1 | stock 2, open 0, no gas 1
  day 6: h0 refused h1 refused h4 refused | stock 2, open 0, no gas 1
  day 7: h0 refused h1 refused h4 refused truck+1 | stock 3, open 0, no gas 1
  day 8: h4 empty h0 refused h1 refused h4 refused truck+1 | stock 4, open 0, no gas 2
  day 9: h0 refused h1 refused h4 refused truck+1 | stock 5, open 0, no gas 2
  day 10: h0 refused h1 refused h4 refused truck+1 | stock 6, open 0, no gas 2
  day 11: h0 refused h1 refused h4 refused truck+1 | stock 7, open 0, no gas 2
  day 12: h0 refused h1 refused h4 refused truck+1 | stock 8, open 0, no gas 2
  day 13: h0 refused h1 refused h4 refused | stock 8, open 0, no gas 2
  day 14: h0 refused h1 refused h4 refused truck+1 | stock 9, open 0, no gas 2
  day 15: h0 refused h1 refused h4 books truck+1 h4 DELIVERED | stock 9, open 0, no gas 1
  day 16: h0 books h1 refused h4 refused truck+1 h0 DELIVERED | stock 9, open 0, no gas 0
  day 17: h1 books h4 refused truck+1 h1 DELIVERED | stock 9, open 0, no gas 0
  day 18: h4 refused truck+1 | stock 10, open 0, no gas 0
  day 19: h4 empty h4 refused truck+1 | stock 11, open 0, no gas 1
  day 20: h4 refused | stock 11, open 0, no gas 1
policy            delivered diverter  refused  absent   wait  p90  max  backlog    no-gas  no-gas(n)  stock
FIFO+GAP15                8        2       39       2   0.25    1    1        1        22         13     11
== full world: 1,200 households (403 double, 42 diverters, the rest single), 120 days, truck 40 a day except Sundays and the strike (days 50-56), 50 attempts a day, stock 150
policy            delivered diverter  refused  absent   wait  p90  max  backlog    no-gas  no-gas(n)  stock
FIFO                   4030      711        0     397   4.93   10   13      376     12214      10973      0
FIFO+GAP15             4014      336     4251     388   0.74    2    4      110      4910       1816     16
NO_GAS_FIRST+GAP15      4030      336     4442     401   0.98    4   11      112      3782        692      0
ledger: 1,384,577 checks, 0 failed
  planted bug SPARE_NOT_USED    failed checks: 5,167
  planted bug DOUBLE_BOOK       failed checks: 2,565
  planted bug GAP_OFF_BY_ONE    failed checks: 594
  planted bug TRUCK_ON_SUNDAY   failed checks: 102
  planted bug PRIORITY_IGNORED  failed checks: 113
  planted bug STOCK_NEGATIVE    failed checks: 8,907
  planted bug ABSENT_DELIVERED  failed checks: 1,206
  planted bug CAP_IGNORED       failed checks: 25
  planted bug SHORT_CYLINDER    failed checks: 5,754
  planted bug GASLESS_WRONG     failed checks: 359
planted bugs caught: 10 of 10
```

**Reading the tiny world:**
- Day 2: households 1 and 2 both book; household 1 is first by id and is delivered; household 2 is not at home, so its booking waits a day, and it spends day 2 **without gas**.
- Day 4–15: household 0 is a big family whose cylinder lasts only 4 days. It is **refused every day from day 5 to day 15** by the gap rule and has no gas for 11 days. The rule that stops the diverter (household 4) also hurts a genuine heavy user: this is why real systems allow an exception with proof (more family members, a second connection).
- Days 5–20: the godown fills up (stock 1 → 11) while people go without gas: the bottleneck was the rule, not the supply.

**Reading the full world:**
- **No gap (FIFO):** diverters (3.5% of households) took **711 of 4,030** cylinders (17.6%). The queue grew to **376**, the mean wait to 4.93 days, and normal households spent **10,973** days without gas.
- **With the 15-day gap:** diverters got **336**; the freed cylinders cut the mean wait to **0.74 days** and normal households' no-gas days by 83% to **1,816**. Cost: **4,251 refused booking-days** (mostly diverters asking every day, some heavy users).
- **No-gas-first + gap:** normal no-gas days fell again to **692** (−62%), the same 4,030 cylinders delivered; the mean wait rose to 0.98 and the slowest booking waited **11 days**, because double households with a spare wait behind empty kitchens, especially through the strike.
- **The strike (days 50–56)** drains the godown and builds the queue; the gap rule and the order decide who suffers.
- **The bugs** each break exactly one rule: `SPARE_NOT_USED` (5,167 failed checks), `DOUBLE_BOOK` (2,565), `GAP_OFF_BY_ONE` (`<=` for `<`: 594), `TRUCK_ON_SUNDAY` (102), `PRIORITY_IGNORED` (113), `STOCK_NEGATIVE` (8,907), `ABSENT_DELIVERED` (1,206), `CAP_IGNORED` (absent attempts not counted: 25), `SHORT_CYLINDER` (a cylinder runs out a day early: 5,754), `GASLESS_WRONG` (the metric off by one: 359).

**The independent check in Python:**

```python
# independent check of GasSim: re-run all 3 policies on the dumped world in Python and compare every delivery (day, household) and the metrics row
import sys, math, random
L = open(sys.argv[1]).read().split('\n'); n, days, truck, cap, stock0, sa, sb = map(int, L[0].split())
H = [list(map(int, l.split())) for l in L[1:1 + n]]; rows, dels = [], []
for i in range(1 + n, 1 + n + 6, 2): rows.append(L[i][2:]); dels.append(L[i + 1].split())
home = lambda h, d: (h * 7 + d * 13) % 10 != 0
def sim(rule, nogas_first):
    hh = [dict(conn=c, div=v, out=e, durs=iter(ds[1:]), spare=c - 1, gas=True, open=None, last=None) for c, v, e, *ds in H]
    stock, out, waits, refused, absent, backlog_max, nogas, nogas_n = stock0, [], [], 0, 0, 0, 0, 0
    for d in range(days):
        for x in hh:
            if x['gas'] and x['out'] == d:
                x['gas'] = False
                if x['spare']: x['spare'] -= 1; x['gas'] = True; x['out'] = d + next(x['durs'])
        for x in hh:
            if x['open'] is None and int(x['gas']) + x['spare'] < x['conn']:
                if rule and x['last'] is not None and d - x['last'] < 15: refused += 1
                else: x['open'] = d
        if d % 7 != 6 and not sa <= d <= sb: stock += truck
        queue = sorted((h for h in range(n) if hh[h]['open'] is not None), key=lambda h: (nogas_first and hh[h]['gas'], hh[h]['open'], h))
        for h in queue[:cap]:          # every attempt uses one of the day's slots; stop when the godown is empty
            if stock == 0: break
            x = hh[h]
            if not home(h, d): absent += 1; continue
            stock -= 1; waits.append(d - x['open']); x['open'] = None; x['last'] = d; out.append(f'{d}:{h}')
            if x['gas']: x['spare'] += 1
            else: x['gas'] = True; x['out'] = d + next(x['durs'])
        backlog_max = max(backlog_max, sum(x['open'] is not None for x in hh))
        nogas += sum(not x['gas'] for x in hh); nogas_n += sum(not x['gas'] and not x['div'] for x in hh)
    waits.sort(); p90 = waits[math.ceil(0.9 * len(waits)) - 1]
    name = ('NO_GAS_FIRST' if nogas_first else 'FIFO') + ('+GAP15' if rule else '')
    divs = sum(hh[int(s.split(':')[1])]['div'] for s in out)
    row = f'{name:<17} {len(out):9d} {divs:8d} {refused:8d} {absent:7d} {sum(waits) / len(waits):6.2f} {p90:4d} {waits[-1]:4d} {backlog_max:8d} {nogas:9d} {nogas_n:10d} {stock:6d}'
    return out, row
diff_d = diff_r = total = 0
for k, (rule, nf) in enumerate([(False, False), (True, False), (True, True)]):
    out, row = sim(rule, nf); total += len(out)
    diff_d += sum(a != b for a, b in zip(out, dels[k])) + abs(len(out) - len(dels[k])); diff_r += row != rows[k]
    if row != rows[k]: print('ROW DIFF\n', row, '\n', rows[k])
print(f'{diff_d} of {total:,} deliveries differ, {diff_r} of 3 rows differ')
# test of the test: move 100 random deliveries one day later in a copy of the Java list
R = random.Random(129); cp = list(dels[0]); idx = R.sample(range(len(cp)), 100)
for i in idx: d, h = cp[i].split(':'); cp[i] = f'{int(d) + 1}:{h}'
out, _ = sim(False, False); print('test of the test: moved 100, reported', sum(a != b for a, b in zip(out, cp)))
```

Real output: `0 of 12,074 deliveries differ, 0 of 3 rows differ` and `test of the test: moved 100, reported 100`.

## 10. Deep dive: the gap and the quota
- **Gap from the last delivery, not the last booking:** otherwise a slow distributor makes the next booking come sooner and the rule leaks.
- **Inclusive or exclusive?** `today − last < 15` refuses days 0–14 and allows day 15. Write the rule as a date ("next booking allowed on 21 Dec") so customers and code agree; the lab's `GAP_OFF_BY_ONE` bug moved it by one day and failed 594 checks.
- **Exceptions:** a heavy user (big family, a household with a patient) needs a path: a second connection, or a higher allowance after a document check.
- **The quota** counts subsidised cylinders per financial year (from memory: April–March); beyond it the price is the market price, not a refusal.
- **Both are checked in the same transaction as the booking insert**, with the partial unique index as the final guard against two simultaneous bookings.

## 11. Deep dive: who gets today's cylinders
- **FIFO:** simple, explainable ("you are 37th"), fair to the clock.
- **No-gas-first:** single households (or doubles whose both cylinders are empty) go first. It needs to know who has gas; the system knows: a single household that books has none; a double household booking right after a delivery still has its spare.
- **The cost:** households with a spare can wait long during a shortage (max 11 days in the lab vs 4). Add an **ageing rule** (after N days, a booking jumps to the front) to cap the worst wait.
- **Route batching (not simulated):** real delivery boys serve one lane at a time; the plan groups bookings by area, then by the policy inside the area.

## 12. Deep dive: the DAC and nobody at home
- **The DAC** is a one-time code, sent at booking, stored **hashed**, valid for that booking only; the delivery boy types it on delivery. It proves the household received the cylinder (stops "delivered on paper, sold to a restaurant").
- **Not at home:** the attempt uses the slot and the booking stays first in its order; the household gets an SMS. In the lab about 1 attempt in 10 failed (397 of about 4,400).
- **Offline:** the app stores attempts with device event ids and times; the server accepts them idempotently later; the DAC can be checked offline against a hash downloaded with the plan.

## 13. Failures
- **A strike at the bottling plant:** supply stops; publish expected delays; pause no-gap exceptions; prioritise no-gas households; the queue drains slowly after (Little's law).
- **The SMS gateway is down:** bookings still succeed; the DAC is resent when it is back; delivery may fall back to a verified call.
- **A delivery boy marks delivered without the DAC:** the system refuses; an override needs a supervisor and is audited.
- **Two bookings at the same second (IVRS and app):** the partial unique index lets only one in; the other gets `OPEN_BOOKING`.
- **Godown count doesn't match:** the stock is a sum of movements; a physical count creates an `ADJUST` movement with a reason, never an overwrite.

## 14. Java built-ins used today, explained
- **`java.util.Random(seed)`:** the same seed gives the same numbers, so the world is the same every run (how it works inside: [Backend Day 119](../backend/day-119-how-java-util-random-works-inside.md)).
- **`List.sort(Comparator.comparingInt(...).thenComparingInt(...))`:** builds the queue order key by key; `List.sort` is TimSort, O(q log q) per day ([Backend Day 100](../backend/day-100-how-timsort-works-inside.md)).
- **`int[].clone()`:** a shallow copy of the start state, so every policy starts from the same world ([Backend Day 118](../backend/day-118-how-system-arraycopy-arrays-copyof-and-clone-work-inside.md)).
- **`record Res(...)`:** an immutable holder for a run's log, metrics row and deliveries.

## 15. Common mistakes
- **Counting the gap from the booking day:** slow delivery shortens the real gap (the rule leaks).
- **Forgetting the absent attempt uses a slot:** the plan promises more deliveries than the boys can make (`CAP_IGNORED`).
- **Delivering without stock in the books:** negative stock means the plan was wrong (`STOCK_NEGATIVE`).
- **Treating every booking the same in a shortage:** a household with a spare isn't cooking on nothing.
- **Storing the godown count as one number:** it drifts; store movements.
- **A gap rule with no exception path:** big families suffer (the tiny world's household 0 went 11 days without gas).

## 16. Every-corner checklist
- [ ] One open booking per connection (a partial unique index); idempotency keys on every channel.
- [ ] Gap from the **last delivery**; the next allowed date shown to the customer.
- [ ] Quota per financial year; beyond it, market price, not a refusal.
- [ ] Trucks and deliveries as stock movements; stock never negative.
- [ ] Absent attempts use slots; the booking stays; an SMS is sent.
- [ ] DAC hashed, one booking only, checked at delivery; supervisor override audited.
- [ ] Policy explicit: FIFO or no-gas-first, plus ageing to cap the worst wait.
- [ ] Strike plan: priorities, messages, the queue drain.
- [ ] Metrics: wait (mean, p90, max), backlog, days without gas, refused bookings, diverter flags.

## 17. Interview questions with answers
1. **How do you stop diversion?** A minimum gap from the last delivery, a yearly quota, the DAC to prove delivery to the household, and analytics on delivery patterns; the lab gap rule cut a diverter's take by more than half.
2. **Who should get today's cylinders when supply is short?** No-gas households first (single connections, or doubles with both empty), FIFO within each group, with ageing to cap the worst wait.
3. **How do you guarantee one open booking?** A partial unique index on `consumer_id WHERE status='OPEN'`; the API returns `409 OPEN_BOOKING` on the conflict.
4. **How do you prove a delivery happened?** The DAC: a one-time code sent to the registered phone, hashed on the server, entered by the delivery boy.
5. **What happens when nobody is at home?** The attempt is recorded, uses the slot, the booking keeps its place, the household is told; repeated misses may need a call to fix a time.
6. **How do you size it?** Bookings are a few hundred a second at peak nationally; the queue per distributor is a few hundred; the money flows (subsidy) need exactly-once more than throughput.
7. **What does a strike do?** The godown drains, the queue grows by the lost supply, and drains at (supply − demand) per day after; communicate expected dates.
8. **Why keep stock as movements?** Every change has a reason and a reference; a count difference becomes an adjustment you can audit.

## 18. Scenario-based questions
1. **A distributor's deliveries per connection are much higher than the area's average.** Check the DAC entries' phones and times; field-inspect the top connections; the gap rule should already cap each at 2 a month.
2. **A family of ten is refused for the 15-day gap.** Offer a second connection or a higher allowance after a document check; don't remove the rule for everyone.
3. **After a 7-day strike, the queue is 3 days long.** Serve no-gas households first, add a Sunday delivery, ask the plant for extra trucks; tell households their expected day.
4. **The SMS gateway was down all morning; delivery boys can't get DACs entered.** Let them record the delivery as pending with a photo and a location; the DAC is resent; pending deliveries are confirmed later or reversed.
5. **The godown physical count is 6 cylinders less than the books.** Compare the day's deliveries with DAC confirmations; find attempts marked delivered without a code; record an adjustment with the reason.

## 19. Practice tasks and quick revision
**Practice:** [12 problems](day-129-practice-problems.md): A1–A3 estimates, B1–B3 design questions, C1–C6 Java problems (the booking check, today's delivery list, the godown over a week, a household's days without gas, the wait report, the diverter detector).

**Related days:** waitlists and quotas in [HLD Day 110](day-110-train-seat-reservation-with-rac-and-waitlist.md); holds and stock in a dark store in [HLD Day 114](day-114-dark-store-stock-and-checkout-holds.md); OTPs in [HLD Day 93](day-93-phone-verification-and-otp-service.md); cash collected at the door in [HLD Day 128](day-128-cash-on-delivery-cash-management-for-riders.md).

**Quick revision:**
- Queue = demand − supply over time; Little's law sizes it.
- Gap from the last delivery + quota per year; exceptions for big families.
- One open booking (partial unique index); DAC proves delivery.
- Absent = slot used, booking stays; stock = movements, never negative.
- FIFO (fair to the clock) vs no-gas-first (fair to the kitchen) + ageing.

**Revision plan:**
1. Today: redo the tiny world by hand: on which days is household 0 refused, and why?
2. Tomorrow: draw the booking transaction (open-booking index, gap, quota) and the delivery transaction (DAC, stock movement, subsidy event).
3. In 3 days: practice C2 and C4 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
