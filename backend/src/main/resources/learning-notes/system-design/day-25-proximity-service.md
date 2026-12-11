# System Design Day 25: Design a proximity service: "places near me" (requirements, estimates, API, data model, high-level design, why a plain index on latitude and longitude is not enough, geohash with real encodings and cell sizes, the boundary problem and neighbour cells, quadtrees, a measured comparison of brute force vs geohash vs quadtree on 1,000,000 places, choosing the precision from the radius, ranking, caching, sharding and replication, updates, moving objects, failures)

**Goal:**
- Design the search behind "restaurants within 1 km of me" for **200 million places** and **tens of thousands of searches per second**, with results in under ~100 ms.
- Understand the two classic spatial indexes, **geohash** (turn a location into a string whose prefix is a box) and the **quadtree** (split dense areas into four, again and again), how each answers a radius query, and their traps (the **boundary problem**, uneven density).
- Size it, and handle the follow-ups: ranking, caching, updates, and things that move (drivers, friends).

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 with fixed inputs or fixed random seeds, and the real outputs are pasted under it: the estimates; a geohash encoder checked against the well-known example value `u4pruydqqvj` for (57.64911, 10.40744), cell sizes for precisions 1-9, and the equator/prime-meridian edge case; and one program that indexes 1,000,000 synthetic places in a Bengaluru-sized box (70% clustered in five busy areas) with geohash cells and a quadtree, then answers three radius queries and compares the results with brute force (identical counts every time).
- Facts quoted from memory, not re-read online today: geohash's base-32 alphabet and bit interleaving (longitude first); Google's S2 and Uber's H3 cell systems; PostGIS and Redis `GEOSEARCH` (which uses geohash-like 52-bit scores in a sorted set), as I know them.
- Builds on [Day 3](day-03-caching.md) (caching), [Day 4](day-04-databases-at-scale.md) (sharding, replicas) and [Day 16](day-16-ride-sharing.md) (moving drivers).

---

## 1. The problem
> **In one line:** given where I am and a radius, return the nearby places, ranked, fast.
>
> **Picture:** a huge city map pinned with 200 million coloured pins; someone points at a spot and asks "which pins are within one finger-width?" thousands of times a second.

Why it's hard:
- A normal index sorts by **one** value. Location is **two** values (latitude, longitude); "near" in 2-D doesn't match "near" in either sorted list on its own.
- Density is very uneven: one block of a city centre has more places than a whole rural district.
- Distances on a sphere aren't straight lines; a degree of longitude shrinks towards the poles.

## 2. Key definitions
> **In one line:** the words this day uses, in plain language.
>
> **Picture:** the legend printed in the corner of the map.

| Term | Meaning in plain words |
|---|---|
| Latitude / longitude | north-south / east-west position in degrees (−90..90, −180..180) |
| Haversine distance | the great-circle distance between two points on a sphere |
| Bounding box | the rectangle of latitude/longitude that contains the search circle |
| Geohash | a string that names a box on the map; each extra character makes the box ~32× smaller |
| Precision | how many geohash characters are used |
| Neighbour cells | the 8 cells around a cell; needed when the circle crosses a cell edge |
| Boundary problem | two points can be metres apart but have different geohash prefixes |
| Quadtree | a tree where each node is a box split into 4 children when it holds too many points |
| Leaf capacity | how many points a quadtree leaf may hold before it splits |
| S2 / H3 | cell systems from Google (squares on a cube projected onto the sphere) and Uber (hexagons) |
| Candidate set | points from the index cells, checked with the exact distance afterwards |

## 3. Step 1: requirements
> **In one line:** agree on what is searched, how fast and how fresh.
>
> **Picture:** asking "which pins, how far, how quickly?" before drawing the map.

Functional:
- `search(lat, lng, radius, filters)` → nearby places (id, name, distance, rating), radius 0.5-20 km, at most ~100 results, paged.
- Place owners add, update or remove places; changes visible within minutes (not seconds).
- Show place details on tap.

Non-functional:
- p99 search latency < 100 ms; high availability (read-heavy, eventual consistency is fine).
- 200 million places worldwide; ~100 million daily users.

Out of scope (say so): routing and maps tiles, reviews, live-moving objects (§15 covers what changes).

## 4. Step 2: estimates
> **In one line:** turn users and places into queries per second and index size.
>
> **Picture:** counting pins and pointing fingers before buying shelves.

```java
public class ProximityEstimates {                                               // a "places near me" service like Yelp or Google Maps search
    public static void main(String[] a) {
        long places = 200_000_000L, dau = 100_000_000L, searchesPerUser = 5; int bytesPerPlace = 1_000, bytesIndexRow = 8 + 12 + 8; // id, geohash, lat/lng as floats
        double qps = dau * searchesPerUser / 86_400.0;
        System.out.printf("searches: %,d users x %d / 86,400 s = %,.0f/s average, ~%,.0f/s at a 5x peak%n", dau, searchesPerUser, qps, qps * 5);
        System.out.printf("place details: %,d x %,d B = %.0f GB (a normal sharded database)%n", places, bytesPerPlace, places * (double) bytesPerPlace / 1e9);
        System.out.printf("location index: %,d x %d B = %.1f GB, fits in RAM on every search server (replicate, don't shard)%n", places, bytesIndexRow, places * (double) bytesIndexRow / 1e9);
        System.out.printf("writes: places change rarely, ~%,d updates/day = %.1f/s: rebuild or update the index in the background%n", places / 100, places / 100 / 86_400.0);
    }
}
```

Real output (JDK 21):

```text
searches: 100,000,000 users x 5 / 86,400 s = 5,787/s average, ~28,935/s at a 5x peak
place details: 200,000,000 x 1,000 B = 200 GB (a normal sharded database)
location index: 200,000,000 x 28 B = 5.6 GB, fits in RAM on every search server (replicate, don't shard)
writes: places change rarely, ~2,000,000 updates/day = 23.1/s: rebuild or update the index in the background
```

What the numbers say:
- ~6,000 searches/s average and ~30,000 at peak: **read-heavy**; writes are tiny (~23/s).
- The **location index** (id, cell, coordinates) is only ~6 GB: it fits in memory on every search server, so **replicate it** instead of sharding it; only the 200 GB of place details need a sharded store.

## 5. Step 3: the API
> **In one line:** one search endpoint and a few CRUD endpoints for owners.
>
> **Picture:** the counter where people point at the map, and the side door for shop owners.

```text
GET  /v1/search/nearby?lat=12.9756&lng=77.6067&radius_m=1000&category=cafe&limit=20&page_token=...
     -> {places:[{id, name, lat, lng, distance_m, rating}], next_page_token}
GET  /v1/places/{id}                      -> full details
POST /v1/places                           {name, lat, lng, category, ...}   -> 201 {id}
PATCH/DELETE /v1/places/{id}
```

## 6. Step 4: the data model
> **In one line:** a place table (sharded by id) and a location index keyed by cell.
>
> **Picture:** a filing cabinet of shop cards, and a wall of pigeonholes labelled by map square.

| Store | Key | Contents |
|---|---|---|
| Places DB (sharded by place id) | place_id | name, address, lat, lng, category, hours, rating, updated_at |
| Location index (in memory, replicated) | geohash cell (e.g. precision 6) | list of (place_id, lat, lng, category) |
| Or: quadtree (in memory, built at startup) | node | box, children or a leaf list of (place_id, lat, lng) |
| Cache | place_id; popular (cell, filters) | details; result lists |

A SQL table with a geohash column also works for moderate scale: `CREATE INDEX ON places(geohash6)` and `WHERE geohash6 IN (...9 cells...)`.

## 7. Step 5: the high-level design
> **In one line:** a stateless search tier with the location index in memory, a details store, and a pipeline that rebuilds the index from place changes.
>
> **Picture:** many clerks each holding a full copy of the pigeonhole wall, and a back office that updates their copies every few minutes.

```text
client ──> API gateway ──> Search service (N replicas, location index in RAM)
                               │ cells for (lat, lng, radius) → candidates → exact distance → filter → rank
                               └──> Places details (cache → sharded DB) for the top results
owners ──> Place service ──> Places DB ──(change events, CDC)──> Index builder ──> new index snapshot ──> search replicas reload
```

## 8. Deep dive: why not just two B-tree indexes?
> **In one line:** an index on latitude finds a thin horizontal stripe of the whole world; an index on longitude finds a thin vertical stripe; their intersection is small, but finding it means reading both stripes.
>
> **Picture:** to find pins in one square, you'd first collect every pin in a world-wide row, then every pin in a world-wide column, and keep only those in both.

`WHERE lat BETWEEN a AND b AND lng BETWEEN c AND d` with separate indexes reads one stripe and filters (or intersects two large sets). A spatial index instead maps **2-D boxes to keys** so that one small range of keys = one small box.

## 9. Deep dive: geohash
> **In one line:** halve the longitude range, then the latitude range, again and again, writing 1 for "upper half" and 0 for "lower half"; every 5 bits become one base-32 character, so each prefix names a box.
>
> **Picture:** folding a paper map in half, then in half the other way, and so on; the sequence of folds is the address of the small square you end in.

Real run:

```java
public class Geohash {                                                          // encode latitude/longitude by halving the ranges, 5 bits per base-32 character
    static final String B32 = "0123456789bcdefghjkmnpqrstuvwxyz";               // no a, i, l, o
    static String encode(double lat, double lng, int len) {
        double[] la = {-90, 90}, lo = {-180, 180}; StringBuilder sb = new StringBuilder(); boolean even = true; int bits = 0, ch = 0;
        while (sb.length() < len) {
            double[] r = even ? lo : la; double v = even ? lng : lat, mid = (r[0] + r[1]) / 2;  // even bits split longitude, odd bits latitude
            if (v >= mid) { ch = (ch << 1) | 1; r[0] = mid; } else { ch <<= 1; r[1] = mid; }
            even = !even;
            if (++bits == 5) { sb.append(B32.charAt(ch)); bits = 0; ch = 0; }
        }
        return sb.toString();
    }
    static double[] box(String g) {                                             // {latMin, latMax, lngMin, lngMax}
        double[] la = {-90, 90}, lo = {-180, 180}; boolean even = true;
        for (char c : g.toCharArray()) { int d = B32.indexOf(c); for (int b = 4; b >= 0; b--) { double[] r = even ? lo : la; double mid = (r[0] + r[1]) / 2; if (((d >> b) & 1) == 1) r[0] = mid; else r[1] = mid; even = !even; } }
        return new double[]{la[0], la[1], lo[0], lo[1]};
    }
    public static void main(String[] a) {
        System.out.println("encode(57.64911, 10.40744, 11) = " + encode(57.64911, 10.40744, 11) + "   (the well-known example value is u4pruydqqvj)");
        System.out.println("Bengaluru MG Road (12.9756, 77.6067): " + encode(12.9756, 77.6067, 9));
        System.out.println("Cubbon Park (12.9763, 77.5929):       " + encode(12.9763, 77.5929, 9) + "   nearby places share a prefix");
        System.out.println("precision  cell size at the equator (lat x lng)");
        for (int p = 1; p <= 9; p++) { double[] b = box(encode(0.0001, 0.0001, p)); System.out.printf("   %d       %8.3f km x %8.3f km%n", p, (b[1] - b[0]) * 111.32, (b[3] - b[2]) * 111.32); }
        System.out.println("edge case: two points 22 m apart across the equator and prime meridian:");
        System.out.println("   (0.0001, 0.0001) -> " + encode(0.0001, 0.0001, 6) + "   (-0.0001, -0.0001) -> " + encode(-0.0001, -0.0001, 6) + "   no common prefix at all");
    }
}
```

Real output (JDK 21):

```text
encode(57.64911, 10.40744, 11) = u4pruydqqvj   (the well-known example value is u4pruydqqvj)
Bengaluru MG Road (12.9756, 77.6067): tdr1vfpkr
Cubbon Park (12.9763, 77.5929):       tdr1vdm2m   nearby places share a prefix
precision  cell size at the equator (lat x lng)
   1       5009.400 km x 5009.400 km
   2        626.175 km x 1252.350 km
   3        156.544 km x  156.544 km
   4         19.568 km x   39.136 km
   5          4.892 km x    4.892 km
   6          0.611 km x    1.223 km
   7          0.153 km x    0.153 km
   8          0.019 km x    0.038 km
   9          0.005 km x    0.005 km
edge case: two points 22 m apart across the equator and prime meridian:
   (0.0001, 0.0001) -> s00000   (-0.0001, -0.0001) -> 7zzzzz   no common prefix at all
```

Dry run of the first character for MG Road (12.9756, 77.6067):
1. Longitude in [−180, 180): mid 0 → 77.6 ≥ 0 → bit **1**, range [0, 180).
2. Latitude in [−90, 90): mid 0 → 12.98 ≥ 0 → bit **1**, range [0, 90).
3. Longitude mid 90 → 77.6 < 90 → bit **0**, range [0, 90).
4. Latitude mid 45 → bit **0**, range [0, 45).
5. Longitude mid 45 → 77.6 ≥ 45 → bit **1**.
Bits 11001 = 25 → the 26th character of `0123456789bcdefghjkmnpqrstuvwxyz` = **t**, matching `tdr1vfpkr`.

What it shows:
- The encoder reproduces the textbook example exactly.
- Each character divides the box by 32 (alternating 4×8 and 8×4): precision 5 ≈ 4.9 km, 6 ≈ 0.6 × 1.2 km, 7 ≈ 150 m.
- **Boundary problem:** two points 22 m apart across the equator and the prime meridian share **no** prefix (`s00000` vs `7zzzzz`). Inside a city the same thing happens at every cell edge. So a search must always look at the cell **and its 8 neighbours** (or all cells overlapping the search box), never at one prefix.

**Choosing the precision:** take the largest precision whose cell is at least as big as the radius, so the circle fits inside the 3×3 block: radius ≤ 0.6 km → precision 6; ≤ 5 km → precision 5; ≤ 20 km → 4. Keep a few precisions indexed (e.g. 4, 5, 6) and pick per query.

## 10. Deep dive: quadtrees
> **In one line:** start with one box for the whole area; whenever a box holds more than ~100 places, split it into four; dense city blocks get deep, small boxes and empty fields stay as one big box.
>
> **Picture:** a librarian who splits a shelf into four smaller shelves whenever it overflows.

- **Build:** insert points one by one; a leaf over capacity splits and pushes its points down. Built in memory at startup (200 M points take minutes, as I know it; so servers load a prebuilt snapshot or build before taking traffic).
- **Query:** walk down only into nodes whose box overlaps the search box, then check exact distances in the leaves.
- **Memory:** leaves end up about half full (the run in §11 has 1 M points in ~21,000 leaves, ~47 each), so 200 M places need ~4 M leaves and ~5.6 M nodes; at ~100 bytes per node that is ~0.6 GB plus the points.
- **Updates:** inserting and deleting is easy in one tree, but every replica must apply them; simpler: rebuild nightly and apply a small stream of changes.

## 11. Measured: brute force vs geohash vs quadtree
> **In one line:** both indexes return exactly the same places as brute force while checking about 17-750× fewer points.
>
> **Picture:** a robot measuring every pin vs one that looks only in the right pigeonholes.

1,000,000 synthetic places, 70% in five busy clusters:

```java
import java.util.*;                                                             // HashMap, ArrayList, Random

public class NearbySearch {                                                     // 1,000,000 places in a city: brute force vs geohash cells vs a quadtree
    static double km(double la1, double lo1, double la2, double lo2) {          // haversine distance on a 6,371 km sphere
        double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2), dp = p2 - p1, dl = Math.toRadians(lo2 - lo1);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * 6371 * Math.asin(Math.sqrt(h));
    }
    static final String B32 = "0123456789bcdefghjkmnpqrstuvwxyz";
    static String gh(double lat, double lng, int len) {                         // same as Geohash.encode
        double[] la = {-90, 90}, lo = {-180, 180}; StringBuilder sb = new StringBuilder(); boolean even = true; int bits = 0, ch = 0;
        while (sb.length() < len) { double[] r = even ? lo : la; double v = even ? lng : lat, mid = (r[0] + r[1]) / 2; if (v >= mid) { ch = ch << 1 | 1; r[0] = mid; } else { ch <<= 1; r[1] = mid; } even = !even; if (++bits == 5) { sb.append(B32.charAt(ch)); bits = 0; ch = 0; } }
        return sb.toString();
    }
    // ---------- a point quadtree: split a box into 4 when it holds more than CAP points ----------
    static final int CAP = 100;
    static class Node { double la0, la1, lo0, lo1; int[] pts = new int[CAP + 1]; int n = 0; Node[] kids; Node(double a, double b, double c, double d) { la0 = a; la1 = b; lo0 = c; lo1 = d; } }
    static double[] LAT, LNG; static int nodes = 1, leaves = 1, maxDepth = 0;
    static void insert(Node nd, int i, int depth) {
        while (nd.kids != null) { nd = child(nd, i); depth++; }
        nd.pts[nd.n++] = i; maxDepth = Math.max(maxDepth, depth);
        if (nd.n > CAP && depth < 30) {                                         // split: move this leaf's points into 4 children
            double mla = (nd.la0 + nd.la1) / 2, mlo = (nd.lo0 + nd.lo1) / 2;
            nd.kids = new Node[]{new Node(nd.la0, mla, nd.lo0, mlo), new Node(nd.la0, mla, mlo, nd.lo1), new Node(mla, nd.la1, nd.lo0, mlo), new Node(mla, nd.la1, mlo, nd.lo1)};
            nodes += 4; leaves += 3; int[] old = nd.pts; int cnt = nd.n; nd.pts = null; nd.n = 0;
            for (int k = 0; k < cnt; k++) insert(nd, old[k], depth);
        }
    }
    static Node child(Node nd, int i) { double mla = (nd.la0 + nd.la1) / 2, mlo = (nd.lo0 + nd.lo1) / 2; return nd.kids[(LAT[i] >= mla ? 2 : 0) + (LNG[i] >= mlo ? 1 : 0)]; }
    static int checked;
    static void query(Node nd, double la, double lo, double rKm, double dLat, double dLng, List<Integer> out) {
        if (la + dLat < nd.la0 || la - dLat > nd.la1 || lo + dLng < nd.lo0 || lo - dLng > nd.lo1) return;  // the search box misses this node
        if (nd.kids != null) { for (Node k : nd.kids) query(k, la, lo, rKm, dLat, dLng, out); return; }
        for (int k = 0; k < nd.n; k++) { checked++; int i = nd.pts[k]; if (km(la, lo, LAT[i], LNG[i]) <= rKm) out.add(i); }
    }
    public static void main(String[] a) {
        int n = 1_000_000; LAT = new double[n]; LNG = new double[n]; Random r = new Random(25);
        for (int i = 0; i < n; i++) {                                           // 70% clustered around 5 busy areas, 30% spread over the city box
            if (r.nextInt(10) < 7) { double[][] c = {{12.97, 77.60}, {12.93, 77.62}, {13.03, 77.59}, {12.91, 77.68}, {12.99, 77.70}}; double[] cc = c[r.nextInt(5)]; LAT[i] = cc[0] + r.nextGaussian() * 0.01; LNG[i] = cc[1] + r.nextGaussian() * 0.01; }
            else { LAT[i] = 12.80 + r.nextDouble() * 0.30; LNG[i] = 77.45 + r.nextDouble() * 0.35; }
        }
        Map<String, List<Integer>> cells = new HashMap<>(); int prec = 6;
        for (int i = 0; i < n; i++) cells.computeIfAbsent(gh(LAT[i], LNG[i], prec), k -> new ArrayList<>()).add(i);
        Node root = new Node(12.7, 13.2, 77.3, 77.9); for (int i = 0; i < n; i++) insert(root, i, 0);
        System.out.printf("index: %,d geohash-%d cells; quadtree %,d nodes, %,d leaves, depth %d (leaf capacity %d)%n", cells.size(), prec, nodes, leaves, maxDepth, CAP);
        double[][] qs = {{12.9756, 77.6067, 0.5}, {12.9756, 77.6067, 1.0}, {12.85, 77.50, 1.0}};
        for (double[] q : qs) {
            long t0 = System.nanoTime(); int brute = 0; for (int i = 0; i < n; i++) if (km(q[0], q[1], LAT[i], LNG[i]) <= q[2]) brute++; long t1 = System.nanoTime();
            double dLat = q[2] / 111.32, dLng = q[2] / (111.32 * Math.cos(Math.toRadians(q[0])));
            Set<String> look = new TreeSet<>();                                 // every precision-6 cell touched by the search box (here: the cell and its neighbours)
            for (double la = q[0] - dLat; la <= q[0] + dLat + 0.0055; la += 0.0054) for (double lo = q[1] - dLng; lo <= q[1] + dLng + 0.011; lo += 0.0109) look.add(gh(Math.min(la, q[0] + dLat), Math.min(lo, q[1] + dLng), prec));
            int cand = 0, hits = 0; for (String c : look) for (int i : cells.getOrDefault(c, List.of())) { cand++; if (km(q[0], q[1], LAT[i], LNG[i]) <= q[2]) hits++; } long t2 = System.nanoTime();
            checked = 0; List<Integer> res = new ArrayList<>(); query(root, q[0], q[1], q[2], dLat, dLng, res); long t3 = System.nanoTime();
            System.out.printf("query (%.4f, %.4f) r=%.1f km: brute force %,d found / %,d checked in %.1f ms; geohash %d cells: %,d found / %,d checked in %.2f ms; quadtree: %,d found / %,d checked in %.2f ms%n",
                q[0], q[1], q[2], brute, n, (t1 - t0) / 1e6, look.size(), hits, cand, (t2 - t1) / 1e6, res.size(), checked, (t3 - t2) / 1e6);
        }
    }
}
```

Real output (JDK 21):

```text
index: 1,815 geohash-6 cells; quadtree 28,181 nodes, 21,136 leaves, depth 10 (leaf capacity 100)
query (12.9756, 77.6067) r=0.5 km: brute force 9,797 found / 1,000,000 checked in 63.4 ms; geohash 4 cells: 9,797 found / 32,722 checked in 7.95 ms; quadtree: 9,797 found / 13,543 checked in 1.97 ms
query (12.9756, 77.6067) r=1.0 km: brute force 35,931 found / 1,000,000 checked in 64.0 ms; geohash 8 cells: 35,931 found / 58,827 checked in 10.58 ms; quadtree: 35,931 found / 46,232 checked in 5.82 ms
query (12.8500, 77.5000) r=1.0 km: brute force 746 found / 1,000,000 checked in 60.1 ms; geohash 12 cells: 746 found / 2,062 checked in 0.78 ms; quadtree: 746 found / 1,332 checked in 0.16 ms
```

What it shows:
- Every query returns **exactly the brute-force count**: the indexes only choose candidates; the exact distance check decides.
- In the busy centre (r = 0.5 km) geohash checks ~33,000 candidates and the quadtree ~13,500 (its leaves are smaller where the density is high). In the sparse suburb both check only a few thousand.
- Geohash cells have a **fixed size**, so in dense areas a cell holds too many points and in empty areas many cells are empty; the quadtree **adapts** to density. Geohash's advantages: it's just a string (works in any key-value store, easy to shard and cache), and updating one place changes one row.
- Real systems: Redis `GEOSEARCH` (geohash-like scores in a sorted set), PostGIS (R-trees via GiST), Elasticsearch `geo_distance`, S2 cells (Google), H3 hexagons (Uber: every neighbour is the same distance away, which helps with "k rings").

## 12. Deep dive: ranking, filters and pagination
> **In one line:** the index finds candidates; ranking decides what the user sees.
>
> **Picture:** the pigeonholes give you a stack of cards; you sort them by "good and close".

- Filter by category and open-now on the candidates (keep these fields in the index entry so no details lookup is needed).
- Score = f(distance, rating, popularity, personalisation); a simple start: `rating × e^(−distance / 1 km)`.
- If too few results: widen the radius (next precision down) and repeat; cap at the maximum radius.
- **Pagination:** return a token with the query and the last score/id; the index is a snapshot, so results stay stable for a few minutes.

## 13. Deep dive: caching, sharding and replication
> **In one line:** the small index is replicated everywhere; details are sharded and cached; popular cells are cached.
>
> **Picture:** every clerk has a copy of the wall; the filing cabinet is split across rooms.

- **Index:** ~6 GB in RAM per search server; scale reads by adding replicas behind the load balancer. If it outgrows one machine, shard by **region** (geohash prefix of length 2-3), routing queries to the shards whose regions the search box touches.
- **Details:** sharded by place id; cache the hot ones (popular restaurants).
- **Result cache:** key = (geohash6 of the user, radius bucket, filters) for 1-5 minutes; many users in the same mall share an entry.
- **Multi-region:** each region holds its own copy of the index; place writes go to one primary and flow out by change events.

## 14. Deep dive: updates and freshness
> **In one line:** places change slowly, so rebuild the index from change events every few minutes instead of locking it for each write.
>
> **Picture:** the back office prints new pigeonhole labels every few minutes and hands them out.

- Owner writes go to the Places DB; CDC (Debezium-style) emits change events; the index builder applies them to a new snapshot (or a delta), and search replicas swap snapshots atomically (pointer swap).
- A removed place is filtered out of results by an "is active" check during the gap.
- Consistency: "visible within minutes" is the agreed requirement; an owner sees their own change at once by reading from the Places DB directly.

## 15. Moving objects and failures
> **In one line:** drivers and friends move every few seconds, so their index is kept differently.
>
> **Picture:** pins that slide around the map need a whiteboard, not a printed wall.

- **Moving objects:** keep `object → current cell` and `cell → set of objects` in an in-memory store (e.g. Redis sets per geohash6, or `GEOADD`), update every 4-5 s, expire stale entries (TTL), and query the 9 cells; shard by city ([Day 16](day-16-ride-sharing.md)).
- **Failures:** a search replica dies → the load balancer drops it, others serve (stateless apart from the snapshot). The index builder fails → replicas keep the last snapshot (stale but available). The details DB is slow → serve cached details and hide fields.
- **Hot spots:** a festival makes one cell very hot: cache it, and in a quadtree its leaves are already small.

## 16. Java built-ins used today, explained
> **In one line:** what the library calls in today's programs do inside, with equivalent code and cost.
>
> **Picture:** opening the back of the clock.

| Built-in | What it does inside | Equivalent idea | Cost |
|---|---|---|---|
| `Math.toRadians(d)` | `d × π / 180` | the same multiplication | O(1) |
| `Math.sin`, `Math.cos`, `Math.asin`, `Math.sqrt` | hardware or library approximations accurate to about 1 ulp | Taylor series with range reduction | O(1) |
| `Random.nextGaussian()` | the polar Box-Muller method: draws pairs in the unit circle and keeps one spare | Box-Muller with sin/cos | O(1) expected |
| `HashMap.computeIfAbsent(k, f)` | finds the bucket; if absent, calls f once and stores the result | `get`, then `put` if null | O(1) average |
| `StringBuilder.append(char)` | writes into a growable char array, doubling when full | an array + length | O(1) amortised |
| `TreeSet<String>` | red-black tree of cell names, keeps them unique and sorted | a `HashSet` (unsorted) | O(log n) |

Haversine in one line: `d = 2R × asin(√(sin²(Δφ/2) + cos φ1 × cos φ2 × sin²(Δλ/2)))`, R = 6,371 km.

## 17. Common mistakes
> **In one line:** the slips that lose marks or give wrong answers.
>
> **Picture:** the potholes on the road to a good design.

1. **Searching one geohash prefix.** Misses places just across the cell edge; always include neighbours.
2. **Treating degrees as kilometres.** One degree of longitude is 111 km at the equator but ~108 km in Bengaluru and 0 at the poles.
3. **Returning cell contents without the exact distance check.** Corners of cells are outside the circle.
4. **One fixed precision for every radius.** Either thousands of cells or huge candidate sets.
5. **Sharding the tiny index.** Every query then fans out; replicate it instead.
6. **Updating a shared in-memory tree on every write under a lock.** Use snapshots and deltas.
7. **Forgetting the date line and poles.** Boxes crossing ±180° longitude must be split into two.
8. **Using the same design for moving drivers.** They need a fast-updating store with TTLs.
9. **Ranking only by distance.** The closest place is rarely the best result.

## 18. Every-corner checklist
> **In one line:** questions to answer before you say "done".
>
> **Picture:** the pilot's checklist.

- How is the radius turned into cells (precision choice, neighbours, box)?
- Is every candidate checked with the exact distance?
- What happens in very dense and very empty areas?
- How big is the index, and is it replicated or sharded?
- How do updates reach the search servers, and how fresh must they be?
- How are results ranked, filtered and paged?
- What is cached, with what key and TTL?
- What about the date line, the poles, and invalid coordinates?
- What happens when a search server, the builder or the details DB fails?

## 19. Interview questions with answers
> **In one line:** short answers that show you understand the trade-offs.
>
> **Picture:** the whiteboard round.

1. **What is a geohash?** Interleaved halving of longitude and latitude, written in base 32; a prefix is a box, and longer = smaller.
2. **Why include neighbour cells?** Nearby points can be in a different cell with a different prefix (boundary problem).
3. **Geohash or quadtree?** Geohash: simple strings, works in any store, easy updates. Quadtree: adapts to density, fewer candidates in dense areas, but an in-memory structure to build and update.
4. **How do you pick the geohash length?** The cell should be at least the radius, so the circle fits in the 3×3 block.
5. **How big is the index for 200 M places?** ~30 bytes per entry → ~6 GB: fits in RAM; replicate.
6. **How do you shard if it doesn't fit?** By region (geohash prefix); a query touches the few shards its box overlaps.
7. **How do you handle a hot area?** Cache results per (cell, filters); quadtree leaves are already small there.
8. **How do updates propagate?** DB → CDC → index builder → new snapshot → replicas swap; minutes of delay.
9. **How does Redis do it?** `GEOADD` stores a 52-bit geohash-like score in a sorted set; `GEOSEARCH` scans the score ranges of the covering cells and filters by distance.
10. **What changes for moving drivers?** Frequent updates: object → cell maps in memory with TTLs, sharded by city.
11. **Why S2 or H3?** Better cell shapes on a sphere (no huge distortion near the poles); H3 hexagons have equal-distance neighbours.
12. **How do you page results?** A token with the query and the last (score, id); results come from a stable snapshot.

## 20. Scenario-based questions
> **In one line:** production stories and the fix.
>
> **Picture:** the on-call notebook.

1. **Users near a cell edge say a famous café is missing.** The search looked only at the user's cell. Search the 3×3 block (or every cell overlapping the bounding box).
2. **Search latency doubled in city centres only.** Geohash-6 cells there hold 50,000 places each. Use a finer precision for small radii in dense areas, or a quadtree.
3. **In New Zealand's Chatham Islands (near ±180°) nothing is found.** The bounding box crosses the date line; split it into two boxes.
4. **A newly added restaurant appears after 2 hours.** The index rebuild is hourly and failed once. Apply change events as deltas every minute and alert on builder lag.
5. **Memory on search servers grows after each reload.** Old snapshots are still referenced by long requests or never released; swap with a reference and let the old one be collected; watch heap after swap.
6. **One search replica returns different results.** It failed to load the newest snapshot; expose the snapshot version in metrics and take lagging replicas out of rotation.
7. **A marketing push sends 1 million users to one stadium.** One cell is hammered; the result cache for that cell absorbs it.
8. **Product wants "drivers near me" in the same service.** Different update rate; build a separate moving-objects service with TTLs.

## 21. Practice tasks
> **In one line:** the 12-problem set is [day-25-practice-problems.md](day-25-practice-problems.md).
>
> **Picture:** the gym after the lecture.

- Part A (estimates), Part B (designs with model answers) and Part C (Java: geohash encode, decoding a geohash to its box for a point-in-cell test, the 8 neighbours of a cell, every cell covering a search box, a quadtree's leaves and depth, ranking by score with a radius cap).

## 22. Quick revision
> **In one line:** proximity search on one card.
>
> **Picture:** the sticky note on the monitor.

- Location index is small: replicate it in RAM; shard only the details.
- Geohash: interleave lng/lat halvings, base 32; prefix = box; search the cell + 8 neighbours; choose precision from the radius.
- Quadtree: split boxes over ~100 points; adapts to density; build in memory, reload snapshots.
- Always filter candidates by the exact (haversine) distance.
- Updates via CDC to snapshots (minutes); moving objects need a separate fast store with TTLs.
