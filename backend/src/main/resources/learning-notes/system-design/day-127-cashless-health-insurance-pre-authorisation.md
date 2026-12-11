# System Design Day 127: Cashless Health-Insurance Pre-Authorisation at Hospitals: Family-Floater Balances with Holds, Room-Rent Caps with Proportionate Deduction, Co-Pay, Waiting Periods, Approval by Rules, Reviewer Queues with Deadlines, Enhancements, Discharge Bills and Hold Expiry

**Goal:**
- Design the system end to end. A patient with health insurance walks into a **network hospital** (one that has a cashless deal with the insurer). The hospital's insurance desk sends a **pre-authorisation request** ("pre-auth": "this patient needs about ₹1.5 lakh for 6 days, will you pay?") to the insurer or its **TPA** (third-party administrator, a company that processes claims for insurers). The system decides how much it will pay, **reserves that money on the policy** (a **hold**), lets the hospital ask for more during the stay (an **enhancement**), and settles the **final bill** at discharge. The patient pays only what the policy doesn't cover.
- Understand the core idea in three parts:
  - **A promise is money:** an approval is a promise to pay later. Until the bill is settled, the promised amount must be **held** on the policy, exactly like a hotel holding a room or a card payment holding money on your account. A **family floater** (one sum insured shared by the whole family) makes this matter: two family members in two hospitals draw on one balance.
  - **The rules decide the amount:** a room-rent cap, **proportionate deduction**, items the policy never pays, co-pay and waiting periods turn a hospital bill into a payable amount, deterministically and auditably.
  - **The clock decides the experience:** the patient waits at admission and again at discharge, in a bed, for the decision. Rules-based approval and a deadline-aware queue are what keep those waits short.
- Know the trade-offs, measured in the lab: holds vs no holds; first-in-first-out vs earliest deadline first; approval by rules vs every request to a human.
- Know the numbers:
  - One large insurer or TPA with 1 crore covered lives: 3.25 lakh cashless stays a year, **2,137 requests a day**, 2.97 a minute in the day peak. Traffic is small; **the hard parts are correct money, correct rules and fast human review**.
  - Little's law: **87 reviewers busy at once** in the day peak (124 on the floor for 70% busy), and **₹25 crore** promised but not yet paid at any moment.
  - In the lab (150 family policies, 1,000 stays, 30 days, 2 reviewers): approving by rules is the biggest lever: **93.6%** of pre-auths decided within 60 minutes vs **21.2%** when every request goes to a reviewer. Without holds, **113 decisions** promised more than the balance on **22 policies**, and **33 patients** got less at discharge than they were promised.
- Ready for: "Design a cashless claim system", "How do you stop over-approval on a family floater?", "How is the payable amount computed?", "How do you meet a 1-hour approval target?", "What happens if the hospital never sends the bill?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real claim data was used.** The rules are **my own lab rules**, a simplification of Indian health-insurance practice as I remember it (from memory, not checked against the regulator's documents on this box): a room-rent cap of 1% of the sum insured a day, proportionate deduction of the associated charges when the room is dearer than the cap (not of pharmacy), consumables not payable, a 20% co-pay on some policies, a 30-day initial waiting period except for accidents, a 36-month waiting period for pre-existing diseases, and decision targets of 1 hour for a pre-auth and 3 hours at discharge (IRDAI's 2024 health master circular, as I remember it). The ₹1 lakh limit for approval by rules, the review times and the 15-day hold expiry are my assumptions. Real policies differ, so this is **a design of my own, not any insurer's rulebook**.
- `ClaimEst` and `ClaimSim` print the same output every run: the same md5 on 6 runs (`278ca363` and `baf043fe`). The pasted outputs are a 7th run.
- **The simulation (`ClaimSim`), with its checks:** a tiny world (2 policies, 6 stays, 1 reviewer, every event printed) and a full world (150 family-floater policies, 1,000 stays over 30 days, 75% of them arriving between 09:00 and 18:00, 2,224 requests, 2 reviewers). The same requests run under 4 policies.
  - **An independent ledger** replays the event log with its own state (its own holds per policy, its own payable-amount rule, its own reviewer and queue model) and checks:
    - every request arrives at its time, and only while its stay is still open (nothing is sent for a denied, cancelled or closed stay)
    - a reviewer starts a request only when free, only when the stay's earlier requests are decided, and always the first in queue order (FIFO or earliest deadline)
    - a decision comes exactly when the review ends (or at arrival, for approval by rules, which must meet the rules' conditions)
    - the amount and the reason equal the ledger's own: waiting periods, caps, proportionate deduction, co-pay, then the family's free balance **without counting this stay's own hold**
    - after every decision: **paid + held ≤ sum insured** for the policy
    - cancellations release the hold at the later of the cancel time and the pre-auth decision; holds expire exactly 15 days after the stay's last decision
    - at the end of every minute, **no reviewer is idle while a ready request waits**; at the end, every stay is closed or denied and **no hold is left**
  - **0 failed checks** in 1,249,528 for the 3 policies that hold money. **11 planted bugs** must each fail a check, and all 11 do.
- **An independent check:** `xcheck.py` reads the dumped world and Java's decisions and re-runs the whole `EDF` policy in plain Python (dicts for holds, `min` with tuple keys, its own payable rule). It compares every decision's minute, amount, reason and reviewer: **0 of 1,981 differ**. A test of the test adds ₹1 to 100 random decisions in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:** the programs gave these results on their first full run, and Python agreed on the first try. After that run I only realigned the column headers of the policy table (the numbers didn't change). The EDF result below (discharges got slower) surprised me; I kept it because it is the honest lesson.

---

## 1. The problem
> **In one line:** decide fast how much of a hospital bill the policy will pay, keep that money aside until the bill is final, and never promise one family's money twice.
>
> **Picture:** a family's shared savings jar for hospital bills. When one member is admitted, the insurer puts a sticky note on part of the jar: "₹1.5 lakh reserved for Amma". When a second member is admitted the next day, only the money **without** sticky notes can be promised.

Without cashless, the patient pays the hospital and claims the money back later (a **reimbursement claim**). Cashless means the insurer pays the hospital directly, so the hospital needs a promise **before** treatment and a final decision **before** the patient can go home. Two waits, one balance, many rules.

## 2. Key definitions
- **Sum insured (SI):** the most the policy pays in a policy year. **Family floater:** one SI shared by every member.
- **Network hospital:** a hospital with a cashless agreement; others mean reimbursement.
- **TPA:** a third-party administrator that processes claims on the insurer's behalf (from memory, common in India).
- **Pre-authorisation (P):** the request at admission, with an estimate. **Enhancement (E):** a request for more during the stay. **Discharge request (D):** the final bill.
- **Hold:** money set aside on the policy for an approved, unsettled stay. **Available balance** = SI − paid − holds of the family's other open stays.
- **Room-rent cap:** the most the policy pays for the room per day (lab: 1% of SI).
- **Proportionate deduction:** if the room costs more than the cap, the charges that grow with room category (doctor visits, nursing, procedures: "associated charges") are paid in the same ratio, cap ÷ rent. Pharmacy is not cut (from memory, the regulator excluded pharmacy, implants and some other items from this cut).
- **Non-payable items:** things the policy never pays, such as gloves and other consumables (lab: all consumables).
- **Co-pay:** a fixed share of every admissible amount that the patient always pays (lab: 20% on one policy in five).
- **Waiting period:** a time after the policy starts when some claims aren't covered: 30 days for anything except accidents; 36 months for **pre-existing diseases** (PED, illnesses the person had before buying).
- **STP (straight-through processing):** a request decided by rules with no human (lab: pre-auths up to ₹1 lakh payable, not PED).
- **EDF (earliest deadline first):** the queue order that serves the request whose deadline is soonest. Here a pre-auth's deadline is arrival + 60 minutes, a discharge's is arrival + 180.
- **Shock:** the patient is paid less at discharge than the promise covered, because the family's money went elsewhere.

## 3. Step 1: requirements
**Functional:**
- Hospitals submit pre-auths, enhancements and final bills with documents (ID, doctor's notes, estimates, bills).
- Check eligibility: policy active, member covered, waiting periods, exclusions.
- Compute the payable amount by the policy's rules; approve fully, approve partly, ask for more documents (a **query**), or deny with a reason.
- Hold approved money against the family's balance; release it on discharge, cancellation or expiry.
- Route requests to rules first, then to medical reviewers in deadline order; show every request's clock.
- Pay the hospital after discharge; tell the patient what they owe and why.

**Non-functional:**
- **Correct money:** never promise more than the balance; paid + held ≤ SI, always, even with two hospitals asking at the same second.
- **Fast:** a pre-auth decision within 1 hour, discharge within 3 hours (from memory, the regulator's targets in India); rules in seconds.
- **Explainable and auditable:** every rupee cut has a rule and a line in the decision letter; decisions are kept for years.
- **Available in hospital hours and at night:** emergencies arrive at 3 am too.
- **Private:** medical records are sensitive; access by role, logged.

**Out of scope today:** premium collection, policy sales, fraud scoring in depth ([HLD Day 57](day-57-real-time-fraud-detection-system.md)), payments to the hospital's bank ([HLD Day 17](day-17-payment-system.md)), reimbursement claims.

## 4. Step 2: estimates
```java
// System Design Day 127 estimates (all inputs are stated assumptions for one large insurer or TPA, not published figures)
public class ClaimEst {
    public static void main(String[] a) {
        double lives = 1e7, hospRate = 0.05, cashless = 0.65, reqPerClaim = 1 + 0.4 + 1, dayShare = 0.75, dayHours = 9;
        double adm = lives * hospRate, cl = adm * cashless, req = cl * reqPerClaim, perDay = req / 365;
        System.out.printf("admissions: %,.0f a year; cashless: %,.0f; requests (1 pre-auth + 0.4 enhancement + 1 discharge each): %,.0f a year = %,.0f a day%n", adm, cl, req, perDay);
        double avgMin = perDay / 1440, peakMin = perDay * dayShare / (dayHours * 60);
        System.out.printf("rate: %.2f a minute on average, %.2f a minute from 09:00 to 18:00 (75%% of the day's requests in 9 hours)%n", avgMin, peakMin);
        double stp = 0.4, preShare = 1 / reqPerClaim, manual = 1 - stp * preShare, reviewMin = 35;
        double manualDay = perDay * manual, busy = peakMin * manual * reviewMin;
        System.out.printf("manual reviews: %,.0f a day (pre-auths: 40%% decided by rules); Little's law at the peak: %.0f reviewers busy at once, %.0f on the floor for 70%% busy%n", manualDay, busy, Math.ceil(busy / 0.7));
        double stay = 4, avgHold = 70_000;
        double open = cl / 365 * stay;
        System.out.printf("open holds: %,.0f claims/day x %.0f days = %,.0f open at once x Rs %,.0f = Rs %,.0f crore promised but not yet paid%n", cl / 365, stay, open, avgHold, open * avgHold / 1e7);
        double docs = 6, docKB = 400;
        System.out.printf("documents: %,.0f requests x %.0f files x %.0f KB = %.0f GB a day, %.1f TB a year (kept 10 years: %.0f TB)%n", perDay, docs, docKB, perDay * docs * docKB / 1e6, req * docs * docKB / 1e9, req * docs * docKB / 1e9 * 10);
        double hospitals = 8_000;
        System.out.printf("network: %,.0f hospitals; %.2f requests per hospital a day; the busiest 5%% send about 10x that%n", hospitals, perDay / hospitals);
    }
}
```

Real output (JDK 21):

```text
admissions: 500,000 a year; cashless: 325,000; requests (1 pre-auth + 0.4 enhancement + 1 discharge each): 780,000 a year = 2,137 a day
rate: 1.48 a minute on average, 2.97 a minute from 09:00 to 18:00 (75% of the day's requests in 9 hours)
manual reviews: 1,781 a day (pre-auths: 40% decided by rules); Little's law at the peak: 87 reviewers busy at once, 124 on the floor for 70% busy
open holds: 890 claims/day x 4 days = 3,562 open at once x Rs 70,000 = Rs 25 crore promised but not yet paid
documents: 2,137 requests x 6 files x 400 KB = 5 GB a day, 1.9 TB a year (kept 10 years: 19 TB)
network: 8,000 hospitals; 0.27 requests per hospital a day; the busiest 5% send about 10x that
```

**What the numbers say:**
- **Traffic is tiny:** 2,137 requests a day, 3 a minute at the peak. One database with a replica handles it.
- **People are the bottleneck:** 1,781 manual reviews a day and 87 reviewers busy at once at the peak. Every request that rules can decide safely is a reviewer saved and a patient not waiting.
- **Money in flight is large:** about ₹25 crore of promises are open at any moment; that is why holds must be exact.
- **Documents dominate storage:** 1.9 TB a year of scans and PDFs, kept for years: object storage ([HLD Day 61](day-61-object-storage-service.md)), not the database.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `POST /preauths` `{policyNo, memberId, hospitalId, admissionDate, diagnosis, estimate{room, rentPerDay, days, associated, pharmacy, consumables}, documents[]}` + `Idempotency-Key` | hospital desk | creates a request and returns its id and the decision deadline; a retry with the same key returns the same request |
| `POST /preauths/{id}/enhancements` `{newEstimate, reason, documents[]}` | hospital desk | asks for more; decided against the family balance plus this stay's own hold |
| `POST /preauths/{id}/discharge` `{finalBill, dischargeSummary}` | hospital desk | the final decision; settles the amount and releases the hold |
| `POST /preauths/{id}/cancel` | hospital desk | the patient wasn't admitted; releases the hold |
| `GET /preauths/{id}` | hospital, patient app | status, approved amount, line-by-line deductions, deadline |
| `POST /reviews/next` and `POST /reviews/{id}/decision` | medical reviewer | takes the next request in queue order; records the decision and the reason |
| `GET /policies/{no}/balance` | everyone allowed | SI, paid, held, available |

## 6. Step 4: the data model
- **`policy`** (`policy_no`, `sum_insured`, `copay_pct`, `start_date`, `room_cap_pct`, `version`) and **`member`** (`policy_no`, `member_id`, `ped_list`).
- **`stay`** (`id`, `policy_no`, `member_id`, `hospital_id`, `admitted_at`, `status` NEW/OPEN/CLOSED/DENIED, `hold_amount`, `hold_expires_at`).
- **`request`** (`id`, `stay_id`, `kind` P/E/D, `arrived_at`, `deadline`, `status` WAITING/IN_REVIEW/DECIDED, `reviewer_id`, `decided_at`, `amount`, `reason`, `idempotency_key` unique).
- **`deduction`** (`request_id`, `line`, `rule`, `amount`): why every rupee was cut, for the letter and the audit.
- **`balance_ledger`** (append-only: `policy_no`, `stay_id`, `delta_paid`, `delta_held`, `at`, `request_id`): the policy's money history; the current balance row (`paid`, `held`, `version`) is a summary of it ([HLD Day 88](day-88-digital-wallet-balance-transfers.md) uses the same pattern for wallets).
- **`document`** (`request_id`, `object_key`, `sha256`, `type`): the files live in object storage.

## 7. Step 5: the high-level design
- **Hospital gateway:** the portal and API for hospital desks; idempotency keys; uploads go straight to object storage with a signed URL.
- **Eligibility service:** policy active, member covered, waiting periods, exclusions.
- **Rules engine (adjudication):** turns an estimate or a bill into a payable amount with a deduction list; versioned rules per product, so an old claim is always re-computed with the rules it was decided under.
- **Balance service:** the only writer of `paid` and `held`; decides "how much is available" and applies a hold in **one transaction** per policy.
- **Work queue:** requests the rules can't decide wait here, ordered by deadline; reviewers pull the next one ([HLD Day 19](day-19-distributed-job-scheduler.md)).
- **Decision service:** writes the decision, the deductions and the balance change together; emits an event for letters, the hospital and the patient app.
- **Timers:** hold expiry and deadline alarms ("this pre-auth has 10 minutes left").
- **Why one writer per policy balance:** two reviewers deciding for two family members at the same second must not both see "₹1.5 lakh available". The balance service locks or version-checks the policy row, so the second decision sees the first one's hold.

## 8. Deep dive: the rules
- **The payable amount** for a number of days (estimated days for P, actual days for E and D):
  - room = days × min(rent, cap), where cap = 1% of SI
  - associated = days × associated per day; if rent > cap, × cap ÷ rent (rounded down to the rupee)
  - pharmacy = days × pharmacy per day (not cut)
  - consumables: 0 (non-payable)
  - payable = (room + associated + pharmacy) × (100 − co-pay) ÷ 100, rounded down
- **Eligibility at pre-auth:** days since the policy started (from the admission day) < 30 and not an accident → **INITIAL_WAIT**; pre-existing disease and < 1,095 days → **PED_WAIT**. A denied stay sends nothing more.
- **The amount:** P: min(payable, available); 0 → **EXHAUSTED** (denied); less than payable → **PARTIAL**. E and D: min(payable, available **plus this stay's own hold**). E replaces the hold; D settles the amount and frees the hold.
- **Approval by rules (STP):** a pre-auth, not PED, payable ≤ ₹1 lakh: decided the minute it arrives. Everything else waits for a reviewer.
- **Order of a minute:** reviews that end now are decided; holds that expire now are released; cancellations due now; new requests arrive (STP decided at once); free reviewers take the next **ready** request (one whose earlier requests for the stay are decided), by **FIFO** (arrival, id) or **EDF** (deadline, id).
- **Cancellation:** releases the hold at the cancel time, or at the pre-auth decision if that comes later. **Expiry:** a hold with no new decision for 15 days is released (the hospital went silent).

## 9. The simulation: a tiny world, the full world, eleven planted bugs
```java
import java.util.*; import java.io.*;
// System Design Day 127: cashless pre-authorisation for health insurance, simulated minute by minute: family-floater balances with holds,
// room-rent caps with proportionate deduction, co-pay, waiting periods, approval by rules, reviewers in FIFO or earliest-deadline order,
// enhancements, discharge bills, cancellations and hold expiry. Every run is checked by an independent ledger, then planted bugs. Run: java ClaimSim [dumpFile]
public class ClaimSim {
    static final int DAY = 1440, EXPIRE = 15 * DAY, STP_LIMIT = 100_000, INITIAL = 30, PED = 1095;
    static final String[] KIND = {"P", "E", "D"}, WHY = {"FULL", "PARTIAL", "INITIAL_WAIT", "PED_WAIT", "EXHAUSTED"};
    // admission columns: 0 policy, 1 t0, 2 rent/day, 3 estimated days, 4 actual days, 5 associated/day, 6 pharmacy/day, 7 consumables,
    // 8 accident, 9 pre-existing, 10 type (0 normal, 1 cancelled, 2 silent), 11 cancel minute, 12 enhancement?, 13-15 review minutes P/E/D
    static long[] polSi; static int[] polCopay, polStart; static int[][] adm, req, admReqs; static int R, DAYS; static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }

    static void world(long seed, int nPol, int nAdm, int days, int reviewers) {
        Random r = new Random(seed); R = reviewers; DAYS = days;
        polSi = new long[nPol]; polCopay = new int[nPol]; polStart = new int[nPol];
        long[] sis = {300_000, 500_000, 1_000_000}; int[] rents = {2000, 3000, 5000, 8000, 12000};
        for (int p = 0; p < nPol; p++) { polSi[p] = sis[r.nextInt(3)]; polCopay[p] = r.nextInt(5) == 0 ? 20 : 0; polStart[p] = r.nextInt(10) == 0 ? -r.nextInt(40) : -r.nextInt(1500); }
        adm = new int[nAdm][];
        for (int i = 0; i < nAdm; i++) {
            int pol = r.nextInt(nPol), day = r.nextInt(days), mod = r.nextInt(4) < 3 ? 540 + r.nextInt(540) : r.nextInt(DAY), t0 = day * DAY + mod;
            int est = 1 + r.nextInt(6), act = Math.max(1, est + r.nextInt(5) - 1), u = r.nextInt(100), type = u < 8 ? 1 : u < 11 ? 2 : 0;
            adm[i] = new int[]{pol, t0, rents[r.nextInt(5)], est, act, 1000 * (3 + r.nextInt(13)), 1000 * (2 + r.nextInt(7)), 100 * (5 + r.nextInt(26)),
                r.nextInt(10) == 0 ? 1 : 0, r.nextInt(7) == 0 ? 1 : 0, type, t0 + 60 + r.nextInt(2880), r.nextInt(5) < 2 ? 1 : 0, 20 + r.nextInt(41), 20 + r.nextInt(41), 15 + r.nextInt(31)};
        }
        makeReqs();
    }
    static void makeReqs() {
        List<int[]> rq = new ArrayList<>();
        for (int i = 0; i < adm.length; i++) {
            int[] x = adm[i]; rq.add(new int[]{i, 0, x[1], x[13]});
            if (x[10] == 0 && x[12] == 1) rq.add(new int[]{i, 1, x[1] + x[3] * 720, x[14]});
            if (x[10] == 0) rq.add(new int[]{i, 2, x[1] + x[4] * DAY, x[15]});
        }
        rq.sort(Comparator.<int[]>comparingInt(x -> x[2]).thenComparingInt(x -> x[0]).thenComparingInt(x -> x[1]));
        req = rq.toArray(new int[0][]); List<List<Integer>> per = new ArrayList<>(); for (int i = 0; i < adm.length; i++) per.add(new ArrayList<>());
        for (int q = 0; q < req.length; q++) per.get(req[q][0]).add(q);
        admReqs = new int[adm.length][]; for (int i = 0; i < adm.length; i++) { per.get(i).sort(Comparator.comparingInt(q -> req[q][1])); admReqs[i] = per.get(i).stream().mapToInt(Integer::intValue).toArray(); }
    }
    // what the policy pays for `days` of this stay: room up to 1% of the sum insured a day, associated charges cut in the same ratio
    // when the room is dearer than that, pharmacy not cut, consumables not payable, then the co-pay
    static long ins(int a, int days) {
        int[] x = adm[a]; long si = polSi[x[0]], cap = si / 100, rent = x[2];
        long room = days * Math.min(rent, cap), assoc = (long) days * x[5], ph = (long) days * x[6];
        if (rent > cap && !bug("NO_PROPORTIONATE_DEDUCTION")) { assoc = assoc * cap / rent; if (bug("PROPORTION_ON_PHARMACY")) ph = ph * cap / rent; }
        long sum = room + assoc + ph + (bug("CONSUMABLES_PAID") ? x[7] : 0);
        return bug("COPAY_IGNORED") ? sum : sum * (100 - polCopay[x[0]]) / 100;
    }

    static final int ARRIVE = 0, START = 1, DECIDE = 2, DROP = 3, CANCEL = 4, EXPIRE_EV = 5;
    static class Res { List<long[]> log = new ArrayList<>(); int[] decT, why, rv; long[] amt; long shocks, overDecisions, busy; Set<Integer> overPolicies = new TreeSet<>(); }
    static long[] settled, heldSum, hold; static int[] st, expireAt; static boolean[] cflag; static boolean holds; static Res res;
    static TreeSet<Integer> wait; static PriorityQueue<int[]> exp;

    static Res run(String pol) {
        boolean fifo = pol.equals("FIFO") || bug("QUEUE_FIFO_NOT_EDF"), rules = !pol.equals("EDF_NO_RULES"); holds = !pol.equals("EDF_NO_HOLDS");
        int nA = adm.length, nR = req.length, nP = polSi.length;
        settled = new long[nP]; heldSum = new long[nP]; hold = new long[nA]; st = new int[nA]; expireAt = new int[nA]; cflag = new boolean[nA]; Arrays.fill(expireAt, -1);
        res = new Res(); res.decT = new int[nR]; res.why = new int[nR]; res.rv = new int[nR]; res.amt = new long[nR]; Arrays.fill(res.decT, -1);
        Comparator<Integer> ord = fifo ? Comparator.naturalOrder() : Comparator.<Integer>comparingInt(i -> req[i][2] + (req[i][1] == 2 ? 180 : 60)).thenComparingInt(i -> i);
        wait = new TreeSet<>(ord); exp = new PriorityQueue<>(Comparator.<int[]>comparingInt(e -> e[0]).thenComparingInt(e -> e[1]));
        Map<Integer, List<Integer>> cancels = new HashMap<>();
        for (int a = 0; a < nA; a++) if (adm[a][10] == 1) cancels.computeIfAbsent(adm[a][11], k -> new ArrayList<>()).add(a);
        int[] busyTill = new int[R], doing = new int[R]; Arrays.fill(doing, -1); int ptr = 0;
        for (int t = 0; t <= (DAYS + 25) * DAY; t++) {
            for (int v = 0; v < R; v++) if (doing[v] >= 0 && busyTill[v] == t) { decide(doing[v], t, v); doing[v] = -1; }
            while (!exp.isEmpty() && exp.peek()[0] == t) { int a = exp.poll()[1]; if (expireAt[a] == t && st[a] == 1 && !bug("HOLDS_NEVER_EXPIRE")) { setHold(a, 0); st[a] = 2; log(t, EXPIRE_EV, a); } }
            for (int a : cancels.getOrDefault(t, List.of())) { if (res.decT[admReqs[a][0]] >= 0) { if (st[a] == 1) cancelNow(a, t); } else cflag[a] = true; }
            while (ptr < nR && req[ptr][2] == t) {
                int q = ptr++, a = req[q][0]; if (st[a] >= 2) continue;               // a closed or denied stay sends nothing more
                log(t, ARRIVE, q);
                if (req[q][1] == 0 && rules && adm[a][9] == 0 && ins(a, adm[a][3]) <= STP_LIMIT) decide(q, t, -1); else wait.add(q);
            }
            for (int v = 0; v < R; v++) if (doing[v] < 0) {
                Integer pick = null; for (int q : wait) if (bug("TAKES_BLOCKED") || eligible(q)) { pick = q; break; }
                if (pick == null) break;
                wait.remove(pick); doing[v] = pick; busyTill[v] = t + req[pick][3]; res.busy += req[pick][3]; log(t, START, pick, v);
            }
        }
        return res;
    }
    static boolean eligible(int q) { for (int o : admReqs[req[q][0]]) if (req[o][1] < req[q][1] && res.decT[o] < 0) return false; return true; }
    static void log(long... e) { res.log.add(e); }
    static void setHold(int a, long v) { heldSum[adm[a][0]] += v - hold[a]; hold[a] = v; }
    static void cancelNow(int a, int t) { if (!bug("HOLD_KEPT_AFTER_CANCEL")) setHold(a, 0); st[a] = 2; expireAt[a] = -1; log(t, CANCEL, a); }
    static long avail(int p, int a, boolean excludeOwn) { long held = holds ? heldSum[p] - (excludeOwn ? hold[a] : 0) : 0; return Math.max(0, polSi[p] - settled[p] - held); }
    static void decide(int q, int t, int v) {
        int a = req[q][0], k = req[q][1], p = adm[a][0], why; long amt = 0;
        if (k == 0) {
            int since = adm[a][1] / DAY - polStart[p];
            if (adm[a][8] == 0 && (bug("WAIT_30_OFF_BY_ONE") ? since <= INITIAL : since < INITIAL)) why = 2;
            else if (adm[a][9] == 1 && since < PED) why = 3;
            else { long x = ins(a, adm[a][3]); amt = Math.min(x, avail(p, a, false)); why = amt <= 0 ? 4 : amt < x ? 1 : 0; }
            if (why >= 2) { amt = 0; st[a] = 3; for (Iterator<Integer> it = wait.iterator(); it.hasNext(); ) { int o = it.next(); if (req[o][0] == a) { it.remove(); log(t, DROP, o); } } }
            else { st[a] = 1; setHold(a, amt); expireAt[a] = t + EXPIRE; exp.add(new int[]{t + EXPIRE, a}); }
        } else {
            long x = ins(a, adm[a][4]); amt = Math.min(x, avail(p, a, !bug("OWN_HOLD_COUNTED_TWICE"))); why = amt < x ? 1 : 0;
            if (k == 1) { setHold(a, amt); expireAt[a] = t + EXPIRE; exp.add(new int[]{t + EXPIRE, a}); }
            else {
                if (bug("FINAL_CAPPED_AT_HOLD")) { amt = Math.min(amt, hold[a]); why = amt < x ? 1 : 0; }
                if (amt < Math.min(x, hold[a])) res.shocks++;                       // the patient gets less than the promise covered
                setHold(a, 0); settled[p] += amt; st[a] = 2; expireAt[a] = -1;
            }
        }
        res.decT[q] = t; res.amt[q] = amt; res.why[q] = why; res.rv[q] = v; log(t, DECIDE, q, amt, why, v);
        if (settled[p] + heldSum[p] > polSi[p]) { res.overDecisions++; res.overPolicies.add(p); }
        if (k == 0 && st[a] == 1 && cflag[a]) cancelNow(a, t);
    }

    // ---------------- the independent ledger: replays the log with its own state and its own rules ----------------
    static long pay(int a, int days) {
        int[] x = adm[a]; long si = polSi[x[0]], ok = Math.min(x[2], si / 100), room = ok * days, assoc = (long) x[5] * days;
        if (x[2] > ok) assoc = Math.floorDiv(assoc * ok, (long) x[2]);
        long total = room + assoc + (long) x[6] * days, copay = total - total * (100 - polCopay[x[0]]) / 100; return total - copay;
    }
    static long checks, fails;
    static void ck(boolean ok) { checks++; if (!ok) fails++; }
    static void ledger(List<long[]> log, boolean fifo, boolean rules) {
        int nA = adm.length, nR = req.length; checks = 0; fails = 0;
        List<Map<Integer, Long>> held = new ArrayList<>(); for (long s : polSi) held.add(new TreeMap<>());
        long[] paid = new long[polSi.length]; String[] s = new String[nA]; Arrays.fill(s, "NEW");
        int[] lastDec = new int[nA], pDec = new int[nA], revEnd = new int[R], revReq = new int[R]; Arrays.fill(pDec, -1); Arrays.fill(revReq, -1);
        boolean[] arrived = new boolean[nR], done = new boolean[nR]; List<Integer> waiting = new ArrayList<>(); int seen = 0; long cur = -1;
        java.util.function.IntPredicate ready = q -> { for (int o : admReqs[req[q][0]]) if (req[o][1] < req[q][1] && !done[o]) return false; return true; };
        java.util.function.IntToLongFunction key = q -> fifo ? q : (long) (req[q][2] + (req[q][1] == 2 ? 180 : 60)) * 1_000_000 + q;
        List<long[]> all = new ArrayList<>(log); all.add(new long[]{Long.MAX_VALUE, -1});
        for (long[] e : all) {
            if (e[0] != cur && cur >= 0) {                                             // the minute `cur` is over
                while (seen < nR && req[seen][2] <= cur) { int q = seen++, a = req[q][0]; boolean alive = req[q][1] == 0 || !(s[a].equals("CLOSED") || s[a].equals("DENIED")); ck(arrived[q] == alive); }
                for (int v = 0; v < R; v++) ck(revReq[v] < 0 || revEnd[v] > cur);   // a review due by now has been decided
                for (int a = 0; a < nA; a++) if (s[a].equals("OPEN")) {
                    ck(lastDec[a] + EXPIRE > cur);                                     // an expiry due by now has happened
                    if (adm[a][10] == 1) ck(Math.max(adm[a][11], pDec[a]) > cur);       // so has a cancellation
                }
                boolean free = false; for (int v = 0; v < R; v++) free |= revReq[v] < 0; boolean work = false; for (int q : waiting) work |= ready.test(q);
                ck(!(free && work));                                                   // no reviewer idle while a ready request waits
            }
            cur = e[0]; int t = (int) e[0];
            if (e[1] == -1) break;
            if (e[1] == ARRIVE) { int q = (int) e[2], a = req[q][0]; ck(req[q][2] == t); ck(req[q][1] == 0 ? s[a].equals("NEW") : !(s[a].equals("CLOSED") || s[a].equals("DENIED"))); arrived[q] = true; waiting.add(q); }
            else if (e[1] == START) {
                int q = (int) e[2], v = (int) e[3]; ck(revReq[v] < 0); ck(waiting.contains(q)); ck(ready.test(q));
                long best = Long.MAX_VALUE; for (int o : waiting) if (ready.test(o)) best = Math.min(best, key.applyAsLong(o)); ck(key.applyAsLong(q) == best);
                revReq[v] = q; revEnd[v] = t + req[q][3]; waiting.remove(Integer.valueOf(q));
            } else if (e[1] == DECIDE) {
                int q = (int) e[2], v = (int) e[5], a = req[q][0], k = req[q][1], p = adm[a][0];
                if (v >= 0) { ck(revReq[v] == q && revEnd[v] == t); revReq[v] = -1; }
                else { ck(k == 0 && rules && arrived[q] && req[q][2] == t && adm[a][9] == 0 && pay(a, adm[a][3]) <= STP_LIMIT && waiting.remove(Integer.valueOf(q))); }
                long others = 0; for (Map.Entry<Integer, Long> h : held.get(p).entrySet()) if (h.getKey() != a) others += h.getValue();
                long free = Math.max(0, polSi[p] - paid[p] - others), want, got; int why;
                int days = adm[a][1] / DAY - polStart[p];
                if (k == 0 && adm[a][8] == 0 && days < INITIAL) { want = 0; got = 0; why = 2; }
                else if (k == 0 && adm[a][9] == 1 && days < PED) { want = 0; got = 0; why = 3; }
                else { want = pay(a, k == 0 ? adm[a][3] : adm[a][4]); got = Math.min(want, free); why = k == 0 && got == 0 ? 4 : got < want ? 1 : 0; }
                ck(e[3] == got); ck(e[4] == why); done[q] = true;
                if (why >= 2) { s[a] = "DENIED"; held.get(p).remove(a); }
                else if (k < 2) { s[a] = "OPEN"; held.get(p).put(a, got); lastDec[a] = t; if (k == 0) pDec[a] = t; }
                else { s[a] = "CLOSED"; held.get(p).remove(a); paid[p] += got; }
                long sum = paid[p]; for (long h : held.get(p).values()) sum += h; ck(sum <= polSi[p]);
            } else if (e[1] == DROP) { int q = (int) e[2]; ck(s[req[q][0]].equals("DENIED") && waiting.remove(Integer.valueOf(q))); }
            else if (e[1] == CANCEL) { int a = (int) e[2]; ck(adm[a][10] == 1 && s[a].equals("OPEN") && t == Math.max(adm[a][11], pDec[a])); s[a] = "CLOSED"; held.get(adm[a][0]).remove(a); }
            else if (e[1] == EXPIRE_EV) { int a = (int) e[2]; ck(s[a].equals("OPEN") && t == lastDec[a] + EXPIRE); s[a] = "CLOSED"; held.get(adm[a][0]).remove(a); }
        }
        for (int a = 0; a < nA; a++) { ck(s[a].equals("CLOSED") || s[a].equals("DENIED")); for (int q : admReqs[a]) if (!s[a].equals("DENIED") || req[q][1] == 0) ck(done[q] || !arrived[q] && adm[a][10] != 0); }
        for (Map<Integer, Long> h : held) ck(h.isEmpty()); ck(waiting.isEmpty());
    }

    // ---------------- reporting ----------------
    static String hm(long t) { return String.format("d%d %02d:%02d", t / DAY, t % DAY / 60, t % 60); }
    static int p90(List<Integer> w) { if (w.isEmpty()) return 0; List<Integer> c = new ArrayList<>(w); Collections.sort(c); return c.get((9 * c.size() + 9) / 10 - 1); }
    static void report(String name, Res r) {
        List<Integer> wp = new ArrayList<>(), wd = new ArrayList<>(); int[] whyN = new int[5]; int stp = 0;
        for (int q = 0; q < req.length; q++) if (r.decT[q] >= 0) {
            int w = r.decT[q] - req[q][2]; if (req[q][1] == 0) { wp.add(w); whyN[r.why[q]]++; if (r.rv[q] < 0) stp++; } else if (req[q][1] == 2) wd.add(w); }
        long inP = wp.stream().filter(w -> w <= 60).count(), inD = wd.stream().filter(w -> w <= 180).count();
        System.out.printf("%-13s | %6.1f%% | %5d | %6.1f%% | %5d | %6.1f | %5d | %4d/%4d/%3d/%3d | %6d | %4d | %8d | %4.0f%%%n", name, 100.0 * inP / wp.size(), p90(wp), 100.0 * inD / wd.size(), p90(wd),
            wd.stream().mapToInt(x -> x).average().orElse(0), stp, whyN[1], whyN[2], whyN[3], whyN[4], r.shocks, r.overDecisions, r.overPolicies.size(), 100.0 * r.busy / (R * (double) DAYS * DAY));
    }
    static void tiny() {
        polSi = new long[]{300_000, 500_000}; polCopay = new int[]{0, 20}; polStart = new int[]{-500, -10}; R = 1; DAYS = 10;
        adm = new int[][]{
            {0, 600, 5000, 3, 4, 10000, 4000, 1000, 0, 0, 0, 0, 1, 30, 30, 20},        // A0: room above the cap (3,000), enhanced, discharged
            {0, 660, 3000, 6, 6, 15000, 8000, 1500, 0, 0, 0, 0, 0, 40, 30, 30},        // A1: big, needs a reviewer
            {0, 700, 2000, 5, 5, 15000, 8000, 900, 0, 0, 0, 0, 0, 35, 30, 25},         // A2: same family, the balance runs short
            {1, 720, 3000, 2, 2, 5000, 3000, 500, 0, 0, 0, 0, 0, 30, 30, 30},          // A3: policy 1 is 10 days old, not an accident
            {1, 740, 3000, 2, 2, 5000, 3000, 500, 1, 0, 1, 900, 0, 30, 30, 30},        // A4: accident, then cancelled at minute 900
            {1, 800, 2000, 1, 1, 3000, 2000, 500, 1, 0, 2, 0, 0, 30, 30, 30}};         // A5: accident, approved, then the hospital goes silent
        makeReqs(); Res r = run("EDF");
        String[] what = {"arrives", "review starts", "decided", "dropped", "cancelled, hold released", "hold expired"};
        for (long[] e : r.log) {
            String who = e[1] <= DROP ? KIND[req[(int) e[2]][1]] + "#" + e[2] + " of A" + req[(int) e[2]][0] : "A" + e[2];
            String extra = e[1] == DECIDE ? String.format(": %s Rs %,d%s", WHY[(int) e[4]], e[3], e[5] < 0 ? " (by rules, no reviewer)" : " (reviewer " + e[5] + ")") : "";
            System.out.printf("  %s  %-10s %s%s%n", hm(e[0]), who, what[(int) e[1]], extra);
        }
        System.out.printf("  policy 0: sum insured Rs %,d, paid Rs %,d, held Rs %,d | policy 1: paid Rs %,d, held Rs %,d%n", polSi[0], settled[0], heldSum[0], settled[1], heldSum[1]);
        ledger(r.log, false, true); System.out.printf("  ledger: %,d checks, %d failed%n", checks, fails);
    }
    public static void main(String[] args) throws IOException {
        System.out.println("== Tiny world: 2 policies, 6 stays, 1 reviewer, earliest deadline first ==");
        tiny();
        world(127, 150, 1000, 30, 2);
        int nP = 0, nE = 0, nD = 0; for (int[] q : req) { if (q[1] == 0) nP++; else if (q[1] == 1) nE++; else nD++; }
        System.out.printf("%n== Full world: 150 family policies, 1,000 stays over 30 days, %d pre-auths + %d enhancements + %d discharges, 2 reviewers ==%n", nP, nE, nD);
        System.out.println("policy        |   P<=60 | P p90 |  D<=180 | D p90 | D mean | rules | part/init/PED/exh | shocks | over | policies | busy");
        long totC = 0, totF = 0; Res keep = null;
        for (String pol : new String[]{"FIFO", "EDF", "EDF_NO_RULES", "EDF_NO_HOLDS"}) {
            Res r = run(pol); report(pol, r);
            if (!pol.equals("EDF_NO_HOLDS")) { ledger(r.log, pol.equals("FIFO"), !pol.equals("EDF_NO_RULES")); totC += checks; totF += fails; }
            if (pol.equals("EDF")) keep = r;
        }
        System.out.printf("ledger on FIFO, EDF, EDF_NO_RULES: %,d checks, %d failed (EDF_NO_HOLDS breaks the balance rule on purpose, so it is only measured)%n", totC, totF);
        System.out.println("\n== Planted bugs (each run under EDF; the ledger must fail at least one check) ==");
        String[] bugs = {"HOLD_KEPT_AFTER_CANCEL", "OWN_HOLD_COUNTED_TWICE", "PROPORTION_ON_PHARMACY", "NO_PROPORTIONATE_DEDUCTION", "COPAY_IGNORED", "CONSUMABLES_PAID",
                         "WAIT_30_OFF_BY_ONE", "HOLDS_NEVER_EXPIRE", "QUEUE_FIFO_NOT_EDF", "FINAL_CAPPED_AT_HOLD", "TAKES_BLOCKED"};
        int caught = 0;
        for (String b : bugs) { BUG = b; Res r = run("EDF"); BUG = ""; ledger(r.log, false, true); caught += fails > 0 ? 1 : 0; System.out.printf("  %-27s %,7d failed checks%s%n", b, fails, fails > 0 ? "" : "  NOT CAUGHT"); }
        System.out.printf("caught %d of %d%n", caught, bugs.length);
        if (args.length > 0) try (PrintWriter w = new PrintWriter(args[0])) {
            for (int p = 0; p < polSi.length; p++) w.println("P " + polSi[p] + " " + polCopay[p] + " " + polStart[p]);
            for (int[] x : adm) { StringBuilder sb = new StringBuilder("A"); for (int v : x) sb.append(' ').append(v); w.println(sb); }
            for (int q = 0; q < req.length; q++) w.println("Q " + req[q][0] + " " + req[q][1] + " " + req[q][2] + " " + req[q][3] + " " + keep.decT[q] + " " + keep.amt[q] + " " + keep.why[q] + " " + keep.rv[q]);
        }
    }
}
```

Real output (JDK 21):

```text
== Tiny world: 2 policies, 6 stays, 1 reviewer, earliest deadline first ==
  d0 10:00  P#0 of A0  arrives
  d0 10:00  P#0 of A0  decided: FULL Rs 39,000 (by rules, no reviewer)
  d0 11:00  P#1 of A1  arrives
  d0 11:00  P#1 of A1  review starts
  d0 11:40  P#1 of A1  decided: FULL Rs 156,000 (reviewer 0)
  d0 11:40  P#2 of A2  arrives
  d0 11:40  P#2 of A2  review starts
  d0 12:00  P#3 of A3  arrives
  d0 12:00  P#3 of A3  decided: INITIAL_WAIT Rs 0 (by rules, no reviewer)
  d0 12:15  P#2 of A2  decided: PARTIAL Rs 105,000 (reviewer 0)
  d0 12:20  P#4 of A4  arrives
  d0 12:20  P#4 of A4  decided: FULL Rs 17,600 (by rules, no reviewer)
  d0 13:20  P#5 of A5  arrives
  d0 13:20  P#5 of A5  decided: FULL Rs 5,600 (by rules, no reviewer)
  d0 15:00  A4         cancelled, hold released
  d1 22:00  E#6 of A0  arrives
  d1 22:00  E#6 of A0  review starts
  d1 22:30  E#6 of A0  decided: PARTIAL Rs 39,000 (reviewer 0)
  d4 10:00  D#8 of A0  arrives
  d4 10:00  D#8 of A0  review starts
  d4 10:20  D#8 of A0  decided: PARTIAL Rs 39,000 (reviewer 0)
  d5 11:40  D#9 of A2  arrives
  d5 11:40  D#9 of A2  review starts
  d5 12:05  D#9 of A2  decided: PARTIAL Rs 105,000 (reviewer 0)
  d6 11:00  D#10 of A1 arrives
  d6 11:00  D#10 of A1 review starts
  d6 11:30  D#10 of A1 decided: FULL Rs 156,000 (reviewer 0)
  d15 13:20  A5         hold expired
  policy 0: sum insured Rs 300,000, paid Rs 300,000, held Rs 0 | policy 1: paid Rs 0, held Rs 0
  ledger: 197 checks, 0 failed

== Full world: 150 family policies, 1,000 stays over 30 days, 1000 pre-auths + 343 enhancements + 881 discharges, 2 reviewers ==
policy        |   P<=60 | P p90 |  D<=180 | D p90 | D mean | rules | part/init/PED/exh | shocks | over | policies | busy
FIFO          |   90.4% |    58 |   98.2% |   115 |   57.0 |   756 |   19/  45/110/ 39 |      0 |    0 |        0 |   49%
EDF           |   93.6% |    53 |   94.5% |   153 |   67.0 |   756 |   19/  45/110/ 39 |      0 |    0 |        0 |   49%
EDF_NO_RULES  |   21.2% |   358 |   29.5% |   539 |  292.4 |     0 |   19/  45/110/ 39 |      0 |    0 |        0 |   84%
EDF_NO_HOLDS  |   93.6% |    53 |   94.1% |   156 |   67.9 |   756 |   20/  45/110/ 16 |     33 |  113 |       22 |   50%
ledger on FIFO, EDF, EDF_NO_RULES: 1,249,528 checks, 0 failed (EDF_NO_HOLDS breaks the balance rule on purpose, so it is only measured)

== Planted bugs (each run under EDF; the ledger must fail at least one check) ==
  HOLD_KEPT_AFTER_CANCEL          324 failed checks
  OWN_HOLD_COUNTED_TWICE          370 failed checks
  PROPORTION_ON_PHARMACY        3,219 failed checks
  NO_PROPORTIONATE_DEDUCTION    3,997 failed checks
  COPAY_IGNORED                 1,039 failed checks
  CONSUMABLES_PAID              1,986 failed checks
  WAIT_30_OFF_BY_ONE            6,387 failed checks
  HOLDS_NEVER_EXPIRE           15,324 failed checks
  QUEUE_FIFO_NOT_EDF              189 failed checks
  FINAL_CAPPED_AT_HOLD            564 failed checks
  TAKES_BLOCKED                   274 failed checks
caught 11 of 11
```

**The tiny world** shows every rule in 28 lines:
- A0's room is ₹5,000 a day but the cap is ₹3,000 (1% of ₹3 lakh). For 3 estimated days: room 9,000, associated 30,000 × 3/5 = 18,000, pharmacy 12,000, consumables 0: **₹39,000**, under ₹1 lakh, so the rules approve it at once.
- A1 (₹1,56,000) needs a reviewer: approved in full at 11:40. A2, the same family, asks for ₹1,25,000, but only 3,00,000 − 39,000 − 1,56,000 = **₹1,05,000** is free: **PARTIAL**. That is the floater rule doing its job.
- A3: policy 1 is 10 days old and this is not an accident: **INITIAL_WAIT**, decided by rules with no reviewer. A4 is an accident, so the same policy approves it: (2 × 11,000) × 80% = ₹17,600 after the 20% co-pay; it is cancelled at 15:00 and the hold goes back.
- A0's enhancement asks for 4 days (₹64,000), but A1 and A2 hold the rest: it stays at **₹39,000** (39,000 own hold + 0 free). Its discharge pays ₹39,000; the patient pays the rest. After A2 and A1 are discharged, policy 0 has paid exactly **₹3,00,000**, its whole sum insured.
- A5's hospital never sends a bill: the ₹5,600 hold expires at day 15, 13:20.

**The full world (the same 2,224 requests under 4 policies).** Columns: P<=60 = pre-auths decided within 60 minutes; D<=180 = discharges within 180; p90 = 90th percentile wait in minutes; rules = pre-auths decided with no reviewer; part/init/PED/exh = partial approvals and the three denial reasons; shocks; over = decisions that left a policy with paid + held above its SI; busy = reviewer time ÷ the 30 days.
- **FIFO:** 90.4% of pre-auths on time, 98.2% of discharges.
- **EDF:** pre-auths improve to **93.6%**, but discharges **fall to 94.5%** (p90 115 → 153 minutes). With a 60-minute deadline for pre-auths and 180 for discharges, EDF almost always serves the pre-auth first, so discharges wait behind every new admission in the day peak. Deadlines are only fair if they measure the same harm: a patient waiting in a bed to go home is harm too. A better rule serves by **time left before the deadline** with a floor, or keeps one reviewer for discharges.
- **EDF_NO_RULES** (every request to a reviewer): reviewers are 84% busy instead of 49%, and only **21.2%** of pre-auths and 29.5% of discharges are on time (mean discharge wait 292 minutes). **Approval by rules matters more than the queue order.**
- **EDF_NO_HOLDS** (check only paid money, ignore promises): fewer pre-auths are refused as exhausted (16 vs 39), which looks kinder, but 113 decisions promised more than the balance on 22 policies, and **33 patients were shocked at discharge**. Holds turn a surprise at the exit into an honest answer at the entrance.

**The planted bugs** (all run under `EDF`):
- `HOLDS_NEVER_EXPIRE` (15,324 failed checks): silent stays lock family money forever.
- `WAIT_30_OFF_BY_ONE` (6,387): day 30 is still treated as waiting; every later balance in those families changes.
- `NO_PROPORTIONATE_DEDUCTION` (3,997), `PROPORTION_ON_PHARMACY` (3,219), `CONSUMABLES_PAID` (1,986), `COPAY_IGNORED` (1,039): wrong amounts.
- `FINAL_CAPPED_AT_HOLD` (564): the final bill is limited to the pre-auth even when the family has money; the patient pays what the policy should.
- `OWN_HOLD_COUNTED_TWICE` (370): an enhancement counts its own hold as "used by someone", so it can never grow.
- `HOLD_KEPT_AFTER_CANCEL` (324): a cancelled stay keeps its money held.
- `TAKES_BLOCKED` (274): a reviewer decides a discharge before its pre-auth.
- `QUEUE_FIFO_NOT_EDF` (189): the queue order isn't the one configured.

**The independent Python check** (run on the dump of the same full world):

```python
# Independent check for System Design Day 127: re-runs the FULL EDF policy in Python on the dumped world and compares every request
import sys, random
P, A, Q = [], [], []
for line in open(sys.argv[1]):
    f = line.split()
    if f[0] == 'P': P.append(tuple(map(int, f[1:])))
    elif f[0] == 'A': A.append(tuple(map(int, f[1:])))
    else: Q.append(tuple(map(int, f[1:])))
DAY, EXPIRE, STP, REV = 1440, 15 * 1440, 100_000, 2
def pays(a, days):                                       # my own reading of the rules, in whole rupees
    pol, _, rent, _, _, assoc, ph, *_ = A[a]; si, copay, _ = P[pol]; cap = si // 100
    room = days * min(rent, cap); assoc *= days
    if rent > cap: assoc = assoc * cap // rent
    total = room + assoc + ph * days
    return total * (100 - copay) // 100
mine = {}                                                # request -> (decision minute, amount, reason, reviewer)
paid = [0] * len(P); held = {}                           # held: admission -> amount (open stays only)
state = ['new'] * len(A); expiry = {}; cancel_due = set(); pdone = {}
by_adm = {}
for q, (a, k, t, rv, *_) in enumerate(Q): by_adm.setdefault(a, []).append(q)
def free(pol, skip):
    return max(0, P[pol][0] - paid[pol] - sum(v for a2, v in held.items() if A[a2][0] == pol and a2 != skip))
def ready(q):
    a, k = Q[q][0], Q[q][1]
    return all(o in mine for o in by_adm[a] if Q[o][1] < k)
waiting = []; busy = [None] * REV
def decide(q, t, rv):
    a, k = Q[q][0], Q[q][1]; pol = A[a][0]; since = A[a][1] // DAY - P[pol][2]
    if k == 0 and not A[a][8] and since < 30: amt, why = 0, 2
    elif k == 0 and A[a][9] and since < 1095: amt, why = 0, 3
    else:
        want = pays(a, A[a][3] if k == 0 else A[a][4]); amt = min(want, free(pol, a)); why = 4 if (k == 0 and amt == 0) else (1 if amt < want else 0)
    mine[q] = (t, amt, why, rv)
    if why >= 2:
        state[a] = 'denied'; held.pop(a, None)
        for o in [o for o in waiting if Q[o][0] == a]: waiting.remove(o)
    elif k < 2:
        state[a] = 'open'; held[a] = amt; expiry[a] = t + EXPIRE
        if k == 0: pdone[a] = t
        if k == 0 and a in cancel_due: state[a] = 'closed'; held.pop(a)
    else:
        state[a] = 'closed'; held.pop(a); paid[pol] += amt
arrivals = sorted(range(len(Q)), key=lambda q: (Q[q][2], q)); i = 0
end = max(x[2] for x in Q) + 30 * DAY
for t in range(end):
    for v in range(REV):
        if busy[v] and busy[v][1] == t: decide(busy[v][0], t, v); busy[v] = None
    for a in [a for a, e in expiry.items() if e == t and state[a] == 'open']: state[a] = 'closed'; held.pop(a)
    for a, x in enumerate(A):
        if x[10] == 1 and x[11] == t:
            if a in pdone:
                if state[a] == 'open': state[a] = 'closed'; held.pop(a)
            else: cancel_due.add(a)
    while i < len(arrivals) and Q[arrivals[i]][2] == t:
        q = arrivals[i]; i += 1; a = Q[q][0]
        if state[a] in ('closed', 'denied'): continue
        if Q[q][1] == 0 and not A[a][9] and pays(a, A[a][3]) <= STP: decide(q, t, -1)
        else: waiting.append(q)
    for v in range(REV):
        if busy[v] is None:
            cands = [q for q in waiting if ready(q)]
            if not cands: break
            q = min(cands, key=lambda q: (Q[q][2] + (180 if Q[q][1] == 2 else 60), q)); waiting.remove(q); busy[v] = (q, t + Q[q][3])
java = {q: tuple(x[4:8]) for q, x in enumerate(Q) if x[4] >= 0}
diff = sum(1 for q in set(java) | set(mine) if java.get(q) != mine.get(q))
print(f'requests: {len(Q):,}; decided by Java {len(java):,}, by Python {len(mine):,}; compared (minute, amount, reason, reviewer); differ: {diff}')
print(f'money paid recomputed in Python: Rs {sum(paid):,}; holds left open: {len(held)}')
r = random.Random(127); bad = dict(java)
for q in r.sample(sorted(bad), 100): t, amt, why, rv = bad[q]; bad[q] = (t, amt + 1, why, rv)
print('test of the test (the amount changed on 100 random decisions of a copy): differ:', sum(1 for q in bad if bad[q] != mine.get(q)))
```

Real output:

```text
requests: 2,224; decided by Java 1,981, by Python 1,981; compared (minute, amount, reason, reviewer); differ: 0
money paid recomputed in Python: Rs 50,111,627; holds left open: 0
test of the test (the amount changed on 100 random decisions of a copy): differ: 100
```

## 10. Deep dive: never promise the same money twice
- **One transaction per decision:** read the policy's balance row `FOR UPDATE` (or with a version), compute available = SI − paid − other holds, write the hold and the decision, commit. A second reviewer for the same family waits a few milliseconds and then sees the first hold.
- **Or a conditional update:** `UPDATE policy_balance SET held = held + ?, version = version + 1 WHERE policy_no = ? AND version = ? AND paid + held + ? <= sum_insured`. Zero rows means someone else changed the balance: re-read and decide again.
- **Own hold back first:** for an enhancement or a discharge, available = free money + this stay's own hold (the planted bug `OWN_HOLD_COUNTED_TWICE` is the mistake of forgetting that).
- **Idempotency:** the hospital's retry of a pre-auth must not create a second stay with a second hold: a unique idempotency key per request.
- **Every hold has an end:** discharge, cancellation or expiry. A daily job lists holds older than the expiry and releases them, logged ([HLD Day 42](day-42-hotel-reservation-system.md) has the same idea for unpaid room holds).

## 11. Deep dive: the rules engine
- **Rules as data, versioned:** each product version has its caps, co-pay, waiting periods and non-payable list; a decision records which version it used.
- **Order matters:** non-payables out first, then caps and proportionate deduction, then co-pay, then the balance. Changing the order changes the rupees (co-pay before a cap gives a different answer).
- **Integer money:** whole rupees (or paise) with a stated rounding (lab: round down at each step); never `double`.
- **Explain every rupee:** each step writes a deduction line ("associated charges × 3,000 ÷ 5,000: −₹12,000, room-rent cap"). The letter, the hospital screen and the audit read the same lines.
- **Test with tables:** a few hundred hand-checked bills per product version, run on every rule change (the lab's ledger is the same idea in miniature).

## 12. Deep dive: the clock
- **Two deadlines, two harms:** admission (the patient may not be admitted without it) and discharge (the patient sits in a bed, the hospital can't use it). The lab shows EDF favouring the shorter deadline; measure both and tune.
- **STP first:** the biggest lever (21% → 94% on time in the lab). Rules decide small, clean cases; reviewers keep the hard ones.
- **Queries pause the clock** (from memory, a common rule): asking the hospital for a missing document stops the deadline until they answer; record it, or the report hides real delays.
- **Staff for the peak:** Little's law at the peak rate, not the day's average (87 at once vs about 43 on average from the same numbers).
- **Alarms:** a request with 10 minutes left goes to a supervisor; a deadline missed is visible on the board.

## 13. Failures
- **Two decisions for one family at once:** the balance row lock or version check serialises them; the second one sees the first hold.
- **The hospital resends a request:** the idempotency key returns the first request.
- **The decision service crashes after computing, before committing:** nothing was written; the request is still WAITING and is picked again.
- **The hold-expiry job dies:** holds stay longer than they should (families see less money); alarm on the oldest open hold and re-run; expiry is idempotent (release only if still open).
- **The rules engine has a bug:** decisions record the rule version, so affected decisions can be found and re-computed; the money difference becomes a correction entry in the balance ledger, never an edit.
- **Documents fail to upload:** the request stays WAITING with a query; the clock pauses only for a formal query, not for our own outage.
- **The whole system is down at night:** the hospital admits emergencies anyway (from memory, cashless rules let emergencies proceed and be authorised later); requests are queued and decided on recovery, oldest deadline first.

## 14. Java built-ins used today, explained
- **`TreeSet<Integer>` with a `Comparator`:** the waiting queue, kept in FIFO or EDF order; the first ready element is the next job.
- **`PriorityQueue<int[]>`** for hold expiries, with **lazy deletion**: an entry is ignored when the stay's current expiry is different (the hold was renewed or closed).
- **`Comparator.comparingInt(...).thenComparingInt(...)`:** (deadline, id) as a chain of keys.
- **`Math.floorDiv(long, long)`** in the ledger: rounding down written explicitly; for non-negative money it equals `/`.
- **`long` money:** ₹10 lakh × 10 days × rates fits easily; `int` would also fit here, but the habit avoids silent overflow on bigger policies.
- **`java.util.function.IntPredicate` and `IntToLongFunction`:** the ledger's "ready" test and queue key as small functions.
- **`Random(127)`:** the same world every run, so the 4 policies see identical requests and the output is reproducible.

## 15. Common mistakes
1. **Checking only paid money:** approvals that ignore other open promises over-commit family floaters (113 such decisions in the lab).
2. **Counting the stay's own hold against itself** on an enhancement.
3. **Capping the final bill at the pre-auth** when the family still has balance.
4. **Holds that never end:** silent hospitals lock money forever.
5. **Applying proportionate deduction to everything,** including pharmacy.
6. **`double` for rupees,** or rounding differently in the letter and in the payment.
7. **One queue order for all request kinds** without measuring each kind's deadline.
8. **Sending everything to humans:** reviewers become the bottleneck (84% busy, 21% on time in the lab).
9. **Editing past decisions** instead of adding correction entries.

## 16. Every-corner checklist
- [ ] Room rent exactly at the cap: no proportionate deduction.
- [ ] Rent above the cap: associated charges cut by cap ÷ rent; pharmacy not cut; consumables 0.
- [ ] Policy day 29 vs day 30 for the initial waiting period; accidents exempt.
- [ ] PED with 1,094 vs 1,095 days.
- [ ] Available balance 0 at pre-auth: EXHAUSTED, no hold, nothing more sent for that stay.
- [ ] Enhancement smaller than the current hold: the hold shrinks (lab rule).
- [ ] Discharge bill bigger than the hold, balance free: pays more than the pre-auth.
- [ ] Discharge and enhancement in the same minute: the discharge waits until the enhancement is decided.
- [ ] Cancel before the pre-auth decision: the hold is released the moment it is created.
- [ ] A hold renewed by an enhancement: the old expiry is ignored.
- [ ] Two family members decided in the same minute: paid + held ≤ SI after each.
- [ ] Every stay ends closed or denied; no hold left.

## 17. Interview questions with answers
1. **How do you stop over-approval on a family floater?** Holds: available = SI − paid − other open holds, computed and applied in one transaction per policy (row lock or version check).
2. **How is the payable amount computed?** Non-payables out, room capped, associated charges cut by cap ÷ rent, pharmacy as is, co-pay, then the balance; integer rupees, each step a deduction line.
3. **How do you meet a 1-hour target?** Rules decide clean small cases at once; the rest go to a deadline-ordered queue with alarms; staff for the peak by Little's law.
4. **What if the hospital never sends the bill?** The hold expires after a set time (lab: 15 days) and is released by an idempotent job.
5. **Why not just approve and settle later?** Without holds, the family's other stay may use the money first, and the patient learns at discharge (33 shocks in the lab).
6. **How do you make decisions auditable?** Versioned rules, recorded inputs and deduction lines, an append-only balance ledger, corrections as new entries.
7. **Is this a scaling problem?** No: about 3 requests a minute. It is a correctness, rules and staffing problem.
8. **How do retries from hospitals stay safe?** An idempotency key per request, unique in the database.

## 18. Scenario-based questions
1. **"Discharges are taking 4 hours every afternoon."** Pre-auths win the queue in the day peak (the lab's EDF effect); reserve reviewers for discharges, rank by time left, and widen the rules for clean final bills.
2. **"A family's second admission was denied as exhausted, but the first patient went home last week."** The first stay's hold wasn't released at discharge, or the discharge decision wasn't recorded; check the balance ledger for an open hold on a closed stay.
3. **"A patient was approved ₹2 lakh but paid only ₹80,000 at discharge."** Either the bill grew items that aren't payable, or the balance check ignored holds; the deduction lines tell which.
4. **"Hospitals complain that approvals ignore their room upgrades."** Proportionate deduction: explain the cap ÷ rent cut on the letter, and show the payable room category at admission.
5. **"After a rules release, 300 claims were paid wrong."** Find them by rule version, re-compute, and post correction entries; add the failing bills to the regression table.

## 19. Practice tasks and quick revision
**Practice:** [day-127-practice-problems.md](day-127-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Tasks:**
1. Add a queue order that ranks by "minutes left before the deadline" and find the one that keeps both pre-auths and discharges above 95% on time.
2. Make one reviewer discharge-only and compare with EDF.
3. Add a "query" state that pauses the clock until the hospital answers, and report waits with and without the paused time.

**Quick revision:**
- Available = SI − paid − other open holds; one transaction per policy.
- E and D get their own hold back; D settles and frees; cancel and expiry free.
- Payable: non-payables out, room cap, associated × cap ÷ rent, pharmacy as is, co-pay, then balance.
- Waiting: 30 days (not accidents); PED 36 months; denials end the stay.
- Rules first (93.6% vs 21.2% on time); EDF helped pre-auths and hurt discharges.
- No holds: 113 over-promised decisions, 33 shocks.
- Related: wallet balances in [HLD Day 88](day-88-digital-wallet-balance-transfers.md); room holds in [HLD Day 42](day-42-hotel-reservation-system.md); workflows in [HLD Day 53](day-53-workflow-orchestration-engine.md); the clinic queue in [HLD Day 117](day-117-doctor-appointments-and-live-clinic-queue.md); ambulances to hospitals in [HLD Day 126](day-126-ambulance-dispatch-with-triage-and-nearest-free-unit.md).
