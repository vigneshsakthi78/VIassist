# System Design Day 16: Design a ride-sharing service, like Uber or Lyft (requirements, estimates, API, data model, live driver locations, a geospatial grid index, hexagons and H3, matching riders to drivers, the location pipeline, dispatch offers and the trip state machine, surge pricing, ETAs on a road graph, payments, consistency, cities and failures)

**Goal:**
- Design a service where a rider asks for a car, the system finds a nearby available driver within seconds, both see each other move on the map, and the trip is priced, tracked and paid.
- Work through what makes it hard: hundreds of thousands of location updates a second, "who is near this point?" queries, fair and fast matching, never giving one driver two trips, pricing that reacts to demand, and ETAs on real roads.
- Size it and know what fails first.

**How this was verified, honestly:**
- Every program is plain Java run with JDK 21 on fixed inputs, with real outputs pasted under it; the estimates, grid searches, ring sizes, matchings, offer timelines, surge multipliers and shortest paths were recomputed in Python.
- Facts were read on 5 Dec 2026 (IST) from **the H3 documentation's resolution table** (H3 is the hexagonal grid Uber open-sourced; every hexagon has 7 children at the next finer resolution; there are always exactly 12 pentagons; resolution r has 2 + 120 × 7^r cells; average hexagon area is 5.161 km² at resolution 7, 0.737 km² at resolution 8 and 0.105 km² at resolution 9, with average edges of 1.406 km, 0.531 km and 0.201 km).
- Other numbers (how often drivers report, trip counts, prices) are labelled assumptions.

---

## 1. The problem
> **In one line:** riders request rides from where they are; the system tracks every online driver's live location, finds the best available driver near the rider, offers them the trip, tracks the trip on both phones, prices it (more when demand outstrips supply), and charges the rider and pays the driver.
>
> **Picture:** a taxi control room with a giant city map: every taxi is a moving pin, a call comes in, the dispatcher looks at the pins around the caller, radios the best one, and watches both until the drop-off.

Without care, "find drivers near me" scans every driver in the city, two riders get the same driver, the map lags by half a minute, and prices stay flat while a stadium empties. The hard parts are a constantly changing geospatial index, matching under contention, and a trip state machine that survives flaky phones.

## 2. Key definitions
> **In one line:** the vocabulary for this design.
>
> **Picture:** the control room's glossary.

| Term | Meaning in plain words |
|---|---|
| Location update | A driver's phone reports (latitude, longitude, heading, speed, time) every few seconds. |
| Geospatial index | A structure that answers "which drivers are near this point?" quickly (grid cells, geohash, quadtree, H3). |
| Cell | One tile of a grid laid over the map; drivers are bucketed by cell. |
| k-ring | A cell plus all cells within k steps of it (H3's name for "neighbours out to distance k"). |
| ETA | Estimated time of arrival along real roads, not straight-line distance. |
| Matching / dispatch | Choosing which driver gets which request, then offering it to the driver. |
| Offer | "Accept this trip?" sent to one driver with a short timeout. |
| Trip state | requested → matched → driver arriving → in progress → completed (or cancelled). |
| Surge | A price multiplier for an area when demand exceeds supply. |
| Supply / demand | Available drivers / open requests in an area over a short window. |

## 3. Step 1: requirements
> **In one line:** request a ride, see nearby cars and an upfront price, get matched in seconds, track the driver live, trip tracking, payment and ratings; drivers go online, receive offers, navigate; low latency, no double assignment, works city by city at millions of trips a day.
>
> **Picture:** the control room's promise: a car within seconds, no taxi sent to two callers, and a fair meter.

**Functional:**
1. Rider: see nearby cars and ETA, get a price, request, cancel, track the driver, pay, rate.
2. Driver: go online/offline, stream location, receive and accept/decline offers, navigate, start and end trips.
3. Matching: find the best available driver for each request (by ETA, not just distance).
4. Pricing: upfront fare from route distance and time, with surge when demand is high.
5. Trip history, receipts, support.

**Non-functional:**
- **Latency:** match within a few seconds; map updates every few seconds; nearby-drivers query in tens of milliseconds.
- **Consistency:** a driver is never assigned two trips; a trip is never lost or charged twice.
- **Availability:** a city keeps working if one data centre fails; phones on bad networks recover.
- **Scale:** 25 million trips a day, 1.5 million drivers online at peak.
- **Locality:** almost all traffic is local to a city, which is the natural unit of sharding.

**Out of scope:** the maps and routing engine internals (we'll use a simple shortest path), driver onboarding, fraud models.

## 4. Step 2: estimates
> **In one line:** 375,000 location updates per second at peak (37.5 MB/s) dwarf everything else; ride requests are only about 900 per second at peak; live locations fit in a few hundred MB of memory; location history is about 1.3 TB a day.
>
> **Picture:** the control room hears a constant hiss of radio pings and only an occasional phone call.

Assumptions: 25 million trips a day; peak 3 × average; 1.5 million drivers online at peak, 600,000 on average; each online driver reports every 4 seconds with about 100 bytes; a live record is 200 bytes in memory (with index overhead); a trip record is 2 KB; each request triggers a nearby-drivers search plus about 10 ETA calculations.

```java
public class Estimate {                                                         // ride-sharing sizing
    public static void main(String[] args) {                                    // assumptions in the text above
        double peakDrivers = 1.5e6, avgDrivers = 600_000, every = 4;            // online drivers; seconds between reports
        double ups = peakDrivers / every;                                       // updates per second at peak
        System.out.printf("location updates: %,.0f/s at peak = %.1f MB/s%n", ups, ups * 100 / 1e6); // the firehose
        double trips = 25e6, avg = trips / 86_400;                              // trips per day and per second
        System.out.printf("ride requests: %,.0f/s average, %,.0f/s peak; ETA calculations %,.0f/s at peak%n", avg, avg * 3, avg * 3 * 10); // the calls
        System.out.printf("live locations in memory: %.0f MB%n", peakDrivers * 200 / 1e6); // the index
        System.out.printf("location history: %.2f TB/day; trips: %.0f GB/day%n", avgDrivers * 86_400 / every * 100 / 1e12, trips * 2_000 / 1e9); // storage
    }                                                                           // end main
}                                                                               // end class
```

```text
location updates: 375,000/s at peak = 37.5 MB/s
ride requests: 289/s average, 868/s peak; ETA calculations 8,681/s at peak
live locations in memory: 300 MB
location history: 1.30 TB/day; trips: 50 GB/day
```

What the numbers decide: the **write rate of locations** is the core load, but each update is tiny and only the latest one matters for matching, so live locations live **in memory** (sharded by city and cell), not in a database; history goes to a log and cheap storage. Requests are few, so matching can afford careful work (ETAs, batching). Everything is per city, so a city's data fits on a handful of machines.

## 5. Step 3: the API
> **In one line:** drivers stream locations over a persistent connection; riders get nearby cars and a fare quote, request a trip with an idempotency key, and receive trip updates by push; drivers answer offers.
>
> **Picture:** taxis keep their radios open; callers phone in once, and the control room calls them back.

```text
Driver (WebSocket or gRPC stream):  {lat, lng, heading, speed, ts, status: available|on_trip|offline}  every ~4 s
GET  /v1/nearby?lat=..&lng=..&product=standard        -> [{driver_pos (fuzzed), eta_s}]
POST /v1/quotes {pickup, dropoff, product}             -> {quote_id, fare, surge: 1.4, expires_at}
POST /v1/trips  {quote_id, idempotency_key}            -> 202 {trip_id, status: "requested"}
POST /v1/trips/{id}/cancel
Server -> driver:  offer {trip_id, pickup, eta, fare, expires_in: 15}
POST /v1/offers/{trip_id}/accept | decline             (driver)
POST /v1/trips/{id}/arrived | start | complete         (driver)
Server -> rider:   trip updates {status, driver_pos, eta} (push + live connection)
```

## 6. Step 4: the data model
> **In one line:** live driver state in memory keyed by driver and indexed by cell; trips in a sharded, strongly consistent database keyed by trip id; location history in a log and object storage; quotes and surge per cell in a cache.
>
> **Picture:** the moving pins on the board, the call ledger, and the tapes of every radio ping.

| Data | Store | Key and shape | Notes |
|---|---|---|---|
| Live driver state | In-memory, sharded by city/cell (Redis-like or custom) | `driver → {lat, lng, cell, status, ts, trip_id}`; `cell → set of drivers` | TTL: drop drivers silent for 30 s |
| Trips | SQL / strongly consistent store, sharded by trip or city | `trip_id → {rider, driver, status, pickup, dropoff, quote, times}` | State transitions with compare-and-set |
| Driver assignment | Same store | `driver → current trip_id or null` | The guard against double assignment |
| Quotes | Cache with TTL | `quote_id → {fare, surge, route, expires}` | Price is locked when the rider requests |
| Surge | Cache, recomputed every minute | `cell → multiplier` | Per product |
| Location history | Kafka → object storage | `(driver, ts) → point` | Trip receipts, disputes, ETA training |
| Users, payments, ratings | SQL | per user | Standard |

## 7. Step 5: the high-level design
> **In one line:** driver phones stream to location gateways that update an in-memory geo index per city; a rider request goes to the trip service, which asks a matching service for candidates (nearby available drivers, ranked by ETA from a routing service), offers the trip, and records each state change; pricing computes quotes and surge from supply and demand per cell.
>
> **Picture:** radio receivers update the pin board; the call desk asks the dispatcher for the best pin, radios it, and writes each step in the ledger; an economist watches pins and calls per district and adjusts the fare board.

```text
 driver apps ──stream──► Location gateways ──► Geo index (in memory, per city, by cell) ◄── nearby / candidates
                               │                          ▲
                               └──► Kafka (locations) ──► history store, ETA models, surge supply counts
 rider app ──► API gateway ──► Pricing (route + surge) ──► quote
                       │
                       └──► Trip service (state machine, DB) ──► Matching / dispatch ──► Geo index (candidates)
                                     │                                 │
                                     │                                 └──► Routing / ETA service (road graph)
                                     └──► offers & updates via push / live connections to driver and rider
 Payments (after completion) ◄── Trip service;   Surge job: demand (requests) vs supply (available drivers) per cell, every minute
```

Everything is partitioned **by city** (or region within a big city): a city's gateways, geo index, matching and surge run together, so a request never needs data from another continent.

## 8. Deep dive: finding nearby drivers with a grid
> **In one line:** bucket drivers by grid cell; to find the N nearest available drivers, search the rider's cell, then rings of cells around it, and stop only when the N-th best distance found is no farther than the closest point any unsearched ring could hold.
>
> **Picture:** look for taxis on your own block first, then the blocks around it, and stop only when no unchecked block could hide a closer taxi.

A city plane in kilometres with 1 km cells; the rider is at (2.9, 2.5) and wants the 3 nearest available drivers. Driver G is on a trip and doesn't count:

```java
import java.util.*;                                                             // lists, maps

public class GridIndex {                                                        // ring search over grid cells
    static String[] drivers = {"B 2.5 2.9 available", "C 3.1 2.5 available", "E 1.2 1.1 available", // name x y status
                               "F 1.05 3.9 available", "D 4.05 2.5 available", "G 2.95 2.45 on_trip", "H 7.5 7.5 available"}; // the rest

    public static void main(String[] args) {                                    // naive vs correct stopping
        double rx = 2.9, ry = 2.5; int n = 3, cx = (int) rx, cy = (int) ry;     // rider, wanted count, rider's cell
        Map<String, List<String[]>> cells = new HashMap<>();                    // "x,y" -> drivers in that cell
        for (String d : drivers) { String[] p = d.split(" "); cells.computeIfAbsent((int) Double.parseDouble(p[1]) + "," + (int) Double.parseDouble(p[2]), k -> new ArrayList<>()).add(p); } // bucket by cell
        List<double[]> found = new ArrayList<>(); List<String> names = new ArrayList<>(); // candidates {distance, index}
        boolean naiveReported = false;                                          // print the naive answer once
        for (int k = 0; k <= 10; k++) {                                         // ring k around the rider's cell
            int scanned = 0;                                                    // cells in this ring
            for (int x = cx - k; x <= cx + k; x++) for (int y = cy - k; y <= cy + k; y++) { // the square of side 2k+1
                if (Math.max(Math.abs(x - cx), Math.abs(y - cy)) != k) continue; // only the ring's border cells
                scanned++;                                                      // count it
                for (String[] p : cells.getOrDefault(x + "," + y, List.of())) { // drivers in that cell
                    if (!p[3].equals("available")) continue;                    // busy drivers can't take it
                    double d = Math.hypot(Double.parseDouble(p[1]) - rx, Double.parseDouble(p[2]) - ry); // straight-line km
                    found.add(new double[]{d, names.size()}); names.add(p[0]);  // remember it
                }                                                               // end drivers
            }                                                                   // end cells
            found.sort(Comparator.comparingDouble(a -> a[0]));                  // nearest first
            StringBuilder top = new StringBuilder();                            // the current best n
            for (int i = 0; i < Math.min(n, found.size()); i++) top.append(String.format("%s %.2f  ", names.get((int) found.get(i)[1]), found.get(i)[0])); // name and km
            System.out.printf("ring %d: %d cells, %d candidates, best: %s%n", k, scanned, found.size(), top.toString().trim()); // progress
            if (!naiveReported && found.size() >= n) { System.out.println("  naive stop here (has 3): " + top.toString().trim()); naiveReported = true; } // the mistake
            if (found.size() >= n && found.get(n - 1)[0] <= k * 1.0) { System.out.printf("  correct stop: 3rd best %.2f km <= %d km (nearest point of ring %d)%n", found.get(n - 1)[0], k, k + 1); break; } // safe to stop
        }                                                                       // end rings
    }                                                                           // end main
}                                                                               // end class
```

```text
ring 0: 1 cells, 1 candidates, best: B 0.57
ring 1: 8 cells, 4 candidates, best: C 0.20  B 0.57  E 2.20
  naive stop here (has 3): C 0.20  B 0.57  E 2.20
ring 2: 16 cells, 5 candidates, best: C 0.20  B 0.57  D 1.15
  correct stop: 3rd best 1.15 km <= 2 km (nearest point of ring 3)
```

**Dry run:**

| Ring | New available drivers | Best 3 so far | 3rd best | Unsearched rings start at | Stop? |
|---|---|---|---|---|---|
| 0 | B (0.57) | B | – | 0 km | no (only 1) |
| 1 | C (0.20), E (2.20), F (2.32) | C, B, E | 2.20 | 1 km | no: a closer driver could be in ring 2 |
| 2 | D (1.15) | C, B, D | 1.15 | 2 km | **yes** |

The naive search stopped after ring 1 and offered E (2.20 km) instead of D (1.15 km). Notes:
- **Cell size** trades scanning work against precision: cells about the size of a typical pickup radius (a few hundred metres to a kilometre in cities) keep rings small.
- **Straight-line distance is only a filter:** a driver 300 m away across a river may be 10 minutes away; the matching step re-ranks candidates by road ETA (section 14).
- **Moving drivers change cells:** an update that crosses a cell boundary removes the driver from the old cell's set and adds them to the new one.
- **Alternatives:** geohash prefixes (strings, easy in key-value stores, but cells are rectangles with uneven neighbours at edges), quadtrees (adapt cell size to density, but rebalancing under constant movement is costly), and hexagons (next section).

## 9. Deep dive: hexagons and H3
> **In one line:** a hexagonal grid gives every cell 6 neighbours all at the same distance, so "rings" approximate circles well; H3 provides 16 resolutions where each hexagon has 7 children, and a k-ring has 1 + 3k(k + 1) cells.
>
> **Picture:** a honeycomb laid over the city: from any cell, every neighbouring cell is one equal step away, unlike a chessboard where a diagonal step is longer.

```java
public class H3Rings {                                                          // ring sizes and grid facts
    public static void main(String[] args) {                                    // numbers from the H3 resolution table
        double[] area = {5.161293360, 0.737327598, 0.105332513};                // average hexagon km² at resolutions 7, 8, 9
        double[] edge = {1.406475763, 0.531414010, 0.200786148};                // average edge km at resolutions 7, 8, 9
        for (int r = 7; r <= 9; r++) System.out.printf("res %d: %,d cells worldwide, %.3f km² each, edge %.3f km, neighbour centres %.3f km apart%n", r, 2 + 120 * (long) Math.pow(7, r), area[r - 7], edge[r - 7], Math.sqrt(3) * edge[r - 7]); // the grid
        for (int k = 0; k <= 3; k++) {                                          // ring sizes
            int cells = 1 + 3 * k * (k + 1);                                    // cells within k steps
            System.out.printf("k=%d: %2d cells = %6.2f km² at res 8, %5.2f km² at res 9%n", k, cells, cells * area[1], cells * area[2]); // area searched
        }                                                                       // end rings
        System.out.printf("square grid: 4 neighbours at 1.000 and 4 at %.3f cell widths; hexagons: 6 at the same distance%n", Math.sqrt(2)); // why hexagons
    }                                                                           // end main
}                                                                               // end class
```

```text
res 7: 98,825,162 cells worldwide, 5.161 km² each, edge 1.406 km, neighbour centres 2.436 km apart
res 8: 691,776,122 cells worldwide, 0.737 km² each, edge 0.531 km, neighbour centres 0.920 km apart
res 9: 4,842,432,842 cells worldwide, 0.105 km² each, edge 0.201 km, neighbour centres 0.348 km apart
k=0:  1 cells =   0.74 km² at res 8,  0.11 km² at res 9
k=1:  7 cells =   5.16 km² at res 8,  0.74 km² at res 9
k=2: 19 cells =  14.01 km² at res 8,  2.00 km² at res 9
k=3: 37 cells =  27.28 km² at res 8,  3.90 km² at res 9
square grid: 4 neighbours at 1.000 and 4 at 1.414 cell widths; hexagons: 6 at the same distance
```

- **Which resolution?** Resolution 9 (0.105 km², neighbours about 350 m apart) suits pickup searches in dense cities; resolution 7 or 8 suits surge pricing and demand forecasting areas (big enough to have meaningful counts).
- **Hierarchy:** each hexagon has 7 children at the next resolution, so counts can be rolled up (sum res-9 cells to get the approximate res-8 parent's count); the children don't exactly tile the parent, so roll-ups are approximate at the edges.
- **Pentagons:** each resolution has exactly 12 pentagons (needed to cover a sphere); H3 places them in oceans, so city logic rarely meets them, but code must not assume 6 neighbours everywhere.
- **Index:** the cell id is a 64-bit integer, a perfect key for an in-memory map `cell → drivers` and for sharding.

## 10. Deep dive: matching riders to drivers
> **In one line:** giving each request its nearest free driver the moment it arrives is simple but can leave later riders with long waits; collecting requests for a second or two and assigning them together (minimising total ETA) serves everyone better.
>
> **Picture:** a dispatcher who waits two seconds to see all three calls before sending taxis, instead of sending the closest taxi to the first caller and leaving the third caller with a car from across town.

Three requests arrive within two seconds; ETAs in minutes from each driver to each rider:

```java
import java.util.*;                                                             // lists

public class BatchMatch {                                                       // greedy vs best total ETA
    static int[][] eta = {{2, 3, 9}, {3, 8, 10}, {4, 9, 5}};                    // eta[rider][driver] in minutes

    public static void main(String[] args) {                                    // compare two strategies
        boolean[] taken = new boolean[3]; int total = 0, worst = 0;             // greedy state
        StringBuilder g = new StringBuilder();                                  // greedy pairs
        for (int r = 0; r < 3; r++) {                                           // riders in arrival order
            int best = -1;                                                      // nearest free driver
            for (int d = 0; d < 3; d++) if (!taken[d] && (best < 0 || eta[r][d] < eta[r][best])) best = d; // pick it
            taken[best] = true; total += eta[r][best]; worst = Math.max(worst, eta[r][best]); // assign
            g.append(String.format("R%d-D%d(%d) ", r + 1, best + 1, eta[r][best])); // record
        }                                                                       // end riders
        System.out.printf("greedy:  %stotal %d min, worst wait %d min%n", g, total, worst); // first come, nearest driver
        int[][] perms = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}}; // every way to pair 3 with 3
        int bestTotal = Integer.MAX_VALUE; String bestDesc = "";                // the best assignment
        for (int[] p : perms) {                                                 // each assignment
            int t = 0, w = 0; StringBuilder s = new StringBuilder();            // its total, worst and description
            for (int r = 0; r < 3; r++) { t += eta[r][p[r]]; w = Math.max(w, eta[r][p[r]]); s.append(String.format("R%d-D%d(%d) ", r + 1, p[r] + 1, eta[r][p[r]])); } // add it up
            System.out.printf("  option %stotal %2d, worst %2d%n", s, t, w);    // show every option
            if (t < bestTotal) { bestTotal = t; bestDesc = s + "total " + t + " min, worst wait " + w + " min"; } // keep the best
        }                                                                       // end assignments
        System.out.println("batched: " + bestDesc);                             // the batch answer
    }                                                                           // end main
}                                                                               // end class
```

```text
greedy:  R1-D1(2) R2-D2(8) R3-D3(5) total 15 min, worst wait 8 min
  option R1-D1(2) R2-D2(8) R3-D3(5) total 15, worst  8
  option R1-D1(2) R2-D3(10) R3-D2(9) total 21, worst 10
  option R1-D2(3) R2-D1(3) R3-D3(5) total 11, worst  5
  option R1-D2(3) R2-D3(10) R3-D1(4) total 17, worst 10
  option R1-D3(9) R2-D1(3) R3-D2(9) total 21, worst  9
  option R1-D3(9) R2-D2(8) R3-D1(4) total 21, worst  9
batched: R1-D2(3) R2-D1(3) R3-D3(5) total 11 min, worst wait 5 min
```

**Dry run (greedy):**

| Rider (arrival order) | Free drivers | Nearest | ETA |
|---|---|---|---|
| R1 | D1, D2, D3 | D1 | 2 |
| R2 | D2, D3 | D2 | 8 |
| R3 | D3 | D3 | 5 |

Greedy totals 15 minutes with R2 waiting 8; the batch gives R1 its second-best driver (3 minutes) and cuts the total to 11 and the worst wait to 5. Notes:
- **Real batches** have hundreds of riders and drivers per city area; the assignment problem is solved with the Hungarian algorithm or min-cost flow (polynomial), not by trying every permutation (n! options).
- **The window is short** (a second or two): longer windows find better matches but every rider waits for the window.
- **The objective** isn't only ETA: driver idle time (fairness), acceptance likelihood, vehicle type, and trips that end near the next demand all enter the score.
- **Chained trips:** a driver about to finish a trip 1 minute away may beat an idle driver 6 minutes away.

## 11. Deep dive: the live location store
> **In one line:** keep only each driver's newest position in memory, ignore updates older than what you have (phones send late, out of order), drop drivers you haven't heard from for 30 seconds, and keep a per-cell set of available drivers in step with every update.
>
> **Picture:** the pin board keeps one pin per taxi, moves it only for a fresher radio report, and removes pins whose radios went quiet.

Updates (`u`) arrive with the time the phone took the reading; queries (`q`) ask which available drivers are in a cell. Drivers silent for 30 seconds or more are treated as gone:

```java
import java.util.*;                                                             // maps, sets

public class LocationStore {                                                    // newest position per driver
    public static void main(String[] args) {                                    // a stream of updates and queries
        String[] events = {"10 u d1 c5 available 10", "11 u d2 c5 available 11", "12 u d3 c6 available 12", // arrival time, type, driver, cell, status, reading time
                           "14 q c5", "15 u d1 c6 available 15", "16 u d1 c5 available 13", // d1 moves; then a late, older reading arrives
                           "17 q c5", "17 q c6", "20 u d2 c5 on_trip 20", "21 q c5", "45 q c6", "50 u d3 c6 available 50", "51 q c6"}; // later events
        Map<String, String[]> latest = new HashMap<>();                         // driver -> {cell, status, reading time}
        for (String e : events) {                                               // each event, in arrival order
            String[] p = e.split(" "); long now = Long.parseLong(p[0]);         // fields and arrival time
            if (p[1].equals("u")) {                                             // a location update
                String[] old = latest.get(p[2]); long ts = Long.parseLong(p[5]); // what we had; this reading's time
                if (old != null && Long.parseLong(old[2]) >= ts) { System.out.printf("t=%d ignore %s reading from %d (have %s)%n", now, p[2], ts, old[2]); continue; } // stale
                latest.put(p[2], new String[]{p[3], p[4], p[5]});               // store the fresher reading
            } else {                                                            // a query for one cell
                List<String> out = new ArrayList<>();                           // available drivers there
                for (Map.Entry<String, String[]> d : new TreeMap<>(latest).entrySet()) { // drivers in name order
                    String[] v = d.getValue();                                  // cell, status, time
                    boolean fresh = now - Long.parseLong(v[2]) < 30;            // heard from recently?
                    if (v[0].equals(p[2]) && v[1].equals("available") && fresh) out.add(d.getKey()); // matches
                }                                                               // end drivers
                System.out.printf("t=%d query %s -> %s%n", now, p[2], out);     // the answer
            }                                                                   // end query
        }                                                                       // end events
    }                                                                           // end main
}                                                                               // end class
```

```text
t=14 query c5 -> [d1, d2]
t=16 ignore d1 reading from 13 (have 15)
t=17 query c5 -> [d2]
t=17 query c6 -> [d1, d3]
t=21 query c5 -> []
t=45 query c6 -> []
t=51 query c6 -> [d3]
```

**Dry run (the two cells):**

| t | Event | c5 available | c6 available |
|---|---|---|---|
| 14 | query | d1, d2 | (d3) |
| 15 | d1 moves to c6 (reading 15) | d2 | d1, d3 |
| 16 | late reading of d1 from 13 | ignored | – |
| 20 | d2 starts a trip | – | d1, d3 |
| 45 | query c6: d1's last reading was at 15, d3's at 12 | – | none (both silent for 30 s or more) |
| 50 | d3 reports again | – | d3 |

- **Sharding:** by city, then by cell ranges; an update that crosses a shard boundary is a remove plus an add.
- **Throughput:** 375,000 updates a second at peak spread over cities; each update is a hash-map write, so a few dozen machines handle it, with replicas for failover (live locations can be rebuilt within seconds from the next round of updates, so they don't need durable storage).
- **Stale data** is worse than missing data: a driver whose app crashed must not keep receiving offers, hence the 30-second cut-off and a "heartbeat" even when the car is stationary.
- **Privacy:** riders see fuzzed, delayed positions of nearby cars, and exact positions only of their own driver.

## 12. Deep dive: offers, timeouts and never two trips per driver
> **In one line:** offer each trip to one driver at a time with a short timeout, move to the next candidate on decline or silence, skip drivers who are already holding another offer or a trip, and make the final assignment a compare-and-set on the driver's state so two trips can never both win the same driver.
>
> **Picture:** the dispatcher radios one taxi, waits 15 seconds, tries the next; a taxi already talking to another dispatcher is skipped, and the assignment board only lets one name be written in each taxi's slot.

Two trips compete for the same drivers. Each offer lasts 15 seconds:

```java
import java.util.*;                                                             // maps, lists

public class DispatchOffers {                                                   // sequential offers with timeouts
    static Map<String, String> state = new TreeMap<>(Map.of("D1", "available", "D2", "available", "D3", "available", "D4", "available")); // driver states
    static Map<String, String> reply = Map.of("T1-D3", "decline 4", "T2-D1", "accept 3", "T1-D4", "accept 6"); // how each driver answers each trip (missing = silence)

    public static void main(String[] args) {                                    // two trips, one clock
        Map<String, List<String>> queue = new LinkedHashMap<>();                // trip -> candidates left
        queue.put("T1", new ArrayList<>(List.of("D3", "D1", "D2")));            // T1's ranked candidates
        queue.put("T2", new ArrayList<>(List.of("D1", "D2")));                  // T2's ranked candidates
        Map<String, Integer> start = Map.of("T1", 0, "T2", 2);                  // when each trip is requested
        Map<String, String> offeredTo = new HashMap<>(); Map<String, Integer> due = new HashMap<>(); // current offer and when it resolves
        Set<String> expanded = new HashSet<>(), done = new HashSet<>();         // trips that widened the search; finished trips
        for (int t = 0; t <= 40 && done.size() < 2; t++) {                      // one second at a time
            for (String trip : queue.keySet()) {                                // each trip
                if (done.contains(trip) || t < start.get(trip)) continue;       // finished or not yet requested
                String d = offeredTo.get(trip);                                 // driver holding this trip's offer
                if (d != null && t == due.get(trip)) {                          // the offer resolves now
                    String r = reply.getOrDefault(trip + "-" + d, "none 15");   // the driver's answer
                    if (r.startsWith("accept") && state.get(d).equals("offered:" + trip)) { // compare-and-set: still holding our offer
                        state.put(d, "on_trip:" + trip); done.add(trip);        // assigned
                        System.out.printf("t=%2d %s: %s accepts -> matched%n", t, trip, d); continue; // done
                    }                                                           // end accept
                    state.put(d, "available"); offeredTo.remove(trip);          // decline or timeout frees the driver
                    System.out.printf("t=%2d %s: %s %s%n", t, trip, d, r.startsWith("decline") ? "declines" : "doesn't answer in 15 s"); // what happened
                    d = null;                                                   // need a new driver
                }                                                               // end resolution
                if (d == null) {                                                // find the next driver to offer
                    List<String> c = queue.get(trip);                           // remaining candidates
                    while (!c.isEmpty() && !state.get(c.get(0)).equals("available")) { System.out.printf("t=%2d %s: skip %s (%s)%n", t, trip, c.get(0), state.get(c.get(0))); c.remove(0); } // busy drivers
                    if (c.isEmpty() && expanded.add(trip)) { c.add("D4"); System.out.printf("t=%2d %s: no candidates left -> widen the search, found D4%n", t, trip); } // search again, wider
                    if (c.isEmpty()) { done.add(trip); System.out.printf("t=%2d %s: no driver found%n", t, trip); continue; } // give up
                    d = c.remove(0); state.put(d, "offered:" + trip); offeredTo.put(trip, d); // hold the driver for this offer
                    String r = reply.getOrDefault(trip + "-" + d, "none 15");   // when will it resolve?
                    due.put(trip, t + Integer.parseInt(r.split(" ")[1]));       // reply delay, or 15 s timeout
                    System.out.printf("t=%2d %s: offer to %s (resolves at t=%d)%n", t, trip, d, due.get(trip)); // sent
                }                                                               // end new offer
            }                                                                   // end trips
        }                                                                       // end clock
        System.out.println("drivers: " + state);                                // final states
    }                                                                           // end main
}                                                                               // end class
```

```text
t= 0 T1: offer to D3 (resolves at t=4)
t= 2 T2: offer to D1 (resolves at t=5)
t= 4 T1: D3 declines
t= 4 T1: skip D1 (offered:T2)
t= 4 T1: offer to D2 (resolves at t=19)
t= 5 T2: D1 accepts -> matched
t=19 T1: D2 doesn't answer in 15 s
t=19 T1: no candidates left -> widen the search, found D4
t=19 T1: offer to D4 (resolves at t=25)
t=25 T1: D4 accepts -> matched
drivers: {D1=on_trip:T2, D2=available, D3=available, D4=on_trip:T1}
```

**Dry run:**

| t | T1 | T2 | Driver states after |
|---|---|---|---|
| 0 | offer D3 | – | D3 offered:T1 |
| 2 | waiting | offer D1 | D1 offered:T2 |
| 4 | D3 declines; skip D1 (held by T2); offer D2 | – | D3 available, D2 offered:T1 |
| 5 | – | D1 accepts: matched | D1 on_trip:T2 |
| 19 | D2 silent 15 s; no candidates; widen search; offer D4 | – | D2 available, D4 offered:T1 |
| 25 | D4 accepts: matched | – | D4 on_trip:T1 |

- **The compare-and-set** (`UPDATE drivers SET trip = T1 WHERE id = D4 AND trip IS NULL AND offer = T1`) is the real guard: the in-memory "offered" flag avoids most collisions, the database condition makes the impossible impossible even if two dispatch servers race.
- **Trip state machine:** requested → offering → matched → driver_arriving → in_progress → completed, plus cancelled and no_driver; every transition is a conditional update from the expected previous state, so a duplicate "start trip" tap or a retried request does nothing the second time.
- **Timeouts cost riders time:** 15 silent seconds per driver add up; send offers to drivers likely to accept (acceptance history), and consider offering to two drivers at once only if the second can be cleanly withdrawn.
- **Phones drop:** offers go over the live connection with a push notification as backup; the driver app re-fetches its current offer and trip when it reconnects.

## 13. Deep dive: surge pricing
> **In one line:** every minute, compare demand (requests and app opens) with supply (available drivers) in each area; when demand outruns supply, raise the price multiplier, which both trims demand and pulls drivers in; smooth and cap it so it doesn't jump around.
>
> **Picture:** when a concert ends and a hundred people want taxis but only twenty are nearby, the fare board for that district goes up a step at a time, and taxis from neighbouring districts drive over.

An illustrative formula (real companies' formulas aren't public): target = 1 + 0.5 × (demand ÷ supply − 1), clamped to 1.0–3.0; the shown multiplier moves halfway toward the target each minute and is rounded to 0.1. A stadium area as a match ends:

```java
public class Surge {                                                            // demand vs supply per minute
    public static void main(String[] args) {                                    // ten minutes in one area
        int[] demand = {20, 22, 60, 140, 180, 150, 90, 50, 30, 20};             // requests in the last minute
        int[] supply = {25, 25, 24, 30, 45, 60, 70, 60, 45, 30};                // available drivers (rising as they arrive)
        double shown = 1.0;                                                     // the multiplier riders see
        for (int m = 0; m < demand.length; m++) {                               // each minute
            double ratio = demand[m] / (double) supply[m];                      // pressure
            double target = Math.max(1.0, Math.min(3.0, 1 + 0.5 * (ratio - 1))); // clamp the raw target
            shown = Math.round((shown + 0.5 * (target - shown)) * 10) / 10.0;   // move halfway, round to 0.1
            System.out.printf("min %d: demand %3d, supply %2d, ratio %.2f, target %.2f, shown %.1fx%n", m, demand[m], supply[m], ratio, target, shown); // one minute
        }                                                                       // end minutes
    }                                                                           // end main
}                                                                               // end class
```

```text
min 0: demand  20, supply 25, ratio 0.80, target 1.00, shown 1.0x
min 1: demand  22, supply 25, ratio 0.88, target 1.00, shown 1.0x
min 2: demand  60, supply 24, ratio 2.50, target 1.75, shown 1.4x
min 3: demand 140, supply 30, ratio 4.67, target 2.83, shown 2.1x
min 4: demand 180, supply 45, ratio 4.00, target 2.50, shown 2.3x
min 5: demand 150, supply 60, ratio 2.50, target 1.75, shown 2.0x
min 6: demand  90, supply 70, ratio 1.29, target 1.14, shown 1.6x
min 7: demand  50, supply 60, ratio 0.83, target 1.00, shown 1.3x
min 8: demand  30, supply 45, ratio 0.67, target 1.00, shown 1.2x
min 9: demand  20, supply 30, ratio 0.67, target 1.00, shown 1.1x
```

- **Areas:** H3 resolution 7 or 8 cells (about 5 km² or 0.7 km²) give enough requests per cell for a stable signal; neighbouring cells are smoothed together so prices don't differ wildly across a street.
- **Locking the price:** the rider sees an upfront fare in the quote; the multiplier is locked into the quote (with an expiry, say 2 minutes), so a change after they tap "request" doesn't affect them.
- **Supply moves:** drivers see a heat map of surging areas; the arrival of drivers from minute 3 to minute 6 is what brings the multiplier back down.
- **Guardrails:** caps during emergencies (and by law in some places), no surge from suspicious demand spikes (bots), and audit logs of every multiplier.

## 14. Deep dive: ETAs on a road graph
> **In one line:** match on travel time along roads, not straight-line distance: a shortest-path search (Dijkstra, sped up with precomputed shortcuts) over a graph whose edge weights are current travel times, corrected by models trained on past trips.
>
> **Picture:** the taxi across the river looks closest on the map, but the bridge is 3 km downstream; the dispatcher reads the street map, not the ruler.

Two drivers and one rider at node R. Driver X is 0.4 km away in a straight line but across the river; driver Y is 1.5 km away on the same side. Edge weights are minutes:

```java
import java.util.*;                                                             // maps, priority queue

public class EtaDijkstra {                                                      // shortest travel time
    static Map<String, Map<String, Integer>> g = new HashMap<>();               // node -> neighbour -> minutes

    static void road(String a, String b, int min) {                             // a two-way road
        g.computeIfAbsent(a, k -> new HashMap<>()).put(b, min);                 // a to b
        g.computeIfAbsent(b, k -> new HashMap<>()).put(a, min);                 // b to a
    }                                                                           // end road

    static String eta(String from, String to) {                                 // Dijkstra from one node
        Map<String, Integer> dist = new HashMap<>(); Map<String, String> prev = new HashMap<>(); // best times and paths
        PriorityQueue<Object[]> pq = new PriorityQueue<>(Comparator.comparingInt(o -> (Integer) o[1])); // (node, time), smallest time first
        dist.put(from, 0); pq.add(new Object[]{from, 0});                       // start
        while (!pq.isEmpty()) {                                                 // until every reachable node is settled
            Object[] cur = pq.poll(); String u = (String) cur[0]; int du = (Integer) cur[1]; // nearest unsettled
            if (du > dist.get(u)) continue;                                     // an outdated queue entry
            for (Map.Entry<String, Integer> e : g.get(u).entrySet()) {          // each road out of u
                int nd = du + e.getValue();                                     // time via u
                if (nd < dist.getOrDefault(e.getKey(), Integer.MAX_VALUE)) { dist.put(e.getKey(), nd); prev.put(e.getKey(), u); pq.add(new Object[]{e.getKey(), nd}); } // better
            }                                                                   // end roads
        }                                                                       // end search
        LinkedList<String> path = new LinkedList<>();                           // rebuild the path
        for (String n = to; n != null; n = prev.get(n)) path.addFirst(n);       // walk back
        return dist.get(to) + " min via " + String.join("-", path);             // the answer
    }                                                                           // end eta

    public static void main(String[] args) {                                    // the river town
        road("X", "N1", 2); road("N1", "BRIDGE", 6); road("BRIDGE", "S1", 2);   // north bank to the only bridge
        road("S1", "R", 5); road("Y", "S2", 2); road("S2", "R", 2); road("S2", "S1", 4); // south bank
        System.out.println("driver X (0.4 km straight line): " + eta("X", "R"));  // across the river
        System.out.println("driver Y (1.5 km straight line): " + eta("Y", "R"));  // same side
    }                                                                           // end main
}                                                                               // end class
```

```text
driver X (0.4 km straight line): 15 min via X-N1-BRIDGE-S1-R
driver Y (1.5 km straight line): 4 min via Y-S2-R
```

- **Speed:** plain Dijkstra on a city graph with millions of nodes is too slow for 8,681 ETAs per second; routing engines precompute shortcuts (contraction hierarchies) or partitions so a query touches a few thousand nodes and takes about a millisecond.
- **Traffic:** edge weights come from live speeds (from the drivers' own location streams) and historical patterns by time of day.
- **Correction:** a model trained on actual trip times adjusts the route-based ETA (for pickups, airport queues, building entrances).
- **Many-to-one:** matching needs ETAs from many candidate drivers to one rider; run one search backwards from the rider instead of one per driver.

## 15. Deep dive: payments, consistency, cities and failures
> **In one line:** trips are the strongly consistent core (conditional state transitions, idempotent requests); payment is charged once after completion through Day 17's payment system; everything is partitioned by city with failover to another data centre; live locations are disposable and rebuilt from the next updates.
>
> **Picture:** the call ledger is written in ink and double-checked; the pin board is chalk that the radios redraw every few seconds; each city has its own control room with a twin across town.

- **Requests are idempotent:** the rider's app sends an idempotency key, so a retried "request ride" on a flaky network creates one trip, not two.
- **Fare and payment:** the quote fixes the upfront fare; on completion the trip service records the final fare (adjusted for route changes or waiting) and asks the payment service to charge once (idempotency key = trip id); the card is usually pre-authorised at request time. Driver payouts are batched later. Day 17 covers this in depth.
- **Partitioning:** by city (large cities split into regions); each city's live state and matching run in one data centre with a standby in another; a city failover rebuilds live locations within seconds from fresh updates, while trips (in a replicated database) continue.
- **Phones as the backup:** during a server failover the driver app keeps the trip state and route locally and re-syncs; one design option is to keep a signed or encrypted copy of the trip state on the driver's phone, so a new data centre can recover in-flight trips from the phones.
- **Load spikes:** New Year's Eve and stadium exits create local bursts; matching and surge are per area, location ingestion scales horizontally, and the system sheds optional work (nearby-car animations, fine-grained history) before matching.
- **Safety and fraud:** GPS spoofing detection (impossible jumps), sharing trip status with contacts, emergency buttons, and checks for collusion between riders and drivers.

## 16. Common mistakes
> **In one line:** the usual slips are scanning all drivers, stopping the ring search too early, matching on straight-line distance, letting two trips grab one driver, and storing every location ping in the main database.
>
> **Picture:** a dispatcher with a ruler and no street map, who radios two callers' worth of jobs to the same taxi.

1. **Scanning every driver in the city** for each request instead of a cell index.
2. **Stopping the ring search at the first ring with N drivers** (offered a driver 2.20 km away instead of 1.15 km in section 8).
3. **Straight-line distance as the ranking** (the driver "0.4 km" away was 15 minutes away; the one 1.5 km away was 4).
4. **No compare-and-set on the driver**, so two dispatch servers assign the same driver.
5. **Writing every location update to a database**: 375,000 writes a second for data that's stale in 4 seconds.
6. **Trusting out-of-order updates**: an older reading arriving late moves the driver backwards.
7. **Keeping silent drivers** in the index, so offers go to crashed apps.
8. **Greedy first-come matching** at busy times instead of short batches (15 vs 11 total minutes in section 10).
9. **Surge that jumps** every minute or differs wildly across a street; smooth over time and space, cap it.
10. **Changing the price after the rider confirms**; lock it in the quote.
11. **Non-idempotent trip requests**, creating duplicate trips on retries.
12. **One global deployment** instead of city partitions, so a problem in one region affects every city.

## 17. Every-corner checklist
> **In one line:** questions to answer before you call ride sharing designed.
>
> **Picture:** the control room's opening checklist.

- [ ] Requirements: rider and driver flows, products, ETA and price before request, tracking, payment, cancellations, latency targets?
- [ ] Estimates: location updates per second at peak, requests per second, ETA calls, live-state memory, history and trip storage?
- [ ] API: driver location stream, nearby, quote, request with idempotency key, offers accept/decline, trip transitions, rider updates?
- [ ] Data model: in-memory live state by cell, trips in a consistent store, driver assignment guard, quotes, surge per cell, history log?
- [ ] Geo index: cell type (grid, geohash, quadtree, H3), resolution, ring search with a correct stopping rule, cell changes on movement?
- [ ] Matching: candidates by ETA, batching window, assignment algorithm, fairness and acceptance likelihood, chained trips?
- [ ] Location pipeline: newest-wins with reading times, 30-second staleness cut-off, sharding, privacy fuzzing?
- [ ] Dispatch: one offer at a time with timeouts, skipping held drivers, widening the search, compare-and-set assignment, reconnects?
- [ ] Trip state machine: states, conditional transitions, idempotent taps, cancellations and fees?
- [ ] Pricing: upfront fare from route, surge per area with smoothing and caps, price locked in the quote?
- [ ] ETA: road graph, live traffic, speed-up technique, ML correction, many-to-one searches?
- [ ] Payments, cities and failures: charge once after completion, city partitions with standby, live state rebuild, load spikes, fraud and safety?

## 18. Interview questions with answers
> **In one line:** short, spoken-style answers to the questions asked most.
>
> **Picture:** flashcards you can say out loud in 30 seconds each.

**Q1. How do you store driver locations?**
Only the latest position matters for matching, so keep it in memory, sharded by city and cell, updated by each 4-second ping; ignore older readings; expire drivers silent for 30 seconds. Stream every ping to Kafka for history and analytics, not to the main database.

**Q2. How do you find nearby drivers?**
A grid index (H3 hexagons, geohash or squares): look up the rider's cell, then rings around it, collecting available drivers, until the N-th best distance is within the nearest unsearched ring's distance. Then re-rank the candidates by road ETA.

**Q3. Why hexagons?**
Every neighbour is at the same distance, so rings approximate circles and movement between cells is uniform; H3 adds 16 resolutions with 7 children per cell and 64-bit cell ids for keys and sharding.

**Q4. How does matching work?**
Gather candidates near each request, compute ETAs, and assign in short batches to minimise total wait (Hungarian algorithm or min-cost flow), with fairness and acceptance likelihood in the score. Then offer the trip to the chosen driver.

**Q5. How do you avoid assigning one driver to two trips?**
Hold a driver while an offer is pending so others skip them, and make the final assignment a conditional update that succeeds only if the driver has no trip and still holds this offer.

**Q6. What if the driver doesn't respond?**
The offer times out (say 15 seconds) and goes to the next candidate; when candidates run out, widen the search; if nothing is found, tell the rider. Timeouts and declines feed the driver's acceptance score.

**Q7. How does surge pricing work?**
Per area (H3 resolution 7 or 8) and per minute, compare demand with available supply; when demand is higher, raise a multiplier, smoothed over time and neighbouring areas and capped; lock it into the rider's quote.

**Q8. How do you compute ETAs?**
Shortest path on a road graph whose weights are live travel times, with precomputed shortcuts for speed, corrected by a model trained on real trips; for matching, one backward search from the rider gives ETAs from all candidates.

**Q9. How do you track the trip on the rider's phone?**
The driver's pings flow through the location service; the trip service forwards the assigned driver's position to the rider over a live connection every few seconds, with push notifications for state changes (arriving, started, completed).

**Q10. How do you shard the system?**
By city (or region within a big city): gateways, live state, matching and surge for one city run together, with a standby data centre; trips are in a replicated database partitioned by city or trip id.

**Q11. What happens if a data centre fails mid-trip?**
The city fails over to its standby; live locations rebuild from the next pings within seconds; trips continue from the replicated database; the apps keep local trip state and re-sync, so riders and drivers barely notice.

**Q12. How do you make requests safe to retry?**
An idempotency key on "request ride" and conditional state transitions on every trip action, so duplicates are no-ops; payment uses the trip id as its idempotency key so a trip is charged once.

## 19. Scenario-based questions
> **In one line:** real situations and the fix to reach for.
>
> **Picture:** the control room's incident log.

1. **Riders are matched with drivers across a river.** Ranking by straight-line distance; re-rank candidates by road ETA.
2. **Two riders were told the same driver is coming.** No conditional assignment; compare-and-set on the driver's trip field.
3. **Drivers who closed the app still get offers.** No staleness cut-off; expire drivers after 30 seconds without a ping, and require heartbeats.
4. **The location database falls over every evening.** Every ping is written to it; keep live state in memory, stream history to a log.
5. **After a concert, the 50th rider waits 20 minutes while drivers circle nearby.** Greedy matching and no surge; batch matching, surge to pull in drivers, a pickup zone.
6. **Prices flip between 1.2× and 2.5× every minute.** No smoothing; move gradually toward the target and smooth across neighbouring cells.
7. **A rider was charged twice for one trip.** Payment retries without an idempotency key; use the trip id.
8. **Cars on the map jump backwards.** Out-of-order pings applied; keep the newest reading by its timestamp.
9. **Matching is slow in a megacity.** Huge cells or one shard per city; finer cells, split the city into regions, batch ETA queries with one backward search.
10. **A data centre outage stops trips in progress.** No standby or replicated trip state; city failover with replicated trips and app-side state.
11. **Drivers complain offers expire while they're reading them.** Timeout too short or delivered late; measure delivery latency, keep the timeout reasonable, show a countdown.
12. **Fake GPS drivers appear near the airport.** Spoofing; detect impossible speeds and jumps, cross-check with network location, flag accounts.
13. **New Year's Eve: the location ingest lags by 30 seconds.** Ingestion under-provisioned; scale gateways horizontally, shed non-essential processing, reduce ping frequency for idle drivers far from demand.
14. **Product wants shared rides (pooling).** Matching becomes routing several riders through one car: candidate insertion into existing trips, detour limits, and ETAs for each rider.

## 20. Practice tasks
> **In one line:** change the programs and predict the output before running.
>
> **Picture:** the control room's training drills.

1. In `Estimate`, make drivers report every 2 seconds. What's the peak update rate?
2. In `GridIndex`, ask for the 2 nearest drivers. At which ring does the correct search stop?
3. In `H3Rings`, print k = 4 and 5. How many cells and km² at resolution 9?
4. In `BatchMatch`, change R3's ETA to D3 to 12. Do greedy and batched still differ?
5. In `LocationStore`, make the staleness cut-off 40 seconds. What does the query at t = 45 return?
6. In `DispatchOffers`, make D2 accept T1 after 5 seconds. When is T1 matched, and is D4 needed?
7. In `Surge`, cap the multiplier at 2.0. What's the highest shown value?
8. In `EtaDijkstra`, add a second bridge from N1 to S2 of 3 minutes. What's driver X's ETA now?
9. Practice set: `day-16-practice-problems.md`.

## 21. Quick revision
> **In one line:** the whole day on one screen.
>
> **Picture:** the dispatcher's pocket card.

- Requirements: request, match in seconds, live tracking, upfront price with surge, payment; never two trips per driver; city by city.
- Estimates: 375,000 location updates/s at peak (37.5 MB/s), 868 requests/s at peak, 8,681 ETAs/s, 300 MB live state, 1.3 TB/day history.
- Live state: in memory by city and cell, newest reading wins, drop after 30 s silence, history to a log.
- Geo index: cells and rings; stop only when the N-th best is within the next ring's distance; H3 hexagons (res 9: 0.105 km², neighbours about 350 m apart; k-ring has 1 + 3k(k + 1) cells).
- Matching: ETA-ranked candidates, short batches (11 vs 15 total minutes in the example), fairness.
- Dispatch: one offer at a time, 15 s timeout, skip held drivers, widen search, compare-and-set assignment.
- Trip state machine: conditional transitions, idempotent requests and taps.
- Surge: demand ÷ supply per area per minute, smoothed and capped, locked in the quote.
- ETA: road graph shortest path with live weights, shortcuts for speed, ML correction.
- Cities and failures: partition by city, standby data centre, live state rebuilds itself, charge once with the trip id.

---

**Next:** [Day 17: design a payment system](day-17-payment-system.md): charging cards safely, idempotency, a double-entry ledger, reconciliation and refunds, like Stripe.
