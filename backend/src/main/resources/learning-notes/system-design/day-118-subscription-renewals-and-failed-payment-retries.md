# System Design Day 118: Subscription Renewals and Failed-Payment Retries, like a Streaming or SaaS Subscription (every subscription renews on its **billing anchor**, the day of the month it started; in a short month the date is **clamped** to the last day, and every renewal date is computed **from the original start**, never from the previous renewal, or "the 31st" slowly becomes "the 29th"; a daily job finds the subscriptions due today, makes **one invoice per subscription per month** (a unique key), writes the payment attempt down **before** calling the bank, and gives the bank an **idempotency key** made from the invoice and the attempt number, so a crash or a timeout can never charge twice; a failed payment starts **dunning**: retries 1, 3, 5 and 7 days after the first failure, an immediate retry when the customer adds a new card, no retries after a **hard** decline (stolen or closed card), and cancellation at the end of day 7)

**Goal:**
- Design the system end to end: customers subscribe in an **app**; a **renewal job** charges them every month through a **payment gateway**; failed payments go into **dunning**; customers update cards or cancel; **access** to the service follows the subscription's status.
- Understand the core rules: the renewal date for month `k` is "the start month plus `k`, on the anchor day or the month's last day if shorter"; an invoice's key is `(subscription, k)`; an attempt's key is `invoice id + attempt number`; the retry days and the status changes are those in section 8, which the program checks for **every** subscription against a truth computed straight from the calendar.
- Know the trade-offs: a nightly batch against a scheduler per subscription; scanning every subscription against a due-date index; retrying soon (more recovered money) against retrying too often (bank declines, annoyed customers); cancelling at period end against cancelling at once.
- Know the numbers: 40,000,000 subscriptions renew **1,315,068 a day** on an ordinary day, but **4,493,150** on 28 February of a common year (**3.4×**), because anchors 28, 29, 30 and 31 all land on it; that's about **406 bank attempts a second** over a 4-hour night window.
- Ready for: "Design subscription billing / Netflix renewals", "How do you avoid charging a customer twice?", "What happens on 31 January?", "How do retries for failed payments work?", "What if the job crashes halfway?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real payment gateway, bank or billing product was involved:
  - The retry days (1, 3, 5, 7), the rule that a hard decline stops scheduled retries until a new card, the "cancel at the end of day 7" rule, and the prices (₹199, ₹499, ₹999) are **my own example rules**. What I say about real products (Stripe, Razorpay, app stores, card networks and their "account updater" services) is **from memory**, not checked on the box.
  - The sizes in the estimates are my assumptions (40,000,000 subscriptions, 10% first-try failures, a 4-hour window); I didn't check any of them.
  - The bank is a **deterministic oracle**: the outcome of attempt `n` of invoice `k` of subscription `s` with card version `c` is a fixed function of those numbers and a seed (a SplitMix64-style hash). That's what lets a separate truth, and a Python program, predict every bank answer.
- `SubEst` and `SubSim` print the same output every run: the same md5 on 6 runs (`206029b0` and `5f1ff2a7`), and the pasted outputs are a 7th run.
- `SubBench` times two ways to find today's due subscriptions. Its timings are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`SubSim`), with its checks:** **1,500 subscriptions** started on random days of 2024 (a quarter of them on the 28th to 31st, clamped in short months), renewed **every day of 2024 and 2025** (731 days, including 29 February 2024), in two worlds:
  - **Normal:** 8% soft declines, 1% hard declines, 2% of bank answers lost (timeouts), no crashes.
  - **Flaky:** 20% soft, 3% hard, 10% timeouts; on 10% of days the job **crashes** right after some bank call (the bank charged, the job didn't record it) and is rerun at once; on 15% of days the scheduler runs the job **twice**.
  - **Customers:** each subscription gets 0 to 6 card updates on random days, and one in five asks to cancel on a random day.
  - **The checks,** for every subscription, against a truth that never looks at the system's state: it computes each renewal date from the calendar (its own month arithmetic, not `plusMonths`), asks the oracle what each attempt returns, and walks the dunning days one by one:
    - **Invoices:** the list of `(k, date)` must be equal.
    - **Bank attempts:** the bank's own log for the subscription (`k`, attempt number, card version, day) must be equal: this catches extra charges the system doesn't even know about.
    - **Status changes:** every `(day, status)` change must be equal.
    - **Charged twice:** no invoice may be paid twice at the bank. **Paid counts** and the money collected must equal the truth's.
  - **An independent check:** `xcheck.py` reads the dump and redoes every subscription in Python with `calendar.monthrange` and a Python copy of the oracle (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - The first full run already passed every check in both worlds and caught all 10 bugs. Then I tidied the code that picks start dates (it was a confusing two-step expression that also moved some random 1st-of-the-month starts to the 28th–31st); this changed the random subscriptions, so all the numbers below are from the tidied version, which again passed everything.
  - The demo's title first said "two failed retries, a new card on day 4"; the real story is a decline on 31 March, failed retries on 1 and 3 April, and a new card on 3 April. I fixed the title, and removed a truth call in the demo whose result was never printed.
  - `xcheck.py` had a dead loop left over from a first try (it computed nothing that was used); I deleted it, and the output stayed the same.
  - **A surprise in the bench:** I expected the due-date index to be faster. In memory it isn't: scanning a plain `int[]` of 1,000,000 next-renewal days took about 514–558 µs a day, the `TreeMap` index 1,408–1,694 µs, because the index boxes every id and the scan is a tight loop over 4 MB. What the index really saves is **rows read** (33,782 instead of 1,000,000 a day), which matters when each row is a database read, not an array element (section 11).
  - **Honest weak spots:** `INVOICE_SAVED_AFTER_CHARGE` is caught only in the flaky world (it needs a crash); `CANCEL_AT_PERIOD_END_IMMEDIATE` only by the status-change check (no money moves differently in the window); `CARD_UPDATE_NO_RETRY` is caught on 15 and 45 subscriptions, because few card updates happen to fall inside a 7-day dunning window.

**What you'll be able to do after this:**
- Design any "charge on a schedule" system: subscriptions, EMIs and loan instalments, rent, insurance premiums, SIPs.
- Get calendar maths right (anchors, short months, leap years), and explain why chaining dates drifts.
- Make every payment call safe to repeat, and design a dunning policy and test it against a from-scratch truth.

---

## 1. The problem
Asha subscribed to a streaming service on **31 January 2024** for ₹499 a month. When should she be charged next? There is no 31 February, so 29 February (2024 is a leap year). And in March: the 31st again, or the 29th? On 31 March her card is declined (not enough money). The service should try again, but not every hour, and not forever. On 3 April she adds a new card, and the payment goes through. Is her next renewal 30 April (her anchor, clamped) or 3 May (a month after she paid)? Meanwhile the renewal job is charging 1.3 million other people that night; it crashes after the bank took someone's money but before it wrote that down. When it restarts, how does it avoid charging them again?

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Subscription** | a customer's agreement to pay a fixed price every period (here: every month) |
| **Billing anchor** | the day of the month the subscription renews on: the start day |
| **Clamping** | using the month's last day when it has no anchor day (31 → 30 April, 29 February, 28 February) |
| **Period `k`** | the k-th month after the start; renewal `k` is charged on its first day |
| **Invoice** | the bill for one period; exactly one per `(subscription, k)` |
| **Attempt** | one try to collect an invoice from the bank |
| **Idempotency key** | a unique id sent with a charge; the gateway charges once per key and returns the same answer for repeats |
| **Soft decline** | a failure that may work later: not enough money, the bank's system busy |
| **Hard decline** | a failure that won't change: stolen, closed or expired card; retrying is pointless and can be seen as abuse (from memory: card networks limit retries) |
| **Timeout** | the bank's answer never arrived: the charge **may or may not** have happened |
| **Dunning** | the process after a failed renewal: retries, emails, then cancellation |
| **Past due** | status during dunning: payment failed, service still on (a grace period) |
| **Write-ahead record** | writing "I'm about to charge with key X" **before** calling the bank, so a crash leaves a trace |
| **Due-date index** | a sorted structure (or database index) from "next renewal day" to subscriptions |
| **Cancel at period end** | the customer cancels, keeps what they paid for, and simply isn't renewed |

## 3. Step 1: requirements
**Functional:**
- Subscribe, with the first payment taken at checkout (period 0 is paid).
- Renew automatically each month on the anchor date, clamped in short months.
- On failure: retry on a schedule, retry at once after a card update, stop after a hard decline, cancel when dunning ends.
- Cancel: at period end when the subscription is active; at once when it's past due.
- Show status, next renewal date and payment history; send emails at each step.

**Non-functional:**
- **Never charge twice** for one period, whatever crashes, retries or reruns happen.
- **Never skip** a renewal or charge on the wrong date (customers notice, and so do regulators).
- Finish each night's renewals within a window (here 4 hours), within the gateway's rate limit.
- Every money movement auditable: invoices and attempts are append-only records.

**Out of scope today:** plan changes and proration (Day 80 covers them), usage-based billing (Day 80), taxes and invoices as legal documents, refunds and chargebacks (Day 17), app-store subscriptions (Apple and Google run the billing themselves), and India's RBI e-mandate rules (from memory: pre-debit notifications and extra authentication above a limit), which add steps but not new ideas here.

## 4. Step 2: estimates
```java
// Back-of-the-envelope numbers for subscription renewals (all sizes are my assumptions)
public class SubEst {
    public static void main(String[] args) {
        long subs = 40_000_000L;                                                  // active monthly subscriptions
        int[] monthsWith = new int[32]; int[] len = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        for (int m : len) for (int d = 1; d <= m; d++) monthsWith[d]++;          // a signup on day d of some month: anchors spread like calendar days
        long perAnchor = subs * monthsWith[1] / 365;                              // anchors 1..28: 12 days out of 365 each
        System.out.printf("anchor day 1-28: %,d subscriptions each; day 29: %,d, day 30: %,d, day 31: %,d%n", perAnchor, subs * monthsWith[29] / 365, subs * monthsWith[30] / 365, subs * monthsWith[31] / 365);
        long feb28 = subs * (monthsWith[28] + monthsWith[29] + monthsWith[30] + monthsWith[31]) / 365, apr30 = subs * (monthsWith[30] + monthsWith[31]) / 365;
        System.out.printf("renewals: an ordinary day %,d; 30 April %,d (anchors 30 and 31); 28 February in a common year %,d = %.1fx an ordinary day%n", perAnchor, apr30, feb28, (double) feb28 / perAnchor);
        double fail = 0.10, attemptsPer = 1 + fail * 3;                           // 10% fail the first try; a failed one is tried about 3 more times
        long window = 4 * 3600;                                                   // the job runs 00:00 to 04:00
        System.out.printf("bank attempts: about %,d on an ordinary day, %,d on 28 Feb; over a 4-hour window %,d and %,d a second%n",
            Math.round(perAnchor * attemptsPer), Math.round(feb28 * attemptsPer), Math.round(perAnchor * attemptsPer / window), Math.round(feb28 * attemptsPer / window));
        long bytes = 500 + Math.round(200 * attemptsPer);                        // an invoice row and its attempt rows
        System.out.printf("storage: %d bytes per renewal, %,d GB a year%n", bytes, subs * 12 * bytes / 1_000_000_000L);
        long price = 49_900;                                                       // Rs 499.00 in paise
        long monthly = subs * price, failed = Math.round(monthly * fail), saved = Math.round(failed * 0.4);
        System.out.printf("money: Rs %,d crore a month; first tries that fail: Rs %,d crore; if retries recover 40%% of them: Rs %,d crore a month%n", monthly / 100 / 10_000_000, failed / 100 / 10_000_000, saved / 100 / 10_000_000);
        System.out.printf("a due-date index: %,d entries; scanning all subscriptions every night reads %,d rows to find %,d due (%.1f%%)%n", subs, subs, perAnchor, 100.0 * perAnchor / subs);
    }
}
```

Real output (JDK 21):

```text
anchor day 1-28: 1,315,068 subscriptions each; day 29: 1,205,479, day 30: 1,205,479, day 31: 767,123
renewals: an ordinary day 1,315,068; 30 April 1,972,602 (anchors 30 and 31); 28 February in a common year 4,493,150 = 3.4x an ordinary day
bank attempts: about 1,709,588 on an ordinary day, 5,841,095 on 28 Feb; over a 4-hour window 119 and 406 a second
storage: 760 bytes per renewal, 364 GB a year
money: Rs 1,996 crore a month; first tries that fail: Rs 199 crore; if retries recover 40% of them: Rs 79 crore a month
a due-date index: 40,000,000 entries; scanning all subscriptions every night reads 40,000,000 rows to find 1,315,068 due (3.3%)
```

- **The month-end spike is the design driver:** an ordinary day has 1.3 million renewals; the last day of February has 4.5 million (anchors 28 to 31 all land on it), and every 30-day month's 30th gets 2 million. Plan capacity and gateway rate limits for 28 February, not for an average day.
- **Spread the load:** 406 attempts a second over 4 hours is fine for one gateway account, but spreading renewals across the day (by the customer's time zone, or by hashing the id into the window) gives room for retries and outages.
- **Storage is small:** 364 GB a year of invoices and attempts. Keep them forever (they're financial records); move old years to cheaper storage.
- **Dunning is worth real money:** at these assumptions, retries that recover 40% of failed first tries bring back about ₹79 crore a month. That's why dunning is a product of its own.
- **Scanning everything every night** reads 40 million rows to find 3.3% of them; an index reads only what's due (section 11).

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `POST /subscriptions` | app | `{customer, plan, paymentMethod, idempotencyKey}` → subscription with `anchorDay`, `nextRenewal` |
| `GET /subscriptions/{id}` | app | status, next renewal date, invoices and attempts |
| `PUT /subscriptions/{id}/payment-method` | app | a new card; if past due, **retry now** |
| `POST /subscriptions/{id}/cancel` | app | active → cancel at period end; past due → cancel now |
| `POST /internal/renewals/run?day=` | scheduler | run the renewal job for a day; safe to run any number of times |
| gateway `POST /charges` | us → gateway | `{amount, card, idempotencyKey}` → OK, soft decline, hard decline, or no answer |
| gateway `GET /charges?idempotencyKey=` | us → gateway | "what happened to that charge?" (from memory: real gateways offer a lookup by key or by our reference) |

- **The idempotency key is computed, not random:** `invoice id + "-a" + attempt number`. A rerun after a crash rebuilds exactly the same key, so the gateway recognises it. A random UUID per call would be safe only if it were saved before the call.
- **The renewal endpoint is idempotent too:** running it twice for one day must change nothing the second time.

## 6. Step 4: the data model
- **subscriptions:** `id`, `customer`, `plan`, `price`, `start_date` (the anchor comes from it), `status` (`active`, `past_due`, `cancelled`), `paid_through_k`, `next_renewal` (indexed), `cancel_at_period_end`, dunning fields (`first_failure`, `next_retry` (indexed), `hard_stop`), `card_version`, `version` (optimistic locking).
- **invoices:** `id`, `subscription`, `k`, `amount`, `due_date`, `status`; **unique `(subscription, k)`**: the database refuses a second invoice for a period.
- **attempts** (append-only): `invoice`, `n`, `idempotency_key` (unique), `card_version`, `day`, `state` (`pending`, `ok`, `soft`, `hard`), `gateway_ref`. The row is inserted as `pending` **before** the gateway call and updated after.
- **status_changes** (append-only): `subscription`, `day`, `from`, `to`, `reason`: what support and the access service read.
- **outbox:** emails and events ("payment failed", "card updated", "cancelled"), written in the same transaction as the change (Day 59's pattern).

## 7. Step 5: the high-level design
```text
 scheduler (every night, per time zone) --run(day)--> [renewal workers] --due subscriptions (index on next_renewal, next_retry)--> [DB: subscriptions, invoices, attempts]
                                                         |  1. resolve pending attempts (ask the gateway by key)
                                                         |  2. invoice (unique key) + pending attempt row --> gateway charge (idempotency key) --> record result
                                                         v
 app --cancel / new card--> [subscription service] --new card while past due: retry now--> gateway
                                    |
                                    +--status changes--> [outbox] --> emails, [access service] (can this customer watch?)
```
- **Workers split the due list** by subscription id (hash ranges), so two workers never take the same subscription; a row lock or a `version` check on the subscription is the safety net if they do.
- **The access service** reads the status (cached): `active` and `past_due` may watch; `cancelled` can't.
- **The gateway is the slow, unreliable part:** timeouts, rate limits, maintenance windows. Everything around it is built to be repeated safely.

## 8. Deep dive: the rules
**Renewal dates:** renewal `k` = the start date's month plus `k`, on the start day, or on the month's last day if the month is shorter. Always from the **start**, so a 31st anchor gives 29 Feb, 31 Mar, 30 Apr, 31 May. In Java: `start.plusMonths(k)` (it clamps). Never `previous.plusMonths(1)`: that gives 29 Mar, 29 Apr… forever (`ANCHOR_DRIFT`).

**The nightly job for day `d`** (safe to repeat):
1. For every attempt still `pending` (a crashed run), ask the gateway by its key and record the answer as of the attempt's day.
2. For each active subscription with `next_renewal = d`: if `cancel_at_period_end`, cancel it (status `cancelled` from `d`). Otherwise find or create the invoice `(sub, k + 1)` and make an attempt.
3. For each past-due subscription with `next_retry = d`: if a hard decline is in force, skip this retry (it still uses up its slot); else make an attempt.

**An attempt:** `n = attempts + 1`; key = `invoice id-a{n}`; insert the attempt as `pending`; call the gateway; if no answer came back, ask the gateway by key; record:
- **OK:** the invoice is paid; `paid_through = k`; past due → `active` (today); `next_renewal` = renewal `k + 1` from the start, **not** from today.
- **Decline on an active subscription** (the renewal itself): status `past_due` from today; `first_failure = today`; retries on `first + 1, 3, 5, 7`; cancel at the end of `first + 7`.
- **Decline of a scheduled retry:** move to the next retry day (counted from the **first** failure).
- **Hard decline:** stop scheduled retries until a new card. **A soft decline after a new card** lifts that stop.

**Customer actions** (after the night's job):
- **New card:** `card_version + 1`; if past due, attempt at once (not counted as a scheduled retry).
- **Cancel:** past due → `cancelled` now; active → `cancel_at_period_end` (they keep what they paid for).

**At the end of each day:** a past-due subscription whose `first + 7` is today becomes `cancelled`.

**Dry run** (the demo in section 9): Asha started on 31 Jan 2024.
| Day | What happens | Status |
|---|---|---|
| 29 Feb | renewal k=1 (clamped), attempt 1: OK | active |
| 31 Mar | renewal k=2, attempt 1: soft decline | past_due from 31 Mar; retries on 1, 3, 5, 7 Apr |
| 1 Apr | retry, attempt 2: soft decline | past_due |
| 3 Apr | retry, attempt 3: soft decline; then she adds a new card: attempt 4 (card 1): OK | active from 3 Apr |
| 30 Apr | renewal k=3 (clamped from the 31st), attempt 1 with card 1: OK | active; next renewal 31 May |

**Edge cases:**
- **Anchor 29, 30 or 31** in February and 30-day months: clamped; the next month goes back to the anchor.
- **29 February starts:** anchor 29; February of a common year clamps to the 28th.
- **A timeout:** ask the gateway by key; never assume "failed" (`TIMEOUT_AS_DECLINE`) or "send it again with a new key" (`RETRY_WITH_NEW_KEY`): both can charge twice.
- **A crash after the gateway call:** the pending row tells the rerun which key to ask about.
- **The job run twice:** step 2 finds the invoice (unique key) and the subscription no longer due; nothing happens.
- **A card update on a retry day:** both the scheduled retry (night) and the card retry (day) happen.
- **The calendar ends during dunning:** the subscription stays past due (the sim stops on 31 Dec 2025).

## 9. The simulation: two worlds and ten planted bugs
`SubSim` runs the demos, both worlds with every check, then reruns both worlds with each planted bug. `java SubSim /tmp/s118dump.txt` also writes every subscription, its invoices, the bank's attempts and its status changes for `xcheck.py`.

```java
import java.io.*;
import java.time.LocalDate;
import java.util.*;
// Subscriptions renewed monthly on their billing anchor, with failed-payment retries (dunning), checked against a truth computed straight from the calendar
public class SubSim {
    enum Bug { NONE, ANCHOR_DRIFT, END_OF_MONTH_ROLLS_OVER, ANCHOR_RESET_ON_LATE_PAY, INVOICE_SAVED_AFTER_CHARGE, RETRY_WITH_NEW_KEY,
        TIMEOUT_AS_DECLINE, HARD_DECLINE_RETRIED, DUNNING_FROM_LAST_ATTEMPT, CANCEL_AT_PERIOD_END_IMMEDIATE, CARD_UPDATE_NO_RETRY }
    static Bug BUG = Bug.NONE;
    enum Out { OK, SOFT, HARD }
    static final int ACTIVE = 0, PAST_DUE = 1, CANCELLED = 2; static final String[] ST = {"active", "past_due", "cancelled"};
    static final int[] OFFS = {1, 3, 5, 7};                              // retries: first failure + 1, 3, 5, 7 days; cancelled at the end of day 7
    static final LocalDate DAY0 = LocalDate.of(2024, 1, 1), END = LocalDate.of(2025, 12, 31);
    static int d(LocalDate x) { return (int) (x.toEpochDay() - DAY0.toEpochDay()); }
    static LocalDate date(int d) { return DAY0.plusDays(d); }
    record World(String name, int n, double soft, double hard, double timeout, double crash, double rerun, long seed) {}

    // ---------- the bank: a deterministic oracle, deduplicating by idempotency key ----------
    static long mix(long z) { z += 0x9E3779B97F4A7C15L; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static double u(long salt, long a, long b, long c, long e) { long h = mix(salt); h = mix(h ^ a); h = mix(h ^ b); h = mix(h ^ c); h = mix(h ^ e); return (h >>> 11) * 0x1.0p-53; }
    static Out oracle(World w, int sub, int k, int n, int card) { double x = u(w.seed(), sub, k, n, card); return x < w.hard() ? Out.HARD : x < w.hard() + w.soft() ? Out.SOFT : Out.OK; }
    static class Bank {
        final World w; final Map<String, Out> byKey = new HashMap<>(); final List<int[]> log = new ArrayList<>();   // {sub, k, n, card, day, outcome}
        final Map<String, Integer> okCount = new HashMap<>(); long money; Map<String, Out> script;
        Bank(World w) { this.w = w; }
        Out charge(String key, int sub, int k, int n, int card, long price, int day, boolean[] timedOut) {
            Out o = byKey.get(key);
            if (o == null) {
                o = script != null ? script.getOrDefault(sub + ":" + k + ":" + n, Out.OK) : oracle(w, sub, k, n, card); byKey.put(key, o);
                log.add(new int[]{sub, k, n, card, day, o.ordinal()});
                if (o == Out.OK) { okCount.merge(sub + ":" + k, 1, Integer::sum); money += price; }
            }
            timedOut[0] = script == null && u(w.seed() ^ 77, key.hashCode(), sub, k, n) < w.timeout();   // the answer is lost on the way back
            return o;
        }
        Out status(String key) { return byKey.get(key); }                   // "what happened to the charge with this key?"
    }

    // ---------- the system ----------
    static class Crash extends RuntimeException { final Inv inv; Crash(Inv inv) { super(null, null, false, false); this.inv = inv; } }
    record Pend(String key, int day, int n, boolean scheduled) {}
    static class Inv { final int sub, k; final String id; final int created; int attempts; Pend pending; boolean paid; Inv(int sub, int k, String id, int created) { this.sub = sub; this.k = k; this.id = id; this.created = created; } }
    static class Sub {
        final int id; final LocalDate start; final long price; int card, status = ACTIVE, k, nextRenewal, first, cancelDay, idx, nextRetry; boolean cancelAtEnd, hard;
        LocalDate base, last; int baseK; Inv dun; final List<int[]> trans = new ArrayList<>();
        Sub(int id, LocalDate start, long price) { this.id = id; this.start = start; this.price = price; base = start; last = start; }
    }
    static class Sys {
        final World w; final Bank bank; final Sub[] subs; final Map<String, Inv> invoices = new TreeMap<>(); int calls, crashAt = -1, dupIds;
        int timeouts, declines, cardRetries, byDunning, byRequest, crashes;
        Sys(World w, Bank bank, Sub[] subs) { this.w = w; this.bank = bank; this.subs = subs; for (Sub s : subs) s.nextRenewal = d(renewal(s, 1)); }
        LocalDate renewal(Sub s, int k) {
            if (BUG == Bug.ANCHOR_DRIFT) return s.last.plusMonths(1);                                 // from the previous renewal: Jan 31 -> Feb 29 -> Mar 29
            if (BUG == Bug.END_OF_MONTH_ROLLS_OVER) { LocalDate m = s.start.withDayOfMonth(1).plusMonths(k); return m.plusDays(s.start.getDayOfMonth() - 1); }
            return s.base.plusMonths(k - s.baseK);                                                    // from the original start; plusMonths clamps to the month's last day
        }
        void trans(Sub s, int day, int st) { s.status = st; s.trans.add(new int[]{day, st}); }
        void attempt(Sub s, Inv inv, int day, boolean scheduled) {
            int n = ++inv.attempts; String key = inv.id + "-a" + n;
            inv.pending = new Pend(key, day, n, scheduled);                                            // written BEFORE the bank call
            boolean[] to = new boolean[1]; Out o = bank.charge(key, s.id, inv.k, n, s.card, s.price, day, to);
            if (++calls == crashAt) throw new Crash(inv);                                              // the bank has it, we don't
            if (to[0]) {
                timeouts++;
                o = switch (BUG) { case RETRY_WITH_NEW_KEY -> bank.charge(key + "r", s.id, inv.k, n + 1000, s.card, s.price, day, new boolean[1]);
                                   case TIMEOUT_AS_DECLINE -> Out.SOFT; default -> bank.status(key); };
            }
            record(s, inv, o, day, scheduled);
        }
        void record(Sub s, Inv inv, Out o, int day, boolean scheduled) {
            inv.pending = null;
            if (o == Out.OK) {
                inv.paid = true; s.k = inv.k; s.dun = null; if (s.status == PAST_DUE) trans(s, day, ACTIVE);
                LocalDate due = date(inv.created);
                if (BUG == Bug.ANCHOR_RESET_ON_LATE_PAY && day != inv.created) { s.base = date(day); s.baseK = inv.k; }
                s.last = BUG == Bug.ANCHOR_RESET_ON_LATE_PAY && day != inv.created ? date(day) : due; s.nextRenewal = d(renewal(s, inv.k + 1));
                return;
            }
            declines++;
            if (s.status == ACTIVE) { trans(s, day, PAST_DUE); s.dun = inv; s.first = day; s.cancelDay = day + 7; s.idx = 0; s.nextRetry = day + OFFS[0]; s.hard = false; }
            else if (scheduled) advance(s, day);
            if (o == Out.HARD) s.hard = BUG != Bug.HARD_DECLINE_RETRIED; else if (!scheduled) s.hard = false;   // a new card clears a hard decline
        }
        void advance(Sub s, int day) { s.idx++; s.nextRetry = s.idx < OFFS.length ? (BUG == Bug.DUNNING_FROM_LAST_ATTEMPT ? day : s.first) + OFFS[s.idx] : -1; }
        void job(int day) {
            calls = 0;
            for (Inv inv : new ArrayList<>(invoices.values())) if (inv.pending != null) {               // a crashed run left these: ask the bank by key
                Pend p = inv.pending; record(subs[inv.sub], inv, bank.status(p.key()), p.day(), p.scheduled());
            }
            for (Sub s : subs) {
                if (s.status == ACTIVE && s.nextRenewal == day) {
                    if (s.cancelAtEnd) { trans(s, day, CANCELLED); byRequest++; continue; }
                    String ik = s.id + ":" + (s.k + 1); Inv inv = invoices.get(ik);                    // one invoice per (subscription, period)
                    if (inv == null) { inv = new Inv(s.id, s.k + 1, ik + (dupIds > 0 ? "#" + dupIds : ""), day); invoices.put(ik, inv); }
                    attempt(s, inv, day, true);
                } else if (s.status == PAST_DUE && day == s.nextRetry) {
                    if (s.hard) advance(s, day); else attempt(s, s.dun, day, true);                     // after a hard decline, wait for a new card
                }
            }
        }
        void runDay(int day, Random r, List<int[]> events) {
            boolean crashDay = r.nextDouble() < w.crash(), rerun = r.nextDouble() < w.rerun(); int at = 1 + r.nextInt(12);
            crashAt = crashDay ? at : -1;
            while (true) {
                try { job(day); break; }
                catch (Crash c) {
                    crashes++; crashAt = -1;
                    if (BUG == Bug.INVOICE_SAVED_AFTER_CHARGE && c.inv.attempts == 1) { invoices.remove(c.inv.sub + ":" + c.inv.k); dupIds++; }   // the new invoice was never saved
                }
            }
            if (rerun) job(day);                                                                       // the scheduler ran the job twice
            for (int[] e : events) {                                                                   // {day, type 0 card / 1 cancel, sub}
                Sub s = subs[e[2]];
                if (e[1] == 0) { s.card++; if (s.status == PAST_DUE && BUG != Bug.CARD_UPDATE_NO_RETRY) { cardRetries++; attempt(s, s.dun, day, false); } }
                else if (s.status == PAST_DUE) { trans(s, day, CANCELLED); byRequest++; }
                else if (s.status == ACTIVE) { if (BUG == Bug.CANCEL_AT_PERIOD_END_IMMEDIATE) { trans(s, day, CANCELLED); byRequest++; } else s.cancelAtEnd = true; }
            }
            for (Sub s : subs) if (s.status == PAST_DUE && day == s.cancelDay) { trans(s, day, CANCELLED); byDunning++; }
        }
    }

    // ---------- the truth: one subscription at a time, straight from the calendar ----------
    record Truth(List<int[]> invoices, List<int[]> attempts, List<int[]> trans, int paid) {}         // invoices {k, day}; attempts {k, n, card, day}
    static LocalDate clamp(LocalDate start, int k) {                                                   // month + k, day = min(anchor, month length)
        int m0 = start.getYear() * 12 + start.getMonthValue() - 1 + k; LocalDate first = LocalDate.of(m0 / 12, m0 % 12 + 1, 1);
        return first.withDayOfMonth(Math.min(start.getDayOfMonth(), first.lengthOfMonth()));
    }
    static Truth truth(World w, int sub, LocalDate start, int[] cards, int cancel) {                   // cards: sorted days of card updates; cancel: request day or -1
        List<int[]> inv = new ArrayList<>(), att = new ArrayList<>(), tr = new ArrayList<>(); int paid = 0, endD = d(END);
        java.util.function.IntBinaryOperator cardAt = (day, incl) -> { int c = 0; for (int x : cards) if (x < day || (incl == 1 && x == day)) c++; return c; };
        for (int k = 1; ; k++) {
            int R = d(clamp(start, k)); if (R > endD) break;
            if (cancel >= 0 && cancel < R) { tr.add(new int[]{R, CANCELLED}); break; }
            inv.add(new int[]{k, R}); int n = 1, c = cardAt.applyAsInt(R, 0); Out o = oracle(w, sub, k, n, c); att.add(new int[]{k, n, c, R});
            if (o == Out.OK) { paid++; continue; }
            int F = R; boolean hard = o == Out.HARD, ok = false, cancelled = false; tr.add(new int[]{F, PAST_DUE});
            for (int day = F; day <= F + 7 && day <= endD && !ok && !cancelled; day++) {
                if (day > F && (day - F == 1 || day - F == 3 || day - F == 5 || day - F == 7) && !hard) {
                    c = cardAt.applyAsInt(day, 0); o = oracle(w, sub, k, ++n, c); att.add(new int[]{k, n, c, day});
                    if (o == Out.OK) ok = true; else if (o == Out.HARD) hard = true;
                }
                int seen = cardAt.applyAsInt(day, 0);
                for (int x : cards) if (x == day && !ok) {                                            // each card update: retry at once with the new card
                    o = oracle(w, sub, k, ++n, ++seen); att.add(new int[]{k, n, seen, day});
                    if (o == Out.OK) ok = true; else hard = o == Out.HARD;
                }
                if (ok) { paid++; tr.add(new int[]{day, ACTIVE}); }
                else if (cancel == day) { tr.add(new int[]{day, CANCELLED}); cancelled = true; }
                else if (day == F + 7) { tr.add(new int[]{day, CANCELLED}); cancelled = true; }
            }
            if (!ok) break;                                                                            // cancelled, or the calendar ended during dunning
        }
        return new Truth(inv, att, tr, paid);
    }

    // ---------- one world ----------
    static String key(List<int[]> l) { StringBuilder b = new StringBuilder(); for (int[] a : l) b.append(Arrays.toString(a)); return b.toString(); }
    static PrintWriter dump;
    static long[] run(World w, boolean print) {
        Random r = new Random(w.seed()); int n = w.n(); Sub[] subs = new Sub[n]; int[][] cards = new int[n][]; int[] cancel = new int[n]; long[] prices = {19_900, 49_900, 99_900};
        List<int[]> events = new ArrayList<>(); int lateAnchors = 0;
        for (int i = 0; i < n; i++) {
            LocalDate st;                                                                              // a quarter start on the 28th-31st (clamped), the rest on any day of 2024
            if (r.nextInt(4) == 0) { LocalDate m = LocalDate.of(2024, 1 + r.nextInt(12), 1); st = m.withDayOfMonth(Math.min(28 + r.nextInt(4), m.lengthOfMonth())); }
            else st = DAY0.plusDays(r.nextInt(366));
            if (st.getDayOfMonth() >= 29) lateAnchors++;
            subs[i] = new Sub(i, st, prices[r.nextInt(3)]);
            int m = r.nextInt(7); cards[i] = new int[m]; for (int j = 0; j < m; j++) cards[i][j] = d(st) + 1 + r.nextInt(d(END) - d(st)); Arrays.sort(cards[i]);
            cancel[i] = r.nextInt(5) == 0 ? d(st) + 1 + r.nextInt(d(END) - d(st)) : -1;
            for (int x : cards[i]) events.add(new int[]{x, 0, i}); if (cancel[i] >= 0) events.add(new int[]{cancel[i], 1, i});
        }
        events.sort(Comparator.<int[]>comparingInt(e -> e[0]).thenComparingInt(e -> e[1]).thenComparingInt(e -> e[2]));
        Bank bank = new Bank(w); Sys sys = new Sys(w, bank, subs); Random days = new Random(w.seed() * 31 + 7); int ei = 0;
        for (int day = 0; day <= d(END); day++) {
            List<int[]> today = new ArrayList<>(); while (ei < events.size() && events.get(ei)[0] == day) today.add(events.get(ei++));
            sys.runDay(day, days, today);
        }
        // compare every subscription with its truth
        Map<Integer, List<int[]>> invBy = new HashMap<>(), attBy = new HashMap<>();
        for (Inv v : sys.invoices.values()) invBy.computeIfAbsent(v.sub, x -> new ArrayList<>()).add(new int[]{v.k, v.created});
        for (int[] a : bank.log) attBy.computeIfAbsent(a[0], x -> new ArrayList<>()).add(new int[]{a[1], a[2], a[3], a[4]});
        long wrongInv = 0, wrongAtt = 0, wrongTr = 0, doubles = 0, wrongPaid = 0, tPaid = 0, tMoney = 0, renewals = 0, attempts = 0;
        for (int i = 0; i < n; i++) {
            Truth t = truth(w, i, subs[i].start, cards[i], cancel[i]); tPaid += t.paid(); tMoney += t.paid() * subs[i].price; renewals += t.invoices().size(); attempts += t.attempts().size();
            List<int[]> si = invBy.getOrDefault(i, List.of()); si = new ArrayList<>(si); si.sort(Comparator.<int[]>comparingInt(a -> a[0]).thenComparingInt(a -> a[1]));
            if (!key(si).equals(key(t.invoices()))) wrongInv++;
            if (!key(attBy.getOrDefault(i, List.of())).equals(key(t.attempts()))) wrongAtt++;
            if (!key(subs[i].trans).equals(key(t.trans()))) wrongTr++;
            int sp = 0; for (Map.Entry<String, Integer> e : bank.okCount.entrySet()) if (e.getKey().startsWith(i + ":")) { sp += e.getValue(); if (e.getValue() > 1) doubles++; }
            if (sp != t.paid()) wrongPaid++;
            if (dump != null) {
                dump.println("S " + i + " " + subs[i].start + " " + subs[i].price + " " + cancel[i] + " " + Arrays.toString(cards[i]).replace(" ", ""));
                for (int[] a : si) dump.println("I " + i + " " + a[0] + " " + a[1]);
                for (int[] a : attBy.getOrDefault(i, List.of())) dump.println("A " + i + " " + a[0] + " " + a[1] + " " + a[2] + " " + a[3]);
                for (int[] a : subs[i].trans) dump.println("T " + i + " " + a[0] + " " + ST[a[1]]);
            }
        }
        if (print) {
            System.out.printf("%s: %,d subscriptions (%,d with an anchor on the 29th-31st), %,d renewals, %,d bank attempts, %,d declines, %,d timeouts, %,d job crashes%n",
                w.name(), n, lateAnchors, sys.invoices.size(), bank.log.size(), sys.declines, sys.timeouts, sys.crashes);
            System.out.printf("  %,d card-update retries; cancelled by dunning %,d, on request %,d; collected Rs %,.2f (truth Rs %,.2f)%n", sys.cardRetries, sys.byDunning, sys.byRequest, bank.money / 100.0, tMoney / 100.0);
            System.out.printf("  checks: wrong invoices %d, wrong bank attempts %d, wrong status changes %d, charged twice %d, wrong paid counts %d (truth: %,d renewals, %,d attempts, %,d paid)%n",
                wrongInv, wrongAtt, wrongTr, doubles, wrongPaid, renewals, attempts, tPaid);
        }
        return new long[]{wrongInv, wrongAtt, wrongTr, doubles, wrongPaid};
    }

    public static void main(String[] args) throws IOException {
        System.out.println("== renewal dates for a subscription started on 2024-01-31 ==");
        Sub s = new Sub(0, LocalDate.of(2024, 1, 31), 49_900); LocalDate chained = s.start;
        for (int k = 1; k <= 6; k++) {
            chained = chained.plusMonths(1); LocalDate roll = s.start.withDayOfMonth(1).plusMonths(k).plusDays(30);
            System.out.printf("  k=%d  from the start: %s   chained plusMonths(1): %s   first-of-month + 30 days: %s%n", k, s.start.plusMonths(k), chained, roll);
        }
        System.out.println("== one renewal that fails: declined on 31 Mar, retries on 1 and 3 Apr fail, a new card on 3 Apr ==");
        World demo = new World("demo", 1, 0, 0, 0, 0, 0, 1); Bank b = new Bank(demo); b.script = new HashMap<>(Map.of("0:2:1", Out.SOFT, "0:2:2", Out.SOFT, "0:2:3", Out.SOFT));
        Sub asha = new Sub(0, LocalDate.of(2024, 1, 31), 49_900); Sys sys = new Sys(demo, b, new Sub[]{asha}); Random none = new Random(0);
        for (int day = 0; day <= d(LocalDate.of(2024, 5, 1)); day++) {
            List<int[]> ev = day == d(LocalDate.of(2024, 4, 3)) ? List.<int[]>of(new int[]{day, 0, 0}) : List.of(); sys.runDay(day, none, ev);
        }
        for (int[] a : b.log) System.out.printf("  %s  invoice k=%d attempt %d card %d -> %s%n", date(a[4]), a[1], a[2], a[3], Out.values()[a[5]]);
        StringBuilder t = new StringBuilder(); for (int[] x : asha.trans) t.append(date(x[0])).append(' ').append(ST[x[1]]).append("; ");
        System.out.println("  status changes: " + t + "next renewal " + date(asha.nextRenewal) + " (the anchor stays the 31st, not the day she paid)");
        System.out.println("  (the real oracle, not this script, decides the outcomes in the worlds below)");
        World normal = new World("normal", 1500, 0.08, 0.01, 0.02, 0, 0, 118), flaky = new World("flaky", 1500, 0.20, 0.03, 0.10, 0.10, 0.15, 1118);
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        if (dump != null) dump.println("W normal 118 0.08 0.01"); run(normal, true);
        if (dump != null) dump.println("W flaky 1118 0.20 0.03"); run(flaky, true);
        if (dump != null) { dump.close(); dump = null; }
        System.out.println("== planted bugs (normal / flaky): wrong invoices, attempts, status changes, charged twice, paid counts ==");
        int caught = 0;
        for (Bug bg : Bug.values()) {
            if (bg == Bug.NONE) continue; BUG = bg; long[] p = run(normal, false), q = run(flaky, false); BUG = Bug.NONE;
            boolean c = Arrays.stream(p).sum() + Arrays.stream(q).sum() > 0; if (c) caught++;
            System.out.printf("  %-31s %s / %s%n", bg + ":", Arrays.toString(p), Arrays.toString(q));
        }
        System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== renewal dates for a subscription started on 2024-01-31 ==
  k=1  from the start: 2024-02-29   chained plusMonths(1): 2024-02-29   first-of-month + 30 days: 2024-03-02
  k=2  from the start: 2024-03-31   chained plusMonths(1): 2024-03-29   first-of-month + 30 days: 2024-03-31
  k=3  from the start: 2024-04-30   chained plusMonths(1): 2024-04-29   first-of-month + 30 days: 2024-05-01
  k=4  from the start: 2024-05-31   chained plusMonths(1): 2024-05-29   first-of-month + 30 days: 2024-05-31
  k=5  from the start: 2024-06-30   chained plusMonths(1): 2024-06-29   first-of-month + 30 days: 2024-07-01
  k=6  from the start: 2024-07-31   chained plusMonths(1): 2024-07-29   first-of-month + 30 days: 2024-07-31
== one renewal that fails: declined on 31 Mar, retries on 1 and 3 Apr fail, a new card on 3 Apr ==
  2024-02-29  invoice k=1 attempt 1 card 0 -> OK
  2024-03-31  invoice k=2 attempt 1 card 0 -> SOFT
  2024-04-01  invoice k=2 attempt 2 card 0 -> SOFT
  2024-04-03  invoice k=2 attempt 3 card 0 -> SOFT
  2024-04-03  invoice k=2 attempt 4 card 1 -> OK
  2024-04-30  invoice k=3 attempt 1 card 1 -> OK
  status changes: 2024-03-31 past_due; 2024-04-03 active; next renewal 2024-05-31 (the anchor stays the 31st, not the day she paid)
  (the real oracle, not this script, decides the outcomes in the worlds below)
normal: 1,500 subscriptions (371 with an anchor on the 29th-31st), 21,700 renewals, 23,569 bank attempts, 2,097 declines, 513 timeouts, 0 job crashes
  15 card-update retries; cancelled by dunning 214, on request 270; collected Rs 12,415,128.00 (truth Rs 12,415,128.00)
  checks: wrong invoices 0, wrong bank attempts 0, wrong status changes 0, charged twice 0, wrong paid counts 0 (truth: 21,700 renewals, 23,569 attempts, 21,472 paid)
flaky: 1,500 subscriptions (414 with an anchor on the 29th-31st), 17,810 renewals, 22,251 bank attempts, 5,106 declines, 2,192 timeouts, 64 job crashes
  46 card-update retries; cancelled by dunning 638, on request 220; collected Rs 9,791,255.00 (truth Rs 9,791,255.00)
  checks: wrong invoices 0, wrong bank attempts 0, wrong status changes 0, charged twice 0, wrong paid counts 0 (truth: 17,810 renewals, 22,251 attempts, 17,145 paid)
== planted bugs (normal / flaky): wrong invoices, attempts, status changes, charged twice, paid counts ==
  ANCHOR_DRIFT:                   [315, 315, 211, 0, 10] / [295, 295, 280, 0, 11]
  END_OF_MONTH_ROLLS_OVER:        [323, 323, 57, 0, 1] / [320, 320, 132, 0, 4]
  ANCHOR_RESET_ON_LATE_PAY:       [928, 928, 611, 0, 156] / [1160, 1160, 1107, 0, 248]
  INVOICE_SAVED_AFTER_CHARGE:     [0, 0, 0, 0, 0] / [0, 43, 0, 32, 31]
  RETRY_WITH_NEW_KEY:             [10, 428, 81, 459, 400] / [122, 1040, 598, 1614, 948]
  TIMEOUT_AS_DECLINE:             [11, 398, 400, 453, 396] / [137, 945, 945, 1595, 938]
  HARD_DECLINE_RETRIED:           [206, 223, 220, 0, 217] / [610, 662, 651, 0, 638]
  DUNNING_FROM_LAST_ATTEMPT:      [13, 127, 126, 0, 14] / [115, 530, 502, 0, 120]
  CANCEL_AT_PERIOD_END_IMMEDIATE: [0, 0, 270, 0, 0] / [0, 0, 220, 0, 0]
  CARD_UPDATE_NO_RETRY:           [4, 15, 15, 0, 4] / [21, 45, 42, 0, 21]
caught 10 of 10
```

**Reading the output:**
- **The dates:** from the start, a 31st anchor gives 29 Feb, 31 Mar, 30 Apr, 31 May, 30 Jun, 31 Jul. Chaining `plusMonths(1)` gives 29 Feb and then **the 29th forever**: once clamped, the anchor is lost. "First of the month plus 30 days" gives **2 March and 31 March** (no February renewal at all, two in March), then 1 May and 31 May, 1 July and 31 July: every short month is skipped and the next month is charged twice.
- **The dunning demo** is the dry run above: four attempts on invoice k=2, active again on 3 April, and the next renewal on 30 April and then **31 May**, not "a month after she paid".
- **Normal world:** 21,700 renewals and 23,569 bank attempts; 2,097 declines, 513 lost answers; 214 cancelled by dunning, 270 on request; ₹1,24,15,128 collected, the same as the truth. **0** wrong invoices, attempts or status changes, 0 charged twice.
- **Flaky world:** 64 crashes in the middle of the job, 2,192 lost answers, reruns on 15% of days: still **0** everywhere. The pending rows and the computed keys did their job.
- **The bugs** (the five numbers are wrong invoices, wrong bank attempts, wrong status changes, invoices charged twice, wrong paid counts):
  - **Dates:** `ANCHOR_DRIFT`, `END_OF_MONTH_ROLLS_OVER` and `ANCHOR_RESET_ON_LATE_PAY` put renewals on the wrong days for about 300 (and, for the reset, about 900 to 1,200) subscriptions.
  - **Charging twice:** `RETRY_WITH_NEW_KEY` and `TIMEOUT_AS_DECLINE` charged hundreds of invoices twice (459 and 453 in the normal world, about 1,600 in the flaky one). `INVOICE_SAVED_AFTER_CHARGE` only shows when the job crashes: 32 invoices charged twice in the flaky world, none in the normal one.
  - **Dunning:** `HARD_DECLINE_RETRIED` (extra attempts on dead cards), `DUNNING_FROM_LAST_ATTEMPT` (retries too late, so fewer recovered), `CARD_UPDATE_NO_RETRY` (the customer fixed their card and still got cancelled or waited).
  - **Cancel:** `CANCEL_AT_PERIOD_END_IMMEDIATE` only changes status days (270 / 220 subscriptions lost days they had paid for).

**The independent check, `xcheck.py`:**

```python
# Independent check of SubSim's dump: every subscription's invoices, bank attempts and status changes, redone in Python
import sys, calendar, datetime as dt
M = (1 << 64) - 1; DAY0 = dt.date(2024, 1, 1); END = (dt.date(2025, 12, 31) - DAY0).days
def mix(z):
    z = (z + 0x9E3779B97F4A7C15) & M; z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & M; z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & M; return z ^ (z >> 31)
def u(salt, *xs):
    h = mix(salt & M)
    for x in xs: h = mix(h ^ (x & M))
    return (h >> 11) * 2.0 ** -53
def outcome(w, sub, k, n, card):
    x = u(w['seed'], sub, k, n, card); return 'HARD' if x < w['hard'] else 'SOFT' if x < w['hard'] + w['soft'] else 'OK'
def month_add(y, m, day, k):                                    # the month k months later, the day clamped to its length
    y2, m2 = divmod(y * 12 + m - 1 + k, 12); return dt.date(y2, m2 + 1, min(day, calendar.monthrange(y2, m2 + 1)[1]))
def expect(w, sub, start, cards, cancel, variant=None):
    inv, att, tr = [], [], []; prev = start
    for k in range(1, 100):
        R_date = month_add(prev.year, prev.month, prev.day, 1) if variant == 'chained' else month_add(start.year, start.month, start.day, k); prev = R_date
        R = (R_date - DAY0).days
        if R > END: break
        if 0 <= cancel < R: tr.append((R, 'cancelled')); break
        inv.append((k, R)); n = 1; card = sum(x < R for x in cards); o = outcome(w, sub, k, n, card); att.append((k, n, card, R))
        if o == 'OK': continue
        F = R; hard = o == 'HARD'; ok = False; tr.append((F, 'past_due')); due = [F + 1, F + 3, F + 5, F + 7] if variant != 'fromlast' else [F + 1]
        for day in range(F, min(F + 7, END) + 1):
            if day in due and day > F:
                if not hard:
                    card = sum(x < day for x in cards); n += 1; o = outcome(w, sub, k, n, card); att.append((k, n, card, day))
                    ok = o == 'OK'; hard = hard or o == 'HARD'
                if variant == 'fromlast' and len(due) < 4: due.append(day + [1, 3, 5, 7][len(due)])   # the next retry counted from this one
            if variant != 'nocard':
                seen = sum(x < day for x in cards)
                for x in cards:
                    if x == day and not ok:
                        seen += 1; n += 1; o = outcome(w, sub, k, n, seen); att.append((k, n, seen, day)); ok = o == 'OK'; hard = o == 'HARD'
            if ok: tr.append((day, 'active')); break
            if cancel == day or day == F + 7: tr.append((day, 'cancelled')); break
        if not ok: break
    return inv, att, tr
worlds, cur = [], None
for line in open(sys.argv[1]):
    f = line.split()
    if f[0] == 'W': cur = {'name': f[1], 'seed': int(f[2]), 'soft': float(f[3]), 'hard': float(f[4]), 'subs': {}}; worlds.append(cur)
    elif f[0] == 'S': cur['subs'][int(f[1])] = {'start': dt.date.fromisoformat(f[2]), 'cancel': int(f[4]), 'cards': [int(x) for x in f[5].strip('[]').split(',') if x], 'I': [], 'A': [], 'T': []}
    elif f[0] == 'I': cur['subs'][int(f[1])]['I'].append((int(f[2]), int(f[3])))
    elif f[0] == 'A': cur['subs'][int(f[1])]['A'].append(tuple(int(x) for x in f[2:6]))
    elif f[0] == 'T': cur['subs'][int(f[1])]['T'].append((int(f[2]), f[3]))
for w in worlds:
    bad = {'I': 0, 'A': 0, 'T': 0}; nI = nA = nT = 0; sens = {}
    for i, s in w['subs'].items():
        inv, att, tr = expect(w, i, s['start'], s['cards'], s['cancel']); nI += len(inv); nA += len(att); nT += len(tr)
        bad['I'] += s['I'] != inv; bad['A'] += s['A'] != att; bad['T'] += s['T'] != tr
        for v in ('chained', 'fromlast', 'nocard'): sens[v] = sens.get(v, 0) + ((s['I'], s['A'], s['T']) != expect(w, i, s['start'], s['cards'], s['cancel'], v))
    print(f"{w['name']}: {len(w['subs']):,} subscriptions, {nI:,} invoices, {nA:,} bank attempts, {nT:,} status changes; subscriptions differing: invoices {bad['I']}, attempts {bad['A']}, status changes {bad['T']}")
    print(f"  [if renewals were chained month to month] subscriptions differing: {sens['chained']:,}; [if retries counted from the last attempt]: {sens['fromlast']:,}; [if a new card did not retry]: {sens['nocard']:,}")
```

Output on the dump of the same run:

```text
normal: 1,500 subscriptions, 21,700 invoices, 23,569 bank attempts, 4,116 status changes; subscriptions differing: invoices 0, attempts 0, status changes 0
  [if renewals were chained month to month] subscriptions differing: 318; [if retries counted from the last attempt]: 127; [if a new card did not retry]: 15
flaky: 1,500 subscriptions, 17,810 invoices, 22,251 bank attempts, 8,391 status changes; subscriptions differing: invoices 0, attempts 0, status changes 0
  [if renewals were chained month to month] subscriptions differing: 300; [if retries counted from the last attempt]: 530; [if a new card did not retry]: 45
```

- Every subscription's invoices, bank attempts and status changes agree with the Python replay in both worlds.
- The three "if" lines rerun the Python with a wrong rule: chained renewals, retries counted from the last attempt, and no retry on a new card; each changes hundreds (or for the card rule, 15 and 45) of subscriptions, so the check can tell.

## 10. Deep dive: never charging twice
- **Three places a duplicate charge comes from:** the job runs twice; the job crashes after the gateway charged; the gateway's answer is lost. Each needs its own guard, and the sim has a bug for each.
- **One invoice per period:** a unique constraint on `(subscription, k)`. Reruns find the existing invoice instead of creating a second one.
- **A computed idempotency key per attempt:** `invoice-a{n}`. The gateway (from memory: Stripe and others keep keys for at least 24 hours) returns the original answer for a repeated key. Because the key is computed from saved data, a rerun produces the same key.
- **Write the attempt before the call:** if the invoice or the attempt row is only saved **after** the gateway answers, a crash in between loses the key, and the rerun makes a new invoice with a new id and a new key (`INVOICE_SAVED_AFTER_CHARGE`: 32 double charges in the flaky world).
- **A lost answer is "unknown", not "failed":** ask the gateway by key (or resend the same key). Treating it as a decline (`TIMEOUT_AS_DECLINE`) starts dunning for someone who paid, and the next retry charges them again; resending with a new key (`RETRY_WITH_NEW_KEY`) is a brand-new charge.
- **Reconcile anyway:** once a day, compare the gateway's settlement report with our attempts (Day 100). It catches what every guard missed.

## 11. Deep dive: finding the subscriptions due today, timed
Two ways: scan every subscription's `next_renewal`, or keep an index from day to subscriptions:

```java
import java.util.*;
// Finding the subscriptions due today: scan every row, or keep a due-date index (a TreeMap from day to ids); in memory, and counting rows read
public class SubBench {
    static long scan(int[] next, int days) {                                     // returns a checksum of the ids handled
        long sum = 0;
        for (int day = 0; day < days; day++)
            for (int i = 0; i < next.length; i++) if (next[i] == day) { sum += i; next[i] = day + 28 + (i % 4); }
        return sum;
    }
    static long handled;
    static long index(int[] next, int days) {
        TreeMap<Integer, List<Integer>> due = new TreeMap<>(); long sum = 0; handled = 0;
        for (int i = 0; i < next.length; i++) due.computeIfAbsent(next[i], k -> new ArrayList<>()).add(i);
        for (int day = 0; day < days; day++) {
            List<Integer> ids = due.remove(day); if (ids == null) continue;
            for (int i : ids) { sum += i; handled++; int nd = day + 28 + (i % 4); next[i] = nd; due.computeIfAbsent(nd, k -> new ArrayList<>()).add(i); }
        }
        return sum;
    }
    public static void main(String[] args) {
        for (int n : new int[]{10_000, 100_000, 1_000_000}) {
            Random r = new Random(118); int[] base = new int[n]; for (int i = 0; i < n; i++) base[i] = r.nextInt(31);
            long bs = Long.MAX_VALUE, bi = Long.MAX_VALUE, s1 = 0, s2 = 0; int days = 90;
            for (int round = 0; round < 7; round++) {
                int[] a = base.clone(), b = base.clone();
                long t0 = System.nanoTime(); s1 = scan(a, days); long t1 = System.nanoTime(); s2 = index(b, days); long t2 = System.nanoTime();
                if (round >= 2) { bs = Math.min(bs, t1 - t0); bi = Math.min(bi, t2 - t1); }
                if (!Arrays.equals(a, b)) throw new AssertionError("different schedules");
            }
            System.out.printf("%,9d subscriptions, 90 days: scan %,d us a day, index %,d us a day (index built once inside); rows read a day: scan %,d, index %,d; same ids in both: %b%n",
                n, bs / days / 1000, bi / days / 1000, n, handled / days, s1 == s2);
        }
    }
}
```

Real output (JDK 21):

```text
   10,000 subscriptions, 90 days: scan 8 us a day, index 29 us a day (index built once inside); rows read a day: scan 10,000, index 337; same ids in both: true
  100,000 subscriptions, 90 days: scan 70 us a day, index 267 us a day (index built once inside); rows read a day: scan 100,000, index 3,376; same ids in both: true
1,000,000 subscriptions, 90 days: scan 541 us a day, index 1,694 us a day (index built once inside); rows read a day: scan 1,000,000, index 33,782; same ids in both: true
```

**Reading the output:**
- **In memory, the scan wins:** 4–8 / 48–70 / 514–558 µs a day for 10,000 / 100,000 / 1,000,000 subscriptions, against 18–30 / 152–267 / 1,408–1,694 µs for a `TreeMap<Integer, List<Integer>>`. A plain `int[]` is a few megabytes read in order, which CPUs do very fast; the index boxes every id and allocates lists.
- **What the index saves is rows read:** 33,782 instead of 1,000,000 a day. In a database each row is far more expensive than an array element (it may come from disk, and it holds locks and cache space), so a real system uses an **index on `next_renewal`** (and on `next_retry`) and reads only `WHERE next_renewal = today`.
- **Lesson:** measure in the setting you'll run in. "An index is faster" is true for a 40-million-row table, not automatically for an array in memory.

## 12. Deep dive: the dunning policy
- **Why wait between retries:** a soft decline often means "not enough money today"; salaries and top-ups arrive on certain days. Retrying the same hour mostly fails again, costs fees, and may trip the bank's fraud rules.
- **Why from the first failure:** a fixed calendar (`+1, +3, +5, +7`) makes the grace period predictable for the customer and for support. Counting from the last attempt (`DUNNING_FROM_LAST_ATTEMPT`) stretches the gaps (+1, +4, +9) so the 7-day window ends after only two retries.
- **Hard declines:** don't retry a stolen or closed card (`HARD_DECLINE_RETRIED` changed the bank attempts of 223 and 662 subscriptions: tries on dead cards). Ask the customer for a new card instead. From memory: card networks run "account updater" services that give merchants a reissued card's new number and expiry.
- **A new card = retry now:** the customer just acted; charging immediately is what they expect, and it recovers money days earlier (`CARD_UPDATE_NO_RETRY`).
- **Emails:** "payment failed, we'll retry on …", "card updated, thank you", "last try tomorrow", "cancelled". Write them to the outbox with the status change, so they're neither lost nor sent twice.
- **Grace and access:** past-due customers keep access (here for 7 days). Cutting access on the first decline loses customers whose bank was just slow.
- **Don't move the anchor:** a late payment pays for the **same** period; the next renewal stays on the anchor (`ANCHOR_RESET_ON_LATE_PAY` moved 928 and 1,160 subscriptions' dates, and gave late payers free days).
- **Smart retries** (from memory: some gateways pick retry times with a model trained on past successes) can recover more; a fixed schedule is the honest, testable baseline.

## 13. Failures
| Failure | What happens | What saves you |
|---|---|---|
| The job crashes after a charge | the rerun could charge again | the pending attempt row + the same computed key; ask the gateway by key |
| The scheduler runs the job twice | a second invoice and charge | unique `(subscription, k)`; the subscription is no longer due |
| The gateway's answer is lost | paid but we don't know | "unknown": look the charge up by key before anything else |
| The gateway is down for hours | renewals fail | treat "gateway unavailable" as "not attempted": leave it due and retry later that day; don't start dunning |
| 28 February spike | the night window overflows | capacity for the peak, spread renewals over the day, rate-limit politely |
| Two workers take one subscription | double processing | partition by id; a version check on the subscription row |
| The access cache is stale | a cancelled user watches a bit longer, or a paid one is blocked | short TTL plus an event on each status change |
| A bug charged people twice | angry customers, regulator trouble | the reconciliation report finds it; refund from the attempts table; the "charged twice" check in tests |
| Clock or time-zone mix-ups | renewal a day early or late | compute dates in the customer's zone (or one fixed zone), as dates, not timestamps |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `LocalDate.plusMonths(k)` | adds months and **clamps** to the last valid day (31 Jan + 1 month = 29 Feb 2024) |
| `LocalDate.withDayOfMonth(d)` / `lengthOfMonth()` | set the day / how many days the month has (the truth's own clamp) |
| `LocalDate.toEpochDay()` / `ofEpochDay` | a date as a day number, so day arithmetic is plain `int` maths |
| `TreeMap` / `remove(day)` | the due-date index in the bench; sorted by day |
| `HashMap.merge` | counting OK charges per invoice at the bank |
| `Comparator.comparingInt(...).thenComparingInt(...)` | sorting events by day, type, subscription |
| `RuntimeException(msg, cause, false, false)` | a cheap exception with no stack trace, used to simulate a crash |
| `Random(seed)` | the same subscriptions, events and crash days every run |
| `record` | `World`, `Pend`, `Truth`: small immutable value types |

## 15. Common mistakes
1. **Chaining renewal dates** (`last.plusMonths(1)`): a 31st anchor drifts to the 29th after February.
2. **Adding days instead of months** (30 days, or "first of month + anchor − 1"): renewals skip or double up around short months.
3. **Moving the anchor to the payment day** after a late payment.
4. **Random idempotency keys created at call time** and not saved: a crash loses them.
5. **Saving the invoice or attempt after the gateway call.**
6. **Treating a timeout as a failure,** or retrying it with a new key.
7. **Retrying hard declines.**
8. **Counting retry days from the last attempt,** or retrying every hour.
9. **Ignoring a new card** during dunning.
10. **Cancelling at once when the customer asked to cancel at period end.**
11. **Testing only with a perfect gateway:** the crash and timeout bugs never show.

## 16. Every-corner checklist
- [ ] Renewal `k` from the start date, clamped; leap years; anchors 29, 30, 31.
- [ ] One invoice per `(subscription, k)`, enforced by the database.
- [ ] Attempt row (pending) before the gateway call; key = invoice + attempt number.
- [ ] Timeout → look up by key; pending rows resolved first on every run.
- [ ] Soft vs hard decline; hard stops scheduled retries until a new card.
- [ ] Retries on fixed days from the first failure; cancel at the end of the window.
- [ ] New card → immediate retry if past due.
- [ ] Cancel: period end if active, now if past due.
- [ ] Status changes with their day, and emails via the outbox.
- [ ] The job is idempotent: run it twice, nothing changes.
- [ ] Capacity for 28 February; spread load; respect gateway limits.
- [ ] Daily reconciliation with the gateway's report.

## 17. Interview questions with answers
1. **A customer subscribes on 31 January. When do they renew?** On the last day of each shorter month (29 Feb in a leap year, 30 Apr) and on the 31st otherwise; always computed from the start date, never chained.
2. **How do you make sure a customer is never charged twice?** One invoice per period (unique key), an attempt row written before the call, a deterministic idempotency key per attempt, and lookups by key after crashes and timeouts. Plus daily reconciliation.
3. **The gateway call timed out. What now?** The charge may have happened. Ask the gateway by the same key (or resend with the same key); act on the real answer. Never assume failure, never use a new key.
4. **The job crashed halfway. How do you restart it?** Just run it again: pending attempts are resolved by key first; invoices already made are found by their unique key; subscriptions already renewed are no longer due.
5. **How do you find the subscriptions due today among 40 million?** An index on `next_renewal` (and `next_retry`); partition the due list across workers by id. Don't scan the table.
6. **Why is 28 February special?** Anchors 28, 29, 30 and 31 all renew on it: 3.4× an ordinary day here. Size for it.
7. **Soft vs hard decline?** Soft may succeed later (retry on a schedule); hard won't (stolen, closed): stop and ask for a new card.
8. **What's dunning, and how would you design it?** The retry-and-remind process after a failed renewal: fixed retry days from the first failure, immediate retry on a new card, emails at each step, access during a grace period, cancellation at the end.
9. **A late payment arrives on day 3 of dunning. When is the next renewal?** On the anchor, as before. The payment covers the period that started on the renewal date.
10. **Batch job or a timer per subscription?** A nightly (or hourly) batch over an index is simpler to run, monitor and rerun; per-subscription timers (a delay queue) spread load naturally but are harder to audit and to replay after a bug. Many systems use a batch that runs often.
11. **How would you test this?** A simulation with a deterministic fake gateway, crashes and timeouts, checked against a truth that computes the expected invoices, attempts and statuses straight from the calendar, plus planted bugs to prove the checks can fail.

## 18. Scenario-based questions
1. **"Customers who joined on the 31st say we charge them on the 29th."** The renewal date is chained from the previous renewal; compute from the start date and fix the stored next dates.
2. **"Support found 400 customers charged twice last night."** A timeout or crash path made a new key; find them in the attempts table and the gateway report, refund, then add the lookup-by-key step and a test with lost answers.
3. **"The renewal job didn't finish before morning on 28 February."** Peak sizing: more workers, spread renewals over the day, and check the gateway's rate limit.
4. **"A customer updated their card but was still cancelled."** The card update didn't trigger a retry (or a hard-decline flag wasn't cleared); retry on update and clear the stop on a new card.
5. **"Finance says revenue recovery from failed payments dropped."** Check the retry schedule (counted from the last attempt?), hard declines being retried and burning attempts, and whether emails go out.
6. **"After the gateway outage, thousands went into dunning."** "Gateway unavailable" was treated as a decline; treat it as "not attempted" and retry later that day.

## 19. Practice tasks and quick revision
**Practice:** [Day 118 practice problems](day-118-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems.

**Tasks:**
1. Add yearly plans with an anchor of 29 February: what happens in common years, and what should?
2. Add "pause for up to 3 months" without moving the anchor.
3. Add the rule "gateway unavailable is not a decline" to `SubSim` with a gateway outage day, and a check that nobody enters dunning because of it.

**Quick revision:**
- Renewal `k` = start + `k` months, clamped; never chain.
- One invoice per `(subscription, k)`; attempt row before the call; key = invoice + attempt number.
- Timeout = unknown: look it up by key.
- Retries at first failure + 1, 3, 5, 7; hard decline stops them; a new card retries now.
- Cancel at period end when active, now when past due; late payments keep the anchor.
- 28 February carries anchors 28–31: plan for 3.4× load.
