# System Design Day 86: An Uptime Monitor With Status Pages, like UptimeRobot, Pingdom, Better Stack or Atlassian Statuspage (checking 20 million websites from 3 regions every 30 seconds to 5 minutes, about 700,000 checks a second, deciding when a site is really down, paging the owner within a minute or two, and publishing a status page that stays up when everything else is down; in a seeded month, alerting on one failed check from one place sent 214.7 false alerts per monitor, "2 of 3 regions fail in the same round" sent 3.7 and still caught every outage, and "2 of 3 regions, 2 rounds in a row" sent 0.004)

**Goal:**
- Design an uptime monitor: **scheduling** millions of checks evenly over time, **running checks** (HTTP, TCP, ping, keyword, TLS expiry, heartbeats) from several regions, **deciding that a site is down** without crying wolf, **alerting** once per incident, **measuring uptime** for SLA reports, and serving **public status pages**.
- Know the trade-offs: one location against a quorum of regions; alerting on the first failure against confirming; short intervals against cost; cron-style schedules against spread offsets; a priority queue against a timing wheel; pull checks against push heartbeats; hosting the status page with the product against away from it.
- Ready for: "Design Pingdom / UptimeRobot", "Design a health-check and alerting system", "Design a status page", "How do you avoid false alerts?", "How do you schedule millions of periodic jobs?", "How is 99.9% uptime measured?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No website was checked and no real monitoring data was involved: volumes, failure rates, outage lengths and regional trouble are assumptions fed to arithmetic or to seeded simulations. What I say about real products (UptimeRobot, Pingdom, Better Stack, Statuspage, Nagios, the AWS status page in 2017, Google's SRE book) is as I know it.
- `UptimeEstimates` and `UptimeSim` print the same output every run: the same md5 on 6 runs (`cec5be5a` and `16f6cb97`), and the pasted outputs are a 7th.
- `UptimeBench` times three ways to find the checks that are due; its times are ranges over 7 runs (6 before the build plus the one pasted), and every run checks that all three found the same checks.
- **The simulations (`UptimeSim`):**
  - **A, when to alert:** 1,000 monitors, each checked once a minute for 30 days (43,200 rounds) from up to 5 regions at the same moment (a random second within the minute per monitor). **Real outages** arrive at random, about one per monitor every 10 days, with lengths drawn from a lognormal with a median of 4 minutes (σ 1.2, capped at 10 hours), so many last a minute or two and a few last hours; during an outage every check fails. **Healthy checks** fail 0.3% of the time on their own (a lost packet, a slow DNS answer, a busy probe), independently. **Regional trouble:** each region has an episode about every 3 days lasting 15 minutes on average, during which half of that region's checks fail **for every monitor at once** (a network problem near the probes). Six alert policies see exactly the same checks. An alert **opens** on the round its condition first becomes true; it is **false** if the site wasn't down in that round or the one before. An outage is **caught** if an alert opens between its first checked round and the round after it ended; the **delay** runs from the outage's real start to that check.
  - **B, when the checks start:** 1,000,000 one-minute monitors; how many checks start in the busiest second under four ways of choosing each monitor's second, and after a 5-minute scheduler outage.
  - **C, measuring downtime:** 20,000 outages with the same length distribution as A, each starting at a random point between two checks; measured downtime = failed checks × interval, compared with the true length, for checks every 30 seconds, 1 minute and 5 minutes.
- **What I changed after a run:**
  - **The first estimates kept 1-minute rollups per monitor and region for 2 years: 1,514 TB.** That was a bad design, not a fact about monitoring; the estimates now keep per-monitor minute rollups for 90 days and hourly ones for 2 years (62 TB and 8.4 TB).
  - **The first table showed "0.00" false alerts per monitor for the strictest policy** (it had 4 in all), and a share of "100%" during regional trouble next to it, which read as nonsense; the table now prints the total count, 3 decimals, and the most false alerts that opened in a single minute.
  - **A line in C was dead code** (a second test that could never change the count); I removed it and the output didn't change.
- **What the runs showed:**
  - **Sizing:** 20 million monitors are 14 million monitor-checks a minute, 700,000 checks a second from 3 regions; 210,000 are in flight at any moment (Little's law), so sockets and timeouts, not CPU (about 1,400 cores), are the limit; raw results are 3.6 TB a day; status pages need a CDN for 116,000 views a second during a big outage.
  - **Alerting:** one failed check from one place: 214.7 false alerts per monitor per month; any of 3 places: 593.7 (more locations make "any" worse); one place, 2 failures in a row: 41.6, 99.1% of them from regional trouble, with up to 275 monitors paged in the same minute; **2 of 3 regions in the same round: 3.7, catching 100% of seen outages within 0.49 minutes on average**; 2 of 3 for 2 rounds: 0.004 false alerts but an extra minute of delay and 82.8% of outages caught (it misses the one-check blips); 3 of 5: 0.05.
  - **Scheduling:** all checks at second 0 put 1,000,000 checks in one second; a hash of the monitor id per second gave a peak of 16,969 against the even 16,667; restarting by running every overdue check at once: 5,000,000 in one second.
  - **Measuring:** failed checks × interval is right on average (100.0% of the true total at every interval), but each outage is off by 0.17, 0.34 and 1.73 minutes on average at 30 s, 1 min and 5 min; with 5-minute checks, 31.3% of outages were never seen, 685 of them 3 minutes or longer.
  - **Timed:** finding 7 million due checks among 1,000,000 monitors took 613–700 ns a check with `PriorityQueue<Long>`, 166–194 ns with a heap on a `long[]`, and 22.9–29.0 ns with a timing wheel.
- It builds on Day 7 (rate limiting), Day 14 (notifications), Day 19 (job scheduling), Day 28 (metrics and monitoring), Day 29 (the partitioned log), Day 33 (consensus and quorums), Day 74 (time-series storage) and Day 84 (idempotent events).

---

## 1. The problem
> **In one line:** knock on millions of doors every minute from several towns, decide whose house is really on fire without calling the fire brigade for every unanswered knock, and keep a public notice board that works even when the town hall is down.
>
> **Picture:** a night watch with posts in three towns. Each watchman knocks on every shop door on his round; a shop is reported closed only if watchmen from two towns agree; the board at the market square shows which shops are open, and it's bolted to its own post, not to any shop.

- **What users do:** add a monitor (a URL, host and port, or a keyword that must appear), pick an interval and regions, add contacts (email, SMS, phone call, Slack, a webhook, an on-call tool), see response times and uptime charts, get alerted when the site goes down and again when it recovers, and publish a status page for their own customers with components ("API", "Dashboard") and incident updates.
- **What the system stores:** monitors and their schedules, check results, incidents (down from when to when, why), alerts sent, uptime rollups, status pages, components and incident posts, subscribers.
- **What makes it hard:** the volume is steady and huge (700,000 checks a second); the network between probe and site fails much more often than sites do, so naive alerts are mostly false; one network problem near a probe makes thousands of monitors fail at once; customers want to hear within a minute; the monitor itself must not go down silently; the status page must be up exactly when everything else isn't.
- **Out of scope today:** full application performance monitoring (traces, logs), synthetic browser journeys (a scripted login flow; mentioned in section 11) and on-call rotation scheduling.

## 2. Key definitions
> **In one line:** monitor, check, probe, region, interval, timeout, failure, confirmation, quorum, incident, flapping, time to detect, uptime, SLA and SLO, error budget, status page, component, heartbeat monitor.
>
> **Picture:** the words in the night watch's rule book.

- **Monitor:** what to check and how: `(type, target, interval, timeout, regions, expected status or keyword, contacts)`.
- **Check:** one attempt from one place: connect, send, receive, compare; the result is up or down, a response time and an error kind (DNS, connect, TLS, timeout, status code, keyword missing).
- **Probe:** a machine that runs checks; **region** (location): a group of probes in one place (Frankfurt, Virginia, Singapore).
- **Interval:** time between two rounds of checks of a monitor (30 s, 1 min, 5 min); **timeout:** how long a check waits before calling it a failure (often 10–30 s).
- **Confirmation:** a second look before alerting, either from other regions right away or by waiting for the next round.
- **Quorum:** "down" only if at least k of n regions see a failure; it filters out problems near one probe.
- **Incident:** one continuous period that the system has declared a monitor down, from the alert to the recovery.
- **Flapping:** a monitor that goes down and up again and again; the alert should say "flapping" once, not page every change.
- **Time to detect (TTD):** from the real start of an outage to the alert. With interval I and alerting on the first failed round, it is between 0 and I, I/2 on average.
- **Uptime:** the share of time a service was up in a period. **SLA:** a promise to customers with a penalty (99.9% a month); **SLO:** an internal target. **Error budget:** the downtime allowed by the SLO: 43.2 minutes a month at 99.9%.
- **Status page:** a public page per customer showing each component's state (operational, degraded, partial outage, major outage), the uptime of recent days, and incident posts; people subscribe to updates.
- **Heartbeat (push, dead man's switch) monitor:** the reverse: the customer's job calls a unique URL every time it runs; no call within the expected period plus a grace time means it's down. Used for cron jobs and servers behind firewalls.

## 3. Step 1: requirements
> **In one line:** check on time from several regions, alert fast and rarely wrongly, measure uptime fairly, and keep the status page and the alerts working during big outages.
>
> **Picture:** the night watch's orders.

- **Functional:**
  - Monitors of types HTTP(S) (status, keyword, response time limit), TCP port, ping, DNS, TLS certificate expiry, and heartbeat; intervals from 30 seconds to an hour; regions chosen by the user.
  - Alerts when a monitor goes down and when it recovers, to several channels, with escalation if nobody acknowledges; maintenance windows that silence alerts.
  - Charts of response time and uptime; monthly SLA reports.
  - Status pages: components mapped to monitors (automatic) or set by hand, incident posts with updates, scheduled maintenance, subscribers by email or SMS, a custom domain.
- **Non-functional:**
  - **On time:** a check runs within a second or two of its slot, so the interval the user pays for is real.
  - **Fast detection:** an alert within about one interval plus a confirmation of seconds.
  - **Few false alerts:** pages at 3 a.m. for nothing make users turn alerts off; target well under one false alert per monitor per month.
  - **Scale:** tens of millions of monitors, hundreds of thousands of checks a second, steady.
  - **Independence:** the monitoring, the alerting and the status pages keep working if one region or one cloud provider fails, and they don't depend on the customer's infrastructure.

## 4. Step 2: estimates
> **In one line:** monitors divided by interval, times regions, give the check rate; rate times check duration gives the concurrency; results add up to terabytes a day; only incidents and alerts are small.
>
> **Picture:** the watch's duty roster.

```java
public class UptimeEstimates {                                                  // Day 86: sizing an uptime monitor with status pages (assumptions are written here; nothing is measured)
    public static void main(String[] a) {
        double monitors = 20e6, regions = 3;
        System.out.println("assumptions: 20,000,000 monitors (HTTP, TCP, ping, keyword); intervals: 10% every 30 s, 40% every 1 min, 50% every 5 min;");
        System.out.println("  each check runs from 3 regions; a check takes 300 ms of wall time on average (most of it waiting on the network), 2 ms of CPU;");
        System.out.println("  a result is 60 bytes; raw results kept 30 days; per-monitor rollups (24 bytes) by minute for 90 days and by hour for 2 years; 0.1% of monitors are down at any moment;");
        System.out.println("  an incident lasts 20 minutes on average and notifies 3 contacts; status pages: 2,000,000 pages, 500,000,000 views a day, peak 20x during a big outage");
        double perMin = monitors * (0.10 * 2 + 0.40 * 1 + 0.50 * 0.2), checksS = perMin * regions / 60;
        System.out.printf("checks: %,.0f monitor-checks a minute x 3 regions = %,.0f checks a second (%,.0f per region)%n", perMin, checksS, checksS / regions);
        double inFlight = checksS * 0.3, cores = checksS * 0.002;
        System.out.printf("in flight at once: %,.0f (Little's law: rate x 0.3 s); CPU: %,.0f cores in all, so the limit is sockets and connections, not CPU%n", inFlight, cores);
        double rawDay = checksS * 86400 * 60, raw30 = rawDay * 30, minute = monitors * 1440 * 90 * 24, hour = monitors * 24 * 730 * 24;
        System.out.printf("raw results: %,.1f TB a day, %,.0f TB for 30 days; minute rollups for 90 days %,.0f TB; hourly rollups for 2 years %,.1f TB%n", rawDay / 1e12, raw30 / 1e12, minute / 1e12, hour / 1e12);
        double down = monitors * 0.001, incidentsDay = down * (1440 / 20.0);
        System.out.printf("monitors down at any moment: %,.0f; incidents a day: %,.0f (down count x 1,440 / 20 min); notifications (down and up, 3 contacts): %,.0f a day%n", down, incidentsDay, incidentsDay * 3 * 2);
        double views = 500e6, vS = views / 86400;
        System.out.printf("status page views: %,.0f a second on average, %,.0f at a 20x peak (served from a CDN with a short TTL)%n", vS, vS * 20);
        System.out.println("allowed downtime in a 30-day month:");
        for (double sla : new double[] { 99.0, 99.9, 99.95, 99.99, 99.999 }) {
            double mins = 30 * 1440 * (1 - sla / 100);
            System.out.printf("  %-7s %,8.1f minutes%s%n", sla + "%", mins, mins >= 60 ? String.format(" (%.1f hours)", mins / 60) : mins < 10 ? String.format(" (%.0f seconds)", mins * 60) : "");
        }
    }
}
```

Real output (JDK 21):

```text
assumptions: 20,000,000 monitors (HTTP, TCP, ping, keyword); intervals: 10% every 30 s, 40% every 1 min, 50% every 5 min;
  each check runs from 3 regions; a check takes 300 ms of wall time on average (most of it waiting on the network), 2 ms of CPU;
  a result is 60 bytes; raw results kept 30 days; per-monitor rollups (24 bytes) by minute for 90 days and by hour for 2 years; 0.1% of monitors are down at any moment;
  an incident lasts 20 minutes on average and notifies 3 contacts; status pages: 2,000,000 pages, 500,000,000 views a day, peak 20x during a big outage
checks: 14,000,000 monitor-checks a minute x 3 regions = 700,000 checks a second (233,333 per region)
in flight at once: 210,000 (Little's law: rate x 0.3 s); CPU: 1,400 cores in all, so the limit is sockets and connections, not CPU
raw results: 3.6 TB a day, 109 TB for 30 days; minute rollups for 90 days 62 TB; hourly rollups for 2 years 8.4 TB
monitors down at any moment: 20,000; incidents a day: 1,440,000 (down count x 1,440 / 20 min); notifications (down and up, 3 contacts): 8,640,000 a day
status page views: 5,787 a second on average, 115,741 at a 20x peak (served from a CDN with a short TTL)
allowed downtime in a 30-day month:
  99.0%      432.0 minutes (7.2 hours)
  99.9%       43.2 minutes
  99.95%      21.6 minutes
  99.99%       4.3 minutes (259 seconds)
  99.999%      0.4 minutes (26 seconds)
```

- **The check rate is steady:** 700,000 checks a second, every second of every day, unlike most systems with daily peaks. Capacity planning is simple, and wasting it is expensive, so spreading the checks evenly matters (section 9).
- **Waiting, not computing:** a check spends most of its time waiting on DNS, the TCP handshake, TLS and the server, so 210,000 checks are in flight at once while CPU needs only about 1,400 cores. Probes use non-blocking I/O (Netty, Java's `HttpClient`, virtual threads) with thousands of connections each; timeouts decide how much concurrency a slow site costs: a site that hangs for its whole 30 s timeout holds a slot 100 times longer than a 300 ms answer.
- **Results are big, incidents are small:** 3.6 TB a day of raw results kept 30 days (109 TB) in a time-series or columnar store; per-monitor rollups by minute for 90 days (62 TB) and by hour for 2 years (8.4 TB) serve charts and reports. Incidents (1.4 million a day under the 0.1% assumption) and alerts (8.6 million notifications a day) fit an ordinary database.
- **Uptime budgets are tiny:** 99.9% allows 43.2 minutes a month, 99.99% only 4.3 minutes, less than one 5-minute interval: you can't measure a 99.99% promise with 5-minute checks (section 10).
- **Status pages are a read spike:** 5,800 views a second on average, 116,000 at a 20 times peak when a big provider is down and everybody checks; served as cached static pages from a CDN.

## 5. Step 3: the API
> **In one line:** monitors, contacts, results and incidents for owners; status pages and subscriptions for the public; a heartbeat URL for pushed checks; an internal check-result feed.
>
> **Picture:** the watch house's counter, the public board, and the bell that cron jobs ring.

- **Monitors:**
  - `POST /v1/monitors {type, target, intervalSec, timeoutSec, regions[], expect: {status, keyword}, contacts[]}` returns `{monitorId}`; `PATCH`, `DELETE`; `POST /v1/monitors/{id}/pause`.
  - `GET /v1/monitors/{id}/results?from&to` (raw for 30 days, rollups after), `GET /v1/monitors/{id}/uptime?period=30d` returns `{uptimePercent, downtimeSec, incidents}`.
- **Incidents and alerts:** `GET /v1/incidents?monitorId`, `POST /v1/incidents/{id}/ack` (stops escalation); `POST /v1/maintenance {monitorIds, from, to}`.
- **Heartbeats:** `GET or POST https://hb.example.com/{secretToken}` from the customer's job; the token is the identity, so it is long and random; the answer is a tiny `200` and the call is cheap to accept at high rates.
- **Status pages (public):** `GET https://status.customer.com/` (static HTML from the CDN), `GET /api/v2/summary.json` (components and open incidents), `POST /subscribe {email}` with double opt-in.
- **Internal:** probes publish `CheckResult {monitorId, region, roundTs, ok, latencyMs, errorKind}` to a log partitioned by monitor id, so one consumer sees all regions' results for a monitor in order.

## 6. Step 4: the data model
> **In one line:** monitors with their next slot, a results store keyed by monitor and time, an incident table that is the source of truth for downtime, and status pages built from it.
>
> **Picture:** the watch list, the round book, the incident ledger and the board.

- **`monitors`:** `(monitor_id, owner_id, type, target, interval_sec, timeout_sec, regions, expect, slot_offset_ms, state: UP | DOWN | PAUSED | MAINTENANCE, state_since, version)`. `slot_offset_ms` is the monitor's fixed place within its interval (section 9).
- **`check_results`** (time-series store): `(monitor_id, ts, region) → ok, latency_ms, error_kind, status_code`; partitioned by monitor id, ordered by time; TTL 30 days. **Rollups:** `(monitor_id, minute | hour) → checks, failures, latency p50/p95/max`.
- **`incidents`:** `(incident_id, monitor_id, started_at, confirmed_at, resolved_at, cause, regions_failed, acked_by)`. Uptime is computed from these intervals, not by counting raw results, so a corrected incident fixes the report.
- **`alerts_sent`:** `(incident_id, contact_id, kind: DOWN | UP | ESCALATION, sent_at, status)` with a unique key on `(incident_id, contact_id, kind)` so a retried event doesn't page twice (Day 84).
- **Status pages:** `pages(page_id, domain)`, `components(component_id, page_id, name, monitor_ids, manual_status)`, `incident_posts(post_id, page_id, title, updates[])`, `subscribers(page_id, email, confirmed)`; each change regenerates the static page and pushes it to the CDN.

## 7. Step 5: the high-level design
> **In one line:** a scheduler hands due checks to probes in several regions, results flow through a partitioned log to an evaluator that decides incidents, an alerter notifies, and a separate status-page service publishes static pages to a CDN.
>
> **Picture:** the roster clerk, the watchmen in three towns, the sergeant who decides, the messenger, and the notice board in the square.

```text
 owners ─▶ API ─▶ monitors DB ──▶ scheduler shards (timing wheel per shard, by monitor id)
                                        │ due checks, per region
                    ┌───────────────────┼────────────────────┐
                    ▼                   ▼                    ▼
              probes EU            probes US            probes APAC     (non-blocking HTTP/TCP/ICMP)
                    └──── CheckResult ──┴──── to a log partitioned by monitor id
                                        ▼
                         evaluator (quorum + confirm + flap rules, state per monitor)
                          │ state changes                    │ all results
                          ▼                                  ▼
                 incidents DB ─▶ alerter ─▶ email/SMS/voice/Slack/webhooks     results store + rollups ─▶ charts, SLA
                          │
                          ▼
           status-page builder ─▶ static pages ─▶ CDN (another provider) ─▶ public
 heartbeats ─▶ ingest edge ─▶ last-seen store ─▶ a timing wheel of deadlines ─▶ evaluator
 watchdog: canary monitors on known-good and known-bad targets, checked by an outside service
```

- **Scheduler:** sharded by monitor id; each shard keeps its monitors in a timing wheel (section 12) and emits due checks to the regions the monitor uses. It must be HA (a standby takes over a shard by lease) and must handle restarts without a burst (section 9).
- **Probes:** stateless workers per region pulling from a per-region queue; each runs thousands of concurrent checks with strict timeouts and records timings (DNS, connect, TLS, first byte).
- **Evaluator:** one owner per monitor (by log partition), holding the latest result per region and the state machine (section 8). When results are missing because a region is down, it decides with the regions it has.
- **Alerter:** deduplicates per incident and contact, retries channels, escalates when unacknowledged, rate-limits per owner and groups a burst into one message.
- **Status pages:** built from incidents and manual posts into static files, hosted far away from the core system (another cloud, another DNS provider) so they work when it doesn't (section 13).

## 8. Deep dive: deciding that a site is down
> **In one line:** a failure seen from one place is usually the network, not the site; alert when a majority of regions fail in the same round, and confirm right away instead of waiting a whole interval.
>
> **Picture:** one watchman who gets no answer might have knocked on the wrong door; two watchmen from different towns getting no answer means the shop is shut.

```java
import java.util.*;

public class UptimeSim {                                                        // Day 86: seeded simulations of an uptime monitor (assumptions in the comments; nothing is measured on real sites)
    static double lognormal(Random r, double median, double sigma) { return median * Math.exp(sigma * r.nextGaussian()); }
    static double exp(Random r, double mean) { return -mean * Math.log(1 - r.nextDouble()); }

    public static void main(String[] a) {
        // ---------- A: when to alert ----------
        int M = 1_000, ROUNDS = 30 * 1440, R = 5; Random r = new Random(86);   // 1,000 monitors checked every minute for 30 days from up to 5 regions
        double BLIP = 0.003, TROUBLE_FAIL = 0.5;                                  // a healthy check fails 0.3% of the time; during regional trouble, 50% of that region's checks fail
        boolean[][] trouble = new boolean[R][ROUNDS]; int troubleRounds = 0;
        for (int g = 0; g < R; g++) for (double t = exp(r, 3 * 1440); t < ROUNDS; t += exp(r, 3 * 1440)) {   // about one episode per region every 3 days, 15 minutes on average
            double len = exp(r, 15); for (int x = (int) t; x < Math.min(ROUNDS, t + len); x++) if (!trouble[g][x]) { trouble[g][x] = true; troubleRounds++; } }
        String[] names = { "one location, one failed check", "one location, 2 failures in a row", "any of 3 locations fails", "2 of 3 locations, same round",
            "2 of 3 locations, 2 rounds in a row", "3 of 5 locations, same round" };
        int P = names.length; long[] falseAlerts = new long[P], falseInTrouble = new long[P], detected = new long[P], detected3 = new long[P]; List<List<Double>> delays = new ArrayList<>(); int[][] falseByRound = new int[6][ROUNDS];
        for (int p = 0; p < P; p++) delays.add(new ArrayList<>());
        long outages = 0, visible = 0, visible3 = 0; double downMinutes = 0;
        for (int m = 0; m < M; m++) {
            double phase = r.nextDouble();                                      // this monitor's checks run at r + phase minutes
            List<double[]> out = new ArrayList<>();                             // true outages: about one every 10 days, median 4 minutes (lognormal, sigma 1.2)
            for (double t = exp(r, 10 * 1440); t < ROUNDS; t += exp(r, 10 * 1440)) { double len = Math.min(lognormal(r, 4, 1.2), 600); out.add(new double[] { t, t + len }); downMinutes += len; t += len; }
            boolean[] down = new boolean[ROUNDS]; int[] firstRound = new int[out.size()]; Arrays.fill(firstRound, -1);
            for (int i = 0; i < out.size(); i++) { double[] o = out.get(i); for (int x = (int) Math.ceil(o[0] - phase); x + phase < o[1] && x < ROUNDS; x++) { if (x >= 0) { down[x] = true; if (firstRound[i] < 0) firstRound[i] = x; } } }
            outages += out.size();
            boolean[] prevCond = new boolean[P]; int[] prevFails = new int[R]; boolean prev23 = false; int[][] openedAt = new int[P][]; 
            List<List<Integer>> opens = new ArrayList<>(); for (int p = 0; p < P; p++) opens.add(new ArrayList<>());
            for (int x = 0; x < ROUNDS; x++) {
                boolean[] fail = new boolean[R]; int f3 = 0, f5 = 0;
                for (int g = 0; g < R; g++) { fail[g] = down[x] || r.nextDouble() < (trouble[g][x] ? TROUBLE_FAIL : BLIP); if (fail[g]) { f5++; if (g < 3) f3++; } }
                boolean c23 = f3 >= 2;
                boolean[] cond = { fail[0], fail[0] && prevFails[0] > 0, f3 >= 1, c23, c23 && prev23, f5 >= 3 };
                for (int p = 0; p < P; p++) {
                    if (cond[p] && !prevCond[p]) {                              // the alert opens on the round its condition first holds
                        boolean real = down[x] || (x > 0 && down[x - 1]);
                        if (real) opens.get(p).add(x);
                        else { falseAlerts[p]++; falseByRound[p][x]++; boolean tr = false; for (int g = 0; g < R; g++) tr |= trouble[g][x]; if (tr) falseInTrouble[p]++; }
                    }
                    prevCond[p] = cond[p];
                }
                for (int g = 0; g < R; g++) prevFails[g] = fail[g] ? prevFails[g] + 1 : 0; prev23 = c23;
            }
            for (int i = 0; i < out.size(); i++) {
                if (firstRound[i] < 0) continue;                               // shorter than the gap between two checks: no check saw it
                double[] o = out.get(i); boolean long3 = o[1] - o[0] >= 3; visible++; if (long3) visible3++;
                int last = (int) Math.ceil(o[1] - phase);                        // the first round after it ended (an alert then still counts: it is about this outage)
                for (int p = 0; p < P; p++) for (int x : opens.get(p)) if (x >= firstRound[i] && x <= last) { detected[p]++; if (long3) detected3[p]++; delays.get(p).add(x + phase - o[0]); break; }
            }
        }
        System.out.printf("A. when to alert: %,d monitors, a check a minute for 30 days; %,d real outages (%,d seen by at least one check, %,d of them 3 minutes or longer)%n", M, outages, visible, visible3);
        System.out.printf("   regional trouble: %,d region-minutes of 216,000 (%.2f%%); a healthy check fails 0.3%% of the time, 50%% during its region's trouble%n", troubleRounds, 100.0 * troubleRounds / (R * ROUNDS));
        System.out.println("   policy                                  false alerts  per monitor  during regional  most at once  outages  caught if   delay   delay");
        System.out.println("                                           in all        per month    trouble          (one minute)  caught   >= 3 min   mean    p95");
        for (int p = 0; p < P; p++) { List<Double> d = delays.get(p); Collections.sort(d); double mean = d.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            System.out.printf("   %-40s %,8d  %9.3f     %6.1f%%       %,8d     %6.1f%%  %6.1f%%  %5.2f m  %5.2f m%n", names[p], falseAlerts[p], (double) falseAlerts[p] / M,
                falseAlerts[p] == 0 ? 0 : 100.0 * falseInTrouble[p] / falseAlerts[p], max(falseByRound[p]), 100.0 * detected[p] / visible, 100.0 * detected3[p] / visible3, mean, d.get((int) (0.95 * (d.size() - 1)))); }

        // ---------- B: when the checks start ----------
        int N = 1_000_000; Random rb = new Random(7); int[] sec = new int[60];
        System.out.println("B. when 1,000,000 one-minute checks start (checks per second; the even spread is 16,667):");
        Arrays.fill(sec, 0); sec[0] = N; System.out.printf("   %-60s peak %,9d%n", "all at second 0 of each minute (cron style)", max(sec));
        Arrays.fill(sec, 0); for (int i = 0; i < N; i++) sec[rb.nextInt(60)]++; System.out.printf("   %-60s peak %,9d%n", "a random second per monitor", max(sec));
        Arrays.fill(sec, 0); for (int i = 0; i < N; i++) sec[Math.floorMod(mix(i), 60_000) / 1000]++; System.out.printf("   %-60s peak %,9d%n", "second = hash(monitor id) mod 60 (stable across restarts)", max(sec));
        Arrays.fill(sec, 0); for (int i = 0; i < N; i++) sec[i * 60 / N]++; System.out.printf("   %-60s peak %,9d%n", "even slots: monitor i at second i x 60 / N", max(sec));
        System.out.printf("   after a 5-minute scheduler outage, running every overdue check at once: %,d checks in the first second (5 missed rounds each)%n", 5 * N);
        System.out.printf("   ... running only the latest missed round, at once: %,d; skipping missed rounds and keeping each monitor's second: %,d%n", N, maxHash(N));

        // ---------- C: how well the check interval measures downtime ----------
        System.out.println("C. measured against true downtime, 20,000 outages (median 4 minutes, lognormal sigma 1.2), measured = failed checks x interval:");
        for (double iv : new double[] { 0.5, 1, 5 }) {
            Random rc = new Random(11); double trueT = 0, measT = 0, absErr = 0; int missed = 0, missedLong = 0, n = 20_000;
            for (int i = 0; i < n; i++) { double len = Math.min(lognormal(rc, 4, 1.2), 600), start = rc.nextDouble() * iv;   // start within one interval after a check at 0
                int fails = 0; for (double t = iv; t < start + len; t += iv) if (t >= start) fails++;   // checks at iv, 2iv, ...: a check fails if the site is down then
                double meas = fails * iv; trueT += len; measT += meas; absErr += Math.abs(meas - len); if (fails == 0) { missed++; if (len >= 3) missedLong++; } }
            System.out.printf("   every %-5s total measured %6.1f%% of true; mean error %5.2f min an outage; outages never seen %5.1f%% (%d of them 3 minutes or longer)%n",
                iv == 0.5 ? "30 s:" : iv == 1 ? "1 min:" : "5 min:", 100 * measT / trueT, absErr / n, 100.0 * missed / n, missedLong);
        }
        System.out.printf("   (the monitors of part A were truly down %,.0f minutes in all: %.4f%% of 43,200,000 monitor-minutes, uptime %.3f%%)%n", downMinutes, 100 * downMinutes / (M * 43_200.0), 100 - 100 * downMinutes / (M * 43_200.0));
    }
    static int mix(int h) { h ^= h >>> 16; h *= 0x45d9f3b; h ^= h >>> 16; h *= 0x45d9f3b; h ^= h >>> 16; return h; }
    static int max(int[] s) { int m = 0; for (int x : s) m = Math.max(m, x); return m; }
    static int maxHash(int n) { int[] s = new int[60]; for (int i = 0; i < n; i++) s[Math.floorMod(mix(i), 60_000) / 1000]++; return max(s); }
}
```

Real output (JDK 21):

```text
A. when to alert: 1,000 monitors, a check a minute for 30 days; 2,981 real outages (2,841 seen by at least one check, 1,763 of them 3 minutes or longer)
   regional trouble: 1,144 region-minutes of 216,000 (0.53%); a healthy check fails 0.3% of the time, 50% during its region's trouble
   policy                                  false alerts  per monitor  during regional  most at once  outages  caught if   delay   delay
                                           in all        per month    trouble          (one minute)  caught   >= 3 min   mean    p95
   one location, one failed check            214,722    214.722       41.6%            521       99.2%    99.4%   0.49 m   0.94 m
   one location, 2 failures in a row          41,593     41.593       99.1%            275       82.9%    99.9%   1.48 m   1.94 m
   any of 3 locations fails                  593,692    593.692       37.1%            524       98.2%    98.3%   0.49 m   0.94 m
   2 of 3 locations, same round                3,682      3.682       69.0%             10      100.0%   100.0%   0.49 m   0.94 m
   2 of 3 locations, 2 rounds in a row             4      0.004      100.0%              1       82.8%   100.0%   1.48 m   1.94 m
   3 of 5 locations, same round                   50      0.050       72.0%              3      100.0%   100.0%   0.49 m   0.94 m
B. when 1,000,000 one-minute checks start (checks per second; the even spread is 16,667):
   all at second 0 of each minute (cron style)                  peak 1,000,000
   a random second per monitor                                  peak    16,941
   second = hash(monitor id) mod 60 (stable across restarts)    peak    16,969
   even slots: monitor i at second i x 60 / N                   peak    16,667
   after a 5-minute scheduler outage, running every overdue check at once: 5,000,000 checks in the first second (5 missed rounds each)
   ... running only the latest missed round, at once: 1,000,000; skipping missed rounds and keeping each monitor's second: 16,969
C. measured against true downtime, 20,000 outages (median 4 minutes, lognormal sigma 1.2), measured = failed checks x interval:
   every 30 s: total measured  100.0% of true; mean error  0.17 min an outage; outages never seen   1.3% (0 of them 3 minutes or longer)
   every 1 min: total measured  100.0% of true; mean error  0.34 min an outage; outages never seen   4.8% (0 of them 3 minutes or longer)
   every 5 min: total measured  100.0% of true; mean error  1.73 min an outage; outages never seen  31.3% (685 of them 3 minutes or longer)
   (the monitors of part A were truly down 23,708 minutes in all: 0.0549% of 43,200,000 monitor-minutes, uptime 99.945%)
```

- **One check from one place cries wolf (A):** 214.7 false alerts per monitor per month, about 7 a day, while the site was really down only about 3 times a month. Users would mute it on day one.
- **More places with "any fails" is worse:** 593.7 false alerts a month, because each extra region adds its own blips. Locations help only with a quorum.
- **"2 failures in a row" from one place helps less than it seems:** 41.6 false alerts a month, and 99.1% of them came from regional trouble, which lasts many minutes and hits **every monitor at once**: up to 275 monitors paged in the same minute. Waiting doesn't filter a problem near the probe; asking another place does. It also adds a minute of delay (1.48 minutes on average against 0.49) and misses outages that only one check saw (82.9% caught).
- **2 of 3 regions in the same round:** 3.7 false alerts a month (58 times fewer than one place), all seen outages caught, and no extra delay (0.49 minutes on average, 0.94 at p95). Its remaining false alerts need two bad regions at once (69.0% happened during some region's trouble) or two blips together.
- **2 of 3 for 2 rounds:** 0.004 false alerts a month (4 in 30,000 monitor-days), but an extra minute and 82.8% of outages caught, because outages shorter than a minute fail only one round. **3 of 5 in one round:** 0.05, with no delay; more regions cost more checks.
- **What real systems do (not simulated):** check from one region per round to save cost, and when it fails, **re-check immediately from 2–3 other regions** and alert only if most of them fail too. That gets the quorum's accuracy with roughly one check per round and adds seconds, not an interval. Results from a region that is failing for many monitors at once are treated as suspect: if 30% of all checks from Frankfurt fail in the same minute, the problem is Frankfurt.
- **Not "down" but "degraded":** a response slower than the user's limit, or a keyword missing while the status is 200, is reported separately; slowness from one far region is usually the network.
- **Recovery and flapping:** close the incident after the site is up in a majority of regions for 1–2 rounds (hysteresis), and if a monitor changes state too often in a window (Nagios measures the percentage of state changes in the last 21 checks, as I know it), mark it flapping and send one message, not one per change (practice C6).
- **Missed results are not failures:** if no result came from a region (the probe died), the evaluator must not count it as down; it uses the other regions and alerts the operators about the probe.

## 9. Deep dive: scheduling millions of checks evenly
> **In one line:** give every monitor a fixed, spread-out offset within its interval, and never let a restart or a backlog run everything at once.
>
> **Picture:** the watchmen don't all start at midnight; each shop has its own minute past the hour, written on the roster, and after a sick night they start from the current shop, not by knocking on every door they missed.

- **Cron style is a disaster (B):** if every one-minute check runs at second 0, 1,000,000 checks start in one second and nothing for the other 59: probes, the network and the targets (many customers share hosts) see a spike 60 times the average.
- **Spread offsets:** a random second per monitor peaked at 16,941 checks in a second, and a hash of the monitor id at 16,969, against a perfectly even 16,667 (1.8% above it). The hash is better in practice: the offset is the same after every restart and on every scheduler replica, with nothing to store, and it's the same idea as consistent hashing (Day 4). Store it (`slot_offset_ms`) if you want to rebalance by hand.
- **Exactly even slots** (monitor i at second i × 60 / N) peak at 16,667 but shift every monitor when one is added; a hash or a stored offset doesn't.
- **Restarts and backlogs:** after a 5-minute pause, running every missed check would start 5,000,000 checks at once; running only the latest missed one per monitor still starts 1,000,000. Skip missed rounds and resume at each monitor's own offset: the peak stays 16,969. A missed round is a gap in the data, shown as "no data", not as down.
- **Fairness and isolation:** a shard per monitor-id range, a per-target limit (many monitors on the same host or IP are spread out so the monitor doesn't become a DDoS), and per-customer quotas.
- **Clock drift:** shards schedule from a monotonic clock and time-stamp results with synchronized wall time (NTP); the evaluator groups results into rounds by the scheduled slot, not by the arrival time.

## 10. Deep dive: measuring uptime and the status page
> **In one line:** downtime comes from incidents, measured to within about one interval; short intervals are needed for high nines; the status page shows incidents and components, generated as static files.
>
> **Picture:** the incident ledger is what the monthly report reads; the board in the square is a copy, printed and nailed up after every change.

- **Failed checks × interval is fair on average, wrong per outage (C):** the total matched the true downtime (100.0% at every interval), but each outage was off by 0.17, 0.34 and 1.73 minutes on average with 30-second, 1-minute and 5-minute checks.
- **Short outages vanish:** with 5-minute checks, 31.3% of outages were never seen by any check, 685 of them 3 minutes or longer; at 1 minute 4.8% vanished and none of them were 3 minutes long. A 99.99% target allows 4.3 minutes a month: one unseen outage spends it all.
- **Report from incidents:** uptime = 1 − (merged incident time − maintenance overlap) / period (practice C3). Merging matters when incidents overlap (a site and its API), and maintenance windows the customer announced are excluded only if the SLA says so.
- **Burn-rate alerts for SLOs:** instead of a page per outage, alert when the error budget burns too fast, e.g. 14.4 times the allowed rate over both 1 hour and 5 minutes (Google's SRE workbook pattern, as I know it), so short blips don't page and long ones do quickly (practice C5).
- **The status page:** each component's state is the worst of its monitors' states (or a human's override), the 90-day bar shows each day's worst state, and incident posts are written by people because automatic text ("HTTP 503 from 2 regions") doesn't tell customers what they care about. The page is regenerated on every change and pushed to a CDN with a short TTL (30–60 s); subscribers get the same update by email or SMS through a queue.

## 11. Deep dive: running a check
> **In one line:** time each step, use strict timeouts, follow what a browser would follow within limits, and never let a check reach places it shouldn't.
>
> **Picture:** the watchman's knock: how long to the gate, to the door, until someone answers, and what was said.

- **Steps and timings:** DNS lookup (with its own timeout and no long-lived cache, or DNS failures hide), TCP connect, TLS handshake (record the certificate's expiry and warn 30, 14 and 7 days before), request, first byte, full body; each failure gets an error kind so the alert can say "TLS handshake failed" instead of "down".
- **HTTP rules:** follow up to a few redirects, compare the status with the expected set, search the body for a keyword (or its absence), cap the body size read (1 MB), send an honest `User-Agent` so customers can allow the probes, and don't keep connections alive between checks (a reused connection hides DNS and TLS problems).
- **Timeouts are the main cost lever:** a 30 s timeout on a hung site holds a slot 100 times longer than a normal check; set per monitor and enforce a total deadline.
- **Security:** the target is user input, so probes must refuse private and internal addresses after DNS resolution (and again after each redirect), or a monitor becomes a way to read the cloud metadata endpoint or internal services (server-side request forgery). Probes run in an isolated network with no access to the company's own systems.
- **Other types:** TCP port (connect only), ICMP ping (raw sockets or a helper), DNS record checks, heartbeat monitors (a deadline per token in a timing wheel; a late heartbeat is "down"), and synthetic browser checks (a headless browser running a script; 10–100 times more expensive, so minutes apart).

## 12. Deep dive: finding the checks that are due, timed
> **In one line:** a priority queue costs O(log n) per check; a timing wheel files each monitor under its next slot and costs O(1), and at 7 million checks it was several times faster.
>
> **Picture:** a priority queue is a pile kept sorted by "next knock"; a timing wheel is a wall of 524,288 pigeonholes, one per millisecond, and the clerk empties one hole each millisecond.

```java
import java.util.*;

public class UptimeBench {                                                      // Day 86: timing three ways to find the checks that are due (times vary by machine; the counts must match)
    static final int N = 1_000_000, HORIZON = 600_000;                          // 1,000,000 monitors, 10 minutes of scheduler time in milliseconds
    static int[] interval = new int[N], offset = new int[N];

    static long[] boxedQueue() {                                                // java.util.PriorityQueue<Long>: key = due time << 20 | id
        PriorityQueue<Long> pq = new PriorityQueue<>(N);
        for (int i = 0; i < N; i++) pq.add(((long) offset[i] << 20) | i);
        long count = 0, sum = 0;
        while (true) { long k = pq.peek(); long due = k >>> 20; if (due >= HORIZON) break; pq.poll(); int id = (int) (k & 0xFFFFF);
            count++; sum += id ^ due; pq.add(((due + interval[id]) << 20) | id); }
        return new long[] { count, sum };
    }
    static long[] primitiveHeap() {                                             // the same min-heap on a long[]: no boxing; replace-top instead of poll + add
        long[] h = new long[N]; int n = 0;
        for (int i = 0; i < N; i++) { long k = ((long) offset[i] << 20) | i; int c = n++; while (c > 0 && h[(c - 1) / 2] > k) { h[c] = h[(c - 1) / 2]; c = (c - 1) / 2; } h[c] = k; }
        long count = 0, sum = 0;
        while (true) { long k = h[0]; long due = k >>> 20; if (due >= HORIZON) break; int id = (int) (k & 0xFFFFF);
            count++; sum += id ^ due; long nk = ((due + interval[id]) << 20) | id;
            int c = 0; while (true) { int l = 2 * c + 1; if (l >= n) break; int s = (l + 1 < n && h[l + 1] < h[l]) ? l + 1 : l; if (h[s] >= nk) break; h[c] = h[s]; c = s; } h[c] = nk; }
        return new long[] { count, sum };
    }
    static long[] timingWheel() {                                               // a timing wheel: one slot per millisecond, 2^19 slots (longer than the 300 s top interval); each slot is a linked list through next[]
        int S = 1 << 19, mask = S - 1; int[] head = new int[S], next = new int[N]; Arrays.fill(head, -1);
        for (int i = 0; i < N; i++) { int s = offset[i] & mask; next[i] = head[s]; head[s] = i; }
        long count = 0, sum = 0;
        for (int now = 0; now < HORIZON; now++) {
            int s = now & mask, id = head[s]; head[s] = -1;
            while (id >= 0) { int nx = next[id]; count++; sum += id ^ now; int t = (now + interval[id]) & mask; next[id] = head[t]; head[t] = id; id = nx; }
        }
        return new long[] { count, sum };
    }

    public static void main(String[] a) {
        Random r = new Random(86);
        for (int i = 0; i < N; i++) { double u = r.nextDouble(); interval[i] = u < 0.1 ? 30_000 : u < 0.5 ? 60_000 : 300_000; offset[i] = r.nextInt(interval[i]); }
        String[] names = { "PriorityQueue<Long> (boxed, poll + add)", "binary heap on long[] (replace top)", "timing wheel (1 ms slots, linked lists)" };
        long[] ref = null;
        for (int rep = 0; rep < 2; rep++) for (int w = 0; w < 3; w++) {
            long t0 = System.nanoTime(); long[] res = w == 0 ? boxedQueue() : w == 1 ? primitiveHeap() : timingWheel(); long ns = System.nanoTime() - t0;
            if (ref == null) ref = res; else if (ref[0] != res[0] || ref[1] != res[1]) throw new AssertionError("results differ");
            if (rep == 1) System.out.printf("%-42s %,d checks due in 10 minutes, %,6.0f ms, %6.1f ns a check%n", names[w], res[0], ns / 1e6, (double) ns / res[0]);
        }
        System.out.printf("all three found the same %,d due checks (checksum %d); first round of each was a warm-up and is not shown%n", ref[0], ref[1]);
    }
}
```

Real output (JDK 21):

```text
PriorityQueue<Long> (boxed, poll + add)    6,995,464 checks due in 10 minutes,  4,559 ms,  651.7 ns a check
binary heap on long[] (replace top)        6,995,464 checks due in 10 minutes,  1,215 ms,  173.7 ns a check
timing wheel (1 ms slots, linked lists)    6,995,464 checks due in 10 minutes,    178 ms,   25.4 ns a check
all three found the same 6,995,464 due checks (checksum 3591813413712); first round of each was a warm-up and is not shown
```

- **Over 7 runs,** ns per due check, for 6,995,464 due checks in 10 minutes of scheduler time among 1,000,000 monitors (10% every 30 s, 40% every minute, 50% every 5 minutes):

  | Structure | ns per check | Cost per check |
  |---|---|---|
  | `PriorityQueue<Long>` (poll + add) | 613–700 | O(log n), a boxed `Long` per add |
  | binary heap on `long[]` (replace top) | 166–194 | O(log n), no allocation |
  | timing wheel, 1 ms slots, intrusive linked lists | 22.9–29.0 | O(1) |

- **Boxing costs a lot:** the same heap algorithm on a `long[]` was about 3.3–4.2 times faster than `PriorityQueue<Long>`, which allocates a `Long` per insert and compares through `compareTo`; replacing the top in one sift-down also does half the work of `poll` followed by `add`.
- **The wheel wins by about 5.7–8.1 times over the primitive heap:** each check is "unlink from this slot, link into slot (now + interval) mod size", with no comparisons; the cost is one pass over every slot, including empty ones (600,000 here, cheap).
- **When a wheel needs more:** if intervals can be longer than the wheel (2^19 ms is about 8.7 minutes), keep a round counter per entry or use hierarchical wheels (seconds, minutes, hours), as Kafka's purgatory and Netty's `HashedWheelTimer` do (as I know it). Slots coarser than 1 ms trade precision for fewer slots.
- **All three found the same checks,** with the same checksum, on every run: a timing wheel must not change *which* checks run, only how fast they're found.
- **One machine's numbers:** the box is shared and the ranges are wide; the ratios are the point. Either way, the scheduler is not the bottleneck: even the boxed queue handles 700,000 checks a second on about half a core.

## 13. Failures: when the monitor itself has trouble
> **In one line:** a monitor must fail loudly, not silently; a probe region's problems must not become customers' alerts; and the status page must not share fate with what it reports.
>
> **Picture:** who watches the watchmen, and a notice board that isn't nailed to the town hall.

- **A probe region fails or its network is bad:** many monitors fail from that region at once; the evaluator sees the correlation and stops trusting that region (and quorum already protects). Alert operators, not customers.
- **The scheduler or evaluator stops:** no checks means no alerts, which looks exactly like "all is well". Run canary monitors (a target that is always up and one that is always down) and a watchdog outside the system (another provider, a heartbeat) that pages the operators if the canaries' alerts don't arrive.
- **The alerter's channels fail:** SMS providers and email services have outages; keep two providers per channel, retry with back-off, and fall back to another channel for escalations.
- **The status page shares fate:** when a big provider is down, a status page hosted on it can't be updated. In 2017 an S3 outage in AWS's main US region meant AWS's own status dashboard couldn't show it properly at first, because it depended on S3 (as I know it). Host status pages on another provider, with another DNS provider, as static files.
- **Alert storms:** a big cloud outage takes down thousands of customers' sites at once; the alerter queues by priority, merges several monitors of one owner into one message, and rate-limits per phone number, while the status-page builder may face thousands of updates: coalesce rebuilds per page.
- **Abuse:** monitors used to load-test or attack a site (a 30-second interval on 1,000 monitors at the same target): per-target limits and verification of ownership for short intervals.

## 14. Java built-ins used today, explained
> **In one line:** seeded `Random` for the simulations, `PriorityQueue` and how it sifts, packing two numbers into a `long`, an intrusive linked list in arrays, `Math.floorMod` and `System.nanoTime`.
>
> **Picture:** the clerk's tools.

- **`new Random(seed)`, `nextDouble`, `nextGaussian`, `nextInt(bound)`:** the same seed gives the same simulation. An exponential wait with mean m is `−m · ln(1 − u)`; a lognormal length is `median · e^(σ·z)`.
- **`PriorityQueue<E>`:** a binary min-heap in an `Object[]`: the parent of index i is `(i − 1) / 2`, children `2i + 1` and `2i + 2`. `add` puts the element at the end and **sifts up** while it's smaller than its parent; `poll` takes index 0, moves the last element to the top and **sifts down** to the smaller child; both O(log n); `peek` is O(1); iteration order is not sorted. With `Long`, every `add` boxes (values outside −128..127 aren't cached) and each comparison calls `compareTo`. A simple equivalent of sift-down for a `long[]` heap:
  ```java
  int c = 0;                                                        // put key k at the root and push it down
  while (true) {
      int l = 2 * c + 1; if (l >= n) break;                         // no children: stop
      int s = (l + 1 < n && h[l + 1] < h[l]) ? l + 1 : l;           // the smaller child
      if (h[s] >= k) break;                                          // heap order holds: stop
      h[c] = h[s]; c = s;                                            // move the child up, go down
  }
  h[c] = k;                                                          // O(log n) time, O(1) space
  ```
- **Packing `(due << 20) | id` into a `long`:** sorting by the packed value sorts by due time, then id, with a single primitive comparison; 20 bits hold ids up to 1,048,575 and `k >>> 20` and `k & 0xFFFFF` unpack them. It breaks silently if an id needs more bits, so check the limits.
- **An intrusive linked list in arrays (`head[slot]`, `next[id]`):** each monitor is in exactly one slot, so one `next` int per monitor is the whole list; insert at the head is O(1) and allocates nothing. `Arrays.fill(head, -1)` marks empty slots.
- **`Math.floorMod(x, m)`:** a remainder that is never negative (`-7 % 60` is −7, `floorMod(-7, 60)` is 53), needed after a hash that can be negative. **`slot & mask`** is the same for a power-of-two size and non-negative values.
- **`System.nanoTime()`:** a monotonic clock for measuring durations (never for wall-clock times); the first round of each structure was a warm-up so the JIT compiles it before timing.
- **`Collections.sort` on the delays and `stream().mapToDouble(...).average()`:** the p95 delay is the element at index 0.95 × (n − 1) of the sorted list.

## 15. Common mistakes
> **In one line:** alerting on one failure from one place, adding places without a quorum, cron-style schedules, bursts after restarts, long intervals for high SLAs, and a status page on the same infrastructure.
>
> **Picture:** the watch's list of rookie errors.

1. **Alerting on one failed check from one place:** 214.7 false alerts per monitor per month in the simulation.
2. **Adding regions with "any fails":** 593.7; regions help only with a quorum.
3. **"Wait for 2 failures in a row" as the only filter:** regional trouble lasts minutes and still paged up to 275 monitors in one minute; ask another region instead.
4. **Counting a missing result as a failure:** a dead probe becomes thousands of false alerts.
5. **Running all checks at second 0:** 1,000,000 in one second instead of 16,667.
6. **Catching up after a restart by running every missed check:** 5,000,000 at once; skip missed rounds.
7. **Promising 99.99% with 5-minute checks:** 31.3% of outages invisible; the whole monthly budget is 4.3 minutes.
8. **Computing uptime from raw results instead of incidents:** corrections and maintenance windows can't be applied.
9. **Hosting the status page and the alerting on the same provider as everything else.**
10. **No SSRF protection on targets:** a monitor that can reach internal addresses is a hole.
11. **`PriorityQueue<Long>` for millions of timers:** about 24–27 times slower than a timing wheel here; not a bottleneck at this scale, but it's the classic interview follow-up.

## 16. Every-corner checklist
> **In one line:** tick each before you call it done.
>
> **Picture:** the watch's end-of-night form.

- [ ] Each monitor has a stable offset within its interval; no cron-style alignment; missed rounds are skipped, not replayed.
- [ ] Checks run from at least 3 regions; "down" needs a majority, with an immediate re-check from other regions.
- [ ] Missing results are not failures; region-wide failure spikes are detected and suppressed.
- [ ] Recovery has hysteresis; flapping is detected and reported once.
- [ ] Every check has a total deadline; DNS, connect, TLS and first-byte times are recorded with an error kind.
- [ ] Targets are checked against private ranges after every DNS resolution and redirect.
- [ ] Alerts are idempotent per incident and contact, escalate when not acknowledged, and respect maintenance windows.
- [ ] Uptime comes from incidents, with maintenance handled as the SLA says.
- [ ] The status page is static, on a CDN on another provider, with short TTLs.
- [ ] Canary monitors and an outside watchdog page the operators if the pipeline stops.

## 17. Interview questions with answers
> **In one line:** short answers you can say aloud.
>
> **Picture:** the watch's FAQ.

1. **How do you avoid false alerts?** Check from several regions and alert only when a majority fails, re-checking from other regions right away; ignore missing results; suppress a region that fails for many monitors at once. In the simulation, 2 of 3 regions cut false alerts from 214.7 to 3.7 per monitor a month with no extra delay.
2. **How fast can you detect an outage?** About half an interval on average plus the confirmation: 0.49 minutes with 1-minute checks and a same-round quorum; waiting for a second round adds a full interval.
3. **How do you schedule 20 million periodic checks?** A sharded scheduler; each monitor gets a stable offset (a hash of its id) within its interval; each shard keeps a timing wheel; due checks go to per-region queues; restarts skip missed rounds.
4. **Priority queue or timing wheel?** A heap is O(log n) per timer and simple; a timing wheel is O(1) when intervals are bounded and was several times faster here; use hierarchical wheels for long intervals.
5. **How many probes do you need?** 700,000 checks a second at 300 ms each means 210,000 in flight (Little's law); that is 70,000 per region; with non-blocking I/O at a few thousand per machine, a few dozen machines per region plus headroom for retries and a lost region.
6. **How do you compute uptime for an SLA?** Merge incident intervals, subtract maintenance if the SLA allows, divide by the period; check intervals must be short enough: 99.99% is 4.3 minutes a month.
7. **How do you design the status page?** Components mapped to monitors and set by people, incident posts with updates, generated as static files on a CDN on another provider, subscribers notified through a queue.
8. **What happens if your own system goes down?** Canaries and an outside watchdog page the operators; the scheduler and evaluator are HA by shard leases; probes in several regions; alert channels with two providers each.
9. **How do heartbeat monitors work?** The customer's job calls a secret URL; the system stores the last time and keeps a deadline per token; if the deadline passes, the evaluator opens an incident.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.
>
> **Picture:** the watch's incident log.

1. **"At 02:10, 4,000 customers got a 'site down' page, and all their sites were fine."** One region's network failed; the alert needed only one region or counted missing results as failures. Require a quorum and suppress region-wide spikes.
2. **"Our site was down for 3 minutes and you never told us."** 5-minute interval, or the alert waits for 2 rounds; check the monitor's interval and the confirmation rule.
3. **"Response times jump every minute at :00."** Checks are aligned to the minute (cron style) or a restart replayed missed rounds; spread offsets.
4. **"Your SLA report says 99.95% but we had a 40-minute outage."** Downtime counted only full failed rounds, or the outage fell in a maintenance window, or one region's results were averaged in; compute from incidents.
5. **"The status page still says 'operational' during the outage."** It depends on the system that's down, or the CDN TTL is long, or the component isn't mapped to the monitor.
6. **"A customer's monitor hits our internal admin page."** The target resolved to a private IP (DNS rebinding or a redirect); enforce the address check after every resolution and redirect.
7. **"We got 50 'down' and 'up' messages in an hour."** Flapping without hysteresis; close incidents only after stable recovery and send one flapping notice.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the trainee watchman's first week and pocket card.

- **Practice:** [Day 86 practice problems](day-86-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (a quorum alert state machine with hysteresis, spreading check offsets and finding the busiest second, uptime from merged incidents and maintenance windows, incidents from a stream of check results, an error-budget burn-rate alert, and flap detection).
- **Quick revision:**
  - Checks a second = monitors / interval × regions; in flight = rate × check time.
  - One place, one failure: lots of false alerts; a majority of regions in the same round, with immediate re-checks from other regions.
  - Missing results are not failures; region-wide spikes are the probe's problem.
  - Stable hash offsets; skip missed rounds after a restart; a timing wheel per scheduler shard.
  - Uptime from incidents; 99.9% = 43.2 min a month, 99.99% = 4.3 min; intervals must be shorter than the budget.
  - Status page static, on another provider, behind a CDN.
