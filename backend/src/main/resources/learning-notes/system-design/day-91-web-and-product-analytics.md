# System Design Day 91: Web and Product Analytics, like Google Analytics, Mixpanel, Amplitude or PostHog (30,000,000 daily users sending 60 events each is 1,800,000,000 events a day, 62,500 a second at the peak and 90 GB a day once columnar; in a seeded run, computing sessions as events arrived dropped 1.06% of events and got only 85.2% of sessions exactly right with no allowance for late events, against 100% with an hour's allowance and results 90 minutes later; summing daily actives overstated weekly actives 2.73 times while a 16 KB HyperLogLog was off by 1.71%; sampling 10% of events instead of 10% of users found 0 of 5,461 complete funnels)

**Goal:**
- Design an **analytics platform**: SDKs in apps and web pages send events (page views, clicks, purchases); the platform stores them and answers questions like "daily active users by country", "how many sessions", "what share of people who viewed a product bought it within an hour", "how many of the users who signed up in week 1 came back in week 4".
- Know the trade-offs: raw events against pre-aggregated rollups; exact distinct counts against sketches (HyperLogLog); computing sessions as events stream in against recomputing them in a batch; waiting for late events against fresh results; sampling users against sampling events; at-least-once delivery against duplicates.
- Ready for: "Design Google Analytics", "Design a product analytics tool like Mixpanel", "How do you count unique visitors across days?", "How do you compute sessions with late mobile events?", "How do you build funnels and retention at this scale?", "Why is my weekly active count wrong?", "Row store or column store for analytics?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real analytics product, SDK or database was involved: traffic, behaviour and costs are assumptions fed to arithmetic or seeded simulations. What I say about real products (Google Analytics 4, Mixpanel, Amplitude, PostHog, ClickHouse, Druid, Pinot, BigQuery, Kafka, Flink) is as I know it.
- `AnalyticsEstimates` and `AnalyticsSim` print the same output every run: the same md5 on 6 runs (`5f2ca6eb` and `3888c6e1`), and the pasted outputs are a 7th.
- `AnalyticsBench` times four hot paths on one thread; its numbers are ranges over 7 runs (6 before the build plus the one pasted), and every run checks itself (the row and column scans must give the same total; the distinct, session and duplicate counts are the same on every run).
- **The simulations (`AnalyticsSim`, seed 91):**
  - **A, sessions as events arrive:** 20,000 users, 1 to 4 visits each in one day, 2 to 31 events a visit, mostly about a minute apart with a 10–40 minute pause 3% of the time. 90% of events arrive within 5 seconds, 8% within 2 minutes, 2% between 2 and 60 minutes late (phones offline). A session ends after 30 minutes without events. The truth is computed from the complete, sorted data (what a nightly batch job would do); the streaming version processes events in arrival order with a watermark (the latest event time seen, minus an allowed lateness), merges sessions as events come, emits a session when the watermark passes its end plus 30 minutes, and drops events whose session was already emitted.
  - **B, unique users over a week:** 1,000,000 users; each has a fixed "loyalty" (a random number cubed, so most rarely return) and is active on a day with probability 0.8 × loyalty. Exact `HashSet`s against my HyperLogLog (64-bit SplitMix hash, the standard raw estimator and the small-range correction).
  - **C, a funnel:** 50,000 users view a product; 30% add it to the cart, 60% of those check out, 70% of those buy (40% in a small market that is 1% of users); 10% are 8 times slower; 3% of the others buy without a cart, and 4% of carts were filled before the view. The funnel needs the four steps in order within 60 minutes of the view.
  - **D, sampling 10%:** by a hash of the user id against keeping each event at random.
  - **E, duplicates:** 2,000,000 events; 3% are sent twice and 0.5% three times by client retries, 90% of copies within a minute and the rest within 20 minutes. Deduplication remembers event ids for 0, 1 minute, 5 minutes or 1 hour.
- **What I changed after a run:**
  - Part A first counted an event as "out of order" if any event, from any user, had a later time before it; 83.3% of events qualified, which says nothing about sessions. It now counts events that arrive after a later event of the same user (6.9%).
  - The streaming sessionizer's merge first made one pass over a user's open sessions; a late event can bridge two sessions, so it now merges until nothing changes. The printed numbers did not change.
  - I added the line showing that a sketch fed the whole week has the same registers as the union of the 7 daily sketches, and renamed part D's "purchases" to "complete funnels", which is what it counts. The md5 above is from after these changes.
  - `AnalyticsBench` first ran with 10,000,000 row objects (22 s, 9.8 s of it system time) and with event times so far apart that almost every event started a session; it now uses 5,000,000 rows and closer times. All 7 timed runs were made after that change.
- **What the runs showed:**
  - **Sizing:** 1,800,000,000 events a day, 20,833 a second on average and 62,500 at the peak, 31.3 MB/s; 900 GB a day as JSON, 90 GB columnar, 106.7 TB for 13 months with 3 replicas. Daily active users by country over 30 days scans 378 GB in 3 columns (1.9 s on 200 cores) against 27 TB in a row store.
  - **A:** 6.9% of events arrived after a later event of the same user. With no allowed lateness, 1.06% of events were dropped and 85.2% of the 53,163 sessions came out exactly right; 5 minutes, 0.87% and 87.6%; 1 hour, nothing dropped and 100%, but results came 90 minutes after a session's last event instead of 30, and twice as many sessions were held open at the peak (4,613 against 2,132).
  - **B:** HyperLogLog at p = 14 was within 0.69% on every day; the union of 7 daily sketches was off by 1.71% for the week (512,224 users), and the sum of daily actives (1,399,767) was 2.73 times the truth.
  - **C:** 10.92% converted in order within an hour; counting users who did each step at all gave 14.72%.
  - **D:** a 10% user sample gave 10.88% conversion; a 10% event sample kept 0 complete funnels of 5,461. The small market's 535 users (4.9% convert) became 63 users (9.5%) in the user sample.
  - **E:** 3.83% of messages were duplicates; remembering ids for 1 minute left 0.373%, for 1 hour none, with 83,953 ids held at the peak.
  - **Timed (one thread, million a second):** HyperLogLog add 473–557, `HashSet<Long>` add 7.7–10.5; sessionizing an in-order stream 9.3–12.8 events; a filtered sum over row objects 157–206 rows against two primitive columns 1,442–2,691 (9.2–13.1 times); dedupe against the last 100,000 ids 13.3–19.3.
- It builds on Day 6 (message queues), Day 26 (ad click aggregation), Day 47 (like and view counters: HyperLogLog), Day 52 (centralised logging), Day 56 (experimentation platform), Day 69 (batch processing), Day 70 (stream processing) and Day 72 (columnar analytics database).

---

## 1. The problem
> **In one line:** billions of small, append-only facts arrive a little late and sometimes twice; store them cheaply, and answer questions about people, sessions and journeys in seconds.
>
> **Picture:** a shop with a counter at the door, a clicker for every aisle and a notebook of receipts; at night someone adds it all up, and the owner wants the numbers by morning, or better, right now.

- **What product teams ask:** active users per day, week and month; page views and events by page, country, device and campaign; sessions and their length; funnels (view → cart → checkout → purchase); retention (of the people who signed up in week 1, how many were active in week 4); paths; breakdowns by any property.
- **What makes it hard:**
  - **Volume:** a big app sends billions of events a day; storing JSON as rows and scanning it for every chart would cost terabytes per query.
  - **Distinct counts:** unique users don't add up across days, pages or countries; you can't sum them.
  - **Time:** events arrive late (phones offline, batching, retries), and a session or funnel depends on the order of a user's events, not the order they arrived.
  - **Duplicates and loss:** SDKs retry; ad blockers and closed tabs lose events.
  - **Flexible questions:** people slice by properties nobody planned, so not everything can be pre-aggregated.
- **Out of scope today:** A/B test statistics (Day 56), ad click billing (Day 26), logs and traces (Days 52 and 44), the column store's internals (Day 72).

## 2. Key definitions
> **In one line:** event, user and anonymous id, session, DAU/WAU/MAU, funnel, retention cohort, rollup, sketch, watermark, allowed lateness, sampling.
>
> **Picture:** the labels in the shop's notebook.

- **Event:** one fact: `event name`, `timestamp` (client time and server receive time), `user id` or `anonymous id`, `event id`, and properties (page, product, price, device, country, campaign).
- **Anonymous id and identify:** a random id stored on the device before login; when the user logs in, `identify` links the anonymous id to the user id, so events before and after belong to one person.
- **Session:** a run of one user's events with no gap of 30 minutes or more (Google Analytics' default timeout is 30 minutes, as I know it).
- **DAU / WAU / MAU:** distinct users active in a day, 7 days or 30 days. They are not sums of each other.
- **Funnel:** an ordered list of steps; a user converts if they do the steps in order within a window.
- **Retention cohort:** users grouped by the day or week they first appeared; retention on day N is the share of the cohort active on day N.
- **Rollup (pre-aggregation):** counts and sums grouped by fixed dimensions (day, page, country), computed once at ingest or in a batch.
- **Sketch:** a small summary that answers a question approximately; **HyperLogLog** estimates distinct counts in a few KB and can be merged.
- **Watermark:** a stream processor's estimate of "all events up to this time have arrived"; **allowed lateness** is how long after that it still accepts a late event.
- **Sampling:** answering from a fraction of the data; **user sampling** keeps all events of some users, **event sampling** keeps some events of everyone.

## 3. Step 1: requirements
> **In one line:** accept every event cheaply, answer standard charts in seconds and flexible questions in tens of seconds, count people correctly, and never double-count.
>
> **Picture:** the shop owner's wish list.

- **Functional:**
  - SDKs for web, iOS, Android and servers: track, identify, batch, retry, work offline.
  - Ingest: validate, enrich (country from IP, device from user agent), deduplicate, store.
  - Standard reports: active users, events, sessions, top pages, sources, devices.
  - Flexible queries: any event, any property breakdown, funnels, retention, paths, cohorts of users.
  - Real-time view: "users in the last 30 minutes".
  - Data controls: delete a user's data (GDPR/DPDP), consent, IP anonymisation, retention limits.
- **Non-functional:**
  - **Ingest:** 62,500 events a second at the peak (section 4), more during a launch, and the collector must never slow the app down.
  - **Freshness:** real-time counts within a minute; sessions, funnels and retention final within a few hours (late events).
  - **Queries:** standard charts under 2 s; ad hoc queries over 30 days within 10–30 s.
  - **Correctness:** distinct counts within about 1–2% are fine for charts; billing-grade counts (if any) are exact.
  - **Cost:** storage per event in single-digit bytes after compression; keep 13 months.

## 4. Step 2: estimates
> **In one line:** 1.8 billion events a day, 62,500 a second at the peak; 90 GB a day columnar; a 30-day query scans 378 GB in 3 columns, not 27 TB of rows; sketches turn distinct counts into megabytes.
>
> **Picture:** the back of the envelope.

```java
public class AnalyticsEstimates {                                               // System Design Day 91: sizing a web and product analytics platform (all inputs are assumptions)
    static void line(String what, String value) { System.out.printf("%-72s %s%n", what, value); }
    public static void main(String[] args) {
        double dau = 30e6, perUser = 60, peakFactor = 3, eventBytes = 500, compress = 10, months = 13, replicas = 3;
        System.out.println("== Ingestion ==");
        double perDay = dau * perUser, avg = perDay / 86_400;
        line(String.format("events a day (%,.0f daily users x %.0f events)", dau, perUser), String.format("%,.0f", perDay));
        line(String.format("events a second: average, and peak at %.0fx", peakFactor), String.format("%,.0f average, %,.0f peak", avg, avg * peakFactor));
        line(String.format("collector bandwidth at the peak (%.0f B an event as JSON)", eventBytes), String.format("%.1f MB/s", avg * peakFactor * eventBytes / 1e6));
        double perCore = 20_000;
        line(String.format("collector cores at %,.0f events/s a core, x2 headroom", perCore), String.format("%.1f (%.0f with headroom)", avg * peakFactor / perCore, Math.ceil(2 * avg * peakFactor / perCore)));
        double batch = 20;
        line(String.format("HTTP requests a second if the SDK batches %.0f events", batch), String.format("%,.0f at the peak", avg * peakFactor / batch));
        System.out.println("\n== Storage ==");
        double rawDay = perDay * eventBytes, colDay = rawDay / compress;
        line("raw JSON a day", String.format("%.0f GB", rawDay / 1e9));
        line(String.format("columnar, compressed %.0fx", compress), String.format("%.0f GB a day", colDay / 1e9));
        line(String.format("kept %.0f months, x%.0f replicas", months, replicas), String.format("%.1f TB (raw JSON would be %,.0f TB)", colDay * 30.4 * months * replicas / 1e12, rawDay * 30.4 * months * replicas / 1e12));
        double rollRows = 2_000.0 * 6 * 300;
        line("daily rollup: 2,000 pages x 6 platforms x 300 event names, 40 B a row", String.format("%,.0f rows, %.0f MB a day", rollRows, rollRows * 40 / 1e6));
        System.out.println("\n== One query: daily active users by country, last 30 days ==");
        double colBytes = 4 + 1 + 2;                                            // user id (dictionary-encoded), country, day, compressed
        double scan = 30 * perDay * colBytes;
        line(String.format("scan 3 columns (%.0f B an event after encoding), not 40 columns", colBytes), String.format("%.0f GB", scan / 1e9));
        double gbps = 1.0;
        line(String.format("at %.0f GB/s a core: one core / 200 cores", gbps), String.format("%.0f s / %.1f s", scan / 1e9 / gbps, scan / 1e9 / gbps / 200));
        line("the same from per-day HLL sketches: 30 days x 200 countries x 16 KB", String.format("%.0f MB to read and merge", 30 * 200 * 16_384 / 1e6));
        line("a row store reading all 500 B of every event", String.format("%.0f TB, %.0fx more", 30 * perDay * eventBytes / 1e12, eventBytes / colBytes));
        System.out.println("\n== Unique users per page per day ==");
        double pages = 1e6, avgUniques = 300;
        line(String.format("exact sets: %,.0f pages x %.0f uniques x 8 B ids (x3 for a hash set)", pages, avgUniques), String.format("%.1f GB a day", pages * avgUniques * 8 * 3 / 1e9));
        line("dense HLL at p = 14 for every page (16 KB each)", String.format("%.1f GB a day: worse for small pages", pages * 16_384 / 1e9));
        line("sparse HLL (about 4 B a distinct user until it turns dense)", String.format("%.1f GB a day", pages * avgUniques * 4 / 1e9));
    }
}
```

Real output (JDK 21):

```text
== Ingestion ==
events a day (30,000,000 daily users x 60 events)                        1,800,000,000
events a second: average, and peak at 3x                                 20,833 average, 62,500 peak
collector bandwidth at the peak (500 B an event as JSON)                 31.3 MB/s
collector cores at 20,000 events/s a core, x2 headroom                   3.1 (7 with headroom)
HTTP requests a second if the SDK batches 20 events                      3,125 at the peak

== Storage ==
raw JSON a day                                                           900 GB
columnar, compressed 10x                                                 90 GB a day
kept 13 months, x3 replicas                                              106.7 TB (raw JSON would be 1,067 TB)
daily rollup: 2,000 pages x 6 platforms x 300 event names, 40 B a row    3,600,000 rows, 144 MB a day

== One query: daily active users by country, last 30 days ==
scan 3 columns (7 B an event after encoding), not 40 columns             378 GB
at 1 GB/s a core: one core / 200 cores                                   378 s / 1.9 s
the same from per-day HLL sketches: 30 days x 200 countries x 16 KB      98 MB to read and merge
a row store reading all 500 B of every event                             27 TB, 71x more

== Unique users per page per day ==
exact sets: 1,000,000 pages x 300 uniques x 8 B ids (x3 for a hash set)  7.2 GB a day
dense HLL at p = 14 for every page (16 KB each)                          16.4 GB a day: worse for small pages
sparse HLL (about 4 B a distinct user until it turns dense)              1.2 GB a day
```

- **Ingest is easy, storage and queries are the cost:** 62,500 events a second is 31 MB/s and a few collector cores; batching 20 events a request makes it 3,125 HTTP requests a second. The real work is in storing 1.8 billion events a day and scanning them.
- **Columnar storage** keeps each property in its own compressed column; a query reads only the columns it needs (3 of 40) and compresses well because a column holds similar values (country codes, event names). 10× compression and reading 7 of 500 bytes per event is the difference between 378 GB and 27 TB for one query.
- **Rollups** for standard reports are tiny (144 MB a day here) and answer in milliseconds; raw events are kept for flexible questions.
- **Distinct counts:** exact sets for every page and day cost 7.2 GB a day; dense HyperLogLog is worse for 1,000,000 mostly small pages (16.4 GB); a sparse HyperLogLog that stores the few distinct hashes until it grows is 1.2 GB. The answer depends on the shape of the data.

## 5. Step 3: the API
> **In one line:** a batch track endpoint for SDKs, identify, and a query API that the UI and exports use.
>
> **Picture:** the slot in the door and the owner's question form.

- `POST /v1/batch` with `{writeKey, sentAt, events: [{eventId, name, userId?, anonymousId, timestamp, properties}]}` → `200 {accepted: 20}`. Up to about 500 KB a batch; the SDK sends every 10 seconds or 20 events, and on app background; it stores unsent events on disk and retries with backoff. `sentAt` lets the server correct a wrong client clock: server time − sentAt + timestamp.
- `POST /v1/identify` `{anonymousId, userId, traits}`: links ids.
- `GET /pixel.gif?…`: a fallback for email opens and browsers without JavaScript.
- `POST /v1/query` `{metric: "uniques", event: "page_view", from, to, granularity: "day", breakdown: "country", filters: […]}` → series; also `funnel` (`steps`, `window`), `retention` (`start event`, `return event`, `period`), `sessions`.
- `DELETE /v1/users/{userId}`: a deletion request, done asynchronously across raw data and rollups.

## 6. Step 4: the data model
> **In one line:** one wide, append-only event table partitioned by day and sorted by (project, event, user, time); rollup tables by day and fixed dimensions; sketches for distinct counts; a small table of identity links.
>
> **Picture:** the receipt book, the daily summary sheet, and the card index of who is who.

- **`events`** (columnar, e.g. ClickHouse, Druid, Pinot, BigQuery): `project_id`, `event_date`, `event_time`, `received_at`, `event_id`, `event_name` (low cardinality), `user_id`, `anonymous_id`, `session_id` (filled later), `country`, `device`, `os`, `page`, `referrer`, `utm_*`, `properties` (a map or JSON column for custom ones). Partition by `event_date`; sort by `(project_id, event_name, user_id, event_time)` so one event's data is contiguous and one user's events are ordered for funnels.
- **`daily_rollup`:** `(project_id, date, event_name, page, country, device)` → `count`, `sum_revenue`, `uniques_sketch` (HyperLogLog bytes).
- **`identity_links`:** `anonymous_id → user_id` with the time it was linked; queries resolve to one person id.
- **`sessions`:** written by the sessionizer: `(user, session_id, start, end, events, entry page, source)`.
- **`users`** (profiles): latest traits, first seen, last seen.

## 7. Step 5: the high-level design
> **In one line:** SDK → edge collector → Kafka → stream jobs (enrich, dedupe, real-time counts, provisional sessions) → column store and rollups; a nightly batch recomputes sessions, funnels and retention from complete data; a query service in front.
>
> **Picture:** a letterbox, a sorting room, a fast tally board and the night shift's ledger.

- **SDK:** batches, retries, stores offline, generates `event_id` (a UUID) once per event so retries can be deduplicated.
- **Collectors** at the edge: authenticate the write key, check size and schema, add `received_at` and the IP-derived country (then drop the IP if required), write to **Kafka** partitioned by user (so one user's events stay in order within a partition) and answer 200 quickly. They do no heavy work.
- **Stream jobs** (Flink, Kafka Streams or custom):
  - **Enrich and validate:** user agent → device, campaign parsing, identity resolution from a cache.
  - **Dedupe** by `event_id` for a window (section 11).
  - **Real-time counters:** events and active users per minute (HyperLogLog per minute, merged for "last 30 minutes").
  - **Provisional sessions** with a watermark and some allowed lateness (section 8).
  - **Write** micro-batches to the column store and rollups.
- **Batch layer:** every night (and again for late days), recompute sessions, funnels and retention tables from the complete data for the day; overwrite the provisional results. This is the classic answer to late events: fast and approximate now, exact later.
- **Query service:** routes standard reports to rollups and sketches, flexible ones to the column store; caches results; enforces per-project limits and timeouts.

## 8. Deep dive: sessions and late events
> **In one line:** a session depends on the order of a user's events, which is not the order they arrive; waiting longer for late events gives exact sessions but later results and more memory, so stream a provisional answer and correct it in batch.
>
> **Picture:** sorting a deck of cards that arrives in the post one at a time, some of them weeks late.

```java
import java.util.*;

public class AnalyticsSim {                                                     // System Design Day 91: seeded simulations of an analytics pipeline (all behaviours are assumptions)
    static final long MIN = 60_000, HOUR = 60 * MIN, DAY = 24 * HOUR, GAP = 30 * MIN;
    record Ev(int user, long t, long arrive, long id) {}

    // ---------------- A. sessions in a stream, with late events ----------------
    static List<Ev> dayOfEvents(Random r, int users) {
        List<Ev> out = new ArrayList<>(); long id = 0;
        for (int u = 0; u < users; u++) {
            int visits = 1 + r.nextInt(4);
            for (int v = 0; v < visits; v++) {
                long t = (long) (r.nextDouble() * (DAY - 2 * HOUR)); int n = 2 + r.nextInt(30);
                for (int k = 0; k < n; k++) {
                    double p = r.nextDouble(); long delay = p < 0.90 ? r.nextInt(5_000) : p < 0.98 ? 5_000 + r.nextInt(115_000) : 2 * MIN + (long) (r.nextDouble() * 58 * MIN);   // network, retries, offline phones
                    out.add(new Ev(u, t, t + delay, id++));
                    t += r.nextDouble() < 0.03 ? 10 * MIN + (long) (r.nextDouble() * 30 * MIN) : (long) (-Math.log(1 - r.nextDouble()) * 60_000);   // mostly about a minute apart, sometimes a long pause
                }
            }
        }
        return out;
    }
    static Set<String> truth(List<Ev> evs) {                                    // sessions from the complete, sorted data: what a nightly batch job computes
        Map<Integer, List<Long>> by = new HashMap<>(); for (Ev e : evs) by.computeIfAbsent(e.user, k -> new ArrayList<>()).add(e.t);
        Set<String> s = new HashSet<>();
        for (var en : by.entrySet()) { List<Long> ts = en.getValue(); Collections.sort(ts); long st = ts.get(0), last = st; int c = 1;
            for (int i = 1; i < ts.size(); i++) { long t = ts.get(i); if (t - last >= GAP) { s.add(en.getKey() + ":" + st + ":" + last + ":" + c); st = t; c = 0; } last = t; c++; }
            s.add(en.getKey() + ":" + st + ":" + last + ":" + c); }
        return s;
    }
    static final class Sess { long start, end; int count; Sess(long s, long e, int c) { start = s; end = e; count = c; } }
    static String streaming(List<Ev> byArrival, long lateness, Set<String> truth) {
        Map<Integer, List<Sess>> open = new HashMap<>(); Map<Integer, Long> emittedEnd = new HashMap<>();   // per user: open sessions, and the end of the last emitted one
        long maxSeen = Long.MIN_VALUE; int dropped = 0, peakOpen = 0, openNow = 0; long delaySum = 0; int emitted = 0, exact = 0;
        TreeMap<Long, List<Integer>> closeAt = new TreeMap<>();                // watermark time at which a user's sessions may close
        for (Ev e : byArrival) {
            maxSeen = Math.max(maxSeen, e.t); long wm = maxSeen - lateness;
            Long done = emittedEnd.get(e.user);
            if (e.t + GAP <= wm || (done != null && e.t < done + GAP)) dropped++;   // too late: its session is (or would be) closed already
            else {
                List<Sess> ss = open.computeIfAbsent(e.user, k -> new ArrayList<>()); Sess merged = new Sess(e.t, e.t, 1);
                for (boolean again = true; again; ) { again = false;                // a new event can bridge two open sessions, so merge until nothing changes
                    for (Iterator<Sess> it = ss.iterator(); it.hasNext(); ) { Sess s = it.next();
                        if (s.start - merged.end < GAP && merged.start - s.end < GAP) { merged.start = Math.min(merged.start, s.start); merged.end = Math.max(merged.end, s.end); merged.count += s.count; it.remove(); openNow--; again = true; } } }
                ss.add(merged); openNow++; peakOpen = Math.max(peakOpen, openNow);
                closeAt.computeIfAbsent(merged.end + GAP + lateness, k -> new ArrayList<>()).add(e.user);
            }
            while (!closeAt.isEmpty() && closeAt.firstKey() <= maxSeen) {        // the watermark passed end + gap: emit
                var en = closeAt.pollFirstEntry();
                for (int u : en.getValue()) { List<Sess> ss = open.get(u); if (ss == null) continue;
                    for (Iterator<Sess> it = ss.iterator(); it.hasNext(); ) { Sess s = it.next();
                        if (s.end + GAP <= maxSeen - lateness) { it.remove(); openNow--; emitted++; delaySum += (maxSeen - s.end); emittedEnd.merge(u, s.end, Math::max);
                            if (truth.contains(u + ":" + s.start + ":" + s.end + ":" + s.count)) exact++; } } }
            }
        }
        for (var en : open.entrySet()) for (Sess s : en.getValue()) { emitted++; delaySum += GAP + lateness; if (truth.contains(en.getKey() + ":" + s.start + ":" + s.end + ":" + s.count)) exact++; }
        return String.format("  allowed lateness %6s: %,7d events dropped (%.2f%%), %,6d sessions, %,6d exactly right (%.1f%%), peak %,5d open, results %4.1f min after a session's last event",
            lateness == 0 ? "0" : lateness >= HOUR ? lateness / HOUR + " h" : lateness / MIN + " min", dropped, 100.0 * dropped / byArrival.size(), emitted, exact, 100.0 * exact / truth.size(), peakOpen, delaySum / (double) emitted / MIN);
    }

    // ---------------- B. unique users: exact sets against HyperLogLog ----------------
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }
    static final class HLL { final int p; final byte[] reg;
        HLL(int p) { this.p = p; reg = new byte[1 << p]; }
        void add(long item) { long h = mix(item * 0x9E3779B97F4A7C15L + 91); int idx = (int) (h >>> (64 - p)); int rho = Long.numberOfLeadingZeros((h << p) | (1L << (p - 1))) + 1; if (rho > reg[idx]) reg[idx] = (byte) rho; }
        void merge(HLL o) { for (int i = 0; i < reg.length; i++) reg[i] = (byte) Math.max(reg[i], o.reg[i]); }
        double estimate() { int m = reg.length, zeros = 0; double sum = 0; for (byte b : reg) { sum += Math.pow(2, -b); if (b == 0) zeros++; }
            double e = 0.7213 / (1 + 1.079 / m) * m * m / sum; return e <= 2.5 * m && zeros > 0 ? m * Math.log((double) m / zeros) : e; }
    }

    public static void main(String[] args) {
        Random r = new Random(91);
        System.out.println("A. sessions (30 min of inactivity ends one) computed as events arrive; 90% arrive within 5 s, 8% within 2 min, 2% 2-60 min late");
        List<Ev> evs = dayOfEvents(r, 20_000); Set<String> tr = truth(evs);
        List<Ev> byArrival = new ArrayList<>(evs); byArrival.sort(Comparator.comparingLong(Ev::arrive).thenComparingLong(Ev::id));
        long outOfOrder = 0; Map<Integer, Long> mx = new HashMap<>(); for (Ev e : byArrival) { Long m = mx.get(e.user); if (m != null && e.t < m) outOfOrder++; mx.merge(e.user, e.t, Math::max); }
        System.out.printf("  %,d events from 20,000 users in one day; %,d sessions in the complete data (the nightly batch answer); %,d events (%.1f%%) arrive after a later event of the same user%n", evs.size(), tr.size(), outOfOrder, 100.0 * outOfOrder / evs.size());
        for (long l : new long[]{0, MIN, 5 * MIN, HOUR}) System.out.println(streaming(byArrival, l, tr));

        System.out.println("B. unique users over a week: exact sets against HyperLogLog (p = 14: 16,384 one-byte registers)");
        int base = 1_000_000; double[] loyalty = new double[base]; for (int u = 0; u < base; u++) loyalty[u] = Math.pow(r.nextDouble(), 3);   // most users rarely come back
        Set<Integer> week = new HashSet<>(); HLL weekH = new HLL(14); long sumDau = 0; double worst = 0; StringBuilder days = new StringBuilder();
        for (int d = 0; d < 7; d++) { Set<Integer> day = new HashSet<>(); HLL h = new HLL(14);
            for (int u = 0; u < base; u++) if (r.nextDouble() < loyalty[u] * 0.8) { day.add(u); h.add(u); }
            week.addAll(day); weekH.merge(h); sumDau += day.size(); double err = 100 * (h.estimate() - day.size()) / day.size(); worst = Math.max(worst, Math.abs(err));
            days.append(String.format(" %,d (%+.2f%%)", day.size(), err)); }
        System.out.println("  daily actives, exact (HLL error):" + days);
        System.out.printf("  weekly actives: exact %,d; HLL union of the 7 daily sketches %,.0f (%+.2f%%); the sum of daily actives %,d (%.2fx too high)%n", week.size(), weekH.estimate(), 100 * (weekH.estimate() - week.size()) / week.size(), sumDau, (double) sumDau / week.size());
        System.out.printf("  worst daily HLL error %.2f%% (the textbook standard error at p = 14 is 1.04/sqrt(16,384) = %.2f%%); memory 16,384 bytes a sketch against about %,d ids in a set%n", worst, 104 / Math.sqrt(16384), week.size());
        HLL direct = new HLL(14); for (int u : week) direct.add(u);
        System.out.printf("  one p = 14 sketch fed the whole week directly: %,.0f, registers identical to the union: %b%n", direct.estimate(), Arrays.equals(direct.reg, weekH.reg));
        for (int p : new int[]{10, 12, 16}) { HLL h = new HLL(p); for (int u : week) h.add(u); System.out.printf("  p = %d (%,d bytes): weekly estimate %,.0f (%+.2f%%)%n", p, 1 << p, h.estimate(), 100 * (h.estimate() - week.size()) / week.size()); }

        System.out.println("C. a funnel: view -> add to cart -> checkout -> purchase, in that order, within 60 minutes of the view");
        int fu = 50_000; long[][] steps = new long[fu][4]; int[] country = new int[fu];
        for (int u = 0; u < fu; u++) {
            country[u] = r.nextDouble() < 0.01 ? 1 : 0;                         // country 1 is a small market: 1% of users
            Arrays.fill(steps[u], -1); long t = (long) (r.nextDouble() * DAY); steps[u][0] = t;
            double slow = r.nextDouble() < 0.10 ? 8 : 1;                        // 10% take their time
            if (r.nextDouble() < 0.30) { t += (long) (r.nextDouble() * 15 * MIN * slow); steps[u][1] = t;
                if (r.nextDouble() < 0.60) { t += (long) (r.nextDouble() * 10 * MIN * slow); steps[u][2] = t;
                    if (r.nextDouble() < (country[u] == 1 ? 0.40 : 0.70)) { t += (long) (r.nextDouble() * 5 * MIN * slow); steps[u][3] = t; } } }
            else if (r.nextDouble() < 0.03) { steps[u][3] = t + (long) (r.nextDouble() * 5 * MIN); }   // "buy now": purchase without a cart
            if (steps[u][1] >= 0 && r.nextDouble() < 0.04) steps[u][1] = steps[u][0] - (long) (r.nextDouble() * 20 * MIN);   // cart filled in an earlier visit
        }
        int[] strict = new int[4], any = new int[4];
        for (int u = 0; u < fu; u++) { int k = 1; long last = steps[u][0];
            for (int s = 1; s < 4 && steps[u][s] >= last && steps[u][s] - steps[u][0] <= HOUR; s++) { last = steps[u][s]; k++; }
            for (int s = 0; s < k; s++) strict[s]++; for (int s = 0; s < 4; s++) if (steps[u][s] >= 0) any[s]++; }
        System.out.printf("  users at each step, ordered within 60 min: %,d -> %,d -> %,d -> %,d (%.2f%% convert)%n", strict[0], strict[1], strict[2], strict[3], 100.0 * strict[3] / strict[0]);
        System.out.printf("  users who did each step at all:           %,d -> %,d -> %,d -> %,d (%.2f%% 'convert')%n", any[0], any[1], any[2], any[3], 100.0 * any[3] / any[0]);

        System.out.println("D. sampling 10%: by user (a hash of the user id) against by event (each event kept at random)");
        int keepU = 0, convU = 0, smallU = 0, smallConvU = 0, convE = 0; int[] smallTrue = new int[2];
        for (int u = 0; u < fu; u++) { boolean conv = funnelDone(steps[u]); if (country[u] == 1) { smallTrue[0]++; if (conv) smallTrue[1]++; }
            if (Math.floorMod(mix(u), 100) < 10) { keepU++; if (conv) convU++; if (country[u] == 1) { smallU++; if (conv) smallConvU++; } }
            boolean[] kept = new boolean[4]; for (int s = 0; s < 4; s++) kept[s] = r.nextDouble() < 0.10;
            if (conv && kept[0] && kept[1] && kept[2] && kept[3]) convE++; }
        int trueConv = 0; for (int u = 0; u < fu; u++) if (funnelDone(steps[u])) trueConv++;
        System.out.printf("  conversion, all users: true %.2f%%; user sample %.2f%% (%,d users kept); event sample, scaled x10: %,d complete funnels vs true %,d (%.3f%% 'convert')%n",
            100.0 * trueConv / fu, 100.0 * convU / keepU, keepU, convE * 10, trueConv, 100.0 * convE * 10 / fu);
        System.out.printf("  the small market (country 1): true %,d users, %.1f%% convert; user sample %,d users, %.1f%% convert%n", smallTrue[0], 100.0 * smallTrue[1] / smallTrue[0], smallU, smallU == 0 ? 0 : 100.0 * smallConvU / smallU);

        System.out.println("E. client retries send some events twice or three times; dedupe by event id, remembering ids for a while");
        List<long[]> sent = new ArrayList<>(); long eid = 0;                   // {event id, arrival ms}
        for (int i = 0; i < 2_000_000; i++) { long t = (long) (r.nextDouble() * DAY); eid++; sent.add(new long[]{eid, t}); double p = r.nextDouble();
            int copies = p < 0.005 ? 2 : p < 0.035 ? 1 : 0; for (int c = 0; c < copies; c++) sent.add(new long[]{eid, t + (r.nextDouble() < 0.9 ? r.nextInt(60_000) : (long) (r.nextDouble() * 20 * MIN))}); }
        sent.sort(Comparator.comparingLong((long[] x) -> x[1]).thenComparingLong(x -> x[0]));
        System.out.printf("  %,d events sent as %,d messages (%.2f%% duplicates)%n", 2_000_000, sent.size(), 100.0 * (sent.size() - 2_000_000) / sent.size());
        for (long ttl : new long[]{0, MIN, 5 * MIN, HOUR}) {
            HashMap<Long, Long> seen = new HashMap<>(); ArrayDeque<long[]> order = new ArrayDeque<>(); int kept = 0, peak = 0;
            for (long[] m : sent) { while (!order.isEmpty() && order.peekFirst()[1] + ttl < m[1]) { long[] o = order.pollFirst(); if (seen.get(o[0]) == o[1]) seen.remove(o[0]); }
                if (ttl > 0 && seen.containsKey(m[0])) continue; kept++; if (ttl > 0) { seen.put(m[0], m[1]); order.addLast(m); peak = Math.max(peak, seen.size()); } }
            System.out.printf("  remember ids for %6s: %,9d kept, %,6d duplicates left (%.3f%%), peak %,7d ids held%n", ttl == 0 ? "0" : ttl >= HOUR ? ttl / HOUR + " h" : ttl / MIN + " min", kept, kept - 2_000_000, 100.0 * (kept - 2_000_000) / 2_000_000, peak);
        }
    }
    static boolean funnelDone(long[] s) { long last = s[0]; for (int k = 1; k < 4; k++) { if (s[k] < last || s[k] - s[0] > HOUR) return false; last = s[k]; } return true; }
}
```

Real output (JDK 21):

```text
A. sessions (30 min of inactivity ends one) computed as events arrive; 90% arrive within 5 s, 8% within 2 min, 2% 2-60 min late
  824,847 events from 20,000 users in one day; 53,163 sessions in the complete data (the nightly batch answer); 57,100 events (6.9%) arrive after a later event of the same user
  allowed lateness      0:   8,731 events dropped (1.06%), 53,247 sessions, 45,302 exactly right (85.2%), peak 2,132 open, results 30.0 min after a session's last event
  allowed lateness  1 min:   8,407 events dropped (1.02%), 53,197 sessions, 45,556 exactly right (85.7%), peak 2,174 open, results 31.0 min after a session's last event
  allowed lateness  5 min:   7,161 events dropped (0.87%), 53,183 sessions, 46,574 exactly right (87.6%), peak 2,328 open, results 35.0 min after a session's last event
  allowed lateness    1 h:       0 events dropped (0.00%), 53,163 sessions, 53,163 exactly right (100.0%), peak 4,613 open, results 90.0 min after a session's last event
B. unique users over a week: exact sets against HyperLogLog (p = 14: 16,384 one-byte registers)
  daily actives, exact (HLL error): 199,550 (+0.13%) 199,782 (-0.02%) 200,522 (+0.69%) 199,838 (-0.31%) 199,686 (-0.54%) 199,992 (-0.34%) 200,397 (-0.40%)
  weekly actives: exact 512,224; HLL union of the 7 daily sketches 503,467 (-1.71%); the sum of daily actives 1,399,767 (2.73x too high)
  worst daily HLL error 0.69% (the textbook standard error at p = 14 is 1.04/sqrt(16,384) = 0.81%); memory 16,384 bytes a sketch against about 512,224 ids in a set
  one p = 14 sketch fed the whole week directly: 503,467, registers identical to the union: true
  p = 10 (1,024 bytes): weekly estimate 522,559 (+2.02%)
  p = 12 (4,096 bytes): weekly estimate 515,062 (+0.55%)
  p = 16 (65,536 bytes): weekly estimate 512,490 (+0.05%)
C. a funnel: view -> add to cart -> checkout -> purchase, in that order, within 60 minutes of the view
  users at each step, ordered within 60 min: 50,000 -> 13,504 -> 7,877 -> 5,461 (10.92% convert)
  users who did each step at all:           50,000 -> 14,812 -> 8,946 -> 7,360 (14.72% 'convert')
D. sampling 10%: by user (a hash of the user id) against by event (each event kept at random)
  conversion, all users: true 10.92%; user sample 10.88% (5,019 users kept); event sample, scaled x10: 0 complete funnels vs true 5,461 (0.000% 'convert')
  the small market (country 1): true 535 users, 4.9% convert; user sample 63 users, 9.5% convert
E. client retries send some events twice or three times; dedupe by event id, remembering ids for a while
  2,000,000 events sent as 2,079,713 messages (3.83% duplicates)
  remember ids for      0: 2,079,713 kept, 79,713 duplicates left (3.986%), peak       0 ids held
  remember ids for  1 min: 2,007,468 kept,  7,468 duplicates left (0.373%), peak   1,550 ids held
  remember ids for  5 min: 2,005,879 kept,  5,879 duplicates left (0.294%), peak   7,253 ids held
  remember ids for    1 h: 2,000,000 kept,      0 duplicates left (0.000%), peak  83,953 ids held
```

- **Part A, the numbers:** 6.9% of events arrived after a later event of the same user. With no allowed lateness, 1.06% of events were dropped as too late and only 85.2% of sessions came out exactly right: one late event in the middle of a session splits it or leaves it one event short. One hour of lateness covered every delay in this data (the longest was 60 minutes), so nothing was dropped and every session was right, but each session was final 90 minutes after its last event instead of 30, and 4,613 sessions were held open at the peak instead of 2,132.
- **The pattern used in practice:** show provisional sessions from the stream (a little wrong), and recompute the day in batch once late events have arrived (exact). Many tools also treat events that arrive very late (days) as belonging to their original day and reprocess that day.
- **Which time:** use the client's event time, corrected by `sentAt` (clock skew), for sessions and funnels; use `received_at` for monitoring the pipeline. Reject or flag times in the future or too far in the past.
- **Session rules are product decisions:** a timeout (30 minutes by default in Google Analytics), whether a new campaign starts a new session, whether midnight ends one (Universal Analytics did, GA4 doesn't, as I know it). Write them down; changing them changes every chart.

## 9. Deep dive: counting unique users
> **In one line:** distinct counts don't add; keep sets or sketches you can merge, never sums of daily uniques.
>
> **Picture:** counting visitors by name, not by tally marks at the door each day.

- **Part B:** daily actives were about 200,000 each day, the week had 512,224 distinct users, and the sum of the daily numbers was 1,399,767, 2.73 times too high. Any "weekly users = sum of daily users" in a dashboard is wrong by about the average number of active days per user.
- **HyperLogLog:** hash each user id; the first p bits pick one of 2^p registers; each register keeps the longest run of leading zeros seen in the rest. The estimate is a harmonic mean of 2^register. At p = 14 (16 KB) the standard error is about 0.81%; the daily errors were within 0.69%, and the weekly union was off by 1.71% (about two standard errors). p = 16 (64 KB) was off by 0.05% here.
- **Merging is exact:** the union of daily sketches has exactly the same registers as one sketch fed the whole week (the run printed `true`). So store one sketch per day and dimension, and merge for any range or set of dimensions; you can't do that with numbers.
- **Where exact is needed:** billing or contractual "unique users" use exact sets or bitmaps (a Roaring bitmap of user ids per day is compact for dense integer ids), or an exact `COUNT(DISTINCT)` over a sorted column.
- **Identity:** an anonymous visitor who logs in on a second device is two ids until `identify` links them; distinct counts after resolution can go down when links arrive.

## 10. Deep dive: funnels and retention
> **In one line:** a funnel is a per-user ordered scan of their events within a window; retention is a join of first-seen cohorts with later activity; both need one user's events together and in order.
>
> **Picture:** following each shopper through the aisles with a stopwatch.

- **Part C:** 10.92% of users did view → cart → checkout → purchase in order within 60 minutes; counting users who did each step at all gave 14.72%, because it counts slow buyers, "buy now" purchases without a cart, and carts filled before the view. The right definition depends on the question; a funnel tool must let the user choose the window and whether order is strict.
- **How to compute:** sort a user's events by time (the table is sorted by user and time), walk them with a small state machine per user (the step reached and when step 1 happened), and count. ClickHouse has a `windowFunnel` function that does this per user, as I know it. Running per user in parallel scales well.
- **Retention:** for each user, first-seen date (cohort) and the set of active dates; count cohort × day-offset pairs. Precompute daily per-user activity bitmaps to make this cheap.
- **Paths and "what did people do after X":** the same per-user ordered scan, with counts of next events.

## 11. Deep dive: sampling, rollups and duplicates
> **In one line:** sample users, never events, when a question involves journeys; pre-aggregate what everyone asks; dedupe by event id within a window that covers most retries.
>
> **Picture:** interviewing 1 shopper in 10 about their whole trip, not tearing 1 receipt in 10 out of the book.

- **Part D:** a 10% sample by a hash of the user id gave 10.88% conversion against 10.92%. A 10% sample of events kept 0 complete funnels of 5,461, because a funnel needs all 4 of a user's events (0.1⁴ = 1 in 10,000). Small segments are noisy even with user sampling: the small market's 535 users became 63, and 4.9% became 9.5%. Show the sample size and an error bar, or query that segment unsampled.
- **Consistent hashing of users** (`hash(user_id) mod 100 < 10`) keeps the same users across days, so retention and funnels on the sample stay valid.
- **Rollups:** compute counts and sketches by (day, event, page, country, device) at ingest; standard reports never touch raw events. Druid and Pinot are built around this, as I know it.
- **Part E, duplicates:** 3.83% of messages were retries. Remembering ids for 1 minute removed most of them (0.373% left); 1 hour removed all of them, holding 83,953 ids at the peak, a few MB. Deduplicate again in the batch layer on `(project, event_id)` for exactness (some tools dedupe by an insert id for days, as I know it).
- **Loss:** ad blockers, closed tabs and offline devices lose events; server-side tracking for important events (purchases, sign-ups) closes most of the gap.

## 12. Deep dive: the hot paths, timed
> **In one line:** a HyperLogLog add is a hash and a byte compare (473–557 million a second), a `HashSet` add was about 45 to 70 times slower; sessionizing in order is a map lookup per event (9.3–12.8 million a second); a column scan was 9.2–13.1 times faster than walking row objects.
>
> **Picture:** the clicker against writing every name down.

```java
import java.util.*;

public class AnalyticsBench {                                                   // System Design Day 91, timed: the hot paths of an analytics pipeline, one thread
    static volatile Object sink;
    static long mix(long z) { z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L; z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL; return z ^ (z >>> 31); }
    record Row(long user, int country, int platform, String event, long revenue, long time) {}
    static double best(Runnable f, int reps, double items) { long b = Long.MAX_VALUE; for (int r = 0; r < reps; r++) { long t = System.nanoTime(); f.run(); b = Math.min(b, System.nanoTime() - t); } return items / (b / 1e9) / 1e6; }
    public static void main(String[] a) {
        int n = 5_000_000; Random r = new Random(91);
        long[] users = new long[n]; for (int i = 0; i < n; i++) users[i] = r.nextInt(1_000_000);
        // 1. unique users: HyperLogLog add against HashSet add
        byte[] reg = new byte[1 << 14]; long[] hllOut = new long[1];
        Runnable hll = () -> { Arrays.fill(reg, (byte) 0); for (long u : users) { long h = mix(u * 0x9E3779B97F4A7C15L + 91); int idx = (int) (h >>> 50); int rho = Long.numberOfLeadingZeros((h << 14) | (1L << 13)) + 1; if (rho > reg[idx]) reg[idx] = (byte) rho; } sink = reg; };
        int[] setSize = new int[1];
        Runnable set = () -> { HashSet<Long> s = new HashSet<>(); for (long u : users) s.add(u); setSize[0] = s.size(); sink = s; };
        for (int w = 0; w < 3; w++) { hll.run(); set.run(); }
        double hllR = best(hll, 5, n), setR = best(set, 5, n);
        System.out.printf("unique users, 5,000,000 adds (%,d distinct): HyperLogLog %.1f M adds/s in 16 KB; HashSet<Long> %.1f M adds/s%n", setSize[0], hllR, setR);
        // 2. sessionizing an in-order stream: one HashMap lookup and update per event
        long[] times = new long[n]; long t = 0; for (int i = 0; i < n; i++) { t += r.nextInt(3); times[i] = t; }
        long[] sessions = new long[1];
        Runnable sess = () -> { HashMap<Long, long[]> last = new HashMap<>(); long s = 0; for (int i = 0; i < n; i++) { long[] v = last.get(users[i]); if (v == null) { last.put(users[i], new long[]{times[i]}); s++; } else { if (times[i] - v[0] >= 1_800_000) s++; v[0] = times[i]; } } sessions[0] = s; sink = last; };
        for (int w = 0; w < 3; w++) sess.run();
        double sessR = best(sess, 5, n);
        System.out.printf("sessionizing 5,000,000 in-order events (30 min gap): %.1f M events/s, %,d sessions%n", sessR, sessions[0]);
        // 3. a filtered sum: rows as objects against the same data as columns
        int m = 5_000_000; Row[] rows = new Row[m]; int[] country = new int[m]; long[] revenue = new long[m];
        String[] names = {"page_view", "add_to_cart", "checkout", "purchase"};
        for (int i = 0; i < m; i++) { int c = r.nextInt(200); long rev = r.nextInt(10) == 0 ? r.nextInt(5_000) : 0; rows[i] = new Row(r.nextInt(1_000_000), c, r.nextInt(6), names[r.nextInt(4)], rev, i); country[i] = c; revenue[i] = rev; }
        long[] rs = new long[2];
        Runnable rowScan = () -> { long s = 0; for (Row x : rows) if (x.country() == 42) s += x.revenue(); rs[0] = s; };
        Runnable colScan = () -> { long s = 0; for (int i = 0; i < m; i++) if (country[i] == 42) s += revenue[i]; rs[1] = s; };
        for (int w = 0; w < 5; w++) { rowScan.run(); colScan.run(); }
        double rowR = best(rowScan, 7, m), colR = best(colScan, 7, m);
        if (rs[0] != rs[1]) throw new AssertionError();
        System.out.printf("revenue for one country over 5,000,000 events: row objects %,.0f M rows/s, two primitive columns %,.0f M rows/s (%.1fx); total %,d%n", rowR, colR, colR / rowR, rs[1]);
        // 4. dedupe by event id: a bounded LinkedHashMap that forgets the oldest ids
        long[] ids = new long[n]; for (int i = 0; i < n; i++) ids[i] = r.nextInt(50) == 0 && i > 1000 ? ids[i - 1 - r.nextInt(1000)] : mix(i);
        int[] dups = new int[1];
        Runnable dedupe = () -> { LinkedHashMap<Long, Boolean> seen = new LinkedHashMap<>(1 << 17, 0.75f) { protected boolean removeEldestEntry(Map.Entry<Long, Boolean> e) { return size() > 100_000; } };
            int d = 0; for (long id : ids) if (seen.putIfAbsent(id, Boolean.TRUE) != null) d++; dups[0] = d; sink = seen; };
        for (int w = 0; w < 3; w++) dedupe.run();
        double dedR = best(dedupe, 5, n);
        System.out.printf("dedupe 5,000,000 event ids against the last 100,000: %.1f M ids/s, %,d duplicates dropped%n", dedR, dups[0]);
    }
}
```

Real output (JDK 21):

```text
unique users, 5,000,000 adds (993,346 distinct): HyperLogLog 492.9 M adds/s in 16 KB; HashSet<Long> 10.5 M adds/s
sessionizing 5,000,000 in-order events (30 min gap): 9.3 M events/s, 1,364,133 sessions
revenue for one country over 5,000,000 events: row objects 157 M rows/s, two primitive columns 1,442 M rows/s (9.2x); total 6,378,770
dedupe 5,000,000 event ids against the last 100,000: 13.3 M ids/s, 99,692 duplicates dropped
```

| Hot path (one thread) | Million a second |
|---|---|
| HyperLogLog add (p = 14) | 473–557 |
| `HashSet<Long>` add | 7.7–10.5 |
| Sessionizing an in-order stream | 9.3–12.8 |
| Filtered sum, row objects | 157–206 |
| Filtered sum, two primitive columns | 1,442–2,691 |
| Dedupe against the last 100,000 ids | 13.3–19.3 |

- **Sketches are cheap to update:** one thread did hundreds of millions of HyperLogLog adds a second in 16 KB that stay in cache; the `HashSet` allocated a boxed `Long` and an entry per distinct user and held about 1,000,000 of them.
- **Columns:** the column scan reads 12 bytes a row from two dense arrays the CPU can stream (and the JIT can vectorise); the row scan follows a pointer to a 40-plus-byte object per row. That is the column store's advantage in miniature, before compression.
- **One thread sessionized about 9 to 13 million events a second** in order, so 62,500 a second is not a CPU problem; the hard parts are order, late events and state size, not speed.

## 13. Failures
> **In one line:** never lose accepted events, degrade freshness before correctness, and be able to reprocess any day.
>
> **Picture:** what the night shift does when the tally board breaks.

- **Collector or Kafka slow:** SDKs keep events on the device and retry with backoff and jitter; collectors return 503 with `Retry-After` rather than time out. Kafka keeps days of data so stream jobs can catch up.
- **A stream job crashes:** it restarts from its last checkpoint (Kafka offsets plus state), reprocesses a few minutes, and dedupe absorbs the repeats.
- **A bad deploy corrupts enrichment:** raw events are kept unchanged, so the day can be reprocessed after the fix. Keep raw data immutable; derive everything else.
- **Late events after the batch ran:** reprocess the affected day (or partition) when late volume crosses a threshold.
- **A query of death** (an unfiltered year-long breakdown): per-query limits on rows scanned and time, queues per project, and rollups for heavy users.
- **Clock problems:** device clocks wrong by hours: correct with `sentAt`; drop or flag impossible times.
- **A traffic spike** (a launch, a bot): rate limits per write key, bot filtering by user agent and behaviour, and an alert on event volume per project.
- **Deletion requests:** a tombstone list applied at query time immediately, and physical deletion in the next compaction of affected partitions.

## 14. Java built-ins used today, explained
> **In one line:** what the programs use and what it costs.
>
> **Picture:** the tools on the bench.

- **`HashMap<Integer, List<…>>` with `computeIfAbsent`:** groups events by user in one pass; boxing each key costs an object.
- **`TreeMap.pollFirstEntry`:** pops the earliest closing time, the simplest timer queue for watermark-driven emission.
- **`ArrayDeque` plus `HashMap`:** a time-ordered window of ids for dedupe: add at the tail, expire from the head.
- **`LinkedHashMap.removeEldestEntry`:** a bounded map that forgets the oldest entry when full; a count-based dedupe window.
- **`Long.numberOfLeadingZeros`:** the core of HyperLogLog's register update; a single CPU instruction on x86 and ARM.
- **`Math.floorMod(hash, 100)`:** a non-negative bucket for user sampling (`%` can be negative).
- **`Arrays.equals(byte[], byte[])`:** compares two sketches' registers.
- **Records (`record Ev(…)`, `record Row(…)`):** compact value classes; an array of records is still an array of pointers to objects, which is what the row scan pays for.

## 15. Common mistakes
> **In one line:** summing distinct counts, sampling events, trusting arrival order, double-counting retries, and scanning rows.

1. **Weekly users = sum of daily users:** 2.73 times too high here.
2. **Event sampling for funnels:** 0 of 5,461 complete funnels survived a 10% event sample.
3. **Sessions by arrival order** or with no allowance for late events: 85.2% of sessions exactly right.
4. **No `event_id`**, so retries become double counts (3.83% here).
5. **Storing events as rows** and scanning every column for every chart.
6. **Using the server receive time for user behaviour**, so a phone that was offline for an hour shows a burst of activity at reconnect.
7. **Ignoring identity:** counting an anonymous visitor and the same logged-in user twice, forever.
8. **Funnels without a window or order** definition, compared across tools that define them differently.
9. **Exact `COUNT(DISTINCT)` over a year for a dashboard** that refreshes every minute.
10. **Small segments from a sample** shown without their sample size.
11. **Collecting personal data in properties** (emails, full IPs) without consent or a deletion path.
12. **Changing session or funnel rules without a version**, so last month's numbers can't be compared.

## 16. Every-corner checklist
> **In one line:** the questions to answer before calling it done.

- [ ] SDK: batching, offline storage, retry with backoff, an `event_id` per event, `sentAt` for clock correction.
- [ ] Collector: auth by write key, size and schema limits, fast 200, no heavy work.
- [ ] Kafka partitioned by user; retention of days for replay.
- [ ] Dedupe by `event_id` in the stream (minutes) and in batch (exact).
- [ ] Event time vs received time used deliberately; impossible times flagged.
- [ ] Sessions: timeout and rules written down; stream provisional, batch final.
- [ ] Distinct counts by mergeable sketches or exact bitmaps, never by summing.
- [ ] Funnels and retention computed per user from time-ordered data; window and order configurable.
- [ ] Sampling by user hash, with sample sizes shown.
- [ ] Column store partitioned by day and sorted for the common queries; rollups for standard reports.
- [ ] Query limits per project; caching.
- [ ] Raw data immutable; any day can be reprocessed.
- [ ] Consent, IP handling, retention limits and user deletion.

## 17. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How would you design Google Analytics?** SDK batches → edge collectors → Kafka by user → stream jobs (enrich, dedupe, real-time counts, provisional sessions) → column store + rollups + sketches; nightly batch recomputes sessions, funnels and retention; a query service picks rollups or raw scans.
2. **How do you count unique users across days?** Store a HyperLogLog per day (and dimension) and merge; never sum daily uniques (2.73 times too high in my run).
3. **How accurate is HyperLogLog?** About 1.04/√m; with 16,384 registers (16 KB) about 0.81%; my daily errors were within 0.69%.
4. **How do you handle late events in sessions?** Event time, a watermark with allowed lateness for provisional results, and a batch recompute for the final answer; more lateness means exact results later and more state.
5. **Row store or column store?** Column: queries read a few columns of billions of rows; columns compress 10× or more; my column scan was 9.2–13.1 times faster than row objects even before compression.
6. **How do you compute a funnel?** Per user, events ordered by time, a state machine that advances on each step within the window from step 1; parallel over users.
7. **How do you deduplicate?** An `event_id` from the SDK, a dedupe window in the stream, and exact dedupe in batch.
8. **How do you sample?** By a hash of the user id, so journeys stay whole; event sampling destroys funnels.
9. **How do you make dashboards fast?** Rollups and sketches for standard reports, cached; raw scans only for ad hoc questions, with limits.
10. **How do you delete a user's data?** Tombstones applied at query time immediately, physical deletion in partition rewrites, and rollups rebuilt or accepted as aggregates without personal data.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Weekly active users is three times monthly active users divided by four."** Someone summed daily uniques; switch to sketch unions.
2. **"Sessions per user jumped 15% after the mobile release."** The new SDK batches more, so more events arrive late and split sessions; increase allowed lateness or rely on the batch recompute.
3. **"Our purchase count is 4% higher than the orders database."** Retries without dedupe; check for duplicate `event_id`s, or the SDK not sending one.
4. **"The funnel in our tool says 11%, the spreadsheet says 15%."** Different definitions: order and window; agree on one.
5. **"Conversion in a small country swings wildly week to week."** It is from a sample; show the sample size or query unsampled.
6. **"A dashboard takes two minutes."** It runs `COUNT(DISTINCT)` over raw events for a year; serve it from daily sketches.
7. **"Traffic shows a spike at 9:00 every Monday."** Phones syncing after the weekend with received time used as event time.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 91 practice problems](day-91-practice-problems.md): 3 estimates (an app's analytics bill, rollups against raw scans, sketches for many small pages), 3 design questions (real-time "users online now", a GDPR deletion pipeline, cross-device identity), and 6 Java problems (sessions with a timeout, an ordered funnel with a window, a HyperLogLog by hand, retention cohorts, dedupe with a time window, user sampling by hash), each checked against Python with a planted bug.
- **Quick revision:**
  - SDK batches with `event_id` → collectors → Kafka by user → stream (enrich, dedupe, real-time, provisional sessions) → column store + rollups + sketches; batch makes it exact.
  - Event time for behaviour, watermark + allowed lateness for streams, batch recompute for truth.
  - Distinct counts: merge sketches, never sum (2.73× too high here); HyperLogLog ≈ 1.04/√m.
  - Funnels and retention: per user, time-ordered; sample users, never events.
  - Columns, partitions by day, rollups for standard reports; dedupe by id; raw data immutable.
