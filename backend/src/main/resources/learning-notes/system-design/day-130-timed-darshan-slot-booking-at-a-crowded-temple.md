# System Design Day 130: Timed Darshan Slot Booking at a Crowded Temple: Hourly Slots With a Quota, the Release-Day Rush and a Virtual Waiting Room, Ticket Holders vs the Free Walk-In Line, Entry Windows and Lapsed Slots, No-Shows and Overbooking, Waiting Halls, and Why Slots Don't Create Capacity (like special-entry darshan booking at a big hill temple)

**Goal:**
- Design the system end to end. A pilgrim books a **darshan slot** (a one-hour window to enter the queue for viewing the deity) online, weeks ahead, when that month's tickets are **released** at a fixed time. On the day, ticket holders join a short **booked line** inside their **entry window**; everyone else joins the **free line** (walk-ins), which waits in **compartments** (waiting halls). The darshan itself passes a fixed number of people a minute. The system sells tickets fairly during a rush of lakhs of users, checks tickets at the gate, runs both lines, and tells walk-ins how long they'll wait.
- Understand the core idea in three parts:
  - **The darshan is the bottleneck, not the website:** about 25 people a minute per line can pass, whatever the software does. Slots change **who** waits, not **how many** get in.
  - **Two lines share one gate:** the booked line is served first, so ticket holders wait minutes and the free line waits hours. The quota is a choice about how much of the gate to promise in advance.
  - **People are late, early or absent:** an entry window, a lapse rule and the free line as a buffer make sure no place at the gate goes empty.
- Know the trade-offs, measured in the lab: walk-in only vs 60% slots vs 60% slots + 12% overbooking.
- Know the numbers:
  - Estimates (assumptions, from memory): 80,000 pilgrims a day against 96,000 places; a release of **22.5 lakh** tickets for 90 days pulls about **33,000 requests a second** for ten minutes; a virtual waiting room admitting 5,000 people a minute sells out in about **1.9 hours**; a free line of 30,000 at 4,125 an hour is a **7.3-hour** wait (Little's law).
  - In the lab (one line of 25 a minute for 16 hours = 24,000 places; 28,000 people, of whom 19,386 try to book and 88% of those come): **24,000 served and 1,670 left at closing under every policy**, and the same peak line of 4,737. Slots at 60% cut ticket holders' mean wait to **0.85 minutes** (p90 3) while walk-ins' mean wait rose from **130 to 218 minutes** (p90 182 → 323); 12% overbooking moved 1,181 more people into the fast line and pushed walk-ins to **237 minutes**.
- Ready for: "Design a temple darshan booking system", "How do you sell 20 lakh tickets in one morning without the site falling over?", "What happens to no-shows' places?", "Should you overbook?", "How do you tell a walk-in how long they'll wait?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real temple data was used.** The rules are **my own lab rules**, a simplification of how timed-entry darshan works at big Indian temples as I remember it (from memory, not checked against any temple's documents): slots of one hour; a ticket holder may join the booked line from 30 minutes before the slot starts; more than 60 minutes after the start the slot has **lapsed** and they join the free line; each minute the darshan passes up to 25 people, the booked line first, each line first-come-first-served; walk-ins arrive 60% in the first five hours, the rest spread until 21:00; planners arrive between 40 minutes early and 80 minutes late for their slot. The estimates' inputs (pilgrims a day, tickets a day, users on release day) are assumptions, stated in the program.
- `DarshanEst` and `DarshanSim` print the same output every run: the same md5 on 6 runs (`0ab99125` and `4dd79d3a`). The pasted outputs are a 7th run.
- **The simulation (`DarshanSim`), with its checks:** a tiny world (12 people, 30 minutes, 1 person a minute, every event printed) and a full day (28,000 people, 960 minutes) under 3 policies on the same people.
  - **An independent ledger** replays the event log with its own state (its own ticket allocation, its own two lines as sorted sets, its own minute counter) and checks: who arrives, and when; no-shows never arrive; each person joins exactly one line, the one the rules say, at the minute the rules say (entry window, lapse); at most 25 served a minute, and fewer only when both lines are empty; each served person is the head of their line; nobody from the free line is served while the booked line waits; every metric equals the ledger's own.
  - **0 failed checks** in 970,218 for the 3 policies and the tiny world. **10 planted bugs** must each fail a check, and all 10 do.
- **An independent check:** `xcheck.py` reads the dumped day and re-runs all 3 policies in plain Python (one sorted event list, two heaps). It compares every darshan (person and minute) and the whole metrics row: **0 of 72,000 darshans differ, 0 of 3 rows differ**. A test of the test moves 100 random darshans one minute later in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - My first full day dropped planners of the first slot who arrived "before opening" (a negative minute), so they never came; they now arrive at opening and wait at the gate (`Math.max(0, …)`, the same in the ledger and in Python).
  - My first `NO_LAPSE` bug was written as a comment that did nothing, and the ledger rightly found 0 failures; I wrote the bug properly (late ticket holders stay in the booked line) and it is caught.
  - My first full day (26,000 people, a hall of 6,000) had nobody left at closing, so the `CLOSE_EARLY` bug was caught 0 times and the hall never overflowed. I raised the day to 28,000 people and the hall to 3,000; now there is a real queue at closing and the bug is caught. In the tiny world I moved one ticket holder 5 minutes early so the gate wait shows. The rules and the ledger didn't change.

---

## 1. The problem
A famous hill temple gets tens of thousands of pilgrims a day. Without slots, everyone queues together and waits many hours in halls. With **timed slots**, a pilgrim books "Sunday 11:00–12:00" weeks ahead and walks in with a short wait; whoever didn't get a ticket still comes and joins the free line. The system must sell slots to lakhs of people in a short release rush, check tickets at the gate, run two lines into one darshan, and be honest with walk-ins about their wait.

**Real-life analogy:** a busy government hospital's outpatient clinic with token booking. Some patients booked a token for 11:00 online; others walk in. The doctor sees one patient every few minutes either way. Booked patients go in first when their time comes; walk-ins fill every gap. Giving out more tokens doesn't make the doctor faster; it only decides who sits in the corridor.

## 2. Key definitions
- **Darshan:** viewing the deity; here, the moment a pilgrim passes the sanctum. The **gate rate** is how many can pass a minute.
- **Slot:** a one-hour window with a **quota** of tickets.
- **Booked line / free line:** the line for ticket holders in their window, and the line for everyone else (walk-ins, and holders whose slot lapsed).
- **Entry window:** from 30 minutes before the slot starts to 60 minutes after it starts, in the lab.
- **Lapsed slot:** a ticket holder who comes after the window; they join the free line.
- **No-show:** a ticket holder who doesn't come. **Overbooking:** selling more tickets than the quota, expecting no-shows.
- **Compartment / waiting hall:** an enclosed hall where the free line waits in batches; overflow waits outside.
- **Release:** the moment a block of future slots goes on sale. **Virtual waiting room:** a web queue that admits users to the booking pages at a controlled rate.
- **Work-conserving:** the gate never stands idle while anyone waits.

## 3. Step 1: requirements
**Functional:**
- Release slots for a block of future days at a fixed time; sell them with a fair, rate-limited flow; one booking per identity (Aadhaar or phone) per period, with up to a family's tickets.
- At the gate: scan the ticket, check the window, send the pilgrim to the booked line or (lapsed) the free line.
- Run the free line: assign compartments, release them in order, and publish the expected wait.
- Cancel and refund before a cut-off; show no-shows in reports; manage VIP and special quotas.

**Non-functional:**
- **Survive the rush:** lakhs of users in the first minutes; no overselling, no double charges.
- **Fair:** first-come in the waiting room, not "whoever refreshes fastest"; bots blocked.
- **Gate works offline:** scanners must verify tickets if the network drops (signed QR codes).
- **Safe crowds:** the number in each hall and outside must stay under limits; the wait shown must be honest.

## 4. Step 2: estimates
```java
public class DarshanEst {   // back-of-envelope numbers for a big temple's timed-darshan booking (all inputs are assumptions, stated; from memory, not official figures)
    public static void main(String[] a) {
        double pilgrimsPerDay = 80_000, perMinute = 25 * 4, hours = 16;   // 4 queue lines in parallel, 25 a minute each
        System.out.printf("darshan capacity: %,.0f a minute x %.0f hours = %,.0f a day (demand %,.0f, so %.0f%% of a day's capacity)%n", perMinute, hours, perMinute * 60 * hours, pilgrimsPerDay, pilgrimsPerDay / (perMinute * 60 * hours) * 100);
        double ticketsPerDay = 25_000, daysReleased = 90, users = 10e5, reqPerUser = 20, rushSeconds = 600;
        System.out.printf("release day: %,.0f days x %,.0f tickets = %,.1f lakh tickets; %,.0f lakh users x %.0f requests in %.0f minutes = %,.0f requests a second%n", daysReleased, ticketsPerDay, daysReleased * ticketsPerDay / 1e5, users / 1e5, reqPerUser, rushSeconds / 60, users * reqPerUser / rushSeconds);
        double slotsPerDay = 16; System.out.printf("inventory rows: %,.0f slots; if 30%% of buyers want the 5 morning slots of the 26 weekend days, each of those %d rows takes %,.1f booking attempts a second%n", daysReleased * slotsPerDay, 26 * 5, users * 0.3 / (26 * 5) / rushSeconds);
        double admitPerMin = 5_000; System.out.printf("a virtual waiting room admitting %,.0f a minute sells the %,.1f lakh tickets in %,.0f minutes (%.1f hours) if each buys 4 (one family)%n", admitPerMin, daysReleased * ticketsPerDay / 1e5, daysReleased * ticketsPerDay / 4 / admitPerMin, daysReleased * ticketsPerDay / 4 / admitPerMin / 60);
        double price = 300; System.out.printf("payments: %,.1f lakh tickets x Rs %.0f = Rs %,.1f crore, about %,.0f payment calls a second over those hours%n", daysReleased * ticketsPerDay / 1e5, price, daysReleased * ticketsPerDay * price / 1e7, daysReleased * ticketsPerDay / 4 / (daysReleased * ticketsPerDay / 4 / admitPerMin * 60));
        double freeWaiting = 30_000, freeShare = 1 - ticketsPerDay / pilgrimsPerDay, throughputFree = perMinute * 60 * freeShare;
        System.out.printf("Little's law for the free line: %,.0f people waiting / %,.0f an hour (the %.0f%% of capacity left for walk-ins) = %.1f hours of wait%n", freeWaiting, throughputFree, freeShare * 100, freeWaiting / throughputFree);
        double perCompartment = 1_500; System.out.printf("waiting halls: %,.0f people need %.0f compartments of %,.0f%n", freeWaiting, Math.ceil(freeWaiting / perCompartment), perCompartment);
        double noShow = 0.12; System.out.printf("no-shows at %.0f%%: %,.0f places a day; without a walk-in line they would be lost; with one they go to walk-ins%n", noShow * 100, ticketsPerDay * noShow);
        double bytesPerTicket = 1_000; System.out.printf("storage: %,.0f tickets a day x %,.0f bytes = %.0f MB a day, %.0f GB a year (with ID photos 50x more)%n", ticketsPerDay, bytesPerTicket, ticketsPerDay * bytesPerTicket / 1e6, ticketsPerDay * bytesPerTicket * 365 / 1e9);
    }
}
```

Real output (JDK 21):

```text
darshan capacity: 100 a minute x 16 hours = 96,000 a day (demand 80,000, so 83% of a day's capacity)
release day: 90 days x 25,000 tickets = 22.5 lakh tickets; 10 lakh users x 20 requests in 10 minutes = 33,333 requests a second
inventory rows: 1,440 slots; if 30% of buyers want the 5 morning slots of the 26 weekend days, each of those 130 rows takes 3.8 booking attempts a second
a virtual waiting room admitting 5,000 a minute sells the 22.5 lakh tickets in 113 minutes (1.9 hours) if each buys 4 (one family)
payments: 22.5 lakh tickets x Rs 300 = Rs 67.5 crore, about 83 payment calls a second over those hours
Little's law for the free line: 30,000 people waiting / 4,125 an hour (the 69% of capacity left for walk-ins) = 7.3 hours of wait
waiting halls: 30,000 people need 20 compartments of 1,500
no-shows at 12%: 3,000 places a day; without a walk-in line they would be lost; with one they go to walk-ins
storage: 25,000 tickets a day x 1,000 bytes = 25 MB a day, 9 GB a year (with ID photos 50x more)
```

**What the numbers say:**
- The gate, not the database, is the limit: 96,000 places a day, whatever the software.
- The release rush is the only hard load: tens of thousands of requests a second for minutes, on 1,440 inventory rows. A waiting room turns that into a steady 5,000 users a minute, which a normal database handles.
- Little's law (people waiting = arrival rate × wait) is the honest way to show walk-ins their wait: count the people ahead, divide by the free line's share of the gate.

## 5. Step 3: the API
- `POST /queue/join {releaseId}` → `{queueToken, position}`; `GET /queue/{token}` → position, or `{admitted: true, sessionUntil}`.
- `GET /slots?date=` → slots with tickets left (from a cache, refreshed every few seconds).
- `POST /holds {slotId, persons:[...], idempotencyKey}` → `201 {holdId, expiresAt}` (10 minutes) or `409 SOLD_OUT`; `POST /bookings {holdId, paymentRef}` → a ticket with a **signed QR code**.
- `POST /gate/scan {qr, gateId, at}` → `BOOKED_LINE` / `FREE_LINE (lapsed)` / `REJECTED (wrong day, used)`; works offline by checking the signature and recording a used-list to sync.
- `GET /free-line/status` → people waiting, compartments full, expected wait.

## 6. Step 4: the data model
- `slot(slot_id PK, date, start, quota, sold, held)`; selling is `UPDATE slot SET held = held + :n WHERE slot_id = :id AND sold + held + :n <= quota` (one row update, no read-then-write race).
- `hold(hold_id PK, slot_id, identity, persons, expires_at)`; a job releases expired holds back to `held`.
- `ticket(ticket_id PK, slot_id, identity, persons, status BOOKED|USED|CANCELLED|LAPSED, qr_sig)`; unique `(identity, period)` for one booking per identity.
- `gate_event(event_id PK, ticket_id, gate_id, at, result)`: idempotent by `event_id`, synced from offline scanners.
- `compartment(id PK, capacity, filled, opened_at, released_at)` and a counter of the free line.

## 7. Step 5: the high-level design
- **Waiting room:** a CDN-served page and a token service; users get a position at the release time (randomised among those who joined before it, from memory a common fairness choice), then are admitted at a fixed rate. Bot checks (CAPTCHA, device limits) happen here.
- **Booking service:** holds, payments and tickets on a single primary database; slot rows are the only contention point.
- **Ticket signer:** signs QR codes with a private key; gates carry the public key.
- **Gate app:** scans offline, sends to the booked or free line, syncs events.
- **Crowd service:** compartment counts, line counts, the expected-wait board (Little's law over the last hour's gate rate).
- **Reports:** no-shows, lapses, waits by line, for tuning the quota.

## 8. Deep dive: the rules
- Tickets per slot go to the first `quota` planners of that slot (lowest ids, the lab's "first in the waiting room").
- A ticket holder arriving at minute `a` for a slot starting at `s`: if `a > s + 60`, the slot has lapsed (free line at `a`); else the booked line at `max(a, s − 30)` (early arrivals wait at the gate).
- Everyone else joins the free line when they arrive; nobody arrives after the free line closes.
- Each minute: joins first (by join minute, then id), then up to 25 served, booked line first.
- A no-show never arrives; their place is filled by the next person waiting.

## 9. The simulation: a tiny world, a full day, ten planted bugs
```java
import java.util.*; import java.io.*;
public class DarshanSim {   // timed darshan slots at a busy temple: a tiny traced world, a full day under 3 policies, an independent ledger, planted bugs
    static String BUG = "";                                   // a planted bug's name, or "" for the correct simulation
    static boolean bug(String b) { return BUG.equals(b); }
    // the lab's rules (my own, from memory of how such temples work, simplified): slots of SLOT minutes; a ticket holder may join the booked line
    // from EARLY minutes before the slot starts; arriving more than GRACE minutes after the start, the slot has lapsed and they join the free line;
    // each minute the darshan passes up to C people, booked line first, then the free line, each first-come-first-served (by join minute, then id)
    static int SLOT, EARLY, GRACE, C, CLOSE, HALL;
    record Person(int id, boolean planner, int slot, int offset, boolean show, int walkArr) {}
    static List<Person> world = new ArrayList<>();
    static boolean[] ticket;                                  // per person, under the current policy
    static List<String> log = new ArrayList<>();             // ARRIVE id m T|W, JOIN id m B|F, SERVE id m
    static int arrival(Person p) { return p.planner ? Math.max(0, p.slot * SLOT + p.offset) : p.walkArr; }   // early birds for the first slot wait at the gate until opening
    static boolean comes(Person p) { return !p.planner || p.show || bug("NOSHOW_COMES"); }

    static long[] run(int perSlot) {                          // returns the metrics row
        log.clear(); int n = world.size(); ticket = new boolean[n]; int[] sold = new int[CLOSE / SLOT + 1];
        for (Person p : world) if (p.planner && sold[p.slot] < perSlot) { ticket[p.id] = true; sold[p.slot]++; }   // per slot, lowest ids first
        List<List<Integer>> arrive = new ArrayList<>(), joinB = new ArrayList<>(); for (int m = 0; m <= CLOSE; m++) { arrive.add(new ArrayList<>()); joinB.add(new ArrayList<>()); }
        for (Person p : world) { int a = arrival(p); if (comes(p) && a >= 0 && a < CLOSE) arrive.get(a).add(p.id); }
        ArrayDeque<Integer> booked = new ArrayDeque<>(), free = new ArrayDeque<>(); int[] arrAt = new int[n], served = new int[n]; Arrays.fill(served, -1);
        long lapsed = 0, idle = 0, peakFree = 0, peakOutside = 0;
        for (int m = 0; m < CLOSE; m++) {
            List<Integer> joinF = new ArrayList<>();
            for (int id : arrive.get(m)) {
                Person p = world.get(id); arrAt[id] = m; log.add("ARRIVE " + id + " " + m + (ticket[id] ? " T" : " W"));
                if (!ticket[id]) { joinF.add(id); continue; }
                int start = p.slot * SLOT;
                if (!bug("NO_LAPSE") && (bug("GRACE_OFF_BY_ONE") ? m >= start + GRACE : m > start + GRACE)) { lapsed++; if (!bug("LAPSE_DROPS")) joinF.add(id); continue; }
                int j = bug("EARLY_ENTRY") ? m : Math.max(m, start - EARLY);
                joinB.get(Math.min(j, CLOSE)).add(id);
            }
            List<Integer> jb = joinB.get(m); Collections.sort(jb); Collections.sort(joinF);
            for (int id : jb) { booked.add(id); log.add("JOIN " + id + " " + m + " B"); }
            for (int id : joinF) { if (bug("LIFO_FREE")) free.addFirst(id); else free.add(id); log.add("JOIN " + id + " " + m + " F"); }
            int cap = bug("CAP_PLUS_ONE") ? C + 1 : C, done = 0;
            if (!(bug("CLOSE_EARLY") && m == CLOSE - 1))
                while (done < cap && (!booked.isEmpty() || !free.isEmpty())) {
                    int id = bug("FREE_FIRST") ? (!free.isEmpty() ? free.poll() : booked.poll()) : (!booked.isEmpty() ? booked.poll() : free.poll());
                    served[id] = m; done++; log.add("SERVE " + id + " " + m);
                }
            idle += Math.max(0, C - done); peakFree = Math.max(peakFree, free.size()); peakOutside = Math.max(peakOutside, free.size() - HALL);
        }
        List<Integer> wb = new ArrayList<>(), wf = new ArrayList<>(); long unB = 0, unF = 0, noShow = 0;
        for (Person p : world) {
            if (ticket[p.id] && !p.show) noShow++;
            int a = arrival(p); if (!comes(p) || a < 0 || a >= CLOSE) continue;
            boolean asBooked = ticket[p.id] && !(a > p.slot * SLOT + GRACE && !bug("NO_LAPSE"));
            if (served[p.id] < 0) { if (asBooked) unB++; else unF++; continue; }
            int w = served[p.id] - (bug("WAIT_FROM_JOIN") && asBooked ? Math.max(a, p.slot * SLOT - EARLY) : arrAt[p.id]); (asBooked ? wb : wf).add(w);
        }
        return new long[]{wb.size(), wf.size(), unB, unF, mean100(wb), mean100(wf), p90(wb), p90(wf), max(wb), max(wf), peakFree, Math.max(0, peakOutside), lapsed, noShow, idle};
    }
    static long mean100(List<Integer> w) { long s = 0; for (int x : w) s += x; return w.isEmpty() ? 0 : (s * 100 + w.size() / 2) / w.size(); }   // mean x 100, half up
    static long p90(List<Integer> w) { if (w.isEmpty()) return 0; List<Integer> s = new ArrayList<>(w); Collections.sort(s); return s.get((int) Math.ceil(0.9 * s.size()) - 1); }
    static long max(List<Integer> w) { long m = 0; for (int x : w) m = Math.max(m, x); return m; }
    static final String[] COLS = {"servedB", "servedF", "unservedB", "unservedF", "meanWaitB", "meanWaitF", "p90B", "p90F", "maxB", "maxF", "peakFreeLine", "peakOutsideHall", "lapsed", "noShowTickets", "idleCapacity"};

    // ---- the independent ledger: replays the log with its own state and checks every rule ----
    static long checks, failed; static String firstFail;
    static void ok(boolean c, String what) { checks++; if (!c) { failed++; if (firstFail == null) firstFail = what; } }
    static void ledger(int perSlot, long[] row) {
        int n = world.size(); boolean[] tk = new boolean[n]; Map<Integer, Integer> perSlotSold = new HashMap<>();
        for (Person p : world) if (p.planner) { int s = perSlotSold.merge(p.slot, 1, Integer::sum); tk[p.id] = s <= perSlot; }
        TreeSet<long[]> qb = new TreeSet<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])), qf = new TreeSet<>(qb.comparator());
        int[] arr = new int[n], srv = new int[n], joinM = new int[n]; char[] line = new char[n]; Arrays.fill(arr, -1); Arrays.fill(srv, -1); Arrays.fill(joinM, -1);
        int curMin = -1, servedThisMin = 0; long idle = 0, peakF = 0, lapsed = 0;
        Runnable endMinute = () -> {};
        List<String> L = new ArrayList<>(log); L.add("END 0 " + CLOSE);
        for (String e : L) {
            String[] f = e.split(" "); int id = Integer.parseInt(f[1]), m = Integer.parseInt(f[2]);
            while (curMin < m) {                                   // close the minute: work-conserving, then the next minute starts
                if (curMin >= 0) { ok(servedThisMin == C || qb.isEmpty() && qf.isEmpty(), "minute " + curMin + " left capacity unused with people waiting"); idle += C - servedThisMin; peakF = Math.max(peakF, qf.size()); }
                curMin++; servedThisMin = 0;
            }
            if (f[0].equals("END")) break;
            Person p = world.get(id);
            switch (f[0]) {
                case "ARRIVE" -> { ok(arr[id] < 0, id + " arrives twice"); arr[id] = m; ok(m == arrival(p), id + " arrives at the wrong minute");
                    ok(!p.planner || p.show, id + " is a no-show but arrived"); ok(f[3].equals(tk[id] ? "T" : "W"), id + " ticket flag"); }
                case "JOIN" -> { ok(arr[id] >= 0 && joinM[id] < 0, id + " joins without arriving or twice"); joinM[id] = m; line[id] = f[3].charAt(0);
                    boolean late = tk[id] && arr[id] > p.slot * SLOT + GRACE; if (late) lapsed++;
                    char want = tk[id] && !late ? 'B' : 'F'; ok(line[id] == want, id + " joined line " + line[id] + ", rules say " + want);
                    int wantM = want == 'B' ? Math.max(arr[id], p.slot * SLOT - EARLY) : arr[id]; ok(m == wantM, id + " joined at " + m + ", rules say " + wantM);
                    (line[id] == 'B' ? qb : qf).add(new long[]{m, id}); }
                case "SERVE" -> { ok(srv[id] < 0, id + " served twice"); srv[id] = m; servedThisMin++; ok(servedThisMin <= C, "minute " + m + " served more than " + C);
                    TreeSet<long[]> q = line[id] == 'B' ? qb : qf; ok(!q.isEmpty() && q.first()[1] == id, id + " was not the head of its line");
                    if (line[id] == 'F') ok(qb.isEmpty(), id + " (free line) served while the booked line waited");
                    q.remove(new long[]{joinM[id], id}); }
            }
        }
        for (Person p : world) { int a = arrival(p); boolean should = (!p.planner || p.show) && a >= 0 && a < CLOSE; ok(should == (arr[p.id] >= 0), p.id + " arrival present = " + (arr[p.id] >= 0) + ", rules say " + should);
            if (arr[p.id] >= 0) ok(joinM[p.id] >= 0 || !tk[p.id] && false, p.id + " arrived but never joined a line"); }
        List<Integer> wb = new ArrayList<>(), wf = new ArrayList<>(); long unB = 0, unF = 0, noShow = 0;
        for (Person p : world) { if (tk[p.id] && !p.show) noShow++; if (arr[p.id] < 0) continue; boolean b = line[p.id] == 'B';
            if (srv[p.id] < 0) { if (b) unB++; else unF++; } else (b ? wb : wf).add(srv[p.id] - arr[p.id]); }
        long[] mine = {wb.size(), wf.size(), unB, unF, mean100(wb), mean100(wf), p90(wb), p90(wf), max(wb), max(wf), peakF, Math.max(0, peakF - HALL), lapsed, noShow, idle};
        for (int i = 0; i < mine.length; i++) ok(mine[i] == row[i], "metric " + COLS[i] + ": simulation " + row[i] + ", ledger " + mine[i]);
    }

    static void tinyWorld() {
        SLOT = 10; EARLY = 3; GRACE = 6; C = 1; CLOSE = 30; HALL = 2; world.clear();
        int[][] p = {{1, 0, -5, 1, 0}, {1, 0, 2, 1, 0}, {1, 0, 8, 1, 0}, {1, 1, 0, 0, 0}, {1, 1, -5, 1, 0}, {1, 2, 7, 1, 0}, {0, 0, 0, 1, 0}, {0, 0, 0, 1, 0}, {0, 0, 0, 1, 1}, {0, 0, 0, 1, 9}, {0, 0, 0, 1, 9}, {0, 0, 0, 1, 12}};
        for (int i = 0; i < p.length; i++) world.add(new Person(i, p[i][0] == 1, p[i][1], p[i][2], p[i][3] == 1, p[i][4]));
    }
    static void fullWorld() {
        SLOT = 60; EARLY = 30; GRACE = 60; C = 25; CLOSE = 960; HALL = 3000; world.clear(); Random r = new Random(13000);
        for (int i = 0; i < 28000; i++) {
            boolean planner = i % 13 < 9;                           // 9 in 13 plan ahead and try to book online
            int slot = r.nextInt(15), off = -40 + r.nextInt(121); boolean show = r.nextInt(100) < 88;
            int walk = r.nextInt(100) < 60 ? r.nextInt(300) : r.nextInt(900);
            world.add(new Person(i, planner, slot, off, show, walk));
        }
    }
    public static void main(String[] a) throws Exception {
        if (a.length == 2 && a[0].equals("dump")) { fullWorld(); try (PrintWriter w = new PrintWriter(a[1])) { for (Person p : world) w.println(p.id + " " + (p.planner ? 1 : 0) + " " + p.slot + " " + p.offset + " " + (p.show ? 1 : 0) + " " + p.walkArr);
            for (int k : new int[]{0, 900, 1008}) { long[] row = run(k); w.println("ROW " + k + " " + Arrays.toString(row)); for (String e : log) if (e.startsWith("SERVE")) w.println(e); } } return; }
        System.out.println("== Tiny world: slots of 10 minutes, join from 3 before, lapse after 6, 1 person a minute, 30 minutes, 2 tickets a slot ==");
        tinyWorld(); long[] t = run(2); for (String e : log) System.out.println("  " + e);
        System.out.println("  metrics " + row(t)); checks = 0; failed = 0; firstFail = null; ledger(2, t); System.out.println("  ledger: " + checks + " checks, " + failed + " failed");
        System.out.println("\n== Full day: 28,000 pilgrims (19,386 plan ahead, 88% of them come), 25 a minute for 16 hours = 24,000 places, hall of 3,000 ==");
        fullWorld(); long tot = 0, bad = 0;
        String[] names = {"walk-in only (no slots)", "slots: 900 an hour (60%)", "slots + 12% overbooking (1,008)"}; int[] K = {0, 900, 1008}; long[][] rows = new long[3][];
        for (int i = 0; i < 3; i++) { rows[i] = run(K[i]); checks = 0; failed = 0; firstFail = null; ledger(K[i], rows[i]); tot += checks; bad += failed; System.out.println(names[i] + ": " + row(rows[i]) + "; log " + log.size() + " events"); }
        tinyWorld(); checks = 0; failed = 0; ledger(2, run(2)); tot += checks; bad += failed;
        System.out.printf("ledger over the 3 policies and the tiny world: %,d checks, %d failed%n", tot, bad);
        System.out.println("\n== Planted bugs (each must fail some ledger check) ==");
        int caught = 0; String[] bugs = {"FREE_FIRST", "CAP_PLUS_ONE", "EARLY_ENTRY", "NO_LAPSE", "LAPSE_DROPS", "LIFO_FREE", "NOSHOW_COMES", "WAIT_FROM_JOIN", "GRACE_OFF_BY_ONE", "CLOSE_EARLY"};
        for (String b : bugs) { BUG = b; fullWorld(); checks = 0; failed = 0; firstFail = null; for (int k : K) ledger(k, run(k)); if (failed > 0) caught++;
            System.out.printf("%-17s %,9d failed, first: %s%n", b, failed, firstFail); }
        BUG = ""; System.out.println("caught " + caught + " of " + bugs.length);
    }
    static String row(long[] r) { StringBuilder s = new StringBuilder(); for (int i = 0; i < r.length; i++) s.append(i == 0 ? "" : ", ").append(COLS[i]).append(' ').append(i == 4 || i == 5 ? String.format("%.2f", r[i] / 100.0) : String.valueOf(r[i])); return s.toString(); }
}
```

Real output (JDK 21):

```text
== Tiny world: slots of 10 minutes, join from 3 before, lapse after 6, 1 person a minute, 30 minutes, 2 tickets a slot ==
  ARRIVE 0 0 T
  ARRIVE 6 0 W
  ARRIVE 7 0 W
  JOIN 0 0 B
  JOIN 6 0 F
  JOIN 7 0 F
  SERVE 0 0
  ARRIVE 8 1 W
  JOIN 8 1 F
  SERVE 6 1
  ARRIVE 1 2 T
  JOIN 1 2 B
  SERVE 1 2
  SERVE 7 3
  SERVE 8 4
  ARRIVE 4 5 T
  JOIN 4 7 B
  SERVE 4 7
  ARRIVE 2 8 W
  JOIN 2 8 F
  SERVE 2 8
  ARRIVE 9 9 W
  ARRIVE 10 9 W
  JOIN 9 9 F
  JOIN 10 9 F
  SERVE 9 9
  SERVE 10 10
  ARRIVE 11 12 W
  JOIN 11 12 F
  SERVE 11 12
  ARRIVE 5 27 T
  JOIN 5 27 F
  SERVE 5 27
  metrics servedB 3, servedF 8, unservedB 0, unservedF 0, meanWaitB 0.67, meanWaitF 1.00, p90B 2, p90F 3, maxB 2, maxF 3, peakFreeLine 2, peakOutsideHall 0, lapsed 1, noShowTickets 1, idleCapacity 19
  ledger: 186 checks, 0 failed

== Full day: 28,000 pilgrims (19,386 plan ahead, 88% of them come), 25 a minute for 16 hours = 24,000 places, hall of 3,000 ==
walk-in only (no slots): servedB 0, servedF 24000, unservedB 0, unservedF 1670, meanWaitB 0.00, meanWaitF 130.19, p90B 0, p90F 182, maxB 0, maxF 190, peakFreeLine 4737, peakOutsideHall 1737, lapsed 0, noShowTickets 0, idleCapacity 0; log 75340 events
slots: 900 an hour (60%): servedB 9896, servedF 14104, unservedB 0, unservedF 1670, meanWaitB 0.85, meanWaitF 218.09, p90B 3, p90F 323, maxB 13, maxF 339, peakFreeLine 4737, peakOutsideHall 1737, lapsed 1957, noShowTickets 1647, idleCapacity 0; log 75340 events
slots + 12% overbooking (1,008): servedB 11077, servedF 12923, unservedB 0, unservedF 1670, meanWaitB 0.97, meanWaitF 237.07, p90B 3, p90F 356, maxB 13, maxF 370, peakFreeLine 4737, peakOutsideHall 1737, lapsed 2198, noShowTickets 1845, idleCapacity 0; log 75340 events
ledger over the 3 policies and the tiny world: 970,218 checks, 0 failed

== Planted bugs (each must fail some ledger check) ==
FREE_FIRST           30,367 failed, first: 817 (free line) served while the booked line waited
CAP_PLUS_ONE          5,763 failed, first: minute 0 served more than 25
EARLY_ENTRY           1,868 failed, first: 865 joined at 20, rules say 30
NO_LAPSE              4,157 failed, first: 8804 joined line B, rules say F
LAPSE_DROPS           4,157 failed, first: 5 arrived but never joined a line
LIFO_FREE            51,027 failed, first: 27982 was not the head of its line
NOSHOW_COMES         13,980 failed, first: 398 is a no-show but arrived
WAIT_FROM_JOIN            6 failed, first: metric meanWaitB: simulation 36, ledger 85
GRACE_OFF_BY_ONE        206 failed, first: 7558 joined line F, rules say B
CLOSE_EARLY               3 failed, first: minute 959 left capacity unused with people waiting
caught 10 of 10
```

**What the run shows:**
- **The tiny world:** person 0 came "before opening" and was served at once; person 4 came at minute 5 for the slot starting at minute 10 and waited at the gate until minute 7 (the window opens 3 minutes early); person 5 came 7 minutes after their slot started, past the 6-minute grace, so their slot lapsed and they joined the free line; person 3 never came; person 2 got no ticket (slot 0's two tickets went to persons 0 and 1) and came as a walk-in. Walk-ins filled every other minute.
- **Slots don't create capacity:** 24,000 served, 1,670 left at closing, the same peak line of 4,737 and 0 idle minutes under **all three policies**. The gate passes 25 a minute either way; the policies only reorder the queue.
- **They move the waiting:** ticket holders' mean wait is under 1 minute (p90 3) while walk-ins' mean wait goes from 130 to 218 minutes with 60% slots, and to 237 minutes with overbooking. Every place promised in advance is taken from someone already standing in the free line.
- **No-shows cost nothing here:** 1,647 tickets were not used, yet the gate never idled, because the free line is a buffer. Overbooking does not recover lost places in this design; it only promises more of the gate. It helps only when there is no walk-in buffer (a timed museum entry, a flight).
- **Lapses are many:** 1,957 ticket holders came more than an hour late and lost the fast line. A shorter grace would push more people into the free line; a longer one would let the booked line swell at some hours.

**The independent check** (`java DarshanSim dump /tmp/day.txt && python3 xcheck.py /tmp/day.txt`):
```python
# independent check of DarshanSim: re-run all 3 policies on the dumped day in Python and compare every darshan (person, minute) and the metrics row
import sys, math, heapq, collections
SLOT, EARLY, GRACE, C, CLOSE, HALL = 60, 30, 60, 25, 960, 3000
P = []; rows = {}; serves = collections.defaultdict(list); cur = None
for l in open(sys.argv[1]):
    f = l.split()
    if f[0] == 'ROW': cur = int(f[1]); rows[cur] = [int(x) for x in l[l.index('[') + 1:l.index(']')].split(',')]
    elif f[0] == 'SERVE': serves[cur].append((int(f[1]), int(f[2])))
    else: P.append(tuple(map(int, f)))          # id planner slot offset show walk
def sim(k):
    sold = collections.Counter(); tk = {}
    for i, pl, s, o, sh, w in P:
        tk[i] = bool(pl) and sold[s] < k
        if tk[i]: sold[s] += 1
    events = []                                  # (join minute, line 0 booked / 1 free, id, arrival)
    for i, pl, s, o, sh, w in P:
        if pl and not sh: continue
        a = max(0, s * SLOT + o) if pl else w
        if a >= CLOSE: continue
        if tk[i] and a <= s * SLOT + GRACE: events.append((max(a, s * SLOT - EARLY), 0, i, a))
        else: events.append((a, 1, i, a))
    events.sort(); booked, free = [], []; e = 0; out = []; arr = {}; line = {}; peak = 0
    for m in range(CLOSE):
        while e < len(events) and events[e][0] == m:
            j, ln, i, a = events[e]; heapq.heappush(booked if ln == 0 else free, (j, i)); arr[i] = a; line[i] = ln; e += 1
        for _ in range(C):
            q = booked if booked else free
            if not q: break
            out.append((heapq.heappop(q)[1], m))
        peak = max(peak, len(free))
    srv = dict(out); wb = [srv[i] - arr[i] for i in arr if i in srv and line[i] == 0]; wf = [srv[i] - arr[i] for i in arr if i in srv and line[i] == 1]
    mean = lambda w: (sum(w) * 100 + len(w) // 2) // len(w) if w else 0
    p90 = lambda w: sorted(w)[math.ceil(0.9 * len(w)) - 1] if w else 0
    lapsed = sum(1 for i, pl, s, o, sh, w in P if tk[i] and sh and max(0, s * SLOT + o) < CLOSE and max(0, s * SLOT + o) > s * SLOT + GRACE)
    noshow = sum(1 for i, pl, s, o, sh, w in P if tk[i] and not sh)
    un = lambda ln: sum(1 for i in arr if line[i] == ln and i not in srv)
    idle = CLOSE * C - len(out)
    return out, [len(wb), len(wf), un(0), un(1), mean(wb), mean(wf), p90(wb), p90(wf), max(wb, default=0), max(wf, default=0), peak, max(0, peak - HALL), lapsed, noshow, idle]
tot = bad = rbad = 0
for k in sorted(rows):
    out, row = sim(k); tot += len(out); d = sum(1 for x, y in zip(out, serves[k]) if x != y) + abs(len(out) - len(serves[k])); bad += d
    rb = row != rows[k]; rbad += rb; print(f'{k} tickets an hour: {len(out):,} darshans, {d} differ; metrics row {"differs: " + str(row) if rb else "equal"}')
print(f'total: {bad} of {tot:,} darshans differ, {rbad} of {len(rows)} rows differ')
# test of the test: move 100 random darshans one minute later in a copy of the Java list
import random; R = random.Random(13001); k = 900; cp = list(serves[k]); idx = R.sample(range(len(cp)), 100)
for i in idx: cp[i] = (cp[i][0], cp[i][1] + 1)
out, _ = sim(k); print('test of the test: 100 darshans moved one minute in a copy, flagged', sum(1 for x, y in zip(out, cp) if x != y), 'of 100')
```

Real output:

```text
0 tickets an hour: 24,000 darshans, 0 differ; metrics row equal
900 tickets an hour: 24,000 darshans, 0 differ; metrics row equal
1008 tickets an hour: 24,000 darshans, 0 differ; metrics row equal
total: 0 of 72,000 darshans differ, 0 of 3 rows differ
test of the test: 100 darshans moved one minute in a copy, flagged 100 of 100
```

## 10. Deep dive: the release rush
- **Problem:** 10 lakh users hit "book" at 10:00:00. Without control, the database gets 33,000 requests a second on 1,440 rows, the page times out, people retry, and the load doubles.
- **Waiting room:** everyone who arrives before 10:00 gets a random position (so refreshing early doesn't help), later arrivals go to the back; the gate admits 5,000 a minute with a session of 10 minutes. The booking database then sees a steady, small load.
- **Holds, not instant sales:** a 10-minute hold reserves the seats while the user pays; the hold row expires automatically. The conditional `UPDATE … WHERE sold + held + n <= quota` cannot oversell, even with many app servers.
- **Read paths from a cache:** slot availability is shown from a cache updated every few seconds; it may show "12 left" when 0 are left, and the hold then fails cleanly with `SOLD_OUT`.
- **Bots and touts:** one booking per identity per period, CAPTCHA at the waiting room, limits per device and payment card, and names on tickets checked at the gate.

## 11. Deep dive: two lines, one gate
- **Priority:** the booked line goes first; the free line gets whatever is left each minute. Because ticket holders arrive spread over a window, the booked line stays short (a mean under a minute in the lab) and the free line absorbs every bump.
- **The quota is the dial:** 0% = everyone waits about the same; 60% = a fast line and a slow line; near 100% = walk-ins wait all day. A temple sets it by policy (how much to guarantee to people who planned) and by fairness to those who can't book online.
- **Honest waits:** the board shows `people ahead in the free line / (gate rate × free share)`, measured over the last hour, not a fixed guess.

## 12. Deep dive: late, early and absent
- **Early:** wait at the gate until the window opens, so the booked line isn't flooded by people for later slots.
- **Late:** a grace period, then the slot lapses; the person is not turned away, just sent to the free line. Counting lapses per slot tells the temple whether its window is realistic.
- **Absent:** with a free line, a no-show's place goes to the next walk-in automatically. Overbooking is only worth it where unused places are lost.

## 13. Failures
- **Payment succeeds, booking times out:** the payment reference is the idempotency key; a reconciler turns paid holds into tickets or refunds.
- **Gate network down:** scanners verify signatures offline and keep a local used-list; duplicates across gates are caught at sync (and are rare, since a QR is used once at one gate).
- **Waiting room overload:** it's static and CDN-served; the token service is the only dynamic part and scales by sharding positions.
- **Crowd surge (a festival, a delayed slot):** the crowd service stops admitting walk-ins to compartments at the limit, shows the outside line, and can pause the booked line's early window.
- **Double booking by one identity:** a unique index on `(identity, period)`; the second hold fails.

## 14. Java built-ins used today, explained
- **`ArrayDeque`:** the two lines in the simulation: `add` at the back, `poll` from the front (`addFirst` is the planted LIFO bug).
- **`TreeSet` with a comparator:** the ledger's own lines, ordered by (join minute, id), so "the head of the line" is `first()`.
- **`Collections.sort`** on each minute's joiners, so ties are broken by id the same way in Java and Python.
- **`record Person(...)`:** an immutable person in two lines.
- **`Math.ceil(0.9 * n) - 1`:** the p90 index (the smallest wait that 90% are at or under).

## 15. Common mistakes
1. **Thinking slots add capacity:** they only reorder the queue; the gate rate decides how many get in.
2. **Selling directly against the database during the release:** use a waiting room and holds.
3. **Read-then-write seat counts:** two servers both read "1 left" and both sell. Use one conditional update.
4. **Turning late ticket holders away:** send them to the free line instead; nobody travels to a temple to be sent home.
5. **Overbooking where a walk-in line exists:** it only shifts places from walk-ins to ticket holders.
6. **A fixed "3 hours wait" board:** compute it from the people ahead and the measured gate rate.
7. **Ignoring offline gates:** hill-temple networks fail; sign tickets.

## 16. Every-corner checklist
- [ ] Gate rate and daily capacity; demand vs capacity.
- [ ] Release: waiting room, fair positions, admission rate, holds with expiry, conditional update.
- [ ] One booking per identity; bots and touts.
- [ ] Entry window, lapse rule, early arrivals at the gate.
- [ ] Booked line first; free line FIFO; work-conserving gate.
- [ ] No-shows and overbooking, with and without a buffer.
- [ ] Compartments, outside line, honest wait (Little's law).
- [ ] Offline gate scans, idempotent sync; payment reconciliation.

## 17. Interview questions with answers
1. **How do you handle 10 lakh users at release time?** A CDN-served waiting room with random positions for early arrivals, admission at a rate the booking system can take, short holds, and a conditional update per slot row; availability shown from a cache.
2. **How do you prevent overselling?** `UPDATE slot SET held = held + n WHERE id = ? AND sold + held + n <= quota` and check the row count; holds expire back.
3. **Do slots reduce waiting?** Not in total: the same number pass the gate. They cut waits for ticket holders and raise them for walk-ins (lab: under 1 minute vs 130 → 218 minutes).
4. **What happens to a no-show's place?** With a walk-in line, the next walk-in takes it; without one, it's lost.
5. **Should you overbook?** Only where unused places are lost. With a free line, overbooking only promises more of the gate in advance (lab: walk-ins 218 → 237 minutes).
6. **How do you show an honest wait?** People ahead divided by the free line's measured throughput over the last hour.
7. **How do gates work without network?** Signed QR codes verified with a public key; a local used-list; idempotent sync.
8. **What do you do with a pilgrim who is 2 hours late?** The slot lapses; they join the free line.

## 18. Scenario-based questions
1. **"On release day the site went down in the first minute."** Requests went straight to the booking database. Put a waiting room in front, serve availability from a cache, and sell through holds.
2. **"Walk-ins complain their wait doubled after online slots started."** Expected: the slots took 60% of the gate. Lower the quota, add a walk-in-only hour, or show honest waits so people can plan.
3. **"12% of tickets are never used; should we overbook?"** Not while a free line exists: those places already go to walk-ins (lab: 0 idle minutes).
4. **"A slot's booked line had a 40-minute wait one morning."** Many early or late arrivals bunched into one hour (a bus group). Tighten the window, or meter the booked line from the gate.
5. **"Touts booked hundreds of tickets."** One booking per identity per period, names checked at the gate, device and card limits, CAPTCHA in the waiting room.

## 19. Practice tasks and quick revision
**Practice:** [12 problems](day-130-practice-problems.md): 3 estimates (the release rush, the free line's wait, compartments), 3 design questions (a walk-in-only hour, a festival day, families with different arrival times), and 6 Java problems (selling with holds, the gate decision, one minute at the gate, the expected-wait board, the lapse report, the day's queue).

**Related days:** OTP and identity in [HLD Day 93](day-93-phone-verification-and-otp-service.md); seats, RAC and waitlists in [HLD Day 110](day-110-train-seat-reservation-with-rac-and-waitlist.md); a queue fed by limited daily supply, and who goes first, in [HLD Day 129](day-129-lpg-cylinder-booking-and-doorstep-delivery.md).

**Quick revision:**
- The gate rate is the capacity; slots only reorder the queue.
- Release: waiting room → holds → one conditional update per slot row.
- Entry window, lapse into the free line, booked line first, work-conserving gate.
- No-shows are free with a walk-in buffer; overbooking only shifts places.
- Honest wait = people ahead / measured free throughput.

**Revision plan:**
1. Today: replay the tiny world by hand from the rules in Section 8 and check every event.
2. Tomorrow: draw the high-level design from memory and explain the release rush in two minutes.
3. In 3 days: practice problems C2, C3 and C6 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
