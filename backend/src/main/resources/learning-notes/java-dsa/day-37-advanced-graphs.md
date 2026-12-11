# Day 37: Advanced Graphs (Floyd–Warshall, bridges and articulation points, strongly connected components)

## 1. Simple explanation
> **In one line:** three power tools: all-pairs shortest paths (Floyd–Warshall), weak links (bridges and cut points), and tight-knit groups (SCCs).
>
> **Picture:** a city planner's kit: a distance chart between every pair of towns, a list of roads whose closure cuts the map in two, and the neighbourhoods where every street is reachable from every other.

Day 25 taught you to walk a graph, Day 26 to order it, and Day 27 to find the cheapest route from **one** start. Today answers three new questions:

1. **"What's the shortest distance between every pair of places?"** → **Floyd–Warshall**.
2. **"Which single road (or junction) would split the map if it broke?"** → **bridges** and **articulation points** (cut points).
3. **"Which groups of places can all reach each other in a one-way road network?"** → **strongly connected components (SCCs)**.

**Child-level picture:**
- **Floyd–Warshall** is like asking, for each town k one at a time: "If I'm allowed to pass through town k, does any trip get shorter?" After you've asked about every town, every trip is as short as it can be.
- **A bridge** is a rope bridge between two islands that has no other connection: cut it and you can't get across. A **cut point** is a town where, if it closes, some towns can't reach each other anymore.
- **An SCC** is a group of friends who can all pass a note to each other through one-way passing rules, directly or through others in the group.

Where you meet it at work:
- **Network reliability:** which single link or router failure disconnects part of a data centre (bridges and cut points).
- **Microservices:** services that call each other in a cycle form an SCC; they must be deployed and versioned together, and a cycle often signals a design smell.
- **Build systems and package managers:** an SCC of modules is a circular dependency. Collapse each SCC into one node and the rest is a DAG you can topologically sort (Day 26).
- **Routing tables and distance matrices** for small networks (a few hundred nodes): all-pairs shortest paths with Floyd–Warshall.
- **Web crawling and social graphs:** SCCs find tightly linked communities.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **All-pairs shortest paths** | The shortest distance from every vertex to every other vertex |
| **Floyd–Warshall** | DP over "which vertices may be used as stops in the middle"; O(V³) |
| **Negative cycle** | A loop whose weights add up below 0; shortest paths through it don't exist |
| **Bridge** | An edge whose removal increases the number of connected components |
| **Articulation point (cut vertex)** | A vertex whose removal increases the number of connected components |
| **`tin[u]`** | The time the DFS first reached u |
| **`low[u]`** | The smallest `tin` reachable from u's DFS subtree using tree edges down and at most one back edge up |
| **Back edge** | An edge from a vertex to an ancestor already on the DFS path |
| **Strongly connected** | u can reach v **and** v can reach u (directed graphs) |
| **SCC** | A maximal group of vertices that are all strongly connected to each other |
| **Condensation** | The DAG you get by shrinking each SCC into one node |
| **Transpose (reverse) graph** | The same graph with every edge flipped |
| **low-link** | The smallest entry time reachable from a vertex's subtree using at most one back edge (example: `low[v] > tin[u]` means u–v is a bridge) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Vertex / edge** | A dot and a line between two dots | a town and a road |
| **Directed / undirected** | One-way arrows or two-way lines | one-way street vs normal street |
| **Weight** | The number on an edge: length, time or cost | road 0 → 1 costs 5 |
| **Parallel edges** | Two or more edges between the same pair | two cables between servers 1 and 2 |
| **Self-loop** | An edge from a vertex to itself | 3 → 3 |
| **INF** | A stand-in for "no path", big but safe to add once | `Long.MAX_VALUE / 4` |
| **Relax** | Try a detour and keep it if it is shorter | 0 → 1 → 2 beats 0 → 2 |
| **DFS tree** | The edges a DFS walks down the first time it meets each vertex | parent → child links |
| **Tree edge** | An edge the DFS used to reach a new vertex | 1 → 3 in section 4 |
| **Finish time** | The moment a DFS is done with a vertex and everything below it | vertex 5 finishes first |
| **Source / sink (of a DAG)** | A node with no arrows in / no arrows out | the top / bottom of a family tree |
| **Topological order** | An order where every arrow points forward | 0, 1, 2 for the SCCs of section 5 |
| **Transitive closure** | The table "can i reach j at all?" for every pair | 1 → 2 → 3 makes 1 reach 3 |
| **Literal (2-SAT)** | A flag or its opposite | "x ON" or "x OFF" |
| **Implication** | An arrow "if this, then that" | NOT p → q |
| **CSR (compressed adjacency)** | All edges in one array, grouped by start vertex, plus a start index per vertex | `start[]`, `to[]` |
| **Stack frame** | The memory one method call uses while it runs | one `dfs` call |

## 3. Floyd–Warshall: every pair at once
> **In one line:** for each middle vertex k, improve every pair (i, j) by going through k: O(V³).
>
> **Picture:** asking each town in turn, "would a stopover here make any trip shorter?".

**The DP:** `d[k][i][j]` = shortest i → j using only vertices 0..k−1 as middle stops. Adding vertex k as a possible stop gives one new choice: go i → k → j. So:
```
d[i][j] = min(d[i][j], d[i][k] + d[k][j])      for k = 0, 1, ..., n−1 (outer loop)
```
The k dimension can be dropped (updating in place is safe), so the table is just n × n.

```java
import java.util.ArrayList;                       // to rebuild a path
import java.util.Arrays;                          // fill and printing
import java.util.List;                            // list interface

public class FloydWarshall {  // the whole program: FloydWarshall
    static final long INF = Long.MAX_VALUE / 4;   // "no road"; /4 so INF + INF still doesn't overflow

    public static void main(String[] args) {  // the program starts here
        int n = 4;                                // cities 0..3
        long[][] d = new long[n][n];              // d[i][j] = best known distance from i to j
        int[][] nxt = new int[n][n];              // nxt[i][j] = first hop on the best path i → j (-1 = none)
        for (int i = 0; i < n; i++) {             // start: nothing is known
            Arrays.fill(d[i], INF);               // every pair unreachable...
            Arrays.fill(nxt[i], -1);              // ...with no first hop
            d[i][i] = 0;                          // ...except staying where you are
            nxt[i][i] = i;                        // the path i → i is just i
        }
        int[][] roads = {{0, 1, 5}, {0, 3, 10}, {1, 2, 3}, {2, 3, 1}}; // one-way roads {from, to, km}
        for (int[] r : roads) {                   // load the direct roads
            d[r[0]][r[1]] = Math.min(d[r[0]][r[1]], r[2]); // keep the shortest if a pair has two roads
            nxt[r[0]][r[1]] = r[1];               // the first hop of a direct road is its end
        }
        for (int k = 0; k < n; k++)               // allow city k as a stop in the middle (k MUST be the outer loop)
            for (int i = 0; i < n; i++)           // every start
                for (int j = 0; j < n; j++)       // every end
                    if (d[i][k] < INF && d[k][j] < INF && d[i][k] + d[k][j] < d[i][j]) { // going through k is shorter
                        d[i][j] = d[i][k] + d[k][j]; // take the detour through k
                        nxt[i][j] = nxt[i][k];    // the first hop is now the first hop towards k
                    }
        for (int i = 0; i < n; i++)               // a negative d[i][i] would mean a negative cycle through i
            if (d[i][i] < 0) System.out.println("negative cycle through " + i);  // report it (silent here: no negative roads)
        for (long[] row : d) {                    // print the distance table
            StringBuilder sb = new StringBuilder();  // collect the output, print once
            for (long x : row) sb.append(x >= INF ? "INF" : String.valueOf(x)).append(' '); // INF for unreachable
            System.out.println(sb.toString().trim());  // print without a trailing space
        }
        List<Integer> path = new ArrayList<>();   // rebuild the best path 0 → 3
        for (int at = 0; at != 3; at = nxt[at][3]) path.add(at); // follow first hops until the end
        path.add(3);                              // the end itself
        System.out.println("path 0 -> 3: " + path + ", " + d[0][3] + " km"); // [0, 1, 2, 3], 9 km
    }
}
```
- **Time:** O(V³). **Space:** O(V²).
- **Why k must be the outer loop:** when k is processed, `d[i][k]` and `d[k][j]` must already be final for "stops among 0..k−1". With k innermost, a pair is finished before the stops it needs have been improved.
- **Negative edges are fine** (unlike Dijkstra, Day 27), as long as there's no negative cycle. After the run, `d[i][i] < 0` means vertex i is on a negative cycle.
- **Why check `< INF` before adding:** INF + a negative weight would look like a real (huge) distance; INF + INF could overflow if INF were `Long.MAX_VALUE`.

**Measured on the box (JDK 21, random graphs with 5V edges):**

| V | Floyd–Warshall time | Cells wrong if k is the **inner** loop |
|---|---|---|
| 200 | 17 ms | 20,101 of 40,000 (50%) |
| 500 | 112 ms | 154,941 of 250,000 (62%) |
| 1,000 | 319 ms | 639,531 of 1,000,000 (64%) |

So it's fine up to about 1,000 vertices. For bigger sparse graphs, run Dijkstra from every vertex instead: O(V · E log V).

**Dry run: 3 vertices, edges 0 → 1 (4), 1 → 2 (1), 0 → 2 (7)** (INF = no path yet)

| After k | d[0][1] | d[0][2] | d[1][2] | Why it changed |
|---|---|---|---|---|
| start | 4 | 7 | 1 | the direct edges |
| k = 0 | 4 | 7 | 1 | nothing enters vertex 0, so no path improves through it |
| k = 1 | 4 | **5** | 1 | 0 → 1 → 2 = 4 + 1 = 5 < 7 |
| k = 2 | 4 | 5 | 1 | nothing leaves vertex 2 |

`k` must be the **outermost** loop: when a pair uses k as its middle stop, the paths to and from k must already be final for the stops 0..k − 1.

## 4. Bridges and articulation points (Tarjan's low-link)
> **In one line:** DFS entry times plus `low` (the earliest vertex reachable by a back edge) reveal edges and vertices with no detour.
>
> **Picture:** a bridge over a river: if it's the only way across, closing it splits the city.

**The idea:** run a DFS and stamp each vertex with the time you reach it (`tin`). For each vertex, `low` is the earliest time its subtree can "climb back up to" using one back edge.
- Tree edge u → v is a **bridge** if `low[v] > tin[u]`: nothing under v can reach u or anything above it except through this edge.
- A non-root u is a **cut point** if some child v has `low[v] >= tin[u]`: v's subtree can't get above u without passing through u.
- The **root** is a cut point if it has **two or more** DFS children (they can only meet through the root).

```
   0 ─── 1 ─── 3 ─── 4
    \   /       \   /
     \ /         \ /
      2           5        bridge: 1-3      cut points: 1 and 3
```

```java
import java.util.ArrayList;                       // adjacency lists and results
import java.util.List;                            // list interface

public class Bridges {  // the whole program: Bridges
    static List<List<int[]>> adj = new ArrayList<>(); // adj.get(u) = list of {neighbour, edge id}
    static int[] tin, low;                        // discovery time, and the lowest time reachable from the subtree
    static boolean[] isCut;                       // articulation points
    static int timer = 0;                         // the DFS clock
    static List<String> bridges = new ArrayList<>(); // bridges found

    static void dfs(int u, int parentEdge) {      // parentEdge: the edge id we came in by (-1 for the root)
        tin[u] = low[u] = ++timer;                // stamp the time we first reach u
        int children = 0;                         // DFS-tree children (for the root rule)
        for (int[] e : adj.get(u)) {              // every edge u - v
            int v = e[0], id = e[1];              // neighbour and edge id
            if (id == parentEdge) continue;       // don't walk straight back along the same edge
            if (tin[v] != 0) {                    // v already visited: this is a back edge
                low[u] = Math.min(low[u], tin[v]); // u's subtree can climb up to v's time
            } else {                              // v is new: a tree edge
                dfs(v, id);                       // explore v's subtree first
                low[u] = Math.min(low[u], low[v]); // whatever v's subtree reaches, u's subtree reaches too
                if (low[v] > tin[u]) bridges.add(u + "-" + v); // v's subtree can't reach u or above without this edge
                if (parentEdge != -1 && low[v] >= tin[u]) isCut[u] = true; // v's subtree can't get above u: u is a cut point
                children++;                       // one more DFS child
            }
        }
        if (parentEdge == -1 && children > 1) isCut[u] = true; // the root is a cut point iff it has 2+ DFS children
    }

    public static void main(String[] args) {  // the program starts here
        int n = 6;                                // routers 0..5
        int[][] edges = {{0, 1}, {1, 2}, {2, 0}, {1, 3}, {3, 4}, {4, 5}, {5, 3}}; // two triangles joined by 1-3
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>()); // empty lists
        for (int i = 0; i < edges.length; i++) {  // undirected: store both directions with the same id
            adj.get(edges[i][0]).add(new int[]{edges[i][1], i});  // u → v with edge id i
            adj.get(edges[i][1]).add(new int[]{edges[i][0], i});  // v → u with the same id
        }
        tin = new int[n]; low = new int[n]; isCut = new boolean[n]; // 0 = not visited yet
        for (int s = 0; s < n; s++) if (tin[s] == 0) dfs(s, -1); // every component
        List<Integer> cuts = new ArrayList<>();   // collect the cut points
        for (int i = 0; i < n; i++) if (isCut[i]) cuts.add(i);  // every flagged vertex, in order
        System.out.println("bridges: " + bridges); // [1-3]
        System.out.println("cut points: " + cuts); // [1, 3]
    }
}
```
- **Time:** O(V + E), one DFS. **Space:** O(V + E).
- **Why skip by edge id, not by parent vertex:** with two parallel edges between u and v, the second one is a real back edge, so the pair is **not** a bridge. Skipping "the parent vertex" would wrongly skip both.
- **Recursion depth:** a long chain of 10,000+ vertices overflows Java's default stack (measured on Day 25). For big inputs, use an iterative DFS with your own stack (Practice Problems 6 and 7 do this).

## 5. Strongly connected components (Kosaraju's two passes)
> **In one line:** DFS once to get finish order, reverse the edges, then DFS in decreasing finish order: each tree is one SCC.
>
> **Picture:** one-way streets: a neighbourhood where you can drive from any house to any other and back.

**The idea in plain words:**
1. **Pass 1:** DFS on the original graph and list vertices in the order they **finish**.
2. **Pass 2:** take vertices from the **last finished** to the first, and DFS on the **reversed** graph. Each DFS in pass 2 collects exactly one SCC.

Why it works: the vertex that finishes last lies in a "source" SCC of the condensation. In the reversed graph that SCC becomes a "sink", so a DFS from it can't leak into any other SCC.

```
 0 → 1 → 2 → 3 ⇄ 4 → 5
 ↑       │
 └───────┘              SCCs: {0, 1, 2}, {3, 4}, {5}
```

```java
import java.util.ArrayList;                       // adjacency lists
import java.util.List;                            // list interface

public class Kosaraju {  // the whole program: Kosaraju
    static List<List<Integer>> g = new ArrayList<>(), rg = new ArrayList<>(); // the graph and its reverse
    static boolean[] seen;                        // visited flags
    static List<Integer> order = new ArrayList<>(); // vertices by finish time
    static int[] comp;                            // comp[v] = component number

    static void dfs1(int u) {                     // pass 1: record finish order on the original graph
        seen[u] = true;                           // mark u
        for (int v : g.get(u)) if (!seen[v]) dfs1(v); // explore every unvisited neighbour
        order.add(u);                             // u finishes after everything reachable from it
    }

    static void dfs2(int u, int c) {              // pass 2: flood one component on the REVERSED graph
        comp[u] = c;                              // u belongs to component c
        for (int v : rg.get(u)) if (comp[v] == -1) dfs2(v, c); // only vertices not yet assigned
    }

    public static void main(String[] args) {  // the program starts here
        int n = 6;                                // services 0..5
        int[][] calls = {{0, 1}, {1, 2}, {2, 0}, {2, 3}, {3, 4}, {4, 3}, {4, 5}}; // "u calls v"
        for (int i = 0; i < n; i++) { g.add(new ArrayList<>()); rg.add(new ArrayList<>()); } // empty lists
        for (int[] c : calls) { g.get(c[0]).add(c[1]); rg.get(c[1]).add(c[0]); } // edge and reversed edge
        seen = new boolean[n];                    // pass 1
        for (int i = 0; i < n; i++) if (!seen[i]) dfs1(i);  // start from every unvisited vertex
        comp = new int[n];                        // pass 2
        java.util.Arrays.fill(comp, -1);          // nobody assigned yet
        int c = 0;                                // component counter
        for (int i = n - 1; i >= 0; i--) {        // latest finisher first
            int u = order.get(i);                 // that vertex
            if (comp[u] == -1) dfs2(u, c++);      // a new component starts here
        }
        System.out.println("components: " + c);   // 3: {0,1,2}, {3,4}, {5}
        System.out.println(java.util.Arrays.toString(comp)); // [0, 0, 0, 1, 1, 2]
    }
}
```
- **Time:** O(V + E), two DFS passes. **Space:** O(V + E) for the reversed graph.
- **Component numbers come out in topological order** of the condensation (component 0 has no incoming edges from other components). That's handy for DP on the condensation, for example "most nodes collected on one path", and for counting the condensation's sources and sinks (Practice Problem 10 needs max(sources, sinks) new roads).
- **Tarjan's SCC algorithm** does it in one pass with `low` values and a stack; same Big-O, no reversed graph. Learn Kosaraju first: it's easier to get right in an interview.

## 6. Which algorithm?
> **In one line:** small V and all pairs → Floyd; single source → Dijkstra; weak links → Tarjan; one-way groups → Kosaraju or Tarjan.
>
> **Picture:** choosing the right map for the trip.

| Question | Graph | Use | Time |
|---|---|---|---|
| Shortest path from one source, weights ≥ 0 | any | Dijkstra (Day 27) | O(E log V) |
| Shortest path from one source, negative weights | any | Bellman–Ford (Day 27) | O(V · E) |
| Shortest paths between **all** pairs, V ≤ about 1,000 | dense or small | Floyd–Warshall | O(V³) |
| All pairs, big sparse graph, weights ≥ 0 | sparse | Dijkstra from each vertex | O(V · E log V) |
| Can i reach j at all, for all pairs (transitive closure) | small | Floyd–Warshall with booleans (or `BitSet` rows) | O(V³), or O(V³ / 64) with bitsets |
| Single points of failure | undirected | bridges / cut points | O(V + E) |
| Mutual reachability, cycles of dependencies | directed | SCC (Kosaraju or Tarjan) | O(V + E) |

## 7. How it works inside
> **In one line:** long matrices, iterative DFS with explicit stacks, and the reversed graph.
>
> **Picture:** the engine room of the planner's kit.

**`long[][]` tables:** an array of row objects (Day 29). Floyd–Warshall reads `d[k]` (row k) for every i, so copying the row reference into a local variable (`long[] dk = d[k];`) and walking j in the inner loop keeps memory access sequential and lets the JIT remove repeated bounds checks. That's how the measured version above reached 1,000 vertices in about 0.3 s.

**`Arrays.fill(row, INF)`** fills one row; a 2D table needs one call per row. **`Arrays.deepToString`** prints nested arrays (`Arrays.toString` on a `long[][]` prints row addresses like `[J@1b6d3586`). **`clone()` on a 2D array is shallow:** it copies the row references, so both tables share the same rows.

**Recursion in DFS:** every `dfs` call uses a stack frame holding its locals and the for-each iterator. The default thread stack (512 KB to 1 MB) holds roughly 10,000 such frames (Day 25 measured the overflow). The iterative version keeps `{vertex, next-edge index}` on an `int[]` stack instead.

**`ArrayList<int[]>` adjacency with edge ids:** each `int[2]` costs about 24 bytes (16-byte header + 2 × 4). For millions of edges, the "compressed" layout from Day 25 (`start[]`, `to[]`, `id[]` arrays) is 3 to 4 times smaller.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
public class Day37Inside {  // the whole program: Day37Inside
    // What Arrays.fill(row, v) does: one plain loop (for a 2D table you call it once per row)
    static void myFill(long[] a, long v) {  // helper myFill(long[] a, long v)
        for (int i = 0; i < a.length; i++) a[i] = v; // O(length)
    }

    // What Arrays.deepToString(table) does for a long[][]: brackets, commas, row by row
    static String myDeepToString(long[][] t) {  // helper myDeepToString(long[][] t)
        StringBuilder sb = new StringBuilder("["); // outer bracket
        for (int i = 0; i < t.length; i++) {       // each row
            if (i > 0) sb.append(", ");            // separator between rows
            sb.append('[');                        // row bracket
            for (int j = 0; j < t[i].length; j++) { // each value
                if (j > 0) sb.append(", ");        // separator between values
                sb.append(t[i][j]);                // the number as text
            }
            sb.append(']');                        // close the row
        }
        return sb.append(']').toString();          // O(total cells)
    }

    // What arr.clone() does for a long[]: a new array with the same values (a shallow copy)
    static long[] myClone(long[] a) {  // copy a 1D array
        long[] c = new long[a.length];             // new storage
        System.arraycopy(a, 0, c, 0, a.length);    // copy every value: O(n)
        return c;                                  // for long[][], clone() copies only the row REFERENCES
    }

    public static void main(String[] args) {  // the program starts here
        final long INF = Long.MAX_VALUE / 4;       // "unreachable"
        long[][] d = new long[2][2];               // a tiny distance table
        for (long[] row : d) myFill(row, INF);     // fill row by row
        d[0][0] = d[1][1] = 0;                     // zero on the diagonal
        System.out.println(myDeepToString(d).equals(java.util.Arrays.deepToString(d))); // true
        long[][] shallow = d.clone();              // copies the two row references only
        shallow[0][1] = 7;                         // changes d[0][1] too!
        System.out.println(d[0][1]);               // 7
        long[] row0 = myClone(d[0]);               // a real copy of one row
        row0[1] = 99;                              // d is untouched
        System.out.println(d[0][1] + " " + row0[1]); // 7 99
        System.out.println((INF + INF) > 0);       // true: Long.MAX_VALUE / 4 leaves room for one addition
    }
}
```
**Output:**
```
true
7
7 99
true
```

| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `Arrays.fill(row, v)` | `myFill` | O(row length) | O(1) |
| `Arrays.deepToString(t)` | `myDeepToString` | O(cells) | O(output) |
| `row.clone()` / `System.arraycopy` | `myClone` | O(n) | O(n) |
| `table.clone()` (2D) | copies row references only | O(rows) | O(rows) |

## 8. Complexity summary
> **In one line:** how much time and memory each advanced graphs operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Algorithm | Time | Space |
|-----------|------|-------|
| Floyd–Warshall | O(V³) | O(V²) |
| Path rebuild with `nxt[][]` | O(path length) | O(V²) for the table |
| Negative-cycle check after Floyd–Warshall | O(V) | O(1) |
| Bridges and cut points (one DFS) | O(V + E) | O(V + E) |
| Kosaraju SCC | O(V + E) | O(V + E) |
| Condensation DAG + topological DP | O(V + E) | O(V + E) |

## 9. Common mistakes
> **In one line:** the bugs people really make with advanced graphs, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **k not the outermost loop in Floyd–Warshall.** Measured: 50 to 64% of cells wrong.
2. **Adding to INF:** check `d[i][k] < INF && d[k][j] < INF`, and use `Long.MAX_VALUE / 4`, not `Long.MAX_VALUE`.
3. **Forgetting `d[i][i] = 0`** at the start, or forgetting to keep the smaller of two parallel edges.
4. **Skipping the parent vertex instead of the parent edge** in the bridge DFS (breaks with parallel edges).
5. **Using `low[v] >= tin[u]` for bridges** (that's the cut-point rule) or `low[v] > tin[u]` for cut points. Bridges: `>`. Cut points: `>=`.
6. **The root rule:** the DFS root is a cut point only with 2+ DFS children, not because of `low`.
7. **Kosaraju pass 2 on the original graph** instead of the reversed one, or in the wrong order (it must be decreasing finish time).
8. **Recursive DFS on 10⁵ vertices** in a chain → `StackOverflowError`. Go iterative.
9. **Running Floyd–Warshall on 10⁵ vertices:** 10¹⁵ steps and an 80 GB table. Check V first.

### Every-corner checklist (run through it before you say "done")
- **Self-loops and parallel edges:** keep `d[i][i] = 0` (unless a negative self-loop exists) and the **minimum** of parallel edges. For bridges, a parallel edge means neither copy is a bridge, so skip the parent **edge id**.
- **Negative cycles in Floyd–Warshall:** after the run, `d[i][i] < 0` marks vertices on a negative cycle. Pairs that can route through one have no shortest path.
- **Disconnected graphs:** run the bridge/cut DFS and Kosaraju's first pass from **every** unvisited vertex.
- **Single vertex, no edges:** no bridges and no cut points. Each vertex is its own SCC.
- **The DFS root rule:** the root is a cut point only with 2 or more DFS children. A 2-vertex graph with one edge has one bridge and no cut points.
- **Memory and size:** Floyd needs V² longs (V = 2000 → 32 MB), and is infeasible for V = 10⁵.
- **Recursion depth:** all three DFS algorithms overflow on long chains. Use explicit stacks or a big-stack thread.

### More corners (checked in the runnable sections below)
- **Floyd loop order:** with k inside, a cell can stay INF even when a route exists (12b, trace 2).
- **INF choice:** `Long.MAX_VALUE + 5` is negative; `Long.MAX_VALUE / 4` is safe for one addition (12b, trace 3).
- **Path rebuild:** follow `nxt[at][b]` until `at == b`; set `nxt[i][i] = i` first (12b, trace 4).
- **Parallel edges in the bridge DFS:** skip by edge id, or a doubled cable is wrongly called critical (12b, trace 6).
- **Kosaraju's pass 2:** reversed graph, latest finish first, or groups merge (12b, trace 8: 224/300 wrong).
- **Comparing tables:** `Arrays.equals` on 2D arrays compares row references; use `Arrays.deepEquals` (12c).

## 10. Interview questions with answers
> **In one line:** short questions an interviewer asks about advanced graphs, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **When do you choose Floyd–Warshall over Dijkstra?** When you need all pairs and V is small (up to about 1,000), or there are negative edges (but no negative cycles). For one source, or large sparse graphs, use Dijkstra (from each source if needed).
2. **Why must k be the outer loop?** The DP's stage is "stops allowed among 0..k". All pairs must be updated for stage k before stage k + 1 uses them.
3. **How does Floyd–Warshall detect a negative cycle?** After it finishes, some `d[i][i] < 0`.
4. **How do you rebuild the path?** Keep `nxt[i][j]` (the first hop) and update it to `nxt[i][k]` when going through k is shorter; then follow first hops from i until you reach j.
5. **Define `low[u]`.** The smallest discovery time reachable from u's DFS subtree using tree edges downwards and at most one back edge.
6. **Bridge condition? Cut-point condition?** Bridge u–v (v a child): `low[v] > tin[u]`. Non-root cut point u: some child has `low[v] >= tin[u]`. Root: 2+ DFS children.
7. **What is an SCC, and how does Kosaraju find them?** A maximal set of mutually reachable vertices. DFS for finish order, then DFS the reversed graph in decreasing finish order; each tree is one SCC.
8. **What is the condensation graph, and why is it useful?** Each SCC shrunk to one node. It's always a DAG, so topological sort and DAG DP (Day 26) apply.
9. **Can the bridge DFS be used on directed graphs?** No. Bridges and cut points are undirected ideas; for directed graphs the analogous concepts use SCCs and dominators.
10. **How would you check whether every service can reach every other one?** Exactly one SCC. Or, simpler: BFS from vertex 0 on the graph and on its reverse, and check that both reach everyone.

11. **Show a case where k as the inner loop gives a wrong answer.** The chain 0 → 1 → 3 → 2: cell (0, 2) is decided before d[1][2] and d[0][3] are known, so it stays INF instead of 3 (12b, trace 2).
12. **Why not use `Long.MAX_VALUE` as INF?** INF + 5 wraps to a large negative number and looks like the best path (12b, trace 3).
13. **How does the bridge DFS go wrong with parallel edges?** Skipping the parent vertex also skips the second cable, so a doubled cable looks critical. Skip the edge id instead (12b, trace 6).
14. **In which order does Kosaraju number the SCCs?** In topological order of the condensation: the first SCC found in pass 2 has no arrows coming in from other SCCs (12b, trace 7).
15. **How do you make transitive closure faster than V³?** Store each row as a `BitSet` or `long[]` and OR whole rows: `if (reach[i].get(k)) reach[i].or(reach[k])`, V³ / 64 (12c).
16. **How do you add two distances safely when you are not sure about overflow?** Check against INF first, or use `Math.addExact`, which throws instead of wrapping (12c).

## 11. Scenario-based questions
> **In one line:** real work situations where advanced graphs decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"Ops wants a report: which single cable failure in our 3,000-switch campus network would cut off part of the network?"**
   Those cables are the bridges. Build the undirected graph from the topology database, run the bridge DFS (iteratively, since chains can be long), and list the bridges with the size of the part each one cuts off (the size of v's DFS subtree). Add a redundant cable for each critical one.
2. **"Our 40 microservices keep getting deployed in the wrong order, and some can never be deployed independently."**
   Build the "calls" graph and find SCCs. Each SCC with more than one service is a set of services that depend on each other in a cycle: they must be released together, or the cycle should be broken (for example with an event queue). Collapse the SCCs and topologically sort the condensation for a safe deployment order (Day 26).
3. **"A logistics team needs the driving time between every pair of their 350 warehouses, recalculated nightly."**
   350³ ≈ 43 million steps: Floyd–Warshall finishes in well under a second (Section 3 measured 112 ms for 500). Store `nxt[][]` too so the planner can show each route. If the network grows to tens of thousands of warehouses on a sparse road graph, switch to Dijkstra from each warehouse.
4. **"A currency-exchange service must detect when a sequence of trades returns more money than it started with."**
   Use weights `−log(rate)`: a profitable loop multiplies the rates to more than 1, which means its weights sum to less than 0, so it's a negative cycle. With a few hundred currencies, Floyd–Warshall followed by checking `d[i][i] < 0` finds them; Bellman–Ford from a virtual source also works (Day 27). Use a small tolerance for floating-point error.
5. **"Which routers are single points of failure?"**
   Articulation points. For each one, report which groups it separates (the child subtrees with `low[v] >= tin[u]`). Planning a second uplink for those routers removes the risk.
6. **"Our package manager hangs while resolving a project's dependencies."**
   A recursive resolver loops forever on a circular dependency. Find the SCCs of the dependency graph first: any SCC with 2+ packages (or a self-loop) is a cycle to report clearly ("A → B → C → A"). Then resolve in topological order of the condensation.
7. **"For a festival, the city wants to make every two-way street one-way while keeping every junction reachable from every other. Is it possible, and how?"**
   It's possible exactly when the street network is connected and has **no bridges** (Robbins' theorem): a bridge made one-way would cut one side off. Find bridges with the low-link DFS; if there are none, orient every tree edge downward (parent → child) and every back edge upward, as the DFS meets them. O(V + E).
8. **"Product wants to know instantly whether a set of feature-flag rules like 'if A then not B' and 'at least one of C or D' can all be satisfied."**
   If every rule involves at most two flags, it's 2-SAT: build the implication graph and check that no flag shares an SCC with its own negation, O(n + m) (Day 37, Problem 12). With rules of three or more flags it becomes SAT, which is NP-complete in general; use a SAT solver library instead of writing your own search.

9. **"Our nightly distance table sometimes shows 'unreachable' for warehouses that clearly have a road between them."**
   Someone reordered the loops for speed and put k inside. Restore k as the outer loop; the cell is decided before its pieces exist otherwise (12b, trace 2).
10. **"The route planner suggests a path with a negative total time."**
    INF was `Long.MAX_VALUE`, and INF + w wrapped around (12b, trace 3). Use `Long.MAX_VALUE / 4` and skip pairs where either half is INF.
11. **"The network report says the doubled uplink between core switches is a single point of failure."**
    The bridge DFS skipped the parent vertex, which also hid the second cable. Skip by edge id (12b, trace 6).
12. **"Our circular-import checker puts every module into one giant group."**
    Pass 2 ran on the original graph instead of the reversed one (12b, trace 8). Build the reversed lists and use them in pass 2.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print Floyd–Warshall, low-link and Kosaraju step by step, with their traps.
>
> **Picture:** a slow-motion replay of the planner's kit at work.

Eight small runs that print what happens inside Floyd–Warshall, the low-link DFS and Kosaraju, and show three of the section 9 mistakes going wrong on purpose.

```java
import java.util.*;                                            // lists, arrays, random

public class Day37Trace {                                      // eight small runs that show what Day 37's algorithms do inside
    static final long INF = Long.MAX_VALUE / 4;                // "no road"
    static String row(long[] r) {                              // one table row as text
        StringBuilder sb = new StringBuilder();                // the text
        for (long x : r) sb.append(x >= INF ? "INF" : String.valueOf(x)).append(' '); // INF for unreachable
        return sb.toString().trim();                           // no trailing space
    }
    static long[][] table(int n, int[][] roads) {              // a fresh distance table from {from, to, km} roads
        long[][] d = new long[n][n];                           // the table
        for (int i = 0; i < n; i++) { Arrays.fill(d[i], INF); d[i][i] = 0; } // INF, zero diagonal
        for (int[] r : roads) d[r[0]][r[1]] = Math.min(d[r[0]][r[1]], r[2]); // keep the shortest road
        return d;                                              // ready
    }
    static void relax(long[][] d, int k, int i, int j) {       // one Floyd step: try going through k
        if (d[i][k] < INF && d[k][j] < INF && d[i][k] + d[k][j] < d[i][j]) d[i][j] = d[i][k] + d[k][j]; // shorter: take it
    }
    static List<List<int[]>> adj;                              // {neighbour, edge id} lists for the bridge traces
    static int[] tin, low; static int timer;                   // DFS times
    static List<String> found;                                 // bridges found
    static void dfs(int u, int parentEdge, int parentVertex, boolean byVertex, boolean print) { // bridge DFS; byVertex = the wrong skip rule
        tin[u] = low[u] = ++timer;                             // stamp u
        for (int[] e : adj.get(u)) {                           // every edge u - v
            int v = e[0], id = e[1];                           // neighbour and edge id
            if (byVertex ? v == parentVertex : id == parentEdge) continue; // skip the way back (right: by edge id)
            if (tin[v] != 0) low[u] = Math.min(low[u], tin[v]); // back edge
            else { dfs(v, id, u, byVertex, print); low[u] = Math.min(low[u], low[v]); if (low[v] > tin[u]) found.add(u + "-" + v); } // tree edge, then the bridge test
        }
        if (print) System.out.println("  vertex " + u + " done: tin = " + tin[u] + ", low = " + low[u]); // when u finishes
    }
    static List<String> bridges(int n, int[][] edges, boolean byVertex, boolean print) { // run the DFS from every vertex
        adj = new ArrayList<>(); for (int i = 0; i < n; i++) adj.add(new ArrayList<>()); // empty lists
        for (int i = 0; i < edges.length; i++) { adj.get(edges[i][0]).add(new int[]{edges[i][1], i}); adj.get(edges[i][1]).add(new int[]{edges[i][0], i}); } // both directions, same id
        tin = new int[n]; low = new int[n]; timer = 0; found = new ArrayList<>(); // reset
        for (int s = 0; s < n; s++) if (tin[s] == 0) dfs(s, -1, -1, byVertex, print); // every component
        return found;                                          // the bridges
    }
    static List<List<Integer>> g, rg; static boolean[] seen; static List<Integer> order; static int[] comp; // Kosaraju state
    static void dfs1(int u) { seen[u] = true; for (int v : g.get(u)) if (!seen[v]) dfs1(v); order.add(u); } // pass 1: finish order
    static void dfs2(List<List<Integer>> h, int u, int c) { comp[u] = c; for (int v : h.get(u)) if (comp[v] == -1) dfs2(h, v, c); } // pass 2 on graph h
    static int kosaraju(int n, int[][] calls, boolean reversed, boolean print) { // number of components; reversed = false is the wrong pass 2
        g = new ArrayList<>(); rg = new ArrayList<>(); for (int i = 0; i < n; i++) { g.add(new ArrayList<>()); rg.add(new ArrayList<>()); } // lists
        for (int[] c : calls) { g.get(c[0]).add(c[1]); rg.get(c[1]).add(c[0]); } // edge and reversed edge
        seen = new boolean[n]; order = new ArrayList<>(); for (int i = 0; i < n; i++) if (!seen[i]) dfs1(i); // pass 1
        if (print) System.out.println("  finish order (pass 1): " + order); // first finished first
        comp = new int[n]; Arrays.fill(comp, -1); int c = 0;   // pass 2
        for (int i = n - 1; i >= 0; i--) { int u = order.get(i); if (comp[u] == -1) { dfs2(reversed ? rg : g, u, c); if (print) System.out.println("  pass 2 starts at " + u); c++; } } // latest first
        if (print) System.out.println("  comp = " + Arrays.toString(comp)); // the labels
        return c;                                              // how many components
    }

    public static void main(String[] args) {                   // the eight traces
        System.out.println("Trace 1: Floyd-Warshall table after each k (the 4-city example of section 3)"); // header
        int[][] roads = {{0, 1, 5}, {0, 3, 10}, {1, 2, 3}, {2, 3, 1}}; // one-way roads
        long[][] d = table(4, roads);                          // start table
        for (int k = 0; k < 4; k++) { for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) relax(d, k, i, j); System.out.println("  after k = " + k + ": row 0 = " + row(d[0]) + " | row 1 = " + row(d[1])); } // one stage at a time

        System.out.println("Trace 2: k as the INNER loop on the chain 0 -> 1 -> 3 -> 2"); // header
        int[][] chain = {{0, 1, 1}, {1, 3, 1}, {3, 2, 1}};     // the chain 0 -> 1 -> 3 -> 2
        long[][] good = table(4, chain), bad = table(4, chain); // two copies
        for (int k = 0; k < 4; k++) for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) relax(good, k, i, j); // k outside
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) for (int k = 0; k < 4; k++) relax(bad, k, i, j); // k inside
        System.out.println("  k outside: d[0][2] = " + (good[0][2] >= INF ? "INF" : good[0][2]) + ", k inside: d[0][2] = " + (bad[0][2] >= INF ? "INF" : bad[0][2])); // 3 vs INF
        System.out.println("  (when cell 0,2 is decided, neither d[1][2] (row 1 comes later) nor d[0][3] (column 3 comes later) is known yet)"); // why

        System.out.println("Trace 3: why INF = Long.MAX_VALUE / 4 and the < INF check"); // header
        long big = Long.MAX_VALUE;                             // the tempting INF
        System.out.println("  Long.MAX_VALUE + 5 = " + (big + 5) + " (wraps to a negative 'distance')"); // overflow
        System.out.println("  (Long.MAX_VALUE / 4) * 2 = " + (INF * 2) + " (still positive)"); // safe
        System.out.println("  INF + (-1000) = " + (INF - 1000) + " < INF, so without the check it would look reachable"); // why the check

        System.out.println("Trace 4: rebuilding the route 0 -> 3 from nxt[][]"); // header
        int n = 4; long[][] dd = table(n, roads); int[][] nxt = new int[n][n]; // distance and first-hop tables
        for (int[] r2 : nxt) Arrays.fill(r2, -1); for (int i = 0; i < n; i++) nxt[i][i] = i; for (int[] r : roads) nxt[r[0]][r[1]] = r[1]; // direct hops
        for (int k = 0; k < n; k++) for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) if (dd[i][k] < INF && dd[k][j] < INF && dd[i][k] + dd[k][j] < dd[i][j]) { dd[i][j] = dd[i][k] + dd[k][j]; nxt[i][j] = nxt[i][k]; } // Floyd with hops
        for (int at = 0; at != 3; at = nxt[at][3]) System.out.println("  at " + at + ", next hop " + nxt[at][3] + ", distance left " + dd[at][3]); // follow the signs

        System.out.println("Trace 5: tin and low on two triangles joined by 1-3 (section 4)"); // header
        int[][] tri = {{0, 1}, {1, 2}, {2, 0}, {1, 3}, {3, 4}, {4, 5}, {5, 3}}; // the example graph
        System.out.println("  bridges: " + bridges(6, tri, false, true)); // [1-3]

        System.out.println("Trace 6: a doubled cable 0=1 plus 1-2, skipping by edge id vs by parent vertex"); // header
        int[][] dbl = {{0, 1}, {0, 1}, {1, 2}};                // two cables between 0 and 1
        System.out.println("  skip by edge id: " + bridges(3, dbl, false, false) + ", skip by parent vertex: " + bridges(3, dbl, true, false)); // [1-2] vs [1-2, 0-1]

        System.out.println("Trace 7: Kosaraju on the section 5 example"); // header
        int[][] calls = {{0, 1}, {1, 2}, {2, 0}, {2, 3}, {3, 4}, {4, 3}, {4, 5}}; // "u calls v"
        System.out.println("  components: " + kosaraju(6, calls, true, true)); // 3

        System.out.println("Trace 8: pass 2 on the ORIGINAL graph instead of the reversed one"); // header
        System.out.println("  components: " + kosaraju(6, calls, false, true) + " (wrong: everything reachable from 0 got one label)"); // 1
        Random rnd = new Random(37); int wrong = 0;            // and on random graphs
        for (int t = 0; t < 300; t++) { int m = 2 + rnd.nextInt(6); int[][] e = new int[rnd.nextInt(10)][]; for (int i = 0; i < e.length; i++) e[i] = new int[]{rnd.nextInt(m), rnd.nextInt(m)}; int right = kosaraju(m, e, true, false); int[] keep = comp.clone(); int w = kosaraju(m, e, false, false); if (w != right || !Arrays.equals(keep, comp)) wrong++; } // compare labels
        System.out.println("  on 300 random graphs the wrong pass 2 gave different groups " + wrong + " times"); // count
    }
}
```
```text
Trace 1: Floyd-Warshall table after each k (the 4-city example of section 3)
  after k = 0: row 0 = 0 5 INF 10 | row 1 = INF 0 3 INF
  after k = 1: row 0 = 0 5 8 10 | row 1 = INF 0 3 INF
  after k = 2: row 0 = 0 5 8 9 | row 1 = INF 0 3 4
  after k = 3: row 0 = 0 5 8 9 | row 1 = INF 0 3 4
Trace 2: k as the INNER loop on the chain 0 -> 1 -> 3 -> 2
  k outside: d[0][2] = 3, k inside: d[0][2] = INF
  (when cell 0,2 is decided, neither d[1][2] (row 1 comes later) nor d[0][3] (column 3 comes later) is known yet)
Trace 3: why INF = Long.MAX_VALUE / 4 and the < INF check
  Long.MAX_VALUE + 5 = -9223372036854775804 (wraps to a negative 'distance')
  (Long.MAX_VALUE / 4) * 2 = 4611686018427387902 (still positive)
  INF + (-1000) = 2305843009213692951 < INF, so without the check it would look reachable
Trace 4: rebuilding the route 0 -> 3 from nxt[][]
  at 0, next hop 1, distance left 9
  at 1, next hop 2, distance left 4
  at 2, next hop 3, distance left 1
Trace 5: tin and low on two triangles joined by 1-3 (section 4)
  vertex 2 done: tin = 3, low = 1
  vertex 5 done: tin = 6, low = 4
  vertex 4 done: tin = 5, low = 4
  vertex 3 done: tin = 4, low = 4
  vertex 1 done: tin = 2, low = 1
  vertex 0 done: tin = 1, low = 1
  bridges: [1-3]
Trace 6: a doubled cable 0=1 plus 1-2, skipping by edge id vs by parent vertex
  skip by edge id: [1-2], skip by parent vertex: [1-2, 0-1]
Trace 7: Kosaraju on the section 5 example
  finish order (pass 1): [5, 4, 3, 2, 1, 0]
  pass 2 starts at 0
  pass 2 starts at 3
  pass 2 starts at 5
  comp = [0, 0, 0, 1, 1, 2]
  components: 3
Trace 8: pass 2 on the ORIGINAL graph instead of the reversed one
  finish order (pass 1): [5, 4, 3, 2, 1, 0]
  pass 2 starts at 0
  comp = [0, 0, 0, 0, 0, 0]
  components: 1 (wrong: everything reachable from 0 got one label)
  on 300 random graphs the wrong pass 2 gave different groups 224 times
```
**What to notice:**
- Trace 1: after k = 1 the trip 0 → 2 becomes 8 (through city 1); after k = 2 the trip 0 → 3 drops from 10 to 9 (through city 2). Each stage only adds one new allowed stopover.
- Trace 2: with k as the inner loop, cell (0, 2) is decided before the pieces it needs exist, so it stays INF even though the route 0 → 1 → 3 → 2 costs 3.
- Trace 3: `Long.MAX_VALUE + 5` wraps to a negative number, which would look like the best road of all. `Long.MAX_VALUE / 4` leaves room, and the `< INF` check stops INF + (a negative weight) from looking real.
- Trace 4: following the first-hop signs from 0 walks 0 → 1 → 2 → 3, and the distance left goes 9, 4, 1.
- Trace 5: vertex 3 finishes with low = 4 = its own tin, and its parent 1 has tin 2 < 4, so 1–3 is the bridge. Inside each triangle some vertex climbs back to a smaller time.
- Trace 6: skipping by parent vertex also skips the second cable between 0 and 1, so 0–1 is wrongly reported as critical.
- Trace 7: pass 2 starts at 0 (finished last), then 3, then 5: the components come out in topological order, 0 → 1 → 2.
- Trace 8: pass 2 on the original graph floods everything reachable from 0 into one group. On 300 random graphs it gave different groups 224 times.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other built-ins the graph code uses, rebuilt as simple code and checked against the JDK.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 7 rebuilt `Arrays.fill`, `Arrays.deepToString` and `clone`. Here are the other built-ins this note and its practice set lean on, rewritten as simple code and checked against the JDK on 500 random cases each.

```java
import java.util.*;                                            // collections, arrays, random
import java.io.*;                                              // StreamTokenizer demo

public class Day37Builtins {                                   // other built-ins used by Day 37, rebuilt and checked on 500 random cases each
    static Random rnd = new Random(3737);                      // fixed seed
    static long[] myCopyOf(long[] a, int len) {                // Arrays.copyOf: new array, copy what fits, rest stays 0
        long[] c = new long[len];                              // new storage, all zeros
        for (int i = 0; i < Math.min(len, a.length); i++) c[i] = a[i]; // copy the overlap
        return c;                                              // O(len)
    }
    static boolean myDeepEquals(long[][] a, long[][] b) {      // Arrays.deepEquals for long[][]: same shape and same values
        if (a.length != b.length) return false;                // different number of rows
        for (int i = 0; i < a.length; i++) {                   // row by row
            if (a[i].length != b[i].length) return false;      // different row length
            for (int j = 0; j < a[i].length; j++) if (a[i][j] != b[i][j]) return false; // first difference
        }
        return true;                                           // all equal: O(cells)
    }
    static boolean[] myOr(boolean[] a, boolean[] b) {          // BitSet.or: a |= b, one bit at a time (BitSet does 64 at once)
        boolean[] c = a.clone();                               // keep a unchanged for the comparison
        for (int i = 0; i < b.length; i++) c[i] |= b[i];       // set every bit set in b
        return c;                                              // O(bits); BitSet: O(bits / 64)
    }
    static void myReverse(List<Integer> l) {                   // Collections.reverse: swap from both ends
        for (int i = 0, j = l.size() - 1; i < j; i++, j--) { Integer t = l.get(i); l.set(i, l.get(j)); l.set(j, t); } // swap
    }
    static long myAddExact(long x, long y) {                   // Math.addExact: throw instead of wrapping around
        long r = x + y;                                        // may wrap
        if (((x ^ r) & (y ^ r)) < 0) throw new ArithmeticException("long overflow"); // both inputs differ in sign from r: overflow
        return r;                                              // safe
    }

    public static void main(String[] args) throws Exception {  // 500 random cases per built-in
        int copy = 0, deep = 0, or = 0, stack = 0, rev = 0, add = 0, T = 500; // agreements
        for (int t = 0; t < T; t++) {                          // one round
            long[] a = new long[rnd.nextInt(6)]; for (int i = 0; i < a.length; i++) a[i] = rnd.nextLong(); int len = rnd.nextInt(8); // array and new length
            if (Arrays.equals(myCopyOf(a, len), Arrays.copyOf(a, len))) copy++; // copyOf
            int r = 1 + rnd.nextInt(3), c = 1 + rnd.nextInt(3); long[][] x = new long[r][c], y = new long[r][c]; // two tables
            for (int i = 0; i < r; i++) for (int j = 0; j < c; j++) x[i][j] = y[i][j] = rnd.nextInt(3); if (rnd.nextBoolean()) y[rnd.nextInt(r)][rnd.nextInt(c)] = 7; // equal, or one cell changed
            if (myDeepEquals(x, y) == Arrays.deepEquals(x, y)) deep++; // deepEquals
            int nb = 1 + rnd.nextInt(130); boolean[] p = new boolean[nb], q = new boolean[nb]; BitSet bp = new BitSet(), bq = new BitSet(); // two bit rows
            for (int i = 0; i < nb; i++) { if (rnd.nextInt(4) == 0) { p[i] = true; bp.set(i); } if (rnd.nextInt(4) == 0) { q[i] = true; bq.set(i); } } // random bits
            boolean[] po = myOr(p, q); bp.or(bq); boolean same = true; for (int i = 0; i < nb; i++) if (po[i] != bp.get(i)) same = false; if (same) or++; // or
            ArrayDeque<Integer> dq = new ArrayDeque<>(); int[] my = new int[20]; int sp = 0; boolean st = true; // ArrayDeque as a stack vs an int[] stack
            for (int s = 0; s < 20; s++) { if (sp > 0 && rnd.nextBoolean()) { if (dq.pop() != my[--sp]) st = false; } else { int v = rnd.nextInt(100); dq.push(v); my[sp++] = v; } } // random push/pop
            if (st && dq.size() == sp) stack++;                // stack
            List<Integer> l1 = new ArrayList<>(); for (int i = 0, n = rnd.nextInt(8); i < n; i++) l1.add(rnd.nextInt(9)); List<Integer> l2 = new ArrayList<>(l1); // two copies
            myReverse(l1); Collections.reverse(l2); if (l1.equals(l2)) rev++; // reverse
            long u = rnd.nextBoolean() ? rnd.nextLong() : Long.MAX_VALUE / 4, v = rnd.nextBoolean() ? rnd.nextLong() : Long.MAX_VALUE / 4; // sometimes INF
            String m1, m2; try { m1 = "" + myAddExact(u, v); } catch (ArithmeticException e) { m1 = "overflow"; } try { m2 = "" + Math.addExact(u, v); } catch (ArithmeticException e) { m2 = "overflow"; } // both ways
            if (m1.equals(m2)) add++;                          // addExact
        }
        System.out.println("Arrays.copyOf: " + copy + "/" + T); // results
        System.out.println("Arrays.deepEquals: " + deep + "/" + T); // results
        System.out.println("BitSet.or: " + or + "/" + T);      // results
        System.out.println("ArrayDeque push/pop as a stack: " + stack + "/" + T); // results
        System.out.println("Collections.reverse: " + rev + "/" + T); // results
        System.out.println("Math.addExact: " + add + "/" + T); // results
        long[][] d = {{0, 5}, {7, 0}};                         // a tiny table
        System.out.println("Arrays.equals(d, d.clone()) = " + Arrays.equals(d, d.clone()) + " (same row objects), Arrays.equals(d, copy) = " + Arrays.equals(d, new long[][]{{0, 5}, {7, 0}}) + ", deepEquals = " + Arrays.deepEquals(d, new long[][]{{0, 5}, {7, 0}})); // equals compares row references
        StreamTokenizer in = new StreamTokenizer(new StringReader("3 -2\n  7")); // the reader the solutions use
        in.nextToken(); double first = in.nval; in.nextToken(); double second = in.nval; in.nextToken(); // three numbers across lines and spaces
        System.out.println("StreamTokenizer read " + first + ", " + second + ", " + in.nval + " (numbers arrive as doubles; -2 keeps its sign)"); // demo
    }
}
```
```text
Arrays.copyOf: 500/500
Arrays.deepEquals: 500/500
BitSet.or: 500/500
ArrayDeque push/pop as a stack: 500/500
Collections.reverse: 500/500
Math.addExact: 500/500
Arrays.equals(d, d.clone()) = true (same row objects), Arrays.equals(d, copy) = false, deepEquals = true
StreamTokenizer read 3.0, -2.0, 7.0 (numbers arrive as doubles; -2 keeps its sign)
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.copyOf(a, len)` | new array of `len`, copies the overlap, the rest stays 0 | O(len) | O(len) |
| `Arrays.deepEquals(x, y)` | compares shapes, then every cell; `Arrays.equals` on a 2D array only compares row references | O(cells) | O(1) |
| `BitSet.or(other)` | ORs 64 bits per `long` word: how transitive closure gets its /64 | O(bits / 64) | O(1) |
| `ArrayDeque.push` / `pop` | a growable circular array used as a stack for iterative DFS | O(1) amortised | O(n) |
| `Collections.reverse(list)` | swaps from both ends towards the middle | O(n) | O(1) |
| `Math.addExact(x, y)` | adds, then throws if both inputs differ in sign from the result | O(1) | O(1) |
| `StreamTokenizer.nextToken()` / `nval` | splits on spaces and newlines; numbers arrive as `double`, signs included | O(token) | O(1) |

**Worth remembering:** `Arrays.equals(d, d.clone())` is `true` only because the clone shares the same rows. Use `Arrays.deepEquals` to compare tables by value.

## 12. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that advanced graphs becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Find the City With the Smallest Number of Neighbors at a Threshold Distance (1334), Course Schedule IV (1462, transitive closure), Network Delay Time (743, compare with Dijkstra).
- Critical Connections in a Network (1192, bridges), Minimize Malware Spread (924).
- Count connected components of a directed graph's SCCs; Number of Provinces (547) for the undirected version; Find Eventual Safe States (802).
- Shortest Path Visiting All Nodes (847, bitmask BFS, Day 35), Cheapest Flights Within K Stops (787).

**Practice:** solve [day-37-practice-problems.md](day-37-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 13. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Floyd–Warshall: `for k { for i { for j { d[i][j] = min(d[i][j], d[i][k] + d[k][j]) } } }`, k **outside**. O(V³), fine to about 1,000 vertices (319 ms measured).
- Negative cycle: `d[i][i] < 0` afterwards. Path: `nxt[i][j] = nxt[i][k]`.
- INF = `Long.MAX_VALUE / 4`, and skip pairs where either half is INF.
- `low[u]` = earliest `tin` reachable from u's subtree with one back edge.
- Bridge: `low[v] > tin[u]`. Cut point: `low[v] >= tin[u]` (non-root), root with 2+ children. Skip the parent **edge id**.
- Kosaraju: finish order on G, then DFS on reversed G in decreasing finish order. Each tree = one SCC; numbering is a topological order of the condensation.
- Recursive DFS overflows around 10⁴ depth on Java's default stack: go iterative for big inputs.

---

**Next:** [Day 38, monotonic stack and deque](day-38-monotonic-stack-deque.md): next greater element, largest rectangle in a histogram, and sliding window maximum.
