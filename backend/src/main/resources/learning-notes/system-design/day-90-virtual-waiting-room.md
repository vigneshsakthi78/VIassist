# System Design Day 90: Virtual Waiting Room, like the queue pages in front of IRCTC Tatkal, BookMyShow concert drops, big-sale launches or Queue-it and Cloudflare Waiting Room (1,500,000 people in 10 minutes want 18.8 times what a 40,000-session site can serve; at 133 admits a second the 100,000 tickets last 11.2 minutes and 94% of the queue should be told early; in a seeded run, letting everyone in sold only 2,928 of 10,000 tickets in 3 hours with 75.7% of requests failing, while the waiting room sold all 10,000 in 20.2 minutes with none failing; first come, first served gave bots 5,000 of 10,000 tickets, a random pre-queue 1,398, one entry per phone 69)

**Goal:**
- Design a **waiting room**: a service in front of a site that can serve only so many people at once, which holds the rest in a queue, lets them in at the rate the site can take, and makes sure only people it let in reach the site.
- Know the trade-offs: first come, first served against a random order for people who came early; a fixed admission rate against feedback from the site's real load; signed tokens checked at the edge against a lookup on every request; holding a slot for someone who left against heartbeats and token expiry; telling people "sold out" early against letting them wait.
- Ready for: "Design the queue page for a concert ticket drop", "How do you protect a site from 20 times its capacity?", "How do you stop bots from jumping the queue?", "How do you make sure people don't skip the queue?", "How do you show a waiting time?", "What happens when the site loses half its servers mid-sale?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real waiting room, ticket site or CDN was involved: crowds, capacities and behaviours are assumptions fed to arithmetic or seeded simulations. What I say about real products (Queue-it, Cloudflare Waiting Room, the AWS virtual waiting room solution, IRCTC, BookMyShow, Ticketmaster) is as I know it.
- `WaitingEstimates` and `WaitingSim` print the same output every run: the same md5 on 6 runs (`d8254947` and `841ca141`), and the pasted outputs are a 7th.
- `WaitingBench` times the waiting room's hot paths on 8 threads; its numbers are ranges over 7 runs (6 before the build plus the one pasted), and every run checks itself: tampered tokens rejected exactly, every queue number handed out once, every queue add kept.
- **The simulations (`WaitingSim`, seed 90):**
  - **A, the same crowd with and without a waiting room:** 150,000 people (40% in the first 30 seconds, the rest over 10 minutes) for 10,000 tickets, on a site that serves 4,000 sessions at once. A session is 12–48 requests 10 seconds apart (mean 5 minutes), and 70% of sessions end in a purchase. When more than 4,000 sessions are active, each request fails with probability 1 − 4,000/active; a failed session is lost, and the person retries from scratch after 5–30 seconds, giving up after 10 failures.
  - **B, who gets in first:** 50,000 humans (60% join a pre-queue in the 15 minutes before opening, 40% in the 2 minutes after, with 0.1–3 seconds of network delay) and 200 bot operators with 25 tabs each who join in the last minute before opening with almost no delay. 10,000 tickets, one per entry let in. Three ways to order the queue.
  - **C, admission when capacity drops:** 100,000 in the queue; the site serves 4,000 sessions until minute 20, then 2,000 (a node lost). Fixed admission rates against admitting by the site's live session count; a failed session goes back into the queue.
  - **D, people who leave the queue:** 60,000 in the queue, 25% close the tab 1–30 minutes after joining. Holding their slot for a full session, an admission token that expires in 60 seconds, and that plus heartbeats.
- **What I changed after a run:**
  - **`WaitingSim` part C first printed only the total seconds over capacity.** I added the count before minute 20, because the point that a fixed rate equal to capacity overloads the site even before anything breaks (251 seconds) was not visible in the total. The md5 above is from after the change.
  - **`WaitingBench`'s first run** gave HMAC verify 8.90 million a second and sign 17.67, both below every one of the 7 runs reported here (before a cosmetic change to how the timer collects results); treat the HMAC ranges as rough.
  - **`WaitingBench` first called its tokens 56 bytes;** they are 44–50. I fixed the label and ran all 6 timed runs again; the ranges below are from the second set.
- **What the runs showed:**
  - **Sizing:** 1,500,000 people in 10 minutes want 750,000 sessions at once, 18.8 times what a 40,000-session site can serve; at 5 minutes a session the site takes 133.3 admits a second, so 100,000 tickets (89,286 admits) last 11.2 minutes, and 1,410,714 people (94%) should be told early instead of queueing 3.1 hours. Waiting clients polling every 30 seconds are 50,000 requests a second, 2.5 cores; the queue is 150 MB.
  - **A:** letting everyone in sold 2,928 of 10,000 tickets in 3 hours, with 75.7% of requests failing, 145,835 people giving up after 10 errors and 37,174 sessions active at the peak (9.3 times capacity). The waiting room sold all 10,000 in 20.2 minutes, no request failed, and 131,751 people were told "sold out" instead of waiting; 2,738 people inside reached checkout after the last ticket.
  - **B:** first come, first served gave bots 5,000 of 10,000 tickets (every operator got some); a random order for everyone in the pre-queue gave them 1,398; random plus one entry per verified phone gave them 69.
  - **C:** a fixed rate equal to capacity broke 24,954 sessions and was over capacity for 251 seconds before anything went wrong; a fixed 90% rate broke 20,453 after the drop; an operator halving the rate 10 minutes late, 8,091; admitting by the live session count, 1,768 (all after the drop, which left the site over capacity for 31 seconds) and 30,321 sessions done against 20,937.
  - **D:** holding a slot for 5 minutes for each of the 11,441 people who left wasted 57,205 slot-minutes and the last present person got in at minute 72.5; a 60-second admission token cut that to 61.2; adding heartbeats removed 10,800 leavers before they reached the front, leaving 367 ghosts, and the last person got in at minute 58.5.
  - **Timed (8 threads, million a second):** HMAC-SHA256 token sign 20.5–27.2, verify with a constant-time compare 17.8–25.6; a `ConcurrentHashMap` lookup of a position 65.8–110.6; `AtomicLong.getAndIncrement` queue numbers 46.1–57.8; a `synchronized` `ArrayDeque` 3.2–4.3; a `ConcurrentLinkedQueue` 1.7–3.0.
- It builds on Day 7 (rate limiting), Day 27 (ticket booking), Day 33 (CDN), Day 50 (flash sale), Day 51 (load balancer), Day 77 (authentication) and Day 89 (coupons and holds).

---

## 1. The problem
> **In one line:** far more people arrive in a few minutes than the site can serve; hold them somewhere cheap, let them in at the rate the site can take, in an order they accept as fair, and make sure nobody walks around the queue.
>
> **Picture:** the rope line outside a popular shop: a guard at the door lets one person in each time one comes out, hands out numbered wristbands, and the shop inside stays calm.

- **What users do:** open the sale page a few minutes early, see "You are in the queue, about 8 minutes, 41,232 people ahead of you", keep the tab open, get redirected to the site when it's their turn, and buy within a time limit.
- **What the business does:** sets the opening time, the admission rate or the site's capacity, the session time limit, the pre-queue window; watches the queue; pauses admissions if the site struggles; ends the queue when stock is gone.
- **What makes it hard:**
  - **The spike:** a whole day's traffic in a minute. The waiting room itself must take that spike, so it must be very cheap per person (static pages, signed tokens, a counter), not a copy of the site.
  - **The site's real capacity:** not a constant; it drops when a node fails and depends on what people do inside.
  - **Fairness:** network speed and bots decide "first come", so first come isn't fair.
  - **Bypass:** if the site doesn't check that a visitor came through the queue, a direct link skips it.
  - **Leavers:** people close the tab; their place, or their slot inside, must not stay blocked.
- **Out of scope today:** the ticket inventory and seat holds (Day 27), payments (Day 17), bot detection in depth (Day 57 covers fraud scoring), the CDN itself (Day 33).

## 2. Key definitions
> **In one line:** protected site, capacity, admission rate, queue, pre-queue, position, queue token, admission token, session time limit, heartbeat, abandon, sold-out notice.
>
> **Picture:** the words on the guard's clipboard.

- **Protected site (origin):** the application behind the waiting room: the ticket shop, the booking flow.
- **Capacity:** how many people the site serves at once without errors or slowdowns (here 40,000 sessions, or 4,000 in the simulations); found by load tests and live metrics.
- **Admission rate:** how many people are let in a second. By Little's law, rate = capacity ÷ average session time.
- **Queue:** the ordered list of people waiting. **Position** is how many are ahead of you; **ETA** is position ÷ admission rate.
- **Pre-queue (waiting page):** before opening, people wait on a countdown page; at opening, everyone in it gets a position, usually in a random order.
- **Queue token:** a signed value given when you join (`event`, `user or visitor id`, `queue number`, `issued at`), so a refresh doesn't lose your place and the server doesn't need to look you up to know who you are.
- **Admission token (access token):** a signed value given when your turn comes (`event`, `visitor id`, `expires at`); the site, or the CDN in front of it, admits only requests that carry a valid one.
- **Session time limit:** how long an admitted person may stay (here 10–20 minutes in real sites, as I know it); without one, slots never come back.
- **Heartbeat:** the waiting page polls every 30 seconds; an entry that stops polling is treated as gone.
- **Sold-out notice:** ending the queue for everyone when the stock is gone, or when it's certain to be gone before their turn.

## 3. Step 1: requirements
> **In one line:** take any spike cheaply, protect the site from more than it can take, let people in fairly and quickly, and enforce it at the door.
>
> **Picture:** the shop's rules for the rope line.

- **Functional:**
  - Configure an event: protected paths, opening time, capacity or rate, session time limit, pre-queue window, ordering rule.
  - Join: give a queue token, show position and ETA, keep it across refreshes and devices of the same user.
  - Admit: by rate or by the site's live capacity; give an admission token and redirect.
  - Enforce: requests to protected paths without a valid admission token go back to the queue.
  - Leave and expiry: drop entries that stop polling, expire admission tokens that aren't used.
  - End: when stock is gone, show "sold out" to everyone waiting and to new arrivals.
  - Operator controls: pause, change the rate, let in a VIP list, see queue length and admit rate.
- **Non-functional:**
  - **Spike:** 20,000 joins a second and 50,000 status polls a second at the peak (section 4), without depending on the protected site.
  - **Protection:** active sessions never above capacity for long; admission reacts to a capacity drop within seconds.
  - **Fair:** the order can't be bought with a faster connection or more tabs; people who came early aren't punished.
  - **Correct:** an admission token can't be forged, reused by thousands, or kept forever; every visitor is let in at most once per entry.
  - **Available:** if the waiting room fails, the business decides: fail closed (nobody in) or fail open (everyone in), up front.

## 4. Step 2: estimates
> **In one line:** the crowd is 18.8 times the site; the admission rate is capacity over session time; the tickets last minutes while the queue would take hours; the waiting room is cheap per person if it is static pages plus a counter.
>
> **Picture:** the shop's crowd plan.

```java
public class WaitingEstimates {                                                 // System Design Day 90: sizing a virtual waiting room (all inputs are assumptions)
    static void line(String what, String value) { System.out.printf("%-70s %s%n", what, value); }
    public static void main(String[] args) {
        long crowd = 1_500_000, tickets = 100_000; double perBuyer = 1.6, convert = 0.70, windowS = 600;
        long capacity = 40_000; double sessionS = 300, reqPerSession = 30;
        System.out.println("== The crowd against the site ==");
        line("people arriving in the 10 minutes around opening (assumed)", String.format("%,d", crowd));
        line("session starts a second if all are let in", String.format("%,.0f", crowd / windowS));
        double demanded = crowd / windowS * sessionS;
        line(String.format("concurrent shoppers demanded (Little: rate x %.0f s)", sessionS), String.format("%,.0f = %.1fx the %,d the site can serve", demanded, demanded / capacity, capacity));
        line(String.format("backend requests a second (%.0f requests a session)", reqPerSession), String.format("%,.0f demanded vs %,.0f at capacity", demanded * reqPerSession / sessionS, capacity * reqPerSession / sessionS));
        System.out.println("\n== Admission rate and how long the tickets last ==");
        double rate = capacity / sessionS;
        line(String.format("admission rate = capacity / session time = %,d / %.0f s", capacity, sessionS), String.format("%.1f a second (%,.0f a minute)", rate, rate * 60));
        double buyers = tickets / perBuyer, admits = buyers / convert;
        line(String.format("buyers for %,d tickets at %.1f each; admits at %.0f%% conversion", tickets, perBuyer, convert * 100), String.format("%,.0f buyers; %,.0f admits", buyers, admits));
        line("tickets last (admits / admission rate)", String.format("%,.0f s (%.1f min)", admits / rate, admits / rate / 60));
        line("people in the queue who can't get a ticket", String.format("%,.0f (%.1f%%): tell them early", crowd - admits, 100 * (crowd - admits) / crowd));
        line("draining the whole queue at that rate", String.format("%.1f hours", crowd / rate / 3600));
        System.out.println("\n== The waiting room itself ==");
        double pollS = 30, usPerPoll = 50;
        line(String.format("waiting clients polling every %.0f s", pollS), String.format("%,.0f status requests a second", crowd / pollS));
        line(String.format("CPU at %.0f us a status (verify token, read one counter)", usPerPoll), String.format("%.1f cores (x4 headroom: %.0f)", crowd / pollS * usPerPoll / 1e6, 4 * crowd / pollS * usPerPoll / 1e6));
        line("queue entries: 1,500,000 x 100 B (id, position, times, flags)", String.format("%.0f MB: one in-memory store holds it", crowd * 100 / 1e6));
        line("joins a second in the first 30 s (40% of the crowd)", String.format("%,.0f", crowd * 0.4 / 30));
        System.out.println("\n== Bots ==");
        long bots = 2_000, tabs = 50;
        line(String.format("%,d bot operators x %d tabs each, all at second 0", bots, tabs), String.format("%,d entries", bots * tabs));
        line("first-come-first-served: entries ahead of every human", String.format("%,d = %.0f%% of all admits before sold out", bots * tabs, 100.0 * Math.min(bots * tabs, admits) / admits));
        double share = (double) bots * tabs / (crowd * 0.6 + bots * tabs);
        line("random order among 900,000 early humans: bot share of admits", String.format("%.1f%% (%,.0f admits)", 100 * share, share * admits));
        line("one entry per verified phone: bot share of admits", String.format("%.2f%% (%,.0f admits)", 100.0 * bots / (crowd * 0.6 + bots), (double) bots / (crowd * 0.6 + bots) * admits));
    }
}
```

Real output (JDK 21):

```text
== The crowd against the site ==
people arriving in the 10 minutes around opening (assumed)             1,500,000
session starts a second if all are let in                              2,500
concurrent shoppers demanded (Little: rate x 300 s)                    750,000 = 18.8x the 40,000 the site can serve
backend requests a second (30 requests a session)                      75,000 demanded vs 4,000 at capacity

== Admission rate and how long the tickets last ==
admission rate = capacity / session time = 40,000 / 300 s              133.3 a second (8,000 a minute)
buyers for 100,000 tickets at 1.6 each; admits at 70% conversion       62,500 buyers; 89,286 admits
tickets last (admits / admission rate)                                 670 s (11.2 min)
people in the queue who can't get a ticket                             1,410,714 (94.0%): tell them early
draining the whole queue at that rate                                  3.1 hours

== The waiting room itself ==
waiting clients polling every 30 s                                     50,000 status requests a second
CPU at 50 us a status (verify token, read one counter)                 2.5 cores (x4 headroom: 10)
queue entries: 1,500,000 x 100 B (id, position, times, flags)          150 MB: one in-memory store holds it
joins a second in the first 30 s (40% of the crowd)                    20,000

== Bots ==
2,000 bot operators x 50 tabs each, all at second 0                    100,000 entries
first-come-first-served: entries ahead of every human                  100,000 = 100% of all admits before sold out
random order among 900,000 early humans: bot share of admits           10.0% (8,929 admits)
one entry per verified phone: bot share of admits                      0.22% (198 admits)
```

- **The crowd:** 1,500,000 people in 10 minutes start 2,500 sessions a second; at 5 minutes each that is 750,000 at once (Little's law), 18.8 times the 40,000 the site can take, and 75,000 backend requests a second against 4,000.
- **The rate is a consequence:** 40,000 ÷ 300 s = 133.3 admits a second. Nobody chooses it freely; raise it and the site overloads.
- **The tickets are gone long before the queue:** 100,000 tickets at 1.6 per buyer and 70% conversion need 89,286 admits, 11.2 minutes of admissions. The other 1,410,714 people (94%) would wait up to 3.1 hours for nothing unless the system tells them (section 11).
- **The waiting room is cheap:** 50,000 polls a second at 50 µs each is 2.5 cores; 150 MB of queue fits in one in-memory store. The joins (20,000 a second at the start) are the spike, so a join must be one counter increment and one signed token (section 12).
- **Bots:** 2,000 operators with 50 tabs are 100,000 entries; first come, first served lets them take every admit before the tickets are gone, a random pre-queue cuts them to 10%, one entry per verified phone to 0.22%.

## 5. Step 3: the API
> **In one line:** join, poll, get admitted; every protected request carries the admission token; operators control the event.
>
> **Picture:** the wristband desk, the board with numbers, and the guard at the door.

- `POST /v1/events/{eventId}/queue` (from the waiting page, with a bot check before or at opening) → `201 {"queueToken": "<signed>", "queueNumber": 41233, "status": "waiting"}`. Joining twice with the same user or token returns the same entry.
- `GET /v1/events/{eventId}/queue/status` with the queue token → `200 {"position": 41232, "etaSeconds": 310, "admitRate": 133, "pollAfterSeconds": 30}`, or `200 {"status": "admitted", "redirect": "https://shop.example.com/sale", "accessToken": "<signed>", "expiresAt": "..."}`, or `200 {"status": "soldOut"}`. The poll is also the heartbeat.
- **Protected site:** every request to `/sale/*` carries the access token in a cookie; the CDN edge or the site's gateway checks the signature and expiry; missing or invalid → redirect to the waiting page.
- `POST /v1/events/{eventId}/sessions/{visitorId}:end` when the person buys or leaves (frees the slot at once, for capacity-based admission).
- **Operators:** `PUT /v1/events/{eventId}` (opening time, capacity, rate, limits), `POST .../pause`, `POST .../resume`, `POST .../soldout`, `GET .../stats` (queue length, admit rate, active sessions, error rate).
- **Tokens:** `base64url(payload) + "." + base64url(HMAC-SHA256(key, payload))`, payload like `event=e90;visitor=v_8f2c;num=41233;exp=1796630400`; keys rotate with a key id in the payload.

## 6. Step 4: the data model
> **In one line:** one counter for "next number", one for "admitted up to", a small record per entry, and active sessions with expiry.
>
> **Picture:** the wristband roll, the "now serving" sign, and the list of who is inside.

- **`event(id, protected_paths, opens_at, capacity, session_limit_s, prequeue_from, ordering, status)`**: configuration, cached everywhere.
- **`counters(event_id, next_number, serving_up_to)`**: the heart. Joining is `next_number++`; admitting is `serving_up_to += k`. Position = `my_number − serving_up_to`. In an in-memory store (one Redis-like key each, as I know such designs), persisted for restarts.
- **`entry(event_id, number, visitor_id, user_id, joined_at, last_seen_at, status)`**: one per person, 100 bytes; `UNIQUE(event_id, user_id)` (or phone) for one entry per person; `last_seen_at` for heartbeats.
- **Pre-queue order:** at opening, the entries that joined early get numbers from a random permutation (a shuffle, or sorting by `HMAC(secret, visitor_id)`), then late joiners get numbers in arrival order after them.
- **`session(event_id, visitor_id, admitted_at, expires_at)`**: who is inside, for capacity-based admission and for "one active session per token". Expiring keys or a sweeper remove old ones.
- **No per-request lookup is needed at the edge:** the signed access token carries event, visitor and expiry; the edge checks the signature, not a database.

## 7. Step 5: the high-level design
> **In one line:** a static waiting page on the CDN, a small queue service with two counters, an admission controller fed by the site's live load, and signature checks at the edge for every protected request.
>
> **Picture:** the rope line outside, the guard at the door with a radio to the shop floor, and wristbands that can't be copied.

```text
 browser ─► CDN edge ─┬─ no / bad access token on /sale/* ─► waiting page (static, cached) ─► queue service
                      │                                                                        │ join: next_number++ (+ pre-queue shuffle at opening)
                      │                                                                        │ status: position = num - serving_up_to, ETA, heartbeat
                      │                                                                        ▼
                      │                                     admission controller: every second, admit k = free capacity
                      │                                     (from the site's live sessions / errors / latency), serving_up_to += k
                      │                                                                        │ admitted: signed access token (exp 10-20 min)
                      └─ valid access token ─► protected site (shop, seat holds, payment) ─────┘ session end / expiry frees a slot
```

1. **Before opening:** the waiting page counts down; people join the pre-queue (a bot check here spreads that cost over 15 minutes instead of the opening second).
2. **At opening:** the pre-queue entries get random numbers; later arrivals get the next numbers in order.
3. **Waiting:** the page polls every 30 seconds; the answer is computed from two counters, so it's cheap and never touches the site.
4. **Admitting:** once a second, the controller reads the site's active sessions (or error rate and latency) and raises `serving_up_to` by the free slots (section 10).
5. **Your turn:** your poll sees `num ≤ serving_up_to`, gets a signed access token valid for a few minutes to start and for the session limit once used, and is redirected.
6. **At the door:** the edge checks the token on every protected request (section 12); no token, no entry.
7. **Leaving:** a purchase or a timeout ends the session and frees the slot; entries that stop polling are skipped when their number comes up (section 11).
8. **The end:** when stock is gone, the controller sets "sold out"; every poll and every new arrival gets that answer.

- **Why the waiting room is separate from the site:** it must survive the spike that would kill the site, so it shares nothing with it: its own counters, its pages on the CDN, its tokens checked at the edge.

## 8. Deep dive: why a queue beats letting everyone in
> **In one line:** an overloaded site doesn't serve fewer people slowly, it serves almost nobody, because failed sessions retry and keep the load up; a queue turns that into a wait.
>
> **Picture:** a doorway jammed by a crowd pushing in, against a line moving through it.

```java
import java.util.*;
public class WaitingSim {                                                       // System Design Day 90: seeded simulations of a virtual waiting room (seed 90)
    record Ev(double t, long seq, int type, int u) {}
    static final int START = 0, TICK = 1, REQ = 2, END = 3;
    static PriorityQueue<Ev> pq; static long seq;
    static void push(double t, int type, int u) { pq.add(new Ev(t, seq++, type, u)); }
    static String m(double s) { return String.format("%.1f", s / 60); }          // seconds -> minutes
    static double pct(List<Double> v, double p) { if (v.isEmpty()) return 0; List<Double> c = new ArrayList<>(v); Collections.sort(c); return c.get((int) Math.min(c.size() - 1, Math.floor(p * c.size()))); }

    // ---------- A: the same crowd, with and without a waiting room ----------
    static final int UA = 150_000, CAP = 4_000, STOCK = 10_000; static double[] ARR; static int[] K; static boolean[] BUY;
    static void partA(boolean room) {
        Random r = new Random(9001); pq = new PriorityQueue<>(Comparator.comparingDouble(Ev::t).thenComparingLong(Ev::seq)); seq = 0;
        for (int u = 0; u < UA; u++) push(ARR[u], START, u);
        if (room) push(0, TICK, -1);
        int n = 0, stock = STOCK, sold = 0, gaveUp = 0, told = 0, late = 0, peak = 0; long ok = 0, err = 0; double soldOutAt = -1;
        int[] left = new int[UA], fails = new int[UA]; ArrayDeque<Integer> q = new ArrayDeque<>(); List<Double> waits = new ArrayList<>();
        while (!pq.isEmpty()) {
            Ev e = pq.poll(); double t = e.t(); int u = e.u(); if (t > 10_800) break;
            switch (e.type()) {
                case START -> {
                    if (stock == 0) { told++; break; }                          // the sold-out flag is a static page: cheap to serve
                    if (room) { q.add(u); break; }
                    n++; peak = Math.max(peak, n); left[u] = K[u]; push(t + 10, REQ, u);
                }
                case TICK -> {
                    while (n < CAP && !q.isEmpty() && stock > 0) { int v = q.poll(); n++; peak = Math.max(peak, n); left[v] = K[v]; push(t + 10, REQ, v); }
                    if (t < 10_800) push(t + 1, TICK, -1);
                }
                case REQ -> {
                    boolean good = n <= CAP || r.nextDouble() < (double) CAP / n;   // an overloaded site fails a share of requests
                    if (good) {
                        ok++;
                        if (--left[u] == 0) {
                            n--;
                            if (BUY[u]) {
                                if (stock > 0) { stock--; sold++; waits.add(t - ARR[u]); if (stock == 0) { soldOutAt = t; told += q.size(); q.clear(); } }
                                else late++;                                    // got to checkout after the last ticket went
                            }
                        } else push(t + 10, REQ, u);
                    } else {
                        err++; n--;
                        if (++fails[u] >= 10) gaveUp++; else push(t + 5 + 25 * r.nextDouble(), START, u);   // retry from scratch after 5-30 s
                    }
                }
                default -> {}
            }
        }
        System.out.printf("%-16s sold %,d of %,d, %s; peak %,d active (%.1fx capacity)%n", room ? "waiting room" : "no waiting room", sold, STOCK,
                soldOutAt < 0 ? "not sold out in 3 hours" : "sold out at minute " + m(soldOutAt), peak, (double) peak / CAP);
        System.out.printf("%-16s requests ok %,d, failed %,d (%.1f%%); gave up after 10 errors %,d; told sold out %,d; at checkout after sold out %,d%n", "", ok, err, 100.0 * err / (ok + err), gaveUp, told, late);
        System.out.printf("%-16s buyers' minutes from arrival to purchase: median %s, 90th %s, max %s%n", "", m(pct(waits, 0.5)), m(pct(waits, 0.9)), m(pct(waits, 1.0)));
    }

    // ---------- B: who gets in first ----------
    static void partB() {
        Random r = new Random(902); int H = 50_000, OPS = 200, TABS = 25, SLOTS = 10_000;
        List<double[]> e = new ArrayList<>();                                    // {arrival, latency, owner: -1 human or operator id}
        for (int h = 0; h < H; h++) { boolean pre = r.nextDouble() < 0.6; double a = pre ? -900 * r.nextDouble() : 120 * r.nextDouble(); e.add(new double[]{a, 0.1 + 2.9 * r.nextDouble(), -1}); }
        for (int o = 0; o < OPS; o++) for (int k = 0; k < TABS; k++) e.add(new double[]{-60 * r.nextDouble(), 0.05 * r.nextDouble(), o});
        for (int pol = 0; pol < 3; pol++) {
            List<double[]> order = new ArrayList<>(), pre = new ArrayList<>(), post = new ArrayList<>();
            boolean[] seenOp = new boolean[OPS];
            for (double[] x : e) {
                if (pol == 2 && x[2] >= 0) { if (seenOp[(int) x[2]]) continue; seenOp[(int) x[2]] = true; }   // one entry per verified phone
                if (pol == 0) order.add(x); else (x[0] < 0 ? pre : post).add(x);
            }
            if (pol == 0) order.sort(Comparator.comparingDouble(x -> Math.max(x[0], 0) + x[1]));           // everyone early refreshes at opening
            else { Collections.shuffle(pre, new Random(9020 + pol)); post.sort(Comparator.comparingDouble(x -> x[0] + x[1])); order.addAll(pre); order.addAll(post); }
            int bot = 0, early = 0, lateH = 0; Set<Integer> ops = new HashSet<>();
            for (int i = 0; i < SLOTS && i < order.size(); i++) { double[] x = order.get(i); if (x[2] >= 0) { bot++; ops.add((int) x[2]); } else if (x[0] < 0) early++; else lateH++; }
            String name = new String[]{"first come, first served", "random order for the pre-queue", "random + one entry per phone"}[pol];
            System.out.printf("%-31s entries %,d; of %,d tickets: bots %,d (%d operators), early humans %,d, humans after opening %,d%n", name, order.size(), SLOTS, bot, ops.size(), early, lateH);
        }
    }

    // ---------- C: admission control when capacity drops ----------
    static void partC(int mode) {
        Random r = new Random(903), g = new Random(9030); int U = 100_000; double[] arr = new double[U]; int[] k = new int[U];
        for (int u = 0; u < U; u++) { arr[u] = 60 * g.nextDouble(); k[u] = 12 + g.nextInt(37); }
        pq = new PriorityQueue<>(Comparator.comparingDouble(Ev::t).thenComparingLong(Ev::seq)); seq = 0;
        for (int u = 0; u < U; u++) push(arr[u], START, u);
        push(0, TICK, -1);
        int n = 0, done = 0, broken = 0, over = 0, overEarly = 0; long err = 0; double acc = 0, peak = 0; int[] left = new int[U]; ArrayDeque<Integer> q = new ArrayDeque<>();
        while (!pq.isEmpty()) {
            Ev e = pq.poll(); double t = e.t(); int u = e.u(); if (t > 3600) break; int cap = t < 1200 ? 4_000 : 2_000;
            switch (e.type()) {
                case START -> q.add(u);
                case TICK -> {
                    if (mode == 3) { while (n < cap && !q.isEmpty()) { int v = q.poll(); n++; left[v] = k[v]; push(t + 10, REQ, v); } }
                    else {
                        double rate = mode == 0 ? 4000 / 300.0 : mode == 1 ? 3600 / 300.0 : (t < 1800 ? 4000 / 300.0 : 2000 / 300.0);
                        acc += rate; while (acc >= 1 && !q.isEmpty()) { int v = q.poll(); n++; left[v] = k[v]; push(t + 10, REQ, v); acc -= 1; }
                        if (q.isEmpty()) acc = Math.min(acc, 1);
                    }
                    if (n > cap) { over++; if (t < 1200) overEarly++; } peak = Math.max(peak, (double) n / cap);
                    push(t + 1, TICK, -1);
                }
                case REQ -> {
                    if (n <= cap || r.nextDouble() < (double) cap / n) { if (--left[u] == 0) { n--; done++; } else push(t + 10, REQ, u); }
                    else { err++; broken++; n--; q.add(u); }                     // the session breaks; the user goes back into the queue
                }
                default -> {}
            }
        }
        String name = new String[]{"fixed 13.3/s (= capacity)", "fixed 12.0/s (90%)", "fixed, halved 10 min late", "feedback: admit while n < cap"}[mode];
        System.out.printf("%-30s sessions done %,d; failed requests %,d; sessions broken %,d; seconds over capacity %,d (%,d before minute 20); peak %.2fx%n", name, done, err, broken, over, overEarly, peak);
    }

    // ---------- D: people who left the queue ----------
    static void partD(int variant) {
        Random g = new Random(904); int U = 60_000; double[] arr = new double[U], gone = new double[U]; int[] k = new int[U];
        for (int u = 0; u < U; u++) { arr[u] = 60 * g.nextDouble(); k[u] = 12 + g.nextInt(37); gone[u] = g.nextDouble() < 0.25 ? arr[u] + 60 + 1740 * g.nextDouble() : Double.MAX_VALUE; }
        Integer[] ids = new Integer[U]; for (int u = 0; u < U; u++) ids[u] = u; Arrays.sort(ids, Comparator.comparingDouble(u -> arr[u]));
        pq = new PriorityQueue<>(Comparator.comparingDouble(Ev::t).thenComparingLong(Ev::seq)); seq = 0; push(0, TICK, -1);
        int n = 0, next = 0, dropped = 0, ghosts = 0, served = 0; double wasted = 0, lastIn = 0; List<Double> waits = new ArrayList<>(); ArrayDeque<Integer> q = new ArrayDeque<>();
        while (!pq.isEmpty()) {
            Ev e = pq.poll(); double t = e.t();
            if (e.type() == END) { n--; continue; }
            while (next < U && arr[ids[next]] <= t) q.add(ids[next++]);
            while (n < CAP && !q.isEmpty()) {
                int v = q.poll();
                if (gone[v] <= t) {                                               // the person closed the tab while waiting
                    if (variant == 2 && gone[v] + 90 <= t) { dropped++; continue; }  // missed 3 heartbeats: removed, takes no slot
                    double hold = variant == 0 ? 300 : 60; ghosts++; wasted += hold; n++; push(t + hold, END, v); continue;
                }
                n++; served++; waits.add(t - arr[v]); lastIn = t; push(t + 10.0 * k[v], END, v);
            }
            if (next < U || !q.isEmpty()) push(t + 1, TICK, -1);
        }
        String name = new String[]{"no check (slot held 300 s)", "admission token valid 60 s", "token 60 s + heartbeat 90 s"}[variant];
        System.out.printf("%-28s present users let in %,d, last at minute %s; wait median %s, 90th %s min; ghosts admitted %,d (%,.0f slot-minutes wasted); dropped early %,d%n",
                name, served, m(lastIn), m(pct(waits, 0.5)), m(pct(waits, 0.9)), ghosts, wasted / 60, dropped);
    }

    public static void main(String[] args) {
        Random g = new Random(90); ARR = new double[UA]; K = new int[UA]; BUY = new boolean[UA];
        for (int u = 0; u < UA; u++) { ARR[u] = g.nextDouble() < 0.4 ? 30 * g.nextDouble() : 30 + 570 * g.nextDouble(); K[u] = 12 + g.nextInt(37); BUY[u] = g.nextDouble() < 0.7; }
        System.out.println("== A. 150,000 people in 10 minutes, 10,000 tickets, a site that serves 4,000 sessions at once ==");
        partA(false); partA(true);
        System.out.println("\n== B. 10,000 tickets; 50,000 humans (60% wait in the pre-queue) and 200 bot operators with 25 tabs each ==");
        partB();
        System.out.println("\n== C. 100,000 in the queue; capacity 4,000 sessions, halved to 2,000 at minute 20 (a node lost) ==");
        for (int mode = 0; mode < 4; mode++) partC(mode);
        System.out.println("\n== D. 60,000 in the queue, 25% close the tab while waiting (feedback admission, capacity 4,000) ==");
        for (int v = 0; v < 3; v++) partD(v);
    }
}
```

Real output (JDK 21):

```text
== A. 150,000 people in 10 minutes, 10,000 tickets, a site that serves 4,000 sessions at once ==
no waiting room  sold 2,928 of 10,000, not sold out in 3 hours; peak 37,174 active (9.3x capacity)
                 requests ok 480,122, failed 1,493,719 (75.7%); gave up after 10 errors 145,835; told sold out 0; at checkout after sold out 0
                 buyers' minutes from arrival to purchase: median 10.3, 90th 12.8, max 15.8
waiting room     sold 10,000 of 10,000, sold out at minute 20.2; peak 4,000 active (1.0x capacity)
                 requests ok 549,040, failed 0 (0.0%); gave up after 10 errors 0; told sold out 131,751; at checkout after sold out 2,738
                 buyers' minutes from arrival to purchase: median 11.1, 90th 18.3, max 20.1

== B. 10,000 tickets; 50,000 humans (60% wait in the pre-queue) and 200 bot operators with 25 tabs each ==
first come, first served        entries 55,000; of 10,000 tickets: bots 5,000 (200 operators), early humans 4,989, humans after opening 11
random order for the pre-queue  entries 55,000; of 10,000 tickets: bots 1,398 (200 operators), early humans 8,602, humans after opening 0
random + one entry per phone    entries 50,200; of 10,000 tickets: bots 69 (69 operators), early humans 9,931, humans after opening 0

== C. 100,000 in the queue; capacity 4,000 sessions, halved to 2,000 at minute 20 (a node lost) ==
fixed 13.3/s (= capacity)      sessions done 20,937; failed requests 24,954; sessions broken 24,954; seconds over capacity 2,652 (251 before minute 20); peak 1.90x
fixed 12.0/s (90%)             sessions done 20,660; failed requests 20,453; sessions broken 20,453; seconds over capacity 2,401 (0 before minute 20); peak 1.76x
fixed, halved 10 min late      sessions done 25,919; failed requests 8,091; sessions broken 8,091; seconds over capacity 1,550 (251 before minute 20); peak 1.90x
feedback: admit while n < cap  sessions done 30,321; failed requests 1,768; sessions broken 1,768; seconds over capacity 31 (0 before minute 20); peak 2.00x

== D. 60,000 in the queue, 25% close the tab while waiting (feedback admission, capacity 4,000) ==
no check (slot held 300 s)   present users let in 48,559, last at minute 72.5; wait median 31.3, 90th 63.3 min; ghosts admitted 11,441 (57,205 slot-minutes wasted); dropped early 0
admission token valid 60 s   present users let in 48,760, last at minute 61.2; wait median 28.2, 90th 53.8 min; ghosts admitted 11,240 (11,240 slot-minutes wasted); dropped early 0
token 60 s + heartbeat 90 s  present users let in 48,833, last at minute 58.5; wait median 27.4, 90th 51.5 min; ghosts admitted 367 (367 slot-minutes wasted); dropped early 10,800
```

- **No waiting room (part A, first lines):** 37,174 sessions active at the peak, 9.3 times what the site serves. A session needs 12–48 requests in a row to succeed, and at 9.3 times capacity each request succeeds about 11% of the time, so almost every session breaks partway; those people retry, which keeps the load up. 75.7% of all requests failed, 145,835 people gave up after 10 errors, and in 3 hours only 2,928 of 10,000 tickets were sold. The site was busy the whole time and produced almost nothing: **congestion collapse**.
- **The waiting room:** never more than 4,000 sessions, no request failed, all 10,000 tickets went in 20.2 minutes, and 131,751 people got a clear "sold out" instead of an error page. The successful buyers waited a median 11.1 minutes from arrival to purchase.
- **Why retries make it worse:** each failure brings the same person back, so the load doesn't fall when people fail; it falls only when they give up. Backoff on the client helps a little; admission control fixes it.
- **The 2,738 people at checkout after the last ticket:** the room admitted people while tickets were left, but people already inside bought them first. Stop admitting when the tickets left are fewer than the expected purchases of the people inside, or hold a ticket for a person when they pick it (Day 27), so nobody is let in for nothing (practice C5).

## 9. Deep dive: fairness, bots and the pre-queue
> **In one line:** first come, first served rewards fast connections and many tabs; give everyone who came early a random place, and allow one entry per verified person.
>
> **Picture:** a raffle drum for everyone who arrived before the doors opened, with one ticket per ID card.

- **First come, first served (part B):** people who waited early all refresh at opening, so the order is decided by network delay in the first 3 seconds. Bots, with 25 tabs each and almost no delay, took 5,000 of 10,000 tickets, and every one of the 200 operators got some. Coming 15 minutes early bought humans nothing.
- **Random order for the pre-queue:** everyone who joined before opening gets a random position, so delay doesn't matter and arriving early is never worse than arriving at the last second. Bots still have 25 entries each, so they got 1,398 tickets (their share of entries).
- **Plus one entry per verified phone (or account with history):** 200 bot entries instead of 5,000; they got 69 tickets. **Tabs are free, identities cost money**, which is why limits per identity work and limits per IP don't (Day 89 made the same point for coupon codes).
- **After opening:** late arrivals queue in arrival order behind the pre-queue; here none of them got a ticket, which is honest: they came after the line formed.
- **Bot checks:** a CAPTCHA or proof-of-work at join time (spread over the pre-queue window), device signals, and limits on entries per payment card at checkout. The waiting room is the place to do it, before the bot reaches the site (as I know common practice).
- **The random order must be fixed and secret:** sort by `HMAC(secret, visitor id)` or shuffle once at opening and store the numbers; rerolling on every refresh lets people refresh until they get a good number.

## 10. Deep dive: admission control
> **In one line:** admit by the site's live load (free sessions, or errors and latency), not by a fixed rate; a fixed rate equal to capacity overloads on normal ups and downs and keeps overloading after a failure.
>
> **Picture:** the guard with a radio to the shop floor, against a guard with a stopwatch.

- **Fixed rate = capacity (part C):** 13.3 a second is exactly 4,000 ÷ 300 s on average, but session lengths vary, so the site went over capacity for 251 seconds before anything broke. After the drop to 2,000 it kept admitting 13.3 a second into a site that could take half that: 24,954 broken sessions.
- **Fixed 90%:** no overload before the drop, but just as bad after it (20,453 broken), because a fixed rate can't know the site changed.
- **An operator halving the rate 10 minutes late:** 8,091 broken. Humans are too slow for this loop.
- **Feedback (admit while active sessions < capacity):** 1,768 broken sessions, all after the drop, which left the site over capacity for 31 seconds (the 4,000 already inside can't be pushed out; the overload ends as sessions break or finish), and 30,321 sessions completed against 20,937 for the fixed rate.
- **What to measure:** active sessions against a configured capacity (needs session ends: purchase, logout, or timeout), or signals from the site: error rate, p99 latency, queue depth in its thread pools. Cut admissions fast when signals go bad, raise them slowly (additive increase, multiplicative decrease, as in TCP).
- **Capacity-based admission needs session ends:** a "session end" call on purchase or exit, and the session time limit for everyone else; otherwise the count only goes up.

## 11. Deep dive: leavers, heartbeats and telling people early
> **In one line:** a slot held for someone who left is lost capacity; expire admission tokens quickly, drop entries that stop polling, and end the queue for people who can't get anything.
>
> **Picture:** the guard calls a number, nobody answers, and he calls the next one instead of waiting five minutes.

- **No check (part D):** 11,441 of the people let in had already left, and each held a slot for 5 minutes (the time until an unused session expires): 57,205 slot-minutes, so the last person still in the queue got in at minute 72.5.
- **An admission token valid for 60 seconds:** the slot comes back after a minute if nobody uses the token; 11,240 slot-minutes wasted, last in at minute 61.2.
- **Plus a heartbeat (poll every 30 seconds, gone after 90 seconds of silence):** 10,800 leavers were removed before reaching the front; only 367 who left in their last 90 seconds were admitted; last in at minute 58.5, and the median wait fell from 31.3 to 27.4 minutes.
- **The sold-out notice:** in part A, 131,751 people were told the moment the last ticket went. Better still, tell people as soon as the tickets left are fewer than the expected purchases of everyone ahead of them (conversion × admits ahead), with a "you might still get one if others drop out" option; 94% of the crowd in section 4 is in that situation.
- **ETA:** position ÷ the admission rate over the last minute or two, not the configured rate, and rounded to a range ("8–12 minutes"); show progress even when the rate changes.

## 12. Deep dive: the door and the hot paths, timed
> **In one line:** a signed token is checked at the edge in microseconds without any lookup; queue numbers come from one atomic counter; on 8 threads HMAC verify did 17.8–25.6 million a second and `getAndIncrement` 46.1–57.8 million.
>
> **Picture:** the guard checks the wristband's hologram instead of phoning the desk for every customer.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
public class WaitingBench {                                                     // System Design Day 90: the waiting room's hot paths, timed on 8 threads
    static final int T = 8; static final byte[] KEY = "day-90-waiting-room-secret-key-32b".getBytes(StandardCharsets.UTF_8);
    static final ThreadLocal<Mac> MAC = ThreadLocal.withInitial(() -> { try { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(KEY, "HmacSHA256")); return m; } catch (Exception e) { throw new RuntimeException(e); } });
    static byte[] sign(byte[] body) { return MAC.get().doFinal(body); }
    static byte[][] BODIES, TAGS;                                                // 4,096 tokens: "event=e90;user=<id>;pos=<n>;exp=<t>" and their tags; every 16th tampered
    interface Work { long run(int thread, int ops); }
    static double time(String name, int ops, Work w, String check) throws Exception {   // ops per thread; returns million ops a second
        ExecutorService ex = Executors.newFixedThreadPool(T); CyclicBarrier b = new CyclicBarrier(T + 1); List<Future<Long>> fs = new ArrayList<>();
        for (int i = 0; i < T; i++) { int id = i; fs.add(ex.submit(() -> { b.await(); return w.run(id, ops); })); }
        b.await(); long t0 = System.nanoTime(); for (Future<Long> f : fs) f.get(); long ns = System.nanoTime() - t0; ex.shutdown();
        return (double) T * ops / ns * 1e3;
    }
    public static void main(String[] a) throws Exception {
        BODIES = new byte[4096][]; TAGS = new byte[4096][];
        for (int i = 0; i < 4096; i++) {
            BODIES[i] = ("event=e90;user=u" + (1_000_000 + i * 7919L) + ";pos=" + (i * 31 + 1) + ";exp=1796630400").getBytes(StandardCharsets.UTF_8);
            TAGS[i] = sign(BODIES[i]).clone(); if (i % 16 == 0) TAGS[i][i % 32] ^= 1;   // tampered tokens must be rejected
        }
        AtomicLong rejected = new AtomicLong();
        Work verify = (id, ops) -> { long ok = 0, bad = 0; for (int i = 0; i < ops; i++) { int j = (i * T + id) & 4095; if (MessageDigestEq.eq(sign(BODIES[j]), TAGS[j])) ok++; else bad++; } rejected.addAndGet(bad); return ok; };
        Work sum1 = (id, ops) -> { long s = 0; for (int i = 0; i < ops; i++) s += sign(BODIES[(i * T + id) & 4095])[0]; return s; };
        ConcurrentHashMap<String, Long> pos = new ConcurrentHashMap<>(); String[] ids = new String[1 << 20];
        for (int i = 0; i < ids.length; i++) { ids[i] = "u" + (1_000_000 + i); pos.put(ids[i], (long) i + 1); }
        Work lookup = (id, ops) -> { long s = 0; int x = id * 977; for (int i = 0; i < ops; i++) { x = x * 1103515245 + 12345; s += pos.get(ids[(x >>> 8) & (ids.length - 1)]); } return s; };
        AtomicLong next = new AtomicLong(); Work ticket = (id, ops) -> { long s = 0; for (int i = 0; i < ops; i++) s += next.getAndIncrement(); return s; };
        ArrayDeque<Integer> dq = new ArrayDeque<>(); Object lock = new Object();
        Work syncQ = (id, ops) -> { for (int i = 0; i < ops; i++) synchronized (lock) { dq.add(i); } return 0; };
        ConcurrentLinkedQueue<Integer> clq = new ConcurrentLinkedQueue<>(); Work clqW = (id, ops) -> { for (int i = 0; i < ops; i++) clq.offer(i); return 0; };
        for (int w = 0; w < 3; w++) { time("", 200_000, verify, ""); time("", 500_000, lookup, ""); time("", 2_000_000, ticket, ""); }   // warm up the JIT
        rejected.set(0);
        int vOps = 400_000; double v8 = time("verify", vOps, verify, ""); long rej = rejected.get(); long expRej = (long) T * vOps / 16;
        double s8 = time("sign", vOps, sum1, "");
        next.set(0); int tOps = 5_000_000; double tk = time("ticket", tOps, ticket, ""); boolean dense = next.get() == (long) T * tOps;
        double lk = time("lookup", 2_000_000, lookup, "");
        dq.clear(); double sq = time("syncq", 1_000_000, syncQ, ""); int dqn = dq.size();
        clq.clear(); double cq = time("clq", 1_000_000, clqW, ""); int cqn = clq.size();
        System.out.printf("%-62s %8.2f%n", "HMAC-SHA256 sign of a 44-50 byte token (8 threads)", s8);
        System.out.printf("%-62s %8.2f  rejected %,d of %,d (expected %,d)%n", "HMAC-SHA256 verify, constant-time compare (8 threads)", v8, rej, (long) T * vOps, expRej);
        System.out.printf("%-62s %8.2f%n", "ConcurrentHashMap.get of a position, 1,048,576 entries", lk);
        System.out.printf("%-62s %8.2f  numbers handed out %,d, dense %s%n", "AtomicLong.getAndIncrement queue numbers", tk, next.get(), dense);
        System.out.printf("%-62s %8.2f  size %,d%n", "synchronized ArrayDeque.add", sq, dqn);
        System.out.printf("%-62s %8.2f  size %,d%n", "ConcurrentLinkedQueue.offer", cq, cqn);
        System.out.println("(million operations a second, all 8 threads together)");
    }
}
class MessageDigestEq { static boolean eq(byte[] x, byte[] y) { return java.security.MessageDigest.isEqual(x, y); } }
```

Real output (JDK 21):

```text
HMAC-SHA256 sign of a 44-50 byte token (8 threads)                27.18
HMAC-SHA256 verify, constant-time compare (8 threads)             21.87  rejected 200,000 of 3,200,000 (expected 200,000)
ConcurrentHashMap.get of a position, 1,048,576 entries            87.31
AtomicLong.getAndIncrement queue numbers                          50.12  numbers handed out 40,000,000, dense true
synchronized ArrayDeque.add                                        3.63  size 8,000,000
ConcurrentLinkedQueue.offer                                        2.94  size 8,000,000
(million operations a second, all 8 threads together)
```

| Hot path (8 threads) | Million a second (7 runs) | Check |
|---|---|---|
| HMAC-SHA256 sign of a 44–50 byte token | 20.5–27.2 | |
| HMAC-SHA256 verify with `MessageDigest.isEqual` | 17.8–25.6 | every tampered token rejected (200,000 of 3,200,000) |
| `ConcurrentHashMap.get` of a position (1,048,576 entries) | 65.8–110.6 | |
| `AtomicLong.getAndIncrement` for queue numbers | 46.1–57.8 | 40,000,000 numbers, none skipped or repeated |
| `synchronized` `ArrayDeque.add` | 3.2–4.3 | 8,000,000 kept |
| `ConcurrentLinkedQueue.offer` | 1.7–3.0 | 8,000,000 kept |

- **Signed tokens make the door cheap:** checking a token is one HMAC (a few hundred nanoseconds of one core here) and no network call, so every CDN edge can check every protected request. A lookup in a central session store would add a network round trip to every request and make that store the next hot spot.
- **Compare tags in constant time:** `MessageDigest.isEqual` looks at every byte, so the time doesn't tell an attacker how many leading bytes they got right; `Arrays.equals` stops at the first difference.
- **A queue needs only a number:** `getAndIncrement` hands out 46.1–57.8 million numbers a second here, far beyond 20,000 joins a second; there is no need to keep an ordered list of people in memory, only `next_number`, `serving_up_to` and one small record per entry. A real queue structure (`synchronized` `ArrayDeque`, `ConcurrentLinkedQueue`) is 13 to 31 times slower here (by run) and holds every entry; it's not wrong, just not needed.
- **What the token must carry:** event id (a token for one sale doesn't open another), visitor id (bind it to a cookie or device so it can't be shared on social media), expiry, key id; and the site should allow one active session per token (a second device with the same token gets queued).
- **What this says for the design:** CPU is never the problem; the problems are the spike in connections, fairness, and the site's capacity, which is why the waiting room is static pages, two counters and signatures.

## 13. Failures
> **In one line:** decide up front whether a broken waiting room lets everyone in or nobody, and make every failure end with the site protected and people keeping their place.
>
> **Picture:** the guard's emergency card.

| Failure | Effect | What the design does |
|---|---|---|
| Queue service down | nobody can join or move | waiting pages stay up on the CDN; tokens already issued still work; fail closed during a sale (the site would collapse), fail open for normal traffic |
| Counter store lost | positions gone | counters persisted every second with the entries; rebuild `next_number` and `serving_up_to` from them; issued tokens carry their numbers |
| Site loses half its capacity | sessions fail | feedback admission stops admitting within a second (section 10); pause button for operators |
| Signing key leaked | anyone can mint access tokens | key ids in tokens, rotate keys, short expiry; old keys accepted only until their tokens expire |
| Access token shared on social media | thousands enter on one token | bind to a cookie or device, one active session per token, short expiry |
| Direct link to the site | queue skipped | every protected path checks the token at the edge, including APIs the page calls |
| Bots | entries flood the pre-queue | bot checks at join, one entry per verified identity, random pre-queue order |
| Clock skew between edge nodes | tokens expire early or late | expiry with a margin of a few seconds; times from the token issuer |
| Users refresh in panic | duplicate entries | the queue token in a cookie and one entry per user: a refresh returns the same place |

## 14. Java built-ins used today, explained
> **In one line:** what the programs use, and what each does inside.
>
> **Picture:** the tools on the guard's desk.

- **`Mac.getInstance("HmacSHA256")` and `init(new SecretKeySpec(key, "HmacSHA256"))`:** the JCA looks up a provider (SunJCE) that implements HMAC; `doFinal(body)` computes `SHA-256((key ⊕ opad) ‖ SHA-256((key ⊕ ipad) ‖ body))` and resets the object for the next use. A 44–50 byte body needs four SHA-256 blocks (two for the inner hash with the key block, two for the outer); on CPUs with SHA instructions HotSpot uses intrinsics for the compression function (as I know it). A `Mac` is not thread-safe, hence one per thread.
- **`ThreadLocal.withInitial(...)`:** each thread gets its own `Mac`, created on first use and stored in that thread's `ThreadLocalMap` (backend Day 92).
- **`MessageDigest.isEqual(a, b)`:** compares two byte arrays in time that depends only on the length, not on where they differ.
- **`ConcurrentHashMap.get`:** no lock: it reads the table with volatile semantics, finds the bin by the spread hash, and walks the node list or tree.
- **`AtomicLong.getAndIncrement()`:** one atomic fetch-and-add (`lock xadd` on x86), so every caller gets a different number with no retries.
- **`ArrayDeque` and `synchronized`:** a circular array that doubles when full; the lock makes every add take turns.
- **`ConcurrentLinkedQueue.offer`:** the Michael–Scott lock-free queue: a CAS on the last node's `next`, then a lazy update of `tail`; every add allocates a node.
- **`PriorityQueue<Ev>` with `comparingDouble(Ev::t).thenComparingLong(Ev::seq)`:** a binary heap of events; the sequence number breaks ties so the simulation is deterministic.
- **`record Ev(double t, long seq, int type, int u)`:** a final class with fields, constructor, accessors, `equals`, `hashCode`, `toString`.
- **`Collections.shuffle(list, new Random(seed))`:** Fisher–Yates from the end, swapping each element with a random earlier one; with a seeded `Random` the permutation is repeatable.
- **`CyclicBarrier` and `ExecutorService`:** a fixed pool of 8 threads that all wait at the barrier, so the timer starts when all of them do.

## 15. Common mistakes
> **In one line:** most waiting-room failures are either a door that can be walked around or a guard who can't see inside the shop.
>
> **Picture:** the rope line with a side gate left open.

1. **No waiting room, just autoscaling:** the spike arrives in seconds, scaling takes minutes, and databases don't scale that way (section 8).
2. **Not checking tokens on every protected path:** a direct link or the page's own API calls skip the queue.
3. **A fixed admission rate:** overloads on fluctuations and after failures (section 10).
4. **First come, first served at opening:** rewards bots and fast connections (section 9).
5. **Limits per IP instead of per identity:** bots have many IPs; mobile users share one.
6. **Reshuffling on refresh:** people refresh for a better place; fix the order once.
7. **No session time limit:** slots never come back.
8. **Holding slots for people who left:** use heartbeats and short admission tokens (section 11).
9. **Letting people wait for stock that is gone:** tell them early.
10. **Queue state in the protected site's database:** the spike that the room exists to stop hits that database.
11. **Comparing token signatures with `equals`:** leaks timing; use a constant-time compare.
12. **Tokens without event, visitor or expiry:** one token opens every sale, for everyone, forever.

## 16. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.
>
> **Picture:** the event manager's list.

- [ ] What is the site's capacity, how is it measured, and how fast does admission react to a drop?
- [ ] Are the waiting pages static and on the CDN, and is joining one counter increment plus one signature?
- [ ] Is every protected path, including APIs, checked at the edge for a valid token?
- [ ] What does the token carry (event, visitor, expiry, key id), and can it be shared or reused?
- [ ] How is the order decided at opening, and what stops bots and duplicate entries?
- [ ] What happens to people who leave: heartbeats, admission token expiry, session time limit?
- [ ] When are people told "sold out", and can they be told before their turn?
- [ ] How is the ETA computed and shown?
- [ ] Fail open or fail closed if the waiting room breaks?
- [ ] Can operators pause, change the rate, and let a list of people in?
- [ ] What happens on refresh, on a second device, and after a restart of the queue service?

## 17. Interview questions with answers
> **In one line:** short answers you can give out loud.
>
> **Picture:** the interviewer's favourite ten.

1. **Why not just autoscale?** The spike comes in seconds and scaling takes minutes; the database, payment provider and inventory don't scale at all on that timescale; and an overloaded site collapses (here 2,928 tickets sold in 3 hours instead of 10,000 in 20 minutes).
2. **How do you choose the admission rate?** Little's law: capacity ÷ session time (40,000 ÷ 300 s = 133 a second), but better, admit by live load: free session slots, error rate, latency.
3. **How do you stop people skipping the queue?** A signed access token with event, visitor and expiry, checked at the edge on every protected request; one active session per token.
4. **How do you make it fair?** Random order for everyone who joins before opening; arrival order after; one entry per verified identity; bot checks at join.
5. **How do you show a position and ETA cheaply?** Two counters: `next_number` and `serving_up_to`; position = my number − serving up to; ETA = position ÷ the recent admit rate.
6. **What if the site loses half its servers mid-sale?** Feedback admission stops letting people in until the active count is below the new capacity; a fixed rate would keep overloading it.
7. **What about people who close the tab?** Heartbeats remove them from the queue; admission tokens expire in a minute if unused; sessions have a time limit.
8. **How do you avoid people waiting for nothing?** End the queue when stock is gone; better, tell people whose expected place is beyond the stock.
9. **Where does the waiting room run?** On the CDN and a small service with its own in-memory counters, sharing nothing with the protected site.
10. **What if the waiting room itself fails?** Decide in advance: fail closed for a sale (or the site collapses), fail open for normal traffic; issued tokens keep working either way.

## 18. Scenario-based questions
> **In one line:** real situations and what to do.
>
> **Picture:** the incident board.

1. **At opening, the site's error rate jumps to 60% even with a queue.** The admission rate is above real capacity, or admission doesn't count people already inside; switch to feedback on errors and latency, pause, and lower capacity.
2. **People share a link that skips the queue.** Some protected path or API isn't checked; enforce the token at the edge for every protected path.
3. **Twitter is full of screenshots of position 1 for bots.** First come, first served or per-IP limits; move to a random pre-queue with one entry per verified phone and bot checks at join.
4. **The queue moves but the site is half empty.** Slots held by leavers or sessions without ends; add heartbeats, short admission tokens, session end calls and limits.
5. **People who waited an hour are told "sold out".** Tell them earlier from stock left and conversion; show the odds.
6. **One access token is used from 5,000 devices.** Bind it to the visitor's cookie and allow one active session per token.
7. **The ETA says 5 minutes for 40 minutes.** It uses the configured rate, not the real one; compute it from the recent admit rate and show a range.
8. **The queue service restarts and everyone's place is lost.** Persist the counters and entries; queue tokens carry the number so a restarted service can honour them.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.

- **Practice:** [Day 90 practice problems](day-90-practice-problems.md): estimates A1–A3, design questions B1–B3 with model answers, and Java problems C1–C6 (admission by free slots, position and ETA with heartbeats, signed tokens, the pre-queue order, stopping admissions before the stock runs out, AIMD admission), checked against Python with planted bugs.
- **Quick revision:**
  - Crowd ÷ capacity: here 18.8 times; overloaded sites collapse, they don't just slow down.
  - Admission rate = capacity ÷ session time; better, admit by live load.
  - Static waiting page on the CDN; two counters; position = my number − serving up to.
  - Random order for the pre-queue, arrival order after, one entry per verified identity.
  - Signed access token (event, visitor, expiry, key id), checked at the edge on every protected request.
  - Heartbeats, short admission tokens, session time limits; tell people "sold out" early.
  - Here: no room 2,928 of 10,000 sold in 3 hours, room 10,000 in 20.2 minutes; bots 5,000 → 1,398 → 69; fixed rate 24,954 broken sessions, feedback 1,768; HMAC verify 17.8–25.6 million a second on 8 threads.
