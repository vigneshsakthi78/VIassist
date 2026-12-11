# Day 33: Union-Find (Disjoint Set Union) and Kruskal's Minimum Spanning Tree

## 1. Simple explanation
> **In one line:** union-find keeps track of which items are in the same group, and merges groups in almost O(1).
>
> **Picture:** friendship circles at a party: each circle has one "leader", and to check whether two people are in the same circle, compare their leaders.

**Union-Find** (also called **DSU**, disjoint set union) keeps track of **groups**. It answers one question very fast: "are these two things in the same group?" And it does one change very fast: "merge these two groups".

**Child-level picture: playground teams with captains.** Every child belongs to one team, and every team has one captain. To check if Asha and Ben are on the same team, each of them points to the child they joined through, who points to someone else, and so on, until you reach somebody who points at themselves: the captain. Same captain → same team. To merge two teams, the captain of one team simply agrees to follow the other captain. Nobody else has to move.

```
Start: everyone is their own captain      After union(0,1), union(1,2), union(3,4):
  0   1   2   3   4   5                         0        3      5
                                               / \       |
                                              1   2      4
                                       find(2) = 0, find(4) = 3: different teams
```
Two tricks keep the "pointing chains" short:
- **Union by size:** when two teams merge, the **smaller** team's captain follows the bigger one's, so chains grow slowly.
- **Path compression:** after you walk up a chain to find the captain, you tell everyone on the way to point **directly** at the captain. Next time it's one step.

Where you meet it at work:
- **Network connectivity:** are server A and server B connected through some chain of links? How many separate clusters are there?
- **Duplicate detection / entity resolution:** "these two accounts share an email, these two share a phone number": merge, and count real customers.
- **Kruskal's minimum spanning tree:** the cheapest set of cables that connects every data centre.
- **Image processing:** labelling connected regions of pixels.
- **Compilers and type checkers:** unification of type variables.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Disjoint sets** | Groups that don't share any member: every element is in exactly one group |
| **Root / representative / leader** | The one element that names a group (its parent is itself) |
| **`find(x)`** | Returns the root of x's group |
| **`union(a, b)`** | Merges the groups of a and b (does nothing if they're already one group) |
| **Union by size / by rank** | Attach the smaller (or shallower) tree under the bigger one |
| **Path compression** | During `find`, point every visited node straight at the root |
| **Path halving** | A one-pass variant: point every node at its grandparent while climbing |
| **α(n)** | The inverse Ackermann function: grows so slowly it's ≤ 4 for any n you'll ever see |
| **Spanning tree** | A subset of n − 1 edges that connects all n vertices with no cycle |
| **Minimum spanning tree (MST)** | The spanning tree with the smallest total weight |
| **Root (representative)** | The element whose parent is itself; it names the group (example: `parent[r] == r`) |

## 2a. More new words, in plain language
> **In one line:** every other word this note uses, explained as if to a ten-year-old, with a tiny example.
>
> **Picture:** sticky notes on the fridge: one word and one short meaning on each.

| Word | Plain meaning | Tiny example |
|---|---|---|
| **Group (set, component)** | Items that are connected to each other, directly or through others | servers 0, 1, 2 after links 0-1 and 1-2 |
| **Parent** | The item this item points to, one step closer to the leader | `parent[3] = 2` |
| **Chain** | A long line of items, each pointing to the next | 0 → 1 → 2 → 3 → 4 |
| **Depth** | How many steps from an item up to its root | in 0 → 1 → 2 (root), item 0 has depth 2 |
| **Link** | Make one root point at another root, so two groups become one | `parent[rb] = ra` |
| **Redundant edge** | A connection between two items that were already in one group: it closes a cycle | link 2-0 after 0-1 and 1-2 |
| **Cycle** | A path that comes back to where it started | 0-1, 1-2, 2-0 |
| **Greedy** | Always take the choice that looks best right now | Kruskal takes the cheapest cable first |
| **Cut property** | The cheapest edge between two parts of a graph is always safe to take into an MST | cable 0-2 (cost 1) in section 5 |
| **Spanning forest** | What Kruskal gives on a graph that is not connected: one tree per group | two islands, two trees |
| **Amortised** | Averaged over many operations; one can be slow if it makes later ones fast | the first `find` on a chain |
| **Comparator** | A small function that says which of two items comes first | `(x, y) -> Integer.compare(x[2], y[2])` |
| **Stable sort** | Items that compare equal keep the order they had | two cables of cost 5 stay in input order |
| **Overflow** | A number goes past the largest `int` and wraps to a negative | `Integer.MAX_VALUE + 1` = −2,147,483,648 |
| **Packing** | Storing two small numbers inside one bigger number | weight `<< 20` plus the edge index |
| **Offline** | All the questions are known before you start, so you may answer them in any order | process removals backwards |

## 3. A complete DSU: find, union, connected, group count
> **In one line:** `find` follows parents to the root (and shortens the path); `union` hangs the smaller root under the larger one.
>
> **Picture:** every employee points to their manager; to find the CEO, follow the chain, then tell everyone on the way "the CEO is X".

```java
public class DSU {  // the whole program: DSU
    int[] parent;                                  // parent[x] = x's parent; a root is its own parent
    int[] size;                                    // size[r] = members in the group whose root is r
    int groups;                                    // how many separate groups there are

    DSU(int n) {  // build n separate groups
        parent = new int[n];  // one parent slot per element
        size = new int[n];  // one size slot per element
        groups = n;                                // at first everyone is alone
        for (int i = 0; i < n; i++) { parent[i] = i; size[i] = 1; }  // everyone is their own root, in a group of 1
    }

    int find(int x) {                              // the leader (root) of x's group
        int root = x;  // start climbing at x
        while (parent[root] != root) root = parent[root]; // 1st pass: climb to the root
        while (parent[x] != root) {                // 2nd pass: path compression
            int next = parent[x];                  // remember where we were going
            parent[x] = root;                      // point straight at the root
            x = next;  // move on up the old path
        }
        return root;  // the result
    }

    boolean union(int a, int b) {                  // merge the groups; false if already together
        int ra = find(a), rb = find(b);  // the two roots
        if (ra == rb) return false;                // same leader: this link adds nothing (it closes a cycle)
        if (size[ra] < size[rb]) { int t = ra; ra = rb; rb = t; } // ra = the bigger group
        parent[rb] = ra;                           // union by size: the small tree goes under the big one
        size[ra] += size[rb];  // the big root now counts both groups
        groups--;                                  // two groups became one
        return true;  // it worked
    }

    boolean connected(int a, int b) { return find(a) == find(b); }  // same root = same group

    public static void main(String[] args) {  // the program starts here
        DSU d = new DSU(6);                        // servers 0..5, no links yet
        int[][] links = {{0, 1}, {1, 2}, {3, 4}, {2, 0}};  // four links; the last closes a cycle
        for (int[] l : links)  // try every link in order
            System.out.println("link " + l[0] + "-" + l[1] + (d.union(l[0], l[1]) ? " merged" : " redundant"));  // union says whether it merged
        System.out.println("groups = " + d.groups);                       // {0,1,2} {3,4} {5}
        System.out.println(d.connected(0, 2) + " " + d.connected(2, 3)); // true false
        System.out.println("size of 1's group = " + d.size[d.find(1)]);  // read size at the root, never at 1 itself
    }
}
```
Output (run on JDK 21):
```
link 0-1 merged
link 1-2 merged
link 3-4 merged
link 2-0 redundant
groups = 3
true false
size of 1's group = 3
```
- `union` returning `false` is the **cycle detector**: in an undirected graph, an edge whose two ends already share a root closes a cycle (the "redundant connection").
- `groups` counts connected components with no BFS at all.
- `size[root]` gives the size of a group. It is only correct at roots: `size[x]` for a non-root is stale.

**Dry run: 5 elements. union(0, 1), union(2, 3), union(1, 3), then find(3) and connected(0, 4)** (on a size tie, the second root goes under the first)

| Step | Operation | Roots found | parent[0..4] | size of the root | Groups |
|---|---|---|---|---|---|
| start | | | 0 1 2 3 4 | all 1 | 5 |
| 1 | union(0, 1) | 0, 1 | 0 **0** 2 3 4 | size[0] = 2 | 4 |
| 2 | union(2, 3) | 2, 3 | 0 0 2 **2** 4 | size[2] = 2 | 3 |
| 3 | union(1, 3) | find(1) = 0, find(3) = 2 | 0 0 **0** 2 4 | size[0] = 4 | 2 |
| 4 | find(3) | 3 → 2 → 0 | 0 0 0 **0** 4 (compressed) | | 2 |
| 5 | connected(0, 4) | 0 vs 4 | | | **false** |

## 4. Why both tricks matter (measured)
> **In one line:** path compression plus union by size keeps the trees almost flat; either one alone can still be slow.
>
> **Picture:** a company that both keeps reporting chains short and merges small teams into big ones, never the other way round.

Measured on JDK 21 (a separate timing program, not shown): "hops" = parent steps taken inside `find`.

**Worst case: a chain.** Unions (0,1), (1,2), … with the naive rule `parent[root(a)] = root(b)` build a chain of 20,000 nodes. Then `find(0)` is called 20,000 times:

| Version | Depth after the unions | Hops for 20,000 × `find(0)` | Time |
|---------|------------------------|-----------------------------|------|
| Naive (no tricks) | 19,999 | 399,980,000 | 700 ms |
| Path compression only | 19,999 | 39,998 (the first `find` flattens the chain) | 1 ms |
| Union by size + compression | 1 | 0 | 0 ms |

**Random work:** n unions of random pairs, then n random finds.

| Version | n = 10⁵: hops per find | max depth | time | n = 10⁶: hops per find | max depth | time |
|---------|------------------|-----------|------|------------------|-----------|------|
| Naive | 2,578 | 10,206 | 3,501 ms | (not run: too slow) | | |
| Union by size only | 1.20 | 7 | 4 ms | 1.23 | 9 | 64 ms |
| Path compression only | 1.73 | 5 | 4 ms | 1.92 | 5 | 94 ms |
| Both | 0.78 | 3 | 3 ms | 0.79 | 4 | 56 ms |

What this shows:
- Without any trick, random unions still built trees 10,000 deep: **3.5 seconds** for only 10⁵ operations.
- Either trick alone already fixes it; both together are best. Union by size guarantees depth ≤ log₂ n (17 for 10⁵, 20 for 10⁶), and the measured depth was far smaller.

**Recursive `find` and the stack.** The short recursive version `return parent[x] == x ? x : (parent[x] = find(parent[x]));` is fine **with** union by size (depth ≤ log n). But on a chain built without union by size it recursed once per node: measured **OK for 10,000** nodes and **`StackOverflowError` for 100,000** with the default stack. That's why the code above uses two loops.

## 5. Kruskal's minimum spanning tree
> **In one line:** sort the edges by weight and take each edge that joins two different groups, until n − 1 edges are taken.
>
> **Picture:** building roads between villages, cheapest first, and skipping any road between villages that are already connected.

**Idea:** sort the edges by weight. Take each edge in order **if it connects two different groups** (otherwise it would close a cycle). Stop after n − 1 edges.

**Why greedy works here (Day 30 thinking):** the cheapest edge that crosses between any two groups is always safe to take (the "cut property"): any spanning tree that doesn't use it can swap it in without getting more expensive.

```java
import java.util.Arrays;                           // sort

public class Kruskal {  // the whole program: Kruskal
    static int[] parent;  // shared by the helper methods: parent

    static int find(int x) {                       // iterative find with path halving
        while (parent[x] != x) {  // climb until a root
            parent[x] = parent[parent[x]];         // skip a level: point to the grandparent
            x = parent[x];  // go up one level
        }
        return x;  // the result
    }

    public static void main(String[] args) {  // the program starts here
        int n = 5;                                 // data centres 0..4
        int[][] edges = {                          // {u, v, cost of a cable}
            {0, 1, 4}, {0, 2, 1}, {1, 2, 2}, {1, 3, 5}, {2, 3, 8}, {3, 4, 3}, {2, 4, 9}  // seven possible cables
        };
        Arrays.sort(edges, (x, y) -> Integer.compare(x[2], y[2])); // cheapest cable first
        parent = new int[n];  // one parent slot per element
        for (int i = 0; i < n; i++) parent[i] = i;  // everyone starts as their own root
        long total = 0;  // running total
        int used = 0;  // edges taken so far
        StringBuilder sb = new StringBuilder();  // collect the output, print once
        for (int[] e : edges) {  // cheapest cable first
            int ru = find(e[0]), rv = find(e[1]);  // roots of both ends
            if (ru == rv) continue;                // both ends already connected: this cable would make a cycle
            parent[ru] = rv;                       // join the two groups
            total += e[2];  // pay for this cable
            sb.append(e[0]).append('-').append(e[1]).append('(').append(e[2]).append(") ");  // remember the cable as u-v(cost)
            if (++used == n - 1) break;            // a spanning tree has exactly n - 1 edges
        }
        System.out.println(used == n - 1 ? "MST cost " + total + ": " + sb.toString().trim() : "not connected");  // n - 1 cables means everything is connected
    }
}
```
Output (run on JDK 21):
```
MST cost 11: 0-2(1) 1-2(2) 3-4(3) 1-3(5)
```
- `0-1(4)` was skipped: by then 0 and 1 were already connected through 2.
- If fewer than n − 1 edges were taken, the graph isn't connected: there is no spanning tree (a **spanning forest** instead).

**Speed (measured, 10⁵ vertices, 10⁶ edges, three runs):** sorting dominates. `int[][]` with a comparator took 337–567 ms to sort and 21–76 ms for all the unions. Packing each edge as one `long` (`weight << 20 | edgeIndex`) and sorting the `long[]` took 84–139 ms, the same MST cost, about 3–4× faster. The first run of each is slower because of JIT warm-up.

**Kruskal or Prim?** Both are O(E log E) here. Kruskal: simple when you already have an edge list, and it works on disconnected graphs. Prim (Day 27's Dijkstra with "edge weight" instead of "distance"): better for dense graphs given as adjacency lists or matrices.

## 6. More things DSU does
> **In one line:** counting components, detecting cycles in undirected graphs, and grouping equal items (accounts, equations).
>
> **Picture:** the same leader trick used for different party games.

- **Counting islands while land is added** (LeetCode 305): each new land cell is a new group; union it with land neighbours; count = `groups` minus water cells. BFS would redo the whole grid each time.
- **Accounts merge / duplicates:** map each email to an id (`HashMap<String, Integer>`), union all emails of one account, then group by root.
- **Offline "is it connected after these links?"**: process links in time order and answer queries in between.
- **Equations like `a == b`, `b != c`** (LeetCode 990): first union all `==`, then check that no `!=` has both sides in one group.
- **Weighted DSU** (each node stores its offset from its parent) answers "how much heavier is a than b": a later extension.
- DSU **cannot split** a group. If links are removed, process the operations backwards (adding instead of removing), or use another structure.

## 7. How it works inside
> **In one line:** two int arrays (`parent`, `size`), iterative find, and the inverse-Ackermann bound.
>
> **Picture:** the attendance register behind the party.

**`int[] parent` instead of objects:** two `int` arrays of n entries are 8n bytes (8 MB for 10⁶), with no object headers and with neighbours close in memory. A `Map<Integer, Integer>` would box every key and value (about 16 bytes each plus a 32-byte entry).

**`for (int i = 0; i < n; i++) parent[i] = i;`:** a plain loop is the clearest way. `Arrays.setAll(parent, i -> i)` does the same through a lambda (an `IntUnaryOperator` call per element; the JIT usually inlines it). `Arrays.fill` can't do it: it writes one value everywhere.

**`Arrays.sort(edges, (x, y) -> Integer.compare(x[2], y[2]))`:** an `int[][]` is an array of references to row objects, so this is TimSort on objects (stable, O(E log E)), calling the lambda for every comparison and following a pointer to each row. `Integer.compare(a, b)` returns −1, 0 or 1 without overflow. **Never** write `x[2] - y[2]`: with large or negative weights the subtraction overflows and the sort order breaks (`Integer.MAX_VALUE - (-1)` is negative).

**`Arrays.sort(long[])`:** dual-pivot quicksort on primitives: no comparator calls, no pointers, cache-friendly. That's why the packed-`long` version was 3–4× faster. Packing works only while the parts fit: weight < 2⁴³ and index < 2²⁰ here.

**Recursion depth:** each Java call uses a stack frame; the default thread stack (1 MB on 64-bit Linux, set by `-Xss`) holds tens of thousands of small frames, not millions. Measured above: a 100,000-deep recursive `find` overflowed. `new Thread(null, task, "big", 1 << 28)` can give one thread a bigger stack, but iterative code is the real fix.

**`HashMap<String, Integer>` for names → ids:** `map.putIfAbsent(name, map.size())` or `computeIfAbsent(name, k -> map.size())` gives each new name the next id. The string's hash is computed once and cached inside the `String` object (`hash` field), so repeated lookups of the same `String` object don't rehash it.

**The same ideas as simple code** (compiled and run on JDK 21; this is how they behave, not the JDK's exact source):
```java
import java.util.Arrays;                          // for printing
import java.util.function.IntUnaryOperator;       // the "int → int" lambda type

public class Day33Inside {  // the whole program: Day33Inside
    // What Arrays.setAll(a, f) does: call f(i) for every index and store the answer
    static void mySetAll(int[] a, IntUnaryOperator f) {  // helper mySetAll(int[] a, IntUnaryOperator f)
        for (int i = 0; i < a.length; i++) a[i] = f.applyAsInt(i); // one call per index: O(n)
    }

    // What Integer.compare(a, b) does: no subtraction, so it can't overflow
    static int myCompare(int a, int b) {  // helper myCompare(int a, int b)
        return (a < b) ? -1 : ((a == b) ? 0 : 1); // O(1)
    }

    // What HashMap.computeIfAbsent(name, k -> map.size()) achieves for name → id, written with two arrays
    static String[] names = new String[8];        // id → name (pretend table)
    static int size = 0;                          // how many names have an id
    static int idOf(String name) {  // helper idOf(String name)
        for (int i = 0; i < size; i++)            // a real HashMap jumps to one bucket in O(1) on average;
            if (names[i].equals(name)) return i;  // this linear scan (O(n)) just shows the behaviour
        names[size] = name;                       // a new name gets the next free id...
        return size++;                            // ...which is the current size
    }

    public static void main(String[] args) {  // the program starts here
        int[] parent = new int[5];                // DSU parents
        mySetAll(parent, i -> i);                 // everyone is their own leader
        System.out.println(Arrays.toString(parent)); // [0, 1, 2, 3, 4]
        System.out.println(myCompare(Integer.MAX_VALUE, -1)); // 1 (correct)
        System.out.println(Integer.MAX_VALUE - (-1));          // -2147483648: why "a - b" comparators break
        System.out.println(idOf("api") + " " + idOf("db") + " " + idOf("api")); // 0 1 0
    }
}
```
**Output:**
```
[0, 1, 2, 3, 4]
1
-2147483648
0 1 0
```
| Built-in | Simple version above | Time | Extra space |
|---|---|---|---|
| `Arrays.setAll(a, f)` | `mySetAll` | O(n) | O(1) |
| `Integer.compare(a, b)` | `myCompare` | O(1) | O(1) |
| `map.computeIfAbsent(name, k -> map.size())` | `idOf` (behaviour only) | O(1) average in a real `HashMap`; O(n) in the scan above | O(1) per new name |

## 8. Complexity summary (n elements, m operations, E edges)
> **In one line:** how much time and memory each union-find operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Naive | Union by size only | Size + path compression |
|-----------|-------|--------------------|-------------------------|
| `find` / `union` | O(n) worst case | O(log n) | O(α(n)) amortised, effectively constant |
| m operations | O(m · n) | O(m log n) | O(m · α(n)) |
| Space | O(n) | O(n) | O(n) |

| Algorithm | Time | Space |
|-----------|------|-------|
| Kruskal | O(E log E) for the sort + O(E · α(V)) for the unions | O(V + E) |
| Counting components with DSU | O(V + E · α(V)) | O(V) |

**Amortised** means "averaged over a long sequence": one `find` may walk a long path, but it flattens that path, so later finds are cheap.

## 9. Common mistakes
> **In one line:** the bugs people really make with union-find, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Comparing `parent[a] == parent[b]`** instead of `find(a) == find(b)`. Parents are not roots: two nodes can have different parents and the same root.
2. **Linking non-roots:** `parent[a] = b` instead of `parent[find(a)] = find(b)`. It moves only a (and whatever hangs below it) and leaves the rest of a's group behind, so the two groups are not really merged.
3. **Reading `size[x]` for a non-root.** Only `size[find(x)]` is correct.
4. **Forgetting `if (ra == rb) return false;`**: the group count drops twice and sizes double-count.
5. **Recursive `find` without union by size** on adversarial input: `StackOverflowError` (measured at 100,000).
6. **Comparator by subtraction** (`x[2] - y[2]`) with big weights: wrong order, wrong MST.
7. **Not checking that Kruskal took n − 1 edges**: on a disconnected graph you print a "tree" that doesn't span.
8. **Expecting DSU to undo a union.** It can't. Reverse the timeline or use a different structure.

### Every-corner checklist (run through it before you say "done")
- **Self-union and repeats:** `union(a, a)`, or a union of two already-joined items, must return `false` and leave the count and sizes alone.
- **n = 1 and 0 edges:** one group per element. Kruskal on one vertex returns weight 0 with 0 edges.
- **Disconnected graphs:** Kruskal ends with fewer than n − 1 edges, so report "no spanning tree" (or a minimum spanning forest, if asked).
- **Equal weights:** several MSTs can exist with the same total weight. Don't promise a specific edge set unless the tie rule is given.
- **Labels that aren't 0..n−1** (strings, emails, big ids): map them to indexes with a `HashMap` first, or use a map-based DSU.
- **Negative weights** are fine for Kruskal (it only sorts). Overflow in the total weight needs `long`.
- **Recursion:** a recursive `find` can overflow on a 10⁵-long chain before compression kicks in. Write it as a loop, or keep union by size.
- **Directed graphs:** DSU detects cycles only in **undirected** graphs. For directed cycles, use colours (Day 25) or Kahn's (Day 26).

### More corners (checked in the runnable sections below)
- **Link roots, not items:** `parent[a] = b` leaves part of a's group behind (11b, trace 2).
- **Parents are not roots:** two items in one group can have different parents (11b, trace 3).
- **Stale sizes:** `size[x]` is wrong for a non-root (11b, trace 4).
- **The same-root check:** without it, a cycle edge sends the group count to 0 and doubles the size (11b, trace 5).
- **Depth bound:** with union by size, depth never passes log₂ n even in the worst merge order (11b, trace 6).
- **Overflowing comparators** change the MST, not only the order (11b, trace 8).
- **Packed `long` limits:** a weight of 2⁴³ or more turns the packed value negative (11c).
- **`trim()` and Unicode spaces:** names read from files may keep an em space; use `strip()` (11c).

## 10. Interview questions with answers
> **In one line:** short questions an interviewer asks about union-find, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What problem does Union-Find solve?** Dynamic connectivity when you only **add** connections: merge groups and ask whether two elements are in the same group, in near-constant time.
2. **What are the two optimisations, and what does each guarantee?** Union by size/rank keeps depth ≤ log₂ n. Path compression flattens the paths you walk. Together: O(α(n)) amortised per operation.
3. **What is α(n)?** The inverse Ackermann function; it is at most 4 for any n up to far beyond the number of atoms in the universe. Treat it as a constant, but say "amortised".
4. **How do you detect a cycle in an undirected graph with DSU?** For each edge, if both ends already have the same root, the edge closes a cycle.
5. **Why not just BFS for connectivity?** BFS is great for one static graph. If edges keep arriving between queries, BFS is O(V + E) per query; DSU is near O(1) per edge and per query.
6. **Explain Kruskal and its complexity.** Sort the edges, take each one that joins two different groups, stop at n − 1. O(E log E), dominated by the sort.
7. **Why does Kruskal's greedy choice work?** The cut property: the lightest edge crossing a cut belongs to some MST, so taking it is never a mistake.
8. **Union by size vs union by rank?** Size counts members; rank is an upper bound on height. Both give O(log n) depth. Size is also useful as data ("how big is this cluster").
9. **Can DSU support deleting an edge?** Not directly. Offline: process events in reverse (deletions become unions). Online: rollback DSU (no path compression, with a stack of changes) for undo in LIFO order, or link-cut trees.
10. **How do you merge accounts that share emails?** Give each email an id, union the emails within each account, then group emails by root and attach the account name.

11. **Why does union by size keep the depth at most log₂ n?** An item gets one step deeper only when its group joins a group at least as big, so its group size at least doubles each time; that can happen at most log₂ n times (11b, trace 6).
12. **What goes wrong if you link `parent[a] = b` instead of linking roots?** Only a (and whatever hangs under it) moves; the rest of a's group is left behind (11b, trace 2).
13. **Is `Arrays.sort` on an `int[][]` stable, and does Kruskal care?** Yes, it is TimSort, which is stable (11c). Kruskal does not need stability for the total cost; it only changes which of several equal-cost MSTs you get.
14. **Why is sorting packed `long`s faster than sorting `int[][]` rows?** No comparator calls and no pointer chasing: the numbers sit next to each other in memory and are compared directly (11c).
15. **When can Kruskal stop early?** As soon as it has taken n − 1 edges: the tree is complete, and every later edge would join two items that are already connected (11b, trace 7 skips the last two).
16. **Why is `x[2] - y[2]` dangerous as a comparator?** The subtraction can overflow and flip the sign, so big weights sort in the wrong order and the MST is wrong (11b, trace 8).

## 11. Scenario-based questions
> **In one line:** real work situations where union-find decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **"We get a stream of 'service A can reach service B' events from network probes. Dashboards ask 'how many isolated clusters do we have?' every second."**
   Keep a DSU over service ids with a `groups` counter: each event is one `union`, and the dashboard reads `groups` in O(1). Map service names to ids with a `HashMap`. If links can also disappear, rebuild periodically from the current link table, because DSU can't split.
2. **"Our deduplication job merges customer records that share an email or phone number. It took 6 hours."**
   Ask how matches are found: comparing every pair is O(n²). Instead, index records by each email and phone (`HashMap<String, Integer>` to the first record id seen), and union each record with that first record. That's O(total fields · α(n)). Then group by `find(record)` to produce merged customers.
3. **"Connect all 2,000 branch offices with leased lines at minimum total cost; quotes exist for 1.5 million office pairs."**
   An MST. Kruskal: sort the 1.5 million quotes (sort packed `long`s, about 0.1 s per million, measured above), then union. Check that exactly 1,999 lines were chosen; otherwise some offices have no quote linking them.
4. **"A grid of sensors fails over time. After each failure, are the north and south edges still connected through working sensors?"**
   Removals are hard for DSU, so reverse time: start from the final state and **add** sensors back in reverse order, uniting with working neighbours and with two virtual nodes "north" and "south". The answer for each moment is read off when that sensor is re-added.
5. **"Our social app shows 'people you may know' only within the same friend group. Computing groups with a BFS over 50 million users runs nightly and takes 2 hours, and new friendships aren't reflected until the next day."**
   Friendships are only added during the day, which suits DSU perfectly. Load the nightly groups into a DSU once, then `union(a, b)` on every new friendship event: O(α(n)), effectively constant. The group of a user is `find(user)`. Unfriending is the hard case, because DSU can't split a group. Accept slightly stale groups until the nightly rebuild, or keep a "removed edges" log that triggers a rebuild of just the affected group.
6. **"A code review asked why our `find` uses recursion. In production a long chain caused a `StackOverflowError`."**
   Without union by size or rank, unions can build a chain thousands of nodes long, and a recursive `find` goes that deep (Section 7 measured an overflow at 100,000). Fix both causes: always attach the smaller tree under the larger one (the height stays at most log₂ n), and write `find` as two loops: first walk up to the root, then walk again and point every node straight at the root (path compression).
7. **"The same person has several user accounts that share some email addresses. Merge them into one record per person."**
   Union every email in an account with the account's first email, then group emails by their root and attach the name. O(E α(E)) for the unions plus sorting each group for display (LeetCode 721).
8. **"Network links are removed one by one over the day, and after each removal we must say how many groups are disconnected."**
   Union-find can't delete. If all removals are known in advance (offline), process them **backwards**: start from the final network and add links in reverse order, recording the group count after each step, then output the counts in forward order. O((n + m) α(n)). Truly online deletions need much more complex dynamic-connectivity structures.

9. **"Our cluster count dropped to 0 after a reprocessing job replayed old link events."**
   Replayed links joined items that were already together, and the `union` had no same-root check, so `groups--` ran for every repeat (11b, trace 5). Add `if (ra == rb) return false;`.
10. **"The dashboard says the payments cluster has 2 servers, but it has 40."**
    The code read `size[server]` instead of `size[find(server)]`; the server was not a root, so its size was stale (11b, trace 4).
11. **"The cable-planning tool picked a very expensive link when some quotes were negative (rebates)."**
    The edge comparator subtracted weights and overflowed (11b, trace 8). Use `Integer.compare` or `Comparator.comparingInt`.
12. **"After switching to packed `long` edges, the MST suddenly took a huge cable first."**
    Weights grew past 2⁴³, so `weight << 20` overflowed into a negative number that sorted first (11c). Check the maximum weight before packing, or pack the index in fewer bits.

## 11b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** eight small programs that print the parent array, the traps and Kruskal's choices step by step.
>
> **Picture:** a slow-motion replay of a match: every pass shown frame by frame.

Eight small runs that print what union-find does inside: the parent array after every step, the traps from section 9 shown live, Kruskal's decision for every edge, and what an overflowing comparator does to an MST.

```java
import java.util.*;                                            // arrays, lists

public class Day33Trace {                                      // eight small traces of the union-find ideas in this note
    static int[] parent, size; static int groups, hops;        // the same DSU as section 3, plus a step counter

    static void init(int n) { parent = new int[n]; size = new int[n]; groups = n; for (int i = 0; i < n; i++) { parent[i] = i; size[i] = 1; } } // n groups of 1
    static int find(int x) {                                   // two-loop find with path compression
        int root = x; while (parent[root] != root) { root = parent[root]; hops++; } // climb, counting steps
        while (parent[x] != root) { int nx = parent[x]; parent[x] = root; x = nx; } // point the path at the root
        return root;                                           // the leader
    }
    static boolean union(int a, int b) {                       // union by size; ties: the second root goes under the first
        int ra = find(a), rb = find(b); if (ra == rb) return false; // already one group
        if (size[ra] < size[rb]) { int t = ra; ra = rb; rb = t; } // ra = bigger
        parent[rb] = ra; size[ra] += size[rb]; groups--; return true; // link roots
    }
    static String p() { return Arrays.toString(parent); }      // the parent array as text
    static int depth(int x) { int d = 0; while (parent[x] != x) { x = parent[x]; d++; } return d; } // steps to the root, without changing anything
    static int realGroups() { Set<Integer> r = new HashSet<>(); for (int i = 0; i < parent.length; i++) r.add(depthRoot(i)); return r.size(); } // count roots honestly
    static int depthRoot(int x) { while (parent[x] != x) x = parent[x]; return x; } // root without compression

    public static void main(String[] args) {                   // run the eight traces
        System.out.println("Trace 1: the dry run of section 3");                      // header
        init(5); System.out.println("  start          parent=" + p() + " groups=" + groups); // before anything
        int[][] ops = {{0, 1}, {2, 3}, {1, 3}};                // the three unions
        for (int[] o : ops) { union(o[0], o[1]); System.out.println("  union(" + o[0] + "," + o[1] + ")    parent=" + p() + " groups=" + groups + " size[root]=" + size[find(o[0])]); } // after each
        System.out.println("  find(3) = " + find(3) + "      parent=" + p() + " (3 now points at 0)"); // compression
        System.out.println("  connected(0,4) = " + (find(0) == find(4)));             // false

        System.out.println("Trace 2: linking non-roots (parent[a] = b) loses members"); // header
        init(4); union(0, 1); parent[1] = 2;                   // wrong: moves only 1, not 0's whole group
        System.out.println("  after union(0,1) then parent[1]=2: find(0)=" + find(0) + " find(2)=" + find(2) + " -> 0 and 2 are " + (find(0) == find(2) ? "together" : "NOT together")); // 0 left behind
        init(4); union(0, 1); union(1, 2);                     // right: union links roots
        System.out.println("  with union(1,2): find(0)=" + find(0) + " find(2)=" + find(2) + " -> together"); // fixed

        System.out.println("Trace 3: parent[a] == parent[b] is not 'same group'");   // header
        init(4); union(0, 1); union(2, 3); union(0, 2);        // one group of 4: 0 is root, 2 under 0, 3 under 2
        System.out.println("  parent=" + p() + " parent[1]=" + parent[1] + " parent[3]=" + parent[3] + " -> parents differ, roots: " + depthRoot(1) + " and " + depthRoot(3)); // same root

        System.out.println("Trace 4: size[x] is only right at a root");                // header
        init(5); union(0, 1); union(2, 3); union(0, 2);        // group of 4 rooted at 0
        System.out.println("  size[2]=" + size[2] + " (stale), size[find(2)]=" + size[find(2)] + " (true)"); // stale vs right

        System.out.println("Trace 5: forgetting 'if (ra == rb) return false'");        // header
        init(3); int g = 3; int[] sz = {1, 1, 1}; int[] par = {0, 1, 2}; // a separate buggy copy
        int[][] edges = {{0, 1}, {1, 2}, {0, 2}};              // the last edge closes a cycle
        for (int[] e : edges) { int ra = e[0], rb = e[1]; while (par[ra] != ra) ra = par[ra]; while (par[rb] != rb) rb = par[rb]; par[rb] = ra; sz[ra] += sz[rb]; g--; } // no same-root check
        System.out.println("  buggy: groups=" + g + " size of root=" + sz[0] + " (should be 1 and 3)"); // over-counted
        init(3); for (int[] e : edges) System.out.println("  union(" + e[0] + "," + e[1] + ") returns " + union(e[0], e[1])); // false = cycle
        System.out.println("  correct: groups=" + groups + " size of root=" + size[find(0)]); // right values

        System.out.println("Trace 6: path compression on a chain");                    // header
        init(6); for (int i = 0; i < 5; i++) parent[i] = i + 1; // a chain 0 -> 1 -> 2 -> 3 -> 4 -> 5, built by hand
        System.out.println("  before: parent=" + p() + " depth(0)=" + depth(0)); // long path
        hops = 0; find(0); System.out.println("  find(0) took " + hops + " steps; after: parent=" + p()); // flattened
        hops = 0; find(0); System.out.println("  find(0) again took " + hops + " step(s)"); // now cheap
        init(1024); for (int s = 1; s < 1024; s *= 2) for (int i = 0; i + s < 1024; i += 2 * s) union(i, i + s); int maxD = 0; for (int i = 0; i < 1024; i++) maxD = Math.max(maxD, depth(i)); // merge equal-sized groups pairwise: the deepest order union by size allows
        System.out.println("  1023 unions by size, worst order (equal halves): max depth " + maxD + " = log2 1024"); // the bound is reached, never passed

        System.out.println("Trace 7: Kruskal, edge by edge (section 5)");              // header
        int[][] ed = {{0, 1, 4}, {0, 2, 1}, {1, 2, 2}, {1, 3, 5}, {2, 3, 8}, {3, 4, 3}, {2, 4, 9}}; // the cables
        Arrays.sort(ed, (x, y) -> Integer.compare(x[2], y[2])); init(5); long total = 0; // cheapest first
        for (int[] e : ed) { boolean take = groups > 1 && union(e[0], e[1]); if (take) total += e[2]; System.out.println("  " + e[0] + "-" + e[1] + "(" + e[2] + ") " + (take ? "take, total " + total : groups == 1 ? "skip (already done)" : "skip (cycle)")); } // decision per edge

        System.out.println("Trace 8: a subtraction comparator with big weights");      // header
        int[][] big = {{0, 1, 2_000_000_000}, {1, 2, -2_000_000_000}, {0, 2, 0}}; // extreme weights
        int[][] bad = big.clone(); Arrays.sort(bad, (x, y) -> x[2] - y[2]); // overflows
        int[][] good = big.clone(); Arrays.sort(good, (x, y) -> Integer.compare(x[2], y[2])); // safe
        System.out.println("  x[2]-y[2] order: " + bad[0][2] + ", " + bad[1][2] + ", " + bad[2][2]); // wrong order
        System.out.println("  Integer.compare order: " + good[0][2] + ", " + good[1][2] + ", " + good[2][2]); // right order
        for (int[][] arr : new int[][][]{bad, good}) { init(3); long t = 0; for (int[] e : arr) if (union(e[0], e[1])) t += e[2]; System.out.println("  MST total = " + t); } // wrong vs right MST
    }
}
```
```text
Trace 1: the dry run of section 3
  start          parent=[0, 1, 2, 3, 4] groups=5
  union(0,1)    parent=[0, 0, 2, 3, 4] groups=4 size[root]=2
  union(2,3)    parent=[0, 0, 2, 2, 4] groups=3 size[root]=2
  union(1,3)    parent=[0, 0, 0, 2, 4] groups=2 size[root]=4
  find(3) = 0      parent=[0, 0, 0, 0, 4] (3 now points at 0)
  connected(0,4) = false
Trace 2: linking non-roots (parent[a] = b) loses members
  after union(0,1) then parent[1]=2: find(0)=0 find(2)=2 -> 0 and 2 are NOT together
  with union(1,2): find(0)=0 find(2)=0 -> together
Trace 3: parent[a] == parent[b] is not 'same group'
  parent=[0, 0, 0, 2] parent[1]=0 parent[3]=2 -> parents differ, roots: 0 and 0
Trace 4: size[x] is only right at a root
  size[2]=2 (stale), size[find(2)]=4 (true)
Trace 5: forgetting 'if (ra == rb) return false'
  buggy: groups=0 size of root=6 (should be 1 and 3)
  union(0,1) returns true
  union(1,2) returns true
  union(0,2) returns false
  correct: groups=1 size of root=3
Trace 6: path compression on a chain
  before: parent=[1, 2, 3, 4, 5, 5] depth(0)=5
  find(0) took 5 steps; after: parent=[5, 5, 5, 5, 5, 5]
  find(0) again took 1 step(s)
  1023 unions by size, worst order (equal halves): max depth 10 = log2 1024
Trace 7: Kruskal, edge by edge (section 5)
  0-2(1) take, total 1
  1-2(2) take, total 3
  3-4(3) take, total 6
  0-1(4) skip (cycle)
  1-3(5) take, total 11
  2-3(8) skip (already done)
  2-4(9) skip (already done)
Trace 8: a subtraction comparator with big weights
  x[2]-y[2] order: 2000000000, -2000000000, 0
  Integer.compare order: -2000000000, 0, 2000000000
  MST total = 0
  MST total = -2000000000
```
**What to notice:**
- Trace 1: this is the dry run of section 3, printed by the program. After `find(3)`, element 3 points straight at 0 (path compression).
- Trace 2: `parent[1] = 2` moved only 1. Element 0 was left in the old group, so 0 and 2 are not together. Always link **roots**.
- Trace 3: 1 and 3 have different parents (0 and 2) but the same root (0). Compare `find`, not `parent`.
- Trace 4: `size[2]` still says 2 after 2 joined a bigger group; only the root's size (4) is true.
- Trace 5: without the same-root check, the cycle edge linked a root to itself: the group count went to 0 and the size doubled to 6.
- Trace 6: on a 6-long chain the first `find(0)` takes 5 steps and points everyone at 5; the next one takes 1. With union by size even the worst order (merging equal halves) reaches depth exactly 10 for 1024 elements, never more.
- Trace 7: `0-1(4)` is skipped because 0 and 1 are already joined through 2; after 4 edges (n − 1) everything is connected, total 11, the same answer as section 5.
- Trace 8: `x[2] - y[2]` overflowed, so the sort put 2,000,000,000 first and the "MST" cost 0 instead of −2,000,000,000.

## 11c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the other built-ins this note uses, rebuilt as simple code and checked against the JDK.
>
> **Picture:** opening a toy to see the gears inside, then closing it again.

Section 7 explained `Arrays.setAll`, `Integer.compare` and `computeIfAbsent`. Here are the other built-ins the note mentions, written as simple code and checked against the JDK on 500 random cases each.

```java
import java.util.*;                                            // Arrays, HashMap, Random

public class Day33Builtins {                                   // simple versions of the other built-ins this note uses, checked against the JDK
    static Random rnd = new Random(3333);                      // fixed seed

    static void myFill(int[] a, int v) { for (int i = 0; i < a.length; i++) a[i] = v; } // Arrays.fill: one value everywhere, O(n)
    static Integer myPutIfAbsent(Map<String, Integer> m, String k, Integer v) { // HashMap.putIfAbsent: keep the old value if there is one
        Integer old = m.get(k); if (old == null) m.put(k, v); return old; // one lookup to read, one to write (the JDK does it in one)
    }
    static void myStableSort(int[][] a, Comparator<int[]> c) { // what Arrays.sort(T[], cmp) promises: sorted and stable (TimSort is a smarter merge sort)
        if (a.length < 2) return;                              // 0 or 1 rows: already sorted
        int[][] l = Arrays.copyOfRange(a, 0, a.length / 2), r = Arrays.copyOfRange(a, a.length / 2, a.length); // split in halves
        myStableSort(l, c); myStableSort(r, c);                // sort each half
        for (int i = 0, j = 0, k = 0; k < a.length; k++) a[k] = (j >= r.length || (i < l.length && c.compare(l[i], r[j]) <= 0)) ? l[i++] : r[j++]; // merge; "<= 0" keeps equal rows in their old order
    }
    static void mySortLong(long[] a) {                         // a simple insertion sort gives the same order as Arrays.sort(long[]) (the JDK uses dual-pivot quicksort)
        for (int i = 1; i < a.length; i++) { long v = a[i]; int j = i - 1; while (j >= 0 && a[j] > v) { a[j + 1] = a[j]; j--; } a[j + 1] = v; } // shift bigger values right
    }
    static long pack(long w, int idx) { return w << 20 | idx; } // weight in the high bits, edge index in the low 20 bits
    static long weightOf(long p) { return p >> 20; }           // shift the index away
    static int indexOf(long p) { return (int) (p & ((1 << 20) - 1)); } // keep only the low 20 bits
    static String myTrim(String s) {                           // String.trim: drop characters <= ' ' at both ends
        int b = 0, e = s.length();                             // window [b, e)
        while (b < e && s.charAt(b) <= ' ') b++;               // skip from the front
        while (e > b && s.charAt(e - 1) <= ' ') e--;           // skip from the back
        return s.substring(b, e);                              // what is left
    }

    public static void main(String[] args) {                   // 500 random cases for each built-in
        int fill = 0, put = 0, sort = 0, stable = 0, lsort = 0, packOk = 0, trim = 0; // agreements
        for (int t = 0; t < 500; t++) {                        // one case
            int n = rnd.nextInt(30); int v = rnd.nextInt(100) - 50; // size and value
            int[] a = new int[n], b = new int[n]; myFill(a, v); Arrays.fill(b, v); if (Arrays.equals(a, b)) fill++; // Arrays.fill
            Map<String, Integer> m1 = new HashMap<>(), m2 = new HashMap<>(); boolean same = true; // two maps fed the same calls
            for (int i = 0; i < 20; i++) { String k = "k" + rnd.nextInt(6); Integer r1 = myPutIfAbsent(m1, k, m1.size()), r2 = m2.putIfAbsent(k, m2.size()); same &= Objects.equals(r1, r2); } // name -> next id
            if (same && m1.equals(m2)) put++;                  // putIfAbsent
            int[][] e1 = new int[n][], e2 = new int[n][]; for (int i = 0; i < n; i++) { e1[i] = new int[]{i, 0, rnd.nextInt(5)}; e2[i] = e1[i]; } // rows with many equal weights; [0] remembers the input order
            Comparator<int[]> byW = (x, y) -> Integer.compare(x[2], y[2]); myStableSort(e1, byW); Arrays.sort(e2, byW); // both sorts
            if (Arrays.deepEquals(e1, e2)) sort++;             // same order, ties included
            boolean st = true; for (int i = 1; i < n; i++) if (e2[i - 1][2] == e2[i][2] && e2[i - 1][0] > e2[i][0]) st = false; if (st) stable++; // ties kept their input order
            long[] p1 = new long[n]; int[] w = new int[n]; for (int i = 0; i < n; i++) { w[i] = rnd.nextInt(1_000_000); p1[i] = pack(w[i], i); } long[] p2 = p1.clone(); // packed edges
            mySortLong(p1); Arrays.sort(p2); if (Arrays.equals(p1, p2)) lsort++; // Arrays.sort(long[])
            boolean pk = true; for (long p : p2) pk &= weightOf(p) == w[indexOf(p)]; for (int i = 1; i < n; i++) pk &= weightOf(p2[i - 1]) <= weightOf(p2[i]); if (pk) packOk++; // unpacking gives back the weight; sorted by weight
            StringBuilder sb = new StringBuilder(); for (int i = 0, L = rnd.nextInt(8); i < L; i++) sb.append(" \tab\n".charAt(rnd.nextInt(5))); String s = sb.toString(); // spaces, tabs, letters, newlines
            if (myTrim(s).equals(s.trim())) trim++;            // String.trim
        }
        System.out.println("Arrays.fill: " + fill + "/500");   // results
        System.out.println("HashMap.putIfAbsent: " + put + "/500"); // results
        System.out.println("Arrays.sort(int[][], cmp) vs merge sort: " + sort + "/500, ties kept in input order: " + stable + "/500"); // results
        System.out.println("Arrays.sort(long[]) vs insertion sort: " + lsort + "/500"); // results
        System.out.println("pack/unpack weight<<20|index: " + packOk + "/500"); // results
        System.out.println("String.trim: " + trim + "/500");   // results
        System.out.println("(1L << 43) << 20 = " + ((1L << 43) << 20) + "  <- a weight of 2^43 no longer fits: the packed value turns negative"); // the packing limit
        System.out.println("\" \\u2003x\".trim() keeps the em space: [" + " \u2003x".trim() + "] length " + " \u2003x".trim().length()); // trim only removes chars <= ' '
    }
}
```
```text
Arrays.fill: 500/500
HashMap.putIfAbsent: 500/500
Arrays.sort(int[][], cmp) vs merge sort: 500/500, ties kept in input order: 500/500
Arrays.sort(long[]) vs insertion sort: 500/500
pack/unpack weight<<20|index: 500/500
String.trim: 500/500
(1L << 43) << 20 = -9223372036854775808  <- a weight of 2^43 no longer fits: the packed value turns negative
" \u2003x".trim() keeps the em space: [ x] length 2
```
| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Arrays.fill(a, v)` | one loop writing the same value into every slot | O(n) | O(1) |
| `map.putIfAbsent(k, v)` | one bucket lookup; writes only if the key is missing; returns the old value or `null` | O(1) on average | O(1) per new key |
| `Arrays.sort(T[], cmp)` | TimSort: finds runs already in order and merges them; **stable** (equal rows keep their order) | O(n log n) comparisons | O(n) temporary array |
| `Arrays.sort(long[])` | dual-pivot quicksort on raw numbers; not stable, but equal numbers are identical anyway | O(n log n) | O(log n) stack |
| `w << 20 \| idx`, `p >> 20`, `p & (2²⁰ − 1)` | pack two numbers into one `long` and take them apart with shifts and a mask | O(1) | O(1) |
| `s.trim()` | skips characters ≤ `' '` from both ends, then one `substring` | O(n) | O(n) new string |

**Worth remembering:** packing stops working once the weight needs more than 43 bits (the value turns negative and sorts first), and `trim()` does not remove Unicode spaces such as the em space; use `strip()` for those.

## 12. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that union-find becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

- Number of Provinces (547), Redundant Connection (684), Graph Valid Tree (261), Number of Connected Components (323).
- Accounts Merge (721), Satisfiability of Equality Equations (990), Most Stones Removed (947).
- Number of Islands II (305), Regions Cut by Slashes (959), Swim in Rising Water (778).
- Min Cost to Connect All Points (1584), Connecting Cities With Minimum Cost (1135).

**Practice:** solve [day-33-practice-problems.md](day-33-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 13. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- DSU = groups with leaders. `find` climbs to the root; `union` links one root under the other.
- Union by size + path compression: O(α(n)) amortised, effectively constant. Measured: 0.79 parent steps per find for 10⁶ random operations, against 2,578 for the naive version at 10⁵.
- `union` returning `false` = the edge closes a cycle. `groups` = number of components.
- Compare **roots**, link **roots**, read `size` at **roots**.
- Write `find` iteratively (recursive overflowed at 100,000 on a chain).
- Kruskal: sort edges, take those that join different groups, stop at n − 1. Check you got n − 1.
- Sorting dominates Kruskal: packed `long[]` was 3–4× faster than `int[][]` with a comparator (measured).
- DSU only merges. For deletions, reverse time.

---

**Next:** Day 34, segment trees and Fenwick trees (range sums and range minimums with updates).
