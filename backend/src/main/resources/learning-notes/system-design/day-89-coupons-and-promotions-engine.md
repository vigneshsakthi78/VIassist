# System Design Day 89: Coupons and Promotions Engine, like the offers on Flipkart, Amazon, Swiggy, Zomato or Myntra checkouts (500,000 offer evaluations a second need 20 cores with a category index and 5,000 without; one blockbuster coupon at 15,000 redemptions a second needs 30 SQL counter shards at 2 ms a lock; 8-character codes lose 13,097 codes a day to a 10,000-IP guessing bot, 12 characters lose 0.01; in a seeded run, read-check-write let 1,660 people use a 1,000-use coupon, counting at payment let 1,179 pay with it, a 15-minute hold kept it at exactly 1,000, and greedy offer picking undercharged the discount on 284 of 10,000 carts)

**Goal:**
- Design a service that stores **promotions** (rules like "10% off electronics", "Rs 400 off carts of Rs 3,000 or more", "free shipping above Rs 499"), tells the cart page which ones apply and which **combination** is best, and **redeems** coupons at payment without ever going over a campaign's limit, a user's limit or its budget.
- Know the trade-offs: evaluating offers (read-only, cacheable, huge read rate) against redeeming them (a counted, limited write); counting at apply, at payment, or with a hold that expires; one counter against counter shards with quotas; best combination against greedy; random codes against guessable ones.
- Ready for: "Design a coupon system", "How do you make sure a 1,000-use coupon is used only 1,000 times?", "One use per user under double clicks?", "Which offers do you apply when several match?", "A flash coupon gets 15,000 redemptions a second, now what?", "How long should coupon codes be?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real store, coupon or payment system was involved: rates, sizes, prices and probabilities are assumptions fed to arithmetic or seeded simulations. What I say about real products (Flipkart, Amazon, Swiggy, Zomato, Myntra, Shopify discount codes, Redis, Kafka) is as I know it.
- `CouponEstimates` and `CouponSim` print the same output every run: the same md5 on 6 runs (`5d9bc4e0` and `6d8dbe98`), and the pasted outputs are a 7th.
- `CouponBench` times real Java limit checks on 8 threads; its numbers are ranges over 7 runs (6 before the build plus the one pasted), and every run prints how many coupons each of its 3 rounds accepted against the limit.
- **The simulations (`CouponSim`, seed 89):**
  - **A, limits under concurrency:** a campaign limited to 1,000 redemptions and one per user; 3,000 requests from 2,000 users plus 10% double clicks (the same user twice in a row). 8 workers; each redemption is split into steps (reads, checks, writes) and a seeded scheduler runs one step of a random worker at a time, so the interleavings are ones real threads could produce, and the run is exact. Three strategies.
  - **B, when to count:** 5,000 checkouts over 2 hours for a 1,000-use coupon; 75% pay 1–10 minutes after applying it, 15% have their payment fail, 10% walk away without telling anyone. Four strategies; all see the same customers.
  - **C, which offers to apply:** 10,000 random carts (2–8 items over 4 categories) and 7 promotions in three groups (item offers, cart offers, shipping); at most one per group. Exhaustive best combination against greedy, and the right order of applying discounts against the wrong one.
  - **D, a hot coupon:** 100,000 coupons and 100,000 or 1,000,000 requests, one counter against 16 counter shards with fixed quotas, with and without borrowing between shards.
- **What I changed after a run:**
  - **Part C's cart offer was first "Rs 200 off at Rs 1,000 or more" (C200).** It never won: on every cart that qualified, 15% capped at Rs 300 (P15) gave at least as much, so the "chosen" count for C200 was 0 and the comparison taught nothing. It is now Rs 400 off at Rs 3,000 or more (C400), which wins on big carts (5,799 of them) and loses to P15 on smaller ones.
  - **`CouponBench` first printed only the last round's accepted count.** The LongAdder variant was 3 over the limit in that round, but the other rounds were not shown. It now prints all three rounds, and the numbers below come from those runs. In that first run, `synchronized` did 18.0 million attempts a second, above every one of the 7 runs reported here, so treat its range as rough.
- **What the runs showed:**
  - **Sizing:** 500,000 evaluations a second × 20 candidate promotions × 2 µs = 20 cores; scanning all 5,000 promotions instead = 5,000 cores; all definitions are 10 MB, so every evaluator holds them in memory. One coupon taking 15,000 redemptions a second needs 30 SQL counter shards at 2 ms a lock, 8 at 0.5 ms, or 15% of one Redis key. 1 billion single-use codes are 64 GB (about 128 GB with indexes).
  - **Code length:** against 144 million guesses a day, 8 characters of 32 give away 13,096.72 codes a day, 10 characters 12.79, 12 characters 0.01; a per-account failure limit cuts 8 characters to 4.55.
  - **A:** read-check-write accepted 1,660 redemptions of a 1,000-use coupon, and 109 users used it twice; a conditional UPDATE kept the count at 1,000 but 88 users still used it twice; a unique key on (campaign, user) plus the conditional UPDATE in one transaction: 1,000 and 0.
  - **B:** counting at apply left 242 coupons unused for good (people who walked away kept them); counting at payment let 1,179 pay with a 1,000-use coupon; re-checking at payment held 1,000 but 179 customers lost the coupon at the last step; a hold released on failure or after 15 minutes gave exactly 1,000 and nobody lost it at payment.
  - **C:** the best combination gave Rs 6,743,162 off over 10,000 carts; greedy (biggest single offer first) gave less on 284 carts, Rs 38,719 in total, up to Rs 293 on one cart; computing the cart offer on the price before item discounts gave Rs 12,892 too much on 923 carts.
  - **D:** 16 shards with fixed quotas refused 344 customers while coupons were still left; borrowing 100 at a time from the fullest shard sold all 100,000 with 190 borrows.
  - **Timed:** one `synchronized` counter 10.5–13.4 million attempts a second; `LongAdder` (check the sum, then increment) 27.0–28.1 but 0–6 over the limit per round; an `AtomicLong` CAS loop 44.0–55.9; `getAndIncrement` 69.0–77.5; 16 striped `AtomicLong`s with quotas 245.2–309.4.
- It builds on Day 4 (databases at scale), Day 5 (consistency), Day 12 (rate limiter), Day 17 (payment system), Day 27 (ticket booking and contention), Day 50 (flash sale and hot items) and Day 88 (digital wallet).

---

## 1. The problem
> **In one line:** tell millions of shoppers a second which offers they get, then make sure each limited offer is used exactly as many times as the business allowed, no more, even when thousands redeem at the same instant.
>
> **Picture:** a shop with a board of offers at the door (everybody reads it, nobody changes it) and one cashier with a jar of 1,000 tokens (every customer who uses the offer must take a token, and when the jar is empty the offer is over).

- **What users do:** see offers on product and cart pages ("Rs 400 off with HDFC cards", "Buy 2 get 1"), type a coupon code, see the best price at checkout, pay.
- **What the business does:** creates campaigns with rules, targets (new users, a city, a card), limits (total uses, uses per user, a budget in rupees), dates; watches spend live; pauses a campaign that is being abused.
- **Two very different halves:**
  - **Evaluation:** "which offers apply to this cart and what is the best price?" Read-only, called on every cart view, at very high rates, and it can be slightly stale.
  - **Redemption:** "this order used coupon X." A write against a counter with a hard limit, called once per paid order, which must be exact.
- **What makes it hard:** rules interact (what stacks with what, in which order), a viral coupon makes one counter the hottest row in the company, double clicks and retries try to use a one-time coupon twice, abandoned checkouts hold coupons nobody uses, and bots guess codes.
- **Out of scope today:** pricing and catalog (the price before offers), payments (Day 17), the wallet and cashback balances (Day 88), fraud scoring in depth (Day 57).

## 2. Key definitions
> **In one line:** promotion, campaign, coupon, code, rule, eligibility, stacking, group, priority, redemption, limit, budget, hold, counter shard, quota.
>
> **Picture:** the words on the shop's offers manual.

- **Promotion (offer):** a rule that changes a price: a condition ("cart ≥ Rs 3,000", "category = electronics", "new user") and an action ("Rs 400 off", "10% off, at most Rs 300", "cheapest item free").
- **Automatic offer vs coupon:** an automatic offer applies by itself when the cart matches; a coupon needs the user to give a **code**.
- **Generic code vs unique code:** a generic code (`DIWALI400`) is shared by everyone and limited by counters; a unique code (`K7QX-93TB-MW2P`) is issued to one person and can be used once.
- **Campaign:** the business unit around promotions: dates, targeting, limits, budget, owner.
- **Eligibility:** whether a promotion's conditions hold for this user and cart.
- **Stacking:** whether two promotions can apply together. Usually expressed as **groups** (at most one item offer, one cart offer, one shipping offer) plus exclusions ("not with other coupons").
- **Order of application:** item discounts first, then cart discounts on what is left, then shipping on what is left after that. The order changes the total (section 10).
- **Redemption:** the record that an order used a promotion, with the amount given. Created at payment, undone on cancellation or refund.
- **Limit:** a maximum number of redemptions: total ("first 1,000 orders"), per user ("once per user"), per day.
- **Budget:** a maximum amount of money given away (Rs 10 crore); a limit in rupees, not in uses.
- **Hold (reservation):** a temporary claim on one use, taken when the coupon is applied at checkout and turned into a redemption at payment, or released on failure or when it expires.
- **Counter shard and quota:** one campaign's limit split into several counters (16 × 6,250 = 100,000) so that no single row takes all the writes; a shard that runs out can **borrow** from another.

## 3. Step 1: requirements
> **In one line:** evaluate offers fast and at enormous read rates; redeem exactly within every limit; never let one viral coupon slow the whole checkout.
>
> **Picture:** the shop's rules for the offers board and the token jar.

- **Functional:**
  - Create, edit, schedule, pause promotions and campaigns, with conditions, actions, groups, priorities, limits and budgets.
  - Evaluate a cart: every applicable offer, the best allowed combination, and the final price with a line-by-line breakdown.
  - Apply a code at checkout: validate it, reserve one use, show the price.
  - Redeem at payment; release on payment failure, cancellation or expiry; give back on refund (if the campaign allows it).
  - Generate millions of unique single-use codes for a campaign; look up a code.
  - Live spend and usage per campaign; stop a campaign when its budget runs out.
- **Non-functional:**
  - **Evaluation:** 500,000 evaluations a second at a sale peak (assumed), p99 under about 20 ms, because it sits on every cart and product page. A definition change may take a few seconds to reach all evaluators.
  - **Redemption:** exact. Never above the total, per-user or budget limit, even under double clicks, retries and races; 50,000 coupon checkouts a second at peak (assumed), with one campaign taking 30% of them.
  - **Fair to customers:** a customer who was shown a discount at checkout and paid within the allowed time gets it.
  - **Abuse resistance:** codes that can't be guessed, rate limits on code attempts, limits per account, device and card.
  - **Auditability:** every rupee of discount is traceable to an order, a promotion and a version of its rules.

## 4. Step 2: estimates
> **In one line:** evaluation is CPU and must be indexed; redemption is one hot counter and must be split; codes must be long enough that guessing is useless.
>
> **Picture:** the shop's staffing and security plan.

```java
public class CouponEstimates {                                                  // System Design Day 89: sizing a coupons and promotions engine (all inputs are assumptions)
    static void line(String what, String value) { System.out.printf("%-68s %s%n", what, value); }
    public static void main(String[] args) {
        long evalsPerSec = 500_000, checkoutsPerSec = 50_000, active = 5_000, candidates = 20; double usPerRule = 2.0;
        System.out.println("== Evaluation (cart and checkout pages ask: which offers apply, which is best?) ==");
        line("evaluations a second at the sale peak (assumed)", String.format("%,d", evalsPerSec));
        line(String.format("active promotions; candidates left after indexing by category/segment"), String.format("%,d; %d", active, candidates));
        double cores = evalsPerSec * candidates * usPerRule / 1e6;
        line(String.format("CPU: %,d x %d candidates x %.0f us each", evalsPerSec, candidates, usPerRule), String.format("%.0f cores (x2 headroom: %.0f)", cores, 2 * cores));
        line(String.format("without the index: %,d x %,d promotions x %.0f us", evalsPerSec, active, usPerRule), String.format("%,.0f cores", evalsPerSec * active * usPerRule / 1e6));
        line(String.format("promotion definitions in memory: %,d x 2 KB", active), String.format("%.0f MB per evaluator (fits in every node)", active * 2e3 / 1e6));
        System.out.println("\n== Redemption (at payment: the counted, limited step) ==");
        line("checkouts with a coupon a second at the peak (assumed)", String.format("%,d", checkoutsPerSec));
        long hot = checkoutsPerSec * 30 / 100;
        line("one blockbuster campaign takes 30% of them", String.format("%,d redemptions/s on one counter", hot));
        for (double ms : new double[]{2.0, 0.5}) {
            double perRow = 1000 / ms;
            line(String.format("one SQL row, lock held %.1f ms per conditional update", ms), String.format("%,.0f/s max -> %,.0f counter shards needed", perRow, Math.ceil(hot / perRow)));
        }
        line("one Redis key (single-threaded, ~100,000 simple ops/s, assumed)", String.format("%.0f%% of one key's capacity", 100.0 * hot / 100_000));
        System.out.println("\n== Unique single-use codes ==");
        long codes = 1_000_000_000L; int rowBytes = 64;
        line(String.format("%,d codes x %d B (code, campaign, status, user, time)", codes, rowBytes), String.format("%.0f GB, about %.0f GB with indexes", codes * rowBytes / 1e9, codes * rowBytes * 2 / 1e9));
        System.out.println("\n== Guessing codes (the code space against an attacker) ==");
        long valid = 100_000_000L; double guessesPerDay = 10_000.0 * 10 * 60 * 24;   // 10,000 IPs x 10 guesses a minute each
        line("attacker: 10,000 IPs x 10 guesses a minute (per-IP limit)", String.format("%,.0f guesses a day", guessesPerDay));
        for (int len : new int[]{8, 10, 12}) {
            double space = Math.pow(32, len), p = valid / space;
            line(String.format("%d characters of 32 (%.1e codes), %,d unredeemed", len, space, valid), String.format("1 in %,.0f guesses wins -> %,.2f codes found a day", 1 / p, guessesPerDay * p));
        }
        double perAccount = 10_000.0 * 5;                                       // 10,000 accounts x 5 failed attempts a day
        line("per-account limit instead: 10,000 accounts x 5 failures a day", String.format("%,.0f guesses -> %.2f codes a day at 8 characters", perAccount, perAccount * valid / Math.pow(32, 8)));
        System.out.println("\n== Budget ==");
        double budget = 100_000_000, avg = 100;                                 // rupees
        line(String.format("campaign budget Rs %,.0f, average discount Rs %.0f", budget, avg), String.format("%,.0f redemptions", budget / avg));
        line("1% over-redemption from a racy counter", String.format("Rs %,.0f given away", budget / 100));
    }
}
```

Real output (JDK 21):

```text
== Evaluation (cart and checkout pages ask: which offers apply, which is best?) ==
evaluations a second at the sale peak (assumed)                      500,000
active promotions; candidates left after indexing by category/segment 5,000; 20
CPU: 500,000 x 20 candidates x 2 us each                             20 cores (x2 headroom: 40)
without the index: 500,000 x 5,000 promotions x 2 us                 5,000 cores
promotion definitions in memory: 5,000 x 2 KB                        10 MB per evaluator (fits in every node)

== Redemption (at payment: the counted, limited step) ==
checkouts with a coupon a second at the peak (assumed)               50,000
one blockbuster campaign takes 30% of them                           15,000 redemptions/s on one counter
one SQL row, lock held 2.0 ms per conditional update                 500/s max -> 30 counter shards needed
one SQL row, lock held 0.5 ms per conditional update                 2,000/s max -> 8 counter shards needed
one Redis key (single-threaded, ~100,000 simple ops/s, assumed)      15% of one key's capacity

== Unique single-use codes ==
1,000,000,000 codes x 64 B (code, campaign, status, user, time)      64 GB, about 128 GB with indexes

== Guessing codes (the code space against an attacker) ==
attacker: 10,000 IPs x 10 guesses a minute (per-IP limit)            144,000,000 guesses a day
8 characters of 32 (1.1e+12 codes), 100,000,000 unredeemed           1 in 10,995 guesses wins -> 13,096.72 codes found a day
10 characters of 32 (1.1e+15 codes), 100,000,000 unredeemed          1 in 11,258,999 guesses wins -> 12.79 codes found a day
12 characters of 32 (1.2e+18 codes), 100,000,000 unredeemed          1 in 11,529,215,046 guesses wins -> 0.01 codes found a day
per-account limit instead: 10,000 accounts x 5 failures a day        50,000 guesses -> 4.55 codes a day at 8 characters

== Budget ==
campaign budget Rs 100,000,000, average discount Rs 100              1,000,000 redemptions
1% over-redemption from a racy counter                               Rs 1,000,000 given away
```

- **Index or die:** checking every one of 5,000 active promotions on every evaluation would need 5,000 cores; indexing them by category, segment and channel leaves about 20 candidates and 20 cores. The index is the design.
- **Definitions are tiny:** 10 MB fits in every evaluator's memory, so evaluation never calls a database. Changes arrive by a change stream and the evaluator swaps in a new version.
- **The hot counter decides the redemption design:** one SQL row with a 2 ms lock (a transaction that also writes the redemption and the order link) can take only about 500 updates a second; a blockbuster coupon at 15,000 a second needs 30 shards of its counter, or a store with sub-millisecond atomic increments (one Redis key, single-threaded, about 100,000 simple ops a second as I know it; here 15% of that).
- **Codes:** at 32 symbols, each character adds 5 bits. With 100 million unredeemed codes out there, a bot with 10,000 IPs at 10 guesses a minute each finds 13,097 valid codes a day at 8 characters, 12.79 at 10, 0.01 at 12. A limit on failed attempts per account (5 a day) is a stronger lever than the per-IP limit, because accounts cost the attacker more than IPs.
- **Budget:** at Rs 100 average discount, Rs 10 crore is 1,000,000 redemptions; a racy counter that overshoots by just 1% gives away Rs 10 lakh.

## 5. Step 3: the API
> **In one line:** a read API for evaluation, a write API for holds and redemptions keyed by the order, and an admin API for campaigns.
>
> **Picture:** the offers board, the cashier's window and the manager's office.

- `POST /v1/offers/evaluate` with `{"userId": "u_1", "cart": [{"sku": "s_9", "category": "electronics", "price": 249900, "qty": 1}, ...], "codes": ["DIWALI400"], "channel": "app"}` → `200 {"applicable": [...], "best": {"promotions": ["E10", "C400", "SHIP"], "lines": [...], "discount": 69900, "total": 214900}, "rulesVersion": 1842}`. Read-only, no counters touched; it may say "likely available" for a limited coupon from a cached count.
- `POST /v1/coupons/holds` with header `Idempotency-Key: <checkoutId>` and `{"userId": "u_1", "code": "DIWALI400", "orderDraftId": "o_77", "amount": 40000}` → `201 {"holdId": "h_5", "expiresAt": "...+15 min"}`, or `409 limit_reached`, `409 already_used`, `422 not_eligible`.
- `POST /v1/redemptions` with `{"holdId": "h_5", "orderId": "o_77"}` → `201` (called by checkout when payment succeeds; idempotent by `orderId`).
- `DELETE /v1/coupons/holds/{holdId}` on payment failure or cart change; `POST /v1/redemptions/{id}/reverse` on cancellation or refund.
- **Admin:** `POST /v1/campaigns`, `PUT /v1/promotions/{id}` (new version), `POST /v1/campaigns/{id}/codes:generate {"count": 1000000}` (asynchronous job), `POST /v1/campaigns/{id}:pause`.
- **Amounts in paise** (integer minor units), never floating point.
- **Events:** `HoldCreated`, `RedemptionCreated`, `RedemptionReversed` on a log for spend dashboards, budget enforcement, finance and fraud models.

## 6. Step 4: the data model
> **In one line:** versioned promotion definitions (read everywhere), counters per campaign (written hot), redemptions with unique keys (the truth), holds with expiry, and a big table of codes.
>
> **Picture:** the offers manual, the token jars, the receipt book and the drawer of printed vouchers.

- **`promotion(id, version, campaign_id, type, conditions JSON, action JSON, group, priority, exclusive, starts_at, ends_at, status)`**: every edit is a new version; redemptions record the version they used.
- **`campaign(id, name, total_limit, per_user_limit, budget_paise, spent_paise, status, owner)`**.
- **`campaign_counter(campaign_id, shard, used, quota)`**, primary key `(campaign_id, shard)`: the counted part; 1 shard for normal campaigns, 16–64 for hot ones.
- **`redemption(id, campaign_id, user_id, order_id, amount_paise, rules_version, status, created_at)`** with **`UNIQUE(order_id, campaign_id)`** (an order uses a campaign once; makes retries safe) and, for once-per-user campaigns, **`UNIQUE(campaign_id, user_id)`** (or a separate `user_usage(campaign_id, user_id, count)` row updated with `WHERE count < per_user_limit` for limits above 1).
- **`hold(id, campaign_id, shard, user_id, order_draft_id, expires_at, status)`**, indexed on `expires_at` for the sweeper.
- **`code(code PK, campaign_id, status, user_id, redeemed_order_id, redeemed_at)`**: 1 billion rows, 64 bytes each, sharded by `code`; `UPDATE code SET status = 'used', ... WHERE code = ? AND status = 'issued'` redeems it once.
- **Where the rows live:** redemption, hold and counter rows for one campaign on the same database (sharded by campaign), so a redemption is one local transaction. A campaign too hot for one database spreads its counter shards over several and keeps each hold on its shard's database.

## 7. Step 5: the high-level design
> **In one line:** a stateless evaluation tier that holds every promotion in memory and never writes, and a small redemption service that owns the counters and turns holds into redemptions inside one transaction each.
>
> **Picture:** many copies of the offers board, one at each aisle, and a few cashiers with the token jars.

```text
 admin UI ─► promotion service ─► promotion DB (versions) ─► change stream ─► evaluators (all rules in memory, indexed)
                                                                                ▲
 cart / product pages ─────────────────────── POST /offers/evaluate ────────────┘   (read-only, 20+ cores, any replica)

 checkout ─► redemption service ─► counters + holds + redemptions (SQL, sharded by campaign; hot campaigns: counter shards)
     │          │ apply code: eligibility (from the evaluator), per-user check, take a hold (conditional UPDATE)
     │          │ payment ok:  hold -> redemption (one local txn, unique keys)
     │          │ payment fail / timeout: release the hold; sweeper expires old holds
     └─► payment (Day 17)          └─► events (Kafka) ─► spend dashboards, budget guard, finance, fraud
```

1. **Definitions:** admins write versioned promotions; a change stream pushes them to every evaluator, which rebuilds its index (category → promotions, segment → promotions, code → promotion) and swaps it in atomically. Evaluators are stateless and scale with traffic.
2. **Evaluation:** take the cart, look up candidates in the index, check conditions, compute each candidate's value, search the allowed combinations for the best (section 10), and return the breakdown with the rules version.
3. **Apply a code at checkout:** the redemption service checks the per-user limit and takes a **hold** on one use with a conditional update on the campaign counter (`used + held < limit`), in one transaction with the hold row.
4. **Payment succeeds:** the hold becomes a redemption in one local transaction (the unique keys reject duplicates); the order stores the discount and the rules version.
5. **Payment fails or the customer leaves:** checkout deletes the hold; a sweeper releases holds past `expires_at`.
6. **Budget:** spend is added at redemption; when a campaign is near its budget, the budget itself becomes the limit (convert the remaining rupees to a remaining count at the maximum discount, and check it like a count).
7. **Hot campaigns:** split the counter into shards with quotas and borrowing (section 11), or move the count to an in-memory atomic store with the database as the record.

- **Why separate evaluation from redemption:** evaluation is 10–100 times more frequent, can be stale and must be fast; redemption is exact and small. Putting counters in the evaluation path would make every cart view a write to the hottest row.

## 8. Deep dive: limits under concurrency
> **In one line:** a total limit needs the check and the increment in one atomic step; a per-user limit needs a unique key; both must commit together, or one of them leaks.
>
> **Picture:** two cashiers both look into the jar, both see one token left, both promise it to a customer.

```java
import java.util.*;

public class CouponSim {                                                        // System Design Day 89: seeded simulations of a coupons and promotions engine
    // ---------------- A. limits under concurrent workers (interleaved steps, one at a time) ----------------
    static final int LIMIT_A = 1_000;
    static String partA(int strategy, long seed) {
        Random r = new Random(seed); List<Integer> reqs = new ArrayList<>();
        for (int i = 0; i < 3_000; i++) { int u = r.nextInt(2_000); reqs.add(u); if (r.nextInt(10) == 0) reqs.add(u); }   // 10% double clicks: the same user twice in a row
        int[] count = {0}; Map<Integer, Integer> redeemed = new HashMap<>(); int accepted = 0, refusedLimit = 0, refusedUser = 0, next = 0;
        int W = 8; int[] req = new int[W], step = new int[W], seenCount = new int[W], seenUser = new int[W]; boolean[] busy = new boolean[W], ok = new boolean[W];
        Random sch = new Random(seed + 1);
        while (true) {
            boolean any = false; for (int w = 0; w < W; w++) { if (!busy[w] && next < reqs.size()) { req[w] = reqs.get(next++); step[w] = 0; busy[w] = true; } any |= busy[w]; }
            if (!any) break;
            int w; do w = sch.nextInt(W); while (!busy[w]);
            int u = req[w];
            switch (strategy) {
                case 0 -> {                                                     // read count, read user row, check both, write count + 1, insert user row
                    switch (step[w]++) {
                        case 0 -> seenCount[w] = count[0];
                        case 1 -> seenUser[w] = redeemed.getOrDefault(u, 0);
                        case 2 -> { ok[w] = seenCount[w] < LIMIT_A && seenUser[w] == 0; if (!ok[w]) { if (seenUser[w] > 0) refusedUser++; else refusedLimit++; busy[w] = false; } else count[0] = seenCount[w] + 1; }
                        default -> { redeemed.merge(u, 1, Integer::sum); accepted++; busy[w] = false; }
                    }
                }
                case 1 -> {                                                     // read user row, check, conditional UPDATE count = count + 1 WHERE count < limit, insert user row
                    switch (step[w]++) {
                        case 0 -> seenUser[w] = redeemed.getOrDefault(u, 0);
                        case 1 -> { if (seenUser[w] > 0) { refusedUser++; busy[w] = false; } }
                        case 2 -> { if (count[0] < LIMIT_A) count[0]++; else { refusedLimit++; busy[w] = false; } }
                        default -> { redeemed.merge(u, 1, Integer::sum); accepted++; busy[w] = false; }
                    }
                }
                default -> {                                                    // one transaction: INSERT (campaign, user) with a unique key, then the conditional UPDATE; either fails -> roll back both
                    if (redeemed.containsKey(u)) refusedUser++;
                    else if (count[0] >= LIMIT_A) refusedLimit++;
                    else { count[0]++; redeemed.put(u, 1); accepted++; }
                    busy[w] = false;
                }
            }
        }
        int twice = 0; for (int v : redeemed.values()) if (v > 1) twice++;
        return String.format("accepted %,5d (limit %,d: %+d), counter %,5d, users redeeming twice %3d, refused: limit %,d, already used %,d",
            accepted, LIMIT_A, accepted - LIMIT_A, count[0], twice, refusedLimit, refusedUser);
    }

    // ---------------- B. when to count: at apply, at payment, or a hold that expires ----------------
    static String partB(int strategy, long seed) {
        Random r = new Random(seed); int N = 5_000, LIMIT = 1_000, TTL = 900;
        double[] at = new double[N]; int[] outcome = new int[N]; double[] done = new double[N];   // outcome 0 paid, 1 payment failed, 2 walked away silently
        for (int i = 0; i < N; i++) { at[i] = r.nextDouble() * 7_200; double x = r.nextDouble(); outcome[i] = x < 0.75 ? 0 : x < 0.90 ? 1 : 2; done[i] = at[i] + 60 + r.nextDouble() * 540; }
        Integer[] order = new Integer[N]; for (int i = 0; i < N; i++) order[i] = i; Arrays.sort(order, Comparator.comparingDouble(i -> at[i]));
        PriorityQueue<double[]> ev = new PriorityQueue<>(Comparator.comparingDouble((double[] e) -> e[0]).thenComparingDouble(e -> e[1]));   // {time, kind 0 apply / 1 outcome / 2 hold expiry, attempt}
        for (int i : order) ev.add(new double[]{at[i], 0, i});
        int counted = 0, paid = 0, holds = 0, applied = 0, refused = 0, refusedAtPay = 0; boolean[] has = new boolean[N], held = new boolean[N];
        while (!ev.isEmpty()) {
            double[] e = ev.poll(); int i = (int) e[2];
            if (e[1] == 0) {
                boolean ok = switch (strategy) { case 0 -> counted < LIMIT; case 1, 2 -> paid < LIMIT; default -> paid + holds < LIMIT; };
                if (!ok) { refused++; continue; }
                applied++; has[i] = true;
                if (strategy == 0) counted++;
                if (strategy == 3) { held[i] = true; holds++; ev.add(new double[]{at[i] + TTL, 2, i}); }
                if (outcome[i] != 2) ev.add(new double[]{done[i], 1, i});
            } else if (e[1] == 1) {
                if (outcome[i] == 1) { if (held[i]) { held[i] = false; holds--; } continue; }                  // payment failed: release the hold
                if (strategy == 2 && paid >= LIMIT) { refusedAtPay++; continue; }                              // re-checked at payment: the customer loses the coupon at the last step
                if (strategy == 3) { if (!held[i]) { refusedAtPay++; continue; } held[i] = false; holds--; }    // paid after the hold expired: no coupon
                paid++;
            } else if (held[i]) { held[i] = false; holds--; }                                                  // the hold expired
        }
        return String.format("applied %,5d, refused at apply %,5d, paid with the coupon %,5d (%+d vs limit), lost at payment %3d, budget left %,4d",
            applied, refused, paid, paid - LIMIT, refusedAtPay, Math.max(0, LIMIT - paid));
    }

    // ---------------- C. choosing the best combination of promotions ----------------
    static final String[] CAT = {"electronics", "fashion", "grocery", "books"};
    record Item(int cat, int price) {}
    static final String[] PROMO = {"E10", "F3", "G50", "C400", "P15", "NEW100", "SHIP"};
    static final int[] GROUP = {0, 0, 0, 1, 1, 1, 2};                            // at most one promotion from each group: item, cart, shipping
    static int itemDiscount(int p, List<Item> cart) {
        switch (p) {
            case 0: { int s = 0; for (Item it : cart) if (it.cat == 0) s += it.price / 10; return s; }                          // 10% off electronics items
            case 1: { List<Integer> f = new ArrayList<>(); for (Item it : cart) if (it.cat == 1) f.add(it.price);               // fashion: buy 2, get the cheapest of each 3 free
                      f.sort(Comparator.reverseOrder()); int s = 0; for (int i = 2; i < f.size(); i += 3) s += f.get(i); return s; }
            case 2: { int g = 0; for (Item it : cart) if (it.cat == 2) g += it.price; return g >= 300 ? 50 : 0; }                // Rs 50 off groceries of Rs 300 or more
            default: return 0;
        }
    }
    static int cartDiscount(int p, int sub, boolean newUser) {                   // sub = subtotal after item discounts
        switch (p) { case 3: return sub >= 3_000 ? 400 : 0; case 4: return Math.min(300, sub * 15 / 100); case 5: return newUser ? 100 : 0; default: return 0; }
    }
    /** total discount of a set of promotions (one per group): item discounts first, then the cart discount on what's left, then shipping */
    static int value(int[] chosen, List<Item> cart, boolean newUser, boolean wrongOrder) {
        int gross = 0; for (Item it : cart) gross += it.price;
        int item = 0, cartD = 0, ship = 0;
        for (int p : chosen) if (p >= 0 && GROUP[p] == 0) item = itemDiscount(p, cart);
        int sub = gross - item;
        for (int p : chosen) if (p >= 0 && GROUP[p] == 1) cartD = cartDiscount(p, wrongOrder ? gross : sub, newUser);
        for (int p : chosen) if (p == 6) ship = sub - cartD >= 499 ? 49 : 0;
        return item + cartD + ship;
    }
    static String partC(long seed) {
        Random r = new Random(seed); int carts = 10_000, worse = 0, wrongMore = 0; long loss = 0, maxLoss = 0, extra = 0, bestSum = 0;
        int[] pick = new int[PROMO.length];
        for (int c = 0; c < carts; c++) {
            List<Item> cart = new ArrayList<>(); int n = 2 + r.nextInt(7);
            for (int i = 0; i < n; i++) { int cat = r.nextInt(4); int price = switch (cat) { case 0 -> 500 + r.nextInt(3_000); case 1 -> 200 + r.nextInt(1_200); case 2 -> 20 + r.nextInt(200); default -> 100 + r.nextInt(500); }; cart.add(new Item(cat, price)); }
            boolean nu = r.nextInt(5) == 0;
            int best = -1; int[] bestSet = null;                                 // exhaustive: none or one from each group
            for (int a = -1; a < 3; a++) for (int b = -1; b < 3; b++) for (int s = -1; s < 1; s++) {
                int[] set = {a, b < 0 ? -1 : 3 + b, s < 0 ? -1 : 6}; int v = value(set, cart, nu, false);
                if (v > best) { best = v; bestSet = set; }
            }
            Integer[] ord = {0, 1, 2, 3, 4, 5, 6};                               // greedy: the biggest single discount first, then the next biggest that fits a free group
            int[] alone = new int[7]; for (int p = 0; p < 7; p++) alone[p] = value(new int[]{p}, cart, nu, false);
            Arrays.sort(ord, (x, y) -> alone[y] - alone[x]);
            int[] g = {-1, -1, -1};
            for (int p : ord) if (g[GROUP[p]] < 0) { int[] t = g.clone(); t[GROUP[p]] = p; if (value(t, cart, nu, false) > value(g, cart, nu, false)) g = t; }
            int gv = value(g, cart, nu, false);
            if (gv < best) { worse++; loss += best - gv; maxLoss = Math.max(maxLoss, best - gv); }
            int wv = value(bestSet, cart, nu, true); if (wv > best) { wrongMore++; extra += wv - best; }
            bestSum += best; for (int p : bestSet) if (p >= 0) pick[p]++;
        }
        StringBuilder sb = new StringBuilder(String.format("  10,000 carts: best combination gives Rs %,d off in total (Rs %.1f a cart); chosen: ", bestSum, bestSum / 10_000.0));
        for (int p = 0; p < 7; p++) sb.append(PROMO[p]).append(' ').append(String.format("%,d", pick[p])).append(p < 6 ? ", " : "");
        sb.append(String.format("%n  greedy (biggest single offer first): worse on %,d carts, Rs %,d less in total, at most Rs %,d on one cart", worse, loss, maxLoss));
        sb.append(String.format("%n  cart offer computed on the price before item discounts (wrong order): more off on %,d carts, Rs %,d given away", wrongMore, extra));
        return sb.toString();
    }

    // ---------------- D. one hot counter, or 16 shards with quotas ----------------
    static String partD(long seed, int requests) {
        Random r = new Random(seed); int LIMIT = 100_000, S = 16; int[] reqPerShard = new int[S]; int[] shardOf = new int[requests];
        for (int i = 0; i < requests; i++) { shardOf[i] = r.nextInt(S); reqPerShard[shardOf[i]]++; }
        int one = Math.min(requests, LIMIT);
        int[] left = new int[S]; for (int s = 0; s < S; s++) left[s] = LIMIT / S;
        int noBorrow = 0; for (int i = 0; i < requests; i++) if (left[shardOf[i]] > 0) { left[shardOf[i]]--; noBorrow++; }
        for (int s = 0; s < S; s++) left[s] = LIMIT / S;
        int withBorrow = 0, borrows = 0;
        for (int i = 0; i < requests; i++) {
            int s = shardOf[i];
            if (left[s] == 0) { int d = 0; for (int k = 1; k < S; k++) if (left[k] > left[d] || d == s) d = k; if (d != s && left[d] > 0) { int take = Math.min(100, left[d]); left[d] -= take; left[s] += take; borrows++; } }
            if (left[s] > 0) { left[s]--; withBorrow++; }
        }
        int max = 0; for (int v : reqPerShard) max = Math.max(max, v);
        return String.format("  %,d requests for %,d coupons: one counter %,d redeemed (all %,d requests on one key); 16 shards: %,d without borrowing (%,d refused while coupons were left), %,d with borrowing (%,d borrows); busiest shard %,d requests (%.2fx the mean)",
            requests, LIMIT, one, requests, noBorrow, Math.min(requests, LIMIT) - noBorrow, withBorrow, borrows, max, max / (requests / 16.0));
    }

    public static void main(String[] args) {
        System.out.println("A. a campaign limited to 1,000 redemptions, one per user; 3,000+ requests (10% double clicks) on 8 interleaved workers");
        String[] names = {"read-check-write for both limits", "conditional UPDATE for the count, read-check-insert for the user", "unique (campaign, user) + conditional UPDATE in one txn"};
        for (int s = 0; s < 3; s++) System.out.printf("  %-66s %s%n", names[s], partA(s, 89));
        System.out.println("B. 5,000 checkouts over 2 hours for 1,000 coupons; 75% pay 1-10 min later, 15% fail, 10% walk away silently");
        String[] nb = {"count at apply, never give back", "check at apply, count at payment", "check at apply, check again at payment", "hold at apply, release on failure or after 15 min"};
        for (int s = 0; s < 4; s++) System.out.printf("  %-50s %s%n", nb[s], partB(s, 89));
        System.out.println("C. best combination of promotions (at most one item offer, one cart offer, free shipping)");
        System.out.println(partC(89));
        System.out.println("D. counter shards for a flash coupon (requests hashed to 16 shards, quota 6,250 each, borrow 100 at a time from the fullest)");
        System.out.println(partD(89, 100_000)); System.out.println(partD(90, 1_000_000));
    }
}
```

Real output (JDK 21):

```text
A. a campaign limited to 1,000 redemptions, one per user; 3,000+ requests (10% double clicks) on 8 interleaved workers
  read-check-write for both limits                                   accepted 1,660 (limit 1,000: +660), counter   519, users redeeming twice 109, refused: limit 0, already used 1,677
  conditional UPDATE for the count, read-check-insert for the user   accepted 1,000 (limit 1,000: +0), counter 1,000, users redeeming twice  88, refused: limit 1,075, already used 1,262
  unique (campaign, user) + conditional UPDATE in one txn            accepted 1,000 (limit 1,000: +0), counter 1,000, users redeeming twice   0, refused: limit 895, already used 1,442
B. 5,000 checkouts over 2 hours for 1,000 coupons; 75% pay 1-10 min later, 15% fail, 10% walk away silently
  count at apply, never give back                    applied 1,000, refused at apply 4,000, paid with the coupon   758 (-242 vs limit), lost at payment   0, budget left  242
  check at apply, count at payment                   applied 1,562, refused at apply 3,438, paid with the coupon 1,179 (+179 vs limit), lost at payment   0, budget left    0
  check at apply, check again at payment             applied 1,562, refused at apply 3,438, paid with the coupon 1,000 (+0 vs limit), lost at payment 179, budget left    0
  hold at apply, release on failure or after 15 min  applied 1,332, refused at apply 3,668, paid with the coupon 1,000 (+0 vs limit), lost at payment   0, budget left    0
C. best combination of promotions (at most one item offer, one cart offer, free shipping)
  10,000 carts: best combination gives Rs 6,743,162 off in total (Rs 674.3 a cart); chosen: E10 6,576, F3 1,084, G50 406, C400 5,799, P15 4,117, NEW100 84, SHIP 9,633
  greedy (biggest single offer first): worse on 284 carts, Rs 38,719 less in total, at most Rs 293 on one cart
  cart offer computed on the price before item discounts (wrong order): more off on 923 carts, Rs 12,892 given away
D. counter shards for a flash coupon (requests hashed to 16 shards, quota 6,250 each, borrow 100 at a time from the fullest)
  100,000 requests for 100,000 coupons: one counter 100,000 redeemed (all 100,000 requests on one key); 16 shards: 99,656 without borrowing (344 refused while coupons were left), 100,000 with borrowing (190 borrows); busiest shard 6,358 requests (1.02x the mean)
  1,000,000 requests for 100,000 coupons: one counter 100,000 redeemed (all 1,000,000 requests on one key); 16 shards: 100,000 without borrowing (0 refused while coupons were left), 100,000 with borrowing (226 borrows); busiest shard 62,762 requests (1.00x the mean)
```

- **Read-check-write (part A, first line):** each worker reads the counter, checks it, and writes `seen + 1`. Two workers that read the same value both write the same next value, so the counter says 519 while 1,660 redemptions were accepted, 660 over the limit, and 109 users redeemed twice (their double clicks both saw "not used yet"). The counter is not just over the limit, it is **wrong**, so nothing that reads it later can catch the mistake.
- **Conditional UPDATE for the count:** `UPDATE campaign_counter SET used = used + 1 WHERE campaign_id = ? AND used < 1000`, then check that one row changed. The database does the check and the write atomically, so the total is exactly 1,000. But the per-user check was still a read, then a later insert: 88 users got in twice through double clicks, and each of their second uses took a slot from someone else.
- **Unique key plus conditional UPDATE in one transaction:** `INSERT INTO redemption (campaign_id, user_id, ...)` with `UNIQUE(campaign_id, user_id)`, then the conditional UPDATE; if either fails, roll back both. The database's unique index is the per-user check, and it can't race: 1,000 accepted, 0 users twice.
- **The in-memory twin** is section 12: `synchronized`, a CAS loop or `getAndIncrement` on one counter.
- **Limits above one per user** ("3 times per user"): a `user_usage` row with `UPDATE ... SET count = count + 1 WHERE count < 3`, in the same transaction.

## 9. Deep dive: when to count, and holds
> **In one line:** count when the coupon is applied and walk-aways waste coupons; count at payment and you go over; re-check at payment and you go back on a promise; a hold that is released on failure or after a timeout gets all three right.
>
> **Picture:** the cashier puts a token aside with your name on it while you pay, and puts it back in the jar if you leave.

- **Count at apply, never give back (part B):** exactly 1,000 coupons applied, but 242 of those customers never paid (failed payments and walk-aways), so the campaign ended with 242 coupons unused that nobody else could have.
- **Check at apply, count at payment:** applies stop only when 1,000 have *paid*; by then 562 more had applied and were in the middle of paying, and 1,179 paid with the coupon: 179 over the limit (and over the budget).
- **Check again at payment:** stays at exactly 1,000, but 179 customers saw the discount at checkout and lost it at the payment step. That is the worst experience of all, and in many places a pricing promise you have to honour.
- **Hold, released on failure or after 15 minutes:** a hold counts against the limit (`used + held < limit`); a failed payment releases it at once; a walk-away's hold expires after 15 minutes. Exactly 1,000 paid, nobody lost the coupon at payment, and only 1,332 applied (it stops new applies while held coupons are pending).
- **Choosing the timeout:** longer than almost every real payment (here payments take 1–10 minutes and the hold lasts 15), short enough that walk-aways return quickly. A payment that finishes after its hold expired is the hard case: honour it if the counter still has room, otherwise honour it anyway and count the overshoot (rare and small), or refund the difference by policy; decide it up front.
- **Holds need a sweeper** (a job that releases expired holds by `expires_at`) or a store with expiring keys; without one, holds leak like the "count at apply" line.

## 10. Deep dive: choosing the best combination of offers
> **In one line:** apply item discounts, then cart discounts on what is left, then shipping; search the allowed combinations instead of taking the biggest offer first, because offers interact.
>
> **Picture:** a customer with three vouchers who wants to know which ones to hand over and in which order.

- **The promotions in part C:** item offers E10 (10% off electronics), F3 (fashion: the cheapest of every three items free), G50 (Rs 50 off groceries of Rs 300 or more); cart offers C400 (Rs 400 off at Rs 3,000 or more), P15 (15% off, at most Rs 300), NEW100 (Rs 100 off for new users); SHIP (Rs 49 shipping free when the cart after discounts is Rs 499 or more). At most one per group.
- **Best combination:** with groups this small, try every combination (4 × 4 × 2 = 32) and keep the biggest discount. Over 10,000 carts that gave Rs 6,743,162 off, and every promotion won somewhere (C400 on 5,799 carts, P15 on 4,117).
- **Greedy is wrong on 284 carts (Rs 38,719 in total, up to Rs 293 on one cart):** greedy takes the biggest single offer first. But an item discount lowers the subtotal, which can push the cart below C400's Rs 3,000 threshold or shrink P15, so the biggest item offer can make the total smaller. Offers are not independent.
- **Order matters:** computing the cart offer on the price *before* item discounts gave more off on 923 carts, Rs 12,892 given away (15% of a bigger number). Write the order down, use it in evaluation and at redemption, and store the result.
- **Bigger rule sets:** with dozens of candidates and exclusions, exhaustive search can blow up; real engines limit candidates per group, use priorities set by the business, or a small search with pruning (as I know it). The evaluator must also be **deterministic** (same cart, same rules version → same answer), so the price shown is the price charged.
- **"Best for the customer" is a business choice:** some shops pick the best for the customer, some the one with the highest priority, some let the customer choose. The engine should support all three.

## 11. Deep dive: one hot campaign and counter shards
> **In one line:** split a hot counter into shards with quotas so that writes spread out, and let an empty shard borrow from a full one so that customers aren't refused while coupons are left.
>
> **Picture:** the token jar split into 16 small jars at 16 cashiers; when a cashier's jar is empty, they fetch a handful from the fullest one.

- **Without sharding:** all 100,000 (or 1,000,000) requests hit one counter row. Correct, but at 2 ms a lock that row tops out at 500 a second (section 4).
- **16 shards, fixed quotas of 6,250:** requests are spread by hash; random spread is uneven, so some shards run out while others still have coupons. With 100,000 requests for 100,000 coupons, 344 customers were refused while coupons were left.
- **Borrowing 100 at a time from the fullest shard:** all 100,000 sold, with only 190 borrows (each a small two-row transaction). With 1,000,000 requests the busiest shard got 1.00x the mean and 226 borrows were needed.
- **The total stays exact** because each shard's counter is exact and borrowing moves quota between shards in one transaction (it never creates any).
- **Other ways to cool the counter:**
  - **An atomic counter in memory** (Redis `DECR` on "remaining", or a Lua script that checks and decrements), with the database as the record: very fast, but you need a plan for losing that node (rebuild from redemptions plus live holds).
  - **Pre-issued unique codes:** 100,000 single-use codes, each its own row; no shared counter at all, the contention moves to "give me an unused code", which you can also shard.
  - **A queue in front:** accept the request, put it on a queue, let one consumer per campaign decide in order (Day 50); slower answers, perfect fairness.

## 12. Deep dive: enforcing a limit in memory, timed
> **In one line:** on 8 threads, `synchronized` did 10.5–13.4 million attempts a second, a `LongAdder` check-then-increment 27.0–28.1 but went 0–6 over the limit, a CAS loop 44.0–55.9, `getAndIncrement` 69.0–77.5, and 16 striped counters with quotas 245.2–309.4.
>
> **Picture:** the 16 small jars again, now on one machine.

```java
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

public class CouponBench {                                                      // System Design Day 89, timed: enforcing one campaign's limit in memory on 8 threads
    static final int THREADS = 8, ATTEMPTS = 1_000_000; static final long LIMIT = 4_000_000;   // 8 million attempts for 4 million coupons
    static long run(IntFunction<LongSupplier> perThread, long[] acceptedOut) throws Exception {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            LongSupplier[] bodies = new LongSupplier[THREADS]; for (int t = 0; t < THREADS; t++) bodies[t] = perThread.apply(t);   // fresh state each round
            CyclicBarrier go = new CyclicBarrier(THREADS + 1); long[] acc = new long[THREADS]; Thread[] ts = new Thread[THREADS];
            for (int t = 0; t < THREADS; t++) { int id = t; ts[t] = new Thread(() -> { try { go.await(); } catch (Exception e) { return; } acc[id] = bodies[id].getAsLong(); }); ts[t].start(); }
            Thread.sleep(30); long t0 = System.nanoTime(); go.await(); for (Thread th : ts) th.join(); long el = System.nanoTime() - t0;
            long sum = 0; for (long a : acc) sum += a; acceptedOut[round] = sum; best = Math.min(best, el);
            RESET.run();
        }
        return best;
    }
    static Runnable RESET = () -> {};
    public static void main(String[] a) throws Exception {
        System.out.printf("%d threads x %,d attempts for %,d coupons; best of 3 rounds%n", THREADS, ATTEMPTS, LIMIT);
        System.out.printf("  %-50s %12s   %s%n", "how the limit is checked", "M attempts/s", "accepted vs the limit, rounds 1 / 2 / 3");
        Object lock = new Object(); long[] box = new long[1]; AtomicLong al = new AtomicLong(); LongAdder la = new LongAdder(); AtomicLong[] stripes = new AtomicLong[16];
        String[] names = {"synchronized: if (used < limit) used++", "AtomicLong CAS loop: compare, then +1", "AtomicLong getAndIncrement, accept if old < limit",
            "LongAdder: if (sum() < limit) increment()", "16 striped AtomicLongs with quota 250,000 each"};
        for (int v = 0; v < names.length; v++) {
            int variant = v; long[] acc = new long[3];
            RESET = () -> { box[0] = 0; al.set(0); la.reset(); for (int i = 0; i < 16; i++) stripes[i] = new AtomicLong(LIMIT / 16); };
            RESET.run();
            long ns = run(t -> () -> {
                long ok = 0;
                for (int i = 0; i < ATTEMPTS; i++) {
                    switch (variant) {
                        case 0 -> { synchronized (lock) { if (box[0] < LIMIT) { box[0]++; ok++; } } }
                        case 1 -> { long cur; do { cur = al.get(); if (cur >= LIMIT) break; } while (!al.compareAndSet(cur, cur + 1)); if (cur < LIMIT) ok++; }
                        case 2 -> { if (al.get() < LIMIT && al.getAndIncrement() < LIMIT) ok++; }   // the read first stops the counter racing far past the limit once sold out
                        case 3 -> { if (la.sum() < LIMIT) { la.increment(); ok++; } }
                        default -> { AtomicLong s = stripes[(t * 2 + (i & 1)) & 15]; if (s.get() > 0 && s.getAndDecrement() > 0) ok++; }   // each thread owns 2 stripes
                    }
                }
                return ok;
            }, acc);
            double mps = THREADS * (double) ATTEMPTS / ns * 1000;
            StringBuilder verdict = new StringBuilder();
            for (long x : acc) verdict.append(verdict.length() == 0 ? "" : " / ").append(x == LIMIT ? "exact" : x > LIMIT ? String.format("%,d over", x - LIMIT) : String.format("%,d short", LIMIT - x));
            System.out.printf("  %-50s %12.1f   %s%n", names[v], mps, verdict);
        }
    }
}
```

Real output (JDK 21):

```text
8 threads x 1,000,000 attempts for 4,000,000 coupons; best of 3 rounds
  how the limit is checked                           M attempts/s   accepted vs the limit, rounds 1 / 2 / 3
  synchronized: if (used < limit) used++                     13.2   exact / exact / exact
  AtomicLong CAS loop: compare, then +1                      46.8   exact / exact / exact
  AtomicLong getAndIncrement, accept if old < limit          77.5   exact / exact / exact
  LongAdder: if (sum() < limit) increment()                  27.4   3 over / 6 over / 4 over
  16 striped AtomicLongs with quota 250,000 each            298.8   exact / exact / exact
```

| How the limit is checked (8 threads, 8,000,000 attempts for 4,000,000 coupons) | Million attempts a second (7 runs) | Accepted |
|---|---|---|
| `synchronized`: `if (used < limit) used++` | 10.5–13.4 | exact |
| `AtomicLong` CAS loop: read, compare with the limit, `compareAndSet(cur, cur + 1)` | 44.0–55.9 | exact |
| `AtomicLong.getAndIncrement`, accept if the old value was below the limit | 69.0–77.5 | exact |
| `LongAdder`: `if (sum() < limit) increment()` | 27.0–28.1 | 0–6 over the limit per round |
| 16 striped `AtomicLong`s with quotas of 250,000 | 245.2–309.4 | exact |

- **`getAndIncrement` beat the CAS loop** because it never retries: on x86 it is one `lock xadd` instruction (as I know HotSpot's intrinsic), while a CAS loop that loses a race has to read again and try again. Accepting "if the old value was below the limit" is exact: exactly `limit` callers can see an old value below it. The counter itself ends above the limit, which is harmless here; the plain read first stops it racing further once sold out.
- **`LongAdder` is fast and wrong for limits:** `sum()` adds up its cells without locking, so 8 threads can all see "below the limit" and all increment. It went 0–6 over per round. Use it to count things (redemptions per minute for a dashboard), never to enforce a limit.
- **Striping wins by far** because each thread mostly touches its own counters, so their cache lines don't move between cores. This bench is the friendly case: each thread hits its own 2 stripes with an even load, so no stripe runs dry before the others and no borrowing is needed. Part D shows what an uneven load needs.
- **What this says for the design:** even the slowest way here is millions a second, so a single in-memory counter is never the bottleneck. The database lock time and network round trips (section 4) are, which is why you shard counters in the database or move the count to memory.

## 13. Failures
> **In one line:** every failure must end in "the coupon was used once" or "the coupon is free again", never in "used twice" or "lost for good".
>
> **Picture:** the shop manager's emergency card.

| Failure | Effect | What the design does |
|---|---|---|
| Double click or client retry on redeem | could redeem twice | `UNIQUE(order_id, campaign_id)` and the idempotency key; the second call returns the first result |
| Payment service times out | don't know if the order paid | keep the hold; checkout resolves the payment status, then redeems or releases; the hold's expiry is the backstop |
| Hold sweeper stops | expired holds keep counting, coupon looks sold out | alert on the age of the oldest expired hold; the sweeper is idempotent, any instance can run it |
| Evaluator has stale rules | shows an offer that just ended or misses a new one | rules carry a version; redemption re-validates against current rules and the order stores the version; small staleness accepted |
| Redemption DB primary fails | coupon redemption stops for those campaigns | failover to a synchronous replica; checkout can complete without a coupon only if the customer agrees to the new price |
| In-memory counter node lost (Redis) | the remaining count is gone | rebuild from redemptions plus live holds in the database before reopening the campaign |
| Viral coupon leaked on social media | redemptions far above plan, budget at risk | budget guard pauses the campaign at the budget; per-user, device and card limits; targeting rules |
| Code-guessing bot | valid codes stolen | long random codes, per-IP and per-account failure limits, CAPTCHA after failures, alerts on failure spikes |
| Refund or cancellation | the coupon use should come back (or not) | reverse the redemption by policy; give the count and budget back in one transaction |

## 14. Java built-ins used today, explained
> **In one line:** what the programs use, and what each does inside.
>
> **Picture:** the tools on the cashier's desk.

- **`synchronized (lock)`:** each object has a header word; an uncontended lock is a CAS on that word (a thin lock), and under contention it inflates to a full monitor where waiting threads park in the OS. Biased locking was disabled by default in JDK 15 and later removed (JEP 374, as I know it), so even one thread pays a CAS. With 8 threads on one lock, every attempt takes turns.
- **`AtomicLong.compareAndSet(expect, update)`:** a `VarHandle` compare-and-set that the JIT turns into one CPU instruction (`lock cmpxchg` on x86): write `update` only if the value is still `expect`, return whether it did. A loop that re-reads and retries is the in-memory twin of `UPDATE ... WHERE used < limit`.
- **`AtomicLong.getAndIncrement()`:** an atomic fetch-and-add (`lock xadd` on x86) that always succeeds and returns the old value; no retry loop.
- **`LongAdder`:** a `base` field plus an array of padded `Cell`s (from `Striped64`); a thread that loses a CAS on `base` moves to a cell chosen by its per-thread probe hash, so increments spread out. `sum()` reads `base` and every cell without any lock, so it is not an atomic snapshot of anything: fine for statistics, wrong for "check, then act".
- **`CyclicBarrier`:** a `ReentrantLock` and a `Condition` with a count of parties; the last thread to arrive wakes everyone, so all 8 threads (plus the timer) start together. Reusable, unlike `CountDownLatch`.
- **`PriorityQueue` with `Comparator.comparingDouble(...).thenComparingDouble(...)`:** a binary heap in an array; `poll()` takes the root and sifts down in O(log n); the second comparator breaks ties between events at the same time, so the order is deterministic.
- **`record Item(int cat, int price)`:** a final class with final fields, a constructor, accessors, `equals`, `hashCode` and `toString` generated.
- **`HashMap.merge(key, 1, Integer::sum)`:** one lookup that inserts 1 or adds 1, which counts redemptions per user.
- **`Random(seed)`:** a 48-bit linear congruential generator; the same seed gives the same sequence, which is what makes `CouponSim` exact and repeatable.
- **`String.format("%,d")`:** digit grouping with the default locale (commas here).

## 15. Common mistakes
> **In one line:** most coupon bugs give away money in a window someone thought was too short to matter.
>
> **Picture:** the cashier who glances away for a second.

1. **Read the count, check it in code, write it back:** goes over the limit and corrupts the counter (section 8).
2. **Per-user limit checked by a read:** double clicks redeem twice; use a unique key (section 8).
3. **Count and per-user check in separate transactions:** one can commit without the other.
4. **Counting at apply with no release:** walk-aways eat the coupons (section 9).
5. **Counting only at payment:** over the limit and over budget (section 9).
6. **Taking the coupon away at the payment step:** the worst customer experience; use holds.
7. **Greedy offer picking:** wrong totals when offers interact (section 10).
8. **No fixed order of application:** cart offers on the wrong subtotal give away money (section 10).
9. **Counters in the evaluation path:** every cart view writes to the hottest row.
10. **`LongAdder` (or any non-atomic read of a sum) to enforce a limit:** goes over (section 12).
11. **Short or sequential codes:** guessable; 8 characters leak thousands a day to a modest bot (section 4).
12. **Floating-point percentages on money:** round in paise, with a written rounding rule, and cap the result.
13. **Editing a live promotion in place:** orders can't explain their discount; make a new version.

## 16. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.
>
> **Picture:** the auditor's list.

- [ ] Is evaluation read-only, in memory, indexed, and deterministic for a cart and rules version?
- [ ] Is the total limit a conditional update (or an atomic decrement), never read-check-write?
- [ ] Is the per-user limit a unique key or a conditional update, in the same transaction as the count?
- [ ] When is a use counted: hold at apply, redemption at payment, release on failure, expiry for walk-aways?
- [ ] What happens to a payment that finishes after its hold expired?
- [ ] Is redemption idempotent by order id?
- [ ] What stacks with what, in which order, and how is the best combination chosen?
- [ ] Is the budget enforced as hard as the count?
- [ ] What does one viral campaign do to the counter, and is there a sharding or in-memory plan with borrowing?
- [ ] How long and how random are codes, and what limits failed attempts?
- [ ] What happens on refund or cancellation?
- [ ] Does every order store its discount breakdown and the rules version?

## 17. Interview questions with answers
> **In one line:** short answers you can give out loud.
>
> **Picture:** the interviewer's favourite ten.

1. **How do you make sure a 1,000-use coupon is used at most 1,000 times?** A conditional update `SET used = used + 1 WHERE used < 1000` and check the row count (or an atomic decrement in memory). Never read the count and write it back.
2. **And once per user?** A unique index on `(campaign_id, user_id)` in the redemption table, inserted in the same transaction as the count update; a duplicate fails and rolls back both.
3. **When do you count a use?** Take a hold when the coupon is applied (it counts against the limit), turn it into a redemption at payment, release it on failure, expire it after a timeout longer than almost all payments.
4. **Why separate evaluation from redemption?** Evaluation is a high-rate, read-only, slightly stale calculation that belongs in memory on stateless nodes; redemption is a low-rate exact write. Mixing them puts writes on every page view.
5. **Several offers apply. Which do you give?** Follow the stacking rules (groups and exclusions), apply them in a fixed order (item, cart, shipping), and search the allowed combinations for the best; greedy is wrong when offers interact.
6. **A coupon gets 15,000 redemptions a second. What breaks?** The counter row: at about 2 ms a lock it takes 500 a second. Shard the counter (30 shards with quotas and borrowing) or keep the count in an in-memory atomic store with the database as the record.
7. **How long should coupon codes be?** Long enough that guessing finds almost nothing: at 32 symbols and 100 million live codes, 12 characters make a 144-million-guess-a-day bot find 0.01 codes a day; plus failure limits per account and IP.
8. **How do you enforce a budget in rupees?** Add the discount to spent at redemption in the same transaction, check `spent + amount <= budget`, and shard or pre-allocate it like a count when it is hot.
9. **What if the evaluator showed an offer that just expired?** Redemption re-validates against current rules; the business decides whether to honour shown prices for a grace period; every order stores the rules version.
10. **How do you undo a coupon on refund?** Reverse the redemption and give the count and budget back in one transaction, if the campaign's policy says uses come back.

## 18. Scenario-based questions
> **In one line:** real situations and what to do.
>
> **Picture:** the incident board.

1. **Finance says a 10,000-use coupon was used 11,300 times.** Look for read-check-write or counting at payment; check whether retries without the order-id unique key created duplicates; fix with a conditional update, holds and unique keys; decide whether to honour the extra orders.
2. **A flash coupon goes live at 8 PM and checkout latency jumps for everyone.** The counter row is hot and its lock waits back up the redemption database; shard the counter, or move the count to memory, and put the campaign on its own database.
3. **Customers complain that the coupon vanished at the payment page.** Someone re-checks the limit at payment; switch to holds so that a customer who applied it keeps it for 15 minutes.
4. **A campaign shows "sold out" but only 70% were redeemed.** Holds are leaking: the sweeper stopped, or failed payments don't release them. Alert on expired holds, release them, and make release part of the payment-failure path.
5. **Support finds the same order got both a 10% and a 15% cart offer.** The stacking rules weren't enforced at redemption, only in the evaluator, or two code paths applied offers; enforce groups at redemption too.
6. **A security team reports thousands of failed code attempts a minute.** Code guessing: rate-limit failures per IP and account, CAPTCHA after a few failures, alert, and move to longer codes for new campaigns.
7. **Marketing wants "Rs 500 off, first 1 lakh orders, one per user, at most Rs 5 crore".** Count, unique per-user key and budget in one transaction; holds with a 15-minute expiry; counter shards with borrowing if the launch is hot.
8. **A promotion's rules were edited during a sale and past orders now show different discounts.** Promotions must be versioned; orders store the version; restore the old version for the orders made under it.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 89 practice problems](day-89-practice-problems.md): estimates A1–A3, design questions B1–B3 with model answers, and Java problems C1–C6 (limits under interleaving, holds with expiry, offer combinations, counter shards with borrowing, checking typed codes, budgets), checked against Python with planted bugs.
- **Quick revision:**
  - Two halves: evaluation (read-only, in memory, indexed: 20 cores instead of 5,000) and redemption (exact, counted).
  - Total limit: conditional update or atomic decrement. Per user: unique key. Both in one transaction.
  - Count with a hold at apply, redeem at payment, release on failure, expire walk-aways.
  - Offers: groups, fixed order (item, cart, shipping), search the combinations; greedy is wrong.
  - Hot coupon: counter shards with quotas and borrowing, or an in-memory counter with the DB as the record.
  - Codes: 12 random characters of 32 plus failure limits.
  - Here: read-check-write 1,660 of 1,000; count at payment 1,179; holds exactly 1,000; greedy worse on 284 carts; `LongAdder` 0–6 over; striped counters 245.2–309.4 million a second.
