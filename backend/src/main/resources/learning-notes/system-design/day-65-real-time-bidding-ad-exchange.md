# System Design Day 65: A Real-Time Bidding Ad Exchange (how an ad slot is sold in an auction that has to finish within about a tenth of a second: 185,184 requests a second at peak fanned out into 5.6 million callouts to bidders, 444,441 of them in flight at once; in a 200,000-request simulation a 100 ms timeout kept 97.3% of the revenue while waiting for every bidder put p99 at 546.5 ms; a budget that bid on everything ran out at 13:21, while bid pacing lasted the day and bought 44% more impressions; 50 servers syncing a campaign's spend every 60 s overspent it by 26.60%, and $5 leases didn't overspend at all; and, timed, leases spent a hot budget at 575.7–2811.9 million units a second against 26.1–37.9 for one `AtomicLong`)

**Goal:**
- Design the exchange in the middle of programmatic advertising: a publisher's page asks for an ad, the exchange sends a **bid request** to many bidders (demand-side platforms), runs an **auction** on the bids that come back in time, returns the winner, and records the win for billing. Cover the fan-out under a hard deadline, the auction rules (floors, second and first price), **budget pacing** over a day, **budget enforcement** across many servers, frequency capping, and the logs that billing is built on.
- Know the trade-offs that decide revenue and cost: a longer timeout against latency, throttling against bid shading, exact budget counters against stale ones, and leases against syncing.
- Ready for: "Design an ad exchange", "Design real-time bidding", "Design a DSP's bidder", "How do you stop a campaign overspending?", "How do you pace a budget?", "Our auctions time out", "Design frequency capping".

**How this was verified, honestly:**
- All five programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Traffic, latencies, bid values and prices are assumptions; what I say about OpenRTB, Google's move to a first-price auction and real exchanges is as I know it; no real exchange or bidder ran today.
- `AdxEstimates`, `AuctionSim`, `PacingSim` and `BudgetSyncSim` print the same output every run: the same md5 on 6 runs (`c257f594`, `1c92dd1d`, `5c903a69` and `c126cc29`), and the pasted output is a 7th. The simulations are seeded.
- `BudgetBench` runs real threads; its numbers are ranges over 7 runs (6 before the build plus the one pasted), and every pass checks that exactly the budget was spent, no more and no less.
- It builds on [Day 26](day-26-ad-click-aggregation.md) (ad click aggregation), [Day 41](day-41-online-auction-system.md) (auctions), [Day 47](day-47-like-and-view-counters.md) (hot counters), [Day 11](day-11-rate-limiter-service.md) (a distributed limit), LLD [Day 50](../low-level-design/day-50-lease-lock-with-fencing-tokens.md) (leases), and backend [Day 68](../backend/day-68-locks-and-synchronizers.md) (atomics and locks) and [Day 29](../backend/day-29-resilience-patterns.md) (timeouts).
- **Things I changed after a run:**
  - My first `BudgetSyncSim` showed the lease design overspending by 0.63%. That was a bug in my simulation, not a property of leases. When a server asked for a lease and the store had too little left, the code put that amount back into the store without having taken it out. It now takes nothing, and the server marks the campaign as exhausted and stops asking (the first version also asked again on every win: 158,397 store calls instead of 278).
  - My first header line said the budget lasts "about 250 s"; with log-normal prices the mean is $2.27 CPM, not the median $2.00, so it lasts about 220 s, and the line says so.
- **What the runs showed:**
  - **Load:** 8 B requests a day is 92,592 a second (185,184 at peak); 30 bidders each turns that into 5,555,520 callouts a second, 66.7 Gbit/s out, and at up to 80 ms each, 444,441 callouts in flight. Auction logs are 4.0 TB a day.
  - **Timeout:** with 20 bidders, waiting for all of them gave p99 546.5 ms, because one of 20 is usually slow; 100 ms kept 92.5% of the bids and 97.3% of the revenue; 60 ms 88.2%, 25 ms 45.7%.
  - **Pacing:** bidding on everything spent a day's budget by 13:21. Throttling evenly or with the traffic lasted to the last minute with the same mean price ($1.003 and $1.004 CPM). Lowering the bid instead (bid pacing) paid $0.692 and won 667,837 impressions against 462,305.
  - **Budgets across servers:** syncing every 1, 10 and 60 s overspent by 0.44%, 4.46% and 26.60%, about the spend rate times the interval; leases of $5 spent $1,000.00 (under by $0.0006) with 278 store calls.
  - **Budget counter in one process, timed:** 8 threads: `synchronized` 3.3–5.2 million spends a second, an `AtomicLong` CAS loop 26.1–37.9, decrement-and-undo 27.6–57.5, per-thread leases of 10,000 575.7–2811.9.

---

## 1. The problem
> **In one line:** sell each ad slot to the best bidder within about a tenth of a second, and bill exactly what was won.
>
> **Picture:** an auctioneer who has one breath to sell each item, shouting to a hall of buyers on the phone, and who must close the sale when the breath runs out, whoever has not answered yet.

When a page loads, an ad slot on it becomes an **impression** to sell. The publisher's ad server sends an **ad request** to the exchange. The exchange enriches it (page, device, rough location, the user's ids if consent allows) and sends a **bid request** to every bidder that might be interested. Each bidder decides in milliseconds whether and how much to bid. The exchange picks the winner among the bids that arrived before its deadline, returns the ad, and later receives an **impression** or **win** event that says the ad was really shown. Advertisers pay per thousand impressions (**CPM**). The hard parts are the deadline, the fan-out volume, spending budgets at the right speed, and never billing an impression twice or for more than the budget.

## 2. Key definitions
> **In one line:** the words of programmatic advertising.
>
> **Picture:** the auction house's glossary.

- **Exchange (SSP side) and bidder (DSP):** the exchange sells publishers' impressions; a demand-side platform bids for advertisers. Here we design the exchange and the budget logic that a bidder also needs.
- **Bid request / bid response:** in the OpenRTB protocol, as I know it, a JSON request describing the impression with a `tmax` field (the time the bidder has, often 100 ms or so), and a response with a price and the ad, or an empty "no bid" (HTTP 204).
- **CPM:** cost per mille, the price of 1,000 impressions. A $2.00 CPM bid pays $0.002 for one impression.
- **Floor (reserve price):** the lowest price the publisher accepts.
- **Second-price auction:** the winner pays the second-highest bid (or the floor), so bidding your true value is the best strategy. **First-price:** the winner pays its own bid; bidders then **shade** their bids. Google's exchange moved to first-price in 2019, as I know it.
- **Win notice:** a callback (OpenRTB's `nurl`, with the clearing price filled into a macro, as I know it) telling the bidder it won and at what price. The **impression** event, when the ad renders, is what is billed.
- **Pacing:** spending a daily budget over the whole day instead of the first hours. **Throttling** pacing bids on a fraction of the requests; **bid pacing** lowers the bid.
- **Frequency cap:** at most k impressions of a campaign per user per period.
- **Budget lease (slice):** a part of a campaign's remaining budget handed to one server to spend locally.

## 3. Step 1: requirements
> **In one line:** a hard deadline per auction, exact billing, and budgets that are not overspent.
>
> **Picture:** the auctioneer's house rules, pinned up before the sale.

**Functional:**
- Accept ad requests from publishers; call eligible bidders; run the auction with floors; return the winning ad.
- Notify winners and losers; record impressions and clicks; bill advertisers and pay publishers.
- Campaign controls: daily budgets with pacing, frequency caps, targeting (geography, device, content), block lists.
- Reporting: spend, impressions, win rate and prices, per campaign and per publisher.

**Non-functional (assumed):**
- 8 B ad requests a day, peak 2× average; 30 bidders called per request on average.
- The auction returns within 100 ms at p99, including the bidders' time; the exchange's own work is about 5 ms.
- Billing is exact: an impression is counted once, never billed above the budget by more than a small agreed tolerance.
- Losing a little revenue to timeouts is acceptable; a slow page is not.

## 4. Step 2: estimates
> **In one line:** the fan-out multiplies everything: bandwidth, connections and requests in flight.
>
> **Picture:** one buyer at the door becomes thirty phone calls.

```java
public class AdxEstimates {                                                     // back-of-the-envelope numbers for an ad exchange; every input is an assumption, printed first
    public static void main(String[] a) {
        long reqDay = 8_000_000_000L; int peak = 2, bidders = 30, reqBytes = 1_500, respBytes = 300, logBytes = 500; double bidRate = 0.20, fill = 0.60; int perServer = 5_000; double tmaxS = 0.080;
        System.out.printf("assumed: %,d ad requests a day, peak %dx, %d bidders called per request, %,d B per bid request, %,d B per bid, %.0f%% of callouts bid, %.0f%% of requests filled, %,d B logged per auction%n", reqDay, peak, bidders, reqBytes, respBytes, bidRate * 100, fill * 100, logBytes);
        long avg = reqDay / 86_400, pk = avg * peak, callouts = pk * bidders;
        System.out.printf("requests: %,d a second on average, %,d at peak%n", avg, pk);
        System.out.printf("callouts to bidders at peak: %,d a second%n", callouts);
        System.out.printf("outbound bandwidth at peak: %.1f Gbit/s; inbound bids: %.1f Gbit/s%n", callouts * (double) reqBytes * 8 / 1e9, callouts * bidRate * respBytes * 8 / 1e9);
        System.out.printf("requests in flight to bidders (Little's law, %.0f ms each at most): %,d%n", tmaxS * 1000, (long) (callouts * tmaxS));
        System.out.printf("exchange servers at %,d auctions a second each: %d at peak (each making %,d callouts a second)%n", perServer, (pk + perServer - 1) / perServer, (long) perServer * bidders);
        System.out.printf("impressions: %,d a day; auction logs: %.1f TB a day, %,.0f TB a year%n", (long) (reqDay * fill), reqDay * (double) logBytes / 1e12, reqDay * (double) logBytes * 365 / 1e12);
        long campaigns = 100_000; System.out.printf("budget checks: %,d a second at peak for %,d campaigns, %,d a second on average per campaign; one hot campaign in 1%% of auctions: %,d a second%n", (long) (pk * fill), campaigns, (long) (pk * fill / campaigns), (long) (pk * fill / 100));
    }
}
```

Real output (JDK 21):

```text
assumed: 8,000,000,000 ad requests a day, peak 2x, 30 bidders called per request, 1,500 B per bid request, 300 B per bid, 20% of callouts bid, 60% of requests filled, 500 B logged per auction
requests: 92,592 a second on average, 185,184 at peak
callouts to bidders at peak: 5,555,520 a second
outbound bandwidth at peak: 66.7 Gbit/s; inbound bids: 2.7 Gbit/s
requests in flight to bidders (Little's law, 80 ms each at most): 444,441
exchange servers at 5,000 auctions a second each: 38 at peak (each making 150,000 callouts a second)
impressions: 4,800,000,000 a day; auction logs: 4.0 TB a day, 1,460 TB a year
budget checks: 111,110 a second at peak for 100,000 campaigns, 1 a second on average per campaign; one hot campaign in 1% of auctions: 1,111 a second
```

What it says:
- The exchange's main cost is **outbound**: 66.7 Gbit/s of bid requests at peak against 2.7 Gbit/s of bids back, because most callouts are no-bids. Exchanges therefore filter: they don't call a bidder that never buys this kind of impression, and they cap each bidder's rate (QPS throttling).
- **Little's law** says 444,441 callouts are in flight at once. A thread per callout is out of the question; this is non-blocking I/O with long-lived HTTP connections (or virtual threads with an async client).
- 38 servers each making 150,000 callouts a second: connection reuse matters more than CPU.
- A budget check per filled request is 111,110 a second in total, but only about 1 a second for an average campaign; the problem is the **hot** campaign, 1,111 a second (section 10).

## 5. Step 3: the API
> **In one line:** a synchronous auction call with a deadline, and asynchronous events for everything after.
>
> **Picture:** one quick call to sell, then letters to settle the bill.

```text
POST /openrtb/2.6/auction           (from the publisher's ad server)
  body: { id, imp: [{ id, banner: {w, h}, bidfloor: 0.50 }], site: {...}, device: {...}, user: {...}, tmax: 100 }
  200 { id, seatbid: [{ bid: [{ impid, price, adm, nurl }] }] }   |   204 (no fill)

POST {bidder}/bid                    (exchange → bidder, the same OpenRTB shape, with tmax = what is left)
GET  {nurl with ${AUCTION_PRICE}}    (exchange → winner: you won at this price)
GET  /imp?auction=..&sig=..          (the page's pixel: the ad rendered; this is billed)
POST /campaigns/{id}/budget          (advertiser: daily budget, pacing mode, frequency cap)
```

- The exchange passes on a smaller `tmax` than it received, so the bidders' time plus its own fits the publisher's deadline.
- The impression pixel carries a **signed** auction id and price, so nobody can forge or replay a billable event; the billing pipeline deduplicates by auction id, as the click pipeline of [Day 26](day-26-ad-click-aggregation.md) does.

## 6. Step 4: the data model
> **In one line:** hot, small campaign state in memory; huge, append-only event logs; billing computed from the logs.
>
> **Picture:** a whiteboard of today's budgets by the auctioneer, and a ledger in the back office.

- **Campaign config** (relational, small, cached on every server): id, advertiser, targeting, bid or bid strategy, daily budget, pacing mode, frequency cap, flight dates. Changes propagate in seconds.
- **Budget state** (a fast store such as Redis or a dedicated budget service, as I know common designs): per campaign and day, spent so far and leases outstanding. The source of truth for "may we still spend".
- **Frequency counts** (a key-value store keyed by user id and campaign, with a TTL of the cap's period): impressions per window.
- **Auction log** (append-only, partitioned by time: Kafka, then object storage): request, bidders called, bids, timeouts, winner, price. 4.0 TB a day.
- **Impression and click events** (append-only, deduplicated by auction id): the billing truth. Aggregated into spend per campaign per minute (stream) and reconciled daily (batch).

## 7. Step 5: the high-level design
> **In one line:** stateless auction servers fan out with a deadline, read config and budgets locally, and write everything to a log.
>
> **Picture:** a row of auctioneers, each with today's price list and a stack of budget tickets, and a scribe writing down every sale.

```text
publisher ad server ──► L4/L7 load balancer ──► auction servers (stateless, ~38 at peak)
                                                  │  enrich (user ids, geo, consent)
                                                  │  pick bidders (targeting index, QPS limits)
                                                  │  fan out with deadline ──► bidders (DSPs)
                                                  │  auction: floor, rank, price
                                                  │  budget: local lease ──► budget service (leases)
                                                  │  frequency check ──► KV store
                                                  ▼
                                         auction log (Kafka) ──► stream aggregation ──► spend per campaign/minute
impression pixel ──► event collectors ──► Kafka ──► dedup ──► billing (exact) ──► daily reconciliation
```

- Auction servers keep campaign config and their budget leases **in memory**; the only remote calls on the request path are the bidder callouts and, rarely, a lease refill. That is how the exchange keeps its own share of the deadline near 5 ms.
- Pacing decisions (section 9) are made per campaign by a controller that reads the spend stream every minute and pushes a throttle rate or bid multiplier to the servers.

## 8. Deep dive: the fan-out and the timeout
> **In one line:** with many bidders, someone is always slow, so the deadline, not the slowest bidder, must end the auction.
>
> **Picture:** the auctioneer stops listening when the breath runs out; a buyer who answers later has simply lost.

`AuctionSim` gives each of 200,000 requests 20 bidders with median reply times of 15 to 72 ms (log-normal spread), a 1% chance of a stall of 200 to 500 ms per reply, and a 50% chance of no bid; bids have per-bidder value levels. The same draws are replayed with each timeout, a second-price auction with a $0.50 floor.

```java
import java.util.*;
public class AuctionSim {                                                       // one exchange calls 20 bidders per request and waits up to T ms: how much revenue and latency does T buy?
    public static void main(String[] a) {
        Random r = new Random(65); int B = 20, N = 200_000; double floor = 0.50;
        double[] med = new double[B], q = new double[B];
        for (int k = 0; k < B; k++) { med[k] = 15 + 3 * k; q[k] = 0.8 + 0.8 * r.nextDouble(); }      // bidder k: median reply 15..72 ms, its own value level (CPM, $)
        double[][] lat = new double[N][B], bid = new double[N][B];
        for (int i = 0; i < N; i++) for (int k = 0; k < B; k++) {
            double l = med[k] * Math.exp(0.45 * r.nextGaussian()); if (r.nextDouble() < 0.01) l += 200 + 300 * r.nextDouble();   // 1% stalls (a GC pause, a retransmit)
            lat[i][k] = l; bid[i][k] = r.nextDouble() < 0.5 ? q[k] * Math.exp(0.6 * r.nextGaussian()) : 0;   // half the callouts are "no bid"
        }
        System.out.println("20 bidders, median reply 15 to 72 ms, 1% of replies stall 200-500 ms; half of the replies are no-bids; floor $0.50 CPM; second-price auction; 200,000 requests");
        System.out.println("timeout | bids in time | all 20 replied | filled | revenue per 1,000 requests | vs no timeout | auction p50 | auction p99");
        double base = 0; int[] Ts = {1_000_000, 200, 150, 100, 80, 60, 40, 25};
        for (int T : Ts) {
            long bids = 0, got = 0, all = 0, filled = 0; double rev = 0; double[] dur = new double[N];
            for (int i = 0; i < N; i++) {
                double hi = 0, second = 0, mx = 0;
                for (int k = 0; k < B; k++) {
                    mx = Math.max(mx, lat[i][k]); if (bid[i][k] > 0) bids++;
                    if (lat[i][k] <= T && bid[i][k] > 0) { got++; double v = bid[i][k]; if (v > hi) { second = hi; hi = v; } else if (v > second) second = v; }
                }
                if (mx <= T) all++;
                if (hi >= floor) { filled++; rev += Math.max(second, floor); }
                dur[i] = Math.min(mx, T) + 5;                                   // the exchange waits for the last reply or the timeout, plus 5 ms of its own work
            }
            Arrays.sort(dur); double perK = rev / N; if (T == Ts[0]) base = perK;   // revenue per 1,000 requests: CPM prices are per 1,000 impressions
            System.out.printf("%7s | %11.1f%% | %13.1f%% | %5.1f%% | %25s | %12.1f%% | %8.1f ms | %8.1f ms%n", T == Ts[0] ? "none" : T + " ms", 100.0 * got / bids, 100.0 * all / N, 100.0 * filled / N, String.format("$%.4f", perK), 100 * perK / base, dur[N / 2], dur[(int) (N * 0.99)]);
        }
    }
}
```

Real output (JDK 21):

```text
20 bidders, median reply 15 to 72 ms, 1% of replies stall 200-500 ms; half of the replies are no-bids; floor $0.50 CPM; second-price auction; 200,000 requests
timeout | bids in time | all 20 replied | filled | revenue per 1,000 requests | vs no timeout | auction p50 | auction p99
   none |       100.0% |         100.0% | 100.0% |                   $2.1767 |        100.0% |    133.4 ms |    546.5 ms
 200 ms |        98.8% |          78.2% | 100.0% |                   $2.1661 |         99.5% |    133.4 ms |    205.0 ms
 150 ms |        97.9% |          65.0% | 100.0% |                   $2.1592 |         99.2% |    133.4 ms |    155.0 ms
 100 ms |        92.5% |          19.7% | 100.0% |                   $2.1172 |         97.3% |    105.0 ms |    105.0 ms
  80 ms |        85.6% |           3.4% | 100.0% |                   $2.0572 |         94.5% |     85.0 ms |     85.0 ms
  60 ms |        72.1% |           0.0% | 100.0% |                   $1.9202 |         88.2% |     65.0 ms |     65.0 ms
  40 ms |        48.1% |           0.0% |  99.5% |                   $1.5855 |         72.8% |     45.0 ms |     45.0 ms
  25 ms |        23.5% |           0.0% |  91.8% |                   $0.9943 |         45.7% |     30.0 ms |     30.0 ms
```

What it says:
- **Waiting for everyone is slow:** with no timeout the median auction took 133.4 ms and p99 546.5 ms. With 20 replies per auction, the chance that at least one stalls is high (here 1 − 0.99^20 ≈ 18% from stalls alone), so the slowest reply sets the time. This is the "tail at scale" effect.
- **Revenue saturates quickly:** at 100 ms only 19.7% of auctions heard from all 20 bidders, yet 92.5% of bids arrived and revenue was 97.3% of the no-timeout value. A late bid matters only when it would have been the highest or second-highest.
- **Too short hurts sharply:** 60 ms kept 88.2%, 40 ms 72.8%, 25 ms 45.7%; at 25 ms even the fill rate dropped to 91.8%.
- **In practice:** pick the timeout from a curve like this one per region; send each bidder a `tmax` that leaves the exchange its own margin; drop bidders that time out often (or lower their QPS) because they cost bandwidth and add nothing.
- In this model a bidder's speed and its bid level are unrelated; if slow bidders bid more, a short timeout costs more than this.

## 9. Deep dive: pacing a budget over the day
> **In one line:** spending as fast as possible exhausts the budget by lunchtime; spread it, and prefer lowering the price to skipping requests.
>
> **Picture:** a day's pocket money: spent at the first shop, spent evenly by the clock, spent with the shops' opening hours, or spent by haggling.

`PacingSim` gives one campaign a day of opportunities (1,000 a minute on average, low at 08:00, high at 20:00, ±10% noise), each with a "price to beat" (log-normal, median $1.00 CPM). The campaign bids $2.00 CPM and pays the price to beat when it wins. The budget is 35% of what winning everything would cost. Four strategies:

```java
import java.util.*;
public class PacingSim {                                                        // one campaign, one day, four ways to spend its budget
    static final int M = 1440;
    static double forecast(int m) { return 1000 * (1 + 0.7 * Math.sin(2 * Math.PI * (m - 840) / M)); }   // opportunities a minute: low at 08:00, high at 20:00
    public static void main(String[] a) {
        Random r = new Random(6565); int[] opps = new int[M]; List<double[]> price = new ArrayList<>(); double full = 0, bid = 2.0;
        for (int m = 0; m < M; m++) {
            int n = (int) Math.round(forecast(m) * (0.9 + 0.2 * r.nextDouble())); opps[m] = n; double[] p = new double[n];   // actual traffic is the forecast ± 10%
            for (int i = 0; i < n; i++) { p[i] = Math.exp(0.5 * r.nextGaussian()); if (p[i] < bid) full += p[i] / 1000; }   // the price to beat (CPM, $), median $1.00
            price.add(p);
        }
        double budget = Math.round(0.35 * full);
        System.out.printf("%,d opportunities in the day; bidding $2.00 CPM on all of them would win and cost $%,.0f; the budget is $%,.0f (35%%)%n", Arrays.stream(opps).sum(), full, budget);
        System.out.println("strategy | spent | ran out at | impressions | mean CPM paid | spend 00-06 | 06-12 | 12-18 | 18-24");
        double fcAll = 0; for (int m = 0; m < M; m++) fcAll += forecast(m);
        for (String s : new String[]{"ASAP", "even per minute", "traffic-shaped", "bid pacing"}) {
            Random u = new Random(65); double spent = 0, perOpp = full / Arrays.stream(opps).sum(), b = 1.0, fcLeft = fcAll; long imps = 0; int out = -1; double[] q = new double[4];
            for (int m = 0; m < M; m++) {
                double rem = budget - spent, p = 1, curBid = bid;
                if (s.equals("even per minute")) p = Math.min(1, rem / (M - m) / (perOpp * forecast(m)));                     // spend the rest evenly over the minutes left
                if (s.equals("traffic-shaped")) p = Math.min(1, rem / (perOpp * fcLeft));                                    // spend the rest in proportion to the traffic left
                if (s.equals("bid pacing")) { double target = budget * (1 - fcLeft / fcAll); b *= spent < target ? 1.02 : 0.98; b = Math.max(0.2, Math.min(bid, b)); curBid = b; }   // lower the bid when ahead of the traffic-shaped target
                double ms = 0; int tried = 0;
                for (double pr : price.get(m)) {
                    if (out >= 0 || u.nextDouble() >= p) continue; tried++;
                    if (pr < curBid) { double c = pr / 1000; if (spent + c > budget) { out = m; break; } spent += c; ms += c; imps++; q[m / 360] += c; }
                }
                if (tried > 0 && !s.equals("bid pacing") && ms > 0) perOpp = 0.8 * perOpp + 0.2 * ms / tried;                 // learn the spend per opportunity tried
                fcLeft -= forecast(m);
            }
            System.out.printf("%s | %.1f%% | %s | %,d | $%.3f | %.0f%% | %.0f%% | %.0f%% | %.0f%%%n", s, 100 * spent / budget, out < 0 ? "never" : String.format("%02d:%02d", out / 60, out % 60), imps, 1000 * spent / imps, 100 * q[0] / spent, 100 * q[1] / spent, 100 * q[2] / spent, 100 * q[3] / spent);
        }
    }
}
```

Real output (JDK 21):

```text
1,439,215 opportunities in the day; bidding $2.00 CPM on all of them would win and cost $1,325; the budget is $464 (35%)
strategy | spent | ran out at | impressions | mean CPM paid | spend 00-06 | 06-12 | 12-18 | 18-24
ASAP | 100.0% | 13:21 | 462,850 | $1.002 | 60% | 28% | 12% | 0%
even per minute | 100.0% | 23:59 | 462,760 | $1.003 | 25% | 24% | 26% | 25%
traffic-shaped | 100.0% | 23:59 | 462,305 | $1.004 | 21% | 10% | 29% | 40%
bid pacing | 99.6% | never | 667,837 | $0.692 | 21% | 10% | 29% | 40%
```

What it says:
- **ASAP** spent the budget by 13:21: no ads in the evening, which is when this traffic peaks. Advertisers notice that.
- **Throttling** (bid on a fraction p of requests): "even per minute" spread the spend by the clock (25%, 24%, 26%, 25% in the four quarters); "traffic-shaped" followed the traffic (21%, 10%, 29%, 40%). Both used the budget up in the last minute. A random sample of requests costs the same on average, so the mean price stayed at $1.003 and $1.004 CPM, as with ASAP ($1.002).
- **Bid pacing** lowered the bid whenever spend was ahead of the traffic-shaped target. It won only the cheaper impressions: $0.692 CPM and 667,837 impressions against 462,305 (44% more) for the same money, spent in the same shape. It never quite reached the budget (99.6%): the controller lags.
- The catch: cheaper impressions can be worse ones (less visible, less likely to convert). Real bidders lower the bid by the predicted value of each impression rather than uniformly; the principle stays: **shade the price before you skip the request**.

## 10. Deep dive: enforcing a budget across many servers
> **In one line:** a counter that each server sees late lets every server spend the same last dollar; leases hand out the dollars instead.
>
> **Picture:** fifty shop assistants sharing one float: either each phones the office every few minutes to ask what is left, or each takes a small envelope of cash and comes back for another.

`BudgetSyncSim` has 50 servers spend one hot campaign's $1,000 at 2,000 wins a second (log-normal prices, median $2.00 CPM, mean $2.27). Either each server syncs every S seconds (adds its own spend to the store and reads the total, at staggered times) and stops when its view says the budget is gone, or it takes $5 leases from the store.

```java
import java.util.*;
public class BudgetSyncSim {                                                    // 50 exchange servers spend one campaign's budget; each knows the global total only as of its last sync
    public static void main(String[] a) {
        int S = 50; double budget = 1000; double tick = 0.010;                  // 10 ms steps; each server wins with probability 0.4 a step: 2,000 wins a second in all
        System.out.println("50 servers, 2,000 wins a second in all, prices median $2.00 CPM, budget $1,000 (about 220 s of spend)");
        System.out.println("design | spent | overspend | store calls | last win at");
        for (int sync : new int[]{1, 5, 10, 30, 60, 0}) {
            Random r = new Random(65); double global = 0; double[] local = new double[S]; double[] seen = new double[S]; long calls = 0; double last = 0;
            double[] slice = new double[S]; double free = budget; boolean[] done = new boolean[S];                // leases: the store hands out slices of what is left
            for (int t = 0; t < 400_000; t++) {
                double now = t * tick; boolean any = false;
                for (int k = 0; k < S; k++) {
                    if (sync > 0 && t % (sync * 100) == (k * sync * 100 / S)) { global += local[k]; local[k] = 0; seen[k] = global; calls++; }   // staggered syncs: add what I spent, read the total
                    if (r.nextDouble() >= 0.4) continue;
                    double c = 2.0 * Math.exp(0.5 * r.nextGaussian()) / 1000;
                    if (sync > 0) { if (seen[k] + local[k] + c > budget) continue; local[k] += c; any = true; last = now; }
                    else {
                        if (slice[k] < c) { if (done[k]) continue; free += slice[k]; slice[k] = 0; double g = Math.min(budget / 200, free); calls++; if (g < c) { done[k] = true; continue; } free -= g; slice[k] = g; }   // give back the crumb, take a fresh slice; "nothing left" means stop asking
                        slice[k] -= c; global += c; any = true; last = now;
                    }
                }
                if (!any && now > 300 && (sync == 0 || now > 300 + sync)) break;
            }
            double spent = global; for (double x : local) spent += x;
            System.out.printf("%s | $%,.2f | %s | %,d | %.2f s%n", sync > 0 ? "sync every " + sync + " s" : "leases of $5", spent, spent > budget ? String.format("+%.2f%%", 100 * (spent - budget) / budget) : String.format("none (under by $%.4f)", budget - spent), calls, last);
        }
    }
}
```

Real output (JDK 21):

```text
50 servers, 2,000 wins a second in all, prices median $2.00 CPM, budget $1,000 (about 220 s of spend)
design | spent | overspend | store calls | last win at
sync every 1 s | $1,004.44 | +0.44% | 15,051 | 221.68 s
sync every 5 s | $1,022.47 | +2.25% | 3,051 | 227.58 s
sync every 10 s | $1,044.58 | +4.46% | 1,551 | 234.79 s
sync every 30 s | $1,133.32 | +13.33% | 551 | 263.94 s
sync every 60 s | $1,266.00 | +26.60% | 301 | 307.53 s
leases of $5 | $1,000.00 | none (under by $0.0006) | 278 | 225.74 s
```

What it says:
- **Stale views overspend by about the spend rate times the sync interval:** $4.53 a second (2,000 × $0.00227) times 10 s is about $45; the run overspent by $44.58 (4.46%). At 60 s it was 26.60%, and the last win came 307.53 s in instead of about 222.
- **Syncing more often** cuts the overspend but costs calls: 15,051 store calls at 1 s for +0.44%. And the overspend grows with traffic, so a viral campaign overspends most.
- **Leases** cannot overspend: a server spends only money it has been given. 278 store calls (I counted them in an instrumented copy: 228 leases, more than 200 because the last ones are smaller and returned crumbs are leased again, plus one final request per server that found too little), and $0.0006 left unspent in crumbs smaller than a price. The cost: money sitting in idle servers' leases is unavailable to busy ones until returned; lease size trades store calls against that stranded money (lease a fraction of what is left, smaller near the end).
- **Billing still decides:** the budget service is the "may I bid" check; the deduplicated impression log is what is billed. If a server crashes holding a lease, the unspent part expires back to the campaign after a timeout (a lease with an expiry, as in LLD Day 50).

## 11. Deep dive: the budget counter inside one process (timed)
> **In one line:** inside a JVM, a hot budget counter is the same problem in miniature, with the same answer: hand out slices.
>
> **Picture:** eight clerks taking coins from one jar, against each clerk taking a handful at a time.

`BudgetBench` has 8 threads spend a budget of 16,000,000 units one unit at a time until it is gone; each pass checks that exactly 16,000,000 were spent. Four designs; each figure is the best of 3 passes after a warm-up.

```java
import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class BudgetBench {                                                      // 8 threads spend one campaign's budget, one unit at a time, and must never overspend: four ways to keep the counter
    static final int T = 8; static final long BUDGET = 16_000_000;
    interface Budget { boolean spend(int thread); }
    static Budget make(String d) {
        switch (d) {
            case "synchronized": return new Budget() { long left = BUDGET; public synchronized boolean spend(int t) { if (left <= 0) return false; left--; return true; } };
            case "AtomicLong CAS loop": { AtomicLong left = new AtomicLong(BUDGET); return t -> { long v; do { v = left.get(); if (v <= 0) return false; } while (!left.compareAndSet(v, v - 1)); return true; }; }
            case "AtomicLong decrement, undo": { AtomicLong left = new AtomicLong(BUDGET); return t -> { if (left.decrementAndGet() >= 0) return true; left.incrementAndGet(); return false; }; }
            default: { AtomicLong left = new AtomicLong(BUDGET); long[] mine = new long[T * 16]; boolean[] dry = new boolean[T * 16]; return t -> {   // a lease of up to 10,000 units per thread, padded apart
                int i = t * 16; if (mine[i] > 0) { mine[i]--; return true; } if (dry[i]) return false;
                long v, g; do { v = left.get(); g = Math.min(10_000, v); if (g <= 0) { dry[i] = true; return false; } } while (!left.compareAndSet(v, v - g));
                mine[i] = g - 1; return true; }; }
        }
    }
    static double pass(String d) throws Exception {
        Budget b = make(d); ExecutorService ex = Executors.newFixedThreadPool(T); CountDownLatch go = new CountDownLatch(1); Future<?>[] f = new Future<?>[T]; long[] won = new long[T];
        for (int k = 0; k < T; k++) { int id = k; f[k] = ex.submit(() -> { go.await(); long n = 0; int fails = 0; while (fails < 1000) { if (b.spend(id)) n++; else fails++; } won[id] = n; return null; }); }
        long t0 = System.nanoTime(); go.countDown(); for (Future<?> x : f) x.get(); long ns = System.nanoTime() - t0; ex.shutdown();
        long tot = 0; for (long w : won) tot += w; if (tot != BUDGET) throw new AssertionError(d + " spent " + tot);   // every design must spend exactly the budget
        return BUDGET / (ns / 1e9) / 1e6;
    }
    public static void main(String[] a) throws Exception {
        String[] ds = {"synchronized", "AtomicLong CAS loop", "AtomicLong decrement, undo", "leases of 10,000 per thread"};
        for (String d : ds) pass(d);                                            // warm-up
        System.out.printf("%d threads spend a budget of %,d units, one at a time; best of 3 passes; every pass spent exactly the budget%n", T, BUDGET);
        for (String d : ds) { double best = 0; for (int p = 0; p < 3; p++) best = Math.max(best, pass(d)); System.out.printf("%-28s | %6.1f M spends/s%n", d, best); }
    }
}
```

Real output (JDK 21):

```text
8 threads spend a budget of 16,000,000 units, one at a time; best of 3 passes; every pass spent exactly the budget
synchronized                 |    5.1 M spends/s
AtomicLong CAS loop          |   26.1 M spends/s
AtomicLong decrement, undo   |   57.5 M spends/s
leases of 10,000 per thread  | 2755.6 M spends/s
```

Over 7 runs (million spends a second):

| Design | Range |
|---|---|
| `synchronized` check and decrement | 3.3–5.2 |
| `AtomicLong` compare-and-set loop | 26.1–37.9 |
| `AtomicLong` decrement, undo if negative | 27.6–57.5 |
| leases of 10,000 per thread | 575.7–2811.9 |

What it says:
- All four are exact; none overspends. A `LongAdder`, the answer to hot counters on [Day 64](day-64-social-news-voting-and-ranking.md), is not on the list: it has no atomic "decrement only if positive", so it can count spend but cannot enforce a limit.
- The two `AtomicLong` designs still fight over one cache line. Leases touch the shared counter once per 10,000 spends and were at least 10 times faster than the faster `AtomicLong` design in every run (the smallest ratio of the 7 runs).
- The same shape as section 10: the shared counter is the store, the thread's lease is the server's lease.
- **How much to trust these figures:** a lease pass spends 16 M units in a few milliseconds (at 575.7–2811.9 million a second, 6 to 28 ms), so its figure swings with scheduling from run to run; read it as "an order of magnitude or more", not as a number. The two `AtomicLong` designs' ranges overlap, so I wouldn't rank them against each other from this.

## 12. Consistency: what must be exact
> **In one line:** billing is exact and deduplicated; budgets are enforced within a small tolerance; reports may lag.
>
> **Picture:** the ledger in ink, the budget whiteboard in marker, the daily report in pencil.

- **Exact:** one billable impression per auction id; the price is the clearing price signed into the pixel; publisher payouts and advertiser charges reconcile to the same events.
- **Bounded:** spend against budget. With leases, at most the outstanding leases can be spent after a crash is noticed; with syncing, about rate × interval (section 10). Contracts usually allow a small overdelivery, as I know it.
- **Eventual:** frequency caps (a user on two servers at once may see one extra impression), pacing decisions (a minute old), reports (minutes).

## 13. Failures
> **In one line:** a slow bidder, a dead budget store, or duplicated events must cost a little revenue, never a slow page or a double bill.
>
> **Picture:** the auctioneer goes on selling with the buyers who answer, and the back office checks every receipt against the ledger.

- **A bidder slows down or fails:** the deadline protects the page; a circuit breaker stops calling a bidder whose timeouts pass a threshold and probes it again later ([backend Day 29](../backend/day-29-resilience-patterns.md)).
- **The budget service is unreachable:** servers keep spending their current leases, then stop bidding for that campaign (fail closed: underspend rather than overspend).
- **An auction server crashes:** its leases expire back to the campaigns; in-flight auctions are lost (the publisher shows a fallback ad).
- **Duplicate or replayed impression events:** dedup by signed auction id within the billing window; replays after it are rejected by the signature's timestamp.
- **Clock and day boundaries:** budgets are per advertiser time zone; a day rollover is a new budget key, not a reset of the old one.
- **Fraud:** bots generate impressions; filtering (invalid traffic detection) runs on the event stream before billing.

## 14. Java built-ins used today, explained
> **In one line:** async calls with deadlines, atomics for counters, and executors for the benchmark.
>
> **Picture:** the auctioneer's stopwatch and coin jar.

- `CompletableFuture.orTimeout(ms, unit)` and `completeOnTimeout(value, ms, unit)`: end a callout at the deadline, with an exception or with a "no bid" value; `CompletableFuture.allOf` waits for all, which is why each callout needs its own timeout.
- `java.net.http.HttpClient.sendAsync`: non-blocking callouts over reused HTTP/1.1 or HTTP/2 connections.
- `AtomicLong.compareAndSet(expect, update)`: the "decrement only if positive" loop; `decrementAndGet` and `incrementAndGet`: decrement first, undo on failure.
- `LongAdder`: fast to add to, but `sum()` is not a snapshot and there is no conditional decrement, so it can't enforce a budget.
- `Executors.newFixedThreadPool`, `CountDownLatch`, `Future.get`: start all threads together and wait for them (backend Day 68).
- `Random(seed)`, `nextGaussian()`, `Math.exp`: seeded log-normal latencies and prices.

## 15. Common mistakes
> **In one line:** the usual ways an exchange is slow, overspends, or bills wrongly.
>
> **Picture:** the auctioneer's list of lessons learned.

1. Waiting for every bidder: the slowest of 30 sets every auction's time.
2. Passing on the publisher's `tmax` unchanged, leaving no time for the exchange itself.
3. One thread per callout: 444,441 in flight.
4. Calling every bidder for every request: bandwidth goes to no-bids.
5. Spending ASAP: the budget is gone by lunchtime.
6. Pacing only by skipping requests when lowering the bid would buy more.
7. Enforcing budgets with a periodically synced counter on a hot campaign.
8. Using a `LongAdder` (or any counter without a conditional decrement) as a limit.
9. Billing from bid responses or win notices instead of deduplicated impressions.
10. Unsigned impression pixels: forged or replayed billing events.
11. Resetting budgets at UTC midnight for an advertiser in another time zone.
12. Treating a frequency cap as exact across servers without saying it is approximate.

## 16. Every-corner checklist
> **In one line:** what to check before saying the design is done.
>
> **Picture:** the auctioneer's walk around the hall before the sale.

- Deadline budget: publisher's tmax = network + exchange work + bidders' tmax.
- Timeout chosen from a revenue-against-latency curve, per region.
- Bidder selection and QPS caps; circuit breakers for bad bidders.
- Floors, ties (by bidder id or random), price when only one bid clears the floor.
- First-price or second-price, and what bidders are told.
- Pacing mode and controller; behaviour when traffic is far from the forecast.
- Budget enforcement: leases with expiry; behaviour when the budget store is down (fail closed).
- Frequency caps: key, window, and the tolerance across servers.
- Billing: signed pixels, dedup by auction id, reconciliation.
- Logs: partitioning, retention, privacy (consent, deletion).
- Time zones and day boundaries.

## 17. Interview questions with answers
> **In one line:** short answers you can say in one breath, each backed by a run above.
>
> **Picture:** flash cards from the auctioneer's pocket.

1. **Why does an exchange need a timeout when bidders have a `tmax`?** Some bidders ignore it or stall; with 20 bidders the slowest reply set p99 at 546.5 ms here. The exchange closes the auction at its own deadline.
2. **How long should the timeout be?** Long enough to catch most of the revenue: here 100 ms kept 97.3%, 60 ms 88.2%; measure the curve.
3. **Why second-price?** Bidding your true value is the best strategy, so bidders don't need to guess; under first-price they shade. Many exchanges now run first-price, as I know it.
4. **How many callouts are in flight?** Little's law: rate × time, 5.6 M a second × 80 ms ≈ 444,000. That needs non-blocking I/O.
5. **How do you pace a budget?** A controller compares spend with a target curve (traffic-shaped) every minute and adjusts a throttle rate or a bid multiplier.
6. **Throttling or bid pacing?** Bid pacing bought 44% more impressions here for the same money, at the risk of buying worse ones.
7. **How do you stop overspend across 50 servers?** Leases: each server spends only a slice it was given; overspend is impossible, and a crash strands at most the outstanding slices until they expire.
8. **What does syncing every 10 s cost?** About the spend rate times 10 s: 4.46% on a campaign spending $4.53 a second.
9. **Why not a `LongAdder` for the budget?** It has no "decrement if positive"; it can count but not limit.
10. **What is billed?** Deduplicated, signed impression events, not bids or win notices.
11. **How is a frequency cap kept?** A counter per (user, campaign) with a TTL, checked before bidding; approximate across servers.
12. **What breaks first at peak?** Outbound bandwidth and connections (66.7 Gbit/s), not CPU.

## 18. Scenario-based questions
> **In one line:** a symptom, a cause, and what to do.
>
> **Picture:** the auctioneer's incident book.

1. **Page latency rose after a new bidder joined.** Its replies are slow; the deadline still holds, so check whether the exchange waits for all bidders; add a per-bidder timeout and a circuit breaker.
2. **A campaign spent well over its budget during a TV event.** Traffic jumped and spend was synced every 30 s; overspend grows with the spend rate (13.33% in our run at 2,000 wins a second); switch hot campaigns to leases.
3. **A campaign stopped at 11:00 every day.** It runs ASAP pacing; switch to traffic-shaped pacing.
4. **The advertiser complains that impressions are cheap but don't convert.** Bid pacing lowered the bid uniformly; pace on predicted value per impression.
5. **Billing shows more impressions than the auction log has wins.** Duplicated pixel events; dedup by signed auction id.
6. **Revenue dropped after a timeout change from 100 to 60 ms.** In our curve that change cut revenue from 97.3% to 88.2% of the no-timeout value, about 9% less; measure the curve per region before choosing.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the auctioneer's homework and pocket card.

- **Practice:** [Day 65 practice problems](day-65-practice-problems.md): estimates (A1–A3), design answers (frequency capping across regions, first-price bid shading, a bidder's own budget: B1–B3), and six coding tasks checked against Python (a second-price auction with floors, an auction with a deadline, a sliding-window frequency cap, synced-counter overspend, a lease allocator, a traffic-shaped budget plan in cents: C1–C6).
- **Quick revision:**
  - Fan-out × rate = callouts; Little's law = in flight.
  - The deadline ends the auction; revenue saturates well before everyone replies.
  - Second price: pay the next bid or the floor.
  - Pace with the traffic; shade the price before skipping requests.
  - Synced counters overspend by rate × interval; leases don't.
  - Bill only deduplicated, signed impressions.
