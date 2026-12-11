# Day 59: Design a Cost-Based Query Optimizer (join ordering: cardinality estimates under independence, the C_out cost, the plan as written, greedy, Selinger's left-deep dynamic programming, bushy dynamic programming, avoiding cross products, ties, and a plan cache shared by eight real threads three ways)

**Goal:**
- Design the part of a database that picks **the order in which to join tables**, as in an LLD round: estimate how many rows each set of tables produces, give every plan a cost, and search the plans for the cheapest one, without trying all n! orders.
- Know what interviewers probe: where row estimates come from and why they go wrong (the independence assumption), why a bad join order can cost millions of times more than a good one, why greedy is not enough, how Selinger's dynamic programming works and what it costs (n·2ⁿ⁻¹ joins tried instead of n! orders), what a **bushy** plan is and when it beats every left-deep one, why optimizers avoid cross products and when they can't, why ties must be broken on purpose, and why a plan cache's key must include the statistics.
- Ready for: "Design a query optimizer", "How does a database choose a join order?", "Explain the Selinger optimizer", "Left-deep vs bushy trees?", "Why are cardinality estimates wrong?", "How would you cache query plans across threads?".

**How this was verified, honestly:**
- Both programs ran on JDK 21 (21.0.13.1) on Linux on 6 Dec 2026, using only the JDK, on a box with 8 CPUs that other programs may share. Queries are synthetic and seeded; no real database was involved.
- `QueryOptimizer` printed the same output on 6 runs (md5 `a85a1676`), and the pasted output is a 7th. Its 12 tests passed, all 8 planted bugs (mutants) were killed, and the real design failed 0 of 2,000 random queries. Each random query has 2 to 6 tables in one of four shapes (chain, star, tree with extra edges, or a random graph that may be disconnected) and is checked against a separate **model**: the left-deep DP's cost must equal the best over **every permutation** of the tables; for 5 tables or fewer, the bushy DP's cost must equal the best over **every tree**; every plan's cost is recomputed from the definition (`recost`); greedy's plan must equal the plan a separately written greedy produces, string for string; greedy can't beat the DP; with cross products avoided on a connected query, no plan may contain one; and a plan cache must return the same plan for the same query and a fresh, optimal plan after one table's statistics grow 1,000-fold.
- `QORace` uses real threads and real time; its ranges come from 7 runs (6 before the build plus the one pasted).
- **Things I changed after a run:**
  - My first version kept the size memo in the `Opt` object across queries. When the plan cache asked the same `Opt` to plan a second query, it reused the first query's sizes, and nearly every random run failed. The memo now remembers which query it belongs to and clears itself when the query changes (`memoFor`). `QORace` gives each thread its own `Opt`, because the memo is not thread-safe.
  - My test 11 first expected the wrong number of rows for a disconnected query; 10 × 20 × 30 × 40 × 0.1 × 0.1 is 2,400, and the plan needs exactly one cross product, which is what the test now checks.
  - My tie rule was first accidental: the DP tried tables from low to high and greedy used `<` in one place and `<=` in another, so test 9's expected plan depended on loop order. Now the DP tries the highest table as the last join first, and both use one `better` method (strictly less), so equal costs keep the first plan tried, giving the order as written.
  - At first the model never failed the `GreedyByBaseSize` and `TieLastIndex` mutants (0 of 2,000), because it only checked that greedy's cost was consistent and no better than the DP's. I added `greedyModel`, a second greedy written from the definition, and compare plans as strings; they now fail 850 and 591 of 2,000.
  - The "joins tried" figure in the demo was first a formula I printed; it is now a counter (`tried`) in the DP loop, and it agrees with the formula n·2ⁿ⁻¹ − n.
  - The first `QORace` printed the DP times in whole milliseconds, which showed 0 ms for 10 tables; it now prints microseconds and six significant digits of cost.
  - To name which tests kill each mutant (section 6), I ran a throwaway copy of `QueryOptimizer` once with every failing test printed; that copy was deleted.
- **What the runs showed:**
  - **Order matters by orders of magnitude:** over 5,000 random queries of 2 to 8 tables, joining in the order written cost on average (geometric mean) 36.27 times the best bushy plan, and 6.12 × 10¹³ times in the worst case; greedy 2.06 times (worst 1.96 × 10⁹); left-deep DP 1.22 times (worst 4.52 × 10⁵).
  - **Bushy plans matter:** a bushy plan was strictly cheaper than the best left-deep plan in 1,197 of the 5,000 queries; test 5 shows one by hand, 12,000 against 21,000.
  - **Greedy goes wrong where it starts:** it was worse than left-deep DP in 1,344 of 5,000 queries; test 6 shows why.
  - **DP replaces n! with n·2ⁿ⁻¹:** for 12 tables, the left-deep DP estimated 4,095 subsets and tried 24,564 joins, where 479,001,600 orders exist. For 10 tables, trying all 3,628,800 orders took 1,730–1,923 ms; the left-deep DP found the same cost in 622–1,092 µs and the bushy DP in 784–1,008 µs. For 14 tables, left-deep DP took 7,539–9,026 µs and bushy DP 63,638–86,835 µs.
  - **A plan cache across 8 threads:** check-then-put built 436–440 plans for 400 queries (and handed out as many different plan objects), wasting work and breaking "one plan per query"; `computeIfAbsent` and a single lock each built exactly 400. In all 7 runs, though, `computeIfAbsent` was slower than check-then-put (92–166 against 70–92 ms), and the single lock slowest (417–602 ms).
- Builds on low-level design [Day 55](day-55-b-plus-tree-index.md) (the index an access path could use), [Day 58](day-58-query-executor.md) (the executor that runs the plan chosen here) and [Day 5](day-05-concurrency-in-lld.md) (shared state between threads).

---

## 1. Words you need today
> **In one line:** an optimizer estimates how many rows each step produces, adds them up as a cost, and searches for the cheapest order of joins.
>
> **Picture:** planning a road trip through several towns: the order you visit them in changes the total distance far more than how fast you drive.

- **Logical plan / physical plan:** what to compute (join A, B and C where …) against how (which order, which join algorithm, which index). Today chooses the **join order**, the biggest single decision, as I know it.
- **Cardinality:** the number of rows a table or an intermediate result has. **Base cardinality:** rows in the table. **Filter selectivity:** the fraction a `WHERE` condition on that table keeps (0.1 keeps 10%).
- **Join predicate / edge:** a condition such as `A.id = B.a_id`; the **join graph** has a node per table and an edge per predicate. **Edge selectivity:** the fraction of the cross product the predicate keeps; for a key–foreign-key join it is about 1 / (rows in the key's table).
- **Independence assumption:** the estimate for a set of tables is the product of their sizes, their filter selectivities and the selectivities of every edge inside the set, as if no condition were correlated with another. This is the classic textbook estimate, and the main reason real estimates go wrong, as I know it.
- **Cross product:** joining two sets with no edge between them; every row pairs with every row.
- **C_out:** a simple cost model: the sum of the sizes of every intermediate and final join result. It ignores join algorithms and I/O, but it ranks orders well enough to show the search problem, as I know it from the literature.
- **Left-deep plan:** each join has a base table as its right input, so the plan is an order of tables: ((A⋈B)⋈C)⋈D. **Bushy plan:** any binary tree, for example (A⋈B)⋈(C⋈D).
- **Selinger (System R) optimization:** dynamic programming over subsets of tables, keeping the best plan for each subset, named after Patricia Selinger's 1979 System R paper, as I know it.
- **Plan cache:** remembers the chosen plan for a query so that repeated queries skip optimization.

## 2. Requirements
> **In one line:** return the cheapest plan the cost model can see, in time far below n!, the same plan every time, and never a stale one.
>
> **Picture:** the trip planner's brief.

**Functional:**
- Input: tables with base cardinalities and filter selectivities, and join edges with selectivities.
- Estimate the cardinality of any set of tables (independence assumption).
- Produce four plans: as written, greedy, best left-deep (DP), and best bushy (DP); each with its row estimate and its C_out cost.
- Optionally avoid cross products: use one only when no remaining table connects to what has been joined so far (a disconnected query must still get a plan).
- Equal costs keep the first plan tried, so output is deterministic.
- A plan cache returns the same plan object for the same query and statistics, and replans when the statistics change.

**Non-functional:**
- Left-deep DP in O(n·2ⁿ) joins tried; bushy DP in O(3ⁿ) splits; each subset's size estimated once (memoised).
- Planning a 10-table query must take milliseconds, not seconds; section 10 measures it.
- The plan cache is shared by request threads: each query should be planned once and every caller should get the same plan.

## 3. Entities and responsibilities
> **In one line:** a query holds statistics, a plan is an immutable tree, an optimizer searches, a cache remembers, and a model checks.
>
> **Picture:** the map with distances, a route card, the planner, the planner's notebook of past trips, and an inspector who tries every route by hand.

- **`Query`:** table names, `card[]`, `fsel[]`, and a symmetric matrix `sel[i][j]` (0 means no edge). `shape()` is the query's text: the tables and which pairs are joined. `stats()` is the numbers.
- **`Plan`:** an immutable binary tree; `set` is a bitmask of its tables (bit i for table i), `rows` its estimate and `cost` its C_out. `show()` prints it; `crosses()` counts joins without an edge.
- **`Opt`:** the optimizer: `card` (the estimate, memoised per query), `join` (cost of combining two plans), `extendOk` (the cross-product rule), and the four strategies `naive`, `greedy`, `leftDeep`, `bushy`. Its small hook methods (`useFilters`, `edgeCounts`, `better`, …) exist so that each mutant overrides exactly one decision.
- **`PlanCache`:** a `ConcurrentHashMap` from `shape | stats` to a plan, filled with `computeIfAbsent`.
- **The model (`sizeOf`, `bruteLeftDeep`, `allBushy`, `greedyModel`, `recost`):** written separately from `Opt`, without memo or DP: it tries every permutation, every tree, and recomputes costs from the definition.

## 4. The flow of optimizing a query
> **In one line:** estimate the single tables, then build up best plans for larger and larger sets until the set of all tables.
>
> **Picture:** filling a table of best routes for every group of towns, smallest groups first, each built from routes already in the table.

1. **Leaves:** for each table i, a plan with `rows = card[i] × fsel[i]` and cost 0 (scanning is not counted in C_out).
2. **Left-deep DP:** for every subset S of two or more tables, in increasing bitmask order (so every proper subset comes first), try each table t in S as the **last** join: `best[S − t] ⋈ t`, costing `best[S − t].cost + rows(S)`. Keep the cheapest. Skip t if the cross-product rule forbids it.
3. **Bushy DP:** for every subset S, try every split into two non-empty halves S1 and S2 (each split once: S1 holds S's lowest table), costing `best[S1].cost + best[S2].cost + rows(S)`. When avoiding cross products and S is connected, skip splits with no edge between the halves.
4. **Answer:** `best[all tables]`.
5. **Greedy (for comparison):** start from the smallest table; repeatedly add the table that gives the smallest next result.
6. **Cache:** before optimizing, look up `shape | stats`; on a miss, optimize and store.

Note that `rows(S)` doesn't depend on the order: under independence, the size of joining a set is the same whichever way you join it. Only the **intermediate** sizes differ, which is why order changes the cost and not the answer.

## 5. APIs
> **In one line:** a handful of methods, each with one job.
>
> **Picture:** the buttons on the planner's desk.

```java
Query  new Query(String[] name, double[] card, double[] fsel); Query edge(int i, int j, double sel)
double Opt.card(Query q, int S)              // estimated rows of the tables in bitmask S
Plan   Opt.naive(Query q)                    // ((T0 ⋈ T1) ⋈ T2) … as written
Plan   Opt.greedy(Query q, boolean avoid)    // smallest table, then smallest next result
Plan   Opt.leftDeep(Query q, boolean avoid)  // Selinger DP over subsets
Plan   Opt.bushy(Query q, boolean avoid)     // DP over subsets and their splits
Plan   PlanCache.get(Query q, Opt o)         // plan once per shape and statistics
```

## 6. The key design decisions
> **In one line:** every decision below is guarded by a planted bug that the tests and the model catch.
>
> **Picture:** the planner's rules, each with an example of what breaks without it.

| Decision | Mutant that breaks it | Killed by tests | Random queries failed (of 2,000) |
|---|---|---|---|
| A table's estimate includes its filter selectivity | `IgnoreFilter` | 1 | 1,888 |
| Only edges with **both** ends inside the set count | `EdgesOutside` (one end is enough) | 2, 3, 4, 5, 6, 7, 10 | 1,580 |
| The DP keeps the cheapest candidate, not the first | `DPKeepsFirst` | 4 | 1,234 |
| Greedy picks by the next **intermediate** size, not the next table's size | `GreedyByBaseSize` | 6 | 850 |
| Cross products are avoided when asked | `CrossAllowed` | 7 | 180 |
| Bushy DP tries every split, not only "one table on one side" | `BushyLeftOnly` | 5 | 205 |
| Ties keep the first plan tried (`<`, not `<=`) | `TieLastIndex` | 6, 9 | 591 |
| The cache key includes the statistics | `CacheKeyIgnoresStats` | 12 | 1,998 |

- `EdgesOutside` fails seven tests because it shrinks almost every estimate: an edge with one end in the set multiplies by its selectivity even though its other table isn't joined yet.
- `TieLastIndex` also fails test 6 because greedy's second step is a tie (A⋈B and A⋈C both give 1,000 rows); keeping the last tied candidate picks C and ends at a worse plan.
- `BushyLeftOnly` is a left-deep DP in disguise; the model catches it only on the 205 queries where a bushy tree is strictly cheaper.
- `CacheKeyIgnoresStats` fails nearly every random run because each run grows one table's statistics 1,000-fold and expects a new optimal plan.
- **Why a bitmask for sets:** subsets of n ≤ 30 tables fit in an `int`; `S & ~(1 << t)` removes a table, `(S1 − 1) & S` walks all subsets of S, and an array indexed by S is the DP table. Real optimizers use the same idea, as I know it.
- **Why memoise estimates:** the DP asks for `rows(S)` many times; test 8 checks that each of 31 subsets of 5 tables is computed exactly once.
- **Why C_out:** it is order-sensitive and needs no physical details, so the search algorithms can be compared. A real optimizer adds per-algorithm costs (hash, merge, nested loop, index) and I/O, but the search is the same, as I know it.

## 7. The full program
> **In one line:** the estimates, four strategies, a plan cache, eight mutants, the exhaustive model, random queries, 12 tests and a demo.
>
> **Picture:** the trip planner, built and inspected.

```java
import java.util.*;
import java.util.concurrent.*;

public class QueryOptimizer {                                                   // a cost-based join-order optimizer: estimates, greedy, Selinger DP (left-deep), bushy DP, a plan cache; 12 tests, 8 mutants, a model
    static final class Query {
        final String[] name; final double[] card, fsel; final double[][] sel;   // sel[i][j] > 0 means an edge (a join predicate) with that selectivity
        Query(String[] name, double[] card, double[] fsel) { this.name = name; this.card = card; this.fsel = fsel; sel = new double[name.length][name.length]; }
        Query edge(int i, int j, double s) { sel[i][j] = sel[j][i] = s; return this; }
        int n() { return name.length; }
        String shape() { StringBuilder b = new StringBuilder(String.join(",", name)); for (int i = 0; i < n(); i++) for (int j = i + 1; j < n(); j++) if (sel[i][j] > 0) b.append(";").append(i).append("-").append(j); return b.toString(); }
        String stats() { return Arrays.toString(card) + Arrays.toString(fsel) + Arrays.deepToString(sel); }
    }
    static final class Plan {
        final int set; final Plan l, r; final int leaf; final double rows, cost;
        Plan(int set, Plan l, Plan r, int leaf, double rows, double cost) { this.set = set; this.l = l; this.r = r; this.leaf = leaf; this.rows = rows; this.cost = cost; }
        String show(Query q) { return l == null ? q.name[leaf] : "(" + l.show(q) + "⋈" + r.show(q) + ")"; }
        boolean hasCross(Query q) { return crosses(q) > 0; }
        int crosses(Query q) { return l == null ? 0 : (Opt.linked(q, l.set, r.set) ? 0 : 1) + l.crosses(q) + r.crosses(q); }
    }

    static class Opt {
        int estimates, tried;                                                   // set sizes actually computed (memo misses); joins the left-deep DP tried
        final Map<Integer, Double> memo = new HashMap<>(); Query memoFor;      // the memo belongs to one query
        // ---- hooks the mutants override ----
        boolean useFilters() { return true; }
        boolean edgeCounts(int S, int i, int j) { return (S >> i & 1) == 1 && (S >> j & 1) == 1; }   // only edges with both ends inside the set
        boolean better(double c, double best) { return c < best; }              // ties keep the first candidate tried
        boolean keepBest() { return true; }
        double greedyKey(Query q, int S, int t) { return card(q, S | 1 << t); } // greedy: the next table that gives the smallest intermediate
        boolean avoidHonoured() { return true; }
        boolean bushySplit(int S1, int S2) { return true; }

        double card(Query q, int S) {                                           // independence assumption: product of sizes, filters and edge selectivities
            if (q != memoFor) { memo.clear(); memoFor = q; }
            Double m = memo.get(S); if (m != null) return m;
            estimates++; double c = 1;
            for (int i = 0; i < q.n(); i++) if ((S >> i & 1) == 1) c *= q.card[i] * (useFilters() ? q.fsel[i] : 1);
            for (int i = 0; i < q.n(); i++) for (int j = i + 1; j < q.n(); j++) if (q.sel[i][j] > 0 && edgeCounts(S, i, j)) c *= q.sel[i][j];
            memo.put(S, c); return c;
        }
        static boolean linked(Query q, int A, int B) {
            for (int i = 0; i < q.n(); i++) if ((A >> i & 1) == 1) for (int j = 0; j < q.n(); j++) if ((B >> j & 1) == 1 && q.sel[i][j] > 0) return true;
            return false;
        }
        static boolean connected(Query q, int S) {                              // is the join graph restricted to S connected?
            int seen = Integer.lowestOneBit(S), grow = seen;
            while (grow != 0) { int next = 0; for (int j = 0; j < q.n(); j++) if ((S >> j & 1) == 1 && (seen >> j & 1) == 0 && linked(q, grow, 1 << j)) next |= 1 << j; seen |= next; grow = next; }
            return seen == S;
        }
        Plan leaf(Query q, int i) { return new Plan(1 << i, null, null, i, card(q, 1 << i), 0); }
        Plan join(Query q, Plan a, Plan b) { double rows = card(q, a.set | b.set); return new Plan(a.set | b.set, a, b, -1, rows, a.cost + b.cost + rows); }  // C_out: every join's output counts once
        boolean extendOk(Query q, int S, int t, boolean avoid) {                // a cross product only when nothing left connects to S
            if (!avoid || !avoidHonoured() || linked(q, S, 1 << t)) return true;
            int rest = (1 << q.n()) - 1 & ~S; return !linked(q, S, rest);
        }

        Plan naive(Query q) { Plan p = leaf(q, 0); for (int i = 1; i < q.n(); i++) p = join(q, p, leaf(q, i)); return p; }

        Plan greedy(Query q, boolean avoid) {
            int start = 0; for (int i = 1; i < q.n(); i++) if (better(card(q, 1 << i), card(q, 1 << start))) start = i;
            Plan p = leaf(q, start);
            while (p.set != (1 << q.n()) - 1) {
                int pick = -1; double best = Double.MAX_VALUE;
                for (int t = 0; t < q.n(); t++) if ((p.set >> t & 1) == 0 && extendOk(q, p.set, t, avoid)) { double k = greedyKey(q, p.set, t); if (pick < 0 || better(k, best)) { best = k; pick = t; } }
                p = join(q, p, leaf(q, pick));
            }
            return p;
        }

        Plan leftDeep(Query q, boolean avoid) {                                 // Selinger: best[S] = min over t in S of best[S - t] ⋈ t
            int full = (1 << q.n()) - 1; Plan[] best = new Plan[full + 1];
            for (int i = 0; i < q.n(); i++) best[1 << i] = leaf(q, i);
            for (int S = 1; S <= full; S++) {
                if (Integer.bitCount(S) < 2) continue;
                for (int t = q.n() - 1; t >= 0; t--) {                          // the highest table joined last first, so ties give the order as written
                    if ((S >> t & 1) == 0) continue; int rest = S & ~(1 << t);
                    if (best[rest] == null || !extendOk(q, rest, t, avoid)) continue;
                    Plan c = join(q, best[rest], leaf(q, t)); tried++;
                    if (best[S] == null || (keepBest() ? better(c.cost, best[S].cost) : false)) best[S] = c;
                }
            }
            return best[full];
        }

        Plan bushy(Query q, boolean avoid) {                                    // best[S] = min over splits S1 | S2 of best[S1] ⋈ best[S2]
            int full = (1 << q.n()) - 1; Plan[] best = new Plan[full + 1];
            for (int i = 0; i < q.n(); i++) best[1 << i] = leaf(q, i);
            for (int S = 1; S <= full; S++) {
                if (Integer.bitCount(S) < 2) continue;
                boolean needLink = avoid && avoidHonoured() && connected(q, S);
                int low = Integer.lowestOneBit(S);
                for (int S1 = (S - 1) & S; S1 > 0; S1 = (S1 - 1) & S) {         // each unordered split once: S1 holds the lowest table
                    int S2 = S ^ S1; if ((S1 & low) == 0 || !bushySplit(S1, S2)) continue;
                    if (best[S1] == null || best[S2] == null || (needLink && !linked(q, S1, S2))) continue;
                    Plan c = join(q, best[S1], best[S2]);
                    if (best[S] == null || better(c.cost, best[S].cost)) best[S] = c;
                }
            }
            return best[full];
        }
        String cacheKey(Query q) { return q.shape() + "|" + q.stats(); }
    }

    static final class PlanCache {                                              // shared by request threads; the plan depends on the statistics, not only the SQL
        final ConcurrentHashMap<String, Plan> m = new ConcurrentHashMap<>(); final Opt keyer; int built;
        PlanCache(Opt keyer) { this.keyer = keyer; }
        Plan get(Query q, Opt o) { return m.computeIfAbsent(keyer.cacheKey(q), k -> { built++; return o.bushy(q, true); }); }
    }

    // ---- planted bugs (mutants) ----
    static class IgnoreFilter extends Opt { boolean useFilters() { return false; } }
    static class EdgesOutside extends Opt { boolean edgeCounts(int S, int i, int j) { return (S >> i & 1) == 1 || (S >> j & 1) == 1; } }
    static class DPKeepsFirst extends Opt { boolean keepBest() { return false; } }
    static class GreedyByBaseSize extends Opt { double greedyKey(Query q, int S, int t) { return q.card[t]; } }
    static class CrossAllowed extends Opt { boolean avoidHonoured() { return false; } }
    static class BushyLeftOnly extends Opt { boolean bushySplit(int S1, int S2) { return Integer.bitCount(S1) == 1 || Integer.bitCount(S2) == 1; } }
    static class TieLastIndex extends Opt { boolean better(double c, double best) { return c <= best; } }
    static class CacheKeyIgnoresStats extends Opt { String cacheKey(Query q) { return q.shape(); } }
    interface Maker { Opt make(); }

    // ---- the model: exhaustive search, sizes computed from the definition each time ----
    static double sizeOf(Query q, int S) {
        double c = 1;
        for (int i = 0; i < q.n(); i++) if ((S >> i & 1) == 1) c *= q.card[i] * q.fsel[i];
        for (int i = 0; i < q.n(); i++) for (int j = i + 1; j < q.n(); j++) if (q.sel[i][j] > 0 && (S >> i & 1) == 1 && (S >> j & 1) == 1) c *= q.sel[i][j];
        return c;
    }
    static double bruteLeftDeep(Query q, boolean avoid) {                      // every permutation that follows the cross-product rule
        double[] best = {Double.MAX_VALUE}; permute(q, avoid, new int[q.n()], 0, 0, best); return best[0];
    }
    static void permute(Query q, boolean avoid, int[] order, int k, int used, double[] best) {
        if (k == q.n()) { double c = 0; int S = 1 << order[0]; for (int i = 1; i < k; i++) { S |= 1 << order[i]; c += sizeOf(q, S); } best[0] = Math.min(best[0], c); return; }
        for (int t = 0; t < q.n(); t++) {
            if ((used >> t & 1) == 1) continue;
            if (k > 0 && avoid && !Opt.linked(q, used, 1 << t) && Opt.linked(q, used, ((1 << q.n()) - 1) & ~used)) continue;
            order[k] = t; permute(q, avoid, order, k + 1, used | 1 << t, best);
        }
    }
    static List<Double> allBushy(Query q, int S, boolean avoid) {              // the cost of every tree over S (n <= 5)
        List<Double> out = new ArrayList<>();
        if (Integer.bitCount(S) == 1) { out.add(0.0); return out; }
        boolean needLink = avoid && Opt.connected(q, S);
        for (int S1 = (S - 1) & S; S1 > 0; S1 = (S1 - 1) & S) {
            int S2 = S ^ S1; if (needLink && !Opt.linked(q, S1, S2)) continue;
            for (double a : allBushy(q, S1, avoid)) for (double b : allBushy(q, S2, avoid)) out.add(a + b + sizeOf(q, S));
        }
        return out;
    }
    static String greedyModel(Query q, boolean avoid) {                       // greedy by its definition: smallest table first, then the smallest next result; ties to the lowest index
        int n = q.n(), start = 0; for (int i = 1; i < n; i++) if (sizeOf(q, 1 << i) < sizeOf(q, 1 << start)) start = i;
        int S = 1 << start; String p = q.name[start];
        for (int k = 1; k < n; k++) {
            int pick = -1;
            for (int t = 0; t < n; t++) {
                if ((S >> t & 1) == 1) continue;
                if (avoid && !Opt.linked(q, S, 1 << t) && Opt.linked(q, S, ((1 << n) - 1) & ~S)) continue;
                if (pick < 0 || sizeOf(q, S | 1 << t) < sizeOf(q, S | 1 << pick)) pick = t;
            }
            S |= 1 << pick; p = "(" + p + "⋈" + q.name[pick] + ")";
        }
        return p;
    }
    static double recost(Query q, Plan p) { return p.l == null ? 0 : recost(q, p.l) + recost(q, p.r) + sizeOf(q, p.set); }
    static boolean close(double a, double b) { return Math.abs(a - b) <= 1e-9 * Math.max(1, Math.max(Math.abs(a), Math.abs(b))); }

    static Query randomQuery(Random r, int maxN) {
        int n = 2 + r.nextInt(maxN - 1); String[] nm = new String[n]; double[] c = new double[n], f = new double[n];
        for (int i = 0; i < n; i++) { nm[i] = String.valueOf((char) ('A' + i)); c[i] = new double[]{10, 100, 1000, 1e4, 1e5, 1e6}[r.nextInt(6)]; f[i] = new double[]{1, 1, 0.5, 0.1, 0.01}[r.nextInt(5)]; }
        Query q = new Query(nm, c, f);
        int shape = r.nextInt(4);                                               // chain, star, random tree plus extra edges, or a random (maybe disconnected) graph
        for (int i = 1; i < n; i++) {
            int j = shape == 0 ? i - 1 : shape == 1 ? 0 : r.nextInt(i);
            if (shape < 3 || r.nextInt(3) > 0) q.edge(i, j, new double[]{1e-1, 1e-2, 1e-3, 1e-4, 1e-5, 1.0 / c[i]}[r.nextInt(6)]);
        }
        if (shape == 2) for (int k = 0; k < 2; k++) { int a = r.nextInt(n), b = r.nextInt(n); if (a != b && q.sel[a][b] == 0) q.edge(a, b, 0.01); }
        return q;
    }
    static boolean randomRun(Maker mk, long seed) {
        Random r = new Random(seed); Query q = randomQuery(r, 6); boolean avoid = r.nextBoolean();
        Opt o = mk.make(); Plan ld = o.leftDeep(q, avoid), gr = o.greedy(q, avoid), nv = o.naive(q);
        boolean ok = close(ld.cost, bruteLeftDeep(q, avoid)) && close(ld.cost, recost(q, ld)) && close(gr.cost, recost(q, gr)) && close(nv.cost, recost(q, nv));
        ok &= gr.cost >= ld.cost * (1 - 1e-9) && Integer.bitCount(ld.set) == q.n() && gr.show(q).equals(greedyModel(q, avoid));
        boolean conn = Opt.connected(q, (1 << q.n()) - 1);
        if (avoid && conn) ok &= !ld.hasCross(q) && !gr.hasCross(q);
        if (q.n() <= 5) { Opt o2 = mk.make(); Plan b = o2.bushy(q, avoid); ok &= close(b.cost, Collections.min(allBushy(q, (1 << q.n()) - 1, avoid))) && close(b.cost, recost(q, b));
            if (!avoid || conn) ok &= b.cost <= ld.cost * (1 + 1e-9); }
        Opt o3 = mk.make(); PlanCache pc = new PlanCache(o3); Plan p1 = pc.get(q, o3);
        Query q2 = new Query(q.name, q.card.clone(), q.fsel.clone()); for (int i = 0; i < q.n(); i++) q2.sel[i] = q.sel[i].clone();
        q2.card[r.nextInt(q.n())] *= 1000;                                       // the statistics change: the cached plan must not be reused
        Plan p2 = pc.get(q2, o3); Opt fresh = new Opt();
        ok &= pc.get(q, o3) == p1 && close(p2.cost, fresh.bushy(q2, true).cost);
        return ok;
    }

    // ---- tests ----
    static int passed, failed; static boolean quiet;
    static void check(String name, boolean ok) { if (ok) passed++; else { failed++; if (!quiet) System.out.println("  FAIL " + name); } }
    static Query q(String names, double... card) { String[] n = names.split(""); double[] f = new double[n.length]; Arrays.fill(f, 1); return new Query(n, card, f); }
    static boolean suite(Maker mk) {
        int f0 = failed;
        { Query a = q("AB", 1000, 500); a.fsel[0] = 0.1; Opt o = mk.make(); check("1 a table's estimate includes its filter (1,000 x 0.1 = 100)", close(o.card(a, 1), 100)); }
        { Query a = q("ABC", 1000, 500, 20).edge(0, 1, 0.002); Opt o = mk.make(); check("2 a join's estimate uses only edges inside the set (1,000 x 500 x 0.002 = 1,000)", close(o.card(a, 0b011), 1000) && close(o.card(a, 0b001), 1000)); }
        { Query a = q("ABC", 1000, 500, 20).edge(0, 1, 0.002); Opt o = mk.make(); check("3 two tables without an edge multiply (500 x 20 = 10,000)", close(o.card(a, 0b110), 10_000)); }
        { Query a = q("ABCDE", 1e5, 1e3, 1e4, 10, 1e6).edge(0, 1, 1e-3).edge(1, 2, 1e-4).edge(2, 3, 0.1).edge(0, 4, 1e-6).edge(3, 4, 1e-2); Opt o = mk.make();
          check("4 Selinger DP finds the cheapest left-deep order (checked against all 120 orders)", close(o.leftDeep(a, false).cost, bruteLeftDeep(a, false))); }
        { Query a = q("ABCD", 1000, 1000, 1000, 1000).edge(0, 1, 0.001).edge(1, 2, 0.01).edge(2, 3, 0.001); Opt o = mk.make();
          Plan b = o.bushy(a, true), l = new Opt().leftDeep(a, true);
          check("5 bushy beats left-deep on two selective pairs: (A⋈B)⋈(C⋈D) costs 12,000 against 21,000", close(b.cost, 12_000) && close(l.cost, 21_000) && b.show(a).equals("((A⋈B)⋈(C⋈D))")); }
        { Query a = q("ABCD", 10, 1000, 100, 1000).edge(0, 1, 0.1).edge(0, 2, 1).edge(1, 3, 1e-4); Opt o = mk.make(); Plan g = o.greedy(a, true), d = new Opt().leftDeep(a, true);
          check("6 greedy (smallest next intermediate) is worse than DP here: 11,100 against 10,200", close(g.cost, 11_100) && close(d.cost, 10_200)); }
        { Query a = q("ABC", 10, 1e6, 10).edge(0, 1, 1e-4).edge(1, 2, 1e-4); Opt o = mk.make(); Plan with = new Opt().leftDeep(a, false), without = o.leftDeep(a, true);
          check("7 avoiding cross products: A×C first is cheaper (101) but is skipped when avoided (1,001)", close(with.cost, 101) && with.hasCross(a) && close(without.cost, 1001) && !without.hasCross(a)); }
        { Query a = q("ABCDE", 10, 20, 30, 40, 50).edge(0, 1, 0.1).edge(1, 2, 0.1).edge(2, 3, 0.1).edge(3, 4, 0.1); Opt o = mk.make(); o.leftDeep(a, false);
          check("8 the DP estimates each of the 31 subsets once (memoised)", o.estimates == 31); }
        { Query a = q("ABC", 100, 100, 100).edge(0, 1, 0.01).edge(1, 2, 0.01).edge(0, 2, 0.01); Opt o = mk.make();
          check("9 equal costs keep the first plan tried: ((A⋈B)⋈C) from both DP and greedy", o.leftDeep(a, true).show(a).equals("((A⋈B)⋈C)") && o.greedy(a, true).show(a).equals("((A⋈B)⋈C)")); }
        { Query a = q("ABC", 100, 200, 300).edge(0, 1, 0.01).edge(1, 2, 0.001); Opt o = mk.make(); Plan p = o.naive(a);
          check("10 C_out counts each join output once: 200 + 60 = 260", close(p.cost, 260) && close(p.rows, 60)); }
        { Query a = q("ABCD", 10, 20, 30, 40).edge(0, 1, 0.1).edge(2, 3, 0.1); Opt o = mk.make(); Plan p = o.leftDeep(a, true), g = o.greedy(a, true);
          check("11 a disconnected query still gets a plan, with exactly the one cross product it needs", p != null && g != null && Integer.bitCount(p.set) == 4 && close(p.rows, 2400) && p.crosses(a) == 1 && g.crosses(a) == 1); }
        { Query a = q("AB", 10, 1000).edge(0, 1, 0.01); Opt o = mk.make(); PlanCache pc = new PlanCache(o); Plan p1 = pc.get(a, o), p1b = pc.get(a, o);
          Query b = q("AB", 1e6, 1000).edge(0, 1, 0.01); Plan p2 = pc.get(b, o);
          check("12 the plan cache reuses a plan for the same statistics and replans when they change", p1 == p1b && p2 != p1 && close(p2.rows, 1e7) && pc.built == 2); }
        return failed == f0;
    }

    public static void main(String[] args) {
        System.out.println("tests on the real design:"); suite(Opt::new); System.out.println("  " + passed + " passed, " + failed + " failed");
        Map<String, Maker> muts = new LinkedHashMap<>();
        muts.put("IgnoreFilter", IgnoreFilter::new); muts.put("EdgesOutside", EdgesOutside::new); muts.put("DPKeepsFirst", DPKeepsFirst::new); muts.put("GreedyByBaseSize", GreedyByBaseSize::new);
        muts.put("CrossAllowed", CrossAllowed::new); muts.put("BushyLeftOnly", BushyLeftOnly::new); muts.put("TieLastIndex", TieLastIndex::new); muts.put("CacheKeyIgnoresStats", CacheKeyIgnoresStats::new);
        System.out.println("mutants (each must be killed by the 12 tests):");
        int killed = 0; StringBuilder alone = new StringBuilder(); quiet = true;
        for (var mu : muts.entrySet()) {
            int ps = passed, fl = failed; boolean survived; String crash = "";
            try { survived = suite(mu.getValue()); } catch (RuntimeException ex) { survived = false; crash = ", then " + ex.getClass().getSimpleName() + " stopped the suite"; }
            int fails = failed - fl; passed = ps; failed = fl; if (!survived) killed++;
            System.out.println("  " + mu.getKey() + ": " + (survived ? "SURVIVED" : "killed (" + fails + " failing test" + (fails == 1 ? "" : "s") + crash + ")"));
            int bad = 0; for (long sd = 1; sd <= 2_000; sd++) { try { if (!randomRun(mu.getValue(), sd)) bad++; } catch (RuntimeException ex) { bad++; } }
            alone.append(String.format("  %-22s fails %,d of 2,000 random queries%n", mu.getKey(), bad));
        }
        System.out.println("  " + killed + "/" + muts.size() + " mutants killed");
        System.out.println("random queries against the model alone (exhaustive search over orders and trees; no hand-written test):"); System.out.print(alone);
        int realBad = 0; for (long sd = 1; sd <= 2_000; sd++) if (!randomRun(Opt::new, sd)) realBad++;
        System.out.println("  real design            fails " + realBad + " of 2,000 random queries");
        demo();
    }
    static void demo() {
        System.out.println("how far from the best are simpler strategies? 5,000 random queries of 2 to 8 tables, cross products avoided:");
        Random r = new Random(5959); int n = 5000, bushyWins = 0, greedyOff = 0; double[] worst = new double[3]; double[] logSum = new double[3];
        for (int i = 0; i < n; i++) {
            Query qq = randomQuery(r, 8); Opt o = new Opt(); double best = o.bushy(qq, true).cost; if (best == 0) continue;
            double[] c = {o.naive(qq).cost, o.greedy(qq, true).cost, o.leftDeep(qq, true).cost};
            for (int k = 0; k < 3; k++) { double ratio = c[k] / best; worst[k] = Math.max(worst[k], ratio); logSum[k] += Math.log(ratio); }
            if (c[2] > best * (1 + 1e-9)) bushyWins++; if (c[1] > c[2] * (1 + 1e-9)) greedyOff++;
        }
        String[] nm = {"as written (naive)", "greedy", "left-deep DP"};
        for (int k = 0; k < 3; k++) System.out.printf("  %-20s cost / best bushy: geometric mean %,.2f, worst %,.3g%n", nm[k], Math.exp(logSum[k] / n), worst[k]);
        System.out.printf("  bushy was strictly cheaper than left-deep in %,d of %,d; greedy was worse than left-deep DP in %,d%n", bushyWins, n, greedyOff);
        System.out.println("work: plans the DP considers against orders an exhaustive search tries");
        for (int k = 4; k <= 12; k += 4) {
            Query qq = q("ABCDEFGHIJKL".substring(0, k), new double[k]); Arrays.fill(qq.card, 100); for (int i = 1; i < k; i++) qq.edge(i, i - 1, 0.01);
            Opt o = new Opt(); o.leftDeep(qq, false); long perms = 1; for (int i = 2; i <= k; i++) perms *= i;
            System.out.printf("  %2d tables: left-deep DP estimated %,d subsets and tried %,d joins; %,d orders exist%n", k, o.estimates, o.tried, perms);
        }
    }
}
```

Real output (JDK 21):

```text
tests on the real design:
  12 passed, 0 failed
mutants (each must be killed by the 12 tests):
  IgnoreFilter: killed (1 failing test)
  EdgesOutside: killed (7 failing tests)
  DPKeepsFirst: killed (1 failing test)
  GreedyByBaseSize: killed (1 failing test)
  CrossAllowed: killed (1 failing test)
  BushyLeftOnly: killed (1 failing test)
  TieLastIndex: killed (2 failing tests)
  CacheKeyIgnoresStats: killed (1 failing test)
  8/8 mutants killed
random queries against the model alone (exhaustive search over orders and trees; no hand-written test):
  IgnoreFilter           fails 1,888 of 2,000 random queries
  EdgesOutside           fails 1,580 of 2,000 random queries
  DPKeepsFirst           fails 1,234 of 2,000 random queries
  GreedyByBaseSize       fails 850 of 2,000 random queries
  CrossAllowed           fails 180 of 2,000 random queries
  BushyLeftOnly          fails 205 of 2,000 random queries
  TieLastIndex           fails 591 of 2,000 random queries
  CacheKeyIgnoresStats   fails 1,998 of 2,000 random queries
  real design            fails 0 of 2,000 random queries
how far from the best are simpler strategies? 5,000 random queries of 2 to 8 tables, cross products avoided:
  as written (naive)   cost / best bushy: geometric mean 36.27, worst 6.12e+13
  greedy               cost / best bushy: geometric mean 2.06, worst 1.96e+09
  left-deep DP         cost / best bushy: geometric mean 1.22, worst 4.52e+05
  bushy was strictly cheaper than left-deep in 1,197 of 5,000; greedy was worse than left-deep DP in 1,344
work: plans the DP considers against orders an exhaustive search tries
   4 tables: left-deep DP estimated 15 subsets and tried 28 joins; 24 orders exist
   8 tables: left-deep DP estimated 255 subsets and tried 1,016 joins; 40,320 orders exist
  12 tables: left-deep DP estimated 4,095 subsets and tried 24,564 joins; 479,001,600 orders exist
```

## 8. How the built-in pieces work inside
> **In one line:** what the JDK and real databases do in the same places, as I know them.
>
> **Picture:** the real planners this one imitates.

- **`Integer.lowestOneBit`, `bitCount`** and the `(S1 − 1) & S` trick enumerate subsets with plain integer arithmetic; no collections are allocated in the DP's inner loop.
- **`HashMap<Integer, Double>`** is the memo; it boxes keys and values, which is fine for a lesson. An array of 2ⁿ doubles would be faster.
- **`ConcurrentHashMap.computeIfAbsent`** runs the function at most once per key and makes other callers for that key wait, as the JDK documents; the function must be short and must not touch the map. Section 10 measures what that waiting costs.
- **PostgreSQL**, as I know it, uses dynamic programming over join sets (bushy, avoiding cross products when it can) up to `geqo_threshold` tables (12 by default) and a genetic search above that; and `join_collapse_limit` keeps the written order beyond 8 tables.
- **Statistics:** real systems keep per-column histograms, most-common values and distinct counts (`ANALYZE`), and still assume independence between columns unless told otherwise (PostgreSQL's extended statistics), as I know it.
- **Plan caches:** prepared statements (PostgreSQL), and SQL Server's plan cache keyed by query text, replan when statistics change or the schema changes, as I know them; a cache keyed only by text would keep a plan made for a tiny table after the table has grown.

## 9. Dry run of three tests
> **In one line:** trace a bushy win, a greedy miss and the cross-product rule, and each mutant's failure is plain.
>
> **Picture:** three trips planned by hand.

**Test 5 (a bushy plan beats every left-deep one):**
1. A, B, C and D have 1,000 rows each; A–B keeps 0.001, B–C 0.01, C–D 0.001.
2. Pairs: A⋈B = 1,000 × 1,000 × 0.001 = 1,000; C⋈D = 1,000; B⋈C = 10,000. All four: 10¹² × 0.001 × 0.01 × 0.001 = 10,000.
3. Bushy: (A⋈B) ⋈ (C⋈D) costs 1,000 + 1,000 + 10,000 = **12,000**.
4. Every left-deep order must grow a single chain, so it always has a three-table intermediate, and the smallest one (A, B, C or B, C, D) has 10,000 rows. The DP's choice, ((A⋈B)⋈C)⋈D, costs 1,000 + 10,000 + 10,000 = **21,000**; other orders tie with it, and none is cheaper.
5. Mutant `BushyLeftOnly` can only split off one table, so it also gets 21,000.

**Test 6 (greedy starts in the wrong place):**
1. A 10 rows, B 1,000, C 100, D 1,000; edges A–B 0.1, A–C 1, B–D 0.0001; cross products avoided.
2. Greedy starts at the smallest table, A. Next: A⋈B = 1,000 and A⋈C = 1,000 (a tie; the first, B, wins); D has no edge to A.
3. With A, B: adding D gives 1,000 × 1,000 × 0.0001 = 100; adding C gives 100,000. Pick D. Then C: 100 × 100 = 10,000. Cost 1,000 + 100 + 10,000 = **11,100**.
4. The DP's plan is (((B⋈D)⋈A)⋈C): B⋈D = 100, then A: 100 × 10 × 0.1 = 100, then C: 10,000. Cost **10,200**. Starting from the very selective B–D join was better, but greedy never looks there.
5. `GreedyByBaseSize` picks C (100 rows) after A: A⋈C = 1,000, then B: 100,000, then D: 10,000, a cost of 111,000. `TieLastIndex` breaks the tie in step 2 the other way and also picks C.

**Test 7 (avoiding cross products can cost more):**
1. A 10 rows, B 1,000,000, C 10; A–B and B–C keep 0.0001 each.
2. Allowing cross products: A×C = 100 rows, then B: 100 × 10⁶ × 10⁻⁸ = 1. Cost **101**.
3. Avoiding them: A⋈B = 1,000, then C: 1. Cost **1,001**.
4. So the rule is a heuristic that shrinks the search, not a law; it loses when two small tables meet a huge one, the classic star-schema case, as I know it. `CrossAllowed` returns 101 when 1,001 was asked for.

## 10. Concurrency and time: planning cost and a plan cache shared by 8 threads (timed)
> **In one line:** DP plans 10 tables in about a millisecond where trying every order takes seconds; a plan cache needs an atomic get-or-build.
>
> **Picture:** many travel agents sharing one notebook of planned trips: if two look up the same trip at once and both find nothing, both plan it.

`QORace` part A times one 10-table and one 14-table query whose join graph is a random tree (cross products allowed, so the brute force has all 10! orders to try), after one untimed warm-up pass. Part B gives 8 threads 400 different 10-table queries, each asked for 50 times in shuffled order, three ways: `get`, then build and `put` if missing; `computeIfAbsent`; and one lock around a `HashMap`. Each is measured on the second of two rounds.

```java
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class QORace {                                                           // timed: how long planning takes, and a plan cache shared by 8 threads
    static QueryOptimizer.Query chain(int n, long seed) {
        Random r = new Random(seed); String[] nm = new String[n]; double[] c = new double[n], f = new double[n];
        for (int i = 0; i < n; i++) { nm[i] = "T" + i; c[i] = Math.pow(10, 1 + r.nextInt(6)); f[i] = 1; }
        QueryOptimizer.Query q = new QueryOptimizer.Query(nm, c, f);
        for (int i = 1; i < n; i++) q.edge(i, r.nextInt(i), Math.pow(10, -1 - r.nextInt(5)));
        return q;
    }
    static long ms(long t0) { return (System.nanoTime() - t0) / 1_000_000; }
    static long us(long t0) { return (System.nanoTime() - t0) / 1_000; }

    public static void main(String[] args) throws Exception {
        System.out.println("A. Planning time for one query (a random tree of joins), cross products allowed");
        for (int warm = 0; warm < 2; warm++) {                                  // the first pass warms up the JIT and isn't printed
            QueryOptimizer.Query q10 = chain(10, 59), q14 = chain(14, 59);
            long t0 = System.nanoTime(); double brute = QueryOptimizer.bruteLeftDeep(q10, false); long tb = ms(t0);
            t0 = System.nanoTime(); QueryOptimizer.Plan ld = new QueryOptimizer.Opt().leftDeep(q10, false); long tl = us(t0);
            t0 = System.nanoTime(); QueryOptimizer.Plan bu = new QueryOptimizer.Opt().bushy(q10, false); long tbu = us(t0);
            t0 = System.nanoTime(); new QueryOptimizer.Opt().leftDeep(q14, false); long tl14 = us(t0);
            t0 = System.nanoTime(); new QueryOptimizer.Opt().bushy(q14, false); long tbu14 = us(t0);
            if (warm == 0) continue;
            System.out.printf("  10 tables: all 3,628,800 orders %,d ms; left-deep DP %,d µs (same cost: %b); bushy DP %,d µs (cost %.6g against %.6g)%n",
                    tb, tl, QueryOptimizer.close(brute, ld.cost), tbu, bu.cost, ld.cost);
            System.out.printf("  14 tables: left-deep DP %,d µs; bushy DP %,d µs; all 87,178,291,200 orders not tried%n", tl14, tbu14);
        }

        System.out.println("B. A plan cache shared by 8 threads: 400 different 10-table queries, each asked for 50 times in random order");
        List<QueryOptimizer.Query> qs = new ArrayList<>(); for (int i = 0; i < 400; i++) qs.add(chain(10, 1000 + i));
        List<Integer> asks = new ArrayList<>(); for (int i = 0; i < 400; i++) for (int k = 0; k < 50; k++) asks.add(i);
        Collections.shuffle(asks, new Random(59));
        String[] names = {"check, then put", "computeIfAbsent", "synchronized get-or-build"};
        for (int round = 0; round < 2; round++) for (int mode = 0; mode < 3; mode++) {
            ConcurrentHashMap<String, QueryOptimizer.Plan> cache = new ConcurrentHashMap<>(); Map<String, QueryOptimizer.Plan> plain = new HashMap<>();
            AtomicInteger built = new AtomicInteger(); Object lock = new Object(); Set<QueryOptimizer.Plan> distinct = ConcurrentHashMap.newKeySet();
            ExecutorService pool = Executors.newFixedThreadPool(8); AtomicInteger next = new AtomicInteger(); final int m = mode;
            ThreadLocal<QueryOptimizer.Opt> opt = ThreadLocal.withInitial(QueryOptimizer.Opt::new);   // an Opt has a memo, so one per thread
            long t0 = System.nanoTime(); List<Future<?>> fs = new ArrayList<>();
            for (int w = 0; w < 8; w++) fs.add(pool.submit(() -> {
                for (int i; (i = next.getAndIncrement()) < asks.size(); ) {
                    QueryOptimizer.Query q = qs.get(asks.get(i)); String key = opt.get().cacheKey(q); QueryOptimizer.Plan p;
                    if (m == 0) { p = cache.get(key); if (p == null) { p = opt.get().bushy(q, true); built.incrementAndGet(); cache.put(key, p); } }
                    else if (m == 1) p = cache.computeIfAbsent(key, k -> { built.incrementAndGet(); return opt.get().bushy(q, true); });
                    else synchronized (lock) { p = plain.get(key); if (p == null) { p = opt.get().bushy(q, true); built.incrementAndGet(); plain.put(key, p); } }
                    distinct.add(p);
                }
                return null; }));
            for (Future<?> f : fs) f.get(); long took = ms(t0); pool.shutdown();
            if (round == 0) continue;
            System.out.printf("  %-26s %,6d plans built for 400 queries; %,4d different plan objects handed out; %,5d ms%n", names[mode], built.get(), distinct.size(), took);
        }
    }
}
```

Real output (JDK 21):

```text
A. Planning time for one query (a random tree of joins), cross products allowed
  10 tables: all 3,628,800 orders 1,730 ms; left-deep DP 646 µs (same cost: true); bushy DP 784 µs (cost 1.00000e+17 against 1.00101e+17)
  14 tables: left-deep DP 7,689 µs; bushy DP 66,406 µs; all 87,178,291,200 orders not tried
B. A plan cache shared by 8 threads: 400 different 10-table queries, each asked for 50 times in random order
  check, then put               439 plans built for 400 queries;  439 different plan objects handed out;    72 ms
  computeIfAbsent               400 plans built for 400 queries;  400 different plan objects handed out;    92 ms
  synchronized get-or-build     400 plans built for 400 queries;  400 different plan objects handed out;   444 ms
```

What 7 runs showed:
- **Planning time:** all 3,628,800 orders of 10 tables took 1,730–1,923 ms; left-deep DP 622–1,092 µs and bushy DP 784–1,008 µs, with the same left-deep cost as the brute force in every run. For 14 tables, left-deep DP took 7,539–9,026 µs and bushy DP 63,638–86,835 µs; 14! = 87,178,291,200 orders is 24,024 times as many as 10!, so at the brute force's rate it would take at least about 12 hours, by my arithmetic (not run).
- **Bushy costs more to search:** 3ⁿ splits against n·2ⁿ⁻¹ joins, which is why some systems limit bushy search or fall back to heuristics for many tables.
- **Check, then put** built 436–440 plans for 400 queries: two threads that miss on the same key at the same moment both plan it, and the later `put` overwrites the earlier plan, so callers held different plan objects for one query. With plans that are expensive or that carry state (prepared statements, compiled code), that is both waste and a bug.
- **`computeIfAbsent`** built exactly 400 and took 92–166 ms; check-then-put took 70–92 ms. Yet in all 7 runs it was slower than check-then-put. As I understand it, a thread building a plan inside `computeIfAbsent` holds that key's bin lock for the whole build (about a millisecond for 10 tables), so other callers for that query, and for any other key that shares the bin, wait instead of building a duplicate. Waiting is the price of building once; it is usually worth paying when a plan is costly or must be unique.
- **One lock** built exactly 400 but took 417–602 ms, because every lookup, hit or miss, waits for whoever is planning.

## 11. Extensibility: likely follow-ups
> **In one line:** each follow-up adds a dimension to the plan or a better number to the estimate.
>
> **Picture:** more choices at each town, and better maps.

- **Physical operators:** cost each join three ways (Day 58's nested loop, hash, merge) and keep the best per subset; add index scans as access paths.
- **Interesting orders:** keep the best plan per subset **per output sort order** too, because a sorted result can make a later merge join or `ORDER BY` free; this was System R's key extension, as I know it.
- **Many tables:** above 12–15 tables, switch to greedy, a genetic or randomized search, or DP over a limited window; or use DPccp, which enumerates only connected subgraph pairs.
- **Better estimates:** histograms and distinct counts per column, sampling, or feedback from executed queries (actual rows against estimated).
- **Adaptive execution:** re-optimize mid-query when actual rows differ greatly from the estimate.
- **Plan cache invalidation:** key on statistics version and schema version; evict with LRU; for parameterised queries, decide between a generic plan and one per parameter value.

## 12. Common mistakes
> **In one line:** the bugs the mutants planted, and a few more.
>
> **Picture:** wrong turns on the planner's notice board.

- Forgetting filters in base estimates, or counting an edge before both of its tables are joined.
- Keeping the first DP candidate instead of the cheapest.
- Greedy by table size instead of by result size.
- Thinking left-deep DP is optimal over **all** plans; it is optimal only among left-deep plans (test 5).
- Refusing every cross product, so a disconnected query gets no plan (test 11 checks it gets one, with exactly one cross product).
- Breaking ties by accident, so plans change between runs or versions.
- Sharing a memo across queries or threads (my first version did the former).
- A plan cache keyed only by query text, and a check-then-put cache.
- Trusting a 10¹³ worst case is rare: errors in estimates multiply through every join, as I know it, so a deep plan can be off by orders of magnitude.

## 13. Every-corner checklist
> **In one line:** the cases to try before saying "done".
>
> **Picture:** the inspector's list.

- One table (no joins; cost 0) and two tables (one join, both orders equal).
- Filter selectivities below 1 on some tables; selectivity exactly 1 (an edge that filters nothing).
- Chain, star, tree, tree with a cycle, and a **disconnected** graph.
- Ties everywhere (test 9: a triangle of equal tables).
- Cross products allowed against avoided, on connected and disconnected queries.
- Huge and tiny estimates together (10⁻⁵ selectivities on 10⁶-row tables), so costs span 15 orders of magnitude; compare with a relative tolerance.
- The cache: the same query twice, the same shape with new statistics, and many threads at once.

## 14. Interview questions with answers
> **In one line:** short, honest answers to the questions this design invites.
>
> **Picture:** the planner explaining their notebook.

1. **Why does join order matter if the result is the same?** The final size is the same, but intermediate sizes differ enormously: in the demo, the order as written was 36 times the best on average and 6 × 10¹³ in the worst case.
2. **How does Selinger's DP work?** For each subset of tables, smallest first, keep the cheapest plan that joins one more table to the best plan of the subset without it. The principle of optimality makes this correct for left-deep plans under a cost that adds up.
3. **What does it cost?** n·2ⁿ⁻¹ − n joins tried and 2ⁿ − 1 estimates: 24,564 and 4,095 for 12 tables, against 12! = 479,001,600 orders.
4. **Why left-deep only?** Fewer plans to search, and every join's right side is a base table, which suits pipelined hash joins and index nested-loop joins. Bushy plans can be strictly cheaper (1,197 of 5,000 random queries here).
5. **Why avoid cross products?** They are usually huge, and skipping them shrinks the search. But they can be cheaper (test 7: 101 against 1,001), and a disconnected query needs one.
6. **Why is greedy not enough?** It commits early: test 6's greedy starts with the smallest table and never sees the very selective B–D join.
7. **Where do estimates go wrong?** Correlated columns (city and zip code), skew, joins of joins (errors multiply), and stale statistics.
8. **How should a plan cache work across threads?** Key on the query's shape plus a statistics version, fill atomically (`computeIfAbsent` or a future per key), and bound its size. Section 10 shows check-then-put builds duplicates.

## 15. Scenario-based questions
> **In one line:** what you would do in a real system.
>
> **Picture:** planning trips for real travellers.

- **A query got 100 times slower after a data load, with no code change.** The statistics changed (or didn't, and are stale): compare estimated and actual rows per operator (`EXPLAIN ANALYZE`), refresh statistics, and check whether a cached plan from before the load is still being used.
- **A 20-table reporting query takes 2 seconds just to plan.** Exhaustive DP is too slow there: limit the search (keep the written order for some joins, a greedy or genetic search), or cache the plan.
- **Two columns are strongly correlated (`city`, `zip`).** Independence multiplies their selectivities and under-estimates by a large factor; add multi-column statistics or treat the pair as one condition.
- **Plans differ between two identical replicas.** Look for ties broken by hash order or thread timing, and for statistics sampled differently on each replica.
- **The plan cache uses a lot of memory and plans are rarely reused.** Normalise literals into parameters so similar queries share a key, and evict by LRU.

## 16. Quick revision
> **In one line:** estimate, cost, search, cache.
>
> **Picture:** the road-trip card in your wallet.

- rows(S) = ∏ card × fsel over S × ∏ sel of edges inside S. C_out = sum of every join's output.
- Left-deep DP: best[S] = min over t of best[S − t] ⋈ t; n·2ⁿ⁻¹ joins. Bushy DP: min over splits; 3ⁿ.
- Greedy is cheap and can be far off (worst 1.96 × 10⁹ here); DP is exact for its plan space.
- Avoid cross products unless forced, and know when they win.
- Break ties on purpose. Memoise per query. Cache plans by shape and statistics, filled atomically.
