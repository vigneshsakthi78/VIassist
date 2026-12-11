# System Design Day 119: Loyalty Points with Expiring Lots, like a Supermarket or Airline Rewards Programme (every purchase earns points in its own **lot** with its own expiry date; points stay **pending** for the 14-day return window, then a nightly job **credits** them; a redemption spends the lots that **expire soonest first** and carries an **idempotency key**, so a retried request gets the first answer back instead of spending twice; a refund puts the points back **into the same lots**, so it can't make old points young again, and points whose lot has already expired are lost; the nightly job does credit-then-expire as small writes with **unique ledger keys**, so a crash or a second run changes nothing)

**Goal:**
- Design the system end to end: a **shop** reports purchases and returns; members **redeem** points at checkout and sometimes get a **refund** when that order is cancelled; a **nightly job** credits and expires points; an **append-only ledger** records every change, and its sum must always equal what the lots say.
- Understand the core rules: a balance is not one number but a **list of lots** `(points left, credit day, expiry day)`; "available" means credited, not expired, not cancelled; redeem in order `(expiry, lot id)`; the rules are in section 8, and the program checks them for **every** member, every day, against a truth that tracks **every single point** on its own.
- Know the trade-offs: lots vs one balance number; spending soonest-expiring first (fair to the member) vs oldest-earned first; refunds into the same lots vs fresh points; a nightly batch vs expiring at read time; scanning all lots vs a day-bucket index.
- Know the numbers: 50,000,000 members making 8,000,000 purchases a day create **9.6 million lots a day**; about **3.1 billion lots are live** at any time; the nightly job has **38.6 million writes**, about 8 minutes on 16 shards; and finding tonight's lots with a day index reads **159× fewer rows** than scanning them all.
- Ready for: "Design a loyalty / reward points system", "Points expire after a year: how?", "How do you stop a double redemption?", "What happens to points when an order is refunded?", "What if the expiry job crashes?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK. The box has 8 CPUs and may be shared with other programs.
- No real loyalty product was involved:
  - The rules (1 point per ₹100, a 14-day hold, 365-day base points, 90-day campaign bonus points, three campaign windows, soonest-expiry-first) are **my own example rules**. What I say about real programmes, accounting and databases is **from memory**, not checked on the box.
  - The sizes in the estimates are my assumptions (50,000,000 members, 8,000,000 purchases a day, 5,000 writes a second per shard); I didn't check any of them.
- `LoyEst` and `LoySim` print the same output every run: the same md5 on 6 runs (`553ad143` and `1d9eb0ca`), and the pasted outputs are a 7th run.
- **The simulation (`LoySim`), with its checks:** **800 members** over **730 days**, in two worlds:
  - **Normal:** each member shops and redeems at their own random rate; 1 purchase in 12 is returned inside the 14 days; 1 redemption in 8 is refunded later (up to 120 days later); 3% of redemption requests arrive **twice** (a client retry). The nightly job never fails.
  - **Flaky:** 25% of redemption requests arrive twice; on 10% of nights the job **crashes** after a random number of single writes and is rerun at once; on 15% of nights the scheduler runs it **twice**.
  - **The checks,** against a truth that never looks at the system: the truth keeps every point as its own object (with its lot, credit day and expiry day), drops it on its expiry day, spends the first `n` points in `(expiry, lot)` order, and gives a refunded point back unless its expiry day has passed:
    - **Redeem decisions and allocations:** every answer ("rejected", or "ok" with points per lot) must be equal.
    - **Balances:** every member's available points at the end of **every day** must be equal (584,000 member-days per world).
    - **Expired points:** each member's total must be equal.
    - **Ledger = lots:** each day, the sum of all ledger entries must equal the points left in live lots.
    - **Burned twice:** no redemption key may have two ledger entries.
  - **An independent check:** `xcheck.py` reads the dumped events and replays both worlds in Python, with lots as plain counters and its own day buckets, and compares every answer, every member's balance history and every expired total (section 9).
  - **10 planted bugs** must each fail at least one check.
- **What I changed after a run:**
  - The first full run passed every check in both worlds and caught all 10 bugs. Then I improved the **demo** only: I added a redemption that is refunded **after** its lot expired (so the demo shows points being lost), a rejected redemption, and plainer lines for the nightly credits and expiries ("expire lot 0: 0 points were left" instead of "EXPIRE lot 0 +0"). I also simplified a line in the truth that read `e.ref == -1 ? e.id : e.id` (both sides the same) to `e.id`. The two worlds' numbers were the same before and after.
  - **My own mistake in `xcheck.py`:** its first version recorded a member's balance history only from the day the member first appeared, while the Java dump starts every member at day 0; 335 and 322 histories "differed" for that reason alone. I fixed the comparison (every member from day 0) and got 0 differences. The fix was in the checker, not in the system.
  - **The build tool:** my `build.py` stopped any program after 60 seconds; `LoySim` takes about 48 seconds (22 world runs), so I added an optional `BUILD_TIMEOUT` setting (default still 60) and built this lesson with 300.
  - **Honest weak spots:** `EXPIRE_NOT_IDEMPOTENT` is caught **only in the flaky world** (it needs a crash between the ledger write and the lot update; 535 ledger-days wrong, 4 members' expired totals); `EXPIRY_LATE_BY_ONE` changes only 1 and 2 redeem decisions, because a point living one extra day rarely matters, but it does show in 5,945 and 7,782 member-days of balance.

**What you'll be able to do after this:**
- Design any "value that expires in pieces" system: reward points, airline miles, wallet cashback, prepaid data packs, gift-card balances, leave days that lapse.
- Explain why a balance must be stored as lots plus a ledger, and how a refund, a return and an expiry each touch them.
- Make a nightly job safe to crash and rerun, and test it against a truth that counts every unit.

---

## 1. The problem
Meena buys groceries for ₹25,000 on day 0. She should get 250 points, but not yet: she may return the goods within 14 days, so the points are **pending** until day 14. On day 100, during a double-points campaign, she spends ₹12,000: 120 normal points that last a year, and 120 **bonus** points that last only 90 days. On day 130 she redeems 300 points at checkout; her phone's network drops and the app sends the same request again. Which points should be spent: the old ones from day 0, or the bonus ones that die on day 204? Does she lose 600 points or 300? On day 140 the order is cancelled: do the 300 points come back as fresh points with a new year to live, or as the same old points? And tonight the expiry job has to go through 9.6 million lots; it crashes halfway. When it restarts, how does it avoid expiring the same points twice, or missing some?

## 2. Key definitions
| Word | Meaning |
|---|---|
| **Member** | a customer with a points account |
| **Lot** | the points from one earning event, with their own credit day and expiry day; here each purchase makes a base lot, and a campaign purchase also makes a bonus lot |
| **Pending** | earned but not usable yet (the return window); a returned purchase cancels its pending lots |
| **Credit** | the moment pending points become available; done by the nightly job on the credit day |
| **Expiry day** | the day a lot's remaining points die: credit day + 365 for base lots, + 90 for bonus lots |
| **Available balance** | the sum of points left in credited, unexpired, uncancelled lots |
| **Redemption** | spending points; it takes points from lots and records which lot gave how many (the **allocation**) |
| **Soonest-expiry first** | the order in which lots are spent: earliest expiry day first, then the lower lot id |
| **Refund** | the order paid with points is cancelled: the points go back into the lots they came from |
| **Ledger** | an append-only list of every change (credit, redeem, refund, expire, cancel), each with a **unique key** |
| **Idempotency key** | a unique id per redemption (`member:r<id>`); a repeat with the same key gets the first answer and spends nothing |
| **Liability** | points not yet spent or expired are a promise the company owes (from memory: accounts treat them as deferred revenue, which is why finance cares about expiry) |

## 3. Step 1: requirements
**Functional:**
- Earn: a purchase of `₹x` earns `x / 100` points (rounded down); a campaign purchase earns the same again as bonus.
- Hold: points are pending for 14 days; a return in that window cancels them (base and bonus).
- Redeem: spend `n` points at checkout if available; all or nothing; safe to retry.
- Refund: give back a redemption's points into the same lots; points from lots that already expired are lost.
- Expire: base points 365 days after credit, bonus points 90 days after credit.
- Show the balance, each lot with its expiry ("120 points expire on 12 March"), and the history.

**Non-functional:**
- **Never spend a point twice and never lose one** wrongly, whatever retries, crashes or reruns happen.
- The ledger is the audit trail: its sum must always equal the lots.
- Redeem at checkout in well under a second, at sale-evening peaks.
- The nightly job must finish in its window (here: before the morning).

**Out of scope today:** tiers and status (gold, platinum), partner earning (fuel, cards, hotels), transfers between members, fraud detection (account takeover to drain points), tax and accounting reports, and points bought with money.

## 4. Step 2: estimates
```java
// Back-of-envelope numbers for a loyalty points service (all inputs are assumptions written here, not measured)
public class LoyEst {
    public static void main(String[] a) {
        long members = 50_000_000L, purchasesPerDay = 8_000_000L, redeemsPerDay = 1_000_000L, refundsPerDay = 40_000L;
        double campaignShare = 75.0 / 365;       // campaign days per year (30+30+15) -> those purchases make a second (bonus) lot
        long lotsPerDay = Math.round(purchasesPerDay * (1 + campaignShare));
        long lotBytes = 80, ledgerBytes = 100;     // one lot row and one ledger row, with index overhead (assumed)
        long lotsPerYear = purchasesPerDay * 365 + Math.round(purchasesPerDay * campaignShare) * 90;   // base lots live 365 days, bonus lots only 90
        long ledgerPerDay = lotsPerDay * 2 + redeemsPerDay + refundsPerDay * 2;   // credit + expire per lot, one per redeem, ~2 per refund (one per lot touched)
        System.out.printf("members %,d; purchases %,d/day -> lots %,d/day (bonus lots on campaign days add %.0f%%)%n", members, purchasesPerDay, lotsPerDay, campaignShare * 100);
        System.out.printf("live lots at any time after the first year: about %,d (%,d GB of lot rows)%n", lotsPerYear, lotsPerYear * lotBytes / 1_000_000_000L);
        System.out.printf("ledger rows: %,d/day = %,d/year (%,d GB/year)%n", ledgerPerDay, ledgerPerDay * 365, ledgerPerDay * 365 * ledgerBytes / 1_000_000_000L);
        double avgRedeemQps = redeemsPerDay / 86_400.0, peak = 10;
        System.out.printf("redeem QPS: average %.1f, peak (x%.0f, sale evening) %.0f; earn QPS average %.0f, peak %.0f%n", avgRedeemQps, peak, avgRedeemQps * peak, purchasesPerDay / 86_400.0, purchasesPerDay / 86_400.0 * peak);
        long expirePerNight = lotsPerDay, creditPerNight = lotsPerDay, writes = 2 * (expirePerNight + creditPerNight);
        long writesPerSecPerShard = 5_000; int shards = 16;
        System.out.printf("nightly job: %,d lots to credit + %,d to expire = %,d writes; one shard at %,d writes/s: %,d s; %d shards: %,d s%n",
            creditPerNight, expirePerNight, writes, writesPerSecPerShard, writes / writesPerSecPerShard, shards, writes / writesPerSecPerShard / shards);
        System.out.printf("finding them: scanning every live lot reads %,d rows a night; a (due_day, lot_id) index reads %,d (%,dx fewer)%n", lotsPerYear, expirePerNight + creditPerNight, lotsPerYear / (expirePerNight + creditPerNight));
        long avgLotsPerMember = lotsPerYear / members;
        System.out.printf("a redeem reads one member's live lots: about %d on average (a heavy shopper with 3 purchases a day: about %,d)%n", avgLotsPerMember, 3 * 365);
        long keysPerYear = redeemsPerDay * 365;
        System.out.printf("idempotency keys kept 30 days: %,d rows; kept forever: %,d/year%n", redeemsPerDay * 30, keysPerYear);
    }
}
```

Real output (JDK 21):

```text
members 50,000,000; purchases 8,000,000/day -> lots 9,643,836/day (bonus lots on campaign days add 21%)
live lots at any time after the first year: about 3,067,945,240 (245 GB of lot rows)
ledger rows: 20,367,672/day = 7,434,200,280/year (743 GB/year)
redeem QPS: average 11.6, peak (x10, sale evening) 116; earn QPS average 93, peak 926
nightly job: 9,643,836 lots to credit + 9,643,836 to expire = 38,575,344 writes; one shard at 5,000 writes/s: 7,715 s; 16 shards: 482 s
finding them: scanning every live lot reads 3,067,945,240 rows a night; a (due_day, lot_id) index reads 19,287,672 (159x fewer)
a redeem reads one member's live lots: about 61 on average (a heavy shopper with 3 purchases a day: about 1,095)
idempotency keys kept 30 days: 30,000,000 rows; kept forever: 365,000,000/year
```

- **Lots, not members, are the big table:** 50 million members, but about 3.1 billion live lots (245 GB). A member has about 61 lots on average, and a heavy shopper over a thousand; a redemption reads only that one member's lots, so partition by member.
- **The ledger is bigger still:** about 20 million rows a day, 743 GB a year. It's append-only and kept for audits; old years go to cheaper storage.
- **Redeem traffic is small:** about 12 a second on average, 116 at a 10× peak. Earning is about 93 a second, 926 at peak. Neither needs anything exotic; correctness is the hard part.
- **The nightly job is the heavy part:** 38.6 million writes a night (credit and expire, two writes each). One shard at 5,000 writes a second would need over two hours; 16 shards need 8 minutes.
- **Finding tonight's lots:** scanning every live lot reads 3.1 billion rows a night; an index on `(due_day, lot_id)` reads 19 million (section 11).
- **Idempotency keys:** 30 million rows if kept 30 days. Keep them at least as long as a client could retry, and as long as a refund can arrive (here 120 days), because the refund needs the allocation.

## 5. Step 3: the API
| Call | Who | What |
|---|---|---|
| `POST /members/{id}/earn` | shop | `{purchaseId, amount, day}` → the new lots (pending), with credit and expiry days; the purchase id is the idempotency key |
| `POST /members/{id}/returns` | shop | `{purchaseId}` → cancels that purchase's lots if still pending |
| `POST /members/{id}/redeem` | checkout | `{redemptionKey, points}` → `ok` with the allocation, or `rejected`; the same key always gets the same answer |
| `POST /members/{id}/refund` | shop | `{redemptionKey}` → points back into the same lots; says how many were lost to expiry |
| `GET /members/{id}/balance` | app | available, pending, and "expiring in the next 30 days" by date |
| `GET /members/{id}/ledger` | app, support | the history |
| `POST /internal/nightly?day=` | scheduler | credit then expire for that day; safe to run any number of times |

- **The redemption key comes from the client** (the checkout makes it once per order and reuses it on every retry). The server never invents it, or a retry would look new.
- **The earn call is idempotent too:** the purchase id is unique, so a shop that sends a purchase twice doesn't earn twice.

## 6. Step 4: the data model
- **members:** `id`, `name`, ..., and a cached `available` number for fast reads (rebuilt from lots if in doubt).
- **lots:** `id`, `member`, `purchase`, `bonus`, `points`, `remaining`, `credit_day`, `expiry_day`, `state` (`pending`, `credited`, `cancelled`, `expired`). Index `(member, state, expiry_day, id)` for redemptions, and `(credit_day)` / `(expiry_day)` for the nightly job (the day buckets).
- **ledger** (append-only): `key` (unique), `day`, `type` (`CREDIT`, `REDEEM`, `REFUND`, `REFUND_EXPIRED`, `EXPIRE`, `CANCEL`), `member`, `lot`, `delta`. The keys are computed: `lot:CREDIT`, `lot:EXPIRE`, `member:r<id>`, `member:r<id>:<lot>` for a refund line.
- **redemptions:** `key` (unique), `member`, `points`, `answer`, and the **allocation** rows `(key, lot, points)`. The refund reads these.
- **Purchases and returns** live in the shop's own system; we keep only the purchase id on the lot.

## 7. Step 5: the high-level design
```text
 shop --earn / return--> [points service] --lots (pending), ledger--> [DB, partitioned by member]
 checkout --redeem (key)--> [points service] --row lock on the member, read lots by (expiry, id), allocate--> DB
 shop --refund (key)--> [points service] --read the allocation, put back into the same lots--> DB
 scheduler (every night) --> [nightly workers, one per partition] --1. credit lots due today 2. expire lots due today--> DB
                                        |
                                        +--> outbox: "120 points expire next week", "points credited" emails
```
- **One member at a time:** a redemption locks the member (a row lock or a version check), reads the lots, takes points, writes the allocation and the ledger entry in **one transaction**. Two checkouts for the same member can't both spend the same points.
- **Workers split the nightly job by partition** (member ranges); each reads only its own day bucket.
- **The cached balance** is a convenience; the lots are the truth. A daily check compares the ledger, the lots and the cache.

## 8. Deep dive: the rules
**Earning on day `d`:** `p = amount / 100`; if `p > 0` make a base lot `(p, credit d + 14, expiry d + 14 + 365)`, and in a campaign (days 90–119, 400–429, 600–614) also a bonus lot `(p, credit d + 14, expiry d + 14 + 90)`. Both start `pending`.

**A return** (inside the 14 days): every still-pending lot of that purchase becomes `cancelled`. After credit it's too late (the return window is over).

**The nightly job for day `d`** (before the day's requests), each step a single write:
1. **Credit:** for each lot with `credit_day = d` that is pending: write ledger `lot:CREDIT +points`, then set it `credited`.
2. **Expire:** for each lot with `expiry_day = d` that is credited: write ledger `lot:EXPIRE −remaining`, then set it `expired`.
- **Safe to repeat:** a rerun skips lots already credited or expired; if it crashed between the two writes of a lot, the ledger write is refused because its **key already exists**, and the lot update happens.

**A redemption** `(key, n)`:
- If `key` was seen, return its stored answer (spend nothing).
- If available `< n`: answer `rejected` (stored under the key too).
- Else take points from credited lots in order `(expiry_day, id)`, each lot giving `min(left to take, remaining)`; store the allocation; write one ledger entry `key −n`.

**A refund** of key `k`: if `k` was an `ok` redemption not yet refunded, for each allocated `(lot, points)`: if the lot has expired, write `REFUND_EXPIRED` (0) and count the points as lost; else `remaining += points` and write `REFUND +points`.

**Dry run** (the demo in section 9):
| Day | What happens | Available |
|---|---|---|
| 0 | ₹25,000: lot 0, 250 points, pending to day 14, expires day 379 | 0 |
| 14 | night: credit lot 0 | 250 |
| 100, 105 | ₹12,000 in a campaign: lot 1 (120, expires 479) and bonus lot 2 (120, expires 204); ₹9,000: lots 3 and 4 | 250 |
| 110 | purchase of day 105 returned: lots 3 and 4 cancelled | 250 |
| 114 | night: credit lots 1 and 2 | 490 |
| 130 | redeem 300, twice with the same key: takes 120 from lot 2 (expires 204) and 180 from lot 0 (expires 379); the repeat gets the same answer | 190 |
| 140 | refund: 120 back into lot 2, 180 into lot 0 | 490 |
| 180 | redeem 100: all from lot 2 | 390 |
| 204 | night: lot 2 expires with 20 points left | 370 |
| 210 | refund of the day-180 redemption: lot 2 has expired, the 100 points are lost | 370 |
| 240 | redeem 250: all from lot 0 | 120 |
| 300 | redeem 1,000: rejected | 120 |
| 379 | night: lot 0 expires, empty | 120 |
| 400 | redeem 100 from lot 1 | 20 |
| 479 | night: lot 1 expires with 20 left | 0 |

**Edge cases:**
- **A purchase under ₹100:** 0 points, no lot.
- **A redemption equal to the balance:** allowed; every lot is emptied.
- **A refund after the lot expired:** those points are lost; refunding them as fresh points would hand out points that already died (`REFUND_REVIVES_EXPIRED`, `REFUND_NEW_EXPIRY`).
- **A refund of a rejected redemption, or a second refund:** nothing happens.
- **A duplicate request in the same second:** the key and the member lock make the second one wait and then read the stored answer.
- **The night job crashes between two writes:** the rerun's ledger write for that lot is refused (key exists), and the lot update completes.

## 9. The simulation: two worlds and ten planted bugs
`LoySim` runs the demo, both worlds with every check, then reruns both worlds with each planted bug. `java LoySim /tmp/s119dump.txt` also writes every event, every redemption answer, every member's balance changes and expired total for `xcheck.py`.

```java
import java.io.*;
import java.util.*;
// Loyalty points with expiring lots: earn (pending 14 days), credit, redeem oldest-expiring first with an idempotency key,
// refund into the same lots, a nightly job that credits and expires and may crash or run twice; checked against a
// truth that tracks every single point, in a normal and a flaky world, with 10 planted bugs
public class LoySim {
    enum Bug { NONE, REDEEM_NEWEST_FIRST, REDEEM_BY_EARN_ORDER, NO_HOLD, EXPIRY_LATE_BY_ONE, NO_IDEMPOTENCY, REFUND_NEW_EXPIRY, REFUND_REVIVES_EXPIRED, EXPIRE_NOT_IDEMPOTENT, PENDING_SPENDABLE, RETURN_KEEPS_BONUS }
    static Bug BUG = Bug.NONE;
    static final int DAYS = 730, HOLD = 14, BASE_LIFE = 365, BONUS_LIFE = 90;
    static boolean campaign(int d) { return (d >= 90 && d < 120) || (d >= 400 && d < 430) || (d >= 600 && d < 615); }
    // ---------------- events (the same list goes to the system and to the truth) ----------------
    record Ev(int day, int type, int acct, int id, int amount, int ref) {}   // type 0 purchase, 1 return, 2 redeem, 3 refund
    static List<Ev> events(long seed, int accounts, double dup) {
        Random r = new Random(seed); List<Ev> ev = new ArrayList<>(); int pid = 0, rid = 0;
        for (int a = 0; a < accounts; a++) {
            double shop = 0.005 + r.nextDouble() * 0.04, spend = r.nextDouble() * 0.02;     // each member shops and redeems at their own rate
            for (int d = 0; d < DAYS; d++) {
                if (r.nextDouble() < shop) { int id = pid++, amt = 100 + r.nextInt(r.nextInt(5) == 0 ? 50_000 : 5_000); ev.add(new Ev(d, 0, a, id, amt, -1));
                    if (r.nextInt(12) == 0) ev.add(new Ev(d + 1 + r.nextInt(HOLD - 1), 1, a, id, 0, id)); }   // returned inside the window
                if (r.nextDouble() < spend) { int id = rid++, n = r.nextInt(4) == 0 ? 1 + r.nextInt(50) : 100 * (1 + r.nextInt(10)); ev.add(new Ev(d, 2, a, id, n, -1));
                    if (r.nextDouble() < dup) ev.add(new Ev(d, 2, a, id, n, -1));                           // the same request again (a client retry)
                    if (r.nextInt(8) == 0) ev.add(new Ev(d + 1 + r.nextInt(120), 3, a, id, 0, id)); }        // the order is cancelled: refund
            }
        }
        ev.removeIf(e -> e.day >= DAYS);
        ev.sort(Comparator.comparingInt(Ev::day).thenComparingInt(Ev::type).thenComparingInt(Ev::acct).thenComparingInt(Ev::id));
        return ev;
    }
    // ---------------- the system: lots + an append-only ledger ----------------
    static final class Lot { int id, acct, points, remaining, creditDay, expiry, purchase; boolean bonus, credited, cancelled, expired; }
    record Entry(int day, String type, int lot, int acct, int delta, String key) {}
    static final class Sys {
        final List<Lot> lots = new ArrayList<>(); final List<Entry> ledger = new ArrayList<>(); final Set<String> keys = new HashSet<>();
        final Map<Integer, List<Lot>> byAcct = new HashMap<>(), byPurchase = new HashMap<>();
        final Map<String, int[][]> redemptions = new HashMap<>();             // idempotency key -> allocations [lot, points] (empty = rejected)
        final Map<String, String> answers = new HashMap<>(); final Set<String> refunded = new HashSet<>();
        void write(Entry e) { if (BUG != Bug.EXPIRE_NOT_IDEMPOTENT || !e.type.equals("EXPIRE")) { if (!keys.add(e.key)) return; } ledger.add(e); }
        Lot lot(int acct, int pts, int purchase, boolean bonus, int day) {
            Lot l = new Lot(); l.id = lots.size(); l.acct = acct; l.points = l.remaining = pts; l.purchase = purchase; l.bonus = bonus;
            l.creditDay = BUG == Bug.NO_HOLD ? day : day + HOLD; l.expiry = l.creditDay + (bonus ? BONUS_LIFE : BASE_LIFE); l.credited = false;
            lots.add(l); byAcct.computeIfAbsent(acct, k -> new ArrayList<>()).add(l); byPurchase.computeIfAbsent(purchase, k -> new ArrayList<>()).add(l);
            if (BUG == Bug.NO_HOLD) { l.credited = true; write(new Entry(day, "CREDIT", l.id, acct, pts, l.id + ":CREDIT")); }
            return l;
        }
        boolean usable(Lot l, int day) { return !l.cancelled && !l.expired && l.remaining > 0 && (l.credited || BUG == Bug.PENDING_SPENDABLE); }
        int available(int acct, int day) { int s = 0; for (Lot l : byAcct.getOrDefault(acct, List.of())) if (usable(l, day)) s += l.remaining; return s; }
        // the nightly job for day d, as a list of single writes; crashAfter < 0 means it runs to the end
        void night(int d, int crashAfter, Map<Integer, List<Lot>> due) {
            int w = 0;
            for (Lot l : due.getOrDefault(d, List.of())) {
                if (l.creditDay == d && !l.cancelled && !l.credited) {         // 1. credit: ledger entry, then the lot (two writes)
                    if (w++ == crashAfter) return; write(new Entry(d, "CREDIT", l.id, l.acct, l.points, l.id + ":CREDIT"));
                    if (w++ == crashAfter) return; l.credited = true;
                }
            }
            for (Lot l : due.getOrDefault(d, List.of())) {
                int exp = BUG == Bug.EXPIRY_LATE_BY_ONE ? l.expiry + 1 : l.expiry;
                if (exp == d && l.credited && !l.expired && !l.cancelled) {    // 2. expire: ledger entry for what's left, then the lot
                    if (w++ == crashAfter) return; write(new Entry(d, "EXPIRE", l.id, l.acct, -l.remaining, l.id + ":EXPIRE"));
                    if (w++ == crashAfter) return; l.expired = true;
                }
            }
        }
        void purchase(Ev e) {
            int pts = e.amount / 100; if (pts == 0) return;
            lot(e.acct, pts, e.id, false, e.day); if (campaign(e.day)) lot(e.acct, pts, e.id, true, e.day);
        }
        void ret(Ev e) {
            for (Lot l : byPurchase.getOrDefault(e.ref, List.of())) if (!l.credited && !l.cancelled && !(BUG == Bug.RETURN_KEEPS_BONUS && l.bonus)) { l.cancelled = true; write(new Entry(e.day, "CANCEL", l.id, l.acct, 0, l.id + ":CANCEL")); }
        }
        String redeem(Ev e) {
            String key = e.acct + ":r" + e.id;
            if (redemptions.containsKey(key) && BUG != Bug.NO_IDEMPOTENCY) return answers.get(key);    // a retry gets the first answer back
            int need = e.amount; String ans;
            if (available(e.acct, e.day) < need) { redemptions.put(key, new int[0][]); ans = "rejected"; }
            else {
                List<Lot> c = new ArrayList<>(); for (Lot l : byAcct.get(e.acct)) if (usable(l, e.day)) c.add(l);
                Comparator<Lot> ord = BUG == Bug.REDEEM_BY_EARN_ORDER ? Comparator.comparingInt(l -> l.id) : Comparator.<Lot>comparingInt(l -> l.expiry).thenComparingInt(l -> l.id);
                if (BUG == Bug.REDEEM_NEWEST_FIRST) ord = ord.reversed();
                c.sort(ord); List<int[]> al = new ArrayList<>();
                for (Lot l : c) { if (need == 0) break; int t = Math.min(need, l.remaining); l.remaining -= t; need -= t; al.add(new int[]{l.id, t}); }
                redemptions.put(key, al.toArray(new int[0][])); write(new Entry(e.day, "REDEEM", -1, e.acct, -e.amount, key + (BUG == Bug.NO_IDEMPOTENCY ? "#" + ledger.size() : "")));
                StringBuilder sb = new StringBuilder("ok"); for (int[] x : al) sb.append(' ').append(x[0]).append('x').append(x[1]); ans = sb.toString();
            }
            answers.put(key, ans); return ans;
        }
        void refund(Ev e) {
            String key = e.acct + ":r" + e.ref; int[][] al = redemptions.get(key);
            if (al == null || al.length == 0 || !refunded.add(key)) return;   // nothing to refund, or already refunded
            for (int[] x : al) {
                Lot l = lots.get(x[0]);
                if (BUG == Bug.REFUND_NEW_EXPIRY) { Lot n = lot(e.acct, x[1], -1, false, e.day); n.creditDay = e.day; n.expiry = e.day + BASE_LIFE; n.credited = true; write(new Entry(e.day, "REFUND", n.id, e.acct, x[1], key + ":" + x[0])); dueAdd(n); continue; }
                if (l.expired && BUG != Bug.REFUND_REVIVES_EXPIRED) { write(new Entry(e.day, "REFUND_EXPIRED", l.id, e.acct, 0, key + ":" + x[0])); lostOnRefund += x[1]; continue; }
                l.remaining += x[1]; l.expired = false; write(new Entry(e.day, "REFUND", l.id, e.acct, x[1], key + ":" + x[0]));
            }
        }
        long lostOnRefund; Map<Integer, List<Lot>> due;
        void dueAdd(Lot l) { for (int d : new int[]{l.creditDay, l.expiry, l.expiry + 1}) due.computeIfAbsent(d, k -> new ArrayList<>()).add(l); }
    }
    // ---------------- the truth: every point is its own unit ----------------
    static final class Unit { final int lot, expiry, credit; boolean pending = true; Unit(int lot, int credit, int expiry) { this.lot = lot; this.credit = credit; this.expiry = expiry; } }
    static final class Truth {
        final Map<Integer, List<Unit>> live = new HashMap<>(); final Map<Integer, List<Unit>> byPurchase = new HashMap<>();
        final Map<String, List<Unit>> taken = new HashMap<>(); final Map<String, String> answers = new HashMap<>(); final Set<String> refunded = new HashSet<>();
        final Map<Integer, Long> expired = new HashMap<>(); int nextLot = 0;
        void purchase(Ev e) {
            int pts = e.amount / 100; if (pts == 0) return;
            for (int b = 0; b < (campaign(e.day) ? 2 : 1); b++) { int lot = nextLot++, cd = e.day + HOLD, ex = cd + (b == 1 ? BONUS_LIFE : BASE_LIFE);
                for (int i = 0; i < pts; i++) { Unit u = new Unit(lot, cd, ex); live.computeIfAbsent(e.acct, k -> new ArrayList<>()).add(u); byPurchase.computeIfAbsent(e.id, k -> new ArrayList<>()).add(u); } }
        }
        void startOfDay(int d) {                                                   // pending points become usable on their credit day; points die on their expiry day
            for (Map.Entry<Integer, List<Unit>> m : live.entrySet()) { long gone = 0; for (Iterator<Unit> it = m.getValue().iterator(); it.hasNext(); ) { Unit u = it.next(); if (u.credit <= d) u.pending = false; if (u.expiry <= d && !u.pending) { it.remove(); gone++; } } if (gone > 0) expired.merge(m.getKey(), gone, Long::sum); }
        }
        void ret(Ev e) { List<Unit> us = byPurchase.getOrDefault(e.ref, List.of()); List<Unit> l = live.get(e.acct); for (Unit u : us) if (u.pending) l.remove(u); }
        String redeem(Ev e) {
            String key = e.acct + ":r" + e.id; if (answers.containsKey(key)) return answers.get(key);
            List<Unit> l = live.getOrDefault(e.acct, new ArrayList<>()); List<Unit> ok = new ArrayList<>(); for (Unit u : l) if (!u.pending) ok.add(u);
            String ans;
            if (ok.size() < e.amount) { ans = "rejected"; taken.put(key, List.of()); }
            else {
                ok.sort(Comparator.<Unit>comparingInt(u -> u.expiry).thenComparingInt(u -> u.lot)); List<Unit> t = new ArrayList<>(ok.subList(0, e.amount)); l.removeAll(t); taken.put(key, t);
                StringBuilder sb = new StringBuilder("ok"); int i = 0; while (i < t.size()) { int j = i; while (j < t.size() && t.get(j).lot == t.get(i).lot) j++; sb.append(' ').append(t.get(i).lot).append('x').append(j - i); i = j; }
                ans = sb.toString();
            }
            answers.put(key, ans); return ans;
        }
        void refund(Ev e) {
            String key = e.acct + ":r" + e.ref; List<Unit> t = taken.get(key); if (t == null || t.isEmpty() || !refunded.add(key)) return;
            for (Unit u : t) { if (u.expiry <= e.day) expired.merge(e.acct, 1L, Long::sum); else live.get(e.acct).add(u); }
        }
        int balance(int a) { int s = 0; for (Unit u : live.getOrDefault(a, List.of())) if (!u.pending) s++; return s; }
    }
    // ---------------- running a world ----------------
    record Result(long[] fails, String summary) {}
    static PrintWriter dump;
    static Result world(String name, long seed, int accounts, double dup, double crash, double twice, boolean print) {
        List<Ev> ev = events(seed, accounts, dup); Random r = new Random(seed * 31 + 7);
        Sys s = new Sys(); s.due = new HashMap<>(); Truth t = new Truth();
        long[] f = new long[6];   // decisions, allocations, balances, expired, ledger != lots, double-spent keys
        int i = 0; long crashes = 0, reruns = 0, redeems = 0, rejected = 0, dups = 0, refunds = 0; Set<String> seenKey = new HashSet<>();
        int[][] bal = dump != null ? new int[accounts][DAYS] : null;
        for (int d = 0; d < DAYS; d++) {
            if (r.nextDouble() < crash) { int k = r.nextInt(Math.max(1, 2 * s.due.getOrDefault(d, List.of()).size() + 1)); s.night(d, k, s.due); crashes++; }   // crashes after k writes, then a rerun
            s.night(d, -1, s.due); if (r.nextDouble() < twice) { s.night(d, -1, s.due); reruns++; }
            t.startOfDay(d);
            for (; i < ev.size() && ev.get(i).day == d; i++) {
                Ev e = ev.get(i);
                switch (e.type) {
                    case 0 -> { int before = s.lots.size(); s.purchase(e); for (int k = before; k < s.lots.size(); k++) s.dueAdd(s.lots.get(k)); t.purchase(e); }
                    case 1 -> { s.ret(e); t.ret(e); }
                    case 2 -> { String key = e.acct + ":r" + e.id; boolean dup2 = !seenKey.add(key); if (dup2) dups++; else redeems++;
                        String a = s.redeem(e), b = t.redeem(e); if (!dup2 && b.equals("rejected")) rejected++;
                        if (!a.equals(b)) { if (a.startsWith("ok") != b.startsWith("ok")) f[0]++; else f[1]++; }
                        if (dump != null && BUG == Bug.NONE) dump.println(name + " R " + e.day + " " + e.acct + " " + e.id + " " + e.amount + " " + a.replace(' ', ',')); }
                    case 3 -> { s.refund(e); t.refund(e); refunds++; }
                }
                if (dump != null && BUG == Bug.NONE && e.type != 2) dump.println(name + " E " + e.day + " " + e.type + " " + e.acct + " " + e.id + " " + e.amount + " " + e.ref);
            }
            for (int a = 0; a < accounts; a++) { int x = s.available(a, d), y = t.balance(a); if (x != y) f[2]++; if (bal != null) bal[a][d] = x; }
            long lotsSum = 0, ledgerSum = 0; for (Lot l : s.lots) if (l.credited && !l.expired && !l.cancelled) lotsSum += l.remaining; for (Entry e : s.ledger) ledgerSum += e.delta;
            if (lotsSum != ledgerSum) f[4]++;
        }
        long sysExp = 0, truthExp = 0; Map<Integer, Long> se = new HashMap<>();
        for (Entry e : s.ledger) if (e.type.equals("EXPIRE")) se.merge(e.acct, (long) -e.delta, Long::sum);
        for (Entry e : s.ledger) if (e.type.equals("REFUND_EXPIRED")) { int[][] al = s.redemptions.get(e.key.substring(0, e.key.lastIndexOf(':'))); for (int[] x : al) if (x[0] == e.lot) se.merge(e.acct, (long) x[1], Long::sum); }
        for (int a = 0; a < accounts; a++) { long x = se.getOrDefault(a, 0L), y = t.expired.getOrDefault(a, 0L); sysExp += x; truthExp += y; if (x != y) f[3]++; }
        Map<String, Integer> redeemEntries = new HashMap<>(); for (Entry e : s.ledger) if (e.type.equals("REDEEM")) redeemEntries.merge(e.key.split("#")[0], 1, Integer::sum);
        for (int c : redeemEntries.values()) if (c > 1) f[5]++;
        if (bal != null) for (int a = 0; a < accounts; a++) { StringBuilder sb = new StringBuilder(name + " B " + a); int last = -1; for (int d = 0; d < DAYS; d++) if (bal[a][d] != last) { sb.append(' ').append(d).append(':').append(bal[a][d]); last = bal[a][d]; } dump.println(sb); dump.println(name + " X " + a + " " + se.getOrDefault(a, 0L)); }
        long earned = 0, cancelled = 0, bonus = 0; for (Lot l : s.lots) { if (l.purchase < 0) continue; earned += l.points; if (l.cancelled) cancelled += l.points; if (l.bonus) bonus += l.points; }
        String sum = String.format("%s: %,d accounts, %,d events, %,d lots (%,d points earned, %,d of them bonus, %,d cancelled by returns), %,d redemptions (%,d rejected, %,d duplicate requests), %,d refund requests, %,d points expired (%,d lost on refund), %d crashed nights, %d nights run twice",
            name, accounts, ev.size(), s.lots.size(), earned, bonus, cancelled, redeems, rejected, dups, refunds, sysExp, s.lostOnRefund, crashes, reruns);
        return new Result(f, sum);
    }
    static final String[] CHECKS = {"redeem decisions wrong", "allocations wrong", "account-days with a wrong balance", "accounts with wrong expired points", "days ledger != lots", "redemptions burned twice"};
    static String fmt(long[] f) { StringBuilder sb = new StringBuilder(); for (int k = 0; k < 6; k++) sb.append(k > 0 ? ", " : "").append(CHECKS[k]).append(' ').append(String.format("%,d", f[k])); return sb.toString(); }
    static Result normal() { return world("normal", 11901, 800, 0.03, 0, 0, false); }
    static Result flaky() { return world("flaky", 11902, 800, 0.25, 0.10, 0.15, false); }
    public static void main(String[] args) throws IOException {
        System.out.println("== demo: one member, day by day ==");
        Sys s = new Sys(); s.due = new HashMap<>();
        List<Ev> demo = List.of(new Ev(0, 0, 0, 0, 25_000, -1), new Ev(100, 0, 0, 1, 12_000, -1), new Ev(105, 0, 0, 2, 9_000, -1), new Ev(110, 1, 0, 2, 0, 2),
            new Ev(130, 2, 0, 0, 300, -1), new Ev(130, 2, 0, 0, 300, -1), new Ev(140, 3, 0, 0, 0, 0), new Ev(180, 2, 0, 1, 100, -1), new Ev(210, 3, 0, 1, 0, 1),
            new Ev(240, 2, 0, 2, 250, -1), new Ev(300, 2, 0, 3, 1000, -1), new Ev(400, 2, 0, 4, 100, -1));
        int j = 0;
        for (int d = 0; d <= 480; d++) {
            s.night(d, -1, s.due);
            for (Entry e : s.ledger) if (e.day == d && e.type.equals("CREDIT")) System.out.printf("  day %3d night: credit lot %d: +%d%n", d, e.lot, e.delta);
            for (Entry e : s.ledger) if (e.day == d && e.type.equals("EXPIRE")) System.out.printf("  day %3d night: expire lot %d: %d points were left%n", d, e.lot, -e.delta);
            for (; j < demo.size() && demo.get(j).day == d; j++) {
                Ev e = demo.get(j); String what;
                switch (e.type) {
                    case 0 -> { int b = s.lots.size(); s.purchase(e); for (int k = b; k < s.lots.size(); k++) s.dueAdd(s.lots.get(k)); StringBuilder sb = new StringBuilder(); for (int k = b; k < s.lots.size(); k++) { Lot l = s.lots.get(k); sb.append(String.format(" lot %d: %d pts%s, credit day %d, expires day %d;", l.id, l.points, l.bonus ? " (bonus)" : "", l.creditDay, l.expiry)); } what = "purchase Rs " + e.amount + " ->" + sb; }
                    case 1 -> { s.ret(e); what = "return of purchase " + e.ref + " (inside the 14 days): its pending lots cancelled"; }
                    case 2 -> { what = "redeem " + e.amount + " (key 0:r" + e.id + ") -> " + s.redeem(e); if (what.contains("-> ok")) what += "   (lot x points)"; }
                    default -> { long lost = s.lostOnRefund; s.refund(e); what = "refund of redemption " + e.ref + ": points back into the same lots" + (s.lostOnRefund > lost ? "; " + (s.lostOnRefund - lost) + " of them were in an expired lot, so they are lost" : ""); }
                }
                System.out.printf("  day %3d: %s%n", d, what);
            }
            if (d == 0 || d == 14 || d == 114 || d == 119 || d == 130 || d == 140 || d == 180 || d == 204 || d == 210 || d == 240 || d == 300 || d == 379 || d == 400 || d == 479) System.out.printf("  day %3d end: available %d%n", d, s.available(0, d));
        }
        if (args.length > 0) dump = new PrintWriter(new FileWriter(args[0]));
        System.out.println("== the two worlds ==");
        Result n = normal(), fl = flaky(); if (dump != null) dump.close(); dump = null;
        System.out.println("  " + n.summary() + "\n    checks: " + fmt(n.fails()));
        System.out.println("  " + fl.summary() + "\n    checks: " + fmt(fl.fails()));
        System.out.println("== planted bugs (each world rerun) ==");
        int caught = 0;
        for (Bug b : Bug.values()) {
            if (b == Bug.NONE) continue; BUG = b; long[] x = normal().fails(), y = flaky().fails(); BUG = Bug.NONE;
            StringBuilder p = new StringBuilder(); for (int k = 0; k < 6; k++) if (x[k] + y[k] > 0) p.append(p.length() > 0 ? "; " : "").append(CHECKS[k]).append(' ').append(String.format("%,d/%,d", x[k], y[k]));
            if (p.length() > 0) caught++; System.out.println("  " + b + ": " + (p.length() > 0 ? p + " (normal/flaky)" : "nothing"));
        }
        System.out.println("caught " + caught + " of " + (Bug.values().length - 1));
    }
}
```

Real output (JDK 21):

```text
== demo: one member, day by day ==
  day   0: purchase Rs 25000 -> lot 0: 250 pts, credit day 14, expires day 379;
  day   0 end: available 0
  day  14 night: credit lot 0: +250
  day  14 end: available 250
  day 100: purchase Rs 12000 -> lot 1: 120 pts, credit day 114, expires day 479; lot 2: 120 pts (bonus), credit day 114, expires day 204;
  day 105: purchase Rs 9000 -> lot 3: 90 pts, credit day 119, expires day 484; lot 4: 90 pts (bonus), credit day 119, expires day 209;
  day 110: return of purchase 2 (inside the 14 days): its pending lots cancelled
  day 114 night: credit lot 1: +120
  day 114 night: credit lot 2: +120
  day 114 end: available 490
  day 119 end: available 490
  day 130: redeem 300 (key 0:r0) -> ok 2x120 0x180   (lot x points)
  day 130: redeem 300 (key 0:r0) -> ok 2x120 0x180   (lot x points)
  day 130 end: available 190
  day 140: refund of redemption 0: points back into the same lots
  day 140 end: available 490
  day 180: redeem 100 (key 0:r1) -> ok 2x100   (lot x points)
  day 180 end: available 390
  day 204 night: expire lot 2: 20 points were left
  day 204 end: available 370
  day 210: refund of redemption 1: points back into the same lots; 100 of them were in an expired lot, so they are lost
  day 210 end: available 370
  day 240: redeem 250 (key 0:r2) -> ok 0x250   (lot x points)
  day 240 end: available 120
  day 300: redeem 1000 (key 0:r3) -> rejected
  day 300 end: available 120
  day 379 night: expire lot 0: 0 points were left
  day 379 end: available 120
  day 400: redeem 100 (key 0:r4) -> ok 1x100   (lot x points)
  day 400 end: available 20
  day 479 night: expire lot 1: 20 points were left
  day 479 end: available 0
== the two worlds ==
  normal: 800 accounts, 22,439 events, 16,016 lots (1,120,287 points earned, 103,264 of them bonus, 92,200 cancelled by returns), 5,853 redemptions (3,528 rejected, 153 duplicate requests), 681 refund requests, 289,805 points expired (5,154 lost on refund), 0 crashed nights, 0 nights run twice
    checks: redeem decisions wrong 0, allocations wrong 0, account-days with a wrong balance 0, accounts with wrong expired points 0, days ledger != lots 0, redemptions burned twice 0
  flaky: 800 accounts, 24,272 events, 16,268 lots (1,137,986 points earned, 106,835 of them bonus, 91,400 cancelled by returns), 6,059 redemptions (3,601 rejected, 1,513 duplicate requests), 695 refund requests, 263,294 points expired (5,863 lost on refund), 80 crashed nights, 102 nights run twice
    checks: redeem decisions wrong 0, allocations wrong 0, account-days with a wrong balance 0, accounts with wrong expired points 0, days ledger != lots 0, redemptions burned twice 0
== planted bugs (each world rerun) ==
  REDEEM_NEWEST_FIRST: redeem decisions wrong 164/239; allocations wrong 2,128/2,726; account-days with a wrong balance 170,342/174,441; accounts with wrong expired points 482/507 (normal/flaky)
  REDEEM_BY_EARN_ORDER: redeem decisions wrong 48/67; allocations wrong 679/879; account-days with a wrong balance 55,172/58,357; accounts with wrong expired points 160/149 (normal/flaky)
  NO_HOLD: redeem decisions wrong 344/475; allocations wrong 967/1,312; account-days with a wrong balance 358,435/366,567; accounts with wrong expired points 509/521 (normal/flaky)
  EXPIRY_LATE_BY_ONE: redeem decisions wrong 1/2; allocations wrong 19/51; account-days with a wrong balance 5,945/7,782; accounts with wrong expired points 17/24 (normal/flaky)
  NO_IDEMPOTENCY: redeem decisions wrong 29/291; allocations wrong 82/591; account-days with a wrong balance 9,782/75,320; accounts with wrong expired points 27/207; redemptions burned twice 48/419 (normal/flaky)
  REFUND_NEW_EXPIRY: redeem decisions wrong 44/38; allocations wrong 2,139/2,731; account-days with a wrong balance 34,810/34,748; accounts with wrong expired points 140/143 (normal/flaky)
  REFUND_REVIVES_EXPIRED: redeem decisions wrong 6/16; allocations wrong 86/102; account-days with a wrong balance 13,010/13,409; accounts with wrong expired points 67/65; days ledger != lots 507/491 (normal/flaky)
  EXPIRE_NOT_IDEMPOTENT: accounts with wrong expired points 0/4; days ledger != lots 0/535 (normal/flaky)
  PENDING_SPENDABLE: redeem decisions wrong 175/270; allocations wrong 243/345; account-days with a wrong balance 184,291/192,783; accounts with wrong expired points 75/94; days ledger != lots 579/729 (normal/flaky)
  RETURN_KEEPS_BONUS: redeem decisions wrong 6/8; allocations wrong 82/88; account-days with a wrong balance 16,111/16,984; accounts with wrong expired points 86/116 (normal/flaky)
caught 10 of 10
```

**Reading the output:**
- **The demo** is the dry run above. The duplicate request on day 130 printed the **same** answer and the balance dropped by 300, not 600. The refund on day 140 put the bonus points back into lot 2, which still dies on day 204, and on day 210 the refund of a redemption from that lot loses its 100 points.
- **Normal world:** 1,120,287 points earned, 92,200 of them cancelled by returns; 5,853 redemptions, of which 3,528 were rejected (members asking for more than they had available); 289,805 points expired, 5,154 lost on refund. **0** on every check.
- **Flaky world:** 1,513 duplicate requests, 80 crashed nights, 102 nights run twice: still **0** everywhere. The unique ledger keys and the stored answers did their job.
- **The bugs:**
  - **Wrong order:** `REDEEM_NEWEST_FIRST` and `REDEEM_BY_EARN_ORDER` spend long-lived points first, so short bonus lots die unused: 482 and 160 members (normal world) end with the wrong expired total.
  - **Wrong timing:** `NO_HOLD` and `PENDING_SPENDABLE` let members spend points that a return could still cancel (358,435 and 184,291 wrong member-days); `PENDING_SPENDABLE` also breaks ledger = lots, because points left a lot the ledger never credited. `EXPIRY_LATE_BY_ONE` is the weak one (above).
  - **Spending twice:** `NO_IDEMPOTENCY` burned 48 redemptions twice in the normal world and 419 in the flaky one, where duplicates are common.
  - **Refunds:** `REFUND_NEW_EXPIRY` (fresh lots with a new year of life) changed 2,139 allocations; `REFUND_REVIVES_EXPIRED` broke ledger = lots on 507 days, because points came back to a lot whose expiry was already in the ledger.
  - **The night job:** `EXPIRE_NOT_IDEMPOTENT` (no unique key on expiry entries) only shows in the flaky world: a crash between the two writes, then the rerun writes the expiry again.
  - **Returns:** `RETURN_KEEPS_BONUS` keeps the bonus points of a returned purchase (86 members' expired totals wrong).

**The independent check, `xcheck.py`:**

```python
# Independent Python re-run of the LoySim worlds from the dumped events (lots as counters, not units).
# Checks every redeem answer, every account's daily balance change list, and every account's expired total.
import sys
from collections import defaultdict
HOLD, BASE, BONUS, DAYS = 14, 365, 90, 730
def camp(d): return 90 <= d < 120 or 400 <= d < 430 or 600 <= d < 615
def run(lines, fifo_by_id=False, revive=False, accounts=800):
    lots = []            # [acct, remaining, credit, expiry, purchase, state]  state: 'p' pending, 'c' credited, 'x' cancelled, 'e' expired
    by_acct = defaultdict(list); by_purchase = defaultdict(list); by_day = defaultdict(list)
    bal = defaultdict(int); expired = defaultdict(int); answers = {}; taken = {}; refunded = set()
    out_ans = []; hist = defaultdict(list)
    evs = defaultdict(list)
    for p in lines: evs[int(p[2])].append(p)
    for d in range(DAYS):
        for i in by_day.get(d, []):
            L = lots[i]
            if L[2] == d and L[5] == 'p': L[5] = 'c'; bal[L[0]] += L[1]
        for i in by_day.get(d, []):
            L = lots[i]
            if L[3] == d and L[5] == 'c': L[5] = 'e'; bal[L[0]] -= L[1]; expired[L[0]] += L[1]
        for p in evs.get(d, []):
            if p[1] == 'R':
                acct, rid, amt = int(p[3]), int(p[4]), int(p[5]); key = (acct, rid)
                if key in answers: out_ans.append(answers[key]); continue
                if bal[acct] < amt: ans = 'rejected'; taken[key] = []
                else:
                    c = [i for i in by_acct[acct] if lots[i][5] == 'c' and lots[i][1] > 0]
                    c.sort(key=(lambda i: i) if fifo_by_id else (lambda i: (lots[i][3], i)))
                    need = amt; al = []
                    for i in c:
                        if need == 0: break
                        t = min(need, lots[i][1]); lots[i][1] -= t; need -= t; al.append((i, t))
                    bal[acct] -= amt; taken[key] = al
                    ans = 'ok' + ''.join(f',{i}x{t}' for i, t in al)
                answers[key] = ans; out_ans.append(ans)
            else:
                typ, acct, pid, amt, ref = int(p[3]), int(p[4]), int(p[5]), int(p[6]), int(p[7])
                if typ == 0:
                    pts = amt // 100
                    if pts == 0: continue
                    for bonus in ([False, True] if camp(d) else [False]):
                        i = len(lots); cd = d + HOLD; ex = cd + (BONUS if bonus else BASE)
                        lots.append([acct, pts, cd, ex, pid, 'p']); by_acct[acct].append(i); by_purchase[pid].append(i)
                        by_day[cd].append(i); by_day[ex].append(i)
                elif typ == 1:
                    for i in by_purchase[ref]:
                        if lots[i][5] == 'p': lots[i][5] = 'x'
                elif typ == 3:
                    key = (acct, ref)
                    if not taken.get(key) or key in refunded: continue
                    refunded.add(key)
                    for i, t in taken[key]:
                        if lots[i][5] == 'e' and not revive: expired[acct] += t
                        else:
                            if lots[i][5] == 'e': lots[i][5] = 'c'; expired[acct] -= lots[i][1]; bal[acct] += lots[i][1]
                            lots[i][1] += t; bal[acct] += t
        for a in range(accounts):
            h = hist[a]
            if not h or h[-1][1] != bal[a]: h.append((d, bal[a]))
    return out_ans, hist, expired
dump = [l.split() for l in open(sys.argv[1])]
for w in ('normal', 'flaky'):
    ev = [p for p in dump if p[0] == w and p[1] in 'ER']
    javaR = [p[6] for p in dump if p[0] == w and p[1] == 'R']
    javaB = {int(p[2]): p[3:] for p in dump if p[0] == w and p[1] == 'B'}
    javaX = {int(p[2]): int(p[3]) for p in dump if p[0] == w and p[1] == 'X'}
    ans, hist, exp = run(ev)
    dA = sum(a != b for a, b in zip(ans, javaR)) + abs(len(ans) - len(javaR))
    dB = dX = 0
    for a in javaB:
        mine = [f'{d}:{b}' for d, b in hist[a]]
        if mine != javaB[a]: dB += 1
        if exp.get(a, 0) != javaX[a]: dX += 1
    ok = sum(a.startswith('ok') for a in ans)
    ans2, _, _ = run(ev, fifo_by_id=True); ans3, h3, e3 = run(ev, revive=True)
    s2 = sum(a != b for a, b in zip(ans, ans2)); s3 = sum(exp.get(a, 0) != e3.get(a, 0) for a in javaX)
    print(f'{w}: {len(ev):,} events, {len(ans):,} redeem answers ({ok:,} ok), {len(javaB)} accounts; differences vs Java: answers {dA}, balance histories {dB}, expired totals {dX}')
    print(f'  sensitivity: redeeming by lot id instead of soonest expiry changes {s2:,} answers; reviving expired lots on refund changes {s3:,} expired totals')
```

Output on the dump of the same run:

```text
normal: 22,439 events, 6,006 redeem answers (2,388 ok), 800 accounts; differences vs Java: answers 0, balance histories 0, expired totals 0
  sensitivity: redeeming by lot id instead of soonest expiry changes 727 answers; reviving expired lots on refund changes 65 expired totals
flaky: 24,272 events, 7,572 redeem answers (3,079 ok), 800 accounts; differences vs Java: answers 0, balance histories 0, expired totals 0
  sensitivity: redeeming by lot id instead of soonest expiry changes 946 answers; reviving expired lots on refund changes 64 expired totals
```

- Every redemption answer, every member's balance history and every expired total agree with the Python replay, in both worlds.
- The two "sensitivity" lines rerun the Python with a wrong rule: spending by lot id instead of by expiry changes 727 and 946 answers; reviving expired lots on refund changes 65 and 64 members' expired totals. So the check would notice either mistake.

## 10. Deep dive: why lots, and why soonest-expiry first
- **One number can't expire correctly.** If the balance were just `390`, which of those points die on day 204? You'd need to know when each point was earned and whether it was already spent. Lots keep exactly that: points left, credit day, expiry day.
- **Spend soonest-expiring first:** it's the order that loses the member the fewest points. Spending the newest first (`REDEEM_NEWEST_FIRST`) lets bonus points die while older ones get spent; spending by earn order (`REDEEM_BY_EARN_ORDER`) is close but wrong whenever a later short-lived bonus lot expires before an older base lot.
- **The allocation is the receipt:** store which lot gave how many points. The refund needs it, support needs it ("why did my points expire?"), and finance needs it to know whose liability ended.
- **Refunds into the same lots:** a refund undoes a redemption; it shouldn't give the points a new life. Otherwise a member could redeem and refund just before expiry to keep points forever (`REFUND_NEW_EXPIRY`). Points whose lot already expired are gone (that's this programme's rule; some programmes give a short grace instead, which is a product choice).
- **Expire at night, or at read time?** You could compute "available" by ignoring lots past their expiry, with no job at all. But the ledger, the emails and the finance report all need an **event** when points expire, so a job still writes it; the read-time filter is a good safety net if the job is late.

## 11. Deep dive: finding tonight's lots, timed
Two ways to expire 30 nights of lots out of 2,000,000: scan every lot each night, or keep a bucket of lot ids per expiry day (in a database: an index on `expiry_day`):

```java
import java.util.*;
// Nightly expiry: scan every live lot, or read only the lots in tonight's day bucket. Same answers, very different work.
public class LoyBench {
    public static void main(String[] args) {
        int N = 2_000_000, NIGHTS = 30; Random r = new Random(11903);
        int[] expiry = new int[N], remaining = new int[N]; boolean[] expired = new boolean[N];
        for (int i = 0; i < N; i++) { expiry[i] = 365 + r.nextInt(365); remaining[i] = r.nextInt(3) == 0 ? 0 : 1 + r.nextInt(500); }
        // the day-bucket index: for each day, the lot ids that expire that night (built once, as lots are created)
        int[] count = new int[730 + 1]; for (int e : expiry) count[e]++;
        int[][] bucket = new int[731][]; for (int d = 0; d <= 730; d++) bucket[d] = new int[count[d]];
        int[] fill = new int[731]; for (int i = 0; i < N; i++) bucket[expiry[i]][fill[expiry[i]]++] = i;
        for (int round = 0; round < 3; round++) {                // round 0 and 1 warm up the JIT; round 2 is the one we report
            Arrays.fill(expired, false); long scanPts = 0, scanRows = 0, t0 = System.nanoTime();
            for (int d = 400; d < 400 + NIGHTS; d++) for (int i = 0; i < N; i++) { scanRows++; if (!expired[i] && expiry[i] == d) { expired[i] = true; scanPts += remaining[i]; } }
            long scanNs = System.nanoTime() - t0;
            Arrays.fill(expired, false); long idxPts = 0, idxRows = 0; t0 = System.nanoTime();
            for (int d = 400; d < 400 + NIGHTS; d++) for (int i : bucket[d]) { idxRows++; if (!expired[i]) { expired[i] = true; idxPts += remaining[i]; } }
            long idxNs = System.nanoTime() - t0;
            if (round == 2) {
                System.out.printf("%,d lots, %d nights (days 400-429)%n", N, NIGHTS);
                System.out.printf("scan all lots:  rows read %,d, points expired %,d%n", scanRows, scanPts);
                System.out.printf("day buckets:    rows read %,d, points expired %,d%n", idxRows, idxPts);
                System.out.printf("same points: %b; rows read ratio %,dx%n", scanPts == idxPts, scanRows / idxRows);
                System.out.printf("TIME scan %d us per night, buckets %d us per night, ratio %.0fx%n", scanNs / NIGHTS / 1000, idxNs / NIGHTS / 1000, (double) scanNs / idxNs);
            }
        }
    }
}
```

Real output (JDK 21):

```text
2,000,000 lots, 30 nights (days 400-429)
scan all lots:  rows read 60,000,000, points expired 27,412,919
day buckets:    rows read 164,325, points expired 27,412,919
same points: true; rows read ratio 365x
TIME scan 4484 us per night, buckets 69 us per night, ratio 65x
```

**Reading the output:**
- **The same points either way** (27,412,919), but the scan reads **365×** more rows (60,000,000 against 164,325), because each night only 1/365 of the lots is due.
- **Time:** the scan took 3,696–4,484 µs a night, the buckets 42–69 µs: 65–87× faster (ranges over 7 runs). In memory, scanning a plain array is so fast that it isn't 365× slower; in a database, where each row read costs far more, the gap is closer to the rows ratio.
- **This differs from Day 118**, where scanning an `int[]` beat a `TreeMap` index: there the index boxed every id; here the buckets are plain `int[]` arrays built once, so the index wins even in memory. Measure the structure you'll actually use.
- **In a real database:** a partial index `WHERE state = 'credited'` on `expiry_day` keeps the index small, and the job reads `WHERE expiry_day = today`.

## 12. Deep dive: a nightly job that can crash and rerun
- **Small steps, each safe:** for each lot, one ledger write and one lot update. A crash can happen between any two.
- **The ledger key makes the write idempotent:** `lot:EXPIRE` can exist once. If the job crashed after the ledger write, the rerun's write is refused, and the lot update finishes the step. Without the unique key (`EXPIRE_NOT_IDEMPOTENT`) the rerun writes the expiry twice and the ledger no longer matches the lots (535 days in the flaky world).
- **Even better, one transaction per lot:** write the ledger row and update the lot together. Then a crash leaves either both or neither. The unique key is still worth having for reruns and for a second scheduler.
- **Order inside a night:** credit first, then expire. A lot can't be credited and expire on the same day here, but the order still matters for "expire only credited lots": a pending lot that is never credited (cancelled) must not "expire" points it never had.
- **Run it twice:** the second run finds nothing to do (lots already credited and expired). The sim does this on 15% of nights in the flaky world.
- **Late job:** if the job hasn't run by morning, reads should still not offer expired points (the read-time filter from section 10).

## 13. Failures
| Failure | What happens | What saves you |
|---|---|---|
| Checkout retries a redemption | spent twice | the client's idempotency key; the stored answer is returned |
| Two checkouts for one member at once | both spend the same points | lock the member's row (or a version check) for the redemption |
| The nightly job crashes | some lots done, some not | rerun; unique ledger keys; skip lots already done |
| The job runs twice | double credit or expiry | the same keys; state checks on each lot |
| The job doesn't run one night | expired points still offered | read-time filter on `expiry_day`; alert on a missing run |
| A refund arrives after expiry | points revived or doubled | allocation by lot; lost points recorded as `REFUND_EXPIRED` |
| A return arrives after credit | points can't be cancelled | the 14-day hold; after it, the shop's policy (from memory: some programmes claw points back, even into a negative balance) |
| The cached balance drifts | wrong number in the app | rebuild from lots; a daily ledger = lots = cache check |
| Clock or time zone mix-ups | points expire a day early or late | store days, decide one zone for "the night" (here IST) |

## 14. Java built-ins used today, explained
| API | What it does here |
|---|---|
| `record Ev(...)`, `record Entry(...)` | small immutable events and ledger entries |
| `Comparator.comparingInt(...).thenComparingInt(...)` | the redemption order `(expiry, lot id)`, and sorting events by day, type, member |
| `Comparator.reversed()` | the planted "newest first" bug |
| `HashSet.add` returning `false` | a unique key already seen: the ledger refuses the write |
| `HashMap.computeIfAbsent(k, f).add(x)` | lists of lots per member, per purchase, per due day |
| `HashMap.merge(k, v, Long::sum)` | adding up expired points per member |
| `Iterator.remove()` | the truth dropping expired points while walking the list |
| `List.removeAll` | the truth removing the spent points |
| `int[][]` buckets | the bench's day index: one plain array of lot ids per day |
| `System.nanoTime()` | timing the bench (warm-up rounds first) |
| `Random(seed)` | the same members, events, crashes and reruns every run |

## 15. Common mistakes
1. **Storing points as one balance number:** you can't tell which points expire.
2. **Spending the newest points first,** or in earn order, so short bonus points die unused.
3. **Crediting points at purchase,** before the return window ends.
4. **Letting pending points be spent.**
5. **No idempotency key on redemptions:** a retry spends twice.
6. **Refunding as fresh points** with a new expiry.
7. **Reviving points whose lot already expired.**
8. **An expiry job without unique keys,** or one that can't be rerun.
9. **Keeping the bonus points of a returned purchase.**
10. **Off-by-one expiry days** ("365 days" from purchase or from credit, and is the expiry day itself still usable?). Decide and write it down; here points die at the start of their expiry day.
11. **Scanning every lot every night** in a big table.

## 16. Every-corner checklist
- [ ] Lots with credit day and expiry day; state pending / credited / cancelled / expired.
- [ ] Hold for the return window; returns cancel pending base and bonus lots.
- [ ] Redeem in `(expiry, id)` order; all or nothing; member locked.
- [ ] Idempotency key per redemption, answer stored, kept as long as refunds can come.
- [ ] Allocation stored; refunds into the same lots; lost points recorded.
- [ ] Nightly credit then expire; unique ledger keys; safe to crash and rerun.
- [ ] Read-time filter on expiry as a safety net.
- [ ] Ledger sum = lots = cached balance, checked daily.
- [ ] Day-bucket index for the job; partition by member.
- [ ] "Points expiring soon" emails from the outbox.

## 17. Interview questions with answers
1. **How do you store a points balance that expires?** As lots: each earning makes a lot with points left, a credit day and an expiry day. The balance is the sum of live lots; a ledger records every change.
2. **Which points are spent first?** The ones that expire soonest (then the lower lot id). It's the order that wastes the fewest points for the member.
3. **How do you stop a double redemption?** The client sends a key per order; the server stores the answer under it and returns the same answer to repeats. Plus a lock on the member so two different orders can't both spend the same points.
4. **An order paid with points is refunded. What happens?** The points go back into the same lots they came from (the stored allocation), keeping their old expiry; points from a lot that already expired are lost (or, by product choice, given a short grace).
5. **How does expiry work for 3 billion lots?** A nightly job per partition reads only the lots in tonight's day bucket (an index on `expiry_day`), writes an expiry ledger entry and marks each lot; a read-time filter covers a late job.
6. **The expiry job crashed halfway. Now what?** Rerun it. Each lot's expiry entry has a unique key, so nothing is written twice; lots already done are skipped.
7. **Why a 14-day hold?** So a returned purchase can cancel its points before anyone spends them; otherwise you'd have to claw back points that are gone.
8. **How would you show "points expiring soon"?** Sum the live lots with an expiry in the next 30 days; email from the outbox a week before.
9. **What's the ledger for, if the lots already have the numbers?** Audit and recovery: every change with its reason, append-only. Ledger sum = lots is a daily invariant; finance reads it for the liability.
10. **How would you test this?** A simulation with crashes, reruns and duplicate requests, checked every day against a truth that tracks every single point, plus planted bugs that must each fail a check.

## 18. Scenario-based questions
1. **"Members complain their bonus points expired while their old points were spent."** The redemption order is by earn date (or newest first); switch to soonest-expiry first, and consider restoring the lost points.
2. **"Finance says the ledger is 2 million points off from the lots table."** Look for expiry or credit entries written twice (a rerun without unique keys), or refunds into lots that had already expired.
3. **"A member redeemed and refunded every month to keep points from ever expiring."** Refunds made fresh lots; refund into the original lots instead.
4. **"Points disappeared at 9 pm instead of midnight."** The job used UTC while members think in IST; decide the zone and use days, not timestamps.
5. **"The expiry job now takes 5 hours."** It scans the whole lots table; add a day-bucket index (partial, credited only), partition by member, and run the partitions in parallel.
6. **"A member was charged 600 points for a 300-point order."** No idempotency key on the redemption, or the key was made by the server per request; make the checkout send one key per order.

## 19. Practice tasks and quick revision
**Practice:** [Day 119 practice problems](day-119-practice-problems.md): 3 estimates, 3 design questions with model answers, and 6 Java problems.

**Tasks:**
1. Add "points expiring in the next 30 days" to `LoySim` and check it against the truth every day.
2. Add a 30-day grace for refunds into expired lots, and a check that no point lives longer than expiry + 30 days.
3. Add tiers: members with 10,000 points earned in a year get 1.5× points; what new lot rules do you need?

**Quick revision:**
- Balance = lots (points left, credit day, expiry day) + an append-only ledger.
- Pending for the return window; returns cancel pending lots (bonus too).
- Redeem soonest-expiry first; store the allocation; key per redemption, answer stored.
- Refund into the same lots; expired lots lose their points.
- Night: credit, then expire; unique keys; safe to rerun; day-bucket index.
- Ledger = lots, every day.
