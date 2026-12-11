# System Design Day 87: Nearby Friends, Live Location Sharing, like Facebook's Nearby Friends, Snap Map, Find My or Life360 (10 million people online sending their location every 30 seconds, 333,000 updates a second fanned out to about 13 million friend checks a second, and only the friends within 5 km told; in a seeded city, pushing every update to every online friend sent 9.7 messages of which 19% were useful, filtering on the server sent 1.8, and "geo channels" sent 821.5, 0.2% useful; a 250 m hysteresis band cut changes at the edge of the radius from 4.09 to 0.88 a pair-hour)

**Goal:**
- Design live location sharing among friends: phones **sending** their location, a **location cache** of the latest position, **fan-out** of each update to the friends who care, **deciding who is nearby** without flicker, **WebSocket** connections to millions of phones, and the **pub/sub** layer between servers.
- Know the trade-offs: pushing to friends against subscribing to map cells; filtering on the phone against on the server; fixed intervals against "send when moved"; one threshold against hysteresis; hash mod N against a hash ring; exact great-circle distance against cheap approximations.
- Ready for: "Design Facebook Nearby Friends", "Design Find My Friends / Life360", "How do you fan out location updates?", "How is this different from Yelp-style proximity search?", "How do you keep millions of WebSocket connections?", "How do you stop friends flickering in and out?".

**How this was verified, honestly:**
- All three programs ran on JDK 21 (21.0.13.1) on Linux on 7 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. No real user, friend list or location was involved: user counts, friend counts, movement and GPS noise are assumptions fed to arithmetic or to seeded simulations. What I say about real products (Facebook Nearby Friends, Snap Map, Apple Find My, Life360, Redis pub/sub, the "System Design Interview Volume 2" chapter on nearby friends) is as I know it.
- `NearbyEstimates` and `NearbySim` print the same output every run: the same md5 on 6 runs (`2b6e97e9` and `72829648`), and the pasted outputs are a 7th.
- `NearbyBench` times three distance checks; its times are ranges over 7 runs (6 before the build plus the one pasted), and every run counts how often the cheaper checks give a different answer from the exact one (the counts are the same every run). One of the 6 earlier runs (t3) was about 1.5 times slower for all three checks, most likely other work on the shared box; it is included in the ranges.
- **The simulations (`NearbySim`):**
  - **A, who receives one update:** 100,000 users in a 60 km square city, 70% around 20 neighbourhood centres (spread 3 km), 30% anywhere; 5,000,000 friendships, half with someone from the same neighbourhood, with Pareto popularity so a few users reach the 5,000-friend limit; 10% online. For each online user's update, it counts online friends, online friends within 5 km, and everyone online in the 3 × 3 cells of 5 km around them.
  - **B, flapping at the radius:** 2,000 pairs starting 4.5–5.5 km apart; each person is still or walks at 1.4 m/s, turning now and then; both send a position every 30 s for an hour with GPS noise of 30 m per axis. Four rules decide "nearby" from the same positions.
  - **C, when to send:** 3,000 users for an hour (60% still, 30% walking, 10% driving at 12 m/s), a GPS fix every 5 s with 15 m noise; five sending rules; the error is the distance between where friends think the user is (the last position sent) and where they really are, at every fix.
  - **D, pub/sub placement:** 1,000,000 channels on 100 servers, then 101: hash mod N against a hash ring with 1 or 100 points a server.
- **What I changed after a run:** part B first reported "near but more than 5.5 km away" and "away but within 4.75 km"; both were 0.00% for every rule, which said nothing, so the second column is now "differs from the true 5 km answer" (the first stays: it shows hysteresis never kept a friend "near" past 5.5 km). In `NearbyBench` I fixed the description of the pairs (up to about 11 km apart, not 15) and printed the equirectangular error with 4 decimals instead of `0.000`.
- **What the runs showed:**
  - **Sizing:** 333,333 updates a second; 13.3 million friend checks or pub/sub messages a second; 100 WebSocket servers (200 with headroom); the latest locations fit in 1 GB; pub/sub needs about 134 cores and 12.8 GB of subscriptions; history, if kept, is 864 GB a day.
  - **Fan-out (A):** an update had 98.7 friends, 9.7 online, 1.83 online and within 5 km. Push to every online friend: 9.7 messages, 19.0% useful; filter on the server against the location cache: 1.8 messages plus 9.7 cache reads; geo channels: 821.5 messages (up to 1,539), 0.2% useful.
  - **Flapping (B):** the true distance crossed 5 km 1.10 times a pair-hour; measured with noise and one threshold: 4.09 changes, 377 pairs changing 6 or more times; with a band (enter at 5.0 km, leave at 5.25 km): 0.88 changes, 1 such pair, at the cost of differing from the exact 5 km answer on 7.50% of updates instead of 2.32%.
  - **Sending (C):** every 30 s: 120 updates an hour, mean error 35 m, p99 295 m; "moved 100 m since the last one sent, or 5 minutes": 54.1 an hour (12 for people sitting still, 331 for drivers), mean error 29 m, p99 98 m; comparing with the previous fix instead of the last one sent (a bug): 14 an hour but a p99 error of 2,137 m.
  - **Placement (D):** mod N moved 99.0% of channels when one server was added; a ring moved 1.5% (1 point) or 1.0% (100 points); load was 4.41 times the mean on the busiest server with 1 point, 1.28 with 100.
  - **Timed:** haversine 63–96 ns a pair, equirectangular 11.2–19.8 ns (the same answers on all 1,000,000 pairs), squared planar metres 1.7–4.1 ns (99 different answers, all within 4.67 m of the edge).
- It builds on Day 12 (chat and WebSockets), Day 13 (fan-out), Day 16 (ride sharing and live locations), Day 24 (consistent hashing), Day 25 (proximity search and geohash), Day 35 (the social graph) and Day 39 (live fan-out to many viewers).

---

## 1. The problem
> **In one line:** tell each person, live, which of their friends are within a few kilometres, without telling them about strangers, without draining phones, and without the list flickering.
>
> **Picture:** a city full of friends carrying radios. Each one says "I'm here" every half minute; a switchboard repeats it only to that person's friends who are listening, and each listener's radio beeps only if the speaker is close.

- **What users do:** turn on location sharing (opt in), see a list or a map of friends nearby with their distance and how long ago they were seen ("Asha, 1.2 km, 2 min ago"), get a notification when a close friend arrives nearby, pause or turn sharing off, choose who can see them.
- **What the system stores:** the latest location of each sharing user (short-lived), optionally a location history, friendships and privacy settings, which server each phone is connected to.
- **How it differs from proximity search (Day 25):** there, the places (restaurants) barely move and anyone can search for them; here, **both ends move** all the time and **only friends** may see each other, so the natural index is the friend list, not the map.
- **What makes it hard:** a steady flood of writes (333,000 a second) whose value expires in minutes; each write fans out to tens of friends; millions of long-lived connections; GPS noise; battery and mobile data; and strict privacy (a location sent to the wrong person is a real harm).
- **Out of scope today:** maps and routing (Day 31), ride matching (Day 16), ads based on location.

## 2. Key definitions
> **In one line:** location update, location cache, TTL, fan-out, WebSocket server, pub/sub channel, subscriber, radius, hysteresis, geohash and cell, haversine, staleness, opt-in.
>
> **Picture:** the words in the switchboard operator's handbook.

- **Location update:** `(userId, lat, lon, accuracy, timestamp)` sent by the phone.
- **Location cache:** a key-value store (Redis, as is usual) holding each user's latest update with a **TTL** (time to live) of a few minutes, so users who stop sending disappear on their own.
- **Fan-out:** delivering one update to each friend who should get it.
- **WebSocket server:** keeps a long-lived two-way connection to each online phone; it receives updates and pushes friends' updates down. Stateful: a phone is connected to exactly one.
- **Pub/sub channel:** a named topic; publishers send to it and every **subscriber** receives each message. Here, one channel per user: a user's WebSocket server publishes their updates to `loc:<userId>`, and the servers of their online friends subscribe.
- **Radius:** the "nearby" distance (5 km here; often a user setting).
- **Hysteresis:** two thresholds, a closer one to become nearby (5.0 km) and a farther one to stop (5.25 km), so noise around the edge doesn't flip the answer.
- **Geohash and cells:** a way to cut the map into a grid of named squares (Day 25); a cell id is a prefix-able string or a pair of integers.
- **Haversine:** the great-circle distance between two latitude-longitude points on a sphere; **equirectangular:** a flat approximation that is accurate over short distances.
- **Staleness:** how old, or how far off, the position a friend sees is.
- **Opt-in and audience:** the user chooses to share and with whom; the default is off.

## 3. Step 1: requirements
> **In one line:** live, friends only, within a radius, tolerant of seconds of delay and tens of metres of error; private by design; cheap on battery.
>
> **Picture:** the switchboard's contract.

- **Functional:**
  - Show online friends within a radius (default 5 km) with distance and last-seen time, updated live.
  - Notify when a chosen friend comes nearby (once, not every time the edge is crossed).
  - Share only with friends the user picked; stop at once when paused.
  - Optional: location history for the user themselves.
- **Non-functional:**
  - **Freshness:** a friend's position at most about 30–60 s old while both are online; a few seconds of delivery delay is fine.
  - **Accuracy:** tens of metres; distances shown rounded ("about 1 km").
  - **Scale:** 100 million daily users, 10 million online at the peak.
  - **Availability over consistency:** a missed update is replaced by the next one 30 s later; nothing needs a transaction.
  - **Privacy:** never deliver to a non-friend or after sharing was turned off; locations are short-lived by default.
  - **Battery and data:** few uploads, especially when the user isn't moving.

## 4. Step 2: estimates
> **In one line:** online users divided by the update interval give the write rate; times online friends gives the fan-out; the latest locations are small, the message rate is the real cost.
>
> **Picture:** the switchboard's shift plan.

```java
public class NearbyEstimates {                                                  // Day 87: sizing nearby friends (every input is an assumption written here)
    public static void main(String[] a) {
        double users = 1e9, dau = users * 0.10, conc = dau * 0.10, every = 30, ups = conc / every;
        System.out.println("Assumptions: 1,000,000,000 users, 10% use nearby friends daily, 10% of those online at the peak; a location update every 30 s;");
        System.out.println("             400 friends on average, 10% of friends online; a nearby radius of 5 km; 100,000 WebSocket connections a server");
        System.out.printf("daily users %,.0f; online at the peak %,.0f; location updates %,.0f a second%n", dau, conc, ups);
        double online = 400 * 0.10, fan = ups * online;
        System.out.printf("fan-out: %.0f online friends an update -> %,.0f friend checks (or pub/sub messages) a second%n", online, fan);
        System.out.printf("WebSocket servers: %,.0f connections / 100,000 = %,.0f, %,.0f with 2x headroom%n", conc, conc / 1e5, conc / 1e5 * 2);
        double cacheB = 100;
        System.out.printf("location cache: %,.0f users x %.0f B (id, lat, lon, time, key overhead) = %,.1f GB; writes %,.0f a second%n", conc, cacheB, conc * cacheB / 1e9, ups);
        double subs = conc * online, subB = 32;
        System.out.printf("pub/sub: one channel per online user (%,.0f channels), %,.0f subscriptions x %.0f B = %,.1f GB%n", conc, subs, subB, subs * subB / 1e9);
        double perCore = 100_000;
        System.out.printf("pub/sub CPU: %,.0f messages a second / %,.0f per core = %,.0f cores%n", fan, perCore, Math.ceil(fan / perCore));
        double msgB = 100;
        System.out.printf("bandwidth from pub/sub to WebSocket servers: %,.0f x %.0f B = %,.2f GB/s (%,.1f Gbit/s)%n", fan, msgB, fan * msgB / 1e9, fan * msgB * 8 / 1e9);
        double rowB = 30, day = ups * 86_400;
        System.out.printf("location history (user, time, lat, lon = %.0f B a row): %,.1f billion rows, %,.0f GB a day, %,.0f TB for 30 days%n", rowB, day / 1e9, day * rowB / 1e9, day * rowB * 30 / 1e12);
        double nearbyShare = 0.05, pushes = fan * nearbyShare;
        System.out.printf("pushes that reach a phone if 5%% of online friends are within 5 km: %,.0f a second (%.1f an update)%n", pushes, online * nearbyShare);
        System.out.println("phone battery and data, one user online for an hour:");
        for (int s : new int[]{5, 30, 120}) System.out.printf("  update every %3d s: %,5d uploads an hour, %,7.0f KB up at 200 B each with headers%n", s, 3600 / s, 3600.0 / s * 200 / 1000);
    }
}
```

Real output (JDK 21):

```text
Assumptions: 1,000,000,000 users, 10% use nearby friends daily, 10% of those online at the peak; a location update every 30 s;
             400 friends on average, 10% of friends online; a nearby radius of 5 km; 100,000 WebSocket connections a server
daily users 100,000,000; online at the peak 10,000,000; location updates 333,333 a second
fan-out: 40 online friends an update -> 13,333,333 friend checks (or pub/sub messages) a second
WebSocket servers: 10,000,000 connections / 100,000 = 100, 200 with 2x headroom
location cache: 10,000,000 users x 100 B (id, lat, lon, time, key overhead) = 1.0 GB; writes 333,333 a second
pub/sub: one channel per online user (10,000,000 channels), 400,000,000 subscriptions x 32 B = 12.8 GB
pub/sub CPU: 13,333,333 messages a second / 100,000 per core = 134 cores
bandwidth from pub/sub to WebSocket servers: 13,333,333 x 100 B = 1.33 GB/s (10.7 Gbit/s)
location history (user, time, lat, lon = 30 B a row): 28.8 billion rows, 864 GB a day, 26 TB for 30 days
pushes that reach a phone if 5% of online friends are within 5 km: 666,667 a second (2.0 an update)
phone battery and data, one user online for an hour:
  update every   5 s:   720 uploads an hour,     144 KB up at 200 B each with headers
  update every  30 s:   120 uploads an hour,      24 KB up at 200 B each with headers
  update every 120 s:    30 uploads an hour,       6 KB up at 200 B each with headers
```

- **Writes are steady and disposable:** 333,333 updates a second, each worth something for a minute or two. Storing the latest position is 1 GB; keeping every update is 864 GB a day, so history is an optional, separate pipeline (batched to a log and a columnar store), never on the hot path.
- **Fan-out is the real load:** 40 online friends an update turn 333,000 writes into 13.3 million deliveries a second. That's what sizes the pub/sub layer (about 134 cores at an assumed 100,000 messages a core a second) and the 10.7 Gbit/s between pub/sub and WebSocket servers.
- **Connections are memory, not CPU:** 10 million open WebSockets at an assumed 100,000 per server is 100 servers; each idle connection is a socket plus buffers (tens of kilobytes), which is why 100,000 a server is a reasonable round number and not a law.
- **Only about 2 pushes an update reach a phone** when 5% of online friends are within the radius: the server should do the filtering, not the phone (section 8).
- **The phone pays per upload:** every 5 s is 720 uploads an hour; every 30 s is 120; a phone that isn't moving should send far fewer (section 10).

## 5. Step 3: the API
> **In one line:** one WebSocket per phone for updates in both directions, plus small REST calls for settings.
>
> **Picture:** the radio channel and the paperwork desk.

- **WebSocket `wss://rt.example.com/v1/live`** (authenticated with the session token at connect):
  - Phone → server: `{"t": "loc", "lat": 12.9716, "lon": 77.5946, "acc": 12, "ts": 1765112400}`; `{"t": "pause"}`; heartbeats every 30–60 s to keep the connection and NAT mappings open.
  - Server → phone: `{"t": "friend", "id": "u42", "dist_m": 1200, "ts": 1765112395}`, `{"t": "gone", "id": "u42"}` (left the radius, paused or went offline), and on connect a **snapshot** of friends currently nearby.
- **REST:**
  - `PUT /v1/sharing {enabled, audience: all | list, friendIds[], radiusM}`; `GET /v1/sharing`.
  - `GET /v1/nearby` returns the same snapshot for clients that can't hold a WebSocket (polling every 30–60 s).
  - `GET /v1/history?from&to` for the user's own history, if enabled.
- **Internal:** `publish(loc:<userId>, update)`; `subscribe(loc:<friendId>)` and `unsubscribe` by WebSocket servers; `GET/SET loc:<userId>` with TTL in the location cache.

## 6. Step 4: the data model
> **In one line:** a latest-location key per user with a TTL, friendships and settings in the social graph, a connection registry, and an optional append-only history.
>
> **Picture:** the switchboard's wall of lights, its address book, and a tape recorder in the back room.

- **Location cache** (Redis cluster, sharded by user id): `loc:<userId> → {lat, lon, acc, ts}` with TTL 10 minutes, overwritten on every update. Size: 10 million × about 100 bytes = 1 GB, but replicated and spread across shards for the write rate.
- **Social graph** (Day 35): `friends(user_id, friend_id)`, read once when a user connects and cached on their WebSocket server; **sharing settings** `(user_id, enabled, audience, radius, paused_until)`.
- **Connection registry** (optional): `conn:<userId> → serverId` with a TTL refreshed by heartbeats; needed only for direct server-to-server routing, not with channel pub/sub.
- **Location history** (optional): `(user_id, ts) → lat, lon` appended through a log (Kafka) into a columnar or wide-column store; partitioned by user and day, kept per the user's choice, deleted on request.
- **Nothing here needs joins or transactions:** each write replaces one key; staleness is fixed by the next update.

## 7. Step 5: the high-level design
> **In one line:** phones keep a WebSocket to a stateless-ish server; each update is written to the location cache and published on the user's channel; the servers of online friends receive it, compute the distance to their own user, and push only if near.
>
> **Picture:** each radio talks to its nearest switchboard; switchboards are connected by a party line organised by speaker; each operator listens only to the speakers their own callers are friends with.

```text
 phone A ──wss──► [LB] ──► WebSocket server 3 ──► location cache: SET loc:A (TTL 10 min)
                                  │         └────► history log (optional, async)
                                  └── PUBLISH loc:A ──► [pub/sub shard = ring(hash("loc:A"))]
                                                              │
                     WebSocket server 7 (B's server) ◄────────┘  (subscribed to loc:A because B is A's online friend)
                       └─ distance(A's update, B's latest position) <= B's radius?  yes -> push to phone B
```

1. **Connect:** phone B opens a WebSocket (through a load balancer that supports long connections). Server 7 loads B's friend list and settings, subscribes to `loc:<f>` for each friend `f`, reads the friends' latest positions from the cache (one multi-get) and sends B a snapshot of those within the radius.
2. **Update:** phone A sends its location to server 3; server 3 checks A is sharing, writes `loc:A` with a TTL, appends to the history log if enabled, and publishes on `loc:A`.
3. **Fan-out:** the pub/sub shard delivers the message to every server subscribed to `loc:A`, that is, the servers holding A's online friends. Each server, for each local subscriber B, checks that B is still allowed to see A, computes the distance to B's latest position (which it holds in memory for its own users) and pushes to B only if within B's radius (with hysteresis, section 9).
4. **Disconnect:** server 7 unsubscribes from B's friends' channels (or keeps the subscription if another local user still needs it); B's cache key expires by itself.
5. **Turning sharing off:** server 3 publishes a `gone` event on `loc:A` and deletes `loc:A`; receivers remove A from their users' lists at once.

- **Why a channel per user and not per cell:** delivery follows friendships, so a message goes only to servers with an interested friend (section 8). Channels per cell suit "show everyone near me" features (Snap Map's public heat map, as I know it) where strangers are the point.
- **Why not query the cache instead of pub/sub:** a pull design (each server reads all friends' keys every 30 s) costs the same 13 million reads a second and adds up to 30 s of delay; pub/sub delivers within milliseconds and only on change.

## 8. Deep dive: who receives an update
> **In one line:** send each update only to online friends, and let the receiving server, which knows where its own user is, drop the ones that aren't near; channels by map cell flood strangers.
>
> **Picture:** a speaker on the party line is heard only by operators with a caller who is a friend; each operator glances at a map before ringing the caller.

```java
import java.util.*;

public class NearbySim {                                                        // Day 87: seeded simulations for nearby friends (no real users or locations)
    static final double R = 5_000;                                              // nearby radius, metres

    public static void main(String[] a) { partA(); partB(); partC(); partD(); }

    // A. Who receives a location update? A city of 100,000 users, a friend graph, 10% online.
    static void partA() {
        Random r = new Random(87); int n = 100_000, clusters = 20; double side = 60_000;
        double[] cx = new double[clusters], cy = new double[clusters];
        for (int c = 0; c < clusters; c++) { cx[c] = 5_000 + r.nextDouble() * (side - 10_000); cy[c] = 5_000 + r.nextDouble() * (side - 10_000); }
        double[] x = new double[n], y = new double[n]; int[] cl = new int[n]; List<List<Integer>> members = new ArrayList<>();
        for (int c = 0; c < clusters; c++) members.add(new ArrayList<>());
        for (int i = 0; i < n; i++) {
            if (r.nextDouble() < 0.7) { int c = r.nextInt(clusters); cl[i] = c; x[i] = cx[c] + r.nextGaussian() * 3_000; y[i] = cy[c] + r.nextGaussian() * 3_000; members.get(c).add(i); }
            else { cl[i] = -1; x[i] = r.nextDouble() * side; y[i] = r.nextDouble() * side; }
        }
        double[] w = new double[n]; double wsum = 0;                            // popularity: Pareto weights, so a few users have many friends
        for (int i = 0; i < n; i++) { w[i] = Math.pow(1 - r.nextDouble(), -1 / 1.5); wsum += w[i]; }
        double[] cum = new double[n]; double acc = 0; for (int i = 0; i < n; i++) { acc += w[i] / wsum; cum[i] = acc; }
        long edges = n * 100L / 2; Set<Long> seen = new HashSet<>(); int[] deg = new int[n]; int[][] adj; int[] eu = new int[(int) edges], ev = new int[(int) edges]; int m = 0;
        while (m < edges) {
            int u = Arrays.binarySearch(cum, r.nextDouble()); if (u < 0) u = -u - 1; if (u >= n) u = n - 1;
            int v = (cl[u] >= 0 && r.nextDouble() < 0.5) ? members.get(cl[u]).get(r.nextInt(members.get(cl[u]).size())) : r.nextInt(n);   // half the friends from the same area
            if (u == v || deg[u] >= 5_000 || deg[v] >= 5_000) continue;         // a friend limit of 5,000
            long key = (long) Math.min(u, v) * n + Math.max(u, v); if (!seen.add(key)) continue;
            eu[m] = u; ev[m] = v; deg[u]++; deg[v]++; m++;
        }
        adj = new int[n][]; for (int i = 0; i < n; i++) adj[i] = new int[deg[i]]; int[] fill = new int[n];
        for (int k = 0; k < m; k++) { adj[eu[k]][fill[eu[k]]++] = ev[k]; adj[ev[k]][fill[ev[k]]++] = eu[k]; }
        boolean[] on = new boolean[n]; int onCount = 0; for (int i = 0; i < n; i++) if (r.nextDouble() < 0.10) { on[i] = true; onCount++; }
        int g = (int) Math.ceil(side / R); int[][] cell = new int[g][g];
        for (int i = 0; i < n; i++) if (on[i]) cell[cid(x[i], g)][cid(y[i], g)]++;
        int maxDeg = 0; for (int d : deg) maxDeg = Math.max(maxDeg, d);
        long friends = 0, onF = 0, near = 0, geo = 0, geoFriendsNear = 0; int maxOnF = 0, maxGeo = 0; long[] onFList = new long[onCount]; int k = 0;
        for (int i = 0; i < n; i++) {
            if (!on[i]) continue;
            int of = 0, nf = 0;
            for (int f : adj[i]) if (on[f]) { of++; if (dist(x, y, i, f) <= R) nf++; }
            friends += adj[i].length; onF += of; near += nf; maxOnF = Math.max(maxOnF, of); onFList[k++] = of;
            int gx = cid(x[i], g), gy = cid(y[i], g), sum = -1;                   // geo channels: everyone online in the 3 x 3 cells, minus yourself
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) { int ax = gx + dx, ay = gy + dy; if (ax >= 0 && ay >= 0 && ax < g && ay < g) sum += cell[ax][ay]; }
            geo += sum; maxGeo = Math.max(maxGeo, sum); geoFriendsNear += nf;
        }
        Arrays.sort(onFList);
        System.out.println("A. Who receives one location update (100,000 users in a 60 km city, 70% in 20 neighbourhoods; " + String.format("%,d", m) + " friendships, half local;");
        System.out.printf("   %,d online (10%%); friends a user: mean %.1f, max %,d; radius 5 km)%n", onCount, 2.0 * m / n, maxDeg);
        double u = onCount;
        System.out.printf("   per update: friends %.1f, online friends %.1f (p99 %d, max %d), online friends within 5 km %.2f (%.1f%% of online friends)%n",
                friends / u, onF / u, onFList[(int) (0.99 * (onCount - 1))], maxOnF, near / u, 100.0 * near / onF);
        System.out.printf("   %-52s %10s %14s%n", "strategy", "messages", "useful share");
        System.out.printf("   %-52s %10.1f %13.1f%%%n", "1. push to every online friend, the phone filters", onF / u, 100.0 * near / onF);
        System.out.printf("   %-52s %10.1f %13.1f%%   (+ %.1f cache reads)%n", "2. the server filters with the location cache", near / u, 100.0, onF / u);
        System.out.printf("   %-52s %10.1f %13.1f%%   (max %,d)%n", "3. geo channels: everyone online in 3x3 cells of 5 km", geo / u, 100.0 * geoFriendsNear / geo, maxGeo);
        System.out.printf("   one 30-second round of all %,d online users: %,d / %,d / %,d messages%n", onCount, onF, near, geo);
    }
    static int cid(double v, int g) { return Math.min(g - 1, Math.max(0, (int) (v / R))); }
    static double dist(double[] x, double[] y, int i, int j) { return Math.hypot(x[i] - x[j], y[i] - y[j]); }

    // B. Flapping at the edge of the radius: 2,000 pairs that start 4.5-5.5 km apart, one hour, an update every 30 s, GPS noise 30 m.
    static void partB() {
        Random r = new Random(8702); int pairs = 2_000, steps = 120; double noise = 30;
        String[] names = {"true distance, no noise, plain 5 km", "measured, plain 5 km", "measured, enter 5.0 km, leave 5.25 km", "measured, hysteresis + leave after 2 updates"};
        long[] notes = new long[4], wrong = new long[4], badNear = new long[4]; long obs = 0; int[] flappers = new int[4];
        for (int p = 0; p < pairs; p++) {
            double[] px = new double[2], py = new double[2], sp = new double[2], hd = new double[2];
            double d0 = 4_500 + r.nextDouble() * 1_000, ang = r.nextDouble() * 2 * Math.PI;
            px[1] = d0 * Math.cos(ang); py[1] = d0 * Math.sin(ang);
            for (int j = 0; j < 2; j++) { sp[j] = r.nextDouble() < 0.5 ? 0 : 1.4; hd[j] = r.nextDouble() * 2 * Math.PI; }
            boolean[] st = new boolean[4]; int[] far = new int[4]; int[] cnt = new int[4]; boolean first = true;
            for (int s = 0; s < steps; s++) {
                if (s > 0) for (int j = 0; j < 2; j++) {
                    if (r.nextDouble() < 0.1) hd[j] = r.nextDouble() * 2 * Math.PI;
                    px[j] += sp[j] * 30 * Math.cos(hd[j]); py[j] += sp[j] * 30 * Math.sin(hd[j]);
                }
                double tru = Math.hypot(px[0] - px[1], py[0] - py[1]);
                double mx0 = px[0] + r.nextGaussian() * noise, my0 = py[0] + r.nextGaussian() * noise, mx1 = px[1] + r.nextGaussian() * noise, my1 = py[1] + r.nextGaussian() * noise;
                double me = Math.hypot(mx0 - mx1, my0 - my1);
                boolean[] nx = new boolean[4];
                nx[0] = tru <= R; nx[1] = me <= R;
                nx[2] = st[2] ? me <= 5_250 : me <= R;
                if (st[3]) { far[3] = me > 5_250 ? far[3] + 1 : 0; nx[3] = far[3] < 2; } else { nx[3] = me <= R; far[3] = 0; }
                for (int q = 0; q < 4; q++) {
                    if (!first && nx[q] != st[q]) { notes[q]++; cnt[q]++; }
                    st[q] = nx[q];
                    if (st[q] != (tru <= R)) wrong[q]++;                              // differs from the true 5 km answer
                    if (st[q] && tru > 5_500) badNear[q]++;
                }
                obs++; first = false;
            }
            for (int q = 0; q < 4; q++) if (cnt[q] >= 6) flappers[q]++;
        }
        System.out.println("B. Flapping at the radius (2,000 pairs starting 4.5-5.5 km apart, half of people still, half walking 1.4 m/s; an update every 30 s for an hour; GPS noise 30 m per axis)");
        System.out.printf("   %-46s %14s %16s %18s %18s%n", "rule", "changes/pair-h", "pairs with >= 6", "differs from 5 km", "near but > 5.5 km");
        for (int q = 0; q < 4; q++) System.out.printf("   %-46s %14.2f %16s %17.2f%% %17.2f%%%n", names[q], (double) notes[q] / pairs, String.format("%,d", flappers[q]), 100.0 * wrong[q] / obs, 100.0 * badNear[q] / obs);
    }

    // C. When should a phone send its location? 3,000 users for an hour, GPS fix every 5 s.
    static void partC() {
        Random r = new Random(8703); int users = 3_000, fixes = 720;
        String[] names = {"every 30 s", "every 5 s", "moved >= 100 m since last sent, or 5 min", "moved >= 250 m since last sent, or 5 min", "moved >= 100 m since the previous fix (bug)"};
        int P = names.length; long[][] sends = new long[P][3]; int[] typeN = new int[3]; List<List<Double>> errs = new ArrayList<>(); double[] errSum = new double[P]; long errN = 0;
        for (int q = 0; q < P; q++) errs.add(new ArrayList<>());
        for (int u = 0; u < users; u++) {
            double t0 = r.nextDouble(); int type = t0 < 0.6 ? 0 : (t0 < 0.9 ? 1 : 2); typeN[type]++;   // still, walking, driving
            double speed = type == 0 ? 0 : (type == 1 ? 1.4 : 12), hd = r.nextDouble() * 2 * Math.PI, x = 0, y = 0, jit = 15;
            double[] sx = new double[P], sy = new double[P], lx = new double[P], ly = new double[P]; int[] lastT = new int[P];
            for (int f = 0; f < fixes; f++) {
                if (f > 0) { if (r.nextDouble() < 0.02) hd = r.nextDouble() * 2 * Math.PI; x += speed * 5 * Math.cos(hd); y += speed * 5 * Math.sin(hd); }
                double gx = x + r.nextGaussian() * jit, gy = y + r.nextGaussian() * jit;   // what the phone's GPS says
                for (int q = 0; q < P; q++) {
                    boolean send;
                    if (f == 0) send = true;
                    else if (q == 0) send = f % 6 == 0;
                    else if (q == 1) send = true;
                    else if (q == 4) send = Math.hypot(gx - lx[q], gy - ly[q]) >= 100 || f - lastT[q] >= 60;
                    else send = Math.hypot(gx - sx[q], gy - sy[q]) >= (q == 2 ? 100 : 250) || f - lastT[q] >= 60;
                    if (send) { sx[q] = gx; sy[q] = gy; lastT[q] = f; sends[q][type]++; }
                    lx[q] = gx; ly[q] = gy;
                    double e = Math.hypot(x - sx[q], y - sy[q]); errs.get(q).add(e); errSum[q] += e;   // what friends see against the truth
                }
                errN++;
            }
        }
        System.out.println("C. When a phone sends its location (3,000 users for an hour: 60% still, 30% walking 1.4 m/s, 10% driving 12 m/s; a GPS fix every 5 s with 15 m noise)");
        System.out.printf("   %-46s %8s %8s %8s %8s %12s %10s %10s%n", "rule", "all/h", "still", "walking", "driving", "mean error", "p99", "max");
        for (int q = 0; q < P; q++) {
            List<Double> e = errs.get(q); Collections.sort(e); long tot = sends[q][0] + sends[q][1] + sends[q][2];
            System.out.printf("   %-46s %8.1f %8.1f %8.1f %8.1f %10.0f m %8.0f m %8.0f m%n", names[q], (double) tot / users, (double) sends[q][0] / typeN[0], (double) sends[q][1] / typeN[1], (double) sends[q][2] / typeN[2],
                    errSum[q] / errN, e.get((int) (0.99 * (e.size() - 1))), e.get(e.size() - 1));
        }
    }

    // D. Spreading 1,000,000 user channels over pub/sub servers, then adding one server.
    static void partD() {
        int ch = 1_000_000;
        System.out.println("D. Pub/sub channels on servers (1,000,000 channels; 100 servers, then 101)");
        System.out.printf("   %-34s %14s %14s%n", "placement", "max/mean load", "moved on +1");
        for (int vn : new int[]{0, 1, 100}) {
            int[] a = new int[ch], b = new int[ch];
            if (vn == 0) { for (int i = 0; i < ch; i++) { long h = mix(i); a[i] = (int) Long.remainderUnsigned(h, 100); b[i] = (int) Long.remainderUnsigned(h, 101); } }
            else { TreeMap<Long, Integer> ra = ring(100, vn), rb = ring(101, vn); for (int i = 0; i < ch; i++) { long h = mix(i); a[i] = look(ra, h); b[i] = look(rb, h); } }
            int[] load = new int[100]; int moved = 0; for (int i = 0; i < ch; i++) { load[a[i]]++; if (a[i] != b[i]) moved++; }
            int mx = 0; for (int l : load) mx = Math.max(mx, l);
            System.out.printf("   %-34s %14.2f %13.1f%%%n", vn == 0 ? "hash mod N" : "hash ring, " + vn + " point" + (vn > 1 ? "s" : "") + " a server", mx / (ch / 100.0), 100.0 * moved / ch);
        }
        System.out.printf("   ideal when adding 1 server to 100: %.1f%% moved%n", 100.0 / 101);
    }
    static long mix(long z) { z += 0x9E3779B97F4A7C15L; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static TreeMap<Long, Integer> ring(int servers, int vn) { TreeMap<Long, Integer> t = new TreeMap<>(); for (int s = 0; s < servers; s++) for (int v = 0; v < vn; v++) t.put(mix(1_000_000_000L + s * 1_000L + v), s); return t; }
    static int look(TreeMap<Long, Integer> t, long h) { Map.Entry<Long, Integer> e = t.ceilingEntry(h); return (e == null ? t.firstEntry() : e).getValue(); }
}
```

Real output (JDK 21):

```text
A. Who receives one location update (100,000 users in a 60 km city, 70% in 20 neighbourhoods; 5,000,000 friendships, half local;
   9,907 online (10%); friends a user: mean 100.0, max 5,000; radius 5 km)
   per update: friends 98.7, online friends 9.7 (p99 45, max 465), online friends within 5 km 1.83 (19.0% of online friends)
   strategy                                               messages   useful share
   1. push to every online friend, the phone filters           9.7          19.0%
   2. the server filters with the location cache               1.8         100.0%   (+ 9.7 cache reads)
   3. geo channels: everyone online in 3x3 cells of 5 km      821.5           0.2%   (max 1,539)
   one 30-second round of all 9,907 online users: 95,880 / 18,170 / 8,138,268 messages
B. Flapping at the radius (2,000 pairs starting 4.5-5.5 km apart, half of people still, half walking 1.4 m/s; an update every 30 s for an hour; GPS noise 30 m per axis)
   rule                                           changes/pair-h  pairs with >= 6  differs from 5 km  near but > 5.5 km
   true distance, no noise, plain 5 km                      1.10               19              0.00%              0.00%
   measured, plain 5 km                                     4.09              377              2.32%              0.00%
   measured, enter 5.0 km, leave 5.25 km                    0.88                1              7.50%              0.00%
   measured, hysteresis + leave after 2 updates             0.85                0              8.32%              0.00%
C. When a phone sends its location (3,000 users for an hour: 60% still, 30% walking 1.4 m/s, 10% driving 12 m/s; a GPS fix every 5 s with 15 m noise)
   rule                                              all/h    still  walking  driving   mean error        p99        max
   every 30 s                                        120.0    120.0    120.0    120.0         35 m      295 m      358 m
   every 5 s                                         720.0    720.0    720.0    720.0         19 m       45 m       79 m
   moved >= 100 m since last sent, or 5 min           54.1     12.0     44.3    331.3         29 m       98 m      145 m
   moved >= 250 m since last sent, or 5 min           27.5     12.0     17.5    148.2         57 m      239 m      304 m
   moved >= 100 m since the previous fix (bug)        14.0     12.0     12.0     32.0        160 m     2137 m     3570 m
D. Pub/sub channels on servers (1,000,000 channels; 100 servers, then 101)
   placement                           max/mean load    moved on +1
   hash mod N                                   1.03          99.0%
   hash ring, 1 point a server                  4.41           1.5%
   hash ring, 100 points a server               1.28           1.0%
   ideal when adding 1 server to 100: 1.0% moved
```

- **Most online friends aren't near (A):** of 9.7 online friends an update, 1.83 were within 5 km, 19.0%, even with half of all friendships local. Pushing every update to every online friend's phone and filtering there wastes 81% of the pushes, and each push wakes a radio and costs battery.
- **Filter on the server:** the receiving WebSocket server holds its user's latest position in memory, so the check costs a distance computation, not a cache read. Deliveries between servers are still 9.7 an update (that's the pub/sub load sized in section 4), but pushes to phones drop to 1.8. The "+ 9.7 cache reads" line is the alternative where the *sending* server looks up every friend's position in the cache: the same filtering, but a cache read per friend per update; with channels, the receiver already knows.
- **Geo channels flood strangers:** subscribing to the 3 × 3 cells around you delivered 821.5 messages an update (up to 1,539 in dense areas) of which 0.2% were nearby friends: 85 times the friend fan-out. They also need resubscribing when people cross cells. They're the right tool when the audience is "everyone nearby", the wrong one when it's "my friends".
- **Popular users:** one user with 5,000 friends and 10% online makes each update 500 messages. A channel per user handles this naturally: those 500 friends are spread over at most a few hundred servers, so the message goes once to each server, not once per friend. Caps (the 5,000-friend limit, a lower rate for very popular accounts) keep the tail bounded.
- **Snapshot on connect:** a friend who doesn't move may not send for minutes (section 10), so a newly connected user can't wait for updates: the server multi-gets the friends' cache keys once and filters them.

## 9. Deep dive: deciding who is nearby without flicker
> **In one line:** with GPS noise, one threshold makes friends near the edge appear and disappear every few minutes; use a band (enter at 5.0 km, leave at 5.25 km) and announce arrivals once.
>
> **Picture:** a doorway with a mat inside and a mat outside: you are "in" when you step on the inner mat and "out" only when you reach the outer one, so standing in the doorway doesn't ring the bell again and again.

- **The edge is noisy (B):** with 30 m of noise per axis on each phone, the measured distance between two people wobbles by about 40 m (one standard deviation: the two errors add up to 30 × √2 ≈ 42 m along the line between them) on every update. People who sit 5.0 km apart cross a single 5 km threshold again and again: 4.09 changes a pair-hour against 1.10 real crossings, and 377 of 2,000 pairs changed 6 or more times in an hour.
- **A band fixes it:** entering at 5.0 km and leaving at 5.25 km gave 0.88 changes a pair-hour and 1 pair with 6 or more (fewer than the 1.10 real crossings: a pair that steps just over 5 km and back inside the band is never announced, which is the point). The cost is honest: a friend between 5.0 and 5.25 km keeps whatever state they had, so the answer differed from the exact 5 km rule on 7.50% of updates (2.32% for the noisy single threshold), but never showed anyone "near" beyond 5.5 km. Waiting for 2 updates beyond the band before leaving changed little more (0.85).
- **The band should be wider than the noise:** 250 m is about six times the 42 m wobble here; with 100 m accuracy indoors (Wi-Fi or cell positioning), use the phone's reported accuracy: skip updates with accuracy worse than, say, 500 m, or widen the band.
- **Notifications are rarer than list changes:** "Asha is nearby" should fire on entering, then not again for hours for the same friend (a cool-down per pair), even if the list shows her coming and going.
- **Distances shown rounded** ("less than 1 km", "about 3 km") hide noise and protect privacy: an exact distance from three places pins a person down (trilateration).

## 10. Deep dive: when a phone sends its location
> **In one line:** send when you have moved far enough from the position you last sent, or every few minutes as a heartbeat; compare with the last one sent, never with the previous fix.
>
> **Picture:** a walker phones home only when they've walked past the next milestone, or every five minutes to say "still here"; if they compared with their last step instead of the last milestone, they would never phone at all.

- **Fixed intervals waste uploads on people who aren't moving (C):** every 30 s is 120 uploads an hour for everyone, yet 60% of users weren't moving; drivers still drifted up to 358 m between updates (p99 295 m).
- **Distance-based sending:** "moved 100 m from the last position sent, or 5 minutes passed" sent 54.1 updates an hour on average: 12 for people sitting still (just the heartbeat), 44 for walkers, 331 for drivers. The mean error was lower than every 30 s (29 m against 35 m) and the p99 three times lower (98 m against 295 m): the uploads go where the movement is.
- **250 m:** 27.5 an hour with p99 239 m: the threshold is the error you accept.
- **The bug (C):** comparing with the previous GPS fix instead of the last position sent: a walker moves 7 m every 5 s, never 100 m between two fixes, so only the 5-minute heartbeat fires; p99 error 2,137 m and up to 3,570 m. The total looks great (14 an hour), which is why the bug ships (practice C4).
- **Phones help:** iOS and Android offer "significant location change" and geofencing APIs that wake the app only after a few hundred metres, and batching; the server can lower a user's rate when no friend is online or nearby (nobody is listening), as I know it.
- **The heartbeat matters:** the cache TTL (10 min) must be longer than the heartbeat (5 min), or still users vanish from their friends' lists.

## 11. Deep dive: millions of connections and the pub/sub layer
> **In one line:** WebSocket servers are stateful but replaceable; pub/sub channels are spread over shards with a hash ring so adding a shard moves about 1/N of the channels.
>
> **Picture:** a row of switchboards anyone can be plugged into, and a party-line exchange split into rooms by speaker name, with a seating plan that changes little when a room is added.

- **WebSocket servers:** the load balancer spreads new connections (least connections); a server's state is only its users' friend lists, positions and subscriptions, all rebuilt on reconnect. **Draining:** to deploy, a server stops accepting, tells clients to reconnect over a few minutes with random delays, and exits; without the delays, 100,000 phones reconnect in one second (a thundering herd).
- **Pub/sub sharding (D):** with `hash(channel) mod N`, adding a 101st server moved 99.0% of the channels: every server would resubscribe almost everything. A hash ring moved 1.5% with one point a server and 1.0% with 100 points (the ideal is 1/101 = 1.0%), and 100 points also evened the load (busiest server 1.28 times the mean instead of 4.41). Redis pub/sub keeps no messages, so a moved channel just needs its subscribers to resubscribe on the new shard.
- **Why pub/sub fits:** messages are small and short-lived, losing one is fine (the next arrives in 30 s), and there is no storage; a durable log like Kafka would be overkill for delivery but is right for the optional history.
- **Hot shards:** a shard's load is the sum of its channels' message rates times their subscribing servers; popular users and dense cities make some channels heavy; 100 points a server smooth it, and very heavy channels can be split by suffix (`loc:<user>:<k>`).

## 12. Deep dive: the distance check, timed
> **In one line:** every delivery runs a distance check, millions a second; over a few kilometres a flat approximation gives the same answers as the exact formula at about a fifth of the cost.
>
> **Picture:** measuring with a tape measure on a flat map of the city instead of a string on a globe.

```java
import java.util.*;

public class NearbyBench {                                                      // Day 87: three ways to ask "is this friend within 5 km?", timed
    static final double RE = 6_371_000, R = 5_000;
    public static void main(String[] a) {
        int n = 1_000_000; Random r = new Random(8787);
        double[] la1 = new double[n], lo1 = new double[n], la2 = new double[n], lo2 = new double[n];
        double baseLat = 12.97, baseLon = 77.59;                                 // around Bengaluru; pairs up to about 11 km apart
        for (int i = 0; i < n; i++) {
            la1[i] = baseLat + (r.nextDouble() - 0.5) * 0.3; lo1[i] = baseLon + (r.nextDouble() - 0.5) * 0.3;
            la2[i] = la1[i] + (r.nextDouble() - 0.5) * 0.14; lo2[i] = lo1[i] + (r.nextDouble() - 0.5) * 0.14;
        }
        double[] x1 = new double[n], y1 = new double[n], x2 = new double[n], y2 = new double[n]; double k = Math.cos(Math.toRadians(baseLat));
        for (int i = 0; i < n; i++) {                                            // planar metres around the city centre, computed once when a location arrives
            x1[i] = Math.toRadians(lo1[i] - baseLon) * k * RE; y1[i] = Math.toRadians(la1[i] - baseLat) * RE;
            x2[i] = Math.toRadians(lo2[i] - baseLon) * k * RE; y2[i] = Math.toRadians(la2[i] - baseLat) * RE;
        }
        boolean[] h = new boolean[n], e = new boolean[n], p = new boolean[n]; int inH = 0, dE = 0, dP = 0; double maxE = 0, maxP = 0;
        for (int i = 0; i < n; i++) {
            double dh = hav(la1[i], lo1[i], la2[i], lo2[i]), de = equi(la1[i], lo1[i], la2[i], lo2[i]), dp = Math.sqrt(sq(x1[i], y1[i], x2[i], y2[i]));
            h[i] = dh <= R; e[i] = de <= R;
            p[i] = sq(x1[i], y1[i], x2[i], y2[i]) <= R * R;
            if (h[i]) inH++; if (e[i] != h[i]) dE++; if (p[i] != h[i]) dP++;
            maxE = Math.max(maxE, Math.abs(de - dh)); maxP = Math.max(maxP, Math.abs(dp - dh));
        }
        System.out.printf("1,000,000 pairs up to about 11 km apart around one city; within 5 km by haversine: %,d%n", inH);
        System.out.printf("equirectangular: largest difference %.4f m, %d answers differ; planar metres: largest difference %.2f m, %d answers differ%n", maxE, dE, maxP, dP);
        String[] names = {"haversine (sin, cos, asin, sqrt)", "equirectangular (one cos, sqrt)", "planar metres, squared (no sqrt)"};
        for (int m = 0; m < 3; m++) {
            long best = Long.MAX_VALUE; int cnt = 0;
            for (int rep = 0; rep < 7; rep++) {
                long t0 = System.nanoTime(); int c = 0;
                if (m == 0) for (int i = 0; i < n; i++) { if (hav(la1[i], lo1[i], la2[i], lo2[i]) <= R) c++; }
                else if (m == 1) for (int i = 0; i < n; i++) { if (equi(la1[i], lo1[i], la2[i], lo2[i]) <= R) c++; }
                else for (int i = 0; i < n; i++) { if (sq(x1[i], y1[i], x2[i], y2[i]) <= R * R) c++; }
                long t = System.nanoTime() - t0; if (rep >= 2) best = Math.min(best, t); cnt = c;
            }
            System.out.printf("%-34s %,9d within, best of 5 timed runs %6.2f ns a pair%n", names[m], cnt, (double) best / n);
        }
    }
    static double hav(double la1, double lo1, double la2, double lo2) {
        double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2), dp = p2 - p1, dl = Math.toRadians(lo2 - lo1);
        double s = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * RE * Math.asin(Math.sqrt(s));
    }
    static double equi(double la1, double lo1, double la2, double lo2) {
        double x = Math.toRadians(lo2 - lo1) * Math.cos(Math.toRadians((la1 + la2) / 2)), y = Math.toRadians(la2 - la1);
        return RE * Math.sqrt(x * x + y * y);
    }
    static double sq(double x1, double y1, double x2, double y2) { double dx = x1 - x2, dy = y1 - y2; return dx * dx + dy * dy; }
}
```

Real output (JDK 21):

```text
1,000,000 pairs up to about 11 km apart around one city; within 5 km by haversine: 332,499
equirectangular: largest difference 0.0004 m, 0 answers differ; planar metres: largest difference 4.67 m, 99 answers differ
haversine (sin, cos, asin, sqrt)     332,499 within, best of 5 timed runs  62.89 ns a pair
equirectangular (one cos, sqrt)      332,499 within, best of 5 timed runs  11.19 ns a pair
planar metres, squared (no sqrt)     332,512 within, best of 5 timed runs   1.69 ns a pair
```

- **Haversine** took 63–96 ns a pair (sines, cosines, an arcsine and a square root); **equirectangular** (scale the longitude difference by the cosine of the mean latitude, then Pythagoras) took 11.2–19.8 ns and gave the same answer for all 1,000,000 pairs (largest difference 0.0004 m at these distances).
- **Planar metres, squared**, took 1.7–4.1 ns: convert each position to metres around a fixed point once, when the update arrives, then compare squared distances with 25,000,000 (no square root). It differed on 99 pairs, all within 4.67 m of the 5 km edge, because one fixed cosine is used for the whole city: harmless with a 250 m hysteresis band, wrong for a country-wide area.
- **13 million checks a second** at 63–96 ns is about 0.8–1.3 CPU cores busy with nothing but haversine; it's affordable either way, but the cheaper check is free accuracy-wise at city distances. Precompute what you can when the update arrives, not per friend.
- `Math.sin`, `Math.cos` and `Math.asin` are intrinsics or library calls costing tens of nanoseconds; multiplication and addition cost about a nanosecond or less.

## 13. Failures
> **In one line:** everything here is soft state: lose it and rebuild from the next updates; the real dangers are reconnect storms and privacy mistakes.
>
> **Picture:** if a switchboard burns down, callers redial another; if the operator mixes up names, someone's whereabouts go to the wrong person.

- **A WebSocket server dies:** its 100,000 phones reconnect with jittered backoff to other servers, which reload friend lists and send snapshots from the cache. Friends see at most one missed update.
- **A pub/sub shard dies:** channels on it are moved by the ring to the next shard; subscribers resubscribe (each server knows what it needs); updates during the gap are lost and replaced 30 s later.
- **The location cache loses a shard:** positions refill within one heartbeat period (5 min) as phones send; snapshots meanwhile show fewer friends. Replicas shorten the gap.
- **Reconnect storm:** after a network blip, millions reconnect at once and every connect costs a friend-list read, subscriptions and a multi-get. Jitter, connection rate limits per server, and caching friend lists absorb it.
- **Privacy failures are the serious ones:** a removed friend or a paused user must stop receiving at once. Check permissions at delivery (the receiving server checks "can B see A?" with a cached, invalidated copy), publish `gone` on pause, and never rely on the phone to hide data it received. Short TTLs limit what a breach exposes.
- **Clock skew:** use the server's receive time for TTLs and ordering; drop updates older than the one you have.

## 14. Java built-ins used today, explained
> **In one line:** the maths functions behind distances, the random generators behind the simulations, a `TreeMap` as a hash ring, and the sort behind percentiles.
>
> **Picture:** the toolbox on the operator's desk.

- **`Math.hypot(dx, dy)`:** √(dx² + dy²) computed without overflow or underflow; slower than `Math.sqrt(dx*dx + dy*dy)` because of that care. In hot loops, compare squared distances instead.
- **`Math.toRadians(d)`:** d × π / 180. **`Math.sin/cos/asin`:** accurate to about 1 ulp; the JIT may use CPU intrinsics; tens of nanoseconds each. The haversine:
  ```java
  double dp = toRadians(lat2 - lat1), dl = toRadians(lon2 - lon1);
  double s = sin(dp / 2) * sin(dp / 2) + cos(toRadians(lat1)) * cos(toRadians(lat2)) * sin(dl / 2) * sin(dl / 2);
  double d = 2 * 6_371_000 * asin(sqrt(s));                       // metres on a sphere of radius 6,371 km; O(1)
  ```
- **`TreeMap.ceilingEntry(h)`:** the smallest key ≥ h, in O(log n) on a red-black tree; with `firstEntry()` as the wrap-around, it is a complete hash ring:
  ```java
  Map.Entry<Long, Integer> e = ring.ceilingEntry(hash);           // the first point clockwise from the hash
  int server = (e == null ? ring.firstEntry() : e).getValue();   // past the last point: wrap to the first
  ```
- **`Long.remainderUnsigned(h, n)`:** the remainder treating `h` as unsigned 64-bit, so a negative hash still lands in 0..n−1 (`Math.floorMod` also works).
- **SplitMix64 (`mix`):** add a constant, then xor-shift and multiply twice; a fast, well-spread 64-bit hash of an integer, used here so channel ids don't cluster on the ring.
- **`Random.nextGaussian()`:** a normal sample (mean 0, standard deviation 1) used for GPS noise and neighbourhood spread; multiply by σ.
- **`Arrays.binarySearch(cum, u)`:** finds where a uniform number falls in a cumulative-probability array: sampling by weight in O(log n). A miss returns `-(insertion point) − 1`.
- **`Collections.sort` then index `0.99 × (n − 1)`:** the p99 error; O(n log n).

## 15. Common mistakes
> **In one line:** treating it like a map search, pushing every update everywhere, one threshold, fixed upload intervals, comparing with the last fix, mod-N sharding, and checking privacy on the phone.

1. **Indexing by map cell for a friends feature:** 85 times the messages, mostly to strangers (section 8).
2. **Pushing every update to every online friend's phone:** 81% wasted pushes and battery; filter on the receiving server.
3. **One threshold at the radius:** friends flicker in and out; use a band and per-pair notification cool-downs.
4. **A fixed 5-second upload interval** for everyone: 720 uploads an hour from people sitting on a sofa.
5. **"Moved since the previous fix"** instead of "since the last one sent": slow movement never triggers.
6. **A cache TTL shorter than the heartbeat:** still users disappear.
7. **`hash mod N` for pub/sub or cache shards:** adding one server moves almost everything.
8. **Haversine everywhere, or one flat projection for a whole country:** wasteful or wrong; pick by distance.
9. **Trusting the phone to hide what it shouldn't show:** a modified app sees everything it receives.
10. **Reconnecting everyone at once** after a deploy.

## 16. Every-corner checklist
> **In one line:** the questions to answer before calling the design done.

- [ ] Write rate = online users / interval; fan-out = writes × online friends; both sized.
- [ ] Delivery follows friendships (channel per user), filtered by distance on the receiving server.
- [ ] Snapshot on connect from the cache; TTL > heartbeat.
- [ ] Hysteresis band wider than GPS noise; notifications with cool-down; accuracy-based filtering.
- [ ] Send on distance from the last sent position, plus a heartbeat; slower when nobody listens.
- [ ] WebSocket servers drain with jittered reconnects; LB supports long connections.
- [ ] Pub/sub on a hash ring with many points a server; resubscribe on moves.
- [ ] Permission checked at delivery; pause and unfriend take effect at once; distances rounded.
- [ ] History optional, separate, deletable.
- [ ] Popular users and dense areas bounded (friend limit, per-server dedup of channel messages).

## 17. Interview questions with answers
> **In one line:** short answers worth saying aloud.

1. **How do you fan out location updates?** A pub/sub channel per user; the servers holding the user's online friends subscribe; each receiving server filters by distance before pushing to the phone.
2. **Why not query nearby users with a geospatial index, like Yelp?** Both ends move every 30 s and only friends may see each other; a geo index would be rewritten 333,000 times a second and return strangers. Friend lists are the index.
3. **How many messages a second?** 10 million online / 30 s = 333,000 updates; × 40 online friends = 13 million deliveries a second.
4. **How do you handle a user with 5,000 friends?** A friend cap; one message per subscribing server, not per friend; possibly a lower update rate for very popular accounts.
5. **How do you stop flicker?** Hysteresis: enter at 5.0 km, leave at 5.25 km; skip low-accuracy fixes; notify arrivals once per cool-down.
6. **How often should phones send?** When moved ~100 m from the last sent position or every 5 minutes; OS significant-change APIs; fewer when no friend listens.
7. **How do you scale WebSocket servers?** Many stateless-ish servers behind an LB, ~100,000 connections each; state rebuilt on reconnect; jittered drains.
8. **Which store for latest locations?** An in-memory key-value store with TTL (Redis), sharded by user id; 1 GB total, sized for the write rate.
9. **What if pub/sub loses a message?** Nothing: the next update replaces it; that's why at-most-once pub/sub is fine here.
10. **How do you protect privacy?** Opt-in per audience, permission checks at delivery, `gone` on pause, short TTLs, rounded distances, no history by default.

## 18. Scenario-based questions
> **In one line:** symptoms and the first thing to check.

1. **"Friends at the edge keep appearing and disappearing."** One threshold with GPS noise; add a band and use the reported accuracy.
2. **"A friend sitting at home vanished from my list after a few minutes."** The cache TTL is shorter than the heartbeat, or the phone stopped heartbeating in the background.
3. **"Drivers show up kilometres behind where they are."** Sending compares with the previous fix, not the last sent position, or the interval is too long for their speed.
4. **"After the deploy, CPU on every server spiked for 10 minutes."** Reconnect storm: no jitter on reconnects, and each connect reloads friend lists.
5. **"Adding one pub/sub node caused a brief outage of all updates."** Mod-N placement moved every channel; use a ring.
6. **"A user I removed still saw me nearby for an hour."** The receiving server's permission cache wasn't invalidated on unfriend; publish a revoke and check at delivery.
7. **"Battery complaints after the update."** Uploads every 5 s or GPS kept on at high accuracy while still; send on movement.

## 19. Practice tasks and quick revision
> **In one line:** do the practice set, then revise from the summary.
>
> **Picture:** the operator's first week and pocket card.

- **Practice:** [Day 87 practice problems](day-87-practice-problems.md): estimates (A1–A3), design questions with model answers (B1–B3), and 6 Java problems (the haversine distance, nearby with hysteresis, geohash encoding, distance-based sending, a hash ring with virtual nodes, and the k nearest fresh friends).
- **Quick revision:**
  - Updates = online / interval; fan-out = updates × online friends.
  - A channel per user, subscribed by friends' servers; filter by distance on the receiving server; snapshot on connect.
  - Band of 5.0 / 5.25 km; arrivals notified once; accuracy filter.
  - Send on 100 m from the last sent position or 5 min; TTL > heartbeat.
  - Ring with many points; jittered reconnects; permission at delivery.
  - Equirectangular or planar at city distances; haversine for long ones.
