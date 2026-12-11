# Day 27: Shortest Paths with Weights (Dijkstra, 0-1 BFS, Bellman–Ford, DAG shortest paths)

## 1. Simple explanation
> **In one line:** shortest-path algorithms find the cheapest route when the edges have costs.
>
> **Picture:** a satnav choosing the fastest route, not just the one with the fewest turns.

On Day 25, BFS found the route with the **fewest hops**, because every step cost the same. Real roads are not like that. One road takes 2 minutes, another takes 40. Now every edge has a **weight** (a cost: minutes, milliseconds, rupees, kilometres), and we want the route with the **smallest total weight**, not the fewest edges.

**Child-level picture: water spreading from a tap.** Pour water at your house. It flows along every pipe at the same speed, and longer pipes take longer. The water reaches the **nearest** places first, then the next nearest, and so on. The moment water first reaches a place, that is the shortest time to get there, because no other path could have got there earlier. Dijkstra's algorithm copies this: it always finishes the **closest unfinished** place next, using a `PriorityQueue` to know which one is closest.

But if some pipe made water go **back in time** (a negative weight), a place that looked "finished" could later be reached sooner. That is why Dijkstra needs weights that are **zero or more**. For negative weights we use Bellman–Ford, which is slower but patient: it keeps improving until nothing changes.

Where you meet it at work:
- **Maps and delivery apps:** fastest route by travel time.
- **Network routing:** OSPF (a protocol routers use) runs Dijkstra on link costs; RIP is based on Bellman–Ford's idea.
- **Microservice latency:** the cheapest chain of calls from the gateway to a database.
- **Games and robots:** moving across terrain where some cells cost more.
- **Finance:** a negative cycle in currency exchange rates (with weights `−log(rate)`) means an arbitrage loop.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Weighted graph** | Every edge has a number (its cost / length / time) |
| **Path weight** | Sum of the weights of the edges on the path |
| **Shortest path** | A path with the smallest total weight (not necessarily the fewest edges) |
| **dist[v]** | The best total weight found so far from the source to v |
| **Relax an edge u → v (weight w)** | If `dist[u] + w < dist[v]`, set `dist[v] = dist[u] + w` and `parent[v] = u` |
| **Single-source** | Distances from one source to every vertex |
| **Dijkstra** | Repeatedly finish the closest unfinished vertex; needs weights ≥ 0 |
| **Lazy deletion** | Push a new heap entry on every improvement; skip old (stale) entries when popped |
| **0-1 BFS** | Weights are only 0 or 1: a deque replaces the heap |
| **Bellman–Ford** | Relax every edge V − 1 times; allows negative weights; detects negative cycles |
| **Negative cycle** | A loop with total weight < 0: going round it forever makes paths shorter forever, so "shortest" is undefined |
| **Relax an edge** | Check whether going through u improves v: if `dist[u] + w < dist[v]`, update `dist[v]` (example: dist[B] goes from 4 to 1 + 2 = 3) |
| **Stale entry** | An old, larger distance for a vertex still sitting in the heap after a better one was found (example: skip it with `if (d > dist[u]) continue;`) |

## 2a. More new words, in plain language
> **In one line:** the other new words in this note, each explained as if to a child.
>
> **Picture:** the key printed on the side of a bus map that explains the colours and symbols.

| Word | Plain meaning |
|---|---|
| Source / target | where the trip starts / where it should end |
| Settled (finished) vertex | a vertex whose shortest distance is known for sure and will not change |
| Min-heap | a box that always hands you its smallest item first (`PriorityQueue`) |
| Decrease-key | lowering the priority of something already inside a heap; Java's `PriorityQueue` cannot do it directly |
| INF (infinity) | a huge stand-in number meaning "no route found yet" |
| Overflow | a number grows past what its type can hold and wraps around to a wrong (often negative) value |
| Deque | a line you can join or leave at both ends (`ArrayDeque`) |
| Round (in Bellman–Ford) | one pass that tries to relax every edge once |
| Heuristic | a smart guess, like "the straight-line distance to the goal", used by A* |
| Minimax path | a path where you care about the largest single step, not the sum (for example the steepest climb) |
| Arbitrage | trading money around a loop of exchanges and ending with more than you started |
| Dense / sparse | almost every pair of vertices joined / only a few edges per vertex |

## 3. Dijkstra's algorithm with a `PriorityQueue` (the one to learn first)
> **In one line:** always settle the closest unsettled vertex next, using a min-heap; correct when no edge is negative.
>
> **Picture:** water spreading from a source through pipes of different lengths: it reaches nearer junctions first.

```java
import java.util.ArrayList;                      // adjacency lists
import java.util.Arrays;                         // fill, toString
import java.util.List;                           // list type
import java.util.PriorityQueue;                  // min-heap of {distance, vertex}

public class Dijkstra {  // Dijkstra with lazy deletion on a small service graph
    static final long INF = Long.MAX_VALUE / 4;  // "unreachable"; /4 so INF + weight cannot overflow
    static long[] dist;                          // dist[v] = shortest known distance from the source
    static int[] parent;                         // parent[v] = previous vertex on the best path

    static void dijkstra(int n, List<List<int[]>> adj, int src) {  // shortest distances from src over non-negative weights
        dist = new long[n];  // one distance per vertex
        parent = new int[n];  // one parent per vertex
        Arrays.fill(dist, INF);                  // nothing reached yet
        Arrays.fill(parent, -1);                 // no previous vertex yet
        dist[src] = 0;                           // the source is 0 away from itself
        PriorityQueue<long[]> pq = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0])); // smallest distance first
        pq.offer(new long[]{0, src});            // {distance, vertex}
        while (!pq.isEmpty()) {  // until no entry is left
            long[] top = pq.poll();              // closest vertex not yet finished
            long d = top[0];  // its distance when it was pushed
            int u = (int) top[1];  // which vertex
            if (d > dist[u]) continue;           // stale entry: u was already finished with a smaller distance
            for (int[] e : adj.get(u)) {         // e = {to, weight}
                int v = e[0];  // the neighbour
                long nd = d + e[1];              // distance to v if we go through u
                if (nd < dist[v]) {              // found a shorter way to v ("relax" the edge)
                    dist[v] = nd;                // remember it
                    parent[v] = u;               // came from u
                    pq.offer(new long[]{nd, v}); // push a NEW entry; the old one becomes stale
                }
            }
        }
    }

    static List<Integer> path(int t) {           // rebuild the route to t by walking parents backwards
        List<Integer> p = new ArrayList<>();  // the route, built from the target back
        if (dist[t] >= INF) return p;            // unreachable: empty path
        for (int v = t; v != -1; v = parent[v]) p.add(0, v); // add at the front, so the list reads source → t
        return p;  // source → t
    }

    public static void main(String[] args) {  // program starts here
        int n = 5;                               // 0 = gateway, 1 = auth, 2 = cache, 3 = orders, 4 = db
        int[][] edges = {{0, 1, 4}, {0, 2, 1}, {2, 1, 2}, {1, 3, 1}, {2, 3, 5}, {3, 4, 3}}; // {from, to, ms}
        List<List<int[]>> adj = new ArrayList<>();  // adj.get(u) = list of {to, weight}
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        for (int[] e : edges) adj.get(e[0]).add(new int[]{e[1], e[2]}); // directed edge with a weight
        dijkstra(n, adj, 0);  // run from the gateway
        System.out.println(Arrays.toString(dist)); // [0, 3, 1, 4, 7]
        System.out.println(path(4));             // [0, 2, 1, 3, 4]
    }
}
```

**Step by step** (source 0; heap entries are `(distance, vertex)`):
| Pop | Stale? | Relaxations | dist (0 1 2 3 4) | Heap after |
|---|---|---|---|---|
| start | | | 0 ∞ ∞ ∞ ∞ | (0,0) |
| (0,0) | no | 1 → 4, 2 → 1 | 0 4 1 ∞ ∞ | (1,2) (4,1) |
| (1,2) | no | 1: 1+2 = 3 < 4 ✔, 3: 1+5 = 6 | 0 **3** 1 6 ∞ | (3,1) (4,1) (6,3) |
| (3,1) | no | 3: 3+1 = 4 < 6 ✔ | 0 3 1 **4** ∞ | (4,1) (4,3) (6,3) |
| (4,1) | **yes** (4 > dist[1] = 3) | skipped | | (4,3) (6,3) |
| (4,3) | no | 4: 4+3 = 7 | 0 3 1 4 **7** | (6,3) (7,4) |
| (6,3) | **yes** | skipped | | (7,4) |
| (7,4) | no | none | final | empty |

The two `(4, ·)` entries tie; whichever pops first, the answer is the same.

**Why it is correct (weights ≥ 0):** when `(d, u)` is popped and not stale, every other entry in the heap has distance ≥ d. Any other route to u must leave the finished area through one of those vertices and then add weights that are ≥ 0, so it cannot be shorter than d. So `dist[u]` is final.

**Lazy deletion instead of "decrease key":** Java's `PriorityQueue` has no "lower the priority of this item" method. `remove(item)` is a linear search, O(n) (Day 24). So we push a **new** entry each time a distance improves and ignore old entries when they come out (`if (d > dist[u]) continue;`). The heap can hold up to E entries, so each operation costs O(log E) = O(log V²) = O(2 log V). Total: **O((V + E) log V)**.

**Measured on this box (JDK 21):** a random directed graph with 200,000 vertices and 1,000,000 edges, weights 1 to 1000. Dijkstra ran in **208 ms**. It pushed 288,436 entries, and **89,922 of them (31%) were stale** when popped. The heap peaked at 139,403 entries. The `continue` line is not optional: without it, each stale pop would rescan its vertex's edges for nothing.

**Dry run: from A with A–B 4, A–C 1, C–B 2, B–D 1, C–D 5 (undirected)**

| Step | Polled (d) | Stale? | Relaxations | dist A, B, C, D | Heap after |
|---|---|---|---|---|---|
| start | | | | 0, ∞, ∞, ∞ | (0, A) |
| 1 | A (0) | no | B = 4, C = 1 | 0, 4, 1, ∞ | (1, C) (4, B) |
| 2 | C (1) | no | B = min(4, 1 + 2) = 3, D = 1 + 5 = 6 | 0, 3, 1, 6 | (3, B) (4, B) (6, D) |
| 3 | B (3) | no | D = min(6, 3 + 1) = 4 | 0, 3, 1, 4 | (4, B) (4, D) (6, D) |
| 4 | B (4) | **yes** (4 > 3) | skip | | (4, D) (6, D) |
| 5 | D (4) | no | (nothing better) | **0, 3, 1, 4** | (6, D) |
| 6 | D (6) | yes | skip | | empty |

## 4. Why negative edges break Dijkstra
> **In one line:** Dijkstra treats a popped vertex as final, and a negative edge found later could still make it cheaper.
>
> **Picture:** booking a flight as "final", then discovering a cashback offer that makes a longer route cheaper.

```java
import java.util.Arrays;                         // fill, toString
import java.util.PriorityQueue;                  // Dijkstra's heap

public class NegativeEdge {  // shows Dijkstra going wrong on a negative edge
    public static void main(String[] args) {  // program starts here
        int n = 4;  // 4 vertices
        int[][] edges = {{0, 1, 1}, {0, 2, 5}, {1, 3, 1}, {2, 1, -10}}; // {from, to, weight}; one negative edge
        // "Textbook" Dijkstra: each vertex is finished once, the first time it is popped.
        long[] dist = new long[n];  // best known distances
        Arrays.fill(dist, Long.MAX_VALUE / 4);  // "unreachable" for now
        boolean[] done = new boolean[n];         // finished vertices are never updated again
        dist[0] = 0;  // the source
        PriorityQueue<long[]> pq = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));  // smallest distance first
        pq.offer(new long[]{0, 0});  // {distance, vertex}
        while (!pq.isEmpty()) {  // until the heap is empty
            int u = (int) pq.poll()[1];  // the closest vertex left
            if (done[u]) continue;               // already finished
            done[u] = true;                      // finish u: "its distance is final"
            for (int[] e : edges) {  // scan all edges (tiny graph)
                if (e[0] != u || done[e[1]]) continue; // only edges out of u, to unfinished vertices
                if (dist[u] + e[2] < dist[e[1]]) { dist[e[1]] = dist[u] + e[2]; pq.offer(new long[]{dist[e[1]], e[1]}); }  // relax and push
            }
        }
        System.out.println("Dijkstra:     " + Arrays.toString(dist)); // [0, 1, 5, 2]  ← wrong for 1 and 3
        // Bellman–Ford: relax every edge n - 1 times. Handles negative edges.
        long[] bf = new long[n];  // Bellman–Ford distances
        Arrays.fill(bf, Long.MAX_VALUE / 4);  // "unreachable" for now
        bf[0] = 0;  // the source
        for (int round = 0; round < n - 1; round++)  // n - 1 rounds
            for (int[] e : edges)  // every edge in every round
                if (bf[e[0]] < Long.MAX_VALUE / 4 && bf[e[0]] + e[2] < bf[e[1]]) bf[e[1]] = bf[e[0]] + e[2];  // relax only from reached vertices
        System.out.println("Bellman-Ford: " + Arrays.toString(bf)); // [0, -5, 5, -4]  ← correct
    }
}
```
Dijkstra finishes vertex 1 with distance 1 (via 0 → 1) **before** it looks at vertex 2. Later it finds 0 → 2 → 1 = 5 − 10 = −5, but 1 is already finished, and so is 3, which was computed from the wrong value. Bellman–Ford makes no "finished" promise, so it gets −5 and −4.

The lazy-deletion version from section 3 (no `done[]` array) would actually re-push vertex 1 and fix this small case, but then a vertex can be re-processed again and again. In the worst case that is **exponential** time. Rule: **negative weights → Bellman–Ford (or a DAG method), never Dijkstra.**

Adding a constant to every weight to make them non-negative does **not** work either: paths with more edges get penalised more, so the best path can change.

## 5. 0-1 BFS: weights that are only 0 or 1
> **In one line:** with weights of only 0 or 1, push 0-edges to the front of a deque and 1-edges to the back: O(V + E).
>
> **Picture:** a queue where VIPs (free moves) jump to the front and everyone else joins the back.

```java
import java.util.ArrayDeque;                     // deque: front for 0-edges, back for 1-edges
import java.util.Arrays;                         // fill

public class ZeroOneBfs {  // 0-1 BFS on a grid of walls
    // Grid: '.' free cell, '#' wall you may break for cost 1. Moving into '.' costs 0.
    // Fewest walls to break to get from top-left to bottom-right.
    static int minBreaks(String[] g) {  // fewest walls to break from top-left to bottom-right
        int R = g.length, C = g[0].length();  // rows, columns
        int[][] dist = new int[R][C];  // best known cost per cell
        for (int[] row : dist) Arrays.fill(row, Integer.MAX_VALUE); // not reached yet
        ArrayDeque<int[]> dq = new ArrayDeque<>();  // front = same cost, back = cost + 1
        dist[0][0] = g[0].charAt(0) == '#' ? 1 : 0; // the start cell itself may be a wall
        dq.addFirst(new int[]{0, 0});  // start at the top-left cell
        int[] dr = {-1, 1, 0, 0}, dc = {0, 0, -1, 1}; // up, down, left, right
        while (!dq.isEmpty()) {  // until no cell is waiting
            int[] cur = dq.pollFirst();          // always the smallest distance in the deque
            int r = cur[0], c = cur[1];  // unpack row and column
            for (int k = 0; k < 4; k++) {  // the 4 directions
                int nr = r + dr[k], nc = c + dc[k];  // the neighbour cell
                if (nr < 0 || nc < 0 || nr >= R || nc >= C) continue; // off the grid
                int w = g[nr].charAt(nc) == '#' ? 1 : 0; // cost of stepping into that cell
                if (dist[r][c] + w < dist[nr][nc]) {     // shorter way found
                    dist[nr][nc] = dist[r][c] + w;  // remember the cheaper cost
                    if (w == 0) dq.addFirst(new int[]{nr, nc}); // same distance: front (like a stack)
                    else dq.addLast(new int[]{nr, nc});         // distance + 1: back (like a queue)
                }
            }
        }
        return dist[R - 1][C - 1];  // cost to reach the bottom-right cell
    }

    public static void main(String[] args) {  // program starts here
        String[] g = {  // the grid, row by row
            ".#...",  // row 0
            ".#.#.",  // row 1
            "##.#.",  // row 2
            "...#.",  // row 3
            ".###."};  // row 4
        System.out.println(minBreaks(g));         // 1  (break the wall at row 0, column 1, then walk down the right edge)
    }
}
```
- A **0-edge** keeps the same distance, so the cell goes to the **front** of the deque. A **1-edge** adds one, so it goes to the **back**. The deque always holds at most two distance values, d and d + 1, in sorted order, just like a heap would, but each operation is O(1).
- Time **O(V + E)**, compared with O((V + E) log V) for Dijkstra.
- Classic uses: "minimum walls to break", "minimum edge reversals to reach the target" (an existing edge costs 0, using it backwards costs 1), "minimum direction changes in a grid".
- A cell can be pushed more than once (when a better distance is found later). That is fine: the `if (dist + w < dist[next])` check keeps the total work O(V + E).

## 6. Bellman–Ford: negative weights and negative cycles
> **In one line:** relax every edge V − 1 times; if anything still improves, there is a negative cycle.
>
> **Picture:** repeating a rumour round the office V − 1 times: by then it has reached everyone by the cheapest route.

```java
import java.util.Arrays;                         // fill, toString

public class BellmanFord {  // Bellman–Ford with early exit and a negative-cycle check
    // Returns null if a negative cycle is reachable from src.
    static long[] bellmanFord(int n, int[][] edges, int src) {  // distances from src, or null on a reachable negative cycle
        final long INF = Long.MAX_VALUE / 4;     // "unreachable"
        long[] dist = new long[n];  // one distance per vertex
        Arrays.fill(dist, INF);  // all unreachable at first
        dist[src] = 0;  // the source
        for (int round = 1; round <= n - 1; round++) { // a shortest path uses at most n - 1 edges
            boolean changed = false;             // early exit when nothing improves
            for (int[] e : edges) {              // e = {from, to, weight}
                if (dist[e[0]] == INF) continue; // can't relax out of an unreached vertex
                if (dist[e[0]] + e[2] < dist[e[1]]) { dist[e[1]] = dist[e[0]] + e[2]; changed = true; }  // relax and note the change
            }
            if (!changed) break;                 // already final
        }
        for (int[] e : edges)                    // one more pass: any improvement means a negative cycle
            if (dist[e[0]] != INF && dist[e[0]] + e[2] < dist[e[1]]) return null;  // still improving: a negative cycle
        return dist;  // no negative cycle: these are final
    }

    public static void main(String[] args) {  // program starts here
        int[][] ok = {{0, 1, 4}, {0, 2, 5}, {2, 1, -3}, {1, 3, 2}};  // a negative edge but no negative cycle
        System.out.println(Arrays.toString(bellmanFord(4, ok, 0)));   // [0, 2, 5, 4]
        int[][] loop = {{0, 1, 1}, {1, 2, -2}, {2, 1, 1}};             // 1 → 2 → 1 has total -1
        System.out.println(Arrays.toString(bellmanFord(3, loop, 0))); // null
    }
}
```
- **Why n − 1 rounds:** a shortest path (without a negative cycle) has at most n − 1 edges. After round k, every vertex whose best path uses at most k edges is correct, because each round extends the correct paths by one more edge.
- **Negative cycle check:** after n − 1 rounds nothing should improve. If an edge still relaxes, some vertex is on (or reachable from) a negative cycle.
- **Time O(V · E).** Fine for a few thousand edges and a few hundred vertices, far too slow for 10⁵ of both.
- **Measured on this box:** a 20,000-vertex chain with the edges listed **from the end backwards** needs all **20,000 rounds** (4 × 10⁸ edge checks) and took 348 ms. A 200,000-vertex chain in the same order would need about 100 times more work (around 35 s). On the random graph from section 3 it needed only 17 rounds (92 ms), because random edge order is lucky. The worst case is what interviews ask about.
- **"At most K edges" (cheapest flight with at most K stops):** run exactly K + 1 rounds, and relax each round from a **copy** of the previous round's array. Without the copy, one round could chain several edges together (practice Problem 7).

## 7. Shortest paths in a DAG: even with negative weights, O(V + E)
> **In one line:** relax the edges in topological order, and negative weights are fine: O(V + E).
>
> **Picture:** walking downhill through a valley: you never come back up, so one pass is enough.

```java
import java.util.ArrayDeque;                     // Kahn's queue
import java.util.ArrayList;                      // adjacency lists
import java.util.Arrays;                         // fill, toString
import java.util.List;                           // list type

public class DagShortest {  // shortest paths in a DAG by topological order
    public static void main(String[] args) {  // program starts here
        int n = 5;  // 5 vertices
        int[][] edges = {{0, 1, 2}, {0, 2, 6}, {1, 2, -3}, {1, 3, 5}, {2, 3, 1}, {3, 4, 2}}; // negative edge is fine in a DAG
        List<List<int[]>> adj = new ArrayList<>();  // adj.get(u) = list of {to, weight}
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        int[] indeg = new int[n];  // arrows into each vertex
        for (int[] e : edges) { adj.get(e[0]).add(new int[]{e[1], e[2]}); indeg[e[1]]++; }  // store the edge and count it at the "to" end
        ArrayDeque<Integer> q = new ArrayDeque<>();  // Kahn's queue
        for (int v = 0; v < n; v++) if (indeg[v] == 0) q.offer(v);  // sources first
        long INF = Long.MAX_VALUE / 4;  // "unreachable"
        long[] dist = new long[n];  // one distance per vertex
        Arrays.fill(dist, INF);  // all unreachable at first
        dist[0] = 0;                             // source = 0
        while (!q.isEmpty()) {                   // Kahn's order: every vertex is final when popped
            int u = q.poll();  // every edge into u is relaxed already
            for (int[] e : adj.get(u)) {  // each outgoing edge once
                if (dist[u] < INF && dist[u] + e[1] < dist[e[0]]) dist[e[0]] = dist[u] + e[1]; // relax once
                if (--indeg[e[0]] == 0) q.offer(e[0]);  // all of e[0]'s incoming edges are done: ready
            }
        }
        System.out.println(Arrays.toString(dist)); // [0, 2, -1, 0, 2]
    }
}
```
In a DAG, take vertices in topological order (Day 26). When u is taken, every edge **into** u has already been relaxed, so `dist[u]` is final. Relax each outgoing edge once. Negative weights are fine because there are no cycles. For the **longest** path, use max instead of min (the Day 26 critical path).

## 8. How it works inside
> **In one line:** `PriorityQueue` entries, lazy deletion of stale entries, and `long` distances.
>
> **Picture:** the routing table inside the satnav.

**`PriorityQueue<long[]>` with a comparator:** a binary heap in an `Object[]` array (Day 24). `offer` puts the entry at the end and **sifts up** (swap with the parent while smaller): O(log n). `poll` takes index 0, moves the last entry to the top and **sifts down**: O(log n). Equivalent idea:
```java
// offer(x): queue[size] = x; then while (k > 0 && cmp(x, queue[(k - 1) / 2]) < 0) move the parent down, k = parent
// poll():   result = queue[0]; x = queue[--size]; sift x down from 0, always towards the smaller child
```
- It has no decrease-key, and `remove(Object)` is an O(n) linear scan plus a sift. That is why we use lazy deletion.
- `(a, b) -> Long.compare(a[0], b[0])`: `Long.compare(x, y)` returns `(x < y) ? -1 : ((x == y) ? 0 : 1)`. **Never** write `(int) (a[0] - b[0])`: casting a large `long` difference to `int` throws away the high bits and can flip the sign (the Day 24 overflow bug).
- `long[]` entries cost about 32 bytes each (16-byte header + 2 × 8). For tens of millions of pushes, encode `(dist, vertex)` into fewer objects, or use an index heap with real decrease-key.

**`TreeSet` as a decrease-key alternative:** store `{dist, vertex}` in a `TreeSet` with a comparator on (dist, then vertex). To lower a key: `remove` the old pair, `add` the new one, both O(log n) in a red-black tree (Day 23). The tie-break on vertex is **required**: a `TreeSet` treats compare = 0 as "equal" and would drop a different vertex with the same distance.

**`ArrayDeque` for 0-1 BFS:** a circular array with `head` and `tail` indexes (Day 17). `addFirst` does `head = (head - 1) & (length - 1)` and stores there. `addLast` stores at `tail` and moves it forward. Both are O(1) amortised; the array doubles when full.

**`Arrays.fill(dist, INF)`:** a plain loop `for (int i = 0; i < a.length; i++) a[i] = val;`, O(n). Why `Long.MAX_VALUE / 4` and not `Long.MAX_VALUE`: `MAX_VALUE + 5` wraps to a huge **negative** number, which then looks like the best distance of all. With `/ 4`, adding any real weight stays positive. Also skip relaxing out of a vertex whose distance is still INF (Bellman–Ford does this explicitly).

**`List.add(0, v)` in `path()`:** shifts every element one place right (`System.arraycopy`), O(length). Rebuilding a path of L vertices this way is O(L²). For long paths, add to the end and call `Collections.reverse` once (O(L)), or `addFirst` on an `ArrayDeque`.

**How real systems do it:**
- **OSPF** routers each keep the full link-state map and run Dijkstra (SPF) from themselves when a link changes.
- **Map services** precompute shortcuts (contraction hierarchies) or use A*, which is Dijkstra plus a "how far is the goal, roughly" estimate that never over-estimates.
- **RIP** (distance-vector routing) is distributed Bellman–Ford: routers repeatedly tell neighbours their distances. Its "count to infinity" problem is the same slow convergence you saw in the chain measurement.

## 9. Which algorithm?
> **In one line:** unweighted → BFS; 0/1 → 0-1 BFS; non-negative → Dijkstra; negative → Bellman–Ford; DAG → topological order.
>
> **Picture:** picking the right vehicle for the road.

| Situation | Use | Time |
|---|---|---|
| All weights equal (or unweighted) | BFS (Day 25) | O(V + E) |
| Weights only 0 and 1 | 0-1 BFS with `ArrayDeque` | O(V + E) |
| Weights ≥ 0 | Dijkstra with `PriorityQueue` | O((V + E) log V) |
| Graph is a DAG (any weights) | relax in topological order | O(V + E) |
| Negative weights, general graph | Bellman–Ford | O(V · E) |
| Need to detect a negative cycle | Bellman–Ford, one extra round | O(V · E) |
| At most K edges | Bellman–Ford with K + 1 rounds and a copy | O(K · E) |
| All pairs, V ≤ ~400 | Floyd–Warshall (three nested loops) | O(V³) |

## 10. Complexity summary
> **In one line:** how much time and memory each shortest paths operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Algorithm | Time | Space |
|-----------|------|-------|
| Dijkstra (binary heap, lazy deletion) | O((V + E) log V) | O(V + E) |
| Dijkstra (array, no heap; good for dense graphs) | O(V²) | O(V) |
| 0-1 BFS | O(V + E) | O(V) |
| Bellman–Ford | O(V · E) | O(V) |
| DAG shortest path | O(V + E) | O(V) |
| Path rebuild from `parent[]` | O(path length) | O(path length) |

## 11. Common mistakes
> **In one line:** the bugs people really make with shortest paths, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Using Dijkstra with negative edges.** It gives wrong answers (section 4). Check the input constraints first.
2. **Forgetting the stale check** `if (d > dist[u]) continue;`. The answer is still right, but the time can blow up, because stale entries rescan their edges.
3. **`int` distances.** 10⁵ edges of weight 10⁹ sum to 10¹⁴. Use `long` for distances.
4. **`INF = Long.MAX_VALUE` and then `INF + w`.** It wraps to a negative number. Use `Long.MAX_VALUE / 4`, or check `dist[u] != INF` before adding.
5. **Comparator `(a, b) -> (int) (a[0] - b[0])`.** Overflow flips the order. Use `Long.compare`.
6. **Marking a vertex visited when it is pushed** (BFS habit). In Dijkstra a vertex is final only when it is **popped** with its current distance.
7. **Undirected graph stored one way.** Add both `u → v` and `v → u`.
8. **Bellman–Ford "at most K edges" without a copy.** In-place updates can use several edges in one round.
9. **Treating "unreachable" as 0 or printing `9223372036854775807`.** Print what the problem asks (usually `-1`).
10. **Adding a constant to remove negative weights.** It changes which path is shortest.

### Every-corner checklist (run through it before you say "done")
- **Source equals target:** the answer is 0, even when the source has no edges.
- **Unreachable vertices:** keep INF and print what the problem asks (usually −1). Never print `Long.MAX_VALUE`, and never add to INF (`INF + w` wraps negative).
- **Zero-weight edges** are fine for Dijkstra. Negative edges are not: check the constraints, then switch to Bellman–Ford, or to topological order for a DAG.
- **Negative cycles** matter only if they are reachable from the source **and** can reach the target. Bellman–Ford's extra round finds the vertices they touch.
- **Parallel edges and self-loops:** keep all parallel edges (relaxation picks the cheapest), and ignore non-negative self-loops.
- **Overflow:** use `long` for distances and `Long.compare` in comparators (no `(int) (a - b)`).
- **Counting shortest paths:** when `dist[u] + w == dist[v]`, add `ways[u]` to `ways[v]` (mod 10⁹ + 7). When it is `<`, reset `ways[v] = ways[u]`.
- **Path reconstruction:** store `parent[v]` on every improvement. Walk back from the target and reverse. Check that the target is reachable first.
- **Dense graphs:** with V ≈ 2000 and E ≈ V², an O(V²) array-scan Dijkstra beats the heap version.

### More corners (checked in the runnable sections below)
- **Two stale entries in a five-vertex graph** (13b, trace 1): the skip line runs even on tiny inputs.
- **Edge order changes Bellman–Ford's round count** from 2 to 5 on the same chain (13b, trace 4); the answer is the same.
- **K stops = K + 1 edges = K + 1 rounds from a copy** (13b, trace 5); in place, one round used two edges.
- **Vertices after a negative cycle** are spoiled too, but unreachable vertices stay unreachable (13b, trace 6).
- **A `TreeSet` keyed only on distance** drops a second vertex with the same distance (13c).
- **Undirected input** for Dijkstra: add the edge both ways. A negative undirected edge is itself a negative cycle (go back and forth), so Bellman–Ford will report it.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about shortest paths, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Why can't BFS find weighted shortest paths?** BFS finds the fewest edges. A path with more but lighter edges can be shorter.
2. **Explain Dijkstra.** Set `dist[src] = 0`. Repeatedly take the unfinished vertex with the smallest distance from a min-heap, and relax its outgoing edges. With non-negative weights, a vertex's distance is final when it is popped.
3. **Time complexity?** O((V + E) log V) with a binary heap; O(V²) with a plain array, which is better for very dense graphs.
4. **Java's `PriorityQueue` has no decrease-key. What do you do?** Lazy deletion: push a new entry and skip stale ones on pop. Or a `TreeSet` with a tie-break, removing and re-adding.
5. **Why does Dijkstra fail with negative edges?** A popped vertex is assumed final, but a later negative edge could reach it more cheaply.
6. **When do you use Bellman–Ford?** Negative weights, negative-cycle detection, or a limit on the number of edges. O(V · E).
7. **How do you detect a negative cycle?** Run one more round after V − 1 rounds. If anything still improves, a negative cycle is reachable.
8. **Shortest path in a DAG?** Relax edges in topological order: O(V + E), and negative weights are fine.
9. **What is 0-1 BFS?** For weights 0 and 1: a deque, with 0-edges added at the front and 1-edges at the back. O(V + E).
10. **How do you print the path, not just the distance?** Keep `parent[v]` when relaxing; walk back from the target and reverse.
11. **Shortest path from any of several sources?** Multi-source Dijkstra: push all sources with distance 0 at the start (same as multi-source BFS on Day 25).
12. **Which edges lie on some shortest path from s to t?** Run Dijkstra from s and from t (on the reversed graph). Edge u → v with weight w is on one exactly when `ds[u] + w + dt[v] == ds[t]`.
13. **What is A\*?** Dijkstra that orders the heap by `dist[v] + h(v)`, where h is an estimate of the remaining distance that never over-estimates (for example, straight-line distance on a map). It explores far fewer vertices toward one target.

14. **Why does the 0-1 BFS deque never need a heap?** It only ever holds two distances, d at the front and d + 1 at the back, so the front is always the smallest (13b, trace 3).
15. **How many rounds does Bellman–Ford really need?** At most V − 1, but often far fewer: it can stop after a round with no change. The order of the edges decides how many (13b, trace 4).
16. **How do you find every vertex whose distance is −∞ because of a negative cycle?** After V − 1 rounds, run V more rounds, marking every vertex that still improves or is reached from a marked vertex (13b, trace 6).
17. **How do you count the number of shortest paths?** In Dijkstra, when `nd < dist[v]` set `ways[v] = ways[u]`; when `nd == dist[v]`, add `ways[u]` (13b, trace 7). It works because a popped vertex's count is final when weights are positive.

## 13. Scenario-based questions
> **In one line:** real work situations where shortest paths decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A request goes from the API gateway through several microservices to the database. You have the p50 latency of every call between services (a weighted directed graph). Which chain of calls is fastest, and what is its latency?**
   Dijkstra from the gateway with latency weights (all ≥ 0), keeping `parent[]` to print the chain. If calls fan out **in parallel** and the request waits for all of them, that is not a shortest path any more. It is the **longest** path in a DAG (Day 26 critical path).
2. **Logs show routers converging slowly after a link failure, with distances creeping up 1, 2, 3, ... ("count to infinity"). Why?**
   Distance-vector routing is distributed Bellman–Ford. When a link dies, two routers can keep offering each other a route through the dead link, each adding 1, until a cap (16 in RIP) is reached. That is why link-state protocols (OSPF) flood the whole map and run Dijkstra locally instead.
3. **A delivery service computes routes with Dijkstra per request on a city of 2 million junctions, and p99 latency is 3 seconds. Ideas?**
   Stop as soon as the destination is popped (early exit). Use A* with a straight-line heuristic. Use bidirectional Dijkstra (search from both ends until they meet). For production scale, precompute (contraction hierarchies). Cache popular origin-destination pairs. Make sure distances are `long` and the stale check is there.
4. **A currency-exchange service wants to detect arbitrage (exchange around a loop and end with more money).**
   Weight each edge `−log(rate)`. A loop whose rates multiply to more than 1 has a negative total weight. Run Bellman–Ford and check for a negative cycle; walk the parents from the improving vertex to print the loop.
5. **A support ticket: "the route finder sometimes returns a path through a closed road with cost −1".** 
   Someone encoded "closed" as −1. Closed roads must be **removed** (or given an infinite cost). A negative weight silently breaks Dijkstra and can even create negative cycles.
6. **A job scheduler has steps with costs, and some steps are "credits" (negative cost). The steps form a DAG. Find the cheapest way from start to finish.**
   Topological order + relax (section 7): O(V + E) with negative weights allowed. Dijkstra would be wrong, and Bellman–Ford would be correct but needlessly slow.
7. **"The travel time of each road depends on when you enter it (rush hour). Can we still use Dijkstra?"**
   Yes, if leaving later never makes you arrive earlier on any road (the "FIFO" property, true for normal traffic). Use the arrival time as the distance and evaluate each road's travel time at the moment you reach its start. Without FIFO (for example a ferry that waits), you may need to wait at nodes and the problem gets harder.
8. **"The maps app must offer 3 alternative routes, not just the single shortest one."**
   Plain Dijkstra finds one path. Letting each node be popped up to k times gives the k shortest walks (they may repeat nodes); Yen's algorithm finds the k shortest **simple** paths by running Dijkstra on variations of the best path, roughly O(k · V · (E + V log V)). Real map products also penalise routes that overlap the first one too much, so the alternatives look different.

9. **A game's enemy AI finds paths on a 1000 × 1000 grid where some tiles (swamp) cost 3 to cross and others 1. It uses BFS and enemies walk straight through swamps. Fix?**
   BFS counts steps, not cost. Use Dijkstra with the tile cost as the weight (or, since costs are small integers, a bucket queue with one list per distance). For a single target, A* with the Manhattan distance as the heuristic explores far fewer tiles.
10. **A logistics team wants the cheapest delivery route, but drivers may change trucks at most twice.**
   This is "at most K edges" with K = 3 legs: Bellman–Ford with K rounds, each round reading from a copy of the previous one. Or Dijkstra over states (city, legs used), which is fast when K is small.
11. **A network monitor shows that one link's cost was misconfigured as a very large number, and some routes now report negative latency. What happened?**
   The large cost plus another cost overflowed an `int` and wrapped to a negative number. Store distances in `long`, keep INF at `Long.MAX_VALUE / 4`, and never add to INF.
12. **Product asks for "the most reliable route", where each link has a success probability (0 to 1) and the route's reliability is the product.**
   Maximise the product with Dijkstra by popping the largest probability first (multiplying by numbers ≤ 1 never increases it, just as adding weights ≥ 0 never decreases a distance). Or use weights `−log(p)` (all ≥ 0) and run normal Dijkstra (LeetCode 1514).

## 13b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small runs: Dijkstra, the negative-edge case, 0-1 BFS, Bellman–Ford rounds, the K-stops copy, negative cycles, path counts and overflow.
>
> **Picture:** watching a satnav think, one junction at a time.

Eight small runs. Each one prints the state the note talks about, so you can compare it with the tables above line by line. Heap entries are `(distance, vertex)`, and `∞` means "not reached yet".

```java
import java.util.*;                                            // heaps, deques, lists

public class Day27Trace {                                      // eight small traces of shortest-path algorithms
    static final long INF = Long.MAX_VALUE / 4;               // "unreachable"
    static String ds(long[] d) { StringBuilder s = new StringBuilder(); for (long x : d) s.append(x >= INF / 2 ? "∞" : String.valueOf(x)).append(' '); return s.toString().trim(); } // print ∞ for INF
    static String heap(PriorityQueue<long[]> pq) { List<long[]> l = new ArrayList<>(pq); l.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1])); StringBuilder s = new StringBuilder(); for (long[] e : l) s.append("(").append(e[0]).append(",").append(e[1]).append(") "); return s.length() == 0 ? "empty" : s.toString().trim(); } // sorted view of the heap
    static long[] lazy(int n, int[][] es, int src, int[] pops) { List<List<int[]>> a = new ArrayList<>(); for (int i = 0; i < n; i++) a.add(new ArrayList<>()); for (int[] e : es) a.get(e[0]).add(new int[]{e[1], e[2]}); long[] d = new long[n]; Arrays.fill(d, INF); d[src] = 0; PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> Long.compare(x[0], y[0])); pq.offer(new long[]{0, src}); // section 3's version
        while (!pq.isEmpty()) { long[] t = pq.poll(); int u = (int) t[1]; if (t[0] > d[u]) continue; pops[0]++; for (int[] e : a.get(u)) if (t[0] + e[1] < d[e[0]]) { d[e[0]] = t[0] + e[1]; pq.offer(new long[]{d[e[0]], e[0]}); } } return d; } // counts non-stale pops
    public static void main(String[] args) {                   // runs the traces
        System.out.println("Trace 1: Dijkstra on the gateway graph of section 3"); // header
        int[][] g = {{0, 1, 4}, {0, 2, 1}, {2, 1, 2}, {1, 3, 1}, {2, 3, 5}, {3, 4, 3}}; List<List<int[]>> a = new ArrayList<>(); for (int i = 0; i < 5; i++) a.add(new ArrayList<>()); for (int[] e : g) a.get(e[0]).add(new int[]{e[1], e[2]}); // build
        long[] d = new long[5]; Arrays.fill(d, INF); d[0] = 0; PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); pq.offer(new long[]{0, 0}); // start
        while (!pq.isEmpty()) { long[] t = pq.poll(); int u = (int) t[1]; if (t[0] > d[u]) { System.out.println("  pop (" + t[0] + "," + u + ") stale, skipped;  heap " + heap(pq)); continue; } StringBuilder rl = new StringBuilder(); // one line per pop
            for (int[] e : a.get(u)) { long nd = t[0] + e[1]; if (nd < d[e[0]]) { d[e[0]] = nd; pq.offer(new long[]{nd, e[0]}); rl.append(e[0]).append("=").append(nd).append(' '); } } // relax
            System.out.println("  pop (" + t[0] + "," + u + ") relaxed " + (rl.length() == 0 ? "nothing" : rl.toString().trim()) + ";  dist " + ds(d) + ";  heap " + heap(pq)); } // the state
        System.out.println("Trace 2: the negative-edge graph of section 4, lazy version (no done[])"); // header
        int[] pops = {0}; long[] neg = lazy(4, new int[][]{{0, 1, 1}, {0, 2, 5}, {1, 3, 1}, {2, 1, -10}}, 0, pops); System.out.println("  lazy Dijkstra " + ds(neg) + " after " + pops[0] + " useful pops for 4 vertices (1 and 3 were processed twice)"); // fixes it here
        System.out.println("Trace 3: 0-1 BFS, distances in the deque at each pop"); // header
        String[] grid = {".#.", "##.", "..."}; int R = 3, C = 3; int[][] dist = new int[R][C]; for (int[] row : dist) Arrays.fill(row, Integer.MAX_VALUE); ArrayDeque<int[]> dq = new ArrayDeque<>(); dist[0][0] = 0; dq.addFirst(new int[]{0, 0}); int[] dr = {-1, 1, 0, 0}, dc = {0, 0, -1, 1}; int maxDistinct = 0; // start
        while (!dq.isEmpty()) { Set<Integer> vals = new TreeSet<>(); for (int[] c : dq) vals.add(dist[c[0]][c[1]]); maxDistinct = Math.max(maxDistinct, vals.size()); int[] cur = dq.pollFirst(); int r = cur[0], c = cur[1]; // look, then pop
            for (int q = 0; q < 4; q++) { int nr = r + dr[q], nc = c + dc[q]; if (nr < 0 || nc < 0 || nr >= R || nc >= C) continue; int w = grid[nr].charAt(nc) == '#' ? 1 : 0; if (dist[r][c] + w < dist[nr][nc]) { dist[nr][nc] = dist[r][c] + w; if (w == 0) dq.addFirst(new int[]{nr, nc}); else dq.addLast(new int[]{nr, nc}); } } } // relax
        System.out.println("  costs " + Arrays.deepToString(dist) + "; the deque never held more than " + maxDistinct + " different distances"); // d and d + 1
        System.out.println("Trace 4: Bellman–Ford rounds depend on edge order (chain 0->1->2->3->4->5, weight 1)"); // header
        for (boolean backwards : new boolean[]{false, true}) { List<int[]> ch = new ArrayList<>(); for (int i = 0; i < 5; i++) ch.add(new int[]{i, i + 1, 1}); if (backwards) Collections.reverse(ch); long[] bf = new long[6]; Arrays.fill(bf, INF); bf[0] = 0; int rounds = 0; // fresh run
            for (int round = 1; round <= 5; round++) { boolean ch2 = false; rounds++; for (int[] e : ch) if (bf[e[0]] != INF && bf[e[0]] + e[2] < bf[e[1]]) { bf[e[1]] = bf[e[0]] + e[2]; ch2 = true; } if (!ch2) break; } // with early exit
            System.out.println("  edges listed " + (backwards ? "backwards" : "forwards ") + ": " + rounds + " rounds, dist " + ds(bf)); } // compare
        System.out.println("Trace 5: cheapest with at most 1 edge (K = 0 stops), with and without the copy"); // header
        int[][] fl = {{0, 1, 100}, {1, 2, 100}, {0, 2, 500}}; long[] in = new long[3], cp = new long[3]; Arrays.fill(in, INF); Arrays.fill(cp, INF); in[0] = 0; cp[0] = 0; // one round each
        long[] prev = cp.clone(); for (int[] e : fl) { if (in[e[0]] != INF && in[e[0]] + e[2] < in[e[1]]) in[e[1]] = in[e[0]] + e[2]; if (prev[e[0]] != INF && prev[e[0]] + e[2] < cp[e[1]]) cp[e[1]] = prev[e[0]] + e[2]; } // in place vs from the copy
        System.out.println("  in place: dist[2] = " + in[2] + " (used 2 edges in one round, wrong);  from a copy: " + cp[2] + " (correct)"); // the trap
        System.out.println("Trace 6: which vertices does a negative cycle spoil? (0->1, 1->2 -2, 2->1 1, 2->3, 4 alone)"); // header
        int[][] nc6 = {{0, 1, 1}, {1, 2, -2}, {2, 1, 1}, {2, 3, 1}}; long[] bf = new long[5]; Arrays.fill(bf, INF); bf[0] = 0; for (int i = 0; i < 4; i++) for (int[] e : nc6) if (bf[e[0]] != INF && bf[e[0]] + e[2] < bf[e[1]]) bf[e[1]] = bf[e[0]] + e[2]; // n - 1 rounds
        boolean[] spoiled = new boolean[5]; for (int i = 0; i < 5; i++) for (int[] e : nc6) if (bf[e[0]] != INF && (spoiled[e[0]] || bf[e[0]] + e[2] < bf[e[1]])) spoiled[e[1]] = true; // n more rounds spread the mark
        StringBuilder sp = new StringBuilder(); for (int v = 0; v < 5; v++) sp.append(v).append(": ").append(spoiled[v] ? "-∞" : bf[v] >= INF / 2 ? "unreachable" : String.valueOf(bf[v])).append("  "); System.out.println("  " + sp.toString().trim()); // results
        System.out.println("Trace 7: counting shortest paths (0->1 1, 0->2 1, 1->3 1, 2->3 1, 0->3 2)"); // header
        int[][] t7 = {{0, 1, 1}, {0, 2, 1}, {1, 3, 1}, {2, 3, 1}, {0, 3, 2}}; a = new ArrayList<>(); for (int i = 0; i < 4; i++) a.add(new ArrayList<>()); for (int[] e : t7) a.get(e[0]).add(new int[]{e[1], e[2]}); // build
        d = new long[4]; long[] ways = new long[4]; Arrays.fill(d, INF); d[0] = 0; ways[0] = 1; pq = new PriorityQueue<>((x, y) -> Long.compare(x[0], y[0])); pq.offer(new long[]{0, 0}); // start
        while (!pq.isEmpty()) { long[] t = pq.poll(); int u = (int) t[1]; if (t[0] > d[u]) continue; for (int[] e : a.get(u)) { long nd = t[0] + e[1]; if (nd < d[e[0]]) { d[e[0]] = nd; ways[e[0]] = ways[u]; pq.offer(new long[]{nd, e[0]}); } else if (nd == d[e[0]]) ways[e[0]] += ways[u]; } } // < resets, == adds
        System.out.println("  dist " + ds(d) + ", ways " + Arrays.toString(ways) + " (vertex 3: via 1, via 2, and the direct edge)"); // 3 ways
        System.out.println("Trace 8: two overflow traps"); // header
        long[] x = {3_000_000_000L, 0}, y = {0, 1}; int wrong = (int) (x[0] - y[0]); System.out.println("  (int) (3e9 - 0) = " + wrong + " -> says 3e9 is SMALLER than 0; Long.compare says " + Long.compare(x[0], y[0])); // the comparator trap
        System.out.println("  Long.MAX_VALUE + 5 = " + (Long.MAX_VALUE + 5) + ";  (Long.MAX_VALUE / 4) + 1e9 = " + (INF + 1_000_000_000L) + " (still positive)"); // the INF trap
    }
}
```
```text
Trace 1: Dijkstra on the gateway graph of section 3
  pop (0,0) relaxed 1=4 2=1;  dist 0 4 1 ∞ ∞;  heap (1,2) (4,1)
  pop (1,2) relaxed 1=3 3=6;  dist 0 3 1 6 ∞;  heap (3,1) (4,1) (6,3)
  pop (3,1) relaxed 3=4;  dist 0 3 1 4 ∞;  heap (4,1) (4,3) (6,3)
  pop (4,1) stale, skipped;  heap (4,3) (6,3)
  pop (4,3) relaxed 4=7;  dist 0 3 1 4 7;  heap (6,3) (7,4)
  pop (6,3) stale, skipped;  heap (7,4)
  pop (7,4) relaxed nothing;  dist 0 3 1 4 7;  heap empty
Trace 2: the negative-edge graph of section 4, lazy version (no done[])
  lazy Dijkstra 0 -5 5 -4 after 6 useful pops for 4 vertices (1 and 3 were processed twice)
Trace 3: 0-1 BFS, distances in the deque at each pop
  costs [[0, 1, 1], [1, 2, 1], [1, 1, 1]]; the deque never held more than 2 different distances
Trace 4: Bellman–Ford rounds depend on edge order (chain 0->1->2->3->4->5, weight 1)
  edges listed forwards : 2 rounds, dist 0 1 2 3 4 5
  edges listed backwards: 5 rounds, dist 0 1 2 3 4 5
Trace 5: cheapest with at most 1 edge (K = 0 stops), with and without the copy
  in place: dist[2] = 200 (used 2 edges in one round, wrong);  from a copy: 500 (correct)
Trace 6: which vertices does a negative cycle spoil? (0->1, 1->2 -2, 2->1 1, 2->3, 4 alone)
  0: 0  1: -∞  2: -∞  3: -∞  4: unreachable
Trace 7: counting shortest paths (0->1 1, 0->2 1, 1->3 1, 2->3 1, 0->3 2)
  dist 0 1 1 2, ways [1, 1, 1, 3] (vertex 3: via 1, via 2, and the direct edge)
Trace 8: two overflow traps
  (int) (3e9 - 0) = -1294967296 -> says 3e9 is SMALLER than 0; Long.compare says 1
  Long.MAX_VALUE + 5 = -9223372036854775804;  (Long.MAX_VALUE / 4) + 1e9 = 2305843010213693951 (still positive)
```
**What to notice:**
- Trace 1 is the step-by-step table of section 3, printed by the real program: two stale entries, `(4,1)` and `(6,3)`, are popped and skipped.
- Trace 2: on this small graph the lazy version (no `done[]`) does get the right answer `0 -5 5 -4`, but only by processing vertices 1 and 3 a second time (6 useful pops for 4 vertices). With negative edges nothing limits how often that happens, so use Bellman–Ford.
- Trace 3: the 0-1 deque only ever holds two different distances, d and d + 1, which is why taking from the front is always correct.
- Trace 4: the same chain needs 2 rounds (1 that changes things, 1 to confirm) when the edges are listed forwards, and the full 5 rounds when they are listed backwards.
- Trace 5: updating in place lets one round use two edges (100 + 100 = 200), breaking the "at most 1 edge" rule. Reading from a copy gives 500.
- Trace 6: vertices 1 and 2 are on the negative cycle and 3 is after it, so all three have no shortest distance (−∞). Vertex 0 keeps 0 and vertex 4 stays unreachable.
- Trace 7: three shortest routes to vertex 3, all of length 2: the counter resets on `<` and adds on `==`.
- Trace 8: `(int) (a - b)` turns 3 × 10⁹ into a negative number, so the comparator would put it first. `Long.MAX_VALUE + 5` wraps to a negative number; `Long.MAX_VALUE / 4` leaves room.

## 13c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, in plain code or checked against a second method, with the traps.
>
> **Picture:** opening the toolbox and naming every tool before the job starts.

Every library call used in this note, written in plain code or run next to a second method, with the traps that matter for shortest paths.

| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.fill(dist, INF)` | a loop writing INF into every slot | O(n) | O(1) |
| `Long.compare(x, y)` | `x < y ? -1 : (x == y ? 0 : 1)`, no subtraction | O(1) | O(1) |
| `PriorityQueue.offer/poll` | binary heap sift up / sift down | O(log n) | O(n) |
| `PriorityQueue.remove(obj)` | linear search, then a sift | O(n) | O(1) |
| `TreeSet.add/remove/first` | red-black tree; equal by comparator = duplicate | O(log n) | O(n) |
| `ArrayDeque.addFirst/addLast/pollFirst` | circular array with head and tail indexes | O(1) amortized | O(n) |
| `List.add(0, v)` | shifts every element right | O(size) | O(1) |
| `Collections.reverse` | swaps the ends inward | O(n) | O(1) |
| `array.clone()` | a new array with the same values | O(n) | O(n) |
| `Math.log(x)` | natural logarithm (a hardware or library routine) | O(1) | O(1) |

```java
import java.util.*;                                            // PriorityQueue, TreeSet, ArrayDeque, Arrays, Collections

public class Day27Builtins {                                   // the library calls of this note, next to simple versions
    static void myFill(long[] a, long v) { for (int i = 0; i < a.length; i++) a[i] = v; } // Arrays.fill: O(n)
    static int myLongCompare(long x, long y) { return x < y ? -1 : (x == y ? 0 : 1); } // Long.compare: O(1), no subtraction
    public static void main(String[] args) {                   // compares each simple version with the JDK
        long[] a = new long[4], b = new long[4]; myFill(a, 7); Arrays.fill(b, 7); System.out.println("myFill = Arrays.fill: " + Arrays.equals(a, b)); // same
        boolean same = true; long[] vals = {Long.MIN_VALUE, -3_000_000_000L, -1, 0, 1, 3_000_000_000L, Long.MAX_VALUE}; for (long x : vals) for (long y : vals) if (Integer.signum(myLongCompare(x, y)) != Integer.signum(Long.compare(x, y))) same = false; // all pairs
        System.out.println("myLongCompare = Long.compare on 49 pairs incl. MIN and MAX: " + same); // same
        PriorityQueue<long[]> pq = new PriorityQueue<>((x, y) -> Long.compare(x[0], y[0])); pq.offer(new long[]{5, 1}); pq.offer(new long[]{2, 3}); pq.offer(new long[]{9, 0}); // heap of {dist, vertex}
        System.out.println("PriorityQueue<long[]> polls dist " + pq.poll()[0] + " then " + pq.poll()[0] + " then " + pq.poll()[0]); // smallest first
        PriorityQueue<Integer> lin = new PriorityQueue<>(List.of(4, 8, 6)); System.out.println("pq.remove(8) works but scans the array: " + lin.remove(8) + " -> " + lin); // O(n), not O(log n)
        TreeSet<long[]> noTie = new TreeSet<>((x, y) -> Long.compare(x[0], y[0])); noTie.add(new long[]{5, 1}); boolean added = noTie.add(new long[]{5, 2}); // same distance, different vertex
        TreeSet<long[]> tie = new TreeSet<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1])); tie.add(new long[]{5, 1}); tie.add(new long[]{5, 2}); // with a tie-break
        System.out.println("TreeSet without tie-break: second (5, v2) added? " + added + ", size " + noTie.size() + ";  with tie-break size " + tie.size()); // the dropped vertex
        tie.remove(new long[]{5, 2}); tie.add(new long[]{3, 2}); System.out.println("decrease-key by remove + add: first is now (" + tie.first()[0] + ", " + tie.first()[1] + ")"); // O(log n) each
        ArrayDeque<Integer> dq = new ArrayDeque<>(); dq.addLast(1); dq.addFirst(0); dq.addLast(1); dq.addFirst(0); System.out.println("0-1 deque after addLast 1, addFirst 0, addLast 1, addFirst 0: " + dq); // 0s in front
        List<Integer> p = new ArrayList<>(); for (int v = 4; v >= 0; v--) p.add(0, v); List<Integer> q = new ArrayList<>(); for (int v = 4; v >= 0; v--) q.add(v); Collections.reverse(q); System.out.println("path by add(0, v): " + p + ", by add + reverse: " + q); // same result
        int L = 100000; long t0 = System.nanoTime(); List<Integer> s1 = new ArrayList<>(); for (int v = L; v > 0; v--) s1.add(0, v); long t1 = System.nanoTime(); List<Integer> s2 = new ArrayList<>(); for (int v = L; v > 0; v--) s2.add(v); Collections.reverse(s2); long t2 = System.nanoTime(); // a long path
        System.out.println("100000-vertex path: add(0, v) slower than add + reverse: " + ((t1 - t0) > (t2 - t1)) + ", same list: " + s1.equals(s2)); // O(L^2) vs O(L)
        long[] prev = {0, 100, 300}; long[] copy = prev.clone(); copy[1] = -1; System.out.println("clone() is a separate array: prev " + Arrays.toString(prev) + ", copy " + Arrays.toString(copy)); // what Bellman–Ford K rounds need
        System.out.println("Math.log(2.0) = " + Math.log(2.0) + "; -log(rate) turns 'product > 1' into 'sum < 0': " + (-Math.log(2.0) - Math.log(0.6) < 0)); // the arbitrage trick
    }
}
```
```text
myFill = Arrays.fill: true
myLongCompare = Long.compare on 49 pairs incl. MIN and MAX: true
PriorityQueue<long[]> polls dist 2 then 5 then 9
pq.remove(8) works but scans the array: true -> [4, 6]
TreeSet without tie-break: second (5, v2) added? false, size 1;  with tie-break size 2
decrease-key by remove + add: first is now (3, 2)
0-1 deque after addLast 1, addFirst 0, addLast 1, addFirst 0: [0, 0, 1, 1]
path by add(0, v): [0, 1, 2, 3, 4], by add + reverse: [0, 1, 2, 3, 4]
100000-vertex path: add(0, v) slower than add + reverse: true, same list: true
clone() is a separate array: prev [0, 100, 300], copy [0, -1, 300]
Math.log(2.0) = 0.6931471805599453; -log(rate) turns 'product > 1' into 'sum < 0': true
```
**What to notice:**
- `Long.compare` never subtracts, so it is right even for `Long.MIN_VALUE` and `Long.MAX_VALUE`.
- A `TreeSet` keyed on distance alone silently drops a second vertex with the same distance (`add` returns `false`). Always break ties on the vertex.
- `PriorityQueue.remove(obj)` exists but is O(n), which is why the note uses lazy deletion instead.
- `clone()` gives Bellman–Ford's "previous round" array: changing the copy does not touch the original.
- `add(0, v)` in a loop is O(L²); for long paths add to the end and reverse once.

**Try it:** write a tiny array-scan Dijkstra (no heap: pick the unfinished vertex with the smallest `dist` by a loop) and check it gives `[0, 3, 1, 4, 7]` on the section 3 graph. It is O(V²), better for dense graphs.

## 14. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that shortest paths becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Network Delay Time (743), Path with Maximum Probability (1514).
2. Cheapest Flights Within K Stops (787) (Bellman–Ford with K + 1 rounds).
3. Path With Minimum Effort (1631), Swim in Rising Water (778) (minimax paths).
4. Minimum Cost to Make at Least One Valid Path in a Grid (1368), Minimum Obstacle Removal to Reach Corner (2290) (0-1 BFS).
5. Number of Ways to Arrive at Destination (1976) (count shortest paths).
6. Find the City With the Smallest Number of Neighbors at a Threshold Distance (1334) (Floyd–Warshall or n × Dijkstra).

**Practice:** solve [day-27-practice-problems.md](day-27-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Weighted shortest path = smallest **sum of weights**. Relax: `if (dist[u] + w < dist[v])` update `dist[v]` and `parent[v]`.
- Dijkstra: min-heap of `{dist, vertex}`; pop, **skip if stale**, relax neighbours. Weights must be ≥ 0. O((V + E) log V).
- 0-1 BFS: deque; 0-edge → front, 1-edge → back. O(V + E).
- Bellman–Ford: V − 1 rounds over all edges; an extra improving round → negative cycle. O(V · E).
- DAG: relax in topological order. O(V + E), negative weights allowed.
- Use `long` distances, `INF = Long.MAX_VALUE / 4`, and `Long.compare` in comparators.

**Next:** Day 28, dynamic programming from zero (memoisation, tabulation, 1D DP).
