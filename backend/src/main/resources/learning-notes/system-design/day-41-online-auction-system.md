# System Design Day 41: Design an Online Auction System, Like eBay (requirements, estimates for 20 million live auctions: 265 bids a second on average, 529 at the evening peak, and 50 a second on one hot auction in its last minute; proxy bidding where you give a maximum and the system bids for you, with an engine that a closed-form rule caught pricing two edge cases wrong; sniping simulated on 10,000 auctions, where a hard close let snipers win 60.6% and lose 14.0% of their bids to network delay, a 2-minute soft close helped a little and a 10-minute one let the highest bidder win 99.8%; and 8 threads on one hot auction: a single writer applied 2 million bids several times faster than a lock or compare-and-set)

**Goal:**
- Design the system behind timed auctions: sellers list items with a start price and an end time, buyers bid, the highest bid at the end wins, and everyone sees the current price live.
- Explain the hard parts: **proxy bidding** (the price is set by the second-highest maximum, not the last bid), **the end of the auction** (what "on time" means when bids arrive in the last second, and whether to extend), **the hot auction** (thousands of bids on one item in one minute, which is one row and one key), **fan-out** of price updates to many watchers, and **closing** reliably (winner, payment, notifications) exactly once.
- Ready for: "Design eBay", "Design a bidding system", "How do you handle many bids at the same moment?", "What is sniping and how do you prevent it?", "How do you make sure the auction ends exactly once?", "How do you show the live price to 50,000 people?".

**How this was verified, honestly:**
- All four programs ran on JDK 21 (21.0.13.1) on 6 Dec 2026, with no libraries, on an 8-core Linux box.
- `AuctionEstimates`, `ProxyBid` and `Sniping` are deterministic (fixed seeds, no clocks) and each printed the same output on 3 runs (the same md5). The estimates and the sniping model use **made-up but stated numbers**: exact for those assumptions, useful for directions and ratios, not as facts about eBay.
- `HotAuction` measures real time on real threads, so its numbers change on every run; the ranges in §10 cover 7 runs.
- How eBay and other auction sites actually work (their increment table, proxy bidding, hard close; soft close on some other sites) is described **as I know it, not checked here**.
- **Three corrections made while building it:**
  - My first estimate of the peak bid rate was a formula that didn't model anything (it multiplied and divided by 24). It now says what it assumes: bids in an auction's last hour follow the ending rate, which is 3× at the evening peak; the rest are flat. That gives 2.0× the average.
  - The proxy engine matched the closed-form rule ("winner = highest maximum; price = second-highest maximum + one increment, capped at the winner's maximum") on only **9,801 of 10,000** random auctions. The 199 misses were all one case: after a tie capped the price at the leader's maximum, the leader raised their maximum and the price stayed put.
  - My first fix ("raise the price one increment") still missed **15**: the price can also be capped without a tie, when the challenger's maximum plus one increment passes the leader's. The engine now keeps the runner-up's maximum and recomputes from it whenever the leader raises: 10,000 of 10,000. I don't know what eBay does in these two edge cases; I chose the rule that makes the price depend only on the maxima.
- Builds on [Day 27](day-27-ticket-booking.md) (contention on hot items), [Day 39](day-39-live-comments-reactions.md) (live fan-out), [Day 17](day-17-payment-system.md) (payments), [Day 19](day-19-distributed-job-scheduler.md) (timers at scale) and [Day 38](day-38-distributed-lock-leader-election.md) (one owner per key).

## 1. The problem
> **In one line:** many buyers compete for one item until a deadline; the system must accept bids fairly, show the price live, and end each auction exactly once with the right winner and price.
>
> **Picture:** an auction house where the auctioneer takes sealed "up to" envelopes from people who can't stay, bids for them one step at a time, and the hammer falls at a fixed minute.

- **Sellers** create listings: title, photos, start price, optional reserve price, duration (1–10 days), optional "buy it now".
- **Buyers** search, watch items, and bid. With **proxy bidding** a buyer enters the most they'll pay; the system bids the smallest amount needed to keep them ahead.
- **At the end** the highest maximum wins at one increment above the second-highest maximum (or at the reserve, or the winner's maximum if that is lower). The winner pays; the seller ships.
- **The difficulty is time and crowding.** Most bids arrive near the end, often in the last seconds, and popular items get thousands of bids in a minute.

## 2. Key definitions
> **In one line:** the words of auction design.
>
> **Picture:** the labels on the auctioneer's board.

| Term | Meaning |
|---|---|
| Listing / auction | an item for sale with a start price, an end time and optional reserve |
| Bid | an offer; with proxy bidding, a bidder's **maximum** |
| Proxy bidding | the system bids for you, one increment at a time, up to your maximum |
| Current price | what the leader would pay now: the runner-up's maximum + one increment, capped at the leader's maximum |
| Increment | the minimum step between bids; grows with the price (a tiered table) |
| Minimum bid | current price + one increment (the start price for the first bid) |
| Reserve price | a hidden minimum; below it the item doesn't sell |
| Second-price auction | the winner pays about the second-highest bid (Vickrey); proxy bidding approximates it |
| Sniping | bidding in the last seconds so others can't respond |
| Hard close | the auction ends at a fixed time |
| Soft close (anti-sniping, popcorn) | a bid near the end extends the end time |
| Hot auction | one auction with a very high bid rate |
| Single writer | one process or thread owns an auction and applies its bids in order |
| Watcher | a user following an auction's live price |
| Coalescing | sending only the latest value at a fixed rate instead of every change |
| Settlement | after the close: charge the winner, notify both sides, start shipping |

## 3. Step 1: requirements
> **In one line:** agree what "fair", "live" and "ends on time" mean before drawing boxes.
>
> **Picture:** the house rules printed on the back of the auction catalogue.

**Functional:**
- Create, edit (before the first bid), cancel (with rules) and search listings.
- Place a bid (a maximum); see at once whether you lead, and the new current price.
- Proxy bidding with a tiered increment; ties go to the earlier maximum.
- Reserve price, buy-it-now (disappears after the first bid, as I know eBay's rule).
- Live current price and time left for watchers; outbid notifications (push, email).
- Close at the end time: winner, final price, payment, notifications; "no sale" below the reserve.
- History: every bid with its time, kept for disputes and fraud checks.

**Non-functional:**
- **Correctness first:** never two winners, never a lost accepted bid, price always follows the rules.
- **Fairness:** one clock (the server's) decides whether a bid was on time; bids on one auction are applied in one order.
- **Latency:** a bid's answer in about 100–200 ms; live price updates within about a second.
- **Scale:** tens of millions of live auctions; peaks of hundreds of bids a second overall and tens a second on one auction.
- **Availability:** bidding near the end must keep working; an outage at the end of an auction is visible and costly.

**Out of scope (say so):** payments internals (Day 17), search ranking (Day 18), shipping, seller ratings, fraud models (mentioned in §14).

## 4. Step 2: estimates
> **In one line:** the totals are small; the hot spots are the end of each auction and the most popular items.
>
> **Picture:** a quiet auction house all week, and a crowd around three lots at 9 pm on Sunday.

```java
public class AuctionEstimates {                                                 // back-of-envelope numbers for an eBay-sized auction site (assumptions printed with each line)
    public static void main(String[] args) {
        long live = 20_000_000L, endPerDay = live / 7;                         // 20 M live auctions, 7-day auctions on average
        double bidsPerAuction = 8, sold = 0.6;
        long bidsPerDay = Math.round(endPerDay * bidsPerAuction);
        System.out.printf("live auctions %,d; ending per day %,d (7-day average length)%n", live, endPerDay);
        System.out.printf("bids per day %,d (8 per auction) = %,.0f per second on average%n", bidsPerDay, bidsPerDay / 86_400.0);
        double lastHour = 0.5;                                                 // assume half of all bids come in the auction's last hour
        double endingPeakFactor = 3;                                           // and endings cluster in the evening: 3x the average ending rate at peak
        double peak = bidsPerDay / 86_400.0 * (lastHour * endingPeakFactor + (1 - lastHour));   // last-hour bids follow the ending rate; the rest stay flat
        System.out.printf("peak: %.0f%% of bids come in an auction's last hour and follow the ending rate (%.0fx in the evening); the rest are flat -> %,.0f bids/s (%.1fx average)%n",
            lastHour * 100, endingPeakFactor, peak, peak / (bidsPerDay / 86_400.0));
        double hotBidsLastMinute = 3_000, watchers = 50_000;
        System.out.printf("one hot auction: %,.0f bids in its last minute = %,.0f/s on ONE auction (a single row, a single key)%n", hotBidsLastMinute, hotBidsLastMinute / 60);
        System.out.printf("  push every bid to %,.0f watchers: %,.0f messages in that minute; coalesced to 4 updates/s: %,.0f%n", watchers, hotBidsLastMinute * watchers, 4 * 60 * watchers);
        long bidBytes = 120; double years = 1;
        System.out.printf("bid storage: %,d bytes per bid -> %,.1f GB per day, %,.1f TB per year (kept for disputes and fraud checks)%n", bidBytes, bidsPerDay * bidBytes / 1e9, bidsPerDay * bidBytes * 365 * years / 1e12);
        System.out.printf("auctions closing per second on average: %,.1f; at a 3x evening peak: %,.1f (each close = pick winner, charge, notify)%n", endPerDay / 86_400.0, endPerDay / 86_400.0 * 3);
        System.out.printf("sold per day at %.0f%%: %,d; at an average price of $40: $%,.0f a day%n", sold * 100, Math.round(endPerDay * sold), endPerDay * sold * 40);
    }
}
```

Real output (JDK 21):

```text
live auctions 20,000,000; ending per day 2,857,142 (7-day average length)
bids per day 22,857,136 (8 per auction) = 265 per second on average
peak: 50% of bids come in an auction's last hour and follow the ending rate (3x in the evening); the rest are flat -> 529 bids/s (2.0x average)
one hot auction: 3,000 bids in its last minute = 50/s on ONE auction (a single row, a single key)
  push every bid to 50,000 watchers: 150,000,000 messages in that minute; coalesced to 4 updates/s: 12,000,000
bid storage: 120 bytes per bid -> 2.7 GB per day, 1.0 TB per year (kept for disputes and fraud checks)
auctions closing per second on average: 33.1; at a 3x evening peak: 99.2 (each close = pick winner, charge, notify)
sold per day at 60%: 1,714,285; at an average price of $40: $68,571,408 a day
```

- **Overall load is modest:** 265 bids a second on average and about 529 at the evening peak. A handful of servers could handle it, if it were spread evenly.
- **It isn't spread evenly:** a hot auction's 50 bids a second all hit one auction's state. That's a problem of order and contention on one key, not of throughput (§10).
- **Fan-out is the big number:** pushing every bid to 50,000 watchers is 150 million messages in a minute. Sending only the latest price 4 times a second cuts that to 12 million, and the watchers see the same thing (Day 39's lesson).
- **Closings are a steady stream** of about 33 a second (99 at peak), each a small workflow: winner, payment, notifications.

## 5. Step 3: the API
> **In one line:** a few REST calls for listings and bids, and one live channel per watched auction.
>
> **Picture:** the counter where you hand in an envelope, and the screen above it showing the price.

```text
POST /auctions                         {title, startPrice, reserve?, endsAt, buyNow?}   -> {auctionId}
GET  /auctions/{id}                    -> {currentPrice, leaderMasked, bidCount, endsAt, status}
POST /auctions/{id}/bids               {maxAmount, idempotencyKey}  -> {accepted, youLead, currentPrice, minNextBid, endsAt}
GET  /auctions/{id}/bids               -> bid history (bidder names masked)
WS   /auctions/{id}/live               -> {currentPrice, bidCount, endsAt} at most a few times a second
GET  /me/bids                          -> auctions I bid on, whether I lead
```

- **The bid call carries an idempotency key,** so a retried request (a phone on a bad network) doesn't count twice.
- **The answer includes `endsAt`,** because a soft close can move it.
- **Leaders are masked** in public views (`j***n`), as auction sites usually do, as I know it.

## 6. Step 4: the data model
> **In one line:** a small, hot "auction state" per auction, and an append-only bid log.
>
> **Picture:** the auctioneer's slate (current price, leader) and the clerk's ledger of every envelope.

| Table | Key | Columns | Notes |
|---|---|---|---|
| `auction` | auction_id | seller, title, start_price, reserve, ends_at, status, version | listing details; rarely changes |
| `auction_state` | auction_id | leader_id, leader_max, runner_up_max, current_price, bid_count, ends_at, version | the hot row; owned by one writer |
| `bid` | (auction_id, seq) | bidder_id, max_amount, received_at, result (accepted / rejected + reason), idempotency_key | append-only; the source of truth for disputes |
| `watch` | (user_id, auction_id) | created_at | who to notify |
| `close_job` | auction_id | ends_at, state (pending / closing / done), attempts | drives settlement exactly once |

- **The bid log is the truth;** `auction_state` can be rebuilt by replaying it in sequence order (the event-sourcing idea from backend Day 31).
- **Leader maximums are secret.** Only the current price is public; the maximum never leaves the bidding service.
- **Partition everything by `auction_id`:** one auction's state and bids live together.

## 7. Step 5: the high-level design
> **In one line:** bids for an auction are routed to the one bidding worker that owns that auction; it applies them in order, logs them, and publishes the new price.
>
> **Picture:** each lot has its own auctioneer; all envelopes for that lot go to that auctioneer's desk.

```text
client ─► API gateway ─► Bid service (stateless: auth, validation, idempotency check)
                              │  route by auction_id (consistent hashing / a partitioned log)
                              ▼
                      Bidding worker that owns auction A  (single writer: state in memory)
                         │ 1. apply the bid with the proxy rules
                         │ 2. append to the bid log (durable) ── answer the client after this
                         │ 3. update auction_state (cache + DB)
                         ├─► price-updated event ─► Live service (coalesce 4/s) ─► WebSocket watchers
                         └─► outbid event ─► Notification service (push, email)
Timer service: ends_at index ─► at end time ─► close command into the same worker's queue
                                               ─► winner, price ─► Payment (Day 17) ─► notifications
```

- **Why a single writer per auction:** bids on one auction must be applied in one order anyway; doing it in one thread removes locks and retries from the hot path (§10). Ownership moves to another worker on failure, with fencing so the old owner can't keep writing (Day 38).
- **The close goes through the same queue** as the bids, so "a bid at 20:59:59.9" and "the close at 21:00:00" are ordered by the one owner: a bid applied before the close counts; one after doesn't.
- **Durability before the answer:** the bid is appended to the log (or a replicated partitioned log such as Kafka) before the client is told "you lead", so a crash can't forget an accepted bid.

## 8. Deep dive: proxy bidding and the price
> **In one line:** the price is the runner-up's maximum plus one increment, capped at the leader's maximum; keeping the runner-up's maximum in the state makes every update correct.
>
> **Picture:** the auctioneer holding sealed envelopes and calling out only as much as needed to beat the second envelope.

```java
import java.util.*;

public class ProxyBid {                                                         // proxy bidding: you give your maximum, the system bids for you one increment at a time
    static long inc(long p) {                                                   // a tiered increment table like eBay's (cents), as I know it
        long[][] t = {{100, 5}, {500, 25}, {2_500, 50}, {10_000, 100}, {25_000, 250}, {50_000, 500}, {100_000, 1_000}, {250_000, 2_500}, {500_000, 5_000}};
        for (long[] r : t) if (p < r[0]) return r[1];
        return 10_000;
    }
    static final class Auction {
        final long start; String leader; long leaderMax, price, second = -1; final List<String> log = new ArrayList<>();
        final Map<String, long[]> maxOf = new HashMap<>();                     // bidder -> {max, seq when that max was set}, for the closed-form check
        long seq = 0;
        Auction(long start) { this.start = start; price = start; }
        String bid(String who, long max) {
            seq++;
            if (leader == null) {
                if (max < start) return reject(who, max, "below the starting price " + money(start));
                leader = who; leaderMax = max; price = start; maxOf.put(who, new long[]{max, seq}); return ok(who, max);
            }
            if (who.equals(leader)) {                                           // the leader may raise their own maximum; the price doesn't move
                if (max <= leaderMax) return reject(who, max, "not above your own maximum");
                if (second >= 0) price = Math.min(max, second + inc(second));  // the price may have been capped at the old maximum: recompute from the runner-up
                leaderMax = max; maxOf.put(who, new long[]{max, seq}); return ok(who, max);
            }
            long min = price + inc(price);
            if (max < min) return reject(who, max, "below the minimum bid " + money(min));
            maxOf.put(who, new long[]{max, seq});
            if (max > leaderMax) { second = leaderMax; price = Math.min(max, leaderMax + inc(leaderMax)); leader = who; leaderMax = max; }
            else if (max == leaderMax) { second = max; price = leaderMax; }     // a tie: the earlier maximum wins, at that amount
            else { second = Math.max(second, max); price = Math.min(leaderMax, max + inc(max)); }   // outbid at once by the leader's proxy
            return ok(who, max);
        }
        String ok(String who, long max) { String s = who + " max " + money(max) + " -> leader " + leader + " at " + money(price); log.add(s); return s; }
        String reject(String who, long max, String why) { String s = who + " max " + money(max) + " -> rejected: " + why; log.add(s); return s; }
    }
    static String money(long c) { return String.format("$%d.%02d", c / 100, c % 100); }

    static String closedForm(Auction a) {                                       // winner = highest maximum (earliest on a tie); price = second maximum + one increment, capped
        List<Map.Entry<String, long[]>> b = new ArrayList<>(a.maxOf.entrySet());
        if (b.isEmpty()) return "no sale";
        b.sort((x, y) -> x.getValue()[0] != y.getValue()[0] ? Long.compare(y.getValue()[0], x.getValue()[0]) : Long.compare(x.getValue()[1], y.getValue()[1]));
        long w = b.get(0).getValue()[0];
        long price = b.size() == 1 ? a.start : b.get(1).getValue()[0] == w ? w : Math.min(w, b.get(1).getValue()[0] + inc(b.get(1).getValue()[0]));
        return b.get(0).getKey() + " at " + money(price);
    }
    public static void main(String[] args) {
        System.out.println("one auction, starting at $10.00:");
        Auction a = new Auction(1_000);
        a.bid("ann", 5_000); a.bid("bob", 1_500); a.bid("bob", 2_000); a.bid("cat", 1_000); a.bid("cat", 6_000); a.bid("ann", 7_500); a.bid("dan", 7_500); a.bid("ann", 7_000); a.bid("ann", 8_000);
        for (String s : a.log) System.out.println("  " + s);
        System.out.println("  closed form: " + closedForm(a) + "; engine: " + a.leader + " at " + money(a.price));
        Random r = new Random(41); int same = 0, n = 10_000, tiesSeen = 0;
        for (int k = 0; k < n; k++) {
            Auction x = new Auction(100 * (1 + r.nextInt(50)));
            for (int i = 0, m = r.nextInt(12); i < m; i++) {
                String who = "b" + r.nextInt(5); long max = r.nextInt(4) == 0 && x.leader != null ? x.leaderMax : 100 * (1 + r.nextInt(80)) + (r.nextBoolean() ? 0 : r.nextInt(100));
                if (max == x.leaderMax && !who.equals(x.leader)) tiesSeen++;
                x.bid(who, max);
            }
            String eng = x.leader == null ? "no sale" : x.leader + " at " + money(x.price);
            if (eng.equals(closedForm(x))) same++;
        }
        System.out.printf("%,d random auctions (up to 12 bids from 5 bidders, about 1 in 4 bids copying the leader's maximum): engine = closed form in %,d; tie attempts %,d%n", n, same, tiesSeen);
        System.out.println("increment examples: " + money(inc(99)) + " under $1, " + money(inc(2_499)) + " under $25, " + money(inc(99_999)) + " under $1,000, " + money(inc(600_000)) + " from $5,000");
    }
}
```

Real output (JDK 21):

```text
one auction, starting at $10.00:
  ann max $50.00 -> leader ann at $10.00
  bob max $15.00 -> leader ann at $15.50
  bob max $20.00 -> leader ann at $20.50
  cat max $10.00 -> rejected: below the minimum bid $21.00
  cat max $60.00 -> leader cat at $51.00
  ann max $75.00 -> leader ann at $61.00
  dan max $75.00 -> leader ann at $75.00
  ann max $70.00 -> rejected: not above your own maximum
  ann max $80.00 -> leader ann at $76.00
  closed form: ann at $76.00; engine: ann at $76.00
10,000 random auctions (up to 12 bids from 5 bidders, about 1 in 4 bids copying the leader's maximum): engine = closed form in 10,000; tie attempts 8,565
increment examples: $0.05 under $1, $0.50 under $25, $10.00 under $1,000, $100.00 from $5,000
```

- **Read the demo:** ann's $50 maximum is invisible; bob's $15 and $20 push the price to $20.50; cat's $60 takes the lead at $51 (ann's $50 + $1 increment); ann's $75 retakes it at $61; dan's $75 ties ann's, and the earlier maximum wins at $75; ann raising to $80 moves the price to $76 (the runner-up's $75 + $1).
- **The closed form checked the engine:** the engine updates the price bid by bid; the closed form computes it once from all the maxima. They agreed on 10,000 of 10,000 random auctions, but only after the two fixes described at the top. Both bugs were in the same place: **the leader raising their own maximum**, after the price had been capped at the old maximum. The fix was to store the runner-up's maximum in the state instead of trying to work it out from the price.
- **The increment table** grows with the price ($0.05 under $1, $0.50 under $25, $10 under $1,000, $100 from $5,000 here), like eBay's tiered table, as I know it.
- **Result for the bidder:** with proxy bidding, entering your true maximum early is a sensible strategy, because you never pay more than one increment above the runner-up.

## 9. Deep dive: the end of the auction, sniping and soft close
> **In one line:** with a hard close, the last seconds decide many auctions and network delay loses bids; extending the end on late bids lets everyone answer, but only if the extension is longer than people take to react.
>
> **Picture:** an auctioneer who drops the hammer at exactly 9 pm, versus one who waits "going once, going twice" after every new bid.

```java
import java.util.*;

public class Sniping {                                                          // last-second bids: a hard close vs a soft close that extends the auction
    record Bidder(int id, String type, int value) {}
    static final class Run { String leader; int leaderMax, price, second = -1, extensions; long end; boolean lostSnipe; }

    // one auction's last hour, event by event (seconds from the start of that hour; scheduled end = 3600); ext = soft-close window in seconds, 0 = hard close
    static Run auction(List<Bidder> bs, Random r, int ext) {
        Run a = new Run(); a.end = 3_600; a.price = 10;
        PriorityQueue<long[]> ev = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[2], y[2]));   // {time, bidder, seq, amount (-1 = "bid the minimum")}
        long seq = 0; Set<Integer> pending = new HashSet<>();
        for (Bidder b : bs) {
            switch (b.type) {
                case "proxy", "nibbler" -> ev.add(new long[]{r.nextInt(3_000), b.id, seq++, b.type.equals("proxy") ? b.value : -1});
                case "sniper" -> { long send = 3_600 - (1 + r.nextInt(10)); double latency = 0.2 + r.nextDouble() * 2.8; ev.add(new long[]{send + Math.round(latency), b.id, seq++, b.value}); }
            }
        }
        while (!ev.isEmpty()) {
            long[] e = ev.poll(); long t = e[0]; Bidder b = bs.get((int) e[1]);
            if (t > a.end) { if (b.type.equals("sniper")) a.lostSnipe = true; continue; }   // arrived after the close
            pending.remove(b.id);
            String who = "b" + b.id; int min = a.leader == null ? 10 : a.price + 1;
            int max = e[3] >= 0 ? (int) e[3] : min;                             // a nibbler bids just the minimum
            if (who.equals(a.leader) || max < min || max > b.value && e[3] < 0) continue;
            if (a.leader == null) { a.leader = who; a.leaderMax = max; a.price = 10; }
            else if (max > a.leaderMax) { a.second = a.leaderMax; a.price = Math.min(max, a.leaderMax + 1); a.leader = who; a.leaderMax = max; }
            else { a.second = Math.max(a.second, max); a.price = Math.min(a.leaderMax, max + (max == a.leaderMax ? 0 : 1)); }
            if (ext > 0 && a.end - t < ext) { a.end = t + ext; a.extensions++; }   // soft close: a bid in the last ext seconds moves the end to ext seconds after it
            for (Bidder n : bs)                                                 // nibblers who are not leading notice (after a delay) and bid again if they still can
                if (n.type.equals("nibbler") && !("b" + n.id).equals(a.leader) && a.price + 1 <= n.value && pending.add(n.id))
                    ev.add(new long[]{t + 15 + r.nextInt(286), n.id, seq++, -1});
        }
        return a;
    }
    public static void main(String[] args) {
        System.out.println("10,000 auctions, last hour simulated; 6 bidders each with a private value $50-$150 (increments of $1):");
        System.out.println("  proxy = enters its value early; nibbler = bids the minimum, reacts 15-300 s after being outbid; sniper = sends its value 1-10 s before the end, 0.2-3 s network delay");
        System.out.printf("  %-12s %13s %16s %15s %14s %16s %14s%n", "close", "top value won", "price/2nd value", "snipers won", "snipes lost", "extensions avg", "max");
        for (int ext : new int[]{0, 120, 600}) {
            Random r = new Random(4141); int n = 10_000, topWins = 0, sniperWins = 0, lost = 0, extMax = 0; double ratio = 0; long extSum = 0;
            for (int k = 0; k < n; k++) {
                List<Bidder> bs = new ArrayList<>(); String[] types = {"proxy", "nibbler", "nibbler", "nibbler", "sniper", "sniper"};
                for (int i = 0; i < 6; i++) bs.add(new Bidder(i, types[i], 50 + r.nextInt(101)));
                Run a = auction(bs, r, ext);
                int[] vals = bs.stream().mapToInt(Bidder::value).sorted().toArray(); int top = vals[5], second = vals[4];
                Bidder w = bs.get(Integer.parseInt(a.leader.substring(1)));
                if (w.value == top) topWins++; if (w.type.equals("sniper")) sniperWins++; if (a.lostSnipe) lost++;
                ratio += (double) a.price / second; extSum += a.extensions; extMax = Math.max(extMax, a.extensions);
            }
            System.out.printf("  %-12s %12.1f%% %16.3f %14.1f%% %13.1f%% %16.2f %14d%n", ext == 0 ? "hard" : "soft " + ext / 60 + " min", 100.0 * topWins / n, ratio / n, 100.0 * sniperWins / n, 100.0 * lost / n, (double) extSum / n, extMax);
        }
    }
}
```

Real output (JDK 21):

```text
10,000 auctions, last hour simulated; 6 bidders each with a private value $50-$150 (increments of $1):
  proxy = enters its value early; nibbler = bids the minimum, reacts 15-300 s after being outbid; sniper = sends its value 1-10 s before the end, 0.2-3 s network delay
  close        top value won  price/2nd value     snipers won    snipes lost   extensions avg            max
  hard                 55.3%            0.864           60.6%          14.0%             0.00              0
  soft 2 min           61.1%            0.900           57.5%           2.4%             3.97             34
  soft 10 min          99.8%            1.005           33.8%           0.9%            17.85             92
```

- **Hard close:** snipers won 60.6% of auctions and the highest-value bidder only 55.3%; 14.0% of auctions had a sniper's bid arrive after the end because of network delay. The price averaged 0.864 of the second-highest value: slow bidders never got to show what they'd pay.
- **Soft close, 2 minutes:** only slightly better (61.1%), because the slow bidders in this model take 15–300 s to react, often longer than the extension.
- **Soft close, 10 minutes:** the highest-value bidder won 99.8%, and the price came out at about the second-highest value plus the increment (ratio 1.005), like a proper second-price auction. The cost: on average 17.85 extensions per auction and up to 92, so some auctions ran many minutes, even hours, past their scheduled end.
- **Design choices:** eBay uses a hard close and proxy bidding, as I know it, and tells buyers to enter their real maximum (which makes sniping matter less, since the proxy answers instantly). Many other auction sites use a soft close. Either way: the server's clock decides, the rule is published, and late bids get a clear "the auction has ended" answer.
- **"Arrived after the end" is a real failure.** It doesn't come from the bidder's clock: a bid sent 2 s before the end with 3 s of delay is late. Show the time left from the server, and accept bids by when the server receives them.

## 10. Deep dive: one hot auction, many threads (timed)
> **In one line:** bids on one auction must be applied one at a time anyway; a single owner thread with a queue does that faster than many threads fighting over a lock or a compare-and-set.
>
> **Picture:** one auctioneer reading envelopes from a tray, versus eight people grabbing the same slate.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class HotAuction {                                                       // 8 threads bid on ONE auction: a lock, compare-and-set, or a single writer
    static final int THREADS = 8, BIDS = 250_000;
    record State(int leader, long leaderMax, long price, long second, long accepted, long rejected) {
        State bid(int who, long max) {                                          // proxy rules with a fixed increment of 1; returns a new state
            if (leader < 0) return new State(who, max, 1, -1, accepted + 1, rejected);
            if (who == leader) return max > leaderMax ? new State(who, max, second >= 0 ? Math.min(max, second + 1) : price, second, accepted + 1, rejected) : new State(leader, leaderMax, price, second, accepted, rejected + 1);
            if (max < price + 1) return new State(leader, leaderMax, price, second, accepted, rejected + 1);
            if (max > leaderMax) return new State(who, max, Math.min(max, leaderMax + 1), leaderMax, accepted + 1, rejected);
            if (max == leaderMax) return new State(leader, leaderMax, leaderMax, max, accepted + 1, rejected);
            return new State(leader, leaderMax, Math.min(leaderMax, max + 1), Math.max(second, max), accepted + 1, rejected);
        }
    }
    static final State EMPTY = new State(-1, 0, 0, -1, 0, 0);
    static long[][] amounts() { long[][] a = new long[THREADS][BIDS]; for (int t = 0; t < THREADS; t++) { Random r = new Random(100 + t); long base = 0; for (int i = 0; i < BIDS; i++) { base += r.nextInt(3); a[t][i] = base * 8 + t; } } return a; }   // rising bids, unique per thread

    interface Engine { void bid(int who, long max); State result() throws Exception; }
    static final class Locked implements Engine { State s = EMPTY; public synchronized void bid(int w, long m) { s = s.bid(w, m); } public synchronized State result() { return s; } }
    static final class Cas implements Engine {
        final AtomicReference<State> s = new AtomicReference<>(EMPTY); final LongAdder retries = new LongAdder();
        public void bid(int w, long m) { while (true) { State cur = s.get(), next = cur.bid(w, m); if (s.compareAndSet(cur, next)) return; retries.increment(); } }
        public State result() { return s.get(); }
    }
    static final class SingleWriter implements Engine {                         // callers only enqueue; one thread applies bids in arrival order
        final BlockingQueue<long[]> q = new ArrayBlockingQueue<>(65_536); volatile State s = EMPTY; final Thread writer; final long total;
        SingleWriter(long total) {
            this.total = total;
            writer = new Thread(() -> { List<long[]> buf = new ArrayList<>(); long done = 0; State st = EMPTY;
                try { while (done < total) { buf.clear(); buf.add(q.take()); q.drainTo(buf, 4_095); for (long[] b : buf) st = st.bid((int) b[0], b[1]); done += buf.size(); s = st; } } catch (InterruptedException e) { } });
            writer.start();
        }
        public void bid(int w, long m) { try { q.put(new long[]{w, m}); } catch (InterruptedException e) { throw new RuntimeException(e); } }
        public State result() throws Exception { writer.join(); return s; }
    }
    static String run(Engine e, long[][] a) throws Exception {
        CountDownLatch go = new CountDownLatch(1); List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) { int id = t; ts.add(new Thread(() -> { try { go.await(); } catch (InterruptedException x) { } for (long m : a[id]) e.bid(id, m); })); }
        ts.forEach(Thread::start); long t0 = System.nanoTime(); go.countDown(); for (Thread t : ts) t.join(); State s = e.result(); long ms = (System.nanoTime() - t0) / 1_000_000;
        long top = Long.MIN_VALUE; for (long[] r : a) for (long m : r) top = Math.max(top, m);
        boolean ok = s.leaderMax() == top && s.accepted() + s.rejected() == (long) THREADS * BIDS && s.price() <= s.leaderMax();
        return String.format("%,6d ms  %,6.1f M bids/s  accepted %,9d  rejected %,9d  checks %s", ms, (double) THREADS * BIDS / ms / 1_000, s.accepted(), s.rejected(), ok ? "ok" : "FAILED")
            + (e instanceof Cas c ? String.format("  CAS retries %,d", c.retries.sum()) : "");
    }
    public static void main(String[] args) throws Exception {
        long[][] a = amounts(); long total = (long) THREADS * BIDS;
        for (int w = 0; w < 3; w++) { run(new Locked(), a); run(new Cas(), a); run(new SingleWriter(total), a); }   // warm-up
        System.out.println(THREADS + " threads x " + BIDS + " bids on one auction (checks: winner = highest maximum, every bid counted once, price <= winner's maximum):");
        System.out.println("  synchronized      " + run(new Locked(), a));
        System.out.println("  compare-and-set   " + run(new Cas(), a));
        System.out.println("  single writer     " + run(new SingleWriter(total), a));
        State one = EMPTY; long t0 = System.nanoTime(); for (int t = 0; t < THREADS; t++) for (long m : a[t]) one = one.bid(t, m);
        System.out.printf("  one thread, no sharing: %,d ms (the same %,d bids applied in a loop)%n", (System.nanoTime() - t0) / 1_000_000, total);
    }
}
```

Real output (JDK 21):

```text
8 threads x 250000 bids on one auction (checks: winner = highest maximum, every bid counted once, price <= winner's maximum):
  synchronized         510 ms     3.9 M bids/s  accepted   333,967  rejected 1,666,033  checks ok
  compare-and-set      776 ms     2.6 M bids/s  accepted   333,850  rejected 1,666,150  checks ok  CAS retries 6,076,349
  single writer        100 ms    20.0 M bids/s  accepted   333,931  rejected 1,666,069  checks ok
  one thread, no sharing: 33 ms (the same 2,000,000 bids applied in a loop)
```

Over 7 runs (2,000,000 bids each run):

| Approach | Time | Bids per second | Note |
|---|---|---|---|
| `synchronized` | 443–600 ms | 3.3–4.5 M | threads queue for the lock |
| compare-and-set on an immutable state | 746–874 ms | 2.3–2.7 M | 2.8–3.1 retries per bid: work thrown away |
| single writer (queue + `drainTo` batches) | 97–104 ms | 19.2–20.6 M | callers only enqueue |
| one thread, no sharing | 25–35 ms | – | the bidding logic itself is cheap |

- **All approaches passed the checks** in every run (the winner is the highest maximum, every bid counted once, the price never above the winner's maximum), but they accepted slightly different numbers of bids, because the order of bids differed and a bid's acceptance depends on the price at that moment.
- **Compare-and-set was the slowest here:** with 8 threads on one value, most attempts fail and are redone. It shines when contention is low (many auctions, few bids each).
- **The single writer's catch:** a caller who enqueues doesn't know the result yet. A real system answers the client after the owner has applied and logged the bid (a future completed by the worker), which adds a little latency but keeps the ordering benefit. Here the callers didn't wait for answers, so its figure is an upper bound.
- **The real limits are elsewhere:** 2 million bids in under a second on one core is far more than any auction gets; the hard parts at scale are durability (the log write), routing every bid to the right owner, and failing over without two owners.

## 11. Deep dive: closing exactly once
> **In one line:** a timer fires the close, the owner applies it in order with the bids, and the settlement steps are idempotent so retries can't charge twice.
>
> **Picture:** the hammer falls once; the clerk then writes the invoice, and writing it twice must not bill twice.

- **Timers at scale:** an index on `ends_at` (a sorted set or a time-bucketed table) scanned every second, or a delayed-message queue; Day 19's job scheduler. With a soft close, `ends_at` moves, so the close command checks the current `ends_at` and does nothing if it was extended (it schedules itself again).
- **One owner decides:** the close is a command in the auction's own queue; after it, every bid gets "auction ended".
- **Settlement is a workflow:** mark CLOSED with the winner and price (one state change, guarded by the version), then create the order, charge with an idempotency key `auction_id`, and notify. Each step can be retried safely; a stuck step is visible in `close_job`.
- **Reserve not met:** close as "no sale" and tell the seller the highest maximum, or offer a second-chance offer, as some sites do.
- **Payment fails:** offer the item to the runner-up at their maximum, or relist; that's a business rule, but the state machine must allow it.

## 12. Live price for watchers
> **In one line:** publish the latest state per auction a few times a second, not every bid, through a fan-out tier near the users.
>
> **Picture:** the scoreboard updates every quarter second, not after every touch of the ball.

- Bidding workers publish `price-updated` events; a live service keeps the latest value per auction and sends it to subscribers at most 4 times a second (the 150 M → 12 M messages from §4).
- Watchers of a hot auction connect to many edge servers; each edge server subscribes once per auction and fans out locally (Day 39).
- The current price shown is a little behind the truth, so the bid answer, not the live screen, is authoritative: a bid placed on a stale price gets "you've been outbid, the minimum is now $X".

## 13. Caching
> **In one line:** cache listings and the public state widely; never cache what a bid decision depends on.
>
> **Picture:** the catalogue is printed in thousands of copies; the slate is only on the auctioneer's desk.

- Listing pages, photos and search results: CDN and caches, minutes of staleness are fine.
- Public auction state (price, bid count, end time): a cache updated by the owner on every change, read by pages and the live service.
- The bidding decision uses only the owner's in-memory state, never a cache.

## 14. Failures
> **In one line:** plan for a dead owner, a slow log, a flood of late bids and shill bidding.
>
> **Picture:** the auctioneer faints, the ledger runs out of pages, a mob rushes the desk, and someone keeps bidding on their own lot.

- **Owner crash:** another worker takes over the partition, replays the bid log to rebuild state, and fences the old owner (Day 38). Bids during the gap wait or get "try again"; near the end this is visible, so failover must take seconds, not minutes.
- **Bid log slow:** bids queue; answer with a timeout, and never say "accepted" before the log write.
- **Flood of bids in the last seconds:** the single writer absorbs them in order; per-user rate limits stop scripts (Day 7).
- **Duplicate requests:** idempotency keys on bids.
- **Clock skew:** only the owner's clock counts for "on time"; servers are synced with NTP, and the rule is "received by the owner before it applied the close".
- **Shill bidding** (sellers bidding up their own items): detection by account links and bid patterns, as I know fraud teams do it; out of scope for the core design, but the bid log must keep enough data for it.

## 15. Java built-ins used today, explained
> **In one line:** every API in today's programs.
>
> **Picture:** the auction house's tools.

| Built-in | What it does here |
|---|---|
| `record State(...)` | an immutable auction state; `bid` returns a new one, which makes compare-and-set possible |
| `AtomicReference.compareAndSet(cur, next)` | replaces the state only if nobody changed it since we read it; otherwise we retry |
| `LongAdder` | counts CAS retries from 8 threads without becoming a hot spot itself |
| `ArrayBlockingQueue.put` / `drainTo` | callers hand bids to the single writer; the writer takes up to 4,096 at once |
| `synchronized` methods | one thread at a time in the locked engine |
| `CountDownLatch` | starts all bidding threads at the same moment |
| `PriorityQueue<long[]>` with a comparator | the sniping simulation's event queue, ordered by time, then by creation order |
| `Map.Entry` sorting with a comparator | the closed form: highest maximum first, earliest on a tie |
| `String.format("$%d.%02d")` | money in cents printed as dollars, never as `double` |
| `Random(seed)` | the same 10,000 auctions every run |

## 16. Common mistakes
> **In one line:** the bugs that make auctions unfair or wrong.
>
> **Picture:** complaints at the auction house's front desk.

1. **Price = the last bid** instead of the runner-up's maximum + increment.
2. **Showing or leaking the leader's maximum.**
3. **Not keeping the runner-up's maximum,** so a leader raising their own maximum leaves the price wrong (§8, found by the closed-form check).
4. **Ties decided by arrival at different servers** instead of one order per auction.
5. **Using the client's clock** for "on time".
6. **A row lock per bid on the hot auction,** so the last minute times out.
7. **Answering "you lead" before the bid is durable.**
8. **Pushing every bid to every watcher.**
9. **Closing from two places** (a cron and a worker) without one owner or a version check: two winners or two charges.
10. **Soft close with a window shorter than reaction time,** which only looks fair (§9).
11. **Floating-point money.**
12. **No idempotency on bids or on the winner's charge.**

## 17. Every-corner checklist
> **In one line:** tick these before you say "done".
>
> **Picture:** the auctioneer's checklist before the sale.

- [ ] Proxy rules: minimum bid, increments, ties to the earlier maximum, runner-up maximum stored.
- [ ] Leader's maximum secret; public price only.
- [ ] One owner per auction; bids and the close in one queue; fencing on failover.
- [ ] Bid durable before the answer; idempotency key.
- [ ] Server-side time for "on time"; clear "ended" answer.
- [ ] Hard or soft close chosen and published; soft window longer than reaction time.
- [ ] Live price coalesced; fan-out through edge servers.
- [ ] Close exactly once; settlement idempotent; reserve and payment failure handled.
- [ ] Bid log kept for disputes and fraud.
- [ ] Rate limits per user; money in integer cents.

## 18. Interview questions with answers
> **In one line:** short, honest answers.
>
> **Picture:** flash cards.

1. **How is the price decided?** The runner-up's maximum plus one increment, capped at the leader's maximum; ties go to the earlier maximum.
2. **Why proxy bidding?** Bidders can't watch every auction; it approximates a second-price auction, where bidding your true value is sensible.
3. **How do you handle many bids at once on one auction?** Route all bids for an auction to one owner that applies them in order; it removes contention and gives one order.
4. **Why not a database row lock per bid?** It works at low rates, but a hot auction queues on one row, and lock waits plus transactions add latency right when it matters.
5. **What is sniping, and what can you do?** Bidding in the last seconds; use proxy bidding (so early bidders' maximums answer instantly) or a soft close with a window longer than human reaction time.
6. **Whose clock decides?** The owner's, when it applies the bid; never the client's.
7. **How do you end an auction exactly once?** A timer sends a close command to the owner's queue; the state change is guarded by a version; settlement steps use idempotency keys.
8. **How do you show the live price to 50,000 watchers?** Coalesce to a few updates a second and fan out through edge servers.
9. **What if the owner crashes?** Another worker takes the partition, replays the bid log, and fences the old one.
10. **How do you test the bidding rules?** Compare the step-by-step engine with a closed-form rule on thousands of random auctions; that's how two edge cases were found here.
11. **What's in the data model?** Listing, hot auction state (with the runner-up's maximum), an append-only bid log, watches, close jobs.
12. **How do you stop shill bidding?** Detection from account links and bid patterns; keep a full bid log; it's mostly outside the bidding path.

## 19. Scenario-based questions
> **In one line:** real complaints and what you'd do.
>
> **Picture:** the support inbox on Monday morning.

1. **"I bid at 20:59:59 and it says the auction had ended."** Network delay; the server received it after the close. Show server time, warn users in the last minute, and publish the rule.
2. **"I won at $76 but the other bidder's maximum was $75; why not $75?"** One increment above the runner-up is the rule; ties would have gone to the earlier bid at $75.
3. **"The price didn't change when I raised my maximum."** Correct if you were already leading and the price wasn't capped; if it was capped by a tie, it should move one increment (§8's bug).
4. **"Our hot auction timed out bids in the last minute."** Row-lock contention; move to a single owner per auction.
5. **"Two buyers both got 'you won' emails."** Two closers; route the close through the owner and guard the state change with a version.
6. **"A soft close made an auction run for six hours."** Expected with many late bidders; cap the number of extensions or the total extension if the business wants a limit, and say so in the rules.
7. **"The live page shows $50 but my $51 bid is rejected."** The page was a moment behind; the bid answer is authoritative and returns the new minimum.

## 20. Practice tasks
> **In one line:** do the practice set.
>
> **Picture:** the training room behind the auction floor.

[Day 41 practice problems](day-41-practice-problems.md): estimates (hot auction capacity, fan-out with coalescing, close-timer throughput), designs (sealed-bid auctions, live auctions with video, a reverse auction for procurement), and six Java problems (the increment table, proxy price, soft-close end time, server-time acceptance, coalesced updates, settlement with fallback to the runner-up).

## 21. Quick revision
> **In one line:** the card to keep.
>
> **Picture:** the auctioneer's crib sheet.

- Price = runner-up max + increment, capped; ties to the earlier max; store the runner-up's max.
- One owner per auction: bids and close in one queue; durable before "you lead".
- Server time decides; hard close + proxy, or soft close with a long enough window.
- Coalesce live updates; fan out at the edge.
- Close once, settle idempotently; payment failure → runner-up or relist.
- Integer cents; idempotency keys; bid log for disputes.
