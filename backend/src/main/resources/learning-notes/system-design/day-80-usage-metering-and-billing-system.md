# System Design Day 80: A Usage Metering and Billing System (the system that turns "this customer made 12,345,678 API calls" into a correct invoice: usage events delivered at least once and counted exactly once, a dedup window sized for how late copies really come, late events after the books close, prices kept in integer micro-units, graduated and volume tiers, hot customers spread over partitions, and an audit trail from every invoice line back to the events; 3 billion events a day from 40,000 customers; a naive count that billed 3.21% too much; a 10-minute dedup window that still billed 1,623 re-sent events twice; per-call rounding that turned $400.00 into $0.00)

**Goal:**
- Design usage-based billing for a cloud or API platform: **collecting** usage events, **deduplicating** them, **aggregating** them per customer, meter and hour, **closing** a billing period when events still arrive late, **rating** usage against price plans, and producing **invoices** that can be explained line by line.
- Know the trade-offs: at-least-once delivery with idempotent counting vs "exactly-once" pipelines, the dedup window vs its memory, the grace period vs late adjustments, graduated vs volume tiers, money as integers vs floating point, partitioning by customer vs spreading hot customers.
- Ready for: "Design a usage metering and billing system", "How do you avoid double-billing?", "What happens to usage that arrives after the invoice is cut?", "How do you store money?", "How do you aggregate usage for a customer who sends a third of all events?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real billing system, customer or price list was involved: volumes, delays and prices are assumptions fed to arithmetic or to seeded simulations. What I say about real products (Stripe, the cloud providers' billing, Kafka) and industry practice is as I know it.
- `MeterEstimates` and `MeterSim` print the same output every run: the same md5 on 6 runs (`69c435c0` and `0e9b3854`), and the pasted outputs are a 7th.
- `MeterBench` times four ways to drop duplicates on this box; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulation (`MeterSim`):**
  - **Duplicates:** 1,000,000 events spread over a day, each delivered once, plus three sources of extra copies. Each event has a 2% chance that its acknowledgement is lost, so the client sends it again after 0.2 s plus a backoff averaging 2 s. Three aggregator crashes each re-read the 5 minutes of events after the last committed offset, a minute later. A device fleet re-sends 2% of the events from its first 2 hours, 20 hours later. A dedup window of 1 minute, 10 minutes, 1 hour or 24 hours remembers each event id for that long.
  - **Late events:** 2,000,000 events with event times spread over a 30-day month, from 40,000 customers whose sizes follow a Zipf-like law (customer k sends in proportion to 1/k^1.1). 98% arrive within seconds (exponential, mean 3 s); 1.9% after a slow path (lognormal, median 10 minutes); 0.1% from devices that were offline, up to 7 days later (uniform).
  - **Money:** `BigDecimal` as the exact reference; a `double` sum and a `long` sum of micro-dollars; one tier table priced both graduated and by volume.
  - **Skew:** the same Zipf-like customers on 64 partitions, keyed three ways.
- **What I changed after a run:** the estimates first assumed that 0.05% of events arrive after the invoice is cut; the simulation gave 0.0101% at a 6-hour grace, so the estimate now uses 0.01%. A null comparison in the dedup window's expiry, which happened not to throw, now uses `Objects.equals`; no number changed.
- **What the runs showed:**
  - **Sizing:** 3,000,000,000 events a day are 104,166 a second at a 3× peak, 900 GB a day raw; hourly aggregates are 7,680,000 rows a day (491 MB). Exact dedup keys for 24 hours are 72 GB, 1.13 GB on each of 64 shards.
  - **Duplicates:** 1,000,000 events became 1,032,115 deliveries; counting deliveries bills 3.21% too much. A 1-minute window caught only the client retries (20,071), a 10-minute or 1-hour window also the replays (30,492 in all), and only the 24-hour window the 1,623 events re-sent 20 hours later, at 72 GB of keys at full scale instead of 0.8 GB.
  - **Late events:** with the invoice cut at month end, 236 events (0.0118%) from 142 customers arrived after it; a 6-hour grace cut that only to 201 and a 72-hour grace to 71, because the tail is devices that were offline for days.
  - **Money:** 1,000,000 calls at $0.0004 are $400.00, but $0.00 if each call is rounded to cents first. Adding $0.0004 ten million times in `double` gave 3999.999999282462; in `long` micro-dollars exactly 4,000,000,000. Under volume pricing 1,000,001 calls cost $300.00 and 999,999 cost $400.00.
  - **Skew:** keyed by customer, the busiest of 64 partitions had 9.37× the mean load (the largest customer sent 14.0% of all events); salting the 10 largest customers 16 ways brought it to 2.62×; keying by event id to 1.01×, at the cost of 405,189 partial sums to merge instead of none.
  - **Timed:** an exact `HashSet<Long>` dedup took 148–179 ns a delivery, a primitive open-addressing table 23.8–29.4 ns, a Bloom filter alone 63–68 ns (and it dropped 2,233 real events as "seen"), and sorting each batch 59–66 ns (missing every duplicate that crossed a batch boundary).
- It builds on Day 26 (ad-click aggregation: counting events in windows), Day 17 (payments: moving the money once the invoice exists), Day 6 and Day 29 (message queues and logs), Day 70 (stream processing: watermarks and late data), and backend Day 59 (backpressure).

---

## 1. The problem
> **In one line:** count every unit of usage exactly once, price it by the customer's plan, and send an invoice that is right, on time, and explainable, while events arrive duplicated, late and unevenly.
>
> **Picture:** a city's water utility: meters on every house, readings that come in by post, by phone and sometimes twice, a tariff with bands, and a bill every month that a customer can challenge line by line.

- **What is metered:** API calls, compute seconds, storage in GB-hours, data transfer, messages, seats, tokens; anything a price plan charges by the unit.
- **Who sends usage:** the platform's own services (an API gateway, a scheduler, a storage system), customers' SDKs and agents, and partner systems.
- **What comes out:** invoices per billing period, live usage dashboards for customers, budget alerts and quotas, revenue reports for finance, and the data for disputes and audits.
- **What makes it hard:** the volume, at-least-once delivery that makes duplicates normal, events that arrive after the period closed, money arithmetic that must be exact, a few customers who send most of the events, and plans that change in the middle of a period.

## 2. Key definitions
> **In one line:** usage event, meter, idempotency key, dedup window, aggregate, billing period, grace period, watermark, rating, graduated and volume tiers, minor units, adjustment.
>
> **Picture:** the labels on the utility's forms.

- **Usage event:** one record of consumption: `{event_id, customer, meter, quantity, event_time, source}`.
- **Meter:** what is counted and how: a sum (calls), a maximum (peak seats), a latest value (storage at the end of each hour), a unique count (active users).
- **Idempotency key (event id):** a unique id the producer gives each event, so a copy can be recognised and counted once.
- **Dedup window:** how long the system remembers event ids; a copy that arrives later than that is counted again.
- **Aggregate:** the summed usage for a customer, meter and time bucket (an hour here), the unit that rating reads.
- **Billing period:** the span an invoice covers, usually a calendar month in the customer's billing time zone.
- **Grace period:** how long after the period ends the system waits for late events before cutting the invoice.
- **Watermark:** the event time up to which the pipeline believes it has seen everything (Day 70).
- **Rating:** turning quantities into money with a price plan.
- **Graduated tiers:** each unit is priced by the tier it falls in, like income tax bands. **Volume tiers:** all units are priced at the rate of the tier the total reaches.
- **Minor units:** money as an integer count of the smallest unit (cents, or micro-dollars for sub-cent prices).
- **Adjustment (credit note, debit line):** a correction on a later invoice for usage found or corrected after an invoice was issued; an issued invoice is never edited.

## 3. Step 1: requirements
> **In one line:** accept every event, count each once, close each period on time, and make every invoice line traceable to its events.
>
> **Picture:** the utility's customer charter.

- **Functional:**
  - Ingest usage events from services and SDKs, with an event id each; acknowledge only after the event is durable.
  - Deduplicate by event id; aggregate per customer, meter and hour.
  - Live usage per customer (dashboards, budget alerts at 50%, 80% and 100%, quotas that can block).
  - Price plans: per-unit prices, graduated and volume tiers, free allowances, minimums, commitments, prepaid credits, plan changes with proration.
  - Close each billing period: cut the invoice after a grace period, put later usage on the next invoice as adjustments.
  - Invoices with line items, taxes, credits; send to the payments system (Day 17).
  - Disputes: show a customer the usage behind any line, down to the events.
- **Non-functional:**
  - **Correctness first:** no event lost, none counted twice; an invoice is reproducible from the stored events and the plan version.
  - **Scale:** 3,000,000,000 events a day, 104,166 a second at peak (section 4).
  - **Freshness:** usage visible to customers within minutes; invoices within hours of the grace period ending.
  - **Availability of ingest:** producers must never block on billing; the ingest path buffers durably and accepts even when aggregation is behind.
  - **Auditability:** raw events, plan versions and every invoice kept for years, as finance and tax rules require, as I know it.

## 4. Step 2: estimates
> **In one line:** the event stream is big but simple; the hard numbers are the dedup memory and the rows rating must read.
>
> **Picture:** the utility's capacity sheet.

```java
public class MeterEstimates {                                                   // back-of-the-envelope sizing for a usage metering and billing system; every input is an assumption
    public static void main(String[] a) {
        long customers = 40_000, events = 3_000_000_000L, peak = 3, bytes = 300;
        System.out.printf("usage events: %,d a day from %,d customers (%,d a second on average, %,d at a peak of %dx)%n", events, customers, events / 86_400, events * peak / 86_400, peak);
        long peakEv = events * peak / 86_400;
        System.out.printf("raw events at %d bytes: %,d GB a day, %,.0f TB a year; %,.1f MB a second at peak; about %,d GB a day compressed 10x in columnar files%n",
            bytes, events * bytes / 1_000_000_000L, events * bytes * 365 / 1e12, peakEv * bytes / 1e6, events * bytes / 10 / 1_000_000_000L);
        long perConsumer = 20_000;
        System.out.printf("aggregators at %,d events a second each: %d at peak; 64 log partitions leave room to grow 10x%n", perConsumer, (peakEv + perConsumer - 1) / perConsumer);
        long keyBytes = 24;
        System.out.printf("dedup keys (16-byte event id + 8-byte time) for a 24 h window: %,d GB; for 7 days: %,d GB; partitioned over 64 shards: %.2f GB and %.2f GB each%n",
            events * keyBytes / 1_000_000_000L, events * 7 * keyBytes / 1_000_000_000L, events * keyBytes / 64 / 1e9, events * 7 * keyBytes / 64 / 1e9);
        double bloomBits = -Math.log(0.01) / (Math.log(2) * Math.log(2));
        System.out.printf("a Bloom filter at 1%% false positives needs %.1f bits a key: %,.1f GB for a day, but each false positive would drop a real event, so it can only pre-check%n", bloomBits, events * bloomBits / 8 / 1e9);
        long meters = 8, rowBytes = 64, rows = customers * meters * 24;
        System.out.printf("hourly aggregates (customer x meter x hour, %d meters each): %,d rows a day x %d bytes = %,d MB a day, %,d rows a month%n", meters, rows, rowBytes, rows * rowBytes / 1_000_000, rows * 30);
        long lines = customers * meters * 3, rateUs = 20;
        System.out.printf("month-end rating: %,d invoices, %,d line items (3 tiers a meter), from %,d hourly rows; at 1,000,000 rows a second per core: %,d core-seconds; rating at %d us a line: %.1f core-seconds%n",
            customers, lines, rows * 30, rows * 30 / 1_000_000, rateUs, lines * rateUs / 1e6);
        long late = Math.round(events * 30 * 0.0001);
        System.out.printf("late events: if 0.01%% of a month's %,d events arrive after the invoice is cut (section 9's simulation at a 6 h grace), %,d of them go on the next invoice as adjustments%n", events * 30, late);
    }
}
```

Real output (JDK 21):

```text
usage events: 3,000,000,000 a day from 40,000 customers (34,722 a second on average, 104,166 at a peak of 3x)
raw events at 300 bytes: 900 GB a day, 329 TB a year; 31.2 MB a second at peak; about 90 GB a day compressed 10x in columnar files
aggregators at 20,000 events a second each: 6 at peak; 64 log partitions leave room to grow 10x
dedup keys (16-byte event id + 8-byte time) for a 24 h window: 72 GB; for 7 days: 504 GB; partitioned over 64 shards: 1.13 GB and 7.88 GB each
a Bloom filter at 1% false positives needs 9.6 bits a key: 3.6 GB for a day, but each false positive would drop a real event, so it can only pre-check
hourly aggregates (customer x meter x hour, 8 meters each): 7,680,000 rows a day x 64 bytes = 491 MB a day, 230,400,000 rows a month
month-end rating: 40,000 invoices, 960,000 line items (3 tiers a meter), from 230,400,000 hourly rows; at 1,000,000 rows a second per core: 230 core-seconds; rating at 20 us a line: 19.2 core-seconds
late events: if 0.01% of a month's 90,000,000,000 events arrive after the invoice is cut (section 9's simulation at a 6 h grace), 9,000,000 of them go on the next invoice as adjustments
```

- **Ingest is ordinary:** 31.2 MB a second at peak is a small log cluster; 6 aggregators at 20,000 events a second each keep up, and 64 partitions leave room to grow.
- **Dedup memory is the real cost:** a 24-hour exact window is 72 GB of keys at this volume, 7 days 504 GB; shard it by event id. Section 8 shows why the window must be long.
- **A Bloom filter can't replace it:** 3.6 GB a day, but each false positive drops a real event and under-bills; it can only say "surely new" and skip the exact lookup.
- **Rating is small:** 230 core-seconds to read a month of hourly rows, 960,000 line items; month end is a batch job, not a scaling problem.
- **Late usage is normal:** at 0.01% of 90 billion events, 9,000,000 events a month go on later invoices; adjustments are a feature, not an exception.

## 5. Step 3: the API
> **In one line:** batched, idempotent usage ingest; usage queries; plans; invoices and their lines.
>
> **Picture:** the utility's forms and counters.

```text
POST /v1/usage                 [{event_id, customer_id, meter, quantity, event_time, properties}, ...]  -> 202 {accepted: n}   (durable before 202; same event_id = same event)
GET  /v1/customers/{id}/usage?meter=api_calls&from=..&to=..&granularity=hour                     -> [{bucket, quantity}]
POST /v1/plans                 {plan_id, version, meters: [{meter, tiers: [{up_to, unit_price_micros}], mode: graduated|volume}], base_fee, effective_from}
POST /v1/subscriptions         {customer_id, plan_id, start, billing_anchor}  ;  PATCH .../{id} {plan_id, effective_at}   (proration)
GET  /v1/invoices/{id}         -> {period, lines: [{meter, tier, quantity, unit_price, amount_micros, source_query}], adjustments, total}
GET  /v1/invoices/{id}/lines/{n}/events?cursor=..                                                 -> the events behind a line (disputes)
Events: usage.accepted -> dedup -> aggregate -> usage.hourly ; period.closed -> rating -> invoice.issued -> payments, email, ledger
```

- **Idempotent by event id:** a client that didn't get its 202 sends the batch again; the ids make that harmless (section 8).
- **Accept fast, process later:** the ingest call only writes to a durable log; nothing on the producer's path waits for dedup or rating.
- **Quantities as integers or decimals, never floats:** `quantity` and prices travel as integers in the meter's unit and in micro-units (section 10).

## 6. Step 4: the data model
> **In one line:** an immutable event log, hourly aggregates keyed for upserts, versioned plans, and invoices that are never edited.
>
> **Picture:** the readings book, the monthly summary sheet, the tariff book and the copy of every bill sent.

- **`usage_event(event_id, customer_id, meter, quantity, event_time, received_at, source)`:** append-only in the log and in columnar files by day (about 90 GB a day compressed); the source of truth for replays and disputes.
- **`dedup_key(event_id, first_seen)`:** a sharded key store with a time to live of the dedup window (section 8).
- **`usage_hourly(customer_id, meter, hour, quantity, event_count, last_offset)`:** primary key `(customer_id, meter, hour)`; written by upserts that carry the log offset, so a replay can't add twice.
- **`plan(plan_id, version, meters, tiers, mode, base_fee, effective_from)`:** never changed in place; a new price is a new version.
- **`subscription(customer_id, plan_id, version, start, end, billing_anchor, timezone)`:** a plan change ends one row and starts another.
- **`invoice(invoice_id, customer_id, period, status draft|issued|paid|void, total_micros, plan_versions)`** and **`invoice_line(invoice_id, n, meter, tier, quantity, unit_price_micros, amount_micros, kind usage|adjustment|credit|tax)`.**
- **`credit_grant(grant_id, customer_id, amount_micros, expires_at, remaining_micros)`:** prepaid and promotional credits, burned down earliest expiry first.

## 7. Step 5: the high-level design
> **In one line:** a durable log in front, dedup and aggregation as stream jobs, period close and rating as batch jobs, and invoices out to payments.
>
> **Picture:** the utility's flow: readings in at the post room, checked and summed in the records office, priced by the billing clerks at month end, and posted.

```text
services, SDKs --> [ingest API: auth, validate, write to log, 202] --> usage log (64 partitions, keyed by customer, hot ones salted)
                                                                        |                              \
                                                         [dedup: event-id store, 24 h+]         raw archive (columnar, by day)
                                                                        |                                     |
                                                    [aggregator: per customer x meter x hour,          replay / audit / disputes
                                                     upsert with offsets] --> usage_hourly
                                                                        |
                              live usage API, budget alerts, quotas <---+
                                                                        |
         period end + grace --> [close job: freeze the period's aggregates] --> [rating: plan version, tiers, credits, proration]
                                                                                       |
                                                    invoice (issued, immutable) --> payments (Day 17), ledger, email
         late events after the close --> [adjustment job] --> lines on the next invoice
```

- **The log decouples producers from billing:** ingest only appends; if aggregation falls behind, the backlog grows in the log, not in the producers (backend Day 59).
- **Streaming for the counts, batch for the money:** aggregates update continuously for dashboards and alerts; rating runs once a period on frozen aggregates, so an invoice is a pure function of stored data and a plan version.
- **The raw archive is the safety net:** any aggregate can be rebuilt from it, and reconciliation compares the two (section 13).

## 8. Deep dive: counting each event once
> **In one line:** delivery is at least once, so counting must be idempotent; the dedup window has to outlast the latest copy, which is hours or days, not seconds.
>
> **Picture:** the readings office stamping each meter card's serial number in a ledger; a card that comes back by post a day later is found in the ledger, but only if the ledger goes back that far.

```java
import java.math.*; import java.util.*;

public class MeterSim {                                                         // seeded simulations: duplicate deliveries against dedup windows, late events against grace periods, money arithmetic, partition skew
    // ---------- A. duplicates: 1,000,000 events in a day, delivered at least once; three sources of extra copies
    static void dedup() {
        Random r = new Random(801); int n = 1_000_000; List<long[]> del = new ArrayList<>();   // {event id, arrival ms, source: 0 first, 1 retry, 2 replay, 3 backfill}
        long[] first = new long[n];
        for (int i = 0; i < n; i++) { first[i] = (long) (r.nextDouble() * 86_400_000L); del.add(new long[] { i, first[i], 0 }); }
        int retries = 0, replays = 0, backfill = 0;
        for (int i = 0; i < n; i++) if (r.nextDouble() < 0.02) { del.add(new long[] { i, first[i] + 200 + (long) (-Math.log(1 - r.nextDouble()) * 2_000), 1 }); retries++; }   // ack lost: the client sends again after a backoff
        long[] crashes = { 4 * 3_600_000L, 11 * 3_600_000L, 19 * 3_600_000L };   // an aggregator dies; on restart 60 s later it re-reads the 5 minutes after its last committed offset
        for (long c : crashes) for (int i = 0; i < n; i++) if (first[i] > c - 300_000 && first[i] <= c) { del.add(new long[] { i, c + 60_000 + (first[i] - (c - 300_000)) / 100, 2 }); replays++; }
        for (int i = 0; i < n; i++) if (first[i] < 2 * 3_600_000L && r.nextDouble() < 0.02) { del.add(new long[] { i, first[i] + 20 * 3_600_000L, 3 }); backfill++; }   // a device fleet re-sends its buffer 20 h later
        del.sort(Comparator.comparingLong((long[] x) -> x[1]).thenComparingLong(x -> x[0]));
        int dups = retries + replays + backfill;
        System.out.printf("A. %,d events, %,d deliveries: %,d client retries, %,d replayed after 3 aggregator restarts, %,d re-sent 20 h later by a device fleet%n", n, del.size(), retries, replays, backfill);
        System.out.printf("   counting deliveries: %,d billed, %.2f%% too many%n", del.size(), 100.0 * dups / n);
        System.out.println("   dedup window     duplicates dropped   still billed twice   keys held at peak   scaled to 3,000,000,000 a day x 24 bytes");
        for (long w : new long[] { 60_000, 600_000, 3_600_000, 86_400_000 }) {
            HashMap<Long, Long> seen = new HashMap<>(); int caught = 0, missed = 0; ArrayDeque<long[]> live = new ArrayDeque<>(); int maxKeys = 0;
            for (long[] d : del) {
                while (!live.isEmpty() && live.peekFirst()[1] < d[1] - w) { long[] o = live.pollFirst(); if (Objects.equals(seen.get(o[0]), o[1])) seen.remove(o[0]); }   // expire keys older than the window
                Long t = seen.get(d[0]);
                if (t != null) caught++; else if (d[2] != 0) missed++;
                seen.put(d[0], d[1]); live.addLast(new long[] { d[0], d[1] }); maxKeys = Math.max(maxKeys, seen.size());
            }
            System.out.printf("   %-14s   %,10d          %,10d          %,9d          %,.1f GB%n", w < 3_600_000 ? w / 60_000 + " min" : w / 3_600_000 + " h", caught, missed, maxKeys, maxKeys * 3000.0 * 24 / 1e9);
        }
    }
    // ---------- B. late events: 2,000,000 events over a 30-day month from 40,000 customers (Zipf-like sizes); the invoice is cut at month end + grace
    static void late() {
        Random r = new Random(802); int n = 2_000_000, cust = 40_000; double[] cw = new double[cust]; double tot = 0;
        for (int k = 0; k < cust; k++) { tot += 1 / Math.pow(k + 1, 1.1); cw[k] = tot; }
        long month = 30L * 86_400_000; long[] arr = new long[n]; int[] who = new int[n]; int[] kind = new int[3];
        for (int i = 0; i < n; i++) {
            double u = r.nextDouble() * tot; int c = Arrays.binarySearch(cw, u); who[i] = c < 0 ? -c - 1 : c;
            long et = (long) (r.nextDouble() * month); double v = r.nextDouble(); long d;
            if (v < 0.98) { d = (long) (-Math.log(1 - r.nextDouble()) * 3_000); kind[0]++; }                       // normal path: seconds
            else if (v < 0.999) { d = (long) (600_000 * Math.exp(1.5 * r.nextGaussian())); kind[1]++; }          // a slow pipeline or a retry queue: median 10 min
            else { d = (long) (r.nextDouble() * 7 * 86_400_000L); kind[2]++; }                                  // offline devices: up to 7 days
            arr[i] = et + d;
        }
        int[] perCust = new int[cust]; for (int c : who) perCust[c]++; int active = 0; for (int c : perCust) if (c > 0) active++;
        System.out.printf("B. %,d events in a 30-day month from %,d active customers (the largest sent %,d); delays: %,d in seconds, %,d median 10 min, %,d offline up to 7 days%n", n, active, perCust[0], kind[0], kind[1], kind[2]);
        System.out.println("   invoice cut at     events arriving after it   share of the month   customers with a late event");
        for (long g : new long[] { 0, 300_000, 3_600_000, 6 * 3_600_000L, 24 * 3_600_000L, 72 * 3_600_000L }) {
            int lateN = 0; boolean[] hit = new boolean[cust]; int hitN = 0;
            for (int i = 0; i < n; i++) if (arr[i] > month + g) { lateN++; if (!hit[who[i]]) { hit[who[i]] = true; hitN++; } }
            String gs = g == 0 ? "month end" : g < 3_600_000 ? "+" + g / 60_000 + " min" : "+" + g / 3_600_000 + " h";
            System.out.printf("   %-14s     %,10d               %.4f%%            %,6d (%.1f%%)%n", gs, lateN, 100.0 * lateN / n, hitN, 100.0 * hitN / active);
        }
    }
    // ---------- C. money: rounding, floating point, and tier rules
    static void money() {
        int calls = 1_000_000; BigDecimal price = new BigDecimal("0.0004");
        BigDecimal exact = price.multiply(BigDecimal.valueOf(calls)); BigDecimal perEvent = BigDecimal.ZERO;
        for (int i = 0; i < calls; i++) perEvent = perEvent.add(price.setScale(2, RoundingMode.HALF_UP));
        System.out.printf("C. %,d calls at $0.0004: exact $%s; rounding each call to cents first: $%s%n", calls, exact.setScale(2, RoundingMode.HALF_UP).toPlainString(), perEvent.toPlainString());
        double d = 0; long micros = 0; int n = 10_000_000;
        for (int i = 0; i < n; i++) { d += 0.0004; micros += 400; }
        System.out.printf("   adding $0.0004 %,d times: double %s, long micro-dollars %,d = $%s; the double is off by %.3e dollars%n", n, new BigDecimal(d).setScale(12, RoundingMode.HALF_EVEN).toPlainString(), micros, BigDecimal.valueOf(micros, 6).toPlainString(), d - 4000);
        double sum = 0; for (int i = 0; i < 3; i++) sum += 0.1;
        System.out.printf("   0.1 + 0.1 + 0.1 == 0.3 in double: %s (%s)%n", sum == 0.3, new BigDecimal(sum).toPlainString());
        long[][] tiers = { { 1_000_000, 400 }, { 10_000_000, 300 }, { Long.MAX_VALUE, 200 } };   // up to N units at P micro-dollars a unit
        System.out.println("   tiers: first 1,000,000 at $0.0004, up to 10,000,000 at $0.0003, beyond at $0.0002");
        System.out.println("        units        graduated     volume (all units at the reached tier)");
        for (long u : new long[] { 999_999, 1_000_000, 1_000_001, 9_999_999, 10_000_000, 10_000_001, 12_345_678 }) {
            long g = 0, prev = 0, vol = 0;
            for (long[] t : tiers) { long in = Math.max(0, Math.min(u, t[0]) - prev); g += in * t[1]; prev = t[0]; if (u <= t[0] && vol == 0) vol = u * t[1]; }
            System.out.printf("   %,12d   %12s   %12s%n", u, cents(g), cents(vol));
        }
    }
    static String cents(long micros) { return "$" + String.format("%,.2f", BigDecimal.valueOf(micros, 6).setScale(2, RoundingMode.HALF_UP)); }
    // ---------- D. partition skew: 2,000,000 events from the same Zipf-like customers on 64 partitions
    static long mix(long x) { x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; return x; }
    static void skew() {
        Random r = new Random(804); int n = 2_000_000, cust = 40_000, P = 64; double[] cw = new double[cust]; double tot = 0;
        for (int k = 0; k < cust; k++) { tot += 1 / Math.pow(k + 1, 1.1); cw[k] = tot; }
        long[][] load = new long[3][P]; Set<Long> partial = new HashSet<>(), partialSalt = new HashSet<>(); long top = 0;
        for (int i = 0; i < n; i++) {
            double u = r.nextDouble() * tot; int c = Arrays.binarySearch(cw, u); c = c < 0 ? -c - 1 : c; if (c == 0) top++;
            load[0][(int) Long.remainderUnsigned(mix(c), P)]++;                                  // key = customer
            int salt = c < 10 ? (int) (i % 16) : 0; long sk = (long) c * 16 + salt;                // the 10 largest customers split into 16 sub-keys
            load[1][(int) Long.remainderUnsigned(mix(sk), P)]++; partialSalt.add(sk);
            int p = (int) Long.remainderUnsigned(mix(i), P); load[2][p]++; partial.add((long) c * P + p);   // key = event id
        }
        System.out.printf("D. %,d events on %d partitions; the largest customer sent %.1f%% of them (mean per partition %,d)%n", n, P, 100.0 * top / n, n / P);
        String[] names = { "key = customer", "the 10 largest salted x16", "key = event id" };
        long[] parts = { 40_000, partialSalt.size(), partial.size() };
        for (int k = 0; k < 3; k++) {
            long mx = Arrays.stream(load[k]).max().getAsLong(), mn = Arrays.stream(load[k]).min().getAsLong();
            System.out.printf("   %-26s busiest %,9d (%.2fx the mean), quietest %,7d; per-customer partial sums to merge: %,d%n", names[k], mx, mx / (double) (n / P), mn, k == 0 ? 0 : parts[k]);
        }
    }
    public static void main(String[] a) { dedup(); late(); money(); skew(); }
}
```

Real output (JDK 21):

```text
A. 1,000,000 events, 1,032,115 deliveries: 20,071 client retries, 10,421 replayed after 3 aggregator restarts, 1,623 re-sent 20 h later by a device fleet
   counting deliveries: 1,032,115 billed, 3.21% too many
   dedup window     duplicates dropped   still billed twice   keys held at peak   scaled to 3,000,000,000 a day x 24 bytes
   1 min                20,071              12,044              4,234          0.3 GB
   10 min               30,492               1,623             10,468          0.8 GB
   1 h                  30,492               1,623             45,266          3.3 GB
   24 h                 32,115                   0          1,000,000          72.0 GB
B. 2,000,000 events in a 30-day month from 39,176 active customers (the largest sent 280,783); delays: 1,960,001 in seconds, 38,075 median 10 min, 1,924 offline up to 7 days
   invoice cut at     events arriving after it   share of the month   customers with a late event
   month end                 236               0.0118%               142 (0.4%)
   +5 min                    230               0.0115%               139 (0.4%)
   +1 h                      223               0.0112%               136 (0.3%)
   +6 h                      201               0.0101%               126 (0.3%)
   +24 h                     162               0.0081%               105 (0.3%)
   +72 h                      71               0.0036%                51 (0.1%)
C. 1,000,000 calls at $0.0004: exact $400.00; rounding each call to cents first: $0.00
   adding $0.0004 10,000,000 times: double 3999.999999282462, long micro-dollars 4,000,000,000 = $4000.000000; the double is off by -7.175e-07 dollars
   0.1 + 0.1 + 0.1 == 0.3 in double: false (0.3000000000000000444089209850062616169452667236328125)
   tiers: first 1,000,000 at $0.0004, up to 10,000,000 at $0.0003, beyond at $0.0002
        units        graduated     volume (all units at the reached tier)
        999,999        $400.00        $400.00
      1,000,000        $400.00        $400.00
      1,000,001        $400.00        $300.00
      9,999,999      $3,100.00      $3,000.00
     10,000,000      $3,100.00      $3,000.00
     10,000,001      $3,100.00      $2,000.00
     12,345,678      $3,569.14      $2,469.14
D. 2,000,000 events on 64 partitions; the largest customer sent 14.0% of them (mean per partition 31,250)
   key = customer             busiest   292,762 (9.37x the mean), quietest   8,676; per-customer partial sums to merge: 0
   the 10 largest salted x16  busiest    82,015 (2.62x the mean), quietest  13,473; per-customer partial sums to merge: 39,358
   key = event id             busiest    31,583 (1.01x the mean), quietest  30,894; per-customer partial sums to merge: 405,189
```

- **Duplicates are normal:** 1,000,000 events became 1,032,115 deliveries; counting deliveries billed 3.21% too much. Each source is ordinary: lost acknowledgements, a consumer that restarts from its last committed offset, a device that re-sends its buffer.
- **The window must match the latest copy:** 1 minute caught only the client retries (20,071 of 32,115 copies); 10 minutes and 1 hour also caught the replays (30,492); only 24 hours caught the 1,623 copies re-sent 20 hours later. Size the window from the producers' retry and buffering rules, and measure copies that arrive outside it.
- **The memory follows the window:** 0.8 GB of keys at full scale for 10 minutes, 72 GB for 24 hours (section 4). Shard the key store by event id; a key store with a time to live (or a log-structured store) keeps it bounded.
- **Two layers, as I know common practice:** an exact key store for a day or more, and for very late copies the aggregate upsert itself: `usage_hourly` keeps which offsets it has applied, so a replay from the log can't add twice even when the key has expired.
- **"Exactly once" in a pipeline means idempotent effects:** Kafka's transactions, for example, can commit an output and a consumer offset together, as I know them, and its idempotent producer drops its own retries within a session, but an application that calls send again (after a timeout and a restart, say) still makes two records; only the event id identifies the event.
- **Ids must be stable:** the producer makes the id when the usage happens (for example the request id), not when it sends, or every retry gets a new id.

## 9. Deep dive: late events and closing a period
> **In one line:** some usage always arrives after the period ends; wait a little, cut the invoice, and bill the rest as adjustments on the next one, never by editing an issued invoice.
>
> **Picture:** the meter reading that arrives in the post after the bill went out: it goes on next month's bill as "previous period, late reading".

- **The tail is long:** with the invoice cut at month end, 236 events (0.0118%) arrived after it, from 142 customers (0.4% of them). Waiting 6 hours cut that only to 201, 24 hours to 162, 72 hours to 71: the tail is devices that were offline for days, which no reasonable grace covers.
- **So pick the grace for the bulk and handle the rest:** a few hours covers slow pipelines and retries; everything later becomes an adjustment line ("usage for November, received after the invoice") on the next invoice.
- **Bill by event time, not arrival time:** a customer's November usage belongs to November whatever day it arrived; billing by arrival makes the month's total depend on the pipeline's lag.
- **Freeze, don't block:** the close job snapshots the period's aggregates at the cut; the aggregator keeps accepting late events into the closed hours, and the adjustment job bills the difference between the snapshot and the current aggregate.
- **Watermarks tell you when to cut:** close when the watermark of every partition has passed period end + grace (Day 70), and alert if one partition lags; a stuck partition must delay the close or be listed as a known adjustment.
- **Time zones:** a period is a calendar month in the customer's billing time zone; store event times in UTC and convert at the boundary.

## 10. Deep dive: prices, tiers and money arithmetic
> **In one line:** keep money as integers of a small enough unit, round once per line with a stated rule, and choose graduated or volume tiers knowing that volume tiers have cliffs.
>
> **Picture:** the utility's tariff table and the clerk's rule that pennies are rounded once, on the line total, never on each litre.

- **Round once, at the line:** 1,000,000 calls at $0.0004 are $400.00; rounding each call to cents first gives $0.00. Rate the aggregate quantity, then round the line amount, with the rounding mode written in the plan (half-up or half-even, as finance chooses).
- **No floating point:** adding $0.0004 ten million times in `double` gave 3999.999999282462; `0.1 + 0.1 + 0.1 == 0.3` is false. Store micro-units in a `long` (a `long` of micro-dollars holds about 9.2 trillion dollars) or use `BigDecimal` with an explicit scale.
- **Graduated tiers price each band:** 12,345,678 calls cost $400 + $2,700 + $469.14 = $3,569.14. **Volume tiers price everything at the reached tier:** the same calls cost $2,469.14, and the totals jump down at each tier edge: 999,999 calls cost $400.00 and 1,000,001 calls $300.00. Customers who notice will buy usage to cross an edge; that may be intended, but price it on purpose.
- **Minimums, commitments, free allowances and credits** apply after the usage lines, in a fixed order written in the plan, so the same inputs always give the same invoice.
- **Proration:** a plan change on day 11 of 30 credits 20/30 of the old fee and charges 20/30 of the new one; compute in seconds or days in the plan's rule and round each line once.
- **Currency:** each invoice has one currency; convert prices, not usage, with the rate fixed for the period.

## 11. Deep dive: partitions, hot customers and aggregation
> **In one line:** key by customer to aggregate in one place, but split the few huge customers, or one partition does a tenth of all the work.
>
> **Picture:** one post-room clerk per street, until a single office tower on one street sends more letters than the rest of the town.

- **Key by customer and one partition melts:** with 64 partitions the busiest had 9.37× the mean load, because the largest customer sent 14.0% of all events.
- **Salt the hot keys:** splitting only the 10 largest customers into 16 sub-keys brought the busiest partition to 2.62× the mean, with 39,358 partial sums to merge.
- **Key by event id** spreads load evenly (1.01×), but each customer's usage is then spread over every partition: 405,189 partial sums to merge instead of none. A second, much smaller aggregation stage keyed by customer merges them.
- **Which to choose:** key by customer, salt the customers above a size threshold, and keep a list of salted customers that the merge stage reads; re-check the list as customers grow.
- **The dedup store** is keyed by event id regardless, so it spreads evenly however the log is partitioned.

## 12. Deep dive: the cost of dedup, timed
> **In one line:** an exact in-memory set costs tens to a couple of hundred nanoseconds a delivery; shortcuts are faster or smaller but wrong.
>
> **Picture:** checking each card against the ledger, against a quick "probably seen" stamp sheet, or only against the cards in today's bag.

```java
import java.util.*;

public class MeterBench {                                                       // timed: ways to drop duplicate event ids from a stream of 2,000,000 deliveries (3% duplicates)
    static long mix(long x) { x ^= x >>> 33; x *= 0xff51afd7ed558ccdL; x ^= x >>> 33; x *= 0xc4ceb9fe1a85ec53L; x ^= x >>> 33; return x; }
    static int hashSet(long[] s) { HashSet<Long> set = new HashSet<>(); int fresh = 0; for (long x : s) if (set.add(x)) fresh++; return fresh; }
    static int openAddr(long[] s) {                                             // a primitive open-addressing set: long[] with linear probing, 0 marks an empty slot (ids are never 0 here)
        long[] t = new long[1 << 22]; int m = t.length - 1, fresh = 0;
        for (long x : s) { int i = (int) mix(x) & m; while (t[i] != 0 && t[i] != x) i = (i + 1) & m; if (t[i] == 0) { t[i] = x; fresh++; } }
        return fresh;
    }
    static int bloom(long[] s) {                                                // Bloom filter alone, 10 bits a key, 7 hash functions: 'maybe seen' or 'surely new'
        long[] bits = new long[(int) (s.length * 10L / 64) + 1]; long nb = bits.length * 64L; int fresh = 0;
        for (long x : s) {
            long h1 = mix(x), h2 = mix(h1) | 1; boolean all = true;
            for (int k = 0; k < 7; k++) { long b = Long.remainderUnsigned(h1 + k * h2, nb); int w = (int) (b >>> 6); long bit = 1L << (b & 63); if ((bits[w] & bit) == 0) { all = false; bits[w] |= bit; } }
            if (!all) fresh++;
        }
        return fresh;
    }
    static int sortBatch(long[] s) {                                            // sort each 100,000-delivery batch and count distinct ids: catches duplicates only inside a batch
        int fresh = 0;
        for (int from = 0; from < s.length; from += 100_000) {
            long[] b = Arrays.copyOfRange(s, from, Math.min(s.length, from + 100_000)); Arrays.sort(b);
            for (int i = 0; i < b.length; i++) if (i == 0 || b[i] != b[i - 1]) fresh++;
        }
        return fresh;
    }
    static double median(double[] v) { double[] c = v.clone(); Arrays.sort(c); return c[c.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(805); int n = 2_000_000, distinct = n - n * 3 / 100; long[] ids = new long[distinct];
        for (int i = 0; i < distinct; i++) { long x; do x = r.nextLong(); while (x == 0); ids[i] = x; }
        long[] s = new long[n]; for (int i = 0; i < distinct; i++) s[i] = ids[i];
        for (int i = distinct; i < n; i++) { int j = r.nextInt(distinct); s[i] = ids[j]; }      // the duplicates, then shuffled into the stream
        for (int i = n - 1; i > 0; i--) { int j = r.nextInt(i + 1); long t = s[i]; s[i] = s[j]; s[j] = t; }
        String[] names = { "HashSet<Long>", "open addressing long[]", "Bloom filter alone", "sort each 100,000 batch" }; double[][] ns = new double[4][5]; int[] fresh = new int[4];
        for (int rep = -2; rep < 5; rep++)                                      // 2 untimed warm-up rounds, then 5 timed
            for (int k = 0; k < 4; k++) {
                long t0 = System.nanoTime(); fresh[k] = k == 0 ? hashSet(s) : k == 1 ? openAddr(s) : k == 2 ? bloom(s) : sortBatch(s); long t1 = System.nanoTime();
                if (rep >= 0) ns[k][rep] = (t1 - t0) / (double) n;
            }
        System.out.printf("%,d deliveries, %,d distinct ids%n", n, distinct);
        for (int k = 0; k < 4; k++) System.out.printf("%-24s %6.1f ns a delivery (median of 5), counted %,d as new%n", names[k], median(ns[k]), fresh[k]);
    }
}
```

Real output (JDK 21):

```text
2,000,000 deliveries, 1,940,000 distinct ids
HashSet<Long>             155.0 ns a delivery (median of 5), counted 1,940,000 as new
open addressing long[]     27.3 ns a delivery (median of 5), counted 1,940,000 as new
Bloom filter alone         62.7 ns a delivery (median of 5), counted 1,937,767 as new
sort each 100,000 batch    58.7 ns a delivery (median of 5), counted 1,996,958 as new
```

- **Over 7 runs, one thread, 2,000,000 deliveries with 3% duplicates:**

  | Method | Time per delivery | Right? |
  |---|---|---|
  | `HashSet<Long>` | 148–179 ns | yes |
  | open-addressing `long[]` | 23.8–29.4 ns | yes |
  | Bloom filter alone (10 bits a key, 7 hashes) | 63–68 ns | dropped 2,233 real events |
  | sort each 100,000 batch | 59–66 ns | missed duplicates across batches |

- **Boxing costs 5–7×:** the primitive table avoids a `Long` object and a hash-map entry per key; at 104,166 deliveries a second, either is a small fraction of one core, so the real cost of dedup is memory and the network hop to a shared store, not the CPU.
- **A Bloom filter is a pre-check:** "surely new" (most deliveries) skips the exact store; "maybe seen" must be confirmed there, because the filter's false positives would be lost revenue.
- **Batch-local dedup is not dedup:** it only catches copies that land in the same batch; replays and re-sends don't.
- **One machine's numbers:** a different CPU gives different numbers; the ratios and the right/wrong column are the point.

## 13. Invoices, reconciliation, regions and failures
> **In one line:** invoices are immutable and reproducible, aggregates are checked against the raw log, and every failure leads to a replay, never to a guess.
>
> **Picture:** the utility's auditors re-adding a sample of bills from the original readings.

- **Immutable invoices:** a mistake is fixed by a credit note or an adjustment on the next invoice; the issued invoice, its plan versions and its inputs are kept, so it can be reproduced exactly.
- **Reconciliation:** a daily job sums the raw archive per customer, meter and hour and compares it with `usage_hourly`; a difference points to a lost partition segment, a double apply or a bug, before invoices go out. Finance reconciles invoices with payments and the ledger (Day 17).
- **Budgets and quotas:** alerts at 50%, 80% and 100% of a budget fire once each per period; a hard quota reads the live aggregate plus a small in-memory counter for the last minutes, and errs on allowing, as I know common practice, because blocking a paying customer wrongly is worse than a few units over.
- **Regions:** ingest in every region, with event ids unique across regions; aggregate per region and merge per customer, or route each customer's events to a home region; keep data where the law requires it.
- **Failures:**
  - **An aggregator crashes:** it restarts from its last committed offset; the upserts with offsets and the dedup store make the replay harmless.
  - **The dedup store is lost:** rebuild it from the log's last window, or rely on the offset-guarded upserts while it rebuilds; never "skip dedup until it's back".
  - **A producer floods (a bug or a loop):** per-customer rate limits at ingest (Day 7) and anomaly alerts on usage per customer, so a bug doesn't become a $1,000,000 invoice.
  - **A wrong price shipped:** plans are versioned; re-rate the affected period with the right version and issue credit notes.
  - **The close runs while a partition lags:** the close waits on watermarks (section 9) or records the gap as a known adjustment.

## 14. Java built-ins used today, explained
> **In one line:** exact decimals, integer money, a time-ordered dedup window, a primitive hash table, a Bloom filter's bit tricks, and binary search for a skewed draw.
>
> **Picture:** the tools on the billing clerks' desk.

- **`BigDecimal` with `setScale(2, RoundingMode.HALF_UP)`:** exact decimal money with an explicit rounding rule; `BigDecimal.valueOf(micros, 6)` turns micro-dollars into dollars without floating point.
- **`new BigDecimal(double)`:** shows a `double`'s exact binary value, which is how `0.1 + 0.1 + 0.1` shows its error.
- **`long` micro-units:** fast exact money for sums; check overflow with `Math.addExact` where totals could be huge.
- **`HashMap` plus an `ArrayDeque` in time order:** a dedup window; keys leave the map when their entry leaves the front of the deque, and `Objects.equals` checks that the key wasn't refreshed by a later copy.
- **Open addressing on a `long[]`:** `index = mix(id) & (size − 1)`, then step to the next slot until the id or an empty slot is found; no boxing.
- **Bloom filter bits:** `h1 + k × h2` gives the k-th hash (double hashing); `bits[b >>> 6] & (1L << (b & 63))` tests bit b.
- **`Long.remainderUnsigned(mix(key), 64)`:** a partition number from a well-mixed 64-bit hash.
- **`Arrays.binarySearch` on cumulative weights:** draws a customer in proportion to its Zipf-like weight.

## 15. Common mistakes
> **In one line:** each of these appeared in today's runs or follows from them.
>
> **Picture:** the utility's complaints book.

1. **Counting deliveries instead of events:** 3.21% too much in the run.
2. **A dedup window sized for retries only:** the 1,623 copies re-sent 20 hours later were billed twice with a 10-minute or 1-hour window.
3. **Ids made at send time:** every retry is "new", and no window helps.
4. **Using a Bloom filter as the dedup:** 2,233 real events dropped.
5. **Rounding per event:** $400.00 of usage billed as $0.00.
6. **Money in `double`:** 3999.999999282462 instead of 4,000.
7. **Volume tiers without noticing the cliff:** 1,000,001 calls cheaper than 999,999.
8. **Editing an issued invoice for late usage:** bill it as an adjustment instead; 0.4% of customers had late events even with the cut at month end.
9. **Keying the log by customer with no plan for hot customers:** one partition at 9.37× the mean.
10. **No reconciliation against the raw events:** a lost segment or a double apply goes out on invoices.

## 16. Every-corner checklist
> **In one line:** tick each before calling the design done.
>
> **Picture:** the utility's billing-run checklist.

- [ ] Event ids made where the usage happens, stable across retries.
- [ ] Durable ingest before acknowledging; producers never wait on billing.
- [ ] Exact dedup with a window longer than the latest copy; offsets on the aggregate upserts.
- [ ] Aggregates per customer, meter and hour by event time.
- [ ] Grace period from the watermark; late usage as adjustments; issued invoices immutable.
- [ ] Money in integer minor units or `BigDecimal`; one rounding per line, rule written in the plan.
- [ ] Plans versioned; graduated or volume tiers chosen on purpose; proration rule written down.
- [ ] Hot customers salted; a merge stage for partial sums.
- [ ] Daily reconciliation of aggregates against the raw archive.
- [ ] Budget alerts once per threshold per period; quotas that fail open or closed by choice.
- [ ] Every invoice line traceable to its events, for disputes.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the billing team's FAQ.

1. **How do you avoid double-billing?** Producers attach a stable event id; delivery is at least once; dedup by id in a sharded key store with a window longer than the latest copy, and make the aggregate upserts idempotent with log offsets.
2. **How long should the dedup window be?** As long as the latest legitimate copy: retries take seconds, replays minutes, device re-sends hours or days. In the run, only 24 hours caught everything; measure copies that arrive outside the window.
3. **What about usage that arrives after the invoice?** Bill by event time; cut the invoice after a grace period from the watermark; put later usage on the next invoice as adjustment lines; never edit an issued invoice.
4. **How do you store money?** Integers of a small unit (micro-dollars for sub-cent prices) or `BigDecimal` with an explicit scale; never `double`; round once per line with a stated rule.
5. **Graduated or volume tiers?** Graduated prices each band and is continuous; volume prices all units at the reached tier and has cliffs at each edge. Both are fine if chosen on purpose.
6. **How do you handle a customer who sends 14% of all events?** Salt the hot customers' keys over several partitions and merge the partial sums in a second stage.
7. **How do you know the invoices are right?** Invoices are reproducible from stored events and plan versions, and a daily job reconciles aggregates against the raw archive.
8. **What happens if the billing pipeline is down?** Ingest keeps writing to the durable log; aggregation catches up from offsets; the period close waits on watermarks.

## 18. Scenario-based questions
> **In one line:** symptoms and where to look.
>
> **Picture:** the billing team's incident log.

1. **"A customer's invoice is 3% higher than their own logs."** Duplicates counted: deliveries instead of event ids, or a window shorter than their SDK's retry or buffer.
2. **"After an aggregator restart, usage for the last few minutes doubled."** The replay was applied twice: the aggregate upsert has no offset guard, or the dedup store was empty.
3. **"Invoices for 0.4% of customers changed after they were sent."** Someone edited issued invoices for late events; switch to adjustment lines.
4. **"A customer with millions of sub-cent calls was billed nothing."** Per-event rounding; rate the aggregate, round the line.
5. **"Totals are off by a cent on some invoices."** Rounding per tier line vs per invoice, or `double` arithmetic; write the rounding rule into the plan and use integers.
6. **"One partition's consumer lags by hours every afternoon."** A hot customer on one key; salt it.
7. **"Finance says revenue in the warehouse doesn't match invoices."** No reconciliation, or the warehouse counts arrivals while invoices count event time.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the billing clerks' training day and pocket card.

- **Practice:** [Day 80 practice problems](day-80-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (dedup with a window, graduated and volume tiers in micro-units, late events and adjustments, proration of a plan change, prepaid credits burned earliest expiry first, and budget alerts that fire once).
- **Quick revision:**
  - At least once in, exactly once counted: stable event ids, a window longer than the latest copy, offset-guarded upserts.
  - Bill by event time; grace from the watermark; late usage as adjustments; invoices immutable.
  - Money in integer micro-units; round once per line.
  - Graduated is continuous; volume has cliffs.
  - Salt hot customers; reconcile aggregates against raw events.
