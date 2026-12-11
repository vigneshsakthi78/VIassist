# Day 25: Graphs (representations, BFS, DFS, components, grid BFS, cycle detection)

## 1. Simple explanation
> **In one line:** a graph is a set of dots (vertices) joined by lines (edges); maps, networks and dependencies are all graphs.
>
> **Picture:** a metro map: stations are the dots, and the tracks between them are the lines.

A **graph** is a set of things (**vertices**, also called nodes) and the connections between them (**edges**). Lists (Day 21) and trees (Day 22) are special graphs. A general graph has **no rules**: any vertex can connect to any other, there can be loops, and there may be no "top".

**Child-level picture: a map of your town.** Houses are dots, roads are lines between them. "Can I walk from my house to school?" is a graph question. "What is the fewest number of roads to get there?" is a graph question. "Is there a way to walk in a circle and come back home without reusing a road?" is a graph question too.

Graphs are everywhere at work:
- **Microservices:** service A calls B and C. A cycle (A → B → A) can mean a deadlock or infinite retries.
- **Build tools and package managers:** Maven/Gradle dependencies form a graph; a cycle is an error.
- **Networks:** servers and links; "which servers are reachable if this switch dies?"
- **Social apps:** "people you may know" = friends of friends = vertices 2 steps away.
- **Maps and grids:** every cell of a maze or a game board is a vertex joined to its neighbours.

Two ways to explore a graph, both seen on trees already:
- **BFS (breadth-first):** ripples on a pond. Visit everything 1 step away, then 2 steps, then 3. Gives the **fewest edges** to every vertex.
- **DFS (depth-first):** a maze explorer with a piece of chalk. Go as deep as you can, back up when stuck. Great for "is it connected?", "is there a cycle?", and ordering problems.

The one big difference from trees: graphs can have **cycles**, so you must remember which vertices you have already **visited**, or you walk in circles forever.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Vertex (node)** | A thing: a city, a server, a person. Usually numbered 0 to n − 1 (or 1 to n in contest input) |
| **Edge** | A connection between two vertices. **V** = number of vertices, **E** = number of edges |
| **Undirected** | Edges go both ways (friendship, a two-way road) |
| **Directed (digraph)** | Edges have a direction, u → v (follows, "calls", "depends on") |
| **Weighted** | Each edge has a cost (distance, latency, price) |
| **Neighbour / adjacent** | v is a neighbour of u if there is an edge u–v (or u → v) |
| **Degree** | Number of edges touching a vertex. Directed graphs have **in-degree** and **out-degree** |
| **Path** | A sequence of vertices joined by edges |
| **Cycle** | A path that comes back to where it started (without reusing an edge) |
| **Connected** | (Undirected) every vertex can reach every other vertex |
| **Connected component** | A maximal group of vertices that can all reach each other: an "island" |
| **DAG** | Directed acyclic graph: directed, no cycles (task dependencies). Day 26 sorts them |
| **Tree (as a graph)** | Connected, undirected, no cycles: exactly V − 1 edges |
| **Sparse / dense** | E much smaller than V² / E close to V² |
| **Visited set** | The record of which vertices were already discovered, so none is processed twice |
| **Vertex / edge** | A dot / a connection between two dots (example: cities and roads) |
| **Directed / undirected** | Edges with a direction (one-way) / without (two-way) (example: Twitter follows / Facebook friends) |

## 2a. More new words, in plain language
> **In one line:** the remaining new words in this note, each explained as if to a child.
>
> **Picture:** a legend in the corner of a map that tells you what every symbol means.

| Word | Plain meaning |
|---|---|
| Vertex (node) | a dot: a city, a person, a computer, a grid cell |
| Edge | a line between two dots: a road, a friendship, a cable |
| Directed / undirected | one-way street / two-way street |
| Weighted | each edge has a number such as a distance or a cost |
| Neighbour | a vertex joined to this one by an edge |
| Degree | how many edges touch a vertex |
| Path | a walk from one vertex to another along edges |
| Cycle | a path that comes back to where it started |
| Connected component | a group of vertices that can all reach each other, with no edge leaving the group |
| Sparse / dense | few edges compared with V² / close to every pair joined |
| Adjacency list / matrix | for each vertex, a list of its neighbours / a V × V table of yes-or-no |
| Visited (seen) mark | a flag saying "I already handled this vertex", so the search never loops |
| Frontier | the vertices waiting in the queue or stack to be explored next |
| Multi-source BFS | a BFS that starts from many vertices at once, giving each vertex its distance to the nearest start |
| Back edge | in directed DFS, an edge to a vertex still on the current path (grey): the sign of a cycle |
| Multigraph | a graph that may have two or more edges between the same pair |

## 3. Storing a graph: edge list, adjacency matrix, adjacency list
> **In one line:** an adjacency list (each vertex's neighbours) is the default; a matrix only for small, dense graphs.
>
> **Picture:** a phone's contact list for each person, versus a giant table that ticks who knows whom.

```java
import java.util.ArrayList;                      // growable lists for neighbours
import java.util.List;                           // list type

public class GraphBasics {  // three ways to store the same small graph
    public static void main(String[] args) {  // program starts here
        int n = 5;                               // vertices 0..4
        int[][] edges = {{0, 1}, {0, 2}, {1, 3}, {2, 3}, {3, 4}}; // undirected edge list
        //   0 --- 1
        //   |     |
        //   2 --- 3 --- 4

        // 1. ADJACENCY MATRIX: n x n booleans, m[u][v] = true when u and v are connected.
        boolean[][] m = new boolean[n][n];       // all false at the start
        for (int[] e : edges) { m[e[0]][e[1]] = true; m[e[1]][e[0]] = true; } // undirected: both ways
        System.out.println(m[1][3] + " " + m[1][2]); // true false: an O(1) "is there an edge?" check

        // 2. ADJACENCY LIST: for each vertex, the list of its neighbours.
        List<List<Integer>> adj = new ArrayList<>(); // one inner list per vertex
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>()); // n empty lists
        for (int[] e : edges) {  // each undirected edge
            adj.get(e[0]).add(e[1]);             // u -> v
            adj.get(e[1]).add(e[0]);             // v -> u (leave this line out for a DIRECTED graph)
        }
        System.out.println(adj);                 // [[1, 2], [0, 3], [0, 3], [1, 2, 4], [3]]
        System.out.println("degree of 3 = " + adj.get(3).size()); // degree of 3 = 3

        // 3. WEIGHTED: store {neighbour, weight} pairs.
        List<List<int[]>> wadj = new ArrayList<>(); // each entry is {to, weight}
        for (int i = 0; i < n; i++) wadj.add(new ArrayList<>());  // n empty lists
        wadj.get(0).add(new int[]{1, 7});        // 0 -> 1 costs 7 (directed here)
        wadj.get(0).add(new int[]{2, 3});        // 0 -> 2 costs 3
        for (int[] e : wadj.get(0)) System.out.print(e[0] + "(" + e[1] + ") "); // 1(7) 2(3)
        System.out.println();  // end the line
    }
}
```

| | Adjacency matrix | Adjacency list |
|---|---|---|
| Memory | **O(V²)**, even with few edges | **O(V + E)** |
| "Is u–v an edge?" | **O(1)** | O(degree(u)) |
| Loop over u's neighbours | O(V) (scan the whole row) | **O(degree(u))** |
| BFS / DFS of the whole graph | O(V²) | **O(V + E)** |
| Good for | small dense graphs (V ≤ a few thousand), Floyd–Warshall | almost everything else |

Real graphs are **sparse**: a social network with 100 million users has maybe 200 friends per user, not 100 million. An adjacency matrix for 100,000 vertices is 10¹⁰ cells (10 GB as `boolean`); the list stores only the real edges. **Default to the adjacency list.**

**Contest input format** used in the practice set: first line `n m` (vertices, edges), then m lines `u v` (1-based). Convert to 0-based with `u − 1` if you like, or make the arrays size n + 1.

## 4. BFS and DFS on a graph (full code)
> **In one line:** BFS spreads out level by level with a queue; DFS goes as deep as possible with a stack or recursion.
>
> **Picture:** BFS is a rumour spreading to friends, then friends of friends; DFS is exploring a cave by always taking the next tunnel until a dead end.

```java
import java.util.ArrayDeque;                     // queue for BFS, stack for iterative DFS
import java.util.ArrayList;                      // adjacency lists
import java.util.Arrays;                         // fill and print
import java.util.List;                           // list type

public class BfsDfs {  // BFS distances, recursive and iterative DFS, components
    static List<List<Integer>> adj = new ArrayList<>(); // the graph

    static int[] bfs(int src, int n, int[] parent) { // shortest distance in EDGES from src to everyone
        int[] dist = new int[n];                 // answer array
        Arrays.fill(dist, -1);                   // -1 = not reached yet (doubles as "visited")
        Arrays.fill(parent, -1);                 // how we reached each vertex
        ArrayDeque<Integer> q = new ArrayDeque<>(); // FIFO queue
        dist[src] = 0;                           // the source is 0 steps away
        q.offer(src);                            // start there
        while (!q.isEmpty()) {  // until no vertex is waiting
            int u = q.poll();                    // closest unprocessed vertex
            for (int v : adj.get(u)) {           // every neighbour
                if (dist[v] == -1) {             // first time we see v: this is its shortest distance
                    dist[v] = dist[u] + 1;       // one more edge than u
                    parent[v] = u;               // remember the way back
                    q.offer(v);                  // process v later
                }
            }
        }
        return dist;  // -1 for every vertex BFS never reached
    }

    static void dfs(int u, boolean[] seen, StringBuilder order) { // recursive DFS
        seen[u] = true;                          // mark BEFORE exploring, or cycles loop forever
        order.append(u).append(' ');             // visit u
        for (int v : adj.get(u)) if (!seen[v]) dfs(v, seen, order); // go deep into each new neighbour
    }

    static String dfsIterative(int src, int n) { // same idea with our own stack (safe for deep graphs)
        boolean[] seen = new boolean[n];         // visited marks
        ArrayDeque<Integer> st = new ArrayDeque<>(); // LIFO stack
        StringBuilder order = new StringBuilder();  // the visit order
        st.push(src);  // start at the source
        while (!st.isEmpty()) {  // until the stack is empty
            int u = st.pop();                    // most recently pushed vertex
            if (seen[u]) continue;               // already visited through another path
            seen[u] = true;                      // visit it now
            order.append(u).append(' ');  // record the visit
            List<Integer> nb = adj.get(u);  // u's neighbours
            for (int i = nb.size() - 1; i >= 0; i--) if (!seen[nb.get(i)]) st.push(nb.get(i)); // reverse push: same order as recursion
        }
        return order.toString().trim();  // the visit order as text
    }

    public static void main(String[] args) {  // program starts here
        int n = 6;                               // vertices 0..5 (5 is alone)
        int[][] edges = {{0, 1}, {0, 2}, {1, 3}, {2, 3}, {3, 4}}; // same graph as GraphBasics
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty neighbour lists
        for (int[] e : edges) { adj.get(e[0]).add(e[1]); adj.get(e[1]).add(e[0]); } // undirected

        int[] parent = new int[n];               // filled by bfs
        int[] dist = bfs(0, n, parent);          // distances from 0
        System.out.println(Arrays.toString(dist)); // [0, 1, 1, 2, 3, -1]  (5 is unreachable)

        StringBuilder path = new StringBuilder(); // rebuild the path 0 -> 4 by walking parents back
        for (int v = 4; v != -1; v = parent[v]) path.insert(0, v + " "); // 4, 3, 1, 0 → reversed
        System.out.println(path.toString().trim()); // 0 1 3 4

        StringBuilder order = new StringBuilder();  // visit order of the recursive DFS
        dfs(0, new boolean[n], order);           // recursive DFS from 0
        System.out.println(order.toString().trim() + " | " + dfsIterative(0, n)); // 0 1 3 2 4 | 0 1 3 2 4

        boolean[] seen = new boolean[n];         // CONNECTED COMPONENTS: start a DFS from every unvisited vertex
        int components = 0;  // how many separate groups
        for (int s = 0; s < n; s++) {  // try every vertex as a start
            if (!seen[s]) { components++; dfs(s, seen, new StringBuilder()); } // a new island of vertices
        }
        System.out.println("components = " + components); // components = 2  ({0,1,2,3,4} and {5})
    }
}
```

**BFS, step by step** from 0 on the graph `0–1, 0–2, 1–3, 2–3, 3–4`:
| Queue (front first) | Poll | New neighbours found | dist after |
|---|---|---|---|
| [0] | 0 | 1, 2 | 0:0, 1:1, 2:1 |
| [1, 2] | 1 | 3 (0 already seen) | 3:2 |
| [2, 3] | 2 | none (0 and 3 seen) | |
| [3] | 3 | 4 | 4:3 |
| [4] | 4 | none | |

**Why BFS gives the shortest path (in edges):** the queue hands out vertices in order of distance: all of distance 1 before any of distance 2, and so on. The **first** time BFS reaches a vertex is therefore by a shortest route. This only works when every edge counts the same; with weights, use Dijkstra (Day 27).

**Mark visited when you ADD to the queue, not when you poll.** Otherwise the same vertex can be added many times (by each neighbour that sees it before it is polled). The answer stays right but the queue can blow up to O(E) entries and the work repeats.

**Path reconstruction:** store `parent[v] = u` when v is discovered, then walk back from the target to the source and reverse.

**DFS** visits 0, then goes deep: 1, then 3 (from 1), then 2 (from 3), then 4. Different neighbour orders give different (equally valid) DFS orders.

**Connected components:** start a BFS/DFS from every vertex that isn't visited yet; each start is a new component. Total O(V + E): every vertex and edge is handled once over **all** the searches.

**Dry run: BFS from 0 with edges 0–1, 0–2, 1–3, 2–3, 3–4**

| Step | Polled | Neighbours | Newly marked (dist) | Queue after |
|---|---|---|---|---|
| 0 | | | 0 (0) | [0] |
| 1 | 0 | 1, 2 | 1 (1), 2 (1) | [1, 2] |
| 2 | 1 | 0, 3 | 3 (2) | [2, 3] |
| 3 | 2 | 0, 3 | (both already marked) | [3] |
| 4 | 3 | 1, 2, 4 | 4 (3) | [4] |
| 5 | 4 | 3 | | [] (done) |

Vertices are marked **when they are enqueued**, so 3 is added only once even though both 1 and 2 point to it.

## 5. Grid BFS (mazes, islands, flood fill)
> **In one line:** treat each cell as a vertex with up to 4 neighbours, check the bounds first, and mark cells when you enqueue them.
>
> **Picture:** water spreading across floor tiles from a burst pipe.

A grid is a graph you never build: cell `(r, c)` is a vertex and its neighbours are `(r ± 1, c)` and `(r, c ± 1)`. Use direction arrays instead of four copies of the same code.
```java
import java.util.ArrayDeque;                     // BFS queue

public class GridBfs {  // shortest path and island counting on a grid
    static final int[] DR = {-1, 1, 0, 0};       // row change for up, down, left, right
    static final int[] DC = {0, 0, -1, 1};       // column change for up, down, left, right

    // Fewest steps from S to E, moving up/down/left/right through '.' cells. '#' is a wall.
    static int shortest(char[][] g) {  // O(R x C)
        int R = g.length, C = g[0].length;       // grid size
        int[][] dist = new int[R][C];            // steps to each cell; 0 = not visited yet
        ArrayDeque<int[]> q = new ArrayDeque<>(); // queue of {row, col}
        for (int r = 0; r < R; r++)  // every row
            for (int c = 0; c < C; c++)  // every column
                if (g[r][c] == 'S') { q.offer(new int[]{r, c}); dist[r][c] = 1; } // store steps + 1 so 0 can mean "unseen"
        while (!q.isEmpty()) {  // until no cell is waiting
            int[] cur = q.poll();                // the next cell, in order of distance
            int r = cur[0], c = cur[1];  // its row and column
            if (g[r][c] == 'E') return dist[r][c] - 1; // first time we reach E = fewest steps
            for (int d = 0; d < 4; d++) {        // four neighbours
                int nr = r + DR[d], nc = c + DC[d]; // neighbour position
                if (nr < 0 || nr >= R || nc < 0 || nc >= C) continue; // off the grid
                if (g[nr][nc] == '#' || dist[nr][nc] != 0) continue;  // wall, or already queued
                dist[nr][nc] = dist[r][c] + 1;   // one step further
                q.offer(new int[]{nr, nc});      // explore it later
            }
        }
        return -1;                               // E can't be reached
    }

    // Number of islands: groups of '1' cells joined up/down/left/right. Each BFS sinks one whole island.
    static int islands(char[][] g) {  // O(R x C)
        int R = g.length, C = g[0].length, count = 0;  // size and island counter
        for (int r = 0; r < R; r++)  // every row
            for (int c = 0; c < C; c++) {  // every column
                if (g[r][c] != '1') continue;    // water, or land we already counted
                count++;                         // a new island starts here
                ArrayDeque<int[]> q = new ArrayDeque<>();  // the BFS queue for this island
                q.offer(new int[]{r, c});  // start from this land cell
                g[r][c] = '0';                   // mark visited by turning land into water
                while (!q.isEmpty()) {  // until the island is fully sunk
                    int[] cur = q.poll();  // the next land cell
                    for (int d = 0; d < 4; d++) {  // four neighbours
                        int nr = cur[0] + DR[d], nc = cur[1] + DC[d];  // neighbour position
                        if (nr >= 0 && nr < R && nc >= 0 && nc < C && g[nr][nc] == '1') {  // inside the grid and still land
                            g[nr][nc] = '0';     // mark when QUEUED, not when polled (avoids duplicates)
                            q.offer(new int[]{nr, nc});  // explore it later
                        }
                    }
                }
            }
        return count;  // the number of islands
    }

    static char[][] grid(String... rows) {       // helper: text rows → char grid
        char[][] g = new char[rows.length][];  // one char array per row
        for (int i = 0; i < rows.length; i++) g[i] = rows[i].toCharArray();  // text row to characters
        return g;  // the grid
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(shortest(grid(  // fewest steps from S to E in this maze
            "S.#.",  // row 0: start, open, wall, open
            ".##E",  // row 1: open, wall, wall, end
            "...."))); // 6: down, down, right, right, right, up
        System.out.println(islands(grid(  // number of islands in this map
            "11000",  // row 0
            "11010",  // row 1
            "00011",  // row 2
            "10000"))); // 3
    }
}
```

- **Bounds first, then the cell:** `nr >= 0 && nr < R && nc >= 0 && nc < C && g[nr][nc] == '1'`. The `&&` short-circuit (Day 3) stops before reading outside the array.
- **Islands:** each BFS (or DFS) "sinks" one island, so the number of starts is the answer. Overwriting the grid is a cheap visited mark; use a separate `boolean[][]` if the caller needs the grid unchanged.
- A recursive flood fill on a 1000 × 1000 grid can go 10⁶ levels deep and overflow the stack. BFS with a queue doesn't.
- **Multi-source BFS:** put **all** sources in the queue at distance 0 at the start (all rotten oranges, all fire cells, all servers that have the update). One BFS then gives every cell's distance to its **nearest** source.

## 6. Cycle detection
> **In one line:** undirected: reaching a visited vertex that isn't your parent; directed: reaching a vertex still on the current path (grey).
>
> **Picture:** walking in a maze and finding your own chalk mark from the path you are still on.

```java
import java.util.ArrayList;                      // adjacency lists
import java.util.List;                           // list type

public class Cycles {  // cycle detection for undirected and directed graphs
    static List<List<Integer>> build(int n, int[][] edges, boolean directed) { // edge list → adjacency list
        List<List<Integer>> adj = new ArrayList<>();  // one list per vertex
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        for (int[] e : edges) {  // each edge
            adj.get(e[0]).add(e[1]);             // u -> v
            if (!directed) adj.get(e[1]).add(e[0]); // and v -> u for undirected graphs
        }
        return adj;  // the adjacency list
    }

    // UNDIRECTED: a cycle exists if DFS meets a visited vertex that is NOT the one it just came from.
    static boolean undirectedCycle(List<List<Integer>> adj, int u, int from, boolean[] seen) {  // true if a cycle is reachable from u
        seen[u] = true;                          // visit u
        for (int v : adj.get(u)) {  // every neighbour
            if (!seen[v]) { if (undirectedCycle(adj, v, u, seen)) return true; } // explore
            else if (v != from) return true;     // visited, and not my parent: a second way back = cycle
        }
        return false;  // no cycle through u
    }

    // DIRECTED: three colours. 0 = white (new), 1 = grey (on the current DFS path), 2 = black (finished).
    static boolean directedCycle(List<List<Integer>> adj, int u, int[] color) {  // true if a cycle is reachable from u
        color[u] = 1;                            // u is on the path now
        for (int v : adj.get(u)) {  // every edge out of u
            if (color[v] == 1) return true;      // an edge back to the current path: a cycle
            if (color[v] == 0 && directedCycle(adj, v, color)) return true; // explore new vertices
        }
        color[u] = 2;                            // fully explored, and no cycle through u
        return false;  // no cycle through u
    }

    static boolean hasUndirected(int n, int[][] e) {  // true if any component has a cycle
        List<List<Integer>> adj = build(n, e, false);  // both directions
        boolean[] seen = new boolean[n];  // visited marks
        for (int s = 0; s < n; s++) if (!seen[s] && undirectedCycle(adj, s, -1, seen)) return true; // every component
        return false;  // no component has a cycle
    }

    static boolean hasDirected(int n, int[][] e) {  // true if any directed cycle exists
        List<List<Integer>> adj = build(n, e, true);  // one direction only
        int[] color = new int[n];                // all white
        for (int s = 0; s < n; s++) if (color[s] == 0 && directedCycle(adj, s, color)) return true;  // start a DFS from every white vertex
        return false;  // no cycle anywhere
    }

    public static void main(String[] args) {  // program starts here
        System.out.println(hasUndirected(4, new int[][]{{0, 1}, {1, 2}, {2, 3}}));          // false: a path
        System.out.println(hasUndirected(4, new int[][]{{0, 1}, {1, 2}, {2, 0}, {2, 3}}));  // true: 0-1-2-0
        System.out.println(hasDirected(3, new int[][]{{0, 1}, {0, 2}, {1, 2}}));            // false: two ways to 2 is NOT a cycle
        System.out.println(hasDirected(3, new int[][]{{0, 1}, {1, 2}, {2, 0}}));            // true: 0 → 1 → 2 → 0
    }
}
```

- **Undirected:** during DFS, seeing a visited vertex that is not the one you came from means there are two different routes between them: a cycle. (With **parallel edges** between the same pair, the child skips both copies as "the way I came", but the parent meets the child a second time through the other copy, so a full search still answers correctly: 12b, trace 6. Track the edge you came by, not the vertex, when you need to know exactly which edges lie on a cycle.) The union-find structure (later in the track) does the same check edge by edge.
- **Directed:** "already visited" is **not** enough. In `0 → 1, 0 → 2, 1 → 2`, vertex 2 is reached twice but there is no cycle. A cycle exists only when an edge points back to a vertex that is **still on the current DFS path** (grey). That is why three colours are needed.
- A quick count check for undirected graphs: a connected graph with V vertices and **more than V − 1 edges** must contain a cycle.

**Dry run: three colours on the directed graph 0 → 1 → 2 → 0** (white = new, grey = on the current path, black = finished)

| Step | Visit | Colours (0, 1, 2) | Edge looked at | Verdict |
|---|---|---|---|---|
| 1 | dfs(0) | G, W, W | 0 → 1 (white) | go deeper |
| 2 | dfs(1) | G, G, W | 1 → 2 (white) | go deeper |
| 3 | dfs(2) | G, G, G | 2 → 0 (**grey**) | **cycle** |

Without the edge 2 → 0, vertex 2 would turn black, then 1, then 0, and there would be no cycle.

## 7. How it works inside
> **In one line:** the adjacency lists, the `ArrayDeque` and the recursion stack, shown with their memory cost.
>
> **Picture:** the wiring behind the metro map.

**`ArrayList` as a neighbour list:** each list is an `Object[]` that grows by 50% when full (Day 8). `add` is amortized O(1), `get(i)` O(1). Neighbours are `Integer` objects, about 16 bytes each, plus a 4-byte reference in the array. Small numbers (−128 to 127) come from the `Integer` cache; bigger ones are new objects. For a graph with 10⁶ edges in both directions, that's roughly 40 MB of boxed integers. Contest code sometimes uses plain `int` arrays instead (next point).

**The "compact" adjacency list (CSR, compressed sparse row):** count each vertex's degree, turn the counts into prefix sums `start[u]`, then fill one `int[] to` array of size 2E. The neighbours of u are `to[start[u] .. start[u+1] − 1]`. It is the same O(V + E) memory, but with no objects at all and much faster to scan.
```java
public class Csr {  // a compact adjacency list in two int arrays
    public static void main(String[] args) {  // program starts here
        int n = 5;                                       // vertices
        int[][] edges = {{0, 1}, {0, 2}, {1, 3}, {2, 3}, {3, 4}}; // undirected
        int[] start = new int[n + 1];                    // start[u] = first slot of u's neighbours
        for (int[] e : edges) { start[e[0] + 1]++; start[e[1] + 1]++; } // count degrees (shifted by one)
        for (int i = 0; i < n; i++) start[i + 1] += start[i]; // prefix sums: where each block begins
        int[] to = new int[2 * edges.length];            // all neighbours, block by block
        int[] fill = start.clone();                      // next free slot in each block
        for (int[] e : edges) { to[fill[e[0]]++] = e[1]; to[fill[e[1]]++] = e[0]; } // both directions
        StringBuilder sb = new StringBuilder();  // the neighbours of 3, as text
        for (int i = start[3]; i < start[4]; i++) sb.append(to[i]).append(' '); // neighbours of 3
        System.out.println(sb.toString().trim());        // 1 2 4
    }
}
```

**`ArrayDeque` as the BFS queue:** a circular array (Day 17): `offer` writes at the tail, `poll` reads at the head and nulls the cell. O(1) each, and it never shifts elements. `LinkedList` also works as a `Queue` but allocates a 24-byte node per element; `ArrayDeque` is faster. `ArrayDeque` refuses `null`.

**`boolean[]` / `int[]` for visited and distances:** `new boolean[n]` is zero-filled by the JVM (all `false`) in O(n). One byte per `boolean`. `Arrays.fill(dist, -1)` is a simple loop, O(n). A `HashSet<Integer>` visited set also works (for vertices that aren't small numbers, like `String` names), at O(1) average per check but much more memory.

**`List<List<Integer>>` vs `List<Integer>[]`:** `new ArrayList[n]` (an array of lists) gives an "unchecked" compiler warning because Java can't create generic arrays safely. `List<List<Integer>>` avoids the warning; both are O(1) to index.

**The recursion limit, measured on the box:** a recursive DFS down a path of **10,000 vertices** threw `StackOverflowError` in a fresh JVM with the default stack (each frame here also holds a for-each iterator), while 7,000 worked once the JIT had warmed up. With `-Xss64m` (a bigger thread stack), 100,000 worked. For graphs from real data, use **iterative** DFS (own stack) or BFS.

## 8. BFS vs DFS
> **In one line:** BFS for the shortest path in unweighted graphs; DFS for exploring, cycles, components and ordering.
>
> **Picture:** a search party fanning out in rings versus one explorer following a single trail.

| Question | Use | Why |
|----------|-----|-----|
| Fewest edges / steps from A to B (unweighted) | **BFS** | visits in order of distance |
| Is B reachable from A? | either | both visit everything reachable |
| Count components / islands | either | one search per component |
| Cycle in a directed graph | **DFS** (3 colours) | needs "on the current path" |
| Topological order of a DAG | DFS or BFS (Kahn) | Day 26 |
| All paths / backtracking | **DFS** | natural recursion |
| Memory on a wide, shallow graph | DFS | BFS queue can hold a whole level |
| Memory on a long, deep graph | BFS | DFS stack can hold the whole path |

## 9. Complexity summary
> **In one line:** how much time and memory each graphs operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Adjacency list | Adjacency matrix |
|-----------|----------------|------------------|
| Space | O(V + E) | O(V²) |
| Add edge | O(1) amortized | O(1) |
| Check edge u–v | O(deg u) | O(1) |
| BFS / DFS / components | O(V + E) | O(V²) |
| Grid BFS (R × C) | O(R · C) time and space | |
| Cycle detection | O(V + E) | O(V²) |
| BFS shortest path (unweighted) | O(V + E) | O(V²) |

## 10. Common mistakes
> **In one line:** the bugs people really make with graphs, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **No visited array** (or marking too late): the search loops forever on a cycle, or adds the same vertex to the queue many times.
2. **Undirected edge added in one direction only.** Every `u v` line needs `adj[u].add(v)` **and** `adj[v].add(u)`.
3. **1-based input into 0-based arrays.** `ArrayIndexOutOfBoundsException` on vertex n. Subtract 1, or size the arrays n + 1.
4. **Searching only from vertex 0.** A disconnected graph has other components; loop over every vertex as a possible start.
5. **"Visited" as the cycle test in a directed graph.** Reaching a finished (black) vertex again is not a cycle; only a grey one is.
6. **Using DFS for the shortest path.** DFS finds *a* path, not the shortest. BFS for unweighted, Dijkstra for weighted.
7. **Recursive DFS / flood fill on big inputs.** Overflowed at 10,000 vertices on the box. Use your own stack or BFS.
8. **Adjacency matrix for a big sparse graph.** 10⁵ vertices → 10¹⁰ cells.
9. **Grid bounds checked after reading the cell.** Check `0 ≤ nr < R` and `0 ≤ nc < C` first.
10. **Confusing rows and columns.** `g[r][c]`: r goes down (y), c goes across (x). Keep the names `r`, `c`, not `x`, `y`.

### Every-corner checklist (run through it before you say "done")
- **Tiny graphs:** n = 1 with no edges, and m = 0 (every vertex is its own component). A start vertex that equals the target has distance 0.
- **Disconnected graphs:** loop over **all** vertices as starts when counting components or detecting cycles. Unreachable vertices keep distance −1 (or INF).
- **Self-loops and parallel edges:** a self-loop `u–u` is a cycle. In an undirected multigraph, two edges `u–v` form a cycle. Seen from v, both copies look like the parent and are skipped; the full search still finds the cycle when u meets v again through the second copy (12b, trace 6). Skip the parent *edge id*, not the parent vertex, when you need the exact edges (for example bridges), or when you only look from the child's side.
- **Grids:** check the bounds before reading `g[nr][nc]`. Handle a start or target cell that is a wall, and a 1 × 1 grid. Encode a cell as `r * C + c` (use `long` if R·C can pass 2³¹).
- **Mark on enqueue, not on dequeue:** otherwise one vertex enters the queue many times (the result is still right for BFS, but the memory and time blow up).
- **Recursion depth:** recursive DFS on a 10⁵-vertex path or a 1000 × 1000 grid overflows. Use an explicit stack or BFS.
- **Memory:** an adjacency matrix for 10⁵ vertices is 10¹⁰ cells. `List<Integer>[]` boxes every neighbour, so for huge graphs use arrays (CSR: `head`, `next`, `to`).
- **Input indexing:** 1-based input needs `n + 1` sized arrays or `u - 1`. Mixing the two is the most common runtime crash.

### More corners (checked in the runnable sections below)
- **The same vertex can be in the DFS stack twice** (12b, trace 1); skip it when popped if it is already visited.
- **Mark when queued, not when polled:** on a complete graph of 6 vertices the late marking caused 16 queue entries instead of 6 (12b, trace 2).
- **A finished (black) vertex reached again is not a cycle** in a directed graph (12b, trace 5).
- **Parallel edges:** looking from the child, a cycle of two edges between the same pair is skipped by the "not my parent vertex" test; the full search catches it from the parent's side. Track the edge id when you need the exact edges (12b, trace 6).
- **`remove(int)` on a neighbour list removes an index,** and `==` on `Integer` vertices above 127 compares objects (12c).
- **Self-loops** (`u u`): in an undirected graph a self-loop is a cycle, but the parent test does not see it if you skip `v == u`; decide and handle it explicitly.

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about graphs, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Adjacency list vs matrix?** List: O(V + E) memory, iterate neighbours in O(degree); use it for sparse graphs (most real ones). Matrix: O(V²) memory, O(1) edge check; use it for small dense graphs.
2. **Time complexity of BFS and DFS?** O(V + E) with an adjacency list: every vertex is visited once and every edge looked at once (twice for undirected).
3. **Why does BFS give shortest paths in unweighted graphs?** The FIFO queue processes vertices in non-decreasing distance order, so the first discovery of a vertex is along a shortest path.
4. **When would you choose DFS over BFS?** Cycle detection in directed graphs, topological sort, backtracking/all paths, connectivity when memory for a wide frontier is a concern.
5. **How do you count connected components?** Loop over all vertices; start a BFS/DFS from each unvisited one and count the starts. O(V + E).
6. **Detect a cycle in an undirected graph?** DFS that remembers the parent: a visited neighbour other than the parent means a cycle. Or union-find: an edge whose ends are already in the same set closes a cycle.
7. **Detect a cycle in a directed graph?** DFS with colours white/grey/black; an edge to a grey vertex is a back edge, hence a cycle. Or Kahn's algorithm: if the topological sort can't output all vertices, there is a cycle.
8. **How do you reconstruct the shortest path from BFS?** Keep `parent[v]` when v is discovered; walk from the target back to the source and reverse.
9. **What is multi-source BFS?** Start BFS with all sources in the queue at distance 0; gives each vertex its distance to the nearest source in one O(V + E) pass.
10. **How many edges does a tree with V vertices have? A complete graph?** V − 1. V(V − 1)/2 undirected.
11. **How do you treat a grid as a graph?** Cells are vertices; up/down/left/right neighbours are edges (8 with diagonals). Use direction arrays and bounds checks; there is no need to build an adjacency list.
12. **What's a DAG and why does it matter?** A directed graph with no cycles. It is exactly the kind of graph that has a valid order of tasks (topological order): builds, course prerequisites, job pipelines.

13. **Why must BFS mark a vertex when it is queued, not when it is polled?** Otherwise several neighbours can queue the same vertex before it is polled. The answer stays right, but the queue can grow to O(E) and work repeats (12b, trace 2).
14. **How do you find the shortest path in a grid where some moves cost 0 and others 1?** 0-1 BFS: a deque where 0-cost moves go to the front and 1-cost moves to the back. O(V + E), no heap needed.
15. **How do you check whether a graph is bipartite (two-colourable)?** BFS or DFS giving each vertex the opposite colour of its parent; an edge between two vertices of the same colour means no. Check every component.
16. **What changes for cycle detection when the graph has parallel edges?** Two edges between the same pair already form a cycle. A full BFS or DFS with the parent-vertex rule still says YES, because the parent meets the child again through the second copy; but the child's own check skips both copies. Remember the edge id you came by when you need the exact cycle edges, as in bridge finding (12b, trace 6).

## 12. Scenario-based questions
> **In one line:** real work situations where graphs decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A deployment of 40 microservices hangs. The config lists "service X calls service Y" pairs, and a reviewer suspects a circular call chain. How do you find it automatically?**
   Build a directed graph (X → Y) and run the three-colour DFS. When you meet a grey vertex, the current DFS path from that vertex to the current one is the cycle: keep a parent array and print it. O(V + E), instant for 40 services.
2. **Network ops: "If router R7 goes down, which offices lose connectivity to the data centre?"**
   Remove R7 (skip it during the search) and BFS from the data centre. Every office not visited is cut off. For "which single routers would cut the network?", there is an O(V + E) algorithm for **articulation points** (Tarjan), but one BFS per router is fine for a few hundred routers.
3. **A social feature shows "people you may know": friends of friends who are not already friends.**
   BFS from the user, limited to depth 2. Vertices at distance exactly 2 are the candidates; count how many depth-1 friends led to each one to rank them by mutual friends. With 200 friends each that's about 40,000 checks, not a scan of 100 million users.
4. **A warehouse robot moves on a grid with shelves as obstacles. Product managers want the fewest moves from the dock to any shelf.**
   Grid BFS from the dock. If the robot must pick up from **several** docks, multi-source BFS from all docks at once gives each cell's distance to the nearest dock.
5. **A security team must tell how fast malware could spread: each infected machine infects its directly connected machines every minute. Several machines are infected now.**
   Multi-source BFS from all infected machines; the answer is the biggest distance reached, and machines never reached are safe. It is the "rotting oranges" problem with servers.
6. **A teammate's recursive DFS over the company's org/permission graph works in tests but crashes with `StackOverflowError` on the production graph of 300,000 entries.**
   The real data has a long chain (deep hierarchy or a long path). Switch to an iterative DFS with an `ArrayDeque` stack, or BFS. Raising `-Xss` only moves the limit.
7. **A data pipeline has jobs with "must run after" rules. Before deploying a new rule set, you want to reject it if it makes the pipeline impossible to schedule.**
   Impossible = a cycle in the directed "after" graph. Run cycle detection (or Kahn's topological sort, Day 26) on every rule change in CI.
8. **A file-sync tool walks a folder structure that contains symbolic links, and on one customer's disk it never finishes.**
   Symbolic links can point back up the folder structure, so the "tree" is really a graph with cycles. Keep a visited set keyed by the file's real identity (the canonical path or the `fileKey()` from its attributes), or don't follow links at all. `Files.walk` doesn't follow links by default; with `FOLLOW_LINKS` it detects the loop and reports a `FileSystemLoopException`.

9. **A metro app must tell riders the fewest number of stops between two stations. Each station has a name, not a number. How would you store and search the network?**
   Map each name to an index with a `HashMap<String, Integer>` once, store an adjacency list of ints, and run BFS from the start station with a parent array to print the route. O(V + E) per query; for many queries between popular stations, cache results.
10. **A game map is a 2000 × 2000 grid. The first version finds the shortest route with recursive DFS and both crashes and returns long, wrong routes. What do you change?**
   DFS gives *a* path, not the shortest, and recursion can go millions of levels deep. Use BFS with a queue and mark cells when they are queued (12b, trace 3).
11. **A security tool must find all servers within 3 hops of a compromised server.** BFS from it, stopping the expansion at distance 3 (do not offer neighbours of vertices at distance 3). Everything with `dist ≤ 3` is in danger. Cost is proportional only to the part of the network explored.
12. **A fire-spread simulation starts from 50 burning cells. A teammate runs a separate BFS from each fire and takes the minimum for each cell. It is too slow. Faster?**
   Multi-source BFS: put all 50 fires in the queue at distance 0 and run one BFS. Each cell gets the distance to its nearest fire in O(R × C) instead of 50 × O(R × C) (12b, trace 7).

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** seven small traces of DFS, BFS marking, grid BFS, islands, three colours, parallel edges and multi-source BFS.
>
> **Picture:** following a drop of ink as it spreads through a net of pipes.

The program runs this note's searches on small graphs and grids and prints what happens at each step.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Iterative DFS from 0 | a vertex can sit in the stack twice; the second pop is skipped |
| 2 | Marking when queued vs when polled | the late marking puts the same vertex in the queue many times |
| 3 | Grid BFS | each open cell gets its step count from S; walls stay `#` |
| 4 | Islands | one BFS per island, and each BFS sinks the whole island |
| 5 | Three colours | reaching a black vertex is not a cycle |
| 6 | Parallel edges | the "not my parent" test misses a cycle made of two edges between the same pair |
| 7 | Multi-source BFS | every cell gets the distance to its nearest source in one BFS |

```java
import java.util.*;                                            // ArrayDeque, ArrayList, Arrays, List

public class Day25Trace {                                      // prints graph searches step by step
    static List<List<Integer>> und(int n, int[][] e) { List<List<Integer>> a = new ArrayList<>(); for (int i = 0; i < n; i++) a.add(new ArrayList<>()); for (int[] x : e) { a.get(x[0]).add(x[1]); a.get(x[1]).add(x[0]); } return a; } // undirected lists
    static int offersBfs(List<List<Integer>> adj, boolean markOnQueue) { // count queue offers for the two marking styles
        int n = adj.size(), offers = 0; boolean[] seen = new boolean[n]; ArrayDeque<Integer> q = new ArrayDeque<>(); q.offer(0); offers++; if (markOnQueue) seen[0] = true; // start
        while (!q.isEmpty()) { int u = q.poll(); if (!markOnQueue) { if (seen[u]) continue; seen[u] = true; } for (int v : adj.get(u)) if (!seen[v]) { if (markOnQueue) seen[v] = true; q.offer(v); offers++; } } // BFS
        return offers;                                         // how many times something entered the queue
    }
    public static void main(String[] args) {                   // runs the traces
        List<List<Integer>> g = und(6, new int[][]{{0, 1}, {0, 2}, {1, 3}, {2, 3}, {3, 4}}); // section 4 graph, 5 alone
        System.out.println("Trace 1: iterative DFS from 0, the stack after each pop"); // header
        boolean[] seen = new boolean[6]; ArrayDeque<Integer> st = new ArrayDeque<>(); st.push(0); // start
        while (!st.isEmpty()) { int u = st.pop(); if (seen[u]) { System.out.println("  pop " + u + ": already visited, skip"); continue; } seen[u] = true; List<Integer> nb = g.get(u); for (int i = nb.size() - 1; i >= 0; i--) if (!seen[nb.get(i)]) st.push(nb.get(i)); System.out.println("  pop " + u + ": visit, stack now (top first) " + st); } // reverse push
        System.out.println("Trace 2: marking when queued vs when polled, on a complete graph of 6 vertices"); // header
        int[][] k6 = new int[15][]; int idx = 0; for (int i = 0; i < 6; i++) for (int j = i + 1; j < 6; j++) k6[idx++] = new int[]{i, j}; List<List<Integer>> k = und(6, k6); // every pair connected
        System.out.println("  queue offers: mark when queued " + offersBfs(k, true) + ", mark when polled " + offersBfs(k, false)); // 6 vs more
        System.out.println("Trace 3: grid BFS distances from S (# = wall)"); // header
        String[] rows = {"S.#.", ".##E", "...."}; int R = 3, C = 4; int[][] d = new int[R][C]; for (int[] row : d) Arrays.fill(row, -1); ArrayDeque<int[]> q = new ArrayDeque<>(); q.offer(new int[]{0, 0}); d[0][0] = 0; // start at S
        int[] DR = {-1, 1, 0, 0}, DC = {0, 0, -1, 1};           // up, down, left, right
        while (!q.isEmpty()) { int[] c = q.poll(); for (int t = 0; t < 4; t++) { int nr = c[0] + DR[t], nc = c[1] + DC[t]; if (nr >= 0 && nr < R && nc >= 0 && nc < C && rows[nr].charAt(nc) != '#' && d[nr][nc] == -1) { d[nr][nc] = d[c[0]][c[1]] + 1; q.offer(new int[]{nr, nc}); } } } // BFS
        for (int r = 0; r < R; r++) { StringBuilder sb = new StringBuilder("  "); for (int c = 0; c < C; c++) sb.append(rows[r].charAt(c) == '#' ? " #" : String.format("%2d", d[r][c])); System.out.println(sb); } // the distance map
        System.out.println("  E is at row 1, column 3: " + d[1][3] + " steps"); // 6
        System.out.println("Trace 4: islands, one BFS per island"); // header
        char[][] m = {"11000".toCharArray(), "11010".toCharArray(), "00011".toCharArray(), "10000".toCharArray()}; int count = 0; // the section 5 map
        for (int r = 0; r < 4; r++) for (int c = 0; c < 5; c++) if (m[r][c] == '1') { count++; int size = 0; ArrayDeque<int[]> iq = new ArrayDeque<>(); iq.offer(new int[]{r, c}); m[r][c] = '0'; while (!iq.isEmpty()) { int[] cur = iq.poll(); size++; for (int t = 0; t < 4; t++) { int nr = cur[0] + DR[t], nc = cur[1] + DC[t]; if (nr >= 0 && nr < 4 && nc >= 0 && nc < 5 && m[nr][nc] == '1') { m[nr][nc] = '0'; iq.offer(new int[]{nr, nc}); } } } System.out.println("  island " + count + " starts at (" + r + "," + c + "), " + size + " cells"); } // sink each island
        System.out.println("Trace 5: three colours on 0 -> 1, 0 -> 2, 1 -> 2 (no cycle)"); // header
        int[][] dag = {{1, 2}, {2}, {}}; int[] color = new int[3]; String[] name = {"white", "grey", "black"}; ArrayDeque<int[]> ds = new ArrayDeque<>(); ds.push(new int[]{0, 0}); color[0] = 1; System.out.println("  enter 0 (grey)"); // iterative colouring
        while (!ds.isEmpty()) { int[] top = ds.peek(); int u = top[0]; if (top[1] < dag[u].length) { int v = dag[u][top[1]++]; System.out.println("  edge " + u + " -> " + v + ": " + v + " is " + name[color[v]] + (color[v] == 1 ? ": CYCLE" : color[v] == 2 ? ": finished earlier, not a cycle" : ", enter it")); if (color[v] == 0) { color[v] = 1; ds.push(new int[]{v, 0}); } } else { color[u] = 2; ds.pop(); System.out.println("  leave " + u + " (black)"); } } // walk edges one by one
        System.out.println("Trace 6: parallel edges 0-1 twice (a real cycle of length 2 in a multigraph)"); // header
        int[][] multi = {{0, 1}, {0, 1}}; List<List<int[]>> ea = new ArrayList<>(); for (int i = 0; i < 2; i++) ea.add(new ArrayList<>()); for (int id = 0; id < multi.length; id++) { ea.get(multi[id][0]).add(new int[]{multi[id][1], id}); ea.get(multi[id][1]).add(new int[]{multi[id][0], id}); } // {neighbour, edge id}
        boolean byVertex = false, byEdge = false; for (int[] x : ea.get(1)) { if (x[0] != 0) byVertex = true; } // from 1, came from vertex 0: every neighbour is the parent
        int cameBy = 0; for (int[] x : ea.get(1)) if (x[1] != cameBy && x[0] == 0) byEdge = true; // came by edge 0: edge 1 also leads back to 0
        System.out.println("  looking from vertex 1 only: 'not my parent vertex' finds a cycle: " + byVertex + ";  'not the edge I came by' finds it: " + byEdge); // false, true
        boolean[] vis = new boolean[2]; vis[0] = true; boolean fromZero = false; for (int[] x : ea.get(0)) { if (!vis[x[0]]) vis[x[0]] = true; else if (x[0] != -1) fromZero = true; } // the full search: 0 has no parent (-1); its 2nd copy of the edge meets 1 again
        System.out.println("  the full search, back at vertex 0, meets 1 a second time and finds it with the vertex rule too: " + fromZero); // true
        System.out.println("Trace 7: multi-source BFS: distance to the nearest server S"); // header
        String[] city = {"S...", "....", "...S"}; int[][] nd = new int[3][4]; for (int[] row : nd) Arrays.fill(row, -1); ArrayDeque<int[]> mq = new ArrayDeque<>(); // two sources
        for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) if (city[r].charAt(c) == 'S') { nd[r][c] = 0; mq.offer(new int[]{r, c}); } // all sources first, distance 0
        while (!mq.isEmpty()) { int[] c = mq.poll(); for (int t = 0; t < 4; t++) { int nr = c[0] + DR[t], nc = c[1] + DC[t]; if (nr >= 0 && nr < 3 && nc >= 0 && nc < 4 && nd[nr][nc] == -1) { nd[nr][nc] = nd[c[0]][c[1]] + 1; mq.offer(new int[]{nr, nc}); } } } // one BFS for both
        for (int[] row : nd) System.out.println("  " + Arrays.toString(row)); // the distance map
    }
}
```
```text
Trace 1: iterative DFS from 0, the stack after each pop
  pop 0: visit, stack now (top first) [1, 2]
  pop 1: visit, stack now (top first) [3, 2]
  pop 3: visit, stack now (top first) [2, 4, 2]
  pop 2: visit, stack now (top first) [4, 2]
  pop 4: visit, stack now (top first) [2]
  pop 2: already visited, skip
Trace 2: marking when queued vs when polled, on a complete graph of 6 vertices
  queue offers: mark when queued 6, mark when polled 16
Trace 3: grid BFS distances from S (# = wall)
   0 1 # 7
   1 # # 6
   2 3 4 5
  E is at row 1, column 3: 6 steps
Trace 4: islands, one BFS per island
  island 1 starts at (0,0), 4 cells
  island 2 starts at (1,3), 3 cells
  island 3 starts at (3,0), 1 cells
Trace 5: three colours on 0 -> 1, 0 -> 2, 1 -> 2 (no cycle)
  enter 0 (grey)
  edge 0 -> 1: 1 is white, enter it
  edge 1 -> 2: 2 is white, enter it
  leave 2 (black)
  leave 1 (black)
  edge 0 -> 2: 2 is black: finished earlier, not a cycle
  leave 0 (black)
Trace 6: parallel edges 0-1 twice (a real cycle of length 2 in a multigraph)
  looking from vertex 1 only: 'not my parent vertex' finds a cycle: false;  'not the edge I came by' finds it: true
  the full search, back at vertex 0, meets 1 a second time and finds it with the vertex rule too: true
Trace 7: multi-source BFS: distance to the nearest server S
  [0, 1, 2, 2]
  [1, 2, 2, 1]
  [2, 2, 1, 0]
```
**What to notice:**
- Trace 1: vertex 2 is pushed by 0 and again by 3, so it sits in the stack twice. The last line shows why `if (seen[u]) continue;` is needed in the iterative version. The visit order 0 1 3 2 4 matches the recursive DFS.
- Trace 2: with marking when queued, each vertex enters the queue exactly once (6 offers). Marking when polled let vertices enter 16 times; on big dense graphs this grows towards the number of edges.
- Trace 3: E gets 6, the same answer as section 5's program. Cells behind walls are reached around them.
- Trace 5: the edge 0 → 2 finds 2 already black (finished through 1), and that is correctly not a cycle. Only a grey vertex means a cycle.
- Trace 6: from vertex 1's side, both copies of the edge look like "the way I came", so the vertex rule skips them. The full search still finds the loop, because vertex 0 meets 1 a second time through the other copy. So for a yes/no cycle answer the vertex rule is enough; track the **edge id** when you need to know *which* edges lie on cycles (for example when finding bridges, a later topic), since there skipping by vertex gives a wrong answer.
- Trace 7: no cell is more than 2 steps from its nearer server; a separate BFS per server would do the same work twice.

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, in plain code or checked against a second method, with the graph-code traps.
>
> **Picture:** opening the toolbox and naming every tool before the job starts.

Each library call used in this note is written in plain code or run side by side with a second method, with the traps that show up in graph code.

| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.fill(a, v)` | a loop writing v into every slot | O(n) | O(1) |
| `new boolean[n]` / `new int[n]` | the JVM zero-fills the new array | O(n) | O(n) |
| `String.toCharArray()` | copies the characters into a new array | O(length) | O(length) |
| `ArrayList.add` / `get` / `size` | append into a growing array / read a slot / read a field | O(1) amortized / O(1) / O(1) | O(n) |
| `list.remove(int)` vs `remove(Object)` | remove by index vs by value; both shift the rest | O(n) | O(1) |
| `ArrayDeque.offer/poll` and `push/pop` | a circular array used as a queue (FIFO) or a stack (LIFO) | O(1) | O(n) |
| `StringBuilder.insert(0, s)` | shifts everything already there to the right | O(current length) | O(1) |
| `Collections.reverse(list)` | swaps the ends inward | O(n) | O(1) |
| `HashSet.add(x)` | hash, then add if absent; returns `false` if it was there | O(1) average | O(n) |

```java
import java.util.*;                                            // ArrayList, ArrayDeque, Arrays, HashSet, List

public class Day25Builtins {                                   // the library calls of this note, next to simple versions
    static void myFill(int[] a, int v) { for (int i = 0; i < a.length; i++) a[i] = v; } // Arrays.fill: O(n)
    static char[] myToCharArray(String s) { char[] c = new char[s.length()]; for (int i = 0; i < s.length(); i++) c[i] = s.charAt(i); return c; } // String.toCharArray: O(n) copy
    public static void main(String[] args) {                   // compares each simple version with the JDK
        int[] a = new int[6], b = new int[6]; myFill(a, -1); Arrays.fill(b, -1); System.out.println("myFill = Arrays.fill: " + Arrays.equals(a, b) + " " + Arrays.toString(b)); // same
        System.out.println("myToCharArray = toCharArray: " + Arrays.equals(myToCharArray("S.#."), "S.#.".toCharArray())); // same
        char[] g = "11000".toCharArray(); g[0] = '0'; System.out.println("toCharArray is a copy: grid row " + new String(g) + ", original string still 11000"); // safe to overwrite
        System.out.println("new boolean[3] " + Arrays.toString(new boolean[3]) + ", new int[3] " + Arrays.toString(new int[3])); // zero-filled
        List<List<Integer>> adj = new ArrayList<>(); for (int i = 0; i < 3; i++) adj.add(new ArrayList<>()); adj.get(0).add(1); adj.get(0).add(2); adj.get(1).add(0); // a tiny graph
        System.out.println("adj " + adj + ", degree of 0 = size() " + adj.get(0).size()); // lists
        List<Integer> nb = new ArrayList<>(List.of(5, 7, 1)); nb.remove(1); System.out.println("neighbours [5, 7, 1].remove(1) removes INDEX 1 -> " + nb); // the int overload
        nb = new ArrayList<>(List.of(5, 7, 1)); nb.remove(Integer.valueOf(1)); System.out.println("neighbours [5, 7, 1].remove(Integer.valueOf(1)) removes the VALUE 1 -> " + nb); // the Object overload
        List<Integer> x = new ArrayList<>(List.of(127, 128)), y = new ArrayList<>(List.of(127, 128)); // the same numbers
        System.out.println("Integer == on list items: 127 " + (x.get(0) == y.get(0)) + ", 128 " + (x.get(1) == y.get(1)) + "; equals: " + x.get(1).equals(y.get(1))); // the cache trap
        ArrayDeque<Integer> q = new ArrayDeque<>(); q.offer(1); q.offer(2); q.offer(3); ArrayDeque<Integer> s = new ArrayDeque<>(); s.push(1); s.push(2); s.push(3); // queue and stack
        System.out.println("ArrayDeque as queue polls " + q.poll() + " first; as stack pops " + s.pop() + " first; printed stack " + s + " (top first)"); // FIFO vs LIFO
        StringBuilder front = new StringBuilder(); int[] parent = {-1, 0, 0, 1, 3}; for (int v = 4; v != -1; v = parent[v]) front.insert(0, v + " "); // section 4's way
        List<Integer> path = new ArrayList<>(); for (int v = 4; v != -1; v = parent[v]) path.add(v); Collections.reverse(path); // collect, then reverse once
        System.out.println("path by insert(0, ...): " + front.toString().trim() + "  by add + reverse: " + path); // same path
        StringBuilder big = new StringBuilder(); long t0 = System.nanoTime(); for (int i = 0; i < 30000; i++) big.insert(0, 'x'); long t1 = System.nanoTime(); List<Character> lc = new ArrayList<>(); for (int i = 0; i < 30000; i++) lc.add('x'); Collections.reverse(lc); long t2 = System.nanoTime(); // long path
        System.out.println("30000-step path: insert(0) slower than add + reverse: " + ((t1 - t0) > (t2 - t1))); // O(L^2) vs O(L)
        Set<String> visited = new HashSet<>(); System.out.println("HashSet<String> visited: add(\"Pune\") " + visited.add("Pune") + ", add(\"Pune\") again " + visited.add("Pune")); // for named vertices
        @SuppressWarnings("unchecked") List<Integer>[] arr = new List[3]; for (int i = 0; i < 3; i++) arr[i] = new ArrayList<>(); arr[2].add(0); System.out.println("array of lists works too: " + Arrays.toString(arr)); // needs the unchecked cast
    }
}
```
```text
myFill = Arrays.fill: true [-1, -1, -1, -1, -1, -1]
myToCharArray = toCharArray: true
toCharArray is a copy: grid row 01000, original string still 11000
new boolean[3] [false, false, false], new int[3] [0, 0, 0]
adj [[1, 2], [0], []], degree of 0 = size() 2
neighbours [5, 7, 1].remove(1) removes INDEX 1 -> [5, 1]
neighbours [5, 7, 1].remove(Integer.valueOf(1)) removes the VALUE 1 -> [5, 7]
Integer == on list items: 127 true, 128 false; equals: true
ArrayDeque as queue polls 1 first; as stack pops 3 first; printed stack [2, 1] (top first)
path by insert(0, ...): 0 1 3 4  by add + reverse: [0, 1, 3, 4]
30000-step path: insert(0) slower than add + reverse: true
HashSet<String> visited: add("Pune") true, add("Pune") again false
array of lists works too: [[], [], [0]]
```
**What to notice:**
- `toCharArray` gives a copy, so sinking islands in the grid does not change the original strings.
- `remove(1)` on a neighbour list removes index 1, not the vertex 1. Use `remove(Integer.valueOf(v))` to drop an edge to v.
- `==` on two `Integer` neighbours is `true` for 127 and `false` for 128 (only −128 to 127 are cached). Compare vertices with `equals`, or keep them as `int`.
- Building a long path with `insert(0, ...)` is O(L²); collect into a list and reverse once for O(L). Short paths do not care.
- `HashSet.add` returns `false` for an already-visited vertex, so "add and check" is one call.

**Try it:** write a simple `myReverse(List<Integer>)` (swap the ends inward) and check it against `Collections.reverse` on the BFS path.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that graphs becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Find if Path Exists in Graph (1971), Number of Provinces (547), Number of Connected Components (323).
2. Number of Islands (200), Max Area of Island (695), Flood Fill (733), Surrounded Regions (130).
3. Shortest Path in Binary Matrix (1091), Rotting Oranges (994), 01 Matrix (542), Walls and Gates (286).
4. Clone Graph (133), Is Graph Bipartite? (785), Possible Bipartition (886).
5. Course Schedule (207) (directed cycle), Graph Valid Tree (261), Redundant Connection (684).
6. Word Ladder (127) (BFS on an implicit graph), Open the Lock (752).

**Practice:** solve [day-25-practice-problems.md](day-25-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Graph = vertices + edges; directed or undirected, weighted or not. Trees are connected, acyclic, V − 1 edges.
- Store as an adjacency list (O(V + E)); a matrix only for small dense graphs.
- BFS: queue + visited marked **on enqueue**; distances in edges = shortest paths for unweighted graphs; `parent[]` rebuilds the path.
- DFS: recursion or own stack; components = number of fresh starts. Recursive DFS overflowed at 10,000 vertices on the box.
- Grid: direction arrays, bounds first, multi-source BFS for "nearest of many".
- Cycle: undirected → visited neighbour that isn't the parent; directed → edge to a grey (on-path) vertex.
- Everything above is O(V + E) time.

**Next:** Day 26, topological sort (Kahn's algorithm and DFS order) and DAG problems.
