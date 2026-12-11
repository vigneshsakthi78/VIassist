# System Design Day 110: Train Seat Reservation With RAC and a Waitlist, like IRCTC (sell **one berth to several passengers on different parts of the journey**, never sell the same segment twice, give the leftover demand **RAC** and **waitlist** places, **promote** them in booking order when someone cancels, survive retries and double cancels, and take the **Tatkal** rush at 10 AM)

**Goal:**
- Design the system end to end: **search and availability** (cached, allowed to be slightly stale), an **inventory owner** per train, date and class that alone decides every booking and cancellation, a **PNR store**, a **waitlist and RAC** with promotions, **payments** that hold and then confirm, **chart preparation** before departure, and a **front door** that survives the Tatkal rush.
- Understand the core idea: a train's seat is not one item but **one item per segment**. A berth from Chennai to Vijayawada can be sold again from Vijayawada to Delhi. Keep each berth as a **bitmask of sold segments** and a booking becomes "find a berth whose bits for my journey are all 0".
- Understand **RAC** (two passengers share one side berth) and the **waitlist**, and the one rule that makes promotions fair: when a place frees up, give it to the **earliest passenger who fits**, RAC before waitlist, and **skip** (don't block on) a passenger whose journey doesn't fit.
- Know the numbers: about 1.3 million tickets a day, a Tatkal burst around **50 times** the average, 3 million inventories in **10 GB** of bitmasks, and why the hottest train needs well under 1% of one thread while the front door takes 16,000 requests a second.
- Ready for: "Design IRCTC", "Design a train or bus booking system", "How do you sell a seat for part of a route?", "How does a waitlist get confirmed?", "How do you handle the Tatkal rush?", "How do you stop double booking?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real reservation system was involved:
  - The sizes and rates in the estimates are my assumptions, some of them rough public figures from memory (tickets a day, number of trains); I didn't check them on the box.
  - The bookings, cancellations and retries in the simulation come from seeds.
  - What I say about how IRCTC and Indian Railways work (RAC on side lower berths, waitlist numbers, Tatkal opening at 10:00 for AC and 11:00 for non-AC classes one day before the journey, quotas, chart preparation a few hours before departure) is as I know it from public information. Rules change; none of it was checked on the box, and the code is my model, not theirs.
- `TrainEstimates` and `TrainSim` print the same output every run: the same md5 on 6 runs (`ebac8b59` and `bc725149`), and the pasted outputs are a 7th run.
- `TrainBench` times the owner's core step. Its timings are ranges over 7 runs (6 before the build plus the one pasted); the berths it chooses are the same in every run.
- **The simulation (`TrainSim`), with its checks:** one train-date with 13 stations (12 segments), 120 berths, 16 RAC slots (8 side berths × 2 halves) and a waitlist of at most 60 passengers. Bookings of 1 to 4 passengers for random journeys; some booking requests are retried with the same request id; cancellations of random earlier bookings, some retried with the same request id and some sent again later with a new id for a PNR already cancelled. Two worlds:
  1. **Normal:** 456 booking requests (6% retries) and 94 cancel requests.
  2. **Tatkal surge:** 845 booking requests (12% retries) and 394 cancel requests (a quarter of all operations).
  - Each world ran with **best fit** (choose the fitting berth with the most segments already sold) and with **first fit** (the first fitting berth), to measure whether best fit sells more.
  - **The checks, after every single operation**, recomputed from the passenger records: no segment of a berth or RAC slot used by two passengers (**double booked**); the inventory bitmasks equal the passengers' journeys (**mask leak**); no RAC slot beyond the 16 (**RAC over**); waitlist never above 60 (**WL over**); no RAC passenger who would fit a free berth and no waitlisted passenger who would fit a free berth or RAC slot (**not maximal**); no promoted passenger who took a place that someone **ahead in the queue** could have used (**queue jumped**); no REGRET while the waitlist had room; and no booking request id that made two PNRs.
  - **An independent check:** `xcheck.py` replays every operation in Python with a different data layout (a set of sold segment numbers per berth, plain lists sorted on demand) and must produce exactly the same final passenger list (status and berth for every passenger) and promotion count; it also re-checks the final state on its own (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - In the first run every check passed in all four correct runs except **queue jumped**, which flagged 1, 1, 2 and 2 operations. These were false alarms in my checker, not in the inventory: a passenger who moved from the waitlist to RAC during the same cancellation looked like an RAC passenger who had been passed over for a berth, but at the moment the berths were handed out they were still on the waitlist (RAC goes first). I changed the check to use each passenger's status **before** the operation; the four correct runs now pass and all 10 bugs are still caught. Nothing in the inventory code changed.
  - `TrainEstimates` first printed a "hot spot" line that rounded to "about 0/s"; I rewrote that line (the hottest inventory, and the retries at the front door) before the md5 runs.
  - `xcheck.py` agreed with the Java program on its first run.

**What you'll be able to do after this:**
- Design a seat inventory where one seat is sold per segment, with no double booking under retries and cancellations.
- Explain RAC, waitlists and fair promotion, and how to check them.
- Explain where the load really is during a booking rush (the front door and payments, not the inventory) and how to protect it.

---

## 1. The problem
A train runs from Chennai to New Delhi with 12 stops in between. Each coach has 72 berths. Riya books Chennai → Vijayawada; an hour later Arjun books Vijayawada → Delhi. **They can have the same berth**: Riya gets off where Arjun gets on. When the train is full, the next people get **RAC** (Reservation Against Cancellation: they can board and share a side berth with another RAC passenger), and after that a **waitlist** number like WL 17. When someone cancels, RAC passengers move up to berths and waitlisted ones move up to RAC or a berth. At 10:00 the morning before the journey, Tatkal booking opens and a crowd tries to book the same few trains in the same minute; many of them tap "Book" twice.

> **Picture:** a long bookshelf where each shelf (a **berth**) is marked off in 12 squares, one per segment of the route. Selling a journey means colouring in its squares on one shelf; two passengers may share a shelf as long as their coloured squares never overlap. RAC is a narrower shelf two people share; the waitlist is a numbered queue by the door. When a passenger cancels, their squares are rubbed out and the clerk walks down the RAC queue, then the waitlist queue, in order, asking each "does your journey fit in the gap now?"

**How it works in one paragraph:** the app searches trains and shows **availability** from a cache (a few seconds stale is fine). To book, it sends `POST /bookings` with a **request id** made on the phone, the train, date, class, journey and passengers. The request goes to the **inventory owner** for that train-date-class (one single-threaded owner, so there's no race between two servers). The owner looks for a berth whose bits for the journey are all 0 (best fit), else an RAC slot, else a waitlist place if the waitlist isn't full, else REGRET. It records the PNR durably, answers, and holds the places for a few minutes while payment completes. A cancellation (with its own request id) frees the bits and **promotes**: RAC passengers in booking order to berths, then waitlisted passengers in booking order to a berth or an RAC slot. A few hours before departure the **chart** is prepared: the inventory is frozen and printed for the train staff.

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Station, segment** | Stations are numbered 0, 1, 2, … along the route; segment s is the stretch from station s to station s + 1 |
| **Journey** | From station f to station t (f < t); it uses segments f to t − 1 (a **half-open** range [f, t)) |
| **Berth** | One sleeping place; sold per segment, so several passengers can use it on different parts of the route |
| **Bitmask** | A number whose bits stand for yes/no flags; here bit s of a berth's `long` is 1 when segment s is sold |
| **Inventory** | All berths, RAC slots and the waitlist for one train, one date, one class |
| **Inventory owner** | The one process that decides every booking and cancellation for an inventory, one at a time |
| **PNR** | Passenger Name Record: the booking number; one PNR holds 1 to 6 passengers |
| **CNF** | Confirmed: the passenger has a berth for the whole journey |
| **RAC** | Reservation Against Cancellation: the passenger has half a side berth (shared) and can travel |
| **WL** | Waitlist: no place yet; may move up when others cancel |
| **REGRET** | Not even a waitlist place: the booking is refused |
| **Promotion** | Moving a passenger up (RAC → CNF, WL → RAC or CNF) after a cancellation |
| **Best fit / first fit** | Choose the fitting berth with the most segments already sold / the first fitting berth |
| **Tatkal** | Indian Railways' last-minute quota that opens one day before the journey; the morning rush |
| **Chart preparation** | Freezing the inventory before departure and producing the passenger list for the train |
| **Request id (idempotency key)** | A unique id made by the app for one action, reused on every retry, so the server does it once |

## 3. Step 1: requirements
**Functional:**
- Search trains between two stations on a date; show each class's availability (`AVAILABLE 34`, `RAC 12`, `WL 57`, `REGRET`) and fare.
- Book 1 to 6 passengers on one PNR for a journey from station f to station t; each passenger gets CNF with a coach and berth, RAC, WL or REGRET.
- Pay within a few minutes; unpaid holds are released.
- Cancel a whole PNR or some passengers; refund by the rules; promote others.
- Show a PNR's current status ("booked WL 23, now RAC 4").
- Quotas: general, ladies, senior citizens, Tatkal (and in reality many more; out of scope beyond "separate inventories").
- Chart preparation before departure; after it, no more bookings or promotions for that train.

**Non-functional:**
- **Never sell a segment twice** (no double booking), even with retries, double clicks and crashes.
- **Fair promotions:** earlier bookings move up first, among those whose journeys fit.
- **Survive the Tatkal rush:** a burst of 50× the average for a few minutes, with most of the crowd on a few trains.
- **Availability may be stale for searching** (seconds), but the booking decision is always made on the real inventory.
- **Durable:** a PNR, once answered, survives a crash.

**Out of scope:** fares and dynamic pricing, the payment gateway itself (Day 17), the waiting room in front of the site (Day 90), refunds math.

## 4. Step 2: estimates
> **In one line:** about 1.3 million tickets a day, a Tatkal burst of about 800 tickets a second (54× the average), 40 availability reads per ticket, 3.1 million inventories that fit in 10 GB of bitmasks, and an inventory owner so lightly loaded that even the hottest train needs 0.5% of one thread; the hard part is the 16,000 requests a second at the front door.
>
> **Picture:** the railway's planning sheet: how many trains, how many shelves, how many people at the window at 10:00.

```java
// Back-of-the-envelope numbers for a national train reservation system. Every input is an assumption, written next to its name
// (the IRCTC-like figures are rough public-reporting numbers from memory, not checked on the box).
public class TrainEstimates {
    public static void main(String[] args) {
        double tickets = 1_300_000, paxPerTicket = 1.8, trains = 13_000, daysAhead = 60, classesPerTrain = 4;
        System.out.printf("bookings: %,.0f tickets/day x %.1f passengers = %,.0f passengers/day; average %.0f tickets/s%n", tickets, paxPerTicket, tickets * paxPerTicket, tickets / 86_400);
        double tatkalShare = 0.15, tatkalBurstShare = 0.5, burstS = 120;
        double burst = tickets * tatkalShare * tatkalBurstShare / burstS;
        System.out.printf("Tatkal window: %.0f%% of tickets, half of them in the first %.0f s = %,.0f tickets/s (%.0fx the average)%n", tatkalShare * 100, burstS, burst, burst / (tickets / 86_400));
        double searchesPerTicket = 40;
        System.out.printf("availability reads: %.0f per ticket = %,.0f/day, %,.0f/s at the Tatkal peak%n", searchesPerTicket, tickets * searchesPerTicket, burst * searchesPerTicket);
        double trainDates = trains * daysAhead, inventories = trainDates * classesPerTrain;
        System.out.printf("inventories: %,.0f trains x %.0f days ahead = %,.0f train-dates; x %.0f classes = %,.0f inventories%n", trains, daysAhead, trainDates, classesPerTrain, inventories);
        double berthsPerClass = 400, maskBytes = 8;
        System.out.printf("bitmask inventory: %,.0f inventories x %.0f berths x %.0f B = %.1f GB (one 64-bit word per berth covers up to 64 segments)%n", inventories, berthsPerClass, maskBytes, inventories * berthsPerClass * maskBytes / 1e9);
        double paxRecord = 300;
        System.out.printf("passenger records on sale: %,.0f passengers/day x %.0f days x %.0f B = %.0f GB%n", tickets * paxPerTicket, daysAhead, paxRecord, tickets * paxPerTicket * daysAhead * paxRecord / 1e9);
        double hotShare = 0.03, opsPerOwner = 5_000, hot = burst * hotShare;
        System.out.printf("hottest inventory: %.0f%% of the peak on one train-class = %,.0f bookings/s = %.1f%% of one owner thread at %,.0f/s%n", hotShare * 100, hot, 100 * hot / opsPerOwner, opsPerOwner);
        double attempts = 20;
        System.out.printf("but people try again: %.0f attempts per ticket at the peak = %,.0f requests/s at the front door, %,.0f/s for the hottest train%n", attempts, burst * attempts, hot * attempts);
        double owners = 64;
        System.out.printf("owner nodes: %,.0f inventories / %.0f nodes = %,.0f inventories each, %.1f MB of masks each%n", inventories, owners, inventories / owners, inventories / owners * berthsPerClass * maskBytes / 1e6);
    }
}
```

Real output (JDK 21):

```text
bookings: 1,300,000 tickets/day x 1.8 passengers = 2,340,000 passengers/day; average 15 tickets/s
Tatkal window: 15% of tickets, half of them in the first 120 s = 813 tickets/s (54x the average)
availability reads: 40 per ticket = 52,000,000/day, 32,500/s at the Tatkal peak
inventories: 13,000 trains x 60 days ahead = 780,000 train-dates; x 4 classes = 3,120,000 inventories
bitmask inventory: 3,120,000 inventories x 400 berths x 8 B = 10.0 GB (one 64-bit word per berth covers up to 64 segments)
passenger records on sale: 2,340,000 passengers/day x 60 days x 300 B = 42 GB
hottest inventory: 3% of the peak on one train-class = 24 bookings/s = 0.5% of one owner thread at 5,000/s
but people try again: 20 attempts per ticket at the peak = 16,250 requests/s at the front door, 488/s for the hottest train
owner nodes: 3,120,000 inventories / 64 nodes = 48,750 inventories each, 156.0 MB of masks each
```

- **The burst is the design:** the average is 15 tickets a second; Tatkal pushes it to about 800 a second, and people try again and again, so the front door sees **16,000 requests a second**.
- **Reads dwarf writes:** 40 availability reads per ticket. Serve them from a cache refreshed by the owners, never from the owner on every search.
- **The inventory is small:** one `long` per berth covers a route of up to 64 segments; all 3.1 million inventories are **10 GB**, so each of 64 owner nodes holds about 156 MB in memory.
- **The owner is not the bottleneck:** even the hottest train-class gets about 24 bookings a second, about **0.5% of one thread** at 5,000 decisions a second. One single-threaded owner per inventory is safe and simple. The pain is in front of it: login, captcha, payment, and the waiting room.

## 5. Step 3: the API
```http
GET  /v1/trains?from=MAS&to=NDLS&date=2026-12-20          -> trains with classes and cached availability ("AVAILABLE 34", "RAC 8", "WL 57")
POST /v1/bookings
Idempotency-Key: 0b9e...-77                               (made by the app, the same on every retry)
{ "train": "12621", "date": "2026-12-20", "class": "3A", "quota": "GN", "from": "MAS", "to": "BZA",
  "passengers": [ {"name": "Riya", "age": 28, "berthPref": "LB"}, {"name": "Arjun", "age": 30} ] }

201 { "pnr": "4521873390", "status": "HELD", "payBy": "2026-12-08T10:07:00+05:30",
      "passengers": [ {"status": "CNF", "coach": "B2", "berth": 17}, {"status": "RAC", "number": 4} ] }
200 (same body, "replayed": true)                         (a retry of the same key: the first answer, no new PNR)
409 { "status": "REGRET" }

POST /v1/bookings/{pnr}/payment-confirmations              (from the payment service, with the payment's id; idempotent)
POST /v1/bookings/{pnr}/cancellations                      Idempotency-Key: ...   { "passengers": [1, 2] }
GET  /v1/bookings/{pnr}                                    -> booked status and current status of each passenger
```
- **The idempotency key stops double booking from double clicks:** the second tap gets the same PNR, not a second set of berths.
- **A cancellation is idempotent too:** the same key returns the first answer; a second cancel of an already cancelled passenger frees nothing.
- **Holds:** a new booking is `HELD` until payment is confirmed; an unpaid hold is cancelled at `payBy` like a normal cancellation, so its places are promoted to others.

## 6. Step 4: the data model
| Store | Key | Value | Size and notes |
|---|---|---|---|
| Train schedule | train, date | stations in order, classes, coaches, berths per coach | small; read-mostly; cached everywhere |
| Inventory (owner memory + snapshot) | train, date, class, quota | `long[] berth`, `long[] rac`, waitlist (passenger ids in booking order) | 400 berths × 8 B = 3.2 KB each; 10 GB in total |
| Inventory log | inventory, sequence number | each decision (booked, cancelled, promoted) | append-only, replicated; replayed after a crash |
| PNR store | PNR | passengers, journey, status history, payment state, request id | 42 GB of passengers on sale; sharded by PNR |
| Request ids | idempotency key | the PNR or the cancel result | kept a few days |
| Availability cache | train, date, class, from, to | a count or a status string, with the time it was computed | refreshed by the owner after changes |

- **The owner's memory is the truth while it runs;** the log makes it durable: every decision is appended (and replicated) before the answer goes out, and a restarted owner rebuilds its arrays by replaying the log from the last snapshot.
- **The PNR store is a projection** of the logs (statuses are written when the owner decides), sharded by PNR for the "check my PNR" traffic, which is huge on the day before travel.

## 7. Step 5: the high-level design
```text
 app / web
    |  (Tatkal: through the waiting room, Day 90)
    v
 [ API gateway ]  login, captcha, rate limits per user
    |                     \
    | search               \ book / cancel (Idempotency-Key)
    v                       v
 [ search service ]     [ booking service ]  stores request ids, creates the PNR, talks to payments
    |  reads                |  routes by (train, date, class) to the owner
    v                       v
 [ availability cache ] <-- [ inventory owners x 64 nodes ]  one single-threaded owner per inventory:
        ^   refreshed           berths as bitmasks, RAC slots, waitlist; log of decisions (replicated)
        |                       |
        +-----------------------+---> [ PNR store ]  ---> [ notifications: "your WL 23 is now CNF" ]
                                |
                         [ chart job ]  freezes the inventory before departure, prints the chart
```
1. **Search** reads only the availability cache. A stale "AVAILABLE 2" is fine: the owner decides for real.
2. **The booking service** checks the request id (a retry gets the stored answer), creates the PNR, and sends the request to the inventory's owner.
3. **The owner** decides in one step: berth, RAC, waitlist or REGRET; appends the decision to its log; answers.
4. **Payment:** the PNR is held; the payment service confirms with its own idempotent call; a timeout cancels the hold.
5. **Cancellations** go to the same owner, which frees bits, promotes, logs the moves, and the PNR store and notifications follow.
6. **The chart job** freezes the inventory (the owner refuses further changes) and produces the passenger list.

## 8. Deep dive: one berth, many passengers (the segment bitmask)
- **A berth is a `long`:** bit s is 1 when segment s is sold. A journey from f to t needs the mask with bits f to t − 1 set: `need = ((1L << t) - 1) & ~((1L << f) - 1)`.
- **"Does it fit?" is one AND:** `(berth[i] & need) == 0`. **Selling** is an OR: `berth[i] |= need`. **Cancelling** is an AND with the complement: `berth[i] &= ~need`, which clears only this passenger's bits.
- **Half-open journeys:** Chennai → Vijayawada (stations 0 → 3) uses segments 0, 1, 2; Vijayawada → Delhi (3 → 12) uses 3 to 11. They don't overlap, so they share a berth. There are two opposite mistakes:
  - Treating the arrival station as used (closed ranges): back-to-back journeys never share a berth, and the train sells less than it could.
  - Forgetting the journey's last segment when checking (`OVERLAP_SKIPS_LAST`) while selling still sets it: in the normal world, **546 of 550 operations** ended with some segment sold twice.
- **Cancel only your own bits:** `CANCEL_CLEARS_WHOLE_BERTH` set the whole berth to 0 on a cancel, freeing other passengers' segments: double booked after **506 operations**.
- **A second cancel must free nothing:** `CANCEL_NOT_IDEMPOTENT` cleared a cancelled passenger's bits again when a later cancel request (a new id) arrived for the same PNR; by then those bits often belonged to someone else: double booked after **434 operations**.
- **A retried booking must not make a second PNR:** `BOOK_RETRY_NEW_PNR` ignored the request id: **35** request ids in the normal world and **123** in the surge made two PNRs, each holding places.
- **Best fit:** choose, among fitting berths, the one with the most segments already sold. The idea is to keep empty berths empty for long journeys. I measured it against first fit (section 9): in the normal world best fit confirmed **4 more passengers** (337 vs 333) and sold 88.2% vs 87.6% of berth-segments; in the surge it was **no better** (394 vs 395 confirmed, both 86.6%). Best fit is cheap and sometimes helps a little; it is not magic.
- **Why one owner per inventory:** "find a fitting berth, then set its bits" must be one step. Two servers doing it at once for the same train could both pick berth 17. A single-threaded owner makes the race impossible, and section 4 showed it has plenty of capacity. (A database alternative: one row per berth with a version column and a conditional update; it works but costs a round trip per try and retries under contention.)

## 9. The simulation: a normal day and a Tatkal surge
> **In one line:** a tiny demo first, then two worlds with every check after every operation, best fit against first fit, an independent Python replay, and 10 planted bugs.
>
> **Picture:** a rehearsal of the booking window with a strict inspector who, after every customer, recounts every shelf, every queue and every receipt.

```java
import java.util.*;
import java.io.*;

// Seat inventory for one train on one date, the way a reservation system like IRCTC can keep it (my model, not IRCTC's code).
// A berth is a long: bit s is set when segment s (station s to station s+1) is sold. A journey from station f to station t needs bits f..t-1.
// Passengers get a confirmed berth (CNF), else a half side-berth (RAC), else a waitlist place (WL), else REGRET.
// A cancellation frees the bits and promotes: RAC passengers to berths first, then WL passengers to a berth or an RAC slot, each queue in booking order.
public class TrainSim {
    static final int SEG = 12, BERTHS = 120, RAC = 16, WL_MAX = 60;
    static String BUG = "";                          // the planted bug for this run, "" when correct
    static boolean bug(String b) { return BUG.equals(b); }
    enum St { CNF, RAC, WL, REGRET, CAN }

    static final class Pax {
        final int pnr, from, to, seq; St st; int slot = -1; St was, came;   // was: status before cancel; came: queue it was promoted from
        Pax(int pnr, int from, int to, int seq) { this.pnr = pnr; this.from = from; this.to = to; this.seq = seq; }
        long need() { return mask(from, to); }
    }
    static long mask(int f, int t) { return (t >= 64 ? -1L : (1L << t) - 1) & ~((1L << f) - 1); }   // bits f..t-1

    static final class Train {
        final boolean bestFit; final int berths, rac, wlMax, seg;
        final long[] berth, racSlot;
        final List<Pax> pax = new ArrayList<>();
        final Map<String, Integer> bookReq = new HashMap<>(); final Set<String> cancelReq = new HashSet<>();
        final Map<String, Integer> pnrsPerReq = new HashMap<>();          // for the duplicate-PNR check only
        final Map<Integer, List<Pax>> byPnr = new HashMap<>();
        final TreeMap<Integer, Pax> racQ = new TreeMap<>(), wlQ = new TreeMap<>();   // waiting passengers by booking order (seq)
        final List<Pax> moved = new ArrayList<>();                         // passengers promoted by the last operation
        int nextPnr = 1, nextSeq = 0, wl, promotions, regretWithRoom;
        Train(boolean bestFit, int berths, int rac, int wlMax, int seg) {
            this.bestFit = bestFit; this.berths = berths; this.rac = rac; this.wlMax = wlMax; this.seg = seg;
            berth = new long[berths]; racSlot = new long[rac + 1];
        }

        // best fit: among slots where the journey fits, the one with the most segments already sold (ties: lowest number); first fit: the first one
        int pick(long[] slots, int limit, Pax p) {
            long need = bug("OVERLAP_SKIPS_LAST") ? mask(p.from, p.to - 1) : p.need();
            int best = -1, bestUsed = -1;
            for (int i = 0; i < limit; i++) {
                if ((slots[i] & need) != 0) continue;
                if (!bestFit) return i;
                int used = Long.bitCount(slots[i]);
                if (used > bestUsed) { best = i; bestUsed = used; }
            }
            return best;
        }
        int racLimit() { return bug("RAC_OFF_BY_ONE") ? rac + 1 : rac; }
        void toCnf(Pax p, int b) { p.st = St.CNF; p.slot = b; berth[b] |= p.need(); }
        void toRac(Pax p, int r) { p.st = St.RAC; p.slot = r; racSlot[r] |= p.need(); racQ.put(p.seq, p); }

        void place(Pax p) {
            int b = pick(berth, berths, p);
            if (b >= 0) { toCnf(p, b); return; }
            int r = pick(racSlot, racLimit(), p);
            if (r >= 0) { toRac(p, r); return; }
            boolean room = bug("WL_LIMIT_OFF_BY_ONE") ? wl <= wlMax : wl < wlMax;
            if (room) { p.st = St.WL; wl++; wlQ.put(p.seq, p); return; }
            p.st = St.REGRET;
            if (wlCountFromRecords() < wlMax) regretWithRoom++;              // check: REGRET only when the waitlist is really full
        }
        int wlCountFromRecords() { int c = 0; for (Pax q : pax) if (q.st == St.WL) c++; return c; }

        int book(String req, int from, int to, int n) {
            if (!bug("BOOK_RETRY_NEW_PNR") && bookReq.containsKey(req)) return bookReq.get(req);   // a retry gets the same PNR
            int pnr = nextPnr++; List<Pax> list = new ArrayList<>();
            for (int i = 0; i < n; i++) { Pax p = new Pax(pnr, from, to, nextSeq++); pax.add(p); list.add(p); place(p); }
            byPnr.put(pnr, list); bookReq.put(req, pnr); pnrsPerReq.merge(req, 1, Integer::sum); moved.clear();
            return pnr;
        }

        void free(Pax p) {
            long m = p.need();
            if (p.st == St.CNF) berth[p.slot] = bug("CANCEL_CLEARS_WHOLE_BERTH") ? 0 : berth[p.slot] & ~m;
            else if (p.st == St.RAC) { racSlot[p.slot] &= ~m; racQ.remove(p.seq); }
            else if (p.st == St.WL) { wlQ.remove(p.seq); wl--; }
            p.was = p.st; p.st = St.CAN;
        }
        void cancel(String req, int pnr) {
            moved.clear();
            if (!cancelReq.add(req)) return;                                   // the same cancel request again: nothing changes
            List<Pax> list = byPnr.get(pnr); if (list == null) return;
            for (Pax p : list) {
                if (p.st == St.CAN) {                                          // cancelled before: nothing to free
                    if (bug("CANCEL_NOT_IDEMPOTENT") && p.was == St.CNF) berth[p.slot] &= ~p.need();
                    continue;
                }
                if (p.st != St.REGRET) free(p);
            }
            if (!bug("CANCEL_NO_PROMOTE")) promote();
        }

        void promote() {
            if (bug("RAC_PASSED_OVER")) { wlPass(); racPass(); } else { racPass(); wlPass(); }
        }
        void racPass() {
            for (Pax p : new ArrayList<>(racQ.values())) {
                int b = pick(berth, berths, p);
                if (b < 0) { if (bug("PROMOTE_HEAD_ONLY")) break; continue; }
                racSlot[p.slot] &= ~p.need(); racQ.remove(p.seq); p.came = St.RAC; toCnf(p, b); promotions++; moved.add(p);
            }
        }
        void wlPass() {
            List<Pax> order = new ArrayList<>(bug("WL_NEWEST_FIRST") ? wlQ.descendingMap().values() : wlQ.values());
            for (Pax p : order) {
                int b = pick(berth, berths, p), r = b >= 0 ? -1 : pick(racSlot, racLimit(), p);
                if (b < 0 && r < 0) { if (bug("PROMOTE_HEAD_ONLY")) break; continue; }
                wlQ.remove(p.seq); wl--; p.came = St.WL;
                if (b >= 0) toCnf(p, b); else toRac(p, r);
                promotions++; moved.add(p);
            }
        }

        // ---- checks, recomputed from the passenger records after every operation ----
        int[] check() {
            int doubled = 0, leak = 0, racOver = 0, notMax = 0, jumped = 0;
            long[] cnf = new long[berths], rs = new long[rac + 1];
            for (Pax p : pax) {
                if (p.st == St.CNF) { if ((cnf[p.slot] & p.need()) != 0) doubled++; cnf[p.slot] |= p.need(); }
                if (p.st == St.RAC) { if (p.slot >= rac) racOver++; if ((rs[p.slot] & p.need()) != 0) doubled++; rs[p.slot] |= p.need(); }
            }
            for (int i = 0; i < berths; i++) if (cnf[i] != berth[i]) leak++;
            for (int i = 0; i <= rac; i++) if (rs[i] != racSlot[i]) leak++;
            for (Pax p : pax) {
                if (p.st == St.RAC && fitsAny(cnf, berths, p.need())) notMax++;
                if (p.st == St.WL && (fitsAny(cnf, berths, p.need()) || fitsAny(rs, rac, p.need()))) notMax++;
            }
            Set<Pax> movedNow = Collections.newSetFromMap(new IdentityHashMap<>()); movedNow.addAll(moved);
            for (Pax p : moved) {                                            // could someone ahead in the queue have used the place p took?
                long[] slots = p.st == St.CNF ? cnf : rs; long without = slots[p.slot] & ~p.need();
                for (Pax q : pax) {
                    St before = movedNow.contains(q) ? q.came : q.st;          // q's status before this operation
                    boolean ahead = p.came == St.RAC ? before == St.RAC && q.st == St.RAC && q.seq < p.seq                 // RAC -> berth: earlier RAC first
                                  : p.st == St.CNF ? (before == St.RAC || before == St.WL && q.seq < p.seq) && q.st != St.CNF // WL -> berth: RAC first, then earlier WL
                                  : before == St.WL && q.st == St.WL && q.seq < p.seq;                                       // WL -> RAC: earlier WL first
                    if (q != p && ahead && (without & q.need()) == 0) { jumped++; break; }
                }
            }
            int wlOver = Math.max(0, wlCountFromRecords() - wlMax);
            return new int[] { doubled, leak, racOver, wlOver, notMax, jumped };
        }
        static boolean fitsAny(long[] s, int limit, long need) { for (int i = 0; i < limit; i++) if ((s[i] & need) == 0) return true; return false; }
        int dupPnr() { int c = 0; for (int v : pnrsPerReq.values()) if (v > 1) c++; return c; }
        int count(St s) { int c = 0; for (Pax p : pax) if (p.st == s) c++; return c; }
        int soldSegments() { int c = 0; for (long b : berth) c += Long.bitCount(b); return c; }
    }

    // ---- workload: bookings (some retried with the same request id) and cancellations (some retried, some of PNRs already cancelled) ----
    record Op(char kind, String req, int a, int b, int n, String target) {}
    static List<Op> workload(long seed, int bookings, double cancelP, double retryP) {
        Random r = new Random(seed); List<Op> ops = new ArrayList<>(); int made = 0, cancels = 0; Op lastBook = null, lastCancel = null;
        while (made < bookings) {
            double x = r.nextDouble();
            if (x < retryP && lastBook != null) ops.add(lastBook);                                   // no answer reached the app: same request again
            else if (x < retryP * 1.5 && lastCancel != null) ops.add(lastCancel);
            else if (x < retryP * 1.5 + cancelP && made > 0) { lastCancel = new Op('C', "c" + cancels++, 0, 0, 0, "b" + r.nextInt(made)); ops.add(lastCancel); }
            else {
                int a = r.nextInt(SEG + 1), b = r.nextInt(SEG); if (b >= a) b++;                     // two different stations
                int n = r.nextDouble() < 0.55 ? 1 : 1 + r.nextInt(4);
                lastBook = new Op('B', "b" + made++, Math.min(a, b), Math.max(a, b), n, null); ops.add(lastBook);
            }
        }
        return ops;
    }
    static final String[] CHECKS = { "double booked", "mask leak", "RAC over", "WL over", "not maximal", "queue jumped" };
    record Result(Train t, int[] failingOps, int ops, int bookOps, int cancelOps) {
        boolean pass() { for (int f : failingOps) if (f > 0) return false; return t.regretWithRoom == 0 && t.dupPnr() == 0; }
    }
    static Result run(List<Op> ops, boolean bestFit) {
        Train t = new Train(bestFit, BERTHS, RAC, WL_MAX, SEG); int[] fail = new int[CHECKS.length]; int bo = 0, co = 0;
        for (Op o : ops) {
            if (o.kind() == 'B') { t.book(o.req(), o.a(), o.b(), o.n()); bo++; }
            else { Integer pnr = t.bookReq.get(o.target()); co++; if (pnr != null) t.cancel(o.req(), pnr); }
            int[] c = t.check(); for (int i = 0; i < c.length; i++) if (c[i] > 0) fail[i]++;
        }
        return new Result(t, fail, ops.size(), bo, co);
    }
    static String line(String name, Result r) {
        Train t = r.t();
        StringBuilder sb = new StringBuilder(String.format("%s: %,d ops (%,d booking requests, %,d cancel requests); passengers %,d: CNF %,d, RAC %d, WL %d, REGRET %,d, CAN %,d; promotions %,d; sold %,d of %,d berth-segments (%.1f%%)%n   checks (operations failing):",
            name, r.ops(), r.bookOps(), r.cancelOps(), t.pax.size(), t.count(St.CNF), t.count(St.RAC), t.count(St.WL), t.count(St.REGRET), t.count(St.CAN), t.promotions, t.soldSegments(), BERTHS * SEG, 100.0 * t.soldSegments() / (BERTHS * SEG)));
        for (int i = 0; i < CHECKS.length; i++) sb.append(String.format(" %s %d,", CHECKS[i], r.failingOps()[i]));
        sb.append(String.format(" regret with room %d, duplicate PNRs %d -> %s", t.regretWithRoom, t.dupPnr(), r.pass() ? "pass" : "FAIL"));
        return sb.toString();
    }
    static String show(long m, int seg) { StringBuilder sb = new StringBuilder(); for (int s = 0; s < seg; s++) sb.append((m >> s & 1) != 0 ? '#' : '.'); return sb.toString(); }

    static void demo() {
        Train t = new Train(true, 3, 2, 2, 6);
        String[] script = { "B b1 0 3 1", "B b2 3 6 1", "B b3 1 5 2", "B b4 2 4 1", "B b5 0 2 1", "B b6 4 6 1", "B b7 1 3 1", "B b8 0 6 1", "B b9 2 5 1",
                            "B b10 0 1 1", "B b11 3 4 1", "B b3 1 5 2", "C c1 b3", "C c2 b3", "C c1 b3" };
        System.out.println("demo: 3 berths, 2 RAC slots, waitlist of 2, stations 0..6 (segments 0..5); '#' = segment sold");
        for (String s : script) {
            String[] f = s.split(" "); String what;
            if (f[0].equals("B")) {
                boolean retry = t.bookReq.containsKey(f[1]); int before = t.pax.size(); int pnr = t.book(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]));
                StringBuilder w = new StringBuilder(String.format("book %s %s->%s x%s: PNR %d", f[1], f[2], f[3], f[4], pnr));
                if (retry) w.append(" (retry: same PNR, nothing new)");
                for (int i = before; i < t.pax.size(); i++) { Pax p = t.pax.get(i); w.append(" ").append(p.st).append(p.st == St.CNF || p.st == St.RAC ? "@" + p.slot : ""); }
                what = w.toString();
            } else {
                int pnr = t.bookReq.get(f[2]); boolean seen = t.cancelReq.contains(f[1]); t.cancel(f[1], pnr);
                StringBuilder w = new StringBuilder(String.format("cancel %s (PNR %d)", f[1], pnr));
                if (seen) w.append(": same cancel request again, nothing changes");
                else if (t.moved.isEmpty()) w.append(": already cancelled, nothing to free");
                for (Pax p : t.moved) w.append(String.format("; promoted pax %d (%d->%d) %s -> %s@%d", p.seq + 1, p.from, p.to, p.came, p.st, p.slot));
                what = w.toString();
            }
            StringBuilder st = new StringBuilder();
            for (int i = 0; i < 3; i++) st.append(" B").append(i).append(' ').append(show(t.berth[i], 6));
            for (int i = 0; i < 2; i++) st.append(" R").append(i).append(' ').append(show(t.racSlot[i], 6));
            st.append(" WL ").append(t.wlQ.size());
            System.out.printf("%-110s|%s%n", what, st);
            int[] c = t.check(); for (int x : c) if (x != 0) throw new AssertionError(s + Arrays.toString(c));
        }
    }

    public static void main(String[] args) throws IOException {
        demo();
        String[] names = { "normal", "Tatkal surge" };
        List<List<Op>> worlds = List.of(workload(11001, 420, 0.15, 0.06), workload(11002, 700, 0.25, 0.12));
        System.out.printf("%nTrain: %d berths, %d RAC slots (%d side berths x 2), waitlist cap %d, %d segments (13 stations)%n", BERTHS, RAC, RAC / 2, WL_MAX, SEG);
        PrintWriter dump = args.length > 0 ? new PrintWriter(new FileWriter(args[0])) : null;
        for (int w = 0; w < 2; w++) for (boolean best : new boolean[] { true, false }) {
            Result r = run(worlds.get(w), best);
            System.out.println(line(names[w] + (best ? ", best fit" : ", first fit"), r));
            if (dump != null) {
                dump.println("W " + w + " " + (best ? "best" : "first"));
                for (Op o : worlds.get(w)) dump.println(o.kind() == 'B' ? "B " + o.req() + " " + o.a() + " " + o.b() + " " + o.n() : "C " + o.req() + " " + o.target());
                dump.println("END");
                for (Pax p : r.t().pax) dump.println("P " + p.seq + " " + p.pnr + " " + p.from + " " + p.to + " " + p.st + " " + (p.st == St.CNF || p.st == St.RAC ? p.slot : -1));
                dump.println("S " + r.t().promotions + " " + Arrays.toString(r.failingOps()).replace(" ", "") + " " + r.t().regretWithRoom + " " + r.t().dupPnr());
            }
        }
        if (dump != null) dump.close();
        String[] bugs = { "OVERLAP_SKIPS_LAST", "CANCEL_CLEARS_WHOLE_BERTH", "CANCEL_NOT_IDEMPOTENT", "CANCEL_NO_PROMOTE", "PROMOTE_HEAD_ONLY",
                          "WL_NEWEST_FIRST", "RAC_PASSED_OVER", "RAC_OFF_BY_ONE", "WL_LIMIT_OFF_BY_ONE", "BOOK_RETRY_NEW_PNR" };
        System.out.println("\nplanted bugs (best fit, both worlds):");
        int caught = 0;
        for (String b : bugs) {
            BUG = b; int failing = 0; StringBuilder why = new StringBuilder();
            for (int w = 0; w < 2; w++) {
                Result r = run(worlds.get(w), true); if (!r.pass()) failing++;
                StringBuilder s = new StringBuilder();
                for (int i = 0; i < CHECKS.length; i++) if (r.failingOps()[i] > 0) s.append(String.format("%s %d ops, ", CHECKS[i], r.failingOps()[i]));
                if (r.t().regretWithRoom > 0) s.append("regret with room ").append(r.t().regretWithRoom).append(", ");
                if (r.t().dupPnr() > 0) s.append("duplicate PNRs ").append(r.t().dupPnr()).append(", ");
                why.append(names[w]).append(": ").append(s.length() == 0 ? "nothing" : s.substring(0, s.length() - 2)).append("; ");
            }
            if (failing > 0) caught++;
            System.out.printf("  %-26s worlds failing %d of 2 (%s)%n", b, failing, why.substring(0, why.length() - 2));
        }
        BUG = "";
        System.out.printf("%d/%d planted bugs caught%n", caught, bugs.length);
    }
}
```

Real output (JDK 21):

```text
demo: 3 berths, 2 RAC slots, waitlist of 2, stations 0..6 (segments 0..5); '#' = segment sold
book b1 0->3 x1: PNR 1 CNF@0                                                                                  | B0 ###... B1 ...... B2 ...... R0 ...... R1 ...... WL 0
book b2 3->6 x1: PNR 2 CNF@0                                                                                  | B0 ###### B1 ...... B2 ...... R0 ...... R1 ...... WL 0
book b3 1->5 x2: PNR 3 CNF@1 CNF@2                                                                            | B0 ###### B1 .####. B2 .####. R0 ...... R1 ...... WL 0
book b4 2->4 x1: PNR 4 RAC@0                                                                                  | B0 ###### B1 .####. B2 .####. R0 ..##.. R1 ...... WL 0
book b5 0->2 x1: PNR 5 RAC@0                                                                                  | B0 ###### B1 .####. B2 .####. R0 ####.. R1 ...... WL 0
book b6 4->6 x1: PNR 6 RAC@0                                                                                  | B0 ###### B1 .####. B2 .####. R0 ###### R1 ...... WL 0
book b7 1->3 x1: PNR 7 RAC@1                                                                                  | B0 ###### B1 .####. B2 .####. R0 ###### R1 .##... WL 0
book b8 0->6 x1: PNR 8 WL                                                                                     | B0 ###### B1 .####. B2 .####. R0 ###### R1 .##... WL 1
book b9 2->5 x1: PNR 9 WL                                                                                     | B0 ###### B1 .####. B2 .####. R0 ###### R1 .##... WL 2
book b10 0->1 x1: PNR 10 CNF@1                                                                                | B0 ###### B1 #####. B2 .####. R0 ###### R1 .##... WL 2
book b11 3->4 x1: PNR 11 RAC@1                                                                                | B0 ###### B1 #####. B2 .####. R0 ###### R1 .###.. WL 2
book b3 1->5 x2: PNR 3 (retry: same PNR, nothing new)                                                         | B0 ###### B1 #####. B2 .####. R0 ###### R1 .###.. WL 2
cancel c1 (PNR 3); promoted pax 5 (2->4) RAC -> CNF@1; promoted pax 6 (0->2) RAC -> CNF@2; promoted pax 7 (4->6) RAC -> CNF@1; promoted pax 12 (3->4) RAC -> CNF@2; promoted pax 9 (0->6) WL -> RAC@0| B0 ###### B1 #.#### B2 ##.#.. R0 ###### R1 .##... WL 1
cancel c2 (PNR 3): already cancelled, nothing to free                                                         | B0 ###### B1 #.#### B2 ##.#.. R0 ###### R1 .##... WL 1
cancel c1 (PNR 3): same cancel request again, nothing changes                                                 | B0 ###### B1 #.#### B2 ##.#.. R0 ###### R1 .##... WL 1

Train: 120 berths, 16 RAC slots (8 side berths x 2), waitlist cap 60, 12 segments (13 stations)
normal, best fit: 550 ops (456 booking requests, 94 cancel requests); passengers 713: CNF 337, RAC 25, WL 60, REGRET 202, CAN 89; promotions 44; sold 1,270 of 1,440 berth-segments (88.2%)
   checks (operations failing): double booked 0, mask leak 0, RAC over 0, WL over 0, not maximal 0, queue jumped 0, regret with room 0, duplicate PNRs 0 -> pass
normal, first fit: 550 ops (456 booking requests, 94 cancel requests); passengers 713: CNF 333, RAC 29, WL 60, REGRET 202, CAN 89; promotions 54; sold 1,262 of 1,440 berth-segments (87.6%)
   checks (operations failing): double booked 0, mask leak 0, RAC over 0, WL over 0, not maximal 0, queue jumped 0, regret with room 0, duplicate PNRs 0 -> pass
Tatkal surge, best fit: 1,239 ops (845 booking requests, 394 cancel requests); passengers 1,203: CNF 394, RAC 25, WL 59, REGRET 424, CAN 301; promotions 135; sold 1,247 of 1,440 berth-segments (86.6%)
   checks (operations failing): double booked 0, mask leak 0, RAC over 0, WL over 0, not maximal 0, queue jumped 0, regret with room 0, duplicate PNRs 0 -> pass
Tatkal surge, first fit: 1,239 ops (845 booking requests, 394 cancel requests); passengers 1,203: CNF 395, RAC 24, WL 60, REGRET 424, CAN 300; promotions 126; sold 1,247 of 1,440 berth-segments (86.6%)
   checks (operations failing): double booked 0, mask leak 0, RAC over 0, WL over 0, not maximal 0, queue jumped 0, regret with room 0, duplicate PNRs 0 -> pass

planted bugs (best fit, both worlds):
  OVERLAP_SKIPS_LAST         worlds failing 2 of 2 (normal: double booked 546 ops, mask leak 528 ops; Tatkal surge: double booked 1227 ops, mask leak 1206 ops, queue jumped 2 ops)
  CANCEL_CLEARS_WHOLE_BERTH  worlds failing 2 of 2 (normal: double booked 506 ops, mask leak 508 ops; Tatkal surge: double booked 1228 ops, mask leak 1213 ops)
  CANCEL_NOT_IDEMPOTENT      worlds failing 2 of 2 (normal: double booked 434 ops, mask leak 468 ops; Tatkal surge: double booked 1218 ops, mask leak 1219 ops)
  CANCEL_NO_PROMOTE          worlds failing 2 of 2 (normal: not maximal 163 ops; Tatkal surge: not maximal 585 ops)
  PROMOTE_HEAD_ONLY          worlds failing 2 of 2 (normal: not maximal 200 ops, queue jumped 4 ops; Tatkal surge: not maximal 660 ops, queue jumped 5 ops)
  WL_NEWEST_FIRST            worlds failing 2 of 2 (normal: queue jumped 10 ops; Tatkal surge: queue jumped 41 ops)
  RAC_PASSED_OVER            worlds failing 2 of 2 (normal: not maximal 3 ops, queue jumped 9 ops; Tatkal surge: not maximal 11 ops, queue jumped 39 ops)
  RAC_OFF_BY_ONE             worlds failing 2 of 2 (normal: RAC over 278 ops; Tatkal surge: RAC over 807 ops)
  WL_LIMIT_OFF_BY_ONE        worlds failing 2 of 2 (normal: WL over 194 ops; Tatkal surge: WL over 549 ops)
  BOOK_RETRY_NEW_PNR         worlds failing 2 of 2 (normal: duplicate PNRs 35; Tatkal surge: duplicate PNRs 123)
10/10 planted bugs caught
```

**Reading the demo (3 berths, 2 RAC slots, a waitlist of 2, 6 segments):**
- `b1` (0 → 3) and `b2` (3 → 6) **share berth 0**: `###...` then `######`. Best fit put `b2` on berth 0 because it already had 3 segments sold.
- `b3` (1 → 5, 2 passengers) takes berths 1 and 2. Now no berth is free on segments 2–3, so `b4` (2 → 4) gets **RAC slot 0**, and `b5` (0 → 2) and `b6` (4 → 6) **share RAC slot 0** with it (`######`). `b7` (1 → 3) gets RAC slot 1.
- `b8` and `b9` are **waitlisted** (WL 1, WL 2). `b10` (0 → 1) is **confirmed** on berth 1 even though people are waiting, because segment 0 of berth 1 is free and nobody waiting can use just that segment; waiting is per journey, not a single line. `b11` (3 → 4) fits RAC slot 1 next to `b7`.
- `b3` again (a retry with the same request id): **same PNR 3, nothing new**.
- **The cancellation of PNR 3** frees segments 1–4 on berths 1 and 2, then promotes in booking order:
  1. RAC passengers first: passenger 5 (2 → 4) to berth 1, passenger 6 (0 → 2) to berth 2, passenger 7 (4 → 6) to berth 1, passenger 12 (3 → 4) to berth 2.
  2. Passenger 8 (1 → 3, also RAC and earlier than 12) **stays RAC**: berth 1 is sold on segment 2 and berth 2 on segment 1, so their journey doesn't fit. Skipping them is not queue jumping: passenger 12 took a place passenger 8 couldn't use.
  3. Then the waitlist: passenger 9 (0 → 6) moves to the now-empty RAC slot 0; passenger 10 (2 → 5) fits nowhere and stays WL 1.
- A second cancel of PNR 3 with a new request id frees nothing; the first cancel request sent again changes nothing.

**Reading the worlds:**
- **All checks pass after every operation** in both worlds and with both policies: 0 double-booked segments, 0 leaks, RAC and waitlist within their limits, 0 passengers left waiting who would fit somewhere, 0 queue jumps, 0 REGRETs while the waitlist had room, 0 request ids with two PNRs.
- **RAC 25 with 16 slots** is not a bug: one RAC slot, like a berth, can hold several passengers on different segments.
- **The surge** confirms 394 passengers on 120 berths: on average a berth carried more than 3 passengers over the route, because journeys are shorter than the whole route.
- **Every planted bug was caught in both worlds** (the last block). The weakest catch is `RAC_PASSED_OVER`: the waitlist pass ran before the RAC pass, so a waitlisted passenger took a berth an RAC passenger could have had. It shows up only when a freed berth fits both, 9 operations in the normal world, and only the queue-jump check sees most of them.

**Python's independent replay:**

```python
# Independent check of TrainSim: replays every world's operations from the dump with a different data layout (a grid of
# sets per berth instead of bitmasks, plain lists for the queues sorted on demand), then compares every passenger's final
# status and place, and the promotion count, with what the Java program dumped. It also re-checks the final state alone.
import sys
SEG, BERTHS, RAC, WL_MAX = 12, 120, 16, 60
def replay(ops, best):
    berth = [set() for _ in range(BERTHS)]; rac = [set() for _ in range(RAC)]    # sold segment numbers per place
    pax = []; book = {}; seen_cancel = set(); by_pnr = {}; promos = 0; nxt = 1
    def fit(places, segs):
        ok = [i for i, p in enumerate(places) if not (p & segs)]
        if not ok: return -1
        return max(ok, key=lambda i: (len(places[i]), -i)) if best else ok[0]
    def place(p):
        segs = set(range(p['f'], p['t'])); b = fit(berth, segs)
        if b >= 0: p['st'], p['slot'] = 'CNF', b; berth[b] |= segs; return
        r = fit(rac, segs)
        if r >= 0: p['st'], p['slot'] = 'RAC', r; rac[r] |= segs; return
        if sum(q['st'] == 'WL' for q in pax) < WL_MAX: p['st'], p['slot'] = 'WL', -1
        else: p['st'], p['slot'] = 'REGRET', -1
    for op in ops:
        if op[0] == 'B':
            _, req, f, t, n = op
            if req in book: continue
            pnr = nxt; nxt += 1; by_pnr[pnr] = []
            for _ in range(int(n)):
                p = {'seq': len(pax), 'pnr': pnr, 'f': int(f), 't': int(t), 'st': None, 'slot': -1}; pax.append(p); by_pnr[pnr].append(p); place(p)
            book[req] = pnr
        else:
            _, req, target = op
            if target not in book or req in seen_cancel: continue
            seen_cancel.add(req)
            for p in by_pnr[book[target]]:
                segs = set(range(p['f'], p['t']))
                if p['st'] == 'CNF': berth[p['slot']] -= segs
                elif p['st'] == 'RAC': rac[p['slot']] -= segs
                if p['st'] in ('CNF', 'RAC', 'WL'): p['st'], p['slot'] = 'CAN', -1
            for p in sorted((q for q in pax if q['st'] == 'RAC'), key=lambda q: q['seq']):
                segs = set(range(p['f'], p['t'])); b = fit(berth, segs)
                if b >= 0: rac[p['slot']] -= segs; p['st'], p['slot'] = 'CNF', b; berth[b] |= segs; promos += 1
            for p in sorted((q for q in pax if q['st'] == 'WL'), key=lambda q: q['seq']):
                segs = set(range(p['f'], p['t'])); b = fit(berth, segs)
                if b >= 0: p['st'], p['slot'] = 'CNF', b; berth[b] |= segs; promos += 1; continue
                r = fit(rac, segs)
                if r >= 0: p['st'], p['slot'] = 'RAC', r; rac[r] |= segs; promos += 1
    return pax, promos

def final_checks(rows):                     # rows from the Java dump: (seq, pnr, f, t, st, slot)
    used = {}; bad = 0
    for _, _, f, t, st, slot in rows:
        if st in ('CNF', 'RAC'):
            for s in range(f, t):
                k = (st, slot, s); bad += k in used; used[k] = 1
    racover = sum(1 for r in rows if r[4] == 'RAC' and r[5] >= RAC); wl = sum(1 for r in rows if r[4] == 'WL')
    def fits(kind, n, f, t): return any(all((kind, i, s) not in used for s in range(f, t)) for i in range(n))
    notmax = sum(1 for r in rows if r[4] == 'RAC' and fits('CNF', BERTHS, r[2], r[3]) or r[4] == 'WL' and (fits('CNF', BERTHS, r[2], r[3]) or fits('RAC', RAC, r[2], r[3])))
    return bad, racover, max(0, wl - WL_MAX), notmax

lines = open(sys.argv[1]).read().split('\n'); i = 0; allok = True
while i < len(lines) and lines[i].startswith('W '):
    name = lines[i]; best = name.endswith('best'); i += 1; ops = []
    while lines[i] != 'END': ops.append(lines[i].split()); i += 1
    i += 1; rows = []
    while lines[i].startswith('P '):
        _, seq, pnr, f, t, st, slot = lines[i].split(); rows.append((int(seq), int(pnr), int(f), int(t), st, int(slot))); i += 1
    s = lines[i].split(); i += 1
    pax, promos = replay(ops, best)
    mine = [(p['seq'], p['pnr'], p['f'], p['t'], p['st'], p['slot']) for p in pax]
    same = mine == rows; diff = sum(a != b for a, b in zip(mine, rows)) + abs(len(mine) - len(rows))
    fc = final_checks(rows); ok = same and promos == int(s[1]) and fc == (0, 0, 0, 0)
    allok &= ok
    st = {k: sum(r[4] == k for r in rows) for k in ('CNF', 'RAC', 'WL', 'REGRET', 'CAN')}
    print(f"{name}: {len(ops)} ops, {len(rows)} passengers, Python replay equal {same} ({diff} differ), promotions {promos} vs java {s[1]}, "
          f"final state: double-used {fc[0]}, RAC over {fc[1]}, WL over {fc[2]}, not maximal {fc[3]}; {st}")
print('all equal:', allok)
```

```text
W 0 best: 550 ops, 713 passengers, Python replay equal True (0 differ), promotions 44 vs java 44, final state: double-used 0, RAC over 0, WL over 0, not maximal 0; {'CNF': 337, 'RAC': 25, 'WL': 60, 'REGRET': 202, 'CAN': 89}
W 0 first: 550 ops, 713 passengers, Python replay equal True (0 differ), promotions 54 vs java 54, final state: double-used 0, RAC over 0, WL over 0, not maximal 0; {'CNF': 333, 'RAC': 29, 'WL': 60, 'REGRET': 202, 'CAN': 89}
W 1 best: 1239 ops, 1203 passengers, Python replay equal True (0 differ), promotions 135 vs java 135, final state: double-used 0, RAC over 0, WL over 0, not maximal 0; {'CNF': 394, 'RAC': 25, 'WL': 59, 'REGRET': 424, 'CAN': 301}
W 1 first: 1239 ops, 1203 passengers, Python replay equal True (0 differ), promotions 126 vs java 126, final state: double-used 0, RAC over 0, WL over 0, not maximal 0; {'CNF': 395, 'RAC': 24, 'WL': 60, 'REGRET': 424, 'CAN': 300}
all equal: True
```

- **All four runs are equal passenger by passenger** (status and berth or slot), with the same promotion counts, and the final states pass Python's own checks.
- It shares the rules but not the code: sets of segment numbers instead of bitmasks, and queues sorted from the passenger list each time instead of `TreeMap`s.

## 10. Deep dive: RAC, the waitlist and fair promotions
- **The order of the queues:** RAC passengers are already travelling, so a freed berth goes to them first; then waitlisted passengers, who may get a berth directly if one fits, else an RAC place.
- **Within a queue, booking order, but skip what doesn't fit:** a freed berth on segments 4–7 can't help a passenger travelling on segments 0–9. Stopping at the first passenger who doesn't fit (`PROMOTE_HEAD_ONLY`) left places empty while people who fit waited: "not maximal" after **200 operations**. Promoting the newest first (`WL_NEWEST_FIRST`) gave places to later bookings: **10** queue jumps in the normal world, **41** in the surge.
- **Promote on every cancellation, including expired holds:** `CANCEL_NO_PROMOTE` freed the bits but moved nobody: "not maximal" after **163 operations**.
- **Limits are exact:** the RAC has a fixed number of half-berths and the waitlist a fixed length (it's a promise you might still travel). Off by one in either (`RAC_OFF_BY_ONE`, `WL_LIMIT_OFF_BY_ONE`) was caught at once (278 and 194 operations).
- **How the checker knows a promotion was fair:** for a passenger p promoted into place x in this operation, it rubs p out of x and asks whether anyone **ahead of p** (an earlier RAC passenger; for a berth taken from the waitlist, any RAC passenger or an earlier waitlisted one) would fit x. If yes, the queue was jumped. "Ahead" uses each passenger's status **before** the operation; using the status after it caused my first false alarms.
- **WL numbers for the user:** "WL 23" is the passenger's position among those still waiting in booking order; after promotions and cancellations it moves up. A Fenwick tree gives that position in O(log n) (practice C6).
- **Real-world details (from memory):** the waitlist has several kinds (general, pooled quota, remote location), each promoted from its own pool of berths; RAC exists in sleeper and some AC classes; after chart preparation, remaining WL tickets bought online are cancelled and refunded automatically.

## 11. Deep dive: the costs, timed
```java
import java.util.*;

// Times the owner's core step on one big inventory: find a best-fit berth for a journey among 1,584 berths (22 coaches x 72),
// with one long per berth versus a boolean grid; and an availability answer from per-segment counters.
public class TrainBench {
    static final int B = 1584, SEG = 40;
    public static void main(String[] args) {
        Random r = new Random(7); long[] mask = new long[B]; boolean[][] grid = new boolean[B][SEG];
        for (int i = 0; i < B; i++) for (int s = 0; s < SEG; s++) if (r.nextDouble() < 0.6) { mask[i] |= 1L << s; grid[i][s] = true; }
        int[] free = new int[SEG]; for (int s = 0; s < SEG; s++) for (int i = 0; i < B; i++) if (!grid[i][s]) free[s]++;
        int Q = 20_000; int[] qf = new int[Q], qt = new int[Q];
        for (int q = 0; q < Q; q++) { qf[q] = r.nextInt(SEG - 1); qt[q] = qf[q] + 1 + r.nextInt(Math.min(3, SEG - qf[q] - 1)); }
        long sumA = 0, sumB = 0, sumC = 0; double ta = 0, tb = 0, tc = 0;
        for (int rep = 0; rep < 8; rep++) {
            long t0 = System.nanoTime();
            for (int q = 0; q < Q; q++) {
                long need = ((1L << qt[q]) - 1) & ~((1L << qf[q]) - 1); int best = -1, bu = -1;
                for (int i = 0; i < B; i++) if ((mask[i] & need) == 0) { int u = Long.bitCount(mask[i]); if (u > bu) { bu = u; best = i; } }
                sumA += best;
            }
            long t1 = System.nanoTime();
            for (int q = 0; q < Q; q++) {
                int best = -1, bu = -1;
                for (int i = 0; i < B; i++) {
                    boolean ok = true; for (int s = qf[q]; s < qt[q] && ok; s++) if (grid[i][s]) ok = false;
                    if (!ok) continue;
                    int u = 0; for (int s = 0; s < SEG; s++) if (grid[i][s]) u++;
                    if (u > bu) { bu = u; best = i; }
                }
                sumB += best;
            }
            long t2 = System.nanoTime();
            for (int q = 0; q < Q; q++) { int m = Integer.MAX_VALUE; for (int s = qf[q]; s < qt[q]; s++) m = Math.min(m, free[s]); sumC += m; }
            long t3 = System.nanoTime();
            if (rep >= 3) { ta += (t1 - t0) / (double) Q; tb += (t2 - t1) / (double) Q; tc += (t3 - t2) / (double) Q; }
        }
        System.out.printf("same berths chosen: %b%n", sumA == sumB);
        System.out.printf("best fit with long masks: %.1f us per booking%n", ta / 5 / 1000);
        System.out.printf("best fit with a boolean grid: %.1f us per booking%n", tb / 5 / 1000);
        System.out.printf("availability from segment counters: %.1f ns per query (min over the journey's segments)%n", tc / 5);
        System.out.println("note: segment counters give how many berths are free on each segment; a journey's availability as shown here is an upper bound");
        if (sumC == 42) System.out.println();
    }
}
```

Real output (JDK 21):

```text
same berths chosen: true
best fit with long masks: 2.8 us per booking
best fit with a boolean grid: 23.4 us per booking
availability from segment counters: 9.3 ns per query (min over the journey's segments)
note: segment counters give how many berths are free on each segment; a journey's availability as shown here is an upper bound
```

- **Bitmasks win by about 8 times:** finding a best-fit berth among 1,584 (a whole 22-coach train in one inventory) took **2.7–2.8 µs** with one `long` per berth and **22.7–23.4 µs** with a boolean grid, choosing the same berths. Each booking is a few microseconds, so one thread could make well over 100,000 decisions a second; the 5,000 a second used in the estimates is very conservative.
- **Availability in nanoseconds:** keeping a count of free berths per segment and taking the minimum over the journey's segments takes **8.1–9.3 ns**. It is an **upper bound**: 3 free berths on each segment doesn't mean one berth is free on all of them (practice C3 computes both). That is why search shows a cached number and the owner decides for real.
- **What's slow in a real system** is not this arithmetic but the round trips: the replicated log append (milliseconds), the payment (seconds), and the user (minutes).

## 12. Deep dive: the Tatkal rush, holds and fairness
- **Everyone arrives at 10:00:00.** Put a **waiting room** in front (Day 90) that admits users at a rate the payment and login systems can take; search and booking behind it stay healthy.
- **Pre-fill forms, check everything before the clock:** let users save passenger lists ("master list") and sign in early, so the 10:00 request is one small call.
- **Holds:** the owner places the passengers at once (CNF/RAC/WL decided), and the PNR stays `HELD` until payment. If payment fails or times out, the hold is cancelled like any cancellation and promotes others. Keep the hold short (a few minutes) in Tatkal so dead holds don't block real buyers.
- **Bots and agents:** captchas, one booking per user per train in the first minutes, and rate limits per user and per IP; real rules also bar agents in the first minutes of Tatkal (from memory).
- **Idempotency at every step:** the app's request id at booking, the payment's id at confirmation, the cancel request id. A double tap at 10:00:01 must not take two sets of berths.
- **Charts freeze the inventory:** after chart preparation the owner refuses changes, and late cancellations go through a separate refund flow.

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| App retries a booking | Two PNRs, two sets of berths | Idempotency key: the stored first answer |
| User cancels twice | Bits freed twice; someone else's segments lost | Cancel request id + "already cancelled frees nothing" |
| Two servers book the same berth | Double booking | One single-threaded owner per inventory, or conditional updates |
| Owner node dies | Bookings for its trains pause | Replicated decision log; a standby replays and takes over in seconds |
| Payment succeeds but the answer is lost | Paid but `HELD` | Payment confirmation is idempotent and retried by the payment service; reconcile nightly (Day 100) |
| Hold expires during payment | Places given away, then payment arrives | Refuse late confirmations and refund automatically, or extend holds while payment is in progress |
| Stale availability shows seats | User sees "AVAILABLE 2", gets WL | Expected; the owner decides; refresh the cache after changes |
| Tatkal flood | Login and payment overload | Waiting room, pre-scaling, rate limits |
| Cancellation storm before charting | Many promotions at once | Promotions are in-memory and cheap; notifications are queued |

## 14. Java built-ins used today, explained
| Built-in | What it does inside | Cost |
|---|---|---|
| `long` bit operations (`&`, `\|`, `~`, `<<`) | One CPU instruction each on 64 bits | O(1) |
| `Long.bitCount(x)` | Counts 1 bits; a single `popcnt` instruction on most CPUs (an intrinsic) | O(1) |
| `TreeMap<Integer, Pax>` | Red-black tree; `values()` in key order; `descendingMap()` a reversed view | O(log n) per update |
| `HashMap.merge(k, 1, Integer::sum)` | Finds the bucket once and adds or inserts | O(1) average |
| `Collections.newSetFromMap(new IdentityHashMap<>())` | A set that compares objects by `==`, not `equals` | O(1) average |
| `record Op(...)` | A final class with fields, constructor, `equals`, `hashCode`, `toString` | like a normal class |
| `java.util.Random(seed)` | A 48-bit linear congruential generator: the same seed gives the same sequence | O(1) per number |
| `String.format("%,d")` | Parses the format, then prints with grouping commas (Backend Day 113) | O(length) |

## 15. Common mistakes
- Modelling a train seat as one item: you can't sell Chennai → Vijayawada and Vijayawada → Delhi on the same berth.
- Closed intervals: treating the arrival station as used, so back-to-back journeys never share a berth.
- Clearing a whole berth (or a whole RAC slot) on cancel instead of only the passenger's segments.
- Non-idempotent bookings and cancellations.
- Promoting only the head of the queue (blocking) or the newest first.
- Forgetting to promote after an expired hold.
- Showing availability from per-segment counters as if it were exact.
- Deciding bookings in two places at once (two servers, or a cache and a database).
- Sizing the inventory service for the Tatkal crowd while the front door, login and payments are what fall over.

## 16. Every-corner checklist
- [ ] Journeys as half-open station ranges [f, t); masks with bits f..t − 1.
- [ ] One owner per (train, date, class, quota) decides; decisions logged before answering.
- [ ] Booking: best fit berth → RAC slot → waitlist (if below the cap) → REGRET.
- [ ] Booking request id: a retry gets the same PNR.
- [ ] Cancel request id; an already cancelled passenger frees nothing.
- [ ] Cancel clears only the passenger's own bits.
- [ ] Promote after every cancel and every expired hold: RAC first, then waitlist, each in booking order, skipping who doesn't fit.
- [ ] RAC slots and waitlist cap exact.
- [ ] Availability cached for search, labelled approximate; owner decides.
- [ ] Holds with short timeouts; payment confirmation idempotent.
- [ ] Chart preparation freezes the inventory.
- [ ] Tatkal: waiting room, pre-scaling, rate limits, captchas.

## 17. Interview questions with answers
1. **How do you store seat availability for a train with many stops?** Per berth, a bitmask of sold segments (one `long` covers 64 segments). A journey fits if `(berth & need) == 0`; booking ORs it in, cancelling ANDs out only that passenger's bits.
2. **How do you prevent double booking?** All decisions for one inventory go to one single-threaded owner, so "find and set" is atomic; plus idempotency keys for retries. Alternatively, conditional updates on berth rows with a version.
3. **How does the waitlist work?** When a cancellation frees segments, walk RAC passengers in booking order and give each a berth that fits; then waitlisted passengers to a berth or an RAC slot. Skip passengers whose journey doesn't fit.
4. **Is "first come, first served" strict?** Among passengers who fit, yes. A later passenger can get a place that an earlier one couldn't use; that's not unfair.
5. **How do you show availability fast?** A cache per (train, date, class, from, to), refreshed by the owner; per-segment free counts give a quick upper bound.
6. **Where is the bottleneck during Tatkal?** The front door, login, captcha and payments; the inventory decision is microseconds. Use a waiting room and pre-scaling.
7. **What happens if the owner crashes?** A standby replays the replicated decision log from the last snapshot and takes over; clients retry with the same keys and get the stored answers.
8. **How do holds work?** Places are assigned at booking; the PNR is held until payment; on timeout it's cancelled and others are promoted.
9. **Best fit or first fit?** Best fit (most segments already sold) tends to keep empty berths for long journeys; in my simulation it confirmed 4 more passengers in one world and none in the other. Measure it.
10. **How do you shard?** By (train, date, class): each inventory is independent, so owners spread across nodes with consistent hashing (Day 49 LLD).

## 18. Scenario-based questions
1. **"A user double-taps Book at 10:00:01."** Both requests carry the same idempotency key; the second gets the first answer (same PNR). If the app made two keys (a bug), two PNRs exist: the user cancels one, and its places promote others.
2. **"Cancel 2 of 4 passengers on a PNR."** Free those two passengers' bits only and promote; the PNR keeps the other two.
3. **"A berth is needed for a family of 4 together."** Prefer berths in the same coach: search fitting berths coach by coach and take a coach with 4; otherwise split (and say so). Real systems also honour berth preferences (lower berth for seniors) when they can.
4. **"Indian Railways adds a coach two days before departure."** Add 72 berths to the inventory and run the promotion pass: many RAC and WL passengers move up at once.
5. **"Show 'chance of confirmation' for WL 40."** A model from history (cancellation rates by train, class and days before departure); a prediction, not a promise.
6. **"The availability shows 2, but the user gets WL 1."** The cache was stale or the counts are an upper bound; the owner's answer is the truth. Refresh the cache after each change.

## 19. Practice tasks and quick revision
**Practice:** [day-110-practice-problems.md](day-110-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems: the best-fit berth, the fewest berths for a set of journeys, exact availability versus segment counters, promotion after a cancellation, idempotent bookings and cancels, and waitlist numbers with a Fenwick tree.

**Tasks:**
1. Add holds with a payment timeout to `TrainSim`, and check that an expired hold promotes others.
2. Add a "same coach" preference for multi-passenger PNRs and measure how often families are split.
3. Add quotas as separate inventories with a pool that releases unsold Tatkal berths to the general waitlist on the last day.
4. Add a standby owner that replays the decision log and must end in exactly the same state.
5. Try a third seat-choice policy (the fitting berth with the smallest gap around the journey) and compare it with best fit.

**Quick revision:**
- A berth is a `long`; journey [f, t) needs bits f..t − 1; fit = AND is 0; sell = OR; cancel = AND NOT.
- One owner per inventory; decisions logged; request ids for book and cancel.
- Berth → RAC → WL (capped) → REGRET.
- Promote on every cancel: RAC first, then WL, booking order, skip who doesn't fit.
- Search reads a cache; the owner decides; Tatkal load is at the front door.
