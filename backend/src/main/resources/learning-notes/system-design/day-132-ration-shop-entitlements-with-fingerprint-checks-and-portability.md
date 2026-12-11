# System Design Day 132: Ration Shop Entitlements With Fingerprint Checks and Portability: Monthly Quotas per Member, Drawing in Two Parts, Fingerprint Retries and the OTP Fallback, Offline Shops With a Daily Cap, Migrants Drawing at a City Shop, Stock by Cards vs by Sales vs by Demand, Month-End Lapse, and Why Double Draws Take Rice From Someone Else (like a public distribution system with one-nation portability)

**Goal:**
- Design the system end to end. A family holds a **ration card** that entitles it to a fixed amount of subsidised rice every month (5 kg per member in the lab). It collects the rice at a **fair price shop** (the ration shop), proving who it is with a fingerprint at the shop's **ePoS** machine (a small online point-of-sale device). With **portability**, a migrant worker can draw his family's rice at any shop in the state, not only at his home shop. The system checks identity, prevents anyone drawing more than the month's entitlement, works when a shop's network is down, and sends each shop the right amount of stock at the start of the month.
- Understand the core idea in three parts:
  - **The entitlement is a counter per card per month, kept on the server:** every sale subtracts from it, at whichever shop it happens. The server is the only place that sees all shops, so only an online sale can be checked fully.
  - **An offline shop must choose between turning people away and trusting an old copy:** the lab's middle rule serves only the shop's own cards from last night's copy, at most 25 sales a day, and uploads them when the link is back.
  - **Stock follows demand only if you measure demand:** with portability, people move but the stock plan doesn't. Sending stock by the cards registered at a shop starves city shops and piles rice in villages; sending it by last month's *sales* can't see the people a shop turned away; sending it by last month's *demand* (everyone who came) fixes most of it.
- Know the trade-offs, measured in the lab: four rules on the same half-year: `BY_CARDS` (stock by registered cards, offline shops refuse everyone), `BY_SALES` (stock by last month's sales, offline shops serve their own cards up to a cap), `BY_DEMAND` (stock by last month's demand, same offline rule) and `LOOSE` (by demand, offline shops serve anyone with no cap).
- Know the numbers:
  - Estimates (assumptions, from memory): about **20 crore** cards and **5.4 lakh** shops nationally; **23.4 crore** visits a month, about **313 a second** on average and **1,463 a second** at the peak, but only **17 visits a day** at one shop; **40 lakh tonnes** of grain a month (**4 lakh** truckloads); about **9 TB** of visit records for 8 years.
  - In the lab (40 shops, 24,000 cards, January to June 2026, 1,829 migrants drawing at 5 city shops, 335 offline shop-days): `BY_CARDS` left **1,90,587.5 kg** of entitlement undrawn and turned people away **42,418** times for no stock, all at city shops, while **63,950 kg** sat unsold, mostly at village shops. `BY_SALES` cut the undrawn rice to **1,41,832.5 kg**; `BY_DEMAND` to **55,740 kg**. Refusing offline shops turned people away **16,362** times; the capped rule allowed **50 kg** of double draws, the uncapped one **195 kg**.
- Ready for: "Design the public distribution system", "How do you stop a ration card drawing twice at two shops?", "What does a shop do when the network is down?", "How do you send the right stock to each shop with portability?", "How do you design for fingerprint failures?".

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real ration, Aadhaar or government data was used.** The rules are **my own lab rules**, a simplification of how a public distribution system with portability works as I remember it (from memory, not checked against any government order or state rule, and with made-up numbers): 5 kg of rice per member a month; at most 2 sales (parts) per card a month; the first part of a "half" family is half the entitlement; up to 2 fingerprint tries (each passes with chance 95%, or 60% for worn fingerprints), then an OTP to a linked mobile (passes 97%); shops closed on Sundays and 3 **made-up** holidays (15 Jan, 26 Jan, 1 May); a turned-away family returns 1–3 days later, at most 5 visits per month; whatever isn't drawn by the month's end lapses; stock comes in 50 kg bags at the start of the month; an offline shop works from a copy of the server taken at the start of its first offline day and uploads its sales on the first day it is back online (and always at the month's end). The estimates' inputs are assumptions, stated in the program.
- `RationEst` and `RationSim` print the same output every run: the same md5 on 6 runs (`e12d3f46` and `7baa86be`). The pasted outputs are a 7th run.
- **The simulation (`RationSim`), with its checks:** a tiny world (two shops, six cards, January, every visit printed) and a half-year (24,000 cards, 808,120 visits over the four rules) on the same families, wants and outages.
  - **An independent ledger** has its own calendar (`LocalDate`), its own copy of the hash that decides fingerprints and return days, and its own state in hash maps (the server's counters, each offline shop's copy, the unsent offline sales). For every logged visit it checks: the day is a shop day of the right month, in time order; the visit is the one the rules say comes next for that want; the fingerprint/OTP result; the offline rule and the cap; the outcome and grams from its own state (blocked, short, no stock, served); stock never below 0; an online sale never takes a card over its entitlement or past 2 parts; every want ends by a rule (finished, blocked, gave up after 5 visits, or lapsed); each month's deliveries follow the rule; every metric equals its own count.
  - **0 failed checks** in 8,387,408 for the 4 rules and the tiny world. **10 planted bugs** must each fail a check, and all 10 do.
- **An independent check:** `xcheck.py` reads the dumped half-year (the cards, the wants, the offline days) and re-runs all 4 rules in plain Python (a `heapq` of visits, `datetime` for the calendar, dicts for the server and the copies). It compares every visit, every month's deliveries and every metrics row: **0 of 808,120 visits differ, 0 of 8 rows differ**. A test of the test changes 100 random visits' grams in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - The first version sorted each day's visits by the raw 0–999 hash instead of by the minute it gives (`480 + hash % 600`), so the printed tiny world showed a 12:22 visit before an 11:28 one. I saw it in the output, fixed the sort to use the minute, and added a ledger check that visits are in time order. The half-year numbers moved slightly (225,176 → 225,169 visits under `BY_CARDS`).
  - The first version had three rules. Its `BY_SALES` rule (then called `BY_DRAWS`) still turned people away 29,175 times for no stock, because sales can't show the people a shop sent away. I added `BY_DEMAND` as a fourth rule to measure that, and split the offline rule out so each rule is a pair (stock rule, offline rule).
  - In the tiny world I moved card 2's first visit from Sunday 4 Jan (rolled to Monday, when shop 0 was online) to Tuesday 6 Jan, so it lands on an offline day, and chose the seed `23` for card 1 so its first fingerprint visit fails and the second passes. These choices only change which rules the tiny world shows.
  - The ledger, `xcheck.py` and the 10 planted bugs agreed on their first run.

---

## 1. The problem
Crores of families depend on a fixed monthly ration at a low price. Each family's card says how much it may draw; the shops are small, run by one dealer with an ePoS machine on a mobile network; families come when they can, often in the first ten days after wages; some members have worn fingerprints from manual work; lakhs of workers live in a city far from their home shop. The system must give every family its full ration and never more, at any shop, even when a shop's network is down, and it must get the right number of bags to each shop before the month starts, without knowing exactly who will come where.

**Real-life analogy:** a hostel mess where each student's monthly meal card has a fixed number of meals. Any mess in the campus will feed you if the central register says you have meals left. If one mess's link to the register is down, the cook can refuse everyone, or feed his own regulars from yesterday's printout (but not strangers, whose meals he can't see), or feed anyone and hope. And the kitchen manager must decide how much rice each mess cooks: by how many students are registered there, by how many meals it served last month, or by how many students came asking.

## 2. Key definitions
- **Ration card:** a family's card listing its members; it fixes the **entitlement**: how much it may draw each month (5 kg of rice per member in the lab).
- **Fair price shop (FPS) / ration shop:** the shop that sells the ration. **Dealer:** the person who runs it. **Home shop:** the shop the card is registered at.
- **ePoS:** the shop's electronic point-of-sale machine, with a fingerprint reader, online to the state server.
- **Biometric authentication:** proving identity with a fingerprint (or iris) checked against a central identity database. **OTP fallback:** a one-time password sent to the card's linked mobile when fingerprints fail.
- **Portability:** drawing the card's ration at a shop other than the home shop. **Migrant:** a card holder who lives and draws at a shop far from home.
- **Part / part draw:** one sale; a family may split its month into at most 2 parts (lab rule).
- **Lapse:** the entitlement not drawn by the month's end is gone; it doesn't carry over (lab rule).
- **Allocation:** the stock sent to each shop at the start of the month. **Closing balance:** stock left at the shop at the month's end, which counts towards next month's allocation.
- **Offline mode:** selling while the shop can't reach the server, from a local **copy** of the counters, with the sales **uploaded** later.
- **Double draw:** a card drawing more than its entitlement in a month, by using two shops that can't see each other's sales in time.
- **Censored demand:** demand you can't see in your data because it was refused (a sale that didn't happen leaves no sales record).

## 3. Step 1: requirements
**Functional:**
- Keep each card's members, home shop and entitlement; reset each card's monthly counter at the month's start.
- At a shop: identify the card, authenticate a member (fingerprint, then OTP), show what is left this month, sell up to it, print a receipt, and update the counter.
- Portability: any shop in the state can sell to any card, online.
- Offline mode: a rule for what a shop may do when its link is down, and a safe upload later.
- Allocation: each month, compute every shop's allocation within the state's quota, subtract its closing balance, and dispatch bags from warehouses.
- Reports: undrawn entitlement, stock-outs, leftover stock, double draws, failed authentications; complaints and audits.

**Non-functional:**
- **Correct counters:** a card can never draw more than its entitlement through online sales, even with two shops selling to it at the same second.
- **Works on bad networks:** a shop's sale must complete in seconds on a weak mobile link; offline shops keep working within a safe limit.
- **Fair to people with worn fingerprints:** a fallback that isn't "come back tomorrow".
- **Peak-ready:** the first ten days of the month and the morning hours carry most visits.
- **Auditable:** every sale, authentication result and stock movement kept for years (8 years assumed).

## 4. Step 2: estimates
```java
// HLD Day 132 estimates: a national ration (public distribution) system. Every input is an assumption, from memory, rounded.
public class RationEst {
    public static void main(String[] a) {
        double people = 80e7, cards = 20e7, shops = 5.4e5, kgPerPerson = 5, drawShare = 0.90, visitsPerDraw = 1.3;
        double openDays = 26, hours = 8, earlyShare = 0.60, earlyDays = 10, triesPerVisit = 1.15, bytesPerVisit = 400, years = 8;
        double visits = cards * drawShare * visitsPerDraw;                     // a month
        double avgPerSec = visits / (openDays * hours * 3600);
        double earlyPerSec = visits * earlyShare / (earlyDays * hours * 3600);
        double peakPerSec = earlyPerSec * 3;                                   // the busiest hour of the busiest day, assumed 3x the early-days average
        double perShopDay = visits / shops / openDays, perShopHourPeak = visits * earlyShare / shops / earlyDays / hours;
        double tonnes = people * kgPerPerson / 1000, trucks = tonnes / 10;    // 10-tonne trucks
        double storeTB = visits * 12 * years * bytesPerVisit / 1e12;
        double offlineShops = shops * 0.02;                                    // 2% of shops offline on a day
        System.out.printf("visits a month:                %,.0f (%.1f crore)%n", visits, visits / 1e7);
        System.out.printf("average visits a second:       %,.0f%n", avgPerSec);
        System.out.printf("first-10-days average:         %,.0f a second%n", earlyPerSec);
        System.out.printf("peak (3x that):                %,.0f a second, %,.0f fingerprint/OTP checks a second%n", peakPerSec, peakPerSec * triesPerVisit);
        System.out.printf("one shop: %.0f visits a day on average, %.1f an hour in the first 10 days%n", perShopDay, perShopHourPeak);
        System.out.printf("rice and wheat a month:        %,.0f tonnes = %,.0f truckloads of 10 t%n", tonnes, trucks);
        System.out.printf("visit records for %d years:     %.1f TB at %.0f bytes each%n", (int) years, storeTB, bytesPerVisit);
        System.out.printf("shops offline on a day (2%%):   %,.0f%n", offlineShops);
    }
}
```

Real output (JDK 21):

```text
visits a month:                234,000,000 (23.4 crore)
average visits a second:       313
first-10-days average:         488 a second
peak (3x that):                1,463 a second, 1,682 fingerprint/OTP checks a second
one shop: 17 visits a day on average, 3.3 an hour in the first 10 days
rice and wheat a month:        4,000,000 tonnes = 400,000 truckloads of 10 t
visit records for 8 years:     9.0 TB at 400 bytes each
shops offline on a day (2%):   10,800
```

**What the numbers say:**
- The national peak (about 1,500 sales a second) is ordinary for a well-built service; the hard parts are not throughput but **counters that are correct across shops**, **weak networks** at the shops, and **the identity service** that every visit calls (about 1,700 checks a second at the peak).
- One shop sees only a few visits an hour. A shop can easily keep its own cards' counters locally; it can't know what its cards drew elsewhere.
- The physical side is big: 4 lakh truckloads a month. An allocation that is 10% wrong moves lakhs of tonnes to the wrong shops.

## 5. Step 3: the API
- `GET /cards/{id}/month` → `{members, entitlementGrams, drawnGrams, parts, homeShop}` (what is left this month).
- `POST /auth {cardId, memberId, fingerprint | otp}` → `{authToken}` or `{failed, triesLeft, otpSent}`; the token is short-lived and bound to the shop.
- `POST /sales {authToken, shopId, cardId, grams, saleId}` → `{saleId, drawnGrams, receipt}`; idempotent on `saleId` (made on the ePoS), refused if it would pass the entitlement or 2 parts.
- `POST /shops/{id}/offline-sales [{saleId, cardId, grams, at}]` → `{accepted, overdrawn: [...]}` (the upload after an outage; idempotent per `saleId`).
- `GET /shops/{id}/copy?month=` → the counters of the shop's own cards (the offline copy, downloaded each evening).
- `POST /allocations/{month}/run` → computes every shop's allocation; `GET /shops/{id}/stock`.

## 6. Step 4: the data model
- `card(id, home_shop, status)`, `member(card_id, id, auth_ref)`, `entitlement_rule(valid_from, grams_per_member, max_parts)`.
- `card_month(card_id, month, entitlement_g, drawn_g, parts, version)`: one row per card per month, the counter every online sale updates.
- `sale(sale_id UNIQUE, card_id, month, shop_id, grams, at, mode: ONLINE|OFFLINE, uploaded_at)`.
- `auth_attempt(id, card_id, shop_id, at, kind: FINGER|OTP, ok)`.
- `visit_demand(shop_id, month, card_id)`: who came to a shop, even if refused (the input to `BY_DEMAND`).
- `shop_stock(shop_id, month, opening_g, delivered_g, sold_g, closing_g)`, `allocation(shop_id, month, target_g, delivered_g, rule)`.
- Partition `card_month` and `sale` by month and card id: a sale touches one card's row.

## 7. Step 5: the high-level design
1. **ePoS app at the shop:** reads the card number, captures the fingerprint, calls the authentication service, then the sale service; keeps a local store of the shop's own cards' counters (the copy) and a queue of offline sales.
2. **Authentication service:** forwards fingerprints to the identity provider, counts tries, sends OTPs to linked mobiles, issues a short-lived token bound to (card, shop).
3. **Sale service:** checks the token, then updates `card_month` with one conditional write: `UPDATE card_month SET drawn_g = drawn_g + :g, parts = parts + 1 WHERE card_id = :c AND month = :m AND drawn_g + :g <= entitlement_g AND parts < 2`. One row, one atomic check: two shops selling to the same card at the same second can't both pass.
4. **Offline upload service:** accepts a shop's queued sales after an outage, applies them (they are real sales: the rice is gone), and flags any that took a card past its entitlement for recovery and review.
5. **Allocation service:** at the month's end, computes each shop's target (Section 12), scales to the state's quota, subtracts closing balances, and sends dispatch orders to the warehouses.
6. **Demand log:** every visit (served or not) is recorded per shop and month; this is what makes `BY_DEMAND` possible.
7. **Reports and alerts:** shops with stock-outs, piles of leftover stock, many offline days, many failed fingerprints, cards with overdraws.

## 8. Deep dive: the rules
**A visit, written as a function.** A family (want `w`, card `c`, entitlement `e`) visits shop `s` on day `d`:
1. **Online shop:** fingerprint try 1, try 2, then OTP if a mobile is linked; if all fail → `AUTH` (come back in 1–3 days).
2. **Offline shop:** `BY_CARDS` → `OFFLINE` (come back). `BY_SALES` and `BY_DEMAND` → a card from another shop gets `OFFLINE`; after 25 offline sales today → `CAP`. `LOOSE` → serve anyone.
3. **What is left**, from the server (online) or from the shop's copy plus its own offline sales (offline): if nothing is left or 2 parts are used → `BLOCKED` (done).
4. **The ask:** the rest of the entitlement; for a "half" family's first part, half the entitlement.
5. **Stock:** sell `min(ask, stock)`. `0` → `STOCK` (come back); less than the ask → `SHORT` (it counts as a part; come back for the rest); else `SERVED`. After a first half, the family returns 2–11 days later.
6. **Return days** roll over Sundays and holidays; a return after the month's end **lapses**; the 5th failed visit **gives up**.

**Stock rules.** Each month, each shop's target in 50 kg bags (rounded up):
- `BY_CARDS`: the entitlements of the cards registered at the shop.
- `BY_SALES`: last month's sales at the shop × 1.05.
- `BY_DEMAND` and `LOOSE`: the entitlements of every card that visited the shop last month (served or not) × 1.05.
- If the targets add up to more than the state's quota (the `BY_CARDS` total), each is scaled down to fit (cut to whole bags). Delivery = target − closing balance (never below 0). January uses `BY_CARDS` for every rule.

**Offline copy and upload.** On a shop's first offline day, its copy is the server's counters at the start of that day. Its offline sales are uploaded at the start of its next online day, and every shop uploads at the month's end. A card's real total is everything it drew; anything above `e` is a **double draw**.

## 9. The simulation: a tiny world, half a year, ten planted bugs
```java
import java.io.*;
import java.util.*;

// HLD Day 132 lab: ration shops with monthly entitlements, fingerprint/OTP checks, offline shops and portability.
// My own lab rules (simplified, from memory, made-up numbers): see Section 8 of the lesson.
public class RationSim {
    static final int[] MS = {0, 31, 59, 90, 120, 151, 181};          // month starts; day 0 = Thu 1 Jan 2026
    static final String[] MON = {"Jan", "Feb", "Mar", "Apr", "May", "Jun"}, DOW = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    static final Set<Integer> HOL = Set.of(14, 25, 120);               // made-up shop holidays: 15 Jan, 26 Jan, 1 May
    static final int BAG = 50_000, CAP = 25, VISITS = 5;               // grams per bag, offline sales per shop-day, visits per want
    static final String[] POL = {"BY_CARDS", "BY_SALES", "BY_DEMAND", "LOOSE"};   // a stock rule + an offline rule
    static final int[] STOCK_RULE = {0, 1, 2, 2}, OFF_RULE = {0, 1, 1, 2};       // stock: 0 cards, 1 last sales, 2 last demand; offline: 0 refuse, 1 capped home-only, 2 free
    static final String[] OUT = {"SERVED", "SHORT", "AUTH", "OFFLINE", "CAP", "STOCK", "BLOCKED"};
    static final int SERVED = 0, SHORT = 1, AUTH = 2, OFFLINE = 3, CAPPED = 4, STOCK = 5, BLOCKED = 6;
    static Set<String> BUG = Set.of();
    static boolean bug(String b) { return BUG.contains(b); }
    static boolean open(int d) { return bug("OPEN_ON_SUNDAY") || (d + 3) % 7 != 6 && !HOL.contains(d); }

    record Want(int id, int card, int month, int shop, int first, boolean half, long seed) {}
    static class World { int S, N, months; int[] home, mem, work; boolean[] worn, linked, fraud; List<List<Want>> wants = new ArrayList<>(); boolean[][] off; }
    static class Res { List<int[]> visits = new ArrayList<>(); long[][] deliv; long[] m = new long[19]; }
    static final String[] MET = {"visits", "sales", "portability sales", "offline sales", "rice sold (kg)", "rice delivered (kg)", "stock left on 30 Jun (kg)",
        "card-months wanting rice", "card-months fully served", "entitlement not drawn (kg)", "drawn above entitlement (kg)",
        "turned away: fingerprint/OTP", "turned away: shop offline", "turned away: offline cap", "turned away: no stock", "short sales (shop ran out)",
        "blocked (nothing left to draw)", "gave up after 5 visits", "lapsed at month end"};

    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int r(long seed, int j, int f) { return (int) Long.remainderUnsigned(mix(seed + 0x9E3779B97F4A7C15L * (j * 8 + f + 1)), 1000); }
    static long bagUp(long g) { return (g + BAG - 1) / BAG * BAG; }

    static Res run(World w, int pol) {
        int S = w.S, N = w.N; Res res = new Res(); res.deliv = new long[w.months][S];
        long[] stock = new long[S], soldPrev = new long[S], demPrev = new long[S], tgtStatic = new long[S];
        for (int c = 0; c < N; c++) tgtStatic[w.home[c]] += 5000L * w.mem[c];
        long quota = 0; for (int s = 0; s < S; s++) { tgtStatic[s] = bagUp(tgtStatic[s]); quota += tgtStatic[s]; }
        int[] drawn = new int[N], parts = new int[N];
        int[][] snapD = new int[S][], snapP = new int[S][];
        List<List<int[]>> unsynced = new ArrayList<>(); List<Map<Integer, int[]>> local = new ArrayList<>();
        for (int s = 0; s < S; s++) { unsynced.add(new ArrayList<>()); local.add(new HashMap<>()); }
        boolean[] inOutage = new boolean[S];
        for (int m = 0; m < w.months; m++) {
            long[] tgt = tgtStatic.clone();
            if (STOCK_RULE[pol] > 0 && m > 0) {
                long[] base = STOCK_RULE[pol] == 1 ? soldPrev : demPrev;
                long sum = 0; for (int s = 0; s < S; s++) { tgt[s] = bagUp((base[s] * 105 + 99) / 100); sum += tgt[s]; }
                if (sum > quota) for (int s = 0; s < S; s++) tgt[s] = tgt[s] * quota / sum / BAG * BAG;
            }
            for (int s = 0; s < S; s++) { long dl = bug("IGNORE_CLOSING") ? tgt[s] : Math.max(0, tgt[s] - stock[s]); stock[s] += dl; res.deliv[m][s] = dl; res.m[5] += dl; }
            Arrays.fill(drawn, 0); Arrays.fill(parts, 0); boolean[] wanted = new boolean[N]; long[] sold = new long[S], dem = new long[S]; Set<Long> seen = new HashSet<>();
            List<Want> ws = w.wants.get(m); int end = MS[m + 1];
            List<List<int[]>> bucket = new ArrayList<>(); for (int d = 0; d < 181; d++) bucket.add(new ArrayList<>());
            for (int i = 0; i < ws.size(); i++) { wanted[ws.get(i).card()] = true; schedule(bucket, res, i, 0, ws.get(i).first(), end); }
            for (int d = MS[m]; d < end; d++) {
                for (int s = 0; s < S; s++) {
                    if (!w.off[s][d] && inOutage[s]) { sync(unsynced.get(s), drawn, parts); local.get(s).clear(); inOutage[s] = false; }
                    if (w.off[s][d] && !inOutage[s]) { snapD[s] = drawn.clone(); snapP[s] = parts.clone(); inOutage[s] = true; }
                }
                int[] offSales = new int[S]; List<int[]> today = bucket.get(d);
                today.sort(Comparator.<int[]>comparingInt(a -> r(ws.get(a[0]).seed(), a[1], 5) % 600).thenComparingInt(a -> ws.get(a[0]).card()).thenComparingInt(a -> ws.get(a[0]).id()));
                for (int[] it : today) {
                    Want x = ws.get(it[0]); int j = it[1], c = x.card(), s = x.shop(), e = 5000 * w.mem[c]; boolean off = w.off[s][d];
                    int out = -1, g = 0, D, P; boolean wasHalf = false;
                    if (seen.add((long) s * N + c)) dem[s] += e;
                    int[] loc = local.get(s).getOrDefault(c, new int[2]);
                    if (!off) { D = drawn[c]; P = parts[c]; } else { D = snapD[s][c] + loc[0]; P = snapP[s][c] + loc[1]; }
                    if (!off) {
                        int thr = w.worn[c] ? 600 : 950;
                        boolean ok = r(x.seed(), j, 0) < thr || !bug("AUTH_ONE_TRY") && r(x.seed(), j, 1) < thr || (w.linked[c] || bug("OTP_WITHOUT_LINK")) && r(x.seed(), j, 2) < 970;
                        if (!ok) out = AUTH;
                    } else if (OFF_RULE[pol] == 0) out = OFFLINE;
                    else if (OFF_RULE[pol] == 1 && s != w.home[c] && !bug("PORT_OFFLINE")) out = OFFLINE;
                    else if (OFF_RULE[pol] == 1 && offSales[s] >= CAP && !bug("NO_CAP")) out = CAPPED;
                    if (out < 0) {
                        int rem = e - D;
                        if (rem <= 0 || P >= (bug("THIRD_PART") ? 3 : 2)) out = BLOCKED;
                        else {
                            int req = x.half() && P == 0 ? Math.min(e / 2, rem) : rem; wasHalf = req < rem;
                            g = bug("SHORT_GIVES_FULL") ? req : (int) Math.min(req, stock[s]);
                            if (g == 0) out = STOCK;
                            else {
                                out = g < req ? SHORT : SERVED; stock[s] -= g; sold[s] += bug("DYNAMIC_HOME_ONLY") && s != w.home[c] ? 0 : g;
                                res.m[1]++; res.m[4] += g; if (s != w.home[c]) res.m[2]++;
                                if (!off) { drawn[c] += g; parts[c]++; }
                                else { loc[0] += g; loc[1]++; local.get(s).put(c, loc); unsynced.get(s).add(new int[]{c, g}); offSales[s]++; res.m[3]++; }
                            }
                        }
                    }
                    res.visits.add(new int[]{x.id(), j, s, d, 480 + r(x.seed(), j, 5) % 600, out, g, off ? 0 : 1}); res.m[0]++;
                    if (out >= AUTH && out <= STOCK) res.m[9 + out]++; if (out == SHORT) res.m[15]++; if (out == BLOCKED) res.m[16]++;
                    int next = out == SERVED ? (wasHalf ? d + 2 + r(x.seed(), j, 4) % 10 : -1) : out == BLOCKED ? -1 : d + 1 + r(x.seed(), j, 3) % 3;
                    if (next >= 0) { if (j + 1 < VISITS) schedule(bucket, res, it[0], j + 1, next, end); else res.m[17]++; }
                }
            }
            if (!bug("NO_MONTH_END_SYNC")) for (int s = 0; s < S; s++) { sync(unsynced.get(s), drawn, parts); local.get(s).clear(); inOutage[s] = false; }
            for (int c = 0; c < N; c++) if (wanted[c]) {
                int e = 5000 * w.mem[c]; res.m[7]++; if (drawn[c] >= e) res.m[8]++;
                res.m[9] += Math.max(0, e - drawn[c]); res.m[10] += Math.max(0, drawn[c] - e);
            }
            soldPrev = sold; demPrev = dem;
        }
        for (long x : stock) res.m[6] += x;
        return res;
    }
    static void sync(List<int[]> u, int[] drawn, int[] parts) { for (int[] t : u) { drawn[t[0]] += t[1]; parts[t[0]]++; } u.clear(); }
    static void schedule(List<List<int[]>> bucket, Res res, int i, int j, int d, int end) {
        while (d < end && !open(d)) d++;
        if (d >= end) res.m[18]++; else bucket.get(d).add(new int[]{i, j});
    }

    // ---- the independent ledger: own calendar, own hash, own state; checks every logged visit ----
    static long checks, fails;
    static void ok(boolean b) { checks++; if (!b) fails++; }
    static boolean shopDay(int d) { java.time.LocalDate t = java.time.LocalDate.of(2026, 1, 1).plusDays(d); return t.getDayOfWeek() != java.time.DayOfWeek.SUNDAY && !(t.getMonthValue() == 1 && (t.getDayOfMonth() == 15 || t.getDayOfMonth() == 26)) && !(t.getMonthValue() == 5 && t.getDayOfMonth() == 1); }
    static int roll(int d, int end) { while (d < end && !shopDay(d)) d++; return d; }
    static int h(long seed, int j, int f) { long z = seed + 0x9E3779B97F4A7C15L * (8L * j + f + 1); z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; z ^= z >>> 31; return (int) Long.remainderUnsigned(z, 1000); }
    static void ledger(World w, int pol, Res r) {
        Map<Integer, Want> byId = new HashMap<>(); for (List<Want> l : w.wants) for (Want x : l) byId.put(x.id(), x);
        long[] stock = new long[w.S], soldPrev = null, demPrev = null, my = new long[19]; long quota = 0; long[] base = new long[w.S];
        for (int c = 0; c < w.N; c++) base[w.home[c]] += 5000L * w.mem[c];
        for (int s = 0; s < w.S; s++) { base[s] = Math.ceilDiv(base[s], BAG) * BAG; quota += base[s]; }
        int vi = 0;
        for (int m = 0; m < w.months; m++) {
            long[] want = base.clone();
            if (STOCK_RULE[pol] > 0 && m > 0) { long t = 0; long[] b = STOCK_RULE[pol] == 1 ? soldPrev : demPrev; for (int s = 0; s < w.S; s++) { want[s] = Math.ceilDiv(Math.ceilDiv(b[s] * 105, 100), BAG) * BAG; t += want[s]; }
                if (t > quota) for (int s = 0; s < w.S; s++) want[s] = want[s] * quota / t - (want[s] * quota / t) % BAG; }
            for (int s = 0; s < w.S; s++) { long dl = Math.max(0, want[s] - stock[s]); ok(r.deliv[m][s] == dl); stock[s] += r.deliv[m][s]; my[5] += r.deliv[m][s]; }
            Map<Integer, Integer> server = new HashMap<>(), sparts = new HashMap<>(), total = new HashMap<>();
            Map<Integer, List<int[]>> pending = new HashMap<>(); Map<Integer, Map<Integer, Integer>> view = new HashMap<>(), vparts = new HashMap<>();
            Map<Integer, int[]> last = new HashMap<>(); Map<Long, Integer> offCount = new HashMap<>(); long[] sold = new long[w.S], dem = new long[w.S]; Map<Integer, Set<Integer>> who = new HashMap<>(); int lastDay = MS[m] - 1, lastMin = -1;
            while (vi < r.visits.size() && byId.get(r.visits.get(vi)[0]).month() == m) {
                int[] v = r.visits.get(vi++); Want x = byId.get(v[0]); int c = x.card(), s = v[2], d = v[3], e = 5000 * w.mem[c], out = v[5], g = v[6];
                ok(s == x.shop() && d >= MS[m] && d < MS[m + 1] && shopDay(d) && d >= lastDay && v[4] == 480 + h(x.seed(), v[1], 5) % 600 && v[7] == (w.off[s][d] ? 0 : 1));
                for (int day = lastDay + 1; day <= d; day++) for (int sh = 0; sh < w.S; sh++) {          // shops coming back online upload first
                    if (!w.off[sh][day] && view.containsKey(sh)) { for (int[] t : pending.getOrDefault(sh, List.of())) { server.merge(t[0], t[1], Integer::sum); sparts.merge(t[0], 1, Integer::sum); } pending.remove(sh); view.remove(sh); vparts.remove(sh); }
                    if (w.off[sh][day] && !view.containsKey(sh)) { view.put(sh, new HashMap<>(server)); vparts.put(sh, new HashMap<>(sparts)); }
                }
                ok(d > lastDay || v[4] >= lastMin); lastMin = v[4]; lastDay = d;
                if (who.computeIfAbsent(s, k -> new HashSet<>()).add(c)) dem[s] += e;
                int[] prev = last.get(x.id()); int expDay;                                               // the visit chain of this want
                if (prev == null) { ok(v[1] == 0); expDay = roll(x.first(), MS[m + 1]); }
                else { ok(v[1] == prev[0] + 1 && prev[0] + 1 < VISITS); expDay = roll(prev[1], MS[m + 1]); }
                ok(d == expDay);
                boolean off = v[7] == 0; int have, np;
                if (!off) { have = server.getOrDefault(c, 0); np = sparts.getOrDefault(c, 0); }
                else { have = view.get(s).getOrDefault(c, 0); np = vparts.get(s).getOrDefault(c, 0); }
                int thr = w.worn[c] ? 600 : 950; boolean pass = h(x.seed(), v[1], 0) < thr || h(x.seed(), v[1], 1) < thr || w.linked[c] && h(x.seed(), v[1], 2) < 970;
                int expect; int expG = 0; boolean half = false;
                if (!off && !pass) expect = AUTH;
                else if (off && OFF_RULE[pol] == 0) expect = OFFLINE;
                else if (off && OFF_RULE[pol] == 1 && s != w.home[c]) expect = OFFLINE;
                else if (off && OFF_RULE[pol] == 1 && offCount.getOrDefault((long) s * 1000 + d, 0) >= CAP) expect = CAPPED;
                else if (have >= e || np >= 2) expect = BLOCKED;
                else { int need = e - have, ask = need; if (x.half() && np == 0 && e / 2 < need) { ask = e / 2; half = true; }
                    expG = (int) Math.min(ask, stock[s]); expect = expG == 0 ? STOCK : expG < ask ? SHORT : SERVED; }
                ok(out == expect && g == expG); ok(!(off && (out == AUTH)));
                if (g > 0) {
                    stock[s] -= g; ok(stock[s] >= 0); sold[s] += g; total.merge(c, g, Integer::sum); my[1]++; my[4] += g; if (s != w.home[c]) my[2]++;
                    if (!off) { server.merge(c, g, Integer::sum); sparts.merge(c, 1, Integer::sum); ok(server.get(c) <= e && sparts.get(c) <= 2); }
                    else { view.get(s).merge(c, g, Integer::sum); vparts.get(s).merge(c, 1, Integer::sum); pending.computeIfAbsent(s, k -> new ArrayList<>()).add(new int[]{c, g});
                        int n = offCount.merge((long) s * 1000 + d, 1, Integer::sum); ok(OFF_RULE[pol] == 2 || n <= CAP); my[3]++; }
                }
                ok(OFF_RULE[pol] != 0 || !off || out == OFFLINE); ok(OFF_RULE[pol] != 2 || out != OFFLINE && out != CAPPED);
                my[0]++; if (out >= AUTH && out <= STOCK) my[9 + out]++; if (out == SHORT) my[15]++; if (out == BLOCKED) my[16]++;
                int gap = out == SERVED ? (half ? 2 + h(x.seed(), v[1], 4) % 10 : -1) : out == BLOCKED ? -1 : 1 + h(x.seed(), v[1], 3) % 3;
                last.put(x.id(), new int[]{v[1], gap < 0 ? Integer.MAX_VALUE / 2 : d + gap});
            }
            for (Want x : w.wants.get(m)) {                                                              // every want ended by a rule
                int[] p = last.get(x.id()); int f = roll(x.first(), MS[m + 1]);
                if (p == null) { ok(f >= MS[m + 1]); my[18]++; continue; }
                if (p[1] >= Integer.MAX_VALUE / 2) continue;
                if (p[0] + 1 >= VISITS) my[17]++; else { ok(roll(p[1], MS[m + 1]) >= MS[m + 1]); my[18]++; }
            }
            for (List<int[]> l : pending.values()) for (int[] t : l) server.merge(t[0], t[1], Integer::sum);
            Set<Integer> cards = new TreeSet<>(); for (Want x : w.wants.get(m)) cards.add(x.card());
            for (int c : cards) { int e = 5000 * w.mem[c], t = total.getOrDefault(c, 0); ok(t == server.getOrDefault(c, 0)); my[7]++; if (t >= e) my[8]++; my[9] += Math.max(0, e - t); my[10] += Math.max(0, t - e); }
            soldPrev = sold; demPrev = dem;
        }
        ok(vi == r.visits.size()); for (long x : stock) my[6] += x;
        for (int k = 0; k < 19; k++) ok(my[k] == r.m[k]);
    }

    static World year() {
        Random rnd = new Random(13200); World w = new World(); w.S = 40; w.N = 24_000; w.months = 6; int N = w.N;
        w.home = new int[N]; w.mem = new int[N]; w.work = new int[N]; w.worn = new boolean[N]; w.linked = new boolean[N]; w.fraud = new boolean[N];
        for (int c = 0; c < N; c++) {
            w.home[c] = rnd.nextInt(40); w.mem[c] = 1 + rnd.nextInt(6) + (rnd.nextInt(10) == 0 ? 2 : 0); w.worn[c] = rnd.nextInt(100) < 15;
            w.linked[c] = rnd.nextInt(100) < 85; w.work[c] = w.home[c] >= 5 && rnd.nextInt(100) < 9 ? rnd.nextInt(5) : -1; w.fraud[c] = rnd.nextInt(1000) < 5;
        }
        int id = 0;
        for (int m = 0; m < 6; m++) {
            List<Want> l = new ArrayList<>();
            for (int c = 0; c < N; c++) {
                if (rnd.nextInt(100) < 93 || w.fraud[c]) {
                    int off = rnd.nextInt(100) < 60 ? rnd.nextInt(10) : rnd.nextInt(28);
                    l.add(new Want(id++, c, m, w.work[c] >= 0 ? w.work[c] : w.home[c], MS[m] + off, rnd.nextInt(100) < 35, rnd.nextLong()));
                }
                if (w.fraud[c]) l.add(new Want(id++, c, m, (w.home[c] + 1 + rnd.nextInt(39)) % 40, MS[m] + rnd.nextInt(28), false, rnd.nextLong()));
            }
            w.wants.add(l);
        }
        w.off = new boolean[40][181];
        for (int s = 0; s < 40; s++) for (int d = 0; d < 181; d++) if (rnd.nextInt(100) < (s % 8 == 0 ? 8 : 2)) { int len = 1 + rnd.nextInt(3); for (int k = d; k < Math.min(181, d + len); k++) w.off[s][k] = true; }
        return w;
    }
    static World tiny() {   // two shops (0 = a city shop, 1 = a village shop), six cards, January only
        World w = new World(); w.S = 2; w.N = 6; w.months = 1;
        w.home = new int[]{1, 0, 0, 0, 1, 1}; w.mem = new int[]{4, 2, 3, 8, 1, 5}; w.work = new int[]{0, -1, -1, -1, -1, 0};
        w.worn = new boolean[]{false, true, false, false, false, false}; w.linked = new boolean[]{true, false, true, true, true, true}; w.fraud = new boolean[]{false, false, true, false, false, false};
        w.wants.add(List.of(new Want(0, 0, 0, 0, 1, false, 11), new Want(1, 1, 0, 0, 1, true, TINY_SEED_1), new Want(2, 2, 0, 0, 5, false, 33), new Want(3, 2, 0, 1, 6, false, 34),
            new Want(4, 3, 0, 0, 2, false, 44), new Want(5, 4, 0, 1, 3, false, 55), new Want(6, 5, 0, 0, 7, false, 66)));
        w.off = new boolean[2][181]; w.off[0][5] = w.off[0][6] = true;     // the city shop's link is down on Tue 6 and Wed 7 Jan
        return w;
    }
    static long TINY_SEED_1 = 23;
    static String day(int d) { java.time.LocalDate t = java.time.LocalDate.of(2026, 1, 1).plusDays(d); return DOW[t.getDayOfWeek().ordinal()] + " " + String.format("%02d", t.getDayOfMonth()) + " " + MON[t.getMonthValue() - 1]; }
    static String kg(long g) { return String.format("%,d.%d", g / 1000, g % 1000 / 100); }

    public static void main(String[] a) throws IOException {
        if (a.length > 1 && a[0].equals("dump")) { dump(a[1]); return; }
        World t = tiny(); List<String> first = null;
        System.out.println("== The tiny world: shop 0 (city) and shop 1 (village), 6 cards, January; shop 0 offline on Tue 6 and Wed 7 Jan ==");
        for (int p = 0; p < 4; p++) {
            Res r = run(t, p); checks = fails = 0; ledger(t, p, r);
            System.out.printf("-- %s (delivered: shop 0 %s kg, shop 1 %s kg)%s --%n", POL[p], kg(r.deliv[0][0]), kg(r.deliv[0][1]), p > 0 ? ": only the visits that differ from BY_CARDS" : "");
            List<String> lines = new ArrayList<>();
            for (int[] v : r.visits) { Want x = t.wants.get(0).get(v[0]);
                lines.add(String.format("  %s %02d:%02d card %d (%d kg due) at shop %d%s %s: %s%s", day(v[3]), v[4] / 60, v[4] % 60, x.card(), 5 * t.mem[x.card()], v[2],
                    v[2] != t.home[x.card()] ? " (portability)" : "", v[7] == 1 ? "online" : "OFFLINE", OUT[v[5]], v[6] > 0 ? " " + kg(v[6]) + " kg" : "")); }
            if (p == 0) first = lines; for (String l : lines) if (p == 0 || !first.contains(l)) System.out.println(l);
            System.out.printf("  not drawn %s kg, drawn above entitlement %s kg, ledger: %d checks, %d failed%n", kg(r.m[9]), kg(r.m[10]), checks, fails);
        }
        World w = year(); long all = 0, allFail = 0; Res[] rs = new Res[4];
        for (int p = 0; p < 4; p++) { rs[p] = run(w, p); checks = fails = 0; ledger(w, p, rs[p]); all += checks; allFail += fails; }
        int city = 0, mig = 0, fr = 0; for (int c = 0; c < w.N; c++) { if (w.home[c] < 5) city++; if (w.work[c] >= 0) mig++; if (w.fraud[c]) fr++; }
        int offDays = 0; for (boolean[] o : w.off) for (int d = 0; d < 181; d++) if (o[d] && open(d)) offDays++;
        System.out.printf("%n== Half a year: 40 shops (0-4 in the city), %,d cards (%,d at city shops), %,d migrants drawing at a city shop, %d double-draw tries, %d offline shop-days ==%n", w.N, city, mig, fr, offDays);
        System.out.printf("%-34s %12s %12s %12s %12s%n", "", POL[0], POL[1], POL[2], POL[3]);
        for (int k = 0; k < 19; k++) { final int kk = k; System.out.printf("%-34s", MET[k]);
            for (Res r : rs) System.out.printf(" %12s", kk == 4 || kk == 5 || kk == 6 || kk == 9 || kk == 10 ? kg(r.m[kk]) : String.format("%,d", r.m[kk])); System.out.println(); }
        for (int p = 0; p < 4; p++) {   // where the stock was short and where it piled up
            long cityOut = 0, villOut = 0, cityLeft = 0, villLeft = 0, juneCity = 0, juneVill = 0;
            for (int[] v : rs[p].visits) if (v[5] == STOCK || v[5] == SHORT) { if (v[2] < 5) cityOut++; else villOut++; }
            for (int s = 0; s < 40; s++) { if (s < 5) juneCity += rs[p].deliv[5][s]; else juneVill += rs[p].deliv[5][s]; }
            System.out.printf("%s: no-stock/short visits city %,d village %,d; June delivery city %s kg village %s kg%n", POL[p], cityOut, villOut, kg(juneCity), kg(juneVill));
        }
        System.out.printf("ledger: %,d checks over the 4 rules and the tiny world, %d failed%n", all, allFail);
        String[] bugs = {"OPEN_ON_SUNDAY", "AUTH_ONE_TRY", "OTP_WITHOUT_LINK", "THIRD_PART", "NO_CAP", "PORT_OFFLINE", "SHORT_GIVES_FULL", "IGNORE_CLOSING", "DYNAMIC_HOME_ONLY", "NO_MONTH_END_SYNC"};
        System.out.println("\n== Ten planted bugs (each run under all 4 rules; failed ledger checks) ==");
        int caught = 0;
        for (String b : bugs) { BUG = Set.of(b); long f = 0; StringBuilder sb = new StringBuilder();
            for (int p = 0; p < 4; p++) { Res r = run(w, p); checks = fails = 0; ledger(w, p, r); f += fails; sb.append(String.format(" %s %,d", POL[p], fails)); }
            BUG = Set.of(); if (f > 0) caught++; System.out.printf("%-18s%s -> %s%n", b, sb, f > 0 ? "caught" : "MISSED"); }
        System.out.println("caught " + caught + " of " + bugs.length);
    }
    static void dump(String path) throws IOException {
        World w = year();
        try (PrintWriter o = new PrintWriter(new BufferedWriter(new FileWriter(path)))) {
            o.println("W " + w.S + " " + w.N + " " + w.months);
            for (int c = 0; c < w.N; c++) o.println("C " + c + " " + w.home[c] + " " + w.mem[c] + " " + w.work[c] + " " + (w.worn[c] ? 1 : 0) + " " + (w.linked[c] ? 1 : 0) + " " + (w.fraud[c] ? 1 : 0));
            for (List<Want> l : w.wants) for (Want x : l) o.println("X " + x.id() + " " + x.card() + " " + x.month() + " " + x.shop() + " " + x.first() + " " + (x.half() ? 1 : 0) + " " + x.seed());
            for (int s = 0; s < w.S; s++) for (int d = 0; d < 181; d++) if (w.off[s][d]) o.println("O " + s + " " + d);
            for (int p = 0; p < 4; p++) { Res r = run(w, p); o.println("P " + POL[p]);
                for (int[] v : r.visits) o.println("V " + v[0] + " " + v[1] + " " + v[2] + " " + v[3] + " " + v[4] + " " + OUT[v[5]] + " " + v[6] + " " + v[7]);
                for (int m = 0; m < w.months; m++) { StringBuilder sb = new StringBuilder("D " + m); for (long x : r.deliv[m]) sb.append(' ').append(x); o.println(sb); }
                StringBuilder sb = new StringBuilder("M"); for (long x : r.m) sb.append(' ').append(x); o.println(sb); }
        }
    }
}
```

Real output (JDK 21):

```text
== The tiny world: shop 0 (city) and shop 1 (village), 6 cards, January; shop 0 offline on Tue 6 and Wed 7 Jan ==
-- BY_CARDS (delivered: shop 0 100.0 kg, shop 1 50.0 kg) --
  Fri 02 Jan 14:22 card 0 (20 kg due) at shop 0 (portability) online: SERVED 20.0 kg
  Fri 02 Jan 16:54 card 1 (10 kg due) at shop 0 online: AUTH
  Sat 03 Jan 14:23 card 3 (40 kg due) at shop 0 online: SERVED 40.0 kg
  Mon 05 Jan 08:14 card 4 (5 kg due) at shop 1 online: SERVED 5.0 kg
  Mon 05 Jan 12:33 card 1 (10 kg due) at shop 0 online: SERVED 5.0 kg
  Tue 06 Jan 11:28 card 2 (15 kg due) at shop 0 OFFLINE: OFFLINE
  Wed 07 Jan 11:01 card 2 (15 kg due) at shop 1 (portability) online: SERVED 15.0 kg
  Thu 08 Jan 10:23 card 2 (15 kg due) at shop 0 online: BLOCKED
  Thu 08 Jan 13:28 card 5 (25 kg due) at shop 0 (portability) online: SERVED 25.0 kg
  Fri 09 Jan 08:29 card 1 (10 kg due) at shop 0 online: SERVED 5.0 kg
  not drawn 0.0 kg, drawn above entitlement 0.0 kg, ledger: 122 checks, 0 failed
-- BY_SALES (delivered: shop 0 100.0 kg, shop 1 50.0 kg): only the visits that differ from BY_CARDS --
  Tue 06 Jan 11:28 card 2 (15 kg due) at shop 0 OFFLINE: SERVED 15.0 kg
  Thu 08 Jan 13:28 card 5 (25 kg due) at shop 0 (portability) online: SHORT 20.0 kg
  Fri 09 Jan 08:29 card 1 (10 kg due) at shop 0 online: STOCK
  Sat 10 Jan 11:47 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Mon 12 Jan 09:15 card 1 (10 kg due) at shop 0 online: STOCK
  Mon 12 Jan 16:56 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Wed 14 Jan 09:26 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Fri 16 Jan 12:06 card 1 (10 kg due) at shop 0 online: STOCK
  Fri 16 Jan 12:45 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  not drawn 10.0 kg, drawn above entitlement 15.0 kg, ledger: 162 checks, 0 failed
-- BY_DEMAND (delivered: shop 0 100.0 kg, shop 1 50.0 kg): only the visits that differ from BY_CARDS --
  Tue 06 Jan 11:28 card 2 (15 kg due) at shop 0 OFFLINE: SERVED 15.0 kg
  Thu 08 Jan 13:28 card 5 (25 kg due) at shop 0 (portability) online: SHORT 20.0 kg
  Fri 09 Jan 08:29 card 1 (10 kg due) at shop 0 online: STOCK
  Sat 10 Jan 11:47 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Mon 12 Jan 09:15 card 1 (10 kg due) at shop 0 online: STOCK
  Mon 12 Jan 16:56 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Wed 14 Jan 09:26 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Fri 16 Jan 12:06 card 1 (10 kg due) at shop 0 online: STOCK
  Fri 16 Jan 12:45 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  not drawn 10.0 kg, drawn above entitlement 15.0 kg, ledger: 162 checks, 0 failed
-- LOOSE (delivered: shop 0 100.0 kg, shop 1 50.0 kg): only the visits that differ from BY_CARDS --
  Tue 06 Jan 11:28 card 2 (15 kg due) at shop 0 OFFLINE: SERVED 15.0 kg
  Thu 08 Jan 13:28 card 5 (25 kg due) at shop 0 (portability) online: SHORT 20.0 kg
  Fri 09 Jan 08:29 card 1 (10 kg due) at shop 0 online: STOCK
  Sat 10 Jan 11:47 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Mon 12 Jan 09:15 card 1 (10 kg due) at shop 0 online: STOCK
  Mon 12 Jan 16:56 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Wed 14 Jan 09:26 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  Fri 16 Jan 12:06 card 1 (10 kg due) at shop 0 online: STOCK
  Fri 16 Jan 12:45 card 5 (25 kg due) at shop 0 (portability) online: STOCK
  not drawn 10.0 kg, drawn above entitlement 15.0 kg, ledger: 162 checks, 0 failed

== Half a year: 40 shops (0-4 in the city), 24,000 cards (2,982 at city shops), 1,829 migrants drawing at a city shop, 124 double-draw tries, 335 offline shop-days ==
                                       BY_CARDS     BY_SALES    BY_DEMAND        LOOSE
visits                                  225,169      206,775      191,431      184,745
sales                                   164,650      168,777      175,388      175,432
portability sales                         8,953       10,401       12,871       12,900
offline sales                                 0        6,272        6,411       11,273
rice sold (kg)                      2,298,687.5  2,347,492.5  2,433,585.0  2,434,200.0
rice delivered (kg)                 2,362,637.5  2,365,080.0  2,463,620.0  2,464,010.0
stock left on 30 Jun (kg)              63,950.0     17,587.5     30,035.0     29,810.0
card-months wanting rice                133,895      133,895      133,895      133,895
card-months fully served                120,177      123,706      128,968      129,004
entitlement not drawn (kg)            190,587.5    141,832.5     55,740.0     55,270.0
drawn above entitlement (kg)                0.0         50.0         50.0        195.0
turned away: fingerprint/OTP              1,013          957          875          852
turned away: shop offline                16,362        1,488        1,295            0
turned away: offline cap                      0        5,606        5,606            0
turned away: no stock                    42,418       29,202        7,534        7,732
short sales (shop ran out)                   26           24            5            4
blocked (nothing left to draw)              726          745          733          729
gave up after 5 visits                    8,473        4,999        1,484        1,465
lapsed at month end                       5,263        5,187        3,452        3,432
BY_CARDS: no-stock/short visits city 42,444 village 0; June delivery city 55,250.0 kg village 327,900.0 kg
BY_SALES: no-stock/short visits city 29,226 village 0; June delivery city 71,200.0 kg village 328,337.5 kg
BY_DEMAND: no-stock/short visits city 7,539 village 0; June delivery city 83,467.5 kg village 327,907.5 kg
LOOSE: no-stock/short visits city 7,736 village 0; June delivery city 83,462.5 kg village 328,005.0 kg
ledger: 8,387,408 checks over the 4 rules and the tiny world, 0 failed

== Ten planted bugs (each run under all 4 rules; failed ledger checks) ==
OPEN_ON_SUNDAY     BY_CARDS 71,416 BY_SALES 65,884 BY_DEMAND 61,436 LOOSE 60,106 -> caught
AUTH_ONE_TRY       BY_CARDS 3,217 BY_SALES 3,002 BY_DEMAND 2,819 LOOSE 2,736 -> caught
OTP_WITHOUT_LINK   BY_CARDS 907 BY_SALES 850 BY_DEMAND 781 LOOSE 766 -> caught
THIRD_PART         BY_CARDS 23 BY_SALES 42 BY_DEMAND 6 LOOSE 6 -> caught
NO_CAP             BY_CARDS 0 BY_SALES 9,628 BY_DEMAND 9,628 LOOSE 0 -> caught
PORT_OFFLINE       BY_CARDS 0 BY_SALES 1,473 BY_DEMAND 1,273 LOOSE 0 -> caught
SHORT_GIVES_FULL   BY_CARDS 25,344 BY_SALES 4,366 BY_DEMAND 4,366 LOOSE 4,364 -> caught
IGNORE_CLOSING     BY_CARDS 175 BY_SALES 175 BY_DEMAND 195 LOOSE 195 -> caught
DYNAMIC_HOME_ONLY  BY_CARDS 0 BY_SALES 108 BY_DEMAND 0 LOOSE 0 -> caught
NO_MONTH_END_SYNC  BY_CARDS 0 BY_SALES 660 BY_DEMAND 729 LOOSE 773 -> caught
caught 10 of 10
```

**What the run shows:**
- **The tiny world:** card 1 (worn fingerprints, no mobile linked) failed both tries on Friday and came back on Monday; card 0, a migrant, drew all 20 kg at the city shop. Card 2 tried its home shop on Tuesday 6 Jan while it was offline: `BY_CARDS` refused it, so it drew at the village shop the next day, online, and its later visit home was `BLOCKED`. Under the other three rules the offline shop sold it 15 kg from its copy; the village shop's server check couldn't see that sale yet and sold another 15 kg: a **15 kg double draw**. That rice came out of the city shop's stock: card 5 got only 20 kg of 25, and card 1's second 5 kg found an empty shop three times. The double draw didn't create rice; it took it from someone else.
- **Stock by cards starves the city:** 42,418 visits found no stock under `BY_CARDS`, all at the 5 city shops (their cards' entitlement doesn't include the 1,829 migrants), and 8,473 wants gave up after 5 visits. Meanwhile 63,950 kg sat at the end in shops whose migrants had left. In June the city shops got 55,250 kg under `BY_CARDS` against 83,467.5 kg under `BY_DEMAND`.
- **Stock by sales is better but blind:** `BY_SALES` raised the city's stock only by its own sales × 1.05 a month, and a shop that ran out sold nothing more, so its sales understated demand (censored demand): still 29,202 no-stock visits.
- **Stock by demand fixes most of it:** counting everyone who came (even if refused) cut no-stock visits to 7,534 and the undrawn rice from 1,90,587.5 kg to 55,740 kg; all 7,539 remaining no-stock or short visits were in January, when every rule still starts from `BY_CARDS` (counted from the dump); February to June had none.
- **The offline rule is a small trade:** refusing everyone offline turned people away 16,362 times; the capped home-only rule cut that to 1,295 + 5,606 cap refusals (they came back later) at a cost of 50 kg of double draws; `LOOSE` saved only 470 kg more of undrawn entitlement compared with `BY_DEMAND` but allowed 195 kg of double draws, almost 4 times as much.
- **The numbers that don't depend on stock:** fingerprint/OTP refusals (852–1,013) come mostly from worn fingerprints with no linked mobile (both tries fail 16% of the time, with no fallback). The 124 cards that tried to draw twice were stopped whenever both sales were online; every double draw (50–195 kg) involved an offline sale, because the ledger checks that no online sale ever takes a card over its entitlement.

**The independent check** (`java RationSim dump /tmp/year.txt && python3 xcheck.py /tmp/year.txt`):
```python
# independent check of RationSim: read the dumped half-year (cards, wants, offline days), re-run all 4 rules in plain Python
# (datetime calendar, a heap of visits, dicts for the server and the offline copies), compare every visit, delivery and metrics row
import sys, heapq, datetime
M64 = (1 << 64) - 1
def mix(z):
    z = ((z ^ (z >> 30)) * 0xBF58476D1CE4E5B9) & M64; z = ((z ^ (z >> 27)) * 0x94D049BB133111EB) & M64; return z ^ (z >> 31)
def r(seed, j, f): return mix((seed + 0x9E3779B97F4A7C15 * (j * 8 + f + 1)) & M64) % 1000
D0 = datetime.date(2026, 1, 1)
CLOSED = {datetime.date(2026, 1, 15), datetime.date(2026, 1, 26), datetime.date(2026, 5, 1)}
def is_open(d): t = D0 + datetime.timedelta(days=d); return t.weekday() != 6 and t not in CLOSED
MONTH = [(datetime.date(2026, k, 1) - D0).days for k in range(1, 8)]
STOCK_RULE = {'BY_CARDS': 'cards', 'BY_SALES': 'sales', 'BY_DEMAND': 'demand', 'LOOSE': 'demand'}
OFF_RULE = {'BY_CARDS': 'refuse', 'BY_SALES': 'home', 'BY_DEMAND': 'home', 'LOOSE': 'free'}
BAG, CAP = 50000, 25
def up(g): return -(-g // BAG) * BAG

cards, wants, off, java = {}, [], set(), {}
cur = None
for line in open(sys.argv[1]):
    t = line.split()
    if t[0] == 'C': cards[int(t[1])] = dict(home=int(t[2]), ent=5000 * int(t[3]), worn=t[5] == '1', linked=t[6] == '1')
    elif t[0] == 'X': wants.append(dict(id=int(t[1]), card=int(t[2]), month=int(t[3]), shop=int(t[4]), first=int(t[5]), half=t[6] == '1', seed=int(t[7]) & M64))
    elif t[0] == 'O': off.add((int(t[1]), int(t[2])))
    elif t[0] == 'P': cur = t[1]; java[cur] = {'V': [], 'D': [], 'M': None}
    elif t[0] == 'V': java[cur]['V'].append(' '.join(t[1:]))
    elif t[0] == 'D': java[cur]['D'].append([int(x) for x in t[2:]])
    elif t[0] == 'M': java[cur]['M'] = [int(x) for x in t[1:]]
S = 1 + max(c['home'] for c in cards.values())

def replay(pol):
    met = dict.fromkeys(['visits', 'sales', 'port', 'offsales', 'sold', 'deliv', 'left', 'want', 'full', 'unmet', 'over', 'AUTH', 'OFFLINE', 'CAP', 'STOCK', 'SHORT', 'BLOCKED', 'gaveup', 'lapsed'], 0)
    base = [0] * S
    for c in cards.values(): base[c['home']] += c['ent']
    base = [up(x) for x in base]; quota = sum(base); stock = [0] * S; prev = None; logs, dels = [], []
    for m in range(6):
        lo, hi = MONTH[m], MONTH[m + 1]
        if STOCK_RULE[pol] == 'cards' or m == 0: target = base[:]
        else:
            target = [up(-(-x * 105 // 100)) for x in prev]
            if sum(target) > quota: tot = sum(target); target = [(x * quota // tot) // BAG * BAG for x in target]
        dl = [max(0, target[s] - stock[s]) for s in range(S)]; dels.append(dl); stock = [stock[s] + dl[s] for s in range(S)]; met['deliv'] += sum(dl)
        server, copies, pending = {}, {}, {}          # card -> [grams, parts]; shop -> its offline copy; shop -> offline sales not uploaded
        sold, dem, seen, heap = [0] * S, [0] * S, set(), []
        def push(w, j, d):
            while d < hi and not is_open(d): d += 1
            if d >= hi: met['lapsed'] += 1
            else: heapq.heappush(heap, (d, 480 + r(w['seed'], j, 5) % 600, w['card'], w['id'], j))
        mw = {w['id']: w for w in wants if w['month'] == m}
        for w in mw.values(): push(w, 0, w['first'])
        day = lo - 1; offsales = {}
        while heap:
            d, minute, c, wid, j = heapq.heappop(heap); w = mw[wid]; s = w['shop']; card = cards[c]; e = card['ent']
            while day < d:
                day += 1
                for sh in range(S):
                    down = (sh, day) in off
                    if not down and sh in copies:
                        for cc, g in pending.pop(sh, []): v = server.setdefault(cc, [0, 0]); v[0] += g; v[1] += 1
                        del copies[sh]
                    if down and sh not in copies: copies[sh] = {k: v[:] for k, v in server.items()}
            if (s, c) not in seen: seen.add((s, c)); dem[s] += e
            down = (s, d) in off
            have, parts = (server if not down else copies[s]).get(c, [0, 0])
            thr = 600 if card['worn'] else 950
            g, half = 0, False
            if not down and not (r(w['seed'], j, 0) < thr or r(w['seed'], j, 1) < thr or (card['linked'] and r(w['seed'], j, 2) < 970)): out = 'AUTH'
            elif down and OFF_RULE[pol] == 'refuse': out = 'OFFLINE'
            elif down and OFF_RULE[pol] == 'home' and s != card['home']: out = 'OFFLINE'
            elif down and OFF_RULE[pol] == 'home' and offsales.get((s, d), 0) >= CAP: out = 'CAP'
            elif have >= e or parts >= 2: out = 'BLOCKED'
            else:
                need = e - have; ask = need
                if w['half'] and parts == 0 and e // 2 < need: ask, half = e // 2, True
                g = min(ask, stock[s]); out = 'STOCK' if g == 0 else 'SHORT' if g < ask else 'SERVED'
            if g:
                stock[s] -= g; sold[s] += g; met['sales'] += 1; met['sold'] += g; met['port'] += s != card['home']
                if not down: v = server.setdefault(c, [0, 0]); v[0] += g; v[1] += 1
                else:
                    v = copies[s].setdefault(c, [0, 0]); v[0] += g; v[1] += 1; pending.setdefault(s, []).append((c, g))
                    offsales[(s, d)] = offsales.get((s, d), 0) + 1; met['offsales'] += 1
            logs.append(f'{wid} {j} {s} {d} {minute} {out} {g} {0 if down else 1}'); met['visits'] += 1
            if out in met: met[out] += 1
            gap = None if out == 'BLOCKED' or (out == 'SERVED' and not half) else 2 + r(w['seed'], j, 4) % 10 if out == 'SERVED' else 1 + r(w['seed'], j, 3) % 3
            if gap is not None:
                if j + 1 < 5: push(w, j + 1, d + gap)
                else: met['gaveup'] += 1
        for sh, l in pending.items():
            for cc, g in l: v = server.setdefault(cc, [0, 0]); v[0] += g; v[1] += 1
        for c in sorted({w['card'] for w in mw.values()}):
            e, t = cards[c]['ent'], server.get(c, [0, 0])[0]; met['want'] += 1; met['full'] += t >= e; met['unmet'] += max(0, e - t); met['over'] += max(0, t - e)
        prev = sold if STOCK_RULE[pol] == 'sales' else dem
    met['left'] = sum(stock)
    return logs, dels, list(met.values())

tot_v = tot_bad = rows_bad = 0
for pol in ['BY_CARDS', 'BY_SALES', 'BY_DEMAND', 'LOOSE']:
    logs, dels, met = replay(pol); jv = java[pol]['V']
    bad = sum(a != b for a, b in zip(logs, jv)) + abs(len(logs) - len(jv)); tot_v += len(jv); tot_bad += bad
    rb = (dels != java[pol]['D']) + (met != java[pol]['M']); rows_bad += rb
    print(f'{pol:9}: {len(jv):,} visits, {bad} differ; deliveries and metrics rows differ: {rb}')
print(f'total: {tot_bad} of {tot_v:,} visits differ, {rows_bad} of 8 rows differ')
```

Real output:

```text
$ python3 xcheck.py /tmp/year.txt
BY_CARDS : 225,169 visits, 0 differ; deliveries and metrics rows differ: 0
BY_SALES : 206,775 visits, 0 differ; deliveries and metrics rows differ: 0
BY_DEMAND: 191,431 visits, 0 differ; deliveries and metrics rows differ: 0
LOOSE    : 184,745 visits, 0 differ; deliveries and metrics rows differ: 0
total: 0 of 808,120 visits differ, 0 of 8 rows differ

$ python3 testtest.py /tmp/year.txt /tmp/year-changed.txt   # test of the test
total: 100 of 808,120 visits differ, 0 of 8 rows differ
```

## 10. Deep dive: one counter, many shops
- **The counter lives on the server, per card per month.** Every online sale is one conditional update on that row (Section 7): check and add in one statement, so two shops can't both sell the last 10 kg.
- **Idempotent sales:** the ePoS makes `saleId` before sending; a retry after a timeout sends the same id, and `sale(sale_id UNIQUE)` makes the second insert a no-op. Without it, a weak network double-counts (and the family is refused rice it never got).
- **Authentication and sale are two steps:** the token from `/auth` is bound to the card and the shop and lives a few minutes, so a token can't be reused at another shop.
- **Parts are part of the counter:** `parts < 2` is in the same `WHERE`. Planted bug `THIRD_PART` (a third part allowed) failed 6–42 checks, all after `SHORT` sales: a shop that runs out mid-sale uses up a family's part. The lab rule is harsh here; a real system might not count a short sale as a part.

## 11. Deep dive: offline shops
- **Three choices, measured:** refuse (safe, costs visits), serve own cards from a copy with a cap (the lab's middle), serve anyone (most service, most risk).
- **Why own cards only?** The copy is accurate for the shop's own cards except for what they drew elsewhere since the copy. A card from another shop is a stranger: its copy may be weeks old. Planted bug `PORT_OFFLINE` failed 1,273–1,473 checks.
- **Why a cap?** It bounds the damage if the copy is wrong or the dealer abuses offline mode (a sale without a fingerprint is easier to fake). Planted bug `NO_CAP` failed 9,628 checks.
- **Upload is not optional:** offline sales are real; they must reach the server as soon as the link is back and always before the month closes (planted bug `NO_MONTH_END_SYNC` broke the counters on 660–773 checks). An upload that finds an overdraw can't take the rice back; it flags the card and the shop.

## 12. Deep dive: allocation with portability
- **People move; the plan must move with them:** registered cards say where a family belongs, not where it eats.
- **Sales lie when shops run out:** a stock-out hides the people who came; allocating by sales repeats the shortage (lab: 29,202 no-stock visits under `BY_SALES`). Log **demand** (every visit, served or not) and allocate by it.
- **The quota is fixed:** the state has a fixed amount; scaling targets to fit means a city gain is a village cut, which is right only if the village demand really fell.
- **Closing balances count:** delivery = target − closing. Planted bug `IGNORE_CLOSING` (sending the full target every month) failed 175–195 checks; in real life it is lakhs of tonnes rotting in godowns.
- **Planted bug `DYNAMIC_HOME_ONLY`** (counting only home cards' sales) failed 108 checks under `BY_SALES`: it erases the migrants from the plan again.

## 13. Failures
1. **The identity service is slow or down:** fingerprints can't be checked; switch to OTP where linked, then to the offline rule; never let the ePoS hang for minutes.
2. **A shop's link is down for days:** the copy gets older; the cap bounds the risk; alert after N offline days and send someone.
3. **An upload arrives twice:** `saleId` is unique, so the second changes nothing.
4. **Two shops sell to one card at the same second:** the conditional update lets exactly one pass.
5. **A warehouse dispatch is short:** the shop's stock is less than planned; record the real received weight, not the plan.
6. **A migrant's home shop sells to a relative using his card:** two sales at two shops; the second is blocked online, and flagged when either is offline.

## 14. Java built-ins used today, explained
- **`Long.remainderUnsigned(x, 1000)`:** treats the 64-bit hash as unsigned (0 to 2⁶⁴ − 1) and takes the remainder, so a hash with the top bit set doesn't give a negative remainder like `%` would. Inside (OpenJDK jdk21u `Long.java`, read for this lesson): for a non-negative divisor, `q = (x >>> 1) / d << 1`, `r = x − q × d`, then subtract `d` once if `r ≥ d` (done without a branch). Simple equivalent: `new BigInteger(Long.toUnsignedString(x)).mod(BigInteger.valueOf(d)).longValue()`, much slower. O(1). The Python check computes it with plain `% 1000` on an unsigned integer and agreed on every visit's minute.
- **`Math.ceilDiv(a, b)`** (JDK 18+): division rounding up, used by the ledger for bags. Inside (jdk21u `Math.java`): `q = a / b; if ((a ^ b) >= 0 && q * b != a) q++`. Simple equivalent for positive numbers: `(a + b − 1) / b`, which is what the simulation itself uses (two ways, checked against each other). O(1).
- **`Comparator.comparingInt(...).thenComparingInt(...)`:** sorts a day's visits by minute, then card, then want id; each `thenComparingInt` only breaks ties. `List.sort` is a merge sort (TimSort), O(n log n), and stable.
- **`HashMap.merge(k, v, Integer::sum)`:** "add `v` to the value for `k`, or put `v` if there is none", one lookup. Simple equivalent: `m.put(k, m.getOrDefault(k, 0) + v)`. O(1) on average.
- **`computeIfAbsent(k, f)`:** get the list or set for a key, creating it the first time.
- **`int[].clone()`:** the offline copy: a new array with the same values, O(n). Changes to the server's array afterwards don't change the copy, which is exactly the point.
- **`LocalDate.of(2026, 1, 1).plusDays(d).getDayOfWeek()`:** the ledger's calendar, written differently from the simulation's `(d + 3) % 7` (1 Jan 2026 is a Thursday). Both agreed on every visit, and Python's `datetime` agreed too.
- **`Set.of(14, 25, 120)`:** a small unmodifiable set for the holidays; `contains` is O(1).

## 15. Common mistakes
1. **Keeping the counter at the shop:** each shop only sees its own sales; portability needs one counter per card on the server.
2. **Check, then add, in two steps:** two shops both pass the check; use one conditional update.
3. **No idempotency key on sales:** a retry on a weak network double-counts.
4. **Allocating by registered cards with portability:** city stock-outs and village leftovers (lab: 42,418 no-stock visits, 63,950 kg left over).
5. **Allocating by sales:** stock-outs hide demand (lab: still 29,202 no-stock visits).
6. **Letting an offline shop serve strangers from an old copy:** double draws (lab: 195 kg under `LOOSE` vs 50 kg capped).
7. **Forgetting offline sales at the month's end:** the counters and the reports are wrong.
8. **No fallback for worn fingerprints:** the poorest manual workers are turned away most.
9. **Counting a stock-out as a used part:** the family loses its second chance for the shop's mistake (a choice the lab made; decide it on purpose).

## 16. Every-corner checklist
- [ ] One counter per card per month on the server; one conditional update per sale.
- [ ] Entitlement and part limits in the same check; idempotent `saleId`.
- [ ] Fingerprint tries, OTP fallback, and what happens without a linked mobile.
- [ ] Offline: who may be served, from which copy, how many, and when it is uploaded.
- [ ] Month boundaries: reset, lapse, uploads before closing.
- [ ] Shop days: Sundays and holidays roll returns forward.
- [ ] Allocation: by demand, scaled to the quota, minus the closing balance, in whole bags.
- [ ] Reports: stock-outs, leftovers, overdraws, failed authentications, offline days.

## 17. Interview questions with answers
1. **How do you stop a card drawing twice at two shops?** One counter per card per month on the server, updated with a conditional write (`drawn + g <= entitlement AND parts < 2`); idempotent sale ids for retries.
2. **What does a shop do when the network is down?** Pick a rule: refuse, or serve its own cards from last night's copy with a daily cap, then upload. The lab: refusing cost 16,362 turn-aways; the capped rule cost 50 kg of double draws.
3. **Why not let offline shops serve anyone?** Their copy can't see what other cards drew elsewhere; the lab's `LOOSE` rule allowed 195 kg of double draws for 470 kg less undrawn rice.
4. **How do you allocate stock with portability?** By last month's demand at each shop (everyone who came, served or not), scaled to the quota, minus the closing balance.
5. **Why not by sales?** A stock-out hides demand; the shop that ran out keeps running out (censored demand).
6. **How do you handle fingerprint failures?** Several tries, then OTP to a linked mobile, then iris or a named nominee (from memory, varies by state); measure failures per shop and per member.
7. **What is the load?** About 1,500 sales a second at the national peak, a few visits an hour per shop; the hard part is correctness on weak networks.
8. **What is a double draw, and who loses?** A card drawing more than its entitlement; the rice comes out of the shop's stock, so a later family goes short.

## 18. Scenario-based questions
1. **"City shops run out every month by the 8th."** Check the allocation rule; with portability, allocate by demand (log refused visits) and measure no-stock visits per shop.
2. **"A village shop has 2 tonnes of rice from last year."** Its allocation ignores the closing balance, or its cards moved away; fix the rule and move the stock.
3. **"One shop is offline 15 days a month and sells only to its own cards at the cap."** The cap is working; the link isn't. Escalate the network, and check its uploads for overdraws.
4. **"A family says the shop refused them because they 'already took' this month."** Look up the card's sales: a second sale elsewhere (portability or misuse), or an offline sale uploaded twice (should be impossible with `saleId`).
5. **"Fingerprint failures are 30% at one shop."** A faulty reader, or many elderly or manual workers: replace the device, push OTP linking, and allow the fallback.

## 19. Practice tasks and quick revision
**Practice:** [12 problems](day-132-practice-problems.md): 3 estimates (the first-week rush, one shop's day, the trucks), 3 design questions (a household split, an iris scanner, a festival bonus), and 6 Java problems (one family's visit, a month's counter, the offline copy and upload, the next return day, a shop's stock rule, and finding double draws).

**Related days:** one counter checked by many sellers like [HLD Day 114](day-114-dark-store-stock-and-checkout-holds.md); a gate that works offline in [HLD Day 115](day-115-metro-smart-card-fares-with-offline-gates.md) and [HLD Day 122](day-122-fastag-toll-collection-with-offline-plazas.md); a monthly cycle of quotas and refills in [HLD Day 129](day-129-lpg-cylinder-booking-and-doorstep-delivery.md); OTPs in [HLD Day 93](day-93-phone-verification-and-otp-service.md).

**Quick revision:**
- One counter per card per month, on the server, one conditional update.
- Offline: own cards, last night's copy, a cap, upload before the month closes.
- Allocate by demand, not by cards or sales; subtract closing stock.
- Fingerprint, fingerprint, OTP; plan for worn fingers.
- A double draw takes rice from the next family.

**Revision plan:**
1. Today: replay the tiny world by hand from the rules in Section 8 and check every visit under `BY_CARDS` and `BY_SALES`.
2. Tomorrow: draw the high-level design from memory and explain the offline rule and the upload in two minutes.
3. In 3 days: practice problems C1, C3 and C6 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.
