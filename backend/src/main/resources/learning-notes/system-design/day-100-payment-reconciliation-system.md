# System Design Day 100: A Payment Reconciliation System, like the ones at Stripe, Adyen, Uber, Amazon or any marketplace that takes card payments (every day, prove that **every payment in your own ledger** was **settled by the payment processor** for the **right amount and fee**, and that **every payout reached the bank**; find the few that weren't, report each one **once**, on the **right day**, and **never raise a false alarm** that buries the real ones)

**Goal:**
- Design reconciliation end to end: ingesting the ledger, the PSP's settlement files and the bank statement; **idempotent file ingestion**; matching by **reference** with a **fuzzy fallback** (merchant, amount, date); **timing windows** so late settlement isn't called "missing"; **break** detection (missing, unknown, amount, fee, duplicate, payout short, payout missing); the **three-way match** from ledger to settlement to bank; and the break workflow that people work through.
- Understand why a plain join on the reference is not enough. Settlement arrives one to three days late, ledger writes can lag, some lines have no reference, files get delivered twice, a guessed match can be wrong, and money must be exact to the cent.
- Know the numbers: lines and file sizes a day, the open state a matcher holds, the break load on people, money in flight, what a rounding bug costs, and what a hash join, `BigDecimal` and CSV parsing cost in Java.
- Ready for: "Design a reconciliation system for a payments company", "How do you match transactions without a common id?", "How do you avoid false positives from timing?", "The PSP sent the same file twice; what happens?", "Why not use double for money?", "How do you reconcile payouts with the bank?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real payment system or file was involved:
  - The sizes, rates and fee contract (2.9% + 30 cents, rounded half-up) are my assumptions.
  - The simulation is a seeded model.
  - What I say about named companies is as I know it from their public writing.
- `ReconEstimates` and `ReconSim` print the same output every run: the same md5 on 6 runs (`8b067d33` and `7c203afc`), and the pasted outputs are a 7th run.
- `ReconBench` times the join, the money sums and CSV parsing (best of 5 inside each run). Its numbers are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`ReconSim`), with its checks:** 200 seeded worlds, each with 20 merchants and 30 days of captures (120 to 180 payments a day, 4% of them refunds), reconciled once a day until day 45.
  - **The ledger:** 3% of ledger rows are written 1 or 2 days late (an async pipeline backlog).
  - **The PSP:** each payment shows up in the settlement file 1 (70%), 2 (25%) or 3 (5%) days after capture, with its gross, fee and net. 4% of normal lines carry no reference. Lines are shuffled within each file. 5% of files are delivered a second time the next day. Each file has one payout, the sum of its nets.
  - **The bank:** each payout lands 1 (60%) or 2 days after its file. 10% of deposits carry no payout reference.
  - **Planted breaks (the truth):**
    - Payments lost by the PSP (0.3%), settled for a different amount (0.2%), charged a wrong fee (0.2%), settled twice (0.15%), and settled with no ledger row at all (0.2%, a lost ledger write).
    - Payouts paid short (3% of payouts) and payouts that never arrive (1%).
    - 40% of amounts come from four price points (9.99, 19.99, 49.99, 99.99), so look-alike payments are common.
  - **The checks:** the generator writes down, on its own, each break that must be reported, its type, which money it is (merchant, amount, capture day, or payout id) and the exact day it becomes knowable. The matcher's reports must equal that list exactly: nothing missed, nothing false, nothing on the wrong day.
  - **9 planted bugs** must each fail a check.
- **What I changed after a run:**
  - **A negative payout crashed the run.** On a quiet day a file held more refunds than charges, and my bank formatter printed `-57.-25`, which `Double.parseDouble` rejected. It now prints the sign once. Real payouts do go negative (the PSP debits you).
  - **The correct matcher failed its own check:** 50 false breaks (25 duplicates and 25 missing) in 23 of 200 worlds. When a reference line arrived for a payment that a ref-less line had already been matched to by guess, my first version moved the guess to another look-alike payment. When the look-alike's ledger row wasn't written yet, there was none to move to, so it reported a false duplicate and, days later, a false missing. Now the guess is undone and its line goes back in the queue to be matched again. After that: 0 false.
  - **Two counters were wrong:** the auto-matched count counted a re-done guess twice (894,743 instead of 892,638), and the days-to-match table counted matches, not payments. Both now count each payment once.
  - **The estimates first used the simulation's break rate** (1.04%, which I plant on purpose to exercise the checks) as the production rate, which gave 1,296 analysts. They now assume 0.1%.
  - All of these changes came before the md5 runs.
- **What the runs showed:**
  - **Sizing:** 40 million payments a day give 41.6 million settlement lines (10.4 GB of files). The open state is about 54 million unmatched payments (6.5 GB, so 405 MB on each of 16 shards). At a 0.1% break rate that is 40,000 breaks a day, 125 analysts before automation.
  - **Correctness:** 9,330 planted breaks across 200 worlds, all reported exactly once on the right day, with 0 false ones. 99.28% of lines matched with no break.
  - **Planted bugs:** all 9 were caught.
  - **Timed:**
    - Joining 2 million ledger references to 2 million shuffled settlement references took 338.4–422.6 ms with a `HashMap<String, Integer>` and 146.3–156.1 ms by sorting two `long[]` and merging.
    - Summing 10 million amounts took 3.2–5.9 ms in `long` cents, 66.8–68.6 ms in `BigDecimal` and 5.4–6.0 ms in `double`, and the `double` sum was off by a fraction of a cent.
    - Parsing 1 million settlement CSV lines took 118.2–127.3 ms with `String.split` and 58.9–70.4 ms with `indexOf` and `Long.parseLong(CharSequence, from, to, radix)` (524–626 MB/s).
- It builds on Day 17 (payment system: where the ledger comes from), Day 88 (digital wallet: double-entry ledgers), Day 80 (usage metering and billing), Day 59 (change data capture), Day 53 (workflow orchestration), Day 6 (message queues: at-least-once delivery) and Day 69 (batch processing).

---

## 1. The problem
> **In one line:** every day, check that the money your own books say you took matches what the processor says it settled and what the bank says it paid, and list each difference exactly once, at the right time.
>
> **Picture:** checking your card statement against your receipts at the end of the month. Most lines tick off by eye. A few receipts have no line yet because the shop is slow to post. One line has no receipt. One coffee was charged twice. Now do that for 40 million receipts a day, with three statements that arrive on different days.

- **Who:** finance and accounting (they close the books daily and monthly and must explain every cent); payments operations (they chase the PSP about lost or wrong settlements); merchants (on a marketplace they are paid out from what settles); auditors and regulators (they want proof that the books match the bank).
- **Three views of the same money:**
  - **The ledger:** what we think happened (payments captured, refunds issued), written by our payment service.
  - **The PSP's settlement report:** what the processor says it settled, line by line, with its fees, one file a day per account and currency.
  - **The bank statement:** what actually arrived, usually one deposit per settlement file (a payout).
- **Why this is a system and not a SQL join:**
  - The three views arrive on different days, so "not there yet" and "never coming" look the same for a while.
  - The keys don't always line up (some lines have no reference; the bank deposit names a payout, not payments).
  - Files are redelivered, corrected and late.
  - Amounts must agree to the cent after fees, currency conversion and rounding.
  - The output is work for people: every false alarm costs an analyst's time and hides the real ones.
- **The core tensions:**
  - Reporting fast against reporting right: report a missing payment too early and most of them turn up tomorrow.
  - Matching more (fuzzy rules) against matching wrongly (a wrong guess hides a real break).
  - Exactness (every cent) against volume (tens of millions of lines a day).

## 2. Key definitions
| Term | Meaning |
|---|---|
| **Ledger** | Our own record of money movements: each payment and refund with its reference, merchant, amount, currency and capture time. Double-entry in a real system (Day 88). |
| **PSP** | Payment service provider (Stripe, Adyen, Worldpay, a bank acquirer): the company that moves card money and charges a fee. |
| **Capture** | The moment a payment is confirmed for collection. Settlement follows later. |
| **Settlement report / file** | The PSP's daily list of settled lines: reference, merchant, transaction date, gross, fee, net. Delivered by SFTP or API, as CSV or a bank format. |
| **Gross, fee, net** | What the customer paid, what the PSP keeps, and what we get: `net = gross − fee`. |
| **Payout** | The PSP's transfer of a file's total net to our bank account. One deposit per file here. |
| **Reconciliation** | Matching records across these sources and explaining every difference. |
| **Two-way / three-way match** | Ledger ↔ settlement is two-way. Adding settlement payout ↔ bank deposit makes it three-way. |
| **Match key** | What ties two records together. The best is a shared **reference** (the PSP's charge id stored in our ledger). The fallback is a **fuzzy key**: merchant + amount + date. |
| **Break** | A difference that needs a person or a rule to explain it: missing, unknown, amount mismatch, fee mismatch, duplicate, payout short, payout missing. |
| **Timing difference** | A record that is on one side but not yet the other only because of lag. Not a break, until a window passes. |
| **Window / cutoff** | How long to wait before calling a one-sided record a break (4 days for a missing payment here, 3 for an unknown line, 4 for a payout). |
| **Auto-match rate** | The share of lines matched with no break. 99.28% in the sim; production systems aim for 99%+ so people only see the rest. |
| **Idempotent ingestion** | Loading the same file twice has the same effect as loading it once (dedupe by file id and content hash). |

## 3. Step 1: requirements
**Functional:**
- Ingest the ledger (streamed or as a daily extract), the PSP settlement files and the bank statements, each exactly once, even when a file is delivered again.
- Match ledger payments to settlement lines by reference, and by a fuzzy key when the line has no reference. Check gross and fee against the contract.
- Match payouts to bank deposits by payout reference, or by exact amount within the expected days when there's no reference.
- Report each break once, with a type, the money involved and the day it became knowable. Don't report timing differences.
- Give finance a daily close: what matched, what is waiting (with age), what broke. Let analysts work breaks (assign, comment, resolve with a reason, write off) with an audit trail.
- Re-run any day from the raw files and get the same answer.

**Non-functional:**
- **Exact money:** integer minor units (cents), never floating point. Every sum balances to the cent.
- **Correctness over speed:** no false breaks from timing, duplicates or rounding; no hidden breaks from wrong guesses.
- **Scale:** about 41.6 million lines a day here, with month-end and holiday spikes. The daily close done by 06:00.
- **Auditability:** raw files kept unchanged for years; every match and break explainable from them.
- **Reliability:** late, partial, corrected and duplicate files are normal, not incidents.

**Out of scope:** the payment flow itself (Day 17), chargeback disputes (a separate workflow fed by breaks), currency conversion rules (assume one currency per file), and general-ledger accounting entries.

## 4. Step 2: estimates
> **In one line:** the volume is large but easy for computers; what decides the design is the open state across days, exact money, and how many breaks people must look at.
>
> **Picture:** sorting a mountain of receipts is fast with a machine. The real cost is the pile on the desk of things that don't match.

```java
// Back-of-envelope sizing for daily payment reconciliation at a large marketplace. All inputs are my assumptions.
public class ReconEstimates {
    static String f(double x) { return String.format("%,.0f", x); }
    public static void main(String[] args) {
        long pay = 40_000_000L; double refundShare = 0.04; int psps = 3, currencies = 20;
        double lines = pay * (1 + refundShare);
        int lineBytes = 250;
        System.out.println("1. Volume: " + f(pay) + " payments/day + " + (int) (refundShare * 100) + "% refunds = " + f(lines) + " settlement lines/day = " + f(lines / 86400) + " lines/s on average");
        double gb = lines * lineBytes / 1e9;
        System.out.printf("2. Files: %d bytes per CSV line -> %.1f GB/day of settlement files; kept 7 years for audit at 5x compression = %.1f TB%n", lineBytes, gb, gb * 365 * 7 / 5 / 1000);
        // lag: 70% settle next day, 25% after 2 days, 5% after 3; refs open from capture until matched
        double open = 1 + 0.30 + 0.05;
        int bytesPerEntry = 120;
        System.out.printf("3. Open state at end of day: unmatched payments = %.2f days of captures = %s entries x %d bytes = %.1f GB; over 16 shards %s MB each%n",
                open, f(open * pay), bytesPerEntry, open * pay * bytesPerEntry / 1e9, f(open * pay * bytesPerEntry / 1e6 / 16));
        double mbps = 200;
        System.out.printf("4. Daily close: parsing %.1f GB at %.0f MB/s per worker takes %.0f s; one hash lookup per line at ~10 M/s takes %.1f s; the deadline (06:00) is about I/O and late files, not CPU%n",
                gb, mbps, gb * 1000 / mbps, lines / 10e6);
        double breakRate = 0.001;   // assumed for production; the simulation plants ten times more on purpose
        double breaks = pay * breakRate;
        int perHour = 40, hours = 8;
        System.out.printf("5. Breaks: at a %.1f%% break rate, %s breaks/day; at %d per analyst-hour that is %s analyst-hours = %s analysts; auto-resolving 70%% leaves %s analysts%n",
                breakRate * 100, f(breaks), perHour, f(breaks / perHour), f(Math.ceil(breaks / perHour / hours)), f(Math.ceil(breaks * 0.3 / perHour / hours)));
        System.out.printf("6. A rounding bug that flags half the lines: %s false breaks/day = %s analysts. False breaks are what kill a reconciliation team%n",
                f(lines / 2), f(Math.ceil(lines / 2 / perHour / hours)));
        double avgTicket = 40.0;
        System.out.printf("7. Money in flight: $%.0f average ticket -> $%s captured/day; %.2f days unmatched on average -> $%s waiting for settlement; breaks hold $%s/day%n",
                avgTicket, f(pay * avgTicket), open, f(pay * avgTicket * open), f(breaks * avgTicket));
        System.out.printf("8. Fee rounding: truncating 2.9%% instead of rounding half-up loses about half a cent on an average line: %s lines x $0.005 = $%s/day, $%s/year%n",
                f(pay), f(pay * 0.005), f(pay * 0.005 * 365));
        double sum = 0; long cents = 0;
        for (int i = 0; i < 10_000_000; i++) { sum += 0.10; cents += 10; }
        System.out.println("9. Doubles: adding 0.10 ten million times gives " + sum + " as a double, " + cents / 100 + "." + String.format("%02d", cents % 100) + " in long cents");
        System.out.printf("   0.1 + 0.2 == 0.3 is %b; long cents are exact up to $%s; Math.multiplyExact catches overflow%n", 0.1 + 0.2 == 0.3, String.format("%,d", Long.MAX_VALUE / 100));
        System.out.println("10. Bank side: " + psps + " PSPs x " + currencies + " currencies = " + psps * currencies + " deposits/day: few lines, each worth millions, matched to one payout file each");
    }
}
```

Real output (JDK 21):

```text
1. Volume: 40,000,000 payments/day + 4% refunds = 41,600,000 settlement lines/day = 481 lines/s on average
2. Files: 250 bytes per CSV line -> 10.4 GB/day of settlement files; kept 7 years for audit at 5x compression = 5.3 TB
3. Open state at end of day: unmatched payments = 1.35 days of captures = 54,000,000 entries x 120 bytes = 6.5 GB; over 16 shards 405 MB each
4. Daily close: parsing 10.4 GB at 200 MB/s per worker takes 52 s; one hash lookup per line at ~10 M/s takes 4.2 s; the deadline (06:00) is about I/O and late files, not CPU
5. Breaks: at a 0.1% break rate, 40,000 breaks/day; at 40 per analyst-hour that is 1,000 analyst-hours = 125 analysts; auto-resolving 70% leaves 38 analysts
6. A rounding bug that flags half the lines: 20,800,000 false breaks/day = 65,000 analysts. False breaks are what kill a reconciliation team
7. Money in flight: $40 average ticket -> $1,600,000,000 captured/day; 1.35 days unmatched on average -> $2,160,000,000 waiting for settlement; breaks hold $1,600,000/day
8. Fee rounding: truncating 2.9% instead of rounding half-up loses about half a cent on an average line: 40,000,000 lines x $0.005 = $200,000/day, $73,000,000/year
9. Doubles: adding 0.10 ten million times gives 999999.9998389754 as a double, 1000000.00 in long cents
   0.1 + 0.2 == 0.3 is false; long cents are exact up to $92,233,720,368,547,758; Math.multiplyExact catches overflow
10. Bank side: 3 PSPs x 20 currencies = 60 deposits/day: few lines, each worth millions, matched to one payout file each
```

- **CPU is not the problem.** 41.6 million lines is 481 a second on average. Parsing 10.4 GB at 200 MB/s takes under a minute, and one hash lookup per line takes seconds. The daily deadline is set by when the last file arrives.
- **The open state is the memory problem.** Payments wait 1 to 3 days for their settlement, so a matcher holds about 1.35 days of captures, 54 million entries, about 6.5 GB. Shard it, and shard so that a line and its payment land on the same shard: **by merchant**, because both the reference and the fuzzy key include the merchant.
- **People are the expensive part.** At 0.1%, 40,000 breaks a day need 125 analysts at 40 an hour. Auto-resolution rules (known fee adjustments, small write-offs, timing) bring that down. A bug that flags half the lines (line 6) needs 65,000. That is why false breaks get as much attention as missed ones.
- **Money in flight:** $1.6 billion captured a day and $2.16 billion waiting for settlement at any time. Reconciliation is how finance knows that money is really coming.
- **Exact money:** truncating the fee instead of rounding half-up is half a cent a line, $200,000 a day here. Adding 0.10 ten million times in `double` gives 999999.9998389754. Use `long` cents.

## 5. Step 3: the API
```http
# ingestion (internal)
POST /v1/sources/{psp}/files   (SFTP poller or webhook)  { "fileId": "ADY-2026-12-07-EUR-01", "sha256": "9f2c...", "uri": "s3://raw/..." }
  -> 201 { "status": "INGESTED", "lines": 1300421 }
  -> 200 { "status": "DUPLICATE", "firstSeen": "2026-12-07T04:10Z" }      (same id or same hash: nothing loaded again)
POST /v1/sources/bank/statements { "account": "...", "date": "2026-12-08", "uri": "s3://raw/camt053/..." }

# the daily close
POST /v1/recon/runs  { "date": "2026-12-08" }      -> 202 { "runId": "rr_8812" }   (re-runnable: same inputs, same output)
GET  /v1/recon/runs/rr_8812 -> { "matched": 41548211, "waiting": { "1d": 12400000, "2d": 2080000, "3d": 210000 }, "breaks": { "MISSING": 1203, "FEE_MISMATCH": 811, ... } }

# break workflow (analysts)
GET  /v1/breaks?type=MISSING&status=OPEN&merchant=m_77&olderThan=2d
POST /v1/breaks/br_551/assign   { "to": "analyst_12" }
POST /v1/breaks/br_551/resolve  { "reason": "PSP_RESETTLED", "evidence": "line ADY-...#88121", "writeOffCents": 0 }
```
- **The file id plus a content hash** makes ingestion idempotent. A PSP that re-sends yesterday's file under a new name is caught by the hash. A corrected file (different hash, same business day) is ingested as a **new version** with an explicit supersede rule, never silently merged.
- **Runs are pure functions of their inputs.** That makes "re-run Tuesday after the corrected file came" safe and explainable.
- **Breaks have a lifecycle** (open, assigned, resolved with a reason, written off), because the output is a work queue, not a report.

## 6. Step 4: the data model
```text
raw_file(file_id PK, source, sha256 UNIQUE, business_date, received_at, version, supersedes)   -- the file itself in object storage, immutable
ledger_txn(ref PK, merchant_id, gross_cents, currency, captured_on, booked_at, kind {CHARGE, REFUND})
settle_line(file_id, line_no, ref NULL, merchant_id, txn_date, gross_cents, fee_cents, net_cents, PRIMARY KEY (file_id, line_no))
match(ref PK, file_id, line_no, how {REF, FUZZY}, matched_on)        -- one row per matched payment
payout(payout_id PK, file_id UNIQUE, amount_cents, file_date, bank_line NULL, matched_on)
bank_line(statement_id, line_no, payout_ref NULL, amount_cents, value_date)
break(id PK, type, money_key, first_seen_on, status, assignee, resolution, write_off_cents, audit_trail)
fee_contract(merchant_id, from_date, pct_bp, fixed_cents, rounding {HALF_UP})
```
- **The ledger's `ref` is the PSP's charge id**, stored when the payment is created. That one design decision makes 96% of matching a hash lookup.
- **`settle_line.ref` is nullable,** because some sources and file formats don't carry it.
- **`break.money_key`** names the money (merchant, amount, date, or payout id), not a guessed line, so a break means the same thing after a re-run, even if look-alike payments were paired differently.
- **Fees come from `fee_contract`,** with the rounding rule written down. "2.9% + 30" isn't a contract until it says how to round.

## 7. Step 5: the high-level design
```text
   payment service --CDC/stream--> [Ledger extract] ----------------------------+
                                                                                 v
   PSP SFTP / API --> [File intake] --(id + sha256 dedupe)--> raw store --> [Parser] --> settle_line ---> [Matcher, sharded by merchant]
   bank (camt.053 / MT940) --> [Statement intake] ----------> raw store --> [Parser] --> bank_line           |  1. by reference
                                                                                                           |  2. fuzzy: merchant + gross + date
                                                                                                           |  3. check gross and fee (contract)
                                                                                                           |  4. timing windows -> breaks
                                                                                                           v
                                                                         [Payout matcher] <-- payouts (sum of nets per file)
                                                                                 |
                                                     breaks --> [Break queue + rules engine] --> analysts, auto-resolve, write-offs
                                                                                 |
                                                     [Daily close report] --> finance / general ledger
```
- **Everything flows from immutable raw inputs.** Parsed tables can always be rebuilt, and every run can be repeated.
- **The matcher keeps state across days:** unmatched payments, waiting lines and open payouts. Each daily run adds new inputs, matches what it can and reports what has waited past its window.
- **Shard by merchant.** A reference lookup and a fuzzy lookup for the same line must land on the same shard. Hot merchants get split further by date.

## 8. Deep dive: matching
- **First by reference.** Store the PSP's id in the ledger when the payment is made, and most lines match with one hash lookup. In the sim, 96% of lines had a reference.
- **Then a fuzzy key for the rest:** merchant + gross + transaction date. That isn't unique: 40% of amounts in the sim are one of four prices, so two 19.99 payments at the same merchant on the same day are common. Any of them is an equally good match for a ref-less 19.99 line, because the money is the same. That is why a break names the money, not the line.
- **A guess can be wrong, and a later reference must win.** A ref-less line on day 1 is matched by guess to payment A. On day 2 A's own line arrives with its reference. Now:
  - **Wrong:** report A's line as a duplicate. `REF_LOSES_TO_FUZZY` did that: 2,010 false duplicates plus 2,010 false missing (the look-alike B the guess should have taken), and it even hid 7 real amount and fee breaks.
  - **Also wrong (my first fix):** move the guess to another look-alike right away. When that look-alike's ledger row isn't written yet, there is nothing to move to. That produced 50 false breaks in the correct run.
  - **Right:** undo the guess and put its line back in the queue. It is retried every day until its window runs out. That happened 2,105 times in the sim with no false break.
- **Never reuse a match.** `FUZZY_REUSE` let a fuzzy line take a payment that was already matched. Two lines then sat on one payment, and the other look-alike was reported missing: 4,010 false breaks.
- **Don't drop the fuzzy step.** `REF_ONLY` turned every ref-less line into an "unknown" and its payment into a "missing": 71,460 false breaks, two for each of the 35,730 ref-less lines.
- **Check the amounts after matching:**
  - The gross must equal the ledger's (`AMOUNT_MISMATCH` otherwise: partial capture, a currency error, a PSP bug).
  - The fee must equal the contract's, computed with the contract's rounding (`FEE_MISMATCH` otherwise). `FEE_TRUNC` computed the fee by truncation and flagged 601,854 lines, about two-thirds of all lines, as overcharged, burying the 1,687 real fee errors.

## 9. The simulation: correctness under lag, look-alikes and redelivered files
> **In one line:** the correct matcher reported each of 9,330 planted breaks once, on the right day, with no false ones, across late files, late ledger rows, ref-less lines, look-alike amounts, redelivered files and ref-less deposits; each planted bug broke that.
>
> **Picture:** an auditor who planted the mistakes themselves, with a sealed list of which ones should be found and on which day.

```java
import java.util.*;

// Seeded model of daily payment reconciliation: internal ledger vs PSP settlement files vs bank deposits.
// The generator plants real breaks and writes down, on its own, which break must be reported on which day.
public class ReconSim {
    static final int WORLDS = 200, CAPT = 30, END = 45, M = 20;
    static final long[] PRICES = {999, 1999, 4999, 9999};
    static final String[] BUGS = {"NONE", "NO_TIMING_WINDOW", "FEE_TRUNC", "DUP_COLLAPSE", "FUZZY_REUSE", "REF_ONLY",
            "REF_LOSES_TO_FUZZY", "NO_FILE_DEDUP", "PAYOUT_SAME_DAY", "FLOAT_MONEY"};
    static final int LOST = 1, AMOUNT = 2, FEE = 3, DUP = 4, UNKNOWN = 5;

    static long fee(long g) { return g <= 0 ? 0 : (g * 290 + 5000) / 10000 + 30; }      // 2.9% + 30, half-up
    static long feeTrunc(long g) { return g <= 0 ? 0 : g * 290 / 10000 + 30; }

    record Txn(String ref, int m, long gross, int cap, int book, int anomaly) {}
    record Line(String ref, int m, int cap, long gross, long fee, long net) {}
    record PFile(int id, int day, List<Line> lines, long payout) {}
    record Bank(int day, String ref, long amount) {}

    static String key(int m, long g, int cap) { return m + "|" + g + "|" + cap; }

    static class World {
        List<List<Txn>> byBook = new ArrayList<>();
        List<List<PFile>> deliveries = new ArrayList<>();
        List<List<Bank>> bank = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        int txns, lines, refless, redeliveries, files, refunds, bankRefless;
        int[] anomalies = new int[6];
        int payoutShort, payoutLost;
        World() { for (int d = 0; d <= END + 5; d++) { byBook.add(new ArrayList<>()); deliveries.add(new ArrayList<>()); bank.add(new ArrayList<>()); } }
    }

    static World gen(long seed) {
        Random r = new Random(seed);
        World w = new World();
        List<List<Line>> fileLines = new ArrayList<>();
        for (int d = 0; d <= END; d++) fileLines.add(new ArrayList<>());
        int seq = 0;
        for (int day = 0; day < CAPT; day++) {
            int n = 120 + r.nextInt(61);
            for (int i = 0; i < n; i++) {
                int m = r.nextInt(M);
                boolean refund = r.nextInt(100) < 4;
                long gross = refund ? -(100 + r.nextInt(20000)) : (r.nextInt(100) < 40 ? PRICES[r.nextInt(4)] : 100 + r.nextInt(200000));
                int book = day + (r.nextInt(100) < 3 ? 1 + r.nextInt(2) : 0);
                int p = r.nextInt(100), lag = p < 70 ? 1 : p < 95 ? 2 : 3;
                int a = 0;
                if (!refund) { int q = r.nextInt(10000); a = q < 30 ? LOST : q < 50 ? AMOUNT : q < 70 ? FEE : q < 85 ? DUP : q < 105 ? UNKNOWN : 0; }
                boolean noRef = a == 0 && r.nextInt(100) < 4;
                String ref = "ch_" + (++seq);
                Txn t = new Txn(ref, m, gross, day, book, a);
                w.txns++; if (refund) w.refunds++; w.anomalies[a]++;
                if (a != UNKNOWN) w.byBook.get(book).add(t);
                int fd = day + lag;
                long pg = gross;
                if (a == AMOUNT) pg = gross - (1 + r.nextInt((int) Math.min(500, gross - 1)));
                long pf = fee(pg);
                if (a == FEE) pf += 1 + r.nextInt(50);
                Line l = new Line(noRef ? null : ref, m, day, pg, pf, pg - pf);
                if (noRef) w.refless++;
                String k = key(m, gross, day);
                switch (a) {
                    case LOST -> w.expected.add("MISSING|" + k + "|" + (day + 4));
                    case AMOUNT -> w.expected.add("AMOUNT_MISMATCH|" + k + "|" + Math.max(fd, book));
                    case FEE -> w.expected.add("FEE_MISMATCH|" + k + "|" + Math.max(fd, book));
                    case DUP -> w.expected.add("DUPLICATE|" + k + "|" + Math.max(fd, book));
                    case UNKNOWN -> w.expected.add("UNKNOWN|" + key(m, pg, day) + "|" + (fd + 3));
                    default -> {}
                }
                if (a != LOST) { fileLines.get(fd).add(l); w.lines++; }
                if (a == DUP) { fileLines.get(fd).add(l); w.lines++; }
            }
        }
        for (int fd = 1; fd <= CAPT + 2; fd++) {
            List<Line> ls = fileLines.get(fd);
            Collections.shuffle(ls, r);
            long payout = 0; for (Line l : ls) payout += l.net();
            PFile f = new PFile(fd, fd, List.copyOf(ls), payout);
            w.files++;
            w.deliveries.get(fd).add(f);
            if (r.nextInt(100) < 5) { w.deliveries.get(fd + 1).add(f); w.redeliveries++; }
            int p = r.nextInt(100);
            if (p < 1) { w.payoutLost++; w.expected.add("PAYOUT_MISSING|PO" + fd + "|" + (fd + 4)); continue; }
            int bd = fd + (r.nextInt(100) < 60 ? 1 : 2);
            long amt = payout;
            boolean shortPay = r.nextInt(100) < 3;
            if (shortPay) { amt -= 1 + r.nextInt(10000); w.payoutShort++; w.expected.add("PAYOUT_MISMATCH|PO" + fd + "|" + bd); }
            String ref = shortPay || r.nextInt(100) >= 10 ? "PO" + fd : null;
            if (ref == null) w.bankRefless++;
            w.bank.get(bd).add(new Bank(bd, ref, amt));
        }
        return w;
    }

    static class IT { Txn t; int matched; boolean reported; int matchDay = -1; PL fuzzyLine; IT(Txn t) { this.t = t; } }  // matched: 0 no, 1 by ref, 2 fuzzy
    record PL(Line l, int fileDay) {}
    static class OP { int id, day; long amount; double famount; boolean done; }

    static class Stats { long fuzzy, repoints, dedupSkipped, autoMatched, linesSeen, maxPending, bankFuzzy; List<Integer> lag = new ArrayList<>(); }

    static List<String> reconcile(World w, String bug, Stats st) {
        boolean noTiming = bug.equals("NO_TIMING_WINDOW");
        int missingWait = noTiming ? 1 : 4, unknownWait = noTiming ? 0 : 3, payoutWait = bug.equals("PAYOUT_SAME_DAY") ? 1 : 4;
        Map<String, IT> byRef = new HashMap<>();
        Map<String, List<IT>> byKey = new HashMap<>();
        List<IT> open = new ArrayList<>(), all = new ArrayList<>();
        List<PL> pending = new ArrayList<>();
        Set<Integer> seenFiles = new HashSet<>();
        List<OP> payouts = new ArrayList<>();
        List<String> out = new ArrayList<>();
        for (int d = 0; d <= END; d++) {
            for (Txn t : w.byBook.get(d)) {
                IT it = new IT(t); all.add(it); byRef.put(t.ref(), it); byKey.computeIfAbsent(key(t.m(), t.gross(), t.cap()), k -> new ArrayList<>()).add(it); open.add(it);
            }
            for (PFile f : w.deliveries.get(d)) {
                if (!bug.equals("NO_FILE_DEDUP") && !seenFiles.add(f.id())) { st.dedupSkipped++; continue; }
                List<Line> ls = f.lines();
                if (bug.equals("DUP_COLLAPSE")) {
                    LinkedHashMap<String, Line> u = new LinkedHashMap<>(); List<Line> nr = new ArrayList<>();
                    for (Line l : ls) if (l.ref() == null) nr.add(l); else u.put(l.ref(), l);
                    ls = new ArrayList<>(u.values()); ls.addAll(nr);
                }
                for (Line l : ls) pending.add(new PL(l, f.day()));
                st.linesSeen += ls.size();
                OP op = new OP(); op.id = f.id(); op.day = f.day(); op.amount = f.payout();
                for (Line l : f.lines()) op.famount += l.net() / 100.0;
                payouts.add(op);
            }
            st.maxPending = Math.max(st.maxPending, pending.size());
            List<PL> keep = new ArrayList<>();
            for (int pi = 0; pi < pending.size(); pi++) {       // the list can grow while we walk it (re-queued guesses)
                PL pl = pending.get(pi);
                Line l = pl.l();
                IT it = null; int how = 0;
                if (l.ref() != null) {
                    it = byRef.get(l.ref());
                    if (it != null) {
                        if (it.matched == 2 && !bug.equals("REF_LOSES_TO_FUZZY")) {   // a reference beats a guess: undo the guess and re-queue its line
                            pending.add(it.fuzzyLine); it.matched = 0; it.fuzzyLine = null; st.repoints++; st.autoMatched--;
                        }
                        if (it.matched != 0) { out.add("DUPLICATE|" + key(it.t.m(), it.t.gross(), it.t.cap()) + "|" + d); continue; }
                        how = 1;
                    }
                } else if (!bug.equals("REF_ONLY")) {
                    List<IT> cs = byKey.get(key(l.m(), l.gross(), l.cap()));
                    if (cs != null) for (IT c : cs) if (bug.equals("FUZZY_REUSE") || c.matched == 0) { it = c; break; }
                    if (it != null) { how = 2; st.fuzzy++; if (it.matched != 0) { st.autoMatched++; continue; } }
                }
                if (it == null) {
                    if (d - pl.fileDay() >= unknownWait) out.add("UNKNOWN|" + key(l.m(), l.gross(), l.cap()) + "|" + d); else keep.add(pl);
                    continue;
                }
                it.matched = how; it.matchDay = d; if (how == 2) it.fuzzyLine = pl;
                long expFee = bug.equals("FEE_TRUNC") ? feeTrunc(l.gross()) : fee(l.gross());
                String k = key(it.t.m(), it.t.gross(), it.t.cap());
                if (l.gross() != it.t.gross()) out.add("AMOUNT_MISMATCH|" + k + "|" + d);
                else if (l.fee() != expFee) out.add("FEE_MISMATCH|" + k + "|" + d);
                else st.autoMatched++;
            }
            pending = keep;
            List<IT> stillOpen = new ArrayList<>();
            for (IT it : open) {
                if (it.matched != 0 || it.reported) continue;
                if (d - it.t.cap() >= missingWait) { it.reported = true; out.add("MISSING|" + key(it.t.m(), it.t.gross(), it.t.cap()) + "|" + d); }
                else stillOpen.add(it);
            }
            open = stillOpen;
            boolean flt = bug.equals("FLOAT_MONEY");
            for (Bank b : w.bank.get(d)) {
                double bd = Double.parseDouble(money(b.amount()));
                OP op = null;
                if (b.ref() != null) { int id = Integer.parseInt(b.ref().substring(2)); for (OP o : payouts) if (!o.done && o.id == id) { op = o; break; } }
                else { for (OP o : payouts) if (!o.done && o.day >= d - 2 && o.day <= d - 1 && (flt ? o.famount == bd : o.amount == b.amount())) { op = o; st.bankFuzzy++; break; } }
                if (op == null) { out.add("UNKNOWN_DEPOSIT|" + (b.ref() == null ? "?" : b.ref()) + "|" + d); continue; }
                op.done = true;
                if (flt ? op.famount != bd : op.amount != b.amount()) out.add("PAYOUT_MISMATCH|PO" + op.id + "|" + d);
            }
            for (OP o : payouts) if (!o.done && d - o.day >= payoutWait) { o.done = true; out.add("PAYOUT_MISSING|PO" + o.id + "|" + d); }
        }
        for (IT it : all) if (it.matched != 0) st.lag.add(it.matchDay - it.t.cap());
        return out;
    }

    // returns {missed, false, wrongDay}; false-by-type goes into ft
    static int[] compare(List<String> exp, List<String> got, Map<String, Integer> ft, Map<String, Integer> mt) {
        Map<String, Integer> e = new HashMap<>(), g = new HashMap<>();
        for (String s : exp) e.merge(s, 1, Integer::sum);
        for (String s : got) g.merge(s, 1, Integer::sum);
        Map<String, Integer> e2 = new HashMap<>(), g2 = new HashMap<>();
        for (var x : e.entrySet()) { int c = x.getValue() - g.getOrDefault(x.getKey(), 0); if (c > 0) e2.merge(x.getKey().substring(0, x.getKey().lastIndexOf('|')), c, Integer::sum); }
        for (var x : g.entrySet()) { int c = x.getValue() - e.getOrDefault(x.getKey(), 0); if (c > 0) g2.merge(x.getKey().substring(0, x.getKey().lastIndexOf('|')), c, Integer::sum); }
        int missed = 0, fals = 0, wrong = 0;
        Set<String> ks = new TreeSet<>(e2.keySet()); ks.addAll(g2.keySet());
        for (String k : ks) {
            int a = e2.getOrDefault(k, 0), b = g2.getOrDefault(k, 0), both = Math.min(a, b);
            wrong += both; missed += a - both; fals += b - both;
            String type = k.substring(0, k.indexOf('|'));
            if (b - both > 0) ft.merge(type, b - both, Integer::sum);
            if (a - both > 0) mt.merge(type, a - both, Integer::sum);
            if (both > 0) ft.merge(type + " wrong day", both, Integer::sum);
        }
        return new int[]{missed, fals, wrong};
    }

    static String money(long c) { long a = Math.abs(c); return (c < 0 ? "-" : "") + a / 100 + "." + String.format("%02d", a % 100); }   // the bank prints "-57.25"

    static String f(long x) { return String.format("%,d", x); }

    public static void main(String[] args) {
        World[] ws = new World[WORLDS];
        for (int i = 0; i < WORLDS; i++) ws[i] = gen(10_000 + i);
        long tx = 0, ln = 0, rl = 0, rd = 0, fl = 0, rf = 0, ps = 0, pl = 0, br = 0; long[] an = new long[6];
        Map<String, Integer> expByType = new TreeMap<>();
        for (World w : ws) {
            tx += w.txns; ln += w.lines; rl += w.refless; rd += w.redeliveries; fl += w.files; rf += w.refunds; ps += w.payoutShort; pl += w.payoutLost; br += w.bankRefless;
            for (int a = 0; a < 6; a++) an[a] += w.anomalies[a];
            for (String s : w.expected) expByType.merge(s.substring(0, s.indexOf('|')), 1, Integer::sum);
        }
        System.out.println("worlds " + WORLDS + ": " + M + " merchants, " + CAPT + " days of captures, reconciled daily until day " + END);
        System.out.println("transactions " + f(tx) + " (refunds " + f(rf) + "); settlement lines " + f(ln) + ", of which " + f(rl) + " carry no reference");
        System.out.println("settlement files " + f(fl) + ", re-delivered " + f(rd) + "; bank deposits without a reference " + f(br));
        System.out.println("planted: lost " + an[LOST] + ", amount " + an[AMOUNT] + ", fee " + an[FEE] + ", duplicate " + an[DUP] + ", unknown " + an[UNKNOWN] + ", payout short " + ps + ", payout lost " + pl);
        System.out.println("breaks the truth expects " + expByType + " = " + f(expByType.values().stream().mapToInt(x -> x).sum()));
        int caught = 0;
        for (String bug : BUGS) {
            Stats st = new Stats(); int failing = 0; long missed = 0, fals = 0, wrong = 0, reported = 0;
            Map<String, Integer> ft = new TreeMap<>(), mt = new TreeMap<>();
            for (World w : ws) {
                List<String> got = reconcile(w, bug, st); reported += got.size();
                int[] c = compare(w.expected, got, ft, mt);
                missed += c[0]; fals += c[1]; wrong += c[2];
                if (c[0] + c[1] + c[2] > 0) failing++;
            }
            if (bug.equals("NONE")) {
                Collections.sort(st.lag);
                int[] hist = new int[5]; for (int x : st.lag) hist[Math.min(x, 4)]++;
                System.out.println("correct: breaks reported " + f(reported) + "; missed " + missed + ", false " + fals + ", wrong day " + wrong + "; failing worlds " + failing + " of " + WORLDS);
                System.out.printf("correct: lines auto-matched with no break %s of %s (%.3f%%); fuzzy matches %s, guesses undone by a later reference %s; re-delivered files skipped %s; bank deposits matched by amount %s%n",
                        f(st.autoMatched), f(st.linesSeen), 100.0 * st.autoMatched / st.linesSeen, f(st.fuzzy), f(st.repoints), f(st.dedupSkipped), f(st.bankFuzzy));
                System.out.println("correct: days from capture to final match " + Arrays.toString(hist) + " for 0/1/2/3/4+ days; most lines waiting at once " + st.maxPending);
            } else {
                boolean bad = failing > 0; if (bad) caught++;
                System.out.println(bug + " failing worlds " + failing + "; missed " + f(missed) + " " + mt + ", false " + f(fals) + " " + ft);
            }
        }
        System.out.println(caught + "/" + (BUGS.length - 1) + " planted bugs caught");
    }
}
```

Real output (JDK 21):

```text
worlds 200: 20 merchants, 30 days of captures, reconciled daily until day 45
transactions 900,430 (refunds 36,037); settlement lines 899,133, of which 35,730 carry no reference
settlement files 6,400, re-delivered 311; bank deposits without a reference 643
planted: lost 2570, amount 1752, fee 1687, duplicate 1273, unknown 1783, payout short 199, payout lost 66
breaks the truth expects {AMOUNT_MISMATCH=1752, DUPLICATE=1273, FEE_MISMATCH=1687, MISSING=2570, PAYOUT_MISMATCH=199, PAYOUT_MISSING=66, UNKNOWN=1783} = 9,330
correct: breaks reported 9,330; missed 0, false 0, wrong day 0; failing worlds 0 of 200
correct: lines auto-matched with no break 892,638 of 899,133 (99.278%); fuzzy matches 37,835, guesses undone by a later reference 2,105; re-delivered files skipped 311; bank deposits matched by amount 643
correct: days from capture to final match [0, 615945, 234907, 45225, 0] for 0/1/2/3/4+ days; most lines waiting at once 200
NO_TIMING_WINDOW failing worlds 200; missed 61 {AMOUNT_MISMATCH=19, DUPLICATE=22, FEE_MISMATCH=20}, false 285,400 {MISSING=275899, MISSING wrong day=2570, UNKNOWN=9501, UNKNOWN wrong day=1783}
FEE_TRUNC failing worlds 200; missed 0 {}, false 601,854 {FEE_MISMATCH=601854}
DUP_COLLAPSE failing worlds 200; missed 1,273 {DUPLICATE=1273}, false 0 {}
FUZZY_REUSE failing worlds 200; missed 0 {}, false 4,010 {MISSING=4010}
REF_ONLY failing worlds 200; missed 0 {}, false 71,460 {MISSING=35730, UNKNOWN=35730}
REF_LOSES_TO_FUZZY failing worlds 200; missed 7 {AMOUNT_MISMATCH=4, FEE_MISMATCH=3}, false 4,020 {DUPLICATE=2010, MISSING=2010}
NO_FILE_DEDUP failing worlds 163; missed 2 {MISSING=2}, false 43,771 {DUPLICATE=41696, PAYOUT_MISSING=311, UNKNOWN=1764}
PAYOUT_SAME_DAY failing worlds 200; missed 77 {PAYOUT_MISMATCH=77}, false 5,002 {PAYOUT_MISSING=2501, PAYOUT_MISSING wrong day=66, UNKNOWN_DEPOSIT=2501}
FLOAT_MONEY failing worlds 200; missed 0 {}, false 5,578 {PAYOUT_MISMATCH=4506, PAYOUT_MISSING=536, UNKNOWN_DEPOSIT=536}
9/9 planted bugs caught
```

**What the output shows:**
- **Volume:** 900,430 payments (36,037 refunds), 899,133 settlement lines (35,730 without a reference), 6,400 files (311 delivered twice) and 643 deposits without a reference.
- **The correct matcher:** 9,330 breaks reported, the same 9,330 the truth expects: 0 missed, 0 false, 0 on the wrong day, in all 200 worlds.
  - 99.278% of lines matched with no break. The rest are exactly the planted breaks.
  - 37,835 fuzzy matches, 2,105 of them redone after a reference took the first guess. All 311 redelivered files were skipped and all 643 ref-less deposits were matched by amount.
  - Days from capture to final match: 615,945 after 1 day, 234,907 after 2 and 45,225 after 3. No payment matched later than 3 days, so the 4-day window for "missing" has a day of slack.
- **Planted bugs, and what each one teaches:**
  - **`NO_TIMING_WINDOW`** (missing after 1 day, unknown at once): 275,899 false "missing" for payments that settled a day or two later, 9,501 false "unknown", and every real one reported early. Timing differences are not breaks.
  - **`FEE_TRUNC`:** 601,854 false fee breaks from one rounding rule.
  - **`DUP_COLLAPSE`** (lines keyed by reference in a map at ingestion): all 1,273 double settlements vanished. The PSP paid for both lines, so that is real money gone unexplained.
  - **`FUZZY_REUSE`** (4,010 false missing), **`REF_ONLY`** (71,460 false) and **`REF_LOSES_TO_FUZZY`** (4,020 false, 7 missed): section 8.
  - **`NO_FILE_DEDUP`** (163 worlds, the ones with a redelivered file): 41,696 false duplicates, 1,764 false unknowns and 311 false missing payouts, from loading the same file twice.
  - **`PAYOUT_SAME_DAY`** (payouts expected the day after the file): 2,501 false missing payouts and then 2,501 "unknown deposits" when they arrived a day later, plus 77 short payouts missed because the payout was already closed.
  - **`FLOAT_MONEY`** (payout totals in `double`, compared with `==`): 4,506 false payout mismatches, and 536 deposits without a reference that no longer matched by amount, so 536 false unknown deposits and 536 false missing payouts.

## 10. Deep dive: timing windows and the life of a break
- **One-sided records are normal.** Every day, about 1.35 days of payments have no settlement yet. Call them breaks and you get the `NO_TIMING_WINDOW` flood.
- **Set each window from the lags, plus slack:**
  - **Missing payment:** settlement lags up to 3 days, so report on capture + 4. A real window comes from measured lags per PSP, with weekends and bank holidays added (a Friday capture can settle on Tuesday).
  - **Unknown line** (a settlement with no ledger row): the ledger can lag 2 days and the line is never earlier than capture + 1, so 3 days after the file is safe.
  - **Missing payout:** deposits land 1 or 2 days after the file, so report on file + 4.
- **The cost of a window** is that a real loss is reported days later. Make it visible: show "waiting, by age" in the daily close, so a growing 3-day bucket is seen before it becomes breaks.
- **Breaks that can be known at once should be reported at once:** an amount mismatch, a fee mismatch or a duplicate is known as soon as both sides are present. The truth in the sim expects them on `max(file day, ledger day)`, and the correct matcher reported every one on that day.
- **The life of a break:** open → assigned → resolved with a reason (PSP re-settled, refund booked late, fee adjustment agreed, write-off under a threshold) → audited. Rules auto-resolve the known patterns (a fee mismatch of the exact amount of a known surcharge; a missing payment that settles late inside a grace period). Every rule needs an owner and a count, because a rule can hide a new problem.
- **Re-runs:** a corrected file or a late ledger fix means re-running a day. Because a break names the money, the re-run can say "the break on merchant 7, 19.99, Dec 3 is now resolved" instead of producing a new set of ids.

## 11. Deep dive: money in Java, and the costs, timed
> **In one line:** use `long` minor units for amounts and sums, compute fees with an explicit integer rounding rule, and parse files without creating garbage; the join is cheap either way.
>
> **Picture:** a cashier who counts coins, never weighs them.

```java
import java.math.BigDecimal;
import java.util.*;

// Times the hot loops of a reconciliation run: the join, the money sums and the CSV parsing. Best of 5 after a warm-up.
public class ReconBench {
    interface Job { long run(); }
    static long[] time(Job j) { long chk = j.run(); long best = Long.MAX_VALUE; for (int i = 0; i < 5; i++) { long t = System.nanoTime(); long c = j.run(); best = Math.min(best, System.nanoTime() - t); if (c != chk) throw new AssertionError(); } return new long[]{best, chk}; }
    static String ms(long ns) { return String.format("%.1f", ns / 1e6); }

    public static void main(String[] args) {
        int n = 2_000_000;
        Random r = new Random(100);
        long[] ids = new long[n]; for (int i = 0; i < n; i++) ids[i] = 1_000_000_000L + (long) i * 7 + r.nextInt(7);
        String[] intRefs = new String[n]; for (int i = 0; i < n; i++) intRefs[i] = "ch_" + ids[i];
        long[] lineIds = ids.clone();
        for (int i = n - 1; i > 0; i--) { int k = r.nextInt(i + 1); long t = lineIds[i]; lineIds[i] = lineIds[k]; lineIds[k] = t; }
        String[] lineRefs = new String[n]; for (int i = 0; i < n; i++) lineRefs[i] = "ch_" + lineIds[i];
        long[] hj = time(() -> { HashMap<String, Integer> m = new HashMap<>(n * 2); for (int i = 0; i < n; i++) m.put(intRefs[i], i); long hit = 0; for (String s : lineRefs) if (m.get(s) != null) hit++; return hit; });
        long[] sm = time(() -> { long[] a = ids.clone(), b = lineIds.clone(); Arrays.sort(a); Arrays.sort(b); long hit = 0; int i = 0, j = 0; while (i < n && j < n) { if (a[i] == b[j]) { hit++; i++; j++; } else if (a[i] < b[j]) i++; else j++; } return hit; });
        System.out.println("join " + String.format("%,d", n) + " ledger refs with " + String.format("%,d", n) + " shuffled settlement refs: HashMap<String> " + ms(hj[0]) + " ms, sort-merge on long ids " + ms(sm[0]) + " ms (both match " + String.format("%,d", hj[1]) + " and " + String.format("%,d", sm[1]) + ")");

        int k = 10_000_000;
        long[] cents = new long[k]; for (int i = 0; i < k; i++) cents[i] = 100 + r.nextInt(200_000);
        double[] dol = new double[k]; for (int i = 0; i < k; i++) dol[i] = cents[i] / 100.0;
        long[] ls = time(() -> { long s = 0; for (long c : cents) s += c; return s; });
        long[] bd = time(() -> { BigDecimal s = BigDecimal.ZERO; for (long c : cents) s = s.add(BigDecimal.valueOf(c, 2)); return s.movePointRight(2).longValueExact(); });
        long[] dd = time(() -> { double s = 0; for (double x : dol) s += x; return Double.doubleToLongBits(s); });
        double ds = Double.longBitsToDouble(dd[1]);
        System.out.println("sum " + String.format("%,d", k) + " amounts: long cents " + ms(ls[0]) + " ms, BigDecimal " + ms(bd[0]) + " ms, double " + ms(dd[0]) + " ms; long = BigDecimal = " + String.format("%,d", ls[1]) + " cents " + (ls[1] == bd[1]) + "; double gives " + new BigDecimal(ds).toPlainString().substring(0, new BigDecimal(ds).toPlainString().indexOf('.') + 7) + ", off by " + String.format("%.6f", Math.abs(ds * 100 - ls[1])) + " cents and Math.round(sum * 100) == exact is " + (Math.round(ds * 100) == ls[1]));

        int L = 1_000_000;
        String[] csv = new String[L];
        for (int i = 0; i < L; i++) { long g = cents[i], fe = (g * 290 + 5000) / 10000 + 30; csv[i] = "ch_" + ids[i] + "," + r.nextInt(20) + "," + r.nextInt(30) + "," + g + "," + fe + "," + (g - fe); }
        long[] sp = time(() -> { long s = 0; for (String l : csv) { String[] p = l.split(","); s += Long.parseLong(p[3]) - Long.parseLong(p[4]) - Long.parseLong(p[5]) + p[0].length(); } return s; });
        long[] ix = time(() -> { long s = 0; for (String l : csv) { int a = l.indexOf(','), b = l.indexOf(',', a + 1), c = l.indexOf(',', b + 1), d = l.indexOf(',', c + 1), e = l.indexOf(',', d + 1);
            s += Long.parseLong(l, c + 1, d, 10) - Long.parseLong(l, d + 1, e, 10) - Long.parseLong(l, e + 1, l.length(), 10) + a; } return s; });
        long bytes = 0; for (String l : csv) bytes += l.length() + 1;
        System.out.println("parse " + String.format("%,d", L) + " CSV lines (" + bytes / 1_000_000 + " MB): String.split " + ms(sp[0]) + " ms, indexOf + parseLong(CharSequence, from, to, radix) " + ms(ix[0]) + " ms (" + String.format("%.0f", bytes / 1e6 / (ix[0] / 1e9)) + " MB/s); same checksum " + (sp[1] == ix[1]) + "; gross - fee - net = 0 on every line " + (ix[1] == bytesFirst(csv)));
    }
    static long bytesFirst(String[] csv) { long s = 0; for (String l : csv) s += l.indexOf(','); return s; }
}
```

Real output (JDK 21):

```text
join 2,000,000 ledger refs with 2,000,000 shuffled settlement refs: HashMap<String> 343.7 ms, sort-merge on long ids 146.3 ms (both match 2,000,000 and 2,000,000)
sum 10,000,000 amounts: long cents 5.9 ms, BigDecimal 66.8 ms, double 6.0 ms; long = BigDecimal = 1,001,145,424,521 cents true; double gives 10011454245.211153, off by 0.115356 cents and Math.round(sum * 100) == exact is true
parse 1,000,000 CSV lines (36 MB): String.split 118.2 ms, indexOf + parseLong(CharSequence, from, to, radix) 60.3 ms (612 MB/s); same checksum true; gross - fee - net = 0 on every line true
```

- **The join:**
  - Building a `HashMap<String, Integer>` of 2 million references and probing it with 2 million shuffled ones took 338.4–422.6 ms.
  - Sorting two `long[]` and merging took 146.3–156.1 ms. A reference that is really a number, stored as a `long`, saves the `String` objects and their hashing.
  - Either is fine at 41.6 million lines a day. Pick the hash join for a daily matcher with state across days, and sort-merge for a big batch re-run that streams sorted files.
- **The sums:**
  - `long` cents took 3.2–5.9 ms for 10 million, `BigDecimal` 66.8–68.6 ms and `double` 5.4–6.0 ms.
  - The `long` and `BigDecimal` sums agreed to the cent. The `double` sum was off by about 0.12 of a cent. `Math.round` still recovered the exact total at this size, but `==` on doubles failed for 4,506 of the sim's payouts. Use `BigDecimal` where you need division, currency conversion or many decimal places, and convert back to minor units with an explicit `RoundingMode`.
- **Parsing:** 1 million lines took 118.2–127.3 ms with `String.split(",")` (a regex fast path, but it creates a `String[]` and a `String` for every field) and 58.9–70.4 ms with `indexOf` plus `Long.parseLong(CharSequence, from, to, radix)` (JDK 9+), which parses in place without creating substrings. That is about 524–626 MB/s on one core, faster than the 200 MB/s the estimate assumed.
- **The fee rule in integers:** `fee = (gross * 290 + 5_000) / 10_000 + 30` is 2.9% rounded half-up for positive amounts. For refunds the contract here charges no fee. Write a test for a gross where the fee lands exactly on half a cent: 2.9% of 500 cents is 14.5, which rounds up to 15 (truncation gives 14), so the fee is 45.

## 12. Deep dive: idempotent ingestion, payouts and the bank side
- **Files come twice.** PSPs re-send after a timeout, an operator re-uploads, a poller retries. Dedupe by the file id **and** a content hash. `NO_FILE_DEDUP` turned 311 redelivered files into 41,696 false duplicates. Don't dedupe by line reference instead: that is `DUP_COLLAPSE`, which hides real double settlements.
- **Corrected files** have the same business date and different content. Load them as a new version, mark what they supersede, and re-run the affected days. Never merge them in place.
- **Payouts close the loop.** Each settlement file's net total should arrive as one deposit:
  - With a payout reference, match on it and compare amounts exactly (`PAYOUT_MISMATCH`: a short payment, a reserve held back, a bank fee).
  - Without one, match on the exact amount among open payouts from 1 to 2 days earlier. All 643 ref-less deposits matched this way in the sim. Exact amounts in cents make this safe; a `double` compare made it fail.
  - Wait the window before calling a payout missing (`PAYOUT_SAME_DAY` was 1 day short).
- **Negative payouts exist.** A day with more refunds than charges ends with the PSP debiting you. My first run crashed on exactly that, formatting −57.25 as `-57.-25`.
- **Bank formats:** statements arrive as ISO 20022 camt.053 or SWIFT MT940. The remittance information carries the payout reference when the PSP sends it. It is free text in many banks, so parse it defensively.

## 13. Failures
| Failure | What happens | Mitigation |
|---|---|---|
| A PSP file is late (hours or a day) | Lines wait; nothing is a break yet | Windows of days, not hours; alert on a missing file by its expected time; the close says "waiting for file X" |
| A file is delivered twice | Every line looks duplicated | Dedupe by file id and content hash (`NO_FILE_DEDUP`) |
| A corrected file replaces yesterday's | Old and new lines both match | Versioned files with a supersede rule; re-run the affected days |
| The ledger stream lags | Settlement lines have no ledger row yet | Unknown-line window longer than the ledger's worst lag; monitor ledger lag |
| A matcher shard crashes mid-run | Partial matches | Runs are pure functions of raw inputs; re-run the shard's day; write matches in one transaction per batch |
| A guessed match was wrong | A real break is hidden and a false one appears | A later reference undoes the guess; breaks name the money |
| A fee contract changes mid-month | Every line of that merchant breaks | `fee_contract` with effective dates; a rule that groups breaks by merchant and cause |
| A rounding or parsing bug ships | Hundreds of thousands of false breaks | A canary run against yesterday's inputs before deploy; alert when breaks per million jump |
| The bank statement lacks references | Payouts can't be matched by id | Exact-amount matching inside the expected days; manual match for collisions |
| A hot merchant skews one shard | That shard misses the close | Split big merchants by date or by hash of reference inside the merchant |

## 14. Java built-ins used today, explained
| API | Used for | Cost |
|---|---|---|
| `long` minor units, `Math.addExact` / `multiplyExact` | Amounts, sums, fees | O(1); exact up to 92 quadrillion dollars in cents; `Exact` throws on overflow |
| `BigDecimal.valueOf(unscaled, scale)`, `add`, `setScale(2, RoundingMode.HALF_UP)` | Currency conversion and decimal rules | Allocation per operation; about 66.8–68.6 ms per 10 million adds here |
| `double` | Never for money | `0.1 + 0.2 == 0.3` is false |
| `HashMap<String, V>` | Reference index, fuzzy index, open payouts | O(1) average; a `String` key per entry |
| `Arrays.sort(long[])` + a merge loop | Batch sort-merge join | O(n log n) |
| `String.indexOf(ch, from)`, `Long.parseLong(CharSequence, begin, end, radix)` | Parsing CSV fields in place | O(length), no substrings |
| `String.split(",")` | Simple parsing | O(length), plus an array and a `String` per field |
| `LinkedHashMap` | Dedupe that keeps the first-seen order (the bug `DUP_COLLAPSE` used it on the wrong key) | O(1) |
| `MessageDigest.getInstance("SHA-256")` | Content hash of a raw file for idempotent ingestion | About 1 to 2 GB/s on one core |
| `Collections.shuffle(list, random)` | Shuffling file lines in the sim | O(n) |
| `record` | Ledger rows, lines, files and deposits in the sim | No boilerplate |

## 15. Common mistakes
1. **Joining on reference and calling everything else a break:** ref-less lines and late records flood the queue (`REF_ONLY`, `NO_TIMING_WINDOW`).
2. **No timing windows,** or windows that ignore weekends and holidays.
3. **Using `double` for money,** and comparing with `==` (`FLOAT_MONEY`).
4. **Rounding fees differently from the contract** (`FEE_TRUNC`).
5. **Deduplicating lines by reference** (`DUP_COLLAPSE`): it hides double settlements. Deduplicate **files**, not lines.
6. **Ingesting a redelivered file twice** (`NO_FILE_DEDUP`).
7. **Letting a fuzzy match stand when the reference shows up** (`REF_LOSES_TO_FUZZY`), or letting two lines share one payment (`FUZZY_REUSE`).
8. **Breaks that name a line instead of the money,** so a re-run produces a different set of breaks.
9. **Mutable parsed data with no raw file kept:** you can't re-run or explain last month.
10. **Sharding the ledger and the settlement lines on different keys,** so a line's payment is on another machine.
11. **Measuring only missed breaks:** false breaks cost analysts and bury the real ones. Test both with an independent truth.
12. **Auto-resolve rules with no owner or counts:** they quietly hide new failure modes.

## 16. Every-corner checklist
- [ ] Amounts in integer minor units; fees from a dated contract with an explicit rounding rule.
- [ ] Files deduplicated by id and content hash; corrected files versioned; raw files kept unchanged.
- [ ] Ledger stores the PSP reference; matching by reference first, then merchant + amount + date.
- [ ] A fuzzy guess is undone when a reference claims its payment; a payment is never matched twice.
- [ ] Windows per break type from measured lags plus weekends and holidays; amount, fee and duplicate breaks reported at once.
- [ ] Payouts matched to deposits by reference, else exact amount within the expected days; negative payouts handled.
- [ ] Breaks name the money, have a lifecycle and an audit trail; auto-resolve rules have owners and counts.
- [ ] The daily close shows matched, waiting by age, and breaks by type; alerts on missing files and break-rate jumps.
- [ ] Sharded by merchant; hot merchants split; any day re-runnable.
- [ ] Tests with planted breaks and an independent truth, for both missed and false breaks.

## 17. Interview questions with answers
**Q1. What is reconciliation, and why does a payments company need it?**
Checking that three views of money agree: our ledger, the processor's settlement report and the bank statement. Without it, lost settlements, wrong fees, double payments and short payouts go unnoticed. Finance can't close the books or prove to auditors that the books match the bank.

**Q2. How do you match a ledger payment to a settlement line?**
By the PSP's reference, stored in the ledger when the payment is created: one hash lookup. For lines without it, by merchant + gross + transaction date, taking any unmatched payment with that key. Then check the gross and the contract fee.

**Q3. Two identical 19.99 payments and one ref-less 19.99 line: which one matches?**
Either, because the money is the same. That's why breaks name the money (merchant, amount, day), not a line. What matters is that each line takes a different payment and that a later reference can take its own payment back, re-queuing the guessed line.

**Q4. How do you avoid calling late settlements "missing"?**
Timing windows. Settlement lags up to 3 days here, so a payment is missing only on capture + 4. Show waiting items by age so a real problem is visible before the window ends. Without windows the sim produced 275,899 false missing.

**Q5. The PSP sent the same file twice. What happens?**
Nothing, if ingestion dedupes by file id and content hash. Without it every line looks duplicated (41,696 false duplicates in the sim). Don't dedupe by line reference: that hides real double settlements.

**Q6. Why not use `double` for money?**
Most decimal fractions like 0.10 aren't exact in binary. Adding 0.10 ten million times gave 999999.9998389754, and comparing doubles with `==` failed for 4,506 payouts in the sim. Use `long` minor units, and `BigDecimal` with an explicit `RoundingMode` for conversions.

**Q7. How do you reconcile with the bank?**
Each settlement file produces a payout, the sum of its nets. Match deposits by payout reference. Otherwise use the exact amount among payouts from the expected days. Compare exactly and wait a window before calling a payout missing. That is the third leg of the three-way match.

**Q8. How would you scale to 40 million payments a day?**
CPU is easy (481 lines a second on average). Keep the open state, about 54 million entries (6.5 GB), sharded by merchant so the reference and fuzzy lookups for a line land together. Keep raw files immutable and runs re-runnable. The real scaling problem is people: 40,000 breaks a day at 0.1%, so invest in auto-resolve rules and in avoiding false breaks.

**Q9. How do you test a reconciliation system?**
Generate data with planted breaks and write down, independently, each break that must be reported and on which day. Check for exact equality: nothing missed, nothing false, nothing on the wrong day. Plant bugs to prove each check works. That caught a subtle bug in my own first matcher.

**Q10. What does a break look like after it's found?**
It goes into a queue with a type, the money, its age and suggested causes. It is assigned to an analyst or auto-resolved by a rule, then resolved with a reason and evidence, or written off under a threshold, with an audit trail. Recurring causes go back to the PSP or the payment team.

**Q11. How do you handle a corrected settlement file?**
Store it as a new version that supersedes the old one, then re-run the affected days from raw inputs. Breaks that named the money are resolved or kept, consistently.

**Q12. What's the difference between an amount break and a fee break?**
An amount break means the PSP settled a different gross than we captured: a partial capture, a currency issue or a bug. A fee break means the gross is right but the fee differs from the contract: an overcharge, or our contract table or rounding is wrong.

## 18. Scenario-based questions
**S1. Monday morning shows 300,000 missing payments.** Check the waiting-by-age view and the file intake first. A PSP file that didn't arrive (a weekend, an SFTP failure) produces exactly this if the window is too short or ignores weekends. Hold the "missing" breaks for that PSP until the file arrives. Fix the window to use business days.

**S2. After a deploy, fee breaks jump from 800 to 600,000.** It's a rounding or contract change, like `FEE_TRUNC`. Roll back, and run a canary that replays yesterday's inputs before every deploy, with an alert on breaks per million.

**S3. A merchant says they were paid twice for the same sale.** That's a duplicate settlement. If ingestion dedupes lines by reference, you never saw it. Show the two lines from the raw file and claim the money back from the PSP. Deduplicate files, never lines.

**S4. A bank deposit can't be matched.** Check payouts from the expected days by exact amount. If there is no reference and two payouts have the same amount, match by date and escalate the ambiguity. If nothing matches, look for a negative or split payout, or a bank fee deducted. Then report an unknown deposit.

**S5. Finance wants the close by 06:00, but the PSP's file comes at 05:30.** Run the close incrementally: match through the night as ledger data and early files arrive, then process the last file quickly. Report the close with the files it includes and re-run after any late file.

**S6. You move a big merchant from PSP A to PSP B.** Add B's file format and fee contract, keep A's windows open until A's last settlements arrive, and watch the waiting buckets for both. References change format, so check that the ledger stores B's ids before the switch.

## 19. Practice tasks and quick revision
**Practice:** [day-100-practice-problems.md](day-100-practice-problems.md) has 3 estimates, 3 design questions with model answers, and 6 Java problems (the contract fee with half-up rounding, matching by reference then fuzzy key, timing windows and break days, idempotent file ingestion, payout-to-deposit matching, and the daily close summary), each checked against an independent Python model.

**Tasks:**
1. Add currency conversion to `ReconSim`: lines settled in EUR for USD payments at a daily rate, rounded half-even, and a tolerance rule. Show which breaks it creates.
2. Make the windows count business days (no settlement on weekends) and show what `NO_TIMING_WINDOW`-style false breaks a calendar-day window produces on Mondays.
3. Add corrected files that supersede earlier ones and show the re-run resolving breaks.
4. Add a "split payout" (one file paid in two deposits) and extend the payout matcher.
5. Shard the matcher by merchant across 4 threads and confirm the output is unchanged.

**Quick revision:**
- Three views: ledger, settlement, bank. Two-way plus payouts makes three-way.
- Match by reference, then merchant + amount + date. A reference undoes a guess. A payment is matched once.
- Timing windows from measured lags. Amount, fee and duplicate breaks are reported at once.
- Dedupe files (id + hash), never lines. Version corrected files. Keep raw files.
- Money in `long` cents; fees by contract with explicit rounding; never `double`.
- Breaks name the money and go into a work queue with a lifecycle.
- Test with an independent truth for missed **and** false breaks.
