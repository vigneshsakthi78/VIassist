# System Design Day 17: Design a payment system, like Stripe or a marketplace's checkout (requirements, estimates, API, data model, idempotency, the payment state machine and unknown outcomes, the double-entry ledger, authorise then capture, reconciliation, webhooks and events, money in minor units, refunds, chargebacks and payouts, fraud, security and failures)

**Goal:**
- Design the system that takes a customer's money for an order, records exactly where every cent went, pays the sellers, and survives timeouts, retries and crashes without ever charging twice or losing a cent.
- Work through what makes payments hard: outcomes you can't see (a timeout after the bank charged the card), retries, a ledger that must always balance, holds that expire, other companies' records that disagree with yours, and events that arrive twice or out of order.
- Size it and know what must never fail.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, idempotency replays, payment timelines, ledger balances, authorisation expiries, reconciliation results, event handling and money splits were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **Stripe's API documentation on idempotent requests** (keys are up to 255 characters; the status code and body of the first request are saved and returned for retries with the same key, including 500 errors; keys can be removed after they are at least 24 hours old; reusing a key with different parameters returns an error), **Stripe's guide to placing a hold** (online, customer-initiated card authorisations are valid for 7 days for Visa, Mastercard, American Express and Discover; merchant-initiated Visa authorisations for 5 days, exactly 4 days and 18 hours; in-person Mastercard, American Express and Discover authorisations for 2 days; funds not captured in time are released) and **Stripe's webhook documentation** (live-mode events are retried for up to three days with exponential back-off, and delivery order is not guaranteed).

---

## 1. The problem
> **In one line:** let a customer pay for an order with a card (or wallet), move the money through a payment service provider (PSP) and the card networks, record every movement in a ledger, pay sellers their share minus fees, handle refunds and disputes, and stay correct when any call times out or repeats.
>
> **Picture:** a careful cashier's office: it takes the customer's card, gets the bank's approval, writes every coin in a ledger with two columns that must always add up, pays the shopkeepers at the end of the week, and checks its ledger against the bank's statement every morning.

Without care, a retried "pay" button charges the card twice, a timeout leaves an order unpaid although the money left the customer's account, sellers are paid for refunded orders, and nobody can explain a missing $3,000 at month end. The hard parts are **exactly-once effects over unreliable networks**, an **append-only ledger that always balances**, and **reconciliation** with outside parties.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the cashier's office glossary.

| Term | Meaning in plain words |
|---|---|
| PSP | Payment service provider (Stripe, Adyen, Razorpay…) that talks to card networks and banks for you. |
| Authorisation | The card's bank reserves the amount (a hold) and says yes or no. |
| Capture | Turning a hold into an actual charge; must happen before the hold expires. |
| Settlement | Money actually moving between banks, usually a day or more later, reported in a settlement file. |
| Idempotency key | A unique id a client attaches to a request so retries repeat the same result instead of the action. |
| Ledger | An append-only record of money movements between accounts. |
| Double entry | Every movement is recorded as equal debits and credits, so all entries sum to zero. |
| Reconciliation | Comparing your records with the PSP's and bank's and explaining every difference. |
| Refund / chargeback | Money returned by the merchant / forcibly reversed by the customer's bank after a dispute. |
| Payout | Sending sellers their balance to their bank account. |
| Minor units | Amounts as whole numbers of the smallest unit (cents, paise), never floating point. |

## 3. Step 1: requirements
> **In one line:** charge customers for orders through PSPs, support authorise-then-capture, refunds, disputes and seller payouts, record everything in a balanced ledger, reconcile daily; never double-charge, never lose a cent; fully auditable; tens of millions of payments a day.
>
> **Picture:** the cashier's office charter: every coin accounted for, nobody charged twice, and the books ready for the auditor any day.

**Functional:**
1. Create a payment for an order (card or wallet), with an idempotency key.
2. Authorise now, capture later (when the order ships), or both at once; cancel holds.
3. Refunds (full and partial); handle chargebacks.
4. A marketplace split: platform fee, seller share; seller balances and scheduled payouts.
5. A ledger of every movement; balances per account; reports.
6. Daily reconciliation with PSP settlement files; webhooks to merchants about payment status.

**Non-functional:**
- **Correctness above all:** no double charges, no lost money, ledger always balanced (consistency over availability: refuse rather than guess).
- **Durability and audit:** append-only records kept for years (often 7 or more for tax and regulation).
- **Latency:** checkout within a couple of seconds (most of it is the PSP and bank).
- **Availability:** high, but a payment may be delayed or declined rather than processed wrongly.
- **Security and compliance:** card numbers never touch our servers (PSP tokenisation keeps us out of most PCI DSS scope); encryption; access control.
- **Scale:** 50 million payments a day, peak 10 × average during sales.

**Out of scope:** building a card network or a bank; detailed tax calculation.

## 4. Step 2: estimates
> **In one line:** about 580 payments a second on average and 5,800 at sale peaks (modest), 200 million ledger lines a day (40 GB, about 100 TB over 7 years), and $2 billion a day flowing through, where even a 0.01% error is $200,000 a day.
>
> **Picture:** the office handles a steady queue of customers, but each mistake costs real money, so the ledger books matter more than the speed of the queue.

Assumptions: 50 million payments a day; peak 10 × average; average payment $40; each payment creates about 4 ledger lines (charge, fee, seller share; refunds and payouts add more) of 200 bytes; records kept 7 years; 3 PSP calls per payment on average (authorise, capture, status checks).

```java
public class Estimate {                                                         // payment platform sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double perDay = 50e6, avg = perDay / 86_400;                            // payments per day and per second
        System.out.printf("payments: %,.0f/s average, %,.0f/s peak; PSP calls %,.0f/s at peak%n", avg, avg * 10, avg * 10 * 3); // load
        double lines = perDay * 4, bytes = lines * 200;                         // ledger lines and bytes per day
        System.out.printf("ledger: %,.0f lines/day = %.0f GB/day; 7 years = %.0f TB%n", lines, bytes / 1e9, bytes * 365 * 7 / 1e12); // storage
        double money = perDay * 40;                                             // dollars per day
        System.out.printf("money: $%,.0f/day; a 0.01%% error = $%,.0f/day%n", money, money * 0.0001); // stakes
    }                                                                           // end main
}                                                                               // end class
```

```text
payments: 579/s average, 5,787/s peak; PSP calls 17,361/s at peak
ledger: 200,000,000 lines/day = 40 GB/day; 7 years = 102 TB
money: $2,000,000,000/day; a 0.01% error = $200,000/day
```

What the numbers decide: throughput is modest for modern databases, so we can afford **strongly consistent, transactional storage** (sharded SQL) and careful, synchronous bookkeeping. The ledger grows forever but slowly (about 15 TB a year), fine for partitioned SQL plus a warehouse. The money at stake means **every design choice favours correctness and auditability over speed**.

## 5. Step 3: the API
> **In one line:** clients create a payment with an idempotency key, confirm it, capture or cancel it, and refund it; merchants receive signed webhooks; internal services read balances from the ledger.
>
> **Picture:** order slips with a unique serial number, a stamp for "approved", a stamp for "collected", and letters sent to shopkeepers about each slip.

```text
POST /v1/payments          Idempotency-Key: 9f1c...   {order_id, amount: 4000, currency: "USD", customer, payment_method_token, capture: "manual"}
  -> 201 {payment_id, status: "requires_confirmation"}       (same key + same body -> same response; same key + different body -> 422)
POST /v1/payments/{id}/confirm    -> {status: "authorized" | "failed" | "processing"}
POST /v1/payments/{id}/capture  {amount}   -> {status: "captured"}
POST /v1/payments/{id}/cancel              -> {status: "canceled"}   (releases the hold)
POST /v1/refunds          Idempotency-Key: ...   {payment_id, amount}
GET  /v1/payments/{id}    -> current status and history
GET  /v1/balances/{account}
Webhooks to merchants: POST {event_id, type: "payment.captured", data}  with a signature header; retried with back-off
PSP webhooks to us:    POST /v1/psp/webhooks  (verified by signature, processed once per event id)
```

## 6. Step 4: the data model
> **In one line:** payments with a status and history, PSP attempts with their own idempotency keys, an idempotency table, an append-only ledger of balanced entries, account balances derived from it, and imported settlement files for reconciliation.
>
> **Picture:** the slip cabinet, the call log to the bank, the serial-number book, the two-column ledger, and the bank statements.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Idempotency records | SQL (same database as payments) | `(merchant, key) → {request_hash, status: in_progress/done, response, created}` | Kept at least 24 hours |
| Payments | Sharded SQL | `payment_id → {order, amount, currency, status, psp, psp_ref, version}` | Status changes by compare-and-set |
| Payment events | Same shard, append-only | `(payment_id, seq) → {from, to, reason, time}` | History and audit |
| PSP attempts | Same shard | `attempt_id → {payment_id, op, psp_idempotency_key, request, response, status}` | Written before calling the PSP |
| Ledger entries | SQL, append-only, partitioned by time | `entry_id → {transaction_id, account, amount (signed minor units), currency, time}` | Each transaction's lines sum to zero |
| Balances | SQL, updated in the same transaction | `account → {balance, version}` | Derivable from entries; checked nightly |
| Settlement files | Object storage + staging tables | per PSP per day | Input to reconciliation |
| Outbox | Same database | `event_id → {type, payload, published}` | Webhooks and events published reliably |

Writing the payment change, its ledger entries and the outbox event **in one database transaction** is what keeps them consistent; nothing is ever updated in place in the ledger: corrections are new entries.

## 7. Step 5: the high-level design
> **In one line:** the payment API checks idempotency and writes the payment; a payment service drives the state machine and calls the PSP through an adapter that records every attempt; the ledger service posts balanced entries in the same transaction as each state change; an outbox publishes events to webhooks, payouts and analytics; reconciliation jobs compare everything with settlement files every day.
>
> **Picture:** a front desk that checks serial numbers, a clerk who phones the bank and notes every call, a bookkeeper who writes both columns for every move, a post room that sends letters from the out-tray, and an auditor who compares the books with the bank every morning.

```text
 checkout / merchant ─► Payment API (auth, idempotency table) ─► Payment service (state machine, compare-and-set)
                                                                     │            │
                                         PSP adapter (attempt log, ◄─┘            └─► Ledger service (double entry,
                                         PSP idempotency keys,                         balances) ──┐
                                         timeouts, status queries) ──► PSP A / PSP B                │ same DB transaction
                                                   ▲                                                ▼
                         PSP webhooks ─────────────┘                                   Outbox ─► event bus (Kafka)
                                                                                                   │
                     Webhook sender (signed, retries) ◄────────────────────────────────────────────┤
                     Payouts scheduler (seller balances ─► bank transfers) ◄────────────────────────┤
                     Reconciliation (daily: ledger vs PSP settlement files vs bank) ◄───────────────┘
                     Fraud checks (before authorising) · Vault/tokenisation at the PSP (no raw card numbers here)
```

The **PSP adapter** writes an attempt record (with the idempotency key it will send) **before** calling the PSP, so after a crash we always know a call may have happened and can ask the PSP what became of it.

## 8. Deep dive: idempotency keys
> **In one line:** the first request with a key does the work and stores its response; a retry with the same key and same body gets the stored response; the same key with a different body is an error; a retry while the first is still running is told to wait; keys must outlive any realistic retry.
>
> **Picture:** the cashier stamps each order slip's serial number in a book; a customer who hands the same slip again gets the same receipt, not a second charge, and a slip with a known number but different amount is refused.

```java
import java.util.*;                                                             // maps

public class IdempotencyStore {                                                 // replay instead of repeat
    public static void main(String[] args) {                                    // requests in time order
        String[] reqs = {"0 k1 A 2 ok", "1 k1 A 0 ok", "3 k1 B 0 ok", "5 k2 C 3 ok", "6 k2 C 0 ok", // time key body work-seconds result
                         "9 k2 C 0 ok", "10 k3 D 1 err500", "12 k3 D 0 ok", "90000 k1 A 2 ok"}; // later retries
        long keep = 86_400;                                                     // keys kept 24 hours
        Map<String, String[]> store = new HashMap<>();                          // key -> {body, done at, response, created}
        int charges = 0;                                                        // payments actually created
        for (String r : reqs) {                                                 // each request
            String[] p = r.split(" "); long t = Long.parseLong(p[0]);           // fields
            String[] s = store.get(p[1]); String answer;                        // stored record and the reply
            if (s != null && t - Long.parseLong(s[3]) >= keep) { store.remove(p[1]); s = null; } // pruned after 24 hours
            if (s == null) {                                                    // first time we see this key
                String resp = p[4].equals("ok") ? "201 pay_" + (++charges) : "500 error"; // do the work once
                store.put(p[1], new String[]{p[2], String.valueOf(t + Long.parseLong(p[3])), resp, p[0]}); // remember it
                answer = "new -> " + resp;                                      // the original response
            } else if (!s[0].equals(p[2])) answer = "422 key reused with different parameters"; // misuse
            else if (t < Long.parseLong(s[1])) answer = "409 original request still in progress"; // concurrent retry
            else answer = "replay -> " + s[2];                                  // same answer, no new charge
            System.out.printf("t=%-5d %s body %s: %s%n", t, p[1], p[2], answer); // one request
        }                                                                       // end requests
        System.out.println("charges created: " + charges);                      // the total
    }                                                                           // end main
}                                                                               // end class
```

```text
t=0     k1 body A: new -> 201 pay_1
t=1     k1 body A: 409 original request still in progress
t=3     k1 body B: 422 key reused with different parameters
t=5     k2 body C: new -> 201 pay_2
t=6     k2 body C: 409 original request still in progress
t=9     k2 body C: replay -> 201 pay_2
t=10    k3 body D: new -> 500 error
t=12    k3 body D: replay -> 500 error
t=90000 k1 body A: new -> 201 pay_3
charges created: 3
```

**Dry run:**

| t | Key | Stored before? | Answer | Charges |
|---|---|---|---|---|
| 0 | k1 (A) | no | new: 201 pay_1 | 1 |
| 1 | k1 (A) | yes, done at 2 | **409**: still in progress | 1 |
| 3 | k1 (B) | yes, body A | **422**: different parameters | 1 |
| 5, 6, 9 | k2 (C) | new, then running until 8, then done | 201 pay_2, 409, replay | 2 |
| 10, 12 | k3 (D) | new (fails), then done | 500, **replay of the 500** | 2 |
| 90000 | k1 (A) | pruned after 24 h | new: **201 pay_3** | 3 |

Lessons:
- **Store the key in the same database transaction** as the payment, so "payment created" and "key recorded" can't disagree after a crash.
- **In-progress records** stop two concurrent retries from both doing the work (a unique index on (merchant, key) makes the second insert fail).
- **Errors are replayed too** (Stripe's v1 behaviour): a client that wants a fresh attempt after a failure must use a new key, deliberately. Validation errors that never started work are not saved.
- **After expiry the key is forgotten:** the replay at 25 hours created pay_3, a double charge, which is why clients should also pass a business id (order id) and the server should refuse a second successful payment for the same order.

## 9. Deep dive: the payment state machine and unknown outcomes
> **In one line:** every payment moves through explicit states by compare-and-set; when a PSP call times out, the outcome is **unknown**, not failed: retry with the same PSP idempotency key or ask the PSP for the status, and never start a fresh charge.
>
> **Picture:** if the phone line to the bank drops mid-call, the cashier doesn't swipe the card again; he calls back quoting the same reference and asks "did that go through?".

States: `created → authorizing → authorized → capturing → captured`, with `failed`, `canceled`, `unknown` (waiting for resolution) and later `refunded` or `disputed`. Here the PSP charges the card but our connection times out before the answer arrives:

```java
import java.util.*;                                                             // maps

public class PspTimeout {                                                       // retrying an unknown outcome
    static Map<String, String> psp = new HashMap<>();                           // the PSP's own idempotency table: key -> charge id
    static int charged = 0;                                                     // how many times the customer's card was charged

    static String pspCharge(String key, boolean answerLost) {                   // call the PSP
        String id = psp.get(key);                                               // seen this key before?
        if (id == null) { id = "ch_" + (++charged); psp.put(key, id); }         // new charge
        return answerLost ? "TIMEOUT" : id;                                     // the network may lose the reply
    }                                                                           // end pspCharge

    public static void main(String[] args) {                                    // two ways to retry
        String first = pspCharge("order-77-attempt-1", true);                   // the reply is lost
        String naive = pspCharge("order-77-attempt-2", false);                  // naive: a "fresh" retry with a new key
        System.out.printf("naive:     first call %s, retry %s -> customer charged %d times%n", first, naive, charged); // double charge
        psp.clear(); charged = 0;                                               // start over
        first = pspCharge("order-77-attempt-1", true);                          // the reply is lost again
        String safe = pspCharge("order-77-attempt-1", false);                   // retry with the SAME key
        System.out.printf("same key:  first call %s, retry %s -> customer charged %d time%n", first, safe, charged); // once
        System.out.printf("status query instead: PSP says %s exists for order-77-attempt-1%n", psp.get("order-77-attempt-1")); // or just ask
    }                                                                           // end main
}                                                                               // end class
```

```text
naive:     first call TIMEOUT, retry ch_2 -> customer charged 2 times
same key:  first call TIMEOUT, retry ch_1 -> customer charged 1 time
status query instead: PSP says ch_1 exists for order-77-attempt-1
```

- **Write the attempt first:** the PSP adapter records `{attempt_id, psp_idempotency_key, status: sent}` before calling; a crash after the call leaves a "sent" attempt that a recovery job resolves by status query.
- **Unknown is a real state:** the order shows "payment processing"; a background job (and the PSP's webhook) resolves it within minutes; the customer must not be able to pay again for the same order meanwhile.
- **Transitions are conditional:** `UPDATE payments SET status='captured', version=v+1 WHERE id=? AND status='capturing' AND version=v`; a duplicate webhook or a second worker finds the state already moved and does nothing.
- **Timeouts:** set them shorter than the client's own timeout, and give PSP calls a total time budget; a hanging call is worse than a clear "processing".

## 10. Deep dive: the double-entry ledger
> **In one line:** record every money movement as a transaction of signed lines across accounts that sum to exactly zero; never update or delete a line (fix mistakes with new entries); balances are sums of lines, kept in a balance table updated in the same database transaction.
>
> **Picture:** a ledger book with a debit and a credit for every move: money can only move from one column to another, so the totals always balance, and a wrong line is corrected by a new line, never by an eraser.

A $40.00 marketplace order (10% platform fee, an assumed PSP fee of 2.9% + 30¢), settlement, a $20.00 partial refund, and the seller's payout. Positive amounts are debits (assets, expenses), negative are credits (liabilities, revenue), in cents:

```java
import java.util.*;                                                             // maps

public class Ledger {                                                           // balanced, append-only entries
    static Map<String, Long> bal = new TreeMap<>();                             // account -> balance in cents
    static int lines = 0;                                                       // lines written

    static void post(String name, String... legs) {                             // one transaction: "account amount" pairs
        long sum = 0;                                                           // must be zero
        for (String l : legs) sum += Long.parseLong(l.split(" ")[1]);           // add up the legs
        if (sum != 0) { System.out.printf("%-18s REJECTED: legs sum to %d, not 0%n", name, sum); return; } // unbalanced: refuse
        for (String l : legs) { String[] p = l.split(" "); bal.merge(p[0], Long.parseLong(p[1]), Long::sum); lines++; } // append lines
        System.out.printf("%-18s %s%n", name, String.join(", ", legs));          // show it
    }                                                                           // end post

    public static void main(String[] args) {                                    // the order's life
        post("charge $40", "psp_receivable 4000", "seller_payable -3600", "platform_revenue -400"); // customer pays
        post("psp fee", "psp_fees 146", "psp_receivable -146");                 // 2.9% of 4000 = 116, plus 30
        post("settlement", "bank_cash 3854", "psp_receivable -3854");           // PSP pays us net of its fee
        post("refund $20", "seller_payable 1800", "platform_revenue 200", "psp_receivable -2000"); // half back to the customer
        post("typo", "bank_cash 100", "seller_payable -10");                    // a bug: doesn't balance
        post("seller payout", "seller_payable 1800", "bank_cash -1800");        // pay the seller what's left
        long total = 0; for (long v : bal.values()) total += v;                 // the whole ledger
        System.out.println("balances: " + bal + "; sum " + total + "; lines " + lines); // must sum to zero
    }                                                                           // end main
}                                                                               // end class
```

```text
charge $40         psp_receivable 4000, seller_payable -3600, platform_revenue -400
psp fee            psp_fees 146, psp_receivable -146
settlement         bank_cash 3854, psp_receivable -3854
refund $20         seller_payable 1800, platform_revenue 200, psp_receivable -2000
typo               REJECTED: legs sum to 90, not 0
seller payout      seller_payable 1800, bank_cash -1800
balances: {bank_cash=2054, platform_revenue=-200, psp_fees=146, psp_receivable=-2000, seller_payable=0}; sum 0; lines 12
```

**Dry run (balances after each transaction, cents):**

| After | psp_receivable | seller_payable | platform_revenue | psp_fees | bank_cash |
|---|---|---|---|---|---|
| charge | 4000 | −3600 | −400 | 0 | 0 |
| psp fee | 3854 | −3600 | −400 | 146 | 0 |
| settlement | 0 | −3600 | −400 | 146 | 3854 |
| refund | −2000 | −1800 | −200 | 146 | 3854 |
| payout | −2000 | 0 | −200 | 146 | 2054 |

Reading it: we owe the PSP $20.00 for the refund (it will be netted from the next settlement), the seller is fully paid, the platform earned $2.00 of revenue but paid $1.46 in PSP fees (the fee wasn't refunded: a business choice visible in the books), and the bank holds $20.54.
- **Why double entry:** every cent has a source and a destination, so a bug that creates or loses money shows up immediately as a non-zero sum; auditors and accountants expect it.
- **Immutability:** lines are never updated; a wrong charge is fixed by a reversing transaction, so history explains itself.
- **Balances** live in a table updated in the same transaction as the lines (with a version number); a nightly job recomputes them from lines and alerts on any difference.
- **Currencies:** each line has a currency; a transaction balances per currency; conversions go through an FX account with the rate recorded.

## 11. Deep dive: authorise now, capture later
> **In one line:** an authorisation only reserves money and expires (7 days for most online customer-initiated card payments, less for some cases); capture before the deadline or re-authorise; capture less than authorised and the rest is released.
>
> **Picture:** a hotel holds an amount on your card at check-in and must collect it before the hold runs out, or ask again.

Orders authorised at hour 0, captured when they ship. Windows from Stripe's table: online customer-initiated 7 days (168 h) for all four brands; online merchant-initiated Visa 4 days 18 hours (114 h); in-person Visa 114 h, in-person Mastercard 2 days (48 h):

```java
public class AuthWindow {                                                       // capture before the hold expires
    static int windowHours(String brand, String kind) {                         // validity window in hours
        if (kind.equals("online-customer")) return 168;                         // 7 days for Visa, Mastercard, Amex, Discover
        if (brand.equals("visa")) return 114;                                   // 4 days 18 hours (merchant-initiated or in person)
        if (kind.equals("online-merchant")) return 168;                         // other brands: 7 days
        return 48;                                                              // in person, non-Visa: 2 days
    }                                                                           // end windowHours

    public static void main(String[] args) {                                    // five orders
        String[] orders = {"A visa online-customer 72", "B visa online-merchant 120", "C mastercard in-person 40", // id brand kind capture-hour
                           "D mastercard in-person 50", "E amex online-customer 168"}; // two more
        for (String o : orders) {                                               // each order
            String[] p = o.split(" "); int w = windowHours(p[1], p[2]), at = Integer.parseInt(p[3]); // window and capture time
            String result = at < w ? "captured in time" : "hold expired -> funds released, re-authorise"; // the rule
            System.out.printf("%s %-10s %-15s window %3d h, capture at %3d h: %s%n", p[0], p[1], p[2], w, at, result); // one order
        }                                                                       // end orders
    }                                                                           // end main
}                                                                               // end class
```

```text
A visa       online-customer window 168 h, capture at  72 h: captured in time
B visa       online-merchant window 114 h, capture at 120 h: hold expired -> funds released, re-authorise
C mastercard in-person       window  48 h, capture at  40 h: captured in time
D mastercard in-person       window  48 h, capture at  50 h: hold expired -> funds released, re-authorise
E amex       online-customer window 168 h, capture at 168 h: hold expired -> funds released, re-authorise
```

- **Schedule captures with margin:** a job finds authorisations close to expiry (Stripe's automatic delayed capture triggers about 6 hours before) and captures or alerts; treat "at the deadline" as too late.
- **Partial capture** (ship part of the order) releases the rest; most payments allow only one capture, so split shipments may need separate payments.
- **Re-authorisation can fail** (card cancelled, funds spent), so long gaps between order and shipping are a business risk; some merchants charge at order time instead.
- **Holds confuse customers**, who see pending amounts on their statements; cancel unneeded holds promptly.

## 12. Deep dive: reconciliation
> **In one line:** every day, match your ledger's payments against the PSP's settlement file (and the bank statement against the PSP's payouts) by reference; every unmatched or mismatched line becomes a case: a timing difference that should clear tomorrow, or a real error to investigate.
>
> **Picture:** each morning the cashier ticks off his ledger against the bank statement, line by line, and writes down every line that doesn't tick.

Our records for 3 December vs the PSP's settlement file (amounts in cents); "age" is days since the payment:

```java
import java.util.*;                                                             // maps

public class Recon {                                                            // ledger vs settlement file
    public static void main(String[] args) {                                    // one day's matching
        String[] ours = {"ch_1 4000 0", "ch_2 2500 0", "ch_3 1200 0", "ch_4 990 1", "ch_5 700 3"}; // ref amount age
        String[] theirs = {"ch_1 4000", "ch_2 2550", "ch_3 1200", "ch_3 1200", "ch_9 3000"}; // ref amount (one line per settlement)
        Map<String, long[]> mine = new LinkedHashMap<>();                       // ref -> {amount, age}
        for (String o : ours) { String[] p = o.split(" "); mine.put(p[0], new long[]{Long.parseLong(p[1]), Long.parseLong(p[2])}); } // load ours
        Map<String, List<Long>> psp = new LinkedHashMap<>();                    // ref -> amounts settled
        for (String t : theirs) { String[] p = t.split(" "); psp.computeIfAbsent(p[0], k -> new ArrayList<>()).add(Long.parseLong(p[1])); } // load theirs
        long matched = 0;                                                       // cents matched cleanly
        for (Map.Entry<String, long[]> e : mine.entrySet()) {                   // walk our records
            List<Long> s = psp.remove(e.getKey()); long amt = e.getValue()[0], age = e.getValue()[1]; // their lines for this ref
            String verdict;                                                     // the outcome
            if (s == null) verdict = age <= 2 ? "not settled yet (timing, recheck tomorrow)" : "MISSING at PSP after " + age + " days: investigate"; // only ours
            else if (s.size() > 1) verdict = "DUPLICATE settlement x" + s.size() + ": raise with PSP"; // settled twice
            else if (s.get(0) != amt) verdict = "AMOUNT MISMATCH ours " + amt + " vs theirs " + s.get(0); // different amounts
            else { verdict = "matched"; matched += amt; }                       // all good
            System.out.printf("%s: %s%n", e.getKey(), verdict);                 // one line
        }                                                                       // end ours
        for (String ref : psp.keySet()) System.out.printf("%s: UNKNOWN to us, settled %s: find the payment (lost outcome?)%n", ref, psp.get(ref)); // only theirs
        System.out.printf("matched cleanly: %d cents%n", matched);              // the good part
    }                                                                           // end main
}                                                                               // end class
```

```text
ch_1: matched
ch_2: AMOUNT MISMATCH ours 2500 vs theirs 2550
ch_3: DUPLICATE settlement x2: raise with PSP
ch_4: not settled yet (timing, recheck tomorrow)
ch_5: MISSING at PSP after 3 days: investigate
ch_9: UNKNOWN to us, settled [3000]: find the payment (lost outcome?)
matched cleanly: 4000 cents
```

**Dry run:**

| Ref | Ours | Theirs | Verdict |
|---|---|---|---|
| ch_1 | 4000 | 4000 | matched |
| ch_2 | 2500 | 2550 | amount mismatch (a currency conversion or a bug) |
| ch_3 | 1200 | 1200, 1200 | duplicate settlement |
| ch_4 | 990, 1 day old | – | timing: recheck tomorrow |
| ch_5 | 700, 3 days old | – | missing at PSP: investigate |
| ch_9 | – | 3000 | unknown to us: likely a lost outcome (a timeout we never resolved) |

- **Three-way matching:** our ledger ↔ PSP settlement report ↔ bank deposits (the PSP's payout must equal the sum of its settlement lines minus fees and refunds).
- **Cases, not logs:** each break is a ticket with an owner and an age; finance closes the books only when breaks are explained.
- **Fix with entries:** corrections are new ledger transactions (for example "PSP adjustment" to a suspense account), never edits.
- **Automate the boring 99.9%** and alert on break counts or amounts above a threshold; a sudden rise usually means a bug shipped yesterday.

## 13. Deep dive: events and webhooks
> **In one line:** PSP webhooks (and the ones you send merchants) arrive at least once and in any order: verify the signature, deduplicate by event id, apply a change only if it moves the payment forward in its state machine, return 200 quickly, and publish your own events from an outbox so they're never lost or sent for changes that didn't commit.
>
> **Picture:** letters from the bank may arrive twice or in the wrong order; the clerk files each by its number once and never lets an old letter undo a newer one.

Webhooks for one payment arrive out of order and repeated. Forward moves are allowed along `processing → succeeded → refunded` (and `processing → failed`):

```java
import java.util.*;                                                             // maps, sets

public class WebhookHandler {                                                   // dedupe and forward-only
    static Map<String, Integer> rank = Map.of("processing", 1, "succeeded", 2, "failed", 2, "refunded", 3); // how far along each state is

    public static void main(String[] args) {                                    // events in arrival order
        String[] events = {"evt_2 succeeded", "evt_1 processing", "evt_2 succeeded", "evt_3 refunded", "evt_4 failed", "evt_5 refunded"}; // id and new state
        Set<String> seen = new HashSet<>(); String state = "created";           // processed ids; the payment's state
        for (String e : events) {                                               // each delivery
            String[] p = e.split(" "); String action;                           // id, state; what we do
            if (!seen.add(p[0])) action = "duplicate id: return 200, do nothing"; // already handled
            else if (rank.get(p[1]) <= rank.getOrDefault(state, 0)) action = "older or sideways (" + state + " already): ignore"; // would go backwards
            else if (state.equals("failed")) action = "payment already failed: ignore and alert"; // impossible move
            else { action = state + " -> " + p[1]; state = p[1]; }              // move forward
            System.out.printf("%s %-10s %s%n", p[0], p[1], action);            // one delivery
        }                                                                       // end events
        System.out.println("final state: " + state);                            // where we ended
    }                                                                           // end main
}                                                                               // end class
```

```text
evt_2 succeeded  created -> succeeded
evt_1 processing older or sideways (succeeded already): ignore
evt_2 succeeded  duplicate id: return 200, do nothing
evt_3 refunded   succeeded -> refunded
evt_4 failed     older or sideways (refunded already): ignore
evt_5 refunded   older or sideways (refunded already): ignore
final state: refunded
```

- **Verify first:** check the signature (and timestamp, to stop replays) before trusting anything; then deduplicate.
- **Webhooks are hints:** when in doubt, fetch the object from the PSP's API and apply its current state.
- **Retries are long:** Stripe retries live-mode webhooks for up to three days with back-off, so a handler that was down still gets the events, and must cope with them arriving late.
- **The outbox pattern** for our own events: insert the event into an outbox table in the same transaction as the state change; a relay publishes it to Kafka and marks it sent; consumers deduplicate by event id. No event for a rolled-back change, no lost event for a committed one.
- **Merchant webhooks** are signed, retried with back-off, and include an id for deduplication; merchants can also poll.

## 14. Deep dive: money is integers
> **In one line:** store and compute money as whole numbers of the currency's minor unit (cents, paise; yen have none; Bahraini dinar have three digits), never floating point; when splitting, allocate the leftover cents deliberately so the parts always add up to the whole.
>
> **Picture:** count coins, not fractions of coins; when three people split a dollar, someone gets the extra cent, on purpose.

```java
import java.util.*;                                                             // arrays

public class MoneySplit {                                                       // floating point vs minor units
    static long[] split(long total, int[] weights) {                            // largest-remainder allocation
        long sumW = 0; for (int w : weights) sumW += w;                         // total weight
        long[] part = new long[weights.length]; long given = 0;                 // shares and running total
        long[][] rem = new long[weights.length][2];                             // {remainder, index}
        for (int i = 0; i < weights.length; i++) {                              // floor of each exact share
            part[i] = total * weights[i] / sumW; given += part[i];              // whole cents
            rem[i][0] = total * weights[i] % sumW; rem[i][1] = i;               // what was cut off
        }                                                                       // end floors
        Arrays.sort(rem, (a, b) -> a[0] != b[0] ? Long.compare(b[0], a[0]) : Long.compare(a[1], b[1])); // biggest remainders first
        for (int k = 0; k < total - given; k++) part[(int) rem[k][1]]++;        // hand out leftover cents
        return part;                                                            // sums to total exactly
    }                                                                           // end split

    public static void main(String[] args) {                                    // three demonstrations
        double d = 0; for (int i = 0; i < 10; i++) d += 0.10;                   // ten 10-cent items as doubles
        System.out.println("10 x 0.10 as double = " + d + (d == 1.0 ? " (equal)" : " (NOT 1.0)")); // the classic bug
        long c = 0; for (int i = 0; i < 10; i++) c += 10;                       // the same in cents
        System.out.println("10 x 10 cents = " + c + " cents (exact)");          // exact
        System.out.println("$100.00 three ways: " + Arrays.toString(split(10_000, new int[]{1, 1, 1}))); // one gets the extra cent
        System.out.println("$10.01 split 70/30: " + Arrays.toString(split(1_001, new int[]{70, 30}))); // 700.7 and 300.3
        System.out.println("$0.05 four ways: " + Arrays.toString(split(5, new int[]{1, 1, 1, 1}))); // tiny amounts
    }                                                                           // end main
}                                                                               // end class
```

```text
10 x 0.10 as double = 0.9999999999999999 (NOT 1.0)
10 x 10 cents = 100 cents (exact)
$100.00 three ways: [3334, 3333, 3333]
$10.01 split 70/30: [701, 300]
$0.05 four ways: [2, 1, 1, 1]
```

- **Store the currency with every amount** and know its exponent (ISO 4217): USD 2, JPY 0, BHD 3. "1000" means $10.00, ¥1,000 or 1.000 dinar.
- **Rounding rules are policy:** fees computed as percentages need a stated rounding (half up, half even) and a place for the leftover; the ledger must still balance to the cent.
- **Use 64-bit integers** (or a decimal type) and check for overflow in totals; never `float`/`double` for money in Java, JavaScript or SQL.

## 15. Deep dive: refunds, chargebacks, payouts, fraud, security and failures
> **In one line:** refunds and chargebacks are new ledger transactions that move money back (and may claw back from a seller's balance); payouts send sellers their available balance on a schedule after a holding period; fraud checks run before authorisation; card data stays at the PSP; the database is the source of truth, replicated synchronously, and any doubt leads to "processing", never to a guess.
>
> **Picture:** returns are written as new lines in the book, shopkeepers are paid weekly from what's truly theirs, a guard watches for stolen cards at the door, the card numbers stay locked in the bank's safe, and when in doubt the cashier says "please wait" rather than guessing.

- **Refunds:** created with an idempotency key, limited to the captured amount minus earlier refunds (check inside the transaction), posted to the ledger, sent to the PSP, reconciled like charges.
- **Chargebacks (disputes):** the customer's bank reverses the payment and charges a fee; the ledger moves money from the seller's balance (or a platform loss account) back; evidence is submitted through the PSP within the network's deadline.
- **Payouts:** sellers' balances become available after a holding period (to cover refunds and disputes); a scheduled job creates payout transactions with idempotency keys per (seller, period), sends bank transfers, and reconciles the bank's confirmations. Negative balances (refunds after payout) are recovered from future sales.
- **Fraud:** risk scoring before authorisation (velocity per card, device and IP; mismatched countries; models), 3-D Secure challenges for risky payments (shifting liability to the card issuer), limits for new sellers.
- **Security and PCI DSS:** card numbers are entered in the PSP's hosted fields or SDK and turned into tokens, so our servers never see them (a much smaller compliance scope); secrets in a vault; strict access control and audit logs on the ledger; encryption everywhere.
- **Consistency over availability:** payments and ledger live in a strongly consistent database (synchronous replicas, failover without data loss); if it's unavailable, checkout says "try again shortly" rather than taking money it can't record.
- **Multiple PSPs:** routing by country, cost and health with failover; each PSP has its own idempotency keys, settlement files and reconciliation; never fail over a payment whose first attempt is still unknown (it might have succeeded).
- **Audit:** append-only tables, every manual adjustment needs two people (maker and checker), and reports derive from the ledger.

## 16. Common mistakes
> **In one line:** the usual slips are retrying a charge without an idempotency key, treating a timeout as a failure, storing balances as one editable number, using floating point for money, and trusting webhooks to arrive once and in order.
>
> **Picture:** a cashier who swipes the card again whenever the machine is slow, keeps the till total in pencil, and believes every letter arrives in the right order.

1. **Retrying a charge without an idempotency key** (the naive retry in section 9 charged the customer twice).
2. **Treating a timeout as "failed"** and letting the user pay again; an unknown outcome must stay "processing" until it's resolved.
3. **One `balance` column updated in place** instead of an append-only, double-entry ledger; no history, no proof, silent drift.
4. **`double` for money** (ten 10-cent items summed to 0.9999999999999999 in section 14).
5. **Splitting amounts without allocating the leftover cent**, so parts don't add up to the total.
6. **Reusing an idempotency key with different parameters** and expecting a new charge (the PSP returns an error; the client has a bug).
7. **Capturing after the authorisation expired** (Visa card-present: 4 days 18 hours, not 7 days).
8. **Applying webhooks in arrival order**, so a late "processing" event undoes "succeeded".
9. **Publishing events outside the transaction** (an event for a rolled-back payment, or a lost event for a committed one); use an outbox.
10. **No reconciliation**, so duplicate settlements, mismatched amounts and lost outcomes go unnoticed for months.
11. **Card numbers touching your servers or logs**, pulling the whole system into PCI DSS scope.
12. **Failing over to a second PSP while the first attempt is still unknown**, which can charge the customer twice through two providers.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call a payment system designed.
>
> **Picture:** the finance team's month-end checklist.

- [ ] Requirements: pay-ins, refunds, payouts, currencies, PSPs, exactly-once charging, correctness over availability, audit?
- [ ] Estimates: payments per second average and peak, PSP calls with retries, ledger lines and storage over 7 years, money at risk per 0.01% error?
- [ ] API: create payment with an idempotency key, get status, refund, webhooks to merchants, payouts?
- [ ] Data model: payments with states, attempts with PSP references, idempotency records, ledger transactions and lines, accounts, outbox?
- [ ] Idempotency: key scope (per merchant), stored response, conflict on different parameters, in-progress handling, retention?
- [ ] State machine: created → processing → succeeded / failed / requires action; unknown outcomes resolved by status queries?
- [ ] Ledger: double-entry, sums to zero per transaction, append-only, corrections as new entries, balances derived?
- [ ] Authorise and capture: when to capture, expiry windows by network and card presence, partial capture, voids?
- [ ] Reconciliation: daily match against settlement files and bank deposits, break categories, ageing, alerts, suspense account?
- [ ] Events: webhook signature, deduplication, forward-only state, outbox for our own events, merchant webhook retries?
- [ ] Money: minor units, currency exponent, rounding policy, allocation of leftovers, 64-bit integers?
- [ ] Refunds, disputes, payouts, fraud, PCI scope, consistent replicated database, multiple PSPs and audit controls?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How do you make sure a customer is charged exactly once?**
The client sends an idempotency key with "create payment"; we store the key and its response, so retries return the saved result. We pass our own key to the PSP too, so retries of a timed-out call can't create a second charge there either.

**Q2. What do you do when the PSP call times out?**
Treat the outcome as unknown: mark the payment "processing", retry with the same idempotency key or query the PSP's status by our reference, and only then mark it succeeded or failed. Never tell the user it failed and let them pay again.

**Q3. Why a double-entry ledger?**
Every movement debits one account and credits another by the same amount, so each transaction sums to zero. That catches errors at write time, gives a full history, and lets balances be computed and proved rather than trusted.

**Q4. Why not just a balance column?**
Updates in place lose history, can drift under concurrency bugs and can't be audited. Balances should be derived from immutable ledger lines, perhaps cached in a snapshot that's checked against the lines.

**Q5. What is authorise and capture?**
Authorisation reserves the money on the card; capture actually takes it, for example when goods ship. An authorisation expires (with Stripe: usually 7 days online, 2 days for in-person Mastercard, Amex and Discover), so capture before then or authorise again.

**Q6. How do you handle webhooks?**
Verify the signature, deduplicate by event id, apply only state changes that move the payment forward, return 200 quickly and process asynchronously. When in doubt, fetch the current object from the PSP.

**Q7. What is reconciliation?**
Each day, match our ledger against the PSP's settlement report and the bank's deposits by reference. Mismatches (missing on either side, different amounts, duplicates) become cases with owners; fixes are new ledger entries.

**Q8. How do you store money amounts?**
As 64-bit integers in the currency's minor unit, along with the currency code; never floating point. Splits use largest-remainder allocation so parts add up exactly, and rounding rules are written down.

**Q9. How do you send events to other services reliably?**
The outbox pattern: write the event to an outbox table in the same transaction as the state change, and a relay publishes it to Kafka. Consumers deduplicate by event id.

**Q10. How do refunds work?**
A refund is a new request with its own idempotency key, checked against the captured amount minus earlier refunds inside a transaction, posted to the ledger as a reversing transaction, sent to the PSP and reconciled.

**Q11. How do you keep card data safe?**
The card number goes straight from the browser or app to the PSP's hosted fields, and we only store a token. That keeps our servers out of most PCI DSS scope. Add encryption, secret vaults, access control and audit logs.

**Q12. Availability or consistency for payments?**
Consistency. The payments database is strongly consistent with synchronous replicas; if it can't commit, we refuse the payment rather than take money we can't record. We scale by sharding (for example by merchant) and keep the read paths separate.

## 19. Scenario-based questions
> **In one line:** real situations and the fix to reach for.
>
> **Picture:** the payments team's incident log.

1. **Customers on slow networks are charged twice.** The client retries without an idempotency key; add a key to every create call and store responses.
2. **A PSP timeout leaves payments "failed" that actually succeeded.** Timeout treated as failure; mark "processing" and resolve with status queries or a retry using the same key.
3. **The sum of seller balances doesn't match the money in the bank.** Balances edited in place; move to a double-entry ledger and reconcile daily.
4. **Ledger totals are off by a cent here and there.** Floating point or unallocated rounding; minor units and largest-remainder splits.
5. **A payment shows "processing" after it succeeded.** Out-of-order webhook applied; forward-only state changes by rank.
6. **Merchants get two "payment succeeded" webhooks.** At-least-once delivery; include an event id and tell merchants to deduplicate (and dedupe on our side before sending).
7. **Captures fail for orders that shipped after 6 days.** Authorisation expired (Visa card-present 4 days 18 hours, others 2 days in person); capture earlier, re-authorise or use extended authorisation.
8. **The PSP's settlement file has a payment we don't know.** Lost outcome after a timeout; reconciliation finds it; record it or refund it, and fix the timeout handling.
9. **Order service never learns about some payments.** Event published after commit failed; use the transactional outbox.
10. **Card numbers appear in application logs.** Raw card data reached our servers; use hosted fields or the PSP SDK, scrub logs, review PCI scope.
11. **Primary PSP is down during a sale.** No routing; fail new payments over to a second PSP, but never re-send a payment whose first attempt is unknown.
12. **A seller is paid out, then the customer gets a refund.** Holding period too short; hold balances for the refund and dispute window, allow negative balances recovered from future sales.
13. **Fraudsters test stolen cards with $1 payments.** No velocity checks; limit attempts per card, device and IP; risk scoring and 3-D Secure.
14. **Finance wants to fix a wrong entry by editing it.** Ledger must be append-only; post a correcting transaction approved by a second person.

## 20. Practice tasks
> **In one line:** change the programs above and predict the result before running them.
>
> **Picture:** practice charges in a sandbox account.

1. In `Estimate`, change the peak factor from 10 to 20. What's the peak PSP call rate?
2. In `IdempotencyStore`, move the last request from time 90000 to 80000 (under 24 hours). What does it return now?
3. In `PspTimeout`, make the PSP answer on the first try. How many charges are there with and without the key?
4. In `Ledger`, post a second 300-cent refund with legs `seller_payable 300` and `bank_cash -300`. What's bank_cash now, and does the ledger still sum to zero?
5. In `AuthWindow`, change order B to `visa online-customer 120`. Is it still expired?
6. In `Recon`, make ch_5 only 2 days old. What's its verdict now?
7. In `WebhookHandler`, deliver `evt_4 failed` before `evt_2`. What's the final state, and is that right?
8. In `MoneySplit`, split $1.00 by weights 1, 1, 1, 1, 1, 1, 1 (seven ways). Who gets the extra cents?
9. Practice set: `day-17-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the payments team's pocket card.

- Requirements: charge exactly once, never lose money, refunds and payouts, correctness over availability, full audit.
- Estimates: 579 payments/s average, 5,787/s peak, 17,361 PSP calls/s with retries; 40 GB of ledger lines a day, 102 TB over 7 years; 0.01% wrong of $2B/day is $200,000 a day.
- Idempotency: key and stored response; same key returns the same result; different parameters are an error; Stripe keys are up to 255 characters and can be pruned after 24 hours.
- Unknown outcomes: timeouts mean "processing"; resolve with the same key or a status query.
- Ledger: double-entry, every transaction sums to zero, append-only, balances derived.
- Authorise then capture: online windows usually 7 days (Visa merchant-initiated 4 days 18 hours); in person, Visa 4 days 18 hours and others 2 days.
- Reconciliation: daily three-way match; breaks are timing, missing, duplicate, mismatch or unknown.
- Webhooks: verify, dedupe by event id, forward-only state; Stripe retries for up to 3 days; outbox for our events.
- Money: integers in minor units with a currency; largest-remainder splits ($100 three ways = 3334, 3333, 3333).
- Refunds, disputes, payouts with holds, fraud checks, tokens instead of card numbers, consistent database, careful PSP failover.

---

**Next:** [Day 18: design search autocomplete](day-18-search-autocomplete.md): suggesting completions as you type, with tries, top-k ranking, caching and fresh trends, like Google's search box.
