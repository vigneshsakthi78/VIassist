# System Design Day 84: A Package Tracking Service, like the tracking pages of UPS, FedEx or Amazon (the system behind "where is my parcel?": 250 million scan events a day from hub scanners, drivers' handhelds and merchants, many of them late, duplicated or stamped by a clock that is wrong, turned into one current status per parcel, a delivery promise, notifications and merchant webhooks, and a tracking page read 22,000 times a second at peak; with late and skewed scans, "the last event to arrive wins" showed 5.00% of parcels going backwards, "the latest timestamp wins" left 0.53% with the wrong final status, and "delivered always wins and is final" fixed both)

**Goal:**
- Design a parcel tracking service: **ingesting scan events** from many kinds of devices, **deciding the current status** of each parcel from events that arrive late, twice or out of order, **promising and updating a delivery date**, **notifying** shoppers and **calling merchants' webhooks**, and serving a **tracking page and API** that is read far more than it is written.
- Know the trade-offs: arrival order against event time against status rules; keeping only the current status against keeping the full history; a cache with a TTL against deleting on every event; a promise from the median against a higher quantile; notifying on every change against once per milestone; polling against webhooks.
- Ready for: "Design a package tracking system", "Design FedEx tracking", "How do you handle out-of-order events?", "What if a scanner's clock is wrong?", "How would you compute the delivery estimate?", "How do you stop duplicate notifications?", "How do you serve millions of tracking lookups?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real carrier, scanner, parcel or user data was involved: volumes, journeys, delays, clock errors and reading habits are assumptions fed to arithmetic or to seeded simulations. What I say about real carriers and products (UPS, FedEx, Amazon, AfterShip, Kafka) is as I know it.
- `TrackEstimates` and `TrackSim` print the same output every run: the same md5 on 6 runs (`2ca5a499` and `d0c2af44`), and the pasted outputs are a 7th.
- `TrackBench` times three ways of applying a scan event in memory; its times are ranges over 7 runs (6 before the build plus the one pasted).
- **The simulations (`TrackSim`):**
  - **A, current status:** 20,000 parcels, each with a true journey: created (by the merchant's system), picked up (by a driver), 2 to 5 hubs (arrived, departed), out for delivery (scanned at the delivery station), in 6% a failed delivery attempt and a second day out for delivery, and delivered (by a driver). Each event reaches the server after a delay: median 30 s when the device is online; 8% of drivers' events 1–6 h late (an offline handheld uploading at the end of the route); 2% of hub events 30–240 min late (a batch upload). 2% of events are sent twice, the copy 1–120 min after the first. 3% of 300 hub scanners and 4% of 600 handhelds have clocks 15–180 min fast or slow. Four policies choose the shown status from the events received so far; all of them drop an event id they have already applied. At 20 random moments of each parcel's life I compare the shown status with the newest event (by true time) received by then.
  - **B, delivery promises:** 60 lanes (origin to destination areas) with typical transit of 1–4 days, a lognormal spread (σ 0.10–0.35) and, on 60% of lanes, no sorting on Sundays (a Sunday in transit adds a day). 350 past shipments per lane are the history; 350 new ones per lane are promised a whole number of days by five rules.
  - **C, the tracking-page cache:** 50,000 parcels with the journeys of A (no clock errors), each read 16 times: 6 at random over its life plus a day, 10 between out for delivery and an hour after delivery (refreshes and merchants' polls). Four policies: no cache, TTL 1 min, TTL 15 min, and delete the cached copy on every event (with a 1-day TTL).
- **What I changed after a run:**
  - **The first version applied duplicates under "last arrived wins":** a resent copy of an old scan arriving after delivery made that policy look worse than it is (6.24% going backwards). Every policy now drops event ids it has already applied, as any real consumer should; "last arrived wins" still sends 5.00% of parcels backwards.
  - **The first "delivered is final" rule only stopped delivered from being replaced:** it changed nothing (0.53% wrong, like plain event time), because the wrong cases were an out-for-delivery scan from a fast clock, already shown, that a correct delivered scan with an earlier timestamp couldn't replace. The rule is now "delivered always wins and is final", which took the final status errors to 0.
- **What the runs showed:**
  - **Sizing:** 25 million parcels a day at 10 scans each are 2,894 events a second on average and 13,889 at the December evening peak; tracking reads are 22,222 a second at peak; 87.5 million parcels in the network hold 179 GB of current state; the event history is 100 GB a day, 219 TB over 2 years with 3 replicas.
  - **Current status:** last arrived wins showed 5.00% of parcels going backwards and 0.31% with the wrong final status; the latest timestamp never went backwards but left 0.53% wrong at the end (skewed clocks); event time with "delivered always wins and is final" had 0 wrong final statuses and 0.07% of checks wrong mid-journey.
  - **Promises:** the median promised 3.20 days and was kept 73.0% of the time; p80 3.77 days, 90.4% (whole days overshoot the quantile); p95 4.55 days, 98.7%; p80 per lane and weekday was kept more often (94.0%) with a shorter promise (3.74 days).
  - **Cache:** a TTL of 1 minute saved almost nothing (97.9% of reads still went to the database), 15 minutes saved 22% but served 0.69% stale reads about 5 minutes old; deleting on each event sent only 30.6% to the database with no stale reads.
  - **Timed:** applying an event to the latest-status record took 20–40 ns, keeping a sorted history 51–68 ns, and a global set of every event id 44–56 ns; at 13,889 events a second that is well under 1% of one core, so the database writes and the fan-out, not the logic, size the system.
- It builds on Day 6 (event-driven design), Day 9 (retries with backoff and jitter), Day 14 (notifications), Day 16 (ride sharing: live locations), Day 28 (metrics and alerts), Day 29 (the partitioned log), Day 32 (unique ids), Day 34 (email), Day 40 (webhook delivery), Day 43 (food delivery: ETAs and couriers), Day 49 (distributed cache) and Day 74 (time-series storage).

---

## 1. The problem
> **In one line:** tell everyone who cares where a parcel is and when it will arrive, from scans that arrive late, twice and with wrong clocks, and keep it right at 20,000 lookups a second.
>
> **Picture:** a parcel's travel diary written by hundreds of different people, each with their own watch, who post their pages in whatever order the mail allows; a clerk sorts the pages and keeps the front sheet up to date for everyone who asks.

- **What users do:** shoppers paste a tracking number or follow a link from an email and refresh on delivery day; they choose notifications (email, SMS, push), change delivery (hold at a locker, another day); merchants show tracking in their own apps through an API or webhooks; support agents look up the full history.
- **What the system stores:** every scan event (who, where, when, what), the current status and promise per parcel, subscriptions, and delivery proof (photo, signature, GPS).
- **What makes it hard:** events come from many device kinds and partners with different delays, retries and clocks; the order in which they arrive is not the order in which they happened; reads outnumber writes and spike on delivery days and around holidays; and a wrong status (delivered when it isn't, or going backwards) creates support calls.
- **Out of scope today:** route planning and sorting machines themselves, pricing and labels, customs, the driver's app beyond the scans it sends.

## 2. Key definitions
> **In one line:** tracking number, scan event, milestone, event time and receive time, clock skew, idempotency, current status, promise and ETA, lane, subscription, webhook.
>
> **Picture:** the labels on the diary's pages.

- **Tracking number:** the parcel's public id, printed on the label; it doesn't reveal the address. A carrier may also have internal ids per piece of a multi-piece shipment.
- **Scan event:** a record `{eventId, trackingNumber, type, location, deviceId, eventTime, receivedTime, details}`. Types used today: created (label made), picked up, arrived at and departed from a facility, out for delivery, delivery attempted, delivered, plus exceptions (damaged, address problem, held, returned).
- **Milestone:** an event type users are told about: picked up, out for delivery, attempted, delivered, exceptions.
- **Event time and receive time:** when the device says it happened, and when the server got it. The first may be wrong (**clock skew**); the second is right but can be hours late (an offline handheld).
- **Idempotency:** applying the same event twice has the same effect as once; here, an event id seen before is ignored.
- **Current status:** what the tracking page shows; a function of all events received so far, not simply the last one.
- **Promise and ETA:** the promise is the date shown at purchase ("arrives Thursday"), from history; the ETA is the updated estimate as the parcel moves.
- **Lane:** an origin area and a destination area (and often a service level), the unit for transit-time history.
- **Subscription and webhook:** a request to be told of milestones by email, SMS or push; a merchant's URL called with each event for their parcels.

## 3. Step 1: requirements
> **In one line:** take every scan, show the right status within seconds, promise dates people can trust, notify once per milestone, and answer lookups fast at holiday peaks.
>
> **Picture:** the clerk's promise card.

- **Functional:**
  - Ingest scan events from hub scanners, handhelds, partner carriers and merchants (API and files), at least once.
  - Track by number: current status, a promise or ETA, and the history; with privacy (only city-level location unless you prove you're the recipient).
  - Notifications per milestone by email, SMS and push; webhooks and an API for merchants.
  - Delivery changes (another day, a locker) that the delivery station sees before it loads the van.
  - Support views: the full event history with receive times and devices; corrections (a manual "not delivered").
- **Non-functional:**
  - **Freshness:** a scan visible on the tracking page within seconds to a minute of being received.
  - **Correctness:** never show delivered for a parcel that wasn't, never go backwards without a real reason (a failed attempt is a real reason).
  - **Read scale:** tens of thousands of lookups a second at peak, mostly for parcels due today.
  - **Durability:** no scan lost once acknowledged; history kept for claims (about 2 years here).
  - **Availability:** tracking reads keep working when ingestion is behind; ingestion keeps accepting when tracking is slow.

## 4. Step 2: estimates
> **In one line:** parcels times scans give the write rate; parcels times lookups give the read rate; parcels in the network give the hot state.
>
> **Picture:** the clerk's notebook.

```java
public class TrackEstimates {                                                   // Day 84: sizing a package tracking service (assumptions are written here; nothing is measured)
    public static void main(String[] a) {
        double parcels = 25e6, scans = 10, peak = 3 * 1.6;                       // a day; scans per parcel; busiest hour x3 over the daily mean, December x1.6
        double ev = parcels * scans, evS = ev / 86400;
        System.out.println("assumptions: 25,000,000 parcels a day, 10 scan events each, busiest hour 3x the daily mean and December 1.6x on top;");
        System.out.println("  6 tracking-page views and 10 merchant API polls per parcel; 4 milestones notified, 70% of parcels subscribed; 30% of parcels from merchants with webhooks;");
        System.out.println("  3.5 days in the network on average; 2 KB of current state per parcel; 400 bytes per stored event, kept 2 years, 3 replicas");
        System.out.printf("scan events: %,.0f a day = %,.0f a second on average, %,.0f a second at peak%n", ev, evS, evS * peak);
        double reads = parcels * (6 + 10), rS = reads / 86400;
        System.out.printf("tracking reads: %,.0f a day = %,.0f a second on average, %,.0f at peak (%.1f reads per scan event)%n", reads, rS, rS * peak, reads / ev);
        double notes = parcels * 4 * 0.7, hooks = parcels * 0.3 * scans;
        System.out.printf("notifications: %,.0f a day (%,.0f a second at peak); merchant webhooks: %,.0f a day (%,.0f a second at peak)%n", notes, notes / 86400 * peak, hooks, hooks / 86400 * peak);
        double active = parcels * 3.5, hot = active * 2048 / 1e9;
        System.out.printf("parcels in the network at once: %,.0f; current state %,.0f GB (fits in memory on a few cache nodes)%n", active, hot);
        double gbDay = ev * 400 / 1e9, tb2y = gbDay * 730 / 1000;
        System.out.printf("event history: %,.0f GB a day; %,.1f TB over 2 years; %,.1f TB with 3 replicas%n", gbDay, tb2y, tb2y * 3);
        double withOfd = 1.0 / 3;                                               // a third of a parcel's reads land on its delivery day (assumed)
        System.out.printf("if a third of the reads come on delivery day: %,.0f reads a second at peak are for the ~%,.0f parcels out for delivery today%n", rS * peak * withOfd, parcels);
    }
}
```

Real output (JDK 21):

```text
assumptions: 25,000,000 parcels a day, 10 scan events each, busiest hour 3x the daily mean and December 1.6x on top;
  6 tracking-page views and 10 merchant API polls per parcel; 4 milestones notified, 70% of parcels subscribed; 30% of parcels from merchants with webhooks;
  3.5 days in the network on average; 2 KB of current state per parcel; 400 bytes per stored event, kept 2 years, 3 replicas
scan events: 250,000,000 a day = 2,894 a second on average, 13,889 a second at peak
tracking reads: 400,000,000 a day = 4,630 a second on average, 22,222 at peak (1.6 reads per scan event)
notifications: 70,000,000 a day (3,889 a second at peak); merchant webhooks: 75,000,000 a day (4,167 a second at peak)
parcels in the network at once: 87,500,000; current state 179 GB (fits in memory on a few cache nodes)
event history: 100 GB a day; 73.0 TB over 2 years; 219.0 TB with 3 replicas
if a third of the reads come on delivery day: 7,407 reads a second at peak are for the ~25,000,000 parcels out for delivery today
```

- **Writes are modest, reads are higher:** 13,889 events a second at peak is easy for a partitioned log (Day 29); 22,222 reads a second is 1.6 reads per event, concentrated on the parcels due today.
- **The hot state fits in memory:** 87.5 million active parcels at 2 KB each are 179 GB, a handful of cache nodes; the full history belongs in a wide-column or time-ordered store keyed by tracking number.
- **History is the storage cost:** 100 GB a day, 219 TB over 2 years with 3 replicas; older events can move to cheaper storage, since only support and claims read them.
- **Outbound traffic matters:** 70 million notifications and 75 million webhooks a day, about 4,000 a second each at peak; both need queues, retries and rate limits per receiver.

## 5. Step 3: the API
> **In one line:** ingestion endpoints that accept batches and are safe to retry; a read API by tracking number; subscriptions and webhooks.
>
> **Picture:** the clerk's in-tray, counter and post-out tray.

- **Ingestion:**
  - `POST /v1/scans` with a batch `[{eventId, trackingNumber, type, location, deviceId, eventTime, details}]` returns `202 {accepted, duplicates}`; the device keeps the batch until it gets the `202`, and resends it if not, so the event id makes retries safe.
  - Partners: the same over a file drop or a queue, mapped to our event types by an adapter per partner.
- **Tracking (public):**
  - `GET /v1/track/{trackingNumber}` returns `{status, statusTime, location (city), promise, eta, milestones[], lastUpdated}`; `?history=full` for the event list. Cacheable for a short time at the edge (section 10).
  - Lookups by many numbers for merchants: `POST /v1/track/batch {trackingNumbers[]}`.
- **Subscriptions and webhooks:**
  - `POST /v1/subscriptions {trackingNumber, channel, address}` (verified by the link in the shipping email or by the account).
  - `POST /v1/webhooks {url, secret, events[]}`; each call is signed (Day 40) and carries `{eventId, trackingNumber, status, eventTime, sequence}`.
- **Delivery changes:** `POST /v1/parcels/{trackingNumber}/delivery-instructions {date | locker | safePlace}` with the recipient's proof.
- **Abuse:** lookups are rate-limited per IP and per merchant key; tracking numbers are long and not sequential, so they can't be enumerated.

## 6. Step 4: the data model
> **In one line:** an append-only event log, a current-status record per parcel, lane statistics, and subscriptions.
>
> **Picture:** the diary pages, the front sheet, the timetable book and the list of people to call.

- **scan_events** (append-only, partitioned by tracking number, ordered by event time): `tracking_number, event_id, type, location_id, device_id, event_time, received_time, details`. Primary key `(tracking_number, event_time, event_id)`; a unique index or a per-parcel id set on `event_id` for idempotency.
- **parcels** (current state, one row per parcel, in a key-value store with a cache in front): `tracking_number, status, status_event_id, status_time, location, promise_date, eta, lane_id, service, version, delivered (bool), updated_at`. `version` increments on each change, for caches and webhooks.
- **lane_stats** (recomputed daily from delivered parcels): `lane_id, service, ship_weekday, histogram of transit days (or quantiles)`.
- **devices**: `device_id, kind, facility, clock_offset_estimate, last_seen`: lets the system flag and correct skewed clocks (practice C6).
- **subscriptions**: `tracking_number, channel, address, created_at`; **notifications_sent**: `tracking_number, milestone, event_id, sent_at` (makes notifications idempotent).
- **webhooks**: `merchant_id, url, secret, events`; **webhook_deliveries**: `merchant_id, event_id, attempt, status, next_attempt_at`.
- **proof_of_delivery** (object storage plus metadata): photo, signature, GPS point, linked to the delivered event.

## 7. Step 5: the high-level design
> **In one line:** devices post scans to a stateless ingest tier that writes them to a partitioned log; a status service consumes the log per tracking number, stores the event, updates the parcel record, and publishes changes; readers hit a cache in front of the parcel store; notifiers and webhook senders consume the changes.
>
> **Picture:** a mail room that stamps every page as it comes in, one clerk per drawer of parcels who updates each front sheet in order, a counter that answers from photocopies, and a post-out room.

- **Ingest:** stateless HTTP servers validate scans, attach `received_time`, and append them to a log partitioned by tracking number (Kafka-like, Day 29), then answer `202`. Partitioning by tracking number keeps one parcel's events in one partition, so one consumer applies them in the order received, without locks.
- **Status service:** consumers read each partition, drop event ids already applied, write the event to `scan_events`, recompute the current status by the rules of section 8, update `parcels` with a version check, delete the cached copy, and publish a `status_changed` message when the shown status changes.
- **Promises and ETAs:** at label creation, the promise comes from `lane_stats` for the lane, service and weekday (section 9); each later event updates the ETA from the time remaining from that facility.
- **Read path:** the tracking API reads `parcels` through a cache (section 10), the history from `scan_events`; the edge or CDN caches public responses for a few seconds at most.
- **Outbound:** a notifier consumes `status_changed`, checks subscriptions and `notifications_sent`, applies quiet hours, and sends through Day 14's notification system; a webhook sender queues one delivery per merchant per event and retries with backoff (Day 40).
- **Batch jobs:** a nightly job recomputes lane statistics from delivered parcels; another estimates device clock offsets from `event_time − received_time` of devices that are online.

## 8. Deep dive: the current status from late, duplicate and skewed scans
> **In one line:** never let arrival order decide; order by event time, but don't trust a device clock blindly, and let a few status rules (delivered wins and is final) override time.
>
> **Picture:** a clerk who sorts the diary pages by the date written on them, knows that some writers' watches are wrong, and never takes "delivered" off the front sheet because of an older page that came late.

```java
import java.util.*;

public class TrackSim {                                                         // Day 84: seeded simulations of a package tracking service (all inputs are assumptions)
    // ---------- A: the current status from late, duplicate and clock-skewed scans ----------
    static final String[] TYPE = { "CREATED", "PICKED_UP", "ARRIVED", "DEPARTED", "OUT_FOR_DELIVERY", "ATTEMPTED", "DELIVERED" };
    record Ev(int id, int step, int type, double trueT, double recT, double rcvT) {}   // step = position in the true journey; recT = the device's timestamp; rcvT = when the server got it
    static final String[] POLICY = { "last arrived wins", "latest event time wins", "event time + delivered wins, final", "+ clamp timestamps to receive time" };
    static List<Ev> journey(Random r, double[] hubOff, double[] drvOff) {
        List<double[]> j = new ArrayList<>();                                   // {type, true time, device kind (0 merchant, 1 hub, 2 driver), device index}
        double t = 0; j.add(new double[] { 0, t, 0, 0 });
        int driver = r.nextInt(drvOff.length); t += 60 + r.nextDouble() * 540; j.add(new double[] { 1, t, 2, driver });
        int hubs = 2 + r.nextInt(4);
        for (int h = 0; h < hubs; h++) {
            int hub = r.nextInt(hubOff.length); t += 120 + r.nextDouble() * 600; j.add(new double[] { 2, t, 1, hub }); t += 30 + r.nextDouble() * 210; j.add(new double[] { 3, t, 1, hub });
        }
        int station = r.nextInt(hubOff.length), drv = r.nextInt(drvOff.length);
        t += 240 + r.nextDouble() * 660; j.add(new double[] { 4, t, 1, station });
        if (r.nextDouble() < 0.06) { t += 60 + r.nextDouble() * 420; j.add(new double[] { 5, t, 2, drv }); t += 900 + r.nextDouble() * 200; j.add(new double[] { 4, t, 1, station }); }
        t += 60 + r.nextDouble() * 420; j.add(new double[] { 6, t, 2, drv });
        List<Ev> out = new ArrayList<>();
        for (int i = 0; i < j.size(); i++) {
            double[] e = j.get(i); int kind = (int) e[2]; double off = kind == 1 ? hubOff[(int) e[3]] : kind == 2 ? drvOff[(int) e[3]] : 0;
            double delay = Math.exp(Math.log(0.5) + r.nextGaussian());          // connected: median 30 s
            if (kind == 2 && r.nextDouble() < 0.08) delay = 60 + r.nextDouble() * 300;   // a driver's handheld offline, uploaded at the end of the route
            if (kind == 1 && r.nextDouble() < 0.02) delay = 30 + r.nextDouble() * 210;   // a hub scanner's batch upload
            out.add(new Ev(i, i, (int) e[0], e[1], e[1] + off, e[1] + delay));
            if (r.nextDouble() < 0.02) out.add(new Ev(i, i, (int) e[0], e[1], e[1] + off, e[1] + delay + 1 + r.nextDouble() * 119));   // a duplicate, resent later
        }
        out.sort(Comparator.comparingDouble(Ev::rcvT)); return out;
    }
    static boolean better(int p, Ev cand, Ev cur) {                            // does the candidate replace the shown event under policy p?
        if (cur == null) return true;
        if (p == 0) return true;
        if (p >= 2 && cur.type() == 6) return false;                            // delivered is final
        if (p >= 2 && cand.type() == 6) return true;                            // and wins over any other scan, whatever the clocks say
        double a = cand.recT(), b = cur.recT();
        if (p == 3) { a = Math.min(a, cand.rcvT()); b = Math.min(b, cur.rcvT()); }   // a timestamp from the future is clamped to when the server received it
        return a > b;
    }
    static void partA() {
        Random r = new Random(841); double[] hubOff = new double[300], drvOff = new double[600];
        for (int i = 0; i < hubOff.length; i++) if (r.nextDouble() < 0.03) hubOff[i] = (r.nextBoolean() ? 1 : -1) * (15 + r.nextDouble() * 165);
        for (int i = 0; i < drvOff.length; i++) if (r.nextDouble() < 0.04) drvOff[i] = (r.nextBoolean() ? 1 : -1) * (15 + r.nextDouble() * 165);
        int N = 20_000; long[] finalWrong = new long[4], regress = new long[4], checks = new long[4], wrongChecks = new long[4], notes = new long[4], badNotes = new long[4];
        long events = 0, dups = 0, attempts = 0;
        for (int n = 0; n < N; n++) {
            List<Ev> ev = journey(r, hubOff, drvOff); events += ev.size(); int last = 0; Set<Integer> seenIds = new HashSet<>();
            for (Ev e : ev) { last = Math.max(last, e.step()); if (!seenIds.add(e.id())) dups++; if (e.type() == 5) attempts++; }
            double end = ev.get(ev.size() - 1).rcvT(); double[] at = new double[20]; for (int i = 0; i < 20; i++) at[i] = r.nextDouble() * end; Arrays.sort(at);
            for (int p = 0; p < 4; p++) {
                Ev shown = null; int maxShown = -1; boolean reg = false; int bestRecv = -1, ci = 0; int lastNoteStep = -1; Set<Integer> noted = new HashSet<>(), applied = new HashSet<>();
                for (Ev e : ev) {
                    if (!applied.add(e.id())) continue;                                 // every policy drops an event id it has already seen
                    while (ci < 20 && at[ci] < e.rcvT()) { checks[p]++; if (shown == null || shown.step() != bestRecv) wrongChecks[p]++; ci++; }
                    bestRecv = Math.max(bestRecv, e.step());
                    if (better(p, e, shown)) {
                        shown = e; if (e.step() < maxShown) reg = true; maxShown = Math.max(maxShown, e.step());
                        int ty = e.type();
                        if ((ty == 1 || ty >= 4) && noted.add(e.id())) { notes[p]++; if (e.step() < lastNoteStep) badNotes[p]++; lastNoteStep = Math.max(lastNoteStep, e.step()); }   // a milestone notification, once per event id
                    }
                }
                while (ci < 20) { checks[p]++; if (shown.step() != bestRecv) wrongChecks[p]++; ci++; }
                if (shown.step() != last) finalWrong[p]++; if (reg) regress[p]++;
            }
        }
        System.out.printf("A. current status: %,d parcels, %,d scan events received (%,d duplicates, %,d failed delivery attempts); 3%% of hub scanners and 4%% of driver handhelds off by 15-180 min%n", N, events, dups, attempts);
        System.out.println("   policy                                  final status wrong   status went backwards   checks wrong   notifications   out of order");
        for (int p = 0; p < 4; p++) System.out.printf("   %-38s %8.2f%%             %8.2f%%           %6.2f%%      %,9d     %,7d%n", POLICY[p], 100.0 * finalWrong[p] / N, 100.0 * regress[p] / N, 100.0 * wrongChecks[p] / checks[p], notes[p], badNotes[p]);
    }
    // ---------- B: delivery promises from lane history ----------
    static int days(Random r, int base, double sigma, boolean skipsSunday, int weekday) {
        double hours = 24 * base * Math.exp(sigma * r.nextGaussian()); int d = Math.max(1, (int) Math.ceil(hours / 24));
        if (skipsSunday) { int sundays = 0; for (int k = 1; k <= d; k++) if ((weekday + k) % 7 == 6) sundays++; d += sundays; }   // weekday 0 = Monday
        return d;
    }
    static int quant(List<Integer> v, double q) { List<Integer> s = new ArrayList<>(v); Collections.sort(s); return s.get(Math.min(s.size() - 1, (int) Math.ceil(q * s.size()) - 1)); }
    static void partB() {
        Random r = new Random(842); int L = 60, H = 350, T = 350; String[] name = { "lane mean (rounded up)", "lane p50", "lane p80", "lane p95", "lane and weekday p80" };
        long[] onTime = new long[5], promised = new long[5], late2 = new long[5]; long tests = 0;
        for (int l = 0; l < L; l++) {
            int base = 1 + r.nextInt(4); double sigma = 0.1 + r.nextDouble() * 0.25; boolean skip = r.nextDouble() < 0.6;
            List<Integer> hist = new ArrayList<>(); List<List<Integer>> byDay = new ArrayList<>(); for (int d = 0; d < 7; d++) byDay.add(new ArrayList<>());
            for (int i = 0; i < H; i++) { int wd = r.nextInt(7), d = days(r, base, sigma, skip, wd); hist.add(d); byDay.get(wd).add(d); }
            double mean = hist.stream().mapToInt(x -> x).average().orElse(0);
            for (int i = 0; i < T; i++) {
                int wd = r.nextInt(7), d = days(r, base, sigma, skip, wd); tests++;
                int[] pr = { (int) Math.ceil(mean), quant(hist, 0.5), quant(hist, 0.8), quant(hist, 0.95), byDay.get(wd).isEmpty() ? quant(hist, 0.8) : quant(byDay.get(wd), 0.8) };
                for (int p = 0; p < 5; p++) { promised[p] += pr[p]; if (d <= pr[p]) onTime[p]++; if (d >= pr[p] + 2) late2[p]++; }
            }
        }
        System.out.printf("B. delivery promises: %d lanes (1-4 days, spread 0.10-0.35, 60%% with no Sunday sort), %d past shipments per lane, %,d new ones%n", L, H, tests);
        System.out.println("   promise from                   delivered by the promise   mean promise   2+ days late");
        for (int p = 0; p < 5; p++) System.out.printf("   %-30s %8.1f%%              %5.2f days    %5.2f%%%n", name[p], 100.0 * onTime[p] / tests, (double) promised[p] / tests, 100.0 * late2[p] / tests);
    }
    // ---------- C: caching the tracking page ----------
    static void partC() {
        Random r = new Random(843); int N = 50_000; String[] name = { "no cache", "TTL 1 min", "TTL 15 min", "delete on event (TTL 1 day)" }; double[] ttl = { 0, 1, 15, 1440 };
        long reads = 0; long[] db = new long[4], stale = new long[4]; double[] staleMin = new double[4];
        for (int n = 0; n < N; n++) {
            List<Double> evT = new ArrayList<>(); double t = 0; evT.add(t); t += 60 + r.nextDouble() * 540; evT.add(t);
            int hubs = 2 + r.nextInt(4); for (int h = 0; h < hubs; h++) { t += 120 + r.nextDouble() * 600; evT.add(t); t += 30 + r.nextDouble() * 210; evT.add(t); }
            t += 240 + r.nextDouble() * 660; double ofd = t; evT.add(t); t += 60 + r.nextDouble() * 420; double del = t; evT.add(t);
            double[] rd = new double[16];
            for (int i = 0; i < 6; i++) rd[i] = r.nextDouble() * (del + 1440);    // shoppers now and then
            for (int i = 6; i < 16; i++) rd[i] = ofd + r.nextDouble() * (del + 60 - ofd);   // delivery day: refreshes and merchant polls
            Arrays.sort(rd); reads += 16;
            for (int p = 0; p < 4; p++) {
                int ei = 0, version = 0, cached = -1; double cachedAt = 0;
                for (double x : rd) {
                    while (ei < evT.size() && evT.get(ei) <= x) { version = ei + 1; if (p == 3) cached = -1; ei++; }   // each event applied; delete-on-event drops the cached copy
                    boolean hit = cached >= 0 && x - cachedAt < ttl[p];
                    if (!hit) { db[p]++; cached = version; cachedAt = x; }
                    else if (cached < version) { stale[p]++; staleMin[p] += x - evT.get(cached); }   // how long ago the first newer event happened
                }
            }
        }
        System.out.printf("C. tracking-page cache: %,d parcels, %,d reads (10 of each parcel's 16 on its delivery day)%n", N, reads);
        System.out.println("   policy                          reads to the database   stale reads   mean staleness of a stale read");
        for (int p = 0; p < 4; p++) System.out.printf("   %-31s %8.1f%%             %6.2f%%     %s%n", name[p], 100.0 * db[p] / reads, 100.0 * stale[p] / reads, stale[p] == 0 ? "-" : String.format("%.1f min", staleMin[p] / stale[p]));
    }
    public static void main(String[] a) { partA(); partB(); partC(); }
}
```

Real output (JDK 21):

```text
A. current status: 20,000 parcels, 226,498 scan events received (4,430 duplicates, 1,157 failed delivery attempts); 3% of hub scanners and 4% of driver handhelds off by 15-180 min
   policy                                  final status wrong   status went backwards   checks wrong   notifications   out of order
   last arrived wins                          0.31%                 5.00%             0.53%         62,266          68
   latest event time wins                     0.53%                 0.00%             0.07%         61,809           0
   event time + delivered wins, final         0.00%                 0.00%             0.07%         61,915           0
   + clamp timestamps to receive time         0.00%                 0.02%             0.06%         61,917           0
B. delivery promises: 60 lanes (1-4 days, spread 0.10-0.35, 60% with no Sunday sort), 350 past shipments per lane, 21,000 new ones
   promise from                   delivered by the promise   mean promise   2+ days late
   lane mean (rounded up)             87.8%               3.65 days     1.84%
   lane p50                           73.0%               3.20 days     5.05%
   lane p80                           90.4%               3.77 days     1.40%
   lane p95                           98.7%               4.55 days     0.17%
   lane and weekday p80               94.0%               3.74 days     1.77%
C. tracking-page cache: 50,000 parcels, 800,000 reads (10 of each parcel's 16 on its delivery day)
   policy                          reads to the database   stale reads   mean staleness of a stale read
   no cache                           100.0%               0.00%     -
   TTL 1 min                           97.9%               0.00%     0.3 min
   TTL 15 min                          78.3%               0.69%     5.0 min
   delete on event (TTL 1 day)         30.6%               0.00%     -
```

- **Last arrived wins (A):** 5.00% of parcels showed a status that went backwards (for example, an offline handheld's "picked up" arriving after the parcel had reached a hub), and 0.31% ended on the wrong status (a late scan arriving after delivered). It also sent 68 notifications in the wrong order.
- **Latest event time wins:** no status went backwards, but 0.53% of parcels ended on the wrong final status: a fast clock at a delivery station stamps "out for delivery" later than the real "delivered", or a slow handheld stamps "delivered" too early, and the time rule then refuses delivered.
- **Delivered always wins and is final:** 0 wrong final statuses and 0.07% of checks wrong mid-journey (skewed hub clocks between two hubs). Real systems use more such rules (as I know it): a later facility in the planned route beats an earlier one, exceptions don't override delivered, and "delivered" can be undone only by a manual correction.
- **Clamping timestamps to the receive time** (no event can have happened after the server got it) fixed some fast clocks (0.06% of checks wrong) but sent 0.02% of parcels backwards: once two events are clamped, their order is the order of arrival again. Better: estimate each device's offset from its online uploads and correct by it (practice C6), and flag devices that drift.
- **Duplicates:** 4,430 of the 226,498 events received were resent copies; every policy drops an event id it has seen, which makes the whole pipeline safe to retry.
- **A failed attempt is a real step back:** "attempted" after "out for delivery", then "out for delivery" again the next day; event time handles it, a rule like "status rank never decreases" would not.
- **Recompute, don't patch:** keep the parcel's events (a few dozen at most) and derive the status from all of them each time; a late event is then just another input, and changing a rule only needs a replay.

## 9. Deep dive: delivery promises and ETAs
> **In one line:** promise a high quantile of the lane's history, by weekday, and say which quantile you chose; then update the ETA at each scan.
>
> **Picture:** a timetable that says "usually 3 days, almost always by 4", with a footnote for parcels sent on Fridays.

- **The median is a coin toss (B):** promising the lane's median kept the promise only 73.0% of the time, with 5.05% late by 2 or more days; the mean rounded up kept 87.8%.
- **Quantiles over whole days overshoot:** p80 kept 90.4%, not 80%, because transit is counted in whole days and the 80th percentile day already covers more than 80%; check the on-time rate you actually get, not the quantile's name.
- **Weekday matters:** p80 per lane and weekday kept 94.0% with a shorter mean promise (3.74 against 3.77 days): a Friday shipment on a lane with no Sunday sort needs a day more, a Monday one doesn't. It had more parcels 2+ days late (1.77% against 1.40%), probably because each weekday has only about 50 past shipments per lane, so its quantile is noisier; real systems pool sparse cells with their neighbours.
- **p95 is safe and slow:** 98.7% on time at 4.55 days; a business choice between conversion (shorter promises sell) and trust (late parcels cost support calls and refunds).
- **Update as it moves:** after each scan, ETA = event time + the remaining-time distribution from that facility for this lane (or from a model trained on the same features); show a day, then a time window on delivery day once the van is loaded and the stop order is known.
- **Seasonality and incidents:** recompute daily, weight recent weeks more, and add manual adjustments for storms and holiday peaks; never let a stale model promise December parcels with October's speed.

## 10. Deep dive: the read path and caching
> **In one line:** delete the cached copy on every status change and give it a long TTL; a short TTL alone saves almost nothing, because each parcel is read only a few times.
>
> **Picture:** the counter's photocopy of a front sheet, thrown away the moment the clerk changes the original.

- **A TTL of a minute is useless here (C):** 97.9% of reads still went to the database: a parcel's 16 reads are spread over days, so a copy is rarely still fresh when the next read comes. 15 minutes saved 22% of reads but 0.69% of reads were stale, by 5.0 minutes on average: exactly the "it says out for delivery but the driver says delivered" complaint.
- **Delete on event:** 30.6% of reads went to the database and none were stale: the copy lives until the parcel changes. The usual race (a reader fills the cache with the old value just after the delete) needs a version check or a second delete after a short delay (Day 49); the parcel record's `version` makes it easy.
- **Where the load is:** most reads are for parcels due today; warm the cache for parcels loaded on vans in the morning, and serve history from the event store only on demand.
- **Edge caching:** a CDN can cache public tracking responses for a few seconds to absorb refresh storms on one popular number (a celebrity's parcel, a viral tweet), without hurting freshness much.
- **Merchant polling:** merchants polling every parcel every few minutes are most of the read load in many systems; give them webhooks and a batch API, and rate-limit polling per key.

## 11. Deep dive: notifications and merchant webhooks
> **In one line:** notify once per milestone and event id, never out of order, outside quiet hours; deliver webhooks in order per parcel with retries and backoff.
>
> **Picture:** a post-out room with a ledger of what each person has already been told.

- **Once per milestone:** the notifier records `(tracking_number, milestone, event_id)` before sending; a redelivered `status_changed` message finds the record and does nothing. In A, the event-time policies sent no notification out of order; arrival order sent 68.
- **Don't notify what you'll take back:** hold "out for delivery" for a parcel that has already been reported delivered; for a status that might be corrected soon (an exception from a partner known to be noisy), wait a few minutes.
- **Quiet hours and channels:** SMS and push at night only for delivery-day news the user asked for; group several milestones into one message when they arrive together (a batch upload).
- **Webhooks per merchant:** a queue per merchant (or per merchant and partition), signed requests (Day 40), retries with exponential backoff and jitter (Day 9), a dead-letter state after about a day, and a per-merchant rate limit so one slow endpoint doesn't hold the others back. Carry `sequence` (the parcel's version) so the merchant can drop an older update that arrives after a newer one.
- **Replay:** let merchants ask for all events since a time; a webhook system will drop some calls eventually, and the merchant needs a way to catch up.

## 12. Deep dive: the cost of applying an event, timed
> **In one line:** in memory, applying a scan costs tens of nanoseconds whichever way you keep the state; the costs that matter are the database write per event and the memory of a global dedupe set.
>
> **Picture:** the clerk's own pen strokes are quick; the filing cabinet and the post are what take the time.

```java
import java.util.*;

public class TrackBench {                                                       // Day 84, timed: what applying one scan event costs in memory, three ways
    static final int P = 200_000, E = 2_000_000;                                // parcels, events (10 per parcel, shuffled a little, 2% duplicates)
    static final long[] parcel = new long[E], evId = new long[E], time = new long[E]; static final int[] type = new int[E];
    static final class Latest { long id, t; int type; }                         // only what the tracking page shows
    static final class History { long[] ids = new long[4], ts = new long[4]; int n; }   // every event, sorted by time
    static long latestOnly() {
        HashMap<Long, Latest> m = new HashMap<>(P * 2); long changed = 0;
        for (int i = 0; i < E; i++) {
            Latest s = m.computeIfAbsent(parcel[i], k -> new Latest());
            if (s.type != 6 && (type[i] == 6 || time[i] > s.t)) { s.id = evId[i]; s.t = time[i]; s.type = type[i]; changed++; }
        }
        return changed;
    }
    static long sortedHistory() {
        HashMap<Long, History> m = new HashMap<>(P * 2); long kept = 0;
        for (int i = 0; i < E; i++) {
            History h = m.computeIfAbsent(parcel[i], k -> new History()); boolean dup = false;
            for (int k = 0; k < h.n; k++) if (h.ids[k] == evId[i]) { dup = true; break; }   // a parcel has few events: a scan is cheap
            if (dup) continue;
            if (h.n == h.ids.length) { h.ids = Arrays.copyOf(h.ids, h.n * 2); h.ts = Arrays.copyOf(h.ts, h.n * 2); }
            int at = h.n; while (at > 0 && h.ts[at - 1] > time[i]) { h.ids[at] = h.ids[at - 1]; h.ts[at] = h.ts[at - 1]; at--; }   // insertion: usually already at the end
            h.ids[at] = evId[i]; h.ts[at] = time[i]; h.n++; kept++;
        }
        return kept;
    }
    static long globalDedupe() {
        HashSet<Long> seen = new HashSet<>(E * 2); HashMap<Long, Latest> m = new HashMap<>(P * 2); long changed = 0;
        for (int i = 0; i < E; i++) {
            if (!seen.add(evId[i])) continue;                                   // one set of every event id ever seen
            Latest s = m.computeIfAbsent(parcel[i], k -> new Latest());
            if (s.type != 6 && (type[i] == 6 || time[i] > s.t)) { s.id = evId[i]; s.t = time[i]; s.type = type[i]; changed++; }
        }
        return changed;
    }
    public static void main(String[] a) {
        Random r = new Random(844); int i = 0;
        for (int step = 0; i < E; step++) for (int p = 0; p < P && i < E; p++) {     // parcels advance together; 2% of events are resent copies
            int k = step % 10; boolean dup = k > 0 && r.nextDouble() < 0.02;
            parcel[i] = p; evId[i] = (long) p * 16 + (dup ? k - 1 : k); time[i] = (long) step * 1000 + r.nextInt(1500); type[i] = k == 9 ? 6 : Math.min(k, 5); i++;
        }
        double[] t = new double[3]; long sink = 0;
        for (int round = 0; round < 8; round++) {                               // 8 rounds; the first 3 warm up and are not counted
            long t0 = System.nanoTime(); sink += latestOnly(); long t1 = System.nanoTime(); sink += sortedHistory(); long t2 = System.nanoTime(); sink += globalDedupe(); long t3 = System.nanoTime();
            if (round >= 3) { t[0] += (t1 - t0) / (double) E; t[1] += (t2 - t1) / (double) E; t[2] += (t3 - t2) / (double) E; }
        }
        System.out.printf("%,d events for %,d parcels, applied in memory, ns per event:%n", E, P);
        System.out.printf("  latest status only (one small record per parcel): %.1f ns%n", t[0] / 5);
        System.out.printf("  full history kept sorted, duplicates found by scanning the parcel's events: %.1f ns%n", t[1] / 5);
        System.out.printf("  latest status + one global set of every event id: %.1f ns%n", t[2] / 5);
        System.out.println("check: " + (sink > 0 ? "all three applied events" : "?"));
    }
}
```

Real output (JDK 21):

```text
2,000,000 events for 200,000 parcels, applied in memory, ns per event:
  latest status only (one small record per parcel): 22.6 ns
  full history kept sorted, duplicates found by scanning the parcel's events: 54.1 ns
  latest status + one global set of every event id: 47.3 ns
check: all three applied events
```

- **Over 7 runs,** ns per event for 2,000,000 events over 200,000 parcels:

  | Way of applying an event | ns per event |
  |---|---|
  | update a small latest-status record | 20–40 |
  | keep the parcel's whole history sorted, finding duplicates by scanning it | 51–68 |
  | latest-status record plus a global set of every event id | 44–56 |

- **All are tiny next to the load:** 13,889 events a second at peak at even 100 ns is 0.14% of one core. A real consumer spends its time on the event store write and the parcel update (a millisecond or so each, batched), so the design question is the number of writes, not the CPU.
- **Per parcel beats global for dedupe:** a parcel has a few dozen events, so scanning them is cheap and the check lives with the data; a global set of every event id grows without end (250 million a day) and must be expired, sharded and replicated. Keying idempotency by `(tracking_number, event_id)` in the event store's primary key does the same job durably.
- **History is worth keeping:** keeping and sorting the history costs more than patching one record (51–68 against 20–40 ns), and buys correct handling of late events, rule changes and support views.
- **One machine's numbers:** the box is shared, and these loops allocate (boxing `Long` keys), so the ranges are wide; the shapes are the point.

## 13. Partners, returns, history and failures
> **In one line:** adapt every partner to one event model, treat returns as a new journey linked to the old, age the history out to cheap storage, and design each failure to degrade one feature, not tracking as a whole.
>
> **Picture:** translators for foreign diaries, a second diary for the trip back, and a cellar for old diaries.

- **Partner carriers and last-mile companies:** an adapter per partner maps their codes to our event types and their times to UTC with an offset; poll partners that can't push, with a budget per partner; mark partner events so the rules can trust them less.
- **Multi-piece shipments:** one tracking number per piece plus a master; the master's status is the least advanced piece's until all are delivered.
- **Returns:** a new journey with its own tracking number, linked to the original; the original ends with "returned to sender" if it never arrived.
- **History storage:** recent events in the hot store; after delivery plus 90 days, compact to object storage in columnar files for claims and analytics (Day 74).
- **Failures:**
  - **Ingest down:** devices buffer and retry (they already must, for dead zones); the backlog arrives late, which the rules of section 8 handle.
  - **Status service behind:** the tracking page shows "last updated" time honestly; reads keep working from the cache and store.
  - **Cache down:** the parcel store must take the read load for a while: size it for that, or shed merchant polling first.
  - **A bad partner feed** (a burst of wrong "delivered"): per-partner circuit breakers and anomaly alerts on milestone rates; corrections replay the parcel's events with the bad ones excluded.
- **Privacy:** show city-level location and the delivery photo only to the recipient; delete addresses and photos on schedule.

## 14. Java built-ins used today, explained
> **In one line:** records for events, maps and sets for state and dedupe, a sorted insert, seeded randomness, and the clock.
>
> **Picture:** the clerk's desk tools.

- **`record Ev(...)`:** an immutable event with generated `equals`, `hashCode` and accessors (`e.recT()`).
- **`HashMap.computeIfAbsent(key, k -> new Latest())`:** get or create the per-parcel state in one call; **`HashSet.add`** returns `false` for an id already present, which is the whole dedupe check.
- **`Comparator.comparingDouble(Ev::rcvT)`:** sorts events into arrival order for the simulation.
- **`Arrays.copyOf`** to grow a primitive array, and an insertion step that shifts larger timestamps right: the sorted history, usually appended at the end.
- **`java.util.Random(seed)`** with `nextGaussian()` for lognormal delays and spreads: the same seed gives the same simulation, which is why the outputs have stable md5s.
- **`System.nanoTime()`:** for the timings; **`String.format` / `printf`** with `%,d` for readable tables.
- **In a real service:** `java.time.Instant` and `ZoneId` for event times (store UTC, show local), `ConcurrentHashMap` in a multi-threaded consumer, and the JDK `HttpClient` for webhooks (backend Day 41).

## 15. Common mistakes
> **In one line:** trusting arrival order or device clocks, caching with only a TTL, and notifying on every change.
>
> **Picture:** the clerk's complaint file.

1. **Showing the last event received:** 5.00% of parcels went backwards in A.
2. **Trusting device timestamps blindly:** 0.53% ended on the wrong final status.
3. **No idempotency on ingestion:** retries and resent batches (2% here) become duplicate events and duplicate notifications.
4. **Status as a single mutable field with no history:** a late event can't be placed, and a rule change can't be replayed.
5. **Promising the median:** kept 73.0% of the time.
6. **Reading p80 as "80% on time":** with whole days it was 90.4%; measure the result.
7. **Short-TTL cache for per-parcel data:** 1 minute saved 2% of reads; 15 minutes served stale "out for delivery" after delivery.
8. **Notifying on every status change:** batch uploads cause bursts and out-of-order messages; notify once per milestone and event id.
9. **One shared webhook queue:** one merchant's dead endpoint delays everyone's updates.
10. **A global dedupe set kept forever:** 250 million ids a day; key idempotency by parcel instead.
11. **Exposing exact location or the delivery photo to anyone with the number.**

## 16. Every-corner checklist
> **In one line:** tick each before you call the design done.
>
> **Picture:** the clerk's inspection form.

- [ ] Every event has an id; ingestion, the event store and the notifier are idempotent on it.
- [ ] Events are partitioned by tracking number, so one consumer applies one parcel's events.
- [ ] The status is recomputed from the parcel's events by event time plus explicit rules (delivered wins and is final; manual corrections override).
- [ ] Device clock offsets are estimated and drifting devices flagged; times stored in UTC with the offset.
- [ ] Late events (hours) and backlogs after outages are handled and tested.
- [ ] Promises from a measured quantile per lane, service and weekday; on-time rate monitored per lane.
- [ ] Cache deleted on each status change, with a version check against stale fills; TTL only as a backstop.
- [ ] Notifications once per milestone, in order, respecting quiet hours.
- [ ] Webhooks queued per merchant with backoff, signatures, a sequence number and replay.
- [ ] Reads rate-limited per key; tracking numbers not guessable; privacy of location and photos.
- [ ] History aged out to cheap storage; retention and deletion schedules.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the clerk's FAQ.

1. **How do you handle out-of-order events?** Store all events per parcel and recompute the status by event time, with rules that override time where the domain demands it (delivered wins and is final); arrival order sent 5.00% of parcels backwards here.
2. **What if a device clock is wrong?** Don't trust it blindly: a fast station clock left 0.53% of parcels on the wrong final status. Clamp to the receive time, estimate per-device offsets from online uploads, flag drifting devices, and keep the status rules as a safety net.
3. **How do you avoid duplicate events and notifications?** An event id from the device, kept until the `202`; idempotent writes keyed by `(tracking_number, event_id)`; a `notifications_sent` record per milestone.
4. **How do you partition?** By tracking number, in the log and in the stores: one parcel's events go to one consumer in order, and lookups go to one shard.
5. **How do you compute the delivery promise?** A quantile of past transit days for the lane, service and ship weekday, recomputed daily; check the on-time rate it really gives (p80 gave 90.4% with whole days), then update the ETA at each scan.
6. **How do you serve 20,000 lookups a second?** A cache in front of a key-value store of current status, deleted on each change; most lookups are for parcels due today, and merchants move to webhooks and batch lookups.
7. **Why not a short TTL?** Each parcel is read rarely; a 1-minute TTL still sent 97.9% of reads to the database, a 15-minute one served stale statuses. Delete on change sent 30.6%, none stale.
8. **How do webhooks stay reliable?** A queue per merchant, retries with backoff and jitter, signatures, a sequence number per parcel, a dead-letter state and replay.
9. **What does applying an event cost?** Tens of nanoseconds in memory (20–40 ns for a latest-status record); the database write is what you size for.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the clerk's incident log.

1. **"Customers see 'in transit' after 'delivered'."** The status follows arrival order, or the delivered rule is missing; check the parcel's events by receive time and the rules engine.
2. **"Parcels show delivered before they left the depot."** A device with a fast or slow clock, or a partner sending a wrong code; check `event_time − received_time` for the device and the partner's mapping.
3. **"Duplicate 'out for delivery' texts."** The notifier isn't idempotent per milestone and event id, or a batch upload replayed events; check `notifications_sent`.
4. **"The tracking page lags the driver's app by 15 minutes."** A TTL cache with no delete on change; or the status consumer is behind (check the log's lag per partition).
5. **"On-time rate dropped to 60% on one lane in December."** The promise uses stale history; recompute with recent weeks and holiday adjustments.
6. **"One merchant's webhooks are a day behind."** Their endpoint is slow or failing and their queue backs up; check per-merchant retries and that other merchants aren't affected.
7. **"Lookups spiked 10× at 9 a.m."** Delivery-day refreshes plus merchant polling; warm the cache for vans loaded this morning and rate-limit polling keys.
8. **"After an outage, everything went 'delayed' and then jumped."** A backlog arrived; the rules applied it correctly, but the notifier sent a burst: collapse milestones that arrive together.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the trainee clerk's first week and pocket card.

- **Practice:** [Day 84 practice problems](day-84-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (the current status from late, duplicate and skewed events, a delivery promise from a lane's history, a cache deleted on each event, notifications once per milestone with quiet hours, a webhook retry schedule per merchant, and flagging devices whose clocks are off).
- **Quick revision:**
  - Partition by tracking number; idempotent on event id everywhere.
  - Status = all events by event time + rules (delivered wins and is final); never arrival order.
  - Device clocks lie: clamp, estimate offsets, flag drift.
  - Promise = a measured quantile per lane and weekday; ETA updated at each scan.
  - Cache deleted on change; TTL only as a backstop.
  - Notifications once per milestone, in order; webhooks per merchant with backoff and replay.
