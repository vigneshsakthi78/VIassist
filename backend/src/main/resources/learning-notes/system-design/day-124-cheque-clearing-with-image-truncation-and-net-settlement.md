# System Design Day 124: Cheque Clearing with Image Truncation and Net Settlement: Codelines, Duplicates, Stale Dates, Return Deadlines and One Transfer per Bank, like India's CTS

**Goal:**
- Design the system end to end: the **presenting bank** scans a cheque (images plus the **codeline**), sends it to the **clearing house**, which checks it and sends it to the **drawee bank** (the bank the cheque is drawn on). The drawee bank **pays or returns** it before a **deadline**. At the end, every bank's **net position** is settled with **one transfer per bank**. The scale is a few lakh to 20 lakh cheques a day.
- Understand the core idea in two parts:
  - **Truncation:** the paper stops at the first bank, and only images and data travel. Clearing now takes hours instead of days.
  - **Multilateral netting:** instead of one payment for each cheque, every bank pays or receives **one** amount. That amount is everything it received minus everything it paid. The amounts always add up to zero.
- Know the trade-offs:
  - Gross vs bilateral vs multilateral settlement.
  - Batch sessions vs real-time payment.
  - What a missed deadline means: here it is **deemed paid**, and the drawee bank carries the loss.
  - Where to catch duplicates.
  - Why "3 months" is a calendar rule, not 90 days.
- Know the numbers:
  - 20 lakh cheques a day, worth ₹12,000 crore.
  - 556 cheques a second at the end of a session.
  - 45 KB of images per cheque, so 90 GB a day and 225 TB over 10 years.
  - Up to 2 million gross payments become 19,900 bilateral payments or **200** multilateral ones.
- Ready for: "Design a cheque clearing system", "What is netting and why does it save money?", "How do you stop a cheque being paid twice?", "What happens if a bank doesn't answer in time?", "Why keep the images for years?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8–9 Dec 2026 (IST). They use only the JDK. The box has 8 CPUs that other programs may share.
- No real clearing data was used:
  - **The rules are my own example rules,** a simplification of how I remember India's Cheque Truncation System (CTS) working (from memory). The rules:
    - A 9-digit MICR code: 3 digits for the city, 3 for the bank, 3 for the branch.
    - A cheque is valid for 3 months from its date, and post-dated cheques are refused.
    - A duplicate is the same drawee bank, account and cheque number.
    - The drawee bank checks stop payment first, then the signature, then funds, in the order the cheques arrived.
    - The return deadline is 180 minutes. A bank that answers later is **deemed to have paid**.
  - The real system has many more return reasons, separate sessions for presentment and returns, a CTS-2010 standard for cheque paper, and more. Those are also from memory.
  - The sizes in the estimates (20 lakh cheques, ₹60,000 average, 45 KB images, 4% net share, 2% returns) are my assumptions, near public figures I remember.
- `ClearEst` and `ClearSim` print the same output every run: the same md5 on 6 runs (`0c26a1da` and `e13a4723`). The pasted outputs are a 7th run.
- **The simulation (`ClearSim`), with its checks:** 40 banks with 2,000 accounts each (balances from ₹5,000 to ₹2 crore) and 200,000 cheques in one session. The generator plants the hard cases on purpose:
  - 0.5% are presented a second time, sometimes by another bank.
  - 1 in 300 has a misread codeline.
  - Some are dated just around the 3-month line, and some are post-dated.
  - The last bank answers late half the time.
  - Checks are **recomputed from scratch** for every cheque:
    - Codeline and both date rules (computed with `YearMonth`, not with the code's own date function).
    - Duplicates, taken from the generator's own labels.
    - A replay of every balance (no account goes below zero, and a funds return really lacked funds).
    - Deadlines.
    - Net positions computed in a second way, the zero sum, and the transfer counts.
  - **0 failed checks.** **10 planted bugs** must each fail a check.
- **An independent check:** `xcheck.py` reads the dumped balances and cheques and replays the whole session in plain Python. It is built differently from the Java: a regular expression for the codeline, `calendar.monthrange` for month ends, one pass in presentment order instead of one inbox per bank, and net positions from a bank × bank matrix. It compares every state and position (section 9). A **test of the test** flips 100 states and 1 position, and the check must find exactly 101.
- **What I changed after a run:**
  - **My first balances made the world silly:** about 60% of cheques came back for lack of funds, so the funds rule swamped everything else. I widened balances to ₹5,000 to ₹2 crore. Funds returns are still **15.6%**, much higher than real life (from memory, total returns are a few percent). I kept that on purpose, so that the funds rule and the order of payments really matter.
  - **My first month-end example was wrong:** I used a date where both rules agreed. The example is now **today 2026-05-31, cheque dated 2026-02-28**. Date + 3 months = 05-28, so the cheque has expired. But "today − 3 months" = 02-28, which would still call it valid. Both calculations are done by `java.time` in the program.
  - **Two planted bugs act the same:** `LATE_RETURN_ACCEPTED` (the deadline is not checked) and `DEEMED_AS_RETURNED` (late answers are mapped to "returned") both leave a late return in place, and both fail 435 times. I kept both because they are two different ways people get this wrong in code. They are not two different powers of the checks.

---

## 1. The problem
> **In one line:** move money for lakhs of paper cheques between banks in a few hours, without moving the paper. Pay each cheque at most once, only when it is valid and funded, and settle each bank with a single payment.
>
> **Picture:** at a school fair, children buy from each other's stalls with paper slips. Nobody runs coins to every stall after each slip. At the end, the teacher adds up what each stall earned and spent. Each stall then pays or receives **one** amount, and all those amounts add up to zero.

Before truncation (from memory): paper cheques went by courier to a clearing house and on to the drawee bank. Outstation cheques took days. With CTS, the presenting bank keeps the paper and sends images plus data, and clearing finishes the same day or the next.

## 2. Key definitions
- **Drawer:** the person who writes the cheque. **Payee:** who it is paid to.
- **Drawee bank:** the bank that holds the drawer's account and pays. **Presenting bank:** the payee's bank, which collects the money.
- **MICR codeline:** the machine-readable line at the bottom of a cheque: the cheque number, the 9-digit MICR code (city, bank, branch), the account and a transaction code. In the lab, MICR = 3 digits city + 3 digits bank + 3 digits branch.
- **Truncation:** the paper stops at the presenting bank, and an image stands in for it.
- **Session:** a window in which cheques are presented, followed by a window for returns.
- **Return:** the drawee bank refuses to pay, with a reason: funds, stop payment, signature, and so on.
- **Deemed paid:** in my rule, a cheque with no valid return before the deadline counts as paid, and the drawee bank must pay it.
- **Stale cheque:** presented after its validity has ended (3 months from its date in India, from memory). **Post-dated cheque:** its date is in the future.
- **Net position:** what a bank receives (cheques it presented that were paid) minus what it pays (cheques drawn on it that were paid).
- **Gross, bilateral and multilateral settlement:**
  - Gross: one payment for each cheque.
  - Bilateral: one payment for each pair of banks.
  - Multilateral: one payment for each bank, to or from the clearing house.

## 3. Step 1: requirements
**Functional:**
1. Presenting banks upload cheque images and codeline data in a session.
2. The clearing house validates the codeline, the dates and duplicates, and routes each cheque to its drawee bank.
3. Drawee banks answer pay or return (with a reason) for each cheque before the return deadline.
4. A cheque with no answer by the deadline is deemed paid.
5. Compute each bank's net position and send settlement instructions to the central bank (from memory, the RBI settles in the banks' accounts).
6. Tell presenting banks about returns, so they can debit their customers again or tell them.
7. Keep images and every decision for years, for disputes and audits.

**Non-functional:**
- **Exactly once:** a cheque is never paid twice, even when the same image is uploaded again.
- **Correct money:** amounts are in paise (`long`), never `double`. The net positions add up to exactly zero.
- **Deadlines are hard:** the session closes on time.
- **Security:** every image is signed by the presenting bank (from memory, CTS uses PKI) and nobody can change it in transit.
- **Availability during the session windows,** with a disaster-recovery site.
- **Audit:** who sent what, when, and with which signature.

**Out of scope:** fraud scoring of images in depth (I mention it in section 12), and real-time payments (UPI, IMPS). For a wallet with live balances, see [System Design Day 88](day-88-digital-wallet-balance-transfers.md).

## 4. Step 2: estimates
```java
// Estimates for System Design Day 124 (all inputs are my assumptions, stated in the lesson)
public class ClearEst {
    public static void main(String[] a) {
        long perDay = 2_000_000, banks = 200; double avgRs = 60_000;
        System.out.println("1. Volume (one clearing grid)");
        System.out.printf("  %,d cheques a day, average Rs %,.0f -> Rs %,.0f crore cleared a day%n", perDay, avgRs, perDay * avgRs / 1e7);
        double sessionH = 2.0, peakShare = 0.5;
        System.out.printf("  presentment window %.0f h, half of it in the last 30 min: %,.0f cheques/s average, %,.0f/s at the end%n", sessionH, perDay / (sessionH * 3600), perDay * peakShare / 1800);
        System.out.println("2. Images (front grey 30 KB + front black-and-white 10 KB + back black-and-white 5 KB = 45 KB a cheque)");
        double kb = 45, dayGB = perDay * kb / 1e6;
        System.out.printf("  %.0f GB a day in; %.1f TB a year; 10 years kept: %.0f TB (x3 copies: %.0f TB)%n", dayGB, dayGB * 250 / 1e3, dayGB * 250 * 10 / 1e3, dayGB * 250 * 30 / 1e3);
        System.out.printf("  upload rate at the end of the session: %,.0f cheques/s x 45 KB = %.0f MB/s = %.1f Gbit/s%n", perDay * peakShare / 1800, perDay * peakShare / 1800 * kb / 1e3, perDay * peakShare / 1800 * kb * 8 / 1e6);
        System.out.println("3. Physical clearing (before truncation) vs images");
        System.out.printf("  couriers moving %,d paper cheques a day between cities: 2-3 days; images over the network: hours (T+0 or T+1)%n", perDay);
        System.out.println("4. Settlement: gross vs net");
        System.out.printf("  gross: %,d payments (one per cheque); bilateral net: at most %,d (one per pair of banks); multilateral net: at most %,d (one per bank, to or from the clearing house)%n", perDay, banks * (banks - 1) / 2, banks);
        double netShare = 0.04;
        System.out.printf("  if the net amounts are %.0f%% of the gross Rs %,.0f crore: banks need Rs %,.0f crore of liquidity instead of the gross%n", netShare * 100, perDay * avgRs / 1e7, perDay * avgRs * netShare / 1e7);
        System.out.println("5. Returns");
        double ret = 0.02;
        System.out.printf("  %.0f%% returned = %,.0f return records a day; deadline 3 h after presentment closes: %.0f returns/s on average%n", ret * 100, perDay * ret, perDay * ret / (3 * 3600));
    }
}
```

Real output (JDK 21):

```text
1. Volume (one clearing grid)
  2,000,000 cheques a day, average Rs 60,000 -> Rs 12,000 crore cleared a day
  presentment window 2 h, half of it in the last 30 min: 278 cheques/s average, 556/s at the end
2. Images (front grey 30 KB + front black-and-white 10 KB + back black-and-white 5 KB = 45 KB a cheque)
  90 GB a day in; 22.5 TB a year; 10 years kept: 225 TB (x3 copies: 675 TB)
  upload rate at the end of the session: 556 cheques/s x 45 KB = 25 MB/s = 0.2 Gbit/s
3. Physical clearing (before truncation) vs images
  couriers moving 2,000,000 paper cheques a day between cities: 2-3 days; images over the network: hours (T+0 or T+1)
4. Settlement: gross vs net
  gross: 2,000,000 payments (one per cheque); bilateral net: at most 19,900 (one per pair of banks); multilateral net: at most 200 (one per bank, to or from the clearing house)
  if the net amounts are 4% of the gross Rs 12,000 crore: banks need Rs 480 crore of liquidity instead of the gross
5. Returns
  2% returned = 40,000 return records a day; deadline 3 h after presentment closes: 4 returns/s on average
```

**What the numbers say:**
- Traffic is small for a modern system: 556 cheques a second is modest. The **storage** (225 TB over 10 years) and the **deadlines** are the real design problems.
- Netting is the big win. In the lab, banks move **2.5%** of the gross value. In the estimate, a 4% share means ₹480 crore of liquidity instead of ₹12,000 crore.

## 5. Step 3: the API
Between banks and the clearing house. The real protocol is file-based and signed (from memory); this is the idea:
```text
POST /sessions/{sessionId}/presentments        (presenting bank; a signed batch)
  [{ itemId, micr, account, chequeNo, txCode, amountPaise, chequeDate, images: [frontGrey, frontBW, backBW], signature }]
  -> per item: ACCEPTED | REJECTED (CODELINE | POSTDATED | STALE | DUPLICATE)
GET  /sessions/{sessionId}/inward?bank=B       (drawee bank; its inward cheques)
POST /sessions/{sessionId}/returns             (drawee bank, before the deadline)
  [{ itemId, reason: FUNDS | STOP | SIGNATURE | ..., signature }]  -> ACCEPTED | TOO_LATE
GET  /sessions/{sessionId}/positions           (after close) -> { bank: netPaise }, sum = 0
```
- **Idempotency:** `itemId` is chosen by the presenting bank. Uploading the same batch again returns the same answers. See [Low-Level Design Day 46](../low-level-design/day-46-idempotency-keys.md). The **duplicate rule** (same drawee bank, account and cheque number) is a second, business-level guard. It catches the **same cheque** sent with a different `itemId`, or by a different bank.

## 6. Step 4: the data model
- `session(id, date, presentmentClose, returnDeadline, state: OPEN | PRESENTMENT_CLOSED | RETURNS_CLOSED | SETTLED)`
- `item(sessionId, itemId, presentingBank, micr, draweeBank, account, chequeNo, amountPaise, chequeDate, imageRefs, state, reason, answeredAt)`, with primary key (presentingBank, itemId).
- `cheque_seen(draweeBank, account, chequeNo, firstItem, outcome)`: a **unique** key, which is how duplicates are caught.
- `images`: object storage keyed by hash. They are written once and never changed, with a retention period of 10 years (my assumption; from memory, the rule is several years).
- `position(sessionId, bank, inPaise, outPaise, netPaise)`, plus the settlement file sent to the central bank.
- Every state change is appended to an **event log** (presented, rejected, routed, returned, deemed, settled). The tables are rebuilt from it. For reconciliation, see [System Design Day 100](day-100-payment-reconciliation-system.md).

## 7. Step 5: the high-level design
```text
 Presenting bank                       Clearing house                          Drawee bank
 scanner -> capture system  --signed batch-->  gateway -> validate (codeline, dates)
                                               -> dedup (unique cheque_seen) -> route --inward-->  pay/return engine
                                               <--returns (before deadline)--------------------   (balance, stop, signature)
                                               session clock: close presentment, close returns, deem the rest
                                               -> netting -> settlement file -> central bank (one entry per bank)
 image archive (write once, 10 years) <---------- all images and decisions
```
- **Validation and duplicate checks run at the clearing house,** before any money moves. The drawee bank then decides only about its own customers.
- **The session clock** is one authority (the clearing house's). "Late" is decided by its timestamp, not the bank's.
- **Netting happens once, after returns close.** Nothing settles cheque by cheque.

## 8. Deep dive: the rules
The clearing house checks each cheque in this order (the lab's order):
1. **Codeline:** 9 digits, and the bank code is a known bank. Otherwise `REJECT_CODELINE`. A misread digit ("O" for "0") is the common case.
2. **Post-dated:** chequeDate > today, so `REJECT_POSTDATED`.
3. **Stale:** today > chequeDate **plus 3 calendar months**, so `REJECT_STALE`. The last valid day is the date 3 months later, clamped to the month's end: 30 Nov + 3 months = 28 Feb (or 29 Feb in a leap year).
4. **Duplicate:** (drawee bank, account, cheque number) already seen in the session, so `REJECT_DUPLICATE`. Only cheques that pass checks 1–3 enter the "seen" set.

The drawee bank, for each cheque in the order received:
5. **Stop payment,** then **signature,** then **funds** (balance ≥ amount). The first failure gives the return reason. A paid cheque lowers the balance at once, so **order matters**: an earlier cheque can use up the money for a later one.
6. An answer after the deadline doesn't count. If the bank wanted to return the cheque but answered late, the cheque is **deemed paid**, and the bank pays from its own money (the lab's "drawee losses").

Then:
7. **Net position** of bank B = (paid cheques B presented) − (paid cheques drawn on B). The sum over all banks is 0. Each non-zero bank makes **one** transfer.

## 9. The simulation: a tiny world, the full world, ten planted bugs
```java
import java.io.*;
import java.time.*;
import java.util.*;

// System Design Day 124: cheque clearing with image truncation and multilateral net settlement (CTS-style, my example rules).
// The clearing house validates codelines and dates, rejects duplicates, routes to the drawee bank, which pays or returns by a deadline;
// late answers are "deemed paid"; then net positions and one settlement transfer per bank. "java ClearSim FILE" also writes a dump.
public class ClearSim {
    static String BUG = "";
    static boolean bug(String b) { return BUG.equals(b); }
    static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    static final int DEADLINE = 180;                                 // minutes after presentment closes

    record Cheque(int id, int presenting, String micr, int account, int chequeNo, long paise, LocalDate date, boolean stop, boolean badSignature, int answerAt) {
        int drawee() { return Integer.parseInt(micr.substring(3, 6)) - 100; }   // MICR = city (3) + bank (3) + branch (3)
    }
    enum State { REJECT_CODELINE, REJECT_POSTDATED, REJECT_STALE, REJECT_DUPLICATE, PAID, RETURN_STOP, RETURN_SIGNATURE, RETURN_FUNDS, DEEMED_PAID }

    static class World {
        final int banks; final long[][] balance; final List<Cheque> cheques = new ArrayList<>();
        World(int banks, int accounts) { this.banks = banks; balance = new long[banks][accounts]; }
    }
    static class Result { State[] state; long[][] finalBalance; long[] net; long bankLoss; int transfers, bilateral, gross; }

    static boolean codelineOk(String micr, int banks) {
        if (micr.length() != 9) return false;
        for (int i = 0; i < 9; i++) if (micr.charAt(i) < '0' || micr.charAt(i) > '9') return false;
        int bank = Integer.parseInt(micr.substring(3, 6)) - 100;
        return bank >= 0 && bank < banks;
    }
    static LocalDate expiry(LocalDate d) { return bug("STALE_BY_90_DAYS") ? d.plusDays(90) : d.plusMonths(3); }   // valid up to and including this day

    static Result clear(World w) {
        Result r = new Result(); int n = w.cheques.size(); r.state = new State[n];
        r.finalBalance = new long[w.banks][]; for (int b = 0; b < w.banks; b++) r.finalBalance[b] = w.balance[b].clone();
        Set<String> seen = new HashSet<>();
        List<List<Cheque>> inbox = new ArrayList<>(); for (int b = 0; b < w.banks; b++) inbox.add(new ArrayList<>());
        for (Cheque c : w.cheques) {                                 // 1. the clearing house, in presentment order
            if (!codelineOk(c.micr(), w.banks)) { r.state[c.id()] = State.REJECT_CODELINE; continue; }
            if (c.date().isAfter(TODAY) && !bug("POSTDATED_ACCEPTED")) { r.state[c.id()] = State.REJECT_POSTDATED; continue; }
            if (TODAY.isAfter(expiry(c.date()))) { r.state[c.id()] = State.REJECT_STALE; continue; }
            String key = bug("DEDUP_KEY_NO_ACCOUNT") ? c.drawee() + "/" + c.chequeNo() : c.drawee() + "/" + c.account() + "/" + c.chequeNo();
            if (!bug("NO_DEDUP") && !seen.add(key)) { r.state[c.id()] = State.REJECT_DUPLICATE; continue; }
            inbox.get(c.drawee()).add(c);
        }
        for (int b = 0; b < w.banks; b++) for (Cheque c : inbox.get(b)) {   // 2. each drawee bank, in the order received
            long[] bal = r.finalBalance[b]; State s;
            boolean funds = bug("NO_FUNDS_CHECK") || bal[c.account()] >= c.paise();
            if (bug("FUNDS_BEFORE_STOP")) s = !funds ? State.RETURN_FUNDS : c.stop() ? State.RETURN_STOP : c.badSignature() ? State.RETURN_SIGNATURE : State.PAID;
            else s = c.stop() ? State.RETURN_STOP : c.badSignature() ? State.RETURN_SIGNATURE : !funds ? State.RETURN_FUNDS : State.PAID;
            if (s != State.PAID && c.answerAt() > DEADLINE && !bug("LATE_RETURN_ACCEPTED"))   // 3. a return after the deadline is refused
                s = bug("DEEMED_AS_RETURNED") ? s : State.DEEMED_PAID;
            if (s == State.PAID) bal[c.account()] -= c.paise();
            if (s == State.DEEMED_PAID) r.bankLoss += c.paise();      // the drawee bank pays from its own money
            r.state[c.id()] = s;
        }
        r.net = new long[w.banks]; int[] neti = new int[w.banks]; long[][] pair = new long[w.banks][w.banks];
        for (Cheque c : w.cheques) {                                 // 4. net positions: in as presenting bank, out as drawee
            State s = r.state[c.id()];
            boolean settles = s == State.PAID || s == State.DEEMED_PAID || bug("RETURNED_STILL_SETTLED") && s.name().startsWith("RETURN");
            if (!settles) continue;
            r.gross++; r.net[c.presenting()] += c.paise(); r.net[c.drawee()] -= c.paise();
            neti[c.presenting()] += (int) c.paise(); neti[c.drawee()] -= (int) c.paise();
            pair[c.drawee()][c.presenting()] += c.paise();
        }
        if (bug("NET_INT_OVERFLOW")) for (int b = 0; b < w.banks; b++) r.net[b] = neti[b];
        for (long v : r.net) if (v != 0) r.transfers++;
        for (int i = 0; i < w.banks; i++) for (int j = i + 1; j < w.banks; j++) if (pair[i][j] != pair[j][i]) r.bilateral++;
        return r;
    }

    // ---------- checks recomputed from scratch, from the generator's labels and a different date method ----------
    static LocalDate expiryTruth(LocalDate d) { YearMonth ym = YearMonth.from(d).plusMonths(3); return ym.atDay(Math.min(d.getDayOfMonth(), ym.lengthOfMonth())); }
    static long fails; static List<String> notes = new ArrayList<>();
    static void ok(boolean c, String what) { if (!c) { fails++; if (notes.size() < 3) notes.add(what); } }
    static long checks(World w, Result r, boolean[] isDuplicate) {
        fails = 0; notes.clear();
        Map<String, Integer> paidKeys = new HashMap<>();
        long[][] bal = new long[w.banks][]; for (int b = 0; b < w.banks; b++) bal[b] = w.balance[b].clone();
        long[] net = new long[w.banks];
        for (Cheque c : w.cheques) {
            State s = r.state[c.id()];
            boolean bad = !codelineOk(c.micr(), w.banks);
            ok(bad == (s == State.REJECT_CODELINE), "codeline " + c.id());
            if (bad) continue;
            ok(c.date().isAfter(TODAY) == (s == State.REJECT_POSTDATED), "postdated " + c.id());
            boolean stale = !c.date().isAfter(TODAY) && TODAY.isAfter(expiryTruth(c.date()));
            ok(stale == (s == State.REJECT_STALE), "stale " + c.id() + " " + c.date());
            if (s.name().startsWith("REJECT_") && s != State.REJECT_DUPLICATE) continue;
            ok(isDuplicate[c.id()] == (s == State.REJECT_DUPLICATE), "duplicate " + c.id());
            if (s == State.REJECT_DUPLICATE) continue;
            if (s == State.PAID || s == State.DEEMED_PAID) { String k = c.drawee() + "/" + c.account() + "/" + c.chequeNo(); ok(paidKeys.merge(k, 1, Integer::sum) == 1, "paid twice " + k); }
            ok(c.stop() == (s == State.RETURN_STOP || s == State.DEEMED_PAID && c.stop()), "stop " + c.id());
            if (s.name().startsWith("RETURN")) ok(c.answerAt() <= DEADLINE, "late return accepted " + c.id());
            if (s == State.DEEMED_PAID) ok(c.answerAt() > DEADLINE, "deemed without a late answer " + c.id());
            boolean wouldReturn = c.stop() || c.badSignature() || bal[c.drawee()][c.account()] < c.paise();
            ok(wouldReturn == (s != State.PAID), "pay/return decision " + c.id());
            if (s == State.PAID) bal[c.drawee()][c.account()] -= c.paise();
            if (s == State.PAID || s == State.DEEMED_PAID) { net[c.presenting()] += c.paise(); net[c.drawee()] -= c.paise(); }
        }
        for (int b = 0; b < w.banks; b++) for (int a = 0; a < bal[b].length; a++) { ok(bal[b][a] >= 0, "negative balance"); ok(bal[b][a] == r.finalBalance[b][a], "balance differs"); }
        long sum = 0; int nz = 0; for (int b = 0; b < w.banks; b++) { ok(net[b] == r.net[b], "net position bank " + b); sum += r.net[b]; if (r.net[b] != 0) nz++; }
        ok(sum == 0, "net positions sum to " + sum); ok(nz == r.transfers, "transfers");
        return fails;
    }

    // ---------- the generator ----------
    static World generate(int banks, int accounts, int n, long seed, boolean[][] dupOut) {
        Random r = new Random(seed); World w = new World(banks, accounts);
        for (int b = 0; b < banks; b++) for (int a = 0; a < accounts; a++) w.balance[b][a] = (long) (5_000 * Math.exp(r.nextDouble() * Math.log(4_000)) * 100);   // Rs 5,000 to Rs 2 crore
        int[][] nextNo = new int[banks][accounts]; for (int[] row : nextNo) for (int a = 0; a < accounts; a++) row[a] = 100_000 + r.nextInt(800_000);
        boolean[] dup = new boolean[n]; List<Cheque> originals = new ArrayList<>();
        for (int id = 0; id < n; id++) {
            if (!originals.isEmpty() && r.nextInt(200) == 0) {        // 0.5%: the same cheque presented again (re-scan, or a second bank)
                Cheque o = originals.get(r.nextInt(originals.size()));
                w.cheques.add(new Cheque(id, r.nextBoolean() ? o.presenting() : (o.presenting() + 1 + r.nextInt(banks - 1)) % banks, o.micr(), o.account(), o.chequeNo(), o.paise(), o.date(), o.stop(), o.badSignature(), 10 + r.nextInt(250)));
                dup[id] = true; continue;
            }
            int drawee = r.nextInt(banks), acc = r.nextInt(accounts), pres = (drawee + 1 + r.nextInt(banks - 1)) % banks;
            String micr = "600" + (100 + drawee) + String.format("%03d", 1 + r.nextInt(20));
            if (r.nextInt(300) == 0) micr = r.nextBoolean() ? micr.substring(0, 8) : micr.substring(0, 4) + "O" + micr.substring(5);   // a misread codeline
            int k = r.nextInt(1000);
            LocalDate date = k < 10 ? TODAY.minusMonths(3).minusDays(1 + r.nextInt(60)) : k < 15 ? TODAY.plusDays(1 + r.nextInt(30)) : k < 25 ? TODAY.minusMonths(3).plusDays(r.nextInt(3) - 1) : TODAY.minusDays(r.nextInt(80));
            long paise = (long) (Math.exp(r.nextDouble() * Math.log(5_000)) * 10_000);   // Rs 100 to Rs 5 lakh
            int answer = drawee == banks - 1 && r.nextBoolean() ? 181 + r.nextInt(80) : 10 + r.nextInt(170);   // the last bank answers late half the time
            Cheque c = new Cheque(id, pres, micr, acc, nextNo[drawee][acc]++, paise, date, r.nextInt(300) == 0, r.nextInt(500) == 0, answer);
            w.cheques.add(c);
            if (codelineOk(micr, banks) && !date.isAfter(TODAY) && !TODAY.isAfter(expiryTruth(date))) originals.add(c);   // only clean cheques are re-presented
        }
        dupOut[0] = dup; return w;
    }

    static String money(long paise) { return String.format("Rs %,.2f", paise / 100.0); }
    public static void main(String[] args) throws Exception {
        System.out.println("== 1. A tiny world: 4 banks, 2 accounts each, 9 cheques (today " + TODAY + ", return deadline " + DEADLINE + " min) ==");
        World t = new World(4, 2); long[][] tb = {{50_000_00, 1_000_00}, {20_000_00, 0}, {5_000_00, 9_000_00}, {100_000_00, 3_000_00}};
        for (int b = 0; b < 4; b++) t.balance[b] = tb[b].clone();
        Object[][] tc = {{1, "600100001", 0, 100001, 10_000_00L, "2026-12-01", false, false, 30}, {2, "600101001", 0, 200001, 15_000_00L, "2026-11-20", false, false, 40},
            {0, "600102002", 1, 300001, 9_500_00L, "2026-12-05", false, false, 50}, {0, "600102002", 1, 300002, 1_000_00L, "2026-12-06", false, false, 60},
            {3, "600100001", 0, 100001, 10_000_00L, "2026-12-01", false, false, 30}, {2, "600103001", 0, 400001, 2_000_00L, "2026-09-07", false, false, 20},
            {1, "600103002", 1, 500001, 4_000_00L, "2026-12-07", true, false, 70}, {0, "600101001", 1, 600001, 500_00L, "2026-12-08", false, false, 200}, {2, "60010300", 0, 1, 100_00L, "2026-12-01", false, false, 10}};
        for (int i = 0; i < tc.length; i++) { Object[] o = tc[i]; t.cheques.add(new Cheque(i, (int) o[0], (String) o[1], (int) o[2], (int) o[3], (long) o[4], LocalDate.parse((String) o[5]), (boolean) o[6], (boolean) o[7], (int) o[8])); }
        Result tr = clear(t);
        for (Cheque c : t.cheques) System.out.printf("  #%d bank %d presents %s acct %d no %d %s dated %s%s answer at %d min -> %s%n", c.id(), c.presenting(), c.micr(), c.account(), c.chequeNo(), money(c.paise()), c.date(),
            c.stop() ? " (stop payment)" : "", c.answerAt(), tr.state[c.id()]);
        System.out.println("  net positions: " + Arrays.toString(tr.net) + " paise (sum " + Arrays.stream(tr.net).sum() + "); " + tr.gross + " cheques settle in " + tr.transfers + " transfers; bank losses from late answers " + money(tr.bankLoss));
        System.out.println("  why: #4 repeats #0's codeline (duplicate); #5 expired on " + expiryTruth(LocalDate.parse("2026-09-07")) + "; #2 needs Rs 9,500 but bank 2's account 1 has Rs 9,000 -> funds, then #3 (Rs 1,000) is paid;");
        System.out.println("       #7 bank 1's account 1 has Rs 0, but its answer came at 200 min > 180, so it is deemed paid; #8 has an 8-digit codeline");
        System.out.println("  month ends: on 2026-05-31 a cheque dated 2026-02-28 expired on " + LocalDate.of(2026, 2, 28).plusMonths(3) + " (date + 3 months), but 'today - 3 months' = " + LocalDate.of(2026, 5, 31).minusMonths(3) + " would still call it valid: not the same rule");

        System.out.println("\n== 2. The full world: 40 banks x 2,000 accounts, 200,000 cheques in one session ==");
        boolean[][] dupH = new boolean[1][]; World w = generate(40, 2_000, 200_000, 124, dupH); Result r = clear(w);
        EnumMap<State, Integer> cnt = new EnumMap<>(State.class); for (State s : r.state) cnt.merge(s, 1, Integer::sum);
        cnt.forEach((s, v) -> System.out.printf("  %-17s %,8d%n", s, v));
        long gross = 0; for (Cheque c : w.cheques) if (r.state[c.id()] == State.PAID || r.state[c.id()] == State.DEEMED_PAID) gross += c.paise();
        long absNet = 0; long maxNet = 0; for (long v : r.net) { absNet += Math.abs(v); maxNet = Math.max(maxNet, Math.abs(v)); }
        System.out.printf("  settled: %,d cheques, %s gross; net: sum of |positions| / 2 = %s (%.1f%% of gross), largest |position| %s%n", r.gross, money(gross), money(absNet / 2), 100.0 * absNet / 2 / gross, money(maxNet));
        System.out.printf("  payments needed: gross %,d, bilateral net %,d (pairs with a non-zero balance), multilateral net %d; drawee losses from late answers %s%n", r.gross, r.bilateral, r.transfers, money(r.bankLoss));
        long f = checks(w, r, dupH[0]);
        System.out.println("  checks recomputed from scratch (codeline, dates by YearMonth, duplicates from the generator's labels, a replay of every balance, deadline, net positions, zero sum, transfers): failed " + f);
        notes.forEach(x -> System.out.println("    " + x));

        System.out.println("\n== 3. Planted bugs (each must make a check fail) ==");
        String[] bugs = {"NO_DEDUP", "DEDUP_KEY_NO_ACCOUNT", "STALE_BY_90_DAYS", "POSTDATED_ACCEPTED", "NO_FUNDS_CHECK", "FUNDS_BEFORE_STOP", "LATE_RETURN_ACCEPTED", "DEEMED_AS_RETURNED", "RETURNED_STILL_SETTLED", "NET_INT_OVERFLOW"};
        int caught = 0;
        for (String b : bugs) { BUG = b; Result rb = clear(w); long n = checks(w, rb, dupH[0]); BUG = ""; if (n > 0) caught++; System.out.printf("  %-24s failed checks: %,d%s%n", b, n, n > 0 ? "" : "  NOT CAUGHT"); }
        System.out.println("caught " + caught + " of " + bugs.length);

        if (args.length > 0) try (PrintWriter out = new PrintWriter(args[0])) {
            for (int b = 0; b < w.banks; b++) { StringBuilder sb = new StringBuilder("B " + b); for (long v : w.balance[b]) sb.append(' ').append(v); out.println(sb); }
            for (Cheque c : w.cheques) out.println("C " + c.id() + " " + c.presenting() + " " + c.micr() + " " + c.account() + " " + c.chequeNo() + " " + c.paise() + " " + c.date() + " " + (c.stop() ? 1 : 0) + " " + (c.badSignature() ? 1 : 0) + " " + c.answerAt() + " " + r.state[c.id()]);
            for (int b = 0; b < w.banks; b++) out.println("N " + b + " " + r.net[b]);
            out.println("T " + r.transfers + " " + r.bilateral + " " + r.gross);
        }
    }
}
```

Real output (JDK 21):

```text
== 1. A tiny world: 4 banks, 2 accounts each, 9 cheques (today 2026-12-08, return deadline 180 min) ==
  #0 bank 1 presents 600100001 acct 0 no 100001 Rs 10,000.00 dated 2026-12-01 answer at 30 min -> PAID
  #1 bank 2 presents 600101001 acct 0 no 200001 Rs 15,000.00 dated 2026-11-20 answer at 40 min -> PAID
  #2 bank 0 presents 600102002 acct 1 no 300001 Rs 9,500.00 dated 2026-12-05 answer at 50 min -> RETURN_FUNDS
  #3 bank 0 presents 600102002 acct 1 no 300002 Rs 1,000.00 dated 2026-12-06 answer at 60 min -> PAID
  #4 bank 3 presents 600100001 acct 0 no 100001 Rs 10,000.00 dated 2026-12-01 answer at 30 min -> REJECT_DUPLICATE
  #5 bank 2 presents 600103001 acct 0 no 400001 Rs 2,000.00 dated 2026-09-07 answer at 20 min -> REJECT_STALE
  #6 bank 1 presents 600103002 acct 1 no 500001 Rs 4,000.00 dated 2026-12-07 (stop payment) answer at 70 min -> RETURN_STOP
  #7 bank 0 presents 600101001 acct 1 no 600001 Rs 500.00 dated 2026-12-08 answer at 200 min -> DEEMED_PAID
  #8 bank 2 presents 60010300 acct 0 no 1 Rs 100.00 dated 2026-12-01 answer at 10 min -> REJECT_CODELINE
  net positions: [-850000, -550000, 1400000, 0] paise (sum 0); 4 cheques settle in 3 transfers; bank losses from late answers Rs 500.00
  why: #4 repeats #0's codeline (duplicate); #5 expired on 2026-12-07; #2 needs Rs 9,500 but bank 2's account 1 has Rs 9,000 -> funds, then #3 (Rs 1,000) is paid;
       #7 bank 1's account 1 has Rs 0, but its answer came at 200 min > 180, so it is deemed paid; #8 has an 8-digit codeline
  month ends: on 2026-05-31 a cheque dated 2026-02-28 expired on 2026-05-28 (date + 3 months), but 'today - 3 months' = 2026-02-28 would still call it valid: not the same rule

== 2. The full world: 40 banks x 2,000 accounts, 200,000 cheques in one session ==
  REJECT_CODELINE        669
  REJECT_POSTDATED       984
  REJECT_STALE         2,723
  REJECT_DUPLICATE       984
  PAID               161,888
  RETURN_STOP            645
  RETURN_SIGNATURE       383
  RETURN_FUNDS        31,289
  DEEMED_PAID            435
  settled: 162,323 cheques, Rs 6,257,419,373.85 gross; net: sum of |positions| / 2 = Rs 158,318,490.32 (2.5% of gross), largest |position| Rs 71,773,815.49
  payments needed: gross 162,323, bilateral net 780 (pairs with a non-zero balance), multilateral net 40; drawee losses from late answers Rs 71,286,166.04
  checks recomputed from scratch (codeline, dates by YearMonth, duplicates from the generator's labels, a replay of every balance, deadline, net positions, zero sum, transfers): failed 0

== 3. Planted bugs (each must make a check fail) ==
  NO_DEDUP                 failed checks: 1,788
  DEDUP_KEY_NO_ACCOUNT     failed checks: 622
  STALE_BY_90_DAYS         failed checks: 720
  POSTDATED_ACCEPTED       failed checks: 984
  NO_FUNDS_CHECK           failed checks: 70,187
  FUNDS_BEFORE_STOP        failed checks: 84
  LATE_RETURN_ACCEPTED     failed checks: 435
  DEEMED_AS_RETURNED       failed checks: 435
  RETURNED_STILL_SETTLED   failed checks: 40
  NET_INT_OVERFLOW         failed checks: 3
caught 10 of 10
```

**The tiny world:**
- #0 and #4 are the same cheque (same drawee, account and number), presented by two different banks. The second is rejected. If both were paid, the drawer would lose ₹10,000 twice.
- #2 asks for ₹9,500 from an account holding ₹9,000, so it goes back for funds. Then #3 (₹1,000) is paid from the same account. If the order were reversed, #2 still couldn't be paid (₹8,000 left), and #3 would be paid either way. But with other amounts the order would change who gets paid, which is why the bank must use **one fixed order**.
- #7's bank answered at 200 minutes, after the 180-minute deadline. The account is empty, but the cheque is **deemed paid**, and bank 1 loses ₹500.
- The net positions are −8,500, −5,500, +14,000 and 0 rupees. They add up to zero. Four paid cheques become **three** transfers, and bank 3 moves nothing.

**The full world:**
- 161,888 cheques are paid and 435 are deemed paid. The banks move ₹15.8 crore instead of ₹625.7 crore (2.5%).
- With 40 banks: **780** bilateral payments vs **40** multilateral. 780 is every pair of the 40 banks (40 × 39 / 2), because every pair has a non-zero balance.
- The late bank lost **₹7.13 crore** in 435 cheques it had wanted to return. A deadline with a money penalty is what keeps a session on time.

**The planted bugs:**
- `NO_DEDUP` pays duplicates (1,788 failed checks: the duplicate labels, cheques paid twice, and the balances and positions they change).
- `DEDUP_KEY_NO_ACCOUNT` uses (bank, number) as the key, so two **different** customers' cheques with the same number clash (622).
- `STALE_BY_90_DAYS` uses 90 days instead of 3 months (720).
- `NET_INT_OVERFLOW` adds positions in an `int` of paise (3 failed checks). 2^31 paise is only ₹2.15 crore, and the largest position here is ₹7.18 crore, so it wraps around.

**The independent Python check** (run on the dump of the same world):

```python
# Independent check for System Design Day 124: replay the dumped session with Python (regex codelines, calendar month arithmetic,
# one pass in presentment order instead of per-bank inboxes, net positions from a pairwise matrix) and compare every state and position
import sys, re, calendar, datetime as dt
TODAY, DEADLINE = dt.date(2026, 12, 8), 180
bal, rows, net_dump, T = {}, [], {}, None
for line in open(sys.argv[1]):
    p = line.split()
    if p[0] == 'B': bal[int(p[1])] = list(map(int, p[2:]))
    elif p[0] == 'C': rows.append(p[1:])
    elif p[0] == 'N': net_dump[int(p[1])] = int(p[2])
    else: T = tuple(map(int, p[1:]))
banks = len(bal)
def expiry(d):                         # date + 3 months, clamped to the month's last day
    m = d.month + 3; y = d.year + (m - 1) // 12; m = (m - 1) % 12 + 1
    return dt.date(y, m, min(d.day, calendar.monthrange(y, m)[1]))
seen, state, pair = set(), {}, [[0] * banks for _ in range(banks)]
for cid, pres, micr, acc, no, paise, date, stop, sig, ans, _ in rows:
    cid, pres, acc, paise, ans = int(cid), int(pres), int(acc), int(paise), int(ans); d = dt.date.fromisoformat(date)
    if not re.fullmatch(r'\d{9}', micr) or not 0 <= int(micr[3:6]) - 100 < banks: state[cid] = 'REJECT_CODELINE'; continue
    if d > TODAY: state[cid] = 'REJECT_POSTDATED'; continue
    if TODAY > expiry(d): state[cid] = 'REJECT_STALE'; continue
    drawee = int(micr[3:6]) - 100; key = (drawee, acc, no)
    if key in seen: state[cid] = 'REJECT_DUPLICATE'; continue
    seen.add(key)
    s = 'RETURN_STOP' if stop == '1' else 'RETURN_SIGNATURE' if sig == '1' else 'RETURN_FUNDS' if bal[drawee][acc] < paise else 'PAID'
    if s != 'PAID' and ans > DEADLINE: s = 'DEEMED_PAID'
    if s == 'PAID': bal[drawee][acc] -= paise
    if s in ('PAID', 'DEEMED_PAID'): pair[drawee][pres] += paise
    state[cid] = s
net = [sum(pair[j][b] for j in range(banks)) - sum(pair[b]) for b in range(banks)]   # in: column b, out: row b
bad_state = sum(state[int(r[0])] != r[-1] for r in rows)
bad_net = sum(net[b] != net_dump[b] for b in range(banks))
gross = sum(1 for s in state.values() if s in ('PAID', 'DEEMED_PAID'))
bil = sum(1 for i in range(banks) for j in range(i + 1, banks) if pair[i][j] != pair[j][i])
print(f'cheque states: {len(rows):,} replayed, {bad_state} differ')
print(f'net positions: {banks} banks, {bad_net} differ; sum {sum(net)}; negative balances {sum(v < 0 for a in bal.values() for v in a)}')
print(f'transfers (multilateral, bilateral, gross): python {(sum(v != 0 for v in net), bil, gross)}, dump {T}')
print('total differ:', bad_state + bad_net + (T != (sum(v != 0 for v in net), bil, gross)))
# test of the test: flip 100 dumped states to another state and one net position; the same comparison must find exactly 101
import random
rnd = random.Random(12421); flip = set(rnd.sample(range(len(rows)), 100))
other = {s: ('PAID' if s != 'PAID' else 'RETURN_FUNDS') for s in set(state.values())}
seen_bad = sum((other[r[-1]] if i in flip else r[-1]) != state[int(r[0])] for i, r in enumerate(rows))
seen_bad += sum((net_dump[b] + (1 if b == 7 else 0)) != net[b] for b in range(banks))
print('test of the test: 100 flipped states + 1 changed position ->', seen_bad, 'found')
```

Real output:

```text
cheque states: 200,000 replayed, 0 differ
net positions: 40 banks, 0 differ; sum 0; negative balances 0
transfers (multilateral, bilateral, gross): python (40, 780, 162323), dump (40, 780, 162323)
total differ: 0
test of the test: 100 flipped states + 1 changed position -> 101 found
```

## 10. Deep dive: duplicates and "exactly once"
- **Two layers:**
  1. The **upload** is idempotent: (presenting bank, itemId). This catches retries of the same file.
  2. The **cheque** is unique: (drawee bank, account, cheque number). This catches the same paper scanned twice, or presented at two banks. Layer 1 alone misses this, because each upload has a new itemId.
- **Make it a unique index,** not a "look first, then insert". Two presentments of the same cheque can arrive at the same moment, and only the database's unique key settles the race.
- **Why the account is in the key:** cheque numbers are only unique within a cheque book, so two customers of one bank can both have cheque 100001. The lab's `DEDUP_KEY_NO_ACCOUNT` rejected 622 good cheques.
- **A returned cheque presented again later** (after the drawer adds money) is allowed in real life (from memory). So across sessions the key must look at the earlier **outcome**: block re-presentment only if the earlier one was paid. The lab covers one session only.

## 11. Deep dive: dates, deadlines and "deemed paid"
- **"3 months" is calendar months:** `chequeDate.plusMonths(3)`, clamped to the month's end. It is not `plusDays(90)` (the lab's bug: 720 failures) and not `today.minusMonths(3)`. The two are different at month ends: today 2026-05-31 and a cheque dated 2026-02-28 (see the tiny world's last line).
- **Which "today":** the session's business date, in IST, from the clearing house, not the server clock. A session that runs past midnight still has one business date.
- **The deadline is decided by the clearing house's clock.** A return stamped 181 minutes after close is too late, even if the bank says it sent it at 179.
- **Why "deemed paid" and not "deemed returned":** the payee's bank must be able to give the customer the money with certainty after the deadline. Silence that meant "returned" would leave every payee waiting forever. The cost of lateness falls on the bank that was late. From memory, this is how CTS works, with penalties as well.

## 12. Deep dive: netting and settlement
- **Gross:** every cheque is a payment. Banks need liquidity for the full ₹12,000 crore, and 20 lakh entries hit the central bank.
- **Bilateral:** for each pair, one payment of the difference. That is at most n(n−1)/2 payments (19,900 for 200 banks, 780 in the lab).
- **Multilateral:** each bank pays or receives its net amount to or from the clearing house, so at most n payments. The positions add up to zero by construction: every paid cheque is +amount for one bank and −amount for another.
- **Risk:** if a bank with a negative position can't pay, the whole settlement is stuck. Real systems handle this with collateral, a settlement guarantee fund, or by removing the failed bank's cheques and netting again (from memory). In the design, keep enough data to **recompute without a bank** quickly.
- **Use `long` paise throughout:** a single bank's position can exceed 2^31 paise (₹2.1 crore) easily. The lab's `NET_INT_OVERFLOW` failed 3 checks.
- **Images and fraud:** the images are the evidence. Image checks (blur, missing signature area, UV features on CTS-2010 paper, from memory) run at the presenting bank. The drawee bank may compare signatures. High-value cheques may need a call to the drawer ("positive pay", from memory).

## 13. Failures
- **A presenting bank's upload dies halfway:** it uploads again with the same itemIds. Already-accepted items return their earlier answer.
- **The clearing house crashes during the session:** the event log is durable, so it replays and resumes. The session clock is extended only by an explicit operator decision that is announced to all banks.
- **A drawee bank's system is down at the deadline:** its cheques are deemed paid and it bears the cost. This is why banks run their return processing with margin before the deadline.
- **Settlement fails for one bank:** use the risk tools in section 12, and keep the session open until it is solved. Never settle the other banks with numbers that don't add up to zero.
- **An image is unreadable at the drawee bank:** it returns the cheque with a "technical" reason (from memory), and the presenting bank rescans and presents it in a later session.
- **The archive loses an image:** three copies in two regions, and the hashes are checked regularly.

## 14. Java built-ins used today, explained
- **`LocalDate.plusMonths(3)`:** adds calendar months and clamps the day to the target month's length. Verified on the box: 2025-11-30 + 3 months = 2026-02-28, and 2027-11-30 + 3 months = 2028-02-29. [Backend Day 104](../backend/day-104-how-localdate-works-inside.md) explains `LocalDate` inside. `plusDays(90)` is a different rule.
- **`YearMonth.lengthOfMonth()`:** the lab's checks build the expiry date by hand with it, so they don't reuse the code's own `plusMonths`.
- **`LocalDate.isAfter`:** strict comparison. "Valid up to and including the expiry day" means stale only if `today.isAfter(expiry)`.
- **`HashSet.add` returning `false`:** "already seen" in one call. That is the in-memory version of a unique index.
- **`long` for paise and `Math.addExact`** as a cheap guard when adding positions. Verified on the box: `Math.addExact(Integer.MAX_VALUE, 1)` throws `ArithmeticException: integer overflow`.
- **`String.format("%03d", n)`:** a fixed-width bank or branch code with leading zeros.

## 15. Common mistakes
1. **Amounts in `double`:** totals that don't add up to zero by a paisa.
2. **Duplicate key without the account:** good cheques rejected.
3. **No duplicate check at the clearing house:** the same cheque paid twice when two banks present it.
4. **90 days instead of 3 months,** or the wrong side of the month-end clamp.
5. **Using the server clock instead of the session's business date.**
6. **Accepting late returns:** the payee is never sure.
7. **Netting before returns close:** positions change after you settle.
8. **Settling with `int` paise.**
9. **Checking funds before the stop payment:** the wrong return reason, and a stopped cheque reported as "funds" (the lab's `FUNDS_BEFORE_STOP`: 84).
10. **Deleting images after settlement:** disputes come months later.

## 16. Every-corner checklist
- Codeline: wrong length, a letter, an unknown bank code.
- Dates: today exactly, post-dated by 1 day, the last valid day, the first stale day, month ends (31 → 30/28/29), a leap year.
- Duplicates: the same bank twice, two different banks, the same number on two accounts (not a duplicate), a duplicate of a rejected cheque (rejected again by its own rule).
- The drawee: stop + no funds (reason: stop), an exact balance (paid), a balance one paisa short (funds), several cheques on one account in order.
- Deadline: answered at exactly 180 (on time), at 181 (late), never answered (deemed).
- Netting: a bank with no cheques (0, no transfer), a bank that only presents or only pays, a zero sum, positions above 2^31 paise.
- Retries: the same batch uploaded twice, a crash between "accepted" and the reply.

## 17. Interview questions with answers
1. **What does truncation save?** Moving paper: days of courier time and handling. Images move in seconds, and clearing finishes the same day or the next.
2. **What is multilateral netting?** Each bank's net = received − paid. Each pays or receives only that, so n payments instead of one per cheque, and the amounts add up to zero.
3. **Why do the net positions add up to zero?** Each paid cheque adds +amount to one bank and −amount to another.
4. **How do you stop double payment?** An idempotent upload key, plus a unique (drawee, account, cheque number) index at the clearing house.
5. **Why is "deemed paid" the default?** It gives the payee certainty after the deadline and puts the cost of lateness on the late bank.
6. **How do you check "stale"?** The cheque date plus 3 calendar months (clamped), compared with the session's business date.
7. **Why images for years?** Disputes, fraud investigations and legal evidence. Write once, never change, with hashes.
8. **What if a bank can't fund its net position?** Collateral or a guarantee fund, or net again without it. The design must allow fast recomputation.
9. **Why batch sessions instead of real time?** Netting needs a closed set of cheques, and returns need time for people to check signatures. Real-time systems (UPI) trade this for gross settlement or prefunding.
10. **What are the hard parts at 20 lakh a day?** Not throughput (556/s) but deadlines, exactly-once, correct dates and 225 TB of evidence.

## 18. Scenario-based questions
1. **"A customer says his cheque was paid twice."** Look up (drawee, account, chequeNo) in `cheque_seen`, and check that the unique index really exists. If two sessions paid it, the cross-session rule (block re-presentment only after a return) failed.
2. **"A bank's return for a ₹5 lakh cheque arrived 2 minutes late."** It is deemed paid, and the bank pays. Its dispute goes outside the system, with the clearing house's timestamps as evidence.
3. **"Make settlement real time, cheque by cheque."** Then you need gross settlement and banks need much more liquidity (40 times more in the lab). Or keep netting but run more sessions a day (from memory, CTS moved towards continuous clearing).
4. **"Storage costs too much."** Move old images to cold storage after a year. Keep the black-and-white images longer than the grey ones if the rules allow. Never drop the hashes.
5. **"Add a new bank in the middle of the year."** Add its bank code to the codeline table, give it keys for signatures, and run a test session. Nothing else changes, because netting is over whatever banks appear.

## 19. Practice tasks and quick revision
**Practice:** [day-124-practice-problems.md](day-124-practice-problems.md): 3 estimates, 3 design questions and 6 Java problems.

**Tasks:**
1. Add a second session in the day, and the cross-session rule: re-presenting a returned cheque is allowed, and re-presenting a paid one is a duplicate.
2. Add settlement failure: remove one bank's cheques, net again, and show what changes for everyone else.
3. Add "positive pay": cheques above ₹5 lakh are returned unless the drawer confirmed them.

**Quick revision:**
- Order at the clearing house: codeline, post-dated, stale (date + 3 calendar months), duplicate (drawee + account + number).
- Order at the drawee bank: stop, signature, funds; balances drop as cheques are paid, in the order received.
- Late answers are deemed paid, and the late bank pays.
- Net = in − out, the sum is 0, one transfer per non-zero bank. Use `long` paise.
