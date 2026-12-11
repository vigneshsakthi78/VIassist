# System Design Day 57: A Real-Time Fraud Detection System (deciding approve, review or decline for 200M card payments a day inside a 100 ms budget; velocity counters, where a fixed window let a card through 10 times against a limit of 5 and 5-minute buckets missed 32 of 4,629 rule hits; a model on synthetic data where "approve everything" is 99.50% accurate and worthless, the cost-based threshold beat 0.5, a new fraud pattern dropped recall from 96.3% to 41.0%, and training only on approved transactions cut recall to 59.3% until a 2% holdout restored it; feature fetches in parallel with a deadline, timed)

**Goal:**
- Design the service a payment flow calls before it approves a card payment: gather what is known about the card, device, IP, email and merchant, apply rules and a model, and answer approve, review or decline within tens of milliseconds.
- Know the choices that matter: **velocity features** (counts and sums over sliding windows, kept per entity), **rules plus a model** (rules for known patterns and quick fixes, a model for everything else), **a threshold set by cost** (a missed fraud and a wrongly declined customer cost different amounts), **a latency budget** with parallel fetches and defaults, **labels that arrive months late** (chargebacks), **drift** (fraudsters adapt), and **feedback loops** (you never learn the truth about what you declined).
- Ready for: "Design a fraud detection system for a payments company", "How do you compute 'transactions in the last hour' at scale?", "Our model is 99.9% accurate. Is it good?", "How do you pick the threshold?", "Fraud jumped last week and the model didn't notice. Why?", "How do you stay inside 100 ms?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic numbers, costs and fraud rates are assumptions. Transactions and fraud are synthetic, drawn from seeded random numbers with fraud patterns I made up, so the numbers show how the methods behave, not what any real payment company sees. What I say about real systems and companies (card networks, Stripe Radar and others) is as I know them; none of them was run.
- `FraudEstimates`, `Velocity` and `Detect` print the same output every run; each gave the same md5 on 6 runs (`721ae57e`, `8cb80f50`, `d5b237a9`), and the pasted output is a 7th.
- `FraudCost` measures real time; its ranges come from 7 runs (6 before the build plus the one pasted). Its planned latencies are seeded, so the number of stalls is the same in every run.
- **Things I changed after a run:**
  - My first `Velocity` table showed only how often the approximate counters differed. I added an "over" column, because a bucketed or fixed window covers part of the exact window, so it can only undercount; the column confirmed it (0 overcounts), which means every decision it flipped was a missed review.
  - My first `FraudCost` called its budget fallbacks "features" when it was counting store reads; I renamed them and printed the number of planned stalls next to it, so the two can be compared. The first wording ("41 of the 40 stalled reads") was wrong as soon as an ordinary read was late too, so I reworded it and redid all 7 timed runs; the ranges below are from those.
- **Three things a run showed me:**
  - **Accuracy is the wrong number:** with 0.50% fraud, approving everything is 99.50% accurate and lets every fraud through; the cost of a threshold is what to compare.
  - **A good model goes blind to a new pattern:** the period-A model caught 96.3% of fraud in period A but 41.0% in period B, and only 2.5% of the new gift-card pattern. A one-line analyst rule caught 847 of 1,203 of those at once; retraining had to wait for labels.
  - **Training on what you approved teaches the model to miss what you declined:** a model retrained only on approved transactions caught 23.0% of card testing (down from 99.4%), because the old model had declined almost all of it, so it vanished from the training data. A 2% random holdout of would-be declines brought it back to 99.3%.
- Builds on system design [Day 6](day-06-message-queues-event-driven.md) (event streams), [Day 7](day-07-rate-limiting.md) (sliding windows), [Day 17](day-17-payment-system.md) (the payment flow this plugs into), [Day 26](day-26-ad-click-aggregation.md) (streaming aggregation), [Day 55](day-55-recommendation-system.md) (feature stores and online models) and [Day 56](day-56-experimentation-ab-testing-platform.md) (holdouts and controlled tests).

---

## 1. The problem
> **In one line:** before a payment is approved, decide in a few tens of milliseconds whether it is the real cardholder, and keep deciding well while fraudsters change tactics.
>
> **Picture:** a bouncer at a club door: a glance at the ID, a memory of who has tried to get in tonight, a list of known troublemakers, and a few seconds per person while the queue waits.

- **Decide:** for each transaction, return approve, review (hold for a person or ask for extra verification such as 3-D Secure) or decline, with reasons.
- **Remember:** keep per-card, per-device, per-IP, per-email and per-merchant history (how often, how much, from where), updated as each transaction happens.
- **Learn:** collect outcomes (chargebacks, confirmed fraud reports, review results), retrain models, and let analysts add rules quickly.
- **Explain and audit:** log every decision with its inputs and score, so disputes, regulators and engineers can see why.

## 2. Key definitions
> **In one line:** the words fraud teams use.
>
> **Picture:** the bouncer's notebook.

- **Fraud rate:** the share of transactions that are fraudulent; well under 1% for card payments, as I know it (0.1% assumed here, 0.5% in the synthetic data to have enough cases).
- **Chargeback:** the cardholder disputes a payment and the bank takes the money back from the merchant, usually weeks or months later; the main source of fraud labels.
- **False decline (false positive):** a real customer declined; costs the sale and often the customer.
- **Precision:** of the transactions flagged, the share that were fraud. **Recall:** of the frauds, the share flagged.
- **Velocity feature:** a count or sum for an entity over a recent window ("uses of this card in the last hour", "distinct cards on this device today").
- **Entity:** a thing history is kept for: card, account, device fingerprint, IP address, email, shipping address, merchant.
- **Score:** the model's estimate of P(fraud). **Threshold:** the score above which a transaction is reviewed or declined.
- **Drift:** the data changing over time, here mostly because fraudsters adapt.
- **Label delay:** the time between a transaction and knowing whether it was fraud.
- **Holdout (in this context):** a small random share of would-be declines that are approved anyway (or sent to review), so their true outcome is learned.

## 3. Step 1: requirements
> **In one line:** a synchronous decision on the payment path, plus an asynchronous loop for features, labels and learning.
>
> **Picture:** the bouncer at the door and the office behind the club that studies last month's trouble.

**Functional:**
- `evaluate(transaction)` returns a decision, a score and reasons, called by the payment service before authorisation.
- Velocity and history features per entity, updated by every transaction (approved or not).
- A rules engine that analysts can change without a deploy, with a shadow mode to test a rule before it acts.
- Model training on labelled history, with offline evaluation and a controlled rollout.
- A review queue for analysts, whose verdicts become labels.
- Ingest outcomes: chargebacks, fraud reports, refunds.

**Non-functional:**
- **Latency:** inside the authorisation's budget; 100 ms at p99 is assumed here for the whole fraud call.
- **Availability:** if the fraud service is down, payments still flow on a fallback (simple rules), because declining everyone is worse than a few hours of weaker checks.
- **Throughput:** about 7,000 transactions a second at peak (section 4).
- **Consistency:** a velocity counter should include the transactions of the last few seconds; a card tested 30 times in a minute must see the earlier 29.
- **Auditability:** every decision reproducible from the logged features and the model and rule versions.

**Out of scope:** the authorisation itself (Day 17), identity verification flows, anti-money-laundering checks (related, but a separate system with different rules).

## 4. Step 2: estimates
> **In one line:** a few thousand decisions a second, five entity lookups each, half a terabyte of counters, and a review team that can look at well under 0.1% of traffic.
>
> **Picture:** the bouncer's arithmetic before opening night.

```java
public class FraudEstimates {                                                   // back-of-envelope numbers for a card-payment fraud check
    public static void main(String[] a) {
        long perDay = 200_000_000L; double peak = 3.0; double fraudRate = 0.001;
        double avg = perDay / 86_400.0, peakTps = avg * peak;
        System.out.printf("transactions: %,d a day = %,.0f/s on average, %,.0f/s at a %.0fx peak%n", perDay, avg, peakTps, peak);
        System.out.printf("fraud at %.1f%%: %,.0f fraudulent transactions a day; \"approve everything\" is %.1f%% accurate%n", fraudRate * 100, perDay * fraudRate, 100 * (1 - fraudRate));
        int entities = 5; System.out.printf("counter updates (card, device, IP, email, merchant): %,.0f/s at peak; reads the same, batched as %d per transaction%n", peakTps * entities, entities);
        int buckets = 12 + 24 + 7; int bytesPerBucket = 4 + 8;                  // 1 h in 5-min buckets, 24 h in 1-h buckets, 7 d in 1-day buckets; a count and a sum
        long active = 300_000_000L + 200_000_000L + 300_000_000L + 200_000_000L + 10_000_000L;
        double gb = (double) active * buckets * bytesPerBucket / 1e9;
        System.out.printf("velocity state: %,d active entities x %d buckets x %d B = %,.0f GB, %,.0f GB with 3 replicas%n", active, buckets, bytesPerBucket, gb, gb * 3);
        int[] budget = {10, 30, 5, 5, 5, 45}; String[] what = {"network in and out", "feature fetch (parallel)", "rules", "model score", "decision log (async)", "spare, for the slow tail"};
        int tot = 0; StringBuilder sb = new StringBuilder();
        for (int i = 0; i < budget.length; i++) { tot += budget[i]; sb.append(String.format("%n  %-26s %3d ms", what[i], budget[i])); }
        System.out.printf("latency budget inside a payment authorisation, %d ms in all:%s%n", tot, sb);
        double reviewShare = 0.005; int perAnalystDay = 30 * 8;
        System.out.printf("manual review of %.1f%% of transactions: %,.0f a day, needing %,.0f analysts at %d each a day%n", reviewShare * 100, perDay * reviewShare, perDay * reviewShare / perAnalystDay, perAnalystDay);
        int analysts = 500; System.out.printf("with %d analysts: %,d reviews a day = %.3f%% of transactions; the rest must be decided automatically%n", analysts, analysts * perAnalystDay, 100.0 * analysts * perAnalystDay / perDay);
        double loss = 120, falseDecline = 15;
        System.out.printf("break-even: declining is worth it when P(fraud) x $%.0f > (1 - P(fraud)) x $%.0f, i.e. P(fraud) > %.3f%n", loss, falseDecline, falseDecline / (loss + falseDecline));
        System.out.printf("labels: chargebacks arrive about 30-90 days later, so a model trained on mature labels has not seen the last 90 days of fraud%n");
        long logBytes = 2_000; System.out.printf("decision log at %,d B a transaction: %,.0f GB a day, %,.1f TB for 2 years%n", logBytes, perDay * logBytes / 1e9, perDay * logBytes * 730 / 1e12);
    }
}
```

Real output (JDK 21):

```text
transactions: 200,000,000 a day = 2,315/s on average, 6,944/s at a 3x peak
fraud at 0.1%: 200,000 fraudulent transactions a day; "approve everything" is 99.9% accurate
counter updates (card, device, IP, email, merchant): 34,722/s at peak; reads the same, batched as 5 per transaction
velocity state: 1,010,000,000 active entities x 43 buckets x 12 B = 521 GB, 1,563 GB with 3 replicas
latency budget inside a payment authorisation, 100 ms in all:
  network in and out          10 ms
  feature fetch (parallel)    30 ms
  rules                        5 ms
  model score                  5 ms
  decision log (async)         5 ms
  spare, for the slow tail    45 ms
manual review of 0.5% of transactions: 1,000,000 a day, needing 4,167 analysts at 240 each a day
with 500 analysts: 120,000 reviews a day = 0.060% of transactions; the rest must be decided automatically
break-even: declining is worth it when P(fraud) x $120 > (1 - P(fraud)) x $15, i.e. P(fraud) > 0.111
labels: chargebacks arrive about 30-90 days later, so a model trained on mature labels has not seen the last 90 days of fraud
decision log at 2,000 B a transaction: 400 GB a day, 292.0 TB for 2 years
```

What the numbers say:
- **The load is moderate; the latency is the hard part.** 6,944 decisions a second is a handful of servers; doing five lookups, rules and a model in a few tens of milliseconds at p99 is where the design effort goes.
- **The counters fit in memory, sharded.** 521 GB (1.6 TB with replicas) belongs in an in-memory store sharded by entity key, like Day 49's distributed cache, with a log to rebuild it.
- **People can review very little.** 500 analysts cover 0.060% of transactions, so the review band must be narrow and almost every decision automatic.
- **The break-even probability is 0.111, not 0.5.** With a $120 loss per missed fraud and $15 per false decline (both assumptions), declining pays off when P(fraud) > 15 / 135.

## 5. Step 3: the API
> **In one line:** one synchronous call on the payment path, and events for everything else.
>
> **Picture:** the question at the door, and the report written afterwards.

```text
POST /v1/evaluate
  { "txn_id": "t_91", "amount": 4999, "currency": "INR", "card_hash": "c_7f..", "device_id": "d_31..",
    "ip": "203.0.113.7", "email_hash": "e_aa..", "merchant_id": "m_12", "mcc": "5732", "ts": "2026-12-06T12:00:00Z" }
  -> 200 { "decision": "review", "score": 0.34, "reasons": ["card_uses_1h=9", "new_device"],
           "model": "gbm-2026-11-20", "rules": "rs-418", "action": "3ds_challenge" }

events (async, on a log):   txn.evaluated   txn.authorised / txn.declined   chargeback.received   review.completed
POST /v1/rules (analysts):  { "when": "night && merchant_risk > 0.6", "then": "review", "mode": "shadow" }
```

- **Idempotent by `txn_id`:** a retry returns the same decision and must not count the transaction twice in the velocity counters (Day 40's idempotency keys).
- **The caller owns the timeout:** if no answer arrives in time, the payment service applies its own fallback rather than waiting.
- **Reasons are part of the answer:** reviewers, support staff and appeals need them.

## 6. Step 4: the data model
> **In one line:** counters per entity in memory, decisions and labels in an append-only log, features for training rebuilt from that log.
>
> **Picture:** the notebook at the door, and the filing cabinet in the office.

| Store | Key | Contents | Where |
|---|---|---|---|
| Velocity counters | entity type + id | ring of buckets (start, count, sum) per window | in-memory store, sharded, replicated |
| Entity profiles | entity id | first seen, home country, usual devices, typical amount | key-value store, cached |
| Lists | value | blocked cards, devices, IPs; trusted customers | small, replicated to every node |
| Decision log | txn_id | inputs, features, score, rule hits, decision, versions | append-only log, then a warehouse |
| Labels | txn_id | chargeback, fraud report or review verdict, with its date | joined to the decision log |
| Rules | rule id + version | expression, action, mode (shadow or live), owner | config store with history (Day 37) |
| Models | model version | weights or trees, feature list, training window, metrics | model registry |

- **Point-in-time features:** training must use the features as they were at decision time, which is why they are logged with the decision and not recomputed later. Recomputing them would leak information from after the transaction (a later chargeback can raise a card's "risk" retroactively).

## 7. Step 5: the high-level design
> **In one line:** a stateless decision service in front of a feature store, rules and a model, with a streaming job keeping counters fresh and an offline loop turning labels into models.
>
> **Picture:** the door, the notebook, and the office.

```text
payment service --evaluate--> [ decision service ] --(parallel, with a deadline)--> velocity store (shards)
                                     |  rules engine (in process)                     profile store / lists
                                     |  model (in process)
                                     v
                         decision + reasons --> payment service
                                     |
                                     v (async)
                    decision log (event stream) --> stream job: update counters --> velocity store
                                     |                                       (or updated inline, see section 8)
                                     v
                    warehouse <-- chargebacks, reviews, fraud reports (weeks later)
                                     |
                       training job --> model registry --> shadow --> live
                       analysts --> rules (shadow --> live) ; review queue --> labels
```

- **The decision service is stateless:** any instance can serve any transaction; it scales by adding instances.
- **Rules and the model run in process:** both are fast (section 10: 15.9–18.0 ns a score for a linear model in this program), so the time goes to fetching features, not scoring.
- **Counters are updated on every evaluated transaction,** including declined ones: a card being tested is declined many times, and those attempts are the signal.

## 8. Deep dive: velocity features
> **In one line:** "how many times in the last hour" needs a sliding window per entity; bucketed windows are close and bounded in memory, fixed windows let bursts through at the boundary.
>
> **Picture:** the bouncer counting how often the same face came to the door tonight, either remembering each visit or tallying by quarter hour.

`Velocity` first sends one card 10 times in 20 s across a 10-minute boundary against a limit of 5 in any 10 minutes. Then it builds a synthetic day of 490,702 transactions on 100,000 cards (most used a few times, 5% often, and 200 card-testing bursts of 30 uses in 20 minutes) and computes "uses of this card in the previous hour" for every transaction with each counter, against the exact answer.

```java
import java.util.*;
public class Velocity {                                                         // velocity counters: "how many times was this card used recently?"
    interface Counter { long count(long t); void add(long t); String name(); }
    static Counter fixed(long w) { return new Counter() {                      // count in the current calendar window
        long win = -1, n; public long count(long t) { return t / w == win ? n : 0; }
        public void add(long t) { if (t / w != win) { win = t / w; n = 0; } n++; } public String name() { return "fixed window"; } }; }
    static Counter exact(long w) { return new Counter() {                      // every timestamp in the last w
        ArrayDeque<Long> q = new ArrayDeque<>(); public long count(long t) { while (!q.isEmpty() && q.peekFirst() <= t - w) q.pollFirst(); return q.size(); }
        public void add(long t) { q.addLast(t); } public String name() { return "exact sliding"; } }; }
    static Counter approx(long w) { return new Counter() {                     // previous window weighted by how much of it still overlaps
        long win = -1, cur, prev;
        void roll(long t) { long k = t / w; if (k != win) { prev = (k == win + 1) ? cur : 0; cur = 0; win = k; } }
        public long count(long t) { roll(t); double frac = (double) (t % w) / w; return (long) Math.floor(prev * (1 - frac) + cur); }
        public void add(long t) { roll(t); cur++; } public String name() { return "two-window estimate"; } }; }
    static Counter buckets(long w, long b) { return new Counter() {            // w/b buckets; the oldest is dropped whole
        int k = (int) (w / b); long[] start = new long[k], n = new long[k];
        { Arrays.fill(start, -1); }
        public long count(long t) { long cs = t / b * b, s = 0; for (int i = 0; i < k; i++) if (start[i] > cs - w) s += n[i]; return s; }
        public void add(long t) { long cs = t / b * b; int i = (int) ((t / b) % k); if (start[i] != cs) { start[i] = cs; n[i] = 0; } n[i]++; }
        public String name() { return (b / 60) + "-min buckets"; } }; }

    public static void main(String[] a) {
        long W = 600; int limit = 5;                                            // at most 5 uses in any 10 minutes, in seconds
        long[] burst = {590, 592, 594, 596, 598, 600, 602, 604, 606, 608};      // 5 just before a window boundary, 5 just after
        System.out.println("A card used 10 times in 20 s across a 10-minute boundary; limit " + limit + " in any 10 minutes (attempts count, approved or not):");
        for (Counter c : new Counter[]{fixed(W), exact(W), approx(W), buckets(W, 60)}) {
            StringBuilder sb = new StringBuilder(); int ok = 0;
            for (long t : burst) { boolean allow = c.count(t) < limit; ok += allow ? 1 : 0; sb.append(allow ? 'A' : 'D'); c.add(t); }
            System.out.printf("  %-20s %s  approved %d%n", c.name(), sb, ok);
        }
        // a day of synthetic traffic: the feature "uses of this card in the last hour" for every transaction
        Random r = new Random(5757); List<long[]> ev = new ArrayList<>(); int cards = 100_000;
        for (int c = 0; c < cards; c++) {
            int n = c < 95_000 ? r.nextInt(7) : 20 + r.nextInt(41);              // most cards a few times a day, 5% often
            for (int i = 0; i < n; i++) ev.add(new long[]{r.nextInt(86_400), c});
        }
        for (int c = 0; c < 200; c++) { long s = r.nextInt(86_400 - 1200); int card = r.nextInt(cards); for (int i = 0; i < 30; i++) ev.add(new long[]{s + r.nextInt(1200), card}); } // card testing bursts
        ev.sort(Comparator.comparingLong((long[] e) -> e[0]).thenComparingLong(e -> e[1]));
        long H = 3600; int rule = 8;
        System.out.printf("%nA day of synthetic traffic: %,d transactions on %,d cards; feature = uses of the card in the previous hour; rule: review if >= %d%n", ev.size(), cards, rule);
        System.out.printf("  %-16s %10s %10s %14s %10s %18s %20s%n", "counter", "differs", "over", "mean |error|", "max error", "rule fires, exact", "rule decision flips");
        long[] bs = {60, 300, 900};
        for (int v = -1; v < bs.length + 1; v++) {
            Map<Long, Counter> ex = new HashMap<>(), ap = new HashMap<>(); long diff = 0, sumErr = 0, maxErr = 0, fires = 0, flips = 0, over = 0;
            for (long[] e : ev) {
                Counter x = ex.computeIfAbsent(e[1], k -> exact(H)); final int vv = v;
                Counter y = ap.computeIfAbsent(e[1], k -> vv < 0 ? exact(H) : vv < bs.length ? buckets(H, bs[vv]) : fixed(H));
                long cx = x.count(e[0]), cy = y.count(e[0]); x.add(e[0]); y.add(e[0]);
                if (cx != cy) diff++; if (cy > cx) over++; sumErr += Math.abs(cx - cy); maxErr = Math.max(maxErr, Math.abs(cx - cy));
                if (cx >= rule) fires++; if ((cx >= rule) != (cy >= rule)) flips++;
            }
            String nm = v < 0 ? "exact (check)" : v < bs.length ? (bs[v] / 60) + "-min buckets" : "fixed 1-h window";
            System.out.printf("  %-16s %9.2f%% %10d %14.4f %10d %18d %20d%n", nm, 100.0 * diff / ev.size(), over, (double) sumErr / ev.size(), maxErr, fires, flips);
        }
        System.out.printf("%nMemory per card for a 1-hour window: exact = one timestamp per use in the last hour (up to %d here); 1-min buckets = 60 x (start, count); 5-min = 12; fixed = 1%n", maxInHour(ev, H));
    }
    static int maxInHour(List<long[]> ev, long H) {
        Map<Long, ArrayDeque<Long>> m = new HashMap<>(); int mx = 0;
        for (long[] e : ev) { ArrayDeque<Long> q = m.computeIfAbsent(e[1], k -> new ArrayDeque<>()); while (!q.isEmpty() && q.peekFirst() <= e[0] - H) q.pollFirst(); q.addLast(e[0]); mx = Math.max(mx, q.size()); }
        return mx;
    }
}
```

Real output (JDK 21):

```text
A card used 10 times in 20 s across a 10-minute boundary; limit 5 in any 10 minutes (attempts count, approved or not):
  fixed window         AAAAAAAAAA  approved 10
  exact sliding        AAAAADDDDD  approved 5
  two-window estimate  AAAAADDDDD  approved 5
  1-min buckets        AAAAADDDDD  approved 5

A day of synthetic traffic: 490,702 transactions on 100,000 cards; feature = uses of the card in the previous hour; rule: review if >= 8
  counter             differs       over   mean |error|  max error  rule fires, exact  rule decision flips
  exact (check)         0.00%          0         0.0000          0               4629                    0
  1-min buckets         0.62%          0         0.0063          2               4629                    7
  5-min buckets         3.07%          0         0.0322         10               4629                   32
  15-min buckets        8.47%          0         0.0972         22               4629                   81
  fixed 1-h window     24.52%          0         0.4106         33               4629                  564

Memory per card for a 1-hour window: exact = one timestamp per use in the last hour (up to 36 here); 1-min buckets = 60 x (start, count); 5-min = 12; fixed = 1
```

What the run showed:
- **A fixed window approved all 10 against a limit of 5:** the window reset at the boundary. The exact sliding window, the two-window estimate and 1-minute buckets all stopped at 5 here.
- **Buckets trade a little accuracy for fixed memory.** 1-minute buckets differed from the exact count on 0.62% of transactions and flipped 7 of 4,629 rule hits; 5-minute buckets 3.07% and 32; 15-minute buckets 8.47% and 81. A fixed 1-hour window differed on 24.52% and flipped 564.
- **They only undercount** (the "over" column is 0), because each covers part of the last hour; so every flip is a missed review. Make the bucket small next to the window, or count the partly expired oldest bucket in proportion (the two-window idea).
- **Exact needs memory per use:** up to 36 timestamps for one card in an hour here, and without bound for an entity like a busy IP; buckets cost the same for every entity. Real systems keep several windows (1 minute to 30 days) per entity with coarser buckets for the long ones, as in section 4's 43 buckets.

**Where to update the counters:**
- **Inline** (the decision service increments the counter as it reads it): the next transaction a millisecond later sees it, which card testing needs. The cost is a write on the hot path, and a retried call must not count twice (key the update by `txn_id`).
- **From the stream** (a job consumes `txn.evaluated` and updates counters): simpler and cheaper, but a few seconds behind; a burst of 30 attempts in 20 s is half over before the counter notices.
- A common split, as I know it: short windows inline, long windows (days) from the stream.

## 9. Deep dive: the model, its threshold, and what goes wrong
> **In one line:** judge a fraud model by cost at a chosen threshold, expect it to go blind to new patterns, and keep a holdout so it can learn from what it blocks.
>
> **Picture:** the bouncer's instinct, trained on last year's troublemakers.

`Detect` draws synthetic transactions with 0.50% fraud. Legitimate transactions have ordinary amounts, known devices and few recent uses. In period A, fraud is half **card testing** (many tiny amounts quickly) and half **account takeover** (a new device, a large amount, far from home). In period B, 40% is card testing and 60% is a new **gift-card pattern** (known-looking devices, mid-size amounts, at night, at risky merchants). The model is a logistic regression on seven features (log amount and its square, so it can flag both tiny and huge amounts, new device, uses in the last hour, distance, night, merchant risk), fitted by Newton's method. Costs are $120 per missed fraud and $15 per false decline.

```java
import java.util.*;
public class Detect {                                                           // a fraud model on synthetic transactions: imbalance, thresholds, drift, feedback loops
    static final int D = 8;                                                     // bias, log amount, its square, new device, uses in last hour, distance, night, merchant risk
    static double exp(Random r, double mean) { return -mean * Math.log(1 - r.nextDouble()); }
    // one transaction: x (with bias), y (1 = fraud), kind (0 legit, 1 card testing, 2 account takeover, 3 gift-card pattern)
    static double[] row(Random r, char period, int[] kind) {
        double la, nd, uses, dist, night, risk; int k;
        if (r.nextDouble() >= 0.005) { k = 0; la = 3.5 + r.nextGaussian(); nd = r.nextDouble() < 0.05 ? 1 : 0; uses = r.nextInt(3); dist = exp(r, 20); night = r.nextDouble() < 0.1 ? 1 : 0; risk = r.nextDouble() * 0.5 + (r.nextDouble() < 0.1 ? 0.4 : 0); }
        else {
            double u = r.nextDouble();
            k = period == 'A' ? (u < 0.5 ? 1 : 2) : (u < 0.4 ? 1 : 3);
            if (k == 1) { la = 1 + 0.5 * r.nextGaussian(); nd = r.nextDouble() < 0.3 ? 1 : 0; uses = 5 + r.nextInt(16); dist = exp(r, 20); night = r.nextDouble() < 0.2 ? 1 : 0; risk = 0.3 + 0.7 * r.nextDouble(); }
            else if (k == 2) { la = 6 + 0.7 * r.nextGaussian(); nd = r.nextDouble() < 0.9 ? 1 : 0; uses = r.nextInt(3); dist = exp(r, 800); night = r.nextDouble() < 0.4 ? 1 : 0; risk = r.nextDouble() * 0.6; }
            else { la = 4.5 + 0.5 * r.nextGaussian(); nd = r.nextDouble() < 0.05 ? 1 : 0; uses = 1 + r.nextInt(3); dist = exp(r, 20); night = r.nextDouble() < 0.7 ? 1 : 0; risk = 0.6 + 0.4 * r.nextDouble(); }
        }
        kind[0] = k; return new double[]{1, la, la * la / 10, nd, uses, dist / 100, night, risk};
    }
    static class Data { double[][] x; int[] y, kind; double[] wt; }
    static Data make(Random r, int n, char p) {
        Data d = new Data(); d.x = new double[n][]; d.y = new int[n]; d.kind = new int[n]; d.wt = new double[n]; int[] k = new int[1];
        for (int i = 0; i < n; i++) { d.x[i] = row(r, p, k); d.kind[i] = k[0]; d.y[i] = k[0] > 0 ? 1 : 0; d.wt[i] = 1; }
        return d;
    }
    static double sig(double z) { return 1 / (1 + Math.exp(-z)); }
    static double score(double[] w, double[] x) { double z = 0; for (int j = 0; j < D; j++) z += w[j] * x[j]; return sig(z); }
    static double[] train(Data d) {                                             // weighted logistic regression by Newton's method, small ridge
        double[] w = new double[D];
        for (int it = 0; it < 25; it++) {
            double[] g = new double[D]; double[][] H = new double[D][D];
            for (int i = 0; i < d.x.length; i++) {
                if (d.wt[i] == 0) continue; double[] x = d.x[i]; double p = score(w, x), c = d.wt[i];
                for (int a = 0; a < D; a++) { g[a] += c * (p - d.y[i]) * x[a]; for (int b = 0; b < D; b++) H[a][b] += c * p * (1 - p) * x[a] * x[b]; }
            }
            for (int a = 0; a < D; a++) { g[a] += 1e-3 * w[a]; H[a][a] += 1e-3; }
            double[] step = solve(H, g); for (int a = 0; a < D; a++) w[a] -= step[a];
        }
        return w;
    }
    static double[] solve(double[][] A0, double[] b0) {
        int n = b0.length; double[][] A = new double[n][]; double[] b = b0.clone(); for (int i = 0; i < n; i++) A[i] = A0[i].clone();
        for (int c = 0; c < n; c++) {
            int p = c; for (int r = c + 1; r < n; r++) if (Math.abs(A[r][c]) > Math.abs(A[p][c])) p = r;
            double[] t = A[c]; A[c] = A[p]; A[p] = t; double tb = b[c]; b[c] = b[p]; b[p] = tb;
            for (int r = c + 1; r < n; r++) { double f = A[r][c] / A[c][c]; for (int k = c; k < n; k++) A[r][k] -= f * A[c][k]; b[r] -= f * b[c]; }
        }
        double[] x = new double[n]; for (int r = n - 1; r >= 0; r--) { double s = b[r]; for (int k = r + 1; k < n; k++) s -= A[r][k] * x[k]; x[r] = s / A[r][r]; }
        return x;
    }
    static final double LOSS = 120, FALSE_DECLINE = 15;
    static String eval(double[] w, Data d, double t) {                          // flagged share, precision, recall, cost per 1M transactions
        long tp = 0, fp = 0, fn = 0; for (int i = 0; i < d.x.length; i++) { boolean f = score(w, d.x[i]) >= t; if (f && d.y[i] == 1) tp++; else if (f) fp++; else if (d.y[i] == 1) fn++; }
        double cost = (fn * LOSS + fp * FALSE_DECLINE) * 1e6 / d.x.length;
        return String.format("flagged %5.2f%%  precision %5.1f%%  recall %5.1f%%  cost $%,9.0f per 1M", 100.0 * (tp + fp) / d.x.length, tp + fp == 0 ? 0 : 100.0 * tp / (tp + fp), 100.0 * tp / Math.max(1, tp + fn), cost);
    }
    static double cost(double[] w, Data d, double t) { long fp = 0, fn = 0; for (int i = 0; i < d.x.length; i++) { boolean f = score(w, d.x[i]) >= t; if (f && d.y[i] == 0) fp++; if (!f && d.y[i] == 1) fn++; } return (fn * LOSS + fp * FALSE_DECLINE) * 1e6 / d.x.length; }
    static String recallBy(double[] w, Data d, double t) {
        StringBuilder sb = new StringBuilder(); String[] nm = {"", "card testing", "account takeover", "gift-card pattern"};
        for (int k = 1; k <= 3; k++) { long n = 0, c = 0; for (int i = 0; i < d.x.length; i++) if (d.kind[i] == k) { n++; if (score(w, d.x[i]) >= t) c++; } if (n > 0) sb.append(String.format("  %s %d of %d (%.1f%%)", nm[k], c, n, 100.0 * c / n)); }
        return sb.toString();
    }
    public static void main(String[] a) {
        Random r = new Random(5757); int N = 400_000; double T = FALSE_DECLINE / (LOSS + FALSE_DECLINE);
        Data trainA = make(r, N, 'A'), testA = make(r, N, 'A');
        long frauds = Arrays.stream(testA.y).filter(v -> v == 1).count();
        System.out.printf("1) Imbalance: test set of %,d transactions, %,d fraud (%.2f%%)%n", N, frauds, 100.0 * frauds / N);
        System.out.printf("   approve everything: accuracy %.2f%%, recall 0%%, cost $%,.0f per 1M%n", 100.0 * (N - frauds) / N, frauds * LOSS * 1e6 / N);
        double[] w = train(trainA);
        System.out.printf("%n2) Logistic regression trained on %,d period-A transactions; thresholds on a fresh period-A test set:%n", N);
        for (double t : new double[]{0.02, 0.05, T, 0.3, 0.5, 0.8}) System.out.printf("   t = %.3f  %s%n", t, eval(w, testA, t));
        double best = 0, bc = Double.MAX_VALUE; for (int i = 1; i < 100; i++) { double c = cost(w, testA, i / 100.0); if (c < bc) { bc = c; best = i / 100.0; } }
        System.out.printf("   cheapest threshold on a 0.01 grid: %.2f ($%,.0f per 1M); the break-even rule gives %.3f%n", best, bc, T);
        Data testB = make(r, N, 'B');
        System.out.printf("%n3) Drift: period B, where 60%% of fraud is a new gift-card pattern (old devices, mid-size amounts, at night, risky merchants)%n");
        System.out.printf("   period-A model on period A at t = %.3f: %s%n                                       %s%n", T, eval(w, testA, T), recallBy(w, testA, T));
        System.out.printf("   period-A model on period B at t = %.3f: %s%n                                       %s%n", T, eval(w, testB, T), recallBy(w, testB, T));
        long rt = 0, rf = 0, rn = 0;
        for (int i = 0; i < N; i++) { boolean f = testB.x[i][6] == 1 && testB.x[i][7] > 0.6; if (f) { rf++; if (testB.y[i] == 1) rt++; } if (testB.kind[i] == 3) rn++; }
        long rg = 0; for (int i = 0; i < N; i++) if (testB.kind[i] == 3 && testB.x[i][6] == 1 && testB.x[i][7] > 0.6) rg++;
        System.out.printf("   an analyst's rule \"night and merchant risk > 0.6\": flags %.2f%%, precision %.1f%%, catches %d of %d gift-card frauds%n", 100.0 * rf / N, 100.0 * rt / rf, rg, rn);
        double[] wB = train(make(r, N, 'B'));
        System.out.printf("   retrained on period-B labels (90+ days later): %s%n                                       %s%n", eval(wB, testB, T), recallBy(wB, testB, T));
        System.out.printf("%n4) Feedback loop: the period-A model declines at t = %.3f, so declined transactions never get a fraud label%n", T);
        Data prod = make(r, N, 'A'); Data onlyApproved = copy(prod), holdout = copy(prod); Random hr = new Random(57); long declined = 0, kept = 0;
        for (int i = 0; i < N; i++) if (score(w, prod.x[i]) >= T) { declined++; onlyApproved.wt[i] = 0; if (hr.nextDouble() < 0.02) { holdout.wt[i] = 50; kept++; } else holdout.wt[i] = 0; }
        System.out.printf("   declined %,d of %,d; a 2%% random holdout approves %,d of them anyway (each weighted x50)%n", declined, N, kept);
        double[] w2 = train(onlyApproved), w3 = train(holdout);
        System.out.printf("   v2 trained only on approved: %s%n                                %s%n", eval(w2, testA, T), recallBy(w2, testA, T));
        System.out.printf("   v2 trained with the holdout: %s%n                                %s%n", eval(w3, testA, T), recallBy(w3, testA, T));
    }
    static Data copy(Data s) { Data d = new Data(); d.x = s.x; d.y = s.y; d.kind = s.kind; d.wt = s.wt.clone(); return d; }
}
```

Real output (JDK 21):

```text
1) Imbalance: test set of 400,000 transactions, 2,008 fraud (0.50%)
   approve everything: accuracy 99.50%, recall 0%, cost $602,400 per 1M

2) Logistic regression trained on 400,000 period-A transactions; thresholds on a fresh period-A test set:
   t = 0.020  flagged  0.73%  precision  67.1%  recall  97.9%  cost $   48,713 per 1M
   t = 0.050  flagged  0.59%  precision  82.2%  recall  97.4%  cost $   31,800 per 1M
   t = 0.111  flagged  0.53%  precision  90.5%  recall  96.3%  cost $   30,113 per 1M
   t = 0.300  flagged  0.50%  precision  95.5%  recall  94.6%  cost $   35,775 per 1M
   t = 0.500  flagged  0.48%  precision  97.5%  recall  92.8%  cost $   45,000 per 1M
   t = 0.800  flagged  0.46%  precision  99.1%  recall  90.5%  cost $   57,638 per 1M
   cheapest threshold on a 0.01 grid: 0.07 ($29,925 per 1M); the break-even rule gives 0.111

3) Drift: period B, where 60% of fraud is a new gift-card pattern (old devices, mid-size amounts, at night, risky merchants)
   period-A model on period A at t = 0.111: flagged  0.53%  precision  90.5%  recall  96.3%  cost $   30,113 per 1M
                                         card testing 1007 of 1013 (99.4%)  account takeover 926 of 995 (93.1%)
   period-A model on period B at t = 0.111: flagged  0.26%  precision  79.1%  recall  41.0%  cost $  360,600 per 1M
                                         card testing 788 of 790 (99.7%)  gift-card pattern 30 of 1203 (2.5%)
   an analyst's rule "night and merchant risk > 0.6": flags 0.84%, precision 27.5%, catches 847 of 1203 gift-card frauds
   retrained on period-B labels (90+ days later): flagged  0.73%  precision  56.4%  recall  82.2%  cost $  154,013 per 1M
                                         card testing 783 of 790 (99.1%)  gift-card pattern 855 of 1203 (71.1%)

4) Feedback loop: the period-A model declines at t = 0.111, so declined transactions never get a fraud label
   declined 2,051 of 400,000; a 2% random holdout approves 48 of them anyway (each weighted x50)
   v2 trained only on approved: flagged  0.35%  precision  85.4%  recall  59.3%  cost $  253,050 per 1M
                                  card testing 233 of 1013 (23.0%)  account takeover 957 of 995 (96.2%)
   v2 trained with the holdout: flagged  0.52%  precision  91.6%  recall  95.5%  cost $   33,638 per 1M
                                  card testing 1006 of 1013 (99.3%)  account takeover 912 of 995 (91.7%)
```

What the run showed:
- **"Approve everything" is 99.50% accurate** and costs $602,400 per million transactions. Accuracy hides everything that matters; use precision, recall and cost.
- **The best threshold is far below 0.5.** At 0.5 the model cost $45,000 per million; at the break-even 0.111 it cost $30,113, and the cheapest point on a 0.01 grid was 0.07 at $29,925. The break-even rule assumes calibrated scores; checking the grid on recent data is how you find out how close it is.
- **Drift:** in period B the same model caught 41.0% of fraud (from 96.3%) and only 30 of 1,203 gift-card frauds (2.5%), because nothing it had learned described them. Cost went from $30,113 to $360,600 per million.
- **Rules are the fast fix:** "night and merchant risk > 0.6" caught 847 of 1,203 gift-card frauds, but at 27.5% precision; good enough for a review or 3-D Secure step for a few weeks, too blunt for declines.
- **Retraining needs labels, and labels need time:** retrained on period-B labels, the model caught 71.1% of the gift-card pattern (82.2% of all fraud). In production those labels mature 30 to 90 days later. A linear model also had limits here; a tree model would likely separate the pattern better, as I know it (not tried).
- **The feedback loop:** the period-A model declined 2,051 of 400,000 transactions, and declined transactions never get a chargeback. Retrained only on approved ones, the new model caught 23.0% of card testing (from 99.4%): the old model had declined nearly all of it, so the new one hardly saw it. With 48 would-be declines approved at random (2%) and weighted ×50 in training, recall came back to 95.5% overall and 99.3% for card testing. The holdout costs real fraud losses (it approves some fraud on purpose), so it is kept small and often sent to a 3-D Secure challenge instead of a plain approval.

## 10. Deep dive: staying inside the latency budget (timed)
> **In one line:** fetch features in parallel, stop waiting at a deadline and use defaults; a stall in any of five stores is common, so p99 is set by the slowest store.
>
> **Picture:** the bouncer asking five colleagues at once over the radio, and deciding without the one who doesn't answer in time.

`FraudCost` plans 300 requests, each reading 5 stores with a latency of 2 ms plus a random amount (1.5 ms on average) and a 40 ms stall 3% of the time (seeded, so the plan is the same in every run), then really sleeps those times: one store after another, all in parallel on virtual threads, and in parallel with a 15 ms budget after which a late read is abandoned and a default used. It then times scoring 1,000,000 transactions with a linear model and with 200 rules written as lambdas.

```java
import java.util.*; import java.util.concurrent.*; import java.util.function.*;
public class FraudCost {                                                        // timed: fetching features from 5 stores, and the cost of scoring
    static final int STORES = 5, REQ = 300; static final long BUDGET_MS = 15;
    static long[][] lat;                                                        // planned latency in microseconds per request and store (seeded)
    static void call(long us) { try { Thread.sleep(us / 1000, (int) (us % 1000) * 1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
    static String pct(long[] ns) { long[] s = ns.clone(); Arrays.sort(s); return String.format("p50 %5.1f ms  p99 %5.1f ms  max %5.1f ms", s[s.length / 2] / 1e6, s[(int) (s.length * 0.99)] / 1e6, s[s.length - 1] / 1e6); }
    public static void main(String[] a) throws Exception {
        Random r = new Random(5757); lat = new long[REQ][STORES]; int slowReq = 0, stalls = 0;
        for (int i = 0; i < REQ; i++) { boolean slow = false; for (int j = 0; j < STORES; j++) { long us = 2000 + (long) (-1500 * Math.log(1 - r.nextDouble())); if (r.nextDouble() < 0.03) { us += 40_000; slow = true; stalls++; } lat[i][j] = us; } if (slow) slowReq++; }
        System.out.printf("%d requests, each reading %d feature stores (2 ms + a random 1.5 ms average, and a 40 ms stall 3%% of the time); %d requests (%.1f%%) have at least one stall%n", REQ, STORES, slowReq, 100.0 * slowReq / REQ);
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) { final int q = i; ex.submit(() -> call(lat[q][0])).get(); }  // warm-up
            long[] seq = new long[REQ], par = new long[REQ], bud = new long[REQ]; int fallbacks = 0, reqWithFallback = 0;
            for (int i = 0; i < REQ; i++) { long t0 = System.nanoTime(); for (int j = 0; j < STORES; j++) call(lat[i][j]); seq[i] = System.nanoTime() - t0; }
            for (int i = 0; i < REQ; i++) {
                long t0 = System.nanoTime(); List<Future<?>> fs = new ArrayList<>(); for (int j = 0; j < STORES; j++) { final long us = lat[i][j]; fs.add(ex.submit(() -> call(us))); }
                for (Future<?> f : fs) f.get(); par[i] = System.nanoTime() - t0;
            }
            for (int i = 0; i < REQ; i++) {
                long t0 = System.nanoTime(), deadline = t0 + BUDGET_MS * 1_000_000; List<Future<?>> fs = new ArrayList<>(); for (int j = 0; j < STORES; j++) { final long us = lat[i][j]; fs.add(ex.submit(() -> call(us))); }
                int fb = 0; for (Future<?> f : fs) { try { f.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS); } catch (TimeoutException e) { fb++; f.cancel(true); } }  // late: use a default value
                bud[i] = System.nanoTime() - t0; fallbacks += fb; if (fb > 0) reqWithFallback++;
            }
            System.out.printf("  one after another      %s%n", pct(seq));
            System.out.printf("  in parallel            %s%n", pct(par));
            System.out.printf("  parallel, %d ms budget  %s  (%d requests used defaults, for %d reads; %d stalls were planned)%n", BUDGET_MS, pct(bud), reqWithFallback, fallbacks, stalls);
        }
        int n = 1_000_000; double[][] x = new double[n][8]; for (double[] v : x) for (int j = 0; j < 8; j++) v[j] = r.nextDouble();
        double[] w = new double[8]; for (int j = 0; j < 8; j++) w[j] = r.nextGaussian();
        List<Predicate<double[]>> rules = new ArrayList<>(); for (int k = 0; k < 200; k++) { final int f = k % 8; final double th = 0.99 + r.nextDouble() * 0.01; rules.add(v -> v[f] > th); }
        double sink = 0; long best1 = Long.MAX_VALUE, best2 = Long.MAX_VALUE; int hits = 0;
        for (int rep = 0; rep < 5; rep++) {
            long t0 = System.nanoTime(); for (double[] v : x) { double z = 0; for (int j = 0; j < 8; j++) z += w[j] * v[j]; sink += 1 / (1 + Math.exp(-z)); } best1 = Math.min(best1, System.nanoTime() - t0);
            t0 = System.nanoTime(); hits = 0; for (double[] v : x) { for (Predicate<double[]> p : rules) if (p.test(v)) { hits++; break; } } best2 = Math.min(best2, System.nanoTime() - t0);
        }
        System.out.printf("scoring %,d transactions (best of 5): logistic regression %.1f ns each; 200 rules as lambdas %.1f ns each (%,d matched a rule)%s%n", n, (double) best1 / n, (double) best2 / n, hits, sink > 0 ? "" : "");
    }
}
```

Real output (JDK 21):

```text
300 requests, each reading 5 feature stores (2 ms + a random 1.5 ms average, and a 40 ms stall 3% of the time); 37 requests (12.3%) have at least one stall
  one after another      p50  18.5 ms  p99  97.5 ms  max  99.6 ms
  in parallel            p50   6.0 ms  p99  47.6 ms  max  49.1 ms
  parallel, 15 ms budget  p50   6.0 ms  p99  15.3 ms  max  15.4 ms  (38 requests used defaults, for 41 reads; 40 stalls were planned)
scoring 1,000,000 transactions (best of 5): logistic regression 17.1 ns each; 200 rules as lambdas 348.4 ns each (75,074 matched a rule)
```

What 7 runs showed:
- **Sequential reads add up:** p50 18.5–18.7 ms and p99 97.3–97.8 ms.
- **Parallel reads take the slowest one:** p50 6.0–6.1 ms, but p99 47.5–47.8 ms, because 37 of 300 requests (12.3%) had at least one stalled store: with five stores, a 3% stall each hits 1 − 0.97⁵ ≈ 14% of requests.
- **A deadline caps the tail:** with a 15 ms budget, p99 was 15.3–15.4 ms and max 15.3–15.6 ms. 38 requests used defaults, for 41 reads: the 40 planned stalls plus 1 ordinary read, in every run. I checked the plan afterwards: 3 ordinary reads were planned above 12 ms (the longest at 14.9 ms), so with thread start-up and sleep overshoot, one ordinary read came back after the 15 ms deadline (most likely the 14.9 ms one, though the program doesn't log which). (In an earlier set of 7 runs, before I reworded one output line, it was 1 to 6 extra reads.) The design question then becomes what the default is: "unknown" (a neutral value the model was trained with) is safer than 0, which looks like a perfectly clean card.
- **Scoring is cheap:** 15.9–18.0 ns a transaction for the linear model and 133.3–373.4 ns for 200 rules (the rules' time varied a lot between runs, which I can't explain from this program; perhaps how the JIT compiled the lambda calls); even a model 1,000 times as costly would fit. Spend the budget on data, not on worrying about the model's speed.

## 11. Rules, model and review together
> **In one line:** lists first, then rules, then the model, then a decision band with an action for each.
>
> **Picture:** the banned list at the door, the house rules, then the bouncer's judgement, then a call to the manager.

| Stage | Example | Why |
|---|---|---|
| Lists | blocked card, device or IP; trusted repeat customer | instant, explainable |
| Hard rules | more than 20 attempts on a card in 10 minutes | known patterns, quick fixes for new ones |
| Model score | P(fraud) from 50 to hundreds of features | everything else, ranked |
| Bands | below 0.05 approve; 0.05 to 0.3 challenge (3-D Secure) or review; above 0.3 decline (example values) | each band's action costs differently |

- **Shadow mode first:** a new rule or model runs on live traffic and logs what it would have done; analysts compare it with the current one before it acts (Day 56's controlled rollout, applied to rules).
- **Challenges beat declines in the middle band:** a 3-D Secure step lets a real customer through and stops most fraud, as I know it, at the cost of some abandoned checkouts.
- **Fill the review queue to capacity, not to a fixed threshold:** with 120,000 reviews a day, send the 120,000 most uncertain, so analysts' time goes where it changes outcomes.

## 12. Labels, retraining and evaluation
> **In one line:** join late labels to logged features, train on mature windows, evaluate on later data, and watch the live metrics that don't need labels.
>
> **Picture:** the office reading last quarter's police reports against the door notebook.

- **Train on a mature window:** transactions old enough that most chargebacks have arrived (90 days here), with the features logged at decision time.
- **Evaluate forward in time:** train on months 1 to 6, test on month 7; a random split leaks future patterns into training and flatters the model.
- **Watch proxies that arrive fast:** score distribution, decline rate, rule hit rates, review verdicts (same day), customer complaints about declines. A sudden drop in the share of high scores can mean fraud moved to a pattern the model doesn't see (as in period B), not that fraud stopped.
- **Weight or sample the holdout correctly:** each holdout transaction stands for 1 / (holdout share) declined ones (×50 for 2%), as in section 9.
- **Version everything:** a decision must be explainable by its model, rules and feature versions months later, when the chargeback arrives.

## 13. Failures
> **In one line:** a fraud check that fails must fail towards letting customers pay, with simpler protection, and never towards counting things twice.
>
> **Picture:** the bouncer's radio dies; the door stays open with the banned list in hand.

- **Decision service down or slow:** the payment service times out and uses a fallback (lists and a few rules cached locally); log those payments for a later look.
- **A velocity shard down:** use defaults for those features (marked as missing), as with the 15 ms budget in section 10; alert, because card testing hides in that gap.
- **Counter double counting on retries:** key updates by `txn_id`; a retry storm must not make every card look like it is being tested.
- **A bad rule:** a typo that declines 30% of traffic; shadow mode, a decline-rate alarm and a one-click rollback stop it.
- **A bad model:** canary it on a small share of traffic, with an automatic rollback when the decline rate or score distribution moves too far.
- **The label pipeline stalls:** retraining silently uses fewer frauds; check label volume per day before each training run.

## 14. Java built-ins used today, explained
> **In one line:** the JDK pieces the four programs use.
>
> **Picture:** the tools in the bouncer's pocket.

- **`ArrayDeque<Long>`:** the exact sliding window: append each use, drop from the front what has left the window.
- **Ring arrays of buckets:** `long[] start, n` indexed by `(t / b) % k`; a bucket whose start is stale is reset when it is reused.
- **`Random(seed)`, `nextGaussian`, `-mean * log(1 - u)`:** reproducible synthetic data; the last gives exponential waiting times and distances.
- **Newton's method for logistic regression:** gradient and Hessian sums over the data, a small 8 × 8 linear solve per step, 25 steps.
- **`Executors.newVirtualThreadPerTaskExecutor()`:** one cheap thread per store read; `Future.get(timeout)` and `cancel(true)` give up on a late one.
- **`Thread.sleep(ms, ns)`:** stands in for a network read of a planned length.
- **`Predicate<double[]>`:** rules as small functions over a feature array.

## 15. Common mistakes
> **In one line:** the ways fraud systems look good on a dashboard and fail in production.
>
> **Picture:** a bouncer praised for a quiet night while the trouble came in through the back.

- Reporting accuracy (99.50% for "approve everything").
- Using 0.5 as the threshold instead of the costs.
- Fixed windows for velocity, which let a burst through at each boundary.
- Updating counters only from a slow stream, so fast card testing is invisible until it is over.
- Recomputing training features from today's data instead of logging them at decision time.
- Training only on approved transactions, with no holdout.
- Random train/test splits instead of forward-in-time ones.
- Waiting for every feature store, so the slowest store sets p99.
- Treating a missing feature as 0.
- Rules that go live without shadow mode.

## 16. Every-corner checklist
> **In one line:** what to check before saying "the fraud check is done".
>
> **Picture:** the club's opening checklist.

- A decision, score and reasons for every transaction, idempotent by `txn_id`.
- A fallback when the service is slow or down, owned by the caller.
- Velocity counters per entity, sliding, bucketed, with short windows updated inline.
- Declined attempts counted too.
- Parallel feature reads with a deadline and explicit "missing" defaults.
- Thresholds set by cost and review capacity, with bands and actions.
- Rules editable by analysts, shadow first, versioned, quick to roll back.
- Features logged at decision time; training on mature labels; evaluation forward in time.
- A small holdout for unbiased labels.
- Drift monitors: score distribution, decline rate, rule hit rates, label volume.
- Audit: model, rule and feature versions with every decision.

## 17. Interview questions with answers
> **In one line:** short answers, with today's numbers.
>
> **Picture:** flash cards.

1. **How do you compute "transactions in the last hour" for millions of cards?** Bucketed sliding windows per entity in a sharded in-memory store; 1-minute buckets differed from exact on 0.62% of transactions in the run, with fixed memory per entity.
2. **Why not fixed windows?** A burst across the boundary passes: 10 approved against a limit of 5.
3. **Our model is 99.9% accurate. Is it good?** Unknown: "approve everything" is that accurate at 0.1% fraud. Ask for precision, recall and cost at the chosen threshold.
4. **How do you pick the threshold?** From costs: decline when P(fraud) × loss > (1 − P) × false-decline cost; 0.111 for $120 against $15, near the run's cheapest 0.07 and much better than 0.5. Then respect review capacity.
5. **How do you stay inside 100 ms?** Parallel reads, a deadline with defaults, in-process rules and model; parallel p99 was set by stalls until a 15 ms budget capped it.
6. **Labels arrive 60 days late. What do you do in the meantime?** Rules and analyst reviews for new patterns, fast proxy metrics, and retraining on mature windows.
7. **What is the feedback loop problem?** You never see the outcome of declined transactions, so retraining on approved ones forgets what you blocked; card testing recall fell to 23.0% in the run, and a 2% holdout restored it.
8. **Rules or models?** Both: rules for known patterns and quick fixes (847 of 1,203 new-pattern frauds caught by one rule), models for ranking everything else.
9. **What if the fraud service is down?** Payments continue on a local fallback; declining everything is worse.
10. **How do you roll out a new model?** Shadow, then a small canary with decline-rate guardrails, then the rest; compare cost on the same traffic.

## 18. Scenario-based questions
> **In one line:** short production stories; say what you would check first.
>
> **Picture:** the fraud team's chat on a bad Monday.

1. **"Chargebacks doubled this month, but the model's scores look normal."** A new pattern the model scores low (period B). Look at the confirmed frauds' features, write a rule for review, and plan retraining when labels mature.
2. **"Declines jumped from 2% to 9% an hour ago."** A rule or model change, or a feature broke (a store returning 0s or defaults). Check recent deploys, feature missing rates, and roll back.
3. **"Card testing got through: 200 attempts on one card in 2 minutes."** Counters updated from a lagging stream, or attempts that were declined weren't counted; move short windows inline and count every attempt.
4. **"The new model looked great offline and worse live."** A leak in training features (recomputed after the fact), a random split, or training only on approved data; compare with logged features and a forward split.
5. **"p99 of the fraud call went from 40 ms to 140 ms."** One feature store's tail; check per-store latency, and enforce the deadline with defaults.
6. **"Analysts can't keep up with the review queue."** The review band is set by threshold, not capacity; send only as many as they can handle, and move the rest to challenges.

## 19. Practice tasks and quick revision
> **In one line:** the practice set has estimates, model answers and six coding problems on windows, thresholds and decision bands; the revision list is six lines.
>
> **Picture:** a cue card to read on the way to the interview.

Practice: [day-57-practice-problems.md](day-57-practice-problems.md).

Quick revision:
- Approve, review or decline in tens of milliseconds; fail open to simple rules.
- Velocity: bucketed sliding windows per entity; short ones inline; count declined attempts.
- Judge by cost at a threshold, not accuracy; the threshold comes from the costs.
- Parallel feature reads with a deadline and "missing" defaults.
- Rules for speed, a model for ranking, shadow before live.
- Labels are late and biased: mature windows, forward evaluation, a small holdout.
