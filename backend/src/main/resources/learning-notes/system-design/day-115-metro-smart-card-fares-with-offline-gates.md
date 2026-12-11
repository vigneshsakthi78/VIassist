# System Design Day 115: Metro Smart-Card Fares with Tap-In, Tap-Out and Offline Gates, like Chennai Metro, Delhi Metro or London's Oyster (a fare is known only after the **tap-out**, so a **tap-in holds the maximum fare**; journeys are built from taps sorted by **tap time**, not arrival time; **incomplete**, **orphan**, **same-station** and **too-long** journeys have their own rules; a **daily cap**; gates keep working **offline** and upload taps **hours late**, sometimes **twice**; the fare service **re-rates the card's whole day** on every arrival and posts only the **difference**, which may be a refund; gates refuse cards on a **deny list** they fetch every 5 minutes)

**Goal:**
- Design the system end to end: a gate reads the card and decides **on its own**, in a fraction of a second, from its own copy of the deny list; taps go to the gate's queue and are uploaded when the network allows; the **fare service** deduplicates taps by id, rebuilds the card's day, prices it, and posts the change to the card's account; every 5 minutes gates fetch the new deny list (cards whose balance is below zero).
- Understand the core rules: taps of one card and one day, sorted by `(tap time, id)`, are paired into journeys; distance bands Rs 10 / 20 / 30 / 40 / 50; same station within 1,200 s Rs 10, later Rs 50; longer than 7,200 s Rs 100; a tap-in with no tap-out, or a tap-out with no tap-in, Rs 50; the day total is at most **Rs 150**; what is posted is always `new total − total already posted`.
- Know the trade-offs: deciding at the gate (fast, works offline, can be stale) against asking the server (exact, slow, fails with the network); **re-rating the whole day** against patching the last journey; full deny lists against deltas; `HashSet` against a sorted array against a bitmap on a small gate computer.
- Know the numbers: about **400 taps a second** in the busiest hour for 6 million journeys a day, but only **0.11 a second per gate**; **1.2 GB** of taps a day; a deny list of **2.4 MB**; full lists to every gate every 5 minutes are **28 MB/s**, deltas **0.47 MB/s**.
- Ready for: "Design the fare system for a metro", "How does Oyster charge you if you forget to tap out?", "What if the gate was offline?", "How do you apply a daily cap when taps come out of order?", "How does a gate know a card is blocked without asking the server?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real metro system was involved:
  - The fare table, the 1,200 s and 7,200 s limits, the Rs 150 cap and the 5-minute deny-list fetch are **my own example rules**. Real systems have similar rules, but the numbers and details differ (what I say about Chennai Metro, Delhi Metro, Oyster or any card scheme is from memory, not checked on the box).
  - The sizes and rates in the estimates are my assumptions (6 million journeys a day, 3,500 gates, 30 million cards, 1% denied); I didn't check any of them.
  - The cards, trips, offline windows and duplicates in the simulation come from seeds.
- `MetroEst` and `MetroSim` print the same output every run: the same md5 on 6 runs (`24a09a9c` and `8533fe10`), and the pasted outputs are a 7th run.
- `MetroBench` times three deny-list lookups. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`MetroSim`), with its checks:** 400 cards, 20 stations with 2 gates each, **2 days, second by second** (plus 7 hours for the last uploads). About 4.5 trips per card over the 2 days; 2% of trips last exactly 7,200 or 7,201 s, 2% longer, 2% exactly 1,200 or 1,201 s (the same-station limit), 4% have no tap-out and 2% no tap-in; 1 trip in 20 ends where it started; one card in 25 rides 5 to 8 times a day (to hit the cap). Gates go **offline** 0 to 2 times a day for up to 4 hours and upload on reconnect; 3 gates are offline from 21:00 to 06:00; one upload in 25 is **sent twice**. Cards are topped up at random times; 1 card in 20 starts with Rs 60 less (a few of them below zero).
  - **The checks:**
    - After **every arrival**, the card-day's posted total is compared with a **truth** that keeps **no state**: it takes every tap of that card and day received so far, sorts them, builds journeys in a separate pass, prices them and caps the sum.
    - At the end, every card-day's total and every card's **balance** are compared with the truth over all taps.
    - At **every tap-in**, the gate's decision is compared with the deny status the gate **should** have seen: the balance computed by the truth from only what the server had received by the time of the gate's last list fetch.
  - Two worlds: **normal days** and a **network outage on day 2** (half the gates offline for 3 hours from 08:00).
  - **An independent check:** `xcheck.py` reads the dumped taps, top-ups and gate decisions of both worlds and recomputes, in Python, every card's final balance and every gate decision (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - The first run passed every check and caught all 10 bugs, but `DAY_BY_ARRIVAL` (filing a tap under the day it **arrived** instead of the day it was **made**) was wrong only 1 / 1 / 3 times, and 0 times in the outage world, because almost no taps late in the evening reached the server after midnight. Real gates do upload last night's taps the next morning (from memory, a common cause of "wrong day" charges), so I put 3 gates offline from 21:00 to 06:00. Now it is wrong 10 / 3 / 4 times in the normal world; in the outage world it is still 0 (none of that world's taps on those gates after 21:00 changed a day total). The correct runs passed before and after.
  - `DENY_NO_DELAY` (the gate using the server's deny status **now** instead of the list it fetched) is caught only 4 and 4 times: it differs only when a card's status changed in the last few minutes before a tap-in. I left it like that; it's a real, rare bug.
  - The summary line first said "re-ratings that refunded money: 1,135". Most of those are just a tap-out replacing the Rs 50 held at the tap-in, not real refunds; I renamed the line.
  - I removed two unused lines of code (a dead counter).
  - `MetroBench`'s first self-check said `false` because it compared the total over 21 timed loops with the expected count for 7; the lookups were right. I changed it to check every loop's count.
  - `xcheck.py` agreed on its first run. To make sure it can disagree at all, I ran it with a 1,199 s same-station grace: it then disagreed on 1 and 2 balances and 1 gate decision; with "too long" at ≥ 7,200 s: 12 and 6 balances, 6 and 2 gate decisions.

**What you'll be able to do after this:**
- Design any "price it when it ends" system (metro and bus fares, parking, toll roads, bike rentals) where events arrive late, out of order and twice.
- Explain why a gate decides offline, why it holds the maximum fare, and why the server re-rates the whole day.
- Test such a system against a stateless truth after every single event.

---

## 1. The problem
Kavya taps her metro card at Guindy at 08:00 and at Central at 08:25. The fare depends on **both** ends, so at 08:00 nobody knows it yet. The gate must open in about a third of a second (from memory, a common target), even if the station's network is down, and it can't ask the server "is this card OK?" every time. And the Central gate may have been offline all morning: its taps reach the server at 11:00, after her evening tap-in at Central has already arrived.

**In one line:** charge each card exactly what its day of taps costs, even when the taps arrive late, out of order or twice, and let gates decide alone using a list that is a few minutes old.

**Picture:** a school bus conductor with a notebook. When you get on, he writes your name and charges the full route (Rs 50). When you get off, he works out the real fare and gives back the change. If his notebook gets home late, the school office still works out everyone's day from all the pages, in time order, and corrects each child's account. A list of "kids who owe money" is pinned in the bus every morning; it can be a little out of date.

## 2. Key definitions
- **Tap:** one card read at a gate: card number, station, gate, IN or OUT, the time on the gate, and a unique **tap id**.
- **Tap-in / tap-out:** entering / leaving the paid area.
- **Journey:** a tap-in followed by the next tap-out of the same card.
- **Distance band:** the fare depends on how many stations apart the two ends are: 1–2 Rs 10, 3–5 Rs 20, 6–9 Rs 30, 10–14 Rs 40, 15 or more Rs 50.
- **Maximum fare:** Rs 50, the most a normal journey can cost. Charged for every journey whose fare can't be known.
- **Incomplete journey:** a tap-in with no tap-out after it (forgot, or the gate was open). Rs 50.
- **Orphan tap-out:** a tap-out with no tap-in before it. Rs 50.
- **Same-station exit:** in and out at one station. Within 1,200 s Rs 10 (changed your mind); later Rs 50.
- **Maximum journey time:** 7,200 s. A longer "journey" counts as an incomplete journey **plus** an orphan tap-out: Rs 100.
- **Hold:** at tap-in, the day total already includes Rs 50 for the open journey; the tap-out replaces it with the real fare.
- **Daily cap:** the day total is never more than Rs 150.
- **Rating / re-rating:** working out the fares of a day; doing it again when a new tap arrives.
- **Delta:** the difference posted to the account: new day total − what was already posted. Negative means money back.
- **Offline gate:** a gate without network. It still decides and stores taps, and uploads them later.
- **Late tap:** a tap the server receives long after it was made (here: more than 10 minutes).
- **Duplicate upload:** the same tap (same id) sent twice, for example after a reconnect.
- **Deny list (hotlist):** card numbers the gates must refuse; here, cards whose balance is below zero.
- **Fetch interval:** gates download the deny list every 300 s. An offline gate keeps the list it had.
- **Account-based ticketing:** the card is only an id; the balance and the fares live on the server (from memory, Oyster and contactless bank cards work this way; older systems keep the balance on the card itself).

## 3. Step 1: requirements
**Functional:**
- A gate opens or refuses at tap-in, and records every tap-in and tap-out, online or offline.
- The fare service turns taps into journeys and fares, applies the cap, and keeps each card's balance.
- Top-ups add money at any time.
- Cards below zero go on the deny list; topping up removes them.
- A rider can see the day's journeys and fares.

**Non-functional:**
- **The gate never waits for the server:** the decision is local, fast, and works offline.
- **Exact in the end:** once every gate has uploaded, every day total equals the fare rules applied to all its taps, whatever order they came in.
- **Exactly once:** a duplicate upload changes nothing.
- **Correct day:** a tap belongs to the day it was **made**, not the day it **arrived**.
- **Bounded staleness:** a gate's deny list is at most one fetch interval old while online.

**Out of scope today:** buying a card and KYC, QR tickets, monthly passes, bank-card (EMV) payments and their authorisation, the payment system for top-ups (Day 17), the wallet ledger (Day 88), and fare evasion analytics.

## 4. Step 2: estimates
```java
// Estimates for HLD Day 115 (a city metro's fare system). Every input is an assumption stated here, not a measured or published number.
public class MetroEst {
    public static void main(String[] args) {
        double journeys = 6e6, tapsPerJourney = 2, peakShare = 0.12, gates = 3_500, stations = 250, tapBytes = 100;
        double taps = journeys * tapsPerJourney, peakPerSec = taps * peakShare / 3600;
        System.out.printf("taps a day: %,.0f; busiest hour (%.0f%% of the day): %,.0f taps/s in all, %.2f per gate per second, %,.0f per station per minute%n",
            taps, peakShare * 100, peakPerSec, peakPerSec / gates, peakPerSec * 60 / stations);
        System.out.printf("tap storage: %,.1f GB a day, %,.0f GB a year (%.0f bytes per tap)%n", taps * tapBytes / 1e9, taps * tapBytes * 365 / 1e9, tapBytes);
        double cards = 30e6, deniedShare = 0.01, fetchSec = 300, changesPer5Min = 5_000;
        double listBytes = cards * deniedShare * 8, bitsetBytes = cards / 8;
        System.out.printf("deny list: %,.0f cards x 8 bytes = %.1f MB sorted, or a bit per card = %.2f MB; full list to every gate every %.0f s = %,.1f MB/s, deltas (%,.0f changes x 8 bytes) = %.2f MB/s%n",
            cards * deniedShare, listBytes / 1e6, bitsetBytes / 1e6, fetchSec, listBytes * gates / fetchSec / 1e6, changesPer5Min, changesPer5Min * 8 * gates / fetchSec / 1e6);
        double offlineGates = 0.05, offlineHours = 3;
        System.out.printf("an outage of %.0f%% of gates for %.0f h at the peak leaves about %,.0f taps waiting on gates if the peak rate held that long (%,.0f per gate)%n",
            offlineGates * 100, offlineHours, peakPerSec * 3600 * offlineHours * offlineGates, peakPerSec / gates * 3600 * offlineHours);
        double journeysPerCardDay = 2.2, rerateNs = 2_000;
        System.out.printf("re-rating a whole card-day on every tap: %,.0f taps/s x about %.0f taps in the day x %.0f us = %.4f CPU cores at the peak (the 2 us is an assumption)%n",
            peakPerSec, journeysPerCardDay * 2, rerateNs / 1e3, peakPerSec * rerateNs / 1e9);
    }
}
```

Real output (JDK 21):

```text
taps a day: 12,000,000; busiest hour (12% of the day): 400 taps/s in all, 0.11 per gate per second, 96 per station per minute
tap storage: 1.2 GB a day, 438 GB a year (100 bytes per tap)
deny list: 300,000 cards x 8 bytes = 2.4 MB sorted, or a bit per card = 3.75 MB; full list to every gate every 300 s = 28.0 MB/s, deltas (5,000 changes x 8 bytes) = 0.47 MB/s
an outage of 5% of gates for 3 h at the peak leaves about 216,000 taps waiting on gates if the peak rate held that long (1,234 per gate)
re-rating a whole card-day on every tap: 400 taps/s x about 4 taps in the day x 2 us = 0.0008 CPU cores at the peak (the 2 us is an assumption)
```

- **The total is modest, each gate is tiny:** 400 taps a second in all is easy for a server. A gate sees one tap every 9 seconds on average; the hard part is not load, it's being **right without the network**.
- **Storage is cheap:** 1.2 GB a day; keep taps for years for disputes and audits.
- **The deny list decides the design:** sending the whole 2.4 MB list to 3,500 gates every 5 minutes is 28 MB/s; sending only the changes is 0.47 MB/s. Send deltas with a version number, and a full list when a gate is too far behind.
- **An outage piles up taps on the gates:** if 5% of gates were offline for 3 hours at the peak rate, about 216,000 taps would wait. Gates need disk space for days of taps, and the server must accept a burst on reconnect.
- **Re-rating a whole day is free:** a card has about 4 taps a day, so re-rating the whole day on every tap costs almost nothing (0.0008 cores here, with an assumed 2 µs per re-rate). That's why re-rating everything is better than clever patching.

## 5. Step 3: the API
Gates and the server talk over a private network; riders use an app.

| Call | Who | What |
|---|---|---|
| `POST /taps` (a batch) | gate | `[{tapId, card, station, gate, dir, tapTime}]`; replies with the ids stored. Safe to send again |
| `GET /denylist?since=v` | gate | changes since version `v`: `{version, add:[...], remove:[...]}`, or `full:true` with the whole list |
| `POST /topups` | payment system | `{topupId, card, amount}`; idempotent by `topupId` |
| `GET /cards/{card}/days/{date}` | app | journeys, fares, cap, and posted total |
| `GET /cards/{card}` | app | balance, and whether it's on the deny list |

- **The tap id** is made on the gate: `gateId + a counter the gate never reuses`, so it's unique without asking anyone.
- **The tap time** is the gate's clock. Gates sync their clocks (from memory, NTP or GPS); a gate with a bad clock is a failure (section 13).

## 6. Step 4: the data model
- **taps** (append-only): `tap_id` (primary key), `card`, `station`, `gate`, `dir`, `tap_time`, `received_at`. Partitioned by `card`; the key that matters is `(card, service_day(tap_time))`.
- **card_days:** `(card, day)` → `posted_total`, `version`. Updated in the same transaction as the account entry.
- **account_entries** (a ledger): `entry_id`, `card`, `amount`, `reason` (`TOPUP`, `FARE_DELTA card-day v3`), `time`. The balance is the sum, also stored on **cards**: `card` → `balance`, `denied`.
- **denylist_changes:** `version`, `card`, `add`/`remove`, `time`. Gates ask for changes after their version.
- **Why the ledger:** every rupee is explained: "Rs −20 on 8 Dec 11:00, day re-rated after a late tap-out from Central gate 2". That answers complaints.

## 7. Step 5: the high-level design
```text
 card --tap--> [gate: deny list copy + tap queue on disk] --batch upload (when online)--> [tap intake]
                     ^                                                                         | dedupe by tap id, store
                     | every 300 s: deny-list changes since version v                           v
               [deny-list service] <--- cards whose balance crossed zero --- [fare service: per card, one at a time]
                                                                                 | load the card-day's taps, sort by (time, id)
                                                                                 | build journeys, price, cap -> new total
                                                                                 | post new total - posted total to the ledger
 [top-ups] -----------------------------------------------------------------------> [card accounts + ledger]
```
- **One card at a time:** the fare service is partitioned by card (for example, a Kafka-style topic keyed by card, from memory). Two taps of one card are never rated at the same moment, so "read posted, write posted + delta" is safe.
- **The gate is a small computer with its own disk:** it decides from its list and keeps a queue of taps until the server confirms them.

## 8. Deep dive: the rules
Sort the card-day's taps by `(tap time, tap id)`, then walk them:

| Seen | Rule | Fare |
|---|---|---|
| IN, then OUT at another station, within 7,200 s | distance band | 10 to 50 |
| IN, then OUT at the same station, ≤ 1,200 s | changed your mind | 10 |
| IN, then OUT at the same station, > 1,200 s | same-station exit | 50 |
| IN, then OUT after more than 7,200 s | incomplete + orphan | 100 |
| IN, then IN | the first IN is incomplete | 50 |
| OUT with no open IN | orphan tap-out | 50 |
| IN still open at the end | held (or incomplete, at the end of the day) | 50 |

Then `day total = min(sum, 150)`, and `delta = day total − posted`.

**Dry run** (Kavya, Rs 200 balance):
1. 08:00:05 the server gets "IN Guindy (3) 08:00". Day: [IN 3]. Total 50, posted 0 → delta +50. Balance 150.
2. 11:00 the late "OUT Central (9) 08:25" arrives. Day: [IN 3 08:00, OUT 9 08:25] → 6 stations → Rs 30. Delta 30 − 50 = −20. Balance 170.
3. 11:15 the same OUT arrives again: id already seen, ignored. Balance 170.

**Boundaries,** all in the demo below: exactly 1,200 s is Rs 10 and 1,260 s is Rs 50; exactly 7,200 s is still a journey, 7,201 s is Rs 100.

**Edge cases:**
- A journey across midnight: the tap-in is on day 1 and the tap-out on day 2, so they are in different card-days: an incomplete journey and an orphan. Real systems use a **service day** that ends at, say, 04:30 (from memory) so that late trains belong to the day before. Here, days end at midnight and no trip crosses it.
- Two taps in the same second: the tap id breaks the tie, so every server sorts them the same way.
- The cap with a late tap: the cap is applied to the **whole** day after every re-rate, so a late tap can't push the total over Rs 150, and a refund can come off a capped day.

## 9. The simulation: two worlds and ten planted bugs
`MetroSim` runs both worlds, checks after every arrival, at every tap-in and at the end, and then reruns both worlds with each planted bug. `java MetroSim /tmp/s115dump.txt` also writes the inputs and decisions for `xcheck.py`.

```java
import java.io.*; import java.util.*;
// HLD Day 115: a metro fare system with tap-in/tap-out. Gates may be offline and upload taps hours late, sometimes twice; the fare service
// re-rates a card's whole day whenever a tap for it arrives and posts only the difference; gates refuse cards on a deny list they fetch every 300 s.
public class MetroSim {
    static int BUG = 0;
    static final String[] BUGS = {"", "NO_DEDUPE", "ARRIVAL_ORDER", "NEVER_REFUND", "NO_CAP", "MAX_TIME_OFF_BY_ONE", "SAME_STATION_FREE",
        "ORPHAN_FREE", "DENY_NO_DELAY", "DENY_NOT_REMOVED", "DAY_BY_ARRIVAL"};
    static final int DAY = 86_400, MAX_JOURNEY = 7_200, SAME_STATION_GRACE = 1_200, MAX_FARE = 50, MIN_FARE = 10, DAILY_CAP = 150, FETCH = 300;
    record Tap(long id, int card, int station, int gate, boolean in, int t, int arrive) {}
    static int band(int a, int b) { int d = Math.abs(a - b); return d <= 2 ? 10 : d <= 5 ? 20 : d <= 9 ? 30 : d <= 14 ? 40 : 50; }
    // ---------- the fare service ----------
    static final class Service {
        final Set<Long> seen = new HashSet<>(); final Map<Long, List<Tap>> days = new HashMap<>(); final Map<Long, Integer> posted = new HashMap<>();
        final long[] balance; final List<TreeMap<Integer, Boolean>> deny = new ArrayList<>(); int dups, refunds, refundRupees, capped;
        Service(long[] start) { balance = start.clone(); for (int c = 0; c < start.length; c++) { TreeMap<Integer, Boolean> m = new TreeMap<>(); m.put(Integer.MIN_VALUE, start[c] < 0); deny.add(m); } }
        static long key(int card, int day) { return (long) card * 1000 + day; }
        int[] rate(List<Tap> l) {                                     // {capped total, uncapped sum}
            int sum = 0; Tap open = null;
            for (Tap x : l) {
                if (x.in()) { if (open != null) sum += MAX_FARE; open = x; continue; }          // an earlier tap-in never closed: incomplete
                if (open == null) { sum += BUG == 7 ? 0 : MAX_FARE; continue; }                  // a tap-out with no tap-in: orphan
                int dt = x.t() - open.t();
                if (BUG == 5 ? dt >= MAX_JOURNEY : dt > MAX_JOURNEY) sum += 2 * MAX_FARE;          // too long: incomplete + orphan
                else if (x.station() == open.station()) sum += BUG == 6 ? 0 : dt <= SAME_STATION_GRACE ? MIN_FARE : MAX_FARE;
                else sum += band(open.station(), x.station());
                open = null;
            }
            if (open != null) sum += MAX_FARE;                          // still inside (or never tapped out): the maximum fare is held
            return new int[]{BUG == 4 ? sum : Math.min(sum, DAILY_CAP), sum};
        }
        void receive(Tap x, int now) {
            if (!seen.add(x.id()) && BUG != 1) { dups++; return; }
            long k = key(x.card(), (BUG == 10 ? x.arrive() : x.t()) / DAY);
            List<Tap> l = days.computeIfAbsent(k, z -> new ArrayList<>()); l.add(x);
            if (BUG != 2) l.sort(Comparator.comparingInt(Tap::t).thenComparingLong(Tap::id));   // by tap time, not by arrival
            int[] r = rate(l); int old = posted.getOrDefault(k, 0), delta = r[0] - old;
            if (BUG == 3 && delta < 0) delta = 0;
            if (delta < 0) { refunds++; refundRupees -= delta; }
            posted.put(k, old + delta); balance[x.card()] -= delta; setDeny(x.card(), now);
        }
        void topUp(int card, int amount, int now) { balance[card] += amount; setDeny(card, now); }
        void setDeny(int card, int now) {
            boolean d = balance[card] < 0, cur = deny.get(card).lastEntry().getValue();
            if (BUG == 9 && cur) d = true;
            if (d != cur) deny.get(card).put(now, d);
        }
        boolean deniedAt(int card, int time) { return deny.get(card).floorEntry(time).getValue(); }
    }
    // ---------- the truth: no state, everything recomputed from the taps received so far ----------
    static int truthDay(List<Tap> taps) {                              // taps of one card and day, any order, duplicates possible
        TreeMap<String, Tap> byTime = new TreeMap<>(); for (Tap x : taps) byTime.put(String.format("%09d %012d", x.t(), x.id()), x);
        List<Tap> s = new ArrayList<>(byTime.values()); List<Integer> fares = new ArrayList<>();
        int i = 0;
        while (i < s.size()) {                                        // build journeys first, then price them
            Tap a = s.get(i);
            if (!a.in()) { fares.add(MAX_FARE); i++; continue; }
            Tap b = i + 1 < s.size() ? s.get(i + 1) : null;
            if (b == null || b.in()) { fares.add(MAX_FARE); i++; continue; }
            int dt = b.t() - a.t();
            fares.add(dt > MAX_JOURNEY ? 2 * MAX_FARE : a.station() == b.station() ? (dt <= SAME_STATION_GRACE ? MIN_FARE : MAX_FARE) : band(a.station(), b.station()));
            i += 2;
        }
        return Math.min(fares.stream().mapToInt(Integer::intValue).sum(), DAILY_CAP);
    }
    // ---------- the world ----------
    static final int CARDS = 400, STATIONS = 20, GATES = 2 * STATIONS;
    record Trip(int card, int start, int from, int to, int dur, int kind) {}   // kind 0 normal, 1 no tap-out, 2 no tap-in
    static PrintWriter dump;
    static int[] world(String name, long seed, boolean outage, boolean print) {
        Random R = new Random(seed); long[] start = new long[CARDS]; for (int c = 0; c < CARDS; c++) start[c] = 50 + R.nextInt(26) * 10 - (R.nextInt(20) == 0 ? 60 : 0);
        List<int[]>[] off = new List[GATES]; for (int g = 0; g < GATES; g++) { off[g] = new ArrayList<>();
            for (int d = 0; d < 2; d++) for (int k = R.nextInt(3); k > 0; k--) { int s = d * DAY + 18_000 + R.nextInt(60_000); off[g].add(new int[]{s, s + 600 + R.nextInt(14_400)}); } }
        for (int g = 1; g < GATES; g += 13) off[g].add(new int[]{75_600, DAY + 21_600});   // 3 gates offline from 21:00 to 06:00 next day (added after the first run)
        if (outage) for (int g = 0; g < GATES; g += 2) off[g].add(new int[]{DAY + 28_800, DAY + 28_800 + 3 * 3600});   // half the gates lose the network for 3 h on day 2
        List<Trip> trips = new ArrayList<>();
        for (int c = 0; c < CARDS; c++) for (int d = 0; d < 2; d++) {
            int n = c % 25 == 0 ? 5 + R.nextInt(4) : R.nextInt(5);
            for (int k = 0; k < n; k++) {
                int from = R.nextInt(STATIONS), to = R.nextInt(20) == 0 ? from : R.nextInt(STATIONS), q = R.nextInt(100);
                int dur = q < 2 ? MAX_JOURNEY + R.nextInt(2) : q < 4 ? MAX_JOURNEY + 60 + R.nextInt(1800) : q < 6 ? SAME_STATION_GRACE + R.nextInt(2) : 300 + R.nextInt(3300);
                trips.add(new Trip(c, d * DAY + 18_000 + R.nextInt(57_600), from, to, dur, q >= 96 ? 1 : q >= 94 ? 2 : 0));
            }
        }
        List<int[]> topups = new ArrayList<>(); for (int c = 0; c < CARDS; c++) for (int k = R.nextInt(3); k > 0; k--) topups.add(new int[]{R.nextInt(2 * DAY), c, 100 + R.nextInt(5) * 100});
        // the event queue: per second, server work (arrivals, top-ups) first, then taps at gates
        TreeMap<Integer, List<Object>> server = new TreeMap<>(), gates = new TreeMap<>();
        for (Trip tr : trips) gates.computeIfAbsent(tr.start(), z -> new ArrayList<>()).add(tr);
        for (int[] tu : topups) server.computeIfAbsent(tu[0], z -> new ArrayList<>()).add(tu);
        Service S = new Service(start); long nextId = 1; List<Tap> all = new ArrayList<>(); List<int[]> topLog = new ArrayList<>();
        Map<Integer, List<Tap>> arrivedByCard = new HashMap<>();       // for the truth: what the server had received, per card, with arrival times
        int wrongTotal = 0, wrongGate = 0, taps = 0, late = 0, refused = 0, decisions = 0;
        List<String> gateLog = new ArrayList<>();
        int end = 2 * DAY + 7 * 3600;
        for (int now = 0; now <= end; now++) {
            List<Object> sv = server.remove(now);
            if (sv != null) for (Object o : sv) {
                if (o instanceof int[] tu) { S.topUp(tu[1], tu[2], now); topLog.add(tu); continue; }
                Tap x = (Tap) o; S.receive(x, now); arrivedByCard.computeIfAbsent(x.card(), z -> new ArrayList<>()).add(x);
                long k = Service.key(x.card(), x.t() / DAY); List<Tap> got = new ArrayList<>();
                for (Tap y : arrivedByCard.get(x.card())) if (y.t() / DAY == x.t() / DAY) got.add(y);
                if (BUG != 10 && S.posted.getOrDefault(k, 0) != truthDay(got)) wrongTotal++;
                if (BUG == 10) { int sum = 0; for (int d = 0; d < 3; d++) sum += S.posted.getOrDefault(Service.key(x.card(), d), 0);   // compare the card's whole posted total
                    int want = 0; for (int d = 0; d < 3; d++) { List<Tap> dd = new ArrayList<>(); for (Tap y : arrivedByCard.get(x.card())) if (y.t() / DAY == d) dd.add(y); want += truthDay(dd); }
                    if (sum != want) wrongTotal++; }
            }
            List<Object> gl = gates.remove(now);
            if (gl != null) for (Object o : gl) {
                Object[] step = o instanceof Trip tr ? new Object[]{tr, true} : (Object[]) o;
                Trip tr = (Trip) step[0]; boolean in = (Boolean) step[1];
                int station = in ? tr.from() : tr.to(), gate = 2 * station + R.nextInt(2);
                if (in) {
                    int L = (now / FETCH) * FETCH; for (int[] w : off[gate]) if (now >= w[0] && now < w[1]) L = (w[0] / FETCH) * FETCH;   // offline: the list from before
                    boolean denied = S.deniedAt(tr.card(), BUG == 8 ? now : L);
                    long bal = start[tr.card()]; for (int[] tu : topLog) if (tu[1] == tr.card() && tu[0] <= L) bal += tu[2];
                    Map<Integer, List<Tap>> byDay = new HashMap<>(); for (Tap y : arrivedByCard.getOrDefault(tr.card(), List.of())) if (y.arrive() <= L) byDay.computeIfAbsent(y.t() / DAY, z -> new ArrayList<>()).add(y);
                    for (List<Tap> dd : byDay.values()) bal -= truthDay(dd);
                    decisions++; if (denied != (bal < 0)) wrongGate++;
                    if (dump != null) gateLog.add(tr.card() + " " + now + " " + L + " " + (denied ? 0 : 1));
                    if (denied) { refused++; continue; }
                    if (tr.kind() != 2) emit(tr.card(), station, gate, true, now, off, R, server, all, nextId++);
                    if (tr.kind() != 1) gates.computeIfAbsent(now + tr.dur(), z -> new ArrayList<>()).add(new Object[]{tr, false});
                } else emit(tr.card(), station, gate, false, now, off, R, server, all, nextId++);
            }
        }
        // final: every gate has uploaded everything; posted totals and balances must equal the truth over all taps
        int wrongFinal = 0; Map<Long, List<Tap>> byKey = new HashMap<>();
        for (Tap x : all) byKey.computeIfAbsent(Service.key(x.card(), x.t() / DAY), z -> new ArrayList<>()).add(x);
        long[] want = start.clone(); for (int[] tu : topLog) want[tu[1]] += tu[2];
        for (Map.Entry<Long, List<Tap>> e : byKey.entrySet()) { int t = truthDay(e.getValue()); want[(int) (e.getKey() / 1000)] -= t; if (BUG != 10 && S.posted.getOrDefault(e.getKey(), 0) != t) wrongFinal++; }
        for (int c = 0; c < CARDS; c++) if (S.balance[c] != want[c]) wrongFinal++;
        for (Tap x : all) { taps++; if (x.arrive() - x.t() > 600) late++; }
        int capped = 0, rerated = S.refunds; for (List<Tap> l : byKey.values()) if (S.rate(l)[1] > DAILY_CAP) capped++;
        if (dump != null) {
            dump.println("world " + name); for (int c = 0; c < CARDS; c++) dump.println("start " + c + " " + start[c]);
            for (int[] tu : topLog) dump.println("topup " + tu[0] + " " + tu[1] + " " + tu[2]);
            for (Map.Entry<Integer, List<Tap>> e : new TreeMap<>(arrivedByCard).entrySet()) for (Tap x : e.getValue()) dump.println("tap " + x.id() + " " + x.card() + " " + x.station() + " " + (x.in() ? "IN" : "OUT") + " " + x.t() + " " + x.arrive());
            for (String g : gateLog) dump.println("gate " + g);
            for (int c = 0; c < CARDS; c++) dump.println("balance " + c + " " + S.balance[c]);
        }
        if (print) {
            System.out.printf("%s: %,d trips planned, %,d taps (%,d uploaded more than 10 min late), %,d duplicate uploads ignored, %,d tap-ins refused by the deny list (of %,d checks)%n",
                name, trips.size(), taps, late, S.dups, refused, decisions);
            System.out.printf("  arrivals that lowered a day total (a tap-out ending a held Rs 50, or a late tap): %,d (Rs %,d given back); card-days at the daily cap: %,d; cards that ended below zero: %d%n", rerated, S.refundRupees, capped,
                Arrays.stream(S.balance).filter(b -> b < 0).count());
            System.out.printf("  checks: posted day total != truth after an arrival %d, final totals/balances wrong %d, gate decisions wrong %d -> %s%n",
                wrongTotal, wrongFinal, wrongGate, wrongTotal + wrongFinal + wrongGate == 0 ? "pass" : "FAIL");
        }
        return new int[]{wrongTotal, wrongFinal, wrongGate};
    }
    static void emit(int card, int station, int gate, boolean in, int now, List<int[]>[] off, Random R, TreeMap<Integer, List<Object>> server, List<Tap> all, long id) {
        int arrive = now + 1 + R.nextInt(30);
        for (int[] w : off[gate]) if (now >= w[0] && now < w[1]) arrive = w[1] + 1 + R.nextInt(60);     // stored on the gate, sent on reconnect
        Tap x = new Tap(id, card, station, gate, in, now, arrive); all.add(x);
        server.computeIfAbsent(arrive, z -> new ArrayList<>()).add(x);
        if (R.nextInt(25) == 0) server.computeIfAbsent(arrive + 60 + R.nextInt(3600), z -> new ArrayList<>()).add(new Tap(id, card, station, gate, in, now, arrive));   // the same tap uploaded again
    }
    static void demo() {
        System.out.println("rating one card's day (taps as station@time; fares: 1-2 stations Rs 10, 3-5 Rs 20, 6-9 Rs 30, 10-14 Rs 40, 15+ Rs 50; cap Rs 150):");
        Service S = new Service(new long[1]);
        String[][] cases = {{"in 3@08:00", "out 9@08:25"}, {"in 3@08:00", "out 3@08:15"}, {"in 3@08:00", "out 3@08:21"}, {"in 3@08:00"}, {"out 9@08:25"},
            {"in 3@08:00", "in 5@09:00", "out 6@09:20"}, {"in 3@08:00", "out 9@10:00"}, {"in 3@08:00", "out 9@10:00:01"},
            {"in 0@07:00", "out 19@07:50", "in 19@12:00", "out 0@12:50", "in 0@18:00", "out 19@18:45", "in 19@21:00", "out 0@21:40"}};
        for (String[] cs : cases) {
            List<Tap> l = new ArrayList<>(); long id = 1;
            for (String s : cs) { String[] p = s.split("[ @]"); String[] hm = p[2].split(":"); int t = Integer.parseInt(hm[0]) * 3600 + Integer.parseInt(hm[1]) * 60 + (hm.length > 2 ? Integer.parseInt(hm[2]) : 0);
                l.add(new Tap(id++, 0, Integer.parseInt(p[1]), 0, p[0].equals("in"), t, t)); }
            int[] r = S.rate(l); System.out.printf("  %-78s Rs %3d%s%n", String.join(", ", cs), r[0], r[1] != r[0] ? " (Rs " + r[1] + " before the cap)" : "");
        }
        System.out.println("a late tap re-rates the day: the server first sees only 'in 3@08:00' (Rs 50 held), then the gate's 'out 9@08:25' arrives at 11:00:");
        Service T = new Service(new long[]{200}); T.receive(new Tap(1, 0, 3, 6, true, 8 * 3600, 8 * 3600 + 5), 8 * 3600 + 5);
        System.out.println("  after the tap-in: day total Rs " + T.posted.get(Service.key(0, 0)) + ", balance Rs " + T.balance[0]);
        T.receive(new Tap(2, 0, 9, 18, false, 8 * 3600 + 1500, 11 * 3600), 11 * 3600);
        System.out.println("  after the late tap-out: day total Rs " + T.posted.get(Service.key(0, 0)) + ", balance Rs " + T.balance[0] + " (a refund of Rs 30 posted as a -30 delta)");
        T.receive(new Tap(2, 0, 9, 18, false, 8 * 3600 + 1500, 11 * 3600), 11 * 3600 + 900);
        System.out.println("  the same tap-out uploaded again: day total Rs " + T.posted.get(Service.key(0, 0)) + ", balance Rs " + T.balance[0] + ", duplicates ignored " + T.dups);
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        demo();
        world("normal days", 115, false, true); world("network outage on day 2", 1150, true, true);
        if (dump != null) { dump.close(); dump = null; }
        System.out.println("planted bugs (wrong day totals after arrivals / wrong final totals or balances / wrong gate decisions, both worlds):");
        int caught = 0;
        for (int b = 1; b < BUGS.length; b++) {
            BUG = b; int[] a = world("", 115, false, false), c = world("", 1150, true, false); BUG = 0;
            int s = a[0] + a[1] + a[2] + c[0] + c[1] + c[2]; caught += s > 0 ? 1 : 0;
            System.out.printf("  %-20s %5d / %4d / %4d  and  %5d / %4d / %4d  -> %s%n", BUGS[b], a[0], a[1], a[2], c[0], c[1], c[2], s > 0 ? "caught" : "MISSED");
        }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
rating one card's day (taps as station@time; fares: 1-2 stations Rs 10, 3-5 Rs 20, 6-9 Rs 30, 10-14 Rs 40, 15+ Rs 50; cap Rs 150):
  in 3@08:00, out 9@08:25                                                        Rs  30
  in 3@08:00, out 3@08:15                                                        Rs  10
  in 3@08:00, out 3@08:21                                                        Rs  50
  in 3@08:00                                                                     Rs  50
  out 9@08:25                                                                    Rs  50
  in 3@08:00, in 5@09:00, out 6@09:20                                            Rs  60
  in 3@08:00, out 9@10:00                                                        Rs  30
  in 3@08:00, out 9@10:00:01                                                     Rs 100
  in 0@07:00, out 19@07:50, in 19@12:00, out 0@12:50, in 0@18:00, out 19@18:45, in 19@21:00, out 0@21:40 Rs 150 (Rs 200 before the cap)
a late tap re-rates the day: the server first sees only 'in 3@08:00' (Rs 50 held), then the gate's 'out 9@08:25' arrives at 11:00:
  after the tap-in: day total Rs 50, balance Rs 150
  after the late tap-out: day total Rs 30, balance Rs 170 (a refund of Rs 30 posted as a -30 delta)
  the same tap-out uploaded again: day total Rs 30, balance Rs 170, duplicates ignored 1
normal days: 1,801 trips planned, 3,280 taps (427 uploaded more than 10 min late), 118 duplicate uploads ignored, 116 tap-ins refused by the deny list (of 1,801 checks)
  arrivals that lowered a day total (a tap-out ending a held Rs 50, or a late tap): 1,129 (Rs 28,360 given back); card-days at the daily cap: 96; cards that ended below zero: 50
  checks: posted day total != truth after an arrival 0, final totals/balances wrong 0, gate decisions wrong 0 -> pass
network outage on day 2: 1,721 trips planned, 3,059 taps (437 uploaded more than 10 min late), 121 duplicate uploads ignored, 145 tap-ins refused by the deny list (of 1,721 checks)
  arrivals that lowered a day total (a tap-out ending a held Rs 50, or a late tap): 1,083 (Rs 26,960 given back); card-days at the daily cap: 79; cards that ended below zero: 51
  checks: posted day total != truth after an arrival 0, final totals/balances wrong 0, gate decisions wrong 0 -> pass
planted bugs (wrong day totals after arrivals / wrong final totals or balances / wrong gate decisions, both worlds):
  NO_DEDUPE              269 /  165 /   19  and    283 /  148 /   17  -> caught
  ARRIVAL_ORDER          341 /  227 /   31  and    342 /  241 /   39  -> caught
  NEVER_REFUND          1161 /  715 /   63  and   1093 /  717 /  102  -> caught
  NO_CAP                 336 /  172 /   51  and    303 /  143 /   26  -> caught
  MAX_TIME_OFF_BY_ONE     32 /   26 /    8  and     24 /   12 /    2  -> caught
  SAME_STATION_FREE      334 /  205 /   12  and    419 /  218 /   13  -> caught
  ORPHAN_FREE            447 /  179 /    7  and    401 /  150 /   16  -> caught
  DENY_NO_DELAY            0 /    0 /    4  and      0 /    0 /    4  -> caught
  DENY_NOT_REMOVED         0 /    0 /  126  and      0 /    0 /  140  -> caught
  DAY_BY_ARRIVAL          10 /    3 /    4  and      0 /    0 /    0  -> caught
10/10 planted bugs caught
```

**Reading the output:**
- **The demo** shows every rule: 6 stations Rs 30; same station at 15 minutes Rs 10 and at 21 minutes Rs 50; a lone IN or OUT Rs 50; IN, IN, OUT Rs 50 + 10; exactly 2 hours Rs 30 but 1 second more Rs 100; eight long trips Rs 200 capped to Rs 150. Then the late tap-out: Rs 50 held, re-rated to Rs 30, Rs 20 back, and the duplicate ignored.
- **Normal days:** 3,280 taps, 427 more than 10 minutes late, 118 duplicate uploads, 116 tap-ins refused; 96 card-days reached the cap. **0 wrong** day totals after any arrival, 0 wrong at the end, 0 wrong gate decisions.
- **The outage world:** 437 late taps and 145 refusals; still 0, 0, 0.
- **Each bug and what caught it:**
  - `NO_DEDUPE`: a re-sent tap counts as a new journey (an orphan Rs 50, or a second IN).
  - `ARRIVAL_ORDER`: taps rated in the order they arrived: a late tap-out lands after the evening tap-in.
  - `NEVER_REFUND`: negative deltas dropped: every tap-out leaves the held Rs 50 in place. Wrong the most.
  - `NO_CAP`: the frequent riders pay Rs 200 and more.
  - `MAX_TIME_OFF_BY_ONE`: exactly 7,200 s charged Rs 100.
  - `SAME_STATION_FREE`, `ORPHAN_FREE`: the "can't know the fare" cases charged nothing.
  - `DENY_NO_DELAY`: totals and balances are right, but **gate decisions** differ from what a gate could know (4 and 4).
  - `DENY_NOT_REMOVED`: a topped-up card stays denied: 126 and 140 wrong refusals, while money is all right. Only the gate check sees it.
  - `DAY_BY_ARRIVAL`: last night's taps uploaded at 06:00 are filed under today (10 / 3 / 4 in the normal world, 0 in the outage world).

**The independent check** in Python reads the dump and recomputes every balance from scratch (deduplicate by id, group by tap day, sort, price, cap), and every gate decision from what had arrived by the list's time:

```python
# Independent check from the dump: Python recomputes every card's final balance from all taps (deduplicated by id, priced by tap time),
# and for every tap-in decision the deny status the gate's list (fetched at time L) should have shown.
import sys
from collections import defaultdict
def band(d): return 10 if d <= 2 else 20 if d <= 5 else 30 if d <= 9 else 40 if d <= 14 else 50
def day_total(taps):                                   # taps: dict id -> (t, station, inout); a stack-free scan over (time, id)
    seq = [v + (k,) for k, v in sorted(taps.items(), key=lambda kv: (kv[1][0], kv[0]))]
    total, open_ = 0, None
    for t, st, io, _ in seq:
        if io == 'IN':
            total += 50 if open_ else 0; open_ = (t, st)
        elif open_ is None: total += 50
        else:
            dt = t - open_[0]
            total += 100 if dt > 7200 else (10 if dt <= 1200 else 50) if st == open_[1] else band(abs(st - open_[1]))
            open_ = None
    return min(total + (50 if open_ else 0), 150)
def balance(start, tops, taps, upto=None):            # taps: list of (id, card, station, io, t, arrive)
    days = defaultdict(dict)
    for i, c, st, io, t, a in taps:
        if upto is None or a <= upto: days[t // 86400][i] = (t, st, io)
    return start + sum(m for tt, m in tops if upto is None or tt <= upto) - sum(day_total(d) for d in days.values())
worlds = []; cur = None
for line in open(sys.argv[1]):
    p = line.split()
    if p[0] == 'world': cur = {'name': ' '.join(p[1:]), 'start': {}, 'tops': defaultdict(list), 'taps': defaultdict(list), 'gates': [], 'bal': {}}; worlds.append(cur)
    elif p[0] == 'start': cur['start'][int(p[1])] = int(p[2])
    elif p[0] == 'topup': cur['tops'][int(p[2])].append((int(p[1]), int(p[3])))
    elif p[0] == 'tap': cur['taps'][int(p[2])].append((int(p[1]), int(p[2]), int(p[3]), p[4], int(p[5]), int(p[6])))
    elif p[0] == 'gate': cur['gates'].append(tuple(map(int, p[1:])))
    elif p[0] == 'balance': cur['bal'][int(p[1])] = int(p[2])
for w in worlds:
    badb = sum(balance(w['start'][c], w['tops'][c], w['taps'][c]) != w['bal'][c] for c in w['start'])
    badg = sum((balance(w['start'][c], w['tops'][c], w['taps'][c], L) < 0) != (ok == 0) for c, now, L, ok in w['gates'])
    print(f"{w['name']}: cards {len(w['start'])}, balances differing {badb}; gate decisions {len(w['gates']):,}, differing {badg}")
```

```text
normal days: cards 400, balances differing 0; gate decisions 1,801, differing 0
network outage on day 2: cards 400, balances differing 0; gate decisions 1,721, differing 0
```

## 10. Deep dive: late taps and re-rating the whole day
- **Why not patch?** "Find the journey this tap belongs to and fix its fare" breaks with the cap, IN-IN pairs, and a tap that splits one journey into two. Re-rating the day from its full, sorted list has one code path and is always right. A day has a handful of taps, so it's cheap.
- **Post deltas, never totals:** the ledger gets `new − posted`, so a re-rate never charges twice, and every change is one explained entry.
- **Order by tap time:** a server that rates in arrival order (`ARRIVAL_ORDER`) pairs the morning IN with an evening OUT.
- **When is a day final?** Never quite: a gate may be offline for days. Statements say "provisional" until, say, 7 days have passed (from memory, a common practice), and a later tap still posts a delta.
- **Idempotent and order-free:** the result depends only on the **set** of taps, so duplicates and any arrival order give the same total. That property is exactly what the after-every-arrival check tests.

## 11. Deep dive: the deny list on the gate, timed
A gate must look up the card in its list in microseconds. Three ways, with 300,000 denied cards out of 30 million numbers:

```java
import java.util.*;
// A gate's deny-list lookup, three ways: HashSet<Long>, a sorted long[] with binary search, and a BitSet with one bit per card number.
public class MetroBench {
    static final int CARDS = 30_000_000, DENIED = 300_000, Q = 2_000_000;
    public static void main(String[] args) {
        Random r = new Random(115);
        long[] denied = new long[DENIED]; HashSet<Long> set = new HashSet<>(); BitSet bits = new BitSet(CARDS);
        for (int i = 0; i < DENIED; ) { int c = r.nextInt(CARDS); if (!bits.get(c)) { bits.set(c); set.add((long) c); denied[i++] = c; } }
        long[] sorted = denied.clone(); Arrays.sort(sorted);
        long[] q = new long[Q]; for (int i = 0; i < Q; i++) q[i] = (i % 2 == 0) ? denied[r.nextInt(DENIED)] : r.nextInt(CARDS);   // half are denied cards
        long sink = 0, expect = Q / 2 + countDeniedOdd(q, bits); boolean agree = true; double[] best = {1e18, 1e18, 1e18};
        for (int round = 0; round < 7; round++) {
            for (int k = 0; k < 3; k++) {
                long t0 = System.nanoTime(); int hits = 0;
                for (int i = 0; i < Q; i++) {
                    long c = q[i];
                    boolean d = k == 0 ? set.contains(c) : k == 1 ? Arrays.binarySearch(sorted, c) >= 0 : bits.get((int) c);
                    if (d) hits++;
                }
                double ns = (System.nanoTime() - t0) / (double) Q; sink += hits; agree &= hits == expect;
                if (round >= 2) best[k] = Math.min(best[k], ns);
            }
        }
        System.out.printf("HashSet<Long> %.1f ns, sorted long[] %.1f ns, BitSet %.1f ns per lookup (best of 5 rounds after 2 warm-ups, %,d lookups each; sink %d)%n", best[0], best[1], best[2], Q, sink % 7);
        System.out.printf("all 21 timed loops found the expected %,d denied cards: %b%n", expect, agree);
    }
    static long countDeniedOdd(long[] q, BitSet b) { long n = 0; for (int i = 1; i < q.length; i += 2) if (b.get((int) q[i])) n++; return n; }
}
```

Real output (JDK 21):

```text
HashSet<Long> 29.6 ns, sorted long[] 116.9 ns, BitSet 6.8 ns per lookup (best of 5 rounds after 2 warm-ups, 2,000,000 lookups each; sink 0)
all 21 timed loops found the expected 1,010,001 denied cards: true
```

- `HashSet<Long>`: 25.6–29.6 ns a lookup. Each entry is a boxed `Long` plus a hash-table node, roughly 50 bytes or more per card (from memory, not measured here), so about 15 MB for 300,000 cards.
- A sorted `long[]` with `Arrays.binarySearch`: 111.7–133.6 ns, the slowest here: 19 jumps through a 2.4 MB array, mostly cache misses. But it's the smallest (8 bytes a card) and easy to update by merging.
- A `BitSet`, one bit for every possible card number: 6.2–6.8 ns, the fastest, with a fixed 3.75 MB whatever the list size. Only works when card numbers are dense small integers; real card numbers are long, so map them to a dense index first.
- **On a gate,** any of them is far below the time budget (hundreds of milliseconds, from memory). Choose by memory and update cost; the bitmap is the usual winner when ids are dense.

**Staleness:** a gate uses a list up to 300 s old, or older when offline. A card that went negative 2 minutes ago still gets in once more. That's a business choice: the loss is one journey; making every gate ask the server would stop the metro in every outage.

## 12. Deep dive: offline gates and duplicates
- **Store and forward:** the gate writes the tap to its disk **before** opening, keeps it until the server replies with its id, and resends after any failure. That's at-least-once delivery, so the server **must** deduplicate by tap id (`NO_DEDUPE`).
- **Dedupe for how long?** Forever, or at least longer than any gate can stay offline. The tap id is the table's primary key, so the database does it.
- **The day of a tap** is from its tap time (`DAY_BY_ARRIVAL`).
- **Clock trouble:** a gate with a wrong clock produces wrong days and wrong orders. Gates report their clock offset on every upload; the server flags gates that are off by more than a few seconds.

## 13. Failures
| Failure | What happens | What saves you |
|---|---|---|
| Station network down | gates can't upload or fetch | gates decide from their last list and queue taps on disk |
| Gate uploads a batch twice | duplicate taps | tap id as primary key |
| Tap-out uploaded hours late | day already charged with a held Rs 50 | re-rate the whole day, post a negative delta |
| Rider forgets to tap out | open journey | Rs 50 stays; shown in the app as "incomplete" |
| Gate clock wrong | taps in the wrong order or day | clock sync, offset reports, flagged gates |
| Fare service crashes during a re-rate | delta half posted? | the posted total and the ledger entry in one transaction; re-rating again gives the same total, so a retry is harmless |
| Card goes negative | rides until the list reaches the gates | lists every 300 s; the loss is at most a few journeys |
| Top-up while the gate is offline | card still refused | the rider is told to use another gate; online gates get the change within 300 s |
| Deny-list service down | gates keep the last list | lists have versions; a gate too far behind fetches a full list |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `record Tap(...)` | one immutable tap |
| `HashSet<Long>.add` | returns `false` for an id already seen: deduplication in one call |
| `List.sort(Comparator.comparingInt(Tap::t).thenComparingLong(Tap::id))` | taps by time, ties by id |
| `TreeMap<Integer, Boolean>.floorEntry(t)` | a card's deny status at time `t`: the last change at or before `t` |
| `TreeMap.remove(now)` | the event queue: everything that happens at this second |
| `Math.min(sum, DAILY_CAP)` | the cap |
| `Arrays.binarySearch(long[], key)` | a sorted deny list; ≥ 0 means found |
| `BitSet.get(i)` | one bit per card number |
| `Random(seed)` | the same world every run |

## 15. Common mistakes
1. **Rating taps in arrival order** (`ARRIVAL_ORDER`).
2. **Trusting uploads to be exactly once** (`NO_DEDUPE`).
3. **Never giving money back** after a re-rate (`NEVER_REFUND`).
4. **Applying the cap per journey** or forgetting it on re-rates (`NO_CAP`).
5. **Off-by-one at the limits** (7,200 s, 1,200 s): decide `>` or `≥` once, test both sides (`MAX_TIME_OFF_BY_ONE`).
6. **Free rides through the gaps:** orphans or same-station exits at Rs 0 (`ORPHAN_FREE`, `SAME_STATION_FREE`).
7. **Making the gate ask the server**: the whole metro stops when the network does.
8. **Testing the gate with today's server state** instead of what the gate could know (`DENY_NO_DELAY` hides in such tests).
9. **Adding cards to the deny list but never removing them** (`DENY_NOT_REMOVED`).
10. **Filing a tap under its arrival day** (`DAY_BY_ARRIVAL`).
11. **Overwriting the balance** with a computed total instead of posting ledger deltas: concurrent top-ups get lost.

## 16. Every-corner checklist
- [ ] Taps sorted by `(tap time, id)`; ties broken the same way everywhere.
- [ ] Bands at 2/3, 5/6, 9/10 and 14/15 stations; same station at 1,200/1,201 s; journey time at 7,200/7,201 s.
- [ ] IN-IN, a lone OUT, an open IN at the end: Rs 50 each; too long: Rs 100.
- [ ] Cap applied to the whole day after every re-rate.
- [ ] Delta = new − posted; negative deltas posted.
- [ ] Duplicates ignored by tap id, forever.
- [ ] The day comes from the tap time.
- [ ] Deny list: added below zero, removed on top-up, versioned, fetched every 300 s; offline gates keep the old one.
- [ ] Gate decisions tested against what the gate could have known.

## 17. Interview questions with answers
1. **How do you charge a journey when the fare depends on the exit?** Hold the maximum fare at tap-in; at tap-out, re-rate and give back the difference.
2. **What if the rider never taps out?** The held maximum fare stays as an incomplete journey. Many systems refund it on request or automatically when the pattern is clear (from memory).
3. **A gate was offline for 4 hours. What happens?** It kept deciding from its last deny list and stored the taps; on reconnect it uploads them, the server dedupes, files each tap under its tap day, re-rates those days, and posts deltas.
4. **Why re-rate the whole day?** The result depends only on the set of taps, so order and duplicates stop mattering, and the cap is easy. A day is a few taps, so it's cheap.
5. **How does the daily cap work with late taps?** The cap is applied to the whole day's sum every time; a late tap on a capped day posts 0, or a refund if it lowers the sum.
6. **How does a gate refuse a blocked card without the network?** It keeps a deny list, updated by versioned deltas every few minutes; offline it uses the last one.
7. **How do you avoid charging twice for a re-sent upload?** The gate makes a unique tap id; the server stores taps by that id and ignores repeats.
8. **How do you store the deny list on a gate?** A bitmap if card ids can be mapped to a dense index (fastest here, 6.2–6.8 ns), else a hash set or a sorted array; all are fast enough.
9. **How do you partition the fare service?** By card: all of one card's taps go to one worker, one at a time.
10. **How would you test it?** Compare after every arrival with a stateless truth that re-prices from all taps; check every gate decision against what the gate could know; plant bugs.

## 18. Scenario-based questions
1. **"Riders were charged Rs 100 after a 2-hour delay on the line."** Journeys over 7,200 s because the trains stopped: add a disruption flag per line and time that extends the limit, and re-rate the affected days.
2. **"After a morning outage, thousands of riders show Rs 50 incomplete journeys."** The exit gates' taps haven't arrived yet; the day is provisional. Show "pending" in the app until the gates upload, then the re-rate refunds.
3. **"A rider topped up and was still refused at a gate."** That gate's list is up to 300 s old, or the gate is offline. Show this in the top-up screen, or push urgent removals.
4. **"Last night's late trains were charged as orphan taps this morning."** Taps filed by arrival day, or a service day ending at midnight; use the tap time and a service day ending after the last train.
5. **"A gate's clock jumped back 1 hour."** Its taps sort wrongly; flag the gate by its reported offset and correct its taps with the offset before rating.
6. **"Riders tap in at one station, out at the next, and in again to get a cheaper fare."** That's a fare rule question (from memory, systems add a "continuous journey" rule for quick re-entries); the rating code stays the same, only the rule table changes.

## 19. Practice tasks and quick revision
**Practice:** [Day 115 practice problems](day-115-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems (the fare of one journey, pairing taps into journeys, the day total with the cap, deltas from late taps, deduplicating uploads, and the deny status a gate saw).

**Tasks:**
1. Add a **service day** that ends at 04:30. Which rules and checks change?
2. Add a **weekly cap** of Rs 600 on top of the daily cap. What do you re-rate when a Monday tap arrives on Saturday?
3. Push deny-list **removals** within 10 s of a top-up. What sends them, and what if a gate misses one?

**Quick revision:**
- Tap-in holds Rs 50; tap-out re-rates; post `new − posted`.
- Sort by (tap time, id); IN-IN, lone OUT, open IN: Rs 50; too long: Rs 100; same station: 10 or 50.
- Cap the whole day at Rs 150 after every re-rate.
- Dedupe by tap id; file by tap day.
- Gates decide alone from a deny list fetched every 300 s; test them against what they could know.
