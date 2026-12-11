# System Design Day 31: Design a maps and navigation service like Google Maps (requirements, estimates for 200 million daily users, map tiles and quadkeys with a phone cache measured while panning, the road graph, Dijkstra vs A* vs bidirectional search on a 40,000-junction grid checked on 200 trips, a heuristic that overestimates and its slower routes, why continental routing needs precomputation, live traffic from GPS pings with outliers, the alert window trade-off measured on 50 runs, ETAs and rerouting, failures)

**Goal:**
- Design the core of a maps app: **show the map** (tiles), **find a route** (shortest travel time on a road graph), **estimate the arrival time** with live traffic, and **reroute** while driving.
- Understand the key ideas: **pre-rendered tiles on a CDN** addressed by zoom/x/y (quadkeys), the **road graph** and **search algorithms** (Dijkstra, A*, bidirectional), **precomputed hierarchies** for long routes, **GPS pings → segment speeds → ETAs**, and **historical + live** traffic.
- Handle the follow-ups: offline maps, map data updates, hot spots, privacy of location data, failures.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 (21.0.13.1) on 6 Dec 2026 with fixed seeds, and the real outputs are pasted under it: the estimates; tile and quadkey math for a point in Chennai plus an LRU phone cache over 5,000 pan steps; three routing algorithms on a synthetic 200 × 200 road grid with 200 random trips; and live-traffic simulations (a robust speed from noisy pings, jam alerts with four window sizes over 50 seeded runs, and one trip with four ETA strategies).
- **No real map data, routing engine or traffic feed is used; nothing was installed.** The grid is synthetic (speeds, missing roads and highways are my choices), so the **ratios** matter, not the exact counts. How real systems work (contraction hierarchies, customizable route planning, map matching with hidden Markov models, vector tiles, how Google or others build ETAs) is described from memory, as I know it, not re-read online today. The programs print no timings.
- Builds on [Day 3](day-03-caching.md) (caches and CDNs), [Day 25](day-25-proximity-service.md) (geohashes and spatial indexes), [Day 16](day-16-ride-sharing.md) (location updates) and [Day 26](day-26-ad-click-aggregation.md) (stream aggregation).

---

## 1. The problem
> **In one line:** show any part of the world's map instantly, find the fastest way from A to B, and keep the arrival time honest as traffic changes.
>
> **Picture:** a giant paper map cut into numbered squares, a librarian who knows every road and how fast it is right now, and a friend in the car who says "turn left here, there's a jam ahead".

- **Map display** is read-heavy and cacheable: the same squares (tiles) are shown to millions of people.
- **Routing** is computation: a shortest-path search on a graph with about a billion junctions (as I know it, order of magnitude), per request.
- **Traffic** is a stream: millions of phones report speed and position every few seconds; the system turns that into road speeds and ETAs.
- **Navigation** is a long session: the route is re-checked while the user drives.

## 2. Key definitions
> **In one line:** the words of a maps interview.
>
> **Picture:** the legend printed in the corner of the map.

| Term | Meaning |
|---|---|
| Tile | a square image (raster) or bundle of shapes (vector) for one area at one zoom level, usually 256 or 512 px |
| Zoom level z | the world is 2^z × 2^z tiles; zoom 0 = one tile for the world |
| Web Mercator | the projection most web maps use: longitude → x linearly, latitude → y with a log formula |
| Quadkey | a tile's address as base-4 digits, one per zoom; a parent's quadkey is a prefix of its children's |
| Road graph | junctions (nodes) and road segments (directed edges) with length, speed, turn rules |
| Edge weight | travel time on the segment (not distance), from speed limits, history and live traffic |
| Dijkstra | settles nodes in order of travel time from the start; exact for non-negative weights |
| A* | Dijkstra guided by a lower bound h(node) on the time left; exact if h never overestimates |
| Bidirectional search | searches from both ends and stops when they meet |
| Contraction hierarchies / CRP (as I know them) | precomputed shortcuts or cell boundaries so long routes touch few nodes |
| Map matching | snapping noisy GPS points to the road actually driven |
| ETA | estimated time of arrival: sum of predicted segment times along the route |

## 3. Step 1: requirements
> **In one line:** agree on what the app does and how fast, before drawing boxes.
>
> **Picture:** the list on the car's dashboard before the trip.

Functional:
- Show the map at any place and zoom (pan, zoom, search a place).
- Route from A to B by car (walking, transit and bike if asked), with alternatives.
- ETA with live traffic; turn-by-turn navigation; reroute when off route or when a faster route appears.
- Out of scope unless asked: place search and reviews, Street View, transit schedules.

Non-functional:
- **Map display fast:** tiles in well under a second, mostly from the phone's cache or a CDN.
- **Routes in about a second** even across a country; **ETAs accurate** (say within 10 % for most trips).
- **Fresh traffic:** a new jam shows up within minutes.
- **Highly available** reads; **privacy** for location data (aggregate, anonymise, retain briefly).
- Works on bad mobile networks (small payloads, offline areas).

## 4. Step 2: estimates
> **In one line:** about half a million tile requests per second (a CDN job), around a thousand route searches per second (a compute job), and millions of GPS pings per second (a streaming job).
>
> **Picture:** the back of the map.

```java
// Back-of-the-envelope numbers for a maps and navigation service (all inputs are assumptions stated here).
public class MapsEstimates {
    public static void main(String[] a) {
        long dau = 200_000_000L; double mapOpens = 5, tilesPerOpen = 40;
        double tileReqs = dau * mapOpens * tilesPerOpen / 86_400;
        System.out.printf("tiles: %,d daily users x %.0f map opens x %.0f tiles = %,.0f tile requests/s on average, ~%,.0f/s at a 3x peak%n", dau, mapOpens, tilesPerOpen, tileReqs, tileReqs * 3);
        for (int z : new int[]{0, 10, 15, 18}) System.out.printf("  zoom %2d: 4^%d = %,d tiles in the world%n", z, z, 1L << (2 * z));
        double land = 0.29, tileKB = 20; long z18 = 1L << 36;
        System.out.printf("storage at zoom 18 if only the ~%.0f%% land tiles are kept at ~%.0f KB each: %.0f TB (all zooms 0-18 add about a third more)%n", land * 100, tileKB, z18 * land * tileKB / 1e9);
        double routes = dau * 0.3 * 2 / 86_400;
        System.out.printf("route requests: 30%% of users x 2 routes a day = %,.0f/s average; each is a graph search, not a lookup%n", routes);
        long navigating = 20_000_000L; double pingEvery = 5, pingBytes = 50;
        System.out.printf("GPS pings: %,d people navigating at peak, one ping every %.0f s = %,.0f pings/s, %.0f MB/s%n", navigating, pingEvery, navigating / pingEvery, navigating / pingEvery * pingBytes / 1e6);
        long nodes = 1_000_000_000L, edges = 2_200_000_000L;
        System.out.printf("world road graph: ~%,d nodes and ~%,d directed edges x ~40 bytes = %.0f GB: shardable, but a long route crosses shards%n", nodes, edges, (nodes + edges) * 40 / 1e9);
    }
}
```

Real output (JDK 21):

```text
tiles: 200,000,000 daily users x 5 map opens x 40 tiles = 462,963 tile requests/s on average, ~1,388,889/s at a 3x peak
  zoom  0: 4^0 = 1 tiles in the world
  zoom 10: 4^10 = 1,048,576 tiles in the world
  zoom 15: 4^15 = 1,073,741,824 tiles in the world
  zoom 18: 4^18 = 68,719,476,736 tiles in the world
storage at zoom 18 if only the ~29% land tiles are kept at ~20 KB each: 399 TB (all zooms 0-18 add about a third more)
route requests: 30% of users x 2 routes a day = 1,389/s average; each is a graph search, not a lookup
GPS pings: 20,000,000 people navigating at peak, one ping every 5 s = 4,000,000 pings/s, 200 MB/s
world road graph: ~1,000,000,000 nodes and ~2,200,000,000 directed edges x ~40 bytes = 128 GB: shardable, but a long route crosses shards
```

- **Tiles: ~460,000/s average, ~1.4 M/s peak** before the phone's own cache, which (section 8) serves most views. This is a **CDN** problem: tiles are static files, cached near users.
- **Zoom 18 has 68.7 billion tiles**; even keeping only land at 20 KB each it's **~400 TB**, so tiles are generated in a batch pipeline and stored in object storage; rarely seen tiles can be rendered on demand and cached (as I know some providers do).
- **Routes: ~1,400/s average.** Small as a count, but each is a graph search, so the cost per request decides the fleet size (section 9).
- **GPS pings: 4 M/s at peak, 200 MB/s:** a streaming pipeline partitioned by road region, like [Day 26](day-26-ad-click-aggregation.md).
- **The road graph (~130 GB in this rough sizing)** fits in the memory of a few large machines, or is split into regions with a precomputed overlay for long trips.

## 5. Step 3: the API
> **In one line:** tiles are plain cacheable GETs; routes and ETAs are POST-like requests; navigation streams pings up and updates down.
>
> **Picture:** the counter where you ask for a map square, the desk where you ask for directions, and the walkie-talkie in the car.

```text
GET  /tiles/{z}/{x}/{y}.pbf          → vector tile (immutable per map version; long cache headers, CDN)
GET  /route?from=lat,lng&to=lat,lng&mode=car&depart=now&alternatives=2
     → [{polyline, distanceM, etaS, steps[], trafficSpans[]}]
POST /nav/{sessionId}/pings          {pings: [{t, lat, lng, speed, heading, accuracy}]}   (batched every few seconds)
     → {onRoute, newEtaS, reroute?: {...}}
GET  /eta?route=...                  → {etaS} (cheap re-check of a known route)
```

- **Tile URLs include a map version** (`/v123/tiles/...`) so caches can keep tiles forever and a new map release simply uses new URLs.
- **Pings are batched** to save battery and radio time; the server answers with ETA updates and reroutes.

## 6. Step 4: the data model
> **In one line:** tiles in object storage behind a CDN; the road graph in memory as compact arrays; segment speeds in a fast key-value store keyed by segment and time.
>
> **Picture:** the printed squares in a warehouse, the road atlas on the librarian's desk, and the whiteboard of current speeds.

| Data | Store | Shape |
|---|---|---|
| Tiles | object storage + CDN | key `version/z/x/y` → bytes |
| Road graph | in-memory, compressed adjacency arrays (CSR) per region | node: lat, lng; edge: to, length, class, speed limit, turn restrictions |
| Historical speeds | columnar store / files | segment × day-of-week × 15-min slot → typical speed |
| Live speeds | in-memory key-value with TTL | segment → {speed, sample count, updated} |
| Navigation sessions | in-memory, sticky to a server | session → route, position, last ETA |
| Raw pings | short-retention stream / log | anonymised, aggregated, then deleted (privacy) |

## 7. Step 5: the high-level design
> **In one line:** a tile path (CDN → tile storage, fed by a render pipeline), a routing path (route servers holding the graph, reading live speeds), and a traffic path (pings → stream processors → live speeds).
>
> **Picture:** three conveyor belts: one carries map squares, one answers "how do I get there?", one turns car reports into speeds.

```text
            ┌──────────── phone (tile cache, offline areas) ────────────┐
            │ GET tiles                 │ route / ETA          │ pings
            ▼                           ▼                      ▼
          CDN ◄── tile storage ◄── tile render pipeline ◄── map data (roads, places) + map edits
                                        │
            route servers (graph in memory, per region + overlay) ──reads──► live speed store
                                        ▲                                       ▲
             historical speed profiles ─┘           stream processors (map matching, per-segment
                                                    aggregation, jam detection) ◄── ping ingestion (Kafka)
```

- **Tiles never touch the routing or traffic systems**; they're static files. Traffic colours are a separate small overlay layer refreshed every minute or so.
- **Route servers keep the whole graph (of their region) in RAM**; a request is CPU work, no database calls on the hot path.
- **Traffic is a stream job** writing the latest segment speeds; route servers read them (or get pushed updates) to set edge weights.

## 8. Deep dive: map tiles
> **In one line:** a point maps to tile x, y at each zoom with a fixed formula; a quadkey's prefix is its parent; a phone screen needs about 40–54 tiles, and a small phone cache serves most views while panning.
>
> **Picture:** squares of the paper map numbered so that cutting a square into four gives each piece its parent's number plus one digit.

```java
import java.util.*;

// Web Mercator tiles: which tile holds a point, quadkeys (a tile's key starts with its parent's), how many tiles a phone
// screen needs, and how well an LRU tile cache on the phone works while the user pans around.
public class Tiles {
    static int[] tile(double lat, double lon, int z) {
        double n = 1 << z, r = Math.toRadians(lat);
        int x = (int) Math.floor((lon + 180) / 360 * n);
        int y = (int) Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n);
        return new int[]{x, y};
    }
    static String quadkey(int x, int y, int z) {
        StringBuilder q = new StringBuilder();
        for (int i = z; i > 0; i--) { int d = 0, m = 1 << (i - 1); if ((x & m) != 0) d += 1; if ((y & m) != 0) d += 2; q.append(d); }
        return q.toString();
    }
    public static void main(String[] a) {
        double lat = 13.0827, lon = 80.2707;                                    // Chennai Central, roughly
        for (int z : new int[]{1, 5, 10, 15, 18}) { int[] t = tile(lat, lon, z); System.out.printf("zoom %2d: tile x=%d y=%d quadkey=%s%n", z, t[0], t[1], quadkey(t[0], t[1], z)); }
        int[] t15 = tile(lat, lon, 15), t14 = tile(lat, lon, 14);
        System.out.println("parent check: zoom-14 quadkey is a prefix of zoom-15's: " + quadkey(t15[0], t15[1], 15).startsWith(quadkey(t14[0], t14[1], 14))
            + "; parent x,y = child x/2, y/2: " + (t14[0] == t15[0] / 2 && t14[1] == t15[1] / 2));
        int w = 1080, h = 1920, ts = 256;
        System.out.printf("a 1080x1920 screen of 256 px tiles: %d x %d = %d tiles if aligned, up to %d x %d = %d when the view straddles tile edges%n",
            (w + ts - 1) / ts, (h + ts - 1) / ts, ((w + ts - 1) / ts) * ((h + ts - 1) / ts), (w + ts - 1) / ts + 1, (h + ts - 1) / ts + 1, ((w + ts - 1) / ts + 1) * ((h + ts - 1) / ts + 1));
        for (int cap : new int[]{0, 50, 200, 1000}) {
            LinkedHashMap<Long, Boolean> cache = new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<Long, Boolean> e) { return size() > cap; } };
            long px = 1 << 20, py = 1 << 20; int hits = 0, reqs = 0; Random r = new Random(31);
            for (int step = 0; step < 5_000; step++) {                            // a user panning: small random moves, sometimes back and forth
                px += (long) (r.nextGaussian() * 200); py += (long) (r.nextGaussian() * 200);
                for (long tx = px / ts; tx <= (px + w) / ts; tx++) for (long ty = py / ts; ty <= (py + h) / ts; ty++) {
                    long key = tx * 10_000_000L + ty; reqs++;
                    if (cap > 0 && cache.get(key) != null) hits++; else if (cap > 0) cache.put(key, true);
                }
            }
            System.out.printf("phone cache of %4d tiles: %,d tile views over 5,000 pan steps, %5.1f%% served from the phone, %,d fetched%n", cap, reqs, 100.0 * hits / reqs, reqs - hits);
        }
    }
}
```

Real output (JDK 21):

```text
zoom  1: tile x=1 y=0 quadkey=1
zoom  5: tile x=23 y=14 quadkey=12331
zoom 10: tile x=740 y=474 quadkey=1233122120
zoom 15: tile x=23690 y=15182 quadkey=123312212003230
zoom 18: tile x=189523 y=121461 quadkey=123312212003230213
parent check: zoom-14 quadkey is a prefix of zoom-15's: true; parent x,y = child x/2, y/2: true
a 1080x1920 screen of 256 px tiles: 5 x 8 = 40 tiles if aligned, up to 6 x 9 = 54 when the view straddles tile edges
phone cache of    0 tiles: 222,204 tile views over 5,000 pan steps,   0.0% served from the phone, 222,204 fetched
phone cache of   50 tiles: 222,204 tile views over 5,000 pan steps,  65.0% served from the phone, 77,874 fetched
phone cache of  200 tiles: 222,204 tile views over 5,000 pan steps,  96.3% served from the phone, 8,299 fetched
phone cache of 1000 tiles: 222,204 tile views over 5,000 pan steps,  97.9% served from the phone, 4,679 fetched
```

- **The tile math is fixed:** x from longitude, y from latitude (Web Mercator), so the client can compute which tiles it needs without asking the server.
- **Quadkeys:** each zoom adds one base-4 digit; the zoom-14 key is a **prefix** of the zoom-15 key, and parent x, y = child x/2, y/2. That makes "all tiles under this area" a prefix range scan, and keys spread nicely across storage partitions.
- **A 1080 × 1920 screen needs 40 tiles when aligned, up to 54** when it straddles tile edges (about 40 at one zoom, plus neighbours preloaded).
- **Phone cache while panning (5,000 random small moves):** no cache fetched all 222,204 tile views; **50 tiles served 65 %**, **200 served 96.3 %**, 1,000 served 97.9 %. The curve flattens: past the "working set" of nearby tiles, more cache adds little. (A synthetic pan pattern; real users jump around more.)
- **Vector tiles** (shapes, not pictures) are smaller, render at any rotation and language, and can be styled on the phone (as I know it, what modern apps use); raster tiles are simpler for satellite imagery.

## 9. Deep dive: routing on the road graph
> **In one line:** Dijkstra, A* and bidirectional Dijkstra found the same fastest route on 200 of 200 trips, but A* settled 3.4× fewer junctions and bidirectional 1.9× fewer; an A* heuristic that overestimates was faster still but gave slower routes on 123 of 200 trips.
>
> **Picture:** searching for a friend in a city by walking outward in rings (Dijkstra), walking mostly towards where they are (A*), or both of you walking towards each other (bidirectional).

```java
import java.util.*;

// Shortest travel time on a synthetic road grid (200 x 200 junctions, ~1 km apart, some roads missing, a fast highway
// every 20th row and column). Dijkstra vs A* (straight-line distance / top speed) vs bidirectional Dijkstra on the
// same 200 random trips: same answers, very different work. Then A* with a heuristic that overestimates.
public class Routing {
    static int N = 200, V = N * N; static double[] X = new double[V], Y = new double[V];
    static int[][] adj = new int[V][]; static long[][] wt = new long[V][];      // weights: travel time in whole ms, rounded up
    static long settled;
    static void build() {
        Random r = new Random(2026); List<List<long[]>> g = new ArrayList<>(); for (int i = 0; i < V; i++) g.add(new ArrayList<>());
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) { X[i * N + j] = i + r.nextDouble() * 0.4 - 0.2; Y[i * N + j] = j + r.nextDouble() * 0.4 - 0.2; }
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) for (int[] d : new int[][]{{1, 0}, {0, 1}}) {
            int i2 = i + d[0], j2 = j + d[1]; if (i2 >= N || j2 >= N) continue;
            boolean hw = (d[0] == 1 && j % 20 == 0) || (d[1] == 1 && i % 20 == 0);
            if (!hw && r.nextDouble() < 0.12) continue;                           // 12 % of ordinary roads don't exist
            int u = i * N + j, v = i2 * N + j2; double km = Math.hypot(X[u] - X[v], Y[u] - Y[v]), kmh = hw ? 100 : 25 + r.nextInt(26);
            long ms = (long) Math.ceil(km / kmh * 3_600_000); g.get(u).add(new long[]{v, ms}); g.get(v).add(new long[]{u, ms});
        }
        for (int u = 0; u < V; u++) { adj[u] = new int[g.get(u).size()]; wt[u] = new long[adj[u].length]; for (int k = 0; k < adj[u].length; k++) { adj[u][k] = (int) g.get(u).get(k)[0]; wt[u][k] = g.get(u).get(k)[1]; } }
    }
    static double h(int u, int t, double kmh) { return Math.hypot(X[u] - X[t], Y[u] - Y[t]) / kmh * 3_600_000; }
    static long astar(int s, int t, double kmh) {                               // kmh = 0 means plain Dijkstra
        long[] d = new long[V]; Arrays.fill(d, Long.MAX_VALUE); boolean[] done = new boolean[V]; d[s] = 0;
        PriorityQueue<double[]> pq = new PriorityQueue<>(Comparator.comparingDouble(x -> x[0])); pq.add(new double[]{0, s});
        while (!pq.isEmpty()) {
            int u = (int) pq.poll()[1]; if (done[u]) continue; done[u] = true; settled++;
            if (u == t) return d[u];
            for (int k = 0; k < adj[u].length; k++) { int v = adj[u][k]; long nd = d[u] + wt[u][k];
                if (nd < d[v]) { d[v] = nd; pq.add(new double[]{nd + (kmh > 0 ? h(v, t, kmh) : 0), v}); } }
        }
        return -1;
    }
    static long bidi(int s, int t) {                                            // search from both ends; stop when the frontiers' sum can't beat the best
        if (s == t) return 0;
        long[][] d = new long[2][V]; for (long[] x : d) Arrays.fill(x, Long.MAX_VALUE); boolean[][] done = new boolean[2][V];
        List<PriorityQueue<long[]>> pq = List.of(new PriorityQueue<>(Comparator.comparingLong((long[] x) -> x[0])), new PriorityQueue<>(Comparator.comparingLong((long[] x) -> x[0])));
        d[0][s] = 0; d[1][t] = 0; pq.get(0).add(new long[]{0, s}); pq.get(1).add(new long[]{0, t}); long best = Long.MAX_VALUE;
        while (!pq.get(0).isEmpty() && !pq.get(1).isEmpty()) {
            if (pq.get(0).peek()[0] + pq.get(1).peek()[0] >= best) break;
            int side = pq.get(0).size() <= pq.get(1).size() ? 0 : 1; long[] top = pq.get(side).poll(); int u = (int) top[1];
            if (done[side][u]) continue; done[side][u] = true; settled++;
            for (int k = 0; k < adj[u].length; k++) { int v = adj[u][k]; long nd = d[side][u] + wt[u][k];  // roads are two-way, so the reverse graph is the same
                if (nd < d[side][v]) { d[side][v] = nd; pq.get(side).add(new long[]{nd, v}); }
                if (d[1 - side][v] != Long.MAX_VALUE) best = Math.min(best, nd + d[1 - side][v]); }
        }
        return best == Long.MAX_VALUE ? -1 : best;
    }
    public static void main(String[] a) {
        build(); long edges = 0; for (int[] x : adj) edges += x.length;
        System.out.printf("road grid: %,d junctions, %,d directed road segments%n", V, edges);
        Random r = new Random(7); int Q = 200, same = 0, worse = 0; long sd = 0, sa = 0, sb = 0, sbad = 0; double extra = 0, maxExtra = 0;
        long shortD = 0, longD = 0; int nShort = 0, nLong = 0;
        for (int q = 0; q < Q; q++) {
            int s = r.nextInt(V), t = r.nextInt(V);
            settled = 0; long dj = astar(s, t, 0); sd += settled; long thisD = settled;
            settled = 0; long as = astar(s, t, 100); sa += settled;
            settled = 0; long bd = bidi(s, t); sb += settled;
            if (dj == as && dj == bd) same++;
            settled = 0; long bad = astar(s, t, 60); sbad += settled;           // assumes 60 km/h is the top speed: overestimates on 100 km/h highways
            if (bad > dj) { worse++; double e = 100.0 * (bad - dj) / dj; extra += e; maxExtra = Math.max(maxExtra, e); }
            double km = Math.hypot(X[s] - X[t], Y[s] - Y[t]);
            if (km < 40) { shortD += thisD; nShort++; } else if (km > 150) { longD += thisD; nLong++; }
        }
        System.out.printf("%d random trips: Dijkstra, A* and bidirectional Dijkstra gave the same travel time on %d of %d%n", Q, same, Q);
        System.out.printf("junctions settled per trip on average: Dijkstra %,d, A* %,d, bidirectional %,d%n", sd / Q, sa / Q, sb / Q);
        System.out.printf("Dijkstra work grows with distance: trips under 40 km settled %,d on average (%d trips), over 150 km %,d (%d trips)%n", shortD / Math.max(1, nShort), nShort, longD / Math.max(1, nLong), nLong);
        System.out.printf("A* that assumes 60 km/h top speed (overestimates): settled %,d on average, but %d of %d routes were slower than the best, by %.1f%% on average and up to %.1f%%%n",
            sbad / Q, worse, Q, worse == 0 ? 0 : extra / worse, maxExtra);
    }
}
```

Real output (JDK 21):

```text
road grid: 40,000 junctions, 140,942 directed road segments
200 random trips: Dijkstra, A* and bidirectional Dijkstra gave the same travel time on 200 of 200
junctions settled per trip on average: Dijkstra 18,359, A* 5,374, bidirectional 9,898
Dijkstra work grows with distance: trips under 40 km settled 2,257 on average (25 trips), over 150 km 33,117 (33 trips)
A* that assumes 60 km/h top speed (overestimates): settled 427 on average, but 123 of 200 routes were slower than the best, by 1.2% on average and up to 12.8%
```

- **Edge weights are travel times**, not distances: a 100 km/h highway beats a shorter 30 km/h road. Times are whole milliseconds rounded **up**, so straight-line distance ÷ top speed is a true lower bound.
- **A\* with h = straight-line distance ÷ 100 km/h** (the real top speed) is exact and settled **5,374** junctions on average vs Dijkstra's **18,359**. It's exact because h never overestimates the time left (an "admissible" heuristic; it's also "consistent", so every junction is settled once).
- **Bidirectional Dijkstra settled 9,898**: two small circles instead of one big one. It stops when the two smallest frontier distances add up to at least the best meeting so far.
- **The broken heuristic** assumed a 60 km/h top speed, which **overestimates** on highways: it settled only 427 junctions, but **123 of 200 routes were slower** than the best (1.2 % on average, up to 12.8 %). A wrong heuristic doesn't crash; it quietly gives worse routes.
- **Work grows with distance:** trips under 40 km settled ~2,257 junctions, over 150 km ~33,117 (on a 40,000-junction grid, that's most of it). On a real continent with ~10⁹ nodes, plain search is far too slow, hence section 10.

## 10. Deep dive: precomputation for long routes (as I know it, not run)
> **In one line:** precompute shortcuts or region-to-region tables once so that a cross-country query touches thousands of nodes, not millions.
>
> **Picture:** a traveller uses highways between cities and only small roads at each end, so the planner only needs the highway network plus two neighbourhoods.

- **Contraction hierarchies (CH):** order nodes by "importance", remove them one by one and add **shortcut** edges that preserve shortest paths; a query searches only "upward" from both ends. As I know it, queries take well under a millisecond on continental graphs, but changing weights (traffic) needs re-contraction.
- **Customizable route planning (CRP) / multi-level partitioning:** cut the graph into cells, precompute distances between each cell's **boundary nodes**; when traffic changes, only the affected cells' tables are recomputed (seconds), which is why, as I understand it, traffic-aware services favour this family.
- **ALT (A\*, landmarks, triangle inequality):** precompute distances to a few landmarks and use them as a much tighter admissible heuristic than straight-line distance.
- **Sharding:** split the graph by region for memory; long routes use an overlay graph of boundary nodes and highways.

## 11. Deep dive: live traffic and ETAs
> **In one line:** turn GPS pings into a robust speed per road segment with a median over a short window, combine it with the historical speed for that time of day, and re-check the route while driving.
>
> **Picture:** many cars whispering "I'm doing 45 here"; you ignore the parked ones and the ones claiming 200, take the middle value, and warn drivers when it drops.

```java
import java.util.*;

// Live traffic from GPS pings: (1) a robust speed for one road segment when some cars are parked and some GPS fixes are
// wild, (2) how the time window trades false jam alerts for slow detection, (3) what live data does to one trip's ETA.
public class Traffic {
    static double median(List<Double> v) { List<Double> s = new ArrayList<>(v); Collections.sort(s); int n = s.size(); return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2; }
    static double ping(Random r, double trueKmh) { double p = r.nextDouble(); return p < 0.10 ? r.nextDouble() * 3 : p < 0.13 ? 150 + r.nextDouble() * 100 : Math.max(0, trueKmh + r.nextGaussian() * 8); }
    public static void main(String[] a) {
        Random r = new Random(31); List<Double> pings = new ArrayList<>(); for (int i = 0; i < 200; i++) pings.add(ping(r, 45));
        double mean = pings.stream().mapToDouble(d -> d).average().orElse(0);
        List<Double> s = new ArrayList<>(pings); Collections.sort(s); double trimmed = s.subList(20, 180).stream().mapToDouble(d -> d).average().orElse(0);
        System.out.printf("one segment, true speed 45 km/h, 200 pings (10%% parked cars, 3%% GPS glitches): mean %.1f, median %.1f, 10%%-trimmed mean %.1f km/h%n", mean, median(pings), trimmed);

        System.out.println("jam alert = median of the last W minutes below 25 km/h; free flow ~50 km/h, a jam at 12 km/h starts at minute 60; 6 pings/min; 50 seeds:");
        int[] Ws = {1, 3, 5, 15}; double delay5 = 0;
        for (int W : Ws) {
            int falseMin = 0, missed = 0; long delaySum = 0; int det = 0;
            for (int seed = 0; seed < 50; seed++) {
                Random q = new Random(1000 + seed); List<double[]> all = new ArrayList<>();
                for (int m = 0; m < 120; m++) for (int k = 0; k < 6; k++) all.add(new double[]{m + q.nextDouble(), ping(q, m < 60 ? 50 : 12)});
                int first = -1;
                for (int m = 1; m <= 120; m++) {
                    int mm = m; List<Double> win = new ArrayList<>(); for (double[] p : all) if (p[0] < mm && p[0] >= mm - W) win.add(p[1]);
                    boolean alert = !win.isEmpty() && median(win) < 25;
                    if (alert && m <= 60) falseMin++;
                    if (alert && m > 60 && first < 0) first = m;
                }
                if (first < 0) missed++; else { delaySum += first - 60; det++; }
            }
            double avgDelay = det == 0 ? 0 : (double) delaySum / det; if (W == 5) delay5 = avgDelay;
            System.out.printf("  W = %2d min: false-alert minutes before the jam %4d (of 50 x 60), detected after %.1f min on average, missed %d%n", W, falseMin, avgDelay, missed);
        }

        // One trip: S -(3 km)- J, then route A: 7 km through segment 7, which jams (6 km/h) from minute 20 to 60, or route B: 10 km.
        // Speeds are 50 km/h otherwise; a car keeps the speed it had when it entered a segment. The car leaves S at minute 21.
        int detectedAt = 20 + (int) Math.ceil(delay5);
        System.out.printf("trip: leave at minute 21; the jam on route A started at minute 20 and the live system (W = 5) knows at minute %d%n", detectedAt);
        System.out.printf("  plan from free-flow speeds:   route A, ETA minute %.1f, arrives %.1f%n", 21 + 10 * 1.2, drive(21, false, -1));
        System.out.printf("  live speeds, only at the start: route %s, ETA minute %.1f, arrives %.1f%n", detectedAt <= 21 ? "B" : "A", 21 + (detectedAt <= 21 ? 13 * 1.2 : 10 * 1.2), drive(21, detectedAt <= 21, -1));
        System.out.printf("  live speeds, re-checked at J:   switches at minute %.1f: arrives %.1f%n", 21 + 3 * 1.2, drive(21, false, detectedAt));
        System.out.printf("  history (\"this road jams at this hour\"): route B from the start, ETA minute %.1f, arrives %.1f%n", 21 + 13 * 1.2, drive(21, true, -1));
    }
    static double drive(double t, boolean takeB, int detectedAt) {              // returns the arrival minute
        for (int i = 0; i < 3; i++) t += 1.2;                                   // S to J at 50 km/h: 1.2 min per km
        if (!takeB && detectedAt >= 0 && t >= detectedAt) takeB = true;         // at J the live data already shows the jam
        if (takeB) return t + 10 * 1.2;
        for (int seg = 4; seg <= 10; seg++) t += (seg == 7 && t >= 20 && t < 60) ? 60.0 / 6 : 1.2;
        return t;
    }
}
```

Real output (JDK 21):

```text
one segment, true speed 45 km/h, 200 pings (10% parked cars, 3% GPS glitches): mean 46.6, median 44.8, 10%-trimmed mean 43.1 km/h
jam alert = median of the last W minutes below 25 km/h; free flow ~50 km/h, a jam at 12 km/h starts at minute 60; 6 pings/min; 50 seeds:
  W =  1 min: false-alert minutes before the jam   33 (of 50 x 60), detected after 1.0 min on average, missed 0
  W =  3 min: false-alert minutes before the jam    0 (of 50 x 60), detected after 2.0 min on average, missed 0
  W =  5 min: false-alert minutes before the jam    0 (of 50 x 60), detected after 3.0 min on average, missed 0
  W = 15 min: false-alert minutes before the jam    0 (of 50 x 60), detected after 7.7 min on average, missed 0
trip: leave at minute 21; the jam on route A started at minute 20 and the live system (W = 5) knows at minute 23
  plan from free-flow speeds:   route A, ETA minute 33.0, arrives 41.8
  live speeds, only at the start: route A, ETA minute 33.0, arrives 41.8
  live speeds, re-checked at J:   switches at minute 24.6: arrives 36.6
  history ("this road jams at this hour"): route B from the start, ETA minute 36.6, arrives 36.6
```

- **Robust speeds:** with 10 % parked cars and 3 % GPS glitches, the **median (44.8) was closest to the true 45 km/h**; the mean (46.6) was pulled up by the glitches, and a 10 %-trimmed mean (43.1) cut all the parked cars but also good fast pings. The median is cheap and needs no tuning.
- **The window trade-off:** a 1-minute window gave **33 false-alert minutes** over 50 hours of free flow but detected the jam in ~1 minute; 3- and 5-minute windows had **no false alerts** and detected in ~2 and ~3 minutes; a 15-minute window took ~7.7 minutes. Pick the shortest window that's quiet enough; weight by how many pings you have.
- **The trip:** leaving at minute 21, one minute after the jam began, the free-flow plan and "live data at the start only" both said **ETA 33.0** but arrived at **41.8** (the jam wasn't known yet). **Re-checking at the junction** switched routes and arrived at **36.6**; **historical profiles** ("this road jams at this hour") picked the other route from the start, with an honest ETA of 36.6.
- **Real ETAs** combine history (by segment, day and time slot), live speeds weighted by how fresh and how many, and, as I know it, machine-learned models trained on past trips; they also predict how a jam will **evolve** by the time you reach it.
- **Rerouting** is a cheap re-run of the search from the current position every minute or so, plus a rule like "switch only if it saves more than X minutes" so the app doesn't flip-flop.

## 12. Deep dive: from GPS points to roads (map matching, as I know it, not run)
> **In one line:** a GPS point can be 10–30 m off, so you snap a **sequence** of points to the most likely path of connected roads, not each point to its nearest road.
>
> **Picture:** footprints in the snow: one print could be on either path, but the trail shows which path the walker took.

- **Nearest road per point** fails at parallel roads, overpasses and junctions.
- **Hidden Markov model matching (as I know it, the standard approach):** candidate roads near each point (emission: distance), transitions between candidates favouring route distance ≈ straight-line distance; the Viterbi algorithm picks the best sequence.
- Matched pings give per-segment travel times; **privacy:** drop identities early, aggregate before storing, trim the start and end of trips (homes), keep raw data briefly.

## 13. Deep dive: map data and updates
> **In one line:** map data comes from many sources and is compiled into versioned releases: new tiles, a new graph, new precomputation, rolled out gradually.
>
> **Picture:** a new edition of the atlas printed each week, with urgent stickers for closed roads in between.

- **Sources:** licensed data, satellite and street imagery, user reports, open data (OpenStreetMap), fleet GPS traces revealing new roads (as I know it).
- **Releases:** compile → validate (connectivity, no impossible turns) → render tiles → build graph + precomputation → canary → roll out by region. Tile URLs carry the version.
- **Urgent changes** (closures, accidents) go through the **live layer** as weight overrides (an edge with infinite weight), not a full rebuild.

## 14. Failures
> **In one line:** the map keeps working from caches; routing degrades to historical speeds; traffic degrades to "no live data".
>
> **Picture:** if the radio dies, you still have the paper map and yesterday's experience.

| Failure | What happens | Mitigation |
|---|---|---|
| CDN region down | slow tiles | multi-CDN, the phone cache, offline areas |
| Tile storage slow | cache misses slow | long-lived immutable tiles, warm the CDN for a new version |
| Route server crashes | requests in flight fail | stateless per request; retries to another replica; navigation session state replicated or rebuilt from the client |
| Live traffic pipeline lags | stale speeds | fall back to historical profiles; show traffic "as of" time |
| Bad map release | wrong routes (a closed bridge open) | validation, canary by region, quick rollback by version |
| Ping flood from one area (event, bug) | stream partitions hot | partition by region, back-pressure, sampling |
| Phone offline | no new tiles or routes | downloaded regions with an on-device graph and router |

## 15. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the map drawer.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `PriorityQueue` with `Comparator.comparingDouble` | a binary heap; Dijkstra's frontier with "lazy deletion" (stale entries skipped) | decrease-key in a Fibonacci heap | O(log n) per push/poll |
| `int[][] adj`, `long[][] wt` | adjacency arrays per node (like CSR) | `List<List<Edge>>` | less memory, better cache use |
| `Math.hypot(dx, dy)` | √(dx² + dy²) without overflow | `Math.sqrt(dx*dx + dy*dy)` | O(1) |
| `Math.ceil(km / kmh * 3_600_000)` | rounds travel time up so the heuristic stays a lower bound | - | O(1) |
| `Math.log`, `Math.tan`, `Math.toRadians` | the Web Mercator y formula | lookup tables | O(1) |
| bit tests `(x & m) != 0` | one quadkey digit per zoom from the bits of x and y | string formatting of base 4 | O(z) |
| `LinkedHashMap(16, 0.75f, true)` + `removeEldestEntry` | an LRU cache in access order | a hash map + linked list | O(1) |
| `Collections.sort` + middle element | the median | a selection algorithm (O(n)) | O(n log n) |
| `new Random(seed)`, `nextGaussian()` | repeatable noise (normal distribution) | recorded data | O(1) |

## 16. Common mistakes
> **In one line:** what goes wrong in interviews and in production.
>
> **Picture:** the wrong turns on the map.

1. Rendering map images per request instead of serving cacheable tiles.
2. Using distance instead of travel time as the edge weight.
3. Plain Dijkstra over a continent per request.
4. An A* heuristic that can overestimate (wrong routes, silently).
5. Using the mean of raw pings (parked cars and glitches).
6. Live data only at departure: no re-checks while driving.
7. Ignoring history: the ETA is only right for "now", not for when you get there.
8. Storing raw location traces forever with user ids.
9. Tile URLs without a version (caches serve a mix of old and new maps).
10. Snapping each GPS point to its nearest road.
11. Rerouting on every tiny gain (flip-flopping routes).
12. Forgetting turn restrictions and one-way streets in the graph.

## 17. Every-corner checklist
> **In one line:** questions to ask before you say "done".
>
> **Picture:** the pre-trip checklist.

- Tiles: zoom levels, raster or vector, CDN, phone cache, versioned URLs, offline regions?
- Graph: travel-time weights, one-ways, turn restrictions, ferries and tolls, memory per region?
- Routing: A*/bidirectional for short trips; CH/CRP for long ones; alternatives; how weights change with traffic?
- Traffic: map matching, robust aggregation, window length, freshness, fallback to history?
- ETA: history + live + prediction; accuracy measured against real arrivals?
- Navigation: re-check cadence, reroute threshold, off-route detection?
- Privacy, data retention, map releases and rollback?

## 18. Interview questions with answers
> **In one line:** short answers for the maps round.
>
> **Picture:** the whiteboard round.

1. **How do you serve the map?** Pre-rendered (or vector) tiles by z/x/y from object storage through a CDN, cached on the phone.
2. **What's a quadkey?** A base-4 tile address, one digit per zoom; prefixes are parents, which makes area queries prefix scans.
3. **How do you find the fastest route?** Shortest path on travel-time weights: A* or bidirectional Dijkstra for short trips, a precomputed hierarchy (CH/CRP) for long ones.
4. **When is A\* exact?** When the heuristic never overestimates (straight-line distance ÷ the top speed).
5. **Why not Dijkstra everywhere?** Work grows with the area searched; on a continent that's millions of nodes per query.
6. **How do you handle traffic?** Pings → map matching → median speed per segment in a short window → live weights, blended with history.
7. **How does the ETA know about future traffic?** Historical profiles per time slot and predictive models for when you'll reach each segment.
8. **How do you reroute?** Re-run the search from the current position periodically; switch only if the gain beats a threshold.
9. **How big is the data?** ~69 billion tiles at zoom 18; hundreds of TB of tiles; a graph of ~10⁹ nodes, ~100+ GB.
10. **How do you update the map?** Versioned releases (tiles + graph + precomputation) rolled out by region; urgent closures through the live layer.
11. **How do you protect privacy?** Aggregate and anonymise pings, trim trip ends, short retention.
12. **How does offline mode work?** Download tiles and a regional graph; route on the phone; sync when back online.

## 19. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the navigation team's incident notebook.

1. **Routes avoid a new motorway that opened last week.** Map release lag: use fleet traces to detect new roads; faster release cadence for road changes.
2. **The app shows a jam on an empty road at 3 am.** A few parked cars dominate the window: medians, minimum sample counts, history as a prior.
3. **ETAs are always 10 % optimistic at rush hour.** Live speeds are "now" but you'll be on later segments later: predict speeds at the time you'll reach each segment.
4. **Long-distance routes time out after a traffic update.** Precomputation rebuilt globally: use a cell-based scheme where only changed cells are recomputed.
5. **A stadium event floods one region's ping partition.** Partition by finer regions, sample, apply back-pressure.
6. **Users see half old, half new map.** Unversioned tile URLs with CDN caching: version the URLs.
7. **Navigation keeps switching between two routes.** No reroute threshold or hysteresis.
8. **Cars are routed through a closed bridge.** The closure only went into the next weekly release: add live closures as weight overrides.

## 20. Practice tasks
> **In one line:** the practice set is [day-31-practice-problems.md](day-31-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A: estimates (tile storage by zoom, phone cache sizing, a routing fleet). Part B: designs (offline maps, a ride-hailing ETA service, transit routing). Part C: Java problems on tile math and quadkeys, Dijkstra with turn restrictions, A* admissibility, robust segment speeds, ETAs along a route with time slots, and reroute decisions with a threshold.

## 21. Quick revision
> **In one line:** maps on one card.
>
> **Picture:** the sticky note on the dashboard.

- Tiles: z/x/y (Web Mercator), quadkey prefixes, versioned URLs, CDN + phone cache; ~40–54 tiles per screen.
- Graph: travel-time weights; A* (admissible h) and bidirectional for short trips; CH/CRP/ALT for long ones.
- Traffic: map matching → median per segment over a few minutes → live weights + history; jam alerts trade false alarms for delay.
- ETA: history + live + prediction; re-check en route with a reroute threshold.
- Privacy and versioned map releases; degrade to cached tiles and historical speeds.
