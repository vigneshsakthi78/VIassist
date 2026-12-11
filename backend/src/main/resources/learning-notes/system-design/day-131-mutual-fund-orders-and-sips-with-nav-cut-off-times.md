# System Design Day 131: Mutual Fund Orders and SIPs With NAV Cut-Off Times: the 15:00 Cut-Off, Order Time vs Money Time, Business-Day Calendars, Units Cut to 3 Decimals, Stamp Duty, SIP Debits That Bounce, T+2 Redemptions, the Night's Allotment Run, and Why Late Trading Steals From Everyone Else (like a fund platform and its registrar)

**Goal:**
- Design the system end to end. An investor buys or sells units of a **mutual fund** (a pool of many people's money invested together) through an app, or sets up a **SIP** (systematic investment plan: the same amount debited from their bank every month). Each business evening the fund publishes one price per unit, the **NAV**. The system decides **which day's NAV** each order gets, collects money, gives out units to 3 decimals, pays redemptions a few business days later, and runs all of this for crores of orders before the night is over.
- Understand the core idea in three parts:
  - **One price a day, decided after the market closes:** everyone who gets "Tuesday's NAV" pays the same price, so the only question for an order is *which day*. A **cut-off time** (15:00 in the lab) answers it: before it, today; after it, the next business day.
  - **Order time and money time are both clocks:** under the strict rule, a purchase gets the NAV of the first business day on which **both** the order and the money are in before the cut-off. A SIP debited on Monday whose money lands on Tuesday gets Tuesday's NAV.
  - **The cut-off protects the other investors:** a "late trader" who hears good news after 15:30 and still gets today's NAV takes a sure profit out of everyone else's pocket. In the lab, 50 such traders took **₹1.48 crore** under a sloppy rule and lost money under the strict one.
- Know the trade-offs, measured in the lab: strict (order and money) vs order-time only vs sloppy (calendar day, no cut-off).
- Know the numbers:
  - Estimates (assumptions, from memory): about **9 crore** live SIPs, **43 lakh** instalments a business day on average and up to **2.25 crore** on the busiest date; with 25 lakh other orders that is **250 lakh** orders for one NAV, allotted in a 2-hour night window at about **3,500 a second**; a cut-off rush of **250 orders a second**; about **4 GB** of orders a day.
  - In the lab (one fund, 2026, 251 business days, 20,000 monthly SIPs, 30,000 lump-sum buys, 8,000 redemptions, 50 timers): **229,359** SIP debits, **8,692** bounces and **386** SIPs cancelled after 3 bounces in a row, the same under every rule. The order-time rule gave **231,214** orders (all SIPs) units **before their money arrived**. The sloppy rule moved **₹1.68 crore** from the other investors, **₹1.48 crore** of it to the timers; the strict rule moved **₹26,524** (money that arrived between 15:00 and 15:30).
- Ready for: "Design a mutual fund investment platform", "How do you decide which NAV an order gets?", "How do SIPs work behind the scenes?", "Why do cut-off times exist?", "How do you allot units to crores of orders in one night?".

**How this was verified, honestly:**
- All programs ran on JDK 21 (21.0.13.1) on Linux on 9 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share.
- **No real fund, NAV or exchange data was used.** The rules are **my own lab rules**, a simplification of how Indian mutual fund orders work as I remember it (from memory, not checked against SEBI circulars or any fund's documents, and not advice): a 15:00 cut-off where 15:00 exactly is already late; a purchase gets the NAV of the first business day on which both the order and the money are in before the cut-off; a redemption uses the order time only; closed days (weekends and a **made-up** list of 12 holidays) roll forward; stamp duty of 0.005% on purchases, rounded down to a paisa; units cut to 3 decimals; redemption money paid 2 business days after the NAV day; a SIP debit on its date (or the next business day) at 09:00, its money realised the next business day at 10:00; a SIP is cancelled after 3 bounces in a row. The NAV is a random walk (a seeded random move each business day, at most ±4%), not a real fund. The estimates' inputs are assumptions, stated in the program.
- `SipEst` and `SipSim` print the same output every run: the same md5 on 6 runs (`06e31500` and `e6902d92`). The pasted outputs are a 7th run.
- **The simulation (`SipSim`), with its checks:** a tiny world (one week, one SIP, six orders, every order printed under each rule) and a full year (271,959 orders) under 3 rules on the same orders.
  - **An independent ledger** has its own calendar (a `TreeSet` of open days built a different way), recomputes the NAVs itself, and checks every logged order: it was placed as generated, exactly once; its NAV day follows the rule; stamp duty, units and payout are exact cuts; redemption money is paid 2 business days later; SIP debits fall on the SIP date or the next business day; a bounce buys nothing and the third in a row cancels; nothing happens after a cancellation; the timers trade exactly on the nights before a rise of 0.8% or more; every metric equals the ledger's own.
  - **0 failed checks** in 6,348,807 for the 3 rules and the tiny world. **10 planted bugs** must each fail a check, and all 10 do.
- **An independent check:** `xcheck.py` reads the dumped year (the random moves, the SIPs and the orders) and re-runs all 3 rules in plain Python (`datetime` and `bisect` on a list of open days). It compares every order's NAV day, units or payout and payment day, and the whole metrics row: **0 of 815,877 orders differ, 0 of 3 rows differ**. A test of the test changes 100 random orders' units by one milli-unit in a copy: it reports exactly 100.
- **What I changed after a run, disclosed:**
  - `SipEst` crashed on its first run: I wrote `%,.0e` and Java's formatter refuses the `,` flag with `e` (`FormatFlagsConversionMismatchException`). I changed it to `%.1e`; no number changed.
  - `SipSim`, the ledger, `xcheck.py` and the 10 planted bugs all agreed on their first run; nothing else was changed.

---

## 1. The problem
Lakhs of people put money into the same fund every day, through apps, banks and SIPs. Each wants units at a fair price; each who sells wants money back. The fund can only value its holdings once a day, after the stock market closes, so it publishes one NAV per business day. The system must decide, for every order, which day's NAV it gets, collect the money (UPI, net banking, monthly auto-debits that sometimes bounce), give out exact units, pay sellers on time, and finish the night's allotment before the next morning, without ever letting someone choose a price they already know is stale.

**Real-life analogy:** a vegetable wholesale market that fixes one price per sack each evening, after the day's trucks are counted. Orders handed in before 3 PM get today's price; later ones get tomorrow's. If the clerk let a friend order at today's price at 8 PM, after everyone has heard tomorrow's prices are going up, the friend would make money that comes out of the other traders' share.

## 2. Key definitions
- **Mutual fund:** a pool of money from many investors, invested together by a fund house. **Unit:** one share of the pool. **Folio:** one investor's account with a fund house.
- **NAV (net asset value):** the value of one unit = (what the fund owns − what it owes) / units outstanding, computed once per business day after the market closes. Kept here to 4 decimals of a rupee.
- **Cut-off time:** the time that decides whether an order gets today's or the next business day's NAV (15:00 in the lab).
- **Business day:** a day the market and the fund are open; weekends and holidays are **closed days**.
- **Purchase / redemption:** buying units with money / selling units for money. **Lump sum:** a one-off purchase.
- **SIP (systematic investment plan):** a fixed amount bought on a fixed date every month, collected by an **auto-debit** from the investor's bank. **Mandate:** the investor's standing permission for those debits (in India, through **NACH**, the bank's bulk auto-debit system, as I remember it).
- **Realised money:** money that has actually arrived in the fund's bank account, not just promised. **Bounce:** a debit that fails (not enough balance).
- **Stamp duty:** a small government charge on purchases (0.005% in the lab, from memory).
- **Allotment:** turning an order into units at its NAV. **RTA (registrar and transfer agent):** the company that keeps the unit records for fund houses.
- **Late trading:** placing an order after the cut-off and still getting today's price. **Dilution / transfer:** the value moved from the other investors to a trader who got an unfair price.
- **T+2:** two business days after the trade (here, after the NAV day).

## 3. Step 1: requirements
**Functional:**
- Accept purchases, redemptions and SIP registrations from apps, distributors and banks; give each order a server time stamp at receipt.
- Decide each order's **NAV day** by the cut-off rule and the money's realisation time; keep the rule per scheme and per date as data.
- Run SIPs: on each SIP date (rolled to a business day) send the debits, process the bank's results, count bounces, cancel after 3 in a row, and notify investors.
- After NAVs are published, allot units for every order of that NAV day (to 3 decimals, after stamp duty), update folios, and send confirmations.
- Pay redemptions to the investor's registered bank account 2 business days after the NAV day; compute capital gains first-in-first-out.
- Statements, a holiday calendar, audits and regulatory reports.

**Non-functional:**
- **Exact money:** integers in paise and milli-units; every rupee accounted for; no floating point.
- **Fair time:** the server's synchronised clock decides the cut-off, and the time stamp can never be edited.
- **The night deadline:** all of a day's orders allotted within a few hours of the NAV, even on the busiest SIP date.
- **Idempotent:** a retried order or a bank file processed twice never makes double units or double debits.
- **Auditable:** every order, time stamp and NAV kept for years (8 years assumed).

## 4. Step 2: estimates
```java
public class SipEst {   // back-of-envelope numbers for a mutual fund order and SIP platform in India (all inputs are assumptions, stated; from memory, not official figures)
    public static void main(String[] a) {
        double sips = 9e7, bizDays = 21, peakShare = 0.25;     // 9 crore live SIPs, debits bunched on a few popular dates
        System.out.printf("SIP instalments: %,.1f crore a month = %,.0f lakh a business day on average; if %.0f%% fall on the busiest date, %,.1f lakh that day%n", sips / 1e7, sips / bizDays / 1e5, peakShare * 100, sips * peakShare / 1e5);
        double avgSip = 2_900; System.out.printf("SIP money: %,.1f crore x Rs %,.0f = Rs %,.0f crore a month%n", sips / 1e7, avgSip, sips * avgSip / 1e7);
        double lump = 15e5, redeem = 10e5; System.out.printf("other orders: %,.0f lakh buys + %,.0f lakh redemptions a day; with the peak SIP date that is %,.1f lakh orders for one NAV%n", lump / 1e5, redeem / 1e5, (sips * peakShare + lump + redeem) / 1e5);
        double navHour = 21, deadline = 23, hours = deadline - navHour, orders = sips * peakShare + lump + redeem;
        System.out.printf("allotment window: NAV known about %02.0f:00, units due the same night by %02.0f:00 -> %.0f hours for %,.1f lakh orders = %,.0f allotments a second%n", navHour, deadline, hours, orders / 1e5, orders / (hours * 3600));
        double cutoffRush = 0.30, rushMinutes = 30; System.out.printf("cut-off rush: if %.0f%% of %,.0f lakh lump-sum buys come in the last %.0f minutes before 15:00, %,.0f orders a second%n", cutoffRush * 100, lump / 1e5, rushMinutes, lump * cutoffRush / (rushMinutes * 60));
        double bytesOrder = 600, years = 8; System.out.printf("storage: %,.1f lakh orders a day x %.0f bytes = %.1f GB a day, %.1f TB over the %.0f years records must be kept%n", (sips / bizDays + lump + redeem) / 1e5, bytesOrder, (sips / bizDays + lump + redeem) * bytesOrder / 1e9, (sips / bizDays + lump + redeem) * bytesOrder * 250 * years / 1e12, years);
        double units = 1e9, decimals = 1e3; System.out.printf("units kept to 3 decimals: a fund of %,.0f crore units needs %.1e milli-units -> a long (max 9.2e18) is plenty; a double is exact only to 2^53 = 9.0e15%n", units / 1e7, units * decimals);
        double stampRate = 0.00005; System.out.printf("stamp duty 0.005%% on Rs %,.0f crore of SIP buys = Rs %,.1f crore a month%n", sips * avgSip / 1e7, sips * avgSip * stampRate / 1e7);
        double timerGain = 0.008, timerMoney = 1e9; System.out.printf("why cut-offs exist: a late trader who knows tonight that tomorrow rises %.1f%% and still gets today's NAV makes Rs %,.0f lakh on Rs %,.0f crore, taken from the other holders%n", timerGain * 100, timerMoney * timerGain / 1e5, timerMoney / 1e7);
    }
}
```

Real output (JDK 21):

```text
SIP instalments: 9.0 crore a month = 43 lakh a business day on average; if 25% fall on the busiest date, 225.0 lakh that day
SIP money: 9.0 crore x Rs 2,900 = Rs 26,100 crore a month
other orders: 15 lakh buys + 10 lakh redemptions a day; with the peak SIP date that is 250.0 lakh orders for one NAV
allotment window: NAV known about 21:00, units due the same night by 23:00 -> 2 hours for 250.0 lakh orders = 3,472 allotments a second
cut-off rush: if 30% of 15 lakh lump-sum buys come in the last 30 minutes before 15:00, 250 orders a second
storage: 67.9 lakh orders a day x 600 bytes = 4.1 GB a day, 8.1 TB over the 8 years records must be kept
units kept to 3 decimals: a fund of 100 crore units needs 1.0e+12 milli-units -> a long (max 9.2e18) is plenty; a double is exact only to 2^53 = 9.0e15
stamp duty 0.005% on Rs 26,100 crore of SIP buys = Rs 1.3 crore a month
why cut-offs exist: a late trader who knows tonight that tomorrow rises 0.8% and still gets today's NAV makes Rs 80 lakh on Rs 100 crore, taken from the other holders
```

**What the numbers say:**
- The daytime load is small (hundreds of orders a second, even in the cut-off rush). The hard load is the **night batch**: crores of allotments in a fixed window after the NAV is known, on the few popular SIP dates.
- SIP dates bunch (many people pick the 1st, 5th, 10th...), so plan for the busiest date, not the average.
- Units need exact whole-number arithmetic: 3 decimals of a unit are milli-units in a `long`.

## 5. Step 3: the API
- `POST /orders {folio, scheme, type: BUY|SELL, amount | units, paymentRef, idempotencyKey}` → `{orderId, receivedAt, expectedNavDay, status}`. `receivedAt` is the server's time; `expectedNavDay` is a promise only once the money is realised.
- `POST /sips {folio, scheme, amount, dayOfMonth, mandateId}` → `{sipId, nextDebit}`; `DELETE /sips/{id}`.
- `POST /payments/callback {paymentRef, realisedAt, status}` (from the payment gateway; idempotent on `paymentRef`).
- `POST /nach/results` (the bank's debit results file for a SIP date).
- `POST /navs {scheme, navDay, nav}` (from the fund's valuation) → starts the allotment run for that scheme and day.
- `GET /folios/{id}` → holdings in units, lots, value at the latest NAV; `GET /orders/{id}` → status, NAV day, units, payment day.

## 6. Step 4: the data model
- `scheme(id, name, cutoff_rule_id)`, `cutoff_rule(id, valid_from, cutoff_time, uses_money_time)`, `calendar(day, open)`.
- `order(id, folio, scheme, type, amount_paise | milli_units, received_at, money_realised_at, nav_day, status, idempotency_key UNIQUE)`.
- `sip(id, folio, scheme, amount_paise, day_of_month, mandate_id, bounces_in_a_row, status)`; `sip_instalment(sip_id, month, debit_day, result)` with `UNIQUE(sip_id, month)` so a month is never debited twice.
- `nav(scheme, nav_day, nav_1e4)` with `UNIQUE(scheme, nav_day)`.
- `allotment(order_id UNIQUE, nav_day, nav, stamp_paise, milli_units)`; `lot(folio, scheme, nav_day, milli_units_left, cost_nav)` for first-in-first-out.
- `payout(order_id UNIQUE, amount_paise, pay_day, bank_ref, status)`.
- Partition orders and allotments by (scheme, nav_day): the night run for one scheme reads one partition.

## 7. Step 5: the high-level design
1. **Order service:** validates, stamps `received_at` from a synchronised clock, stores the order with its idempotency key, and asks the **payment service** for money (UPI or net banking redirect).
2. **Payment service:** receives gateway callbacks (`realised_at`), matches them to orders, and handles late or missing callbacks by polling the gateway.
3. **SIP scheduler:** each business morning, finds SIP instalments due (including those whose date fell on the previous closed days), writes `sip_instalment` rows (unique per month), and sends one debit file to the bank network; later it ingests the results file, marks paid or bounced, updates `bounces_in_a_row`, cancels at 3.
4. **NAV-day assigner:** once both times are known, computes `nav_day` from the calendar and the scheme's cut-off rule (Section 8). Orders whose money isn't in yet stay "awaiting money".
5. **Allotment run:** when the fund posts a NAV for (scheme, day), a batch job reads every order of that partition, computes stamp duty and units with integer arithmetic, writes allotments and lots in one transaction per order (or per chunk), and emits confirmations. Workers are split by scheme and folio range; re-running a chunk is safe because `allotment(order_id)` is unique.
6. **Redemption payouts:** redemptions get their NAV the same way; payouts are scheduled for T+2 business days and sent as a bank file; failures are retried and reported.
7. **Notifications, statements, reports:** from the allotment and payout events.

## 8. Deep dive: the rules
**The cut-off, written as a function.** For a time `t` (minutes since day 0): take its calendar day; if its minute of the day is **900 or more** (15:00 or later), move to the next day; then move forward over closed days. That is the first business day whose 15:00 is still ahead of `t`.
- **STRICT (purchases):** `navDay = cutoffDay(max(orderTime, moneyTime))`. Both must be in before the cut-off of that day. **Redemptions** use `cutoffDay(orderTime)`: the units are already in the folio.
- **ORDER_TIME (a weaker rule):** purchases use `cutoffDay(orderTime)` and ignore the money. Units are given before the money has arrived.
- **SLOPPY (wrong, for the lab only):** the order's calendar day (rolled over closed days), no cut-off at all.

**Units.** `stamp = amount × 5 / 100,000` paise (cut); `net = amount − stamp`; `milliUnits = net × 100,000 / nav` (cut), with the NAV in 1/10,000 rupee. **Payout** for a redemption = `milliUnits × nav / 100,000` paise (cut).

**SIPs.** The SIP date in each month, rolled to a business day, is the **debit day**; the order time is 09:00 of that day and the money is realised the next business day at 10:00, so under STRICT a SIP gets the NAV of the day after its debit. A bounce counts one in a row; a paid instalment resets the count; the third bounce in a row cancels the SIP.

**Fairness, measured.** For each order the lab also computes a **fair day**: the first business day whose **market close (15:30)** is still ahead of the money (or of a redemption order), because that is the first close at which the fund could actually invest it or sell for it. The **transfer** of an order = what its units are worth at the fair NAV − what was paid for them (for redemptions: what was paid out − what the units were worth at the fair NAV). A positive total means the other investors lost that much.

## 9. The simulation: a tiny week, a full year, ten planted bugs
```java
import java.io.*; import java.time.*; import java.time.format.DateTimeFormatter; import java.time.temporal.ChronoUnit; import java.util.*;
public class SipSim {   // mutual fund orders and SIPs against a 15:00 cut-off: a tiny traced week, a full year under 3 NAV rules, an independent ledger, planted bugs
    static String BUG = "";                                   // a planted bug's name, or "" for the correct simulation
    static boolean bug(String b) { return BUG.equals(b); }
    static final int DAYS = 400, CUT = 900, CLOSE = 930, TIMERS = 50;   // minutes from midnight: cut-off 15:00, market close 15:30
    static final long TIMER_AMT = 50_000_000L;                // paise: each timer buys Rs 5,00,000
    static final LocalDate D0 = LocalDate.of(2026, 1, 1);     // day 0 = Thursday 1 Jan 2026
    static final String[] HOL = {"2026-01-26", "2026-03-04", "2026-03-31", "2026-04-03", "2026-04-14", "2026-05-01", "2026-08-15", "2026-10-02", "2026-10-20", "2026-11-10", "2026-12-25", "2027-01-26"};   // lab holidays
    record Sip(int id, long amt, int dom, boolean[] bounce) {}          // amount in paise, day of month, which instalments bounce
    record Ord(int id, boolean buy, long t, long f, long q) {}          // t = order minute, f = minute the money arrives, q = paise to invest or milli-units to redeem
    static List<Sip> sips = new ArrayList<>(); static List<Ord> ords = new ArrayList<>(); static boolean timers; static int MONTHS = 12;
    static boolean[] biz = new boolean[DAYS]; static long[] nav = new long[DAYS]; static int[] ret = new int[DAYS], draw = new int[DAYS];   // NAV in 1/10,000 rupee, moves in basis points
    static void market() {
        Set<LocalDate> h = new HashSet<>(); for (String s : HOL) h.add(LocalDate.parse(s));
        Random r = new Random(13110); long v = 250_000;                // NAV starts at Rs 25.0000
        for (int d = 0; d < DAYS; d++) {
            LocalDate x = D0.plusDays(d); biz[d] = x.getDayOfWeek().getValue() <= 5 && (bug("IGNORE_HOLIDAY") || !h.contains(x));
            draw[d] = (int) Math.max(-400, Math.min(400, Math.round(r.nextGaussian() * 90)));   // one draw every calendar day, used only on business days
            ret[d] = biz[d] ? draw[d] : 0; if (biz[d]) v = v * (10_000 + ret[d]) / 10_000; nav[d] = v;
        }
    }
    static int rollDay(int d) { while (!biz[d]) d++; return d; }
    static int byTime(long t, int cut) {                      // the first business day whose cut minute is still ahead of t
        int d = (int) (t / 1440); boolean late = bug("CUTOFF_INCLUSIVE") && cut == CUT ? t % 1440 > cut : t % 1440 >= cut;
        return rollDay(late ? d + 1 : d);
    }
    static int buyDay(int p, long t, long f) { return p == 0 ? byTime(Math.max(t, f), CUT) : p == 1 ? byTime(t, CUT) : rollDay((int) (t / 1440)); }
    static int sellDay(int p, long t) { return p == 2 ? rollDay((int) (t / 1440)) : byTime(t, CUT); }
    static int addBiz(int d, int n) { if (bug("PAYOUT_CALENDAR")) return d + n; while (n > 0) { d++; if (biz[d]) n--; } return d; }
    static List<long[]> log = new ArrayList<>();
    static final String[] COLS = {"buys", "sells", "units issued", "units redeemed", "stamp Rs", "paid out Rs", "NAV day != strict", "units before money", "transfer Rs", "timers' gain Rs", "SIP debits", "bounces", "cancelled"};
    static long[] run(int p) {
        market(); log.clear(); long[] m = new long[13];
        for (Sip s : sips) {
            int bad = 0;
            for (int i = 0; i < MONTHS; i++) {
                int d = (int) ChronoUnit.DAYS.between(D0, LocalDate.of(2026, i + 1, s.dom())); if (!bug("SIP_NO_ROLL")) d = rollDay(d);
                if (s.bounce()[i]) { bad++; m[11]++; boolean cancel = bad >= (bug("CANCEL_AFTER_2") ? 2 : 3); log.add(new long[]{2, s.id(), i, d, cancel ? 2 : 1}); if (cancel) { m[12]++; break; } continue; }
                if (!bug("BOUNCE_NO_RESET")) bad = 0;
                m[10]++; log.add(new long[]{2, s.id(), i, d, 0});
                int e = bug("REALISE_SAME_DAY") ? d : rollDay(d + 1);        // NACH money is realised the next business day at 10:00
                buy(p, 1_000_000 + s.id() * 12 + i, d * 1440L + 540, e * 1440L + 600, s.amt(), 0, m);
            }
        }
        for (Ord o : ords) if (o.buy()) buy(p, o.id(), o.t(), o.f(), o.q(), 0, m); else sell(p, o.id(), o.t(), o.q(), 0, m);
        if (timers) for (int d = 0; d < 365; d++) {
            if (!biz[d]) continue; int e = rollDay(d + 1); if (ret[e] < 80) continue;      // they know tonight that tomorrow rises 0.8% or more
            for (int k = 0; k < TIMERS; k++) {
                long u = buy(p, 2_000_000 + d * 100 + k, d * 1440L + CLOSE, d * 1440L + CLOSE + 1, TIMER_AMT, 1, m);
                m[9] += sell(p, 3_000_000 + d * 100 + k, e * 1440L + CLOSE, u, 1, m) - TIMER_AMT;
            }
        }
        return m;
    }
    static long buy(int p, int id, long t, long f, long amt, int timer, long[] m) {
        int d = buyDay(p, t, f); long stamp = bug("NO_STAMP") ? 0 : amt * 5 / 100_000, net = amt - stamp, nv = nav[bug("NAV_PREV_DAY") ? Math.max(0, d - 1) : d];
        long u = bug("UNITS_ROUND_UP") ? (net * 100_000 + nv - 1) / nv : net * 100_000 / nv;   // milli-units = floor(net / NAV, 3 decimals)
        int fair = byTime(Math.max(t, f), CLOSE);
        m[0]++; m[2] += u; m[4] += stamp; if (d != buyDay(0, t, f)) m[6]++; if (d < byTime(f, CUT)) m[7]++; m[8] += u * nav[fair] - net * 100_000;
        log.add(new long[]{0, id, t, f, amt, d, u, stamp, timer}); return u;
    }
    static long sell(int p, int id, long t, long u, int timer, long[] m) {
        int d = sellDay(p, t); long pay = u * nav[bug("NAV_PREV_DAY") ? Math.max(0, d - 1) : d] / 100_000; int fair = byTime(t, CLOSE);
        m[1]++; m[3] += u; m[5] += pay; if (d != sellDay(0, t)) m[6]++; m[8] += u * (nav[d] - nav[fair]);
        log.add(new long[]{1, id, t, u, d, pay, addBiz(d, 2), timer}); return pay;
    }
    // ---------- the independent ledger: its own calendar (a TreeSet of open days), its own NAVs, its own rules ----------
    static TreeSet<Integer> B = new TreeSet<>(); static long[] LN = new long[DAYS]; static int[] LR = new int[DAYS];
    static long checks, failed; static String firstFail;
    static void ok(boolean c, String what) { checks++; if (!c) { failed++; if (firstFail == null) firstFail = what; } }
    static void ledgerMarket() {
        if (!B.isEmpty()) return; Set<String> h = new HashSet<>(Arrays.asList(HOL)); Random r = new Random(13110); long v = 250_000;
        for (int d = 0; d < DAYS; d++) {
            LocalDate x = D0.plusDays(d); DayOfWeek w = x.getDayOfWeek(); long bp = Math.max(-400, Math.min(400, Math.round(r.nextGaussian() * 90)));
            if (w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY && !h.contains(x.toString())) { B.add(d); LR[d] = (int) bp; v = v * (10_000 + bp) / 10_000; }
            LN[d] = v;
        }
    }
    static int lday(long t, int cut) { int d = (int) Math.floorDiv(t, 1440L); return B.ceiling(t - d * 1440L < cut ? d : d + 1); }
    static void ledger(int p, long[] m) {
        ledgerMarket(); long[] e = new long[13]; Map<Integer, long[]> buys = new HashMap<>(), sells = new HashMap<>(); Map<Long, long[]> sip = new HashMap<>();
        for (long[] x : log) {
            if (x[0] == 0) ok(buys.put((int) x[1], x) == null, "each buy logged once");
            else if (x[0] == 1) ok(sells.put((int) x[1], x) == null, "each sell logged once");
            else ok(sip.put(x[1] * 12 + x[2], x) == null, "each SIP instalment logged once");
        }
        for (Sip s : sips) {
            int run = 0; boolean dead = false;
            for (int i = 0; i < MONTHS; i++) {
                long[] st = sip.remove(s.id() * 12L + i), b = buys.remove(1_000_000 + s.id() * 12 + i);
                if (dead) { ok(st == null && b == null, "nothing after a cancelled SIP"); continue; }
                int dd = B.ceiling((int) ChronoUnit.DAYS.between(D0, LocalDate.of(2026, i + 1, s.dom())));
                ok(st != null && st[3] == dd, "debit on the SIP date, or the next business day");
                if (s.bounce()[i]) { run++; e[11]++; dead = run == 3; if (dead) e[12]++; ok(st != null && st[4] == (dead ? 2 : 1) && b == null, "a bounce buys nothing; the 3rd in a row cancels"); continue; }
                run = 0; e[10]++; ok(st != null && st[4] == 0 && b != null, "a paid debit makes one buy");
                if (b != null) { ok(b[2] == dd * 1440L + 540 && b[3] == B.higher(dd) * 1440L + 600 && b[4] == s.amt() && b[8] == 0, "SIP order 09:00, money T+1 10:00, amount"); checkBuy(p, b, e); }
            }
        }
        for (Ord o : ords) {
            long[] x = o.buy() ? buys.remove(o.id()) : sells.remove(o.id()); ok(x != null, "every order processed"); if (x == null) continue;
            if (o.buy()) { ok(x[2] == o.t() && x[3] == o.f() && x[4] == o.q() && x[8] == 0, "order as placed"); checkBuy(p, x, e); }
            else { ok(x[2] == o.t() && x[3] == o.q() && x[7] == 0, "order as placed"); checkSell(p, x, e); }
        }
        if (timers) for (int d : B) {
            if (d >= 365 || LR[B.higher(d)] < 80) continue; int nx = B.higher(d);
            for (int k = 0; k < TIMERS; k++) {
                long[] b = buys.remove(2_000_000 + d * 100 + k), s = sells.remove(3_000_000 + d * 100 + k); ok(b != null && s != null, "timers trade exactly on the nights before a 0.8% rise"); if (b == null || s == null) continue;
                ok(b[2] == d * 1440L + CLOSE && b[3] == b[2] + 1 && b[4] == TIMER_AMT && b[8] == 1, "timer buy 15:30"); checkBuy(p, b, e);
                ok(s[2] == nx * 1440L + CLOSE && s[3] == b[6] && s[7] == 1, "timer sells all its units the next business day 15:30"); checkSell(p, s, e); e[9] += s[5] - TIMER_AMT;
            }
        }
        ok(buys.isEmpty() && sells.isEmpty() && sip.isEmpty(), "no extra orders");
        for (int i = 0; i < 13; i++) ok(m[i] == e[i], "metric " + COLS[i]);
    }
    static int lbuy(int p, long t, long f) { return p == 0 ? lday(Math.max(t, f), CUT) : p == 1 ? lday(t, CUT) : B.ceiling((int) Math.floorDiv(t, 1440L)); }
    static void checkBuy(int p, long[] b, long[] e) {
        long t = b[2], f = b[3], amt = b[4], u = b[6]; int d = lbuy(p, t, f);
        ok(b[5] == d, "NAV day by the rule"); ok(b[7] == amt / 20_000, "stamp duty 0.005%, rounded down");
        long net = amt - amt / 20_000; ok(u * LN[d] <= net * 100_000 && (u + 1) * LN[d] > net * 100_000, "units = net / NAV, cut to 3 decimals");
        e[0]++; e[2] += u; e[4] += amt / 20_000; if (d != lbuy(0, t, f)) e[6]++; if (d < lday(f, CUT)) e[7]++; e[8] += u * LN[lday(Math.max(t, f), CLOSE)] - net * 100_000;
    }
    static void checkSell(int p, long[] s, long[] e) {
        long t = s[2], u = s[3]; int d = p == 2 ? B.ceiling((int) Math.floorDiv(t, 1440L)) : lday(t, CUT);
        ok(s[4] == d, "redemption NAV day by the rule"); ok(s[5] * 100_000 <= u * LN[d] && (s[5] + 1) * 100_000 > u * LN[d], "payout = units x NAV, cut to paise");
        ok(s[6] == B.higher(B.higher(d)), "money paid 2 business days later");
        e[1]++; e[3] += u; e[5] += s[5]; if (d != lday(t, CUT)) e[6]++; e[8] += u * (LN[d] - LN[lday(t, CLOSE)]);
    }
    // ---------- worlds ----------
    static void fullWorld() {
        sips.clear(); ords.clear(); timers = true; MONTHS = 12; Random r = new Random(13100); long[] A = {500, 1000, 2000, 3000, 5000, 10000};
        for (int i = 0; i < 20_000; i++) {
            long amt = A[r.nextInt(6)] * 100; int dom = 1 + r.nextInt(28); boolean weak = i % 20 == 0; boolean[] b = new boolean[12];
            for (int k = 0; k < 12; k++) b[k] = r.nextInt(100) < (weak ? 40 : 2);
            sips.add(new Sip(i, amt, dom, b));
        }
        for (int i = 0; i < 38_000; i++) {
            boolean buy = i % 19 < 15; int day = r.nextInt(365), k = r.nextInt(100);
            int min = k < 3 ? (buy ? 899 : 900) : k < 63 ? 540 + r.nextInt(480) : r.nextInt(1440); long t = day * 1440L + min;
            if (buy) { long f = r.nextInt(100) < 70 ? t + 1 : t + 20 + r.nextInt(221); ords.add(new Ord(i, true, t, f, (1000 + r.nextInt(99_001)) * 100L)); }
            else ords.add(new Ord(i, false, t, t, 1000 + r.nextInt(500_000)));
        }
    }
    static long at(int day, int hh, int mm) { return day * 1440L + hh * 60 + mm; }
    static void tinyWorld() {
        sips.clear(); ords.clear(); timers = false; MONTHS = 1;
        sips.add(new Sip(0, 100_000, 3, new boolean[12]));                                       // Rs 1,000 SIP on the 3rd (a Saturday)
        ords.add(new Ord(1, true, at(0, 14, 10), at(0, 14, 11), 1_000_000));                      // Thu 14:10, UPI
        ords.add(new Ord(2, true, at(0, 14, 59), at(0, 15, 0), 1_000_000));                       // Thu 14:59, UPI money lands at 15:00 exactly
        ords.add(new Ord(3, true, at(0, 14, 30), at(0, 16, 10), 1_000_000));                      // Thu 14:30, net banking money at 16:10
        ords.add(new Ord(4, true, at(1, 22, 0), at(1, 22, 1), 1_000_000));                        // Fri 22:00, UPI
        ords.add(new Ord(5, false, at(1, 15, 0), at(1, 15, 0), 100_000));                         // Fri 15:00 exactly, redeem 100 units
        ords.add(new Ord(6, true, at(2, 11, 0), at(2, 11, 1), 1_000_000));                        // Sat 11:00, UPI
    }
    static final DateTimeFormatter F = DateTimeFormatter.ofPattern("EEE dd MMM", Locale.ENGLISH);
    static String day(long d) { return D0.plusDays(d).format(F); }
    static String when(long t) { return day(t / 1440) + String.format(" %02d:%02d", t % 1440 / 60, t % 60); }
    static String money(long paise) { return String.format("%s%,d.%02d", paise < 0 ? "-" : "", Math.abs(paise) / 100, Math.abs(paise) % 100); }
    static String row(long[] r) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 13; i++) {
            String v = i == 2 || i == 3 ? String.format("%,.3f", r[i] / 1000.0) : i == 4 || i == 5 || i == 9 ? money(r[i]) : i == 8 ? money(Math.round(r[i] / 100_000.0)) : String.format("%,d", r[i]);
            s.append(i == 0 ? "" : ", ").append(COLS[i]).append(' ').append(v);
        }
        return s.toString();
    }
    static final String[] NAMES = {"STRICT (both order and money before 15:00)", "ORDER_TIME (order before 15:00, money ignored)", "SLOPPY (the order's calendar day, no cut-off)"};
    public static void main(String[] a) throws Exception {
        if (a.length == 2 && a[0].equals("dump")) {
            fullWorld(); market();
            try (PrintWriter w = new PrintWriter(a[1])) {
                for (int d = 0; d < DAYS; d++) w.println("R " + d + " " + draw[d]);
                for (Sip s : sips) { StringBuilder b = new StringBuilder("S " + s.id() + " " + s.amt() + " " + s.dom()); for (boolean x : s.bounce()) b.append(x ? " 1" : " 0"); w.println(b); }
                for (Ord o : ords) w.println("O " + o.id() + " " + (o.buy() ? 1 : 0) + " " + o.t() + " " + o.f() + " " + o.q());
                for (int p = 0; p < 3; p++) { long[] m = run(p); w.println("ROW " + p + " " + Arrays.toString(m)); for (long[] e : log) if (e[0] < 2) w.println("E " + p + " " + e[0] + " " + e[1] + " " + (e[0] == 0 ? e[5] + " " + e[6] : e[4] + " " + e[5] + " " + e[6])); }
            }
            return;
        }
        System.out.println("== Tiny world: Thu 1 Jan to Wed 7 Jan 2026 (Sat 3 and Sun 4 closed), cut-off 15:00, market close 15:30 ==");
        tinyWorld(); market();
        StringBuilder nv = new StringBuilder("  NAV:"); for (int d = 0; d < 7; d++) nv.append(' ').append(day(d).substring(0, 3)).append(' ').append(biz[d] ? String.format("%.4f", nav[d] / 10_000.0) : "closed"); System.out.println(nv);
        long tot = 0, bad = 0;
        for (int p = 0; p < 3; p++) {
            long[] m = run(p); System.out.println("  " + NAMES[p] + ":");
            for (long[] e : log) {
                if (e[0] == 2) System.out.println("    SIP " + e[1] + " debit " + day(e[3]) + (e[4] == 0 ? " paid" : " bounced"));
                else if (e[0] == 0) System.out.printf("    buy %d  order %s, money %s -> NAV of %s, %,.3f units for Rs %s (stamp Rs %s)%n", e[1] > 999_999 ? 0 : e[1], when(e[2]), when(e[3]), day(e[5]), e[6] / 1000.0, money(e[4]), money(e[7]));
                else System.out.printf("    sell %d order %s -> NAV of %s, %,.3f units pay Rs %s on %s%n", e[1], when(e[2]), day(e[4]), e[3] / 1000.0, money(e[5]), day(e[6]));
            }
            checks = 0; failed = 0; firstFail = null; ledger(p, m); tot += checks; bad += failed; System.out.println("    ledger: " + checks + " checks, " + failed + " failed");
        }
        System.out.println("\n== Full year 2026: 20,000 monthly SIPs (1 in 20 with a weak bank balance), 30,000 lump-sum buys, 8,000 redemptions, 50 timers ==");
        fullWorld(); market(); int open = 0, timerDays = 0; for (int d = 0; d < 365; d++) if (biz[d]) { open++; if (ret[rollDay(d + 1)] >= 80) timerDays++; }
        System.out.printf("business days in 2026: %d; NAV %.4f -> %.4f; nights before a rise of 0.8%% or more: %d%n", open, nav[0] / 10_000.0, nav[364] / 10_000.0, timerDays);
        for (int p = 0; p < 3; p++) { long[] m = run(p); checks = 0; failed = 0; firstFail = null; ledger(p, m); tot += checks; bad += failed; System.out.println(NAMES[p] + ":\n  " + row(m)); }
        System.out.printf("ledger over the 3 rules and the tiny world: %,d checks, %d failed%n", tot, bad);
        System.out.println("\n== Planted bugs (each must fail some ledger check) ==");
        String[] bugs = {"CUTOFF_INCLUSIVE", "IGNORE_HOLIDAY", "SIP_NO_ROLL", "UNITS_ROUND_UP", "NO_STAMP", "PAYOUT_CALENDAR", "BOUNCE_NO_RESET", "CANCEL_AFTER_2", "REALISE_SAME_DAY", "NAV_PREV_DAY"}; int caught = 0;
        for (String b : bugs) {
            BUG = b; checks = 0; failed = 0; firstFail = null; for (int p = 0; p < 3; p++) ledger(p, run(p)); if (failed > 0) caught++;
            System.out.printf("%-17s %,9d failed, first: %s%n", b, failed, firstFail);
        }
        BUG = ""; System.out.println("caught " + caught + " of " + bugs.length);
    }
}
```

Real output (JDK 21):

```text
== Tiny world: Thu 1 Jan to Wed 7 Jan 2026 (Sat 3 and Sun 4 closed), cut-off 15:00, market close 15:30 ==
  NAV: Thu 24.9050 Fri 24.6982 Sat closed Sun closed Mon 24.6809 Tue 24.0367 Wed 23.9405
  STRICT (both order and money before 15:00):
    SIP 0 debit Mon 05 Jan paid
    buy 0  order Mon 05 Jan 09:00, money Tue 06 Jan 10:00 -> NAV of Tue 06 Jan, 41.600 units for Rs 1,000.00 (stamp Rs 0.05)
    buy 1  order Thu 01 Jan 14:10, money Thu 01 Jan 14:11 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 2  order Thu 01 Jan 14:59, money Thu 01 Jan 15:00 -> NAV of Fri 02 Jan, 404.867 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 3  order Thu 01 Jan 14:30, money Thu 01 Jan 16:10 -> NAV of Fri 02 Jan, 404.867 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 4  order Fri 02 Jan 22:00, money Fri 02 Jan 22:01 -> NAV of Mon 05 Jan, 405.151 units for Rs 10,000.00 (stamp Rs 0.50)
    sell 5 order Fri 02 Jan 15:00 -> NAV of Mon 05 Jan, 100.000 units pay Rs 2,468.09 on Wed 07 Jan
    buy 6  order Sat 03 Jan 11:00, money Sat 03 Jan 11:01 -> NAV of Mon 05 Jan, 405.151 units for Rs 10,000.00 (stamp Rs 0.50)
    ledger: 58 checks, 0 failed
  ORDER_TIME (order before 15:00, money ignored):
    SIP 0 debit Mon 05 Jan paid
    buy 0  order Mon 05 Jan 09:00, money Tue 06 Jan 10:00 -> NAV of Mon 05 Jan, 40.515 units for Rs 1,000.00 (stamp Rs 0.05)
    buy 1  order Thu 01 Jan 14:10, money Thu 01 Jan 14:11 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 2  order Thu 01 Jan 14:59, money Thu 01 Jan 15:00 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 3  order Thu 01 Jan 14:30, money Thu 01 Jan 16:10 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 4  order Fri 02 Jan 22:00, money Fri 02 Jan 22:01 -> NAV of Mon 05 Jan, 405.151 units for Rs 10,000.00 (stamp Rs 0.50)
    sell 5 order Fri 02 Jan 15:00 -> NAV of Mon 05 Jan, 100.000 units pay Rs 2,468.09 on Wed 07 Jan
    buy 6  order Sat 03 Jan 11:00, money Sat 03 Jan 11:01 -> NAV of Mon 05 Jan, 405.151 units for Rs 10,000.00 (stamp Rs 0.50)
    ledger: 58 checks, 0 failed
  SLOPPY (the order's calendar day, no cut-off):
    SIP 0 debit Mon 05 Jan paid
    buy 0  order Mon 05 Jan 09:00, money Tue 06 Jan 10:00 -> NAV of Mon 05 Jan, 40.515 units for Rs 1,000.00 (stamp Rs 0.05)
    buy 1  order Thu 01 Jan 14:10, money Thu 01 Jan 14:11 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 2  order Thu 01 Jan 14:59, money Thu 01 Jan 15:00 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 3  order Thu 01 Jan 14:30, money Thu 01 Jan 16:10 -> NAV of Thu 01 Jan, 401.505 units for Rs 10,000.00 (stamp Rs 0.50)
    buy 4  order Fri 02 Jan 22:00, money Fri 02 Jan 22:01 -> NAV of Fri 02 Jan, 404.867 units for Rs 10,000.00 (stamp Rs 0.50)
    sell 5 order Fri 02 Jan 15:00 -> NAV of Fri 02 Jan, 100.000 units pay Rs 2,469.82 on Tue 06 Jan
    buy 6  order Sat 03 Jan 11:00, money Sat 03 Jan 11:01 -> NAV of Mon 05 Jan, 405.151 units for Rs 10,000.00 (stamp Rs 0.50)
    ledger: 58 checks, 0 failed

== Full year 2026: 20,000 monthly SIPs (1 in 20 with a weak bank balance), 30,000 lump-sum buys, 8,000 redemptions, 50 timers ==
business days in 2026: 251; NAV 24.9050 -> 20.5341; nights before a rise of 0.8% or more: 46
STRICT (both order and money before 15:00):
  buys 261,659, sells 10,300, units issued 150,410,636.517, units redeemed 51,228,246.346, stamp Rs 173,976.00, paid out Rs 1,192,912,642.45, NAV day != strict 0, units before money 0, transfer Rs 26,524.28, timers' gain Rs -3,027,267.00, SIP debits 229,359, bounces 8,692, cancelled 386
ORDER_TIME (order before 15:00, money ignored):
  buys 261,659, sells 10,300, units issued 150,373,820.731, units redeemed 51,228,246.346, stamp Rs 173,976.00, paid out Rs 1,192,912,642.45, NAV day != strict 231,214, units before money 231,214, transfer Rs -776,712.36, timers' gain Rs -3,027,267.00, SIP debits 229,359, bounces 8,692, cancelled 386
SLOPPY (the order's calendar day, no cut-off):
  buys 261,659, sells 10,300, units issued 150,997,565.367, units redeemed 51,864,431.096, stamp Rs 173,976.00, paid out Rs 1,210,781,327.95, NAV day != strict 243,564, units before money 239,561, transfer Rs 16,845,022.91, timers' gain Rs 14,834,128.50, SIP debits 229,359, bounces 8,692, cancelled 386
ledger over the 3 rules and the tiny world: 6,348,807 checks, 0 failed

== Planted bugs (each must fail some ledger check) ==
CUTOFF_INCLUSIVE      2,073 failed, first: redemption NAV day by the rule
IGNORE_HOLIDAY      871,767 failed, first: units = net / NAV, cut to 3 decimals
SIP_NO_ROLL         438,546 failed, first: debit on the SIP date, or the next business day
UNITS_ROUND_UP      784,966 failed, first: units = net / NAV, cut to 3 decimals
NO_STAMP          1,553,002 failed, first: stamp duty 0.005%, rounded down
PAYOUT_CALENDAR      10,981 failed, first: money paid 2 business days later
BOUNCE_NO_RESET      19,707 failed, first: a bounce buys nothing; the 3rd in a row cancels
CANCEL_AFTER_2       24,726 failed, first: a bounce buys nothing; the 3rd in a row cancels
REALISE_SAME_DAY    688,077 failed, first: SIP order 09:00, money T+1 10:00, amount
NAV_PREV_DAY        806,290 failed, first: units = net / NAV, cut to 3 decimals
caught 10 of 10
```

**What the run shows:**
- **The tiny week:** the ₹1,000 SIP on Saturday 3 Jan was debited on Monday 5 Jan; its money came on Tuesday, so STRICT gave it Tuesday's NAV and 41.600 units, while the other two rules gave it Monday's (40.515 units, before the money existed). Buy 2 was placed at 14:59 but its money landed at 15:00 exactly: STRICT says Friday. Buy 3's net banking money came at 16:10: Friday under STRICT, Thursday under the weaker rules. Buy 4 at 22:00 on Friday gets Monday's NAV, except under SLOPPY (Friday's). The redemption at 15:00 exactly on Friday gets Monday's NAV and is paid on Wednesday (2 business days later); under SLOPPY it gets Friday's and is paid on Tuesday. The Saturday order gets Monday's NAV under all three.
- **Bounces don't depend on the NAV rule:** 229,359 debits, 8,692 bounces and 386 cancellations under all three rules, because the bank decides bounces, not the fund.
- **ORDER_TIME gives units before the money:** 231,214 orders (every SIP, plus net-banking buys that were paid after 15:00) got a NAV day earlier than their money could support. That is credit the fund gave for free; if the money then never comes, the units must be reversed.
- **SLOPPY lets late traders in:** the 50 timers traded on the 46 nights before a rise of 0.8% or more and made **₹1,48,34,128.50** (about 1.3% a trade, 2,300 trades). The total transfer from everyone else was **₹1,68,45,022.91**. Under STRICT the same timers bought after the move and **lost ₹30,27,267**: their only exposure was the next, unknown day (and this lab year happened to fall 17.5%).
- **STRICT is not perfectly fair either, but close:** ₹26,524.28 moved, all from money that arrived between the 15:00 cut-off and the 15:30 close. The half-hour gap is the fund's room to process; it costs almost nothing.
- **ORDER_TIME's transfer was −₹7,76,712.36:** in this lab year, SIP buyers mostly paid the debit day's NAV when the next day's was lower. The sign is luck; the problem is the size and that it is a choice nobody made on purpose.

**The independent check** (`java SipSim dump /tmp/year.txt && python3 xcheck.py /tmp/year.txt`):
```python
# independent check of SipSim: rebuild the calendar and NAVs, re-run all 3 NAV rules on the dumped year in Python, compare every order's NAV day and units/payout and the metrics rows
import sys, datetime, bisect, collections
D0 = datetime.date(2026, 1, 1); CUT, CLOSE = 900, 930
HOL = {'2026-01-26', '2026-03-04', '2026-03-31', '2026-04-03', '2026-04-14', '2026-05-01', '2026-08-15', '2026-10-02', '2026-10-20', '2026-11-10', '2026-12-25', '2027-01-26'}
draw = {}; S = []; O = []; rows = {}; got = collections.defaultdict(dict)
for l in open(sys.argv[1]):
    f = l.split()
    if f[0] == 'R': draw[int(f[1])] = int(f[2])
    elif f[0] == 'S': S.append((int(f[1]), int(f[2]), int(f[3]), [x == '1' for x in f[4:]]))
    elif f[0] == 'O': O.append(tuple(map(int, f[1:])))
    elif f[0] == 'ROW': rows[int(f[1])] = [int(x) for x in l[l.index('[') + 1:l.index(']')].split(',')]
    else: got[int(f[1])][(int(f[2]), int(f[3]))] = tuple(map(int, f[4:]))
N = len(draw); OPEN = []; NAV = []; v = 250000
for d in range(N):
    x = D0 + datetime.timedelta(d)
    if x.weekday() < 5 and x.isoformat() not in HOL: OPEN.append(d); v = v * (10000 + draw[d]) // 10000
    NAV.append(v)
isopen = set(OPEN)
def first_open(d): return OPEN[bisect.bisect_left(OPEN, d)]
def after(d, n=1): return OPEN[bisect.bisect_right(OPEN, d) + n - 1]
def by(t, cut): d, m = divmod(t, 1440); return first_open(d if m < cut else d + 1)
def bday(p, t, f): return by(max(t, f), CUT) if p == 0 else by(t, CUT) if p == 1 else first_open(t // 1440)
def sday(p, t): return first_open(t // 1440) if p == 2 else by(t, CUT)
def sim(p):
    m = [0] * 13; out = {}
    def buy(i, t, f, amt):
        d = bday(p, t, f); st = amt * 5 // 100000; net = amt - st; u = net * 100000 // NAV[d]
        m[0] += 1; m[2] += u; m[4] += st; m[6] += d != bday(0, t, f); m[7] += d < by(f, CUT); m[8] += u * NAV[by(max(t, f), CLOSE)] - net * 100000
        out[(0, i)] = (d, u); return u
    def sell(i, t, u):
        d = sday(p, t); pay = u * NAV[d] // 100000
        m[1] += 1; m[3] += u; m[5] += pay; m[6] += d != sday(0, t); m[8] += u * (NAV[d] - NAV[by(t, CLOSE)])
        out[(1, i)] = (d, pay, after(d, 2)); return pay
    for i, amt, dom, bounce in S:
        bad = 0
        for k in range(12):
            d = first_open((datetime.date(2026, k + 1, dom) - D0).days)
            if bounce[k]:
                bad += 1; m[11] += 1
                if bad == 3: m[12] += 1; break
                continue
            bad = 0; m[10] += 1; buy(1000000 + i * 12 + k, d * 1440 + 540, after(d) * 1440 + 600, amt)
    for i, b, t, f, q in O:
        if b: buy(i, t, f, q)
        else: sell(i, t, q)
    for d in OPEN:
        if d >= 365 or draw[after(d)] < 80: continue
        for k in range(50):
            u = buy(2000000 + d * 100 + k, d * 1440 + CLOSE, d * 1440 + CLOSE + 1, 50000000)
            m[9] += sell(3000000 + d * 100 + k, after(d) * 1440 + CLOSE, u) - 50000000
    return m, out
bad_orders = bad_rows = total = 0
for p in range(3):
    m, out = sim(p); total += len(out)
    bad_orders += sum(got[p].get(k) != v for k, v in out.items()) + len(set(got[p]) - set(out)); bad_rows += m != rows[p]
print(f'orders compared {total:,}: {bad_orders} differ; metrics rows: {bad_rows} of 3 differ')
# test of the test: change 100 random orders' units by one milli-unit in a copy; the comparison must report exactly 100
import random; R = random.Random(7); m, out = sim(0); keys = R.sample(sorted(got[0]), 100); copy = dict(got[0])
for k in keys: v = copy[k]; copy[k] = (v[0], v[1] + 1) + v[2:]
print('test of the test: changed 100, comparison reports', sum(copy.get(k) != v for k, v in out.items()))
```

Real output:

```text
orders compared 815,877: 0 differ; metrics rows: 0 of 3 differ
test of the test: changed 100, comparison reports 100
```

## 10. Deep dive: the cut-off and the clock
- **Whose clock?** The server's, at receipt, synchronised by NTP and written once. A phone's clock, a distributor's file time or a queue's processing time must never decide the NAV day.
- **Queues delay processing, not receipt:** stamp `received_at` at the edge (the API gateway) before anything is queued. A backlog at 14:58 must not push orders past the cut-off.
- **The rule as data:** cut-off times have changed over the years and differ by fund type (from memory: liquid funds have an earlier cut-off). Keep `cutoff_rule(valid_from, time, uses_money_time)` and evaluate an order by the rule valid at its receipt.
- **Exactly at 15:00:** decide and test the boundary (lab: 15:00 is already late). Planted bug `CUTOFF_INCLUSIVE` was caught by orders at 14:59 whose UPI money landed at 15:00.
- **Holidays:** a calendar table, loaded ahead of time and versioned; an unexpected holiday (declared at short notice) shifts every pending order, so the NAV-day assigner must be re-runnable.

## 11. Deep dive: SIPs and auto-debits
- **The debit day:** the SIP date, or the next business day; several closed days in a row can pile up instalments on one morning (a long weekend), so the scheduler looks for everything due since the last run.
- **Money comes later:** the bank's result arrives the next day (lab: T+1 10:00), so a SIP's NAV day is usually the day after its debit. Showing "units on the 5th" in the app when the NAV is the 6th's causes complaints; show "debited" and "allotted" as two steps.
- **Bounces:** count only real bounces in a row; a late file is not a bounce; notify after the first, cancel after the third (lab rule). Planted bugs `BOUNCE_NO_RESET` and `CANCEL_AFTER_2` were caught by the weak-balance investors.
- **Idempotent debits:** `UNIQUE(sip_id, month)` stops a re-run scheduler from debiting twice; the bank file carries the instalment id so a re-sent result file changes nothing.

## 12. Deep dive: the night's allotment run
- **Inputs:** the NAV for (scheme, day) and the partition of orders with that NAV day. **Output:** allotments, lots, folio balances, confirmations.
- **Integer arithmetic only:** paise, NAV in 1/10,000 rupee, milli-units; cut, never round (planted bugs `UNITS_ROUND_UP`, `NO_STAMP` and `NAV_PREV_DAY` each broke the units check on hundreds of thousands of orders).
- **Chunks and restarts:** workers take folio ranges; each chunk is one transaction; a crash re-runs the chunk, and the unique `allotment(order_id)` makes the retry harmless.
- **Late NAV:** if the NAV arrives late, the deadline shrinks; size workers for the busiest SIP date with headroom (Part A of the practice).
- **Reconciliation:** units issued × NAV + stamp + leftovers must equal the money realised for that day; the fund's unit total must equal the sum of folios.

## 13. Failures
1. **The payment gateway's callback is lost:** the order waits "awaiting money"; poll the gateway; once realised, the NAV day comes from the real realisation time, not from when you noticed.
2. **The bank's SIP file is a day late:** those SIPs get a later NAV day (correct under STRICT); never back-date.
3. **The NAV is published wrong and corrected:** re-run allotment for that (scheme, day) as a correction with an audit trail; investors get corrected statements.
4. **A server's clock drifts:** monitor drift; refuse to accept orders on a node whose clock is out of bounds.
5. **The allotment run crashes halfway:** restart chunks; unique constraints stop double units.
6. **A holiday is declared at short notice:** re-compute NAV days of all pending orders from the versioned calendar.

## 14. Java built-ins used today, explained
- **`TreeSet<Integer>.ceiling(d)` / `higher(d)`:** the ledger's calendar. `ceiling(d)` is the smallest open day ≥ d, `higher(d)` the smallest > d. Inside, a `TreeSet` is a `TreeMap` (a red-black tree), so each is one walk from the root: O(log n). Simple equivalent: `for (int x = d; ; x++) if (open[x]) return x;` (O(gap)).
- **`LocalDate.plusDays`, `getDayOfWeek()`, `ChronoUnit.DAYS.between(a, b)`:** calendar arithmetic without time zones. Inside, a `LocalDate` converts to an **epoch day** (days since 1970-01-01), so `between` is a subtraction and `getDayOfWeek` is `floorMod(epochDay + 3, 7)`, O(1). (From memory of the OpenJDK source; the results were checked by the Python `datetime` run, which agreed on every date.)
- **`Math.floorDiv(t, 1440)`:** the day of a minute, rounding toward minus infinity; for non-negative times it equals `t / 1440`.
- **`long` arithmetic:** `milli × nav` is at most about 10¹³ here, far under `Long.MAX_VALUE` (9.2 × 10¹⁸); integer division is the cut.
- **`Random.nextGaussian()`:** the seeded daily NAV move (polar method inside; one call per calendar day so the path doesn't depend on the calendar).
- **`record Sip(...)`, `record Ord(...)`:** immutable inputs in one line each.
- **`String.format("%,d.%02d", ...)`:** prints money. Java's `,` flag groups by thousands (1,192,912,642.45), not by lakhs and crores, so the lesson text writes the Indian grouping (₹1,19,29,12,642.45) by hand.

## 15. Common mistakes
1. **Using the order time alone for purchases:** gives units before the money exists (lab: 231,214 orders).
2. **No cut-off, or the calendar day:** lets late traders take money from everyone (lab: ₹1.48 crore to 50 timers).
3. **Taking the time from the client or after a queue:** the NAV day depends on receipt time at the server.
4. **`>` vs `>=` at 15:00:** decide the boundary and test it.
5. **`double` for units or rupees:** 0.001 has no exact binary value; sums drift. Use `long` milli-units and paise.
6. **Rounding units up:** gives away value; cut to 3 decimals.
7. **Calendar-day T+2 for payouts:** a Friday NAV is paid Tuesday, not Sunday (planted bug `PAYOUT_CALENDAR`).
8. **Debiting a SIP on a Sunday, or twice after a restart:** roll to a business day; unique per month.
9. **Cancelling a SIP on 3 bounces that weren't in a row:** a paid month resets the count.

## 16. Every-corner checklist
- [ ] One NAV a day; the cut-off decides which; 15:00 exactly decided and tested.
- [ ] Purchases: order **and** money before the cut-off; redemptions: order time.
- [ ] Server receipt time from a synchronised clock; stamped before queues.
- [ ] Business-day calendar as versioned data; closed days roll forward; short-notice holidays.
- [ ] Integers: paise, NAV in 1/10,000, milli-units; stamp duty; cut, not round.
- [ ] SIP: debit day rolled; money T+1; bounces in a row; cancellation; unique per month.
- [ ] Night allotment: partitions, chunks, idempotent retries, the deadline, reconciliation.
- [ ] Redemptions: T+2 business days; first-in-first-out lots; bank payout failures.
- [ ] Late trading and dilution: why the rule exists and how to measure it.

## 17. Interview questions with answers
1. **Which NAV does an order get?** The first business day on whose cut-off both the order and (for purchases) the realised money are in; redemptions use the order time.
2. **Why is there a cut-off at all?** The NAV is struck after the market closes. Without a cut-off, someone who knows after the close where tomorrow is going could buy at today's price and take value from other investors (lab: ₹1.48 crore under a sloppy rule).
3. **Why does the money's time matter?** A fund can't invest money it doesn't have; giving units first is free credit and makes room for gaming.
4. **How do you store units?** As a `long` of milli-units; money as paise; NAV as an integer of 1/10,000 rupee; cut, never round.
5. **What happens when a SIP date is a Sunday?** It is debited on the next business day, and (lab rule) its NAV is the business day after that, when the money is realised.
6. **How do you allot crores of orders in a night?** Partition by scheme and NAV day, split folio ranges among workers, one transaction per chunk, unique constraints for safe retries, and size for the busiest SIP date.
7. **How do you make SIP debits idempotent?** A unique (sip, month) row; the bank file carries that id; results files can be replayed.
8. **Which clock decides?** The server's synchronised clock at receipt, never the client's.

## 18. Scenario-based questions
1. **"Investors say their SIP of the 5th got the 6th's NAV."** Correct under the strict rule (money realised on the 6th). Show both steps in the app: debited on the 5th, allotted at the 6th's NAV.
2. **"A distributor's orders at 14:58 were stamped 15:03."** They were stamped after a queue. Stamp at the gateway; reprocess those orders with their real receipt time from the gateway logs, with an audit trail.
3. **"The registrar's allotment ran past the morning on the 10th."** The busiest SIP date wasn't sized for. Add workers per scheme, start the run as soon as each scheme's NAV arrives, and alert when the projected finish passes the deadline.
4. **"One investor bought big on many evenings before the market rose."** If they got the same day's NAV after the cut-off, the rule is broken: fix it, measure the transfer like the lab, and report it. If the rule held, they bought at the next day's price and have no edge.
5. **"Units don't add up to the fund's total by 0.003."** Some path is using `double` or rounding; recompute from integers and reconcile per day.

## 19. Practice tasks and quick revision
**Practice:** [12 problems](day-131-practice-problems.md): 3 estimates (the allotment night, the cut-off rush, units to 3 decimals), 3 design questions (an earlier cut-off, the bank's file is late, a switch between two funds), and 6 Java problems (which day's NAV, units for one purchase, a SIP's year, redeeming first-in-first-out, tomorrow's cash forecast, the late trader's edge).

**Related days:** the payment flow in [HLD Day 17](day-17-payment-system.md); one price set by a market in [HLD Day 30](day-30-stock-exchange.md); matching bank files in [HLD Day 100](day-100-payment-reconciliation-system.md); monthly debits that fail and retry in [HLD Day 118](day-118-subscription-renewals-and-failed-payment-retries.md).

**Quick revision:**
- One NAV a day; the cut-off picks the day.
- Purchases: max(order, money) before the cut-off; redemptions: the order.
- Integers: paise, NAV × 10,000, milli-units; cut, never round.
- SIP: debit on a business day, money T+1, 3 bounces in a row cancel.
- No cut-off = late traders take money from everyone.

**Revision plan:**
1. Today: replay the tiny week by hand from the rules in Section 8 and check every NAV day.
2. Tomorrow: draw the high-level design from memory and explain the night's allotment run in two minutes.
3. In 3 days: practice problems C1, C3 and C6 again.
4. Re-read the Every-corner checklist and add any trap you fell into to the weak spots.
5. Next morning: the day's flashcards.

