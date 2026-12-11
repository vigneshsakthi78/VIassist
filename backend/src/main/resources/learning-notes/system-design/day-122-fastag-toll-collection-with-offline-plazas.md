# System Design Day 122: Highway Toll Collection with FASTag: Offline Plazas, Stale Blacklists and No Double Charges, like India's NETC FASTag system

**Goal:**
- Design the system end to end: an **RFID tag** on every windscreen, **lanes** at toll plazas that read it and open the boom, the plaza's **acquirer** bank, a central **switch**, and the tag's **issuer** bank that holds the money; plus the **tag status list** (who may pass) pushed to every plaza.
- Understand the core idea: the boom must open in a fraction of a second, so the lane **can't ask the bank**. It decides from a **local copy** of the blacklist and sends the charge afterwards. So the system must live with **stale lists** (someone passes who shouldn't), **offline plazas** (charges arrive days late) and **repeats** at every hop (the reader sees a tag 3 times, the upload is retried), without ever charging twice.
- Know the trade-offs: decide at the lane vs online; sync every 10 minutes vs push instantly; who pays when the list was stale (the **grace window**); accept late charges vs a **72-hour cut-off**; let balances go negative vs refuse.
- Know the numbers: 80 million tags, 12 million crossings a day (416 a second at peak), a 300 ms lane budget against a 0.5–2 s online round trip, a 48 MB blacklist with 180 KB of changes per plaza every 10 minutes, Rs 180 crore a day.
- Ready for: "Design FASTag / electronic toll collection", "What if the plaza's internet is down?", "How do you avoid charging a car twice?", "Who loses money when a blacklisted car gets through?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- No real bank, plaza or tag was involved:
  - **The rules are my own example rules,** close to how I remember NETC working (from memory): fares Rs 100 / 160 / 340 for car / LCV / bus; a return crossing within 24 hours costs half; lanes ignore repeat reads of a tag for 10 minutes; plazas sync the list every 10 minutes; the issuer declines charges that arrive more than 72 hours after the crossing, and charges for tags that were blacklisted at least 30 minutes before the crossing; otherwise it debits, even below zero, and blacklists a tag whose balance is negative. Real NETC rules, fares and timings differ in detail.
  - The sizes in the estimates (80 million tags, 12 million crossings a day, 1,000 plazas, 16 bytes per list entry) are my assumptions, close to public figures I remember.
- `TollEst` and `TollSim` print the same output every run: the same md5 on 6 runs (`950dc500` and `941745a4`), and the pasted outputs are a 7th run.
- **The simulation (`TollSim`), with its checks:** 20,000 tags (70% cars, 20% LCVs, 10% buses) for 30 days at 40 plazas: **609,411 crossings**, each read 1 to 3 times; plazas drop offline 2.3% of the time (a few for 4–5 days); 1 upload in 25 is sent twice; recharges, and 1 tag in 500 hotlisted (stolen). Plus a hand-made demo car.
  - **The checks,** all recomputed from scratch from the generated world, not from the system's own counters: every crossing has exactly one lane outcome (one charge **or** one cash refusal); every charge is decided exactly once, and its decision equals the rules applied to the **final** status history; each plaza is credited exactly its accepted fares; every balance equals start + recharges − accepted charges; the status history replays exactly (blacklisted iff hotlisted or negative); every fare follows the return rule.
  - **An independent check:** `xcheck.py` reads the dumped tags, recharges, hotlists and every charge with its upload times, and recomputes all 546,894 fares and decisions and all 20,000 balances in Python (section 9).
  - **10 planted bugs** must each fail a check.
- **What I changed after a run:**
  - **The first world was too broke:** 27% of all crossings ended as cash refusals (167,000 of 609,000), because starting balances were Rs 0–600 and only 12% of tags recharged on a given day. I raised them to Rs 0–1,000 and 20%; the rules didn't change. Now 10% are refused.
  - **My first demo never showed a late charge:** the car was already blacklisted when its plaza went offline, so it paid cash. I rewrote the demo's crossings.
  - **The first check counts stopped at the first failure** for the money, balance, history and fare checks, so four bugs showed "1 failed check". They now count every failure.
  - **Kept as found:** `CREDIT_PLAZA_ON_DECLINE` is caught only by the per-plaza money check (40 failures: one per plaza). The status bugs (`STATUS_AT_ARRIVAL` 733, `NO_GRACE` 557) are caught only on the few charges near a status change. `xcheck.py`'s "no grace" count (259) is smaller than the Java bug's 557 because the Java bug also changes later balances and statuses, and the checks then catch those too.

---

## 1. The problem
Kumar drives from Chennai to Bengaluru. At each toll plaza a reader on the gantry sees the FASTag on his windscreen, the boom lifts, and a few seconds later his phone says "Rs 100 debited". On the way back the same evening it says Rs 50 (return within 24 hours). One day the plaza's internet link is down for three days; the charge for that crossing reaches his bank only on day five. Another day his balance went negative at one plaza, and five minutes later the next plaza still let him through, because its copy of the blacklist was ten minutes old.

**The job:** collect the right toll for every crossing, exactly once, without stopping cars; keep working when plazas are offline; decide fairly who loses money when information was late.

## 2. Key definitions
- **FASTag:** a passive RFID sticker (from memory, UHF, EPC Gen 2) with a tag id; the money is in a wallet or account at the **issuer** bank, not on the tag.
- **Lane / reader:** antennas over a lane read every tag in range several times a second; one car produces **several reads**.
- **Plaza and acquirer:** the plaza's systems belong to (or are run by) an **acquirer** bank, which collects tolls for the plaza owner.
- **Switch:** the central router between acquirers and issuers (from memory, NPCI's NETC switch); it also distributes the tag status list.
- **Tag status list (exception list):** tags that must **not** be allowed through: low balance, hotlisted (stolen), closed. Plazas keep a local copy.
- **Sync:** fetching the latest list changes; the copy's **version** is the time of the last sync.
- **Stale list:** a copy older than reality: a tag may have turned black (or white) since.
- **Grace window:** how old a blacklisting must be before the plaza is blamed for ignoring it; here 30 minutes.
- **Late presentment:** a charge arriving long after the crossing; here more than 72 hours late → declined, and the plaza loses the toll.
- **Return fare:** a second crossing of the same plaza within 24 hours of a full-fare crossing costs half (once per full fare).
- **Idempotency key:** the transaction id the plaza gives each charge, so a retried upload is recognised and not charged again.

## 3. Step 1: requirements
**Functional:**
- Read tags in moving traffic and open the boom for allowed tags in under 300 ms; refuse blacklisted tags (the car pays cash or another way).
- Charge each crossing once with the right fare (vehicle class, return within 24 hours).
- Work while a plaza is offline: queue charges and upload them when the link returns.
- Debit the issuer account, credit the plaza (through settlement), tell the customer.
- Maintain the status list: blacklist on negative balance or hotlist, whitelist on recharge; push it to every plaza.

**Non-functional:**
- 12 million crossings a day, 416 a second at peak, at 1,000 plazas.
- No double charges, ever; no lost charges while the plaza keeps them.
- Clear liability: every declined charge must have a rule that says who bears it.
- Audit: every read, charge and decision kept for years (disputes, regulators).

**Out of scope:** the plaza owner's payment from the acquirer (settlement is sketched in practice C6), number-plate cameras for tagless cars, distance-based (GNSS) tolling, recharge payments themselves (Day 88 wallets, Day 17 payments).

## 4. Step 2: estimates

```java
// TollEst: back-of-the-envelope numbers for national electronic toll collection (my assumptions, printed with every result)
public class TollEst {
    static void p(String f, Object... a) { System.out.println(String.format(f, a)); }
    public static void main(String[] x) {
        long tags = 80_000_000L, plazas = 1_000, perDay = 12_000_000L;
        p("traffic: %,d toll crossings a day at %,d plazas = %,d a second on average; morning peak at 3x = %,d a second", perDay, plazas, perDay / 86_400, 3 * perDay / 86_400);
        p("one plaza: %,d crossings a day on average, 20 lanes x 300 vehicles an hour at peak = %,d an hour", perDay / plazas, 20 * 300);
        double speed = 20 / 3.6, zone = 10;
        p("lane: a car at 20 km/h covers the 10 m read zone in %.1f s; the boom decision must take well under that (budget 300 ms)", zone / speed);
        p("an online check (lane -> acquirer -> switch -> issuer -> back) at 0.5-2 s does not fit; the lane decides from a local list");
        long full = tags * 16;
        p("full status list: %,d tags x 16 B = %.2f GB; only the blacklisted 5%% = %,d tags x 12 B = %,d MB", tags, full / 1e9, tags / 20, tags / 20 * 12 / 1_000_000);
        long changes = 2_000_000, per10 = changes / 144;
        p("list changes: %,d a day = %,d every 10 minutes x 13 B = %,d KB per plaza per sync; all plazas %,d KB/s", changes, per10, per10 * 13 / 1000, per10 * 13 * plazas / 600 / 1000);
        p("money: %,d crossings x Rs 150 average = Rs %,.0f crore a day; Rs %,.0f crore a year", perDay, perDay * 150 / 1e7, perDay * 150 * 365 / 1e7);
        long backlog = 20L * 300 * 24 * 3;
        p("a plaza offline for 3 days (20 lanes, 300 an hour, round the clock at peak rate): %,d queued txns, Rs %,.0f lakh at risk of the 72 h late rule", backlog, backlog * 150 / 1e5);
        double perTagDay = (double) perDay / tags; long blacklistings = changes / 2;
        for (int window : new int[]{5, 35})
            p("issuer exposure with a %d-minute window (%s): %,d blacklistings a day x %.2f crossings per tag a day x %d/1440 = %,.0f passes a day, about Rs %,.0f a day",
                window, window == 5 ? "half the 10-minute sync gap" : "plus the 30-minute grace", blacklistings, perTagDay, window, blacklistings * perTagDay * window / 1440, blacklistings * perTagDay * window / 1440 * 150);
        p("uploads: %,d txns a day x 300 B = %,.1f GB a day; kept 7 years = %,.1f TB", perDay, perDay * 300 / 1e9, perDay * 300 * 365 * 7 / 1e12);
    }
}
```

Real output (JDK 21):

```text
traffic: 12,000,000 toll crossings a day at 1,000 plazas = 138 a second on average; morning peak at 3x = 416 a second
one plaza: 12,000 crossings a day on average, 20 lanes x 300 vehicles an hour at peak = 6,000 an hour
lane: a car at 20 km/h covers the 10 m read zone in 1.8 s; the boom decision must take well under that (budget 300 ms)
an online check (lane -> acquirer -> switch -> issuer -> back) at 0.5-2 s does not fit; the lane decides from a local list
full status list: 80,000,000 tags x 16 B = 1.28 GB; only the blacklisted 5% = 4,000,000 tags x 12 B = 48 MB
list changes: 2,000,000 a day = 13,888 every 10 minutes x 13 B = 180 KB per plaza per sync; all plazas 300 KB/s
money: 12,000,000 crossings x Rs 150 average = Rs 180 crore a day; Rs 65,700 crore a year
a plaza offline for 3 days (20 lanes, 300 an hour, round the clock at peak rate): 432,000 queued txns, Rs 648 lakh at risk of the 72 h late rule
issuer exposure with a 5-minute window (half the 10-minute sync gap): 1,000,000 blacklistings a day x 0.15 crossings per tag a day x 5/1440 = 521 passes a day, about Rs 78,125 a day
issuer exposure with a 35-minute window (plus the 30-minute grace): 1,000,000 blacklistings a day x 0.15 crossings per tag a day x 35/1440 = 3,646 passes a day, about Rs 546,875 a day
uploads: 12,000,000 txns a day x 300 B = 3.6 GB a day; kept 7 years = 9.2 TB
```

- **The lane budget decides the architecture:** 1.8 s in the read zone and a 300 ms target, while an online check through two banks and a switch takes 0.5–2 s. So the lane decides **locally** and charges later. Everything else in this design follows from that.
- **The list is small:** only the blacklisted tags (about 48 MB) need to be at the plaza, and the changes are about 180 KB per plaza every 10 minutes. Syncing often is cheap; the problem is plazas that can't sync at all.
- **Throughput is modest** (416 a second at peak nationwide) compared with payments systems; the hard parts are correctness and offline operation, not scale.
- **Offline plazas hold real money:** three days offline is 432,000 charges (Rs 6.5 crore at peak rates), all at risk of the 72-hour rule. Plazas need a backup link.
- **The issuer's stale-list exposure is small but certain:** about 3,600 risky passes a day with the 35-minute window; that is the price of not stopping cars, and it is why the issuer, which chose to let balances run low, bears it.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `GET /status-list/changes?since=v` | plaza → switch | tag status changes since version v; returns the new version |
| `POST /charges` (batch) | plaza → acquirer → switch | `[{txnId, tagId, plazaId, laneId, readTime, vehicleClass, fare}]`; a repeated `txnId` is a no-op |
| `POST /charges/{txnId}/decision` | issuer → switch → acquirer | `ACCEPTED`, `DECLINED_LATE` or `DECLINED_BLACKLISTED`, with the rule that applied |
| `POST /recharges` | issuer internal | adds money; may whitelist the tag |
| `POST /hotlist` | issuer internal | blacklists a tag permanently (stolen, closed) |

- **The plaza sets `fare` and `readTime`,** because only it knows the crossing (and its own return history). The issuer checks rules about **time**, not about the road.
- **`txnId` is created once, at the lane,** before the first upload attempt, and every retry carries the same id.

## 6. Step 4: the data model
- **Plaza (local, survives reboots):** `status_list` (tag → blacklisted, version), `last_seen` (tag → time, for the 10-minute repeat filter), `full_fares` (tag → last full-fare crossing, used?), `outbox` (charges not yet acknowledged), `crossings` (everything, for audit).
- **Switch:** `charges` keyed by `txnId` (insert-if-absent), routing tables (tag prefix → issuer), status list versions.
- **Issuer:** `accounts` (tag → balance), `charges_seen` (txnId → decision; unique key), `status_history` (tag → list of (time, blacklisted)), so "was it blacklisted at time t?" has an exact answer forever.
- **Acquirer:** per plaza credited amounts, declined charges with reasons (its losses), daily settlement positions.

## 7. Step 5: the high-level design
```text
 tag --RFID--> [lane reader] --reads--> [plaza server]: repeat filter (10 min) -> local list check -> fare (return rule) -> txnId
     boom opens / stays down (cash)            |  outbox (store and forward)
                                               v
                [acquirer] --batches--> [switch: dedup by txnId, route by tag] --> [issuer]: late? blacklisted at read - 30 min? else debit
                                               ^                                       | status changes (negative balance, recharge, hotlist)
 [plaza server] <--every 10 min: list changes--+---------------------------------------+
```
- **Two loops at different speeds:** charges flow up within a minute (or days, offline); status flows down every 10 minutes. The design never waits for one to finish the other.
- **Every hop dedups:** the lane by (tag, 10 minutes), the switch and issuer by `txnId`. Retries are therefore always safe.
- **The issuer's status history is the referee:** decisions use "blacklisted at read − 30 min", which is fixed by the time the charge arrives, so the decision doesn't depend on **when** the upload came (except for the 72-hour rule).

## 8. Deep dive: the rules
**At the lane, for each read of tag t at plaza p at minute m:**
1. If t was seen at p less than 10 minutes ago: drop the read (same car, another antenna or a second read).
2. If the plaza's local list says t is blacklisted: boom stays down (cash). No charge is created.
3. Fare: if p charged t a **full** fare less than 24 hours ago and that full fare hasn't been used for a return, charge **half** and mark it used; else charge full.
4. Create the charge with a new `txnId`; upload now if online, else put it in the outbox.

**At the issuer, for each upload of charge x arriving at minute a:**
1. If `x.txnId` was seen before: ignore (a retry).
2. If `a − x.read > 72 h`: **declined, late** (the acquirer's loss).
3. If t was blacklisted at `x.read − 30 min`: **declined, blacklisted** (the plaza should have known: its list should have been at most 10 minutes old, and 30 minutes is a generous margin).
4. Else **accept**: debit the fare (the balance may go negative), credit the plaza.

**Status:** after every issuer event for t, blacklisted = hotlisted or balance < 0. A change is recorded with its minute.

**Why the grace window is fair:** a plaza that syncs every 10 minutes always has a list at most 10 minutes old. A tag blacklisted less than 30 minutes before the crossing may legitimately be missing from it, so the issuer pays; one blacklisted earlier would be in any well-run plaza's list, so the plaza pays.

## 9. The simulation: one car, one world, ten planted bugs

```java
import java.nio.file.*; import java.util.*;

// TollSim: FASTag-style toll collection with lane dedup, return fares, offline plazas, stale blacklists, late uploads and duplicate
// uploads, checked against truths recomputed from scratch. java TollSim [FILE] (FILE: dump for xcheck.py)
public class TollSim {
    static String bug = "";
    static boolean is(String b) { return !bug.isEmpty() && bug.equals(b); }
    static final int DAY = 1440, GRACE = 30, LATE = 72 * 60, DEDUP = 10, SYNC = 10;
    static final int[] FARE = {10_000, 16_000, 34_000};                  // paise: car, LCV, bus

    // ---------- the world (generated first, from a seed) ----------
    static int tags, plazas, days; static int[] cls, balance0;
    static List<int[]> crossings;                                         // {minute, tag, plaza}
    static boolean[][] online;                                            // [plaza][minute]
    static List<int[]> recharges, hotlists;                               // {minute, tag, amount} / {minute, tag}
    static Random rnd;

    // ---------- the system ----------
    static int[] balance; static boolean[] low, hot;
    static List<List<int[]>> history;                                     // per tag: {minute, blacklisted 0/1}
    static int[] syncVersion;                                             // per plaza: minute of its last list sync
    static List<Txn> txns; static Map<Integer, String> decision; static long[] credited;
    static long readsTotal, readsDropped, cashRefused, staleRefused, dupArrivals, discounts, declinedLate, declinedBl, accepted;
    static final class Txn { int id, tag, plaza, read, fare; boolean half; List<Integer> arrivals = new ArrayList<>(); }

    static boolean statusAt(int tag, int minute) {                        // last change at or before minute
        List<int[]> h = history.get(tag); int lo = 0, hi = h.size() - 1, ans = -1;
        while (lo <= hi) { int mid = (lo + hi) >>> 1; if (h.get(mid)[0] <= minute) { ans = mid; lo = mid + 1; } else hi = mid - 1; }
        return ans >= 0 && h.get(ans)[1] == 1;
    }
    static void restatus(int tag, int minute) {
        if (balance[tag] < 0 && !is("NO_AUTO_BLACKLIST")) low[tag] = true;
        else if (balance[tag] >= 0 && !is("NO_WHITELIST_ON_RECHARGE")) low[tag] = false;
        boolean now = low[tag] || hot[tag];
        List<int[]> h = history.get(tag); boolean was = !h.isEmpty() && h.get(h.size() - 1)[1] == 1;
        if (now != was) h.add(new int[]{minute, now ? 1 : 0});
    }

    static void generate(long seed, int nTags, int nPlazas, int nDays) {
        rnd = new Random(seed); tags = nTags; plazas = nPlazas; days = nDays; int T = days * DAY;
        cls = new int[tags]; balance0 = new int[tags];
        for (int t = 0; t < tags; t++) { int c = rnd.nextInt(10); cls[t] = c < 7 ? 0 : c < 9 ? 1 : 2; balance0[t] = rnd.nextInt(100_001); }
        online = new boolean[plazas][T]; for (boolean[] o : online) Arrays.fill(o, true);
        for (int p = 0; p < plazas; p++) {
            for (int k = 0; k < days / 3; k++) { int s = rnd.nextInt(T), len = 10 + rnd.nextInt(rnd.nextInt(10) == 0 ? 360 : 60); for (int m = s; m < Math.min(T, s + len); m++) online[p][m] = false; }
            if (p % 13 == 5) { int s = rnd.nextInt(T / 2); for (int m = s; m < Math.min(T, s + 4 * DAY + rnd.nextInt(DAY)); m++) online[p][m] = false; }   // a long outage
        }
        crossings = new ArrayList<>(); recharges = new ArrayList<>(); hotlists = new ArrayList<>();
        for (int t = 0; t < tags; t++) {
            int home = rnd.nextInt(plazas), m = rnd.nextInt(DAY), last = -DAY;
            while (true) {
                m += 60 + rnd.nextInt(2 * DAY); if (m >= T - 5) break;
                int p = rnd.nextInt(3) == 0 ? rnd.nextInt(plazas) : home;
                crossings.add(new int[]{m, t, p});
                if (p == home && rnd.nextInt(2) == 0 && m + 120 < T - 5) { int back = m + 120 + rnd.nextInt(30 * 60); if (back < T - 5) { crossings.add(new int[]{back, t, p}); m = back; } }
            }
            for (int d = 0; d < days; d++) if (rnd.nextInt(100) < 20) recharges.add(new int[]{d * DAY + rnd.nextInt(DAY), t, 20_000 + rnd.nextInt(180_001)});
            if (rnd.nextInt(500) == 0) hotlists.add(new int[]{rnd.nextInt(T), t});
        }
    }

    static StringBuilder dump;
    static void run() {
        int T = days * DAY;
        balance = balance0.clone(); low = new boolean[tags]; hot = new boolean[tags]; history = new ArrayList<>();
        for (int t = 0; t < tags; t++) history.add(new ArrayList<>());
        syncVersion = new int[plazas]; Arrays.fill(syncVersion, -1_000_000);
        txns = new ArrayList<>(); decision = new HashMap<>(); credited = new long[plazas];
        readsTotal = readsDropped = cashRefused = staleRefused = dupArrivals = discounts = declinedLate = declinedBl = accepted = 0;
        List<List<int[]>> reads = new ArrayList<>(); for (int m = 0; m <= T; m++) reads.add(null);
        Random r = new Random(rnd.nextLong() ^ 99);                        // reads, uploads and retries (same every run)
        for (int[] c : crossings) {
            int k = 1 + r.nextInt(3);
            for (int j = 0; j < k; j++) { int m = c[0] + (j == 2 ? 1 : 0); if (reads.get(m) == null) reads.set(m, new ArrayList<>()); reads.get(m).add(new int[]{c[1], c[2]}); }
        }
        List<List<int[]>> issuerEv = new ArrayList<>(); for (int m = 0; m <= T + 6 * DAY; m++) issuerEv.add(new ArrayList<>());   // {kind 0 txn/1 recharge/2 hotlist, a, b}
        for (int[] x : recharges) issuerEv.get(x[0]).add(new int[]{1, x[1], x[2]});
        for (int[] x : hotlists) issuerEv.get(x[0]).add(new int[]{2, x[1], 0});
        int[][] lastSeen = new int[plazas][tags]; for (int[] a : lastSeen) Arrays.fill(a, -1_000_000);
        List<List<int[]>> fullFare = new ArrayList<>();                    // per plaza*tags key: full-fare crossings {minute, used}
        Map<Long, List<int[]>> ff = new HashMap<>();
        List<List<Txn>> queue = new ArrayList<>(); for (int p = 0; p < plazas; p++) queue.add(new ArrayList<>());
        Set<Integer> seenTxn = new HashSet<>();
        for (int m = 0; m <= T + 6 * DAY; m++) {
            // (1) the issuer processes everything that arrives this minute, in arrival order
            for (int[] e : issuerEv.get(m)) {
                if (e[0] == 1) { balance[e[1]] += e[2]; restatus(e[1], m); continue; }
                if (e[0] == 2) { hot[e[1]] = true; restatus(e[1], m); continue; }
                Txn x = txns.get(e[1]);
                if (!seenTxn.add(x.id) && !is("NO_TXN_DEDUP")) { dupArrivals++; continue; }
                String d;
                if (m - x.read > LATE && !is("NO_LATE_RULE")) { d = "LATE"; declinedLate++; }
                else if (statusAt(x.tag, is("STATUS_AT_ARRIVAL") ? m : is("NO_GRACE") ? x.read : x.read - GRACE)) { d = "BLACKLISTED"; declinedBl++; }
                else if (is("DECLINE_ON_LOW_BALANCE") && balance[x.tag] < x.fare) { d = "LOW"; declinedBl++; }
                else { d = "ACCEPTED"; balance[x.tag] -= x.fare; credited[x.plaza] += x.fare; accepted++; restatus(x.tag, m); }
                if (is("CREDIT_PLAZA_ON_DECLINE") && !d.equals("ACCEPTED")) credited[x.plaza] += x.fare;
                decision.merge(x.id, d, (a, b) -> a + "+" + b);
            }
            if (m >= T) continue;
            // (2) online plazas sync the list every 10 minutes; a plaza coming back online uploads its queue
            for (int p = 0; p < plazas; p++) {
                if (online[p][m] && m % SYNC == 0) syncVersion[p] = m;
                if (online[p][m] && !queue.get(p).isEmpty()) { for (Txn x : queue.get(p)) upload(x, m + 1, issuerEv, r); queue.get(p).clear(); }
            }
            // (3) lane reads
            if (reads.get(m) != null) for (int[] rd : reads.get(m)) {
                int tag = rd[0], p = rd[1]; readsTotal++;
                if (m - lastSeen[p][tag] < DEDUP && !is("NO_LANE_DEDUP")) { readsDropped++; continue; }
                lastSeen[p][tag] = m;
                boolean listSays = statusAt(tag, syncVersion[p]);
                if (listSays) { cashRefused++; if (!statusAt(tag, m)) staleRefused++; continue; }   // boom stays down: cash
                Txn x = new Txn(); x.id = txns.size(); x.tag = tag; x.plaza = p; x.read = m;
                List<int[]> f = ff.computeIfAbsent((long) p * tags + tag, k -> new ArrayList<>());
                int[] lastFull = f.isEmpty() ? null : f.get(f.size() - 1);
                boolean ret = lastFull != null && m - lastFull[0] < DAY && (lastFull[1] == 0 || is("CHAIN_RETURNS"));
                x.half = ret; x.fare = ret ? FARE[cls[tag]] / 2 : FARE[cls[tag]];
                if (ret) { lastFull[1] = 1; discounts++; if (is("CHAIN_RETURNS")) f.add(new int[]{m, 0}); } else f.add(new int[]{m, 0});
                txns.add(x);
                if (online[p][m]) upload(x, m + 1, issuerEv, r); else queue.get(p).add(x);
            }
        }
    }
    static void upload(Txn x, int arrive, List<List<int[]>> issuerEv, Random r) {
        x.arrivals.add(arrive); issuerEv.get(arrive).add(new int[]{0, x.id, 0});
        if (r.nextInt(25) == 0) { int again = arrive + 1 + r.nextInt(120); x.arrivals.add(again); issuerEv.get(again).add(new int[]{0, x.id, 0}); }   // a retry
    }

    // ---------- truths, recomputed from scratch ----------
    static long fails; static String firstFail = "";
    static void fail(String w) { if (fails++ == 0) firstFail = w; }
    static void checkAll() {
        fails = 0; firstFail = "";
        // 1. every crossing has exactly one lane outcome: a txn, or a cash refusal (counted), never two txns
        Map<Long, Integer> perCrossing = new HashMap<>();
        for (Txn x : txns) perCrossing.merge(((long) x.tag * plazas + x.plaza) * 100_000 + x.read, 1, Integer::sum);
        Map<Long, Integer> byTagPlaza = new HashMap<>();
        for (int[] c : crossings) byTagPlaza.merge((long) c[1] * plazas + c[2], 1, Integer::sum);
        Map<Long, Integer> txByTagPlaza = new HashMap<>();
        for (Txn x : txns) txByTagPlaza.merge((long) x.tag * plazas + x.plaza, 1, Integer::sum);
        long txCount = 0; for (var e : txByTagPlaza.entrySet()) { txCount += e.getValue(); if (e.getValue() > byTagPlaza.getOrDefault(e.getKey(), 0)) fail("more txns than crossings for a tag at a plaza"); }
        if (txCount + cashRefused != crossings.size()) fail("crossings " + crossings.size() + " != txns " + txCount + " + cash " + cashRefused);
        // 2. decisions from the rules, using the final status history; each txn decided once
        long sumFare = 0; long[] plazaTruth = new long[plazas]; long[] debit = new long[tags];
        for (Txn x : txns) {
            String d = decision.get(x.id);
            if (d == null) { fail("txn never decided"); continue; }
            if (d.contains("+")) { fail("txn decided twice: " + d); continue; }
            int first = Collections.min(x.arrivals);
            String want = first - x.read > LATE ? "LATE" : statusAt(x.tag, x.read - GRACE) ? "BLACKLISTED" : "ACCEPTED";
            if (!d.equals(want)) fail("txn " + x.id + " decided " + d + " want " + want);
            if (want.equals("ACCEPTED")) { plazaTruth[x.plaza] += x.fare; debit[x.tag] += x.fare; sumFare += x.fare; }
        }
        // 3. money: plazas credited exactly the accepted fares; balances = start + recharges - accepted debits
        for (int p = 0; p < plazas; p++) if (plazaTruth[p] != credited[p]) fail("plaza " + p + " credited " + credited[p] + " want " + plazaTruth[p]);
        long[] rech = new long[tags]; for (int[] x : recharges) rech[x[1]] += x[2];
        for (int t = 0; t < tags; t++) if (balance[t] != balance0[t] + rech[t] - debit[t]) fail("balance of tag " + t);
        // 4. the status history replayed: blacklisted iff hotlisted or the balance is negative, after every issuer event
        Map<Integer, List<int[]>> evs = new HashMap<>();                  // tag -> {minute, delta, hot}
        for (int[] x : recharges) evs.computeIfAbsent(x[1], k -> new ArrayList<>()).add(new int[]{x[0], x[2], 0});
        for (int[] x : hotlists) evs.computeIfAbsent(x[1], k -> new ArrayList<>()).add(new int[]{x[0], 0, 1});
        for (Txn x : txns) if ("ACCEPTED".equals(decision.get(x.id))) evs.computeIfAbsent(x.tag, k -> new ArrayList<>()).add(new int[]{Collections.min(x.arrivals), -x.fare, 0});
        for (int t = 0; t < tags; t++) {
            List<int[]> e = evs.getOrDefault(t, List.of()); List<int[]> s = new ArrayList<>(e); s.sort(Comparator.comparingInt(a -> a[0]));
            long b = balance0[t]; boolean h = false, prev = false; List<int[]> want = new ArrayList<>();
            for (int i = 0; i < s.size(); i++) {
                b += s.get(i)[1]; h |= s.get(i)[2] == 1;
                if (i + 1 < s.size() && s.get(i + 1)[0] == s.get(i)[0]) continue;   // several events in one minute: the state after the last
                boolean now = h || b < 0; if (now != prev) want.add(new int[]{s.get(i)[0], now ? 1 : 0}); prev = now;
            }
            List<int[]> got = history.get(t); boolean same = got.size() == want.size();
            for (int i = 0; same && i < got.size(); i++) same = got.get(i)[0] == want.get(i)[0] && got.get(i)[1] == want.get(i)[1];
            if (!same) fail("status history of tag " + t);
        }
        // 5. fares: full unless an unused full-fare crossing at the same plaza in the last 24 h
        Map<Long, List<Txn>> seq = new HashMap<>();
        for (Txn x : txns) seq.computeIfAbsent((long) x.plaza * tags + x.tag, k -> new ArrayList<>()).add(x);
        for (List<Txn> l : seq.values()) {
            int lastFull = -1_000_000; boolean used = true;
            for (Txn x : l) {
                boolean half = x.read - lastFull < DAY && !used;
                if (half != x.half || x.fare != (half ? FARE[cls[x.tag]] / 2 : FARE[cls[x.tag]])) fail("fare of txn " + x.id);
                if (half) used = true; else { lastFull = x.read; used = false; }
            }
        }
    }

    static void demo() {
        System.out.println("=== demo: Kumar's car (tag 0, car, starts with Rs 150); plaza 0 is offline from day 2 00:00 to day 5 10:00 ===");
        tags = 1; plazas = 2; days = 6; int T = days * DAY; rnd = new Random(1);
        cls = new int[]{0}; balance0 = new int[]{15_000};
        online = new boolean[plazas][T]; for (boolean[] o : online) Arrays.fill(o, true);
        for (int m = 2 * DAY; m < 5 * DAY + 600; m++) online[0][m] = false;   // plaza 0 offline from day 2 00:00 to day 5 10:00
        crossings = new ArrayList<>(List.of(new int[]{480, 0, 0}, new int[]{1080, 0, 0}, new int[]{DAY + 540, 0, 1}, new int[]{DAY + 545, 0, 0},
                new int[]{DAY + 720, 0, 1}, new int[]{2 * DAY + 600, 0, 0}, new int[]{4 * DAY + 1200, 0, 0}));
        recharges = new ArrayList<>(List.of(new int[]{DAY + 840, 0, 50_000})); hotlists = new ArrayList<>();
        run();
        for (Txn x : txns) System.out.printf("txn %d: plaza %d read day %d %02d:%02d fare Rs %d%s, arrived %s -> %s%n", x.id, x.plaza, x.read / DAY, x.read % DAY / 60, x.read % 60,
                x.fare / 100, x.half ? " (return within 24 h)" : "", x.arrivals.stream().map(a -> "day " + a / DAY + " " + String.format("%02d:%02d", a % DAY / 60, a % 60)).toList(), decision.get(x.id));
        System.out.printf("reads %d (dropped as duplicates %d), cash refusals %d; balance Rs %.2f; status history %s; plaza credits %s%n", readsTotal, readsDropped, cashRefused,
                balance[0] / 100.0, history.get(0).stream().map(h -> "day " + h[0] / DAY + " " + String.format("%02d:%02d", h[0] % DAY / 60, h[0] % 60) + (h[1] == 1 ? " black" : " white")).toList(), Arrays.toString(credited));
        checkAll(); System.out.println("demo checks failed: " + fails + (fails > 0 ? " first: " + firstFail : ""));
    }

    public static void main(String[] a) throws Exception {
        demo();
        String[] bugs = {"NO_LANE_DEDUP", "NO_TXN_DEDUP", "NO_LATE_RULE", "STATUS_AT_ARRIVAL", "NO_GRACE", "CHAIN_RETURNS",
                "DECLINE_ON_LOW_BALANCE", "NO_AUTO_BLACKLIST", "NO_WHITELIST_ON_RECHARGE", "CREDIT_PLAZA_ON_DECLINE"};
        generate(12221, 20_000, 40, 30);
        run(); checkAll();
        long neg = 0, negTags = 0; for (int t = 0; t < tags; t++) if (balance[t] < 0) { neg -= balance[t]; negTags++; }
        long dur = 0; for (boolean[] o : online) for (boolean b : o) if (!b) dur++;
        System.out.println("=== the world: 20,000 tags, 40 plazas, 30 days ===");
        System.out.printf("crossings %,d; raw reads %,d (dropped as duplicates %,d); plaza-minutes offline %,d of %,d (%.2f%%)%n", crossings.size(), readsTotal, readsDropped, dur, (long) plazas * days * DAY, 100.0 * dur / ((long) plazas * days * DAY));
        System.out.printf("lane: txns %,d, cash refusals %,d (of which the tag was already fine again: %,d, a stale list), return fares %,d%n", txns.size(), cashRefused, staleRefused, discounts);
        System.out.printf("issuer: duplicate uploads ignored %,d; accepted %,d, declined late (> 72 h) %,d, declined blacklisted (at read - 30 min) %,d%n", dupArrivals, accepted, declinedLate, declinedBl);
        long rev = Arrays.stream(credited).sum();
        System.out.printf("money: plazas credited Rs %,.2f; tags with a negative balance at the end %,d owing Rs %,.2f (the issuer's risk)%n", rev / 100.0, negTags, neg / 100.0);
        long passBl = txns.stream().filter(x -> statusAt(x.tag, x.read)).count();
        System.out.printf("tags that passed a lane while already blacklisted at the issuer (the list was older): %,d%n", passBl);
        System.out.println("checks failed: " + fails + (fails > 0 ? " first: " + firstFail : ""));
        if (a.length > 0) {
            StringBuilder d = new StringBuilder();
            for (int t = 0; t < tags; t++) d.append("T ").append(t).append(' ').append(cls[t]).append(' ').append(balance0[t]).append(' ').append(balance[t]).append('\n');
            for (int[] x : recharges) d.append("R ").append(x[0]).append(' ').append(x[1]).append(' ').append(x[2]).append('\n');
            for (int[] x : hotlists) d.append("H ").append(x[0]).append(' ').append(x[1]).append('\n');
            for (Txn x : txns) { d.append("X ").append(x.id).append(' ').append(x.tag).append(' ').append(x.plaza).append(' ').append(x.read).append(' ').append(x.fare).append(' ').append(decision.get(x.id)); for (int ar : x.arrivals) d.append(' ').append(ar); d.append('\n'); }
            Files.writeString(Path.of(a[0]), d);
        }
        int caught = 0;
        for (String b : bugs) {
            bug = b; generate(12221, 20_000, 40, 30); run(); checkAll(); bug = ""; if (fails > 0) caught++;
            System.out.printf("bug %-25s failed checks %,6d  first: %s%n", b, fails, firstFail);
        }
        System.out.println("planted bugs caught: " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
=== demo: Kumar's car (tag 0, car, starts with Rs 150); plaza 0 is offline from day 2 00:00 to day 5 10:00 ===
txn 0: plaza 0 read day 0 08:00 fare Rs 100, arrived [day 0 08:01] -> ACCEPTED
txn 1: plaza 0 read day 0 18:00 fare Rs 50 (return within 24 h), arrived [day 0 18:01] -> ACCEPTED
txn 2: plaza 1 read day 1 09:00 fare Rs 100, arrived [day 1 09:01] -> ACCEPTED
txn 3: plaza 0 read day 1 09:05 fare Rs 100, arrived [day 1 09:06] -> ACCEPTED
txn 4: plaza 0 read day 2 10:00 fare Rs 100, arrived [day 5 10:01] -> LATE
txn 5: plaza 0 read day 4 20:00 fare Rs 100, arrived [day 5 10:01] -> ACCEPTED
reads 14 (dropped as duplicates 7), cash refusals 1; balance Rs 200.00; status history [day 1 09:01 black, day 1 14:00 white]; plaza credits [35000, 10000]
demo checks failed: 0
=== the world: 20,000 tags, 40 plazas, 30 days ===
crossings 609,411; raw reads 1,217,733 (dropped as duplicates 608,322); plaza-minutes offline 39,720 of 1,728,000 (2.30%)
lane: txns 546,894, cash refusals 62,517 (of which the tag was already fine again: 412, a stale list), return fares 134,345
issuer: duplicate uploads ignored 21,929; accepted 545,156, declined late (> 72 h) 1,399, declined blacklisted (at read - 30 min) 339
money: plazas credited Rs 61,864,690.00; tags with a negative balance at the end 1,175 owing Rs 129,030.82 (the issuer's risk)
tags that passed a lane while already blacklisted at the issuer (the list was older): 88
checks failed: 0
bug NO_LANE_DEDUP             failed checks 90,204  first: more txns than crossings for a tag at a plaza
bug NO_TXN_DEDUP              failed checks 38,330  first: txn decided twice: ACCEPTED+ACCEPTED
bug NO_LATE_RULE              failed checks  2,548  first: txn 109220 decided ACCEPTED want LATE
bug STATUS_AT_ARRIVAL         failed checks    733  first: txn 2947 decided ACCEPTED want BLACKLISTED
bug NO_GRACE                  failed checks    557  first: txn 2947 decided ACCEPTED want BLACKLISTED
bug CHAIN_RETURNS             failed checks 55,739  first: fare of txn 247584
bug DECLINE_ON_LOW_BALANCE    failed checks 77,075  first: txn 1 decided LOW want ACCEPTED
bug NO_AUTO_BLACKLIST         failed checks  9,555  first: status history of tag 2
bug NO_WHITELIST_ON_RECHARGE  failed checks  9,347  first: status history of tag 2
bug CREDIT_PLAZA_ON_DECLINE   failed checks     40  first: plaza 0 credited 154935000 want 154817000
planted bugs caught: 10 of 10
```

**What the output shows:**
- **The demo car:** two crossings at plaza 0 (Rs 100, then Rs 50 as a return); at day 1 09:00 the third charge takes the balance to −Rs 100 and the tag turns black at 09:01; at 09:05 **plaza 0 still lets it through** (its list is from 09:00), and the issuer accepts because the blacklisting is only 4 minutes old (it pays: balance −Rs 200); at 12:00 plaza 1, with a fresh list, keeps the boom down (the one cash refusal); a recharge at 14:00 turns it white again. Plaza 0 is offline from day 2: the day-2 crossing reaches the issuer on day 5 10:01, more than 72 hours later, and is **declined late**; the day-4 crossing in the same batch is accepted. 14 reads, 7 dropped as repeats.
- **The world:** about half of all reads are repeats (dropped at the lane); 21,929 retried uploads were ignored by `txnId`; 1,399 charges were declined as late (all from plazas offline for days) and 339 as blacklisted; 88 charges passed while the tag was already black at the issuer (the stale-list window, accepted when inside the grace); 412 cash refusals hit tags that had already recharged (the list hadn't caught up).
- **Every check passed,** and every planted bug was caught.

**The independent Python check** (run on the dump of the same world):

```python
# Independent check for System Design Day 122: from the dump (tags, recharges, hotlists, every txn with its uploads), recompute every fare,
# every issuer decision and every final balance with plain dictionaries, minute by minute
import sys, bisect
from collections import defaultdict
FARE = [10000, 16000, 34000]; DAY, GRACE, LATE = 1440, 30, 72 * 60
cls, bal0, balJ, ev, txns = {}, {}, {}, defaultdict(list), []
for ln in open(sys.argv[1]):
    p = ln.split()
    if p[0] == 'T': cls[int(p[1])] = int(p[2]); bal0[int(p[1])] = int(p[3]); balJ[int(p[1])] = int(p[4])
    elif p[0] == 'R': ev[int(p[1])].append(('R', int(p[2]), int(p[3])))
    elif p[0] == 'H': ev[int(p[1])].append(('H', int(p[2]), 0))
    else: txns.append(dict(id=int(p[1]), tag=int(p[2]), plaza=int(p[3]), read=int(p[4]), fare=int(p[5]), dec=p[6], first=min(map(int, p[7:]))))
# fares: walk each (plaza, tag) in read order
bad_fare = 0; last = {}
for x in sorted(txns, key=lambda x: (x['plaza'], x['tag'], x['read'])):
    k = (x['plaza'], x['tag']); full, used = last.get(k, (-10 ** 9, True))
    half = x['read'] - full < DAY and not used
    bad_fare += x['fare'] != (FARE[cls[x['tag']]] // 2 if half else FARE[cls[x['tag']]])
    last[k] = (full, True) if half else (x['read'], False)
for x in txns: ev[x['first']].append(('X', x['tag'], x['id']))
byid = {x['id']: x for x in txns}
bal = dict(bal0); hot = set(); hist_t = defaultdict(list); hist_s = defaultdict(list)    # status changes per tag (minutes, states)
def black_at(t, m):
    i = bisect.bisect_right(hist_t[t], m) - 1
    return i >= 0 and hist_s[t][i]
bad_dec = 0; counts = defaultdict(int)
for m in sorted(ev):
    touched = set()
    for kind, t, v in ev[m]:
        touched.add(t)
        if kind == 'R': bal[t] += v
        elif kind == 'H': hot.add(t)
        else:
            x = byid[v]
            d = 'LATE' if m - x['read'] > LATE else 'BLACKLISTED' if black_at(t, x['read'] - GRACE) else 'ACCEPTED'
            if d == 'ACCEPTED': bal[t] -= x['fare']
            counts[d] += 1; bad_dec += d != x['dec']
    for t in touched:                                   # the state at the end of the minute
        now = t in hot or bal[t] < 0
        if now != (hist_s[t][-1] if hist_s[t] else False): hist_t[t].append(m); hist_s[t].append(now)
bad_bal = sum(bal[t] != balJ[t] for t in bal)
print(f'{len(txns):,} txns: fares differ {bad_fare}, decisions differ {bad_dec} ({", ".join(f"{k} {v:,}" for k, v in sorted(counts.items()))}); {len(bal):,} final balances differ {bad_bal}')
# can it fail? the same replay with no 30-minute grace
miss = 0
for x in txns:
    if x['first'] - x['read'] <= LATE and black_at(x['tag'], x['read']) != black_at(x['tag'], x['read'] - GRACE): miss += 1
print(f'with no grace (status at the read itself), {miss:,} decisions would change')
```

Real output:

```text
546,894 txns: fares differ 0, decisions differ 0 (ACCEPTED 545,156, BLACKLISTED 339, LATE 1,399); 20,000 final balances differ 0
with no grace (status at the read itself), 259 decisions would change
```

## 10. Deep dive: the lane decision and the local list
- **Local first, always:** the lane needs a yes/no in milliseconds, with or without a network. A local hash set of blacklisted tag ids answers in microseconds.
- **Sync deltas, not the whole list:** `changes since version v` keeps each sync small (about 180 KB) and lets an offline plaza catch up in one call when it returns.
- **Stale in both directions:** a stale list lets some black tags through (the issuer's risk, bounded by the grace rule) and keeps some white tags out (412 in the world: annoyed customers who just recharged). Push notifications for **whitelisting** after a recharge (from memory, a common complaint) shorten the second case.
- **Never use a probabilistic filter for the decision:** a Bloom filter's false positive is a customer wrongly stopped; keep the exact set (48 MB is small).
- **Repeat filter per plaza:** 10 minutes covers several antennas and slow traffic; it must be longer than a car's time in the zone and shorter than the fastest genuine return (here at least 2 hours).

## 11. Deep dive: liability, the grace window and late uploads
- **Decide on facts fixed at the crossing,** not on the arrival time: "blacklisted at read − 30 min" gives the same answer whether the charge arrives in a minute or in two days. Using the status at arrival (`STATUS_AT_ARRIVAL`) punishes plazas for being offline and lets tags that were black at the crossing but recharged later slip through.
- **No grace (`NO_GRACE`)** blames plazas for changes they couldn't have seen: 557 failed checks here, each a toll the plaza would wrongly lose.
- **The 72-hour rule** protects customers and issuers from charges weeks later; it moves the cost of a long outage to the plaza, which is the party that can fix its link (a backup SIM, a second ISP).
- **Negative balances are the issuer's choice:** it let the balance run low, so it carries the debt and recovers it at the next recharge. Declining because the balance is low (`DECLINE_ON_LOW_BALANCE`) would make plazas lose tolls for cars they were told to let through: 77,075 failed checks.

## 12. Deep dive: no double charges, at every hop
- **Lane:** one car → one charge, by the 10-minute repeat filter (`NO_LANE_DEDUP` created 90,204 extra charges).
- **Upload:** the outbox keeps a charge until the acquirer acknowledges it; a lost acknowledgement means a retry with the **same** `txnId`.
- **Switch and issuer:** `txnId` is a unique key; a repeat returns the stored decision (`NO_TXN_DEDUP`: 38,330 failed checks, each a double debit).
- **Return fares:** a full fare can be used for **one** half-price return; chaining (`CHAIN_RETURNS`, each half fare starting a new 24-hour window) undercharges: 55,739 failed checks.

## 13. Failures
| Failure | What happens | Defence |
|---|---|---|
| Plaza link down | no syncs, charges queue | outbox on local disk; backup link; alarms after 1 hour |
| Plaza offline > 72 h | old charges declined late | the plaza bears it; fix the link; escalate before 72 h |
| Reader sees a tag 3 times | 3 reads | repeat filter (tag, 10 minutes) |
| Upload acknowledgement lost | retry | same `txnId`; insert-if-absent at the switch and issuer |
| Tag blacklisted just after a sync | passes once or twice | grace window: issuer pays inside 30 minutes |
| Customer recharged, list not updated | wrongly refused | push whitelist changes faster; let the lane query online when the queue allows (from memory) |
| Tag cloned or moved to a bigger vehicle | wrong class charged | camera class check and blacklisting the tag (from memory) |
| Issuer down | charges wait at the switch | queue and retry; decisions are by read time, so delay doesn't change them (until 72 h) |
| Clock wrong at a plaza | wrong read times, wrong late/grace decisions | NTP/GPS time at plazas; reject read times in the future |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `HashMap.computeIfAbsent(key, k -> new ArrayList<>())` | the per-(plaza, tag) full-fare list, created on first use; O(1) average (Backend Day 76) |
| `Map.merge(key, 1, Integer::sum)` | counting charges per crossing and catching a second decision for the same `txnId` (`(a, b) -> a + "+" + b`) |
| `HashSet.add` returning `false` | the issuer's "seen this `txnId` already" test in one call |
| binary search over a `List<int[]>` | "status at minute m": the last change at or before m, O(log changes) |
| `Collections.min(x.arrivals)` | the first upload of a charge, which is when the issuer decided it |
| `Arrays.fill(online[p], true)` | every plaza starts online; outages are then cut out minute by minute |
| `Random(seed)` | the same world every run (Backend Day 119) |
| `String.format("%02d:%02d", …)` | clock times in the demo |

## 15. Common mistakes
1. Checking the bank online before opening the boom (too slow; fails when the link is down).
2. Generating the transaction id at upload time instead of at the lane: every retry becomes a new charge.
3. No repeat filter at the lane: one car, three charges.
4. Deciding with the status at **arrival** time: offline plazas get punished, and decisions change with network delay.
5. No grace window: plazas lose tolls for changes they couldn't have seen.
6. Declining on low balance after the car has already passed.
7. Forgetting to whitelist on recharge (or blacklist on a negative balance).
8. Crediting the plaza for declined charges.
9. Return fares that chain or that use the upload time instead of the read time.
10. A Bloom filter as the blacklist: false positives stop good customers.
11. No upper limit on lateness: charges appearing weeks later.

## 16. Every-corner checklist
- [ ] Three reads of one car in one minute → one charge.
- [ ] Two genuine crossings 2 hours apart → two charges (the second a return).
- [ ] A return using a full fare that was itself a return? Not allowed: only full fares open a window.
- [ ] A retry arriving after the decision → ignored, same decision.
- [ ] A charge arriving exactly 72 h after the read → accepted; one minute later → declined.
- [ ] Blacklisted 29 minutes before the read → accepted (issuer pays); 30 minutes → declined.
- [ ] Recharge and debit in the same minute → the status after both.
- [ ] Hotlisted tag recharged → stays blacklisted.
- [ ] A plaza coming back online uploads its whole outbox, in order.
- [ ] Balances may be negative; the sum of plaza credits equals the sum of accepted fares.

## 17. Interview questions with answers
1. **Why can't the lane ask the bank?** The car is in the read zone for under 2 seconds and the round trip takes 0.5–2 s and fails when the link is down; the lane decides from a local list and charges afterwards.
2. **How do you prevent double charges?** Dedup at every hop: a repeat filter at the lane, one `txnId` per crossing created at the lane, insert-if-absent at the switch and issuer.
3. **What if a plaza is offline for a day?** It keeps working with its last list and queues charges; on reconnect it syncs the list and uploads the queue; charges inside 72 hours are decided normally.
4. **Who pays when a blacklisted tag gets through?** If it was blacklisted less than the grace window before the crossing, the issuer (the plaza couldn't know); otherwise the plaza's acquirer (its list was too old).
5. **Why decide on the read time, not the arrival time?** So the answer doesn't depend on network delay; the read time fixes which facts were knowable.
6. **How is the list kept small?** Only exceptions (blacklisted tags), as deltas since the plaza's version.
7. **Why allow negative balances?** The car has already passed; refusing the charge makes the plaza lose money it was promised. The issuer recovers at the next recharge and blacklists meanwhile.
8. **How does the return discount work offline?** The plaza decides it from its own history, which it always has locally.
9. **What is the scale?** About 12 million crossings a day, 416 a second at peak: modest; correctness and offline operation are the hard parts.
10. **How would you test it?** A simulation with repeats, retries, outages and status changes, checked against truths recomputed from scratch, an independent re-implementation, and planted bugs.

## 18. Scenario-based questions
1. **"Customers complain about two debits for one crossing."** Look for a missing `txnId` dedup (two uploads with new ids) or two plazas' antennas reading the same lane; check the repeat filter's window and scope.
2. **"A plaza's link was down for four days; the acquirer lost lakhs."** The 72-hour rule worked as designed; add a backup link, alarm after an hour offline, and upload over any channel (even a phone hotspot) before 72 hours.
3. **"I recharged but the boom didn't open."** The plaza's list still had the old blacklisting (up to 10 minutes, longer if offline); push whitelist changes immediately, or let the lane do an online check for black tags when it has time.
4. **"Fraud: one tag used on many cars."** Detect impossible journeys (two plazas too far apart in too little time) and class mismatches by camera; hotlist the tag.
5. **"The regulator wants 5-minute list freshness."** Sync every 2–5 minutes (deltas are tiny) and shrink the grace window to match; the issuer's exposure shrinks proportionally.
6. **"Move to barrier-free tolling with cameras and GPS."** Charges become entirely after-the-fact; the late rule, dedup and liability rules matter even more (from memory, that is where many countries are heading).

## 19. Practice tasks and quick revision
**Practice:** [day-122-practice-problems.md](day-122-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Tasks:**
1. Change the sync interval in `TollSim` from 10 to 60 minutes and watch stale passes and wrong refusals grow.
2. Add a backup link that brings every plaza online within 24 hours and count the late declines.
3. Add "impossible journey" detection: the same tag at two plazas 300 km apart within an hour.

**Quick revision:**
- Lane decides locally (300 ms budget), charges later; the list is only the exceptions, synced as deltas.
- Dedup at every hop: lane (tag, 10 min), `txnId` created at the lane, insert-if-absent at the switch and issuer.
- Issuer: late if > 72 h; blacklisted at read − 30 min → declined; else debit, even below zero.
- Blacklisted iff hotlisted or negative; recharge whitelists; decisions use the status history, not "now".
- Return fare: half, once per full fare, within 24 h, decided at the plaza.
- World: 609,411 crossings → 546,894 charges, 21,929 retries ignored, 1,399 late, 339 blacklisted declines, 88 stale passes; 10/10 bugs caught.

