# System Design Day 85: A Price Tracker With Price-Drop Alerts, like CamelCamelCamel, Keepa or Google Shopping's price tracking (re-fetching 300 million product pages on a budget of 870 million fetches a day, storing each product's price history, and telling 40 million users when a price falls under their target, once and not forty times; with the same fetch budget, fetching every product equally often saw 52.3% of price drops before they ended, fetching in proportion to how often a price changes saw 79.9%, and splitting the budget by the formula for the chance of catching a change saw 85.9% of the drops that watchers cared about)

**Goal:**
- Design a price tracker: **choosing which product pages to re-fetch** with a fixed fetch budget, **extracting the price** and spotting a change, **storing price history** for charts and "lowest price in 30 days" badges, **matching a drop against millions of alerts**, and **notifying** each user once per real deal.
- Know the trade-offs: fetching uniformly against by change rate against by interest; learning change rates against assuming them; notifying on every low reading against once with re-arming and hysteresis; storing every fetch against only changes; scanning alerts against an index by target price; scraping pages against store APIs and feeds.
- Ready for: "Design CamelCamelCamel", "Design a price-drop alert system", "How do you decide how often to crawl each page?", "How do you avoid spamming users when a price flaps?", "How do you find which alerts a new price triggers?", "How do you store price history cheaply?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No store was fetched and no real product, price or user data was involved: volumes, change rates, watcher counts, prices and jitter are assumptions fed to arithmetic or to seeded simulations. What I say about real products and stores (CamelCamelCamel, Keepa, Google Shopping, Amazon, the EU's 30-day rule) is as I know it.
- `PriceEstimates` and `PriceSim` print the same output every run: the same md5 on 6 runs (`cb546dc7` and `7c8d9ab1`), and the pasted outputs are a 7th.
- `PriceBench` times three ways of finding the alerts a price drop crosses; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulations (`PriceSim`):**
  - **A, the refresh budget:** 20,000 products; each price changes at its own rate (a lognormal around 0.3 changes a day, σ 1.5, so a few change many times a day and most every few days), each change is a drop or a rise with equal chance, and lasts until the next change. Watchers per product follow a power law (1 to 2,001). The budget is 2 fetches per product per day on average, with every product fetched at least once a week. A product is fetched at even intervals from a random start. A drop is **seen** if some fetch happens before the price changes again; I count drops seen, weighted by watchers and unweighted, and the delay from drop to fetch. All seven policies see exactly the same 14 days of changes (the same seed and the same draws).
  - **The "learned rates" policy** doesn't know the true rates: it first watches 7 days of uniform fetching (14 half-day intervals), where an interval shows a change with chance 1 − e^(−rate/2), and estimates rate = −ln(1 − p) / 0.5 from the share p of intervals that showed one (with p = (changes + 0.5) / 15 so it is never 0 or 1).
  - **B, when to notify:** 2,000 alerts, each on a product with a usual price of 20–500 and a target 8–20% below it. A fetch every 6 hours for 60 days; at each fetch, with chance 3%, a sale starts or ends or the usual price moves (to 75–105% of the original); each fetched price jitters about 1% around that level (repricing bots). A **sale** is a stretch when the level itself is at or under the target and some fetched price showed it. Five notification policies.
  - **C, history storage:** the products of A fetched twice a day for 14 days; four ways of storing the points.
- **What I changed after a run:**
  - **The first notification table counted "dips":** any run of fetched prices under the target. With 1% jitter around a level near the target, one sale looked like many dips, and the policy with hysteresis seemed to miss 58% of them. The table now counts **sales** (the level under the target) and, separately, notes caused by jitter alone.
  - **The first summary line printed the assumed median change rate (0.30) as if measured;** it now computes the sample median (0.31).
  - **The first timed program counted matching alerts without visiting them,** so a sorted array looked free; each way now visits every crossed alert and adds up its id, which is what firing them costs, and it looks only for alerts crossed by this drop (target between the new and the old price).
- **What the runs showed:**
  - **Sizing:** 300 million tracked pages at 1, 4 or 24 fetches a day are 870 million fetches a day, about 10,000 a second, 92 TB of downloads a day; only changes need storing (1.6 TB a year against 20 TB for every fetch); 320 million alerts are 38 GB.
  - **Refresh budget:** uniform saw 52.3% of drops (54.5% weighted by watchers); in proportion to change rate 79.9% (80.5%); in proportion to watchers only 43.6% (64.1%); water-filling on the catch formula 77.8% (85.9%); water-filling on rates learned in a week 72.3% (82.7%).
  - **Notifications:** notifying at every low reading sent 75.16 notes per alert in 60 days (41.71 per sale); once and re-armed above the target 5.62; re-armed only 3% above the target 2.36 (0.95 per sale, 94.0% of sales notified); adding "two fetches in a row under" cut notes caused by jitter alone from 30.7% to 11.9%.
  - **History:** storing on change kept 150,490 of 560,000 points (3.7 times fewer) with nothing lost; a daily heartbeat point doubled that; ignoring moves under 1% saved a little more but got the 14-day low wrong for 4.3% of products.
  - **Timed:** with 200,000 alerts on one product, scanning them all took 424,417–462,440 ns per drop; a `TreeMap` keyed by target 9,569–11,219 ns; a sorted array with two binary searches 951–1,061 ns, most of it visiting the 8,600 alerts crossed.
- It builds on Day 3 (caching), Day 6 (event-driven design), Day 14 (notifications), Day 19 (job scheduling), Day 23 (the web crawler: politeness, fetching, parsing), Day 28 (metrics), Day 29 (the partitioned log), Day 48 (search), Day 74 (time-series storage) and Day 84 (idempotent events and notifications once per milestone).

---

## 1. The problem
> **In one line:** watch hundreds of millions of prices that change at very different speeds, with far fewer fetches than you'd like, and tell each person once when the price they want arrives.
>
> **Picture:** a market inspector with a limited number of shop visits a day, a notebook of prices per stall, and a pile of postcards from shoppers saying "tell me when the kettle is under ₹2,000".

- **What users do:** paste a product link (or install a browser extension), see its price history chart, set a target price or "any drop of 10%", get an email or push when it happens, and click through to buy (the store pays an affiliate fee, which is how such sites usually earn, as I know it).
- **What the system stores:** products (store, URL, identifiers), price observations, alerts, notifications sent, and per-product scheduling state (when fetched, how often it changes, how many watch it).
- **What makes it hard:** fetching is the scarce resource (bandwidth, proxies, stores' rate limits and bot defences); prices change at wildly different rates; deals can last minutes; repricing bots make prices jitter around a target; a popular product can have hundreds of thousands of alerts.
- **Out of scope today:** price comparison across stores (matching the same product in different shops), coupons, and the browser extension itself.

## 2. Key definitions
> **In one line:** product page, fetch, fetch budget, change rate, catch probability, freshness, alert, target, crossing, re-arm, hysteresis, price history point, heartbeat.
>
> **Picture:** the labels in the inspector's notebook.

- **Product page:** one URL at one store, with a store id (ASIN, SKU) and sometimes a global id (GTIN/EAN, UPC) that links the same product across stores.
- **Fetch:** downloading the page (or calling the store's API) and extracting the current price, availability and seller.
- **Fetch budget:** the number of fetches a day the system can afford, set by bandwidth, proxy cost, CPU for parsing and each store's tolerance.
- **Change rate (λ):** how many times a day a product's price changes, on average. Unknown; estimated from what fetches see.
- **Catch probability:** the chance that a change is seen before the next change replaces it. Fetching every T days with changes arriving at random (Poisson) at rate λ, it is (1 − e^(−λT)) / (λT): near 1 when λT is small, about 1/(λT) when it's large.
- **Freshness:** a different goal: the share of time the stored price equals the real one. Optimising it gives a different answer from catching drops (section 8).
- **Alert:** `(user, product, target price or a percentage, channel)`. **Crossing:** a new price at or under the target while the old one was above it.
- **Re-arm:** making an alert able to fire again after it fired. **Hysteresis:** re-arming only when the price rises clearly above the target (here 3%), so a price flapping around the target doesn't fire again and again.
- **Price history point:** `(product, time, price, availability)`. **On-change storage** writes a point only when the price differs from the last one; a **heartbeat** point is written anyway after some time so you can tell "unchanged" from "not fetched".

## 3. Step 1: requirements
> **In one line:** show an accurate history, catch most drops quickly within a fixed fetch budget, notify once per real deal, and stay polite to stores.
>
> **Picture:** the inspector's job description.

- **Functional:**
  - Add a product by URL; show the current price, a history chart (1 month to all time) and the lowest, highest and average price.
  - Alerts: a target price, a percentage drop, or "back in stock"; per user, with channels (email, push) and quiet hours.
  - Notify when a fetched price crosses a target; link to the product (with an affiliate tag).
  - Popular lists: biggest drops today, products at their 90-day low.
- **Non-functional:**
  - **Fetch budget:** a fixed number of fetches a day; spend it where drops matter.
  - **Detection delay:** for popular products, minutes to an hour; for the long tail, a day is acceptable.
  - **Correctness:** never alert on a price the store didn't show (bad extraction, a different seller, a different variant); no repeated alerts for one deal.
  - **Scale:** hundreds of millions of products, tens of millions of users and alerts; reads of history pages in the thousands a second.
  - **Politeness and legality:** respect robots rules and rate limits per store; prefer official APIs and feeds where they exist.

## 4. Step 2: estimates
> **In one line:** products times fetch frequency give the budget; fetches times page size give the bandwidth; only changes need storing; alerts are small.
>
> **Picture:** the inspector's notebook on the first page.

```java
public class PriceEstimates {                                                   // Day 85: sizing a price tracker with price-drop alerts (assumptions are written here; nothing is measured)
    public static void main(String[] a) {
        double products = 300e6, users = 40e6, alertsPer = 8, hot = 0.05, warm = 0.25;
        System.out.println("assumptions: 300,000,000 tracked product pages across stores; 40,000,000 users with 8 alerts each; 5% of products hot (refreshed every hour),");
        System.out.println("  25% warm (every 6 hours), 70% cold (once a day); a fetch is 150 KB of HTML (or a 2 KB API reply for 30% of fetches); a price changes on 8% of fetches;");
        System.out.println("  3% of changes are drops that cross some alert's target; 64 bytes per stored price point; 120 bytes per alert; page views 200,000,000 a day, peak 3x");
        double fetches = products * (hot * 24 + warm * 4 + (1 - hot - warm) * 1), fS = fetches / 86400;
        System.out.printf("fetches: %,.0f a day = %,.0f a second (spread evenly by the scheduler; this is a budget, not a peak)%n", fetches, fS);
        double bytes = fetches * (0.7 * 150e3 + 0.3 * 2e3);
        System.out.printf("download: %,.0f TB a day = %,.1f Gbit/s on average%n", bytes / 1e12, bytes * 8 / 86400 / 1e9);
        double changes = fetches * 0.08, crossings = changes * 0.03;
        System.out.printf("price changes seen: %,.0f a day (%,.0f a second); drops crossing a target: %,.0f a day%n", changes, changes / 86400, crossings);
        double alerts = users * alertsPer;
        System.out.printf("alerts: %,.0f; %,.0f GB at 120 bytes each (fits on one database shard group, indexed by product and target)%n", alerts, alerts * 120 / 1e9);
        double perProduct = alerts / products;
        System.out.printf("alerts per product on average %.2f; most products have none, a few hot ones have 100,000+%n", perProduct);
        double pointsOnChange = changes * 365, pointsAll = fetches * 365;
        System.out.printf("price history for a year: every fetch %,.0f points = %,.1f TB; only changes %,.0f points = %,.2f TB (%.1fx less)%n", pointsAll, pointsAll * 64 / 1e12, pointsOnChange, pointsOnChange * 64 / 1e12, pointsAll / pointsOnChange);
        double views = 200e6, vS = views / 86400 * 3;
        System.out.printf("price-history page and chart reads: %,.0f a second at peak%n", vS);
        double notes = crossings * 10;                                          // assumed: a drop that crosses a target crosses 10 users' targets on average (popular products dominate)
        System.out.printf("notifications if each crossing reaches 10 users on average: %,.0f a day (%,.0f a second on average; %.2f per user a day)%n", notes, notes / 86400, notes / users);
    }
}
```

Real output (JDK 21):

```text
assumptions: 300,000,000 tracked product pages across stores; 40,000,000 users with 8 alerts each; 5% of products hot (refreshed every hour),
  25% warm (every 6 hours), 70% cold (once a day); a fetch is 150 KB of HTML (or a 2 KB API reply for 30% of fetches); a price changes on 8% of fetches;
  3% of changes are drops that cross some alert's target; 64 bytes per stored price point; 120 bytes per alert; page views 200,000,000 a day, peak 3x
fetches: 870,000,000 a day = 10,069 a second (spread evenly by the scheduler; this is a budget, not a peak)
download: 92 TB a day = 8.5 Gbit/s on average
price changes seen: 69,600,000 a day (806 a second); drops crossing a target: 2,088,000 a day
alerts: 320,000,000; 38 GB at 120 bytes each (fits on one database shard group, indexed by product and target)
alerts per product on average 1.07; most products have none, a few hot ones have 100,000+
price history for a year: every fetch 317,550,000,000 points = 20.3 TB; only changes 25,404,000,000 points = 1.63 TB (12.5x less)
price-history page and chart reads: 6,944 a second at peak
notifications if each crossing reaches 10 users on average: 20,880,000 a day (242 a second on average; 0.52 per user a day)
```

- **Fetching is the system:** 870 million fetches a day is about 10,000 a second, around the clock, and 92 TB a day of downloads (8.5 Gbit/s on average). Parsing that much HTML takes hundreds of cores; this is where the money goes, so the scheduler deciding *what* to fetch is the most valuable component.
- **Storage is cheap if you store changes:** a price changes on only 8% of fetches here, so 1.63 TB a year of points instead of 20.3 TB (12.5 times less).
- **Alerts are small but skewed:** 320 million alerts are 38 GB, about one per product on average, yet popular products carry 100,000 or more; matching must be fast for those (section 12).
- **Notifications:** about 21 million a day, 0.52 per user a day; more than that and users switch alerts off.

## 5. Step 3: the API
> **In one line:** products by URL, history by product, alerts per user, and an internal fetch-result feed.
>
> **Picture:** the inspector's counter, notebook and post box.

- **Products:**
  - `POST /v1/products {url}` normalises the URL (store, store id, variant), returns `{productId}`, creating the product and scheduling a first fetch if new.
  - `GET /v1/products/{id}?range=90d` returns `{current, low, high, avg, points[]}`, with points down-sampled to the chart's width (section 10).
- **Alerts:**
  - `POST /v1/alerts {productId, target | dropPercent | backInStock, channel}` returns `{alertId}`; `GET /v1/users/me/alerts`; `DELETE /v1/alerts/{id}`.
  - Unsubscribe links in every notification work without signing in (a signed token).
- **Internal:** fetchers publish `PriceObserved {productId, fetchedAt, price, currency, availability, seller, extractor_version}` to a log partitioned by product; the scheduler and the alert matcher consume it.
- **Abuse:** adding products is rate-limited per user; URLs are checked against an allow-list of supported stores, so the fetchers can't be pointed at arbitrary sites (a server-side request forgery risk).

## 6. Step 4: the data model
> **In one line:** products with their scheduling state, price points keyed by product and time, alerts indexed by product and target, and a record of notifications sent.
>
> **Picture:** the stall register, the price notebook, the postcard file and the post-out book.

- **products:** `product_id, store, store_item_id, url, gtin, title, image, currency, last_price, last_fetched_at, next_fetch_at, est_change_rate, watchers, fetch_interval, fail_count`.
- **price_points** (time-series, Day 74): key `(product_id, time)`, value `price, availability, seller`; written on change, plus `last_fetched_at` on the product row for "checked but unchanged" (section 10).
- **alerts:** `alert_id, user_id, product_id, target_price, kind, channel, armed, last_fired_at, created_at`; index `(product_id, target_price)` so a drop reads only the alerts whose target lies between the new and the old price.
- **notifications_sent:** `alert_id, observation_id, sent_at`: makes notification idempotent (Day 84).
- **users:** contact, channels, quiet hours, locale and currency.

## 7. Step 5: the high-level design
> **In one line:** a scheduler picks due products, a fetcher fleet downloads and extracts prices, a change detector writes history and publishes drops, an alert matcher finds crossed alerts, and a notifier sends them.
>
> **Picture:** a dispatcher handing out stall visits, inspectors who write down prices, a clerk who updates the notebook, and a postman with a list.

- **Scheduler:** keeps each product's `next_fetch_at` in a priority queue (or time buckets, Day 19), and hands due products to fetchers within each store's rate limit. After every fetch it updates the change-rate estimate and recomputes the interval (section 8).
- **Fetchers:** stateless workers per store, with per-store concurrency limits, proxies where allowed, retries with backoff, and an extractor per store (an API call, structured data on the page, or HTML parsing), versioned so bad extractions can be found and replayed.
- **Change detector:** consumes observations per product (partitioned log, Day 29); validates (same currency, same seller kind, not a 99% "drop" from a parse error); if the price changed, writes a point, updates `last_price`, and publishes `PriceChanged {old, new}`.
- **Alert matcher:** for a drop, reads alerts with `new ≤ target < old` from the index (section 12), skips disarmed ones, and emits a notification task per alert; re-arms alerts when the price rises above target × 1.03 (section 9).
- **Notifier:** Day 14's system; deduplicates by `(alert, observation)`, applies quiet hours and a per-user daily cap, and sends.
- **Read path:** history pages read a cache of down-sampled series per product and range; the chart for a popular product is cached for minutes.

## 8. Deep dive: spending the fetch budget
> **In one line:** fetch more often where prices change more and more people watch, but with diminishing returns: past a point, extra fetches of a fast product catch little that you weren't catching already.
>
> **Picture:** the inspector visits the market's busiest stalls several times a day and the quiet ones once a week, and checks whether the extra visits still find anything new.

```java
import java.util.*;

public class PriceSim {                                                         // Day 85: seeded simulations of a price tracker (all inputs are assumptions)
    // ---------- A: who to re-fetch, with a fixed budget of fetches ----------
    static final int N = 20_000; static final double BUDGET = 2.0, FLOOR = 1.0 / 7, DAYS = 14;   // fetches per product per day on average; every product at least weekly
    static double[] lam = new double[N], w = new double[N];                      // true changes per day; watchers
    static double catchShare(double l, double f) { double x = l / f; return x < 1e-9 ? 1 : (1 - Math.exp(-x)) / x; }   // chance a change is seen before the next one, fetching every 1/f days
    static double[] scaled(double[] weight) {                                    // the floor for everyone, the rest of the budget in proportion to weight
        double sum = 0; for (double x : weight) sum += x; double rest = (BUDGET - FLOOR) * N; double[] f = new double[N];
        for (int i = 0; i < N; i++) f[i] = FLOOR + rest * weight[i] / sum; return f;
    }
    static double[] waterFill(double[] l) {                                      // maximise sum of w * f * (1 - e^(-l/f)): every product's marginal gain equal to mu
        double lo = 1e-12, hi = 1e6; double[] f = new double[N];
        for (int it = 0; it < 100; it++) {
            double mu = Math.sqrt(lo * hi), tot = 0;
            for (int i = 0; i < N; i++) { f[i] = fFor(l[i], w[i], mu); tot += f[i]; }
            if (tot > BUDGET * N) lo = mu; else hi = mu;
        }
        return f;
    }
    static double fFor(double l, double wi, double mu) {                         // solve w * (1 - (1 + x) e^-x) = mu for x = l / f, then f = max(floor, l / x)
        double target = mu / wi; if (target >= 1) return FLOOR;
        double a = 0, b = 60; for (int k = 0; k < 60; k++) { double x = (a + b) / 2; if (1 - (1 + x) * Math.exp(-x) < target) a = x; else b = x; }
        return Math.max(FLOOR, l / ((a + b) / 2));
    }
    static String evaluate(String name, double[] f, long seed) {                 // simulate 14 days of changes against a fetch schedule
        Random r = new Random(seed); double wDrops = 0, wCaught = 0, wDelay = 0, drops = 0, caught = 0;
        for (int i = 0; i < N; i++) {
            double T = 1 / f[i], phase = r.nextDouble() * T, t = -Math.log(1 - r.nextDouble()) / lam[i];
            while (t < DAYS) {
                double next = t - Math.log(1 - r.nextDouble()) / lam[i]; boolean drop = r.nextBoolean();
                if (drop) {
                    double fetch = t <= phase ? phase : phase + Math.ceil((t - phase) / T) * T;
                    drops++; wDrops += w[i];
                    if (fetch < next) { caught++; wCaught += w[i]; wDelay += w[i] * (fetch - t) * 24; }
                }
                t = next;
            }
        }
        return String.format("   %-42s %6.1f%%            %6.1f%%            %5.1f h", name, 100 * wCaught / wDrops, 100 * caught / drops, wDelay / wCaught);
    }

    // ---------- B: when to notify ----------
    static String alerts(String name, int policy) {
        Random r = new Random(852); int A = 2000, steps = 60 * 4; long notes = 0, quick = 0, sales = 0, salesNoted = 0, jitterNotes = 0;
        for (int a = 0; a < A; a++) {
            double base = 20 + r.nextInt(480), level = base, target = Math.round(base * (0.80 + 0.12 * r.nextDouble()) * 100) / 100.0;
            boolean armed = true, dead = false, inSale = false, saleNoted = false, saleSeen = false; int last = -1000, run = 0;
            for (int s = 0; s < steps; s++) {                                    // a fetch every 6 hours for 60 days
                if (r.nextDouble() < 0.03) level = base * (0.75 + 0.30 * r.nextDouble());   // a sale starts or ends, or the usual price moves
                double price = Math.round(level * (1 + 0.012 * r.nextGaussian()) * 100) / 100.0;   // repricing bots jitter about 1%
                boolean below = price <= target, sale = level <= target;          // "sale": the price without jitter is at or under the target
                if (sale && !inSale) { inSale = true; saleNoted = false; saleSeen = false; }
                if (!sale && inSale) { inSale = false; if (saleSeen) { sales++; if (saleNoted) salesNoted++; } }
                if (sale && below) saleSeen = true;
                run = below ? run + 1 : 0; boolean notify = false;
                switch (policy) {
                    case 0 -> notify = below;                                    // every fetch at or under the target
                    case 1 -> { if (below && armed) { notify = true; armed = false; } if (!below) armed = true; }
                    case 2 -> { if (below && armed) { notify = true; armed = false; } if (price > target * 1.03) armed = true; }
                    case 3 -> { if (run >= 2 && armed) { notify = true; armed = false; } if (price > target * 1.03) armed = true; }   // confirmed by a second fetch 6 hours later
                    default -> { if (below && !dead) { notify = true; dead = true; } }
                }
                if (notify) { notes++; if (s - last < 4) quick++; last = s; if (sale) saleNoted = true; else jitterNotes++; }
            }
            if (inSale && saleSeen) { sales++; if (saleNoted) salesNoted++; }
        }
        return String.format("   %-40s %6.2f      %6.2f          %5.1f%%             %5.1f%%          %5.1f%%", name, notes / (double) A, (notes - jitterNotes) / (double) sales, 100.0 * quick / Math.max(1, notes), 100.0 * salesNoted / sales, 100.0 * jitterNotes / Math.max(1, notes));
    }

    public static void main(String[] args) {
        Random r = new Random(851);
        for (int i = 0; i < N; i++) { lam[i] = 0.3 * Math.exp(1.5 * r.nextGaussian()); w[i] = Math.floor(2000.0 / Math.pow(1 + r.nextInt(N), 0.9)) + 1; }
        double lsum = 0, wsum = 0, fast = 0, wmax = 0; for (int i = 0; i < N; i++) { lsum += lam[i]; wsum += w[i]; wmax = Math.max(wmax, w[i]); if (lam[i] > 2) fast++; }
        System.out.printf("A. refresh budget: %,d products, %.0f fetches per product per day on average (at least one a week each), %.0f days%n", N, BUDGET, DAYS);
        double[] ls = lam.clone(); Arrays.sort(ls);
        System.out.printf("   changes per day: median %.2f, mean %.2f, %.1f%% change more than twice a day; watchers 1-%,.0f, %,.0f in total; half the changes are drops%n", (ls[N / 2 - 1] + ls[N / 2]) / 2, lsum / N, 100 * fast / N, wmax, wsum);
        System.out.println("   policy                                     drops seen (by watchers)   drops seen (all)   delay (by watchers)");
        double[] ones = new double[N]; Arrays.fill(ones, 1); double[] sq = new double[N]; for (int i = 0; i < N; i++) sq[i] = Math.sqrt(w[i] * lam[i]);
        double[] wl = new double[N]; for (int i = 0; i < N; i++) wl[i] = w[i] * lam[i];
        double[][] pol = { ones, lam, w, wl, sq };
        String[] pn = { "uniform", "in proportion to change rate", "in proportion to watchers", "in proportion to watchers x rate", "in proportion to sqrt(watchers x rate)" };
        for (int k = 0; k < pol.length; k++) System.out.println(evaluate(pn[k], scaled(pol[k]), 8510));
        System.out.println(evaluate("water-filling on the catch formula", waterFill(lam), 8510));
        double[] est = new double[N]; Random lr = new Random(8511); int under = 0;  // learn rates first: 7 days of uniform fetching (14 fetches), count intervals with a change
        for (int i = 0; i < N; i++) {
            int n = 14, k = 0; for (int j = 0; j < n; j++) if (lr.nextDouble() < 1 - Math.exp(-lam[i] * 0.5)) k++;
            double p = (k + 0.5) / (n + 1.0); est[i] = -Math.log(1 - p) / 0.5; if (est[i] < lam[i] / 2) under++;
        }
        System.out.println(evaluate("water-filling on rates learned in 7 days", waterFill(est), 8510));
        System.out.printf("   (learned rates: %.1f%% of products under half their true rate; a product that changed in all 14 intervals is capped at %.1f a day)%n", 100.0 * under / N, -Math.log(1 - 14.5 / 15) / 0.5);
        double[] wf = waterFill(lam); int floorCount = 0; double maxF = 0; for (double x : wf) { if (x <= FLOOR + 1e-9) floorCount++; maxF = Math.max(maxF, x); }
        System.out.printf("   water-filling left %.1f%% of products at the weekly floor; the most-fetched product got %.1f fetches a day%n", 100.0 * floorCount / N, maxF);

        System.out.println("B. when to notify: 2,000 alerts with targets 8-20% under the usual price, a fetch every 6 hours for 60 days, prices jittering about 1%");
        System.out.println("   policy                                   per alert   per sale seen   within 24 h of the last   sales notified   notes from jitter alone");
        String[] bn = { "every fetch at or under the target", "once, re-armed when back above target", "once, re-armed above target + 3%", "+3% re-arm, 2 fetches in a row under", "once ever" };
        for (int k = 0; k < 5; k++) System.out.println(alerts(bn[k], k));

        System.out.println("C. price history: the products of A fetched uniformly (2 a day) for 14 days");
        Random hr = new Random(853); long all = 0, onChange = 0, beat = 0, lossy = 0, wrongLow = 0;
        for (int i = 0; i < N; i++) {
            double price = Math.round((20 + 480 * hr.nextDouble()) * 100) / 100.0, last = price, kept = price, low = price, lowLossy = price; int lastStored = 0;
            all++; onChange++; beat++; lossy++;                                  // the first fetch is always stored
            for (int s = 1; s < 28; s++) {                                       // 27 more fetches, 12 hours apart
                if (hr.nextDouble() < 1 - Math.exp(-lam[i] * 0.5)) price = Math.round(price * (1 + 0.08 * hr.nextGaussian()) * 100) / 100.0;
                all++; low = Math.min(low, price);
                if (price != last) { onChange++; beat++; lastStored = s; } else if (s - lastStored >= 2) { beat++; lastStored = s; }   // heartbeat: a point at least once a day
                if (Math.abs(price - kept) / kept >= 0.01) { lossy++; kept = price; lowLossy = Math.min(lowLossy, price); }       // lossy: only moves of 1% or more
                last = price;
            }
            if (low != lowLossy) wrongLow++;
        }
        System.out.printf("   every fetch: %,d points; on change: %,d (%.1fx fewer); on change + one a day: %,d; on a move of 1%% or more: %,d, with a wrong 14-day low for %.1f%% of products%n",
                all, onChange, all / (double) onChange, beat, lossy, 100.0 * wrongLow / N);
    }
}
```

Real output (JDK 21):

```text
A. refresh budget: 20,000 products, 2 fetches per product per day on average (at least one a week each), 14 days
   changes per day: median 0.31, mean 0.93, 10.7% change more than twice a day; watchers 1-2,001, 43,698 in total; half the changes are drops
   policy                                     drops seen (by watchers)   drops seen (all)   delay (by watchers)
   uniform                                      54.5%              52.3%              4.8 h
   in proportion to change rate                 80.5%              79.9%              4.8 h
   in proportion to watchers                    64.1%              43.6%              3.2 h
   in proportion to watchers x rate             82.4%              69.1%              3.5 h
   in proportion to sqrt(watchers x rate)       79.9%              69.5%              2.3 h
   water-filling on the catch formula           85.9%              77.8%              3.5 h
   water-filling on rates learned in 7 days     82.7%              72.3%              3.3 h
   (learned rates: 9.4% of products under half their true rate; a product that changed in all 14 intervals is capped at 6.8 a day)
   water-filling left 17.5% of products at the weekly floor; the most-fetched product got 158.8 fetches a day
B. when to notify: 2,000 alerts with targets 8-20% under the usual price, a fetch every 6 hours for 60 days, prices jittering about 1%
   policy                                   per alert   per sale seen   within 24 h of the last   sales notified   notes from jitter alone
   every fetch at or under the target        75.16       41.71           96.0%             100.0%            4.2%
   once, re-armed when back above target      5.62        1.96           24.6%              98.6%           39.7%
   once, re-armed above target + 3%           2.36        0.95            1.0%              94.0%           30.7%
   +3% re-arm, 2 fetches in a row under       1.86        0.95            0.0%              94.2%           11.9%
   once ever                                  0.95        0.46            0.0%              45.7%           16.6%
C. price history: the products of A fetched uniformly (2 a day) for 14 days
   every fetch: 560,000 points; on change: 150,490 (3.7x fewer); on change + one a day: 331,113; on a move of 1% or more: 137,566, with a wrong 14-day low for 4.3% of products
```

- **Uniform is wasteful (A):** fetching every product twice a day saw 52.3% of drops; slow products were fetched far more than needed and fast ones far less.
- **By change rate is much better:** 79.9% of all drops seen. For catching changes this is the right direction. (For freshness, the share of time your stored price is right, proportional fetching is known to do worse than uniform, as I know it: the classic result by Cho and Garcia-Molina. Know which goal you are optimising.)
- **By watchers alone is wrong:** 64.1% weighted by watchers, but only 43.6% of all drops: popular products that rarely change got fetches they didn't need.
- **The formula does best for what users care about:** splitting the budget so that every product's next fetch adds the same expected watcher-weighted catches ("water-filling" on w · f · (1 − e^(−λ/f))) saw 85.9% of watcher-weighted drops. It left 17.5% of products at the weekly floor and gave the hottest product 158.8 fetches a day.
- **The square-root rule** (fetches in proportion to √(watchers × rate)) is a simple stand-in: 79.9% weighted, with the shortest delay (2.3 hours), since it spreads fetches more evenly.
- **Rates must be learned:** with rates estimated from one week of uniform fetching, water-filling still saw 82.7% (against 85.9% with the true rates). The estimator can't see more than one change per interval, so it caps fast products (here at 6.8 a day) and misjudges some slow ones (9.4% got under half their true rate); keep updating it from every fetch.
- **In production (as I know it):** the scheduler also boosts products when something suggests a change (a competitor dropped, a sale event like Prime Day starts, a user just viewed the page), keeps a floor so no product goes stale, and reserves part of the budget for new products, whose rate is unknown.

## 9. Deep dive: when to notify
> **In one line:** fire on the crossing, not on every low reading; re-arm only after the price has clearly gone back up; confirm a drop with a second reading when prices jitter.
>
> **Picture:** a doorbell that rings once when a visitor arrives, not every second they stand on the mat.

- **Every low reading is spam (B):** 75.16 notes per alert in 60 days, 41.71 per sale, 96.0% of them within a day of the previous one.
- **Once, re-armed when the price goes back above the target:** 5.62 notes per alert, and 1.96 per sale: 1% jitter around a level near the target re-arms and re-fires it; 24.6% of notes came within a day of the previous one.
- **Hysteresis (re-arm only above target + 3%):** 2.36 notes per alert, 0.95 per sale, 94.0% of sales notified, 1.0% of notes within a day of the previous one. By the rules, the sales it missed began while the alert was still disarmed from an earlier note, because the price hadn't gone 3% above the target in between; the user had been told about that price level already.
- **Confirm with a second fetch:** requiring two fetches in a row under the target (6 hours apart here) cut notes caused by jitter alone (the level above the target, one reading under it) from 30.7% to 11.9%, with the same 0.95 per sale. The cost is up to one fetch interval of delay; for a flash deal, confirm sooner with an immediate re-fetch instead.
- **Once ever:** the quietest (0.95 per alert) but tells users about only 45.7% of sales; fine for "tell me once, then I'll decide", wrong as a default.
- **Make it idempotent:** the matcher may see the same observation twice (a retried message); `notifications_sent(alert, observation)` and the `armed` flag, updated with a conditional write, stop duplicates.

## 10. Deep dive: storing and charting price history
> **In one line:** store a point only when the price changes, record "last checked" on the product instead of heartbeat points, and down-sample for charts.
>
> **Picture:** a notebook that gets a new line only when a price changes, with a "checked on" stamp at the top of the page.

- **On change, losslessly (C):** 150,490 points instead of 560,000 (3.7 times fewer here; 12.5 times in the estimates, where changes are rarer), and the full history can be rebuilt: the price at time t is the last point at or before t.
- **Heartbeats are expensive:** a point at least once a day to show "still checked" took the count to 331,113, more than doubling it; store `last_fetched_at` on the product row instead, and gaps in fetching (failures) as separate events.
- **Lossy thresholds lie:** dropping moves under 1% saved a little more (137,566) but got the 14-day low wrong for 4.3% of products, exactly the number users and regulators look at (in the EU, a "discount" must be measured against the lowest price of the previous 30 days, as I know it). Don't throw away price changes; compress them instead (delta encoding, Day 74).
- **Charts:** a year of points per product is small, but a chart needs only a few hundred; precompute per-range series (min and max per bucket, so a short dip stays visible) and cache them.
- **Badges:** "lowest in 30 days" is a sliding-window minimum over change points (practice C6), computed when a point is written.

## 11. Deep dive: fetching and extracting prices
> **In one line:** prefer APIs and feeds, fetch pages politely per store, extract with store-specific rules and structured data, and validate every price before trusting it.
>
> **Picture:** inspectors who use the shop's price board when there is one, read the shelf tag carefully otherwise, and double-check anything that looks too good to be true.

- **Sources, best first:** official product APIs and affiliate feeds (structured, allowed, but quota-limited), structured data embedded in pages (schema.org `Offer` with `price` and `priceCurrency`), and finally HTML parsing per store, which breaks when the page layout changes.
- **Politeness:** a token bucket per store (Day 7), robots rules, a crawl delay, and backing off on errors and on rate-limit answers (`429`, `503`); Day 23's crawler architecture applies.
- **Variants and sellers:** one URL can show different prices by size, colour, location, logged-in state or seller; fix the variant and the "sold by" in the product record and check it at every fetch.
- **Validation:** reject a price in another currency, a drop of over 70% unless confirmed by an immediate second fetch, and extractor outputs that fail sanity checks; count extraction failures per store and alert on a jump (a layout change).
- **Cost control:** conditional requests (`If-None-Match`, `If-Modified-Since`) where the store supports them, compressed transfers, and skipping images and scripts.

## 12. Deep dive: matching a drop against alerts, timed
> **In one line:** a drop from old to new crosses exactly the alerts with new ≤ target < old; with alerts sorted by target, finding them is two binary searches plus visiting the ones crossed.
>
> **Picture:** postcards filed by target price: a drop from ₹2,500 to ₹1,900 means pulling the cards filed between ₹1,900 and ₹2,500, not reading every card.

```java
import java.util.*;

public class PriceBench {                                                       // Day 85, timed: finding the alerts a price drop crosses, three ways
    static final int EVENTS = 20_000;
    static double[] prices = new double[EVENTS + 1];
    static double[] targets; static int[] ids;                                   // alert i: target and id, in creation order
    static TreeMap<Double, int[]> tree;                                          // target -> ids of the alerts with that target
    static double[] sTarget; static int[] sId;                                   // the same alerts sorted by target
    static long scan() {                                                         // look at every alert on every drop
        long sum = 0;
        for (int e = 1; e <= EVENTS; e++) { double old = prices[e - 1], now = prices[e]; if (now >= old) continue;
            for (int i = 0; i < targets.length; i++) if (targets[i] >= now && targets[i] < old) sum += ids[i]; }
        return sum;
    }
    static long viaTree() {                                                      // walk only the targets in [now, old)
        long sum = 0;
        for (int e = 1; e <= EVENTS; e++) { double old = prices[e - 1], now = prices[e]; if (now >= old) continue;
            for (int[] l : tree.subMap(now, true, old, false).values()) for (int id : l) sum += id; }
        return sum;
    }
    static int lower(double p) { int lo = 0, hi = sTarget.length; while (lo < hi) { int m = (lo + hi) >>> 1; if (sTarget[m] < p) lo = m + 1; else hi = m; } return lo; }   // first index with target >= p
    static long viaSorted() {
        long sum = 0;
        for (int e = 1; e <= EVENTS; e++) { double old = prices[e - 1], now = prices[e]; if (now >= old) continue;
            for (int i = lower(now), end = lower(old); i < end; i++) sum += sId[i]; }
        return sum;
    }
    public static void main(String[] a) {
        Random r = new Random(855); prices[0] = 100;
        for (int e = 1; e <= EVENTS; e++) prices[e] = Math.round(Math.max(55, Math.min(110, prices[e - 1] * (1 + 0.04 * r.nextGaussian()))) * 100) / 100.0;   // a random walk between 55 and 110
        long drops = 0; for (int e = 1; e <= EVENTS; e++) if (prices[e] < prices[e - 1]) drops++;
        for (int k : new int[] { 100, 10_000, 200_000 }) {
            targets = new double[k]; ids = new int[k]; Map<Double, List<Integer>> g = new HashMap<>();
            for (int i = 0; i < k; i++) { targets[i] = Math.round((60 + 40 * r.nextDouble()) * 100) / 100.0; ids[i] = i; g.computeIfAbsent(targets[i], x -> new ArrayList<>()).add(i); }
            tree = new TreeMap<>(); for (var en : g.entrySet()) tree.put(en.getKey(), en.getValue().stream().mapToInt(Integer::intValue).toArray());
            Integer[] ord = new Integer[k]; for (int i = 0; i < k; i++) ord[i] = i; Arrays.sort(ord, Comparator.comparingDouble(i -> targets[i]));
            sTarget = new double[k]; sId = new int[k]; for (int i = 0; i < k; i++) { sTarget[i] = targets[ord[i]]; sId[i] = ids[ord[i]]; }
            int rounds = k >= 200_000 ? 5 : 8, warm = 3; double[] t = new double[3]; long s0 = 0, s1 = 0, s2 = 0;
            for (int round = 0; round < rounds; round++) {                       // the first 3 rounds warm up and are not counted
                long t0 = System.nanoTime(); s0 = scan(); long t1 = System.nanoTime(); s1 = viaTree(); long t2 = System.nanoTime(); s2 = viaSorted(); long t3 = System.nanoTime();
                if (round >= warm) { t[0] += (t1 - t0) / (double) drops; t[1] += (t2 - t1) / (double) drops; t[2] += (t3 - t2) / (double) drops; }
            }
            int n = rounds - warm; long matches = 0; for (int e = 1; e <= EVENTS; e++) if (prices[e] < prices[e - 1]) matches += lower(prices[e - 1]) - lower(prices[e]);
            System.out.printf("%,7d alerts, %,.1f crossed per drop: scan %,.0f ns, TreeMap.subMap %,.0f ns, sorted array + 2 binary searches %,.0f ns per drop%n", k, matches / (double) drops, t[0] / n, t[1] / n, t[2] / n);
            if (s0 != s1 || s1 != s2) System.out.println("MISMATCH at " + k);
        }
        System.out.printf("check: all three ways fired the same alerts on %,d drops of %,d price changes%n", drops, EVENTS);
    }
}
```

Real output (JDK 21):

```text
    100 alerts, 4.3 crossed per drop: scan 126 ns, TreeMap.subMap 284 ns, sorted array + 2 binary searches 70 ns per drop
 10,000 alerts, 431.2 crossed per drop: scan 24,148 ns, TreeMap.subMap 2,327 ns, sorted array + 2 binary searches 192 ns per drop
200,000 alerts, 8,599.9 crossed per drop: scan 424,417 ns, TreeMap.subMap 10,504 ns, sorted array + 2 binary searches 1,016 ns per drop
check: all three ways fired the same alerts on 9,426 drops of 20,000 price changes
```

- **Over 7 runs,** ns per drop:

  | Alerts on the product | Crossed per drop | Scan all | `TreeMap.subMap` | Sorted array + 2 binary searches |
  |---|---|---|---|---|
  | 100 | 4.3 | 97–146 | 284–415 | 68–82 |
  | 10,000 | 431.2 | 21,420–24,684 | 2,119–3,558 | 169–201 |
  | 200,000 | 8,599.9 | 424,417–462,440 | 9,569–11,219 | 951–1,061 |

- **Small products don't need an index:** at 100 alerts the scan (97–146 ns) is close to the sorted array (68–82 ns) and faster than the `TreeMap` (284–415 ns, its per-entry objects cost more than they save); most products are like this.
- **Hot products do:** at 200,000 alerts the scan is about 416–474 times slower than the sorted array. With an index the cost is the crossed alerts themselves, which you must notify anyway.
- **In a database:** the index `(product_id, target_price)` gives the same range read; for the hottest products keep the sorted alerts in memory in the matcher, partitioned by product like the observations.
- **Re-arming is a range read too:** after firing, an alert stays disarmed until a price above 1.03 × its target; a rise from old to new re-arms exactly the alerts with old / 1.03 ≤ target < new / 1.03, another range on the same index.
- **One machine's numbers:** the box is shared and the ranges are wide; the shapes are the point.

## 13. Failures, abuse and the store's side
> **In one line:** design for stores blocking you, extractors breaking and bursts of drops, and keep alerts trustworthy.
>
> **Picture:** what the inspector does when a shop closes its doors to them, or a price tag is misprinted.

- **A store blocks or throttles fetchers:** the scheduler sees errors per store, backs off, and shifts budget to other stores; history shows a gap, not a fake flat line.
- **An extractor breaks:** a layout change makes it read the wrong number; validation catches big jumps, extraction-failure rates alert the team, and observations carry `extractor_version` so bad ones can be deleted and alerts suppressed.
- **A sale day (Black Friday, Prime Day):** thousands of products drop at once; the notifier queues and rate-limits per user, collapses several alerts into one digest, and the scheduler boosts fetches for products in the sale.
- **Price errors in the store:** a mistaken ₹1 price spreads fast on deal sites; confirm with a second fetch before notifying and show "price seen at hh:mm".
- **Abuse:** users adding thousands of products, or using the tracker to monitor competitors at scale: per-user quotas and paid tiers.
- **Legal:** follow stores' terms and robots rules, prefer licensed feeds, and show prices with the time they were seen.

## 14. Java built-ins used today, explained
> **In one line:** seeded randomness for the simulations, exponential and lognormal draws, bisection to split a budget, a `TreeMap` range view and a hand-written binary search.
>
> **Picture:** the inspector's desk tools.

- **`new Random(seed)`, `nextDouble`, `nextGaussian`, `nextBoolean`:** the same seed gives the same simulation. An exponential wait is `−ln(1 − u) / λ` for a uniform u; a lognormal rate is `median × e^(σ·z)` for a Gaussian z.
- **Bisection:** `fFor` finds x with w · (1 − (1 + x) e^(−x)) = μ by halving an interval 60 times; `waterFill` finds μ the same way (on a log scale, `Math.sqrt(lo * hi)`) so that the fetches add up to the budget. Each is O(iterations) per product.
- **`TreeMap<Double, int[]>.subMap(from, true, to, false)`:** a live view of the keys in [from, to); iterating it is O(log n + k) for k keys, backed by a red-black tree (backend Day 78).
- **The binary search in `lower(p)`:** the first index whose target is ≥ p, the same contract as C++'s `lower_bound`; `Arrays.binarySearch` returns *some* matching index for duplicates, not the first, so it isn't a drop-in replacement. A simple equivalent:
  ```java
  int lo = 0, hi = a.length;                       // answer in [lo, hi]
  while (lo < hi) { int m = (lo + hi) >>> 1;       // >>> 1 avoids int overflow of lo + hi
      if (a[m] < p) lo = m + 1; else hi = m; }     // O(log n) time, O(1) space
  return lo;
  ```
- **`Math.round(x * 100) / 100.0`:** prices rounded to cents in the simulation; real systems store prices as integers of the smallest unit (paise, cents) or `BigDecimal`, never as `double` (backend Day 72).
- **`Comparator.comparingDouble`, `Arrays.sort`:** to build the sorted alert array; **`HashMap.computeIfAbsent`** to group alerts by target.

## 15. Common mistakes
> **In one line:** fetching uniformly, notifying on every low reading, trusting one parse, and storing every fetch.
>
> **Picture:** the inspector's list of rookie errors.

1. **Fetching every product equally often:** 52.3% of drops seen, against 79.9% by change rate with the same budget.
2. **Scheduling by popularity alone:** popular products that never change eat the budget (43.6% of all drops seen).
3. **Assuming change rates instead of learning them,** or never updating them after the first week.
4. **Optimising freshness when the product needs drop detection** (or the other way round): the best policies differ.
5. **Notifying on every reading under the target:** 75 notes per alert in two months.
6. **Re-arming as soon as the price is above the target:** jitter re-fires it (1.96 notes per sale); use hysteresis.
7. **Trusting a single fetch of a huge drop:** parse errors and price mistakes; confirm.
8. **Storing every fetch, or dropping "small" changes:** 3.7–12.5 times more storage, or a wrong 30-day low.
9. **Scanning all alerts on every price change:** fine at 100 alerts, about 416–474 times slower than an index at 200,000.
10. **Prices in `double`:** rounding errors in comparisons with targets; store integer cents.

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the inspector's end-of-day form.

- [ ] The fetch budget per store is explicit; the scheduler spends it by change rate and interest, with a floor and a share for new products.
- [ ] Change rates are estimated from observations and keep updating.
- [ ] Every observation is validated (currency, seller, variant, sanity of the jump) and carries the extractor version.
- [ ] History is stored on change, losslessly; "last checked" is on the product row.
- [ ] Alerts fire on crossings, re-arm with hysteresis, and big or jittery drops are confirmed.
- [ ] Notifications are idempotent per (alert, observation), capped per user per day, and respect quiet hours.
- [ ] Hot products' alerts are matched by a range read on target, not a scan.
- [ ] Per-store politeness: rate limits, robots rules, back-off on errors.
- [ ] Prices are integers in the smallest currency unit.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the inspector's FAQ.

1. **How do you decide how often to fetch each product?** By its estimated change rate and how many people watch it, with diminishing returns: split the budget so each product's next fetch adds the same expected watcher-weighted catches; keep a floor; learn rates from what fetches see.
2. **Why not fetch the popular products most?** Popularity doesn't mean change; in the simulation that policy saw only 43.6% of drops, against 79.9% by change rate.
3. **How do you estimate a change rate?** From the share p of fetch intervals in which the price changed: λ ≈ −ln(1 − p) / T, smoothed, updated after each fetch.
4. **How do you stop alert spam when prices flap?** Fire on the crossing, disarm, re-arm only after the price rises a few percent above the target, and confirm with a second reading.
5. **How do you find which alerts a drop triggers?** Alerts indexed by (product, target); a drop from old to new reads targets in [new, old). For hot products, keep them sorted in memory in the matcher.
6. **How do you store price history?** A point per change in a time-series store keyed by (product, time); last-checked time on the product; down-sampled series for charts.
7. **What if a store blocks you?** Back off, use official APIs or feeds, spread the budget to other stores, show gaps honestly.
8. **How do you avoid alerting on a parse error?** Validate (currency, seller, variant, plausible jump), confirm big drops with a second fetch, version extractors so bad output can be found and replayed.
9. **What's the bottleneck?** Fetching and parsing: 870 million fetches a day is about 10,000 a second and 92 TB a day; storage and alert matching are small next to it.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the inspector's incident log.

1. **"Users say we miss flash deals on popular gadgets."** Their fetch interval is too long for their change rate; check the rate estimate (capped by the interval?) and boost on signals such as sale events.
2. **"One user got 30 emails about the same blender."** No hysteresis or idempotency; the price flaps around the target or the matcher reprocessed observations.
3. **"Thousands of 'price dropped 95%' alerts at 3 a.m."** An extractor broke after a store's layout change; suppress by extractor version and confirm big drops.
4. **"The history chart shows a flat line for two weeks."** Fetches were failing; the chart drew the last price; store and show gaps.
5. **"The fetch bill doubled."** New products were added at hourly frequency by default, or retries loop on errors; check the scheduler's floor and per-store error budgets.
6. **"Black Friday: notifications arrived hours late."** The notifier is rate-limited per channel; queue by priority (users' first alert first), send digests.
7. **"The 'lowest in 30 days' badge is wrong."** History dropped small changes, or the window uses fetch times instead of the price in effect over time.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the trainee inspector's first week and pocket card.

- **Practice:** [Day 85 practice problems](day-85-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (alerts with hysteresis, splitting a fetch budget, which drops a schedule catches, estimating change rates, matching alerts by target range, and a 30-day low over change points).
- **Quick revision:**
  - Fetching is the cost; spend the budget by change rate × interest with diminishing returns, a floor, and learned rates.
  - Catch probability with interval T: (1 − e^(−λT)) / (λT).
  - Alerts fire on crossings; re-arm above target + 3%; confirm jittery or huge drops.
  - History on change; last-checked on the product; down-sample for charts; never drop small changes.
  - Alerts indexed by (product, target); a drop reads [new, old).
  - Validate every price; integers in the smallest unit; respect each store.
