# System Design Day 14: Design a notification system (requirements, estimates, API, data model, preferences, quiet hours and frequency caps, deduplication, aggregation and digests, priority queues, provider delivery with retries and failover, device-token hygiene, campaigns across time zones, push/email/SMS specifics, tracking, failures)

**Goal:**
- Design one platform that every team uses to notify users by push, email, SMS and in-app messages: a password code in seconds, an order update reliably, a marketing campaign to 100 million people without drowning the codes.
- Work through what makes notifications hard: user preferences and quiet hours, never sending duplicates, grouping noisy events, priorities, unreliable third-party providers, dead device tokens, and the rules of Apple, Google and the email providers.
- Size it and know what to shed first when things go wrong.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, routing decisions, queue delays, retry timelines and campaign spreads were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **Apple's APNs documentation** (payloads up to 4,096 bytes, 5,120 for VoIP; `apns-collapse-id` up to 64 bytes merges notifications into one; `apns-priority` 10 sends immediately, 5 and 1 take power into account and may be grouped and delivered in bursts; when a device is offline APNs stores only one notification per app, usually the latest; a 410 `Unregistered` response means stop sending to that token; 5xx errors may be retried with back-off, while `BadDeviceToken`, `Unregistered`, `ExpiredToken` and `PayloadTooLarge` must not be retried; `TooManyRequests` may be retried after a delay), the **Firebase Cloud Messaging API reference** (a time-to-live of up to 4 weeks, also the default; at most 4 different collapse keys per device at a time; payloads up to 4,096 bytes) and **Gmail's email sender guidelines** (from 1 February 2024, senders of more than 5,000 messages a day to Gmail must use SPF, DKIM and DMARC, keep the user-reported spam rate below 0.3% (ideally below 0.1%), and give marketing messages one-click unsubscribe headers, honouring unsubscribes within 48 hours).

---

## 1. The problem
> **In one line:** accept "notify this user about this event" from any service, decide whether, when, how and how often to tell them (respecting their preferences, time zone and attention), render it in their language, deliver it through Apple, Google, email and SMS providers that fail and throttle, and record what happened.
>
> **Picture:** a city's mail-and-messenger office: departments drop off messages, clerks check each resident's wishes (no calls after 10 PM, letters only for bills), bundle trivial notes, rush urgent telegrams past the junk mail, and switch couriers when one breaks down.

Without a shared platform each team builds its own sender, users get five notifications for one event at 3 AM, a marketing blast delays login codes, and nobody knows whether anything arrived. The platform's hard parts are judgement (should we send?), reliability (exactly once, despite retries), priority, and third-party constraints.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the mail office's rulebook glossary.

| Term | Meaning in plain words |
|---|---|
| Event | Something happened ("order 77 shipped"), sent by a product service. |
| Notification | One message to one user on one channel, created from an event and a template. |
| Channel | Push (APNs, FCM), email, SMS, in-app inbox, web push. |
| Category | The kind of notification (security, orders, social, marketing); preferences are per category and channel. |
| Transactional vs promotional | Triggered by the user's own activity (codes, receipts) vs marketing; different rules and priorities. |
| Quiet hours | A user's local hours when non-urgent notifications are held. |
| Frequency cap | At most N notifications of some kind per user per period. |
| Collapse / digest | Replacing or grouping several notifications into one ("Asha and 4 others liked…"). |
| Provider | The external service that actually delivers: APNs, FCM, an email service, an SMS gateway. |
| Device token | The address of one app install for push; it changes and dies. |

## 3. Step 1: requirements
> **In one line:** multi-channel delivery with per-user preferences, quiet hours, caps, templates and localisation; codes in seconds, no duplicates, campaigns that never delay transactional messages; full delivery tracking; about a billion notifications a day.
>
> **Picture:** the office's service charter: urgent telegrams in seconds, residents' wishes always respected, nothing delivered twice, and a ledger of every delivery.

**Functional:**
1. An API for services to send an event to a user (or a list or segment), naming a template and category.
2. Channels: push (iOS, Android, web), email, SMS, in-app inbox.
3. User preferences per category and channel; unsubscribe; quiet hours in the user's time zone; frequency caps.
4. Templates with localisation and personalisation; a preview tool.
5. Aggregation (collapse, digests) and scheduling (send at 9 AM local time).
6. Campaigns to segments of millions; cancellation mid-campaign.
7. Tracking: sent, delivered, opened, clicked, bounced, unsubscribed; per-notification status queries.

**Non-functional:**
- **Latency:** security codes and alerts delivered to the provider in under 2 seconds at p99; others within a minute; campaigns over minutes to hours.
- **Reliability:** an accepted notification is delivered or definitively failed; never duplicated by our retries.
- **Isolation:** promotional volume must never slow transactional or security notifications.
- **Scale:** 1 billion notifications a day, campaign peaks of tens of thousands per second.
- **Compliance:** unsubscribe honoured within 48 hours (Gmail rules), consent for SMS, data retention limits.

**Out of scope:** writing the marketing segmentation engine and the provider internals.

## 4. Step 2: estimates
> **In one line:** about 11,600 notifications per second on average and 58,000 at peak, a 100-million-person campaign needs 27,778 per second for an hour, SMS is the expensive channel, and the delivery log with status events is about 81 TB for 90 days.
>
> **Picture:** counting letters, telegrams and postcards per hour, and the courier bill.

Assumptions: 1 billion notifications a day; mix 70% push, 20% email, 8% in-app, 2% SMS; peak 5 × average (campaigns plus evening activity); a campaign of 100 million users sent over one hour; 500 bytes of log per notification kept 90 days, with 4 status events of 100 bytes each; SMS assumed at $0.01 each and email at $0.0001 each (assumed round prices for estimating; real prices vary by country and contract).

```java
public class Estimate {                                                         // notification platform sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double perDay = 1e9, avg = perDay / 86_400, peak = avg * 5;             // notifications per day and per second
        System.out.printf("notifications: %,.0f/s average, %,.0f/s peak%n", avg, peak); // load
        String[] ch = {"push", "email", "in-app", "SMS"}; double[] share = {0.70, 0.20, 0.08, 0.02}; // channel mix
        for (int i = 0; i < 4; i++) System.out.printf("  %-6s %,13.0f/day = %,7.0f/s average%n", ch[i], perDay * share[i], avg * share[i]); // per channel
        System.out.printf("campaign: 100,000,000 users in 1 hour = %,.0f/s on top of normal traffic%n", 100e6 / 3_600); // a blast
        System.out.printf("daily cost: SMS %,.0f x $0.01 = $%,.0f; email %,.0f x $0.0001 = $%,.0f%n", perDay * 0.02, perDay * 0.02 * 0.01, perDay * 0.20, perDay * 0.20 * 0.0001); // money
        System.out.printf("log: %.0f GB/day of notifications + %.0f GB/day of status events; 90 days = %.0f TB%n", perDay * 500 / 1e9, perDay * 4 * 100 / 1e9, perDay * 900 * 90 / 1e12); // storage
    }                                                                           // end main
}                                                                               // end class
```

```text
notifications: 11,574/s average, 57,870/s peak
  push     700,000,000/day =   8,102/s average
  email    200,000,000/day =   2,315/s average
  in-app    80,000,000/day =     926/s average
  SMS       20,000,000/day =     231/s average
campaign: 100,000,000 users in 1 hour = 27,778/s on top of normal traffic
daily cost: SMS 20,000,000 x $0.01 = $200,000; email 200,000,000 x $0.0001 = $20,000
log: 500 GB/day of notifications + 400 GB/day of status events; 90 days = 81 TB
```

What the numbers decide: throughput is moderate (tens of thousands per second) and the workers are mostly waiting on providers, so the design is about **queues, isolation and judgement** rather than raw speed. SMS costs 10 times all email combined even at 2% of volume: send SMS only when it's the right channel (codes, critical alerts), with abuse limits. A campaign at 27,778 per second is bigger than average traffic, so it gets its own queue and rate.

## 5. Step 3: the API
> **In one line:** services send an event naming a user (or a segment), a template, a category and an idempotency key; the platform answers at once with an id and does the rest asynchronously; users manage preferences; providers call back with delivery status.
>
> **Picture:** the drop-off counter takes the message and gives a receipt number; residents fill in a wishes form; couriers bring back signed slips.

```text
POST /v1/notifications
  {idempotency_key: "order-77-shipped", user_id: "u42", category: "orders",
   template: "order_shipped", data: {order_id: 77, eta: "Tue"}, channels: ["push","email"],
   priority: "normal", send_at: null, expires_at: "2026-12-06T00:00:00Z"}
  -> 202 {notification_id: "n-91c..."}          (the same key returns the same id)

POST /v1/campaigns  {segment_id, template, category: "marketing", send_window, local_time: "09:00"}
DELETE /v1/campaigns/{id}                       (stop what hasn't been sent)
GET  /v1/notifications/{id}                     -> {status per channel: queued|sent|delivered|opened|failed}

GET/PUT /v1/users/{id}/preferences  {categories: {marketing: {email: false, push: true}}, quiet_hours: {start: "22:00", end: "08:00", tz: "Asia/Kolkata"}}
POST /v1/users/{id}/devices  {platform: "ios", token: "..."}   /  DELETE on logout
POST /v1/unsubscribe/{signed_token}             (one-click, from the email header)
POST /v1/provider-callbacks/{provider}          (delivery receipts, bounces, complaints)
```

## 6. Step 4: the data model
> **In one line:** preferences and device tokens per user, templates with versions and translations, a notification record with a status per channel, a deduplication store, and an append-only event log for tracking.
>
> **Picture:** residents' wish cards, an address book of doorbells, a cabinet of letter templates, and the delivery ledger.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Preferences | Key-value / SQL, cached | `user_id → {category → channels on/off, quiet_hours, tz, locale}` | Read on every notification: cache it |
| Devices | Key-value | `user_id → [{token, platform, app_version, last_seen}]` | Tokens die: clean up on 410 |
| Templates | SQL + cache | `(template, version, locale) → title, body, email HTML` | Versioned; preview before publishing |
| Notifications | Wide-column, TTL 90 days | `notification_id → {user, category, template, data, status per channel, timestamps}` | Also indexed by user for the inbox |
| Dedup keys | Redis-like, TTL a day | `(service, idempotency_key) → notification_id` | Makes retries safe |
| Caps | Redis-like counters | `cap:{user}:{category}:{day} → count` | Day 7/11 counters |
| Events | Log → warehouse | `{notification_id, channel, event: sent/delivered/opened/clicked/bounced, ts}` | Analytics and status |
| Suppression list | Key-value | `email or phone → reason (bounced, complained, unsubscribed)` | Checked before every email/SMS |

## 7. Step 5: the high-level design
> **In one line:** an API accepts events and deduplicates them; a router expands them into per-channel notifications after checking preferences, quiet hours, caps and suppression; priority queues per channel feed channel workers that render templates and call providers with retries, failover and rate limits; callbacks and a log record every status.
>
> **Picture:** a counter, a sorting desk that reads residents' wish cards, separate in-trays for urgent and routine mail per courier, and dispatch clerks who phone the couriers and file the signed slips.

```text
 services ─► Notification API ─► dedupe (idempotency key) ─► event queue (Kafka)
                                                                  │
                                                                  ▼
                                               Router: preferences, quiet hours, caps, suppression,
                                                       aggregation window, channel choice, scheduling
                                                                  │
               ┌───────────────────────┬──────────────────────────┼─────────────────────┐
               ▼                       ▼                          ▼                     ▼
       push queues (P0 P1 P2)  email queues (P0 P1 P2)    SMS queues (P0 P1)     in-app inbox store
               │                       │                          │
       push workers ─► APNs / FCM   email workers ─► ESP A / B   SMS workers ─► gateway A / B
       (render, rate limit, retry with back-off, circuit breakers, failover, token cleanup)
               │                       │                          │
               └──────── provider callbacks / responses ──► status log ─► notification record, analytics
 Scheduler: delayed and local-time sends ─► router;  Campaign service: segment ─► batches ─► router (P2)
```

**P0** is security and time-critical (codes, fraud alerts), **P1** transactional (orders, messages), **P2** promotional and digests. Each priority has its own queues and worker pools, so a backlog in P2 can't touch P0.

## 8. Deep dive: preferences, quiet hours and frequency caps
> **In one line:** for every notification and channel the router asks, in order: is it allowed (security always is; otherwise the user's category-and-channel setting and the suppression list), is it a sensible time in the user's own time zone (hold non-urgent ones during quiet hours), and is the user under their cap for that category?
>
> **Picture:** the sorting clerk reads each resident's wish card: never call after 10 PM unless it's an emergency, no advertising letters, at most two flyers a day.

Two users: Asha in India (UTC+5:30, quiet 22:00–08:00, marketing email turned off) and Ben in New York (UTC−5:00, quiet 23:00–07:00, his email address bounced and is suppressed). Marketing is capped at 2 per day. Times are UTC:

```java
import java.util.*;                                                             // maps and sets

public class PreferenceRouter {                                                 // send, hold or skip, per channel
    static String hhmm(int m) { return String.format("%02d:%02d", m / 60, m % 60); } // minutes -> "HH:MM"

    public static void main(String[] args) {                                    // eight notifications
        Map<String, int[]> users = Map.of("asha", new int[]{330, 22 * 60, 8 * 60}, // {UTC offset, quiet start, quiet end} in minutes
                                          "ben", new int[]{-300, 23 * 60, 7 * 60}); // New York in winter
        Set<String> optedOut = Set.of("asha|marketing|email");                  // user|category|channel turned off
        Set<String> suppressed = Set.of("ben|email");                           // hard bounce: never email again
        Map<String, Integer> capPerDay = Map.of("marketing", 2), used = new HashMap<>(); // caps and counts
        String[] events = {"18:00|asha|marketing|push,email", "18:05|asha|security|sms", "03:00|asha|orders|push", // time|user|category|channels
                           "03:10|asha|marketing|push", "03:20|asha|marketing|push", "03:30|asha|marketing|push", // Asha's morning: three more promotions
                           "03:00|ben|orders|push,email", "05:00|ben|social|push"}; // Ben in New York
        for (String e : events) {                                               // each notification
            String[] p = e.split("\\|"); int[] u = users.get(p[1]);             // fields and the user's settings
            int utc = Integer.parseInt(p[0].substring(0, 2)) * 60 + Integer.parseInt(p[0].substring(3)); // minutes after midnight UTC
            int local = Math.floorMod(utc + u[0], 1440);                        // the user's wall clock
            boolean quiet = u[1] > u[2] ? (local >= u[1] || local < u[2]) : (local >= u[1] && local < u[2]); // window may cross midnight
            for (String ch : p[3].split(",")) {                                 // each channel
                String why;                                                     // the decision
                if (p[2].equals("security")) why = "send (security bypasses quiet hours and opt-outs)"; // always
                else if (suppressed.contains(p[1] + "|" + ch)) why = "skip (address suppressed)"; // bounced or complained
                else if (optedOut.contains(p[1] + "|" + p[2] + "|" + ch)) why = "skip (opted out)"; // user's choice
                else if (quiet) why = "hold until " + hhmm(u[2]) + " local (quiet hours, local " + hhmm(local) + ")"; // wait for morning
                else if (used.getOrDefault(p[1] + "|" + p[2], 0) >= capPerDay.getOrDefault(p[2], Integer.MAX_VALUE)) why = "skip (daily cap reached)"; // too many
                else { used.merge(p[1] + "|" + p[2], 1, Integer::sum); why = "send (local " + hhmm(local) + ")"; } // go
                System.out.printf("%sZ %-4s %-9s %-5s -> %s%n", p[0], p[1], p[2], ch, why); // one decision
            }                                                                   // end channels
        }                                                                       // end notifications
    }                                                                           // end main
}                                                                               // end class
```

```text
18:00Z asha marketing push  -> hold until 08:00 local (quiet hours, local 23:30)
18:00Z asha marketing email -> skip (opted out)
18:05Z asha security  sms   -> send (security bypasses quiet hours and opt-outs)
03:00Z asha orders    push  -> send (local 08:30)
03:10Z asha marketing push  -> send (local 08:40)
03:20Z asha marketing push  -> send (local 08:50)
03:30Z asha marketing push  -> skip (daily cap reached)
03:00Z ben  orders    push  -> send (local 22:00)
03:00Z ben  orders    email -> skip (address suppressed)
05:00Z ben  social    push  -> hold until 07:00 local (quiet hours, local 00:00)
```

**Dry run (the first notification, marketing to Asha at 18:00 UTC):**

| Check | Push | Email |
|---|---|---|
| Security? | no | no |
| Suppressed? | no | no |
| Opted out of marketing on this channel? | no | **yes → skip** |
| Local time 18:00 + 5:30 = 23:30; quiet 22:00–08:00? | **yes → hold until 08:00** | – |

Notes:
- **Order matters:** cheap, final checks (security, suppression, opt-out) first; held notifications are re-evaluated when released (the user may have opted out meanwhile, or the offer expired, so every notification carries `expires_at`).
- **Caps** use Day 7's counters in Redis, keyed per user, category and day (in the user's time zone); count only what was actually sent.
- **Time zones** come from the device (updated on each app open), not from the account's signup country; daylight saving changes offsets, so store the zone name (`America/New_York`), not an offset.
- **Defaults** matter more than settings: most users never open the preferences page, so conservative defaults for promotional categories keep complaint rates (and Gmail's 0.3% spam threshold) safe.

## 9. Deep dive: never send twice
> **In one line:** upstream services retry, so the API deduplicates by idempotency key for longer than any retry can take; a second, content-based check catches two different services announcing the same thing; workers keep the provider call and the status update idempotent too.
>
> **Picture:** the counter stamps each drop-off reference number in a book and refuses the same number again for a day, and also notices when two departments send the same notice about the same parcel.

```java
import java.util.*;                                                             // maps

public class Dedupe {                                                           // idempotency keys plus a content window
    public static void main(String[] args) {                                    // events reaching the API
        long keyTtl = 86_400, window = 600;                                     // keys live a day; content window 10 minutes
        String[] events = {"0|orders|ship-77|u42|order_shipped|77",             // time(s)|service|key|user|template|entity
                           "4|orders|ship-77|u42|order_shipped|77",             // the orders service retried after a timeout
                           "30|logistics|trk-9|u42|order_shipped|77",           // another service announces the same shipment
                           "700|logistics|trk-10|u42|order_shipped|77",         // same content again, but 700 s later
                           "90000|orders|ship-77|u42|order_shipped|77"};        // a very late replay of the first key (25 h)
        Map<String, Long> keys = new HashMap<>(), content = new HashMap<>();    // key -> first seen; content -> last sent
        for (String e : events) {                                               // each event
            String[] p = e.split("\\|"); long t = Long.parseLong(p[0]);         // fields and time
            String k = p[1] + "|" + p[2], c = p[3] + "|" + p[4] + "|" + p[5];   // idempotency key (per service) and content fingerprint
            String result;                                                      // decision
            if (keys.containsKey(k) && t - keys.get(k) < keyTtl) result = "duplicate (same idempotency key)"; // a retry
            else if (content.containsKey(c) && t - content.get(c) < window) { result = "duplicate (same content within 10 min)"; keys.put(k, t); } // another source
            else { result = "send"; keys.put(k, t); content.put(c, t); }        // new
            System.out.printf("t=%-6d %-9s %-7s -> %s%n", t, p[1], p[2], result); // one line
        }                                                                       // end events
    }                                                                           // end main
}                                                                               // end class
```

```text
t=0      orders    ship-77 -> send
t=4      orders    ship-77 -> duplicate (same idempotency key)
t=30     logistics trk-9   -> duplicate (same content within 10 min)
t=700    logistics trk-10  -> send
t=90000  orders    ship-77 -> send
```

- **Key lifetime:** longer than the longest upstream retry (a day here). The replay at 25 hours slipped through, which is why producers should also send an `expires_at`: an order-shipped notice from yesterday shouldn't go out at all.
- **Content fingerprints** (user, template, entity) catch duplicates the keys can't; keep the window short, or genuine repeats (a second shipment) would be swallowed.
- **Inside the platform** the queue delivers at least once, so the worker records "sent to provider" against the notification id before acknowledging the queue message, and skips ids already sent. APNs accepts an `apns-id`; email providers accept a message id; a retry with the same id is recognisable in logs.

## 10. Deep dive: aggregation and digests
> **In one line:** noisy events (likes, follows, comments) are grouped: the first one notifies at once, later ones in the next few minutes are collected and sent as one summary, and the push itself can carry a collapse id so the phone replaces rather than stacks it.
>
> **Picture:** the clerk delivers the first "someone left a note for you" immediately, then holds further notes for ten minutes and delivers one envelope saying "and four more".

Likes on one of Ben's posts arrive at these minutes; the window is 10 minutes:

```java
import java.util.*;                                                             // lists

public class Digest {                                                           // first one now, the rest as a summary
    public static void main(String[] args) {                                    // likes on one post
        int[] at = {0, 1, 2, 4, 9, 15, 31, 33};                                 // minute of each like
        String[] who = {"asha", "chen", "dev", "eve", "fay", "gus", "hal", "ivy"}; // who liked
        int window = 10, windowEnd = -1, sent = 0;                              // 10-minute window; none open yet
        List<String> pending = new ArrayList<>();                               // likes waiting for the summary
        for (int i = 0; i <= at.length; i++) {                                  // one extra pass to flush at the end
            int t = i < at.length ? at[i] : Integer.MAX_VALUE;                  // next like's time (or "never")
            if (windowEnd >= 0 && t >= windowEnd) {                             // the open window has closed
                if (pending.size() == 1) { System.out.printf("min %2d: \"%s liked your post\"%n", windowEnd, pending.get(0)); sent++; } // just one: no "and 0 others"
                else if (pending.size() > 1) { int n = pending.size() - 1; System.out.printf("min %2d: \"%s and %d other%s liked your post\"%n", windowEnd, pending.get(0), n, n == 1 ? "" : "s"); sent++; } // the summary, plural-safe
                pending.clear(); windowEnd = -1;                                // reset
            }                                                                   // end flush
            if (i == at.length) break;                                          // done
            if (windowEnd < 0) { System.out.printf("min %2d: \"%s liked your post\"%n", t, who[i]); sent++; windowEnd = t + window; } // first one: at once
            else pending.add(who[i]);                                           // later ones: wait
        }                                                                       // end likes
        System.out.printf("%d likes -> %d notifications%n", at.length, sent);   // the saving
    }                                                                           // end main
}                                                                               // end class
```

```text
min  0: "asha liked your post"
min 10: "chen and 3 others liked your post"
min 15: "gus liked your post"
min 31: "hal liked your post"
min 41: "ivy liked your post"
8 likes -> 5 notifications
```

**Dry run:**

| Minute | Like | Window open? | Action |
|---|---|---|---|
| 0 | asha | no | notify now; window until 10 |
| 1, 2, 4, 9 | chen, dev, eve, fay | yes | collect (4 pending) |
| 10 | – | closes | summary: "chen and 3 others" |
| 15 | gus | no | notify now; window until 25 |
| 25 | – | closes | nothing pending, no summary |
| 31 | hal | no | notify now; window until 41 |
| 33 | ivy | yes | collect |
| 41 | – | closes | one pending, so "ivy liked your post" (not "ivy and 0 others") |

Wording is part of the design: 1 pending, 2 pending ("and 1 other") and many pending need different templates, and other languages pluralise differently, so templates use a plural-aware format. Other aggregation tools:
- **Collapse ids** (`apns-collapse-id`, up to 64 bytes; FCM collapse keys, at most 4 per device) make the phone show only the latest notification of a kind, such as a running score.
- **Daily or weekly digests** by email for low-priority categories, scheduled at the user's local morning.
- **Smart suppression:** don't push a message the user is reading right now in the app (check presence, Day 12).

## 11. Deep dive: priorities and isolation
> **In one line:** give each priority its own queues and workers (or strict priority within a worker) so a 100,000-message campaign never delays a login code; guard against the opposite problem by rate-limiting the high-priority lane so it can't starve everything else.
>
> **Picture:** a separate counter for urgent telegrams, so the queue of people posting flyers never stands between a doctor and a telegram.

One worker pool sends 1,000 messages per second. A campaign drops 100,000 promotional messages into the queue at t = 0; three login codes arrive later:

```java
public class PriorityQueues {                                                   // a campaign vs login codes
    public static void main(String[] args) {                                    // 1 ms per message
        long campaign = 100_000;                                                // promotional messages queued at t = 0 ms
        long[] otpAt = {5_000, 20_000, 60_000};                                 // when each code arrives (ms)
        for (int i = 0; i < otpAt.length; i++) {                                // each code
            long fifoDone = campaign + i + 1;                                   // shared FIFO: behind the whole campaign (and earlier codes)
            long prioDone = otpAt[i] + 1;                                       // priority lane: next message the workers take
            System.out.printf("code %d at %,6d ms: FIFO sent at %,7d ms (waited %,6d ms); priority sent at %,6d ms (waited 1 ms)%n", i + 1, otpAt[i], fifoDone, fifoDone - otpAt[i], prioDone); // compare
        }                                                                       // end codes
        System.out.printf("campaign finishes at %,d ms either way (3 codes added %d ms)%n", campaign + otpAt.length, otpAt.length); // cost to the campaign
    }                                                                           // end main
}                                                                               // end class
```

```text
code 1 at  5,000 ms: FIFO sent at 100,001 ms (waited 95,001 ms); priority sent at  5,001 ms (waited 1 ms)
code 2 at 20,000 ms: FIFO sent at 100,002 ms (waited 80,002 ms); priority sent at 20,001 ms (waited 1 ms)
code 3 at 60,000 ms: FIFO sent at 100,003 ms (waited 40,003 ms); priority sent at 60,001 ms (waited 1 ms)
campaign finishes at 100,003 ms either way (3 codes added 3 ms)
```

A code that arrives 95 seconds late has usually already expired, and the user has tapped "resend" twice (making more load). Design rules:
- **Separate queues per priority and channel** (P0/P1/P2 × push/email/SMS), each with its own consumers and provider connections; Kafka topics or SQS queues per lane.
- **Strict priority with a ceiling:** P0 always first, but rate-limited per sender (Day 11) so a bug that floods "security" traffic can't block everything else; or weighted fair sharing (for example 70/25/5) when lanes share workers.
- **Campaigns are throttled at the source:** the campaign service feeds batches at a set rate (say 30,000 per second across channels) and can be paused or cancelled mid-flight.
- **Providers have limits too:** separate provider credentials or IP pools for transactional and promotional email, so a promotional reputation problem doesn't put receipts in spam.

## 12. Deep dive: retries, back-off and a circuit breaker
> **In one line:** classify every provider reply: success, permanent failure (bad number, 410 unregistered token: never retry, clean up), or temporary failure (5xx, 429: retry with growing waits); and when one provider keeps failing, a circuit breaker stops calling it and sends through a backup until a probe shows it has recovered.
>
> **Picture:** if a courier company's depot is closed, the clerk tries again a little later, then a bit later; after three closed doors in a row he hands parcels to a second courier for half a minute and then peeks to see if the first one has reopened.

Two SMS providers: A (cheaper, normal) and B (backup). A message arrives every 5 seconds; provider A is down from t = 10 to t = 40 s; message 2 has a number that doesn't exist. Each message gets up to 3 attempts, at +0, +1 and +2 seconds after the first (real systems wait longer and add random jitter); 3 failures in a row open the breaker for 30 seconds:

```java
public class ProviderFailover {                                                 // retry, then fail over
    static String call(String provider, int t, int msg) {                       // what the provider answers
        if (msg == 2) return "400";                                             // invalid number: permanent
        if (provider.equals("A") && t >= 10 && t < 40) return "503";            // A's outage
        return "200";                                                           // delivered to the carrier
    }                                                                           // end call

    public static void main(String[] args) {                                    // ten messages
        int fails = 0, openUntil = -1, sentA = 0, sentB = 0, later = 0;         // breaker state and counters
        int[] backoff = {0, 1, 2};                                              // attempt times after arrival
        for (int msg = 1; msg <= 10; msg++) {                                   // each message
            int t0 = (msg - 1) * 5;                                             // arrival time
            for (int a = 0; a < backoff.length; a++) {                          // each attempt
                int t = t0 + backoff[a];                                        // attempt time
                boolean open = t < openUntil, probe = openUntil >= 0 && t >= openUntil; // breaker open, or half-open probe
                String p = open ? "B" : "A", r = call(p, t, msg);               // choose provider and call it
                String note = "";                                               // extra explanation
                if (p.equals("A") && r.equals("503")) {                         // A failed
                    fails++;                                                    // count consecutive failures
                    if (fails >= 3 || probe) { openUntil = t + 30; fails = 0; note = " -> breaker OPEN until t=" + openUntil; } // stop using A
                } else if (p.equals("A")) { fails = 0; if (probe) { openUntil = -1; note = " -> probe ok, breaker CLOSED"; } } // A healthy again
                if (r.equals("200")) { if (p.equals("A")) sentA++; else sentB++; } // count deliveries
                String what = r.equals("200") ? "sent" : r.equals("400") ? "permanent failure, no retry" : "temporary failure"; // classify
                System.out.printf("t=%2d msg %2d try %d via %s: %s %s%s%n", t, msg, a + 1, p, r, what, note); // one attempt
                if (!r.equals("503")) break;                                    // done unless temporary
                if (a == backoff.length - 1) { later++; System.out.printf("       msg %2d out of tries -> delay queue, retried later%n", msg); } // not lost
            }                                                                   // end attempts
        }                                                                       // end messages
        System.out.printf("delivered via A: %d, via B: %d, permanently failed: 1, sent to delay queue: %d%n", sentA, sentB, later); // summary
    }                                                                           // end main
}                                                                               // end class
```

```text
t= 0 msg  1 try 1 via A: 200 sent
t= 5 msg  2 try 1 via A: 400 permanent failure, no retry
t=10 msg  3 try 1 via A: 503 temporary failure
t=11 msg  3 try 2 via A: 503 temporary failure
t=12 msg  3 try 3 via A: 503 temporary failure -> breaker OPEN until t=42
       msg  3 out of tries -> delay queue, retried later
t=15 msg  4 try 1 via B: 200 sent
t=20 msg  5 try 1 via B: 200 sent
t=25 msg  6 try 1 via B: 200 sent
t=30 msg  7 try 1 via B: 200 sent
t=35 msg  8 try 1 via B: 200 sent
t=40 msg  9 try 1 via B: 200 sent
t=45 msg 10 try 1 via A: 200 sent -> probe ok, breaker CLOSED
delivered via A: 2, via B: 6, permanently failed: 1, sent to delay queue: 1
```

**Dry run (message 3 and the breaker):**

| t | Attempt | Provider | Reply | Consecutive A failures | Breaker |
|---|---|---|---|---|---|
| 10 | 1 | A | 503 | 1 | closed |
| 11 | 2 | A | 503 | 2 | closed |
| 12 | 3 | A | 503 | 3 | **opens until 42** |
| 15–40 | – | B | 200 | – | open: all traffic to B |
| 45 | 1 | A (probe) | 200 | 0 | **closed** |

Message 3 used all three attempts before the breaker opened, so it failed this round; a real worker puts it back on a delay queue and it goes out on B a few seconds later. Rules for each channel:
- **Push:** there is no backup provider (only APNs reaches iPhones), so retry with back-off and respect `TooManyRequests`; on **410 Unregistered**, delete the token and stop sending to it.
- **Email:** a hard bounce (no such mailbox) or a spam complaint goes on the suppression list for good; soft bounces (mailbox full) retry for a day.
- **SMS:** two or more providers per country are common because carriers and routes fail; OTPs fail over fastest.
- **Retry budget:** only for messages still worth sending (check `expires_at`); a 2-day-old "your driver is here" is worse than nothing.
- **Dead-letter queue** for messages that exhaust retries, with alerts and a replay tool.

## 13. Deep dive: campaigns across time zones
> **In one line:** "send at 10 AM" means 10 AM in each user's own time zone, which also spreads a 100-million-user campaign across the day instead of one huge spike; each zone's batch is itself spread over a delivery window.
>
> **Picture:** instead of posting every flyer at once at the central office, each town's flyers go out at 10 o'clock town time, so the sorting machines work steadily all day.

A 100-million-user campaign, sent at 10:00 local time and spread evenly over a 2-hour window per zone:

```java
public class CampaignSpread {                                                   // local-time sending
    public static void main(String[] args) {                                    // six zones
        String[] zone = {"Japan", "India", "Germany", "UK", "US East", "US West"}; // where users live
        int[] offset = {540, 330, 60, 0, -300, -480};                           // UTC offset in minutes (winter)
        long[] users = {5_000_000, 40_000_000, 15_000_000, 10_000_000, 20_000_000, 10_000_000}; // users per zone
        int window = 120;                                                       // minutes to spread each zone over
        double[] perMinute = new double[1440];                                  // send rate for each UTC minute
        for (int z = 0; z < zone.length; z++) {                                 // each zone
            int start = Math.floorMod(10 * 60 - offset[z], 1440);               // 10:00 local in UTC minutes
            for (int m = 0; m < window; m++) perMinute[(start + m) % 1440] += users[z] / (double) window; // spread evenly
            System.out.printf("%-8s 10:00 local = %02d:%02d UTC, %,6.0f msgs/s%n", zone[z], start / 60, start % 60, users[z] / (window * 60.0)); // the zone's batch
        }                                                                       // end zones
        int peak = 0;                                                           // busiest minute
        for (int m = 1; m < 1440; m++) if (perMinute[m] > perMinute[peak]) peak = m; // find it
        System.out.printf("busiest UTC minute %02d:%02d: %,.0f msgs/s%n", peak / 60, peak % 60, perMinute[peak] / 60); // spread peak
        System.out.printf("Germany + UK overlap 10:00-11:00 UTC: %,.0f msgs/s%n", (15_000_000 + 10_000_000) / (window * 60.0)); // the overlap
        System.out.printf("everyone in one hour instead: %,.0f msgs/s%n", 100_000_000 / 3600.0); // the spike we avoided
    }                                                                           // end main
}                                                                               // end class
```

```text
Japan    10:00 local = 01:00 UTC,    694 msgs/s
India    10:00 local = 04:30 UTC,  5,556 msgs/s
Germany  10:00 local = 09:00 UTC,  2,083 msgs/s
UK       10:00 local = 10:00 UTC,  1,389 msgs/s
US East  10:00 local = 15:00 UTC,  2,778 msgs/s
US West  10:00 local = 18:00 UTC,  1,389 msgs/s
busiest UTC minute 04:30: 5,556 msgs/s
Germany + UK overlap 10:00-11:00 UTC: 3,472 msgs/s
everyone in one hour instead: 27,778 msgs/s
```

- **Peak drops from 27,778/s to 5,556/s** (India's batch), and nobody gets a promotion at 3 AM.
- **The scheduler** stores campaigns as (campaign id, zone, send-at UTC) jobs; Day 19's job scheduler fires each job, which pages through the audience and enqueues batches at a controlled rate.
- **Audience snapshot:** resolve the audience when each batch starts (people who opted out an hour ago must be skipped), and run every recipient through the same preference router.
- **Kill switch:** a wrong price in a campaign must be stoppable mid-send; batches check the campaign's status before enqueuing.
- **Daylight saving:** compute offsets from zone names on the send date; the US and Europe change on different weekends.

## 14. Deep dive: what each channel is really like
> **In one line:** push is cheap but fragile (tokens expire, size limits, OS throttling), email is cheap but reputation-controlled (Gmail and Yahoo rules), SMS is reliable but expensive and charged per segment, and in-app is free but only seen when the app is open.
>
> **Picture:** four delivery vans with different rules: the scooter is fast but carries only small parcels, the post truck needs a clean record, the taxi always arrives but costs a lot, and the noticeboard only works if people walk past.

| Channel | Limits and rules | Design consequence |
|---|---|---|
| APNs (iOS push) | payload 4,096 bytes (5,120 for VoIP); `apns-collapse-id` up to 64 bytes; priority 10 (now) / 5 (power-friendly) / 1; one stored notification per app while the device is offline | small payloads with ids; fetch details on open; collapse ids for repeated updates |
| FCM (Android push) | payload 4,096 bytes; TTL up to 4 weeks (the default); at most 4 collapse keys per device | set short TTLs for time-bound messages |
| Email (Gmail, senders of 5,000+/day, since February 2024) | SPF, DKIM and DMARC; spam rate under 0.3% (aim for under 0.1%); one-click unsubscribe for marketing, honoured within 48 hours | separate transactional and promotional streams; suppression list; unsubscribe link in every promotional email |
| SMS | 160 GSM-7 characters per single message (153 per part when split); 70 Unicode characters (67 per part); charged per part; many countries require registered sender ids and templates | keep OTPs short and plain; avoid emoji in SMS; budget per country |
| In-app | no provider; stored in the inbox table and shown on open or via the live connection | the inbox is the source of truth; push is just a "come and look" |

How many SMS parts (and how much money) a message costs depends on its characters. A single emoji turns the whole message into Unicode:

```java
public class SmsSegments {                                                      // count SMS parts
    static final String EXT = "^{}\\[~]|€";                                     // GSM-7 characters that take two slots

    static int segments(String text) {                                          // parts for one message
        boolean gsm = true; int units = 0;                                      // assume GSM-7 until proven otherwise
        for (char c : text.toCharArray()) {                                     // each UTF-16 unit
            if (EXT.indexOf(c) >= 0) units += 2;                                // escape plus character
            else if (c < 128) units += 1;                                       // plain ASCII (simplified GSM-7 check)
            else gsm = false;                                                   // anything else forces Unicode
        }                                                                       // end characters
        if (!gsm) units = text.length();                                        // Unicode: one slot per UTF-16 unit (emoji take 2)
        int single = gsm ? 160 : 70, part = gsm ? 153 : 67;                     // limits for this encoding
        return units <= single ? 1 : (units + part - 1) / part;                 // one message, or split into parts
    }                                                                           // end segments

    public static void main(String[] args) {                                    // four messages
        String otp = "Your login code is 482913. It expires in 10 minutes. Never share it."; // short, plain
        String longer = otp + " If you did not try to sign in, reset your password now at example.com/reset and contact support from the app."; // a bit long
        String emoji = "Your order is out for delivery \uD83D\uDE9A Track it in the app."; // contains a truck emoji
        String emojiLong = emoji + " Your driver will call when nearby. Please keep your phone handy."; // emoji and longer
        for (String s : new String[]{otp, longer, emoji, emojiLong}) {          // each message
            int n = segments(s);                                                // parts
            System.out.printf("%3d chars -> %d part(s) -> cost x%d: %.40s...%n", s.length(), n, n, s); // result
        }                                                                       // end messages
        System.out.printf("20M OTPs a day at $0.01 per part: $%,d/day%n", 20_000_000L * segments(otp) / 100); // the bill
    }                                                                           // end main
}                                                                               // end class
```

```text
 68 chars -> 1 part(s) -> cost x1: Your login code is 482913. It expires in...
178 chars -> 2 part(s) -> cost x2: Your login code is 482913. It expires in...
 54 chars -> 1 part(s) -> cost x1: Your order is out for delivery 🚚 Track ...
119 chars -> 2 part(s) -> cost x2: Your order is out for delivery 🚚 Track ...
20M OTPs a day at $0.01 per part: $200,000/day
```

The fourth message has only 119 characters, which would fit in one plain part (up to 160), but its single emoji makes the whole text Unicode (70 per single message, 67 per part), so it costs two parts. Prices per part vary a lot by country; $0.01 is just an example. The OTP bill matches the $200,000 a day from section 4.

## 15. Deep dive: tracking, failures and multiple regions
> **In one line:** every notification has a status trail (accepted → routed → sent → delivered → opened, or failed/suppressed) written to an append-only log, kept separate from the sending path so analytics can never slow sending; regions run independent pipelines and fail over by moving traffic, with idempotency preventing double sends.
>
> **Picture:** each parcel gets a tracking sheet stamped at every step, kept in a separate archive office, and each regional post office can work on its own if another one floods.

| Status | Who reports it | Notes |
|---|---|---|
| accepted | our API | idempotency key stored |
| suppressed / held / skipped | preference router | with the reason (opt-out, quiet hours, cap) |
| sent | worker, after the provider's 2xx | the provider accepted it, not that the user saw it |
| delivered | provider callback (email, SMS delivery reports); the app for push | push providers don't confirm delivery; apps report receipt |
| opened / clicked | app or tracking pixel / link redirect | email open tracking is unreliable (image proxies preload images) |
| failed / bounced / complained | provider callback or reply | feeds the suppression list and token cleanup |

- **Write path:** workers emit status events to Kafka; consumers write them to a wide-column store (Cassandra), partitioned by notification id, with 90-day expiry (the 81 TB from section 4), and to an analytics warehouse for campaign reports.
- **Monitoring:** delivery rate and latency per channel, provider and priority; alert when OTP p99 exceeds a few seconds, when a provider's error rate jumps, or when email complaint rates approach 0.1%.
- **Multiple regions:** users are assigned a home region; each region has its own queues, workers and provider connections. If a region fails, its traffic moves to another; dedupe keys and "sent" records must be replicated (or checked against the provider's message id) so the backup region doesn't resend what was already sent.
- **Backpressure:** if queues grow, shed P2 first (delay campaigns), never P0.

## 16. Common mistakes
> **In one line:** the usual slips are one shared queue for codes and campaigns, retries that send twice, ignoring the user's time zone and opt-outs, keeping dead tokens and bounced addresses, and sending SMS where push would do.
>
> **Picture:** a post office that lets flyers block telegrams, delivers the same letter twice, rings doorbells at 3 AM and keeps posting to houses that were knocked down.

1. **One queue for everything**, so a 100-million campaign delays login codes by minutes (95 seconds in section 11's example).
2. **Retries without idempotency**, at the API (upstream retries) or in workers (at-least-once queues), so users get two texts.
3. **Quiet hours in server time** instead of the user's time zone, or storing an offset instead of a zone name (daylight saving breaks it).
4. **Letting users opt out of security notifications**, or letting promotions bypass opt-outs.
5. **Ignoring 410 Unregistered and hard bounces**: wasted sends, throttling by Apple, and a damaged email reputation.
6. **No expiry on notifications**, so a backlog or retry sends "your driver is here" hours later.
7. **One notification per like** instead of aggregation and collapse ids.
8. **Retrying permanent failures** (invalid number, bad token) and not retrying temporary ones with back-off and jitter.
9. **No circuit breaker or backup SMS provider**, so one provider's outage stops all codes.
10. **Sending a campaign to everyone at once** (27,778/s) instead of local-time windows (peak 5,556/s), with no kill switch.
11. **Mixing transactional and promotional email** on the same domain or IPs, so receipts land in spam.
12. **Writing tracking events in the sending path**, so an analytics slowdown slows delivery.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call the notification system designed.
>
> **Picture:** the postmaster's checklist before opening the doors.

- [ ] Requirements: channels, categories, preferences, quiet hours, caps, templates and languages, campaigns, tracking, latency per priority?
- [ ] Estimates: notifications per second (average, peak, campaign), per channel, SMS cost, log size?
- [ ] API: send with idempotency key, category, template, priority, expiry; schedule; cancel; status; preferences; device registration?
- [ ] Data model: notifications, deliveries per channel, preferences, device tokens, suppression list, templates, campaigns?
- [ ] Routing: security bypass, suppression, opt-outs, quiet hours in the user's zone, caps, re-check on release?
- [ ] Deduplication: key TTL longer than upstream retries, content window, idempotent workers?
- [ ] Aggregation: first now and the rest as a summary, collapse ids, digests, plural-safe templates?
- [ ] Priorities: separate queues and workers per priority and channel, P0 rate-limited, campaign throttling?
- [ ] Providers: response classes, back-off with jitter, circuit breaker, backup SMS provider, dead-letter queue, token and bounce cleanup?
- [ ] Campaigns: local-time windows, audience resolved per batch, kill switch, daylight saving?
- [ ] Channel rules: APNs/FCM limits, Gmail sender rules, SMS segments and registration?
- [ ] Tracking, failures and regions: status trail off the hot path, monitoring and alerts, home regions, no double sends on failover?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Walk me through the flow of one notification.**
A service calls the API with an idempotency key, user, category and template. We check the key, store the notification, and put it on a queue. The router loads preferences, applies suppression, opt-outs, quiet hours and caps, renders the template per channel, and puts deliveries on per-channel, per-priority queues. Channel workers call APNs, FCM, the email or SMS provider, record the result, and status events flow to the tracking store.

**Q2. How do you make sure a login code isn't stuck behind a campaign?**
Separate queues and workers per priority (and per channel), so P0 never waits behind P2; campaigns are throttled at the source; P0 has its own rate limit so a bug can't flood it. In the example, a code waits 1 ms instead of 95 seconds.

**Q3. How do you avoid duplicates?**
Idempotency keys at the API, kept longer than any upstream retry (a day); a short content window (user, template, entity) for two services announcing the same thing; workers mark "sent" per delivery id before acknowledging the queue, and pass the id to the provider. Plus an `expires_at` so very late replays are dropped.

**Q4. How do you handle quiet hours?**
Store the user's time-zone name from their device, compute local time when routing, and hold non-urgent notifications until the window ends (a delayed job), then re-check preferences and expiry before sending. Security and other urgent categories bypass quiet hours.

**Q5. What happens when a push token is invalid?**
APNs answers 410 Unregistered (FCM has a similar "unregistered" error): delete the token and stop sending to it. Apps re-register their token on each launch, and tokens unused for a long time are cleaned up.

**Q6. How do you retry failed sends?**
Classify replies: permanent failures (bad number, 400, 410) are never retried; temporary ones (5xx, 429) retry with exponential back-off and jitter, respecting any retry-after; after the attempts are used up, a delay queue and then a dead-letter queue. Only retry what hasn't expired.

**Q7. What if an SMS provider goes down?**
A circuit breaker counts consecutive failures; when it trips, traffic goes to a backup provider for a cool-off period, then a probe request checks whether the main provider has recovered. Health is tracked per provider and per country.

**Q8. How do you send a campaign to 100 million users?**
As scheduled jobs per time zone at the chosen local time, each spreading its batch over a window; the audience is resolved per batch and every recipient goes through the router. That turns a 27,778/s spike into a peak of about 5,556/s, and a kill switch can stop it mid-send.

**Q9. How do you stop a user being spammed with notifications?**
Frequency caps per category per day, aggregation (first one now, the rest as a summary), collapse ids, digests for low-priority categories, conservative defaults, and not pushing what the user is already looking at in the app.

**Q10. How do you keep email out of spam folders?**
SPF, DKIM and DMARC; separate streams (domains or IPs) for transactional and promotional mail; a suppression list for bounces and complaints; one-click unsubscribe honoured within 48 hours; and keeping the spam rate under 0.3% (ideally under 0.1%), as Gmail requires of bulk senders.

**Q11. How do you track delivery?**
Each step emits a status event (accepted, routed, held, sent, delivered, opened, failed) to a stream; consumers write a per-notification trail with 90-day expiry and an analytics warehouse. Providers' callbacks report email and SMS delivery; for push, the app reports receipt.

**Q12. How do you go multi-region?**
Users have a home region with its own queues, workers and provider connections; regions fail over by moving traffic. Dedupe keys and sent records are replicated (or checked against provider message ids) so a failover doesn't resend.

## 19. Scenario-based questions
> **In one line:** real situations and the fix to reach for.
>
> **Picture:** the postmaster's incident log.

1. **Login codes arrive minutes late every evening.** Codes share a queue with the evening campaign; separate P0 queues and workers, throttle campaigns.
2. **Users get the same order notification twice.** Upstream retries or worker redelivery without idempotency; key-based dedupe at the API and "sent" records in workers.
3. **Indian users get promotions at midnight.** Quiet hours computed in server (UTC) time; use the user's zone name and hold until morning.
4. **Apple starts throttling our push traffic.** We keep sending to dead tokens; handle 410 Unregistered by deleting tokens, respect `TooManyRequests` with back-off.
5. **Receipts land in Gmail spam.** Promotional complaints hurt the shared domain; split transactional and promotional streams, add one-click unsubscribe, watch the 0.3% spam rate.
6. **A popular post sends its author 500 pushes in an hour.** No aggregation; first like now, then summaries, collapse ids, a per-category cap.
7. **An SMS provider has a regional outage.** Circuit breaker to a backup provider, probe to switch back, alert on per-country delivery rates.
8. **A campaign had the wrong price and is 20% sent.** Kill switch checked before each batch; send a correction only to those already reached.
9. **After a queue outage, yesterday's "your table is ready" messages go out.** No expiry; every notification carries `expires_at` and workers drop expired ones.
10. **The SMS bill doubled with no traffic change.** A template gained an emoji or got longer: Unicode and multi-part messages; keep SMS plain and short.
11. **A user unsubscribed but still got the evening campaign.** The audience was resolved hours earlier; re-check preferences per batch and at release time.
12. **The analytics database is slow and sending slows too.** Tracking writes sit in the send path; emit events to a stream and write asynchronously.
13. **After a region failover, some users got everything twice.** Sent records weren't replicated; replicate dedupe state or check provider message ids before resending.
14. **Product wants "send at the best time for each user".** Per-user send-time prediction from past opens, feeding the same scheduler as local-time campaigns, within quiet hours and caps.

## 20. Practice tasks
> **In one line:** change the programs and predict the output before running.
>
> **Picture:** the training drills at the sorting office.

1. In `Estimate`, raise SMS to 5% of traffic. What's the daily SMS bill?
2. In `PreferenceRouter`, move Ben to quiet hours 21:00–07:00. What happens to his orders push at 03:00 UTC?
3. In `Dedupe`, shorten the key lifetime to 1 hour. Which events change?
4. In `Digest`, make the window 5 minutes. How many notifications go out?
5. In `PriorityQueues`, make the campaign 1,000,000 messages. How long does the first code wait in FIFO?
6. In `ProviderFailover`, open the breaker after 2 failures. Does message 3 still need the delay queue?
7. In `CampaignSpread`, shrink the window to 1 hour. What's the new peak?
8. In `SmsSegments`, remove the emoji from the fourth message. How many parts now?
9. Practice set: `day-14-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the postmaster's pocket card.

- Requirements: push, email, SMS and in-app; preferences, quiet hours, caps, templates; codes in seconds; no duplicates; campaigns isolated; tracking.
- Estimates: 11,574/s average, 57,870/s peak; campaign 27,778/s; SMS $200,000/day vs email $20,000/day; log 81 TB for 90 days.
- Flow: API (idempotency) → router (preferences) → per-channel, per-priority queues → workers → providers → status events.
- Routing order: security bypass → suppression → opt-out → quiet hours in the user's zone → caps; re-check when held items are released.
- Dedupe: key TTL longer than retries, content window, idempotent workers, `expires_at`.
- Aggregation: first now and the rest as a summary, collapse ids (APNs 64 bytes; FCM max 4 per device), digests.
- Priorities: separate lanes; a code waits 1 ms instead of 95 seconds; P0 rate-limited; campaigns throttled.
- Providers: permanent vs temporary errors, back-off with jitter, circuit breaker and backup, 410 → delete token, bounces → suppress.
- Campaigns: 10:00 local per zone over a window; peak 5,556/s instead of 27,778/s; kill switch.
- Channels: APNs/FCM payload 4,096 bytes; Gmail SPF/DKIM/DMARC, spam under 0.3%, one-click unsubscribe; SMS 160/153 GSM-7 or 70/67 Unicode per part.

---

**Next:** [Day 15: design file storage and sync](day-15-file-storage.md): uploads in chunks, deduplication, sync across devices and sharing, like Dropbox or Google Drive.
