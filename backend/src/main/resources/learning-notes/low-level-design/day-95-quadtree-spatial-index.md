# Day 95: Design a Quadtree Spatial Index for "What's Near Me?" (store points such as drivers, restaurants or shops in a square that splits into four smaller squares whenever one holds too many points; answer box, radius and k-nearest queries by skipping every square that can't contain an answer; keep it correct as points are added, removed and moved)

**Goal:**
- Design a **point-region quadtree**: `insert(id, x, y)`, `remove(id)`, `move(id, x, y)`, `range(x0, y0, x1, y1)`, `radius(x, y, r)` and `knn(x, y, k)` over integer coordinates in a square of side 2^n.
- Get the details right:
  - **Splitting:** a leaf holds up to 4 points (the capacity); the 5th splits it into four equal children, SW, SE, NW, NE, and its points move down. A point exactly on a split line belongs to the east or north side (half-open squares), so every point has exactly one home.
  - **Many points at one place:** a 1 × 1 square can't split, so it may hold more than 4 points; otherwise the tree would split forever.
  - **Removing:** when an inner node is left with 4 or fewer points, its children merge back into one leaf, so the tree shrinks again.
  - **Moving:** remove, then insert; a point that moves across a split line must change leaf.
  - **Queries:** skip any node whose square doesn't overlap the query; for the k nearest, visit nodes and points **best-first** by distance, so a point that comes out of the queue is final.
  - **Distances:** squared, in `long`, so no square roots and no `int` overflow on a 1,048,576-wide map.
- Know what interviewers probe: quadtree against a fixed grid, geohash and R-tree; what happens with clustered data (a city centre); kNN pruning; moving points (drivers update every few seconds); concurrency; and sharding a spatial index.
- Ready for: "Design the data structure behind 'restaurants near me'", "Find the nearest 10 drivers", "Implement a quadtree", "Why is my grid slow downtown?", "How would you handle a million moving drivers?".

**Run:** `javac QuadLab.java && java QuadLab` on JDK 21 (about 7 s: a small worked tree, 12 tests, 2,000 random sequences and 12 planted bugs). The timed part uses the lab's classes: `javac QuadLab.java QuadTimed.java && java QuadTimed` (about 20 s; times change on every run, depths, node counts and points found don't).

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 8 Dec 2026 (IST), using only the JDK, on a box with 8 CPUs that other programs may share. What I say about Uber's H3, geohash, PostGIS, Redis, Elasticsearch and other systems is as I know it, not measured here.
- `QuadLab` printed the same output on 6 runs (md5 `70ff93fb`), and the pasted output is a 7th. All 12 tests passed, all 12 planted bugs failed at least one check, and the real design passed all 2,000 random sequences.
- **The checks:**
  - **Answers:** every `range`, `radius` and `knn` answer must equal the answer from a plain list of all points (scan everything, sort by id or by (distance, id)).
  - **The tree's rules, after every single operation:** each point sits in a leaf whose square contains it, and the id map points to that same point; no leaf above capacity unless its square is 1 × 1; no inner node with 4 or fewer points (it should have merged); every node's count equals the points below it.
  - **Random sequences:** each seed (95,000 to 96,999, spread by multiplying by a large odd constant) picks a 64-wide or a 1,048,576-wide map, uniform or clustered points, and 30–179 random operations (inserts, removes, moves, box, radius and kNN queries). A sequence fails if any answer or rule check fails or anything throws.
- `QuadTimed` checks its own answers too: the grid's box results must have the same total count as the tree's, and 50 of the kNN answers must equal a full scan's. Times are ranges over 7 runs (6 before the build plus the one pasted); depths, node counts and points found are the same on every run.
- **Things I changed after a run:**
  - **Test 8 was broken.** It first threw a `NullPointerException` from my own test code; I rewrote it to query exactly the split line x = 8 and expect points 1, 3 and 5.
  - **The random seeds were too alike.** I first passed seeds 95,000, 95,001, … straight to `java.util.Random`. Its first `nextBoolean()` is nearly the same for consecutive seeds, so all 2,000 sequences used the 64-wide map with the same point layout, and the `int` overflow bug was caught by 0 sequences. Multiplying the seed by `0x9E3779B97F4A7C15` fixed it; now about half use each map.
  - **One planted bug was harmless.** "Give child nodes distance 0 in the kNN queue" gives the right answers (it only visits more nodes), so no check can catch it. I replaced it with "take the first leaf's points as final".
  - **The demo text was wrong.** It said the tree had merged after three removals, but 5 points were still left (more than the capacity), so it was still split. I added a fourth removal that really merges it.
  - **`QuadTimed`:** the first version compared kNN against "compute all 1,000,000 distances and sort them" (379,218 µs per query), which is a slow straw man; I replaced it with one scan that keeps the best 10 in a heap. I also added the small 101 × 101 box, because the first run only had the 1,001 × 1,001 box, which hides where the grid is weak.
  - The md5 above is from after these changes.
- **What the runs showed:**
  - **The worked tree** (8 points on a 16 × 16 square) splits once at the 5th point; the box, radius and kNN answers are traced by hand in section 9.
  - **1,000,000 uniform points:** the tree has depth 12 and 714,217 nodes; a 101 × 101 box takes 2.1–2.4 µs on the tree and 1.1–1.3 µs on a fixed grid of 1,024-wide cells, and the 10 nearest take 14.0–18.2 µs against 10,428–16,145 µs for a scan. On evenly spread points the simple grid is faster for boxes.
  - **1,000,000 clustered points (5 cities):** the tree goes 18 levels deep where the points are dense; the grid's fullest cell holds 3,683 points, so a 101 × 101 box takes 6.1–9.4 µs on the tree and 62.7–80.6 µs on the grid. For a 1,001 × 1,001 box that finds 1,751 points both mostly pay for the answer (320–370 µs and 210–243 µs).
- It builds on java-dsa days on trees and heaps (the best-first search is a `PriorityQueue`), Day 76 of backend (how `HashMap` works) and the system-design days on proximity search (Yelp, Uber-style ride matching), which use this structure inside.

---

## 1. Words you need today
> **In one line:** point, square (cell), quadrant, leaf, inner node, capacity, split, merge, half-open, depth, range query, radius query, kNN, best-first, pruning, minimum distance to a cell, squared distance, fixed grid, geohash, R-tree.
>
> **Picture:** a city map on a table. Whenever one square of the map has more than 4 pins, you cut it into four smaller squares with a cross. Busy downtown ends up cut many times into tiny squares; empty farmland stays one big square. To find pins near you, you only look inside the squares that touch your search area.

- **Point:** an id plus integer coordinates (x, y). The lab uses a square map of side 16 (the demo), 64 or 1,048,576 (2^20, roughly one metre per unit across a 1,000 km region).
- **Square / cell:** the area a node covers: `[x0, x0 + size) × [y0, y0 + size)`. Left and bottom edges included, right and top edges excluded: **half-open**.
- **Quadrant:** one of the four equal children of a square: **SW** (index 0), **SE** (1), **NW** (2), **NE** (3). With `mid = size / 2`: east if `x >= x0 + mid`, north if `y >= y0 + mid`.
- **Leaf:** a node with a list of points and no children. **Inner node:** a node with exactly four children and no points of its own.
- **Capacity (CAP = 4):** the most points a leaf holds before it splits.
- **Split:** turn a leaf into an inner node with four empty children and push its points down. **Merge:** the opposite, when a subtree is left with CAP or fewer points.
- **Depth:** the number of splits from the root to the deepest leaf. With a 2^20 map and a minimum cell of 1, the depth can't exceed 20.
- **Count:** each node remembers how many points are below it, so a merge decision and an "empty, skip it" check are O(1).
- **Range (box) query:** all points with `x0 <= x <= x1` and `y0 <= y <= y1` (inclusive edges, like SQL's `BETWEEN`).
- **Radius query:** all points with distance ≤ r, checked as `dx² + dy² <= r²`.
- **kNN (k nearest neighbours):** the k points with the smallest distance; ties broken by smaller id so the answer is unique and testable.
- **Minimum distance to a cell (`minD2`):** the squared distance from the query point to the closest point of a square (clamp x and y into the square). No point inside the square can be closer, which is what makes skipping safe.
- **Pruning:** skipping a whole subtree because its square can't contain an answer.
- **Best-first search:** always expand the closest thing (node or point) next, using a priority queue ordered by distance.
- **Fixed grid:** cut the map into equal cells once (here 1,024 × 1,024 cells of 1,024 units each) and keep a list per cell. Simple and fast when points are spread evenly.
- **Geohash:** a string that names a cell of a fixed recursive grid (each extra character means a smaller cell); points close together usually share a prefix. **R-tree:** a tree of overlapping bounding rectangles, used by databases (PostGIS) for shapes, not just points.

## 2. Requirements
> **In one line:** add, remove and move points, and answer box, radius and nearest queries exactly, touching only the part of the map near the query.
>
> **Picture:** the map with pins, and three questions: "what's in this rectangle?", "what's within 3 km?", "which 10 are closest?"

- **Functional:**
  - `boolean insert(int id, int x, int y)`: false if the id exists or the point is off the map.
  - `boolean remove(int id)`; `boolean move(int id, int x, int y)`.
  - `List<Integer> range(int x0, int y0, int x1, int y1)` and `List<Integer> radius(int x, int y, long r)`: ids sorted ascending.
  - `List<Hit> knn(int x, int y, int k)`: `Hit(d2, id)` sorted by (squared distance, id); fewer than k if the tree holds fewer points.
- **Guarantees (each pinned by tests and the random sequences):**
  - **Exact answers:** the same as a full scan, including points exactly on a box edge, exactly at distance r, and ties in kNN.
  - **One home per point:** a point on a split line goes east or north, never both, never neither.
  - **Bounded leaves:** at most 4 points, except a 1 × 1 cell holding points at the very same place.
  - **The tree shrinks:** after removals, no inner node keeps 4 or fewer points.
  - **Big maps:** distances up to (2^20)² × 2 ≈ 2.2 × 10^12 fit in a `long`.
- **Performance targets:** insert, remove and move in O(depth); a box query in O(depth + nodes overlapping the box + answer); kNN visiting only nodes closer than the k-th answer.
- **Not required today:** shapes (polygons, roads), the curvature of the Earth (section 11), many threads (section 11), persistence.

## 3. Entities and responsibilities
> **In one line:** a point record, a hit record, a node that knows its square, the tree with an id map, a plain-list reference, and the checks.
>
> **Picture:** the pins, the squares of map, the index card listing where each pin is, and a referee who checks every pin by hand.

- **`Pt(id, x, y)`:** a record, so `equals` compares all three fields (used by `List.remove(Object)` in a leaf).
- **`Hit(d2, id)`:** a kNN answer; records give `equals` for comparing with the brute-force list.
- **`Node`:** `x0, y0, size`, `count`, and either `pts` (leaf) or `kids` (inner). `quadrant(x, y)` picks a child; `contains(x, y)` checks the half-open square.
- **`QuadTree`:** `root` plus `byId` (a `HashMap<Integer, Pt>`), so `remove(id)` knows the point's coordinates and can walk straight down to its leaf instead of searching the whole tree.
- **Queries:** `range` (recursive), `radius` (an explicit stack), `knn` (a priority queue).
- **`check()`:** the tree's rules, returning the first broken rule or null.
- **Reference and tests:** `bruteRange`, `bruteRadius`, `bruteKnn`, `TESTS`, `randomRun`, `BUGS`.

## 4. The flow
> **In one line:** walk down by quadrant to insert or remove; split on the 5th point, merge at 4; for queries, descend only into squares that can still hold an answer.
>
> **Picture:** cutting the map with a cross when a square gets crowded, and gluing four squares back together when it empties out.

1. **Insert (id, x, y):** reject a duplicate id or an off-map point; store it in `byId`; from the root, add 1 to each node's count on the way down and pick `quadrant(x, y)` until a leaf.
2. **Split:** if the leaf now has 5 points and its size is above 1: create four children of half the size, move each point into its quadrant (adding to that child's count). If all 5 landed in one child, split that child too (repeat as needed).
3. **Remove (id):** take the point out of `byId`; walk down by quadrant, subtracting 1 from each count; take it out of the leaf. On the way back up, any inner node whose count is now ≤ 4 collects all points below it and becomes a leaf again.
4. **Move (id, x, y):** remove, then insert with the same id.
5. **Range:** at each node, stop if the node's square and the box don't overlap, or the node is empty; at a leaf, test each point; otherwise recurse into the four children. Sort the ids at the end.
6. **Radius:** the same, but the skip test is "the closest point of the square is farther than r" (`minD2 > r²`).
7. **kNN:** a priority queue of entries (distance, id, node-or-null). Start with the root at `minD2`. Repeatedly take the smallest: a **point** goes straight into the answer (it's final: everything left in the queue is at least as far); a **node** is opened, adding its children at their `minD2` or, for a leaf, its points at their exact distance. Stop at k answers.

## 5. APIs
> **In one line:** six methods; booleans for updates, sorted lists for queries.
>
> **Picture:** the front desk of the map room.

- `insert`, `remove`, `move` return false instead of throwing for an unknown id, a duplicate id or an off-map point.
- `range` and `radius` return ids sorted ascending; `knn` returns `Hit(d2, id)` so a caller can show "2.4 km away" (√d2 times the unit) without a second lookup.
- A real service adds: filters (only "available" drivers, only "open" restaurants), a limit and paging, and a `nearby(x, y, k, maxDistance)` that combines kNN with a radius.

## 6. The key design decisions
> **In one line:** twelve decisions, each with a planted bug that undoes it; the numbers are tests failed and random sequences that failed a check (of 2,000).
>
> **Picture:** the rule card for cutting and gluing the map.

1. **Half-open squares:** east means `x >= mid`. Using `x > mid` sends a point on the line x = mid to the west child, whose square doesn't contain it, so `contains`, `remove` and pruning all disagree with where it was put (5 tests, 911 sequences).
2. **A fixed child order:** SW, SE, NW, NE, with north adding 2. If `quadrant` swaps north and south while the children are built in the real order, points land in squares that don't contain them (6 tests, 1,998).
3. **A minimum cell size:** never split a 1 × 1 square. Without that rule, 5 points at the same place split a 1 × 1 square into four 0 × 0 squares (half of 1 is 0 in integer division), and the points end up in a square that contains nothing, so the "point in its own square" rule breaks (1 test, 391). With floating-point coordinates the same mistake recurses until the stack overflows.
4. **Move the points down on a split:** forgetting it (dumping all of them into the SW child) breaks the "point in its own square" rule (7 tests, 1,998).
5. **Keep counts right on removal:** the count drives merging and the "empty, skip" test; not subtracting fails 3 tests and 2,000 of 2,000 sequences.
6. **Merge at CAP or fewer:** without merging, a tree that grew and then emptied keeps thousands of empty nodes; the rule check catches it (2 tests, 1,668).
7. **Move = remove + insert:** editing the point in its old leaf leaves it in a square that doesn't contain its new position, so box queries in the new place miss it (1 test, 1,936).
8. **Inclusive overlap test:** skip a node only if `x1 < nodeX0` or `x0 > nodeX0 + size − 1` (and the same for y). Using `<=` and `>=` skips nodes that touch the box at exactly one row or column (1 test, 575).
9. **Distances in `long`:** `int dx * dx` overflows once dx passes 46,340, so on the 1,048,576 map far points look near (1 test, 983; it can only happen on the big map, where differences reach 46,341).
10. **Radius uses ≤:** a point exactly at distance r is inside, as most products expect (1 test, 476).
11. **Ties by smaller id:** two drivers at the same distance must come out in a fixed order, or the same request gives different answers (2 tests, 787).
12. **A point is final only when it comes out of the queue:** the first leaf you open isn't necessarily the closest; a neighbour square may hold a nearer point. Taking the first leaf's points as final fails 1 test and 1,959 sequences.

**Nodes before points at equal distance:** in the queue, a node and a point with the same distance are ordered node first. The node might contain a point at that same distance with a smaller id, which must come out first to keep the tie rule.

## 7. The full program
> **In one line:** the tree, its queries, its rule check, a brute-force reference, tests, random sequences and planted bugs, in one file.
>
> **Picture:** the map, the referee and the saboteur's list.

```java
import java.util.*;

public class QuadLab {                                                          // LLD Day 95: a point-region quadtree for nearby search, checked against brute force
    static final Set<String> BUGS = new HashSet<>();
    static boolean bug(String b) { return !BUGS.isEmpty() && BUGS.contains(b); }
    static final int CAP = 4;                                                   // points a leaf holds before it splits

    record Pt(int id, int x, int y) {}
    record Hit(long d2, int id) {}                                              // squared distance and id: the kNN answer, ordered by (d2, id)

    static final class Node {
        final int x0, y0, size;                                                 // covers [x0, x0 + size) x [y0, y0 + size)
        List<Pt> pts = new ArrayList<>(); Node[] kids;                          // a leaf has pts; an inner node has 4 kids: SW, SE, NW, NE
        int count;                                                              // points in this subtree
        Node(int x0, int y0, int size) { this.x0 = x0; this.y0 = y0; this.size = size; }
        boolean leaf() { return kids == null; }
        int quadrant(int x, int y) {
            int mid = size / 2; boolean east = bug("HALFOPEN") ? x > x0 + mid : x >= x0 + mid, north = y >= y0 + mid;
            return (bug("QUADNORTH") ? (north ? 0 : 2) : (north ? 2 : 0)) + (east ? 1 : 0);
        }
        boolean contains(int x, int y) { return x >= x0 && x < x0 + size && y >= y0 && y < y0 + size; }
    }

    static final class QuadTree {
        final Node root; final Map<Integer, Pt> byId = new HashMap<>();
        QuadTree(int size) { root = new Node(0, 0, size); }
        int size() { return root.count; }

        boolean insert(int id, int x, int y) {
            if (byId.containsKey(id) || !root.contains(x, y)) return false;
            Pt p = new Pt(id, x, y); byId.put(id, p); insert(root, p); return true;
        }
        void insert(Node n, Pt p) {
            n.count++;
            if (n.leaf()) {
                n.pts.add(p);
                if (n.pts.size() > CAP && (bug("NOMINSIZE") || n.size > 1)) split(n);   // a 1x1 cell can't split: same-place points stay together
                return;
            }
            insert(n.kids[n.quadrant(p.x(), p.y())], p);
        }
        void split(Node n) {
            int h = n.size / 2;
            n.kids = new Node[]{new Node(n.x0, n.y0, h), new Node(n.x0 + h, n.y0, h), new Node(n.x0, n.y0 + h, h), new Node(n.x0 + h, n.y0 + h, h)};
            List<Pt> old = n.pts; n.pts = null;
            if (bug("SPLITNOMOVE")) { n.kids[0].pts.addAll(old); n.kids[0].count = old.size(); return; }
            for (Pt q : old) { Node k = n.kids[n.quadrant(q.x(), q.y())]; k.count++; k.pts.add(q); }
            for (Node k : n.kids) if (k.pts.size() > CAP && k.size > 1) { List<Pt> again = k.pts; k.pts = new ArrayList<>(); k.count = 0; for (Pt q : again) insert(k, q); }   // all points in one quadrant: split again
        }
        boolean remove(int id) {
            Pt p = byId.remove(id); if (p == null) return false;
            remove(root, p); return true;
        }
        void remove(Node n, Pt p) {
            if (!bug("REMOVENOCOUNT")) n.count--;
            if (n.leaf()) { n.pts.remove(p); return; }
            remove(n.kids[n.quadrant(p.x(), p.y())], p);
            if (!bug("NOMERGE") && n.count <= CAP) {                            // few enough points left: collapse the children back into a leaf
                List<Pt> all = new ArrayList<>(); collect(n, all); n.kids = null; n.pts = all;
            }
        }
        static void collect(Node n, List<Pt> out) { if (n.leaf()) out.addAll(n.pts); else for (Node k : n.kids) collect(k, out); }
        boolean move(int id, int x, int y) {
            Pt p = byId.get(id); if (p == null || !root.contains(x, y)) return false;
            if (bug("MOVEINPLACE")) { Pt q = new Pt(id, x, y); byId.put(id, q); replace(root, p, q); return true; }
            remove(id); insert(id, x, y); return true;
        }
        void replace(Node n, Pt p, Pt q) { if (n.leaf()) { int i = n.pts.indexOf(p); if (i >= 0) n.pts.set(i, q); } else for (Node k : n.kids) replace(k, p, q); }

        // all points with qx0 <= x <= qx1 and qy0 <= y <= qy1, sorted by id
        List<Integer> range(int qx0, int qy0, int qx1, int qy1) { List<Integer> out = new ArrayList<>(); range(root, qx0, qy0, qx1, qy1, out); Collections.sort(out); return out; }
        void range(Node n, int qx0, int qy0, int qx1, int qy1, List<Integer> out) {
            boolean apart = bug("PRUNESTRICT") ? (qx1 <= n.x0 || qx0 >= n.x0 + n.size - 1 || qy1 <= n.y0 || qy0 >= n.y0 + n.size - 1)
                                               : (qx1 < n.x0 || qx0 > n.x0 + n.size - 1 || qy1 < n.y0 || qy0 > n.y0 + n.size - 1);
            if (apart || n.count == 0) return;                                  // the query and the node don't overlap: skip the whole subtree
            if (n.leaf()) { for (Pt p : n.pts) if (p.x() >= qx0 && p.x() <= qx1 && p.y() >= qy0 && p.y() <= qy1) out.add(p.id()); return; }
            for (Node k : n.kids) range(k, qx0, qy0, qx1, qy1, out);
        }
        static long d2(int ax, int ay, int bx, int by) {
            if (bug("INTDIST")) { int dx = ax - bx, dy = ay - by; return dx * dx + dy * dy; }   // overflows past 46,340
            long dx = ax - bx, dy = ay - by; return dx * dx + dy * dy;
        }
        static long minD2(Node n, int x, int y) {                               // squared distance from (x, y) to the nearest point of the node's cells
            long cx = Math.max(n.x0, Math.min(x, n.x0 + n.size - 1)), cy = Math.max(n.y0, Math.min(y, n.y0 + n.size - 1));
            return d2(x, y, (int) cx, (int) cy);
        }
        List<Integer> radius(int x, int y, long r) {
            List<Integer> out = new ArrayList<>(); Deque<Node> st = new ArrayDeque<>(); st.push(root); long r2 = r * r;
            while (!st.isEmpty()) {
                Node n = st.pop(); if (n.count == 0 || minD2(n, x, y) > r2) continue;
                if (n.leaf()) { for (Pt p : n.pts) if (bug("RADIUSSTRICT") ? d2(x, y, p.x(), p.y()) < r2 : d2(x, y, p.x(), p.y()) <= r2) out.add(p.id()); }
                else for (Node k : n.kids) st.push(k);
            }
            Collections.sort(out); return out;
        }
        // the k nearest points, best-first: a queue of nodes and points ordered by distance; a point that comes out of the queue is final
        List<Hit> knn(int x, int y, int k) {
            record E(long d2, int id, Node n) {}
            Comparator<E> cmp = Comparator.comparingLong(E::d2).thenComparingInt(e -> e.n != null ? -1 : (bug("KNNTIE") ? -e.id : e.id));   // nodes before points at equal distance
            PriorityQueue<E> pq = new PriorityQueue<>(cmp); pq.add(new E(minD2(root, x, y), 0, root)); List<Hit> out = new ArrayList<>();
            while (!pq.isEmpty() && out.size() < k) {
                E e = pq.poll();
                if (e.n == null) { out.add(new Hit(e.d2, e.id)); continue; }
                Node n = e.n; if (n.count == 0) continue;
                if (n.leaf() && bug("KNNLEAFFINAL")) { n.pts.stream().map(p -> new Hit(d2(x, y, p.x(), p.y()), p.id())).sorted(Comparator.comparingLong(Hit::d2).thenComparingInt(Hit::id)).limit(k - out.size()).forEach(out::add); continue; }   // takes the first leaf's points as final
                if (n.leaf()) for (Pt p : n.pts) pq.add(new E(d2(x, y, p.x(), p.y()), p.id(), null));
                else for (Node c : n.kids) pq.add(new E(minD2(c, x, y), 0, c));
            }
            return out;
        }
        // the structure's rules; returns null if all hold
        String check() { return check(root, null); }
        String check(Node n, Node parent) {
            int c = 0;
            if (n.leaf()) {
                for (Pt p : n.pts) { if (!n.contains(p.x(), p.y())) return "point " + p.id() + " outside its leaf"; if (byId.get(p.id()) != p) return "point " + p.id() + " stale"; }
                if (n.pts.size() > CAP && n.size > 1) return "leaf over capacity";
                c = n.pts.size();
            } else {
                for (Node k : n.kids) { String s = check(k, n); if (s != null) return s; c += k.count; }
                if (c <= CAP) return "inner node with only " + c + " points (should have merged)";
            }
            if (c != n.count) return "count " + n.count + " but " + c + " points";
            return null;
        }
        int depth() { return depth(root); }
        static int depth(Node n) { if (n.leaf()) return 0; int d = 0; for (Node k : n.kids) d = Math.max(d, depth(k)); return d + 1; }
        int nodes() { return nodes(root); }
        static int nodes(Node n) { if (n.leaf()) return 1; int s = 1; for (Node k : n.kids) s += nodes(k); return s; }
    }

    // ---------- the reference: a plain list ----------
    static List<Integer> bruteRange(Collection<Pt> ps, int qx0, int qy0, int qx1, int qy1) { List<Integer> o = new ArrayList<>(); for (Pt p : ps) if (p.x() >= qx0 && p.x() <= qx1 && p.y() >= qy0 && p.y() <= qy1) o.add(p.id()); Collections.sort(o); return o; }
    static List<Integer> bruteRadius(Collection<Pt> ps, int x, int y, long r) { List<Integer> o = new ArrayList<>(); for (Pt p : ps) { long dx = p.x() - x, dy = p.y() - y; if (dx * dx + dy * dy <= r * r) o.add(p.id()); } Collections.sort(o); return o; }
    static List<Hit> bruteKnn(Collection<Pt> ps, int x, int y, int k) {
        List<Hit> all = new ArrayList<>(); for (Pt p : ps) { long dx = p.x() - x, dy = p.y() - y; all.add(new Hit(dx * dx + dy * dy, p.id())); }
        all.sort(Comparator.comparingLong(Hit::d2).thenComparingInt(Hit::id)); return all.subList(0, Math.min(k, all.size()));
    }

    // ---------- tests ----------
    interface T { String run(); }                                               // returns null on success
    static String eq(Object got, Object want) { return got.equals(want) ? null : "got " + got + ", want " + want; }
    static final T[] TESTS = {
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 4; i++) t.insert(i, i, i); return t.depth() == 0 ? t.check() : "split too early"; },                      // 1: 4 points stay in one leaf
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 5; i++) t.insert(i, i * 3, i * 3); return t.depth() >= 1 ? t.check() : "didn't split"; },                // 2: the 5th point splits
        () -> { QuadTree t = new QuadTree(16); t.insert(1, 8, 8); t.insert(2, 7, 7); t.insert(3, 8, 0); t.insert(4, 0, 8); t.insert(5, 15, 15);                           // 3: the midpoint belongs east and north
                if (t.root.leaf()) return "no split"; return t.root.kids[3].count == 2 && t.root.kids[0].count == 1 ? t.check() : "quadrant counts " + t.root.kids[0].count + "/" + t.root.kids[1].count + "/" + t.root.kids[2].count + "/" + t.root.kids[3].count; },
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 20; i++) t.insert(i, 5, 5); return t.size() == 20 ? t.check() : "size " + t.size(); },                 // 4: 20 points at one place don't split forever
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 9; i++) t.insert(i, i, 15 - i); for (int i = 0; i < 6; i++) t.remove(i); String c = t.check(); return c != null ? c : t.depth() == 0 ? null : "didn't merge"; },   // 5: removals merge
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 8; i++) t.insert(i, i * 2, i); t.move(3, 15, 15); String c = t.check(); return c != null ? c : eq(t.range(14, 14, 15, 15), List.of(3)); },   // 6: a moved point is found at its new place
        () -> { QuadTree t = new QuadTree(16); t.insert(1, 0, 0); t.insert(2, 15, 15); t.insert(3, 4, 4); t.insert(4, 5, 4); t.insert(5, 4, 5); return eq(t.range(4, 4, 5, 5), List.of(3, 4, 5)); },   // 7: range edges are inclusive
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 6; i++) t.insert(i, 7 + i % 2, i * 2); return eq(t.range(8, 0, 8, 15), List.of(1, 3, 5)); },   // 8: a query exactly on the split line x = 8
        () -> { QuadTree t = new QuadTree(16); t.insert(1, 3, 4); t.insert(2, 5, 0); t.insert(3, 6, 0); return eq(t.radius(0, 0, 5), List.of(1, 2)); },                       // 9: a point exactly at distance r is inside
        () -> { QuadTree t = new QuadTree(16); t.insert(7, 2, 0); t.insert(3, 0, 2); t.insert(5, 1, 1); t.insert(9, 9, 9); return eq(t.knn(0, 0, 2), List.of(new Hit(2, 5), new Hit(4, 3))); },   // 10: ties by id
        () -> { QuadTree t = new QuadTree(1 << 20); t.insert(1, 0, 0); t.insert(2, (1 << 20) - 1, (1 << 20) - 1); t.insert(3, 60_000, 0); return eq(t.knn(1 << 19, 0, 1), List.of(new Hit((long) ((1 << 19) - 60_000) * ((1 << 19) - 60_000), 3))); },   // 11: far distances need longs
        () -> { QuadTree t = new QuadTree(16); for (int i = 0; i < 30; i++) t.insert(i, (i * 7) % 16, (i * 11) % 16); for (int i = 0; i < 30; i += 3) t.remove(i); String c = t.check(); return c != null ? c : eq(t.knn(8, 8, 5), bruteKnn(t.byId.values(), 8, 8, 5)); },   // 12: knn after removals
    };
    static int tests() { int f = 0; for (T t : TESTS) { String r; try { r = t.run(); } catch (Throwable e) { r = e.getClass().getSimpleName(); } if (r != null) f++; } return f; }

    // one random sequence of operations on the tree and on a plain map; null if everything matched
    static String randomRun(long seed) {
        Random r = new Random(seed * 0x9E3779B97F4A7C15L); int size = r.nextBoolean() ? 64 : 1 << 20, ops = 30 + r.nextInt(150);
        boolean clustered = r.nextBoolean(); QuadTree t = new QuadTree(size); Map<Integer, Pt> ref = new HashMap<>(); int nextId = 0;
        java.util.function.IntSupplier coord = () -> clustered ? Math.min(size - 1, Math.max(0, size / 3 + (int) (r.nextGaussian() * size / 40))) : r.nextInt(size);
        for (int i = 0; i < ops; i++) {
            int op = r.nextInt(10); String got, want;
            if (op < 4) { int x = coord.getAsInt(), y = coord.getAsInt(), id = nextId++; got = "" + t.insert(id, x, y); ref.put(id, new Pt(id, x, y)); want = "true"; }
            else if (op == 4 && !ref.isEmpty()) { int id = new ArrayList<>(ref.keySet()).get(r.nextInt(ref.size())); got = "" + t.remove(id); ref.remove(id); want = "true"; }
            else if (op == 5 && !ref.isEmpty()) { int id = new ArrayList<>(ref.keySet()).get(r.nextInt(ref.size())); int x = coord.getAsInt(), y = coord.getAsInt(); got = "" + t.move(id, x, y); ref.put(id, new Pt(id, x, y)); want = "true"; }
            else if (op == 6) { int a = coord.getAsInt(), b = coord.getAsInt(), c = coord.getAsInt(), d = coord.getAsInt(); got = "" + t.range(Math.min(a, b), Math.min(c, d), Math.max(a, b), Math.max(c, d)); want = "" + bruteRange(ref.values(), Math.min(a, b), Math.min(c, d), Math.max(a, b), Math.max(c, d)); }
            else if (op == 7) { int x = coord.getAsInt(), y = coord.getAsInt(); long rad = r.nextInt(size / 4 + 1); got = "" + t.radius(x, y, rad); want = "" + bruteRadius(ref.values(), x, y, rad); }
            else { int x = coord.getAsInt(), y = coord.getAsInt(), k = 1 + r.nextInt(6); got = "" + t.knn(x, y, k); want = "" + bruteKnn(ref.values(), x, y, k); }
            if (!got.equals(want)) return "op " + i + ": got " + got + " want " + want;
            String c = t.check(); if (c != null) return "op " + i + ": " + c;
        }
        return null;
    }
    static int randomFailures() { int f = 0; for (int s = 0; s < 2_000; s++) { String e; try { e = randomRun(95_000 + s); } catch (Throwable x) { e = x.getClass().getSimpleName(); } if (e != null) f++; } return f; }

    public static void main(String[] a) {
        System.out.println("== 1. A small tree on a 16 x 16 square (capacity 4) ==");
        QuadTree t = new QuadTree(16); int[][] pts = {{1, 2}, {12, 3}, {9, 9}, {3, 13}, {14, 14}, {10, 2}, {11, 6}, {8, 8}};
        for (int i = 0; i < pts.length; i++) { t.insert(i, pts[i][0], pts[i][1]); System.out.printf("  insert p%d(%d,%d): depth %d, nodes %d%n", i, pts[i][0], pts[i][1], t.depth(), t.nodes()); }
        System.out.println("  layout: " + layout(t.root));
        System.out.println("  range x 8..15, y 0..7: " + t.range(8, 0, 15, 7) + "   radius 3 around (10,4): " + t.radius(10, 4, 3));
        System.out.println("  3 nearest to (9,7): " + t.knn(9, 7, 3));
        t.remove(5); t.remove(6); System.out.println("  remove p5, p6: " + layout(t.root));
        t.remove(1); System.out.println("  remove p1:     " + layout(t.root) + "   (5 points left: still split)");
        t.remove(7); System.out.println("  remove p7:     " + layout(t.root) + "   (4 points left: merged back into one leaf)");
        System.out.println("\n== 2. Tests, random sequences and planted bugs ==");
        System.out.println("  " + (TESTS.length - tests()) + "/" + TESTS.length + " tests pass");
        System.out.println("  real design: " + randomFailures() + " of 2,000 random sequences fail (answers vs a plain list, and the tree's rules after every step)");
        String[] bugs = {"HALFOPEN", "QUADNORTH", "NOMINSIZE", "SPLITNOMOVE", "REMOVENOCOUNT", "NOMERGE", "MOVEINPLACE", "PRUNESTRICT", "INTDIST", "RADIUSSTRICT", "KNNTIE", "KNNLEAFFINAL"};
        int caught = 0;
        for (String b : bugs) { BUGS.add(b); int tf = tests(), rf = randomFailures(); BUGS.clear(); if (tf > 0 || rf > 0) caught++; System.out.printf("  planted bug %-14s %2d tests failed, %,5d of 2,000 sequences%n", b, tf, rf); }
        System.out.println("  " + caught + "/" + bugs.length + " planted bugs caught");
    }
    static String layout(Node n) {
        if (n.leaf()) { StringJoiner j = new StringJoiner(" ", "[", "]"); for (Pt p : n.pts) j.add("p" + p.id()); return j.toString(); }
        StringJoiner j = new StringJoiner(" ", "{", "}"); for (Node k : n.kids) j.add(layout(k)); return j.toString();
    }
}
```

Real output (JDK 21):

```text
== 1. A small tree on a 16 x 16 square (capacity 4) ==
  insert p0(1,2): depth 0, nodes 1
  insert p1(12,3): depth 0, nodes 1
  insert p2(9,9): depth 0, nodes 1
  insert p3(3,13): depth 0, nodes 1
  insert p4(14,14): depth 1, nodes 5
  insert p5(10,2): depth 1, nodes 5
  insert p6(11,6): depth 1, nodes 5
  insert p7(8,8): depth 1, nodes 5
  layout: {[p0] [p1 p5 p6] [p3] [p2 p4 p7]}
  range x 8..15, y 0..7: [1, 5, 6]   radius 3 around (10,4): [1, 5, 6]
  3 nearest to (9,7): [Hit[d2=2, id=7], Hit[d2=4, id=2], Hit[d2=5, id=6]]
  remove p5, p6: {[p0] [p1] [p3] [p2 p4 p7]}
  remove p1:     {[p0] [] [p3] [p2 p4 p7]}   (5 points left: still split)
  remove p7:     [p0 p3 p2 p4]   (4 points left: merged back into one leaf)

== 2. Tests, random sequences and planted bugs ==
  12/12 tests pass
  real design: 0 of 2,000 random sequences fail (answers vs a plain list, and the tree's rules after every step)
  planted bug HALFOPEN        5 tests failed,   911 of 2,000 sequences
  planted bug QUADNORTH       6 tests failed, 1,998 of 2,000 sequences
  planted bug NOMINSIZE       1 tests failed,   391 of 2,000 sequences
  planted bug SPLITNOMOVE     7 tests failed, 1,998 of 2,000 sequences
  planted bug REMOVENOCOUNT   3 tests failed, 2,000 of 2,000 sequences
  planted bug NOMERGE         2 tests failed, 1,668 of 2,000 sequences
  planted bug MOVEINPLACE     1 tests failed, 1,936 of 2,000 sequences
  planted bug PRUNESTRICT     1 tests failed,   575 of 2,000 sequences
  planted bug INTDIST         1 tests failed,   983 of 2,000 sequences
  planted bug RADIUSSTRICT    1 tests failed,   476 of 2,000 sequences
  planted bug KNNTIE          2 tests failed,   787 of 2,000 sequences
  planted bug KNNLEAFFINAL    1 tests failed, 1,959 of 2,000 sequences
  12/12 planted bugs caught
```

## 8. How the built-in pieces work inside
> **In one line:** `PriorityQueue` for best-first, `ArrayDeque` as a stack, records for equality, `HashMap` for the id index, `ArrayList.remove(Object)` in leaves, `Collections.sort`, and `long` arithmetic.
>
> **Picture:** the tools on the map table.

| Piece | What it does inside | Cost | Simple equivalent |
|---|---|---|---|
| `PriorityQueue<E>` with a `Comparator` | a binary heap in an array; `add` sifts up, `poll` moves the last element to the top and sifts down | `add`/`poll` O(log n), `peek` O(1) | a sorted list where you insert in order: O(n) per insert |
| `Comparator.comparingLong(E::d2).thenComparingInt(...)` | builds a comparator that compares the first key and, only on a tie, the second | O(1) per comparison | `Long.compare(a.d2, b.d2) != 0 ? that : Integer.compare(...)` |
| `ArrayDeque<Node>` with `push`/`pop` | a circular array; `push` adds at the head | O(1) amortized | the recursion in `range` (the call stack) |
| `record Pt(int id, int x, int y)` | the compiler writes `equals`, `hashCode` and `toString` over all fields | O(1) | a final class with three fields and hand-written `equals` |
| `HashMap<Integer, Pt> byId` | an array of buckets by hash; `Integer.hashCode` is the value | O(1) average | a big array indexed by id, if ids are small |
| `ArrayList.remove(Object)` in a leaf | scans with `equals`, then shifts the rest left | O(leaf size) = O(4) here | a loop that finds the index and calls `remove(int)` |
| `Collections.sort(List<Integer>)` | calls `list.sort(null)`; `ArrayList` sorts its own backing array in place with TimSort (objects, so a stable merge sort) | O(m log m) for m results | any sort; the lab sorts so answers compare easily |
| `long dx = ax - bx` | the subtraction is done in `int` (safe: coordinates are below 2^20), then widened; `dx * dx` is a `long` multiply | O(1) | `Math.multiplyHigh` or `Math.multiplyExact` to detect overflow |
| `Math.max(lo, Math.min(v, hi))` | clamps v into [lo, hi]: the closest point of a square | O(1) | `Math.clamp(v, lo, hi)` (JDK 21) |

**Why records matter here:** `bruteKnn(...).equals(t.knn(...))` compares two `List<Hit>`; `List.equals` calls `Hit.equals`, which the record provides. With a plain class without `equals`, every comparison would be false.

**Why the queue holds both nodes and points:** a node's `minD2` is a lower bound for every point inside it. When a point is at the front of the queue, every node still waiting has `minD2` at least as large, so nothing unopened can beat it.

## 9. Dry run: 8 points on a 16 × 16 square
> **In one line:** five points split the root; the box, radius and nearest queries skip the squares that can't help; four removals merge it back.
>
> **Picture:** a 16 × 16 board cut once into four 8 × 8 squares.

Points: p0 (1,2), p1 (12,3), p2 (9,9), p3 (3,13), p4 (14,14), p5 (10,2), p6 (11,6), p7 (8,8). `mid = 8`.

**Inserts:**
- p0–p3 fill the root leaf (4 points, no split).
- p4 makes 5, so the root splits. SW = [0,8)×[0,8), SE = [8,16)×[0,8), NW = [0,8)×[8,16), NE = [8,16)×[8,16).
  - p0 (1,2) goes to SW; p1 (12,3) to SE; p2 (9,9) to NE; p3 (3,13) to NW; p4 (14,14) to NE.
- p5 (10,2) and p6 (11,6) go to SE (3 points); p7 (8,8) is **on both split lines** and goes NE because 8 ≥ 8 for both x and y.
- Layout `{[p0] [p1 p5 p6] [p3] [p2 p4 p7]}`: 5 nodes, depth 1.

**Box x 8..15, y 0..7:**

| Node | Square | Overlap test | Result |
|---|---|---|---|
| SW | x 0..7 | box x0 = 8 > 7 | skipped |
| SE | x 8..15, y 0..7 | overlaps | p1, p5, p6 all inside |
| NW | y 8..15 | box y1 = 7 < 8 | skipped |
| NE | y 8..15 | box y1 = 7 < 8 | skipped |

Answer [1, 5, 6].

**Radius 3 around (10,4), r² = 9:**

| Node | Closest point of square | minD2 | Result |
|---|---|---|---|
| SW | (7,4) | 9 + 0 = 9 | 9 ≤ 9: opened; p0 at 81 + 4 = 85: no |
| SE | (10,4) itself | 0 | p1: 4 + 1 = 5 yes; p5: 0 + 4 = 4 yes; p6: 1 + 4 = 5 yes |
| NW | (7,8) | 9 + 16 = 25 | skipped |
| NE | (10,8) | 0 + 16 = 16 | skipped |

Answer [1, 5, 6]. SW shows why the skip test must be `>` and not `>=`: its square is exactly at distance 3, and a point there at (7,4) would have counted.

**3 nearest to (9,7):** the queue as it runs (node entries marked `[ ]`):

| Step | Taken | Added | Answer so far |
|---|---|---|---|
| 1 | root (0) | [SE] 0, [NE] 1 (closest (9,8)), [SW] 4 (closest (7,7)), [NW] 5 (closest (7,8)) | |
| 2 | [SE] 0 | p6 (11,6): 4 + 1 = 5; p1 (12,3): 9 + 16 = 25; p5 (10,2): 1 + 25 = 26 | |
| 3 | [NE] 1 | p7 (8,8): 1 + 1 = 2; p2 (9,9): 0 + 4 = 4; p4 (14,14): 25 + 49 = 74 | |
| 4 | p7 at 2 | | (2, p7) |
| 5 | [SW] at 4 (node before the point p2 at 4) | p0 (1,2): 64 + 25 = 89 | |
| 6 | p2 at 4 | | (4, p2) |
| 7 | [NW] at 5 (node before p6 at 5) | p3 (3,13): 36 + 36 = 72 | |
| 8 | p6 at 5 | | (5, p6): done |

The output matches: `[Hit[d2=2, id=7], Hit[d2=4, id=2], Hit[d2=5, id=6]]`. Note that SE, the square containing the query, gave only the 3rd answer; NE gave the first two. That is planted bug 12's mistake if you stop at the first leaf.

**Removals:**
- p5, p6: SE keeps p1; root count 6, still split.
- p1: SE is empty (`[]`), root count 5 > 4, still split.
- p7: root count 4 ≤ 4, so the root collects its children in order SW, SE, NW, NE: `[p0 p3 p2 p4]`, one leaf again.

## 10. The quadtree against a scan and a fixed grid, measured
> **In one line:** on even data a plain grid wins boxes; on clustered data the grid's crowded cells make small boxes 8–12 times slower, while the tree adapts; for nearest neighbours the tree beats a full scan by several hundred times.
>
> **Picture:** a chessboard of equal squares against a map cut finely downtown and coarsely in the countryside.

```java
import java.util.*;

public class QuadTimed {                                                        // LLD Day 95, timed: a quadtree against brute force and a fixed grid, on uniform and clustered points
    static final int SIZE = 1 << 20, N = 1_000_000, CELL = 1 << 10;
    static int[][] points(boolean clustered, Random r) {
        int[][] p = new int[N][2]; int[][] centres = {{200_000, 300_000}, {700_000, 650_000}, {500_000, 900_000}, {850_000, 150_000}, {300_000, 750_000}};
        for (int i = 0; i < N; i++) {
            if (!clustered) { p[i][0] = r.nextInt(SIZE); p[i][1] = r.nextInt(SIZE); continue; }
            int[] c = centres[r.nextInt(centres.length)];
            p[i][0] = Math.min(SIZE - 1, Math.max(0, c[0] + (int) (r.nextGaussian() * 3_000))); p[i][1] = Math.min(SIZE - 1, Math.max(0, c[1] + (int) (r.nextGaussian() * 3_000)));
        }
        return p;
    }
    static List<QuadLab.Hit> scanKnn(int[][] p, int x, int y, int k) {          // brute force: one pass, a max-heap of the best k by (distance, id)
        Comparator<QuadLab.Hit> c = Comparator.comparingLong(QuadLab.Hit::d2).thenComparingInt(QuadLab.Hit::id);
        PriorityQueue<QuadLab.Hit> best = new PriorityQueue<>(c.reversed());
        for (int i = 0; i < p.length; i++) { long dx = p[i][0] - x, dy = p[i][1] - y; QuadLab.Hit h = new QuadLab.Hit(dx * dx + dy * dy, i); if (best.size() < k) best.add(h); else if (c.compare(h, best.peek()) < 0) { best.poll(); best.add(h); } }
        List<QuadLab.Hit> out = new ArrayList<>(best); out.sort(c); return out;
    }
    public static void main(String[] a) {
        for (boolean clustered : new boolean[]{false, true}) {
            Random r = new Random(clustered ? 952 : 951); int[][] p = points(clustered, r);
            System.out.println("== " + (clustered ? "Clustered: 5 cities, Gaussian spread 3,000" : "Uniform") + ": 1,000,000 points on a 1,048,576 square ==");
            long t0 = System.nanoTime(); QuadLab.QuadTree t = new QuadLab.QuadTree(SIZE); for (int i = 0; i < N; i++) t.insert(i, p[i][0], p[i][1]); double build = (System.nanoTime() - t0) / 1e6;
            @SuppressWarnings("unchecked") List<Integer>[] grid = new List[(SIZE / CELL) * (SIZE / CELL)]; t0 = System.nanoTime();
            for (int i = 0; i < N; i++) { int g = (p[i][1] / CELL) * (SIZE / CELL) + p[i][0] / CELL; if (grid[g] == null) grid[g] = new ArrayList<>(); grid[g].add(i); }
            double gbuild = (System.nanoTime() - t0) / 1e6; int maxCell = 0; for (List<Integer> c : grid) if (c != null) maxCell = Math.max(maxCell, c.size());
            System.out.printf("  build: quadtree %.0f ms (depth %d, %,d nodes) | grid of 1,024-wide cells %.0f ms (fullest cell %,d points)%n", build, t.depth(), t.nodes(), gbuild, maxCell);
            // queries centred on random points of the data, so clustered queries land where the points are
            int Q = 20_000; int[][] q = new int[Q][]; for (int i = 0; i < Q; i++) q[i] = p[r.nextInt(N)];
            for (int half : new int[]{50, 500}) {
                long found = 0; t0 = System.nanoTime();
                for (int[] c : q) found += t.range(c[0] - half, c[1] - half, c[0] + half, c[1] + half).size();
                double rq = (System.nanoTime() - t0) / 1e3 / Q; long gfound = 0; t0 = System.nanoTime();
                for (int[] c : q) {
                    int x0 = c[0] - half, y0 = c[1] - half, x1 = c[0] + half, y1 = c[1] + half; List<Integer> out = new ArrayList<>();
                    for (int gy = Math.max(0, y0) / CELL; gy <= Math.min(SIZE - 1, y1) / CELL; gy++) for (int gx = Math.max(0, x0) / CELL; gx <= Math.min(SIZE - 1, x1) / CELL; gx++) {
                        List<Integer> cell = grid[gy * (SIZE / CELL) + gx]; if (cell == null) continue;
                        for (int id : cell) if (p[id][0] >= x0 && p[id][0] <= x1 && p[id][1] >= y0 && p[id][1] <= y1) out.add(id);
                    }
                    Collections.sort(out); gfound += out.size();                     // sorted by id, like the tree's answer
                }
                double gq = (System.nanoTime() - t0) / 1e3 / Q;
                if (found != gfound) throw new AssertionError("grid and tree disagree");
                System.out.printf("  %,d x %,d box: quadtree %.1f us, grid %.1f us per query (%,.1f points found on average)%n", 2 * half + 1, 2 * half + 1, rq, gq, found / (double) Q);
            }
            long kd = 0; t0 = System.nanoTime(); for (int[] c : q) kd += t.knn(c[0] + 1, c[1] + 1, 10).get(9).d2(); double kq = (System.nanoTime() - t0) / 1e3 / Q;
            int B = 50; t0 = System.nanoTime();
            for (int i = 0; i < B; i++) { int[] c = q[i]; if (!scanKnn(p, c[0] + 1, c[1] + 1, 10).equals(t.knn(c[0] + 1, c[1] + 1, 10))) throw new AssertionError("knn differs"); }
            double bq = (System.nanoTime() - t0) / 1e3 / B;
            System.out.printf("  10 nearest: quadtree %.1f us per query | a scan of all 1,000,000 keeping the best 10 %,.0f us (50 queries, same answers)%n", kq, bq);
        }
    }
}
```

Real output (JDK 21):

```text
== Uniform: 1,000,000 points on a 1,048,576 square ==
  build: quadtree 744 ms (depth 12, 714,217 nodes) | grid of 1,024-wide cells 127 ms (fullest cell 9 points)
  101 x 101 box: quadtree 2.1 us, grid 1.1 us per query (1.0 points found on average)
  1,001 x 1,001 box: quadtree 2.2 us, grid 1.4 us per query (1.9 points found on average)
  10 nearest: quadtree 14.2 us per query | a scan of all 1,000,000 keeping the best 10 10,428 us (50 queries, same answers)
== Clustered: 5 cities, Gaussian spread 3,000: 1,000,000 points on a 1,048,576 square ==
  build: quadtree 747 ms (depth 18, 715,949 nodes) | grid of 1,024-wide cells 80 ms (fullest cell 3,683 points)
  101 x 101 box: quadtree 6.5 us, grid 70.9 us per query (18.9 points found on average)
  1,001 x 1,001 box: quadtree 327.2 us, grid 238.3 us per query (1,751.4 points found on average)
  10 nearest: quadtree 10.3 us per query | a scan of all 1,000,000 keeping the best 10 5,580 us (50 queries, same answers)
```

**Reading it (ranges over 7 runs):**
- **Building** 1,000,000 points: the tree took 744–1,016 ms (uniform) and 704–970 ms (clustered); the grid 127–152 ms and 51–92 ms. The grid just appends to a list; the tree walks 12–18 levels and splits.
- **Node count:** 714,217 nodes for 1,000,000 uniform points means (714,217 − 1) / 4 = 178,554 inner nodes and 535,663 leaves, 1.87 points per leaf on average; many leaves are empty or half full. This is the memory cost of a point quadtree; a bigger capacity (16 or 32) means far fewer nodes.
- **Uniform data, 101 × 101 box:** tree 2.1–2.4 µs, grid 1.1–1.3 µs (1.0 point found on average: the boxes are centred on data points, so mostly just that point). With 1 point per cell on average the grid touches one or two cells; the tree walks about 12 levels.
- **Clustered data, 101 × 101 box:** tree 6.1–9.4 µs, grid 62.7–80.6 µs, 18.9 points found. The grid scans whole cells of up to 3,683 points to find 19; the tree's leaves downtown are tiny.
- **1,001 × 1,001 boxes:** about the size of a grid cell. Uniform: tree 2.2–3.3 µs, grid 1.2–1.8 µs. Clustered (1,751 points found): tree 320–370 µs, grid 210–243 µs; both spend most of their time collecting and sorting the answer, and the grid's flat lists are cheaper to walk than many small leaves.
- **10 nearest:** tree 14.0–18.2 µs (uniform) and 9.9–15.7 µs (clustered) against 10,428–16,145 µs and 5,454–6,176 µs for one scan of all points with a 10-element heap. (The scan's time also includes one tree kNN per query for the comparison, which is tiny.)
- **What the numbers don't say:** these are single-threaded, warm-JIT averages over 20,000 queries centred on data points; a real service adds network and filters. A grid with smaller cells would do better downtown and waste memory in the countryside, which is exactly the trade-off the quadtree removes.

## 11. Extensibility: likely follow-ups
> **In one line:** bigger leaves, other shapes, the round Earth, moving drivers, many threads, and many machines.
>
> **Picture:** the same map room, busier.

1. **Bigger capacity:** CAP 16–64 cuts the node count by about the same factor and makes leaves cache-friendly arrays; queries test a few more points each.
2. **Moving points (drivers every 4 seconds):** if the new position is still inside the same leaf's square, update in place (only that case is safe; planted bug 7 shows the general case isn't). Otherwise remove and insert. Many systems instead rebuild a fresh index every few seconds and swap it in, because reads vastly outnumber the need for exact freshness.
3. **The round Earth:** latitude/longitude aren't a flat square; distance needs the haversine formula, and a degree of longitude shrinks towards the poles. Common fixes: project to a local flat grid per city, or use cells designed for spheres (S2 by Google, H3 hexagons by Uber).
4. **Geohash instead of a tree:** store each point under its geohash string in a sorted map or a database index; a box becomes a few prefix range scans. Easy to shard and store, but a fixed grid underneath, so neighbours across a cell edge need the 8 neighbouring cells checked. Redis `GEOSEARCH` works this way on a sorted set.
5. **Shapes (delivery zones, parks):** an R-tree or a region quadtree that stores each shape in the smallest node that contains it.
6. **Many threads:** one read-write lock per tree (simple); or partition the map into regions each with its own tree and lock; or copy-on-write snapshots swapped atomically (readers never block).
7. **Many machines:** shard by region (a city per shard); queries near a shard border ask both shards. Hot cities need several replicas.
8. **Filters:** "available drivers with a child seat" means either filtering kNN results and asking for more, or keeping one tree per filter value.

## 12. Common mistakes
> **In one line:** edges, overflow, stopping too early, and forgetting to shrink.
>
> **Picture:** the classic ways to lose a pin.

- Closed squares on both sides, so a point on the split line belongs to two children or none (decision 1).
- No minimum cell size: identical points split forever (decision 3).
- `int` squared distances on a big map (decision 9).
- Taking the first leaf's points as the nearest (decision 12).
- Using `Math.sqrt` in comparisons: slower and adds rounding; compare squared values.
- Moving a point by editing it in place across a square boundary (decision 7).
- Never merging: a tree that once held a busy event keeps its tiny squares forever (decision 6).
- Recursion with no depth bound: fine here (depth ≤ 20), but a quadtree over doubles with no minimum size can recurse until stack overflow.
- Searching the whole tree for a point to remove, instead of walking down by its known coordinates via the id map.

## 13. Every-corner checklist
> **In one line:** the cases tests and interviewers love.
>
> **Picture:** the corners and seams of the map.

- [ ] Empty tree: queries return empty lists; kNN with k larger than the tree returns all points.
- [ ] Exactly 4 points: no split; the 5th splits.
- [ ] A point exactly on a split line, and exactly on the centre of a square (p7 in section 9).
- [ ] Points at the map's edges: x = 0 and x = size − 1 are on the map; x = size is not (insert returns false).
- [ ] Many points at the same place.
- [ ] A box query whose edge is exactly a split line (test 8) or a point (test 7).
- [ ] A point at exactly distance r (test 9).
- [ ] kNN ties (test 10) and far distances (test 11).
- [ ] Remove until merge; remove everything; insert again after.
- [ ] Move within a leaf, across a split line, and to the same position.
- [ ] Duplicate id on insert; unknown id on remove or move.

## 14. Interview questions with answers
> **In one line:** the questions that come up, with short, honest answers.
>
> **Picture:** the whiteboard.

1. **Quadtree or fixed grid?** Grid when density is even and known (simple, fast, one array lookup); quadtree when density varies a lot (cities against countryside), because it adapts cell size to the data. Section 10: grid about 2× faster on uniform boxes, tree 8–12× faster on small boxes in dense clusters.
2. **Time for insert and query?** Insert and remove O(depth); depth ≤ log2(map size / minimum cell), 20 here. A box query is O(depth + overlapping nodes + answer size). kNN is typically O(log n + k) on spread-out data, but O(n) in the worst case (all points at the same distance).
3. **Why best-first for kNN and not "find the leaf, then look around"?** The leaf containing the query can be nearly empty or have its nearest point far away while a neighbour square has closer ones (section 9: the query's own square gave only the 3rd answer). Best-first with `minD2` lower bounds is exact and stops as soon as k points come out.
4. **How do you handle points on a boundary?** Half-open squares: each point belongs to exactly one child. Queries use inclusive edges, and the overlap test has to match.
5. **What if a million points share one location?** A minimum cell size stops splitting; that leaf just holds a long list. Alternatively store a count per location.
6. **How would you store this in a database?** Geohash or S2/H3 cell ids in a normal B-tree index; a box becomes a few range scans on cell ids. Or use PostGIS (R-tree via GiST) for shapes.
7. **Drivers send positions every few seconds; how do you keep up?** In-place updates when they stay in their leaf, remove + insert otherwise; partition by city; or rebuild snapshots every few seconds and swap them atomically.
8. **How do you make it thread-safe?** A `ReentrantReadWriteLock` around the tree is the simple answer; for heavy writes, one tree per region with its own lock, or immutable snapshots.
9. **Quadtree against k-d tree?** A k-d tree splits on one axis at a time at the median of the data, so it's balanced for a static set and works in any number of dimensions; a quadtree splits space into fixed halves, so updates are local and simple. For moving points in 2D, quadtrees or grids are more common.
10. **How do you test it?** Compare every answer against a full scan on random data (both uniform and clustered, both small and big maps), and check the structure's rules after every operation; plant bugs to prove the checks can fail.

## 15. Scenario-based questions
> **In one line:** what you'd do when the real system misbehaves.
>
> **Picture:** the pager going off.

1. **"Nearby restaurants is fast in the suburbs and slow downtown."** A fixed grid with crowded downtown cells (section 10: 3,683 points in one cell). Move to a quadtree or smaller cells only where dense; or cap results and search outward in rings.
2. **"Sometimes the nearest driver shown isn't the nearest."** Check for stopping at the first leaf (decision 12), for `int` overflow (decision 9), and for stale positions after moves (decision 7).
3. **"Memory keeps growing even though the number of drivers is flat."** Missing merges: every rush hour splits squares that never come back (decision 6). Add merging or rebuild periodically.
4. **"A stadium event put 50,000 users at one point and the service crashed."** Unbounded splitting or recursion (decision 3). Add a minimum cell size.
5. **"Results flicker between two drivers at the same distance."** No tie-break by id (decision 11).
6. **"Queries near the border between two city shards miss drivers."** Ask every shard whose region is within the search radius, then merge the answers.

## 16. Quick revision
> **In one line:** split at 5, merge at 4, half-open squares, `long` squared distances, skip what can't help, and points are final only when they leave the queue.
>
> **Picture:** the map cut finely where it's busy.

- A point-region quadtree cuts a square into SW, SE, NW, NE when a leaf exceeds 4 points; `east = x >= mid`, `north = y >= mid`.
- Never split a 1 × 1 square; merge any inner node with 4 or fewer points; move = remove + insert.
- Box: skip a node if it doesn't overlap (inclusive edges). Radius: skip if `minD2 > r²`. kNN: best-first priority queue; nodes before points on ties; ties by id.
- Keep a count per node and an id map for O(depth) removal.
- Measured: uniform data, the grid is about 2× faster for boxes; clustered data, the tree is 8–12× faster for small boxes; kNN 14.0–18.2 µs against 10,428–16,145 µs for a full scan.
- Alternatives: fixed grid, geohash, S2, H3, k-d tree, R-tree.
