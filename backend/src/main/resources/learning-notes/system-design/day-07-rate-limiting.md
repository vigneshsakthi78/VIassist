# System Design Day 7: Rate limiting (why and where, choosing the key, fixed window and its boundary burst, sliding window log, sliding window counter, token bucket, leaky bucket as a meter and as a queue, all five compared on one trace, distributed limits and the race condition, 429 and Retry-After, fail-open vs fail-closed, concurrency limits, quotas and cost-based limits)

**Goal:**
- Explain why systems limit request rates, and where in the stack the limits go.
- Build the five classic algorithms in Java and know each one's accuracy, memory and burst behaviour.
- Make a limiter work across many servers without races or wildly wrong counts.
- Design the client-facing contract: status codes, headers, retries, and what happens when the limiter itself fails.

**How this was verified, honestly:**
- Every algorithm is implemented in plain Java and run with JDK 21 on fixed request traces (times in whole milliseconds, so results are exact); real outputs are pasted under each program, and the comparison numbers were recomputed in Python.
- Facts were read from primary sources on 5 Dec 2026 (IST): **RFC 6585** section 4 (429 Too Many Requests: the response may include `Retry-After`; 429 responses must not be cached); the **nginx `ngx_http_limit_req_module` documentation** (limits use the "leaky bucket" method; `limit_req zone=... burst=N [nodelay | delay=N]`: excess requests are delayed to the configured rate until they exceed the burst, then rejected; `limit_req_status` defaults to **503**); and **Cloudflare's blog "How we built rate limiting capable of scaling to millions of domains" (June 2017)**, which describes the sliding window counter (example: 42 requests last minute, 18 in the current minute that began 15 seconds ago, rate = 42 × 0.75 + 18 = 49.5), and reports that on 400 million requests from 270,000 sources, 0.003% were wrongly allowed or limited.

---

## 1. Simple explanation
> **In one line:** a rate limiter counts each client's requests and refuses the ones above an agreed rate, so one client (or attacker) can't use up capacity everyone else needs.
>
> **Picture:** a nightclub bouncer who lets in at most 5 people a minute from each group; the rest wait outside.

Why limit:
- **Protect capacity:** one runaway script or a retry storm shouldn't take the service down for everyone.
- **Fairness:** each customer gets their share.
- **Security:** slow down password guessing, scraping and application-level DDoS.
- **Cost control:** expensive endpoints (search, AI calls, SMS) cost real money per request.
- **Business plans:** free tier 100 requests per minute, paid tier 10,000.

A limiter answers one question per request, fast: **"allow or reject?"**, and it must do so in well under a millisecond, often for millions of clients.

## 2. Key definitions
> **In one line:** the vocabulary of rate limiting.
>
> **Picture:** the legend on a map, read before you follow the roads.

| Term | Meaning in plain words |
|---|---|
| Limit | How many requests are allowed per period (100 per minute). |
| Key | Who the limit applies to: user id, API key, IP address, tenant, endpoint, or a combination. |
| Window | The period requests are counted over. |
| Burst | Requests arriving close together; some algorithms allow a burst up to a size, others don't. |
| Token bucket | A bucket holds up to B tokens and refills at R per second; each request takes a token. |
| Leaky bucket | Requests fill a bucket that drains at a fixed rate; overflow is rejected (as a meter), or requests wait (as a queue). |
| Fixed window | A counter per calendar period (per minute), reset at each boundary. |
| Sliding window | Counts the last W seconds ending now (exactly, with a log, or approximately, with two counters). |
| 429 Too Many Requests | The HTTP status for rate-limited requests (RFC 6585). |
| Retry-After | A response header telling the client how long to wait. |
| Fail open / fail closed | If the limiter is broken: allow everything / reject everything. |

## 3. Where to limit, and by what key
> **In one line:** limit at several layers (edge, gateway, service, dependency) with keys that match who you're protecting against: IP before login, user or API key after, plus a global cap per endpoint.
>
> **Picture:** a stadium checks tickets at the outer gate, again at the stand, and each food stall limits orders per person.

| Layer | What it stops | Typical key | Example |
|---|---|---|---|
| Edge / CDN / WAF | Floods, scrapers, DDoS | IP, IP range, country, fingerprint | 1,000 requests/min per IP |
| API gateway | Per-customer abuse, plan limits | API key, user id, tenant | 100/min free, 10,000/min paid |
| Service | Expensive operations | user id + endpoint | 5 password attempts/min per account |
| Outbound to a dependency | Overloading a partner or paying too much | the dependency | 50 SMS/s to the SMS provider |
| Global | Total load on a resource | endpoint | 20,000 searches/s overall |

Choosing the key:
- **IP** works before login, but many users share one IP (offices, mobile carriers), and attackers rotate IPs.
- **User / API key** is fair and precise after authentication.
- **Combine:** for login, limit per account (stops guessing one password) **and** per IP (stops spraying many accounts).
- **Weight by cost** when endpoints differ: a search costs 10 tokens, a profile read 1.

## 4. Fixed window counter
> **In one line:** one counter per client per calendar window (for example per second), reset at each boundary; simple and tiny, but a client can send twice the limit around a boundary.
>
> **Picture:** a bouncer who resets his clicker exactly on the minute: 5 people at 12:00:59 and 5 more at 12:01:00 all get in.

The program allows 5 requests per 1,000 ms window and sends 5 requests just before a boundary and 6 just after.

```java
import java.util.*;                                                             // StringJoiner

public class FixedWindow {                                                      // a fixed window limiter and its boundary burst
    static long windowStart = -1; static int count = 0;                         // current window and its counter

    static boolean allow(long t, int limit, long window) {                      // one request at time t (ms)
        long w = t / window * window;                                           // the window this request falls in
        if (w != windowStart) { windowStart = w; count = 0; }                   // a new window: reset
        if (count < limit) { count++; return true; }                            // room left
        return false;                                                           // over the limit
    }                                                                           // end allow

    public static void main(String[] args) {                                    // 5 per second
        long[] times = {900, 910, 920, 930, 940, 1000, 1010, 1020, 1030, 1040, 1050}; // a burst straddling the boundary at 1,000 ms
        StringJoiner out = new StringJoiner(" "); int allowed = 0;              // decisions
        for (long t : times) { boolean ok = allow(t, 5, 1_000); out.add(t + (ok ? "✓" : "✗")); if (ok) allowed++; } // run
        System.out.println(out);                                                // each decision
        System.out.println("allowed " + allowed + " requests between 900 and 1,040 ms (140 ms), with a limit of 5 per second"); // the flaw
    }                                                                           // end main
}                                                                               // end class
```

```text
900✓ 910✓ 920✓ 930✓ 940✓ 1000✓ 1010✓ 1020✓ 1030✓ 1040✓ 1050✗
allowed 10 requests between 900 and 1,040 ms (140 ms), with a limit of 5 per second
```

**Dry run:**

| Time (ms) | Window | Count before | Decision | Count after |
|---|---|---|---|---|
| 900–940 | 0–999 | 0, 1, 2, 3, 4 | allow ×5 | 5 |
| 1000 | 1000–1999 (new: reset) | 0 | allow | 1 |
| 1010–1040 | 1000–1999 | 1–4 | allow ×4 | 5 |
| 1050 | 1000–1999 | 5 | **reject** | 5 |

Ten requests got through in 140 ms against a limit of 5 per second. Fixed windows are fine for coarse quotas (per day, per month) and as a cheap first line, but not for protecting a fragile endpoint. Memory: one counter and one timestamp per key, and with Redis a single `INCR` plus `EXPIRE` per request.

## 5. Sliding window log
> **In one line:** keep the timestamp of every allowed request in the last window and allow a new one only if fewer than the limit remain; exact, but memory grows with the limit.
>
> **Picture:** the bouncer writes down the time each person enters and, before letting someone in, counts the entries in the last 60 seconds.

```java
import java.util.*;                                                             // ArrayDeque, StringJoiner

public class SlidingLog {                                                       // exact sliding window with a timestamp log
    static ArrayDeque<Long> log = new ArrayDeque<>();                           // times of allowed requests, oldest first

    static boolean allow(long t, int limit, long window) {                      // one request at time t
        while (!log.isEmpty() && log.peekFirst() <= t - window) log.pollFirst(); // forget requests that have left the window
        if (log.size() < limit) { log.addLast(t); return true; }                // room: record and allow
        return false;                                                           // the last window is full
    }                                                                           // end allow

    public static void main(String[] args) {                                    // the same burst as the fixed window
        long[] times = {900, 910, 920, 930, 940, 1000, 1010, 1020, 1030, 1040, 1050, 1900, 1915}; // plus two later requests
        StringJoiner out = new StringJoiner(" ");                               // decisions
        for (long t : times) out.add(t + (allow(t, 5, 1_000) ? "✓" : "✗"));     // run
        System.out.println(out);                                                // each decision
    }                                                                           // end main
}                                                                               // end class
```

```text
900✓ 910✓ 920✓ 930✓ 940✓ 1000✗ 1010✗ 1020✗ 1030✗ 1040✗ 1050✗ 1900✓ 1915✓
```

After the first 5, everything is rejected until the oldest entry (900) leaves the window: at t = 1,900 the window covers (900, 1,900], so 900 has gone and one request fits; at 1,915 the entry 910 has gone, so another fits. Exactly 5 per any 1,000 ms. The cost: one timestamp per allowed request per client (a limit of 5,000 per hour means up to 5,000 entries for each client), and in Redis a sorted set with `ZREMRANGEBYSCORE`, `ZCARD` and `ZADD`, run atomically. Note this version records only allowed requests; recording rejected ones too would keep punishing a client that keeps hammering.

## 6. Sliding window counter
> **In one line:** keep only this window's count and the previous window's count, and estimate the last-W-seconds count as previous × (the share of the previous window still inside) + current; two numbers per client and nearly exact.
>
> **Picture:** the bouncer knows 42 came in during the last full minute and 18 so far this minute; 15 seconds into this minute, he assumes three quarters of last minute's crowd still counts.

The estimate assumes last window's requests were spread evenly. Cloudflare's example: limit 50 per minute, 42 last minute, 18 in the current minute which started 15 seconds ago: 42 × (45/60) + 18 = **49.5**, so one more request is still allowed and the next isn't. They measured 0.003% wrong decisions on 400 million real requests.

Comparing decision by decision with an exact log is misleading (once the two limiters admit different requests, their histories drift apart), so the program measures what matters for the counter itself. 40 light clients send about 5 requests per second, 10 heavy clients about 25 per second, against a limit of 10 per second, for 60 seconds. For every request the counter allows, it checks the client's **true** count of allowed requests in the 1,000 ms ending then; for every request it rejects, it checks whether the true count was actually below the limit.

```java
import java.util.*;                                                             // maps, deques, lists, Random

public class SlidingCounter {                                                   // how accurate is the two-counter estimate?
    static final long W = 1_000; static final int LIMIT = 10;                   // 10 requests per second per client
    static Map<Integer, long[]> ctr = new HashMap<>();                          // client -> {window start, current count, previous count}
    static Map<Integer, ArrayDeque<Long>> truth = new HashMap<>();              // client -> times the counter actually allowed (last W ms)

    static boolean counter(int c, long t) {                                     // the approximate limiter
        long[] s = ctr.computeIfAbsent(c, k -> new long[]{t / W * W, 0, 0});    // state for this client
        long w = t / W * W;                                                     // current window start
        if (w != s[0]) { s[2] = (w - s[0] == W) ? s[1] : 0; s[1] = 0; s[0] = w; } // roll over: old current becomes previous (0 if a window was skipped)
        double estimate = s[2] * (1.0 - (t - w) / (double) W) + s[1];           // previous x share still inside + current
        if (estimate < LIMIT) { s[1]++; return true; }                          // allow
        return false;                                                           // reject
    }                                                                           // end counter

    public static void main(String[] args) {                                    // 60 seconds of traffic
        Random rnd = new Random(7); List<long[]> events = new ArrayList<>();    // {time, client}
        for (int c = 0; c < 50; c++) {                                          // each client
            double rate = c < 40 ? 5 : 25;                                      // light or heavy, requests per second
            for (double t = 0; ; ) {                                            // random (Poisson) arrivals
                t += -Math.log(1 - rnd.nextDouble()) * 1000 / rate;             // exponential gap in ms
                if (t >= 60_000) break;                                         // 60 seconds
                events.add(new long[]{(long) t, c});                            // whole milliseconds
            }                                                                   // end arrivals
        }                                                                       // end clients
        events.sort(Comparator.comparingLong((long[] e) -> e[0]).thenComparingLong(e -> e[1])); // in time order
        int allowed = 0, overLimit = 0, rejected = 0, wrongReject = 0, worst = 0, lightRejected = 0, lightOver = 0, lightWrong = 0; // outcomes
        for (long[] e : events) {                                               // each request
            long t = e[0]; int c = (int) e[1];                                  // time and client
            ArrayDeque<Long> q = truth.computeIfAbsent(c, k -> new ArrayDeque<>()); // the client's true recent admits
            while (!q.isEmpty() && q.peekFirst() <= t - W) q.pollFirst();       // keep only the last W ms
            if (counter(c, t)) {                                                // the counter allows it
                allowed++; q.addLast(t); worst = Math.max(worst, q.size());     // record and track the worst second
                if (q.size() > LIMIT) { overLimit++; if (c < 40) lightOver++; } // the true count now exceeds the limit
            } else {                                                            // the counter rejects it
                rejected++; if (c < 40) lightRejected++;                        // count rejections of light clients
                if (q.size() < LIMIT) { wrongReject++; if (c < 40) lightWrong++; } // an exact limiter would have allowed it
            }                                                                   // end decision
        }                                                                       // end requests
        System.out.printf("%,d requests: allowed %,d, rejected %,d%n", events.size(), allowed, rejected); // totals
        System.out.printf("allowed although the true last-second count was over %d: %d (%.2f%% of allowed); worst true count in any second: %d%n", LIMIT, overLimit, 100.0 * overLimit / allowed, worst); // over-admits
        System.out.printf("rejected although the true count was under the limit: %d (%.2f%% of rejected)%n", wrongReject, 100.0 * wrongReject / rejected); // under-admits
        System.out.printf("light clients (5/s on average): rejected %d times (%d wrongly), let over the limit %d times%n", lightRejected, lightWrong, lightOver); // random bursts hit light clients too
    }                                                                           // end main
}                                                                               // end class
```

```text
26,772 requests: allowed 17,613, rejected 9,159
allowed although the true last-second count was over 10: 2721 (15.45% of allowed); worst true count in any second: 13
rejected although the true count was under the limit: 677 (7.39% of rejected)
light clients (5/s on average): rejected 89 times (16 wrongly), let over the limit 213 times
```

The counter is a good approximation, not an exact one. Because it assumes the previous window's requests were evenly spread, a client hammering the limit sometimes gets a few extra requests through (when the previous window's traffic was bunched at its start), and is sometimes rejected slightly early (when it was bunched at its end). Most errors hit the **heavy** clients, who are over the limit anyway; even for them the worst second was 13 against a limit of 10. Light clients average 5 per second, but random traffic sometimes bunches up past 10 in one second, and there the counter is off in both directions: 213 requests let through above the limit and 16 rejected too early, out of the light clients' roughly 12,000 requests (about 2%). Cloudflare measured 0.003% wrong decisions on real traffic, where most clients are far from the limit; this deliberately harsh test, with 10 clients at 2.5× the limit, shows the approximation's edges. For most APIs that's an excellent trade: **two numbers per client** instead of a log, and each request needs one atomic increment.

## 7. Token bucket
> **In one line:** a bucket holds up to B tokens and refills at R tokens per second; each request spends a token or is rejected; so a client can burst up to B at once, but averages at most R.
>
> **Picture:** a ticket dispenser that prints one ticket every half second into a tray that holds 5; a group of 5 can all take tickets at once, the 6th waits for the next print.

Only two numbers are stored per client: the token count and the time it was last updated. On each request, add the tokens earned since then (capped at B), then try to spend one. No background timer is needed. The program uses whole **milli-tokens** so the arithmetic is exact: capacity 5, refill 2 tokens per second (one every 500 ms).

```java
import java.util.*;                                                             // StringJoiner

public class TokenBucket {                                                      // capacity B, refill R per second, integer milli-tokens
    static long tokens, last;                                                   // current milli-tokens and the time they were computed

    static boolean allow(long t, long capacity, long perSecond) {               // one request at time t (ms)
        tokens = Math.min(capacity * 1_000, tokens + (t - last) * perSecond);   // refill: 1 ms earns perSecond milli-tokens
        last = t;                                                               // remember when
        if (tokens >= 1_000) { tokens -= 1_000; return true; }                  // spend one whole token
        return false;                                                           // empty: reject
    }                                                                           // end allow

    public static void main(String[] args) {                                    // B = 5, R = 2 per second
        tokens = 5_000; last = 0;                                               // starts full
        long[] times = {0, 0, 0, 0, 0, 0, 0, 400, 500, 900, 1000, 4000, 4000, 4000, 4000, 4000, 4000}; // a burst, a trickle, a pause, another burst
        StringJoiner out = new StringJoiner(" ");                               // decisions
        for (long t : times) { boolean ok = allow(t, 5, 2); out.add(t + (ok ? "✓" : "✗") + "(" + tokens / 1000.0 + ")"); } // decision and tokens left
        System.out.println(out);                                                // print
    }                                                                           // end main
}                                                                               // end class
```

```text
0✓(4.0) 0✓(3.0) 0✓(2.0) 0✓(1.0) 0✓(0.0) 0✗(0.0) 0✗(0.0) 400✗(0.8) 500✓(0.0) 900✗(0.8) 1000✓(0.0) 4000✓(4.0) 4000✓(3.0) 4000✓(2.0) 4000✓(1.0) 4000✓(0.0) 4000✗(0.0)
```

**Dry run of the first part:**

| Time (ms) | Tokens before (after refill) | Decision | Tokens after |
|---|---|---|---|
| 0 (×5) | 5, 4, 3, 2, 1 | allow ×5 | 0 |
| 0 (×2) | 0 | reject ×2 | 0 |
| 400 | 0 + 400 × 2/1000 = 0.8 | reject | 0.8 |
| 500 | 0.8 + 0.2 = 1.0 | allow | 0 |
| 900 | 0.8 | reject | 0.8 |
| 1000 | 1.0 | allow | 0 |
| 4000 | 0 + 3000 × 2/1000 = 6, capped at 5 | allow ×5, then reject | 0 |

The burst of 5 passes immediately, then the client gets exactly one request per 500 ms; after a long pause the bucket is full again but **never above 5**, so idle time can't be saved up forever. Token buckets are the most common choice for APIs (and are used in network traffic shaping): two intuitive knobs (burst size and sustained rate), two numbers of state, O(1) per request.

## 8. Leaky bucket: as a meter and as a queue
> **In one line:** requests pour into a bucket that leaks at a fixed rate; as a **meter** it rejects requests that would overflow (equivalent to a token bucket); as a **queue** it delays requests so they leave at a perfectly smooth rate, rejecting only when the queue is full.
>
> **Picture:** a funnel over a bottle: pour in a whole glass at once and it still drips out steadily; if you pour faster than the funnel holds, it spills.

nginx's `limit_req` works this way: with `rate=2r/s burst=5`, requests above the rate are **delayed** so they're served at 2 per second, up to 5 waiting; beyond that they're rejected (with **503 by default**; set `limit_req_status 429`). With `nodelay`, requests within the burst are served immediately but still use up burst slots, which behaves like a token bucket.

The program implements the queue version by giving each accepted request a **scheduled time**: the later of "now" and "previous scheduled + interval". If that's more than `burst × interval` in the future, the request is rejected.

```java
import java.util.*;                                                             // StringJoiner

public class LeakyQueue {                                                       // a leaky bucket that delays instead of rejecting (nginx-style)
    static long nextFree = 0;                                                   // earliest time the next request can be served

    static String handle(long t, long interval, int burst) {                    // one request at time t
        long start = Math.max(t, nextFree);                                     // when it would be served
        if (start - t > burst * interval) return t + "✗";                       // the queue is full: reject
        nextFree = start + interval;                                            // the following slot
        return t + "→" + start;                                                 // served at 'start' (delay = start - t)
    }                                                                           // end handle

    public static void main(String[] args) {                                    // 2 per second (interval 500 ms), burst 3
        long[] times = {0, 0, 0, 0, 0, 0, 100, 3000};                           // a burst of 6, one more, then a late one
        StringJoiner out = new StringJoiner("  ");                              // decisions
        for (long t : times) out.add(handle(t, 500, 3));                        // run
        System.out.println(out);                                                // arrival → service time, or rejected
    }                                                                           // end main
}                                                                               // end class
```

```text
0→0  0→500  0→1000  0→1500  0✗  0✗  100✗  3000→3000
```

The first request is served at once, the next three wait in the queue (served at 500, 1,000 and 1,500 ms), and anything arriving while the queue is full is rejected. The output is perfectly smooth (one every 500 ms) whatever the input looks like, which is what you want when **protecting a fragile downstream** (a legacy system, a partner API that bans you above 2 requests per second). The cost is added latency for queued requests. For a user-facing API, rejecting fast (token bucket) is usually better than making users wait.

## 9. All five on one trace
> **In one line:** on the same bursty traffic, only the sliding log holds exactly 5 per second; the fixed window and (on this worst-case trace) the sliding counter let 10 through; the token and leaky buckets allow a deliberate burst on top of the rate.
>
> **Picture:** five bouncers handed the same queue of guests, each counting in his own way.

The trace: one client sends a request every 100 ms for 3 seconds, then 20 requests at once just before a window boundary (t = 3,950), then every 100 ms again until 6 seconds. Limit: 5 per second for the window algorithms; token bucket with B = 5, R = 5 per second; leaky meter with the same numbers. The key number is the **most requests allowed in any 1,000 ms**.

```java
import java.util.*;                                                             // lists, deques, arrays

public class CompareAll {                                                       // five limiters on one trace
    interface Limiter { boolean allow(long t); }                                // one decision per request

    public static void main(String[] args) {                                    // build the trace
        List<Long> trace = new ArrayList<>();                                   // request times
        for (long t = 0; t < 3_000; t += 100) trace.add(t);                     // steady: 10 per second
        for (int i = 0; i < 20; i++) trace.add(3_950L);                         // a burst of 20 just before the 4,000 ms boundary
        for (long t = 4_000; t < 6_000; t += 100) trace.add(t);                 // steady again
        Map<String, Limiter> ls = new LinkedHashMap<>();                        // the five, in a fixed order
        ls.put("fixed window", new Limiter() { long ws = -1; int c; public boolean allow(long t) { long w = t / 1000 * 1000; if (w != ws) { ws = w; c = 0; } return c < 5 && ++c > 0; } }); // per-second counter
        ls.put("sliding log", new Limiter() { ArrayDeque<Long> q = new ArrayDeque<>(); public boolean allow(long t) { while (!q.isEmpty() && q.peekFirst() <= t - 1000) q.pollFirst(); if (q.size() < 5) { q.addLast(t); return true; } return false; } }); // exact
        ls.put("sliding counter", new Limiter() { long ws = 0, cur, prev; public boolean allow(long t) { long w = t / 1000 * 1000; if (w != ws) { prev = (w - ws == 1000) ? cur : 0; cur = 0; ws = w; } if (prev * (1.0 - (t - w) / 1000.0) + cur < 5) { cur++; return true; } return false; } }); // two counters
        ls.put("token bucket", new Limiter() { long tok = 5_000, last = 0; public boolean allow(long t) { tok = Math.min(5_000, tok + (t - last) * 5); last = t; if (tok >= 1_000) { tok -= 1_000; return true; } return false; } }); // B = 5, R = 5/s
        ls.put("leaky meter", new Limiter() { long level = 0, last = 0; public boolean allow(long t) { level = Math.max(0, level - (t - last) * 5); last = t; if (level + 1_000 <= 5_000) { level += 1_000; return true; } return false; } }); // drains 5/s, holds 5
        for (Map.Entry<String, Limiter> e : ls.entrySet()) {                    // run each
            List<Long> ok = new ArrayList<>();                                  // allowed times
            for (long t : trace) if (e.getValue().allow(t)) ok.add(t);          // decisions
            int worst = 0;                                                      // most allowed in any 1,000 ms
            for (int i = 0, j = 0; j < ok.size(); j++) { while (ok.get(j) - ok.get(i) >= 1_000) i++; worst = Math.max(worst, j - i + 1); } // two pointers
            System.out.printf("%-16s allowed %2d of %d, most in any 1,000 ms: %2d%n", e.getKey(), ok.size(), trace.size(), worst); // result
        }                                                                       // end limiters
    }                                                                           // end main
}                                                                               // end class
```

```text
fixed window     allowed 30 of 70, most in any 1,000 ms: 10
sliding log      allowed 25 of 70, most in any 1,000 ms:  5
sliding counter  allowed 30 of 70, most in any 1,000 ms: 10
token bucket     allowed 33 of 70, most in any 1,000 ms:  9
leaky meter      allowed 33 of 70, most in any 1,000 ms:  9
```

- **Fixed window:** 5 at 3,950 and 5 more right after the 4,000 ms reset: 10 in one second, twice the limit.
- **Sliding log:** never more than 5 in any second. Exact, at the cost of storing timestamps.
- **Sliding counter:** also 10 here, and that's the trace's purpose: all 20 requests arrived in the **last 50 ms** of a window, but the counter assumes the previous window's requests were spread evenly, so after the boundary it believes most of them have already "left" and admits 5 more within the next second. On ordinary traffic it's close to exact (section 6); against a client that times bursts at window ends, it isn't. Shorter windows (or a log for sensitive endpoints) reduce the effect.
- **Token bucket and leaky meter:** 9 in the worst second: the full bucket of 5 at once, plus 4 more earned by refilling at 5 per second during the rest of that second. They're the same algorithm seen from two sides (tokens earned versus water drained). The extra burst is by design, which is why you choose B on purpose; set B = 1 if you want a strict rate.

## 10. Distributed rate limiting
> **In one line:** with many gateway servers, the counter must be shared (usually in Redis) and updated **atomically**; a read-then-write from two servers lets requests through twice, and splitting the limit evenly between servers fails when traffic isn't even.
>
> **Picture:** two doormen at different entrances sharing one clicker: if both read "9" and both let someone in, the club now holds 11.

Options:
1. **Central store with atomic operations:** Redis `INCR` with `EXPIRE` (fixed window), or a Lua script that does the whole token-bucket update atomically. One round trip (~0.5 ms in a datacenter) per request.
2. **Local limits:** each of N servers enforces limit/N on its own. No network calls, but wrong when the load balancer spreads a client unevenly (or when N changes).
3. **Local with periodic sync:** servers count locally and share counts every few hundred milliseconds (Cloudflare's design: increments sent asynchronously, and once a client is over the limit, every server is told to block it until a known end time). Slightly over-admits during the sync gap; very fast.

The program shows the race and the local-limit error.

```java
import java.util.*;                                                             // lists

public class DistributedRace {                                                  // shared counters done wrong and right
    public static void main(String[] args) {                                    // limit 10 for one client, two gateways
        int limit = 10;                                                         // shared limit
        int shared = 0, allowedRace = 0;                                        // a counter in a store, without atomicity
        for (int i = 0; i < 8; i++) {                                           // each gateway gets 8 requests at the same moments
            int readA = shared, readB = shared;                                 // both GET the counter before either writes
            if (readA < limit) { allowedRace++; }                               // gateway A decides from its stale read
            if (readB < limit) { allowedRace++; }                               // gateway B decides from the same stale read
            shared = Math.max(readA, readB) + 1;                                // both SET read+1: one increment is lost
        }                                                                       // end pairs
        int atomic = 0, allowedAtomic = 0;                                      // the same with atomic INCR
        for (int i = 0; i < 16; i++) { int after = ++atomic; if (after <= limit) allowedAtomic++; } // INCR returns the new value
        System.out.println("GET then SET from 2 gateways: allowed " + allowedRace + " of 16 (limit " + limit + "); counter shows " + shared); // race
        System.out.println("atomic INCR:                  allowed " + allowedAtomic + " of 16; counter shows " + atomic); // correct
        int perServer = limit / 2, toA = 9, toB = 1;                            // local limits: 5 each, but traffic is uneven
        int allowedLocal = Math.min(toA, perServer) + Math.min(toB, perServer); // each server enforces its share
        System.out.println("local limits 5 + 5 with 9 requests to A and 1 to B: allowed " + allowedLocal + " of 10, though the client is within its limit of " + limit); // unfair
    }                                                                           // end main
}                                                                               // end class
```

```text
GET then SET from 2 gateways: allowed 16 of 16 (limit 10); counter shows 8
atomic INCR:                  allowed 10 of 16; counter shows 16
local limits 5 + 5 with 9 requests to A and 1 to B: allowed 6 of 10, though the client is within its limit of 10
```

The read-then-write version let 16 requests through against a limit of 10, and its counter even shows the wrong number (8) because concurrent writes overwrote each other. Atomic increments fix it. Local limits rejected 4 legitimate requests because the load balancer sent most of the client's traffic to one server. Practical design: Redis (clustered, keyed by client) with an atomic script, a short timeout (2–5 ms) on the limiter call, and a small local cache of "blocked until" decisions for clients already over the limit, so attacks don't hammer Redis.

## 11. The client contract: 429, headers and retries
> **In one line:** reject with 429 Too Many Requests, tell the client when to come back (`Retry-After`) and how much budget is left, and make clients back off with jitter so rejected clients don't all return at the same instant.
>
> **Picture:** a ticket office that says "come back in 10 minutes" rather than just slamming the window, and customers who don't all return at exactly 10 minutes.

- **Status:** 429 (RFC 6585), with a body explaining the limit. It must not be cached. (nginx rejects with 503 unless you set `limit_req_status 429`; 503 tells clients the *server* is in trouble, which is misleading for a per-client limit.)
- **Headers:** `Retry-After: <seconds>` (standard). Many APIs also send the limit, the remaining budget and the reset time, for example GitHub's `x-ratelimit-limit`, `x-ratelimit-remaining`, `x-ratelimit-reset`; an IETF draft standardises `RateLimit` header fields.
- **Clients:** honour `Retry-After`; otherwise exponential backoff **with jitter**; cap retries; don't retry non-idempotent requests blindly.

The program shows why jitter matters: 1,000 clients are rejected at t = 0 and told to retry after 1 second. It counts retries per 100 ms slot, with no jitter and with a random 0–1 s added.

```java
import java.util.*;                                                             // Random, arrays

public class RetryJitter {                                                      // synchronized retries vs jittered retries
    public static void main(String[] args) {                                    // 1,000 rejected clients
        int clients = 1_000; Random rnd = new Random(3);                        // fixed seed
        int[] plain = new int[30], jitter = new int[30];                        // retries per 100 ms slot, over 3 seconds
        for (int c = 0; c < clients; c++) {                                     // each client
            plain[1_000 / 100]++;                                               // everyone retries at exactly 1,000 ms
            long t = 1_000 + (long) (rnd.nextDouble() * 1_000);                 // retry somewhere in 1,000..1,999 ms
            jitter[(int) (t / 100)]++;                                          // its slot
        }                                                                       // end clients
        System.out.println("no jitter:   peak " + Arrays.stream(plain).max().getAsInt() + " retries in one 100 ms slot"); // a spike
        System.out.println("with jitter: peak " + Arrays.stream(jitter).max().getAsInt() + " retries in one 100 ms slot, spread over 10 slots"); // a smear
    }                                                                           // end main
}                                                                               // end class
```

```text
no jitter:   peak 1000 retries in one 100 ms slot
with jitter: peak 107 retries in one 100 ms slot, spread over 10 slots
```

Without jitter, all 1,000 retries land in the same 100 ms and get rejected again, round after round (a retry storm). With jitter, the load is spread to roughly a tenth per slot, which the limiter can actually serve.

## 12. When the limiter itself fails: fail open or fail closed
> **In one line:** if the shared store behind the limiter is slow or down, either let requests through (fail open: availability first) or reject them (fail closed: protection first); most APIs fail open with a local fallback limit, while security-critical limits fail closed.
>
> **Picture:** if the bouncer's clicker breaks, does the club let everyone in or close the door?

- **Fail open** (common for general API limits): a limiter outage shouldn't become a full outage. Use a short timeout (a few milliseconds) on the limiter call, then allow, and fall back to a **local** in-memory limit per server so there's still some protection.
- **Fail closed** (login attempts, password resets, OTP verification, money transfers): letting unlimited guesses through is worse than briefly refusing.
- **Make the limiter boring:** a replicated Redis cluster, keys sharded by client, no cross-key operations, and a dashboard for limiter latency and errors.

## 13. Rate is not enough: concurrency limits
> **In one line:** a rate limit caps requests per second, but if each request suddenly takes much longer, the number of requests in progress (rate × latency) explodes; a concurrency limit caps that directly.
>
> **Picture:** a restaurant allowing 20 guests per hour is fine while meals take 30 minutes; when the kitchen slows to 3 hours per meal, the dining room overflows unless you also cap the tables.

Little's law (Day 1): **in-flight = arrival rate × time in system.** The program keeps the arrival rate fixed at the rate limit and lets the backend's latency climb.

```java
public class ConcurrencyLimit {                                                 // in-flight requests = rate x latency
    public static void main(String[] args) {                                    // the rate limiter admits 200 requests per second
        int rate = 200, cap = 50;                                               // admitted rate, concurrency cap (threads or connections)
        for (int latencyMs : new int[]{50, 100, 250, 1_000, 5_000}) {           // the backend slows down
            double inFlight = rate * latencyMs / 1000.0;                        // Little's law
            double served = Math.min(rate, cap * 1000.0 / latencyMs);           // with a cap: at most cap requests at a time
            System.out.printf("latency %,5d ms: rate limit alone -> %,6.0f in flight; with a cap of %d -> %3.0f/s served, %3.0f/s rejected fast%n", latencyMs, inFlight, cap, served, rate - served); // compare
        }                                                                       // end latencies
    }                                                                           // end main
}                                                                               // end class
```

```text
latency    50 ms: rate limit alone ->     10 in flight; with a cap of 50 -> 200/s served,   0/s rejected fast
latency   100 ms: rate limit alone ->     20 in flight; with a cap of 50 -> 200/s served,   0/s rejected fast
latency   250 ms: rate limit alone ->     50 in flight; with a cap of 50 -> 200/s served,   0/s rejected fast
latency 1,000 ms: rate limit alone ->    200 in flight; with a cap of 50 ->  50/s served, 150/s rejected fast
latency 5,000 ms: rate limit alone ->  1,000 in flight; with a cap of 50 ->  10/s served, 190/s rejected fast
```

At 50 ms latency, 200 requests per second means only 10 in flight. At 5 seconds, the same rate means 1,000 requests piled up inside the service (threads, memory, connections to the database), which is how slow dependencies cause total outages. A concurrency cap of 50 keeps the service healthy by rejecting the excess quickly (and a circuit breaker, Day 9, can stop calling the slow dependency altogether). Adaptive limiters (like Netflix's concurrency-limits library) adjust the cap automatically from observed latency.

## 14. Quotas, cost-based limits and load shedding
> **In one line:** real systems combine short-term rate limits with long-term quotas, weight expensive operations, and under overload drop the least important traffic first.
>
> **Picture:** a phone plan with a speed cap, a monthly data allowance, video counting more than text, and emergency calls always getting through.

| Tool | What it is | Example |
|---|---|---|
| Quota | A budget over a long period, often a fixed window | 1,000,000 API calls per month per plan |
| Cost-based (weighted) limit | Each request spends tokens by cost | Search = 10 tokens, read = 1; GraphQL queries charged by complexity |
| Tiered plans | Different limits per customer tier | Free 60/min, Pro 6,000/min |
| Per-endpoint limits | Tighter limits on dangerous or expensive endpoints | Login 5/min per account; export 1/hour |
| Global limit | Protects a shared resource regardless of who's asking | 20,000 searches/s total |
| Load shedding by priority | When overloaded, drop low-priority traffic first | Keep checkout, drop recommendations and analytics beacons |

## 15. Common mistakes
> **In one line:** most rate-limiting bugs come from fixed windows on sensitive endpoints, non-atomic shared counters, keying by IP alone, and clients that retry in lockstep.
>
> **Picture:** a bouncer who resets on the minute, shares a clicker without looking, and counts cars instead of people.

1. **Fixed windows for protection:** twice the limit gets through at boundaries.
2. **Read-then-write counters** in a shared store (lost updates, over-admission).
3. **Splitting a global limit evenly across servers** while traffic is uneven.
4. **Keying only by IP:** punishes offices and mobile carriers, and is easily bypassed by rotating IPs.
5. **Returning 503 (or 500) instead of 429**, or no `Retry-After`.
6. **Clients retrying without jitter**, causing retry storms.
7. **Counting rejected requests** in the same budget (a client that keeps hammering never recovers), unless that's a deliberate penalty.
8. **No plan for limiter failure** (fail open or closed decided by accident).
9. **Rate limits only, no concurrency limits:** slow dependencies still pile up requests.
10. **Limiter on the slow path:** a remote call per request without a timeout or local cache of blocked clients.
11. **Huge token bucket capacity**, letting a client save up a massive burst.
12. **Not telling customers their limits** (headers, docs, dashboards), so they find out in production.

## 16. Every-corner checklist
> **In one line:** questions to answer before you call a rate limiter designed.
>
> **Picture:** a pilot's walk-around before take-off.

- [ ] What is being protected (capacity, cost, security, fairness), and at which layers?
- [ ] Keys: IP before login, user/API key after; per-endpoint limits for login, export, search?
- [ ] Algorithm: token bucket (burst + rate), sliding window (log for exactness, counter for scale), leaky queue for smoothing towards a fragile dependency?
- [ ] Limits per plan, and where are they configured (changeable without a deploy)?
- [ ] Shared state: Redis with atomic scripts? Sharded by key? Timeout and local fallback?
- [ ] Fail open or fail closed, per limit?
- [ ] 429 with `Retry-After` and remaining-budget headers; documented for customers?
- [ ] Clients and SDKs back off with jitter and honour `Retry-After`?
- [ ] Concurrency caps and load shedding by priority for overload?
- [ ] Metrics: allowed/rejected per key and endpoint, top limited clients, limiter latency, false positives reported by customers?
- [ ] Allow-lists for internal services and health checks?

## 17. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. Token bucket vs leaky bucket?**
Token bucket: up to B tokens, refilled at R per second; bursts up to B allowed, average R. Leaky bucket as a meter is the same thing; as a queue it delays requests to a perfectly smooth output rate and rejects only when the queue is full (nginx's `limit_req`).

**Q2. What's wrong with a fixed window?**
At a boundary a client can send the full limit at the end of one window and again at the start of the next: twice the limit in a moment.

**Q3. Sliding log vs sliding counter?**
The log stores every timestamp: exact but memory grows with the limit. The counter keeps two counts and estimates previous × overlap + current: two numbers, very accurate on normal traffic, but fooled by bursts timed at window ends.

**Q4. How do you rate limit across many servers?**
A shared store like Redis with atomic operations (INCR, or a Lua script for a token bucket), keyed by client, with a short timeout and a local cache of blocked clients; or local counting with periodic sync if slight over-admission is fine.

**Q5. What do you return when limiting?**
429 Too Many Requests with `Retry-After`, plus limit/remaining/reset headers, and a helpful message.

**Q6. Fail open or fail closed?**
General API limits fail open (with a local fallback limit) so a limiter outage isn't a full outage; security limits like login attempts fail closed.

**Q7. How do you pick the key?**
IP before authentication, user or API key after; combine keys for login (per account and per IP); add per-endpoint and global limits for expensive resources.

**Q8. Why add jitter to retries?**
Otherwise all rejected clients retry at the same moment and get rejected again (1,000 retries in one 100 ms slot vs about 100 per slot with jitter).

**Q9. Why isn't a rate limit enough to protect a service?**
In-flight requests = rate × latency. If latency jumps from 50 ms to 5 s, the same rate means 100 times more requests in progress. Add concurrency limits and circuit breakers.

**Q10. Where should rate limiting live?**
Several layers: edge/CDN for floods, API gateway for per-customer plans, services for expensive operations, and client-side for calls to partners.

**Q11. How would you implement a token bucket in Redis?**
Store tokens and last-refill time in a hash per client; a Lua script reads them, adds elapsed × rate (capped at B), subtracts the cost if enough, writes back and sets a TTL, all atomically in one round trip.

**Q12. How do you handle very different request costs?**
Weighted tokens: each request spends tokens by cost (search 10, read 1), or charge by computed complexity (GraphQL).

## 18. Scenario-based questions
> **In one line:** realistic situations an interviewer describes, with what you'd do.
>
> **Picture:** a flight simulator for traffic control.

1. **Attackers try thousands of passwords against one account from many IPs.** Per-account limit on login attempts (fail closed), plus per-IP limits and CAPTCHA or delays after failures.
2. **A university's 5,000 students share one public IP and get blocked.** IP-only limits; switch to per-user limits after login and give the IP limit a high ceiling.
3. **Your public API's free tier is abused by scrapers creating many accounts.** Limits per account plus per IP range and per payment method; a stricter global limit for the free tier; anomaly detection.
4. **Customers report random 429s while within their limit.** Probably local per-server limits with uneven load balancing, or a fixed-window reset misunderstanding. Move to a shared atomic counter, and expose remaining/reset headers.
5. **The Redis cluster behind the limiter went down and the whole API returned errors.** The limiter failed closed by accident. Add a 5 ms timeout, fail open with a local fallback limit, and alert.
6. **A partner API bans you above 10 requests per second, and your traffic is bursty.** Put a leaky-bucket queue (smooth 10/s) in front of the outbound calls, with a bounded queue and timeouts.
7. **After an outage, clients reconnect all at once and the limiter rejects them in waves.** Clients retry in sync. Return `Retry-After` with randomised values, and make SDKs use jittered backoff.
8. **A downstream database slowed down; request rate was normal, but the service ran out of threads.** Rate limit without concurrency limit. Add a concurrency cap, timeouts and a circuit breaker.
9. **A GraphQL API: one query can ask for millions of records.** Cost-based limits from query complexity, depth limits and pagination caps.
10. **You must limit 100 million users at the edge in 200 locations.** Local counting per location (traffic from one client usually hits one location), sliding window counters, asynchronous sync, and broadcast "blocked until" decisions.
11. **A batch customer legitimately needs bursts of 5,000 requests then nothing for an hour.** A token bucket with a large capacity and a low refill rate fits that pattern; or a separate bulk endpoint.
12. **Black Friday: the site must stay up even if traffic is 10× normal.** Global limits with load shedding by priority: keep checkout and payment, degrade recommendations and search suggestions, queue order confirmations.
13. **A mobile app's background sync hammers the API every minute from 20 million phones at the top of the hour.** Synchronised clients: add client-side jitter to schedules, and per-user limits with `Retry-After`.
14. **Internal services get rate limited by the gateway during a deploy.** Allow-list or higher tiers for internal service identities, and separate internal traffic from public limits.

## 19. Practice tasks
> **In one line:** small changes to today's programs that build real understanding.
>
> **Picture:** a gym session for the ideas you just read.

1. In `FixedWindow`, shift the burst to 500–640 ms. Does the double burst still happen?
2. In `SlidingLog`, also record rejected requests and see how long a hammering client stays blocked.
3. In `SlidingCounter`, make all clients light (5/s). How many wrong decisions remain?
4. In `TokenBucket`, set capacity 1 and compare with the leaky queue's output.
5. In `LeakyQueue`, add `nodelay` behaviour: accept within the burst but serve immediately.
6. In `CompareAll`, move the burst to t = 3,500. How does the sliding counter do now?
7. In `DistributedRace`, add a third gateway. How many requests does the race let through?
8. In `RetryJitter`, use exponential backoff with full jitter for 3 rounds of retries.
9. In `ConcurrencyLimit`, find the cap that keeps in-flight under 100 at 2 s latency while serving as much as possible.
10. Practice set: `day-07-practice-problems.md`.

## 20. Quick revision
> **In one line:** the whole day in a few lines.
>
> **Picture:** the back of a postcard.

- Limit to protect capacity, cost, security and fairness, at the edge, gateway, service and outbound layers.
- Keys: IP before login, user/API key after; combine for login.
- Fixed window: tiny, but 2× bursts at boundaries (10 in 140 ms with a limit of 5/s).
- Sliding log: exact, memory per request. Sliding counter: two numbers, prev × overlap + current; fooled by end-of-window bursts.
- Token bucket: burst B, rate R, two numbers; leaky meter is the same; leaky queue smooths output (nginx `limit_req`, 503 by default).
- Distributed: atomic INCR or a Lua script; read-then-write let 16 through a limit of 10; local splits fail with uneven traffic.
- 429 + `Retry-After`; clients back off with jitter.
- Fail open for general limits (with a local fallback), closed for security limits.
- In-flight = rate × latency: add concurrency caps and load shedding.
