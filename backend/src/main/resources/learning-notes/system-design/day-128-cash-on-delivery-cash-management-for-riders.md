# System Design Day 128: Cash on Delivery for Delivery Riders: Cash-in-Hand Limits, Mid-Shift Deposits, Hub Counts and Shortages, the Bank Pickup, Merchant Payouts on Delivery vs Count vs Bank Credit, UPI at the Door, and a Rider Who Disappears With the Day's Cash (like Delhivery, Ekart, Shadowfax or Amazon's last mile)

**Goal:**
- Design the system end to end. A customer orders with **cash on delivery** (COD: they pay when the parcel arrives). A **rider** (delivery agent) collects the cash at the door, carries it for the rest of the shift, hands it to the **hub cashier** (who counts it), a **cash pickup** van (CIT: cash-in-transit company) takes the hub's cash to the bank the next morning, the bank **credits** the account, and the company pays the **merchant** (the seller) in a daily **payout run** (also called **remittance**).
- Understand the core idea in three parts:
  - **Cash is a liability that moves:** every rupee is always somewhere: in a rider's pocket, in the hub safe, in the van, in the bank. The system's job is a **ledger** that knows where, at every moment, and that the parts always add up (collected = in hand + counted + short).
  - **The payout trigger decides who carries the risk:** paying the merchant when the parcel is delivered is fast for the merchant but means the company pays money it hasn't banked yet; paying on the bank credit is safe for the company but makes merchants wait more than a day.
  - **A limit bounds the worst day:** cash in a rider's hand can be lost, stolen or kept. A cash-in-hand limit bounds that loss, at the price of detours to deposit.
- Know the trade-offs, measured in the lab: no limit vs a ₹10,000 limit; pay on delivery vs on the hub count vs on the bank credit; offering UPI at the door.
- Know the numbers:
  - A national courier with 30 lakh shipments a day, 55% COD, 25% of COD paid by UPI at the door: **12.4 lakh cash payments a day, ₹111 crore of cash a day**, about ₹7,400 per rider per day.
  - Little's law: **₹139 crore** of cash is out of the bank at any moment (₹111 crore a day × 1.25 days); paying on delivery means about **₹84 crore** paid to merchants but not yet banked; paying on the bank credit makes merchants wait about **1.35 days** (₹200 crore of their money).
  - In the lab (30 riders, 14 days, 5,866 delivered COD orders worth ₹1.05 crore): a ₹10,000 limit cut the money lost with one disappearing rider from **₹28,800 to ₹9,170** and the biggest pocket from **₹48,880 to ₹10,000**, at a cost of **945 detours** and **8,793 overtime minutes**; offering UPI cut the detours by 38% (583) and the overtime by half (4,205 minutes) and cut the loss to ₹6,530. Paying on the bank credit made the paid-but-not-banked money **₹0** but merchants waited **28.5 hours** on average instead of **6.0**.
- Ready for: "Design COD cash management for a courier", "How do you know where every rupee is?", "When should the merchant be paid?", "How do you limit fraud by riders?", "What happens when the counted cash doesn't match?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real courier data was used.** The rules are **my own lab rules**, a simplification of Indian last-mile practice as I remember it (from memory, not checked against any company's documents): a cash-in-hand limit of ₹10,000 checked **before** taking more cash, a 40-minute detour to deposit (counted at the halfway point), the final count at the hub 30 minutes after the last stop, a cash pickup at 10:00 that takes everything counted by then, the bank credit at 16:00 the same day, a payout run at 18:00 daily, UPI money treated as banked at once, and a loss written off and paid to merchants 3 days later. The estimates' inputs (shipments, COD share, UPI share) are assumptions, stated in the program.
- `CodEst` and `CodSim` print the same output every run: the same md5 on 6 runs (`c440d5b6` and `23bd9770`). The pasted outputs are a 7th run.
- **The simulation (`CodSim`), with its checks:** a tiny world (1 rider, 1 day, 9 stops, a ₹3,000 limit, every event printed) and a full world (30 riders, 14 days, 20–36 stops a rider-day: 11,565 orders, 6,936 COD, 5,866 COD delivered; 3 riders sometimes keep ₹100–₹600 back; rider 5 disappears with his cash at the end of day 7). The same orders run under 4 policies.
  - **An independent ledger** replays the event log with its own state (its own cash per rider, its own list of uncounted orders, its own bank rule and payout rule) and checks:
    - every delivered COD order is collected exactly once, with its amount, by its rider, by UPI exactly when UPI was offered and the customer was willing; failed and prepaid orders are never collected
    - after every collection, cash in hand ≤ the limit (one order above the limit is allowed only with an empty hand)
    - every count equals the ledger's cash in hand (counted + short), and lists exactly the ledger's uncounted orders; a disappearance takes exactly that cash
    - every rider-day ends with one final count (or the disappearance)
    - every bank pickup equals the sum of the counts made up to 10:00 that day and not picked up before
    - every delivered COD order is paid to its merchant **exactly once**, with its amount, at 18:00, at **the first run at or after its trigger** (delivery, count, bank credit, or the write-off), computed by the ledger itself; nothing else is ever paid
  - **0 failed checks** in 154,133 for the 4 policies. **11 planted bugs** must each fail a check, and all 11 do.
- **An independent check:** `xcheck.py` reads the dumped world and re-runs all 4 policies in plain Python, with formulas where Java uses loops (the credit day and the first payout run are computed directly). It compares every payout time and the whole metrics row: **0 of 23,464 payout times differ, 0 of 4 rows differ**. A test of the test moves 100 random payouts one day later in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - My first ledger check "every rider-day ends with a final count" used a muddled day formula and failed 3 times on correct runs; I replaced it with a simple count per rider (14 finals each). The simulation didn't change.
  - My first tiny world had a ₹3,940 order with a ₹3,000 limit: the ledger correctly flagged a pocket above the limit. I made the rule explicit (one order above the limit only with an empty hand) in both the ledger and this text.
  - My first detour counted the deposit at the same minute as the next collection; I moved the count to the middle of the 40-minute detour. These three changes came before the Python check, which agreed on its first run.
  - **A weak ledger, found by reading the bug table:** `REMIT_FAILED` first failed only 8 checks, because my ledger crashed (a missing collection time) on the first failed order it found paid, and the crash ended the replay. The ledger now refuses such a payout as a failed check and keeps going (4,280 failed checks, 0 crashed replays). The simulation and the numbers above didn't change.

---

## 1. The problem
A courier delivers parcels for many merchants. Many customers in India still choose **cash on delivery** (from memory: COD has been roughly half of e-commerce orders, more in smaller towns). The courier collects the money for the merchant and must pay it to them. Between the door and the merchant's bank account, the cash passes through many hands, and every hand is a risk: a rider can lose it, keep some, or disappear; a hub can miscount; a merchant can be paid twice or not at all.

**Real-life analogy:** a temple's hundi (offering box) collections. Volunteers carry the boxes to a counting hall, the counting is done in front of witnesses and written in a register, the money goes to the bank the next day, and only then is it spent. The temple never spends money that is still in a box.

## 2. Key definitions
- **COD (cash on delivery):** the customer pays when the parcel arrives, in cash or (increasingly) by UPI at the door.
- **Rider:** the delivery agent; carries the day's cash until it is counted.
- **Cash in hand:** cash collected by a rider and not yet counted at the hub.
- **Cash-in-hand limit:** the most cash a rider may carry; above it, the rider must deposit before collecting more.
- **Detour:** the trip from the route to the hub (or a deposit point) and back.
- **Count (hub deposit):** the hub cashier counts the rider's cash and records it against the rider's orders; the difference is a **shortage** (or an excess).
- **CIT (cash-in-transit):** the armoured van company that takes a hub's cash to the bank.
- **Credit:** the bank adds the deposited cash to the company's account.
- **Payout run / remittance:** the batch job that pays merchants what they are owed.
- **Trigger:** the event that makes an order payable: delivery, count, or credit.
- **Exposure (paid but not banked):** money already paid to merchants that hasn't reached the company's bank account.
- **Write-off:** accepting a loss in the books (and paying the merchant from the company's own money).
- **Reconciliation:** matching two records of the same money (collected vs counted, counted vs banked).

## 3. Step 1: requirements
**Functional:**
- Record each delivery attempt and each payment (cash or UPI) against the order, with the amount due printed on the label (no "about").
- Know each rider's cash in hand at every moment; stop assigning COD collections when it would pass the limit; tell the rider to deposit.
- Hub counts: record cash counted per rider against the exact orders; record shortages and excesses; recover shortages from the rider's payout (by policy).
- Track hub cash through pickup and bank credit; reconcile the bank statement against the pickups.
- Pay merchants daily for orders whose trigger has happened; never twice, never for a failed or returned order.
- Handle losses (theft, a disappearing rider): freeze, investigate, write off, still pay the merchant.

**Non-functional:**
- **Correct money above everything:** every rupee in exactly one place; every payout exactly once; an audit trail that survives disputes years later.
- **Works with a bad network:** a rider's app must record a collection offline and sync later (from memory: last-mile networks are patchy), without ever creating a payment twice.
- **Small traffic, big money:** about 1,100 events a second at peak nationally; the hard part is correctness, not scale.

## 4. Step 2: estimates
```java
public class CodEst {   // back-of-envelope numbers for a national courier's cash on delivery (all inputs are assumptions, stated)
    public static void main(String[] a) {
        long shipments = 3_000_000; double codShare = 0.55, avgCod = 900, upiAtDoor = 0.25, riders = 150_000, hubs = 4_000;
        double codOrders = shipments * codShare, cashOrders = codOrders * (1 - upiAtDoor), cashPerDay = cashOrders * avgCod;
        System.out.printf("COD orders a day: %,.0f; paid in cash: %,.0f; cash a day: Rs %,.0f crore%n", codOrders, cashOrders, cashPerDay / 1e7);
        System.out.printf("cash per rider per day: Rs %,.0f; per hub per day: Rs %,.0f lakh%n", cashPerDay / riders, cashPerDay / hubs / 1e5);
        double daysToBank = 1.25;                         // collected during the day, counted at night, picked up and credited the next day
        System.out.printf("Little's law, cash not yet in the bank: Rs %,.0f crore (rate %,.0f crore/day x %.2f days)%n", cashPerDay * daysToBank / 1e7, cashPerDay / 1e7, daysToBank);
        double payAfterDelivery = 0.5, payAfterCredit = 1.35;   // next 18:00 run after delivery (half a day on average) vs after the 16:00 credit
        System.out.printf("pay on delivery: paid %.2f days before the cash is banked, so about Rs %,.0f crore paid out but not yet banked%n", daysToBank - payAfterDelivery, cashPerDay * (daysToBank - payAfterDelivery) / 1e7);
        System.out.printf("pay on bank credit: merchants wait about %.2f days, so Rs %,.0f crore of merchants' money is waiting%n", payAfterCredit, codOrders * avgCod * payAfterCredit / 1e7);
        double events = shipments * 8, peak = 4;          // about 8 scans per shipment, peak hour 4x the average
        System.out.printf("tracking and cash events: %,.0f a day = %,.0f a second, peak %,.0f a second%n", events, events / 86400, events / 86400 * peak);
        System.out.printf("event storage: %,.0f GB a day at 500 bytes each; 7 years: %,.0f TB%n", events * 500 / 1e9, events * 500 * 365 * 7 / 1e12);
        double limit = 10_000, perRiderCash = cashPerDay / riders;
        System.out.printf("with a Rs %,.0f limit, an average rider deposits about %.1f times a shift (%,.0f / %,.0f, rounded up)%n", limit, Math.ceil(perRiderCash / limit), perRiderCash, limit);
        double counterSec = 90, depositsPerHub = riders / hubs * Math.ceil(perRiderCash / limit);
        System.out.printf("hub counter: %.0f deposits a day per hub x %.0f s = %.1f cashier-hours%n", depositsPerHub, counterSec, depositsPerHub * counterSec / 3600);
    }
}
```

Real output (JDK 21):

```text
COD orders a day: 1,650,000; paid in cash: 1,237,500; cash a day: Rs 111 crore
cash per rider per day: Rs 7,425; per hub per day: Rs 3 lakh
Little's law, cash not yet in the bank: Rs 139 crore (rate 111 crore/day x 1.25 days)
pay on delivery: paid 0.75 days before the cash is banked, so about Rs 84 crore paid out but not yet banked
pay on bank credit: merchants wait about 1.35 days, so Rs 200 crore of merchants' money is waiting
tracking and cash events: 24,000,000 a day = 278 a second, peak 1,111 a second
event storage: 12 GB a day at 500 bytes each; 7 years: 31 TB
with a Rs 10,000 limit, an average rider deposits about 1.0 times a shift (7,425 / 10,000, rounded up)
hub counter: 38 deposits a day per hub x 90 s = 0.9 cashier-hours
```

- **The rate is small:** 278 events a second on average is one modest database's work; even at peak it is easy. Storage (12 GB a day) is also small.
- **The money is big:** ₹111 crore a day in cash, ₹139 crore outside the bank at any moment. A 0.1% leak is ₹11 lakh a day.
- **Little's law decides the trade-off:** money outside the bank = cash rate × time to bank. Shorten the time (more pickups, UPI at the door) or bound each pocket (limits).
- **A ₹10,000 limit is about one deposit a shift** for the average rider; riders with big-ticket areas deposit more often.

## 5. Step 3: the API
- `POST /attempts {orderId, riderId, outcome: DELIVERED|FAILED, payment: {mode: CASH|UPI, amount, upiRef?}, clientEventId, at}` → `200 {cashInHand, mustDeposit}`; idempotent on `clientEventId` (the app retries after a bad network).
- `GET /riders/{id}/cash` → `{cashInHand, limit, uncountedOrders: [...]}`.
- `POST /hubs/{hub}/counts {riderId, countedAmount, denominations, orderIds, cashierId}` → `{expected, counted, shortage}`; the server computes `expected` from its own ledger, never trusts the app.
- `POST /hubs/{hub}/pickups {sealedBagIds, amount, citVendor}` and `POST /bank/credits` (from the bank statement file).
- `POST /payout-runs {runDate}` → creates payouts for every order whose trigger is before the cut-off; idempotent per `runDate`.
- `POST /losses {riderId, at, reason}` → freezes the rider's uncounted orders, opens a case.

## 6. Step 4: the data model
- **`orders`** (id, merchant, amountDue, codFlag, status).
- **`cash_ledger`** (append-only): `(entryId, orderId?, account, debit, credit, at, refType, refId)`; accounts like `rider:17`, `hub:CHN-04`, `in_transit:CIT`, `bank`, `shortage:rider:17`, `loss`. Every movement is **two entries** that sum to zero (double entry): collect = rider +₹900 / customer-receivable −₹900; count = hub +₹890, shortage +₹10, rider −₹900.
- **`counts`** (countId, rider, hub, expected, counted, cashier, orderIds[]); **`pickups`**, **`bank_credits`** with references to each other.
- **`payouts`** (payoutId, merchant, runDate, orderIds[], amount) with a **unique key on `orderId`** in `payout_lines`, so an order can never be paid twice (the database refuses the second insert).
- **Cash in hand** is a projection of the ledger (sum of the rider's account), also kept in a fast store for the "may I collect?" check.

## 7. Step 5: the high-level design
1. **Rider app → Attempts service:** records the attempt and payment (offline queue, idempotent ids). It writes ledger entries and updates the rider's cash in hand; if the next COD stop would pass the limit, it returns `mustDeposit` and the dispatcher stops assigning COD stops.
2. **UPI at the door:** the app shows a dynamic QR for the exact amount; the payment gateway's callback confirms it (the money goes straight to the company's account, so it is "banked" at once).
3. **Hub service:** the cashier counts; expected comes from the ledger; shortage entries go to the rider's account; sealed bags are handed to the CIT van with a manifest.
4. **Bank reconciliation:** the bank's statement file is matched against pickups (amount, bag ids); mismatches open cases.
5. **Payout service:** at 18:00 it selects orders whose trigger happened before the cut-off and not yet paid; writes payout lines (unique per order); sends the bank transfer file.
6. **Risk service:** limits per rider (by tenure, history, area), alerts on riders who don't deposit, loss cases.

## 8. Deep dive: the rules
- **The limit is checked before taking cash:** if `inHand + amount > limit` and the hand isn't empty, deposit first. (Checking `inHand > limit` after the fact lets the pocket pass the limit by one order: the planted bug `LIMIT_AFTER_ADD` failed 1,224 checks.)
- **A single order above the limit** is allowed only with an empty hand (otherwise it could never be delivered); a real design would prefer UPI or a supervisor for it.
- **The count is the truth:** the rider says nothing about the amount; the ledger says what is expected, the cashier says what is there; the difference is a shortage on the rider's account.
- **The bank rule:** a pickup at 10:00 takes everything counted by then; the credit comes at 16:00. A count at 22:00 is credited the next day at 16:00; a count at 09:30 the same day.
- **The payout rule:** each run at 18:00 pays every order whose trigger is at or before 18:00 and that wasn't paid. Trigger = delivery (pay on delivery), the count (pay on count), or the credit (pay on bank credit); a lost order's trigger is the write-off, 3 days after the loss; UPI orders are always payable at once.

## 9. The simulation: a tiny world, the full world, eleven planted bugs
```java
import java.io.*; import java.nio.charset.StandardCharsets; import java.util.*;

public class CodSim {   // cash on delivery: riders, limits, hub counts, the bank, merchant payouts; java CodSim [dumpfile]
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final int DAY = 1440, START = 540, RUN = 1080, PICKUP = 600, CREDIT = 960, DETOUR = 40, BACK = 30, WRITE_OFF = 3 * DAY, SHIFT_END = 1260;

    static final class Order { int id, rider, day, merchant, amount, travel; boolean cod, delivered, upiWilling;
        int collectT = -1, hubT = -1, bankT = -1, remitT = -1, dep = -1; boolean upi, lost; }
    static final class World { int riders, days, absRider = -1, absDay = -1; List<List<Order>> route = new ArrayList<>(); int[] shortDraw; List<Order> all = new ArrayList<>(); }
    static World world(long seed, int riders, int days, int lo, int hi) {
        Random r = new Random(seed); World w = new World(); w.riders = riders; w.days = days; w.shortDraw = new int[riders * days];
        for (int d = 0; d < days; d++) for (int k = 0; k < riders; k++) {
            List<Order> l = new ArrayList<>(); int n = lo + r.nextInt(hi - lo + 1);
            for (int i = 0; i < n; i++) { Order o = new Order(); o.id = w.all.size(); o.rider = k; o.day = d; o.merchant = r.nextInt(20);
                o.cod = r.nextDouble() < 0.6; o.amount = o.cod ? 200 + (int) (Math.pow(r.nextDouble(), 2) * 4800) / 10 * 10 : 0;
                o.delivered = r.nextDouble() < 0.85; o.upiWilling = r.nextDouble() < 0.3; o.travel = 12 + r.nextInt(15); l.add(o); w.all.add(o); }
            w.route.add(l);
            if (k % 10 == 3 && r.nextDouble() < 0.3) w.shortDraw[d * riders + k] = 100 * (1 + r.nextInt(6));   // 3 riders in 30 sometimes keep some back
        }
        if (days > 7 && riders > 5) { w.absRider = 5; w.absDay = 7; }
        return w;
    }
    record Policy(String name, int limit, boolean upi, char trigger) {}                    // trigger: D = delivery, H = hub count, B = bank credit
    static final class Ev { final String kind; final int t, rider, order, amount, extra; final List<Integer> ids;
        Ev(String k, int t, int rider, int order, int amount, int extra, List<Integer> ids) { kind = k; this.t = t; this.rider = rider; this.order = order; this.amount = amount; this.extra = extra; this.ids = ids; }
        public String toString() { return String.format("d%d %02d:%02d  %-8s %s", t / DAY, t % DAY / 60, t % 60, kind,
            switch (kind) { case "COLLECT" -> "R" + rider + " #" + order + " Rs " + amount + (extra == 1 ? " by UPI" : " cash");
                            case "FAIL", "PREPAID" -> "R" + rider + " #" + order;
                            case "DEPOSIT", "FINAL" -> "R" + rider + " counted Rs " + amount + (extra > 0 ? ", short Rs " + extra : "") + ", orders " + ids;
                            case "ABSCOND" -> "R" + rider + " gone with Rs " + amount + ", orders " + ids;
                            case "PICKUP" -> "bank pickup Rs " + amount + " from " + extra + " deposits";
                            default -> "#" + order + " Rs " + amount + " to merchant " + extra; }); } }
    static final class Result { List<Ev> ev = new ArrayList<>(); List<Order> orders; long[] m = new long[12]; }
    static Order[] copy(World w) { Order[] c = new Order[w.all.size()]; for (Order o : w.all) { Order x = new Order(); x.id = o.id; x.rider = o.rider; x.day = o.day; x.merchant = o.merchant;
        x.amount = o.amount; x.travel = o.travel; x.cod = o.cod; x.delivered = o.delivered; x.upiWilling = o.upiWilling; c[o.id] = x; } return c; }

    static Result run(World w, Policy p) {
        Result res = new Result(); Order[] os = copy(w); res.orders = Arrays.asList(os);
        int[] carry = new int[w.riders]; List<List<Order>> carryOpen = new ArrayList<>(); for (int k = 0; k < w.riders; k++) carryOpen.add(new ArrayList<>());
        List<int[]> deps = new ArrayList<>(); List<List<Order>> depOrders = new ArrayList<>();       // deposit: {time, counted}
        long peak = 0, detours = 0, overtime = 0, shorts = 0, loss = 0;
        for (int d = 0; d < w.days; d++) for (int k = 0; k < w.riders; k++) {
            int t = d * DAY + START, inHand = carry[k]; List<Order> open = carryOpen.get(k);
            for (Order w0 : w.route.get(d * w.riders + k)) { Order o = os[w0.id]; t += o.travel;
                if (!o.delivered) { res.ev.add(new Ev("FAIL", t, k, o.id, 0, 0, null));
                    if (bug("FAILED_COLLECTS") && o.cod) { inHand += o.amount; open.add(o); res.ev.add(new Ev("COLLECT", t, k, o.id, o.amount, 0, null)); } continue; }
                if (!o.cod) { res.ev.add(new Ev("PREPAID", t, k, o.id, 0, 0, null)); continue; }
                if (p.upi() && o.upiWilling) { o.upi = true; o.collectT = t; o.hubT = t; o.bankT = t; res.ev.add(new Ev("COLLECT", t, k, o.id, o.amount, 1, null));
                    if (bug("UPI_INTO_HAND")) inHand += o.amount; continue; }
                boolean over = bug("LIMIT_AFTER_ADD") ? inHand > p.limit() : inHand + o.amount > p.limit();
                if (p.limit() > 0 && over && inHand > 0) { int ht = t + DETOUR / 2; t += DETOUR; detours++; deps.add(new int[]{ht, inHand}); depOrders.add(new ArrayList<>(open));
                    res.ev.add(new Ev("DEPOSIT", ht, k, -1, inHand, 0, ids(open))); for (Order x : open) x.hubT = ht; inHand = 0; open.clear(); }
                inHand += o.amount; open.add(o); o.collectT = t; peak = Math.max(peak, inHand); res.ev.add(new Ev("COLLECT", t, k, o.id, o.amount, 0, null));
            }
            t += BACK; overtime += Math.max(0, t - (d * DAY + SHIFT_END));
            if (d == w.absDay && k == w.absRider) { res.ev.add(new Ev("ABSCOND", t, k, -1, inHand, 0, ids(open))); loss += inHand;
                for (Order x : open) { x.lost = true; x.hubT = t; } inHand = 0; open.clear(); }
            else if (bug("FINAL_SKIPPED_WHEN_SMALL") && inHand > 0 && inHand < 500) { carry[k] = inHand; continue; }
            else { int sh = Math.min(w.shortDraw[d * w.riders + k], inHand); shorts += sh; deps.add(new int[]{t, inHand - sh}); depOrders.add(new ArrayList<>(open));
                res.ev.add(new Ev("FINAL", t, k, -1, inHand - sh, bug("SHORT_NOT_LOGGED") ? 0 : sh, ids(open))); for (Order x : open) x.hubT = t; inHand = 0; open.clear(); }
            carry[k] = inHand;
        }
        int lastRun = (w.days + 5) * DAY + RUN;
        boolean[] picked = new boolean[deps.size()];
        for (int D = 0; D * DAY + PICKUP < lastRun; D++) { int pt = D * DAY + PICKUP; long sum = 0; int n = 0, newest = -1;
            for (int i = 0; i < deps.size(); i++) if (!picked[i] && deps.get(i)[0] <= pt && (newest < 0 || deps.get(i)[0] >= deps.get(newest)[0])) newest = i;
            for (int i = 0; i < deps.size(); i++) if (!picked[i] && deps.get(i)[0] <= pt) { if (bug("PICKUP_LEAVES_ONE") && i == newest) continue;
                picked[i] = true; sum += deps.get(i)[1]; n++; for (Order x : depOrders.get(i)) x.bankT = D * DAY + CREDIT; }
            if (n > 0) res.ev.add(new Ev("PICKUP", pt, -1, -1, (int) sum, n, null));
        }
        long maxExposure = 0, waitSum = 0, runs = 0;
        for (int R = RUN; R <= lastRun; R += DAY) {
            long waiting = 0; for (Order o : os) if (o.cod && o.delivered && o.collectT >= 0 && o.collectT <= R && o.remitT < 0) waiting += o.amount; waitSum += waiting; runs++;
            for (Order o : os) {
                boolean failed = !o.delivered && o.cod && bug("REMIT_FAILED");
                if (!(o.cod && o.delivered) && !failed) continue;
                if (o.remitT >= 0) { if (bug("DOUBLE_REMIT") && o.amount >= 4500 && o.remitT == R - DAY) res.ev.add(new Ev("REMIT", R, -1, o.id, o.amount, o.merchant, null)); continue; }
                int trig = trigger(o, p, failed); if (trig < 0) continue;
                if (bug("NEXT_RUN") ? trig <= R - DAY : trig <= R) { o.remitT = R; res.ev.add(new Ev("REMIT", R, -1, o.id, o.amount, o.merchant, null)); }
            }
            long exp = 0; for (Order o : os) if (o.remitT >= 0 && o.remitT <= R && o.cod && o.delivered && !o.lost && (o.bankT < 0 || o.bankT > R)) exp += o.amount;
            maxExposure = Math.max(maxExposure, exp);
        }
        List<Long> delays = new ArrayList<>(); for (Order o : os) if (o.cod && o.delivered && o.remitT >= 0) delays.add((long) (o.remitT - o.collectT)); Collections.sort(delays);
        long sum = 0; for (long x : delays) sum += x;
        res.m = new long[]{delays.size(), delays.isEmpty() ? 0 : sum * 10 / delays.size() / 60, delays.isEmpty() ? 0 : delays.get((int) Math.ceil(0.9 * delays.size()) - 1) * 10 / 60,
            maxExposure, waitSum / Math.max(1, runs), peak, detours, overtime, shorts, loss};
        return res;
    }
    static int trigger(Order o, Policy p, boolean failed) {
        if (failed) return o.day * DAY + START;
        if (p.trigger() == 'D' || bug("REMIT_AT_DELIVERY")) return o.collectT;
        if (o.lost) return bug("NO_WRITE_OFF") ? -1 : o.hubT + WRITE_OFF;
        return p.trigger() == 'H' ? o.hubT : o.bankT;
    }
    static List<Integer> ids(List<Order> l) { List<Integer> r = new ArrayList<>(); for (Order o : l) r.add(o.id); return r; }

    // ---------- the independent ledger: replays the event log with its own state and rules ----------
    static long checks, failed;
    static void ok(boolean c) { checks++; if (!c) failed++; }
    static void ledger(World w, Policy p, List<Ev> ev) {
        Map<Integer, Order> byId = new HashMap<>(); for (Order o : w.all) byId.put(o.id, o);
        int[] hand = new int[w.riders]; List<List<Integer>> open = new ArrayList<>(); for (int k = 0; k < w.riders; k++) open.add(new ArrayList<>());
        Set<Integer> collected = new HashSet<>(), remitted = new HashSet<>(), lost = new HashSet<>(); Map<Integer, Integer> collectT = new HashMap<>(), hubT = new HashMap<>();
        Map<Long, Integer> finals = new HashMap<>(); List<int[]> deposits = new ArrayList<>(); Map<Integer, Integer> depOf = new HashMap<>();
        for (Ev e : ev) switch (e.kind) {
            case "COLLECT" -> { Order o = byId.get(e.order); ok(o.cod && o.delivered && collected.add(o.id) && e.amount == o.amount && o.rider == e.rider);
                boolean upi = p.upi() && o.upiWilling; ok((e.extra == 1) == upi); collectT.put(o.id, e.t);
                if (upi) hubT.put(o.id, e.t); else { hand[e.rider] += e.amount; open.get(e.rider).add(o.id); if (p.limit() > 0) ok(hand[e.rider] <= p.limit() || hand[e.rider] == e.amount); } }   // one order above the limit only with an empty hand
            case "DEPOSIT", "FINAL" -> { ok(e.amount + e.extra == hand[e.rider] && e.ids.equals(open.get(e.rider)) && e.amount >= 0);
                deposits.add(new int[]{e.t, e.amount}); for (int id : e.ids) { hubT.put(id, e.t); depOf.put(id, deposits.size() - 1); }
                hand[e.rider] = 0; open.get(e.rider).clear(); if (e.kind.equals("FINAL")) finals.merge((long) e.rider, 1, Integer::sum); }
            case "ABSCOND" -> { ok(e.amount == hand[e.rider] && e.ids.equals(open.get(e.rider)) && e.rider == w.absRider);
                for (int id : e.ids) { lost.add(id); hubT.put(id, e.t); } hand[e.rider] = 0; open.get(e.rider).clear(); finals.merge((long) e.rider, 1, Integer::sum); }
            default -> {}
        }
        for (int k = 0; k < w.riders; k++) ok(finals.getOrDefault((long) k, 0) == w.days);      // every rider-day ends with one final count (or the loss)
        for (Order o : w.all) if (o.cod && o.delivered) ok(collected.contains(o.id));
        // the bank, by its own rule: a pickup at 10:00 takes every deposit counted at or before it, credited at 16:00
        Map<Integer, Long> expectPickup = new TreeMap<>(); for (int[] dp : deposits) { int D = dp[0] % DAY <= PICKUP ? dp[0] / DAY : dp[0] / DAY + 1; expectPickup.merge(D, (long) dp[1], Long::sum); }
        Map<Integer, Long> gotPickup = new TreeMap<>(); for (Ev e : ev) if (e.kind.equals("PICKUP")) gotPickup.put(e.t / DAY, (long) e.amount);
        ok(expectPickup.equals(gotPickup));
        for (Ev e : ev) if (e.kind.equals("REMIT")) { Order o = byId.get(e.order); if (!(o.cod && o.delivered)) { ok(false); continue; }   // never pay a failed or prepaid order
            ok(remitted.add(o.id) && e.amount == o.amount && e.t % DAY == RUN);
            int trig; if (p.trigger() == 'D') trig = collectT.get(o.id); else if (lost.contains(o.id)) trig = hubT.get(o.id) + WRITE_OFF;
            else if (p.trigger() == 'H' || (p.upi() && o.upiWilling)) trig = hubT.get(o.id);
            else { int dt = deposits.get(depOf.get(o.id))[0]; trig = (dt % DAY <= PICKUP ? dt / DAY : dt / DAY + 1) * DAY + CREDIT; }
            int first = trig % DAY <= RUN ? trig / DAY * DAY + RUN : (trig / DAY + 1) * DAY + RUN; ok(e.t == first); }
        for (Order o : w.all) if (o.cod && o.delivered) ok(remitted.contains(o.id));
    }

    static final Policy[] POLICIES = { new Policy("NO_LIMIT_PAY_ON_DELIVERY", 0, false, 'D'), new Policy("NO_LIMIT_PAY_ON_BANK", 0, false, 'B'),
        new Policy("LIMIT_PAY_ON_HUB", 10_000, false, 'H'), new Policy("LIMIT_UPI_PAY_ON_HUB", 10_000, true, 'H') };
    static String rupees(long x) { return String.format("%,d", x); }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1. A tiny world: 1 rider, 1 day, 9 stops, limit Rs 3,000, UPI offered, paid on the hub count ==");
        World tiny = world(5, 1, 1, 9, 9); Policy tp = new Policy("TINY", 3_000, true, 'H'); Result tr = run(tiny, tp);
        List<Ev> sorted = new ArrayList<>(tr.ev); sorted.sort(Comparator.comparingInt(e -> e.t)); for (Ev e : sorted) System.out.println("  " + e);
        checks = failed = 0; ledger(tiny, tp, tr.ev); System.out.println("ledger: " + failed + " failed checks of " + checks);

        System.out.println("\n== 2. The full world: 30 riders, 14 days, 20-36 stops a rider-day; the same orders under 4 policies ==");
        World w = world(12821, 30, 14, 20, 36); long cod = w.all.stream().filter(o -> o.cod).count(), del = w.all.stream().filter(o -> o.cod && o.delivered).count();
        System.out.printf("orders %,d; COD %,d; COD delivered %,d (Rs %s); rider-days %d%n", w.all.size(), cod, del, rupees(w.all.stream().filter(o -> o.cod && o.delivered).mapToLong(o -> o.amount).sum()), w.riders * w.days);
        System.out.println("policy                     paid  mean h  p90 h  max paid-not-banked  avg waiting  peak in hand  detours  overtime min  short  lost");
        long totalChecks = 0, totalFailed = 0; List<Result> rs = new ArrayList<>();
        for (Policy p : POLICIES) { Result r = run(w, p); rs.add(r); long[] m = r.m;
            System.out.printf("%-26s %,6d %5d.%d %4d.%d %20s %12s %13s %8d %13d %6s %5s%n", p.name(), m[0], m[1] / 10, m[1] % 10, m[2] / 10, m[2] % 10, rupees(m[3]), rupees(m[4]), rupees(m[5]), m[6], m[7], rupees(m[8]), rupees(m[9]));
            checks = failed = 0; ledger(w, p, r.ev); totalChecks += checks; totalFailed += failed; }
        System.out.printf("ledger: %d failed checks of %,d (4 policies)%n", totalFailed, totalChecks);

        System.out.println("\n== 3. Planted bugs (each run on all 4 policies; caught = some ledger check fails) ==");
        String[] bugs = {"FAILED_COLLECTS", "UPI_INTO_HAND", "LIMIT_AFTER_ADD", "SHORT_NOT_LOGGED", "FINAL_SKIPPED_WHEN_SMALL", "PICKUP_LEAVES_ONE", "REMIT_FAILED", "DOUBLE_REMIT", "REMIT_AT_DELIVERY", "NEXT_RUN", "NO_WRITE_OFF"};
        int caught = 0, crashes = 0;
        for (String b : bugs) { BUG = b; long f = 0; for (Policy p : POLICIES) { checks = failed = 0; try { ledger(w, p, run(w, p).ev); } catch (RuntimeException e) { failed++; crashes++; } f += failed; }
            BUG = ""; caught += f > 0 ? 1 : 0; System.out.printf("  %-25s failed checks %,d%n", b, f); }
        System.out.println("caught " + caught + " of " + bugs.length + " (ledger replays stopped by an exception: " + crashes + ")");
        if (args.length > 0) try (PrintWriter pw = new PrintWriter(args[0], StandardCharsets.UTF_8)) {
            pw.println("W " + w.riders + " " + w.days + " " + w.absRider + " " + w.absDay); for (int x : w.shortDraw) pw.print(x + " "); pw.println();
            for (Order o : w.all) pw.println("O " + o.id + " " + o.rider + " " + o.day + " " + o.merchant + " " + o.amount + " " + o.travel + " " + (o.cod ? 1 : 0) + " " + (o.delivered ? 1 : 0) + " " + (o.upiWilling ? 1 : 0));
            for (int i = 0; i < POLICIES.length; i++) { Policy p = POLICIES[i]; pw.println("P " + p.name() + " " + p.limit() + " " + p.upi() + " " + p.trigger() + " " + Arrays.toString(rs.get(i).m).replace(" ", ""));
                for (Order o : rs.get(i).orders) if (o.remitT >= 0) pw.println("R " + o.id + " " + o.remitT); }
        }
    }
}
```

Real output (JDK 21):

```text
== 1. A tiny world: 1 rider, 1 day, 9 stops, limit Rs 3,000, UPI offered, paid on the hub count ==
  d0 09:23  COLLECT  R0 #0 Rs 1340 cash
  d0 09:58  DEPOSIT  R0 counted Rs 1340, orders [0]
  d0 10:00  PICKUP   bank pickup Rs 1340 from 1 deposits
  d0 10:18  COLLECT  R0 #1 Rs 2970 cash
  d0 10:54  DEPOSIT  R0 counted Rs 2970, orders [1]
  d0 11:14  COLLECT  R0 #2 Rs 3940 cash
  d0 11:30  PREPAID  R0 #3
  d0 12:10  DEPOSIT  R0 counted Rs 3940, orders [2]
  d0 12:30  COLLECT  R0 #4 Rs 220 cash
  d0 12:54  COLLECT  R0 #5 Rs 630 cash
  d0 13:20  COLLECT  R0 #6 Rs 200 by UPI
  d0 13:36  PREPAID  R0 #7
  d0 13:54  PREPAID  R0 #8
  d0 14:24  FINAL    R0 counted Rs 850, orders [4, 5]
  d0 18:00  REMIT    #0 Rs 1340 to merchant 12
  d0 18:00  REMIT    #1 Rs 2970 to merchant 3
  d0 18:00  REMIT    #2 Rs 3940 to merchant 5
  d0 18:00  REMIT    #4 Rs 220 to merchant 13
  d0 18:00  REMIT    #5 Rs 630 to merchant 15
  d0 18:00  REMIT    #6 Rs 200 to merchant 11
  d1 10:00  PICKUP   bank pickup Rs 7760 from 3 deposits
ledger: 0 failed checks of 47

== 2. The full world: 30 riders, 14 days, 20-36 stops a rider-day; the same orders under 4 policies ==
orders 11,565; COD 6,936; COD delivered 5,866 (Rs 10,471,090); rider-days 420
policy                     paid  mean h  p90 h  max paid-not-banked  avg waiting  peak in hand  detours  overtime min  short  lost
NO_LIMIT_PAY_ON_DELIVERY    5,866     6.0    8.6              779,010      523,554        48,880        0           253  3,300 28,800
NO_LIMIT_PAY_ON_BANK        5,866    28.5   32.0                    0    1,014,269        48,880        0           253  3,300 28,800
LIMIT_PAY_ON_HUB            5,866    11.5   24.8              539,650      607,142        10,000      945          8793  3,300 9,170
LIMIT_UPI_PAY_ON_HUB        5,866    10.8   25.1              376,900      605,053        10,000      583          4205  3,300 6,530
ledger: 0 failed checks of 154,133 (4 policies)

== 3. Planted bugs (each run on all 4 policies; caught = some ledger check fails) ==
  FAILED_COLLECTS           failed checks 5,199
  UPI_INTO_HAND             failed checks 875
  LIMIT_AFTER_ADD           failed checks 1,224
  SHORT_NOT_LOGGED          failed checks 40
  FINAL_SKIPPED_WHEN_SMALL  failed checks 9
  PICKUP_LEAVES_ONE         failed checks 252
  REMIT_FAILED              failed checks 4,280
  DOUBLE_REMIT              failed checks 2,544
  REMIT_AT_DELIVERY         failed checks 7,314
  NEXT_RUN                  failed checks 23,464
  NO_WRITE_OFF              failed checks 27
caught 11 of 11 (ledger replays stopped by an exception: 0)
```

**What the output shows:**
- **The tiny world:** the ₹3,000 limit forces three detours: ₹1,340 is counted before ₹2,970 can be collected, and so on. ₹3,940 alone passes the limit (allowed with an empty hand) and is counted before the next cash order. The UPI payment (₹200) never enters the pocket. All six orders are paid at 18:00 on day 0 (pay on count). The first count (09:58) just makes the 10:00 pickup, so ₹1,340 is credited that afternoon; the other ₹7,760 goes to the bank only the next morning: **most of the money was paid to merchants before the company banked it**.
- **Pay on delivery** pays fastest (mean 6.0 hours, p90 8.6) but at the worst moment ₹7.79 lakh had been paid out and not banked.
- **Pay on bank credit** has zero such exposure, but merchants wait 28.5 hours on average and ₹10.1 lakh of their money is waiting at a payout run (vs ₹5.2 lakh).
- **The limit** caps the biggest pocket at ₹10,000 (from ₹48,880) and the loss when rider 5 disappears at ₹9,170 (from ₹28,800); it costs 945 detours and about 21 overtime minutes per rider-day (8,793 in all).
- **UPI at the door** cuts the detours by 38% and the overtime by half, and cuts both the loss (₹6,530) and the exposure (₹3.77 lakh): money that never becomes cash has no cash risk.
- **Shortages** (₹3,300 in all) are the same in every policy: the counts catch them whatever the trigger.
- **Section 3:** each planted bug fails some check. The weakest are `FINAL_SKIPPED_WHEN_SMALL` (9: it needs a rider-day ending with less than ₹500 in hand) and `NO_WRITE_OFF` (27: only the disappearing rider's orders, in the 3 policies that hadn't already paid them). `REMIT_FAILED` fails once for every failed COD attempt in every policy (1,070 × 4 = 4,280).

**The independent check** (`xcheck.py`, run on the dump of `java CodSim dump.txt`):

```python
# independent check of CodSim: re-run all 4 policies on the dumped world in Python and compare every payout time and the metrics row
import sys, math
DAY, START, RUN, PICKUP, CREDIT, DETOUR, BACK, WOFF, SHIFT_END = 1440, 540, 1080, 600, 960, 40, 30, 3 * 1440, 1260
L = open(sys.argv[1]).read().split('\n'); W = L[0].split(); riders, days, absR, absD = map(int, W[1:]); short = list(map(int, L[1].split()))
O = [dict(zip('id rider day merchant amount travel cod delivered upi'.split(), map(int, l.split()[1:]))) for l in L if l.startswith('O ')]
pol, got = [], {}
for l in L:
    if l.startswith('P '): p = l.split(); pol.append((p[1], int(p[2]), p[3] == 'true', p[4], p[5])); got[p[1]] = {}
    elif l.startswith('R '): got[pol[-1][0]][int(l.split()[1])] = int(l.split()[2])
first_run = lambda t: (t // DAY if t % DAY <= RUN else t // DAY + 1) * DAY + RUN
credit = lambda t: (t // DAY if t % DAY <= PICKUP else t // DAY + 1) * DAY + CREDIT
def simulate(limit, upi, trig):
    col, hub, bank, lost = {}, {}, {}, set(); peak = det = over = sh = loss = 0
    route = {}
    for o in O: route.setdefault((o['day'], o['rider']), []).append(o)
    for d in range(days):
        for k in range(riders):
            t = d * DAY + START; hand = 0; opn = []
            for o in route[(d, k)]:
                t += o['travel']
                if not (o['delivered'] and o['cod']): continue
                if upi and o['upi']: col[o['id']] = hub[o['id']] = bank[o['id']] = t; continue
                if limit and hand and hand + o['amount'] > limit:
                    det += 1; ht = t + DETOUR // 2; t += DETOUR
                    for i in opn: hub[i] = ht; bank[i] = credit(ht)
                    hand = 0; opn = []
                hand += o['amount']; opn.append(o['id']); col[o['id']] = t; peak = max(peak, hand)
            t += BACK; over += max(0, t - (d * DAY + SHIFT_END))
            if (d, k) == (absD, absR):
                loss += hand
                for i in opn: lost.add(i); hub[i] = t
            else:
                sh += min(short[d * riders + k], hand)
                for i in opn: hub[i] = t; bank[i] = credit(t)
    rem = {}
    for o in O:
        if not (o['cod'] and o['delivered']): continue
        i = o['id']
        tr = col[i] if trig == 'D' else hub[i] + WOFF if i in lost else hub[i] if trig == 'H' else bank[i]
        rem[i] = first_run(tr)
    runs = [RUN + DAY * r for r in range(days + 6)]
    amt = {o['id']: o['amount'] for o in O}
    exposure = max(sum(amt[i] for i in rem if rem[i] <= R and i not in lost and bank[i] > R) for R in runs)
    waiting = sum(sum(amt[i] for i in rem if col[i] <= R <= rem[i]) for R in runs) // len(runs)
    dl = sorted(rem[i] - col[i] for i in rem)
    m = [len(dl), sum(dl) * 10 // len(dl) // 60, dl[math.ceil(0.9 * len(dl)) - 1] * 10 // 60, exposure, waiting, peak, det, over, sh, loss]
    return rem, m
bad_t = bad_m = 0
for name, limit, upi, trig, mj in pol:
    rem, m = simulate(limit, upi, trig); diff = sum(1 for i in set(rem) | set(got[name]) if rem.get(i) != got[name].get(i)); bad_t += diff
    same = str(m).replace(' ', '') == mj; bad_m += not same
    print(f'{name:26s} payouts compared {len(rem):,}, differ {diff}; metrics row {"same" if same else "DIFFERENT " + str(m)}')
print(f'total: {bad_t} payout times differ, {bad_m} metric rows differ')
if len(sys.argv) > 2:   # test of the test: move 100 random payouts one day later in a copy
    import random; R = random.Random(7); idx = [j for j, l in enumerate(L) if l.startswith('R ')]
    for j in R.sample(idx, 100): a, b, c = L[j].split(); L[j] = f'{a} {b} {int(c) + DAY}'
    open(sys.argv[2], 'w').write('\n'.join(L))
```

```text
NO_LIMIT_PAY_ON_DELIVERY   payouts compared 5,866, differ 0; metrics row same
NO_LIMIT_PAY_ON_BANK       payouts compared 5,866, differ 0; metrics row same
LIMIT_PAY_ON_HUB           payouts compared 5,866, differ 0; metrics row same
LIMIT_UPI_PAY_ON_HUB       payouts compared 5,866, differ 0; metrics row same
total: 0 payout times differ, 0 metric rows differ
test of the test (100 payouts moved a day later in a copy): total: 100 payout times differ, 0 metric rows differ
```

## 10. Deep dive: every rupee in exactly one place
- **Double entry:** every movement is a debit and a credit that sum to zero, so the sum of all accounts is always zero, and any account's balance is the sum of its entries. "Cash in hand" is not a number someone updates; it is the balance of `rider:17`.
- **Idempotent events:** the app retries; each collection carries a `clientEventId`; the ledger refuses a second entry with the same id. Without it, a retry would double a rider's cash in hand (and the count would show a "shortage" that never happened).
- **Exactly-once payouts:** a unique key on `payout_lines.orderId`. The planted bug `DOUBLE_REMIT` (paying big orders again the next day) failed 2,544 checks; in production the database itself would refuse the second line.
- **Reconciliation at every hand-over:** collected vs counted (per rider per day), counted vs picked up (per hub per day), picked up vs credited (per bank file). Each mismatch is a case with an owner, not a silent adjustment.

## 11. Deep dive: when to pay the merchant
| Trigger | Merchant waits (lab) | Paid but not banked (lab, worst run) | Who carries the risk |
|---|---|---|---|
| Delivery | 6.0 h mean, 8.6 h p90 | ₹7.79 lakh | the company, for about a day |
| Hub count (with the limit) | 11.5 h, 24.8 h | ₹5.40 lakh | the company, but the cash is counted and in its safe |
| Bank credit | 28.5 h, 32.0 h | ₹0 | the merchant waits |

- **Most couriers pay on a schedule after delivery** (from memory: weekly or a few days after delivery, often with a small "early COD" fee for faster payouts). The fee prices the exposure.
- **Pay on count** is a good middle: the cash is in the company's custody and counted; what remains is the hub-to-bank risk (insured with the CIT company, from memory).
- **A lost order is still owed:** the merchant shipped the goods; the company pays from its own pocket (the write-off) and recovers what it can from the rider or insurance.

## 12. Deep dive: limits and detours
- **The limit is a dial:** lower limits mean smaller losses and more detours. In the lab, ₹10,000 cost 945 detours in 420 rider-days (2.25 a day).
- **Make the dial personal:** new riders get a low limit; riders with a long clean record a higher one; areas with big-ticket orders a different one.
- **Make deposits cheap:** bank cash-deposit machines, partner shops, or a supervisor on a bike (from memory, all used in practice); each turns a 40-minute detour into 10.
- **Remove the cash:** UPI at the door (the lab's best lever), or "pay before dispatch" nudges with a discount.

## 13. Failures
- **A rider disappears:** the ledger knows exactly which orders' cash he had (₹9,170 with the limit). Freeze his account, stop his assignments, open a case, pay the merchants on the write-off.
- **A count doesn't match:** record the shortage on the rider's account immediately (with the cashier's id and the denominations), let the rider dispute within a window; never "fix" the expected amount.
- **The app was offline:** collections sync later with their original timestamps; the limit check uses the server's view plus the app's local count (the app blocks itself offline at the limit).
- **A UPI payment is "pending":** don't mark the parcel paid until the gateway confirms; if the customer insists it's paid, the rider can deliver against a later confirmation (risk) or wait (time).
- **The bank file is late or wrong:** pay-on-credit payouts wait; pay-on-count payouts don't; the reconciliation job flags pickups without credits after a day.
- **A payout run crashes half-way:** rerun it; the unique key per order makes the rerun safe.

## 14. Java built-ins used today, explained
- **`record Policy(String name, int limit, boolean upi, char trigger)`:** an immutable value class with accessors `limit()`, `upi()`, `trigger()`.
- **`java.util.Random(seed)`:** the same seed gives the same world every run (Backend Day 119).
- **`Map.merge(key, 1, Integer::sum)`:** add 1 to a counter, creating it at 1 if absent.
- **`TreeMap.equals`:** two maps are equal when they hold the same pairs, used to compare expected and actual pickups day by day.
- **`Comparator.comparingInt(e -> e.t)` with `List.sort`:** a stable sort by time (events at the same minute keep their order).
- **`String.format("%,d")`:** thousands separators for rupees.

## 15. Common mistakes
- **Trusting the rider's (or the app's) amount** at the count: the expected amount must come from the server's ledger.
- **A "cash in hand" column updated in place** instead of a ledger: one lost update and nobody can say where the money is.
- **Checking the limit after collecting** (`inHand > limit`): the pocket passes the limit by one order.
- **Paying on delivery without pricing the exposure:** the company lends merchants the money for a day without knowing it.
- **No unique key on payout lines:** a rerun of a crashed payout job pays merchants twice.
- **Treating UPI like cash** (adding it to cash in hand): the count then shows a false shortage (`UPI_INTO_HAND` failed 875 checks).
- **Forgetting failed deliveries:** a failed attempt has no money; paying the merchant for it is a pure loss (`REMIT_FAILED`).
- **Writing off a loss by not paying the merchant:** the merchant is owed regardless (`NO_WRITE_OFF` left orders unpaid forever).

## 16. Every-corner checklist
- [ ] Every collection idempotent on a client event id; offline collections keep their time.
- [ ] Cash in hand is a ledger balance; limit checked **before** collecting (`inHand + amount > limit`).
- [ ] One order above the limit only with an empty hand (or by UPI).
- [ ] Counts: expected from the ledger, shortage recorded at once against the rider, with the cashier.
- [ ] Every rider-day ends with a count (or a loss case); no cash carried overnight unrecorded.
- [ ] Pickups take everything counted by the cut-off; bank credits reconciled to pickups.
- [ ] Payout lines unique per order; failed and prepaid orders never paid as COD.
- [ ] The trigger is a policy: delivery, count or credit; UPI payable at once.
- [ ] A loss is frozen, written off, and the merchant still paid.
- [ ] Metrics: merchant wait (mean, p90), paid-not-banked, biggest pocket, detours, overtime, shortages, losses.

## 17. Interview questions with answers
1. **Where is every rupee?** In a double-entry ledger: accounts for each rider, hub, the CIT van, the bank, shortages and losses; each movement two entries summing to zero; each account's balance is its cash.
2. **How do you stop a rider collecting too much cash?** A limit checked before each COD stop (`inHand + amount > limit` → deposit first); the dispatcher stops assigning COD stops; the app blocks itself offline.
3. **When should the merchant be paid?** It's a risk trade-off: on delivery (fast, the company carries the exposure), on count (middle), on bank credit (safe, slow). Price faster payouts with a fee.
4. **How do you make payouts exactly once?** A unique key per order in payout lines and an idempotent run per date; reruns are safe.
5. **How do you handle a shortage?** The count is the truth; record the shortage immediately against the rider; dispute window; recover from payouts by policy.
6. **What does UPI at the door change?** That money never becomes cash: no pocket, no count, no van; the lab cut detours by 38%, overtime by half, and losses and exposure too.
7. **What if the app is offline?** Queue collections with idempotent ids and original timestamps; the app enforces the limit locally.
8. **How do you size it?** Events are small (about 1,100 a second at peak nationally); the money is big (₹139 crore outside the bank at any moment), so design for correctness and audit, not throughput.

## 18. Scenario-based questions
1. **A hub's daily pickup is ₹2,000 short of its counts.** Compare the counts' sealed-bag manifest with the CIT receipt per bag; the bag with the gap names the hand-over; open a case with the CIT vendor (their insurance covers transit, from memory).
2. **Merchants complain that payouts are slow after you switched to pay-on-credit.** Offer pay-on-count for merchants with good return rates, or an early-payout fee; publish the payout calendar.
3. **A rider repeatedly shows ₹100–₹600 shortages.** The ledger shows them per day; lower his limit, require more frequent deposits, and follow the HR process; don't hide them by adjusting expected amounts.
4. **The festive season doubles order values.** Limits hit sooner: more detours. Raise limits for trusted riders, add deposit points, push UPI.
5. **A rider says the customer paid by UPI but the gateway shows nothing.** Don't mark it paid; check the gateway with the reference; if it never arrives, it is the rider's shortage by policy (or a fraud case).

## 19. Practice tasks and quick revision
**Practice:** [12 problems](day-128-practice-problems.md): A1–A3 estimates, B1–B3 design questions, C1–C6 Java problems (the limit check, the count, the bank's credit day, the payout run, exposure, a rider's day).

**Related days:** reconciling payments in [HLD Day 100](day-100-payment-reconciliation-system.md); wallets and ledgers in [HLD Day 88](day-88-digital-wallet-balance-transfers.md); holds in a dark store in [HLD Day 114](day-114-dark-store-stock-and-checkout-holds.md); offline gates in [HLD Day 115](day-115-metro-smart-card-fares-with-offline-gates.md).

**Quick revision:**
- Every rupee in one place: a double-entry ledger; cash in hand is a balance.
- Limit before collecting; deposit detours; UPI removes cash.
- Count = truth; shortages to the rider at once.
- Pickup 10:00 → credit 16:00; payout at 18:00 after the trigger.
- Trigger = delivery (fast, exposure) / count (middle) / credit (safe, slow); losses are still paid to merchants.

**Revision plan:**
1. Today: redo the tiny world by hand: which collections force a deposit with a ₹3,000 limit?
2. Tomorrow: draw the ledger entries for a collect, a count with a ₹10 shortage, a pickup and a credit.
3. In 3 days: practice C4 and C6 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
