# Day 26: Topological Sort (Kahn's algorithm, DFS order, cycles, DAG dynamic programming)

## 1. Simple explanation
> **In one line:** a topological order lists tasks so that every task comes after everything it depends on.
>
> **Picture:** getting dressed: socks before shoes, shirt before tie, in any order that respects those rules.

Some jobs must happen **before** others. You put on socks before shoes. Code is compiled before tests run. A course needs its prerequisite courses first. A **topological order** is a line-up of all the jobs where every job comes **after** everything it depends on.

**Child-level picture: getting dressed.** Rules: underwear before trousers, trousers before shoes, socks before shoes, shirt before tie. One good order is: underwear, socks, shirt, trousers, tie, shoes. Another is: shirt, tie, socks, underwear, trousers, shoes. Both follow every rule. There is usually **more than one** correct order. But if a rule said "shoes before socks" **and** "socks before shoes", nobody could ever get dressed: a **cycle** makes an order impossible.

In graph words (Day 25): draw an arrow `a → b` for "a must happen before b". The graph must be a **DAG** (directed acyclic graph). A topological sort lists the vertices so that every arrow points **forward** in the list.

Where you meet it at work:
- **Build tools:** Maven/Gradle build modules in dependency order; `npm`/`pip` install dependencies before the packages that need them.
- **CI/CD pipelines and workflow engines** (Jenkins stages, GitHub Actions `needs:`, Airflow DAGs).
- **Database migrations** and **Spring bean creation**: create a bean only after the beans it needs. A circular dependency is reported as an error.
- **Spreadsheets:** recalculate a cell only after the cells its formula uses.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **DAG** | Directed graph with no cycles |
| **Edge a → b** | "a must come before b" (a is a prerequisite of b) |
| **In-degree** | Number of arrows coming **into** a vertex = how many prerequisites it still waits for |
| **Source** | In-degree 0: can be done first |
| **Sink** | Out-degree 0: nothing depends on it |
| **Topological order** | A list of all vertices where every edge goes from an earlier to a later vertex |
| **Kahn's algorithm** | BFS-style: repeatedly take a vertex with in-degree 0 and remove its outgoing edges |
| **DFS finish order** | The order in which DFS calls end; **reversed**, it is a topological order |
| **Critical path** | The longest chain of dependent work; it decides how long the whole project takes |
| **DP on a DAG** | Compute a value for each vertex from its prerequisites' values, in topological order |

## 2a. More new words, in plain language
> **In one line:** the other new words in this note, each explained as if to a child.
>
> **Picture:** the legend on a treasure map that says what each little symbol means.

| Word | Plain meaning |
|---|---|
| Prerequisite | something that must be done first ("socks are a prerequisite of shoes") |
| Dependency / dependant | what I need / who needs me. If b needs a, a is b's dependency and b is a's dependant |
| Out-degree | how many arrows leave a vertex: how many tasks wait for it |
| Ready queue | the tasks whose prerequisites are all done, waiting for their turn |
| Round / level / stage | all the tasks that become ready at the same time; they can run in parallel |
| Finish (in DFS) | the moment DFS has explored everything below a vertex and leaves it |
| Back edge | an arrow to a vertex still on the current DFS path (grey): the sign of a cycle |
| Lexicographic (dictionary) order | compare like words in a dictionary: the first place where two lists differ decides |
| Earliest start | the soonest a task can begin: when its slowest prerequisite has finished |
| Slack | how late a task can start without delaying the whole project; the critical path has zero slack |
| Hamiltonian path | a path that visits every vertex exactly once |
| Circular dependency | a cycle in "needs" arrows: A needs B and B (maybe through others) needs A |

## 3. Kahn's algorithm (the one to learn first)
> **In one line:** repeatedly take a task with no remaining prerequisites (in-degree 0) and remove its arrows.
>
> **Picture:** a course plan: start with the courses that need nothing, and each finished course unlocks the next ones.

```java
import java.util.ArrayDeque;                     // queue of "ready" tasks
import java.util.ArrayList;                      // adjacency lists, result
import java.util.List;                           // list type

public class Kahn {  // Kahn's algorithm on a small build pipeline
    // Returns a topological order, or an EMPTY list if the graph has a cycle.
    static List<Integer> topoSort(int n, int[][] edges) {  // n tasks numbered 0..n-1, edges {before, after}
        List<List<Integer>> adj = new ArrayList<>(); // adj.get(u) = tasks that must wait for u
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        int[] indeg = new int[n];                // how many unfinished prerequisites each task has
        for (int[] e : edges) {                  // e = {before, after}
            adj.get(e[0]).add(e[1]);             // before → after
            indeg[e[1]]++;                       // "after" waits for one more task
        }
        ArrayDeque<Integer> ready = new ArrayDeque<>(); // tasks with no unfinished prerequisites
        for (int v = 0; v < n; v++) if (indeg[v] == 0) ready.offer(v); // can start right away
        List<Integer> order = new ArrayList<>(); // the answer
        while (!ready.isEmpty()) {  // until no task is ready
            int u = ready.poll();                // do a ready task
            order.add(u);  // it goes next in the order
            for (int v : adj.get(u)) {           // everyone waiting for u...
                if (--indeg[v] == 0) ready.offer(v); // ...has one prerequisite fewer; 0 → ready now
            }
        }
        return order.size() == n ? order : new ArrayList<>(); // some task never got ready → cycle
    }

    public static void main(String[] args) {  // program starts here
        // 0 = fetch code, 1 = compile, 2 = run tests, 3 = build image, 4 = deploy
        int[][] edges = {{0, 1}, {1, 2}, {1, 3}, {2, 4}, {3, 4}}; // {before, after}
        System.out.println(topoSort(5, edges));  // [0, 1, 2, 3, 4]
        int[][] loop = {{0, 1}, {1, 2}, {2, 1}}; // 1 and 2 wait for each other
        System.out.println(topoSort(3, loop));   // []  (cycle: no valid order)
    }
}
```

**Step by step** on the pipeline `0 → 1, 1 → 2, 1 → 3, 2 → 4, 3 → 4`:
| Ready queue | Take | In-degrees after (0 1 2 3 4) | Order so far |
|---|---|---|---|
| start: [0] | | 0 1 1 1 2 | |
| [0] | 0 | 0 **0** 1 1 2 → 1 ready | 0 |
| [1] | 1 | 0 0 **0** **0** 2 → 2, 3 ready | 0 1 |
| [2, 3] | 2 | 0 0 0 0 **1** | 0 1 2 |
| [3] | 3 | 0 0 0 0 **0** → 4 ready | 0 1 2 3 |
| [4] | 4 | | 0 1 2 3 4 |

**Cycle detection for free:** vertices on a cycle wait for each other, so their in-degree never reaches 0. If fewer than n vertices come out, there is a cycle. In the `1 ⇄ 2` example, 1 waits for 2 and 2 waits for 1, so only vertex 0 is output.

**Why it is correct:** a vertex is output only when **all** its prerequisites have been output (its in-degree hit 0), so every edge points forward.

**Levels / parallel stages:** process the ready queue one "round" at a time (the size snapshot from Day 22). Round 1 = everything with no prerequisites, round 2 = everything unlocked by round 1, and so on. The number of rounds is the minimum number of **parallel stages** (or semesters) needed.

**Dry run: 5 tasks, edges 0 → 1, 0 → 2, 1 → 3, 2 → 3, 3 → 4**

| Step | Queue | Polled | In-degrees after (0..4) | Newly zero | Order so far |
|---|---|---|---|---|---|
| start | [0] | | 0, 1, 1, 2, 1 | | |
| 1 | [0] | 0 | 0, 0, 0, 2, 1 | 1, 2 | 0 |
| 2 | [1, 2] | 1 | 0, 0, 0, 1, 1 | | 0 1 |
| 3 | [2] | 2 | 0, 0, 0, 0, 1 | 3 | 0 1 2 |
| 4 | [3] | 3 | 0, 0, 0, 0, 0 | 4 | 0 1 2 3 |
| 5 | [4] | 4 | | | **0 1 2 3 4** |

5 vertices were output = n, so there is no cycle. If there were a cycle, its vertices would never reach in-degree 0, and the count would come up short.

## 4. Topological sort with DFS
> **In one line:** finish a vertex after all its descendants, then reverse the finish order.
>
> **Picture:** packing for a trip from the inside out: you can only close a bag after everything inside it is packed.

```java
import java.util.ArrayList;                      // adjacency lists, result
import java.util.Collections;                    // reverse
import java.util.List;                           // list type

public class DfsTopo {  // topological sort by DFS finish times
    static List<List<Integer>> adj = new ArrayList<>(); // the DAG
    static int[] color;                          // 0 new, 1 on the path, 2 finished
    static List<Integer> post = new ArrayList<>(); // vertices in the order they FINISH
    static boolean cycle = false;                // set when a grey vertex is reached

    static void dfs(int u) {  // visit u and everything that depends on it
        color[u] = 1;                            // u is on the current path
        for (int v : adj.get(u)) {  // every task that waits for u
            if (color[v] == 1) cycle = true;     // back edge: a cycle, no topological order
            else if (color[v] == 0) dfs(v);      // explore everything that depends on u first
        }
        color[u] = 2;                            // all of u's dependants are finished...
        post.add(u);                             // ...so u finishes after them
    }

    public static void main(String[] args) {  // program starts here
        int n = 5;  // 5 pipeline steps
        int[][] edges = {{0, 1}, {1, 2}, {1, 3}, {2, 4}, {3, 4}}; // same pipeline as Kahn
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        for (int[] e : edges) adj.get(e[0]).add(e[1]);  // directed: before → after only
        color = new int[n];  // all white (0) at the start
        for (int v = 0; v < n; v++) if (color[v] == 0) dfs(v); // every component
        System.out.println(post);                // [4, 2, 3, 1, 0]  finish order
        Collections.reverse(post);               // reversed finish order = a topological order
        System.out.println(post + " cycle=" + cycle); // [0, 1, 3, 2, 4] cycle=false
    }
}
```

- A vertex **finishes** only after everything reachable from it has finished, so all of its dependants appear **before** it in the finish list. Reversing the finish list puts it before all of them.
- The same three colours as Day 25 detect cycles at the same time: reaching a grey vertex means there is no valid order.
- Recursion depth can reach n. For long chains use Kahn's algorithm (no recursion at all) or an iterative DFS (Day 25 practice Problem 10).
- `[0, 1, 3, 2, 4]` (DFS) and `[0, 1, 2, 3, 4]` (Kahn) are both correct: 2 and 3 don't depend on each other.

## 5. The smallest order in dictionary order
> **In one line:** use a min-`PriorityQueue` instead of a plain queue, so the smallest available task always goes next.
>
> **Picture:** a waiting room where, among the people who are allowed in, the lowest token number goes first.

When the answer must be unique (contests, reproducible builds), take the **smallest ready vertex** each time: replace the FIFO queue with a `PriorityQueue` (Day 24).
```java
import java.util.ArrayList;                      // adjacency lists, result
import java.util.List;                           // list type
import java.util.PriorityQueue;                  // ready tasks, smallest id first

public class LexTopo {  // Kahn's algorithm with a min-heap
    public static void main(String[] args) {  // program starts here
        int n = 6;  // 6 tasks
        int[][] edges = {{5, 2}, {5, 0}, {4, 0}, {4, 1}, {2, 3}, {3, 1}}; // {before, after}
        List<List<Integer>> adj = new ArrayList<>();  // adj.get(u) = tasks that wait for u
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        int[] indeg = new int[n];  // unfinished prerequisites per task
        for (int[] e : edges) { adj.get(e[0]).add(e[1]); indeg[e[1]]++; }  // store the arrow, count it at the "after" end
        PriorityQueue<Integer> ready = new PriorityQueue<>(); // a min-heap instead of a FIFO queue
        for (int v = 0; v < n; v++) if (indeg[v] == 0) ready.offer(v);  // every task with no prerequisites is ready
        List<Integer> order = new ArrayList<>();  // the answer
        while (!ready.isEmpty()) {  // until no task is ready
            int u = ready.poll();                // the SMALLEST ready id: O(log n)
            order.add(u);  // it goes next in the order
            for (int v : adj.get(u)) if (--indeg[v] == 0) ready.offer(v);  // unlock the tasks waiting for u
        }
        System.out.println(order);               // [4, 5, 0, 2, 3, 1]  the smallest order in dictionary order
    }
}
```

Cost: O((V + E) log V) instead of O(V + E). With a plain `ArrayDeque`, the order depends on the order of the input edges.

## 6. Dynamic programming on a DAG (earliest start, critical path, counting paths)
> **In one line:** process the vertices in topological order, and each vertex's answer is final once its predecessors are done.
>
> **Picture:** a project plan: the earliest start of a task is the latest finish among its prerequisites.

Once you have a topological order, you can compute something for each vertex from its prerequisites, because they are all finished first. This is the bridge to dynamic programming (coming next in the track).
```java
import java.util.ArrayDeque;                     // Kahn's queue
import java.util.ArrayList;                      // adjacency lists
import java.util.Arrays;                         // printing
import java.util.List;                           // list type

public class DagDp {  // earliest start, total time and path counts on a DAG
    public static void main(String[] args) {  // program starts here
        int n = 5;                               // pipeline steps 0..4
        int[] dur = {2, 5, 4, 3, 1};             // minutes each step takes
        int[][] edges = {{0, 1}, {1, 2}, {1, 3}, {2, 4}, {3, 4}}; // {before, after}
        List<List<Integer>> adj = new ArrayList<>();  // adj.get(u) = steps that wait for u
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());  // n empty lists
        int[] indeg = new int[n];  // unfinished prerequisites per step
        for (int[] e : edges) { adj.get(e[0]).add(e[1]); indeg[e[1]]++; }  // store the arrow, count it at the "after" end

        long[] start = new long[n];              // EARLIEST start: after the slowest prerequisite finishes
        long[] ways = new long[n];               // number of different paths from a source to each step
        ArrayDeque<Integer> q = new ArrayDeque<>();  // Kahn's queue of ready steps
        for (int v = 0; v < n; v++) if (indeg[v] == 0) { q.offer(v); ways[v] = 1; } // sources
        while (!q.isEmpty()) {  // in topological order
            int u = q.poll();                    // all of u's prerequisites are final now
            for (int v : adj.get(u)) {  // every step waiting for u
                start[v] = Math.max(start[v], start[u] + dur[u]); // v can't start before u ends
                ways[v] += ways[u];              // every path to u extends to v
                if (--indeg[v] == 0) q.offer(v);  // the last prerequisite done: v is ready
            }
        }
        long total = 0;                          // the whole pipeline ends when the last step ends
        for (int v = 0; v < n; v++) total = Math.max(total, start[v] + dur[v]);  // the latest finish of any step
        System.out.println(Arrays.toString(start)); // [0, 2, 7, 7, 11]
        System.out.println("total=" + total + " ways=" + ways[4]); // total=12 ways=2
    }
}
```

- **Earliest start** of a step = the **latest** finish among its prerequisites: `start[v] = max(start[u] + dur[u])`. Here step 2 (4 min) and step 3 (3 min) can run in parallel after step 1, and step 4 waits for the slower one. Total = 12 minutes, even though the durations add up to 15.
- The steps where any delay delays the whole pipeline (0 → 1 → 2 → 4 here) form the **critical path**. Speeding up step 3 wouldn't help at all.
- **Counting paths:** `ways[v] = sum of ways[u]` over prerequisites. On a general graph with cycles, "number of paths" can be infinite; on a DAG it is well defined. Counts grow fast: use `long` or a modulus.
- Longest path is hard (NP-hard) on general graphs, but O(V + E) on a DAG with this method.

## 7. How it works inside
> **In one line:** in-degree arrays, the queue and the recursion stack, with their costs.
>
> **Picture:** the gears inside the scheduler.

**`int[] indeg`:** a plain array, zero-filled by the JVM when created. `--indeg[v] == 0` decrements and tests in one O(1) step. Every edge is decremented exactly once, so all the decrements together cost O(E).

**`ArrayDeque` as the ready queue:** circular array, O(1) `offer`/`poll` (Day 17). Any container works for Kahn's algorithm (a stack too); the container only changes **which** valid order you get.

**`PriorityQueue` for the dictionary-order version:** binary heap, O(log V) per `offer`/`poll` (Day 24).

**`Collections.reverse(list)`:** swaps `list.get(i)` with `list.get(size − 1 − i)` for the first half. O(n) time, O(1) extra space for an `ArrayList`. Equivalent code:
```java
for (int i = 0, j = list.size() - 1; i < j; i++, j--) {   // two pointers from both ends (Day 14)
    Integer t = list.get(i);                               // remember the left value
    list.set(i, list.get(j));                              // right value moves left
    list.set(j, t);                                        // left value moves right
}
```
Instead of reversing, you can also **add to the front** of an `ArrayDeque` (`addFirst`) when a vertex finishes. O(1) each.

**How real tools do it:**
- **Gradle** builds a task graph and executes tasks in a topological order, running independent tasks in parallel when allowed. A cycle is reported as "Circular dependency between the following tasks".
- **Spring** creates beans after the beans they depend on; with constructor injection, a cycle fails at startup with a `BeanCurrentlyInCreationException` ("Requested bean is currently in creation: Is there an unresolvable circular reference?"). This is exactly the grey-vertex check: the bean is still "on the path".
- **Make** walks the dependency graph depth-first and rebuilds a target after its prerequisites.

## 8. Kahn vs DFS
> **In one line:** Kahn's is iterative and detects cycles by a count; DFS is short but recursive and needs colours.
>
> **Picture:** a checklist versus a deep dive.

| | Kahn's algorithm (BFS) | DFS finish order |
|---|---|---|
| Idea | take vertices whose prerequisites are done | reverse of finishing times |
| Cycle detection | output count < n | edge to a grey vertex |
| Recursion | none | yes (or an explicit stack) |
| Parallel stages / levels | natural (round by round) | not directly |
| Dictionary-smallest order | swap the queue for a `PriorityQueue` | awkward |
| Typical use | schedulers, build systems, course planning | compilers, strongly connected components (later) |

## 9. Complexity summary
> **In one line:** how much time and memory each topological sort operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

| Operation | Time | Space |
|-----------|------|-------|
| Kahn's algorithm | O(V + E) | O(V + E) |
| DFS topological sort | O(V + E) | O(V + E), recursion O(V) |
| Smallest order (heap) | O((V + E) log V) | O(V + E) |
| Cycle check (either way) | O(V + E) | O(V) |
| Earliest start / critical path / path counts on a DAG | O(V + E) | O(V) |
| Number of parallel stages | O(V + E) | O(V) |

## 10. Common mistakes
> **In one line:** the bugs people really make with topological sort, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

1. **Edge direction backwards.** "Course b requires course a" is the edge `a → b` (a first). Reversing every edge gives a reversed order; mixing directions gives nonsense. Write the rule next to the code.
2. **Forgetting `indeg[v]++` for every edge** (or counting it on the wrong end). The in-degree belongs to the vertex the arrow points **into**.
3. **Not checking the output count.** Without `order.size() == n`, a cycle silently produces a partial order and the missing tasks are just never run.
4. **Taking the DFS finish order without reversing it.** Finish order lists dependants **first**.
5. **Using "visited" instead of colours in the DFS version.** You miss cycles (Day 25 weak spot 68).
6. **Expecting a unique answer.** Most DAGs have many valid orders. If the output must be unique, the problem must say how to break ties (smallest id first, input order...).
7. **Duplicate edges.** If the input can repeat `a → b`, each copy increases the in-degree once and each copy is decremented once, so Kahn's algorithm still works. Just don't de-duplicate on one side only.
8. **Recursion on long dependency chains.** Kahn's algorithm has no recursion at all.

### Every-corner checklist (run through it before you say "done")
- **No edges:** every order is valid. Vertices that never appear in any edge must still be output.
- **Several sources:** start Kahn's queue with **every** in-degree-0 vertex, not just vertex 0.
- **Self-loops** (`a → a`) are cycles: the in-degree never drops to 0.
- **Duplicate edges** are fine in Kahn's (each copy adds 1 and removes 1). In a DFS with colours they are harmless too.
- **Unique order?** The order is unique only if the queue never holds more than one vertex. Use that to answer "is there exactly one valid order?" (LeetCode 444).
- **Ties:** a dictionary-smallest order needs a `PriorityQueue` (O((V + E) log V)). Say the tie rule before you code.
- **Reporting the cycle:** Kahn's tells you *that* there is a cycle. To show *which* tasks form it, use DFS with grey colours and a parent array.
- **Direction:** "a depends on b" means the edge is `b → a`. Draw two nodes and check it on the sample before coding.
- **Deep chains:** recursive DFS on a chain of 10⁵ tasks overflows. Kahn's has no recursion.

### More corners (checked in the runnable sections below)
- **Vertices stuck behind a cycle** are left over too (12b, trace 2): the leftover list is "on or after a cycle", not just the cycle.
- **The DFS finish list itself is not a valid order** (12b, trace 3); only its reverse is.
- **Any container works for Kahn's;** it only changes which valid order comes out (12b, trace 4: one graph, 13 valid orders).
- **`indeg[v]-- == 0` instead of `--indeg[v] == 0`** never queues the task and looks like a cycle (12c).
- **Path counts overflow `int`** after about 31 doublings (12c); use `long` or a modulus.
- **1-based task ids** (like 1..n in most problem inputs): size the arrays n + 1 and loop from 1, or the extra vertex 0 is output as a task.

## 11. Interview questions with answers
> **In one line:** short questions an interviewer asks about topological sort, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What is a topological sort?** An ordering of a DAG's vertices such that for every edge u → v, u comes before v.
2. **When does one exist?** Exactly when the directed graph has no cycle.
3. **Explain Kahn's algorithm.** Compute in-degrees; queue all vertices with in-degree 0; repeatedly pop one, output it, and decrement the in-degree of its neighbours, queueing any that reach 0. O(V + E).
4. **How does Kahn's algorithm detect a cycle?** If it outputs fewer than V vertices, the rest are on or behind a cycle.
5. **Explain the DFS method.** Run DFS; when a vertex finishes, push it onto a list; reverse the list at the end. A back edge (to a grey vertex) means a cycle.
6. **Is the topological order unique?** Only when the DAG has a Hamiltonian path (each consecutive pair in the order is joined by an edge). Otherwise there are several.
7. **How do you get the lexicographically smallest order?** Kahn's algorithm with a min-heap instead of a queue: O((V + E) log V).
8. **Course Schedule: can all courses be finished?** Build edges prerequisite → course and run Kahn's algorithm; yes if all courses are output.
9. **Minimum semesters if you can take any number of courses at once?** The number of Kahn rounds (levels), which is the length of the longest chain.
10. **Shortest or longest path in a DAG?** Relax edges in topological order: O(V + E), even with negative weights, and even for the longest path.
11. **What real systems use topological sorting?** Build tools, package managers, schedulers (Airflow), spreadsheet recalculation, dependency injection containers, instruction scheduling in compilers.

12. **Which vertices are left when Kahn's algorithm stops early?** Every vertex on a cycle and every vertex that can be reached from a cycle, since it waits for a cycle vertex forever (12b, trace 2).
13. **Why does reversing the DFS finish order work?** When u finishes, every vertex reachable from u has already finished, so in the finish list all of u's dependants come before u. Reversed, u comes before them all.
14. **How do you find the critical path, not just its length?** While computing earliest starts, remember for each vertex which prerequisite gave the maximum (`from[v]`); walk back from the vertex that finishes last (12b, trace 6).
15. **Does a different container in Kahn's algorithm ever give a wrong answer?** No. A queue, a stack or a heap each give a valid order; only the tie-breaking changes (12b, trace 4).
16. **How can you tell whether exactly one topological order exists?** Run Kahn's algorithm and check that the ready queue never holds more than one vertex (12b, trace 7).

## 12. Scenario-based questions
> **In one line:** real work situations where topological sort decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A deployment tool must start 60 microservices so that every service starts after the services it depends on. Sometimes the config has a mistake that makes startup impossible. Design it.**
   Edges "dependency → service". Kahn's algorithm gives the start order; start each Kahn round in **parallel** to cut total startup time. If fewer than 60 services come out, report the ones left with non-zero in-degree: they are on (or stuck behind) the cycle, so the error message can name them.
2. **CI takes 40 minutes. Steps: checkout (1), build (10), unit tests (12), integration tests (20), lint (3), package (2), deploy (5). Tests and lint need build; package needs all tests and lint; deploy needs package. Which step should you optimise first?**
   Compute earliest start times in topological order: checkout 0–1, build 1–11, unit 11–23, integration 11–31, lint 11–14, package 31–33, deploy 33–38. The critical path is checkout → build → integration → package → deploy (38 minutes when the three test steps run in parallel). Optimise **integration tests** or **build**; making lint or unit tests faster changes nothing.
3. **A spreadsheet engine recalculates every cell whenever one changes, and big sheets are slow.**
   Keep the dependency graph (cell → cells whose formulas use it). On a change, collect the cells reachable from the changed one (BFS) and recalculate **only those**, in topological order, so each is computed once, after its inputs. A cycle (A1 = B1 + 1, B1 = A1 + 1) is reported as a circular-reference error.
4. **Spring fails at startup with a circular-reference error between `OrderService` and `PaymentService`. What is happening, and what are the options?**
   Constructor injection needs each bean to exist before the other: a 2-cycle in the dependency graph, so no topological order exists. Fixes: break the cycle by extracting the shared logic into a third bean, depend on an interface or an event instead of the other service, or (as a last resort) inject lazily (`@Lazy`, setter injection).
5. **A data team's Airflow DAG has 500 tasks. They want to know how many workers they need to run "as parallel as possible".**
   Run Kahn's algorithm round by round; the largest round size is the maximum number of tasks that can be ready together in a pure-levels schedule, and the number of rounds is the minimum number of stages. With real durations, simulate with earliest start times (section 6).
6. **"Our database migration runner applies scripts in file-name order. A new script that depends on two others ran first and failed in production."**
   File names are a guess at the order, not the real dependencies. Let each script declare what it needs (`requires: [a, b]`), build the graph, and run Kahn's algorithm. Use a `PriorityQueue` as the ready queue so ties still go in name order (Section 5), which keeps runs repeatable. If fewer scripts come out than went in, stop before touching the database and print the scripts still stuck with in-degree > 0: those form the cycle.
7. **"A course planner prints a valid order, but students want to finish in the fewest semesters, taking any number of courses per semester."**
   Run Kahn's algorithm **by layers**: every course with no remaining prerequisites forms semester 1; remove them, and the newly free courses form semester 2, and so on. The number of layers is the length of the longest dependency chain. O(V + E). With a limit of k courses per semester the problem becomes much harder (bitmask DP for up to about 15 courses, LeetCode 1494).
8. **"When a user edits one cell in our spreadsheet, we want to recompute only the cells that depend on it, in a safe order."**
   BFS from the edited cell along "is used by" edges to collect the affected cells, then run Kahn's algorithm on just that subgraph and recompute in that order. If Kahn's algorithm can't place every affected cell, there is a circular reference: show an error instead of looping. The cost is O(affected cells + their edges), not the whole sheet.

9. **A package manager installs 300 packages. Users complain the install is slow, but each package downloads in seconds. How do you speed it up safely?**
   Build the dependency graph and install by **Kahn rounds**: every package in a round has all its dependencies installed, so the whole round can be downloaded and installed in parallel. Total time becomes the critical path, not the sum.
10. **A course planner shows "no valid order" but doesn't say why. Students email support daily. What would you add?**
   After Kahn's stops early, run a DFS with grey colours on the leftover courses and a parent array; when an edge reaches a grey course, walk the parents back to print the actual loop ("Algorithms needs Data Structures, which needs Algorithms"). Courses that are only stuck behind the loop can be listed separately.
11. **Two engineers' build scripts produce different module orders, and a flaky test depends on the order. Both orders respect every dependency. What do you do?**
   Both are correct topological orders (most graphs have many). Make the order repeatable with a tie rule (a `PriorityQueue` by module name), and fix the test so it does not depend on an order that the dependencies don't fix.
12. **A data pipeline gets a new job that depends on itself through three other jobs. The scheduler hangs instead of failing. Why, and what is the fix?**
   The jobs on the loop never reach in-degree 0, so a scheduler that waits for "all jobs done" waits forever. Run Kahn's algorithm when the pipeline is defined: if fewer jobs come out than went in, reject the change and name the jobs left over.

## 12b. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** seven small runs of Kahn, cycle leftovers, DFS finish order, containers, semesters, critical path and uniqueness.
>
> **Picture:** following a to-do list where each finished job ticks boxes on the jobs that wait for it.

Seven small runs that show each step the note describes. "ready now" prints vertex numbers: 0 underwear, 1 socks, 2 shirt, 3 trousers, 4 tie, 5 shoes. Every order printed is also checked by `valid(...)`, which tests that every arrow points forward.

```java
import java.util.*;                                            // lists, deques, heaps

public class Day26Trace {                                      // seven small traces of topological sorting
    static List<List<Integer>> build(int n, int[][] es) { List<List<Integer>> a = new ArrayList<>(); for (int i = 0; i < n; i++) a.add(new ArrayList<>()); for (int[] e : es) a.get(e[0]).add(e[1]); return a; } // directed lists
    static int[] indeg(int n, int[][] es) { int[] d = new int[n]; for (int[] e : es) d[e[1]]++; return d; } // arrows coming in
    static boolean valid(List<Integer> order, int n, int[][] es) { if (order.size() != n) return false; int[] pos = new int[n]; for (int i = 0; i < n; i++) pos[order.get(i)] = i; for (int[] e : es) if (pos[e[0]] > pos[e[1]]) return false; return true; } // every arrow points forward
    static int depth = 0; static List<Integer> post = new ArrayList<>(); static int[] col; // for the DFS trace
    static void dfs(List<List<Integer>> a, int u) { System.out.println("  " + "  ".repeat(depth) + "enter " + u); col[u] = 1; depth++; for (int v : a.get(u)) if (col[v] == 0) dfs(a, v); depth--; col[u] = 2; post.add(u); System.out.println("  " + "  ".repeat(depth) + "finish " + u + "  finish list " + post); } // prints the shape of the recursion
    static int countOrders(List<List<Integer>> a, int[] d, boolean[] used, int left) { if (left == 0) return 1; int total = 0; for (int v = 0; v < d.length; v++) if (!used[v] && d[v] == 0) { used[v] = true; for (int w : a.get(v)) d[w]--; total += countOrders(a, d, used, left - 1); for (int w : a.get(v)) d[w]++; used[v] = false; } return total; } // try every ready vertex first
    public static void main(String[] args) {                   // runs the seven traces
        String[] name = {"underwear", "socks", "shirt", "trousers", "tie", "shoes"}; int[][] dress = {{0, 3}, {3, 5}, {1, 5}, {2, 4}}; // getting dressed
        System.out.println("Trace 1: Kahn on getting dressed");  // header
        List<List<Integer>> a = build(6, dress); int[] d = indeg(6, dress); ArrayDeque<Integer> q = new ArrayDeque<>(); for (int v = 0; v < 6; v++) if (d[v] == 0) q.offer(v); List<Integer> order = new ArrayList<>(); // start
        while (!q.isEmpty()) { int u = q.poll(); order.add(u); StringBuilder un = new StringBuilder(); for (int v : a.get(u)) if (--d[v] == 0) { q.offer(v); un.append(name[v]).append(' '); } System.out.println("  take " + name[u] + (un.length() > 0 ? ", unlocks " + un.toString().trim() : "") + ";  ready now " + q); } // one step per line
        StringBuilder o = new StringBuilder(); for (int v : order) o.append(name[v]).append(' '); System.out.println("  order: " + o.toString().trim() + "  valid=" + valid(order, 6, dress)); // the result
        System.out.println("Trace 2: Kahn on a graph with a cycle (1 -> 2 -> 3 -> 1, and 3 -> 4)"); // header
        int[][] cyc = {{0, 1}, {1, 2}, {2, 3}, {3, 1}, {3, 4}}; a = build(5, cyc); d = indeg(5, cyc); q.clear(); for (int v = 0; v < 5; v++) if (d[v] == 0) q.offer(v); order = new ArrayList<>(); // start
        while (!q.isEmpty()) { int u = q.poll(); order.add(u); for (int v : a.get(u)) if (--d[v] == 0) q.offer(v); } List<Integer> stuck = new ArrayList<>(); for (int v = 0; v < 5; v++) if (d[v] > 0) stuck.add(v); // run to the end
        System.out.println("  output " + order + " (" + order.size() + " of 5): cycle.  still waiting: " + stuck + "  in-degrees " + Arrays.toString(d)); // 4 is stuck behind the cycle
        System.out.println("Trace 3: DFS finish order on the pipeline 0->1, 1->2, 1->3, 2->4, 3->4"); // header
        int[][] pipe = {{0, 1}, {1, 2}, {1, 3}, {2, 4}, {3, 4}}; a = build(5, pipe); col = new int[5]; for (int v = 0; v < 5; v++) if (col[v] == 0) dfs(a, v); // every start
        List<Integer> rev = new ArrayList<>(post); Collections.reverse(rev); System.out.println("  reversed: " + rev + "  valid=" + valid(rev, 5, pipe) + "; the finish list itself valid=" + valid(post, 5, pipe)); // reverse it
        System.out.println("Trace 4: the container decides WHICH valid order you get"); // header
        int[][] lex = {{5, 2}, {5, 0}, {4, 0}, {4, 1}, {2, 3}, {3, 1}}; // the graph of section 5
        for (String kind : new String[]{"queue", "stack", "min-heap"}) { a = build(6, lex); d = indeg(6, lex); Deque<Integer> dq = new ArrayDeque<>(); PriorityQueue<Integer> pq = new PriorityQueue<>(); order = new ArrayList<>(); // fresh state
            for (int v = 0; v < 6; v++) if (d[v] == 0) { if (kind.equals("min-heap")) pq.offer(v); else dq.offerLast(v); } // the sources
            while (!(kind.equals("min-heap") ? pq.isEmpty() : dq.isEmpty())) { int u = kind.equals("min-heap") ? pq.poll() : kind.equals("queue") ? dq.pollFirst() : dq.pollLast(); order.add(u); for (int v : a.get(u)) if (--d[v] == 0) { if (kind.equals("min-heap")) pq.offer(v); else dq.offerLast(v); } } // the same loop, different container
            System.out.println("  " + kind + ": " + order + "  valid=" + valid(order, 6, lex)); } // all three valid
        System.out.println("  number of valid orders of this graph (tried them all): " + countOrders(build(6, lex), indeg(6, lex), new boolean[6], 6)); // there are many
        System.out.println("Trace 5: semesters = Kahn rounds (courses 0..5)"); // header
        int[][] courses = {{0, 2}, {1, 2}, {2, 3}, {1, 4}, {4, 5}, {3, 5}}; a = build(6, courses); d = indeg(6, courses); q.clear(); for (int v = 0; v < 6; v++) if (d[v] == 0) q.offer(v); int sem = 0; // start
        while (!q.isEmpty()) { int size = q.size(); sem++; List<Integer> now = new ArrayList<>(); for (int i = 0; i < size; i++) { int u = q.poll(); now.add(u); for (int v : a.get(u)) if (--d[v] == 0) q.offer(v); } System.out.println("  semester " + sem + ": " + now); } // one round per line
        System.out.println("Trace 6: critical path of the CI pipeline (scenario 2)"); // header
        String[] step = {"checkout", "build", "unit", "integration", "lint", "package", "deploy"}; int[] dur = {1, 10, 12, 20, 3, 2, 5}; // minutes
        int[][] ci = {{0, 1}, {1, 2}, {1, 3}, {1, 4}, {2, 5}, {3, 5}, {4, 5}, {5, 6}}; a = build(7, ci); d = indeg(7, ci); int[] start = new int[7], from = new int[7]; Arrays.fill(from, -1); q.clear(); for (int v = 0; v < 7; v++) if (d[v] == 0) q.offer(v); // start
        while (!q.isEmpty()) { int u = q.poll(); for (int v : a.get(u)) { if (start[u] + dur[u] > start[v]) { start[v] = start[u] + dur[u]; from[v] = u; } if (--d[v] == 0) q.offer(v); } } // remember the slowest prerequisite
        for (int v = 0; v < 7; v++) System.out.println("  " + step[v] + ": " + start[v] + "-" + (start[v] + dur[v])); // the schedule
        List<String> crit = new ArrayList<>(); for (int v = 6; v != -1; v = from[v]) crit.add(step[v]); Collections.reverse(crit); System.out.println("  total " + (start[6] + dur[6]) + ", critical path " + String.join(" -> ", crit)); // walk back
        System.out.println("Trace 7: is the order unique? (the queue never holds two)"); // header
        for (int[][] g : new int[][][]{{{0, 1}, {1, 2}, {2, 3}}, {{0, 1}, {0, 2}, {1, 3}, {2, 3}}}) { a = build(4, g); d = indeg(4, g); q.clear(); for (int v = 0; v < 4; v++) if (d[v] == 0) q.offer(v); int most = 0; // start
            while (!q.isEmpty()) { most = Math.max(most, q.size()); int u = q.poll(); for (int v : a.get(u)) if (--d[v] == 0) q.offer(v); } // track the queue size
            System.out.println("  " + Arrays.deepToString(g) + ": largest queue " + most + " -> unique=" + (most == 1) + "; orders counted by brute force " + countOrders(build(4, g), indeg(4, g), new boolean[4], 4)); } // compare
    }
}
```
```text
Trace 1: Kahn on getting dressed
  take underwear, unlocks trousers;  ready now [1, 2, 3]
  take socks;  ready now [2, 3]
  take shirt, unlocks tie;  ready now [3, 4]
  take trousers, unlocks shoes;  ready now [4, 5]
  take tie;  ready now [5]
  take shoes;  ready now []
  order: underwear socks shirt trousers tie shoes  valid=true
Trace 2: Kahn on a graph with a cycle (1 -> 2 -> 3 -> 1, and 3 -> 4)
  output [0] (1 of 5): cycle.  still waiting: [1, 2, 3, 4]  in-degrees [0, 1, 1, 1, 1]
Trace 3: DFS finish order on the pipeline 0->1, 1->2, 1->3, 2->4, 3->4
  enter 0
    enter 1
      enter 2
        enter 4
        finish 4  finish list [4]
      finish 2  finish list [4, 2]
      enter 3
      finish 3  finish list [4, 2, 3]
    finish 1  finish list [4, 2, 3, 1]
  finish 0  finish list [4, 2, 3, 1, 0]
  reversed: [0, 1, 3, 2, 4]  valid=true; the finish list itself valid=false
Trace 4: the container decides WHICH valid order you get
  queue: [4, 5, 2, 0, 3, 1]  valid=true
  stack: [5, 2, 3, 4, 1, 0]  valid=true
  min-heap: [4, 5, 0, 2, 3, 1]  valid=true
  number of valid orders of this graph (tried them all): 13
Trace 5: semesters = Kahn rounds (courses 0..5)
  semester 1: [0, 1]
  semester 2: [2, 4]
  semester 3: [3]
  semester 4: [5]
Trace 6: critical path of the CI pipeline (scenario 2)
  checkout: 0-1
  build: 1-11
  unit: 11-23
  integration: 11-31
  lint: 11-14
  package: 31-33
  deploy: 33-38
  total 38, critical path checkout -> build -> integration -> package -> deploy
Trace 7: is the order unique? (the queue never holds two)
  [[0, 1], [1, 2], [2, 3]]: largest queue 1 -> unique=true; orders counted by brute force 1
  [[0, 1], [0, 2], [1, 3], [2, 3]]: largest queue 2 -> unique=false; orders counted by brute force 2
```
**What to notice:**
- Trace 1: a task joins the ready queue only at the moment its last prerequisite is taken (shoes waits for both socks and trousers).
- Trace 2: Kahn stops after 1 of 5 vertices. Vertex 4 is not on the cycle, but it waits for 3, so it is "stuck behind" it. That is why the leftover list can be longer than the cycle itself.
- Trace 3: the finish list `[4, 2, 3, 1, 0]` has every arrow pointing backwards (valid=false). Only the reversed list is a topological order.
- Trace 4: queue, stack and min-heap give three different orders, all valid. This graph has 13 valid orders in total, so never expect one "right" answer unless a tie rule is given.
- Trace 5: four semesters, because the longest chain `0 → 2 → 3 → 5` (also `1 → 2 → 3 → 5`) has four courses.
- Trace 6: the run matches scenario 2 of section 12, minute for minute; `from[v]` remembers which prerequisite was the slowest, so walking back from deploy prints the critical path.
- Trace 7: the order is unique exactly when the queue never holds two vertices at once; the brute-force count agrees (1 order for the chain, 2 for the diamond).

## 12c. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each library call used here, in plain code or checked against a second method, with the traps.
>
> **Picture:** opening the toolbox and naming every tool before the job starts.

Every library call used in this note, written in plain code or run next to a second method, plus the traps that show up in topological-sort code.

| Built-in | What it does inside | Time | Extra space |
|---|---|---|---|
| `Collections.reverse(list)` | swaps the two ends, moving inward | O(n) | O(1) |
| `Math.max(a, b)` | one comparison | O(1) | O(1) |
| `--indeg[v] == 0` | subtract 1 first, then compare the new value | O(1) | O(1) |
| `ArrayDeque.offer/poll`, `addFirst` | a circular array; add or remove at either end | O(1) amortized | O(n) |
| `PriorityQueue.offer/poll` | a binary heap (Day 24) | O(log n) | O(n) |
| `new int[n]` / `new long[n]` | the JVM fills it with zeros | O(n) | O(n) |
| `ArrayList.add` / `size` | append into a growing array / read a field | O(1) amortized / O(1) | O(n) |
| `String.join(sep, parts)` | a `StringBuilder` adding sep between parts | O(total length) | O(total length) |

```java
import java.util.*;                                            // ArrayDeque, PriorityQueue, Collections, Arrays

public class Day26Builtins {                                   // the library calls of this note, next to simple versions
    static void myReverse(List<Integer> l) { for (int i = 0, j = l.size() - 1; i < j; i++, j--) { Integer t = l.get(i); l.set(i, l.get(j)); l.set(j, t); } } // Collections.reverse: O(n), O(1) extra
    static int myMax(int a, int b) { return a >= b ? a : b; } // Math.max for ints: O(1)
    public static void main(String[] args) {                   // compares each simple version with the JDK
        List<Integer> x = new ArrayList<>(List.of(4, 2, 3, 1, 0)), y = new ArrayList<>(x); myReverse(x); Collections.reverse(y); System.out.println("myReverse = Collections.reverse: " + x.equals(y) + " " + y); // same
        System.out.println("myMax = Math.max: " + (myMax(7, 11) == Math.max(7, 11)) + " " + Math.max(7, 11)); // same
        int[] d = {2, 1}; boolean pre = (--d[0] == 0); System.out.println("--d[0] == 0 on 2: " + pre + " (d[0] is now " + d[0] + ")"); // decrement first, then compare
        d = new int[]{2, 1}; boolean postDec = (d[0]-- == 0); System.out.println("d[0]-- == 0 on 2: " + postDec + " (compares the OLD 2; d[0] is now " + d[0] + ")"); // the off-by-one trap
        d = new int[]{1}; System.out.println("--d[0] == 0 on 1: " + (--d[0] == 0) + ";  with d[0]-- it would say " + (new int[]{1}[0]-- == 0) + " and the task is never queued"); // the bug in Kahn
        ArrayDeque<Integer> dq = new ArrayDeque<>(); for (int v : new int[]{4, 2, 3}) dq.addFirst(v); System.out.println("addFirst of finish order 4, 2, 3 gives " + dq + " (already reversed, no Collections.reverse needed)"); // O(1) each
        PriorityQueue<Integer> pq = new PriorityQueue<>(List.of(5, 4)); pq.offer(0); System.out.println("PriorityQueue holding {5, 4} then offer(0): poll gives " + pq.poll() + ", then " + pq.poll()); // smallest first
        PriorityQueue<Integer> big = new PriorityQueue<>(Collections.reverseOrder()); big.addAll(List.of(1, 5, 3)); System.out.println("reverseOrder heap polls the LARGEST first: " + big.poll()); // the largest-id-first order
        System.out.println("new int[4] " + Arrays.toString(new int[4]) + ", new long[2] " + Arrays.toString(new long[2])); // zero-filled in-degrees and starts
        int waysInt = 1; long waysLong = 1; for (int i = 0; i < 40; i++) { waysInt *= 2; waysLong *= 2; } // a ladder of 40 diamonds doubles the path count 40 times
        System.out.println("paths through 40 diamonds: int says " + waysInt + ", long says " + waysLong); // int overflowed to 0
        long mod = 1_000_000_007L, w = 1; for (int i = 0; i < 100; i++) w = (w * 2) % mod; System.out.println("100 diamonds, counted mod 1e9+7: " + w); // the usual fix
        List<Integer> order = new ArrayList<>(); order.add(0); order.add(1); System.out.println("ArrayList.add appends: " + order + ", size() " + order.size()); // O(1) amortized
        String[] names = {"b", "a"}; System.out.println("String.join(\" -> \", ...) prints " + String.join(" -> ", names)); // used to print the critical path
    }
}
```
```text
myReverse = Collections.reverse: true [0, 1, 3, 2, 4]
myMax = Math.max: true 11
--d[0] == 0 on 2: false (d[0] is now 1)
d[0]-- == 0 on 2: false (compares the OLD 2; d[0] is now 1)
--d[0] == 0 on 1: true;  with d[0]-- it would say false and the task is never queued
addFirst of finish order 4, 2, 3 gives [3, 2, 4] (already reversed, no Collections.reverse needed)
PriorityQueue holding {5, 4} then offer(0): poll gives 0, then 4
reverseOrder heap polls the LARGEST first: 5
new int[4] [0, 0, 0, 0], new long[2] [0, 0]
paths through 40 diamonds: int says 0, long says 1099511627776
100 diamonds, counted mod 1e9+7: 976371285
ArrayList.add appends: [0, 1], size() 2
String.join(" -> ", ...) prints b -> a
```
**What to notice:**
- `--indeg[v] == 0` and `indeg[v]-- == 0` look alike but differ: the second compares the old value, so a task whose last prerequisite just finished is never queued, and Kahn wrongly reports a cycle.
- `addFirst` when a vertex finishes builds the topological order directly, so you can skip `Collections.reverse`.
- Path counts double with every diamond: after 40 diamonds an `int` shows 0. Use `long`, or a modulus when the problem gives one.
- A `PriorityQueue` with `Collections.reverseOrder()` gives the largest-id-first order, if a problem ever asks for that tie rule.

**Try it:** change Kahn's loop in section 3 to `indeg[v]-- == 0` and run it on the pipeline: only vertex 0 gets into the order, so it returns an empty list as if there were a cycle.

## 13. Practice tasks (LeetCode numbers for reference)
> **In one line:** problems to solve on your own so that topological sort becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Course Schedule (207), Course Schedule II (210), Course Schedule IV (1462).
2. Find Eventual Safe States (802), Find All Possible Recipes from Given Supplies (2115).
3. Parallel Courses (1136), Parallel Courses III (2050) (critical path with durations).
4. Minimum Height Trees (310) (peeling leaves, same idea as Kahn), Sort Items by Groups Respecting Dependencies (1203) (hard).
5. Alien Dictionary (269), Sequence Reconstruction (444) (uniqueness of the order).
6. Longest Increasing Path in a Matrix (329) (DAG DP), Number of Ways to Arrive at Destination (1976).

**Practice:** solve [day-26-practice-problems.md](day-26-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Edge a → b means a before b. A topological order exists **only** for a DAG.
- Kahn: in-degrees; queue all zeros; pop, output, decrement neighbours, enqueue new zeros. Output count < V → cycle. O(V + E).
- DFS: reverse of the finish order; grey vertex → cycle.
- Smallest order: a `PriorityQueue` instead of the queue. Parallel stages: process the queue in rounds.
- DAG DP in topological order: earliest start = max over prerequisites of (start + duration); path counts = sum. Critical path = the chain that sets the total time.

**Next:** Day 27, shortest paths with weights (Dijkstra with a `PriorityQueue`, 0-1 BFS, Bellman–Ford idea).
